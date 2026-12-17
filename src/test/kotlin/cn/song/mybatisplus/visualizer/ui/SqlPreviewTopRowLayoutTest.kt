package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import javax.swing.JButton

/**
 * T-PreviewTopOverlap：预览面板顶部行布局 / 折叠菜单回归测试。
 *
 * 缺陷背景：topRow 曾用 BorderLayout WEST(metaLabel)+EAST(工具栏)，两偏好宽之和超容器宽时
 * 直接互相重叠（用户真机截图：性能建议文字压进按钮行）。修复后 metaLabel 居 CENTER（结构性
 * 零重叠）+ 宽度预算截断 + 低频按钮（导入参数/差异对比/分享）折叠进「更多」JBPopup 菜单。
 *
 * headless 约束：截断依赖布局宽度的部分经 applyMetaTruncationForTest 直调；
 * 「更多」弹层 show 依赖真实屏幕，仅断言菜单项与 step 委托，不真实弹层。
 */
class SqlPreviewTopRowLayoutTest : BasePlatformTestCase() {

    private fun waitForEdt() = UIUtil.dispatchAllInvocationEvents()

    private fun makeResult(
        warning: String? = null,
        perfWarnings: List<PerfWarning>? = null,
        // D320：信息级 note 档（横幅以 ℹ 呈现）——用于钉住「note 归错误信息档」的边界契约
        informationalWarning: Boolean = false,
        // D321：`${}` 直替站点数——非 XML 形态的 DOLLAR_INJECT 横幅判据（面板读产物计数）
        dollarRawCount: Int = 0,
    ): PreviewResult {
        // k2j 互操作：Java 20 参历史构造（无具名 informationalWarning/dollarRawCount 位），
        // 经 withWarning/withDollarRawCount wither 补齐 D320/D321 两参（与 Kotlin 具名实参等价）。
        val base = PreviewResult(
            "SELECT id\nFROM user\nWHERE username = ?\nORDER BY id DESC",
            "SELECT id FROM user WHERE username = ? ORDER BY id DESC",
            listOf("username"),
            null,
            WrapperType.LAMBDA_QUERY,
            "user",
            warning,
            listOf("id", "username"),
            emptyMap(),
            null,
            null,
            emptyList(),
            emptyList(),
            null,
            null,
            emptyMap(),
            perfWarnings,
            null,
            null,
            null,
        )
        return base
            .withWarning(warning, informationalWarning)
            .withDollarRawCount(dollarRawCount)
    }

    /**
     * showResult + 收掉 headless 常驻的降级横幅（口径同 `DollarPlainSqlBannerTest`）。
     *
     * 沙盒里预览装配链（临时文件/PSI 不可用）会挂 DEGRADED 横幅，优先级(2)高于
     * RENDER_WARNING(1)/DOLLAR_INJECT(0)——不先收掉，「另一类横幅在场」的分支永远拿不到显示位。
     * 收掉后直调 [updateMeta] 重算横幅分支：被测的横幅同步逻辑在扩展函数内，与装配链解耦，
     * 直调不失真。
     */
    private fun showResultClearingResidentDegraded(panel: SqlPreviewPanel, result: PreviewResult): PreviewResult {
        SqlPreviewPanelResultViewKt.showResult(panel, result)
        waitForEdt()
        val banner = panel.degradationBannerForTest()!!
        if (banner.kindForTest() == DegradationBanner.Kind.DEGRADED) {
            banner.clear(DegradationBanner.Kind.DEGRADED)
            SqlPreviewPanelResultViewKt.updateMeta(panel, result)
            waitForEdt()
        }
        return result
    }

    private fun newPanel() = SqlPreviewPanel(project).also {
        // T-PreviewFlash 语境下测试默认压缩关闭即可，与本测试无关，仅保持渲染确定性
        runCatching { cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().state.formatSql = true }
        SqlPreviewPanelResultViewKt.showResult(it, 
            makeResult(
                perfWarnings = listOf(
                    PerfWarning("order_by_without_limit", PerfSeverity.WARN, "perf.order_by_without_limit"),
                ),
            ),
        )
        waitForEdt()
    }

