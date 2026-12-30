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
    private fun quoteOf(text: String, baseIndent: String = "", textBlock: Boolean = false): String {
        val action = FormatSourceSqlAction::class.java
            .getDeclaredMethod(
                "quote",
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType,
            )
        action.isAccessible = true
        return action.invoke(FormatSourceSqlAction(), text, baseIndent, textBlock) as String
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
        val out = quoteOf("SELECT\n  a", textBlock = true)
        assertTrue("原字面量是 text block 时应维持 text block：$out", out.startsWith("\"\"\""))
        assertTrue(out.contains("SELECT"))
    }

    /**
     * FR-0068 缺陷修复（2026-12-30 用户报障）：**普通字符串字面量不得被写成 text block**。
     *
     * 用户项目是 JDK 1.8，`"""…"""` 要 15+ 才编得过——写回形态必须跟随原首段字面量的形态。
     * 多行 SQL 走「每行一个 `"…\n"` 再 `+` 串接」，JDK 8 合法。
     */
    @Test
    fun `自证_quote普通字符串含换行_不产出文本块定界符`() {
        val out = quoteOf("SELECT a\nFROM t", textBlock = false)
        assertFalse("普通字符串路径绝不得产出 text block 定界符：$out", out.contains("\"\"\""))
        assertEquals("\"SELECT a\\n\" +\n        \"FROM t\"", out)
    }

    /** 普通字符串多行的取值保真：末尾换行、反斜杠、双引号三类都不得走样。 */
    @Test
    fun `自证_quote普通字符串多行_换行与转义保真`() {
        // 原文本以换行结尾 → 末行也要带 `\n`，不能丢
        assertEquals(
            "\"SELECT a\\n\" +\n        \"FROM t\\n\"",
            quoteOf("SELECT a\nFROM t\n", textBlock = false),
        )
        // 反斜杠先转、再转双引号；续行缩进取 baseIndent + 8 空格（纯排版不进取值）
        assertEquals(
            "\"a\\\\b\\n\" +\n            \"c\\\"d\"",
            quoteOf("a\\b\nc\"d", "    ", textBlock = false),
        )
    }

    /** 形态由原首段字面量决定：同一条多行 SQL，两条路径产出形态不同、取值相同。 */
    @Test
    fun `自证_quote形态跟随原字面量_textBlock与普通串互不串味`() {
        val sql = "SELECT a\nFROM t"
        assertTrue("text block 源 → text block", quoteOf(sql, textBlock = true).startsWith("\"\"\""))
        assertFalse("普通串源 → 不得产出 text block", quoteOf(sql, textBlock = false).contains("\"\"\""))
        // 原 text block 但产物单行 → 回落普通单行串（既有行为，JDK 15+ 同样合法）
        assertEquals("\"SELECT a\"", quoteOf("SELECT a", textBlock = true))
    }

    /**
     * text block 的三条取值保真红线（真机/平台面必红探针）：
     * ① 反斜杠转义（text block 同样处理转义序列，`\_` 会编译失败）；
     * ② 每行 + 闭合定界符都加同一基线缩进（incidental indentation 剥掉后取值不变）；
     * ③ 闭合定界符所在行参与最小缩进计算——只缩内容行会让首行被削掉基线。
     */
    @Test
    fun `自证_quote文本块_反斜杠转义与缩进基线`() {
        val out = quoteOf("SELECT a\nFROM t\nWHERE x LIKE '%\\_%'", "    ", textBlock = true)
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
