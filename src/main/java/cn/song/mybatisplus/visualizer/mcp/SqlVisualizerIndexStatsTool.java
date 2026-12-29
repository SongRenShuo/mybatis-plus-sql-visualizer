// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/SqlVisualizerIndexStatsTool.kt
package cn.song.mybatisplus.visualizer.mcp;

import com.intellij.mcpserver.annotations.McpDescription;
import com.intellij.mcpserver.annotations.McpTool;
import com.intellij.mcpserver.annotations.McpToolHintValue;
import com.intellij.mcpserver.annotations.McpToolHints;

/**
 * sqlv_index_stats 工具——<b>第 12 个工具</b>（T-McpEnvelope / D3 = ①立即双端统一）。
 *
 * <p><b>为什么不实现</b>：该工具是 OpenIDEA（移植）版专有的自研索引读数通道
 * （{@code src/mcp/schemas/sqlv_index_stats.schema.json}：报插件自有 Java/XML 索引里有什么、
 * 索引代价多少）。IntelliJ 版没有对应物——PSI/文件索引由平台自己持有，插件侧无「自有索引」可报，
 * 硬造一份数字就是假装支持。D3 的口径：<b>先登记这个工具名，诚实返 {@code unsupported}</b>，
 * 让两端工具清单对齐（12 个）、让 agent 在两端拿到同一个错误形状，而不是在一端报 Tool not found。</p>
 *
 * <p>返回（信封，由 {@link McpToolsetSupport#audit} 的失败出口统一装配）：
 * {@code {"ok":false,"confidence":"unresolved","error":{"code":"unsupported","messageKey":
 * "mcp.error.unsupported","detail":"only available in the OpenIDEA port","aliases":["UNSUPPORTED"]}}}。</p>
 *
 * <p>注册三触点照既有工具（新增工具必改三处，漏一处即静默不注册/不显示）：
 * {@link McpToolGate#TOOL_NAMES}、{@link McpToolsetDynamicRegistrar#TOOL_CLASSES}、bundle 的
 * {@code settings.mcp.tool.desc.indexstats}（中英双语）。</p>
 *
 * <p>移植注记：master {@code open class} 保持非 final（动态壳类须可继承）；suspend 去除（见
 * {@link McpToolsetSupport} 类头移植注记），返回类型按 T-K2JWalkMcp262（KW-262B）落
 * {@link McpToolTextResult}（262 mcpServer 要求 Properties 返回形态）。</p>
 */
public class SqlVisualizerIndexStatsTool extends McpToolsetSupport {

    public SqlVisualizerIndexStatsTool() {
        super("sqlv_index_stats");
    }

    @McpTool(name = "sqlv_index_stats", title = "Index stats (OpenIDEA edition only)")
    @McpDescription(
        description = "Report what the plugin's own Java/XML indexes hold (files, methods, statements, skipped files) "
            + "and what indexing cost (documents, bytes, total and slowest document). "
            + "This tool is PROVISIONAL and NOT implemented here: it exists only in the OpenIDEA edition "
            + "of this plugin, which maintains its own Java/XML indexes; the IntelliJ edition relies on the "
            + "platform's PSI and file indexes and therefore has no such reading. The tool is registered so "
            + "that tool lists match across both editions, and it always returns "
            + "`{\"ok\":false,\"confidence\":\"unresolved\",\"error\":{\"code\":\"unsupported\",...}}` — "
            + "a deterministic, honest refusal. Do not retry it; use sqlv_schema_context for schema facts."
    )
    @McpToolHints(
        readOnlyHint = McpToolHintValue.TRUE,
        destructiveHint = McpToolHintValue.FALSE,
        idempotentHint = McpToolHintValue.TRUE
    )
    public McpToolTextResult sqlv_index_stats() {
        return audit("sqlv_index_stats", () ->
            throwExpected(McpToolErrors.code(McpToolErrors.UNSUPPORTED, "only available in the OpenIDEA port")));
    }
}
