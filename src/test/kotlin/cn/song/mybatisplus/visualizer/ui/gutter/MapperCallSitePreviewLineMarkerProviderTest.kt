package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.nav.MapperNavigationTargets
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * T-FR0063CallSitePreview：MyBatis Mapper XML **调用处（上一层）预览 SQL 图标**用例矩阵。
 *
 * 覆盖：正向（图标 / 锚 / alignment / tooltip / accessible）、点击与定义处逐字节同源、
 * 多 `databaseId` 变体分发、趟内 memo、默认关 / state 不可读 / 总闸 / 分组 / 非 Mapper /
 * 无 XML / dumb / 与 iBatis·HQL·定义处 provider 共存、注册面与快捷键。
 *
 * 夹具不自动加载 plugin.xml 的 EP，直接驱动 provider 实例（EP 接线由
 * [LineMarkerProviderRegistrationTest] 与下方注册面用例钉住）。
 */
class MapperCallSitePreviewLineMarkerProviderTest : BasePlatformTestCase() {

    private val provider = MapperCallSitePreviewLineMarkerProvider()

    override fun setUp() {
        super.setUp()
        MapperCallSitePreviewLineMarkerProvider.resetForTest()
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        MapperMethodPreviewNavigation.dispatchOverrideForTest = null
        val state = PluginSettings.getInstance().state
        state.showGutterIcon = true
        state.gutterGroupMapperXml = true
        state.callSiteSqlPreviewEnabled = true
    }

