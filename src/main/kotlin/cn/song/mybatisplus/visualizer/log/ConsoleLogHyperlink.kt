package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.HyperlinkInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project

/**
 * P2-1（B）控制台日志行超链接（**默认关**，开关 `logConsoleHyperlinkEnabled`）。
 *
 * 学平台 Log Capture 的 UX：`consoleFilterProvider` EP 的 filter 对控制台行返回一个
 * [Filter.Result]，Ctrl+点击即触发 [HyperlinkInfo.navigate]。差别是本插件给**可见的短范围链接**
 * （关键字起点 → 行尾），平台给整行不可见链接——按 `EditorHyperlinkSupport.choosePreferredLink`
 * 的取胜序「可见 > 范围短 > start 小」，同一行两条链接并存时本插件这条胜出（平台 filter 链
 * 无「先到先得」，`CompositeFilter` 顺序遍历全部 filter 并 merge，唯一提前终止是
 * `NextAction.EXIT`，本插件与平台都不设）。这正是本开关默认关、且设置页文案必须明示
 * 「不再弹 IDEA 堆栈面板」的原因。
 *
 * **纯函数 + 幂等**：区间只由行文本与解析前缀算出，不看调用次数、不持状态——平台
 * `ConsoleViewImpl.rehighlightHyperlinksAndFoldings()` 会从第 0 行重跑全部 filter（见
 * [ConsoleReplayGuard] 类注释），任何「按调用次数推进」的实现都会在重放时产出错位链接。
 *
 * **跨版本**：只用 243→263 逐版核过的公开签名（台账 §2.1 第 1 行）——
 * `Filter.Result(int, int, HyperlinkInfo)`（243 与 263 均存在，已 javap 逐版核验）与
 * `HyperlinkInfo.navigate(Project)`；**不用** `Filter$ResultItem.setInvisibleLink`（261+，
 * 243/253 无，需反射降级——本插件给可见链接，不需要它），也不引用任何平台 internal 类。
 */
internal object ConsoleLogHyperlink {

    private val LOG = Logger.getInstance(ConsoleLogHyperlink::class.java)

    /** MyBatis 结果行标记（`<==      Total: 1`）：无配置项，按固定标记定位。 */
    private const val RESULT_MARKER = "<=="

    /** 轻提示标题键（`LogEntryJumpOps.showToast` 的口径：纯告知不打断）。 */
    private const val TOAST_TITLE_KEY = "log.console.hyperlink.title"

    /**
     * 该行可点区间的**起点**（相对行首偏移）；非 MyBatis 行返回 null。终点恒为行尾。
     *
     * 顺序＝语义优先级：SQL 行（`Preparing:`）> 参数行（`Parameters:`）> 结果行（`<==`）。
     * 前缀定位与 [MyBatisLogParser] 的 `extractAfterKeyword` 同口径：`mixedPrefix=true` 按
     * 关键字 `indexOf`（容忍日志框架前缀），`false` 只认行首。
     *
     * 幂等：只读 [line] 与三个配置值，无状态、无副作用——连续调用任意次结果相同。
     */
    internal fun linkStart(line: String, sqlPrefix: String, paramPrefix: String, mixedPrefix: Boolean): Int? {
        if (line.isEmpty()) return null
        keywordStart(line, sqlPrefix, mixedPrefix)?.let { return it }
        keywordStart(line, paramPrefix, mixedPrefix)?.let { return it }
        val resultIdx = line.indexOf(RESULT_MARKER)
        if (resultIdx < 0) return null
        val payload = line.substring(resultIdx + RESULT_MARKER.length)
        return if (payload.isNotBlank()) resultIdx else null
    }

    /**
     * EP 通道产出：开关关 → null（**现有行为逐字不变**）；开关开 → 该行的短范围可见链接；
     * 非 MyBatis 行 → null。`project` 由平台在 `HyperlinkInfo.navigate` 时传入，产出期不需要。
     */
    internal fun resultFor(line: String): Filter.Result? {
        val state = PluginSettings.getInstance().state
        if (!state.logConsoleHyperlinkEnabled) return null
        val start = linkStart(line, state.logSqlPrefix, state.logParamPrefix, state.logMixedPrefix) ?: return null
        // 防御：起点越界（空区间链接平台无法高亮）不产出
        if (start >= line.length) return null
        return Filter.Result(start, line.length, Info(line, state.logSqlPrefix, state.logMixedPrefix))
    }

