package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import java.io.File
import java.nio.file.Files

/**
 * UI-1203-03：**降级必须可见**——`@Embedded` 字段展不出列时，`TableInfo.degradations` 要点名
 * 「哪个实体的哪个字段、什么类型、为什么展不平、降级成了哪一列、往哪里查」，并经
 * `PreviewResult.warning` 冒到面板（⚠ 横幅）。
 *
 * 缺陷背景：空壳 `@Embeddable`（0 字段）+ 字段全在其 `@MappedSuperclass` 父类上时，父类解析不出
 * ⇒ 整组展开列静默变成**一列同名占位**（`moveTool` → `move_tool`）。这种 SQL 拿去执行就是
 * 「列不存在」或漏数据，而改动前 `degradations` / `warning` 全空——用户无感。
 *
 * 两格（本券只做「降级可见」，**不做**按名字猜类的重试——册 §五 S1：猜错比不猜更糟）：
 *  1. 嵌入类型可解析（空壳 + 字段在 `@MappedSuperclass` 父类，全在真源根里）→ 6 列齐全、`warning == null`
 *     （既有产物逐字不变：不因为「加了降级」就把正常形态噪音化）；
 *  2. 嵌入类型**不可解析**（`field.type.resolve() == null`，类型所在依赖不在工程与 classpath）
 *     → 仍按降级单列，但 `degradations` 非空且点名类型与父类、`warning` 非空。
 *
 * ## 夹具纪律（上一版被退回的实证）
 *
 * 必须把目录注册成**真源根**（[PsiTestUtil.addSourceRoot]）：包目录与声明包对齐、同包简单名类型
 * 引用才解析得出来。只把文件塞进 `src/main/java/...` 这类**非源根**子目录时，类能按全限定名
 * `findClass` 到，但 `extends` / 字段类型的同包引用一律解析为 null——那是夹具伪影，不是产品缺陷
 * （实测：同一批文件在源根下 6 列、在非源根子目录下 4 列）。故本类两格都走真源根，
 * 「不可解析」只由**文件真的没落**造成。
 *
 * Heavy 桶：每格独立工程 + 独立临时源根，源根不跨格泄漏。
 */
class EmbeddedShellParentTest : HeavyPlatformTestCase() {

    private val dirs = mutableListOf<File>()
    private lateinit var service: SqlPreviewService

    override fun setUp() {
        super.setUp()
        allowSandboxPluginRoot()
        PluginSettingsTestSupport.resetToFactoryDefaults()
        HibernateNamingConfigProbe.clearCacheForTest()
        JpaEntityResolver.clearCache()
        service = project.getService(SqlPreviewService::class.java) ?: SqlPreviewService(project)
    }

    override fun tearDown() {
        try {
            PluginSettingsTestSupport.resetToFactoryDefaults()
            JpaEntityResolver.clearCache()
            HibernateNamingConfigProbe.clearCacheForTest()
            dirs.forEach { it.deleteRecursively() }
            dirs.clear()
        } finally {
            super.tearDown()
        }
    }

    // ==================================================================
    // 第 1 格：嵌入类型可解析 → 6 列、不误报
    // ==================================================================

    /**
     * 空壳 `@Embeddable` + 字段全在 `@MappedSuperclass` 父类，**全在真源根里** → 6 列齐全、
     * `degradations` 空、`warning == null`。
     *
     * 这一格在任何情况下都不该红：它是「既有产物字面不变」的锚点（字段直写形态同理——本格已是
     * 展平成功形态，直写形态的列清单与 warning 由既有用例群覆盖）。
     */
    fun test1_嵌入类型可解析_6列且不误报() {
        stage(includeMoveToolType = true, includeMoveToolParent = true, includeQtyParent = true)

        JpaEntityResolver.clearCache()
        val table = JpaEntityResolver().resolve(entityClass())
        assertEquals("展平后应 6 列，实际：${columnNames(table)}", SIX_COLUMNS, columnNames(table))
        assertTrue("链完整时不应有降级，实际：${table.degradations}", table.degradations.isEmpty())

        val result = previewOf()
        assertTrue("SELECT 应含展开列 box_no，实际：${result.sql}", result.sql.contains("box_no"))
        assertTrue("SELECT 应含展开列 pallet_no，实际：${result.sql}", result.sql.contains("pallet_no"))
        assertTrue("SELECT 应含展开列 base_qty，实际：${result.sql}", result.sql.contains("base_qty"))
        assertTrue("SELECT 应含展开列 pack_qty，实际：${result.sql}", result.sql.contains("pack_qty"))
        assertFalse("不应残留降级单列 move_tool，实际：${result.sql}", result.sql.contains("move_tool"))
        assertNull("展平成功形态不应有 warning（降级提示不得噪音化），实际：${result.warning}", result.warning)
    }

