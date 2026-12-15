package cn.song.mybatisplus.visualizer.feedback

/**
 * 报告内容组装（T-ErrReport-04）：全部纯函数、平台无关（单测直接覆盖）。
 *
 * 标题/描述满足需求池服务端约束（title 5~200、description ≥10，见开发计划 §2.2 契约表）；
 * 分类映射为粗粒度启发式（按插件包名线索），管理员可在需求池后台改判。
 *
 * T-FeedbackBatch（2026-09-14 用户定案「不能被轻易限流」）：平台错误列表可多选，用户常一次报一堆——
 * 服务端限流是 5 次/小时/IP，逐条提交必然 429。策略：多条合并成**一条**帖子（描述出清单、附件收全文，
 * 见 [buildBatchTitle]/[buildBatchDescription]/[buildStackAttachment]），把 N 次请求压成 1 次。
 *
 * T-ErrorReportRedact（2026-09-19，D1=B 定案「分级脱敏」）：本仓的隐私姿态与 zMyBatis 相反——
 * 我们有「用户确认对话框」闸门，所以缺的不是脱敏能力，而是**闸门内的默认预填该给多少**。
 * 定案：默认只预填「异常类名 + 指纹 + 栈帧摘要」（[buildRedactedTitle]/[buildRedactedDescription]），
 * message 全文降为对话框里用户可勾选附加的区块（[Prefill.message]/[titleWithMessage]/[descriptionWithMessage]，
 * 勾选后与改前逐字节一致）；批量路径同口径（[buildBatchTitle]/[buildBatchDescription] 的 includeMessages）。
 * 本文件仍是纯函数、平台无关——「勾选与否」由对话框决定，这里只负责两种形态的组装。
 */
object ErrorReportComposer {

    const val TITLE_MAX = 200
    /** 下限供对话框客户端校验复用（T-FeedbackDlg-01，单一事实源）。 */
    internal const val TITLE_MIN = 5
    internal const val DESCRIPTION_MIN = 10

    /** 需求池反馈类型：1功能需求 / 2Bug / 3体验优化 / 4疑问咨询（sql-visualizer-admin constants）。 */
    const val TYPE_BUG = 2
    const val TYPE_QUESTION = 4

    /** 对话框预填（错误形态；手动形态各字段为空由对话框自行留白）。 */
    data class Prefill(
        val title: String,
        val description: String,
        val category: String,
        /**
         * T-ErrorReportRedact（D1=B 定案）：异常 message 全文——**默认不外传**，
         * 仅作对话框「附带异常消息全文」勾选项的回填源（[titleWithMessage]/[descriptionWithMessage] 同源）。
         * 无 message 或全空白时为 null。
         */
        val message: String? = null,
        /** 勾选「附带异常消息全文」时的标题形态 = 改前（T-ErrorReportRedact 之前）的 [buildTitle] 产物。 */
        val titleWithMessage: String = title,
        /** 勾选「附带异常消息全文」时的描述形态 = 改前的 [buildDescription] 产物（与改前逐字节一致）。 */
        val descriptionWithMessage: String = description,
    )

    /**
     * 从异常信息组装预填（T-ErrorReportRedact D1=B 分级脱敏后的默认形态）：
     * **标题 = 异常类简单名**、**描述 = 异常类全名 + 栈帧摘要（+ cause 链）**、分类照旧；
     * message 全文不再进默认预填，随 [Prefill.message] 交给对话框做「勾选后才附带」。
     * 勾选路径回填 [Prefill.titleWithMessage]/[Prefill.descriptionWithMessage]，
     * 与改前（message 首行进标题、message 全文进描述）逐字节一致。
     */
    fun prefill(throwableClassName: String?, message: String?, stackTraceText: String?): Prefill {
        val meaningfulMessage = message?.trim().takeUnless { it.isNullOrBlank() }
        return Prefill(
            title = buildRedactedTitle(throwableClassName),
            description = buildRedactedDescription(throwableClassName, stackTraceText, messageOmitted = meaningfulMessage != null),
            category = guessCategory(stackTraceText),
            message = meaningfulMessage,
            titleWithMessage = buildTitle(throwableClassName, message),
            descriptionWithMessage = buildDescription(message, userNotes = null, fingerprint = null),
        )
    }

