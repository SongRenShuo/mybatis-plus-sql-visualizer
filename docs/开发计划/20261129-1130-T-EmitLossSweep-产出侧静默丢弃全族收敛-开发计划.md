# 同类缺口收敛：产出侧「解析成功但被丢弃」全族扫面（T-EmitLossSweep，D289）

- **日期**：2026-11-29 11:30
- **编号声明**：主控逐号 grep 实测 `for n in $(seq 288 300); do grep -rl "D$n\b" docs/; done`——**D288 命中的是上一册（`20261129-0400-T-SilentLossSweep`）§九 的「下一全新 D288」指针句，不是正文占用**（按仓内立项纪律「计划册的下一全新是预订指针不是占用」）。本册新占 **D289 / D290 / D291 / D292**；下一全新 **D293 / V257 / O-172**。
- **来源**：D284~D287（T-SilentLossSweep）合并后，主控复盘该批「**已修了什么、剩下的同类格子在哪**」时系统扫面所得。
- **与 T-SilentLossSweep 的关系**：上一册修的是 `QueryWrapperParser.parseInternal` 的 **`when` 结构分支**（`groupBy` / `orderBy*` / `select*` 共 12 个标签）零产出留痕，以及 MPJ 字符串版 JOIN 能力面。**本册修的是它未覆盖的三类**：

  | | 上一册（D284~D287） | 本册（D289~D292） |
  |---|---|---|
  | 位置 | `parser.parseInternal` 的 `when` 分支 | **语句模型重建点**、**converter 的结构方法**、**子语句边界** |
  | 机制 | 赋值函数返回空集合 | 字段**解析出来了却被构造点丢掉**；`?.let {}` 吞掉失败；子语句产物无字段可装 |
  | 可见性 | 加 `noteIfEmpty` → `unknownMethods` | 字段透传 / 失败留痕 / 模型扩字段 |

---

## 一、根因：三处「语句离开解析器之后」的丢失

上一册把「解析器内部产不出来」兜住了。但一条链的产物要经过三次搬运才到用户眼前：

```
WrapperChain.calls
      ↓ converter/parser 解析
语句模型（SelectStatement / UpdateStatement / DeleteStatement）
      ↓ SqlPreviewService 的字段级重建与增强
最终语句（逻辑删除 / 乐观锁 / 租户 / 动态表名 / 分页）
      ↓ SqlGenerator
SQL 文本
```

**漏洞都在「解析产物已经对了，但搬运时少了字段」**——解析器完全正常、`unknownMethods` 也是空的，所以上一册的机制在这里**一点作用都没有**。三处形态：

1. **构造点重建语句时只带部分字段**（§二，D289）；
2. **converter 里 `?.let {}` / `mapNotNull` 吞掉结构方法的失败**（§三，D290）；
3. **子语句的产物无处安放**（§四，D291）；
4. **条件族 `return null` 的两档语义混在一起**（§五，D292）。

---

## 二、缺口 1（D289）：`countConsumed` 分支重建 `SelectStatement` 时丢掉 11 个字段

### 现状（主控核实）

`ui/SqlPreviewService.kt:383-390`：

```kotlin
located.chain.countConsumed && located.chain.wrapperType.isQueryLike() -> {
    val base = parseQueryLike(located.chain, table)
    SelectStatement(
        table,
        selectColumns = listOf(ColumnRef(columnName = "*", function = "COUNT")),
        tableAlias = base.tableAlias,
        joins = base.joins,
        conditions = base.conditions,
        unknownMethods = base.unknownMethods,
    )
}
```

`SelectStatement` 有 **17 个字段**（`model/SelectStatement.kt:86-116`），这里只搬了 6 个。丢掉的是：

`distinct` / `groupBy` / `having` / `orderBy` / `limit` / `rawFirst` / `rawFirstParams` / `rawAround` / `rawAroundParams` / `comment` / `unions` / `fromSubQuery` / `fillClauses`

### 为什么这条最严重

`service.count(wrapper)` 带 `groupBy` 是 MP 的**合法且有实际业务语义**的用法：

| 链 | 真实 SQL | 返回 |
|---|---|---|
| `w.count(new QueryWrapper<X>().eq("a", 1))` | `SELECT COUNT(*) FROM x WHERE a = ?` | 1 行，全表计数 |
| `w.groupBy("status").count(qw)` | `SELECT COUNT(*) FROM x GROUP BY status` | **N 行，每个 status 一个计数** |

我方预览把后者渲染成前者——**用户看到「一共 7 条」，实际代码拿到的是「status=1:3, status=2:4」**。这不是「少了点东西」，是**结果形状完全相反**，而预览面板上看起来是一条合法 SQL、没有任何提示。

`having` 同理（`groupBy` 丢了 `having` 也就无从谈起，但**只丢 `having`** 的情况也存在：`SELECT COUNT(*) ... HAVING cnt > 1` 语义是过滤分组）。`distinct` 丢失会让 `COUNT(*)` 与 `COUNT(DISTINCT ...)` 的差异消失。`unions` / `fromSubQuery` / `fillClauses` 丢失则是整段子句消失。

### 待验证前提

