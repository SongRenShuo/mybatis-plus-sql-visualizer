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

---

## 六、实施记录（D278，2026-11-29）

### 6.1 待验证前提的实测结论

| # | 前提 | 实测结论 |
|---|---|---|
| V1 | 上提字段不破坏 `SqlGenerator` 分派 | **成立**。`SqlGenerator.generateInternal` 的 `when (statement)` 只按子类分派（`is SelectStatement -> generateSelect` 等），不读 `unknownMethods`。基类只加 `abstract val`，分派零影响。 |
| V2 | 四个 converter 有可复用的未知方法暴露点 | **成立但形态各异**。四个写族 converter 都是「`filterNot` 剔掉 SET/join 专有方法 → 交 `QueryWrapperParser` 解析条件」，所以未知方法名的**唯一权威来源就是 parser 的 `unknownMethods`**（不需要从 `chain.calls` 另收集一遍——那会把已被 converter 正确剔除的方法误报）。`LambdaDeleteConverter` 原样把整链交 parser。 |
| V3 | `EdgeCaseTest.last非法片段_安全忽略` 不会因加留痕变红 | **成立**。基线（改动前）5 例全绿；缺口 E 落地后仍全绿，该用例断言的两件事（条件保留、不产出 LIMIT）逐字未变。 |
| V4 | `MpjQueryConverter.fullJoin` 真的没有实现渲染 | **部分被推翻（重要）**。`fullJoin` 在 `MpjLambdaConverter`（`JoinType.FULL`）与 `MpjJoinSupport`（联表写族）**确有**渲染实现，既有 `SqlPreviewServiceOfficialApiTest.testOfficialApiMpjFullJoinAndStringJoin` 一直绿；**只有字符串版 `MpjQueryConverter.JOIN_METHODS` 缺它**（该集合仅 `leftJoin/innerJoin/rightJoin`）。因此计划册原推荐的「按 `isMpjFamily` 家族分区」**不足以修复头号案例**——MPJ_QUERY 属 MPJ 家族，家族级白名单仍会吞掉 `fullJoin`。改为**按 `WrapperType` 精确分区**（见 6.3）。 |
| V5 | 子查询 sink 不会让父实例 `clear()` 清掉已收集名字 | **成立且已钉住**。`parse()` 改为 `if (unknownSink == null) ownUnknownNames.clear()`；`QueryWrapperParserSubQueryUnknownSinkTest.缺口B_父先收A子查询收B最终两者都在` 用「父链先出现 `statusEq`、子查询再出现 `byKeyword`」的布局断言最终 `[statusEq, byKeyword]`，反向验证时该用例变红。 |

### 6.2 缺口 C：`unknownMethods` 上提基类

- `model/SelectStatement.kt`：`SqlStatement` 新增 `abstract val unknownMethods: List<String>`；`SelectStatement` 原字段改 `override`（参数位置与默认值不变，main 16 处 + test 93 处构造点零改动）。
- `model/UpdateDeleteStatement.kt`：`UpdateStatement` / `DeleteStatement` 各加 `override val unknownMethods: List<String> = emptyList()`（置于参数列表末尾，main 12 + 12 处、test 12 + 4 处构造点零改动）。
- 四个写族 converter 接上 parser 的清单：`LambdaUpdateConverter`、`UpdateJoinConverter`、`LambdaDeleteConverter`、`DeleteJoinConverter`。
- `SqlPreviewService`：
  - `buildWarning` 由 `(statement as? SelectStatement)?.unknownMethods` 改为 `statement.unknownMethods`（全族直取）；**SELECT 的文案与条数逐字未变**。
  - 两条**重建语句**的分支补上清单透传（否则本分支会丢）：`updateEntityConsumed` 分支的 `UpdateStatement(...)`、`deleteConsumed` 分支的 `DeleteStatement(...)`；`countConsumed` 分支原本就有 `unknownMethods = base.unknownMethods`（未改动）。

### 6.3 缺口 D：白名单按 `WrapperType` 分区（不是家族级）

拆成五张集合 + 一个分派函数 `mpjSilentNamesFor(wrapperType)`：

