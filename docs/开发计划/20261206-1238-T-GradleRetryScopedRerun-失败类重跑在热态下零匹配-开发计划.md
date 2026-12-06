# T-GradleRetryScopedRerun：失败类重跑在热态下零匹配，CI 测试红的安全网从未生效

> 登记时间：2026-12-06 12:38（Asia/Shanghai）
> 承接：`fbe0ce7aa`（2026-11-25）「重试阶梯按本次尝试分类，测试红只重跑失败类」
> 性质：纯 CI 包装脚本修复，**零生产代码变化、零 `src/` 变化、零 gradle 配置变化**
> 教训：L153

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

### 5.2 必须等 gradle 空闲后才能取的（2026-12-06 18:11–18:55 已取，原始读数见 §7.3）

| # | 判据 | 预期 | 实测 | 结论 |
|---|---|---|---|---|
| R0 | 修前·热态·必红 → 复现旧形态 | `No tests found`，XML 归零 | CI 语义那一轮：**XML 归零成立**（115→1），但**`No tests found` 未出现**（失败类重跑执行到红类、报真断言、exit 1）。另一轮（首轮在脚本外手动跑）失败类漂出，整片重跑**静默转绿**（exit 0、无 warning）。`No tests found` 本身由 §7.3.2 的 R1-b 对照直接复现 | **旧脚本不达标**（两种损害形态都实测到了）；与预期的差别如实登记在 §7.3.2 |
| R1 | 修后·热态·必红（flaky 情形） | 打印「已备份…」「已清空…」→ 重跑 `BUILD SUCCESSFUL`，脚本以 0 退出并打 flaky 放行 warning | §7.3 原文构造走不到该支（读数不验修复，已登记）。改用拆分验证：同一热态、同一条 `--tests` 命令，**不清盘 → `No tests found`/exit 1**，**清盘 → `BUILD SUCCESSFUL`/exit 0、该类 4/4 绿** | **修复有效性达标**；**端到端的 flaky 判定（exit 0 + warning）本轮未取到**，该支仍只有 `-SelfTest` 覆盖 |
| R2 | 修后·热态·真红（重跑仍红） | 脚本以非 0 退出，**报的是真断言**而不是 `No tests found`；备份 XML 仍在，诊断步骤打得出来 | 逐条成立：exit 1；`ComparisonFailure`（`No tests found` 0 次）；打印「已备份/已清空」；备份 115 个 XML 含 1 个 `<failure>`、在仓库外、未被重跑覆盖；两次尝试装箱**逐字相同** | **达标** |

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
>
> **更新（2026-12-06 18:55）**：§5.2 的 R0/R1/R2 已用真 gradle 补取，原始读数、现场清点与
> 两处「与预期不符」的如实登记都在 **§7.3.1 / §7.3.2**。结论一句话：R2 达标；R1 修复有效性
> 达标但端到端 flaky 判定未取到；R0 旧脚本不达标（这是预期的方向），但复现形态与原预期只对上一半。
> 本条上方这段「未取」的说明保留原文，作为当时停下的原因记录。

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
条目数 153 / 去重编号 153 / 最大编号 L153
[1] 重号：0 组
[2] 跳号：无
[3] 引用：解析成功 5527 处 / 确定悬空 0 处 / 疑似行号 343 处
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

### 7.2 我为什么当时没跑 gradle

原版仓（master 工作区）当轮有他人会话在跑构建（12:04 起）。本单按要求全程 `--no-daemon` 也不足
以免除抢锁——构建共用同一个 `~/.gradle` 与项目级 `.gradle/`。因此 §5.2 当时留待补。
（**后已于同日 18:11–18:55 补取**，见 §7.3.1 / §7.3.2。）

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

三条读数已取，落在本文档 **§7.3.2**（取数时发现上面 R1 的构造方式走不到失败分支、R0 的预期
形态与实测只对上一半，两处都如实登记在 §7.3.1 / §7.3.2，上面的命令保留原文不改）。

### 7.3.1 取数现场清点（2026-12-06 18:00，跑之前）

续跑前先把现场查清，四项读数如下（都是磁盘/git 事实，不靠记忆）：

| 项 | 现场实况 |
|---|---|
| 车道工作树 `.worktrees/lane-gradle-retry-fix` | `git status --porcelain` 0 行，HEAD=`31ba9044b`；**没有待还原的 `.kt` 改动** |
| 修前树 `.worktrees/lane-retry-baseline` | 挂在 `origin/master`=`24a1e1513`（detached）；**遗留 1 处未还原的 `.kt`**（`log/ProjectTypeDetectorTest.kt`，前一轮造的红），已 `git checkout --` 还原到 0 行 |
| `build/test-results` | 车道：热态，115 个 XML 全在 `testShard3/`、mtime 16:45:32（16:36 那轮 `:testShard3` 的**绿**结果）；修前树：目录不存在（冷态） |
| gradle daemon | PID 78572（9.7.0，12:04 起）存活但自 17:02:36 起**空闲**，之后只有心跳；无其它构建在跑 |

