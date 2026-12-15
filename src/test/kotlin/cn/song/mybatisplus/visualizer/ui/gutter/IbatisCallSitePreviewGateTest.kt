package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

/**
 * T-CallSitePreview（车道 A 实现侧的验收锚）：调用处预览图标的**开关矩阵**与两条硬边界。
 *
 * 为什么单独一条而不是并进 C 车道的用例矩阵：本类的存在理由只有一个——让「默认关闭」这条
 * 承诺**可证伪**。计划 §七 N1 的判据是「开关 `callSiteSqlPreviewEnabled = false`（默认）时调用行
 * 0 枚」，但只断言「0 枚」在夹具里天然成立（判定链任何一环断掉都是 0 枚）——那种绿灯是空绿。
 * 故本类把**同一条语料的正反两面**成对钉住：
 *
 * | 用例 | 变量 | 期望 |
 * |---|---|---|
 * | [test开启后_调用行出图标且指向体内那条语句] | 开关 = true | 调用行 **1 枚**，锚＝被调方法名 identifier，tooltip 点名语句 id |
 * | [test默认关闭_调用行零图标] | 开关 = false（出厂默认） | 调用行 **0 枚** |
 * | [test入口方法名调用不出图标_与定义处互斥] | 调用名 ∈ `STATEMENT_ENTRY_METHODS` / 体内无 DAO 调用 | 都 **0 枚**（不制造双图标、不制造假图标） |
 * | [testdumb窗不产出] | `isDumbProvider = true` | **0 枚**（与定义处的乐观产出刻意不同，计划 §七 N8） |
 *
 * 没有「开启后 1 枚」这条正例，其余三条全都可以靠「判定链整条断掉」通过——所以四条必须同存。
 * 反向自证：把 provider 里的 `callSiteSqlPreviewEnabled` 门删掉 → 第 2 条恰红。
 *
 * 夹具口径与 [IbatisNavigationLineMarkerProvidersTest] 同源（不自动加载 plugin.xml 的 EP，直接驱动
 * provider 实例；EP 接线由 [LineMarkerProviderRegistrationTest] 钉住）。
 */
class IbatisCallSitePreviewGateTest : BasePlatformTestCase() {

    private val callSite = IbatisCallSitePreviewLineMarkerProvider()

    override fun setUp() {
        super.setUp()
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        // G0 项目门在夹具里没有真实 iBatis classpath/索引面：测试缝直接判真，把变量留给被测的三道门
        IbatisCallSitePreviewLineMarkerProvider.projectHasIbatisProvider = { true }
        val state = PluginSettings.getInstance().state
        state.showGutterIcon = true
        state.gutterGroupMapperXml = true
        state.ibatisXmlEnabled = true
        state.callSiteSqlPreviewEnabled = true
    }

