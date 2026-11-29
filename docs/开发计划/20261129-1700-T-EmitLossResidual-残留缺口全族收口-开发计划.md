# T-EmitLossResidual 残留缺口全族收口（开发计划）

- **立项日期**：2026-11-29
- **基线**：master `1e5e500cd`（含 D273「查看计划树」合入）
- **上游**：T-EmitLossSweep（D289~D294，已合 master `0cf396609`、CI run 46231437428 8/8 绿）
- **编号声明**：本册新占 **D295 ~ D302**（D295 起，全仓此前最大为 D294，已实测无占用）。
  计划册「下一全新 Dxxx」是预订指针不是占用，实际使用以本册为准。

## 〇、本册要解决的问题

上一轮 T-EmitLossSweep 收口时登记了一批「明确不做、另立」的残留。用户本轮要求**全部做掉**。
残留分三类，机制完全不同，不能混在一个修法里：

1. **API 签名对不上**（看到的调用形态与官方不一致）——`groupByStr` / `orderByStr` 系列。
2. **单点解析语义错**（名字认得、也产出了，但产出的是错东西）——`selectFilter(Class)`、
   `last` 多次调用覆盖语义、删除族 `last` 渲染缺失。
3. **留痕通道整体缺失**（自有解析器家族完全没有 `unknownMethods` 通路）——EasyQuery / Querydsl /
   Mds / Xbatis 四家 + JPA 族。

## 一、侦察结论（2026-11-29，实测为主）

> 上一轮教训：4 处计划前提被实测推翻。本册每条先证伪再动手，**推翻的结论写在这里**，不留到实施时才发现。

### 1.1 `groupByStr` / `orderByStr` —— 缺口成立，且比登记的更大

**官方签名实测**（`mybatis-plus-join-core-1.5.8-sources.jar`，
`com/github/yulichang/wrapper/interfaces/FuncStr.java`）：

```java
Children groupByStr(boolean condition, List<String> columns);              // :328
default Children groupByStr(List<String> columns) { ... }                  // :330
Children orderByStr(boolean condition, boolean isAsc, List<String> columns); // :449
default Children orderByAscStr(boolean condition, List<String> columns) {...}  // :359
default Children orderByAscStr(List<String> columns) {...}                     // :363
default Children orderByDescStr(boolean condition, List<String> columns) {...} // :394
default Children orderByDescStr(List<String> columns) {...}                    // :398
```

**登记之外的发现**：`orderByAscStr` / `orderByDescStr` 两个别名本仓**完全不识别**
（`grep` 零命中，会走 `else` 进 `unknownMethods`）。它们不是新 API，是 `orderByStr` 的
便捷别名——用户写了会看到红字，但 SQL 里确实少排序。**这两个一并纳入。**

**本仓现状**（`QueryWrapperParser.kt:408` / `:422`）：把 `groupByStr` / `orderByStr` 当「多字面量实参」
解析，走 `columnArgs` → `argAsColumn`（`:1395`）。而 `argAsColumn` 对任意 `Literal` 都产出列名：

```kotlin
is WrapperArg.ValueArg -> (arg.value as? SqlValue.Literal)?.let { ColumnRef(columnName = it.unquoted) }
```

所以 `groupByStr(true, listOf("a","b"))` 里那个布尔 `true` 会变成 `ColumnRef("true")`，
产出 `GROUP BY true, a, b`——**合法但荒谬**的 SQL。`orderByStr(true, true, listOf("a"))` 同理
产出 `ORDER BY true ASC, a ASC`，且 `isAsc` 被完全忽略（恒按 ASC 渲染）。

**待验证前提**（实施者必须先证伪）：
- ~~P1：PSI 层把 `listOf("a","b")` 解析成多个 `ValueArg` 还是一个 `ValueArg`？~~
  **主控已实测推翻原判**：`List.of(...)` / `listOf(...)` 是 `PsiMethodCallExpression`，
  走 `ArgResolver.resolveMethodCallArg`（`:108-121`）→ 非 `on` 方法调用一律
  `resolveValueArg(call, ...)` → `WrapperArg.ValueArg(SqlValue.Placeholder(表达式原文))`。
  而 `argAsColumn` 只认 `Literal`（`:1395`），`Placeholder` 返回 null。

  **⇒ A1 的真实形态不是「产出 `GROUP BY true`」，而是「一个列都产不出 → 每次都留痕报红字」。**
  登记描述里的「布尔字面量变列名」只在**手工构造 WrapperCall**的测试夹具里可达
  （`QueryWrapperParserSelectTest.kt:132` 就是直接用多个 `ValueArg(Literal)` 拼的），
  **真实代码形态下走不到**。这是上一轮同款错误的重演（「夹具可达 vs 真实可达」）。

  修正后的缺口：`groupByStr(listOf("a","b"))` 这个 MPJ **官方唯一形态**在本仓**永远解析失败**，
  用户看到红字、SQL 里 GROUP BY 整段缺失。修法不是「过滤布尔」，而是
  **让 ArgResolver 认识 `List.of` / `Arrays.asList` / `listOf`，把集合实参展开成多个 `ValueArg(Literal)`**。
- P2：`groupByStr` 的 `boolean condition=false` 是条件前缀（与 MP 条件族一致）还是别的？
  官方 `default groupByStr(List)` 调 `groupByStr(true, columns)`，所以 `false` = 不执行。
  **但需实测 PSI 层能否区分**——若 `List.of` 展开后首参 `true` 会变成 `ValueArg(Literal("true"))`，
  需要按「首参布尔」剥前缀。这依赖 P1 的修法先落地。

### 1.2 `selectFilter(Class, Predicate)` —— 缺口成立，且比登记的更严重

**官方语义实测**（`mybatis-plus-join-core-1.5.8`,
`com/github/yulichang/wrapper/interfaces/Query.java:70-76`）：

```java
default <E> Children selectFilter(Class<E> entityClass, Predicate<SelectCache> predicate) {
    TableInfo info = TableHelper.getAssert(entityClass);
    List<SelectCache> cacheList = ColumnCache.getListField(entityClass);   // ← 按**传入类**取列
    cacheList.stream().filter(SelectCache::isSelect).filter(predicate)...
             .forEach(i -> getSelectColum().add(new SelectNormal(i, getIndex(), isHasAlias(), getAlias())));
    ...
}
```