**前两轮被中断前没有取到任何一组 R0/R1/R2**，三组都是本轮新取。依据：daemon 日志
`daemon-78572.out.log` 里落在两条车道上的构建只有两次，且两次都是 `BUILD SUCCESSFUL`
（16:36 车道 `in 9m 34s`、16:54 修前树 `in 7m 50s`）——首轮没红，说明红没造在会执行的类上。

**为什么前一轮的红没造出来（已定位，影响取数方法）**：分片计划是配置期按权重贪心装箱
算的（`mpv-testing.gradle.kts` 的 `durationWeights`：本地 `build/test-results` XML 的样本**优先**于
入库画像 `dev-support/test-shard-weights.tsv`），类到片的映射在冷/热两态之间会整体重排；
而 `:testShard3` 只执行 testShard3，红若造在**起跑那一态**不属于 testShard3 的类上，首轮照样绿。
16:54 那轮修前树的装箱读数是 `shard1=243.2s/115 … shard5=243.2s/122classes`，它起跑时的冷/热
状态已无法从磁盘确证（当时的 XML 被后续轮覆盖），**该轮红为何没出来本轮不下结论**；
能确定的只有「首轮绿 ⇒ 重跑根本不会触发」。

**两棵树的装箱不一样，选类必须按树分别算**：master 与车道的入库画像 `test-shard-weights.tsv`
相差 1700+ 行，同一个类在两棵树里落位可以相反：

| 类 | 修前树（master 画像）冷态 → 热态 | 车道树（车道画像）冷态 → 热态 |
|---|---|---|
| `log.ProjectTypeDetectorTest` | shard3 → shard5 | shard4 → shard3 |
| `history.V75ParamSnapshotSerializerProbeTest` | shard2 → shard3 | shard3 → 漂出 |

（本轮第一次 R0 首轮就是把车道树的结论套到修前树上、改了 `V75…` 才首轮不红的，
`exit=0 / BUILD SUCCESSFUL in 4m 39s`；该次读数作废，不计入 R0。）

**本轮选类方法（不靠推断，靠复算）**：按 `mpv-testing.gradle.kts` 原算法写只读模拟器复现装箱，
在两棵树上都与真 gradle 日志逐字一致——车道树冷态
`shard1=153.9s/116 … shard3=153.9s/115 shard4=153.9s/118 …`、修前树冷态
`shard1=243.2s/115 … shard3=243.2s/115 shard4=243.2s/114 shard5=243.2s/122`；且冷态 shard3
的 115 个类与各自磁盘上的 XML 清单**逐类相同**（模拟器在两棵树上都可信）。由此得到：

- 修前树冷态 shard3 的 115 个类里，**91 个**在热态下漂出 testShard3（车道树是 88/115）——这才是旧缺陷的触发面；
- R0（修前树）造红的类取 `cn.song.mybatisplus.visualizer.log.ProjectTypeDetectorTest`
  （该树冷态在 shard3、热态漂到 shard5）；
- R1/R2（车道树）造红的类取 `cn.song.mybatisplus.visualizer.history.V75ParamSnapshotSerializerProbeTest`
  （该树冷态在 shard3、热态漂出；124 行、JUnit `@Test`、无剪贴板亲和）。

造红手法：把该类一条断言改成必红（1 行改动），得到一条**真断言失败**；每组跑完
`git checkout --` 还原，不留 `.kt` 改动。每组都从显式冷态起（先删 `build/test-results`），
三条读数各自自洽、可解释。首轮命令在 §7.3 原命令基础上加了 `--max-workers=2`（本机限流要求）。

### 7.3.2 R0/R1/R2 原始读数

> 取数时间 2026-12-06 18:11–18:30，本机，daemon 9.7.0（PID 78572），`--max-workers=2`。
> 每条 gradle 的完整输出留在系统临时目录（不进仓库），下面只摘关键行与 exit 码。

**R0 修前基线（修前树 `.worktrees/lane-retry-baseline` = `origin/master` `24a1e1513`，旧脚本）**

造红：`log/ProjectTypeDetectorTest.kt` 第 24 行断言改为 `assertTrue("T-GradleRetryScopedRerun-DETERMINISTIC-RED-R0", false)`。

① 首轮（显式冷态：先删 `build/test-results`）：

```
./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
testShards: 5 shards duration-balanced, loads=shard1=243.2s/115classes shard2=243.2s/115classes shard3=243.2s/115classes shard4=243.2s/114classes shard5=243.2s/122classes
ProjectTypeDetectorTest > test空项目探测不抛异常_返回null或UNSUPPORTED兜底 FAILED
    junit.framework.AssertionFailedError: T-GradleRetryScopedRerun-DETERMINISTIC-RED-R0
        at cn.song.mybatisplus.visualizer.log.ProjectTypeDetectorTest.test空项目…(ProjectTypeDetectorTest.kt:24)
1003 tests completed, 1 failed, 3 skipped
> There were failing tests. See the report at: file:///…/lane-retry-baseline/build/reports/tests/testShard3/index.html
BUILD FAILED in 4m 52s
31 actionable tasks: 8 executed, 23 up-to-date
exit=1   （18:19:26 → 18:24:19）
```

