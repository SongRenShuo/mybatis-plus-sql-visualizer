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
- 其它矩阵核查结论：`MP-MPJ官方API覆盖矩阵.md` 与 `JPA-Hibernate官方API覆盖矩阵.md` 的状态列是「目标状态」（MP 头部已注明当前快照以 MPJ 清单 §5.6 为准），图例已定义，未发现「留痕记成 ✅」同类行，未改动。**残留待办**：MP 矩阵 §2.2 `selectAll` 行（:197）仍 ✅（目标状态），但本册 §一（D303）实测真实 PSI 下是留痕/前缀错误——待 A 车道 D303 落地后按其结论回填状态说明段，本批不动以免与 A 车道抢同一结论。

### D303（`selectAll` 全链真实 PSI 落地，2026-11-30，分支 `t-d303-selectallchain`，`29d90e045`）

- 改动（2 个生产文件，逐行）：
  - `src/main/kotlin/cn/song/mybatisplus/visualizer/psi/ArgResolver.kt:391-393`：`toWrapperCall` 的 when 分支新增
    `methodName == SELECT_ALL && index == 0 -> resolveJoinClass(expr, resolveVariables)`，
    紧接 `selectFilter` 两条之后；`select` / `selectFilter` / join 等既有规则一行未动（D304 同文件并行改 `select`）。
  - 同文件 `:540-541`：新增 `private const val SELECT_ALL = "selectAll"`。
  - `src/main/kotlin/cn/song/mybatisplus/visualizer/converter/MpjLambdaConverter.kt:113`：调用点改为
    `parseSelectAll(it, mainAlias, table, classToAlias)`（多传 join 别名映射）。
  - 同文件 `:941-985`（`parseSelectAll`）：首参为 `WrapperArg.EntityRefArg` 时，别名取
    `classToAlias[entityClassName] ?: mainAlias` 并委托共享实现 `expandSelectAll`；官方 exclude 变长尾参
    （`selectAll(Class, exclude...)` 从第 2 参起 / 带字符串前缀时从第 3 参起）在展开结果上按 columnName 剔除；
    首参不是实体引用（类名字面量 / 运行期变量）时保留既有「主表全列 + 前缀拼接」口径，无参 `selectAll()` 也走这条。
- P1 核实（`mybatis-plus-join-core-1.5.8-sources.jar`）：`MPJLambdaWrapper.java:222-224` 有无参
  `selectAll()`（`selectAll(getEntityClass())`），MPJ_LAMBDA 上合法，「无参保留现状」的分流判据成立。
  另据 `MPJLambdaWrapper.java:328-346` 的 `getSqlSelect()`：列前缀是 `tableAlias + "." + column`，
  官方 `selectAll(Class, String)` 的字符串是**表别名**（`SelectNormal(..., true, prefix)`）而非列名前缀，
  这正是旧实现产出 `t.aid` 的错误来源。
- 新增用例 `src/test/kotlin/cn/song/mybatisplus/visualizer/converter/SelectAllChainPsiTest.kt`
  （4 条真实 PSI，`BasePlatformTestCase` + `myFixture.configureByText`，主表 `UserEntity` + 联表 `AddressEntity` 别名 `a`）：
  - `selectAll(AddressEntity.class)` → `a.id, a.user_id, a.city`（join 别名）
  - `selectAll(AddressEntity.class, "a")` → 同上
  - `selectAll(UserEntity.class)` → `t.id, t.name`（回归守卫）
  - 无参 `selectAll()` → `t.id, t.name`（回归守卫）
- 读数（先红后绿）：
  - 改前：4 条中 2 红 2 绿。`selectAll(AddressEntity.class)` 实得列 `[id, name]`（主表列）；
    `selectAll(AddressEntity.class, "a")` 实得 `[aid, aname]`（前缀拼进列名）。
  - 改后：4/4 绿；定向 `--tests MpjJoinExt* + SelectAll* + UpdateDeleteMpjConverterTest + EmitLossInteractionProbeTest`
    共 66 条全绿（5 类：21/6/4/32/3）。
  - 反向验证：仅摘 `ArgResolver.kt` 那条规则 → 2 红 2 绿（读数与改前相同）；仅摘 converter 分流
    （保留 resolver 规则、`if (entityArg != null && false)`）→ 2 红 2 绿（同读数）。两处修复缺一不可。
