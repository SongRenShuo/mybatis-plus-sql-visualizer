package cn.song.mybatisplus.visualizer.log

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * T-SlowQueryNetAttribution T1（BB-0009）：[NetworkLatencyService] 行为面验收（计划 §3.4 T1）。
 *
 * 覆盖：样本环（每端点 8 条 / 基线取环内最小值）、失败记 null → 异常、TTL 15s 过期、
 * 过期重探、在飞不重复排队、回调**恰好派发一次**、总开关关不探测、端点缺失不探测、
 * 快照只含新鲜读数，以及**真实 TCP 路径**（本机回环端口，不依赖外部网络）。
 *
 * 环境说明（与 [cn.song.mybatisplus.visualizer.ui.highlight.XmlSymbolNameIndexCacheTest] 同口径）：
 *  - 服务是 project 级，light 测试项目在同一分片 JVM 内会复用同一个 ProjectImpl —— `setUp`/`tearDown`
 *    都调 [NetworkLatencyService.resetForTest] 清样本与测试缝，使用例彼此独立；
 *  - 探测走独立单线程守护 executor，用例一律用 `CountDownLatch` 等结果（不 sleep 轮询）；
 *    「不应发生」的断言用有界 `await(300ms)` 判假，不靠墙钟间隔比值（LESSONS L18）。
 *
 * JUnit3 形态（[BasePlatformTestCase] 按方法名 `test*` 收集用例，注解一律无效——见
 * [cn.song.mybatisplus.visualizer.convention.Junit3SemanticsGuardTest]）：本类不写 `@Test`/`@After`。
 *
 * 反向验证锚点（计划 §3.4 T1）：把 `isAbnormal` 改成恒 false → [test探测失败_读数异常] 恰红；
 * 把 `isNetworkSuspect` 改成恒 false → [test归因端到端_异常端点判网络疑似] 恰红。
 */
class NetworkLatencyServiceTest : BasePlatformTestCase() {

    private lateinit var service: NetworkLatencyService

    /** 固定时钟（TTL 断言不依赖真实时间流逝）。 */
    private var now = 1_700_000_000_000L

    private val openSockets = mutableListOf<ServerSocket>()

    override fun setUp() {
        super.setUp()
        service = NetworkLatencyService.getInstance(project)
        service.resetForTest()
        service.clockForTest = { now }
        // 回调派发改同步（生产走 EDT invokeLater；测试要能同步断言次数，不靠等待）
        service.callbackDispatchForTest = { it() }
    }

    override fun tearDown() {
        runCatching { service.resetForTest() }
        openSockets.forEach { runCatching { it.close() } }
        openSockets.clear()
        NetworkLatencyAttribution.enabledOverrideForTest = null
        NetworkLatencyAttribution.minAbnormalMsOverrideForTest = null
        super.tearDown()
    }

    private val ep = "db.example:3306"

    // ------------------------------------------------------------------
    // 项目级服务注册
    // ------------------------------------------------------------------

    fun test服务为项目级单例() {
        assertSame(service, NetworkLatencyService.getInstance(project))
        assertSame(service, project.getService(NetworkLatencyService::class.java))
    }

    // ------------------------------------------------------------------
    // 样本环与基线
    // ------------------------------------------------------------------

    fun test样本环_最新读数与基线取最小值() {
        service.recordSampleForTest(ep, 10L, now - 3_000)
        service.recordSampleForTest(ep, 6L, now - 2_000)
        service.recordSampleForTest(ep, 8L, now - 1_000)
        val r = service.readingFor(ep)!!
        assertEquals(ep, r.endpoint)
        assertEquals(8L, r.latestRttMs)
        assertEquals(6L, r.baselineRttMs)
        assertEquals(now - 1_000, r.sampledAtMs)
        assertFalse(r.isLocal)
    }

    fun test样本环_超过8条只保留最近8条() {
        // 1..10 顺序写入：环内应只剩 3..10（最小值 3，不是 1）——证明裁剪生效
        for (i in 1..10) {
            service.recordSampleForTest(ep, i.toLong(), now - (10 - i) * 100L)
        }
        val r = service.readingFor(ep)!!
        assertEquals(10L, r.latestRttMs)
        assertEquals(3L, r.baselineRttMs)
    }

    fun test探测失败_读数异常() {
        service.recordSampleForTest(ep, null, now)
        val r = service.readingFor(ep)!!
        assertNull(r.latestRttMs)
        assertNull(r.baselineRttMs)
        // 探测失败即异常（归因链上「网络探测超时」档）
        assertTrue(NetworkLatencyAttribution.isAbnormal(r.latestRttMs, r.baselineRttMs, 80L))
    }

    fun test本地端点标记isLocal() {
        service.recordSampleForTest("localhost:3306", 1L, now)
        service.recordSampleForTest("[::1]:3306", 1L, now)
        service.recordSampleForTest("db.example:3306", 40L, now)
        assertTrue(service.readingFor("localhost:3306")!!.isLocal)
        assertTrue(service.readingFor("[::1]:3306")!!.isLocal)
        assertFalse(service.readingFor("db.example:3306")!!.isLocal)
    }

