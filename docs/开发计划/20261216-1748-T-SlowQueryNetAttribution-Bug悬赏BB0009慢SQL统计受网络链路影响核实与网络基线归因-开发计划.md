# T-SlowQueryNetAttribution：Bug 悬赏 BB-0009「慢 SQL 统计受外部网络链路影响」核实与网络基线归因

- **立项日**：2026-12-16 17:48（Asia/Shanghai）
- **基线**：master `7291b5f39`
- **分支**：车道 `lane/slow-query-net-attribution-t1`、`lane/slow-query-net-attribution-t2`，合流于本地集成分支 `integration/slow-query-net-attribution`（`d9bb36614`）；**不合 master、未推远端**
- **实施状态**：T1/T2 已实施；真机验收通过（[验收文档](../验收文档/20261216-1920-T-SlowQueryNetAttribution-BB0009-真机验收文档.md)）；验收中修复两处：BannedApi fatal 透传（`4e47cdaa1`）、网络读数变化显式重绘（`d9bb36614`）
- **来源**：站内 Bug 悬赏 **BB-0009**（`status=待审核`，提交时间 2026-12-16 09:28:44 UTC = **17:28:44 Asia/Shanghai**；插件 `v2026.12.16`、IDE `2026.3`、win11、JDK 17、无附件、`source=web`）
- **定性**：**问题客观存在（慢查询统计口径把网络链路 RTT 一并计成执行耗时、且无网络维度/基线/提示），机制可复现**；按反馈建议补「网络环境探测 + 慢查询网络归因」。

## 一、反馈原文（脱敏后全文）

标题：**慢 SQL 统计受外部网络链路影响，存在统计误差**

> 慢 SQL 统计插件捕获到慢 SQL 记录，使用 Navicat 执行该 SQL 时查询耗时偏高；经代码核查，SQL 本身不存在性能缺陷。根因为客户端代理（梯子）导致网络链路延迟高，查询耗时变长，造成慢 SQL 统计误报，干扰开发人员定位真实 SQL 性能问题。建议增加网络环境检测：本地场景探测网络延迟，线上场景探测基准 SQL 时延；网络异常时增加标识提示，区分是 SQL 本身性能问题还是网络链路问题。

复现步骤：

1. 客户端开启代理 / 梯子，通过该网络链路连接数据库
2. 使用慢 SQL 统计插件采集慢 SQL 数据
3. 在 Navicat 中执行对应 SQL，观察到查询耗时较高，被判定为慢 SQL
4. 排查业务代码，确认 SQL 本身无性能问题；关闭代理后，相同 SQL 执行耗时恢复正常

期望：慢 SQL 统计能力可识别网络链路异常情况，区分网络延迟与 SQL 本身性能问题；本地、线上分别增加时延探测，网络异常时给出提示，避免误统计。

实际：插件仅统计 SQL 整体耗时，无法区分耗时来自 SQL 执行还是网络传输，网络异常时会产生错误的慢 SQL 记录，误导问题排查。

## 二、核实读数（已跑，非推断）

### 2.1 耗时测量：整个 JDBC 调用窗（含网络往返）

- `sub-projects/sql-visualizer-agent/.../hook/StatementHandler.java:92` `final long startNanos = System.nanoTime();` → `:109` `durationNanos = System.nanoTime() - startNanos;`——包住的是 `method.invoke(raw, args)` **整段**（驱动发包、等响应、取结果全在窗内），没有任何网络/本地执行拆分。
- `src/main/kotlin/.../log/agent/AgentEventAdapter.kt:49-58`：`rawDurationMs = event.durationNanos / 1_000_000L` → 只过 `DebuggerSuspendTracker.compensatedDurationMs(...)`（仅扣调试器挂起墙钟，`DebuggerSuspendTracker.kt:1-22` 明写只处理断点挂起）→ 写入 `executionTimeMs`、`durationKind = DurationKind.EXECUTION`。
- `log/DurationKind.kt:16-22` 只有 `EXECUTION`（agent 直测）/ `APPROXIMATE`（日志文本解析）两档，**无网络维度**。

