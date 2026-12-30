# 20261230-1050-T-EditorSqlMenuFold-编辑器右键SQL菜单折叠与格式化光标命中-开发计划

- **立项**：2026-12-30 10:46（Asia/Shanghai）用户口述新需求（两条）：①昨天上线的「格式化注解/XML 中的 SQL」（FR-0068）目前**只有选中代码片段**才有这个右键条目，希望**光标落在代码段中（无选区）**也能用；②编辑器右键里的插件入口**太散**（5 个顶层条目），参考 String Manipulation 插件的模式**折叠**成组。
- **基线**：`master` @ `115fd595c`（工作树另有用户本人对 `update/update.json` 的未提交改动，**本任务不碰**）。
- **状态**：🟡 已拍板 · 实施中（2026-12-30 10:58 用户拍板：菜单形态 **方案 A**；顶层组名 **`SQL Visualizer`** + 用**插件 logo** 作图；O1「打开 SQL 预览工作台」**不放**；另加第三条需求 **R3**——右键菜单里的插件选项没跟着插件设置语言走，一起修）。
- **计划车道**：`lane/editor-sql-menu-fold`（`.worktrees/lane-editor-sql-menu-fold`），不动 master 工作树。

## 0. 用户原话（2026-12-30 10:46）

> 昨天的新功能【编辑器右键新增格式化注解与XML中的SQL动作, 支持Select等注解字面量与mapper XML语句体就地格式化, 动态标签骨架与占位符原文逐字节保留, 单步Ctrl+Z整体回退】目前我发现只有选中代码片段才有这个选项 但是我想可以光标在代码段中也可以，并且我们的右键功能太散了 需要参考这个String Manipulation的模式 折叠一下 现在分析需求 立项

附图 3 张（用户提供）：

- 图 1（504×89）：当前右键菜单末段——`Convert to SQL`（Alt+Shift+Q）/ `格式化注解/XML 中的 SQL` / `SQL 快捷模板 >`（子菜单：EXPLAIN 选中表 / COUNT 选中表 / 抽样 10 行，子项置灰）。
- 图 2（520×105）：另一形态——`Convert to SQL` / `Convert SQL to MP Java Code`（Alt+Shift+J）/ `格式化注解/XML 中的 SQL` / `SQL 快捷模板 >`。
- 图 3（701×520）：String Manipulation 的右键菜单形态——**单顶层条目 `String Manipulation >`**，二级为 `Escape/Unescape...`、`Encode/Decode...`、`Switch Case...`、`Increment/Decrement...`、`Sort/Shuffle/Reverse...`、`Filter/Remove/Trim/Minify/Convert...`、`Align...`、`Misc...` 等子菜单 + 若干平铺项（Swap Words / Straighten Quotes / Educate Quotes / Quote/Unquote / Wrap … / Swap " and ' / Switch File Path Separators / Misc… / Shortcuts…）。

## 1. 需求拆解

| 编号 | 需求 | 判定口径（可验收） |
|---|---|---|
| **R1** | 「格式化注解/XML 中的 SQL」不再依赖选区：光标落在注解串接 / XML 语句体内即可用 | 无选区、光标在 `@Select("…")` 字面量内或 `<select>` 语句体内 → 右键菜单出现且可点；选中态行为不回归 |
| **R2** | 编辑器右键的插件入口折叠成组（参考 String Manipulation：一个顶层组 + 组内分组/子菜单） | `EditorPopupMenu` 顶层只出现 **1 个**插件组；原 5 个入口进组内；动作 id 与默认键位（Alt+Shift+Q / Alt+Shift+J）不变；预览工作台专用右键菜单不受影响 |
| **R3** | （2026-12-30 10:58 追加）右键菜单里的插件选项没跟着**插件设置语言**（设置页 `settings.language`）走 | 设置页把语言在 中文/English/AUTO 间切换后，右键菜单里本插件各条目文案与插件语言一致（不是跟 IDE 语言） |

## 2. 现状核实（只读，不猜）

### 2.1 R1 现状：代码已经是「caret 口径」，与用户体感冲突 ⇒ 先真机复现

