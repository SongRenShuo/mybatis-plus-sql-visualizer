# T-AgentOverflowAggregateFacts — 溢出账本聚合事件保留来源 / 调用栈 / 线程 / URL / 参数（开发计划）

> 用途：agent 侧 `EventBus` 队列满时，被逐出的事件进入溢出账本按模板聚合，出账时只带
> `{sql, ts, c}`——`sf/sl/cands/sd/mk/th/url/p` 全丢。IDE 侧这批聚合行因此没有来源（跳转/屏蔽禁用）、
> 没有 `[调用栈 N]`、没有线程名、没有 `[MySQL]` 角标、SQL 参数停留在 `?`。
>
> - 立项：2026-12-24 09:58（UTC+8，用户「agent 队列溢出后的聚合事件不带 mk/sd 立项」）
> - 状态：**已验收**——原版仓已双推（`84dc2573b`/`a2852e335`）；移植仓 jar 已同步（`46642ab`）、宿主已重批（blake3 `bc32caa8…`）、真机验收通过（溢出聚合事件 c=4 带 mk/sf/sl/th/url/p/sd），见 §八
> - 改动仓：本仓（IntelliJ 版）`sub-projects/sql-visualizer-agent/`；联动 OpenIDEA 移植仓
>   `openidea-mybatis-plus-sql-visualizer` 的 agent jar 同步与审批哈希

## 一、现象与根因

**现场**（2026-12-24 OpenIDEA 移植仓 2026.12.24 发版前真机）：插件断连 / 停-开捕获期间，
目标应用继续执行 SQL，`EventBus.QUEUE`（有界 2048）打满 → 溢出账本聚合 → 重连后补发的聚合行：
`×N 同结构 N 条` 有计数，但**无 `[调用栈 N]`、无 `focus_key`（右键「跳转到 Java」禁用）、
无线程名、无 `[MySQL]` 角标、SQL 里的 `?` 未还原**。

**根因**（`sub-projects/sql-visualizer-agent/src/main/java/cn/song/mybatisplus/sqlvis/agent/transport/EventBus.java`）：

| 位置 | 行为 | 后果 |
| --- | --- | --- |
| `recordEvicted(SqlEvent evicted)`（约 203 行） | `OVERFLOW.compute(template, …)` 只累加 `AtomicLong` 计数，被逐事件其余字段全丢 | 账本只有「模板 → 次数」 |
| `drainOverflow(OverflowSink)`（约 248 行） | `new SqlEvent()` 只填 `sql = key`、`timestamp = now`、`aggregatedCount = n` | 聚合事件 `sf/sl/cands/sd/mk/ff/rt/th/url/p/u/err` 全空 |
| `tryAggregateOnFull(SqlEvent)`（约 153 行） | 保留**最新**事件、计数累加 | 该路径字段保留，**无问题** |

**影响面**：IntelliJ 原版与 OpenIDEA 移植版共用同一协议，两侧读到的都是同一份缺字段事件；
移植仓 `event_facts`（`src/capture/bridge.rs`）按 `sd/mk/sf/sl/th/rt/url/p` 落行，全空即上述症状。

## 二、方案（推荐 A，实施按此）

**账本值从「计数」改为「计数 + 代表事件」**：

```java
// EventBus 内（示意）：值不可变持有者
static final class LedgerEntry {
    final long count;
    final SqlEvent representative; // 首次入账的那个被逐事件（已离开队列，不再被改写）
}
// OVERFLOW: ConcurrentHashMap<String, LedgerEntry>
```

1. `recordEvicted`：同模板已有键 → `count + n`、保留原 representative；新键（未满 512）→
   `new LedgerEntry(n, evicted)`（只存引用，不拷贝、不分配新 SqlEvent——宿主采集线程红线不变，
   `compute` 内仍只做分段锁内的常量工作）。
2. `drainOverflow`：按键 `compute` 摘除整条 `LedgerEntry`（计数与代表事件一起取出）；出账事件以
   representative 为底，覆盖 `sql = template`、`aggregatedCount = count`、`timestamp = 出账时刻`
   （时间口径不变，仍不记首入时刻）；其余字段（`sf/sl/cands/sd/mk/ff/rt/th/url/p/u/err/dn`）沿用 representative。
3. `restoreCount`（写帧 IOException 回账）：并入 `LedgerEntry`（有 representative 时保留原值）。
4. **内存上界**：≤ 512 键 × 单事件。典型事件 1.9 KB（demo `sd` 16–24 帧 + 参数）；极端大参数
   事件（如万行 `IN` 列表）按单事件大小封顶。若实施时担心上界，可在入账时丢弃 `params` 超 8 KB
   的引用并照常计数（另记诊断），但**默认整对象引用**——实现最简、语义最准。
5. **协议零改动**：不新增 JSON 键、不改 `c` 语义、聚合键仍是 `sql` 模板。

**备选 B（否决）**：只保留 `mk/sd/th` 三个字段的轻量快照——`url`/`params` 仍丢，DB 角标与参数还原
照样缺，字段面不齐，不采用。

## 三、测试（agent 侧，`EventBusOverflowLedgerTest` 扩用例）

| 用例 | 判据 |
| --- | --- |
| 溢出聚合事件带代表事件字段 | 填满队列 → 逐出同模板 → `drainOverflow` 出的聚合事件 `methodKey/sourceFile/sourceLine/sourceCandidates/stackDigest/threadName/url/params/requestTag` 与代表事件逐字段相同，`aggregatedCount` 为累计值 |
| 同模板多次入账保留首个代表 | 两次逐出同模板（不同字段）→ 计数相加、代表事件为第一次那个 |
| 回账保留代表事件 | sink 抛 IOException → `restoreCount` → 下次 drain 仍带 representative |
| 账本满 / 真丢失语义不变 | 现有 `OVERFLOW_MAP_CAPACITY`、`droppedCount()` 用例全绿 |
| 并发（宿主线程入账 vs 发送线程出账） | 现有并发用例全绿，无丢失更新 |

