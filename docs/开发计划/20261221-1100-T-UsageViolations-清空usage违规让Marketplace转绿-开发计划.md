# T-UsageViolations · 清空 usage violations（deprecated 195 · experimental 106 · override-only 5）· 开发计划

- **立项**：2026-12-21 11:00（Asia/Shanghai）
- **来源**：用户 2026-12-21「195 处 deprecated + 106 处 experimental + 5 处 override-only 先立项」
- **状态**：🔵 已立项 · 待实施
- **前置**：T-MarketplaceProblems（合流 `5b73ce993`，重发 tag `ea9b1d6e8`）清掉 internal API usage 2 处，resultType 从 PROBLEMS 回到 WARNINGS（黄色 Warnings）。本计划目标是把 WARNINGS 清零到 **OK（绿色 Success）**。
- **数据源**：Marketplace 公开 verifier.json（IU-263.9005.84 / verifier 1.411，`plugins.jetbrains.com/files/33633/1239824/verification/IU-263.9005.84/1.411/verifier.json`）+ CI 三目标 verdict。

## 一、现状读数

| 目标 | deprecated（含 forRemoval） | experimental | override-only | internal | resultType |
|---|---:|---:|---:|---:|---|
| 243 | 58（11） | 108 | 5 | 0 | WARNINGS |
| 253 | 68（12） | 106 | 5 | 0 | WARNINGS |
| 263 | 180（15） | 106 | 5 | 0 | WARNINGS |

- Marketplace 判 **OK** 要求所有 usage 列表为空（deprecated / experimental / internal / overrideOnly / nonExtendable 全空 + 无 structure warning）。
- Marketplace 对 internal usage 判 PROBLEMS（T-MarketplaceProblems 实证），对 deprecated / experimental / override-only 判 WARNINGS。
- 版本差异以 **263** 口径为清零目标（243/253 是子集，清完 263 自然覆盖）。

## 二、分类清单（263 口径）

### 2.1 override-only（5 处，4 个 API）

| # | API | 位置 |
|---|---|---|
| 1 | `ActionGroup.getChildren(AnActionEvent)` | `NewDataSourceEntry.buildNativeDriverActions(Project)` |
| 2 | 同上 | `ChooseDataSourceTakeoverGroup.delegateChildren(AnActionEvent)` |
| 3 | `AnAction.update(AnActionEvent)` | `SqlStandalonePreviewPanel.refreshBottomActions()` |
| 4 | `AnAction.actionPerformed(AnActionEvent)` | `NewDataSourceEntry.openCreatePopup$1.step$1.onChosen$lambda$0` |
| 5 | 同上 | `SqlStandalonePreviewPanel.buildBottomActionRow$lambda$1$0$0` |

修法先例（2026-10-08 变更记录，override-only 清零那轮）：把「要调用的动作清单」抽成自己的单一来源（`List<AnAction>`），组构造直接用它，不再调 `getChildren`；`actionPerformed` / `update` 不再直接调 override-only 方法（改走自己的回调 / `ActionUtil` 等）。

### 2.2 scheduled for removal（15 处，已含在 deprecated 里）

- `net.sf.jsqlparser.expression.Parenthesis` ×4
- `AnActionEvent.createFromAnAction` ×2
- `SimpleListCellRenderer.create` ×2
- `OSProcessUtil.getProcessID` ×1
- `AnAction.useSmallerFontForTextInToolbar` ×1
- `PathManager.getPluginTempPath` ×1
- `java.lang.ThreadDeath` ×1
- `ShowFilePathAction.openFile` ×1
- `AnActionEvent.createFromDataContext` ×1
- `AnAction.displayTextInToolbar` ×1

### 2.3 deprecated（195 处；forRemoval 15 已列 2.2）

