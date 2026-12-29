package cn.song.mybatisplus.visualizer.log;

/**
 * 慢查询计数器（有状态，工具窗口级别共享）。
 *
 * <p>T-RA-04 判定：本类<b>不是</b>只写不读残留——slowCount 的唯一读取点在
 * {@code log/SqlLogPanel.updateSlowQueryLabel()}（工具栏「慢查询: N」标签，bundle 键
 * {@code log.toolbar.slowQueryCount}），产出点同文件 {@code refreshList} 路径（阈值同步 →
 * reset → 逐条 report → 更新标签）。审计脚本当时按「声明文件内无读」判定，
 * 跨文件读取未纳入，属误报；后续同类扫描须全仓（含测试）核读点再下结论。
 *
 * @param thresholdMs 慢查询阈值
 */
public class SlowQueryCounter {

    /** 慢查询阈值（可变，设置页修改后同步）。 */
    private long thresholdMs;

    /**
     * 当前慢查询计数（读点见类 KDoc：SqlLogPanel 工具栏标签；测试亦直接断言）。
     *
     * <p>T-SlowQueryNetAttribution T2（BB-0009）：只计<b>非网络疑似</b>的慢查询——耗时达阈值但端点
     * 网络基线读数异常（{@link NetworkLatencyAttribution#isNetworkSuspect}）的条目走
     * {@link #networkSuspectCount}，不进本计数（口径见计划 §3.1「归因」）。</p>
     */
    private int slowCount = 0;

    /**
     * T-SlowQueryNetAttribution T2（BB-0009）：网络疑似计数——耗时达阈值<b>但</b>该条目端点的
     * 网络基线读数异常（探测超时 / RTT ≥ 阈值 / 相对突增）的条数。
     *
     * <p>与 {@link #slowCount} 互斥（同一条不会两边都计）；工具栏文案「慢 N（网络疑似 M）」的 M 取本值，
     * 列表条目另出「网络链路」徽章。无端点条目（控制台/历史读回）永远进不了本计数。</p>
     */
    private int networkSuspectCount = 0;

    public SlowQueryCounter() {
        this(1000L);
    }

    public SlowQueryCounter(long thresholdMs) {
        this.thresholdMs = thresholdMs;
    }

    /** 当前慢查询计数。 */
    public int getSlowCount() {
        return slowCount;
    }

    /** T-SlowQueryNetAttribution T2：网络疑似计数（与 {@link #getSlowCount} 互斥）。 */
    public int getNetworkSuspectCount() {
        return networkSuspectCount;
    }

    /** 慢查询阈值（可变，设置页修改后同步）。 */
    public long getThresholdMs() {
        return thresholdMs;
    }

    public void setThresholdMs(long value) {
        this.thresholdMs = value;
        // 阈值变化时重置计数（避免新旧阈值混计）
        this.slowCount = 0;
        this.networkSuspectCount = 0;
    }

    /**
     * 报告一条查询的耗时（旧单参入口，存量调用零改动）：等价于
     * {@code report(executionTimeMs, false)}——<b>非</b>网络疑似。
     *
     * @param executionTimeMs 耗时毫秒
     */
    public void report(Long executionTimeMs) {
        report(executionTimeMs, false);
    }

    /**
     * 报告一条查询的耗时与网络归因结论：未达阈值两者都不计；达阈值时按 {@code networkSuspect}
     * 二选一计数（网络疑似 → {@link #networkSuspectCount}，否则 → {@link #slowCount}）。
     *
     * @param executionTimeMs 耗时毫秒
     * @param networkSuspect  该条目是否被判为网络疑似（判定口径唯一：
     *                        {@code NetworkLatencyAttribution.isNetworkSuspect}）
     */
    public void report(Long executionTimeMs, boolean networkSuspect) {
        if (!SlowQueryDetector.isSlow(executionTimeMs, thresholdMs)) {
            return;
        }
        if (networkSuspect) {
            networkSuspectCount++;
        } else {
            slowCount++;
        }
    }

    /** 重置计数器（两个计数一并归零）。 */
    public void reset() {
        slowCount = 0;
        networkSuspectCount = 0;
    }
}
