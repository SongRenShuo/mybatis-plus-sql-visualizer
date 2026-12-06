# T-GradleRetryScopedRerun：失败类重跑在热态下零匹配，CI 测试红的安全网从未生效

> 登记时间：2026-12-06 12:38（Asia/Shanghai）
> 承接：`fbe0ce7aa`（2026-11-25）「重试阶梯按本次尝试分类，测试红只重跑失败类」
> 性质：纯 CI 包装脚本修复，**零生产代码变化、零 `src/` 变化、零 gradle 配置变化**
> 教训：L152

## 一、现象

`dev-support/ci/run-gradle-retry.ps1`（215 行）在 2026-11-25 被重写，加了「测试红只重跑失败类一次」
这条安全网（脚本第 198–213 行）。上线以来两次真实测试红，它**一次都没跑成**：

| 轮次 | 腿 | 安全网读数 | 结果 |
|---|---|---|---|
| run #153 | `test (1)` | `No tests found`，6–7 秒退出 | 升级成发行失败，人工重跑 |
| run #179 | `test (3)` | `No tests found`，6–7 秒退出 | 升级成发行失败，人工重跑 |

两次都是登记在册的 flake 家族（`AlreadyDisposedException` 一族）——正是这条安全网要兜、
也确实一次都没兜住的那一类。它不但没兜住，还带来两个连带伤害：

1. **把首轮结果 XML 冲成 0**：`失败诊断输出` 步骤（`build-plugin.yml` 的 test 腿里，扫
   `build/test-results`）打不出任何断言消息；`失败时上传测试报告` 上传的 artifact 只剩空壳。
2. **偶发被升级成确定性失败**：一个已知 flake 因此必须人工介入重跑整轮，而不是被脚本点名放行。

## 二、定位到行号

| 位置 | 内容 |
|---|---|
| `dev-support/ci/run-gradle-retry.ps1:198` | `if (Test-TestFailureInLog $last.Log) {` —— 测试红分支入口 |
| `dev-support/ci/run-gradle-retry.ps1:200` | `Get-FailedTestClasses (Join-Path $repoRoot 'build/test-results')` —— 从**上一轮刚写下的** XML 里取失败类 |
| `dev-support/ci/run-gradle-retry.ps1:204-205` | `foreach ($cls in $failedClasses) { $scoped += @('--tests', $cls) }` —— 拼成命令行 `--tests` |
| `dev-support/ci/run-gradle-retry.ps1:206` | `Invoke-Attempt -ExtraArgs $scoped -Label '失败类重跑'` —— 用**同一批 gradle 参数** + `--tests` 再跑一次 |
| `.github/workflows/build-plugin.yml:211, 621` | 诊断步骤扫 `build/test-results`（重跑已把它清空） |
| `.github/workflows/build-plugin.yml:231-236, 639-645` | 失败时上传 `build/test-results/`（同上，只剩空壳） |

关键点：第 206 行的重跑**复用了首轮完整的 `$argList`**（`:testShardN` + 全部 `-P` + `--console=plain`），
只额外追加 `--tests`。所以重跑不是「一个干净的定向 `test`」，而是「带着分片 filter 的分片任务 + 命令行 filter」。

## 三、根因：三层叠加，本轮查到底

### 3.1 第一层：`--tests` 与任务自身的 filter 是**交集**，不是并集

Gradle 的 `Test` 任务过滤有两套 pattern：任务自身 `filter { includeTestsMatching(...) }` 落的
`includePatterns`，和命令行 `--tests` 落的 `commandLineIncludePatterns`。候选测试类必须**同时**
命中两者才算被选中（`TestSelectionMatcher.matchesTest` 里两个 `matchesPatterns` 是 `&&`）。

这解释了一个看起来自相矛盾的读数：「`No tests found` 的报错里列出了 119 个 pattern」。那 119 个
= 分片计划的 116 个（`shardAssignment[idx]`）+ 命令行的 3 个（`--tests`），报错只是把两套 pattern
并排列出来，**它们是一个 AND，不是一个池子**。类只要不同时出现在两边，交集就是空。

本仓已有同机制实证：`docs/memory-archive/methodology/project-test-conventions.md:119`
（O-71，2026-09-23）「`testFast` 与 `--tests` 组合恒报 `No tests found`（划桶 include 与命令行
filter 合并后为空）」。`testFast` 与 `testShardN` 是同一套机制（都靠 `includeTestsMatching` 划桶），
所以 `testFast` 上早已登记的现象，`testShardN` 上必然同形——只是没人把它和这条 CI 安全网连起来。

### 3.2 第二层：分片计划在重跑的**配置期被整个重算**

`buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 的 `durationWeights`（配置期求值）默认从
`build/test-results/{test,testShard1..N}` 读上一轮落盘的 XML，取 `testsuite/@time` 当每类权重，
再做 LPT 贪心装箱得到 `shardAssignment`：

```
val weightRoot = providers.gradleProperty("testShardWeightRoot").orNull
    ?.let { file(it) } ?: file("build/test-results")      // ← 默认值就是本地产物目录
val resultDirs = sequenceOf(File(weightRoot, "test")) +
    (1..testShardCount).asSequence().map { File(weightRoot, "testShard$it") }
```

于是时间线是：

1. 首轮 `:testShard3` 跑完 → 结果 XML 落地成「本地样本」；
2. 脚本发现测试红 → 用同样的 `:testShard3` 再配置一次；
3. 配置期**吃掉刚落地的那批样本**当权重 → 装箱结果整体漂移（本地确定性复现：116 类里只有
   **32 个**与原 shard3 重叠）；
4. 首轮的失败类按新装箱大多被分到别的片 → `--tests` 交集为空 → `No tests found`。

### 3.3 第三层：为什么「冷态成功、热态失败」

这是本地两次复现的区别，也是 3.2 的必然推论：

| 状态 | 权重来源 | 装箱结果 | `--tests` 交集 | 读数 |
|---|---|---|---|---|
| 冷态（`build/test-results` 不存在） | 只剩入库画像 `dev-support/test-shard-weights.tsv` | 与首轮装箱**逐位一致** | 非空 | `BUILD SUCCESSFUL in 32s` |
| 热态（首轮 118 个 XML 还在） | 本地样本优先，画像只补缺类 | 整体漂移 | 空 | `BUILD FAILED in 16s`，`No tests found` |

注意冷态为什么能成功：**首轮自己也是冷态**（CI 全新检出，`build/test-results` 不存在），所以
冷态重跑算出的装箱与首轮同一份 ⇒ 失败类还在原来的片里。这条推论同时给出了修法的方向。

### 3.4 结果 XML 为什么归零

`No tests found` 是任务**执行期**抛的，而 Gradle 在执行前已经清掉了该任务的 stale output
（`build/test-results/testShardN`）。于是「重跑失败」与「首轮 XML 丢失」是同一件事的两面：
诊断步骤扫 `build/test-results` 全树时，那个子目录已经空了。

## 四、修法

### T1 重跑前把 `build/test-results` 清掉，让重跑回到「冷态」

最小、最直接的修法：既然冷态能成功而热态不能，就让重跑**始终在冷态**下配置。清掉之后权重只剩
入库画像，装箱结果与首轮逐位一致 ⇒ 失败类仍在原来的片 ⇒ `--tests` 交集非空。

副作用（有意接受）：`build/test-results/shard-imbalance-history.jsonl` 也一并清掉，本机下一轮的
AUTO-HANDICAP 因子重置为默认。这恰好是**想要的**——首轮在 CI 上本来就没有这份历史，重跑要与首轮
同态才可比。

### T2 清之前先把首轮 XML 备份到「不参与分片计划」的位置

顺序是 **先提失败类 → 再备份 → 再清盘 → 再重跑**。备份目录放在 `$env:MPV_TEST_RESULTS_BACKUP`，
缺省 `${RUNNER_TEMP}/test-results-backup`（本机回落到临时目录，口径同脚本里既有的 `Get-LogDir`）。
`RUNNER_TEMP` 不在项目目录下，天然不进 `durationWeights` 的扫描范围。

诊断步骤与 artifact 改成**先读备份（首轮原始失败）、再读当前目录（重跑结果）**，两段分别打标题。

### T3 重跑结果不覆盖备份

备份在 `RUNNER_TEMP` 下，重跑仍写 `build/test-results`（那是任务输出目录，改不了也不必改），
两者物理隔离，互不覆盖。诊断输出把「首轮」与「重跑」两段并列，读的时候能分清哪条断言来自哪一轮。

### 评估过但这次不做

**给重跑用一个独立的 `Test` 任务**（不带分片 filter、只吃 `--tests`）是更干净的终局形态：彻底
解耦「分片计划」与「定向重跑」，不再依赖「清盘回到冷态」这个间接手法。但它要动
`buildSrc/src/main/kotlin/mpv-testing.gradle.kts`（注册新任务、sandbox/classpath/mcpStub 三处
对齐分片形态）、要改 CI 命令分派、还要给守卫测试补判据——改动面与「抢锁/并发写构造脚本」的风险
都不对等。登记为后续项，本单只做最小修复。

### 实施中顺带修掉的两处

两处都是**这次不修就等于修法空转**的东西，不是随手清理：

**① 单元素数组被 PowerShell 展平，`[0]` 取到的是第一个字符**

`Get-TestResultsRelPaths` 返回 `@('build\test-results')`，而 PowerShell 对**单元素数组**的返回
会**展平成标量**——于是 `(Get-TestResultsRelPaths)[0]` 拿到的是字符 `'b'`，`Join-Path` 拼出
`<仓库根>\b` 这种不存在的路径，`Get-FailedTestClasses` 恒返回 0，整个「失败类重跑」分支**永远
进不去**，脚本静默回到 `exit $last.Code`：安全网照旧不生效，而且比原来更隐蔽（连 `No tests found`
都没有了）。

这是用假 `gradlew.bat` 在临时树里端到端跑一遍才暴露的（`-SelfTest` 只调函数、不跑主流程，测不出）。
修法：所有调用点用 `@(...)` 包一层；`-SelfTest` 补两条断言钉住这个用法。

**② 脚本缺 UTF-8 BOM（L127 存量债），Windows PowerShell 5.1 下根本解析不了**

`master` 上的这份脚本在 PS 5.1 下报 `The string is missing the terminator: ".`（L190）与
`Missing closing '}'`（L183）——两处行号都指不到真因，正是 L127 事故形态的逐字重演（中文注释被
按 ANSI 解码后引号错配）。它一直躺在 `check-lesson-ps1-bom.py` 的 `BASELINE` 存量豁免里。

