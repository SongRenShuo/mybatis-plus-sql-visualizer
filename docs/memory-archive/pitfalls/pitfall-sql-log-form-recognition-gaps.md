---
name: pitfall-sql-log-form-recognition-gaps
description: 「SQL 日志只有 SELECT、INSERT 整类没有」的正确归因链（20261110 真机两版订正）——不是按类型过滤；iBatis 的 SqlExecutor 对查询与更新都调 ps.execute()，所以「写语句方法没织上」也不成立；真因是 agent 侧实例/线程/组装三选一 + 控制台桥被永久让位放大，三种日志形态缺口（Executing:、{stmt-N}、批处理零日志）是并列的真实缺口但非本次
metadata:
  node_type: memory
  type: project
  originSessionId: sess_b3ebe962-4ada-4226-8a82-7e96f8cc196b
---

# SQL 日志「只有 SELECT 没有 INSERT」的归因顺序（含两版订正）

20261110 用户报障：磐维 + iBatis 2.x 应用，控制台 SQL 日志面板只出 SELECT。测试服务器不可用。
**这一条现在是「归因顺序」记忆，不再是「结论就是形态缺口」**——第一版结论被用户截图推翻，务必按下面的顺序判。

## 第一层：排除「按语句类型过滤」（恒成立）

`LogSqlEntryBuffer.addEntryInternal` 入库前只有四道闸：paused / 用户过滤关键字 / 用户屏蔽规则 / 去重融合，
**没有任何按 `StatementType` 的分支**（T-AgentCudSource 20260916、T-CrossChannelDedupe 20261105 已两次独立得出）。
⇒「整类消失」只能发生在**产出侧**。

## 第二层：先看面板条目的字段，判是哪条通道产出的（本次的关键一步）

- 带**每条耗时**与 `[Panwei（磐维）]` 之类**目标库角标** ⇒ 条目来自 **agent**：`databaseName`/`dialectName`
  全仓只有 `AgentEventAdapter`（与日志文件导入）会填；控制台条目没有这两个字段。
- 纯文本、无耗时无角标 ⇒ 控制台通道。

本次截图一眼定案：6 条 SELECT 全带耗时+角标 ⇒ agent 在线、控制台桥已让位（见
[[pitfall-console-bridge-fallback-covers-only-dead-agent]]），所以 INSERT 是 **agent 侧丢的**。

## 第三层：控制台里那类语句的行首形态（只决定「控制台通道能不能救」，不决定 agent）

| 形态 | 产生者 | 现状 |
|---|---|---|
| `==>  Executing: <sql>` | MyBatis `SimpleStatementHandler`（`statementType="STATEMENT"`） | 旧解析器只认 `Preparing:`/`Parameters:` → 整条丢（**G1**，已补） |
| `{stmt-N} Statement: <sql>` | iBatis 2.x plain Statement（`createStatement()`） | `feedIbatis` 廉价前置只查 `{pstm-`/`{conn-` → 噪声丢弃（**G2**，已补） |
| 一行都没有（批处理） | iBatis 2.x `executeBatch` | `BaseLogProxy.EXECUTE_METHODS` 只有 execute/executeUpdate/executeQuery → **驱动层零日志**（**G3**，控制台侧无法补，只能提示开增强捕获） |
| `{pstm-N} Executing Statement:` + `Parameters:` + `Types:` | iBatis 2.x PreparedStatement | **本次 INSERT 就是这一档——形态完全正常，形态论直接出局** |

取证：G1 = `mybatis-3.5.19.jar` 的 `StatementLogger` 常量池 `ldc // String  Executing:`；
G2 = iBatis 2.3.4 `StatementLogProxy`：`log.debug("{stmt-" + id + "} Statement: " + …)`；
G3 = `BaseLogProxy` 的 `EXECUTE_METHODS` 无 `executeBatch`/`addBatch`。

