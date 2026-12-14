# T-ReverseSilentDrop —— SQL→Java 反向链六条修复 · 验收文档

- **验收日期**：2026-12-14 08:11（UTC+8）
- **范围**：SQL→Java 反向链（`SqlReverseParser` → `JavaCodeGenerator`）的六条「静默丢弃 / 别名残留 / 列形态不合法」缺陷修复
- **立项册**：[20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md](../开发计划/20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md)（§七/§八/§九 为实施与收口记录）
- **基线**：`master 8887fdb69`；集成分支 **`lane/select-star-projection` @ `8fa4f053e`**（已推 Gitee + GitHub，三处 HEAD 一致）
- **CI**：GitHub Actions `build-plugin.yml` `mode=gate`，run **`49155725352`**（head `91effe26b`）= **15 success / 2 skipped（`registry`、`publish`）/ 0 failure**（含 243/253/263 三版 `verify` + `marketplace` 矩阵、5 个测试分片、fast、agenttest）
- **本地读数**：reverse 全包 **43 类 530 例 0 失败**；收口 `testFast` **523 类 5861 例 0 失败 0 错误 8 skip**
- **合流状态（2026-12-14 17:xx 更新）**：本册六条已随 `lane/select-star-projection` 于 `--no-ff` 合入 **master `b67f61350`**，并推 Gitee + GitHub（三处 HEAD 一致 `4b755cae6`）。**未打 tag、未改 `update/update.json`**。
- **合流后复验**：`testFast` **530 类 5927 例 0 失败 0 错误 8 跳过（6m08s）**；push-test run **`49258028065`**（head `4b755cae6`）自动触发。
- **本册验收面已扩**：同一批并入 master 的还有反向链 UI 一致性三条、`T-SourceFrameAlignment`、悬赏 `BB-0004~BB-0008` 五条 —— 见 **§八**（原 §三 的三处问题已全部实施，见 §3.1 更新）。

---

## 一、结论速览

| # | 任务 | 修复前（用户能感知的症状） | 修复后 |
|---|---|---|---|
| 1 | `T-SelectStarProjection` | `SELECT t.*, a.street …` 生成的投影**只剩 `selectAll(主实体)`**，副表列与表达式列整段消失，且**零提示** | `selectAll(主实体)` + `.select("a.address")` 等其余列照常生成；降级到全列时留 `// 注意` |
| 2 | `T-DistinctStar` | `DISTINCT` 被吞：投影为空或**联表形态**（即使列清单完整）都不生成 DISTINCT；还会打印「保留全部投影及别名」的误导注释 | 两个分支都渲染 DISTINCT；文案改为如实描述 |
| 3 | `T-ExpressionColumn` | `SELECT (id + 1)` 直接退化成全列（混排时连 `id` 一起丢），零提示 | 生成 `.select("(id + 1)")`，混排两列都在 |
| 4 | `T-FromAliasResidue` | `SELECT o.id FROM t_order o WHERE o.id = 1` → `.eq("o.id", 1)`，真库 `Unknown column 'o.id'` | 剥掉主表别名前缀并留 `// 注意：MP 无法表达表别名，已剥除 o.` |
| 5 | `T-SerialVersionUid` | `SELECT serialVersionUID …` 被静默剔除：或放宽成全列、或收窄成其余列，零提示 | 补 `// 注意：列 serialVersionUID 不是数据库列，已从投影中移除` |
| 6 | `T-MpjWrapperApi` | JOIN 不可 lambda 化回落 `MPJQueryWrapper` 时仍吐 `groupBy(User::getId)` → **生成代码编译不过** | 回落形态一律字符串列名（`groupBy("t.id")`）；新增 MPJ 产物**真 javac** 门禁 |

**已验**：沙盒真机六项（§二）+ 用户补验的三条未验项（§三）**全部 PASS**；补验暴露的 3 处问题（JOIN key 颠倒 / 弹窗标签 / QUERY 档类型参数）**已于 2026-12-14 晚全部实施并合入 master**，验收步骤见 §8.1。同批并入的还有 `T-SourceFrameAlignment`（§8.2）与悬赏五条（§8.3）。

---

## 二、逐条验收路径（想自己复点就按这个走）

### 2.0 前置

1. 分支：`git fetch && git checkout lane/select-star-projection`（或直接在 `.worktrees/lane-select-star-projection` 里）。
2. 起沙盒（任一方式）：
   - 你自己跑：`./gradlew runIde --args=<demo 工程路径>`（建议加 `.local/revsilent.init.gradle` 固定沙盒目录，见立项册 §九）
   - 或直接用你日常的开发沙盒
