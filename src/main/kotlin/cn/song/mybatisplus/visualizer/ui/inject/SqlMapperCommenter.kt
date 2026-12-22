package cn.song.mybatisplus.visualizer.ui.inject

import com.intellij.lang.Commenter

/**
 * T-MpSqlMapperCommenter：注入片段（[SqlMapperLanguage] = `MpSqlMapper`）的行注释器。
 *
 * ## 为什么必须有它（263 真机对照实验 + 字节码实锤）
 *
 * 症状：263 日常 IDE 里，mapper XML `<select>` 体内 SQL 行 Ctrl+/ **无任何变化**（状态栏显示
 * 「注入的 MpSqlMapper 文件」）；同一位置在插件关闭（对照组）时插出 `<!--SELECT-->`，非注入区的
 * XML 注释行 Ctrl+/ 也正常——所以不是按键链路，是注入片段路径。
 *
 * 平台链路（263 `intellij.platform.lang.impl.jar` 的
 * `com.intellij.codeInsight.generation.CommentByLineCommentHandler` 实读）：
 *  1. `invoke` 先判 `InjectedLanguageManager.getInjectionHost(file)` 非空 **且**
 *     `shouldCommentInHostFile(file, host)` 为 true 才换到宿主文件、走宿主层注释器（XML 的
 *     `<!-- -->`）。该判据是「注入文件带 `INJECTION_FORBIDS_LINE_COMMENTS` userData，或宿主文本
 *     以 `"` / `'` / `/` **开头**」。我方语句文本宿主是 `XmlText`（见 [SqlMapperInjector]），
 *     文本以空白 / `SELECT` 开头 → 判定 false → **留在注入文件里继续**。
 *     （OGNL 属性宿主是 `XmlAttributeValue`，文本以 `"` 开头 → 判定 true → 走宿主层，不受本类影响。）
 *  2. 留在注入文件 → `findCommenter(editor, injectedFile, offset)`：注入文件没有 `AbstractFileType`
 *     → 落到 `CommentByBlockCommentHandler.getCommenter(...)` →
 *     `LanguageCommenters.INSTANCE.forLanguage(language)`，即查 **`lang.commenter` EP**。
 *  3. 修复前 `plugin.xml` 对 `MpSqlMapper` 只注册了 `lang.syntaxHighlighterFactory` /
 *     `spellchecker.support` / `completion.contributor`，**没有 `lang.commenter`** →
 *     `forLanguage` 返回 null → 动作**静默无操作**（不报错、不留痕，所以一直没被发现）。
 *
 * 旁证：243 的 `app-client.jar` 有同一 `shouldCommentInHostFile` 判定 → 不是 263 独有。
 *
 * ## 为什么只注册 `MpSqlMapper`、不碰 MySQL（`SQL`）语言
 *
 * `util/EditorCommentShortcuts` 的「不触语言级 `lang.commenter` EP」是**针对 MySQL 语言**写的：
 * 预览编辑器被强制映射到 MySQL 方言，平台注释动作拿到平台自带的 `MysqlCommenter`（行前缀 `# `），
 * 于是 PG 执行报 42601；给 `SQL` 语言注册 commenter 会波及用户真实的 MySQL 控制台 / 文件。
 * 本类是**另一回事**：作用面只限本插件自研的注入语言 `MpSqlMapper`（一个只有本插件注入器会产出的
 * 语言，用户永远不会拿它直接打开文件），与预览/控制台的 MySQL 链路互不相交。两条路径互不覆盖：
 * 预览与控制台仍走 `EditorCommentShortcuts` 的动作层接管，注入片段走本 commenter。
 *
 * ## 行前缀为什么是 `-- `（带尾空格）而不是 `--`
 *
 * 按平台 `CommentByLineCommentHandler` 的 `doCommentLine` / `uncommentLine` 语义（243 与 263 两版
 * `javap -c` 读数一致）：
 *  - 注释：`doCommentLine` 取 `getLineCommentPrefix()`，**仅当**
 *    `Block.addLineSpace`（= 语言 `CommentStyleSettings.isLineCommentFollowedWithSpace()`）为 true
 *    时才在末尾补一个空格。`addLineSpace` 来自
 *    `CodeStyle.getLanguageSettings(file, language).isLineCommentFollowedWithSpace()`；本插件没有为
 *    `MpSqlMapper` 注册任何 `codeStyleSettingsProvider` → 平台回落到默认
 *    `CommonCodeStyleSettings`（构造器 `LINE_COMMENT_ADD_SPACE = false`，字节码偏移 39/40 实读）
 *    → **平台不会替我们补空格**。所以尾空格必须写在返回值里，否则插出来是 `--SELECT`。
 *  - 反注释：`doUncommentLine` 先做同样的 `addLineSpace` 拼接，再 `CharArrayUtil.regionMatches`
 *    整串匹配 `getLineCommentPrefix()`，命中即按该串长度删除。返回 `-- ` 时插入与剥除严格互逆
 *    （插 `-- ` → 剥 `-- `），且与 `EditorCommentShortcuts` 的预览行注释口径（补 `-- `、剥前缀后
 *    恰好一个空格）一致，两个编辑面上的手感统一。
 *
 * 块注释前缀取「斜杠星号」/ 后缀取「星号斜杠」，**都不带空格**（默认 `BLOCK_COMMENT_ADD_SPACE = false`，
 * 与上面同理）；`getCommentedBlockCommentPrefix/Suffix` 返回 null——平台语义是「无嵌套块注释写法」，
 * SQL 的块注释本就不嵌套，返回 null 让 Ctrl+Shift+/ 按「加/去」两态处理（与平台 `SqlCommenter`
 * 的块注释语义一致）。
 */
class SqlMapperCommenter : Commenter {

    override fun getLineCommentPrefix(): String = LINE_PREFIX

    override fun getBlockCommentPrefix(): String = BLOCK_PREFIX

    override fun getBlockCommentSuffix(): String = BLOCK_SUFFIX

    override fun getCommentedBlockCommentPrefix(): String? = null

    override fun getCommentedBlockCommentSuffix(): String? = null

    companion object {
        /** 行注释前缀（尾空格见类 KDoc：本语言 `addLineSpace` 默认 false，平台不补空格）。 */
        const val LINE_PREFIX: String = "-- "

        /** 块注释起始（默认 `addBlockSpace = false`，不带空格）。 */
        const val BLOCK_PREFIX: String = "/*"

        /** 块注释结束。 */
        const val BLOCK_SUFFIX: String = "*/"
    }
}
