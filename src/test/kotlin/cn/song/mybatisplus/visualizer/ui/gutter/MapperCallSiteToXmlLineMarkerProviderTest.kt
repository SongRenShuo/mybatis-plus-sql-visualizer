package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.AllSectionsConfigurable
import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.config.PluginSettingsPanel
import cn.song.mybatisplus.visualizer.config.SectionConfigurable
import cn.song.mybatisplus.visualizer.ui.icons.MpvsIcons
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlToken
import com.intellij.psi.xml.XmlTokenType
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import java.io.File

/**
 * FR-0063：调用处（上一层）跳转图标——Service 里对 Mapper 接口方法的调用行出跳转图标，
 * 点击一步跳到对应 mapper XML 语句 `id` 文本。新设置默认关闭。
 *
 * 形态说明（与 `MapperNavigationLineMarkerProvidersTest` 同口径）：Light 夹具不自动加载 plugin.xml 的 EP，
 * 直接驱动 provider 实例；EP 接线与「不声明私有键位」由类尾的 plugin.xml 文本守卫钉住。
 */
class MapperCallSiteToXmlLineMarkerProviderTest : BasePlatformTestCase() {

    private val provider = MapperCallSiteToXmlLineMarkerProvider()

    private var savedShowGutter = true
    private var savedMapperXmlGroup = true
    private var savedNavIcon = false
    private var savedSqlPreview = false
    private var savedYield = true

    override fun setUp() {
        super.setUp()
        val state = PluginSettings.getInstance().state
        savedShowGutter = state.showGutterIcon
        savedMapperXmlGroup = state.gutterGroupMapperXml
        savedNavIcon = state.callSiteNavIconEnabled
        savedSqlPreview = state.callSiteSqlPreviewEnabled
        savedYield = state.mapperNavYieldToCodeHelper
        state.showGutterIcon = true
        state.gutterGroupMapperXml = true
        state.callSiteNavIconEnabled = true
        state.callSiteSqlPreviewEnabled = false
        state.mapperNavYieldToCodeHelper = true
        MyBatisCompetitorGate.resetForTest()
        MapperCallSiteToXmlLineMarkerProvider.isDumbProvider = { false }
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
    }