    /** 标题规则：`异常类简单名: message 首行`；超 200 截断、不足 5 补后缀兜底。 */
    fun buildTitle(throwableClassName: String?, message: String?): String {
        val simpleName = simpleNameOf(throwableClassName)
        val firstLine = message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: ""
        val raw = if (firstLine.isBlank()) "$simpleName: (no message)" else "$simpleName: $firstLine"
        return finalizeTitle(raw)
    }

    /**
     * 脱敏标题（T-ErrorReportRedact D1=B 默认形态）：只有异常类简单名，不含 message 任何片段。
     * 截断/兜底规则与 [buildTitle] 同一套（[finalizeTitle]），满足服务端 5~200 约束。
     */
    fun buildRedactedTitle(throwableClassName: String?): String =
        finalizeTitle(simpleNameOf(throwableClassName))

    /** 服务端标题约束收口（[buildTitle]/[buildRedactedTitle] 唯一事实源）：超 200 截断、不足 5 补后缀。 */
    private fun finalizeTitle(raw: String): String {
        val truncated = if (raw.length > TITLE_MAX) raw.take(TITLE_MAX) else raw
        return if (truncated.length < TITLE_MIN) "$truncated (SQL Visualizer)" else truncated
    }

    /** 异常类简单名（空/null 兜底 `PluginError`）。 */
    private fun simpleNameOf(throwableClassName: String?): String =
        throwableClassName?.substringAfterLast('.')?.takeIf { it.isNotBlank() } ?: "PluginError"

    /** 描述组装：message 全文 + 用户补充 + 指纹行；不足 10 字符补兜底句（服务端 400 拒绝线）。 */
    fun buildDescription(message: String?, userNotes: String?, fingerprint: String?): String {
        val parts = buildList {
            val msg = message?.trim().takeUnless { it.isNullOrBlank() }
            if (msg != null) add(msg)
            val notes = userNotes?.trim().takeUnless { it.isNullOrBlank() }
            if (notes != null) add(notes)
            if (!fingerprint.isNullOrBlank()) add("fingerprint: $fingerprint")
        }
        val text = parts.joinToString("\n\n").trim()
        return if (text.length < DESCRIPTION_MIN) "$text\n(from IDE error report)" else text
    }

    /**
     * 脱敏描述（T-ErrorReportRedact D1=B 默认形态）：**异常类全名 + cause 链类名 + 栈帧摘要**，
     * 不含 message 任何片段（帧与 cause 链都只取类名/位置，[ErrorFingerprint] 同源解析）。
     * T1 / FR-0061：业务帧为空但确有平台帧时，附「仅含平台帧」标记 + 最近若干条平台帧的
     * 「类名.方法」（无文件/行号、无 message），让纯平台崩溃上报仍可定位。
     * [messageOmitted] 为 true 时附一行说明，让管理员知道「消息全文是用户没勾选，不是漏填」——
     * 这正是 D1=B 首报信息变少的唯一补偿手段（§六 风险表「诊断信息不足」）。
     * 不足 10 字符补兜底句（服务端 400 拒绝线）。
     */
    fun buildRedactedDescription(
        throwableClassName: String?,
        stackTraceText: String?,
        messageOmitted: Boolean = false,
    ): String {
        val frames = ErrorFingerprint.businessFrameLines(stackTraceText).take(MAX_DESCRIPTION_FRAMES)
        val causes = ErrorFingerprint.causeChainClasses(stackTraceText).take(MAX_DESCRIPTION_CAUSES)
        // T1 / FR-0061：纯平台帧崩溃栈的业务帧为空，旧版整段省略「栈帧:」⇒ 上报只剩类名+cause，
        // 无法定位。业务帧为空但确有帧可解析时降级展示栈顶最近的平台帧「类名.方法」——
        // 不带文件/行号（防行号漂移噪声）、不带 message（D1=B 隐私线），指纹过滤语义一律不动。
        val platformFrames = if (frames.isEmpty()) {
            allFrameSignatures(stackTraceText).take(MAX_PLATFORM_DESCRIPTION_FRAMES)
        } else {
            emptyList()
        }
        val text = buildString {
            appendLine("异常: ${throwableClassName?.takeIf { it.isNotBlank() } ?: "PluginError"}")
            if (causes.isNotEmpty()) appendLine("原因链: ${causes.joinToString(" -> ")}")
            if (frames.isNotEmpty()) {
                appendLine("栈帧:")
                frames.forEach { appendLine("  $it") }
            } else if (platformFrames.isNotEmpty()) {
                appendLine("（崩溃栈仅含平台帧，无插件业务帧；附最近 ${platformFrames.size} 条平台帧 类名.方法）")
                appendLine("栈帧:")
                platformFrames.forEach { appendLine("  $it") }
            }
            if (messageOmitted) appendLine("（异常消息全文默认不附带，报告人可在对话框内勾选附带）")
        }.trim()
        return if (text.length < DESCRIPTION_MIN) "$text\n(from IDE error report)" else text
    }

