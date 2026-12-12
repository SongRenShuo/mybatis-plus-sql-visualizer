package cn.song.mybatisplus.visualizer.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D334 — MCP 覆盖度契约：直接读两个受影响工具的实际成功响应文本，
 * 断言 `checksExecuted` / `checksSkipped` 两字段存在且「全执行」「有跳过」两态可机判区分。
 * 不新增工具、不触执行链；纯渲染入口无需真数据源。
 */
class McpCoverageReportTest {

    private fun field(response: String, key: String): List<String> {
        val match = Regex("$key=\\[([^]]*)\\]").find(response)
            ?: throw AssertionError("响应缺少 $key 字段: $response")
        return match.groupValues[1].takeIf { it.isNotBlank() }?.split(',') ?: emptyList()
    }

    private fun assertEnvelope(response: String) {
        assertTrue("应有两个覆盖度字段: $response", response.contains("checksExecuted=["))
        assertTrue("应有两个覆盖度字段: $response", response.contains("checksSkipped=["))
    }

    private fun explainResponse(dialect: String, notices: List<String>): String =
        SqlVisualizerExplainTool().renderExplainResponse(
            McpExplainFormatter.RawResult(
                headers = listOf("id", "plan"),
                rows = listOf(listOf("1", "SIMPLE")),
                notices = notices,
            ),
            SqlVisualizerExplainTool.ExplainRenderTarget(dialect, McpExplainFormatter.DEFAULT_MAX_ROWS),
        )

    @Test
    fun `explain全执行态_非空notice与非XML方言跳过清单为空`() {
        val response = explainResponse("MySQL", listOf("Using index"))
        assertEnvelope(response)
        assertEquals(
            listOf(
                McpCoverage.SELECT_GUARD, McpCoverage.DATASOURCE_LOOKUP, McpCoverage.DIALECT_DISPATCH,
                McpCoverage.EXPLAIN_EXECUTION, McpCoverage.PLAN_RENDER,
                McpCoverage.NOTICE_SECTION, McpCoverage.INDEX_ADVICE,
            ),
            field(response, "checksExecuted"),
        )
        assertEquals(emptyList<String>(), field(response, "checksSkipped"))
        assertTrue("正文须保留既有方言行", response.contains("\ndialect: MySQL"))
        assertTrue("覆盖度须在响应末尾", response.trimEnd().endsWith("]"))
    }

    @Test
    fun `explain跳过态_空notice与SQLServerXML档给出可机判原因`() {
        val response = explainResponse("SQL Server", emptyList())
        assertEnvelope(response)
        assertTrue(
            "应机判 notice 节跳过: $response",
            field(response, "checksSkipped").contains("notice_section:driver未返回notice"),
        )
        assertTrue(
            "应机判 XML 计划不解析: $response",
            field(response, "checksSkipped").contains("index_advice:SQLServer的ShowplanXML未采集"),
        )
        assertTrue(
            "跳过项不得再计入已执行: $response",
            !field(response, "checksExecuted").contains(McpCoverage.NOTICE_SECTION) &&
                !field(response, "checksExecuted").contains(McpCoverage.INDEX_ADVICE),
        )
    }

    private val staticMapper = """
        <mapper namespace="n">
          <select id="s1" resultType="map">SELECT id FROM t_user WHERE id = #{id}</select>
        </mapper>
    """.trimIndent()

    @Test
    fun `mapper全执行态_simulate静态mapper无跳过`() {
        val response = SqlVisualizerMapperCheckTool().mapperCheck(staticMapper, simulate = true)
        assertEnvelope(response)
        val executed = field(response, "checksExecuted")
        assertTrue(executed.contains(McpCoverage.MAPPER_PARSE))
        assertTrue(executed.contains(McpCoverage.PARAMETER_COUNT))
        assertTrue(executed.contains(McpCoverage.SIMULATE_RENDER))
        assertTrue(executed.contains(McpCoverage.WRITE_RISK))
        assertTrue(executed.contains(McpCoverage.PERF_ANALYSIS))
        assertEquals(emptyList<String>(), field(response, "checksSkipped"))
        assertTrue("正文须保留风险结论", response.contains("bounded"))
    }

    @Test
    fun `mapper跳过态_未开simulate与动态分支分别归因`() {
        val tool = SqlVisualizerMapperCheckTool()
        val plain = tool.mapperCheck(staticMapper, simulate = false)
        assertEnvelope(plain)
        assertTrue(
            "simulate=false 应跳过写风险分析: $plain",
            field(plain, "checksSkipped").contains("write_risk:simulate=false"),
        )
        assertTrue(
            "simulate=false 应跳过性能分析: $plain",
            field(plain, "checksSkipped").contains("perf_analysis:simulate=false"),
        )

        val dynamic = """
            <mapper namespace="n">
              <select id="s2" resultType="map">
                SELECT id FROM t_user
                <where><if test="id != null">id = #{id}</if></where>
              </select>
            </mapper>
        """.trimIndent()
        val dynamicResponse = tool.mapperCheck(dynamic, simulate = true)
        assertEnvelope(dynamicResponse)
        assertTrue(
            "动态分支应如实登记无法静态穷举: $dynamicResponse",
            field(dynamicResponse, "checksSkipped")
                .contains("dynamic_branch_enumeration:动态SQL分支无法静态穷举"),
        )
        assertTrue(
            "动态分支场景仍执行写风险分析: $dynamicResponse",
            field(dynamicResponse, "checksExecuted").contains(McpCoverage.WRITE_RISK),
        )
    }
}
