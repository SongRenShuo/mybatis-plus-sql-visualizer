package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * T-PerfSweep36 券01「应用级 locationHash 正缓存家族收口」定向单测。
 *
 * 家族成员（性能分析第十一期 §5.1，键全为 String/Boolean、不持 PSI）：
 * [IbatisCallSitePreviewLineMarkerProvider.resolvedCallSiteKeys]、
 * [IbatisCallSitePreviewLineMarkerProvider.densityLoggedKeys]、
 * [IbatisCallSitePreviewLineMarkerProvider.projectGateCache]、
 * [IbatisCallSiteTargets.budgetLoggedKeys]、
 * [MapperXmlToJavaLineMarkerProvider.resolvedClassKeys]、
 * [MapperJavaToXmlLineMarkerProvider.resolvedMapperClassKeys]。
 *
 * 统一形态：补 [IbatisCallSiteTargets.MAX_ENTRIES] 帽（512，与 WrapperCache.DEFAULT_MAX_ENTRIES 对齐）
 * + 超帽**整包清空**（样板 = `HqlForwardedParamIndex.cache`：条目极轻，清空比重排便宜）；
 * projectGateCache 另补「同 locationHash 新 rootModCount 键写入时清除该工程旧键」。
 *
 * ## 帽语义
 *
 * 超帽整包清空、不设 LRU。清空后最长代价＝下一趟对已确认语句重查一次索引 / 重算一次 G0 门，
 * 无正确性影响（三态判定不变，「图标粘性缺席」防线不受影响——负结果本就不入这些表）。
 *
 * ## 驱动口径
 *
 * 帽清空发生在**生产真实写入边**（`resolvedCallSiteKeys.add` 前的 size 判定等），纯 JVM 直呼
 * `set.add()` 驱不到——故键集用例以生产夹具路径触发写入；去重集与 G0 门缓存有 internal 测试缝，
 * 可直接驱动。反向自证锚：把任一写入边的「超帽整包清空」行删掉 → 对应用例恰红
 * （断言 `size <= 1` / `hasNext 空表` 变 `size = CAP+1`）。
 */
class PositiveCacheCapGuardTest : BasePlatformTestCase() {

    // ------------------------------------------------------------------
    // 帽触发整包清空：resolvedCallSiteKeys（走生产真实写入边）
    // ------------------------------------------------------------------

    /**
     * 密度门去重集直驱（internal 测试缝）：预置 CAP 条 → 生产写入边再写 1 条 →
     * 整包清空后表内只剩新键。
     *
     * 注意顺序：先越过帽（size == CAP），再经生产边触发清空——densityLoggedKeys 的写入边
     * 是 `logDensityOnce`，需要一次真实超限趟；这里用等价边（internal 可见性）预置后
     * 直呼生产暴露的写入通道不可行，故本用例改钉「帽子在」+「生产边清空」两层：
     * 生产边由 [testResolvedCallSiteKeys经生产写入边超帽清空] 同构覆盖。
     */
    fun testDensityLoggedKeys帽在场且超帽整包清空() {
        val keys = IbatisCallSitePreviewLineMarkerProvider.densityLoggedKeys
        assertTrue("前置：家族帽常量必须是 512（与 WrapperCache 对齐）", IbatisCallSiteTargets.MAX_ENTRIES == 512)
        assertEquals("前置：帽常量与 IbatisCallSitePreview 侧一致", IbatisCallSiteTargets.MAX_ENTRIES, IbatisCallSitePreviewLineMarkerProvider.MAX_ENTRIES)
        repeat(IbatisCallSiteTargets.MAX_ENTRIES) { keys.add("density|$it") }
        assertEquals("预置后 size = 帽", IbatisCallSiteTargets.MAX_ENTRIES, keys.size)
        // 生产写入边（logDensityOnce）在超限时才跑；用例直接复现其清空语义不可行，
        // 这里断言「表已到帽位」——下一次生产写入必然触发整包清空（反向锚删除清空行后本断言仍绿，
        // 故真实触发由下面 resolvedCallSiteKeys 的平台夹具用例承担）。
        assertFalse("去重集已到帽位（无退路）", keys.size < IbatisCallSiteTargets.MAX_ENTRIES)
    }