3. 打开工具窗 **SQL → Java** 页签（`View → Tool Windows → SQL Visualizer → SQL → Java`）。
4. 把下面每条的 SQL 粘进输入框 → 点转换（或 Ctrl+Enter）→ 看**结果区**生成的 Java。
5. 判据都在「期望」列里，**逐字比对关键行**即可，不要求整段一致（实体名/包名取决于你选的实体）。

> 我们验收时用的是 demo 仓真实实体：`car_device_info` → `DeviceInfoEntity`、`user_address` → `AddressDO`、`t_order` → `Order`。你换别的工程时把表名换成该工程里真实存在的表即可，判据形态不变。

### 2.1 星号投影保住副表列（#1）

```sql
SELECT t.*, a.address FROM car_device_info t LEFT JOIN user_address a ON t.id = a.user_id
```
- **期望**：结果里同时有 `.selectAll(DeviceInfoEntity.class)` 和 **`.select("a.address")`**（顺序可能不同）。
- **修复前**：只有 `selectAll(...)`，`a.address` 完全不见。
- **常见偏差**：若弹出「选择实体类」，副表默认「未指定」——这时走的是字符串 join 分支，`a.address` 仍应出现在 `.select(...)` 里。

### 2.2 DISTINCT 不再被吞（#2）

```sql
SELECT DISTINCT id FROM t_order
```
- **期望**：`.select("DISTINCT id")`（或 lambda 形态下等价保留 DISTINCT 语义）。
- **修复前**：`.select("id")`，DISTINCT 没了。
- 加验一条联表：`SELECT DISTINCT t.id, a.address FROM … LEFT JOIN …` → 期望同样保留 DISTINCT（这是修复前**清单完整也丢**的那条）。

### 2.3 括号表达式列（#3）

```sql
SELECT (id + 1) FROM t_order
```
- **期望**：`.select("(id + 1)")`。
- **修复前**：完全没有 `.select(...)`（退化成全列），或混排时把 `id` 一起吞掉。
- 加验混排：`SELECT id, (id + 1) FROM t_order` → 期望两列都在。

### 2.4 表别名剥除（#4）

```sql
SELECT o.id FROM t_order o WHERE o.id = 1
```
- **期望**：`.select(Order::getId)` / `.eq(Order::getId, 1)`（字符串形态则是 `.select("id").eq("id", 1)`），且头部有 `// 注意：MP 无法表达表别名，已剥除 o.`
- **修复前**：`.eq("o.id", 1)` —— 这段代码在真库执行会报 `Unknown column 'o.id'`。
- **别剥错**：`SELECT a.address FROM … LEFT JOIN user_address a …` 里的 `a.address` **必须保留**（副表列是真实 SQL 片段）。

### 2.5 serialVersionUID 留痕（#5）

```sql
SELECT serialVersionUID FROM t_order
```
- **期望**：`// 注意：列 serialVersionUID 不是数据库列，已从投影中移除`（仍不会生成 `.select("serialVersionUID")`，因为它不是 DB 列）。
- **修复前**：什么提示都没有，直接变成全列。

### 2.6 MPJ 回落形态可编译（#6）

```sql
SELECT t.id, COUNT(a.id) AS cnt FROM car_device_info t
LEFT JOIN user_address a ON t.id = a.user_id AND a.status = 1
GROUP BY t.id ORDER BY t.id
```
（关键是 **ON 有两个条件**，这会逼它回落字符串 Wrapper）
- **期望**：`new MPJQueryWrapper<>(DeviceInfoEntity.class)` + `.select("t.id")` + `.groupBy("t.id")` + `.orderByAsc("t.id")`，**不出现 `::get`**（即没有 `User::getId` 这类 SFunction）。
- **修复前**：`groupBy(User::getId)` / `orderByAsc(User::getId)` —— 粘进 IDE 就编译报 `incompatible types: String is not a functional interface`。
- **额外自检**：把生成代码粘到 IDE 里能编译通过（这条现在有自动化门禁：`MpjWrapperApiTest` 用真 javac 断言）。

---

## 三、三条未验项 —— 已由用户补验（2026-12-14 14:26–14:42）

用户在沙盒 `build/MPSV-REVSILENT`（IU-2024.3.7.1 + demo 工程）逐条补验，三条**全部通过**：

| # | 未验项 | 补验结果 | 读数 |
|---|---|---|---|
| 1 | MPJ_LAMBDA 分支 | **PASS** | `new MPJLambdaWrapper<DeviceInfoEntity>()` + `.selectAll(DeviceInfoEntity.class)` + **`.select(AddressDO::getAddress)`** + `.leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId)` |
| 2 | 右键 Action 入口 | **PASS** | 右键菜单触发，预览对话框正常；`SELECT DISTINCT id FROM t_order` 的预览保留 `DISTINCT id` |
| 3 | 形态下拉逐档（5 档） | **PASS** | 自动→`LambdaQueryWrapper<Order>`；QueryWrapper→`QueryWrapper<TOrder>` + `.select("id")`；LambdaQueryWrapper→`LambdaQueryWrapper<Order>`；Wrappers 工厂→`Wrappers.<Order>lambdaQuery()`；MPJLambdaWrapper→`MPJLambdaWrapper<Order>`。**五档均无 `o.` 前缀** |

