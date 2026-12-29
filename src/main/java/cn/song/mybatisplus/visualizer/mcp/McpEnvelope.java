// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/McpEnvelope.kt
package cn.song.mybatisplus.visualizer.mcp;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MCP 工具结果<b>统一信封</b>（D3 = ①立即双端统一；调研报告 §5.3 / §4.7 / §8.2 D3）。
 *
 * <p><b>本文件是纯逻辑层</b>（与 {@link McpToolErrors}/{@link McpSelectGuard}/{@link McpSchemaFormatter} 同族）：
 * 零 {@code com.intellij.*} import、零第三方 JSON 依赖——信封由本文件的极小序列化器手写拼出，
 * 普通 JUnit 直测。</p>
 *
 * <h2>唯一形状（出参 camelCase，§4.7 命名口径）</h2>
 * <ul>
 *   <li>成功：{@code {"ok":true,"confidence":"exact|partial|unresolved","data":{…,"text":"<旧返回文本>"}}}
 *       —— {@code data.text} 是<b>改造前的返回文本逐字相同</b>的兼容字段，保留一版（D3 退路：旧调用方
 *       继续读 {@code data.text} 即零迁移；结构化字段并列在 {@code data} 里）；</li>
 *   <li>失败：{@code {"ok":false,"confidence":"unresolved","error":{"code","messageKey","detail","aliases"}}}
 *       —— {@code ok:false} ⇒ {@code confidence == unresolved} 且<b>无 {@code data}</b>（机检不变量）；
 *       {@code code} 是契约小写码，{@code aliases} 装旧大写码（{@code [CODE] message} 形态的历史读法）。</li>
 * </ul>
 *
 * <h2>confidence 推导规则（契约要机检的那条纪律：{@code partial} 永不升格 {@code exact}）</h2>
 * <ol>
 *   <li><b>失败 ⇒ {@code unresolved}</b>（唯一来源，无例外；见 {@link #failure});</li>
 *   <li><b>有未解析参数/告警/降级信号 ⇒ {@code partial}</b>——由各工具在返回 {@link ToolResult} 时判定
 *       （工具侧拿的是结构化信号：{@code Outcome.warning}/{@code Outcome.degraded}、
 *       {@code Result.scanTruncated}；纯函数只吐文本的存量工具按既有输出标记行判定，标记字面量就地注释）；</li>
 *   <li><b>其余 ⇒ {@code exact}</b>（成功且无任何未解析/降级信号）。</li>
 * </ol>
 *
 * <p>推导<b>只降不升</b>：{@code partial} / {@code unresolved} 常量给定后本对象不改写它
 * （{@code assertConfidence} 仅供测试与调用方自检）；「拿不准就 exact」在这里等于把 partial 升格，明令禁止。</p>
 *
 * <p>入参命名<b>不动</b>：本信封只管出参；11 个既有工具的 camelCase 入参（{@code filePath}/{@code xmlSnippet}）
 * 逐字保留（§4.7 第 2 条：MCP 入参 snake_case 是后续契约登记项，不在本车道范围）。</p>
 *
 * <p>移植注记：master 的 {@code object McpEnvelope} 落 Java 全 static（{@code INSTANCE} 一并保留）；
 * 两个嵌套 {@code data class}（{@code ToolResult} / {@code ErrorCode}）落嵌套 {@code record}。</p>
 */
public final class McpEnvelope {

    public static final McpEnvelope INSTANCE = new McpEnvelope();

    private McpEnvelope() {
    }

    /** 全部输入都被解析，无告警/降级信号。 */
    public static final String EXACT = "exact";

    /** 有未解析参数、渲染告警、扫描截断、降级说明——结果可用但不完整。 */
    public static final String PARTIAL = "partial";

    /** 彻底不可得（全部失败路径的固定置信度）。 */
    public static final String UNRESOLVED = "unresolved";

    /** 合法置信度值域（契约枚举；{@link ToolResult} 构造时校验）。 */
    public static final List<String> CONFIDENCES = List.of(EXACT, PARTIAL, UNRESOLVED);

    /** 兼容字段键：{@code data.text} = 改造前的返回文本（逐字相同，保留一版）。 */
    public static final String TEXT_FIELD = "text";

    /**
     * 工具结果（信封内层，工具方法的 audit 块返回值）。
     *
     * @param text       旧返回文本（<b>逐字不变</b>，进 {@code data.text}）
     * @param confidence {@link #EXACT}/{@link #PARTIAL}/{@link #UNRESOLVED}（{@link #UNRESOLVED} 只出现在
     *                   「成功但彻底无解析结果」）
     * @param data       结构化附加字段（camelCase 键；值为 String/Boolean/Number/List/Map，null 值被略过）
     */
    public record ToolResult(
        @NotNull String text,
        @NotNull String confidence,
        @NotNull Map<String, Object> data
    ) {
        public ToolResult {
            if (!CONFIDENCES.contains(confidence)) {
                throw new IllegalArgumentException("unknown confidence: " + confidence);
            }
            // Kotlin 默认参 data = emptyMap()：显式传 null 时归一为空表（信封序列化不容 null）
            if (data == null) data = Map.of();
        }

        /** Kotlin 尾默认参等价重载：confidence 缺省 {@link #EXACT}、data 缺省空表。 */
        public ToolResult(@NotNull String text) {
            this(text, EXACT, Map.of());
        }

        /** Kotlin 尾默认参等价重载：data 缺省空表。 */
        public ToolResult(@NotNull String text, @NotNull String confidence) {
            this(text, confidence, Map.of());
        }
    }

    /** 全部解析、无告警的成功结果。 */
    @NotNull
    public static ToolResult exact(@NotNull String text) {
        return new ToolResult(text, EXACT, Map.of());
    }

    /** 全部解析、无告警的成功结果（带结构化附加字段）。 */
    @NotNull
    public static ToolResult exact(@NotNull String text, @NotNull Map<String, Object> data) {
        return new ToolResult(text, EXACT, data);
    }

    /** 有未解析/降级信号的成功结果（{@code partial} 不得当作 {@code exact} 返回）。 */
    @NotNull
    public static ToolResult partial(@NotNull String text) {
        return new ToolResult(text, PARTIAL, Map.of());
    }

    /** 有未解析/降级信号的成功结果（带结构化附加字段）。 */
    @NotNull
    public static ToolResult partial(@NotNull String text, @NotNull Map<String, Object> data) {
        return new ToolResult(text, PARTIAL, data);
    }

    /** 成功但彻底无解析结果（如回滚语句完全推导不出）——{@code unresolved} 且无结构化 SQL 字段。 */
    @NotNull
    public static ToolResult unresolved(@NotNull String text) {
        return new ToolResult(text, UNRESOLVED, Map.of());
    }

    /** 成功但彻底无解析结果（带结构化附加字段）。 */
    @NotNull
    public static ToolResult unresolved(@NotNull String text, @NotNull Map<String, Object> data) {
        return new ToolResult(text, UNRESOLVED, data);
    }

    // ------------------------------------------------------------------
    // 信封装配
    // ------------------------------------------------------------------

    /** 成功信封。{@code data} 的附加字段在前、{@code data.text} 恒在最后（形状固定，机读稳定）。 */
    @NotNull
    public static String success(@NotNull ToolResult result) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ok\":true,\"confidence\":");
        appendString(sb, result.confidence());
        sb.append(",\"data\":{");
        for (Map.Entry<String, Object> entry : result.data().entrySet()) {
            Object value = entry.getValue();
            if (value != null) {
                appendString(sb, entry.getKey());
                sb.append(':');
                appendValue(sb, value);
                sb.append(',');
            }
        }
        appendString(sb, TEXT_FIELD);
        sb.append(':');
        appendString(sb, result.text());
        sb.append("}}");
        return sb.toString();
    }

    /** 失败信封（旧大写码 → 契约小写码 + 消息键 + 别名；{@code detail} 为 agent 可读原因）。 */
    @NotNull
    public static String failure(@NotNull String legacyCode, @NotNull String detail) {
        return failure(errorCodeOf(legacyCode), detail);
    }

    /** 失败信封（已解析好的码三元组——无旧码的兜底路径用 {@link #NO_CODE}，别名因此为空）。 */
    @NotNull
    public static String failure(@NotNull ErrorCode spec, @NotNull String detail) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ok\":false,\"confidence\":");
        appendString(sb, UNRESOLVED);
        sb.append(",\"error\":{\"code\":");
        appendString(sb, spec.code());
        sb.append(",\"messageKey\":");
        appendString(sb, spec.messageKey());
        sb.append(",\"detail\":");
        appendString(sb, detail);
        sb.append(",\"aliases\":[");
        for (int index = 0; index < spec.aliases().size(); index++) {
            if (index > 0) sb.append(',');
            appendString(sb, spec.aliases().get(index));
        }
        sb.append("]}}");
        return sb.toString();
    }

    /**
     * 从旧错误文本 {@code [CODE] message} 装配失败信封；无 {@code [CODE]} 前缀时按
     * {@link McpToolErrors#INVALID_ARGUMENT} 兜底（消息键 {@code mcp.error.invalid_arguments}，别名空
     * ——没有可声明的旧码）。
     */
    @NotNull
    public static String failureFromText(@NotNull String errorText) {
        Matcher match = LEGACY_CODE.matcher(errorText);
        String legacy = null;
        String detail = errorText;
        if (match.matches()) {
            legacy = match.group(1);
            String captured = match.group(2);
            detail = captured != null ? captured : errorText;
        }
        // 有旧码 → 走码表（未知码落 unknown_tool 兜底，原码进别名）；无旧码 → NO_CODE（别名空，
        // 不能凭空声明一个没见过的大写码——那会让 aliases 既不可信也不可机检）
        return legacy == null ? failure(NO_CODE, detail) : failure(legacy, detail);
    }

    /**
     * 预期拒绝（{@link SqlvExpectedToolException}）→ 失败信封；其余异常返回 null（<b>照旧抛出</b>，
     * 由平台记 Internal error——信封只收业务性拒绝，不吞程序错误）。
     */
    @Nullable
    public static String failureOrNull(@Nullable Throwable e) {
        if (e instanceof SqlvExpectedToolException expected) {
            return failureFromText(expected.getMcpErrorText());
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 错误码表（旧大写码 → 契约小写码 + i18n 消息键 + 别名）
    // ------------------------------------------------------------------

    /**
     * 契约错误码三元组：{@code code} 小写下划线、{@code messageKey} {@code mcp.error.*} i18n 键、
     * {@code aliases} 旧大写码。
     */
    public record ErrorCode(
        /** 契约小写下划线错误码。 */
        @NotNull String code,
        /** {@code mcp.error.*} i18n 消息键。 */
        @NotNull String messageKey,
        /** 旧大写码别名列表（无旧码时为空）。 */
        @NotNull List<String> aliases
    ) {
    }

    /** 兜底 1：带 {@code [CODE]} 但码不在表内。 */
    @NotNull
    public static ErrorCode unknownCode(@NotNull String legacyCode) {
        return new ErrorCode("unknown_tool", "mcp.error.unknown_tool", List.of(legacyCode));
    }

    /** 兜底 2：文本里没有 {@code [CODE]} 前缀（不是错误码形态）——按入参非法收口，别名空。 */
    public static final ErrorCode NO_CODE = new ErrorCode("invalid_arguments", "mcp.error.invalid_arguments", List.of());

    /**
     * 逐条映射表（<b>单一事实来源</b>，与 {@link McpToolErrors} 的常量一一对应；新增旧码必须在此登记，
     * 漏登记即落 {@link #unknownCode} 兜底——不静默放行）。顺序与 {@link McpToolErrors} 声明顺序一致。
     */
    public static final Map<String, ErrorCode> CODE_TABLE;

    static {
        Map<String, ErrorCode> table = new LinkedHashMap<>();
        table.put(McpToolErrors.READ_ONLY,
            new ErrorCode("read_only", "mcp.error.read_only", List.of(McpToolErrors.READ_ONLY)));
        table.put(McpToolErrors.SQL_BLOCKED,
            new ErrorCode("sql_blocked", "mcp.error.sql_blocked", List.of(McpToolErrors.SQL_BLOCKED)));
        table.put(McpToolErrors.INVALID_ARGUMENT,
            new ErrorCode("invalid_arguments", "mcp.error.invalid_arguments", List.of(McpToolErrors.INVALID_ARGUMENT)));
        table.put(McpToolErrors.DATASOURCE_NOT_FOUND,
            new ErrorCode("datasource_not_found", "mcp.error.datasource_not_found",
                List.of(McpToolErrors.DATASOURCE_NOT_FOUND)));
        table.put(McpToolErrors.DATASOURCE_UNREACHABLE,
            new ErrorCode("datasource_unreachable", "mcp.error.datasource_unreachable",
                List.of(McpToolErrors.DATASOURCE_UNREACHABLE)));
        table.put(McpToolErrors.SCHEMA_NOT_AVAILABLE,
            new ErrorCode("schema_not_available", "mcp.error.schema_not_available",
                List.of(McpToolErrors.SCHEMA_NOT_AVAILABLE)));
        table.put(McpToolErrors.DIALECT_UNSUPPORTED,
            new ErrorCode("dialect_unsupported", "mcp.error.dialect_unsupported",
                List.of(McpToolErrors.DIALECT_UNSUPPORTED)));
        table.put(McpToolErrors.SOURCE_NOT_FOUND,
            new ErrorCode("source_not_found", "mcp.error.source_not_found", List.of(McpToolErrors.SOURCE_NOT_FOUND)));
        table.put(McpToolErrors.TOOL_DISABLED,
            new ErrorCode("tool_disabled", "mcp.error.tool_disabled", List.of(McpToolErrors.TOOL_DISABLED)));
        // PROJECT_NOT_READY 逐字小写化（**不合并**成移植仓的 no_project：本码同时承载「无项目绑定」
        // 与「索引未就绪」两义，语义更宽；双端口径对齐留给契约登记项，不在此处猜）
        table.put(McpToolErrors.PROJECT_NOT_READY,
            new ErrorCode("project_not_ready", "mcp.error.project_not_ready",
                List.of(McpToolErrors.PROJECT_NOT_READY)));
        // D3：第 12 个工具 sqlv_index_stats 在 IntelliJ 版诚实标不支持（不假装支持）
        table.put(McpToolErrors.UNSUPPORTED,
            new ErrorCode("unsupported", "mcp.error.unsupported", List.of(McpToolErrors.UNSUPPORTED)));
        CODE_TABLE = Collections.unmodifiableMap(table);
    }

    /** 旧大写码 → 契约码三元组；未知码走 {@link #unknownCode} 兜底（不允许自由发挥）。 */
    @NotNull
    public static ErrorCode errorCodeOf(@NotNull String legacyCode) {
        ErrorCode spec = CODE_TABLE.get(legacyCode);
        return spec != null ? spec : unknownCode(legacyCode);
    }

    // ------------------------------------------------------------------
    // 极小 JSON 序列化（零依赖；只覆盖信封用得到的类型）
    // ------------------------------------------------------------------

    /** {@code [CODE] message} 形态（与 {@link McpToolErrors#code} 同源，DOT_MATCHES_ALL 让 message 含换行）。 */
    private static final Pattern LEGACY_CODE =
        Pattern.compile("^\\[([A-Z][A-Z0-9_]*)]\\s?(.*)$", Pattern.DOTALL);

    private static void appendValue(@NotNull StringBuilder sb, @Nullable Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String text) {
            appendString(sb, text);
        } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long
            || value instanceof Double || value instanceof Float) {
            sb.append(value.toString());
        } else if (value instanceof Iterable<?> items) {
            sb.append('[');
            int index = 0;
            for (Object element : items) {
                if (index > 0) sb.append(',');
                index++;
                appendValue(sb, element);
            }
            sb.append(']');
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            int index = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (index > 0) sb.append(',');
                index++;
                appendString(sb, entry.getKey().toString());
                sb.append(':');
                appendValue(sb, entry.getValue());
            }
            sb.append('}');
        } else {
            appendString(sb, value.toString());
        }
    }

    /** JSON 字符串字面量（含引号）：转义 {@code "}、{@code \} 与控制字符，其余（含中文）原样 UTF-8。 */
    private static void appendString(@NotNull StringBuilder sb, @NotNull String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\u000C' -> sb.append("\\f");
                default -> {
                    if (ch < ' ') sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        sb.append('"');
    }
}
