package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.fixture.DemoLayout
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryLocator
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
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
 * Map 后缀算子端到端守卫（T-MSW）：真实 demo 语料 + 真实索引，非 GUI。
 *
 * 为什么是 Heavy：实体解析要跨文件 resolve `UserEntity`，LightPlatform 的
 * PsiShortNamesCache / 文件索引不可用（与 [DemoJpaSqlPipelineTest] 同因）。
 *
 * 链路：`MapParamsQueryLocator.locate(call)` → `JpaEntityResolver.resolve` →
 * `MapParamsConverter` / `MapParamsWriteConverter` → `SqlGenerator.generate`。
 *
 * demo 夹具来自兄弟仓 `mybatis-plus-sql-visualizer-demo` 的 `lane/msw-demo`；
 * 该分支尚未合入 demo master，CI 克隆的 demo master 没有这些文件。
 * 因此：文件缺失时默认跳过（打印 SKIP 原因），本地用
 * `MSW_DEMO_REQUIRED=1 ./gradlew test --tests ...` 强制要求夹具存在。
 */
class MapParamsDemoPipelineTest : HeavyPlatformTestCase() {

    /** 放行 VFS 根的 Disposable；测试进程内长存，不随单个用例释放。 */
    private val sandboxRootsDisposable: com.intellij.openapi.Disposable = com.intellij.openapi.Disposable { }

    private val demoRoot = DemoLayout.demoPath("jpa-hibernate-demo", "src/main/java/cn/song/jpademo")

    private lateinit var srcRoot: VirtualFile
    private lateinit var hostFile: PsiFile

    private val fixtureFiles = listOf(
        "service/impl/MapParamsJpaServiceImpl.java",
        "service/MapParamsJpaService.java",
        "repository/MapParamsJpaRepository.java",
        "repository/UserMapParamsRepository.java",
        "repository/MapParamsConditions.java",
        "entity/UserEntity.java",
    )

    @Throws(Exception::class)
    override fun setUp() {
        // T-MSW 修复（2026-12-07）：放行 VFS 根必须早于 `super.setUp()`——
        // HeavyPlatformTestCase.setUp() 内部即触发首次索引扫描；等到 setUp 末尾再放行已经晚了。
        allowSandboxPluginRoot()
        super.setUp()
        val missing = fixtureFiles.filterNot { File(demoRoot, it).exists() }
        if (missing.isNotEmpty()) {
            val required = System.getenv("MSW_DEMO_REQUIRED") == "1"
            val message = "demo 夹具缺失（demo master 尚未合入 lane/msw-demo）：$missing"
            if (required) error(message)
            println("SKIP MapParamsDemoPipelineTest: $message")
            return
        }
        val root = createTestProjectStructure()
        val src = WriteCommandAction.runWriteCommandAction<VirtualFile>(project, Computable {
            root.findChild("src") ?: root.createChildDirectory(this, "src")
        })
        srcRoot = com.intellij.openapi.roots.ModuleRootManager.getInstance(module).sourceRoots.firstOrNull() ?: src
        fixtureFiles.forEach { addDemoFile(it) }
        hostFile = addDemoFile("service/impl/MapParamsJpaServiceImpl.java")
    }

    /** 把真实 demo 文件落进 source root 下 cn/song/jpademo/<relative>（保留包目录层级）。 */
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

    private fun findMethod(methodName: String): PsiMethod {
        val methods = PsiTreeUtil.collectElementsOfType(hostFile, PsiMethod::class.java)
        return methods.firstOrNull { it.name == methodName }
            ?: error("宿主类缺少方法: $methodName")
    }

    private fun findCall(methodName: String, callName: String): PsiMethodCallExpression {
        val method = findMethod(methodName)
        return PsiTreeUtil.collectElementsOfType(method, PsiMethodCallExpression::class.java)
            .firstOrNull { it.methodExpression.referenceName == callName }
            ?: error("方法 $methodName 内缺少调用: $callName")
    }

    private fun resolveUserTable(model: cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel): TableInfo {
        val entityClass = model.entityClass
        assertNotNull("receiver 泛型应解析出实体类", entityClass)
        val table = JpaEntityResolver().resolve(entityClass!!)
        assertEquals("实体表名", "user", table.tableName)
        return table
    }