| 事实 | 证据 |
|---|---|
| 判定按**编辑器 caret offset** 取 PSI 元素（不是选区、不是 `PSI_ELEMENT`） | `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/FormatSourceSqlAction.kt:158-166` `elementAt()`：`editor.caretModel.offset` → `file.findElementAt(offset)`，无编辑器才回落 `PSI_ELEMENT` |
| 该改法来自真机全灭的修复（右键菜单 / ReformatCode 链路都不给 `PSI_ELEMENT`） | commit `cc9361642`（2026-12-29 19:38），KDoc 在 `FormatSourceSqlAction.kt:112-121` |
| 单测已按「**只有 EDITOR、无选区、无 PSI_ELEMENT**」的事件形态覆盖 | `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/format/FormatSourceSqlWriteBackTest.kt:25-37` `eventAt()`（`ActionPlaces.EDITOR_POPUP`，只放 PROJECT/PSI_FILE/EDITOR）；该类 22 例（含 `test注解单字面量_光标在注解内_可用且重排写回`、`testXML光标在动态子标签内_仍命中语句tag`） |
| 12-29 真机验收记录里**光标落点**是可用态 | `docs/验收文档/20261229-1911-FR0068-…-真机验收-验收文档.md:30`（注解：光标落 `@Select("…")` 内 → 菜单出现且可选中）、`:42`（XML：光标在 `<select>` 语句体内 → 同样出现并可选） |

**结论**：按代码与单测，R1 应已成立；用户体感（「只有选中才有」）说明**真机链路还有单测覆盖不到的分叉**。本轮第一步必须是真机复现钉根因，不许在未复现的情况下盲改。

**候选根因（按优先级，复现后二选一或叠加）**：

| 编号 | 假设 | 判别方法 | 对应修法 |
|---|---|---|---|
| **C1** | **命中域边界窄**：`findElementAt(offset)` 在 caret 恰落 token 边界时取到邻位/外层元素（如字面量结束引号之后、`+` 连接符上、XML 文本行尾缩进空白、`</select>` 行），爬不到注解/语句 tag → `targetOf` 为 null，条目隐藏 | 真机把光标依次放：字面量中段 / 字面量末尾引号后 / 串接 `+` 上 / XML 文本行尾 / 起始标签行 / 闭合标签行，看条目出现与否 | 命中判定改**范围包含**（见 §3.3）：`annotation.textRange.containsOffset(offset)`、语句 tag `textRange.containsOffset(offset)` + offset±1 邻位试探 |
| **C2** | **右键不移动 caret**（部分 IDE/设置形态）：无选区右键时 `editor.caretModel.offset` 仍是上一次的左键落点 | 光标先放别处，再直接右键 SQL 文本（不左键点）→ 看条目；再左键点进 SQL 后右键对比 | 若成立：右键链路拿不到点击坐标，只能在文档/验收口径里写明「先点入 SQL 区」；同时检查是否可用 popup 的 `DataContext` 取点击偏移（无公开键则不做） |
| **C3** | **`update()` 在 BGT 抛异常被平台吞掉** → 条目静默隐藏（`ActionUpdateThread.BGT` 下读 caret / 未提交文档的 PSI） | 真机复现时看 `idea.log` 有无 `ActionUpdate` / `AssertionError` / `EDT` 相关异常；把 `update()` 包 try/catch 打日志后对比 | `update()` 整体 try/catch（首次异常 WARN 一次，之后静默），保证异常可见且不静默消失 |
| **C4** | **文档未提交**：刚输入完未 commit 的 document 与 PSI 不同步，`findElementAt` 取到旧树 | 真机：输入几个字符后立刻右键 vs 先切走再回来右键 | 判定前不强制 commit（BGT 不做写操作），改为在真机复现结论里记录；若成立，改在 EDT 侧取（`update` 走 EDT 或 `invokeLater` 重算 presentation） |

### 2.2 R2 现状：`EditorPopupMenu` 上挂了 5 个顶层插件条目

`src/main/resources/META-INF/plugin.xml`（`<actions>` 段）：

