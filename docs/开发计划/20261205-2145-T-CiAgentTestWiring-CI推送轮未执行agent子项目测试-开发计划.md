# T-CiAgentTestWiring：CI 推送轮未执行 agent 子项目测试

> 登记时间：2026-12-05 21:45（Asia/Shanghai）
> 承接：`20261120-*` T-SyncK2JMaster180（build-plugin.yml 的独立 `agenttest` job）未覆盖的推送轮
> 性质：纯 CI 接线，**零生产行为变化、零测试代码变化**（只改 3 份 workflow YAML）
> 教训：L150

## 一、背景与实测读数

### 1.1 现象

`:sql-visualizer-agent:test`（327 例，Java agent 子项目测试）**在推送轮（push-test.yml）从来没有跑过**。
T-PortWindow（捕获端口窗口顺延，`2a5963346`）新增的 5 例 `WsSenderLoopPortWindowTest` 合入后 CI 全绿，
但推送轮上零执行——绿是因为任务图根本到不了它。

### 1.2 根因：任务图断在聚合任务上

| 环节 | 现场 | 说明 |
|---|---|---|
| 任务定义 | `build.gradle.kts:318` `tasks.named("testShards") { dependsOn(":sql-visualizer-agent:test") }` | agent 测试**只挂在聚合任务** `testShards` 上 |
| 推送轮调用 | `push-test.yml` 的 `test` job 调 `:testShard${{ matrix.shard }}`（叶子任务） | 叶子任务的依赖只有 `verifyDemoFixture` + `testShardStagger`，没有 agent 测试 |
| 排除参数 | 同一条命令传了 `-PagentTestExclude=…AttachPoolWarmGateTest` | 该参数在 `sub-projects/sql-visualizer-agent/build.gradle.kts:249` 被消费，但**只在 agent 的 `test` 任务进图时才会配置**——任务不在图里，参数落空 |
| 诊断步骤 | `失败诊断输出` 扫 `sub-projects/sql-visualizer-agent/build/test-results` | 从来扫不到东西（目录不存在），也不报错（`-ErrorAction SilentlyContinue`） |

即：「CI 传了某任务的排除参数、诊断步骤也扫它的结果目录」看起来都在跑，实际依赖图到不了它。

### 1.3 三条工作流的真实覆盖面（与立项初判的出入）

立项时的判断是「三条工作流都没跑」。**现场核对后不成立**，只有推送轮是真断的：

| 工作流 | 立项初判 | 现场实况 | 本单调什么 |
|---|---|---|---|
| `push-test.yml` | 没跑 | **确实没跑**（只有 `:testShardN` + `:testFast`，无任何 agent 任务） | 新增独立步骤（第 4 片）+ 读数/防空跑 |
| `nightly-full.yml` | 没跑 | `extras` job **已在跑** `:testExternal :sql-visualizer-agent:test` | 拆成两条独立命令；agent 那条补 `-PagentTestExclude`；加读数/防空跑 |
| `build-plugin.yml` | 没跑 | `agenttest` job **已在跑**且带排除参数、已进 `gate` 聚合（T-SyncK2JMaster180） | 条件加 `tests` 模式；加读数/防空跑 |

`build-plugin.yml` 的 `agenttest` job 由 `convention/CiWorkflowCoverageGuardTest`（`src/test/kotlin`）钉住契约，
本单**不改 `src/`**，改法全程避开其判据（`agenttest:` 块仍在、含 `:sql-visualizer-agent:test` 与
`-PagentTestExclude`、含 `:buildPlugin` 的行不含 agent 任务）。

### 1.4 `tests` 模式的同型缺口

`build-plugin.yml` 自述 `tests`＝「只跑全量分片测试」，而 `agenttest` 的条件是 `gate || release`——
`tests` 模式下 agent 测试静默缺席，且该模式没有聚合门禁（`gate` job 只在 gate/release 跑）。

## 二、要做什么

### 2.1 push-test.yml：第 4 片加独立步骤

在 `test` job 的「分片 N」步骤之后加两个步骤，只在 `matrix.shard == '4'` 执行：

