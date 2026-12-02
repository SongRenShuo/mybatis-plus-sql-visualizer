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

### 同一形态的第二处（主控核实，归入 D290）：`last` 多次调用取错那一条

`LambdaUpdateConverter.kt:48-50` 与 `UpdateJoinConverter.kt:86-88` 同款：

```kotlin
val tailFragment = chain.calls
    .filter { it.methodName == LAST }
    .mapNotNull { it.args.firstOrNull().asSqlFragment() }
    .firstOrNull { !it.text.startsWith("limit", ignoreCase = true) }
```

`firstOrNull` 取**第一条**非 limit 尾缀。但 MP 源码实证（`mybatis-plus-core-3.5.17-sources.jar` 的 `AbstractWrapper.java:264-269`）：

```java
public Children last(boolean condition, String lastSql) {
    if (condition) {
        this.lastSql.setStringValue(StringPool.SPACE + lastSql);
    }
    return typedThis;
}
```

`setStringValue` 是**覆盖语义**——多次 `last()` 只有**最后一次**生效。

所以链上写两次 `last("AND a = 1")` 再 `last("AND b = 2")` 时，MP 只产 `AND b = 2`，我方预览产 `AND a = 1`——**渲染了用户实际不执行的那条条件**。这不是「丢弃」，是**产出错误内容**，比丢弃更难察觉（面板上看着完全正常）。

**修法**：`firstOrNull` → `lastOrNull`。但要先证伪两条：
- **V13**：`limit` 与非 `limit` 混合时的语义。MP 只有一个 `lastSql` 槽，所以 `last("limit 10")` 后面跟 `last("AND x = 1")` 时，最终只有 `AND x = 1`（LIMIT 丢了）。我方现在把 limit 单独走 `parseLimit`、非 limit 走 `rawTail`，两条都渲染——这**也偏离 MP**。要先测清这条混合链在 MP 里到底产什么，再定我方行为（是照抄覆盖语义，还是保留「两条都给」的增强行为并在 KDoc 说明）。
- **V14**：`LambdaDeleteConverter` / `DeleteJoinConverter` 侧的 `last` 走 `parseLimit`（D287 已修 limit 透传），非 limit 的 last 在 SELECT 语义下由 parser 的 `last` 分支留痕（D278 缺口 E）。删除族没有 `rawTail` 字段——多次 `last` 在删除族是什么行为，需一并核实。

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

> ⚠ **本节主控初稿有两处前提被侦察实测推翻，见 §五.0 修正。下面 §五 正文的「in 空集合语义反向」与「留痕会与 orPending 纠缠」两条不成立，请以 §五.0 为准。**

上一册 §9.2 写了：

> 条件族 20 余个分支走 `addConditionFlagged(...)`，返回 null 时该条件消失。但这条与 D287（写族 `unparsedSets`）是本册划界之外的**另一条独立缺口**：`addConditionFlagged` 的 null 语义被 `or()` 分隔符状态机共用（`if (condition == null) return orPending`），加留痕会与「无参 `or()` 已被消费」的判据纠缠。**建议：另立任务（D288 候选）专门审定条件族**。

本册接手（编号顺延为 D292）。

### 五.0 侦察实测修正（两处前提被推翻）

#### 修正 1：`in` 空集合「语义反向」在真实源码形态下**不成立**

主控初稿称「`inList:693` 的 `values.isEmpty()` 返回 null = 条件消失（命中全部行），而 MP 产 `col IN ()` 命中零行，语义反向」。

**侦察实测推翻**：Java 真实源码里 `in(col, List.of())` / `in(col, emptyListVar)` 经
`ArgResolver.resolveMethodCallArg` → `resolveValueArg` → `ExpressionEvaluator` 变成
`WrapperArg.ValueArg(SqlValue.Placeholder("List.of()"))`——`inList` 拿到**一个非空值**，
渲染为 `IN (?)`，语义正确。

`:693` 只在手工夹具 `WrapperCall("in", listOf(ColumnArg))` 这种形态命中，真实源码不可达。

→ **不实现 `IN ()` 渲染，不改 `inList` 早退。** 只补一条用例钉住「真实源码形态渲染为 `IN (?)`」。

#### 修正 2：留痕**不会**与 `orPending` 纠缠——划界理由不成立

`addConditionFlagged` 在 `condition == null` 时 `return orPending`，只是**不消费** `orPending`，
没有状态机副作用。真正的硬约束是**留痕方式**：

| 方式 | 后果 |
|---|---|
| ✅ 走 `unknownMethodNames` 名字池（`noteParseFailure`） | 完全不碰 `orPending`，安全。`having`（`:361-367`）与 12 个结构分支（`noteIfEmpty`）是既有实证 |
| ❌ 插入占位 `Condition` | `addCondition`（`:1076-1078`）会消费 `orPending`，把 `(a OR c)` 改写成 `(a OR <占位> OR c)`，破坏分组 |

→ 修法就是给 A 档分支加 `noteParseFailure`，**不碰 `orPending`、不插占位 Condition**。

#### 修正 3：`simple:579` 失败**不只丢条件，还改写 OR 分组**

`eq(a).or().eq(bad).eq(c)`：`eq(bad)` 返回 null → `orPending` 仍为 true → `eq(c)` 与 `a` 组成 OR 组
→ 我方产 `(a OR c)`；MP 语义是 `a OR b AND c`。这是 A 档最有力的证据（丢条件 + 分组错位）。

#### 修正 4：新增两处优先级更高的 A 档

| 新增 | 位置 | 形态 | 用户可感影响 |
|---|---|---|---|
| **A1（最严重）** | `parseRawTemplate:1120` → `parseApply:1144` / `parseExists:1184` | `apply(sqlVar)` / `apply(cond, sqlVar)` / `exists(cond, sqlVar)` | 整条 `Condition.Raw` 消失。`apply` 常用于 `1=0` 短路、数据权限、复杂 AND 块 → **越权读到不该读的数据**，SQL 仍合法 |
| **A2** | `inSql:709` / `compareSql:717` | `inSql("id", subSqlVar)` / `eqSql(col, subSqlVar)` | 整条 `IN (子查询)` 消失 → 从「命中子集」变「命中全表」 |
| **A3** | `parseSetEntity:654-658` | `setEntity(entity)` 且实体表解析不到列 → 返回空列表，`forEach` 零次，**连方法名都不留** | UPDATE/DELETE 链上等于无 WHERE，而 BlockAttack 提示归因错（用户以为没写条件，实际是 setEntity 没展开） |

#### 修正 5：「嵌套链零条件」必须与「嵌套链有调用但全失败」区分

| 形态 | 档位 | 依据 |
|---|---|---|
| `and(w -> {})` / `not(w -> {})` / `having(w -> {})`（`chain.calls` 为空） | **B**（不留痕） | 用户没写任何条件；MP 自身会拼出 `AND ()` 这类**非法 SQL**（`NormalSegmentList` 的 `childrenSqlSegment` 恒带括号），插件省略更安全 |
| `and(w -> w.eq(colVar, 1))`（**有**调用但解析失败） | **A**（留痕） | 条件真实存在却被吞，且外层 `orPending` 不被消费 |

#### 修正 6：A9 断言方向**反了**

主控初稿要求「`eq(badCol, x)` 单条件失败 → **仍有预览**」。侦察核实
`SqlPreviewService:452-492` 的实际行为是「零条件 + 有 `unknownMethods` → **拒绝预览**」，且这正是
R10 想要的（宁可无预览也不给错误 SQL）。

→ A9 的正确断言：单条件失败且链上无其它条件时**进入拒绝态**，且拒绝理由里**点名了失败的方法名**。

### 现状（主控逐函数核实，MP 源码对照）

`addConditionFlagged`（`QueryWrapperParser.kt:1062-1070`）：

```kotlin
if (condition == null) return orPending
```

null 直接被丢掉，`orPending` 原样返回。20 余个条件分支的 null 分**两档**：

**A 档 —— 实参形态不可静态还原（真丢，应留痕）**

