package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.log.agent.AgentEvent
import cn.song.mybatisplus.visualizer.log.agent.AgentEventAdapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-SlowQueryNetAttribution T1（BB-0009）：[NetworkLatencyAttribution] 纯逻辑验收。
 *
 * 覆盖计划 §3.4 T1 的四块判据：本地/远端判定、端点解析、三种异常规则（含边界）、
 * [NetworkLatencyAttribution.isNetworkSuspect] 的阈值/无端点/未异常不误判；
 * 末段补 [AgentEventAdapter] 的端点透传（`event.url` → `host:port`）。
 *
 * 反向验证锚点（计划 §3.4 T1「反向验证」）：
 *  - 把 `isAbnormal` 改成恒 false → [test异常判定_探测失败为异常] / [test异常判定_绝对阈值含边界] /
 *    [test异常判定_相对突增含边界] / [test归因_端点异常且达阈值判网络疑似] 恰红；
 *  - 把 `isNetworkSuspect` 改成恒 false → 同一批归因用例恰红（读数见交付报告）。
 */
class NetworkLatencyAttributionTest {

    @After
    fun restoreSeams() {
        NetworkLatencyAttribution.enabledOverrideForTest = null
        NetworkLatencyAttribution.minAbnormalMsOverrideForTest = null
    }

    // ------------------------------------------------------------------
    // 本地/远端判定
    // ------------------------------------------------------------------

    @Test
    fun test本地判定_loopback与localhost为本机() {
        assertTrue(NetworkLatencyAttribution.isLocalHost("localhost"))
        assertTrue(NetworkLatencyAttribution.isLocalHost("LOCALHOST"))
        assertTrue(NetworkLatencyAttribution.isLocalHost("localhost.localdomain"))
        assertTrue(NetworkLatencyAttribution.isLocalHost("127.0.0.1"))
        assertTrue(NetworkLatencyAttribution.isLocalHost("127.1.2.3"))
        assertTrue(NetworkLatencyAttribution.isLocalHost("::1"))
        assertTrue(NetworkLatencyAttribution.isLocalHost("[::1]"))
        assertTrue(NetworkLatencyAttribution.isLocalHost("0:0:0:0:0:0:0:1"))
    }

    @Test
    fun test本地判定_远端与畸形非本机() {
        assertFalse(NetworkLatencyAttribution.isLocalHost("10.0.0.1"))
        assertFalse(NetworkLatencyAttribution.isLocalHost("db.example.com"))
        assertFalse(NetworkLatencyAttribution.isLocalHost("localhost-x"))
        assertFalse(NetworkLatencyAttribution.isLocalHost("127.0.0.256")) // 越界八位组
        assertFalse(NetworkLatencyAttribution.isLocalHost("127.0.1")) // 段数不足
        assertFalse(NetworkLatencyAttribution.isLocalHost(""))
        assertFalse(NetworkLatencyAttribution.isLocalHost("   "))
    }

    // ------------------------------------------------------------------
    // 端点解析
    // ------------------------------------------------------------------

    @Test
    fun test端点键_主机端口规范化() {
        assertEquals("db.example:3306", NetworkLatencyAttribution.endpointKey("db.example", "3306"))
        assertEquals("localhost:3306", NetworkLatencyAttribution.endpointKey(" localhost ", " 3306 "))
        assertEquals("127.0.0.1:5432", NetworkLatencyAttribution.endpointKey("127.0.0.1", "5432"))
        // 端口规范化（前导 0 归一）
        assertEquals("h:3306", NetworkLatencyAttribution.endpointKey("h", "03306"))
        // IPv6 字面量按 URL 惯例加方括号
        assertEquals("[::1]:3306", NetworkLatencyAttribution.endpointKey("::1", "3306"))
        assertEquals("[::1]:3306", NetworkLatencyAttribution.endpointKey("[::1]", "3306"))
    }

