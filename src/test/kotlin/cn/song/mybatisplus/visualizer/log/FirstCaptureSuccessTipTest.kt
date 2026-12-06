package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.openapi.project.Project
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 首次捕获成功轻提示测试（D317；r48 落地册 §二验收判据 ②「首次弹 / 二次不弹 / 老用户不弹」三分支）。
 *
 * 三层：
 *  - 决策纯函数：[FirstCaptureSuccessTip.shouldTip] 条件矩阵（三分支各一维）；
 *  - 真实置位路径：[FirstCaptureSuccessTip.claimAndMark] 在真实 PluginSettings 上的状态翻转——
 *    「只出现一次」靠的是**持久标志被置位**，只断言布尔式证明不了它；
 *  - 真实接线：经 [SqlLogManager] 入队走到 onEntryAccepted 出口，本入口确实被挂上
 *    （出口里摘掉本入口 → 接线用例即红）；并发首捕只领取一次（「判定与置位同临界区」红线）。
 *
 * 隔离：持久字段 setUp 存、tearDown 原样复位；object 级静态缝 [FirstCaptureSuccessTip.onDecideForTest]
 * 在 tearDown 显式置 null（LESSONS L152）。headless 下真实入口恒静默且不置位，故 wiring 组把
 * 钩子当探针、不依赖通知。
 */
class FirstCaptureSuccessTipTest : BasePlatformTestCase() {

    private var oldShown = false

    override fun setUp() {
        super.setUp()
        // object 级静态缝先清（防同 JVM 前序用例遗留的钩子），持久字段取初值快照后置新装态
        FirstCaptureSuccessTip.resetForTest()
        val s = PluginSettings.getInstance().state
        oldShown = s.firstCaptureSuccessTipShown
        s.firstCaptureSuccessTipShown = false
    }

    override fun tearDown() {
        try {
            FirstCaptureSuccessTip.resetForTest()
            PluginSettings.getInstance().state.firstCaptureSuccessTipShown = oldShown
        } finally {
            super.tearDown()
        }
    }

    // ---------- 决策纯函数：验收判据 ② 三分支 + 其余判据 ----------

    fun test首次捕获成功_弹轻提示() {
        assertTrue("未展示过 + 非老用户 + 本次指路没弹 + 缓冲恰 1 条 + 非 headless → 弹", shouldTip())
    }

    fun test二次不弹_已展示过即静默() {
        assertFalse("已展示过（每安装一次性持久化记忆）→ 二次不再弹", shouldTip(alreadyShown = true))
    }

    fun test老用户不弹_userArmed已为true() {
        assertFalse("userArmed=true（本会话已手动开过捕捉）→ 不弹", shouldTip(userArmed = true))
    }

    fun test本次指路已弹_让位不叠第二条() {
        assertFalse("FirstCaptureGuide 本次已发气球 → 不叠两条「看这里」", shouldTip(guideShownThisTime = true))
    }

    fun test缓冲非首条_不弹() {
        assertFalse("缓冲已有 2 条（本条非首条）→ 不弹", shouldTip(bufferCount = 2))
        assertFalse("缓冲为空 → 不弹", shouldTip(bufferCount = 0))
    }

    fun testHeadless静默() {
        assertFalse("isUnitTestMode → 不弹", shouldTip(unitTestMode = true))
    }

    // ---------- 真实置位路径：「只出现一次」靠持久标志 ----------

    fun test领取即置位_二次领取失败() {
        val s = PluginSettings.getInstance().state
        assertTrue("首条捕获应领取展示权", claim())
        assertEquals("领取后持久标志翻转为 true", true, s.firstCaptureSuccessTipShown)
        assertFalse("同安装第二次捕获不再领取（只出现一次）", claim())
        assertEquals("标志保持 true", true, s.firstCaptureSuccessTipShown)
    }

    /**
     * 验收判据 ②「二次不弹」的端到端形态：不手喂 `alreadyShown`，而是同一个安装**连捕两条** SQL，
     * 第二条到达时读到的必须是第一条留下的持久标志。摘掉 [FirstCaptureSuccessTip.claimAndMark]
     * 里的置位行 → 本例必红（纯函数例 [test二次不弹_已展示过即静默] 对那一刀是失明的）。
     */
    fun test二次不弹_同安装第二条SQL到达时不再领取() {
        val first = claim()
        val second = claim()
        assertTrue("第一条 SQL：首次捕获成功 → 弹", first)
        assertFalse("第二条 SQL：只出现一次 → 不再弹", second)
    }

    fun test并发首捕_只领取一次() {
        val workers = 8
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(workers)
        try {
            val futures = (1..workers).map {
                pool.submit<Int> {
                    start.await()
                    if (claim()) 1 else 0
                }
            }
            start.countDown()
            val wins = futures.sumOf { it.get(30, TimeUnit.SECONDS) }
            assertEquals("8 路并发首捕只应领取 1 次展示权", 1, wins)
        } finally {
            pool.shutdownNow()
        }
    }

    fun test未领取不置位() {
        val s = PluginSettings.getInstance().state
        assertFalse("老用户不领取", FirstCaptureSuccessTip.claimAndMark(false, userArmed = true, bufferCount = 1, unitTestMode = false))
        assertEquals("未领取不得消耗一次性名额", false, s.firstCaptureSuccessTipShown)
    }

    // ---------- 真实接线：SqlLogManager 入队出口确实挂了本入口 ----------

    private class FakeBridge : SqlLogConsoleBridge(SqlLogEntryBuffer()) {
        override fun attach(project: Project): Boolean = true
        override fun hasMainConsole(): Boolean = true
    }

    private fun manager(): SqlLogManager = SqlLogManager(project).apply {
        installBridgeForTest(FakeBridge())
    }

    private fun entry(sql: String = "SELECT 1") = LogSqlEntry(
        rawSql = sql,
        restoredSql = sql,
        params = emptyList(),
        timestamp = 0L,
    )

    fun test接线_入队即触发本入口判定() {
        val manager = manager()
        try {
            val seen = mutableListOf<Pair<Boolean, Boolean>>()
            FirstCaptureSuccessTip.onDecideForTest = { alreadyShown, userArmed, _ -> seen += alreadyShown to userArmed }
            manager.entries.addEntry(entry())
            assertEquals("首条入队应触发本入口（判定入参：未展示过 + 非老用户）", listOf(false to false), seen)
        } finally {
            manager.dispose()
        }
    }

    fun test接线_headless下不消耗一次性名额() {
        val manager = manager()
        try {
            manager.entries.addEntry(entry())
            assertEquals(
                "headless 入队不得置位持久标志",
                false,
                PluginSettings.getInstance().state.firstCaptureSuccessTipShown,
            )
        } finally {
            manager.dispose()
        }
    }

    /** 新装首条捕获的基线入参；各用例只改自己要验的那一维。 */
    private fun shouldTip(
        alreadyShown: Boolean = false,
        guideShownThisTime: Boolean = false,
        userArmed: Boolean = false,
        bufferCount: Int = 1,
        unitTestMode: Boolean = false,
    ): Boolean = FirstCaptureSuccessTip.shouldTip(
        alreadyShown = alreadyShown,
        guideShownThisTime = guideShownThisTime,
        userArmed = userArmed,
        bufferCount = bufferCount,
        unitTestMode = unitTestMode,
    )

    /** 新装首条捕获基线的真实领取路径（unitTestMode=false = 非 headless 的生产路径）。 */
    private fun claim(): Boolean = FirstCaptureSuccessTip.claimAndMark(
        guideShownThisTime = false,
        userArmed = false,
        bufferCount = 1,
        unitTestMode = false,
    )
}