**本仓现状**（`QueryWrapperParser.kt:1376-1390`）：用 `table.allColumnNames`（**主表**列），
首参 `Class` 完全没读。所以 `selectFilter(Address.class, s -> s.getColumn().startsWith("c"))`
官方是按 Address 的列过滤，我方按主表列过滤并套主表别名——**列集与别名双错**。

登记只说「忽略首参 Class」，实际是「经 `columnPrefix` 还套了主表别名」。严重度上调。

### 1.3 `last` 多次调用的覆盖语义 —— 写族已修，SELECT/删除族仍错

MP 只有一个 `lastSql` 槽（`AbstractWrapper.java:264-269`，`setStringValue(SPACE + sql)`）。

| 消费族 | 现状 | 是否正确 |
|---|---|---|
| UPDATE（`LambdaUpdateConverter` / `UpdateJoinConverter`） | `rawTailFragment` 取 `lastOrNull { 非 limit }` | 部分正确（见下） |
| SELECT（`QueryWrapperParser:448`） | `parseLimit` 失败即留痕，非 limit 文本**整条丢弃** | MP 会拼进 SQL，我方不渲染 |
| DELETE（`LambdaDeleteConverter:29`） | 只带 `limit`，非 limit `last` **留痕但不渲染** | MP 的 `DELETE` 模板含 `LAST_SQL_SEGMENT`，我方丢 |

**`rawTailFragment` 的偏差**（A3 的核心）：过滤条件是「最后一条非 limit」，
但 MP 的语义是「最后一条，无论是不是 limit」：

| 链 | MP 实际 | 本仓 `rawTailFragment` | 对错 |
|---|---|---|---|
| `last("limit 10").last("AND x = 1")` | 只有 `AND x = 1`（limit 被覆盖掉） | `AND x = 1` | ✅ 偶然对 |
| `last("AND x = 1").last("limit 10")` | 只有 `limit 10` | `AND x = 1` | ❌ 错（渲染了不执行的） |
| `last("limit 10")` | `limit 10` | null（走 limit 字段） | ✅ 对 |

所以 `rawTailFragment` 的「跳过 limit」是为了兼容「limit 单独出现走 limit 字段」，
但在混合链上引入了偏差。修法：取**最后一条**，若它是 limit 形态则交给 `limit` 字段、
否则进 `rawTail`——而不是「最后一条非 limit」。

### 1.4 删除族 `last` 的渲染缺口

`DELETE` 模板拼 `LAST_SQL_SEGMENT`（`AbstractMethod.java:249`），`DeleteStatement` 也有
`limit` 字段但没有 `rawTail`。所以 `lambdaUpdate()...last("AND version = 1").remove()`
在 MP 里尾缀生效，本仓留痕但不渲染。需给 `DeleteStatement` 补 `rawTail`（或复用既有字段）。

**待验证前提**：`DeleteStatement` 加字段会影响全仓 12 处构造点，需确认都是默认参数、零改动。

### 1.5 留痕去重粒度（D292 遗留）

`unknownMethodNames` 是 `MutableSet<String>`（`QueryWrapperParser.kt:103`），
同链两个 `eq` 都失败只留一条 `eq`。而 D290 的 `callSummaryLabel` 带实参原文
（`union(RefundEntity)`、`selectCollection(…)`），同类多次调用分得清。**两套口径不一致。**

用户视角：面板上看到一条 `eq` 红字，但链上可能有两条 `eq` 失败，改掉一条还剩一条，
红字消失 ≠ 全修好。属于「假消失」。

### 1.6 OR 分组语义错位（D292 遗留）

`eq(a).or().eq(bad).eq(c)`：中间条件被丢弃后，`orPending` 状态的挂载点错位，
产出 WHERE 的括号分组与 MP 不一致。需构造夹具实测实际产出，再定修法。

### 1.7 四家自有解析器 + JPA 族的留痕通道

**侦察结论（已逐条抽验代码，全部为真）**：

| 家族 | 解析入口 | 有留痕通道 | 无通道 | 高危 |
|---|---:|---:|---:|---:|
| EasyQuery | 14 | 0 | 14 | 8 |
| Querydsl | 9 | 1（仅 join 的注释级提示） | 8 | 5 |
| Mds（MyBatis Dynamic SQL） | 7 | 0 | 7 | 3 |
| Xbatis | 5 | 1（条件链已接 parser） | 4 | 2 |
| **合计** | **35** | **2** | **33** | **18** |

**跨家族的头号缺口（比任何单条都重要，必须先修）**：

`EasyQueryConverter` / `MdsConverter` / `QuerydslConverter` 三家走 `convertOtherOrm`
（`SqlPreviewServiceEnhancements.kt:107-155`），那条路**只搬 `warning` 字段、从不调 `buildWarning`**
（实测：全仓 `buildWarning(` 只有三个调用点，`SqlPreviewServiceEnhancements.kt:343` 是 wrapper 链的那处，
`convertOtherOrm` 里一次没有）。

后果有两层：
1. **没有 conditionless 守卫**（D264 修0 的「零条件 + 有未识别方法 → 拒绝产出」只在 wrapper 路径，
   `SqlPreviewService.kt:487-515`）。`easyEntityQuery.queryable(X.class).whereObject(dto).toList()`
   这种「条件全在无法解析的段里」的链，会静默渲染成 `SELECT 全列 FROM t`（无 WHERE、零警示）。
2. **即使把名字填进 `statement.unknownMethods`，面板也不显示**——因为这条路根本不调 `buildWarning`。

⇒ **这是整批活的先决条件**：不先补这根水管，四家的留痕全白做。
修法：`convertOtherOrm` 的三个分支各自在 `warning` 上**追加** `buildWarning(statement)` 的文本
（`buildWarning` 已支持 `unknownMethods` + `unparsedSets`，见 `SqlPreviewService.kt:1888-1916`）。
**不要新增 `PreviewResult` 字段**——`degradations` 在 `PreviewResult.kt:200` 明确只由 pages 链压进
`warning`，其它链「只携带不展示」，沿用 `warning` 字段是既有口径。

