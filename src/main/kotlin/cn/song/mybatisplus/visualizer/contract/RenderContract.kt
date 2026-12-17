package cn.song.mybatisplus.visualizer.contract

import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning

/**
 * U1 渲染契约的**原版侧投影器**（`contracts/render-result.schema.json` 的唯一出口）。
 *
 * ## 这个文件为什么存在
 *
 * `PreviewResult`（`model/PreviewResult.kt`）有 55 个字段，混着**展示数据**、**宿主壳状态**
 * （`historyEntryId` / `originScopeKey`）、**面板重渲染模型**（`previewModel` / `batchModel` /
 * `xmlModel`）和**平台回调**（`rerender` / `statementTypeSwitch` / `retryWhenIndexReady` /
 * `m2AwaitKey`）。契约只描述「渲染结果」这一半，本对象是那条**唯一投影缝**——别处不许再映射一遍
 * （否则「改一处忘一处」的窗口又开了，这正是 C 报告 §U1 要收掉的形态）。
 *
 * ## 纯函数纪律（可 headless 直测）
 *
 * 零 `com.intellij.*` import、零第三方 JSON 依赖、零副作用：只读 [PreviewResult] 的纯数据字段，
 * 手写极小序列化器拼 JSON（同 `mcp/McpEnvelope.kt` 的口径）。不碰 PSI、不碰平台类型、不读设置。
 *
 * ## 两条置信度轴（禁止合并，C 报告 §U1 差异点 1 / 调研报告 §4.7 第 1 条）
 *
 * - [renderConfidence]（三档）= 「SQL 还原得准不准」，本对象**推导**它（见 [project] 的注释）；
 * - [dialectConfidence]（四档）= 「方言选得有多硬」，本对象**原样透传**
 *   `PreviewResult.dialectDecision.confidence`（`DialectDecisionEngine.Confidence`）。
 *
 * `FALLBACK` 不许映射成 `partial`：前者说方言是兜底猜的，后者说 SQL 没还原全，两个问题的答案。
 *
 * ## 平台回调为什么不在契约里
 *
 * `rerender` / `statementTypeSwitch`（面板重算闭包）与 `retryWhenIndexReady`（等 smart mode 的闭包）
 * 是 **PSI/索引就绪回调**，不是数据：进契约等于把「必须有 PSI」写进共享形状，移植仓就再也实现不了
 * 这个接口。它们留在宿主壳（原版面板自己挂），本投影器一个都不读。
 */
object RenderContract {

    // ------------------------------------------------------------------
    // 词表（契约枚举的线上形态；值域登记在 contracts/vocabulary.json）
    // ------------------------------------------------------------------

    /** 全部占位/条件已解析。 */
    const val EXACT = "exact"

    /** 产出了 SQL，但有未解析参数或告警——可用但不完整。 */
    const val PARTIAL = "partial"

    /** 拿不到 SQL（硬不变量：`sql == null`）。 */
    const val UNRESOLVED = "unresolved"

    /** 告警族：性能规则命中。 */
    const val KIND_PERF = "perf"

    /** 告警族：渲染过程告警（原版 `warning` 横幅走这一族）。 */
    const val KIND_RENDER = "render"

    /** 告警族：写风险 / `${}` 直替风险（原版投影器当前不产出，留给结构化风险链）。 */
    const val KIND_RISK = "risk"

    /** 严重度线上形态：**小写**（移植仓 `Severity` 口径；原版 [PerfSeverity] 逐值小写化）。 */
    const val SEVERITY_ERROR = "error"
    const val SEVERITY_WARN = "warn"
    const val SEVERITY_INFO = "info"

    /**
     * 原版 `warning` 散文的横幅键——**取既有键，不新增键**（`MpSqlVisualizerBundle.properties`）：
     * `panel.banner.renderFailed` = 「⚠ 预览未完整还原 — {0}」，`{0}` 就是这个散文；
     * `panel.banner.renderNote` = 「ℹ 说明 — {0}」，用于 `informationalWarning` 的信息级横幅。
     */
    const val KEY_BANNER_RENDER_FAILED = "panel.banner.renderFailed"
    const val KEY_BANNER_RENDER_NOTE = "panel.banner.renderNote"

