# T-MultiValueUiPolish —— 多值输入按钮形态优化与对话框回显

- **编号声明**：本册新占 **D333（FR-0053）**。`grep -rl "D333" docs src buildSrc` 实测 0 命中（仅本册自述）；当前最高为 D332（FR-0052，同日已合 master `f954d34cb`）。FR 编号当前最高 FR-0052 ⇒ 本册取 **FR-0053**。
- **基线**：`master f954d34cb`（FR-0051/FR-0052 合流后）。本文档行号以此为准。
- **来源消息**：2026-12-11 22:43（UTC+8；原始 sent-at `2026-12-11T14:43:49.901Z`, UTC）——
  > 「我看到关于 in 的问题，sql 预览窗口目前是输入框右边一个按钮按钮里是三个点，这个 ui 应该进行优化并且弹框里应该进行回显当前填写的内容，现在分析需求生成开发计划文件」
- **状态**：**已拍板（2026-12-11 22:53，用户「可以按推荐」+ 追加「不要主动读剪贴板是不是更合理」）**——§七 已改拍板结论，D333-D1 按用户意见修订为**不读剪贴板**。
- **实施状态（2026-12-12，车道 `lane/fr0053-multivalue-ui`）**：T2/T3/T4/T5 **已完成**（`src/main` 5 个值框换 `ExtendableTextField` + 内嵌 `AllIcons.Actions.AddList` 扩展、删按钮与 `clipboardSeed()`、对话框回显 + 早退 + 读数行、测试改造 13/9 例、bundle 与 CHANGELOG）。**T1 形态探针与真机走查未做**——GUI 归主会话（同一时刻只允许一个 GUI 操作者）。逐项读数见 §八 / §九。

---

## 一、需求拆解（用户原话 → 可验收的三条）

| # | 诉求（原话） | 拆成可验收的判据 |
|---|---|---|
| R1 | 「输入框右边一个按钮，按钮里是三个点，这个 ui 应该进行优化」 | 值框旁不再是一个带边框、占位与值框相当的**独立按钮**；控件形态与 IDE 内既有「框内小图标」一致；值框因此拿回被吃掉的宽度 |
| R2 | 「弹框里应该进行回显当前填写的内容」 | 打开对话框时，文本域内容是**当前值框里正在生效的那段文本**；值框为空时才回落剪贴板 |
| R3 | 「现在分析需求生成开发计划文件」 | 本册（含方案对比、待拍板项、实施拆分、验收判据）；**不动代码**，等拍板 |

R1 / R2 都只动 UI 层与对话框初值，**不碰** `MultiValueInput` 的解析语义（D332-D1..D6 已定，改它等于推翻上一单）。

---

## 二、现状（读数，非推测）

### 2.1 控件形态

`SqlPreviewPanelParamPanel.kt:1713` 的 `newMultiValuePasteButton()`：

```kotlin
JButton(MpSqlVisualizerBundle.message("panel.multiValue.paste.button"))  // 文案 = 「…」
    .apply {
        toolTipText = ...tooltip
        isFocusable = false
        margin = Insets(2, 4, 2, 4)   // 默认左右各 14px 会把条件行撑宽，已压到 4px
    }
```

即：**一个真实的 JButton**，文案是单个省略号字符，带完整按钮边框与内边距。真机形态见 `.local/acceptance/fr5152/b2-01-preview.png`：条件行 `☑ username IN (?) [值框] [ … ]`，值框被压到只剩约一行文字宽，右侧按钮边框醒目、与值框视觉重量不对称。

### 2.2 五个挂载点（漏挂一枚 = 那个框不能多值输入）

| # | 行号 | 位置 | 值框构造点 |
|---|---|---|---|
| 1 | `1271` | 普通参数行（wrapper `inList` / XML `#{}`） | `buildParamRow` 内 `JBTextField(16)` |
| 2 | `1535` | wrapper 条件值框 | 条件行内 `JBTextField` |
| 3 | `1760` | XML `<foreach>` 值框 | `JBTextField` |
| 4 | `1878` | iBatis `iterate` 值框 | `JBTextField` |
| 5 | `1913` | iBatis 占位符值框 | `JBTextField` |

