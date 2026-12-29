// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/NetworkLatencyService.kt 移植
package cn.song.mybatisplus.visualizer.log;

import cn.song.mybatisplus.visualizer.util.FatalErrors;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * T-SlowQueryNetAttribution T1（Bug 悬赏 BB-0009）：<b>网络基线探测服务（project 级）</b>。
 *
 * <p>职责：对 {@link LogSqlEntry#networkEndpoint()} 这类 {@code host:port} 端点做<b>无凭据 TCP 连接 RTT</b> 采样，
 * 维护每端点的样本环并产出 {@link NetworkLatencyReading} 供 {@link NetworkLatencyAttribution#isNetworkSuspect}
 * 归因（T2 面板消费）。
 *
 * <h2>红线（与计划 §四 一致）</h2>
 *
 * <ul>
 *   <li><b>不执行任何基准 SQL、不新建数据库连接、不读数据库凭据</b>——只做一次 {@code Socket.connect} 往返
 *       （连上即关，不发任何字节）。反馈里「线上探测基准 SQL 时延」以 TCP 往返作为网络侧近似。</li>
 *   <li><b>不阻塞 EDT</b>：探测在独立单线程守护 executor 上跑，{@link #requestProbe} 立即返回；结果回调经
 *       {@code invokeLater} 派发回 EDT。</li>
 *   <li><b>不干扰宿主</b>：每个端点每 {@link #READING_TTL_MS} 至多探测一次（新鲜读数直接跳过），
 *       在飞端点不重复排队（{@code inFlight}）。</li>
 * </ul>
 *
 * <h2>口径</h2>
 *
 * <ul>
 *   <li>一次探测 = 最多 {@link #SAMPLES_PER_PROBE} 次 {@code Socket.connect}（超时 {@link #CONNECT_TIMEOUT_MS})
 *       <b>取最小</b>；任一次失败即停止采样——已采到的成功样本照用，一次都没成功记 null（= 探测失败/超时）。</li>
 *   <li>样本环每端点最多 {@link #SAMPLE_RING_SIZE} 条（每探测一条）；{@code baselineRttMs} = 环内成功样本的最小值。</li>
 *   <li>读数过期：最新样本距今超过 {@link #READING_TTL_MS} 视作无读数（{@link #readingFor} 返回 null）——宁可
 *       不标，也不拿十分钟前的读数给此刻的慢查询贴标签。</li>
 *   <li>已知边界：DNS 解析不受 {@code connect} 超时约束（主机名首次解析可能超出 {@link #CONNECT_TIMEOUT_MS}，
 *       之后走系统缓存）；{@code InetSocketAddress} 构造在计时窗之外，故 RTT 只含 TCP 握手不含解析。</li>
 * </ul>
 */
@Service(Service.Level.PROJECT)
public final class NetworkLatencyService implements Disposable {

    private static final Logger LOG = Logger.getInstance(NetworkLatencyService.class);

    /** 探测线程名（现场排查时 idea.log / 线程转储可辨）。 */
    public static final String PROBE_THREAD_NAME = "sqlvis-net-latency-probe";

    /** 样本环长度（每端点最近 N 次探测）。 */
    public static final int SAMPLE_RING_SIZE = 8;

    /** 读数有效期（ms）：超期视作无读数，也是重探门槛。 */
    public static final long READING_TTL_MS = 15_000L;

    /** TCP 连接超时（ms）：一次探测最多 {@link #SAMPLES_PER_PROBE} 次，最坏 ~900ms。 */
    public static final int CONNECT_TIMEOUT_MS = 300;

    /** 一次探测的握手次数（取最小，抑制单次抖动）。 */
    public static final int SAMPLES_PER_PROBE = 3;

    /**
     * 一条采样（master 侧 {@code private data class Sample}）。
     *
     * @param rttMs RTT（ms）；null = 失败/超时
     * @param atMs  采样时刻
     */
    private record Sample(
        /** RTT（ms）；null = 失败/超时。 */
        @Nullable Long rttMs,
        /** 采样时刻（{@code System.currentTimeMillis}）。 */
        long atMs
    ) {
    }

    private final Project project;

    /** 端点 → 样本环（不可变列表，{@code compute} 原子替换——探测线程写、EDT 读，无锁）。 */
    private final ConcurrentHashMap<String, List<Sample>> rings = new ConcurrentHashMap<>();

    /** 在飞端点（同一端点不重复排队）。 */
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    /** 单线程守护 executor：探测是网络 IO，不能占公共池，也不能随项目关闭而残留。 */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, PROBE_THREAD_NAME);
        t.setDaemon(true);
        return t;
    });

    public NetworkLatencyService(@NotNull Project project) {
        this.project = project;
    }

    /**
     * 测试缝：探针注入（{@code endpoint, timeoutMs} → RTT ms；null = 失败/超时）。null = 走真实 TCP。
     * 生产与测试共用同一条记录/派发路径（只有「怎么量」被替换）。
     */
    public Function2<String, Integer, Long> probeForTest = null;

    /** 测试缝：时钟注入（默认 {@code System.currentTimeMillis}）。 */
    public Function0<Long> clockForTest = null;

    /** 测试缝：回调派发注入（默认 EDT {@code invokeLater}；测试里可换成同步派发，断言不靠等待）。 */
    public Function1<Function0<Unit>, Unit> callbackDispatchForTest = null;

    /** 端点当前读数（null = 无读数 / 已过期 / 端点非法）。 */
    @Nullable
    public NetworkLatencyReading readingFor(@Nullable String endpoint) {
        String ep = endpoint != null ? endpoint.trim() : "";
        if (ep.isEmpty()) return null;
        List<Sample> ring = rings.get(ep);
        if (ring == null) return null;
        Sample last = ring.isEmpty() ? null : ring.get(ring.size() - 1);
        if (last == null) return null;
        if (now() - last.atMs() > READING_TTL_MS) return null;
        Long baseline = null;
        for (Sample sample : ring) {
            Long rtt = sample.rttMs();
            if (rtt != null && (baseline == null || rtt < baseline)) baseline = rtt;
        }
        return new NetworkLatencyReading(
            ep,
            last.rttMs(),
            baseline,
            last.atMs(),
            NetworkLatencyAttribution.isLocalEndpoint(ep));
    }

    /** 全端点读数快照（只含新鲜读数；T2 面板一次性取走喂渲染器）。 */
    @NotNull
    public Map<String, NetworkLatencyReading> snapshot() {
        Map<String, NetworkLatencyReading> out = new LinkedHashMap<>();
        for (String ep : rings.keySet()) {
            NetworkLatencyReading reading = readingFor(ep);
            if (reading != null) out.put(ep, reading);
        }
        return out;
    }

    /** {@code requestProbe(endpoint, null)} 的默认参重载（Kotlin 默认参 {@code onUpdated = null} 的 Java 等价）。 */
    public void requestProbe(@Nullable String endpoint) {
        requestProbe(endpoint, null);
    }

    /**
     * 请求一次探测（<b>非阻塞</b>）：端点缺失 / 总开关关 / 已有新鲜读数（TTL 内）/ 已在飞 → 直接跳过。
     * 探测完成后（若给了 {@code onUpdated}）经 EDT {@code invokeLater} 回调<b>恰好一次</b>。
     */
    public void requestProbe(@Nullable String endpoint, @Nullable Function0<Unit> onUpdated) {
        String ep = endpoint != null ? endpoint.trim() : "";
        if (ep.isEmpty()) return;
        if (!NetworkLatencyAttribution.enabledProvider()) return;
        if (readingFor(ep) != null) return; // TTL 内有新鲜读数——不重探
        if (!inFlight.add(ep)) return; // 在飞——不重复排队
        if (executor.isShutdown()) {
            inFlight.remove(ep);
            return;
        }
        try {
            executor.execute(() -> runProbe(ep, onUpdated));
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            // 已 dispose / 队列被拒：回收在飞标记，不抛给调用方（面板刷新路径不允许炸）
            inFlight.remove(ep);
            LOG.debug("network latency probe rejected: endpoint=" + ep, t);
        }
    }

    /** 测试缝：直接记一条样本（绕过网络），用于断言样本环/基线/过期语义。 */
    public void recordSampleForTest(@NotNull String endpoint, @Nullable Long rttMs, long nowMs) {
        recordSample(endpoint, rttMs, nowMs);
    }

    /** 测试缝：清空全部样本与在飞标记（用例间隔离；project 级服务在同片 JVM 内会复用）。 */
    public void resetForTest() {
        rings.clear();
        inFlight.clear();
        probeForTest = null;
        clockForTest = null;
        callbackDispatchForTest = null;
    }

    @Override
    public void dispose() {
        inFlight.clear();
        try {
            executor.shutdownNow();
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            LOG.debug("network latency executor shutdown failed", t);
        }
    }

    // ---------- 内部 ----------

    private void runProbe(@NotNull String endpoint, @Nullable Function0<Unit> onUpdated) {
        try {
            Long rtt;
            try {
                Function2<String, Integer, Long> probe = probeForTest;
                rtt = probe != null ? probe.invoke(endpoint, CONNECT_TIMEOUT_MS)
                        : probeTcp(endpoint, CONNECT_TIMEOUT_MS);
            } catch (Throwable t) {
                if (FatalErrors.isFatal(t)) throw (Error) t;
                LOG.debug("network latency probe failed: endpoint=" + endpoint, t);
                rtt = null;
            }
            recordSample(endpoint, rtt, now());
            if (onUpdated != null) dispatch(onUpdated);
        } finally {
            inFlight.remove(endpoint);
        }
    }

    /** 写样本环（每端点保留最近 {@link #SAMPLE_RING_SIZE} 条；{@code compute} 原子替换）。 */
    private void recordSample(@NotNull String endpoint, @Nullable Long rttMs, long nowMs) {
        String ep = endpoint.trim();
        if (ep.isEmpty()) return;
        rings.compute(ep, (key, old) -> {
            List<Sample> next = new ArrayList<>(old != null ? old : List.<Sample>of());
            next.add(new Sample(rttMs, nowMs));
            if (next.size() <= SAMPLE_RING_SIZE) return List.copyOf(next);
            return List.copyOf(next.subList(next.size() - SAMPLE_RING_SIZE, next.size()));
        });
    }

    /** 回调派发：生产走 EDT {@code invokeLater}（面板刷新只能在 EDT）；无 application/测试注入则就地跑。 */
    private void dispatch(@NotNull Function0<Unit> block) {
        Function1<Function0<Unit>, Unit> inject = callbackDispatchForTest;
        if (inject != null) {
            inject.invoke(block);
            return;
        }
        Application app;
        try {
            app = ApplicationManager.getApplication();
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            app = null;
        }
        if (app == null || app.isDisposed()) {
            block.invoke();
            return;
        }
        app.invokeLater(() -> {
            if (!project.isDisposed()) block.invoke();
        });
    }

    private long now() {
        Function0<Long> clock = clockForTest;
        if (clock != null) {
            Long v = clock.invoke();
            if (v != null) return v;
        }
        return System.currentTimeMillis();
    }

    /**
     * 真实探测：最多 {@link #SAMPLES_PER_PROBE} 次 TCP 连接<b>取最小</b>；任一次失败即止
     * （已有成功样本则照用，否则 null）。连接成功即关闭，不发任何字节、不读凭据。
     */
    @Nullable
    private Long probeTcp(@NotNull String endpoint, int timeoutMs) {
        String host = NetworkLatencyAttribution.hostOfEndpoint(endpoint);
        if (host == null) return null;
        Integer port = NetworkLatencyAttribution.portOfEndpoint(endpoint);
        if (port == null) return null;
        Long best = null;
        int remaining = SAMPLES_PER_PROBE;
        while (remaining-- > 0) {
            Long rtt = connectOnce(host, port, timeoutMs);
            if (rtt == null) return best;
            if (best == null || rtt < best) best = rtt;
        }
        return best;
    }

    /** 单次 TCP 握手耗时（ms）；地址解析在计时窗之外，超时/拒绝/不可达一律 null。 */
    @Nullable
    private Long connectOnce(@NotNull String host, int port, int timeoutMs) {
        try {
            InetSocketAddress address = new InetSocketAddress(host, port);
            long startNanos = System.nanoTime();
            try (Socket socket = new Socket()) {
                socket.setTcpNoDelay(true);
                socket.connect(address, timeoutMs);
            }
            return (System.nanoTime() - startNanos) / 1_000_000L;
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            return null;
        }
    }

    /** Kotlin {@code companion object} 的 {@code getInstance} 承载。 */
    @NotNull
    public static NetworkLatencyService getInstance(@NotNull Project project) {
        return project.getService(NetworkLatencyService.class);
    }
}
