package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.util.MpvsUiColors
import com.intellij.ui.SimpleTextAttributes
import java.awt.Font
import javax.swing.JList
import javax.swing.JPanel

/**
 * 券01（T-PerfSweep27-01）：头部行静态段缓存键——全部影响静态片段形态的设置维度。
 * 键含设置值 = 显示格式严格跟随设置（切换即时重算，免失效钩子），
 * 形态对照 `timestampFormatterCache`「键=格式串天然跟随设置变更」先例。
 * 顶层 public 类型：LogSqlEntry 的缓存字段（public data class 成员）须公开引用它。
 *
 * T-LogMethodName 起 `methodInSource` 也是本键的一维：来源段与方法名段同用
 * `cachedHeaderKey`，键缺这一维会让开关切换后已渲染条目一直复用旧片段（表现为「设置改了没反应」）。
 *
 * T-LogLaunchIdentity 起 `launchIdentityInSource` 同理：来源段（身份段 + 文件段 + 方法名段）
 * 同用 `cachedHeaderKey`，缺这一维则开启/关闭「来源前模块#启动类名」后已渲染条目不会重算。
 */
data class HeaderStaticCacheKey(
    val showDuration: Boolean,
    val tsEnabled: Boolean,
    val tsFormat: String,
    val tsSource: String,
    val badgeDetail: Boolean,
    val slowThresholdMs: Long,
    val methodInSource: Boolean,
    val launchIdentityInSource: Boolean,
)