    override fun tearDown() {
        try {
            MapperCallSitePreviewLineMarkerProvider.resetForTest()
            IbatisCallSitePreviewLineMarkerProvider.resetForTest()
            MapperMethodPreviewNavigation.dispatchOverrideForTest = null
            val state = PluginSettings.getInstance().state
            state.showGutterIcon = true
            state.gutterGroupMapperXml = true
            state.callSiteSqlPreviewEnabled = false
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 夹具与驱动
    // ------------------------------------------------------------------

    private fun addMapperXml(
        fileName: String = "mapper/UserMapper.xml",
        namespace: String = "com.demo.UserMapper",
        body: String = """<select id="selectById">SELECT id, name FROM t_user WHERE id = #{id}</select>""",
    ): PsiFile = myFixture.addFileToProject(fileName, "<mapper namespace=\"$namespace\">\n$body\n</mapper>")

    private fun addMapperInterface(
        fileName: String = "com/demo/UserMapper.java",
        className: String = "UserMapper",
        methods: String = "Object selectById(Long id);",
    ): PsiFile = myFixture.addFileToProject(
        fileName,
        "package com.demo;\npublic interface $className {\n    $methods\n}",
    )

    private fun addService(
        body: String = "return userMapper.selectById(id);",
        fileName: String = "com/demo/UserService.java",
    ): PsiFile = myFixture.addFileToProject(
        fileName,
        """
        package com.demo;
        public class UserService {
            private UserMapper userMapper;
            public Object load(Long id) {
                $body
            }
        }
        """.trimIndent(),
    )

    private fun markers(
        file: PsiFile,
        p: LineMarkerProvider = provider,
    ): List<LineMarkerInfo<*>> {
        val elements = PsiTreeUtil.collectElements(file) { it.firstChild == null }.toMutableList()
        val result = mutableListOf<LineMarkerInfo<*>>()
        p.collectSlowLineMarkers(elements, result)
        return result
    }

    private fun callName(file: PsiFile, methodName: String): PsiIdentifier =
        PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == methodName }
            .methodExpression.referenceNameElement as PsiIdentifier

    private fun mapperMethod(file: PsiFile, name: String): PsiMethod =
        PsiTreeUtil.collectElementsOfType(file, PsiMethod::class.java).first { it.name == name }

    @Suppress("UNCHECKED_CAST")
    private fun navigate(marker: LineMarkerInfo<*>) {
        val info = marker as LineMarkerInfo<PsiElement>
        info.navigationHandler!!.navigate(null, info.element!!)
    }

    // ------------------------------------------------------------------
    // 正向
    // ------------------------------------------------------------------

    fun test开启后_Service调用Mapper方法行出预览图标() {
        addMapperXml()
        addMapperInterface()
        val service = addService()
        val anchor = callName(service, "selectById")

        val list = markers(service)

        assertEquals("开关开启后调用行应恰 1 枚预览图标：${list.map { it.lineMarkerTooltip }}", 1, list.size)
        val marker = list.single()
        assertSame("锚必须是被调方法名 identifier", anchor, marker.element)
        assertSame(
            "图标复用定义处预览图标",
            MapperMethodPreviewLineMarkerProvider.SQL_PREVIEW_ICON,
            marker.icon,
        )
        assertEquals(
            "预览必须用 Alignment.LEFT（与调用处跳转图标 CENTER 按 Alignment 分列）",
            GutterIconRenderer.Alignment.LEFT,
            marker.createGutterRenderer()!!.alignment,
        )
        assertEquals(
            "tooltip 走新键 gutter.mapperCallSitePreview.tooltip",
            MpSqlVisualizerBundle.message("gutter.mapperCallSitePreview.tooltip"),
            marker.lineMarkerTooltip,
        )
        val renderer = marker.createGutterRenderer()!!
        assertEquals(
            "accessible name 走新键 gutter.mapperCallSitePreview.accessible.name",
            MpSqlVisualizerBundle.message("gutter.mapperCallSitePreview.accessible.name"),
            renderer.accessibleName,
        )
    }

    fun test候选判定_只认调用名identifier不认限定符() {
        addMapperXml()
        addMapperInterface()
        val service = addService()
        val call = PsiTreeUtil.collectElementsOfType(service, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "selectById" }
        val qualifier = ((call.methodExpression as com.intellij.psi.PsiReferenceExpression)
            .qualifierExpression as com.intellij.psi.PsiReferenceExpression).referenceNameElement as PsiIdentifier
        assertNull("限定符 identifier 不是候选", MapperCallSitePreviewLineMarkerProvider.candidateCall(qualifier))
        assertSame(
            "调用名 identifier 才是候选",
            call,
            MapperCallSitePreviewLineMarkerProvider.candidateCall(call.methodExpression.referenceNameElement!!),
        )
    }

    fun test点击_与定义处同源调用previewStatementTags() {
        addMapperXml()
        val mapper = addMapperInterface()
        val service = addService()
        val marker = markers(service).single()
        val expectedTags = MapperNavigationTargets.statementTagsFor(mapperMethod(mapper, "selectById"))
        assertEquals("夹具应命中 1 条 XML 语句", 1, expectedTags.size)

        val capturedTags = AtomicReference<List<XmlTag>?>()
        val capturedLocation = AtomicReference<String?>()
        MapperMethodPreviewNavigation.dispatchOverrideForTest = { _, tags, loc ->
            capturedTags.set(tags)
            capturedLocation.set(loc)
            true
        }

        navigate(marker)
        PlatformTestUtil.waitWithEventsDispatching(
            "点击后应走到 previewStatementTags 分发",
            { capturedTags.get() != null },
            5_000,
        )

        val tags = capturedTags.get()!!
        assertEquals(
            "点击解析出的候选必须与定义处 statementTagsFor 同源（逐项正文一致）",
            expectedTags.map { it.text },
            tags.map { it.text },
        )
        assertEquals(
            "候选必须来自同一 XML 文件",
            expectedTags.map { it.containingFile.name },
            tags.map { it.containingFile.name },
        )
        val line = service.viewProvider.document!!.getLineNumber(marker.element!!.textRange.startOffset) + 1
        assertEquals("来源行号取调用行", "UserService.java:$line", capturedLocation.get())
    }

    fun test多databaseId变体_图标1枚_点击分发两候选() {
        addMapperXml(
            body = """
                <select id="selectById">select id from user where id = #{id}</select>
                <select id="selectById" databaseId="mysql">select id, name from user where id = #{id}</select>
            """.trimIndent(),
        )
        addMapperInterface()
        val service = addService()

        val list = markers(service)
        assertEquals("多 databaseId 变体仍只出 1 枚图标：${list.map { it.lineMarkerTooltip }}", 1, list.size)

        val capturedTags = AtomicReference<List<XmlTag>?>()
        MapperMethodPreviewNavigation.dispatchOverrideForTest = { _, tags, _ ->
            capturedTags.set(tags)
            true
        }
        val marker = list.single()
        navigate(marker)
        PlatformTestUtil.waitWithEventsDispatching(
            "点击后应把全部同 id 变体交给 previewStatementTags（由其弹 SqlSelectionDialog）",
            { capturedTags.get() != null },
            5_000,
        )
        val tags = capturedTags.get()!!
        assertEquals("同 id 的 databaseId 变体应全部进入分发", 2, tags.size)
        assertTrue(
            "候选应包含默认版与 mysql 变体：${tags.map { it.text }}",
            tags.any { it.getAttributeValue("databaseId") == "mysql" } &&
                tags.any { it.getAttributeValue("databaseId") == null },
        )
    }

    fun test趟内memo_同一callee只解析一次() {
        addMapperXml()
        addMapperInterface()
        val service = addService(
            body = """
                Object a = userMapper.selectById(id);
                return userMapper.selectById(id);
            """.trimIndent(),
        )
        val calls = AtomicInteger()
        val real = MapperCallSitePreviewLineMarkerProvider.statementTagsProvider
        MapperCallSitePreviewLineMarkerProvider.statementTagsProvider = { method ->
            calls.incrementAndGet()
            real(method)
        }

        val list = markers(service)

        assertEquals("两个调用点各出 1 枚：${list.map { it.lineMarkerTooltip }}", 2, list.size)
        assertEquals("同一 callee 一趟只查一次索引（memo）", 1, calls.get())
    }

    // ------------------------------------------------------------------
    // 开关与门控负例
    // ------------------------------------------------------------------

    fun test默认关闭_调用行零图标() {
        addMapperXml()
        addMapperInterface()
        val service = addService()
        PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = false

        val list = markers(service)

        assertEquals("默认关（callSiteSqlPreviewEnabled=false）调用行应 0 枚：${list.map { it.lineMarkerTooltip }}", 0, list.size)
    }

    fun teststate不可读_调用行零图标() {
        addMapperXml()
        addMapperInterface()
        val service = addService()
        MapperCallSitePreviewLineMarkerProvider.stateProvider = { null }

        val list = markers(service)

        assertEquals("state 不可读时默认关必须生效（0 枚）：${list.map { it.lineMarkerTooltip }}", 0, list.size)
    }

    fun test总闸关闭_调用行零图标() {
        addMapperXml()
        addMapperInterface()
        val service = addService()
        PluginSettings.getInstance().state.showGutterIcon = false

        assertEquals("showGutterIcon=false 应 0 枚", 0, markers(service).size)
    }

    fun test分组关闭_调用行零图标() {
        addMapperXml()
        addMapperInterface()
        val service = addService()
        PluginSettings.getInstance().state.gutterGroupMapperXml = false

        assertEquals("gutterGroupMapperXml=false 应 0 枚", 0, markers(service).size)
    }

    fun test非Mapper方法调用_零图标() {
        myFixture.addFileToProject(
            "com/demo/Helper.java",
            """
            package com.demo;
            public class Helper {
                public Object help(Long id) { return id; }
            }
            """.trimIndent(),
        )
        val service = myFixture.addFileToProject(
            "com/demo/HelperService.java",
            """
            package com.demo;
            public class HelperService {
                private Helper helper;
                public Object load(Long id) {
                    return helper.help(id);
                }
            }
            """.trimIndent(),
        )

        assertEquals("普通类方法调用不应出图标", 0, markers(service).size)
    }

    fun testMapper方法无对应XML_零图标() {
        addMapperXml(body = """<select id="other">SELECT 1</select>""")
        addMapperInterface()
        val service = addService()

        assertEquals("XML 里没有同名语句应 0 枚", 0, markers(service).size)
    }

    fun testdumb窗_整趟零图标() {
        addMapperXml()
        addMapperInterface()
        val service = addService()
        MapperCallSitePreviewLineMarkerProvider.isDumbProvider = { true }

        assertEquals("dumb 窗整趟零产出（不乐观产出）", 0, markers(service).size)
    }

    fun test密度门_候选超上限整趟放弃() {
        addMapperXml()
        addMapperInterface()
        val service = addService(
            body = """
                Object a = userMapper.selectById(id);
                return userMapper.selectById(id);
            """.trimIndent(),
        )
        MapperCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 1 }

        assertEquals("候选数超上限整趟放弃", 0, markers(service).size)
    }

