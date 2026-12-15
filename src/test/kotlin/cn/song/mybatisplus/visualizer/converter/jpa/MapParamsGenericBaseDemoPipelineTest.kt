package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryLocator
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import cn.song.mybatisplus.visualizer.ui.gutter.JpaGutterLineMarkerProvider
import cn.song.mybatisplus.visualizer.ui.gutter.SqlGutterLineMarkerProvider
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.HeavyPlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File

/**
 * 永久端到端守卫（T-JpaGenericCoreMapParams 车道 A / T1）：**泛型基类 + 子类调用**。
 *
 * 语料是 demo 仓 master 上的**用户 PR #2 原文**（`jpa-hibernate-demo` 的 7 个文件），
 * 调用点 `TestUserService.findAllByParam()`：
 * ```java
 * class TestUserService extends CoreCurdService<TestUserEntity, TestUserRepository> {
 *     List<TestUserEntity> list = findAllByParams(MapUtil.builder(...).put("username_like", "wang").build());
 * }
 * // 基类：List<T> findAllByParams(Map<String, Object> map)
 * ```
 *
 * 为什么是 Heavy：实体解析要跨文件 resolve（子类 → 泛型基类 → `TestUserEntity` → `@Table`），
 * Light 环境没有真实索引，`PsiClass.superTypes` 与跨文件 resolve 都不可靠。
 *
 * 断言链（对齐验收口径「图标 1 枚 / 实体 TestUserEntity / 表 user / SQL 含 username LIKE 与 wang」）：
 *  1. 调用行上 [JpaGutterLineMarkerProvider] 恰好 1 枚图标（入口在，且不与 crud 场景 E 重复）；
 *  2. [MapParamsQueryLocator.locate] 的 `entityClassName == TestUserEntity`（**本车道修的就是这条**）；
 *  3. [JpaEntityResolver] 表名 `user`；
 *  4. [MapParamsConverter] + [SqlGenerator] 的 SQL 含 `username LIKE` 且含参数值 `wang`。
 *
 * 夹具来源：demo 仓的兄弟目录（CI 用 `dev-support/test-demo/setup-test-env.ps1` 克隆 master 到固定位置）。
 * 这 7 个文件已合入 demo master；但 CI 的 testShards 并不保证克隆 demo 仓，因此与
 * [MapParamsDemoPipelineTest] 同口径：夹具缺失时默认跳过并打印原因，本地/CI 需要硬校验时
 * 设 `MSW_DEMO_REQUIRED=1` 强制失败。
 */
class MapParamsGenericBaseDemoPipelineTest : HeavyPlatformTestCase() {

    /** 放行 VFS 根的 Disposable；测试进程内长存，不随单个用例释放。 */
    private val sandboxRootsDisposable: com.intellij.openapi.Disposable = com.intellij.openapi.Disposable { }

    /**
     * demo 仓根。候选按顺序取第一个存在的目录：
     *  1. 系统属性 `mpDemoProjectDir`（显式指定）；
     *  2. `../mybatis-plus-sql-visualizer-demo`（主仓工作区）；
     *  3. `../../../mybatis-plus-sql-visualizer-demo`（**工作树**：仓库根在 `.worktrees/<名>/` 下，
     *     比主仓深两层，剥掉 `.worktrees/<名>` 才回到兄弟目录）。
     *
     * 与 `WrapperRealWorldDemoPreviewTest` 同款先例：少了第 3 条，本用例在工作树里会因夹具
     * 「看起来缺失」而误判——本类不设跳过，所以那会变成假红。
     */
    private val demoRoot: File
        get() = demoRootCandidates().firstOrNull { it.isDirectory } ?: demoRootCandidates().first()

    private fun demoRootCandidates(): List<File> = listOfNotNull(
        System.getProperty("mpDemoProjectDir")?.let { File(it, "jpa-hibernate-demo/src/main/java/cn/song/jpademo") },
        File("../mybatis-plus-sql-visualizer-demo/jpa-hibernate-demo/src/main/java/cn/song/jpademo"),
        File("../../mybatis-plus-sql-visualizer-demo/jpa-hibernate-demo/src/main/java/cn/song/jpademo"),
        File("../../../mybatis-plus-sql-visualizer-demo/jpa-hibernate-demo/src/main/java/cn/song/jpademo"),
    )

    /** 用户 PR #2 的 7 个文件（`core/` 四件 + `entity/` + `repository/` + `service/impl/`）。 */
    private val fixtureFiles = listOf(
        "core/EntityTemplate.java",
        "core/QueryForm.java",
        "core/CoreRepository.java",
        "core/CoreCurdService.java",
        "entity/TestUserEntity.java",
        "repository/TestUserRepository.java",
        "service/impl/TestUserService.java",
    )

