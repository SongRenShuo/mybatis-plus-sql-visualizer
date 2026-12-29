package cn.song.mybatisplus.visualizer.reverse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 星号投影静默丢列（T-SelectStarProjection，立项册 §一，完整档）。
 *
 * 旧行为：`*` 让**整张投影清单**被放弃（selectColumns=null）——
 *  - 非 JOIN：不生成 `.select`，单表等价（无害）；
 *  - JOIN：退化成 `.selectAll(主实体.class)`，**副表列与表达式列整段丢失，warnings 为空，零留痕**。
 *
 * 新行为：`*` 产出可辨识的星号项，与其它列并存；JOIN 分支星号 → `.selectAll(主实体)`，
 * 其余列逐条 `select(...)` 追加；星号降级时补 warning。
 */
class SelectStarProjectionTest {

    private fun joinEntity() = JavaCodeGenerator.EntityTarget(
        "User",
        mapOf("id" to "id", "status" to "status"),
        mapOf(
            "a" to JavaCodeGenerator.EntityTarget(
                "Address",
                mapOf("user_id" to "userId", "street" to "street", "id" to "id"),
            ),
        ),
    )

    // ------------------------------------------------------------------
    // 解析侧：星号是可辨识的投影项，不再放弃整张清单
    // ------------------------------------------------------------------

    @Test
    fun `裸星号_收集为星号项并留痕`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT * FROM user")
        assertEquals(listOf("*"), result.selectColumns!!.map { it.expr })
        assertTrue("星号降级为全列必须留痕：${result.warnings}", result.warnings.any { it.contains("*") })
    }

    @Test
    fun `别名星号_收集为别名星号项`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT t.* FROM user t")
        assertEquals(listOf("t.*"), result.selectColumns!!.map { it.expr })
        assertTrue(result.warnings.any { it.contains("t.*") })
    }

    // ------------------------------------------------------------------
    // 非 JOIN：只有星号时不生成 .select（维持 MP 全列）
    // ------------------------------------------------------------------

    @Test
    fun `裸星号_不生成select`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT * FROM user"))
        assertFalse("星号 → MP 全列，不得生成 .select：\n$code", code.contains(".select("))
        // 真实 MP 读数：无 select 时 getSqlSelect() 为 null（全列语义）
        GeneratedProjectionCompiler.assertNoProjection(code)
    }

    @Test
    fun `别名星号_不生成select`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT t.* FROM user t"))
        assertFalse("别名星号同样等同全列：\n$code", code.contains(".select("))
        // 真实 MP 读数：无 select 时 getSqlSelect() 为 null（全列语义）
        GeneratedProjectionCompiler.assertNoProjection(code)
    }

    @Test
    fun `标量列加星号_仍等同全列不生成select`() {
        // SELECT t.id, t.* ≡ SELECT *（单表），不得收窄成只有 t.id
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT t.id, t.* FROM user t"))
        assertFalse("含星号时不得生成收窄投影：\n$code", code.contains(".select("))
        // 真实 MP 读数：无 select 时 getSqlSelect() 为 null（全列语义）
        GeneratedProjectionCompiler.assertNoProjection(code)
    }

    @Test
    fun `函数内星号_不是星号项_照旧保留`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT COUNT(t.*) AS cnt FROM user t")
        assertEquals(listOf("COUNT(t.*)"), result.selectColumns!!.map { it.expr })
        val code = JavaCodeGenerator.generate(result)
        assertTrue(code, code.contains(".select(\"COUNT(t.*) AS cnt\")"))
        GeneratedProjectionCompiler.assertProjection(code, "COUNT(t.*) AS cnt")
    }

    // ------------------------------------------------------------------
    // JOIN：星号 → selectAll(主实体)，其余列逐条 select 追加（不得丢）
    // ------------------------------------------------------------------

    @Test
    fun `星号加副表列JOIN_副表列必须在`() {
        val sql = "SELECT t.*, a.street FROM user t LEFT JOIN address a ON a.user_id = t.id"
        val result = SqlReverseParser.INSTANCE.parse(sql)

        val lambdaCode = JavaCodeGenerator.generate(result, joinEntity(), GeneratedWrapper.MPJ_LAMBDA)
        assertTrue(lambdaCode, lambdaCode.contains(".selectAll(User.class)"))
        assertTrue("副表列 a.street 不得丢：\n$lambdaCode", lambdaCode.contains(".select(Address::getStreet)"))

        val queryCode = JavaCodeGenerator.generate(result, null, GeneratedWrapper.MPJ_QUERY)
        assertTrue(queryCode, queryCode.contains(".selectAll(User.class)"))
        assertTrue("字符串形态副表列也不得丢：\n$queryCode", queryCode.contains(".select(\"a.street\")"))
    }

    @Test
    fun `星号加聚合列JOIN_聚合列必须在`() {
        val sql = "SELECT t.*, COUNT(a.id) AS cnt FROM user t LEFT JOIN address a ON a.user_id = t.id GROUP BY t.id"
        val result = SqlReverseParser.INSTANCE.parse(sql)

        val code = JavaCodeGenerator.generate(result, joinEntity(), GeneratedWrapper.MPJ_LAMBDA)
        assertTrue(code, code.contains(".selectAll(User.class)"))
        assertTrue("聚合列 cnt 不得丢：\n$code", code.contains(".select(\"COUNT(a.id) AS cnt\")"))
        assertTrue(code, code.contains(".groupBy(User::getId)"))
    }

    @Test
    fun `纯星号JOIN_只有selectAll`() {
        val sql = "SELECT t.* FROM user t LEFT JOIN address a ON a.user_id = t.id"
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse(sql), joinEntity(), GeneratedWrapper.MPJ_LAMBDA)
        assertTrue(code, code.contains(".selectAll(User.class)"))
        assertFalse("纯星号不得凭空追加 select：\n$code", code.contains(".select(User::"))
    }

    // ------------------------------------------------------------------
    // 对照：无星号时单列投影不得回退成全列
    // ------------------------------------------------------------------

    @Test
    fun `对照_副表单列JOIN不回退`() {
        val sql = "SELECT a.street FROM user t LEFT JOIN address a ON a.user_id = t.id"
        val result = SqlReverseParser.INSTANCE.parse(sql)
        assertEquals(listOf("a.street"), result.selectColumns!!.map { it.expr })

        val code = JavaCodeGenerator.generate(result, joinEntity(), GeneratedWrapper.MPJ_LAMBDA)
        assertFalse("无星号不得回退 selectAll：\n$code", code.contains(".selectAll("))
        assertTrue(code, code.contains(".select(Address::getStreet)"))
    }

    @Test
    fun `对照_副表单列单表不回退`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT id FROM user"))
        assertTrue(code, code.contains(".select(\"id\")"))
        GeneratedProjectionCompiler.assertProjection(code, "id")
    }
}
