package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.EntityClassFinder
import cn.song.mybatisplus.visualizer.psi.TableNameAnnotations
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiShortNamesCache
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * **依赖 jar 附了 `-sources.jar` 之后，实体解析与注解读取不退化的取证 / 护栏**。
 *
 * ## 为什么需要这一格（用户确认「源码 jar 和 class jar 都能识别」时唯一没验的形态）
 *
 * 用户工程里实体在依赖 jar，而 IDE 里那个 jar **同时挂了 classes 与 sources 两个根**
 * （`File > Project Structure > Libraries` 里点「Download Sources / Add Sources」后的标准形态）。
 * 仓内既有 jar 轨用例（[JpaJarClassFileAnnotationTest] / [JpaJarInheritanceMatrixJarTest] /
 * [JpaJarEmbeddedPreviewChainTest] / [EmbeddedValueObjectInJarTest]）**全部只挂 `OrderRootType.CLASSES`**，
 * 一个 `OrderRootType.SOURCES` 都没有——而主仓 `src/main/kotlin` 里也**没有任何 SOURCES 相关逻辑**
 * （grep `OrderRootType.SOURCES` 零命中）。于是「附上源码根之后读数会不会变」此前既没有代码依据、
 * 也没有实测读数，纯属文字结论。本类把这一格钉成三格读数：
 *
 * | 格 | 形态 | 断言 |
 * |---|---|---|
 * | 基线 | 只挂 class jar | `WmsInventory` 可解析；表名 `WMS_INVENTORY`、主键 `id`、列 `id/box_no/pack_qty/base_qty`（`@Embedded` 经父类链展平） |
 * | 附源 | 同一库里再挂一个 **sources jar**，其中 `WmsInventory.java` 故意与二进制冲突（`@Table(name="SRC_ONLY_WRONG")`、`@Column(name="src_wrong_col")`） | 源码根确实挂上且可读（`.java` 可见、文本含 `SRC_ONLY_WRONG`）；**实体解析逐字段与基线一致**，表名不是 `SRC_ONLY_WRONG` |
 * | 退化面 | sources jar 里有**只有源码、没有对应二进制**的 `SourceOnlyGhost.java` | 该源码文件在场且可解析，但 `JavaPsiFacade.findClass` / `PsiShortNamesCache`（即 [EntityClassFinder] 的类索引入口）**查不到**该类 |
 *
 * ## 实测结论：**二进制优先，sources 只管导航**（本类真实执行读数）
 *
 * | 读数 | 基线（只挂 CLASSES 根） | 附 sources jar（SOURCES 根）之后 |
 * |---|---|---|
 * | `containingFile` | `…!/cn/song/jarlib/entity/WmsInventory.class` | **不变**（仍读 `.class` 字节） |
 * | `navigationElement` | 同上 `.class` | **改指** `…!/cn/song/jarlib/entity/WmsInventory.java` |
 * | 表名 / 主键 / 列 | `WMS_INVENTORY` / `[id]` / `[id, box_no, pack_qty, base_qty]` | **逐字段一致** |
 * | 短名缓存候选 | `cn.song.jarlib.entity.WmsInventory@WmsInventory.class` | **仍只有 class 那一条**（源码不新增候选） |
 *
 * 也就是说：`ClsClassImpl` 的注解读取走 class 文件字节，源码里的 `@Table(name = "SRC_ONLY_WRONG")`
 * 一个字都没进来；sources 根**唯一**的可观测效果是「跳转到源码」——第 2 格把这条也钉成断言
 * （`navigationElement` 必须以 `.java` 结尾），否则「不退化」可能只是因为源码根本没被平台认下。
 *
 * 第 3 格同口径：`SourceOnlyGhost.java` 在场且解析成 `PsiJavaFileImpl`（类名对得上），但
 * `JavaPsiFacade.findClass`（allScope / everythingScope）、`PsiShortNamesCache.getClassesByName`、
 * `EntityClassFinder.find("src_only_ghost")` **全部为空**——只有源码、没有二进制的 jar 在类索引里不是类。
 *
 * 反向验证（改坏→恰红 1 例→还原复绿）做在第 2 格的期望表名上：把期望值改成 `SRC_ONLY_WRONG`
 * 实测**恰好 1 例红**（`testSourcesJarAttached_解析不退化`，`expected:<SRC_ONLY_WRONG> but was:<WMS_INVENTORY>`），
 * 第 1、3 格保持绿；还原后全绿。
 *
 * ## 环境
 *
 * Heavy（挂库根）：`HeavyPlatformTestCase` 的 `VfsRootAccess` 只放行临时目录，故两件 jar 都先
 * `copyTo(java.io.tmpdir)` 再挂（见 [JpaJarFixture] 头注释）。夹具定位一律走 [JpaJarFixture.locate]，
 * **定位不到直接 fail**（本仓「显式绿跳」惯例不适用于本格：本格验的就是读数本身，跳了就等于没验）。
 */
