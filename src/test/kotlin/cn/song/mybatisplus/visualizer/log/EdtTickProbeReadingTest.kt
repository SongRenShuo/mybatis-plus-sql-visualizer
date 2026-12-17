package cn.song.mybatisplus.visualizer.log

import com.intellij.execution.filters.Filter
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-PerfSweep35 券06：**EDT 轮询面**的耗时读数（第十二期报告 §4.5 / §4.6）。
 *
 * ## 为什么只做这一面
 *
 * 报告 §6.4 曾把"profiler / JFR 归因"列为未做项。复核后确认：
 * - 探针实验证明测试 JVM 是 **JDK 21**、`jdk.jfr` 可直接采（FlightRecorder MBean 在位）；
 * - 但**本仓已有转正的观测设施** [LogPerfProbe]（`measure` 分布 + `recordGauge` + `sampleStats`
 *   分位出口），比外接 JFR 更贴合既有形态、零外部依赖、测试可直接读；
 * - 且 HbmXml / CustomDaoHql 两条链已用毫秒级墙钟证明**没有归因价值**
 *   （+2ms / 5 次精确匹配，P3 都不需要修）。
 *
 * 唯一"占比归因能改变处置"的是**持续性 EDT 占用**：`scanAll` 与 `syncDiagnostics` 都是
 * EDT 上的 Swing Timer（2s / 500ms 起），只要有捕捉就一直在跑。这两处此前**没有任何整拍耗时读数**
 * （只有 `handleLine` 的逐行探针）。本次给两处加 `LogPerfProbe.measure` 打点，本用例读分布。
 *
 * ## 量法与边界
 *
 * 用 [FakeConsole] 桩驱动真实轮询入口 `scanAll()`，取**分布分位**而非单次墙钟
 * （单次受 JIT/GC 影响大，分位稳定）。**不设绝对阈值断言**——机器快慢不同会变 flaky；
 * 断言的是"探针确实采到样本"这一**接线正确性**，读数打印供报告引用。
 *
 * 边界（如实）：本用例不模拟真实 Run 控制台（无 `RunContentManager` 描述符），
 * 故 `hasMainConsole()` 走的是空描述符路径——量到的是**框架开销下界**，不是真机上限。
 * 真机上限需 runIde + 实跑应用，仍在 §6.4 的未做项里。
 */
class EdtTickProbeReadingTest : BasePlatformTestCase() {

    /** 复用既有 `ConsoleSettleFlushTest` 的桩形态（同包可见）。 */
    private fun newBridge(buffer: SqlLogEntryBuffer): SqlLogConsoleBridge =
        SqlLogConsoleBridge(buffer)

    override fun setUp() {
        super.setUp()
        LogPerfProbe.resetSamples()
    }

    /**
     * `scanAll` 整拍耗时分布：连跑 50 拍，取分位。
     *
     * 反向验证：摘掉 `SqlLogConsoleBridge.scanAll` 里的 `LogPerfProbe.measure` 包裹，
     * `sampleStats` 返回 null，本用例必红。
     */
    fun testScanner整拍探针有读数且分位可读() {
        val buffer = SqlLogEntryBuffer()
        val bridge = newBridge(buffer)

        val ticks = 50
        repeat(ticks) { bridge.scanAll() }

        val stats = LogPerfProbe.sampleStats("LogBridge.scanAll")
        assertNotNull(
            "scanAll 必须留下整拍探针样本——否则 EDT 轮询面无法归因（报告 §4.5）",
            stats,
        )
        println(
            "[edt-tick] scanAll ticks=$ticks count=${stats!!.count()} " +
                "mean=${"%.3f".format(stats.meanMs())}ms p50=${"%.3f".format(stats.p50Ms())}ms " +
                "p90=${"%.3f".format(stats.p90Ms())}ms max=${"%.3f".format(stats.maxMs())}ms",
        )
        assertTrue("应采到 $ticks 个样本", stats.count() >= ticks.toLong())
    }

    /**
     * `scanAll` 在**有已挂控制台**时的一拍成本——比空描述符更接近真实形态
     * （每拍要遍历 `attachedConsoles` 快照 + 逐解析器冲刷）。
     *
     * 桩形态照 `ConsoleSettleFlushTest.FakeConsole`：必须提供 `addMessageFilter`
     * （桥靠反射找这个方法挂 filter），否则 `attachedConsoles` 里不会有条目。
     */
    fun testScanner整拍成本_含已挂控制台() {
        val buffer = SqlLogEntryBuffer().apply { dedupeEnabled = false }
        val bridge = newBridge(buffer)
        val console = FakeConsole()
        bridge.attachFilter(console)
        val entry = bridge.attachedConsoles[console]
        assertNotNull("桩控制台必须被登记进 attachedConsoles（检查 FakeConsole.addMessageFilter）", entry)
        val filter = entry!!.first as Filter

        // 灌若干行，让每拍的 flushSettledEntries 有活干
        repeat(20) { i ->
            filter.applyFilter(
                "<2026-11-29 00:00:0$i> INFO 1 --- [nio-8086-exec-1] c.e.Demo : " +
                    "==>  Preparing: SELECT * FROM t_user WHERE id = ?",
                0,
            )
        }

        LogPerfProbe.resetSamples()
        val ticks = 30
        repeat(ticks) { bridge.scanAll() }

        val stats = LogPerfProbe.sampleStats("LogBridge.scanAll")
        assertNotNull("含已挂控制台的 scanAll 也必须留样本", stats)
        println(
            "[edt-tick] scanAll(含控制台) ticks=$ticks count=${stats!!.count()} " +
                "mean=${"%.3f".format(stats.meanMs())}ms p50=${"%.3f".format(stats.p50Ms())}ms " +
                "p90=${"%.3f".format(stats.p90Ms())}ms max=${"%.3f".format(stats.maxMs())}ms",
        )
    }

    /**
     * 桩控制台：照 `ConsoleSettleFlushTest.FakeConsole` 的反射面形态。
     * 必须提供 `addMessageFilter(Filter)`——桥通过反射找这个方法挂 filter。
     */
    private class FakeConsole {
        val attached = mutableListOf<Any>()

        fun addMessageFilter(filter: Filter) {
            attached += filter
        }

        @Suppress("unused")
        fun getEditor(): Any? = null
    }
}
