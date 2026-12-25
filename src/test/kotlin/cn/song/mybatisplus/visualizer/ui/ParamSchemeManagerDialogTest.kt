package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * R22 T-04：[ParamSchemeManagerDialog] 行为测试（headless，输入/确认对话框经 `*ForTest` 缝旁路）。
 *
 * 覆盖：列表形态（默认方案恒首位）/ 另存为（快照由 snapshotProvider 注入）/ 重命名 / 删除 /
 * 默认方案保护 / 状态行分流。DimensionServiceKey 常量断言钉住 O-80 形态
 * 一并以常量断言钉住——照抄 SqlSuppressManagerDialog 形态防自创回归。
 */
class ParamSchemeManagerDialogTest : BasePlatformTestCase() {

    private lateinit var cache: ParamHistoryCache
    private var changedCount = 0
    private var dialog: ParamSchemeManagerDialog? = null

    /** 快照注入桩：返回固定 (key, params)；null 模拟「当前无预览可存」。 */
    private var snapshotStub: Pair<String, Map<String, String>>? =
        "stmt-key" to mapOf("id" to "1", "__chk__:flag" to "0")

    override fun setUp() {
        super.setUp()
        // O-97 治理（T-TestPerf15）：进态恢复出厂默认，截断跨类全局设置态泄漏
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        runCatching { PluginSettings.getInstance().state.formatSql = false }
        cache = ParamHistoryCache()
        cache.clear()
        changedCount = 0
    }

    override fun tearDown() {
        runCatching { dialog?.dispose() }
        dialog = null
        runCatching { cache.clear() }
        runCatching { PluginSettings.getInstance().state.formatSql = true }
        super.tearDown()
    }

    /** bundle 取值（断言与文案同源，免硬编码中文受运行 locale 摆布）。 */
    private fun bundle(key: String, vararg args: String): String = MpSqlVisualizerBundle.message(key, *args)

    private fun openDialog(): ParamSchemeManagerDialog {
        val d = ParamSchemeManagerDialog(
            project,
            cache,
            snapshotProvider = { snapshotStub },
            onSchemesChanged = { changedCount++ },
        )
        dialog = d
        return d
    }

    fun testT04_列表形态_默认方案恒首位() {
        cache.saveAsScheme("边界流", "stmt-key", mapOf("id" to "1"))
        val d = openDialog()
        assertEquals("列表 = 默认方案 + 命名方案", 2, d.schemeCountForTest())
        assertEquals("首位应为默认方案（空串内部名）", ParamHistoryCache.DEFAULT_SCHEME, d.schemeNameAtForTest(0))
        assertEquals("第二位应为命名方案", "边界流", d.schemeNameAtForTest(1))
        assertEquals("初始应选中激活方案", "边界流", d.selectedSchemeForTest())
        d.dispose()
    }

    fun testT04_默认方案保护_改名删除禁用与状态行() {
        cache.saveAsScheme("边界流", "stmt-key", mapOf("id" to "1"))
        val d = openDialog()
        d.selectSchemeForTest(ParamHistoryCache.DEFAULT_SCHEME) // 初始选中激活方案，显式切到默认方案
        // 首位 = 默认方案：重命名/删除按钮禁用（数据面 DEFAULT_PROTECTED 之外的 UI 层双保险）
        assertFalse("选中默认方案时重命名应禁用", d.renameEnabledForTest())
        assertFalse("选中默认方案时删除应禁用", d.deleteEnabledForTest())
        assertFalse("默认方案改名应拒绝", d.renameForTest("X"))
        assertEquals("状态行应提示保护", bundle("panel.scheme.dialog.defaultProtected"), d.statusTextForTest())
        d.dispose()
    }

    fun testT04_另存为_快照注入与回调() {
        val d = openDialog()
        assertTrue("另存为应成功", d.saveAsForTest("边界流"))
        assertEquals("状态行应确认保存", bundle("panel.scheme.dialog.saved", "边界流"), d.statusTextForTest())
        assertEquals("回调应触发一次", 1, changedCount)
        assertEquals("cache 应有新方案", listOf("边界流"), cache.schemeNames())
        assertEquals("另存应切换激活方案", "边界流", cache.activeSchemeName())
        assertEquals("快照应按注入内容落库", mapOf("id" to "1", "__chk__:flag" to "0"), cache.recallFromScheme("边界流", "stmt-key"))
        d.dispose()
    }

