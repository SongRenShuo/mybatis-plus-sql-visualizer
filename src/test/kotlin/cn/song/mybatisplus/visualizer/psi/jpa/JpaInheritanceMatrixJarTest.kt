package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.EntityFieldCollector
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import java.io.File
import java.nio.file.Files

/**
 * T-EntityInheritanceMatrix（jar 轨）：**文件位置维度** E1 / E3——实体与父类分居 jar / 源码时，
 * 字段与**类级注解**是否都沿继承链读通。
 *
 * 为什么单独一条轨：jar 里的类是**二进制 PSI**（`ClsClassImpl`），字段/注解的可见性与源码态不同
 * （这正是客户报障的形态——两个类同在依赖 jar）。Light 沙盒挂不了库根，故走 [HeavyPlatformTestCase]。
 *
 * ## 夹具策略（本批重定）
 *
 * 只用**仓外现成制品 + 内联源码**两样东西，测试内**不编译、不打包、不造 jar**：
 *  - **demo 仓现成 jar**（`jpa-jar-model-lib-1.0.0.jar`，`cn.song.jarlib.entity.*`）：E1 三格与
 *    E3 两格的「jar 侧」都由它提供——`AbstractWmsInventory`（无类级注解的抽象父类，字段
 *    `tenant_id` + `@Embedded qty`）、`WmsInventoryBaseEntity`（`@Entity`/`@Table(WMS_INVENTORY)`/
 *    `@Id`/`box_no`/`@Embedded` 全在父类）、`WmsInventory`（空壳子类，客户原文形态）、
 *    `WmsInventoryDerivedEntity`（自带类级注解、父类无注解）、`WmsInventoryQty`（`@Embeddable`）；
 *  - **内联源码**（临时源根 + `PsiTestUtil.addSourceRoot`）：E3 的「源码侧」实体、以及
 *    component-path 命名配置的 `application.yml`。
 *
 * 上一批曾试过「测试内 javac 编译夹具再打 jar」，实测走不通并已整体删除：IDE 平台测试跑在 JBR 上，
 * `ToolProvider.getSystemJavaCompiler()` 为 null（`IllegalStateException: 测试 JVM 应带 javac`）。
 *
 * ## 已知盲区（不在本类覆盖，理由见计划册 §六）
 *
 *  - **E2（实体在 jar、父类在源码）**：现成 jar 里每个实体的父类**都在同一个 jar**，没有「父类只在
 *    源码」的制品；要造这种制品就得在测试里编译打包（已废）或往 demo 仓再加一个模块——两者都不做。
 *  - **E4（实体在 jar、父类在另一个 jar）**：demo 仓只有一个 JPA 模型 jar（`jpa-jar-model-lib`），
 *    没有可供继承的第二个共享基类 jar。不伪造：拆 jar 等于自己造制品，读数不再代表真实制品形态。
 *  - **E5（父类不可解析）**：不需要 jar——`class X extends MissingBase {}` 的内联源码里
 *    `superClass` 天然为 null，源码轨用例
 *    [JpaInheritanceMatrixTest.testE5_父类不可解析_显式降级提示] 已覆盖（含预览侧 warning 断言）。
 */
class JpaInheritanceMatrixJarTest : HeavyPlatformTestCase() {

    private var demoJar: File? = null

    override fun setUp() {
        super.setUp()
        // O-97 治理：进态恢复出厂默认；命名探测缓存按「项目身份 + 模块目录」落条目，用例间清空
        PluginSettingsTestSupport.resetToFactoryDefaults()
        HibernateNamingConfigProbe.clearCacheForTest()
        JpaEntityResolver.clearCache()
        demoJar = locateDemoJar()
        demoJar?.let {
            println("[MatrixJar] fixture=${it.absolutePath}")
            attachJar(it)
        }
    }

    override fun tearDown() {
        try {
            JpaEntityResolver.clearCache()
            HibernateNamingConfigProbe.clearCacheForTest()
            PluginSettingsTestSupport.resetToFactoryDefaults()
        } finally {
            super.tearDown()
        }
    }

    // ==================================================================
    // E1：实体与父类同在 jar
    // ==================================================================

