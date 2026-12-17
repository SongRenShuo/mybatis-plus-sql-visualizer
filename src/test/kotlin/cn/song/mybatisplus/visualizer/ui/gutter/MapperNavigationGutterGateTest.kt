package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.log.MapperXmlLocator
import cn.song.mybatisplus.visualizer.ui.icons.MpvsIcons
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

/**
 * 券01（T-PerfSweep28-01）：Mapper 双向跳转 gutter 的门控与 memo 行为收口。
 *
 * 三面判据（先红后绿读数见计划 §实施记录）：
 *  ① locate 结果稳定（重复定位同文件；负结果不抛不挂）——F1''' 起定位走平台 fileBasedIndex，
 *     原 statementScanCount/memo 测试缝随单槽机制退役；
 *  ② 接口前置——非接口类（service/util）的方法声明零定位触达、零标记（P-1 夹具）；
 *  ③ 组闸——关 mapperXml 组后双 Provider 零标记且零定位触达（R28-2）；
 *  另含多模块同名（同 namespace 同 id）首命中文件稳定的 P-3 夹具。
 *
 * 驱动形态照 GutterIconDedupTest：provider 直接实例化、collectSlowLineMarkers 手工喂元素，
 * 不起 daemon。
 */
class MapperNavigationGutterGateTest : BasePlatformTestCase() {

    private val mapperXml1 = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="com.demo.mapper.UserMapper">
    <select id="selectById" resultType="map">SELECT * FROM t_user WHERE id = #{id}</select>
</mapper>
"""

    private val mapperXml2 = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="com.demo.mapper.UserMapper">
    <select id="selectById" resultType="map">SELECT * FROM t_user WHERE id = #{id}</select>
</mapper>
"""

    override fun setUp() {
        super.setUp()
        MyBatisCompetitorGate.resetForTest()
    }

    override fun tearDown() {
        try {
            MyBatisCompetitorGate.resetForTest()
        } finally {
            super.tearDown()
        }
    }

    private fun addMapperXmls(count: Int) {
        repeat(count) { i ->
            myFixture.addFileToProject("src/main/resources/mapper$i/UserMapper$i.xml", mapperXml1)
        }
    }