| `WrapperType` | 静默集合 | 依据（converter 实际处理面） |
|---|---|---|
| 全族通用 `SILENT_METHOD_NAMES_COMMON` | `lambda` / `stringQuery` / set 族 / 逻辑删除六方法 | 与家族无关的语义已知项 |
| `MPJ_LAMBDA` | `SILENT_MPJ_LAMBDA` | `MpjLambdaConverter` 逐项有处理（JOIN/UNION/SELECT_ALL/…） |
| `MPJ_LAMBDA_QUERY` | `SILENT_MPJ_LAMBDA_QUERY` | `MpjLambdaQueryConverter` 只剔 `selectIgnore`，其余纯委托 |
| `MPJ_QUERY` | `SILENT_MPJ_QUERY` | **仅** `select/selectAll/selectIgnore/leftJoin/innerJoin/rightJoin` —— `fullJoin/join/union/fill/from/around/on/...` 一律不静默 |
| `UPDATE_JOIN` | `SILENT_MPJ_JOIN_WRITE` | `MpjJoinSupport` 五 join + `setAlias` |
| `DELETE_JOIN` | `SILENT_MPJ_DELETE_JOIN` | 上者 + `delete/deleteAll` |
| 其它（`LAMBDA_QUERY`/`QUERY`/写族/XBATIS/…） | `null` | 无任何 MPJ 专属豁免 |

**计划册 §二修 D 的「必须同时改 `MpjQueryConverter.JOIN_METHODS`」取舍**：本册**未改**该集合，选的是「从白名单移除让它报出来」那条路（计划册原推荐的后者）。理由：本册目标是消灭假阴性，不是补全字符串版 MPJ 的 JOIN 渲染；改 `JOIN_METHODS` 需同步补 `parseJoin` 的 `fullJoin` 分支与测试，属功能补全，超出范围。**残留登记**：`MPJQueryWrapper.fullJoin/union/...` 现在会报红字（可见），但 SQL 里仍没有该 JOIN——功能补全需另立条目。

### 6.4 缺口 E：区分「识别但解析失败」

首批只改三支，每支的 null 语义：

| 分支 | null 的含义 | 是否留痕 | 依据 |
|---|---|---|---|
| `last` | ① 前缀是 `limit` 但形态非法（`limit abc`） | **否** | MP 会原样拼接，本插件不产出 LIMIT 是既有安全口径（`EdgeCaseTest.last非法片段_安全忽略`）；留痕变噪音 |
| `last` | ② 片段根本不是 LIMIT（`last("AND flag = 1")`） | **是** | MP 的原生尾缀透传语义，SELECT 链无从渲染 → 该尾缀真的丢了 |
| `having` | 实参既非可透传非空片段、也非 NestedArg（或嵌套条件全空） | **是** | HAVING 整条消失 |
| `orderByStr` | 有实参但一个 `OrderByItem` 都解析不出（实参不是可用列） | **是** | 排序整条消失；零实参不判失败 |
| 其它分支（`select()` 无参 / `in()` 空集合等） | 正确的空语义 | **否** | 不动（计划册要求逐个判断、不全改） |

两个新私有辅助：`noteParseFailure(call)`（与 else 分支同池去重）、`isLimitPrefixed(call)`（区分 `last` 的两层语义）。

### 6.5 定向测试读数

