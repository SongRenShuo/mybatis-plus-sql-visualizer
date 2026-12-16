# T-SlowQueryNetAttribution（BB-0009）慢查询网络归因 · 真机验收文档

- **验收时间**：2026-12-16 18:33–19:20（Asia/Shanghai）
- **验收基线**：本地集成分支 `integration/slow-query-net-attribution`，提交 `d9bb36614`（含 T1 `0b896c79d`、T2 `aab8d18e1`、守卫修复 `4e47cdaa1`、真机修复 `d9bb36614`）；**未合 master、未推远端**
- **来源**：站内 Bug 悬赏 **BB-0009**「慢 SQL 统计受外部网络链路影响，存在统计误差」（2026-12-16 17:28:44 Asia/Shanghai 提交，插件 v2026.12.16 / IDE 2026.3）；立项与核实见 [开发计划](../开发计划/20261216-1748-T-SlowQueryNetAttribution-Bug悬赏BB0009慢SQL统计受网络链路影响核实与网络基线归因-开发计划.md)
- **验收人**：Alma（沙盒真机 GUI + 日志 + 截图读数）

## 一、结论先行

| 项 | 结论 | 证据级别 |
|---|---|---|
| 核实复现（网络延迟导致慢查询误统计） | **PASS** — 400ms 延迟 SOCKS5 代理链路下，简单查询耗时 817–1692ms，超过阈值 500ms 被判慢查询 | 真机 GUI 实测 |
| 网络归因统计 | **PASS** — 工具栏显示 `慢 0（网络疑似 5）`；网络疑似条目不计入 SQL 慢查询计数 | 真机 GUI 实测 |
| 列表网络徽章 | **PASS** — 条目头部出 `[网络探测超时]` 徽章（端点 10.255.255.1:3306 从 IDE 直连被拒 → 探测失败 → 异常） | 真机 GUI 实测 |
| 首轮验收发现的徽章重绘缺陷 | **已修复并复验** — 探测完成回调只重刷一拍且模型无差分，徽章需滚动才出现；`d9bb36614` 在读数快照变化时显式 `list.repaint()`，重启复验徽章即时出现 | 真机 GUI 实测（修复前/后对比） |
| BannedApi 守卫 `catch (…: Throwable)` 规则 | **已修复** — `NetworkLatencyService` 三处捕获块补 `FatalErrors.isFatal(t)` 透传（`4e47cdaa1`）；`BannedApiScanRuleTest` 定向复跑通过 | 本机 JVM 测试 |
| 定向单测（T1 + T2） | **40 + 129 例全绿**（见 §四） | 本机 JVM 测试 |
| 全量 `testFast` | **通过** — 修复后复跑 537 suites / 6023 tests / 8 skipped / 0 failures / 0 errors（6m54s）；首次唯一失败 BannedApi 已修复 | 本机 JVM 测试 |

**总判定**：BB-0009 反馈的「网络链路延迟被统计成慢 SQL」问题**真机复现成立**；网络基线归因链路在真机走通（探测失败→异常→计数分流→徽章）；验收中发现的 1 个 UI 重绘缺陷已修复并在沙盒复验通过。

## 二、环境前置读数

