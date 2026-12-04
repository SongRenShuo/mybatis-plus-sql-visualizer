package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.ui.standalone.SqlStandalonePreviewPanel
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import javax.swing.KeyStroke

/**
 * 空态提示与错误信息可见性测试（T-StandaloneHintAndWarning）。
 *
 * 覆盖 2026-11-18 两条用户报障的**可测面**：
 *  1. 工作台空态提示不再沿用「选中代码按 Alt+Shift+Q」那套编辑器语义（`emptyHint` 覆盖生效）；
 *  2. 警告横幅的 tooltip 是**完整文案**（横幅正文单行必被裁，此前调用点漏传第三参 → tooltip 恒 null；
 *     T-PreviewWarnBannerSummary 起改为分行 HTML，可见面改为「首段 + 共 N 条」摘要）；
 *  3. 工作台把 Alt+Shift+Q 接管为「解析预览」（键位定义正确）。
 *
 * 真机键盘事件与 tooltip 显示时机不在本类断言范围（not run，交 GUI 验收）。
 */
class WarningVisibilityTest : BasePlatformTestCase() {

    private fun waitForEdt() = UIUtil.dispatchAllInvocationEvents()

    /** 1a：显式传入的 emptyHint 覆盖默认键文案（工作台依赖这条）。 */
    fun testEmptyHintOverrideWins() {
        val panel = SqlPreviewPanel(project, emptyHint = "工作台专用提示")
        try {
            assertEquals("工作台专用提示", panel.previewEmptyHintForTest())
        } finally {
            panel.clear()
            panel.dispose()
        }
    }

    /** 1b：不传时沿用既有键（弹窗/编辑器链行为零变化）。 */
    fun testEmptyHintDefaultsToBundle() {
        val panel = SqlPreviewPanel(project)
        try {
            assertEquals(
                MpSqlVisualizerBundle.message("panel.preview.emptyHint"),
                panel.previewEmptyHintForTest(),
            )
        } finally {
            panel.clear()
            panel.dispose()
        }
    }

    /**
     * 2：横幅正文被裁时，tooltip 必须是完整 warning。
     *
     * T-PreviewWarnBannerSummary 起两条不变量按设计变了：
     *  - tooltip 由「纯文本同串」改为**分行 HTML**（`<br>` 逐条 + `&`/`<`/`>` 转义）；
     *  - 可见正文由「整串」改为「首段 + 共 N 条」摘要（单行 JLabel 放不下多段）。
     *
     * 故这里断言的仍是本类原意——**tooltip 不丢内容**（每段都在、原文 `<`/`>` 已转义），
     * 并新增「可见面只剩首段 + 计数」这条摘要契约。
     */
    fun testBannerTooltipCarriesFullWarning() {
        val firstSegment = "找不到 <include refid=\"userColumns\"> 对应的 <sql> 片段（原文不保留，语句内容可能不完整）"
        val secondSegment = "请检查该 mapper 文件是否包含同名 <sql id=\"userColumns\"> 定义，或该片段是否被拆到了另一个文件里。"
        val longWarning = "$firstSegment\n$secondSegment"
        val panel = SqlPreviewPanel(project)
        try {
            panel.showResult(
                PreviewResult(
                    sql = "SELECT 1",
                    compactSql = "SELECT 1",
                    unresolvedParams = emptyList(),
                    paramTable = null,
                    wrapperType = null,
                    tableName = null,
                    warning = longWarning,
                ),
            )
            waitForEdt()
            val tooltip = panel.degradationBannerForTest().tooltipTextForTest()
            assertNotNull("警告横幅必须有 tooltip（否则正文被裁后用户无路可看全文）", tooltip)
            assertTrue("tooltip 必须是 HTML（分行 + 转义）：$tooltip", tooltip!!.startsWith("<html>"))
            assertTrue("tooltip 必须以 </html> 收尾：$tooltip", tooltip.endsWith("</html>"))
            // 分段内容逐段核对：`\n` 被切成两条 → `<br>` 分行，`<`/`>` 转义后原字面量不再出现。
            assertTrue(
                "首段正文不得丢（`<`/`>` 应转义为实体）：$tooltip",
                tooltip.contains("找不到 &lt;include refid=\"userColumns\"&gt; 对应的 &lt;sql&gt; 片段"),
            )
            assertTrue(
                "第二段正文不得丢（`<`/`>` 应转义为实体）：$tooltip",
                tooltip.contains("请检查该 mapper 文件是否包含同名 &lt;sql id=\"userColumns\"&gt; 定义"),
            )
            assertTrue("两条之间必须 <br> 分行：$tooltip", tooltip.contains("<br>"))
            assertFalse("原文 `<include` 不得裸进 HTML（会被渲染吞掉）：$tooltip", tooltip.contains("<include"))
            // 可见面：单行控件放不下两段 → 「共 2 条」**前置** + 首段（T-PreviewWarnBannerSummary2）。
            val visible = panel.degradationBannerForTest().textForTest()
            assertEquals(
                "可见正文应为多行摘要（条数前置 + 首条）",
                warningBannerText(longWarning, isNote = false),
                visible,
            )
            val countAt = visible.indexOf("共 2 条")
            assertTrue(
                "条数必须前置（尾部后缀会被 600–800px 的单行横幅裁掉）：$visible",
                countAt in 0 until 30,
            )
            assertTrue(
                "条数必须排在正文之前：$visible",
                countAt < visible.indexOf(firstSegment.take(12)),
            )
        } finally {
            panel.clear()
            panel.dispose()
        }
    }

    /** 3：工作台重新解析键位 = Alt+Shift+Q（非 mac；mac 走 meta shift Q）。 */
    fun testReparseShortcutIsAltShiftQ() {
        val shortcuts = SqlStandalonePreviewPanel.reparseShortcuts()
        assertEquals(1, shortcuts.size)
        val keyStroke = (shortcuts[0] as com.intellij.openapi.actionSystem.KeyboardShortcut).firstKeyStroke
        val expected = if (com.intellij.openapi.util.SystemInfo.isMac) {
            KeyStroke.getKeyStroke("meta shift Q")
        } else {
            KeyStroke.getKeyStroke("alt shift Q")
        }
        assertEquals("重新解析键位必须与 plugin.xml 的 ConvertToSql 同源", expected, keyStroke)
    }
}