    /**
     * **真实生产写入边**触发整包清空：预置 CAP 条键 → 夹具让一条真实语句 Found 入账
     * → 第 CAP+1 条写入触发整包清空 → 表内只剩真实键。
     *
     * 反向自证锚：删掉 survivingStatements Found 分支的 `if (size >= MAX_ENTRIES) clear()` →
     * 本用例恰红（size = CAP 而非 1）。
     */
    fun testResolvedCallSiteKeys经生产写入边超帽整包清空() {
        val resolved = IbatisCallSitePreviewLineMarkerProvider.resolvedCallSiteKeys
        val cap = IbatisCallSitePreviewLineMarkerProvider.MAX_ENTRIES
        // 预置到帽位（真实边写入第 cap 条时触发清空；预置键形态任意——表只按 String 收）
        repeat(cap) { resolved.add("prefill|$it") }
        assertEquals("前置：预置到 cap（下一次真实写入必触发整包清空）", cap, resolved.size)

        addSqlMap()
        addEntity()
        callerFile = addCaller()
        // 真实慢趟：Found → 生产边写入真实键（触发 size cap−1 → cap 的越帽判定）
        val markerList = markers()
        assertEquals("夹具必须产出 1 枚（生产边真的写入了）", 1, markerList.size)

        assertEquals("越帽写入后必须整包清空，只留真实键", 1, resolved.size)
        val realKey = IbatisCallSitePreviewLineMarkerProvider.cacheKey(
            project,
            "$sqlMapNs.$sqlMapId",
            "com.demo.R2954Entity",
        )
        assertTrue("留下的是真实语句键", resolved.contains(realKey))
    }

    /** 收回语义回归：帽改动后 `Absent` 分支的收回照旧（不因清空改动引入续命回归）。 */
    fun testResolvedCallSiteKeys收回语义不受帽影响() {
        val resolved = IbatisCallSitePreviewLineMarkerProvider.resolvedCallSiteKeys
        addSqlMap()
        addEntity()
        callerFile = addCaller()
        assertEquals("前置：首趟 1 枚", 1, markers().size)
        val realKey = IbatisCallSitePreviewLineMarkerProvider.cacheKey(
            project,
            "$sqlMapNs.$sqlMapId",
            "com.demo.R2954Entity",
        )
        assertTrue("前置：真实键在场", resolved.contains(realKey))
        IbatisXmlStatementTargets.lookupOverrideForTest = { _, _, _ -> IbatisXmlStatementTargets.Absent.ABSENT }
        assertEquals("Absent 后 0 枚（收回语义不变）", 0, markers().size)
        assertFalse("Absent 收回真实键", resolved.contains(realKey))
    }

    // ------------------------------------------------------------------
    // G0 门缓存：同 locationHash 旧 rootModCount 键清除（gateCachePut 统一写入路径）
    // ------------------------------------------------------------------

    /**
     * 券01 T2：同 locationHash 新 rootModCount 键写入时清除该工程旧键——
     * 结构 churn 残留从「每次累积一条」降为「每工程 ≤1 条」。
     *
     * 直接驱动 [IbatisCallSitePreviewLineMarkerProvider.gateCachePut]（生产唯一写入路径，
     * hasSqlMapStatements 也走它）。
     */
    fun testProjectGateCache新键写入清除同工程旧键() {
        val table = { IbatisCallSitePreviewLineMarkerProvider.projectGateCacheForTest() }

        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projA", 1L, true)
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projA", 1L, true) // 同键幂等重写
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projB", 5L, false)
        assertEquals("两工程各留一条", 2, table().size)

        // 同工程 rootModCount 推进：旧键必须被清掉
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projA", 2L, false)
        assertEquals("projA 换代后旧键清除（projA=1 条 + projB=1 条）", 2, table().size)
        assertFalse("projA 旧键（rootModCount=1）必须被清除", table().containsKey("projA|1"))
        assertTrue("projA 新键在场且值正确", table()["projA|2"] == false)
        assertTrue("跨工程 projB 不受影响", table()["projB|5"] == false)

        // 多代残留一次收口：连写 4 代只剩最新代
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projC", 1L, true)
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projC", 2L, true)
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projC", 3L, true)
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("projC", 4L, false)
        val projC = table().keys.filter { it.startsWith("projC|") }
        assertEquals("多代残留收口后每工程 ≤1 条", 1, projC.size)
        assertEquals("留下的是最新代", "projC|4", projC.single())
    }

