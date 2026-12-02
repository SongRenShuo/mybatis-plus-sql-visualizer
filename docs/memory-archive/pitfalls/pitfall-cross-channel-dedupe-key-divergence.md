---
name: pitfall-cross-channel-dedupe-key-divergence
description: 同一次执行被控制台与 agent 两通道各捕一条却未折叠——两套 SQL 参数还原器口径不同源导致 dedupeKey 分叉
metadata:
  node_type: memory
  type: project
  originSessionId: sess_60421ef6-c5f0-4409-8381-b319787a1664
---

面板去重键 `dedupeKey = sqlFingerprint(normalizeSqlWhitespace(restoredSql))`（`LogSqlModels.kt`）。控制台通道用 `LogSqlRestorer`、agent 通道用 `AgentEventAdapter.restore`，两套规则不同源：

| 形态 | 控制台 | agent |
|---|---|---|
| 日期族 | `DATE '…'` / `TIMESTAMP '…'` | `'…'` |
| 布尔 | `PLAIN_TYPES` 含 Boolean → `true` | 不在数值表 → `'true'` |
| 全限定类型名 | `java.lang.Long` 在 `PLAIN_TYPES` | `NUMERIC_TYPE_REGEX.matches()` 认不出 |
| 默认 toString（二进制族） | 日志原文 `[B@…` / `Blob@…` | 降级 `<byte[]>` / `<Blob>` |
| 占位符计数 | 跳过 `--` / `/* */` 注释 | 不跳注释 |
| 参数个数 | 宽容多退少补 | 严格不等就整句不还原 |

任一命中即键分叉，同一次执行各占一行。INSERT 参数多最容易踩；SELECT 参数少常恰好一致，所以用户看到的是「部分 INSERT」缺耗时/位置。

用户可见形态：一行完整（agent：耗时 / 行数 / 源码位置 / 库角标），一行全空（控制台：`—`、无位置、无角标）。控制台条目这三项空值是固有属性——MyBatis 对 DML 只打 `<== Updates: N` 不打耗时行，位置只来自拦截器源码标记，库角标只有 agent 从连接 URL 解析。

判据：同键必然折叠（`mergeDuplicateEntry` 补空不覆盖、位置按真实文件优先升级），所以「两条并存」⟺「两个 dedupeKey 不同」。反过来，若两键相同却仍两条，才要怀疑去重窗口过期（60s）或 `canDedupe` 的 ShardingSphere 例外。

已知历史：`AgentLogTimeParityTest` 类注释实测四类失配（布尔参数 / 注释内 `?` / 参数个数不等 / 多行 SQL）；`AgentEventAdapterTest.dedupeKey与桥通道一致` 是手写 restoredSql 自证，不是跨通道守卫。T-AgentLogTime 只把**日志时间配对**换成 `logTimeKey`（占位符版 rawSql 指纹），面板去重仍用 `dedupeKey`。

**最隐蔽的一类：值文本天然不可比**（20261105 补）。二进制参数（`byte[]` / `Blob` / `Clob`）控制台打对象地址、agent 打降级占位，两侧签名**永远**对不上——既不会折叠，**也不会触发 `跨通道同源未折叠` 哨兵**（哨兵只在 crossKey 相同时才报）。于是这类形态静默存在，真机上只能靠截图反推。修法＝签名函数把二进制族归一为同一占位 `<binary>`（只影响匹配、不影响展示），三条判据：类型标注命中二进制族 / 值是对象默认 toString（`[B@hex`）/ 值是 agent 降级形态（`<byte[]>`）——三条都要形态证据，普通字符串（如 `deadbeef`）不误判。

**Why:** 两通道各写一份还原器，跨通道键一致性从来只有自证用例；新还原规则只加在一侧就会静默制造重复行，且两条各自「看起来正常」，只有对照才看得出。另：**「有哨兵」不等于「能看见」**——哨兵的判据与缺陷的判据共用同一把钥匙（crossKey），钥匙对不上时哨兵和折叠一起失效。

**How to apply:** 遇到「同一 SQL 出现两条、其中一条缺耗时/位置」先比两侧 restoredSql 而非猜通道；修法见 [[project-cross-channel-dedupe-20261105]]（`crossChannelIndex` 用 `logTimeKey` + 参数签名做跨通道等价键兜底融合，不改同键去重语义）。**签名对不上的形态要回到源头修**（补捕获面 / 放宽解析器 / 归一值文本），不要给去重加二级模糊匹配——那会引入误折。相关 [[project-agent-enhanced-capture-consent]]、[[pitfall-agent-console-quiet-by-default]]。
