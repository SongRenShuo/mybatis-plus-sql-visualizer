# T-ReverseChainUiConsistency —— 实体弹窗预选显示、QUERY 档类型参数与 JOIN key 归一 · 开发计划

- **立项日期**：2026-12-14 14:42（UTC+8）
- **基线**：`lane/select-star-projection` @ `487b72324`（= 反向链六条修复的集成分支，CI gate 绿在 `91effe26b`）
- **来源**：2026-12-14 14:26–14:42 用户真机补验「三条未验项」时发现（沙盒 `build/MPSV-REVSILENT`，IU-2024.3.7.1，demo 工程）
- **状态**：**已实施 · 待推送**（2026-12-14 14:42 两条立项、14:48 加 `T-JoinKeySwap` 一起做；15:5x 三条全部合入集成分支 `lane/select-star-projection` @ `977206be3`，主控复验 24 类 481 例 0 失败，详见 §七）
- **关联册**：[20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md](20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md)（本册两条都是那轮补验的副产品，不在六条修复范围内）

---

## 一、为什么现在立这三条

反向链六条修复本身已收口（CI 绿 + 沙盒六项 PASS）。用户接手补验三条未验项时，**功能全过**，但暴露两处「产物对、界面/档位不一致」的问题：

| # | 现象 | 用户感知 |
|---|---|---|
| 1 | 实体选择弹窗打开时，主表与联表**两行都显示「未指定（回落字符串列名）」**，可产物里明明带上了 `DeviceInfoEntity` | 以为没自动识别到实体，于是手动点「选择...」重选一遍——白干 |
| 2 | 形态切到 `QueryWrapper（恒字符串列名）` 时，类型参数变成 `QueryWrapper<TOrder>` 并附「请按实际类名调整」；同一 SQL 在「自动」档给的是 `Order` | 明明能认出来，为什么这一档要我自己改类名 |
| 3 | `ON t.id = a.user_id`（自然语序）时 JOIN 退化成字符串形态，反序写才出 lambda | 我照常写 SQL 就摸不到更好的形态 |

两条都不影响生成代码的正确性，但都属「信息不一致 / 界面在骗人」，与用户此前明确反感的「静默 / 误导」同源。

---

## 二、T-EntityDialogPreselectLabel（建议 **3 中**）

### 2.1 现象与读数

- 弹窗截图（用户 14:33 提供）：`主表 car_device_info 未指定（回落字符串列名）` / `联表 a user_address 未指定（回落字符串列名）`，两行都有 ✕。
- **用户 14:42 补充事实**：弹窗默认**没有自动填入**，两个实体都是他手动点「选择...」选的。
- 产物（手选后）：
  ```
  // 实体类 DeviceInfoEntity 由表名 car_device_info 匹配
  new MPJLambdaWrapper<DeviceInfoEntity>()
      .selectAll(DeviceInfoEntity.class).select(AddressDO::getAddress)
      .leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId);
  ```

### 2.2 根因定案：**H1（预选存在，标签未刷新）**，H2 已排除

三条证据：

| # | 证据 | 结论 |
|---|---|---|
| 1 | **既有绿测** `EntitySelectionDialogTest.testRowsPreSelectFirstCandidate`（`src/test/.../ui/EntitySelectionDialogTest.kt:41-42`）断言 `dialog.selectedForTest(MAIN_KEY) == 第一个候选`，且该测试在本分支 5861 例全绿中通过 | **状态层预选确实成立** |
| 2 | `EntitySelectionDialog.kt:84-88`：`buildRow(row)`（内部 `refreshRow` 读 `selections`）先执行，`selections[row.key] = row.candidates.firstOrNull()` 后执行，此后**无任何 refresh** | **显示层不刷新** ⇒ 标签停在「未指定」 |
| 3 | 沙盒 `idea.log`：`14:31:32.399 enter dumb mode` → `14:31:32.615 exit`、`14:32:32.085 enter` → `14:32:32.686 exit`，均在 0.6s 内退出；用户 14:33 操作时**不在 dumb 态** | 排除 H2 的一条主要机制——`EntityClassFinder.find` 的 dumb 早退（`EntityClassFinder.kt:65`）当时不会命中 |

