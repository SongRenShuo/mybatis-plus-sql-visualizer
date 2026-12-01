---
name: pitfall-ep-provider-attach-before-capture-20261125
description: 控制台 capturing 通道（consoleFilterProvider）只在控制台创建时装配；捕获服务未创建则该控制台永远没有
  EP，后建控制台的 EP 一旦置位进程级 epActive，旧控制台的桥被全局短路 → 两个应用并存时只剩后启动的那个
metadata:
  node_type: memory
  type: pitfall
  originSessionId: sess_1e0efec0-3604-43a3-a92e-43d582632f93
---

用户现象（2026-11-25）：「两个应用单独启动都能捕获，但不能并存——第一个单独时有日志，第二个启动后就只显示第二个的。」截图读数：`已挂载 pid=6300,pid=20092`（两台都挂了 agent）、`已收事件 144 条`、`控制台：已挂载 2 个，已扫描 4,031 行，产出 0 条 | EP 通道已短路 3,721 行`，底部还提示「控制台有输出但未见 MyBatis SQL 日志」。

**Why：** 三条独立事实叠成一个零捕获：
1. `SqlConsoleBridgeFilterProvider.getDefaultFilters` 在控制台创建那一刻调用，判 `sqlLogManagerIfCreated(project) == null` 就返回空数组——先启动应用、后点捕获时，这个控制台**永远没有 EP**（`SqlLogManagerLookup` 是 `getServiceIfCreated`，捕获服务没创建就是 null）。
2. 桥（`addMessageFilter`）是捕获开启后**轮询补挂**的，所以单独跑时旧控制台靠桥能捕获——「单独都正常」是假象。
3. `SqlCaptureGate.epActive` 是**进程级全局**；后建控制台的 EP 一经产出条目就置位，旧控制台的桥 handler 只看这个全局标志就 `return`（只递增 `epActiveShortCircuitCount`）。旧控制台既无 EP、桥又被短路 → 零产出。

截图里 `EP 通道已短路 3,721 行` 就是第 3 条的计数，`产出 0 条` 是第 1+3 条的结果。Oracle/Druid 未登记实现（`OracleClosedStatement`/`OracleStatementWrapper`/`Druid ConnectionProxyImpl`）是增强白名单的另一条账，与本现象无因果；Gauss/多数据源也不是必要条件。

**How to apply：** 复现顺序必须是「先启动 A（捕获关）→ 开捕获（桥补挂 A）→ 启动 B（EP 装上并置位）→ 回头调 A」；先开捕获再启两个应用则两边都有 EP、不复现。修法（已落 `ad4f5994b`）：`getDefaultFilters` 恒返回 Filter，Filter 内惰性取 manager（未取到时限频 500ms 重查、取到常驻、project 销毁清缓存），捕获开启后同一实例自动生效。回归 `EpAttachBeforeCaptureTest`（4/0，修前 4 红）+ `EpBridgeSinglePathTest` 7/0 + 跨通道 27/0。装置见 demo 仓 `gauss-multi-module-a/b` 与 [[project-gauss-multimodule-repro-fixture-20261125]]。

同类判据：面板「增强已挂载 N 个 pid」+「控制台产出 0」+「EP 短路计数增长」三件同时出现时，先怀疑 EP 装配时机，不要再从数据库/多数据源方向找。