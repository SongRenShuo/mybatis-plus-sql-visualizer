package cn.song.mybatisplus.visualizer.reverse

import cn.song.mybatisplus.visualizer.model.Condition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BB-0007 回归用例：`t."signal"`（表别名 + 双引号列名）曾被切成 `t.` + `"signal"`，
 * 列名被当别名吞掉（SELECT），或直接抛「无法识别的子句」（ORDER BY / GROUP BY）。
 *
 * 断言一律写成**正确语义**（修复后应通过）；修复前失败的用例即缺陷证据。
 * 对照组：反引号 `t.`signal``（已有回归，应通过）、`t . "signal"`（点号加空格绕过写法，应通过）。
 */
class SqlTokenizerQuotedColumnTest {

    // ------------------------------------------------------------------
    // 缺陷正文的两个用例（构造器按仓库实际签名 SelectColumn(expr, alias)）
    // ------------------------------------------------------------------

    @Test
    fun `SELECT_双引号列紧跟表别名_不应被当别名吞掉`() {
        val r = SqlReverseParser.INSTANCE.parse("""SELECT t."signal", id FROM user t""")
        assertEquals(listOf(SelectColumn("t.\"signal\"", null), SelectColumn("id", null)), r.selectColumns)
    }

    @Test
    fun `ORDER_BY_双引号列紧跟表别名_不应抛无法识别的子句`() {
        val r = SqlReverseParser.INSTANCE.parse("""SELECT id FROM user t ORDER BY t."signal" DESC""")
        val item = r.orderBy.single()
        assertEquals("t", item.column.tableAlias)
        assertEquals("\"signal\"", item.column.columnName)
        assertFalse(item.asc)
    }

    @Test
    fun `GROUP_BY_双引号列紧跟表别名_不应抛无法识别的子句`() {
        // 用转义写法：raw string 以 `"` 结尾时会与 `"""` 定界符混淆
        val r = SqlReverseParser.INSTANCE.parse("SELECT t.\"signal\" FROM user t GROUP BY t.\"signal\"")
        val col = r.groupBy.single()
        assertEquals("t", col.tableAlias)
        assertEquals("\"signal\"", col.columnName)
    }

    // ------------------------------------------------------------------
    // 生成侧后果：投影曾被写成 `t. AS "signal"`（真实 MP 渲染，非文本匹配）
    // ------------------------------------------------------------------

    @Test
    fun `生成投影_双引号列名不应变成 AS 别名`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("""SELECT t."signal", id FROM user t"""))
        // T-FromAliasResidue（dd210400f）之后生成侧统一剥除主表别名（MP 无法表达表别名），
        // 本用例只钉「双引号列名不被当成 AS 别名」，别名前缀已由那条修复剥掉。
        GeneratedProjectionCompiler.assertProjection(code, "\"signal\",id")
        // 注意别写成 contains("t.")：文件头注释里就有「已剥除 t.」，要看的是 Java 字符串字面量的开头
        assertFalse("生成代码不应带主表别名前缀：\n$code", code.contains("\"t."))
    }

    @Test
    fun `生成排序_双引号列名应按列排序`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("""SELECT id FROM user t ORDER BY t."signal" DESC"""))
        assertTrue("生成代码应含 orderByDesc：\n$code", code.contains("orderByDesc("))
        // 同上：排序列保留双引号列名本身，但主表别名已被 T-FromAliasResidue 剥除。
        assertTrue("排序列应保留双引号列名：\n$code", code.contains(".orderByDesc(\"\\\"signal\\\"\")"))
        assertFalse("排序列不应带主表别名前缀：\n$code", code.contains("\"t."))
    }

    // ------------------------------------------------------------------
    // 对照组 1：反引号写法（已有回归 SqlReverseParserTest.反引号列紧跟表别名_不吞列）——应通过
    // ------------------------------------------------------------------

    @Test
    fun `对照_反引号列紧跟表别名_已正确处理`() {
        val r = SqlReverseParser.INSTANCE.parse("SELECT t.`signal`, id FROM user t")
        assertEquals(listOf(SelectColumn("t.`signal`", null), SelectColumn("id", null)), r.selectColumns)
    }

    @Test
    fun `对照_反引号列_ORDER_BY_已正确处理`() {
        val r = SqlReverseParser.INSTANCE.parse("SELECT id FROM user t ORDER BY t.`signal` DESC")
        val item = r.orderBy.single()
        assertEquals("t", item.column.tableAlias)
        // parseColumnRef 会 trim('`')——反引号被剥掉，双引号则原样保留（两者不对称）
        assertEquals("signal", item.column.columnName)
        assertFalse(item.asc)
    }

    // ------------------------------------------------------------------
    // 对照组 2：绕过写法 `t . "signal"`（点号两侧加空格）——应通过
    // ------------------------------------------------------------------

    @Test
    fun `对照_点号加空格绕过写法_可解析`() {
        val r = SqlReverseParser.INSTANCE.parse("""SELECT t . "signal", id FROM user t""")
        assertEquals(listOf(SelectColumn("t.\"signal\"", null), SelectColumn("id", null)), r.selectColumns)
    }

    @Test
    fun `对照_点号加空格绕过写法_ORDER_BY可解析`() {
        val r = SqlReverseParser.INSTANCE.parse("""SELECT id FROM user t ORDER BY t . "signal" DESC""")
        val item = r.orderBy.single()
        assertEquals("t", item.column.tableAlias)
        assertEquals("\"signal\"", item.column.columnName)
    }

    // ------------------------------------------------------------------
    // 影响面探针：WHERE 里同样的写法是否也坏（还是被 Raw 降级救回）
    // ------------------------------------------------------------------

    @Test
    fun `影响面_WHERE中的双引号列_条件原文不应被截断`() {
        val r = SqlReverseParser.INSTANCE.parse("""SELECT id FROM user t WHERE t."signal" = 1""")
        val cond = r.conditions.single()
        // 无论走 Simple 还是 Raw 降级，条件里都必须保留完整列名
        val text = when (cond) {
            is Condition.Raw -> cond.sqlText
            is Condition.Simple -> "${cond.column.tableAlias}.${cond.column.columnName} ${cond.op} 1"
            else -> cond.toString()
        }
        assertTrue("条件丢失了双引号列名：$text", text.contains("\"signal\""))
    }
}
