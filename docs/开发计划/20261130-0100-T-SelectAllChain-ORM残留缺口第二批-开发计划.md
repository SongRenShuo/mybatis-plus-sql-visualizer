# T-SelectAllChain 与 ORM 残留缺口第二批（开发计划）

- **立项日期**：2026-11-30
- **基线**：集成分支 `t-emit-residual-integrate`（含 D295~D302，等合 master）
- **编号声明**：本册新占 **D303 ~ D307**（D303 起；实测 D303~D307 未被占用，
  T-GetterNamer 计划册里出现过的 D303 是它的「下一全新编号」指针，非实际占用）。
- **上游**：T-EmitLossResidual（D295~D302）收口时由三路实施代理与两路侦察登记的残留，
  本轮经两路侦察逐条证伪后立项。

## 〇、侦察推翻了 3 条登记

| 登记 | 结论 |
|---|---|
| EasyQuery `where(o -> {})` 空 lambda 被误判零产出并拒绝 | **不成立**：空 lambda 不产生 `unknownMethods`，D295 闸门判据为 false，不会拒绝 |
| EasyQuery `rangeClosed(null, null)` → `BETWEEN NULL AND NULL` | **不成立为真缺口**：与 MP 运行时行为一致（都绑两个 null），且该写法无意义 |
| 「D301 的 `select` 投影静默」是 MPJ | **归属错误**：D301 那条是 **Querydsl**；MPJ 另有同等静默路径（低频） |

另有三条被侦察**扩大**（见各节）。

## 一、D303 —— `selectAll` 全链在真实 PSI 下是「留痕」而非「正确展开」

### 发现（比登记严重）

登记只说「`MpjLambdaConverter.parseSelectAll` 忽略首参 Class」。侦察实测发现**两层问题**：

1. **`ArgResolver` 根本没有 `selectAll` 的类参规则**（grep `selectAll` 在 `ArgResolver.kt` 为空）。
   真实 PSI 下 `selectAll(Address.class, "a")` 首参是 `PsiClassObjectAccessExpression` → 走
   `resolve` 的 `else` → `ValueArg(Literal("AddressEntity"))`，**不是 `EntityRefArg`**。
2. 而 D294 的共享实现 `WrapperConverter.expandSelectAll` 第一行就是
   `(call.args.getOrNull(0) as? WrapperArg.EntityRefArg)?.tableInfo ?: return null`
   （`WrapperConverter.kt:194-195`）——**所以它对 MPJ_QUERY / MPJ_LAMBDA_QUERY 也只能返回 null 并留痕，不会正确展开。**

⇒ **D294 的修复在真实 PSI 全链路上是部分无效的**：`SelectAllCapabilityGapTest` 用手工构造的
`WrapperArg.EntityRefArg(addressTable)` 绕过了 `ArgResolver`，属「夹具可达、真实不可达」。
全仓没有任何 `selectAll` 的真实 PSI 端到端用例。

3. `MpjLambdaConverter`（MPJ_LAMBDA，联表）**没有调用 `expandSelectAll`**，仍是旧的
   `parseSelectAll`（`:948-960`）：首参完全不读、第二参被当**列名前缀**拼进 `columnName`
   → `selectAll(Address.class, "a")` 产出 `t.aid`（该是 `a.id`）。

### 要做

1. `ArgResolver.toWrapperCall` 补：`methodName == "selectAll" && index == 0 -> resolveJoinClass(...)`。
   **必须先做**，否则复用 `expandSelectAll` 会连「主表 selectAll 碰巧对」也退化成留痕。
2. `MpjLambdaConverter` 分流：
   - **无参 `selectAll()`** 保留现状（MPJ_LAMBDA 确实有无参全列重载；整体换成 `expandSelectAll`
     会让嵌套 join/from 里的 `selectAll()` 回归成留痕）
   - 带 Class 的形态走共享实现，但**联表实体的别名要取 join 别名**（`classToAlias`）而非 `mainAlias`
3. 真实 PSI 用例至少 4 条：`selectAll(Joined.class)`、`selectAll(Joined.class, "a")`、
   `selectAll(Main.class)`、无参 `selectAll()`（回归守卫）。

### 待验证前提

- P1：无参 `selectAll()` 在 MPJ_LAMBDA 上是否真的合法（侦察说「确实有」，实施前用 MPJ jar 复核）。
- P2：`classToAlias` 在 `MpjLambdaConverter` 里的可用性（`buildAliasToTable` 已存在，确认能复用）。

