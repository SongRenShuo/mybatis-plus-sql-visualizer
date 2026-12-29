package cn.song.mybatisplus.visualizer.execute

import com.intellij.openapi.diagnostic.Logger
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import javax.swing.JPanel

/**
 * T-ResultAreaFlicker T1 + T3：**常驻底槽 resultHost** 与**重挂/换入后统一复位分隔**测试。
 *
 * T1（治「整块消失」）：`buildConsoleSplitPane` 的底部由「直接挂 DBN 结果组件」改为「挂常驻
 * 容器 `resultHost`，结果组件挂在底槽内」。DBN reparent 拿走结果组件时只是从底槽被摘走——
 * split 的 `bottomComponent` 恒非空，分隔位置/高度不跳、编辑器不抽动（旧形态下
 * `JSplitPane.remove()` 把 `rightComponent` 置 null，下半区整块消失 = 用户录屏的消失帧）。
 *
 * T3（治「重挂后折叠外观」）：回收/换入成功后统一 `restoreResultDivider(sp, embedMode)`——
 * EXECUTE → 0.6 展开；PREVIEW 无内容 → 1.0 折叠；PREVIEW 有内容 → 0.6 展开。
 */
class ResultHostTest : BasePlatformTestCase() {

    private val log: Logger = Logger.getInstance(ResultHostTest::class.java)

    override fun tearDown() {
        try {
            // 结果区内容判据读 preparedUi/sharedUi 单例槽——用例里植入的假 ui 必须清掉
            DataSourceSelector.preparedUi = null
            DataSourceSelector.sharedUi = null
            ResultReclaimCoordinator.reset()
        } finally {
            super.tearDown()
        }
    }

    // ==================== T1：常驻底槽 ====================

    /** `buildConsoleSplitPane` 的 bottomComponent 恒为常驻底槽，结果组件挂在底槽内。 */
    fun testBuildConsoleSplitPane底部恒为常驻底槽() {
        val top = JPanel()
        val result = JPanel()
        val sp = DataSourceSelectorResultsKt.buildConsoleSplitPane(top, result) as javax.swing.JSplitPane

        val host = DataSourceSelectorResultsKt.resultHostOf(sp)
        assertNotNull("split 底部必须是常驻底槽（T1）", host)
        assertSame("bottomComponent 必须是底槽本体", host, sp.bottomComponent)
        assertSame("顶部块仍是编辑器块", top, sp.topComponent)
        assertTrue("结果组件必须挂在底槽内", host!!.isAncestorOf(result))
        assertTrue("底槽必须带 160px 最小高度兜底（防结果区塌缩）", host.minimumSize.height >= 160)
    }

    /**
     * T1 核心回归：DBN 把结果组件 reparent 走（ServiceViewComponentWrapper）后，
     * **split 结构与 divider 都不变**——下半区不再整块消失。
     */
    fun test结果组件被DBN抢走后split结构与divider不变() {
        val top = JPanel()
        val result = JPanel()
        val sp = DataSourceSelectorResultsKt.buildConsoleSplitPane(top, result) as javax.swing.JSplitPane
        val host = DataSourceSelectorResultsKt.resultHostOf(sp)!!
        sp.setSize(400, 600)
        sp.setDividerLocation(0.6)
        val dividerBefore = sp.dividerLocation
        assertTrue("夹具前提：divider 已落在中段（实际 $dividerBefore/${sp.height}）", dividerBefore > 0)

        // 模拟 DBN：同一个结果组件被 ServiceViewComponentWrapper add() 走
        val thief = com.intellij.execution.services.ServiceViewComponentWrapper(result)

        assertSame("夹具前提：结果组件已被 DBN 抢走", thief, result.parent)
        assertFalse("结果组件已不在底槽内", host.isAncestorOf(result))
        assertSame("T1：split 底部仍是底槽（不再被置 null → 下半区不消失）", host, sp.bottomComponent)
        assertEquals("T1：divider 不因 reparent 而跳动", dividerBefore, sp.dividerLocation)
        assertSame("T1：顶部块不受影响", top, sp.topComponent)
    }

    /** 换入后结果组件回到常驻底槽（`resultHost.isAncestorOf(live)` 为真）。 */
    fun test换入后结果组件回到常驻底槽() {
        val top = JPanel()
        val result = JPanel()
        val sp = DataSourceSelectorResultsKt.buildConsoleSplitPane(top, result) as javax.swing.JSplitPane
        val host = DataSourceSelectorResultsKt.resultHostOf(sp)!!
        sp.setSize(400, 600)

        // DBN 抢走 → 换入助手把它挂回底槽
        com.intellij.execution.services.ServiceViewComponentWrapper(result)
        assertFalse(host.isAncestorOf(result))

        val full = DataSourceSelectorResultsKt.swapResultIntoPersistentConsole(sp, result, top, log)

        assertSame("换入必须复用同一个持久 SplitPane（身份稳定）", sp, full)
        assertTrue("换入后结果组件必须挂在常驻底槽内", host.isAncestorOf(result))
        assertSame("bottomComponent 仍是底槽", host, sp.bottomComponent)
    }

