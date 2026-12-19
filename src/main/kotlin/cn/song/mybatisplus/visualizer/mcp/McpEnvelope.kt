package cn.song.mybatisplus.visualizer.mcp

/**
 * MCP 工具结果**统一信封**（D3 = ①立即双端统一；调研报告 §5.3 / §4.7 / §8.2 D3）。
 *
 * **本文件是纯逻辑层**（与 [McpToolErrors]/[McpSelectGuard]/[McpSchemaFormatter] 同族）：
 * 零 `com.intellij.*` import、零第三方 JSON 依赖——信封由本文件的极小序列化器手写拼出，
 * 普通 JUnit 直测（[cn.song.mybatisplus.visualizer.mcp.McpEnvelopeTest]）。
 *
 * ## 唯一形状（出参 camelCase，§4.7 命名口径）
 * - 成功：`{"ok":true,"confidence":"exact|partial|unresolved","data":{…,"text":"<旧返回文本>"}}`
 *   —— `data.text` 是**改造前的返回文本逐字相同**的兼容字段，保留一版（D3 退路：旧调用方
 *   继续读 `data.text` 即零迁移；结构化字段并列在 `data` 里）。
 * - 失败：`{"ok":false,"confidence":"unresolved","error":{"code","messageKey","detail","aliases"}}`
 *   —— `ok:false` ⇒ `confidence == unresolved` 且**无 `data`**（机检不变量）；
 *   `code` 是契约小写码，`aliases` 装旧大写码（`[CODE] message` 形态的历史读法）。
 *
 * ## confidence 推导规则（契约要机检的那条纪律：`partial` 永不升格 `exact`）
 * 1. **失败 ⇒ `unresolved`**（唯一来源，无例外；见 [failure]）；
 * 2. **有未解析参数/告警/降级信号 ⇒ `partial`**——由各工具在返回 [ToolResult] 时判定
 *    （工具侧拿的是结构化信号：`Outcome.warning`/`Outcome.degraded`、`Result.scanTruncated`；
 *    纯函数只吐文本的存量工具按既有输出标记行判定，标记字面量就地注释）；
 * 3. **其余 ⇒ `exact`**（成功且无任何未解析/降级信号）。
 *
 * 推导**只降不升**：[partial] / [unresolved] 常量给定后本对象不改写它（`assertConfidence`
 * 仅供测试与调用方自检）；「拿不准就 exact」在这里等于把 partial 升格，明令禁止。
 *
 * 入参命名**不动**：本信封只管出参；11 个既有工具的 camelCase 入参（`filePath`/`xmlSnippet`）
 * 逐字保留（§4.7 第 2 条：MCP 入参 snake_case 是后续契约登记项，不在本车道范围）。
 */
object McpEnvelope {

    /** 全部输入都被解析，无告警/降级信号。 */
    const val EXACT = "exact"

    /** 有未解析参数、渲染告警、扫描截断、降级说明——结果可用但不完整。 */
    const val PARTIAL = "partial"

    /** 彻底不可得（全部失败路径的固定置信度）。 */
    const val UNRESOLVED = "unresolved"

    /** 合法置信度值域（契约枚举；[ToolResult] 构造时校验）。 */
    val CONFIDENCES: List<String> = listOf(EXACT, PARTIAL, UNRESOLVED)

    /** 兼容字段键：`data.text` = 改造前的返回文本（逐字相同，保留一版）。 */
    const val TEXT_FIELD = "text"

    /**
     * 工具结果（信封内层，工具方法的 audit 块返回值）。
     *
     * @param text 旧返回文本（**逐字不变**，进 `data.text`）
     * @param confidence [EXACT]/[PARTIAL]/[UNRESOLVED]（[UNRESOLVED] 只出现在「成功但彻底无解析结果」）
     * @param data 结构化附加字段（camelCase 键；值为 String/Boolean/Number/List/Map，null 值被略过）
     */
    data class ToolResult(
        val text: String,
        val confidence: String = EXACT,
        val data: Map<String, Any?> = emptyMap(),
    ) {
        init {
            require(confidence in CONFIDENCES) { "unknown confidence: $confidence" }
        }
    }

    /** 全部解析、无告警的成功结果。 */
    fun exact(text: String, data: Map<String, Any?> = emptyMap()): ToolResult = ToolResult(text, EXACT, data)