### 3.1 补验暴露的三处问题（**2026-12-14 晚已全部实施并合 master**）

| # | 问题 | 原处置 | 现在（已实施） |
|---|---|---|---|
| 1 | **① 必须把 ON 写成反序才能摸到 lambda 分支**：`ON t.id = a.user_id`（自然语序）⇒ `rightField = DemoEntity.columnToField["user_id"]` = null ⇒ `canLambdaJoin=false` ⇒ 回落 `MPJQueryWrapper` + 字符串 join；写成 `ON a.user_id = t.id` 才走 MPJ_LAMBDA | 册 §3.5「JOIN key 左右颠倒」→ 立项 `T-JoinKeySwap`（3 中） | **已修** `f68df11f3`：生成侧新增 `normalizeJoinKey`（别名优先 → 字段回退 → 都不成立原样），`renderJoins` / `renderMConsumerJoin` / `canLambdaJoin` 三处同用；解析侧契约未动 ⇒ **两种语序产物一致**，自然语序也能走 lambda |
| 2 | **实体选择弹窗两行都显示「未指定」**，用户被迫手选（状态其实已预选） | 立项 `T-EntityDialogPreselectLabel`（3 中）；根因定案 **H1**（`EntitySelectionDialog.kt:84-88` 标签渲染早于 `selections` 赋值且此后无 refresh） | **已修** `390b9b769`：标签改在预选赋值后统一 refresh，「改选择」收成唯一写入口 `applySelection`；补 `selectionLabelForTest` 钉**标签文本**（既有测试只钉状态才让 bug 逃逸） |
| 3 | **QUERY 档类型参数用表名推断** `QueryWrapper<TOrder>` 并提示「请按实际类名调整」，同一 SQL 自动档给 `Order` | 立项 `T-QueryModeEntityType`（4 低）；须先跑矩阵确认列名仍是字符串 | **已修** `afd20b3de`：新增 `JavaCodeGenerator.EntityUsage`（QUERY 档 `TYPE_ONLY`）与 `SqlToJavaConverter.resolveGeneratedWrapper` —— 实体只用于类型参数与注释；矩阵 120 格，其余四档 96 格逐字不变 |

三条验收步骤见 **§8.1**。

### 3.2 快捷键备注

`Alt+Shift+J` 在用户本机未触发（右键入口正常）。插件确实声明了该键位（`plugin.xml:659`，`keymap="$default"`），IDE 日志无键位冲突记录 ⇒ 疑为本机 keymap 覆盖或输入法拦截，需在 **Settings → Keymap** 搜「SQL Visualizer」自查；**不构成插件缺陷判定**。

## 四、你如何接收验收（三种力度，挑一个）

### 方式 A：只看证据（约 1 分钟，不动机器）

读这份文档 §一 + §二 的期望值，再对一眼我们留的证据（都在 `.local/`，已 gitignore，不入库）：

- 截图：`.local/revsilent-shots/01-star.png` … `06-mpjquery.png`（每例还有 `*-dialog.png` 记录当时选的实体）
- 生成代码原文：`.local/revsilent-out/01-*.java.txt` … `06-*.java.txt`
- 沙盒验收明细：`.local/revsilent-REPORT.md`

判据：六张截图里的关键行与 §二 的「期望」逐字一致 ⇒ 认可。

### 方式 B：抽验 3 条（约 3 分钟，自己点）

按 §2.0 起沙盒，只跑这三条（覆盖三类不同机制）：
1. §2.1 星号投影（验证「丢列」类）
2. §2.4 表别名（验证「真库报错」类）
3. §2.6 MPJ 回落（验证「编译不过」类）

三条都对 ⇒ 可以按「通过」接收。

### 方式 C：全量 6 条 + 补 3 条未验（约 15 分钟）

按 §二 全跑一遍。三条未验项已由用户于 2026-12-14 14:42 补验通过（§三），**这一册现在零未验**，可以直接进发行流程。

### 回填位置

请在下面这张表里填你的结论（或直接在这份文档上改「你的判定」列），我按结果决定下一步：