### 2.3 宽度预算现状

- `1235` / `1285` 两处注释写明：**按钮宽度与它那一个 hgap 不进标签预算**（当初为了不让 800px 用例当场红）。
- 于是按钮的宽度只能从**值框**里出：`SqlPreviewPanelConditionRowWidthTest` 的 800px 分栏用例实测标签 299px / 预算 303px（只差 4px），值框被压到极限。
- 结论：按钮改成**不占宽**的形态，等于同时修 R1 与「值框过窄」这个既有问题——这是本单唯一一处可以给出**量化收益**的地方。

### 2.4 对话框初值现状（R2 的病灶）

`MultiValuePasteDialog.kt:118` 全文 118 行；初值来自 `clipboardSeed()`：

```kotlin
MultiValuePasteDialog(project, MultiValuePasteDialog.clipboardSeed())
```

即**永远取系统剪贴板**，与值框里当前内容无关。真机证据 `.local/acceptance/fr5152/b2-02-dialog.png`：值框里是 `"a4","b4"`，对话框里却是剪贴板里的另一段文本——用户看到的是「打开对话框，我填的东西没了」，这正是 R2 报的问题。

用例 `MultiValuePasteDialogTest.testInitialTextComesFromSystemClipboard`（第 23 行）**把这个口径写死了**，改回显必须同步改写该用例。

### 2.5 测试耦合面（改形态会红在哪）

| 测试 | 耦合点 | 改形态后的处置 |
|---|---|---|
| `SqlPreviewPanelMultiValueInputTest`（14 例） | `multiValueButtons()`（L200-205）遍历组件树取 `JButton` + `PROP_MULTI_VALUE_BUTTON`；L352/361/368/374 四处 `single()` / `map` 断言 | 枚举口径要改（见 §五 T4） |
| `MultiValuePasteDialogTest` | `testInitialTextComesFromSystemClipboard` | 改写成「回显值框内容 / 空框回落剪贴板」两例 |
| `MultiValueInputGuardTest` | 只测解析，不碰 UI | 不动 |
| `SqlPreviewPanelConditionRowWidthTest` | 800px 标签预算读数 | 形态变了要复测（预期值框变宽、标签不变） |

---

## 三、平台能力核实（javap 实测 IU-243，不是查文档）

在 `ideaIU-2024.3.7.1-win/lib/app-client.jar` 上直接 `javap`：

```
public class com.intellij.ui.components.fields.ExtendableTextField
        extends com.intellij.ui.components.JBTextField
        implements com.intellij.ui.components.fields.ExtendableTextComponent
```

- **继承自 `JBTextField`** ⇒ 现有所有把值框当 `JBTextField` 用的代码（`PROP_MULTI_VALUE_APPLY`、`text` 监听、`emptyText`、`paramFields` 集合）**无需改签名**，只需把 5 个构造点换成 `ExtendableTextField`。
- 可用 API：`addExtension(Extension)` / `setExtensions(...)` / `getExtensions()`；
  `Extension.create(Icon, Icon, String tooltip, Runnable action)`（含 hover 图标形态）、`getActionOnClick()`、`getTooltip()`、`getIconGap()`、`getButtonSize()`。
- 图标常量实测存在：`AllIcons.Actions.MenuPaste`、`AllIcons.Actions.More`、`AllIcons.Actions.MoreHorizontal`、`AllIcons.General.InlineAdd`。

---

## 四、方案对比（R1）