## 二、D304 —— `select(Class, Predicate)` 真实 PSI 下产出伪列且谓词全丢

### 发现（登记被误判为「已修」）

D298 报告说修了 `select(Class, Predicate)`，但：
- D298 只改了 `QueryWrapperParser` 的 `select` 分支（`classRef is EntityRefArg && predicate is PredicateArg`）
- **`ArgResolver` 只为 `selectFilter` 注册了类参/谓词规则**，没有 `select`
- ⇒ 真实 PSI 下两个 `as?` 都 null → 走 `selectColumnArgs` → 首参变成
  `ColumnRef("AddressEntity")`（伪列）、谓词落 `argAsColumn` 的 else → **整段丢**
- ⇒ **D298 那行改动对 `select` 是死代码**

`SelectFilterClassArgPsiTest` 的 4 条用例全用 `selectFilter`，没有一条用 `select` —— 这就是没被发现的原因。

### 严重度上调

「MPJ 官方把 `select(Class, Predicate)` 标了 `@Deprecated`（推荐 `selectFilter`）」不能作为不修的理由：
**同一分支还服务 MyBatis-Plus 本体的 `QueryWrapper.select(Class, Predicate)`**（`QueryWrapperParser.kt:291`
注释写的是「MP 3.4.3.2+」），那个入口并未废弃。产物是伪列 + 静默丢谓词，正确性与可见性双失。

### 要做

1. `ArgResolver.toWrapperCall` 加**按形态收窄**的规则（避免误伤 `select("col")` / `select(Entity::getX)`）：

```kotlin
methodName == "select" && index == 0 && expr is PsiClassObjectAccessExpression -> resolveJoinClass(...)
methodName == "select" && index == 1 && expr is PsiLambdaExpression -> resolveSelectPredicate(...)
```

2. 补真实 PSI 用例（`select(AddressEntity.class, s -> ...)` 白/黑名单各一）。
3. 保底：即使解析不出，也不许静默出伪列——至少 `noteParseFailure`。

### 残留（与 D298 同源，不另修）

传入类是已 join 的关联表时，官方用该联表别名做列前缀；本层拿不到 join 别名表，仍用 wrapper 自身别名。

## 三、D305 —— `UpdateStatement` 无 `limit`，写语句的 limit 静默丢弃

### 发现

- `UpdateStatement`（`model/UpdateDeleteStatement.kt:20-30`）**没有 `limit` 字段**，而
  `DeleteStatement` 有（`:74-84`）。
- **MDS `update(...).limit(n)`**：`MdsConverter` 把 limit 收进 `ctx.limit`（`:209`），
  构造 `UpdateStatement` 时不传（`:247-251`）→ 丢。
- **MDS `deleteFrom(...).limit(n)`**：同样不传 `ctx.limit`（`:246`），而 `DeleteStatement` 有字段、
  生成器也会渲染 → **这条更好修，一并做**。
- **EasyQuery `updatable(...).limit(n)`**：`ctx.limit` 有（`:233`），`updatePreview` 两处构造都不传
  （`:381-385`、`:403-407`），而 `deletePreview:427` 传了。
- **官方能力核实**：MySQL 单表 `UPDATE ... LIMIT n` 合法；MyBatis Dynamic SQL 的
  `AbstractUpdateDSL` 确有 `limit(long)` / `limitWhenPresent`。EasyQuery 官方 update 文档**没有**
  `updatable(...).limit(n)`（这条前提存疑，实施前要复核，不成立就别做这半边）。

### 顺带纠正一处事实错误

`sql/DialectCapabilities.kt:140` 注释写「`UPDATE ... LIMIT` 不在本能力范围（MySQL 亦不支持）」——
**MySQL 单表 UPDATE 是支持 LIMIT 的**，这句会误导后续修复。

### 要做

1. `UpdateStatement` 加 `limit: LimitClause? = null`（默认参数，全仓 12 处构造点零改动）。
2. `SqlGenerator.generateUpdate` 末尾按新 `Dialect.supportsUpdateLimit`（仅 MySQL 族）渲染。
3. `MdsConverter` 的 update **与 deleteFrom** 都补传 `ctx.limit`。
4. `EasyQuery.updatePreview` 补传 `ctx.limit`（**先复核官方有没有这个 API**，没有就只做 MDS 半边并在报告里说明）。
5. 纠正 `DialectCapabilities.kt:140` 注释。

### 待验证前提

