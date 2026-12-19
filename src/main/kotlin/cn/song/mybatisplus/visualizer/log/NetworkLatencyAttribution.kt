package cn.song.mybatisplus.visualizer.log

import com.intellij.openapi.util.registry.Registry

/**
 * T-SlowQueryNetAttribution T1（Bug 悬赏 BB-0009）：**网络基线归因——数据与判定口径（纯逻辑）**。
 *
 * ## 为什么有这一层
 *
 * 慢查询耗时口径是「JDBC 调用墙钟」（agent 侧 `StatementHandler` 包住整段 `method.invoke`），
 * **网络链路 RTT 全额计入 `executionTimeMs`**；[SlowQueryDetector.isSlow] 只看阈值，
 * 于是「梯子/代理导致链路慢」被统计成「SQL 慢」。本层不改耗时数值语义，只提供
 * 「这条慢查询的端点此刻链路是否异常」的判定，供统计与展示层做归因标记（T2 消费）。
 *
 * ## 口径（诚实边界，与计划 §3.1 一致）
 *
 *  - **网络基线 = 对数据库端点 `host:port` 的 TCP 连接 RTT**（`Socket.connect` 耗时，
 *    [cn.song.mybatisplus.visualizer.log.NetworkLatencyService] 探测）。**不**在用户连接上执行
 *    基准 SQL、**不**新建数据库连接、**不**读凭据——反馈里的「线上探测基准 SQL 时延」以 TCP 往返
 *    作为网络侧基线近似（在用户 JDBC 调用内注入 `SELECT 1` 会改变事务/日志/性能，明确不做）。
 *  - **本地场景**：`localhost` / `127.0.0.0/8` / `::1` 判 [NetworkLatencyReading.isLocal]，同样走
 *    loopback TCP 探测（实测 ~0ms）——本地慢查询即 SQL 慢，不会被误标网络。
 *  - **只有 agent 通道条目有端点**（[LogSqlEntry.networkEndpoint]，由
 *    [cn.song.mybatisplus.visualizer.log.agent.AgentEventAdapter] 从 `event.url` 经
 *    [cn.song.mybatisplus.visualizer.log.agent.JdbcUrlDialects.targetOf] 取 host/port）；
 *    控制台/历史读回条目为 null → [isNetworkSuspect] 恒 false，行为与改前逐字节一致。
 *
 * 纯逻辑对象（无平台依赖）：Registry 读取走 `runCatching` 兜底，纯 JUnit 下回落默认值。
 */
data class NetworkLatencyReading(
    /** 端点键 `host:port`（[NetworkLatencyAttribution.endpointKey] 产出，含端口规范化）。 */
    val endpoint: String,
    /** 最近一次探测的 RTT（ms）；null = 探测失败/超时。 */
    val latestRttMs: Long?,
    /** 样本环内成功样本的最小值（基线）；null = 无成功样本。 */
    val baselineRttMs: Long?,
    /** 最近一次探测的时刻（`System.currentTimeMillis`）。 */
    val sampledAtMs: Long,
    /** 该端点是否本机（[NetworkLatencyAttribution.isLocalHost]）。 */
    val isLocal: Boolean,
)

object NetworkLatencyAttribution {

    /** Registry 总开关（plugin.xml `<registryKey>` 登记，默认 true）；关掉＝不做网络归因（旧行为）。 */
    const val REGISTRY_ENABLED_KEY = "sqlvis.log.networkLatencyAttribution"

    /** 绝对异常阈值 Registry 键（默认 [DEFAULT_MIN_ABNORMAL_MS]）。 */
    const val REGISTRY_MIN_ABNORMAL_MS = "sqlvis.log.networkLatencyAttribution.minAbnormalMs"

    /** 绝对异常阈值默认值（ms）：覆盖「代理常驻高延迟」——首采样就是 300ms 也能判。 */
    const val DEFAULT_MIN_ABNORMAL_MS = 80L

    /** 相对突增判据倍数：`latest >= baseline * 3`（基线有效时）。 */
    internal const val RELATIVE_SPIKE_FACTOR = 3L

    /** 相对突增判据地板（ms）：`latest >= 30`——避免 1ms→3ms 这类噪声被判异常。 */
    internal const val RELATIVE_SPIKE_FLOOR_MS = 30L

    /** 阈值读取的合法区间（越界视为配置错误 → 回落默认值）。 */
    private val MIN_ABNORMAL_RANGE = 1L..10_000L

    /**
     * 测试缝：总开关覆盖（null = 读 Registry）。**只有测试类改它**，改完必须复位
     * （服务/面板按名共用的静态对象，泄漏会把同片后续用例带偏）。
     */
    internal var enabledOverrideForTest: (() -> Boolean)? = null

    /** 测试缝：异常阈值覆盖（null = 读 Registry）。 */
    internal var minAbnormalMsOverrideForTest: (() -> Long)? = null

    /** 总开关（Registry 回退通道）：关掉即整条归因链停摆（不探测、不标记）。 */
    fun enabledProvider(): Boolean = enabledOverrideForTest?.invoke()
        ?: runCatching { Registry.`is`(REGISTRY_ENABLED_KEY, true) }.getOrDefault(true)

    /** 异常绝对阈值（ms；Registry 可调，越界/不可读回落 [DEFAULT_MIN_ABNORMAL_MS]）。 */
    fun minAbnormalMsProvider(): Long = minAbnormalMsOverrideForTest?.invoke()
        ?: runCatching { Registry.get(REGISTRY_MIN_ABNORMAL_MS).asInteger().toLong() }
            .getOrNull()?.takeIf { it in MIN_ABNORMAL_RANGE }
        ?: DEFAULT_MIN_ABNORMAL_MS