1. `agent 子项目测试`：`if: !cancelled() && matrix.shard == '4'`，走 `run-gradle-retry.ps1` 包装，
   命令 `:sql-visualizer-agent:test -PgifRecord=false --console=plain -PagentTestExclude=…`。
2. `agent 腿逐例读数 + 防空跑断言`：同片同条件，从结果 XML 数 tests/skipped/failures/errors，
   `tests > 0` 且哨兵类在位，否则 `throw`。

**为什么是独立步骤、不并进 `testShardN` 那条命令**：并进去会改任务图与 `testShardN` 的依赖语义，
而本地发版门禁 `releaseGate` 靠的是 `testShards` 聚合口径，不能动（约束 6）。

**为什么挂第 4 片**（立项建议是第 1 片，**不采纳**，理由如下）：

- 分片是贪心装箱，5 片并不等重。2026-12-05 本机最近一轮 execSum 实测（`build/test-results/testShardN`）：
  256.6 / 260.0 / 244.1 / **215.9** / 238.7 秒——**第 4 片最轻**，比最重片低 17%。挂上 agent 测试
  （子项目独立编译、纯 JVM，build-plugin 的 `agenttest` job 注释实测约 2 分钟）后与最重片大致持平，
  不把这一片推成新的关键路径。
- **不选第 1 片**：`machineGlobalAffinityClasses`（`CopyPasteManager` / `systemClipboard` 相关用例）固定装进
  第 1 片（`mpv-testing.gradle.kts` 的资源亲和规则），那一片有全机剪贴板互斥的历史 flake，不该再叠一个子 JVM；
  且第 1 片 256.6s 本就偏重。
- ⚠️ 装箱结果随类清单与权重画像漂移，「哪片最轻」不是恒定的。选第 4 片是**当下**最优，不是永久最优；
  agent 腿约 2 分钟相对 4~5 分钟的片间差是二阶量，挂哪片都不会改变整轮墙钟，故不为它引入「动态选最轻片」的复杂度。

**为什么不新开一个 job**：要多付一次检出 + JDK + 缓存恢复 + 编译（约 3 分钟 runner 时间），
而挂片只多付 agent 子项目自身的时间。

### 2.2 nightly-full.yml：`extras` job 拆成两条命令

原步骤 `签名护栏 + agent 子项目` 一条命令跑 `:testExternal :sql-visualizer-agent:test`，拆成：

- `签名护栏（testExternal）`：`:testExternal -PgifRecord=false --console=plain`
- `agent 子项目测试`：`:sql-visualizer-agent:test … -PagentTestExclude=…`
- `agent 腿逐例读数 + 防空跑断言`（同 2.1）
- 补一个 `失败诊断输出` 步骤（extras 腿此前没有，agent 用例红时只有一行 `AssertionError at …`）

拆的理由：① agent 红时签名护栏的结论会被一起拖成一句 BUILD FAILED；② **旧命令没传 `-PagentTestExclude`**——
`AttachPoolWarmGateTest` 四格要本机 MySQL 3306，runner 上没有，它是红还是绿跳全看用例自身的环境门控，不该赌。
拆开后与 `build-plugin.yml` 的 `agenttest` job 逐字同口径，读数可逐字对比。

两条命令都保留：签名护栏是 nightly 的兜底口径（`CiWorkflowCoverageGuardTest` 判据 3 要求两个任务名都在本文件出现）。

### 2.3 build-plugin.yml：`agenttest` job 条件加 `tests` + 读数/防空跑

- job 条件：`gate || release` → `gate || release || tests`。`publish` 不加（只复用既有产物，不重测）。
- 在现有 gradle 步骤后加同名读数/防空跑步骤。

### 2.4 读数 + 防空跑断言（三处逐字一致）

写法对齐 `nightly-full.yml` 的「DB 腿逐例读数」。三份 workflow 里的读数脚本 md5 相同（见 §4.1）。

判据（任一不满足即 `throw`）：

