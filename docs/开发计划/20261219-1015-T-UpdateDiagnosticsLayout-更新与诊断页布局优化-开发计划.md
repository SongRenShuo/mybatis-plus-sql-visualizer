# T-UpdateDiagnosticsLayout · 「更新与诊断」页布局优化 · 开发计划

- **立项**：2026-12-19 10:09（Asia/Shanghai）
- **来源**：用户反馈「感觉现在这个页面布局有点乱 需要进行优化」+ 设置页截图（工具 → SQL Visualizer → 关于 → 更新与诊断，2026.12.19-beta.1 运行态）
- **状态**：🟢 已实施 · 已合 master `4718477cd`（方案 A「分组卡片」；用户 2026-12-19 10:14 拍板；push-test CI `50435869944` success）
- **涉及文件**：`config/PluginSettingsPanelSections.kt`（`sectionGroup("settings.section.updateDiagnostics")`，约 736–796 行）、`config/UpdateSection.kt`（`buildLayout()` 约 534–586 行及行容器 `localDirRow`/`sourceRow`/`feedbackContainer` 等）、i18n 两个 bundle

## 一、现状与问题（对照截图逐条）

当前这一页是一个扁平 GridBag 表单：左列标签（插件缓存 / 版本信息 / 内部构建号 / 插件设置），右列控件。问题集中在 5 处：

| # | 现象 | 根因（代码位置） |
|---|---|---|
| P1 | **一列里塞的东西太多、没有层级**：缓存、版本、来源、长提示、本地包目录、本地包状态、抢先体验勾选、报告问题/需求池、构建号、导入导出全堆在同一层 | 4 个 `addRow` 加 `UpdateSection.buildLayout()` 里的 10 行 `row(...)`，没有分组/小标题/分隔 |
| P2 | **长提示把页面撑散**：「当前运行的是内测版。插件页的更新按钮给出的是正式版；若开启了 IDE 自动更新，平台可能把内测版直接换成更高的正式版。想留在内测通道，请用本页的「检查更新」，或用 -Dmpvs.update.source=custom 锁定来源。」整段 3 行横在版本行下方，视觉上和「更新来源」行混在一起 | `silentUpgradeHint`（`JBTextArea(2, 42)`，`lineWrap=true`）直接 `row(...)` 铺满整行 |
| P3 | **一行里控件挤**：版本行 = 当前版本号 + [检查更新] + 状态文字（「暂无可用更新（本地目录）」）同一 FlowLayout；本地包行 = 标签 + 输入框 + [浏览…][打开][检测本地包] 三个按钮同一 FlowLayout，窗口窄一点就折行 | `row(JPanel(FlowLayout(LEFT,8,0)){…})`、`localDirRow` |
| P4 | **状态与操作没有视觉区分**：状态文字（暂无可用更新 / 已找到 14 个安装包，最新 2026.12.19-beta.1（已是最新））与按钮同为普通文本，紧跟在按钮后面；版本号也没有「当前 / 可更新」的徽章 | `statusLabel`、`localDirStatusLabel` 为普通 `JBLabel` |
| P5 | **「关于」页语义混杂**：页面标题是「关于」，内容却分「更新与诊断」+「插件设置导入导出」两块，缓存/构建号/更新混在一起，用户找不到重点（「我现在有没有更新？要不要点」） | 区块标题 `settings.section.updateDiagnostics` 下把「版本/更新」「本地包」「诊断（缓存、构建号）」「设置迁移（导入导出）」四件事混排 |

## 二、目标（验收口径）

1. **首屏 3 秒可答**：当前版本、是否有更新、怎么更新（检查更新 / 插件市场）一眼可见。
2. **分层**：① 版本与更新 ② 本地安装包（内网/离线） ③ 诊断与维护（缓存、构建号、导入导出）三块有清晰小标题或卡片边界。
3. **对齐**：标签列定宽右对齐或统一左对齐；同一行的控件基线对齐；按钮不随文字长度漂移。
4. **状态徽章化**：版本/状态用 pill（如「已是最新」「发现 2026.12.18」），长提示折叠为可展开的说明条（默认一行摘要，点开看全文）。
5. **不丢功能、不改语义**：所有现有控件与行为（含 `SettingsPanelSearchableGuardTest` 可搜项、`SettingsRealityGuardTest` 接线）保留；只动布局/文案呈现，不动更新逻辑。
6. **回归**：`UpdateSectionTest`、`SettingsPanelSearchableGuardTest`、`SettingsRealityGuardTest`、`BundleParityGuardTest` 全绿。

## 三、候选方案（HTML 预览见 `build/preview-update-diagnostics/index.html`）