    /**
     * 从 `Preparing:` 行取 SQL 正文（供点击行为用）；非 SQL 行返回 null。
     * 与 [linkStart] 同口径定位前缀，保证「点了哪一段」与「解析的是哪一段」一致。
     */
    internal fun sqlTextOf(line: String, sqlPrefix: String, mixedPrefix: Boolean): String? {
        val idx = keywordStart(line, sqlPrefix, mixedPrefix) ?: return null
        return line.substring(idx + sqlPrefix.length).trim().ifEmpty { null }
    }

    /**
     * 关键字起点（`mixedPrefix=true` 宽容定位 / `false` 行首精确），与解析器同口径。
     *
     * 关键字后必须有正文才算「带 payload 的日志行」：`==>  Preparing:` 独占一行（SQL 在下一行）
     * 时该行没有可预览内容，不出链接——否则点开只会得到「这一行不带 SQL」的提示。
     */
    private fun keywordStart(line: String, keyword: String, mixedPrefix: Boolean): Int? {
        if (keyword.isEmpty()) return null
        val idx = if (mixedPrefix) line.indexOf(keyword) else if (line.startsWith(keyword)) 0 else -1
        if (idx < 0) return null
        return if (line.substring(idx + keyword.length).isNotBlank()) idx else null
    }

    /**
     * 点击行为：解析该行并打开本插件 SQL 预览（复用实时页双击的 `SqlPreviewService.showResult`
     * 通道——同一条预览弹窗链，不另造 UI）。
     *
     * 条目来源优先取**已捕获条目**（同 `rawSql` 的最近一条，参数已还原）；未捕获到（未开捕捉 /
     * 条目已淘汰）则用该行 SQL 现造一条（零参数，预览按既有口径提示未绑定参数）。
     * `Parameters:` / `<==` 行本身不带 SQL——不猜前一条语句（并发下会张冠李戴），只给轻提示。
     *
     * 线程：平台在 EDT 调 `navigate`；不在 EDT 时派发过去（弹窗必须 EDT）。任何异常都吞掉并留
     * debug 痕——控制台点击绝不能把异常抛回平台的 hyperlink 处理链。
     */
    internal fun openPreview(project: Project, line: String, sqlPrefix: String, mixedPrefix: Boolean) {
        runCatching {
            val app = ApplicationManager.getApplication()
            if (!app.isDispatchThread) {
                app.invokeLater { openPreview(project, line, sqlPrefix, mixedPrefix) }
                return
            }
            if (project.isDisposed) return
            val state = PluginSettings.getInstance().state
            val sql = sqlTextOf(line, sqlPrefix, mixedPrefix)
            val entry = sql?.let { findCapturedEntry(project, it) }
                ?: sql?.let { lineOnlyEntry(it) }
            if (entry == null) {
                LogEntryJumpOps.showToast(
                    project,
                    TOAST_TITLE_KEY,
                    MpSqlVisualizerBundle.message("log.console.hyperlink.noSql"),
                )
                return
            }
            SqlPreviewService.showResult(
                project,
                entry.toPreviewResult(
                    formatSql = state.logFormatSql,
                    literalRecovery = state.literalParamRecovery,
                    capturedDialect = entry.dialectName,
                ),
            )
        }.onFailure {
            LOG.debug("[P2-1] 控制台超链接点击失败：${it.javaClass.simpleName} ${it.message}")
        }
    }

    /** 已捕获条目里同 `rawSql` 的最近一条（参数已还原，预览最优）；未开捕捉 / 未命中 → null。 */
    private fun findCapturedEntry(project: Project, sql: String): LogSqlEntry? {
        val manager = sqlLogManagerIfCreated(project) ?: return null
        val target = sql.trim()
        if (target.isEmpty()) return null
        return manager.entries.snapshot().lastOrNull { it.rawSql.trim() == target }
    }

    /** 行内 SQL 现造的兜底条目（零参数；预览按既有「未绑定参数」口径提示，不伪造值）。 */
    private fun lineOnlyEntry(sql: String): LogSqlEntry =
        LogSqlEntry(rawSql = sql, restoredSql = sql, params = emptyList(), source = SqlSource.MYBATIS)

    /** 链接载体：只带行文本与产出区间时用的前缀快照（点击与区间同源）。 */
    private class Info(
        private val line: String,
        private val sqlPrefix: String,
        private val mixedPrefix: Boolean,
    ) : HyperlinkInfo {
        override fun navigate(project: Project) {
            openPreview(project, line, sqlPrefix, mixedPrefix)
        }
    }
}
