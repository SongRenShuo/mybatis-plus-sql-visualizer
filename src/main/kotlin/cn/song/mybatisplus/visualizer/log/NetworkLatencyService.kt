package cn.song.mybatisplus.visualizer.log

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import cn.song.mybatisplus.visualizer.util.FatalErrors
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * T-SlowQueryNetAttribution T1（Bug 悬赏 BB-0009）：**网络基线探测服务（project 级）**。
 *
 * 职责：对 [LogSqlEntry.networkEndpoint] 这类 `host:port` 端点做**无凭据 TCP 连接 RTT** 采样，
 * 维护每端点的样本环并产出 [NetworkLatencyReading] 供 [NetworkLatencyAttribution.isNetworkSuspect]
 * 归因（T2 面板消费）。
 *
 * ## 红线（与计划 §四 一致）
 *
 *  - **不执行任何基准 SQL、不新建数据库连接、不读数据库凭据**——只做一次 `Socket.connect` 往返
 *    （连上即关，不发任何字节）。反馈里「线上探测基准 SQL 时延」以 TCP 往返作为网络侧近似。
 *  - **不阻塞 EDT**：探测在独立单线程守护 executor 上跑，[requestProbe] 立即返回；结果回调经
 *    `invokeLater` 派发回 EDT。
 *  - **不干扰宿主**：每个端点每 [READING_TTL_MS] 至多探测一次（新鲜读数直接跳过），
 *    在飞端点不重复排队（[inFlight]）。
 *
 * ## 口径
 *
 *  - 一次探测 = 最多 [SAMPLES_PER_PROBE] 次 `Socket.connect`（超时 [CONNECT_TIMEOUT_MS]）**取最小**；
 *    任一次失败即停止采样——已采到的成功样本照用，一次都没成功记 null（= 探测失败/超时）。
 *  - 样本环每端点最多 [SAMPLE_RING_SIZE] 条（每探测一条）；`baselineRttMs` = 环内成功样本的最小值。
 *  - 读数过期：最新样本距今超过 [READING_TTL_MS] 视作无读数（[readingFor] 返回 null）——宁可
 *    不标，也不拿十分钟前的读数给此刻的慢查询贴标签。
 *  - 已知边界：DNS 解析不受 `connect` 超时约束（主机名首次解析可能超出 [CONNECT_TIMEOUT_MS]，
 *    之后走系统缓存）；`InetSocketAddress` 构造在计时窗之外，故 RTT 只含 TCP 握手不含解析。
 */
@Service(Service.Level.PROJECT)
class NetworkLatencyService(private val project: Project) : Disposable {

    /** 一条采样：RTT（null = 失败/超时）与采样时刻。 */
    private data class Sample(val rttMs: Long?, val atMs: Long)

    /** 端点 → 样本环（不可变列表，`compute` 原子替换——探测线程写、EDT 读，无锁）。 */
    private val rings = ConcurrentHashMap<String, List<Sample>>()

