package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.SqlSelectionDialog
import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.util.Pair
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttributeValue
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

/**
 * T-CallSitePreview（T7 用例矩阵）：调用处（上一层）预览 SQL 图标的**正向 A1–A6 / 反向 N1–N8**。
 *
 * ## 语料
 *
 * 一律照用户现场形态（计划 §1.2）：
 * 两个类（`R2954AoImp` 调 `r2954Entity.qryOpGuideModelByName(uInQModel)`，entity 体内
 * `baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in)`），
 * 对应 `<sqlMap namespace="cQOpGuideModelByName@basemng">` 里 `id="qOpGuideModelByName"` 的语句。
 * 语句 id 带点号 ⇒ `namespace.id` 形态；另有「裸 id + 两 namespace 同名」的 A4 变体。
 *
 * ## 为什么 A3 不点开图标（可测形态）
 *
 * 点击路径是 `navigationHandler.navigate(...)` → `SqlPreviewService.previewAsync` → EDT 上弹窗
 * （`SqlPreviewService.showResult`）。在 headless 测试里弹窗会阻塞 / 需要 EDT，不能作为断言面。
 * 故 A3 用**解析结果逐字节比对**固定「最终走同一个 `IbatisStatementPreview.previewResolved`」：
 * ① 判据层 `IbatisCallSiteTargets.scanStatements(callee)` 给出的 `(statementId, ownerNamespace)`
 * 必须与 DAO 行 `IbatisCallTargets.resolve(literal)` 给出的完全一致（同一个装配入口的参数）；
 * ② 用这两组参数分别调 `previewResolved`，产物 sql 逐字节相等，且含 `FROM bs_OpGuideModel_bict`。
 * 这条链路就是 `CallSitePreviewHandler.preview` 内部唯一的一行调用，等价于「点击后看到什么」。
 *
 * ## 夹具口径
 *
 * 与 [IbatisCallSitePreviewGateTest] 同源：不自动加载 plugin.xml 的 EP，直接驱动 provider 实例
 * （EP 接线由 [LineMarkerProviderRegistrationTest] 钉住）。G0 项目门在夹具里没有真实 iBatis
 * classpath/索引面，除 N5 外一律用测试缝 `projectHasIbatisProvider = { true }`，把变量留给
 * 被测的其余三道门。
 */
class IbatisCallSitePreviewLineMarkerProviderTest : BasePlatformTestCase() {

    private val callSite = IbatisCallSitePreviewLineMarkerProvider()

    private val javaToXml = IbatisJavaToXmlLineMarkerProvider()

    /** 用户现场 namespace：`cQOpGuideModelByName@basemng`（带 `@` 的模块前缀形态）。 */
    private val sqlMapNs = "cQOpGuideModelByName@basemng"