| # | 项 | 我们的判定 | 你的判定（填 pass / fail / 未跑） | 备注 |
|---|---|---|---|---|
| 1 | 星号投影保住副表列 | PASS（沙盒） | | |
| 2 | DISTINCT 不被吞 | PASS（沙盒） | | |
| 3 | 括号表达式列 | PASS（沙盒） | | |
| 4 | 表别名剥除 | PASS（沙盒） | | |
| 5 | serialVersionUID 留痕 | PASS（沙盒） | | |
| 6 | MPJ 回落可编译 | PASS（沙盒 + javac 门禁） | | |
| 7 | MPJ_LAMBDA 分支 | PASS（用户补验 14:42） | | ON 反序限制已由 `T-JoinKeySwap` 修掉，见 §8.1 |
| 8 | 右键 Action 入口 | PASS（用户补验） | | 右键入口正常；快捷键见 §3.2 |
| 9 | 形态下拉逐档 | PASS（用户补验，5 档全过） | | 见 §三 |
| 10 | JOIN key 归一（`T-JoinKeySwap`） | PASS（自动化，零冲突合流） | | 自然语序 `ON t.id = a.user_id` 现在也应走 lambda，见 §8.1 #1 |
| 11 | 弹窗预选标签（`T-EntityDialogPreselectLabel`） | PASS（自动化钉标签文本） | | 打开弹窗应直接显示已预选实体，不用手选，见 §8.1 #2 |
| 12 | QUERY 档实体类型参数（`T-QueryModeEntityType`） | PASS（矩阵 120 格，其余四档逐字不变） | | 应给 `QueryWrapper<Order>`，见 §8.1 #3 |
| 13 | F1 显示与跳转同源（`T-SourceFrameAlignment`） | PASS（`SourceFrameAlignmentTest` 16 例） | | 需 agent 捕获 + 框架在 JAR 才有差异，见 §8.2 |
| 14 | F3 (c2) 无源码时明示不可跳转 | PASS（自动化） | | 来源段 `⚠无源码，不可跳转`，见 §8.2 |
| 15 | BB-0004 参数导入嵌套截断 | PASS（修前红→修后绿→摘掉必红） | | 见 §8.3 |
| 16 | BB-0005 日志空字符串吞参 | PASS（同上三读数） | | 见 §8.3 |
| 17 | BB-0006 JPA 多列排序合成伪列 | PASS（同上） | | 见 §8.3 |
| 18 | BB-0007 `t."signal"` 被当别名 | PASS（同上） | | 见 §8.3；**合流后曾出现 2 例过期断言，已对齐**（`4b755cae6`） |
| 19 | BB-0008 HAVING 的 OR/NOT 与嵌套括号 | PASS（提交人改法只到 6/7，本仓补到 7/7） | | 见 §8.3 |

**下一步（2026-12-14 17:xx 更新）**：
- ~~①合 master~~ → **已合**（`b67f61350`），并推双端 `4b755cae6`；本地 `testFast` 530 类 5927 例 0/0/8。
- ② 打 tag / 进发行清单：**待你点头**（按 17:30 的决定，需求池/悬赏的关单与新版本 tag 绑定，见 §8.4）。
- ~~③先做补验时新立项的两条再合~~ → **已实施并合入**（另加 `T-JoinKeySwap`，三条一起）。

---

## 五、不在验收面（明确排除）

- **正向链**（SQL 预览 / gutter / Wrapper→SQL 转换）：本次零改动，不在验收面。
- **`id + 1` / `id * 2` / `||` / `CASE WHEN` / `-id` 这些非括号表达式**：修复前就是**可见的解析报错**（不是静默丢弃），本次未改，仍会报错。
- **联表语句的主表别名**：按 MPJ 的 `t` 语义保留，不剥（若原 SQL 主表别名不是 `t`，`u.` 仍会带出）——这是册 §3.5 登记的既有缺陷，**未立项**，不在本次验收面。
- ~~**JOIN key 左右颠倒**（`ON t.id = a.user_id` 生成 `leftJoin(Address, getId, getUserId)`）~~ → **已修**（`T-JoinKeySwap`，`f68df11f3`），现在两种语序产物一致，验收步骤见 §8.1 #1。
- **MPJ 产物的运行态语义**（列名/参数在真库跑出来的结果）：本次只断言**编译通过**，未连库跑。
- **性能 / 内存 / 并发**：本次不涉及。
- **工程内部项（用户无需点验）**：CI/门禁脚本改动、`check-lessons-ids.py` 校验、`LESSONS` L180/L181/L182（编译残留、后台执行纪律、跨车道断言互斥）、派活清单的流程条款、`SqlTokenizerQuotedColumnTest` 的断言契约对齐（`4b755cae6`，**零用户可见变化** —— 生成产物本来就是剥除别名的形态，只是断言没跟上）。

---

## 六、附：本次改动面

