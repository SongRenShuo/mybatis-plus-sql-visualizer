package cn.song.mybatisplus.visualizer.log.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

/**
 * T-ConsoleLogCaptureAbsorb P0-1（E）：调试器监听动态代理的默认返回值（[DebuggerSuspendTracker.defaultReturnFor]
 * + 两个生产 handler）——此前两个 InvocationHandler 对未知方法裸返回 `null`，平台一旦对代理调
 * `hashCode` / `equals` / `toString`（放进集合、日志打印、调试器内部判重都会调），或未来版本新增
 * **原始返回类型**的方法，代理即抛 `NullPointerException`（原始类型不能拆箱 null），监听器整条挂不上、
 * 挂起账本静默失效（停驻补偿随之失效＝虚假超慢查询）。
 *
 * 断言经**生产 handler**（[DebuggerSuspendTracker.sessionListenerHandler] /
 * [DebuggerSuspendTracker.processListenerHandler]）驱动真 `java.lang.reflect.Proxy`——handler 只按
 * 方法名分派，故单测用本文件的自造接口即可（无需真调试器类，那两个接口不在编译 classpath）。
 *
 * 反向验证（S2，2026-12-28 实跑）：把两个 handler 末尾的 `defaultReturnFor(method, args, proxy)`
 * 改回裸 `null` → `hashCode` / `toString` / `count` 三条用例立刻红（NPE：Proxy 结果不能为 null）；
 * 恢复后全绿。
 */
class DebuggerProxyDefaultsTest {

    /** 空接口：`Proxy` 仍把 `Object` 的 `hashCode`/`equals`/`toString` 转给 handler。 */
    private interface MarkerApi

    /** 原始返回类型 + 引用返回类型 + void 的方法面（模拟未来平台新增方法）。 */
    private interface ReturnTypeApi {
        fun count(): Int
        fun flag(): Boolean
        fun big(): Long
        fun ratio(): Double
        fun small(): Short
        fun tiny(): Byte
        fun letter(): Char
        fun single(): Float
        fun name(): String?
        fun nothing()
    }

    private fun proxyOf(api: Class<*>, handler: InvocationHandler): Any =
        Proxy.newProxyInstance(api.classLoader, arrayOf(api), handler)

    // ---------- Object 契约三方法：不得返回 null ----------

    @Test
    fun `两个handler的hashCode返回0`() {
        val session = proxyOf(MarkerApi::class.java, DebuggerSuspendTracker.sessionListenerHandler())
        val process = proxyOf(MarkerApi::class.java, DebuggerSuspendTracker.processListenerHandler())
        assertEquals("会话监听代理 hashCode 必须为 0（裸 null → Proxy 抛 NPE）", 0, session.hashCode())
        assertEquals("调试进程监听代理 hashCode 必须为 0", 0, process.hashCode())
    }

    @Test
    fun `两个handler的toString返回固定回显`() {
        val session = proxyOf(MarkerApi::class.java, DebuggerSuspendTracker.sessionListenerHandler())
        val process = proxyOf(MarkerApi::class.java, DebuggerSuspendTracker.processListenerHandler())
        assertEquals(DebuggerSuspendTracker.PROXY_TO_STRING, session.toString())
        assertEquals(DebuggerSuspendTracker.PROXY_TO_STRING, process.toString())
        assertEquals("DebuggerSuspendTrackerProxy", DebuggerSuspendTracker.PROXY_TO_STRING)
    }

    @Test
    fun `两个handler的equals返回Boolean且按身份相等`() {
        val session = proxyOf(MarkerApi::class.java, DebuggerSuspendTracker.sessionListenerHandler())
        val process = proxyOf(MarkerApi::class.java, DebuggerSuspendTracker.processListenerHandler())
        // 身份相等：自己等于自己，不等于别人（与 Object 默认语义一致）
        assertTrue("代理必须等于自身", session.equals(session))
        assertFalse("代理不得等于别的对象", session.equals(process))
        assertFalse("代理不得等于任意对象", session.equals(Any()))
        assertTrue("调试进程监听代理必须等于自身", process.equals(process))
        assertFalse("调试进程监听代理不得等于 null 之外的对象", process.equals(Any()))
    }

    // ---------- 原始返回类型：按类型给默认值（不得 null → 不得拆箱 NPE） ----------