| 行 | 条目 | 类型 | 现状判定 |
|---|---|---|---|
| 689-695 | `cn.song.mybatisplus.visualizer.ConvertToSql`（Convert to SQL，Alt+Shift+Q） | `<action>` | 直接 `add-to-group group-id="EditorPopupMenu" anchor="last"` |
| 705-710 | `cn.song.mybatisplus.visualizer.ConvertSqlToJava`（Convert SQL to MP Java Code，Alt+Shift+J） | `<action>` | 同上；`update()` 要求**有选区**（`ConvertSqlToJavaAction.kt:294-299`，本任务不改其语义） |
| 731-736 | `cn.song.mybatisplus.visualizer.GenerateCrudSqlFromEntity`（生成 CRUD SQL） | `<action>` | 同上，另挂 `ProjectViewPopupMenu`（保留） |
| 748-753 | `cn.song.mybatisplus.visualizer.FormatSourceSql`（格式化注解/XML 中的 SQL） | `<action>` | 同上（R1 对象） |
| 766-769 | `cn.song.mybatisplus.visualizer.SqlTemplateGroup`（SQL 快捷模板，`popup="true"`，class=`SqlTemplateGroup`） | `<group>` | 同上；子项 EXPLAIN/COUNT/抽样 三动作；**另被 `PreviewEditorPopupMenu` 以 `<reference ref="…SqlTemplateGroup"/>` 引用**（plugin.xml:791-795） |

**已知平台坑（必须继承）**：`<group>` 的 `text`/`description` **不走 bundle 解析**，中文文案要由组类（继承 `DefaultActionGroup`）在 `templatePresentation` 里从 bundle 取——`actions/SqlTemplateGroup.kt` 的 KDoc 已实证（只写 `text=` 或补 `bundle=` 都显示原始键）。新组必须同样给 class。

**测试/守卫面（改动会碰到的）**：

| 面 | 位置 | 约束 |
|---|---|---|
| 预览工作台菜单 | `SqlPreviewPanelDisplayEditorTest.kt:62-95` | `PreviewEditorPopupMenu` 叶子必须恰为 `$Cut/$Copy/$Paste + 模板三动作`——`SqlTemplateGroup` id 与子项不动即可保持绿 |
| 快捷模板三动作键位 | `PluginXmlStructureGuardTest.kt:505-532`（`快捷模板三动作不得带默认键位`） | 按 action id 扫描，移动分组不影响 |
| 文案双语对齐 | `BundleParityGuardTest.kt:62`（`中英bundle_key集合全等`）+ `:129`（pluginXml 引用的 key 必须存在） | 新增组文案 key 中英两份都要加 |
| plugin.xml 结构 | `PluginXmlStructureGuardTest.kt:74`（action 必须带 class）、`:420`（核心锚点保留） | 新 `<group>` 带 class；不删既有锚点 |

## 3. 方案 R1：光标命中

### 3.1 第 0 步：真机复现（先做，不写代码）

在已装 `v2026.12.30-beta.1` 的 IDE 上用 demo 工程（`mybatis-plus-sql-visualizer-demo/mybatis-visualizer-group-orm/mybatis-plus-demo`）按 C1/C2/C3/C4 的判别方法各走一遍，记录成表：

| 编号 | 操作 | 期望（修后） | 实测 |
|---|---|---|---|
| P1 | `UserServiceImpl.java:257` 处 `@Select("…")` 光标放**字面量中段**，不选中，右键 | 条目出现且可点 | 待填 |
| P2 | 同上，光标放**字面量结束引号之后** / 串接 `+` 上 | 同上 | 待填 |
| P3 | `UserMapper.xml:25` `<select id="selectUserListByXml">` 语句体内（文本/动态子标签/起始标签行/闭合标签行），不选中，右键 | 同上 | 待填 |
| P4 | 不左键点入，直接右键 SQL 文本（验 C2） | — | 待填 |
| P5 | 看 `idea.log` 有无 `ActionUpdate` 异常（验 C3） | — | 待填 |

> 若 P1–P3 全 PASS（即真机无选区本来就可用），R1 降级为「**加固 + 扩大命中域**」，并按复现结论向用户说明原体感来源（大概率是 C1 边界或 C2 右键不移动 caret）。

### 3.2 命中判定规格（修后统一口径，右键与 ReformatCode 接管共用）

