package cn.song.mybatisplus.visualizer.log;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * 慢查询检测器单元测试（O-1 Phase C）：基于阈值判定慢查询。
 *
 * 覆盖场景：阈值上（慢查询）、阈值下（正常）、耗时缺失、边界值。
 */
public class SlowQueryDetectorTest {

    @Test
    public void 耗时超过阈值判定为慢查询() throws Exception {
        assertTrue(SlowQueryDetector.isSlow(1500L, 1000L));
    }

    @Test
    public void 耗时低于阈值判定为正常() throws Exception {
        assertFalse(SlowQueryDetector.isSlow(500L, 1000L));
    }

    @Test
    public void 耗时等于阈值判定为慢查询() throws Exception {
        assertTrue(SlowQueryDetector.isSlow(1000L, 1000L));
    }

    @Test
    public void 耗时缺失判定为正常() throws Exception {
        assertFalse(SlowQueryDetector.isSlow(null, 1000L));
    }

    @Test
    public void 计数统计正确() throws Exception {
        SlowQueryCounter counter = new SlowQueryCounter(1000L);
        assertEquals(0, counter.getSlowCount());

        counter.report(1500L);  // 慢
        assertEquals(1, counter.getSlowCount());

        counter.report(500L);   // 正常
        assertEquals(1, counter.getSlowCount());

        counter.report(2000L);  // 慢
        assertEquals(2, counter.getSlowCount());
    }

    @Test
    public void 重置计数器归零() throws Exception {
        SlowQueryCounter counter = new SlowQueryCounter(1000L);
        counter.report(1500L);
        counter.report(2000L);
        assertEquals(2, counter.getSlowCount());

        counter.reset();
        assertEquals(0, counter.getSlowCount());
    }

    @Test
    public void 阈值0时任何耗时都判定为慢查询() throws Exception {
        assertTrue(SlowQueryDetector.isSlow(1L, 0L));
    }

    // ---------- T-SlowQueryNetAttribution T2（BB-0009）：网络疑似分流计数 ----------

    /**
     * 反向验证锚点：把 {@code report(executionTimeMs, networkSuspect)} 改成忽略 networkSuspect
     * （一律 {@code slowCount++}）时，本用例与「重置与阈值变更一并归零两档计数」恰红
     * （面板接线锚点见 SqlLogPanelSortAndSlowQueryTest.网络疑似慢查询_工具栏改显网络疑似文案与端点读数）。
     */
    @Test
    public void 网络疑似不计入slowCount而计入networkSuspectCount() throws Exception {
        SlowQueryCounter counter = new SlowQueryCounter(1000L);

        counter.report(1500L, true);
        assertEquals("网络疑似不得计入 SQL 慢查询计数", 0, counter.getSlowCount());
        assertEquals("网络疑似单独计一档", 1, counter.getNetworkSuspectCount());

        counter.report(2000L, false);
        assertEquals("普通慢查询照常计数", 1, counter.getSlowCount());
        assertEquals("两档互斥，互不影响", 1, counter.getNetworkSuspectCount());
    }

    @Test
    public void 网络疑似_单参入口仍按非网络疑似计() throws Exception {
        SlowQueryCounter counter = new SlowQueryCounter(1000L);
        counter.report(1500L); // 旧单参重载 = 非网络疑似
        assertEquals(1, counter.getSlowCount());
        assertEquals("旧入口不得产生网络疑似计数", 0, counter.getNetworkSuspectCount());
    }

    @Test
    public void 未达阈值的网络疑似两档都不计() throws Exception {
        SlowQueryCounter counter = new SlowQueryCounter(1000L);
        counter.report(500L, true);
        assertEquals(0, counter.getSlowCount());
        assertEquals("未达慢查询阈值就谈不上「慢查询归因于网络」", 0, counter.getNetworkSuspectCount());
    }

    @Test
    public void 重置与阈值变更一并归零两档计数() throws Exception {
        SlowQueryCounter counter = new SlowQueryCounter(1000L);
        counter.report(1500L, true);
        counter.report(2000L, false);
        assertEquals(1, counter.getSlowCount());
        assertEquals(1, counter.getNetworkSuspectCount());

        counter.reset();
        assertEquals(0, counter.getSlowCount());
        assertEquals(0, counter.getNetworkSuspectCount());

        counter.report(1500L, true);
        counter.setThresholdMs(500L); // 阈值变化重置计数（避免新旧阈值混计）
        assertEquals(0, counter.getSlowCount());
        assertEquals(0, counter.getNetworkSuspectCount());
    }
}
