# 同类缺口收敛：解析层「静默丢内容」全族扫面（T-SilentLossSweep，D284）

- **日期**：2026-11-29 04:00
- **编号声明**：主控逐号 grep 实测 `for n in $(seq 280 300); grep -rl "D$n\b" docs/`。**D280/D281/D283 命中的是 D278/D279 两册里的「下一全新 D280/D281/D283」指针句，不是正文占用**（按仓内立项纪律「计划册的下一全新是预订指针不是占用」）。本册新占 **D284 / D285 / D286 / D287**（下面四个子任务各一号）；下一全新 **D288 / V256 / O-171**。
- **来源**：D278 合并后主控复盘（`51e57cc00`）时记的两条「未做」项，加上系统扫面新发现的同类形态。
- **本册与 D278 的关系**：D278 修的是「**未识别**方法要可见」。本册修的是「**已识别但产出为空/产出错误**」——D278 的可见性机制对这类完全无效，因为它们既不在 `unknownMethods` 里，也不该进（方法名是认识的）。

---

## 一、根因：一条统一机制，四种表现

D278 之后，链路是：

```
PSI 收集 → WrapperChain.calls → converter 剔除面 → QueryWrapperParser.parseInternal 的 when
                                        ↓                        ↓
                                  剔除=已处理            命中分支=产出
                                                              未命中=进 unknownMethods
                                                              白名单=静默
```

**漏洞都在「命中分支但产出为空/产出错」这一格**：分支被命中了，所以名字不进 `unknownMethods`；但产出是空的或错的，用户看到的东西仍然是少的或错的，而且**没有任何提示**。

主控逐文件核实，共四种表现（下面四节）。每一条都给了源码级证据，实施前请先复核。

---

## 二、缺口 1（D284）：`MpjQueryConverter` 的字符串版 JOIN 家族能力面不全

### 现状（主控核实）

`MpjQueryConverter.kt:110`：

```kotlin
private val JOIN_METHODS = setOf("leftJoin", "innerJoin", "rightJoin")
```

`parseJoin`（`:93-98`）：

```kotlin
val type = when (call.methodName) {
    "leftJoin" -> JoinType.LEFT
    "innerJoin" -> JoinType.INNER
    else -> JoinType.RIGHT          // ← 兜底是 RIGHT
}
```

**两个独立问题**：

1. **`fullJoin` 缺失**：`MPJQueryWrapper.fullJoin(...)` 不在 `JOIN_METHODS`，落到 `restCalls` → 交给 parser → parser 无 `fullJoin` 分支 → 落 else。
   D278 之后它会进 `unknownMethods`（`SILENT_MPJ_QUERY` 不含 `fullJoin`），所以**会报红字**——
   但 SQL 里仍然没有这个 JOIN。这是 D278 明确登记的「可见但未补全」项。
2. **`else -> JoinType.RIGHT` 是隐患**：若有人把 `fullJoin` 直接加进 `JOIN_METHODS` 而不改 `when`，
   它会静默渲染成 **`RIGHT JOIN`**——比缺 JOIN 更糟（语义错但不报错）。

**另外**：`join("FULL JOIN", ...)` 这类自定义关键字形式，`MpjQueryConverter` 完全没有等价物
（`MpjLambdaConverter:506` 有）。

### 修法

- `JOIN_METHODS` 补 `fullJoin` 与 `join`
- `parseJoin` 的 `when` 补 `"fullJoin" -> JoinType.FULL`；`"join"` 走自定义关键字分支
  （照 `MpjLambdaConverter:501-520` 的形态）
- **`else` 兜底从 `JoinType.RIGHT` 改成 `null`（丢弃 + 报不可解析）**——宁可没有，不可错语义。
  这一条是**本册风险最高**的改动：改完必须扫全仓有没有依赖「else 兜底成 RIGHT」的既有用例。

### 待验证前提

