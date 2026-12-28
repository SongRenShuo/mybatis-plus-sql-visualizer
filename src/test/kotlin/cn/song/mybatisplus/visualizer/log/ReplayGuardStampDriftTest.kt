package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.log.ConsoleReplayGuard.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-ConsoleLogCaptureAbsorb P0-3（D）：重放守卫 stamp 变分支的**行文本指纹环**（最近 8 行滚动窗口）。
 *
 * 问题形态：平台 `rehighlightHyperlinksAndFoldings()` 重跑 filter 时会改文档属性（补超链接/折叠）
 * → `modificationStamp` 变，而重放的是**中段行**（不是行 0）。旧判据只有「行 0 文本比对」：
 * 中段行文本必不等于行 0 → 判 Reset，`watermark` 被拽回该行尾，其后的新行又重新 Process 一遍
 * （重复入库）。新判据：行文本命中最近 N=8 行已接受内容 → Replay；未命中但行尾已越过窗口起点
 * → Reset；未命中且行尾在窗口起点之前 → 回落行 0 比对（旧判据不变，不新增回归面）。
 *
 * 反向验证（S2，2026-12-28 实跑）：把 `ConsoleReplayGuard.decide` 的行文本指纹环判据整段注掉，
 * `stamp变_文档未缩水_中段行命中窗口判Replay` 立刻复现误判（`expected:<Replay> but was:<Reset>`，
 * 且水位被拽回中段行尾）；恢复后全绿。
 */
class ReplayGuardStampDriftTest {

    /** 10 条流式行：长度逐条一致，行尾偏移单调递增（窗口 = 最后 8 行）。 */
    private val lines = (1..10).map { "log-line-$it" }

    /** 文档总长度（远大于水位，钉住「文档未缩水」形态）。 */
    private val docLen = 10_000

    /** 流式打印全部行（stamp 固定 1L），返回每行的行尾偏移。 */
    private fun streamAll(g: ConsoleReplayGuard): List<Int> {
        var acc = 0
        val ends = ArrayList<Int>()
        for (line in lines) {
            acc += line.length
            ends += acc
            assertEquals(
                "流式行必须判 Process：$line",
                Decision.Process,
                g.decide(acc, 1L, line, { lines.first() }, { docLen }),
            )
            acc += 1 // 行分隔符占位
        }
        return ends
    }

    // ---------- 新判据：行文本命中窗口 → Replay ----------

    @Test
    fun `stamp变_文档未缩水_中段行命中窗口判Replay`() {
        val g = ConsoleReplayGuard()
        val ends = streamAll(g)
        val watermarkBefore = g.watermark
        var line0Calls = 0
        val line0 = { line0Calls += 1; lines.first() }

        // rehighlight 重跑 filter：喂中段行（第 6 行，非行 0），stamp 变、文档未缩水
        val d = g.decide(ends[5], 2L, lines[5], line0, { docLen })
        assertEquals("中段行重放必须判 Replay（旧判据误判 Reset 并把水位拽回该行尾）", Decision.Replay, d)
        assertEquals("Replay 不得移动水位", watermarkBefore, g.watermark)
        assertEquals("命中分支不得求值行 0 文本（保持 line0Reader 惰性）", 0, line0Calls)
    }

    @Test
    fun `连续重放窗口内的多行中段行全部判Replay`() {
        val g = ConsoleReplayGuard()
        val ends = streamAll(g)
        val watermarkBefore = g.watermark
        // 逐行重放（第 3..10 行，都在 8 行窗口内、都不是行 0）；每行 stamp 都再变一次（平台每轮
        // rehighlight 各改一次文档属性），确保每一行都真的走 stamp 变分支的新判据而非「stamp 未变」
        for (i in 2..9) {
            assertEquals(
                "窗口内第 ${i + 1} 行重放必须判 Replay",
                Decision.Replay,
                g.decide(ends[i], 2L + i, lines[i], { lines.first() }, { docLen }),
            )
        }
        assertEquals("整轮重放后水位不动", watermarkBefore, g.watermark)
    }

    // ---------- 第二分支：未命中且行尾越过窗口起点 → Reset ----------

    @Test
    fun `stamp变_未命中窗口且行尾越过窗口起点判Reset`() {
        val g = ConsoleReplayGuard()
        val ends = streamAll(g)
        var line0Calls = 0
        val line0 = { line0Calls += 1; lines.first() }
        // 已覆盖区域里冒出从未见过的新行（行尾在第 9 行、越过窗口起点第 3 行）
        val d = g.decide(ends[8], 2L, "从未见过的新行", line0, { docLen })
        assertEquals("未命中且行尾越过窗口起点 → 内容纪元重开", Decision.Reset, d)
        assertEquals("水位归位到该行尾", ends[8], g.watermark)
        assertEquals("该分支同样不读行 0", 0, line0Calls)
    }

    // ---------- 第三分支：未命中且行尾在窗口起点之前 → 回落行 0 比对 ----------

    @Test
    fun `stamp变_未命中且行尾在窗口起点之前回落行0比对`() {
        val g = ConsoleReplayGuard()
        val ends = streamAll(g)
        // 第 2 行已被 8 行窗口挤掉（窗口 = 第 3..10 行），行尾也在窗口起点之前 → 旧判据接管
        val d = g.decide(ends[1], 2L, lines[1], { lines.first() }, { docLen })
        assertEquals("窗口外的老行重放仍走行 0 比对（与改前一致）", Decision.Reset, d)
        assertEquals(ends[1], g.watermark)
    }

    // ---------- 窗口在 Reset 后重开 ----------

    @Test
    fun `clear后Reset重开窗口_重放重印行判Replay`() {
        val g = ConsoleReplayGuard()
        streamAll(g)
        // console.clear()：同一文档被清空（stamp 变、长度掉到水位之下），随后重印首行
        val fresh = "fresh-first-line"
        assertEquals(
            "文档缩水 → Reset（券 G2 既有语义不变）",
            Decision.Reset,
            g.decide(fresh.length, 2L, fresh, { fresh }, { fresh.length }),
        )
        assertEquals(fresh.length, g.watermark)
        // rehighlight 重跑 filter 重放该行（stamp 变、文档未缩水）→ 命中重开的窗口 → Replay
        assertEquals(
            "重印行已在库 → Replay",
            Decision.Replay,
            g.decide(fresh.length, 3L, fresh, { fresh }, { fresh.length + 40 }),
        )
        assertEquals(fresh.length, g.watermark)
    }
}
