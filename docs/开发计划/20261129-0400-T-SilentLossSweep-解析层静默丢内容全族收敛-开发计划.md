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

#### 实施记录（D287，2026-11-29）

**V1 结果：计划前提部分不成立，真实缺口在另一个位置。**

探针（临时用例，取证后已删）读数：

| 尾段形态 | `unknownMethods` | `DeleteStatement.limit` | 预览 SQL |
|---|---|---|---|
| `last("AND flag = 1")` | `[last]` | null | `DELETE ... WHERE id = 1`，红字在 |
| `last("LIMIT abc")` | `[]` | null | `DELETE ... WHERE id = 1`，无红字 |
| `last("LIMIT 10")` | `[]` | **null（应为 LimitClause）** | **`DELETE ... WHERE id = 1`，LIMIT 整段消失** |

结论三条：

1. **非 limit 尾缀已经被 D278 缺口 E 捕获**——多域红字实测出现（`有 1 个链方法无法静态解析…last`）。
   计划里「DELETE 侧没跟上」在非 limit 分支上不成立，这一条**不需要改**。
2. `last("LIMIT abc")` 的零留痕是**既有且正确的口径**：`QueryWrapperParser.isLimitPrefixed` 把它判为
   「LIMIT 语义位但形态非法」→ 安全忽略、不留痕，SELECT 侧同样零留痕
   （`UnknownMethodsParseFailureTest.缺口E_last为limit前缀但形态非法不留痕`）。删除族若单边改成留痕，
   就是同一语义两侧分叉（L117 的形态）。**本任务不改这条**。
3. **头号缺口是计划没点到的：`LambdaDeleteConverter` 丢弃了 `parsed.limit`。**
   `QueryWrapperParser.parse()` 把合法 LIMIT 落在 `SelectStatement.limit`，而 `LambdaDeleteConverter`
   调完 `parse()` 只取 `conditions` 与 `unknownMethods`，`limit` 没传 → 语句模型 `limit = null`。
   危害比「解析失败静默」更重：`last("LIMIT 10")` **解析成功却被整段丢弃**，预览给出无上限的 DELETE，
   用户按预览去执行就是全表范围。

> 注：`service.remove(w)`（查询类 wrapper + remove 消费）走 `SqlPreviewService` 的另一分支，那里已经
> 带 `limit = parsed.limit`，所以 S86 金样一直绿。缺口只在 `LambdaDeleteWrapper` / `lambdaDelete()`
> 这类 **LAMBDA_DELETE 链经 ConverterRegistry 分派**的路径上，此前无人发现。

**V2 结果：不合并，保持两段独立。**

实测同一条 UPDATE（`setSql(sqlVar)` + `statusEq(...)`）的 warning 全文：

```
⚠ [预览] 有 1 处 SET 片段无法静态解析，已省略：setSql(sqlVar)
⚠ [预览] 有 1 个链方法无法静态解析，其条件未出现在 SQL 中：`statusEq`
```

两段各自点名到具体调用，用户修法完全不同（前者把运行期片段改静态，后者补条件语义）。合并会把两件事
塞进一句话、归因丢失。**保持两段且两条都给全**——产物级用例
`DeleteTailLimitPreviewTest.testUpdateDualWarningBothRetained` 钉住。

**改动清单**

| 文件 | 改动 |
|---|---|
| `converter/LambdaDeleteConverter.kt` | 补 `limit = parsed.limit`（+注释说明为何必须带出） |
| `test/converter/DeleteTailLimitTest.kt` | 新增 7 例（model 层：合法/offset/无 last/非 limit 尾缀/非法 limit 口径/非 MySQL 方言） |
| `test/ui/DeleteTailLimitPreviewTest.kt` | 新增 3 例（产物级：LIMIT 真进预览 / 无 last 不产 LIMIT / 双警告都给全） |

**验证读数**

- 改前红（只跑新用例）：`DeleteTailLimitTest` 4/7 红（`合法LIMIT带进语句模型`、`合法LIMIT渲染进DELETE`、
  `offset形态LIMIT同样渲染`、`非MySQL方言不渲染DELETE_LIMIT`），其余 3 条既接口径用例本来就绿。
- 改后绿：`DeleteTailLimitTest` 7/7；`DeleteTailLimitPreviewTest` 3/3。
- 反向验证（`limit = parsed.limit` 临时改回 `null`，代码标 `RED PROBE`）：`DeleteTailLimitTest` 4 红 +
  `DeleteTailLimitPreviewTest > testDeleteWrapperLegalLimitReachesPreview` 1 红，共 5 红；改回后全绿。