    /** U1 唯一的失败码（登记在 `contracts/vocabulary.json` 的 `errorCodes`）。 */
    const val ERROR_CODE_RENDER_UNRESOLVED = "render_unresolved"

    /**
     * 原版 `checkSql` 的 finding kind（**UpperSnake**，`execute/UnboundedWriteDetector.kt:48`）
     * → 契约 `ruleId`（小写下划线）。与 `contracts/vocabulary.json` 的 `findingKinds` **必须逐条一致**
     * （单测钉住两侧同长同值，防这张表与登记表静默分叉）。
     *
     * 三处刻意的不对称，照实记录（不做「看起来更整齐」的改写）：
     *  1. `TAUTOLOGY` → `unbounded_always_true`：原版一种 kind 覆盖「恒真谓词」与「自比较 `a = a`」，
     *     移植仓把自比较拆成 `unbounded_self_compare`；本端**分不出来**，不许猜。
     *  2. `SUBQUERY` → `unbounded_subquery_only`：原版口径仍是「仅提示、不算 dangerous」，映射不改语义。
     *  3. `PARSE_FAILED` → `unbounded_parse_failure`：fail-closed，两侧同义。
     */
    val FINDING_KIND_RULE_IDS: Map<String, String> = linkedMapOf(
        "MISSING_WHERE" to "missing_where",
        "TAUTOLOGY" to "unbounded_always_true",
        "OR_TAUTOLOGY" to "unbounded_or_true",
        "LIKE_WILDCARD" to "unbounded_like_wildcard",
        "NO_COLUMN_REF" to "unbounded_no_column",
        "SUBQUERY" to "unbounded_subquery_only",
        "PARSE_FAILED" to "unbounded_parse_failure",
    )

    /**
     * finding kind 归一化：`MISSING_WHERE` → `missing_where`（`checkSql` 的 `findings[].kind` 用）。
     *
     * 行为：先按 [FINDING_KIND_RULE_IDS] 查映射（大小写不敏感，故**已是契约 id 的入参原样回来**——
     * `missing_where` → `missing_where`，幂等）；查不到就小写化（未登记的新 kind 也得到稳定形态，
     * 而不是原样 UpperSnake 混进 ruleId 命名空间）。
     */
    fun normalizeFindingKind(upperSnake: String): String =
        FINDING_KIND_RULE_IDS[upperSnake.uppercase()] ?: upperSnake.lowercase()

    // ------------------------------------------------------------------
    // 契约数据（只映射 schema 里有的字段；schema 之外的字段一律不存在）
    // ------------------------------------------------------------------

    /** 一条参数：原版 `unresolvedParams`（待填来源）与移植仓已确定值共用一种元素形状。 */
    data class RenderParam(
        val source: String? = null,
        val hint: String? = null,
        val value: String? = null,
        val type: String? = null,
        val unresolved: Boolean = false,
    )

    /** 一条告警（形状固定，见 schema `$defs/warning`）。 */
    data class Warning(
        val severity: String,
        val messageKey: String,
        val kind: String,
        val args: List<String> = emptyList(),
        val ruleId: String? = null,
        val line: Int? = null,
    )

    /** 分页后处理（原版 `countSql` / `paginationLimitLine` / `paginationLimitClause` 的投影）。 */
    data class Pagination(
        val countSql: String? = null,
        val limitLine: String? = null,
        val limitClause: LimitClauseView? = null,
        val paramSources: List<String> = emptyList(),
    )

    /** `LimitClause` 的视图：字面量取 `Literal.raw`，运行期占位渲染为 `?`。 */
    data class LimitClauseView(val offset: String?, val count: String)

    /** 方言判定证据（U3；只带方言名/来源/候选 id，**不含** URL 与凭据）。 */
    data class DialectDecisionView(
        val status: String,
        val dialect: String?,
        val confidence: String,
        val source: String?,
        val dataSourceIds: List<String> = emptyList(),
        val evidence: List<String> = emptyList(),
        val compatibilityFallbackName: String? = null,
    )