| # | 前提 | 证伪方式 | 若不成立 |
|---|---|---|---|
| V1 | `else -> RIGHT` 无既有用例依赖 | `grep -rn "rightJoin\|RIGHT"` 相关测试逐个看 | 保留兜底但补 `fullJoin` 分支，并在 `else` 加 `unknownMethods` 留痕 |
| V2 | `MPJQueryWrapper` 真有 `fullJoin` 方法 | 查 MPJ jar 的 `MPJQueryWrapper` 类方法表 | 若没有，本条降级为「仅补 join 自定义关键字」 |

---

## 三、缺口 2（D285）：`parseJoin` 失败返回 null → JOIN 静默消失

### 现状

`MpjQueryConverter.parseJoin`（`:93-101`）与 `MpjLambdaConverter` 的 join 解析，失败路径都是返回 `null`，
调用方 `joinCalls.mapNotNull { parseJoin(it) }` **直接过滤掉**——JOIN 消失且无痕迹。

失败形态举例：

- `leftJoin("address t1")` —— 只有表名没有 ON 条件
- `leftJoin(entityClass, Entity::getId, "user_id")` —— 实参形态不认识
- 实参不是字面量（变量、拼接串）

### 为什么这是缺口而不是「正常降级」

JOIN 消失会产出**语义完全不同的 SQL**（少一张表的笛卡尔积或无关联查询），比少一个 WHERE 条件更危险。
而且用户无从得知——面板上看不出「少了一张表」。

### 修法

`parseJoin` 失败时记入 `unknownMethods`（复用 D278 的 `noteParseFailure` 同款语义），
方法名带实参原文便于定位（如 `leftJoin("address t1")`）。

**范围**：三个 converter 的 join 解析入口——`MpjQueryConverter.parseJoin`、
`MpjLambdaConverter` 的 JOIN 分支、`MpjJoinSupport.parseJoin`（写族共用）。

### 待验证前提

| # | 前提 | 证伪方式 |
|---|---|---|
| V1 | `MpjJoinSupport.parseJoin` 的失败路径同样静默 | 读该文件，确认 `?: return null` 的存在与调用方 `mapNotNull` |
| V2 | 现有测试没有断言「不可解析的 join 静默丢弃」 | `grep -rn "leftJoin" src/test` 找负面用例 |

---

## 四、缺口 3（D286）：缺口 E 的剩余分支 null 语义未审定

### 现状

D278 只改了首批三支：`last`（非 limit 文本）、`having`、`orderByStr`。计划册 §6.4 的「其它分支」写的是「不动」，但**没逐个审定**。

主控核实，`when` 里「识别了就赋值，赋值函数返回空就无声丢弃」的分支至少还有：

| 分支 | 赋值形态 | 返回空的含义 | 是否该留痕 |
|---|---|---|---|
| `groupBy` / `groupByStr` | `groupBy += columnArgs(call)` | 实参解析不出列 | **是**（GROUP BY 整条丢） |
| `orderByAsc` / `orderByDesc` | `orderBy += orderItems(call, ...)` | 同上 | **是**（排序丢） |
| `orderBy` | `orderBy += orderItems(columns, ...)` | 同上 | **是** |
| `selectMax/Sum/Min/Avg/Len/Count` | `selectColumns += parseAggregate(call, "MAX")` | 实参不是列 | **是**（聚合列丢） |
| `selectFunc` | `selectColumns += parseSelectFunc(call)` | 解析失败 | **是** |
| `select` | `selectColumns += selectColumnArgs(call)` | **空实参是合法语义** | **否**（`select()` 表示全列） |
| `in` / `notIn` | 集合为空时跳过 | **空集合是合法语义** | **否** |

### 修法

逐个分支审定并补 `noteParseFailure`，**按上表「是/否」两栏分别处理**。
`select()` 与 `in()` 空集合明确**不改**（合法空语义，改了是噪音）。

### 待验证前提

**这是本册最容易误伤的一条**。每个分支改前必须：

1. 先写一条「该形态下产出确实为空」的用例并跑通（证明缺口真实存在）
2. 再改，改后该用例转绿
3. 同时跑既有全量定向，确认没有把「合法空语义」误判成失败

---

## 五、缺口 4（D287）：写族的 `unparsedSets` 与 `unknownMethods` 是两套机制，未统一