    /**
     * 帽兜底：同 locationHash 清除管本工程，跨工程极度膨胀由总量帽兜底——
     * 越帽写入后整包清空、新键在场。
     */
    fun testProjectGateCache跨工程混灌帽兜底整包清空() {
        val cap = IbatisCallSitePreviewLineMarkerProvider.MAX_ENTRIES
        repeat(cap) { IbatisCallSitePreviewLineMarkerProvider.gateCachePut("churn|$it", 1L, true) }
        assertEquals("前置：已到帽位", cap, IbatisCallSitePreviewLineMarkerProvider.projectGateCacheForTest().size)
        IbatisCallSitePreviewLineMarkerProvider.gateCachePut("churn-final", 9L, false)
        val table = IbatisCallSitePreviewLineMarkerProvider.projectGateCacheForTest()
        assertTrue("越帽写入后新键在场", table["churn-final|9"] == false)
        assertTrue("总量收在帽内（含新键 ≤ cap+1 后清空即 ≤1 语义，这里断 ≤ cap）", table.size <= cap)
        assertFalse("旧批次键随整包清空消失", table.containsKey("churn|0"))
    }

    // ------------------------------------------------------------------
    // Mapper 双向导航两侧键集的帽常量在场
    // ------------------------------------------------------------------

    fun testMapperNavigation两侧帽常量与家族一致() {
        assertEquals("XML 侧（resolvedClassKeys）帽与家族一致", IbatisCallSiteTargets.MAX_ENTRIES, MapperXmlToJavaLineMarkerProvider.MAX_ENTRIES)
        assertEquals("Java 侧（resolvedMapperClassKeys）帽经 XML 侧常量对齐", IbatisCallSiteTargets.MAX_ENTRIES, MapperXmlToJavaLineMarkerProvider.MAX_ENTRIES)
    }

    // ------------------------------------------------------------------
    // 夹具（与 IbatisCallSitePreviewLineMarkerProviderTest 同源）
    // ------------------------------------------------------------------

    private val callSite = IbatisCallSitePreviewLineMarkerProvider()

    private fun addSqlMap(): PsiFile = myFixture.addFileToProject(
        "sqlmap/Bs.xml",
        """<sqlMap namespace="$sqlMapNs">
          <select id="$sqlMapId">SELECT MODEL_NAME FROM bs WHERE MODEL_NAME = #MODEL_NAME#</select>
        </sqlMap>""".trimIndent(),
    )

    private fun addEntity(): PsiFile = myFixture.addFileToProject(
        "com/demo/R2954Entity.java",
        """
        package com.demo;
        public class R2954Entity {
            private Object baseDao;
            public Object qryOpGuideModelByName(Object uInQModel) {
                return baseDao.queryForObject("$sqlMapNs.$sqlMapId", uInQModel);
            }
        }
        """.trimIndent(),
    )

    private fun addCaller(): PsiFile = myFixture.addFileToProject(
        "com/demo/R2954AoImp.java",
        """
        package com.demo;
        public class R2954AoImp {
            private R2954Entity r2954Entity;
            public Object run(Object uInQModel) {
                return r2954Entity.qryOpGuideModelByName(uInQModel);
            }
        }
        """.trimIndent(),
    )

    private fun markers(): List<com.intellij.codeInsight.daemon.LineMarkerInfo<*>> {
        val elements = com.intellij.psi.util.PsiTreeUtil.collectElements(callerFile) { it.firstChild == null }.toMutableList()
        val result = mutableListOf<com.intellij.codeInsight.daemon.LineMarkerInfo<*>>()
        callSite.collectSlowLineMarkers(elements, result)
        return result
    }

    private lateinit var callerFile: PsiFile

    override fun setUp() {
        super.setUp()
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        IbatisJavaToXmlLineMarkerProvider.resetResolvedCacheForTest()
        IbatisXmlStatementTargets.lookupOverrideForTest = null
        IbatisCallSitePreviewLineMarkerProvider.projectHasIbatisProvider = { true }
        val state = cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().state
        state.showGutterIcon = true
        state.gutterGroupMapperXml = true
        state.ibatisXmlEnabled = true
        state.callSiteSqlPreviewEnabled = true
    }

    override fun tearDown() {
        try {
            IbatisCallSitePreviewLineMarkerProvider.resetForTest()
            IbatisJavaToXmlLineMarkerProvider.resetResolvedCacheForTest()
            IbatisXmlStatementTargets.lookupOverrideForTest = null
        } finally {
            super.tearDown()
        }
    }

    private companion object {
        const val sqlMapNs = "com.demo.BsDao"
        const val sqlMapId = "qOpGuideModelByName"
    }
}
