package cn.song.mybatisplus.visualizer.reverse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DISTINCT 丢失（T-DistinctStar）—— 两条既有缺陷：
 *  1. 非 JOIN 分支的 `if (result.distinct)` 被包在 `if (selectColumns != null && isNotEmpty)` 内
 *     ⇒ 投影清单为 null（星号/整表）或过滤后为空（如 serialVersionUID）时 DISTINCT 被吞；
 *  2. JOIN 分支整段没有 `result.distinct` 渲染 ⇒ 即使投影清单完整（`SELECT DISTINCT t.id, a.street … JOIN`）
 *     也不生成 DISTINCT。
 *
 * 另附：实体形态的「整条查询已回落字符串 Wrapper，保留全部投影及别名」在投影为空时是**误导**留痕。
 */
class DistinctProjectionTest {

    /** 主表 user（别名 t）+ 副表 address（别名 a）的实体上下文。 */
    private fun joinEntity() = JavaCodeGenerator.EntityTarget(
        className = "User",
        columnToField = mapOf("id" to "id", "status" to "status"),
        subEntities = mapOf(
            "a" to JavaCodeGenerator.EntityTarget(
                className = "Address",
                columnToField = mapOf("user_id" to "userId", "street" to "street"),
            ),
        ),
    )

    private fun plainEntity() = JavaCodeGenerator.EntityTarget(
        className = "User",
        columnToField = mapOf("id" to "id", "status" to "status", "name" to "name"),
    )

    // ------------------------------------------------------------------
    // 非 JOIN：DISTINCT 不再依赖投影清单是否为空
    // ------------------------------------------------------------------

    @Test
    fun `DISTINCT星号_保留DISTINCT语义`() {
        val result = SqlReverseParser.parse("SELECT DISTINCT * FROM user")
        assertTrue("解析侧 DISTINCT 必须建模", result.distinct)

        val code = JavaCodeGenerator.generate(result)
        assertTrue("投影清单为空也必须渲染 DISTINCT：\n$code", code.contains(".select(\"DISTINCT *\")"))
        GeneratedProjectionCompiler.assertProjection(code, "DISTINCT *")
    }

    @Test
    fun `DISTINCT标量列_对照必须保留`() {
        val result = SqlReverseParser.parse("SELECT DISTINCT id FROM user")
        assertTrue(result.distinct)

        val code = JavaCodeGenerator.generate(result)
        assertTrue(code, code.contains(".select(\"DISTINCT id\")"))
        GeneratedProjectionCompiler.assertProjection(code, "DISTINCT id")
    }

    @Test
    fun `DISTINCT裸括号表达式_保留DISTINCT语义`() {
        val result = SqlReverseParser.parse("SELECT DISTINCT (id + 1) FROM user")
        assertTrue(result.distinct)

        val code = JavaCodeGenerator.generate(result)
        assertTrue(code, code.contains(".select(\"DISTINCT (id + 1)\")"))
        GeneratedProjectionCompiler.assertProjection(code, "DISTINCT (id + 1)")
    }

    @Test
    fun `DISTINCT被过滤列_投影为空也保留DISTINCT`() {
        // serialVersionUID 被 filterNot 剔除（根因在别的车道）——本单只保证 DISTINCT 不被吞
        val result = SqlReverseParser.parse("SELECT DISTINCT serialVersionUID FROM user")
        assertTrue(result.distinct)

        val code = JavaCodeGenerator.generate(result)
        // C3 落地后，注释里会合法地出现列名（「列 serialVersionUID 不是数据库列，已从投影中移除」）；
        // 这里只钉「不得作为列引用出现」，故先剔掉注释行再断言。
        val codeWithoutComments = code.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        assertFalse("不得把 serialVersionUID 渲染成列引用：\n$code", codeWithoutComments.contains("serialVersionUID"))
        assertTrue("投影过滤为空也必须渲染 DISTINCT：\n$code", code.contains(".select(\"DISTINCT *\")"))
        GeneratedProjectionCompiler.assertProjection(code, "DISTINCT *")
    }