| 前置项 | 读数 |
|---|---|
| 沙盒容器 | `build/MPSV-NETBASELINE`（`.local/netbaseline-ui243.init.gradle`，`autoReload=false`、`-PgifRobotServer=true`、IU-2024.3.7.1） |
| 并行任务登记 | `parallel_tasks.py register --name T-NetBaseline-GUI` |
| 在役包核验 | `plugins/mybatis-plus-sql-visualizer/lib/mybatis-plus-sql-visualizer-2026.12.16.jar`（19:00 构建）；javap 确认含 `NetworkLatencyAttribution` / `NetworkLatencyService` / `formatNetworkSuspectFragment` |
| 项目 JDK | 沙盒 `config/options/jdk.table.xml` 登记本机 `D:/HuanJing/Java/jdk1.8.0_181` 为 `temurin-1.8`（首启报 SDK 缺失，补表后 demo 可运行） |
| demo 工程 | `mybatis-plus-sql-visualizer-demo/mybatis-plus-demo`（MySQL 127.0.0.1:3306 `mp_demo`，运行配置临时加 SOCKS 参数与数据源覆盖，验收后已还原） |
| 延迟链路 | 本地 SOCKS5 代理 `127.0.0.1:1081 → 127.0.0.1:3306`，每方向数据延迟 400ms（约 800ms/往返；低于 Hikari `isValid(1)` 1s 校验超时，避免连接被池判死） |
| 数据源覆盖 | `-DsocksProxyHost=127.0.0.1 -DsocksProxyPort=1081` + `--spring.datasource.url=jdbc:mysql://10.255.255.1:3306/mp_demo?...`（JDBC 经 SOCKS 到本地 MySQL；IDE 侧探测直连 10.255.255.1 被拒 → 模拟「代理独占链路、直连不可达」） |
| 慢查询阈值 | 沙盒 `mp-sql-visualizer.xml`：`slowQueryThresholdMs=500`、`logAutoCaptureOnStart=true`、`enhancedCaptureEnabled=true`、`logAutoOpenOnCapture=true` |
| agent 注入 | idea.log：`premain 注入完成（config=MybatisPlusDemoApplication）`、`premain 会话建立：pid=…`、`CONFIG 已生效（disabled=false）` |

## 三、真机 GUI 逐帧读数

### 3.1 复现：网络延迟把简单 SQL 推成慢查询

- 启动 demo（经 SOCKS 延迟代理）；调用 `GET http://localhost:8081/order/list?minAmount=0&maxAmount=100000` → **HTTP 200，time=2.36s**（第二轮 3.33s）。
- 打开 SQL Visualizer → SQL 日志页，真机读数：
  - `#1 CREATE TABLE IF NOT EXISTS mpsv_tmp_ddl_demo (id INT)` — **1692ms**
  - `#2 SELECT id,order_no,user_id,amount,status,create_time FROM t_order WHERE ...`（`OrderController.java:38`）— **829ms**
  - `#3 SELECT id,username,password,... FROM user WHERE id = 1 AND deleted = 0` — **817ms ×33**
  - `#4 DROP TABLE IF EXISTS mpsv_tmp_ddl_demo` — **1660ms**
  - `#5 SELECT ... FROM user ...` — **819ms ×33**
- 这些 SQL 均为本地 MySQL 简单查询（直连耗时毫秒级），在 400ms/方向代理下耗时全部超过 500ms 阈值——**反馈描述的现象真机复现**。

### 3.2 归因：网络疑似不计入 SQL 慢查询计数

- 工具栏读数：**`慢 0（网络疑似 5）`**（首次打开面板时 4 条，随后调度任务新增第 5 条）。
- 每条超阈值条目头部出橙色徽章 **`[网络探测超时]`**（端点 `10.255.255.1:3306` 在 IDE 侧无代理直连被拒 → `Socket.connect` 抛异常 → `latestRttMs=null` → 判定异常 → 网络疑似）。
- 5 条条目全部归入网络疑似，SQL 慢查询计数为 0；证明「网络链路延迟」与「SQL 本身慢」已分流。

### 3.3 验收中发现并修复的缺陷（徽章重绘）

- **首轮现象**（修复前）：打开面板时工具栏已显示 `慢 0（网络疑似 4）`，但列表头部没有 `[网络探测超时]` 徽章；手动滚动列表（触发单元格重绘）后徽章才出现。
- **根因**：`SqlLogPanel.refreshListBeat` 更新 `entryCellRenderer.networkReadings` 与计数后，`applyIncremental` 走 `VisibleDiff.Same`（模型无差分），不触发 `JList` 重绘；探测完成回调虽再次调用 `refreshList()`，列表像素仍是旧缓存。
- **修复**（`d9bb36614`）：记录 `previousNetworkReadings`，快照变化时显式 `list.repaint()`。
- **复验**：重启沙盒（新包 19:16 构建）→ 运行 demo → 调用接口 → 打开面板**不滚动**直接截图：工具栏 `慢 0（网络疑似 5）`，5 条条目头部均即时显示 `[网络探测超时]`（`#1 1692ms [MySQL] (0 rows) ×1 [网络探测超时]`、`#2 829ms [MySQL] [网络探测超时] [OrderController.java:38]`、`#3 817ms [MySQL] ×33 [网络探测超时]`…）。