- **Java 注解**：caret 落在满足以下全部条件的 `PsiAnnotation` 的 `textRange` 内——`AnnotationSqlPreviewService.isSqlAnnotation` 为真、非 `PROVIDER_ANNOTATIONS`、`allValueLiterals` 为真。范围含注解名、括号、全部串接段与 `+` 连接符、串内换行。
- **XML 语句**：caret 落在 `<select|insert|update|delete|sql>` tag 的 `textRange` 内（含起止标签行、属性、文本、动态子标签），且父级是 `<mapper>`（与现状 `isFormatableXmlStatement` 同判据）。
- **边界容忍**：先按 `offset` 取元素；取不到/爬不到目标时，用 `offset-1` 与 `offset+1` 再试一次（caret 在 token 边界时 `findElementAt` 可能取到邻位元素）。
- **无目标**：隐藏条目（独立形态）/ 逐字节委托原动作（ReformatCode 接管形态）——现状语义不变。
- **异常兜底**：`update()` 整体 `runCatching`，异常只记一次 WARN（带文件/offset/异常类名，不记 SQL 文本），并保持隐藏。
- **不重算/不写**：`update()` 内不做 resolve、不 commit document、不碰索引（性能纪律不变，BGT 安全）。

### 3.3 实施要点

1. `FormatSourceSqlAction.targetOf()` 改为「先 element 爬升，失败再 range 判定 + ±1 邻位试探」；不删现有 element 路径（`test无编辑器_回落PSI_ELEMENT仍可判定` 依赖）。
2. 写回逻辑（`formatAnnotation` / `formatXmlStatement` / 安全闸门 / 单步撤销）**一行不改**——R1 只动「什么时候可用」。
3. 新增单测（写进 `FormatSourceSqlWriteBackTest`）：
   - 光标在字面量末尾引号之后、`+` 连接符上、串内换行处 → 可用；
   - XML 光标在起始标签行 / 闭合标签行 / 缩进空白行 / 动态子标签内 → 可用；
   - 反向：光标在注解外一行、`<mapper>` 根标签、非语句 tag、方法签名行 → 不可用；
   - `update()` 内部抛异常（注入探针）→ 不冒泡且隐藏。

### 3.4 不做（R1）

- 不改 `ConvertSqlToJavaAction` 的「必须选区」语义（它是另一条动作，用户未提）。
- 不做「光标在方法体内任意处自动猜注解」的宽命中（会误伤同方法多注解/多语句）。
- 不改 ReformatCode 接管换入/换出机制（共享 `targetOf` 即自动一致）。

## 4. 方案 R2：右键菜单折叠

### 4.1 方案 A（推荐）：单顶层组 + 平铺子项

```
SQL Visualizer >                         ← 新顶层组（icon: /icons/sqlGutter.svg）
├─ Convert to SQL                        Alt+Shift+Q
├─ Convert SQL to MP Java Code           Alt+Shift+J
├─ 格式化注解/XML 中的 SQL
├─ ────────────
├─ SQL 快捷模板 >                         ← 既有 SqlTemplateGroup 原样下移
│   ├─ EXPLAIN 选中表
│   ├─ COUNT 选中表
│   └─ 抽样 10 行
├─ ────────────
└─ 生成 CRUD SQL（实体类）
```

理由：插件在编辑器右键里总共只有 6 个动作；再套一层「转换 > / 格式化 > / 生成 >」会让每次调用多点一层，收益为负。String Manipulation 之所以要二级子菜单是因为它有 30+ 动作。方案 A 已达成「顶层从 5 个入口收成 1 个」，同时高频项（带快捷键的 Convert to SQL）仍是一步可达。

### 4.2 备选

| 方案 | 形态 | 评价 |
|---|---|---|
| **B** | 单顶层组 + 二级分组：`转换 >`（2 项）/ `格式化 >`（1 项）/ `SQL 快捷模板 >`（3 项）/ `生成 >`（1 项） | 最贴 String Manipulation 的「全子菜单」观感，但 4 个子菜单里 3 个只有 1–2 项，点击层级多一层；仅在用户明确要「全折叠」时采用 |
| **C** | 保持顶层平铺，只加 `<separator/>` 分隔 | 不解决「太散」，不推荐 |

### 4.3 实现要点

1. **新组**：`src/main/kotlin/cn/song/mybatisplus/visualizer/actions/SqlVisualizerPopupGroup.kt`（`DefaultActionGroup` 子类），`templatePresentation.text/description` 从 bundle 取（平台坑见 §2.2）。
   - 文案：中英统一 `SQL Visualizer`（与现有 zh bundle 里动作名保留英文的风格一致）；description 中文「MyBatis SQL 预览 / 转换 / 格式化 / 快捷模板」，英文 `MyBatis SQL preview, convert, format and quick templates`。
