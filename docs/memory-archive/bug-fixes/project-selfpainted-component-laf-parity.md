---
name: project-selfpainted-component-laf-parity
description: 自绘 Swing 组件对齐平台绘制口径的取证方法与两条实测教训（静态字段值≠实际使用值；焦点态不可作普通态基准）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_13bd728a-c47f-4204-a267-f528b9f57f9d
---

UI-043 / UI-045 两轮真机报障的沉淀：**自绘组件（按钮底色、输入框描边）必须复刻平台实际绘制路径，不能凭静态常量猜。**

## 教训一：静态字段的默认值 ≠ 被实际使用的值

UI-045 第一笔（`ea0b31b5`）我看到 `DarculaUIUtil.COMPONENT_ARC = Component.arc`（默认 5），
就断定圆角半径是 5，改成 `drawRoundRect(…, arc*2, arc*2)`。用户补 243 截图后仍不一致。

跟到 `DarculaUIUtil.doPaint` 才发现：圆角半径是**硬编码 `JBUIScale.scale(7.0f)`**，
`COMPONENT_ARC` 那个常量根本没用在输入框轮廓上；且轮廓是 `Path2D.quadTo` 四角二次贝塞尔，
不是 `RoundRectangle2D` 的椭圆弧——同半径下贝塞尔过渡更平缓，肉眼可辨。

**取证顺序**：静态初始化块（拿候选值）→ 实际绘制方法体（确认哪个值被用）→ 反编译出常量折叠结果。
只做第一步就会误判。

## 教训二：焦点态不能当普通态基准

用户首轮对比图里上方 ComboBox 带蓝色描边（刚被选中，处于焦点态），
而下方自绘框是普通态。焦点态走 `Component.focusedBorderColor` / `Outline.focusedColor`，
与普通态的 `Component.borderColor` 是两个不同的键，拿来当基准必然得出「不一致」的错误结论。

**判断方法**：看截图里 ComboBox 是否有蓝色/高亮描边；有就是焦点态，需先点空白处失焦再截。

## 平台输入框的实际绘制口径（243 / IU-2024.3.7.1 字节码实证）

| 量 | 值 | 出处 |
|---|---|---|
| 描边宽度 | `BW` = `Component.focusWidth`，默认 **2px** | `DarculaUIUtil.BW`（`JBValue.UIInteger`） |
| 圆角半径 | **`JBUIScale.scale(7.0f)`**（硬编码） | `DarculaUIUtil.doPaint` 方法体 |
| 轮廓画法 | `Path2D.quadTo` 四角各一（控制点=角点） | 同上 |
| 描边色 | `Component.borderColor` | `DarculaUIUtil.BORDER_COLOR` |

按钮主行动样式另有一套（见 [[project-toolbar-icon-semantics]] 与 UI-043）：
打 `JButton.styleDefault`（= `DarculaButtonUI.DEFAULT_STYLE_KEY`）交给 `DarculaButtonPainter`，
**不要** `isOpaque=true` + `background` 手工涂（会溢出 4px 内缩圆角，见 `DarculaButtonPainter.getOffset()==4`）。

## 终态验收方法（可复用）

像素级核对而不是肉眼判断：取同一张截图里「平台控件边框」与「自绘控件边框」的**纵向像素扫描**，
比较**最深像素值**与**过渡行数**。UI-045 终态两者均为 `201,204,214` / 5 行，逐位一致才算过。

## 代码落点

- `SqlToJavaPanel.paintPickerFieldSurface`（两处选择框共用；UI-045 合并了原先逐行重复的两份实现）
- `SqlPreviewPanelExecution.applyPrimaryButtonStyle` / `primaryButton`（UI-043）
- 形态守卫 `ManualButtonPaintGuardTest`（扫 `isOpaque=true` / 自选色 `background`，两面扫描：
  `JButton(...).apply{}` 与「接收者声明为按钮的函数体」——后者才是 UI-043 真缺陷所在）

相关：[[project-toolbar-icon-semantics]]、[[pitfall-screenshot-gutter-icon-attribution]]
