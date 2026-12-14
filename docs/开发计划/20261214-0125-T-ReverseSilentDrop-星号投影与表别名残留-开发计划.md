# SQL 转 Java 反向链的两条既有缺陷 —— 星号投影静默丢列 / 表别名残留（立项册）

- **日期**：2026-12-14 01:25（UTC+8）
- **编号声明**：本册按 T- 命名，不占 D 号。两个任务：**T-SelectStarProjection（A）/ T-FromAliasResidue（B）**。
- **来源**：2026-12-14 00:49（UTC+8）用户「单独评估派子智能体去」→ 评估确认 BB-0007 的 `t.*` 副作用是幻影，但顺带挖出两条**改前就存在**的既有缺陷；2026-12-14 01:25 用户「单独立项，既有问题派子智能体去核实」。
- **核实方式**：独立子智能体在临时 detached worktree（基线 `lane/bounty-bb0004-0008-integration` @ `1385d62d8`）写探针跑真代码，另用 H2 2.2.232 `MODE=MySQL` 实测真库语义；工作树已删，主仓零改动。
- **基线**：本册立项基线 `master 8887fdb69`（车道 `lane/select-star-projection`）。
- **状态**：**已实施 · 已收口验收（未合 master）**——2026-12-14 01:45 拍板（A 完整档 / B 2 高 / 三条同类候选并入），02:07 开工；六条任务全部落地并合入集成分支 `lane/select-star-projection` @ `91effe26b`（已推双端）。读数：reverse 全包 **43 类 530 例 0 失败**、收口 `testFast` **523 类 5861 例 0 失败 8 skip**、CI gate run `49155725352` **15 success / 2 skipped / 0 failure**、沙盒真机六项 **全部 PASS**（详见 §七/§八/§九）。

---

## 零、结论速览

| 任务 | 缺陷 | 证据等级 | 建议严重度 |
|---|---|---|---|
| T-SelectStarProjection | `*` 让**整张投影清单**被放弃：单表无害（退化成全列），**JOIN 形态副表列与表达式列整段丢失，且零 warning** | 跑代码（生成文本 + 真实 MP `getSqlSelect()`） | **2 高**（静默丢数据） |
| T-FromAliasResidue | 生成器**从不渲染主表别名**，但列引用保留 `u.` 前缀 ⇒ 产物 `SELECT u.id FROM user WHERE (u.id = ?)`，真库必报错；**MCP 入口 100% 命中** | 跑代码 + **H2 真库实测** | **2 高**（按可见性可降 3 中，已拍板取 2 高） |
| T-MpjWrapperApi | JOIN 链**回落 `MPJQueryWrapper`**（字符串 Wrapper）时，`where`/`groupBy`/`orderBy` 仍渲染成 SFunction ⇒ **生成代码 javac 编译失败**；`MPJ_LAMBDA` 形态本身编译正常 | `javap` API 实测 + javac 实测（MP 3.5.17 + MPJ 1.5.8） | **3 中**（初判 2 高，核实后收窄：需「至少一个 JOIN 不可 lambda 化」才触发；按触发面上限可回 2 高） |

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

**同车道必须一起做的（核实后新增）**：`T-DistinctStar`（§3.1）——`JavaCodeGenerator.kt:182-198` 的 JOIN 分支整段没有 `result.distinct` 渲染，即使投影清单完整也不生成 DISTINCT；它和本条的写集**完全重叠**，单做星号会留下 C1-4 那条。实施顺序：C2 → C1 → A 主体。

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

## 三、三条同类候选 —— 核实完成，已并入本册（2026-12-14 02:0x 回填）

> 核实方式：临时 detached worktree @ `796aebb5f`，探针直调 `SqlReverseParser.parse` + `JavaCodeGenerator.generate`，再用**真 MP 3.5.17 运行期 `getSqlSelect()`** 与 **javac（MP 3.5.17 + MPJ 1.5.8）** 双实证；工作树已删、主仓零改动。原始读数 501 行留在工作区外。
> 任务名：**T-DistinctStar / T-ExpressionColumn / T-SerialVersionUid**（#4–#6 仍判不同类：报错型或有留痕）。