    // ------------------------------------------------------------------
    // TTL 与快照
    // ------------------------------------------------------------------

    fun test读数过期_TTL15s() {
        service.recordSampleForTest(ep, 5L, now - 14_000)
        assertNotNull(service.readingFor(ep)) // 14s < 15s 仍有效
        service.resetForTest()
        service.clockForTest = { now }
        service.callbackDispatchForTest = { it() }
        service.recordSampleForTest(ep, 5L, now - 16_000)
        assertNull(service.readingFor(ep)) // 16s > 15s 视作无读数
        assertNull(service.readingFor(null))
        assertNull(service.readingFor(""))
        assertNull(service.readingFor("never-probed:3306"))
    }

    fun test快照_只含新鲜读数() {
        service.recordSampleForTest("fresh:3306", 7L, now - 1_000)
        service.recordSampleForTest("stale:3306", 7L, now - 20_000)
        val snap = service.snapshot()
        assertEquals(setOf("fresh:3306"), snap.keys)
        assertEquals(7L, snap["fresh:3306"]!!.latestRttMs)
    }

    // ------------------------------------------------------------------
    // 探测：注入缝 / 回调 / 在飞 / 开关
    // ------------------------------------------------------------------

    fun test请求探测_走测试缝记录样本并回调一次() {
        val probes = AtomicInteger()
        service.probeForTest = { _, _ -> probes.incrementAndGet(); 12L }
        val callbacks = AtomicInteger()
        val done = CountDownLatch(1)
        service.requestProbe(ep) { callbacks.incrementAndGet(); done.countDown() }
        assertTrue("探测回调未在 5s 内到达", done.await(5, TimeUnit.SECONDS))
        assertEquals(1, probes.get())
        assertEquals(1, callbacks.get())
        val r = service.readingFor(ep)!!
        assertEquals(12L, r.latestRttMs)
        assertEquals(12L, r.baselineRttMs)
        assertEquals(now, r.sampledAtMs)
    }