    fun testT04_另存为_重名与空名与无快照() {
        cache.saveAsScheme("边界流", "stmt-key", mapOf("id" to "1"))
        val d = openDialog()
        assertFalse("重名另存应拒绝", d.saveAsForTest("边界流"))
        assertEquals("状态行应提示重名", bundle("panel.scheme.dialog.duplicate"), d.statusTextForTest())
        assertFalse("空名另存应拒绝", d.saveAsForTest("   "))
        assertEquals("状态行应提示空名", bundle("panel.scheme.dialog.blank"), d.statusTextForTest())
        snapshotStub = null
        assertFalse("无快照另存应拒绝", d.saveAsForTest("新方案"))
        assertEquals("状态行应提示无快照", bundle("panel.scheme.dialog.noSnapshot"), d.statusTextForTest())
        assertEquals("回调不应触发", 0, changedCount)
        d.dispose()
    }

    fun testSaveAsRejectsDefaultReservedNameWithEmptyDefaultBucket() {
        assertEquals(0, cache.size())
        assertTrue(cache.schemeNames().isEmpty())
        val d = openDialog()
        for (name in listOf(ParamHistoryCache.DEFAULT_SCHEME, " \t ")) {
            assertFalse("默认保留名经规范化必须在写入前拒绝", d.saveAsForTest(name))
            assertEquals(bundle("panel.scheme.dialog.blank"), d.statusTextForTest())
        }
        assertEquals(0, changedCount)
        assertEquals(0, cache.size())
        assertTrue(cache.schemeNames().isEmpty())
        assertEquals(1, d.schemeCountForTest())
        assertEquals(ParamHistoryCache.DEFAULT_SCHEME, cache.activeSchemeFor("stmt-key"))
        assertEquals(
            "缓存层也必须拒绝默认保留名",
            ParamHistoryCache.SchemeOpResult.INVALID,
            cache.saveAsScheme(ParamHistoryCache.DEFAULT_SCHEME, "stmt-key", snapshotStub!!.second),
        )
        assertEquals(0, cache.size())
        assertTrue(cache.schemeNames().isEmpty())
    }

    fun testUI017_saveAsReusesNameForAnotherStatementWithoutOverwritingSnapshots() {
        val foreachKey = "UserMapper.selectByAnnotationForeach"
        val idKey = "UserMapper.selectByAnnotationId"
        val foreachSnapshot = mapOf("__fev__:ids" to "71,72,73")
        cache.saveAsScheme("UI-Shared", foreachKey, foreachSnapshot)
        cache.switchScheme(ParamHistoryCache.DEFAULT_SCHEME, foreachKey)
        snapshotStub = idKey to mapOf("id" to "91")
        val d = openDialog()
        assertEquals("其他方法的预设不应出现在当前列表", 1, d.schemeCountForTest())

        assertTrue("跨方法允许复用名称，输入首尾空白仍规范化", d.saveAsForTest(" UI-Shared "))
        assertEquals(bundle("panel.scheme.dialog.saved", "UI-Shared"), d.statusTextForTest())
        assertEquals(2, d.schemeCountForTest())
        assertEquals("UI-Shared", d.selectedSchemeForTest())
        assertEquals(listOf("UI-Shared"), cache.schemeNames())
        assertEquals(2, cache.schemeEntryCount("UI-Shared"))
        assertEquals(foreachSnapshot, cache.recallFromScheme("UI-Shared", foreachKey))
        assertEquals(mapOf("id" to "91"), cache.recallFromScheme("UI-Shared", idKey))
        assertEquals("另存不得切换其他方法的激活态", ParamHistoryCache.DEFAULT_SCHEME, cache.activeSchemeFor(foreachKey))
        assertEquals("UI-Shared", cache.activeSchemeFor(idKey))
        assertEquals(1, changedCount)

        snapshotStub = idKey to mapOf("id" to "92")
        assertFalse("当前方法重复另存仍应拒绝", d.saveAsForTest(" UI-Shared "))
        assertEquals(bundle("panel.scheme.dialog.duplicate"), d.statusTextForTest())
        assertEquals("拒绝不得触发回调", 1, changedCount)
        assertEquals(mapOf("id" to "91"), cache.recallFromScheme("UI-Shared", idKey))
        assertEquals(foreachSnapshot, cache.recallFromScheme("UI-Shared", foreachKey))

        val restored = ParamHistoryCache()
        assertEquals("跨方法快照持久化后仍各自保留", foreachSnapshot, restored.recallFromScheme("UI-Shared", foreachKey))
        assertEquals(mapOf("id" to "91"), restored.recallFromScheme("UI-Shared", idKey))
    }

    fun testUI017_saveAsReusesNameAtLimitAndKeepsNameWideRenameDelete() {
        repeat(ParamHistoryCache.MAX_SCHEME_COUNT) { i ->
            cache.saveAsScheme("S$i", "other-statement", mapOf("id" to "$i"))
        }
        val d = openDialog()
        assertEquals(1, d.schemeCountForTest())
        assertTrue("复用已有名称不占新名额，满额时也应成功", d.saveAsForTest("S0"))
        assertEquals(ParamHistoryCache.MAX_SCHEME_COUNT, cache.schemeNames().size)
        assertEquals(2, cache.schemeEntryCount("S0"))

        assertTrue("重命名仍作用同名全部语句", d.renameForTest("Shared-Renamed"))
        assertFalse(cache.hasScheme("S0"))
        assertEquals(mapOf("id" to "0"), cache.recallFromScheme("Shared-Renamed", "other-statement"))
        assertEquals(snapshotStub!!.second, cache.recallFromScheme("Shared-Renamed", "stmt-key"))
        assertTrue("删除仍作用同名全部语句", d.deleteForTest())
        assertFalse(cache.hasScheme("Shared-Renamed"))
        assertEquals(1, d.schemeCountForTest())
    }

