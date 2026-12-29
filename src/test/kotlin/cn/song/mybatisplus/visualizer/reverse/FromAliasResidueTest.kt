package cn.song.mybatisplus.visualizer.reverse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-FromAliasResidue（立项册 20261214-0125 §二）表别名残留防御测试。
 *
 * 缺陷：解析侧把 FROM 别名存进 `result.tableAlias`、把列前缀存进 `ColumnRef.tableAlias`，而生成侧
 * 从不渲染主表别名（MP 的 `QueryWrapper` / `LambdaQueryWrapper` 没有表别名 API）⇒ 字符串形态下
 * 列引用原样拼回 `"u.id"`，产物 `SELECT u.id FROM user WHERE (u.id = ?)` 在真库必报
 * `Column "U.ID" not found`，而原 SQL 合法。MCP 入口（`SqlVisualizerReverseSqlTool` 恒传
 * `entity = null`）100% 命中。
 *
 * 本文件按六条把修法钉死：单表语句的列前缀必须剥掉（B1/B3a/B3b）、lambda 形态不受影响（B2，
 * 对照）、副表别名是真 SQL 片段不得剥（B4）、以及剥除要留痕（B5）。
 */
class FromAliasResidueTest {

    /** 主实体映射（id/status 命中，`street` 故意不映射——用于副表列断言）。 */
    private val user = JavaCodeGenerator.EntityTarget(
        "User",
        mapOf("id" to "id", "status" to "status", "name" to "name"),
    )

    // ---------- B0：反向对照——残留形态在真 MP 上确实带表限定（缺陷本身） ----------

    @Test
    fun `B0_残留形态_真MP渲染出表限定列名`() {
        // 手写「修复前产物」形态（不是本仓生成结果）：QueryWrapper 把字符串列名原样拼进 SQL，
        // 于是 `u.id` 一路带到 SELECT 与 WHERE——真库执行时 `Column "U.ID" not found`。
        GeneratedProjectionCompiler.assertProjection(
            "new QueryWrapper<User>().select(\"u.id\").eq(\"u.id\", 1);",
            "u.id",
            "u.id =",
        )
    }

    // ---------- B1：字符串形态（MCP 入口同源）主表别名残留 ----------

    @Test
    fun `B1_字符串形态_主表别名从投影与条件中剥除`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT u.id FROM user u WHERE u.id = 1"))
        assertTrue(code, code.contains(".select(\"id\")"))
        assertTrue(code, code.contains(".eq(\"id\", 1)"))
        assertFalse("主表别名不得残留到生成代码", code.contains("\"u."))
        // 真实 MP 读数：投影与条件段都不再带表限定（残留会渲染成 SELECT u.id FROM user WHERE (u.id = ?)）
        GeneratedProjectionCompiler.assertProjection(code, "id", "id =")
        assertFalse(
            GeneratedProjectionCompiler.sqlSegmentOf(code),
            GeneratedProjectionCompiler.sqlSegmentOf(code).contains("u."),
        )
    }

    // ---------- B2：同一 SQL 的 lambda 形态（有实体）——对照，不受影响 ----------

    @Test
    fun `B2_lambda形态_列归属走SFunction_无别名残留`() {
        val code = JavaCodeGenerator.generate(
            SqlReverseParser.INSTANCE.parse("SELECT u.id FROM user u WHERE u.id = 1"),
            user,
            GeneratedWrapper.LAMBDA,
        )
        assertTrue(code, code.contains(".select(User::getId)"))
        assertTrue(code, code.contains(".eq(User::getId, 1)"))
        assertFalse("lambda 形态不得出现表限定字符串", code.contains("\"u."))
        // 真实 MP 渲染不可得：夹具 User 是裸 POJO、无 TableInfo 注册，LambdaQueryWrapper 运行期抛
        // MybatisPlusException（立项册 §四.2），故本用例只做生成文本断言。
    }

    // ---------- B3a：残留不只在 WHERE——无 WHERE 也残留 ----------

    @Test
    fun `B3a_无WHERE_投影仍剥除主表别名`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT u.id FROM user u"))
        assertTrue(code, code.contains(".select(\"id\")"))
        assertFalse("无 WHERE 形态也不得残留", code.contains("\"u."))
        GeneratedProjectionCompiler.assertProjection(code, "id")
    }

    // ---------- B3b：SQL 本无别名——证明残留来自列引用侧，产物与 B1 逐字相同 ----------

    @Test
    fun `B3b_SQL无别名_产物与B1逐字相同`() {
        val withAlias = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT u.id FROM user u WHERE u.id = 1"))
        val withoutAlias = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT u.id FROM user WHERE u.id = 1"))
        assertEquals(withAlias, withoutAlias)
        GeneratedProjectionCompiler.assertProjection(withoutAlias, "id", "id =")
    }

    // ---------- B4：副表别名不得剥（`a.street` 是真实 SQL 片段） ----------

    @Test
    fun `B4_联表_副表列前缀保留`() {
        val code = JavaCodeGenerator.generate(
            SqlReverseParser.INSTANCE.parse("SELECT a.street FROM user t LEFT JOIN address a ON t.id = a.user_id"),
        )
        assertTrue("副表别名是真实 SQL 片段，剥了就错", code.contains(".select(\"a.street\")"))
        assertTrue(code, code.contains(".leftJoin(\"address a ON t.id = a.user_id\")"))
        // JOIN 形态走 MPJ（MPJQueryWrapper），测试夹具无 MPJ jar，只能做生成文本断言（立项册 §四.1）。
    }

    // ---------- B5：留痕——剥除必须在生成代码里交代 ----------

    @Test
    fun `B5_剥除留痕_生成代码含注意说明`() {
        val code = JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse("SELECT u.id FROM user u WHERE u.id = 1"))
        assertTrue(code, code.contains("// 注意：MP 无法表达表别名，已剥除 u."))
    }
}
