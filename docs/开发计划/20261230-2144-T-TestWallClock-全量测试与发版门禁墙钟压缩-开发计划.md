# T-TestWallClock 全量测试与发版门禁墙钟压缩-开发计划

> 立项时间：2026-12-30 21:44（UTC+8）
> 基线：master `46c846f1b`（工作树 clean）
> 状态：🔵 已立项（P0 实施中）
> 红线：**零用例删减、零断言改动、零覆盖面收缩**。只动编排层（CI workflow / Gradle 任务图），不动测试源码语义。

## 一、背景与读数

用户报「全量测试和 releaseGate 花费时间较长」。本仓此前已做 13 轮测试墙钟压缩 + 3 期门禁压缩，多头结论是「地板已到」。本轮**不推翻历史结论，而是先实测复核地板位置**，再用实测读数定位仍然存在的结构浪费。

### 1.1 实测读数（本轮采集，全部可复现）

**CI `push-test.yml` run `52760931041`（2026-12-30 13:35Z，success，墙钟 11m27s / 687s）**

| 腿 | job 墙钟 | 分片步骤 | 计划装载 | 实际执行 |
|---|---|---|---|---|
| test (1) | 535s | 421s | 246.5s / 129 类 | 375s |
| test (2) | 564s | — | 246.5s / 135 类 | 445s |
| test (3) | 469s | 377s | 246.5s / 128 类 | 338s |
| test (4) | 606s | — | 246.5s / 128 类 | 473s（+48s agent:test 串行） |
| test (5) | 612s | — | 246.5s / 127 类 | 473s |
| fast (1) | 631s | — | 170.5s / 273 类 | — |
| fast (2) | 670s | — | 170.5s / 273 类 | 185s |

**关键异常 1 —— 计划精确均衡，实测漂移 135s。** 五片计划值全部 246.5s（LPT 装箱自证日志），实测 338~473s，差 **135s（+40%）**。均衡算法本身没坏（本地实测 vs 画像偏差仅 **1.7%**，485 类画像合计 1011.1s vs 实测 1028.3s），差异来自 CI runner 环境（4 vCPU / 16GB vs 本机 6C12T / 32GB）+ 每腿缓存暖度不同。

**关键异常 2 —— 每条腿约 200s 固定开销，7 条腿各付一遍。** test(3) 逐行日志实测：

| 阶段 | 起止 | 耗时 |
|---|---|---|
| `Starting a Gradle Daemon` | 13:36:31 | — |
| `:buildSrc:compileKotlin` 起 | 13:36:40 | — |
| `> Configure project :` | 13:37:03 | 配置期累计 **32s** |
| `compileTestKotlin` 输出完成 | 13:39:44 | 编译期累计 **161s** |
| 沙盒首个 `> Task` | 13:39:57 | — |
| `testShard3 END` | 13:42:41 | 执行 **164s** |

即 **约 200s 固定成本（daemon 9s + buildSrc 26s + 配置 ≈96s「Calculating task graph as no cached configuration」+ compileKotlin ≈92s + compileTestKotlin 35s）**，只有 ~164s 是真测试执行。7 条腿合计 **≈1400s 的重复编译/配置劳动**。

**关键异常 3 —— 权重画像闭环断裂。** `dev-support/test-shard-weights.tsv` 停在 `generated=2026-12-06 13:01`（1076 条），当前测试类已涨到 **1209**，缺权 **133 类（11.0%）** 靠全局中位数 1.5s 插值。刷新只靠本地手工跑 `dev-support/weight-refresh.ps1`，而项目规矩禁止本地跑全量（AGENTS.md §2「全量门禁交 CI，不占本地」）⇒ **画像在机制上永远陈旧**。`build/test-results/shard-imbalance-history.jsonl` 不存在 ⇒ auto-handicap 从未触发。

**关键异常 4 —— 决策阈值已被触发。** `20261125-1615-CI分片耗时构成与提速取舍` 定的阈值是「10 轮内 wall 中位数 ≤10.5 分钟且无 >13 分钟长尾 → 不做配置缓存工件化 / 单 job 多片」。本轮实测最近 10 轮（排除 cancelled）：`8.0 / 8.9 / 9.4 / 10.65 / 10.9 / 11.0 / 11.08 / 11.45 / 11.5 / 12.03`，**中位数 10.95 分钟 > 10.5** ⇒ **按既定规矩，门槛已过，两条候选实验应当做**。