    @Test
    fun `未知方法的原始返回类型按类型给默认值`() {
        val api = proxyOf(ReturnTypeApi::class.java, DebuggerSuspendTracker.sessionListenerHandler())
            as ReturnTypeApi
        assertEquals(0, api.count())
        assertFalse(api.flag())
        assertEquals(0L, api.big())
        assertEquals(0.0, api.ratio(), 0.0)
        assertEquals(0.toShort(), api.small())
        assertEquals(0.toByte(), api.tiny())
        assertEquals('\u0000', api.letter())
        assertEquals("float 返回 0f", 0f, api.single())
        // void 与引用类型仍是「无值」
        api.nothing()
        assertNull("引用返回类型仍返回 null（与改前一致）", api.name())
    }

    // ---------- defaultReturnFor 纯函数面：逐类型直测（含 void / 引用类型） ----------

    @Test
    fun `defaultReturnFor按返回类型与Object契约分派`() {
        val types = ReturnTypeApi::class.java
        assertEquals(0, DebuggerSuspendTracker.defaultReturnFor(types.getMethod("count")))
        assertEquals(false, DebuggerSuspendTracker.defaultReturnFor(types.getMethod("flag")))
        assertEquals(0L, DebuggerSuspendTracker.defaultReturnFor(types.getMethod("big")))
        assertEquals(0.0, DebuggerSuspendTracker.defaultReturnFor(types.getMethod("ratio")))
        assertEquals(0.toShort(), DebuggerSuspendTracker.defaultReturnFor(types.getMethod("small")))
        assertEquals(0.toByte(), DebuggerSuspendTracker.defaultReturnFor(types.getMethod("tiny")))
        assertEquals('\u0000', DebuggerSuspendTracker.defaultReturnFor(types.getMethod("letter")))
        assertEquals("float 返回 0f", 0f, DebuggerSuspendTracker.defaultReturnFor(types.getMethod("single")))
        assertNull(
            "void 返回 null",
            DebuggerSuspendTracker.defaultReturnFor(types.getMethod("nothing")),
        )
        assertNull(
            "引用类型返回 null",
            DebuggerSuspendTracker.defaultReturnFor(types.getMethod("name")),
        )
        // Object 契约三方法（Method 取自 java.lang.Object）
        val obj = Any::class.java
        assertEquals(0, DebuggerSuspendTracker.defaultReturnFor(obj.getMethod("hashCode")))
        assertEquals(
            DebuggerSuspendTracker.PROXY_TO_STRING,
            DebuggerSuspendTracker.defaultReturnFor(obj.getMethod("toString")),
        )
        val self = Any()
        assertEquals(
            "equals 按身份比对 self 与实参",
            true,
            DebuggerSuspendTracker.defaultReturnFor(obj.getMethod("equals", Any::class.java), arrayOf(self), self),
        )
        assertEquals(
            "实参非 self → false",
            false,
            DebuggerSuspendTracker.defaultReturnFor(obj.getMethod("equals", Any::class.java), arrayOf(Any()), self),
        )
        assertEquals(
            "无 self（纯函数直测）时 equals 恒 false，不抛",
            false,
            DebuggerSuspendTracker.defaultReturnFor(obj.getMethod("equals", Any::class.java), arrayOf(self)),
        )
    }

    // ---------- 既有回调分派不受影响 ----------

    @Test
    fun `挂起恢复回调仍正常记账`() {
        DebuggerSuspendTracker.clearForTest()
        val savedClock = DebuggerSuspendTracker.clockMs
        val savedEnabled = DebuggerSuspendTracker.enabledProvider
        try {
            var now = 1_000L
            DebuggerSuspendTracker.clockMs = { now }
            DebuggerSuspendTracker.enabledProvider = { true }
            // 进程监听代理上的 suspend/resume 方法名（自造接口同名方法）
            val handler = DebuggerSuspendTracker.processListenerHandler()
            val listener = proxyOf(ProcessApi::class.java, handler) as ProcessApi
            listener.processSuspended()
            now = 1_500L
            listener.processResumed()
            assertTrue("挂起区间入账", DebuggerSuspendTracker.hasSuspendHistory)
            assertEquals(
                "挂起时长从耗时中扣除",
                500L,
                DebuggerSuspendTracker.compensatedDurationMs(2_000L, 1_000L),
            )
            // 同一代理的 Object 契约方法照常不抛
            assertEquals(0, listener.hashCode())
        } finally {
            DebuggerSuspendTracker.clockMs = savedClock
            DebuggerSuspendTracker.enabledProvider = savedEnabled
            DebuggerSuspendTracker.clearForTest()
        }
    }

    /** 与平台 `DebugProcessListener` 同方法名的自造接口（handler 只认方法名）。 */
    private interface ProcessApi {
        fun processSuspended()
        fun processResumed()
    }
}