- 未做/残差：
  - 首参是运行期 Class 变量（或类名解析不出）时沿用旧口径（主表全列 + 字符串前缀拼接），未新增留痕；
    与 D298 对 `selectFilter` 的处理口径不同，留待后续统一。
  - 带 exclude 的两种形态本次只保证「按传入实体取列 + 剔除 exclude」，未新增真实 PSI 用例。
  - D307 遗留的 MP 矩阵 §2.2 `selectAll` 状态说明段（`MP-MPJ官方API覆盖矩阵.md:197`）本批未回填，
    结论已具备（真实 PSI 现已按指定实体 + join 别名展开），可随矩阵维护批次一并处理。

### D304（`select(Class, Predicate)` 真实 PSI 落地，2026-11-30，分支 `t-d304-selectpsi`，`bb567094a`）

- 改动（2 个生产文件 + 2 个测试文件，逐行）：
  - `src/main/kotlin/cn/song/mybatisplus/visualizer/psi/ArgResolver.kt:391-399`：`toWrapperCall` 的 when 分支
    新增两条按形态收窄的规则（紧接 `selectFilter` 两条之后）：
    `methodName == SELECT && index == 0 && expr is PsiClassObjectAccessExpression ->`
    `(resolveJoinClass(...) as? EntityRefArg) ?: ValueArg(Placeholder(expr.text))`，
    以及 `methodName == SELECT && index == 1 && expr is PsiLambdaExpression -> resolveSelectPredicate(expr)`。
    首参类解析不出时给**无片段占位符**（不是类名字面量），从源头杜绝 `SELECT AddressEntity` 伪列。
  - 同文件 `:549-550`：新增 `private const val SELECT = "select"`。
  - `src/main/kotlin/cn/song/mybatisplus/visualizer/converter/QueryWrapperParser.kt:293-316`：`select` 分支的
    else 路径补保底留痕——有实参却「零列产出」或「首参不是合法列」→ `noteParseFailure(call)`；
    `select()` 无实参仍是合法的全列语义（不进留痕）。`select(Class, Predicate)` 命中分支
    （classRef + predicate 均解析）一字未动，`select(i -> false)` 过滤出零列仍不留痕。
  - 同文件 `:1465-1478`：`selectColumnArgs` 的逐实参判定抽成 `selectArgAsColumn`，保底判据与列产出
    共用同一函数（避免「首参判据」和「实际产出」两处各写一份而漂移）。
  - `src/test/kotlin/cn/song/mybatisplus/visualizer/converter/SelectClassPredicatePsiTest.kt`（新增，6 条真实 PSI）：
    MPJ `select(AddressEntity.class, 黑名单/白名单 lambda)`、MP 本体 `QueryWrapper.select(Class, Predicate)`、
    回归守卫 `select("name", "status")` / `select(UserEntity::getName)`、首参 Class 变量留痕。
  - `src/test/kotlin/cn/song/mybatisplus/visualizer/converter/SelectFilterClassArgPsiTest.kt:181-182`：
    D299 留痕粒度升级后未同步的旧断言（`contains("selectFilter")` 对不上 `selectFilter(entityClass, …)`）
    顺手修正为 `any { it.startsWith("selectFilter") }`。**该红在基线 `1fdcf5a6a` 上已存在**（单跑该类
    4 条中 1 红），不是 D304 引入。
- 读数（先红后绿）：
  - 改前：新用例 6 条中 4 红 2 绿。三个正例实得列集都是伪列 `[AddressEntity]`（期望 `[user_id, city]` /
    `[city]`）；Class 变量用例 `unknownMethods=[]`（期望有 `select(...)` 留痕）。两条回归守卫已绿。
  - 改后：新用例 6/6 绿；定向 `SelectClassPredicatePsiTest + SelectFilterClassArgPsiTest + SelectAllChainPsiTest
    + QueryWrapperParserSelectTest + UnknownMethodsStructuralBranchTest + UnknownMethodsParseFailureTest
    + MpjJoinExtConverterTest + UpdateDeleteMpjConverterTest` 共 121 条全绿（8 类：6/4/4/18/24/12/21/32，
    0 fail / 0 err / 0 skip）。
  - 反向验证（成对）：
    - 仅摘 `ArgResolver` 两条 select 规则（保留 parser 保底）→ 6 条中 3 红 3 绿：三个正例回到
      `[AddressEntity]` 伪列；Class 变量用例仍绿（保底独立生效）。
    - 仅摘 parser 保底（保留 resolver 规则）→ 6 条中 1 红 5 绿：Class 变量用例 `unknownMethods=[]` 失守，
      其余五条绿。两处修复缺一不可。