- P1：EasyQuery `updatable(...).limit(n)` 是否真实存在（侦察说存疑）。
- P2：多表 `UPDATE ... JOIN ... LIMIT` 在 MySQL 不合法——渲染时要按 joins 是否为空守门。

## 四、D306 —— Querydsl 两处静默

### D306a：`new BooleanBuilder(pred)` 初始谓词丢失（既有缺陷，M44 引入）

`QuerydslConverter.kt:576-577`：

```kotlin
val initPredicate = (variable.initializer as? PsiMethodCallExpression)
    ?.argumentList?.expressions?.firstOrNull()?.let { parsePredicate(it, ctx, depth + 1) }
```

`new BooleanBuilder(pred)` 的 initializer 是 `PsiNewExpression`，`as? PsiMethodCallExpression` **恒为 null**
→ 初始谓词丢。更糟：若变量无 `.and/.or` 引用，`conditions` 空且无留痕 → **静默产出无 WHERE 的 SELECT**。

对照：`new BooleanBuilder().and(pred)` 能解析（initializer 是 `.and(pred)` 调用）。

要：initializer 分两支（`PsiNewExpression` 取构造器首参 / `PsiMethodCallExpression` 取首参），
并给「初始谓词解析失败」补 `traceUnparsed`。

### D306b：`select(...)` 投影失败仍静默（D301 的「未做」）

`QuerydslConverter.kt:216-219`：`resolvePath(arg, ctx, 0)?.let { ... }` —— 返回 null 就静默跳过。
全失败时 `selectColumns` 空 → `SqlGenerator` 无条件回退「全部列」，投影语义静默替换。
改法：显式分支 + `ctx.traceUnparsed("select", arg)`（与 Q1/Q6 同一池，约 3 行）。

### 可选（低优先，本册不做但登记）

MPJ 族另有同等静默：`MpjQueryConverter.kt:61-66` 的 `mapNotNull`、`QueryWrapperParser` 的
`select` 分支在 `selectColumnArgs` 返回空时无 `noteIfEmpty`（相邻的 `selectMax/Sum/...` 都有）。
正常写法是字面量/方法引用，只有运行期表达式才触发，收益中等偏低。

## 五、D307 —— 覆盖矩阵与代码不符（纯文档债）

`docs/架构设计/其他ORM官方API覆盖矩阵.md` 多处 ✅ 与代码不符：

| 矩阵位置 | 标记 | 代码实况 |
|---|---|---|
| `:143` §4 `whereObject(dto)` | ✅ EQ5 | `EasyQueryConverter` 只 `note(segment)`，不解析 |
| `:149` §4 `union` | ✅ EQ5 | 同上，仅留痕 |
| `:120` §3 `lower/upper/trim/substring/concat` | ✅ QD2 | `resolvePath` 只走 `PsiReferenceExpression`，receiver 是方法调用时返回 null |
| `:196` §7 `groupBy/having/fetchFirst/offsetWhenPresent/union/join` | ✅ DS1 | 全部落 `else -> noteUnparsed`（6/8 不符） |
| `:197` §7 `insert/insertMultiple/insertSelect` | ✅ DS5 | `ENTRY_METHODS` 无 insert 族 |
| `:116` §3 `join/innerJoin/leftJoin/...` | ✅ QD1 | 只置 `joinSegmentSeen` + 打注释，不建模 |

### 要做

1. 上述行降为 🟡（仅留痕/部分）或 ⬜（未做）。
2. 矩阵顶部新增「标记口径」小节，明确 **✅=真渲染 / 🟡=留痕或部分 / ⬜=未做**。
   —— 这是根因：矩阵没定义口径，导致「留痕」被写成「支持」。
3. 顺带核对：`docs/架构设计/` 下其它矩阵若有同类问题一并处理（同类缺陷全仓一起修）。

## 六、车道划分与并发

| 编号 | 车道 | 主要文件 | 依赖 |
|---|---|---|---|
| D303 | A | `ArgResolver.kt`、`MpjLambdaConverter.kt`、`WrapperConverter.kt` | 无 |
| D304 | A | `ArgResolver.kt`、`QueryWrapperParser.kt` | 与 D303 同文件 → **同一路串行** |
| D305 | B | `UpdateDeleteStatement.kt`、`SqlGenerator.kt`、`MdsConverter.kt`、`EasyQueryConverter.kt`、`DialectCapabilities.kt` | 无 |
| D306 | C | `QuerydslConverter.kt` | 无 |
| D307 | D | 文档 ×1-2 | 无 |

