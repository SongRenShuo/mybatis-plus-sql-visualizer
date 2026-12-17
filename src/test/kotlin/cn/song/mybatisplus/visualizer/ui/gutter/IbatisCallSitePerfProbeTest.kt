package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Ignore
import java.io.File

/**
 * T-CallSitePerf 的**探针**（临时校准用，`@Ignore` 默认不跑）。
 *
 * 目的：把 P2/P3 的 738ms / 52ms 拆成「G2 候选筛选 / resolveMethod / scanStatements /
 * lookupStatementAnchors / marker 构造」五段，按读数决定优化顺序——**不猜**。
 *
 * 跑法：`./gradlew test --tests "*IbatisCallSitePerfProbeTest*" --no-configuration-cache`（需先临时去掉 @Ignore），
 * 读数落到 `build/perf-probe.txt`。
 */
@Ignore("临时校准探针：只在做性能分析时手动打开（读数落 build/perf-probe.txt）")
class IbatisCallSitePerfProbeTest : BasePlatformTestCase() {

    private val callSite = IbatisCallSitePreviewLineMarkerProvider()

    private val out = StringBuilder()

    override fun setUp() {
        super.setUp()
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        IbatisCallSitePreviewLineMarkerProvider.projectHasIbatisProvider = { true }
        // 关掉密度门：探针要测「每候选的真实成本」，不是门
        IbatisCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 0 }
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
            state.callSiteSqlPreviewEnabled = false
            File("build/perf-probe.txt").writeText(out.toString())
        } finally {
            super.tearDown()
        }
    }

    fun testProbeBreakdown() {
        addSqlMap()
        // 一个 callee（体内一条 DAO 调用）+ 800 个调用点，全部指向同一个方法名
        addEntity("R2954Entity", "qryOpGuideModelByName")
        val caller = addBigCaller(800)

        // 叶子元素**先**收集好（平台在真实慢趟里已经把元素表交给 provider；收集成本不计入 provider 成本，
        // 早期版本的探针把它算进了「整趟」，导致读数被 PsiTreeUtil 的 PSI 物化成本污染——已修正）
        val callerLeaves = leaves(caller)

        // ① G2 候选筛选（零 resolve）
        val g2Start = System.nanoTime()
        val calls = mutableListOf<PsiMethodCallExpression>()
        for (e in callerLeaves) {
            IbatisCallSiteTargets.candidateCall(e)?.let(calls::add)
        }
        val g2Ns = System.nanoTime() - g2Start
        // 再跑一次（JIT 热态），冷启动不计入结论
        val g2WarmStart = System.nanoTime()
        for (e in callerLeaves) {
            IbatisCallSiteTargets.candidateCall(e)
        }
        val g2WarmNs = System.nanoTime() - g2WarmStart

        // ② 去重签名（qualifier 文本 | 方法名 | 实参个数）能压到多少
        val signatures = calls.map { signatureOf(it) }.toSet()

        // ③ 每候选一次 resolveMethod（现状路径）
        val resolveStart = System.nanoTime()
        var resolved = 0
        for (call in calls) {
            if (call.resolveMethod() != null) resolved++
        }
        val resolveNs = System.nanoTime() - resolveStart

        // ④ 去重后只 resolve 一次/签名
        val bySign = calls.groupBy { signatureOf(it) }
        val dedupStart = System.nanoTime()
        var dedupResolved = 0
        for ((_, group) in bySign) {
            if (group.first().resolveMethod() != null) dedupResolved++
        }
        val dedupNs = System.nanoTime() - dedupStart

        // ⑤ scanStatements 单次成本（L2 命中前）
        val callee: PsiMethod = calls.first().resolveMethod()!!
        val scanStart = System.nanoTime()
        repeat(20) { IbatisCallSiteTargets.scanStatements(callee) }
        val scanNs = (System.nanoTime() - scanStart) / 20

        // ⑥ lookupStatementAnchors 单次成本（每个 marker 一次，现状每趟 800 次）
        val lookupStart = System.nanoTime()
        repeat(100) {
            IbatisXmlStatementTargets.lookupStatementAnchors(
                project,
                "cQOpGuideModelByName@basemng.qOpGuideModelByName",
                "com.demo.R2954Entity",
            )
        }
        val lookupNs = (System.nanoTime() - lookupStart) / 100
        val lookup100Start = System.nanoTime()
        repeat(800) {
            IbatisXmlStatementTargets.lookupStatementAnchors(
                project,
                "cQOpGuideModelByName@basemng.qOpGuideModelByName",
                "com.demo.R2954Entity",
            )
        }
        val lookup800Ns = System.nanoTime() - lookup100Start

        // ⑦ 整趟（首次 / 二次）
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        IbatisCallSitePreviewLineMarkerProvider.projectHasIbatisProvider = { true }
        IbatisCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 0 }
        resetCounters()
        val firstStart = System.nanoTime()
        val first = markersOn(callSite, callerLeaves).size
        val firstNs = System.nanoTime() - firstStart
        val firstCounters = counters()
        resetCounters()
        val secondStart = System.nanoTime()
        val second = markersOn(callSite, callerLeaves).size
        val secondNs = System.nanoTime() - secondStart
        val secondCounters = counters()

        out.appendLine("=== P2/P3 拆解（800 调用点 / 1 个 callee）===")
        out.appendLine("候选数=${calls.size} 去重签名数=${signatures.size} resolved=$resolved dedupResolved=$dedupResolved")
        out.appendLine("G2 候选筛选（整文件，冷）  = ${ms(g2Ns)}  热=${ms(g2WarmNs)}")
        out.appendLine("resolve 每候选（现路径）    = ${ms(resolveNs)}（${us(resolveNs, calls.size)}/次）")
        out.appendLine("resolve 按签名去重          = ${ms(dedupNs)}（${us(dedupNs, bySign.size)}/次）")
        out.appendLine("scanStatements 单次         = ${ms(scanNs)}")
        out.appendLine("lookupStatementAnchors 单次 = ${us(lookupNs, 1)}")
        out.appendLine("lookupStatementAnchors ×800 = ${ms(lookup800Ns)}")
        out.appendLine("整趟 first=${ms(firstNs)} (markers=$first) second=${ms(secondNs)} (markers=$second)")
        out.appendLine("  first  $firstCounters")
        out.appendLine("  second $secondCounters")

        // ⑧ 多 callee 语料：400 调用点 / 40 个不同方法（每个体内一条 DAO 调用）
        addManyCallees(40)
        val many = addBigCallerDistinct(400, 40)
        val manyLeaves = leaves(many)
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        IbatisCallSitePreviewLineMarkerProvider.projectHasIbatisProvider = { true }
        IbatisCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 0 }
        resetCounters()
        val manyStart = System.nanoTime()
        val manyCount = markersOn(callSite, manyLeaves).size
        val manyNs = System.nanoTime() - manyStart
        val manySecondStart = System.nanoTime()
        val manySecond = markersOn(callSite, manyLeaves).size
        val manySecondNs = System.nanoTime() - manySecondStart
        out.appendLine("=== 多 callee（400 调用点 / 40 方法）===")
        out.appendLine("整趟 first=${ms(manyNs)} (markers=$manyCount) second=${ms(manySecondNs)} (markers=$manySecond)")
        out.appendLine("  ${counters()}")

        // ⑨ Q5 普通业务文件形态：200 调用点 / 40 个不同 callee（每个 q 方法被调 5 次）
        val ordinary = addBigCallerDistinct(200, 40, "OrdinaryCaller")
        val ordinaryLeaves = leaves(ordinary)
        resetCounters()
        val ordinaryStart = System.nanoTime()
        val ordinaryCount = markersOn(callSite, ordinaryLeaves).size
        val ordinaryNs = System.nanoTime() - ordinaryStart
        val ordinarySecondStart = System.nanoTime()
        val ordinarySecond = markersOn(callSite, ordinaryLeaves).size
        val ordinarySecondNs = System.nanoTime() - ordinarySecondStart
        out.appendLine("=== Q5 普通文件（200 调用点 / 40 callee）===")
        out.appendLine(
            "整趟 first=${ms(ordinaryNs)} (markers=$ordinaryCount) second=${ms(ordinarySecondNs)} (markers=$ordinarySecond)",
        )
        out.appendLine("  ${counters()}")
    }

    // ---------------- 夹具 ----------------

    private fun addSqlMap(): PsiFile = myFixture.addFileToProject(
        "sqlmap/Bs.xml",
        """
        <sqlMap namespace="cQOpGuideModelByName@basemng">
          <select id="qOpGuideModelByName">SELECT MODEL_NAME FROM bs_OpGuideModel_bict WHERE MODEL_NAME = #MODEL_NAME#</select>
          ${(1..40).joinToString("\n") { "  <select id=\"q$it\">SELECT $it FROM bs_$it WHERE ID = #ID#</select>" }}
        </sqlMap>
        """.trimIndent(),
    )

    private fun addEntity(name: String, method: String) = myFixture.addFileToProject(
        "com/demo/$name.java",
        """
        package com.demo;
        public class $name {
            private Object baseDao;
            public Object $method(Object in) {
                return baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in);
            }
        }
        """.trimIndent(),
    )

    private fun addManyCallees(count: Int) = myFixture.addFileToProject(
        "com/demo/ManyEntity.java",
        """
        package com.demo;
        public class ManyEntity {
            private Object baseDao;
            ${(1..count).joinToString("\n") { "  public Object q$it(Object in) { return baseDao.queryForObject(\"cQOpGuideModelByName@basemng.q$it\", in); }" }}
        }
        """.trimIndent(),
    )

    private fun addBigCaller(calls: Int): PsiFile {
        val body = (1..calls).joinToString("\n") { "        Object out$it = r2954Entity.qryOpGuideModelByName(uInQModel);" }
        val returns = (1..calls).joinToString(" + ") { "out$it" }
        return myFixture.addFileToProject(
            "com/demo/R2954BigCaller.java",
            """
            package com.demo;
            public class R2954BigCaller {
                private R2954Entity r2954Entity;
                public Object run(Object uInQModel) {
            $body
                    return $returns;
                }
            }
            """.trimIndent(),
        )
    }

    private fun addBigCallerDistinct(calls: Int, methods: Int, className: String = "ManyCaller"): PsiFile {
        val body = (1..calls).joinToString("\n") { "        Object out$it = manyEntity.q${(it % methods) + 1}(uInQModel);" }
        val returns = (1..calls).joinToString(" + ") { "out$it" }
        return myFixture.addFileToProject(
            "com/demo/$className.java",
            """
            package com.demo;
            public class $className {
                private ManyEntity manyEntity;
                public Object run(Object uInQModel) {
            $body
                    return $returns;
                }
            }
            """.trimIndent(),
        )
    }

    // ---------------- 驱动 ----------------

    private fun leaves(file: PsiFile): List<PsiElement> =
        PsiTreeUtil.collectElements(file) { it.firstChild == null }.toList()

    /** 只驱动 provider：元素表已就绪（对应真实慢趟的调用形态），不含 PSI 物化成本。 */
    private fun markersOn(provider: LineMarkerProvider, elements: List<PsiElement>): List<LineMarkerInfo<*>> {
        val result = mutableListOf<LineMarkerInfo<*>>()
        provider.collectSlowLineMarkers(elements.toMutableList(), result)
        return result
    }

    private fun signatureOf(call: PsiMethodCallExpression): String {
        val ref = call.methodExpression as? PsiReferenceExpression ?: return "?"
        return "${ref.qualifierExpression?.text}|${ref.referenceName}|${call.argumentList?.expressions?.size ?: 0}"
    }

    /** 三个贵操作的计数（证明去重/缓存真的生效，而不是「感觉快了」）。 */
    private fun counters(): String =
        "pass=${IbatisCallSitePreviewLineMarkerProvider.scanPassCount.get()} " +
            "resolve=${IbatisCallSitePreviewLineMarkerProvider.resolveCallCount.get()} " +
            "lookupQuery=${IbatisCallSitePreviewLineMarkerProvider.lookupQueryCount.get()} " +
            "scan=${IbatisCallSiteTargets.scanCallCount.get()}"

    private fun resetCounters() {
        IbatisCallSitePreviewLineMarkerProvider.resolveCallCount.set(0)
        IbatisCallSitePreviewLineMarkerProvider.lookupQueryCount.set(0)
        IbatisCallSitePreviewLineMarkerProvider.scanPassCount.set(0)
        IbatisCallSiteTargets.scanCallCount.set(0)
    }

    private fun ms(ns: Long) = "%.1fms".format(ns / 1_000_000.0)

    private fun us(ns: Long, count: Int) = "%.1fus".format(ns / 1_000.0 / count.coerceAtLeast(1))
}