| 方案 | 形态 | 省宽 | 原生度 | 风险 | 判 |
|---|---|---|---|---|---|
| **A 值框内嵌扩展图标** | `ExtendableTextField` + `Extension`（图标贴在框内右缘，同「清空 X」「搜索框内图标」） | **≈ 整个按钮宽度**（按钮消失，值框吃回） | 高（平台标准组件 + 标准扩展点） | 图标命中区仅 16px（真机可点性待验）；`ExtendableTextField` 会接管边框绘制，外观需与其它 `JBTextField` 对齐 | **推荐** |
| B 独立图标按钮 | `JButton(AllIcons.Actions.MenuPaste)` + 去边框 + rollover 高亮 | 约一半（≈24px 仍占宽） | 中（无边框按钮不是平台唯一惯例，hover 要自己拼） | 自绘 hover 有 L117「同源实现两份」的味 | 退路 |
| C `TextFieldWithBrowseButton` | 平台「框 + …浏览按钮」组合 | 不省（按钮约 30px） | 高 | 语义是「浏览/选择」，用于「编辑多值」属借用；内部自管 `BorderLayout`，嵌进现有 `FlowLayout` 行要验 | 不取 |

**推荐 A**：它同时是唯一能给出量化收益的方案（值框宽度 +≈按钮宽度），且完全走平台扩展点、不新增自绘代码。

---

## 五、方案设计（R2 + A 的落位）

### 5.1 对话框初值：只回显值框，**不自动读剪贴板**（D333-D1，2026-12-11 22:53 按用户意见修订）

```
seed = field.text        // 值框为空就是空串，不去碰剪贴板
```

- **原样回显**（不做任何拆行/改引号）：用户看到的就是现在生效的那段，零语义漂移；确定后 `normalize` 往返幂等（`normalize` 对已规范化文本是不动点）。
- **删掉 `clipboardSeed()` 这条路径**。用户原话「不要主动读用户剪贴板是不是更合理」——是，理由三条：
  1. 剪贴板里可能是密码/令牌，插件在**没有粘贴动作**时去读属越界；
  2. 上一版「打开对话框看到的不是我填的东西」这个报障，本身就是它造成的（§2.4）；
  3. 用户想粘贴时 `Ctrl+V` 进文本域是平台标准动作，我们一行代码都不用写。
- 代价：DBX「复制一列 → 点按钮 → 直接确定」从一步变两步（点按钮 + `Ctrl+V`）。可接受；若日后确实要一键，加一枚**显式**「从剪贴板粘贴」按钮（仍由用户点击触发），本轮不做。
- 备选 **D2 拆行回显**（`parse` 后一行一个值）：更好逐行编辑，但 `parse` 会剥引号/去空白，`O'Reilly`、`'abc'` 这类形态往返**不幂等**，必须先加往返守卫测试才能上。**本轮不做**。

### 5.2 光标位置（D333-D3）

打开时**光标置末尾、不选中**。理由：回显的意义是「在现有内容上续写/微调」，全选会让「随手一敲」清空全部值——误伤代价远大于「整体替换」的便利（整体替换仍有 `Ctrl+A`）。

### 5.3 「已识别 N 项」读数（D333-D4，可选）

对话框底部加一行灰字：`已识别 3 项 → 将写回 3 个值`，由 `MultiValueInput.parse(text).size` 实时刷新。
顺带补上一单的遗留：`parse` 上限 `RuntimeSlotValues.MAX_LOOP_ITEMS`（200），超限时这行改说「仅取前 200 项」（面板层仍无 ℹ 通道，但对话框里能说清）。

### 5.4 「打开→确定」不改内容时早退（D333-D5，必须拍板）

回显上线后，「打开对话框 → 直接点确定」变成**高频路径**。当前 `applyMultiValuePasteText` 在文本未变时仍会跑 `PROP_MULTI_VALUE_APPLY`（`SqlPreviewPanelParamPanel.kt:1686-1693`），等于重跑一次变更链（可能重建参数区、丢焦点/滚动位置）。