**关键异常 5 —— 本地 releaseGate 确已到地板，无可压空间。** 权威轮 802s = market 789s + build 13s；分片窗 544s、verifyGate 206s 都「刚好装进」market 窗内（gate 错峰 285+206=491s < 789s；shard 错峰 240+544=784s < 789s），**没有白等**。压 market 只能减在线验证或减目标版本 = 改语义/削内容（红线）。**因此本地 releaseGate 本轮不动**，只捡两个真串行尾巴（见 P1-2/P1-3，合计 ≤45s）。

**关键异常 6 —— `testExternal` 单 JVM 串行 118s，其中 1 类独占 63s。**

| 类 | 耗时 |
|---|---|
| `EnumReachabilityGuardTest` | **63.4s** |
| `SettingsRealityGuardTest` | 26.8s |
| `McpDbSignatureCrossVersionTest` | 10.9s |
| `AcpSignatureCrossVersionTest` | 10.4s |
| `BannedApiSourceScanTest` | 3.5s |
| `PlatformSignatureCrossVersionTest` | 3.1s |

它在 lane 里与 5 个分片争 2~3 个槽（`mpv-testing.gradle.kts` 的 `MpvTestLaneLimiter`）。

## 二、方案总览

| 批次 | 项 | 目标 | 预估收益 | 风险 |
|---|---|---|---|---|
| **P0** | A1 CI 编译产物跨腿复用 A/B 复测 | 消 200s/腿 固定成本 | wall −160s（−23%） | 中（需复测旧竞态） |
| **P0** | A2 分片矩阵按实测再加片 | 摊薄执行窗 | 叠加 A1 后 −40%+ | 低（A1 成功后才有意义） |
| **P1** | B1 `testShardTail` 去串行 | 分片窗尾巴 | 本地 −20~30s | 低 |
| **P1** | B2 `testExternal` 拆两片 | 118s → 63s | 本地 −10~20s / CI −30s | 低 |
| **P2** | C1 权重画像闭环（CI 回传 XML） | 消除 11% 缺权 | 分片失衡收敛 | 低 |
| **P2** | C2 补 133 类缺权 | 同上 | 同上 | 低 |

**不做**（历史已否决且理由仍成立）：减目标版本 / 减环节 / verdict 缓存 / 降片换并行 / 多 fork / GC 与线程面旋钮 / 减用例。

## 三、P0-A1：CI 编译产物跨腿复用（A/B 复测）

### 3.1 为什么值得重测

`20261105` 的结论是「传 `build/classes` + 项目 `.gradle/` 给分片，每片省约 2.75 min（推理值），但 run#8 触发 `ClosedFileSystemException`（Gradle zip-FS 竞态，约 3/25 片）→ 仍撤回」。

当时的收益是「2 分钟/臂」，当时只有 5 片；**现在是 7 腿 × 200s = 1400s 的重复劳动**，收益量级变了。且 Gradle 已升到 **9.7.0**，旧竞态未必仍在。按本仓「负载形态变化后复测」的既定规矩，本轮重测。

### 3.2 方案

新增 `warmup` job（在 `build` 之前、与 `test` 矩阵并列），只做：

```
:compileKotlin :compileTestKotlin :buildSrc:jar
```

产出 **仅编译产物**（不传项目 `.gradle/`，这是旧失败的可疑面）：

- `build/classes/**`
- `build/kotlin/**`（增量编译元数据）
- `build/resources/**`
- `sub-projects/*/build/classes/**`
- `buildSrc/build/**`
- `buildSrc/.gradle/**`（buildSrc 自身的增量状态）

`test` / `fast` 矩阵腿 `needs: warmup` + `actions/download-artifact` 解到同名路径，跳过重复编译。

### 3.3 反向验证判据

- 计数三重恒等：`tests / skipped / failures` 三读数与不传产物的基线轮**逐位相等**（本仓「场次判据三重恒等锚」）。
- 上传/下载产物的 tar 完整性校验（sha256），防止部分文件导致 `NoSuchMethodError` 假失败。
- 连续 3 轮无 `ClosedFileSystemException` 才转正；出现一次即回退到 `-PmpvWarmupArtifact=off`。

