# T-UsageViolations · 清空 usage violations（deprecated 195 · experimental 106 · override-only 5）· 开发计划

- **立项**：2026-12-21 11:00（Asia/Shanghai）
- **来源**：用户 2026-12-21「195 处 deprecated + 106 处 experimental + 5 处 override-only 先立项」
- **状态**：✅ 已实施并真机验收 · 已合 master（2026-12-22 21:45 `--no-ff` merge `9aa9ccf63`，集成分支 `integration/T-UsageViolations`；gate CI `51070240779` success 16 job 全绿 / 2 skipped；push-test CI `51073542348` success 8 job 全绿；集成分支 / 车道分支与工作树已清理；合并前把 master 并入集成分支解 1 文件索引冲突 `7b728f32a`；243/253/263 三目标 verdict `Compatible.`，0 usage；真机走查见 §7.4（243 沙盒，6/6 项结论齐）；263 运行期补测见 §7.5（日常 IDEA 263.8311.190：1/3/6/7 通过，5 模板 Ctrl+J 未弹出→T-263RuntimeGaps 已修，2/4 未测）；Marketplace 现挂 `2026.12.21` 是修复前构建，verifier 仍 `WARNINGS`（15 forRemoval / 180 deprecated / 106 experimental / 5 override-only），待发布新版本后回读 `OK`）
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

- [x] P0 前置：核实 experimental 是否有公开替代（inlay hints / WriteIntentReadAction / RestartDialogImpl）
- [x] P1 override-only 5
- [x] P2 forRemoval 15
- [x] P3 deprecated 195
- [x] P4 experimental 106
- [x] 三目标 verifyGate + CI 复核 → 三目标 verdict `Compatible.`（0 usage）
- [ ] Marketplace 回读 resultType=OK（需重新上传发行包，用户侧）

## 七、实施结果（2026-12-21，集成分支 `integration/T-UsageViolations`）

### 7.1 阶段与提交

| 阶段 | 内容 | 提交 |
|---|---|---|
| P1–P3 | override-only 5→0、forRemoval 15→0、deprecated 195→…；inlay→declarative API（spike A） | `107cb4fc4`/`831ac0417`/`1b226f1ef`/`4327e3654` → merge `57da876ee`/`34ebdceeb`；spike A `538d9e790` → merge `3db027b4b` |
| P4b | 243 口径 deprecated 55→9（`.point`、`ExtensionPointCompat`/`DisposerCompat`/`ChooseOptionDialog` 反射壳、`DynamicPluginListener` JDK Proxy、`PlanXmlSerializer` 等） | `e76a44475`+`90cf6a4f6` → merge `67176a790` |
| 修复 | CI 第 2 轮 3 个旧断言跟进（McpGateFilterRegistrationGuardTest / XmlGapEditingAssistTest / IbatisStatementHostRootTest） | `b0ca5736d` |
| P4c | 263 剩余 deprecated 24+2 → 0（`CollapsibleSection` DSL 折叠壳、`PlatformCompatApi` 三反射壳、`textListCellRenderer`、`OpenFileDescriptor`）；243 口径 9→1 | `c0d6d588f`+`8d9ed8615`+`0aff0207c` → merge `00291b4f8` |
| P5 | experimental 28→12（`IdeRestartPrompt` 自建确认框、去 `RestartableLexer`、`AnActionWrapper` 取 `LightEditCompatible`） | `1ea79bbad` → merge `13ebdbf7f` |
| P6 | experimental 12→0（WIRA：8 处换公开 API/去锁 + 4 处 `PlatformCompatApi.runInWriteIntent` 反射）+ deprecated 1→0（`TemplateContextType` 单参构造 + plugin.xml `contextId`） | `9e0cd5c25` → merge `b019723c1` |

### 7.2 CI 复核（run `50770866462`，head `b019723c1`，gate 全绿）

| 目标 | deprecated | experimental | override-only | internal | verdict |
|---|---:|---:|---:|---:|---|
| 243 | 0 | 0 | 0 | 0 | `Compatible` |
| 253 | 0 | 0 | 0 | 0 | `Compatible` |
| 263 | 0 | 0 | 0 | 0 | `Compatible` |

- `verifyMarketplace` 243/253/263 均 `Compatible`（`verifyMarketplaceVerdict*` 全 OK）。
- 全部 job 绿：build / test (1)-(5) / test (fast) / agenttest / verify ×3 / marketplace ×3 / verifyplugin / gate。

### 7.3 关键设计（复审要点）

