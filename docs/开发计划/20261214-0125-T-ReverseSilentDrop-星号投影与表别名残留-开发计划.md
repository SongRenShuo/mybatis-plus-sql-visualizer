# SQL 转 Java 反向链的两条既有缺陷 —— 星号投影静默丢列 / 表别名残留（立项册）

- **日期**：2026-12-14 01:25（UTC+8）
- **编号声明**：本册按 T- 命名，不占 D 号。两个任务：**T-SelectStarProjection（A）/ T-FromAliasResidue（B）**。
- **来源**：2026-12-14 00:49（UTC+8）用户「单独评估派子智能体去」→ 评估确认 BB-0007 的 `t.*` 副作用是幻影，但顺带挖出两条**改前就存在**的既有缺陷；2026-12-14 01:25 用户「单独立项，既有问题派子智能体去核实」。
- **核实方式**：独立子智能体在临时 detached worktree（基线 `lane/bounty-bb0004-0008-integration` @ `1385d62d8`）写探针跑真代码，另用 H2 2.2.232 `MODE=MySQL` 实测真库语义；工作树已删，主仓零改动。
- **基线**：本册立项基线 `master 8887fdb69`（车道 `lane/select-star-projection`）。
- **状态**：**已立项 · 未实施**（2026-12-14 01:45 用户拍板：A 走**完整档** / B 定 **2 高** / 三条同类候选**并入本册**；实施尚未授权）。

---

## 零、结论速览

| 任务 | 缺陷 | 证据等级 | 建议严重度 |
|---|---|---|---|
| T-SelectStarProjection | `*` 让**整张投影清单**被放弃：单表无害（退化成全列），**JOIN 形态副表列与表达式列整段丢失，且零 warning** | 跑代码（生成文本 + 真实 MP `getSqlSelect()`） | **2 高**（静默丢数据） |
| T-FromAliasResidue | 生成器**从不渲染主表别名**，但列引用保留 `u.` 前缀 ⇒ 产物 `SELECT u.id FROM user WHERE (u.id = ?)`，真库必报错；**MCP 入口 100% 命中** | 跑代码 + **H2 真库实测** | **2 高**（按可见性可降 3 中，已拍板取 2 高） |
| T-MpjWrapperApi | MPJ 分支把 `groupBy`/`orderBy`/条件渲染成 SFunction，而 `MPJQueryWrapper` 的列类型是 String ⇒ **生成代码编译失败** | `javap` API 实测 + 编译失败复现 | **2 高**（错误显眼，可手改绕过） |

两条都只在「SQL → Java」反向链上；正向链（SQL 预览 / gutter / Wrapper 转换）不受影响（调用点 grep 实证：只有 `reverse/`、`log/SqlToJavaPanel`、`actions/ConvertSqlToJavaAction`、`mcp/SqlVisualizerReverseSqlTool` 引用这两个类）。

---

## 一、T-SelectStarProjection —— 星号投影静默丢列

### 1.1 根因（file:line）

- `SqlReverseParser.kt:546`：遇到 `*` 置 `anyComplex = true`（**整张清单放弃**，不是「星号 + 其余列」）。
- `SqlReverseParser.kt:576`：`return if (anyComplex) Pair(null, distinct) else ...` ⇒ `selectColumns = null`。
- 消费端：
  - `JavaCodeGenerator.kt:203`（非 JOIN）：`if (selectColumns != null && selectColumns.isNotEmpty()) { ... }` **没有 else** ⇒ 不生成 `.select()`，交给 MP 全列语义（单表等价）。
  - `JavaCodeGenerator.kt:182-186`（JOIN）：`selectColumns == null || isEmpty` ⇒ `.selectAll(主实体.class)`，**副表列与表达式列全部消失**。
- **零留痕**：同仓其它降级都会写 `// 注意：…`（`JavaCodeGenerator.kt:845` 未匹配列、`:860` warnings、`:863` UNION），星号这条一条都没有。

### 1.2 核实读数

| # | SQL | `selectColumns` | 生成代码关键行 | warnings | 语义 |
|---|---|---|---|---|---|
| A1 | `SELECT * FROM user` | null | 无 `.select` | `[]` | ✅ 等价 |
| A2 | `SELECT t.* FROM user t` | null | 无 `.select` | `[]` | ✅ 等价 |
| A3 | `SELECT t.*, a.street FROM user t LEFT JOIN address a ON t.id=a.user_id` | null | `.selectAll(User.class).leftJoin("address a ON t.id = a.user_id")` | `[]` | ❌ **`a.street` 丢失** |
| A4 | `SELECT t.id, t.* FROM user t` | null | 无 `.select` | `[]` | ✅ 等价 |
| A5 | `SELECT COUNT(t.*) AS cnt FROM user t` | `[COUNT(t.*) AS cnt]` | `.select("COUNT(t.*) AS cnt")` | `[]` | ✅ 保留 |
| A6 | **对照**：`SELECT a.street FROM user t LEFT JOIN address a ...`（无星号） | `[a.street]` | `.select("a.street").leftJoin(...)` | `[]` | ✅ 副表列正常 |
| A7 | `SELECT t.*, COUNT(a.id) AS cnt ... GROUP BY t.id` | null | `.selectAll(User.class)...groupBy(...)` | `[]` | ❌ **`cnt` 也丢** |

