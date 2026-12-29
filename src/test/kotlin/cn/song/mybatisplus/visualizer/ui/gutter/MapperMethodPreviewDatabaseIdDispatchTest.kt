package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.ui.SqlSelectionDialog
import cn.song.mybatisplus.visualizer.ui.nav.MapperNavigationTargets
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * A5 任务 C（T-PreviewDatabaseIdAnchored）：**Mapper 方法行预览图标入口的候选分发**。
 *
 * 缺陷（源码已核实）：`MapperMethodPreviewLineMarkerProvider` 的点击处理是
 * `MapperNavigationTargets.statementTagsFor(method).firstOrNull()` ⇒ 结构上**永不**弹选择器，
 * 与规格 §2.13「2/2 入口（XML 语句行 + Mapper 方法行都要能弹 databaseId 选择器）」不符。
 *
 * 修复：与 `ConvertToSqlAction.tryMapperXmlMethodFallback` 同款 0/1/多分发（共用
 * [XmlSqlGutterLineMarkerProvider.previewStatementTags]）。真弹窗在单测里 `show()` 会阻塞，
 * 故行为面断言「多候选走选择器分支」+ 可测的行数/行文案/列表模型，接线面用源码守卫钉住。
 */
class MapperMethodPreviewDatabaseIdDispatchTest : BasePlatformTestCase() {

    /**
     * 接口方法 → 同名 XML 语句候选（走与图标点击同一条解析：`MapperNavigationTargets.statementTagsFor`）。
     *
     * 夹具里同 `id` 两条：默认版 `select id from user`、`databaseId="mysql"` 变体
     * `select id, name from user`——**正文必须可区分**，否则「用了变体」的断言恒真。
     */
    private fun statementTagsFor(): List<XmlTag> {
        myFixture.addFileToProject(
            "mapper/UserMapper.xml",
            """
            <mapper namespace="com.demo.UserMapper">
            <select id="selectById">select id from user where id = #{id}</select>
            <select id="selectById" databaseId="mysql">select id, name from user where id = #{id}</select>
            </mapper>
            """.trimIndent(),
        )
        val iface = myFixture.addFileToProject(
            "com/demo/UserMapper.java",
            """
            package com.demo;
            public interface UserMapper {
                Object selectById(Long id);
            }
            """.trimIndent(),
        )
        val name = PsiTreeUtil.findChildrenOfType(iface, com.intellij.psi.PsiIdentifier::class.java)
            .first { it.text == "selectById" }
        val method = MapperNavigationTargets.nearestMapperMethod(name)
        assertNotNull("光标停在方法名上应能定位到 Mapper 接口方法", method)
        return MapperNavigationTargets.statementTagsFor(method!!)
    }

    /** 两候选 → 选择器分支 + 行数 2；单候选 → 直出、无选择器；零候选 → 交调用方出「未找到」。 */
    fun test候选分发_两候选走选择器_单候选直出() {
        val two = statementTagsFor()
        assertEquals("夹具应命同 id 两条语句（默认版 + mysql 变体）", 2, two.size)
        assertEquals(
            "两候选必须走选择器分支（否则同 id 变体永不弹）",
            StatementCandidateDispatch.MULTIPLE,
            XmlSqlGutterLineMarkerProvider.candidateDispatch(two),
        )
        val rows = XmlSqlGutterLineMarkerProvider.xmlStatementSelectionRows(two)
        assertEquals("选择器行数应与候选一致", 2, rows.size)

        val one = listOf(two[0])
        assertEquals(
            "单候选应直出，结构上不进选择器",
            StatementCandidateDispatch.SINGLE,
            XmlSqlGutterLineMarkerProvider.candidateDispatch(one),
        )
        assertEquals(
            "零候选不应进选择器（调用方出「未找到」）",
            StatementCandidateDispatch.NONE,
            XmlSqlGutterLineMarkerProvider.candidateDispatch(emptyList()),
        )
    }

