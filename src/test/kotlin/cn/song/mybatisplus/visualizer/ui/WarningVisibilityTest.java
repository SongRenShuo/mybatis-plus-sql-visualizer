package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.ui.standalone.SqlStandalonePreviewPanel;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import java.util.List;
import javax.swing.KeyStroke;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 空态提示与错误信息可见性测试（T-StandaloneHintAndWarning）。
 *
 * <p>覆盖 2026-11-18 两条用户报障的**可测面**：
 * 1. 工作台空态提示不再沿用「选中代码按 Alt+Shift+Q」那套编辑器语义（{@code emptyHint} 覆盖生效）；
 * 2. 警告横幅的 tooltip 是**完整文案**（横幅正文单行必被裁，此前调用点漏传第三参 → tooltip 恒 null；
 * T-PreviewWarnBannerSummary 起改为分行 HTML，可见面改为「首段 + 共 N 条」摘要）；
 * 3. 工作台把 Alt+Shift+Q 接管为「解析预览」（键位定义正确）。</p>
 *
 * <p>真机键盘事件与 tooltip 显示时机不在本类断言范围（not run，交 GUI 验收）。</p>
 *
 * <p>k2j 移植注：{@code SqlPreviewPanel(project, emptyHint = …)} 具名实参改 2 参位置构造；
 * {@code PreviewResult} 具名实参改 20 参位置构造；{@code panel.showResult(...)} 改走
 * {@link SqlPreviewPanelResultViewKt#showResult}；{@code panel.clear()} 改走
 * {@link SqlPreviewPanelSqlViewKt#clear} 门面；{@code KeyboardShortcut.firstKeyStroke} 改
 * {@code getFirstKeyStroke()}。</p>
 */
public class WarningVisibilityTest extends BasePlatformTestCase {

    private static void waitForEdt() {
        UIUtil.dispatchAllInvocationEvents();
    }

    /** 1a：显式传入的 emptyHint 覆盖默认键文案（工作台依赖这条）。 */
    public void testEmptyHintOverrideWins() {
        SqlPreviewPanel panel = new SqlPreviewPanel(getProject(), "工作台专用提示");
        try {
            assertEquals("工作台专用提示", panel.previewEmptyHintForTest());
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel);
            panel.dispose();
        }
    }

    /** 1b：不传时沿用既有键（弹窗/编辑器链行为零变化）。 */
    public void testEmptyHintDefaultsToBundle() {
        SqlPreviewPanel panel = new SqlPreviewPanel(getProject());
        try {
            assertEquals(
                    MpSqlVisualizerBundle.message("panel.preview.emptyHint"),
                    panel.previewEmptyHintForTest());
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel);
            panel.dispose();
        }
    }

    /**
     * 2：横幅正文被裁时，tooltip 必须是完整 warning。
     *
     * <p>T-PreviewWarnBannerSummary 起两条不变量按设计变了：
     * tooltip 由「纯文本同串」改为**分行 HTML**（{@code <br>} 逐条 + {@code &}/{@code <}/{@code >} 转义）；
     * 可见正文由「整串」改为「首段 + 共 N 条」摘要（单行 JLabel 放不下多段）。</p>
     *
     * <p>故这里断言的仍是本类原意——**tooltip 不丢内容**（每段都在、原文 {@code <}/{@code >} 已转义），
     * 并新增「可见面只剩首段 + 计数」这条摘要契约。</p>
     */
    public void testBannerTooltipCarriesFullWarning() {
        String firstSegment = "找不到 <include refid=\"userColumns\"> 对应的 <sql> 片段（原文不保留，语句内容可能不完整）";
        String secondSegment = "请检查该 mapper 文件是否包含同名 <sql id=\"userColumns\"> 定义，或该片段是否被拆到了另一个文件里。";
        String longWarning = firstSegment + "\n" + secondSegment;
        SqlPreviewPanel panel = new SqlPreviewPanel(getProject());
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, new PreviewResult(
                    "SELECT 1",
                    "SELECT 1",
                    List.of(),
                    null,
                    null,
                    null,
                    longWarning,
                    List.of(),
                    java.util.Map.of(),
                    null,
                    null,
                    List.of(),
                    List.of(),
                    null,
                    null,
                    java.util.Map.of(),
                    null,
                    null,
                    null,
                    null));
            waitForEdt();
            String tooltip = panel.degradationBannerForTest().tooltipTextForTest();
            assertNotNull("警告横幅必须有 tooltip（否则正文被裁后用户无路可看全文）", tooltip);
            assertTrue("tooltip 必须是 HTML（分行 + 转义）：" + tooltip, tooltip.startsWith("<html>"));
            assertTrue("tooltip 必须以 </html> 收尾：" + tooltip, tooltip.endsWith("</html>"));
            // 分段内容逐段核对：`\n` 被切成两条 → `<br>` 分行，`<`/`>` 转义后原字面量不再出现。
            assertTrue(
                    "首段正文不得丢（`<`/`>` 应转义为实体）：" + tooltip,
                    tooltip.contains("找不到 &lt;include refid=\"userColumns\"&gt; 对应的 &lt;sql&gt; 片段"));
            assertTrue(
                    "第二段正文不得丢（`<`/`>` 应转义为实体）：" + tooltip,
                    tooltip.contains("请检查该 mapper 文件是否包含同名 &lt;sql id=\"userColumns\"&gt; 定义"));
            assertTrue("两条之间必须 <br> 分行：" + tooltip, tooltip.contains("<br>"));
            assertFalse("原文 `<include` 不得裸进 HTML（会被渲染吞掉）：" + tooltip, tooltip.contains("<include"));
            // 可见面：单行控件放不下两段 → 「共 2 条」**前置** + 首段（T-PreviewWarnBannerSummary2）。
            String visible = panel.degradationBannerForTest().textForTest();
            assertEquals(
                    "可见正文应为多行摘要（条数前置 + 首条）",
                    SqlPreviewPanelResultViewKt.warningBannerText(longWarning, false),
                    visible);
            int countAt = visible.indexOf("共 2 条");
            assertTrue(
                    "条数必须前置（尾部后缀会被 600–800px 的单行横幅裁掉）：" + visible,
                    countAt >= 0 && countAt < 30);
            assertTrue(
                    "条数必须排在正文之前：" + visible,
                    countAt < visible.indexOf(firstSegment.substring(0, 12)));
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel);
            panel.dispose();
        }
    }

    /** 3：工作台重新解析键位 = Alt+Shift+Q（非 mac；mac 走 meta shift Q）。 */
    public void testReparseShortcutIsAltShiftQ() {
        com.intellij.openapi.actionSystem.Shortcut[] shortcuts = SqlStandalonePreviewPanel.reparseShortcuts();
        assertEquals(1, shortcuts.length);
        KeyStroke keyStroke = ((com.intellij.openapi.actionSystem.KeyboardShortcut) shortcuts[0]).getFirstKeyStroke();
        KeyStroke expected = com.intellij.openapi.util.SystemInfo.isMac
                ? KeyStroke.getKeyStroke("meta shift Q")
                : KeyStroke.getKeyStroke("alt shift Q");
        assertEquals("重新解析键位必须与 plugin.xml 的 ConvertToSql 同源", expected, keyStroke);
    }
}