    /** 失败模型（与 U7 信封同形）。 */
    data class ErrorView(val code: String, val messageKey: String, val detail: String? = null)

    /**
     * 统一渲染结果。字段顺序即 [toJson] 的输出顺序（固定，便于对拍逐字节 diff）。
     *
     * 缺省语义（与 schema 的 `description` 一致）：数组缺省 `[]`；可选标量 `null` 即省略——
     * **只有 [sql] 与 [dialectConfidence] 恒出**（`null` 在这里是事实，不是缺省：`sql == null`
     * 是 `unresolved` 的不变量载体，`dialectConfidence == null` 是「本次没有方言判定证据」这个
     * 第二个轴的答案；把它省掉会让人误以为该轴缺省成 `EXACT`）。
     */
    data class RenderResult(
        val ok: Boolean,
        val renderConfidence: String,
        val sql: String?,
        val dialectConfidence: String?,
        val params: List<RenderParam> = emptyList(),
        val warnings: List<Warning> = emptyList(),
        val notes: List<String> = emptyList(),
        val messageKeys: List<String> = emptyList(),
        val compactSql: String? = null,
        val dialect: String? = null,
        val dialectDecision: DialectDecisionView? = null,
        val hasDollarRawSegments: Boolean = false,
        val dollarRawCount: Int = 0,
        val pagination: Pagination? = null,
        val tableName: String? = null,
        val wrapperType: String? = null,
        val stackDigest: String? = null,
        val threadName: String? = null,
        val historyFingerprintSeed: String? = null,
        val error: ErrorView? = null,
    )

    // ------------------------------------------------------------------
    // 投影（唯一出口）
    // ------------------------------------------------------------------

    /**
     * `PreviewResult` → 契约结果。**纯函数**：同样的入参永远同样的出参。
     *
     * ### `renderConfidence` 推导（照 C 报告 §U1 的草案原文，只降不升）
     *
     * | 情形 | 结果 | 依据 |
     * | --- | --- | --- |
     * | `sql` 空白（失败/空 SQL） | [UNRESOLVED] + `sql = null` + `error` | C：「失败/空 SQL ⇒ unresolved」 |
     * | 有 `unresolvedParams` 或有 `warning` | [PARTIAL] | C：「有未解析参数或 warning/部分标记 ⇒ partial」 |
     * | 其余 | [EXACT] | C：「其余 exact」 |
     *
     * 两条刻意**不**升格的边界（宁可保守，不许把 partial 说成 exact）：
     *  1. `informationalWarning = true`（横幅是 ℹ 而非 ⚠）**不**把 `partial` 升回 `exact`——
     *     `warning` 非空就是「有话说」，`severity` 已经把 ℹ/⚠ 的差别表达在告警元素里了；
     *  2. `degradations` 非空**不**额外触发 `partial`：那是「转换降级说明」，纳入判据属行为变更，
     *     C 报告 §5.1「风险与止损」明确要求 confidence 推导单独立项，本车道不做。
     *     它们照实进 [RenderResult.notes]（自由文本，无 key），不吞掉。
     */
    fun project(result: PreviewResult): RenderResult {
        val sql = result.sql.takeIf { it.isNotBlank() }
        val renderConfidence = when {
            sql == null -> UNRESOLVED
            result.unresolvedParams.isNotEmpty() || result.warning != null -> PARTIAL
            else -> EXACT
        }

        // 告警：banner（render 族）在前、perf 在后——面板就是这个阅读顺序，顺序固定便于对拍。
        val warnings = buildList {
            result.warning?.let { prose ->
                add(
                    Warning(
                        severity = if (result.informationalWarning) SEVERITY_INFO else SEVERITY_WARN,
                        messageKey = if (result.informationalWarning) KEY_BANNER_RENDER_NOTE else KEY_BANNER_RENDER_FAILED,
                        kind = KIND_RENDER,
                        // 原版 warning 是**已本地化的散文**（不是 key），故进 args[0]——正好对上横幅键的
                        // {0} 占位（BundlePlaceholderArityTest 已把「键与实参个数」钉住）。契约不新增消息键。
                        args = listOf(prose),
                    ),
                )
            }
            result.perfWarnings.orEmpty().forEach { perf -> add(perf.toContractWarning()) }
        }

        val params = result.unresolvedParams.mapIndexed { index, source ->
            RenderParam(
                source = source,
                hint = hintToken(result.paramHints.getOrNull(index)),
                unresolved = true,
            )
        }

        val pagination = paginationOf(result)

        return RenderResult(
            ok = sql != null,
            renderConfidence = renderConfidence,
            sql = sql,
            dialectConfidence = result.dialectDecision?.confidence?.name,
            params = params,
            warnings = warnings,
            notes = result.degradations.filter { it.isNotBlank() },
            // 派生字段：= warnings 的 messageKey 去重（保持首次出现顺序）。下游**不得**另算一遍。
            messageKeys = warnings.map { it.messageKey }.distinct(),
            compactSql = if (sql == null) null else result.compactSql.takeIf { it.isNotBlank() },
            dialect = result.renderedDialect?.name,
            dialectDecision = result.dialectDecision?.let { decisionOf(it) },
            hasDollarRawSegments = result.hasDollarRawSegments,
            dollarRawCount = result.dollarRawCount,
            pagination = pagination,
            tableName = result.tableName,
            wrapperType = result.wrapperType?.name,
            stackDigest = result.stackDigest,
            threadName = result.threadName,
            historyFingerprintSeed = result.historyFingerprintSeed,
            error = if (sql == null) {
                ErrorView(
                    code = ERROR_CODE_RENDER_UNRESOLVED,
                    // 取既有横幅键：{0} = 原因（有 warning 散文就用它，否则一句固定说明）
                    messageKey = KEY_BANNER_RENDER_FAILED,
                    detail = result.warning ?: "sql is empty",
                )
            } else {
                null
            },
        )
    }