class JpaJarWithSourcesAttachedTest : HeavyPlatformTestCase() {

    private val readings = mutableListOf<String>()

    /** 基线 class jar（setUp 定位并挂成库根）。 */
    private lateinit var classesJar: File

    /** 挂到库里的 classes 根 URL（诊断用）。 */
    private var classesRootUrl: String = ""

    override fun setUp() {
        super.setUp()
        // O-97 治理：应用级设置进态恢复出厂默认；解析缓存按用例清空
        PluginSettingsTestSupport.resetToFactoryDefaults()
        JpaEntityResolver.clearCache()
        readings.clear()
        readingsFile().delete()

        val located = JpaJarFixture.locate()
        assertNotNull(
            "夹具 jar 必须在场（${JpaJarFixture.FILE_NAME}，走 JpaJarFixture.locate 全顺位）——本格禁 SKIP",
            located,
        )
        classesJar = stage(located!!, "classes")
        classesRootUrl = jarRootUrl(classesJar)
        ModuleRootModificationUtil.addModuleLibrary(myModule, LIB_NAME, listOf(classesRootUrl), emptyList())
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        read("baseline.classesRoot", classesRootUrl)
    }

    override fun tearDown() {
        try {
            writeReadings()
            JpaEntityResolver.clearCache()
            PluginSettingsTestSupport.resetToFactoryDefaults()
        } finally {
            super.tearDown()
        }
    }

    // ==================================================================
    // 1. 基线：只挂 class jar
    // ==================================================================