- 建议：`if (field.text == normalized) return`（早退）。
- 但那条分支当初的注释理由是「文本没变时 setText 不产生文档事件，权威态才不会与框内文本脱节」——**本轮 grep 未找到任何用例覆盖它**，需在 T2 里确认它到底防的是什么；若确有必要（例如召回回写路径），则改成「显式点击确定才跑、文本未变不跑」的区分语义。

**T2 调查结论（2026-12-12，已核实无依赖 ⇒ 直接早退）**

那条防御分支防的是「权威态被写、值框文本没写」导致的分叉，本轮把权威态的每一处写入都过了一遍，
**没有任何一条只写权威态而不写值框**：

| 写入点 | 是否同时落值框文本 |
|---|---|
| 召回 `syncParamFieldText(source, value)` | 是（`paramFields.forEach { if (source 匹配 && text != value) text = value }`） |
| 导入 `importParams` → `paramValues[source] = value` | 是（紧接着 `syncParamFieldText`） |
| foreach 快照恢复 `SNAPSHOT_FEV` | 是（`xmlForEachValues[expr]` + `xmlForEachValueFields[…].text = value`） |
| 普通召回分支 → `paramValues[source] = value` | 是（`syncParamFieldText`） |
| 建框期初值 | 值框文本本身取自权威态（`paramValues` / `xmlForEachValues` / `ibatisIterateValues`） |

于是「文本已等于规范化结果」只可能发生在用户**没有改动**对话框内容时——此时权威态本就等于框内文本，
再跑一遍变更链只是重渲染一次（可能丢焦点/滚动位置），是纯损耗。故按原建议**直接早退**，
不需要退到「显式点确定才跑」的区分语义。`PROP_MULTI_VALUE_APPLY` 的登记保留下来当
「该框变更链」的显式入口，早退语义由 `SqlPreviewPanelMultiValueInputTest
#testUnchangedTextSkipsApplyChainButChangedTextStillWritesThrough` 拿它取证（文本未变时调用次数必须为 0）。

---

## 六、改动清单（预估）

| 文件 | 改动 | 规模 |
|---|---|---|
| `ui/SqlPreviewPanelParamPanel.kt` | `newMultiValuePasteButton()` → `installMultiValueExtension(field)`；5 个构造点换 `ExtendableTextField`；5 个挂载点改调用；`applyMultiValuePasteText` 早退 | 中 |
| `ui/MultiValuePasteDialog.kt` | **删 `clipboardSeed()`**（不再读剪贴板）；构造参数 `initialText` 由调用方传值框文本；光标置末尾；标题自适应；「N 项」行；Ctrl+V 提示（`JBTextArea` 没有 `emptyText`，提示并入顶部 hint 文案） | 小 |
| `resources/messages/MpSqlVisualizerBundle*.properties` | tooltip 文案改「编辑多个值…」（回显后不再是纯粘贴）；可选 hint 微调 | 4 键 ×2 语言 |
| 测试 3 个文件 | 枚举口径 + 回显两例 + 早退一例 + 宽度复测 | 中 |

---

## 七、拍板结论（2026-12-11 22:53，用户「可以按推荐」+ 追加一条）

| # | 项 | 结论 | 理由 |
|---|---|---|---|
| 1 | R1 形态 | **A 内嵌图标**（`ExtendableTextField` + `Extension`） | 唯一省宽且全走平台扩展点；B（独立图标按钮）作 A 真机不可点的退路 |
| 2 | R2 回显口径 | **D1 原样回显**，且**不读剪贴板**（用户追加） | 零语义漂移；剪贴板可能是密码/令牌，无粘贴动作时读属越界（§5.1） |
| 3 | 「已识别 N 项」 | **加** | 顺带补 200 项截断的可见性 |
| 4 | 文案 | **自适应**：空框「粘贴多个值」/ 非空「编辑多个值」 | 空框时它确实是粘贴，有内容时才是编辑；两键都留 |
| 5 | 图标 | **`AllIcons.Actions.AddList`**（列表+加号，IU-243 javap 实测存在） | 一眼是「列表」而非「更多操作」；次选 `General.InlineAdd`/`InlineAddHover`（平台自带 hover 对） |
| 6 | 「打开→确定」早退 | **做**，但 T2 先确认那条防御分支防什么 | 回显后这是高频路径；现在文本没变仍重跑变更链，可能丢焦点/滚动位置 |