2. **plugin.xml**：
   - 新增 `<group id="cn.song.mybatisplus.visualizer.EditorPopupGroup" class="…actions.SqlVisualizerPopupGroup" popup="true" icon="/icons/sqlGutter.svg"><add-to-group group-id="EditorPopupMenu" anchor="last"/></group>`；
   - 上述 5 个既有条目的 `<add-to-group group-id="EditorPopupMenu" …/>` 改为 `group-id="cn.song.mybatisplus.visualizer.EditorPopupGroup"`（**声明顺序保持**：ConvertToSql → ConvertSqlToJava → FormatSourceSql → SqlTemplateGroup → GenerateCrudSqlFromEntity；中间两项分隔线用 `<separator/>` 挂在组内声明处）；
   - `SqlTemplateGroup` **id 与 class 不动**（`PreviewEditorPopupMenu` 的 `<reference>` 仍指向它，预览工作台菜单零变化）；
   - `GenerateCrudSqlFromEntity` 的 `ProjectViewPopupMenu` 注册保留；
   - 组内子项不进任何 `<keyboard-shortcut>`（Alt+Shift+Q/J 仍挂在各自 `<action>` 上，键位与菜单层级无关）。
3. **守卫**：在既有 `PluginXmlStructureGuardTest` 增一条用例「编辑器右键 SQL 入口全部折叠进单组」——断言：5 个 id 的 `add-to-group` 都指向 `EditorPopupGroup`、无一直挂 `EditorPopupMenu`、`EditorPopupGroup` 自身挂 `EditorPopupMenu` 且带 class 属性。（用既有守卫类，不新增 `*GuardTest` 类，免去 `GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES` 登记。）
4. **空组隐藏**：IntelliJ 弹出菜单对「所有子项都不可见」的组自动隐藏；真机验收 A6/A7 复核（若真机出现空组，再在组类里补 `update()` 按子项可用性隐藏）。

### 4.4 可选增项（不做，除非用户点头）

- **O1**：把「打开 SQL 预览工作台」（`OpenSqlPreview`，Alt+Shift+P，现在只在 Tools 菜单）也放进这个组——目前它不在编辑器右键，属于新增入口，默认不加。
- **O2**：`Convert SQL to MP Java Code` 改为「有选区用选区、无选区用 caret 所在语句」——属 `ConvertSqlToJavaAction` 语义扩张，另立。

### 4.5 R3：右键菜单选项没跟着插件设置语言走（2026-12-30 10:58 追加）

**根因（代码事实）**：

1. `plugin.xml` 的 `<resource-bundle>messages.MpSqlVisualizerBundle</resource-bundle>`（plugin.xml:15）让平台用 **IDE 显示语言**去解析 `action.<id>.text` 键——平台走 `DynamicBundle`/`ResourceBundle`（`Locale.getDefault()` / IDE locale），**不是**插件自管的 `MpSqlVisualizerBundle.message()`（它按 `PluginSettings.state.language` 选 locale，`MpSqlVisualizerBundle.kt:128-135`）。
2. 所以只有「在 `update()` / `templatePresentation` 里显式从 `MpSqlVisualizerBundle.message(...)` 重设文案」的动作才跟插件语言走：
   - 已跟：`SelectedTableSqlTemplateActions`（3 个模板动作，`e.presentation.text`，:77）、`FormatSourceSqlAction`（text+description，:83-84）；
   - **没跟**：`ConvertToSqlAction`（update 只设可见性，:1073-1078）、`ConvertSqlToJavaAction`（:294-299）、`GenerateCrudSqlFromEntityAction`（:42-46）、`OpenSqlPreviewAction`（Tools 菜单，:30-32）、`FeedbackAction`（Help 菜单，:19-21）；`SqlTemplateGroup` 组名只在 `init` 里设一次（运行中切语言不刷新）。
3. 叠加内容问题：zh bundle 里两条动作名本身就是英文——`ConvertToSql.text=Convert to SQL`（zh 行 34）、`ConvertSqlToJava.text=Convert SQL to MP Java Code`（zh 行 45），而同一菜单里另外几条是中文（`生成 CRUD SQL` / `格式化注解/XML 中的 SQL` / `SQL 快捷模板`）→ 中文界面下菜单中英混排，观感就是「没跟语言走」。

**方案（全量对齐，不做「平台组件文案跟 IDE 语言」的例外——那条例外只针对平台 Internal Errors 界面，见 `messageForIde` KDoc）**：

