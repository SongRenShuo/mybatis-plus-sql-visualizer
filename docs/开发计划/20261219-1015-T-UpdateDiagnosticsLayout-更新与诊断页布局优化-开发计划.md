# T-UpdateDiagnosticsLayout · 「更新与诊断」页布局优化 · 开发计划

- **立项**：2026-12-19 10:09（Asia/Shanghai）
- **来源**：用户反馈「感觉现在这个页面布局有点乱 需要进行优化」+ 设置页截图（工具 → SQL Visualizer → 关于 → 更新与诊断，2026.12.19-beta.1 运行态）
- **状态**：🔵 已立项 · 方案预览中（HTML 方案 A/B/C 待用户拍板，未动代码）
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