    /** 在飞端点（同一端点不重复排队）。 */
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /** 单线程守护 executor：探测是网络 IO，不能占公共池，也不能随项目关闭而残留。 */
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, PROBE_THREAD_NAME).apply { isDaemon = true }
    }

    /**
     * 测试缝：探针注入（`endpoint, timeoutMs` → RTT ms；null = 失败/超时）。null = 走真实 TCP。
     * 生产与测试共用同一条记录/派发路径（只有「怎么量」被替换）。
     */
    internal var probeForTest: ((String, Int) -> Long?)? = null

    /** 测试缝：时钟注入（默认 `System.currentTimeMillis`）。 */
    internal var clockForTest: (() -> Long)? = null

    /** 测试缝：回调派发注入（默认 EDT `invokeLater`；测试里可换成同步派发，断言不靠等待）。 */
    internal var callbackDispatchForTest: ((() -> Unit) -> Unit)? = null

    /** 端点当前读数（null = 无读数 / 已过期 / 端点非法）。 */
    fun readingFor(endpoint: String?): NetworkLatencyReading? {
        val ep = endpoint?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val ring = rings[ep] ?: return null
        val last = ring.lastOrNull() ?: return null
        if (now() - last.atMs > READING_TTL_MS) return null
        return NetworkLatencyReading(
            endpoint = ep,
            latestRttMs = last.rttMs,
            baselineRttMs = ring.mapNotNull { it.rttMs }.minOrNull(),
            sampledAtMs = last.atMs,
            isLocal = NetworkLatencyAttribution.isLocalEndpoint(ep),
        )
    }

    /** 全端点读数快照（只含新鲜读数；T2 面板一次性取走喂渲染器）。 */
    fun snapshot(): Map<String, NetworkLatencyReading> {
        val out = LinkedHashMap<String, NetworkLatencyReading>()
        for (ep in rings.keys) {
            readingFor(ep)?.let { out[ep] = it }
        }
        return out
    }

    /**
     * 请求一次探测（**非阻塞**）：端点缺失 / 总开关关 / 已有新鲜读数（TTL 内）/ 已在飞 → 直接跳过。
     * 探测完成后（若给了 [onUpdated]）经 EDT `invokeLater` 回调**恰好一次**。
     */
    fun requestProbe(endpoint: String?, onUpdated: (() -> Unit)? = null) {
        val ep = endpoint?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (!NetworkLatencyAttribution.enabledProvider()) return
        if (readingFor(ep) != null) return // TTL 内有新鲜读数——不重探
        if (!inFlight.add(ep)) return // 在飞——不重复排队
        if (executor.isShutdown) {
            inFlight.remove(ep)
            return
        }
        try {
            executor.execute { runProbe(ep, onUpdated) }
        } catch (t: Throwable) {
            if (FatalErrors.isFatal(t)) throw t
            // 已 dispose / 队列被拒：回收在飞标记，不抛给调用方（面板刷新路径不允许炸）
            inFlight.remove(ep)
            LOG.debug("network latency probe rejected: endpoint=$ep", t)
        }
    }

    /** 测试缝：直接记一条样本（绕过网络），用于断言样本环/基线/过期语义。 */
    internal fun recordSampleForTest(endpoint: String, rttMs: Long?, nowMs: Long) {
        recordSample(endpoint, rttMs, nowMs)
    }

    /** 测试缝：清空全部样本与在飞标记（用例间隔离；project 级服务在同片 JVM 内会复用）。 */
    internal fun resetForTest() {
        rings.clear()
        inFlight.clear()
        probeForTest = null
        clockForTest = null
        callbackDispatchForTest = null
    }

    override fun dispose() {
        // T-PerfSweep37 券03：与 resetForTest 同口径清 rings——服务是 PROJECT 级、对象随项目回收
        // 故不是泄漏，但 dispose 只清 inFlight 不清 rings 属口径不一致（同项目内复用前读数会残留）。
        rings.clear()
        inFlight.clear()
        runCatching { executor.shutdownNow() }
    }

    // ---------- 内部 ----------

    private fun runProbe(endpoint: String, onUpdated: (() -> Unit)?) {
        try {
            val rtt = try {
                (probeForTest ?: ::probeTcp).invoke(endpoint, CONNECT_TIMEOUT_MS)
            } catch (t: Throwable) {
                if (FatalErrors.isFatal(t)) throw t
                LOG.debug("network latency probe failed: endpoint=$endpoint", t)
                null
            }
            recordSample(endpoint, rtt, now())
            if (onUpdated != null) dispatch(onUpdated)
        } finally {
            inFlight.remove(endpoint)
        }
    }

    /** 写样本环（每端点保留最近 [SAMPLE_RING_SIZE] 条；`compute` 原子替换）。 */
    private fun recordSample(endpoint: String, rttMs: Long?, nowMs: Long) {
        val ep = endpoint.trim()
        if (ep.isEmpty()) return
        rings.compute(ep) { _, old ->
            val next = (old ?: emptyList()) + Sample(rttMs, nowMs)
            if (next.size <= SAMPLE_RING_SIZE) next else next.takeLast(SAMPLE_RING_SIZE)
        }
    }

    /** 回调派发：生产走 EDT `invokeLater`（面板刷新只能在 EDT）；无 application/测试注入则就地跑。 */
    private fun dispatch(block: () -> Unit) {
        callbackDispatchForTest?.let { it(block); return }
        val app = runCatching { ApplicationManager.getApplication() }.getOrNull()
        if (app == null || app.isDisposed) {
            block()
            return
        }
        app.invokeLater { if (!project.isDisposed) block() }
    }

    private fun now(): Long = clockForTest?.invoke() ?: System.currentTimeMillis()

    /**
     * 真实探测：最多 [SAMPLES_PER_PROBE] 次 TCP 连接**取最小**；任一次失败即止
     * （已有成功样本则照用，否则 null）。连接成功即关闭，不发任何字节、不读凭据。
     */
    private fun probeTcp(endpoint: String, timeoutMs: Int): Long? {
        val host = NetworkLatencyAttribution.hostOfEndpoint(endpoint) ?: return null
        val port = NetworkLatencyAttribution.portOfEndpoint(endpoint) ?: return null
        var best: Long? = null
        var remaining = SAMPLES_PER_PROBE
        while (remaining-- > 0) {
            val rtt = connectOnce(host, port, timeoutMs) ?: return best
            val current = best
            if (current == null || rtt < current) best = rtt
        }
        return best
    }

    /** 单次 TCP 握手耗时（ms）；地址解析在计时窗之外，超时/拒绝/不可达一律 null。 */
    private fun connectOnce(host: String, port: Int, timeoutMs: Int): Long? {
        return try {
            val address = InetSocketAddress(host, port)
            val startNanos = System.nanoTime()
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(address, timeoutMs)
            }
            (System.nanoTime() - startNanos) / 1_000_000L
        } catch (t: Throwable) {
            if (FatalErrors.isFatal(t)) throw t
            null
        }
    }

    companion object {
        private val LOG = Logger.getInstance(NetworkLatencyService::class.java)

        /** 探测线程名（现场排查时 idea.log / 线程转储可辨）。 */
        internal const val PROBE_THREAD_NAME = "sqlvis-net-latency-probe"

        /** 样本环长度（每端点最近 N 次探测）。 */
        internal const val SAMPLE_RING_SIZE = 8

        /** 读数有效期（ms）：超期视作无读数，也是重探门槛。 */
        internal const val READING_TTL_MS = 15_000L

        /** TCP 连接超时（ms）：一次探测最多 [SAMPLES_PER_PROBE] 次，最坏 ~900ms。 */
        internal const val CONNECT_TIMEOUT_MS = 300

        /** 一次探测的握手次数（取最小，抑制单次抖动）。 */
        internal const val SAMPLES_PER_PROBE = 3

        fun getInstance(project: Project): NetworkLatencyService =
            project.getService(NetworkLatencyService::class.java)
    }
}