### 3.4 验收中修复的守卫失败

- 首次全量 `testFast`：`6023 tests completed, 1 failed, 8 skipped`，唯一失败 `BannedApiScanRuleTest > catch_Throwable块必须判fatal或登记豁免`。
- 根因：T1 `NetworkLatencyService.kt` 三处 `catch (t: Throwable)` 未判 fatal。
- 修复（`4e47cdaa1`）：三处补 `if (FatalErrors.isFatal(t)) throw t`；定向复跑 `BannedApiScanRuleTest` + `NetworkLatencyAttributionTest` + `NetworkLatencyServiceTest` → BUILD SUCCESSFUL（39s）。

## 四、测试读数

| 套件 | 读数 |
|---|---|
| `NetworkLatencyAttributionTest` | 23 / 0 失败 / 0 skip（T1 子智能体） |
| `NetworkLatencyServiceTest` | 17 / 0 失败 / 0 skip（T1 子智能体） |
| T2 定向合计 | 129 / 0 失败 / 0 skip（SlowQueryDetector 11、NetworkSuspectBadge 9、SqlEntryPresentation 12、NplusOneBadgeFragment 4、SqlLogPanelSortAndSlowQuery 13、SqlLogPanelLayout 25、NetworkLatencyAttribution 23、NetworkLatencyService 17、BundleParityGuard 5、RegistryIsBacktickGuard 2、GuardSelfTestCoverageMetaGuard 8） |
| 反向验证 ①（T1） | `isAbnormal` 恒 false → 11 红；`isNetworkSuspect` 恒 false → 5 红；还原复绿 |
| 反向验证 ②（T2） | `report(ms, suspect)` 忽略 suspect → 3 红；`formatNetworkSuspectFragment` 恒 null → 5 红；还原复绿 |
| 修复后定向 | `BannedApiScanRuleTest` + T1 两类 → BUILD SUCCESSFUL（39s）；`SqlLogPanelSortAndSlowQueryTest` + `NetworkSuspectBadgeTest` → BUILD SUCCESSFUL（3m48s，含缓存重建） |
| 全量 `testFast`（首次） | 6023 tests, 1 failed（BannedApi，已修复），8 skipped，7m59s |
| 全量 `testFast`（修复后复跑） | **537 suites / 6023 tests / 8 skipped / 0 failures / 0 errors**，BUILD SUCCESSFUL（6m54s，`build/test-results/testFast/*.xml` 汇总） |

## 五、全量复跑回填

`./gradlew testFast`（修复后复跑）→ BUILD SUCCESSFUL in 6m 54s；结果 XML 汇总：**537 suites / 6023 tests / 8 skipped / 0 failures / 0 errors**（日志零 FAILED）。首次复跑的 `BannedApiScanRuleTest` 唯一失败已由 `4e47cdaa1` 修复并清零。

## 六、未验项与边界（如实登记）

1. **正常网络（探测成功、非异常）的真机控制组未重演**：`isAbnormal=false` / `isNetworkSuspect=false` 分支由单测覆盖（`NetworkLatencyAttributionTest` 23 例、`NetworkSuspectBadgeTest` 9 例）；沙盒环境未另搭低延迟远端库做真机对照。**未声称真机验证正常路径**。
2. **「基准 SQL 时延」未实现**：按计划 §3.1 只做无凭据 TCP 连接 RTT 探测，不在用户连接上执行基准 SQL/不新建数据库连接/不读凭据；反馈中「线上探测基准 SQL 时延」以 TCP 往返近似，KDoc 与文案已如实标注口径。
3. **徽章文案「网络探测超时」**：本次真机场景实际是直连被拒（ConnectException），归因判据统一按「探测失败/超时」展示该文案；未细分拒绝/超时。
4. **沙盒为 IU-2024.3.7.1（243）**：263 平台行为未真机重演。
5. **未合 master、未推远端、未打 tag**：所有提交停留在本地 `integration/slow-query-net-attribution` 与两条 lane 分支。
