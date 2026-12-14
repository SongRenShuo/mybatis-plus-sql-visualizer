---
name: pitfall-testshards-shards-run-serially
description: testShards 的 5 个分片实测严格串行（同项目任务不受 org.gradle.parallel 影响）——826s
  测试段就是全部工作量；已证伪的两条快路（分片内多 fork 362 红、双进程并发遇 buildSrc 写冲突与内存顶格）与并行运行器落点
metadata:
  node_type: memory
  type: project
  originSessionId: session_7ca70132cbb3e95555151b4bc731ecfb
---

2026-10-20 用户「优化下全量测试的时间」时量出来的结构性事实与已证伪路径。基线 master `1870b41d`（即 dev 全量 8028/0/0/9 的同一棵树）。

**读数：15m11s 的构成**＝构建段 ~85s（`compileKotlin`+`jar`+`composedJar`+5×`prepareSandbox_testShardN`）+ 测试段 **826s**。分片日志里的 START/END 戳首尾相接：shard1 0–168.5s、shard2 168.6–336.9s、shard3 337.0–498.5s、shard4 498.6–673.7s、shard5 673.8–826.2s ⇒ **5 片从没并行过**，`testShards` 墙钟＝全部测试时间之和。

**根因**：5 个分片 Test 任务都注册在 **root project**（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 的 `intellijPlatformTesting.testIde` 块）。Gradle 的 `org.gradle.parallel=true` **只并行不同项目**的任务，同项目任务串行。构建脚本里「一命令真并行」的注释与设计从未生效；5 片实际只提供「时长均衡 + 结果分目录」两个价值。

**测试时间分布（732 类合计 769s）**：长杆 `log.O147HistoryUpgradeTest` **80.4s/26 例**（其中 5 个 revision 用例各 ~16s，写/读 MAX_REVISIONS 条超大修订 × 全部 reader），其余 `reverse.JavaCodeGeneratorTest` 18.5s、`ui.SqlPreviewPanelTest` 18.4s 等，Top20 只占 39% ⇒ **没有砍单类换大幅提速的空间，并行是唯一数量级杠杆**。

**已证伪路径 ①：分片内 `maxParallelForks=4`** —— `testShard1 -PtestShardForks=4` 得 **1686 例 / 362 失败**；多 fork 共享同一个 `build/test-sandbox/shard1/config_testShard1`，并发写坏插件配置/全局态（与脚本里「多 fork 共享默认 test 沙盒 → 191 失败」同根因）。实验改动已还原，勿再试。

**已证伪路径 ②（机制成立但被三处阻塞）：两个独立 Gradle 进程并发跑分片** —— 做法＝先单构建预热 `testClasses composedJar prepareSandbox_testShard1..N`，再各片一个 `--project-cache-dir` 的 Gradle 进程，用 `-x` 排除所有写共享产物的任务。实测 **shard2 3m15s 全绿、START 与 shard1 重叠 17.5s**（并发确实生效），但：
1. 并发构建会**同时编 buildSrc**，`:buildSrc:compileKotlin` 打包同一 `buildSrc/build/classes` 冲突（`Could not get file mode …`）⇒ 预热必须先跑一次 `buildSrc:classes`（`help` 任务即可触发）；
2. `AgentManagerPremainReattachTest.test巡检随暂停通道驻留_清空后复位` 并发下失败（测试级共享应用单例）；
3. 内存：首轮 shard1 测试 JVM `OutOfMemoryError` 落 1.2GB hprof（当时 Commit 57.8/68.7GB、余量 11GB），**Gradle 会一直等这个已死 worker 不退出** ⇒ 「跑了十几分钟没结束」的现场；处置＝杀 launcher/测试 JVM + 删 hprof。余量 16GB 时未再 OOM。

**已落地的并行运行器（本轮产出）**：`dev-support/test-shards-parallel.ps1` + 隔离清单 `dev-support/test-shard-serial-classes.txt`（首条＝`AgentManagerPremainReattachTest`）；`mpv-testing.gradle.kts` 增 `-PtestShardExcludeClasses=<逗号分隔 FQCN>` 从分片计划剔除并发不安全类（缺省空集＝串行语义逐字不变），由运行器串行补跑。运行器步骤＝并行登记 check → Commit 余量闸门（按 `MemoryPerLaneGb` 算路数，不足两路回落串行 `testShards`）→ 预热 → 各片独立进程（`--no-daemon` 省内存、独立 project-cache、`-x` 排除写共享产物任务）→ 串行隔离类 → `testExternal` + `:sql-visualizer-agent:test` → `test-shard-aggregate.py` 聚合。预期 2 路 ≈9min / 3 路 ≈7.5min / 5 路 ≈5.5min（待完整实测）。

