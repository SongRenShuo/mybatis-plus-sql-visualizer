// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/NetworkLatencyAttribution.kt 移植
package cn.song.mybatisplus.visualizer.log;

import com.intellij.openapi.util.registry.Registry;
import java.util.Locale;
import java.util.Map;
import kotlin.jvm.functions.Function0;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * T-SlowQueryNetAttribution T1（Bug 悬赏 BB-0009）：<b>网络基线归因——数据与判定口径（纯逻辑）</b>。
 *
 * <h2>为什么有这一层</h2>
 *
 * <p>慢查询耗时口径是「JDBC 调用墙钟」（agent 侧 {@code StatementHandler} 包住整段 {@code method.invoke}），
 * <b>网络链路 RTT 全额计入 {@code executionTimeMs}</b>；{@code SlowQueryDetector.isSlow} 只看阈值，
 * 于是「梯子/代理导致链路慢」被统计成「SQL 慢」。本层不改耗时数值语义，只提供
 * 「这条慢查询的端点此刻链路是否异常」的判定，供统计与展示层做归因标记（T2 消费）。
 *
 * <h2>口径（诚实边界，与计划 §3.1 一致）</h2>
 *
 * <ul>
 *   <li><b>网络基线 = 对数据库端点 {@code host:port} 的 TCP 连接 RTT</b>（{@code Socket.connect} 耗时，
 *       {@link NetworkLatencyService} 探测）。<b>不</b>在用户连接上执行基准 SQL、<b>不</b>新建数据库连接、
 *       <b>不</b>读凭据——反馈里的「线上探测基准 SQL 时延」以 TCP 往返作为网络侧基线近似（在用户 JDBC
 *       调用内注入 {@code SELECT 1} 会改变事务/日志/性能，明确不做）。</li>
 *   <li><b>本地场景</b>：{@code localhost} / {@code 127.0.0.0/8} / {@code ::1} 判
 *       {@link NetworkLatencyReading#isLocal()}，同样走 loopback TCP 探测（实测 ~0ms）——本地慢查询即
 *       SQL 慢，不会被误标网络。</li>
 *   <li><b>只有 agent 通道条目有端点</b>（{@link LogSqlEntry#networkEndpoint()}，由
 *       {@code cn.song.mybatisplus.visualizer.log.agent.AgentEventAdapter} 从 {@code event.url} 经
 *       {@code cn.song.mybatisplus.visualizer.log.agent.JdbcUrlDialects.targetOf} 取 host/port）；
 *       控制台/历史读回条目为 null → {@link #isNetworkSuspect} 恒 false，行为与改前逐字节一致。</li>
 * </ul>
 *
 * <p>纯逻辑对象（无平台依赖）：Registry 读取走 try/catch 兜底（master 侧 {@code runCatching}），
 * 纯 JUnit 下回落默认值。
 *
 * <p>Kotlin {@code object NetworkLatencyAttribution} 的 Java 承载：全静态（成员本就无实例态）。
 */
public final class NetworkLatencyAttribution {

    private NetworkLatencyAttribution() {
    }

    /** Registry 总开关（plugin.xml {@code <registryKey>} 登记，默认 true）；关掉＝不做网络归因（旧行为）。 */
    public static final String REGISTRY_ENABLED_KEY = "sqlvis.log.networkLatencyAttribution";

    /** 绝对异常阈值 Registry 键（默认 {@link #DEFAULT_MIN_ABNORMAL_MS}）。 */
    public static final String REGISTRY_MIN_ABNORMAL_MS = "sqlvis.log.networkLatencyAttribution.minAbnormalMs";

    /** 绝对异常阈值默认值（ms）：覆盖「代理常驻高延迟」——首采样就是 300ms 也能判。 */
    public static final long DEFAULT_MIN_ABNORMAL_MS = 80L;

    /** 相对突增判据倍数：{@code latest >= baseline * 3}（基线有效时）。 */
    public static final long RELATIVE_SPIKE_FACTOR = 3L;

    /** 相对突增判据地板（ms）：{@code latest >= 30}——避免 1ms→3ms 这类噪声被判异常。 */
    public static final long RELATIVE_SPIKE_FLOOR_MS = 30L;

    /** 阈值读取的合法区间（越界视为配置错误 → 回落默认值）：{@code 1..10_000}。 */
    private static final long MIN_ABNORMAL_RANGE_MIN = 1L;
    private static final long MIN_ABNORMAL_RANGE_MAX = 10_000L;

    /**
     * 测试缝：总开关覆盖（null = 读 Registry）。<b>只有测试类改它</b>，改完必须复位
     * （服务/面板按名共用的静态对象，泄漏会把同片后续用例带偏）。
     */
    public static Function0<Boolean> enabledOverrideForTest = null;

    /** 测试缝：异常阈值覆盖（null = 读 Registry）。 */
    public static Function0<Long> minAbnormalMsOverrideForTest = null;

    /** 总开关（Registry 回退通道）：关掉即整条归因链停摆（不探测、不标记）。 */
    public static boolean enabledProvider() {
        Function0<Boolean> override = enabledOverrideForTest;
        if (override != null) {
            Boolean v = override.invoke();
            return v != null && v;
        }
        try {
            return Registry.is(REGISTRY_ENABLED_KEY, true);
        } catch (Throwable t) {
            return true;
        }
    }

    /** 异常绝对阈值（ms；Registry 可调，越界/不可读回落 {@link #DEFAULT_MIN_ABNORMAL_MS}）。 */
    public static long minAbnormalMsProvider() {
        Function0<Long> override = minAbnormalMsOverrideForTest;
        if (override != null) {
            Long v = override.invoke();
            if (v != null) return v;
        }
        Long read = null;
        try {
            read = (long) Registry.get(REGISTRY_MIN_ABNORMAL_MS).asInteger();
        } catch (Throwable t) {
            read = null;
        }
        if (read != null && read >= MIN_ABNORMAL_RANGE_MIN && read <= MIN_ABNORMAL_RANGE_MAX) {
            return read;
        }
        return DEFAULT_MIN_ABNORMAL_MS;
    }

    /**
     * 本机 host 判定（纯函数）：{@code localhost}（含 {@code localhost.localdomain}）/ {@code 127.0.0.0/8} /
     * {@code ::1}（含方括号与展开形态 {@code 0:0:0:0:0:0:0:1}、{@code ::ffff:127.0.0.1}）。
     *
     * <p>空串/畸形一律 false（判不出本机就不假装是本机——宁可探测后按读数判，也不静默放行）。
     */
    public static boolean isLocalHost(@NotNull String host) {
        String h = trimBrackets(host.trim()).toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return false;
        if (h.equals("localhost") || h.equals("localhost.localdomain")) return true;
        if (h.equals("::1") || h.equals("0:0:0:0:0:0:0:1") || h.equals("::ffff:127.0.0.1")) return true;
        // Kotlin split('.') 保留尾部空串，故 Java 侧传 -1（否则 "127.0.0." 会被折成 3 段）
        String[] parts = h.split("\\.", -1);
        if (parts.length != 4 || !parts[0].equals("127")) return false;
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3 || !allDigits(p)) return false;
            int n = Integer.parseInt(p);
            if (n < 0 || n > 255) return false;
        }
        return true;
    }

    /**
     * 端点键（纯函数）：{@code host:port} → {@code "host:port"}；<b>非法/空 → null</b>。
     *
     * <p>非法含：host 空；port 空/非全数字/越界（不在 1..65535）。端口缺失不猜默认端口——
     * 猜 3306 会把「连到别的库」的读数张冠李戴。IPv6 字面量按 URL 惯例加方括号（{@code [::1]:3306}），
     * 与 {@link #hostOfEndpoint} 互逆。
     */
    @Nullable
    public static String endpointKey(@Nullable String host, @Nullable String port) {
        String h = host != null ? host.trim() : "";
        if (h.isEmpty()) return null;
        String p = port != null ? port.trim() : "";
        if (p.isEmpty() || p.length() > 5 || !allDigits(p)) return null;
        Integer pn = parseIntOrNull(p);
        if (pn == null) return null;
        if (pn < 1 || pn > 65535) return null;
        String hostPart = (h.contains(":") && !h.startsWith("[")) ? "[" + h + "]" : h;
        return hostPart + ":" + pn;
    }

    /**
     * 异常判定（纯函数，三种规则任一命中即异常）：
     *
     * <ol>
     *   <li><b>探测失败/超时</b>（{@code latestRttMs} 为 null）→ 异常（展示为「网络探测超时」）；</li>
     *   <li><b>绝对阈值</b>：{@code latest >= minAbnormalMs} → 异常；</li>
     *   <li><b>相对突增</b>：基线有效（{@code baseline > 0}）且 {@code latest >= baseline * 3} 且
     *       {@code latest >= 30ms} → 异常（覆盖「平时 5ms、此刻 40ms」这类突增，同时不让 1ms→3ms 的噪声误判）。</li>
     * </ol>
     *
     * <p>边界：{@code latest == minAbnormalMs} 判异常（{@code >=}）；{@code latest == baseline * 3} 判异常；
     * 基线为 null/0（无成功样本）时规则 3 不成立，只看规则 1/2。
     */
    public static boolean isAbnormal(@Nullable Long latestRttMs, @Nullable Long baselineRttMs, long minAbnormalMs) {
        if (latestRttMs == null) return true;
        if (latestRttMs >= minAbnormalMs) return true;
        if (baselineRttMs != null && baselineRttMs > 0L
                && latestRttMs >= baselineRttMs * RELATIVE_SPIKE_FACTOR
                && latestRttMs >= RELATIVE_SPIKE_FLOOR_MS) {
            return true;
        }
        return false;
    }

    /**
     * 网络疑似归因（纯函数）：{@code executionTimeMs >= thresholdMs} <b>且</b> 该条目端点的读数异常 → true。
     *
     * <p>四个前置门（任一不满足即 false，<b>不误标</b>）：总开关关；条目无端点（控制台/历史读回条目）；
     * 该端点还没有读数（未探测/已过期）；条目耗时未达慢查询阈值。
     *
     * <p>只做归因标记，<b>不改</b> {@link LogSqlEntry#executionTimeMs()} 的数值（不扣 RTT）——扣减会让
     * 「真实慢 SQL」和「网络慢」的耗时列不可比。
     */
    public static boolean isNetworkSuspect(@NotNull LogSqlEntry entry, long thresholdMs,
                                           @NotNull Map<String, NetworkLatencyReading> readings) {
        if (!enabledProvider()) return false;
        String endpoint = entry.networkEndpoint();
        if (endpoint == null) return false;
        NetworkLatencyReading reading = readings.get(endpoint);
        if (reading == null) return false;
        Long execMs = entry.executionTimeMs();
        if (execMs == null) return false;
        if (execMs < thresholdMs) return false;
        return isAbnormal(reading.latestRttMs(), reading.baselineRttMs(), minAbnormalMsProvider());
    }

    // ---------- 端点串拆解（探测与读数组装用；纯函数，与 endpointKey 互逆） ----------

    /** 端点串取 host：{@code "host:3306"} / {@code "[::1]:3306"} → host；畸形 → null。 */
    @Nullable
    public static String hostOfEndpoint(@NotNull String endpoint) {
        String ep = endpoint.trim();
        if (ep.isEmpty()) return null;
        if (ep.startsWith("[")) {
            int close = ep.indexOf(']');
            if (close <= 1) return null;
            return ep.substring(1, close);
        }
        int idx = ep.lastIndexOf(':');
        if (idx <= 0) return null;
        return ep.substring(0, idx);
    }

    /** 端点串取 port（{@code 1..65535}）；畸形 → null。 */
    @Nullable
    public static Integer portOfEndpoint(@NotNull String endpoint) {
        String ep = endpoint.trim();
        int idx = ep.lastIndexOf(':');
        if (idx < 0 || idx == ep.length() - 1) return null;
        String p = ep.substring(idx + 1);
        if (p.isEmpty() || p.length() > 5 || !allDigits(p)) return null;
        Integer n = parseIntOrNull(p);
        if (n == null) return null;
        return (n >= 1 && n <= 65535) ? n : null;
    }

    /** 端点是否本机（{@link #isLocalHost} 的端点形态入口）。 */
    public static boolean isLocalEndpoint(@NotNull String endpoint) {
        String host = hostOfEndpoint(endpoint);
        if (host == null) return false;
        return isLocalHost(host);
    }

    // ---------- 私有小工具 ----------

    /** Kotlin {@code trim('[', ']')}：两端逐个剔掉方括号字符。 */
    private static String trimBrackets(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && (s.charAt(start) == '[' || s.charAt(start) == ']')) start++;
        while (end > start && (s.charAt(end - 1) == '[' || s.charAt(end - 1) == ']')) end--;
        return s.substring(start, end);
    }

    /** Kotlin {@code Char::isDigit} 的等价判据（与 {@code Character.isDigit} 同口径）。 */
    private static boolean allDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    /** Kotlin {@code String.toIntOrNull()} 的等价形态（解析失败返回 null，不抛）。 */
    @Nullable
    private static Integer parseIntOrNull(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