    /** 投影 + 序列化（宿主壳/对拍夹具的唯一入口）。 */
    fun toContract(result: PreviewResult): String = toJson(project(result))

    // ------------------------------------------------------------------
    // 投影助手
    // ------------------------------------------------------------------

    /**
     * 回填提示 → 一个词元。原版 [ParamHint] 有 4 个并列维度（quote / likePosition / inList / temporal），
     * 契约只带一个词元（面板参数表单的细节属宿主壳，不进共享形状）；优先级写死为
     * quote > like > in_list > temporal，无提示则不带（**不猜**）。
     */
    private fun hintToken(hint: ParamHint?): String? = when {
        hint == null -> null
        hint.quote == true -> "quote"
        hint.likePosition != null -> "like"
        hint.inList -> "in_list"
        hint.temporal -> "temporal"
        else -> null
    }

    /** `SqlValue` 只有 `Literal`/`Placeholder` 两支，`Placeholder` 在 SQL 里就渲染成 `?`。 */
    private fun renderValue(value: SqlValue?): String? = when (value) {
        null -> null
        is SqlValue.Literal -> value.raw
        is SqlValue.Placeholder -> "?"
    }

    private fun limitClauseOf(clause: LimitClause): LimitClauseView =
        LimitClauseView(offset = renderValue(clause.offset), count = renderValue(clause.count) ?: "?")

    /** 四路信号全空 ⇒ 不出现 `pagination`（缺失 = 未分页，schema 如此约定）。 */
    private fun paginationOf(result: PreviewResult): Pagination? {
        val clause = result.paginationLimitClause
        val countSql = result.countSql
        val limitLine = result.paginationLimitLine
        val sources = result.paginationParamSources
        if (clause == null && countSql == null && limitLine == null && sources.isEmpty()) return null
        return Pagination(
            countSql = countSql,
            limitLine = limitLine,
            limitClause = clause?.let { limitClauseOf(it) },
            paramSources = sources,
        )
    }

    private fun decisionOf(decision: DialectDecisionEngine.Decision): DialectDecisionView =
        DialectDecisionView(
            status = decision.status.name,
            dialect = decision.dialectName,
            confidence = decision.confidence.name,
            source = decision.source?.name,
            dataSourceIds = decision.dataSourceIds,
            evidence = decision.evidence.map { it.name },
            compatibilityFallbackName = decision.compatibilityFallbackName,
        )

