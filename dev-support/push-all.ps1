# push-all.ps1 - push to both repositories: Gitee (main) + GitHub (mirror)
#
# Why this exists: the repo is synced to two platforms, Gitee is the main repo and GitHub is the
# mirror. Pushing to both by hand means remembering three things:
#   1) the GitHub side needs the local proxy (127.0.0.1:7890), the Gitee side does not;
#   2) the GitHub side needs `-c credential.helper=` cleared, otherwise GCM pops a GUI, grabs the
#      credentials and stays resident;
#   3) the token is read from .local/github-token.json and never enters the command-line history.
# This script pins all three down and guarantees that one side failing does not block the other (no &&
# chaining, see the AGENTS.md closing discipline).
#
# Usage (from the repo root or any sub directory):
#   powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/push-all.ps1
#   powershell ... -File dev-support/push-all.ps1 -All          # master + dev + feature/kotlin-to-java
#   powershell ... -File dev-support/push-all.ps1 -Tags         # also push every tag
#   powershell ... -File dev-support/push-all.ps1 -DryRun       # print the commands only
#   powershell ... -File dev-support/push-all.ps1 -GiteeOnly    # main repo only (restricted network)
#
# Exit code: 0 = both sides succeeded (or DryRun); 1 = at least one side failed. Failing sides are
# listed one by one in the summary at the end.

