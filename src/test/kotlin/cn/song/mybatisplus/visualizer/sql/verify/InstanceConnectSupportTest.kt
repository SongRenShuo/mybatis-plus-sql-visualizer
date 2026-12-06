package cn.song.mybatisplus.visualizer.sql.verify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.atomic.AtomicInteger

/**
 * [InstanceConnectSupport] 的定向单测（T-DialectUnavailableLenient，2026-12-06）。
 *
 * **不摸真机、不碰 JDBC**：建连与退避都通过注入的假 `open` / `sleep` 验证，把「网络抖动 → 重试成功」
 * 「实例掉线 → 重试耗尽后落 UNAVAILABLE」「认证失败 → 不重试直接 FAIL」三种形态钉在纯逻辑层。
 */
class InstanceConnectSupportTest {

    @Test
    fun `重试策略默认3次2秒_系统属性可覆盖_非法值回落默认`() {
        val defaults = InstanceConnectSupport.resolveRetryPolicy { null }
        assertEquals(InstanceConnectSupport.DEFAULT_ATTEMPTS, defaults.attempts)
        assertEquals(InstanceConnectSupport.DEFAULT_BACKOFF_MS, defaults.backoffMs)
        assertEquals("默认", defaults.source)

        val overridden = InstanceConnectSupport.resolveRetryPolicy { key ->
            when (key) {
                InstanceConnectSupport.ATTEMPTS_PROPERTY -> "5"
                InstanceConnectSupport.BACKOFF_MS_PROPERTY -> "500"
                else -> null
            }
        }
        assertEquals(5, overridden.attempts)
        assertEquals(500L, overridden.backoffMs)
        assertTrue(overridden.source.contains(InstanceConnectSupport.ATTEMPTS_PROPERTY))

        // 0 / 负数 / 非数字 / 越界一律视为没给：不能把配置错误伪装成「所有实例都不可达」
        listOf("0", "-1", "abc", "11", "  ").forEach { bad ->
            val policy = InstanceConnectSupport.resolveRetryPolicy { key ->
                if (key == InstanceConnectSupport.ATTEMPTS_PROPERTY) bad else null
            }
            assertEquals("尝试次数 [$bad] 不该生效", InstanceConnectSupport.DEFAULT_ATTEMPTS, policy.attempts)
        }
        listOf("-1", "abc", "30001").forEach { bad ->
            val policy = InstanceConnectSupport.resolveRetryPolicy { key ->
                if (key == InstanceConnectSupport.BACKOFF_MS_PROPERTY) bad else null
            }
            assertEquals("退避 [$bad] 不该生效", InstanceConnectSupport.DEFAULT_BACKOFF_MS, policy.backoffMs)
        }
    }

    @Test
    fun `可达性开关系统属性优先于环境变量_默认宽松`() {
        val byDefault = InstanceConnectSupport.resolveReachability(
            property = { null },
            env = { null },
        )
        assertFalse(byDefault.requireReachable)
        assertEquals("默认", byDefault.source)

        val byEnv = InstanceConnectSupport.resolveReachability(
            property = { null },
            env = { key ->
                if (key == InstanceConnectSupport.REQUIRE_REACHABLE_ENV) "true" else null
            },
        )
        assertTrue(byEnv.requireReachable)
        assertTrue(byEnv.source.contains(InstanceConnectSupport.REQUIRE_REACHABLE_ENV))

        // 系统属性显式 false 必须压过环境变量 true（可一键关掉严格模式）
        val byProperty = InstanceConnectSupport.resolveReachability(
            property = { key ->
                if (key == InstanceConnectSupport.REQUIRE_REACHABLE_PROPERTY) "false" else null
            },
            env = { key ->
                if (key == InstanceConnectSupport.REQUIRE_REACHABLE_ENV) "true" else null
            },
        )
        assertFalse(byProperty.requireReachable)
        assertTrue(byProperty.source.contains(InstanceConnectSupport.REQUIRE_REACHABLE_PROPERTY))
    }

