# T-MpSqlMapperCommenter · 注入片段（MpSqlMapper）Ctrl+/ 注释无响应修复 · 开发计划

- **立项**：2026-12-22 09:25（Asia/Shanghai）
- **来源**：用户 2026-12-22 09:11「立项修」（承接 T-263RuntimeGaps C 项未通过 + 2026-12-22 04:24「先跑对照实验」的结论）
- **状态**：✅ 已实施并 263 真机复验 · 已合 master（2026-12-22 21:45 `--no-ff` merge `9aa9ccf63`，gate CI `51070240779` success 16 job 全绿 / 2 skipped，push-test CI `51073542348` success 8 job 全绿，集成分支 / 车道分支与工作树已清理；修复 `494ac070a`；263 主编辑器 + LightEdit 均 `-- SELECT` 插入/剥除生效）
- **车道**：`lane/263-runtime-gaps`（工作树 `.worktrees/lane-263-runtime-gaps`，基线 `8457eb0e6`）
- **前置**：T-263RuntimeGaps（C 项「LightEdit Ctrl+/ 未通过」）、T-UsageViolations（263 走查）

## 一、背景（对照实验读数，2026-12-22 04:25–04:35 真机）

装置：263 日常 IDE（IU-263.8311.190）；插件目录移到 `F:/tmp/ctrl263/plugin-disabled/` 当对照组；
`RoleMapper.xml` 的 `<select id="selectByIncludeFragment">` 第 17 行 `SELECT`（注入片段，状态栏显示
「注入的 MpSqlMapper 文件」）；Ctrl+/ 用 `keybd_event`（VK 0x11 + 0xBF）。证据帧
`.worktrees/lane-263-runtime-gaps/build/SQLV-ACCEPT1221-263c-shots/`（16 帧）。

| 场景 | 插件关（对照） | 插件开（实验） |
|---|---|---|
| 主编辑器 `<select>` 体内 SELECT 行 Ctrl+/ | `<!--SELECT-->`（XML 层注释）✅ | **无变化** |
| LightEdit（`idea64 -e <file>`）同位置 Ctrl+/ | `<!--        SELECT-->` ✅ | **无变化** |
| 非注入的 XML 注释行 Ctrl+/ | ✅ | ✅（取消注释正常） |

结论：**不是 LightEdit 特有**，是注入片段（MpSqlMapper）路径的问题；插件开时 XML 行正常说明按键链路没问题。

## 二、根因（字节码已钉死）

263 `intellij.platform.lang.impl.jar` 的 `com.intellij.codeInsight.generation.CommentByLineCommentHandler`：

1. `invoke(...)`：`InjectedLanguageManager.getInjectionHost(file)` 非空且 `shouldCommentInHostFile(file, host)` 为 true
   → 才换到宿主文件 + 顶层编辑器（走 XML 注释器 `<!-- -->`）。
   `shouldCommentInHostFile` 判据（`javap -c` 实读）：注入文件带 `INJECTION_FORBIDS_LINE_COMMENTS` userData，或
   宿主文本含 `"` / `'` / `/` **且以它开头**。
   我们的语句文本宿主是 `XmlText`（`SqlMapperInjector`：`is XmlText -> 语句文本注入`），文本以空白/`SELECT` 开头
   → 判定 false → 留在注入文件里继续。
   （对照：OGNL 属性宿主是 `XmlAttributeValue`，文本以 `"` 开头 → 判定 true → 走宿主层，不受本次修复影响。）
2. 留在注入文件 → `findCommenter(editor, injectedFile, offset)`：
   - 文件类型非 `AbstractFileType` → 走 `CommentByBlockCommentHandler.getCommenter(file, editor, lineStartLang, lineEndLang)`
     → `LanguageCommenters.INSTANCE.forLanguage(language)`（即 `lang.commenter` EP，`javap -c` 偏移 88/148 实读）。
3. 本插件 `plugin.xml` 对 `MpSqlMapper` 只注册了 `lang.syntaxHighlighterFactory` / `spellchecker.support` /
   `completion.contributor`，**没有 `lang.commenter`** → `forLanguage` 返回 null → 动作静默无操作。

旁证：243 的 `app-client.jar` 里 `CommentByLineCommentHandler` 有同一 `shouldCommentInHostFile` 判定 →
不是 263 平台独有；243 走查当年读到 `<!--SELECT …-->` 应是光标不在注入片段内。

## 三、目标（验收口径）

1. **263 主编辑器**：`<select>` 体内 SQL 行 Ctrl+/ → 该行插入 `-- `（再次 Ctrl+/ 剥除）；XML 注释行 / 其它非注入区
   Ctrl+/ 行为不变（仍走平台 XML 注释器）。
2. **263 LightEdit**：`idea64.exe -e <file>` 打开 mapper XML，同位置 Ctrl+/ 同样生效。
3. **不回归**：预览/控制台编辑器仍走 `DashLineCommentAction`（`--` 前缀）不受影响；既有注释相关测试全绿。
4. **usage 读数**：不新增 deprecated/experimental/override-only usage（`verifyGate` 三目标仍 0）。
5. 单测钉住：`MpSqlMapper` 的 `lang.commenter` 注册存在且 `Commenter` 前缀读数 = 行 `--` / 块 `/*` `*/`。

## 四、方案（派 coder 子智能体实施）