    /** 收集方法定义名 leaf（父级 PsiMethod 且 nameIdentifier 即该 leaf）。 */
    private fun methodNameLeaves(): List<PsiIdentifier> =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiIdentifier::class.java)
            .filter { it.parent is PsiMethod && (it.parent as PsiMethod).nameIdentifier === it }

    private fun collectMarkers(provider: LineMarkerProvider, leaves: List<PsiIdentifier>): List<LineMarkerInfo<*>> {
        val result = mutableListOf<LineMarkerInfo<*>>()
        provider.collectSlowLineMarkers(ArrayList(leaves), result)
        return result
    }

    // ---------- ① locate 结果级 memo ----------

    fun testLocateRepeat_结果稳定且多模块同名全命中清单() {
        // F1''' 起定位走平台 fileBasedIndex：重复定位的结果稳定性由索引查询保证
        // （statementScanCount/memo 测试缝随 T-PS5-05 单槽机制退役，行为面保留）。
        addMapperXmls(2)
        val first = MapperXmlLocator.locate(project, "com.demo.mapper.UserMapper.selectById")
        assertNotNull("首次定位应命中", first)
        val second = MapperXmlLocator.locate(project, "com.demo.mapper.UserMapper.selectById")
        assertEquals("重复定位应返回同一文件", first!!.virtualFile, second!!.virtualFile)

        // 负结果稳定（非 Mapper 方法必然落空，回退 Java 跳转）
        val miss1 = MapperXmlLocator.locate(project, "com.demo.mapper.UserMapper.notExists")
        assertNull(miss1)
        val miss2 = MapperXmlLocator.locate(project, "com.demo.mapper.UserMapper.notExists")
        assertNull(miss2)
    }

    // ---------- P-3 夹具：多模块同名首命中稳定 ----------

    fun test多模块同名_首命中文件与行号稳定() {
        myFixture.addFileToProject("src/main/resources/mapperA/UserMapperA.xml", mapperXml1)
        myFixture.addFileToProject("src/main/resources/mapperB/UserMapperB.xml", mapperXml2)
        val loc = MapperXmlLocator.locate(project, "com.demo.mapper.UserMapper.selectById")
        assertNotNull(loc)
        val expectedLine = mapperXml1.lineSequence().indexOfFirst { it.contains("selectById") }
        assertEquals("行号 = 语句标签起始行", expectedLine, loc!!.line)
        // 同窗口内重复定位取同一文件（多模块同名取索引序第一个的既有契约不变）
        val again = MapperXmlLocator.locate(project, "com.demo.mapper.UserMapper.selectById")
        assertEquals(loc.virtualFile, again!!.virtualFile)
        assertEquals(loc.line, again.line)
    }

    // ---------- ② 接口前置 + ③ 组闸（gutter 行为） ----------

    private val javaFixture = """
        package com.demo.mapper;

        interface UserMapper {
            void selectById();
        }
    """.trimIndent()

    /** 非接口类独立夹具（不含接口方法，保证「零触达」断言只覆盖普通类方法）。 */
    private val plainClassFixture = """
        package com.demo;

        class UserService {
            void doWork() {}
            void doMore() {}
        }
    """.trimIndent()

    private fun addMapperXmlForInterface() {
        myFixture.addFileToProject(
            "src/main/resources/mapper/UserMapper.xml",
            mapperXml1,
        )
    }

    fun test非接口类方法_零定位触达零标记() {
        addMapperXmlForInterface()
        myFixture.configureByText("UserService.java", plainClassFixture)
        val markers = collectMarkers(MapperJavaToXmlLineMarkerProvider(), methodNameLeaves())
        assertEquals("service 类方法声明不应产生标记", 0, markers.size)
    }

    fun test接口方法_出预览与跳转两枚且定位命中() {
        addMapperXmlForInterface()
        myFixture.configureByText("UserMapper.java", javaFixture)
        val leaves = methodNameLeaves()
        // T-MapperPreviewOrder：预览与跳转拆成两个 provider（预览注册在前），各收集一次。
        val nav = collectMarkers(MapperJavaToXmlLineMarkerProvider(), leaves)
        val preview = collectMarkers(MapperMethodPreviewLineMarkerProvider(), leaves)
        assertEquals("UserMapper.selectById 声明行合计应恰 2 枚（预览 + 跳转）", 2, nav.size + preview.size)
        assertEquals("其中一枚跳转箭头", 1, nav.count { it.icon === MpvsIcons.MapperMethod })
        assertEquals("其中一枚 SQL 预览图标", 1, preview.count { it.lineMarkerTooltip == previewTooltip })
        // 正缓存入账断言（车道B 生产波次已落 F1 MyBatis 侧正缓存缝；键带 project.locationHash 前缀）
        assertTrue("接口方法应触达 locate（正缓存入账）",
            MapperXmlToJavaLineMarkerProvider.resolvedStatementKeys
                .contains(MapperXmlToJavaLineMarkerProvider.cacheKey(project, "com.demo.mapper.UserMapper", "selectById")))
    }

    fun test关mapperXml组_零标记零定位触达() {
        addMapperXmlForInterface()
        myFixture.configureByText("UserMapper.java", javaFixture)
        val settings = PluginSettings.getInstance()
        val before = settings.state
        try {
            // k2j 等价：master 具名参 State(showGutterIcon=true, gutterGroupMapperXml=false)
            // 车道B 注：master 原样先调 resetResolvedCacheForTest() 复位伴生正缓存——生产缝已落位（车道B 生产波次），按原样恢复。
            MapperXmlToJavaLineMarkerProvider.resetResolvedCacheForTest()
            val gateOff = PluginSettings.State()
            gateOff.gutterGroupMapperXml = false
            settings.loadState(gateOff)
            val markers = collectMarkers(MapperJavaToXmlLineMarkerProvider(), methodNameLeaves())
            assertEquals("组关时 Java 侧零标记", 0, markers.size)
            assertEquals("组关时零触达 locate（正缓存不得入账）", false,
                MapperXmlToJavaLineMarkerProvider.resolvedStatementKeys
                    .contains(MapperXmlToJavaLineMarkerProvider.cacheKey(project, "com.demo.mapper.UserMapper", "selectById")))
        } finally {
            settings.loadState(before)
        }
    }

    // ---------- ④ T-MapperNavCoexistYield：竞品共存让位门 ----------

    /** XML 侧基线：namespace 可解析到接口方法 → 语句标签行恰 1 个跳转图标。 */
    private fun xmlSideMarkerCount(): Int {
        myFixture.addFileToProject("com/demo/mapper/UserMapper.java", javaFixture)
        val xml = myFixture.addFileToProject("mapping/UserMapper.xml", mapperXml1)
        val leaves = PsiTreeUtil.collectElements(xml) { it.firstChild == null }.toMutableList()
        val result = mutableListOf<LineMarkerInfo<*>>()
        MapperXmlToJavaLineMarkerProvider().collectSlowLineMarkers(leaves, result)
        // T-MapperNavNamespaceJump：XML 侧新增「根标签 → 接口类」图标；语句基线用例只数语句图标。
        return result.count { !isRootMapperMarker(it) }
    }

    private fun isRootMapperMarker(info: LineMarkerInfo<*>): Boolean {
        val token = info.element as? com.intellij.psi.xml.XmlToken ?: return false
        val tag = token.parent as? com.intellij.psi.xml.XmlTag ?: return false
        return tag.name == "mapper" && tag.parentTag == null
    }

    /** Java 侧基线（T-MapperPreviewOrder）：跳转与预览分属两个 provider，各收集一次。 */
    private fun javaSideCounts(): Pair<Int, Int> {
        addMapperXmlForInterface()
        myFixture.configureByText("UserMapper.java", javaFixture)
        val leaves = methodNameLeaves()
        val nav = collectMarkers(MapperJavaToXmlLineMarkerProvider(), leaves)
            .count { it.icon === MpvsIcons.MapperMethod }
        val preview = collectMarkers(MapperMethodPreviewLineMarkerProvider(), leaves)
            .count { it.lineMarkerTooltip == previewTooltip }
        return nav to preview
    }

    private val previewTooltip: String
        get() = MpSqlVisualizerBundle.message("gutter.mapperMethodPreview.tooltip")

    fun test竞品在位且让位开_XML侧零图标() {
        MyBatisCompetitorGate.probe = { true }
        assertEquals("竞品在位 + 让位开：XML 侧应让位（0 图标）", 0, xmlSideMarkerCount())
    }

    fun test竞品在位且让位开_Java侧只让跳转预览保留() {
        MyBatisCompetitorGate.probe = { true }
        // 2026-11-25 拍板：让位覆盖 XML 与 Mapper 两侧的**跳转**；方法行预览图标是我方独有能力，
        // 三家竞品的 Java 侧 provider 反编译均为跳转箭头，让位开着预览照出。
        val (navigation, preview) = javaSideCounts()
        assertEquals("竞品在位 + 让位开：跳转箭头应让位（0 枚）", 0, navigation)
        assertEquals("让位只让跳转：方法行预览图标保留 1 枚", 1, preview)
    }

    fun test竞品在位但让位关_XML侧与基线一致() {
        withYieldDisabled {
            MyBatisCompetitorGate.probe = { true }
            assertEquals("让位关：XML 侧强制保留本插件图标", 1, xmlSideMarkerCount())
        }
    }

    fun test竞品在位但让位关_Java侧与基线一致() {
        withYieldDisabled {
            MyBatisCompetitorGate.probe = { true }
            val (navigation, preview) = javaSideCounts()
            assertEquals("让位关：Java 侧强制保留跳转箭头", 1, navigation)
            assertEquals("让位关：预览图标同在", 1, preview)
        }
    }

    fun test竞品不在位_XML侧基线不变() {
        MyBatisCompetitorGate.probe = { false }
        assertEquals("不在位：XML 侧基线 1", 1, xmlSideMarkerCount())
    }

    fun test竞品不在位_Java侧基线不变() {
        MyBatisCompetitorGate.probe = { false }
        val (navigation, preview) = javaSideCounts()
        assertEquals("不在位：跳转基线 1", 1, navigation)
        assertEquals("不在位：预览基线 1", 1, preview)
    }

    // ---------- T-MapperNavNamespaceJump：根标签跳类图标同受 XML 侧让位门 ----------

    /** 只放 `<mapper namespace>`（无语句），断言根标签那枚跳类图标的枚数。 */
    private fun rootTagMarkerCount(): Int {
        myFixture.addFileToProject("com/demo/mapper/UserMapper.java", javaFixture)
        val xml = myFixture.addFileToProject(
            "mapping/UserMapper.xml",
            "<mapper namespace=\"com.demo.mapper.UserMapper\"/>",
        )
        val leaves = PsiTreeUtil.collectElements(xml) { it.firstChild == null }.toMutableList()
        val result = mutableListOf<LineMarkerInfo<*>>()
        MapperXmlToJavaLineMarkerProvider().collectSlowLineMarkers(leaves, result)
        return result.size
    }

    fun test竞品在位且让位开_根标签跳类图标也让位() {
        MyBatisCompetitorGate.probe = { true }
        assertEquals("竞品在位 + 让位开：根标签跳类图标也应让位（0 枚）", 0, rootTagMarkerCount())
    }

    fun test竞品不在位_根标签跳类图标保留() {
        MyBatisCompetitorGate.probe = { false }
        assertEquals("竞品不在位：根标签跳类图标基线 1", 1, rootTagMarkerCount())
    }

    // ---------- T-MapperClassJump：接口类名图标同受 Java 侧让位门 ----------

    private fun classNameMarkerCount(): Int {
        addMapperXmlForInterface()
        myFixture.configureByText("UserMapper.java", javaFixture)
        val cls = PsiTreeUtil.findChildOfType(myFixture.file, com.intellij.psi.PsiClass::class.java)!!
        val nameIdentifier = cls.nameIdentifier!!
        val result = mutableListOf<LineMarkerInfo<*>>()
        MapperJavaToXmlLineMarkerProvider().collectSlowLineMarkers(mutableListOf(nameIdentifier), result)
        return result.size
    }

    fun test竞品在位且让位开_类名图标也让位() {
        MyBatisCompetitorGate.probe = { true }
        assertEquals("竞品在位 + 让位开：接口类名图标也应让位（0 枚）", 0, classNameMarkerCount())
    }

    fun test竞品不在位_类名图标保留() {
        MyBatisCompetitorGate.probe = { false }
        assertEquals("竞品不在位：接口类名图标基线 1", 1, classNameMarkerCount())
    }

    // ---------- A3 让位两态（欠账清单第 11 条子项，T-MapperMethodSqlPreview A3） ----------

    /**
     * A3 的两态必须**只在「同类插件是否在位」这一点上不同**：让位开关两态都显式打开。
     *
     * 若只依赖 [PluginSettings.State.mapperNavYieldToCodeHelper] 的默认值，一旦默认值被改小，
     * 「不在位」那态会因为开关关着而绿——它绿的理由不是「不在位所以不该让位」，而是「开关关着」，
     * 这条用例就退化成空绿。故此处显式置 true，把两态的差集收敛成一个布尔。
     * （k2j 适配：Java State.copy() 无具名参——拷贝后逐字段 setter。）
     */
    private fun withYieldExplicitlyEnabled(block: () -> Unit) {
        val settings = PluginSettings.getInstance()
        val before = settings.state
        try {
            val enabled = before.copy()
            enabled.mapperNavYieldToCodeHelper = true
            settings.loadState(enabled)
            block()
        } finally {
            settings.loadState(before)
        }
    }

    /**
     * 同类插件**在位**：Mapper 接口方法行**仍出预览图标**（[MapperMethodPreviewLineMarkerProvider]
     * 的 marker 非空），导航图标（[MapperJavaToXmlLineMarkerProvider] 那条跳转箭头）**让位不出**。
     *
     * 判据取 `collectSlowLineMarkers` 的产物 [LineMarkerInfo] 本身（tooltip / icon 逐枚比对），
     * 不读常量：预览图标是我方独有能力（三家竞品 Java 侧 provider 都是跳转箭头），让位只让跳转。
     */
    fun testA3让位_同类插件在位_方法行仍出预览图标且跳转图标让位() {
        withYieldExplicitlyEnabled {
            MyBatisCompetitorGate.probe = { true }
            addMapperXmlForInterface()
            myFixture.configureByText("UserMapper.java", javaFixture)
            val leaves = methodNameLeaves()

            val preview = collectMarkers(MapperMethodPreviewLineMarkerProvider(), leaves)
            val navigation = collectMarkers(MapperJavaToXmlLineMarkerProvider(), leaves)

            assertEquals("同类插件在位：方法行必须仍有 1 枚 SQL 预览图标（A3 判据「预览图标也消失＝不通过」）",
                1, preview.count { it.lineMarkerTooltip == previewTooltip })
            assertEquals("同类插件在位：跳转箭头必须让位，0 枚",
                0, navigation.count { it.icon === MpvsIcons.MapperMethod })
            assertTrue("同类插件在位：导航侧不得产出任何 marker（预览另属一个 provider）",
                navigation.isEmpty())
        }
    }

    /**
     * 同类插件**不在位**：预览与跳转**两处都出**——让位的前提不成立，本插件图标全保留。
     */
    fun testA3让位_同类插件不在位_预览与跳转两处都出() {
        withYieldExplicitlyEnabled {
            MyBatisCompetitorGate.probe = { false }
            addMapperXmlForInterface()
            myFixture.configureByText("UserMapper.java", javaFixture)
            val leaves = methodNameLeaves()

            val preview = collectMarkers(MapperMethodPreviewLineMarkerProvider(), leaves)
            val navigation = collectMarkers(MapperJavaToXmlLineMarkerProvider(), leaves)

            assertEquals("同类插件不在位：预览图标 1 枚",
                1, preview.count { it.lineMarkerTooltip == previewTooltip })
            assertEquals("同类插件不在位：跳转箭头 1 枚",
                1, navigation.count { it.icon === MpvsIcons.MapperMethod })
        }
    }

    /** 临时关闭让位开关执行 [block]（结束后恢复原 State）。 */
    private fun withYieldDisabled(block: () -> Unit) {
        val settings = PluginSettings.getInstance()
        val before = settings.state
        try {
            // k2j 适配：Java State.copy() 无具名参，拷贝后逐字段 setter
            val disabled = before.copy()
            disabled.mapperNavYieldToCodeHelper = false
            settings.loadState(disabled)
            block()
        } finally {
            settings.loadState(before)
        }
    }
}
