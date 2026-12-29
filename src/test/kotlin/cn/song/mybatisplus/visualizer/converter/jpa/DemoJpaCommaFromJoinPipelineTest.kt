package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.testutil.SandboxHeavyPlatformTestCase
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import cn.song.mybatisplus.visualizer.ui.gutter.CustomDaoHqlGutterLineMarkerProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File

/**
 * T-JpaCommaFromJoin 端到端守卫（demo 语料形态 20 `findByCommaInnerJoin`）。
 *
 * 用户报障形态：HQL 逗号式内连接 `from WmsDockBooking booking, WmsAsn asn where ...`
 * ——FROM 列表第二个实体/别名此前不进入别名作用域，导致 `WmsAsn` 不换表名、
 * `asn.asnCode` 不映射列名。本类装载 demo 工程真实 4 个文件，走
 * `CustomDaoHqlLocator.locate → JpaEntityResolver.resolve → HqlConverter.convert` 全链，
 * 钉住「两表表名 + 两表属性列名 + gutter 图标恰 1 枚」。
 *
 * 夹具来源：demo 仓兄弟目录。demo 仓已物理分层为 `jpa/jpa-hibernate-demo`（旧路径
 * `jpa-hibernate-demo` 保留兼容）；工作树里仓库根比主仓深两层，故候选含 `../`/`../../`/`../../../`。
 * 与 [MapParamsGenericBaseDemoPipelineTest] 同口径：CI 未克隆 demo 仓时夹具缺失 → 默认跳过并打印原因，
 * 设 `MSW_DEMO_REQUIRED=1` 时强制失败。
 */
class DemoJpaCommaFromJoinPipelineTest : SandboxHeavyPlatformTestCase() {

    private val demoRoot: File
        get() = demoRootCandidates().firstOrNull { it.isDirectory } ?: demoRootCandidates().first()

    private fun demoRootCandidates(): List<File> = buildList {
        System.getProperty("mpDemoProjectDir")?.let { add(File(it, "jpa/jpa-hibernate-demo/src/main/java/cn/song/jpademo")) }
        for (prefix in listOf("../", "../../", "../../../")) {
            add(File(prefix + "mybatis-plus-sql-visualizer-demo/jpa/jpa-hibernate-demo/src/main/java/cn/song/jpademo"))
            add(File(prefix + "mybatis-plus-sql-visualizer-demo/jpa-hibernate-demo/src/main/java/cn/song/jpademo"))
        }
    }

    private val fixtureFiles = listOf(
        "entity/WmsDockBooking.java",
        "entity/WmsAsn.java",
        "entity/UpdateInfo.java",
        "service/impl/HibernateTemplateDemoServiceImpl.java",
    )

    private lateinit var srcRoot: VirtualFile
    private lateinit var hostFile: PsiFile

    @Throws(Exception::class)
    override fun setUp() {
        super.setUp()
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        val missing = fixtureFiles.filterNot { File(demoRoot, it).exists() }
        if (missing.isNotEmpty()) {
            val required = System.getenv("MSW_DEMO_REQUIRED") == "1"
            val message = "SKIP DemoJpaCommaFromJoinPipelineTest: demo 夹具缺失（CI 未克隆 demo 仓）: $missing"
            if (required) error(message)
            println(message)
            return
        }
        val root = createTestProjectStructure()
        val src = WriteCommandAction.runWriteCommandAction<VirtualFile>(project, Computable {
            root.findChild("src") ?: root.createChildDirectory(this, "src")
        })
        srcRoot = ModuleRootManager.getInstance(module).sourceRoots.firstOrNull() ?: src
        val host = addDemoFile("service/impl/HibernateTemplateDemoServiceImpl.java")
        addDemoFile("entity/WmsDockBooking.java")
        addDemoFile("entity/WmsAsn.java")
        addDemoFile("entity/UpdateInfo.java")
        // 形态 20 在 demo 分支 lane/T-JpaCommaFromJoin-demo-case 上；CI 克隆的是 demo master，
        // 尚未合入时该方法不存在——与夹具缺失同口径跳过（MSW_DEMO_REQUIRED=1 强制失败），
        // 待 demo 分支合 master 后本守卫自动生效。
        val hasForm20 = PsiTreeUtil.collectElementsOfType(host, PsiMethod::class.java)
            .any { it.name == "findByCommaInnerJoin" }
        if (!hasForm20) {
            val required = System.getenv("MSW_DEMO_REQUIRED") == "1"
            val message = "SKIP DemoJpaCommaFromJoinPipelineTest: demo 语料尚无形态 20 findByCommaInnerJoin" +
                "（demo 分支 lane/T-JpaCommaFromJoin-demo-case 未合 master）"
            if (required) error(message)
            println(message)
            return
        }
        hostFile = host
    }

