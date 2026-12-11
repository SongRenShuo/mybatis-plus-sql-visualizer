package cn.song.mybatisplus.visualizer.mcp

import cn.song.mybatisplus.visualizer.sql.ExplainOutputFormat
import cn.song.mybatisplus.visualizer.sql.ExplainSupport

/**
 * D331 — MCP 覆盖度契约（纯只读协议层）。
 *
 * 成功响应末尾追加两行机判字段（不新增工具、不触执行链、不改既有正文）：
 *
 * ```
 * checksExecuted=[check_a,check_b]
 * checksSkipped=[check_c:原因,check_d:原因]
 * ```
 *
 * 解析约定：括号内为逗号分隔清单；`checksSkipped` 每项形如 `检查码:原因`，检查码与原因内
 * 不出现逗号、方括号和冒号。清单为空时输出 `[]`。失败路径仍走既有 `[错误码] 文本`，
 * 保持 11 工具的现有调用方语义不变。
 */
object McpCoverage {

    /** 一项未执行的检查及其可读原因（原因供 agent 决策，不作为错误）。 */
    data class Skipped(val check: String, val reason: String)

    const val SELECT_GUARD = "select_guard"
    const val DATASOURCE_LOOKUP = "datasource_lookup"
    const val DIALECT_DISPATCH = "dialect_dispatch"
    const val EXPLAIN_EXECUTION = "explain_execution"
    const val PLAN_RENDER = "plan_render"
    const val NOTICE_SECTION = "notice_section"
    const val INDEX_ADVICE = "index_advice"

    const val MAPPER_PARSE = "mapper_xml_parse"
    const val STATEMENT_INVENTORY = "statement_inventory"
    const val PARAMETER_COUNT = "parameter_count"
    const val SQL_RENDER = "sql_render"
    const val SIMULATE_RENDER = "simulate_render"
    const val WRITE_RISK = "write_risk"
    const val PERF_ANALYSIS = "perf_analysis"
    const val DYNAMIC_BRANCH_ENUMERATION = "dynamic_branch_enumeration"

    /** 覆盖度节尾（含前导空行），落在成功响应正文末尾。 */
    fun append(body: String, executed: List<String>, skipped: List<Skipped>): String = buildString {
        append(body.trimEnd())
        append("\n\nchecksExecuted=[")
        append(executed.joinToString(","))
        append("]\nchecksSkipped=[")
        append(skipped.joinToString(",") { "${it.check}:${it.reason}" })
        append(']')
    }

    /**
     * sqlv_explain 的覆盖度：成功路径上前五项恒执行；无 driver notice 时跳过 notice 节，
     * SQL Server 的 Showplan XML 是附加结果集、本通道有意不解析，故跳过索引建议检查。
     */
    fun explain(body: String, dialectName: String, notices: List<String>): String {
        val executed = mutableListOf(
            SELECT_GUARD, DATASOURCE_LOOKUP, DIALECT_DISPATCH, EXPLAIN_EXECUTION, PLAN_RENDER,
        )
        val skipped = mutableListOf<Skipped>()
        if (notices.isEmpty()) {
            skipped += Skipped(NOTICE_SECTION, "driver未返回notice")
        } else {
            executed += NOTICE_SECTION
        }
        if (ExplainSupport.formatFor(dialectName) == ExplainOutputFormat.XML) {
            skipped += Skipped(INDEX_ADVICE, "SQLServer的ShowplanXML未采集")
        } else {
            executed += INDEX_ADVICE
        }
        return append(body, executed, skipped)
    }
}