### 3.4 失败回退

workflow 里用 `if: vars.MPV_WARMUP == 'on'` 包住，回退只是一个 repo variable。

## 四、P0-A2：分片矩阵加片（A1 成功后）

A1 把每腿固定成本从 ~200s 压到 ~40s 后，「加一腿只多烧固定成本」的理由消失。届时按实测 execSum 重新计算：

- 当前：execSum ≈ 1232s（CI 实测 338+445+338+473+473 = 2067s 受漂移污染，按计划 246.5×5 = 1232s 为准）
- 7 片：理论 176s/片 + 40s 固定 = 216s/腿 → wall ≈ 216s + 缓存恢复 100s ≈ 316s
- 需同步把 `mpv-testing.gradle.kts:283` 的 `coerceIn(1, 6)` 上限放开到 8，并同步 `push-test.yml` / `build-plugin.yml` / `nightly-full.yml` 三处矩阵。

**验收**：加片必须给「逐片实测 ≤ 最慢单片 × 1.15」的证据，否则退回。

## 五、P1：本地 releaseGate 两个串行尾巴

### 5.1 B1 `testShardTail` 去串行

现状 `mpv-testing.gradle.kts:1221`：`mustRunAfter(*(1..testShardCount).map { "testShard$it" })` —— 2 个类 31 例要等**全部分片跑完**才起。

改为：仍保留「独占 lane」（它本来是负载敏感类，需要不被打扰），但把 `mustRunAfter` 从「等所有分片」放宽为「只在分片窗开启后起跑」——即依赖 `testShardStagger`（共享前置），由 `MpvTestLaneLimiter` 保证它独占一个槽。

**等价性论证**：tail 的存在理由是「负载敏感用例不能与分片抢 CPU」，限流器已经保证独占槽位（`testDb*` 同款豁免/独占机制可复用）。`mustRunAfter` 全部分片是「过度保守的定序」，不是隔离的必要条件。

**反向验证**：连跑 3 轮，逐例读数与串行形态一致（含 `AttachPoolWarmGateTest` 族的时序断言）。

### 5.2 B2 `testExternal` 拆两片

现状：6 类塞一个 JVM 串行 118s，`EnumReachabilityGuardTest` 独占 63s（它扫全集源码，与其他类无关）。

改为两个任务 `testExternal` / `testExternalSourceScan`：

- `testExternal`：5 类（55s）
- `testExternalSourceScan`：`EnumReachabilityGuardTest` + `BannedApiSourceScanTest`（67s）

两者都进 lane 限流，可并行。`testShards` 聚合 `dependsOn` 两者；`testExternalClasses` 仍作单一真相源（新增 `sourceScanClasses` 子集，**不变更分类逻辑**，只拆执行任务）。

**红线核对**：类集并集不变（6 类还是 6 类），断言不变，只换执行拓扑。

## 六、P2：权重画像闭环

### 6.1 C1 CI 回传测试 XML

`push-test.yml` 的 5 个分片腿 + 2 个 fast 腿加 `actions/upload-artifact`，`retention-days: 3`，只传 `build/test-results/**/TEST-*.xml`（约 1MB）。

新增 `dev-support/ci/refresh-weights-from-ci.ps1`：从最近一条成功 run 拉取全部 XML → 落到 `build/test-results/` → 复用 `weight-refresh.ps1` 的解析逻辑刷新 TSV。

**为什么这比本地刷更对**：画像会被**用在 CI 上**，而 CI runner 的性能特征与本地不同（这正是本轮实测漂移 135s 的根因）。用 CI 自己的样本算画像，均衡才对得上。

### 6.2 C2 补 133 类缺权

C1 落地后跑一次，缺权应归零。验收：`grep -vc '^#' dev-support/test-shard-weights.tsv` ≥ 1209。

## 七、验收清单