| 函数 | 行 | 触发形态 | MP 真实行为 |
|---|---|---|---|
| `parseRawTemplate` | `:1120` | `apply(sqlVar)` / `exists(cond, sqlVar)`——模板位无静态段 | 渲染 `apply` 的 SQL 片段（**A1，最严重**） |
| `inSql` / `compareSql` | `:709` / `:717` | 片段位不可还原（`subSqlVar`） | 渲染 `col IN (sql)`（**A2**） |
| `parseSetEntity` | `:654-658` | 实体表无列 → 空列表 | 展开 `col = ?`（**A3**） |
| `simple` | `:579` 首参不是列 | 列是运行期表达式 | `columnToSqlSegment` 拿到 null 会 NPE 或跳过（**且改写 OR 分组**） |
| `simple` | `:589` 右值不是值 | 值不可还原 | `formatParam` 渲染 `?` |
| `like` | `:680-681` | 列或值不可还原 | 渲染 `col LIKE ?` |
| `between` | `:699-701` | 列或上下界不可还原 | 渲染 `col BETWEEN ? AND ?` |
| `inList` | `:687` 列不可还原 | 列是表达式 | 渲染 `col IN (...)` |
| `unary` | `:731` | 列不可还原 | 渲染 `col IS NULL` |
| `eqOrIsNull` | `:601-602` | 同 `simple` | 同上 |
| `parseAllEq` | `:621` Map 实参不是 `MapArg` | Map 不可还原 | 展开多条 `col = ?` |
| `parseHaving` | `:796-808` | 已由 D278 缺口 E 覆盖 | — 本册不重复 |
| `parseGroup` / `parseNot` | `:744,757` | 嵌套链全空 | 空组在 MP 里不产 SQL（合法）→ **B 档** |

**B 档 —— 条件语义本来就为空（合法，绝不能留痕）**

| 函数 | 行 | 形态 | 依据 |
|---|---|---|---|
| `inList` | `:693` `values.isEmpty()` | **已被侦察改判为「真实源码不可达的夹具形态」，按 B 档处理**：真实源码 `in(col, List.of())` 经 `ArgResolver` → `ExpressionEvaluator` 变 `ValueArg(Placeholder)`，渲染 `IN (?)`（语义正确）；`:693` 只在 `WrapperCall("in", listOf(ColumnArg))` 夹具命中 | 见 §五.0 修正 1 |
| `parseGroup` / `parseNot` / `parseHaving` | 嵌套链**零调用**（`chain.calls` 为空） | 用户没写任何条件；MP 自身会拼出 `AND ()` / `NOT ()` 这类**非法 SQL**（`NormalSegmentList` 的 `childrenSqlSegment` 恒带括号），插件省略更安全 | 见 §五.0 修正 5 |
| `selectFilter` | — | 过滤出零列是合法结论 | 上一册 §9.1 已论证 |
| `apply("")` | `:1120-1135` | 不返回 null，而是 `Condition.Raw("")`，被 `SqlGenerator:432-436` 的空串剔除过滤 → 语义 B | 侦察核实 |

⚠ **`in` 空集合原判断作废**（详见 §五.0 修正 1）。侦察实测证明真实源码形态走不到 `:693`，我方渲染 `IN (?)` 语义正确，**不需要实现 `IN ()` 渲染、不需要改 `inList` 早退**。只补一条用例钉住现状即可。

### 待验证前提

| 号 | 前提 | 若被推翻 |
|---|---|---|
| V10 | MP `inExpression` 空集合产 `"()"` 已在本地源码核实（`AbstractWrapper.java:575-580`，主控已读原文） | 已核实，无争议；但**「我方该不该照做」是产品决策**（`IN ()` 在多数方言是语法错），需在任务里给出两个选项与推荐 |
| V11 | `or()` 状态机的 null 语义：`addConditionFlagged` 返回 `orPending` 是为了让「无参 or() 后紧跟一个失败条件」时 `orPending` 不丢 | 必须先写用例钉住现状（`or().eq(坏列, v).eq(好列, v)` 现在产什么），再动 |
| V12 | 条件族留痕**不会**触发 `SqlPreviewService` 的 `conditionlessUnknowns` 拒绝闸（`:452-458`：零条件 + 有未识别方法 → 拒绝产出） | 若会触发，「一个条件解析失败」的链会从「少一条 WHERE」变成「完全无预览」——这是**更差的体验**，必须在修法里排除 |

**V12 是本任务的头号风险**：`conditionlessUnknowns` 只在 `conditions.isEmpty()` 时触发。若链上有别的条件成立就没事；但 `new QueryWrapper<X>().eq(badCol, x)` 这种**唯一条件失败**的形态，加了留痕就会被拒绝产出。要在修法里明确：留痕进 `unknownMethods` 后，拒绝闸的判据是否要同步收窄（比如只对「链上方法全部未识别」拒绝，不对「识别了但解析失败」拒绝）。

### 同一形态的第五处（主控亲做，不派代理）：`first` / `comment` 的 `let` 无 else

`QueryWrapperParser.kt:414-418`：

```kotlin
"first" -> call.args.firstOrNull().asSqlFragment()?.let {
    rawFirst = it.text
    rawFirstParams = it.params
}
"comment" -> comment = call.args.firstOrNull().asSqlFragment()?.text
```

`asSqlFragment()` 返回 null（`WrapperConverter.kt:114-121`：实参是 `SqlValue.Placeholder` 且 `fragment == null`，即**纯运行期片段**）时 `let` 块根本不执行 → `first` / `comment` **整条静默丢失**。

上一册 §9.3 已登记这条并明确「交主控决定是否并入 D286 后续或另立」，本册接手。

- **`first(sqlVar)`**：`rawFirst`（SQL 最前片段，如 `/*+ hint */` 或分页前缀）整条消失。形态少见但后果明确。
- **`comment(commentVar)`**：SQL 尾注释消失。后果轻（注释不影响语义），但同机制，一并修。

**修法**：改成显式 `?: run { noteParseFailure(call); null }` 形态，与 `last` 分支（`:400-410`）同款。注意 `comment` 的价值低——留痕会让「注释丢失」这种无害情况报红字，可能变噪音。**建议：`first` 留痕，`comment` 只改结构不留痕**（在 KDoc 里写明理由）。

⚠ 因为与 D292 同文件（`QueryWrapperParser.kt`），且 D292 也在改这个文件的 `when` 区域邻近位置，**主控在 D292 分支上顺手做**（不新开分支），并在实施记录里注明。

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

## 七之二、缺口 5（D294）：白名单放行但 converter 没实现（主控亲做）

**原 §八.2 把这一档划为「不做」是错的**——侦察第二路用 MPJ 官方源码证明：这不是「未实现能力」，
而是「**白名单说它已实现、converter 其实没有**」，即 D278 白名单机制自身的判据错误。

### 缺口 A（最严重）：`selectAll` 在 MPJ 两个白名单里，两个 converter 都没实现

| 位置 | 内容 |
|---|---|
| `QueryWrapperParser.kt:173` | `SILENT_MPJ_QUERY` 含 `"selectAll"` |
| `QueryWrapperParser.kt:184` | `SILENT_MPJ_LAMBDA_QUERY` 含 `"selectAll"` |
| `MpjQueryConverter.kt:42` | 只按 `"select"` 收集，**无 `selectAll` 处理** |
| `MpjLambdaQueryConverter.kt:29` | 无 `selectIgnore` 时**纯委托** parser，parser 也无 `selectAll` 分支 → 落 `else` → 白名单静默 |

白名单注释写的理由是「`selectAll` 语义为『全列』，parser 落 else 正确」——**这个判断是错的**。

MPJ 官方源码实证（`mybatis-plus-join-core-1.5.8-sources.jar`）：

```java
// query/MPJQueryWrapper.java:243-251
public final MPJQueryWrapper<T> selectAll(Class<?> clazz, String as) {
    TableInfo info = TableHelper.getAssert(clazz);
    if (adapter.mpjHasPK(info)) { selectColumns.add(as + DOT + info.getKeySqlSelect()); }
    selectColumns.addAll(info.getFieldList().stream()
        .map(i -> as + DOT + i.getSqlSelect()).collect(toList()));
    return typedThis;
}

// query/MPJLambdaQueryWrapper.java:222-230 —— 同构，用 getKeyColumn / getColumn
```

| 写法 | MPJ 真实产出 | 我方现状 | 差异 |
|---|---|---|---|
| `selectAll(Address.class, "a")` | `SELECT a.id, a.user_id, a.city`（**关联表的列**） | `SELECT 主表全列` | 列集合完全不同 |
| `selectAll(User.class, "u")` | `SELECT u.id, u.user_name`（带 `u.` 前缀） | `SELECT 主表全列` | 别名前缀丢失 |