### 2.2 慢查询判定与统计：纯阈值，无网络上下文

- `log/SlowQueryDetector.kt:19-22` `isSlow(executionTimeMs, thresholdMs) = executionTimeMs >= thresholdMs`；`:84-87` `SlowQueryCounter.report(executionTimeMs)` 仅计数。
- `log/SqlLogPanel.kt:2288-2291` 刷新时 `slowQueryCounter.reset(); snapshot.forEach { slowQueryCounter.report(it.executionTimeMs) }`；`:2594-2601` 工具栏「慢 N」标签直接读 `slowCount`。
- `log/LogEntryRendering.kt:216-230` `formatDurationFragment` 只按阈值分三色；`log/LogEntryFiltering.kt:275-287` 「只看慢查询」同样只比阈值。
- 全仓 `src/main` 搜索 `InetSocketAddress` / `Socket` / `isReachable` / `latency` / `rtt` / `ping`：**只有 `AgentManager` 自己的 loopback 监听**，**零网络延迟探测、零基线、零异常标识**。

### 2.3 机制复现（已跑）

- 跑 `./gradlew :sql-visualizer-agent:test --tests "cn.song.mybatisplus.sqlvis.agent.hook.StatementEventTimeTest"` → **BUILD SUCCESSFUL（23s）**。
- 该用例用代理 Statement 在 `execute()` 内 `Thread.sleep(80)`（模拟网络链路延迟），断言 `event.durationNanos / 1_000_000L >= SLOW_MS - 10` 通过——**execute 内任何延迟（含网络）都被原样计入耗时**。
- 真实链路复现（验收阶段做）：本地起带延迟的 TCP 代理转发 MySQL 3306，demo 数据源改指代理端口 → 简单 `SELECT` 耗时虚高并被判慢查询；同时可验证无代理直连不触发。

### 2.4 结论

| 问题 | 核实结果 |
|---|---|
| 问题是否存在？ | **存在**。耗时口径是「JDBC 调用墙钟」，网络链路 RTT 全额计入；慢查询判定/计数/筛选全部只看阈值，无网络基线、无异常标识。 |
| 是否可以复现？ | **可以**。单测已证「execute 内延迟 → durationNanos 计入」；验收阶段用延迟 TCP 代理 + demo 真机复现。 |
| 是否立项？ | **是**。T1 网络基线核心与端点透传 → T2 统计/徽章/文案接线 → T3 主控沙盒真机验收。 |

## 三、方案设计

### 3.1 口径（诚实边界）

- **网络基线 = 对数据库端点 `host:port` 的 TCP 连接 RTT**（`Socket.connect` 耗时，3 次取最小，带 300ms 连接超时）。**不**在用户连接上执行基准 SQL、不开新数据库连接、不读凭据——遵守本仓「不干扰宿主」红线（agent 在用户 JDBC 调用内注入 `SELECT 1` 会改变事务/日志/性能，明确不做）。反馈里「线上探测基准 SQL 时延」以 TCP 往返作为网络侧基线近似，KDoc/文案如实标注口径。
- **本地场景**：host 为 `localhost` / `127.0.0.0/8` / `::1` 判 `isLocal`，同样走 loopback TCP 探测（实测 ~0ms）——本地慢查询即 SQL 慢，不会被误标网络。
- **异常判定**（纯函数）：
  - 最新探测失败/超时 → 异常（显示「网络探测超时」）；
  - `latestRtt >= minAbnormalMs`（默认 80ms，Registry 可调）→ 异常（覆盖「代理常驻高延迟」：首采样就是 300ms 也能判）；
  - `baselineRtt > 0 && latestRtt >= baselineRtt * 3 && latestRtt >= 30ms` → 异常（覆盖相对突增）。
  - `baselineRtt` = 该端点样本环（最近 8 次）的最小值。
