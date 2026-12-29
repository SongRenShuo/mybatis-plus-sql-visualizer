package cn.song.mybatisplus.visualizer.ui.inject

import com.intellij.lang.Language
import com.intellij.lang.LanguageCommenters
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame

/**
 * T-MpSqlMapperCommenter：`MpSqlMapper` 的 `lang.commenter` EP 接线 + 前缀读数。
 *
 * 判别面（263 真机对照实验的修复线）：注入片段内 Ctrl+/ 无响应的根因是平台
 * `CommentByLineCommentHandler` 在注入文件里查 `LanguageCommenters.forLanguage(MpSqlMapper)`
 * （= `lang.commenter` EP）拿到 null → 静默无操作。所以本测试的第一条断言就是**经真实 EP 机制**
 * 取实例（而不是直接 new 一个 commenter 读前缀——那样摘掉 plugin.xml 那行也照样绿，等于没测）。
 *
 * 反向验证口径（实施期实跑）：注释掉 plugin.xml 里 `<lang.commenter language="MpSqlMapper" …>`
 * 那一行 → `testEP注册生效` 变红（`forLanguage` 回 null），其余前缀断言仍绿；恢复后全绿。
 */
class SqlMapperCommenterTest : BasePlatformTestCase() {

    fun testEP注册生效_MpSqlMapper拿到SqlMapperCommenter() {
        val commenter = LanguageCommenters.INSTANCE.forLanguage(SqlMapperLanguage.INSTANCE)
        assertNotNull(
            "plugin.xml 须注册 <lang.commenter language=\"MpSqlMapper\" …>（否则注入片段 Ctrl+/ 静默无操作）",
            commenter,
        )
        assertSame(
            "注册的实现类须是本插件的 SqlMapperCommenter",
            SqlMapperCommenter::class.java,
            commenter!!.javaClass,
        )
    }

    fun test行注释前缀为双横线加尾空格() {
        val commenter = LanguageCommenters.INSTANCE.forLanguage(SqlMapperLanguage.INSTANCE)!!
        // 尾空格是必须的：本语言没有 codeStyleSettingsProvider → 平台回落默认 CommonCodeStyleSettings，
        // LINE_COMMENT_ADD_SPACE 默认 false（CommentByLineCommentHandler.doCommentLine 不会补空格）
        assertEquals("-- ", commenter.lineCommentPrefix)
    }

    fun test块注释前缀与后缀() {
        val commenter = LanguageCommenters.INSTANCE.forLanguage(SqlMapperLanguage.INSTANCE)!!
        assertEquals("/*", commenter.blockCommentPrefix)
        assertEquals("*/", commenter.blockCommentSuffix)
        assertNull("SQL 块注释不嵌套 → 无「已注释块」写法", commenter.commentedBlockCommentPrefix)
        assertNull("SQL 块注释不嵌套 → 无「已注释块」写法", commenter.commentedBlockCommentSuffix)
    }

    fun test未误注册到别的语言() {
        assertNull(
            "只注册 MpSqlMapper；误注册到其它语言会改变其 Ctrl+/ 行为",
            LanguageCommenters.INSTANCE.forLanguage(PlainTextLanguage.INSTANCE),
        )
        // MySQL 语言（SQL）：平台自带 commenter（行前缀 `# `）——预览/控制台的接管走
        // util/EditorCommentShortcuts 的动作层，本插件不得在 MySQL 上注册（否则污染用户真实
        // MySQL 控制台/文件）。测试环境是否带 database 插件不定 → 条件断言。
        Language.findLanguageByID("MySQL")?.let { mysql ->
            assertFalse(
                "MySQL 语言不得落到本插件 commenter 上",
                LanguageCommenters.INSTANCE.forLanguage(mysql) is SqlMapperCommenter,
            )
        }
    }
}