---

## 八、实施拆分

| 任务 | 内容 | 验收判据 | 门禁 |
|---|---|---|---|
| **T1 形态探针（先做，真机）** | 沙盒里给一个 `ExtendableTextField` 挂 `Extension`，robot 点图标 + 读组件树 | ① 点击能开对话框；② 值框宽度前后读数（预期 +≥40px）；③ 截图对照边框外观 | 只读，不改生产代码。**本轮未做**——GUI 归主会话（同一时刻只允许一个 GUI 操作者），本车道只做非 GUI 部分 |
| **T2 生产改造** ✅ | 5 个值框换 `ExtendableTextField` + 装扩展；删 `newMultiValuePasteButton()` / `multiValuePasteButton()` / `PROP_MULTI_VALUE_BUTTON`；`applyMultiValuePasteText` 早退（§5.4 结论：实测无依赖，直接早退） | 编译通过；落点改由 `ExtendableTextField.extensions` 枚举（见 T4）；早退调查结论见 §5.4 补记 | `compileKotlin compileTestKotlin` **绿**（BUILD SUCCESSFUL, 3m34s） |
| **T3 对话框回显** ✅ | 初值 = 值框文本（**空则留空，不读剪贴板**）；删 `clipboardSeed()`；光标末尾不选中；标题自适应；「已识别 N 项 / 仅取前 200 项」行 | 打开即看到值框内容；空框时对话框为空、OK 禁用、`Ctrl+V` 可粘（提示并入顶部 hint） | 定向用例 9 例全绿 |
| **T4 测试改造** ✅ | ① `multiValueButtons()` → `valueFields()` / `multiValueFields()`（按 `ExtendableTextField.extensions` 枚举）；② 剪贴板两例 → `testInitialTextEchoesGivenValueVerbatim` + `testEmptyInitialTextStaysEmptyAndIgnoresClipboard`（哨兵 `SENTINEL-CLIP`）；③ 新增早退用例 + 无独立按钮用例 + 只读 foreach 无扩展用例；④ 宽度用例复测 | 面板用例 10 → **13** 例（只增不减）；对话框用例 4 → **9** 例；全绿 | 未新增 `*Guard*` / `*SourceScanTest` 类 ⇒ 无需登记 `GUARD_CLASSES`（`GuardSelfTestCoverageMetaGuardTest` 8 例仍绿） |
| **T5 文案与账** ✅ | bundle：删 `panel.multiValue.paste.button`，新增 `panel.multiValue.edit.title` / `panel.multiValue.paste.count` / `panel.multiValue.paste.count.truncated`（中英各一份），改 `paste.tooltip` / `paste.hint`；CHANGELOG `[Unreleased]` 一条；本册回填读数 | `check-changelog-entry-length.py --strict` 超限 **0**（最长 120 字）；`BundleParityGuardTest` 5 例绿 | 同左 |

**合流前最小门禁**（按 2026-12-11 拍板口径）：默认只跑 `GuardSelfTestCoverageMetaGuardTest`；本单**新增/改写了测试类** ⇒ 加跑 `testFast`（约 5m30s）。定向面：`SqlPreviewPanelMultiValueInputTest` + `MultiValuePasteDialogTest` + `MultiValueInputGuardTest` + `SqlPreviewPanelConditionRowWidthTest`。

---

## 九、验收判据（可量化）