### 现状

`UpdateStatement` 有两个留痕字段：

- `unparsedSets: List<String>`（T-UpdateSetSqlConcat 加）——SET 片段解析失败
- `unknownMethods: List<String>`（D278 加）——链上未识别方法

`buildWarning` 里是**两条独立警告**：

```kotlin
val setWarning = (statement as? UpdateStatement)?.takeIf { it.unparsedSets.isNotEmpty() }...
val unknownMethodWarning = statement.unknownMethods.takeIf { it.isNotEmpty() }...
```

问题：**同一条 UPDATE 可能同时命中两个**，用户看到两段红字。更关键的是——`DeleteStatement` **没有** `unparsedSets` 等价物，那 DELETE 的「尾段解析失败」怎么办？

主控核实：`DeleteStatement.limit` 由 `parseLimit` 产出，失败返回 null → **静默**（`last("LIMIT abc")` 在 DELETE 上无声丢弃）。
这与 D278 在 SELECT 上修的 `last` 是**同一种形态**，但 DELETE 侧没跟上。

### 修法

1. `DeleteStatement` 复用 `unknownMethods` 承载 `last` 解析失败（而**不是**新加 `unparsedSets` 等价字段——
   两个字段语义重叠会让 UI 更难做）
2. `buildWarning` 的文案保持两段独立（SET 片段 vs 链方法），但确保**同一语句两条都给全**，
   不互相覆盖

### 待验证前提

| # | 前提 | 证伪方式 |
|---|---|---|
| V1 | DELETE 的 `last` 失败确实静默 | 写一条 `DELETE + last("LIMIT abc")` 的用例，看 `unknownMethods` 是否空 |
| V2 | `unparsedSets` 与 `unknownMethods` 不做合并更合理 | 看 UI 呈现；若两段红字读起来割裂，改为合并成一条 |

---

## 六、实施编排（四条并行，写集互斥）

**集成分支**：`t-silent-loss-sweep`（从 master 建）。四个子任务各自独立分支 + 独立工作树，最后由主控合并到集成分支。

| 号 | 分支 | 工作树 | 写集 | 预估冲突面 |
|---|---|---|---|---|
| D284 | `t-d284-mpj-join` | `mpvs-d284` | `converter/MpjQueryConverter.kt` | **无**（该文件只有它改） |
| D285 | `t-d285-join-fail` | `mpvs-d285` | `converter/MpjQueryConverter.kt`(parseJoin)、`MpjLambdaConverter.kt`、`MpjJoinSupport.kt` | ⚠ **与 D284 撞 `MpjQueryConverter.kt`** |
| D286 | `t-d286-null-semantics` | `mpvs-d286` | `converter/QueryWrapperParser.kt` 的 `when` 各分支 | **无** |
| D287 | `t-d287-delete-tail` | `mpvs-d287` | `model/UpdateDeleteStatement.kt`、`ui/SqlPreviewService.kt`(buildWarning)、`converter/LambdaDeleteConverter.kt` | **无** |

### ⚠ D284 与 D285 的文件面重叠

两者都要改 `MpjQueryConverter.kt` 的 `parseJoin`。两个选项：

- **选项 A（推荐）**：**合并成一个子任务 D284**（"字符串版 JOIN 能力补全 + 失败留痕"），
  写集 = `MpjQueryConverter.kt` + `MpjLambdaConverter.kt` + `MpjJoinSupport.kt`。
  理由：`parseJoin` 的「补 fullJoin」和「失败留痕」是同一个函数的两件事，拆开必然冲突。
- 选项 B：D285 只改 `MpjLambdaConverter` + `MpjJoinSupport`，`MpjQueryConverter` 留给 D284 一并做。

**主控取选项 A**：三个子任务并行（D284 合并版、D286、D287），而不是四个。

### 并行纪律

- 每条派活写死：只跑定向 `--tests`，不跑全量、不 `clean`、不 `--stop`、不跑构建校验
- 跑 gradle 前 `parallel_tasks.py check` + `register --name <名> --sandbox <独立沙盒>`
- 每完成一件立即提交（`git commit -F <文件>`，消息写 UTF-8 文件，禁 `-m` 带反引号）
- 计划册 §实施记录回写**自己工作树里**的副本
- **反向验证**：每条修复至少一处「摘掉必红」，贴两次读数