internal object SqlEntryPresentation {
    private val secondaryAttributes = SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, MpvsUiColors.META_GRAY)

    /**
     * 券01（T-PerfSweep27-01）测试缝：静态段实际计算次数。
     * 先红判据（修复前每次渲染 +1）与反向验证（摘缓存后回红）共用；生产链路无读取方，零行为影响。
     */
    internal var headerCoreComputeCount = 0

    internal fun headerStaticCacheKey(showDuration: Boolean): HeaderStaticCacheKey {
        val state = cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().state
        return HeaderStaticCacheKey(
            showDuration = showDuration,
            tsEnabled = state.logTimestampEnabled,
            tsFormat = state.logTimestampFormat,
            tsSource = state.logTimestampSource,
            badgeDetail = state.dataSourceBadgeDetail,
            slowThresholdMs = state.slowQueryThresholdMs,
            methodInSource = state.showMethodInLogList,
            launchIdentityInSource = state.showLaunchIdentityInLogList,
        )
    }

    /**
     * 头部行片段（T-LogListHeader）：SQL 上方那一行的全部元信息。
     *
     * **顺序与形态完全对齐 `2026.10.23` 版本**（用户 2026-10-26 定案回退）：
     * ```
     * #序号 · 时间戳 · 耗时 · [目标库] · [MCP] · (影响行数) · ⨉去重 · 同结构 N 条 · [文件.java:行号]
     * ```
     *
     * 三个关键点（都是对 `4ba423d3`/`f559049e` 期间偏离的纠正）：
     *  - **来源放最后**，不是紧跟库角标；
     *  - **来源保留完整文件名**（`[UserMapper.java:41]`，带方括号、带 `.java`），
     *    不做骨架化压缩——用户明确「类名为什么要省略，还不如 2026.10.23 版本的」；
     *  - **超宽走顺序截断**（[clipSqlFragments] 从左到右、超出即停、末尾补 `…`），
     *    不再按优先级丢片段（退化梯度机制已删除）。
     *
     * `(影响行数)` 只在 DML 上有值；SELECT 不显示（不补空占位——那会让每行多出一段空白）。
     *
     * T-LogLaunchIdentity：来源段**之前**可再跟一段 `[模块名#启动类名]`（`showLaunchIdentityInLogList`
     * 门控，默认关）——与来源段、方法名段三段的顺序恒为「来源前 → 来源 → 来源后」。
     *
     * T-LogMethodName：来源段之后可再跟一段 `[类名#方法名]`（`showMethodInLogList` 门控，默认关）。
     * 两段并排、各自独立——控制台通道的方法名属于 mapper 接口，与来源文件不是同一个类，
     * 拼进同一片段会造出不存在的成员（详见 [mapperStatementLabel] 与开发计划 §3.3）。
     *
     * 券01（T-PerfSweep27-01）拆段：本函数保持原签名与输出序列（存量测试零改动），
     * 内部改为 [headerStaticFragments] + [headerBadgeFragments] + [headerSourceFragments]
     * 三段组合——渲染层按此分段做条目级缓存（静态/来源段可缓存、徽章段每次算）。
     * **`selected` 参数自此被忽略**：片段层恒产出非选中态属性。选中态着色由
     * `bindHeaderLine` 的 `selectedAttributes(f.attributes, fg)` 无条件覆盖（选中色最终
     * 全部是列表 selectionForeground，片段层选中分支本就不可见），绑定输出逐字节一致。
     */
    fun headerFragments(
        entry: LogSqlEntry,
        selected: Boolean,
        showDuration: Boolean,
        templateCounts: Map<String, Int>,
        dedupeCounts: Map<String, Int> = emptyMap(),
        networkReadings: Map<String, NetworkLatencyReading> = emptyMap(),
    ): List<SqlTextFragment> =
        headerStaticFragments(entry, showDuration) +
            headerBadgeFragments(entry, templateCounts, dedupeCounts, networkReadings = networkReadings) +
            headerSourceFragments(entry)

    /**
     * 静态段（券01 可缓存部分）：序号/时间/耗时/库/MCP/影响行数。
     * 只依赖条目不可变字段与 [HeaderStaticCacheKey] 覆盖的设置维度；恒非选中态。
     */
    fun headerStaticFragments(entry: LogSqlEntry, showDuration: Boolean): List<SqlTextFragment> {
        headerCoreComputeCount++
        return buildList {
            fun addFragment(fragment: Pair<String, SimpleTextAttributes>?) {
                if (fragment != null) add(SqlTextFragment(fragment.first, fragment.second))
            }
            if (entry.sequenceNumber > 0) add(SqlTextFragment("#${entry.sequenceNumber} ", secondaryAttributes))
            addFragment(formatTimestampFragment(entry))
            if (showDuration) addFragment(formatDurationFragment(entry.executionTimeMs, false, entry.durationKind))
            addFragment(formatDatabaseFragment(entry, false))
            addFragment(formatMcpFragment(entry, false))
            addFragment(formatUpdateCountFragment(entry, false))
        }
    }

    /**
     * 动态徽章段（券01 每次算，不可缓存）：⨉去重 + ×N 同结构 + 疑似 N+1（D216）+ 网络链路疑似（T2）。
     * 四个徽章的输入是面板级快照 map，随流式灌入每拍变化——进缓存会吞更新。
     *
     * T-HdAbsorb D216 第二刀：[nplusOneSuspects] 由日志页渲染器从 buffer 窗口判定集取
     * （刷新拍一次产出）；null = 历史页/未接线调用方，回落第一刀会话级计数判定。
     *
     * T-SlowQueryNetAttribution T2（BB-0009）：[networkReadings] 是 `NetworkLatencyService.snapshot()`
     * 的面板级快照（每刷新拍取一次）；空 = 未接线/无读数 → 不出网络徽章（形态与改前一致）。
     * 该段**必须留在动态段**：读数每拍变化，进条目级静态缓存会吞掉归因更新。
     */
    fun headerBadgeFragments(
        entry: LogSqlEntry,
        templateCounts: Map<String, Int>,
        dedupeCounts: Map<String, Int> = emptyMap(),
        nplusOneSuspects: Set<String>? = null,
        networkReadings: Map<String, NetworkLatencyReading> = emptyMap(),
    ): List<SqlTextFragment> = buildList {
        // UI013：同键的其他来源可能有丢弃计数，不能把徽章借给未参与去重的 Sharding 执行。
        dedupeCounts[entry.dedupeKey]?.takeIf { it > 0 && entry.source != SqlSource.SHARDINGSPHERE }?.let {
            add(SqlTextFragment("⨉$it ", secondaryAttributes))
        }
        formatTemplateCountFragment(entry, templateCounts, false)?.let {
            add(SqlTextFragment(it.first, it.second))
        }
        // T-HdAbsorb D216：N+1 嫌疑徽章（阈值 ≥5 Registry 可调；与同模板计数徽章分层）。
        // T-Nplus1Aggregate D235：挂 NPLUS_ONE_BADGE_TAG——点击命中判定靠片段 tag 定位徽章矩形。
        formatNplusOneSuspectFragment(entry, templateCounts, false, nplusOneSuspects)?.let {
            add(SqlTextFragment(it.first, it.second, NPLUS_ONE_BADGE_TAG))
        }
        // T-SlowQueryNetAttribution T2：网络链路疑似徽章（口径与工具栏计数同源：isNetworkSuspect）。
        formatNetworkSuspectFragment(entry, false, networkReadings)?.let {
            add(SqlTextFragment(it.first, it.second))
        }
    }

    /**
     * 来源段（券01 可缓存部分）：`[文件.java:行号]`，无源码位置为空列表。恒非选中态。
     * T-LogLaunchIdentity：开关打开时在其**前**追加 `[模块名#启动类名]`。
     * T-LogMethodName：开关打开时在其后追加 `[类名#方法名]`。两开关同用 [HeaderStaticCacheKey]，
     * 开关切换即整段重算。
     *
     * 组装顺序：`[模块名#启动类名] [文件.java:行号] [类名#方法名]`（来源前 → 来源 → 来源后）。
     */
    fun headerSourceFragments(entry: LogSqlEntry): List<SqlTextFragment> = buildList {
        formatLaunchIdentityFragment(entry, false)?.let { add(SqlTextFragment(it.first, it.second)) }
        formatSourceFragment(entry, false)?.let { add(SqlTextFragment(it.first, it.second)) }
        formatMethodFragment(entry, false)?.let { add(SqlTextFragment(it.first, it.second)) }
    }

    /**
     * 通栏注脚片段（历史遗留：`bed58b64` 把角标/徽章放在 SQL 下方通栏）。
     *
     * T-LogListHeader 起**渲染器不再使用本方法**——注脚行已合并进 [headerFragments]。
     * 保留是因为存量测试仍直接断言它（`SqlEntryPresentationTest`），且它是
     * 「哪些片段属于诊断类」的口径文档。新代码请用 [headerFragments]。
     */
    fun details(
        entry: LogSqlEntry,
        selected: Boolean,
        templateCounts: Map<String, Int>,
        dedupeCounts: Map<String, Int> = emptyMap(),
        includeError: Boolean = false,
    ): List<SqlTextFragment> = buildList {
        fun addFragment(fragment: Pair<String, SimpleTextAttributes>?) {
            if (fragment != null) add(SqlTextFragment(fragment.first, fragment.second))
        }
        addFragment(formatDatabaseFragment(entry, selected))
        addFragment(formatMcpFragment(entry, selected))
        addFragment(formatUpdateCountFragment(entry, selected))
        if (includeError) addFragment(formatErrorFragment(entry))
        dedupeCounts[entry.dedupeKey]?.takeIf { it > 0 && entry.source != SqlSource.SHARDINGSPHERE }?.let {
            add(SqlTextFragment("⨉$it ", secondaryAttributes))
        }
        addFragment(formatTemplateCountFragment(entry, templateCounts, selected))
        // T-HdAbsorb D216：通栏注脚同步嫌疑徽章（存量测试直接断言 details() 的口径文档）
        addFragment(formatNplusOneSuspectFragment(entry, templateCounts, selected))
    }

    fun metadata(
        entry: LogSqlEntry,
        selected: Boolean,
        showDuration: Boolean,
        templateCounts: Map<String, Int>,
        dedupeCounts: Map<String, Int> = emptyMap(),
        showLogDetails: Boolean = false,
    ): List<SqlTextFragment> = buildList {
        fun addFragment(fragment: Pair<String, SimpleTextAttributes>?) {
            if (fragment != null) add(SqlTextFragment(fragment.first, fragment.second))
        }

        if (entry.sequenceNumber > 0) add(SqlTextFragment("#${entry.sequenceNumber} ", secondaryAttributes))
        addFragment(formatTimestampFragment(entry))
        if (showDuration) addFragment(formatDurationFragment(entry.executionTimeMs, selected, entry.durationKind))
        addFragment(formatDatabaseFragment(entry, selected))
        addFragment(formatMcpFragment(entry, selected))
        if (showLogDetails) {
            addFragment(formatUpdateCountFragment(entry, selected))
            addFragment(formatErrorFragment(entry))
            // UI013：同键的其他来源可能有丢弃计数，不能把徽章借给未参与去重的 Sharding 执行。
            dedupeCounts[entry.dedupeKey]?.takeIf { it > 0 && entry.source != SqlSource.SHARDINGSPHERE }?.let {
                add(SqlTextFragment("⨉$it ", secondaryAttributes))
            }
        }
        addFragment(formatTemplateCountFragment(entry, templateCounts, selected))
        // T-HdAbsorb D216：元信息行同步嫌疑徽章（与 headerBadgeFragments 同口径）
        addFragment(formatNplusOneSuspectFragment(entry, templateCounts, selected))
        // T-LogLaunchIdentity：与渲染器同一组合口径（来源前身份段 → 来源 → 方法名），两处不得漂移
        addFragment(formatLaunchIdentityFragment(entry, selected))
        addFragment(formatSourceFragment(entry, selected))
        // T-LogMethodName：与渲染器同一组合口径（来源在前、方法名在后），两处不得漂移
        addFragment(formatMethodFragment(entry, selected))
    }
}