落地：`build/test-results/testShard3/` 115 个 XML；失败类 XML 含
`<failure message="junit.framework.AssertionFailedError: T-GradleRetryScopedRerun-DETERMINISTIC-RED-R0" …>`。

② 旧脚本重跑（紧接 ①，此时 `build/test-results` 有 115 个 XML = **热态**）：

```
pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs ":testShard3 -PgifRecord=false --console=plain --max-workers=2"
run-gradle-retry: ./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
==> 第 1 次尝试（原始）：./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
testShards: 5 shards duration-balanced, loads=shard1=247.4s/115classes shard2=247.4s/115classes shard3=247.4s/114classes shard4=247.4s/122classes shard5=247.4s/115classes
BUILD SUCCESSFUL in 4m 39s
exit=0   （18:25:12 → 18:29:53）
```

读数核对：本轮日志里 `ProjectTypeDetectorTest` 出现 **0 次**（整轮没执行）；跑完后
`build/test-results/testShard3/` 114 个 XML、全部 mtime 18:29:51、含 `<failure>` 的 **0 个**——
首轮的失败证据被覆盖。

**R0 结论：旧脚本不达标，但复现的形态与 §5.2 预期的不一样，如实登记两种差别：**

- 实测形态 = **真红被静默放行成绿**：热态下重新装箱，失败类漂出 testShard3，整片重跑不执行它，
  `BUILD SUCCESSFUL`、脚本 exit 0，且**不打任何 `::warning::`**（日志里没有 warning 行）。
  首轮 XML 同样归零。
- §5.2 预期形态 = `No tests found` + XML 归零。**本轮没有走到这一步**：`No tests found` 只在
  脚本的「`--tests <失败类>` 重跑」那一支才出现，而那一支的前提是脚本的第一次尝试也红；
  本轮第一次尝试就绿了，直接 `exit 0`。
- 差别来源（方法层面，如实说明）：§7.3 的命令把「首轮」和「脚本」拆成两次调用，于是脚本的
  第一次尝试本身就是一次**热态整片重跑**；CI 上脚本的第一次尝试是冷态首轮（红），
  失败类重跑是第二次尝试——路径不同。**CI 语义下的 R0（脚本一次调用包办首轮+失败类重跑）
  本轮未取**，见下方补跑。

（R1/R2 见下。）

**R0 补跑：CI 语义（修前树，旧脚本，显式冷态起，脚本一次调用包办首轮 + 失败类重跑）**

```
pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs ":testShard3 -PgifRecord=false --console=plain --max-workers=2"
==> 第 1 次尝试（原始）：./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
testShards: 5 shards duration-balanced, loads=shard1=243.2s/115classes shard2=243.2s/115classes shard3=243.2s/115classes shard4=243.2s/114classes shard5=243.2s/122classes
1003 tests completed, 1 failed, 3 skipped
BUILD FAILED in 4m 19s
::warning::测试失败（cn.song.mybatisplus.visualizer.log.ProjectTypeDetectorTest）：只重跑失败类一次（编译已 UP-TO-DATE）
==> 第 2 次尝试（失败类重跑）：./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2 --tests cn.song.mybatisplus.visualizer.log.ProjectTypeDetectorTest
testShards: 5 shards duration-balanced, loads=shard1=242.6s/122classes shard2=242.6s/114classes shard3=242.6s/115classes shard4=242.6s/115classes shard5=242.6s/115classes
ProjectTypeDetectorTest > test空项目探测不抛异常_返回null或UNSUPPORTED兜底 FAILED
2 tests completed, 1 failed
BUILD FAILED in 29s
exit=1   （18:31:02 → 18:35:53）
```

跑完后 `build/test-results/testShard3/` 只剩 **1 个** XML（`TEST-…ProjectTypeDetectorTest.xml`）——
首轮 115 个被冲掉，**「XML 归零」这一半成立**。

**R0 补跑结论：只复现了一半，如实登记——**

| §5.2 对 R0 的预期 | 实测 |
|---|---|
| `No tests found` | **未出现**。失败类重跑实际执行了红类（`2 tests completed, 1 failed`），报的是真断言 |
| XML 归零 | **成立**（115 → 1，首轮证据被冲掉） |
| （隐含）脚本非 0 退出 | 成立，exit=1 |

为什么这次没漂出：热态装箱吃的是「重跑那一刻磁盘上那批 XML 的逐类耗时」。第 2 次尝试的装箱
确实是热态形态（`shard1=242.6s/122classes`——冷态时 122 类的那片是 shard5，整体重排了），
但 `ProjectTypeDetectorTest` 在这次重排后**恰好仍落在 testShard3**，`--tests` 交集非空。
对照：前面「② 旧脚本重跑」那一轮（样本是另一批耗时）它漂出了 shard3。**同一类、同一脚本，
两轮结果相反** ⇒ `No tests found` 是随样本逐轮变化的**概率形态**，不是必现。