**四路并行**（A/B/C/D 文件零重叠；A 内部 D303→D304 串行）。

## 七、实施记录

### D307（覆盖矩阵口径与代码对齐，2026-11-30，分支 `t-d307-matrix`，`16ad4fd11`）

- 改动文件：`docs/架构设计/其他ORM官方API覆盖矩阵.md`（唯一入库改动，纯文档；未碰 `src/`，未跑 gradle）。
- 新增「标记口径（读本矩阵前必读）」节：✅=真渲染 / 🟡=留痕或部分 / ⬜=未做，并写明 `ctx.note` / `noteUnparsed` 的「留痕」不等于支持；头部图例同步改写指向该节；§11 填写规则补「改 ✅ 前须确认为真渲染」。
- §五 六处逐条降级（✅→🟡，备注写代码实况并带 `file:line`）：
  - §3 QD1 `JPAQuery 链`（原 :116）：join 族只置 `joinSegmentSeen` + 注释（`QuerydslConverter.kt:204`、`:229`）。
  - §3 QD2 `lower/upper/trim/substring/concat`（原 :120）：`resolvePath` 只沿 `PsiReferenceExpression` 走，方法调用 receiver 返回 null（`QuerydslConverter.kt:641`），谓词进留痕（`:558-566`）。
  - §4 EQ5 `whereObject(dto)`（原 :143）：只 `ctx.note(segment)`（`EasyQueryConverter.kt:253`）。
  - §4 EQ5 `union`（原 :149）：同一 `note` 分支（`:253`）；limit/distinct 真渲染（`:233-234`）。
  - §7 DS1 `groupBy/having/fetchFirst/offsetWhenPresent/union/join`（原 :196）：仅 orderBy/limit 真渲染（`MdsConverter.kt:208-209`），其余落 `else -> noteUnparsed`（`:222-223`）。
  - §7 DS5 `insert/insertMultiple/insertSelect`（原 :197）：`ENTRY_METHODS` 仅 select/selectDistinct/deleteFrom/update（`:104`），insert 族整链不认领。
- 同口径顺带核实并降级 3 行：QD2 `SimpleExpression`（原 :118，eqAny/eqAll 只留痕、count/countDistinct 未建模）、QD2 `ComparableExpression`（原 :119，min/max/coalesce 未建模）、DS3 谓词面（原 :194，已建模 20 个而非 50+，`MdsConverter.kt:113-137`、`:368`）。
- §0 交付快照补「2026-11-30 口径复核」括注；§13 新增 2026-11-30 变更条目（汇总 9 行降级与依据）。

### D305（UpdateStatement 补 limit，2026-11-30，分支 `t-d305-updatelimit`，代码提交 `a58a619e5`）

- 改动落点（行号为提交后）：
  - `model/UpdateDeleteStatement.kt:19-37`：`UpdateStatement` 追加 `limit: LimitClause? = null`（**参数表末尾**，既有构造点零改动；KDoc 对齐 `DeleteStatement.limit`）。
  - `sql/Dialect.kt:236-260`：新增 `supportsUpdateLimit: Boolean get() = supportsDeleteLimit`，不新增 `Capability` 枚举成员（避免 i18n 键 ×2 / 矩阵 / 文档表守卫的连带成本）；KDoc 明写「单表 `LIMIT row_count`、不支持 `LIMIT offset, count`、多表非法」三条边界，以及「族级推定、真机发现不一致时在方言类覆写」。
  - `sql/SqlGenerator.kt:247`、`:296-322`：`generateUpdate` 末尾走 `renderUpdateLimit`。守门三档：方言支持 + `joins.isEmpty()` + `tableAlias == null` + `offset == null` 才渲染 `LIMIT n`；「方言支持但形态不允许」的两种（联表 / 带别名 / OFFSET）在 SQL 末尾追加注释留痕（`/* 联表 UPDATE 不支持 LIMIT，未渲染 */` 等），不静默丢；方言不支持按 DELETE LIMIT 既有策略静默省略。
  - `converter/MdsConverter.kt:249-262`：`deleteFrom` 与 `update` 都补传 `ctx.limit`（deleteFrom 此前只是纯接线漏传）。
  - `converter/LambdaUpdateConverter.kt`、`converter/UpdateJoinConverter.kt`：**实施中发现的同族缺口**——两处都把 `last` 整段剔出 `QueryWrapperParser` 的输入链，导致 `parsed.limit` 恒为 null；`last("LIMIT n")` 在单表 LambdaUpdate 上是合法 MP 写法，此前静默丢。现改为把 `last` 留给解析器，非 limit 的 last 仍由 `rawTailFragment` 渲染，解析期那条红字按 `isRawTailLabel` 滤掉（与 `LambdaDeleteConverter` 的 D297 口径逐字对齐），并通过 `limit = parsed.limit` 带出。`UpdateJoin` 的联表形态被生成器注释留痕。
  - `execute/DmlImpactEstimator.kt:29`、`:82-100`、`:110-123`：`planFor` 的方言判据由硬编码 `supportsDeleteLimit` 改为 `limitSupported` 入参（DELETE 传 `supportsDeleteLimit`，UPDATE 传 `supportsUpdateLimit`）；UPDATE 的 `limitRows` 只在 `offset == null` 时取（与生成器渲染产物同形，避免「试算说 n 行、实际全改」的错读数）；联表 UPDATE 仍先判 `NotApplicable`。
  - `sql/DialectCapabilities.kt:136-147`：纠正「`UPDATE ... LIMIT` 不在本能力范围（MySQL 亦不支持）」为「本判定只管 DELETE；UPDATE 支持面由 `Dialect.supportsUpdateLimit` 判定」。