| 号 | 前提 | 若被推翻 |
|---|---|---|
| V1 | `parseQueryLike` 返回的 `base` 里，上述字段**确实已被正确填充**（即 converter 侧没问题，只是构造点没搬） | 若某字段 `base` 里本就是空的，那要先查 converter，不能靠「透传」假装修好 |
| V2 | `countConsumed` 与 `pageLimit` **不会同时**成立（分页消费是独立的 `pageLimit` 分支，`SqlPreviewService.kt:1563` 明确 `countConsumed` 时不附赠 COUNT） | 若会同时成立，`limit` 的透传需要额外判断（COUNT 语句不该带 LIMIT） |
| V3 | `existsConsumed` 分支不受影响（它直接 `parseQueryLike` 不重建，见 `:392-394`） | — 已核实，无需实施 |

### 修法

**A（推荐）：`base.copy(...)` 而非重建。** 只覆盖 `selectColumns`，其余字段全部继承：

```kotlin
SelectStatement(
    table,
    selectColumns = listOf(ColumnRef(columnName = "*", function = "COUNT")),
    ...
)
```
改为
```kotlin
base.copy(selectColumns = listOf(ColumnRef(columnName = "*", function = "COUNT")))
```

这样**未来 `SelectStatement` 加字段也不会再漏**——重建写法是系统性风险源，不只是这次漏了 11 个。

⚠ 但要注意：`base.copy` 会带上 `limit`。V2 前提要求核实「`countConsumed` 时 `base.limit` 是否可能非空」（`last("limit 10")` + `count()`）。若可能，需在 copy 里显式 `limit = null`，并**留痕**（COUNT 忽略 LIMIT 是 MP 运行时行为，但用户写了 `last("limit 10")` 就说明预期不同）。

**B：逐字段点名搬运。** 更啰嗦、更易漏，且未来加字段还会漏。不推荐，只在 A 被 V2 推翻且无法干净处理时退守。

### 同一形态的第二处：`SqlPreviewService.kt:425` 的实体更新分支

```kotlin
UpdateStatement(table, sets, parsed.conditions, unknownMethods = parsed.unknownMethods)
```

`UpdateStatement` 有 9 个字段（`model/UpdateDeleteStatement.kt:20-30`），这里只搬了 4 个。丢的是
`rawTail` / `tableAlias` / `joins` / `unparsedSets` / `rawTailParams`。

**已核实的具体后果**：`rawTail` 丢 = wrapper 上的 `last("AND (last_total - 1 >= 0)")` **整条消失**。
这不是理论——`LambdaUpdateConverter.kt:46-50` 专门为它写了透传逻辑，`SqlPreviewServiceUpdateTest.testUpdateLastRawTailPassthrough` 也钉住了 `UpdateWrapper` 路径；但**实体更新消费路径（`service.update(entity, wrapper)`）走的是另一个分支，那条尾缀从来没被渲染过**。

主控实测复核：`grep -n "rawTail" SqlPreviewService.kt` → **零命中**，即整个预览服务完全不提这个字段。

同样的安全隐患：少了 `AND (last_total - 1 >= 0)` 这种防超发兜底条件的 UPDATE，预览看是正常 UPDATE，执行会超发。

**修法**：同样改 `base.copy(sets = sets)`——`parsed` 只提供 `conditions`，其余从 converter 产物继承。但注意这里 `parsed` 是 `QueryWrapperParser.parse()` 的产物（一个 `SelectStatement`），不是 `UpdateStatement`；`sets` 是本分支自己造的。所以正确形态是：

```kotlin
// 先让 converter 产出完整 UpdateStatement（含 rawTail/joins/unparsedSets）
val fromConverter = ConverterRegistry.convert(located.chain, table, project) as? UpdateStatement
// 若 converter 不可用（旧路径），退回 parsed 的 conditions
```
**这条要实施者先证伪**：本分支为什么会绕开 converter 直接从 parser 重建？KDoc 说「wrapper 无 set 时用实体字段展开 SET 列」——那正确的做法是 converter 产物 `.copy(sets = entitySets)`，而不是从 parser 重建。写成任务里的**第 1 步核实项**。

---

## 三、缺口 2（D290）：converter 里结构方法的失败被 `?.let {}` / `mapNotNull` 吞掉

### 现状（主控核实）

D285 给 **join** 一条路补了失败留痕（`joinFailures` + `joinFailureLabel`），但同一个 converter 里其它结构方法的失败还是静默的：

| 位置 | 方法 | 失败形态 | 丢的是什么 |
|---|---|---|---|
| `MpjLambdaConverter.kt:129` | `selectCollection` | `parseCollection(...)?.let { joins += it }`——返回 null 就什么都不做 | 整个 collection 子查询 JOIN 消失（少一张表 → 笛卡尔积） |
| `MpjLambdaConverter.kt:136` | `union` / `unionAll` | `.mapNotNull { parseUnion(it) }` | UNION 段整段消失（结果集少一半） |
| `MpjLambdaConverter.kt:140` | `from` | `?.let { parseFrom(...) }` | 主表替换失效 → FROM 用的是原表，子查询整个没了 |
| `MpjLambdaConverter.kt:144` | `around` | `?.let { parseAround(it) }` | SQL 首尾片段消失 |
| `MpjLambdaConverter.kt:148` | `fill` | `mapNotNull { parseFill(...) }.ifEmpty { null }` | fill 附加查询消失 |

