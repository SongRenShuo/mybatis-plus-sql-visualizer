package cn.song.mybatisplus.visualizer.sql.verify

import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/**
 * 外部实例「建连重试 + 可达性策略」（T-DialectUnavailableLenient，2026-12-06）。
 *
 * 背景：夜间全量 `dialect` 腿 2026-12-05 / 2026-12-06 两轮都只有它红，根因是测试服务器上的
 * `panwei_a` 容器不可达（`The connection attempt failed.` / `Connection refused`），产品代码与
 * 方言渲染均无回归。环境单点掉线不该让整条腿红，但也不能静默绿：
 *  1. 建连失败按指数退避重试（默认 3 次，2s → 4s），吸收网络抖动；
 *  2. 重试仍不可达 → 抛 [InstanceUnavailableException]，由 [InstanceBudgetSupport] 记为
 *     [InstanceBudgetSupport.Outcome.UNAVAILABLE]，summary 写 `SKIP(不可达)`，CI 出 warning 注解；
 *  3. 显式开关 `-Dmpvs.external.requireReachable=true`（或环境变量
 *     `MPVS_EXTERNAL_REQUIRE_REACHABLE=true`）把不可达重新判红——需要强制真机可达时用。
 *
 * **只对建连重试**：连上之后套件/保留字扫描报错仍是产品问题，照常 FAIL，不会被这里吞掉。
 * 认证失败（SQLState 28xxx / 密码错误文案）也不重试——重试不会变好，应直接暴露成 FAIL。
 */
object InstanceConnectSupport {

    /** 建连尝试次数（系统属性；合法范围 1..10，非法值视为没给）。 */
    const val ATTEMPTS_PROPERTY = "mpvs.external.connectAttempts"

    /** 首次退避毫秒（系统属性；合法范围 0..30000，后续按 2 的幂递增，单次封顶 [MAX_BACKOFF_MS]）。 */
    const val BACKOFF_MS_PROPERTY = "mpvs.external.connectBackoffMs"

    /** 强制要求真机实例可达的显式开关（系统属性，优先于环境变量）。 */
    const val REQUIRE_REACHABLE_PROPERTY = "mpvs.external.requireReachable"

    /** 强制要求真机实例可达的显式开关（环境变量；workflow dispatch 用它免改 Gradle 参数）。 */
    const val REQUIRE_REACHABLE_ENV = "MPVS_EXTERNAL_REQUIRE_REACHABLE"

    const val DEFAULT_ATTEMPTS = 3
    const val DEFAULT_BACKOFF_MS = 2_000L

    /** 单次退避上限：避免 attempts 调大后等待时间失控（5 次默认值下最多 2+4+8+16s）。 */
    const val MAX_BACKOFF_MS = 30_000L

    data class RetryPolicy(val attempts: Int, val backoffMs: Long, val source: String) {
        val description: String get() = "$attempts 次，退避 ${backoffMs}ms 起（$source）"
    }

    data class ReachabilityPolicy(val requireReachable: Boolean, val source: String) {
        val description: String
            get() = if (requireReachable) {
                "严格：重试后仍不可达 → 判红（$source）"
            } else {
                "宽松：重试后仍不可达 → SKIP(不可达)，不判红（$source）"
            }
    }

    /**
     * 重试策略解析：系统属性 → 默认。
     *
     * 非法值（非数字 / 越界）一律视为「没给」并落回默认，避免 `0` 次尝试这类配置错误把
     * 「一台库掉线」伪装成「所有实例都不可达」。
     */
    fun resolveRetryPolicy(property: (String) -> String? = { System.getProperty(it) }): RetryPolicy {
        val attempts = property(ATTEMPTS_PROPERTY)?.trim()?.toIntOrNull()?.takeIf { it in 1..10 }
        val backoff = property(BACKOFF_MS_PROPERTY)?.trim()?.toLongOrNull()?.takeIf { it in 0..MAX_BACKOFF_MS }
        val source = when {
            attempts != null && backoff != null ->
                "系统属性 -D$ATTEMPTS_PROPERTY / -D$BACKOFF_MS_PROPERTY"
            attempts != null -> "系统属性 -D$ATTEMPTS_PROPERTY；退避取默认"
            backoff != null -> "系统属性 -D$BACKOFF_MS_PROPERTY；次数取默认"
            else -> "默认"
        }
        return RetryPolicy(
            attempts = attempts ?: DEFAULT_ATTEMPTS,
            backoffMs = backoff ?: DEFAULT_BACKOFF_MS,
            source = source,
        )
    }