> 预览文件：`00-current.html`（现状复刻，对照用）、`01-cards.html`（方案 A）、`02-sections.html`（方案 B）、`03-minimal.html`（方案 C）。

### 方案 A · 分组卡片（推荐）
- 三张卡片：「版本与更新」「本地安装包」「诊断与维护」，卡片有小标题 + 细分隔。
- 卡片 1：当前版本（mono 字体）+ 状态 pill + [检查更新] 靠右；下一行「更新来源：JetBrains Marketplace」；内测提示收成一条黄色信息条（默认单行摘要，可展开）。
- 卡片 2：路径输入框撑满 + [浏览…][打开] 作为次级按钮 + [检测本地包] 主按钮；状态行单独一行、徽章化。
- 卡片 3：插件缓存 / 内部构建号 / 插件设置（导入/导出）三行，左标签列定宽。
- 底部：抢先体验勾选 + 「报告问题… / 需求池」作为弱化链接行。
- 优点：层级最清楚，一眼三块；缺点：比现在占更多纵向高度（可接受，设置页本身可滚）。

### 方案 B · 分节 + 两栏表单（最贴近现有代码结构）
- 不用卡片，用「小标题 + 细横线」分三段（更新 / 本地安装包 / 诊断与维护）。
- 每行固定两栏：左标签 150px，右控件区左对齐；按钮组靠右对齐。
- 版本行：`当前版本 2026.12.19-beta.1` + pill「最新」+ [检查更新]；状态行折到下一行。
- 长提示改为可展开的折叠条（默认折叠）。
- 优点：改动最小（沿用 `addRow` 结构，只调 GridBag 列宽/对齐 + 新增分节标题）；缺点：视觉层级弱于 A。

### 方案 C · 精简首屏 + 折叠高级
- 首屏只留：当前版本 + 状态 pill + [检查更新]、更新来源、抢先体验勾选、报告问题/需求池。
- 「本地安装包（内网/离线）」默认折叠（标题行显示摘要：未设置 / 已找到 14 个，最新 2026.12.19-beta.1）。
- 「诊断与维护」默认折叠（缓存、构建号、导入导出）。
- 优点：最干净，普通用户不用看诊断项；缺点：高级项藏起来，内网用户要多点一次，且折叠面板在 Swing 里要自己做（改动量最大）。

## 四、影响面与实现要点（选定方案后再实施）

- `PluginSettingsPanelSections.kt`：`sectionGroup("settings.section.updateDiagnostics")` 的 4 个 `addRow` 重排为分节/卡片结构（若选 A，需要新增卡片容器 helper，注意与其它 section 的 `addRow` 对齐规则不冲突）。
- `UpdateSection.kt`：`buildLayout()` 的 `row(...)` 顺序调整；`localDirRow` 拆为「输入行」+「状态行」；`silentUpgradeHint` 改折叠条（展开按钮 + 可换行文本）。
- i18n：可能新增 `settings.update.section.*` 小标题 key（中英两份，`BundleParityGuardTest` 要求键集合全等）。
- 守卫：`SettingsPanelSearchableGuardTest`（可搜项必须仍是标准控件/标签）、`SettingsRealityGuardTest`（字段有消费方）、`UpdateSectionTest`（状态机文案与按钮可见性）。
- 不动：`UpdateSection` 状态机、`IdePluginMarketplaceRoute`、`PluginUpdateRunner`、`StartupUpdateCheck`。

## 五、风险与边界

- R1：Swing 手写面板没有 CSS，卡片/折叠条需要自绘（圆角边框 + 背景色），要跟 IntelliJ 主题（Darcula/New UI）协调，不能写死颜色 → 用 `JBColor`/`UIUtil` 取色。
- R2：折叠面板会隐藏控件，`SettingsPanelSearchableGuardTest` 可能认为「搜不到」——折叠态控件仍在组件树里（只是不可见），需核对守卫口径。
- R3：卡片化后纵向变长，需保证设置页滚动正常、不与其它 section 的 `addRow` 混排错位。
- R4：文案不新增技术术语；`-Dmpvs.update.source=custom` 那段保留原文（它是披露不是装饰）。

## 六、待用户拍板

1. 选 A / B / C 哪个方案（或组合，例如 A 的卡片 + C 的折叠）。
2. 内测提示条默认折叠还是展开。
3. 「报告问题… / 需求池」放底部弱化行还是留在卡片 1 内。

> **2026-12-19 10:14 用户拍板**：选 **方案 A「分组卡片」**，按 `build/preview-update-diagnostics/01-cards.html` 做；
> 内测提示条**默认折叠**（一行摘要 + 「展开全文」）；「报告问题… / 需求池」放**底部弱化行**。