- **归因**：`executionTimeMs >= 阈值` 且该条目端点读数异常 → **网络疑似**（不计入慢查询 SQL 计数，单独计 `networkSuspectCount`；列表条目标「网络链路」徽章）；否则 → 普通慢查询。
- **仅 agent 通道条目**有端点（`AgentEventAdapter` 从 `event.url` 经既有 `JdbcUrlDialects.targetOf` 取 host/port，凭据解析期已剔除）；控制台/历史读回条目无端点 → 行为与改前逐字节一致（不标、不误计）。

### 3.2 数据与接口契约（T1 产出，T2 消费）

```kotlin
// log/NetworkLatencyAttribution.kt（新，纯逻辑，无平台依赖）
data class NetworkLatencyReading(
    val endpoint: String,        // "host:port"
    val latestRttMs: Long?,      // null = 最近一次探测失败/超时
    val baselineRttMs: Long?,    // 样本环最小值；null = 无成功样本
    val sampledAtMs: Long,
    val isLocal: Boolean,
)
object NetworkLatencyAttribution {
    const val REGISTRY_ENABLED_KEY = "sqlvis.log.networkLatencyAttribution"
    const val REGISTRY_MIN_ABNORMAL_MS = "sqlvis.log.networkLatencyAttribution.minAbnormalMs"
    const val DEFAULT_MIN_ABNORMAL_MS = 80L
    fun enabledProvider(): Boolean
    fun isLocalHost(host: String): Boolean
    fun endpointKey(host: String?, port: String?): String?   // 非法/空 → null
    fun isAbnormal(latestRttMs: Long?, baselineRttMs: Long?, minAbnormalMs: Long): Boolean
    fun isNetworkSuspect(entry: LogSqlEntry, thresholdMs: Long, readings: Map<String, NetworkLatencyReading>): Boolean
}
```

```kotlin
// log/NetworkLatencyService.kt（新，@Service(Service.Level.PROJECT)）
@Service(Service.Level.PROJECT)
class NetworkLatencyService(private val project: Project) : Disposable {
    companion object { fun getInstance(project: Project): NetworkLatencyService }
    fun readingFor(endpoint: String?): NetworkLatencyReading?
    fun snapshot(): Map<String, NetworkLatencyReading>
    /** 非阻塞：端点缺失/过期(>15s)/在飞则跳过；完成后回调 onUpdated（EDT 上派发） */
    fun requestProbe(endpoint: String?, onUpdated: (() -> Unit)? = null)
    internal fun recordSampleForTest(endpoint: String, rttMs: Long?, nowMs: Long)  // 测试缝
    internal var probeForTest: ((String, Int) -> Long?)? = null
}
```

- `LogSqlEntry` 新增 `val networkEndpoint: String? = null`（默认 null，存量构造零改动）；`AgentEventAdapter` 填 `host:port`。
- 探测用独立单线程守护 executor（或 `AppExecutorUtil`），连接超时 300ms、失败记 null；结果写样本环（每端点 8 个），回调经 `invokeLater` 通知面板刷新（`SqlLogManager` 已有 UI 通知路径）。

### 3.3 UI/统计契约（T2 消费）