A6 是关键对照：**没有星号时副表列正常生成**，证明丢列是「`*` 把整张清单置 null」造成的，不是 JOIN 分支本身不支持副表列。

### 1.3 改法（**用户拍板走完整档**）

**目标**：`*` 不再让整张投影清单被放弃，而是变成「星号 + 其余列」；JOIN 形态必须保住副表列与表达式列。

实现要点（实施时按此写，细节以代码为准）：
1. `SqlReverseParser.parseSelectColumns`：`*` 不再置 `anyComplex`，改为产出一个可辨识的星号项（如 `SelectColumn("*")` 或等价标记），与其它列**并存**；`anyComplex` 只保留给真正无法表达的形态。
2. `JavaCodeGenerator` 非 JOIN 分支：星号存在时**不生成** `.select()`（维持 MP 全列语义），但其余列若存在则按原样生成（`SELECT t.id, t.*` 仍等价，不必特殊处理）。
3. `JavaCodeGenerator` JOIN 分支：星号 → `.selectAll(主实体.class)`，**其余列逐条 `select(...)` 追加**（MPJ 的 `select(String...)` 可叠加），保证 `a.street` / `COUNT(a.id) AS cnt` 不丢。
4. **留痕**：星号被降级为全列时补一条 warning（非 JOIN 也要），避免以后再出现「静默」。

**代价（在册）**：动 JOIN 投影主路径；`JavaCodeGeneratorJoinTest`（39 例）与 `JavaCodeGeneratorMapResultTest`（40 例）里对 `selectAll` 的断言要改；测试依赖无 MPJ jar，只能文本断言（见 §四 未验证项）。实施时必须逐例核对被改断言的语义，不许放宽。

**不做**：保守档（只补 warning）已不作为交付形态，但第 4 点「留痕」保留为完整档的一部分。

### 1.4 验收判据（实施时）

- 新测试类 `SelectStarProjectionTest`：A1–A7 七条，断言 `selectColumns` / 生成代码关键行 / `warnings` 是否留痕。
- 反向验证：还原 `anyComplex → null` ⇒ JOIN 两条恰红。
- 回归：`JavaCodeGenerator*` 141 例 + `SqlReverseParserTest` 84 例。

---

## 二、T-FromAliasResidue —— 表别名残留

### 2.1 根因（file:line）

- **解析侧保留**：`SqlReverseParser.kt:80` 把 FROM 别名存进 `result.tableAlias`（实测 `tableAlias: u`）。
- **生成侧丢弃**：`JavaCodeGenerator.kt` 全文 **0 处**读 `result.tableAlias`（grep 实证）——MP 的 `QueryWrapper` / `LambdaQueryWrapper` 没有表别名 API，别名解析出来没有下游。
- **列引用保留**：`SqlReverseParser.kt:1338-1343` 把 `u` 存进 `ColumnRef.tableAlias`，`JavaCodeGenerator.kt:980-987` 无法归属字段时原样拼回 `"$alias.$columnName"`。

⇒ 两个决策不在同一个函数里：**保留是逐处实现的，丢弃是「缺一整块能力」**。

### 2.2 核实读数

| # | SQL / 形态 | 生成代码 | 真实 MP 读数 | 判定 |
|---|---|---|---|---|
| B1 | `SELECT u.id FROM user u WHERE u.id = 1`（字符串） | `.select("u.id").eq("u.id", 1)` | `getSqlSelect() == u.id`；`getSqlSegment() == (u.id = #{...})` | ❌ 残留 |
| B2 | 同一 SQL，lambda 形态 | `.select(User::getId).eq(User::getId, 1)` | 夹具不支持（见 §四） | ✅ 无残留 |
| B3a | `SELECT u.id FROM user u`（**无 WHERE**） | `.select("u.id")` | `getSqlSelect() == u.id` | ❌ 残留**不只在 WHERE** |
| B3b | `SELECT u.id FROM user WHERE u.id = 1`（SQL 本无别名） | 与 B1 **逐字符相同** | 与 B1 相同 | ❌ 证明残留来自**列引用侧** |

