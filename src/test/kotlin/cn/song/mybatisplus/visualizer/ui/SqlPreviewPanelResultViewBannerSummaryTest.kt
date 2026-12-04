package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-PreviewWarnBannerSummary2：多行警示在单行横幅上的摘要化 + 分行 tooltip。
 *
 * 被测函数都在 `SqlPreviewPanelResultView.kt` 顶层、**不碰 IDE 环境**（只有读
 * `MpSqlVisualizerBundle` 的几处，测试环境未注册 settings service 时 bundle 兜底简体中文），
 * 故用普通 JUnit4，不继承 Heavy/LightPlatformTestCase——与同包
 * [SqlPreviewPanelResultViewWarningsTest] 同风格。
 *
 * **本类守的是 2026-12-04 验收实测出来的真实缺陷**（上一版 `T-PreviewWarnBannerSummary` 的核心
 * 目的没达成）：真实 warning 4 行、长度 206/203/70/69 字符，套上模板后首行 222 字符 ≈ 2400px，
 * 而横幅 `JBLabel` 可见宽度只有 600–800px——上一版把「（共 4 条，点击查看全部）」拼在首条**之后**，
 * 落在第 220 字符处，**用户永远看不到**。故现在：
 *  - 条数**前置**（紧跟「⚠ 预览未完整还原」前缀）——见用例 1 的 30 字符护栏；
 *  - 首条**截断**到 [BANNER_FIRST_LINE_MAX_CHARS] 字 + `…`——见用例 2；
 *  - 单条场景**逐字不变**（绝大多数场景只出一条警示，视觉零变化是硬约束）——见用例 3；
 *  - tooltip 仍是**完整全文**分行（不受截断影响）——见用例 4。
 *
 * 断言走生产函数 [warningBannerText] / [warningTooltipSource]，不在测试里复述模板拼接：
 * 复述一遍再断言，复述自洽不等于生产拼接正确。
 */
class SqlPreviewPanelResultViewBannerSummaryTest {

    /** 贴近实测的 4 行 warning（首条 200+ 字符，与真机取证同形）。 */
    private val fourLines = listOf(
        "嵌入字段 WmsInventory.moveTool（类型 com.vtradex.wms.server.model.inventory.WmsInventoryMoveTool）" +
            "展平失败：父类 AbstractWmsMoveTool 不可解析（模块 wms-server 未加入依赖，或该类在本次索引范围内不可见）",
        "嵌入字段 WmsInventory.qty 展平失败：父类 AbstractWmsInventoryQty 不可解析",
        "列名存疑: inv.moveTool.boxNo → box_no —— 嵌入列元数据缺失",
        "列名存疑: inv.qty.baseQty → base_qty —— 嵌入列元数据缺失",
    ).joinToString("\n")

    // ---------- 1) 计数必须前置：缺陷的直接护栏 ----------

    @Test
    fun `multi line banner puts the count within the first 30 chars`() {
        val visible = warningBannerText(fourLines, isNote = false)!!
        val countAt = visible.indexOf("共 4 条")
        assertTrue(
            "计数必须前置（上一版落在第 220 字符处，被 600–800px 的单行横幅整段裁掉）：$visible",
            countAt in 0 until 30,
        )
        // 条数必须排在正文之前——「前置」的实质是「先于正文被看到」，不是「勉强在 30 字符内」。
        val bodyAt = visible.indexOf("嵌入字段")
        assertTrue("首条正文应在计数之后（count=$countAt body=$bodyAt）：$visible", countAt < bodyAt)
        // 首条之后的各行不得漏进可见面。
        assertFalse("第二行不应出现在可见文本里：$visible", visible.contains("qty"))
        assertFalse("bundle 键缺失（真机会显示裸键名）：$visible", visible.contains("panel.banner."))
        // 信息级分档同样前置条数（ℹ 说明（共 N 条））。
        val noteVisible = warningBannerText(fourLines, isNote = true)!!
        assertTrue("信息级横幅同样要前置条数：$noteVisible", noteVisible.indexOf("共 4 条") in 0 until 30)
    }

    // ---------- 2) 首条按字符数截断 + 省略号 ----------