### 主控收口

1. 逐个复核代理读数（**不采信报告**，自己跑定向）
2. 合并到集成分支 `t-silent-loss-sweep`
3. 集成分支上编译 + 定向
4. 合并到 master
5. 推双远端，**CI 跑全量**（按 2026-11-29 新流程，本地不跑 testShards）
6. CI 绿后清理工作树与分支

---

## 七、验收口径

1. **产物级**：每条缺口都要有「改前面板看不到提示 / 改后能看到」的用例，不能只断言 `unknownMethods` 非空
2. **反向验证**：每条修复摘掉必红，贴两次读数
3. **不误伤**：D286 必须证明 `select()` 空实参与 `in()` 空集合仍不报（合法空语义）
4. **禁跑全量**：子代理只跑定向；全量交 CI
5. **必须交付**：
   - D284：`else -> JoinType.RIGHT` 兜底改动的全仓影响面清单
   - D286：`when` 全部赋值分支的 null 语义表（含「不改」的理由）
   - D287：DELETE 尾部解析失败的现状用例（先证明静默，再修）

---

## 八、本册**不做**的事（明确划界）

- **不补全 MPJ 全部官方 API**：本册只补 `fullJoin` / 自定义 `join` 关键字两个有实证缺口的，
  其余 MPJ 方法（`selectAssociation`、`selectFunc` 等已在别处实现的不动）
- **不改 `SILENT_*` 白名单的分区结构**：D278 刚落，本册只在必要时增删具体名字
- **不动 Xbatis / EasyQuery / Querydsl / MDS 四族**：它们各有独立 converter，不在本册机制面上
- **不做真机 GUI 点验**：产物级用例覆盖，runIde 走查留给用户

---

## 九、实施记录

### D286（`t-d286-null-semantics` / 工作树 `mpvs-d286-null-semantics`）

**结论：计划册 §四 的「是/否」两栏初判全部复核成立**，但表不完整——主控未列的三支按同一机制
一并审定，其中一支（`selectFilter` 无谓词）判为「否」，另两个非 `when` 分支明确不改。

#### 9.1 `when` 全部赋值分支的 null 语义表（强制交付物）

「赋值形态」列写该分支真正调用的赋值函数；「返回空的含义」按 MP / MPJ 上游源码判定
（`mybatis-plus-core-3.5.17-sources.jar`、`mybatis-plus-join-core-1.5.8-sources.jar`）。

