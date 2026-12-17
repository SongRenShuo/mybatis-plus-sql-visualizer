package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * [HqlForwardedCallSiteGutterLineMarkerProvider]（T-HqlPassthroughPreview 券2 / D1 调用处锚点）**成本取证**。
 *
 * 为什么不用行为断言：本通道的成本退化（每 leaf 重算、缓存失效、callee 体反复扫）**不改变图标数量**，
 * 行为用例永远绿。判据只能读生产侧的自增计数缝（`resolveCalls` / `calleeBodyScans` / `candidateCalls`），
 * 范式同 [CustomDaoHqlLocatePathCostTest]（T-PerfSweep35 券01）。
 *
 * 场景（对齐计划 §五 的 P2/P3 预算口径）：约 2000 行、1600+ 调用点的大文件，其中每方法一个「HQL 局部变量 →
 * 泛型 helper 调用」。钉住四件事：
 *  1. `resolveMethod()` **只对「实参能静态求成 HQL」的调用发生**（①.5 求值闸），且每次恰好 1 次；
 *  2. 被调方法体**首趟只扫 1 次**（100+ 个调用点共用同一 callee，其余走正缓存）；
 *  3. **稳态第二趟 callee 体扫描 = 0**（缓存全命中），但 resolve 次数不变（结论：resolve 是主成本项）；
 *  4. 两趟图标数一致（缓存不影响产出）。
 *
 * 墙钟只记读数、只做**极宽松**的失控护栏（CI 机器负载不可控，不拿它当判据；数值回填计划册 §五）。
 */
class HqlForwardedCallSiteCostTest : BasePlatformTestCase() {

    /** 夹具读数（实测，回填计划册）。 */
    private companion object {
        const val METHOD_COUNT = 180
        const val PLAIN_CALLS_PER_METHOD = 8
    }

    private var savedGutter: Boolean? = null
    private var savedJpaHqlGroup: Boolean? = null
    private var savedCallSitePreview: Boolean? = null

    override fun setUp() {
        super.setUp()
        savedGutter = PluginSettings.getInstance().state.showGutterIcon
        savedJpaHqlGroup =
            PluginSettings.getInstance().state.gutterGroupJpaHql
        // 通道开关＝设置项（默认关）：成本读数必须在通道打开时才有意义
        savedCallSitePreview = PluginSettings.getInstance().state.callSiteSqlPreviewEnabled
        PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = true
        HqlForwardedCallSiteGutterLineMarkerProvider.resetCostCountersForTest()
    }

    override fun tearDown() {
        PluginSettings.getInstance().state.showGutterIcon = savedGutter ?: true
        PluginSettings.getInstance().state.gutterGroupJpaHql =
            savedJpaHqlGroup ?: true
        PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = savedCallSitePreview ?: false
        super.tearDown()
    }

    /**
     * 大文件夹具：每方法 1 个「HQL 局部变量 → helper(h, names, values)」+ N 个无实参调用（不构成候选）。
     *
     * helper 体里是 `dao.findByQuery(hql, names, values)`——`hql` 是形参，正是本通道要处理的形态。
     */
    private fun buildBigFile(): PsiJavaFile {
        val sb = StringBuilder()
        sb.append("class Big {\n")
        sb.append("    Object dao;\n")
        sb.append("    void helper(String hql, String[] names, Object[] values) {\n")
        sb.append("        dao.findByQuery(hql, names, values);\n")
        sb.append("    }\n")
        sb.append("    void tick(String v) { }\n")
        repeat(METHOD_COUNT) { i ->
            sb.append("    void m$i(String key) {\n")
            sb.append("        String h = \"from WmsDock where code = :code and seq = $i\";\n")
            sb.append("        helper(h, new String[]{\"code\"}, new Object[]{key});\n")
            repeat(PLAIN_CALLS_PER_METHOD) { sb.append("        tick(key);\n") }
            sb.append("    }\n")
        }
        sb.append("}\n")
        myFixture.configureByText("Big.java", sb.toString())
        return myFixture.file as PsiJavaFile
    }

    /** 平台喂给 `collectSlowLineMarkers` 的元素表——**在计时之外构建**（真实 daemon 里由平台提供）。 */
    private fun slowPassElements(file: PsiJavaFile): MutableList<PsiElement> =
        PsiTreeUtil.collectElements(file) { true }.toMutableList()

