package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A5 后续（真机 §6.11 #11-A5 体验缺口）：**选中 `databaseId` 变体后，预览 meta 行要回显是哪一个**。
 *
 * <p>缺陷现场：两个变体，选择器里挑 `[mysql]` 后**渲染正文已正确**，但 meta 行仍只写
 * {@code XML select: selectById} —— 选择生效了用户却看不出来。</p>
 *
 * <p>断言口径（两条正/反）：
 * 锚点选中变体 → meta **含** {@code [mysql]} 后缀；
 * 默认语句（{@code databaseId == null}，含显式默认锚点）→ meta **不含** 变体后缀（逐字节等于改动前）。</p>
 *
 * <p>另加一条护栏：**「按 id 取首条」旧回退路径不标变体**——那种情况用户没做过选择（调用方只传 id），
 * 标出来会被读成「在选择器里挑过 mysql」。故夹具用「文件里只有 mysql 变体」把旧回退路径逼到
 * 它的极端形态：正文确实是变体，meta 仍不标。</p>
 */
public class XmlPreviewDatabaseIdMetaTest extends BasePlatformTestCase {

    /** 默认版与 mysql 变体正文必须可区分（否则「渲染了变体」的断言恒真、无判别力）。 */
    private final String defaultSql = "select id from user where id = #{id}";
    private final String mysqlSql = "select id, name from user where id = #{id}";

    private final String mapperXml = """
            <mapper namespace="com.demo.UserMapper">
                <select id="selectById">%s</select>
                <select id="selectById" databaseId="mysql">%s</select>
            </mapper>
            """.formatted(defaultSql, mysqlSql).stripTrailing();

    /** 旧回退路径的极端形态：该 id 下**只有** mysql 变体（不传锚点时被当作首条）。 */
    private final String variantOnlyXml = """
            <mapper namespace="com.demo.UserMapper">
                <select id="selectById" databaseId="mysql">%s</select>
            </mapper>
            """.formatted(mysqlSql).stripTrailing();

    private static void waitForEdt() {
        UIUtil.dispatchAllInvocationEvents();
    }

    /** 走生产链路取「用户实际看到的 meta 行」：`showResult → updateMeta → metaLabel.text`。 */
    private String metaLineOf(cn.song.mybatisplus.visualizer.model.PreviewResult result) {
        SqlPreviewPanel panel = new SqlPreviewPanel(getProject());
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, result);
            waitForEdt();
            panel.applyMetaTruncationForTest();
            waitForEdt();
            return panel.metaLabelForTest();
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel);
        }
    }

    /** 正向：选择器里挑 `[mysql]` → meta 行回显变体名。 */
    public void test选中mysql变体_meta行回显databaseId() {
        cn.song.mybatisplus.visualizer.model.PreviewResult preview = XmlPreviewService.INSTANCE.preview(
                mapperXml, "selectById", getProject(),
                null, null, new XmlStatementAnchor("selectById", "mysql"));
        assertEquals("模型应带上锚点选中的变体名", "mysql", preview.getXmlModel().getVariantDatabaseId());
        String meta = metaLineOf(preview);
        assertTrue("meta 行应回显变体：" + meta, meta.contains("XML select: selectById [mysql]"));
    }

    /** 反向：默认语句（锚点 databaseId == null）→ 不加任何标记。 */
    public void test默认语句_meta行不标变体() {
        cn.song.mybatisplus.visualizer.model.PreviewResult preview = XmlPreviewService.INSTANCE.preview(
                mapperXml, "selectById", getProject(),
                null, null, new XmlStatementAnchor("selectById", null));
        assertNull("默认语句无变体名", preview.getXmlModel().getVariantDatabaseId());
        String meta = metaLineOf(preview);
        assertTrue("meta 行应仍写语句 id：" + meta, meta.contains("XML select: selectById"));
        assertFalse("默认语句不得标变体：" + meta, meta.contains("[mysql]"));
    }

    /**
     * 护栏：不传锚点（只传 id 的旧调用）→ 即使按 id 取首条取到的正是 mysql 变体，也**不标**变体名
     * （用户没做过选择）。
     */
    public void test按id首条回退_不标变体() {
        cn.song.mybatisplus.visualizer.model.PreviewResult preview =
                XmlPreviewService.INSTANCE.preview(variantOnlyXml, "selectById", getProject());
        assertTrue("前提：旧回退路径确实渲染了变体正文：" + preview.getSql(), preview.getSql().contains("name"));
        assertNull("旧回退路径不得给变体名", preview.getXmlModel().getVariantDatabaseId());
        String meta = metaLineOf(preview);
        assertTrue("meta 行应仍写语句 id：" + meta, meta.contains("XML select: selectById"));
        assertFalse("旧回退路径不得标变体：" + meta, meta.contains("[mysql]"));
    }
}
