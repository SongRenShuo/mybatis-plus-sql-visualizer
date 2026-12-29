package cn.song.mybatisplus.visualizer.execute

import com.intellij.openapi.diagnostic.Logger
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import javax.swing.JPanel

/**
 * T-ResultAreaFlicker T2：结果区回收**静默期去抖 + 单飞协调器**测试。
 *
 * 用户录屏（4.67s / 140 帧）实证：点「执行 SQL」后约 2.4s 内下半区整块消失↔出现 5 次以上，
 * 消失时长多数 ≈300ms——与旧节流常量 `RESULT_RECLAIM_MIN_INTERVAL_MS = 300L` 吻合。拉锯来自
 * DBN 在新建结果页签窗口内反复 reparent + 我方三条抢回路径各自立即抢回。
 *
 * 本用例锁定：
 *  1. [decideReclaim] 纯决策（Noop / Wait(delayMs) / ReclaimNow）与边界；
 *  2. 静默窗口内的多次 detach **合并为一次回收**（旧实现在窗口内直接丢弃且零日志）；
 *  3. [ResultReclaimCoordinator.requestSwap] 同 key 单飞（在途请求合并）。
 */
class ResultReclaimCoordinatorTest : BasePlatformTestCase() {

    private val log: Logger = Logger.getInstance(ResultReclaimCoordinatorTest::class.java)

    override fun tearDown() {
        try {
            // 协调器是 object 单例：状态（静默窗口 / 计数 / 挂起 Timer）必须逐用例复位
            ResultReclaimCoordinator.reset()
        } finally {
            super.tearDown()
        }
    }

    // ==================== 纯决策 decideReclaim ====================

    /** 静默窗口内：只等待，且等待时长 = 窗口剩余量（用生产常量，钉住 800ms 口径）。 */
    fun testDecideReclaim静默窗口内只等待() {
        val d = decideReclaim(
            nowMs = 1_000L,
            lastDetachAtMs = 900L,
            quietMs = RESULT_RECLAIM_QUIET_MS,
            mounted = false,
            attempts = 0,
            maxAttempts = 60,
        )
        assertEquals(
            "静默窗口内必须等待（不得立即回收），等待时长=窗口剩余量",
            ReclaimDecision.Wait(RESULT_RECLAIM_QUIET_MS - 100L),
            d,
        )
    }

    /** 距最近一次失联已过静默窗口：可回收。 */
    fun testDecideReclaim静默到期可回收() {
        val d = decideReclaim(
            nowMs = 2_000L,
            lastDetachAtMs = 900L,
            quietMs = 800L,
            mounted = false,
            attempts = 0,
            maxAttempts = 60,
        )
        assertEquals("静默窗口到期应回收", ReclaimDecision.ReclaimNow, d)
    }

    /** 边界：恰好等于静默窗口即到期（`>=`，不等下一次再判一轮）。 */
    fun testDecideReclaim恰好等于静默窗口即回收() {
        val d = decideReclaim(
            nowMs = 1_700L,
            lastDetachAtMs = 900L,
            quietMs = 800L,
            mounted = false,
            attempts = 0,
            maxAttempts = 60,
        )
        assertEquals("now-last == quiet 即视为静默到期", ReclaimDecision.ReclaimNow, d)
    }

    /** 已在位：恒 Noop（幂等，回收守卫每拍都调也不会抖动）。 */
    fun testDecideReclaim已在位恒Noop() {
        val d = decideReclaim(
            nowMs = 9_999L,
            lastDetachAtMs = 0L,
            quietMs = 800L,
            mounted = true,
            attempts = 0,
            maxAttempts = 60,
        )
        assertEquals("结果组件已在位时不得再回收", ReclaimDecision.Noop, d)
    }

    /** 达上限：Noop（面板关闭后不再无限抢回，让 DBN 拿回控制台）。 */
    fun testDecideReclaim达上限Noop() {
        val d = decideReclaim(
            nowMs = 9_999L,
            lastDetachAtMs = 0L,
            quietMs = 800L,
            mounted = false,
            attempts = 60,
            maxAttempts = 60,
        )
        assertEquals("回收次数达上限后必须停止", ReclaimDecision.Noop, d)
    }