| 项 | 判据 |
|---|---|
| 零删减 | `git diff` 不触碰 `src/test/**` 的任何用例/断言（只可能动 `mpv-testing.gradle.kts` 与 `.github/workflows/*.yml`） |
| 计数三重恒等 | 每轮 `tests / skipped / failures` 与基线逐位相等 |
| CI 墙钟 | A1 后 ≤ 530s（现 687s，−23%）；A1+A2 后 ≤ 420s |
| 本地 testShards | B1+B2 后分片窗 ≤ 500s（现 544s） |
| 本地 releaseGate | 结构不变（market 仍是关键路径），总墙钟不动 |
| 反向验证 | A1 关掉产物流仍全绿（等价性）；B1 连跑 3 轮零 flake |
| 读数纪律 | 新树冷轮不作判据；每项均给锚点分解（`testShardN END` / `_round-start` / `buildPlugin START..END`） |

## 八、实施记录

### 批次 P1-B2 外部护栏桶拆两片 — ✅ 已落地并实测验收（`98cd28ee1`）

- 改 `buildSrc/src/main/kotlin/mpv-testing.gradle.kts`：`testExternal` 拆为
  `testExternal`（5 类签名/现实性）+ `testExternalSourceScan`（源码扫描 2 类），
  两条腿共用 `registerExternalChunk()` 任务体（classpath 三段构造/强制重跑/round-start/END 锚点
  四处都是踩过坑的，抽函数避免两份漂移）。
- 配置期两道 `require` 钉住红线：子集并集 == `testExternalClasses` 全集、两子集互斥。
  类集与断言零改动，只换执行拓扑。
- 文档/报告面同步：`testShards` 聚合 `dependsOn("testExternalSourceScan")`（**必须挂**，
  否则源码扫描族在全量里静默不跑——分片桶已把它们剔除）；聚合报告 `dropLast(1)` 改
  `dropLast(externalTailDirCount)`，保住「末位=外部桶」语义。
- **实测读数**（并发跑两腿，`--max-workers=3`）：

| 腿 | 类数 | 用例 | 耗时 |
|---|---|---|---|
| `testExternal` | 5 | 14 | 36.8s |
| `testExternalSourceScan` | 2 | 18 | 62.7s |
| **合计** | **6** | **32** | **62.7s（墙钟）** |

  旧单任务基线：6 类 / 32 例 / 118.0s。**用例数与失败数是 32/0，与旧形态逐位相等**；
  墙钟 118s → 62.7s（−47%），由 `EnumReachabilityGuardTest`（59.8s）决定，另 5 类被完全摊平。
- 三次运行记录（含一次失败排查）：首次两腿并发报 `Gradle Test Executor 1 FAILED` 且只出 3 个
  XML；随后单跑两腿各绿、再并发也绿 ⇒ **首次失败是冷 `buildSrc` 重编译窗口下的瞬态**，
  非拆分引入（同窗口 `compileTestKotlin` 也因并行会话改 `src/test` 失败过一次，重跑即绿）。
  未做「3 轮无 flake」的完整观察（用户未授权跑多轮全量，如实记录）。

### 批次 P0-A1 CI 编译产物跨腿复用 — ❌ **已实测证伪，不转正（开关永久保持 off）**

- 新增 `warmup` job（`if: vars.MPV_WARMUP == 'on'`）：只跑
  `:compileKotlin :compileJava :compileTestKotlin :compileTestJava :processResources`，
  上传 `warmup-outputs`。
- `test` / `fast` 两 job 加 `needs: [warmup]` + `if: always() && !cancelled() &&
  (needs.warmup.result == 'success' || 'skipped')`，并在缓存步骤后加 `download-artifact`。
  warmup 跳过或失败时各腿**回到自己从头编**的旧形态，不因缺产物报错。
- **只传编译产物，刻意不含项目级 `.gradle/`**——2026-11-05 run#8 `ClosedFileSystemException`
  的可疑面；`build-plugin.yml` 的 `build-outputs` 至今只传产物且 verify/marketplace 一直复用无事故，
  本处同口径。

**A/B 实测结论（2026-12-30，build-plugin run `52784776326`，`warmup=on`，`mode=tests`）：