---

## 七、实施记录（2026-12-19）

- **分支**：`lane/update-diagnostics-layout`（从 `master` 切，独立 worktree `.worktrees/lane-update-diagnostics-layout`；未 push、未合 master）
- **提交**：`feat(settings): 「更新与诊断」按方案 A 重排为分组卡片（T-UpdateDiagnosticsLayout）` → 哈希见下方「提交哈希」
- **提交哈希**：`de66097b4`（实现 + 守卫 + 文档一次提交；本行由紧随其后的 `docs(开发计划)` 回填）

### 7.1 方案 A 清单逐条对照

| 方案 A 要求 | 实现位置 |
|---|---|
| 保留 `TitledSeparator("更新与诊断")`，不增删分隔标题；卡片标题用普通 JBLabel | `PluginSettingsPanelSections.kt:834`（仍是唯一一个 TitledSeparator）；卡片标题在 `UpdateSection.kt:1718 updateCard()` 用 `JBLabel` + `Font.BOLD` |
| 卡片 1「版本与更新」标题 + 副标题 | `UpdateSection.kt:637 buildVersionCard()` → `updateCard("settings.update.card.version", …sub)` |
| 版本行：`versionLabel` + `statusLabel` + 右侧 `checkButton`/`checkPreviewButton`/`installButton`（可见性逻辑不变） | `UpdateSection.kt:690 buildVersionRow()`：BorderLayout（CENTER=版本号+状态，EAST=三个按钮）；`renderState()` 里 `installButton.isVisible` 等一行未动 |
| 来源行 `sourceRow`（sourceLabel + fixSourceButton + switchToMarketplaceButton） | 卡片 1 内 `UpdateSection.kt:637` 的 `fullRow(sourceRow)` |
| 内测提示 `silentUpgradeHint` 收成提示条（浅黄底 + 边框，默认一行摘要 + 「展开全文」，点开显示全文） | `UpdateSection.kt:342 hintSummaryLabel` / `:345 hintToggleLink` / `:363 hintBanner`；折叠切换 `:1094 toggleHintExpanded()`；可见性与折叠复位 `:1080 renderSilentUpgradeHint()`（`silentUpgradeHint.isVisible` 仍只表示「是否内测版」，`UpdateSectionTest` 逐字断言未动） |
| `progressBar`/`copiesContainer`/`notesContainer`/`doneContainer`/`fallbackLinksContainer` 留在卡片 1 | `UpdateSection.kt:637` 的 5 个 `fullRow(...)` |
| 卡片 2「本地安装包」：输入行 `localDirField`（撑满）+ `browseLocalDirButton` + `openLocalDirButton` + `localCheckButton`；`localDirLabel` 仍在组件树 | `UpdateSection.kt:260 localDirRow` 改为 BorderLayout（NORTH=标签 / CENTER=输入框撑满 / EAST=三按钮）；`UpdateSection.kt:712 buildLocalPackageCard()` |
| 状态行 `localDirStatusLabel` 独立一行 | `UpdateSection.kt:712` 的 `fullRow(localDirStatusLabel)` |
| 卡片 3「诊断与维护」三行两列（缓存 / 构建号 / 插件设置），从 `addRow` 搬进卡片，action 与字段引用不变 | `PluginSettingsPanelSections.kt:741 buildDiagnosticsCard()`（`twoColumnRow` + 定宽标签列 `JBUI.scale(150)`），经 `:839` 填进 `UpdateSection.diagnosticsSlot`（`UpdateSection.kt:555`，声明在 `init` 之前） |
| 底部一行：左 `autoCheckCheck`，右 `feedbackContainer` | `UpdateSection.kt:735 buildFooterRow()`（`feedbackContainer` 无需放宽可见性——底部行由 `UpdateSection` 自建） |
| 状态徽章化（轻量，文本一字不改） | `UpdateSection.kt:1687 StatusTone` / `:1696 applyStatusTone()`；`statusLabel` 在 `renderState()` 末尾（`:1291`）、`localDirStatusLabel` 在 `renderLocalDirStatus()` 末尾（`:853`），空态/Reset 各复位一次（`:1459`、`:1505`） |
| 主题安全：边框用 `JBUI.Borders.compound` + `JBColor.border()`，提示条底色用 `JBColor.namedColor` | `UpdateSection.kt:1672 CARD_BORDER`、`:1678 HINT_BANNER_BACKGROUND`、`:1682` 状态三色 |
| 新增 i18n key，中英键集合一致 | `MpSqlVisualizerBundle.properties:890`（+ 945 三条 hint）、`MpSqlVisualizerBundle_zh.properties:851`（+ 906）；两边各 9 条，`BundleParityGuardTest` 绿 |
| 守卫同步：卡片标题进 `GROUP_TITLE_KEYS`，副标题/摘要/展开链接进 `DISCLOSURE_KEYS`（各带理由注释） | `SettingsPanelSearchableGuardTest.kt:186`（标题 3 条）、`:198`（副标题 3 条）、`:202`（摘要 + 展开/收起 3 条） |
| `testVersionInfoLabelTopAlignedWithSection` 按新结构重写（不删测试） | `PluginSettingsPanelBindingTest.kt:297 testVersionCardHeaderAboveVersionRowAndRowLabelTopAligned()`：①卡片 1 标题在版本行之上；②「版本信息」行标签仍在树里（搜索索引有条目要有真实控件）；③行标签与版本号顶部对齐；④卡片容器带边框 |