    fun test请求探测_新鲜读数不重探且回调不重复() {
        val probes = AtomicInteger()
        val callbacks = AtomicInteger()
        service.probeForTest = { _, _ -> probes.incrementAndGet(); 12L }
        val done = CountDownLatch(1)
        service.requestProbe(ep) { callbacks.incrementAndGet(); done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        // TTL 内再请求两次：读数是新鲜的 → 直接跳过（不排队、不回调）
        val unexpected = CountDownLatch(1)
        service.requestProbe(ep) { callbacks.incrementAndGet(); unexpected.countDown() }
        service.requestProbe(ep) { callbacks.incrementAndGet(); unexpected.countDown() }
        assertFalse("新鲜读数仍在 TTL 内，不应再次探测", unexpected.await(300, TimeUnit.MILLISECONDS))
        assertEquals(1, probes.get())
        assertEquals(1, callbacks.get())
    }

    fun test过期重探_重新记录样本() {
        // 过期样本（> TTL）→ requestProbe 应当重探
        service.recordSampleForTest(ep, 300L, now - 20_000)
        assertNull(service.readingFor(ep))
        val probes = AtomicInteger()
        service.probeForTest = { _, _ -> probes.incrementAndGet(); 7L }
        val done = CountDownLatch(1)
        service.requestProbe(ep) { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(1, probes.get())
        val r = service.readingFor(ep)!!
        assertEquals(7L, r.latestRttMs)
        assertEquals(now, r.sampledAtMs)
        // 基线只取新鲜环内成功样本（旧样本已被新样本挤掉后的口径由环裁剪保证）
        assertEquals(7L, r.baselineRttMs)
    }

    fun test在飞端点不重复排队() {
        val probes = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        service.probeForTest = { _, _ ->
            probes.incrementAndGet()
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            9L
        }
        val done = CountDownLatch(1)
        service.requestProbe(ep) { done.countDown() }
        assertTrue("探测未启动", started.await(5, TimeUnit.SECONDS))
        // 在飞期间再请求两次 → 被 inFlight 挡住
        service.requestProbe(ep)
        service.requestProbe(ep)
        release.countDown()
        assertTrue("探测未完成", done.await(5, TimeUnit.SECONDS))
        assertEquals(1, probes.get())
        assertEquals(9L, service.readingFor(ep)!!.latestRttMs)
    }

    fun test总开关关_不探测() {
        NetworkLatencyAttribution.enabledOverrideForTest = { false }
        val probes = AtomicInteger()
        service.probeForTest = { _, _ -> probes.incrementAndGet(); 12L }
        val unexpected = CountDownLatch(1)
        service.requestProbe(ep) { unexpected.countDown() }
        assertFalse("开关关时不应有回调", unexpected.await(300, TimeUnit.MILLISECONDS))
        assertEquals(0, probes.get())
        assertNull(service.readingFor(ep))
    }

    fun test端点缺失_不探测() {
        val probes = AtomicInteger()
        service.probeForTest = { _, _ -> probes.incrementAndGet(); 12L }
        val unexpected = CountDownLatch(1)
        service.requestProbe(null) { unexpected.countDown() }
        service.requestProbe("") { unexpected.countDown() }
        service.requestProbe("   ") { unexpected.countDown() }
        assertFalse("端点缺失时不应有回调", unexpected.await(300, TimeUnit.MILLISECONDS))
        assertEquals(0, probes.get())
        assertEquals(0, service.snapshot().size)
    }

    fun test无回调也可探测() {
        service.probeForTest = { _, _ -> 15L }
        service.requestProbe(ep)
        // 没有回调通道时靠有界轮询快照判定完成（不 sleep）
        val deadline = System.currentTimeMillis() + 5_000
        while (service.readingFor(ep) == null && System.currentTimeMillis() < deadline) {
            Thread.yield()
        }
        assertEquals(15L, service.readingFor(ep)!!.latestRttMs)
    }

    // ------------------------------------------------------------------
    // 真实 TCP 路径（本机回环，不依赖外部网络）
    // ------------------------------------------------------------------

    fun test真实探测_回环监听端口给出读数() {
        // 监听中的 ServerSocket：不 accept 也完成 TCP 握手（进 backlog），测的是真实 connect 路径
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        openSockets.add(server)
        val target = "127.0.0.1:${server.localPort}"
        val done = CountDownLatch(1)
        service.requestProbe(target) { done.countDown() }
        assertTrue("真实探测未在 5s 内完成", done.await(5, TimeUnit.SECONDS))
        val r = service.readingFor(target)!!
        assertNotNull("回环端口应给出成功读数", r.latestRttMs)
        assertTrue("回环 RTT 应远小于异常阈值（实测 ${r.latestRttMs}ms）", r.latestRttMs!! < 80L)
        assertTrue(r.isLocal)
        assertFalse(NetworkLatencyAttribution.isAbnormal(r.latestRttMs, r.baselineRttMs, 80L))
    }

    fun test真实探测_关闭端口记失败读数() {
        // 先占一个端口再关掉 → 该端口确定无监听（连接被拒，不依赖外部网络）
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        server.close()
        val target = "127.0.0.1:$port"
        val done = CountDownLatch(1)
        service.requestProbe(target) { done.countDown() }
        assertTrue("真实探测未在 5s 内完成", done.await(5, TimeUnit.SECONDS))
        val r = service.readingFor(target)!!
        assertNull("无监听端口应记失败（null）", r.latestRttMs)
        assertTrue(NetworkLatencyAttribution.isAbnormal(r.latestRttMs, r.baselineRttMs, 80L))
    }

    // ------------------------------------------------------------------
    // 归因端到端：条目 + 读数 → isNetworkSuspect
    // ------------------------------------------------------------------

    fun test归因端到端_异常端点判网络疑似() {
        service.recordSampleForTest(ep, 210L, now)
        val readings = service.snapshot()
        val slowEntry = LogSqlEntry(
            "SELECT * FROM t_user WHERE id = ?", "SELECT * FROM t_user WHERE id = 1", emptyList(),
            System.currentTimeMillis(), null, null, SqlSource.UNKNOWN, 900L,
            null, 0, emptyList(), emptyList(), null, null, 0L, null,
            null, null, null, null, null, null, CaptureProvenance.UNKNOWN, null,
            emptyList(), false, false, ep, null, null,
        )
        assertTrue(NetworkLatencyAttribution.isNetworkSuspect(slowEntry, 200L, readings))
        // 同一条 SQL 换个正常端点 → 不误标
        service.recordSampleForTest("fast.example:3306", 4L, now)
        val fastEntry = LogSqlEntry(
            slowEntry.rawSql, slowEntry.restoredSql, slowEntry.params, slowEntry.timestamp,
            slowEntry.logTimestamp, slowEntry.summary, slowEntry.source, slowEntry.executionTimeMs,
            slowEntry.sourceFile, slowEntry.sourceLine, slowEntry.sourceCandidates,
            slowEntry.candidateClasses, slowEntry.stackDigest, slowEntry.threadName,
            slowEntry.sequenceNumber, slowEntry.mapperStatement, slowEntry.errorText,
            slowEntry.requestTag, slowEntry.updateCount, slowEntry.databaseName,
            slowEntry.dialectName, slowEntry.actualSql, slowEntry.captureProvenance,
            slowEntry.durationKind, slowEntry.candidateMethods, slowEntry.sourceFrameFallback,
            slowEntry.sourceFrameJarOnly, "fast.example:3306", slowEntry.launchModuleName,
            slowEntry.launchMainClass,
        )
        assertFalse(NetworkLatencyAttribution.isNetworkSuspect(fastEntry, 200L, service.snapshot()))
    }
}