| # | 判据 | 抓什么 |
|---|---|---|
| M | 「跑过」标记文件存在 | gradle 步骤没执行（被条件跳过 / job 被掐）——与「调了但零结果」根因不同，报错要分开 |
| ① | 结果目录里有 `TEST-*.xml` | 调了 gradle 却一例未跑 |
| ② | `tests > 0` | XML 在但计数为 0 |
| ③ | `TEST-…WsSenderLoopPortWindowTest.xml` 存在 | 任务被换掉一半 / 哨兵类被改名或删除 |

**三个实现细节，都是实测定的，不是拍脑袋：**

1. **断言一律用 `throw`，不用裸 `Write-Error`**。本机实测（pwsh `-File`）：`Write-Error` 后退出码 **0**，
   `throw` 后退出码 **1**。裸 `Write-Error` 在 `shell: pwsh` 下步骤照样绿，起不到「让步骤失败」的作用。
2. **步骤条件用 `!cancelled()`，不用 `always()`**。`always()` 在 job 被取消（同分支新推送
   `cancel-in-progress`）时仍会执行，会在被腰斩的工作区上报出误导性的「一例没跑」。`!cancelled()` 是
   build-plugin.yml 里 `test` / `agenttest` / `gate` 的既有写法。
3. **push-test / nightly 的 agent 步骤用 `!cancelled()`**（而非默认 `success()`）：它们的**上游有另一条 gradle 腿**
   （分片 / 签名护栏），那条红了 agent 腿仍要跑——两条结论互不遮蔽，否则读数步会报「一例没跑」，
   把人引去查 agent 而真凶是上游。**build-plugin 的 `agenttest` 保持默认 `success()`**：它上游只有检出 / JDK /
   缓存配置，环境没准备好时 agent 不该跑——标记不存在，读数步报「gradle 步骤没有执行」，语义自洽。

**哨兵为什么钉 `WsSenderLoopPortWindowTest` 而不是「任意 agent 测试类」**：后者在任务被换掉一半时照样绿。
钉具体类名会在它被改名/删除时红——这是有意的，红一下提醒同步更新哨兵，比静默漏跑便宜。

## 三、明确不做

- 不改 `build.gradle.kts` 的 `testShards` 依赖（本地发版门禁 `releaseGate` 靠它）。
- 不改任何 `src/`、`sub-projects/`、`buildSrc/`——包括 `CiWorkflowCoverageGuardTest`。
- 不把 agent 测试并进 `testShardN` 那条 gradle 命令（会改任务图与依赖语义）。
- 不动 `build-plugin.yml` 的 `gate` 聚合 job 条件（`tests` 模式仍无聚合门禁，属既有形态，不在本单范围）。
- 不给 `docs/变更记录.md` 加条目（纯 CI 接线，非用户可见变更）。
- 不删分片步骤里那个落空的 `-PagentTestExclude`——保留只为与手动门禁逐字同口径，改掉只产生 diff 噪声；
  改为在注释里写清「本命令到不了 agent 测试」。

## 四、验收判据

### 4.1 正向（本机）

| # | 判据 | 读数 |
|---|---|---|
| A1 | 三份 workflow YAML 可解析（`yaml.safe_load`） | 3/3 OK |
| A2 | 三份读数脚本逐字一致 | md5 `753d1adb…` ×3 相同 |
| A3 | 读数脚本对主仓真实结果（只读） | `files=57 tests=327 skipped=1 failures=0 errors=0`，哨兵在位，exit 0 |
| A4 | 新 gradle 命令在工作树冷构建跑通 | 见 §4.3 |
| A5 | 文档门禁三项 | 见 §4.4 |

### 4.2 反向验证（防空跑真的会红）

读数脚本从 YAML 原样抽出（不手抄），在假仓库骨架目录上跑：

| 场景 | 预期 | 实测 |
|---|---|---|
| 标记在 + 空目录 | exit ≠ 0 | exit 1 |
| 标记不在（gradle 步骤没执行） | exit ≠ 0 | exit 1 |
| 有 XML 但缺哨兵类 | exit ≠ 0 | exit 1 |
| 有哨兵 XML 但 `tests=0` | exit ≠ 0 | exit 1 |
| 对照：哨兵在且 `tests>0` | exit 0 | exit 0 |