**Xbatis 例外**：它在 `ConverterRegistry`（`WrapperConverter.kt:65`）里，走 wrapper 路径 →
`buildPreviewResult` → `buildWarning`（`:343`）。所以 Xbatis 的 SET 留痕**零 UI 改动**可行。

### 1.8 各家逐条清单（A7 全量枚举，已抽验）

**EasyQuery（`converter/EasyQueryConverter.kt`，`unknownMethods` 命中 0）**

| ID | 位置 | 后果 | 级别 |
|---|---|---|---|
| E1 | `:208-217` 段分派 `when` 无 `else` | `whereObject(dto)` → 整条 WHERE 消失、全表查询零提示；`select`/`distinct`/`groupBy`/`having`/`union`/`toPage` 全静默 | 高 |
| E2 | `:388-399` `parseWhereLambda` 语句块只认 `PsiExpressionStatement` | `where(o -> { Predicate p = o.id().eq(1); ... })` 整段消失 | 高 |
| E3 | `:413-416` `buildCondition(...)?.let{}` | 单条条件消失（DELETE 多吃行） | 高 |
| E4 | `:429-431` 未知谓词落 `else` 当列访问器 | 不在 `OP_METHODS` 的谓词被当列名或忽略，零痕迹 | 高 |
| E5 | `:450-469` 尾部 `?: return null` | `eq(col, () -> x)` / `in(col, 集合变量)` 失败 → 条件消失 | 高 |
| E6 | `:478-480` `rangeCondition` 端点 | `rangeClosed` 任一端失败 → BETWEEN 整条消失 | 高 |
| E7 | `:539-554` + `addJoin`（`:808-810`） | 副表解析失败 → 整张联表消失（含 ON 过滤） | 高 |
| E8 | `:580-620`（`:584`）`parseOnLambda` 单条 ON `continue` | 全部 ON 失败 → `LEFT JOIN t1 t1` 无 ON = 笛卡尔积，零提示 | 高 |
| E9 | `:626-654` `parseSetColumns` | `setColumns(this::apply)` / 值求不出 → 该列静默不进 SET | 高 |
| E10 | `:306-350`（判据 `:308`）`updatePreview` 用 `sets.isEmpty()` 判「实体全列更新」 | **最危险**：setColumns 解析失败 → 降级成「全列 SET」，用户改 1 列、预览显示改全列，零提示 | 高 |
| E11 | `:500-525` `parseOrderBySegment` | `nullsLast()`/`collate()` 零实参方法会**覆盖**列名 → 排序列错（内容错而非缺失） | 中 |
| E12 | `:528-536` `parseLimit` | LIMIT 丢失 | 低 |
| E13 | `:233-270` `selectPreview` 终结点 | 聚合投影被当普通查询 | 中 |
| E14 | `:194-204` 前置失败 | 无预览（不是错误 SQL） | 低·**不修**（见 §1.9） |

**Querydsl（`converter/QuerydslConverter.kt`，`unknownMethods` 命中 0）**

| ID | 位置 | 后果 | 级别 |
|---|---|---|---|
| Q1 | `:184-188`、`:331-401`（`else` 在 `:399`）| `where(Predicate...)` 变长实参丢一条 = 少一个 AND；`lower/upper/trim/substring/concat`、`eqAny/eqAll`、`Expressions.*Template`、`JPAExpressions` 全静默丢 | 高 |
| Q2 | `:356-365` and/or 单子收缩 | `a.and(不支持的谓词)` 退化成 `a` —— **把 AND 悄悄消掉**，SQL 看起来正常 | 高 |
| Q3 | `:404-440`（`:424-425`）`booleanBuilderCondition` | 单条 `continue`；全部失败 → WHERE 整段消失；跨方法 builder 半量丢失 | 高 |
| Q4 | `:307-313` `parseSet` 无收集器 | 单列失败少列；**全失败 → `UPDATE t_user WHERE id = 1`（语法非法）零提示** | 高 |
| Q5 | `:316-319` + `:243-255` 列/值下标对齐 | `columns(a,b,c)` 里 `b` 失败 → 列变 `[a,c]`，**c 拿到 b 的值**（数据错位，比少列危险） | 高 |
| Q6 | `:294-304` `parseOrderBy` | ORDER BY 变短，配合分页错位 | 中 |
| Q7 | `:198` `groupBy`/`having`/`restrict -> Unit` | `GROUP BY` 整段消失 → 聚合行形状反转 | 中 |
| Q8 | `:197`、`:218` `join` 段 | 已有 `--` 注释提示（**不作红字**，见 §1.9） | 中 |
| Q9 | `:210-214` 根路径失败 | 无预览 | 低·**不修** |

**Mds（`converter/MdsConverter.kt`，`unknownMethods` 命中 0）**

| ID | 位置 | 后果 | 级别 |
|---|---|---|---|
| M1 | `:221-252`（`:223-225`）`parseWhereCall` | 三处早退让 **WHERE 整段消失**：单参 `where(cond)`、谓词存在变量里、首参不可解析；`:190-192` 会出「无 WHERE」红字但**文案误导**（用户写了 WHERE，看到的是「你没写」） | 高 |
| M2 | `:227-250`（`:238-241`、`:231`、`:242`）`buildPredicate` 与 and/or | 任一环节 `continue` → 该 AND 消失；链头谓词失败时后续 `and` 照常追加（首条凭空消失）；`or` 无前件时被渲染成 AND（**语义改向**） | 高 |
| M3 | `:221-225` 只读 `args[0]`/`args[1]` | `where(col, c1, c2...)` 的后续谓词全丢 | 高 |
| M4 | `:304-313` `parseSet`/`completeSet` | 值失败时 `pendingSetColumn` **不清空** → 下一个 `equalTo` 把值挂到上一列（数据错位）；全失败 → 无 SET 的非法 UPDATE | 高 |
| M5 | `:158-169`（`else` 在 `:167`）| `groupBy`/`having`/`join`/`union`/`fetchFirst`/`offsetWhenPresent`/`with` 全静默 | 中 |
| M6 | `:149-153` `select(...)` | 非引用实参 → 列清单空 → 展开全列，投影语义被静默替换 | 中 |
| M7 | `:137-142`、`:170` 前置失败 | 无预览 | 低·**不修** |

**Xbatis（`converter/XbatisConverter.kt`，条件链已有通道）**