## 四、联动（OpenIDEA 移植仓 `openidea-mybatis-plus-sql-visualizer`）

1. 本仓重新打包 `mps-sql-agent.jar` → 移植仓 `scripts/sync-agent-jar.sh` 同步并更新
   `agent/AGENT_VERSION`（版本 + sha256 钉值）。
2. `scripts/check-agent-approval.sh`（agent approval 门禁）按新 jar 重新登记哈希；CI static 作业同跑。
3. 移植仓 IDE 侧**无需改代码**（`event_facts` 已按 `sd/mk/sf/sl/th/rt/url/p` 读取）。
4. 发版说明补一条：溢出聚合行保留来源 / 调用栈 / 线程 / 数据库角标 / 参数。

## 五、验收

- agent：`./gradlew :sub-projects:sql-visualizer-agent:test`（或该子项目既有测试命令）全绿，含 §三 新用例。
- 移植仓真机 CDP：停捕获 → 应用跑若干秒（队列溢出）→ 重开捕获 → 聚合行有 `[调用栈 N]`、
  `focus_key` 可跳转、线程名显示、`[MySQL]` 角标、参数已还原。
- 未实施前，移植仓已知边界记在 `docs/开发计划/20261224-0120-T-跳转Java简名兜底与去悬停弹层-开发计划.md` §四遗留。

## 六、不做

- 不改聚合键（仍按 `sql` 模板聚合）、不改 `c` 计数协议、不新增协议键。
- 不恢复被逐事件的精确执行时间戳（仍取出账时刻，口径不变）。
- 不处理 `tryAggregateOnFull` 路径（字段已保留）。


## 七、对原版插件的影响（用户 2026-12-24 10:00 问「对原版插件有影响吗，是否需要配合调整」）

- **协议不变**：不改 JSON 键、不改 `c` 语义、聚合键仍是 `sql` 模板 → 原版插件不需要任何协议侧配合。
- **原版插件本来就受同一缺陷影响**：`log/agent/AgentEvent.kt`（84–106 行）从事件读 `cands` / `sf` / `sl` /
  `mk` / `sd` / `th` / `url` / `c`，聚合事件缺这些键 → 原版日志列表同样拿不到来源（`EntryJumpResolver`
  无 `sourceFile`/候选可跳）、`LogSqlEntry.stackDigest` 空（预览面板无调用栈）、`threadName` 空、
  目标库角标与参数缺失。所以本修复**同时惠及原版**：改的是共享 agent（本仓），原版 IDE 侧代码
  **无需调整**，字段到位后现有读取链自动生效。
- **原版侧要动的只有 agent 自身**（本计划 §二/§三：`EventBus.java` + `EventBusOverflowLedgerTest`）；
  另核对原版聚合合并路径 `LogSqlModels.mergeEntry`（约 610 行）——`stackDigest` 等字段取 incoming 非空值、
  `c` 计数照旧，无需改。
- 移植仓（OpenIDEA）按 §四 同步 jar / 重钉 `AGENT_VERSION` / 重登记 approval hash 即可。


## 八、实施记录（2026-12-24 10:26–10:40）

- 改动：`EventBus.java` 账本值 `AtomicLong` → 不可变 `LedgerEntry{count, representative}`；`recordEvicted` 合并次数保留原代表/新键存引用；`drainOverflow` 的 `aggregateEvent` 以代表事件为底原地覆盖 `sql/ts/c`，其余字段沿用；`removeEntry`/`restoreCount`/`clearOverflowLedger`/`overflowEventTotal` 适配；`Jsons/SqlEvent/SenderLoop/WsSenderLoop` 与协议零改动。
- 测试：`EventBusOverflowLedgerTest` 新增 3 例（聚合事件逐字段沿用代表事件、同模板合并保留首次代表、IOException 回账仍带代表）。读数：`EventBus*` 13 个用例 0 失败；子项目全量 346 个用例 0 失败 / 1 跳过（`AttachPoolWarmGateTest` 需真实达梦库，既有跳过）。
- 反向验证（主控独立复核）：把 `aggregateEvent` 临时改回 `new SqlEvent()` → 新增 3 例恰好失败；恢复后全绿。
- 联动（2026-12-24 10:44）：本仓 `jar` 产物已同步到 OpenIDEA 移植仓——`agent/mps-sql-agent.jar` 412551 字节、`AGENT_VERSION` 2026.12.5→2026.12.24、sha256 76d57c16…→ebf89d95…；移植仓 `openidea-plugin build && check .` 通过，本地提交 `46642ab`（未推送）。
- 宿主重批（2026-12-24 10:48）：按用户指示自行批准——blake3 计算新 jar `bc32caa8…66365`（先用旧 jar 复现 `7947ccb7…` 验证算法），更新 `grants.json` 链接条目 `binaries["java.agent"].hash`；`check-agent-approval.sh --quiet` → ok。
- 真机验收（2026-12-24 10:52）：新 jar 注入成功（agent pid 31580）；停捕获 + 直连 agent 不读帧 + 96 线程打 9000 次 `/user/1` → 读到 3 条 `c=4` 聚合事件，逐条带 `mk/sf/sl/th/url/p/sd`；面板聚合行 `focus_key/db/thread/stack_digest/参数还原` 齐全。记录见移植仓 `docs/验收文档/20261224-1052-T-AgentOverflowAggregateFacts-溢出聚合事件真机验收记录.md`。