    fun test与定义处及iBatis与HQL调用处provider共存_不双图标() {
        addMapperXml()
        addMapperInterface()
        val service = addService()

        val ours = markers(service)
        assertEquals("本 provider 应恰 1 枚", 1, ours.size)
        assertEquals(
            "定义处 provider 只锚声明行，调用方文件应为 0 枚",
            0,
            markers(service, MapperMethodPreviewLineMarkerProvider()).size,
        )
        assertEquals(
            "iBatis 调用处 provider 不认领无方法体的 Mapper 接口方法",
            0,
            markers(service, IbatisCallSitePreviewLineMarkerProvider()).size,
        )
        assertEquals(
            "HQL 透传调用处 provider 不认领无方法体的 Mapper 接口方法",
            0,
            markers(service, HqlForwardedCallSiteGutterLineMarkerProvider()).size,
        )
    }

    // ------------------------------------------------------------------
    // 注册面
    // ------------------------------------------------------------------

    fun test注册面_pluginXml与GutterGroups已登记() {
        val problems = LineMarkerRegistrationCensus.problems(
            "META-INF/plugin.xml",
            MapperCallSitePreviewLineMarkerProvider::class.java.name,
            "JAVA",
        )
        assertTrue("plugin.xml 注册面应无缺项：$problems", problems.isEmpty())
        assertEquals(
            "GutterGroups 归 mapperXml 组",
            "mapperXml",
            GutterGroups.groupOf("MapperCallSitePreviewLineMarkerProvider"),
        )
    }

    fun test注册块无私有快捷键且紧邻定义处预览() {
        val stripped = LineMarkerRegistrationCensus.strippedDescriptor("META-INF/plugin.xml")
        val fqn = MapperCallSitePreviewLineMarkerProvider::class.java.name
        val idx = stripped.indexOf(fqn)
        assertTrue("plugin.xml 应含新 provider 注册", idx > 0)
        val start = stripped.lastIndexOf("<codeInsight.lineMarkerProvider", idx)
        val end = stripped.indexOf("/>", idx)
        assertTrue("注册块起止应可定位", start >= 0 && end > idx)
        val block = stripped.substring(start, end + 2)
        assertFalse("注册块不得含私有快捷键：$block", block.contains("shortcut", ignoreCase = true))
        val defIdx = stripped.indexOf(MapperMethodPreviewLineMarkerProvider::class.java.name)
        assertTrue("新注册应紧邻定义处预览 provider 之后（def=$defIdx new=$start）", defIdx in 0 until start)
    }
}