    @Test
    fun test端点键_非法与空为null() {
        assertNull(NetworkLatencyAttribution.endpointKey(null, "3306"))
        assertNull(NetworkLatencyAttribution.endpointKey("", "3306"))
        assertNull(NetworkLatencyAttribution.endpointKey("   ", "3306"))
        // 端口缺失/非数字/越界一律 null（不猜默认端口——猜 3306 会把读数张冠李戴）
        assertNull(NetworkLatencyAttribution.endpointKey("localhost", null))
        assertNull(NetworkLatencyAttribution.endpointKey("localhost", ""))
        assertNull(NetworkLatencyAttribution.endpointKey("localhost", "abc"))
        assertNull(NetworkLatencyAttribution.endpointKey("localhost", "0"))
        assertNull(NetworkLatencyAttribution.endpointKey("localhost", "65536"))
        assertNull(NetworkLatencyAttribution.endpointKey("localhost", "1234567"))
    }

    @Test
    fun test端点拆解_与端点键互逆() {
        val ep = NetworkLatencyAttribution.endpointKey("db.example", "3306")!!
        assertEquals("db.example", NetworkLatencyAttribution.hostOfEndpoint(ep))
        assertEquals(3306, NetworkLatencyAttribution.portOfEndpoint(ep))
        val v6 = NetworkLatencyAttribution.endpointKey("::1", "3306")!!
        assertEquals("::1", NetworkLatencyAttribution.hostOfEndpoint(v6))
        assertEquals(3306, NetworkLatencyAttribution.portOfEndpoint(v6))
        assertTrue(NetworkLatencyAttribution.isLocalEndpoint(v6))
        assertFalse(NetworkLatencyAttribution.isLocalEndpoint(ep))
        // 畸形端点
        assertNull(NetworkLatencyAttribution.hostOfEndpoint("localhost"))
        assertNull(NetworkLatencyAttribution.portOfEndpoint("localhost"))
        assertNull(NetworkLatencyAttribution.hostOfEndpoint(""))
    }

    // ------------------------------------------------------------------
    // 异常判定（三种规则 + 边界）
    // ------------------------------------------------------------------

    @Test
    fun test异常判定_探测失败为异常() {
        // 规则 1：最新探测失败/超时（null）→ 异常，与基线无关
        assertTrue(NetworkLatencyAttribution.isAbnormal(null, 5L, 80L))
        assertTrue(NetworkLatencyAttribution.isAbnormal(null, null, 80L))
    }

    @Test
    fun test异常判定_绝对阈值含边界() {
        // 规则 2：latest >= minAbnormalMs（含边界 80 == 80）
        assertTrue(NetworkLatencyAttribution.isAbnormal(80L, 5L, 80L))
        assertTrue(NetworkLatencyAttribution.isAbnormal(300L, 5L, 80L))
        // 阈值下方且**不是**相对突增（基线同样 79ms，规则 3 的 3 倍门不成立）→ 不异常
        assertFalse(NetworkLatencyAttribution.isAbnormal(79L, 79L, 80L))
        // 无基线时只看绝对阈值
        assertFalse(NetworkLatencyAttribution.isAbnormal(79L, null, 80L))
        // 反例对照：79ms 配 5ms 基线确实算相对突增（规则 3 命中，非规则 2）
        assertTrue(NetworkLatencyAttribution.isAbnormal(79L, 5L, 80L))
    }

    @Test
    fun test异常判定_相对突增含边界() {
        // 规则 3：baseline 有效 且 latest >= baseline*3 且 latest >= 30ms
        assertTrue(NetworkLatencyAttribution.isAbnormal(40L, 10L, 80L))
        assertTrue(NetworkLatencyAttribution.isAbnormal(30L, 10L, 80L)) // 两个边界同时命中
        assertFalse(NetworkLatencyAttribution.isAbnormal(29L, 9L, 80L)) // 29 >= 27 但 < 30 地板
        assertFalse(NetworkLatencyAttribution.isAbnormal(29L, 10L, 80L)) // 未达 3 倍
        assertFalse(NetworkLatencyAttribution.isAbnormal(5L, 5L, 80L))
    }

