package cn.song.mybatisplus.visualizer.mcp

import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.intellij.mcpserver.annotations.McpToolHintValue
import com.intellij.mcpserver.annotations.McpToolHints

/**
 * sqlv_index_stats 工具——**第 12 个工具**（T-McpEnvelope / D3 = ①立即双端统一）。
 *
 * **为什么不实现**：该工具是 OpenIDEA（移植）版专有的自研索引读数通道（`src/mcp/schemas/
 * sqlv_index_stats.schema.json`：报插件自有 Java/XML 索引里有什么、索引代价多少）。IntelliJ 版
 * 没有对应物——PSI/文件索引由平台自己持有，插件侧无「自有索引」可报，硬造一份数字就是假装支持。
 * D3 的口径：**先登记这个工具名，诚实返 `unsupported`**，让两端工具清单对齐（12 个）、让 agent
 * 在两端拿到同一个错误形状，而不是在一端报 Tool not found。
 *
 * 返回（信封，由 [McpToolsetSupport.audit] 的失败出口统一装配）：
 * `{"ok":false,"confidence":"unresolved","error":{"code":"unsupported","messageKey":
 * "mcp.error.unsupported","detail":"only available in the OpenIDEA port","aliases":["UNSUPPORTED"]}}`
 *
 * 注册三触点照既有工具（新增工具必改三处，漏一处即静默不注册/不显示）：
 * [McpToolGate.TOOL_NAMES]、[McpToolsetDynamicRegistrar.TOOL_CLASSES]、bundle 的
 * `settings.mcp.tool.desc.indexstats`（中英双语）。
 */
open class SqlVisualizerIndexStatsTool : McpToolsetSupport("sqlv_index_stats") {

    @McpTool(name = "sqlv_index_stats", title = "Index stats (OpenIDEA edition only)")
    @McpDescription(
        "Report what the plugin's own Java/XML indexes hold (files, methods, statements, skipped files) " +
            "and what indexing cost (documents, bytes, total and slowest document). " +
            "This tool is PROVISIONAL and NOT implemented here: it exists only in the OpenIDEA edition " +
            "of this plugin, which maintains its own Java/XML indexes; the IntelliJ edition relies on the " +
            "platform's PSI and file indexes and therefore has no such reading. The tool is registered so " +
            "that tool lists match across both editions, and it always returns " +
            "`{\"ok\":false,\"confidence\":\"unresolved\",\"error\":{\"code\":\"unsupported\",...}}` — " +
            "a deterministic, honest refusal. Do not retry it; use sqlv_schema_context for schema facts.",
    )
    @McpToolHints(
        readOnlyHint = McpToolHintValue.TRUE,
        destructiveHint = McpToolHintValue.FALSE,
        idempotentHint = McpToolHintValue.TRUE,
    )
    suspend fun sqlv_index_stats(): String = audit("sqlv_index_stats") {
        throwExpected(McpToolErrors.code(McpToolErrors.UNSUPPORTED, "only available in the OpenIDEA port"))
    }
}