### 2.3 真库实测（H2 2.2.232 `MODE=MySQL`）

```
生成器产物(残留别名)  FAILED  Column "U.ID" not found :: SELECT u.id FROM t_user WHERE (u.id = 1)
正确形态(无别名)      OK      rows=[1]           :: SELECT id FROM t_user WHERE (id = 1)
原 SQL(合法)          OK      rows=[1]           :: SELECT u.id FROM t_user u WHERE (u.id = 1)
```

即：**原 SQL 合法 → 生成代码等价 SQL 报错**，纯回归。MySQL / PostgreSQL 未连库，属同源推断。

### 2.4 影响面（三入口）

| 入口 | 是否命中 | 依据 |
|---|---|---|
| `SqlToJavaPanel`（面板） | 取决于是否选了实体（选了走 lambda，不命中） | `log/SqlToJavaPanel.kt:1102` / `:1599-1604` |
| `ConvertSqlToJavaAction`（右键/快捷键） | 同上 | `actions/ConvertSqlToJavaAction.kt:68/113/216/226/266` |
| `SqlVisualizerReverseSqlTool`（MCP `sqlv_reverse_sql`） | **100% 命中**（恒传 `entity = null` ⇒ 字符串形态） | `mcp/SqlVisualizerReverseSqlTool.kt:56/76/82` |

### 2.5 改法方向（未实现）

主表别名存在时，对**带同名别名**的列引用剥掉前缀，并加一条 `// 注意：MP 无法表达表别名，已剥除 u.` 注释（与既有留痕口径一致）。**不要**试图让 MP 渲染别名。

### 2.6 验收判据（实施时）

- 新测试类 `FromAliasResidueTest`：B1–B3b 四条 + 副表别名（`a.street`）**不得**被剥（副表列名是真实 SQL 片段，剥了就错）。
- 反向验证：去掉剥除逻辑 ⇒ B1/B3a/B3b 恰红。
- 回归：`SqlReverseParserTest` 84 + `JavaCodeGenerator*` 141。

---

## 三、同类候选（**用户拍板并入本册**；核实读数待回填）

> 2026-12-14 01:45 用户「顺带登记的派子智能体去核实，确认后立项」「3 并进去」⇒ 下表三条同类候选并入本册，各占一个 T- 任务；核实员正在跑独立探针，读数回填后本节转为正式任务条目。
> 任务名：**T-DistinctStar（#1）/ T-ExpressionColumn（#2）/ T-SerialVersionUid（#3）**；#4–#6 判为不同类（报错或有留痕），不入册。

| # | 现象 | 位置 | 读数 | 同类判定 |
|---|---|---|---|---|
| 1 | `SELECT DISTINCT * FROM user` → **DISTINCT 整个丢失** | `SqlReverseParser.kt:576` + `JavaCodeGenerator.kt:203`（distinct 分支被包在 `if (selectColumns != null …)` 内） | `distinct=true` 但生成 `new QueryWrapper<User>();`、warnings `[]` | ✅ 同类（静默少一个 DISTINCT） |
| 2 | `SELECT (id + 1) FROM user` → **表达式列被换成全列** | `SqlReverseParser.kt:568-571`（裸括号 → `anyComplex`） | `selectColumns=null`、无 `.select`、warnings `[]` | ✅ 同类（用户以为拿到 `id+1`，实际全列） |
| 3 | `serialVersionUID` 投影被静默剔除 | `JavaCodeGenerator.kt:143-144` `filterNot { isIgnoredColumn(...) }` | 代码级（未跑读数） | ✅ 同类（逻辑删除列有注释，这个没有） |
| 4 | `SELECT id FROM user ORDER BY LENGTH(name)` → 抛错 | `isClauseStart` 未覆盖表达式 | PARSE THROWS | ❌ 不同类（用户看得见） |
| 5 | `SELECT x.id FROM (SELECT …) x` → 抛 `KEY_UNSUPPORTED` | `requireConcreteTable` | THROWS | ❌ 不同类 |
| 6 | UNION → 有 `// 注意` 注释 | `JavaCodeGenerator.kt:863` | 注释在 | ❌ 不同类（有留痕） |

**附带发现（同区域，建议再单独一单）**：`MPJ_QUERY` 形态下 `groupBy` / `orderBy` / 条件被渲染成 **SFunction 引用**（A7 实测 `new MPJQueryWrapper<>(User.class)…groupBy(User::getId)`），而 `MPJQueryWrapper` 是字符串形态 Wrapper ⇒ 用本地 MP 3.5.17 + MPJ 1.5.9 拼 classpath **编译失败**。这是编译期错误（用户能看见），与本册两条不同类。

---

## 四、未验证项（如实登记）