### 3.1 T-DistinctStar（建议 **3 中**）

**核实纠正了立项时的两点**：① 不是「星号路径独有」——`selectColumns` 为 null **或过滤后为空**的路径都丢；② **JOIN 分支无条件丢 DISTINCT**，即使投影清单完整（`selectColumns=[t.id, a.street]` 也不生成 DISTINCT）——`JavaCodeGenerator.kt:182-198` 整段没有 `result.distinct` 渲染，非 JOIN 分支才有（`:204`）。

| # | SQL | distinct | selectColumns | 生成关键行 | 真 MP `getSqlSelect()` |
|---|---|---|---|---|---|
| C1-1 | `SELECT DISTINCT * FROM user` | true | **null** | 无 `.select` | `null` |
| C1-2 | `SELECT DISTINCT id FROM user`（对照） | true | `[id]` | `.select("DISTINCT id")` | `DISTINCT id` ✅ |
| C1-3 | `SELECT DISTINCT t.*, a.street … JOIN` | true | **null** | `.selectAll(User.class).leftJoin(…)` | — |
| C1-4 | **`SELECT DISTINCT t.id, a.street … JOIN`（清单完整）** | true | `[t.id, a.street]` | `.select(...).select(...)` — **无 DISTINCT** | — |
| C1-5 | `SELECT DISTINCT (id + 1)` | true | null | 无 `.select` | — |
| C1-6 | `SELECT DISTINCT serialVersionUID` | true | `[serialVersionUID]`→空 | 无 `.select` | — |

**留痕**：不是零留痕，而是**误导性留痕**——实体形态会打印「整条查询已回落字符串 Wrapper，**保留全部投影及别名**」，而此时投影为空、DISTINCT 被吞。比零留痕更差。

**写集**：与 A **完全重叠**（`JavaCodeGenerator.kt:182-198` + `:203-207`），并入 A 车道，**不单开**。A 若只做「星号进投影项」而不动 DISTINCT，C1-4 那条仍会留着。

### 3.2 T-ExpressionColumn（建议 **2 高**）

**核实纠正**：只有**裸括号**（列首 token 为 `(`）会静默丢弃；`id + 1` / `id * 2` / `||` / `CASE WHEN` / `-id` 都是**可见 parse 错误**（另一类，不入册）。

| # | SQL | selectColumns | 生成关键行 | 真 MP |
|---|---|---|---|---|
| C2-1 | `SELECT (id + 1) FROM user` | **null** | 无 `.select` | `null`（全列） |
| C2-2 | `SELECT (id + 1) AS next_id` | **null**（**别名也丢**） | 无 `.select` | — |
| C2-3 | `SELECT id, (id + 1)` | **null**（**标量列 `id` 一起丢**） | 无 `.select` | `null` |
| C2-4 | `SELECT COUNT(*)` / `COUNT(*) AS cnt`（对照） | 保留 | `.select("COUNT(*)")` | — |

**留痕**：零留痕。**写集**：`SqlReverseParser.kt:568-571`（同 `parseSelectColumns` 函数，与 A 行区间不冲突）⇒ 与 A 同车道**顺序提交**。

### 3.3 T-SerialVersionUid（建议 **4 低**）

**核实确认零留痕**，且它是**唯一「既不保留列、也不留注释」的列类型**：
- 普通未映射列 → **保留为字符串** + `// 注意：以下列未在实体中找到对应字段…`（C3-7）
- 逻辑删除列 → 剔除但**有注释**（且无条件打印，C3-5/C3-6）
- `serialVersionUID` → 剔除，**且被 `unmappedColumns` 的 `filterNot { isIgnoredColumn }`（`:1051`）排除在「未映射」提示之外** ⇒ 双保险无痕

| # | SQL | selectColumns（解析→剔除后） | 生成关键行 |
|---|---|---|---|
| C3-1 | `SELECT serialVersionUID` | `[…]`→**空** | 无 `.select`（**静默放宽成全列**） |
| C3-2 | `SELECT id, serialVersionUID` | `[id, serialVersionUID]`→`[id]` | `.select(User::getId)`（**静默收窄**） |
| C3-3 | `SELECT serial_version_u_i_d`（snake） | →空 | 无 `.select` |
| C3-4 | 同上无实体 | →`[id]` | `.select("id")`，真 MP `getSqlSelect()=="id"` |