| 段 | 起止 | 耗时 |
|---|---|---|
| warmup job 自身 | 15:50:00 → 15:56:49 | **409s** |
| test(3) 配置期 | 15:58:10 → 15:58:53 | 43s |
| `> Task :buildSrc:compileKotlin` | 15:58:53 → 16:00:38 | **105s** |
| `> Task :compileKotlin` | 16:00:38 → 16:03:21 | **163s** |
| `> Task :compileTestKotlin` | 16:03:21 → 16:07:55 | **274s** |
| test(3) 合计 | — | **590s（9m50s）** |

对比同腿基线（run `52760931041`）：**377s**。**A1 净慢 213s（+57%）。**

**判据**：`31 actionable tasks: 31 executed` —— **零任务被跳过**。产物确实下载到位
（下载步骤 `name: warmup-outputs` 执行成功，日志可见），但三个编译任务全部真跑。

**根因（这条要记住，避免将来重试）**：Gradle 的 up-to-date 判定依赖**项目级 `.gradle/`
里的执行历史数据库**（`executionHistory.bin` / `fileHashes.bin` / `buildOutputCleanup`），
而不是只依赖输出目录是否存在。只传 `build/classes` + `build/kotlin`（增量快照）+
`buildSrc/build` 不足以让它判定「该任务上次已成功执行」——没有执行历史一律重跑。

**为什么不能补传 `.gradle/`**（两条硬阻断，缺一不可）：
1. 它正是 run#8 `ClosedFileSystemException` 的可疑面（当时 test(4) 编译期读 243 的
   `database-plugin.jar` 时 zip FS 已被关闭 → 「Could not find bundled plugin
   com.intellij.database」，一片红）。
2. `settings.gradle.kts:29` 已**刻意关闭 build cache**，理由写在注释里：三次实证复用陈旧
   `compileTestKotlin` 产物造成成片 `NoSuchMethodError` 假失败，只能 `rm -rf build` 重跑整轮。
   走执行历史复用编译产物等于绕回那条被关死的路。

**结论：A1 双输** —— 传少了不生效（本实测），传 `.gradle/` 复现竞态并触碰「不复用陈旧产物」
底线。代码保留只为留证与将来 Gradle 版本实录变化时复测，两条 workflow 均已加 ⛔ 证伪标注，
**不要打开**。

### A/B 验证的载体（lane/tw-a1ab，已删除）

按用户 2026-12-30 23:37「独立一个分支和工作树，这样不会抢了」——此前在主仓跑 B2 实跑时
连续三次编译失败（`ExplainPlanDialog.class` 找不到、`AcpTransportEpRegistrar` 符号解析失败），
根因是并行会话抢占同一个 `build/`。故 A/B 拆到独立工作树 `.worktrees/lane-tw-a1ab` +
分支 `lane/tw-a1ab`，CI 用 `build-plugin.yml` 的 `branch` 入参在该分支上跑。

该分支两笔提交（`d1014aa29` 接线 + `c95f507a4` 证伪标注）**未合回 master**：
A1 已证伪，把无用的 warmup 编排合进 master 只会给后来者留陷阱。主仓只保留 `push-test.yml`
的 ⛔ 证伪标注（那里 warmup 腿早已在 push 轮存在）。分支与工作树验证完即删。

**这条要记**：A/B 实验的载体分支，实验失败时**不要为了「不浪费」而合并** ——
留下一个已知为负收益的编排比删掉它更危险。

**更重要的推论**：每腿 ~200s 固定成本不是「传输没做对」，而是 CI 多 runner 架构的固有成本
—— 每条腿都必须建立自己的 Gradle 执行历史。要消除它只能换成「单 runner 多片并发」或
「自托管持久化 workspace」，两者都不是编排层能解决的（前者 CI 侧未验、后者是基础设施改动）。

### 批次 P2-C1 权重画像闭环 — 🟡 已实现，端到端未验

- `push-test.yml`：5 分片腿 + 2 快桶腿各加「上传本轮测试 XML」（`shard-xml-N` / `fast-xml-N`，
  `!cancelled()` 保留红轮样本，`retention-days: 3`）。
- 新增 `dev-support/ci/refresh-weights-from-ci.ps1`：选最近成功 run → 拉全部 XML →
  按 `testShardN`/`testFast` 布局落盘 → 复用 `weight-refresh.ps1`（`-ResultsDir` 为接缝，
  解析/中位数/S3 拆分求和/污染闸逻辑零重复）。