## ⚠️ 2026-10-28 实测更正：本配置下 5 片是**并发**起跑的，撞上 native OOM

在 dev 树跑 `./gradlew testShards`（默认 5 片，无额外参数）：日志里 `testShard1..5 START` 五条戳相差
**<60ms**（1793157616xxx），即五片 JVM 同时起——与上文「严格串行」的旧读数**不一致**。结果：

- shard2/3/4 启动期即崩，**没有任何 `tests completed` 读数**（不是用例失败）；日志里是
  `java.lang.OutOfMemoryError` 与 `insufficient memory … Native memory allocation (malloc) failed …
  Error detail: Chunk::new`（native 内存，不是 Java 堆）。
- 仓库根落下一堆未跟踪转储：`hs_err_pid*.log`（5 个）+ `replay_pid*.log`（3 个）——**必须删除、不得提交**。
- `testExternal` 两条失败也不是逻辑红：`AcpSignatureCrossVersionTest` 的断言 message 里直接夹着
  `os::commit_memory …` 告警（同一内存诱因）；另一条是 [[pitfall-guard-expectation-drift-latent-red]] 的既有红。
- 当场机器上另有多个 0.8~1.5GB 级 java 进程（并行会话负载）⇒ 5 片 × 独立 JVM + Gradle daemon 4g + 其它会话一起撞上限。
- 处置口径：**这次读数作废，不能说「全量绿/全量红」**；等机器空闲单路重跑。诊断时先看 START 戳判并发、
  再看是否 native OOM，别把基础设施崩当回归。

## ⚠️ 2026-10-28 二次实测：`--max-workers` 才是并发度的旋钮（合规解法，别降片）

同一天在 master 树连跑三轮，形态各不相同，**这是判「门禁红到底是代码还是机器」的第一分诊表**：

| 跑法 | 结果 | 性质 |
|---|---|---|
| `testShards`（默认 workers） | `testShard1/3` 测试 JVM 非零退出、`verifyGate` 也非零；根目录落 3 份 `hs_err_pid*.log`，内容 full `Native memory allocation (mmap) failed … G1 virtual space` | 内存打爆，**不是用例失败** |
| `testShards`（再跑） | `testShard2` Executor `exit value -1 (NTSTATUS 0xFFFFFFFF)`，又落多份 hs_err（`G1 virtual space` + `Chunk::new`） | 同上 |
| `testShards --max-workers=2` | 跑完出读数为真（先 1 红＝既有守卫误报，后全绿） | 可信读数 |

- **结论**：分片**会并发起跑**（START 戳相差几十毫秒），默认 workers 下 5 个测试 JVM + verifyGate 的 verifier JVM 同时占内存 ⇒ native OOM；**片数不变、只把 `--max-workers` 降到 2** 即可跑出干净读数——这符合「禁降片换并行」的口径（降的是并发不是覆盖面）。
- **`releaseGate` 一条命令跑到底在本机内存条件下不可靠**：buildPlugin + verifyGate(3 目标) + testShards(5 片) + e2e 同批，实测 13m28s 后被内存打断。**改分阶段单跑**（buildPlugin → 各自 verify → `testShards --max-workers=2` → e2eFakeIde），每段拿到自己的读数。
- **`hs_err_pid*.log` / `replay_pid*.log` 是崩溃转储，必须删、不得提交**；判红前先 `rg "insufficient memory|Out of Memory|Native memory allocation" hs_err_pid*.log`。

## ⚠️ 2026-10-28 三次实测：内存吃紧时先数「有几条测试链在跑」，别只看自己那条

用户看到任务管理器一堆 `OpenJDK Platform binary` 占内存，让我把「我并行跑的」跟无关的分出来。按命令行归类的实测画像（工作集近似）：