用户看到「未指定」后去手选，属**被标签误导**；产物从头到尾是对的（第一轮 `MPJQueryWrapper` 的头部同样写着「实体类 DeviceInfoEntity 由表名 car_device_info 匹配」＝ entity 非空）。

> **教训（写进用例要求）**：既有测试只钉了**状态**（`selectedForTest`），没钉**显示**（标签文本），所以「状态对、显示错」这类 bug 一直逃逸。本单必须补标签断言。

### 2.3 代码缺陷与改法（H1 的直接原因）

`src/main/kotlin/cn/song/mybatisplus/visualizer/ui/EntitySelectionDialog.kt:82-90`

```kotlin
for (row in currentRows) {
    panel.add(buildRow(row))                              // buildRow 内部调 refreshRow()
    selections[row.key] = row.candidates.firstOrNull()    // 赋值却在后面
}
```

`buildRow` 里 `refreshRow(row, selectedLabel)` 读的是 `selections[row.key]`，此刻还是 `null` ⇒ 若候选存在，标签会被渲染成「未指定」且此后**再没有任何一次 refresh**，永久停在错的状态。这是**静态可证**的缺陷，与 H1/H2 谁成立无关。

**改法（二选一，建议 B）**
- **A**：把赋值挪到 `buildRow` 之前。
- **B（建议）**：循环结束后统一再 `refreshRow` 一遍——**不依赖顺序**，将来谁在 `buildRow` 里加依赖 `selections` 的逻辑也不会再踩。

### 2.4 配对用例（新增 `EntitySelectionDialogPreselectTest`）

| # | 场景 | 期望 |
|---|---|---|
| 1 | 单候选 | 标签显示该候选全限定名（非「未指定」） |
| 2 | 多候选 | 标签显示**第一个**候选 |
| 3 | 无候选 | 标签显示「未指定（回落字符串列名）」 |
| 4 | 点 ✕ 清空后 | 标签回「未指定」 |
| 5 | 手动选择后 | 标签显示所选类 |

**反向验证**：还原成「先 buildRow 后赋值且不 refresh」⇒ 用例 1/2 恰红，3/4/5 仍绿。

**关键要求**：用例 1/2 必须断言**标签文本**，不能只断言 `selectedForTest`——既有测试正是只断言状态才让这个 bug 逃逸。现有访问器只有 `selectedForTest(key)`（`EntitySelectionDialog.kt:257`），需**同步补一个 `selectionLabelForTest(key): String`**（读 `selectionLabels[key]?.text`），否则测不到显示层。

### 2.5 风险

纯 UI 显示，**零产物变化**；`refreshRow` 是既有方法，复用它不引入新路径。

---

## 三、T-QueryModeEntityType（建议 **4 低**）

### 3.1 现象与读数

同一条 `SELECT o.id FROM t_order o WHERE o.id = 1`：

| 档位 | 产物头部 | 类型参数 |
|---|---|---|
| 自动 | `// 实体类 Order 由表名 t_order 匹配` | `LambdaQueryWrapper<Order>` |
| QueryWrapper（恒字符串列名） | `// 实体类名 TOrder 由表名 t_order 推断，请按实际类名调整` | `QueryWrapper<TOrder>` |

### 3.2 根因

`JavaCodeGenerator.kt:905-908`：`entity == null` 时走「按表名推断类名」分支并附「请按实际类名调整」提示。QUERY 档在调用链上**不传实体**（恒字符串列名 ⇒ 不需要列→字段映射），于是 entity 为 null，即便同一份 SQL 的候选已经被解析出来（弹窗里就有）。

### 3.3 改法

QUERY 档也把**已解析的候选实体**传给生成器，但**只用于**：① 类型参数；② 头部「实体类 X 由表名 Y 匹配」注释。列名渲染仍走字符串（`.select("id")`、`.eq("id", 1)`），不引入任何 SFunction。

### 3.4 必须先验的副作用（这是本条唯一的风险点）

`entity != null` 会顺带打开几处以实体为条件的旁路：