    /** 静默窗口常量与整控台 rehost 去抖对齐（800ms）。 */
    fun test静默窗口常量与rehost去抖对齐() {
        assertEquals("静默窗口应与 REHOST_MIN_INTERVAL_MS 同口径（800ms）", 800L, RESULT_RECLAIM_QUIET_MS)
    }

    // ==================== 静默期去抖：多次 detach 合并为一次回收 ====================

    /**
     * 静默窗口内的 5 次 detach（DBN 连续 reparent）→ **只回收一次**。
     *
     * 旧实现：300ms 节流窗口内的移除被 `return false` 直接丢弃（既抢不回来也无日志），窗口外的
     * 每次都立即抢回 → 与 DBN 形成 ≈300ms 的「消失↔出现」拉锯（录屏实证）。
     */
    fun test静默窗口内多次detach只回收一次() {
        ResultReclaimCoordinator.quietMs = 120L
        val top = JPanel()
        val result = JPanel()
        val sp = DataSourceSelector.buildConsoleSplitPane(top, result) as javax.swing.JSplitPane
        val host = resultHostOf(sp)
        assertNotNull("夹具前提：split 底部是常驻底槽", host)
        assertTrue("夹具前提：结果组件挂在底槽内", host!!.isAncestorOf(result))

        // ① DBN reparent：把结果组件搬进外部宿主（底槽收到 componentRemoved → 守卫记失联）
        JPanel().add(result, java.awt.BorderLayout.CENTER)
        assertEquals("夹具前提：守卫已观察到失联", 1, ResultReclaimCoordinator.detachCountForTest())
        assertSame("T1：底槽仍是 split 的底部（结构不动）", host, sp.bottomComponent)

        // ② 同一静默窗口内再有 4 次失联（DBN 连续 reparent）——应合并成一次回收
        repeat(4) {
            Thread.sleep(10)
            // force=true：headless 下 split 永不 isShowing，跳过该判据（生产由面板在显示时给）
            ResultReclaimCoordinator.noteDetach(sp, result, log, force = true, reason = "componentRemoved")
        }
        assertEquals("夹具前提：5 次失联都已被记账", 5, ResultReclaimCoordinator.detachCountForTest())
        // 泵 EDT：旧实现（noteDetach 里直接 invokeLater 抢回）此刻已经挂回，新实现仍在静默窗口内
        UIUtil.dispatchAllInvocationEvents()
        assertEquals("静默窗口内不得抢先回收", 0, ResultReclaimCoordinator.attemptsForTest())

        // ③ 静默窗口到期 → 单发 Timer 触发**一次**回收
        assertTrue(
            "静默窗口到期后应回收一次",
            waitUntil(3000) { ResultReclaimCoordinator.attemptsForTest() == 1 },
        )
        assertEquals("5 次 detach 合并为一次回收", 1, ResultReclaimCoordinator.attemptsForTest())
        assertTrue("回收后结果组件回到常驻底槽", host.isAncestorOf(result))
        assertSame("split 底部始终是底槽（结构不变）", host, sp.bottomComponent)

        // ④ 稳态：已在位，后续拍不得再回收（幂等，防抖动）
        UIUtil.dispatchAllInvocationEvents()
        Thread.sleep(250)
        UIUtil.dispatchAllInvocationEvents()
        assertEquals("在位后不得继续回收", 1, ResultReclaimCoordinator.attemptsForTest())
    }

    // ==================== T3：回收后统一复位分隔 ====================