| 改动 | 文件 |
|---|---|
| `update()` 里 `e.presentation.text/description` 从 `MpSqlVisualizerBundle.message("action.<id>.text/.description")` 重设（每个动作加 2 行 + 私有 `updateTexts(e)` 助手） | `ConvertToSqlAction.kt`、`ConvertSqlToJavaAction.kt`、`GenerateCrudSqlFromEntityAction.kt`、`OpenSqlPreviewAction.kt`、`FeedbackAction.kt` |
| `SelectedTableSqlTemplateActions.update` 补 `description`（text 已跟） | `SelectedTableSqlTemplateActions.kt` |
| 组名动态刷新：`SqlTemplateGroup` 与新建 `SqlVisualizerPopupGroup` 在 `update(e)` 里重设 `templatePresentation.text/description`（`init` 保留，供 Find Action / 设置页静态读取） | `SqlTemplateGroup.kt`、`SqlVisualizerPopupGroup.kt` |
| zh bundle 两条英文动作名改中文：`ConvertToSql.text=转换为 SQL`、`ConvertSqlToJava.text=将 SQL 转换为 MP Java 代码`（description 已是中文，不动）；en bundle 不动 | `MpSqlVisualizerBundle_zh.properties` |

**验收**：设置页语言切「简体中文」→ 右键组内 6 项 + 3 个模板项全中文；切「English」→ 全英文（组名 `SQL Visualizer` 中英一致）；切「跟随系统」→ 随 IDE 语言；切语言后不重启 IDE，重新打开右键菜单即生效。

**不改**：`plugin.xml` 的 `text=` 键保留（Find Action / Keymap / 平台静态解析仍需要）；`messageForIde` 的两处平台界面文案不动（那是刻意跟 IDE 语言的例外）。



| 文件 | 改动 |
|---|---|
| `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/FormatSourceSqlAction.kt` | R1：`targetOf` 范围包含 + ±1 邻位试探 + `update()` 异常兜底 |
| `src/main/kotlin/cn/song/mybatisplus/visualizer/actions/SqlVisualizerPopupGroup.kt`（新增） | R2：顶层组（bundle 文案 + `update()` 刷新） |
| `src/main/resources/icons/sqlVisualizerLogo.svg` / `sqlVisualizerLogo_dark.svg`（新增，从 `META-INF/pluginIcon.svg` / `icons/pluginIcon_dark.svg` 复制） | R2：组图标 = 插件 logo（action 图标不能直接引 `META-INF/pluginIcon.svg`，见 plugin.xml:688 注释） |
| `src/main/resources/META-INF/plugin.xml` | R2：新组注册（icon=logo）+ 5 条 `add-to-group` 改挂 |
| `src/main/resources/messages/MpSqlVisualizerBundle.properties` / `_zh.properties` | 新组 text/description（中英成对）+ R3：zh 两条英文动作名改中文 |
| `actions/ConvertToSqlAction.kt`、`ConvertSqlToJavaAction.kt`、`GenerateCrudSqlFromEntityAction.kt`、`OpenSqlPreviewAction.kt`、`feedback/FeedbackAction.kt`、`actions/SelectedTableSqlTemplateActions.kt`、`actions/SqlTemplateGroup.kt` | R3：`update()` 里从 `MpSqlVisualizerBundle` 重设 text/description（组名动态刷新） |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/format/FormatSourceSqlWriteBackTest.kt` | R1 边界用例（§3.3-3） |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/config/PluginXmlStructureGuardTest.kt` | R2 折叠守卫用例 |
| `CHANGELOG.md` `[Unreleased]` | 一句一条（随提交带哈希） |
| 本册 §8 + `docs/索引/开发计划.md` 状态 | 实施读数回填 |

## 6. 测试与验收计划

### 6.1 单测（定向）

- `ui.format.*` 全族（现有 22 + 7 + 17 + 3 例 + 新增边界例）；
- `PluginXmlStructureGuardTest`、`BundleParityGuardTest`、`SqlPreviewPanelDisplayEditorTest`（预览菜单叶子不变）；
- R3 新增用例（放 `actions/` 或 `ui/format/` 既有测试类，不新增 `*GuardTest` 类）：`PluginSettings.state.language` 在 zh/en 之间切换后，各动作 `update()` 后的 `presentation.text` 等于 `MpSqlVisualizerBundle.message(key)`（zh 与 en 两态各断言一次，验证不是平台静态文案）；
- `compileKotlin` / `compileTestKotlin` 过编译（L11）。