- `unmappedColumns(...)` ⇒ 多出「以下列未在实体中找到对应字段」注释；
- 逻辑删除列跳过与对应注释（`@TableLogic` 自动注入条件的识别）；
- 可能的未映射列字符串回落提示。

所以实施前必须先跑**矩阵读数**，确认「只多注释、列名形态不变」：

| 维度 | 取值 |
|---|---|
| 档位 | QUERY 为主；其余四档回归确认零变化 |
| 实体 | 有候选 / 无候选 |
| 语句 | 单表 / JOIN / 带 GROUP BY·HAVING / 带 DISTINCT |

判据：`.select(...)` 与 `.eq(...)` 的**实参仍是字符串**；类型参数从 `TOrder` 变 `Order`；注释只增不减且措辞如实。

### 3.5 不做什么

- 不改其余四档的实体传递；
- 不改列名渲染（不把 QUERY 档「顺手 lambda 化」）；
- 不动 `resolveWrapperFormat` 的档位分发语义。

---

## 四、T-JoinKeySwap（**2026-12-14 14:48 用户拍板：一并立项、一起做**，建议 **3 中**）

### 4.1 现象

`ON t.id = a.user_id`（自然语序，主表列在前）时，JOIN 退化成字符串形态：

```
new MPJQueryWrapper<>(DeviceInfoEntity.class)
    .selectAll(DeviceInfoEntity.class).select("a.address")
    .leftJoin("user_address a ON t.id = a.user_id");
```

把 ON 反过来写（`ON a.user_id = t.id`）才走到 lambda：

```
new MPJLambdaWrapper<DeviceInfoEntity>()
    .selectAll(DeviceInfoEntity.class).select(AddressDO::getAddress)
    .leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId);
```

**MPJ_LAMBDA 分支功能本身是好的，但用户按自然语序写 SQL 就摸不到它**——这是本轮补验 ① 被卡住的直接原因。

### 4.2 根因

- 解析侧：`SqlReverseParser.kt:1072` 造 `Condition.ColumnComparison(column, right)`，`column` = `=` 左侧先出现的列，`right` = 右侧。**不带任何角色语义**（谁是副表、谁是主表）。
- 生成侧：`JavaCodeGenerator.kt:334-335`（`renderJoins`）、`:376-377`（子查询 join）、`:435-436`（`canLambdaJoin`）**三处都假设 `key.left` 属于副表、`key.right` 属于主表**：
  ```kotlin
  val leftField  = sub.columnToField[key.left.columnName]      // 副表找 left
  val rightField = entity.columnToField[key.right.columnName]  // 主表找 right
  ```
- 于是 `ON t.id = a.user_id` ⇒ `sub.columnToField["id"]` 命中（副表也有 id 列）、`entity.columnToField["user_id"]` = null（主表无 user_id）⇒ `canLambdaJoin=false` ⇒ 回落字符串 join。

### 4.3 改法（**归一化在生成侧做，解析侧不动**）

理由：解析侧只是如实记录 SQL 原文顺序，不该替生成侧决定角色；而「谁是副表」只有生成侧知道（`join.alias` + `sub`）。

新增一个归一化函数，在上述**三处调用点统一使用**：

```kotlin
/** 把等值列对归一到「left=副表列、right=主表列」的角色语义。 */
private fun normalizeJoinKey(
    key: Condition.ColumnComparison,
    joinAlias: String?,
    sub: EntityTarget,
    entity: EntityTarget?,
): Condition.ColumnComparison
```

判定顺序（先强后弱，避免误判）：

1. **别名判定（首选）**：`key.left.tableAlias == joinAlias` 且 `key.right.tableAlias != joinAlias` ⇒ 原样；反之 ⇒ 交换。两侧别名都等于 joinAlias 或都不等于 ⇒ 进第 2 步。
2. **字段判定（回退）**：`sub` 有 `left` 列且（`entity == null` 或 `entity` 有 `right` 列）⇒ 原样；否则 `sub` 有 `right` 列且 `entity` 有 `left` 列 ⇒ 交换。
3. **都不成立 ⇒ 原样返回**（保持既有行为，`canLambdaJoin` 会自然判 false 走字符串 join，不会凭空造错）。

