package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.MpvsUiColors
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.SimpleTextAttributes
import java.awt.Color

/**
 * T-SlowQueryNetAttribution T2（BB-0009）：慢查询「网络链路疑似」徽章渲染面（平台 fixture，bundle 加载齐）。
 *
 * 覆盖计划 §3.4 T2 的展示判据：异常时产出 `[网络链路 210ms] ` / `[网络探测超时] `（橙色加粗、选中白）、
 * 徽章挂在 [SqlEntryPresentation.headerBadgeFragments] 的动态徽章段（**不进静态缓存**）、
 * 四道不误标门（无端点 / 开关关 / 未达阈值 / 读数正常）。
 *
 * 反向验证锚点：把 [formatNetworkSuspectFragment] 改成恒 null（或摘掉 headerBadgeFragments 的接线）时
 * [test端点读数异常且达阈值_出网络链路徽章] / [test探测失败_出超时徽章] 恰红。
 */
class NetworkSuspectBadgeTest : BasePlatformTestCase() {

    private val endpoint = "10.0.0.9:3306"

    private var savedThreshold: Long = 1000L

    override fun setUp() {
        super.setUp()
        savedThreshold = PluginSettings.getInstance().state.slowQueryThresholdMs
        PluginSettings.getInstance().state.slowQueryThresholdMs = 1000L
    }

    override fun tearDown() {
        try {
            PluginSettings.getInstance().state.slowQueryThresholdMs = savedThreshold
            NetworkLatencyAttribution.enabledOverrideForTest = null
            NetworkLatencyAttribution.minAbnormalMsOverrideForTest = null
        } finally {
            super.tearDown()
        }
    }

    private fun entry(
        executionTimeMs: Long? = 1500L,
        networkEndpoint: String? = endpoint,
        sourceFile: String? = null,
        sourceLine: Int = 0,
    ) = LogSqlEntry(
        "SELECT * FROM t_order WHERE id = ?", "SELECT * FROM t_order WHERE id = ?", emptyList(),
        System.currentTimeMillis(), null, null, SqlSource.UNKNOWN, executionTimeMs,
        sourceFile, sourceLine, emptyList(), emptyList(), null, null, 0L, null,
        null, null, null, null, null, null, CaptureProvenance.UNKNOWN, null,
        emptyList(), false, false, networkEndpoint, null, null,
    )

    private fun reading(
        latestRttMs: Long?,
        baselineRttMs: Long? = 5L,
        endpointKey: String = endpoint,
    ) = NetworkLatencyReading(
        endpointKey,
        latestRttMs,
        baselineRttMs,
        1_700_000_000_000L,
        false,
    )

    fun test端点读数异常且达阈值_出网络链路徽章() {
        val e = entry()
        val readings = mapOf(endpoint to reading(latestRttMs = 210L))
        val fragment = SqlLogPanelKt.formatNetworkSuspectFragment(e, false, readings)
        assertNotNull("端点 RTT 210ms ≥ 默认阈值 80ms 应判网络疑似并出徽章", fragment)
        val (text, attributes) = fragment!!
        assertEquals(
            "文案应走双语键 log.panel.networkLatencyBadge（带尾随空格作段间距）",
            MpSqlVisualizerBundle.message("log.panel.networkLatencyBadge", 210L) + " ",
            text,
        )
        assertTrue("徽章应带读数 210ms：$text", text.contains("210ms"))
        assertEquals("橙色加粗", SimpleTextAttributes.STYLE_BOLD, attributes.style)
        assertSame(MpvsUiColors.NETWORK_SUSPECT, attributes.fgColor)
    }

    fun test探测失败_出超时徽章() {
        val e = entry()
        val readings = mapOf(endpoint to reading(latestRttMs = null))
        val fragment = SqlLogPanelKt.formatNetworkSuspectFragment(e, false, readings)
        assertNotNull("最近一次探测失败/超时 → 异常（规则一）", fragment)
        val (text, _) = fragment!!
        assertEquals(
            "文案应走双语键 log.panel.networkProbeTimeoutBadge",
            MpSqlVisualizerBundle.message("log.panel.networkProbeTimeoutBadge") + " ",
            text,
        )
        assertFalse("超时徽章不得伪造 RTT 读数：$text", text.contains("ms"))
    }

    fun test选中态用白色() {
        val e = entry()
        val readings = mapOf(endpoint to reading(latestRttMs = 210L))
        val fragment = SqlLogPanelKt.formatNetworkSuspectFragment(e, true, readings)
        assertNotNull(fragment)
        assertEquals("选中态前景走列表 selectionForeground 白", Color(0xFFFFFF), fragment!!.second.fgColor)
        assertEquals("选中态仍加粗", SimpleTextAttributes.STYLE_BOLD, fragment.second.style)
    }

