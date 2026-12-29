// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/contract/RenderContract.kt
package cn.song.mybatisplus.visualizer.contract;

import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine;
import cn.song.mybatisplus.visualizer.sql.ParamHint;
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity;
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * U1 渲染契约的<b>原版侧投影器</b>（{@code contracts/render-result.schema.json} 的唯一出口）。
 *
 * <h2>这个文件为什么存在</h2>
 *
 * <p>{@code PreviewResult}（{@code model/PreviewResult.kt}）有 55 个字段，混着<b>展示数据</b>、
 * <b>宿主壳状态</b>（{@code historyEntryId} / {@code originScopeKey}）、<b>面板重渲染模型</b>
 * （{@code previewModel} / {@code batchModel} / {@code xmlModel}）和<b>平台回调</b>（{@code rerender} /
 * {@code statementTypeSwitch} / {@code retryWhenIndexReady} / {@code m2AwaitKey}）。契约只描述「渲染结果」
 * 这一半，本对象是那条<b>唯一投影缝</b>——别处不许再映射一遍（否则「改一处忘一处」的窗口又开了，
 * 这正是 C 报告 §U1 要收掉的形态）。</p>
 *
 * <h2>纯函数纪律（可 headless 直测）</h2>
 *
 * <p>零 {@code com.intellij.*} import、零第三方 JSON 依赖、零副作用：只读 {@link PreviewResult} 的纯数据字段，
 * 手写极小序列化器拼 JSON（同 {@code mcp/McpEnvelope.kt} 的口径）。不碰 PSI、不碰平台类型、不读设置。</p>
 *
 * <h2>两条置信度轴（禁止合并，C 报告 §U1 差异点 1 / 调研报告 §4.7 第 1 条）</h2>
 *
 * <ul>
 *   <li>{@link #project} 的 {@code renderConfidence}（三档）= 「SQL 还原得准不准」，本对象<b>推导</b>它；</li>
 *   <li>{@code dialectConfidence}（四档）= 「方言选得有多硬」，本对象<b>原样透传</b>
 *       {@code PreviewResult.dialectDecision.confidence}（{@code DialectDecisionEngine.Confidence}）。</li>
 * </ul>
 *
 * <p>{@code FALLBACK} 不许映射成 {@code partial}：前者说方言是兜底猜的，后者说 SQL 没还原全，两个问题的答案。</p>
 *
 * <h2>平台回调为什么不在契约里</h2>
 *
 * <p>{@code rerender} / {@code statementTypeSwitch}（面板重算闭包）与 {@code retryWhenIndexReady}
 * （等 smart mode 的闭包）是 <b>PSI/索引就绪回调</b>，不是数据：进契约等于把「必须有 PSI」写进共享形状，
 * 移植仓就再也实现不了这个接口。它们留在宿主壳（原版面板自己挂），本投影器一个都不读。</p>
 *
 * <p>移植注记：master 的 {@code object RenderContract} 落 Java 全 static（{@code INSTANCE} 一并保留）；
 * 同文件两个顶层函数（{@code private fun severityToken} 与 {@code internal fun PerfWarning.toContractWarning}）
 * 按写集约定内联为 {@link #toContractWarning} / {@link #severityToken} 两个静态方法（原 Kotlin 侧
 * {@code PerfWarning.toContractWarning()} 的唯一调用点即本文件的 {@code project}）。</p>
 */
public final class RenderContract {

    public static final RenderContract INSTANCE = new RenderContract();

    private RenderContract() {
    }

    // ------------------------------------------------------------------
    // 词表（契约枚举的线上形态；值域登记在 contracts/vocabulary.json）
    // ------------------------------------------------------------------

    /** 全部占位/条件已解析。 */
    public static final String EXACT = "exact";

    /** 产出了 SQL，但有未解析参数或告警——可用但不完整。 */
    public static final String PARTIAL = "partial";

    /** 拿不到 SQL（硬不变量：{@code sql == null}）。 */
    public static final String UNRESOLVED = "unresolved";

    /** 告警族：性能规则命中。 */
    public static final String KIND_PERF = "perf";

    /** 告警族：渲染过程告警（原版 {@code warning} 横幅走这一族）。 */
    public static final String KIND_RENDER = "render";

    /** 告警族：写风险 / {@code ${}} 直替风险（原版投影器当前不产出，留给结构化风险链）。 */
    public static final String KIND_RISK = "risk";

    /** 严重度线上形态：<b>小写</b>（移植仓 {@code Severity} 口径；原版 {@link PerfSeverity} 逐值小写化）。 */
    public static final String SEVERITY_ERROR = "error";
    public static final String SEVERITY_WARN = "warn";
    public static final String SEVERITY_INFO = "info";

    /**
     * 原版 {@code warning} 散文的横幅键——<b>取既有键，不新增键</b>（{@code MpSqlVisualizerBundle.properties}）：
     * {@code panel.banner.renderFailed} = 「⚠ 预览未完整还原 — {0}」，{@code {0}} 就是这个散文；
     * {@code panel.banner.renderNote} = 「ℹ 说明 — {0}」，用于 {@code informationalWarning} 的信息级横幅。
     */
    public static final String KEY_BANNER_RENDER_FAILED = "panel.banner.renderFailed";
    public static final String KEY_BANNER_RENDER_NOTE = "panel.banner.renderNote";

    /** U1 唯一的失败码（登记在 {@code contracts/vocabulary.json} 的 {@code errorCodes}）。 */
    public static final String ERROR_CODE_RENDER_UNRESOLVED = "render_unresolved";

    /**
     * 原版 {@code checkSql} 的 finding kind（<b>UpperSnake</b>，{@code execute/UnboundedWriteDetector.kt:48}）
     * → 契约 {@code ruleId}（小写下划线）。与 {@code contracts/vocabulary.json} 的 {@code findingKinds}
     * <b>必须逐条一致</b>（单测钉住两侧同长同值，防这张表与登记表静默分叉）。
     *
     * <p>三处刻意的不对称，照实记录（不做「看起来更整齐」的改写）：</p>
     * <ol>
     *   <li>{@code TAUTOLOGY} → {@code unbounded_always_true}：原版一种 kind 覆盖「恒真谓词」与「自比较
     *       {@code a = a}」，移植仓把自比较拆成 {@code unbounded_self_compare}；本端<b>分不出来</b>，不许猜。</li>
     *   <li>{@code SUBQUERY} → {@code unbounded_subquery_only}：原版口径仍是「仅提示、不算 dangerous」，映射不改语义。</li>
     *   <li>{@code PARSE_FAILED} → {@code unbounded_parse_failure}：fail-closed，两侧同义。</li>
     * </ol>
     */
    public static final Map<String, String> FINDING_KIND_RULE_IDS;

    static {
        Map<String, String> ids = new LinkedHashMap<>();
        ids.put("MISSING_WHERE", "missing_where");
        ids.put("TAUTOLOGY", "unbounded_always_true");
        ids.put("OR_TAUTOLOGY", "unbounded_or_true");
        ids.put("LIKE_WILDCARD", "unbounded_like_wildcard");
        ids.put("NO_COLUMN_REF", "unbounded_no_column");
        ids.put("SUBQUERY", "unbounded_subquery_only");
        ids.put("PARSE_FAILED", "unbounded_parse_failure");
        FINDING_KIND_RULE_IDS = Collections.unmodifiableMap(ids);
    }

    /**
     * finding kind 归一化：{@code MISSING_WHERE} → {@code missing_where}（{@code checkSql} 的
     * {@code findings[].kind} 用）。
     *
     * <p>行为：先按 {@link #FINDING_KIND_RULE_IDS} 查映射（大小写不敏感，故<b>已是契约 id 的入参原样回来</b>——
     * {@code missing_where} → {@code missing_where}，幂等）；查不到就小写化（未登记的新 kind 也得到稳定形态，
     * 而不是原样 UpperSnake 混进 ruleId 命名空间）。</p>
     */
    @NotNull
    public static String normalizeFindingKind(@NotNull String upperSnake) {
        String mapped = FINDING_KIND_RULE_IDS.get(upperSnake.toUpperCase(Locale.ROOT));
        return mapped != null ? mapped : upperSnake.toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------
    // 契约数据（只映射 schema 里有的字段；schema 之外的字段一律不存在）
    // ------------------------------------------------------------------

    /** 一条参数：原版 {@code unresolvedParams}（待填来源）与移植仓已确定值共用一种元素形状。 */
    public record RenderParam(
        /** 参数来源（{@code unresolvedParams} 里的原样文本）；null = 已确定值档不写来源。 */
        @Nullable String source,
        /** 回填提示词元（{@code quote}/{@code like}/{@code in_list}/{@code temporal}）；null = 无提示。 */
        @Nullable String hint,
        /** 已确定的值文本；null = 未定值。 */
        @Nullable String value,
        /** 值类型标注；null = 无标注（不猜）。 */
        @Nullable String type,
        /** 是否仍未解析（true 时出参带 {@code unresolved:true}）。 */
        boolean unresolved
    ) {
        /** Kotlin 全默认参等价形态（source/hint/value/type 缺省 null、unresolved 缺省 false）。 */
        public RenderParam() {
            this(null, null, null, null, false);
        }
    }

    /** 一条告警（形状固定，见 schema {@code $defs/warning}）。 */
    public record Warning(
        /** 严重度线上形态（{@link #SEVERITY_ERROR}/{@link #SEVERITY_WARN}/{@link #SEVERITY_INFO}）。 */
        @NotNull String severity,
        /** i18n 消息键（既有键，不新增）。 */
        @NotNull String messageKey,
        /** 告警族（{@link #KIND_PERF}/{@link #KIND_RENDER}/{@link #KIND_RISK}）。 */
        @NotNull String kind,
        /** 消息键实参（原版 {@code warning} 的本地化散文走 args[0]）。 */
        @NotNull List<String> args,
        /** 契约 {@code ruleId}（小写下划线）；null = 非规则告警。 */
        @Nullable String ruleId,
        /** 行号；null = 无行号（-1 是原版「未知行号」实值，不得改写成 null）。 */
        @Nullable Integer line
    ) {
        /** Kotlin 尾默认参等价重载：args 缺省空表、ruleId/line 缺省 null。 */
        public Warning(@NotNull String severity, @NotNull String messageKey, @NotNull String kind) {
            this(severity, messageKey, kind, List.of(), null, null);
        }
    }

    /** 分页后处理（原版 {@code countSql} / {@code paginationLimitLine} / {@code paginationLimitClause} 的投影）。 */
    public record Pagination(
        /** COUNT 语句文本；null = 无。 */
        @Nullable String countSql,
        /** 分页尾段行；null = 无。 */
        @Nullable String limitLine,
        /** 分页子句视图；null = 无。 */
        @Nullable LimitClauseView limitClause,
        /** 分页参数来源列表。 */
        @NotNull List<String> paramSources
    ) {
        /** Kotlin 尾默认参等价重载：paramSources 缺省空表。 */
        public Pagination(@Nullable String countSql, @Nullable String limitLine, @Nullable LimitClauseView limitClause) {
            this(countSql, limitLine, limitClause, List.of());
        }
    }

    /** {@code LimitClause} 的视图：字面量取 {@code Literal.raw}，运行期占位渲染为 {@code ?}。 */
    public record LimitClauseView(
        /** OFFSET 渲染文本；null = 无 OFFSET。 */
        @Nullable String offset,
        /** 行数渲染文本（必填；占位渲染为 {@code ?}）。 */
        @NotNull String count
    ) {
    }

    /** 方言判定证据（U3；只带方言名/来源/候选 id，<b>不含</b> URL 与凭据）。 */
    public record DialectDecisionView(
        /** 判定状态名（{@code DialectDecisionEngine.Status} 枚举名）。 */
        @NotNull String status,
        /** 判定出的方言名；null = 未定。 */
        @Nullable String dialect,
        /** 置信度枚举名（四档，原样透传）。 */
        @NotNull String confidence,
        /** 证据来源枚举名；null = 无。 */
        @Nullable String source,
        /** 候选数据源 id 列表。 */
        @NotNull List<String> dataSourceIds,
        /** 证据来源枚举名列表。 */
        @NotNull List<String> evidence,
        /** 兼容兜底方言名；null = 无。 */
        @Nullable String compatibilityFallbackName
    ) {
        /** Kotlin 尾默认参等价重载：dataSourceIds/evidence 缺省空表、compatibilityFallbackName 缺省 null。 */
        public DialectDecisionView(
            @NotNull String status,
            @Nullable String dialect,
            @NotNull String confidence,
            @Nullable String source
        ) {
            this(status, dialect, confidence, source, List.of(), List.of(), null);
        }
    }

    /** 失败模型（与 U7 信封同形）。 */
    public record ErrorView(
        /** 契约错误码（小写下划线）。 */
        @NotNull String code,
        /** i18n 消息键。 */
        @NotNull String messageKey,
        /** agent 可读原因；null = 无。 */
        @Nullable String detail
    ) {
        /** Kotlin 尾默认参等价重载：detail 缺省 null。 */
        public ErrorView(@NotNull String code, @NotNull String messageKey) {
            this(code, messageKey, null);
        }
    }

    /**
     * 统一渲染结果。字段顺序即 {@link #toJson} 的输出顺序（固定，便于对拍逐字节 diff）。
     *
     * <p>缺省语义（与 schema 的 {@code description} 一致）：数组缺省 {@code []}；可选标量 {@code null} 即省略——
     * <b>只有 {@code sql} 与 {@code dialectConfidence} 恒出</b>（{@code null} 在这里是事实，不是缺省：
     * {@code sql == null} 是 {@code unresolved} 的不变量载体，{@code dialectConfidence == null} 是「本次没有
     * 方言判定证据」这个第二个轴的答案；把它省掉会让人误以为该轴缺省成 {@code EXACT}）。</p>
     */
    public record RenderResult(
        /** 是否产出了可用 SQL（{@code sql != null}）。 */
        boolean ok,
        /** 渲染置信度（{@link #EXACT}/{@link #PARTIAL}/{@link #UNRESOLVED}）。 */
        @NotNull String renderConfidence,
        /** 还原出的 SQL；{@code null} 是 {@code unresolved} 的不变量载体。 */
        @Nullable String sql,
        /** 方言置信度（四档枚举名，原样透传）；恒出，可为 null。 */
        @Nullable String dialectConfidence,
        /** 参数列表。 */
        @NotNull List<RenderParam> params,
        /** 告警列表（banner 族在前、perf 族在后）。 */
        @NotNull List<Warning> warnings,
        /** 转换降级说明（自由文本，无 key）。 */
        @NotNull List<String> notes,
        /** 派生字段：= warnings 的 messageKey 去重（保持首次出现顺序）。 */
        @NotNull List<String> messageKeys,
        /** 紧凑 SQL；null = 无或未产出。 */
        @Nullable String compactSql,
        /** 渲染用方言名；null = 未定。 */
        @Nullable String dialect,
        /** 方言判定证据视图；null = 无判定。 */
        @Nullable DialectDecisionView dialectDecision,
        /** 是否含 {@code ${}} 直替片段。 */
        boolean hasDollarRawSegments,
        /** {@code ${}} 直替片段数。 */
        int dollarRawCount,
        /** 分页后处理；null = 未分页。 */
        @Nullable Pagination pagination,
        /** 表名；null = 未知。 */
        @Nullable String tableName,
        /** Wrapper 类型枚举名；null = 非 Wrapper 链。 */
        @Nullable String wrapperType,
        /** 调用栈摘要；null = 无。 */
        @Nullable String stackDigest,
        /** 线程名；null = 无。 */
        @Nullable String threadName,
        /** 历史指纹种子；null = 无。 */
        @Nullable String historyFingerprintSeed,
        /** 失败模型；{@code sql == null} 时必出，其余为 null。 */
        @Nullable ErrorView error
    ) {
    }

    // ------------------------------------------------------------------
    // 投影（唯一出口）
    // ------------------------------------------------------------------

    /**
     * {@code PreviewResult} → 契约结果。<b>纯函数</b>：同样的入参永远同样的出参。
     *
     * <h3>{@code renderConfidence} 推导（照 C 报告 §U1 的草案原文，只降不升）</h3>
     *
     * <ul>
     *   <li>{@code sql} 空白（失败/空 SQL）→ {@link #UNRESOLVED} + {@code sql = null} + {@code error}
     *       （C：「失败/空 SQL ⇒ unresolved」）；</li>
     *   <li>有 {@code unresolvedParams} 或有 {@code warning} → {@link #PARTIAL}
     *       （C：「有未解析参数或 warning/部分标记 ⇒ partial」）；</li>
     *   <li>其余 → {@link #EXACT}（C：「其余 exact」）。</li>
     * </ul>
     *
     * <p>两条刻意<b>不</b>升格的边界（宁可保守，不许把 partial 说成 exact）：</p>
     * <ol>
     *   <li>{@code informationalWarning = true}（横幅是 ℹ 而非 ⚠）<b>不</b>把 {@code partial} 升回 {@code exact}
     *       ——{@code warning} 非空就是「有话说」，{@code severity} 已经把 ℹ/⚠ 的差别表达在告警元素里了；</li>
     *   <li>{@code degradations} 非空<b>不</b>额外触发 {@code partial}：那是「转换降级说明」，纳入判据属行为变更，
     *       C 报告 §5.1「风险与止损」明确要求 confidence 推导单独立项，本车道不做。它们照实进
     *       {@code RenderResult.notes}（自由文本，无 key），不吞掉。</li>
     * </ol>
     */
    @NotNull
    public static RenderResult project(@NotNull PreviewResult result) {
        String sql = takeIfNotBlank(result.getSql());
        // k2j 的 PreviewResult 未对 unresolvedParams 做空集合归一（Kotlin 侧是非空 List），此处显式兜空
        List<String> unresolved = result.getUnresolvedParams() != null ? result.getUnresolvedParams() : List.of();
        String renderConfidence;
        if (sql == null) {
            renderConfidence = UNRESOLVED;
        } else if (!unresolved.isEmpty() || result.getWarning() != null) {
            renderConfidence = PARTIAL;
        } else {
            renderConfidence = EXACT;
        }

        // 告警：banner（render 族）在前、perf 在后——面板就是这个阅读顺序，顺序固定便于对拍。
        List<Warning> warnings = new ArrayList<>();
        String prose = result.getWarning();
        if (prose != null) {
            warnings.add(new Warning(
                result.isInformationalWarning() ? SEVERITY_INFO : SEVERITY_WARN,
                result.isInformationalWarning() ? KEY_BANNER_RENDER_NOTE : KEY_BANNER_RENDER_FAILED,
                KIND_RENDER,
                // 原版 warning 是**已本地化的散文**（不是 key），故进 args[0]——正好对上横幅键的
                // {0} 占位（BundlePlaceholderArityTest 已把「键与实参个数」钉住）。契约不新增消息键。
                List.of(prose),
                null,
                null));
        }
        List<PerfWarning> perfWarnings = result.getPerfWarnings();
        if (perfWarnings != null) {
            for (PerfWarning perf : perfWarnings) {
                warnings.add(toContractWarning(perf));
            }
        }

        List<String> unresolved = result.getUnresolvedParams() != null ? result.getUnresolvedParams() : List.of();
        List<ParamHint> hints = result.getParamHints();
        List<RenderParam> params = new ArrayList<>(unresolved.size());
        for (int index = 0; index < unresolved.size(); index++) {
            ParamHint hint = hints != null && index < hints.size() ? hints.get(index) : null;
            params.add(new RenderParam(unresolved.get(index), hintToken(hint), null, null, true));
        }

        Pagination pagination = paginationOf(result);

        List<String> notes = new ArrayList<>();
        for (String note : result.getDegradations()) {
            if (note != null && !note.isBlank()) notes.add(note);
        }

        // 派生字段：= warnings 的 messageKey 去重（保持首次出现顺序）。下游**不得**另算一遍。
        List<String> messageKeys = new ArrayList<>();
        for (Warning warning : warnings) {
            if (!messageKeys.contains(warning.messageKey())) messageKeys.add(warning.messageKey());
        }

        String compactSql = sql == null ? null : takeIfNotBlank(result.getCompactSql());
        String dialect = result.getRenderedDialect() != null ? result.getRenderedDialect().name() : null;
        String wrapperType = result.getWrapperType() != null ? result.getWrapperType().name() : null;
        DialectDecisionEngine.Decision decision = result.getDialectDecision();

        ErrorView error = null;
        if (sql == null) {
            error = new ErrorView(
                ERROR_CODE_RENDER_UNRESOLVED,
                // 取既有横幅键：{0} = 原因（有 warning 散文就用它，否则一句固定说明）
                KEY_BANNER_RENDER_FAILED,
                result.getWarning() != null ? result.getWarning() : "sql is empty");
        }

        return new RenderResult(
            sql != null,
            renderConfidence,
            sql,
            decision != null ? decision.confidence().name() : null,
            params,
            warnings,
            notes,
            messageKeys,
            compactSql,
            dialect,
            decision != null ? decisionOf(decision) : null,
            result.isHasDollarRawSegments(),
            result.getDollarRawCount(),
            pagination,
            result.getTableName(),
            wrapperType,
            result.getStackDigest(),
            result.getThreadName(),
            result.getHistoryFingerprintSeed(),
            error);
    }

    /** 投影 + 序列化（宿主壳/对拍夹具的唯一入口）。 */
    @NotNull
    public static String toContract(@NotNull PreviewResult result) {
        return toJson(project(result));
    }

    // ------------------------------------------------------------------
    // 投影助手
    // ------------------------------------------------------------------

    /** Kotlin {@code takeIf { it.isNotBlank() }} 的 Java 等价体（含 null 安全）。 */
    @Nullable
    private static String takeIfNotBlank(@Nullable String text) {
        return text != null && !text.isBlank() ? text : null;
    }

    /**
     * 回填提示 → 一个词元。原版 {@link ParamHint} 有 4 个并列维度（quote / likePosition / inList / temporal），
     * 契约只带一个词元（面板参数表单的细节属宿主壳，不进共享形状）；优先级写死为
     * quote > like > in_list > temporal，无提示则不带（<b>不猜</b>）。
     */
    @Nullable
    private static String hintToken(@Nullable ParamHint hint) {
        if (hint == null) return null;
        if (Boolean.TRUE.equals(hint.getQuote())) return "quote";
        if (hint.getLikePosition() != null) return "like";
        if (hint.isInList()) return "in_list";
        if (hint.isTemporal()) return "temporal";
        return null;
    }

    /** {@code SqlValue} 只有 {@code Literal}/{@code Placeholder} 两支，{@code Placeholder} 在 SQL 里就渲染成 {@code ?}。 */
    @Nullable
    private static String renderValue(@Nullable SqlValue value) {
        if (value == null) return null;
        if (value instanceof SqlValue.Literal literal) return literal.getRaw();
        if (value instanceof SqlValue.Placeholder) return "?";
        // sealed 只有两支，走到这里说明类型层级变了——照实抛出（Kotlin 侧是编译期穷尽）
        throw new IllegalStateException("unsupported SqlValue: " + value);
    }

    @NotNull
    private static LimitClauseView limitClauseOf(@NotNull LimitClause clause) {
        String count = renderValue(clause.getCount());
        return new LimitClauseView(renderValue(clause.getOffset()), count != null ? count : "?");
    }

    /** 四路信号全空 ⇒ 不出现 {@code pagination}（缺失 = 未分页，schema 如此约定）。 */
    @Nullable
    private static Pagination paginationOf(@NotNull PreviewResult result) {
        LimitClause clause = result.getPaginationLimitClause();
        String countSql = result.getCountSql();
        String limitLine = result.getPaginationLimitLine();
        List<String> sources = result.getPaginationParamSources();
        if (clause == null && countSql == null && limitLine == null && sources.isEmpty()) return null;
        return new Pagination(countSql, limitLine, clause != null ? limitClauseOf(clause) : null, sources);
    }

    @NotNull
    private static DialectDecisionView decisionOf(@NotNull DialectDecisionEngine.Decision decision) {
        List<String> evidence = new ArrayList<>(decision.evidence().size());
        for (DialectDecisionEngine.Source item : decision.evidence()) {
            evidence.add(item.name());
        }
        return new DialectDecisionView(
            decision.status().name(),
            decision.dialectName(),
            decision.confidence().name(),
            decision.source() != null ? decision.source().name() : null,
            decision.dataSourceIds(),
            evidence,
            decision.compatibilityFallbackName());
    }

    /**
     * {@link PerfWarning} → 契约告警（{@code kind:"perf"}）。集中一处，免得调用点手抄 6 个字段时漏掉
     * {@code args}（移植仓正是这样把 args 丢掉的，C 报告 §U1 差异点 2）。
     *
     * <p>{@code ruleId} 过一次 {@link #normalizeFindingKind}：原版 perf 规则的 id 本来就是契约小写形态
     * （映射恒等），但有人拿 finding kind 当 ruleId 传时也能归一到同一命名空间。{@code line} 照实透传——
     * {@code -1} 是原版「未知行号」的实值，不得改写成 {@code null}（丢掉「明确说不知道」）或 {@code 0}
     * （会被读成第 0 行）。</p>
     */
    @NotNull
    public static Warning toContractWarning(@NotNull PerfWarning warning) {
        return new Warning(
            severityToken(warning.getSeverity()),
            warning.getMessageKey(),
            KIND_PERF,
            warning.getMessageArgs(),
            normalizeFindingKind(warning.getRuleId()),
            warning.getLine());
    }

    /** 严重度逐值映射（<b>不靠枚举名小写化</b>：原版枚举名改了也不该把线上值域改掉）。 */
    @NotNull
    private static String severityToken(@NotNull PerfSeverity severity) {
        return switch (severity) {
            case ERROR -> SEVERITY_ERROR;
            case WARN -> SEVERITY_WARN;
            case INFO -> SEVERITY_INFO;
        };
    }

    // ------------------------------------------------------------------
    // 极小 JSON 序列化（零依赖；与 McpEnvelope 同口径：camelCase 键、null 省略、UTF-8 原样）
    // ------------------------------------------------------------------

    /**
     * 序列化。键顺序 = {@link RenderResult} 的声明顺序（固定顺序 ⇒ 对拍可逐字节 diff）。
     *
     * <p>省略规则：{@code null} 的<b>可选</b>字段省略；{@code sql} 与 {@code dialectConfidence} 恒出
     * （可为 {@code null}）；数组恒出（缺省 {@code []}，不写 {@code null}）。</p>
     */
    @NotNull
    public static String toJson(@NotNull RenderResult result) {
        StringBuilder sb = new StringBuilder(512);
        sb.append('{');
        // Kotlin buildString 里的 var first + 局部 fun field 的 Java 等价承载（数组盒装以在辅助方法间共享）
        boolean[] first = {true};

        openField(sb, first, "ok");
        sb.append(result.ok());
        openField(sb, first, "renderConfidence");
        appendString(sb, result.renderConfidence());
        openField(sb, first, "sql");
        appendNullableString(sb, result.sql());
        openField(sb, first, "dialectConfidence");
        appendNullableString(sb, result.dialectConfidence());
        if (result.compactSql() != null) {
            openField(sb, first, "compactSql");
            appendString(sb, result.compactSql());
        }
        openField(sb, first, "params");
        sb.append('[');
        for (int index = 0; index < result.params().size(); index++) {
            if (index > 0) sb.append(',');
            appendParam(sb, result.params().get(index));
        }
        sb.append(']');
        openField(sb, first, "warnings");
        sb.append('[');
        for (int index = 0; index < result.warnings().size(); index++) {
            if (index > 0) sb.append(',');
            appendWarning(sb, result.warnings().get(index));
        }
        sb.append(']');
        openField(sb, first, "messageKeys");
        appendStringArray(sb, result.messageKeys());
        openField(sb, first, "notes");
        appendStringArray(sb, result.notes());
        if (result.dialect() != null) {
            openField(sb, first, "dialect");
            appendString(sb, result.dialect());
        }
        if (result.dialectDecision() != null) {
            openField(sb, first, "dialectDecision");
            appendDecision(sb, result.dialectDecision());
        }
        openField(sb, first, "hasDollarRawSegments");
        sb.append(result.hasDollarRawSegments());
        openField(sb, first, "dollarRawCount");
        sb.append(result.dollarRawCount());
        if (result.pagination() != null) {
            openField(sb, first, "pagination");
            appendPagination(sb, result.pagination());
        }
        if (result.tableName() != null) {
            openField(sb, first, "tableName");
            appendString(sb, result.tableName());
        }
        if (result.wrapperType() != null) {
            openField(sb, first, "wrapperType");
            appendString(sb, result.wrapperType());
        }
        if (result.stackDigest() != null) {
            openField(sb, first, "stackDigest");
            appendString(sb, result.stackDigest());
        }
        if (result.threadName() != null) {
            openField(sb, first, "threadName");
            appendString(sb, result.threadName());
        }
        if (result.historyFingerprintSeed() != null) {
            openField(sb, first, "historyFingerprintSeed");
            appendString(sb, result.historyFingerprintSeed());
        }
        if (result.error() != null) {
            openField(sb, first, "error");
            appendError(sb, result.error());
        }
        sb.append('}');
        return sb.toString();
    }

    /** 对象字段开写：非首字段先补逗号，再写 {@code "name":}。 */
    private static void openField(@NotNull StringBuilder sb, @NotNull boolean[] first, @NotNull String name) {
        if (!first[0]) sb.append(',');
        first[0] = false;
        appendString(sb, name);
        sb.append(':');
    }

    private static void appendParam(@NotNull StringBuilder sb, @NotNull RenderParam param) {
        sb.append('{');
        boolean[] inner = {true};
        if (param.source() != null) {
            openField(sb, inner, "source");
            appendString(sb, param.source());
        }
        if (param.hint() != null) {
            openField(sb, inner, "hint");
            appendString(sb, param.hint());
        }
        if (param.value() != null) {
            openField(sb, inner, "value");
            appendNullableString(sb, param.value());
        }
        if (param.type() != null) {
            openField(sb, inner, "type");
            appendNullableString(sb, param.type());
        }
        if (param.unresolved()) {
            openField(sb, inner, "unresolved");
            sb.append(true);
        }
        sb.append('}');
    }

    private static void appendWarning(@NotNull StringBuilder sb, @NotNull Warning warning) {
        sb.append('{');
        boolean[] inner = {true};
        if (warning.ruleId() != null) {
            openField(sb, inner, "ruleId");
            appendString(sb, warning.ruleId());
        }
        openField(sb, inner, "severity");
        appendString(sb, warning.severity());
        openField(sb, inner, "messageKey");
        appendString(sb, warning.messageKey());
        openField(sb, inner, "args");
        appendStringArray(sb, warning.args());
        if (warning.line() != null) {
            openField(sb, inner, "line");
            sb.append(warning.line());
        }
        openField(sb, inner, "kind");
        appendString(sb, warning.kind());
        sb.append('}');
    }

    private static void appendDecision(@NotNull StringBuilder sb, @NotNull DialectDecisionView decision) {
        sb.append('{');
        boolean[] inner = {true};
        openField(sb, inner, "status");
        appendString(sb, decision.status());
        openField(sb, inner, "dialect");
        appendNullableString(sb, decision.dialect());
        openField(sb, inner, "confidence");
        appendString(sb, decision.confidence());
        openField(sb, inner, "source");
        appendNullableString(sb, decision.source());
        openField(sb, inner, "dataSourceIds");
        appendStringArray(sb, decision.dataSourceIds());
        openField(sb, inner, "evidence");
        appendStringArray(sb, decision.evidence());
        if (decision.compatibilityFallbackName() != null) {
            openField(sb, inner, "compatibilityFallbackName");
            appendString(sb, decision.compatibilityFallbackName());
        }
        sb.append('}');
    }

    private static void appendPagination(@NotNull StringBuilder sb, @NotNull Pagination pagination) {
        sb.append('{');
        boolean[] inner = {true};
        if (pagination.countSql() != null) {
            openField(sb, inner, "countSql");
            appendString(sb, pagination.countSql());
        }
        if (pagination.limitLine() != null) {
            openField(sb, inner, "limitLine");
            appendString(sb, pagination.limitLine());
        }
        if (pagination.limitClause() != null) {
            LimitClauseView clause = pagination.limitClause();
            openField(sb, inner, "limitClause");
            sb.append('{');
            if (clause.offset() != null) {
                appendString(sb, "offset");
                sb.append(':');
                appendString(sb, clause.offset());
                sb.append(',');
            }
            appendString(sb, "count");
            sb.append(':');
            appendString(sb, clause.count());
            sb.append('}');
        }
        if (!pagination.paramSources().isEmpty()) {
            openField(sb, inner, "paramSources");
            appendStringArray(sb, pagination.paramSources());
        }
        sb.append('}');
    }

    private static void appendError(@NotNull StringBuilder sb, @NotNull ErrorView error) {
        sb.append('{');
        appendString(sb, "code");
        sb.append(':');
        appendString(sb, error.code());
        sb.append(',');
        appendString(sb, "messageKey");
        sb.append(':');
        appendString(sb, error.messageKey());
        if (error.detail() != null) {
            sb.append(',');
            appendString(sb, "detail");
            sb.append(':');
            appendString(sb, error.detail());
        }
        sb.append('}');
    }

    /** JSON 字符串数组。 */
    private static void appendStringArray(@NotNull StringBuilder sb, @NotNull List<String> items) {
        sb.append('[');
        for (int index = 0; index < items.size(); index++) {
            if (index > 0) sb.append(',');
            appendString(sb, items.get(index));
        }
        sb.append(']');
    }

    private static void appendNullableString(@NotNull StringBuilder sb, @Nullable String value) {
        if (value == null) sb.append("null");
        else appendString(sb, value);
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