| 分支 | 赋值形态 | 返回空的含义 | 留痕 | 判定依据 |
|---|---|---|---|---|
| `groupBy` | `columnArgs(call)` | 实参解析不出列 | **是** | GROUP BY 是整条子句，丢=「按 X 分组」退化为全表聚合；`AbstractWrapper.doGroupBy` 不做空集合兜底 |
| `groupByStr` | `columnArgs(call)` | 同上（字符串列） | **是** | 同上；`JoinAbstractWrapper.groupByStr` 直接 `appendSqlSegments(GROUP_BY, columnsToString)` |
| `orderByAsc` | `orderItems(call, true)` | 一个 OrderByItem 都没有（含别名形态早退） | **是** | 排序整条丢；`doOrderBy` 只在 `column != null` 时追加，无兜底 |
| `orderByDesc` | `orderItems(call, false)` | 同上 | **是** | 同上 |
| `orderBy` | `orderItems(columns, asc)` | 同上（布尔前缀剥离后） | **是** | 同上 |
| `selectMax` | `parseAggregate(call, "MAX")` | 首参不是列 | **是** | MPJ `selectMax(Column)` 无空实参重载，总是往 selectColumns 加一条 |
| `selectSum` / `selectMin` / `selectAvg` | `parseAggregate(...)` | 同上 | **是** | 同上 |
| `selectLen` | `parseAggregate(call, "LENGTH")` | 同上 | **是** | 同上（`DefaultFuncEnum.LEN` → `LEN(%s)`） |
| `selectCount` | `parseAggregate(call, "COUNT")` | 同上 | **是** | 同上 |
| `selectFunc` | `parseSelectFunc(call)` | 五条早退路径任意一条：第二参非 FuncArg / 枚举映射表外 / 枚举形态缺列 / 首参非模板 / `%s` 多于 accept 列 | **是** | 该列真的不出现；自定义 `BaseFuncEnum` 实现同样落此（合法 MPJ 用法但静态还原不了） |
| `select` | `selectColumnArgs(call)` / `selectColumnsByPredicate` | `select()` 无实参 = 全列 | **否** | `Query.select(R...)` → `select(true, columns)` → `doSelect` 判 `isNotEmpty(columns)` 才写 sqlSelect，空数组=不写=全列 |
| `in` / `notIn` | `inList(call, ...)` | 空集合 | **否** | `AbstractWrapper.inExpression` 对空集合返回 `"()"`，语义是「命中零行」的已知结果，不是解析失败 |
| `selectFilter` | `selectColumnsByPredicate(predicate)` | 无 PredicateArg（谓词不可静态分析）→ 空 | **否** | 与 `select(Class, predicate)` 同族：过滤出零列是合法结论（`select(i -> false)` 语义），且本分支是**主动 fallback** 而非解析失败 |
| 条件族（`eq`/`ne`/…/`between`/`having`/`apply`/`exists`/`and`/`or`/`not`/`func`/`setEntity`/`allEq`） | `addConditionFlagged(...)` | 实参还原不出 | **否（本轮不改）** | 见 9.2 —— 它们已经由 D278 §五（D287 写族 `unparsedSets`）之外的独立口径覆盖不到，但属**条件**面而非**结构**面，且既有 `addConditionFlagged` 契约是「解析失败保持 orPending」；本轮范围限定结构分支，条件族是否留痕另立任务（附证据） |
| `last` | `parseLimit(call)` | limit 前缀非法形态 / 非 limit 文本 | 部分（D278） | limit 前缀 → 既有安全忽略口径不留痕；非 limit → 留痕 |
| `orderByStr` | `orderByStrItems(call)` | 零产出 | **是**（D278） | 无参 orderByStr 在 MPJ 无合法语义 |
| `first` / `comment` | `rawFirst` / `comment` 赋值 | `asSqlFragment()` 无静态段 → null | **否（本轮不改）** | 见 9.3 |

#### 9.2 为什么不改条件族的 null（附证据）

条件族 20 余个分支走 `addConditionFlagged(conditions, xxx(call).flagged(analysis), orPending)`，
返回 null 时该条件消失。但这条与 D287（写族 `unparsedSets`）是本册划界之外的**另一条独立缺口**：
`addConditionFlagged` 的 null 语义被 `or()` 分隔符状态机共用（`if (condition == null) return orPending`），
加留痕会与「无参 or() 已被消费」的判据纠缠。`selectFilter` 一栏已论证同类「过滤出零列」是合法结论。
**建议**：另立任务（D288 候选）专门审定条件族，覆盖 `simple`/`like`/`inList`/`between`/`unary`/
`parseAllEq`/`parseRawTemplate` 的每条 `return null`，并按「实参形态不可还原 vs 条件语义为假」
两档分别处理。本册不越界。

#### 9.3 为什么不改 `first` / `comment`

`first` / `comment` 的赋值形态是 `call.args.firstOrNull().asSqlFragment()?.let { ... }`——**没有
`?:` 分支**，即返回值不是「空集合」或「null 被吞」，而是 `let` 块根本不执行。`asSqlFragment()`
对纯运行期片段（比如 `first(sqlVar)` 的变量，无任何静态段）返回 null，此时 `first` / `comment`
整条丢失。这是**真丢**，但机制与 D286 的 `when` 赋值分支不同形（不经过「赋值函数返回空」），
且本轮写集限定 `when` 各分支；已在下方「遗留」登记，交主控决定是否并入 D286 后续或另立。