    fun test无端点不误判() {
        val e = entry(networkEndpoint = null)
        val readings = mapOf(endpoint to reading(latestRttMs = 210L))
        assertNull("控制台/历史读回条目无端点 → 不出徽章（行为与改前一致）", SqlLogPanelKt.formatNetworkSuspectFragment(e, false, readings))
        assertNull("空快照（未接线/无读数）同样不出徽章", SqlLogPanelKt.formatNetworkSuspectFragment(entry(), false, emptyMap()))
    }

    fun test开关关闭不出徽章() {
        val e = entry()
        val readings = mapOf(endpoint to reading(latestRttMs = 210L))
        NetworkLatencyAttribution.enabledOverrideForTest = { false }
        assertNull("Registry 总开关关闭 → 整条归因链停摆", SqlLogPanelKt.formatNetworkSuspectFragment(e, false, readings))
    }

    fun test未达阈值不出徽章() {
        val e = entry(executionTimeMs = 500L) // < 1000ms 阈值
        val readings = mapOf(endpoint to reading(latestRttMs = 210L))
        assertNull("耗时未达慢查询阈值 → 不是慢查询，谈不上网络归因", SqlLogPanelKt.formatNetworkSuspectFragment(e, false, readings))
        assertNull("无耗时同样不出徽章", SqlLogPanelKt.formatNetworkSuspectFragment(entry(executionTimeMs = null), false, readings))
    }

    fun test读数正常不出徽章() {
        val e = entry()
        NetworkLatencyAttribution.minAbnormalMsOverrideForTest = { 80L }
        val readings = mapOf(endpoint to reading(latestRttMs = 5L, baselineRttMs = 5L))
        assertNull("本地/正常链路读数（5ms，基线 5ms）不得误标网络", SqlLogPanelKt.formatNetworkSuspectFragment(e, false, readings))
    }

    /**
     * 徽章必须挂在**动态徽章段**（headerBadgeFragments 每次算），不进条目级静态缓存——
     * 读数每刷新拍变化，进缓存会吞掉归因更新。判据：同一 entry 的 headerStaticFragments
     * 在读数变化前后逐字不变，而 headerBadgeFragments 出/不出徽章随之翻转。
     */
    fun test徽章在动态段_静态段不随读数变化() {
        val e = entry()
        val abnormal = mapOf(endpoint to reading(latestRttMs = 210L))
        val normal = mapOf(endpoint to reading(latestRttMs = 5L, baselineRttMs = 5L))

        val staticBefore = SqlEntryPresentation.headerStaticFragments(e, true).map { it.text }
        val badgeAbnormal = SqlEntryPresentation.headerBadgeFragments(
            e, emptyMap(), emptyMap(), null, abnormal,
        )
        val badgeNormal = SqlEntryPresentation.headerBadgeFragments(
            e, emptyMap(), emptyMap(), null, normal,
        )
        val staticAfter = SqlEntryPresentation.headerStaticFragments(e, true).map { it.text }

        assertTrue(
            "异常读数下动态徽章段应含网络链路徽章：${badgeAbnormal.map { it.text }}",
            badgeAbnormal.any { it.text.contains("210ms") },
        )
        assertTrue(
            "读数正常时动态徽章段不得出网络徽章：${badgeNormal.map { it.text }}",
            badgeNormal.none { it.text.contains("ms") },
        )
        assertEquals("静态段不得随网络读数变化（徽章不进静态缓存）", staticBefore, staticAfter)
    }

    /** 徽章落在头部行（组合出口同样接线），且位置在来源段之前（对齐 2026.10.23 顺序）。 */
    fun test头部行含徽章且位于来源之前() {
        val e = entry(sourceFile = "src/main/java/OrderMapper.java", sourceLine = 41)
        val joined = SqlEntryPresentation.headerFragments(
            e,
            false,
            true,
            emptyMap(),
            emptyMap(),
            mapOf(endpoint to reading(latestRttMs = 210L)),
        ).joinToString("") { it.text }
        val badgeAt = joined.indexOf("210ms")
        val sourceAt = joined.indexOf("[OrderMapper.java:41]")
        assertTrue("头部行应含网络链路徽章：$joined", badgeAt >= 0)
        assertTrue("来源段应在徽章之后（徽章属元信息段）：$joined", sourceAt > badgeAt)
    }
}