    private fun addDemoFile(relative: String): PsiFile {
        val f = File(demoRoot, relative)
        assertTrue("demo 文件应存在: $f", f.exists())
        return WriteCommandAction.runWriteCommandAction<PsiFile>(project, Computable {
            val pkgDir = VfsUtil.createDirectories(srcRoot.path + "/cn/song/jpademo/" + relative.substringBeforeLast('/'))
            val vf = pkgDir.findChild(f.name) ?: pkgDir.createChildData(this, f.name)
            VfsUtil.saveText(vf, f.readText())
            PsiManager.getInstance(project).findFile(vf)!!
        })
    }

    private fun findMethod(methodName: String): PsiMethod =
        PsiTreeUtil.collectElementsOfType(hostFile, PsiMethod::class.java)
            .firstOrNull { it.name == methodName }
            ?: error("宿主类缺少方法: $methodName")

    private fun findByQueryCallIn(method: PsiMethod): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(method, PsiMethodCallExpression::class.java)
            .firstOrNull { it.methodExpression.referenceName == "findByQuery" }
            ?: error("findByCommaInnerJoin 内缺少 commonDao.findByQuery 调用")

    private fun resolveBookingTable(): TableInfo {
        val facade = JavaPsiFacade.getInstance(project)
        val entityClass: PsiClass =
            facade.findClass("cn.song.jpademo.entity.WmsDockBooking", GlobalSearchScope.allScope(project))
                ?: facade.findClass("WmsDockBooking", GlobalSearchScope.allScope(project))
                ?: com.intellij.psi.search.PsiShortNamesCache.getInstance(project)
                    .getClassesByName("WmsDockBooking", GlobalSearchScope.allScope(project)).firstOrNull()
                ?: error("项目中应能解析到实体 WmsDockBooking（检查 4 个 demo 文件是否落在 source root 的包目录下）")
        return JpaEntityResolver().resolve(entityClass)
    }

    /** 形态 20 全链：逗号内连接副表表名与副表属性列名都映射正确。 */
    fun testForm20_commaInnerJoin_secondaryEntityAndColumnsMapped() {
        if (!::hostFile.isInitialized) return
        val method = findMethod("findByCommaInnerJoin")
        val call = findByQueryCallIn(method)
        val info = CustomDaoHqlLocator.locate(call)
        assertNotNull("commonDao.findByQuery 的逗号内连接 HQL 应被定位器认领", info)
        assertTrue("HQL 应含逗号 FROM 两表: ${info!!.hql}", info.hql.contains("WmsDockBooking booking, WmsAsn asn"))
        assertEquals("根实体应为 WmsDockBooking", "WmsDockBooking", info.entityClassName)

        val table = resolveBookingTable()
        assertEquals("wms_dock_booking", table.tableName)

        val result = HqlConverter.convert(info.hql, table, project)
        val sql = result.sql
        println("[DemoJpaCommaFromJoin] sql=$sql degradations=${result.degradations}")
        assertTrue("首表应换表名 wms_dock_booking: $sql", sql.contains("wms_dock_booking booking"))
        assertTrue("副表应换表名 wms_asn: $sql", sql.contains("wms_asn asn"))
        assertFalse("副表实体名 WmsAsn 不得残留: $sql", sql.contains("WmsAsn"))
        assertTrue("首表属性应映射 warehouse_id: $sql", sql.contains("booking.warehouse_id"))
        assertTrue("副表属性应映射 warehouse_id: $sql", sql.contains("asn.warehouse_id"))
        assertTrue("副表属性应映射 asn_code: $sql", sql.contains("asn.asn_code"))
    }

    /** 形态 20 入口：`commonDao.findByQuery` 调用行恰 1 枚自定义 DAO HQL gutter 图标。 */
    fun testForm20_commaInnerJoin_gutterIconOnCallSite() {
        if (!::hostFile.isInitialized) return
        val method = findMethod("findByCommaInnerJoin")
        val call = findByQueryCallIn(method)
        val provider: LineMarkerProvider = CustomDaoHqlGutterLineMarkerProvider()
        val fileText = call.containingFile.text
        val callLine = StringUtil.offsetToLineNumber(fileText, call.textRange.startOffset)
        val icons = PsiTreeUtil.collectElementsOfType(call, PsiIdentifier::class.java)
            .filter { it.parent is PsiReferenceExpression && it.text == "findByQuery" }
            .filter { StringUtil.offsetToLineNumber(fileText, it.textRange.startOffset) == callLine }
            .count { provider.getLineMarkerInfo(it) != null }
        assertEquals("commonDao.findByQuery 调用行应恰 1 枚 gutter 图标", 1, icons)
    }
}