**为什么最严重**：SELECT 列表整段语义错，且**零提示**——D278 的可见性机制对这类完全无效，因为名字在白名单里。这正是 D278 缺口 D 判据本身的反例。

### 缺口 B：`fill(…, Class, …)` 白名单放行但 `parseFill` 早退

`QueryWrapperParser.kt:136` 的 `SILENT_MPJ_LAMBDA` 含 `"fill"`（注释说 `MpjLambdaConverter` 逐项有处理），
但 `MpjLambdaConverter.kt:277-280` 的 `parseFill`：

```kotlin
is WrapperArg.ValueArg -> {
    // 字符串列名形态（2/3/4/5/6）→ 无实体上下文，无法推断关联表（文档化边界）
    return null
}
```

MPJ 官方 `Fill.java` 有 6 个重载，其中 **3 参 `fill(SFunction field, Class<X> oneClass, SFunction tagField)`** 与
**4 参带 `MConsumer`** 把「关联表类」作为**第二参的 `Class` 字面量**传——PSI 层会把它解析成
`ValueArg(Literal("Dept"))` 或类名字面量，正好撞上上面那条早退 → `return null` →
`fillCalls.mapNotNull{...}.ifEmpty{null}`（`:148`）→ **填充整段消失，无留痕**。

即 `fill(User::getDeptId, Dept.class, Dept::getId)`（官方最常用的显式关联表形态）完全静默。

### 待验证前提

| 号 | 前提 | 若被推翻 |
|---|---|---|
| V15 | PSI 层把 `selectAll(Address.class, "a")` 的首参解析为 `WrapperArg.EntityRefArg`（带 `tableInfo`），第二参为 `ValueArg(Literal)` | 若是别的形态，取值逻辑要相应调整；先写一个探针打印实参类型 |
| V16 | `MPJ_QUERY` 与 `MPJ_LAMBDA_QUERY` 两个家族的 `selectAll` 语义**相同**（都是「按指定类展开」），可以从白名单移除后统一在各自 converter 实现 | 已核实：两个 `selectAll` 实现同构，仅 `getKeySqlSelect` vs `getKeyColumn` 的命名差异 |
| V17 | 无参 `selectAll()` 在 MPJ 里**不存在**（官方只有 1 参和 2 参），所以「无参 = 全列」是我方既有约定，不该改 | 需再查 jar；若确实不存在，保留既有约定并加回归护栏 |
| V18 | `fill` 的 `Class` 形态能否从 `ValueArg(Literal("Dept"))` 反查到 `TableInfo`（需要实体解析） | 若拿到实参却查不到表，至少**留痕**（比静默消失好）；查得到则完整实现 |

### 修法

1. **`selectAll`**：两个 converter 各加处理，按 `EntityRefArg.tableInfo.columns` + 别名前缀展开；
   单参形态用主表别名（`MAIN_ALIAS`）。**同时从两处白名单移除 `"selectAll"`**——既然实现了，就不需要靠白名单兜；
   若实参解析不出（实体引用缺失），落 `unknownMethods` 报出来。
2. **`fill`**：`parseFill` 支持第二参为类名字面量的形态（若 V18 能查到表则完整实现，否则至少留痕）。
   `fill` 从 `SILENT_MPJ_LAMBDA` **保留**（它有 2 参 / 三 SFunction 形态是真实现），但失败要进 `joinFailures` 同池（与 D290 一致的收集器）。

⚠ 写集与 D290 重叠（`MpjLambdaConverter.kt`）——D294 只动 `parseFill`（`:257-331`），D290 动 `convert()` 主体（`:116-165`），函数级不重叠。

---

## 八、不做（明确划界）

1. `attributeJoinColumns` 的列归属失败（`MpjLambdaConverter.kt:91`）—— 属「归属错」不是「丢弃」，另立。
2. ~~字符串版 `union` / `fill` / `from` / `around` 的能力实现~~ —— **已改判**：侦察第二路用 MPJ jar 实证，
   `union` / `from` / `around` **根本没有字符串版 API**（`MPJQueryWrapper` / `MPJLambdaQueryWrapper` 上不存在，
   仅 lambda 族有），所以「字符串版未实现」是伪缺口。真正的缺口是 `selectAll` 与 `fill(Class)`——
   **已升为 D294 立项**（见 §七之二）。
3. `UpdateJoinConverter` 的 limit —— `UpdateStatement` 没有 `limit` 字段，是「能力缺失」不是「丢弃」。
4. `MdsConverter` / `QuerydslConverter` / `EasyQueryConverter` / `XbatisConverter` 的 `unknownMethods` —— 它们**不走 `QueryWrapperParser`**，是自有解析器，本就无此通道（已核实：`grep -c QueryWrapperParser` 三者均为 0 或仅注释引用）。但 **`XbatisConverter.parseConditions` 只取 `.conditions`、丢掉 `.unknownMethods`**（`:66-68`）是真实缺口，属本册 §三 同族——**并入 D290**（写集加 `XbatisConverter.kt`）。
5. `SqlPreviewService` 其它 12 处 `QueryWrapperParser(...).parse(...)` 的使用（`:404`, `:434`, `:1933` 等）—— 需逐个核实是否也是「只取部分字段」，**列为 D289 的排查清单**（若发现同类，一并修）。

### 侦察第二路登记、本册明确不做的（量大、属独立主题）

侦察第二路另列出十余处「自有解析器缺留痕通道」（EasyQuery `addJoin(null)` 静默、`setColumns` 失败翻转成全列更新、
MDS `where` 首列失败整条 WHERE 丢、Querydsl `set` 失败静默少列、Xbatis `empty/notEmpty` 删在 parser 之前等）。
这些**不是同一机制**（各 ORM 自有解析器、无 `unknownMethods` 通道），且量级远超本册，**另立任务**。
本册只收 D290 已定的 `XbatisConverter.parseConditions` 一处。

### 侦察第二路发现、但需另行确认的两条（记为下一轮候选）

- `groupByStr` / `orderByStr` 的**官方签名是 `(boolean condition, List<String>)`**，我方按「多字面量实参」解析 →
  布尔字面量 `true` 会被当列名，产出 `GROUP BY true` / `ORDER BY true ASC` 这类**合法但荒谬**的 SQL。
  已核实我方 `columnArgs` 只认 `Literal`（`QueryWrapperParser.kt:1204-1205`），布尔字面量确实是 `Literal`。
- `selectFilter(Class, Predicate)` 忽略首参 `Class`，一律按主表列过滤（`MpjLambdaConverter.kt:72-80` 未剔除，走 parser `:279-282`）。

---

## 九、实施记录






### 9.1 D291（子语句边界的 `unknownMethods` 与参数来源两道）

分支 `t-d291-substmt-boundary`，工作树 `mpvs-d291`。

#### 待验证前提的实测结论

| 号 | 结论 |
|---|---|
| V7 | **成立，但需分两档**。`SqlValue.Placeholder.fragment`（`WrapperConverter.kt:112-120`）只对**字符串拼接**非 null（`ExpressionEvaluator.fragmentOf`）。子查询里的普通运行时值（`eq(col, param)`）是**无 fragment 的 Placeholder**，每次渲染必产出 `?` 且来源是变量名——登记它才是对的（与 `Condition.Simple` 的既有口径一致）。子查询里的静态片段（`apply("a = " + x)`）经 `asSqlFragment` 自带来源，走 `Condition.Raw.params` 同一条路。两种形态都必须登记，不存在「登记错」的一档。 |
| V8 | **成立**。`MpjLambdaConverter.parseFrom` 全仓只有 `:140` 一处调用（`grep -rn "parseFrom(" src/` 另两处属 `MdsConverter` 的同名私有方法，无关联）。`SelectStatement.fromSubQuery` 除 converter 外只有 `SqlGenerator:152` 一个消费点；`grep -rn fromSubQuery` 全仓 6 处，sub-projects 下命中是 `engine-jar` 构建期机械投影（`build/generated/engine-src`），不随手工改。 |
| V9 | **成立**。`selectCollection` 的子查询由 `renderCollectionSubSelect`（`:994-1024`）纯字符串拼装：只出 `SELECT cols FROM table alias [LEFT JOIN (...) 孙表 ...]`，**没有 WHERE、没有占位符**，不需要 params 通道。它的同子表 `leftJoin` 的 ON 条件仍走 `parseJoin`，那条已由 D285 覆盖。 |

