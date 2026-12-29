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
    private fun quoteOf(text: String, baseIndent: String = ""): String {
        val action = FormatSourceSqlAction::class.java
            .getDeclaredMethod("quote", String::class.java, String::class.java)
        action.isAccessible = true
        return action.invoke(FormatSourceSqlAction(), text, baseIndent) as String
    }

    @Test
    fun `自证_quote单行文本_双引号转义`() {
        assertEquals("\"SELECT a FROM t\"", quoteOf("SELECT a FROM t"))
        assertEquals("\"a \\\"quoted\\\" b\"", quoteOf("a \"quoted\" b"))
        // 反斜杠必须转义：`LIKE '%\_%'` 原样写进字面量会变成非法转义
        assertEquals("\"LIKE '%\\\\_%'\"", quoteOf("LIKE '%\\_%'"))
    }

    @Test
    fun `自证_quote含换行_走文本块形态`() {
        val out = quoteOf("SELECT\n  a")
        assertTrue("应走 text block：$out", out.startsWith("\"\"\""))
        assertTrue(out.contains("SELECT"))
    }

    /**
     * text block 的三条取值保真红线（真机/平台面必红探针）：
     * ① 反斜杠转义（text block 同样处理转义序列，`\_` 会编译失败）；
     * ② 每行 + 闭合定界符都加同一基线缩进（incidental indentation 剥掉后取值不变）；
     * ③ 闭合定界符所在行参与最小缩进计算——只缩内容行会让首行被削掉基线。
     */
    @Test
    fun `自证_quote文本块_反斜杠转义与缩进基线`() {
        val out = quoteOf("SELECT a\nFROM t\nWHERE x LIKE '%\\_%'", "    ")
        assertEquals(
            "\"\"\"\n    SELECT a\n    FROM t\n    WHERE x LIKE '%\\\\_%'\\\n    \"\"\"",
            out,
        )
        // 每行（含闭合定界符）都带基线 → 剥 incidental indentation 后取值等于原文
        val lines = out.lines()
        assertEquals("\"\"\"", lines.first())
        assertEquals("    \"\"\"", lines.last())
        assertTrue("内容行带基线：${lines[1]}", lines[1].startsWith("    SELECT"))
        // ③ 末行续行符：闭合定界符前的换行不得变成 SQL 尾部的 \n
        assertTrue("末行应带续行符：${lines[3]}", lines[3].endsWith("\\"))
    }
}