| 次数 | API |
|---:|---|
| 107 | `ReadAction.compute(ThrowableComputable)` |
| 24 | `Disposer.isDisposed(Disposable)` |
| 8 | `HideableTitledPanel`（类） |
| 8 | `FileSaverDescriptor.<init>(String, String, String[])` |
| 5 | `ExtensionPointName.getPoint(AreaInstance)` |
| 4 | `FileEditorManager.openFile(VirtualFile, boolean)` |
| 3 | `ExtensionPoint.registerExtension` |
| 3 | `Messages.showChooseDialog(...)` |
| 3 | `ActionToolbar.updateActionsImmediately()` |
| 2 | `DaemonCodeAnalyzer.restart(PsiFile)` |
| 2 | `ExtensionPoint.unregisterExtension` |
| 2 | `SimpleListCellRenderer.create`（forRemoval） |
| — | 其余长尾（约 30 个 API，各 1~2 次） |

按包分布：ui 76 / execute 34 / log 33 / actions 12 / mcp 12 / sql 5 / psi 5 / config 4 / util 3 / 其余 9。

### 2.4 experimental（106 处）

| 次数 | API |
|---:|---|
| 85 | `com.intellij.codeInsight.hints.*`（`InlayHintsProvider` 11 / `NoSettings` 7 / `ImmediateConfigurable` 6 / `InlayHintsSink` 4 / `InlayPresentationFactory` 4 / `InlayHintsCollector` 4 / `SettingsKey` 3 / `preparePreview` 2 / …） |
| 11 | `WriteIntentReadAction`（类引用 6 + `compute` 5） |
| 9 | `RestartDialogImpl` / `Companion` / `restartWithConfirmation` |
| 2 | `RestartableLexer` |
| 1 | `lightEdit` |

按包分布：ui 85 / update 8 / execute 8 / config 4 / util 1。

## 三、目标（验收口径）

1. `verifier.json` 的 `deprecatedApiUsages` / `experimentalApiUsages` / `overrideOnlyApiUsages` 三个数组全空（263 目标）。
2. Marketplace resultType 从 WARNINGS → **OK**（绿色 Success），243/253/263 三目标都是。
3. CI `verifyMarketplace` 的 verdict 文本不再含 `usages of … API` 句（只剩 `Compatible.`）。
4. 功能不回归：定向单测 + 现有守卫全绿。

## 四、方案（分阶段，先易后难）

| 阶段 | 范围 | 量 | 风险 | 说明 |
|---|---|---:|---|---|
| P0 | 可行性前置 | — | — | 核实 experimental 有没有公开替代（inlay hints / WriteIntentReadAction / RestartDialogImpl）；**没有替代则 OK 不可达**，先定结论再动代码 |
| P1 | override-only 5 | 5 | 低 | 抽单一来源清单；不调 override-only 方法 |
| P2 | forRemoval 15 | 15 | 中 | 逐个换公开替代（`Parenthesis` 括号表达式、`createFromAnAction` 新重载等） |
| P3 | deprecated 195 | 195 | 中 | 先做 3 个高频：`ReadAction.compute` 107、`Disposer.isDisposed` 24、`HideableTitledPanel` 8 + `FileSaverDescriptor` 8 |
| P4 | experimental 106 | 106 | 高 | 大头 inlay hints（85）· WriteIntentReadAction（11）· RestartDialogImpl（9）——experimental 无公开替代时只能改写法避开 / 自实现 / 保留（保留则 OK 不可达） |

## 五、风险与边界

- 到 OK 必须**全部**清零，没有豁免（`-ignored-problems` 只覆盖兼容性问题，不覆盖 usage 类别）。
- experimental 的 inlay hints 是插件核心能力（预览列 inlay）——若平台没有非 experimental 替代，OK 可能不可达，需 P0 先核实。
- 版本差异：deprecated 243=58 / 253=68 / 263=180 —— 以 263 为准清零即可覆盖全部。
- 每阶段独立提交 / 独立验证（`verifyGate -PverifyIdes=243` 单目标 + 最终三目标 CI）。

## 六、待办

- [ ] P0 前置：核实 experimental 是否有公开替代（inlay hints / WriteIntentReadAction / RestartDialogImpl）
- [ ] P1 override-only 5
- [ ] P2 forRemoval 15
- [ ] P3 deprecated 195
- [ ] P4 experimental 106
- [ ] 三目标 verifyGate + CI 复核 → Marketplace 回读 resultType=OK