    /** E1：实体自带类级注解、父类（抽象、无注解）与实体**同在一个 jar**——父类字段全部进列。 */
    fun testE1_实体与父类同在jar() {
        if (skipIfNoFixture("E1")) return
        val clazz = findClass("cn.song.jarlib.entity.WmsInventoryDerivedEntity")
        dump(clazz, "E1")
        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E1] table=${table.tableName} columns=[${cols(table)}]")
        assertEquals("jar 内实体自身的 @Table 应读出", "wms_inventory_derived_demo", table.tableName)
        hasColumn(table, "id")
        hasColumn(table, "warehouse_id")
        hasColumn(table, "tenant_id")
        hasColumn(table, "base_qty")
        assertEquals("列数应恰为 4（实际：${cols(table)}）", 4, table.columns.size)
        assertTrue("父类 @Id 应保留主键角色（实际：${cols(table)}）", table.columns.any { it.isId })
    }

    /** E1（客户原文形态，jar 态）：空壳子类 + 类级注解全在父类，两个类同在一个 jar。 */
    fun testE1_空壳子类_类级注解在父类_同jar() {
        if (skipIfNoFixture("E1-shell")) return
        val clazz = findClass("cn.song.jarlib.entity.WmsInventory")
        dump(clazz, "E1-shell")
        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E1-shell] table=${table.tableName} columns=[${cols(table)}]")
        assertEquals(
            "表名应取父类 @Table(name=WMS_INVENTORY)（实际：${table.tableName}）",
            "WMS_INVENTORY",
            table.tableName,
        )
        assertTrue("父类 @Id 应保留主键角色（实际：${cols(table)}）", table.columns.any { it.isId })
        assertEquals(
            "父类 @GeneratedValue(strategy=IDENTITY) 应沿链读到",
            "IDENTITY",
            table.columns.first { it.isId }.generatedValueStrategy,
        )
        assertColumns(table, "id", "box_no", "base_qty")
    }

    /**
     * E1×D2：父类 `@Embedded`（值对象也在 jar）+ 工程配 `component-path` 隐式命名策略——
     * 真库列名是 `qty_base_qty`，不是叶子段 `base_qty`。这一格是客户截图里 `inv.base_qty`
     * 的直接对照（配了 component-path 却出无前缀列，用户看到的就是「@Embedded 没被识别」）。
     */
    fun testE1_父类嵌入列_componentPath带段前缀() {
        if (skipIfNoFixture("E1-cp")) return
        addModuleResource(
            "src/main/resources/application.yml",
            "spring:\n  jpa:\n    hibernate:\n      naming:\n        implicit_naming_strategy: component-path\n",
        )
        HibernateNamingConfigProbe.clearCacheForTest()
        val clazz = findClass("cn.song.jarlib.entity.WmsInventoryDerivedEntity")
        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E1-cp] table=${table.tableName} columns=[${cols(table)}]")
        hasColumn(table, "qty_base_qty")
        noColumn(table, "base_qty")
        hasColumn(table, "tenant_id")
    }

    // ==================================================================
    // E3：实体在源码、父类在 jar
    // ==================================================================

    /**
     * E3：**实体在源码**（空壳，一行注解都没有）、**父类在 jar**——
     * jar 内父类的 `@Entity`/`@Table`/`@Id` 与字段都要沿链读到。
     */
    fun testE3_实体在源码_父类在jar() {
        if (skipIfNoFixture("E3-shell")) return
        val clazz = addModuleSource(
            "src/main/java/cn/song/matrix/srcentity/SrcInventoryShell.java",
            """
            package cn.song.matrix.srcentity;

            /** E3 夹具：源码侧空壳子类，父类在 demo jar（类级注解与字段全在父类）。 */
            public class SrcInventoryShell extends cn.song.jarlib.entity.WmsInventoryBaseEntity {
            }
            """.trimIndent(),
        )
        dump(clazz, "E3-shell")
        assertNotNull("父类应可解析（来自 demo jar）", clazz.superClass)
        assertEquals(
            "父类应来自 jar 而非源码（E3 形态）（实际：${clazz.superClass?.containingFile?.virtualFile?.path}）",
            true,
            clazz.superClass?.containingFile?.virtualFile?.path?.contains(".jar"),
        )
        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E3-shell] table=${table.tableName} columns=[${cols(table)}]")
        assertEquals("jar 内父类的 @Table 应沿链读到（实际：${table.tableName}）", "WMS_INVENTORY", table.tableName)
        assertColumns(table, "id", "box_no", "base_qty")
        assertTrue("jar 内父类 @Id 应保留主键角色（实际：${cols(table)}）", table.columns.any { it.isId })
    }

    /**
     * E3：**实体在源码且自带类级注解**（jakarta 命名空间）、父类在 jar 且**无类级注解**
     * （javax 命名空间、只有 `@Column` + `@Embedded`）——父子命名空间混用不崩，
     * 表名取源码子类，字段与嵌入展平取 jar 父类。
     */
    fun testE3_源码实体自带类级注解_父类在jar() {
        if (skipIfNoFixture("E3-own")) return
        val clazz = addModuleSource(
            "src/main/java/cn/song/matrix/srcentity/SrcDerivedInventory.java",
            """
            package cn.song.matrix.srcentity;

            /** E3 夹具：源码侧实体自带类级注解，父类在 demo jar（无类级注解，字段在父类）。 */
            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "src_derived_t")
            public class SrcDerivedInventory extends cn.song.jarlib.entity.AbstractWmsInventory {

                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "warehouse_id")
                private String warehouseId;
            }
            """.trimIndent(),
        )
        dump(clazz, "E3-own")
        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E3-own] table=${table.tableName} columns=[${cols(table)}]")
        assertEquals("表名取源码子类自身的 @Table（实际：${table.tableName}）", "src_derived_t", table.tableName)
        hasColumn(table, "id")
        hasColumn(table, "warehouse_id")
        hasColumn(table, "tenant_id")
        hasColumn(table, "base_qty")
        assertEquals("列数应恰为 4（实际：${cols(table)}）", 4, table.columns.size)
    }

    // ==================================================================
    // 辅助
    // ==================================================================

    /** 夹具 jar 缺失时的显式绿跳（同仓惯例 L42：跳过的用例 println 落盘，不冒充覆盖）。 */
    private fun skipIfNoFixture(tag: String): Boolean {
        if (demoJar != null) return false
        println("[MatrixJar][$tag] SKIP 未找到 demo 夹具 jar（jpa-jar-model-lib-1.0.0.jar）")
        return true
    }

    private fun cols(table: TableInfo): String =
        table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}${if (it.isId) "(PK)" else ""}" }

    private fun hasColumn(table: TableInfo, column: String) =
        assertTrue("列 $column 缺失（实际：${cols(table)}）", table.columns.any { it.columnName == column })

    private fun noColumn(table: TableInfo, column: String) =
        assertTrue("列 $column 不应出现（实际：${cols(table)}）", table.columns.none { it.columnName == column })

    private fun assertColumns(table: TableInfo, vararg expected: String) =
        assertEquals("列清单不符（实际：${cols(table)}）", expected.toList(), table.allColumnNames)

    private fun dump(clazz: PsiClass, tag: String) {
        println("[MatrixJar][$tag] entity=${clazz.qualifiedName} superClass=${clazz.superClass?.qualifiedName}")
        println("[MatrixJar][$tag] ownFields=${clazz.fields.map { it.name }}")
        println("[MatrixJar][$tag] superFields=${clazz.superClass?.fields?.map { it.name }}")
        println("[MatrixJar][$tag] collected=${EntityFieldCollector.collectColumns(clazz).map { it.name }}")
    }

    private fun findClass(fqn: String): PsiClass =
        JavaPsiFacade.getInstance(project).findClass(fqn, GlobalSearchScope.allScope(project))
            ?: error("类应可解析：$fqn")

    /**
     * demo 仓夹具 jar：`-Dmpv.w3.fixtureJar=` 显式指定 → 同级 demo 仓 `target/` → 本地 m2。
     *
     * 同级仓这条按**多级向上回退**找（工作树在 `.worktrees/<name>/` 下，`../demo` 与
     * `../../demo` 都要试），与 `EmbeddedValueObjectInJarTest` / `JpaJarEmbeddedPreviewChainTest`
     * 同源制品、同一套定位口径。
     */
    private fun locateDemoJar(): File? {
        val relative = "mybatis-plus-sql-visualizer-demo/jpa-jar-model-lib/target/jpa-jar-model-lib-1.0.0.jar"
        val candidates = buildList {
            System.getProperty("mpv.w3.fixtureJar")?.let { add(File(it)) }
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            repeat(4) {
                dir?.let { add(File(it, relative)) }
                dir = dir?.parentFile
            }
            val home = System.getProperty("user.home") ?: "."
            add(File(home, ".m2/repository/cn/song/jpa-jar-model-lib/1.0.0/jpa-jar-model-lib-1.0.0.jar"))
        }
        return candidates.firstOrNull { it.isFile }
    }

    private fun attachJar(jar: File) {
        val staged = File(File(System.getProperty("java.io.tmpdir")), "matrix-jar-${jar.name}")
        jar.copyTo(staged, overwrite = true)
        val jarVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged)
        assertNotNull("夹具 jar 应可刷新：${staged.absolutePath}", jarVf)
        val jarRootUrl = "jar://" + staged.absolutePath.replace('\\', '/') + "!/"
        ModuleRootModificationUtil.addModuleLibrary(myModule, jarRootUrl)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** 把一段 Java 源码写进临时源根并注册（模块源码形态），返回该类的 PsiClass。 */
    private fun addModuleSource(relativePath: String, source: String): PsiClass {
        addSourceRoot(relativePath, source)
        val fqn = relativePath
            .substringAfter("src/main/java/")
            .removeSuffix(".java")
            .replace('/', '.')
        return findClass(fqn)
    }

    /** 把一段非 Java 文件（如命名配置 `application.yml`）写进临时源根并注册。 */
    private fun addModuleResource(relativePath: String, content: String) = addSourceRoot(relativePath, content)

    /** 建临时源根（带 `pom.xml` 模块标记）并落一个文件，随后等索引就绪。 */
    private fun addSourceRoot(relativePath: String, content: String) {
        val base = Files.createTempDirectory("matrix-src-").toFile()
        File(base, "pom.xml").writeText("<project/>")
        File(base, relativePath).apply {
            parentFile.mkdirs()
            writeText(content)
        }
        val rootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base)!!
        PsiTestUtil.addSourceRoot(myModule, rootVf)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        JpaEntityResolver.clearCache()
    }
}
