# CI 用的 Gradle 调用包装：失败按「竞态 / 测试失败 / 其它」三类分流处置（2026-11-25 重写）。
#
# 背景一（T-CiZipFsFlake，2026-11-05 实证）：Gradle 配置期解析 IDE 自带插件
# （com.intellij.database 来自 243 发行版的 DatabaseTools/lib/database-plugin.jar）时会偶发
# java.nio.file.ClosedFileSystemException（栈顶 plugin-structure 的
# FsHandlerFileSystemProvider.checkAccess → Files.exists），随后被报成
# "Could not find bundled plugin with ID: 'com.intellij.database'"。实证约 4/25 片命中。
# 原地重跑没用（daemon 复用，已关闭的 zip FS 状态留在 daemon 里）⇒ 必须先 --stop；
# 更有效的重置是清**项目侧** IPGP 缓存（.intellijPlatform/layoutIndex 与 extracted-plugins，
# 2026-11-05 深夜 run#23/#24/#25 三连实证），清 GRADLE_USER_HOME 的 transforms 只是辅助。
#
# 背景二（2026-11-25 修，本轮根因）：旧版把每次尝试的输出 append 进同一个日志文件，再用
# `Select-String` 对**整个文件**匹配 ClosedFileSystemException。于是第一次命中竞态之后，任何
# 后续失败（含真实测试红）都会命中上一次留下的签名，被误判成「竞态未恢复」继续升级，最后用
# 干净工作树全量重跑：run 45562438538 的 test(4) 因此多烧 5m44（16m21s vs 正常 ~9m30s），
# 并把一次已知 flaky 用例的红**掩盖成绿**。现在每次尝试写独立日志，只判本次正文。
#
# 现在的分流：
#   ① 竞态（本次日志里有 ClosedFileSystemException）→ 停 daemon + 清项目侧 IPGP 缓存与 IDE 解包
#      + --max-workers=1 重跑；仍命中 → CI 上退到干净工作树（git clean -xdf，保留 .local）再跑一次。
#   ② 测试失败（本次日志里有 "tests completed, N failed" / "There were failing tests"）→ 只重跑
#      **失败类**一次（同一 job，编译已 UP-TO-DATE，约 1 分钟）；重跑通过则记 warning 放行，
#      仍红则照常失败——失败类名进注解与日志，不静默。
#      关键前置（T-GradleRetryScopedRerun，2026-12-06）：**重跑前必须清掉 build/test-results**。
#      分片/划桶的类分配在配置期按上一轮落盘的 XML 算时长权重，首轮刚写的 XML 会把装箱整体带偏，
#      而 --tests 与任务自身的 include 清单是**交集**——失败类一漂到别的片，交集为空即
#      "No tests found"（旧版真实形态：两次真红都这样 6~7 秒退出，还顺手把首轮 XML 冲成 0）。
#      清盘前先把首轮结果备份到项目目录之外（MPV_TEST_RESULTS_BACKUP，缺省 RUNNER_TEMP），
#      否则诊断步骤与 artifact 没有东西可读。
#   ③ 其它失败（编译错误、依赖解析失败等）→ 立即失败，不重试、不清盘。
#
# 用法：pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs ':testShard1 -PgifRecord=false'
# 自检：pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -SelfTest
#       （不跑 gradle，只验分类函数、失败类提取、以及「热态 + 失败类重跑」的备份/清盘姿态——
#        旧版「陈旧竞态签名误判」与「热态下 --tests 零匹配」两种形态都在自检里钉住）

param(
    [string]$GradleArgs,
    [switch]$SelfTest
)

$ErrorActionPreference = 'Continue'

function Get-LogDir {
    # RUNNER_TEMP 只在 GitHub runner 上有；本机试跑时为空会让 Join-Path 产出 null。
    if ($env:RUNNER_TEMP) { return $env:RUNNER_TEMP }
    return [System.IO.Path]::GetTempPath()
}

# ---- 分类判定（纯函数式，-SelfTest 覆盖）----

function Test-RaceInLog {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) { return $false }
    return [bool](Select-String -LiteralPath $Path -Pattern 'ClosedFileSystemException' -SimpleMatch -Quiet)
}

function Test-TestFailureInLog {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) { return $false }
    if (Select-String -LiteralPath $Path -Pattern 'There were failing tests' -SimpleMatch -Quiet) { return $true }
    return [bool](Select-String -LiteralPath $Path -Pattern 'tests completed, \d+ failed' -Quiet)
}