    override fun tearDown() {
        try {
            val state = PluginSettings.getInstance().state
            state.showGutterIcon = savedShowGutter
            state.gutterGroupMapperXml = savedMapperXmlGroup
            state.callSiteNavIconEnabled = savedNavIcon
            state.callSiteSqlPreviewEnabled = savedSqlPreview
            state.mapperNavYieldToCodeHelper = savedYield
            MyBatisCompetitorGate.resetForTest()
            MapperCallSiteToXmlLineMarkerProvider.isDumbProvider = { project ->
                runCatching { com.intellij.openapi.project.DumbService.isDumb(project) }.getOrDefault(false)
            }
            IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun addMapper(): PsiFile = myFixture.addFileToProject(
        "com/demo/UserMapper.java",
        """
        package com.demo;
        public interface UserMapper {
            int selectById();
            int missing();
        }
        """.trimIndent(),
    )

    private fun addService(): PsiFile = myFixture.addFileToProject(
        "com/demo/UserService.java",
        """
        package com.demo;
        public class UserService {
            private UserMapper userMapper;
            public int find() { return userMapper.selectById(); }
        }
        """.trimIndent(),
    )

    private fun addXml(body: String, namespace: String = "com.demo.UserMapper"): PsiFile =
        myFixture.addFileToProject("mapper/UserMapper.xml", "<mapper namespace=\"$namespace\">\n$body\n</mapper>")

    private fun collectMarkers(file: PsiFile, target: LineMarkerProvider = provider): List<LineMarkerInfo<*>> {
        val leaves = PsiTreeUtil.collectElements(file) { it.firstChild == null }.toMutableList()
        val result = mutableListOf<LineMarkerInfo<*>>()
        target.collectSlowLineMarkers(leaves, result)
        return result
    }

    private fun <T : PsiElement> navigate(marker: LineMarkerInfo<T>) {
        marker.navigationHandler!!.navigate(null, marker.element!!)
    }

    private fun idValueTokenOffset(xml: PsiFile, id: String): Int =
        PsiTreeUtil.findChildrenOfType(xml, XmlToken::class.java)
            .first { it.tokenType == XmlTokenType.XML_ATTRIBUTE_VALUE_TOKEN && it.text == id }
            .textOffset

    // ------------------------------------------------------------------
    // 正向：Service 调用 Mapper 接口方法 → 调用行图标 → 点击落到 XML 语句 id
    // ------------------------------------------------------------------

    fun testService调用Mapper方法_调用行产出跳转图标_点击落到XML语句id() {
        addMapper()
        val service = addService()
        val xml = addXml("<select id=\"selectById\">select 1</select>")

        val markers = collectMarkers(service)

        assertEquals("Service 调用 Mapper 接口方法应产出唯一调用行图标", 1, markers.size)
        val marker = markers[0]
        assertSame("图标应与 Mapper 跳转图标同款", MpvsIcons.MapperMethod, marker.icon)
        assertEquals(
            "tooltip 复用 gutter.mapperMethod.tooltip",
            MpSqlVisualizerBundle.message("gutter.mapperMethod.tooltip"),
            marker.lineMarkerTooltip,
        )
        val anchor = marker.element as? PsiIdentifier
        assertNotNull("锚点应是方法名 identifier 叶子", anchor)
        assertEquals("selectById", anchor!!.text)

        navigate(marker)
        val manager = FileEditorManager.getInstance(project)
        assertEquals("点击应打开 mapper XML", xml.virtualFile, manager.selectedFiles.single())
        assertEquals(
            "光标应落在语句 id 文本上",
            idValueTokenOffset(xml, "selectById"),
            manager.selectedTextEditor!!.caretModel.offset,
        )
    }

    fun test同名多databaseId_调用行仍唯一图标且点击落首语句id() {
        addMapper()
        val service = addService()
        val xml = addXml(
            "<select id=\"selectById\" databaseId=\"mysql\">select 1</select>\n" +
                "<select id=\"selectById\" databaseId=\"oracle\">select 2</select>",
        )

        val markers = collectMarkers(service)
        assertEquals("多方言变体下调用行仍只出一枚图标", 1, markers.size)

        navigate(markers[0])
        val manager = FileEditorManager.getInstance(project)
        assertEquals(xml.virtualFile, manager.selectedFiles.single())
        assertEquals(
            "点击落到第一条同名语句的 id 文本",
            idValueTokenOffset(xml, "selectById"),
            manager.selectedTextEditor!!.caretModel.offset,
        )
    }

    // ------------------------------------------------------------------
    // 默认关闭与门控
    // ------------------------------------------------------------------

    fun test默认关闭_同夹具零图标() {
        addMapper()
        val service = addService()
        addXml("<select id=\"selectById\">select 1</select>")
        PluginSettings.getInstance().state.callSiteNavIconEnabled = false

        assertTrue("新开关默认关：未开启时同夹具零图标", collectMarkers(service).isEmpty())
    }

    fun test出厂默认值为关() {
        assertFalse(
            "FR-0063：调用处跳转图标开关出厂默认关闭",
            PluginSettings.State().callSiteNavIconEnabled,
        )
    }

    fun testshowGutterIcon总闸关_零图标() {
        addMapper()
        val service = addService()
        addXml("<select id=\"selectById\">select 1</select>")
        PluginSettings.getInstance().state.showGutterIcon = false

        assertTrue("总闸关闭时零图标", collectMarkers(service).isEmpty())
    }

    fun testmapperXml组开关关_零图标() {
        addMapper()
        val service = addService()
        addXml("<select id=\"selectById\">select 1</select>")
        PluginSettings.getInstance().state.gutterGroupMapperXml = false

        assertTrue("mapperXml 组关闭时零图标", collectMarkers(service).isEmpty())
    }

    fun testdumb态_零图标() {
        addMapper()
        val service = addService()
        addXml("<select id=\"selectById\">select 1</select>")
        MapperCallSiteToXmlLineMarkerProvider.isDumbProvider = { true }

        assertTrue("dumb 态整趟零产出", collectMarkers(service).isEmpty())
    }

    fun test竞品在位且让位开启_调用处仍产出() {
        addMapper()
        val service = addService()
        addXml("<select id=\"selectById\">select 1</select>")
        MyBatisCompetitorGate.resetForTest()
        MyBatisCompetitorGate.probe = { true }
        PluginSettings.getInstance().state.mapperNavYieldToCodeHelper = true

        // T-CallSiteNavYieldExempt：竞品只在 XML 语句行 / Mapper 接口方法行画箭头，调用行无图标冲突，
        // 调用处跳转图标不参与共存让位（同 iBatis 族）——让位即空洞，故这里仍须产出恰 1 枚。
        assertEquals("竞品在位 + 让位开关开时调用处仍应产出恰 1 枚", 1, collectMarkers(service).size)
    }

    fun test让位开关关闭_竞品在位仍产出() {
        addMapper()
        val service = addService()
        addXml("<select id=\"selectById\">select 1</select>")
        MyBatisCompetitorGate.resetForTest()
        MyBatisCompetitorGate.probe = { true }
        PluginSettings.getInstance().state.mapperNavYieldToCodeHelper = false

        assertEquals("让位关闭时照常产出", 1, collectMarkers(service).size)
    }

    // ------------------------------------------------------------------
    // 负向：非 Mapper 调用 / 无 XML / 片段 / 其它调用行 provider 互斥
    // ------------------------------------------------------------------

    fun test普通类方法调用_零图标() {
        myFixture.addFileToProject(
            "com/demo/Helper.java",
            """
            package com.demo;
            public class Helper {
                public int helper() { return 0; }
            }
            """.trimIndent(),
        )
        val service = myFixture.addFileToProject(
            "com/demo/PlainService.java",
            """
            package com.demo;
            public class PlainService {
                private Helper helper;
                public int find() { return helper.helper(); }
            }
            """.trimIndent(),
        )
        addXml("<select id=\"helper\">select 1</select>", namespace = "com.demo.Helper")

        assertTrue("普通类方法调用不是 Mapper 接口方法", collectMarkers(service).isEmpty())
    }

    fun testMapper方法无对应XML_零图标() {
        addMapper()
        val service = myFixture.addFileToProject(
            "com/demo/MissingService.java",
            """
            package com.demo;
            public class MissingService {
                private UserMapper userMapper;
                public int find() { return userMapper.missing(); }
            }
            """.trimIndent(),
        )
        addXml("<select id=\"selectById\">select 1</select>")

        assertTrue("被调方法无同名 XML 语句时零图标", collectMarkers(service).isEmpty())
    }

    fun test项目无mapperXML_零图标() {
        addMapper()
        val service = addService()

        assertTrue("项目内没有 mapper XML 时零图标", collectMarkers(service).isEmpty())
    }

    fun testXML只有sql片段_零图标() {
        addMapper()
        val service = addService()
        addXml("<sql id=\"selectById\">x</sql>")

        assertTrue("<sql> 片段不是接口方法实现", collectMarkers(service).isEmpty())
    }

    fun test调用行既有iBatis预览图标_与Mapper跳转图标互斥() {
        addMapper()
        val service = addService()
        addXml("<select id=\"selectById\">select 1</select>")
        val state = PluginSettings.getInstance().state
        state.callSiteSqlPreviewEnabled = true
        IbatisCallSitePreviewLineMarkerProvider.projectHasIbatisProvider = { true }
        val ibatisProvider = IbatisCallSitePreviewLineMarkerProvider()

        val ibatisMarkers = collectMarkers(service, ibatisProvider)
        val navMarkers = collectMarkers(service)

        assertTrue("Mapper 接口方法无方法体，iBatis 调用处预览不得认领同一调用行", ibatisMarkers.isEmpty())
        assertEquals("调用行只出 Mapper 跳转这一枚图标", 1, navMarkers.size)
    }

    // ------------------------------------------------------------------
    // 设置面板接线（isModified / apply / reset / 触发 gutter 重算）
    // ------------------------------------------------------------------

    /**
     * k2j 互操作：`SectionConfigurable.panelForTest()` 在 Java 侧是**包私有**（master 侧是 Kotlin
     * `internal`，同模块跨包可读），本类在 `ui.gutter` 包取不到 → 反射拿面板。生产侧把该测试缝放开
     * 成 public 后可删掉本垫片，直接写 `configurable.panelForTest()`。
     */
    private fun panelOf(configurable: SectionConfigurable): PluginSettingsPanel {
        val m = SectionConfigurable::class.java.getDeclaredMethod("panelForTest")
        m.isAccessible = true
        return m.invoke(configurable) as PluginSettingsPanel
    }

    fun test设置面板_勾选取消_检测变化apply写回reset回填() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.callSiteNavIconEnabled
        try {
            settings.state.callSiteNavIconEnabled = false
            val configurable = AllSectionsConfigurable()
            configurable.createComponent()
            val panel = panelOf(configurable)

            configurable.reset()
            assertFalse("reset 后表单与配置一致（无变化）", configurable.isModified())

            panel.setCallSiteNavIconCheck(true)
            assertTrue(
                "仅勾选调用处跳转图标开关也应检测到变化（漏挂 isModified → Apply 不启用）",
                configurable.isModified(),
            )
            configurable.apply()
            assertTrue(
                "apply 后 state.callSiteNavIconEnabled 应写回 true",
                settings.state.callSiteNavIconEnabled,
            )

            panel.setCallSiteNavIconCheck(false)
            assertTrue("取消勾选同样应检测到变化", configurable.isModified())
            configurable.apply()
            assertFalse("apply 后 state 应回 false", settings.state.callSiteNavIconEnabled)

            configurable.reset()
            assertFalse("reset 后应回到与配置一致（无变化）", configurable.isModified())
        } finally {
            settings.state.callSiteNavIconEnabled = old
        }
    }

    fun test设置面板_reset回填state_重开不丢勾选() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.callSiteNavIconEnabled
        try {
            settings.state.callSiteNavIconEnabled = true
            val reopened = AllSectionsConfigurable()
            reopened.createComponent()
            reopened.reset()
            assertFalse("重开设置页后表单应与 state 一致（reset 漏挂 → 勾选回滚）", reopened.isModified())

            panelOf(reopened).apply()
            assertTrue(
                "reset 回填后再 apply 不应把 state 改回 false（reset 漏挂 → 控件仍是默认未勾选）",
                settings.state.callSiteNavIconEnabled,
            )
        } finally {
            settings.state.callSiteNavIconEnabled = old
        }
    }

