// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/contract/LogContract.kt
package cn.song.mybatisplus.visualizer.contract;

import cn.song.mybatisplus.visualizer.log.CaptureProvenance;
import cn.song.mybatisplus.visualizer.log.DurationKind;
import cn.song.mybatisplus.visualizer.log.LogSqlEntry;
import cn.song.mybatisplus.visualizer.log.LogSqlParam;
import cn.song.mybatisplus.visualizer.log.SqlSource;
import cn.song.mybatisplus.visualizer.log.StatementType;
import kotlin.Pair;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * U2 日志契约的<b>原版侧投影</b>（纯函数适配器）：{@code LogSqlEntry} → {@code contracts/log-entry.schema.json}。
 *
 * <p>契约（唯一真相）：{@code contracts/log-entry.schema.json} + {@code contracts/log-event.schema.json}，
 * 调研依据 = {@code C-unified-interface.md} §U2（三层 {@code LogEvent} → <b>{@code LogEntry}</b> →
 * {@code LogRow}，只有前两层进契约）。</p>
 *
 * <h2>边界（零平台依赖，可被 parity runner 直接调用）</h2>
 *
 * <ul>
 *   <li>本对象<b>只做投影</b>：不解析日志、不连库、不读配置、不碰 PSI/索引、不取当前时刻；</li>
 *   <li>入参 {@link LogSqlEntry} 本身是纯 Kotlin data class（{@code log/LogSqlModels.kt} 零 import），
 *       故本文件不引入任何平台类型——JSON 序列化也是手写的（<b>零 Gson/Jackson</b>，与
 *       {@code contracts/render.schema.json} 描述的手写序列化同口径，不给插件运行时新增第三方依赖）；</li>
 *   <li>{@code LogSqlEntry} 里<b>带平台依赖</b>的部分一概不投影：{@code cachedListLineFragments} /
 *       {@code cachedListLineFragmentsMode}（EDT 渲染缓存，缓存类型 {@code SqlSemanticFragment} 属 UI 层）、
 *       {@code statementType} 只取其枚举<b>结果</b>（{@code LogStatementClassifier.classify} 是纯正则分类），
 *       {@code suppressKey} / {@code structureKey} 里只有 {@code structureKey} 进契约（= {@code nPlusOneKey}）；</li>
 *   <li>{@code summary}（列表展示截断文本）与面板行字段（{@code LogRow}）<b>不进契约</b>——属宿主壳。</li>
 * </ul>
 *
 * <h2>契约键名 = camelCase，与原版字段名不同名（映射见 {@code contracts/README.md} §5 表）</h2>
 *
 * <p>例：{@code restoredSql → sql}、{@code executionTimeMs → durationMs}、{@code updateCount → affectedRows}、
 * {@code sequenceNumber → lineNo}、{@code source → family}、{@code logTimestamp ?: timestamp → timestampMs}。</p>
 *
 * <h2>派生字段（原版 {@code LogSqlEntry} 没有这些字段，由本适配器按可机检规则算出）</h2>
 *
 * <ul>
 *   <li>{@code confidence}：见 {@link #confidenceOf}（{@code unresolved ⇒ sql == ""} 硬不变量）；</li>
 *   <li>{@code class}：见 {@link #classOf}（原版 {@code StatementType.CREATE/DROP} 合为契约 {@code ddl}；
 *       unresolved 时按 {@code errorText} 给 {@code error}/{@code other}）；</li>
 *   <li>{@code messageKeys}：原版<b>无诊断键</b> → 恒出 {@code []}（派生键必须先登记进 i18n 契约，见 C §U1，
 *       不许在这里现编 key）；</li>
 *   <li>{@code resultRows}：原版只有 {@code updateCount}（= {@code affectedRows}），<b>没有</b>「返回给调用方的
 *       行数」→ 恒出 {@code null}（移植仓把 {@code <== Updates:} 与 {@code <== Total:} 分开，本契约取两字段形态）。</li>
 * </ul>
 *
 * <p>移植注记：master 的 {@code object LogContract} 全 static 落 Java（{@code INSTANCE} 一并保留，供
 * Kotlin 侧以 {@code val c = LogContract} 捕获单例的写法）；嵌套 {@code data class} 落嵌套 {@code record}。</p>
 */
public final class LogContract {

    public static final LogContract INSTANCE = new LogContract();

    private LogContract() {
    }

    // ------------------------------------------------------------------
    // 枚举映射（两侧各一张表；本表 = 原版侧）
    // ------------------------------------------------------------------

    /**
     * {@code SqlSource} → 契约 {@code family}（C §U2 收敛枚举）。
     *
     * <p>{@code AGENT} / {@code MCP} 是<b>通道</b>不是日志族（原版枚举把两件事放在了一个 enum 里）→
     * 一律 {@code unknown}，通道信息由 {@link #captureProvenanceOf} 单独表达。{@code when} 无 {@code else}
     * 分支：枚举新增值会编译失败，强制回来补映射（不留静默兜底）——Java 侧落<b>无 default 的 switch
     * 表达式</b>，同样在新增枚举常量时编译失败。</p>
     */
    @NotNull
    public static String familyOf(@NotNull SqlSource source) {
        return switch (source) {
            case MYBATIS -> "mybatis";
            case IBATIS -> "ibatis";
            case HIBERNATE -> "hibernate";
            case JDBC -> "jdbc_template";
            case SHARDINGSPHERE -> "sharding";
            case AGENT, MCP, UNKNOWN -> "unknown";
        };
    }

    /** {@code StatementType} → 契约 {@code class}（移植仓 {@code EntryClass} 同值域；{@code CREATE}/{@code DROP} 合为 {@code ddl}）。 */
    @NotNull
    public static String classOf(@NotNull StatementType type) {
        return switch (type) {
            case SELECT -> "select";
            case INSERT -> "insert";
            case UPDATE -> "update";
            case DELETE -> "delete";
            case CREATE, DROP -> "ddl";
            case OTHER -> "other";
        };
    }

    /** {@code CaptureProvenance} → 契约 {@code captureProvenance}（枚举名小写；与 {@code family} 正交的通道轴）。 */
    @NotNull
    public static String captureProvenanceOf(@NotNull CaptureProvenance provenance) {
        return switch (provenance) {
            case AGENT -> "agent";
            case CONSOLE_EP -> "console_ep";
            case CONSOLE_BRIDGE -> "console_bridge";
            case MERGED -> "merged";
            case UNKNOWN -> "unknown";
        };
    }

    /** {@code DurationKind} → 契约 {@code durationKind}（枚举名小写）。 */
    @NotNull
    public static String durationKindOf(@NotNull DurationKind kind) {
        return switch (kind) {
            case EXECUTION -> "execution";
            case APPROXIMATE -> "approximate";
        };
    }

    // ------------------------------------------------------------------
    // 派生字段
    // ------------------------------------------------------------------

    /**
     * 置信度（{@code exact | partial | unresolved}）——原版 {@code LogSqlEntry} <b>没有</b>这个字段，故按可机检规则派生：
     *
     * <ul>
     *   <li>{@code restoredSql} 为<b>空串</b> → {@code unresolved}（对应契约不变量 I1：{@code unresolved ⇒ sql == ""}；
     *       错误行/无可执行 SQL 的条目）；</li>
     *   <li>{@code restoredSql} 非空但只有空白，或含<b>未被引号包裹的裸 {@code ?}</b> → {@code partial}
     *       （还有参数没填回）；</li>
     *   <li>其余 → {@code exact}。</li>
     * </ul>
     *
     * <p>裸占位符判定<b>跳过</b>单引号字面量（{@code ''} 转义）与双引号标识符——{@code 'what?'} 里的问号不是
     * 占位符；未闭合字面量按「判不出来」处理（返回 false，不猜 partial）。扫描手写、不建 {@code Regex}
     * （仓内 {@code InFunctionRegexSourceScanTest} 禁止函数内现编 Pattern）。</p>
     */
    @NotNull
    public static String confidenceOf(@NotNull LogSqlEntry entry) {
        String sql = entry.restoredSql();
        if (sql.isEmpty()) return "unresolved";
        if (sql.isBlank()) return "partial";
        return hasBarePlaceholder(sql) ? "partial" : "exact";
    }

    /** 契约 {@code class}：unresolved 条目按 {@code errorText} 给 {@code error}/{@code other}，其余取 {@code statementType} 的映射。 */
    @NotNull
    public static String contractClassOf(@NotNull LogSqlEntry entry) {
        if ("unresolved".equals(confidenceOf(entry))) {
            return entry.errorText() != null ? "error" : "other";
        }
        return classOf(entry.statementType());
    }

    /** 单个参数（契约 {@code params} 元素）：{@code value} 为 null = SQL null 字面量；{@code type} 为 null = 无类型标注（不猜）。 */
    public record ContractParam(
        /** 参数值文本；null = SQL null 字面量。 */
        @Nullable String value,
        /** 类型标注；null = 无类型标注（不猜）。 */
        @Nullable String type
    ) {
    }

    /** 原版 {@code LogSqlParam(value, type)} 原样投影——<b>保留 type</b>（移植仓 {@code Vec<String>} 只有值）。 */
    @NotNull
    public static List<ContractParam> paramsOf(@NotNull LogSqlEntry entry) {
        List<ContractParam> out = new ArrayList<>(entry.params().size());
        for (LogSqlParam it : entry.params()) {
            out.add(new ContractParam(it.value(), it.type()));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 投影
    // ------------------------------------------------------------------

    /**
     * 投影成契约字段表（键 = {@code contracts/log-entry.schema.json} 的 {@code properties}，<b>逐键对齐</b>；
     * 单测会拿 schema 的键集对账，多键少键都红）。数组缺省一律 {@code []}（不是 {@code null}）。
     */
    @NotNull
    public static Map<String, Object> toContractFields(@NotNull LogSqlEntry entry) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("family", familyOf(entry.source()));
        fields.put("lineNo", entry.sequenceNumber());
        // elvis：logTimestamp 为 null 时回落到捕获时间戳（内层 null 合并，勿漏）
        fields.put("timestampMs", entry.logTimestamp() != null ? entry.logTimestamp() : entry.timestamp());
        fields.put("durationMs", entry.executionTimeMs());
        fields.put("durationKind", entry.durationKind() != null ? durationKindOf(entry.durationKind()) : null);
        fields.put("sql", entry.restoredSql());
        fields.put("rawSql", entry.rawSql());
        fields.put("params", paramJsonList(paramsOf(entry)));
        fields.put("class", contractClassOf(entry));
        fields.put("confidence", confidenceOf(entry));
        fields.put("affectedRows", entry.updateCount());
        fields.put("resultRows", null);
        fields.put("errorText", entry.errorText());
        fields.put("messageKeys", List.of());
        fields.put("dedupeKey", entry.dedupeKey());
        fields.put("nPlusOneKey", entry.structureKey());
        fields.put("sourceFile", entry.sourceFile());
        fields.put("sourceLine", entry.sourceLine());
        fields.put("sourceCandidates", candidateJson(entry));
        fields.put("stackDigest", entry.stackDigest());
        fields.put("threadName", entry.threadName());
        fields.put("sourceFrameFallback", entry.sourceFrameFallback());
        fields.put("sourceFrameJarOnly", entry.sourceFrameJarOnly());
        fields.put("mapperStatement", entry.mapperStatement());
        fields.put("requestTag", entry.requestTag());
        fields.put("databaseName", entry.databaseName());
        fields.put("dialectName", entry.dialectName());
        fields.put("actualSql", entry.actualSql());
        fields.put("captureProvenance", captureProvenanceOf(entry.captureProvenance()));
        fields.put("networkEndpoint", entry.networkEndpoint());
        return fields;
    }

    /**
     * 契约 JSON 文本（手写序列化，零依赖）。
     *
     * <p>出参可直接喂 {@code contracts/log-entry.schema.json} 校验，也是两端对拍的载体
     * （移植仓 {@code LogEntry} 侧做同样投影后逐字段 diff）。</p>
     */
    @NotNull
    public static String toContract(@NotNull LogSqlEntry entry) {
        return Json.write(toContractFields(entry));
    }

    // ------------------------------------------------------------------
    // 内部：契约子对象
    // ------------------------------------------------------------------

    @NotNull
    private static List<Map<String, Object>> paramJsonList(@NotNull List<ContractParam> params) {
        List<Map<String, Object>> out = new ArrayList<>(params.size());
        for (ContractParam param : params) {
            out.add(paramJson(param));
        }
        return out;
    }

    @NotNull
    private static Map<String, Object> paramJson(@NotNull ContractParam param) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("value", param.value());
        out.put("type", param.type());
        return out;
    }

    /**
     * 候选帧：原版 {@code sourceCandidates: List<Pair<String,Int>>} + {@code candidateClasses} +
     * {@code candidateMethods} 三列同栈序 → 契约合成<b>一个</b>数组 {@code [{file, line, class?, method?}]}
     * （agent 协议 {@code cands} 的四列）。旧 agent 事件缺类名/方法列 → 该帧 {@code class}/{@code method}
     * 为 {@code null}（{@code getOrNull} 逐帧取，不猜、不补齐）。
     */
    @NotNull
    private static List<Map<String, Object>> candidateJson(@NotNull LogSqlEntry entry) {
        List<Pair<String, Integer>> candidates = entry.sourceCandidates();
        List<String> classes = entry.candidateClasses();
        List<String> methods = entry.candidateMethods();
        List<Map<String, Object>> out = new ArrayList<>(candidates.size());
        for (int index = 0; index < candidates.size(); index++) {
            Pair<String, Integer> candidate = candidates.get(index);
            Map<String, Object> frame = new LinkedHashMap<>();
            frame.put("file", candidate.getFirst());
            frame.put("line", candidate.getSecond());
            frame.put("class", index < classes.size() ? classes.get(index) : null);
            frame.put("method", index < methods.size() ? methods.get(index) : null);
            out.add(frame);
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 内部：裸占位符扫描
    // ------------------------------------------------------------------

    /** 是否有未被引号包裹的 {@code ?}。手写扫描，不建 {@code Regex}。 */
    private static boolean hasBarePlaceholder(@NotNull String sql) {
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            switch (c) {
                case '\'' -> {
                    i++;
                    boolean closed = false;
                    while (i < n) {
                        if (sql.charAt(i) == '\'') {
                            if (i + 1 < n && sql.charAt(i + 1) == '\'') {
                                i += 2;
                                continue;
                            }
                            closed = true;
                            break;
                        }
                        i++;
                    }
                    if (!closed) return false; // 未闭合字面量：判不出来，不猜 partial
                    i++;
                }

                case '"' -> {
                    i++;
                    boolean closed = false;
                    while (i < n) {
                        if (sql.charAt(i) == '"') {
                            closed = true;
                            break;
                        }
                        i++;
                    }
                    if (!closed) return false;
                    i++;
                }

                case '?' -> {
                    return true;
                }

                default -> i++;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 内部：手写 JSON 序列化（零依赖）
    // ------------------------------------------------------------------

    /** 最小 JSON 写出器：只服务契约字段表（String/Boolean/整型/浮点/null/List/Map）。 */
    private static final class Json {

        private Json() {
        }

        @NotNull
        static String write(@Nullable Object value) {
            StringBuilder out = new StringBuilder(512);
            append(out, value);
            return out.toString();
        }

        private static void append(@NotNull StringBuilder out, @Nullable Object value) {
            if (value == null) {
                out.append("null");
            } else if (value instanceof String text) {
                appendString(out, text);
            } else if (value instanceof Boolean flag) {
                out.append(flag ? "true" : "false");
            } else if (value instanceof Integer || value instanceof Long) {
                out.append(value.toString());
            } else if (value instanceof Double number) {
                out.append(Double.isFinite(number) ? number.toString() : "null");
            } else if (value instanceof Float number) {
                out.append(Float.isFinite(number) ? number.toString() : "null");
            } else if (value instanceof Map<?, ?> map) {
                out.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> item : map.entrySet()) {
                    if (!first) out.append(',');
                    first = false;
                    appendString(out, item.getKey() != null ? item.getKey().toString() : "null");
                    out.append(':');
                    append(out, item.getValue());
                }
                out.append('}');
            } else if (value instanceof Iterable<?> items) {
                out.append('[');
                boolean first = true;
                for (Object item : items) {
                    if (!first) out.append(',');
                    first = false;
                    append(out, item);
                }
                out.append(']');
            } else {
                appendString(out, value.toString());
            }
        }

        private static void appendString(@NotNull StringBuilder out, @NotNull String text) {
            out.append('"');
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    case '\b' -> out.append("\\b");
                    case '\u000C' -> out.append("\\f");
                    default -> {
                        if (c < ' ') {
                            out.append("\\u");
                            String hex = Integer.toHexString(c);
                            out.append("0".repeat(4 - hex.length())).append(hex);
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            out.append('"');
        }
    }
}