    /** 行文案与 `ConvertToSqlAction` 兜底逐字一致：`select [mysql]（XML 第 N 行）` + 语句正文。 */
    fun test选择器行文案_方言标注与行号() {
        val tags = statementTagsFor()
        val rows = XmlSqlGutterLineMarkerProvider.xmlStatementSelectionRows(tags)
        val mysqlIndex = tags.indexOfFirst { it.getAttributeValue("databaseId") == "mysql" }
        val defaultIndex = tags.indexOfFirst { it.getAttributeValue("databaseId") == null }
        val mysqlTag = tags[mysqlIndex]
        val line = mysqlTag.containingFile.viewProvider.document!!
            .getLineNumber(mysqlTag.textRange.startOffset) + 1
        assertEquals(
            "方言变体行模板必须与 ConvertToSqlAction 逐字一致",
            "select [mysql]（XML 第 $line 行）",
            rows[mysqlIndex].summary,
        )
        // 详情行即该语句正文（`tag.text`，与 ConvertToSqlAction 同口径：超 MAX_LINE_LENGTH 截断加 …）
        val expectedDetail =
            if (mysqlTag.text.length > SqlSelectionDialog.MAX_LINE_LENGTH) {
                mysqlTag.text.take(SqlSelectionDialog.MAX_LINE_LENGTH) + "…"
            } else {
                mysqlTag.text
            }
        assertEquals("详情行应为该语句正文（超长按 MAX_LINE_LENGTH 截断）", expectedDetail, rows[mysqlIndex].detail)
        assertTrue("详情行必须真的是 mysql 变体那段（含 name）", rows[mysqlIndex].detail.contains("select id, name from user"))
        assertFalse(
            "默认版行不得带方言标注：${rows[defaultIndex].summary}",
            rows[defaultIndex].summary.contains("["),
        )
    }

    /** 选择器可渲染（列表模型 2 行、预选首项）——回答「选择器出现」而不是只回答「分支存在」。 */
    fun test选择器可构造且模型两行() {
        val tags = statementTagsFor()
        val rows = XmlSqlGutterLineMarkerProvider.xmlStatementSelectionRows(tags)
        val dialog = SqlSelectionDialog(project, tags, rows) { }
        assertEquals("选择器列表模型应与候选一致", 2, dialog.listForTest().model.size)
        assertEquals("选择器应预选首项", 0, dialog.listForTest().selectedIndex)
    }

    /**
     * 接线守卫：图标入口不得再用 `firstOrNull()` 掉候选，候选解析必须在后台 ReadAction，
     * 分发（含弹窗）在 EDT —— 与 `ConvertToSqlAction` 兜底同一份实现。
     */
    fun test入口接线_不再firstOrNull且解析在ReadAction() {
        // K2J：生产承载类在 src/main/java；断言按 Java 形态（ReadAction.compute(() -> …) 等）
        val source = java.io.File(
            "src/main/java/cn/song/mybatisplus/visualizer/ui/gutter/MapperMethodPreviewLineMarkerProvider.java",
        ).readText() + "\n" + java.io.File(
            // k2j：master 同文件内的 MapperMethodPreviewNavigation 对象拆为独立 .java，扫描面取两件并集
            "src/main/java/cn/song/mybatisplus/visualizer/ui/gutter/MapperMethodPreviewNavigation.java",
        ).readText()
        assertFalse(
            "图标入口不得再用 firstOrNull() 掉候选（这正是「永不弹选择器」的根因）",
            source.contains("statementTagsFor(method).firstOrNull()"),
        )
        assertTrue(
            "图标入口必须走共用分发（0/1/多）",
            source.contains("previewStatementTags(project,"),
        )
        assertTrue(
            "候选解析必须在后台 ReadAction 内（EDT 不查索引）",
            // K2J：Java 形态为 `ReadAction.compute(() -> …)` 或收口后的
            // `ReadActionCompatKt.computeReadAction(() -> …)`（T-UsageViolations P3）——两种都算。
            source.contains("ReadAction.compute(") || source.contains("computeReadAction("),
        )
        val providerSource = java.io.File(
            "src/main/java/cn/song/mybatisplus/visualizer/ui/gutter/XmlSqlGutterLineMarkerProvider.java",
        ).readText()
        assertTrue(
            "分发函数里必须真的构造选择器（多候选分支）",
            providerSource.contains("new SqlSelectionDialog"),
        )
    }
}