- 既有契约未误伤：`EdgeCaseTest` 5/5、`UnknownMethodsParseFailureTest` 11/11、
  `UnknownMethodsSilentByFamilyTest` 12/12、`UnknownMethodsWriteChainTest` 7/7、
  `SqlPreviewServiceLogicDeleteAndChainTest` 18/18、`SqlPreviewServiceUpdateTest` 10/10、
  `UnknownMethodsWriteChainPreviewTest` 3/3——改前基线同读数，均绿。

**本任务没做的事**

- **不改 `last("LIMIT abc")` 的留痕口径**：与 SELECT 侧既有判定（D278 缺口 E）一致，见上第 2 条。
- **不动 `unparsedSets` / `unknownMethods` 字段结构**：只补 DELETE 的 limit 传递。
- **同族缺口**：`DeleteJoinConverter` 已由主控复核时一并收口（见下）；`UpdateJoinConverter`
  判为**不同性质**未动——`UpdateStatement` 没有 `limit` 字段，属「能力未实现」而非
  「解析成功却丢弃」，且 `UPDATE ... LIMIT` 方言差异大、用例罕见，另行登记。

**主控复核追加（同族收口）**

代理在「没做的事」里登记了 `DeleteJoinConverter` 同样丢弃 `parsed.limit`。按仓内纪律
「同类缺陷要全仓一起修」，主控在合并前直接在 D287 分支上补齐：

- `converter/DeleteJoinConverter.kt`：`DeleteStatement(...)` 构造补 `limit = parsed.limit`
  （与 `LambdaDeleteConverter` 一字不差的同一修法）
- `converter/DeleteTailLimitTest.kt`：加两条同族用例
  （`D287同族_联表DELETE的合法LIMIT带进语句模型` / `D287同族_联表DELETE渲染LIMIT`）

三组读数（主控实跑，非采信代理）：

| 阶段 | 读数 |
|---|---|
| 改后（含同族） | `DeleteTailLimitTest` **9/9 绿** |
| 注入探针（摘掉 `limit = parsed.limit`） | 恰 **2 红 7 绿**——新用例有判别力，非假绿 |
| 还原后 | `DeleteTailLimitTest` + `DeleteTailLimitPreviewTest` **12/12 绿** |

对应提交 `fc1f8d07d`。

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

## 九、实施记录（D284 + D285 合并版）

分支 `t-d284-mpj-join`，工作树 `mpvs-d284-mpj-join`，基线 master `4c86511d2`。
按 §六「选项 A」合并实施：两条都改 `MpjQueryConverter.parseJoin`，拆开必冲突。

**提交**：`8e7c42c49` —— fix(converter): 字符串版 MPJ 联表能力补全与解析失败留痕
（12 files changed, +673/−96；两条缺口同一笔，因为它们改的是同一个函数）

### 9.1 待验证前提的实测结论

| 前提 | 结论 | 读数 |
|---|---|---|
| **V2**：`MPJQueryWrapper` 真有 `fullJoin` | **成立** | `javap` 1.5.9 的 `StringJoin` 接口：`fullJoin(String)` / `fullJoin(String, Object...)` / `fullJoin(boolean, String)` / `fullJoin(boolean, String, Object...)` 四个重载齐全；且 `leftJoin/rightJoin/innerJoin` 都是 `default` 方法**委托给 `join(Constant.X_JOIN, ...)`** |
| **V1**：`else -> RIGHT` 无既有用例依赖 | **成立，但前提本身要修正** | 见 §9.2——不是「有用例依赖」，而是**改成 `null` 时该分支根本不可达**，所以摘掉它不会变红；必须用「移除 `fullJoin` 分支」的形态才复现风险 |

**关键推翻（计划册没写对的一点）**：`else -> JoinType.RIGHT` **在现在的 `MpjQueryConverter` 里不可达**。
`parseJoin` 只被 `joinCalls`（已按 `JOIN_METHODS` 过滤）调用，而 `when` 覆盖的正是同一个集合——
第一版反向验证（把 `else` 从 `null` 改回 `RIGHT`）**13 例全绿**，因为走不到。
真正的风险形态是「把 `fullJoin` 加进 `JOIN_METHODS` 却不加 `when` 分支」：这时 `fullJoin` 命中 `else`，
渲染成 `RIGHT JOIN`。第二次反向验证按这个形态做，**3 红**（读数见 §9.4 M2）。
所以改 `else` 为 `null` 是**防御性正确**（未来加名字漏改分支时不猜），而不是修复一个现存缺陷——
这句定性要写进代码注释，否则下一个人会以为这个 case 曾被触发过。