    // ==================================================================
    // 第 2 格：嵌入类型不可解析 → 降级可见
    // ==================================================================

    /**
     * 嵌入类型**不在工程也不在 classpath** → 降级单列，但降级必须可见。
     *
     * 两个字段各断一处，覆盖两条真实的解析断点：
     *  - `moveTool`：字段类型 `WmsMoveTool` 整个不在工程里（`field.type.resolve() == null`）；
     *  - `qty`：类型 `WmsInventoryQty` 在（空壳），但它的 `@MappedSuperclass` 父类
     *    `AbstractWmsInventoryQty` 不在 —— 空壳类展平出 0 列。
     *
     * 断言同时钉两层：`TableInfo.degradations`（元数据事实源）与 `PreviewResult.warning`（面板可见），
     * 避免「解析层记了、面板没提示」这种半修。
     */
    fun test2_嵌入类型不可解析_降级单列但可见() {
        stage(includeMoveToolType = false, includeMoveToolParent = false, includeQtyParent = false)

        JpaEntityResolver.clearCache()
        val table = JpaEntityResolver().resolve(entityClass())
        // 列清单与 master 逐字一致（降级单列占位），本券不改列，只让降级可见
        assertEquals(
            "断链形态仍应按降级单列产出 4 列，实际：${columnNames(table)}",
            DEGRADED_COLUMNS,
            columnNames(table),
        )

        val hint = table.degradations.joinToString(" | ")
        assertTrue("降级必须留痕（degradations 非空），实际：$hint", table.degradations.isNotEmpty())
        assertTrue(
            "降级说明应点名**宿主实体** ${ENTITY_SIMPLE_NAME}，实际：$hint",
            table.degradations.any { it.contains(ENTITY_SIMPLE_NAME) },
        )
        assertTrue(
            "降级说明应点名**字段类型** WmsMoveTool（类型解析不出那一档），实际：$hint",
            table.degradations.any { it.contains("WmsMoveTool") },
        )
        assertTrue(
            "降级说明应点名**父类** AbstractWmsInventoryQty（父链断在父类那一档），实际：$hint",
            table.degradations.any { it.contains("AbstractWmsInventoryQty") },
        )
        assertTrue(
            "降级说明应给出排查方向（检查依赖是否在模块 classpath），实际：$hint",
            table.degradations.any { it.contains("classpath") },
        )
        assertTrue(
            "降级说明应点名降级成的单列名 move_tool / qty，实际：$hint",
            table.degradations.any { it.contains("move_tool") } && table.degradations.any { it.contains("qty") },
        )

        val result = previewOf()
        val warning = result.warning
        assertNotNull("断链形态预览应带 warning（面板可见），实际 sql=${result.sql}", warning)
        assertTrue("warning 应点名类型 WmsMoveTool，实际：$warning", warning!!.contains("WmsMoveTool"))
        assertTrue(
            "warning 应点名父类 AbstractWmsInventoryQty，实际：$warning",
            warning.contains("AbstractWmsInventoryQty"),
        )
        // UI-1203-04 合流后语义：**条件不许消失**。嵌入列元数据不可得时，路径按叶子属性推断出列名
        // 渲染（`moveTool.boxNo` → `box_no`），并把不确定性放进上面的 warning —— 所以这里要求
        // 「条件在」，而不是「条件被删」。若哪天推断不出来，也必须保留原路径文本，二者取其一。
        assertTrue(
            "断链形态下条件不得消失：应渲染 inv.box_no 或保留原路径 moveTool.boxNo，实际：${result.sql}",
            result.sql.contains("inv.box_no") || result.sql.contains("moveTool.boxNo"),
        )
        assertTrue(
            "断链形态下条件不得消失：应渲染 inv.base_qty 或保留原路径 qty.baseQty，实际：${result.sql}",
            result.sql.contains("inv.base_qty") || result.sql.contains("qty.baseQty"),
        )
    }

    // ==================================================================
    // 第 3 格（T-EmbeddedShellParentUnresolved）：类型在、父类不可解析
    // ==================================================================