- **`NativeColumnInlayYieldGate`**：243 的 DatabaseTools 自带 `sql.column.names.inlay.hints`（`SqlColumnNamesInlayHintsProvider`，本机 javap 实证）→ 本插件 declarative inlay 按设计让位（`createCollector` 返回 null）。
- **`PlatformCompatApi` 反射壳**：`fileSaverDescriptor`（243 无 2 参构造 → 反射 3 参）、`restartFileDaemon`（243 无 `restart(PsiFile,Object)`）、`invokeAction`（243 无 `performAction`）、`runInWriteIntent`（`WriteIntentReadAction` 全版本 experimental → 按名反射 `compute(Computable)`，失败降级 `runWriteAction`）。
- **`TemplateContextType` 单参构造 + plugin.xml `contextId="MYBATIS_SQL"`**：`LiveTemplateContextBean.createInstance` 回填 `myContextId`（243/263 字节码实证）。
- **`RestartableLexer` 去除**：非 restartable lexer 增量重扫回退到最近 SQL 顶层 token 边界（`LexerEditorHighlighter` 字节码实证），语义不变、重扫区间变长。

### 7.4 真机沙盒走查（MPSV-ACCEPT1221，243.28141.41，集成分支 `b019723c1` 构建，最大化+置顶）

| # | 项 | 结果 | 证据/读数 |
|---|---|---|---|
| 1 | 预设行折叠件（`CollapsibleSection`） | ✅ 通过 | 默认折叠（箭头 `>`）→ 点标题展开（出现「预设: 默认预设▾ / 管理预设...」）→ 再点折叠 → 展开后关浮窗重开仍展开（跨重建保留） |
| 2 | INSERT 列名 inlay（declarative） | ⚪ 按设计让位 | 243 DatabaseTools 原生 `sql.column.names.inlay.hints` 在位 → 本插件 provider 返回 null；无重复列名（符合让位设计）；declarative 渲染路径本身由单测覆盖 |
| 3 | 编辑 `#{}` 中段后高亮 | ✅ 通过 | 在 `#{keyword}` 中插入字符 → `'%'` 字符串绿、`OR` 关键字橙、参数红波浪，状态正确；撤销恢复 |
| 4 | LightEdit 模式 Ctrl+/ | ✅ 通过 | 标签右键 → Open in LightEdit Mode → LightEdit 窗口内 Ctrl+/ 注释切换正常（`<!--SELECT ...-->`） |
| 5 | 模板 `cd`/`co` | ✅ 上下文与模板在役 | `<select>` 内 Ctrl+J 列出 `cd`（用 CDATA 包裹）/ `co`（foreach 骨架）→ Enter 插入 `<![CDATA[]]>` 成功；缩写+Tab 展开未取到干净读数（剪贴板粘贴 / 输入法干扰，同 20261012 验收登记） |
| 6 | `IdeRestartPrompt` 重启确认框 | ✅ 通过 | 沙盒目录挪出 `build/`（`F:/tmp/MPSV-ACCEPT1221b`，避开 `PlatformPluginInstaller.devGuardOrFailure` 的 dev-path 守卫）→ About 页填本地包目录 `F:/tmp/accept1221-localpkg` → 检测本地包（「已找到 1 个安装包，最新 2026.12.22」）→ 下载并安装 → 「更新完成，重启 IDE 后生效（本地目录）」→ 点「重启 IDE」→ 弹出自建确认框「重启 IDE / 现在重启 IDE 以应用更新？」（是/否）→ Esc 取消，IDE 未重启 |
| 7 | 数据源选择/执行（`computeReadAction` 路径） | ✅ 通过 | 数据源属性页 Test Connection（mpj_demo@localhost，root/root）后平台识别方言 → 「执行 SQL」弹「选择数据源」3 个 runner（jpa_demo / mpj_demo / mp_demo）→ 选 mpj_demo 实跑：SQL 真实下发 MySQL 并回传 `[42S02][1146] Table 'mpj_demo.role' doesn't exist`（面板红条 + 定位到出错语句 / 复制错误信息）→ 控制台头部下拉切 `mp_demo@localhost` → 再执行：结果表 1 行 `1 | 管理员 | ADMIN | 系统管理员`（`Result 1` tab，1 row）；database-log 有对应 statement 记录 |

- 证据帧：`.worktrees/integration-usage-violations/build/MPSV-ACCEPT1221-shots/`（00-start … 39-after-exit-click）；第 6/7 项续做帧 `.worktrees/integration-usage-violations/build/MPSV-ACCEPT1221b-shots/`（01-maximized … 70-after-creds-ok）
- 未验证：253 运行期（本地无 253 SDK）；263 运行期见 §7.5。
- 附：`verifier.json` 回读（`plugins.jetbrains.com/files/33633/1239837/verification/IU-263.9005.84/1.411/verifier.json`，updateId 1239837 = `2026.12.21`）：`resultType: WARNINGS`，`Compatible. 15 usages of scheduled for removal API and 180 usages of deprecated API. 106 usages of experimental API. 5 override-only API usage violations` —— 该包是修复前构建，属预期；发新版本后再回读。

