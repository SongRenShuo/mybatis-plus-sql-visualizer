# Chain 未识别方法可见性补齐（T-UnknownMethodsWrite，D278）

- **日期**：2026-11-29 02:30
- **编号声明**：主控逐号 grep 实测（`for n in D278..D283; grep -rl "D$n" docs/`）——D278~D283 **全 docs 零命中**；V255 之后 V256 零命中。本册新占 **D278**；同一立项批另有 D279 / D280（见文末「同批立项」）。下一全新 **D281 / V256 / O-171**。
- **来源**：D264 集成分支遗留缺口。原始登记见 `20261127-2050-T-WrapperToolCrossMethod-Wrapper经工具类处理条件丢失-开发计划.md`「附录 A、主控交接：修5 的四条残留缺口」的**缺口 B / C / D / E**。本册覆盖其中 **C、B、D、E 四条**（同批 D279 承担第四项独立性较强的部分，见文末）。
- **前置**：D264 已并入 master（`43a2899f3`，2026-11-29）。修 5 的 `unknownMethods` 只在 SELECT 链上生效，这是本册的起点。
- **为什么合在一册**：缺口 B / D / E **全部改同一个文件** `converter/QueryWrapperParser.kt`（1058 行），缺口 C 改 `model/UpdateDeleteStatement.kt` + 四个 converter + `SqlPreviewService.buildWarning`。B/D/E 拆给三个代理必然在同一文件上打架，所以由同一实施者串行做；只有 C 的文件面独立，可并行。

---

## 一、现状与缺口（全部经主控逐行核实，非推断）

### 缺口 C：UPDATE / DELETE 链完全没覆盖 `unknownMethods`（危险性最高）

主控核实（`grep -c unknownMethods`）：

| 文件 | 命中数 |
|---|---|
| `converter/LambdaUpdateConverter.kt` | **0** |
| `converter/UpdateJoinConverter.kt` | **0** |
| `converter/LambdaDeleteConverter.kt` | **0** |
| `converter/DeleteJoinConverter.kt` | **0** |

而 `SqlPreviewService.kt:1866-1868` 的守卫写死：

```kotlin
// 只对 SELECT 生效：unknownMethods 目前只由 QueryWrapperParser 填充（其产物恒为 SelectStatement）。
val unknownMethodWarning = (statement as? SelectStatement)
    ?.unknownMethods
```

**后果**：`new LambdaUpdateWrapper<X>().set(...).eq(...).someCustomFilter(...)` 少一条 WHERE 条件，仍然**完全静默**。少条件 UPDATE 命中的行数往往比查询更多，危险性不亚于甚至高于 SELECT——这正是 D264 修复初衷（「宁可不识别，不可出错误 SQL」）没有覆盖到的一半。

### 缺口 B：子查询链的 `unknownMethods` 与主实例不相通

`QueryWrapperParser.kt:514`（master 行号）：

```kotlin
val subStatement = QueryWrapperParser(subTable, dialect = dialect).parse(nested.chain)
```

`new` 了**独立解析器实例**，`unknownMethodNames` 与主实例互不相通，返回值只有 `subStatement`。于是：

```java
wrapper.eq(X::getId, 1001L).in(X::getUserId, Sub.class, w -> w.eq(...).byKeyword(...))
```

子查询里未建模的 `byKeyword` **既不报也不留痕**。

**对照**：`and` / `or` 走 `parseInternal(nested.chain)`，是**同一实例**的递归，会累积 → 全仓只有子查询这一处丢失。

### 缺口 D：白名单按方法名全局共享 → 假阴性

| 来源 | 内容 |
|---|---|
| `MpjQueryConverter.kt` `JOIN_METHODS` | `setOf("leftJoin", "innerJoin", "rightJoin")` —— **只有 3 个** |
| `QueryWrapperParser.SILENT_METHOD_NAMES` | 含 `fullJoin` / `join` / `union` / `unionAll` / `fill` / `from` / `around` / `lambdaJoin` |

→ `MPJQueryWrapper.fullJoin(...)` / `.union(...)`：转换器没实现 → 落 else → **命中白名单 → 不报警**，而 JOIN / UNION **真的从 SQL 里消失了**。