    /**
     * 断点与第 2 格**不同**：`WmsMoveTool` 类型本身解析得出（`@Embeddable` 空壳的源文件在工程里），
     * 断的是它自己的 `@MappedSuperclass` 父类（该文件真的不落盘）。
     *
     * 第 2 格覆盖「字段类型整个不在 ⇒ `field.type.resolve() == null`」这一档；本格覆盖
     * 「类型在、但空壳类展平出 0 字段」那一档 —— 两者在 `flattenTrace` 里走不同分支，降级文本也
     * 分别点名「字段类型」与「父类」。产品侧早已正确（4 列 + 点名父类 + warning），本格是防回退的
     * 护栏：父链重试逻辑一旦退化成静默，这一格必须红。
     *
     * 口径按 UI-1203-04 合流后语义：条件**不得消失**，渲染成 `inv.box_no` 或保留原路径
     * `moveTool.boxNo` 二者取其一即可（`NamingGuess` 分支只渲染列名、不删条件）。
     */
    fun test3_父类不可解析但类型在_4列且降级点名父类() {
        stage(includeMoveToolType = true, includeMoveToolParent = false, includeQtyParent = false)

        JpaEntityResolver.clearCache()
        val table = JpaEntityResolver().resolve(entityClass())
        assertEquals(
            "空壳类型在、父类不在时仍按降级单列产出 4 列，实际：${columnNames(table)}",
            DEGRADED_COLUMNS,
            columnNames(table),
        )

        val hint = table.degradations.joinToString(" | ")
        assertTrue("降级必须留痕（degradations 非空），实际：$hint", table.degradations.isNotEmpty())
        assertTrue(
            "降级说明应点名父类 AbstractWmsMoveTool（父链断在父类这一档），实际：$hint",
            table.degradations.any { it.contains("AbstractWmsMoveTool") },
        )
        assertTrue(
            "降级说明应点名父类 AbstractWmsInventoryQty（父链断在父类这一档），实际：$hint",
            table.degradations.any { it.contains("AbstractWmsInventoryQty") },
        )

        val result = previewOf()
        val warning = result.warning
        assertNotNull("断链形态预览应带 warning（面板可见），实际 sql=${result.sql}", warning)
        assertTrue(
            "warning 应点名父类 AbstractWmsMoveTool，实际：$warning",
            warning!!.contains("AbstractWmsMoveTool"),
        )
        assertTrue(
            "断链形态下条件不得消失：应渲染 inv.box_no 或保留原路径 moveTool.boxNo，实际：${result.sql}",
            result.sql.contains("inv.box_no") || result.sql.contains("moveTool.boxNo"),
        )
    }

    // ==================================================================
    // 共用断言 / 夹具装置
    // ==================================================================

    private fun columnNames(table: TableInfo): List<String> = table.columns.map { it.columnName }

    /**
     * 落一整套夹具到**一个真源根**。
     *
     * 三个开关只控制「哪些文件真的落盘」——不落 = 该类在工程与 classpath 里都不存在（真断链，
     * 不是非源根伪影）：
     *  - [includeMoveToolType] false → `WmsMoveTool` 不存在 ⇒ `moveTool` 字段类型解析不出；
     *  - [includeMoveToolParent] false → `AbstractWmsMoveTool` 不存在（与上一项独立，便于单独定位）；
     *  - [includeQtyParent] false → `AbstractWmsInventoryQty` 不存在 ⇒ 空壳 `WmsInventoryQty` 父链断。
     */
    private fun stage(
        includeMoveToolType: Boolean,
        includeMoveToolParent: Boolean,
        includeQtyParent: Boolean,
    ) {
        val root = Files.createTempDirectory("shell-parent-").toFile().also { dirs += it }
        if (includeMoveToolParent) write(root, PKG_BASE, "AbstractWmsMoveTool", ABSTRACT_MOVE_TOOL)
        if (includeQtyParent) write(root, PKG_BASE, "AbstractWmsInventoryQty", ABSTRACT_QTY)
        if (includeMoveToolType) write(root, PKG_BASE, "WmsMoveTool", SHELL_MOVE_TOOL)
        write(root, PKG_BASE, "WmsInventoryQty", SHELL_QTY)
        write(root, PKG_BASE, "AbstractWmsInventory", ABSTRACT_INVENTORY)
        write(root, PKG_ENTITY, ENTITY_SIMPLE_NAME, INVENTORY)
        write(root, PKG_DAO, "WmsInventoryPlusManager", CALL_SITE)
        // 注册成**真源根**：同包简单名类型引用才解析得出来（类 KDoc「夹具纪律」）
        val rootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)
            ?: error("临时源根应可刷新：${root.absolutePath}")
        PsiTestUtil.addSourceRoot(myModule, rootVf)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** 在源根下落一个带 `package` 声明的 Java 文件。 */
    private fun write(root: File, pkg: String, simpleName: String, body: String) {
        val file = File(root, "${pkg.replace('.', '/')}/$simpleName.java")
        file.parentFile.mkdirs()
        file.writeText(body.trimIndent())
    }