    private lateinit var srcRoot: VirtualFile
    private lateinit var hostFile: PsiFile

    @Throws(Exception::class)
    override fun setUp() {
        // 放行 VFS 根必须早于 `super.setUp()`（HeavyPlatformTestCase.setUp 内部即触发首次索引扫描），
        // 与 MapParamsDemoPipelineTest / EmbeddedShellParentTest 同款先例。
        allowSandboxPluginRoot()
        super.setUp()
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        val missing = fixtureFiles.filterNot { File(demoRoot, it).exists() }
        if (missing.isNotEmpty()) {
            val required = System.getenv("MSW_DEMO_REQUIRED") == "1"
            val message = "SKIP MapParamsGenericBaseDemoPipelineTest: demo 夹具缺失（CI 未克隆 demo 仓）: $missing"
            if (required) error(message)
            println(message)
            return
        }
        val root = createTestProjectStructure()
        val src = WriteCommandAction.runWriteCommandAction<VirtualFile>(project, Computable {
            root.findChild("src") ?: root.createChildDirectory(this, "src")
        })
        srcRoot = ModuleRootManager.getInstance(module).sourceRoots.firstOrNull() ?: src
        fixtureFiles.forEach { addDemoFile(it) }
        hostFile = addDemoFile("service/impl/TestUserService.java")
    }

    /** 把真实 demo 文件落进 source root 下 cn/song/jpademo/<relative>（保留包目录层级）。 */
    private fun addDemoFile(relative: String): PsiFile {
        val file = File(demoRoot, relative)
        assertTrue("demo 夹具应存在（demo master 上的用户 PR #2）: $file", file.exists())
        return WriteCommandAction.runWriteCommandAction<PsiFile>(project, Computable {
            val pkgDir = VfsUtil.createDirectories(srcRoot.path + "/cn/song/jpademo/" + relative.substringBeforeLast('/'))
            val vf = pkgDir.findChild(file.name) ?: pkgDir.createChildData(this, file.name)
            VfsUtil.saveText(vf, file.readText())
            PsiManager.getInstance(project).findFile(vf)!!
        })
    }

    /** 用户场景调用点：`TestUserService.findAllByParam()` 里的 `findAllByParams(MapUtil...)`。 */
    private fun userScenarioCall(): PsiMethodCallExpression {
        val method = PsiTreeUtil.collectElementsOfType(hostFile, PsiMethod::class.java)
            .singleOrNull { it.name == "findAllByParam" }
            ?: error("宿主类缺少方法 findAllByParam（用户 PR #2 的调用点）")
        return PsiTreeUtil.collectElementsOfType(method, PsiMethodCallExpression::class.java)
            .singleOrNull { it.methodExpression.referenceName == "findAllByParams" }
            ?: error("findAllByParam 内缺少 findAllByParams 调用")
    }

    private fun normalize(sql: String): String = sql.replace(Regex("\\s+"), " ").trim()

    /** 调用行图标数：同一行内各 provider 对每个 leaf 产出非 null line marker 的个数。 */
    private fun iconCountOnLine(call: PsiMethodCallExpression, provider: LineMarkerProvider): Int {
        val fileText = call.containingFile.text
        val callLine = StringUtil.offsetToLineNumber(fileText, call.textRange.startOffset)
        return PsiTreeUtil.collectElementsOfType(call, PsiIdentifier::class.java)
            .filter { StringUtil.offsetToLineNumber(fileText, it.textRange.startOffset) == callLine }
            .count { provider.getLineMarkerInfo(it) != null }
    }

    /** 1) 入口图标：调用行恰 1 枚 JPA 图标，且 crud 场景 E 不重复认领。 */
    fun testUserScenarioCallHasExactlyOneJpaGutterIcon() {
        if (!::hostFile.isInitialized) return
        val call = userScenarioCall()
        val jpaProvider: LineMarkerProvider = JpaGutterLineMarkerProvider()
        val crudProvider: LineMarkerProvider = SqlGutterLineMarkerProvider()
        assertEquals("调用行应恰 1 枚 JPA gutter 图标", 1, iconCountOnLine(call, jpaProvider))
        assertEquals("crud 场景 E 不得重复认领（图标不重复）", 0, iconCountOnLine(call, crudProvider))
    }