| ID | 位置 | 后果 | 级别 |
|---|---|---|---|
| X1 | `:96`、`:105` `normalize` 主动删除 `empty`/`notEmpty` | **主动把一条本来能报的名字藏起来**（不删就会落 parser `else` 进 `unknownMethods`）；DELETE 少 `notEmpty` = 多删行 | 高 |
| X2 | `:147-156`（`:148-152`）`updateStatement` SET 静默 | 值求不出 → 该列不写；全失败 → `UPDATE t WHERE ...` 语法非法且 SET 侧零痕迹。**修法零 UI 改动**（`unparsedSets` 已被 `buildWarning` 渲染） | 高 |
| X3 | `:112-140`（`else -> ANYWHERE`）`normalizeLikeMode` | 新 `LikeMode` 枚举静默按 `%v%` 渲染 | 低 |

### 1.9 不建议修的（加留痕会变噪音红字）

1. **三家 `convert` 的 `runCatching{}.getOrNull()` 与 `return null`**（`EasyQueryConverter.kt:194-204`、
   `MdsConverter.kt:137-142`、`QuerydslConverter.kt:172-177`）—— 这是**探针语义**，`convertOtherOrm`
   顺序试三家，「不是我的链」必须安静返回 null。这里出红字会让所有 MP/MPJ/JPA 链带三条假告警。
2. **QD `join(...)` 的 `--` 注释**（`:218`）—— 用户已能看到「有 join、SQL 里没有」，再叠红字是同一事实的第二种说法。
3. **Xbatis `iLike`/`notILike` → `like` 的近似**（`:121-124`）—— MySQL 默认 CI 下等价，按方言差异每次红等于把正常代码标成问题。
4. **MDS `resolveColumnName` 的 snake 兜底**（`:325-350`）—— 设计取向是「宁可近似列名也不让条件消失」，不丢条件，属「归属错」。
5. **QD `restrict` 段**（`:198`）、**MDS `build`/`render`**（`:167`）—— 对 SQL 无副作用，忽略是正确的空语义。
6. **EQ `parseWhereSegment` 的 `flagOf(args[0]) ?: return conditions`**（`:372`）—— 条件被**保留**，只是挂不上 toggle，报红是误报。
7. **空集合 IN / BETWEEN 早退**（`MdsConverter.kt:265`、`QuerydslConverter.kt:376`、`EasyQueryConverter.kt:457`）——
   真实源码经 PSI 层时实参是 `Placeholder`（非空），早退基本只在手工夹具可达（与 A1 同款结论）。
8. **MDS `insertInto` / xbatis `InsertChain` 无预览** —— 能力缺口不是「静默丢弃」。
9. **QD `BooleanBuilder` 跨方法引用收集不全**（`:415`）—— 空 builder 是合法形态，与「搜不到」静态不可区分。要修应改判据而非加告警。


## 二、任务分解与车道划分

编号分配（全仓此前最大 D294，实测 D295~D300 无占用）：

| 编号 | 任务 | 车道 | 主要文件 | 依赖 |
|---|---|---|---|---|
| **D295** | 留痕水管：`convertOtherOrm` 接 `buildWarning` + conditionless 守卫 | **地基（必须最先）** | `SqlPreviewServiceEnhancements.kt`、`SqlPreviewService.kt` | 无 |
| **D296** | MPJ Str 族：`groupByStr`/`orderByStr`/`orderByAscStr`/`orderByDescStr` 的 List 展开 + 布尔前缀 | 车道 A | `ArgResolver.kt`、`QueryWrapperParser.kt` | 无 |
| **D297** | `last` 覆盖语义收口：`rawTailFragment` 取最后一条（不再跳过 limit）+ SELECT 族 `limit` 的 null 覆盖 + 删除族补 `rawTail` + **A6 OR 挂载点复位** | 车道 A | `WrapperConverter.kt`、`QueryWrapperParser.kt`、`LambdaDeleteConverter.kt`、`DeleteJoinConverter.kt`、`UpdateDeleteStatement.kt`、`SqlGenerator.kt` | 无 |
| **D298** | `selectFilter(Class, Predicate)` 按传入类取列 | 车道 A | `QueryWrapperParser.kt` | 无 |
| **D299** | 留痕粒度：条件族带实参摘要（与 D290 `callSummaryLabel` 对齐） | 车道 B | `QueryWrapperParser.kt`、`WrapperConverter.kt` | D296/D297/D298（同文件，必须串行） |
| **D300** | EasyQuery 留痕全量（E1~E13，E14 除外） | 车道 C | `EasyQueryConverter.kt` | D295 |
| **D301** | Querydsl 留痕全量（Q1~Q7，Q8/Q9 除外） | 车道 D | `QuerydslConverter.kt` | D295 |
| **D302** | Mds 留痕全量（M1~M6，M7 除外）+ Xbatis（X1~X3） | 车道 E | `MdsConverter.kt`、`XbatisConverter.kt` | D295 |

### 并发编排（受「子代理并发 ≤3」约束，分三波）

**第 1 波（1 路，先落地基）**
- D295 单独做。它是 D300/D301/D302 的前置——不先补水管，三家的留痕到不了面板。
- 同时验证 `buildWarning` 的输出在三条非 wrapper 链上真的能显示（这是整批的唯一验收点）。

**第 2 波（3 路并行，文件互不重叠）**
- 车道 A：D296 + D297 + D298（三者都在 `QueryWrapperParser.kt`/`WrapperConverter.kt`，**同一路串行做**）
- 车道 C：D300（`EasyQueryConverter.kt` 独占）
- 车道 D+E：D301 + D302（`QuerydslConverter.kt` / `MdsConverter.kt` / `XbatisConverter.kt` 独占）

> 车道 A 内部三个任务必须串行（同文件），但与其他车道零重叠。

**第 3 波（1 路）**
- D299 留痕粒度。它改 `QueryWrapperParser` 的 `unknownMethodNames` 类型（`Set<String>` → 带摘要），
  会与车道 A 的 D296~D298 撞同一文件，**必须最后做**。
- 同时跑合并态全包定向。

### OR 分组语义（A6）的归属

等 A6 侦察结论回来后定。若确认是 `orPending` 状态机在「中间条件被丢弃」时的挂载点错位，
它属 **D299 的延伸**（同一处状态机），不另立编号。