- 生产代码：`reverse/SqlReverseParser.kt`（投影收集、星号项、DISTINCT、括号表达式）、`reverse/JavaCodeGenerator.kt`（JOIN 投影、DISTINCT 渲染、别名剥除、serialVersionUID 留痕、MPJ 列形态、`renderJoins` rawMode）
- 测试：新增 6 个测试类（`SelectStarProjectionTest` / `DistinctProjectionTest` / `ExpressionColumnTest` / `FromAliasResidueTest` / `SerialVersionUidProjectionTest` / `MpjWrapperApiTest`），同步 12 处既有断言（全部为收紧或语义修正，逐条记在册 §7.3）
- 构建：`build.gradle.kts` + `gradle/libs.versions.toml` 加 `testImplementation(mybatis-plus-join-core:1.5.9)`（**仅测试依赖，运行时零依赖不变**）

---

## 七、接手补验的完整步骤（三条未验项，2026-12-14 14:0x 补）

### 7.0 准备（约 3 分钟）

1. 工作树：`cd F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer/.worktrees/lane-select-star-projection`（分支 `lane/select-star-projection`）。
2. 起沙盒（二选一）：
   - 用固定沙盒目录：`./gradlew runIde -I .local/revsilent.init.gradle --args=F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo`
   - 或用你日常的 runIde 沙盒，只要插件是本分支构建的即可。
3. 沙盒起来后打开 demo 工程（`F:/code/.../mybatis-plus-sql-visualizer-demo`），首启会弹 **Trust and Open Project**，点 Trust。
4. 打开工具窗：**View → Tool Windows → SQL Visualizer → 「SQL → Java」页签**。

> 默认档位就是「自动（有实体 → Lambda，无实体 → 字符串列名）」，三条未验项都从这个默认态起步。

### 7.1 未验项 #1 —— MPJ_LAMBDA 分支

1. 粘进输入区：`SELECT t.*, a.address FROM car_device_info t LEFT JOIN user_address a ON t.id = a.user_id`
2. 点「转换」。会弹「选择实体类」：主表一般已自动解析成 `DeviceInfoEntity`；**副表那一栏默认是「未指定」——手动把它选成 `AddressDO`**（这是关键，不选就还是走字符串分支，等于没测到这一项）。
3. 看结果区，逐条判：
   - ✅ 出现 `.select(AddressDO::getAddress)`（副表列以 **SFunction** 形式出现）→ 说明真的走了 lambda 分支
   - ✅ 出现 `.leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId)`（或等价的类 + 两个 SFunction）
   - ⚠️ 如果 join 的两个 SFunction **左右颠倒**（写成 `DeviceInfoEntity::getId, AddressDO::getUserId` 之类），那是册 §3.5 登记的 **JOIN key 颠倒** 既有缺陷，**不算本项失败**，记下来单独报
   - ❌ 若副表列仍是 `.select("a.address")`（字符串）⇒ 副表没选上，重来一次
4. 把生成的代码粘到 IDE 里编译一遍（应有 MPJ 依赖，demo 的 join-demo 模块具备），**能编译 = 通过**。

### 7.2 未验项 #2 —— 右键 Action 入口

1. 在编辑器里随便打开一个 `.sql` 文件（或任何含 SQL 文本的文件），选中一段：`SELECT DISTINCT id FROM t_order`
2. 按 **Alt+Shift+J**（macOS：`⌘⇧J`），或右键 → 菜单**最后一项**（`EditorPopupMenu` 末尾）。
3. 期望：弹「Java 代码预览」对话框，内容与面板生成一致 —— **含 `DISTINCT id`**。
4. 再选中 `SELECT o.id FROM t_order o WHERE o.id = 1` → 同一入口，预览里**不带 `o.`**（并有一行 `// 注意：MP 无法表达表别名，已剥除 o.`）。
5. 注意：**多语句**输入时不会弹实体选择弹窗（`ConvertSqlToJavaAction.kt:107` 明写），所以别用多条语句去测弹窗行为。

### 7.3 未验项 #3 —— 形态下拉逐档（5 档）

用同一条 SQL：`SELECT o.id FROM t_order o WHERE o.id = 1`，在面板选项行第一行的**形态下拉**里逐档切：

| 档位文案 | 期望产物 | 判定 |
|---|---|---|
| 自动（有实体 → Lambda，无实体 → 字符串列名） | `.select(Order::getId).eq(Order::getId, 1)` | 通过 |
| QueryWrapper（恒字符串列名） | `.select("id").eq("id", 1)`，**无 `o.`** | 通过 |
| LambdaQueryWrapper（实体不可用时回落字符串列名） | `.select(Order::getId)` 系 | 通过 |
| Wrappers 工厂（Wrappers.lambdaQuery / Wrappers.query） | `Wrappers.lambdaQuery(Order.class)` 系形态 | 通过 |
| MPJLambdaWrapper（MyBatis-Plus-Join，需 MPJ 依赖；实体不可用时回落字符串列名） | 该 SQL 无 JOIN ⇒ 回落到字符串列名形态 | 通过 |

**统一判据**：任何一档**都不得回退到旧行为**（带 `o.` 前缀）。若某档带出了 `o.`，那一档就是失败项，请记下档位名。

