package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.ui.gutter.XmlSqlGutterLineMarkerProvider
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser
import cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * A5 任务 B（T-PreviewDatabaseIdAnchored）：**「选中哪个 tag 就渲染哪个 tag」**。
 *
 * 缺陷（源码已核实）：`XmlSqlGutterLineMarkerProvider.previewStatementTag` 只把
 * `file.text` + `tag.getAttributeValue("id")`（字符串）传给 [XmlPreviewService.preview]，
 * 服务端再 `statements.firstOrNull { it.id == statementId }` 重挑 ⇒ 同 id 的 `databaseId`
 * 变体（`<select id="x">` + `<select id="x" databaseId="mysql">`）永远渲染文档序第一条（默认版）。
 *
 * 夹具纪律：**默认版与 mysql 变体正文必须可区分**（`select id from user` vs
 * `select id, name from user`）——正文逐字节相同的话，断言「用了变体」恒真、用例无判别力。
 */
class XmlPreviewStatementAnchorTest : BasePlatformTestCase() {

    private val defaultSql = "select id from user where id = #{id}"
    private val mysqlSql = "select id, name from user where id = #{id}"

    private val mapperXml = """
        <mapper namespace="com.demo.UserMapper">
            <select id="selectById">$defaultSql</select>
            <select id="selectById" databaseId="mysql">$mysqlSql</select>
        </mapper>
    """.trimIndent()

    /** 解析面：`databaseId` 必须被 [cn.song.mybatisplus.visualizer.xml.XmlMapperParser] 带出来。 */
    fun test解析带出databaseId_默认版为null() {
        val statements = XmlMapperParser().parse(mapperXml).statements
        assertEquals("同 id 两条语句都应解析出来", 2, statements.size)
        assertEquals("selectById", statements[0].id)
        assertNull("默认版无 databaseId", statements[0].databaseId)
        assertEquals("mysql", statements[1].databaseId)
    }

    /**
     * 负对照（缺陷现场）：**不传锚点**的旧调用仍按 id 取文档序首条 → 默认版，正文不含 `name`。
     * 这一条同时钉住「旧调用行为不变」（`McpSourceLocator` / `PreviewAssemblyWarm` /
     * `StandaloneSqlSourceResolver` 这些只传 id 的调用方都走这条口径）。
     */
    fun test无锚点时按id首条_渲染默认版不含name() {
        val preview = XmlPreviewService.preview(mapperXml, "selectById", project)
        assertTrue("默认版正文应渲染出来：${preview.sql}", preview.sql.contains("select id from user"))
        assertFalse("默认版正文不得含 mysql 变体独有的 name：${preview.sql}", preview.sql.contains("name"))
    }

    /** 修复面：锚点 `databaseId="mysql"` → 渲染 mysql 变体正文（含 `name`）。 */
    fun testmysql锚点渲染变体正文() {
        val preview = XmlPreviewService.preview(
            mapperXml, "selectById", project,
            statementAnchor = XmlStatementAnchor("selectById", "mysql"),
        )
        assertTrue("选 [mysql] 必须渲染它自己那段：${preview.sql}", preview.sql.contains("name"))
        assertTrue("变体正文整体应在：${preview.sql}", preview.sql.contains("select id, name from user"))
    }

    /** 默认版锚点（`databaseId == null`）也须精确命中默认版——不能因为「第一条恰好是默认版」而蒙对。 */
    fun test默认版锚点命中默认版_即使变体排在前面() {
        val variantFirst = """
            <mapper namespace="com.demo.UserMapper">
                <select id="selectById" databaseId="mysql">$mysqlSql</select>
                <select id="selectById">$defaultSql</select>
            </mapper>
        """.trimIndent()
        val preview = XmlPreviewService.preview(
            variantFirst, "selectById", project,
            statementAnchor = XmlStatementAnchor("selectById", null),
        )
        assertFalse("默认版锚点必须渲染默认版（文档序首条此时是变体）：${preview.sql}", preview.sql.contains("name"))
        assertTrue("默认版正文应在：${preview.sql}", preview.sql.contains("select id from user"))
    }

    /** 兼容性：锚点命中不到（例如用户手填了不存在的 databaseId）→ 退回既有「按 id 首条」。 */
    fun test锚点未命中退回按id首条() {
        val preview = XmlPreviewService.preview(
            mapperXml, "selectById", project,
            statementAnchor = XmlStatementAnchor("selectById", "oracle"),
        )
        assertTrue("锚点未命中不得返回空结果：${preview.sql}", preview.sql.contains("select id from user"))
        assertFalse("退回按 id 首条 → 默认版：${preview.sql}", preview.sql.contains("name"))
        assertTrue("锚点未命中不得降级成错误告警：${preview.warning}", preview.warning == null)
    }

    /**
     * 接线面（gutter 入口取值）：PSI tag → [XmlSqlGutterLineMarkerProvider.statementAnchorOf] →
     * [XmlPreviewService.preview]，即「点 `[mysql]` 那条语句」「点方法行选中 `[mysql]` 变体」共用的链路，
     * 断言渲染文本真的换成了变体。
     */
    fun testPSI侧锚点_选中mysql变体渲染含name() {
        val file = myFixture.configureByText("UserMapper.xml", mapperXml) as XmlFile
        val mysqlTag = statementTags(file).first { it.getAttributeValue("databaseId") == "mysql" }
        val anchor = XmlSqlGutterLineMarkerProvider.statementAnchorOf(mysqlTag)
        assertNotNull("锚点必须带出 databaseId", anchor)
        assertEquals(XmlStatementAnchor("selectById", "mysql"), anchor)
        val preview = XmlPreviewService.preview(
            file.text, mysqlTag.getAttributeValue("id"), project, statementAnchor = anchor,
        )
        assertTrue("选中 [mysql] 后渲染文本必须含 name：${preview.sql}", preview.sql.contains("name"))
    }

    private fun statementTags(file: XmlFile): List<XmlTag> =
        com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(file, XmlTag::class.java)
            .filter { it.name in XmlSqlGutterLineMarkerProvider.STATEMENT_TAGS }
}