## 三、A1~A6 侦察结果

A1/A2/A5 由主控实测，见 §1.1 / §1.2 / §1.5。

### 3.1 A3 `rawTailFragment` 的偏差 —— 比原判更严重

**原判**：`last("AND x=1").last("limit 10")` 取错尾缀。
**实测**：不仅取错，**连 LIMIT 也整条丢失**（写族把 `last` 排除在条件解析之外，`parseLimit` 根本不跑）。

| 链 | MP 实际 | 本仓 | 判定 |
|---|---|---|---|
| `last("limit 10").last("AND x=1")` | `AND x=1` | `rawTail="AND x=1"`，无 LIMIT | ✅ 偶然对 |
| `last("AND x=1").last("limit 10")` | `limit 10`，**无 AND** | `rawTail="AND x=1"`，**无 LIMIT** | ❌ **双错** |

**额外发现（SELECT 族另一种形态）**：`QueryWrapperParser.kt:448` 的 `limit = parseLimit(call) ?: run {...}`
是**覆盖式赋值**——`last("limit 10").last("AND x=1")` 里第二条 `parseLimit` 返回 null，
把已解析好的 LIMIT 清成 null，同时多报一条 `last` 红字。MP 此时是「无 LIMIT、有 AND」。

**判据不同源**：`rawTailFragment` 用 `text.startsWith("limit")`（无 `trimStart`），
而 `isLimitPrefixed`（`:1021-1026`）用了 `trimStart` → `last("  LIMIT 10")` 被当成非 limit 尾缀。
**违反 L117（判据两侧同源）**。

### 3.2 A4 删除族 `last` —— 成立，且是「根本没取」而非「取错」

- `DeleteStatement` **无 `rawTail` 字段**（`model/UpdateDeleteStatement.kt:69-77`）
- `generateDelete`（`sql/SqlGenerator.kt:307-332`）只输出 `WHERE` + `limit`，无原生尾缀渲染点
- 三个构造点（`LambdaDeleteConverter:29`、`DeleteJoinConverter:71`、`SqlPreviewService:472`）都只搬
  `conditions` + `limit` + `unknownMethods`

后果：`lambdaUpdate()...last("AND version = 1").remove()` 在 MP 里尾缀生效（`AbstractMethod.java:249` 拼
`LAST_SQL_SEGMENT`），本仓留红字但 SQL 完全不渲染 → **预览显示删得更多**（面板窄、实际宽的反向）。
`DeleteJoinConverter` **不过滤 `LAST`**，所以会落 `QueryWrapperParser:448` → 红字，与单表同病但路径不同。

### 3.3 A6 OR 分组错位 —— 成立，且是唯一「写族多删」级别

**本仓产出** `WHERE (a = 1 OR c = 2)`；**MP 产出** `(a = 1 OR bad = ? AND c = 2)`。

逐调用推演（`addConditionFlagged`，`QueryWrapperParser.kt:1205-1225`）：
1. `eq(a)` → `[a]`，`orPending=false`
2. `or()` → `orPending=true`
3. `eq(bad)` → `simple()` 返回 null → `addConditionFlagged` **只 `return orPending`（true）**，不消费
4. `eq(c)` → `orPending=true` 且非空 → 摘下 `a`、包成 `Group(OR,[a,c])`

`a OR c` 是 `a OR (bad AND c)` 的**真超集**（c 真、bad 假的行本仓纳入、MP 排除）。
**写族后果**：多更新/多删除，且 `conditions` 非空 → D264 的「零条件拒绝」守卫不触发、
`BlockAttack` 告警也不响。**这是 A6 唯一的严重档。**

**修法**：`condition == null` 且 `orPending` 为真时把它**复位为 false**（`or()` 已被那条丢失的
条件消耗掉，不该顺延给下一条），产出 `a = 1 AND c = 2` —— 对 SELECT 偏窄、对写族偏安全。
保留 `noteDroppedCondition` 红字。**不插 `1=1` 占位**（`(a OR 1=1 AND c)` 仍是错的）。

**⚠ 现有测试正钉住旧行为**：`test/.../ConditionNullSemanticsTest.kt:481-495` / `:536-553` 三条 V11
护栏用例断言的是「不因留痕恶化」而非「与 MP 一致」，**可以合法更新期望值**，但必须同批改并说明理由。

**待验证前提（不阻塞修法）**：MP 对「列实参是运行期 String 变量」是否正常渲染（若 MP 直接 NPE，
则差异退化为「MP 失败、本仓静默降级」）。**无论哪种，修法方向都是收窄**，故不阻塞；
但实施者应在报告里标出结论。


## 四、实施记录

### 4.1 D295（`5baf6422b` + `164b78330` + merge `dc94f6e6d`）

**方案落点与 §1.7 的假设不同（实测推翻）**：§1.7 说「三家 Preview 没有 `SqlStatement`」——
实际 `EqPreview.statement` / `QdPreview.statement` 是可空字段、`MdsPreview.statement` 非空，
null 只出现在 INSERT（走 BatchModel）。**所以模型零改动、UI 零改动**：水管收在三家 converter 内部，
`convertOtherOrm` 一行未改。

新增 `converter/UnknownMethodsWarning.kt`（唯一文案产地，`buildWarning` 与三家同源，L117）：
`unknownMethodsWarning` / `unparsedSetsWarning` / `conditionlessUnknownsRefusal` /
`shouldRefuseConditionless` / `mergedChainWarning`。`buildWarning`（`SqlPreviewService.kt:1901/1908`）
改为调前两个纯函数（输出逐字不变）。

**守卫口径**：`shouldRefuseConditionless` = `conditions.isEmpty() && unknownMethods.isNotEmpty()`，
与 wrapper 路径同判据；**只收条件来源**（`where` 段零产出、`whereObject` 等式），
结构段不进 `unknownMethods`——否则「零 WHERE 的合法聚合/联表查询」会被误拒。

**8 条真实 PSI 用例改前 6 红 → 改后 0 红**；含既有回归 64 条 0 失败。反向验证两组独立
（只摘守卫 → 3 条拒绝用例红、3 条警示用例仍绿；只摘 warning 合并 → 反之），互不依赖。