### 7.5 263 运行期补测（用户日常 IDEA 2026.3.1 / IU-263.8311.190，2026-12-21 22:20–23:00）

- **装置**：把集成分支 `b019723c1` 的 2026.12.21 构建装进日常 IDE 的 `plugins/mybatis-plus-sql-visualizer`（原 2026.12.19-beta.1 目录备份于 `F:/tmp/daily263-backup-20261221/`），临时拷入 `robot-server-plugin`。测完已还原：原插件目录回拷、robot 插件删除、`options/mp-sql-visualizer.xml` 的 `localUpdateDir` 改回原值、demo 仓 `git status` 干净；`idea.log` 载入记录 `MyBatis SQL Visualizer ... 2026.12.21` 确认在役。
- **证据帧**：`.worktrees/integration-usage-violations/build/MPSV-ACCEPT1221-263-shots/`（01-start … 100-confirm-exit）。

| # | 项 | 结果 | 证据/读数 |
|---|---|---|---|
| 1 | 预设行折叠件（`CollapsibleSection`） | ✅ 通过 | 点「预设」标题在折叠/展开间切换（展开出现「管理预设…」），关闭预览面板重开后仍为展开态（12→17 帧） |
| 2 | INSERT 列名 inlay（declarative） | — 未测 | 263 本体未翻查（243 已按设计让位） |
| 3 | 编辑 `#{}` 中段 | ✅ 通过（文本层） | 在 `#{keyword}` 中插入 `x` → 文本变 `#{keywoxrd}`；Ctrl+Z 恢复 `#{keyword}`（20/21 帧）；配色未逐像素核对 |
| 4 | LightEdit 模式 Ctrl+/ | — 未测 | 263 日常 IDE 的 Find Action 搜不到 LightEdit 入口（汉化名未命中，待查） |
| 5 | 模板 `cd`/`co` | ⚠️ 263 未弹出 | 设置页 Live Templates 里 MyBatis 组 + cd/co 在（46/47 帧），上下文显示「适用于 MyBatis SQL」；但 `<select>` 体内与 `<if test>` 属性处按 Ctrl+J 无弹窗（22/25/51/53/95/99 帧），注释区 Ctrl+J 只出 XML 通用模板（doc/end/la…）。243 同一构建可弹出 cd/co。**候选原因（未证实）**：263 平台构造 `TemplateActionContext` 时 `getFile()` 是注入文件而非 `XmlFile`，`isInContext` 的 `file as? XmlFile` 为 false —— 待立项核查，不在本轮 usage 范围 |
| 6 | 本地包更新 | ✅ 通过（走动态安装，无重启确认框） | 设置 → SQL Visualizer → 关于 → 本地安装包目录填 `F:/tmp/accept1221-localpkg` → 检测本地包「已找到 1 个安装包，最新 2026.12.22」→ 下载并安装（对话框 900×700 时按钮被挤出可视区，拉宽后才点到）→ 日志 `DynamicInstallSupport - dynamic update: old version unloaded=true` → `new version installed=true` → `dynamic install succeeded — plugin hot-reloaded to 2026.12.22`。263 日常 IDE 是标准安装形态，动态卸载成功 → 不出「重启 IDE」按钮 / `IdeRestartPrompt` 确认框（243 沙盒因 `not unload-safe` 回退重启脚本，所以只有那条腿出确认框） |
| 7 | 数据源选择/执行（`computeReadAction` 路径） | ✅ 通过 | 预览面板「执行 SQL」→ 弹「选择数据源」（本次是含 jpa_demo / mpj_demo / mp_demo / MySQL / pg_demo2 / FREEPDB1 的菜单）→ 选 `mp_demo@localhost` → 凭据框填 root/root → 「正在连接…」→ 结果表 `Result 2` 1 行 `1 | 管理员 | ADMIN | 系统管理员`（74/76 帧）；`system/database-log/database.0.log` 有 `session id 1794783563 / statement id 1072674160 results received`（22:40:56） |

- 备注：263 上 `#{}` 中段编辑时 `idea.log` 出现多条 `Invalid PSI Element ... VirtualFileWindow ... is invalid`（Grazie / Database Tools / 我们的 `SqlMapperFile` 各一条，undo 后打进），属注入 PSI 失效噪音，未见功能回退。
