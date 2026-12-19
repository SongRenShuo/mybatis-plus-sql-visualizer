package cn.song.mybatisplus.visualizer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 慢查询检测器单元测试（O-1 Phase C）：基于阈值判定慢查询。
 *
 * 覆盖场景：阈值上（慢查询）、阈值下（正常）、耗时缺失、边界值。
 */
class SlowQueryDetectorTest {

    @Test
    fun `耗时超过阈值判定为慢查询`() {
        assertTrue(SlowQueryDetector.isSlow(1500L, 1000L))
    }

    @Test
    fun `耗时低于阈值判定为正常`() {
        assertFalse(SlowQueryDetector.isSlow(500L, 1000L))
    }

    @Test
    fun `耗时等于阈值判定为慢查询`() {
        assertTrue(SlowQueryDetector.isSlow(1000L, 1000L))
    }

    @Test
    fun `耗时缺失判定为正常`() {
        assertFalse(SlowQueryDetector.isSlow(null, 1000L))
    }

    @Test
    fun `计数统计正确`() {
        val counter = SlowQueryCounter(thresholdMs = 1000L)
        assertEquals(0, counter.slowCount)

        counter.report(1500L)  // 慢
        assertEquals(1, counter.slowCount)

        counter.report(500L)   // 正常
        assertEquals(1, counter.slowCount)

        counter.report(2000L)  // 慢
        assertEquals(2, counter.slowCount)
    }

    @Test
    fun `重置计数器归零`() {
        val counter = SlowQueryCounter(thresholdMs = 1000L)
        counter.report(1500L)
        counter.report(2000L)
        assertEquals(2, counter.slowCount)

        counter.reset()
        assertEquals(0, counter.slowCount)
    }

    @Test
    fun `阈值 0 时任何耗时都判定为慢查询`() {
        assertTrue(SlowQueryDetector.isSlow(1L, 0L))
    }

    // ---------- T-SlowQueryNetAttribution T2（BB-0009）：网络疑似分流计数 ----------

    /**
     * 反向验证锚点：把 `report(executionTimeMs, networkSuspect)` 改成忽略 networkSuspect
     * （一律 `slowCount++`）时，本用例与 [重置与阈值变更一并归零两档计数] 恰红
     * （面板接线锚点见 `SqlLogPanelSortAndSlowQueryTest.网络疑似慢查询_工具栏改显网络疑似文案与端点读数`）。
     */
    @Test
    fun `网络疑似不计入 slowCount 而计入 networkSuspectCount`() {
        val counter = SlowQueryCounter(thresholdMs = 1000L)

        counter.report(1500L, networkSuspect = true)
        assertEquals("网络疑似不得计入 SQL 慢查询计数", 0, counter.slowCount)
        assertEquals("网络疑似单独计一档", 1, counter.networkSuspectCount)

        counter.report(2000L, networkSuspect = false)
        assertEquals("普通慢查询照常计数", 1, counter.slowCount)
        assertEquals("两档互斥，互不影响", 1, counter.networkSuspectCount)
    }

    @Test
    fun `网络疑似_单参入口仍按非网络疑似计`() {
        val counter = SlowQueryCounter(thresholdMs = 1000L)
        counter.report(1500L) // 旧单参重载 = 非网络疑似
        assertEquals(1, counter.slowCount)
        assertEquals("旧入口不得产生网络疑似计数", 0, counter.networkSuspectCount)
    }

    @Test
    fun `未达阈值的网络疑似两档都不计`() {
        val counter = SlowQueryCounter(thresholdMs = 1000L)
        counter.report(500L, networkSuspect = true)
        assertEquals(0, counter.slowCount)
        assertEquals("未达慢查询阈值就谈不上「慢查询归因于网络」", 0, counter.networkSuspectCount)
    }

    @Test
    fun `重置与阈值变更一并归零两档计数`() {
        val counter = SlowQueryCounter(thresholdMs = 1000L)
        counter.report(1500L, networkSuspect = true)
        counter.report(2000L, networkSuspect = false)
        assertEquals(1, counter.slowCount)
        assertEquals(1, counter.networkSuspectCount)

        counter.reset()
        assertEquals(0, counter.slowCount)
        assertEquals(0, counter.networkSuspectCount)

        counter.report(1500L, networkSuspect = true)
        counter.thresholdMs = 500L // 阈值变化重置计数（避免新旧阈值混计）
        assertEquals(0, counter.slowCount)
        assertEquals(0, counter.networkSuspectCount)
    }
}