    private fun normalize(sql: String): String = sql.replace(Regex("\\s+"), " ").trim()

    /** 读：`findAllByParams` 的 eq / like / in / between / isNull / orderBy 全链。 */
    fun testReadFindAllByParams_endToEnd() {
        if (!::hostFile.isInitialized) return
        val call = findCall("findAllByParams", "findAllByParams")
        val model = MapParamsQueryLocator.locate(call)
        assertNotNull("findAllByParams(Map) 应被定位器认领", model)
        val table = resolveUserTable(model!!)
        assertEquals("语句种类", cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind.SELECT, model.kind)

        val conversion = MapParamsConverter.convert(model, table)
        val statement = conversion.statement
        assertNotNull("读路径应产出语句模型；warnings=${conversion.warnings}", statement)
        val sql = normalize(SqlGenerator.generate(statement!!))
        assertTrue("SQL 应含 username LIKE: $sql", sql.contains("username LIKE", ignoreCase = true))
        assertTrue("SQL 应含 status =: $sql", sql.contains("status =", ignoreCase = true))
        assertTrue("SQL 应含 status IN: $sql", sql.contains("status IN", ignoreCase = true))
        assertTrue("SQL 应含 age BETWEEN: $sql", sql.contains("age BETWEEN", ignoreCase = true))
        assertTrue("SQL 应含 email IS NULL: $sql", sql.contains("email IS NULL", ignoreCase = true))
        assertTrue("SQL 应含 ORDER BY age DESC: $sql", sql.contains("ORDER BY age DESC", ignoreCase = true))
    }

    /**
     * 读：`findAllByParamsByVariables` —— 条件 Map 先落**局部变量**、逐条 `params.put(...)`，再传变量。
     *
     * 这条形态与 `findAllByParams`（双括号初始化，调用点内联）**同语义不同形态**：
     * `ArgResolver.resolveMapLiteral` 的变量分支若只取 `variable.initializer`，空
     * `new HashMap<>()` 就被当成空 Map，WHERE 整段丢失、面板退化成全表查询
     * （真机读数：`SELECT ... FROM \`user\``，无 WHERE）。
     *
     * 判据取「逐条算子都在场」而不是完整 SQL 字符串：列顺序 / 换行 / 表名格式化都会让断言变脆。
     */
    fun testReadFindAllByParamsByVariables() {
        if (!::hostFile.isInitialized) return
        val call = findCall("findAllByParamsByVariables", "findAllByParams")
        val model = MapParamsQueryLocator.locate(call)
        assertNotNull("findAllByParamsByVariables 内的 findAllByParams(params) 应被定位器认领", model)
        val table = resolveUserTable(model!!)
        assertEquals("语句种类", cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind.SELECT, model.kind)
        assertTrue(
            "局部变量逐条 put 应可静态还原，不该判为不可解析：${model.unresolvedReason}",
            !model.unresolved,
        )

        val conversion = MapParamsConverter.convert(model, table)
        val statement = conversion.statement
        assertNotNull("读路径应产出语句模型；warnings=${conversion.warnings}", statement)
        val sql = normalize(SqlGenerator.generate(statement!!))
        println("[MapParamsDemo] findAllByParamsByVariables → $sql")
        assertTrue("SQL 应含 username LIKE: $sql", sql.contains("username LIKE", ignoreCase = true))
        assertTrue("SQL 应含 status =: $sql", sql.contains("status =", ignoreCase = true))
        assertTrue("SQL 应含 age BETWEEN: $sql", sql.contains("age BETWEEN", ignoreCase = true))
        assertTrue("SQL 应含 email IS NULL: $sql", sql.contains("email IS NULL", ignoreCase = true))
        assertTrue("SQL 应含 ORDER BY age ASC: $sql", sql.contains("ORDER BY age ASC", ignoreCase = true))
        assertTrue("不应退化为全表查询（WHERE 缺失）: $sql", sql.contains("WHERE", ignoreCase = true))
    }

