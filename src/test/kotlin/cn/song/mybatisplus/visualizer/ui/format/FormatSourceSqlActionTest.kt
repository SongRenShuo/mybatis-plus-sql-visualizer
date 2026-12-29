package cn.song.mybatisplus.visualizer.ui.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FormatSourceSqlAction 纯逻辑面测试（FR-0068）：不依赖平台的判定函数直测。
 *
 * 平台侧判定（PSI 光标上爬）走真机验收（计划册 §4 读数 5 的口径——全量交 CI）；
 * 本类钉住不依赖平台的常量面与写回文本形态（quote 的两种形态）。
 */
class FormatSourceSqlActionTest {

    @Test
    fun `自证_可格式化XML标签集覆盖截图两形态`() {
        // 截图 2：语句标签 + <sql> 片段都要在集合内
        for (tag in listOf("select", "insert", "update", "delete", "sql")) {
            assertTrue("缺 $tag", tag in FormatSourceSqlAction.FORMATABLE_XML_TAGS)
        }
        // 动态标签本体（<if> 等）不是格式化目标——骨架保持是内核的事
        assertFalse("if" in FormatSourceSqlAction.FORMATABLE_XML_TAGS)
    }

    /** 反射调用 quote（private，实例方法）：FormatSourceSqlAction 是普通 AnAction 子类，new 一个即可。 */
    private fun quoteOf(text: String): String {
        val action = FormatSourceSqlAction::class.java.getDeclaredMethod("quote", String::class.java)
        action.isAccessible = true
        return action.invoke(FormatSourceSqlAction(), text) as String
    }

    @Test
    fun `自证_quote单行文本_双引号转义`() {
        assertEquals("\"SELECT a FROM t\"", quoteOf("SELECT a FROM t"))
        assertEquals("\"a \\\"quoted\\\" b\"", quoteOf("a \"quoted\" b"))
    }

    @Test
    fun `自证_quote含换行_走文本块形态`() {
        val out = quoteOf("SELECT\n  a")
        assertTrue("应走 text block：$out", out.startsWith("\"\"\""))
        assertTrue(out.contains("SELECT"))
    }
}