### 7.2 两处按实情微调（不改语义，留痕）

1. **版本行左列标签沿用 `settings.update.versionInfo`（「版本信息」），没有再加一个「当前版本」小标签**。
   原因：`versionLabel.text` 本来就是「当前版本: 2026.12.19-beta.1」（`UpdateSectionTest.testInitialState` 等
   逐字断言），再叠一个「当前版本」小标签会出现同义重复；同时搜索索引里
   `settings.update.versionInfo` 那条必须有真实控件可定位，否则成为「搜得到跳不到」的幽灵项。
2. **卡片 3 的内容由 `PluginSettingsPanelSections` 构建后填进 `UpdateSection.diagnosticsSlot`**。
   缓存读数、导入导出动作、面板级状态行都在 `PluginSettingsPanel` 手里，槽位方案避免了把这些控件
   搬进 `UpdateSection`（那会牵动 `SettingsRealityGuardTest` 的字段消费面）。

### 7.3 测试读数

```
./gradlew :test --tests "cn.song.mybatisplus.visualizer.config.*" --tests "cn.song.mybatisplus.visualizer.i18n.*"
BUILD SUCCESSFUL in 2m 49s
tests=301 skipped=0 failures=0 errors=0 files=33
（config 291 + i18n 10；含 BundleParityGuardTest / SettingsPanelSearchableGuardTest /
  PluginSettingsPanelBuildInfoTest 12 分隔标题 / UpdateSectionTest 全部用例）
```

**反向验证（防空绿）**：临时把 `settings.update.hint.summary` 从 `DISCLOSURE_KEYS` 摘掉后重跑
`SettingsPanelSearchableGuardTest` → `test面板输入型文本均能在搜索索引命中或列白名单` **FAILED**
（`14 tests completed, 1 failed`）；恢复后回到全绿。守卫确实看得见新增的摘要 label。

### 7.4 未动清单（按约束）

`IdePluginMarketplaceRoute`、`PluginUpdateRunner`、`StartupUpdateCheck`、`UpdateSection` 状态机与所有
更新/安装逻辑、`settings.section.updateDiagnostics` 这个 TitledSeparator 的 key——全部未改。
状态行/版本行/本地目录状态行的**文案一个字都没改**（只加前景色 + 细边框）。

## 八、合流 / 推送 / CI（2026-12-19 11:07–11:23）

- **主控独立复核**：逐文件看 8 文件 diff（卡片容器 `updateCard`、卡片 1/2/底部行由 `UpdateSection` 自建、卡片 3 由 `PluginSettingsPanelSections.buildDiagnosticsCard` 填进 `diagnosticsSlot`）；主控在车道里独立复跑 `./gradlew :test --tests "…config.*" --tests "…i18n.*" --tests "…GuardSelfTestCoverageMetaGuardTest"` → BUILD SUCCESSFUL 2m28s，**34 XML / 309 tests / 0 failed / 0 errors / 0 skipped**。
- **合流**：`--no-ff` 合入 master `4718477cd`（车道提交 `de66097b4` 实现+守卫、`0f3d6d17b` 回填；立项提交 `59475199d` 原在 master）。
- **清理**：worktree `.worktrees/lane-update-diagnostics-layout`、分支 `lane/update-diagnostics-layout` 已删除。
- **推送**：Gitee `3fba92803..4718477cd` 一次成功；GitHub 首次 `Connection was reset`，重试一次成功，双端 HEAD 一致 `4718477cd`。
- **CI**：push-test run `50435869944`（head `4718477cd`）**success**，8 job 全绿（nightly-nudge + fast(1)(2) + test(1)–(5)）。
- **未做**：真机 / 沙盒截图复验（用户未要求；Swing 布局由单测 `PluginSettingsPanelBindingTest` 的卡片标题位置/顶部对齐断言与可搜索守卫覆盖）。