### 9.2 `else -> JoinType.RIGHT` 兜底改动的全仓影响面清单

| 位置 | 改动 | 受影响用例 | 结论 |
|---|---|---|---|
| `MpjQueryConverter.kt` `parseJoin` 的 `when` | `else -> JoinType.RIGHT` → `else -> return null` | 无 | **不可达**：调用方 `convert` 已按 `JOIN_METHODS` 过滤，`when` 覆盖同一集合。反证：改回 `RIGHT` 后 13 例全绿 |
| `MpjLambdaConverter.kt` `parseJoin` 的 `when` | `else -> JoinType.INNER` → `else -> return null` | 无 | 同上不可达（`in JOIN_METHODS` 分支调用） |
| `WrapperConverter.kt` `MpjJoinSupport.parseJoin` 的 `when` | `else -> JoinType.INNER` → `else -> return null` | `UpdateJoinDeleteJoinConverterTest` 全绿 | 同上；该处两种兜底都是猜（INNER 对 join 自定义关键字原有注释说明） |

全仓 grep `else -> JoinType.` 的其余两处**未动**：
- `psi/jpa/CriteriaQueryLocator.kt:1337` —— JPA 域，自有 `JOIN_TYPE_*` 枚举映射，不在本册机制面（§八划界）
- 反向生成侧 `JavaCodeGenerator.joinMethod` 是 `when(type)` 全覆盖（非 `else` 兜底），不受影响

调用点清单（`grep -rn MpjQueryConverter`，排除自身）：
| 调用点 | 形态 | 受影响 |
|---|---|---|
| `WrapperConverter.kt:57` `ConverterRegistry.converters` | 注册表登记 | 否（签名不变） |
| `UpdateDeleteMpjConverterTest:190/654/734` | 三处 `MpjQueryConverter.convert` + `SqlGenerator.generate` | 否（全绿） |
| `SqlPreviewService.kt:444` 的 `ConverterRegistry.convert` 分支 | 间接 | 否（RUN 全绿） |

### 9.3 三个 join 解析入口的失败路径现状核实

| 入口 | 改前 | 是否真静默 | 改后 |
|---|---|---|---|
| `MpjQueryConverter.parseJoin` | `joinCalls.mapNotNull { parseJoin(it) }` | **是**——失败直接过滤，无痕迹 | 失败记 `unknownMethods`，名字带实参原文 |
| `MpjLambdaConverter.convert` 的 JOIN 分支 | `parseJoin(...) ?: continue` | **是**——同上 | 失败记 `unknownMethods`（与 `base.unknownMethods` 合并） |
| `MpjJoinSupport.parseJoin`（写族共用） | `UpdateJoinConverter` / `DeleteJoinConverter` 各自 `mapNotNull` | **是**——同上 | 两处调用方各自收集，进 `unknownMethods` |

三处都确认静默。**写族两条额外加了 `isSkippedJoin` 前置**：`leftJoin(false, ...)` 在 MPJ 里整条跳过，
是正确的空语义，不能报成红字（`isSkippedJoin` 已收敛到 `WrapperConverter.kt` 单一实现）。

### 9.4 读数

**改前（红）** —— 新增 `MpjQueryJoinFamilyTest` 12 例，**7 failed**：
```
join自定义关键字带绑定参数   | SELECT t.id, t.user_id FROM order_entity t   （JOIN 整条丢失）
纯表名join不丢ON以外的别名   | expected [join(CROSS JOIN)] but was [join]
fullJoin内联ON原样透传      | SELECT t.id, t.user_id FROM order_entity t   （JOIN 整条丢失）
fullJoin类型为FULL         | NoSuchElementException: List is empty
可解析的join不留痕          | expected [leftJoin(joinSql)] but was []
既有两参leftJoin形态保持     | expected [FULL JOIN ...] but was []           （测试写错+fail 叠加）
join自定义关键字按关键字渲染   | SELECT t.id, t.user_id FROM order_entity t   （JOIN 整条丢失）
```
> 注：`既有两参leftJoin形态保持` 首次实现里断言写成了 FULL JOIN（复制粘贴错误），第二轮已修正为 LEFT JOIN。

**改后（绿）**：
| 范围 | 读数 |
|---|---|
| `converter.*`（41 个测试类） | **697 tests / 0 failures / 0 errors** |
| `ui.SqlPreviewService*Test`（19 个测试类） | **279 tests / 0 failures / 0 errors** |
| 新增 `MpjQueryJoinFamilyTest` | 13 tests / 0 failures |
| 新增 `MpjQueryJoinVisibleTest`（面板级） | 4 tests / 0 failures |
| 改后的 `UnknownMethodsSilentByFamilyTest` | 11 tests / 0 failures |