- 未做/残差：
  - 传入类是**已 join 的关联表**时，官方用该联表别名做列前缀；本层 `selectColumnsByPredicate` 仍用
    wrapper 自身别名（与 D298 `selectFilter`、D303 计划册同源残差）。把 `classToAlias` 穿进
    `QueryWrapperParser` 可统一，但会连带改 `selectFilter` 的别名口径且官方 `Query.select` 的
    `getIndex()/getAlias()` 语义需要另行取证，本批不做，按残差登记。
  - 首参 `Class` 是运行期变量、或 `select(R...)` 传数组/集合变量时，列集静态不可知：现在会留痕
    （不再出伪列），但没有真实 PSI 用例钉「留痕文案」以外的形态。
  - `select` 单参类字面量（非官方两参签名）现在会走「零列 + 留痕」而不是伪列；若后续确认 MPJ
    存在 `select(Class)` 重载，需要单独立项实现按类展开。
### D306（Querydsl 两处静默，2026-11-30，分支 `t-d306-querydsl`，`fd47649a8`）

- 改动文件：`src/main/kotlin/cn/song/mybatisplus/visualizer/converter/QuerydslConverter.kt`（`:220-233` select 投影、`:608-621` BooleanBuilder 初始谓词）、`src/test/kotlin/cn/song/mybatisplus/visualizer/converter/QuerydslResidualTraceTest.kt`（+5 例、stub 补两参构造器）。
- **D306a**：`booleanBuilderCondition` 的 initializer 改为按 PSI 类型分两支——`PsiNewExpression` 取构造器实参首项、`PsiMethodCallExpression` 取调用实参首项（后者是既有行为，`new BooleanBuilder().and(pred)` 走这支）。解析失败且谓词叶子自己没留痕时补 `ctx.traceUnparsed("BooleanBuilder", arg)`（与 orderBy/groupBy 同池）。无参 `new BooleanBuilder()` 的 `argumentList` 为空 → `firstOrNull()` null → 零初始谓词、零留痕，回归守卫用例钉住。
- **D306b**：`select` / `selectDistinct` 的实参 `resolvePath` 返回 null 时显式 `ctx.traceUnparsed(entryName, arg)` 后 `continue`，不再 `?.let{}` 吞掉。`select` 在 `STRUCTURAL_TRACE_METHODS` 里，留痕不会触发 `shouldRefuseConditionless`（有意：投影丢失 ≠ 条件丢失），判据表未改。
- **实测推翻计划前提（§四 D306b「全失败 → SqlGenerator 回退全部列」）**：本 converter 里该回退**不可达**——`select` 的实体表名唯一来源就是投影路径反查（`QuerydslConverter.kt:234-238`），全部投影失败 → `entityClass` 为 null → `convert` 返回 null，走既有「认不出实体就不是我的链」探针语义，压根不产出预览。留痕在 bail-out 前已入池但预览为 null、不可见；用例 `testD306bSelectAllFailureProducesNoPreview` 钉住「绝不静默产出全列 SELECT」这一更强结论。未改 `SqlGenerator`。
- 读数：`./gradlew test --tests "cn.song.mybatisplus.visualizer.converter.QuerydslResidualTraceTest" -Pkotlin.compiler.execution.strategy=in-process` → `tests="14" skipped="0" failures="0"`（全类，含既有 Q1~Q7 与反例守卫）。反向验证：临时摘掉两处新分支 → 3 例红（`testD306aConstructorInitialPredicateRendersWhere`(:365)、`testD306aUnresolvableConstructorPredicateIsReported`(:421)、`testD306bSelectPartialFailureReportsAndKeepsResolvedColumns`(:460)），恢复后复绿；两条守卫例（空构造零谓词、select 全失败无预览）修前后同绿属预期。
- 未做项与理由：`new BooleanBuilder()` 无参/`select` 全失败两种形态只加守卫不加留痕（L125 成对判据：合法形态必须放行）；§四「可选（低优先）」登记的 MPJ `MpjQueryConverter.mapNotNull` 与 `QueryWrapperParser` 的 `select` 空实参静默按计划本批不做。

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

## 八、后账：`supportsUpdateLimit` 逐款真机复核 + openGauss 族翻转（2026-11-30，D308 已落地 `02cdd05ed`）

D305 交付时把 `Dialect.supportsUpdateLimit` 定为「默认跟随 `supportsDeleteLimit`」，KDoc 里自认是
**族级推定、未逐款真机复核**。本节把这一档补成逐款证据，并把 openGauss 族的 `DELETE/UPDATE ... LIMIT`
从「语义未验证、保守判无」翻成支持。