    @Test
    fun `可重试失败按指数退避后成功_退避序列可核对`() {
        val calls = AtomicInteger()
        val sleeps = mutableListOf<Long>()
        val connection = fakeConnection()

        val result = InstanceConnectSupport.connectWithRetry(
            url = "jdbc:panweidb://panwei_a:26101/db",
            user = "u",
            password = "p",
            policy = InstanceConnectSupport.RetryPolicy(3, 1_000, "test"),
            sleep = { sleeps += it },
        ) { _, _, _ ->
            if (calls.incrementAndGet() < 3) throw SQLException("The connection attempt failed.")
            connection
        }

        assertEquals(3, calls.get())
        assertEquals("退避应按 1s → 2s 指数递增", listOf(1_000L, 2_000L), sleeps)
        assertTrue(result === connection)
    }

    @Test
    fun `可重试失败重试耗尽抛InstanceUnavailableException_消息带次数与原文`() {
        val calls = AtomicInteger()
        val error = assertThrows(InstanceUnavailableException::class.java) {
            InstanceConnectSupport.connectWithRetry(
                url = "jdbc:panweidb://panwei_a:26101/db",
                user = null,
                password = null,
                policy = InstanceConnectSupport.RetryPolicy(3, 10, "test"),
                sleep = { },
            ) { _, _, _ ->
                calls.incrementAndGet()
                throw SQLException("The connection attempt failed.")
            }
        }

        assertEquals(3, calls.get())
        assertTrue("消息必须写清尝试次数：${error.message}", error.message!!.contains("尝试 3 次"))
        assertTrue("消息必须保留引擎原话：${error.message}", error.message!!.contains("The connection attempt failed."))
    }

    @Test
    fun `认证失败与明确业务状态码不重试_直接抛原异常`() {
        val authCalls = AtomicInteger()
        val auth = assertThrows(SQLException::class.java) {
            InstanceConnectSupport.connectWithRetry(
                url = "jdbc:mysql://x/y",
                user = "u",
                password = "bad",
                policy = InstanceConnectSupport.RetryPolicy(3, 10, "test"),
                sleep = { },
            ) { _, _, _ ->
                authCalls.incrementAndGet()
                throw SQLException("Access denied for user 'u'", "28000")
            }
        }
        assertEquals("认证失败重试不会变好，必须只尝试一次", 1, authCalls.get())
        assertEquals("28000", auth.sqlState)

        val businessCalls = AtomicInteger()
        assertThrows(SQLException::class.java) {
            InstanceConnectSupport.connectWithRetry(
                url = "jdbc:mysql://x/y",
                user = "u",
                password = "p",
                policy = InstanceConnectSupport.RetryPolicy(3, 10, "test"),
                sleep = { },
            ) { _, _, _ ->
                businessCalls.incrementAndGet()
                throw SQLException("Unknown database 'y'", "42000")
            }
        }
        assertEquals("非连接类 SQLState 不该重试", 1, businessCalls.get())
    }

    @Test
    fun `连接失败判定_网络形态可重试_认证与业务错误不可重试`() {
        assertTrue(InstanceConnectSupport.isRetryableConnectionFailure(SQLException("Connection refused", "08001")))
        assertTrue(
            InstanceConnectSupport.isRetryableConnectionFailure(
                SQLException("The connection attempt failed.", null as String?),
            ),
        )
        assertTrue(
            InstanceConnectSupport.isRetryableConnectionFailure(
                SQLException("Connection to x refused", null as String?),
            ),
        )
        assertTrue(InstanceConnectSupport.isRetryableConnectionFailure(SQLException("cannot connect now", "57P03")))

        assertFalse(InstanceConnectSupport.isRetryableConnectionFailure(SQLException("bad password", "28000")))
        assertFalse(InstanceConnectSupport.isRetryableConnectionFailure(SQLException("Unknown database 'y'", "42000")))
        assertFalse(
            InstanceConnectSupport.isRetryableConnectionFailure(
                SQLException("password authentication failed for user \"u\"", null as String?),
            ),
        )
    }

    @Test
    fun `退避单次封顶30秒_避免attempts调大后等待失控`() {
        assertEquals(2_000L, InstanceConnectSupport.backoffFor(2_000, 1))
        assertEquals(4_000L, InstanceConnectSupport.backoffFor(2_000, 2))
        assertEquals(InstanceConnectSupport.MAX_BACKOFF_MS, InstanceConnectSupport.backoffFor(2_000, 10))
    }

    /** 只用于 identity 断言，不会被调用任何方法。 */
    private fun fakeConnection(): Connection =
        Proxy.newProxyInstance(
            InstanceConnectSupportTest::class.java.classLoader,
            arrayOf(Connection::class.java),
        ) { _, _, _ -> null } as Connection
}