### 6.2 反向探针（必须恰红）

- 摘掉 range 判定/±1 邻位 → 对应边界用例红；
- 把某一条 `add-to-group` 改回 `EditorPopupMenu` → 折叠守卫红。

### 6.3 真机验收项（runIde 沙盒，装 lane 构建）

| 编号 | 操作 | 期望 |
|---|---|---|
| A1 | Java `@Select` 光标在字面量内、**无选区**右键 | `SQL Visualizer > 格式化注解/XML 中的 SQL` 出现且可点，执行后重排写回 |
| A2 | XML `<select>` 语句体内（文本/动态子标签/起止标签行）**无选区**右键 | 同上 |
| A3 | 键盘 Shift+F10（无选区） | 同上 |
| A4 | 选中 SQL 片段后右键 | 仍可用（不回归） |
| A5 | 光标在注解外 / `<mapper>` 行 / 非 SQL 文件 | 组内该项隐藏；组本身仍在（其他项可用时） |
| A6 | 顶层右键菜单 | 只出现 1 个插件组 `SQL Visualizer >`，原 5 个顶层条目消失 |
| A7 | 组内展开 | 6 项齐全、顺序同 §4.1、两条分隔线、Alt+Shift+Q/J 键位仍显示且可用 |
| A8 | 预览工作台编辑器右键 | 仍只有 剪切/复制/粘贴 + SQL 快捷模板三动作 |
| A9 | 光标在非 SQL 区右键 | 组内无可项时整组隐藏（或按 §4.3-4 处理） |
| A10 | 设置页语言切 简体中文 / English / 跟随系统，不重启，重开右键菜单 | 组内 6 项 + 模板 3 项 + 组名全部跟随插件语言（中文态不再有英文动作名；English 态无中文残留） |
| A11 | 组图标 | 顶层组前显示插件 logo（亮/暗主题各自图标正常） |

### 6.4 门禁口径

- 本地只跑定向 `--tests` + 两编译；全量 `testShards` / `verifyGate` 交 CI（推 lane 分支自动 `push-test.yml`）；
- 不 push master / 不 merge / 不 tag（等用户点名）。

## 7. 风险与红线

- **R1 先复现后改**：未复现就大改命中逻辑会把「本来可用」的形态改坏（12-29 已有 cc9361642 的教训：单测绿 ≠ 真机通，反向同理）。
- **写回路径零改动**：语义等价红线（只动空白/换行/缩进）、动态标签骨架逐字节保留、安全闸门四元指纹、单步 Ctrl+Z 均由 FR-0068 既有测试锁定，本任务不得触碰。
- **组文案必须走 class**（平台不解析 group 的 bundle text，见 `SqlTemplateGroup` KDoc）。
- **`PreviewEditorPopupMenu` 依赖 `SqlTemplateGroup` id**：只改挂载点，不改 id/class/子项。
- **`update/update.json` 是用户未提交改动**：本任务不 stage、不 diff 它。
- **`update` 线程**：`ActionUpdateThread.BGT` 不变；`update()` 内不 resolve、不写、不 commit。
- **文案双语**：新 key 必须中英同时加（`BundleParityGuardTest` 全等断言）。

## 8. 实施读数（实施时回填）

| 步骤 | 命令 / 操作 | 读数 |
|---|---|---|
| 真机复现 P1–P5 | 待做 | 待填 |
| 根因判定 | 待做 | 待填（C1/C2/C3/C4） |
| 定向单测 | 待做 | 待填 |
| 反向探针 | 待做 | 待填 |
| 真机验收 A1–A11 | 待做 | 待填 |
| CI | 待做 | 待填 |

## 9. 用户拍板（2026-12-30 10:58 已定）

1. **菜单形态**：**方案 A**（单顶层组 + 平铺 6 项，`SqlTemplateGroup` 原样下移）。
2. **顶层组名**：**`SQL Visualizer`**（中英一致），组图标用**插件 logo**。
3. **O1**：**不放**「打开 SQL 预览工作台」进组（用户倾向不放，助手同意见：右键组只放编辑器上下文动作，Tools 菜单入口保持唯一）。
4. **R3**：右键菜单选项没跟着插件设置语言走——**本轮一起修**（§4.5）。
