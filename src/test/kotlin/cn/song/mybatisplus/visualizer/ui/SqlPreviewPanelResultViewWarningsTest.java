package cn.song.mybatisplus.visualizer.ui;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * {@code mergePreviewWarnings}：预览面板警示行的唯一合并入口（{@code updateMeta} 里
 * {@code currentWarning = mergePreviewWarnings(result.warning, ...)}）。
 *
 * <p>纯函数、不碰 IDE 环境，故用普通 JUnit（不继承 Heavy/LightPlatformTestCase）。
 * 覆盖合并语义：空白过滤、全角分号连接、initial 置顶、去重，以及现状钉住的换行行为。</p>
 */
public class SqlPreviewPanelResultViewWarningsTest {

    // 1) 无基线、无本轮告警 → 无警示行（调用方据此隐藏 "   ⚠ " 前缀）。
    @Test
    public void testNullInitialWithEmptyCurrentYieldsNoWarning() {
        assertNull(SqlPreviewPanelResultViewKt.mergePreviewWarnings(null, java.util.List.of()));
    }

    // 2) 纯空白基线等同于「没有基线」，不能拼出一条只有空格的警示行。
    @Test
    public void testBlankInitialWithEmptyCurrentYieldsNoWarning() {
        assertNull(SqlPreviewPanelResultViewKt.mergePreviewWarnings("   ", java.util.List.of()));
        assertNull(SqlPreviewPanelResultViewKt.mergePreviewWarnings("\t\n ", java.util.List.of()));
    }

    // 3) 只有基线告警时原样透传，不额外加分隔符、不裁剪内容。
    @Test
    public void testNonBlankInitialWithEmptyCurrentIsReturnedVerbatim() {
        String baseline = "预览未完整还原：缺少 FROM 片段";
        assertEquals(baseline, SqlPreviewPanelResultViewKt.mergePreviewWarnings(baseline, java.util.List.of()));
    }

    // 4) 多来源合并用全角「；」，且 initial 固定排在最前（基线告警优先于本轮 XML 错误）。
    @Test
    public void testMultipleSourcesJoinedByFullwidthSemicolonWithInitialFirst() {
        String merged = SqlPreviewPanelResultViewKt.mergePreviewWarnings(
                "基线告警",
                java.util.List.of("XML 错误A", "XML 错误B"));
        assertEquals("基线告警；XML 错误A；XML 错误B", merged);
        assertEquals(2, merged.chars().filter(c -> c == '；').count());
    }

    // 5) 去重：initial 与 current 撞串只留一份；current 内部重复项也收敛成一份。
    @Test
    public void testDuplicatesAcrossAndWithinSourcesCollapseToOneEntry() {
        String merged = SqlPreviewPanelResultViewKt.mergePreviewWarnings(
                "重复告警",
                java.util.List.of("重复告警", "另一条", "另一条"));
        assertEquals("重复告警；另一条", merged);
    }

    // 6) current 里的空白项（""、"  "）被过滤，不产生空的「；；」分段。
    @Test
    public void testBlankEntriesInCurrentAreFilteredOut() {
        assertEquals("真告警", SqlPreviewPanelResultViewKt.mergePreviewWarnings(null, java.util.List.of("", "  ", "真告警")));
        assertEquals("基线告警；真告警",
                SqlPreviewPanelResultViewKt.mergePreviewWarnings("基线告警", java.util.List.of("", "真告警", "  ")));
        // 全是空白项时退化为「无警示行」，而不是空串。
        assertNull(SqlPreviewPanelResultViewKt.mergePreviewWarnings(null, java.util.List.of("", "  ")));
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
    public void testInitialContainingNewlineKeepsItVerbatimAsOfToday() {
        String baseline = "第 1 行告警\n第 2 行告警";
        String merged = SqlPreviewPanelResultViewKt.mergePreviewWarnings(baseline, java.util.List.of());
        assertEquals(baseline, merged);
        assertTrue("换行必须保留：" + merged, merged.contains("\n"));
        // 也不因换行被拆成两条用「；」连接。
        assertEquals(1, merged.chars().filter(c -> c == '\n').count());
        assertTrue("换行不得被替换为分隔符：" + merged, !merged.contains("；"));
    }
}