交换只影响 SFunction 的左右参数顺序，**语义完全等价**（等值 join 对称），不改变生成代码的行为。

### 4.4 配对用例（新增 `JoinKeyDirectionTest`）

| # | SQL | 期望 |
|---|---|---|
| 1 | `… LEFT JOIN user_address a ON t.id = a.user_id`（自然语序） | `.leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId)` |
| 2 | `… LEFT JOIN user_address a ON a.user_id = t.id`（反序） | 与 #1 **逐字相同** |
| 3 | 无别名 `… JOIN user_address ON id = user_id` | 两种写法产物相同，且能 lambda 化 |
| 4 | 多条件 ON（`AND a.status = 1`） | 主键对归一化后仍进 `ext` 链，不退回字符串 join |
| 5 | 非等值 ON（`ON t.id > a.user_id`） | 仍字符串 join（不变，`ColumnComparison` 不成立） |
| 6 | `canLambdaJoin` 一致性 | #1 与 #2 均为 true（此前 #1 为 false） |
| 7 | 歧义保护：两表同名列（`ON t.code = a.code`） | 原样不交换，行为不变（写清这条是刻意的） |

**反向验证**：去掉归一化调用 ⇒ 用例 #1、#2（相等性）、#6 恰红；#3–#5、#7 仍绿。

### 4.5 风险

- 三处调用点必须**同时**归一化，漏一处会出现「`canLambdaJoin` 说能 lambda、实际渲染取不到字段」的不一致；
- 子查询 join 路径（`:376`）也在内，别只改 `renderJoins`；
- 不碰解析侧的 `ColumnComparison` 语义（`SqlReverseParserTest` 里有对 left/right 的断言，改解析侧会连带改契约）。

---

## 五、验收项

| # | 验收项 | 判据 |
|---|---|---|
| 1 | 弹窗预选可见 | 打开「选择实体类」时，有候选的行直接显示实体全限定名；无候选行显示「未指定」 |
| 2 | 预选与产物一致 | 不点任何东西直接 OK，产物头部「实体类 X 由表名 Y 匹配」中的 X 与弹窗显示一致 |
| 3 | QUERY 档类型参数 | `SELECT o.id FROM t_order o WHERE o.id = 1` + QUERY 档 ⇒ `new QueryWrapper<Order>()`、`.select("id")`、注释为「匹配」而非「推断」 |
| 4 | QUERY 档列名不变 | 同 SQL 的 `.select` / `.eq` 实参仍为字符串，无 `::get` |
| 5 | 其余四档零变化 | 自动 / Lambda / Wrappers / MPJ 档产物逐字不变（与 `487b72324` 基线对拍） |
| 6 | 反向验证 | 还原各处实现 ⇒ 对应用例恰红，还原后复绿 |
| 7 | JOIN key 归一 | `ON t.id = a.user_id` 与 `ON a.user_id = t.id` 两种写法的 JOIN 产物**逐字相同**，且都走 lambda |
| 8 | 三处调用点一致 | `renderJoins` / 子查询 join / `canLambdaJoin` 对同一 join 给出**一致**判定（不存在「说能 lambda 但渲染取不到字段」） |

---

## 六、不做什么（边界）

- 不改实体解析策略（`EntityClassFinder` / `EntityResolver`）；
- 不改弹窗交互（「在依赖库中查找」、✕ 清空、OK/Cancel 语义）；
- 不改解析侧 `ColumnComparison` 的 left/right 语义（归一化只在生成侧做，避免连带改 `SqlReverseParserTest` 契约）；
- 不碰反向链六条修复已交付的任何行为；
- 不 push、不合 master、不动 `update/update.json`。

---

## 七、实施记录（2026-12-14 14:48—15:55）

### 7.1 车道与提交

