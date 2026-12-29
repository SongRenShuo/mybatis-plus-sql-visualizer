package cn.song.mybatisplus.visualizer.reverse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 裸括号表达式列（T-ExpressionColumn）—— `SELECT (id + 1) FROM user` 这类列首 token 为 `(`
 * 的投影，曾经被 `parseSelectColumns` 置 `anyComplex` ⇒ `selectColumns = null` ⇒ 生成器不吐
 * `.select`，用户要 `id + 1` 却拿到全列；混排时连标量列、`AS` 别名一起丢。
 *
 * 现在：裸括号表达式收集为**表达式列**（字符串形态原文），与其它列并存，不再触发整表放弃。
 *
 * 注意：`id + 1` / `id * 2` / `||` / `CASE WHEN` / `-id` 这类**无括号**表达式目前仍是可见
 * parse 错误（另一类问题），本测试类只覆盖裸括号形态，不覆盖它们。
 */
class ExpressionColumnTest {

    // ------------------------------------------------------------------
    // 解析侧：表达式列必须被收集，而不是整张清单放弃
    // ------------------------------------------------------------------

    @Test
    fun `裸括号表达式_收集为表达式列`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT (id + 1) FROM user")
        val columns = result.selectColumns
        assertNotNull("裸括号表达式不得让整张清单被放弃（selectColumns 不得为 null）", columns)
        assertEquals(1, columns!!.size)
        assertEquals("(id + 1)", columns[0].expr)
        assertNull(columns[0].alias)
    }

    @Test
    fun `裸括号表达式带AS别名_表达式与别名都保留`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT (id + 1) AS next_id FROM user")
        val columns = result.selectColumns
        assertNotNull("别名不得让整张清单被放弃", columns)
        assertEquals(1, columns!!.size)
        assertEquals("(id + 1)", columns[0].expr)
        assertEquals("next_id", columns[0].alias)
    }

    @Test
    fun `裸括号表达式与标量列混排_两列都在`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT id, (id + 1) FROM user")
        val columns = result.selectColumns
        assertNotNull("混排不得让整张清单被放弃", columns)
        assertEquals("标量列 id 不得被表达式列连坐丢弃", 2, columns!!.size)
        assertEquals("id", columns[0].expr)
        assertEquals("(id + 1)", columns[1].expr)
    }

    // ------------------------------------------------------------------
    // 生成侧：表达式列渲染为字符串投影（真实 MP 渲染读数）
    // ------------------------------------------------------------------

    @Test
    fun `裸括号表达式_生成select字符串投影`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT (id + 1) FROM user"))
        assertTrue(code, code.contains(".select(\"(id + 1)\")"))
        GeneratedProjectionCompiler.assertProjection(code, "(id + 1)")
    }

    @Test
    fun `裸括号表达式带AS别名_生成select含别名`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT (id + 1) AS next_id FROM user"))
        assertTrue(code, code.contains(".select(\"(id + 1) AS next_id\")"))
        GeneratedProjectionCompiler.assertProjection(code, "(id + 1) AS next_id")
    }

    @Test
    fun `裸括号表达式与标量列混排_生成两列投影`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT id, (id + 1) FROM user"))
        assertTrue(code, code.contains(".select(\"id\", \"(id + 1)\")"))
        GeneratedProjectionCompiler.assertProjection(code, "id,(id + 1)")
    }

    @Test
    fun `裸括号表达式_有实体也回落字符串投影`() {
        // 表达式列无法 lambda 引用 ⇒ 整链回落字符串 Wrapper（needsStringProjection）
        val entity = JavaCodeGenerator.EntityTarget("User", mapOf("id" to "id"))
        val code = JavaCodeGenerator.generate(
            SqlReverseParser.INSTANCE.parse("SELECT (id + 1) FROM user"), entity, GeneratedWrapper.LAMBDA,
        )
        assertTrue(code, code.contains("new QueryWrapper<User>()"))
        assertTrue(code, code.contains(".select(\"(id + 1)\")"))
        GeneratedProjectionCompiler.assertProjection(code, "(id + 1)")
    }

    // ------------------------------------------------------------------
    // 对照：函数/聚合列与普通标量列不受影响（本就保留，防回归）
    // ------------------------------------------------------------------

    @Test
    fun `对照_函数聚合列仍保留`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT COUNT(*) AS cnt FROM user")
        assertEquals(listOf("COUNT(*)"), result.selectColumns!!.map { it.expr })
        assertEquals(listOf("cnt"), result.selectColumns!!.map { it.alias })

        val code = JavaCodeGenerator.generate(result)
        assertTrue(code, code.contains(".select(\"COUNT(*) AS cnt\")"))
        GeneratedProjectionCompiler.assertProjection(code, "COUNT(*) AS cnt")
    }

    @Test
    fun `对照_普通标量列仍保留`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT id FROM user")
        assertEquals(listOf("id"), result.selectColumns!!.map { it.expr })

        val code = JavaCodeGenerator.generate(result)
        assertTrue(code, code.contains(".select(\"id\")"))
        GeneratedProjectionCompiler.assertProjection(code, "id")
    }

    // ------------------------------------------------------------------
    // 边界：无括号表达式仍必须是可见报错（不在本单修复范围）
    // ------------------------------------------------------------------

    @Test
    fun `无括号算术表达式_仍报错不静默`() {
        val failure = try {
            SqlReverseParser.INSTANCE.parse("SELECT id + 1 FROM user")
            null
        } catch (e: SqlReverseException) {
            e
        }
        assertNotNull("`id + 1` 属另一类问题（可见 parse 错误），本单不得顺手改掉", failure)
    }
}