    /**
     * 堆栈里所有 `at <类名.方法>(...)` 行的类名.方法（纯函数）——**不过滤**平台帧。
     * 与 [ErrorFingerprint] 共用行格式，但不复用其过滤后的 frameParts：指纹只吃业务帧、
     * 这里恰要保留平台帧；两处口径独立，改这里不会影响指纹（FR-0061 指纹须保持不变）。
     */
    private fun allFrameSignatures(stackTraceText: String?): List<String> {
        if (stackTraceText.isNullOrBlank()) return emptyList()
        return stackTraceText.lineSequence().mapNotNull { line ->
            FRAME_SIGNATURE_REGEX.find(line)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
        }.toList()
    }

    /** 脱敏描述里展示的栈帧条数上限（指纹只要 5 帧；给人看的摘要留 10 帧便于定位调用链）。 */
    internal const val MAX_DESCRIPTION_FRAMES = 10

    /** 脱敏描述里展示的 cause 链类名上限（与 [ErrorFingerprint] 指纹材料的 3 条同量级）。 */
    internal const val MAX_DESCRIPTION_CAUSES = 3

    /** T1 / FR-0061：无业务帧时展示的平台帧上限（只取类名.方法，栈顶最近几条）。 */
    internal const val MAX_PLATFORM_DESCRIPTION_FRAMES = 5

    /** `at <类名.方法>(...)` 行 → 组 1 = 类名.方法；与 [ErrorFingerprint] 行格式一致但不过滤平台帧。 */
    private val FRAME_SIGNATURE_REGEX = Regex("""^\s*at\s+([^\s(]+)\s*\(""")

    /** 分类映射：堆栈/消息中的插件包名线索 → 需求池 category slug；兜底 other（特定规则先于 wrapper）。 */
    fun guessCategory(stackTraceText: String?): String {
        val text = stackTraceText ?: return CATEGORY_OTHER
        return when {
            text.contains("visualizer.log") || text.contains("JdbcTemplateLogParser") -> CATEGORY_SQL_LOG
            text.contains("BatchOperationConverter") || text.contains("visualizer.batch") -> CATEGORY_BATCH
            text.contains("SqlReverseParser") || text.contains("ReverseConverter") -> CATEGORY_SQL_TO_JAVA
            text.contains("visualizer.completion") || text.contains("CompletionContrib") -> CATEGORY_COMPLETION
            text.contains("visualizer.xml") || text.contains("XmlPreview") -> CATEGORY_XML
            text.contains("visualizer.annotation") -> CATEGORY_ANNOTATION
            text.contains("visualizer.converter") || text.contains("Wrapper") -> CATEGORY_WRAPPER
            else -> CATEGORY_OTHER
        }
    }

    /**
     * 堆栈附件 txt 内容：环境头 + 异常全文（服务端附件白名单允许 .txt，≤5MB——
     * 超长堆栈截断到 60_000 字符，正常堆栈远小于此）。
     */
    fun buildStackAttachment(
        stackTraceText: String?,
        ideVersion: String?,
        pluginVersion: String?,
        fingerprint: String?,
        occurredAt: String,
    ): String = buildStackAttachment(listOf(stackTraceText ?: "(无堆栈)"), ideVersion, pluginVersion, fingerprint, occurredAt)