    /**
     * 回收成功后必须**复位分隔**（[restoreResultDivider]）——旧实现只把组件挂回底部、divider
     * 不动，重挂后先呈「0 高折叠外观」，要等 `embedConsole` 的 `invokeLater` 补拍或
     * `componentResized` 首触才展开（第二重闪烁来源）。
     *
     * 反向探针：去掉协调器里的 restoreResultDivider 调用 ⇒ 本用例红（divider 停在 1.0）。
     */
    fun test回收后必须复位分隔为执行态() {
        ResultReclaimCoordinator.quietMs = 0
        val top = JPanel()
        val result = JPanel()
        val sp = DataSourceSelector.buildConsoleSplitPane(top, result) as javax.swing.JSplitPane
        sp.setSize(400, 600)
        // 夹具：先呈折叠态（预览态折叠 divider=1.0）
        DataSourceSelector.applyConsoleBottomCollapse(sp, true, "test-setup")
        assertTrue(
            "夹具前提：先呈折叠态（实际 ${sp.dividerLocation}/${sp.height}）",
            sp.dividerLocation >= sp.height * 95 / 100,
        )

        // DBN 把结果组件 reparent 走 → 静默窗口到期回收
        JPanel().add(result, java.awt.BorderLayout.CENTER)
        ResultReclaimCoordinator.noteDetach(
            sp, result, log,
            embedMode = ConsoleEmbedMode.EXECUTE,
            force = true,
            reason = "componentRemoved",
        )
        assertTrue(
            "静默窗口到期后应回收一次",
            waitUntil(3000) { ResultReclaimCoordinator.attemptsForTest() == 1 },
        )

        assertTrue(
            "T3：回收后必须按嵌入模式复位分隔（EXECUTE → 0.6），实际 ${sp.dividerLocation}/${sp.height}",
            sp.dividerLocation in (sp.height * 55 / 100)..(sp.height * 65 / 100),
        )
        assertTrue(
            "结果组件回到常驻底槽",
            (sp.bottomComponent as java.awt.Container).isAncestorOf(result),
        )
    }

    // ==================== 单飞换入 requestSwap ====================

    /** 同 key 在途换入合并为一次；执行完成后再请求可再次执行。 */
    fun test同key换入单飞合并() {
        var runs = 0
        ResultReclaimCoordinator.requestSwap("k", log) { runs++ }
        ResultReclaimCoordinator.requestSwap("k", log) { runs++ }
        ResultReclaimCoordinator.requestSwap("k", log) { runs++ }
        UIUtil.dispatchAllInvocationEvents()
        assertEquals("同 key 在途换入必须合并为一次", 1, runs)

        ResultReclaimCoordinator.requestSwap("k", log) { runs++ }
        UIUtil.dispatchAllInvocationEvents()
        assertEquals("上一轮结束后同 key 可再次换入", 2, runs)
    }

    /** 不同 key 各自单飞（contentAdded / refresh 两路不互相吞）。 */
    fun test不同key互不吞并() {
        var a = 0
        var b = 0
        ResultReclaimCoordinator.requestSwap("contentAdded", log) { a++ }
        ResultReclaimCoordinator.requestSwap("refresh", log) { b++ }
        UIUtil.dispatchAllInvocationEvents()
        assertEquals("contentAdded 换入应执行", 1, a)
        assertEquals("refresh 换入应执行", 1, b)
    }

    /** reset 复位状态：静默窗口回默认、计数清零（dropSharedConsole/releaseForPanel 口径）。 */
    fun testReset复位状态() {
        ResultReclaimCoordinator.quietMs = 10L
        ResultReclaimCoordinator.noteDetach(
            sp = javax.swing.JSplitPane(
                javax.swing.JSplitPane.VERTICAL_SPLIT, JPanel(), JPanel(),
            ),
            candidate = JPanel(),
            log = log,
            reason = "componentRemoved",
        )
        assertEquals(1, ResultReclaimCoordinator.detachCountForTest())

        ResultReclaimCoordinator.reset()

        assertEquals("静默窗口应复位为默认值", RESULT_RECLAIM_QUIET_MS, ResultReclaimCoordinator.quietMs)
        assertEquals("失联计数应清零", 0, ResultReclaimCoordinator.detachCountForTest())
        assertEquals("回收计数应清零", 0, ResultReclaimCoordinator.attemptsForTest())
    }

    /** 泵 EDT + 等待异步条件成立（回收走单发 Swing Timer，回调在 EDT 上）。 */
    private fun waitUntil(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!cond() && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents()
            Thread.sleep(20)
        }
        return cond()
    }
}