    /** 有未解析/降级信号的成功结果（`partial` 不得当作 `exact` 返回）。 */
    fun partial(text: String, data: Map<String, Any?> = emptyMap()): ToolResult = ToolResult(text, PARTIAL, data)

    /** 成功但彻底无解析结果（如回滚语句完全推导不出）——`unresolved` 且无结构化 SQL 字段。 */
    fun unresolved(text: String, data: Map<String, Any?> = emptyMap()): ToolResult =
        ToolResult(text, UNRESOLVED, data)

    // ------------------------------------------------------------------
    // 信封装配
    // ------------------------------------------------------------------

    /** 成功信封。`data` 的附加字段在前、`data.text` 恒在最后（形状固定，机读稳定）。 */
    fun success(result: ToolResult): String = buildString {
        append("{\"ok\":true,\"confidence\":")
        appendString(result.confidence)
        append(",\"data\":{")
        result.data.forEach { (key, value) ->
            if (value != null) {
                appendString(key)
                append(':')
                appendValue(value)
                append(',')
            }
        }
        appendString(TEXT_FIELD)
        append(':')
        appendString(result.text)
        append("}}")
    }

    /** 失败信封（旧大写码 → 契约小写码 + 消息键 + 别名；[detail] 为 agent 可读原因）。 */
    fun failure(legacyCode: String, detail: String): String = failure(errorCodeOf(legacyCode), detail)

    /** 失败信封（已解析好的码三元组——无旧码的兜底路径用 [NO_CODE]，别名因此为空）。 */
    fun failure(spec: ErrorCode, detail: String): String {
        return buildString {
            append("{\"ok\":false,\"confidence\":")
            appendString(UNRESOLVED)
            append(",\"error\":{\"code\":")
            appendString(spec.code)
            append(",\"messageKey\":")
            appendString(spec.messageKey)
            append(",\"detail\":")
            appendString(detail)
            append(",\"aliases\":[")
            spec.aliases.forEachIndexed { index, alias ->
                if (index > 0) append(',')
                appendString(alias)
            }
            append("]}}")
        }
    }

    /**
     * 从旧错误文本 `[CODE] message` 装配失败信封；无 `[CODE]` 前缀时按 [McpToolErrors.INVALID_ARGUMENT]
     * 兜底（消息键 `mcp.error.invalid_arguments`，别名空——没有可声明的旧码）。
     */
    fun failureFromText(errorText: String): String {
        val match = LEGACY_CODE.matchEntire(errorText)
        val legacy = match?.groupValues?.get(1)
        val detail = match?.groupValues?.get(2) ?: errorText
        // 有旧码 → 走码表（未知码落 unknown_tool 兜底，原码进别名）；无旧码 → NO_CODE（别名空，
        // 不能凭空声明一个没见过的大写码——那会让 aliases 既不可信也不可机检）
        return if (legacy == null) failure(NO_CODE, detail) else failure(legacy, detail)
    }

    /**
     * 预期拒绝（[SqlvExpectedToolException]）→ 失败信封；其余异常返回 null（**照旧抛出**，
     * 由平台记 Internal error——信封只收业务性拒绝，不吞程序错误）。
     */
    fun failureOrNull(e: Throwable): String? =
        if (e is SqlvExpectedToolException) failureFromText(e.mcpErrorText) else null

    // ------------------------------------------------------------------
    // 错误码表（旧大写码 → 契约小写码 + i18n 消息键 + 别名）
    // ------------------------------------------------------------------

    /** 契约错误码三元组：[code] 小写下划线、[messageKey] `mcp.error.*` i18n 键、[aliases] 旧大写码。 */
    data class ErrorCode(val code: String, val messageKey: String, val aliases: List<String>)

    /** 兜底 1：带 `[CODE]` 但码不在表内。 */
    fun unknownCode(legacyCode: String): ErrorCode =
        ErrorCode("unknown_tool", "mcp.error.unknown_tool", listOf(legacyCode))

    /** 兜底 2：文本里没有 `[CODE]` 前缀（不是错误码形态）——按入参非法收口，别名空。 */
    val NO_CODE: ErrorCode = ErrorCode("invalid_arguments", "mcp.error.invalid_arguments", emptyList())

