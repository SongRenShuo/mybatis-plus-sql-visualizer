package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.fixture.DemoLayout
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
 * T-EntityInheritanceMatrix（jar 轨）：**文件位置维度** E1 / E2 / E3 / E4——实体与父类分居 jar /
 * 源码 / 另一个 jar 时，字段与**类级注解**是否都沿继承链读通。
 *
 * 为什么单独一条轨：jar 里的类是**二进制 PSI**（`ClsClassImpl`），字段/注解的可见性与源码态不同
 * （这正是客户报障的形态——两个类同在依赖 jar）。Light 沙盒挂不了库根，故走 [HeavyPlatformTestCase]。
 *
 * ## 夹具策略（本批重定）
 *
 * 只用**仓外现成制品 + 内联源码**两样东西，测试内**不编译、不打包、不造 jar**：
 *  - **demo 仓现成 jar**（`jpa-jar-model-lib-1.0.0.jar`，`cn.song.jarlib.entity.*`）：E1 三格与
 *    E3 两格的「jar 侧」都由它提供——`AbstractWmsInventory`（无类级注解的抽象父类，`@Access(FIELD)`，
 *    字段 `tenant_id` + **两个** `@Embedded`：`moveTool`（`WmsMoveTool`）+ `qty`（`WmsInventoryQty`）。
 *    UI-1203-03 起两个值对象都是**空壳**：自身 0 字段，字段在 `@MappedSuperclass` 父类
 *    `AbstractWmsMoveTool`（`boxNo` / `palletNo`，`@Column` 无 name）与 `AbstractWmsInventoryQty`
 *    （`baseQty` / `packQty`，`@Column` 无 name）上——所以 moveTool 展平成 `box_no` + `pallet_no`、
 *    qty 展平成 `base_qty` + `pack_qty`，`tool_no` 随报障原文一起下线）、
 *    `WmsInventoryBaseEntity`（`@Entity`/`@Table(WMS_INVENTORY)`/
 *    `@Id`/`box_no`/`@Embedded` 全在父类）、`WmsInventory`（空壳子类，客户原文形态）、
 *    `WmsInventoryDerivedEntity`（自带类级注解、父类无注解）、`WmsInventoryQty`（`@Embeddable`）；
 *    另含 E2/E4 两格的实体侧：`WmsInventoryFromBase`（父类 `SharedWmsBase` 在**另一个 jar**）、
 *    `WmsInventoryFromSrcBase`（父类 `SourceWmsBase` 在 demo 仓的**源码根**）；
 *  - **第二个现成 jar**（`jpa-jar-base-lib-1.0.0.jar`，`cn.song.jarlib.base.*`，**只 E4 挂**）：
 *    `SharedWmsBase`（`@MappedSuperclass` + `@Column tenant_id` + `@Embedded SharedQty`）与
 *    `SharedQty`（`@Embeddable`，字段 `baseQty`）——E4 的父类侧，与实体分属两个 jar；
 *  - **内联源码**（临时源根 + `PsiTestUtil.addSourceRoot`）：E3 的「源码侧」实体、以及
 *    component-path 命名配置的 `application.yml`；
 *  - **demo 仓源码根**（`jpa-jar-src-parent/src/main/java`，直接挂真路径）：**E2 的父类侧**——
 *    `SourceWmsBase`（`@MappedSuperclass` + `@Column src_tenant_id` + `@Embedded SourceQty`）。
 *    E2 刻意**不挂** `jpa-jar-src-parent-1.0.0.jar`：挂上父类就变成二进制 PSI，E2 退化成 E4，
 *    判别性断言失效。
 *
 * ## 分格依据（父类落在哪里）
 *
 * | 格 | 实体位置 | 父类位置 | 父类 PSI | 用例 |
 * |---|---|---|---|---|
 * | E1 | jar | 同一个 jar | 二进制 | [testE1_实体与父类同在jar] 等三格 |
 * | E2 | jar | **源码模块**（`jpa-jar-src-parent/src/main/java`） | 源码 | [testE2_实体在jar_父类在源码模块] |
 * | E3 | 源码 | jar | 二进制 | [testE3_实体在源码_父类在jar] 等两格 |
 * | E4 | jar | **另一个 jar**（`jpa-jar-base-lib`） | 二进制（跨 jar 解析） | [testE4_实体在jar_父类在另一个jar] |
 * | E6 | jar | 同一个 jar（**父子同名字段**） | 二进制 | [testE6_jar态子类重声明父类同名字段] |
 *
 * 上一批曾试过「测试内 javac 编译夹具再打 jar」，实测走不通并已整体删除：IDE 平台测试跑在 JBR 上，
 * `ToolProvider.getSystemJavaCompiler()` 为 null（`IllegalStateException: 测试 JVM 应带 javac`）。
 *
 * ## 已知盲区（不在本类覆盖，理由见计划册 §六）
 *
 *  - **E2/E4 已不再是盲区**（2026-12-02 补齐）：demo 仓 `4e7a9438` 给 `jpa-jar-model-lib` 加了两个实体、
 *    并新增 `jpa-jar-base-lib`（第二个 jar）与 `jpa-jar-src-parent`（源码父类模块）——两格的夹具都是
 *    **现成制品/源码**，本类不编译、不打包、不造 jar。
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
        hasColumn(table, "pack_qty")
        // UI-1203-03：父类现在有**两个** @Embedded（moveTool + qty，报障原文形态），且两个值对象都是
        // 空壳（字段在各自的 @MappedSuperclass 父类上、@Column 一律无 name）——
        // box_no / pallet_no 来自 AbstractWmsMoveTool，base_qty / pack_qty 来自 AbstractWmsInventoryQty
        hasColumn(table, "box_no")
        hasColumn(table, "pallet_no")
        assertEquals(
            "列数应恰为 7——父类两个嵌入对象（各两列）的展开列都要在（实际：${cols(table)}）",
            7,
            table.columns.size,
        )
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
        assertColumns(table, "id", "box_no", "pack_qty", "base_qty")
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
        assertColumns(table, "id", "box_no", "pack_qty", "base_qty")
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
        // UI-1203-03：父类两个 @Embedded（moveTool + qty，值对象都是空壳）的展开列都要沿链读到
        hasColumn(table, "box_no")
        hasColumn(table, "pallet_no")
        hasColumn(table, "pack_qty")
        assertEquals(
            "列数应恰为 7——父类两个嵌入对象（各两列）的展开列都要在（实际：${cols(table)}）",
            7,
            table.columns.size,
        )
    }

    // ==================================================================
    // E4：实体在 jar、父类在另一个 jar
    // ==================================================================

    /**
     * E4：**实体在 `jpa-jar-model-lib`、父类在 `jpa-jar-base-lib`**——两个库根一起挂，父类必须经
     * **跨 jar 依赖解析**拿到（既不是同 jar 条目，也不是源码 PSI）。
     *
     * 判别性断言就是父类的位置：`superClass.containingFile.virtualFile.path` 必须**含 `.jar!`**。
     * 只看「父类非 null / 列齐了」是分不出 E1 与 E4 的——同 jar 也能出同样的列清单，只有路径能
     * 证明父类来自**另一个** jar（E2 那一格则相反：必须**不含** `.jar!`）。
     *
     * 期望列（默认命名策略）：`id`(PK)、`warehouse_id`（子类自有）、`tenant_id`（父类 `@Column`）、
     * `base_qty`（父类 `@Embedded SharedQty` 展平）。
     */
    fun testE4_实体在jar_父类在另一个jar() {
        if (skipIfNoFixture("E4")) return
        val baseLibJar = locateBaseLibJar() ?: return
        println("[MatrixJar][E4] baseLibJar=${baseLibJar.absolutePath}")
        attachJar(baseLibJar)

        val clazz = findClass("cn.song.jarlib.entity.WmsInventoryFromBase")
        dump(clazz, "E4")
        val superClass = clazz.superClass
        assertNotNull("父类应可解析（跨 jar：jpa-jar-base-lib）", superClass)
        assertEquals(
            "父类应是另一个 jar 里的 SharedWmsBase（实际：${superClass?.qualifiedName}）",
            "cn.song.jarlib.base.SharedWmsBase",
            superClass?.qualifiedName,
        )
        val superPath = superClass?.containingFile?.virtualFile?.path
        println("[MatrixJar][E4] superClass.containingFile=$superPath")
        assertTrue(
            "E4 判别性断言：父类应来自 jar（路径含 .jar!）（实际：$superPath）",
            superPath != null && superPath.contains(".jar!"),
        )

        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E4] table=${table.tableName} columns=[${cols(table)}]")
        assertEquals("实体自身 @Table 应读出（实际：${table.tableName}）", "WMS_INVENTORY_SHARED", table.tableName)
        hasColumn(table, "id")
        hasColumn(table, "warehouse_id")
        hasColumn(table, "tenant_id")
        hasColumn(table, "base_qty")
        assertEquals("列数应恰为 4（实际：${cols(table)}）", 4, table.columns.size)
        assertIdColumn(table, "id")
    }

    // ==================================================================
    // E2：实体在 jar、父类在源码模块
    // ==================================================================

    /**
     * E2：**实体在 `jpa-jar-model-lib`、父类在 demo 仓 `jpa-jar-src-parent/src/main/java` 源码根**
     * ——挂一个 jar + 一个源根，父类必须是**源码 PSI**。
     *
     * 与 E4 的区别只在父类的呈现形态，所以判别性断言正好相反：`superClass.containingFile` 的路径
     * 必须**不含 `.jar!`**（与 E3「实体在源码、父类在 jar」同一条判据的反面）。
     *
     * 刻意**不挂** `jpa-jar-src-parent-1.0.0.jar`：挂上父类就变二进制 PSI，本格退化成 E4。
     * 父类普通列是 `src_tenant_id`（E2 专属列名，与 E4 的 `tenant_id` 不同），列清单也能直接判读格位。
     */
    fun testE2_实体在jar_父类在源码模块() {
        if (skipIfNoFixture("E2")) return
        val srcRoot = locateDemoSrcParentRoot()
        if (srcRoot == null) {
            println("[MatrixJar][E2] SKIP 未找到 demo 仓源码根（$demoSrcParentModule/$demoSrcParentTail）")
            return
        }
        println("[MatrixJar][E2] srcRoot=${srcRoot.absolutePath}")
        addDemoSourceRoot(srcRoot)

        val clazz = findClass("cn.song.jarlib.entity.WmsInventoryFromSrcBase")
        dump(clazz, "E2")
        val superClass = clazz.superClass
        assertNotNull("父类应可解析（源码根：jpa-jar-src-parent）", superClass)
        assertEquals(
            "父类应是源码模块里的 SourceWmsBase（实际：${superClass?.qualifiedName}）",
            "cn.song.jarlib.srcbase.SourceWmsBase",
            superClass?.qualifiedName,
        )
        val superPath = superClass?.containingFile?.virtualFile?.path
        println("[MatrixJar][E2] superClass.containingFile=$superPath")
        assertTrue(
            "E2 判别性断言：父类应来自源码而非 jar（路径不得含 .jar!）（实际：$superPath）",
            superPath != null && !superPath.contains(".jar!"),
        )

        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E2] table=${table.tableName} columns=[${cols(table)}]")
        assertEquals("实体自身 @Table 应读出（实际：${table.tableName}）", "WMS_INVENTORY_SRCBASE", table.tableName)
        hasColumn(table, "id")
        hasColumn(table, "box_no")
        hasColumn(table, "src_tenant_id")
        hasColumn(table, "base_qty")
        noColumn(table, "tenant_id")
        assertEquals("列数应恰为 4（实际：${cols(table)}）", 4, table.columns.size)
        assertIdColumn(table, "id")
    }

    // ==================================================================
    // E6：子类重声明父类同名字段（父子同在 jar 内）
    // ==================================================================

    /**
     * E6（jar 态）：**子类重声明父类同名字段**——父子同名共存。
     *
     * 客户真实形态：「新增字段时把类拷贝出来、在子类上加字段」。于是父类的 `boxNo`（`box_no`）还在，
     * 子类又声明了一个同名的 `boxNo`（`box_no_v2`）。真机口径（Hibernate / MyBatis-Plus
     * `excludeOverrideSuperField`）是**子类声明胜**：出 `box_no_v2`、不出 `box_no`，且同名字段只出
     * **一列**——父子各出一列会让 SQL 多一个不存在的列。
     *
     * 与源码轨 [JpaInheritanceMatrixTest.testC5_子类重写父类同名字段] 同格位、不同呈现形态：那边父子都是
     * 源码 PSI，这边父子都是**二进制 PSI**（同一个 jar）。判别性断言就是列名对：`box_no_v2` 在、
     * `box_no` 不在——只看「列齐了」是分不出「子类优先」与「父子各出一列」的。
     *
     * 另三列见证去重没把父类整条链干掉：`base_qty` + `pack_qty`（父类 `@Embedded qty` 展平，
     * UI-1203-03 起空壳 qty 两列）与 `id`（父类 `@Id`）；
     * `extra_flag` 则证明子类**新增**字段也照常进列（不是「子类一加字段就整体失联」）。
     *
     * **父类链只有 `id` / `boxNo` / `qty`**（`WmsInventoryBaseEntity`）——它没有 `tenantId`，
     * 所以这里**不**断言 `tenant_id`：`tenant_id` 是 `AbstractWmsInventory` 那一支父类的字段
     * （E1/E4 格）。给共享父类补 `tenantId` 会同时打破 E1 空壳子类与 E3 两格的精确列清单断言，
     * 且与「父类同名字段」这一格位无关。
     */
    fun testE6_jar态子类重声明父类同名字段() {
        if (skipIfNoFixture("E6")) return
        val clazz = findClass("cn.song.jarlib.entity.WmsInventoryDupEntity")
        dump(clazz, "E6")
        val table = JpaEntityResolver().resolve(clazz)
        println("[MatrixJar][E6] table=${table.tableName} columns=[${cols(table)}]")
        assertEquals("实体自身 @Table 应读出（实际：${table.tableName}）", "WMS_INVENTORY_DUP", table.tableName)

        // 判别性断言：子类声明胜（box_no_v2 在），父类同名被排除（box_no 不在）
        hasColumn(table, "box_no_v2")
        noColumn(table, "box_no")
        // 子类新增字段照常进列
        hasColumn(table, "extra_flag")
        // 父类其它字段不受影响：@Embedded 展平列（空壳 qty 两列）+ @Id 主键
        hasColumn(table, "base_qty")
        hasColumn(table, "pack_qty")
        assertIdColumn(table, "id")
        assertEquals("列数应恰为 5（实际：${cols(table)}）", 5, table.columns.size)

        // 同名字段保留的必须是**子类**那一份声明（EntityFieldCollector 子类优先契约）
        val winner = EntityFieldCollector.collectColumns(clazz).first { it.name == "boxNo" }
        assertEquals(
            "同名字段应保留子类声明（EntityFieldCollector 子类优先；实际：${winner.containingClass?.qualifiedName}）",
            "cn.song.jarlib.entity.WmsInventoryDupEntity",
            winner.containingClass?.qualifiedName,
        )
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

    /** 断言主键列存在且列名恰为 [column]（E2/E4 的主键都在**子类**自有的 `@Id` 上）。 */
    private fun assertIdColumn(table: TableInfo, column: String) {
        assertTrue("应存在主键列（实际：${cols(table)}）", table.columns.any { it.isId })
        assertEquals("主键列名不符（实际：${cols(table)}）", column, table.columns.first { it.isId }.columnName)
    }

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
     * demo 仓夹具 jar 的定位口径——**统一走 [JpaJarFixture.locate]**（T-JarFixtureCi）。
     *
     * 顺位：`-Dmpv.w3.fixtureJar=` 显式指定 → **仓内测试资源**
     * `src/test/resources/fixtures/jpa-jar-model-lib-1.0.0.jar` → 同级 demo 仓 `target/`（多级向上回退，
     * 工作树在 `.worktrees/<name>/` 下）→ 本机 m2。仓内资源排在 demo/m2 之前，是为了让 CI 与本机验的
     * 是同一份字节：CI 上 demo `target/` 与 `~/.m2` 都不存在（`setup-test-env.ps1` 只 clone 不 install），
     * 以前这里返回 null 就让整类用例显式绿跳。
     */
    private fun locateDemoJar(): File? = JpaJarFixture.locate()

    /**
     * E4 的第二个 jar（`jpa-jar-base-lib-1.0.0.jar`）——定位口径与 [locateDemoJar] 同源，
     * 统一走 [JpaJarFixture.locateBaseLib]（`-Dmpv.w3.baseLibJar` → 仓内资源 → demo `target/` → m2）。
     *
     * 返回 null 时**显式绿跳并落一条 SKIP 读数**：缺这件制品 E4 只能「没验」，不能伪装通过。
     */
    private fun locateBaseLibJar(): File? {
        val jar = JpaJarFixture.locateBaseLib()
        if (jar == null) {
            println("[MatrixJar][E4] SKIP 未找到基类库夹具 jar（jpa-jar-base-lib-1.0.0.jar）")
        }
        return jar
    }

    private val demoSrcParentModule = "jpa-jar-src-parent"
    private val demoSrcParentTail = "src/main/java"

    /**
     * E2 的源码根：demo 仓 `jpa-jar-src-parent/src/main/java`（父类 `SourceWmsBase` 与值对象
     * `SourceQty` 在这里）。
     *
     * 候选口径与仓内既有约定一致（[cn.song.mybatisplus.visualizer.psi.WrapperRealWorldDemoPreviewTest]）：
     * 系统属性 `mpDemoProjectDir` → 兄弟目录 `../`、`../../`、`../../../`（**工作树**在
     * `.worktrees/<名>/` 下，比主仓深两层，剥掉才能回到兄弟目录）。命中判据是「目录里真有
     * `cn/song/jarlib/srcbase/SourceWmsBase.java`」，避免拿一个空的同名目录当真。
     */
    private fun locateDemoSrcParentRoot(): File? {
        val marker = "cn/song/jarlib/srcbase/SourceWmsBase.java"
        // 每个候选仓根各自探测新/旧布局（族前缀来自布局表）；仓根回退顺序保持不变。
        val candidates = listOfNotNull(
            System.getProperty("mpDemoProjectDir")?.let {
                DemoLayout.resolveIn(File(it), demoSrcParentModule, demoSrcParentTail)
            },
            DemoLayout.resolveIn(File("../mybatis-plus-sql-visualizer-demo"), demoSrcParentModule, demoSrcParentTail),
            DemoLayout.resolveIn(File("../../mybatis-plus-sql-visualizer-demo"), demoSrcParentModule, demoSrcParentTail),
            DemoLayout.resolveIn(File("../../../mybatis-plus-sql-visualizer-demo"), demoSrcParentModule, demoSrcParentTail),
        )
        return candidates.firstOrNull { File(it, marker).isFile }
    }

    /**
     * 把 demo 仓 `jpa-jar-src-parent/src/main/java` 的**源码树原样搬到临时目录**再挂成源根
     * （E2 的父类侧）。字节来自 demo 仓，不编译、不改写，只是换个落点。
     *
     * 为什么不直接挂 demo 仓的真路径（2026-12-02 三轮实测的结论）：命名策略探针
     * `HibernateNamingConfigProbe.moduleLayout` 会从源根**向上找模块标记 `pom.xml`**，于是它去读
     * demo 仓的 `jpa-jar-src-parent/pom.xml`——那在 `VfsRootAccess` 白名单之外，直接抛
     * `VfsRootAccessNotAllowedError`（E2 的断言本身早已通过，红的是探针这一次越界读）。
     * 把 `src/main/java` 搬进临时目录（`VfsRootAccess` 默认放行面）并在其根上落一个 `pom.xml`
     * 模块标记后，探针向上找模块只在临时目录内活动，不再越界；这与本类既有 [addSourceRoot]
     * 的临时源根口径一致。
     *
     * 形态未变：父类仍是**源码 PSI**（路径不含 `.jar!`），判别性断言照旧成立。
     */
    private fun addDemoSourceRoot(demoSrcRoot: File) {
        val staged = Files.createTempDirectory("matrix-demo-src-").toFile()
        demoSrcRoot.copyRecursively(staged, overwrite = true)
        File(staged, "pom.xml").writeText("<project/>")
        val rootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged)
        assertNotNull("demo 源码根应可刷新：${staged.absolutePath}", rootVf)
        PsiTestUtil.addSourceRoot(myModule, rootVf!!)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        JpaEntityResolver.clearCache()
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
