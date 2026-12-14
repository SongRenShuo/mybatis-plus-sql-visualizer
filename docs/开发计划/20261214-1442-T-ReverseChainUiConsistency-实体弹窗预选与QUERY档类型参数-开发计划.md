# T-ReverseChainUiConsistency —— 实体弹窗预选显示与 QUERY 档类型参数 · 开发计划

- **立项日期**：2026-12-14 14:42（UTC+8）
- **基线**：`lane/select-star-projection` @ `487b72324`（= 反向链六条修复的集成分支，CI gate 绿在 `91effe26b`）
- **来源**：2026-12-14 14:26–14:42 用户真机补验「三条未验项」时发现（沙盒 `build/MPSV-REVSILENT`，IU-2024.3.7.1，demo 工程）
- **状态**：**已立项 · 未实施**（未授权改代码）
- **关联册**：[20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md](20261214-0125-T-ReverseSilentDrop-星号投影与表别名残留-开发计划.md)（本册两条都是那轮补验的副产品，不在六条修复范围内）

---

## 一、为什么现在立这两条

反向链六条修复本身已收口（CI 绿 + 沙盒六项 PASS）。用户接手补验三条未验项时，**功能全过**，但暴露两处「产物对、界面/档位不一致」的问题：

| # | 现象 | 用户感知 |
|---|---|---|
| 1 | 实体选择弹窗打开时，主表与联表**两行都显示「未指定（回落字符串列名）」**，可产物里明明带上了 `DeviceInfoEntity` | 以为没自动识别到实体，于是手动点「选择...」重选一遍——白干 |
| 2 | 形态切到 `QueryWrapper（恒字符串列名）` 时，类型参数变成 `QueryWrapper<TOrder>` 并附「请按实际类名调整」；同一 SQL 在「自动」档给的是 `Order` | 明明能认出来，为什么这一档要我自己改类名 |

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

## 四、建议同时立项（**未拍板**）

**`T-JoinKeySwap` —— JOIN key 左右颠倒**（册 §3.5 已登记未立项）。

本轮补验 ① 就是被它挡住的：

- `ON t.id = a.user_id`（更常见的写法）⇒ 解析侧 `left=t.id / right=a.user_id`，生成侧假设 `left=副表 / right=主表` ⇒ `rightField = DeviceInfoEntity.columnToField["user_id"]` = null ⇒ `canLambdaJoin=false` ⇒ **回落字符串 join**（`MPJQueryWrapper` + `leftJoin("user_address a ON …")`）。
- `ON a.user_id = t.id`（副表列在前）⇒ 才走到 `MPJLambdaWrapper` + `.leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId)`。

也就是说：**MPJ_LAMBDA 分支功能是好的，但用户按自然语序写 SQL 就摸不到它**。建议单独立项（估 3 中：不静默错数据，但让一半用户拿不到更好形态）。

---

## 五、验收项

| # | 验收项 | 判据 |
|---|---|---|
| 1 | 弹窗预选可见 | 打开「选择实体类」时，有候选的行直接显示实体全限定名；无候选行显示「未指定」 |
| 2 | 预选与产物一致 | 不点任何东西直接 OK，产物头部「实体类 X 由表名 Y 匹配」中的 X 与弹窗显示一致 |
| 3 | QUERY 档类型参数 | `SELECT o.id FROM t_order o WHERE o.id = 1` + QUERY 档 ⇒ `new QueryWrapper<Order>()`、`.select("id")`、注释为「匹配」而非「推断」 |
| 4 | QUERY 档列名不变 | 同 SQL 的 `.select` / `.eq` 实参仍为字符串，无 `::get` |
| 5 | 其余四档零变化 | 自动 / Lambda / Wrappers / MPJ 档产物逐字不变（与 `487b72324` 基线对拍） |
| 6 | 反向验证 | 还原两处实现 ⇒ 对应用例恰红，还原后复绿 |

---

## 六、不做什么（边界）

- 不改实体解析策略（`EntityClassFinder` / `EntityResolver`）；
- 不改弹窗交互（「在依赖库中查找」、✕ 清空、OK/Cancel 语义）；
- 不碰 JOIN key 颠倒（另立 `T-JoinKeySwap`）；
- 不碰反向链六条修复已交付的任何行为；
- 不 push、不合 master、不动 `update/update.json`。