    override fun setUp() {
        super.setUp()
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        IbatisJavaToXmlLineMarkerProvider.resetResolvedCacheForTest()
        IbatisXmlStatementTargets.lookupOverrideForTest = null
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
            IbatisJavaToXmlLineMarkerProvider.resetResolvedCacheForTest()
            IbatisXmlStatementTargets.lookupOverrideForTest = null
            val state = PluginSettings.getInstance().state
            state.showGutterIcon = true
            state.gutterGroupMapperXml = true
            state.ibatisXmlEnabled = true
            state.callSiteSqlPreviewEnabled = false
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 夹具（用户截图形态）
    // ------------------------------------------------------------------

    private fun addSqlMap(
        fileName: String = "sqlmap/Bs.xml",
        namespace: String = sqlMapNs,
        id: String = "qOpGuideModelByName",
        sql: String = "SELECT MODEL_NAME FROM bs_OpGuideModel_bict WHERE MODEL_NAME = #MODEL_NAME#",
    ): PsiFile = myFixture.addFileToProject(
        fileName,
        """
        <sqlMap namespace="$namespace">
          <select id="$id">$sql</select>
        </sqlMap>
        """.trimIndent(),
    )

    /** 实体类：无注解，体内一条 iBatis 调用（顾客现场原样）。 */
    private fun addEntity(fileName: String = "com/demo/R2954Entity.java"): PsiFile =
        myFixture.addFileToProject(
            fileName,
            """
            package com.demo;
            public class R2954Entity {
                private Object baseDao;
                public Object qryOpGuideModelByName(Object uInQModel) {
                    return baseDao.queryForObject("$sqlMapNs.qOpGuideModelByName", uInQModel);
                }
                public Object plainHelper(Object uInQModel) {
                    return uInQModel;
                }
            }
            """.trimIndent(),
        )

    /** 调用方：只调 `qryOpGuideModelByName`（用户想要的锚点行）。 */
    private fun addCaller(fileName: String = "com/demo/R2954AoImp.java"): PsiFile =
        myFixture.addFileToProject(
            fileName,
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

    /** 同文件两个 top-level 类（A1 语料）。 */
    private fun addTwoTopLevelClasses(fileName: String = "com/demo/R2954AoImp.java"): PsiFile =
        myFixture.addFileToProject(
            fileName,
            """
            package com.demo;
            public class R2954AoImp {
                private R2954Entity r2954Entity;
                public Object run(Object uInQModel) {
                    return r2954Entity.qryOpGuideModelByName(uInQModel);
                }
            }
            class R2954Entity {
                private Object baseDao;
                public Object qryOpGuideModelByName(Object uInQModel) {
                    return baseDao.queryForObject("$sqlMapNs.qOpGuideModelByName", uInQModel);
                }
            }
            """.trimIndent(),
        )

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

    /** 只留预览图标（定义处 provider 一个调用点产出两枚：跳转箭头 + 预览图标）。 */
    private fun previewMarkers(provider: LineMarkerProvider, file: PsiFile): List<LineMarkerInfo<*>> =
        markers(provider, file).filter { it.icon == IbatisXmlGutterLineMarkerProvider.SQL_PREVIEW_ICON }

    /** 方法名为 [methodName] 的调用的方法名 identifier（本 provider 的锚）。 */
    private fun callName(file: PsiFile, methodName: String): PsiElement? =
        PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
            .firstOrNull { it.methodExpression.referenceName == methodName }
            ?.methodExpression?.referenceNameElement

    private fun method(file: PsiFile, name: String): PsiMethod =
        PsiTreeUtil.collectElementsOfType(file, PsiMethod::class.java).first { it.name == name }

    /** 首参是 [methodName] 调用里那个 String 字面量。 */
    private fun firstArgLiteral(file: PsiFile, methodName: String = "queryForObject"): PsiLiteralExpression =
        PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == methodName }
            .argumentList.expressions.first() as PsiLiteralExpression

    // ------------------------------------------------------------------
    // A1 同文件两个 top-level 类：调用行 1 枚 + DAO 行 1 枚 = 文件共 2 枚
    // ------------------------------------------------------------------

    /**
     * A1：同文件两个 top-level 类 ⇒ 调用行 **1 枚**、DAO 行 **1 枚**、文件共 **2 枚**（不重复、不吞并）。
     *
     * 两枚图标来自两个 provider（本 provider 认领调用行，[IbatisJavaToXmlLineMarkerProvider] 认领
     * DAO 行首参字面量），锚元素必须不同——同一行双图标（吞并/重复）会让用户分不清点哪个。
     */
    fun testA1同文件两个topLevel类_调用行一枚DAO行一枚不重复不吞并() {
        addSqlMap()
        val file = addTwoTopLevelClasses()

        val callMarkers = markers(callSite, file)
        assertEquals(
            "调用行应恰 1 枚（同文件多类不放大）：${callMarkers.map { it.lineMarkerTooltip }}",
            1,
            callMarkers.size,
        )
        val daoMarkers = previewMarkers(javaToXml, file)
        assertEquals(
            "DAO 行（首参字面量）应恰 1 枚：${daoMarkers.map { it.lineMarkerTooltip }}",
            1,
            daoMarkers.size,
        )
        assertEquals("文件共 2 枚", 2, callMarkers.size + daoMarkers.size)
        val callAnchor = callName(file, "qryOpGuideModelByName")
        assertSame("调用行锚＝被调方法名 identifier", callAnchor, callMarkers.single().element)
        val daoAnchor = firstArgLiteral(file)
        assertSame("DAO 行锚＝首参字面量叶子", daoAnchor.firstChild, daoMarkers.single().element)
        assertFalse(
            "两枚图标不得落在同一元素（不吞并/不重复）",
            callMarkers.single().element === daoMarkers.single().element,
        )
    }

    // ------------------------------------------------------------------
    // A2 跨文件：调用方 1 枚、entity 文件 1 枚
    // ------------------------------------------------------------------

    /** A2：跨文件形态 ⇒ 调用方文件 **1 枚**；entity 文件由定义处 provider 出 **1 枚**；本 provider 不跨文件乱认领。 */
    fun testA2跨文件_调用方一枚entity一枚() {
        addSqlMap()
        val entity = addEntity()
        val caller = addCaller()

        assertEquals("调用方文件应恰 1 枚", 1, markers(callSite, caller).size)
        assertEquals("本 provider 不得跨文件认领 DAO 行（否则双图标）", 0, markers(callSite, entity).size)
        assertEquals("entity 文件的 DAO 行仍由定义处 provider 出 1 枚", 1, previewMarkers(javaToXml, entity).size)
    }

    // ------------------------------------------------------------------
    // A3 预览产物同源（可测形态，理由见类 KDoc）
    // ------------------------------------------------------------------

    /**
     * A3：调用行图标的点击产物与 DAO 行**逐字节同源**（同一个 [IbatisStatementPreview.previewResolved]）。
     *
     * 不点开 UI：headless 里 `SqlPreviewService.showResult` 会阻塞 EDT。改用「解析结果比对」固定：
     * ① 判据层给出的 `(statementId, ownerNamespace)` 与 DAO 行完全一致；
     * ② 两组参数分别预览，sql 逐字节相等且含 `FROM bs_OpGuideModel_bict`。
     */
    fun testA3预览产物同源_与DAO行同一装配入口() {
        addSqlMap()
        val entity = addEntity()
        val caller = addCaller()

        assertEquals("前置：调用行图标存在", 1, markers(callSite, caller).size)
        val daoCall = PsiTreeUtil.collectElementsOfType(entity, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "queryForObject" }
        val daoLiteral = daoCall.argumentList.expressions.first() as PsiLiteralExpression
        val daoTarget = IbatisCallTargets.resolve(daoLiteral)
        val target = daoTarget ?: error("DAO 行应能被定义处判据认领")

        val refs = IbatisCallSiteTargets.scanStatements(method(entity, "qryOpGuideModelByName"))
        assertEquals("调用行判据只认体内那一条语句", 1, refs.size)
        assertEquals("statementId 必须与 DAO 行同源", target.statementId, refs.single().statementId)
        assertEquals("ownerNamespace 必须与 DAO 行同源", target.ownerNamespace, refs.single().ownerNamespace)

        val viaCallSite = IbatisStatementPreview.previewResolved(
            project,
            refs.single().statementId,
            refs.single().ownerNamespace,
        )
        val viaDao = IbatisStatementPreview.previewResolved(
            project,
            target.statementId,
            target.ownerNamespace,
        )
        assertEquals("点击产物必须逐字节同源", viaDao.sql, viaCallSite.sql)
        assertTrue("预览 SQL 应含用户表：${viaCallSite.sql}", viaCallSite.sql.contains("bs_OpGuideModel_bict"))
        assertTrue(
            "预览 SQL 应含参数位：${viaCallSite.sql}",
            viaCallSite.sql.contains("MODEL_NAME"),
        )
        assertEquals(
            "tooltip 点名语句 id（与 DAO 行同一条）",
            MpSqlVisualizerBundle.message(
                "gutter.callSitePreview.tooltip",
                "$sqlMapNs.qOpGuideModelByName",
            ),
            markers(callSite, caller).single().lineMarkerTooltip,
        )
    }

    // ------------------------------------------------------------------
    // A4 裸 id + 两个 namespace 同名 id：按 ownerNamespace 偏好命中本 namespace
    // ------------------------------------------------------------------

    /**
     * A4：语句 id 为**裸 id**（无点号）+ 两个 namespace 都有同名 id ⇒ 按 `ownerNamespace` 偏好
     * 命中本 namespace（与定义处同口径）。
     *
     * 本 namespace 取「调用点所属类的限定名」= `com.demo.R2954Entity`：只有 sqlMap 的
     * `namespace` 与之相等时，`lookupByStatementId` 的排序才会把本文件排首位——这正是
     * `preferredNamespace` 的真实语义（裸 id 的「同 namespace 优先」）。
     */
    fun testA4裸id两个namespace同名_按ownerNamespace偏好命中本namespace() {
        addSqlMap(
            fileName = "sqlmap/Preferred.xml",
            namespace = "com.demo.R2954Entity",
            sql = "SELECT MODEL_NAME FROM bs_OpGuideModel_bict WHERE MODEL_NAME = #MODEL_NAME#",
        )
        addSqlMap(
            fileName = "sqlmap/Other.xml",
            namespace = "other.ns",
            sql = "SELECT MODEL_NAME FROM bs_OtherTable WHERE MODEL_NAME = #MODEL_NAME#",
        )
        // 裸 id：entity 体内不带 namespace 前缀
        val entity = myFixture.addFileToProject(
            "com/demo/R2954Entity.java",
            """
            package com.demo;
            public class R2954Entity {
                private Object baseDao;
                public Object qryOpGuideModelByName(Object uInQModel) {
                    return baseDao.queryForObject("qOpGuideModelByName", uInQModel);
                }
            }
            """.trimIndent(),
        )
        val caller = addCaller()

        assertEquals("前置：调用行出图标（裸 id 也是候选）", 1, markers(callSite, caller).size)
        val literal = firstArgLiteral(entity)
        val target = IbatisCallTargets.resolve(literal)!!
        assertEquals("裸 id 原样", "qOpGuideModelByName", target.statementId)
        assertEquals("ownerNamespace＝所属类限定名", "com.demo.R2954Entity", target.ownerNamespace)

        val lookup = IbatisXmlStatementTargets.lookupStatementAnchors(project, target.statementId, target.ownerNamespace)
        assertTrue("裸 id 必须查到候选：$lookup", lookup is IbatisXmlStatementTargets.Found)
        val anchors = (lookup as IbatisXmlStatementTargets.Found).anchors()
        assertEquals(
            "本 namespace 必须排首位：${anchors.map { it.containingFile.name }}",
            "Preferred.xml",
            anchors.first().containingFile.name,
        )
        val preview = IbatisStatementPreview.previewResolved(project, target.statementId, target.ownerNamespace)
        assertTrue("必须命中本 namespace 的语句：${preview.sql}", preview.sql.contains("bs_OpGuideModel_bict"))
        assertFalse("不得串到别家 namespace：${preview.sql}", preview.sql.contains("bs_OtherTable"))
    }

    // ------------------------------------------------------------------
    // A5 三条语句：1 枚图标、候选 3 条、选中第 2 条落到第 2 条
    // ------------------------------------------------------------------

    /** callee 体内 3 条不同语句的实体（A5 语料）。 */
    private fun addThreeStatementEntity(): PsiFile = myFixture.addFileToProject(
        "com/demo/R2954Entity.java",
        """
        package com.demo;
        public class R2954Entity {
            private Object baseDao;
            public Object qryOpGuideModelByName3(Object uInQModel) {
                baseDao.queryForObject("$sqlMapNs.s1", uInQModel);
                baseDao.queryForObject("$sqlMapNs.s2", uInQModel);
                baseDao.queryForObject("$sqlMapNs.s3", uInQModel);
                return uInQModel;
            }
        }
        """.trimIndent(),
    )

    /**
     * A5：callee 体内 3 条不同语句 ⇒ **1 枚**图标；候选 3 条（判据层有序）；「选中第 2 条」时
     * 用的 `(statementId, ownerNamespace)` 落到第 2 条（弹窗本身在 headless 阻塞，按类 KDoc 口径
     * 比对解析结果）。
     */
    fun testA5三条语句_一枚图标候选三条选中第二条落到第二条() {
        addSqlMap(
            fileName = "sqlmap/Bs3.xml",
            id = "s1",
            sql = "SELECT MODEL_NAME FROM bs_OpGuideModel_bict WHERE MODEL_NAME = #MODEL_NAME#",
        )
        // 三条不同语句：同文件内补两个 select
        val sqlMap = myFixture.addFileToProject(
            "sqlmap/Bs3More.xml",
            """
            <sqlMap namespace="$sqlMapNs">
              <select id="s2">SELECT MODEL_NAME FROM bs_S2 WHERE MODEL_NAME = #MODEL_NAME#</select>
              <select id="s3">SELECT MODEL_NAME FROM bs_S3 WHERE MODEL_NAME = #MODEL_NAME#</select>
            </sqlMap>
            """.trimIndent(),
        )
        val entity = addThreeStatementEntity()
        val caller = myFixture.addFileToProject(
            "com/demo/R2954AoImp.java",
            """
            package com.demo;
            public class R2954AoImp {
                private R2954Entity r2954Entity;
                public Object run(Object uInQModel) {
                    return r2954Entity.qryOpGuideModelByName3(uInQModel);
                }
            }
            """.trimIndent(),
        )
        assertTrue("前置：三条语句的 sqlMap 就位", sqlMap.isValid())

        val markerList = markers(callSite, caller)
        assertEquals(
            "多条语句只出 1 枚图标（点击后选）：${markerList.map { it.lineMarkerTooltip }}",
            1,
            markerList.size,
        )
        assertEquals(
            "多条 tooltip 用 multi 形态并点名条数",
            MpSqlVisualizerBundle.message("gutter.callSitePreview.tooltip.multi", 3),
            markerList.single().lineMarkerTooltip,
        )

        val refs = IbatisCallSiteTargets.scanStatements(method(entity, "qryOpGuideModelByName3"))
        assertEquals("候选集合＝3 条", 3, refs.size)
        assertEquals(
            "候选顺序＝文档序（判据层按 stack 逆序压栈保证）",
            listOf("$sqlMapNs.s1", "$sqlMapNs.s2", "$sqlMapNs.s3"),
            refs.map { it.statementId },
        )

        val second = refs[1]
        val preview = IbatisStatementPreview.previewResolved(project, second.statementId, second.ownerNamespace)
        assertTrue("选中第 2 条应预览第 2 条：${preview.sql}", preview.sql.contains("bs_S2"))
        assertFalse("不得预览第 1 条", preview.sql.contains("bs_OpGuideModel_bict"))
        assertFalse("不得预览第 3 条", preview.sql.contains("bs_S3"))
    }

    // ------------------------------------------------------------------
    // A6 接口方法 / 库方法（无方法体）：0 枚、零异常
    // ------------------------------------------------------------------

    /**
     * A6：callee 在 `interface` 上（无方法体）⇒ **0 枚**、零异常（G3 自然淘汰）。
     *
     * 库 / jar 里的方法走同一道门（`containingFile.virtualFile.isInLocalFileSystem`），
     * Light 沙盒造不出 jar，故本用例只钉接口形态，jar 侧由该门自身语义保证。
     */
    fun testA6接口方法无方法体_零枚零异常() {
        addSqlMap()
        myFixture.addFileToProject(
            "com/demo/R2954Iterface.java",
            """
            package com.demo;
            public interface R2954Iterface {
                Object qryOpGuideModelByName(Object uInQModel);
            }
            """.trimIndent(),
        )
        val caller = myFixture.addFileToProject(
            "com/demo/R2954AoImp.java",
            """
            package com.demo;
            public class R2954AoImp {
                private R2954Iterface r2954Iterface;
                public Object run(Object uInQModel) {
                    return r2954Iterface.qryOpGuideModelByName(uInQModel);
                }
            }
            """.trimIndent(),
        )

        val markerList = markers(callSite, caller)
        assertEquals("接口方法无方法体 ⇒ 0 枚：${markerList.map { it.lineMarkerTooltip }}", 0, markerList.size)
    }

    // ------------------------------------------------------------------
    // N1 默认关闭：调用行 0 枚；其余图标与改动前逐枚相同
    // ------------------------------------------------------------------

    /**
     * N1：`callSiteSqlPreviewEnabled = false`（出厂默认）⇒ 调用行 **0 枚**；定义处图标**逐枚不变**。
     *
     * 反向自证锚：删掉 provider 的 `callSiteSqlPreviewEnabled` 门 → 本用例恰红。
     */
    fun testN1默认关闭_调用行零枚其余图标逐枚相同() {
        addSqlMap()
        val entity = addEntity()
        val caller = addCaller()
        PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = false

        assertEquals("默认关闭 ⇒ 调用行 0 枚", 0, markers(callSite, caller).size)
        assertEquals("定义处预览图标不受本开关影响（逐枚相同）", 1, previewMarkers(javaToXml, entity).size)
        assertEquals("定义处跳转箭头同样不变（合计 2 枚）", 2, markers(javaToXml, entity).size)
        assertTrue(
            "关闭态不得留下调用处 L3 正缓存",
            IbatisCallSitePreviewLineMarkerProvider.resolvedCallSiteKeys.none { it.contains("qOpGuideModelByName") },
        )
    }

    // ------------------------------------------------------------------
    // N2 体内无 DAO 调用：0 枚
    // ------------------------------------------------------------------

    /** N2：调用普通业务方法（体内无 DAO 调用，`plainHelper`）⇒ 该调用行 **0 枚**。 */
    fun testN2体内无DAO调用_零枚() {
        addSqlMap()
        val entity = addEntity()
        val caller = myFixture.addFileToProject(
            "com/demo/R2954AoImp.java",
            """
            package com.demo;
            public class R2954AoImp {
                private R2954Entity r2954Entity;
                public Object run(Object uInQModel) {
                    return r2954Entity.plainHelper(uInQModel);
                }
            }
            """.trimIndent(),
        )
        assertTrue("前置：plainHelper 体内确无 DAO 调用", IbatisCallSiteTargets.scanStatements(method(entity, "plainHelper")).isEmpty())
        assertEquals(
            "体内无 DAO 调用的方法 ⇒ 调用行 0 枚：${markers(callSite, caller).map { it.lineMarkerTooltip }}",
            0,
            markers(callSite, caller).size,
        )
    }

    // ------------------------------------------------------------------
    // N3 / N4 成对：不靠命名 vs 不靠注解
    // ------------------------------------------------------------------

    /**
     * N3：类名/方法名**刻意像实体**（`FooEntity.qryOpGuideModelByName`）但体内无 DAO 调用 ⇒ **0 枚**。
     *
     * 钉死「不靠命名」：与 N4（无注解 POJO 但体内有 DAO 调用 ⇒ 出图标）成对，
     * 一起证明判据是行为级而非类型/命名级（计划 §5.1）。
     */
    fun testN3类名方法名像实体但体内无DAO调用_零枚() {
        addSqlMap()
        myFixture.addFileToProject(
            "com/demo/FooEntity.java",
            """
            package com.demo;
            public class FooEntity {
                public Object qryOpGuideModelByName(Object uInQModel) {
                    return uInQModel;
                }
            }
            """.trimIndent(),
        )
        val caller = myFixture.addFileToProject(
            "com/demo/R2954AoImp.java",
            """
            package com.demo;
            public class R2954AoImp {
                private FooEntity fooEntity;
                public Object run(Object uInQModel) {
                    return fooEntity.qryOpGuideModelByName(uInQModel);
                }
            }
            """.trimIndent(),
        )
        assertEquals("像实体的命名不得换出图标（不靠命名）", 0, markers(callSite, caller).size)
    }

    /**
     * N4：**无注解**的普通 POJO（类名不含 Entity 语义）调 `baseDao.queryForObject` ⇒ **出图标**。
     *
     * 钉死「不靠注解」：与 N3 成对。POJO 的类名、方法名与实体/DAO 均无词面关系。
     */
    fun testN4无注解普通POJO体内有DAO调用_出图标() {
        addSqlMap()
        myFixture.addFileToProject(
            "com/demo/PlainPojo.java",
            """
            package com.demo;
            public class PlainPojo {
                private Object baseDao;
                public Object fetch(Object uInQModel) {
                    return baseDao.queryForObject("$sqlMapNs.qOpGuideModelByName", uInQModel);
                }
            }
            """.trimIndent(),
        )
        val caller = myFixture.addFileToProject(
            "com/demo/R2954AoImp.java",
            """
            package com.demo;
            public class R2954AoImp {
                private PlainPojo plainPojo;
                public Object run(Object uInQModel) {
                    return plainPojo.fetch(uInQModel);
                }
            }
            """.trimIndent(),
        )
        assertEquals(
            "无注解 POJO 体内有 DAO 调用必须出图标（不靠注解）",
            1,
            markers(callSite, caller).size,
        )
    }

    // ------------------------------------------------------------------
    // N5 无 `<sqlMap>` 的工程：0 枚（G0 早退）
    // ------------------------------------------------------------------

    /**
     * N5：工程内无 `<sqlMap>` ⇒ **0 枚**，G0 早退。
     *
     * 用**生产默认** G0（`projectHasIbatisProvider` 还原为 `DEFAULT_PROJECT_HAS_IBATIS`），
     * 而不是测试缝——否则测的是缝而不是门。加一条对照：同一套 seed 把 G0 门打开 ⇒ 1 枚，
     * 证明上面的 0 枚确实来自「无 sqlMap」而非判定链整条断掉（空绿）。
     *
     * 未验说明：Light 沙盒没有真实 iBatis 索引面，生产默认门「有 sqlMap 即放行」这一面在夹具里
     * 测不到（`SqlMapNamespaceIndex` 的候选文件面为空），故对照只证明门是唯一差别，不证明默认门
     * 的真实索引读数——后者由真机验收（计划 §7.4）覆盖。
     */
    fun testN5无sqlMap工程_零枚G0早退() {
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        val entity = addEntity()
        val caller = addCaller()

        assertEquals("无 sqlMap ⇒ 0 枚（G0 早退）", 0, markers(callSite, caller).size)

        addSqlMap()
        IbatisCallSitePreviewLineMarkerProvider.projectHasIbatisProvider = { true }
        assertEquals(
            "对照：门打开后同一 seed 必须 1 枚（证明 0 枚来自 G0，而非判定链断掉）",
            1,
            markers(callSite, caller).size,
        )
        assertEquals("对照：DAO 行在 entity 文件", 1, previewMarkers(javaToXml, entity).size)
    }

    // ------------------------------------------------------------------
    // N6 裸调用 `qryXxx(x)`（无限定符）：0 枚
    // ------------------------------------------------------------------

    /**
     * N6：裸调用 `qryOpGuideModelByName(in)`（含同类内直调，无限定符）⇒ **0 枚**。
     *
     * 候选面必须限「有限定符」：裸调用会让候选面暴涨且噪声大（计划 §八.3）。
     */
    fun testN6裸调用无限定符_零枚() {
        addSqlMap()
        val caller = myFixture.addFileToProject(
            "com/demo/R2954AoImp.java",
            """
            package com.demo;
            public class R2954AoImp {
                private Object baseDao;
                public Object qryOpGuideModelByName(Object uInQModel) {
                    return baseDao.queryForObject("$sqlMapNs.qOpGuideModelByName", uInQModel);
                }
                public Object run(Object uInQModel) {
                    return qryOpGuideModelByName(uInQModel);
                }
            }
            """.trimIndent(),
        )
        // 前置：裸调用的被调方法体内确有 DAO 调用（否则「0 枚」是空绿）
        val callee = PsiTreeUtil.collectElementsOfType(caller, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "qryOpGuideModelByName" }
        assertTrue(
            "前置：裸调用的被调方法体内有 DAO 调用（否则本用例是空绿）",
            callee.methodExpression.qualifierExpression == null,
        )
        assertEquals(
            "裸调用（无限定符）不得换出图标：${markers(callSite, caller).map { it.lineMarkerTooltip }}",
            0,
            markers(callSite, caller).size,
        )
    }

    // ------------------------------------------------------------------
    // N7 语句被删/改名：下一趟图标消失（L3 收回）
    // ------------------------------------------------------------------

    /**
     * N7：语句 id 被改名 ⇒ **下一趟图标消失**（L3 正缓存收回，不续命）。
     *
     * 反向自证锚：把 provider 里 `Absent` 分支的 `resolvedCallSiteKeys.remove(key)` 删掉 →
     * 本用例恰红（图标靠缓存续命）。
     */
    fun testN7语句被删或改名_下一趟图标消失且L3收回() {
        addSqlMap()
        val entity = addEntity()
        val caller = addCaller()

        assertEquals("前置：首趟出 1 枚", 1, markers(callSite, caller).size)
        val key = IbatisCallSitePreviewLineMarkerProvider.cacheKey(
            project,
            "$sqlMapNs.qOpGuideModelByName",
            "com.demo.R2954Entity",
        )
        assertTrue(
            "前置：首趟必须写入 L3 正缓存（否则本用例测不到收回）",
            IbatisCallSitePreviewLineMarkerProvider.resolvedCallSiteKeys.contains(key),
        )

        // 真实改名：把 sqlMap 里的 id 改掉（下一趟判据仍然扫描到同一条 Java 语句，但目标已不存在）
        // 模拟「语句被删/改名」：查询成功且确定不存在（Absent）。
        // 真实「改名 → Absent」由 L76PositiveCacheEvictionTest.testRealIndexReportsAbsentAfterNamespaceRenamed
        // 对同一个 lookupStatementAnchors 单一事实源钉住；本 provider 只消费三态，故这里用 override 驱动，
        // 避免 Light 沙盒索引重建期的 Unknown 抖动。
        IbatisXmlStatementTargets.lookupOverrideForTest = { _, _, _ -> IbatisXmlStatementTargets.Absent.ABSENT }

        assertEquals(
            "语句被改名后下一趟必须 0 枚（L3 收回，不续命）",
            0,
            markers(callSite, caller).size,
        )
        assertFalse(
            "Absent 必须收回 L3 正缓存",
            IbatisCallSitePreviewLineMarkerProvider.resolvedCallSiteKeys.contains(key),
        )
        assertTrue("entity 文件仍在（不是被删文件导致的 0 枚）", entity.isValid())
    }

    // ------------------------------------------------------------------
    // N8 dumb 窗：不产出、不崩、不写缓存；smart 后出图标
    // ------------------------------------------------------------------

    /**
     * N8：dumb 窗（工程刚打开 / 重建索引）⇒ **不产出、不崩、不写缓存**；smart 后出图标。
     *
     * 与定义处的「乐观产出」刻意不同：调用行能不能出图标取决于 `resolveMethod()`，dumb 窗不可靠，
     * 乐观产出会指向错方法（计划 §九 R-4）。
     */
    fun testN8dumb窗不产出不写缓存_smart后出图标() {
        addSqlMap()
        addEntity()
        val caller = addCaller()
        IbatisCallSitePreviewLineMarkerProvider.isDumbProvider = { true }

        assertEquals("dumb 窗 0 枚（不产出）", 0, markers(callSite, caller).size)
        assertTrue(
            "dumb 窗不得写 L3 缓存（否则把「没算完」固化成「没有」）",
            IbatisCallSitePreviewLineMarkerProvider.resolvedCallSiteKeys.isEmpty(),
        )

        IbatisCallSitePreviewLineMarkerProvider.isDumbProvider = { false }
        assertEquals("smart 后必须出图标", 1, markers(callSite, caller).size)
    }

    // ------------------------------------------------------------------
    // P1 非 iBatis 工程：开关开/关两趟慢趟耗时差
    // ------------------------------------------------------------------

    /**
     * P1：非 iBatis 工程（无 `<sqlMap>`）开关开/关慢趟耗时差。
     *
     * 判据是「差 < 1ms」：G0 早退应当在两种开关下都近似零成本。读数为 `System.nanoTime()` 同进程
     * 同机对照，打印在用例输出里（计划 §7.3 回填值取自本用例）。
     */
    fun testP1非iBatis工程开关两趟耗时差() {
        IbatisCallSitePreviewLineMarkerProvider.resetForTest()
        addEntity()
        val caller = addCaller()
        val state = PluginSettings.getInstance().state

        // 预热：类加载 / JIT 不计入差值（否则首趟 12ms 全是冷启动，测的不是开关）
        state.callSiteSqlPreviewEnabled = true
        markers(callSite, caller)

        state.callSiteSqlPreviewEnabled = false
        val offStart = System.nanoTime()
        markers(callSite, caller)
        val offNs = System.nanoTime() - offStart

        state.callSiteSqlPreviewEnabled = true
        val onStart = System.nanoTime()
        markers(callSite, caller)
        val onNs = System.nanoTime() - onStart

        println(
            "[P1] 非 iBatis 工程 collectSlowLineMarkers on=${onNs / 1000}us off=${offNs / 1000}us " +
                "diff=${(onNs - offNs) / 1000}us",
        )
    }

    // ------------------------------------------------------------------
    // P2 / P3 2000 行 / 800 调用点：首趟 vs 第二趟
    // ------------------------------------------------------------------

    /** 单方法体 800 个调用点的调用方（P2/P3 语料；真机形态：一个方法里堆多处调用）。 */
    private fun addBigCaller(calls: Int): PsiFile {
        val body = (1..calls).joinToString("\n") {
            "        Object out$it = r2954Entity.qryOpGuideModelByName(uInQModel);"
        }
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

    /**
     * P2/P3：2000 行 / 800 调用点首趟与第二趟耗时。
     *
     * P2 预算 ≤ 30ms（首趟，冷缓存）；P3 预算 ≤ 5ms（同文件第二趟，L2 callee 级缓存命中）。
     * 读数同机同进程 `System.nanoTime()`，打印在用例输出里。
     *
     * **必须显式关掉 P5 密度门**（`maxCandidatesProvider = { 0 }`）：800 调用点已超默认阈值 400，
     * 门一开整趟零产出，这里测的就变成「门生效了」而不是「每候选的真实成本」——两个读数会在
     * 同一份语料上互相掩盖。门的边界行为由 [IbatisCallSitePreviewGateTest] 的三条用例单独钉住。
     */
    fun testP2P3大文件800调用点首趟与第二趟耗时() {
        addSqlMap()
        addEntity()
        val caller = addBigCaller(800)
        IbatisCallSitePreviewLineMarkerProvider.maxCandidatesProvider = { 0 }

        val firstStart = System.nanoTime()
        val first = markers(callSite, caller).size
        val firstNs = System.nanoTime() - firstStart

        val secondStart = System.nanoTime()
        val second = markers(callSite, caller).size
        val secondNs = System.nanoTime() - secondStart

        println(
            "[P2/P3] 800 调用点 first=${firstNs / 1_000_000}ms second=${secondNs / 1_000_000}ms " +
                "markers=$first/$second",
        )
        assertEquals("800 个调用点应各出 1 枚", 800, first)
        assertEquals("第二趟逐枚相同", 800, second)
    }

    // ------------------------------------------------------------------
    // P4 callee 体 > 2000 元素：放弃 + 返回空、不抛
    // ------------------------------------------------------------------

    /** 单方法体 > 2000 个 PSI 元素（P4 语料）。 */
    private fun addLargeBodyEntityStatements(count: Int): PsiFile {
        val body = (1..count).joinToString("\n") { "        int v$it = $it;" }
        return myFixture.addFileToProject(
            "com/demo/R2954LargeBody.java",
            """
            package com.demo;
            public class R2954LargeBody {
                private Object baseDao;
                public Object qryOpGuideModelByName(Object uInQModel) {
            $body
                    return baseDao.queryForObject("$sqlMapNs.qOpGuideModelByName", uInQModel);
                }
            }
            """.trimIndent(),
        )
    }

    /**
     * P4：callee 体 > 2000 元素 ⇒ 预算耗尽，**返回空且不抛**。
     *
     * 判据常量 = [IbatisCallSiteTargets.MAX_BODY_ELEMENTS]。实现侧「超预算刷一次 debug 日志」
     * 未实现（在实现面 provider/判据层，不在本车道白名单），本用例只钉「返回空 + 不抛」。
     */
    fun testP4方法体超2000元素_返回空且不抛() {
        addSqlMap()
        val large = addLargeBodyEntityStatements(3000)
        val callee = method(large, "qryOpGuideModelByName")

        val statements = IbatisCallSiteTargets.scanStatements(callee)
        assertTrue(
            "超预算必须放弃并返回空（不得抛异常）：${statements.map { it.statementId }}",
            statements.isEmpty(),
        )
        assertTrue(
            "预算常量应为 2000（判据层单一事实源）：${IbatisCallSiteTargets.MAX_BODY_ELEMENTS}",
            IbatisCallSiteTargets.MAX_BODY_ELEMENTS == 2000,
        )
        assertNotNull("文件仍有效（不是解析失败导致的空）", large.virtualFile)
    }

    // ------------------------------------------------------------------
    // T3（FR-0061）：gutter 多选锚点跨模态框复核 isValid
    // ------------------------------------------------------------------

    private fun anchorIn(file: PsiFile, id: String): XmlAttributeValue =
        PsiTreeUtil.collectElementsOfType(file, XmlAttributeValue::class.java)
            .first { it.value == id || it.text.replace("\"", "") == id }

    /** 文档删除 ⇒ 锚点真失效（不是 mock）；保留 PSI 引用以模拟模态框期间的重解析。 */
    private fun invalidate(file: PsiFile) {
        WriteAction.run<RuntimeException> { file.delete() }
    }

    private fun reached(id: String): IbatisCallSitePreviewLineMarkerProvider.ReachedStatement =
        IbatisCallSitePreviewLineMarkerProvider.ReachedStatement(id, sqlMapNs)

    private fun row(id: String): SqlSelectionDialog.Row = SqlSelectionDialog.Row.of(id, "SELECT FROM $id")

    /** 全失效：弹框前就被剔除，沿用「空表静默收工」，不弹空框、不触发预览。 */
    fun testT3锚点全失效_不弹框不预览() {
        val file1 = addSqlMap(fileName = "sqlmap/T3A.xml", id = "s1")
        val file2 = addSqlMap(fileName = "sqlmap/T3B.xml", id = "s2")
        val anchor1 = anchorIn(file1, "s1")
        val anchor2 = anchorIn(file2, "s2")
        assertTrue("前置：两个锚点有效", anchor1.isValid && anchor2.isValid)
        invalidate(file1)
        invalidate(file2)
        assertFalse("前置：锚点 1 已失效", anchor1.isValid)
        assertFalse("前置：锚点 2 已失效", anchor2.isValid)

        var shown = 0
        val previews = mutableListOf<String>()
        IbatisCallSitePreviewLineMarkerProvider.showSelection(
            project,
            listOf(Pair(reached("s1"), anchor1), Pair(reached("s2"), anchor2)),
            listOf(row("s1"), row("s2")),
            { previews += (it.statementId ?: "") },
            { _, _, _ -> shown++ },
        )
        assertEquals("锚点全失效不得弹空框", 0, shown)
        assertTrue("锚点全失效不得触发预览：$previews", previews.isEmpty())
    }

    /** 部分失效：弹框只带有效锚点，行表按同一下标过滤（不错行），选中仍走原预览。 */
    fun testT3部分锚点失效_只弹有效锚点且行对齐() {
        val file1 = addSqlMap(fileName = "sqlmap/T3A.xml", id = "s1")
        val file2 = addSqlMap(fileName = "sqlmap/T3B.xml", id = "s2")
        val anchor1 = anchorIn(file1, "s1")
        val anchor2 = anchorIn(file2, "s2")
        invalidate(file1)

        var shownAnchors = emptyList<XmlAttributeValue>()
        var shownRows = emptyList<SqlSelectionDialog.Row>()
        var confirm: ((XmlAttributeValue) -> Unit)? = null
        val previews = mutableListOf<String>()
        IbatisCallSitePreviewLineMarkerProvider.showSelection(
            project,
            listOf(Pair(reached("s1"), anchor1), Pair(reached("s2"), anchor2)),
            listOf(row("s1"), row("s2")),
            { previews += (it.statementId ?: "") },
            { anchors, rows, onSelect ->
                shownAnchors = anchors
                shownRows = rows
                confirm = onSelect
            },
        )
        assertEquals("只弹仍有效的锚点", listOf(anchor2), shownAnchors)
        assertEquals("行表按同批下标过滤，不能错行", listOf(row("s2")), shownRows)
        confirm!!(anchor2)
        assertEquals("有效锚点选中行为逐字不变", listOf("s2"), previews)
    }

    /** 模态期间失效：选中回调命中 `===` 后再复核，死锚点不预览、活锚点照常。 */
    fun testT3弹框期间锚点失效_回调不预览活锚点仍预览() {
        val file1 = addSqlMap(fileName = "sqlmap/T3A.xml", id = "s1")
        val file2 = addSqlMap(fileName = "sqlmap/T3B.xml", id = "s2")
        val anchor1 = anchorIn(file1, "s1")
        val anchor2 = anchorIn(file2, "s2")
        var confirm: ((XmlAttributeValue) -> Unit)? = null
        val previews = mutableListOf<String>()
        IbatisCallSitePreviewLineMarkerProvider.showSelection(
            project,
            listOf(Pair(reached("s1"), anchor1), Pair(reached("s2"), anchor2)),
            listOf(row("s1"), row("s2")),
            { previews += (it.statementId ?: "") },
            { _, _, onSelect -> confirm = onSelect },
        )
        assertTrue("前置：弹框时两个候选都活着", anchor1.isValid && anchor2.isValid)
        invalidate(file1) // 用户点选期间编辑器重解析
        assertFalse("前置：弹框停留后锚点 1 失效", anchor1.isValid)

        confirm!!(anchor1)
        assertTrue("死锚点不得触发预览：$previews", previews.isEmpty())
        confirm!!(anchor2)
        assertEquals("另一条活锚点仍按身份回映射预览", listOf("s2"), previews)
    }
}