### 4.3 新 gradle 命令（工作树冷构建）

`./gradlew :sql-visualizer-agent:test -PagentTestExclude=cn.song.mybatisplus.sqlvis.agent.AttachPoolWarmGateTest --no-daemon --console=plain`

| 判据 | 读数 |
|---|---|
| 构建结论 | `BUILD SUCCESSFUL in 1m 4s`，退出码 0（`16 actionable tasks: 10 executed, 6 from cache`） |
| 执行到的子项目任务 | `:sql-visualizer-agent:compileJava` → `compileTestJava` → `testClasses` → `test` |
| XML 计数（CI 口径，带排除参数） | `files=56 tests=316 skipped=0 failures=0 errors=0` |
| `AttachPoolWarmGateTest` 是否剔除 | 是（结果目录里 0 个对应 XML；本地不带排除参数的全量是 11 例） |
| 哨兵 | `WsSenderLoopPortWindowTest` `tests=5 skipped=0 failures=0 errors=0` |
| 同一份读数脚本对本份结果 | `agent 腿读数：files=56 tests=316 skipped=0 failures=0 errors=0` + 哨兵在位，exit 0 |

跑前核查：无正在执行的 gradle 构建（别人的 `:testShard3` wrapper 已结束）；仅存 1 个空闲常驻 daemon（PID 66896，
CPU 时间 5 秒内不变、日志尾部只有 health check），未触碰。全程 `--no-daemon`。

主仓那份 327 例的结果是**不带排除参数**的本地全量（含 `AttachPoolWarmGateTest` 11 例、1 例绿跳）；
CI 口径实测 316 例 = 327 − 11，与之吻合。

### 4.4 邻近回归

- `CiWorkflowCoverageGuardTest` 是主插件测试类（`convention` 包，属 testFast 桶）。本单**没有在本机跑它**——
  跑它要冷编译主插件的全部测试源（约 4 分钟以上）且与「agent 子项目自身编译较快、不需要跑主插件测试」的
  范围不符。替代证据：逐条对照其 5 条判据（见 §5.2），**权威读数留给合入后的 CI 推送轮**。

## 五、配套落地

### 5.1 文档

- `docs/索引/开发计划.md` 登记（插在表头分隔行之后第一行）。
- `docs/LESSONS.md` 追加 L150。

### 5.2 与 `CiWorkflowCoverageGuardTest` 的逐条对照

| 判据 | 要求 | 本单后 |
|---|---|---|
| 1 | `build-plugin.yml` 有 `agenttest:` 块承载 agent 测试 | 仍成立 |
| 2 | 含 `:buildPlugin` 的行不得同时含 `:sql-visualizer-agent:test` | 未触碰打包行 |
| 3 | `nightly-full.yml` 含 `:sql-visualizer-agent:test` 与 `:testExternal` | 两个任务名都在（拆成两步后各自仍在） |
| 4 | `push-test.yml` 含 `:testShard` | 仍成立 |
| 5 | 含 `:sql-visualizer-agent:test` 的文件必须含 `-PagentTestExclude` | 三个文件都满足；且本单把 nightly 做成**命令级**真带参，不只靠同文件别处出现 |

## 六、边界与说明

- **CI 上的权威读数尚未取得**：本单停在车道分支，不合入、不推送。合入后的首次推送轮应看到
  `test (4)` job 日志里出现 `agent 腿读数：files=56 tests=316 skipped=0 failures=0 errors=0`
  （本机冷构建同口径实测值，见 §4.3）与 `防空跑哨兵在位：…WsSenderLoopPortWindowTest`。
  若读到 `tests=0`、数字明显偏低、或该步骤红，即接线仍有问题。
- **为什么是 316 而不是 327**：主仓那份 327 例是**不带排除参数**的本地全量结果（含 `AttachPoolWarmGateTest` 11 例）；
  CI 口径剔除该类后是 316 例。
- **第 4 片的选择有时效性**：见 §2.1 末条的 ⚠️。
