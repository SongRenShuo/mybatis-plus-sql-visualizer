package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle

/**
 * T-CaptureTruth T-CT-03：捕获链路零产出诊断（SQL 日志面板空态第二行）。
 *
 * 立项动因：捕获零产出时面板只给一个空列表，用户无从判断卡在哪一环——本次现场（沙盒里
 * 「增强已开启但未授权 → 24h 冷却 → 不挂载」+「应用控制台本就没有 SQL 日志」两条通道同时归零）
 * 就是被这条沉默拖了整整一轮排障。诊断行把两条通道的状态摆到台面上：
 *  - 增强通道：复用 [cn.song.mybatisplus.visualizer.log.agent.AgentManager.statusSummary] 的五态文案
 *    （未授权/冷却中/等待进程/已挂载/已回落），未开启时显示「未启用」；
 *  - 控制台通道：已挂载控制台数 + 已扫描行数（[SqlLogConsoleBridge.consoleLinesSeen]）；
 *  - 提示语按「等待控制台 / 控制台无输出 / 有输出但没匹配到 SQL」三档给出可执行的下一步。
 *
 * T-RA-03：控制台通道再加两个「行去哪了」的计数——[SqlLogConsoleBridge.replayDropCount]
 * （重放守卫丢弃）与 [SqlLogConsoleBridge.epActiveShortCircuitCount]（EP 短路）。二者原本只在
 * 测试里读，生产侧零出口：守卫误把正常流式行判成重放、或 EP 短路后条目未落到本面板时，
 * 面板照旧显示「已扫描 N 行 / 产出 0 条」，把「有行但被吃掉」伪装成「压根没输出」。
 * 只在计数 > 0 时显示——常态零值不应给正常场景添噪。
 *
 * 纯函数（零平台依赖）便于全分支单测；面板只负责取数（[SqlLogPanel.syncDiagnostics]）。
 */
internal data class CaptureDiagnostics(
    val capturing: Boolean,
    val waitingForConsole: Boolean,
    val entryCount: Int,
    val consolesAttached: Int,
    val linesSeen: Long,
    /** 增强通道状态文案（null = 增强未开启）。 */
    val enhancedStatus: String?,
    /** 重放守卫丢弃行数（T-RA-03；0 = 无丢弃，不显示）。 */
    val replayDropped: Long,
    /** EP 通道短路行数（T-RA-03；0 = 无短路，不显示）。 */
    val epShortCircuited: Long,
    /**
     * T-DevAcceptFix2 ⑤（20261006 第二轮验收）：**增强通道已收事件数**（agent 事件到达并适配的累计）。
     *
     * 与上面两个计数不同，本字段**恒显示**（不设「非零才显示」）——它是「事件到没到」的唯一判别量：
     * 用户现场「增强捕获已挂载但产出 0 条」时，N=0 说明事件压根没到（要查 agent 侧织入/门禁），
     * N>0 说明到了但被去重/屏蔽/展示链吃掉（要查消费侧）。口径 = 收到即计数（含后续被丢弃的）。
     */
    val agentEventsReceived: Long = 0L,
    /**
     * T-DevAcceptFix2 ⑩（20261006 第三轮走查）：**屏蔽规则命中次数**（应用级累计，规则面板同源计数）。
     *
     * 立项动因＝用户现场「增强捕获已挂载、已收事件 8 条、列表 0 条」却无任何提示——事后查明是用户
     * 自建的**结构匹配**屏蔽规则按设计拦下了那些 SQL（入队前丢弃，设计内行为），可面板一个字没说，
     * 只能靠翻配置文件才判得出来。与重放/EP 两个计数同口径：**> 0 才显示**（零值不添噪）。
     */
    val suppressed: Long = 0L,
    /**
     * T-CaptureCatchAll 券02：控制台桥**活性回落已解封**——agent 在线但长期零事件、控制台仍有
     * SQL 行，桥已恢复解析。必须恒显示（不设「非零才显示」）：这是「增强已挂载却零产出」的
     * 唯一解释，藏起来就退回静默。
     */
    val activityFallbackActive: Boolean = false,
    /**
     * T-CaptureCatchAll 券03：agent 侧 attach 覆盖自检计数（null = 旧版 agent 未上报）。
     * 零命中/零织入/有失败/接口兜底命中这几类事实按「异常才显示」进首行（见 [attachCoverageNotes]）。
     */
    val attachStats: cn.song.mybatisplus.visualizer.log.agent.AgentAttachStats? = null,
    /**
     * T-ConsoleLogCaptureAbsorb P1-1（I）：平台 Log Capture（控制台日志 → 堆栈导航）状态片段，
     * 由 [platformLogCaptureStateLive] 只读 registry 产出（如 `平台 Log Capture=all` / `=off` / `=不可读`）。
     *
     * 默认 null = **未取数，不显示**（保持旧行为：面板之外的构造点与既有用例逐字不变）；
     * 「不可读」本身是一种**取值**（非 null）——243/253 根本没有该 registry 键，那正是排障要区分的事实。
     */
    val platformLogCapture: String? = null,
    /**
     * T-ConsoleLogCaptureAbsorb P2-C（C，按 D-2 推荐：**只做诊断、不做主判据**）：
     * 控制台桥观测到的「行文本重复出现」次数（同一行文本第二次及以后各计一次）。
     *
     * 与重放/重置判定**完全无关**——本仓拿不到平台 InputFilter 口径的 occurrence，自己数会与平台分叉
     * （rehighlight 会把整篇文档重跑一遍 filter，重复数天然被污染），故只作为排障读数：> 0 才显示。
     */
    val duplicateLineOccurrences: Long = 0L,
)