    fun test开关文案与提示已接线() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.language
        try {
            settings.state.language = "zh"
            val panel = PluginSettingsPanel(settings)
            assertEquals(
                "复选框文案应取 settings.callSiteNavIcon",
                MpSqlVisualizerBundle.message("settings.callSiteNavIcon"),
                panel.callSiteNavIconCheck.text,
            )
            assertEquals(
                "tooltip 应取 settings.callSiteNavIcon.tip",
                MpSqlVisualizerBundle.message("settings.callSiteNavIcon.tip"),
                panel.callSiteNavIconCheck.toolTipText,
            )
            assertTrue(
                "文案应写明「上一层」语义",
                panel.callSiteNavIconCheck.text.contains("上一层"),
            )
        } finally {
            settings.state.language = old
        }
    }

    fun test设置apply变化时触发gutter重算() {
        val source = File(
            "src/main/java/cn/song/mybatisplus/visualizer/config/PluginSettingsPanel.java",
        ).readText(Charsets.UTF_8)
        val applyStart = source.indexOf("public boolean apply()")
        assertTrue("应能定位 PluginSettingsPanel.apply（扫描面失效按红处理）", applyStart >= 0)
        val applyBody = source.substring(applyStart, (applyStart + 30000).coerceAtMost(source.length))
        assertTrue(
            "apply 内应写回 state.callSiteNavIconEnabled",
            applyBody.contains("s.setCallSiteNavIconEnabled(callSiteNavIconCheck.isSelected())"),
        )
        assertTrue(
            "apply 内开关变化应触发 refreshGutterLineMarkers()（否则勾选后要重开文件才见图标）",
            Regex(
                "if \\(callSiteNavBefore != s\\.getCallSiteNavIconEnabled\\(\\)\\) refreshGutterLineMarkers\\(\\)",
            ).containsMatchIn(applyBody),
        )
    }

    // ------------------------------------------------------------------
    // 分组与 EP 接线
    // ------------------------------------------------------------------

    fun testGutterGroups_归mapperXml组() {
        assertEquals(
            "调用处 Mapper 跳转图标归 mapperXml 组（不新增组）",
            "mapperXml",
            GutterGroups.groupOf("MapperCallSiteToXmlLineMarkerProvider"),
        )
    }

    fun test快路径getLineMarkerInfo恒null() {
        addMapper()
        val service = addService()
        val leaves = PsiTreeUtil.collectElements(service) { it.firstChild == null }
        for (leaf in leaves) {
            assertTrue("快路径不得产出（只用慢趟）", provider.getLineMarkerInfo(leaf) == null)
        }
    }

    private fun pluginXml(): String =
        javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")!!
            .readBytes().toString(Charsets.UTF_8)

    fun testPluginXml_接线在场() {
        assertTrue(
            "plugin.xml 须注册 JAVA codeInsight.lineMarkerProvider = MapperCallSiteToXmlLineMarkerProvider",
            Regex(
                "<codeInsight\\.lineMarkerProvider\\s+language=\"JAVA\"\\s+implementationClass=\"cn\\.song\\.mybatisplus\\.visualizer\\.ui\\.gutter\\.MapperCallSiteToXmlLineMarkerProvider\"",
            ).containsMatchIn(pluginXml()),
        )
    }

    fun testPluginXml_注册段不声明私有键位() {
        val xml = pluginXml().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        val nav = xml.indexOf("MapperJavaToXmlLineMarkerProvider")
        val ours = xml.indexOf("MapperCallSiteToXmlLineMarkerProvider")
        assertTrue("两条注册都应存在（nav=$nav ours=$ours）", nav >= 0 && ours > nav)
        val block = xml.substring(nav, ours + 120)
        assertFalse("注册段内不得出现 keyboard-shortcut：$block", block.contains("keyboard-shortcut"))
        assertFalse("注册段内不得出现 mouse-shortcut：$block", block.contains("mouse-shortcut"))
    }
}