**登记待办**：①`docs/架构设计/其他ORM官方API覆盖矩阵.md` §4 把 `whereObject(dto)` 标 ✅ EQ5，
而 `EasyQueryConverter` 段分派里从来没有该分支——矩阵与代码不一致，随 D300 回填；
②EQ `where(o -> {})`（空 lambda）会被判成「条件段零产出」，罕见但存在。

### 4.2 D296（`9e0b5bc14` + `e20c20cf2`）

`ArgResolver.toWrapperCall` 改为「每表达式返回若干实参 + flatten」，仅对 4 个 Str 族方法名启用集合展开；
`QueryWrapperParser` 新增 `strFamilyCall`（剥 `condition` 前缀、按签名取 `isAsc`、`condition==false`
返回 null）与 `orderByAscStr`/`orderByDescStr` 分支；`WrapperLocator` 补两名。

**12 条真实 PSI 用例改前 10 红 → 改后 0 红**；定向合并跑 241 例 0 失败。
反向：摘集合展开 8/12 红、摘前缀剥离+isAsc 7/12 红；**摘 `WrapperLocator` 两名 → 0 红（空绿，已如实记账）**
——`isPseudoConditionCall` 在 qualifier 是方法调用时有按名文本识别 Wrapper 的兜底，那两个名字属结构性对齐
而非本任务由红转绿的直接原因。

**`in(...)` 语义零影响**（实测）：展开只在四值白名单内启用，`in/notIn` 不在其中；
`testInWithArraysAsListStillRendersInList` 红阶段就 PASS。

**未做**：Kotlin `listOf(...)` 当前不可达（本仓 PSI 只处理 Java，名字已登记属前向兼容）。

### 4.3 D297（`e1f80a303`）

三件全部落地，核心改动实测干净：
- A3：`rawTailFragment` 取 `lastOrNull()` 无条件；limit 形态交给 limit 字段；`QueryWrapperParser:448` 覆盖式赋值改条件赋值；判据收成 `isLimitTail` 一处（原两侧各一份、只有一侧 `trimStart`）。
- A4：`DeleteStatement` 加 `rawTail`/`rawTailParams` 默认参数（12 处构造点零改动）；三处构造点补；`generateDelete` 在 WHERE 后 limit 前渲染，params 按序进 paramSink。
- A6：`addConditionFlagged` 的 `condition == null` 时 `orPending` 复位 false。`ConditionNullSemanticsTest` 三条 V11 断言已同批更新。

**⚠ 主控误判（已更正）**：合并时看到 `git diff master..HEAD` 出现 `NamingStrategy`/JPA/`LESSONS` 等
文件，一度判断 D297「顺手回退了 T-GetterNamer 成果」并做了剥离。**实际是分支基线落后 master**
（`839cb179e` vs `029c30a73`，中间又合了 T-GetterNamer 第二轮 `aaf0a118e` 等 4 个提交）——
那些文件是「master 有、分支没有」，不是被删。剥离动作本身无害（把工作树同步到了最新 master），
但归因是错的，已在同一轮更正经手回原样。

### 4.4 D298（`85511029f` + `12b52b90c`）

`selectFilter`/`select(Class, Predicate)` 改为按传入类取列。4 条真实 PSI 用例（黑名单 / 白名单 / 零列合法 / 运行期 Class 首参留痕），改前 3 红 → 改后 0 红；整包 `converter.*` 52 个 XML 0 失败。反向验证：整份摘掉修复 → 3 红，恢复 → 0 红。

**别名判断依据（已取证）**：官方 `MPJLambdaWrapper.getSqlSelect()` 用 `TableList.getPrefix(index, clazz, isLabel)`；顶层 wrapper 的 `hasAlias` 恒 false（只有 join 子实例置 true，`JoinAbstractLambdaWrapper.java:470`），故前缀按传入类解析——rootClass → wrapper 别名，已 join 的表 → join 别名，查不到 → wrapper 别名。本仓 `columnPrefix` 即 wrapper 自身别名，前两档与官方同值。**已知残差**：传入类恰是已 join 的关联表时官方用 join 别名，本层拿不到 join 别名表，已记 KDoc。

**顺带发现的新缺口（本轮不做，另立）**：
1. `MpjLambdaConverter.parseSelectAll`（`:948-960`）**同样忽略首参 Class、直接用主表列**——D294 修的是 `WrapperConverter.expandSelectAll`，这条 MPJ_LAMBDA 路径仍错。与 D294 同族。
2. `select(Class, Predicate)`（非 `selectFilter`）在**真实 PSI** 下首参不是 `EntityRefArg`——`ArgResolver` 只为 `selectFilter` 注册了类参规则（`:373-375`），所以 `select(Address.class, ...)` 首参被当字面量，产出伪列 `SELECT AddressEntity` 且谓词整段丢。**这是 MPJ 官方标注推荐的入口**（`Query.java:44` 的 `@Deprecated select` 说「推荐使用 selectFilter(Class, Predicate)」），但仍有用户在用。
3. `@TableField(select = false)` 官方经 `SelectCache::isSelect` 排除，本仓 `TableInfo` 无此标记 → 不排除。

### 4.5 D300（`bafd4b428` + `01bf76a65` + `99f7a2ca9`）

EasyQuery 全量留痕：15 条真实 PSI 用例，改前 11 红 → 改后 0 红；既有 `EasyQueryConverterTest` 13 例同绿。

**三处计划前提被推翻（以代码为准）**：
1. **E6「端点求不出 → BETWEEN 消失」不可达**：`asValue()` 只对非 `ValueArg` 返回 null；`null` 字面量求值为 `Literal("NULL")`、方法调用求值为 `Placeholder`，所以 `rangeClosed(null, null)` 实际产出 `BETWEEN NULL AND NULL`（另一类问题，本批未改）。真正失败的只有「实参不足两个」。
2. **E5「`in(col, 集合变量)` 失败」不成立**：变量引用 → `Placeholder` → 条件照常渲染 `IN (?)`。真丢的是实参为 lambda/方法引用（`NestedArg`/`ColumnArg`）的形态。
3. **E12 丢在消费端不是 `parseLimit`**：`deletePreview` 从未把 `ctx.limit` 搬进 `DeleteStatement`；`parseLimit` 本身正常。`UpdateStatement` 无 limit 字段，UPDATE 的 limit 仍丢（不在 E 清单内）。