    /**
     * 多事件堆栈附件（T-FeedbackBatch）：平台在对话框里可多选错误，勾选几条就带几条——
     * 每条独立分节（`#N 异常类: 消息` 标题 + 全文），空/空白条目剔除；
     * 全部为空时退化为单节 `(无堆栈)`。总量仍截断到 60_000 字符。
     */
    fun buildStackAttachment(
        stackTraces: List<String>,
        ideVersion: String?,
        pluginVersion: String?,
        fingerprint: String?,
        occurredAt: String,
    ): String = buildString {
        // T-FeedbackErr 真机第三轮：UTF-8 BOM 让附件自描述编码——R2 元数据里的 MIME 不带 charset，
        // 消费方若忽略响应头（浏览器按本地编码猜、编辑器按系统默认）会把中文堆栈显示成乱码。
        // 真机乱码根因在服务端响应头（已同步补 charset=utf-8），BOM 是文本文件的标准自描述兜底
        append('\uFEFF')
        appendLine("SQL Visualizer 错误报告")
        appendLine("========================================")
        appendLine("时间: $occurredAt")
        appendLine("IDE: ${ideVersion ?: "unknown"}")
        appendLine("插件版本: ${pluginVersion ?: "unknown"}")
        appendLine("操作系统: ${System.getProperty("os.name") ?: "unknown"} ${System.getProperty("os.version") ?: ""}")
        appendLine("指纹: ${fingerprint ?: "none"}")
        appendLine("异常条数: ${stackTraces.count { it.isNotBlank() }.coerceAtLeast(1)}")
        appendLine("========================================")
        appendLine()
        val meaningful = stackTraces.filter { it.isNotBlank() }
        if (meaningful.isEmpty()) {
            append("(无堆栈)")
            return@buildString
        }
        meaningful.forEachIndexed { index, stack ->
            if (index > 0) appendLine().appendLine()
            appendLine("----- #${index + 1} -----")
            // T-PerfSweep2-03：append 前逐条截断——此前全文 append 后才 take(60_000)，
            // 组装瞬时分配与所选堆栈总量成正比（20 条 × 大堆栈病态场景在 EDT 瞬时数十 MB
            // 字符操作，弹窗打开有可感卡顿窗）。单条路径保持 [ATTACHMENT_MAX_CHARS]（存量
            // 行为 byte 级兼容）；批量按条数均分上限（半幅均分，留足分节头与尾注余量）——
            // 瞬时上界 ~30KB 且 20 节级批次不再被终裁整节丢弃（固定 8k/条 × 20 = 160k 仍会
            // 触发 take 丢节，均分方案同时修复内存面与丢节面）；末尾 take 保留为最后防线。
            val limit = if (meaningful.size == 1) {
                ATTACHMENT_MAX_CHARS
            } else {
                maxOf(ATTACHMENT_MAX_CHARS / (meaningful.size * 2), PER_STACK_MIN_CHARS)
            }
            append(if (stack.length > limit) stack.take(limit) + "（已截断，原 ${stack.length} 字符）" else stack)
            if (!stack.endsWith("\n")) appendLine()
        }
    }.take(ATTACHMENT_MAX_CHARS)

    /** 单条附件字符上限（原 60_000 字面量收编为常量，单/批两路径共用最后防线）。 */
    private const val ATTACHMENT_MAX_CHARS = 60_000

    /** T-PerfSweep2-03：批量路径每条堆栈下限——条数极多时每节仍保 1k（≈15 帧堆栈）诊断上下文。 */
    private const val PER_STACK_MIN_CHARS = 1_000

    // ---------- 多事件批量报告（T-FeedbackBatch） ----------

    /** 批量报告条目：一条异常事件 → 一节内容。 */
    data class BatchEntry(val title: String, val message: String?, val stackTraceText: String?)

