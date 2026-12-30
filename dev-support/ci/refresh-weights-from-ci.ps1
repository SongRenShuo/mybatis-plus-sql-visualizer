# T-TestWallClock P2-C1 (20261230): refresh dev-support/test-shard-weights.tsv from a **CI** round.
#
# Why this exists (the closed loop that wasn't):
#   weight-refresh.ps1 can only read local build/test-results/. But AGENTS.md §2 forbids running the
#   full suite locally ("全量门禁交 CI，不占本地"), so the committed profile could only ever be refreshed
#   by rule-breaking manual rounds. Evidence of the drift: the profile header said
#   `generated=2026-12-06 ... perClass=1076` while the tree already had 1209 test classes — 133 classes
#   (11.0%) were falling back to the global median interpolation.
#
#   The deeper reason to sample CI and not local: the profile is *consumed* by CI. The runner
#   (4 vCPU / 16GB) and this workstation (6C12T / 32GB) have different performance characteristics, so
#   a locally-derived profile mis-balances the shards it is meant to balance. Evidence: run 52760931041
#   planned all five shards at 246.5s but they actually ran 338s/445s/338s/473s/473s (+135s spread).
#
# What it does:
#   1. Finds the newest successful `push-test.yml` run on the given branch (or takes -RunId).
#   2. Downloads every `shard-xml-*` / `fast-xml-*` artifact (the P2-C1 upload steps).
#   3. Lays the XML out as build/test-results/testShardN/ + testFast/ so the existing, already-validated
#      parsing in weight-refresh.ps1 applies unchanged (-ResultsDir override).
#   4. Delegates to weight-refresh.ps1 for the actual parse/median/write + pollution gate.
#
# Usage (repo root):
#   pwsh -NoProfile -File dev-support/ci/refresh-weights-from-ci.ps1
#   ... -RunId 52760931041              # pin a specific run
#   ... -Branch master                  # default
#   ... -Samples 2 -Force               # pass-through to weight-refresh.ps1
#   ... -WhatIf                         # only report which run/artifacts would be used
#
# Prerequisites: `gh` authenticated (it already is on this machine — the release flow uses a token file).
# Note: artifacts have retention-days: 3, so a run older than 3 days has nothing to download.

param(
    [string]$Branch = "master",
    [string]$RunId,
    [string]$Repo = "SongRenShuo/mybatis-plus-sql-visualizer",
    [int]$ShardCount = 5,
    [int]$Samples = 2,
    [double]$PollutionThresholdSec = 1500,
    [switch]$Force,
    [switch]$WhatIf,
    [string]$Out = "dev-support/test-shard-weights.tsv"
)

$ErrorActionPreference = "Stop"
if ($ShardCount -lt 1 -or $ShardCount -gt 8) { throw "ShardCount must be 1..8" }

function Invoke-Gh([string[]]$GhArgs) {
    $raw = & gh @GhArgs 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw ("gh {0} failed (exit {1}): {2}" -f ($GhArgs -join ' '), $LASTEXITCODE, ($raw -join "`n"))
    }
    return $raw
}

# Artifact downloads go through Azure Blob (productionresultssa*.blob.core.windows.net), which from
# CN networks intermittently fails with `net/http: TLS handshake timeout`. That is a transport flake,
# not a missing artifact — retry a few times before treating it as absent. Without this, one timeout
# silently drops a whole shard from the profile.
function Get-ArtifactWithRetry([string]$Artifact, [string]$Dest, [int]$Attempts = 4) {
    for ($attempt = 1; $attempt -le $Attempts; $attempt++) {
        $out = & gh run download $RunId -R $Repo -n $Artifact -D $Dest 2>&1
        if ($LASTEXITCODE -eq 0) { return $true }
        $text = ($out -join "`n")
        # Distinguish "no such artifact" (permanent: expired or never uploaded) from a transport flake.
        if ($text -match 'no valid artifacts|no artifact|HTTP 404') {
            Write-Output ("[ci-weights] {0}: not available (expired or leg did not upload) — skipped" -f $Artifact)
            return $false
        }
        $flaky = $text -match 'TLS handshake timeout|i/o timeout|connection reset|EOF|502|503'
        if (-not $flaky -or $attempt -eq $Attempts) {
            Write-Output ("[ci-weights] {0}: download failed (attempt {1}/{2}, not retryable): {3}" -f $Artifact, $attempt, $Attempts, $text.Substring(0, [Math]::Min(200, $text.Length)))
            return $false
        }
        $backoff = 3 * $attempt
        Write-Output ("[ci-weights] {0}: transport flake (attempt {1}/{2}), retry in {3}s" -f $Artifact, $attempt, $Attempts, $backoff)
        Start-Sleep -Seconds $backoff
    }
    return $false
}