1. **形态**：组件树里 `JButton` 形态的「…」按钮计数 = **0**；5 个值框各挂 1 个 extension（读数写进册）。

   **实测（2026-12-12，非 GUI 部分）**：`SqlPreviewPanelMultiValueInputTest` 逐落点枚举
   `ExtendableTextField.extensions`，5 个落点各 **1** 个扩展（tooltip 非空、action 非 null）：
   ① 普通参数值框 1；② wrapper 条件值框 1；③ XML foreach 值框 1；④ iBatis iterate 1；⑤ iBatis 占位符 1。
   只读 foreach（`item="criterion"`）**0** 个。文案为 `…` 的 JButton 在四个夹具面板里计数均为 **0**
   （`testNoStandaloneMultiValueButtonRemains`）。真机可点性（T1）仍待主会话 GUI 走查。

2. **宽度**：800px 分栏下值框宽度 ≥ 改造前 + 40px（同一夹具、同一视口，前后读数并列）；标签预算 303px 不变。

   **实测（`SqlPreviewPanelConditionRowWidthTest`，同夹具同视口）——与本条预期不符，按实测订正**：

   | 读数 | 800px 分栏（视口 400） | 500px 分栏（视口 250） |
   |---|---|---|
   | 行 `preferredSize.width` | 400（= 视口，D324-A 钳制） | 250（= 视口） |
   | 标签文本自然宽 / 复选框 pref | 299px / **324px（未截断）** | 截断，**173px**（≥ `MIN_CHECKBOX_TEXT_WIDTH`） |
   | 值框 `preferredSize.width` / 实宽 | **94px / 94px** | 94px / 94px |
   | 行内子件 | JCheckBox / 空行尾标注 / ExtendableTextField = **3**（旧形态 4，多一枚按钮） | 同左 |

   - **值框宽度并没有 +40px**：条件行是 `FlowLayout(LEFT)`，子件不拉伸，值框首选宽由列数决定
     （`JBTextField(8)` 92px → `ExtendableTextField(8)` **94px**，+2px 是 UI/边框差异）。
     真正让出来的是**行宽**：旧形态多一枚 `JButton("…")`（实测 pref **26px**）+ 一个 hgap（4px）
     ⇒ 本行少 **30px**，窄分栏下更不容易折行。
   - 标签预算口径未变：`relabelParamLabels` 走的那条路径（`ref.reservePx` 为行尾标注预留）里
     值输入框宽本来就没被扣，故 800px 下标签仍是完整 299px 文本（未截断），与改造前一致。
   - 顺带订正一处：`valueFieldsPreferredWidth` 的探针由 `JBTextField(8)`（92px）换成同型
     `ExtendableTextField(8)`（94px），构建期预算不再少留 2px。

3. **回显**：5 个值框分别填 `1,2,3` / `"a4","b4"` / `O'Reilly` 后打开对话框，文本域内容**逐字等于**值框内容；清空值框后打开，文本域**为空**且 OK 禁用——同时把剪贴板预置成哨兵文本 `SENTINEL-CLIP`，验证它**没有被读进对话框**。

   **实测**：`MultiValuePasteDialogTest` 三形态逐字回显各 1 例；空初值 ⇒ `pastedText()==""` + OK 禁用；
   剪贴板置 `SENTINEL-CLIP` 后「空初值」「非空初值」两例都断言哨兵**未出现**在对话框内容里。
   另加：光标 = `text.length` 且无选中；标题空/非空自适应；读数行 `已识别 3 项` / 引号内逗号算 1 项 /
   只有分隔符算 0 项；`MAX_LOOP_ITEMS+1` 项 ⇒ `仅取前 200 项（输入共 201 项）`。