- `SlowQueryCounter`：新增 `networkSuspectCount` 与 `report(executionTimeMs, networkSuspect: Boolean)`（旧 `report(executionTimeMs)` 保留 = 非网络疑似，存量测试零改动）；`slowCount` 只计非网络疑似。
- `SqlLogPanel.refreshList`：对每条条目调 `NetworkLatencyAttribution.isNetworkSuspect`，算 `networkSuspects` 集；`slowQueryCounter.report(it.executionTimeMs, suspect)`；对 `executionTimeMs >= 阈值` 且有端点的条目调 `requestProbe`；把 `service.snapshot()` 塞给 renderer；工具栏标签：有网络疑似时文案变为 `慢 N（网络疑似 M）`（新 bundle 键，tooltip 给 RTT/基线读数），无则与改前逐字节一致。
- `LogEntryRendering.kt` 新增 `formatNetworkSuspectFragment(entry, isSelected, readings)`：异常时产出 `[网络链路 210ms]` / `[网络探测超时]` 徽章（橙色加粗，选中态白），挂在 `SqlEntryPresentation.headerBadgeFragments` 动态徽章段（不入静态缓存）；`LogEntryListCellRenderer` 新增 `networkReadings` 字段 + `RailCellRendererBase` 透传。
- `plugin.xml` 新增两个 `<registryKey>`；中英文 bundle 同步新增键（`BundleParityGuardTest` 要求键集全等）。
- 只动 agent 通道有端点的条目；「只看慢查询」筛选保持耗时口径不变（仍显示网络疑似条目，但带徽章）。

### 3.4 任务清单

#### T1 · 车道 `lane/slow-query-net-attribution-t1`（核心与数据通路）

- 新建 `log/NetworkLatencyAttribution.kt`、`log/NetworkLatencyService.kt`；`LogSqlModels.kt` 加 `networkEndpoint`；`AgentEventAdapter.kt` 填端点；`plugin.xml` 加两个 `<registryKey>`。
- 新建 `NetworkLatencyAttributionTest.kt`（纯逻辑：本地/远端判定、端点解析、三种异常规则含边界、`isNetworkSuspect` 阈值/无端点/未异常不误判）；`NetworkLatencyServiceTest.kt`（测试缝注入 probe：样本环/基线/失败→异常/过期重探/回调只派发一次，不依赖真实网络）。
- 反向验证：把 `isAbnormal` 恒 false / `isNetworkSuspect` 恒 false 各跑一次，对应新增用例恰红。

#### T2 · 车道 `lane/slow-query-net-attribution-t2`（统计与展示接线）

- `SlowQueryDetector.kt`、`SqlLogPanel.kt`、`SqlEntryPresentation.kt`、`LogEntryRendering.kt`、`RailCellRendererBase.kt`、两份 bundle。
- 扩展 `SlowQueryDetectorTest`（网络疑似不计入 slowCount、计入 networkSuspectCount）、`SqlEntryPresentationTest`（徽章文案与读数）；若有 `Guard`/`SourceScanTest` 新类须登记 `GuardSelfTestCoverageMetaGuardTest`（本任务不新建扫描守卫类，预计不涉及）。
- 反向验证：把 `report(..., suspect)` 忽略 suspect → 新计数用例恰红。

#### T3 · 主控验收（不派子智能体）

- 合 T1/T2 到本地集成分支（**不合 master、不推远端**），构建插件，起沙盒 `runIde`（2024.3.7.1）+ demo 工程；本地起延迟 TCP 代理（如 3307→3306，双向延迟 250ms）复现：直连 → 无网络徽章、正常计数；经代理 → 慢查询徽章 + `[网络链路 xxxms]` + `慢 N（网络疑似 M）`；还原代理 → 归因消失。
- 补验收文档 `docs/验收文档/20261216-HHMM-T-SlowQueryNetAttribution-BB0009-验收文档.md`，记录读数与证据分级。

## 四、边界与不做

- 不执行任何基准 SQL / 不新建数据库连接 / 不读数据库凭据；只做无凭据 TCP 连接 RTT 探测。
- 不改 `executionTimeMs` 的数值语义（不扣减 RTT，只在统计与展示层做归因标记）；不改控制台日志通道条目行为。
- 不改 `update/update.json`；不推远端、不合 master、不打 tag（等用户明确指示）。
- 不改 `SlowQueryDetector.isSlow` 既有签名语义（新增重载/参数，存量调用零改动）。
