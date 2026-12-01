---
name: project-embedded-console-exec-restore-20261109
description: T-EmbeddedConsoleExecRestore（20261109 立项+实施，未提交）——用户定案走「Ctrl+Enter 接插件 executeSql + 说明面」，否决「恢复原生入口/加跳过确认链开关」；含三券落点、A3 为何不做、定向读数与真机验收判据
metadata:
  node_type: memory
  type: project
  originSessionId: sess_5db122bd-2663-485c-b919-011cee6ca8e4
---

# T-EmbeddedConsoleExecRestore（2026-11-09 立项并实施，未提交）

背景：T-SAF-04（D1=A）停用内嵌预览控制台的原生 ▶/Ctrl+Enter 后，用户要求「让这两个可以执行」。2026-11-09 用户定案：**走路线 B（Ctrl+Enter 接插件链）+ tooltip 写明，否决路线 D**（不恢复原生入口、不加「跳过确认链」开关）。计划文件 `docs/开发计划/20261109-0924-T-EmbeddedConsoleExecRestore-…-开发计划.md`，已登记 `docs/索引/开发计划.md`。

## 决定性事实（判断成本的前提）

- `executeSql()` 第一步读 `nativeEditorDoc?.text`（控制台当前文档，含用户手改），再回落 `editor.document.text` —— 所以**插件按钮与原生 ▶ 执行的是同一份文本**，唯一差别是原生入口不过门禁链（DML 确认 / `${}` 确认 / 未知参数 / 方言闸 / Schema）。「Ctrl+Enter 走插件链」是等价替换，不是降级。
- 原生 ▶ 的启用条件就是 `CommonDataKeys.EDITOR` + `SessionClientHolder.CLIENT_KEY`（`QueryActionBase.update` → `JdbcConsole.findConsole` 只有 FILE_EDITOR / CLIENT_KEY 两条路）——**不给这两个键就绝无办法让它亮**，所以「▶ 要能用」必然等于回滚 T-SAF-04。这是用户否决 D 的直接理由之一。

## 落点（三券）

- **B（主）**：`ui/SqlPreviewPanel.kt` 新增 `executeShortcutAction`（AnAction，体内 `previewDisposed` 早退 + 测试缝 `executeShortcutInvocations++` + `executeSql()`）；`ui/SqlPreviewPanelSqlView.kt` 新增 `executeShortcuts()`（`Ctrl+Enter` + `Meta+Enter`）；`init` 里 `registerCustomShortcutSet(…, this)`，**形态照抄既有 `reformatAction`**（组件级 custom shortcut 命中即消费，不双触发——仓内 T-M26.6 遮蔽 Reformat Code 是同一机制的既有实证）。键位**硬编码不读 keymap**（平台 DB 控制台执行动作 id 未取证）。
- **A1**：`ui/SqlPreviewDialog.kt` 把执行动作提成 `executeAction` 字段（声明须在 `init` 之前，否则 `createActions()` 拿到 null），在 `createJButtonForAction` 里按动作身份挂 tooltip；新 bundle 键 `panel.executeSql.tooltip`（zh/en）。
- **A2**：`panel.executeViewHint` 文案补「Ctrl+Enter 可再次执行」（键存在性断言在 `ExplainPanelWiringGuardTest`，只查键不查文案）。
- **A3（原生 ▶ tooltip）经论证不做**：平台 `ActionButton.update()` 每次按 action presentation 回写 tooltip，我们写的会被覆盖；按钮定位只能靠动作类名/本地化文案匹配（随版本与语言包漂移）。为一段可能被覆盖的代码引脆弱面不划算，改由 A1+A2 承接「写明」。

## 读数与状态

- 定向 `SqlPreviewPanelExecuteShortcutTest` 3/0/0/0；反向验证（注释掉 `registerCustomShortcutSet`）恰 1 红（`test面板init把执行快捷键注册到动作上`），恢复后回绿。
- 关联守卫：`ExplainPanelWiringGuardTest` 16/0/0/0；`BundlePlaceholderArityTest` 4/0/0/0、`BundleParityGuardTest` 5/0/0/0、`MpSqlVisualizerBundleLocaleTest` 3/0/0/0。
- 代码 + 计划 + 索引 + CHANGELOG（`[Unreleased]/Added` 一条）全部**未提交**，等用户确认。
- **真机验收（用户执行）**：控制台放一条 `UPDATE` 按 `Ctrl+Enter`，应弹插件「执行确认」框（原生链不会弹）→ 一条判据同时证明「键抢到了 / 走插件链 / 不是原生动作」；`SELECT` 不弹确认，看不出区别。若毫无反应＝P-1 不成立（平台 keymap 先吃键），备选方案是改挂控制台编辑器 `contentComponent` 的 InputMap。

## 用户问过的 UI 定位（解释时直接用）

「控制台文档」＝**预览弹窗右半边内嵌的 Database 控制台里的编辑区**（`SqlPreviewPanel.nativeEditorDoc`，控制台编辑器解析完成时赋值）。右半边刚打开时是插件自建的预览编辑器，点过「执行 SQL」/绑定数据源后才变成内嵌控制台（左上角那个灰掉的 ▶ 就在这块）。

**Why:** 「能不能让 ▶/Ctrl+Enter 恢复」这个问题会被反复问，四路线评估过一次就够；而 B 的落点、A3 为何不做、真机判据都不是代码能自明的。

**How to apply:** 再被问「▶ 能不能亮」→ 直接答「不能，除非回滚 T-SAF-04，因为启用条件就是那两个 data key」；被问「Ctrl+Enter 为什么这么实现」→ 答「同一份文本 + 同一门禁，只是换触发方式」。相关：[[project-security-audit-fixes-merge-20261109]]（T-SAF-04 原始决策与回归面）、[[feedback-shortcuts-follow-native-keymap]]（本轮是**例外**：对应平台动作 id 未取证且原生入口已刻意停用，故硬编码键位）。