| 轮次 | 命令 | 读数 |
|---|---|---|
| 基线 | `test --tests EdgeCaseTest` | **BUILD SUCCESSFUL**，5/5 绿（V3 基线） |
| 缺口 C 首轮 | `--tests UnknownMethodsWriteChainTest --tests UnknownMethodsWriteChainPreviewTest` | 10 tests，**2 failed**（PSI 夹具缺本地 Wrapper 桩 → 收集层把 `statusEq` 当伪条件剔掉）。**夹具缺陷，非产品缺陷** |
| 缺口 C 修夹具后 | 同上 | **BUILD SUCCESSFUL**，10/10 绿 |
| 缺口 C 反向验证 | 移除 `LambdaDeleteConverter` 的清单透传 | **1 failed**（`缺口C_LambdaDelete未识别方法带出`） |
| 全量定向（含 B/D/E） | `--tests "converter.*" --tests "model.*"` | **BUILD SUCCESSFUL**，708 tests 全绿 |
| 缺口 B 反向验证 | 移除 `unknownSink` 传参 | **2 failed**（父收A子收B / 仅子查询留痕） |
| 缺口 D 反向验证 | 恢复全局白名单（MPJ 名字对全族豁免） | **5 failed**（含 `fullJoin`/`union`/`fill+from+around`/非 MPJ 收 leftJoin/union） |
| 缺口 E 反向验证 | 移除 `last` 分支留痕 | **3 failed**（last 非 limit 留痕 / 同方法名去重 / 既有产物不变用例） |
| 收口复跑 | `--tests "converter.*" --tests "model.*"` | `BUILD SUCCESSFUL`，708 tests 全绿（见 6.6 后补记） |

**构建产物陷阱（如实记录）**：`compileTestKotlin` 因 Gradle 配置缓存指纹判定 UP-TO-DATE，测试类停在改动前旧字节码上，导致多轮 `NoSuchMethodError: QueryWrapperParser.<init>(...Set, int, DefaultConstructorMarker)`（构造函数签名已变但测试类未重编）。对策：`rm -rf build/classes/kotlin/test`（只删测试类输出，未跑 `clean`）强制重编。**不是代码缺陷**，是增量编译指纹问题。

### 6.6 `WrapperChain(` 195 构造点清点表

清点口径：`grep -c "WrapperChain(" src/{main,test}/kotlin` = **195**（main 14 + test 181，与计划册口径一致）。

| 类别 | 处数 | 结论 | 说明 |
|---|---|---|---|
| `model/WrapperChain.kt` 声明本身 | 1 | **不动** | `data class WrapperChain(` 定义行 |
| psi 层（`WrapperLocator` 3 / `KtWrapperDetector` 2 / `ArgResolver` 2） | 7 | **天然正确** | 只产出 `WrapperChain` 输入模型，不构造语句，与 `unknownMethods` 无关 |
| converter 内「重建链交 parser」 | 6 | **天然正确（但类型必须保真）** | `LambdaUpdateConverter`/`UpdateJoinConverter`/`DeleteJoinConverter`/`MpjQueryConverter`/`MpjLambdaConverter`/`XbatisConverter` 各 1：`WrapperChain(chain.wrapperType, chain.entityClass, conditionCalls)` —— 只换 calls 不动类型，`wrapperType` 保真；缺口 D 的家族判定依赖它，**不得换成 NESTED**（本册未改动这六处） |
| `XbatisConverter.parseConditions` 嵌套链 | 1（另计，`WrapperType.NESTED`） | **天然正确** | `mpjSilentNamesFor(NESTED)` 返回 null，xbatis 收到 MPJ 专属名会报出——正确（xbatis 确实不处理 join/union） |
| test 层 `WrapperChain(` | 181 | **不动** | 均为手工模型夹具；`wrapperType` 已按被测家族填写；本册新增 4 个测试类的构造点已计入 |

> `SelectStatement(` main 16 / test 93、`UpdateStatement(` main 12 / test 12、`DeleteStatement(` main 13 / test 4 的构造点，因新字段带默认值（且 `SelectStatement` 原字段位置未变），**全部零改动**。

### 6.7 未做的事（如实登记）

1. **`MpjQueryConverter.JOIN_METHODS` 未补 `fullJoin`**（未实现字符串版 fullJoin 渲染）——见 6.3 残留登记，属功能补全，另立条目。
2. **缺口 E 未全量铺开**——`selectMax/selectSum/groupBy/orderByAsc/orderByDesc/orderBy` 等分支的 null 语义未逐个审定，按计划册要求只改首批三支。
3. **未跑全量 `testShards`**——按指令只跑定向；全量门禁由主控收口阶段统一执行。
4. **`build.gradle.kts` 的临时 `sandboxContainer` 提交前还原**（见提交记录）。