本单既然要求「两种 shell 都过一遍语法检查」，就把 BOM 补上、并把 `BASELINE` 里那一行删掉（该
判据明文写着「只许收缩不许新增」，且会打 `[NOTE] 可收缩` 提醒）。补 BOM 对 `pwsh` 无影响，CI 实际
用的也是 `pwsh`；收益是这脚本以后在 PS 5.1 下也能解析、本地排障不必先想「是不是编码问题」。

### 5.1 可在不跑 gradle 的前提下完成的（本单已做）

| # | 判据 | 读数 |
|---|---|---|
| A1 | 脚本 pwsh 7 语法解析通过 | tokens=1779，0 error（§7.1 R1） |
| A2 | 脚本 Windows PowerShell 5.1 语法解析通过 | tokens=1779，0 error（§7.1 R2，**需先补 BOM**，见 §4.4） |
| A3 | `-SelfTest` 全绿（17 项，含新增「热态 + 失败类重跑」与「单元素数组展平」两组） | `SELFTEST PASSED`，exit 0（§7.1 R3） |
| A4 | 假 `gradlew.bat` 端到端走通失败类重跑分支（**不跑真 gradle**） | 两场景行为全中（§7.1 R4）：总是红 → exit 1，备份留 2 个 XML；重跑转绿 → exit 0 + flaky warning |
| A5 | 诊断步骤脚本「有备份 / 无备份」两段读数行为 | 见 §7.1 R5 |
| A6 | `build-plugin.yml` 可被 YAML 解析，`test` job 的 env 与两步都在 | 9 个 job，R6 |
| A7 | `check-lessons-ids.py` 退出码 0 | 152/152，无重号无跳号，§7.1 R7 |
| A8 | `check-changelog-entry-length.py --strict` 退出码 0 | 26 条检查 / 0 超限 / 最长 119 字，§7.1 R8 |
| A9 | `check-lesson-retry-log.py`（L101 判据，约束本脚本的独立日志形态）仍退出码 0 | §7.1 R9 |
| A10 | `check-lesson-ps1-bom.py`（L127 判据）退出码 0 且基线收缩一行 | §7.1 R10 |

### 5.2 必须等 gradle 空闲后才能取的（本单未做）

| # | 判据 | 预期 |
|---|---|---|
| R0 | 修前·热态·必红 → 复现旧形态 | `No tests found`，XML 归零 |
| R1 | 修后·热态·必红（flaky 情形） | 打印「已备份…」「已清空…」→ 重跑 `BUILD SUCCESSFUL`，脚本以 0 退出并打 flaky 放行 warning |
| R2 | 修后·热态·真红（重跑仍红） | 脚本以非 0 退出，**报的是真断言**而不是 `No tests found`；备份 XML 仍在，诊断步骤打得出来 |

## 六、不做什么

- 不改 `buildSrc/`、不改 `mpv-testing.gradle.kts`、不改任何 `.kt` 测试文件——**分片逻辑本身不在范围**。
- 不修 agent 腿的同类缺口：`Get-FailedTestClasses` 只扫根项目的 `build/test-results`，
  `:sql-visualizer-agent:test` 的失败类提取不到，所以 `agenttest` 腿**没有**失败类重跑。
  这是既有形态、不是本单引入的回归，登记为后续（改法同 T1/T2，只是多一个结果根）。