[CmdletBinding()]
param(
    [switch]$All,
    [switch]$Tags,
    [switch]$DryRun,
    [switch]$GiteeOnly,
    [string]$Branch,
    [int]$ProxyPort = 7890,
    [switch]$NoProxy
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

function Write-Step([string]$Message) {
    Write-Host ""
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Write-Ok([string]$Message) { Write-Host "    OK   $Message" -ForegroundColor Green }
function Write-Fail([string]$Message) { Write-Host "    FAIL $Message" -ForegroundColor Red }
function Write-Note([string]$Message) { Write-Host "    ..   $Message" -ForegroundColor DarkGray }

# ---- locate the repo root (works when called from any sub directory) ----
$repoRoot = (git -C $PSScriptRoot rev-parse --show-toplevel 2>$null)
if (-not $repoRoot) {
    Write-Fail "cannot locate the git repo root: $PSScriptRoot is not inside any git work tree"
    exit 1
}
$repoRoot = $repoRoot.Trim()
Write-Note "repo root: $repoRoot"

# ---- branches to push ----
$currentBranch = (git -C $repoRoot rev-parse --abbrev-ref HEAD).Trim()
if ($currentBranch -eq 'HEAD') {
    Write-Fail "currently on detached HEAD - switch to a branch before pushing"
    exit 1
}

$branches = @()
if ($Branch) {
    $branches = @($Branch)
} elseif ($All) {
    $branches = @('master', 'dev', 'feature/kotlin-to-java')
    # push only the branches that actually exist
    $existing = @(git -C $repoRoot for-each-ref --format='%(refname:short)' refs/heads)
    $branches = @($branches | Where-Object { $existing -contains $_ })
} else {
    $branches = @($currentBranch)
}
Write-Note "branches to push: $($branches -join ', ')"

# ---- push target ----
# The GitHub repository name is ONE constant, hard-wired here (L47). It is never read back from the
# credential file: that file is often copied over from another repo, and the fallback form
# `$x = if ($cfg.repo) { $cfg.repo } else { '<repo>' }` is exactly how A's commits once landed in B.
$repoName = 'mybatis-plus-sql-visualizer'

# ---- GitHub token ----
$tokenFile = Join-Path $repoRoot '.local/github-token.json'
$ghToken = $null
if (Test-Path $tokenFile) {
    try {
        $cfg = Get-Content $tokenFile -Raw -Encoding UTF8 | ConvertFrom-Json
        $ghToken = $cfg.github_personal_access_token
        $ghOwner = if ($cfg.owner) { $cfg.owner } else { 'SongRenShuo' }
        $ghRepo = $repoName
    } catch {
        Write-Fail "reading $tokenFile failed: $($_.Exception.Message)"
    }
} else {
    Write-Note "$tokenFile not found (the GitHub side will be skipped)"
}

# ---- push implementation: one side failing never affects the other ----
$results = @()

function Invoke-Push {
    param(
        [string]$Name,
        [string[]]$GitArgs
    )
    # Token redaction: neither DryRun nor the log may show the plain token (the x-access-token:<token>@
    # segment of the URL is replaced with ***)
    $display = "git " + (($GitArgs -join ' ') -replace 'x-access-token:[^@]+@', 'x-access-token:***@')
    if ($DryRun) {
        Write-Note "[$Name] $display"
        return @{ Name = $Name; Ok = $true; Detail = 'dry-run' }
    }
    Write-Note "[$Name] $display"
    # git writes both progress and "Everything up-to-date" to stderr. Under
    # $ErrorActionPreference='Stop', PowerShell 5.1 turns a non-empty stderr into a
    # NativeCommandError terminating error, so the script aborts on the first side and the GitHub
    # section never runs at all (measured 2026-10-22: Gitee up-to-date -> the whole script exited).
    # So the preference is relaxed to Continue locally and only $LASTEXITCODE decides success.
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $output = & git -C $repoRoot @GitArgs 2>&1
    $code = $LASTEXITCODE
    $ErrorActionPreference = $prevEap
    if ($code -eq 0) {
        Write-Ok "$Name pushed"
        return @{ Name = $Name; Ok = $true; Detail = 'ok' }
    }
    Write-Fail "$Name push failed (exit $code)"
    $output | Select-Object -Last 6 | ForEach-Object { Write-Host "         $_" -ForegroundColor DarkYellow }
    return @{ Name = $Name; Ok = $false; Detail = ($output | Select-Object -Last 3) -join ' / ' }
}

# GitHub only: proxy first (with retries) -> fall back to a direct connection when the proxy is down
# (also with retries).
#
# Transport policy (owner's call on 2026-10-22: solve network problems with the local proxy):
#   first probe whether the proxy can really get out (not just whether the port is listening); if the
#   probe passes, go through the proxy, otherwise fall back to a direct connection.
#   The probe is a single HEAD request with a 5 second timeout - when a mihomo node dies the port
#   still listens but every handshake returns 000, so looking only at the port would misread a dead
#   proxy as usable.
#
# Why retry on top of that: both directions break off intermittently (measured within one minute: the
# first 4 direct attempts returned "Couldn't connect / Connection was reset / SSL_ERROR_SYSCALL" and
# the 5th succeeded). Without retries an occasional blip is reported as "push failed".
function Test-ProxyUsable {
    param([int]$TimeoutSec = 5)
    if ($NoProxy) { return $false }
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $code = & curl.exe -s -x "http://127.0.0.1:$ProxyPort" -m $TimeoutSec -o NUL -w "%{http_code}" "https://api.github.com/zen" 2>$null
    $ErrorActionPreference = $prevEap
    return ($code -eq '200')
}

function Invoke-PushWithFallback {
    param(
        [string]$Name,
        [string]$Refspec,
        [int]$MaxAttempts = 5,
        [int]$RetryDelaySec = 5
    )

    function Attempt([string]$Label, [string[]]$ExtraGitArgs) {
        # Careful: do not name this $args (a PowerShell automatic variable; assigning it breaks)
        $pushArgs = $ExtraGitArgs + @('push', $script:ghUrl, $Refspec)
        for ($i = 1; $i -le $MaxAttempts; $i++) {
            if ($i -gt 1) {
                Write-Note "$Label retry $i/$MaxAttempts ..."
                Start-Sleep -Seconds $RetryDelaySec
            }
            $r = Invoke-Push -Name $Label -GitArgs $pushArgs
            if ($r.Ok) { return $r }
        }
        return $r
    }

    $proxyArgs = @(
        '-c', "http.proxy=http://127.0.0.1:$ProxyPort",
        '-c', 'credential.helper='
    )
    $directArgs = @('-c', 'credential.helper=')

    if (Test-ProxyUsable) {
        Write-Note "$Name going through the local proxy 127.0.0.1:$ProxyPort"
        $r = Attempt -Label $Name -ExtraGitArgs $proxyArgs
        if ($r.Ok) { return $r }
        Write-Note "$Name failed all $MaxAttempts proxy attempts, falling back to direct"
    } else {
        Write-Note "$Name proxy probe failed (or -NoProxy given), going direct"
    }
    return Attempt -Label "$Name(direct)" -ExtraGitArgs $directArgs
}

# ---- 1. Gitee (main repo) ----
Write-Step "pushing Gitee (main repo)"
foreach ($b in $branches) {
    $results += Invoke-Push -Name "Gitee:$b" -GitArgs @('push', 'origin', "${b}:${b}")
}
if ($Tags) {
    $results += Invoke-Push -Name 'Gitee:tags' -GitArgs @('push', 'origin', '--tags')
}

# ---- 2. GitHub (mirror) ----
if ($GiteeOnly) {
    Write-Step "skipping GitHub (-GiteeOnly)"
} elseif (-not $ghToken) {
    Write-Step "skipping GitHub (no token)"
    Write-Note "create $tokenFile with content like: { ""github_personal_access_token"": ""gho_..."", ""owner"": ""SongRenShuo"", ""repo"": ""$repoName"" }"
} else {
    Write-Step "pushing GitHub (mirror)"
    $script:ghUrl = "https://x-access-token:${ghToken}@github.com/${ghOwner}/${ghRepo}.git"
    # Transport policy: direct first, then hang the local proxy on and retry once.
    # Why not "proxy first": the local proxy intermittently returns SSL_ERROR_SYSCALL for
    # github.com:443 (measured 2026-10-22, several failures within one minute) while a direct
    # connection is reliably reachable; but some networks can only get out through the proxy, so the
    # fallback is kept. -NoProxy forces the direct path and skips the fallback.
    foreach ($b in $branches) {
        $results += Invoke-PushWithFallback -Name "GitHub:$b" -Refspec "${b}:${b}"
    }
    if ($Tags) {
        $results += Invoke-PushWithFallback -Name 'GitHub:tags' -Refspec '--tags'
    }
}

# ---- summary ----
Write-Step "summary"
$failed = @($results | Where-Object { -not $_.Ok })
foreach ($r in $results) {
    if ($r.Ok) { Write-Ok $r.Name } else { Write-Fail "$($r.Name) - $($r.Detail)" }
}

if ($failed.Count -gt 0) {
    Write-Host ""
    Write-Host "$($failed.Count) item(s) failed. Common causes:" -ForegroundColor Yellow
    Write-Host "  - GitHub 000 / exit 35: the local proxy is not running or is flapping; confirm 127.0.0.1:$ProxyPort works; a direct connection usually works too (drop -c http.proxy and try once)" -ForegroundColor DarkGray
    Write-Host "  - GitHub auth failure: the token expired or its scope lacks repo; obtain a new token and write it to .local/github-token.json" -ForegroundColor DarkGray
    Write-Host "  - Gitee failure: check the origin remote and the network (Gitee does not go through the proxy)" -ForegroundColor DarkGray
    exit 1
}

Write-Host ""
Write-Ok "both repositories pushed"
exit 0