    @Test
    fun test异常判定_无基线不触发相对突增() {
        assertFalse(NetworkLatencyAttribution.isAbnormal(40L, null, 80L))
        assertFalse(NetworkLatencyAttribution.isAbnormal(40L, 0L, 80L)) // 基线 0 视为无效
    }

    // ------------------------------------------------------------------
    // 归因（isNetworkSuspect）
    // ------------------------------------------------------------------

    private fun entry(
        endpoint: String? = "db.example:3306",
        executionTimeMs: Long? = 500L,
    ) = LogSqlEntry(
        rawSql = "SELECT * FROM t_user WHERE id = ?",
        restoredSql = "SELECT * FROM t_user WHERE id = 1",
        params = emptyList(),
        executionTimeMs = executionTimeMs,
        networkEndpoint = endpoint,
    )

    private fun reading(
        endpoint: String = "db.example:3306",
        latestRttMs: Long? = 210L,
        baselineRttMs: Long? = 5L,
        sampledAtMs: Long = 1_000L,
        isLocal: Boolean = false,
    ) = NetworkLatencyReading(endpoint, latestRttMs, baselineRttMs, sampledAtMs, isLocal)

    @Test
    fun test归因_端点异常且达阈值判网络疑似() {
        val readings = mapOf("db.example:3306" to reading())
        assertTrue(NetworkLatencyAttribution.isNetworkSuspect(entry(), thresholdMs = 200L, readings = readings))
    }