**顺带修**：`terminal = segments.lastOrNull()` 在 `...toList().size()` / `...count().toString()` 上会取到 Java 侧方法名，`count()` 的 `COUNT(*)` 分支收不到——改为遇 `TERMINAL_METHODS` 即记下并跳出。

**⚠ 主控误判（同 4.3，已更正）**：一度按「回退 T-GetterNamer」剥离无关文件，实为分支基线落后 master 所致。

**未做**：E14（前置失败无预览，探针语义）；`rangeClosed(null,null)` 的 `BETWEEN NULL AND NULL`；`updatable(...).limit(n)`（UPDATE 无 limit 字段）。

### 4.6 D301（`6c2276199`）

Querydsl 留痕 Q1~Q7 全落，9 条真实 PSI 用例改前 8 红 → 0 红；既有 `ui.QuerydslConverterTest` 7 例同绿。反向验证：把 Q5 的等长槽改回 `mapNotNull` + 摘掉 Q4 的 `unparsedSets` → 3 红（恰是那三条），恢复后 9/9。

- **Q5**：`parsePathColumns` 返回与实参**等长**的列槽（失败位 null），渲染点用 `InsertPair` 把「列 + values 下标」成对取出，失败位把列和值**一起**剔除——绝不压缩下标。改前实测复现 `INSERT INTO t_user (id, name) / VALUES (1, 2)`（name 拿到 b 的值）。
- **Q4**：`parseSet` 失败进 `UpdateStatement.unparsedSets`。实测确认全失败时 `SqlGenerator` 的 `if (sets.isNotEmpty())` 使 SET 整段不渲染，产物正是 `UPDATE t_user\nWHERE id = 1`。
- **Q7** 比计划多做了一步：`groupBy`/`having` **真渲染**进 `SelectStatement`（原 `-> Unit` 整段丢），失败项留痕；`restrict` 继续静默。

**两处与计划册不符（以代码为准）**：
1. Q1 的主触发点不在 `else`（`:399` 只覆盖未知 op）：`lower/upper/trim/...` 的真实失败点是各 op 分支里 `resolvePath(receiver)` 返回 null（receiver 是方法调用时 `while` 循环进不去）。两处都补才算全覆盖。
2. `booleanBuilderCondition` 的「初始谓词 `new BooleanBuilder(pred)`」**从未生效**（`initializer as? PsiMethodCallExpression` 对 `new` 表达式恒为 null）——既有缺陷，不在 Q 清单，未改，登记待办。

**未做**：Q8（join 已有注释提示）、Q9（探针语义）、`select(...)` 投影路径失败仍静默（不在 Q 清单）。

### 4.7 D302（`942c0d75a` + `3a870af70`）

Mds M1~M6 + Xbatis X1~X3 全落，18 条真实 PSI 用例（`MdsResidualEmitTraceTest` 12 + `XbatisResidualEmitTraceTest` 6）；含既有回归共 31 例 0 失败。反向验证：摘掉两文件修复 → 14 红、4 条守卫仍绿（终端段静默 / `allColumns()` 合法空语义 / 正常 set 不告警 / 已知 LikeMode 不记名）。

- **M1**：三处早退统一置 `ctx.whereUnparsed`，写族警示文案改为「⚠ WHERE 条件无法静态解析，已从 SQL 中省略（源码里有 where 调用）」，**不再说成「无 WHERE 条件（你没写）」**。
- **M2**：链头谓词不再受 `result.isEmpty()` 门控；`or` 无左件时记名并跳过（不静默改写成 AND）；新增**链段级** `and`/`or` 分支。
- **M4**：失败路径**无条件清** `pendingSetColumn`；失败进 `unparsedSets`；`set(col)` 未等到赋值也留痕。
- **X1**：删掉 `UNSUPPORTED_METHODS`（`empty`/`notEmpty`），原样交给 parser 未识别分支报红。**选方案①的理由**：改动最小（删一个分支、不动签名），措辞与 parser 既有红字完全一致，三条链自动全覆盖；方案②要改返回签名、三处各自搬运且有漏搬风险，措辞并无差异。

**M3 的 API 形态（已用 mybatis-dynamic-sql 1.5.2 与 2.0.0 两版源码核实，一致）**：
1. `where(BindableColumn, RenderableCondition, AndOrCriteriaGroup...)` **真实存在**（1.5.2 `AbstractWhereStarter:41`、2.0.0 `WhereOperations:41-48`），第 3 个起是 `AndOrCriteriaGroup`（`SqlBuilder.and/or` 产生），**不是「多个裸谓词」**。
2. **计划册漏了更根本的一点**：and/or 的主形态是**链段** `where(...).and(col, cond).or(...)`（`BooleanOperations`），转换器此前**完全没有 and/or 段分支**（落 `else -> Unit`），demo `MdsServiceImpl:51-52` 正是这种写法。
3. 条件对象**没有** `and`/`or`；旧夹具里 `isEqualTo(1).and(col2, …)` 不是官方签名。
4. BETWEEN 官方是 Builder `isBetween(v1).and(v2)`（`AndGatherer.and`），`isBetween(v1, v2)` 不存在。
5. **额外发现的独立根因**：官方比较工厂名**全部带 `is` 前缀**（`isGreaterThan`/`isLessThanOrEqualTo`…），原名字表写成 `greaterThan`/`lessThan`，真实代码这四类条件**一律静默丢失**——已一并改正（无 `is` 写法保留兼容别名）。

**观察到但未动**：MDS UPDATE 的 `limit`/`orderBy` 是官方能力，而 `UpdateStatement` 模型无对应字段，预览静默忽略。

### 4.8 D299（`3329adbf9` + `d28342127`）

留痕粒度从「方法名」升级为「方法名 + 实参摘要」，与 D290/D285 在 converter 侧用的 `callSummaryLabel`
口径统一（此前两套并存）。**只改两个写点**：
- `QueryWrapperParser.noteParseFailure`（原 `+= call.methodName`）→ `+= callSummaryLabel(call)`
- `parseInternal` 的 `else` 分支同样改（静默白名单判定仍按 `call.methodName`）

`SqlPreviewService` 的 entity-update 过滤同步加 `startsWith("last(")` 前缀（原只比 `== "last"`）。
其余 8 处透传点未动。