    /** 2) 实体解析：泛型基类的 `T` 按子类实参替换成 `TestUserEntity`（T1 的核心断言）。 */
    fun testGenericBaseEntityResolvedToSubclassTypeArgument() {
        if (!::hostFile.isInitialized) return
        val call = userScenarioCall()
        val model = MapParamsQueryLocator.locate(call)
        assertNotNull("findAllByParams(MapUtil...) 应被定位器认领", model)
        assertEquals(
            "泛型基类 T 应解析为子类实参 TestUserEntity",
            "TestUserEntity",
            model!!.entityClassName,
        )
        assertNotNull("实体类应可 resolve", model.entityClass)
        assertEquals(MapParamsKind.SELECT, model.kind)
        assertEquals("Map 键应解析出 LIKE 条件", listOf("username_like"), model.whereEntries.map { it.rawKey })
        assertEquals("条件不应被阻断", null, model.unresolvedReason)
    }

    /** 3) 表名：`TestUserEntity` 的 `@Table(name = "user")`。 */
    fun testEntityTableNameIsUser() {
        if (!::hostFile.isInitialized) return
        val model = MapParamsQueryLocator.locate(userScenarioCall())!!
        val entityClass = model.entityClass
        assertNotNull("实体类应可 resolve", entityClass)
        val table: TableInfo = JpaEntityResolver().resolve(entityClass!!)
        assertEquals("实体表名", "user", table.tableName)
        assertTrue("表应含 username 列: ${table.columns.map { it.columnName }}", table.columns.any { it.columnName == "username" })
    }

    /** 4) 全链：定位 → 实体 → 表 → 条件 → SQL。 */
    fun testSqlContainsUsernameLikeAndValue() {
        if (!::hostFile.isInitialized) return
        val model: MapParamsQueryModel = MapParamsQueryLocator.locate(userScenarioCall())!!
        // 先断言实体可解析：泛型替换失效时这里给出可读的 expected/actual，而不是后面 `!!` 的裸 NPE
        assertNotNull("实体类应可 resolve（entityClassName=${model.entityClassName}）", model.entityClass)
        val table = JpaEntityResolver().resolve(model.entityClass!!)
        val conversion = MapParamsConverter.convert(model, table)
        val statement = conversion.statement
        assertNotNull("读路径应产出语句模型；warnings=${conversion.warnings}", statement)
        val sql = normalize(SqlGenerator.generate(statement!!))
        // 读数留痕（验收口径四项一次打齐，排障时不必再加临时探针）；保持 ASCII，避免 CI 日志乱码
        println(
            "[MapParamsGenericBase] reading entityClassName=${model.entityClassName} " +
                "table=${table.tableName} where=${model.whereEntries.map { "${it.rawKey}->${it.propertyPath}/${it.op}" }} " +
                "sql=$sql",
        )
        assertTrue("SQL 应含 username LIKE: $sql", sql.contains("username LIKE", ignoreCase = true))
        assertTrue("SQL 应含参数值 wang: $sql", sql.contains("wang"))
    }

    /**
     * 放行测试沙盒插件目录的 VFS 根访问（冷沙箱必做）。
     *
     * 照抄 `MapParamsDemoPipelineTest.allowSandboxPluginRoot()`：冷沙箱首跑时初始扫描会读到
     * `.intellijPlatform/sandbox/.../plugins-test/<plugin>/lib/<plugin>.jar`，被测试态 VFS 根白名单
     * 拦下 → 扫描判失败 → 索引永不 ready → `waitUntilIndexesAreReady` 超时。
     */
    private fun allowSandboxPluginRoot() {
        val roots = buildList {
            runCatching { PathManager.getPluginsPath() }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
            System.getProperty("idea.plugins.path")?.takeIf { it.isNotBlank() }?.let(::add)
            runCatching { PathManager.getConfigPath() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { add(File(it).parent) }
            System.getProperty("idea.config.path")?.takeIf { it.isNotBlank() }?.let { add(File(it).parent) }
            var dir: File? = runCatching { File(System.getProperty("user.dir") ?: ".").absoluteFile }.getOrNull()
            while (dir != null) {
                File(dir, ".intellijPlatform/sandbox").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
                dir = dir.parentFile
            }
        }
        if (roots.isEmpty()) return
        println("[MapParamsGenericBase] allowRootAccess roots=${roots.joinToString("|")}")
        runCatching { VfsRootAccess.allowRootAccess(sandboxRootsDisposable, *roots.toTypedArray()) }
            .onSuccess { println("[MapParamsGenericBase] allowRootAccess OK") }
            .onFailure { println("[MapParamsGenericBase] allowRootAccess 失败：$it") }
    }
}