**与计划册 §四 的差异**：计划册把 `:635` 归在 `selectCollection`，实际那里是 **`parseJoin` 的子表 MConsumer 分支**（`leftJoin(Class, t -> ..., 左列, 右列)`），是独立的第五个入口，同样没传 sink、同样用 `generate`。本任务一并修了——否则「同族还有四处」这条本身不成立。

#### 改动清单

| 文件 | 位置 | 改动 |
|---|---|---|
| `converter/QueryWrapperParser.kt` | 构造参数（`unknownSink` 之后） | 新增 `silentFamily: WrapperType? = null`——子语句继承父家族的静默白名单 |
| 同上 | `isSilentMethod` | 家族判定改为 `silentFamily ?: chain.wrapperType` |
| 同上 | `subQueryCondition` | 传 `silentFamily`；`generate` → `generateWithParams`，`params = generated.unresolvedParams` |
| `converter/MpjLambdaConverter.kt` | `convert()` 主解析前 | 新增局部 `unknownSink: LinkedHashSet<String>`，主解析器与各子解析共用 |
| 同上 | `convert()` 的 `unknownMethods` 汇总 | `base.unknownMethods + joinFailures` → `unknownSink.toList() + joinFailures`——`base.unknownMethods` 是主链解析结束时的快照，子语句在那之后才写入 |
| 同上 | `parseUnion` | 增参 `unknownSink` / `silentFamily`，子解析器共享 |
| 同上 | `parseFrom` | 返回类型 `Pair<String,String>` → `FromSubQuery`；`generate` → `generateWithParams`；共享 sink + 家族 |
| 同上 | `parseSelectSub` | 增参 `unknownSink` / `silentFamily`；`generate` → `generateWithParams`；来源挂 `ColumnRef.rawParams` |
| 同上 | `parseJoin` 的子表 MConsumer 分支 | 共享 sink + 家族；`generate` → `generateWithParams`，来源挂 `JoinClause.rawParams` |
| `model/SelectStatement.kt` | 新增 `FromSubQuery`；`fromSubQuery` 改用 | 三元组（sql / outerAlias / params） |
| `sql/SqlGenerator.kt` | `generateSelect` 的 FROM 位 | 按序登记 `from.params` |

`selectCollection` 的内部子查询（`renderCollectionSubSelect`）**未改**——V9 已证无 WHERE 无参数。

#### A5 / A6 读数（`SubStatementBoundaryTest`，11 例）

改前（只加用例、源码未动）：**11 例 7 红**

```
A6_入口1_in子查询占位符按位置登记            expected:<[itemOrderId, status]> but was:<[status]>
A6_入口3_from子查询占位符按位置登记          expected:<[fromId, outerId]>    but was:<[outerId]>
A6_入口4_selectSub子查询占位符按位置登记     expected:<[subKey, outerId]>    but was:<[outerId]>
A5_入口2_union子查询的未识别方法并入父清单    实际=[]
A5_入口3_from子查询的未识别方法并入父清单     实际=[]
A5_入口4_selectSub子查询的未识别方法并入父清单  实际=[]
A5_父先收A子查询收B时两者都在且按出现顺序    expected:<[statusEq, byKeyword]> but was:<[statusEq]>
```

4 绿 = 入口 1 的 A5（D278 已修，作对照）+ 入口 2 的 A6（`union` 本来就用 `generateWithParams`）+ 两条反向守卫与结构渲染。

改后：**11 例 0 红**（`tests=11 failures=0 errors=0 skipped=0`）。

> 附带发现：改完主源码后首跑出现 2 例 `NoSuchMethodError: QueryWrapperParser.<init>(...Dialect, Set, int, DefaultConstructorMarker)`——`silentFamily` 追加进构造参数改变了 Kotlin 默认参数的合成构造器签名，增量编译没有重编既有测试字节码。让测试源码也重编一次即消失（不是产品缺陷，已写进测试类 KDoc 备查）。

#### 一处必要的行为收窄（主控须知）

`from` / `selectSub` / MConsumer 三处的子查询此前**拿不到父家族**（新建解析器实例，嵌套链在 `mpjSilentNamesFor` 落 `else -> null`）。共享 sink 之后若不一起传 `silentFamily`，子查询会立刻开始把 `selectAll` / `setAlias` 这类 MPJ 自有方法报成「无法解析」——把正常预览变成红字。所以「共享 sink」与「继承家族」必须同批落地，`A5_子链里的MPJ自有方法不得被误报` 就是钉这一条的守卫用例。

#### 反向验证（5 组，每组「摘掉 → 必红 → 恢复」）

每组摘除后只跑 `SubStatementBoundaryTest`，恢复后确认工作树回到提交态（`git diff --stat` 为空）。

| # | 摘掉什么 | 读数 |
|---|---|---|
| R1 | `convert()` 的 `unknownMethods` 汇总改回 `base.unknownMethods + joinFailures`（即 sink 快照） | **11 例 4 红**：A5 入口 2/3/4 + 父先收 A 子查询收 B 的顺序契约 |
| R2 | `subQueryCondition` 的 `Condition.Raw.params` 改成 `emptyList()` | **11 例 1 红**：A6 入口 1（`expected:<[itemOrderId, status]> but was:<[status]>`） |
| R3 | `parseFrom` 的 `FromSubQuery.params` 改成 `emptyList()` | **11 例 1 红**：A6 入口 3（`expected:<[fromId, outerId]> but was:<[outerId]>`） |
| R4 | `parseSelectSub` 的 `ColumnRef.rawParams` 改成 `emptyList()` | **11 例 1 红**：A6 入口 4（`expected:<[subKey, outerId]> but was:<[outerId]>`） |
| R5 | 子解析的 `silentFamily` 改成 `null`（仍共享 sink） | **11 例 1 红**：`A5_子链里的MPJ自有方法不得被误报`——证明「只共享 sink 不继承家族」会把 `selectAll` 报成未知方法 |

R1 一次红 4 例说明 sink 汇总点是三个 MPJ 入口的**共同**咽喉；R2~R4 各红 1 例说明四条参数通道彼此独立，没有一处修复能顶替另一处。

#### 回归读数（受影响的既有定向 8 类）

`MpjFillConverterTest` 12 + `MpjJoinExtConverterTest` 21 + `QueryWrapperParserSubQueryUnknownSinkTest` 4 + `UnknownMethodsParseFailureTest` 11 + `UnknownMethodsSilentByFamilyTest` 11 + `UnknownMethodsStructuralBranchTest` 23 + `UnknownMethodsWriteChainTest` 7 + `SubStatementBoundaryTest` 11 = **100 例 0 红**。

`MpjJoinExtConverterTest` 的 `mpjJoin_from子查询主表`（逐字断言 `FROM (SELECT ...) t`）与 `SqlPreviewServiceOfficialApiTest` 的 union/selectSub 产物断言都没受影响——`generate` → `generateWithParams` 只多收集来源，不改文本。

> 本地增量编译陷阱（已踩并记录）：本次给 `QueryWrapperParser` 构造尾部追加了默认参数，Kotlin 的合成构造器签名随之改变，而 Gradle 增量编译在「只改主源码」时可能不重编既有测试字节码——表现为十几/几十例 `NoSuchMethodError: QueryWrapperParser.<init>(...)`，看起来像大面积回归。判据是**错误类型恒为 `NoSuchMethodError` 且全部指向构造器**；处置是删掉 `build/classes/kotlin/test` 让测试重编，不要按真实回归排查。CI 全新建不受影响。

（各子任务回填）

### 9.2 D292：条件族 `return null` 的两档语义

#### 9.2.1 计划前提的更正（三处，主控侦察 + 本任务实测）

**更正 1：`in` 空集合「语义反向」不成立（原 A 档头号风险，降级为不处理）**

计划原文说 `inList` 的 `:693 values.isEmpty()` 返回 null = 条件消失（命中全部行），而 MP 产
`col IN ()`（命中零行），**语义反向**。实测：**Java 真实源码走不到那一行**。
`in(col, List.of())` / `in(col, emptyListVar)` 经 `ArgResolver.resolveMethodCallArg` →
`resolveValueArg` → `ExpressionEvaluator` 变成 `ValueArg(Placeholder("List.of()"))` ——
`inList` 的 `call.args.drop(1).mapNotNull { argAsValue(it) }` 拿到**一个非空值**，
渲染 `col IN (?)`。`:693` 早退只在手工夹具 `WrapperCall("in", listOf(ColumnArg))` 这种
「只有一个实参」的形态命中。