对旧脚本损害面的如实归纳（两轮合并）：

- 漂出时：整片重跑不执行失败类 → **静默转绿**（§7.3.2 ② 那轮，exit 0、无 warning）；
  或在失败类重跑支线命中 `No tests found`（本单 §一/§三记录的历史形态，本轮未复现）；
- 没漂出时：失败类重跑照常执行、报真断言（本轮）；
- 两种情况**首轮 XML 都归零**，诊断步骤与 artifact 拿不到首轮全景。

---

**R1 修后·热态·flaky 情形（车道树 `.worktrees/lane-gradle-retry-fix` = `31ba9044b`，新脚本）**

造红：`history/V75ParamSnapshotSerializerProbeTest.kt` 第 52 行 `assertEquals` 的期望值改为
`"T-GradleRetryScopedRerun-DETERMINISTIC-RED"`。

① 首轮（显式冷态：先删 `build/test-results`）：

```
./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
testShards: 5 shards duration-balanced, loads=shard1=153.9s/116classes shard2=153.9s/116classes shard3=153.9s/115classes shard4=153.9s/118classes shard5=153.9s/116classes
V75ParamSnapshotSerializerProbeTest > bare LinkedHashMap field round trips through real XmlSerializer FAILED
    org.junit.ComparisonFailure: R22 特殊键（__chk__）应原样还原 expected:<[T-GradleRetryScopedRerun-DETERMINISTIC-RED]> but was:<[1]>
939 tests completed, 1 failed, 6 skipped
> There were failing tests. See the report at: file:///…/lane-gradle-retry-fix/build/reports/tests/testShard3/index.html
BUILD FAILED in 3m 55s
31 actionable tasks: 8 executed, 23 up-to-date
exit=1   （18:37:22 → 18:41:18）
```

落地：`build/test-results/testShard3/` **115 个 XML**，其中带 `<failure>` 的**恰 1 个**
（`TEST-cn.song.mybatisplus.visualizer.history.V75ParamSnapshotSerializerProbeTest.xml`）。

② 新脚本重跑（按 §7.3 原文：把必红改回去 `git checkout --`，保持 `build/test-results` 热态 115 个 XML
不动，再调脚本；`MPV_TEST_RESULTS_BACKUP` 指到仓库外的空目录）：

```
pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs ":testShard3 -PgifRecord=false --console=plain --max-workers=2"
run-gradle-retry: ./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
==> 第 1 次尝试（原始）：./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
testShards: 5 shards duration-balanced, loads=shard1=167.4s/115classes shard2=167.4s/115classes shard3=167.4s/115classes shard4=167.4s/116classes shard5=167.4s/120classes
BUILD SUCCESSFUL in 3m 56s
exit=0   （18:42:24 → 18:46:22）
```

**R1 ② 如实登记：这次读数没有验到修复，不达标。** 脚本只调了 **1 次** gradle（整片重跑），
第 1 次尝试就绿、直接 `exit 0`——日志里**没有**「已备份」「已清空」、**没有** flaky warning，
备份目录没有被创建。也就是备份/清盘/失败类重跑这一支**根本没被进入**。

**原因在 §7.3 的构造方式，不在脚本**：§7.3 把「首轮红」放在脚本之外手动跑，再调脚本；
但脚本的第 1 次尝试本身就是一次整片 `:testShard3`，此时断言已还原 ⇒ 必然绿 ⇒ 走不到失败分支。
照 §7.3 原文跑出来的只是「整片绿 → exit 0」，与本单修复无关。§7.3 的 R1/R2 构造需要改。

---

**R2 修后·热态·真红情形（车道树 `31ba9044b`，新脚本，CI 语义：显式冷态起，脚本一次调用包办
首轮 + 失败类重跑）——与 §5.2 预期逐条相符，达标**

造红同 R1（`V75ParamSnapshotSerializerProbeTest.kt` 第 52 行，红**保持不还原**）。
`MPV_TEST_RESULTS_BACKUP` 指到仓库外的空目录。

```
pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs ":testShard3 -PgifRecord=false --console=plain --max-workers=2"
==> 第 1 次尝试（原始）：./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2
testShards: 5 shards duration-balanced, loads=shard1=153.9s/116classes shard2=153.9s/116classes shard3=153.9s/115classes shard4=153.9s/118classes shard5=153.9s/116classes
939 tests completed, 1 failed, 6 skipped
BUILD FAILED in 3m 41s
::warning::测试失败（cn.song.mybatisplus.visualizer.history.V75ParamSnapshotSerializerProbeTest）：只重跑失败类一次（编译已 UP-TO-DATE）
已备份首轮测试结果到 C:\Users\USER\AppData\Local\Temp\mpv-retry-sim\backup-r2\build\test-results（诊断与 artifact 优先读这里）
已清空 F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\.worktrees\lane-gradle-retry-fix\build\test-results（重跑回到冷态：分片/划桶计划与首轮逐位一致）
==> 第 2 次尝试（失败类重跑）：./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2 --tests cn.song.mybatisplus.visualizer.history.V75ParamSnapshotSerializerProbeTest
testShards: 5 shards duration-balanced, loads=shard1=153.9s/116classes shard2=153.9s/116classes shard3=153.9s/115classes shard4=153.9s/118classes shard5=153.9s/116classes
    org.junit.ComparisonFailure: R22 特殊键（__chk__）应原样还原 expected:<[T-GradleRetryScopedRerun-DETERMINISTIC-RED]> but was:<[1]>
4 tests completed, 1 failed
BUILD FAILED in 21s
exit=1   （18:48:22 → 18:52:27）
```