    /**
     * 逐条映射表（**单一事实来源**，与 [McpToolErrors] 的常量一一对应；新增旧码必须在此登记，
     * 漏登记即落 [unknownCode] 兜底——不静默放行）。顺序与 [McpToolErrors] 声明顺序一致。
     */
    val CODE_TABLE: Map<String, ErrorCode> = linkedMapOf(
        McpToolErrors.READ_ONLY to ErrorCode("read_only", "mcp.error.read_only", listOf(McpToolErrors.READ_ONLY)),
        McpToolErrors.SQL_BLOCKED to ErrorCode("sql_blocked", "mcp.error.sql_blocked", listOf(McpToolErrors.SQL_BLOCKED)),
        McpToolErrors.INVALID_ARGUMENT to
            ErrorCode("invalid_arguments", "mcp.error.invalid_arguments", listOf(McpToolErrors.INVALID_ARGUMENT)),
        McpToolErrors.DATASOURCE_NOT_FOUND to
            ErrorCode("datasource_not_found", "mcp.error.datasource_not_found", listOf(McpToolErrors.DATASOURCE_NOT_FOUND)),
        McpToolErrors.DATASOURCE_UNREACHABLE to
            ErrorCode("datasource_unreachable", "mcp.error.datasource_unreachable", listOf(McpToolErrors.DATASOURCE_UNREACHABLE)),
        McpToolErrors.SCHEMA_NOT_AVAILABLE to
            ErrorCode("schema_not_available", "mcp.error.schema_not_available", listOf(McpToolErrors.SCHEMA_NOT_AVAILABLE)),
        McpToolErrors.DIALECT_UNSUPPORTED to
            ErrorCode("dialect_unsupported", "mcp.error.dialect_unsupported", listOf(McpToolErrors.DIALECT_UNSUPPORTED)),
        McpToolErrors.SOURCE_NOT_FOUND to
            ErrorCode("source_not_found", "mcp.error.source_not_found", listOf(McpToolErrors.SOURCE_NOT_FOUND)),
        McpToolErrors.TOOL_DISABLED to
            ErrorCode("tool_disabled", "mcp.error.tool_disabled", listOf(McpToolErrors.TOOL_DISABLED)),
        // PROJECT_NOT_READY 逐字小写化（**不合并**成移植仓的 no_project：本码同时承载「无项目绑定」
        // 与「索引未就绪」两义，语义更宽；双端口径对齐留给契约登记项，不在此处猜）
        McpToolErrors.PROJECT_NOT_READY to
            ErrorCode("project_not_ready", "mcp.error.project_not_ready", listOf(McpToolErrors.PROJECT_NOT_READY)),
        // D3：第 12 个工具 sqlv_index_stats 在 IntelliJ 版诚实标不支持（不假装支持）
        McpToolErrors.UNSUPPORTED to
            ErrorCode("unsupported", "mcp.error.unsupported", listOf(McpToolErrors.UNSUPPORTED)),
    )

    /** 旧大写码 → 契约码三元组；未知码走 [unknownCode] 兜底（不允许自由发挥）。 */
    fun errorCodeOf(legacyCode: String): ErrorCode = CODE_TABLE[legacyCode] ?: unknownCode(legacyCode)

    // ------------------------------------------------------------------
    // 极小 JSON 序列化（零依赖；只覆盖信封用得到的类型）
    // ------------------------------------------------------------------

    /** `[CODE] message` 形态（与 [McpToolErrors.code] 同源，DOT_MATCHES_ALL 让 message 含换行）。 */
    private val LEGACY_CODE = Regex("""^\[([A-Z][A-Z0-9_]*)]\s?(.*)$""", RegexOption.DOT_MATCHES_ALL)

    private fun StringBuilder.appendValue(value: Any?) {
        when (value) {
            null -> append("null")
            is String -> appendString(value)
            is Boolean, is Int, is Long, is Double, is Float -> append(value.toString())
            is Iterable<*> -> {
                append('[')
                value.forEachIndexed { index, element ->
                    if (index > 0) append(',')
                    appendValue(element)
                }
                append(']')
            }
            is Map<*, *> -> {
                append('{')
                value.entries.forEachIndexed { index, entry ->
                    if (index > 0) append(',')
                    appendString(entry.key.toString())
                    append(':')
                    appendValue(entry.value)
                }
                append('}')
            }
            else -> appendString(value.toString())
        }
    }

    /** JSON 字符串字面量（含引号）：转义 `"`、`\` 与控制字符，其余（含中文）原样 UTF-8。 */
    private fun StringBuilder.appendString(value: String) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}