    @Test
    fun test归因_耗时未达阈值不判() {
        val readings = mapOf("db.example:3306" to reading())
        // 阈值边界：500 == 500 判，501 不判
        assertTrue(NetworkLatencyAttribution.isNetworkSuspect(entry(executionTimeMs = 500L), 500L, readings))
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(executionTimeMs = 500L), 501L, readings))
    }

    @Test
    fun test归因_无端点条目恒不判() {
        // 控制台桥通道 / 历史读回条目没有端点 —— 即使读数表里有异常端点也不误标
        val readings = mapOf("db.example:3306" to reading())
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(endpoint = null), 200L, readings))
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(endpoint = ""), 200L, readings))
    }

    @Test
    fun test归因_端点无读数或读数正常不判() {
        // 读数表里没有该端点（未探测 / 已过期）
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(), 200L, emptyMap()))
        // 读数正常（5ms，基线 5ms）
        val healthy = mapOf("db.example:3306" to reading(latestRttMs = 5L, baselineRttMs = 5L))
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(), 200L, healthy))
        // 端点不匹配（条目的端点键与读数键不同）
        val other = mapOf("other.example:3306" to reading())
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(), 200L, other))
    }

    @Test
    fun test归因_耗时未知不判() {
        val readings = mapOf("db.example:3306" to reading())
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(executionTimeMs = null), 200L, readings))
    }

    @Test
    fun test归因_探测失败也判网络疑似() {
        val readings = mapOf("db.example:3306" to reading(latestRttMs = null, baselineRttMs = 5L))
        assertTrue(NetworkLatencyAttribution.isNetworkSuspect(entry(), 200L, readings))
    }

    @Test
    fun test归因_总开关关恒不判() {
        NetworkLatencyAttribution.enabledOverrideForTest = { false }
        val readings = mapOf("db.example:3306" to reading())
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(), 200L, readings))
        // 总开关门与 isAbnormal 分开：isAbnormal 自身不读开关（纯函数口径）
        assertTrue(NetworkLatencyAttribution.isAbnormal(210L, 5L, 80L))
    }

    @Test
    fun test归因_阈值读Registry回退缝() {
        // 100ms 读数：默认阈值 80 → 异常；把阈值抬到 200 → 不异常
        val readings = mapOf("db.example:3306" to reading(latestRttMs = 100L, baselineRttMs = 100L))
        assertTrue(NetworkLatencyAttribution.isNetworkSuspect(entry(), 200L, readings))
        NetworkLatencyAttribution.minAbnormalMsOverrideForTest = { 200L }
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(entry(), 200L, readings))
    }

    @Test
    fun test默认阈值与键名钉定() {
        // 契约钉定（plugin.xml <registryKey> 同名，改名只改一处即静默失效）
        assertEquals("sqlvis.log.networkLatencyAttribution", NetworkLatencyAttribution.REGISTRY_ENABLED_KEY)
        assertEquals(
            "sqlvis.log.networkLatencyAttribution.minAbnormalMs",
            NetworkLatencyAttribution.REGISTRY_MIN_ABNORMAL_MS,
        )
        assertEquals(80L, NetworkLatencyAttribution.DEFAULT_MIN_ABNORMAL_MS)
        // 纯 JUnit 下 Registry 不可用 → 回落默认值（不得抛）
        assertEquals(80L, NetworkLatencyAttribution.minAbnormalMsProvider())
        assertTrue(NetworkLatencyAttribution.enabledProvider())
    }

    // ------------------------------------------------------------------
    // 端点透传：AgentEventAdapter（event.url → host:port）
    // ------------------------------------------------------------------

    private fun event(url: String?) = AgentEvent(
        sql = "SELECT 1",
        timestamp = 1_724_567_890_000L,
        durationNanos = 5_000_000L,
        updateCount = null,
        errorText = null,
        sourceFile = null,
        sourceLine = 0,
        methodKey = null,
        requestTag = null,
        params = emptyList(),
        threadName = "main",
        url = url,
    )

    @Test
    fun test端点透传_通用authority形态() {
        val e = AgentEventAdapter.toEntry(event("jdbc:mysql://db.example:3306/orders?user=u&password=p"))
        assertEquals("db.example:3306", e.networkEndpoint)
    }

    @Test
    fun test端点透传_本地端点与内联凭据剔除() {
        // 内联 user:password@ 在 targetOf 解析期剔除 → 端点只出 host:port
        val e = AgentEventAdapter.toEntry(event("jdbc:mysql://root:s3cret@localhost:3306/jpa_demo"))
        assertEquals("localhost:3306", e.networkEndpoint)
        assertTrue(NetworkLatencyAttribution.isLocalEndpoint(e.networkEndpoint!!))
    }

    @Test
    fun test端点透传_OracleThin形态() {
        val e = AgentEventAdapter.toEntry(event("jdbc:oracle:thin:scott/tiger@//ora.example:1521/ORCLPDB1"))
        assertEquals("ora.example:1521", e.networkEndpoint)
    }

    @Test
    fun test端点透传_端口缺失与嵌入形态为null() {
        // 端口缺失不猜默认端口 → null
        assertNull(AgentEventAdapter.toEntry(event("jdbc:mysql://localhost/orders")).networkEndpoint)
        // 嵌入形态（H2 mem / SQLite 文件）无端点
        assertNull(AgentEventAdapter.toEntry(event("jdbc:h2:mem:test;DB_CLOSE_DELAY=-1")).networkEndpoint)
        assertNull(AgentEventAdapter.toEntry(event("jdbc:sqlite:test.db")).networkEndpoint)
        // 旧版 agent 无 url
        assertNull(AgentEventAdapter.toEntry(event(null)).networkEndpoint)
        assertNull(AgentEventAdapter.toEntry(event("not-a-jdbc-url")).networkEndpoint)
    }

    @Test
    fun test端点透传_非agent通道条目默认无端点() {
        // 存量构造点零改动：不传 networkEndpoint 即 null
        val e = LogSqlEntry(rawSql = "SELECT 1", restoredSql = "SELECT 1", params = emptyList())
        assertNull(e.networkEndpoint)
    }
}