    /**
     * 本机 host 判定（纯函数）：`localhost`（含 `localhost.localdomain`）/ `127.0.0.0/8` /
     * `::1`（含方括号与展开形态 `0:0:0:0:0:0:0:1`、`::ffff:127.0.0.1`）。
     *
     * 空串/畸形一律 false（判不出本机就不假装是本机——宁可探测后按读数判，也不静默放行）。
     */
    fun isLocalHost(host: String): Boolean {
        val h = host.trim().trim('[', ']').lowercase()
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "localhost.localdomain") return true
        if (h == "::1" || h == "0:0:0:0:0:0:0:1" || h == "::ffff:127.0.0.1") return true
        val parts = h.split('.')
        if (parts.size != 4 || parts[0] != "127") return false
        return parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() in 0..255 }
    }

    /**
     * 端点键（纯函数）：`host:port` → `"host:port"`；**非法/空 → null**。
     *
     * 非法含：host 空；port 空/非全数字/越界（不在 1..65535）。端口缺失不猜默认端口——
     * 猜 3306 会把「连到别的库」的读数张冠李戴。IPv6 字面量按 URL 惯例加方括号（`[::1]:3306`），
     * 与 [hostOfEndpoint] 互逆。
     */
    fun endpointKey(host: String?, port: String?): String? {
        val h = host?.trim().orEmpty()
        if (h.isEmpty()) return null
        val p = port?.trim().orEmpty()
        if (p.isEmpty() || p.length > 5 || !p.all(Char::isDigit)) return null
        val pn = p.toIntOrNull() ?: return null
        if (pn !in 1..65535) return null
        val hostPart = if (h.contains(':') && !h.startsWith('[')) "[$h]" else h
        return "$hostPart:$pn"
    }

    /**
     * 异常判定（纯函数，三种规则任一命中即异常）：
     *
     *  1. **探测失败/超时**（[latestRttMs] 为 null）→ 异常（展示为「网络探测超时」）；
     *  2. **绝对阈值**：`latest >= minAbnormalMs` → 异常；
     *  3. **相对突增**：基线有效（`baseline > 0`）且 `latest >= baseline * 3` 且 `latest >= 30ms`
     *     → 异常（覆盖「平时 5ms、此刻 40ms」这类突增，同时不让 1ms→3ms 的噪声误判）。
     *
     * 边界：`latest == minAbnormalMs` 判异常（`>=`）；`latest == baseline * 3` 判异常；
     * 基线为 null/0（无成功样本）时规则 3 不成立，只看规则 1/2。
     */
    fun isAbnormal(latestRttMs: Long?, baselineRttMs: Long?, minAbnormalMs: Long): Boolean {
        if (latestRttMs == null) return true
        if (latestRttMs >= minAbnormalMs) return true
        if (baselineRttMs != null && baselineRttMs > 0L &&
            latestRttMs >= baselineRttMs * RELATIVE_SPIKE_FACTOR &&
            latestRttMs >= RELATIVE_SPIKE_FLOOR_MS
        ) {
            return true
        }
        return false
    }

    /**
     * 网络疑似归因（纯函数）：`executionTimeMs >= thresholdMs` **且** 该条目端点的读数异常 → true。
     *
     * 四个前置门（任一不满足即 false，**不误标**）：总开关关；条目无端点（控制台/历史读回条目）；
     * 该端点还没有读数（未探测/已过期）；条目耗时未达慢查询阈值。
     *
     * 只做归因标记，**不改** [LogSqlEntry.executionTimeMs] 的数值（不扣 RTT）——扣减会让
     * 「真实慢 SQL」和「网络慢」的耗时列不可比。
     */
    fun isNetworkSuspect(
        entry: LogSqlEntry,
        thresholdMs: Long,
        readings: Map<String, NetworkLatencyReading>,
    ): Boolean {
        if (!enabledProvider()) return false
        val endpoint = entry.networkEndpoint ?: return false
        val reading = readings[endpoint] ?: return false
        val execMs = entry.executionTimeMs ?: return false
        if (execMs < thresholdMs) return false
        return isAbnormal(reading.latestRttMs, reading.baselineRttMs, minAbnormalMsProvider())
    }

    // ---------- 端点串拆解（探测与读数组装用；纯函数，与 [endpointKey] 互逆） ----------

    /** 端点串取 host：`"host:3306"` / `"[::1]:3306"` → host；畸形 → null。 */
    internal fun hostOfEndpoint(endpoint: String): String? {
        val ep = endpoint.trim()
        if (ep.isEmpty()) return null
        if (ep.startsWith('[')) {
            val close = ep.indexOf(']')
            if (close <= 1) return null
            return ep.substring(1, close)
        }
        val idx = ep.lastIndexOf(':')
        if (idx <= 0) return null
        return ep.substring(0, idx)
    }

    /** 端点串取 port（`1..65535`）；畸形 → null。 */
    internal fun portOfEndpoint(endpoint: String): Int? {
        val idx = endpoint.trim().lastIndexOf(':')
        if (idx < 0 || idx == endpoint.trim().length - 1) return null
        val p = endpoint.trim().substring(idx + 1)
        if (p.isEmpty() || p.length > 5 || !p.all(Char::isDigit)) return null
        return p.toIntOrNull()?.takeIf { it in 1..65535 }
    }

    /** 端点是否本机（[isLocalHost] 的端点形态入口）。 */
    internal fun isLocalEndpoint(endpoint: String): Boolean {
        val host = hostOfEndpoint(endpoint) ?: return false
        return isLocalHost(host)
    }
}