**5 条真实 PSI 用例改前 4 红 → 改后 0 红**；`converter.*` 全包 + 5 个受影响 ui 类共 **876 例 0 失败**。
反向：把 `noteParseFailure` 摘回方法名 → 新类 4 红、读数与改前逐字一致。

**方案选「甲」（全部统一带实参）的论证**：乙（仅条件族带实参）会保留两套口径——正是本任务要消灭的问题；
且结构分支同型缺陷（`groupBy(a)`/`groupBy(b)` 都失败只报一条）、else 分支同型（自研 wrapper 方法最常见）。

**同批更新了 15 个既有测试文件的断言**（逐条清单见 D299 报告），两处旧「同名去重」用例改名为
「不同实参各留一条」，并各补一条「相同实参合并」的新用例兜住降噪契约（未删任何测试）。

**已知边界**：首参是运行期占位符时命中既有布尔前缀启发式（`notBetween(colVar,1,2)` → `notBetween(1, 2)`）；
`NestedArg`/`FuncArg` 渲染为 `…`（沿用 D290），两个不同 lambda 体仍合并为 `and(…)`。

**合并态与 D297 的一处语义取舍**：`DeleteTailLimitTest` 里「删除族非 limit 尾缀留痕」的断言，
D297 补上 `rawTail` 渲染后已不成立（尾缀进了 SQL，不该再报），故取 D297 的空列表；
D299 的实参粒度对「仍然留痕」的分支生效。


### 4.9 合并态收口（集成分支 `t-emit-residual-integrate`，主控）

八路全部合入后 `compileKotlin` / `compileTestKotlin` 通过，但定向测试暴露 11 条红，两类根因：

**（1）判据两侧不同源（L117）：4 条红。** D299 把留痕粒度升级为 `方法名(实参摘要)` 后，`last` 的标签
形如 `last(AND flag = 1)`，而 `it == RAW_TAIL_METHOD` 的等值比较在四处过滤点里只有一处跟着改了。
修法：抽 `WrapperConverter.isRawTailLabel()`（`== "last"` **或** `startsWith("last(")`），
`LambdaDeleteConverter` / `DeleteJoinConverter` / `SqlPreviewService` 两处统一改走它；KDoc 写明
「不要再写等值比较」。

**（2）D295 接线被 `--ours` 冲掉：6 条红。** 解决 D295 × D300/D301/D302 的 16 处冲突时，
我在 D295 的 merge **尚未提交**的状态下对三个 converter 用了 `git checkout --ours`——`ours` 取到的是
不含 D295 的版本，`withChainPlumbing` / `shouldRefuseConditionless` / `mergedChainWarning` /
`recordUnknown` / `FAMILY_LABEL` 全部丢失，`OtherOrmWarningPlumbingTest` 6 条全红。
已从 `t-d295-plumbing` 取回实现并重新接线到 EasyQuery / MyBatis Dynamic SQL / Querydsl 三个出口。
**教训（已入 LESSONS）**：解冲突用 `--ours/--theirs` 前必须先确认对侧 merge 已 `git commit`，
否则「ours」不是你以为的那一版。

**（3）主控补修：EasyQuery `where` 段级留痕收窄。** 原判据「`where` 段存在但零产出 → 记段名」太粗，
把两种**合法的零条件查询**打成「条件全丢」并触发拒绝产出：`where(o -> {})`（空语句块）与
`where(false, ...)`（静态 false 前缀，本段本就不生效）。改为「零产出 **且** 解析过程零留痕
**且** lambda 体非空、布尔前缀不是静态 false」才补段级留痕。补两条 PSI 用例钉两侧边界：
`EasyQueryTraceTest.testEmptyWhereLambdaMustNotBeRefused`（不得拒绝、不得留痕）、
`EasyQueryTraceTest.testUnrecognizedWhereBodyMustBeRefused`（`where(o -> pred)` 必须留痕 + 拒绝 + 说明）。

**（4）合并态交互探针。** 新增 `EmitLossResidualInteractionProbeTest` 5 条，覆盖本轮唯一的跨任务
回归面：D295 闸门 × D299 粒度 × D297 OR 复位 × D296 Str 族（含「零条件无留痕必须放行」这条最易误伤的边界）。

**（5）闸门判据收窄两档（合并态实测逼出来的；Wrapper 路径与三条非 Wrapper 链共用同一判据）。**
初版 D295 的判据是「零条件 + `unknownMethods` 非空 → 拒绝产出」，全包定向跑完后两条既有用例变红，
证明它开得太宽：
- **Querydsl Q7**（`selectFrom(x).groupBy(status, 表达式)`）本来就没有 WHERE，分组列解析失败只是
  「少了一段结构」，却被当成「条件全丢」→ 整条查询被拒、连 GROUP BY 都看不到。
- **MDS M1**（`deleteFrom(t).where(cond)`）是写语句，整段拒绝让用户连语句都看不到；而项目对写语句的
  既有口径（Wrapper 路径 BlockAttack）是「照常渲染 + 红字」。

收窄为两条：**只对 SELECT 生效** + **只认条件族留痕**。结构族判定表
（`UnknownMethodsWarning.STRUCTURAL_TRACE_METHODS`）按「方法名 + `(`」精确匹配——自研 wrapper 的
`selectByStatus(...)` 这类**可能**是条件来源的方法名不会被误判；未列出的方法名一律按「可能是 WHERE
来源」保守处理。Wrapper 路径的 REFUSE_CONDITIONLESS 同步改用同一判据（L117 判据同源，两侧只留一份）。
探针新增两条：`合并态_只有结构族留痕不得拒绝查询`、`合并态_写语句条件全丢不拒绝产出`。

**（6）合并态读数（提交前）**：`converter.*` + `ui.*` 全包 **357 个类 / 3687 例 / 0 失败 0 错误**，
其中 `EmitLossResidualInteractionProbeTest` 7 条（5 条跨任务交互 + 2 条闸门判据边界）。
修前同一命令读数是 3685 例 4 失败（另有 6 条 D295 接线红在同一次运行里一并暴露），
逐轮收敛顺序＝接线补回（6 红）→ 粒度判据统一（4 红）→ 闸门收窄（4 红）→ 0。