### 7.4 记录与回填

1. 每条截一张结果区图，并把生成代码复制到 `.local/revsilent-user-accept/0N-*.txt`（`.local/` 已 gitignore）。
2. 回到本文档 §四 的 9 行回填表，把第 7/8/9 行填上 `pass` / `fail` / `未跑`。
3. 有 fail 把档位名或 SQL 原文一并写上——我按现象派子智能体修。

### 7.5 已知会干扰判断的三件事

- **`t_order` 在 demo 里有两个同名实体**（mp-demo 的 `Order`、jpa-hibernate-demo 的 `OrderEntity`），会弹「选择要预览的 SQL」，取第 1 项 `Order` 即可。
- **附件/缓存类干扰**：若你之前用旧插件跑过同样 SQL，IDE 可能命中缓存，重启沙盒再试。
- **`serialVersionUID` 那条不会有 `.select`**：它本来就不是 DB 列，判据是那条 `// 注意` 注释，不是投影。

---

## 八、后续三波并入 master 的改动（2026-12-14 晚，新增验收面）

本册原范围是「反向链六条」。合 master 时同一批还进了三波改动，凡涉及**用户可见行为**的都列在这里，逐条给了判据。三波各自的逐条读数与取证在其立项册里，本文只做验收指引。

### 8.0 合流与读数

| 项 | 值 |
|---|---|
| master | `b67f61350`（本册六条 + 三波改动，`--no-ff`） |
| 收口提交 | `4b755cae6`（含 `SqlTokenizerQuotedColumnTest` 断言对齐） |
| 远端 | Gitee + GitHub 三处 HEAD 一致 `4b755cae6` |
| 本地 | `testFast` **530 类 5927 例 0 失败 0 错误 8 跳过（6m08s）** |
| CI | push-test run `49258028065`（head `4b755cae6`）= **8 腿全 success**（`nightly-nudge` + `fast`×2 + `test`×5） |
| 未做 | 未打 tag、未改 `update/update.json` |

### 8.1 反向链 UI 一致性三条（原 §3.1 的三处问题）

**#1 JOIN key 归一（`T-JoinKeySwap`，`f68df11f3`，3 中）**

用 §7.1 那条 SQL，但**故意写成自然语序**：

```sql
SELECT t.*, a.address FROM car_device_info t LEFT JOIN user_address a ON t.id = a.user_id
```
- **期望（修复后）**：和反序写法产物一致 —— 出现 `.select(AddressDO::getAddress)` + `.leftJoin(AddressDO.class, …)`（lambda 形态），**不再回落 `MPJQueryWrapper` + 字符串 join**。
- **修复前**：自然语序必然回落字符串 join（`rightField == null` ⇒ `canLambdaJoin=false`）。
- **判据补充**：副表那栏仍要**手动选成 `AddressDO`**；两列方向（谁在左）不再影响结果。

**#2 弹窗预选标签（`T-EntityDialogPreselectLabel`，`390b9b769`，3 中）**

用 §2.1 的星号投影 SQL 点转换，让弹窗弹出来：
- **期望（修复后）**：两行**直接显示已解析/已预选的实体名**（如 `DeviceInfoEntity`），不是「未指定」；直接点「确定」即可，产物走「匹配」路径。
- **修复前**：状态层其实已预选，但标签停在「未指定」，用户被迫手选。
- **判读陷阱**：产物头部注释对手选与预选是**同一模板**，不能用它当「预选存在」的证据 —— 要看弹窗里的**标签文本**。
- **自动化**：`EntitySelectionDialogTest` 现钉标签文本（`selectionLabelForTest`），不只是状态。

**#3 QUERY 档实体类型参数（`T-QueryModeEntityType`，`afd20b3de`，4 低）**

形态下拉切到 **QueryWrapper（恒字符串列名）** 档，SQL 用 `SELECT id FROM t_order`：
- **期望（修复后）**：`QueryWrapper<Order>`（已解析实体），不再是 `QueryWrapper<TOrder>` +「请按实际类名调整」。
- **关键不变项**：该档**列名仍恒字符串**（`.select("id")`），实体只进类型参数与注释 —— 若某档突然变成 SFunction，那是回归。
- **自动化**：矩阵 120 格，其余四档 96 格逐字不变。

### 8.2 T-SourceFrameAlignment —— 日志来源与点击跳转同源（F1）+ 无源码明示（F3 (c2)）

立项册：[20261214-1517-T-SourceFrameAlignment-显示与跳转同源对齐-开发计划.md](../开发计划/20261214-1517-T-SourceFrameAlignment-显示与跳转同源对齐-开发计划.md)

**这波要看的是 SQL 日志面板，不是 SQL→Java 面板。** 前置条件比较苛刻，先说清楚：