**遗留（本轮明确不改，附证据交主控裁决）**：
1. `first` / `comment` 纯运行期片段丢（`asSqlFragment() == null` 时 `let` 不执行）——真丢，
   形态与 `when` 赋值分支不同，见 9.3。
2. 条件族 20+ 分支的 `return null`（见 9.2）——建议另立。

#### 9.4 修法与实现

新增统一零产出判据 `noteIfEmpty(call, produced)`（`QueryWrapperParser.kt`），把判据挂在
**赋值函数的返回值**上而非入参形态上——这样赋值函数内部的每条早退路径都被一次兜住
（`orderItems` 的 MPJ 别名形态早退、`parseSelectFunc` 的五条 `return emptyList()`）。

接入 10 个分支：`groupBy` / `groupByStr` / `orderByAsc` / `orderByDesc` / `orderBy` /
`selectMax` / `selectSum` / `selectMin` / `selectAvg` / `selectLen` / `selectCount` / `selectFunc`
（共 12 个 `when` 标签）。

`noteParseFailure` 的 KDoc 同步扩写「已接入」清单与「不得调用」清单。

#### 9.5 读数

| 项 | 读数 |
|---|---|
| 改前既有定向基线（7 个既定契约类） | **101 例 / 0 红** |
| 改前新用例（`UnknownMethodsStructuralBranchTest`，23 例） | **12 红 11 绿**（红=缺口真实存在；绿=合法空语义守卫改前即成立） |
| 改后新用例 | **23 例 / 0 红** |
| 改后定向面全跑（`converter.*` + `SqlPreviewService*Test`） | **60 类 / 987 例 / 0 红** |
| 沙盒还原后再跑一遍（最终态） | 同上 |

基线类明细（改前）：`EdgeCaseTest` 5、`QueryWrapperParserTest` 30、`QueryWrapperParserSelectTest` 18、
`UnknownMethodsParseFailureTest` 11、`UnknownMethodsSilentByFamilyTest` 12、
`QueryWrapperParserSubQueryUnknownSinkTest` 4、`SqlPreviewServiceOfficialApiTest` 21。

`EdgeCaseTest.last非法片段_安全忽略` 改前改后均绿——它断言的只是「不影响其他条件、不产出 LIMIT」，
没有断言「不进 unknownMethods」，与 D278 的结论一致。

#### 9.6 反向验证（摘掉必红，逐组读数）

每组都只摘对应分支的 `noteIfEmpty(...)`（保留 `noteIfEmpty` 函数本体与其他分支），复跑
`UnknownMethodsStructuralBranchTest`，读数如下：

| 摘掉的分支 | 复跑读数 | 红掉的用例 |
|---|---|---|
| `groupBy` + `groupByStr` | **23 例 / 4 红** | groupBy零产出、groupByStr零产出、与既有留痕同池去重、与D278既有三支并存 |
| 仅 `groupBy` | **23 例 / 3 红** | groupBy零产出、同池去重、与D278并存 |
| 仅 `groupByStr` | **23 例 / 1 红** | groupByStr零产出（证明两支互不掩盖） |
| `orderByAsc` + `orderByDesc` + `orderBy` | **23 例 / 5 红** | orderByAsc零产出、orderByDesc零产出、orderBy零产出、别名形态但零列、同池去重 |
| `selectMax/Sum/Min/Avg/Len/Count` + `selectFunc` | **23 例 / 4 红** | 六个聚合列零产出、selectFunc缺FuncArg、selectFunc未知枚举、selectFunc列数不足 |
| 仅 `selectFunc` | **23 例 / 3 红** | selectFunc 三条（证明它与聚合列两支互不掩盖） |

恢复全部修复后 **23 例 / 0 红**，全定向面 **987 例 / 0 红**。

「合法空语义」四条守卫（`select()` 空实参、`in/notIn` 空集合、`select(Class,predicate)` 零列）
在**改前就已绿**——它们证明的是「这些形态本来就没有缺口」，所以不会被任何反向验证弄红。
这正是计划册 §七.3 要的「不误伤」证据：留痕判据挂在 `noteIfEmpty` 上，而这三支根本不调用它。