# ---------- 1. pick the run ----------
if (-not $RunId) {
    $listJson = Invoke-Gh @(
        'run', 'list', '--workflow=push-test.yml', '--branch', $Branch, '--limit', '15',
        '--json', 'databaseId,conclusion,createdAt', '-R', $Repo
    )
    $runs = $listJson | ConvertFrom-Json
    $pick = $runs | Where-Object { $_.conclusion -eq 'success' } | Sort-Object createdAt -Descending | Select-Object -First 1
    if (-not $pick) { throw "no successful push-test run found on branch '$Branch' (last $($runs.Count) runs)" }
    $RunId = $pick.databaseId
    Write-Output ("[ci-weights] using run {0} (created {1})" -f $RunId, $pick.createdAt)
} else {
    Write-Output ("[ci-weights] using pinned run {0}" -f $RunId)
}

# ---------- 2. download artifacts ----------
$staging = Join-Path ([System.IO.Path]::GetTempPath()) ("mpv-ci-weights-" + $RunId)
if ($WhatIf) {
    Write-Output ("[ci-weights] WhatIf: would download artifacts of run {0} into {1}" -f $RunId, $staging)
    Write-Output ("[ci-weights] WhatIf: would then run weight-refresh.ps1 -ResultsDir {0} -Out {1}" -f $staging, $Out)
    exit 0
}

if (Test-Path $staging) { Remove-Item -Recurse -Force $staging }
New-Item -ItemType Directory -Path $staging -Force | Out-Null

# Artifact names carry the matrix index as a suffix; download each into its own subdir so the
# original shard identity survives the trip (weight-refresh.ps1 keys per-dir samples by directory).
$downloaded = 0
for ($i = 1; $i -le $ShardCount; $i++) {
    $art = "shard-xml-$i"
    $dest = Join-Path $staging ("testShard" + $i)
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
    if (Get-ArtifactWithRetry -Artifact $art -Dest $dest) {
        $n = @(Get-ChildItem -LiteralPath $dest -Filter 'TEST-*.xml' -File -Recurse).Count
        Write-Output ("[ci-weights] {0}: {1} XML" -f $art, $n)
        $downloaded += $n
    }
}
foreach ($slice in @(1, 2)) {
    $art = "fast-xml-$slice"
    $dest = Join-Path $staging "testFast"
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
    if (Get-ArtifactWithRetry -Artifact $art -Dest $dest) {
        $n = @(Get-ChildItem -LiteralPath $dest -Filter 'TEST-*.xml' -File -Recurse).Count
        Write-Output ("[ci-weights] {0}: {1} XML (cumulative in testFast)" -f $art, $n)
        $downloaded += $n
    }
}

if ($downloaded -eq 0) {
    throw "no TEST-*.xml downloaded from run $RunId — artifacts expire after 3 days; pick a newer run"
}

# ---------- 3. refresh the profile with the CI samples ----------
# The parser in weight-refresh.ps1 already implements the median rule, the S3 split-aware sum and the
# pollution gate; here we only swap the input root. `-ResultsDir` is that seam.
# NB: Join-Path takes exactly two positional args on Windows PowerShell 5.1 (the `-File` host here),
# so the parent hop and the file name are joined in two calls rather than one 3-arg call.
$refresh = Join-Path (Join-Path $PSScriptRoot "..") "weight-refresh.ps1"
$refresh = (Resolve-Path $refresh).Path
# NB: do not name this $args — $args is a PowerShell automatic variable and assigning to it silently
# breaks splatting in surprising ways.
$refreshArgs = @(
    '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $refresh,
    '-ResultsDir', $staging,
    '-ShardCount', $ShardCount,
    '-Samples', $Samples,
    '-PollutionThresholdSec', $PollutionThresholdSec,
    '-Out', $Out
)
if ($Force) { $refreshArgs += '-Force' }
Write-Output ("[ci-weights] delegating: pwsh {0}" -f ($refreshArgs -join ' '))
& pwsh @refreshArgs
if ($LASTEXITCODE -ne 0) { throw "weight-refresh.ps1 failed (exit $LASTEXITCODE)" }

Write-Output "[ci-weights] done. Review the profile header, then commit $Out"
