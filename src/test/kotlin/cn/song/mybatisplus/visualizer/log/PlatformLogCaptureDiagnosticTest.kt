package cn.song.mybatisplus.visualizer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.MissingResourceException

/**
 * T-ConsoleLogCaptureAbsorb P1-1（I）：平台 Log Capture 状态只读诊断（纯函数 + 诊断文本）。
 *
 * 立项动因：平台的 Log Capture（控制台日志 → 堆栈跟踪导航，261 引入、262 成熟）由 registry 键
 * `debugger.navigation.from.console.to.sources` 控制，而本插件**禁止引用**那套 internal 类，
 * 只能只读这个键做诊断——排障时「平台那套导航到底开没开」必须一眼可见。
 *
 * ## 守什么
 *
 * 1. 键可读 ⇒ 原值进诊断行（`平台 Log Capture=all` / `=off` / `=only_*`）；
 * 2. 键缺失 / 读不到 / 读到坏值 ⇒ 落「不可读」，**绝不抛、绝不显示 null**——243/253 根本没有这个键
 *    （253 只有原型键），`RegistryValue.asString()` 对缺失键抛 `MissingResourceException`，
 *    而本函数跑在 EDT 的 2s 诊断拍上，抛出去就是整条诊断链断掉；
 * 3. `CaptureDiagnostics.platformLogCapture` 默认 null = 不显示（旧行为兼容：既有构造点与三行语义
 *    形态逐字不变）。
 *
 * ## 反向验证锚点
 *
 * [test读取抛异常时返回不可读] 与 [test生产取数入口在无键环境不抛且不产出null] 是反向锚点：
 * 把 [platformLogCaptureState] 里的 `runCatching` 摘掉，二者必红（前者抛 `MissingResourceException`，
 * 后者在本机 243 基座/无 Application 环境下直接炸）。
 */
class PlatformLogCaptureDiagnosticTest {

    private fun diag(platform: String?) = CaptureDiagnostics(
        capturing = true,
        waitingForConsole = false,
        entryCount = 0,
        consolesAttached = 1,
        linesSeen = 30L,
        enhancedStatus = "已挂载 pid=1",
        replayDropped = 0L,
        epShortCircuited = 0L,
        agentEventsReceived = 0L,
        suppressed = 0L,
        platformLogCapture = platform,
    )

    // ---------- 纯函数：取值 → 片段 ----------

    @Test
    fun test键可读时原值进诊断片段() {
        assertEquals("all 应原样带出", "平台 Log Capture=all", platformLogCaptureState { "all" })
        assertEquals("off 应原样带出（261 默认值）", "平台 Log Capture=off", platformLogCaptureState { "off" })
        assertEquals(
            "only_* 形态同样原样带出，且去首尾空白",
            "平台 Log Capture=only_business",
            platformLogCaptureState { "  only_business  " },
        )
    }

    @Test
    fun test键缺失返回不可读() {
        assertEquals("键缺失 ⇒ 不可读（不是抛、也不是 null）", "平台 Log Capture=不可读", platformLogCaptureState { null })
    }

    /**
     * 反向验证锚点：243/253 上 `RegistryValue.asString()` 对缺失键抛 `MissingResourceException`
     * （`resolveRequiredValue` 语义）。摘掉 `runCatching` 后本用例必须红。
     */
    @Test
    fun test读取抛异常时返回不可读() {
        val state = platformLogCaptureState {
            throw MissingResourceException(
                "Cannot find resource",
                "Registry",
                PLATFORM_LOG_CAPTURE_REGISTRY_KEY,
            )
        }
        assertEquals("读取抛异常 ⇒ 不可读", "平台 Log Capture=不可读", state)
    }

    @Test
    fun test空白与null字样一律落不可读() {
        assertEquals("空串 ⇒ 不可读", "平台 Log Capture=不可读", platformLogCaptureState { "" })
        assertEquals("全空白 ⇒ 不可读", "平台 Log Capture=不可读", platformLogCaptureState { "   " })
        assertEquals(
            "字面 null ⇒ 不可读（诊断行不得出现 null 字样）",
            "平台 Log Capture=不可读",
            platformLogCaptureState { "null" },
        )
        assertEquals(
            "含 null 字样的坏值同样不可读",
            "平台 Log Capture=不可读",
            platformLogCaptureState { "NULL-ish" },
        )
    }

    @Test
    fun test超长坏值被截断且有界() {
        val state = platformLogCaptureState { "x".repeat(500) }
        assertTrue("超长取值必须被截断（registry 合法值都是短枚举）：${state.length}", state.length <= 64)
    }

    /**
     * 生产取数入口（唯一平台依赖点）：本机基座（243）没有该 registry 键，取数必须落「不可读」。
     * 摘掉 `runCatching` 后本用例在本环境必红——这就是「缺键环境必须红」的现场口径。
     */
    @Test
    fun test生产取数入口在无键环境不抛且不产出null() {
        val live = platformLogCaptureStateLive()
        assertTrue("必须有可显示取值（不可读也是一种取值）：$live", live.contains("Log Capture"))
        assertFalse("不得出现 null 字样：$live", live.contains("null", ignoreCase = true))
        assertTrue("不得为空串", live.isNotBlank())
    }

    // ---------- 诊断文本：默认不显示 + 显示时不破三行语义 ----------

    @Test
    fun test未取数时不显示该片段_旧行为兼容() {
        val text = captureDiagnosticsText(diag(platform = null))!!
        assertFalse("platformLogCapture 默认 null 时不得出现该片段：$text", text.contains("Log Capture"))
    }

    @Test
    fun test已取数时挂控制台语义行且仍是三行() {
        val text = captureDiagnosticsText(diag(platform = "平台 Log Capture=all"))!!
        val lines = wrapEmptyTextLines(text, 4000) { it.length * 10 }
        assertEquals("语义行仍为三行（片段并入次行，不新增第四行）：$lines", 3, lines.size)
        assertTrue("次行应含平台 Log Capture 片段：${lines[1]}", lines[1].contains("平台 Log Capture=all"))
        assertFalse("首行不得混入平台片段：${lines[0]}", lines[0].contains("Log Capture"))
    }

    @Test
    fun test不可读取值同样进诊断行且全文无null() {
        val text = captureDiagnosticsText(diag(platform = platformLogCaptureState { null }))!!
        assertTrue("不可读是取值，必须显示：$text", text.contains("平台 Log Capture=不可读"))
        assertFalse("全文不得出现 null：$text", text.contains("null", ignoreCase = true))
    }
}