- **master 树（本次门禁）**：Gradle 守护进程 2.8GB + `testShard3`/`testShard4` 执行器各 ~1.5GB + gradlew 壳——约 6.0GB。
- **`mybatis-plus-sql-visualizer-dev` 树**（**另一条 ZCode 会话**在跑）：daemon 0.6GB + `shard1`/`shard5` 执行器 ~0.4/0.3GB——约 1.3GB。
- **与构建无关**：用户自己的 IntelliJ IDEA 2026.2 及平台测试运行时启动桩。
- ⇒ 真实原因是**两条测试链同时在跑**（各 5 片）+ 开着 IDE，这才解释前面的 `mmap failed: G1 virtual space`。

**归类方法**（可复用一行判据）：`CommandLine` 含 `GradleDaemon` = 守护进程；含 `<某树>/build/test-sandbox` = 该树的测试执行器；含 `gradle.appname=gradlew` = 前端壳；含 `IntelliJIdea2026.2` = 用户 IDE。**另一会话工作树的进程一律不杀**，要腾内存只能停自己这条链（停 = 本轮权威读数作废）。

**另附一条「用户在跑沙盒/要跑沙盒」时的回答口径**：用户问「我启动沙盒会不会影响你跑门禁」——会，且要讲清三条机制（共享 `build/classes` 被重编污染读数；构建锁互斥让分片像卡住；内存余量 8.6GB 时再叠 IDE 极易 native OOM），并按「①等门禁跑完再起（推荐）②我先提交打包你再起 ③独立工作树」给选项；**还要提醒「工作树有未提交改动时，用户测到的是中间态」**（那轮参数修复未提交，此时沙盒会看到参数缺失，容易被误判成没修好）。

**Why**：不做这件事就只能等 15 分钟，且现有 5 片机制的「并行」认知是错的——按「加片数就更快」调参会加片不加速。**不要直接把 5 片改成并发**：测试套件存在并发共享态，不先隔离就上会引入 flake（本轮已抓到 1 例）。**也不要一看到 native OOM 就判「环境受限」**——先降 `--max-workers` 重跑，能跑住就是并发度问题。

## ⚠️ 20261029 T-ReleasePerf9 定案：限流机制在役，本条「串行/并发」之争终结

- **形态之争终结**：10-20「严格串行 911s」（旧树 1870b41d）vs 10-28「真并发 OOM」——**并发是当前形态**（10-20 读数已过时）。并发度不再靠 `--max-workers` 或祈祷：**共享构建服务限流在役**（`mpvTestLaneLimiter`，缺省 2 / releaseGate 编排内 3 / `-PtestShardConcurrency=N` 显式），`./gradlew testShards` 一条命令默认内存安全，OOM 兜底不再需要手工 `--max-workers` 或人肉分阶段。
- **读数换挡**：串行基线 16m25s（限流 1 对照轮）→ 缺省限流 2 估 8.5-10min → 限流 5 全并发 5m2s（execSum +27% 争用膨胀——路数收益要按膨胀折算；free 4.8GB 未 OOM 但属危险区，编排内缺省取 3 的依据）。
- **错峰实现已变**：逐片 doFirst sleep → 共享前置任务 `testShardStagger`（限流下叶子 sleep 占槽=第二波白睡整段；releaseGate 内缺省 240s，S3 A/B 定案）。看 START 戳判形态时注意戳现在全部在 stagger 任务之后。
- **行为观察**：fail-fast 取消范围随失败时序漂移（失败分片完成早→排队分片被砍）——权威轮一律 `--continue`，聚合读数用 `dev-support/test-shard-aggregate.py` 从 XML 汇总（BUILD FAILED 时聚合 doLast 不执行）。
- 详版＝计划 `docs/开发计划/20261029-0245-T-ReleasePerf9-…` §七 + 经验总结 `docs/经验总结/20261029-0300-T-ReleasePerf9…`；地板与门禁侧读 [[release-gate-timing-floor]]。

**How to apply**：用户抱怨全量慢时，先用 START/END 戳确认分片是否真并行（`grep "testShard[0-9] \(START\|END\)" 日志`），再谈路线；多 fork 一律否决；并发路线必须带「buildSrc 预热 + 串行隔离清单 + 内存闸门」三件。串行 `testShards` 语义不变，仍是发布门禁权威读数。

相关：[[parallel-build-resource-rules]]（构建并发上限 2 路、Commit 硬顶、R15/R16 顶格形态）、[[project-test-conventions]]（testShards 定例与进度脚本）、[[project-line-ending-policy]]