⚠ 前四个方法都在 `SILENT_MPJ_LAMBDA` 白名单里（`QueryWrapperParser.kt:131-138`）——**白名单的判据是「converter 有处理实现」，不是「converter 处理成功」**。所以它们失败时不进 `unknownMethods`，用户零提示。这与 D284 修 `fullJoin` 白名单时写的注释（`QueryWrapperParser.kt:160-166`）是同一个道理，但那次只处理了 join 的**解析失败走独立通道**，其余五个结构方法没有对应通道。

### 为什么 `selectCollection` 最严重

`selectCollection` 生成的是 `LEFT JOIN (子查询) alias ON ...`。它失败 → 整张关联表消失 → 主查询结果集里那批字段全为 null，而 SQL 看起来完全合法。MPJ 里 `selectCollection` 是**一对一/一对多关联的核心 API**，用得比 `union`/`around` 频繁得多。

### 待验证前提

| 号 | 前提 | 若被推翻 |
|---|---|---|
| V4 | 这五个方法「返回 null」都确实代表**解析失败**，而不是合法空语义（对比 join 的 `isSkippedJoin`：布尔前缀 false 是合法的，不能留痕） | 若某个方法有「条件前缀 false → 合法跳过」的形态，要像 join 一样先判 `isSkippedJoin` 等价物 |
| V5 | `selectCollection` 的 free 形态（首参是 VO 方法引用，`MpjLambdaConverter.kt:63` 已剔出 `collectionCalls`）**不是失败**，不该留痕 | 已核实：那是结果映射标记，KDoc 明确「不产生 SQL（子表不可知，文档化边界）」→ 留痕反而变噪音 |
| V6 | 加留痕不会让既有测试变红（尤其 `MpjJoinExtConverterTest` / `MpjFillConverterTest` 里的「解析失败不崩溃」用例） | 若变红，说明既有用例把「静默」当契约钉住了，需要在用例里更新为「留痕」，并在 CHANGELOG 说明行为变更 |

### 修法

统一收集器（复用 D285 已有的 `joinFailures` 变量名 → 改名 `parseFailures` 更准确），每个方法在失败分支加一条带实参原文的标签：

```kotlin
val parseFailures = mutableListOf<String>()
...
SELECT_COLLECTION -> parseCollection(...)?.let { joins += it }
    ?: { parseFailures += failureLabel(call) }   // 形态待实施者定
```

`failureLabel` 复用 `WrapperConverter.kt` 里 D284 已抽出的 `joinFailureLabel`——**但它是 join 专用命名**，本册应对它做一次泛化（改成 `callSummaryLabel` 或新增重载），不能复制出第二份（L117：名字族规则必须同源）。

⚠ **同一形态的第四处**：`MpjLambdaConverter.kt:118-127` 的 join 循环里，`parseJoin` 失败已留痕；但 `attributeJoinColumns`（`:91`）重写列归属时如果 `classToAlias` 缺失，列会被静默归属到主表别名——这条属于「归属错」而非「丢弃」，**本册不做**，记在 §七。

---

## 四、缺口 3（D291）：子语句产物无处安放（`unknownMethods` 与参数来源两道）

### 现状（主控核实）

D278 缺口 B 给 `subQueryCondition` 补了 `unknownSink` 共享——子查询里未识别的方法名能并回父实例。但**同族还有四处子语句解析，全部没传 sink**：

| 位置 | 子语句来源 | sink | 参数来源 |
|---|---|---|---|
| `QueryWrapperParser.kt:672` | `in`/`eq` 子查询 | ✅ 已传（D278） | ❌ 用 `generate` 不是 `generateWithParams` |
| `MpjLambdaConverter.kt:174` | `union` 的嵌套链 | ❌ 未传 | ✅ 用 `generateWithParams`（`:177`） |
| `MpjLambdaConverter.kt:198` | `from` 的嵌套链 | ❌ 未传 | ❌ 用 `generate`，且返回类型 `Pair<String,String>` **装不下 params** |
| `MpjLambdaConverter.kt:418` | `selectSub` 的嵌套链 | ❌ 未传 | ❌ 用 `generate` |
| `MpjLambdaConverter.kt:635` | `selectCollection` 内部 | 不走 parser（纯字符串拼） | N/A（无 WHERE，无参数） |

### 两道独立的问题

**（a）sink 未传**：`union(w -> w.eq(...).byKeyword(...))` 的子查询里那个 `byKeyword` 不报。用户看到 `UNION (SELECT ... WHERE ...)` 少了条件，零提示。修法直接：四处都传 `unknownSink`。

⚠ 但 `MpjLambdaConverter` 自己的 `base` 是在 `:92` 建的 parser，`unknownMethodNames` 是它的私有字段，四个子解析点拿不到。需要**把 sink 提成 converter 的局部变量**再传给 `base` 和各子解析——注意 `parse` 里的 clear 逻辑（`QueryWrapperParser.kt:225-227`：只有自有时才 clear），提成共享 sink 后**父的清理语义会变**，这是实施者最容易写错的地方，必须写用例钉住（D278 的 `QueryWrapperParserSubQueryUnknownSinkTest` 已钉过一遍同款，可参照）。

**（b）参数来源丢失**：`Condition.Raw(sqlText, params)` 的 `params` 是渲染时按序登记进参数表的（`SqlGenerator.kt:514-518`）。子查询用 `generate`（不收集 params）→ 子查询里的 `?` **不是 `Condition.Raw` 认识的**（它只认自己 `params` 列表里的），于是子查询 SQL 文本里的 `?` 与参数表的登记**整体错位**。