| §5.2 对 R2 的预期 | 实测 |
|---|---|
| 脚本以非 0 退出 | **成立**，exit=1 |
| 报的是真断言，而不是 `No tests found` | **成立**：`ComparisonFailure … expected:<[…DETERMINISTIC-RED]> but was:<[1]>`；日志里 `No tests found` 0 次 |
| 失败类真的被重跑执行到 | **成立**：`4 tests completed, 1 failed`（该类 4 个用例全跑） |
| 打印「已备份…」「已清空…」 | **成立**（两行原文见上） |
| 备份 XML 仍在、诊断步骤打得出来 | **成立**：备份目录在仓库外，`build\test-results\testShard3\` 下 **115 个 XML**，带 `<failure>` 的**恰 1 个**（`V75ParamSnapshotSerializerProbeTest`） |
| 重跑结果不覆盖备份 | **成立**：跑完后活目录只剩重跑的 1 个 XML，备份仍是首轮的 115 个 |

**修复机理的直接证据**：两次尝试的装箱读数**逐字相同**（都是 `153.9s/116/116/115/118/116`）。
对照 R0 补跑（旧脚本、不清盘）第 2 次尝试的装箱是 `242.6s/122/114/115/115/115`——热态样本
把整片计划重排了。清盘让重跑回到与首轮同态的冷态，失败类不漂，`--tests` 与片内 include 清单
的交集才非空。

---

**R1 补取：flaky 情形的拆分验证（车道树，真 gradle；不是脚本端到端，见末尾说明）**

「flaky = 同一份代码第 1 次红、第 2 次绿」无法用「源码红 + 脚本单次调用」确定性构造
（脚本两次尝试之间源码不能变）。改把脚本失败分支的那一步**单独**用真 gradle 取证，并配一个
**只差「清不清盘」**的对照：

- 热态起点：把 R2 备份里的首轮原件（115 个 XML、含 1 个 `<failure>`）拷回 `build/test-results`；
- 源码：`git checkout --` 已还原（绿）；
- 命令：脚本第 2 次尝试的原样命令
  `./gradlew.bat :testShard3 -PgifRecord=false --console=plain --max-workers=2 --tests cn.song.mybatisplus.visualizer.history.V75ParamSnapshotSerializerProbeTest`。

**R1-b 对照（热态·不清盘 = 旧脚本行为）**

```
testShards: 5 shards duration-balanced, loads=shard1=165.2s/116classes shard2=165.2s/116classes shard3=165.2s/115classes shard4=165.2s/115classes shard5=165.2s/119classes
* What went wrong:
Execution failed for task ':testShard3'.
> No tests found for given includes: [cn.song.mybatisplus.visualizer.ui.ParamSchemeManagerDialogTest, …
BUILD FAILED in 18s
exit=1   （18:53:41 → 18:54:00）
```

跑完后活目录 `build/test-results/testShard3/` **0 个 XML**（首轮 115 个被冲掉）。
⇒ **`No tests found` + XML 归零**的旧形态在这里直接复现（R0 在 CI 语义下没碰到的那一半）。

**R1-a 正向（热态·清盘 = 新脚本行为）**——同一热态起点、同一条命令，跑之前先删 `build/test-results`：

```
testShards: 5 shards duration-balanced, loads=shard1=153.9s/116classes shard2=153.9s/116classes shard3=153.9s/115classes shard4=153.9s/118classes shard5=153.9s/116classes
BUILD SUCCESSFUL in 24s
31 actionable tasks: 7 executed, 24 up-to-date
exit=0   （18:54:24 → 18:54:49）
```

该类 XML：`tests="4" skipped="0" failures="0" errors="0"`（4 个用例全部执行且绿）。
备份目录里首轮的 115 个原件未动。

| | R1-b 热态·不清盘（旧） | R1-a 热态·清盘（新） |
|---|---|---|
| 装箱读数 | `165.2s/116/116/115/115/119`（被本地样本带偏） | `153.9s/116/116/115/118/116`（= 冷态，逐字同首轮） |
| 结果 | `No tests found for given includes` | `BUILD SUCCESSFUL` |
| exit / 耗时 | 1 / 18s | 0 / 24s |
| 失败类是否执行 | 否 | 是，4/4 绿 |
| 活目录 XML | 115 → **0** | 重跑的 1 个；备份 115 个完好 |

**R1 结论，如实分两层：**

- **修复有效性：达标。** 对照证明起作用的正是「重跑前清盘」这一个动作——`--tests` 从零匹配
  变成执行到失败类并转绿；R2 又证明脚本在真 gradle 下确实会打印「已备份/已清空」并保住首轮 XML。
- **端到端的 flaky 判定（脚本 exit 0 + `::warning::失败类重跑通过，判定为 flaky…`）：本轮未取到。**
  §7.3 原文的构造走不到这一支（见上 R1 ②）；脚本单次调用内无法确定性造 flaky。
  这一支目前只有 `-SelfTest` 的假 `gradlew.bat` 覆盖（§7.1 R4）。

## 八、回滚

单文件脚本 + 两份 workflow 的局部改动，`git revert` 该提交即回到旧行为（安全网失效但不会造成
新的失败形态）。备份/清盘动作都在脚本内部、只影响一次 job 的临时目录与 `build/` 产物，不产生
跨轮副作用，无需额外清理。

## 九、build-plugin 解析期验证（2026-12-07）

> 登记时间：2026-12-07（Asia/Shanghai）· 车道 `lane/build-plugin-fix`（基于 master `4f77ddf9a`）
> 性质：只改 `.github/workflows/build-plugin.yml` 与一句脚本注释；零 `src/`、零 gradle 配置
> **本节的真实 CI 运行读数尚未取得**——`build-plugin.yml` 只有 `workflow_dispatch`，本轮未触发。下面是作业单。

### 9.1 背景

| 提交 | 事实 |
|---|---|
| `6196f31a2` | job 级 `env:` 写了 `${{ runner.temp }}`。push 触发的 run 47641680614 **解析期被拒**：`run_started_at` 与 `updated_at` 同为 `11:02:54Z`、`jobs=[]`（job 级 env 只允许 `github/needs/strategy/matrix/vars/inputs` 上下文） |
| `4f77ddf9a` | 把 `MPV_TEST_RESULTS_BACKUP` 挪到「测试腿」的**步级** env。此后该文件零运行——**「能解析」至今没有真实运行证明** |
| `4f77ddf9a` 的遗留缺口 | 步级 env 只在那一步可见，诊断步与 artifact 步读不到。诊断步兜底 `GetTempPath()`，脚本缺省读 `RUNNER_TEMP`：托管 runner 上两者恰好同目录，**三处路径靠巧合对齐** |

上一节 §7.1 的 R6 读数（`test job env: {...}`）取自 `6196f31a2`，**已过期**：现在 job 级 env 是空的。

### 9.2 改动（提交 `61faeec03`）

选**形态 (a) 步输出**，不选 (b) 字面量常量。理由：诊断步是 shell 脚本，要的是 `$env` 里的值；
字面量常量仍得在诊断步的步级 env 里再抄一遍，等于「两处定义靠人眼对齐」。步输出是一处定义、
两处按名取值，改路径只动一行。

三处现在怎么同源（`.github/workflows/build-plugin.yml`，`test` job）：

| 处 | 行 | 现在 |
|---|---|---|
| 定义（测试腿） | L608–L617 | `id: testleg`；步级 env `MPV_TEST_RESULTS_BACKUP: ${{ runner.temp }}/test-results-backup`；**开跑前**先 `results_backup=<值>` 追加进 `$GITHUB_OUTPUT`，再调脚本 |
| 消费（诊断步） | L633–L674 | 步级 env `MPV_TEST_RESULTS_BACKUP: ${{ steps.testleg.outputs.results_backup }}`（L642）；**删掉** `GetTempPath()` 兜底；输出为空时打一行明说并跳过备份段 |
| 消费（artifact 步） | L676–L693 | `path:` 第 3 行 = `${{ steps.testleg.outputs.results_backup }}`（L689，**单独成行、不带尾斜杠**） |

两个写法上的硬约束，都有实测依据：

- **artifact 那一行不能写成 `${{ … }}/`**。输出为空时整行只剩 `/`，不是空行，会被当成一条真实
  glob 模式。用 upload-artifact@v7 钉住的 `@actions/glob@0.6.1` 实测：`searchPaths=['C:\']`，
  随后 `EPERM: realpath 'C:\$Recycle.Bin\…'` 抛错。单独成行不带尾斜杠时空行被 globber 跳过
  （同版本实测：生效模式仍是 3 条）。
- **输出在跑测试之前写**。测试红、超时都不影响诊断/artifact 拿到这个值。

没有把任何 `runner.*` 放回 job 级 env。`run-gradle-retry.ps1` 只改 `Get-BackupDir` 的注释
（「job 级 env」已过时），逻辑零变化。

### 9.3 自检读数（不落盘，本机取）

| # | 判据 | 读数 |
|---|---|---|
| 1 | 三份 workflow `PyYAML safe_load` | `build-plugin.yml` jobs=9 / `push-test.yml` jobs=3 / `nightly-full.yml` jobs=10，均 OK |
| 2 | job 级 `env:` 值里出现 `${{ runner.` / `${{ env.` / `${{ steps.` / `${{ needs.` | **0 命中**（3 文件 / 22 job / 非空 job 级 env 块 0 个） |
| 3 | 每个 `steps[].env` 值里的 `${{ env.X }}` 在本 job 可见 | 步级 env 里 `${{ env.X }}` 引用 **0 处**，无可解析性违规 |
| 4 | `MPV_TEST_RESULTS_BACKUP` 每个引用点在定义可见范围内，或已改成显式输出 | 读该变量的 2 个步骤各自在**本步** env 里有定义；`steps.testleg.outputs.results_backup` 的 2 个引用都指向 `id: testleg` 且该步写了 `GITHUB_OUTPUT`；`runner.temp }}/test-results-backup` 全文件仅 1 行（唯一定义处）；test job 代码行 `GetTempPath` 0 处 |
| 5 | `run-gradle-retry.ps1` PowerShell AST 解析 | Windows PowerShell 5.1.26100.9444：**errors=0**（tokens=1783）；pwsh 7.7.0：errors=0 |

附带跑过的门禁（都过）：`check-lesson-ps1-bom.py` exit 0（BOM 在位，基线仍 3 条）、
`check-lesson-retry-log.py` exit 0、`check-lessons-ids.py` exit 0、`check-changelog-entry-length.py --strict`
exit 0、脚本 `-SelfTest` exit 0（`SELFTEST PASSED`）。

**新旧对照仿真**（不跑 gradle：桩 `gradlew.bat` 每次写一份带 `<failure>` 的 XML 并返回 1；
测试腿与诊断步脚本从 YAML 原样取出执行；包装脚本用工作树里的真文件；artifact 的 `path` 交给
钉住版本的 `@actions/glob@0.6.1`）：

| 场景 | 备份定义位置 | 新·诊断步看到首轮 | 旧·诊断步看到首轮 | 新·artifact 含备份 | 旧·artifact 含备份 |
|---|---|---|---|---|---|
| A | 与 `GetTempPath()` 同目录（托管 runner 现状） | 是 | 是 | 是 | 是 |
| B | 与 `GetTempPath()` **不同**目录 | **是** | **否** | **是** | **否** |
| 输出为空（测试腿没跑起来） | — | 明说跳过备份段，当前段照打 | — | 空行被跳过，只命中当前目录 | — |
| fast 片 | — | 步输出正常写出 | — | — | — |

场景 B 就是「巧合」的实证：布局一变，`4f77ddf9a` 的诊断步与 artifact 丢首轮 XML，新实现读得到。

### 9.4 怎么拿真实运行证明（dispatch 作业单）

**前提**：本轮**不发行**，不走 `mode=release`。两个分支都只跑测试，`publish`/`registry` 不会起。

#### 推送（两段验证开始前各推一次）

必须走令牌通路。**注意一个坑**：`dev-support/push-all.ps1` 用 `git rev-parse --show-toplevel` 取仓根，
在**工作树里**跑时仓根是工作树根，而 `.local/github-token.json` 只在主仓根——脚本会打
`…/.local/github-token.json not found (the GitHub side will be skipped)`、**只推 Gitee、照样 exit 0**。
GitHub 收不到分支，dispatch 就无从谈起。所以**在主仓根执行**（脚本的 `-Branch` 是显式分支名，
推的仍是工作树所在的 `lane/build-plugin-fix`）：

```powershell
cd F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer
powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/push-all.ps1 -Branch lane/build-plugin-fix
```

判定读数：日志出现 `x-access-token:***@` 且全程无弹窗 = 走了令牌通路。看到裸 `git push github`
就是又滑回 GUI 凭据了（AGENTS 第 10 条）。推完回读：

```bash
gh api repos/SongRenShuo/mybatis-plus-sql-visualizer/branches/lane/build-plugin-fix --jq .commit.sha
# 预期 = 当时车道 tip
```

#### 验证一：能解析（最省，约 13 分钟，预期整轮绿）

```bash
gh workflow run build-plugin.yml --repo SongRenShuo/mybatis-plus-sql-visualizer --ref lane/build-plugin-fix -f mode=tests
```

- **只能证明「解析通过」**：`tests` 模式下诊断/artifact 步因 `if: failure()` 不执行。
- 预期：run 的 `jobs` **不为空**（build + test×6 + agenttest；gate/publish/registry skipped），
  对比 47641680614 的 `jobs=[]`。
- 每个 `test (N)` 的「测试腿」步骤日志里应有一行
  `备份目录（已写进步输出 results_backup）：D:\a\_temp\test-results-backup`
  （`runner.temp` 在托管 Windows runner 上的实际值，由该步骤的 env 给出）。
- 回读命令：`gh run view <id> --repo … --json jobs --jq '.jobs[] | "\(.conclusion)\t\(.name)"'`

#### 验证二：贯通（故意红一次）

**造红位**：新增一个**纯逻辑**测试类，让红必然落在 `test (fast)`，与分片画像无关
（§7.3.1 已证：画像不同的树，同一个类落片会相反；`test (fast)` 是整桶 `:testFast`，不装箱）。

1. 在车道上新建 `src/test/kotlin/cn/song/mybatisplus/visualizer/TmpBuildPluginRedTest.kt`：

   ```kotlin
   package cn.song.mybatisplus.visualizer

   import org.junit.Assert.fail
   import org.junit.Test

   class TmpBuildPluginRedTest {
       @Test
       fun alwaysRed() {
           fail("T-BUILDPLUGIN-RED")
       }
   }
   ```

   （零 `com.intellij` 引用 ⇒ 进快桶；JUnit4 plain 类，不继承平台基类 ⇒ 不触发 JUnit3 语义守卫。）

2. 提交并推（**这是临时提交，只存在于 lane 分支，不进 master**）：

   ```powershell
   git -C F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\.worktrees\buildplugin add src/test/kotlin/cn/song/mybatisplus/visualizer/TmpBuildPluginRedTest.kt
   git -C …\.worktrees\buildplugin commit -m "test(tmp): 临时必红用例——验证 build-plugin 备份路径贯通，验完即 revert"
   cd F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer
   powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/push-all.ps1 -Branch lane/build-plugin-fix
   ```

3. 再 dispatch 一次（命令同验证一）。预期 `test (fast)` **红**、其余腿绿，整轮 conclusion=failure。
   在 `test (fast)` 的 job 日志里逐行核对：

   | 步骤 | 预期日志行 |
   |---|---|
   | 测试腿 | `备份目录（已写进步输出 results_backup）：D:\a\_temp\test-results-backup` |
   | 测试腿 | `::warning::测试失败（cn.song.mybatisplus.visualizer.TmpBuildPluginRedTest）：只重跑失败类一次（编译已 UP-TO-DATE）` |
   | 测试腿 | `已备份首轮测试结果到 D:\a\_temp\test-results-backup\build\test-results（诊断与 artifact 优先读这里）` |
   | 测试腿 | `已清空 D:\a\mybatis-plus-sql-visualizer\mybatis-plus-sql-visualizer\build\test-results（重跑回到冷态：分片/划桶计划与首轮逐位一致）` |
   | 失败诊断输出 | `===== 读数段：首轮原始失败（脚本备份：D:\a\_temp\test-results-backup\build\test-results）（N 个结果文件）=====`，其后打出 `T-BUILDPLUGIN-RED` |
   | 失败诊断输出 | `===== 读数段：当前结果目录（重跑结果；未走失败类重跑时即首轮）（1 个结果文件）=====` |
   | 失败诊断输出 | **不得出现** `steps.testleg.outputs.results_backup 为空` |
   | 失败时上传测试报告 | `Artifact test-reports-shardfast-<run_number> has been successfully uploaded!` |

   **贯通的判据**：诊断步打出的备份路径与测试腿写出的路径**逐字相同**，且首轮段能打出断言。
   这两行一个来自 `$GITHUB_OUTPUT`、一个来自脚本读到的同一个 env 值——同源才相等。

4. 下载 artifact 确认备份目录真的在里面：

   ```bash
   gh run download <id> --repo SongRenShuo/mybatis-plus-sql-visualizer -n test-reports-shardfast-<run_number> -D "$RUNNER_TEMP_OR_TMP/mvp-dl"
   # 解开后应同时存在：build/test-results/… 与 test-results-backup/build/test-results/testFast/TEST-…TmpBuildPluginRedTest.xml
   ```

5. **回滚**（验完立刻做，三个验证都做完也必须回到这里）：

   ```powershell
   git -C …\.worktrees\buildplugin revert --no-edit <临时必红提交的哈希>
   cd F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer
   powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/push-all.ps1 -Branch lane/build-plugin-fix
   ```

   回读 `…/branches/lane/build-plugin-fix --jq .commit.sha` 与本地一致，且
   `git -C …\.worktrees\buildplugin show HEAD:src/test/kotlin/cn/song/mybatisplus/visualizer/TmpBuildPluginRedTest.kt` 应报路径不存在。

#### 作业单本身的三个已知不确定项（如实登记）

- `D:\a\_temp` 的依据是历史成功 run 的 runner 日志（`Temporarily overriding HOME='D:\a\_temp\…'`、
  `D:\a\_temp\git-credentials-….config`，run 47510927908），即 runner 的 temp 根；工作区
  `D:\a\mybatis-plus-sql-visualizer\mybatis-plus-sql-visualizer` 取自同轮 checkout 步的
  `Working directory is '…'`。**都不是本 workflow 自己打印的**。首次真跑时以「备份目录（…）」
  那一行的实际值为准；判据是三处逐字相同，具体是不是 `D:\a\_temp` 不是。
- `:testFast` 整桶腿的失败类重跑会真的执行到红类并第二次红（`--tests` 与整桶 include 交集非空），
  所以 `test (fast)` 的结论是 failure、**不会**走「flaky 放行」那一支。要看 flaky 放行，
  得让同一份代码两次结果不同，脚本单次调用内无法确定性构造（§7.3.2 R1 的同一限制）。
- **`test (fast)` 会不会因别的既有 flake 先红**不在本单控制内：若红的是别的类，日志里的类名
  会不同，但「三处路径逐字相同」这条判据不变。