**根因**：白名单按方法名**全局**判定，无法区分「该方法由另一个 wrapper 家族的转换器处理」与「本家族根本没处理」。

### 缺口 E：按「是否识别」而非「是否解析成功」判定

`when` 里**已识别**的方法解析失败时仍无留痕。最典型 `QueryWrapperParser.kt:259`：

```kotlin
"last" -> limit = parseLimit(call)
```

`parseLimit` 对非 LIMIT 文本返回 null（`:696` / `:714` 只认 `limit N` 形态），于是 `last("AND flag = 1")` 在 SELECT 链上被直接丢弃，`limit` 保持 null，**既不改 SQL 也不进 `unknownMethods`**。

同类分支还有 `selectMax/selectSum/.../selectFunc` / `groupBy` / `having` / `orderByAsc` / `orderByDesc` / `orderByStr` —— 都是「识别了就赋值，赋值函数返回 null 就无声丢弃」。

**⚠ 动它要破既有契约**：`EdgeCaseTest.kt:40` `last非法片段_安全忽略` 正是按「忽略」写的：

```kotlin
WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("order by name")))),
WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("limit abc")))),
...
assertTrue("非法 limit 不输出", !sql.contains("LIMIT"))
```

该用例断言的是「不影响其他条件、不产出 LIMIT」，**没有断言「不进 unknownMethods」**——所以只要不改变 SQL 产物，加留痕不会让它变红。实施时**必须先跑这条确认它仍绿**，若变红说明改到了渲染行为。

---

## 二、修法（按缺口逐条，含取舍理由）

### 修 C：`unknownMethods` 上提到 `SqlStatement` 基类

**方案**（推荐）：把 `unknownMethods` 从句 `SelectStatement` 提到 `sealed class SqlStatement` 的抽象属性，`UpdateStatement` / `DeleteStatement` 加同名字段（默认 `emptyList()`）。

```kotlin
sealed class SqlStatement {
    abstract val table: TableInfo
    abstract val conditions: List<Condition>
    /** 解析期未识别的链方法名（D264 修5 / D278 缺口 C：SELECT + UPDATE + DELETE 全族）。 */
    abstract val unknownMethods: List<String>
}
```

**不要**新增共享子类（`WriteStatement` 之类）——`UpdateStatement` 与 `DeleteStatement` 的字段差异很大（`sets`/`deleteTargets`/`limit`），硬抽基类会让 `SqlGenerator` 的分派从 `when` 变成继承链，破坏面更大。**只上提一个字段**是最小改法。

四个 converter 的改法：各自从 `chain.calls` 收集未知方法名。注意它们大多**不直接调 `QueryWrapperParser.parse`**，而是把链转成 `base` 再解析——实施时先读清每个 converter 的数据流，**按它自己已有的未知方法暴露点接**（若已有类似 `unparsedSets` 的机制，照抄形态）。

`SqlPreviewService.buildWarning`：把 `(statement as? SelectStatement)?.unknownMethods` 改成 `statement.unknownMethods`（基类直取）。**注意 SELECT 的既有警告文案与条数不变**，只扩面。

**撞车面清点（必做交付物）**：`WrapperChain(` 全仓 **195 处**构造点、`SelectStatement(` 若干、`UpdateStatement(` / `DeleteStatement(` 若干。逐类清点并给出「需改 / 天然正确 / 不动」结论，写进实施记录。

### 修 B：子查询解析器共享 `unknownMethodNames`

两个可选做法，**推荐第 2 种**：

1. `parse()` 返回 `Pair<Statement, List<String>>` —— 改动所有调用点，破坏面大
2. **构造器传入可变收集器**：`QueryWrapperParser(table, dialect, unknownSink: MutableSet<String>? = null)`，子查询传父实例的 sink；`unknownMethodNames` 改成「若 sink 非空则用 sink，否则自有」

第 2 种的代价：`parse()` 里 `unknownMethodNames.clear()`（`:118`）要改成「只清自有的，不清 sink」——否则子查询解析会把父实例已收集的名字清掉。**这是本条最容易写错的地方**，实施时先写用例钉住「父先收 A、子查询收 B → 最终 `[A, B]`」。