后果：面板参数对照表把**子查询的占位符**当成**后续条件的参数**，用户填值填错位置。这是 `T-UpdateSetSqlConcat` 一族反复修过的同一类缺陷（`Condition.Raw` 的注释明确写「不登记会让面板按位置回填整体错位」），但子语句这条路没跟上。

**修法**：`subQueryCondition` / `parseFrom` / `parseSelectSub` 改用 `generateWithParams`，把 `unresolvedParams` 带进 `Condition.Raw(..., params = ...)`；`parseFrom` 的返回类型要从 `Pair<String,String>` 扩成带 params 的三元组（或一个小 data class）。

### 待验证前提

| 号 | 前提 | 若被推翻 |
|---|---|---|
| V7 | 子查询里静态可得的 `?`，在 `SqlValue.Placeholder.fragment` 里有来源（`WrapperConverter.kt:121`） | 若来源是 `UNKNOWN_PARAM`（纯运行期），登记 `UNKNOWN_PARAM` 与不登记都可能对——要先核实参数表的既有口径 |
| V8 | `parseFrom` 扩返回类型不影响既有调用点（只有 `:140` 一处） | 已核实：`parseFrom` 只被 `:140` 调用一次 → 改动面小 |
| V9 | `selectCollection` 那条确实不需要（纯字符串拼、无 WHERE） | 已核实 `:1021-1024`：只拼 `SELECT cols FROM table alias [LEFT JOIN ...]`，无 WHERE → 无参数 |

---

## 五、缺口 4（D292）：条件族 `return null` 的两档语义（上一册明确划界交给本册）

上一册 §9.2 写了：

> 条件族 20 余个分支走 `addConditionFlagged(...)`，返回 null 时该条件消失。但这条与 D287（写族 `unparsedSets`）是本册划界之外的**另一条独立缺口**：`addConditionFlagged` 的 null 语义被 `or()` 分隔符状态机共用（`if (condition == null) return orPending`），加留痕会与「无参 `or()` 已被消费」的判据纠缠。**建议：另立任务（D288 候选）专门审定条件族**。

本册接手（编号顺延为 D292）。

### 现状（主控逐函数核实，MP 源码对照）

`addConditionFlagged`（`QueryWrapperParser.kt:1062-1070`）：

```kotlin
if (condition == null) return orPending
```

null 直接被丢掉，`orPending` 原样返回。20 余个条件分支的 null 分**两档**：

**A 档 —— 实参形态不可静态还原（真丢，应留痕）**

| 函数 | 行 | 触发形态 | MP 真实行为 |
|---|---|---|---|
| `simple` | `:579` 首参不是列 | 列是运行期表达式 | `columnToSqlSegment` 拿到 null 会 NPE 或跳过 |
| `simple` | `:589` 右值不是值 | 值不可还原 | `formatParam` 渲染 `?` |
| `like` | `:680-681` | 列或值不可还原 | 渲染 `col LIKE ?` |
| `between` | `:699-701` | 列或上下界不可还原 | 渲染 `col BETWEEN ? AND ?` |
| `inList` | `:687` 列不可还原 | 列是表达式 | 渲染 `col IN (...)` |
| `inSql` / `compareSql` | `:707,709` / `:717,719` | 列或片段不可还原 | 渲染 `col IN (sql)` |
| `unary` | `:731` | 列不可还原 | 渲染 `col IS NULL` |
| `eqOrIsNull` | `:601-602` | 同 `simple` | 同上 |
| `parseAllEq` | `:621` Map 实参不是 `MapArg` | Map 不可还原 | 展开多条 `col = ?` |
| `parseHaving` | `:796-808` | 已由 D278 缺口 E 覆盖 | — 本册不重复 |
| `parseGroup` / `parseNot` | `:744,757` | 嵌套链全空 | 空组在 MP 里不产 SQL（合法）→ **B 档** |

**B 档 —— 条件语义本来就为空（合法，绝不能留痕）**

| 函数 | 行 | 形态 | 依据（MP 源码实证） |
|---|---|---|---|
| `inList` | `:693` `values.isEmpty()` | **⚠ 特殊**：MP `inExpression` 对空集合返回 `"()"`（`AbstractWrapper.java:575-580`），即 **`col IN ()` 是存在的条件**（命中零行），不是「无条件」。我方返回 null = 条件**消失**（命中全部行）——**语义反向**，是 A 档里最危险的一条 | 见左 |
| `parseGroup` / `parseNot` | 嵌套链空 | MP 的空 `nested(w -> {})` 也不产段 | `doGroupBy` 等均判 `isNotEmpty` |
| `selectFilter` | — | 过滤出零列是合法结论 | 上一册 §9.1 已论证 |

⚠ **`in` 空集合这条要单独立项处理**——它不是「留痕」能解决的，是**产出错了**：

- `in("status", emptyList())` → MP 产出 `status IN ()`（零行）
- 我方产出「无条件」（全行）

修法是产 `Condition.In(column, negated, emptyList())` 并让生成器渲染 `IN ()`，或至少留痕说「空集合条件无法渲染」。实施者必须先按 V10 核实 MP 源码行为，再定修法。