    // ------------------------------------------------------------------
    // 极小 JSON 序列化（零依赖；与 McpEnvelope 同口径：camcelCase 键、null 省略、UTF-8 原样）
    // ------------------------------------------------------------------

    /**
     * 序列化。键顺序 = [RenderResult] 的声明顺序（固定顺序 ⇒ 对拍可逐字节 diff）。
     *
     * 省略规则：`null` 的**可选**字段省略；`sql` 与 `dialectConfidence` 恒出（可为 `null`）；
     * 数组恒出（缺省 `[]`，不写 `null`）。
     */
    fun toJson(result: RenderResult): String = buildString {
        append('{')
        var first = true
        fun field(name: String, block: StringBuilder.() -> Unit) {
            if (!first) append(',')
            first = false
            appendString(name)
            append(':')
            block()
        }

        field("ok") { append(result.ok) }
        field("renderConfidence") { appendString(result.renderConfidence) }
        field("sql") { appendNullableString(result.sql) }
        field("dialectConfidence") { appendNullableString(result.dialectConfidence) }
        result.compactSql?.let { v -> field("compactSql") { appendString(v) } }
        field("params") {
            append('[')
            result.params.forEachIndexed { index, param ->
                if (index > 0) append(',')
                append('{')
                var inner = true
                fun paramField(name: String, block: StringBuilder.() -> Unit) {
                    if (!inner) append(',')
                    inner = false
                    appendString(name)
                    append(':')
                    block()
                }
                param.source?.let { v -> paramField("source") { appendString(v) } }
                param.hint?.let { v -> paramField("hint") { appendString(v) } }
                param.value?.let { v -> paramField("value") { appendNullableString(v) } }
                param.type?.let { v -> paramField("type") { appendNullableString(v) } }
                if (param.unresolved) paramField("unresolved") { append(true) }
                append('}')
            }
            append(']')
        }
        field("warnings") {
            append('[')
            result.warnings.forEachIndexed { index, warning ->
                if (index > 0) append(',')
                append('{')
                var inner = true
                fun warningField(name: String, block: StringBuilder.() -> Unit) {
                    if (!inner) append(',')
                    inner = false
                    appendString(name)
                    append(':')
                    block()
                }
                warning.ruleId?.let { v -> warningField("ruleId") { appendString(v) } }
                warningField("severity") { appendString(warning.severity) }
                warningField("messageKey") { appendString(warning.messageKey) }
                warningField("args") {
                    append('[')
                    warning.args.forEachIndexed { argIndex, arg ->
                        if (argIndex > 0) append(',')
                        appendString(arg)
                    }
                    append(']')
                }
                warning.line?.let { v -> warningField("line") { append(v) } }
                warningField("kind") { appendString(warning.kind) }
                append('}')
            }
            append(']')
        }
        field("messageKeys") {
            append('[')
            result.messageKeys.forEachIndexed { index, key ->
                if (index > 0) append(',')
                appendString(key)
            }
            append(']')
        }
        field("notes") {
            append('[')
            result.notes.forEachIndexed { index, note ->
                if (index > 0) append(',')
                appendString(note)
            }
            append(']')
        }
        result.dialect?.let { v -> field("dialect") { appendString(v) } }
        result.dialectDecision?.let { decision ->
            field("dialectDecision") {
                append('{')
                var inner = true
                fun decisionField(name: String, block: StringBuilder.() -> Unit) {
                    if (!inner) append(',')
                    inner = false
                    appendString(name)
                    append(':')
                    block()
                }
                decisionField("status") { appendString(decision.status) }
                decisionField("dialect") { appendNullableString(decision.dialect) }
                decisionField("confidence") { appendString(decision.confidence) }
                decisionField("source") { appendNullableString(decision.source) }
                decisionField("dataSourceIds") {
                    append('[')
                    decision.dataSourceIds.forEachIndexed { index, id ->
                        if (index > 0) append(',')
                        appendString(id)
                    }
                    append(']')
                }
                decisionField("evidence") {
                    append('[')
                    decision.evidence.forEachIndexed { index, item ->
                        if (index > 0) append(',')
                        appendString(item)
                    }
                    append(']')
                }
                decision.compatibilityFallbackName?.let { v ->
                    decisionField("compatibilityFallbackName") { appendString(v) }
                }
                append('}')
            }
        }
        field("hasDollarRawSegments") { append(result.hasDollarRawSegments) }
        field("dollarRawCount") { append(result.dollarRawCount) }
        result.pagination?.let { pagination ->
            field("pagination") {
                append('{')
                var inner = true
                fun paginationField(name: String, block: StringBuilder.() -> Unit) {
                    if (!inner) append(',')
                    inner = false
                    appendString(name)
                    append(':')
                    block()
                }
                pagination.countSql?.let { v -> paginationField("countSql") { appendString(v) } }
                pagination.limitLine?.let { v -> paginationField("limitLine") { appendString(v) } }
                pagination.limitClause?.let { clause ->
                    paginationField("limitClause") {
                        append('{')
                        clause.offset?.let { offset ->
                            appendString("offset")
                            append(':')
                            appendString(offset)
                            append(',')
                        }
                        appendString("count")
                        append(':')
                        appendString(clause.count)
                        append('}')
                    }
                }
                if (pagination.paramSources.isNotEmpty()) {
                    paginationField("paramSources") {
                        append('[')
                        pagination.paramSources.forEachIndexed { index, source ->
                            if (index > 0) append(',')
                            appendString(source)
                        }
                        append(']')
                    }
                }
                append('}')
            }
        }
        result.tableName?.let { v -> field("tableName") { appendString(v) } }
        result.wrapperType?.let { v -> field("wrapperType") { appendString(v) } }
        result.stackDigest?.let { v -> field("stackDigest") { appendString(v) } }
        result.threadName?.let { v -> field("threadName") { appendString(v) } }
        result.historyFingerprintSeed?.let { v -> field("historyFingerprintSeed") { appendString(v) } }
        result.error?.let { error ->
            field("error") {
                append('{')
                appendString("code")
                append(':')
                appendString(error.code)
                append(',')
                appendString("messageKey")
                append(':')
                appendString(error.messageKey)
                error.detail?.let { detail ->
                    append(',')
                    appendString("detail")
                    append(':')
                    appendString(detail)
                }
                append('}')
            }
        }
        append('}')
    }