function Get-FailedTestClasses {
    param([string]$ResultsRoot)
    if (-not (Test-Path -LiteralPath $ResultsRoot)) { return @() }
    $classes = New-Object System.Collections.Generic.List[string]
    foreach ($dir in Get-ChildItem -Path $ResultsRoot -Directory -ErrorAction SilentlyContinue) {
        foreach ($xml in Get-ChildItem -Path $dir.FullName -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue) {
            $raw = Get-Content -LiteralPath $xml.FullName -Raw -Encoding UTF8
            if ($raw -match '<(failure|error)[\s/>]') {
                if ($xml.BaseName -match '^TEST-(.+)$') { $classes.Add($Matches[1]) }
            }
        }
    }
    return @($classes | Sort-Object -Unique)
}

# ---- 失败类重跑前的「备份 + 清盘」（T-GradleRetryScopedRerun）----
#
# 为什么必须清盘：分片/划桶的类分配是**配置期**算的，权重默认吃 build/test-results 里上一轮
# 落盘的 XML（mpv-testing.gradle.kts 的 durationWeights）。首轮跑完 → XML 成了「本地样本」→
# 重跑配置期按新样本重新装箱 → 类整体漂移。而 Gradle 的 --tests 与任务自身的
# filter{includeTestsMatching} 是**交集**（两套 pattern 取 AND），失败类一旦被装到别的片，
# 交集就是空 ⇒ "No tests found"，且报错在执行期抛、Gradle 已先清 stale output ⇒ 首轮 XML 归零。
# 清盘让重跑回到与首轮同态的冷态（权重只剩入库画像），装箱逐位一致，交集才非空。
#
# 为什么先备份：清盘会连首轮唯一的证据一起抹掉，诊断步骤与 artifact 都会只剩空壳。备份落点
# 必须在**项目目录之外**（缺省 RUNNER_TEMP），否则它自己又成了下一轮的权重样本。

function Get-TestResultsRelPaths {
    # 只收根项目的测试结果——与 Get-FailedTestClasses 的调用口径一致（agent 子项目的结果目录
    # 不在其扫描面内，故其失败类重跑本就到不了，属既有形态，见计划册「不做什么」）。
    # 返回仓库根下的相对路径，供备份镜像与清盘两处共用，避免两处各写一遍字面量。
    # ⚠️ 调用方一律用 @(...) 包一层再取 [0]：PowerShell 会把**单元素数组**展平成标量返回，
    # 直接 `(Get-TestResultsRelPaths)[0]` 取到的是第一个字符（'b'），Join-Path 于是拼出
    # "...\<仓库根>\b" 这种不存在的路径，失败类一个都提不到（本轮 harness 实测踩过）。
    return @('build\test-results')
}

function Get-BackupDir {
    # 首轮测试结果的备份落点。MPV_TEST_RESULTS_BACKUP 由 CI workflow 显式给定（「测试腿」步骤的
    # 步级 env——job 级 env 不允许引用 runner 上下文；该步把它写进 $GITHUB_OUTPUT，诊断 / artifact
    # 两步按 steps.testleg.outputs.results_backup 取同一个值），缺省落到 Get-LogDir（RUNNER_TEMP →
    # 本机临时目录），同样在项目目录之外。
    if ($env:MPV_TEST_RESULTS_BACKUP) { return $env:MPV_TEST_RESULTS_BACKUP }
    return Join-Path (Get-LogDir) 'test-results-backup'
}

function Backup-TestResults {
    param([string]$RepoRoot)
    # 返回实际备份出来的结果根列表（按仓库相对路径镜像到备份目录下，无内容时返回空数组）。
    $backupRoot = Get-BackupDir
    $saved = New-Object System.Collections.Generic.List[string]
    foreach ($rel in @(Get-TestResultsRelPaths)) {
        $src = Join-Path $RepoRoot $rel
        if (-not (Test-Path -LiteralPath $src)) { continue }
        if ($saved.Count -eq 0) {
            if (Test-Path -LiteralPath $backupRoot) {
                Remove-Item -LiteralPath $backupRoot -Recurse -Force -ErrorAction SilentlyContinue
            }
            New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
        }
        $dst = Join-Path $backupRoot $rel
        New-Item -ItemType Directory -Force -Path (Split-Path -Path $dst -Parent) | Out-Null
        Copy-Item -LiteralPath $src -Destination $dst -Recurse -Force -ErrorAction SilentlyContinue
        $saved.Add($dst)
    }
    return @($saved)
}