### 8.1 探针判据（先做对照，再信读数）

- **语法层**：对**不存在的表**执行 `UPDATE zzz_probe_no_such_table SET a=1 WHERE 1=0 LIMIT 1`——
  报「表/关系不存在」= 语法被接受，报「语法错误（near LIMIT）」= 不支持。对照：MariaDB 上另跑
  「尾部塞 `FOO`」得 `ERROR 1064`，证明判据能把两种错分开。
- **语义层**：**临时表**探针——`CREATE TEMPORARY TABLE` 只要 TEMP 权限（**不需要 `public` 的 CREATE**，
  这正是 2026-10-29 卡住的根因），3 行表跑 `UPDATE ... LIMIT 1` 断言只改 1 行、`DELETE ... LIMIT 1`
  断言只删 1 行。

### 8.2 读数（2026-11-30）

| 方言 / 实例 | `UPDATE ... LIMIT 1` | `DELETE ... LIMIT 1` |
|---|---|---|
| MySQL 8.4.6（DBX 20084） | 语法接受 | 语法接受 |
| MariaDB 10.11.11（测试服务器 xc3-mariadb） | 语法接受（对照 1064） | — |
| DM8（DBX 20096） | 语法接受 | — |
| OceanBase CE 4.3.5 MySQL 模式（25881） | 语法接受 | — |
| **openGauss 5.0.0**（20105） | **改 1 行** | **删 1 行（余 2）** |
| **GaussDB Kernel 503.1.0**（25882） | **改 1 行** | **删 1 行** |
| **PanWeiDB V3.0 B / A**（26100 / 26101） | **改 1 行** | **删 1 行** |
| PEV-openGauss 26000 | 改 1 行 | — |
| **Vastbase G100 V3.0 A / B**（25432 / 25433） | **改 1 行** | 删 1 行（此前已验） |
| HighGo 6.0.1（25866） | **拒绝**（`syntax error at or near "LIMIT"`） | — |
| KingBase V8（DBX 20097） | **拒绝**（同上） | **拒绝**（同上） |
| GoldenDB | 未验证 | 未验证（无可用实例） |

Vastbase 两台此前「A 引擎挂死（容器 Up、端口可连、SQL 30s 无响应）、B 引擎进程未运行」，
本轮 `docker restart` 两个容器后恢复（重启后引擎正常拉起、探针通过）。

### 8.3 落点

1. `Dialect.supportsUpdateLimit` 的 KDoc 换成逐款证据表（语法列 + 语义列 + 未验证原因）。
2. `OpenGaussDialect` / `GaussDbDialect`：`supportsDeleteLimit` 与 `supportsUpdateLimit` 都翻 true，
   KDoc 写明语义读数与「商用 GaussDB V2.0-10.x 未直连、按同内核推定」这一档。
3. `HighGoDialect` / `KingBaseDialect` 保持 false（真机语法拒绝）；`GoldenDB` 保持继承（无实例）。
4. 用例更新：
   - 新增 `DialectTest.D305_supportsUpdateLimit_方言面与真机证据一致`（方言面 + UPDATE ⊆ DELETE 不变式 +
     HighGo/KingBase 两条对照），反向验证时临时给 Vastbase 加 `= false` → 1 红，清除后复绿；
   - `DialectXcFamilyTest` 券 02 由 `assertFalse` 翻 `assertTrue` 并改注释（记语义读数）；
   - `DialectCapabilitiesTest` 的「判无说明」覆盖从 openGauss 族**移到 PostgreSQL**（判据与呈现路径不变），
     另加一条 `D308_openGauss族_DELETE_LIMIT翻为支持且不留假缺口` 钉住翻转后不再有假缺口。

### 8.4 结论

- 「PG 派生 ⇒ 一律拒绝」不成立：openGauss 族接受且语义生效，HighGo / KingBase 拒绝——**必须逐款实测**。
- 翻转的方向性理由：写语句**少渲染** LIMIT 会让预览比用户语句宽，用户照预览复制就多改多删；
  多渲染则最坏是执行时报语法错（无数据损失）。所以「已证语义成立」的一侧要尽快翻 true。
- 遗留：GoldenDB 仍无可用实例（`supportsUpdateLimit` 按 MySQL 兼容族继承 true，
  `supportsDeleteLimit` 本来就 true）；拿到实例后按同一套临时表探针复核即可。