    /** 批量合并阈值：≤ 此条数合成一条帖子（服务端 5 次/小时/IP，逐条报必撞 429）。 */
    const val BATCH_MERGE_MAX = 5

    /** 单条合并帖子的异常数上限（超出截断并注明）。 */
    const val BATCH_MAX_ITEMS = 20

    /**
     * 合并帖标题（纯函数，≤200）：首条异常摘要 + `等 N 条异常`，让管理员一眼看出是批次报告。
     * [includeMessages] 默认 false = T-ErrorReportRedact D1=B 的脱敏形态（首条只出类名）；
     * true 时逐字节等于改前形态（首条 `类名: 消息首行`）。
     */
    fun buildBatchTitle(entries: List<BatchEntry>, includeMessages: Boolean = false): String {
        val first = entries.firstOrNull()
        val head = if (includeMessages) {
            buildTitle(first?.title, first?.message)
        } else {
            buildRedactedTitle(first?.title)
        }
        if (entries.size <= 1) return head
        val suffix = "（等 ${entries.size} 条异常）"
        val room = TITLE_MAX - suffix.length
        val truncated = if (head.length > room) head.take(room) else head
        return if (truncated.length < TITLE_MIN) "$truncated$suffix (SQL Visualizer)" else "$truncated$suffix"
    }

    /**
     * 合并帖描述（纯函数）：总条数说明 + 每条 `#N [异常类] 消息` 清单（超出 [BATCH_MAX_ITEMS] 截断并注明），
     * 保证 ≥ [DESCRIPTION_MIN]（服务端 400 拒绝线）。
     *
     * [includeMessages] 默认 false = T-ErrorReportRedact D1=B 的脱敏形态：清单只出**异常类简单名**
     * （逐条消息全文属于业务文本，默认不外传）；true 时逐字节等于改前形态。用户补充（[userNotes]）
     * 与勾选无关——那是用户在对话框里主动写的，始终原样带上。
     */
    fun buildBatchDescription(
        entries: List<BatchEntry>,
        userNotes: String?,
        includeMessages: Boolean = false,
    ): String {
        val total = entries.size
        val shown = entries.take(BATCH_MAX_ITEMS)
        val text = buildString {
            appendLine("（来自 IDE 的错误批次报告，共 $total 条）")
            shown.forEachIndexed { index, entry ->
                val type = entry.title.substringAfterLast('.').ifBlank { "PluginError" }
                val firstLine = if (includeMessages) {
                    entry.message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                } else {
                    ""
                }
                appendLine("#${index + 1} $type${if (firstLine.isBlank()) "" else ": $firstLine"}")
            }
            if (total > shown.size) appendLine("（其余 ${total - shown.size} 条见附件）")
            if (!includeMessages) appendLine("（逐条异常消息默认不附带，报告人可在对话框内勾选附带）")
            userNotes?.trim()?.takeUnless { it.isBlank() }?.let { appendLine(); appendLine(it) }
        }.trim()
        return if (text.length < DESCRIPTION_MIN) "$text\n(from IDE error report)" else text
    }

    /**
     * 是否走合并帖（纯函数）：条数 > 1 且 ≤ [BATCH_MERGE_MAX] 时合并成一条帖子，
     * 把 N 次请求压成 1 次——限流桶是「5 次/小时/IP」，逐条提交等于把用户的额度一次烧光。
     * 条数更多时另走「先传附件、再补发」两步（见 [FeedbackApi.scheduleFollowUp]）。
     */
    fun shouldMerge(entryCount: Int): Boolean = entryCount in 2..BATCH_MERGE_MAX

    /** 需求池分类 slug（与 sql-visualizer-admin Categories 一致）。 */
    const val CATEGORY_WRAPPER = "wrapper"
    const val CATEGORY_XML = "xml"
    const val CATEGORY_ANNOTATION = "annotation"
    const val CATEGORY_SQL_TO_JAVA = "sql-to-java"
    const val CATEGORY_SQL_LOG = "sql-log"
    const val CATEGORY_BATCH = "batch"
    const val CATEGORY_COMPLETION = "completion"
    const val CATEGORY_OTHER = "other"
}