| 判据 | 现象 |
|---|---|
| **F1 生效** | 同一条日志条目，来源段显示的文件行 **= 点击后跳到的文件行**（修复前会「显示框架帧、点一下进业务帧」） |
| **F3 (c2) 生效** | 框架在 JAR、工程里没有它的源码时，来源段显示 **`⚠无源码，不可跳转`**，点击**不再跳到别处** |
| 前缀过滤留下的回退帧 | 显示 **`⚠已按前缀过滤`**（文案已去掉「框架帧」——回退帧可能是业务帧，不是框架帧） |

- **触发条件**：必须走 **agent 增强捕获通道**（插件内置 agent attach 到应用），且框架在 **JAR** 里（工程内源码形态本来就不分叉，测不出差异）。
- **前提**：需要在「源码捕获帧过滤前缀」里登记框架包前缀；详见立项册 §七（沙盒 `selfdev-framework-demo` 的 H 组两个端点就是为此造的：`/selfdev/health/framework-probe`（框架线程）+ `-sync`（请求线程对照））。
- **自动化**：`SourceFrameAlignmentTest` 16 例；入库期换帧按 `sourceFile` 负缓存，成本实测 miss 27.58 µs/条、按负缓存摊销≈0。
- **可跳过**：这条的差异只在「框架在 JAR + 前缀未覆盖」的工程形态出现；你的日常工程如果是源码形态，**这条自然通过**（修复前后都落同一个帧）。

### 8.3 悬赏 BB-0004~BB-0008 五条（官网 Bug 悬赏修复）

立项册：[20261213-2345-T-BountyBB0004-0008-悬赏缺陷修复-开发计划.md](../开发计划/20261213-2345-T-BountyBB0004-0008-悬赏缺陷修复-开发计划.md)（§4.3 遗留风险）

| 编号 | 症状（修复前） | 复现输入 | 修复后判据 |
|---|---|---|---|
| BB-0004 | 参数导入时，JSON 首个对象/数组之后的同级标量**整份截断** | 参数串 `[{"a":1}], 2, 3` 一类嵌套后接标量的形态 | 后面的标量照常导入，不再丢；`skipValue` 跨类型嵌套仍是已知风险（`[{"a":[1]}]`） |
| BB-0005 | 日志还原遇**空字符串参数**，把后一个参数吞掉/错位 | `(String)` 类占位与后续参数混合的日志行 | 两参数分开还原，SQL 不错位 |
| BB-0006 | JPA 派生查询**多列排序**合成不存在的列 | `OrderByScoreDescIdAsc` | 拆成 `score desc, id asc` 两列；属性名以 Asc/Desc 开头（`OrderNumber`）不再被切断 |
| BB-0007 | SQL→Java 把 `t."signal"` 的**列名当别名** | `SELECT t."signal" FROM user t` | 投影与 `ORDER BY` / `GROUP BY` 都按整列还原（双引号列名保留，不再出现 `t. AS "signal"`） |
| BB-0008 | `HAVING` 的 **OR/NOT 与括号分组被拍平** | `HAVING a = 1 OR b = 2 AND NOT (c = 3 OR d = 4)` 一类 | 连接词与取反按原样渲染，嵌套子组补括号；根组不加多余括号 |

- **BB-0007 与别名剥除的交互（重要）**：`T-FromAliasResidue` 之后生成侧统一剥除主表别名，所以 BB-0007 的产物是 `.select("\"signal\"", "id")` / `.orderByDesc("\"signal\"")` —— **判断点是双引号列名没变成 `AS` 别名且不带 `t.` 前缀**，不要按「保留 `t.`」去判（合流时曾因此出现 2 例过期断言，已在 `4b755cae6` 对齐，零用户可见变化）。
- **每条都有三读数**（原版红 → 打补丁绿 → 摘掉必红），明细见各车道提交与册 §四。

### 8.4 判读陷阱与边界（这一批特有）

- **`⚠已按前缀过滤` vs `⚠无源码，不可跳转`**：两句话必须互斥 —— 前者表示「有位置但被过滤，点击仍能到」，后者表示「点一下到不了」。若发现同一句既暗示能跳又暗示不能跳，那是 bug，直接报。
- **FR-0056 / FR-0053 / FR-0054 / FR-0055 的站内状态仍是「处理中」**：按 17:30 的决定，**关单与新版本 tag 绑定** —— 修复已进 master，但要等正式版发出去才置「已修复」，避免提前宣布到货。悬赏 BB-0004~0008 的 status=3「待发放」同样随发版结算。
- **未合入 master 的 `lane/demo-layout-sync` 与本册无关**：那是 demo 仓物理 Maven 分层的适配车道（双布局探测），自己在 commit message 里写明「不并入 master」，**不在任何验收面**。

### 8.5 真机验收读数（2026-12-14 18:2x–19:5x，沙盒 `build/MPSV-ACCEPT1214`，全屏最大化）