    @Test
    fun `first line is truncated to the char budget with an ellipsis`() {
        val first = warningLines(fourLines).first()
        assertTrue("夹具首条应超过预算（否则本用例测不到截断）：${first.length}", first.length > BANNER_FIRST_LINE_MAX_CHARS)

        val body = warningBannerText(fourLines, isNote = false)!!.substringAfter("— ")
        val ellipsisAt = body.indexOf('…')
        assertTrue("截断后必须带省略号：$body", ellipsisAt >= 0)
        assertTrue(
            "截断点不得超过 $BANNER_FIRST_LINE_MAX_CHARS 字（实际 $ellipsisAt）：$body",
            ellipsisAt <= BANNER_FIRST_LINE_MAX_CHARS,
        )
        assertTrue("截断后仍应保留首条开头：$body", body.startsWith("嵌入字段 WmsInventory.moveTool"))
        // 被截掉的尾部不得残留（它在首条第 60 字之后，正常永远到不了可见面）。
        assertFalse("被截断的尾部不得出现在横幅里：$body", body.contains("模块 wms-server"))
        // 尾部指引句按设计保留（跟在省略号后面，可接受）。
        assertTrue("指引句应保留：$body", body.contains("可检查参数值或调整条件勾选后点「刷新」重试。"))

        // 首条本身不超预算时不得平白加省略号（避免「短警示也带 …」的视觉噪声）。
        val shortMulti = "降级原因A\n降级原因B"
        val shortVisible = warningBannerText(shortMulti, isNote = false)!!
        assertFalse("首条未超预算不应出现省略号：$shortVisible", shortVisible.contains("…"))
        assertTrue("短首条应完整出现：$shortVisible", shortVisible.contains("降级原因A"))
    }

    // ---------- 3) 单条：逐字不变（硬约束，绝大多数场景） ----------

    @Test
    fun `single line banner text is verbatim and never carries a count`() {
        val single = "预览未完整还原：缺少 FROM 片段"
        assertEquals(
            "单条必须走原模板 + 原文直出",
            MpSqlVisualizerBundle.message("panel.banner.renderFailed", single),
            warningBannerText(single, isNote = false),
        )
        assertFalse("单条不得出现计数：${warningBannerText(single, false)}", warningBannerText(single, false)!!.contains("共 1 条"))
        // 摘要函数对单条同样原样返回（含尾部空白包裹的形态）。
        assertEquals(single, warningBannerSummary(single))
        assertEquals(listOf(single), warningLines(single))
        // 模板已套好的真实形态：再走一次仍是它自己（逐字，不二次包裹）。
        val real = "⚠ 预览未完整还原 — 缺少 FROM 片段 可检查参数值或调整条件勾选后点「刷新」重试。"
        assertEquals(listOf(real), warningLines(real))
        assertEquals(real, warningBannerSummary(real))
        // 信息级单条：ℹ 原模板，逐字。
        assertEquals(
            MpSqlVisualizerBundle.message("panel.banner.renderNote", single),
            warningBannerText(single, isNote = true),
        )
    }

    // ---------- 4) tooltip：仍是完整全文分行（截断只作用于可见面） ----------

    @Test
    fun `tooltip keeps every line in full even when the banner truncates`() {
        val html = warningTooltipHtml(warningTooltipSource(fourLines, isNote = false))!!
        assertTrue("应包成 HTML：$html", html.startsWith("<html>") && html.endsWith("</html>"))
        // 4 行 → 3 个 <br>
        assertEquals("每条一行、不重复空行：$html", 3, Regex("<br>").findAll(html).count())
        // 被可见面截掉的尾部，tooltip 必须仍有（否则用户彻底看不到）。
        assertTrue("tooltip 必须保留被截断的首条尾部：$html", html.contains("模块 wms-server"))
        assertTrue("tooltip 必须保留第二条：$html", html.contains("AbstractWmsInventoryQty"))
        assertTrue("tooltip 必须保留末条：$html", html.contains("inv.qty.baseQty → base_qty"))
        // 前缀与指引句各就各位（单条模板），不重复堆叠。
        assertEquals(1, Regex("预览未完整还原").findAll(html).count())
        assertEquals(1, Regex("可检查参数值").findAll(html).count())
        assertNull("无警示时不得产出 tooltip", warningTooltipHtml(warningTooltipSource(null, isNote = false)))
    }

    // ---------- 5) 空输入不产生空横幅 ----------

    @Test
    fun `null blank and whitespace only yield null for all functions`() {
        for (blank in listOf(null, "", "   ", "\t\n ")) {
            assertTrue("warningLines 应为空清单", warningLines(blank).isEmpty())
            assertNull("warningBannerSummary", warningBannerSummary(blank))
            assertNull("warningBannerText", warningBannerText(blank, isNote = false))
            assertNull("warningTooltipSource", warningTooltipSource(blank, isNote = false))
            assertNull("warningTooltipHtml", warningTooltipHtml(blank))
        }
    }

    // ---------- 6) 只按 `\n` 切：全角「；」是散文标点，不是条目分隔 ----------