/**
 * T-CaptureCatchAll 券03：attach 覆盖事实 → 诊断片段（纯函数，零平台依赖）。
 *
 * 只报**用户需要据此行动**的形态：
 *  - `matched == 0`：本次 attach 一个驱动都没命中 → 增强通道本会话不可能有事件，白名单/加载时机问题；
 *  - `matched > 0 && woven == 0`：命中了却没织上 → 织入器/可见性闸门（不是「没装 agent」）；
 *  - `failed > 0`：JVM 拒绝 retransform（版本/VerifyError）——数量足够说明形态漂移；
 *  - `matchedByInterface > 0`：接口兜底生效的**正向事实**（旧版 agent 恒缺省 0，不显示）。
 *
 * T-IbatisPanwei 券 D 追加：`unregisteredImplementations` 非空时报「发现未登记 JDBC 实现：…」。
 * 这是**未登记**（不在驱动白名单）而不是「未增强」——这些类往往正是靠接口兜底织上的，说成未增强
 * 就是假事实。它要回答的是「现场到底是哪个驱动没登记」，磐维那次全靠人工猜包名才走到这一步。
 */
internal fun attachCoverageNotes(stats: cn.song.mybatisplus.visualizer.log.agent.AgentAttachStats?): List<String> {
    if (stats == null) return emptyList()
    return buildList {
        if (stats.zeroMatched) {
            add(MpSqlVisualizerBundle.message("log.diag.attachZero"))
        } else if (!stats.anyWoven) {
            // 命中数取 matched/weavable 较大值（心跳只带 weavable 时不得报「命中 0」）
            add(MpSqlVisualizerBundle.message("log.diag.attachNoWeave", stats.matchedTotal, stats.weavable, stats.woven))
        }
        if (stats.failed > 0L) add(MpSqlVisualizerBundle.message("log.diag.attachFailed", stats.failed))
        // C1 路新增：major 版本闸挡下的类数——「命中了却没织」的一条硬原因
        if (stats.skippedByVersion > 0L) {
            add(MpSqlVisualizerBundle.message("log.diag.attachSkippedVersion", stats.skippedByVersion))
        }
        // C1 路新增：transformer 兜底熔断（整体退回白名单）——覆盖变窄的直接证据
        if (stats.catchAllKilled) add(MpSqlVisualizerBundle.message("log.diag.attachCatchAllKilled"))
        if (stats.matchedByInterface > 0L) {
            add(MpSqlVisualizerBundle.message("log.diag.attachInterface", stats.matchedByInterface, stats.interfaceWoven))
        }
        // 券 D：未登记驱动具名事实（有界、只类名）——「下一个未知驱动是谁」的取证出口
        if (stats.unregisteredImplementations.isNotEmpty()) {
            add(
                MpSqlVisualizerBundle.message(
                    "log.diag.attachUnregistered",
                    stats.unregisteredImplementations.joinToString(", "),
                ),
            )
        }
    }
}

