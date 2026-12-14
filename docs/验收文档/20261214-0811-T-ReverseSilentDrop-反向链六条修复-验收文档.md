# T-ReverseSilentDrop —— SQL→Java 反向链六条修复 · 验收文档

- **验收日期**：2026-12-14 08:11（UTC+8）
- **范围**：SQL→Java 反向链（`SqlReverseParser` → `JavaCodeGenerator`）的六条「静默丢弃 / 别名残留 / 列形态不合法」缺陷修复
- **立项册**：[20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md](../开发计划/20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md)（§七/§八/§九 为实施与收口记录）
- **基线**：`master 8887fdb69`；集成分支 **`lane/select-star-projection` @ `8fa4f053e`**（已推 Gitee + GitHub，三处 HEAD 一致）
- **CI**：GitHub Actions `build-plugin.yml` `mode=gate`，run **`49155725352`**（head `91effe26b`）= **15 success / 2 skipped（`registry`、`publish`）/ 0 failure**（含 243/253/263 三版 `verify` + `marketplace` 矩阵、5 个测试分片、fast、agenttest）
- **本地读数**：reverse 全包 **43 类 530 例 0 失败**；收口 `testFast` **523 类 5861 例 0 失败 0 错误 8 skip**
- **未合 master、未打 tag、未改 `update/update.json`**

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

**已验**：沙盒真机六项（§二）+ 用户补验的三条未验项（§三）**全部 PASS**；补验暴露的 3 处问题已单独立项/登记，不在本册修复范围。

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

### 3.1 补验暴露的三处问题（不在本册修复范围，已单独立项/登记）

| # | 问题 | 处置 |
|---|---|---|
| 1 | **① 必须把 ON 写成反序才能摸到 lambda 分支**：`ON t.id = a.user_id`（自然语序）⇒ `rightField = DeviceInfoEntity.columnToField["user_id"]` = null ⇒ `canLambdaJoin=false` ⇒ 回落 `MPJQueryWrapper` + 字符串 join；写成 `ON a.user_id = t.id` 才走 `MPJLambdaWrapper` | 册 §3.5「JOIN key 左右颠倒」，**建议立项 `T-JoinKeySwap`（待拍板）** |
| 2 | **实体选择弹窗两行都显示「未指定」**，用户被迫手选（功能本身没坏，产物正确） | 已立项 `T-EntityDialogPreselectLabel`（3 中），见 [20261214-1442 册](../开发计划/20261214-1442-T-ReverseChainUiConsistency-实体弹窗预选与QUERY档类型参数-开发计划.md)。**根因已定案 H1**：预选状态其实成立（既有绿测 `EntitySelectionDialogTest:41-42` 钉住状态），但 `EntitySelectionDialog.kt:84-88` 的标签渲染早于 `selections` 赋值且此后无 refresh ⇒ 标签停在「未指定」；H2（候选为空）经沙盒 `idea.log` 时间线排除（14:31/14:32 两次 dumb mode 均 0.6s 内退出） |
| 3 | **QUERY 档类型参数用表名推断** `QueryWrapper<TOrder>` 并提示「请按实际类名调整」，同一 SQL 自动档给 `Order` | 已立项 `T-QueryModeEntityType`（建议 4 低），同一册 |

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
| 7 | MPJ_LAMBDA 分支 | PASS（用户补验 14:42） | | 需把 ON 写成反序 `a.user_id = t.id`，见 §三 #1 |
| 8 | 右键 Action 入口 | PASS（用户补验） | | 右键入口正常；快捷键见 §3.2 |
| 9 | 形态下拉逐档 | PASS（用户补验，5 档全过） | | 见 §三 |

**下一步（等你点头）**：①合 master（`--no-ff`，合完跑一次全量确认）；②打 tag / 进发行清单；③先做补验时新立项的两条（`T-EntityDialogPreselectLabel` / `T-QueryModeEntityType`）再合。**三条未验项已于 2026-12-14 14:42 全部补验通过**，不构成合并阻塞。默认**不合、不打 tag**。

---

## 五、不在验收面（明确排除）

- **正向链**（SQL 预览 / gutter / Wrapper→SQL 转换）：本次零改动，不在验收面。
- **`id + 1` / `id * 2` / `||` / `CASE WHEN` / `-id` 这些非括号表达式**：修复前就是**可见的解析报错**（不是静默丢弃），本次未改，仍会报错。
- **联表语句的主表别名**：按 MPJ 的 `t` 语义保留，不剥（若原 SQL 主表别名不是 `t`，`u.` 仍会带出）——这是册 §3.5 登记的既有缺陷，**未立项**，不在本次验收面。
- **JOIN key 左右颠倒**（`ON t.id = a.user_id` 生成 `leftJoin(Address, getId, getUserId)`）：同样登记未立项，不在本次验收面；真实实体下会被 `rightField == null` 回落掩盖。
- **MPJ 产物的运行态语义**（列名/参数在真库跑出来的结果）：本次只断言**编译通过**，未连库跑。
- **性能 / 内存 / 并发**：本次不涉及。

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
