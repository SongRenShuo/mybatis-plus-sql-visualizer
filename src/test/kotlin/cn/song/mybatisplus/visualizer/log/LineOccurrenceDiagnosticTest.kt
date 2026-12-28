package cn.song.mybatisplus.visualizer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-ConsoleLogCaptureAbsorb P2-C（C，按计划 §5 D-2 推荐）：**行文本 occurrence 只做诊断**。
 *
 * 平台 Log Capture 用「行文本 + occurrence」做行身份判据，本仓拿不到平台 `InputFilter` 口径的
 * occurrence（rehighlight 会把整篇文档重跑一遍 filter，自己数的计数天然被污染），故**不引入主判据**，
 * 只保留一个有界诊断读数：同一行文本第 2 次起计一次重复。
 *
 * ## 守什么
 *
 * 1. 计数语义：首次不计、后续每次计一；空白行不入表（空行重复是常态噪音）；
 * 2. 有界：不同行文本超过上限即整表清空，内存不随控制台输出无限增长；记忆键按长度截断；
 * 3. 诊断文本：仅 > 0 显示「重复行 N 次」，零值不添噪；并入次行，不破三行语义形态；
 * 4. **不参与判定**：本读数只经 [CaptureDiagnostics.duplicateLineOccurrences] 出口，
 *    重放守卫/重置判定（[ConsoleReplayGuard]）一行都不读它——见该类 KDoc 与 §5 D-2 定案。
 */
class LineOccurrenceDiagnosticTest {

    private fun diag(duplicates: Long) = CaptureDiagnostics(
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
        duplicateLineOccurrences = duplicates,
    )

    // ---------- 计数语义 ----------

    @Test
    fun test首次出现不计_重复出现每次计一() {
        val c = LineOccurrenceCounter()
        assertFalse("首见不算重复", c.record("==>  Preparing: SELECT 1"))
        assertEquals(0L, c.duplicateCount())
        assertTrue("第二次出现计一次重复", c.record("==>  Preparing: SELECT 1"))
        assertTrue("第三次出现再计一次", c.record("==>  Preparing: SELECT 1"))
        assertEquals(2L, c.duplicateCount())
        assertEquals("不同行文本只占一个表项", 1, c.distinctCount())
    }

    @Test
    fun test不同行文本互不干扰() {
        val c = LineOccurrenceCounter()
        c.record("A")
        c.record("B")
        c.record("C")
        assertEquals("三行各不相同 ⇒ 零重复", 0L, c.duplicateCount())
        assertEquals(3, c.distinctCount())
        c.record("B")
        assertEquals("只有 B 重复一次", 1L, c.duplicateCount())
    }

    @Test
    fun test空白行不入表() {
        val c = LineOccurrenceCounter()
        assertFalse(c.record(""))
        assertFalse(c.record("   "))
        assertFalse(c.record("\t"))
        assertEquals("空白行不得计入重复（空行重复是常态噪音）", 0L, c.duplicateCount())
        assertEquals("空白行不得占表项", 0, c.distinctCount())
    }

    @Test
    fun test首尾空白不影响行身份() {
        val c = LineOccurrenceCounter()
        c.record("==>  Preparing: SELECT 1")
        assertTrue("同一行只差首尾空白应判为重复", c.record("  ==>  Preparing: SELECT 1  "))
        assertEquals(1L, c.duplicateCount())
    }

    // ---------- 有界性 ----------

    @Test
    fun test不同行文本超上限后整表清空_内存有界() {
        val c = LineOccurrenceCounter(maxDistinct = 4)
        repeat(4) { c.record("line-$it") }
        assertEquals("装满上限", 4, c.distinctCount())
        c.record("line-4")
        assertEquals("超上限即整表清空后重记（不同行文本数不得越过上限）", 1, c.distinctCount())
        assertEquals("清表不影响已累计的重复数（近似读数）", 0L, c.duplicateCount())
    }

