package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.ui.gutter.XmlSqlGutterLineMarkerProvider;
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser;
import cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A5 任务 B（T-PreviewDatabaseIdAnchored）：**「选中哪个 tag 就渲染哪个 tag」**。
 *
 * <p>缺陷（源码已核实）：{@code XmlSqlGutterLineMarkerProvider.previewStatementTag} 只把
 * {@code file.text} + {@code tag.getAttributeValue("id")}（字符串）传给 {@code XmlPreviewService.preview}，
 * 服务端再 {@code statements.firstOrNull { it.id == statementId }} 重挑 ⇒ 同 id 的 {@code databaseId}
 * 变体（{@code <select id="x">} + {@code <select id="x" databaseId="mysql">}）永远渲染文档序第一条（默认版）。</p>
 *
 * <p>夹具纪律：**默认版与 mysql 变体正文必须可区分**（{@code select id from user} vs
 * {@code select id, name from user}）——正文逐字节相同的话，断言「用了变体」恒真、用例无判别力。</p>
 */
public class XmlPreviewStatementAnchorTest extends BasePlatformTestCase {

    private final String defaultSql = "select id from user where id = #{id}";
    private final String mysqlSql = "select id, name from user where id = #{id}";

    private final String mapperXml = """
            <mapper namespace="com.demo.UserMapper">
                <select id="selectById">%s</select>
                <select id="selectById" databaseId="mysql">%s</select>
            </mapper>
            """.formatted(defaultSql, mysqlSql).stripTrailing();

    /** 解析面：`databaseId` 必须被 XmlMapperParser 带出来。 */
    public void test解析带出databaseId_默认版为null() {
        List<cn.song.mybatisplus.visualizer.xml.XmlStatement> statements =
                XmlMapperParser.INSTANCE.parse(mapperXml).getStatements();
        assertEquals("同 id 两条语句都应解析出来", 2, statements.size());
        assertEquals("selectById", statements.get(0).getId());
        assertNull("默认版无 databaseId", statements.get(0).getDatabaseId());
        assertEquals("mysql", statements.get(1).getDatabaseId());
    }

    /**
     * 负对照（缺陷现场）：**不传锚点**的旧调用仍按 id 取文档序首条 → 默认版，正文不含 `name`。
     * 这一条同时钉住「旧调用行为不变」（只传 id 的调用方都走这条口径）。
     */
    public void test无锚点时按id首条_渲染默认版不含name() {
        cn.song.mybatisplus.visualizer.model.PreviewResult preview =
                XmlPreviewService.INSTANCE.preview(mapperXml, "selectById", getProject());
        assertTrue("默认版正文应渲染出来：" + preview.getSql(), preview.getSql().contains("select id from user"));
        assertFalse("默认版正文不得含 mysql 变体独有的 name：" + preview.getSql(), preview.getSql().contains("name"));
    }

    /** 修复面：锚点 `databaseId="mysql"` → 渲染 mysql 变体正文（含 `name`）。 */
    public void testmysql锚点渲染变体正文() {
        cn.song.mybatisplus.visualizer.model.PreviewResult preview = XmlPreviewService.INSTANCE.preview(
                mapperXml, "selectById", getProject(),
                null, new XmlStatementAnchor("selectById", "mysql"));
        assertTrue("选 [mysql] 必须渲染它自己那段：" + preview.getSql(), preview.getSql().contains("name"));
        assertTrue("变体正文整体应在：" + preview.getSql(), preview.getSql().contains("select id, name from user"));
    }

    /** 默认版锚点（`databaseId == null`）也须精确命中默认版——不能因为「第一条恰好是默认版」而蒙对。 */
    public void test默认版锚点命中默认版_即使变体排在前面() {
        String variantFirst = """
                <mapper namespace="com.demo.UserMapper">
                    <select id="selectById" databaseId="mysql">%s</select>
                    <select id="selectById">%s</select>
                </mapper>
                """.formatted(mysqlSql, defaultSql).stripTrailing();
        cn.song.mybatisplus.visualizer.model.PreviewResult preview = XmlPreviewService.INSTANCE.preview(
                variantFirst, "selectById", getProject(),
                null, new XmlStatementAnchor("selectById", null));
        assertFalse("默认版锚点必须渲染默认版（文档序首条此时是变体）：" + preview.getSql(),
                preview.getSql().contains("name"));
        assertTrue("默认版正文应在：" + preview.getSql(), preview.getSql().contains("select id from user"));
    }

    /** 兼容性：锚点命中不到（例如用户手填了不存在的 databaseId）→ 退回既有「按 id 首条」。 */
    public void test锚点未命中退回按id首条() {
        cn.song.mybatisplus.visualizer.model.PreviewResult preview = XmlPreviewService.INSTANCE.preview(
                mapperXml, "selectById", getProject(),
                null, new XmlStatementAnchor("selectById", "oracle"));
        assertTrue("锚点未命中不得返回空结果：" + preview.getSql(), preview.getSql().contains("select id from user"));
        assertFalse("退回按 id 首条 → 默认版：" + preview.getSql(), preview.getSql().contains("name"));
        assertTrue("锚点未命中不得降级成错误告警：" + preview.getWarning(), preview.getWarning() == null);
    }

    /**
     * 接线面（gutter 入口取值）：PSI tag → {@code statementAnchorOf} → preview，
     * 即「点 `[mysql]` 那条语句」「点方法行选中 `[mysql]` 变体」共用的链路，断言渲染文本真的换成了变体。
     */
    public void testPSI侧锚点_选中mysql变体渲染含name() {
        XmlFile file = (XmlFile) myFixture.configureByText("UserMapper.xml", mapperXml);
        XmlTag mysqlTag = statementTags(file).stream()
                .filter(t -> "mysql".equals(t.getAttributeValue("databaseId")))
                .findFirst().orElseThrow();
        XmlStatementAnchor anchor = XmlSqlGutterLineMarkerProvider.statementAnchorOf(mysqlTag);
        assertNotNull("锚点必须带出 databaseId", anchor);
        assertEquals(new XmlStatementAnchor("selectById", "mysql"), anchor);
        cn.song.mybatisplus.visualizer.model.PreviewResult preview = XmlPreviewService.INSTANCE.preview(
                file.getText(), mysqlTag.getAttributeValue("id"), getProject(), null, anchor);
        assertTrue("选中 [mysql] 后渲染文本必须含 name：" + preview.getSql(), preview.getSql().contains("name"));
    }

    private List<XmlTag> statementTags(XmlFile file) {
        return java.util.Arrays.stream(PsiTreeUtil.collectElements(file, XmlTag.class))
                .filter(t -> XmlSqlGutterLineMarkerProvider.STATEMENT_TAGS.contains(t.getName()))
                .toList();
    }
}