### 待验证前提

| 号 | 前提 | 若被推翻 |
|---|---|---|
| V10 | MP `inExpression` 空集合产 `"()"` 已在本地源码核实（`AbstractWrapper.java:575-580`，主控已读原文） | 已核实，无争议；但**「我方该不该照做」是产品决策**（`IN ()` 在多数方言是语法错），需在任务里给出两个选项与推荐 |
| V11 | `or()` 状态机的 null 语义：`addConditionFlagged` 返回 `orPending` 是为了让「无参 or() 后紧跟一个失败条件」时 `orPending` 不丢 | 必须先写用例钉住现状（`or().eq(坏列, v).eq(好列, v)` 现在产什么），再动 |
| V12 | 条件族留痕**不会**触发 `SqlPreviewService` 的 `conditionlessUnknowns` 拒绝闸（`:452-458`：零条件 + 有未识别方法 → 拒绝产出） | 若会触发，「一个条件解析失败」的链会从「少一条 WHERE」变成「完全无预览」——这是**更差的体验**，必须在修法里排除 |

**V12 是本任务的头号风险**：`conditionlessUnknowns` 只在 `conditions.isEmpty()` 时触发。若链上有别的条件成立就没事；但 `new QueryWrapper<X>().eq(badCol, x)` 这种**唯一条件失败**的形态，加了留痕就会被拒绝产出。要在修法里明确：留痕进 `unknownMethods` 后，拒绝闸的判据是否要同步收窄（比如只对「链上方法全部未识别」拒绝，不对「识别了但解析失败」拒绝）。

---

## 六、实施编排（四条并行）

**集成分支**：`t-emit-loss-sweep`（从 master `f869db84b` 建）。四个子任务各自独立分支 + 独立工作树。

| 号 | 分支 | 工作树 | 写集 | 冲突面 |
|---|---|---|---|---|
| D289 | `t-d289-count-rebuild` | `mpvs-d289` | `ui/SqlPreviewService.kt`（count 分支 + 实体更新分支） | ⚠ **与 D291 撞 `SqlPreviewService.kt`**（D291 不改此文件，见下） |
| D290 | `t-d290-structural-fail` | `mpvs-d290` | `converter/MpjLambdaConverter.kt`、`converter/WrapperConverter.kt`（`failureLabel` 泛化） | **无** |
| D291 | `t-d291-substmt-boundary` | `mpvs-d291` | `converter/QueryWrapperParser.kt`（subQueryCondition）、`converter/MpjLambdaConverter.kt`（union/from/selectSub） | ⚠ **与 D290 撞 `MpjLambdaConverter.kt`** |
| D292 | `t-d292-condition-null` | `mpvs-d292` | `converter/QueryWrapperParser.kt`（条件族 + `addConditionFlagged`）、`ui/SqlPreviewService.kt`（拒绝闸判据） | ⚠ **与 D289/D291 撞** |

### ⚠ 冲突面分析

撞文件的有三对：D289×D292（`SqlPreviewService`）、D290×D291（`MpjLambdaConverter`）、D291×D292（`QueryWrapperParser`）。

**选项 A（推荐）：按文件合并成两条子任务**

- **任务 α = D289 + D291**（"语句搬运与子语句边界"）：`SqlPreviewService.kt` + `QueryWrapperParser.kt` + `MpjLambdaConverter.kt`
  - 但 D290 也改 `MpjLambdaConverter`……三个都撞，合并成两条没法干净切。

**选项 B（推荐）：调整写集边界，让四条真正互斥**

| 号 | 写集（严格） |
|---|---|
| D289 | `ui/SqlPreviewService.kt` **的 count 分支与实体更新分支**（行 380-430 区段） |
| D290 | `converter/MpjLambdaConverter.kt` **的 `convert()` 主体循环**（行 116-165）+ `WrapperConverter.kt` 的 label 泛化 |
| D291 | `converter/QueryWrapperParser.kt` **的 `subQueryCondition`**（行 666-676）+ `MpjLambdaConverter.kt` **的 `parseUnion/parseFrom/parseSelectSub`**（行 171-201, 409-421） |
| D292 | `converter/QueryWrapperParser.kt` **的条件族函数**（行 578-810）+ `addConditionFlagged`（行 1062-1070） |

**主控取选项 B**：D290 与 D291 虽然都碰 `MpjLambdaConverter.kt`，但**函数级不重叠**（convert 主体 vs parseUnion/parseFrom/parseSelectSub），git 三方合并可自动处理。同理 D291 与 D292 在 `QueryWrapperParser.kt` 里是不同函数区段。

⚠ 但**主控必须在合并时逐个确认无冲突**；若实际冲突，按「D291 先合（它动的是被 D292 依赖的子语句边界），D292 后合」的顺序手工解。

### 并行纪律

- 每条派活写死：只跑定向 `--tests`，不跑全量、不 `clean`、不 `--stop`、不跑构建校验
- 跑 gradle 前 `parallel_tasks.py check` + `register --name <名> --sandbox <独立沙盒>`
- 每完成一件立即提交（`git commit -F <文件>`，消息写 UTF-8 文件，禁 `-m` 带反引号）
- 计划册 §实施记录回写**自己工作树里**的副本
- **反向验证**：每条修复至少一处「摘掉必红」，贴两次读数

### 主控收口

