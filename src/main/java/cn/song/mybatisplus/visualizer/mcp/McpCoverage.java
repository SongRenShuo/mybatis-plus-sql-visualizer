// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/McpCoverage.kt 整文件移植
package cn.song.mybatisplus.visualizer.mcp;

import cn.song.mybatisplus.visualizer.sql.ExplainOutputFormat;
import cn.song.mybatisplus.visualizer.sql.ExplainSupport;

import java.util.ArrayList;
import java.util.List;

import org.jetbrains.annotations.NotNull;

/**
 * D334 — MCP 覆盖度契约（纯只读协议层）。
 *
 * <p>成功响应末尾追加两行机判字段（不新增工具、不触执行链、不改既有正文）：</p>
 *
 * <pre>
 * checksExecuted=[check_a,check_b]
 * checksSkipped=[check_c:原因,check_d:原因]
 * </pre>
 *
 * <p>解析约定：括号内为逗号分隔清单；{@code checksSkipped} 每项形如 {@code 检查码:原因}，检查码与原因内
 * 不出现逗号、方括号和冒号。清单为空时输出 {@code []}。失败路径仍走既有 {@code [错误码] 文本}，
 * 保持 11 工具的现有调用方语义不变。</p>
 */
public final class McpCoverage {

    /** 一项未执行的检查及其可读原因（原因供 agent 决策，不作为错误）。 */
    public record Skipped(@NotNull String check, @NotNull String reason) {
    }

    public static final String SELECT_GUARD = "select_guard";
    public static final String DATASOURCE_LOOKUP = "datasource_lookup";
    public static final String DIALECT_DISPATCH = "dialect_dispatch";
    public static final String EXPLAIN_EXECUTION = "explain_execution";
    public static final String PLAN_RENDER = "plan_render";
    public static final String NOTICE_SECTION = "notice_section";
    public static final String INDEX_ADVICE = "index_advice";

    public static final String MAPPER_PARSE = "mapper_xml_parse";
    public static final String STATEMENT_INVENTORY = "statement_inventory";
    public static final String PARAMETER_COUNT = "parameter_count";
    public static final String SQL_RENDER = "sql_render";
    public static final String SIMULATE_RENDER = "simulate_render";
    public static final String WRITE_RISK = "write_risk";
    public static final String PERF_ANALYSIS = "perf_analysis";
    public static final String DYNAMIC_BRANCH_ENUMERATION = "dynamic_branch_enumeration";

    private McpCoverage() {
    }

    /** 覆盖度节尾（含前导空行），落在成功响应正文末尾。 */
    public static @NotNull String append(@NotNull String body, @NotNull List<String> executed,
                                         @NotNull List<Skipped> skipped) {
        StringBuilder sb = new StringBuilder();
        sb.append(trimEnd(body));
        sb.append("\n\nchecksExecuted=[");
        sb.append(String.join(",", executed));
        sb.append("]\nchecksSkipped=[");
        List<String> items = new ArrayList<>();
        for (Skipped s : skipped) {
            items.add(s.check() + ":" + s.reason());
        }
        sb.append(String.join(",", items));
        sb.append(']');
        return sb.toString();
    }

    private static String trimEnd(String s) {
        int end = s.length();
        while (end > 0 && Character.isWhitespace(s.charAt(end - 1))) end--;
        return s.substring(0, end);
    }

    /**
     * sqlv_explain 的覆盖度：成功路径上前五项恒执行；无 driver notice 时跳过 notice 节，
     * SQL Server 的 Showplan XML 是附加结果集、本通道有意不解析，故跳过索引建议检查。
     */
    public static @NotNull String explain(@NotNull String body, @NotNull String dialectName,
                                          @NotNull List<String> notices) {
        List<String> executed = new ArrayList<>(List.of(
                SELECT_GUARD, DATASOURCE_LOOKUP, DIALECT_DISPATCH, EXPLAIN_EXECUTION, PLAN_RENDER));
        List<Skipped> skipped = new ArrayList<>();
        if (notices.isEmpty()) {
            skipped.add(new Skipped(NOTICE_SECTION, "driver未返回notice"));
        } else {
            executed.add(NOTICE_SECTION);
        }
        if (ExplainSupport.formatFor(dialectName) == ExplainOutputFormat.XML) {
            skipped.add(new Skipped(INDEX_ADVICE, "SQLServer的ShowplanXML未采集"));
        } else {
            executed.add(INDEX_ADVICE);
        }
        return append(body, executed, skipped);
    }
}