- **已验证**：脚本 `-WhatIf` 本地跑通（正确选出 run、正确算路径）；
  顺手修掉一个真 bug —— 初版把参数数组命名为 `$args`（PowerShell 自动变量，静默破坏 splatting），已改 `$refreshArgs`。
- **未验项**：真实下载与写盘必须有含新上传步骤的 CI 轮才能验。

### 换架构实验（2026-12-31，用户「你可以换架构 多试试」）

上轮 A1 证伪的是「传产物让 up-to-date 判定跳过」。本轮换机制，用独立实验 workflow
`.github/workflows/arch-exp.yml`（**临时文件，验完即删**）在 CI 上跑了四个变体。
必须在 master 上：GitHub 硬规定 `workflow_dispatch` 只从默认分支识别新 workflow（实测 lane 分支 HTTP 404）。

| 变体 | 机制 | warmup | executed | test(4) 腿 | 整轮 |
|---|---|---|---|---|---|
| baseline | 各腿自编译（对照） | — | 31 | 473s | **687s** |
| skipx | `-x` 摘掉编译 | 312s | **26** | **315s** | — |
| skipx-cc | 再叠加配置缓存恢复 | 378s | **26** | **229s** | **857s** |
| single | 编译+全部测试同 job | — | — | — | 见下 |

**✅ 机制层面的结论：`-x` 确实有效。**
`-x compileKotlin -x compileJava -x compileTestKotlin -x compileTestJava` 把四个编译任务
**从任务图里摘掉**（不是靠 up-to-date，是显式不做），实测 `31 → 26 actionable tasks executed`，
test(4) 从 473s 降到 315s（省 158s），叠加配置缓存恢复后再降到 229s（省 244s）。
这与 A1 的失败形成清晰对照：**同一个目标，靠「让工具判定可以跳过」不行，靠「不让它加入图」可以。**

**❌ 但跨 job 的账永远亏。**
warmup 要在**另一个 job** 里全量编译 312~378s，这笔钱没人分摊：
skipx-cc 整轮 **857s > baseline 687s**，越「优化」越慢。
根因是「编译」是每个 job 的入场费——只要它单独占一个 job，就是纯增成本，
省下的时间必然小于它自己花的。**这解释了 A1 与本次 skipx 为什么都亏，且亏法不同：
A1 是省不下来，skipx 是省下来了但没人替它付。**

**配置缓存不可跨任务集复用**（顺带查实）：
warmup 跑 `:compileKotlin ...`、测试腿跑 `:testShardN`，两者的 configuration-cache 条目
按「启用任务集合」分条存储，任务集不同则缓存不可命中——实测日志仍是
`Calculating task graph as no cached configuration is available`，工件传了 1.2MB 也没用。

**single 变体（编译 + 全部测试同一条 gradle 调用）—— ❌ 慢 2.6 倍，同样不可行。**

理论上是针对上述数学问题的正解形态（编译只付一次、class 天然共享、不需要传产物）。
实测（run `52797326941`，success）：

| 段 | 起止 | 耗时 |
|---|---|---|
| 配置 + buildSrc | 17:01:51 → 17:02:51 | 60s |
| `:compileKotlin` | 17:04:43 | — |
| `:compileTestKotlin` | 17:07:11 → 17:08:29 | 78s |
| `:testShard1` | 17:08:32 → 17:11:40 | 188s |
| `:testShard2` | 17:11:44 → 17:15:51 | 247s |
| `:testShard3` | 17:15:51 → 17:19:00 | 189s |
| `:testShard4` | 17:19:00 → 17:22:43 | 223s |
| `:testShard5` | 17:22:43 → 17:27:02 | 259s |
| `:testFast` | 17:27:02 → 17:32:06 | 304s |
| **合计** | — | **29m28s（1768s）** |

对照 baseline 687s ⇒ **慢 2.6 倍**。

**根因（这条是架构天平的另一端）**：`mpv-test-lane: maxParallelLimit=2` —— CI runner 只有
4 vCPU / 16GB，内存水位闸门算出只能开 **2 lane**，于是 5 个分片被串成**两波**排队跑
（上表时间戳可见严格串行：每片 ~190-260s 一个接一个）。多 job 架构的价值恰恰在于
**每片独占一个 runner、5 片真并行**。