    private fun entityClass(): PsiClass =
        JavaPsiFacade.getInstance(project).findClass(ENTITY_FQN, GlobalSearchScope.allScope(project))
            ?: error("夹具实体 $ENTITY_FQN 应可解析")

    /** 调用点方法 `findInvByBoxNo` 内的 `createQuery(...)` → `previewHql` 全链（面板侧读数）。 */
    private fun previewOf(): PreviewResult {
        val dao = JavaPsiFacade.getInstance(project)
            .findClass("$PKG_DAO.WmsInventoryPlusManager", GlobalSearchScope.allScope(project))
            ?: error("夹具调用点应可解析")
        val call = PsiTreeUtil.collectElementsOfType(dao, PsiMethodCallExpression::class.java).firstOrNull {
            it.methodExpression.referenceName == "createQuery" &&
                PsiTreeUtil.getParentOfType(it, PsiMethod::class.java)?.name == "findInvByBoxNo"
        }
        assertNotNull("夹具方法 findInvByBoxNo 内应有 createQuery 调用", call)
        val result = ReadAction.compute<PreviewResult?, RuntimeException> { service.previewHql(call!!) }
        assertNotNull("HQL 调用点应可预览", result)
        return result!!
    }

    companion object {
        /**
         * **类加载即**放行测试沙盒插件目录的 VFS 根访问。
         *
         * 必须早于工程创建：初始扫描在 `setUp()` 里建工程时就已排上，等到 `setUp()` 末尾再放行已经
         * 晚了——扫描任务早已判失败（见 [allowSandboxPluginRoot] 的证据）。
         */
        init {
            allowSandboxPluginRoot()
        }

        private const val PKG_BASE = "com.vtradex.wms.basemodel.entity.inventory"
        private const val PKG_ENTITY = "com.vtradex.wms.model.entity.inventory"
        private const val PKG_DAO = "com.vtradex.wms.dao"
        private const val ENTITY_SIMPLE_NAME = "WmsInventory"
        private const val ENTITY_FQN = "$PKG_ENTITY.$ENTITY_SIMPLE_NAME"

        /** 展平成功形态的列清单（与 master 逐字一致）。 */
        private val SIX_COLUMNS = listOf("id", "warehouse_id", "box_no", "pallet_no", "base_qty", "pack_qty")

        /** 降级单列形态的列清单（与 master 逐字一致）。 */
        private val DEGRADED_COLUMNS = listOf("id", "warehouse_id", "move_tool", "qty")

        private const val ABSTRACT_MOVE_TOOL = """
package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

@MappedSuperclass
public abstract class AbstractWmsMoveTool {

    @Column
    protected String boxNo;

    @Column
    protected String palletNo;
}
"""

        private const val ABSTRACT_QTY = """
package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

@MappedSuperclass
public abstract class AbstractWmsInventoryQty {

    @Column
    protected java.math.BigDecimal baseQty;

    @Column
    protected java.math.BigDecimal packQty;
}
"""

        /** 报障原文形态：`@Embeddable` 空壳具体类，0 字段，字段全在父类。 */
        private const val SHELL_MOVE_TOOL = """
package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Embeddable;

@Embeddable
public class WmsMoveTool extends AbstractWmsMoveTool {
}
"""

        private const val SHELL_QTY = """
package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Embeddable;

@Embeddable
public class WmsInventoryQty extends AbstractWmsInventoryQty {
}
"""

        private const val ABSTRACT_INVENTORY = """
package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

@MappedSuperclass
@Access(AccessType.FIELD)
public abstract class AbstractWmsInventory {

    @Id
    protected Long id;

    @Column
    protected Long warehouseId;

    @Embedded
    protected WmsMoveTool moveTool;

    @Embedded
    protected WmsInventoryQty qty;
}
"""

        private const val INVENTORY = """
package com.vtradex.wms.model.entity.inventory;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "WMS_INVENTORY")
public class WmsInventory extends com.vtradex.wms.basemodel.entity.inventory.AbstractWmsInventory {
}
"""

        /** 报障原文 HQL（`inv.moveTool.boxNo` / `inv.qty.baseQty` 两条嵌入路径条件）。 */
        private const val CALL_SITE = """
package com.vtradex.wms.dao;

public class WmsInventoryPlusManager {

    private EntityManager em;

    public java.util.List<?> findInvByBoxNo(String boxNo, Long warehouseId) {
        String hql = "FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo " +
                "AND inv.qty.baseQty > 0 AND inv.warehouseId = :warehouseId";
        return em.createQuery(hql)
                .setParameter("boxNo", boxNo)
                .setParameter("warehouseId", warehouseId)
                .getResultList();
    }

    interface EntityManager {
        Query createQuery(String ql);
    }

    interface Query {
        Query setParameter(String name, Object value);
        java.util.List getResultList();
    }
}
"""
    }
}