4. **早退**：值框 `1,2,3` 打开对话框直接确定 → 面板不重建（焦点/滚动位置不变），SQL 输出不变。

   **实测**（`testUnchangedTextSkipsApplyChainButChangedTextStillWritesThrough`）：把
   `PROP_MULTI_VALUE_APPLY` 换成计数器后，① `a,b,c` → `a,b,c`、② `a,b,c` → `a\nb\nc`（规范化后逐字相同）
   两次调用计数均为 **0**；③ `a,b,c` → `x,y` 计数仍 0 但框内文本变 `x,y` 且 SQL 出 `IN ('x','y')`
   （证明文本真变的那条路走文档监听器，不经 apply action）。

5. **不退化**：D332 真机 B1–B4 四组复跑全通过（foreach 三行、双引号、单引号、单值不改写）。

   **本轮状态**：非 GUI 口径等价覆盖全绿（`SqlPreviewPanelMultiValueInputTest` 13 例含 foreach 三行展开 /
   双引号 / 单引号 / 单值不改写）；真机 B1–B4 由主会话走查。

6. **门禁**：CHANGELOG 长度超限 0；bundle 中英 key 集合全等；`testFast` 全绿。

   **实测**：`check-changelog-entry-length.py --strict` ⇒ 检查 61 条 / 超限 **0** / 最长 120 字；
   `BundleParityGuardTest` 5 例全绿（删 1 键 + 加 3 键，中英同步）；`testFast` 见提交说明。

---

## 十、不做 / 另立

| 项 | 原因 |
|---|---|
| 改 `MultiValueInput` 解析语义（分隔符、剥壳、JSON 数组） | D332-D1..D6 已定，改它等于推翻上一单 |
| 换成多行控件（`JBTextArea` 直接嵌在参数行里） | 用户要的是「按钮形态 + 回显」，不是换控件；且行高会破坏 800px 布局预算 |
| 反向「复制为 IN 列表」 | D332-D6 已明确另立 |
| 面板层 ℹ 通道（截断可见性） | 本单只在对话框里给「N 项 / 仅取前 200」；面板层仍缺，留原单 §13.6 |

---

## 十一、风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| extension 图标 16px 命中区在真机上点不中 | R1 方案 A 不可行 | **T1 先验**；不通即退方案 B（图标按钮），两者共用同一套落位与测试改造 |
| `ExtendableTextField` 边框绘制与其它 `JBTextField` 不一致 | 面板视觉割裂 | T1 截图对照；必要时 `border` 显式对齐 |
| 早退改动动到既有防御分支 | 权威态与框内文本脱节 | 先确认该分支的真实用例（§5.4）；无覆盖则早退 + 新增用例锁行为 |
| 回显后用户「打开→确定」频率上升 | 若早退未做，会频繁重跑变更链 | §七 #6 已定做 + 第 4 条验收 |
| 不读剪贴板后 DBX 一键流程变两步 | 老手感变化（本单唯一的功能性取舍） | 顶部 hint 已写「也可直接 Ctrl+V 粘贴整列」（`JBTextArea` 无 `emptyText`，故并入 hint）；真机走查确认这条提示看得见 |
| `PROP_MULTI_VALUE_APPLY` 生产路径已无读者 | 留着一处「只在测试里被调用」的登记 | **已清（见 §十二）**：生产无读者即死代码，与上一单删 `installMultiValuePaste()` 同理；早退用例改挂文档事件计数 |

---

## 十二、真机走查读数（T1，2026-12-11 23:2x–23:5x）

沙盒 `MPSV-FR0053`（IntelliJ 2024.3.7.1，robot-server 8580），夹具＝demo 仓 `mpsv-walk-proj`（`probe.Fr5152Walk` / `mapper/WalkInMapper.xml`）。坐标与几何全部取自 robot 组件树，文本真值用 Ctrl+A/Ctrl+C 读回核对（不靠目测）。

### 12.1 形态读数（落点① wrapper 条件值框）