/**
 * 可见行裁剪（T-LogListRail 改判：关键字换行从「前 2 行 + 整行占位符」改为「3 行实内容」）。
 *
 * 原实现超 3 行时取前 2 行、第三行整行放 `… (+N)`，等于**三行只读到两个子句**。用户实测反馈
 * 这种形态下 `WHERE` 之后的子句全部不可见，而 `WHERE` 恰是排查时最需要看的部分。
 *
 * 现形态：三个子句全部渲染，剩余条数作为**末行行尾**的小尾巴（`… (+N)`），
 * 信息量从「2 个子句」提到「3 个子句」，且不增加行高。
 *
 * FORMATTED 不裁剪（格式化模式按用户要求不封顶——SQL 区能高多少就高多少）。
 */
internal fun visibleSqlLines(
    lines: List<List<SqlTextFragment>>,
    mode: SqlListDisplayMode,
): List<List<SqlTextFragment>> {
    if (mode != SqlListDisplayMode.KEYWORD_WRAP || lines.size <= MAX_KEYWORD_WRAP_LINES) return lines
    val hidden = lines.size - MAX_KEYWORD_WRAP_LINES
    val tail = SqlTextFragment(" … (+$hidden)", KEYWORD_WRAP_TAIL_ATTRIBUTES)
    val lastVisible = lines[MAX_KEYWORD_WRAP_LINES - 1] + tail
    return lines.take(MAX_KEYWORD_WRAP_LINES - 1) + listOf(lastVisible)
}