function Clear-TestResults {
    param([string]$RepoRoot)
    # 回到冷态：删掉结果根，让配置期的时长权重只剩入库画像（与首轮同态）。返回被删掉的根。
    $cleared = New-Object System.Collections.Generic.List[string]
    foreach ($rel in @(Get-TestResultsRelPaths)) {
        $p = Join-Path $RepoRoot $rel
        if (-not (Test-Path -LiteralPath $p)) { continue }
        Remove-Item -LiteralPath $p -Recurse -Force -ErrorAction SilentlyContinue
        $cleared.Add($p)
    }
    return @($cleared)
}

# ---- 自检：不跑 gradle，只验判定逻辑 ----

function Invoke-SelfTest {
    $script:selfTestFailed = 0
    function Assert-True {
        param([bool]$Condition, [string]$Message)
        if ($Condition) { Write-Host "SELFTEST OK   $Message" }
        else { Write-Host "SELFTEST FAIL $Message"; $script:selfTestFailed++ }
    }
    $tmp = Join-Path (Get-LogDir) ('retry-selftest-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Force -Path $tmp | Out-Null

    $raceLog = Join-Path $tmp 'race.log'
    Set-Content -LiteralPath $raceLog -Value 'java.nio.file.ClosedFileSystemException' -Encoding UTF8
    $testFailLog = Join-Path $tmp 'testfail.log'
    Set-Content -LiteralPath $testFailLog -Value "1117 tests completed, 1 failed`n> There were failing tests." -Encoding UTF8
    $compileFailLog = Join-Path $tmp 'compilefail.log'
    Set-Content -LiteralPath $compileFailLog -Value 'e: file:///x.kt:1:1 Unresolved reference' -Encoding UTF8

    Assert-True (Test-RaceInLog $raceLog) '竞态日志判为竞态'
    Assert-True (-not (Test-RaceInLog $testFailLog)) '测试失败日志**不得**判为竞态（旧版误判根因）'
    Assert-True (Test-TestFailureInLog $testFailLog) '测试失败日志判为测试失败'
    Assert-True (-not (Test-TestFailureInLog $compileFailLog)) '编译失败不得判为测试失败'
    Assert-True (-not (Test-TestFailureInLog $raceLog)) '竞态不得判为测试失败'

    $resultsRoot = Join-Path $tmp 'build/test-results'
    $shardDir = Join-Path $resultsRoot 'testShard4'
    New-Item -ItemType Directory -Force -Path $shardDir | Out-Null
    Set-Content -LiteralPath (Join-Path $shardDir 'TEST-a.BFlaky.xml') -Encoding UTF8 `
        -Value '<testsuite><testcase name="x"><failure message="boom"/></testcase></testsuite>'
    Set-Content -LiteralPath (Join-Path $shardDir 'TEST-a.CGreen.xml') -Encoding UTF8 `
        -Value '<testsuite><testcase name="y"/></testsuite>'
    $classes = @(Get-FailedTestClasses $resultsRoot)
    Assert-True ($classes.Count -eq 1) "失败类只挑出 1 个（实得 $($classes.Count)）"
    Assert-True ($classes -contains 'a.BFlaky') '失败类名取到 a.BFlaky'

    # T-GradleRetryScopedRerun 的热态场景：热态 + 失败类重跑的真实姿态是「先提失败类 → 再备份 →
    # 再清盘 → 再重跑」。清盘后本地样本必须消失（重跑才会回到冷态、装箱与首轮一致），而首轮证据
    # 必须只从备份里仍然读得到。旧版不清盘，于是计划被本地样本带偏、--tests 交集为空。
    # 单元素数组被 PowerShell 展平成标量的经典坑：`(Get-TestResultsRelPaths)[0]` 会取到 'b'，
    # Join-Path 于是拼出 "<repo>\b" 这种不存在的路径、失败类零提取（本轮 harness 实测踩过）。
    # 钉住「@(...) 包一层之后取得到完整相对路径」这个用法。
    $relPaths = @(Get-TestResultsRelPaths)
    Assert-True ($relPaths.Count -eq 1) "结果根相对路径 1 条（实得 $($relPaths.Count)）"
    Assert-True ($relPaths[0] -eq 'build\test-results') "结果根相对路径取到完整串（实得「$($relPaths[0])」）"

    $repoLike = Join-Path $tmp 'repo'
    $hotRoot = Join-Path $repoLike 'build\test-results'
    New-Item -ItemType Directory -Force -Path (Join-Path $hotRoot 'testShard3') | Out-Null
    Set-Content -LiteralPath (Join-Path $hotRoot 'testShard3\TEST-a.DHot.xml') -Encoding UTF8 `
        -Value '<testsuite><testcase name="x"><failure message="boom"/></testcase></testsuite>'
    $prevBackupEnv = $env:MPV_TEST_RESULTS_BACKUP
    $env:MPV_TEST_RESULTS_BACKUP = Join-Path $tmp 'backup'
    $hotBackups = @(Backup-TestResults -RepoRoot $repoLike)
    Assert-True ($hotBackups.Count -eq 1) "热态备份产出 1 个落点（实得 $($hotBackups.Count)）"
    Assert-True (@(Get-FailedTestClasses $hotBackups[0]) -contains 'a.DHot') '备份里扫得到失败类 a.DHot'
    Assert-True (-not ($hotBackups[0].StartsWith($repoLike))) '备份落点不在仓库目录内（否则它自己会成为时长权重样本）'
    $clearedRoots = @(Clear-TestResults -RepoRoot $repoLike)
    Assert-True ($clearedRoots.Count -eq 1) "清盘命中 1 个结果根（实得 $($clearedRoots.Count)）"
    Assert-True (-not (Test-Path -LiteralPath $hotRoot)) '清盘后结果根不存在（重跑回到冷态）'
    Assert-True (@(Get-FailedTestClasses $hotRoot).Count -eq 0) '清盘后本地样本扫不到失败类（不会再把分片计划带偏）'
    Assert-True (@(Get-FailedTestClasses $hotBackups[0]) -contains 'a.DHot') '清盘后备份仍能读出失败类（首轮证据不丢）'
    if ($null -eq $prevBackupEnv) { Remove-Item Env:\MPV_TEST_RESULTS_BACKUP -ErrorAction SilentlyContinue }
    else { $env:MPV_TEST_RESULTS_BACKUP = $prevBackupEnv }

    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
    if ($script:selfTestFailed -gt 0) {
        Write-Host "SELFTEST FAILED：$($script:selfTestFailed) 项不通过"
        exit 1
    }
    Write-Host 'SELFTEST PASSED'
    exit 0
}

if ($SelfTest) { Invoke-SelfTest }

if (-not $GradleArgs) {
    Write-Host '缺少 -GradleArgs（例：-GradleArgs ":testShard1 -PgifRecord=false"）'
    exit 2
}

$argList = @($GradleArgs -split '\s+' | Where-Object { $_ -ne '' })
$logDir = Get-LogDir
$repoRoot = (Get-Location).Path
$script:attemptNo = 0
$script:removedCount = 0

function Invoke-Attempt {
    param([string[]]$ExtraArgs = @(), [string]$Label)
    $script:attemptNo++
    $log = Join-Path $logDir ("gradle-run-{0}.log" -f $script:attemptNo)
    if (Test-Path -LiteralPath $log) { Remove-Item -LiteralPath $log -Force }
    $display = (($argList + $ExtraArgs) -join ' ')
    Write-Host ("==> 第 {0} 次尝试（{1}）：./gradlew.bat {2}" -f $script:attemptNo, $Label, $display)
    # 必须收尾 Out-Host：Tee-Object 的输出否则会进入函数输出流，把返回对象变成「字符串数组 + 对象」，
    # 调用方读 $r.Code 就是 null，分流全部走错。
    & ./gradlew.bat @argList @ExtraArgs 2>&1 | Tee-Object -FilePath $log | Out-Host
    return [pscustomobject]@{ Code = $LASTEXITCODE; Log = $log; Label = $Label }
}

function Clear-IdeCaches {
    foreach ($rel in @('.intellijPlatform\layoutIndex', '.intellijPlatform\extracted-plugins')) {
        $p = Join-Path $repoRoot $rel
        if (Test-Path -LiteralPath $p) {
            Remove-Item -LiteralPath $p -Recurse -Force -ErrorAction SilentlyContinue
            Write-Host "已清理项目侧缓存：$p"
        }
    }
    # GRADLE_USER_HOME 在 runner 上有；本机 harness/试跑可能没有——回落 ~/.gradle，免得 Join-Path 抛错
    # 让「清缓存」这一步整段失效（错误只报不中断，重试于是带着坏状态白跑）。
    $gradleHome = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $HOME '.gradle' }
    $caches = Join-Path $gradleHome 'caches'
    Get-ChildItem -Path $caches -Directory -ErrorAction SilentlyContinue | ForEach-Object {
        $td = Join-Path $_.FullName 'transforms'
        if (-not (Test-Path -LiteralPath $td)) { return }
        Get-ChildItem -Path $td -Directory -ErrorAction SilentlyContinue | ForEach-Object {
            $tr = Join-Path $_.FullName 'transformed'
            if (-not (Test-Path -LiteralPath $tr)) { return }
            Get-ChildItem -Path $tr -Directory -Filter 'idea*' -ErrorAction SilentlyContinue | ForEach-Object {
                Remove-Item -LiteralPath $_.FullName -Recurse -Force -ErrorAction SilentlyContinue
                $script:removedCount++
            }
        }
    }
    Write-Host "已清理 IDE 解包目录 $script:removedCount 个（重跑会重新解包）"
}

Write-Host "run-gradle-retry: ./gradlew.bat $GradleArgs"
$first = Invoke-Attempt -Label '原始'
if ($first.Code -eq 0) { exit 0 }

$last = $first
if (Test-RaceInLog $first.Log) {
    Write-Host '::warning::命中 Gradle zip 文件系统竞态（ClosedFileSystemException，非代码缺陷）：停 daemon + 清项目侧 IPGP 缓存与 IDE 解包后重跑'
    & ./gradlew.bat --stop 2>&1 | Out-Null
    Clear-IdeCaches
    $second = Invoke-Attempt -ExtraArgs @('--max-workers=1') -Label '竞态恢复一级'
    if ($second.Code -eq 0) { exit 0 }
    $last = $second

    if (Test-RaceInLog $second.Log) {
        if (-not $env:GITHUB_ACTIONS) {
            Write-Host '本机执行：跳过干净工作树重试（git clean -xdf 会抹掉工作树，仅 CI 上允许）'
        } else {
            Write-Host '::warning::竞态一级未恢复：退到干净工作树（git clean -xdf，保留 .local）重跑'
            & ./gradlew.bat --stop 2>&1 | Out-Null
            git clean -xdf -e .local 2>&1 | Select-Object -Last 5
            $third = Invoke-Attempt -ExtraArgs @('--max-workers=1') -Label '干净工作树'
            if ($third.Code -eq 0) { exit 0 }
            $last = $third
        }
    }
}

# 非竞态失败：测试红只重跑失败类一次（编译已 UP-TO-DATE，约 1 分钟）；其它失败立即退出。
# T-GradleRetryScopedRerun（2026-12-06）：重跑前必须「先提失败类 → 再备份 → 再清盘」。顺序不是
# 风格问题：清盘会抹掉提取失败类的事实源，也会抹掉诊断步骤唯一的证据（见上方 Backup/Clear 注释）。
if (Test-TestFailureInLog $last.Log) {
    $resultsRoot = Join-Path $repoRoot (@(Get-TestResultsRelPaths)[0])
    $failedClasses = @(Get-FailedTestClasses $resultsRoot)
    if ($failedClasses.Count -gt 0) {
        $list = ($failedClasses -join ', ')
        Write-Host "::warning::测试失败（$list）：只重跑失败类一次（编译已 UP-TO-DATE）"
        $backups = @(Backup-TestResults -RepoRoot $repoRoot)
        if ($backups.Count -gt 0) {
            Write-Host "已备份首轮测试结果到 $($backups -join ', ')（诊断与 artifact 优先读这里）"
        } else {
            Write-Host '::warning::首轮没有落盘任何测试结果（build/test-results 不存在），重跑通过也无法与首轮读数对照'
        }
        $cleared = @(Clear-TestResults -RepoRoot $repoRoot)
        if ($cleared.Count -gt 0) {
            Write-Host "已清空 $($cleared -join ', ')（重跑回到冷态：分片/划桶计划与首轮逐位一致）"
        }
        $scoped = @()
        foreach ($cls in $failedClasses) { $scoped += @('--tests', $cls) }
        $retry = Invoke-Attempt -ExtraArgs $scoped -Label '失败类重跑'
        if ($retry.Code -eq 0) {
            Write-Host "::warning::失败类重跑通过，判定为 flaky（已点名，未静默）：$list"
            exit 0
        }
        exit $retry.Code
    }
}

exit $last.Code