## 第四层：agent 侧为什么会丢单条（三条，都与方言/语句类型无关）

1. **iBatis 的查询与更新走同一个方法**——2.3.4 `SqlExecutor.executeUpdate` 里是 `ps.execute(); rows = ps.getUpdateCount();`，
   `executeQuery` 也是 `ps.execute()`。⇒「INSERT 用的 `executeUpdate()` 没织上」**不成立**，
   织入面（`EXEC_NAMES`）对两者完全等价。
2. **实例级**：这条 PS 没进 `StatementRegistry`（EXEC_CTX 取不到 SQL → `getOrCountUnresolved` 返回 null → 静默跳过）。
   Oracle 包装器错位（`registerWithDelegates` 已修）是这一类的先例，但**磐维不适用**：
   `PgConnection.prepareStatement(String,int,int,int)` 字节码是 `new OracleCmptPreparedStatement(...)` / `new MySQLCmptPreparedStatement(...)`
   直接返回（直接子类，非包装器），登记对象＝执行对象；且 Oracle 那次的签名是「**plain Statement 正常、PS 全丢（SELECT 也没了）**」，
   与「只有 INSERT 丢」不符。
3. **线程级 / 组装级**：`NestGate` 深度残留会让该线程后续全被抑制；`onExecuteExit` 的 `catch (Throwable)` 会把
   「事件组不出来」完全吞掉（无计数无日志）。

## 第五层：直连 JDBC 的真机对照（20261110 实测，**未复现**）

DBX 在册 Oracle 23 Free + 极简假 IDE 探针 + 本轮 agent，同一连接跑四条语句：
`ps.executeUpdate()` / `ps.execute()`（iBatis 路径）/ `ps.executeQuery()` / plain `Statement.executeUpdate()`
——**8 条事件全到，四条写入路径一条不漏**，应用侧回读 rows=3 证明真落库。
⇒ capture 链对 INSERT 本身没有缺口；剩余差异面只有「iBatis+连接池代理层次 / 应用线程 / 磐维驱动」。
配方见 [[reference-agent-minimal-repro-harness]]。

## 本轮落地（提交 e2b0b581，本地未推）

四条静默路径可见化（状态栏 >0 才挂）：让位丢弃的可解析 SQL 行（`SqlCaptureGate.suppressedSqlLines`，
按语句计一次）、agent 组装失败（`assembleFailures`）、`NestGate` 抑制（`nestSuppressed`）、
登记盲区按 PS 类点名（心跳 `blind` + `unresolved`）；补 G1 (`Executing:`) 与 G2 (`{stmt-N}`) 两形态；
G3 改具名提示；`LogParseDiag.unrecognizedSqlLine` 计未识别 SQL 形态行。
**让位语义未改**（改会回退 T-CrossChannelDedupe 与 T-CaptureGateStability P2）。

## How to apply

- 判「某一类语句整类不见」的顺序：**先读面板条目的字段判通道 → 再读控制台行首判形态 → 最后才查 agent 侧**。
  不要从「形态缺口」直接下结论（第一版就是这么错的）。
- 别按方言修：磐维三面登记 javap 逐方法核过，`execute`/`executeUpdate`/`executeBatch` 全在织入面内。
- 采集器缺口一律**可见化**（计数 + 状态栏/心跳出口），否则下次仍是零信息。
- 另：`StatementWeaverVendorCoverageTest.磐维字节层_…` 只断言「整类 changed + 过 JVM 校验」，**不断言逐方法命中**——
  `executeUpdate` 被跳过而 `execute` 织上时用例照样绿。

相关：[[pitfall-console-bridge-fallback-covers-only-dead-agent]]、[[reference-agent-minimal-repro-harness]]、
[[project-panwei-insert-capture-20261110]]、[[pitfall-ibatis-log-format-vs-mybatis-param-parser]]、
[[pitfall-cross-channel-dedupe-key-divergence]]。