→ **不实现 `IN ()` 渲染，也不改 `inList` 早退**。用例
`B_in真实源码形态渲染为IN占位符` 钉住现状（渲染 `status IN (?)`、不留痕）。

**更正 2：留痕不会与 `orPending` 纠缠（原 §9.2 的划界理由不成立）**

`addConditionFlagged` 在 `condition == null` 时 `return orPending` —— 只是**不消费**
orPending，没有别的状态机副作用。真正的硬约束是**留痕方式**：
- 走 `unknownMethodNames` 名字池（`noteParseFailure`）→ 完全不碰 orPending ✅
- 往 `conditions` 插占位 `Condition` → `addCondition` 会消费 orPending，把 `(a OR c)`
  改写成 `(a OR <占位> OR c)` ❌

→ 修法一律走名字池。V11 护栏用例保留，作用从「防止无法实现」变成「防止实现时误伤」。

**更正 3：A9 的正确断言是「拒绝态」而不是「仍有预览」**

计划原文 A9 要求「`eq(badCol, x)` 单条件失败 → 仍有预览」。这与
`SqlPreviewService.kt:452-492` 的**零条件拒绝闸**冲突：判据是「`conditions.isEmpty()` 且
`unknownMethods.isNotEmpty()`」，唯一条件失败必然进拒绝态。

拒绝态本身是**正确**的——产出 `SELECT 全列 FROM 表`（无 WHERE）才是 R10 实测的静默错误 SQL。
所以 A9 改为两条断言（`ConditionDropRefusalGateTest`）：
1. 唯一条件失败 → 拒绝产出，且**拒绝理由点名失败的方法名**（留痕的价值就在这句里）；
2. 失败条件旁边还有有效条件 → 照常产出预览 + 面板红字（不能把「少一条 WHERE」升级成
   「完全无预览」）。

#### 9.2.2 修法

新增两个留痕函数（`QueryWrapperParser.kt`）：

| 函数 | 位置 | 用途 |
|---|---|---|
| `noteDroppedCondition(call)` | 与 `noteParseFailure` 同区 | 条件族 A 档留痕（只记名字，不碰 orPending） |
| `noteAndNull(call)` | 同上 | `?: return noteAndNull(call)` 单行形态（留痕 + 返回 null） |

接入点（**A 档**，实测行号）：

| 函数 / 分支 | `QueryWrapperParser.kt` 行 | 触发形态 |
|---|---|---|
| `when` 的 `setEntity` | `:323` | 实体表无列 → 展开零条 |
| `when` 的 `apply` / `applyFunc` / `exists` / `notExists` | `:360` / `:365` / `:370` / `:375` | 返回 null（纯运行期片段 / `%s` 数不足） |
| `when` 的 `func` | `:483` / `:490` / `:496` | 布尔重载体内全失败 / 无重载体内有调用但全失败 / 首参不是 lambda |
| `simple` | `:618` / `:629` | 首参不是列 / 右值不是值 |
| `eqOrIsNull` | `:643` / `:644` | 列或值不可还原 |
| `parseAllEq` | `:664` / `:679` | 无 `MapArg` / 展开零条 |
| `like` | `:726` / `:727` | 列或值不可还原（六支共用） |
| `inList` | `:734` | **列**不可还原（`values.isEmpty()` 保持原样，见更正 1） |
| `between` | `:751` / `:752` / `:753` | 列或任一端点不可还原 |
| `inSql` | `:760` / `:762` | 列或片段不可还原 |
| `compareSql` | `:770` / `:771` | 列或片段不可还原（五支共用） |
| `parseNot` | `:778` / `:782` | 首参不是 lambda / 体内有调用但全失败 |
| `unary` | `:789` | 列不可还原 |
| `parseGroup` | `:801` / `:806` | 首参不是 lambda / 体内有调用但全失败 |

（`or(带参)` 走 `parseGroupFlagged` → `parseGroup`，失败时由 `parseGroup` 自己留痕，`when` 分支
`:456` 的 `if (group != null)` 无需另加，避免同一次失败报两遍。）

**B 档（明确不动，断言不留痕）**：

| 形态 | 理由 |
|---|---|
| `and/or/nested/not/func` 体内**零调用**（`and(w -> {})`） | MP 自身会拼出非法 `AND ()`，省略更安全；合法空语义 |
| `apply("")` | 返回 `Condition.Raw("")`（非 null），生成层空串剔除 |
| `in/notIn` 的空集合早退 | 真实源码走不到（更正 1）；MP 的 `IN ()` 在多数方言是语法错 |
| `selectFilter` 过滤出零列 | 上一册 §9.1 已论证：`select(i -> false)` 语义 |
| `allEq(变量 Map)` | `Condition.Raw("<Map 等值条件: ...>")`，有意为之的近似 |

**A/B 分界判据**：同一分支（`and`/`not`/`parseGroup`）按 `nested.chain.calls.isEmpty()` 分档 ——
零调用 = B 档，有调用但全失败 = A 档。这条由 `AB分界_同一分支按体内有无调用分档` 用例钉住。

#### 9.2.3 读数

| 项 | 读数 |
|---|---|
| 改前 `ConditionNullSemanticsTest`（新用例，基线源码） | **52 例 / 37 红** |
| 改后 `ConditionNullSemanticsTest` | **52 例 / 0 红** |
| 改后 `ConditionDropRefusalGateTest`（A9 三档，PSI 环境） | **3 例 / 0 红** |
| 定向面回归（`converter.*` 全包，含既有 11 个 unknownMethods 契约类） | **45 类 / 784 例 / 0 红** |

改前 37 红里 15 绿的部分正是 B 档守卫（`and(w -> {})` 不留痕、`apply("")` 不留痕、
`in` 空集合不留痕、`selectFilter` 零列不留痕、全部正常条件不留痕）——它们**改前就该绿**，
证明这些形态本来就没有缺口，不会被任何留痕改动误伤。

#### 9.2.4 反向验证（摘掉必红，逐组读数）

每组只摘对应分支的 `noteDroppedCondition` / `noteAndNull` 调用，保留函数本体与其他分支，
复跑 `ConditionNullSemanticsTest`（52 例）：

| 摘掉的部分 | 复跑读数 | 红掉的用例 |
|---|---|---|
| `apply` / `applyFunc` / `exists` / `notExists` 四支（`:360`–`:375`） | **52 例 / 5 红** | apply 纯运行期片段、apply 带布尔前缀、exists、notExists、applyFunc 列数不足 |
| `simple` 的列位 + 值位（`:618` / `:629`）+ `parseNot`/`parseGroup` 的体内全失败（`:782` / `:806`） | **52 例 / 12 红** | simple 列不可还原、simple 值不可还原、六个比较符、退出族、and/not/or 体内全失败、AB 分界、同池去重、留痕不改渲染、两条 V11 护栏 |
| `setEntity`（`:323`）+ `inSql`（`:762`）/ `compareSql`（`:771`）片段位 | **52 例 / 4 红** | inSql、notInSql、compareSql 五支、setEntity 实体表无列 |

三组互不掩盖（`apply` 族 5 红、`simple`+`group` 12 红、`setEntity`+`片段位` 4 红，
红集不重叠）。恢复全部修复后 **52 例 / 0 红**，定向面 **784 例 / 0 红**。

#### 9.2.5 已知遗留

1. **去重粒度仍是方法名**：`unknownMethodNames` 是 `LinkedHashSet`，同一条链上两个 `eq`
   都失败只留一条 `eq`。主控给的加分项（参照 `WrapperConverter.joinFailureLabel` 带实参摘要的
   变体）本轮**未做**——条件族 20 余处调用点全要换 label 形态，且既有
   `UnknownMethodsParseFailureTest` 的精确等值断言（`listOf("last")`）会被 `last(...)` 形态
   一并打破。建议另立任务统一改族（join 已带摘要、条件族不带摘要，两条口径迟早要收敛）。
2. **`in/notIn` 空集合的真实语义差仍在**：真实源码 `in(col, emptyListVar)` 渲染 `IN (?)`，
   与 MP 运行期的 `IN ()`（命中零行）不同。本任务按主控侦察结论**不改**——这已经不是
   「静默丢弃」，而是「参数运行期才定」，属 M2 参数替换范畴的既有近似，不在本册划界内。