1. 逐个复核代理读数（**不采信报告**，自己跑定向）
2. 合并到集成分支 `t-emit-loss-sweep`
3. 集成分支上 `compileKotlin` + 定向 + **合并态交互探针**（本册新增，验证四条机制互不掩盖）
4. 合并到 master
5. 推双远端，**CI 跑全量**（按 2026-11-29 新流程，本地不跑 `testShards`/`verifyGate`）
6. CI 绿后清理工作树与分支

---

## 七、验收口径

| 号 | 验收项 | 判据 |
|---|---|---|
| A1 | D289：`count` 分支字段零丢失 | 新增用例：`groupBy` / `having` / `distinct` / `unions` / `fromSubQuery` / `fillClauses` 六项各一例，断言出现在 `count` 产出的 SQL 里 |
| A2 | D289：`rawTail` 在实体更新消费路径生效 | 新增用例：`service.update(entity, wrapper.last("AND (x - 1 >= 0)"))` → 产出含尾缀 |
| A3 | D290：五个结构方法失败留痕 | 每个方法一例「造失败 → `unknownMethods` 含该名字」 |
| A4 | D290：合法空语义**不**留痕 | `selectCollection` free 形态一例（断言不报）；与 join 的 `isSkippedJoin` 对照 |
| A5 | D291：四处子语句 sink 共享 | 每个入口一例「子查询里有 `byKeyword` → 父 `unknownMethods` 含它」 |
| A6 | D291：子语句参数来源登记 | 每个入口一例「子查询里有 `?` → 参数表条数与位置正确」 |
| A7 | D292：A 档留痕、B 档不留痕 | 每档各 ≥3 例 |
| A8 | D292：`in` 空集合语义 | 按 V10 决策产出（`IN ()` 或留痕），有用例钉住 |
| A9 | D292：**不触发拒绝闸** | 关键：`eq(badCol, x)` 单条件失败 → 仍有预览（不能变成「完全无预览」） |
| A10 | 全量反向验证 | 每条修复摘掉 → 必红；至少 12 组 |

---

## 八、不做（明确划界）

1. `attributeJoinColumns` 的列归属失败（`MpjLambdaConverter.kt:91`）—— 属「归属错」不是「丢弃」，另立。
2. 字符串版 `union` / `fill` / `from` / `around` 的**能力实现**（`MPJ_QUERY` 家族仍然白名单静默、converter 没实现）—— 这是「未实现能力」不是「解析后丢弃」。上一册 §八 已划界，本册不扩。D284 已把 `fullJoin`/`join` 从这一档挪走，其余仍需单独任务。
3. `UpdateJoinConverter` 的 limit —— `UpdateStatement` 没有 `limit` 字段，是「能力缺失」不是「丢弃」。
4. `MdsConverter` / `QuerydslConverter` / `EasyQueryConverter` / `XbatisConverter` 的 `unknownMethods` —— 它们**不走 `QueryWrapperParser`**，是自有解析器，本就无此通道（已核实：`grep -c QueryWrapperParser` 三者均为 0 或仅注释引用）。但 **`XbatisConverter.parseConditions` 只取 `.conditions`、丢掉 `.unknownMethods`**（`:66-68`）是真实缺口，属本册 §三 同族——**并入 D290**（写集加 `XbatisConverter.kt`）。
5. `SqlPreviewService` 其它 12 处 `QueryWrapperParser(...).parse(...)` 的使用（`:404`, `:434`, `:1933` 等）—— 需逐个核实是否也是「只取部分字段」，**列为 D289 的排查清单**（若发现同类，一并修）。

---

## 九、实施记录

### 9.1 D289 实施记录（语句搬运丢失：count 分支 + 实体更新分支）

#### 9.1.1 三个待验证前提的实测结论