    /** 在位判据（[resultSwapNeeded] 第四判据）：底槽内即稳态，被摘走即需重挂。 */
    fun test在位判据按底槽判定() {
        val top = JPanel()
        val result = JPanel()
        val sp = DataSourceSelectorResultsKt.buildConsoleSplitPane(top, result) as javax.swing.JSplitPane
        val host = DataSourceSelectorResultsKt.resultHostOf(sp)!!

        assertFalse(
            "结果组件仍在底槽内 → 稳态不换入（防每拍重建导致闪烁）",
            DataSourceSelectorResultsKt.resultSwapNeeded(
                sp,
                sp.bottomComponent,
                result,
                result,
                false,
                false,
                true,
            ),
        )

        // DBN reparent 走 → 第四判据命中
        JPanel().add(result, java.awt.BorderLayout.CENTER)
        assertTrue(
            "结果组件被 DBN 摘出底槽 → 必须回收重挂",
            DataSourceSelectorResultsKt.resultSwapNeeded(
                sp,
                sp.bottomComponent,
                result,
                result,
                false,
                false,
                true,
            ),
        )
        assertSame("判据读的是底槽，不是结果组件本身", host, sp.bottomComponent)
    }

    /** `ensureResultHost` 幂等：旧形态 split（底部直接挂结果组件）补建底槽后结构归一。 */
    fun testEnsureResultHost幂等且把旧底部搬进底槽() {
        val top = JPanel()
        val result = JPanel()
        val sp = javax.swing.JSplitPane(javax.swing.JSplitPane.VERTICAL_SPLIT, top, result)

        val host = DataSourceSelectorResultsKt.ensureResultHost(sp)

        assertSame("底槽成为 split 底部", host, sp.bottomComponent)
        assertTrue("旧底部组件被搬进底槽", host.isAncestorOf(result))
        assertSame("重复调用返回同一底槽（幂等）", host, DataSourceSelectorResultsKt.ensureResultHost(sp))
    }

    // ==================== T3：重挂/换入后统一复位分隔 ====================

    /** EXECUTE：重挂后必须展开（divider=0.6）——不再等 componentResized 首触。 */
    fun testRestoreResultDivider_EXECUTE展开为06() {
        val sp = newSplit()
        sp.setDividerLocation(1.0)
        assertTrue(
            "夹具前提：先呈折叠态（实际 ${sp.dividerLocation}/${sp.height}）",
            sp.dividerLocation >= sp.height * 95 / 100,
        )

        DataSourceSelectorResultsKt.restoreResultDivider(sp, ConsoleEmbedMode.EXECUTE, log)

        assertTrue(
            "EXECUTE 必须展开到 ~0.6，实际 ${sp.dividerLocation}/${sp.height}",
            sp.dividerLocation in (sp.height * 55 / 100)..(sp.height * 65 / 100),
        )
        assertTrue("展开态必须恢复 160px 最小高度兜底", sp.bottomComponent.minimumSize.height >= 160)
    }

    /** PREVIEW 且结果区无内容：保持折叠（divider=1.0）——不回归「预览露出空结果区」。 */
    fun testRestoreResultDivider_PREVIEW无内容折叠为10() {
        val sp = newSplit()
        sp.setDividerLocation(0.6)
        DataSourceSelector.preparedUi = null
        DataSourceSelector.sharedUi = null

        DataSourceSelectorResultsKt.restoreResultDivider(sp, ConsoleEmbedMode.PREVIEW, log)

        assertTrue(
            "PREVIEW 无内容必须折叠贴底，实际 ${sp.dividerLocation}/${sp.height}",
            sp.dividerLocation >= sp.height * 95 / 100,
        )
        assertEquals("折叠必须把 160px 兜底让出来", 0, sp.bottomComponent.minimumSize.height)
    }

    /** PREVIEW 且有内容：不得吞掉已有结果 → 展开 0.6。 */
    fun testRestoreResultDivider_PREVIEW有内容展开为06() {
        val sp = newSplit()
        sp.setDividerLocation(1.0)
        // 假 RunnerLayoutUi：有一个结果页签（非 Output）即「有内容」
        DataSourceSelector.preparedUi = fakeUiWithResultContent()

        DataSourceSelectorResultsKt.restoreResultDivider(sp, ConsoleEmbedMode.PREVIEW, log)

        assertTrue(
            "PREVIEW 有内容必须展开（不吞用户可见的结果），实际 ${sp.dividerLocation}/${sp.height}",
            sp.dividerLocation in (sp.height * 55 / 100)..(sp.height * 65 / 100),
        )
    }

    /** 高度未就绪（h=0）时不设 divider——否则后续布局把新增高度全给底部（历史坑）。 */
    fun testRestoreResultDivider高度未就绪不设divider() {
        val sp = newSplit()
        sp.setSize(400, 0)
        val before = sp.dividerLocation

        DataSourceSelectorResultsKt.restoreResultDivider(sp, ConsoleEmbedMode.EXECUTE, log)

        assertEquals("h=0 时不得设 divider", before, sp.dividerLocation)
    }

    // ==================== 夹具 ====================

    /** 400x600 的持久整控台 SplitPane（底槽 + 结果组件）。 */
    private fun newSplit(): javax.swing.JSplitPane {
        val sp = DataSourceSelectorResultsKt.buildConsoleSplitPane(JPanel(), JPanel()) as javax.swing.JSplitPane
        sp.setSize(400, 600)
        return sp
    }

    /** 假 RunnerLayoutUi：`getContents()` 返回一个 Result 页签（供 `resultAreaHasContent` 反射）。 */
    private fun fakeUiWithResultContent(): Any = object {
        @Suppress("unused")
        fun getContents(): Array<Content> =
            arrayOf(ContentFactory.getInstance().createContent(JPanel(), "Result 1", false))
    }
}