| 读数 | 改造前（D332） | 改造后（D333） |
|---|---|---|
| 值框组件 | `JBTextField` | **`ExtendableTextField`**（robot 按类名枚举：`ExtendableTextField` 1 个 / `JBTextField` 0 个） |
| 值框几何 | 与按钮共占一行 | **94×34**，中心 (569,355) |
| 独立按钮 | `JButton("…")` pref 26px + hgap 4px | **0 枚**（面板 12 枚 `JButton` 全是工具栏/底部按钮，无 `…` 文案） |
| 行宽 | — | **−30px**（26 + 4） |

### 12.2 交互读数

| # | 动作 | 读数 |
|---|---|---|
| 1 | 点图标（框右缘内 12px，x=604） | **对话框打开** ✓（16px 命中区真机可点，方案 A 成立，不需要退 B） |
| 2 | 值框真值 | `a4,b4`（Ctrl+A/Ctrl+C 读回） |
| 3 | 对话框文本域内容 | `a4,b4` —— **逐字相同**（回显成立） |
| 4 | 标题 | 非空 ⇒「编辑多个值」；空框 ⇒「粘贴多个值」（自适应成立） |
| 5 | 底部读数 | 「已识别 2 项」 |
| 6 | 空框 + 剪贴板预置 `SENTINEL-CLIP` | 文本域**空**、Enter 无效（OK 禁用）、哨兵未被读入 ✓ |
| 7 | 写回 | `a4,b4` → `WHERE username IN ('a4', 'b4')` ✓ |
| 8 | 落点③ XML `<foreach>` 值框 | `ExtendableTextField` ×1、94px、图标在位 ✓ |

落点②④⑤（普通参数行 / iBatis iterate / iBatis 占位符）本轮未逐个真机点开，由 `SqlPreviewPanelMultiValueInputTest` 的组件树枚举覆盖（5 处各 1 个 extension、只读 foreach 行 0 个）。

### 12.3 真机缺陷 UI-001（已修）

**现象**：文本域里按 Enter **是换行**（「一行一个值」的输入模型要求如此），于是 `DialogWrapper` 的默认按钮吃不到 Enter——用户敲回车毫无反应，只能去点「确定」。实测：空内容按 Enter 无反应（符合预期，OK 禁用）；有内容按 Enter 只是多一个空行。

**修法**：给文本域绑 `Ctrl+Enter` → `doOKAction()`（受 `isOKActionEnabled` 同一闸门），并在 hint 里明示「Ctrl+Enter 或点确定」。新增用例 `testCtrlEnterBindingConfirmsOnlyWithContent`（空内容不关闭 / 有内容关闭）。Enter 仍保持换行，不动输入模型。

**复验（23:5x，沙盒 `MPSV-FR0053` 重启后）**：值框 `a4,b4` → 点图标开对话框 → `Ctrl+Enter` ⇒ 对话框关闭、值框 `a4,b4`、SQL `WHERE username IN ('a4', 'b4')` ✓；悬停图标出 tooltip「编辑多个值：打开对话框，在当前值上续写或微调（一行一个值）」✓。

### 12.4 顺带清理：删死代码

`PROP_MULTI_VALUE_APPLY` / `MultiValueApplyAction` 与 5 处 `putClientProperty` 登记在 D333 早退上线后**生产路径零读者**（`grep getClientProperty(PROP_MULTI_VALUE_APPLY) src/main` = 0）。按上一单的规矩（「死代码会骗后来人」）整组删除；早退用例改用**文档事件计数**取证（早退 ⇒ 0 次；文本真变 ⇒ >0 次），判别力不减。

### 12.5 本单门禁读数（含清理后）

| 门禁 | 读数 |
|---|---|
| `compileKotlin compileTestKotlin` | BUILD SUCCESSFUL |
| 定向 6 类 | **62 例 / 0 失败 / 0 错误**（13 + 10 + 24 + 2 + 8 + 5） |
| `testFast` | **514 类 / 5790 例 / 0 失败 / 0 错误 / 8 跳过**（5m13s） |
| CHANGELOG 长度 | 61 条 / 超限 0 / 最长 120 字（`--strict` exit 0） |
