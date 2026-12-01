package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.JavaSdk
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File
import java.nio.file.Files

/**
 * D264 第二组语料（`WrapperRealWorldQueryService` 的 RQ1–RQ11）的**端到端**非 GUI 验证。
 *
 * <p>链路：demo 仓**真实源码树** → 真实 Java PSI（挂真实 JDK + demo pom 声明的依赖 jar）
 * → `WrapperLocator` 定位 → `SqlPreviewService.preview` → 断言 SQL 的 WHERE 子句与参数。</p>
 *
 * <p>与 `WrapperToolClassReproTest`（内联最小夹具）的分工：那边用假 MPJ/MP 类型隔离单个形态；
 * 这边加载真实语料，连 Lombok 实体、四层自研 wrapper、`@Component` 实例工具类一起过一遍，
 * 断言口径直接对齐 demo 文件里每条方法上方的 `expect` 注释。</p>
 *
 * <p>demo 路径口径与仓库既有约定一致：系统属性 `mpDemoProjectDir`，默认兄弟目录
 * `../mybatis-plus-sql-visualizer-demo`。demo 或 `~/.m2` 依赖缺件时用例**显式记录「未验证」并返回**
 * （`build/rw-demo-readings-*.txt` 里有 SKIP 行），与 `JpaJarClassFileAnnotationTest` 的
 * 「环境受限未验证」同口径——CI 分片不装 Maven 依赖，不能让缺件把整片打红。</p>
 *
 * <h3>两个夹具事实（不是插件行为，别误读成缺陷）</h3>
 * <ul>
 *   <li>**Lombok**：demo 实体用 `@Data`，getter 是编译期产物。测试环境没有 Lombok 处理器，
 *       `Entity::getXxx` 方法引用解析不到方法，连带外层调用 `resolveMethod()=null`，跨方法展开
 *       整段不发生（RQ9 实测：链上只剩 `eq`）。故 staging 时按字段补最小 getter。</li>
 *   <li>**SDK**：`HeavyPlatformTestCase` 默认不给模块挂 SDK，`java.util.List` 都解析不到，
 *       `excluded.toArray()` 类型退化成 null，同样会打断方法解析。故挂本机 JDK 作 SDK。</li>
 * </ul>
 */
class WrapperRealWorldDemoPreviewTest : HeavyPlatformTestCase() {

    private val readings = mutableListOf<String>()

    private lateinit var stagedRoot: File

    /** 夹具缺件原因（null = 就绪）；缺件时用例显式记录「未验证」并返回，不伪装通过。 */
    private var skipReason: String? = null

    /** 本用例挂上的 SDK（tearDown 摘除，避免污染其他用例）。 */
    private var attachedJdk: Sdk? = null

    private val demoProjectRoot: File
        get() = File(System.getProperty("mpDemoProjectDir", "../mybatis-plus-sql-visualizer-demo"))

    private val demoModule: File
        get() = File(demoProjectRoot, "custom-wrapper-demo")

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
        stagedRoot = Files.createTempDirectory("mpv-realworld-demo-").toFile()
        skipReason = prepareFixture()
        if (skipReason == null) IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /**
     * 夹具就绪判定：**缺件不 fail**（demo 与 `~/.m2` 都在仓库外，CI 分片不装 Maven 依赖），
     * 按本仓「显式记录、不伪装通过」惯例落一条 SKIP 读数——空跑不能算验过。
     */
    private fun fixtureReady(): Boolean {
        val reason = skipReason ?: return true
        readings += "SKIP 环境受限未验证：$reason"
        return false
    }