    override fun tearDown() {
        try {
            IbatisCallSitePreviewLineMarkerProvider.resetForTest()
            val state = PluginSettings.getInstance().state
            state.showGutterIcon = true
            state.gutterGroupMapperXml = true
            state.ibatisXmlEnabled = true
            state.callSiteSqlPreviewEnabled = false
            IbatisXmlStatementTargets.lookupOverrideForTest = null
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 夹具（用户截图形态：调用方 + 实体类 + sqlMap）
    // ------------------------------------------------------------------

    private fun addSqlMap(): PsiFile = myFixture.addFileToProject(
        "sqlmap/Bs.xml",
        """
        <sqlMap namespace="user">
          <select id="qOpGuideModelByName">SELECT MODEL_NAME FROM bs_OpGuideModel_bict WHERE MODEL_NAME = #MODEL_NAME#</select>
        </sqlMap>
        """.trimIndent(),
    )

    /** 实体类：无注解、名字像实体，体内一条 iBatis 调用（`plainHelper` 体内无调用，作负例）。 */
    private fun addEntity(): PsiFile = myFixture.addFileToProject(
        "com/demo/R2954Entity.java",
        """
        package com.demo;
        public class R2954Entity {
            private Object baseDao;
            public Object qryOpGuideModelByName(Object in) {
                return baseDao.queryForObject("user.qOpGuideModelByName", in);
            }
            public Object plainHelper(Object in) {
                return in;
            }
        }
        """.trimIndent(),
    )

    /** 调用方（用户想要的锚点行在这里）。 */
    private fun addCaller(): PsiFile = myFixture.addFileToProject(
        "com/demo/R2954AoImp.java",
        """
        package com.demo;
        public class R2954AoImp {
            private R2954Entity r2954Entity;
            public Object run(Object in) {
                Object out = r2954Entity.qryOpGuideModelByName(in);
                Object plain = r2954Entity.plainHelper(in);
                return out == null ? plain : out;
            }
        }
        """.trimIndent(),
    )

    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    /** 正例（没有它，本类其余三条都能靠「判定链整条断掉」空绿）。 */
    fun test开启后_调用行出图标且指向体内那条语句() {
        addSqlMap()
        addEntity()
        val caller = addCaller()
        val expectedAnchor = callName(caller, "qryOpGuideModelByName")

        val markers = markers(callSite, caller)

        assertEquals("开关开启后调用行应恰有 1 枚预览图标：${markers.map { it.lineMarkerTooltip }}", 1, markers.size)
        val marker = markers.single()
        assertSame(
            "锚必须是被调方法名的叶子 identifier（图标才会落在调用行左侧）",
            expectedAnchor,
            marker.element,
        )
        assertSame(
            "图标复用定义处/XML 语句行同一枚预览图标",
            IbatisXmlGutterLineMarkerProvider.SQL_PREVIEW_ICON,
            marker.icon,
        )
        val tooltip = marker.lineMarkerTooltip ?: ""
        assertTrue(
            "单条 tooltip 必须点名体内那条语句的 id（用户据此认出是哪条语句）：$tooltip",
            tooltip.contains("qOpGuideModelByName"),
        )
        assertEquals(
            "单条走 gutter.callSitePreview.tooltip（多参键只在多条时用）",
            MpSqlVisualizerBundle.message("gutter.callSitePreview.tooltip", "user.qOpGuideModelByName"),
            tooltip,
        )
    }

    /**
     * N1：出厂默认关闭 ⇒ 调用行 0 枚。
     *
     * 反向自证锚：删掉 provider 的 `callSiteSqlPreviewEnabled` 门（或把它改成默认放行）→ 本用例恰红。
     */
    fun test默认关闭_调用行零图标() {
        addSqlMap()
        addEntity()
        val caller = addCaller()
        PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = false

        assertEquals(
            "默认关闭时调用行必须 0 枚（R2「不改变默认行为」）：" +
                "${markers(callSite, caller).map { it.lineMarkerTooltip }}",
            0,
            markers(callSite, caller).size,
        )
    }

    /**
     * G2 互斥（不制造双图标）＋ 体内无 DAO 调用（不制造假图标）。
     *
     * 实体类文件里 `baseDao.queryForObject("…")` 那一行由定义处 provider
     * （[IbatisJavaToXmlLineMarkerProvider]）认领；`plainHelper` 体内没有任何 iBatis 调用，
     * 它的调用行也不该出图标。两者都必须由本 provider 判 0 枚。
     */
    fun test入口方法名调用不出图标_与定义处互斥() {
        addSqlMap()
        val entity = addEntity()
        val caller = addCaller()

        assertEquals(
            "入口方法名（queryForObject）的调用已由定义处 provider 认领，本 provider 不得再认领（否则同一行双图标）",
            0,
            markers(callSite, entity).size,
        )
        assertEquals(
            "体内无 iBatis 调用的普通方法（plainHelper）调用行不得出图标",
            0,
            markers(callSite, caller).filter { it.element === callName(caller, "plainHelper") }.size,
        )
    }

    /** N8：dumb 窗整趟不产出（与定义处的乐观产出刻意不同，理由见 provider 类 KDoc）。 */
    fun testdumb窗不产出() {
        addSqlMap()
        addEntity()
        val caller = addCaller()
        IbatisCallSitePreviewLineMarkerProvider.isDumbProvider = { true }

        assertEquals(
            "dumb 窗必须 0 枚（resolve 不可靠，乐观产出会指向错方法）",
            0,
            markers(callSite, caller).size,
        )
    }

    // ------------------------------------------------------------------
    // P5 密度门（D5 收口：实测 P2/P3 超标后补的兜底门）
    // ------------------------------------------------------------------

    /**
     * 候选数**超过**阈值 ⇒ 整趟放弃（不是「尾部不出图标」）。
     *
     * 反向自证锚：把 `collectSlowLineMarkers` 里的密度门整段删掉 → 本用例恰红。
     * 夹具的调用方有两个候选（`qryOpGuideModelByName` + `plainHelper`），阈值给 1 即超限。
     */
    fun test密度门_候选数超上限整趟零图标() {
        addSqlMap()
        addEntity()
        val caller = addCaller()
        IbatisCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 1 }

        assertEquals(
            "候选调用数 > 上限时必须整趟放弃（半残形态无法解释「为什么只有前 N 个调用有图标」）",
            0,
            markers(callSite, caller).size,
        )
    }

    /** 候选数**等于**阈值 ⇒ 照常产出（门是 `>` 不是 `>=`，边界不算超限）。 */
    fun test密度门_候选数等于上限照常产出() {
        addSqlMap()
        addEntity()
        val caller = addCaller()
        IbatisCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 2 }

        assertEquals("候选数等于上限不属于超限", 1, markers(callSite, caller).size)
    }

    /** 阈值 0 ＝关闭密度门（真机 A/B 回退通道）：超限语料照常产出。 */
    fun test密度门_阈值零关闭密度门() {
        addSqlMap()
        addEntity()
        val caller = addCaller()
        IbatisCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 0 }

        assertEquals("阈值 0 表示关闭密度门（回退通道）", 1, markers(callSite, caller).size)
    }

    // ------------------------------------------------------------------
    // 驱动
    // ------------------------------------------------------------------

    /** 慢趟驱动（与 [IbatisNavigationLineMarkerProvidersTest.allMarkers] 同口径：逐叶子喂元素）。 */
    private fun markers(provider: LineMarkerProvider, file: PsiFile): List<LineMarkerInfo<*>> {
        val elements = PsiTreeUtil.collectElements(file) { it.firstChild == null }.toMutableList()
        val result = mutableListOf<LineMarkerInfo<*>>()
        provider.collectSlowLineMarkers(elements, result)
        return result
    }

    /** 方法名为 [methodName] 的调用的方法名 identifier（本 provider 的锚）。 */
    private fun callName(file: PsiFile, methodName: String): PsiElement? =
        PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
            .firstOrNull { it.methodExpression.referenceName == methodName }
            ?.methodExpression?.referenceNameElement
}
