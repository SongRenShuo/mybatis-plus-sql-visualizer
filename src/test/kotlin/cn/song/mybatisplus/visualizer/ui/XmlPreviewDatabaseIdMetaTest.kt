package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * A5 后续（真机 §6.11 #11-A5 体验缺口）：**选中 `databaseId` 变体后，预览 meta 行要回显是哪一个**。
 *
 * 缺陷现场：`<select id="selectById">` + `<select id="selectById" databaseId="mysql">` 两个变体，
 * 选择器里挑 `[mysql]` 后**渲染正文已正确**（`select id, name from user ...`），但 meta 行仍只写
 * `XML select: selectById` —— 选择生效了用户却看不出来。
 *
 * 断言口径（两条正/反）：
 *  - 锚点选中变体 → meta **含** ` [mysql]` 后缀；
 *  - 默认语句（`databaseId == null`，含显式默认锚点）→ meta **不含** 变体后缀（逐字节等于改动前）。
 *
 * 另加一条护栏：**「按 id 取首条」旧回退路径不标变体**——那种情况用户没做过选择（调用方只传 id），
 * 标出来会被读成「在选择器里挑过 mysql」。故夹具用「文件里只有 mysql 变体」把旧回退路径逼到
 * 它的极端形态：正文确实是变体，meta 仍不标。
 */
class XmlPreviewDatabaseIdMetaTest : BasePlatformTestCase() {

    /** 默认版与 mysql 变体正文必须可区分（否则「渲染了变体」的断言恒真、无判别力）。 */
    private val defaultSql = "select id from user where id = #{id}"
    private val mysqlSql = "select id, name from user where id = #{id}"

    private val mapperXml = """
        <mapper namespace="com.demo.UserMapper">
            <select id="selectById">$defaultSql</select>
            <select id="selectById" databaseId="mysql">$mysqlSql</select>
        </mapper>
    """.trimIndent()

    /** 旧回退路径的极端形态：该 id 下**只有** mysql 变体（不传锚点时被当作首条）。 */
    private val variantOnlyXml = """
        <mapper namespace="com.demo.UserMapper">
            <select id="selectById" databaseId="mysql">$mysqlSql</select>
        </mapper>
    """.trimIndent()

    private fun waitForEdt() = UIUtil.dispatchAllInvocationEvents()

    /** 走生产链路取「用户实际看到的 meta 行」：`showResult → updateMeta → metaLabel.text`。 */
    private fun metaLineOf(result: PreviewResult): String {
        val panel = SqlPreviewPanel(project)
        try {
            panel.showResult(result)
            waitForEdt()
            panel.applyMetaTruncationForTest()
            waitForEdt()
            return panel.metaLabelForTest()
        } finally {
            panel.clear()
        }
    }

    /** 正向：选择器里挑 `[mysql]` → meta 行回显变体名。 */
    fun test选中mysql变体_meta行回显databaseId() {
        val preview = XmlPreviewService.preview(
            mapperXml, "selectById", project,
            statementAnchor = XmlStatementAnchor("selectById", "mysql"),
        )
        assertEquals("模型应带上锚点选中的变体名", "mysql", preview.xmlModel?.variantDatabaseId)
        val meta = metaLineOf(preview)
        assertTrue("meta 行应回显变体：$meta", meta.contains("XML select: selectById [mysql]"))
    }

    /** 反向：默认语句（锚点 databaseId == null）→ 不加任何标记。 */
    fun test默认语句_meta行不标变体() {
        val preview = XmlPreviewService.preview(
            mapperXml, "selectById", project,
            statementAnchor = XmlStatementAnchor("selectById", null),
        )
        assertNull("默认语句无变体名", preview.xmlModel?.variantDatabaseId)
        val meta = metaLineOf(preview)
        assertTrue("meta 行应仍写语句 id：$meta", meta.contains("XML select: selectById"))
        assertFalse("默认语句不得标变体：$meta", meta.contains("[mysql]"))
    }

    /**
     * 护栏：不传锚点（`McpSourceLocator` / `PreviewAssemblyWarm` / 独立工作台这些只传 id 的旧调用）
     * → 即使按 id 取首条取到的正是 mysql 变体，也**不标**变体名（用户没做过选择）。
     */
    fun test按id首条回退_不标变体() {
        val preview = XmlPreviewService.preview(variantOnlyXml, "selectById", project)
        assertTrue("前提：旧回退路径确实渲染了变体正文：${preview.sql}", preview.sql.contains("name"))
        assertNull("旧回退路径不得给变体名", preview.xmlModel?.variantDatabaseId)
        val meta = metaLineOf(preview)
        assertTrue("meta 行应仍写语句 id：$meta", meta.contains("XML select: selectById"))
        assertFalse("旧回退路径不得标变体：$meta", meta.contains("[mysql]"))
    }
}