    private fun slowPass(elements: MutableList<PsiElement>): List<LineMarkerInfo<*>> {
        val provider = HqlForwardedCallSiteGutterLineMarkerProvider()
        val result = ArrayList<LineMarkerInfo<*>>()
        provider.collectSlowLineMarkers(elements, result)
        return result
    }

    private fun totalCalls(file: PsiJavaFile): Int =
        PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java).size

    fun test成本读数_首趟只扫一次体_稳态零扫描() {
        val file = buildBigFile()
        val index = project.getService(HqlForwardedParamIndex::class.java)
        index.resetForTest()

        val totalCallSites = totalCalls(file)
        val lineCount = myFixture.editor.document.lineCount
        val elements = slowPassElements(file) // 计时外构建（口径见 slowPassElements KDoc）

        // ---------- 首趟 ----------
        HqlForwardedCallSiteGutterLineMarkerProvider.resetCostCountersForTest()
        val firstStart = System.nanoTime()
        val firstMarkers = slowPass(elements)
        val firstMs = (System.nanoTime() - firstStart) / 1_000_000
        val firstResolve = HqlForwardedCallSiteGutterLineMarkerProvider.resolveCalls.get()
        val firstScans = HqlForwardedCallSiteGutterLineMarkerProvider.calleeBodyScans.get()
        val firstCandidates = HqlForwardedCallSiteGutterLineMarkerProvider.candidateCalls.get()

        // ---------- 稳态第二趟（同一文件、同一 project service 缓存） ----------
        HqlForwardedCallSiteGutterLineMarkerProvider.resetCostCountersForTest()
        val secondStart = System.nanoTime()
        val secondMarkers = slowPass(elements)
        val secondMs = (System.nanoTime() - secondStart) / 1_000_000
        val secondResolve = HqlForwardedCallSiteGutterLineMarkerProvider.resolveCalls.get()
        val secondScans = HqlForwardedCallSiteGutterLineMarkerProvider.calleeBodyScans.get()
        val secondCandidates = HqlForwardedCallSiteGutterLineMarkerProvider.candidateCalls.get()

        println(
            "=== COST === lines=$lineCount callSites=$totalCallSites " +
                "first(ms=$firstMs markers=${firstMarkers.size} resolve=$firstResolve scans=$firstScans candidates=$firstCandidates) " +
                "second(ms=$secondMs markers=${secondMarkers.size} resolve=$secondResolve scans=$secondScans candidates=$secondCandidates) " +
                "=== END ===",
        )

        // ① resolve 只发生在「实参能求成 HQL」的调用上，且每次恰好 1 次
        assertEquals("首趟：每个真实透传调用恰好 1 次 resolve", METHOD_COUNT, firstResolve)
        assertEquals("二趟：每个真实透传调用恰好 1 次 resolve", METHOD_COUNT, secondResolve)
        assertTrue(
            "求值闸（①.5）失效：resolve 次数（$firstResolve）没有低于预筛放行数（$firstCandidates）",
            firstResolve < firstCandidates,
        )
        assertEquals(
            "夹具口径：预筛放行数 = 透传调用 + 普通字符串调用 + helper 体内的 DAO 调用",
            METHOD_COUNT * (PLAIN_CALLS_PER_METHOD + 1) + 1,
            firstCandidates,
        )

        // ② 首趟 callee 体只扫 1 次（180 个调用点共用同一 helper 的正缓存）
        assertEquals("首趟：被调方法体只应扫描 1 次（其余调用点走正缓存）", 1, firstScans)

        // ③ 稳态第二趟：缓存全命中 → 零扫描
        assertEquals("二趟：正缓存命中时不得再扫 callee 体", 0, secondScans)

        // ④ 两趟产出一致
        assertEquals("两趟图标数必须一致（缓存不影响产出）", firstMarkers.size, secondMarkers.size)
        assertEquals("每个 helper 调用点各 1 枚", METHOD_COUNT, firstMarkers.size)

        // ⑤ 极宽松失控护栏（不作性能判据，仅防数量级退化；实测值见 println 与计划册）
        assertTrue("首趟墙钟异常（>5s，疑似 N×M 退化）：${firstMs}ms", firstMs < 5_000)
        assertTrue("二趟墙钟异常（>5s）：${secondMs}ms", secondMs < 5_000)
    }
}