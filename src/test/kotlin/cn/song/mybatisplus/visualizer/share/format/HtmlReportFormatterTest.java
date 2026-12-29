package cn.song.mybatisplus.visualizer.share.format;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

import java.util.List;
import java.util.Map;

/**
 * HTML 报告格式化器单元测试（F-8 Phase B）。
 */
public class HtmlReportFormatterTest {

    @Test
    public void format_生成完整HTML结构() throws Exception {
        String sql = "SELECT id FROM user";
        String html = HtmlReportFormatter.INSTANCE.format(sql, List.of(), Map.of(), "user", "MySQL");
        assertTrue(html.contains("<!DOCTYPE html>"));
        assertTrue(html.contains("</html>"));
        // SQL 被 span 包裹，验证去除标签后包含原文
        String stripped = html.replaceAll("<[^>]*>", "");
        assertTrue(stripped.contains(sql));
        assertTrue(stripped.contains("MySQL"));
        assertTrue(stripped.contains("user"));
    }

    @Test
    public void format_关键字高亮标签存在() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format("SELECT id FROM user WHERE name = 'tom'",
                List.of(), Map.of(), "user", "MySQL");
        // 关键字 SELECT / FROM / WHERE 应有 kw 类
        assertTrue(html.contains("class=\"kw\""));
        // 字符串 'tom' 应有 str 类
        assertTrue(html.contains("class=\"str\""));
        // 表名 user 应有 tbl 类
        assertTrue(html.contains("class=\"tbl\""));
    }

    @Test
    public void format_参数对照表_有参数时生成() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format(
                "SELECT id FROM user WHERE name = ? AND age = ?",
                List.of("name", "age"), Map.of("name", "tom", "age", "25"), "user", null);
        assertTrue(html.contains("Parameters"));
        assertTrue(html.contains("name"));
        assertTrue(html.contains("tom"));
        assertTrue(html.contains("age"));
        assertTrue(html.contains("25"));
    }

    @Test
    public void format_参数对照表_无参数时省略() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format("SELECT id FROM user",
                List.of(), Map.of(), "user", null);
        assertFalse(html.contains("Parameters"));
    }

    @Test
    public void format_HTML特殊字符_正确转义() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format("SELECT id FROM user WHERE name = '<script>'",
                List.of(), Map.of(), "user", null);
        // < 应转义为 &lt;
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
    }

    @Test
    public void format_null表名和dialect_省略对应元信息() throws Exception {
        String sql = "SELECT id FROM user";
        String html = HtmlReportFormatter.INSTANCE.format(sql, List.of(), Map.of(), null, null);
        assertTrue(html.contains("<!DOCTYPE html>"));
        String stripped = html.replaceAll("<[^>]*>", "");
        assertTrue(stripped.contains(sql));
    }

    @Test
    public void format_注释高亮_cmt类存在() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format("SELECT id FROM user -- get all",
                List.of(), Map.of(), "user", null);
        assertTrue(html.contains("class=\"cmt\""));
    }

    // ==================== SEC-03：元信息与参数来源转义 ====================

    @Test
    public void SEC03_tableName注入script标签_输出无未转义标签() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format(
                "SELECT 1", List.of(), Map.of(), "<script>alert(1)</script>", null);
        assertFalse("输出不得包含未转义的 <script>", html.contains("<script>"));
        assertFalse("输出不得包含未转义的 </script>", html.contains("</script>"));
        assertTrue("应转义为实体", html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
    }

    @Test
    public void SEC03_dialect注入img_onerror_输出无未转义标签() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format(
                "SELECT 1", List.of(), Map.of(), null, "<img src=x onerror=alert(1)>");
        assertFalse("输出不得包含未转义的 <img", html.contains("<img"));
        assertTrue("应转义为实体", html.contains("&lt;img src=x onerror=alert(1)&gt;"));
    }

    @Test
    public void SEC03_参数来源注入script与事件属性_输出无未转义标签() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format(
                "SELECT id FROM user WHERE name = ? AND age = ?",
                List.of(
                        "<script>alert(1)</script>",
                        "<img src=x onerror=alert(1)>"),
                Map.of(
                        "<script>alert(1)</script>", "tom",
                        "<img src=x onerror=alert(1)>", "25"),
                null, null);
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("</script>"));
        assertFalse(html.contains("<img"));
        // 来源与值都应转义
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"));
    }

    @Test
    public void SEC03_tableName与dialect含引号_正确转义() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format(
                "SELECT 1", List.of(), Map.of(),
                "\"><script>alert('x')</script>", "MySQL'drop\"");
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("</script>"));
        // 双引号转义后不得提前闭合属性/标签
        assertTrue(html.contains("&quot;&gt;&lt;script&gt;"));
        assertTrue(html.contains("alert(&#39;x&#39;)"));
        assertTrue(html.contains("MySQL&#39;drop&quot;"));
    }

    @Test
    public void SEC03_参数值含引号与尖括号_行为不变仍转义() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format(
                "SELECT id FROM user WHERE name = ?",
                List.of("name"),
                Map.of("name", "<b>\"tom's\"</b>"),
                null, null);
        // 既有行为：参数值走转义，不回归
        assertTrue(html.contains("&lt;b&gt;&quot;tom&#39;s&quot;&lt;/b&gt;"));
        // 页面模板本身带 <b>（元信息），故断言未转义的注入原文整体不出现
        assertFalse(html.contains("<b>\"tom's\"</b>"));
    }

    @Test
    public void SEC03_SQL主体含script_高亮转义行为不变() throws Exception {
        String sql = "SELECT '<script>alert(1)</script>' FROM t";
        String html = HtmlReportFormatter.INSTANCE.format(sql, List.of(), Map.of(), null, null);
        // SQL 主体走 highlightSql 的既有转义链路：不得出现未转义标签
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        // 高亮标签仍在（字符串字面量有 str 类）
        assertTrue(html.contains("class=\"str\""));
    }

    @Test
    public void SEC03_正常表名方言_原样输出不误伤() throws Exception {
        String html = HtmlReportFormatter.INSTANCE.format(
                "SELECT 1", List.of(), Map.of(), "t_user_order", "PostgreSQL");
        assertTrue(html.contains("Table: <b>t_user_order</b>"));
        assertTrue(html.contains("Dialect: <b>PostgreSQL</b>"));
    }
}