**写集**：`JavaCodeGenerator.kt:149` / `:907` / `:1051`，与 A、B **行区间均不相交** ⇒ **可独立车道**。

### 3.4 车道安排（按写集重叠度排）

| 车道 | 任务 | 理由 |
|---|---|---|
| 车道 1 | **C2 → C1 → A 主体**（同一条车道顺序提交） | 三者同 `parseSelectColumns` / `generateSelect` 面，A 与 C1 行区间完全重叠，C2 同函数 |
| 车道 2 | **B（表别名残留）** | 只动 `renderColumnRef`，与车道 1 不相交 |
| 车道 3 | **C3（serialVersionUID）** | 与 A/B 行区间均不相交，可并行 |
| 车道 4 | **C4（MPJ）** | 与 A/B 都重叠（JOIN 渲染块 + `renderColumnRef`），**必须排在 A/B 之后串行** |

### 3.5 附带观察（新登记，未立项）

**JOIN key 左右颠倒**：解析侧 `Condition.ColumnComparison(left=先出现, right=后出现)`（`SqlReverseParser.kt:1041`），生成侧假设 `left=副表 / right=主表`（`renderJoins` 里 `leftField = sub.columnToField[key.left]`、`rightField = entity.columnToField[key.right]`）。实证：`ON t.id = a.user_id` → `leftJoin(Address.class, Address::getId, User::getUserId)`（应为 `Address::getUserId, User::getId`）。
**现实影响被掩盖**：真实 `user` 实体通常无 `user_id` 列 ⇒ `rightField == null` ⇒ `canLambdaJoin=false` ⇒ 回落字符串 join（正确）。只有两表列名交叉命中时才**静默生成错误 JOIN**。证据等级：生成文本（未跑真库）。**未立项，建议后续单开。**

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
| 4 | MPJ SFunction 渲染 | **立项（T-MpjWrapperApi，3 中）** | 2026-12-14 01:58 用户「可以 就按你的推荐」⇒ 走 §六 方案 (a)：保持 `MPJQueryWrapper`、MPJ 分支改吐字符串列名；配套把 MPJ jar 加进测试编译夹具 + 新增「MPJ 产物必须能编译」门禁；不选 (b) 换 `MPJLambdaWrapper`。**02:0x 核实后严重度由 2 高收窄为 3 中**（MPJ_LAMBDA 形态编译正常，只有 JOIN 不可 lambda 化回落字符串 Wrapper 时才炸）——若要维持 2 高说一声 |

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

### 6.3 建议（**2026-12-14 01:58 已拍板采纳**；严重度经 02:0x 核实后由 2 高收窄为 3 中）

1. 单独立项 **T-MpjWrapperApi**（并入本册），严重度 **3 中**：产物编译不过＝主功能失效，但错误在 IDE 里粘贴即见（非静默），且**触发前提比原先估计窄**——见 6.4。
2. 修法走 **(a)**：MPJ 分支只吐字符串列名，SFunction 仅留给 lambda 分支。
3. **配套门禁（关键）**：把 MPJ jar 加进测试编译夹具（`GeneratedProjectionCompiler`）的 classpath，新增「MPJ 产物必须能编译」用例 —— 现在全仓对 MPJ 产物**只有文本断言**，这正是这个坑能活到今天的根因。
4. **反例**：不要选 (b)。

### 6.4 核实修正（2026-12-14 02:0x，javac 实测 MP 3.5.17 + MPJ 1.5.8）

原判断「MPJ 分支渲染 SFunction ⇒ 必编译失败」**过宽**，实测收窄为：