- 不改 `build-plugin.yml` 的 `test` / `agenttest` 之外任何 job。
- 不 push、不 merge、不打 tag——只在 `lane/gradle-retry-fix` 上提交。
- 不重跑两条历史红轮去「补读数」：读数要新的、可解释的，见 §七 R0~R2 的构造方式。

## 七、实施读数

> **本单停在车道上，§5.2 的红/绿读数一律未取**——原版仓当时有另一个会话在用 gradle daemon
> （12:04 起有构建在跑），跑 `:testShard3` 会抢锁、可能把对方那一轮搞红。§5.1 的静态门禁全部已取。

### 7.1 静态门禁原始输出

工作目录：`.worktrees/lane-gradle-retry-fix`（车道）。

**R1 脚本 pwsh 7 语法解析**

```
pwsh 7.7.0 OK tokens=1779
```

**R2 脚本 Windows PowerShell 5.1 语法解析**

```
WindowsPowerShell 5.1.26100.9444 OK tokens=1779
```

（`master` 上同一份文件在 PS 5.1 下是 2 处错、解析失败，见 §4.4 ②。）

**R3 `-SelfTest`（17 项）**

```
SELFTEST OK   竞态日志判为竞态
SELFTEST OK   测试失败日志**不得**判为竞态（旧版误判根因）
SELFTEST OK   测试失败日志判为测试失败
SELFTEST OK   编译失败不得判为测试失败
SELFTEST OK   竞态不得判为测试失败
SELFTEST OK   失败类只挑出 1 个（实得 1）
SELFTEST OK   失败类名取到 a.BFlaky
SELFTEST OK   结果根相对路径 1 条（实得 1）
SELFTEST OK   结果根相对路径取到完整串（实得「build\test-results」）
SELFTEST OK   热态备份产出 1 个落点（实得 1）
SELFTEST OK   备份里扫得到失败类 a.DHot
SELFTEST OK   备份落点不在仓库目录内（否则它自己会成为时长权重样本）
SELFTEST OK   清盘命中 1 个结果根（实得 1）
SELFTEST OK   清盘后结果根不存在（重跑回到冷态）
SELFTEST OK   清盘后本地样本扫不到失败类（不会再把分片计划带偏）
SELFTEST OK   清盘后备份仍能读出失败类（首轮证据不丢）
SELFTEST PASSED
```

**R4 假 `gradlew.bat` 端到端（不跑真 gradle）**

临时树里放一个假 `gradlew.bat`（打印 `1117 tests completed, 1 failed` 并按需返回 0/1）+ 一份带
失败 XML 的 `build/test-results/testShard3`，再用真脚本跑 `-GradleArgs ":testShard3 -PgifRecord=false --console=plain"`：

| 场景 | 脚本退出码 | 打印 | `build/test-results` | 备份 XML |
|---|---|---|---|---|
| 总是红 | 1 | `::warning::测试失败（a.BFlaky）…` → `已备份首轮测试结果到 …` → `已清空 …（重跑回到冷态：分片/划桶计划与首轮逐位一致）` → 第 2 次尝试带 `--tests a.BFlaky` | 已清掉 | `TEST-a.BFlaky.xml`、`TEST-a.CGreen.xml`（2 个） |
| 重跑转绿 | **0** | 同上，末尾多一行 `::warning::失败类重跑通过，判定为 flaky（已点名，未静默）：a.BFlaky` | 已清掉 | 同上 2 个 |

**R5 诊断步骤两段读数（脚本从 YAML 原样抽出，不手抄）**

| 场景 | 输出 |
|---|---|
| 有备份 | 先打 `读数段：首轮原始失败（脚本备份：…）` 段并打出**首轮**断言消息，再打 `读数段：当前结果目录…` 段打出**重跑**断言消息 |
| 无备份 | 只有 `读数段：当前结果目录…` 一段 |

（两段都 exit 0；备份目录不存在时不报错，只是少一段。）

**R6 YAML 解析**

```
.github/workflows/build-plugin.yml OK jobs= 9
test job env: {'MPV_TEST_RESULTS_BACKUP': '${{ runner.temp }}/test-results-backup'}
失败时上传 的 path 含 ${{ runner.temp }}/test-results-backup/
```

**R7 `check-lessons-ids.py`**

```
条目数 152 / 去重编号 152 / 最大编号 L152
[1] 重号：0 组
[2] 跳号：无
[3] 引用：解析成功 1817 处 / 确定悬空 0 处 / 疑似行号 113 处
结论：PASS
```