    @Test
    fun `fullwidth semicolon is not a separator only newline is`() {
        // 2026-12-04 决策：`mergePreviewWarnings` 用「；」合并多来源，但合并后边界已丢失，
        // 而中文技术文案里「；」本身就是常见标点——按它切等于猜，猜错会让用户看到一条
        // 并不存在的「第 2 条」（既有 WarningVisibilityTest 的一句散文就踩过这个坑）。
        val merged = "基线告警；XML 错误A"
        assertEquals(listOf(merged), warningLines(merged))
        assertEquals("只有一条时逐字原样（不摘要）：$merged", merged, warningBannerSummary(merged))
        assertFalse("单条不得出现计数：$merged", warningBannerText(merged, false)!!.contains("共 1 条"))

        // 混合：只有 `\n` 生效 → 2 条，第二条内部保留它自己的「；」。
        val mixed = "降级原因\n列名存疑A；列名存疑B"
        assertEquals(listOf("降级原因", "列名存疑A；列名存疑B"), warningLines(mixed))
        assertEquals(2, warningLines(mixed).size)
        assertEquals("降级原因", warningBannerSummary(mixed))
        assertTrue("2 条 → 计数前置：${warningBannerText(mixed, false)}", warningBannerText(mixed, false)!!.contains("共 2 条"))
        val mixedHtml = warningTooltipHtml(warningTooltipSource(mixed, false))!!
        assertTrue("两条按 <br> 分行、第二条的「；」保留：$mixedHtml", mixedHtml.contains("降级原因<br>列名存疑A；列名存疑B"))
    }

    // ---------- 7) HTML 转义（纯文本可见面不受影响） ----------

    @Test
    fun `tooltip html escapes angle brackets and ampersand while plain text stays raw`() {
        val first = "列名存疑: a & b <T> → c"
        val second = "第二条 x > y"
        val text = "$first\n$second"

        val html = warningTooltipHtml(warningTooltipSource(text, isNote = false))!!
        assertTrue("应包成 HTML：$html", html.startsWith("<html>") && html.endsWith("</html>"))
        // 取包壳内部逐条断言：`&` 先转义、`<`/`>` 后转义（顺序反了会得到 &amp;lt; 这种二次转义）。
        val body = html.removePrefix("<html>").removeSuffix("</html>")
        assertEquals("⚠ 预览未完整还原 — 列名存疑: a &amp; b &lt;T&gt; → c<br>第二条 x &gt; y 可检查参数值或调整条件勾选后点「刷新」重试。", body)
        assertTrue("换行必须落成 <br>：$html", html.contains("<br>"))
        assertFalse("原文 `\\n` 不得残留（会与 <br> 重复出空行）：$body", body.contains("\n"))

        // 纯文本可见面不受转义影响（Swing 单行 label 不解析 HTML）。
        assertEquals(first, warningBannerSummary(first))
        assertTrue("纯文本版不应被转义：${warningBannerText(text, false)}", warningBannerText(text, false)!!.contains(first))
        assertEquals(listOf(first, second), warningLines(text))
    }

    // ---------- 8) 空行被过滤，计数不含空项 ----------

    @Test
    fun `blank lines are filtered out and not counted`() {
        val text = "第一行\n\n第二行\n   \n\t\n第三行\n"
        assertEquals(listOf("第一行", "第二行", "第三行"), warningLines(text))
        assertTrue("计数应为 3：${warningBannerText(text, false)}", warningBannerText(text, false)!!.contains("共 3 条"))
        val html = warningTooltipHtml(warningTooltipSource(text, false))!!
        assertTrue("空行不得在 tooltip 里留出空行：$html", html.contains("第一行<br>第二行<br>第三行"))
        // 3 条 + 1 个 <br> 由原文**尾随换行**造成：模板的指引句被换行推到自己一行（改动前既有行为，
        // 只影响 tooltip 排版、不影响可见横幅，也不在本券范围内）。这里断言真实形态，避免假绿。
        assertEquals("3 条 + 尾随换行 → 3 个 <br>：$html", 3, Regex("<br>").findAll(html).count())
        assertTrue("指引句仍完整在场：$html", html.contains("可检查参数值或调整条件勾选后点「刷新」重试。"))
        // 只有空行包围的实质单条：仍算 1 条 → 逐字原样（不追加「共 1 条」）。
        assertEquals("只有一条\n\n   ", warningBannerSummary("只有一条\n\n   "))
        assertFalse("实质单条不得出现计数", warningBannerText("只有一条\n\n   ", false)!!.contains("共 1 条"))
    }
}