// ---------- T-ConsoleLogCaptureAbsorb P1-1（I）：平台 Log Capture 只读诊断 ----------

/**
 * 平台 Log Capture（控制台日志 → 堆栈跟踪导航）的开关键。
 *
 * 261 引入、262 成熟；**243/253 没有这个键**（253 只有原型键
 * `debugger.navigation.from.console.prototype=false`）。键值与默认值按版本分叉（261 默认 `off`、
 * 262+ 默认 `all`）——本插件**只读不假设**，见 `docs/架构设计/平台机制与版本兼容台账-说明文档.md` §2.1 #9。
 */
internal const val PLATFORM_LOG_CAPTURE_REGISTRY_KEY = "debugger.navigation.from.console.to.sources"

/**
 * 平台 Log Capture 状态 → 诊断片段（**纯函数，零平台依赖**；取值由调用方注入）。
 *
 * 为什么把「读」抽成参数：生产侧要读 `Registry`（平台类），而「键缺失/读不到不得抛、诊断文本不得
 * 出现 `null`」这两条判据必须在无平台的单测里可复现——注入一个会抛的读取器即等价于 243/253 上
 * `RegistryValue.asString()` 抛 `MissingResourceException` 的现场（`resolveRequiredValue` 语义）。
 *
 * @param read 原始取值；返回 null / 空白 / 含 `null` 字样都按「不可读」处理
 */
internal fun platformLogCaptureState(read: () -> String?): String {
    val raw = runCatching { read() }.getOrNull()
    // 「含 null 字样一律不可读」：诊断行不得出现 null（`String.valueOf(null)` 形态），
    // 而 registry 合法取值只有 all/off/only_* 一类，撞上 null 字样只可能是坏值。
    val value = raw?.trim()?.takeIf { it.isNotEmpty() && !it.contains("null", ignoreCase = true) }
        ?: return MpSqlVisualizerBundle.message("log.diag.platformLogCapture.unreadable")
    return MpSqlVisualizerBundle.message("log.diag.platformLogCapture", value.take(PLATFORM_LOG_CAPTURE_VALUE_MAX))
}

/** 取值展示长度上限：registry 取值都是短枚举，超长只可能是坏值（截断即兜底）。 */
private const val PLATFORM_LOG_CAPTURE_VALUE_MAX = 32

/**
 * 生产取数（**唯一**平台依赖点）：只读 [PLATFORM_LOG_CAPTURE_REGISTRY_KEY]。
 *
 * 键不存在（243/253）或 registry 未就绪时 `asString()` 抛 `MissingResourceException`——
 * 由 [platformLogCaptureState] 的 `runCatching` 兜住并落「不可读」，**绝不抛给 EDT 诊断拍**。
 * 禁用 `Registry.is` 形态（反引号约定见 `RegistryIsBacktickGuardTest`），本函数只读字符串值。
 */
internal fun platformLogCaptureStateLive(): String =
    platformLogCaptureState {
        com.intellij.openapi.util.registry.Registry.get(PLATFORM_LOG_CAPTURE_REGISTRY_KEY).asString()
    }

/**
 * 诊断行文案；不需要诊断时返回 null（未捕捉 / 已有条目——空态文案由面板还原为默认）。
 */