| # | 场景 | 生成形态 | javac |
|---|---|---|---|
| C4-1 | 题面 SQL + 完整实体 → **MPJ_LAMBDA** | `.leftJoin(Address.class, …)` + `.groupBy(User::getId)` + `.orderByAsc(User::getId)` | **exit=0 通过** |
| C4-2 | 同 SQL 强制 MPJ_QUERY | `MPJQueryWrapper` + SFunction 列 | **exit=1**（`StringJoin.leftJoin(String,Object...) is not applicable`） |
| C4-3 | **JOIN 无别名 → 自然回落 MPJ_QUERY** | `.leftJoin("address ON …")` + `.eq(User::getStatus, 1)` + `.groupBy(User::getId)` | **exit=1**（`incompatible types: String is not a functional interface`） |
| C4-4 | MPJ_LAMBDA + 未映射 groupBy 列 | `.groupBy("t.unknown_col")` | exit=0（lambda 有 String 重载，**不是缺陷**） |
| C4-6a/b/c | 隔离：`MPJQueryWrapper` 的 `eq(SFunction)` / `groupBy(SFunction)` / `orderByAsc(SFunction)` | — | 全部 **exit=1**；只有 `(String)` / `(List<String>)` 重载 |

⇒ **真实触发条件**：**至少一个 JOIN 不能 lambda 化**（副表别名不在 `subEntities`、ON 不是「恰好一个列等值对」、join key 列未映射）导致整链回落 `MPJQueryWrapper`，此时 where/groupBy/orderBy 仍吐 SFunction 才编译失败。多条件 ON、无别名 JOIN 在真实 SQL 里很常见，所以覆盖面仍不小——但确实不是「一进 MPJ 模式就炸」。

---

## 七、实施记录 · 第一批（2026-12-14 02:07—03:2x）

### 7.1 车道与提交

| 车道 | 任务 | 提交 | 新测试（修前 → 修后） | 反向验证 |
|---|---|---|---|---|
| `lane/star-projection-fix` | C2 裸括号表达式列 | `25315e55b` | `ExpressionColumnTest` 10 例：7 红 → 0 红 | 还原 `anyComplex` ⇒ 7 例恰红；复绿 |
| 同上 | C1 DISTINCT | `1d7f6ed4c` | `DistinctProjectionTest` 9 例：5 红 → 0 红 | ① DISTINCT 退回门内 ⇒ 3 例恰红；② JOIN 分支去掉 `.distinct()` ⇒ 2 例恰红 |
| 同上 | A 星号投影（完整档） | `5ba638f6d` | `SelectStarProjectionTest` 11 例：0 红（新契约） | 还原 `anyComplex → null` ⇒ JOIN 两条恰红 |
| `lane/from-alias-fix` | B 表别名残留 | `dd210400f` | `FromAliasResidueTest` 7 例：4 红 → 0 红 | 禁用剥除 ⇒ B1/B3a/B3b/B5 恰红；复绿 |
| `lane/serial-uid-fix` | C3 serialVersionUID 留痕 | `c46c5cada` | `SerialVersionUidProjectionTest` 5 例：4 红 → 0 红 | 注释逻辑置 false ⇒ 3 例恰红；两条对照仍绿 |

### 7.2 合流

`ea6828e02`（C3）→ `3069775be`（B）→ **`9184005e0`（A，冲突按「保留双方」解）** → `8bf78c195`（合流后断言修正）

- **冲突**：`JavaCodeGenerator.kt` 同位置各自新增——from-alias 的 `withoutTableAliasResidue` / `PLAIN_IDENTIFIER` 与 star-projection 的 `isStarColumn`，两块都留，无语义交叉。
- **合流后新暴露 1 处**：`DistinctProjectionTest.DISTINCT被过滤列_投影为空也保留DISTINCT` 断言 `code.contains("serialVersionUID")` 被 C3 新增的合法注释误伤（注释里就写着「列 serialVersionUID 不是数据库列」）。改为**先剔注释行再断言**，钉的仍是「不得作为列引用出现」，未放宽。
- **集成分支合并回归**：15 类 / **318 例 / 0 失败 0 错误 0 skip**（`--tests "*SelectStarProjection*" "*DistinctProjection*" "*ExpressionColumn*" "*FromAliasResidue*" "*SerialVersionUid*" "*SqlReverseParser*" "*JavaCodeGenerator*" "*SqlTokenizer*" "*ReverseRoundTripGate*" "*SqlToJavaRoundTrip*" "*AliasDualTrackDefense*"`，BUILD SUCCESSFUL 2m44s）。

### 7.3 既有断言改动清单（12 处，全部为收紧或语义修正，无放宽）