| 车道 | 任务 | 提交 | 读数（车道自报） |
|---|---|---|---|
| `lane/dlg-preselect-fix` | T-EntityDialogPreselectLabel | `390b9b769` | 新用例 5 条（标签文本）+ 既有 11 例全绿；回归 EntitySelectionDialog + SqlToJavaPanel 四类 99 例 0 失败；**零产物变化**（纯显示层） |
| `lane/query-entity-type-fix` | T-QueryModeEntityType | `afd20b3de` | 副作用矩阵 120 格逐格对拍：其余四档 96 格**逐字不变**；QUERY 无候选 24 格逐字不变；QUERY 有候选 12 格仅类型参数（`TOrder`→`Order`）与头部措辞（推断→匹配）变化，列名/条件/投影零变化 |
| `lane/join-key-swap-fix` | T-JoinKeySwap | `f68df11f3` | 新用例 7 条；修前 1/2/4/6 红、3/5/7 绿；回归 JavaCodeGenerator 族 141 + SqlReverseParser 84 + SqlToJavaRoundTrip 21 + ReverseRoundTripGate 7 + SelectStarProjection 11 + MpjWrapperApi 8 + SqlToJavaConverter/JoinDiagram 133，**既有期望值零改动** |

### 7.2 实施中的设计判断（都要在册）

1. **弹窗**：改法取「循环后统一 refresh」而非「把赋值挪前」，并把「改选择」收成唯一写入口 `applySelection(row, psiClass?)`（选择回调 / ✕ 清空 / 测试缝共用），杜绝「只改 `selections` 漏刷标签」再犯。测试访问器补了 `selectionLabelForTest` / `selectionLabelToolTipForTest` / `selectForTest`。
2. **QUERY 档**：单传实体不够——实测让实体参与**映射**会顺带打开逻辑删除跳过（静默丢 `AND deleted = 0`）、未映射列提示、UPDATE/DELETE 列名变 SFunction、多表 DELETE 变 `DeleteJoinWrapper`，全部与「恒字符串列名」档位语义冲突。因此新增 `JavaCodeGenerator.EntityUsage`（QUERY 档声明 `TYPE_ONLY`），实体只进 wrapper 类型参数与头部注释；同时新增 `SqlToJavaConverter.resolveGeneratedWrapper` 统一形态分发，保证 QUERY 档 JOIN 走 `MPJQueryWrapper`（字符串 join）而不是被实体带入 MPJ_LAMBDA。**QUERY 档不弹实体选择框**（多候选取首）。
3. **JOIN key**：归一化只在生成侧（新增 `normalizeJoinKey(key, joinAlias, sub, entity)`），三处调用点（`renderJoins` / `renderMConsumerJoin` / `canLambdaJoin`）同时使用；判定顺序「别名优先 → 字段回退 → 都不成立保持原样」；解析侧 `ColumnComparison` 契约一行未动。

### 7.3 合流与主控复验

- 合流：`03074e06c`（弹窗）→ `f3eeadad0`（QUERY）→ `977206be3`（JOIN），**零冲突**。
- **主控复验**：`--tests "*EntitySelectionDialog*" "*QueryModeEntityType*" "*JoinKeyDirection*" "cn.song.mybatisplus.visualizer.reverse.*" "*SqlToJavaPanel*" "*SqlToJavaRoundTrip*"` = **24 类 / 481 例 / 0 失败 0 错误 0 skip**。
- **踩坑（写进 LESSONS 候选）**：三条车道各自编译过、合流后首跑出现 **144 例 `NoSuchMethodError: JavaCodeGenerator.generate$default(...)`** —— 不是真失败，是 Kotlin 增量编译产物残留（`generate` 签名新增参数，旧测试字节码仍指向旧 default 桥）。`--rerun-tasks` **清不掉**；必须删 `build/classes/kotlin` + `build/kotlin` + `build/tmp/compile*` 全量重编，并清 `build/test-results/test` 再读 XML，否则读到的是上一轮的旧 XML（我第一次读到的 1 例 `NoClassDefFoundError` 就是旧 XML）。

### 7.4 遗留

1. `Alt+Shift+J` 在本机未触发（右键入口正常、`plugin.xml:659` 已声明、日志无冲突）⇒ 疑 keymap/输入法，未列为插件缺陷。
2. QUERY 档不弹实体选择框是本次的设计取舍：多候选取首、副表实体不参与该档渲染；若产品上希望该档也能手选，需另开单。
3. JOIN key 归一未覆盖「两表同名列」的歧义场景（刻意保持原样，见 §4.4 #7）。