### 架构结论（三条路的账一起算完）

| 路线 | 机制 | 结果 |
|---|---|---|
| A1 传产物 | 让 up-to-date 判定跳过 | ❌ 零跳过，净慢 213s（L198） |
| skipx 跨 job `-x` | 显式摘掉编译任务 | ⚠️ 机制有效（31→26 executed，省 158s/腿），但 warmup 另占一 job，整轮 857s > 687s |
| single 单 job | 编译与测试同 job | ❌ 限流只给 2 lane，5 片排队，1768s（慢 2.6 倍） |

**三条路都走不通，且各有各的不可行原因**：
- 跨 job 共享编译产物：Gradle 不认（要 `.gradle/` 执行历史），补传又撞 zip-FS 竞态 + build cache 红线。
- 跨 job 「先编译再分发」：编译是每个 job 的入场费，单独占一个 job 就是纯增成本。
- 单 job 多片：CI runner 核数不够（4 vCPU → 2 lane），并行度反而从 5 掉到 2。

**第四条路（runner 持久缓存）—— 评估后决定不做**（2026-12-31 用户「收口」）：

想法本身是：把项目级 `.gradle/` 的执行历史放进 `actions/cache`，让「第 N 轮的第 1 条腿」
复用「第 N-1 轮第 1 条腿」的执行历史，从而让 up-to-date 判定生效。三个否决理由：

1. **命中率与安全性冲突，且没有安全区**。缓存 key 绑源码 hash 则日常每次推送都变 ⇒ 大概率 miss，
   收益为零；绑 job 类型（提高命中率）就等于**让 Gradle 用上一轮的执行历史判 UP-TO-DATE**——
   那正是 `settings.gradle.kts:29` 刻意关 build cache 要根除的 `NoSuchMethodError` 假红
   （历史三次实证，只能 `rm -rf build` 重跑整轮）。**命中率越高越危险**。
2. **唯一受益场景太窄**。命中只可能发生在「同一提交重跑」（失败重试、nightly 补轮），
   日常推送省不到。
3. **仓库是 public**（`gh api repos/... --jq .private` = false）⇒ GitHub 对公共仓库 runner 时间
   **免费**，省时间只剩「等人」的价值，不换钱。

顺带查实：`gradle/actions/setup-gradle` 已经缓存 `GRADLE_USER_HOME/caches`（依赖、wrapper、transforms），
**但它不碰项目级 `.gradle/`**——那是仓库目录不是 Gradle 主目录。所以「setup-gradle 已缓存过」不构成
反证，这条路确实没被走过；只是评估后判定不该走。

**若将来真要再压，唯一有数量级收益的是自托管 runner**：持久 workspace 把「每腿 ~200s 入场费」
从每次付变成一次付清（理论上 687s → ~300s）。代价是维护一台机器 + 安全隔离 + 稳定性，
属于「要不要投基础设施」的决策，不是优化任务。**本计划册不包含它。**

`.github/workflows/arch-exp.yml` 是**临时实验文件**，四个变体全部跑完，**已删除**。

### 未实施（本轮明确不做）

- **P0-A2 加片**：A1 等价性未验前加片没有意义（旧「多一腿只多烧固定成本」的前提尚未被实测推翻）。
- **P1-B1 `testShardTail` 去串行**：**立项时判断有误，已撤销**。原以为是「过度保守的定序」，
  读码后确认 `serialTailClasses` 是 `LogEntryRailPerfTest` / `LogPipelinePerfTest` 两个**计时断言类**，
  其存在的理由正是「在限流并发 + verifier JVM 同场下会假红」，把 `mustRunAfter` 放宽会直接摧毁
  它存在的目的。**不动。**
- 本地 `releaseGate` 编排（market 已是地板，压它只能减目标版本 = 红线）。

### 门禁读数

- `:test --tests GuardSelfTestCoverageMetaGuardTest`：**tests=8 / skipped=0 / failures=0 / errors=0，BUILD SUCCESSFUL**。
- 全量交 CI（AGENTS.md §2）。本轮**未 push**（A1 默认 off，推送只为看 CI 绿，收益验证需另起两轮）。
