package cn.song.mybatisplus.visualizer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [mergePreviewWarnings]：预览面板警示行的唯一合并入口（`updateMeta` 里
 * `currentWarning = mergePreviewWarnings(result.warning, ...)`）。
 *
 * 纯函数、不碰 IDE 环境，故用普通 JUnit4（不继承 Heavy/LightPlatformTestCase）。
 * 覆盖合并语义：空白过滤、全角分号连接、initial 置顶、去重，以及现状钉住的换行行为。
 */
class SqlPreviewPanelResultViewWarningsTest {

    // 1) 无基线、无本轮告警 → 无警示行（调用方据此隐藏 "   ⚠ " 前缀）。
    @Test
    fun `null initial with empty current yields no warning`() {
        assertNull(mergePreviewWarnings(null, emptyList()))
    }

    // 2) 纯空白基线等同于「没有基线」，不能拼出一条只有空格的警示行。
    @Test
    fun `blank initial with empty current yields no warning`() {
        assertNull(mergePreviewWarnings("   ", emptyList()))
        assertNull(mergePreviewWarnings("\t\n ", emptyList()))
    }

    // 3) 只有基线告警时原样透传，不额外加分隔符、不裁剪内容。
    @Test
    fun `non blank initial with empty current is returned verbatim`() {
        val baseline = "预览未完整还原：缺少 FROM 片段"
        assertEquals(baseline, mergePreviewWarnings(baseline, emptyList()))
    }

    // 4) 多来源合并用全角「；」，且 initial 固定排在最前（基线告警优先于本轮 XML 错误）。
    @Test
    fun `multiple sources are joined by fullwidth semicolon with initial first`() {
        val merged = mergePreviewWarnings(
            "基线告警",
            listOf("XML 错误A", "XML 错误B"),
        )
        assertEquals("基线告警；XML 错误A；XML 错误B", merged)
        assertEquals(2, merged!!.count { it == '；' })
    }

    // 5) 去重：initial 与 current 撞串只留一份；current 内部重复项也收敛成一份。
    @Test
    fun `duplicates across and within sources collapse to one entry`() {
        val merged = mergePreviewWarnings(
            "重复告警",
            listOf("重复告警", "另一条", "另一条"),
        )
        assertEquals("重复告警；另一条", merged)
    }

    // 6) current 里的空白项（""、"  "）被过滤，不产生空的「；；」分段。
    @Test
    fun `blank entries in current are filtered out`() {
        assertEquals("真告警", mergePreviewWarnings(null, listOf("", "  ", "真告警")))
        assertEquals("基线告警；真告警", mergePreviewWarnings("基线告警", listOf("", "真告警", "  ")))
        // 全是空白项时退化为「无警示行」，而不是空串。
        assertNull(mergePreviewWarnings(null, listOf("", "  ")))
    }

    // 7) 现状钉住（不是期望语义，是「今天就是这样」的锚点）：initial 内部含换行时，
    //    本函数原样保留 `\n`，既不拆成多条、也不把换行折成空格。
    //
    //    为什么钉它：`updateMeta` 用 "   ⚠ $it" 把返回值拼成**单行**文本，函数不做单行化，
    //    于是 initial 内部的换行会原样带进那一行，形成已知 UI 风险
    //    （T-EmbeddedShellParentUnresolved 验收时实测 WARNING_HAS_NEWLINE = true）。
    //    将来若在此处补「换行折空格 / 截断首行」的改造，本用例会红——那正是提示改造者
    //    回头同步面板渲染与验收文档的信号；改语义时请连同本注释一起更新，而不是删掉用例。
    @Test
    fun `initial containing newline keeps it verbatim as of today`() {
        val baseline = "第 1 行告警\n第 2 行告警"
        val merged = mergePreviewWarnings(baseline, emptyList())
        assertEquals(baseline, merged)
        assertTrue("换行必须保留：$merged", merged!!.contains('\n'))
        // 也不因换行被拆成两条用「；」连接。
        assertEquals(1, merged.count { it == '\n' })
        assertTrue("换行不得被替换为分隔符：$merged", !merged.contains('；'))
    }
}