/** 关键字换行的可见行数上限（三个子句：SELECT / FROM / WHERE 量级）。 */
internal const val MAX_KEYWORD_WRAP_LINES = 3

/** 末行小尾巴的着色（灰、不抢 SQL 语法高亮）。 */
private val KEYWORD_WRAP_TAIL_ATTRIBUTES =
    com.intellij.ui.SimpleTextAttributes(
        com.intellij.ui.SimpleTextAttributes.STYLE_PLAIN,
        cn.song.mybatisplus.visualizer.util.MpvsUiColors.META_GRAY,
    )

internal fun selectedAttributes(attributes: SimpleTextAttributes, foreground: java.awt.Color): SimpleTextAttributes =
    SimpleTextAttributes(attributes.style, foreground)

internal fun clipForList(
    fragments: List<SqlTextFragment>,
    list: JList<*>?,
    cell: JPanel,
    colorBarWidth: Int,
): List<SqlTextFragment> {
    if (list == null || list.width <= 0) return fragments
    val width = list.width - cell.insets.left - cell.insets.right - colorBarWidth - list.insets.left - list.insets.right
    val baseFont = list.font ?: return fragments
    val metrics = HashMap<Int, java.awt.FontMetrics>(3)
    return clipSqlFragments(fragments, width) { text, attributes ->
        val style = (if (attributes.style and SimpleTextAttributes.STYLE_BOLD != 0) Font.BOLD else 0) or
            (if (attributes.style and SimpleTextAttributes.STYLE_ITALIC != 0) Font.ITALIC else 0)
        metrics.getOrPut(style) { list.getFontMetrics(baseFont.deriveFont(style)) }.stringWidth(text)
    }
}

internal fun clipSqlFragments(
    fragments: List<SqlTextFragment>,
    maxWidth: Int,
    measure: (String, SimpleTextAttributes) -> Int,
): List<SqlTextFragment> {
    if (maxWidth <= 0 || fragments.isEmpty()) return fragments
    var total = 0
    for (fragment in fragments) total += measure(fragment.text, fragment.attributes)
    if (total <= maxWidth) return fragments

    val ellipsis = "…"
    val clipped = ArrayList<SqlTextFragment>(fragments.size)
    var used = 0
    for (fragment in fragments) {
        val available = maxWidth - used - measure(ellipsis, fragment.attributes)
        if (available <= 0) break
        val text = fragment.text
        if (measure(text, fragment.attributes) <= available) {
            clipped.add(fragment)
            used += measure(text, fragment.attributes)
            continue
        }
        var low = 0
        var high = text.codePointCount(0, text.length)
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            val prefix = text.substring(0, text.offsetByCodePoints(0, mid))
            if (measure(prefix, fragment.attributes) <= available) low = mid else high = mid - 1
        }
        // D235：裁剪保留 tag（被裁徽章片段仍可命中——tag 是片段身份，与文本长度无关）
        if (low > 0) clipped.add(SqlTextFragment(text.substring(0, text.offsetByCodePoints(0, low)), fragment.attributes, fragment.tag))
        used += if (low > 0) measure(clipped.last().text, fragment.attributes) else 0
        break
    }
    val attrs = clipped.lastOrNull()?.attributes ?: fragments.first().attributes
    if (used + measure(ellipsis, attrs) <= maxWidth) clipped.add(SqlTextFragment(ellipsis, attrs))
    return clipped
}