    // ------------------------------------------------------------------
    // JOIN：整段缺失 DISTINCT 渲染（清单完整也必须保留）
    // ------------------------------------------------------------------

    @Test
    fun `DISTINCT星号JOIN_保留DISTINCT语义`() {
        val sql = "SELECT DISTINCT t.*, a.street FROM user t LEFT JOIN address a ON a.user_id = t.id"
        val result = SqlReverseParser.parse(sql)
        assertTrue(result.distinct)

        val lambdaCode = JavaCodeGenerator.generate(result, joinEntity(), GeneratedWrapper.MPJ_LAMBDA)
        assertTrue("JOIN 分支必须渲染 DISTINCT：\n$lambdaCode", lambdaCode.contains(".distinct()"))

        val queryCode = JavaCodeGenerator.generate(result, null, GeneratedWrapper.MPJ_QUERY)
        assertTrue("MPJQueryWrapper 形态也必须渲染 DISTINCT：\n$queryCode", queryCode.contains(".distinct()"))
    }

    @Test
    fun `DISTINCT完整投影JOIN_清单完整也必须保留DISTINCT`() {
        val sql = "SELECT DISTINCT t.id, a.street FROM user t LEFT JOIN address a ON a.user_id = t.id"
        val result = SqlReverseParser.parse(sql)
        assertTrue(result.distinct)

        val lambdaCode = JavaCodeGenerator.generate(result, joinEntity(), GeneratedWrapper.MPJ_LAMBDA)
        assertTrue("投影清单完整时更不得丢 DISTINCT：\n$lambdaCode", lambdaCode.contains(".distinct()"))
        assertTrue(lambdaCode, lambdaCode.contains(".select(User::getId)"))
        assertTrue(lambdaCode, lambdaCode.contains(".select(Address::getStreet)"))

        val queryCode = JavaCodeGenerator.generate(result, null, GeneratedWrapper.MPJ_QUERY)
        assertTrue(queryCode, queryCode.contains(".distinct()"))
    }

    @Test
    fun `非DISTINCT的JOIN_不得凭空渲染distinct`() {
        val sql = "SELECT t.id, a.street FROM user t LEFT JOIN address a ON a.user_id = t.id"
        val code = JavaCodeGenerator.generate(SqlReverseParser.parse(sql), joinEntity(), GeneratedWrapper.MPJ_LAMBDA)
        assertFalse("原 SQL 无 DISTINCT，不得凭空添加：\n$code", code.contains(".distinct()"))
    }

    // ------------------------------------------------------------------
    // 留痕：投影为空时不得宣称「保留全部投影及别名」
    // ------------------------------------------------------------------

    @Test
    fun `实体形态投影为空_留痕如实描述而非宣称保留全部投影`() {
        val code = JavaCodeGenerator.generate(
            SqlReverseParser.parse("SELECT DISTINCT * FROM user"), plainEntity(), GeneratedWrapper.LAMBDA,
        )
        assertTrue("必须留痕说明已回落字符串 Wrapper：\n$code", code.contains("已回落字符串 Wrapper"))
        assertTrue("必须说明 DISTINCT 由 DISTINCT * 承载：\n$code", code.contains("DISTINCT *"))
        assertFalse("投影为空时「保留全部投影及别名」是误导：\n$code", code.contains("保留全部投影及别名"))
        assertTrue(code, code.contains(".select(\"DISTINCT *\")"))
    }

    @Test
    fun `实体形态投影非空_留痕仍说明保留投影`() {
        val code = JavaCodeGenerator.generate(
            SqlReverseParser.parse("SELECT DISTINCT status, id FROM user"), plainEntity(), GeneratedWrapper.LAMBDA,
        )
        assertTrue(code, code.contains("已回落字符串 Wrapper"))
        assertTrue(code, code.contains("保留全部投影及别名"))
        assertTrue(code, code.contains(".select(\"DISTINCT status, id\")"))
    }
}
