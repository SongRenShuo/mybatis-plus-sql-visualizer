package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File
import java.nio.file.Files

/**
 * **`previewHql` 轨（标准 `session.createQuery`）的两格收口**：—「源码子类 + jar 父类」与
 * 「源码实体 + jar `@Embedded` 值对象」。
 *
 * ## 为什么还要这一格
 *
 * 这两形态此前只有**两条链**的证据：
 *  - 解析级读数（[JpaInheritanceMatrixJarTest] E3 / [EmbeddedValueObjectInJarTest]）——证明
 *    `JpaEntityResolver().resolve()` 能沿链读到 jar 侧元数据；
 *  - 自定义 DAO 链（[JpaJarEmbeddedPreviewChainTest] 的 P1/P2）——证明 `previewCustomDaoHql`
 *    全链产物正确。
 *
 * 但用户点击的入口有两条：自定义 DAO 封装（`xxxCommonDao.findByQuery(hql, …)`）**与**标准 JPA
 * `EntityManager/Session.createQuery(hql)`（见 [cn.song.mybatisplus.visualizer.ui.gutter.HqlGutterLineMarkerProvider]）。
 * 后者走的是 [HqlQueryLocator] → `resolveHqlTable` → [cn.song.mybatisplus.visualizer.converter.jpa.HqlConverter]
 * 这条**独立的**定位/解析链（前者走 [CustomDaoHqlLocator]）。定位器不同、锚点语义不同
 * （`createQuery` 的字面量参数 vs DAO 方法的实参），所以「P1/P2 绿」并不能推出「`previewHql` 也绿」
 * ——本类把这两形态在 `previewHql` 轨上钉住，两轨证据才成对。
 *
 * ## 两格（夹具骨架与 P1/P2 同源）
 *
 * | 格 | 源码侧 | jar 侧 | 锚点 HQL |
 * |---|---|---|---|
 * | H1 | `SrcChild`（自带 `@Table("SRC_CHILD_T")`）/ `SrcChildShell`（只有 `@Entity` 的空壳） | `WmsInventoryBaseEntity`（`@Table("WMS_INVENTORY")` + `@Id id` + `@Column box_no` + `@Embedded qty`） | `from SrcChild c where c.boxNo = :boxNo and c.qty.baseQty > 0` 等 |
 * | H2 | `SrcVoEntity`（`@Table("SRC_VO_T")`，`@Embedded` 类型指 jar 内 `@Embeddable`） | `WmsInventoryQty`（`@Embeddable`，字段 `baseQty`） | `from SrcVoEntity e where e.qty.baseQty > 0` |
 *
 * 断言口径（与 P1/P2 一致，两轨可对账）：
 *  - H1-①`SrcChild`：`tableName == "SRC_CHILD_T"`（nearest-wins 子类胜）+ SQL 同现
 *    `own_col`（子类自有列）/ `box_no`（jar 父类 `@Column`）/ `base_qty`（jar 父类 `@Embedded` 展平）；
 *  - H1-②`SrcChildShell`：`tableName == "WMS_INVENTORY"`（空壳无 `@Table`，表名只能沿链从 jar 父类读）
 *    ——这是 [EntityClassMetaChain] 类级注解链读的**判别性读数**；
 *  - H2：`tableName == "SRC_VO_T"` + SQL 含 `qty_base_qty`（jar 内 `@Embeddable` 展平 + 宿主
 *    `component-path` 段前缀）。
 *
 * H1 的命名档固定 NONE（模块只有普通 `resources`、无命名配置）⇒ 嵌入列是 `base_qty` 而**不是**
 * `qty_base_qty`；H2 反之——两格互为对照，判「前缀有没有丢/多给」不会自洽地一起错。
 *
 * ## 反向验证（读数在册，见任务回执）
 *
 * ① 把 [EntityClassMetaChain] 临时改回「只读本类」→ 仅
 *    [testH1空壳子类_表名只能沿链读jar父类] 红（表名退化成按子类名推断）；
 * ② 删掉宿主 `application.yml` 的 `implicit_naming_strategy: component-path` 那行 → 仅
 *    [testH2源码实体_jar内嵌入值对象] 红（`qty_base_qty` 退化成 `base_qty`）。
 *
 * ## `previewHql` 链的已知边界（实测口径，登记用，不硬造用例）
 *
 * 顺带把 [HqlQueryLocator] 的**承载形态**实测了一遍（临时探针跑完即删，读数写在这里）——
 * 它认这些形态（**不是只认字面量**）：
 *  - 字面量 `createQuery("…")`、`+` 拼接（含多目链）；
 *  - `String hql = …` 变量承载（initializer 是字面量 / `+` 拼接 / **源码可见方法调用**）、
 *    `private static final String HQL = …` 字段常量（字面量 / `+` 拼接）；
 *  - `createQuery(buildHql())`——首参是**源码可见且返回 String** 的方法调用（含带参 helper：
 *    静态不可求值的片段以 `/* 运行时值: x → rtn */` 占位注释落地，`isLiteralHql=false`）；
 *  - `createQuery(sb.toString())` / `createQuery(sb.append(x).toString())` / `createQuery(str.toString())`；
 *  - `createQuery(hql, Xxx.class)` 第二参为结果类型（F4 口径：非实体时回落语句头实体名）。
 *
 * 它**不认**的形态（静态不可知，按「宁缺不错」降级——不崩、不编造，但也不给表映射）：
 *  - 首参是 `String.format(...)` / `MessageFormat` 等**非源码可见**的字符串生产方法：
 *    `locate()` 直接返回 null（实测 `locate=false`）⇒ `previewHql` 返回 null（gutter 无预览）；
 *  - 首参是**方法形参**（`void q(EntityManager em, String hql)` → `em.createQuery(hql)`）：
 *    仅因类型是 String 被放行，`extractHqlString` 无 initializer 可读 ⇒ HQL 退化成**变量名**
 *    `hql`，实体名提取不到 ⇒ `tableName` 为空、SQL 是原样的 `hql`（实测读数，**最易误解的一条**）；
 *  - `StringBuilder`/`StringBuffer` 变量**直接**当首参（`em.createQuery(sb)`）：类型不是 String ⇒
 *    不识别（真实 Java 也编译不过，仅作边界记录）。
 */
class JpaJarInheritancePreviewHqlTest : HeavyPlatformTestCase() {

    private var fixtureJar: File? = null

    override fun setUp() {
        super.setUp()
        fixtureJar = JpaJarFixture.locate()
        fixtureJar?.let { attachFixtureJar(it) }
    }

    override fun tearDown() {
        try {
            resetNamingStateForCell()
        } finally {
            super.tearDown()
        }
    }

    private fun fixtureReady(): Boolean = fixtureJar != null

    /** 夹具 jar 挂成库根：先拷到临时目录（`VfsRootAccess` 只放行临时目录，同 P1/P2 口径）。 */
    private fun attachFixtureJar(jar: File) {
        val staged = File(File(System.getProperty("java.io.tmpdir")), "tmp-hql-inherit-${jar.length()}.jar")
        jar.copyTo(staged, overwrite = true)
        val jarVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged)
        assertNotNull("夹具 jar 应可刷新：${staged.absolutePath}", jarVf)
        val jarRootUrl = "jar://" + staged.absolutePath.replace('\\', '/') + "!/"
        ModuleRootModificationUtil.addModuleLibrary(myModule, jarRootUrl)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    // ==================================================================
    // H1：源码子类 + jar 父类
    // ==================================================================

    /**
     * H1-①：源码子类**自带** `@Table("SRC_CHILD_T")`（nearest-wins），父类在 jar。
     *
     * 三个列名同现才是判别性读数：`own_col` 证子类自有字段进列、`box_no` 证 jar 父类 `@Column`
     * 沿链读到、`base_qty` 证 jar 父类 `@Embedded` 被展平。三者任一缺失都会让用户看到「父类字段丢了」。
     */
    fun testH1源码子类_自带Table_父类字段与嵌入列沿链读() {
        if (!fixtureReady()) {
            println("[HqlInheritChain][H1-own] SKIP 未找到夹具 jar")
            return
        }
        resetNamingStateForCell()
        val moduleRootVf = stageModule(
            resourcesYml = NONE_NAMING_YML,
            javaFiles = mapOf(
                "src/main/java/cn/song/srcentity/SrcChild.java" to Fixtures.SRC_CHILD_OWN_TABLE,
                "src/main/java/cn/song/srcentity/SrcChildShell.java" to Fixtures.SRC_CHILD_SHELL,
            ),
        )
        val callFile = writeCallSite(moduleRootVf, "SrcChildHqlQueryService.java", Fixtures.H1_CALL_SITE)
        // 形态取证：父类必须解析成**二进制 PSI**（在 jar 里），否则本格退化成「父子同在源码」
        val child = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.srcentity.SrcChild", GlobalSearchScope.allScope(project))
        assertNotNull("源码侧子类应可解析", child)
        val superPath = child!!.superClass?.containingFile?.virtualFile?.path
        println("[HqlInheritChain][H1-own] child=${child.qualifiedName} superClass=${child.superClass?.qualifiedName} path=$superPath")
        assertTrue("父类应来自 jar（实际：$superPath）", superPath?.contains(".jar") == true)

        val result = previewHqlOfCall(callFile, "findByOwnTable")
        println("[HqlInheritChain][H1-own] tableName=${result.tableName}")
        println("[HqlInheritChain][H1-own] sql=${result.sql}")
        assertEquals("预览表名应取子类自身 @Table", "SRC_CHILD_T", result.tableName)
        assertTrue("表名应进 SQL（SQL: ${result.sql}）", result.sql.uppercase().contains("FROM SRC_CHILD_T"))
        assertTrue("子类自有列应出现（SQL: ${result.sql}）", result.sql.contains("own_col"))
        assertTrue("jar 父类 @Column 列应沿链出现（SQL: ${result.sql}）", result.sql.contains("box_no"))
        assertTrue(
            "jar 父类 @Embedded 应展平为 base_qty（SQL: ${result.sql}）",
            result.sql.contains("base_qty"),
        )
        assertFalse(
            "命名档为 NONE，不应出现 component-path 前缀列（SQL: ${result.sql}）",
            result.sql.contains("qty_base_qty"),
        )
    }

    /**
     * H1-②：**空壳子类**（只有 `@Entity`，无 `@Table`、无字段）——表名只能沿继承链从 **jar 父类**的
     * `@Table(name="WMS_INVENTORY")` 读。
     *
     * 判别性读数：把 [EntityClassMetaChain] 改回「只读本类」，本格会退化成按子类名推断
     * （`src_child_shell`）而红——这是「类级注解沿链读」在**预览面板产物**上的唯一直接证据。
     */
    fun testH1空壳子类_表名只能沿链读jar父类() {
        if (!fixtureReady()) {
            println("[HqlInheritChain][H1-shell] SKIP 未找到夹具 jar")
            return
        }
        resetNamingStateForCell()
        val moduleRootVf = stageModule(
            resourcesYml = NONE_NAMING_YML,
            javaFiles = mapOf(
                "src/main/java/cn/song/srcentity/SrcChild.java" to Fixtures.SRC_CHILD_OWN_TABLE,
                "src/main/java/cn/song/srcentity/SrcChildShell.java" to Fixtures.SRC_CHILD_SHELL,
            ),
        )
        val callFile = writeCallSite(moduleRootVf, "SrcChildHqlQueryService.java", Fixtures.H1_CALL_SITE)
        val shell = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.srcentity.SrcChildShell", GlobalSearchScope.allScope(project))
        assertNotNull("源码侧空壳子类应可解析", shell)
        assertEquals("空壳子类自己不应有字段", 0, shell!!.fields.size)

        val result = previewHqlOfCall(callFile, "findByShell")
        println("[HqlInheritChain][H1-shell] tableName=${result.tableName}")
        println("[HqlInheritChain][H1-shell] sql=${result.sql}")
        assertEquals(
            "空壳子类的表名应沿链取到 jar 父类的 @Table(name=WMS_INVENTORY)",
            "WMS_INVENTORY",
            result.tableName,
        )
        assertTrue(
            "表名应进 SQL（SQL: ${result.sql}）",
            result.sql.uppercase().contains("FROM WMS_INVENTORY"),
        )
        assertTrue(
            "jar 父类字段与嵌入展平应同在（SQL: ${result.sql}）",
            result.sql.contains("box_no") && result.sql.contains("base_qty"),
        )
    }

    // ==================================================================
    // H2：源码实体 + jar @Embedded 值对象
    // ==================================================================

    /**
     * H2：实体在 lib 模块（自带普通 `resources`、无命名配置），`@Embedded` 值对象
     * `cn.song.jarlib.entity.WmsInventoryQty` 只在依赖 jar 里；命名策略 `component-path` 配在宿主模块
     * （`createQuery` 调用点所在模块）⇒ 走「实体模块 miss → 宿主模块」级联。
     *
     * 断言 `qty_base_qty`：jar 内 `@Embeddable` 展平**且**段前缀在。这是用户报障「JAR 里的 @Embedded
     * 不识别」的直接对照形态（掉档时这里会出 `base_qty`，反向验证 ② 的靶子）。
     */
    fun testH2源码实体_jar内嵌入值对象() {
        if (!fixtureReady()) {
            println("[HqlInheritChain][H2] SKIP 未找到夹具 jar")
            return
        }
        resetNamingStateForCell()
        val base = Files.createTempDirectory("hql-inherit-h2-").toFile()
        stageModule(
            root = File(base, "lib-module"),
            resourcesYml = NONE_NAMING_YML,
            javaFiles = mapOf("src/main/java/cn/song/srcvo/SrcVoEntity.java" to Fixtures.SRC_VO_ENTITY),
        )
        val hostRootVf = stageModule(
            root = File(base, "host-module"),
            resourcesYml = COMPONENT_PATH_YML,
            javaFiles = emptyMap(),
        )
        val callFile = writeCallSite(hostRootVf, "SrcVoHqlQueryService.java", Fixtures.H2_CALL_SITE)
        // 形态取证：@Embedded 类型必须落在 jar 内（工程里没有它的源码）
        val entity = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.srcvo.SrcVoEntity", GlobalSearchScope.allScope(project))
        assertNotNull("lib 模块源码实体应可解析", entity)
        val qtyField = entity!!.fields.firstOrNull { it.name == "qty" }
        assertNotNull("源码实体应有 @Embedded qty 字段", qtyField)
        val qtyType = qtyField!!.type.canonicalText
        val qtyPath = (qtyField.type as? com.intellij.psi.PsiClassType)
            ?.resolve()?.containingFile?.virtualFile?.path
        println("[HqlInheritChain][H2] entity=${entity.qualifiedName} qtyType=$qtyType path=$qtyPath")
        assertEquals("值对象类型应指向 jar 里的 @Embeddable", "cn.song.jarlib.entity.WmsInventoryQty", qtyType)
        assertTrue("值对象的类文件应来自 jar（实际：$qtyPath）", qtyPath?.contains(".jar") == true)

        val result = previewHqlOfCall(callFile, "findPositiveQty")
        println("[HqlInheritChain][H2] tableName=${result.tableName}")
        println("[HqlInheritChain][H2] sql=${result.sql}")
        assertEquals("预览表名应取实体自身 @Table", "SRC_VO_T", result.tableName)
        assertTrue(
            "表名应进 SQL（SQL: ${result.sql}）",
            result.sql.uppercase().contains("FROM SRC_VO_T"),
        )
        assertTrue(
            "jar 内 @Embeddable 应展平并带 component-path 段前缀 qty_base_qty（SQL: ${result.sql}）",
            result.sql.contains("qty_base_qty"),
        )
        assertFalse(
            "不应退化成丢前缀的 base_qty（SQL: ${result.sql}）",
            Regex("(?<!qty_)base_qty").containsMatchIn(result.sql),
        )
    }

    // ------------------------------------------------------------------
    // 装置（与 JpaJarEmbeddedPreviewChainTest 的 P1/P2 同源骨架）
    // ------------------------------------------------------------------

    /**
     * 每格开跑前把三处全局态清干净：设置项（application 级单例）、命名探测缓存（键含项目基路径 +
     * 模块资源目录）、实体解析缓存（同一 module 上多加/改源根后必须失效）。
     */
    private fun resetNamingStateForCell() {
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        HibernateNamingConfigProbe.clearCacheForTest()
        JpaEntityResolver.clearCache()
    }

    /**
     * 建一个**临时模块源根**（`pom.xml` 模块标记 + 可选 `src/main/resources/application.yml` +
     * 若干 `src/main/java` 源码），注册成模块源根并等索引就绪，返回源根。
     *
     * 源码在注册**之前**用普通文件写落；只有需要**事后**落盘的 `createQuery` 调用点才走
     * [writeCallSite] 的 `WriteCommandAction`（与 P1/P2 同一口径）。
     */
    private fun stageModule(
        root: File = Files.createTempDirectory("hql-inherit-module-").toFile(),
        resourcesYml: String?,
        javaFiles: Map<String, String>,
    ): VirtualFile {
        File(root, "pom.xml").apply { parentFile.mkdirs(); writeText("<project/>") }
        if (resourcesYml != null) {
            File(root, "src/main/resources/application.yml").apply {
                parentFile.mkdirs()
                writeText(resourcesYml)
            }
        }
        javaFiles.forEach { (relPath, text) ->
            File(root, relPath).apply { parentFile.mkdirs(); writeText(text) }
        }
        File(root, "src/main/java").mkdirs()
        val rootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)
            ?: error("临时源根应可刷新：${root.absolutePath}")
        PsiTestUtil.addSourceRoot(myModule, rootVf)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return rootVf
    }

    /** 在已注册的源根下用 `WriteCommandAction` 落调用点文件，返回其 PSI（Java 文件）。 */
    private fun writeCallSite(rootVf: VirtualFile, fileName: String, source: String): PsiJavaFile {
        var callFileVf: VirtualFile? = null
        WriteCommandAction.runWriteCommandAction(project) {
            val dir = VfsUtil.createDirectoryIfMissing(rootVf, "src/main/java")!!
            val created = dir.createChildData(this, fileName)
            callFileVf = created
            VfsUtil.saveText(created, source)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return PsiManager.getInstance(project).findFile(callFileVf!!) as? PsiJavaFile
            ?: error("调用点文件应可取 PSI：$fileName")
    }

    /**
     * 取调用点文件里**指定宿主方法内**的 `createQuery(...)` 调用并走 `previewHql` 全链
     * （与 gutter 点击 `HqlGutterLineMarkerProvider` 同一入口、同一锚点语义：锚点就是
     * `em.createQuery("…")` 这个方法调用表达式本身）。
     */
    private fun previewHqlOfCall(callFile: PsiJavaFile, hostMethodName: String): PreviewResult {
        val psiCall = PsiTreeUtil.collectElementsOfType(
            callFile,
            PsiMethodCallExpression::class.java,
        ).firstOrNull {
            it.methodExpression.referenceName == "createQuery" &&
                PsiTreeUtil.getParentOfType(it, PsiMethod::class.java)?.name == hostMethodName
        }
        assertNotNull("夹具方法 $hostMethodName 内应有 createQuery 调用", psiCall)
        val service = project.getService(SqlPreviewService::class.java)
        val locateInfo = HqlQueryLocator.locate(psiCall!!)
        println(
            "[HqlInheritChain][$hostMethodName] locate=${locateInfo != null} " +
                "kind=${locateInfo?.createQueryMethodName} hql=${locateInfo?.hql}",
        )
        val result = ReadAction.compute<PreviewResult?, RuntimeException> {
            service.previewHql(psiCall)
        }
        return result ?: error("previewHql 应产出预览结果：$hostMethodName")
    }

    /**
     * 夹具语料。
     *
     * 只挂仓内夹具 jar（`src/test/resources/fixtures/jpa-jar-model-lib-1.0.0.jar`，由 [setUp] 挂成库根），
     * 源码侧只用临时源根里的内联 `.java`：
     *  - H1 父类侧：`cn.song.jarlib.entity.WmsInventoryBaseEntity`（`@Entity` +
     *    `@Table(name="WMS_INVENTORY")` + `@Id id` + `@Column(name="box_no")` + `@Embedded qty`）；
     *  - H2 值对象侧：`cn.song.jarlib.entity.WmsInventoryQty`（`@Embeddable`，字段 `baseQty`）。
     *
     * 调用点写成**标准 `EntityManager.createQuery` 链**（`em.createQuery(hql).setParameter(...)`），
     * 与用户真实写法同形——这正是 H1/H2 的判别面：`previewHql` 的锚点是 `createQuery` 调用本身。
     */
    private object Fixtures {
        /** H1-①：源码子类**自带** `@Table`，父类在 jar（nearest-wins 子类胜）。 */
        val SRC_CHILD_OWN_TABLE = """
            package cn.song.srcentity;

            import javax.persistence.Column;
            import javax.persistence.Entity;
            import javax.persistence.Table;

            /** H1 夹具①：子类自带类级注解，父类（jar 内）的 @Table 被 nearest-wins 覆盖。 */
            @Entity
            @Table(name = "SRC_CHILD_T")
            public class SrcChild extends cn.song.jarlib.entity.WmsInventoryBaseEntity {

                @Column(name = "own_col", length = 32)
                private String ownCol;
            }
        """.trimIndent()

        /** H1-②：**空壳**子类——只有 `@Entity`，无 `@Table`、无字段；表名与字段全在 jar 父类。 */
        val SRC_CHILD_SHELL = """
            package cn.song.srcentity;

            import javax.persistence.Entity;

            /** H1 夹具②：空壳子类，类级注解与字段全在 jar 父类。 */
            @Entity
            public class SrcChildShell extends cn.song.jarlib.entity.WmsInventoryBaseEntity {
            }
        """.trimIndent()

        /**
         * H1 的调用点：两枚 `em.createQuery(hql)`，宿主方法带 `boxNo` 形参、链式 `setParameter`。
         * 内联 `EntityManager`/`Query` 接口声明与 Light 轨用例同形（classpath 无 JPA API）。
         */
        val H1_CALL_SITE = """
            import java.util.List;

            class SrcChildHqlQueryService {
                private EntityManager em;

                /** ① 子类自带 @Table，父类在 jar：字段链 + 嵌入展平必须跨到二进制 PSI。 */
                public List<?> findByOwnTable(String boxNo) {
                    return em.createQuery(
                            "from SrcChild c where c.boxNo = :boxNo and c.qty.baseQty > 0")
                        .setParameter("boxNo", boxNo)
                        .getResultList();
                }

                /** ② 空壳子类：表名与字段全在 jar 父类。 */
                public List<?> findByShell(String boxNo) {
                    return em.createQuery(
                            "from SrcChildShell c where c.boxNo = :boxNo")
                        .setParameter("boxNo", boxNo)
                        .getResultList();
                }

                interface EntityManager { Query createQuery(String ql); }

                interface Query {
                    Query setParameter(String name, Object value);
                    List getResultList();
                }
            }
        """.trimIndent()

        /** H2 的源码实体：`@Embedded` 类型整个落在依赖 jar 里（工程内无源码）。 */
        val SRC_VO_ENTITY = """
            package cn.song.srcvo;

            import javax.persistence.Embedded;
            import javax.persistence.Entity;
            import javax.persistence.Id;
            import javax.persistence.Table;

            /** H2 夹具：实体在源码，@Embedded 值对象 WmsInventoryQty 只在 jar 里。 */
            @Entity
            @Table(name = "SRC_VO_T")
            public class SrcVoEntity {

                @Id
                private Long id;

                @Embedded
                private cn.song.jarlib.entity.WmsInventoryQty qty;
            }
        """.trimIndent()

        /** H2 的调用点（宿主模块）：标准 `createQuery` 单参数形态。 */
        val H2_CALL_SITE = """
            import java.util.List;

            class SrcVoHqlQueryService {
                private EntityManager em;

                public List<?> findPositiveQty() {
                    return em.createQuery("from SrcVoEntity e where e.qty.baseQty > 0").getResultList();
                }

                interface EntityManager { Query createQuery(String ql); }

                interface Query { List getResultList(); }
            }
        """.trimIndent()
    }

    private companion object {
        /** H1 的命名档：模块只有普通 resources、无命名配置 ⇒ 判定档锁定 NONE（嵌入列不带段前缀）。 */
        const val NONE_NAMING_YML = "server:\n  port: 0\n"

        /** H2 宿主模块的命名配置（component-path；与 P2 / 既有语料同一份字符串形态）。 */
        const val COMPONENT_PATH_YML =
            "spring:\n  jpa:\n    hibernate:\n      naming:\n        implicit_naming_strategy: component-path\n"
    }
}