| 号 | 计划册写的假设 | 实测结论 | 证据 |
|---|---|---|---|
| **V1** | `parseQueryLike` 返回的 `base` 里 11 个字段确实已被正确填充（converter 侧没问题，只是构造点没搬） | **成立**。`QueryWrapperParser.parseInternal` 的 `SelectStatement(...)` 构造（`QueryWrapperParser.kt:473-486`）显式填 `distinct` / `groupBy` / `having` / `orderBy` / `limit` / `rawFirst` / `rawFirstParams` / `comment`；`MpjLambdaConverter.convert` 的 `base.copy(...)`（`MpjLambdaConverter.kt:150-164`）再补 `joins` / `unions` / `fromSubQuery` / `rawAround` / `rawAroundParams` / `fillClauses`。**没有一个是 converter 侧的空值**。 | 源码逐字段核对 + 改前红读数里 SQL 文本本身证明（例如 groupBy 用例改前产出 `SELECT COUNT(*) FROM order_entity WHERE station_id = 1001`，而同一个 `base` 在不走 count 分支时能正常渲染 `GROUP BY status`） |
| **V2** | `countConsumed` 与 `pageLimit` 不会同时成立；`last("limit 10")` + `count()` 时 `base.limit` 是否非空 | **前半成立，后半推翻，但结论是「该透传」**。①`pageLimit` 与 count 不共存：`preview` 里 `applyPageLimit` 对 `countConsumed || existsConsumed` 直接跳过（`SqlPreviewService.kt` 的 `pagedStatement` 分支）。②`base.limit` **会**非空：`last("limit 10")` 经 `QueryWrapperParser.parseLimit` 落进 `SelectStatement.limit`。③关键：MP 的 `SELECT_COUNT` 模板是 `... + sqlWhereEntityWrapper + ...`，而 `sqlWhereEntityWrapper` 拼的是 `${ew.sqlSegment}`，`AbstractWrapper.getSqlSegment() = expression.getSqlSegment() + lastSql` → **LIMIT 真的会出现在 MP 的 COUNT SQL 末尾**（MySQL 语义：LIMIT 只限行数、不影响计数）。所以 `base.copy` 带上的 LIMIT 是对齐 MP 的**正确行为**，不是需要 `limit = null` 的缺陷。 | `mybatis-plus-core:3.5.17` 源码（`injector/AbstractMethod.sqlWhereEntityWrapper`、`conditions/AbstractWrapper.getSqlSegment`、`conditions/segments/MergeSegments.getSqlSegment`）；行为由 `testCountPreservesLastLimitTail` 钉住 |
| **V3** | 实体更新分支为什么绕开 converter？修法是否应是 `converter 产物.copy(sets=...)` | **绕开是必要的，但旧实现顺带丢了字段**。`update(entity, wrapper)` 的 SET 来源是**实体实参的字段**（哪个实体变量、非主键列有哪些），这层上下文 converter 拿不到——它的入参只有 chain 与 TableInfo。所以「从实体造 SET」必须在 UI 分支做。**正确形态 = 先取 converter 产物，再只覆盖 `sets`**。另外发现计划册未提的分叉：实体更新的 wrapper 也可以是**查询族**（`update(entity, lambdaQuery()...)`，MP 的 `IService.update(T, Wrapper<T>)` 形参就是 `Wrapper<T>`），此时 converter 产出的是 `SelectStatement`（没有 `rawTail` 字段），必须走共享判据取尾缀。 | 源码（`SqlPreviewService.kt` 分支改造前后）+ `testEntityUpdateQueryWrapperPreservesRawTail` 用例（改前红、改后绿） |