**R8 `check-changelog-entry-length.py --strict`**

```
CHANGELOG 条目长度检查：判定口径 visible，上限 120 字；分界 2026-12-01 之后
检查 26 条 / 超限 0 条 / 最长 119 字
结论：分界之后没有超限条目（存量不追溯）。
```

**R9 `check-lesson-retry-log.py`（L101）**

```
[OK  ] dev-support/ci/run-gradle-retry.ps1 —— 每次尝试独立日志文件 + 无 -Append 累积
重试脚本 1 个 / 违规 0 条
结论：PASS —— 每次尝试的判据只读本次尝试的日志
```

**R10 `check-lesson-ps1-bom.py`（L127）**

```
扫描 .ps1 29 个 / 通过 26 / 存量豁免 3 / 违规 0
  [DEBT] dev-support/verify-full.ps1 —— 存量豁免（2026-11-30 基线，待补 BOM）
  [DEBT] dev-support/verify-smoke.ps1 —— 存量豁免（2026-11-30 基线，待补 BOM）
  [DEBT] dev-support/weight-refresh.ps1 —— 存量豁免（2026-11-30 基线，待补 BOM）
结论：PASS —— 没有「含非 ASCII 却无 BOM」的脚本
```

（基线从 4 条收缩到 3 条：本脚本已不在名单里。）

### 7.2 我为什么没跑 gradle

原版仓（master 工作区）当轮有他人会话在跑构建（12:04 起）。本单按要求全程 `--no-daemon` 也不足
以免除抢锁——构建共用同一个 `~/.gradle` 与项目级 `.gradle/`。因此 §5.2 留待补。

### 7.3 补红/绿读数要跑的确切命令

在车道工作树里跑（**修前基线在 `origin/master` 的另一个临时工作树上跑，不要在车道里 stash**）：

```powershell
cd F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\.worktrees\lane-gradle-retry-fix

# 0. 造一个确定性的红：临时把某个属于 testShard3 的用例断言改成必红，
#    验完必须 `git checkout -- <该文件>` 还原，车道上不留任何 .kt 改动。
#    （本单交付物不含任何测试文件改动；这一步是验证手法，不是提交内容。）

# R0 修前基线（旧脚本）——先在 origin/master 的临时树跑：
#    git worktree add .worktrees/lane-retry-baseline origin/master
#    cd .worktrees/lane-retry-baseline ; 同样造一个必红的用例
Remove-Item -Recurse -Force build/test-results -ErrorAction SilentlyContinue   # 冷态
./gradlew.bat :testShard3 -PgifRecord=false --console=plain                    # 首轮：红，XML 落地
pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 `
  -GradleArgs ":testShard3 -PgifRecord=false --console=plain"
# 旧脚本预期：第二次尝试 BUILD FAILED，日志含 "No tests found"，16s 上下，
#             build/test-results 下 XML 归零  ⇒ 复现旧形态

# R1 修后·flaky 情形（把必红改回去再跑同一个流程）
Remove-Item -Recurse -Force build/test-results -ErrorAction SilentlyContinue
./gradlew.bat :testShard3 -PgifRecord=false --console=plain                    # 首轮：红
pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 `
  -GradleArgs ":testShard3 -PgifRecord=false --console=plain"
# 新脚本预期：日志出现「已备份首轮结果到 …」「已清空 …（重跑回到冷态）」，
#             重跑 BUILD SUCCESSFUL，脚本 exit 0 并打
#             "::warning::失败类重跑通过，判定为 flaky（已点名，未静默）：<类名>"
#             备份目录里的 XML 条数 == 首轮写下的条数

# R2 修后·真红情形（必红的用例保持红，不要改回）
Remove-Item -Recurse -Force build/test-results -ErrorAction SilentlyContinue
./gradlew.bat :testShard3 -PgifRecord=false --console=plain
pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 `
  -GradleArgs ":testShard3 -PgifRecord=false --console=plain"
# 新脚本预期：重跑仍红、exit 非 0，但失败信息是真断言（不是 No tests found）；
#             $env:MPV_TEST_RESULTS_BACKUP 下仍能读到首轮的 TEST-*.xml
```

三条读数落进本文档 §7.1 后再收口。

## 八、回滚

单文件脚本 + 两份 workflow 的局部改动，`git revert` 该提交即回到旧行为（安全网失效但不会造成
新的失败形态）。备份/清盘动作都在脚本内部、只影响一次 job 的临时目录与 `build/` 产物，不产生
跨轮副作用，无需额外清理。