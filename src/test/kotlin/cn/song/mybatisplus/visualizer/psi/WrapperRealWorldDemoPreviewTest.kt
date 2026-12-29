package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.fixture.DemoLayout
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.psi.jpa.allowSandboxPluginRoot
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
 * D264 第二组语料的**端到端**非 GUI 验证，两个靶子：
 *  - `WrapperRealWorldQueryService` → RQ1–RQ11（实例工具类 / 自查询 / 返回重赋值 / 内联实参 /
 *    工厂内联 / 泛型形参 / 同名重载 / 变长参数 / 嵌套分组 / 调用点 lambda）；
 *  - `WrapperToolClassQueryService` → RQ12–RQ14（工具类七形态里的 d / e / g：工厂返回 wrapper、
 *    局部别名接形参、静态导入裸调）。
 *
 * <p>链路：demo 仓**真实源码树** → 真实 Java PSI（挂真实 JDK + demo pom 声明的依赖 jar）
 * → `WrapperLocator` 定位 → `SqlPreviewService.preview` → 断言 SQL 的 WHERE 子句与参数。</p>
 *
 * <p>为何 d / e / g 要单独补护栏：`20261207-0130-…-无人值守作业规格.md` §5.2.0 记的覆盖缺口——
 * 真机 7/7 绿说明行为是对的，缺的只是这三形态 × demo 真实栈（四层自研 `CustomJoinWrapper` +
 * `selectJoinList` MPJ join 消费）的自动化护栏；`WrapperToolClassReproTest` 覆盖形态但夹具是
 * `LambdaQueryWrapper` + `selectList`，不是这条栈。</p>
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

    /**
     * **构造函数期就放行沙箱根**，这是本格能否跑起来的关键。
     *
     * 时序实测（2026-12-07 冷沙箱首跑）：`HeavyPlatformTestCase.setUp()` 内的 `super.setUp()`
     * 就把工程打开，平台的初始扫描 **`On project open`** 在 `setUp()` 返回**之前**已经起跑
     * （日志：`Started scanning for indexing of testRQ5_… Reason: On project open`，
     * 0.4 秒后 `Failed to execute task` + `VfsRootAccessNotAllowedError` 指向沙箱
     * `plugins-test/…/mybatis-plus-sql-visualizer-…jar`，`Allowed roots:` 里没有沙箱）。
     * 放行写在 `setUp()` 的 `super.setUp()` **之后**就晚了——扫描任务已判失败，索引永不 ready。
     *
     * 构造期（JUnit 实例化测试类）早于 `setUp()`，也早于工程创建，放行在这里才赶得上初始扫描。
     * [allowSandboxPluginRoot] 幂等，`setUp()` 里再调一次只做兜底（平台未就绪时首次调用会被
     * `runCatching` 吞掉且不置位）。
     */
    init {
        allowSandboxPluginRoot()
    }

    /**
     * demo 仓根。候选按顺序取第一个存在的：
     *  1. 系统属性 `mpDemoProjectDir`（显式指定）
     *  2. `../mybatis-plus-sql-visualizer-demo`（主仓工作区）
     *  3. `../../../mybatis-plus-sql-visualizer-demo`（**工作树**：仓库根在 `.worktrees/<名>/` 下，
     *     比主仓深两层，剥掉 `.worktrees/<名>` 才能回到兄弟目录）
     *
     * 第 3 条是 2026-12-01 实测补的：少了它，工作树里跑这套用例会**全部 SKIP 却报绿**——
     * 「空绿」比红更危险，正是本仓「跳过＝把没验伪装成验过」要防的形态。
     */
    private val demoProjectRoot: File
        get() = demoRootCandidates().firstOrNull { it.isDirectory } ?: demoRootCandidates().first()

    private fun demoRootCandidates(): List<File> = listOfNotNull(
        System.getProperty("mpDemoProjectDir")?.let(::File),
        File("../mybatis-plus-sql-visualizer-demo"),
        File("../../mybatis-plus-sql-visualizer-demo"),
        File("../../../mybatis-plus-sql-visualizer-demo"),
    )

    private val demoModule: File
        get() = DemoLayout.resolveIn(demoProjectRoot, "custom-wrapper-demo")

    override fun setUp() {
        super.setUp()
        // 必须**早于任何索引等待**（本格 `prepareFixture()` 里也有一次等待）：放行晚于初始扫描，
        // 扫描任务早已判失败，之后每次 `waitUntilIndexesAreReady` 都只能等到 `Indexing timeout`。
        allowSandboxPluginRoot()
        PluginSettingsTestSupport.resetToFactoryDefaults()
        stagedRoot = Files.createTempDirectory("mpv-realworld-demo-").toFile()
        allowSandboxRootAccess()
        skipReason = prepareFixture()
        if (skipReason == null) IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /**
     * 放行沙箱根（`VfsRootAccess` 白名单）——本格自己的**补充**口径。
     *
     * 主仓里 `plugins-test` 恰好落在 VfsRootAccess 的默认放行面内，所以主仓跑得好好的；
     * **工作树**下平台扫描会抛 `VfsRootAccessNotAllowedError`（外部资源根指向
     * `…/.worktrees/<名>/.intellijPlatform/sandbox/…/plugins-test/…jar`），扫描任务被记为失败，
     * 索引永远不 ready —— 症状是 `waitUntilIndexesAreReady` **永久空转**（不是失败，是卡死）。
     * 2026-12-01 在工作树实测踩到，显式登记后不再依赖默认条目。
     *
     * 主放行由 [allowSandboxPluginRoot]（`psi/jpa/EmbeddedShellParentTest.kt` 同款实现）承担，
     * 它按 `PathManager.getPluginsPath()` + `user.dir` 上溯两路取根；这里再按 `idea.config.path`
     * 的父目录（= 沙箱 version 目录）补一条，覆盖 `user.dir` 口径漂移的情况。
     */
    private fun allowSandboxRootAccess() {
        val configPath = System.getProperty("idea.config.path") ?: return
        val sandboxVersionDir = File(configPath).parentFile ?: return
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(
            testRootDisposable,
            sandboxVersionDir.absolutePath,
        )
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
    // RQ9：变长参数 + 列对象当参数传（D315 修复后达成 expect）
    // ------------------------------------------------------------------

    /**
     * demo expect：`WHERE share_scheme_id = ? AND station_id NOT IN (?, ?)`。
     *
     * D315 修复前的现状（2026-12-01 实测）：`notIn` 已进链，但列是 `PsiParameter` 求不出列，
     * 条件整条消失、只在 `warning` 里留痕。根因：展开只搬「对形参的调用」，不带「实参 → 形参」替换表。
     *
     * 修复后判据（语义等价口径，见计划册 §一验收判据）：
     *  - 条件**出现**且列名正确（`t.station_id NOT IN (…)`）——这是本用例的核心；
     *  - 括号保留（`NOT IN (…)` 而不是把集合摊平成多个 OR）；
     *  - 占位符**个数**按静态可求值程度落下：demo 的 `excluded` 是 `Arrays.asList(0, -1)` 支撑的
     *    局部变量，`excluded.toArray()` 的元素个数静态不可知，故渲染成**一个** `?`（运行期是 2 个）。
     *    这里不对齐 `(?, ?)` 的个数——那是运行期事实，静态预览不谎报元素数；
     *    值位占位符的来源名必须指向调用点的 `excluded`（而不是 helper 的形参名 `values`）。
     */
    fun testRQ9_varargsColumnParameter() {
        if (!fixtureReady()) return
        val result = preview("viaVarargsHelper")
        assertEquals("主表应解析", "car_device_info", result.tableName)
        assertEquals(
            "列形参应由调用点实参回填（NOT IN 条件必须出现）：\n${result.sql}",
            "WHERE t.share_scheme_id = ? AND t.station_id NOT IN (?)",
            whereOf(result),
        )
        assertEquals(
            "值位占位符来源应是调用点的 excluded（不是 helper 形参名 values）：${result.unresolvedParams}",
            listOf("schemeId", "excluded.toArray()"),
            result.unresolvedParams,
        )
        assertTrue("预期条件齐全，不应有降级告警：${result.warning}", result.warning == null)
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
    // RQ11：调用点自己的 lambda 体内再调工具类（D316 修复后达成 expect）
    // ------------------------------------------------------------------

    /**
     * demo expect：`WHERE share_scheme_id = ? AND ( station_id = ? )`。
     *
     * D316 修复前的现状（2026-12-01 实测）：`and` 进链但分组**为空**，`applyStationOnBase` 被当成
     * 「未知链方法」挂在 warning 里。根因：`resolveNestedLambda` 的表达式体只 `collectCallChain`、
     * 块体只收「qualifier 落在 lambda 形参上」的调用，两条路都不经 `WrapperLocator` 的跨方法展开。
     *
     * 修复后判据（语义等价口径，见计划册 §二验收判据）：
     *  - 分组**非空**且组内条件正确（`(t.station_id = ?)`）；
     *  - **括号保留**（丢了括号 OR/AND 优先级就变，语义错）；
     *  - helper 调用本身不再是条件（不留在 warning 里，也不渲染成未知方法）。
     * demo 注释里的空格排版（`( station_id = ? )`）不是渲染契约，按渲染器的紧凑格式断言。
     */
    fun testRQ11_helperInsideCallSiteLambda() {
        if (!fixtureReady()) return
        val result = preview("viaHelperInsideCallSiteLambda")
        assertEquals("主表应解析", "car_device_info", result.tableName)
        assertEquals(
            "lambda 体内的 helper 应展开进分组（括号必须保留）：\n${result.sql}",
            "WHERE t.share_scheme_id = ? AND (t.station_id = ?)",
            whereOf(result),
        )
        assertEquals(
            "分组内参数来源应是调用点的 stationId：${result.unresolvedParams}",
            listOf("schemeId", "stationId"),
            result.unresolvedParams,
        )
        assertTrue("预期条件齐全，不应有降级告警：${result.warning}", result.warning == null)
    }

    // ------------------------------------------------------------------
    // RQ12 / RQ13 / RQ14：D264「工具类七形态」的 d / e / g，第二个服务类
    // ------------------------------------------------------------------

    /**
     * RQ12 = 形态 d `viaHelperBuildsWrapper`（demo `WrapperToolClassQueryService:70`）。
     *
     * 栈与 RQ1~RQ11 同：四层自研 `CustomJoinWrapper` → `selectJoinList` → MPJ join 消费，
     * 差别只在**构造来源**——wrapper 由工具类工厂 `WrapperFilters.buildQuery(schemeId)`
     * 造好返回，调用方只做 `CustomJoinWrapper<T> wrapper = <工厂调用>`，本地链上没有任何条件。
     *
     * demo 语义（`WrapperFilters.buildQuery` 逐行）：`q.eq(shareSchemeId, schemeId)` +
     * `q.isNotNull(deviceName)` → `WHERE t.share_scheme_id = ? AND t.device_name IS NOT NULL`。
     *
     * 负数护栏：`t.station_id` **本来就在 SELECT 列里**（demo 实体四个字段全展开），
     * 所以只能对 **WHERE 段**断言「不含 station_id」。扫整条 SQL 会让这格永远假绿。
     */
    fun testRQ12_helperBuildsWrapper() {
        if (!fixtureReady()) return
        val result = assertWhere(
            "viaHelperBuildsWrapper",
            "WHERE t.share_scheme_id = ? AND t.device_name IS NOT NULL",
            params = listOf("schemeId"),
            owner = toolClassService(),
        )
        assertWhereExcludes(
            result,
            "station_id",
            "形态 d 只该展开 buildQuery 的两条条件（eq + isNotNull(deviceName)）",
        )
    }

    /**
     * RQ13 = 形态 e `viaHelperLocalAlias`（demo `WrapperToolClassQueryService:81`）。
     *
     * 调用点自己 `eq(shareSchemeId)`，再把 wrapper 交给 `WrapperFilters.applyViaAlias`——
     * 工具类内部先 `CustomJoinWrapper<T> target = wrapper`（**局部别名接住形参**），
     * 再在别名 `target` 上 `ne(stationId, 0)`。即插件必须把「别名 resolve 回形参」这层看穿，
     * 否则别名上的 `ne` 整条丢失（demo 注释记的正是这个失败形态）。
     *
     * 期望：`WHERE t.share_scheme_id = ? AND t.station_id <> 0`。
     *
     * 负数护栏：WHERE 段不含 `device_name`（本形态不碰 deviceName；`t.device_name` 只在 SELECT 列里）。
     */
    fun testRQ13_helperLocalAlias() {
        if (!fixtureReady()) return
        val result = assertWhere(
            "viaHelperLocalAlias",
            "WHERE t.share_scheme_id = ? AND t.station_id <> 0",
            params = listOf("schemeId"),
            owner = toolClassService(),
        )
        assertWhereExcludes(
            result,
            "device_name",
            "形态 e 只该展开 applyViaAlias 的 ne(stationId, 0)（别名层不能多带条件）",
        )
    }

    /**
     * RQ14 = 形态 g `viaStaticImportHelper`（demo `WrapperToolClassQueryService:110`）。
     *
     * 与前两格的差别在**调用形态**：本类 `import static …WrapperFilters.applyActiveOnly;` 后
     * **裸调**（无 qualifier），即 `applyActiveOnly(wrapper);` —— 这是 `expandHelperCalls`
     * 依赖 `resolveMethod()` 的经典盲区（demo 注释：「静态导入形态待复核」）。
     *
     * 真实语义（demo `WrapperFilters.applyActiveOnly` 只有一行）：`wrapper.ne(stationId, 0)`，
     * 故期望与形态 a 同形：`WHERE t.share_scheme_id = ? AND t.station_id <> 0`——两者展开后是
     * 同一个 `ne(...)`，同形**符合预期**，不是「串读」。差别在护栏：本格确认裸调没有把
     * `applyActiveOnly` 之外的条件也带进来（WHERE 段不含 `device_name`）。
     */
    fun testRQ14_staticImportHelper() {
        if (!fixtureReady()) return
        val result = assertWhere(
            "viaStaticImportHelper",
            "WHERE t.share_scheme_id = ? AND t.station_id <> 0",
            params = listOf("schemeId"),
            owner = toolClassService(),
        )
        assertWhereExcludes(
            result,
            "device_name",
            "形态 g 只该展开 applyActiveOnly 的 ne(stationId, 0)（裸调不应带别的条件）",
        )
    }

    // ------------------------------------------------------------------
    // 断言工具
    // ------------------------------------------------------------------

    /**
     * 预览 + 断言「表名 + FROM + WHERE 子句 + 参数名」，失败信息带完整 SQL。
     *
     * @param owner 被测量的服务类，默认第一组语料的 `WrapperRealWorldQueryService`；
     *   RQ12~RQ14 传 [toolClassService]。
     * @return 预览结果（供调用点再做负数护栏，负断言一律只扫 WHERE 段）
     */
    private fun assertWhere(
        methodName: String,
        expectedWhere: String,
        params: List<String>,
        owner: PsiClass = serviceClass(),
    ): PreviewResult {
        val result = preview(methodName, owner)
        assertEquals("主表应解析：${result.sql}", "car_device_info", result.tableName)
        assertTrue("FROM 应指向 car_device_info：${result.sql}", result.sql.contains("FROM car_device_info t"))
        assertEquals("WHERE 子句不符：\n${result.sql}", expectedWhere, whereOf(result))
        assertEquals("参数名不符：\n${result.sql}", params, result.unresolvedParams)
        assertTrue("预期条件齐全，不应有降级告警：${result.warning}", result.warning == null)
        return result
    }

    /**
     * 负数护栏：**只扫 WHERE 段**。
     *
     * 不能扫整条 SQL —— 被选中的实体列全在 `SELECT` 列表里（`t.station_id` / `t.device_name`
     * 都是），扫整条的话「WHERE 里混进了不该有的列」这个失败形态永远报不出来，断言恒绿。
     */
    private fun assertWhereExcludes(result: PreviewResult, token: String, why: String) {
        val where = whereOf(result)
        assertTrue(
            "$why —— WHERE 段不应出现 `$token`：\n$where\n完整 SQL：\n${result.sql}",
            !where.contains(token),
        )
    }

    /** 取出 `WHERE …` 起的子句，空白归一（多行缩进不影响判定）。 */
    private fun whereOf(result: PreviewResult): String {
        val sql = result.sql
        val idx = sql.indexOf("WHERE")
        assertTrue("预览 SQL 里应有 WHERE：$sql", idx >= 0)
        return sql.substring(idx).replace(Regex("\\s+"), " ").trim()
    }

    private fun preview(methodName: String, owner: PsiClass = serviceClass()): PreviewResult {
        val call = consumerCall(methodName, owner)
        val result = SqlPreviewService(project).preview(call)
        assertNotNull("方法 $methodName 的消费调用应能预览出 SQL（返回 null = 定位失败）", result)
        readings += "${owner.name}.$methodName | sql=${result!!.sql.replace("\n", " ⏎ ")} | params=${result.unresolvedParams} | warning=${result.warning}"
        return result
    }

    // ------------------------------------------------------------------
    // 真实 demo 源码定位
    // ------------------------------------------------------------------

    private fun serviceClass(): PsiClass = psiClassOf(
        "src/cn/song/customwrapperdemo/service/WrapperRealWorldQueryService.java",
        "WrapperRealWorldQueryService",
    )

    /**
     * D264 第二个靶子：工具类七形态所在的 `WrapperToolClassQueryService`（RQ12~RQ14）。
     *
     * 目录口径同 [serviceClass]：`stagedRoot/src` 就是 demo 模块 `src/main/java` 的拷贝，
     * 故 demo 侧的 `src/main/java/cn/song/customwrapperdemo/service/…` 在这里是
     * `src/cn/song/customwrapperdemo/service/…`（已按实际包路径核对）。
     */
    private fun toolClassService(): PsiClass = psiClassOf(
        "src/cn/song/customwrapperdemo/service/WrapperToolClassQueryService.java",
        "WrapperToolClassQueryService",
    )

    /** 从 staging 目录的 java 文件取类 PSI（refresh 后再 find，避免复用旧 VFS 条目）。 */
    private fun psiClassOf(relPath: String, className: String): PsiClass {
        val file = File(stagedRoot, relPath)
        assertTrue("真实 demo 服务类应存在: $file", file.isFile)
        val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)!!
        val psiFile = PsiManager.getInstance(project).findFile(vf) as PsiJavaFile
        return psiFile.classes.single { it.name == className }
    }

    private fun method(name: String, owner: PsiClass = serviceClass()): PsiMethod {
        val hits = owner.findMethodsByName(name, false)
        assertEquals("方法应唯一: ${owner.name}.$name", 1, hits.size)
        return hits.single()
    }

    /** 方法体里真正的消费调用（`selectJoinList`），预览锚点就是它（PSI 定位，不写行号）。 */
    private fun consumerCall(methodName: String, owner: PsiClass = serviceClass()): PsiMethodCallExpression {
        val body = method(methodName, owner).body ?: error("方法无方法体: ${owner.name}.$methodName")
        val calls = PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression::class.java)
            .filter { it.methodExpression.referenceName == "selectJoinList" }
        assertEquals("方法体内应恰有 1 处 selectJoinList: ${owner.name}.$methodName", 1, calls.size)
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