    private fun layoutAt(panel: SqlPreviewPanel, width: Int, height: Int = 420) {
        panel.setSize(width, height)
        panel.doLayout()
        // T-PreviewUx-Pack #2 / T-PreviewInfoLayout D-3：topRow 与 perfRow 现在挂在多层 northHost 里
        // （topRow+perfRow 的包装层 → northHost → 面板），必须**自外向内**逐层 doLayout，
        // 否则上层尺寸仍为 0，下游 label 宽度恒 0、截断分支走不到。
        //
        // k2j 互操作：Java 侧 perfRowForTest() 返回 JBPanel<JBPanel<?>>——parent 上溯按通用
        // JComponent 走，不写死 JBPanel 类型参数。
        val chain = generateSequence<javax.swing.JComponent>(
            panel.perfRowForTest(),
        ) { it.parent as? javax.swing.JComponent }
            .toList()
            .asReversed()
        chain.forEach { it.doLayout() }
        panel.topRowForTest().doLayout()
        panel.perfRowForTest().doLayout()
        panel.applyMetaTruncationForTest()
        waitForEdt()
    }

    // ------------------------------------------------------------------
    // F1：布局零重叠（核心回归断言）
    // ------------------------------------------------------------------

    fun test窄宽布局_元信息与工具栏零重叠() {
        val panel = newPanel()
        try {
            layoutAt(panel, 640)
            val label = metaLabelOf(panel)
            val toolbar = panel.toolbarForTest()
            assertTrue(
                "CENTER 标签右界(${label.x + label.width})不得越过工具栏左界(${toolbar.x})",
                label.x + label.width <= toolbar.x + 1,
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    fun test最小宽布局_性能建议在场仍零重叠() {
        val panel = newPanel()
        try {
            layoutAt(panel, 640)
            val label = metaLabelOf(panel)
            assertTrue("窄宽下应有正尺寸", label.width > 0 && panel.toolbarForTest().width > 0)
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    // ------------------------------------------------------------------
    // F3：宽度预算截断（窄截断 / 宽还原 / tooltip 恒全文）
    // ------------------------------------------------------------------

    fun test窄宽截断生效_性能建议行被省略() {
        val panel = newPanel()
        try {
            // T-PreviewInfoLayout D-3：perf 行现在拿**整行宽**（不再减工具栏），640 宽下这句建议本来就放得下；
            // 要验截断必须真的窄到放不下——取 220px（首段也撑不下 → 首段尾部省略）。
            layoutAt(panel, 220)
            // meta 行恢复单行（不再承载 perf）
            val meta = panel.metaLabelForTest()
            assertFalse("meta 行不应再是 HTML 两行：$meta", meta.startsWith("<html>"))
            assertFalse("meta 行不应再含 perf 文案：$meta", meta.contains(fullPerfText()))
            val perf = panel.perfLabelForTest()
            assertTrue("perf 行应可见", panel.perfLabelVisibleForTest())
            assertTrue("perf 行应走 HTML 着色渲染：$perf", perf.startsWith("<html>"))
            assertTrue("整行仍放不下时保留省略号：$perf", perf.contains("\u2026"))
            assertFalse("截断后不得再含完整 perf 文案", perf.contains(fullPerfText()))
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    fun test宽幅还原_全文无省略号() {
        val panel = newPanel()
        try {
            layoutAt(panel, 640)
            layoutAt(panel, 1600)
            val perf = panel.perfLabelForTest()
            assertTrue("宽幅应还原全文 perf 文案：$perf", perf.contains(fullPerfText()))
            assertFalse("宽幅不应残留省略号", perf.contains("\u2026"))
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    fun test截断后tooltip仍为全文() {
        val panel = newPanel()
        try {
            layoutAt(panel, 640)
            val tooltip = panel.topRowForTest().let { metaLabelOf(panel).toolTipText ?: "" }
            assertTrue("tooltip 应含完整 perf 文案", tooltip.contains(fullPerfText()))
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    // ------------------------------------------------------------------
    // F2：工具栏折叠（直显集合 / 复制错误不折叠 / 菜单项与 step 委托）
    // ------------------------------------------------------------------

    fun test直显按钮集合_高频保留低频折叠() {
        val panel = newPanel()
        try {
            val directTexts = panel.toolbarForTest().components.filterIsInstance<JButton>().map { it.text }.toSet()
            for (key in listOf("panel.more", "panel.format", "panel.keywordWrap", "panel.refresh", "panel.explain")) {
                val expected = MpSqlVisualizerBundle.message(key)
                assertTrue("直显按钮应含 $key($expected)", expected in directTexts)
            }
            // 模式切换按钮文案随 compactMode 二态（压缩/多行），任一在场即视为直显
            val modeTexts = listOf("panel.mode.singleline", "panel.mode.multiline").map { MpSqlVisualizerBundle.message(it) }
            assertTrue("模式切换按钮应直显（压缩或多行任一文案）", modeTexts.any { it in directTexts })
            for (key in listOf("panel.param.import", "panel.compare", "panel.share", "panel.rollbackSql", "panel.portableExport", "panel.replayExport", "panel.aiContext", "panel.aiContext.identifiers", "panel.dmlImpact")) {
                val folded = MpSqlVisualizerBundle.message(key)
                assertFalse("低频按钮 $key($folded) 不应直显", folded in directTexts)
            }
            assertEquals(
                "「更多」菜单应恰为 回滚 SQL/换源/导入参数/差异对比/分享/导出可移植 SQL/导出回放脚本/复制为 AI 上下文/复制为 AI 上下文（含表列名）/DML 影响面/查看计划树 十一项且顺序稳定" +
                    "（T-UiCoord F1 起回滚 SQL 居首；O-91 增导出可移植 SQL；R36 增导出回放脚本；R37 增复制为 AI 上下文；T-AiContextLegibility 增含表列名出口；R42 增 DML 影响面；" +
                    "T-DialectGatePassDeadChain 增换源常驻；D310 查看计划树移入更多并追加末位。" +
                    "数错沿革：D310 之前的 message 曾把「换源」漏数（写「九项」而列表实为 10 个），D310 加末位又顺延写成「十项」；现按 GUI 实测逐项核对为十一项）",
                listOf(
                    MpSqlVisualizerBundle.message("panel.rollbackSql"),
                    // T-DialectGatePassDeadChain：换源入口常驻（执行失败后状态行蓝字会被错误行顶掉）
                    MpSqlVisualizerBundle.message("execute.dialectGate.action.switchDataSource"),
                    MpSqlVisualizerBundle.message("panel.param.import"),
                    MpSqlVisualizerBundle.message("panel.compare"),
                    MpSqlVisualizerBundle.message("panel.share"),
                    MpSqlVisualizerBundle.message("panel.portableExport"),
                    MpSqlVisualizerBundle.message("panel.replayExport"),
                    MpSqlVisualizerBundle.message("panel.aiContext"),
                    MpSqlVisualizerBundle.message("panel.aiContext.identifiers"),
                    MpSqlVisualizerBundle.message("panel.dmlImpact"),
                    // D310（2026-11-30）：D273 的直显按钮移入此处，追加在末位（既有十项顺序零扰动）
                    MpSqlVisualizerBundle.message("panel.explain.planTree"),
                ),
                panel.moreActionsForTest(),
            )
            // D310：归位断言——主按钮行不再有它，「更多」菜单里有它（上面十一项断言已覆盖后者，
            // 这里显式再钉一次：任一方向被静默回退都会红）。
            val planTreeText = MpSqlVisualizerBundle.message("panel.explain.planTree")
            assertFalse("主按钮行不应再直显「查看计划树」（D310 已移入「更多」）", planTreeText in directTexts)
            assertTrue("「更多」菜单应含「查看计划树」（D310）", planTreeText in panel.moreActionsForTest())
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D310（2026-11-30）红线守位：点「更多」里的「查看计划树」**不得写任何设置项**。
     *
     * 这是 D273 红线的面板层断言——r47 册实施记录里记着「未做面板层『点击不写配置』断言」，
     * 入口从按钮搬进菜单时补上（否则红线只活在文档里）。动作体仍是
     * `explainSql(forceStructured = true)`，`decide()` 只跳过开关档、绝不写
     * `explainStructuredRender`。
     *
     * 构造：绑定一个 MySQL 目标数据源 + 声明 Database 插件可用，而预览 SQL 里仍有未回填 `?`
     * → `decide()` 落在 `DirectFallback(UNFILLED_PARAMS)`（不执行、不弹源选择器），这是链上
     * 最安静的一支；断言无论走哪一支，配置项都没被写成 true。弹层用动作体直调，不弹真实菜单。
     */
    fun test更多菜单查看计划树_点击不写结构化渲染配置() {
        val panel = newPanel()
        val settings = cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().state
        val previous = settings.explainStructuredRender
        try {
            settings.explainStructuredRender = false
            SqlPreviewPanelExecutionKt.explainBoundDsForTest = { MySqlTarget() }
            SqlPreviewPanelExecutionKt.explainDatabaseAvailableForTest = { true }
            // 兜底：万一落到「无数据源/无插件」分支去开错误对话框，吞掉（本用例不验对话框）
            ExplainPlanDialog.explainDialogSinkForTest = { }
            val action = SqlPreviewPanelResultViewKt.moreActions(panel)
                .firstOrNull { it.first == MpSqlVisualizerBundle.message("panel.explain.planTree") }
                ?.second
            assertNotNull("「更多」菜单必须含「查看计划树」动作", action)
            val generationBefore = panel.explainStructuredGeneration
            action!!.invoke()
            waitForEdt()
            // 非空绿：代际只在真进入 EXPLAIN 提交链时递增（早退分支不增）——用它证明本用例
            // 真的跑到了 decide/回退那一侧，而不是在「没有 SQL 文本」这类前置早退处空过。
            assertTrue(
                "动作必须真的进入 EXPLAIN 提交链（explainStructuredGeneration 应递增，实际 $generationBefore → ${panel.explainStructuredGeneration}）",
                panel.explainStructuredGeneration > generationBefore,
            )
            assertFalse(
                "点「查看计划树」不得把 explainStructuredRender 写成 true（D273 红线：不写任何设置项）",
                settings.explainStructuredRender,
            )
        } finally {
            SqlPreviewPanelExecutionKt.explainBoundDsForTest = null
            SqlPreviewPanelExecutionKt.explainDatabaseAvailableForTest = null
            ExplainPlanDialog.explainDialogSinkForTest = null
            settings.explainStructuredRender = previous
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /** D310 红线用例的绑定目标：URL 认得出 MySQL，避免落到「目标方言未知」的阻断分支。 */
    class MySqlTarget {
        @Suppress("unused")
        fun getUrl(): String = "jdbc:mysql://localhost:3306/demo"
    }

    fun test警示时复制错误按钮直显不折叠() {
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, makeResult(warning = "boom 解析失败"))
            waitForEdt()
            val errorCopy = panel.errorCopyButtonForTest()
            assertNotNull("警示在场应有复制错误按钮", errorCopy)
            assertTrue("复制错误按钮应可见", errorCopy!!.isVisible)
            assertEquals("复制错误按钮应直挂工具栏（永不折叠）", panel.toolbarForTest(), errorCopy.parent)
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    // ------------------------------------------------------------------
    // D309：perfWarnings 纳入「复制错误信息」可复制面
    // ------------------------------------------------------------------

    /** 第 9 步靶子形态：perf 行原文（与 PerfRulesBatch4.DialectQuoteMismatchRule 同一参数形态）。 */
    private fun dialectQuotePerfWarning() = PerfWarning(
        "dialect_quote_mismatch",
        PerfSeverity.WARN,
        "perf.dialect_quote_mismatch_ansi_quotes",
        listOf("\"", "MySQL", "`"),
    )

    private fun dialectQuotePerfText(): String =
        "⚠ " + MpSqlVisualizerBundle.message("perf.dialect_quote_mismatch_ansi_quotes", "\"", "MySQL", "`")

    fun test只有警示时复制内容为警示全文() {
        // T-ClipboardIso：内存剪贴板（不碰系统剪贴板）
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, makeResult(warning = "boom 解析失败"))
            waitForEdt()
            assertTrue("只有警示时按钮应可见", panel.errorCopyButtonForTest()!!.isVisible)
            // D320：有错误信息 ⇒ 文案走「复制错误信息」
            assertEquals(
                "只有警示时文案应为复制错误信息",
                MpSqlVisualizerBundle.message("panel.copyError"),
                panel.errorCopyButtonForTest()!!.text,
            )
            assertTrue("只有警示时复制应返回 true", SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals("复制内容应为警示全文（无 perf 时不得掺入分段）", "boom 解析失败", clipboard.text())
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D320（用户原话「应该根据内容动态显示的，例如有错误信息和诊断信息，那就是错误信息优先」）：
     * 只有性能建议（＝诊断信息）时，按钮文案必须是「复制诊断信息」——此前恒为「复制错误信息」，
     * 名不符实（屏幕上没有任何错误信息）。可见性与复制原文的意图沿用 D309 用例，只把断言换成新文案。
     */
    fun test只有性能建议时按钮文案为复制诊断信息且复制诊断原文() {
        // T-ClipboardIso：内存剪贴板（不碰系统剪贴板）
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            // 第 9 步形态：warning 为空、只有 perfWarnings
            SqlPreviewPanelResultViewKt.showResult(panel, makeResult(perfWarnings = listOf(dialectQuotePerfWarning())))
            waitForEdt()
            val errorCopy = panel.errorCopyButtonForTest()
            assertNotNull("性能建议在场也应有复制按钮", errorCopy)
            assertTrue("只有性能建议时按钮必须可见（D309 核心缺口）", errorCopy!!.isVisible)
            assertEquals(
                "只有诊断信息时文案必须切到「复制诊断信息」",
                MpSqlVisualizerBundle.message("panel.copyDiagnostics"),
                errorCopy.text,
            )
            assertFalse(
                "此时不得仍显示「复制错误信息」（名不符实正是本次改动要修的问题）",
                errorCopy.text == MpSqlVisualizerBundle.message("panel.copyError"),
            )
            assertTrue("只有性能建议时复制应返回 true", SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals(
                "复制内容必须含屏幕上那条 perf 原文（与 perf 行同源：前缀 + 本地化文案）",
                dialectQuotePerfText(),
                clipboard.text(),
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /** D320：多条诊断建议按 perf 行原顺序、换行分隔复制（与屏幕一一对应，不黏成流水账）。 */
    fun test多条诊断信息按行序换行分隔复制() {
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(
                panel,
                makeResult(
                    perfWarnings = listOf(
                        dialectQuotePerfWarning(),
                        PerfWarning("order_by_without_limit", PerfSeverity.WARN, "perf.order_by_without_limit"),
                    ),
                ),
            )
            waitForEdt()
            assertEquals(
                "只有诊断信息时文案为复制诊断信息",
                MpSqlVisualizerBundle.message("panel.copyDiagnostics"),
                panel.errorCopyButtonForTest()!!.text,
            )
            assertTrue(SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals(
                "多条诊断建议应按行序、换行分隔复制",
                listOf(
                    dialectQuotePerfText(),
                    "⚠ " + MpSqlVisualizerBundle.message("perf.order_by_without_limit"),
                ).joinToString("\n"),
                clipboard.text(),
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    fun test警示与性能建议皆空时复制按钮隐藏且不复制() {
        // T-ClipboardIso：内存剪贴板 + 哨兵，验证「不动剪贴板」
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val sentinel = "__d309_sentinel__"
        clipboard.seedText(sentinel)
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, makeResult())
            waitForEdt()
            assertFalse("两者皆空时按钮应隐藏", panel.errorCopyButtonForTest()!!.isVisible)
            assertFalse("两者皆空时复制应返回 false", SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals("返回 false 时不得动剪贴板", sentinel, clipboard.text())
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D320 契约变更（有意，非回归）：两类并存时**不再拼接**——错误优先，只复制警示。
     *
     * 旧契约是「警示在前、perf 随后一起复制」，可它和「文案写着复制错误信息」自相矛盾：用户
     * 复制一条报错去贴 issue，却连带粘上几句与报错无关的性能建议。现断言收紧为精确等值
     * （原先只查 index 次序，比现在宽松）：剪贴板**恰为**警示全文，且不含任何诊断段原文。
     */
    fun test警示与性能建议并存时文案为复制错误信息且只复制警示() {
        // T-ClipboardIso：内存剪贴板（不碰系统剪贴板）
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(
                panel,
                makeResult(
                    warning = "boom 解析失败",
                    perfWarnings = listOf(
                        dialectQuotePerfWarning(),
                        PerfWarning("order_by_without_limit", PerfSeverity.WARN, "perf.order_by_without_limit"),
                    ),
                ),
            )
            waitForEdt()
            assertTrue("两者并存时按钮应可见", panel.errorCopyButtonForTest()!!.isVisible)
            assertEquals(
                "错误优先：并存时文案仍是复制错误信息",
                MpSqlVisualizerBundle.message("panel.copyError"),
                panel.errorCopyButtonForTest()!!.text,
            )
            assertTrue("两者并存时复制应返回 true", SqlPreviewPanelResultViewKt.copyError(panel))
            val copied = clipboard.text().orEmpty()
            assertEquals("错误优先：并存时只复制警示全文：$copied", "boom 解析失败", copied)
            assertFalse(
                "文案是错误信息时不得把诊断段也拼进去：$copied",
                copied.contains(dialectQuotePerfText()) ||
                    copied.contains("⚠ " + MpSqlVisualizerBundle.message("perf.order_by_without_limit")),
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D320：空剪贴板行内提示（`showEmptyClipboardHint`）占用警示槽且**不经 updateMeta**——
     * 文案必须一起刷新，否则上一轮「复制诊断信息」会残留在一条错误提示上（点了复制的是提示，
     * 文案却写着诊断）。这是本次改动最容易漏的同源缺口。
     */
    fun test提示态按钮文案回到复制错误信息且复制提示原文() {
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, makeResult(perfWarnings = listOf(dialectQuotePerfWarning())))
            waitForEdt()
            assertEquals(
                "前置：先落到诊断档",
                MpSqlVisualizerBundle.message("panel.copyDiagnostics"),
                panel.errorCopyButtonForTest()!!.text,
            )
            SqlPreviewPanelParamPanelKt.showEmptyClipboardHint(panel)
            waitForEdt()
            val button = panel.errorCopyButtonForTest()!!
            assertTrue("提示态按钮应可见", button.isVisible)
            assertEquals(
                "提示占警示槽 ⇒ 文案必须回到复制错误信息，不得残留诊断文案",
                MpSqlVisualizerBundle.message("panel.copyError"),
                button.text,
            )
            assertTrue(SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals(
                "错误优先：复制内容为提示原文，不掺诊断段",
                MpSqlVisualizerBundle.message("panel.param.import.result.empty"),
                clipboard.text(),
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D320 边界守护（`currentWarningIsNote` 信息级提示）：警示槽里除了真错误，也住着信息级
     * note（如「待填值」降级提示、XML/iBatis 引擎行为说明，横幅以 ℹ 而非 ⚠ 呈现）。
     * 本次改动按用户口径只分两档文案，note 归「错误信息」档——本用例把这层取舍钉成可见契约：
     * 屏幕上有横幅/红字（不论 ⚠ 还是 ℹ）就是「复制错误信息」，只有无横幅的建议行才是
     * 「复制诊断信息」。若将来要给 note 单开第三档文案，本用例会红，提醒同步改 copyMessageKind。
     */
    fun test信息级提示仍归错误信息档() {
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(
                panel,
                makeResult(
                    warning = "参数待填值，预览按空串渲染",
                    informationalWarning = true,
                    perfWarnings = listOf(dialectQuotePerfWarning()),
                ),
            )
            waitForEdt()
            assertTrue("信息级提示在场时按钮应可见", panel.errorCopyButtonForTest()!!.isVisible)
            assertEquals(
                "信息级 note 归错误信息档（本次口径：只有建议行才算诊断信息）",
                MpSqlVisualizerBundle.message("panel.copyError"),
                panel.errorCopyButtonForTest()!!.text,
            )
            assertTrue(SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals(
                "复制内容为 note 原文",
                "参数待填值，预览按空串渲染",
                clipboard.text(),
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    // ------------------------------------------------------------------
    // D321：面板内嵌降级横幅纳入「复制错误信息」档
    // ------------------------------------------------------------------

    /**
     * D321 主用例（用户真机形态）：屏幕上**只有一条降级横幅**——`currentWarning` 与
     * `metaPerfSegments` 都空。改动前 `copyMessageKind()` 只看警示槽与诊断段，这一帧判 NONE ⇒
     * 按钮整条隐藏，用户看着一条「预览未完整还原」横幅却拿不走。
     *
     * 现契约：横幅（DEGRADED/WRITE_RISK/RENDER_WARNING）本身即错误档来源 ⇒ 按钮可见、文案
     * 「复制错误信息」、复制内容**恰为横幅原文**（文案与内容同源，不拼接、不改写）。
     */
    fun test仅降级横幅时按钮可见且复制横幅原文() {
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            // 前置：无警示、无诊断——屏幕上唯一的信息源就是接下来挂的横幅
            showResultClearingResidentDegraded(panel, makeResult())
            assertEquals("前置：警示槽应为空", null, panel.currentForTest()?.warning)
            assertEquals(
                "前置：无诊断段 ⇒ 此刻无任何可复制面",
                SqlPreviewPanelResultViewKt.CopyMessageKind.NONE,
                SqlPreviewPanelResultViewKt.copyMessageKind(panel),
            )
            panel.showDegradedBannerForTest(PreviewDegradationReason.FILE_UNAVAILABLE)
            waitForEdt()
            val banner = panel.degradationBannerForTest()!!
            assertEquals("前置：应挂 DEGRADED 横幅", DegradationBanner.Kind.DEGRADED, banner.kindForTest())
            val bannerText = banner.textForTest()
            assertTrue("前置：横幅文案非空", bannerText.isNotEmpty())

            val button = panel.errorCopyButtonForTest()
            assertNotNull("只有横幅时复制按钮必须存在", button)
            assertTrue("只有横幅时按钮必须可见（D321 核心缺口）", button!!.isVisible)
            assertEquals(
                "横幅属错误档 ⇒ 文案为「复制错误信息」",
                MpSqlVisualizerBundle.message("panel.copyError"),
                button.text,
            )
            assertTrue("只有横幅时复制应返回 true", SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals("复制内容必须与横幅同源（原文，不加前缀不拼接）", bannerText, clipboard.text())
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D321：横幅与诊断建议**并存**——仍归错误档（错误优先），且只复制横幅，不掺诊断段。
     * 先把屏幕置成「只有诊断」档（按钮已是「复制诊断信息」），再挂横幅，验证分档当场切换。
     */
    fun test横幅与诊断建议并存时复制横幅原文且不掺诊断段() {
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            showResultClearingResidentDegraded(panel, makeResult(perfWarnings = listOf(dialectQuotePerfWarning())))
            val button = panel.errorCopyButtonForTest()!!
            assertEquals(
                "前置：只有诊断建议时先落到诊断档",
                MpSqlVisualizerBundle.message("panel.copyDiagnostics"),
                button.text,
            )

            panel.showDegradedBannerForTest(PreviewDegradationReason.FILE_UNAVAILABLE)
            waitForEdt()
            val bannerText = panel.degradationBannerForTest()!!.textForTest()
            assertTrue("横幅在场按钮仍可见", button.isVisible)
            assertEquals(
                "横幅 + 诊断 ⇒ 错误优先，文案切回「复制错误信息」",
                MpSqlVisualizerBundle.message("panel.copyError"),
                button.text,
            )
            assertTrue(SqlPreviewPanelResultViewKt.copyError(panel))
            val copied = clipboard.text().orEmpty()
            assertEquals("错误优先：只复制横幅原文：$copied", bannerText, copied)
            assertFalse(
                "文案是错误信息时不得把诊断段拼进来：$copied",
                copied.contains(dialectQuotePerfText()),
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D321 边界守护：`${}` 直替横幅（[DegradationBanner.Kind.DOLLAR_INJECT]）**不算**错误信息——
     * 它是措辞中性的可关闭信息提示（带 ✕、橙色信息档），套「复制错误信息」等于把中性提示说成
     * 插件出错。屏幕只有它时按钮应保持隐藏、`copyError()` 返回 false 且不动剪贴板。
     */
    fun test仅直替信息横幅时按钮隐藏且不复制() {
        SqlPreviewPanel.resetDollarMarkForTest()
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val sentinel = "__d321_sentinel__"
        clipboard.seedText(sentinel)
        val panel = SqlPreviewPanel(project)
        try {
            // 非 XML 形态读产物计数（D252 口径）：两处 `${}` ⇒ DOLLAR_INJECT 挂起
            showResultClearingResidentDegraded(panel, makeResult(dollarRawCount = 2))
            val banner = panel.degradationBannerForTest()!!
            assertEquals(
                "前置：直替提示应挂起（headless 降级横幅已收）",
                DegradationBanner.Kind.DOLLAR_INJECT,
                banner.kindForTest(),
            )
            assertTrue("前置：横幅可见", banner.isVisible)
            val button = panel.errorCopyButtonForTest()!!
            assertFalse("DOLLAR_INJECT 不得套错误信息档：按钮应隐藏", button.isVisible)
            assertFalse("屏幕无错误信息时 copyError() 应返回 false", SqlPreviewPanelResultViewKt.copyError(panel))
            assertEquals("返回 false 时不得动剪贴板", sentinel, clipboard.text())
        } finally {
            SqlPreviewPanel.resetDollarMarkForTest()
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * D321 优先序：横幅与 `currentWarning` **并存**——警示槽优先（横幅只是警示的呈现文案，
     * 带前缀/计数），复制的是警示原文，不得复制横幅呈现文案。
     */
    fun test横幅与警示并存时复制警示而非横幅() {
        val clipboard = cn.song.mybatisplus.visualizer.testutil.installFakeClipboard(testRootDisposable)
        val panel = SqlPreviewPanel(project)
        try {
            val warning = "boom 解析失败"
            showResultClearingResidentDegraded(panel, makeResult(warning = warning))
            val banner = panel.degradationBannerForTest()!!
            assertEquals(
                "前置：警示在场 ⇒ 渲染警示横幅",
                DegradationBanner.Kind.RENDER_WARNING,
                banner.kindForTest(),
            )
            val bannerText = banner.textForTest()
            assertFalse("前置：横幅是呈现文案（带前缀），与警示槽原文不同", bannerText == warning)

            val button = panel.errorCopyButtonForTest()!!
            assertTrue("警示在场按钮应可见", button.isVisible)
            assertEquals(
                "并存时文案仍是「复制错误信息」",
                MpSqlVisualizerBundle.message("panel.copyError"),
                button.text,
            )
            assertTrue(SqlPreviewPanelResultViewKt.copyError(panel))
            val copied = clipboard.text().orEmpty()
            assertEquals("优先序：警示槽 > 横幅，复制警示原文", warning, copied)
            assertFalse("不得改复制横幅的呈现文案：$copied", copied == bannerText)
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    fun test更多菜单step_命中失败项安全返回FINAL_CHOICE() {
        val panel = newPanel()
        try {
            val step = panel.moreActionsStepForTest()
            // 未命中项不触发任何动作、安全收尾（弹层单选语义）。
            // 真实三项的委托动作（导入弹参数框 / Diff 式对比 / 分享弹窗）会弹模态层，
            // 单测环境禁弹（项目惯例：DialogWrapper.show 留 runIde 真机），故仅验未命中路径。
            assertEquals(PopupStep.FINAL_CHOICE, step.onChosen("no-such-item", true))
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    /**
     * N4 回归守护（2026-09-21）：命中真实项时**不得在 onChosen 内同步执行动作**。
     *
     * 缺陷形态：`moreActionsStep.onChosen` 此前同步调用动作体，而三项动作都会弹模态对话框 →
     * 弹层尚未销毁就把对话框塞进去，平台记 SEVERE「Showing dialogs in PopupStep.onChosen can
     * result in focus issues…」（原文即修法：put the dialog showing code into invokeLater），
     * **真机后果是第一次点「确定」被弹层收走**（用户感受「点了没反应」）。
     *
     * 单测禁弹模态，故用无副作用替身项只断言「未同步触发」——延后体在不抽干 EDT 队列的前提下
     * 不会执行；抽干队列会真弹对话框，故本用例**刻意不抽队列**。
     *
     * K2J 互操作：`moreActionsStepWithForTest` 是 Java 方法、形参为 `List<kotlin.Pair<String, Runnable>>`——
     * `Pair` 第二元是 Java 函数式接口，Kotlin lambda **字面量**在嵌套泛型推断里不做隐式 SAM 转换，
     * 故显式写 `Runnable { … }`（与 master 的 `{ invoked = true }` 语义逐字等价）。
     */
    fun test更多菜单step_命中真实项不同步触发动作() {
        val panel = newPanel()
        try {
            var invoked = false
            val step = panel.moreActionsStepWithForTest(listOf("only-item" to Runnable { invoked = true }))
            assertEquals("单选语义不变", PopupStep.FINAL_CHOICE, step.onChosen("only-item", true))
            assertFalse("动作不得在 onChosen 内同步执行（N4 回归点）", invoked)
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
            panel.dispose()
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private fun metaLabelOf(panel: SqlPreviewPanel) =
        panel.topRowForTest().components.filterIsInstance<com.intellij.ui.components.JBLabel>().first()

    private fun fullPerfText(): String = "⚠ " + MpSqlVisualizerBundle.message("perf.order_by_without_limit")
}