3. **`579` 的 OR 分组改写是既有口径**：`eq(a).or().eq(bad).eq(c)` 产 `(a OR c)`，
   MP 运行时是 `a OR b AND c`。本任务只钉住「不因留痕改动而恶化」（V11 三条护栏），
   语义对齐 MP 属另一条缺口（「OR 分组在条件缺失时的降级语义」），建议另立。

### 9.3 D293（主控亲做）：`first`/`comment` 的 `let` 无 else + 多次 `last()` 取错那一条

**分支** `t-d293-lastrend-firstfirst` / **工作树** `mpvs-d293`。

#### 9.3.1 缺口 5：`first` / `comment` 纯运行期片段静默丢失

`QueryWrapperParser.kt:414-418` 原写法：

```kotlin
"first" -> call.args.firstOrNull().asSqlFragment()?.let { rawFirst = it.text; ... }
"comment" -> comment = call.args.firstOrNull().asSqlFragment()?.text
```

`asSqlFragment()` 对「`ValueArg(Placeholder)` 且 `fragment == null`」返回 null → `let` 块不执行 →
整条丢失，且分支被命中了所以也不进 `unknownMethods`。

**修法**：`first` 改成显式 `if (fragment == null) noteParseFailure(call) else {...}`；
`comment` 结构保持 `?.text`（注释丢失无害，留痕会变噪音红字），KDoc 写明理由。

#### 9.3.2 缺口 6：多次 `last()` 取第一条（MP 是覆盖语义）

`LambdaUpdateConverter.kt:50` 与 `UpdateJoinConverter.kt:89` 原写法 `.firstOrNull { !it.text.startsWith("limit") }`。

MP 源码实证（`mybatis-plus-core-3.5.17-sources.jar` 的 `AbstractWrapper.java:264-269`）：

```java
public Children last(boolean condition, String lastSql) {
    if (condition) { this.lastSql.setStringValue(StringPool.SPACE + lastSql); }
    return typedThis;
}
```

`setStringValue` 是**覆盖语义**——多次 `last()` 只有**最后一次**生效。

→ 我方 `firstOrNull` 取**第一条**：链上写两次 `last(...)` 时，预览渲染的是用户实际**不执行**的那条条件。
**不是「少渲染」而是「渲染错内容」**，面板上看完全正常，比丢弃更难察觉。

**修法**：`firstOrNull` → `lastOrNull`（两处，L117 要求同源）。

#### 9.3.3 双向验证读数

| 阶段 | 命令 | 读数 |
|---|---|---|
| 改前（`git stash` 掉生产代码修复，测试留存） | `--tests LastCallOverwriteSemanticsTest --tests FirstCommentFragmentLossTest` | 8 例 / **3 红**（`多次last取最后一条` / `UpdateJoin同样取最后一条` / `first纯运行期片段丢失必须留痕`）——红的三条恰好是预判的缺口 |
| 改后（恢复修复） | 同命令 + `EdgeCaseTest` + `UnknownMethodsParseFailureTest` 回归 | **24 例 / 0 红**（`LastCall` 4 + `FirstComment` 4 + `EdgeCase` 5 + `UnknownMethodsParseFailure` 11） |

改前红的诊断价值：3 红恰好对应 3 个断言，说明用例**真的测到了缺口**，不是靠改后绿自证。

#### 9.3.4 反向验证（逐条摘掉修复，确认各自独立变红）

| # | 摘掉什么 | 改后读数 | 摘掉后读数 |
|---|---|---|---|
| 1 | `LambdaUpdateConverter` 的 `lastOrNull` → `firstOrNull` | 4 例 0 红 | 4 例 **1 红**（`多次last取最后一条`） |
| 2 | `UpdateJoinConverter` 的 `lastOrNull` → `firstOrNull` | 4 例 0 红 | 4 例 **1 红**（`UpdateJoin同样取最后一条`，实际值 `AND a = 1`——正是取第一条的错误行为） |
| 3 | `first` 分支的 `noteParseFailure(call)` | 4 例 0 红 | 4 例 **1 红**（`first纯运行期片段丢失必须留痕`） |

三处修复各自独立，互不掩盖。摘掉哪一条，对应的那一条用例如期变红。

#### 9.3.5 未做（明确划界）

- **`limit` 与非 `limit` 混合链**（`last("limit 10")` + `last("AND x = 1")`）：MP 只有一个 `lastSql` 槽，
  最终只剩后者（LIMIT 也丢）。我方把两条分开渲染（limit 走 `parseLimit`、非 limit 走 `rawTail`），
  **也偏离 MP**。但这条牵涉「照抄覆盖语义 vs 保留增强行为」的产品决策，见 §三 V13，本任务不做。
- **删除族的多次 `last`**：`DeleteStatement` 无 `rawTail` 字段，非 limit 的 last 由 D278 缺口 E 留痕；
  多次调用在删除族的行为未审定，见 §三 V14。

（D289 / D290 / D291 / D292 由各子任务回填）

### 9.4 D289 实施记录（语句搬运丢失：count 分支 + 实体更新分支）

#### 9.4.1 三个待验证前提的实测结论

| 号 | 计划册写的假设 | 实测结论 | 证据 |
|---|---|---|---|
| **V1** | `parseQueryLike` 返回的 `base` 里 11 个字段确实已被正确填充（converter 侧没问题，只是构造点没搬） | **成立**。`QueryWrapperParser.parseInternal` 的 `SelectStatement(...)` 构造（`QueryWrapperParser.kt:473-486`）显式填 `distinct` / `groupBy` / `having` / `orderBy` / `limit` / `rawFirst` / `rawFirstParams` / `comment`；`MpjLambdaConverter.convert` 的 `base.copy(...)`（`MpjLambdaConverter.kt:150-164`）再补 `joins` / `unions` / `fromSubQuery` / `rawAround` / `rawAroundParams` / `fillClauses`。**没有一个是 converter 侧的空值**。 | 源码逐字段核对 + 改前红读数里 SQL 文本本身证明（例如 groupBy 用例改前产出 `SELECT COUNT(*) FROM order_entity WHERE station_id = 1001`，而同一个 `base` 在不走 count 分支时能正常渲染 `GROUP BY status`） |
| **V2** | `countConsumed` 与 `pageLimit` 不会同时成立；`last("limit 10")` + `count()` 时 `base.limit` 是否非空 | **前半成立，后半推翻，但结论是「该透传」**。①`pageLimit` 与 count 不共存：`preview` 里 `applyPageLimit` 对 `countConsumed || existsConsumed` 直接跳过（`SqlPreviewService.kt` 的 `pagedStatement` 分支）。②`base.limit` **会**非空：`last("limit 10")` 经 `QueryWrapperParser.parseLimit` 落进 `SelectStatement.limit`。③关键：MP 的 `SELECT_COUNT` 模板是 `... + sqlWhereEntityWrapper + ...`，而 `sqlWhereEntityWrapper` 拼的是 `${ew.sqlSegment}`，`AbstractWrapper.getSqlSegment() = expression.getSqlSegment() + lastSql` → **LIMIT 真的会出现在 MP 的 COUNT SQL 末尾**（MySQL 语义：LIMIT 只限行数、不影响计数）。所以 `base.copy` 带上的 LIMIT 是对齐 MP 的**正确行为**，不是需要 `limit = null` 的缺陷。 | `mybatis-plus-core:3.5.17` 源码（`injector/AbstractMethod.sqlWhereEntityWrapper`、`conditions/AbstractWrapper.getSqlSegment`、`conditions/segments/MergeSegments.getSqlSegment`）；行为由 `testCountPreservesLastLimitTail` 钉住 |
| **V3** | 实体更新分支为什么绕开 converter？修法是否应是 `converter 产物.copy(sets=...)` | **绕开是必要的，但旧实现顺带丢了字段**。`update(entity, wrapper)` 的 SET 来源是**实体实参的字段**（哪个实体变量、非主键列有哪些），这层上下文 converter 拿不到——它的入参只有 chain 与 TableInfo。所以「从实体造 SET」必须在 UI 分支做。**正确形态 = 先取 converter 产物，再只覆盖 `sets`**。另外发现计划册未提的分叉：实体更新的 wrapper 也可以是**查询族**（`update(entity, lambdaQuery()...)`，MP 的 `IService.update(T, Wrapper<T>)` 形参就是 `Wrapper<T>`），此时 converter 产出的是 `SelectStatement`（没有 `rawTail` 字段），必须走共享判据取尾缀。 | 源码（`SqlPreviewService.kt` 分支改造前后）+ `testEntityUpdateQueryWrapperPreservesRawTail` 用例（改前红、改后绿） |