/** 放行用的 disposable：活到测试 JVM 结束（平台关闭时一并清，测试不需要显式释放）。 */
private val sandboxRootAccessDisposable: Disposable = Disposable { }

/** 已经放行过的根（[allowSandboxPluginRoot] 幂等；`setUp()` 每格都会调一次）。 */
private var sandboxRootsAllowed = false

/**
 * 放行**测试沙盒插件目录**的 VFS 根访问（冷沙箱必做，否则本类整套用例挂在 `Indexing timeout`）。
 *
 * 实测（本工作树首跑，2026-12-03）：`PsiTestUtil.addSourceRoot` 内部的
 * `IndexingTestUtil.waitUntilIndexesAreReady` 等到约 600 秒后抛 `AssertionError: Indexing timeout`，
 * 平台日志（`.intellijPlatform/sandbox/<plugin>/<IU-version>/log-test/idea.log`）里的真因是：
 * ```
 * INFO  - UnindexedFilesScannerExecutor - Task interrupted: ScheduledScanningTask
 * Caused by: VfsRootAccessNotAllowedError: File accessed outside allowed roots:
 *   .../.intellijPlatform/sandbox/<plugin>/<IU-version>/plugins-test/<plugin>/lib/<plugin>.jar
 *   at com.intellij.javaee.ExternalResourcesRootsProvider.getAdditionalRootsToIndex
 * ```
 * 即**初始扫描**在收集索引根时读到了沙盒 `plugins-test` 下的插件 jar，被测试态 VFS 根白名单拦下 →
 * 扫描任务判失败 → 索引永不 ready → 此后任何 `waitUntilIndexesAreReady` 都超时。主仓不暴露此问题
 * 只因索引是热的（不需要扫描），与产品代码无关；**不去改产品代码绕它**。
 *
 * 放行面取两处，覆盖路径口径变化：
 *  - [PathManager.getPluginsPath]（测试态即 `.../plugins-test`）；
 *  - 从 `user.dir` 上溯找到的 `.intellijPlatform/sandbox`（`PathManager` 未就绪或口径变化时的兜底）。
 *
 * 放行只解「访问许可」，不改变索引面（索引根由平台 provider 决定），故不放大扫描量。
 *
 * 可见性 `internal`（2026-12-07）：同模块其它 heavy 用例（`WrapperRealWorldDemoPreviewTest`）
 * 同样直接 `extends HeavyPlatformTestCase`，冷沙箱下会踩**同一个**坑——放行必须共用同一份实现，
 * 不能各写一份（两份白名单口径迟早漂开，其中一份失效时症状还是「索引超时」，仍要回读日志才发现）。
 */
internal fun allowSandboxPluginRoot() {
    if (sandboxRootsAllowed) return
    val roots = buildList {
        runCatching { PathManager.getPluginsPath() }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
        var dir: File? = runCatching { File(System.getProperty("user.dir") ?: ".").absoluteFile }.getOrNull()
        while (dir != null) {
            File(dir, ".intellijPlatform/sandbox").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
            dir = dir.parentFile
        }
    }
    if (roots.isEmpty()) return
    runCatching { VfsRootAccess.allowRootAccess(sandboxRootAccessDisposable, *roots.toTypedArray()) }
        .onSuccess {
            sandboxRootsAllowed = true
            println("[EmbeddedShellParent] allowRootAccess=${roots.joinToString(", ")}")
        }
        .onFailure { println("[EmbeddedShellParent] allowRootAccess 失败（冷沙箱索引可能超时）：$it") }
}