    override fun tearDown() {
        try {
            writeReadings()
        } finally {
            attachedJdk?.let { sdk ->
                ApplicationManager.getApplication().runWriteAction { ProjectJdkTable.getInstance().removeJdk(sdk) }
            }
            attachedJdk = null
            stagedRoot.deleteRecursively()
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // RQ1：实例工具类 + 单层就地追加
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND station_id <> 0`（实例调用，qualifier 是注入字段）。 */
    fun testRQ1_instanceHelper() {
        if (!fixtureReady()) return
        assertWhere(
            "viaInstanceHelper",
            "WHERE t.share_scheme_id = ? AND t.station_id <> 0",
            params = listOf("schemeId"),
        )
    }

    // ------------------------------------------------------------------
    // RQ2：工具类内部先查一次可见范围，再 in() 回填形参
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND station_id IN (...)`——结构必须出现，值运行期才有。 */
    fun testRQ2_helperSelfQuery() {
        if (!fixtureReady()) return
        assertWhere(
            "viaHelperSelfQuery",
            "WHERE t.share_scheme_id = ? AND t.station_id IN (?)",
            params = listOf("schemeId", "stationIds"),
        )
    }

    // ------------------------------------------------------------------
    // RQ3：实例工具类返回处理后的 wrapper，调用方重新赋值
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND device_name IS NOT NULL`（`w = decorate(w)` 形态）。 */
    fun testRQ3_instanceHelperReturnReassigned() {
        if (!fixtureReady()) return
        assertWhere(
            "viaInstanceHelperReturnReassigned",
            "WHERE t.share_scheme_id = ? AND t.device_name IS NOT NULL",
            params = listOf("schemeId"),
        )
    }

    // ------------------------------------------------------------------
    // RQ4：内联链直接当实参（没有变量声明行）
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND station_id <> 0`（无声明行时锚点落在消费调用上）。 */
    fun testRQ4_inlineChainArgument() {
        if (!fixtureReady()) return
        assertWhere(
            "viaInlineChainArgument",
            "WHERE t.share_scheme_id = ? AND t.station_id <> 0",
            params = listOf("schemeId"),
        )
    }

    // ------------------------------------------------------------------
    // RQ5：工具类构造并返回自研 wrapper，直接当实参
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND device_name IS NOT NULL`（工厂返回 + 内联消费）。 */
    fun testRQ5_helperBuiltInlineArg() {
        if (!fixtureReady()) return
        assertWhere(
            "viaHelperBuiltInlineArg",
            "WHERE t.share_scheme_id = ? AND t.device_name IS NOT NULL",
            params = listOf("schemeId"),
        )
    }

    // ------------------------------------------------------------------
    // RQ6：泛型形参的工具方法（形参类型里不出现 CustomJoinWrapper）
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND station_id IS NOT NULL AND station_id <> 0`。 */
    fun testRQ6_genericHelper() {
        if (!fixtureReady()) return
        assertWhere(
            "viaGenericHelper",
            "WHERE t.share_scheme_id = ? AND t.station_id IS NOT NULL AND t.station_id <> 0",
            params = listOf("schemeId"),
        )
    }

    // ------------------------------------------------------------------
    // RQ7 / RQ8：同名重载，按实参个数选对签名
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND station_id = ?`（两参数版本）。 */
    fun testRQ7_overloadTwoArgs() {
        if (!fixtureReady()) return
        assertWhere(
            "viaOverloadTwoArgs",
            "WHERE t.share_scheme_id = ? AND t.station_id = ?",
            params = listOf("schemeId", "stationId"),
        )
    }

    /** expect: `WHERE share_scheme_id = ? AND station_id = ? AND device_name IS NOT NULL`（三参数版本）。 */
    fun testRQ8_overloadThreeArgs() {
        if (!fixtureReady()) return
        assertWhere(
            "viaOverloadThreeArgs",
            "WHERE t.share_scheme_id = ? AND t.station_id = ? AND t.device_name IS NOT NULL",
            params = listOf("schemeId", "stationId"),
        )
    }

    // ------------------------------------------------------------------
    // RQ9：变长参数 + 列对象当参数传（当前**未达成** expect，缺陷钉住）
    // ------------------------------------------------------------------

    /**
     * demo expect：`WHERE share_scheme_id = ? AND station_id NOT IN (?, ?)`。
     *
     * 现状（2026-12-01 实测）：`notIn` 已进链，但**条件整条消失**，只在 `warning` 里留了痕迹。
     * 根因：`WrapperStaticHelpers.applyNotIn` 的列是**形参** `SFunction column`，展开后
     * `wrapper.notIn(column, …)` 的列无法静态求值——插件没有「实参 → 形参」替换，
     * `ArgResolver` 求不出列，`QueryWrapperParser` 于是丢弃该条件（降级可见，不是静默错误）。
     *
     * 这是**进度条用例**：expect 一旦达成，本用例的 WHERE 断言会先红，届时把断言改成
     * `AND t.station_id NOT IN (?, ?)` 并改名去掉 `_knownGap`。
     */
    fun testRQ9_varargsColumnParameter_knownGap() {
        if (!fixtureReady()) return
        val result = preview("viaVarargsHelper")
        assertEquals("主表应解析", "car_device_info", result.tableName)
        assertEquals(
            "现状：notIn 已进链，但列是形参，条件整条丢失（demo expect 是 AND t.station_id NOT IN (?, ?)）",
            "WHERE t.share_scheme_id = ?",
            whereOf(result),
        )
        assertTrue(
            "条件丢失必须**可见**（不能静默）：warning 应点名 notIn",
            result.warning?.contains("notIn") == true,
        )
    }

    // ------------------------------------------------------------------
    // RQ10：工具类内部自建嵌套 lambda 分组
    // ------------------------------------------------------------------

    /** expect: `WHERE share_scheme_id = ? AND ( device_name LIKE 'gw-%' OR device_name IN (...) )`——括号必须保留。 */
    fun testRQ10_helperNestedGroup() {
        if (!fixtureReady()) return
        val result = preview("viaHelperNestedGroup")
        assertEquals(
            "括号分组丢失会改变语义（OR 会把外层 AND 全放开）",
            "WHERE t.share_scheme_id = ? AND (t.device_name LIKE 'gw-%' OR t.device_name IN (?))",
            whereOf(result),
        )
        assertEquals("字面量参数应原样落进 SQL，不占位", listOf("schemeId", "names"), result.unresolvedParams)
    }

    // ------------------------------------------------------------------
    // RQ11：调用点自己的 lambda 体内再调工具类（当前**未达成** expect，缺陷钉住）
    // ------------------------------------------------------------------

    /**
     * demo expect：`WHERE share_scheme_id = ? AND ( station_id = ? )`。
     *
     * 现状（2026-12-01 实测）：`and` 进链但分组**为空**，`applyStationOnBase` 被当成一个
     * 「未知链方法」挂在 `NestedArg` 里。根因：`ArgResolver.resolveNestedLambda` 对表达式体
     * lambda 只做 `collectCallChain`（`ArgResolver.kt:174-180`），**不做跨方法展开**；
     * 代码块体也只收「qualifier 落在 lambda 形参上」的调用（`collectBlockBodyCalls`）。
     * 也就是说：lambda 体内的 helper 调用，收集层根本没走 `expandHelperCalls` 那条路。
     *
     * 同样是**进度条用例**：expect 达成后改成断言 `AND (t.station_id = ?)` 并去掉 `_knownGap`。
     */
    fun testRQ11_helperInsideCallSiteLambda_knownGap() {
        if (!fixtureReady()) return
        val result = preview("viaHelperInsideCallSiteLambda")
        assertEquals("主表应解析", "car_device_info", result.tableName)
        assertEquals(
            "现状：and 分组内为空（demo expect 是 AND ( t.station_id = ? )）",
            "WHERE t.share_scheme_id = ?",
            whereOf(result),
        )
        assertTrue(
            "条件丢失必须**可见**：warning 应点名 applyStationOnBase",
            result.warning?.contains("applyStationOnBase") == true,
        )
    }

    // ------------------------------------------------------------------
    // 断言工具
    // ------------------------------------------------------------------

    /** 预览 + 断言「表名 + FROM + WHERE 子句 + 参数名」，失败信息带完整 SQL。 */
    private fun assertWhere(methodName: String, expectedWhere: String, params: List<String>) {
        val result = preview(methodName)
        assertEquals("主表应解析：${result.sql}", "car_device_info", result.tableName)
        assertTrue("FROM 应指向 car_device_info：${result.sql}", result.sql.contains("FROM car_device_info t"))
        assertEquals("WHERE 子句不符：\n${result.sql}", expectedWhere, whereOf(result))
        assertEquals("参数名不符：\n${result.sql}", params, result.unresolvedParams)
        assertTrue("预期条件齐全，不应有降级告警：${result.warning}", result.warning == null)
    }

    /** 取出 `WHERE …` 起的子句，空白归一（多行缩进不影响判定）。 */
    private fun whereOf(result: PreviewResult): String {
        val sql = result.sql
        val idx = sql.indexOf("WHERE")
        assertTrue("预览 SQL 里应有 WHERE：$sql", idx >= 0)
        return sql.substring(idx).replace(Regex("\\s+"), " ").trim()
    }

    private fun preview(methodName: String): PreviewResult {
        val call = consumerCall(methodName)
        val result = SqlPreviewService(project).preview(call)
        assertNotNull("方法 $methodName 的消费调用应能预览出 SQL（返回 null = 定位失败）", result)
        readings += "$methodName | sql=${result!!.sql.replace("\n", " ⏎ ")} | params=${result.unresolvedParams} | warning=${result.warning}"
        return result
    }

    // ------------------------------------------------------------------
    // 真实 demo 源码定位
    // ------------------------------------------------------------------

    private fun serviceClass(): PsiClass {
        val file = File(stagedRoot, "src/cn/song/customwrapperdemo/service/WrapperRealWorldQueryService.java")
        assertTrue("真实 demo 服务类应存在: $file", file.isFile)
        val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)!!
        val psiFile = PsiManager.getInstance(project).findFile(vf) as PsiJavaFile
        return psiFile.classes.single { it.name == "WrapperRealWorldQueryService" }
    }

    private fun method(name: String): PsiMethod {
        val hits = serviceClass().findMethodsByName(name, false)
        assertEquals("方法应唯一: $name", 1, hits.size)
        return hits.single()
    }

    /** 方法体里真正的消费调用（`selectJoinList`），预览锚点就是它。 */
    private fun consumerCall(methodName: String): PsiMethodCallExpression {
        val body = method(methodName).body ?: error("方法无方法体: $methodName")
        val calls = PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression::class.java)
            .filter { it.methodExpression.referenceName == "selectJoinList" }
        assertEquals("方法体内应恰有 1 处 selectJoinList: $methodName", 1, calls.size)
        return calls.single()
    }

    // ------------------------------------------------------------------
    // 夹具装配
    // ------------------------------------------------------------------

    /** 夹具装配；返回 null = 就绪，非 null = 缺件原因（用例据此显式记录「未验证」）。 */
    private fun prepareFixture(): String? {
        val src = File(demoModule, "src/main/java")
        if (!src.isDirectory) {
            return "demo 源码目录不存在：$src（按 dev-support/test-demo/README.md 准备 demo，或 -PmpDemoProjectDir 指定）"
        }
        val m2 = File(System.getProperty("user.home") ?: ".", ".m2/repository")
        val missing = DEMO_JARS.map { File(m2, it) }.filterNot { it.isFile }
        if (missing.isNotEmpty()) {
            return "缺 demo 依赖 jar（先在 demo 仓执行 mvn compile 灌 ~/.m2）：" + missing.joinToString("、")
        }
        stageDemoSources(src)
        attachJdkAsSdk()
        attachDemoLibraries(m2)
        return null
    }

    /** 把 demo 模块的 `src/main/java` 拷到测试临时目录（VfsRootAccess 白名单只放行 tmp）。 */
    private fun stageDemoSources(src: File) {
        val target = File(stagedRoot, "src")
        src.copyRecursively(target, overwrite = true)

        // Lombok 垫片：`@Data` 的 getter 是编译期产物，测试环境没有 Lombok 注解处理器，
        // `Entity::getXxx` 方法引用解析不到方法 → 外层调用 resolveMethod()=null → 跨方法展开
        // 整段不发生。这里按字段补最小 getter，还原「Lombok 已展开」这一编译期事实。
        injectLombokGetters(
            File(target, "cn/song/customwrapperdemo/entity/DeviceInfoEntity.java"),
            listOf("id" to "Integer", "stationId" to "Integer", "shareSchemeId" to "Integer", "deviceName" to "String"),
        )
        injectLombokGetters(
            File(target, "cn/song/customwrapperdemo/dto/DeviceStationDTO.java"),
            listOf("id" to "Integer", "deviceName" to "String", "stationId" to "Integer", "stationName" to "String"),
        )
    }

    /** 在类体末尾补 getter（模拟 Lombok `@Data` 的编译期产物）。 */
    private fun injectLombokGetters(file: File, props: List<Pair<String, String>>) {
        check(file.isFile) { "Lombok 垫片目标不存在: $file" }
        val text = file.readText()
        val end = text.lastIndexOf('}')
        val getters = props.joinToString("\n") { (name, type) ->
            "    public $type get${name.replaceFirstChar { it.uppercase() }}() { return this.$name; }"
        }
        file.writeText(text.substring(0, end) + getters + "\n}\n")
    }

    /**
     * 给测试模块挂**本机 JDK 作为 SDK**（照 `EntityClassFinderIntegrationTest.attachJdkAsSdk` 先例）。
     *
     * 不挂的话 `HeavyPlatformTestCase` 的模块没有 SDK，JDK 类型全部解析不到——demo 里
     * `excluded.toArray()` 类型退化成 null，`applyNotIn(wrapper, Entity::getX, arr)` 于是
     * `resolveMethod()=null`，跨方法展开被静默跳过（实测链上只剩 `eq`，极易误判成插件缺陷）。
     */
    private fun attachJdkAsSdk() {
        val home = System.getProperty("java.home") ?: return
        val sdk = JavaSdk.getInstance().createJdk("mpv-rw-test-jdk", home, false)
        ApplicationManager.getApplication().runWriteAction { ProjectJdkTable.getInstance().addJdk(sdk) }
        attachedJdk = sdk
        val model = ModuleRootManager.getInstance(myModule).modifiableModel
        model.sdk = sdk
        ApplicationManager.getApplication().runWriteAction { model.commit() }
    }

    /**
     * 挂 demo pom 里声明的依赖（版本与 pom 对齐：mp 3.5.2 / mpj 1.5.8）。
     *
     * 只挂解析所需的最小集合：wrapper 父链（mpj-core）、MP 基类与条件方法（mp-core）、
     * 实体注解（mp-annotation）、`IService`/`ServiceImpl`（mp-extension）、
     * mybatis 与 jsqlparser 供父链继续解析。
     */
    private fun attachDemoLibraries(m2: File) {
        val libDir = File(stagedRoot, "libs").apply { mkdirs() }
        DEMO_JARS.forEach { rel ->
            val src = File(m2, rel)
            src.copyTo(File(libDir, src.name), overwrite = true)
        }

        val srcVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(File(stagedRoot, "src"))!!
        ModuleRootModificationUtil.updateModel(myModule) { model ->
            model.addContentEntry(srcVf).addSourceFolder(srcVf, false)
        }
        libDir.listFiles()!!.sortedBy { it.name }.forEach { jar ->
            ModuleRootModificationUtil.addModuleLibrary(
                myModule,
                "jar://" + jar.absolutePath.replace('\\', '/') + "!/",
            )
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    // ------------------------------------------------------------------
    // 读数落盘（失败时查证用；不参与判定）
    // ------------------------------------------------------------------

    private fun writeReadings() {
        if (readings.isEmpty()) return
        val file = File(File(System.getProperty("user.dir"), "build"), "rw-demo-readings-${name}.txt")
        file.parentFile?.mkdirs()
        file.writeText(readings.joinToString(separator = "\n", postfix = "\n"))
    }

    private companion object {
        /**
         * demo pom 声明的依赖（版本与 `custom-wrapper-demo/pom.xml` 对齐）。
         *
         * 只挂解析所需的最小集合：wrapper 父链（mpj-core）、MP 基类与条件方法（mp-core）、
         * 实体注解（mp-annotation）、`IService`/`ServiceImpl`（mp-extension）、
         * mybatis 与 jsqlparser 供父链继续解析。
         */
        val DEMO_JARS = listOf(
            "com/baomidou/mybatis-plus-core/3.5.2/mybatis-plus-core-3.5.2.jar",
            "com/baomidou/mybatis-plus-annotation/3.5.2/mybatis-plus-annotation-3.5.2.jar",
            "com/baomidou/mybatis-plus-extension/3.5.2/mybatis-plus-extension-3.5.2.jar",
            "org/mybatis/mybatis/3.5.10/mybatis-3.5.10.jar",
            "com/github/yulichang/mybatis-plus-join-core/1.5.8/mybatis-plus-join-core-1.5.8.jar",
            "com/github/yulichang/mybatis-plus-join-annotation/1.5.8/mybatis-plus-join-annotation-1.5.8.jar",
            "com/github/jsqlparser/jsqlparser/4.6/jsqlparser-4.6.jar",
        )
    }
}