#### 9.4.2 修改清单

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/.../converter/WrapperConverter.kt` | 新增 `internal fun rawTailFragment(chain): SqlFragment?` + `internal const val RAW_TAIL_METHOD`——把「从链上取 `last` 的非 LIMIT 尾缀」这条判据收成一个函数。此前 `LambdaUpdateConverter` 与 `UpdateJoinConverter` 各有一份逐字相同的副本，而 `SqlPreviewService` 的实体更新分支**完全没有**（L117：同语义规则的副本必须同源）。 |
| `src/main/kotlin/.../converter/LambdaUpdateConverter.kt:45-50` | 改用 `rawTailFragment(chain)`。 |
| `src/main/kotlin/.../converter/UpdateJoinConverter.kt:84-89` | 改用 `rawTailFragment(chain)`。 |
| `src/main/kotlin/.../ui/SqlPreviewService.kt` count 分支（约 `:381-392`） | 重建 `SelectStatement(...)` → `asCountStatement(parseQueryLike(...))`，即 `base.copy(selectColumns = [COUNT(*)])`。13 个丢字段全部继承。 |
| `src/main/kotlin/.../ui/SqlPreviewService.kt` 实体更新分支（约 `:421-469`） | 先 `ConverterRegistry.convert(...)`；写族产物 `UpdateStatement` → `.copy(sets = sets)`（`rawTail`/`tableAlias`/`joins`/`unparsedSets`/`rawTailParams` 全继承）；查询族产物 `SelectStatement` → 显式搬 `conditions`/`unknownMethods` + 尾缀走 `rawTailFragment`。 |
| `src/main/kotlin/.../ui/SqlPreviewService.kt` 新增 `asCountStatement` | 纯函数，把 COUNT 变换与「为什么是 copy 不是重建」的理由写在 KDoc 里；同时可脱离 PSI 直接断言 13 个字段的透传。 |
| `src/test/kotlin/.../ui/CountBranchFieldPassthroughTest.kt`（新，11 例） | A1 六项（groupBy/having/distinct/unions/fromSubQuery/orderBy）+ limit 透传 + 全字段模型层断言；A2 两项（实体更新 rawTail / 查询族 wrapper rawTail）+ 一条反向保护。 |

#### 9.4.3 读数（改前红 / 改后绿）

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

#### 9.4.4 排查清单（§八.5）结论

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

#### 9.4.5 反向验证（摘掉必红，逐组读数）

| 组 | 摘掉的修复 | 复跑读数 | 红掉的用例 |
|---|---|---|---|
| 1 | **两处全摘**：count 分支恢复成旧的重建写法（只搬 6 个字段）+ 实体更新恢复成 `UpdateStatement(table, sets, conditions)` | **11 例 / 9 红** | count 六项（groupBy / having / distinct / unions / fromSubQuery / orderBy）+ limit + 实体更新两条 |
| 2 | **只摘实体更新**（count 分支保留 `asCountStatement`） | **11 例 / 2 红** | `testEntityUpdatePreservesRawTail`、`testEntityUpdateQueryWrapperPreservesRawTail` |
| 3 | 全部恢复 | **11 例 / 0 红** | — |

组 1 里两个绿是**设计使然**，不是漏网：

- `testEntityUpdatePreservesUnparsedEntitySetsNotPolluted`：反向保护用例（断言实体 SET 列不被污染），它与被摘掉的字段无关，两版都该绿——它的价值就是「修复不能把别的东西弄坏」；
- `testCountPreservesAllNonSelectFields`：直调 `asCountStatement` 纯函数，不经 `preview` 的分支 `when`，所以摘掉分支内部的换行不会让它红。这条覆盖的是「字段透传」本身；「分支确实调用了这个函数」由其余 PSI 用例负责——两组分工不重叠。

组 2 是关键隔离组：它证明 **count 修复不会掩盖实体更新修复**（只摘实体更新时，count 六项全绿、实体更新两条全红）。反向组 1 与组 2 合起来，两处修复各自都有独立的「摘掉必红」读数。

### 9.5 D290（`t-d290-structural-fail`）

**完成**：converter 里五个结构方法的解析失败全部留痕，`XbatisConverter` 的 DELETE / UPDATE 条件解析补上未识别方法名。新增 `converter/StructuralMethodFailVisibleTest`（14 例）。

#### 待验证前提实测结论

| 号 | 结论 | 证据 |
|---|---|---|
| **V4** | **部分推翻计划册假设**。五个方法里只有 `fill` 有一档合法空语义（第 4 参 `false` → 该次已禁用，`Fill` 接口 6 个重载全是 `addFill` 委托，1.5.9 javap 实证）；但 `around` **也有**——`Join.around(boolean condition, String firstSql, String lastSql)` 在 1.5.9 接口里是**抽象方法**（`around(String,String)` 是 `default` 转调 `around(true,...)`），condition=false 时内部 `first(condition)`/`last(condition)` 都不执行（`JoinAbstractWrapper.java:439-443`）。**实施时补了这处守卫**，计划册原文没点出。`union`/`unionAll`/`from`/`selectCollection` 四个方法的 `null` 确实都只代表失败。 | `javap -p com.github.yulichang.wrapper.interfaces.Join` / `Fill`（1.5.9）；`1.5.8-sources` 的 `JoinAbstractWrapper.java:439` |
| **V5** | **已核实，剔除足够但不完整**。free 形态确实是结果映射标记（`QueryLabel.java:108-121` 的 `selectCollection(SFunction dtoField, MFunction<MybatisLabelFree.Builder>)` 只 `addLabel`、不产 SQL），不应留痕。但原代码的剔除判据（`args[0] is ColumnArg or AliasArg`）与失败留痕不该是**两份独立判断**——抽成 `isFreeFormCollection` 后收集侧与留痕侧共用一处（L117）。 | 同上 javap；`WrapperConverterProjectScopeTest` 的 free 形态既有用例 |
| **V6** | **不变红，既有用例只钉结构字段**。`MpjFillConverterTest` 的「容错返回 null」三例只断言 `fillClauses == null`，`MpjJoinExtConverterTest` 的 selectCollection 各例只断言 SQL 文本，都没有断言 `unknownMethods` 为空。V6 的担心不成立，但也说明**没人钉住「哪些 null 不该留痕」**——新类补了三条守卫（free 形态 / `fill(...,false)` / `around(false,...)`）。 | 六个既有测试类 92 例全绿 |

⚠ **额外发现的边界（本册发现，实施时一并处理）**：`union(Class, boolean brackets, Consumer)` 的布尔是**括号开关**（`MPJLambdaWrapper.java:274`），false 只表示「不加括号」、UNION 照常拼接。所以「首参 false 字面量即跳过」这条判据**不能泛用到 union**，只适用于 join / around / fill。新类用 `结构方法_union的brackets布尔不是条件前缀_但该形态未支持仍留痕` 钉住：本 converter 目前只认 2 参 union 形态，3 参 brackets 形态解析不出 → 正确行为是**留痕**（真实缺失），而不是静默当空语义。

#### 改动清单

| 文件 | 改动 |
|---|---|
| `converter/WrapperConverter.kt:151-190` | `joinFailureLabel` → **`callSummaryLabel`**（入参泛化为任意结构方法调用）；`isSkippedJoin` → **`isSkippedByConditionFlag`**（与 join 名族解耦）；新增最底层判据 `isFalseLiteral`，join/around/fill 三处共用（L117 单源）；`joinArgLabel` → `callArgLabel` |
| `converter/MpjLambdaConverter.kt:114-202` | `joinFailures` → **`parseFailures`**；五处失败分支各加一条留痕（`selectCollection` / `union`+`unionAll` / `from` / `around` / `fill`）；`around` 补 `around(false, ...)` 守卫（**恰好三参**才判，避免 `around("false", ...)` 片段被吞）；新增 `isFreeFormCollection`（收集侧与留痕侧同源）、`isFillDisabledByCondition` |
| `converter/XbatisConverter.kt:57-78,146-157` | `parseConditions` 返回**完整 `SelectStatement`** 而不是 `List<Condition>`；`deleteConsumed` 分支与 `updateStatement` 都带出 `unknownMethods` |
| `converter/MpjQueryConverter.kt:73,78`、`UpdateJoinConverter.kt:67,69`、`DeleteJoinConverter.kt:52,54` | 跟随改名（`callSummaryLabel` / `isSkippedByConditionFlag`），行为不变 |
| `test/.../converter/StructuralMethodFailVisibleTest.kt` | 新增 14 例：A3 五个方法各一例、A4 三条合法跳过守卫 + 两条反向守卫（字符串 `"false"` / union brackets）、成功态零留痕反向守卫、Xbatis DELETE + UPDATE 各一例 |

#### 读数

**改前红**（`git stash push -- src/main/kotlin` 后跑，只留新测试）：`tests 14 failures 8`。
失败项＝五个结构方法 + `union` brackets 形态 + Xbatis DELETE + Xbatis UPDATE，报错形态一律 `实际=[]`；三条守卫（free / fill-condition-false / 成功态）通过。

**改后绿**：`tests 14 failures 0 errors 0`。

**V6 回归**：`MpjFillConverterTest 12` + `MpjJoinExtConverterTest 21` + `UpdateDeleteMpjConverterTest 32` + `UnknownMethodsSilentByFamilyTest 11` + `SweepInteractionProbeTest 3` + `MpjQueryJoinFamilyTest 13` = **92 例全绿**；再叠加预览层三个受 V4/V5 改动影响的类（`SqlFragmentConcatTest 24` 覆盖 around/union 片段、`SqlPreviewServiceOfficialApiTest 21` 覆盖 union/selectSub、`SqlPreviewServiceUpdateTest 10` 覆盖 selectCollection）与 parser 两族（`QueryWrapperParserTest 30` + `UnknownMethodsParseFailureTest 11`），**合计 202 例 0 失败**。

**反向验证（两轮，共 10 组）**：

| 轮次 | 摘掉什么 | 读数 |
|---|---|---|
| 一 | **八处留痕收集点全部摘掉**（五个结构方法 + join 原有那条 + Xbatis DELETE/UPDATE 的 `unknownMethods` 实参） | `tests 14 failures 9`：五个结构方法、union brackets、Xbatis 两条全红（`实际=[]`）；三条守卫与成功态仍绿 |
| 二 | **两处「合法空语义」守卫分别摘掉**（`isFreeFormCollection` 的 continue、`around` 的三参 false 判断） | `tests 14 failures 2`：`selectCollection_free形态`→`留痕就是误报：[selectCollection(…, …)]`；`around条件前缀false`→`rawAround expected null, but was:<false>`（片段被当条件前缀吞掉，产物直接错） |

**结论**：每个留痕点都有独立用例钉住（摘掉必红），两处守卫也各有用例（摘掉必红）——留痕与误报两个方向都被钉住，不存在「加了但没人验」或「守了但没人验」的格子。

#### 行为变更说明（对 V6 的正面回答）

既有用例没变红，但**面板行为确实变了**：`union` / `from` / `around` / `fill` / `selectCollection` 解析失败时，预览面板从此会多一行「⚠ [预览] 有 N 个链方法无法静态解析」。这是本册的目的（此前是零提示），不是回归；`CHANGELOG.md` 的 `[Unreleased]` 已按用户可感改动记一条。

### 9.6 D294（主控亲做）：白名单放行但 converter 没实现——`selectAll` 与 `fill(Class, …)`

**分支** `t-d294-selectall-fill` / **工作树** `mpvs-d294`。

#### 9.6.1 缺口 A：`selectAll` 在 MPJ 两个白名单里，两个 converter 都没实现

**关键取证**（推翻白名单注释的既有理由）：注释写「`selectAll` 语义为『全列』，parser 落 else 正确」。
MPJ 官方源码实证这不是事实（`mybatis-plus-join-core-1.5.8-sources.jar`）：

```java
// query/MPJQueryWrapper.java:243-251
public final MPJQueryWrapper<T> selectAll(Class<?> clazz, String as) {
    TableInfo info = TableHelper.getAssert(clazz);
    if (adapter.mpjHasPK(info)) { selectColumns.add(as + DOT + info.getKeySqlSelect()); }
    selectColumns.addAll(info.getFieldList().stream()
        .map(i -> as + DOT + i.getSqlSelect()).collect(toList()));
}
```

**且 `selectAll()` 无参重载根本不存在**（`MPJQueryWrapper.java` 只有 :232 / :243 两个重载）——
所以「无参 = 全列」这个前提也是错的，是我方臆造的约定。

| 写法 | MPJ 真实产出 | 改前我方 |
|---|---|---|
| `selectAll(Address.class, "a")` | `SELECT a.id, a.user_id, a.city` | `SELECT 主表全列` |
| `selectAll(User.class, "u")` | `SELECT u.id, u.user_name` | `SELECT 主表全列` |

**修法**：
- `WrapperConverter.kt` 新增 `expandSelectAll(call, mainTable, mainAlias)`——**单一实现，两处 converter 共用**
  （L117：两处语义逐字相同，复制必然漂移）。第一参取 `EntityRefArg.tableInfo`，第二参取别名字面量，缺省用主表别名。
- `MpjQueryConverter` / `MpjLambdaQueryConverter` 各自接入；解析不出实体时进 `unknownMethods`。
- **两处白名单移除 `"selectAll"`**——既然实现了就不该再靠白名单兜（D278 缺口 D 的判据本来就是
  「converter 真有处理实现才放行」，此前是错误的放行）。

#### 9.6.2 缺口 B：`fill(…, Class, …)` 撞 `parseFill` 的 `ValueArg → return null` 早退

MPJ `Fill.java` 6 个重载里有 2 个把「关联表类」作为**第二参 `Class` 字面量**传入。
PSI 层解析为 `EntityRefArg`，但 `parseFill` 的 `when` 只有 `ColumnArg` / `ValueArg` / `else` 三支，
`EntityRefArg` 落 `else → return null` → `fillCalls.mapNotNull{}.ifEmpty{null}` → **整段填充静默消失**。

**修法**：`parseFill` 加 `is WrapperArg.EntityRefArg ->` 分支（直接取 PSI 已解析好的 `tableInfo`），
第 3 参作 IN 条件列；实体无列时 `return null` 并留痕（与 join 失败共用同一池）。

#### 9.6.3 ⚠ 回归抓到的自伤（重要）

第一版在 `MpjLambdaQueryConverter` 里给 `selectAll` 加了**提前 `return`**——而 `selectAll` 与 `selectIgnore`
在 MPJ 里**可同时出现**（先展开全部再剔除部分）。提前 return 让 `selectIgnore` 整条跳过，
`mpjLambdaQuery_selectIgnore从全列剔除lambda列` 变红（738 例回归里唯一的 1 红）。

这正是本轮主题的又一个实例：**新增分支用提前 return，会让后续分支的组合语义静默失效**。
修法：改成串行——先 `withSelectAll` 合并列，再在它上面跑 `selectIgnore` 剔除。

#### 9.6.4 双向 + 反向验证读数

| 阶段 | 读数 |
|---|---|
| 改前（仅加用例，生产代码未动） | 6 例 / **3 红**（两条 `selectAll` 按实体展开 + 无参留痕） |
| 改后 | 6 例 / **0 红** |
| 回归（`converter.*` 全包 45 类） | **738 例 / 0 红**（含上述自伤修复） |
| 反向 1：`expandSelectAll` 恒返回 null | 6 例 / **2 红**（字符串版 + lambda 版各自精确变红） |
| 反向 2：`parseFill` 摘掉 `EntityRefArg` 分支 | 6 例 / **1 红**（`fill带实体类字面量`） |

反向 1 第一次跑**没变红**——探针打在 `MpjQueryConverter`（字符串版）上，而 `MpjLambdaQueryConverter`
是另一份实现。改成打共享的 `expandSelectAll` 才两个入口一起红。这说明「把实现收敛到单一函数」
不仅防漂移，也让反向验证能一次覆盖全入口。

#### 9.6.5 未做（明确划界）

- `selectAll(Class, String as)` 的 `as` 为**运行期变量**时回落主表别名且不留痕——别名只影响列前缀、
  不影响列集合，属可静态判断的近似，记此备查。
- 侦察第二路登记的 `groupByStr` / `orderByStr` 官方 `(boolean, List<String>)` 签名不匹配、
  `selectFilter(Class, Predicate)` 忽略首参 Class——**另立任务**（§八 已登记）。

（D289 / D290 / D291 / D292 / D293 由各子任务回填）