internal fun captureDiagnosticsText(d: CaptureDiagnostics): String? {
    if (!d.capturing || d.entryCount > 0) return null
    val head = MpSqlVisualizerBundle.message("log.diag.capturing")
    val enhanced = if (d.enhancedStatus == null) {
        MpSqlVisualizerBundle.message("log.diag.enhancedOff")
    } else {
        // T-DevAcceptFix2 ⑤：增强通道状态后恒挂「已收事件 N 条」——判「事件到没到」的唯一判别量
        MpSqlVisualizerBundle.message("log.diag.enhancedWithEvents", d.enhancedStatus, d.agentEventsReceived)
    }
    // T-CaptureCatchAll 券02/03：增强通道的**事实补充**与状态同处首行（不新增语义行——空态折行
    // 守卫锁定「三行语义」形态，第四行会被面板右边界裁掉）：
    //  - 活性回落解封：桥为什么在产出；
    //  - attach 覆盖：为什么 agent 没产出。
    val enhancedParts = buildList {
        add(enhanced)
        if (d.activityFallbackActive) add(MpSqlVisualizerBundle.message("log.diag.activityFallback"))
        addAll(attachCoverageNotes(d.attachStats))
    }
    val console = MpSqlVisualizerBundle.message("log.diag.console", d.consolesAttached, d.linesSeen)
    // T-RA-03：丢弃/短路计数只在非零时挂尾——零值是常态，常态不该给诊断行添噪；
    // 非零则意味着「桥看到过行却没产出」，是排障时最先要看的两条线索。
    val dropped = buildList {
        if (d.replayDropped > 0L) add(MpSqlVisualizerBundle.message("log.diag.replayDropped", d.replayDropped))
        if (d.epShortCircuited > 0L) add(MpSqlVisualizerBundle.message("log.diag.epShortCircuit", d.epShortCircuited))
        // T-DevAcceptFix2 ⑩：屏蔽规则命中——用户自建规则的拦截是设计内行为，但必须可见
        if (d.suppressed > 0L) add(MpSqlVisualizerBundle.message("log.diag.suppressed", d.suppressed))
        // T-ConsoleLogCaptureAbsorb P2-C（C，仅诊断）：重复行文本次数——> 0 才显示（零值是常态）。
        // 绝不参与重放/重置判定（D-2 定案），面板只把它当「排障时看一眼」的读数。
        if (d.duplicateLineOccurrences > 0L) {
            add(MpSqlVisualizerBundle.message("log.diag.duplicateLines", d.duplicateLineOccurrences))
        }
        // T-ConsoleLogCaptureAbsorb P1-1（I）：平台 Log Capture 状态（只读 registry）——排在控制台
        // 语义行末尾：它是平台侧事实，不影响「行被谁吃了」那几档的读数顺序。
        d.platformLogCapture?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    // T-AgentDiagWrap T-04：语义行按「读的人下一步要干什么」切——
    // 第一行「在捕捉吗 + 增强通道通不通」，第二行「控制台通道通不通 + 行被谁吃了」，
    // 第三行「所以下一步该做什么」。三者混成一行时，被面板右边界裁掉的总是第三行（可执行的那句）。
    val channels = (listOf(head) + enhancedParts).joinToString(SEP)
    val consoleLine = (listOf(console) + dropped).joinToString(SEP)
    val hintKey = when {
        d.waitingForConsole -> "log.diag.hint.waiting"
        d.linesSeen <= 0L -> "log.diag.hint.noOutput"
        else -> "log.diag.hint.noSql"
    }
    return "$channels\n$consoleLine\n${MpSqlVisualizerBundle.message(hintKey)}"
}

/** 通道片段分隔符（同一语义行内的并列项）。 */
private const val SEP = "｜"

// ---------- T-AgentDiagWrap T-04：空态文案「文本 → 显示」 ----------

/** 折行宽度下限：窗口尚未布局（首帧 / 隐藏卡）时算出的可用宽度可能是 0 或负值，clamp 到这里。 */
internal const val EMPTY_TEXT_MIN_WIDTH_PX = 200

/** 列表尚未布局时的兜底宽度（不 clamp 到下限，而是给一个像样的初始排版宽度）。 */
internal const val EMPTY_TEXT_FALLBACK_WIDTH_PX = 400

/** 折行时左右各留的余量：空态文案居中，贴边会让人以为还有下文。 */
internal const val EMPTY_TEXT_EDGE_PADDING_PX = 12

/** 空态引导链接之间的分隔（T-SettingsFocusFromLink）。 */
internal const val EMPTY_LINK_SEPARATOR = "　·　"

/**
 * 空态引导链接行渲染（T-SettingsFocusFromLink，**唯一入口**）。
 *
 * 必须「`appendLine("")` 起新行 + `appendText` 追加」——平台 `StatusText.appendSecondaryText`
 * 内部固定写 **row=1**（第二行/副列语义：243 源码 `appendText(true, 1, …)`）：多行空态文案下
 * 用它追加链接会把链接叠印进第二行中段（20261010 真机实证「三个链接贴在一起」）；单链接历史
 * 实现显正常只因文案恰好两行、row 1 恰为末行。复发由源码守卫 `EmptyTextLinkApiGuardTest` 拦截。
 */
internal fun appendLinkRow(
    status: com.intellij.util.ui.StatusText,
    links: List<Pair<String, java.awt.event.ActionListener>>,
) {
    status.appendLine("")
    links.forEachIndexed { index, (text, listener) ->
        if (index > 0) status.appendText(EMPTY_LINK_SEPARATOR)
        status.appendText(text, com.intellij.ui.SimpleTextAttributes.LINK_ATTRIBUTES, listener)
    }
}

/**
 * 空态文案折行（纯函数，零平台依赖）：把「语义行（`\n` 分隔）」按像素宽度软折成「视觉行」列表。
 *
 * 为什么折行必须在写入前自己算：面板空态用的是 `JBList` 的 `StatusText`（内部是
 * `SimpleColoredComponent`），它**既不解析 HTML、也不把 `\n` 当换行**——
 * `\n` 被当普通字符画成零宽，两段文字被无声拼接成一行，超宽只裁不折
 * （本次现场读数里被裁掉的恰是「控制台有输出但未见 MyBatis SQL 日志……请确认 mapper 包日志级别为 debug」
 * 这句唯一可执行的提示）。平台侧唯一的多行手段是 `StatusText.appendLine`（每行一个 Fragment，
 * `paintColumnInBounds` 逐 Fragment 单独绘制），但它同样不折行——所以折行只能自己算，
 * 再把视觉行逐条 `appendLine`。
 *
 * @param widthPx 可用像素宽度；小于 [EMPTY_TEXT_MIN_WIDTH_PX] 时按该下限排版（防 0 宽死循环/整段压平）
 * @param measure 单串像素宽度测量（渲染层传 `FontMetrics::stringWidth`；测试传可预测桩，保持纯函数）
 */
internal fun wrapEmptyTextLines(text: String, widthPx: Int, measure: (String) -> Int): List<String> {
    val width = if (widthPx < EMPTY_TEXT_MIN_WIDTH_PX) EMPTY_TEXT_MIN_WIDTH_PX else widthPx
    return text.split('\n').flatMap { wrapSingleLine(it, width, measure) }
}

/** 单条语义行的贪心折行：优先在空白处断（英文 bundle），无空白则按字符断（中文）。 */
private fun wrapSingleLine(line: String, widthPx: Int, measure: (String) -> Int): List<String> {
    if (line.isEmpty()) return listOf(line)
    val out = ArrayList<String>()
    var start = 0
    while (start < line.length) {
        var width = 0
        var i = start
        var lastSpace = -1
        while (i < line.length) {
            val cw = measure(line[i].toString())
            // i > start：首个字符即便自身超宽也必须吃掉，否则死循环
            if (width + cw > widthPx && i > start) break
            if (line[i] == ' ') lastSpace = i
            width += cw
            i++
        }
        if (i >= line.length) {
            out.add(line.substring(start).trimEnd())
            break
        }
        val cut = if (lastSpace > start) lastSpace else i
        out.add(line.substring(start, cut).trimEnd())
        start = cut
        while (start < line.length && line[start] == ' ') start++
    }
    return if (out.isEmpty()) listOf(line) else out
}