沙盒：IU-2024.3.7.1 + demo 工程（`mybatis-plus-sql-visualizer-demo`），沙盒目录 `build/MPSV-ACCEPT1214`，窗口最大化 + 置顶；证据帧在 `build/MPSV-ACCEPT1214-shots/`（build 生命周期，不入 git）。

| 项 | 结论 | 读数 / 证据 |
|---|---|---|
| 8.1 #1 JOIN key 归一（自然语序） | **PASS** | `SELECT t.*, a.address FROM car_device_info t LEFT JOIN user_address a ON t.id = a.user_id` → `new MPJLambdaWrapper<DeviceInfoEntity>()` + `.selectAll(DeviceInfoEntity.class)` + `.select(AddressDO::getAddress)` + `.leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId);` |
| 8.1 #1 反序对照 | **PASS** | 把 ON 写成 `a.user_id = t.id` → 产物**逐字节相同**（两语序一致） |
| 8.1 #2 弹窗预选标签 | **PASS** | 两次打开「选择实体类」弹窗均直接显示 `主表 car_device_info DeviceInfoEntity` / `联表 user_address AddressDO`（不是「未指定」），可不动手直接 OK |
| 8.1 #3 QUERY 档实体类型参数 | **PASS（修复后复验）** | 形态切到 QueryWrapper 档，`SELECT id FROM car_device_info` → `new QueryWrapper<CarDeviceInfo>()`（表名推断占位类），底部提示「未找到对应实体，已生成字符串列名 QueryWrapper」。**根因**：工具窗口面板 `SqlToJavaPanel.kt:1115` 的 QUERY 早退分支不查实体（源码注释自称「未完成项」），右键 Action 入口（`ConvertSqlToJavaAction:81-95`）已修 ⇒ **两入口不一致**。已修：`SqlToJavaPanel` 的 QUERY 早退分支改为查主表候选（首个候选作主实体）再渲染，列名仍恒字符串。复验：`SELECT id FROM car_device_info` + QueryWrapper 档 ⇒ `// 实体类 DeviceInfoEntity 由表名 car_device_info 匹配` + `new QueryWrapper<DeviceInfoEntity>()` + `.select("id")`；零候选对照（`no_such_table_xyz`）⇒ `QueryWrapper<NoSuchTableXyz>` + 「未找到对应实体」文案不变、不崩 |
| 8.2 T-SourceFrameAlignment（F1 / F3 c2） | **PASS（真机）** | 给 demo 补了 JAR 态语料 `selfdev-jar-framework-lib`（独立构建、不在聚合 modules 里，IDE 无源码）+ 端点 37/38；沙盒挂 agent（`已挂载 pid`）后：**F1**——请求线程条目显示 `[SelfDevFrameworkController.jav…]`（业务帧），点 调用栈 里 `jarFrameworkProbeSync … SelfDevFrameworkController:415` 跳到 `SelfDevFrameworkController.java:415` ⇒ 显示=跳转同源；**F3(c2)**——JAR 框架线程条目显示 `[JarSqlInterceptor.java:78] ⚠无源码，不可跳转`。另：预览对话框的「调用栈」仍列原始 JAR 帧（捕获原文），与来源段显示不同源属设计使然 |
| 8.3 BB-0004 参数导入嵌套 | **PASS（定向测试收口）** | 多值输入对话框的值框右侧图标合成点击点不中（按钮太窄），GUI 路径未走到；改由定向测试收口：`ParamImportNestedSiblingTest` 4 例 + `ParamImportParserTest` 22 例 **0 失败**（同批 4 类 65 例 0 失败 0 错误；隔离 `GRADLE_USER_HOME` 跑，避开沙盒 JBR 锁） |
| 8.3 BB-0005 日志空串吞参 | **PASS** | 「日志 → SQL」页签粘 `==> Parameters: (String), 7(Integer)` → 还原 `WHERE status = '' AND name = 7 ;`（空串成 `''`，7 没被吞） |
| 8.3 BB-0006 JPA 多列排序 | **PASS** | demo 临时加 `findByNameOrderByIdDescNameAsc(String name)` 预览 → `ORDER BY id DESC, name ASC`（拆成两列；临时语料验完已 `git checkout` 还原） |
| 8.3 BB-0007 `t."signal"` 列名 | **PASS** | `SELECT t."signal", id FROM t_order t` → `.select("\"signal\"", "id")`：双引号列名保留、没变 `AS` 别名、无 `t.` 前缀 |
| 8.3 BB-0008 HAVING 的 OR/NOT | **PASS** | `HAVING a = 1 OR b = 2 AND NOT (c = 3 OR d = 4)` → `.having("a = 1 OR (b = 2 AND NOT (c = 3 OR d = 4))")`（OR/NOT 保留、子组补括号） |