    /** 可达性策略解析：系统属性 → 环境变量 → 默认宽松。 */
    fun resolveReachability(
        property: (String) -> String? = { System.getProperty(it) },
        env: (String) -> String? = { System.getenv(it) },
    ): ReachabilityPolicy {
        property(REQUIRE_REACHABLE_PROPERTY)?.trim()?.toBooleanStrictOrNull()?.let {
            return ReachabilityPolicy(it, "系统属性 -D$REQUIRE_REACHABLE_PROPERTY")
        }
        env(REQUIRE_REACHABLE_ENV)?.trim()?.toBooleanStrictOrNull()?.let {
            return ReachabilityPolicy(it, "环境变量 $REQUIRE_REACHABLE_ENV")
        }
        return ReachabilityPolicy(false, "默认")
    }

    /**
     * 建连；可重试失败按指数退避重试，耗尽后抛 [InstanceUnavailableException]。
     *
     * @param sleep 退避出口（单测注入，避免真睡）。
     * @param open 建连出口（单测注入假驱动）。
     * @throws SQLException 非可重试失败（认证、库不存在等）原样抛出 → 落 FAIL。
     * @throws InstanceUnavailableException 可重试失败重试耗尽 → 落 UNAVAILABLE。
     */
    fun connectWithRetry(
        url: String,
        user: String?,
        password: String?,
        policy: RetryPolicy,
        sleep: (Long) -> Unit = { Thread.sleep(it) },
        open: (String, String?, String?) -> Connection = ::openConnection,
    ): Connection {
        var last: SQLException? = null
        for (attempt in 1..policy.attempts) {
            try {
                return open(url, user, password)
            } catch (e: SQLException) {
                last = e
                if (!isRetryableConnectionFailure(e)) throw e
                if (attempt < policy.attempts) {
                    sleep(backoffFor(policy.backoffMs, attempt))
                }
            }
        }
        throw InstanceUnavailableException(
            "连接失败（尝试 ${policy.attempts} 次，退避 ${policy.backoffMs}ms 起）：${brief(last)}",
            last,
        )
    }

    /** 第 [attempt] 次失败后的等待：backoff × 2^(attempt-1)，单次封顶 [MAX_BACKOFF_MS]。 */
    fun backoffFor(baseMs: Long, attempt: Int): Long =
        (baseMs * (1L shl (attempt - 1).coerceIn(0, 20))).coerceAtMost(MAX_BACKOFF_MS)

    /**
     * 是否属于「重试可能变好」的建连失败。
     *
     * 判定顺序：认证失败 → 非可重试（重试不会变好，必须暴露成 FAIL）；SQLState 08xxx / 57P03 →
     * 可重试；没有 SQLState 时按常见网络文案兜底（磐维的 `The connection attempt failed.` 就没有
     * SQLState）。其它明确状态码（如 42S02 表不存在）不重试。
     */
    fun isRetryableConnectionFailure(e: SQLException): Boolean {
        val state = e.sqlState?.trim().orEmpty()
        val text = (e.message ?: "").lowercase()
        val authFailure = state.startsWith("28") ||
            listOf(
                "password authentication failed",
                "authentication failed",
                "access denied",
                "invalid username/password",
                "login failed",
            ).any { text.contains(it) }
        if (authFailure) return false
        if (state.startsWith("08") || state == "57P03") return true
        if (state.isNotEmpty()) return false
        return listOf(
            "connection attempt failed",
            "connection refused",
            // PostgreSQL 的文案是 `Connection to <host>:<port> refused.`，中间夹着地址，
            // 不能用 `connection refused` 这个连续子串，单独认 refused。
            "refused",
            "connect timed out",
            "connection timed out",
            "communications link failure",
            "could not connect",
            "network is unreachable",
            "no route to host",
            "socket",
        ).any { text.contains(it) }
    }

    /** 异常摘要：取前三行、限长（与矩阵 FAIL 明细同口径）。 */
    fun brief(t: Throwable?): String = t?.let {
        (it.message ?: it::class.java.simpleName)
            .lineSequence().take(3).joinToString(" / ")
            .take(600)
    } ?: "未知错误"

    private fun openConnection(url: String, user: String?, password: String?): Connection =
        if (user.isNullOrBlank()) {
            DriverManager.getConnection(url)
        } else {
            DriverManager.getConnection(url, user, password)
        }
}

/**
 * 建连重试耗尽后的专用异常：由 [InstanceBudgetSupport.runWithBudget] 映射为
 * [InstanceBudgetSupport.Outcome.UNAVAILABLE]，与普通执行失败（FAIL）区分开。
 */
class InstanceUnavailableException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