#### 9.1.2 修改清单

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/.../converter/WrapperConverter.kt` | 新增 `internal fun rawTailFragment(chain): SqlFragment?` + `internal const val RAW_TAIL_METHOD`——把「从链上取 `last` 的非 LIMIT 尾缀」这条判据收成一个函数。此前 `LambdaUpdateConverter` 与 `UpdateJoinConverter` 各有一份逐字相同的副本，而 `SqlPreviewService` 的实体更新分支**完全没有**（L117：同语义规则的副本必须同源）。 |
| `src/main/kotlin/.../converter/LambdaUpdateConverter.kt:45-50` | 改用 `rawTailFragment(chain)`。 |
| `src/main/kotlin/.../converter/UpdateJoinConverter.kt:84-89` | 改用 `rawTailFragment(chain)`。 |
| `src/main/kotlin/.../ui/SqlPreviewService.kt` count 分支（约 `:381-392`） | 重建 `SelectStatement(...)` → `asCountStatement(parseQueryLike(...))`，即 `base.copy(selectColumns = [COUNT(*)])`。13 个丢字段全部继承。 |
| `src/main/kotlin/.../ui/SqlPreviewService.kt` 实体更新分支（约 `:421-469`） | 先 `ConverterRegistry.convert(...)`；写族产物 `UpdateStatement` → `.copy(sets = sets)`（`rawTail`/`tableAlias`/`joins`/`unparsedSets`/`rawTailParams` 全继承）；查询族产物 `SelectStatement` → 显式搬 `conditions`/`unknownMethods` + 尾缀走 `rawTailFragment`。 |
| `src/main/kotlin/.../ui/SqlPreviewService.kt` 新增 `asCountStatement` | 纯函数，把 COUNT 变换与「为什么是 copy 不是重建」的理由写在 KDoc 里；同时可脱离 PSI 直接断言 13 个字段的透传。 |
| `src/test/kotlin/.../ui/CountBranchFieldPassthroughTest.kt`（新，11 例） | A1 六项（groupBy/having/distinct/unions/fromSubQuery/orderBy）+ limit 透传 + 全字段模型层断言；A2 两项（实体更新 rawTail / 查询族 wrapper rawTail）+ 一条反向保护。 |

#### 9.1.3 读数（改前红 / 改后绿）

| 项 | 读数 |
|---|---|
| 改前新用例（`CountBranchFieldPassthroughTest`，11 例） | **10 红 1 绿** —— 红＝缺口真实存在；唯一的绿是 `testEntityUpdatePreservesUnparsedEntitySetsNotPolluted`（反向保护用例，断言修复不得污染实体 SET 列，改前就该绿） |
| 改后新用例 | **11 例 / 0 红** |
| 改后定向回归（13 类：`ConsumerMethodsCoverageTest` / `SqlPreviewServiceRoutingTest` / `SqlPreviewServiceUpdateTest` / `SqlPreviewServiceConfigTest` / `SqlPreviewServiceTenantTest` / `SqlPreviewServiceOfficialApiTest` / `PreviewStmtTypeScopeTest` / `MpjJoinExtConverterTest` / `MpjFillConverterTest` / `UpdateDeleteMpjConverterTest` / `UpdateWrapperConverterTest` / `DeleteTailLimitTest` / 新用例类） | **201 例 / 0 红** |

改前红的具体产物（证明缺口形态，不是断言写错）：

| 用例 | 改前产出 |
|---|---|
| groupBy | `SELECT COUNT(*) FROM order_entity WHERE station_id = 1001`（缺 `GROUP BY status`） |
| having | `SELECT COUNT(*) FROM order_entity`（`GROUP BY` 与 `HAVING` 双缺） |
| distinct | `SELECT COUNT(*) FROM order_entity t WHERE t.station_id = 1001`（缺 `DISTINCT`） |
| unions | `SELECT COUNT(*) FROM order_entity t WHERE t.id = 1001`（UNION 段整段消失） |
| fromSubQuery | `SELECT COUNT(*) FROM order_entity t WHERE t.station_id = 1001`（FROM 仍是原表，子查询整个没了） |
| orderBy | `SELECT COUNT(*) FROM order_entity WHERE status = 1`（缺 `ORDER BY`） |
| limit | `SELECT COUNT(*) FROM order_entity WHERE status = 1`（缺 `LIMIT`） |
| 实体更新 rawTail | `UPDATE store_coupon_entity SET use_total = ? WHERE id = 1001`（`AND (last_total - 1 >= 0)` 整条消失） |
| 查询族 wrapper 的实体更新 | 同上（尾缀整条消失） |

#### 9.1.4 排查清单（§八.5）结论

计划册列出的 `QueryWrapperParser(...).parse(...)` 使用点逐个核实：

| 位置 | 是否同类 | 结论与理由 |
|---|---|---|
| `SqlPreviewService.kt:404`（实体更新分支） | **同类，已修** | 见 9.1.2。 |
| `SqlPreviewService.kt:434`（删除分支） | **不是同类** | `DeleteStatement` 只有 7 个字段（`conditions` / `deleteTargets` / `tableAlias` / `joins` / `limit` / `unknownMethods`），分支搬了 `conditions` + `limit` + `unknownMethods`。剩下 `deleteTargets`/`tableAlias`/`joins` 只有 DeleteJoinWrapper 才有，而那类 wrapper 被显式排除在该分支之外（`wrapperType !in UPDATE_DELETE_JOIN_TYPES`）→ 对这个分支的类型集天然为空。非 LIMIT 尾缀在删除族**没有承载字段**，`DeleteTailLimitTest.D287_非limit尾缀留痕且不产出LIMIT` 已把「留痕而非渲染」钉成契约 → 不是「解析成功被丢弃」。 |
| `SqlPreviewService.kt:1933`（`parseQueryLike` 本身） | **天然正确** | 它就是「优先 converter 产物、不可用才退回 parser」的统一入口，直接返回完整 `SelectStatement`，不重建。count/exists 两处调用点中 exists 分支（`:394`）本来就是「不重建直接返回」，无缺口（计划册 V3 已核实）。 |
| `ConverterRegistry.convert`（`else` 分支） | **天然正确** | 直接返回 converter 产物。 |
| `LambdaDeleteConverter.kt:22` | **已由 D287 修过** | 取 `parsed.conditions` + `parsed.limit` + `unknownMethods`；同类残留在 D287 收口。 |
| `DeleteJoinConverter.kt:67` | **不是同类** | 同上（`DeleteStatement` 无 rawTail 字段）。 |
| `XbatisConverter.kt:67`（`parseConditions`） | **同类但属 D290** | 只取 `.conditions` 丢 `.unknownMethods` —— 计划册 §八.4 已明确并入 D290，不在 D289 写集。 |
| `MpjLambdaConverter.kt:174/198/418`（子查询） | **属 D291** | 计划册 §四 D291 的范围。 |

#### 9.1.5 反向验证（摘掉必红，逐组读数）

| 组 | 摘掉的修复 | 复跑读数 | 红掉的用例 |
|---|---|---|---|
| 1 | **两处全摘**：count 分支恢复成旧的重建写法（只搬 6 个字段）+ 实体更新恢复成 `UpdateStatement(table, sets, conditions)` | **11 例 / 9 红** | count 六项（groupBy / having / distinct / unions / fromSubQuery / orderBy）+ limit + 实体更新两条 |
| 2 | **只摘实体更新**（count 分支保留 `asCountStatement`） | **11 例 / 2 红** | `testEntityUpdatePreservesRawTail`、`testEntityUpdateQueryWrapperPreservesRawTail` |
| 3 | 全部恢复 | **11 例 / 0 红** | — |

组 1 里两个绿是**设计使然**，不是漏网：

- `testEntityUpdatePreservesUnparsedEntitySetsNotPolluted`：反向保护用例（断言实体 SET 列不被污染），它与被摘掉的字段无关，两版都该绿——它的价值就是「修复不能把别的东西弄坏」；
- `testCountPreservesAllNonSelectFields`：直调 `asCountStatement` 纯函数，不经 `preview` 的分支 `when`，所以摘掉分支内部的换行不会让它红。这条覆盖的是「字段透传」本身；「分支确实调用了这个函数」由其余 PSI 用例负责——两组分工不重叠。

组 2 是关键隔离组：它证明 **count 修复不会掩盖实体更新修复**（只摘实体更新时，count 六项全绿、实体更新两条全红）。反向组 1 与组 2 合起来，两处修复各自都有独立的「摘掉必红」读数。

