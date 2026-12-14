# clean-worktrees.ps1 - remove git worktrees under .worktrees/ without hitting Windows path limits
#
# Why this exists: `git worktree remove --force` fails on this repo with "Filename too long" because
# a worktree carries the full build output (`.intellijPlatform/sandbox/...`, `build/`, `node_modules`).
# Deleting the directory with `Remove-Item -Recurse` fails the same way, and `\\?\` long-path prefixes
# are painful to pass through bash/ps escaping. The reliable combination is:
#   1) robocopy an EMPTY directory over the target with /MIR  -> empties the tree without long-path API
#   2) Remove-Item on the now-empty skeleton                  -> no long names left to trip over
#   3) `git worktree prune`                                   -> drop the administrative entry
#
# Usage (from anywhere in the repo):
#   powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/clean-worktrees.ps1
#       -> dry run: list every worktree under .worktrees/ with its branch, dirty state and size
#
#   ... -All
#       -> clean every .worktrees/* entry
#
#   ... -Names t-shell2,t-nosilent2
#       -> clean only the named ones (comma separated, no spaces needed)
#
#   ... -Force
#       -> also clean worktrees that have uncommitted changes (default: skip them and say so)
#
#   ... -Branches
#       -> additionally delete the git branch that was checked out there (only if it is fully merged
#          into master; unmerged branches are kept and reported)
#
# Exit code: 0 = nothing left dirty/skipped, 1 = something was skipped or failed.

