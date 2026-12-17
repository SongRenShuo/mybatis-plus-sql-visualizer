package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.ConditionToggle;
import cn.song.mybatisplus.visualizer.model.ConditionView;
import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlPreviewModel;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.sql.MySqlDialect;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.OnePixelSplitter;
import java.awt.Container;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * D324（T-ConditionRowWidthBudget）：**带值输入框**的条件行在窄视口下不得撑出横向滚动条。
 *
 * <p>本文件是 D324 唯一用例落点，不改既有测试。</p>
 *
 * <p>装置口径（照抄 {@code SqlPreviewPanelFixedScopeTest}）：{@code setSize → doLayout → proportion →
 * doLayout → 左栏 doLayout} 之后才 {@code showResult}。少了这三步，构建期 {@code viewport.width}
 * 仍是 0，预算只能走兜底——测到的就不是视口口径下的预算。</p>
 */
public class SqlPreviewPanelConditionRowWidthTest extends BasePlatformTestCase {

    /** 216px @ Dialog bold 12 —— 足够长到撞上 500px 分栏（视口 250）的预算上限。 */
    private static final String FULL_LABEL = "station_id is not null and station_id = ? and status = 1";

    /**
     * 正：500px 分栏（视口 250）+ 带值输入框的**长标签**条件行 ⇒ 行 preferred 宽 ≤ 视口。
     *
     * <p>标签用 216px 的长文案（不是 76px 的短文案）：短文案永远撞不到预算上限，
     * 用例就退回成「测常量」（旧 {@code viewport - 56} 下短文案恰好 249 ≤ 250，是绿的红线盲区）。</p>
     */
    public void testValueFieldConditionRowFitsViewportAt500PxSplit() {
        SqlPreviewPanel panel = new SqlPreviewPanel(getProject());
        OnePixelSplitter split = panel.splitPaneForTest();
        assertNotNull(split);
        split.setSize(500, 160);
        split.doLayout();
        split.setProportion(0.5f);
        split.doLayout();
        ((JBScrollPane) split.getFirstComponent()).doLayout();

        SqlPreviewPanelResultViewKt.showResult(panel, conditionResult());
        JBScrollPane scroll = (JBScrollPane) split.getFirstComponent();
        java.awt.Rectangle viewportBounds = scroll.getViewport().getBounds();
        split.doLayout();
        layoutTree(scroll);
        // 真实链路：首帧构建期视口可能未布局，视口尺寸落地后由防抖重排按实测预算重算标签
        panel.relabelParamLabels();

        Container condRow = panel.conditionCheckboxForTest(0).getParent();
        int rowPref = condRow.getPreferredSize().width;
        assertTrue(
                "500px 分栏下条件行不应撑出横向滚动条（rowPref=" + rowPref + ", viewport=" + viewportBounds.width + "）",
                rowPref <= viewportBounds.width);
        javax.swing.JCheckBox checkBox = panel.conditionCheckboxForTest(0);
        assertTrue("标签应有可读文本", checkBox.getText() != null && !checkBox.getText().isEmpty());
        SqlPreviewPanelSqlViewKt.clear(panel);
    }

    /**
     * 正：同样形态在 800px 分栏（视口 400）下标签**不被截断**——证明预算没被整体改小。
     *
     * <p>断言「复选框文本 == 完整标签」而非「不含省略号」：{@code ellipsize} 中段省略用的是单字符 {@code …}，
     * 它可能落在一对 surrogate 之间断言不到全貌，直接比字符串全文最实。</p>
     */
    public void testValueFieldConditionRowNotTruncatedAt800PxSplit() {
        SqlPreviewPanel panel = new SqlPreviewPanel(getProject());
        OnePixelSplitter split = panel.splitPaneForTest();
        assertNotNull(split);
        split.setSize(800, 160);
        split.doLayout();
        split.setProportion(0.5f);
        split.doLayout();
        ((JBScrollPane) split.getFirstComponent()).doLayout();

        SqlPreviewPanelResultViewKt.showResult(panel, conditionResult());
        JBScrollPane scroll = (JBScrollPane) split.getFirstComponent();
        split.doLayout();
        layoutTree(scroll);
        panel.relabelParamLabels();

        javax.swing.JCheckBox checkBox = panel.conditionCheckboxForTest(0);
        assertEquals("800px 分栏下标签应完整可见，不得截断", FULL_LABEL, checkBox.getText());
        SqlPreviewPanelSqlViewKt.clear(panel);
    }

    /** 夹具：一条带单值输入框的动态条件，标签 216px（长到能撞上 500px 分栏的预算上限）。 */
    private PreviewResult conditionResult() {
        ConditionView view = new ConditionView(
                "c0", FULL_LABEL, "StringUtils.isNotBlank(param1)", true,
                "param1", List.of("param1"));
        TableInfo table = new TableInfo(
                "DeviceInfoEntity",
                "car_device_info",
                List.of(
                        new ColumnInfo("id", "id", true, false, "java.lang.Long", null, null, null, true, true, null, false, false),
                        new ColumnInfo("stationId", "station_id", false, false, "java.lang.Long", null, null, null, true, true, null, false, false),
                        new ColumnInfo("name", "name", false, false, "java.lang.String", null, null, null, true, true, null, false, false)));
        SelectStatement stmt = new SelectStatement(
                table,
                List.of(new ColumnRef(null, "id", null, null, null), new ColumnRef(null, "station_id", null, null, null),
                        new ColumnRef(null, "name", null, null, null)),
                null, List.of(), false,
                List.of(new Condition.Simple(
                        new ColumnRef(null, "station_id", null, null, null), "=", new SqlValue.Placeholder("param1"),
                        new ConditionToggle("c0", "StringUtils.isNotBlank(param1)", true, FULL_LABEL, "param1", List.of("param1")))),
                List.of(), null, List.of(), null, null, null, List.of(), List.of(), null, List.of(), null, List.of());
        SqlPreviewModel model = new SqlPreviewModel(stmt, MySqlDialect.INSTANCE, true, List.of(view));
        return new PreviewResult(
                "SELECT id, station_id, name\nFROM car_device_info",
                "SELECT id, station_id, name FROM car_device_info",
                List.of(),
                null,
                WrapperType.LAMBDA_QUERY,
                "car_device_info",
                null,
                List.of("id", "station_id", "name"),
                java.util.Map.of(),
                null,
                model,
                List.of(),
                List.of(),
                null,
                null,
                java.util.Map.of(),
                null,
                null,
                null,
                null);
    }

    /** headless 未显示组件 validate() 不布局（peer 为 null）——同步 doLayout 递归布局组件树。 */
    private void layoutTree(Container container) {
        container.doLayout();
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof Container c) layoutTree(c);
        }
    }
}