    fun testF49_另存为_方案个数上限状态行() {
        repeat(ParamHistoryCache.MAX_SCHEME_COUNT) { i ->
            cache.saveAsScheme("S$i", "stmt-key", mapOf("id" to "$i"))
        }
        val d = openDialog()
        assertFalse("达上限后另存应拒绝", d.saveAsForTest("溢出方案"))
        assertEquals(
            "状态行应提示上限",
            bundle("panel.scheme.dialog.limitReached", ParamHistoryCache.MAX_SCHEME_COUNT.toString()),
            d.statusTextForTest(),
        )
        assertEquals("回调不应触发", 0, changedCount)
        assertFalse("被拒方案不应入库", cache.hasScheme("溢出方案"))
        d.dispose()
    }

    fun testT04_重命名_成功与重名拒绝() {
        cache.saveAsScheme("A", "stmt-key", mapOf("id" to "1"))
        val d = openDialog()
        d.selectSchemeForTest("A")
        assertTrue("重命名应成功", d.renameForTest("A2"))
        assertEquals("状态行应确认重命名", bundle("panel.scheme.dialog.renamed", "A2"), d.statusTextForTest())
        assertEquals("cache 应只剩新名", listOf("A2"), cache.schemeNames())
        assertEquals("回调应触发（另存1次未发生，重命名1次）", 1, changedCount)
        d.selectSchemeForTest("A2")
        assertFalse("重命名到已存在名应拒绝", d.renameForTest("A2"))
        assertEquals("状态行应提示重名", bundle("panel.scheme.dialog.duplicate"), d.statusTextForTest())
        d.dispose()
    }

    fun testT04_删除_确认后移除且回调() {
        cache.saveAsScheme("A", "stmt-key", mapOf("id" to "1"))
        cache.switchScheme(ParamHistoryCache.DEFAULT_SCHEME)
        cache.saveAsScheme("B", "stmt-key", mapOf("id" to "2"))
        val d = openDialog()
        d.selectSchemeForTest("B")
        assertTrue("删除应成功", d.deleteForTest())
        assertEquals("状态行应确认删除", bundle("panel.scheme.dialog.deleted", "B"), d.statusTextForTest())
        assertEquals("cache 应移除 B", listOf("A"), cache.schemeNames())
        assertEquals("删除激活方案后激活应归位默认方案", ParamHistoryCache.DEFAULT_SCHEME, cache.activeSchemeName())
        assertEquals("回调应触发", 1, changedCount)
        d.dispose()
    }

    fun testT04_UI形态契约_照抄SqlSuppressManagerDialog() {
        // isResizable 断言缺席：DialogWrapper.isResizable 委托 peer 的 Window，
        // headless 未 show 恒 false（环境受限未验证）——真机走查覆盖（isResizable=true
        // + getDimensionServiceKey 与 SqlSuppressManagerDialog O-80 同款形态）
        val d = openDialog()
        assertEquals(
            "DimensionService 键应对齐设计定稿",
            "sqlv.paramscheme.manager.dialog",
            d.dimensionServiceKeyForTest(),
        )
        d.dispose()
    }

    fun testT04_DimensionService_旧键尺寸位置迁移到新键() {
        val service = com.intellij.openapi.util.DimensionService.getInstance()
        val legacyKey = "mpsv.paramscheme.manager.dialog"
        val newKey = "sqlv.paramscheme.manager.dialog"
        val legacySize = java.awt.Dimension(512, 333)
        val legacyLocation = java.awt.Point(77, 88)
        service.setSize(legacyKey, legacySize)
        service.setLocation(legacyKey, legacyLocation)
        val expectedSize = service.getSize(legacyKey)
        val expectedLocation = service.getLocation(legacyKey)
        try {
            val d = openDialog()
            assertEquals("迁移后返回新键", newKey, d.dimensionServiceKeyForTest())
            assertEquals("老用户尺寸须继承", expectedSize, service.getSize(newKey))
            assertEquals("老用户位置须继承", expectedLocation, service.getLocation(newKey))
            d.dispose()
        } finally {
            service.setSize(legacyKey, null)
            service.setLocation(legacyKey, null)
            service.setSize(newKey, null)
            service.setLocation(newKey, null)
        }
    }
}