1. 新增 `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/inject/SqlMapperCommenter.kt`：
   - `class SqlMapperCommenter : Commenter`，`getLineCommentPrefix() = "-- "`（或 `--`，与平台剥除语义对齐——
     实现时按 `CommentByLineCommentHandler` 的 `doCommentLine` / `uncommentLine` 语义确认空格处理），
     `getBlockCommentPrefix() = "/*"`、`getBlockCommentSuffix() = "*/"`、
     `getCommentedBlockCommentPrefix() = null`、`getCommentedBlockCommentSuffix() = null`。
   - KDoc 写明：为什么必须注册（对照实验 + `LanguageCommenters.forLanguage` 链）、为什么只注册 MpSqlMapper
     不碰 MySQL 语言（`EditorCommentShortcuts` 的「不触语言级 `lang.commenter` EP」注释针对的是 MySQL 语言）。
2. `src/main/resources/META-INF/plugin.xml`：在 MpSqlMapper 语言注册区（`lang.syntaxHighlighterFactory` /
   `spellchecker.support` 附近）加 `<lang.commenter language="MpSqlMapper" implementationClass="...SqlMapperCommenter"/>`。
3. 单测（新类，如 `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/inject/SqlMapperCommenterTest.kt`）：
   - `LanguageCommenters.forLanguage(SqlMapperLanguage)` 拿到 `SqlMapperCommenter` 实例（EP 注册生效）；
   - 前缀读数断言（行 `--`、块 `/*` `*/`）；
   - 对照：`LanguageCommenters.forLanguage(PlainTextLanguage)` 为 null（没误注册到别的语言）。
   - 反向验证：临时摘掉 plugin.xml 那条 EP → 用例红 → 恢复。
4. 回归：定向 `./gradlew test --tests "...SqlMapperCommenterTest"` + 既有注释相关
   （`EditorCommentShortcutsTest` / `PreviewLineCommentWiringTest` 等）+ 元守卫
   `GuardSelfTestCoverageMetaGuardTest`（新测试类名不含 `Guard`、不以 `SourceScanTest` 结尾则无需登记，实施时确认）。

## 五、验收（主控，263 真机）

1. 构建车道 zip（`./gradlew buildPlugin`）→ 装进 263 日常 IDE（先备份原插件目录）→
   主编辑器 `<select>` 体内 Ctrl+/ → 插 `-- `；再 Ctrl+/ → 剥除；XML 注释行 Ctrl+/ 仍正常。
2. LightEdit（`idea64.exe -e F:/tmp/lightedit-263/RoleMapper.xml`）同样位置 Ctrl+/ → 生效。
3. 测完还原：原插件回拷、robot 插件删除、demo 仓 `git checkout`、IDE 退出；证据帧落
   `.worktrees/lane-263-runtime-gaps/build/SQLV-ACCEPT1221-263d-shots/`。
4. 回填 T-263RuntimeGaps 计划 §7.5 的 C 项结论（改 ✅ 并注明根因/修复提交）。

## 六、风险与边界

- 真机走查用用户日常 263 IDE：装构建前先备份、走完还原；**同一时刻只允许一个 GUI 操作者**，子智能体不碰桌面。
- 改动只在车道分支 `lane/263-runtime-gaps`，不合 master、不 push（等用户）。
- 若 263 上 `-- ` 前缀在注入片段拼接文档（`InjectRangePlan` 多片段）里映射回宿主出错位，按实测读数调整实现（必要时只
  注册行注释前缀）。

## 七、实施与验收读数（2026-12-22）

- **代码提交**：`494ac070a`（`SqlMapperCommenter.kt` 新增 + `plugin.xml` `<lang.commenter language="MpSqlMapper" …>` + `SqlMapperCommenterTest.kt` 4 例）；CHANGELOG `[Unreleased]` 条目 `7db4a7ddc`。
- **行前缀取 `-- `（带尾空格）**：本语言无 `codeStyleSettingsProvider` → `addLineSpace` 默认 false，平台不补空格（字节码实读，见类 KDoc）。
- **单测读数**（`./gradlew :test --tests …`）：`SqlMapperCommenterTest` 4/0/0；`EditorCommentShortcutsTest` 17/0/0；`PreviewLineCommentWiringTest` 2/0/0；`GuardSelfTestCoverageMetaGuardTest` 8/0/0。
- **反向验证**：摘掉 plugin.xml 的 `<lang.commenter …>` → `SqlMapperCommenterTest` 4 例 3 败（EP 取实例红 + 两条前缀 NPE）→ 恢复 → 4/0/0 绿。
- **263 真机（IU-263.8311.190，装车道构建 `build/distributions/mybatis-plus-sql-visualizer-2026.12.21.zip`，测完原插件 `2026.12.19-beta.1` 已还原、demo 仓干净）**：
  - 主编辑器：`<select>` 体内 `SELECT` 词内 Ctrl+/ → `-- SELECT`；再按 → 剥回 `SELECT`。
  - LightEdit（`idea64.exe -e F:/tmp/lightedit-263/RoleMapper.xml`）：同位置 Ctrl+/ → `-- SELECT`；再按 → 剥回。
  - XML 注释行 Ctrl+/ 不变（仍走平台 XML 注释）。
  - 注意：光标落在行首缩进（注入区间外空白）时仍走 XML 层 `<!--SELECT-->`（`trimRange` 去首尾空白，属预期）。
  - 证据帧：`.worktrees/lane-263-runtime-gaps/build/SQLV-ACCEPT1221-263d-shots/`（40…64）。