    @Test
    fun test重复计数不因清表丢失且不溢出() {
        val c = LineOccurrenceCounter(maxDistinct = 2)
        c.record("dup")
        repeat(5) { c.record("dup") }
        repeat(3) { c.record("other-$it") } // 触发清表
        assertEquals("清表只清「见过没有」的表，重复累计保留", 5L, c.duplicateCount())
        assertFalse("清表后同行再出现按首见处理（近似读数）", c.record("dup"))
    }

    @Test
    fun test超长行按长度截断为有界键() {
        val c = LineOccurrenceCounter(maxKeyLength = 8)
        c.record("SELECT * FROM t_very_long_name WHERE id = 1")
        assertTrue(
            "前 8 字符相同的超长行视为同一行（记忆键有界）",
            c.record("SELECT * FROM t_another_table WHERE id = 2"),
        )
        assertEquals(1L, c.duplicateCount())
    }

    @Test
    fun testreset清场() {
        val c = LineOccurrenceCounter()
        c.record("x")
        c.record("x")
        assertEquals(1L, c.duplicateCount())
        c.reset()
        assertEquals(0L, c.duplicateCount())
        assertEquals(0, c.distinctCount())
    }

    // ---------- 诊断文本 ----------

    @Test
    fun test零重复不显示该片段() {
        val text = captureDiagnosticsText(diag(duplicates = 0L))!!
        assertFalse("零重复不得出现重复行片段（常态不添噪）：$text", text.contains("重复行"))
    }

    @Test
    fun test非零重复显示且数值正确() {
        val text = captureDiagnosticsText(diag(duplicates = 12L))!!
        assertTrue("应显示「重复行 12 次」：$text", text.contains("重复行 12 次"))
    }

    @Test
    fun test重复行片段并入次行且不破三行语义() {
        val text = captureDiagnosticsText(diag(duplicates = 3L))!!
        val lines = wrapEmptyTextLines(text, 4000) { it.length * 10 }
        assertEquals("语义行仍为三行：$lines", 3, lines.size)
        assertTrue("次行应含重复行片段：${lines[1]}", lines[1].contains("重复行 3 次"))
        assertFalse("首行不得混入该片段：${lines[0]}", lines[0].contains("重复行"))
    }

    /**
     * 不参与判定：诊断读数只经数据类字段出口，重放守卫的判定签名里根本没有它
     * （[ConsoleReplayGuard.decide] 只收 endOffset / stamp / line / 行0 / 文档长度）。
     * 本用例把这条边界钉在源码层面——一旦有人把重复计数塞进守卫入参，必红。
     */
    @Test
    fun test重复行读数不参与重放与重置判定() {
        val decideSource = java.io.File(
            repoRoot(),
            "src/main/kotlin/cn/song/mybatisplus/visualizer/log/ConsoleReplayGuard.kt",
        ).readText()
        assertFalse(
            "重放守卫不得读取重复行诊断计数（§5 D-2 定案：occurrence 只做诊断）",
            decideSource.contains("duplicateLineOccurrences") || decideSource.contains("LineOccurrenceCounter"),
        )
        val guardEntry = java.io.File(
            repoRoot(),
            "src/main/kotlin/cn/song/mybatisplus/visualizer/log/SqlLogConsoleBridge.kt",
        ).readText()
        // 桥侧只允许「记录 + 只读转发」两种用法；守卫判定路径（replayGuard.decide 调用块）不得引用它
        val decideBlock = guardEntry.substringAfter("context.replayGuard.decide(").substringBefore("}")
        assertFalse(
            "守卫判定调用块内不得引用重复行计数：$decideBlock",
            decideBlock.contains("lineOccurrences") || decideBlock.contains("duplicateLineOccurrences"),
        )
    }

    /** 从 user.dir 逐级上溯定位仓库根（与仓内既有源码扫描测试同款）。 */
    private fun repoRoot(): java.io.File {
        var dir = java.io.File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (java.io.File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根: ${System.getProperty("user.dir")}")
    }
}
