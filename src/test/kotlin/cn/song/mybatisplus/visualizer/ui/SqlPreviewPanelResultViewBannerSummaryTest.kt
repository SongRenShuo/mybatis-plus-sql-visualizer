package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-PreviewWarnBannerSummary：多行警示在单行横幅上的摘要化 + 分行 tooltip。
 *
 * 被测三函数都在 `SqlPreviewPanelResultView.kt` 顶层、**不碰 IDE 环境**（只有 `warningBannerSummary`
 * 读 `MpSqlVisualizerBundle`，测试环境未注册 settings service 时 bundle 兜底简体中文），
 * 故用普通 JUnit4，不继承 Heavy/LightPlatformTestCase——与同包
 * [SqlPreviewPanelResultViewWarningsTest] 同风格。
 *
 * 覆盖计划 §4.1 六组：空输入 → null、单条**逐字不变**、≥2 条首条 + 计数、
 * **只按 `\n` 切**（全角「；」不算分隔）、HTML 转义、空行过滤且不计入条数。
 */
class SqlPreviewPanelResultViewBannerSummaryTest {

    /** 「共 N 条」后缀——不硬编码中文，直取 bundle（缺键时 message 回落键名，见下方断言）。 */
    private fun moreItems(count: Int): String = MpSqlVisualizerBundle.message("panel.banner.moreItems", count)

    // ---------- 1) 空输入不产生空横幅 ----------

    @Test
    fun `null blank and whitespace only yield null for all three functions`() {
        for (blank in listOf(null, "", "   ", "\t\n ")) {
            assertTrue("warningLines 应为空清单", warningLines(blank).isEmpty())
            assertNull("warningBannerSummary", warningBannerSummary(blank))
            assertNull("warningTooltipHtml", warningTooltipHtml(blank))
        }
    }

    // ---------- 2) 单条：逐字原样，不追加计数（硬约束） ----------

    @Test
    fun `single line banner text is returned verbatim without count suffix`() {
        val single = "预览未完整还原：缺少 FROM 片段"
        assertEquals(single, warningBannerSummary(single))
        assertFalse(
            "单条不得出现计数后缀：${warningBannerSummary(single)}",
            warningBannerSummary(single)!!.contains(moreItems(1)),
        )
        // 前缀模板拼进来的真实形态同样逐字（含「⚠」与尾部指引句）。
        val real = "⚠ 预览未完整还原 — 缺少 FROM 片段 可检查参数值或调整条件勾选后点「刷新」重试。"
        assertEquals(real, warningBannerSummary(real))
        assertEquals(listOf(real), warningLines(real))
    }

    // ---------- 3) 4 行：首条 + 计数后缀，条数正确 ----------

    @Test
    fun `four lines collapse to first line plus count suffix`() {
        val four = listOf(
            "嵌入字段 WmsInventory.moveTool 展平失败：父类 AbstractWmsMoveTool 不可解析",
            "嵌入字段 WmsInventory.qty 展平失败：父类 AbstractWmsInventoryQty 不可解析",
            "列名存疑: inv.moveTool.boxNo → box_no —— 嵌入列元数据缺失",
            "列名存疑: inv.qty.baseQty → base_qty —— 嵌入列元数据缺失",
        ).joinToString("\n")

        assertEquals(4, warningLines(four).size)
        val summary = warningBannerSummary(four)
        assertEquals(four.lines().first() + moreItems(4), summary)
        // 计数必须真读到 4，且后缀不是裸键名（缺键回落键名会让真机横幅显示 "panel.banner.moreItems"）。
        assertTrue("计数后缀应含条数 4：$summary", summary!!.contains("4"))
        assertFalse("bundle 键缺失（真机会显示裸键名）：$summary", summary.contains("panel.banner.moreItems"))
        // 后续各行不得漏进可见面（可见面只有首条 + 后缀）。
        assertFalse("第二行不应出现在可见文本里：$summary", summary.contains("qty"))
    }

    // ---------- 4) 只按 `\n` 切：全角「；」是散文标点，不是条目分隔 ----------

    @Test
    fun `fullwidth semicolon is not a separator only newline is`() {
        // 2026-12-04 决策：`mergePreviewWarnings` 用「；」合并多来源，但合并后边界已丢失，
        // 而中文技术文案里「；」本身就是常见标点——按它切等于猜，猜错会让用户看到一条
        // 并不存在的「第 2 条」（既有 WarningVisibilityTest 的一句散文就踩过这个坑）。
        val merged = "基线告警；XML 错误A"
        assertEquals(listOf(merged), warningLines(merged))
        assertEquals("只有一条时逐字原样（不摘要）：$merged", merged, warningBannerSummary(merged))

        // 混合：只有 `\n` 生效 → 2 条，第二条内部保留它自己的「；」。
        val mixed = "降级原因\n列名存疑A；列名存疑B"
        assertEquals(listOf("降级原因", "列名存疑A；列名存疑B"), warningLines(mixed))
        assertEquals(2, warningLines(mixed).size)
        assertEquals("降级原因" + moreItems(2), warningBannerSummary(mixed))
        assertEquals("<html>降级原因<br>列名存疑A；列名存疑B</html>", warningTooltipHtml(mixed))
    }

    // ---------- 5) HTML 转义（纯文本版不受影响） ----------

    @Test
    fun `tooltip html escapes angle brackets and ampersand while plain text stays raw`() {
        val first = "列名存疑: a & b <T> → c"
        val second = "第二条 x > y"
        val text = "$first\n$second"

        val html = warningTooltipHtml(text)!!
        assertTrue("应包成 HTML：$html", html.startsWith("<html>") && html.endsWith("</html>"))
        // 取包壳内部逐条断言：`&` 先转义、`<`/`>` 后转义（顺序反了会得到 &amp;lt; 这种二次转义）。
        val body = html.removePrefix("<html>").removeSuffix("</html>")
        assertEquals("列名存疑: a &amp; b &lt;T&gt; → c<br>第二条 x &gt; y", body)
        assertTrue("换行必须落成 <br>：$html", html.contains("<br>"))
        assertFalse("原文 `\\n` 不得残留（会与 <br> 重复出空行）：$html", body.contains("\n"))

        // 纯文本侧不受转义影响：单条逐字原样，多条的可见首条也保持原文（Swing 单行 label 不解析 HTML）。
        assertEquals(first, warningBannerSummary(first))
        assertTrue("纯文本版不应被转义：${warningBannerSummary(text)}", warningBannerSummary(text)!!.startsWith(first))
        assertEquals(listOf(first, second), warningLines(text))
    }

    // ---------- 6) 空行被过滤，计数不含空项 ----------

    @Test
    fun `blank lines are filtered out and not counted`() {
        val text = "第一行\n\n第二行\n   \n\t\n第三行\n"
        assertEquals(listOf("第一行", "第二行", "第三行"), warningLines(text))
        assertEquals("第一行" + moreItems(3), warningBannerSummary(text))
        assertEquals("<html>第一行<br>第二行<br>第三行</html>", warningTooltipHtml(text))
        // 只有空行包围的实质单条：仍算 1 条 → 逐字原样（不追加「共 1 条」）。
        assertEquals("只有一条\n\n   ", warningBannerSummary("只有一条\n\n   "))
    }
}