| 车道 | 文件 | 处数 | 说明 |
|---|---|---|---|
| A | `SqlReverseParserTest` | 7 | 1 例 `selectColumns` 契约 `null → [*]`；6 例 `SELECT *` 现在多一条星号留痕 warning（`warnings.size` +1，属**新增真实留痕**） |
| A | `ReverseRoundTripCorpus` | 1 | `select_all` 用例期望文案改为星号项契约 |
| A | `SqlToJavaRoundTripTest` | 1 | 同上（warnings 计数） |
| B | `AliasDualTrackDefenseTest` | 1 | 路径3c：`t.unknown_col AS total` → `unknown_col AS total`（去掉表限定，语义修正） |
| B | `JavaCodeGeneratorJoinTest` | 1 | `SELECT列带别名_生成selectAs`：单表形态不再带 `t.` 前缀 |
| C3 | `JavaCodeGeneratorMapResultTest` | 1 | `.select(` 子串断言 → `\n    .select` 链式行（新注释含「未生成 .select(...)」字样） |

### 7.4 在册风险（新增）

1. **B 只剥单表语句**：联表形态按 MPJ 的 `t` 语义保留主表前缀，若原 SQL 主表别名不是 `t`（`FROM user u … JOIN`），`u.` 仍会带出——与 §3.5「JOIN key 左右颠倒」同源，未立项。
2. **A 的 `DISTINCT *` 判定**：星号项使投影非空，`stringFallbackComment` 需把「只有星号项」视同投影为空（已按此修，见 `5ba638f6d`）。
3. **C3 注释用规范名**：snake/带别名形态下注释不显示用户原列名（为不破坏「生成物不含 snake 列名」的既有断言），精确度略降。

## 八、实施记录 · C4（MPJ，2026-12-14 03:06—03:36）

| 项 | 内容 |
|---|---|
| 提交 | `48bee0246`（test(build)：MPJ jar 进测试 classpath）、`87275fc3b`（fix(reverse)：MPJ_QUERY 不再吐 SFunction） |
| 生产改动 | `JavaCodeGenerator.kt`：`columnEntity` 在 `rawMode`（MPJ_QUERY）下取 null（条件/groupBy/having/orderBy 与 select 同走字符串）；`renderJoins` 新增 `rawMode` 形参 + 抽出 `stringJoin()`，MPJ_QUERY 下一律字符串 join（DeleteJoinWrapper 分支仍 lambda） |
| 门禁 | `GeneratedProjectionCompiler.compile(code, mpj)` + `assertMpjCompiles` / `assertMpjDoesNotCompile`；`build.gradle.kts` 加 `testImplementation(libs.mpj.core)`（MPJ 1.5.9，对齐 MP 3.5.17），**仅测试依赖，运行时零依赖不变** |
| 自检 | 新增 `门禁自检_MPJQueryWrapper吐SFunction必须编译失败`（`assertMpjDoesNotCompile`）——javac 层确实拒绝 SFunction，夹具缺件时会立刻红而非空转 |
| 读数 | `MpjWrapperApiTest` 8 例：4 红 → 0 红；`reverse.*` + `*Mpj*` 全包 **530 例 0 失败** |
| 反向验证 | ① 去掉 `columnEntity` 的 rawMode 分支 ⇒ 4 例恰红；② 只去掉 `renderJoins` 的 rawMode 接线 ⇒ 混合 JOIN 链 1 例恰红 |
| 超任务改动 | `renderJoins` 的 rawMode 化（不修则「一条 JOIN 可 lambda + 一条不可」的混合链仍编译不过）；因此改了 `SqlToJavaRoundTripTest` 1 例——原断言锁的正是「MPJQueryWrapper + 4 参 lambda join」这个编译不过的形态 |
| 遗留 | MPJ 产物只断言**编译**，未跑运行态语义（需 `TableInfo` 注册）；`t.` 前缀语义未连真库 |

**集成分支合并回归（C4 并入后，`b9203e451`）**：`cn.song.mybatisplus.visualizer.reverse.*` + `*SqlToJavaRoundTrip*` + `*AliasDualTrackDefense*` + `*Mpj*` = **43 类 / 530 例 / 0 失败 0 错误 0 skip**。