    private fun StringBuilder.appendNullableString(value: String?) {
        if (value == null) append("null") else appendString(value)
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

/** 严重度逐值映射（**不靠枚举名小写化**：原版枚举名改了也不该把线上值域改掉）。 */
private fun severityToken(severity: PerfSeverity): String = when (severity) {
    PerfSeverity.ERROR -> RenderContract.SEVERITY_ERROR
    PerfSeverity.WARN -> RenderContract.SEVERITY_WARN
    PerfSeverity.INFO -> RenderContract.SEVERITY_INFO
}

/**
 * `PerfWarning` → 契约告警（`kind:"perf"`）。集中一处，免得调用点手抄 6 个字段时漏掉 `args`
 * （移植仓正是这样把 args 丢掉的，C 报告 §U1 差异点 2）。
 *
 * `ruleId` 过一次 [RenderContract.normalizeFindingKind]：原版 perf 规则的 id 本来就是契约小写形态
 * （映射恒等），但有人拿 finding kind 当 ruleId 传时也能归一到同一命名空间。
 * `line` 照实透传——`-1` 是原版「未知行号」的实值，不得改写成 `null`（丢掉「明确说不知道」）
 * 或 `0`（会被读成第 0 行）。
 */
internal fun PerfWarning.toContractWarning(): RenderContract.Warning = RenderContract.Warning(
    severity = severityToken(severity),
    messageKey = messageKey,
    kind = RenderContract.KIND_PERF,
    args = messageArgs,
    ruleId = RenderContract.normalizeFindingKind(ruleId),
    line = line,
)