    /**
     * 基线读数：**只挂 `OrderRootType.CLASSES`**（本类 setUp 的挂法，等于仓内四个 jar 轨用例的口径）。
     *
     * 实体选 `cn.song.jarlib.entity.WmsInventory`（用户原文形态的空壳子类）：类级注解与字段全在父类
     * `WmsInventoryBaseEntity` 上，父类带 `@Embedded WmsInventoryQty qty`——既验类级注解，也验嵌入展平，
     * 后两格再拿同一读数做逐字段对照。
     */
    fun testBaseline_只挂classJar() {
        val entity = entityClass()
        val baseline = readEntity("baseline")
        read("baseline.shortNameCandidates", shortNameCandidates())

        // 二进制 PSI 的身份证明：路径必须是 jar 里的 .class 条目
        assertEquals("基线解析到的必须是二进制 PSI（jar 内 .class）", "binary", baseline.psiKind)
        assertTrue("实体应来自 jar 条目：${baseline.filePath}", baseline.filePath?.contains(".jar!") == true)
        assertTrue("实体应来自 jar 条目：${baseline.filePath}", baseline.filePath?.endsWith(".class") == true)
        assertNotNull("实体类应可解析：$ENTITY_FQN", entity)

        // 表名 / 主键 / 列集合（读数以实际执行结果为准，此处钉住基线值）
        assertEquals("基线表名（父类 @Table）", "WMS_INVENTORY", baseline.tableName)
        assertEquals("基线主键列", listOf("id"), baseline.pkColumns)
        assertEquals(
            "基线列清单（id / box_no / @Embedded qty→pack_qty + base_qty，UI-1203-03 起空壳 qty 两列）",
            listOf("id", "box_no", "pack_qty", "base_qty"),
            baseline.columnNames,
        )
        assertTrue("基线不应有解析降级说明：${baseline.degradations}", baseline.degradations.isEmpty())

        // 空壳子类自身的类级注解读数为空——这正是解析器**必须沿继承链读**的实测依据（同一实体两条路各一读数）
        assertNull("空壳子类自己没有 @Table（实测），表名只能沿链读", baseline.ownTableAnnotation)
        assertNull("空壳子类自己没有 @Table(name=)", baseline.ownTableAnnotationName)
        assertNull("空壳子类自己也没有 @Entity(name=)", baseline.ownEntityName)
        assertNull(
            "TableNameAnnotations 只看本类注解，空壳子类上判不出表名（EntityClassFinder 侧的真实口径）",
            baseline.ownTableNameOfClass,
        )
        assertEquals("链上最近的 @Table 应来自父类", "javax.persistence.Table", baseline.chainTableAnnotation)
        assertEquals("链上 @Table(name)", "WMS_INVENTORY", baseline.chainTableAnnotationName)
        assertEquals(
            "链上 @Table 的声明类",
            "cn.song.jarlib.entity.WmsInventoryBaseEntity",
            baseline.chainDeclaringClass,
        )

        // @Embedded 展平确实走了父类链（这是「实体解析」不只类级注解的证据）
        val embeddedCol = baseline.columns.first { it.startsWith("baseQty:") }
        assertTrue("嵌入列应来自父类 @Embedded qty（实际：$embeddedCol）", embeddedCol.contains("parent=qty"))
        assertTrue("嵌入列应标记 embedded（实际：$embeddedCol）", embeddedCol.contains("embedded=true"))

        // MP 侧反查（EntityClassFinder，走类索引）读数——只落盘不硬断言（JPA @Table 不在其快路径取值域）
        read("baseline.EntityClassFinder.find(WMS_INVENTORY)", EntityClassFinder(project).find("WMS_INVENTORY").map { it.qualifiedName })
    }

    // ==================================================================
    // 2. 附源码 jar 之后不退化
    // ==================================================================