## 九、收口验收（2026-12-14 04:0x—08:0x）

### 9.1 CI gate（GitHub Actions，`build-plugin.yml` mode=gate）

- run **`49155725352`**，head **`91effe26b`**，结论 **completed success**：**15 success / 2 skipped（`registry`、`publish`）/ 0 failure**。
- 覆盖：build、agenttest、5 个测试分片、fast、verifyplugin、`verify` × 3 IDE（243 / 253 / 263）、`marketplace` × 3。

### 9.2 沙盒真机验收（IU-2024.3.7.1，工具窗「SQL → Java」页签）

装置：沙盒 `build/MPSV-REVSILENT`（init.gradle 设 sandboxContainer）、插件 `2026.12.12`、robot-server `0.11.23`（`127.0.0.1:8580`）；gradle → 可操作约 2m45s；仅首启 Trust 弹窗。

| # | SQL（用 demo 真实实体） | 实际生成关键行 | 判定 |
|---|---|---|---|
| 1 星号投影 | `SELECT t.*, a.address FROM car_device_info t LEFT JOIN user_address a ON t.id = a.user_id` | `.selectAll(DeviceInfoEntity.class)` + **`.select("a.address")`** | **PASS** |
| 2 DISTINCT | `SELECT DISTINCT id FROM t_order` | `.select("DISTINCT id")` | **PASS** |
| 3 括号表达式列 | `SELECT (id + 1) FROM t_order` | `.select("(id + 1)")` | **PASS** |
| 4 表别名 | `SELECT o.id FROM t_order o WHERE o.id = 1` | `.select(Order::getId).eq(Order::getId, 1)` + `// 注意：MP 无法表达表别名，已剥除 o.` | **PASS** |
| 5 serialVersionUID | `SELECT serialVersionUID FROM t_order` | `// 注意：列 serialVersionUID 不是数据库列，已从投影中移除` | **PASS** |
| 6 MPJ 形态 | `SELECT t.id, COUNT(a.id) AS cnt FROM car_device_info t LEFT JOIN user_address a ON t.id = a.user_id AND a.status = 1 GROUP BY t.id ORDER BY t.id` | `new MPJQueryWrapper<>(DeviceInfoEntity.class)` + `.select("t.id")` + `.groupBy("t.id")` + `.orderByAsc("t.id")`，**无 `::get`** | **PASS** |

- 失败项：**无**（无需派修复）。
- 证据：`.local/revsilent-shots/*.png`（18 张）、`.local/revsilent-out/*.java.txt`、`.local/revsilent-REPORT.md`（全 gitignored）。
- 沙盒已收：IDE / gradlew / daemon 全部 `taskkill /F`，复查无残留 java 进程；从主仓复制的 `record/robot-plugins` 已删。

### 9.3 未验项（如实）

1. 第 1 项的 **MPJ_LAMBDA 分支**：JOIN 副表在实体弹窗里默认「未指定」，需手选才触发；本轮走默认 OK，覆盖的是 MPJ_QUERY 分支的星号投影。
2. **右键 Action 入口**（`ConvertSqlToJavaAction`）：只验工具窗页签（与 Action 共用 `SqlToJavaConverter`），未单独点右键。
3. **形态下拉逐档**（自动/Lambda/字符串/MPJ）未逐档验证，六项均在默认「自动」下取值。

### 9.4 验收入口

集中验收材料见 [20261214-0811-T-ReverseSilentDrop-反向链六条修复-验收文档.md](../验收文档/20261214-0811-T-ReverseSilentDrop-反向链六条修复-验收文档.md)：六条逐项 UI 路径与逐字判据、三条未验项的补验操作、三种接收力度与回填表、不在验收面清单。

### 9.5 收尾状态

- 集成分支 `lane/select-star-projection` @ `91effe26b` 已推双端（本地 / origin / github 三处一致），CI gate 全绿。
- 四条车道工作树已删、`parallel_tasks` 登记已注销，分支保留备查；主仓 `master 8887fdb69` 未动。
- **未合 master、未打 tag、未改 `update/update.json`**（等用户发话）。