    /** 写：`deleteByParams` → DELETE + 条件。 */
    fun testWriteDeleteByParams_endToEnd() {
        if (!::hostFile.isInitialized) return
        val call = findCall("deleteByParams", "deleteByParams")
        val model = MapParamsQueryLocator.locate(call)
        assertNotNull("deleteByParams(Map) 应被定位器认领", model)
        val table = resolveUserTable(model!!)
        assertEquals("语句种类", cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind.DELETE, model.kind)

        val conversion = MapParamsWriteConverter.convert(model, table)
        val statement = conversion.statement
        assertNotNull("写路径应产出语句模型；warnings=${conversion.warnings}", statement)
        val sql = normalize(SqlGenerator.generate(statement!!))
        assertTrue("SQL 应为 DELETE: $sql", sql.startsWith("DELETE FROM", ignoreCase = true))
        assertTrue("SQL 应含 id IN: $sql", sql.contains("id IN", ignoreCase = true))
        assertTrue("SQL 应含 status <>: $sql", sql.contains("status <>", ignoreCase = true))
    }

    /** 写：`updateByParams(where, set)` → UPDATE，SET/WHERE 不得颠倒。 */
    fun testWriteUpdateByParams_endToEnd() {
        if (!::hostFile.isInitialized) return
        val call = findCall("updateByParams", "updateByParams")
        val model = MapParamsQueryLocator.locate(call)
        assertNotNull("updateByParams(where, set) 应被定位器认领", model)
        val table = resolveUserTable(model!!)
        assertEquals("语句种类", cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind.UPDATE, model.kind)

        val conversion = MapParamsWriteConverter.convert(model, table)
        val statement = conversion.statement
        assertNotNull("写路径应产出语句模型；warnings=${conversion.warnings}", statement)
        val sql = normalize(SqlGenerator.generate(statement!!))
        assertTrue("SQL 应为 UPDATE: $sql", sql.startsWith("UPDATE", ignoreCase = true))
        assertTrue("SET 应含 status =: $sql", sql.contains("SET status =", ignoreCase = true))
        assertTrue("SET 应含 email =: $sql", sql.contains("email =", ignoreCase = true))
        assertTrue("WHERE 应含 age <: $sql", sql.contains("WHERE age <", ignoreCase = true))
        assertTrue("WHERE 应含 email IS NULL: $sql", sql.contains("email IS NULL", ignoreCase = true))
        // SET/WHERE 不得颠倒：WHERE 段里不应出现 status =
        val wherePart = sql.substringAfter("WHERE", "")
        assertTrue("WHERE 段不应混入 SET 的 status =: $sql", !wherePart.contains("status ="))
    }

    /**
     * 放行测试沙盒插件目录的 VFS 根访问（冷沙箱必做）。
     *
     * 冷沙箱首跑时初始扫描会读到 `.intellijPlatform/sandbox/.../plugins-test/<plugin>/lib/<plugin>.jar`，
     * 被测试态 VFS 根白名单拦下 → 扫描任务判失败 → 索引永不 ready → `waitUntilIndexesAreReady` 超时。
     * 同款先例与实测记录见 `EmbeddedShellParentTest#allowSandboxPluginRoot`（2026-12-03）。
     */
    private fun allowSandboxPluginRoot() {
        val roots = buildList {
            runCatching { PathManager.getPluginsPath() }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
            // JVM 参数 `idea.plugins.path`（Gradle 测试 worker 实际注入的 plugins 路径）
            System.getProperty("idea.plugins.path")?.takeIf { it.isNotBlank() }?.let(::add)
            // 沙盒版本目录（`.../IU-2024.3.7.1`）：一次覆盖 plugins-test / config-test / system-test
            runCatching { PathManager.getConfigPath() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { add(File(it).parent) }
            System.getProperty("idea.config.path")?.takeIf { it.isNotBlank() }?.let { add(File(it).parent) }
            var dir: File? = runCatching { File(System.getProperty("user.dir") ?: ".").absoluteFile }.getOrNull()
            while (dir != null) {
                File(dir, ".intellijPlatform/sandbox").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
                dir = dir.parentFile
            }
        }
        if (roots.isEmpty()) return
        println("[MapParamsDemo] allowRootAccess roots=${roots.joinToString("|")}")
        runCatching { VfsRootAccess.allowRootAccess(sandboxRootsDisposable, *roots.toTypedArray()) }
            .onSuccess { println("[MapParamsDemo] allowRootAccess OK") }
            .onFailure { println("[MapParamsDemo] allowRootAccess 失败：$it") }
        }
}