    /**
     * 同一库再挂 **sources jar**（`OrderRootType.SOURCES`）后重解析：读数必须与基线逐字段一致。
     *
     * sources jar 用 `java.util.zip` **现场造**（无需 javac，测试 JVM 里也没有 javac）：只有一个
     * `cn/song/jarlib/entity/WmsInventory.java`，内容**故意与二进制冲突**——`@Table(name = "SRC_ONLY_WRONG")`、
     * `@Column(name = "src_wrong_col")`、且不继承父类。若平台/JPA 链读的是源码 PSI，表名与列清单会立刻
     * 变成 `SRC_ONLY_WRONG` / `src_wrong_col`。
     */
    fun testSourcesJarAttached_解析不退化() {
        val baseline = readEntity("baseline")

        // 造 sources jar（真 `-sources.jar` 形态：只有 .java，一条 .class 都没有）
        val sourcesJar = buildSourcesJar(
            "conflict-sources.jar",
            mapOf(CONFLICT_SOURCE_ENTRY to conflictingWmsInventorySource()),
        )
        read("sourcesJar.path", sourcesJar.absolutePath)
        read("sourcesJar.entries", jarEntryNames(sourcesJar))

        attachSourcesRoot(sourcesJar)

        // ---- 先证「源码根真的挂上了」：否则「不退化」是空绿 ----
        val sourcesRootUrl = jarRootUrl(sourcesJar)
        val attachedSources = attachedSourceRoots()
        read("library.sourceRoots", attachedSources)
        assertTrue(
            "sources jar 应挂在同一库的 SOURCES 根上（实际：$attachedSources）",
            attachedSources.any { it.contains(sourcesJar.name) },
        )
        val sourceVf = sourceFileVf(sourcesRootUrl, CONFLICT_SOURCE_ENTRY)
        assertNotNull("sources jar 里的 ${CONFLICT_SOURCE_ENTRY} 应能在 VFS 里读到", sourceVf)
        val sourceText = VfsUtilCore.loadText(sourceVf!!)
        read("sourceVf.path", sourceVf.path)
        read("sourceVf.containsSrcOnlyWrong", sourceText.contains("SRC_ONLY_WRONG"))
        assertTrue("源码文本应确实带着冲突表名（证明我们验的是这份源码）", sourceText.contains("SRC_ONLY_WRONG"))
        // 源码 PSI 也真的能解析（证明平台把这 .java 当 Java 源看，而不是当纯文本）
        val sourcePFile = PsiManager.getInstance(project).findFile(sourceVf)
        read("sourceVf.psiFile", sourcePFile?.javaClass?.name)
        read("sourceVf.psiClass.name", (sourcePFile as? PsiJavaFile)?.classes?.map { it.name })
        assertTrue(
            "sources jar 里的 .java 应被解析成 PsiJavaFile（实际：${sourcePFile?.javaClass?.name}）",
            sourcePFile is PsiJavaFile,
        )
        assertEquals(
            "源码 PSI 的类名应是 WmsInventory（与二进制同名同类）",
            listOf("WmsInventory"),
            (sourcePFile as PsiJavaFile).classes.map { it.name },
        )

        // ---- 再取附源后的读数，与基线逐字段对照 ----
        JpaEntityResolver.clearCache()
        val afterSources = readEntity("after-sources")
        read("after-sources.shortNameCandidates", shortNameCandidates())

        // 判别性断言：sources 不夺权（源码里的冲突值一个都不许冒出来）
        assertFalse(
            "附源后表名退化成了源码里的冲突值（实测：sources 覆盖二进制）——这是一个会影响用户的行为差异",
            afterSources.tableName == "SRC_ONLY_WRONG",
        )
        assertEquals("附源后表名应与基线一致", baseline.tableName, afterSources.tableName)
        assertEquals("附源后类自身 @Table 应与基线一致", baseline.ownTableAnnotation, afterSources.ownTableAnnotation)
        assertEquals("附源后类自身 @Table(name) 应与基线一致", baseline.ownTableAnnotationName, afterSources.ownTableAnnotationName)
        assertEquals("附源后 TableNameAnnotations 判定应与基线一致", baseline.ownTableNameOfClass, afterSources.ownTableNameOfClass)
        assertEquals("附源后链上 @Table 应与基线一致", baseline.chainTableAnnotation, afterSources.chainTableAnnotation)
        assertEquals("附源后链上 @Table(name) 应与基线一致", baseline.chainTableAnnotationName, afterSources.chainTableAnnotationName)
        assertEquals("附源后链上 @Table 声明类应与基线一致", baseline.chainDeclaringClass, afterSources.chainDeclaringClass)
        assertEquals("附源后类自身 @Entity(name) 应与基线一致", baseline.ownEntityName, afterSources.ownEntityName)
        assertEquals("附源后主键列应与基线一致", baseline.pkColumns, afterSources.pkColumns)
        assertEquals("附源后列名集合应与基线一致", baseline.columnNames, afterSources.columnNames)
        assertEquals("附源后逐列（字段名/列名/角色/嵌入段）应与基线一致", baseline.columns, afterSources.columns)
        assertEquals("附源后降级说明应与基线一致", baseline.degradations, afterSources.degradations)
        // 解析来源仍是 classes 根里的 class 文件（读数取自 class 字节，不是 .java）
        assertEquals("附源后仍应解析到二进制 PSI", "binary", afterSources.psiKind)
        assertEquals("实体来源文件应与基线一致（二进制优先）", baseline.filePath, afterSources.filePath)

        // 「同一库既挂 classes 又挂 sources」的**唯一可观测副作用**：导航元素从 .class 改指 .java。
        // 这条同时是「sources 确实被平台认了」的反向证据——它生效在导航层，不生效在注解读取层。
        read("baseline.navigationElement", baseline.navigationPath)
        read("after-sources.navigationElement", afterSources.navigationPath)
        assertTrue(
            "基线导航元素应指向 class 文件（无源码可跳）：${baseline.navigationPath}",
            baseline.navigationPath?.endsWith(".class") == true,
        )
        assertTrue(
            "附源后导航元素应改指源码（证明 sources 根被平台认下、且只影响导航）：${afterSources.navigationPath}",
            afterSources.navigationPath?.endsWith("WmsInventory.java") == true,
        )
    }

