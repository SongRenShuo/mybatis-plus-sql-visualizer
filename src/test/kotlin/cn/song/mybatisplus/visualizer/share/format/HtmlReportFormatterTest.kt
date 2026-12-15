package cn.song.mybatisplus.visualizer.share.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HTML 报告格式化器单元测试（F-8 Phase B）。
 */
class HtmlReportFormatterTest {

    @Test
    fun `format_生成完整HTML结构`() {
        val sql = "SELECT id FROM user"
        val html = HtmlReportFormatter.format(
            sql = sql,
            tableName = "user",
            dialect = "MySQL",
        )
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("</html>"))
        // SQL 被 span 包裹，验证去除标签后包含原文
        val stripped = html.replace(Regex("<[^>]*>"), "")
        assertTrue(stripped.contains(sql))
        assertTrue(stripped.contains("MySQL"))
        assertTrue(stripped.contains("user"))
    }

    @Test
    fun `format_关键字高亮标签存在`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT id FROM user WHERE name = 'tom'",
            tableName = "user",
            dialect = "MySQL",
        )
        // 关键字 SELECT / FROM / WHERE 应有 kw 类
        assertTrue(html.contains("class=\"kw\""))
        // 字符串 'tom' 应有 str 类
        assertTrue(html.contains("class=\"str\""))
        // 表名 user 应有 tbl 类
        assertTrue(html.contains("class=\"tbl\""))
    }

    @Test
    fun `format_参数对照表_有参数时生成`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT id FROM user WHERE name = ? AND age = ?",
            sources = listOf("name", "age"),
            paramValues = mapOf("name" to "tom", "age" to "25"),
            tableName = "user",
        )
        assertTrue(html.contains("Parameters"))
        assertTrue(html.contains("name"))
        assertTrue(html.contains("tom"))
        assertTrue(html.contains("age"))
        assertTrue(html.contains("25"))
    }

    @Test
    fun `format_参数对照表_无参数时省略`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT id FROM user",
            sources = emptyList(),
            paramValues = emptyMap(),
            tableName = "user",
        )
        assertFalse(html.contains("Parameters"))
    }

    @Test
    fun `format_HTML特殊字符_正确转义`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT id FROM user WHERE name = '<script>'",
            tableName = "user",
        )
        // < 应转义为 &lt;
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;"))
    }

    @Test
    fun `format_null表名和dialect_省略对应元信息`() {
        val sql = "SELECT id FROM user"
        val html = HtmlReportFormatter.format(
            sql = sql,
            tableName = null,
            dialect = null,
        )
        assertTrue(html.contains("<!DOCTYPE html>"))
        val stripped = html.replace(Regex("<[^>]*>"), "")
        assertTrue(stripped.contains(sql))
    }

    @Test
    fun `format_注释高亮_cmt类存在`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT id FROM user -- get all",
            tableName = "user",
        )
        assertTrue(html.contains("class=\"cmt\""))
    }

    // ==================== SEC-03：元信息与参数来源转义 ====================

    @Test
    fun `SEC03_tableName注入script标签_输出无未转义标签`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT 1",
            tableName = "<script>alert(1)</script>",
        )
        assertFalse("输出不得包含未转义的 <script>", html.contains("<script>"))
        assertFalse("输出不得包含未转义的 </script>", html.contains("</script>"))
        assertTrue("应转义为实体", html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
    }

    @Test
    fun `SEC03_dialect注入img_onerror_输出无未转义标签`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT 1",
            dialect = "<img src=x onerror=alert(1)>",
        )
        assertFalse("输出不得包含未转义的 <img", html.contains("<img"))
        assertTrue("应转义为实体", html.contains("&lt;img src=x onerror=alert(1)&gt;"))
    }

    @Test
    fun `SEC03_参数来源注入script与事件属性_输出无未转义标签`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT id FROM user WHERE name = ? AND age = ?",
            sources = listOf(
                "<script>alert(1)</script>",
                "<img src=x onerror=alert(1)>",
            ),
            paramValues = mapOf(
                "<script>alert(1)</script>" to "tom",
                "<img src=x onerror=alert(1)>" to "25",
            ),
        )
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("</script>"))
        assertFalse(html.contains("<img"))
        // 来源与值都应转义
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"))
    }

    @Test
    fun `SEC03_tableName与dialect含引号_正确转义`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT 1",
            tableName = "\"><script>alert('x')</script>",
            dialect = "MySQL'drop\"",
        )
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("</script>"))
        // 双引号转义后不得提前闭合属性/标签
        assertTrue(html.contains("&quot;&gt;&lt;script&gt;"))
        assertTrue(html.contains("alert(&#39;x&#39;)"))
        assertTrue(html.contains("MySQL&#39;drop&quot;"))
    }

    @Test
    fun `SEC03_参数值含引号与尖括号_行为不变仍转义`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT id FROM user WHERE name = ?",
            sources = listOf("name"),
            paramValues = mapOf("name" to "<b>\"tom's\"</b>"),
        )
        // 既有行为：参数值走转义，不回归
        assertTrue(html.contains("&lt;b&gt;&quot;tom&#39;s&quot;&lt;/b&gt;"))
        // 页面模板本身带 <b>（元信息），故断言未转义的注入原文整体不出现
        assertFalse(html.contains("<b>\"tom's\"</b>"))
    }

    @Test
    fun `SEC03_SQL主体含script_高亮转义行为不变`() {
        val sql = "SELECT '<script>alert(1)</script>' FROM t"
        val html = HtmlReportFormatter.format(sql = sql)
        // SQL 主体走 highlightSql 的既有转义链路：不得出现未转义标签
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        // 高亮标签仍在（字符串字面量有 str 类）
        assertTrue(html.contains("class=\"str\""))
    }

    @Test
    fun `SEC03_正常表名方言_原样输出不误伤`() {
        val html = HtmlReportFormatter.format(
            sql = "SELECT 1",
            tableName = "t_user_order",
            dialect = "PostgreSQL",
        )
        assertTrue(html.contains("Table: <b>t_user_order</b>"))
        assertTrue(html.contains("Dialect: <b>PostgreSQL</b>"))
    }
}