**反向验证（每次摘掉一处 → 必红 → 还原）**：

| # | 摘掉的修复 | 读数 |
|---|---|---|
| M1 | `else` 从 `null` 改回 `JoinType.RIGHT` | **13 例全绿** ← 证明该分支不可达（见 §9.1），不是修复失效 |
| M2 | 移除 `"fullJoin" -> JoinType.FULL` 分支（保留 `else -> RIGHT`） | **3 failed**：`fullJoin内联ON原样透传`（`... FULL JOIN` → `RIGHT JOIN user_address ua on ...`）、`fullJoin类型为FULL`（`expected:<FULL> but was:<RIGHT>`）、`fullJoin渲染FULL_JOIN而不是RIGHT_JOIN`（`ComparisonFailure: expected:<[FULL] JOIN...> but was:<[RIGHT] JOIN...>`）← **这条才是计划册点名的隐患的真实形态** |
| M3 | 摘掉 `joinFailures += joinFailureLabel(call)` 收集 | **3 failed**：`不可解析的join必须留痕`（`expected:<[leftJoin(joinSql)]> but was:<[]>`）、`join缺参时留痕且不产出子句`（`expected:<[join(CROSS JOIN)]> but was:<[]>`）、**面板级** `testD285UnparsableJoinProducesWarning`（`JOIN 静默消失必须产出面板红字：SELECT t.id FROM order_entity t WHERE t.id = 1001`）← 产物级证明 |
| M4 | `hasInlineSqlStructure` 去掉 `INLINE_ON` 判定 | **1 failed**：`fullJoin内联ON原样透传`（`FULL JOIN user_address ua`——**ON 整段消失**）← 证明「旧实现按空白 split 只取前两段」这个新发现的缺口真实存在 |

### 9.5 计划册之外新发现并一并修的缺口

1. **字符串版 join 的内联 ON 整段丢失（比缺 JOIN 更隐蔽）**。
   `leftJoin("address t1 on t1.user_id = t.id")` 是 `MPJQueryWrapper`（`StringJoin`）的**真实签名**——
   ON 写在与表名同一个字符串里。旧 `MpjQueryConverter.parseJoin` 无条件按空白 `split` 取 `parts[0]`/`parts[1]`，
   于是 `on t1.user_id = t.id` **整段被丢弃**，渲染成 `LEFT JOIN address t1`（无 ON = 笛卡尔积）。
   JOIN 明明在，肉眼极难发现。现按 `MpjJoinSupport` 形态 5 的口径（`(` / `{` / 独立 `on` 关键字）判定为
   内联 SQL 整段透传。反向验证 M4 已证。
2. **`isFlagArgument` 四份逐字重复**（`WrapperConverter` / `MpjLambdaConverter` / `UpdateJoinConverter` /
   `LambdaUpdateConverter`，归一化后 body 长度 258、hash 完全相同）。本轮阴差阳错把第五份写进
   `WrapperConverter`，造成同文件内一 `internal` 一 `private` 两个同名函数。已收敛为 `WrapperConverter.kt`
   顶层 `internal fun`，四份私有副本全删（L117：同一语义不能一侧规则一侧枚举）。

### 9.6 没做的事

- **没跑全量**（`testShards`）——按要求只跑定向（`converter.*` + `ui.SqlPreviewService*Test` + 新增两类）
- **没跑构建校验**（`verifyGate`/`verifyPlugin`/`buildPlugin`）——本改动未触 `build.gradle.kts` 依赖、
  未动 `plugin.xml`、未引新平台 API（`build.gradle.kts` 只有临时的 sandboxContainer，提交前已还原）
- **没做 runIde 真机点验**——产物级用例覆盖，GUI 走查留给主控/用户（§八划界）
- **没动反向生成侧的 `joinMethod`**——它是 `when(type)` 全覆盖，`FULL -> fullJoin` 早已正确
- **没给 `MpjLambdaQueryConverter` 加 join 留痕**——它没有任何 join 分支（`MPJ_LAMBDA_QUERY` 不支持联表），
  收到 join 会走 `QueryWrapperParser` 的 `SILENT_MPJ_LAMBDA_QUERY` 白名单（只 `select/selectAll/selectIgnore`），
  即会报出来，无需额外处理
- **`union` / `fill` / `from` / `around` 仍未在字符串版实现**——只在白名单里保持「不静默」，属 §八明确不补全的范围

---

## 十、实施记录（D286）

分支 `t-d286-null-semantics`，工作树 `mpvs-d286-null-semantics`，基线 master `4c86511d2`。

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