### 修 D：白名单按 `WrapperType` 家族分区

把 `SILENT_METHOD_NAMES` 从单个 `Set<String>` 改成分区结构：

```kotlin
private val SILENT_BY_FAMILY: Map<WrapperType, Set<String>> = ...
// 或按「家族无关」+「仅 MPJ 家族」两段：
private val SILENT_METHOD_NAMES_COMMON: Set<String>   // eq/lambda/selectAll 这类全族通用
private val SILENT_METHOD_NAMES_MPJ_ONLY: Set<String> // fullJoin/union/fill/from/around/lambdaJoin
```

判定：`if (name in COMMON || (chain.wrapperType isMpjFamily && name in MPJ_ONLY)) 静默 else 记入 unknownMethods`。

**必须同时改 `MpjQueryConverter.JOIN_METHODS`**：`fullJoin` 目前既不在 `JOIN_METHODS`（只有 3 个）也不在转换器实现里，所以它落到 else 后被白名单吞掉。要么把它加进 `JOIN_METHODS` 并实现渲染，要么从白名单移除让它报出来。**推定后者**——本册目标是「不假阴性」，不是「补全 MPJ 全方法」。

### 修 E：区分「识别但解析失败」与「未识别」

在 `when` 的赋值分支后加「结果为空则留痕」：

```kotlin
"last" -> limit = parseLimit(call) ?: run { noteUnknown(call); null }
```

**注意**：不能把所有 `null` 都当失败——某些方法返回 null 是正确的空语义（如 `select()` 无实参）。实施时**逐个分支判断**，并在实施记录里给出「本分支 null 的含义」表。首批只改能确认是「解析失败」的分支（`last` 的非 limit 文本、`having` 解析失败、`orderByStr` 解析失败），**不要一次性全改**。

---

## 三、待验证前提（实施者先证伪再动手）

| # | 前提 | 证伪方式 | 若不成立的后果 |
|---|---|---|---|
| V1 | `SqlStatement` 上提字段不会破坏 `SqlGenerator` 的分派 | 读 `sql/SqlGenerator.kt` 的 `when (statement)` 分支，确认它不依赖 `SelectStatement` 独有的成员 | 需改用「基类只加 abstract val，不参与分派」的写法 |
| V2 | 四个 converter 里有可复用的未知方法暴露点 | 逐文件读，找 `unparsedSets` / 类似机制 | 需自行从 `chain.calls` 收集 |
| V3 | `EdgeCaseTest.last非法片段_安全忽略` 不会因「加留痕」变红 | 先跑该用例记录基线，改后复跑 | 说明改到了渲染行为，需回退 |
| V4 | `MpjQueryConverter.fullJoin` 真的没有实现渲染 | grep `fullJoin` 在 converter 全族 | 若已实现，缺口 D 的影响面要重算 |
| V5 | 子查询 sink 方案不会让父实例的 `clear()` 清掉已收集名字 | 写「父收 A + 子收 B」用例 | 需改 `parse()` 的 clear 语义 |

## 四、验收口径

1. **定向**：本册新增用例全绿 + `QueryWrapperParserTest` / `EdgeCaseTest` / `SqlPreviewServiceUpdateTest` / `SqlPreviewServiceLogicDeleteAndChainTest` 全绿
2. **反向验证**：每条修复必须有一处「临时移除修复 → 必须变红」的读数，贴两次
3. **产物级**：UPDATE 少条件必须能产出面板红字（不是只让 model 字段非空）
4. **禁跑全量**：只跑上述定向类；全量门禁由主控收口阶段统一跑
5. **必须交付**：`WrapperChain` 195 构造点清点表 + 各 `when` 分支 null 语义表

## 五、同批立项

| 册 | 编号 | 内容 | 与本册关系 |
|---|---|---|---|
| 本册 | D278 | 缺口 C + B + D + E | — |
| `20261129-0230-T-AnchorCensusDrift-Demo锚点普查行号漂移-开发计划.md` | D279 | `DemoMpChainAnchorCensusTest` 行号漂移 | 独立文件面（测试夹具），可并行 |