- **EasyQuery 半边未做（有取证）**：本机 `.m2` 有 easy-query **3.2.16** 源码包，`sql-core-3.2.16-sources.jar` 的 `com.easy.query.core.basic.api.update.Updatable` 族（`Updatable` / `EntityUpdatable` / `ExpressionUpdatable`）**均无 `limit` 方法**（`grep -rn limit .../entity/update/` 零命中），`updatable(...).limit(n)` 不是官方 API。故 `updatePreview` 两处构造保持不传 `ctx.limit`，改动仅限 MDS/MP 两族。
- 用例与读数（定向）：
  - 新增 `src/test/kotlin/.../converter/WriteLimitD305Test.kt` 四类 **13 条**：生成器/方言/形态守门 6 条（MySQL 单表渲染 `LIMIT 10`、Oracle 不渲染、联表/别名/OFFSET 不渲染且注释留痕、能力默认跟随）、Wrapper 链接线 2 条、DML 影响面 3 条（MySQL 收窄 10、Oracle 不收窄、联表判不适用）、MDS 真实 PSI 2 条（update/deleteFrom 的 limit 进模型且 SQL 带 LIMIT）。
  - 改后定向全绿：上述 13 条 **13/0**。含既有回归 `DeleteTailLimitTest`(9)、`DmlImpactEstimatorTest`(13)、`MdsConverterTest`(7)、`UpdateWrapperConverterTest`(1)、`MdsResidualEmitTraceTest`(12)、`UpdateJoinDeleteJoinConverterTest`(11)，合计 **66/0**。
  - 反向验证（必做，已做）：临时把 `renderUpdateLimit` 的渲染行换成 `Unit`（打 `RED PROBE D305` 标记）→ **3 红**（`UpdateLimitGeneratorD305Test.D305_MySQL单表UPDATE带limit渲染LIMIT`、`UpdateTailLimitWrapperD305Test.D305_LambdaUpdate的last_LIMIT进语句模型并渲染`、`MdsWriteLimitD305Test.testD305MdsUpdateLimitEntersModelAndSql`；`10 tests completed, 3 failed`）；恢复后复跑 **13/0 全绿**，RED PROBE 标记已清除。
- 未做/边界：
  - 方言族级推定（Dm / Vastbase / GoldenDb / OceanBase 的 UPDATE LIMIT 与 DELETE LIMIT 同面）**未逐款真机复核**，按任务口径继承 `supportsDeleteLimit`；偏移/联表形态由生成器统一守门，不依赖方言覆写。
  - EasyQuery 半边（见上，官方 API 不存在）。
  - 本轮未跑全量门禁（按任务纪律交收口/CI）。
- 其它矩阵核查结论：`MP-MPJ官方API覆盖矩阵.md` 与 `JPA-Hibernate官方API覆盖矩阵.md` 的状态列是「目标状态」（MP 头部已注明当前快照以 MPJ 清单 §5.6 为准），图例已定义，未发现「留痕记成 ✅」同类行，未改动。**残留待办**：MP 矩阵 §2.2 `selectAll` 行（:197）仍 ✅（目标状态），但本册 §一（D303）实测真实 PSI 下是留痕/前缀错误——待 A 车道 D303 落地后按其结论回填状态说明段，本批不动以免与 A 车道抢同一结论。