    // ==================================================================
    // 3. 退化面：只有源码、没有二进制的类，在类索引里查不到
    // ==================================================================

    /**
     * sources jar 里多一个 **只有 `.java`、jar 里没有任何对应 `.class`** 的 `SourceOnlyGhost`：
     * 断言它在场且可解析，但**类索引（`JavaPsiFacade.findClass` / `PsiShortNamesCache`——即
     * [EntityClassFinder] 第 313 行 `getClassesByName` 走的那条）查不到它**。
     *
     * 这条把「只有源码的 jar 不会被当成类」钉成读数：源码根只提供源码，不提供类。若哪天平台或我们
     * 自己改成把 sources 根也扫成类，这一格会红，而不是让「jar 里只有源码的实体被当实体」悄悄发生。
     */
    fun testSourcesOnlyJar_类索引里查不到() {
        val sourcesJar = buildSourcesJar(
            "ghost-sources.jar",
            mapOf(
                CONFLICT_SOURCE_ENTRY to conflictingWmsInventorySource(),
                GHOST_SOURCE_ENTRY to ghostSource(),
            ),
        )
        read("ghost.jar.entries", jarEntryNames(sourcesJar))
        assertTrue(
            "ghost jar 里不得有 .class 条目（本格要的就是「只有源码」形态）",
            jarEntryNames(sourcesJar).none { it.endsWith(".class") },
        )
        attachSourcesRoot(sourcesJar)

        // 前提 1：ghost 的源码文件真的在场且被当 Java 源解析（否则「查不到」是空绿）
        val sourceVf = sourceFileVf(jarRootUrl(sourcesJar), GHOST_SOURCE_ENTRY)
        assertNotNull("ghost 源码应能在 sources 根的 VFS 里读到：$GHOST_SOURCE_ENTRY", sourceVf)
        val ghostPFile = PsiManager.getInstance(project).findFile(sourceVf!!)
        read("ghost.psiFile", ghostPFile?.javaClass?.name)
        read("ghost.psiClass.name", (ghostPFile as? PsiJavaFile)?.classes?.map { it.name })
        assertTrue("ghost 源码应被解析成 PsiJavaFile（实际：${ghostPFile?.javaClass?.name}）", ghostPFile is PsiJavaFile)
        assertEquals(
            "ghost 源码 PSI 的类名应是 SourceOnlyGhost",
            listOf("SourceOnlyGhost"),
            (ghostPFile as PsiJavaFile).classes.map { it.name },
        )

        // 前提 2：同一库里的真二进制实体仍然照常解析（证明库根没被 sources 根搞坏）
        assertEquals("真正的二进制实体仍应解析到表 WMS_INVENTORY", "WMS_INVENTORY", readEntity("ghost-run").tableName)

        // 断言：类索引查不到 ghost
        val allScope = GlobalSearchScope.allScope(project)
        val foundByFacade = JavaPsiFacade.getInstance(project).findClass(GHOST_FQN, allScope)
        val foundByShortName = PsiShortNamesCache.getInstance(project).getClassesByName("SourceOnlyGhost", allScope)
        read("ghost.JavaPsiFacade.findClass(allScope)", foundByFacade?.qualifiedName)
        read("ghost.shortNameCache(allScope)", foundByShortName.map { it.qualifiedName })
        // everythingScope 一并读：源码根在不同 scope 下的可见性可能不同（读数，不判定）
        read(
            "ghost.JavaPsiFacade.findClass(everythingScope)",
            JavaPsiFacade.getInstance(project).findClass(GHOST_FQN, GlobalSearchScope.everythingScope(project))?.qualifiedName,
        )
        assertNull("只有源码的 ${GHOST_FQN} 不应出现在类索引（allScope）——源码根不是类根", foundByFacade)
        assertTrue(
            "只有源码的 ${GHOST_FQN} 不应出现在短名缓存（EntityClassFinder 的类索引入口）",
            foundByShortName.isEmpty(),
        )

        // MP/JPA 反查（EntityClassFinder）同样查不到
        val byTable = EntityClassFinder(project).find(GHOST_TABLE)
        read("ghost.EntityClassFinder.find($GHOST_TABLE)", byTable.map { it.qualifiedName })
        assertTrue(
            "EntityClassFinder 不应按表名 $GHOST_TABLE 反查到只有源码的类（实际：${byTable.map { it.qualifiedName }}）",
            byTable.isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 读数快照
    // ------------------------------------------------------------------

    /** 一次实体解析的完整读数（第 2 格逐字段对照的对象）。 */
    private data class Readout(
        /** `binary` / `source`——按 `containingFile` 的扩展名判定。 */
        val psiKind: String,
        val filePath: String?,
        val navigationPath: String?,
        /** 类**自身**的 `@Entity(name=)`（空壳子类恒 null——这正是必须沿链读的理由）。 */
        val ownEntityName: String?,
        /** 类**自身**的 `@Table` 全名 / name 值（空壳子类恒 null）。 */
        val ownTableAnnotation: String?,
        val ownTableAnnotationName: String?,
        /** [TableNameAnnotations.tableNameOfClass] 的判定（`EntityClassFinder` 判表名用的同一函数，只看本类）。 */
        val ownTableNameOfClass: String?,
        /** 沿继承链最近一处 `@Table`（`EntityClassMetaChain.nearest`，解析器读表名走的正是这条）。 */
        val chainTableAnnotation: String?,
        val chainTableAnnotationName: String?,
        val chainDeclaringClass: String?,
        val tableName: String,
        val pkColumns: List<String>,
        val columnNames: List<String>,
        val columns: List<String>,
        val degradations: List<String>,
    )

    /** 解析 [ENTITY_FQN] 并落全部读数（嵌入列命名档固定 NONE，两格同档才可对照）。 */
    private fun readEntity(tag: String): Readout {
        val clazz = entityClass()
        return withEmbeddedNaming(PluginSettings.EMBEDDED_NAMING_NONE) {
            JpaEntityResolver.clearCache()
            val table: TableInfo = JpaEntityResolver().resolve(clazz)
            val ownAnnotation = JpaMetadataReader.findFlex(clazz, JpaMetadataReader.FQN_TABLE)
            val chainDeclared = EntityClassMetaChain.nearest(clazz, JpaMetadataReader.FQN_TABLE)
            val filePath = clazz.containingFile?.virtualFile?.path
            val out = Readout(
                psiKind = if (filePath?.endsWith(".class") == true) "binary" else "source",
                filePath = filePath,
                navigationPath = runCatching { clazz.navigationElement?.containingFile?.virtualFile?.path }.getOrNull(),
                ownEntityName = JpaMetadataReader.entityNameOf(clazz),
                ownTableAnnotation = ownAnnotation?.qualifiedName,
                ownTableAnnotationName = ownAnnotation?.let { JpaMetadataReader.attrString(it, "name") },
                ownTableNameOfClass = TableNameAnnotations.tableNameOfClass(clazz),
                chainTableAnnotation = chainDeclared?.value?.qualifiedName,
                chainTableAnnotationName = chainDeclared?.value?.let { JpaMetadataReader.attrString(it, "name") },
                chainDeclaringClass = chainDeclared?.declaringClass?.qualifiedName,
                tableName = table.tableName,
                pkColumns = table.columns.filter { it.isId }.map { it.columnName },
                columnNames = table.allColumnNames,
                columns = table.columns.map {
                    "${it.fieldName}:${it.columnName}:role=${it.role}:id=${it.isId}:embedded=${it.isEmbedded}:parent=${it.isEmbeddedParent}"
                },
                degradations = table.degradations,
            )
            read("$tag.psiKind", out.psiKind)
            read("$tag.containingFile", out.filePath)
            read("$tag.navigationElement", out.navigationPath)
            read("$tag.own(@Entity name)", out.ownEntityName)
            read("$tag.own(@Table)", "${out.ownTableAnnotation} name=${out.ownTableAnnotationName}")
            read("$tag.own(TableNameAnnotations)", out.ownTableNameOfClass)
            read(
                "$tag.chain(@Table)",
                "${out.chainTableAnnotation} name=${out.chainTableAnnotationName} declaredIn=${out.chainDeclaringClass}",
            )
            read("$tag.resolver.tableName", out.tableName)
            read("$tag.resolver.pkColumns", out.pkColumns)
            read("$tag.resolver.columnNames", out.columnNames)
            read("$tag.resolver.columns", out.columns)
            read("$tag.resolver.degradations", out.degradations)
            out
        }
    }

    /** 短名缓存里 `WmsInventory` 的全部候选（含各自来源文件与读出的表名）——sources 是否夺权的直接读数。 */
    private fun shortNameCandidates(): List<String> =
        PsiShortNamesCache.getInstance(project)
            .getClassesByName("WmsInventory", GlobalSearchScope.allScope(project))
            .map { clazz ->
                val path = clazz.containingFile?.virtualFile?.path
                "${clazz.qualifiedName}@${path?.substringAfterLast('/')}(" +
                    "table=${runCatching { TableNameAnnotations.tableNameOfClass(clazz) }.getOrNull()})"
            }

    // ------------------------------------------------------------------
    // 夹具装配
    // ------------------------------------------------------------------

    /** 把 [source] 拷到 `java.io.tmpdir`（`VfsRootAccess` 白名单）并返回；文件名带用例名，避免跨用例串味。 */
    private fun stage(source: File, kind: String): File {
        val staged = File(
            File(System.getProperty("java.io.tmpdir")),
            "jpa-srcjar-${getName()}-$kind-${source.length()}.jar",
        )
        staged.delete()
        source.copyTo(staged, overwrite = true)
        assertNotNull(
            "暂存 jar 应能刷新成 VirtualFile：${staged.absolutePath}",
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged),
        )
        return staged
    }

    /** 库根 URL：必须是 **jar 协议根**（`jar://…!/`），本地文件 URL 不会被索引成类根。 */
    private fun jarRootUrl(jar: File): String = "jar://" + jar.absolutePath.replace('\\', '/') + "!/"

    /**
     * 把 sources jar 追加到**同一个库**的 `OrderRootType.SOURCES` 根（用户「Add Sources」的实际形态）。
     *
     * 走库的 `modifiableModel` + 写动作内 `commit()`，与平台
     * `ModuleRootModificationUtil.addModuleLibrary` 内部写法一致；挂完等索引就绪。
     */
    private fun attachSourcesRoot(sourcesJar: File) {
        val url = jarRootUrl(sourcesJar)
        ModuleRootModificationUtil.updateModel(myModule) { model ->
            val entry = model.orderEntries
                .filterIsInstance<LibraryOrderEntry>()
                .first { it.libraryName == LIB_NAME }
            val library = entry.library ?: error("库 $LIB_NAME 应仍挂在模块依赖上")
            val libraryModel = library.modifiableModel
            libraryModel.addRoot(url, OrderRootType.SOURCES)
            ApplicationManager.getApplication().runWriteAction { libraryModel.commit() }
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        read("attached.sourcesRoot", url)
    }

    /** 当前模块里该库实际挂着的 SOURCES 根（诊断 / 断言用）。 */
    private fun attachedSourceRoots(): List<String> =
        ModuleRootManager.getInstance(myModule).orderEntries
            .filterIsInstance<LibraryOrderEntry>()
            .filter { it.libraryName == LIB_NAME }
            .flatMap { entry -> entry.library?.getFiles(OrderRootType.SOURCES)?.map { it.url } ?: emptyList() }

    /** 在某个 sources 根的 jar VFS 里按相对路径取文件（证明源码文件真的在场）。 */
    private fun sourceFileVf(rootUrl: String, relativePath: String): VirtualFile? {
        val rootPath = rootUrl.removePrefix("jar://")
        val root = com.intellij.openapi.vfs.JarFileSystem.getInstance().findFileByPath(rootPath)
        return root?.findFileByRelativePath(relativePath)
    }

    /** 现场造一个 sources jar（只有 `.java` 文本条目，无 `.class`——真 `-sources.jar` 的形态）。 */
    private fun buildSourcesJar(fileName: String, entries: Map<String, String>): File {
        val out = File(File(System.getProperty("java.io.tmpdir")), "jpa-srcjar-${getName()}-$fileName")
        out.delete()
        ZipOutputStream(out.outputStream()).use { zip ->
            entries.forEach { (path, content) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out
    }

    /** jar 条目名（排序；诊断用）。 */
    private fun jarEntryNames(jar: File): List<String> = java.util.jar.JarFile(jar).use { jf ->
        jf.entries().asSequence().map { it.name }.sorted().toList()
    }

    /** 与 jar 里二进制**故意冲突**的源码（表名 / 列名 / 继承关系全不一样）。 */
    private fun conflictingWmsInventorySource(): String = """
        package cn.song.jarlib.entity;

        import javax.persistence.Column;
        import javax.persistence.Entity;
        import javax.persistence.Id;
        import javax.persistence.Table;

        // 夹具：与 jar 内二进制故意冲突——若 sources 夺权，读数会变成 SRC_ONLY_WRONG / src_wrong_col
        @Entity
        @Table(name = "SRC_ONLY_WRONG")
        public class WmsInventory {

            @Id
            private Long id;

            @Column(name = "src_wrong_col")
            private String boxNo;
        }
    """.trimIndent()

    /** 只有源码、jar 里**没有**对应 `.class` 的类（第 3 格的退化面）。 */
    private fun ghostSource(): String = """
        package cn.song.jarlib.entity;

        import javax.persistence.Entity;
        import javax.persistence.Id;
        import javax.persistence.Table;

        @Entity
        @Table(name = "$GHOST_TABLE")
        public class SourceOnlyGhost {

            @Id
            private Long id;
        }
    """.trimIndent()

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private fun entityClass(): PsiClass {
        val clazz = JavaPsiFacade.getInstance(project).findClass(ENTITY_FQN, GlobalSearchScope.allScope(project))
        assertNotNull("JAR 里的实体类应可解析：$ENTITY_FQN", clazz)
        return clazz!!
    }

    /** 固定嵌入列命名档（两格同档才可逐字段对照），finally 还原——APP 级设置跨用例共享。 */
    private fun <T> withEmbeddedNaming(value: String, block: () -> T): T {
        val settings = PluginSettings.getInstance()
        val snapshot = settings.getState().copy()
        try {
            settings.state.embeddedColumnNaming = value
            JpaEntityResolver.clearCache()
            return block()
        } finally {
            settings.loadState(snapshot)
            JpaEntityResolver.clearCache()
        }
    }

    private fun read(label: String, value: Any?) {
        val line = "$label = $value"
        readings += line
        println("[SrcJar-READ] $line")
    }

    private fun readingsFile(): File =
        File(File(System.getProperty("user.dir"), "build"), "srcjar-readings-${getName()}.txt")

    private fun writeReadings() {
        if (readings.isEmpty()) return
        val file = readingsFile()
        file.parentFile?.mkdirs()
        file.writeText(readings.joinToString(separator = "\n", postfix = "\n"))
    }

    private companion object {
        const val LIB_NAME = "jpa-srcjar-fixture"
        const val ENTITY_FQN = "cn.song.jarlib.entity.WmsInventory"
        const val CONFLICT_SOURCE_ENTRY = "cn/song/jarlib/entity/WmsInventory.java"
        const val GHOST_SOURCE_ENTRY = "cn/song/jarlib/entity/SourceOnlyGhost.java"
        const val GHOST_FQN = "cn.song.jarlib.entity.SourceOnlyGhost"
        const val GHOST_TABLE = "src_only_ghost"
    }
}
