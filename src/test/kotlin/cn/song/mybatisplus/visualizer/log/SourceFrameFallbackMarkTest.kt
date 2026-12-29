package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.log.agent.AgentEvent
import cn.song.mybatisplus.visualizer.log.agent.AgentEventAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F3（T-FramePrefixDisplay §二·五 读数 3）：**前缀剔空不得等于来源段消失**。
 *
 * <p>缺陷现场（沙盒实测，demo `selfdev-framework-demo` 端点 35）：框架自己的线程池里发起的
 * `SELECT 1 FROM DUAL`，用户把 `com.corp.engine.` 登记进「源码捕获帧过滤前缀」后，agent 侧 pool 被剔空
 * ⇒ 旧实现 `sourceFile=null` ⇒ IDE 列表里这条 SQL **完全没有来源段**且零提示；清空前缀后同一条 SQL
 * 显示 `[SqlPrintInterceptor.java:84]`。用户只会读成「没抓到来源」。
 *
 * <p>本用例钉四段链路（任一段断掉都会让标记消失，且都不在渲染热路径上做反推）：
 * <ol>
 *   <li>协议：agent 事件 `ff` 键 → [AgentEvent.frameFallback]（缺失/畸形按 false，旧 agent 兼容）；</li>
 *   <li>入库：事件 → [LogSqlEntry.sourceFrameFallback]（[AgentEventAdapter.toEntry] 透传）；</li>
 *   <li>渲染：来源段后缀 `⚠已按前缀过滤`（列表页与历史页共用 formatSourceFragment）；</li>
 *   <li>历史回环：pd 载荷 `fb` 键落盘/读回（旧文件无此键 → false，不迁移）。</li>
 * </ol>
 */
class SourceFrameFallbackMarkTest {

    private fun event(json: String): AgentEvent? = AgentEvent.parse(json)

    // ---------- ① 协议：ff 键解析 ----------

    @Test
    fun `事件带ff键时解析为回退置位`() {
        val e = event("""{"sql":"SELECT 1 FROM DUAL","sf":"com/corp/engine/SqlPrintInterceptor.java","sl":84,"ff":1}""")
        assertTrue("ff=1 须解析为回退置位", e!!.frameFallback)
    }

    @Test
    fun `事件无ff键或ff为0时按非回退`() {
        assertFalse(
            "旧 agent 无此键 ⇒ false（与修复前行为一致，不得凭空打标）",
            event("""{"sql":"SELECT 1","sf":"a/B.java","sl":1}""")!!.frameFallback,
        )
        assertFalse(
            "ff=0 视同未置位",
            event("""{"sql":"SELECT 1","sf":"a/B.java","sl":1,"ff":0}""")!!.frameFallback,
        )
        assertFalse(
            "ff 形态畸形（字符串）不得打标",
            event("""{"sql":"SELECT 1","sf":"a/B.java","sl":1,"ff":"yes"}""")!!.frameFallback,
        )
    }

    // ---------- ② 入库：事件 → 条目 ----------

    @Test
    fun `入库期回退标记随事件透传到条目`() {
        val parsed = event(
            """{"sql":"SELECT 1 FROM DUAL","sf":"com/corp/engine/SqlPrintInterceptor.java","sl":84,"ff":1}""",
        )!!
        val entry = AgentEventAdapter.toEntry(parsed)
        assertEquals("com/corp/engine/SqlPrintInterceptor.java", entry.sourceFile)
        assertEquals(84, entry.sourceLine)
        assertTrue("入库后条目须携带回退标记（渲染期不再反推）", entry.sourceFrameFallback)
    }

    // ---------- ③ 渲染：来源段后缀 ----------

    private fun entryOf(flag: Boolean, file: String = "com/corp/engine/SqlPrintInterceptor.java", line: Int = 84) =
        LogSqlEntry(
            "SELECT 1 FROM DUAL", "SELECT 1 FROM DUAL", emptyList(), System.currentTimeMillis(),
            null, null, SqlSource.AGENT, null, file, line, emptyList(), emptyList(), null, null, 0L, null,
            null, null, null, null, null, null, CaptureProvenance.UNKNOWN, null,
            emptyList(), flag, false, null, null, null,
        )

    @Test
    fun `回退条目来源段追加可见标记`() {
        val text = SqlLogPanelKt.formatSourceFragment(entryOf(flag = true), false)!!.first
        assertEquals(
            "来源段 = [文件:行] + 标记（计划册 §四 F3 逐字口径）",
            "[SqlPrintInterceptor.java:84] ${SqlLogPanelKt.SOURCE_PREFIX_FALLBACK_MARK} ",
            text,
        )
    }

    @Test
    fun `非回退条目来源段与既有口径逐字一致`() {
        val text = SqlLogPanelKt.formatSourceFragment(entryOf(flag = false), false)!!.first
        assertEquals("未打标条目不得出现任何多余字符（既有显示口径零变化）", "[SqlPrintInterceptor.java:84] ", text)
        assertFalse(text.contains(SqlLogPanelKt.SOURCE_PREFIX_FALLBACK_MARK))
    }

    @Test
    fun `MP分页计数条目不追加回退标记`() {
        // 分页计数是 agent 自己造的伪条目（无调用栈），打「前缀回退」标属张冠李戴
        val entry = entryOf(flag = true, file = SourceMarkers.MP_PAGINATION_COUNT, line = 0)
        val text = SqlLogPanelKt.formatSourceFragment(entry, false)!!.first
        assertEquals("[MP 分页计数] ", text)
    }

    // ---------- ④ 历史回环：pd 载荷 fb 键 ----------

    @Test
    fun `回退标记随pd载荷落盘并读回`() {
        val encoded = SqlLogParamCodec.encodeEntry(entryOf(flag = true))
        val decoded = SqlLogParamCodec.decode(encoded)!!
        assertTrue("历史页读回后标记不得丢失（否则同条目两页显示不一致）", decoded.sourceFrameFallback)
    }

    @Test
    fun `非回退条目载荷不落fb键且读回为false`() {
        val encoded = SqlLogParamCodec.encodeEntry(entryOf(flag = false))
        assertFalse("常态条目载荷字节面不应因本字段变化", encoded.contains("\"fb\""))
        assertFalse(SqlLogParamCodec.decode(encoded)!!.sourceFrameFallback)
    }
}
