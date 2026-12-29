package cn.song.mybatisplus.visualizer.reverse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BB-0008 独立核实用例：HAVING 条件经 `renderHavingText` 渲染成 `having("...")` 时，
 * `Condition.Group` 固定用 `" AND "` 拼接、既不读 `connector` 也不读 `negated`，
 * 导致 OR 变 AND、NOT 整个丢失，查询结果与原 SQL 不一致。
 *
 * 断言走「SQL → 反解 → 生成 Java → 真实 MP 渲染 → 连接词签名」闭环
 * （[GeneratedProjectionCompiler.sqlSegmentOf] / [GeneratedProjectionCompiler.connectorSignature]），
 * 不以生成代码文本匹配替代语义验证。表名用 `user`（编译夹具只有 User/Member/UiProbe 实体类）。
 */
class JavaCodeGeneratorHavingGroupTest {

    private fun generatedSegment(sql: String): String =
        GeneratedProjectionCompiler.sqlSegmentOf(JavaCodeGenerator.generate(SqlReverseParser.INSTANCE.parse(sql)))

    private fun signature(sql: String): List<String> =
        GeneratedProjectionCompiler.connectorSignature(generatedSegment(sql))

    // ------------------------------------------------------------------
    // 报告正文的三个症状
    // ------------------------------------------------------------------

    @Test
    fun `HAVING_OR_应保留OR而非写成AND`() {
        val sql = "SELECT region FROM user GROUP BY region HAVING SUM(amount) >= 100 OR COUNT(*) >= 3 ORDER BY region"
        val seg = generatedSegment(sql)
        assertTrue("HAVING 段丢了 OR：$seg", seg.contains(" OR "))
        assertEquals(listOf("OR"), GeneratedProjectionCompiler.connectorSignature(seg))
    }

    @Test
    fun `HAVING_NOT包裹AND组_应保留NOT`() {
        val sql = "SELECT region FROM user GROUP BY region HAVING NOT (SUM(amount) >= 100 AND COUNT(*) >= 3)"
        assertEquals(listOf("NOT", "AND"), signature(sql))
    }

    @Test
    fun `HAVING_裸列OR_应保留OR`() {
        val sql = "SELECT region FROM user GROUP BY region HAVING region = 1 OR region = 2"
        val seg = generatedSegment(sql)
        assertTrue("HAVING 段丢了 OR：$seg", seg.contains("region = 1 OR region = 2"))
        assertEquals(listOf("OR"), GeneratedProjectionCompiler.connectorSignature(seg))
    }

    // ------------------------------------------------------------------
    // 报告给出的回归用例（NOT 包 OR 组）
    // ------------------------------------------------------------------

    @Test
    fun `HAVING_NOT包裹OR组_连接词签名应为NOT_OR`() {
        val sql = "SELECT status FROM user GROUP BY status HAVING NOT (SUM(id) >= 100 OR COUNT(*) >= 3)"
        assertEquals(listOf("NOT", "OR"), signature(sql))
    }

    // ------------------------------------------------------------------
    // 回归对照：纯 AND 的 HAVING 改前改后都必须是 AND
    // ------------------------------------------------------------------

    @Test
    fun `对照_HAVING纯AND_保持AND`() {
        val sql = "SELECT region FROM user GROUP BY region HAVING SUM(amount) >= 100 AND COUNT(*) >= 3"
        assertEquals(listOf("AND"), signature(sql))
    }

    // ------------------------------------------------------------------
    // 嵌套括号：组内组必须靠括号保优先级
    // ------------------------------------------------------------------

    @Test
    fun `HAVING_嵌套组_OR子组必须带括号`() {
        val sql = "SELECT region FROM user GROUP BY region HAVING (region = 1 OR region = 2) AND COUNT(*) >= 3"
        val seg = generatedSegment(sql)
        // 括号丢失后 `a OR b AND c` 的优先级与 `(a OR b) AND c` 不同，结果集不同
        assertTrue("OR 子组丢了括号：$seg", seg.contains("region = 2) AND"))
    }

    // ------------------------------------------------------------------
    // 双重否定：parseGroup 折叠单个子组时固定 negated=true 的可观测后果
    // ------------------------------------------------------------------

    @Test
    fun `HAVING_双重否定_应相互抵消`() {
        val sql = "SELECT region FROM user GROUP BY region HAVING NOT (NOT (region = 1 AND amount = 2))"
        // NOT NOT (a AND b) ≡ a AND b
        assertEquals(listOf("AND"), signature(sql))
    }
}