1. **MPJ 运行期渲染未跑通**：`GeneratedProjectionCompiler` 的 javac classpath 无 MPJ jar，A3/A7 的「投影丢列」结论来自**生成代码文本**，不是 `MPJQueryWrapper.getSqlSelect()` 读数。
2. **LambdaQueryWrapper 真实渲染不可得**：夹具里 `User` 是裸 POJO、无 `TableInfo` 注册，lambda 形态运行期抛 `MybatisPlusException` ⇒ B2 只有代码文本。
3. **MySQL / PostgreSQL 未连库**：B 的真库结论用 H2 `MODE=MySQL`，MySQL/PG 属同源推断。
4. **GUI / MCP 实机未点**：三入口同源是代码级确认（file:line），未在 IDE 面板、右键菜单、MCP 客户端做运行态复现。
5. 面板侧是否有独立 warning UI 未核实（只统计了生成代码里的 `// 注意` 行数）。

---

## 五、决策记录（2026-12-14 01:45 用户拍板）

| # | 待决项 | 决定 | 备注 |
|---|---|---|---|
| 1 | A 走哪一档 | **完整档** | `*` 进投影项 + JOIN 逐列 select；要改 79 例断言，实施时逐例核对语义 |
| 2 | B 严重度 | **2 高** | 我推荐 2 高的理由：命中即产出「能编译、能跑、真库必报错」的代码，属「主要功能失效 + 存在绕过方式（改用 lambda / 去掉别名）」；不到 1 严重是因为错误响亮、不静默返回错数据；若按纯可见性加权可降 3 中，但 SQL→Java 是主功能、别名写法极常见，按 2 高更贴近档位定义 |
| 3 | 三条同类候选 | **并入本册** | T-DistinctStar / T-ExpressionColumn / T-SerialVersionUid；核实读数回填 §三 |
| 4 | MPJ SFunction 渲染 | **立项（T-MpjWrapperApi，2 高）** | 2026-12-14 01:58 用户「可以 就按你的推荐」⇒ 走 §六 方案 (a)：保持 `MPJQueryWrapper`、MPJ 分支改吐字符串列名；配套把 MPJ jar 加进测试编译夹具 + 新增「MPJ 产物必须能编译」门禁；不选 (b) 换 `MPJLambdaWrapper` |

**仍未授权**：本册只立项，未改任何生产代码；开工需用户明确点头。

---

## 六、#4 MPJ SFunction 渲染 —— 建议（2026-12-14 01:5x 补，待拍板）

### 6.1 实测 API 形态（`javap` MPJ 1.5.9，`~/.m2/.../mybatis-plus-join-core-1.5.9.jar`）

- `com.github.yulichang.query.MPJQueryWrapper<T> extends AbstractWrapper<T, String, MPJQueryWrapper<T>>`
  ⇒ 列类型是 **String**：`groupBy/orderBy/eq` 只吃字符串列名；`select(String...)`、`selectAll(Class)`、`leftJoin(String)` 也都是字符串/Class 形态。
- `com.github.yulichang.wrapper.MPJLambdaWrapper`：有 `selectAll(Class)`、有 lambda `orderBy`，但 join 只有 `QueryJoin` 的 20 个 `leftJoin(Class, SFunction…, SFunction…)` 重载，**没有字符串 join**。

### 6.2 两条路

| 方案 | 做法 | 代价 |
|---|---|---|
| **(a) 推荐** | 保持 `MPJQueryWrapper`，MPJ 分支的 `groupBy` / `orderBy` / 条件统一渲染**字符串列名**（`groupBy("t.id")`、`eq("u.id", 1)`） | 改动集中在一处「按 Wrapper 形态选列表达式」的分支；与同一行已有的 `leftJoin("address a ON …")`、`selectAll(User.class)` 风格一致 |
| (b) 不推荐 | 换 `MPJLambdaWrapper` 让 SFunction 合法 | **一行改类型不够**：现有 join 是字符串形态，要整块改成 Class+SFunction 配对，还得要实体字段映射；改动面远大于 (a) |

### 6.3 建议（**2026-12-14 01:58 已拍板，全部采纳**）

1. 单独立项 **T-MpjWrapperApi**（并入本册），严重度 **2 高**：产物编译不过＝主功能失效，但错误显眼、可手改绕过。
2. 修法走 **(a)**：MPJ 分支只吐字符串列名，SFunction 仅留给 lambda 分支。
3. **配套门禁（关键）**：把 MPJ jar 加进测试编译夹具（`GeneratedProjectionCompiler`）的 classpath，新增「MPJ 产物必须能编译」用例 —— 现在全仓对 MPJ 产物**只有文本断言**，这正是这个坑能活到今天的根因。
4. **反例**：不要选 (b)。