[CmdletBinding()]
param(
    [switch]$All,
    [string[]]$Names = @(),
    [switch]$Force,
    [switch]$Branches
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$wtRoot = Join-Path $repoRoot '.worktrees'

if (-not (Test-Path -LiteralPath $wtRoot)) {
    Write-Output "no .worktrees directory - nothing to do"
    exit 0
}

function Get-Prop($obj, $name) {
    if ($null -eq $obj) { return $null }
    $p = $obj.PSObject.Properties[$name]
    if ($p) { return $p.Value }
    return $null
}

function Get-DirectorySizeMb([string]$path) {
    try {
        $sum = (Get-ChildItem -LiteralPath $path -Recurse -File -Force -ErrorAction SilentlyContinue |
                Measure-Object -Property Length -Sum).Sum
        if ($null -eq $sum) { return 0 }
        return [math]::Round($sum / 1MB, 1)
    } catch { return -1 }
}

function Remove-LongPath([string]$path) {
    $empty = Join-Path $env:TEMP ('mpv_empty_' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $empty | Out-Null
    try {
        & robocopy $empty $path /MIR /NFL /NDL /NJH /NJS /NP | Out-Null
    } finally {
        Remove-Item -LiteralPath $empty -Recurse -Force -ErrorAction SilentlyContinue
    }
    Remove-Item -LiteralPath $path -Recurse -Force -ErrorAction SilentlyContinue
    return -not (Test-Path -LiteralPath $path)
}

# .worktrees/<name> is a directory whose .git is a FILE pointing at the real git dir,
# so plain `git -C <dir> status` works and needs no plumbing.
$entries = Get-ChildItem -LiteralPath $wtRoot -Directory -Force -ErrorAction SilentlyContinue |
           Sort-Object Name

if ($entries.Count -eq 0) {
    Write-Output "no worktrees under .worktrees - nothing to do"
    exit 0
}

$targets = @()
foreach ($e in $entries) {
    $picked = $All -or ($Names -contains $e.Name)
    $targets += [pscustomobject]@{ Dir = $e; Picked = $picked }
}

# figure out which directories git actually knows about (a leftover dir may be already pruned)
$registered = @{}
try {
    $list = & git -C $repoRoot worktree list --porcelain 2>$null
    $cur = $null
    foreach ($line in $list) {
        if ($line -like 'worktree *') { $cur = $line.Substring(9).Trim() -replace '/', '\' ; $registered[$cur] = $true }
    }
} catch { }

$skipped = 0
$failed = 0

foreach ($t in $targets) {
    $dir = $t.Dir
    $path = $dir.FullName

    # 没有 .git 的目录不是工作树，只是一份拷贝。这里**绝不能**对它跑 `git -C`：.worktrees/ 在仓库
    # 内部，git 会向上找到父仓，于是把主仓的分支/脏文件数当成本目录的读数（2026-12-03 实测踩到）。
    $isOrphan = -not (Test-Path -LiteralPath (Join-Path $path '.git'))

    $branch = '(detached/none)'
    $dirty = 0
    if ($isOrphan) {
        $branch = '(orphan-copy)'
        $dirty = -2
    } else {
        try { $branch = (& git -C $path rev-parse --abbrev-ref HEAD 2>$null | Select-Object -First 1) } catch { }
        try {
            $dirty = (& git -C $path status --porcelain 2>$null | Where-Object { $_ -notmatch '^\?\?' } | Measure-Object).Count
        } catch { $dirty = -1 }
    }

    $sizeMb = Get-DirectorySizeMb $path
    # 精确匹配 git 登记的路径。**不能**用 StartsWith 前缀匹配：`.worktrees/x` 也以仓库根为前缀，
    # 会把「没有任何 .git 的纯拷贝目录」误判成已登记工作树（2026-12-03 实测踩到）。
    $isRegistered = $false
    foreach ($k in $registered.Keys) {
        if ([string]::Equals($path.TrimEnd(''), $k.TrimEnd(''), 'OrdinalIgnoreCase')) { $isRegistered = $true; break }
    }
    if (-not $isRegistered -and -not (Test-Path -LiteralPath (Join-Path $path '.git'))) {
        # 连 .git 文件都没有 —— 不是工作树，只是一份拷贝；仍然可以被删，但要标出来
        $state = 'ORPHAN-COPY'
    }

    $state = if ($dirty -eq -2) { 'orphan-copy' } elseif ($dirty -gt 0) { "DIRTY($dirty)" } elseif ($dirty -lt 0) { 'UNKNOWN' } else { 'clean' }
    $tag = if ($t.Picked) { 'CLEAN' } else { 'skip ' }

    if (-not $t.Picked) {
        Write-Output ("{0} {1,-22} {2,-28} {3,8} MB  dirty={4}  registered={5}" -f $tag, $dir.Name, $branch, $sizeMb, $state, $isRegistered)
        continue
    }

    if ($dirty -gt 0 -and -not $Force) {
        Write-Output ("SKIP  {0,-22} {1,-28} {2,8} MB  uncommitted changes (use -Force to override)" -f $dir.Name, $branch, $sizeMb)
        $skipped++
        continue
    }

    # deregister first so git no longer treats the path as a worktree while we empty it
    if ($isRegistered) { & git -C $repoRoot worktree remove --force $path 2>$null | Out-Null }

    $ok = $false
    if (-not (Test-Path -LiteralPath $path)) {
        $ok = $true
    } else {
        $ok = Remove-LongPath $path
    }

    if ($ok) {
        Write-Output ("OK    {0,-22} {1,-28} {2,8} MB  removed" -f $dir.Name, $branch, $sizeMb)
        if ($Branches -and $branch -and $branch -ne 'HEAD' -and $branch -ne '(detached/none)') {
            $merged = $false
            try {
                & git -C $repoRoot merge-base --is-ancestor $branch master 2>$null
                $merged = ($LASTEXITCODE -eq 0)
            } catch { }
            if ($merged) {
                & git -C $repoRoot branch -D $branch 2>$null | Out-Null
                Write-Output ("      branch deleted: {0} (merged into master)" -f $branch)
            } else {
                Write-Output ("      branch kept:    {0} (NOT fully merged into master)" -f $branch)
            }
        }
    } else {
        Write-Output ("FAIL  {0,-22} could not be removed" -f $dir.Name)
        $failed++
    }
}

& git -C $repoRoot worktree prune 2>$null | Out-Null

$left = @(Get-ChildItem -LiteralPath $wtRoot -Directory -Force -ErrorAction SilentlyContinue)
Write-Output ""
Write-Output ("remaining under .worktrees: {0}" -f $left.Count)
foreach ($l in $left) { Write-Output ("  - {0}" -f $l.Name) }

if ($All -and $left.Count -eq 0) { Write-Output "all worktrees cleaned" }

if ($skipped -gt 0 -or $failed -gt 0) {
    Write-Output ("summary: skipped={0} failed={1}" -f $skipped, $failed)
    exit 1
}
exit 0
