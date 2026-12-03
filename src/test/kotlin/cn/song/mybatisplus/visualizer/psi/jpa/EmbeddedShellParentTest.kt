package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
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
 * UI-1203-03 / T-EmbeddedShellParent 四格护栏（册 §六）：**空壳 `@Embeddable` + 字段全在其
 * `@MappedSuperclass` 父类**时，嵌入列展平与断链可见性。
 *
 * 缺陷背景（9109ee394 修复前）：空壳嵌入类的父链解析不出 ⇒ 整组展开列消失，被降级成单列
 * `move_tool` / `qty`，而 `TableInfo.degradations` / `PreviewResult.warning` 全空——用户无感。
 *
 * 四格：
 *  1. 空壳嵌入类 + 父类在工程内（同一模块源根）→ 6 列齐全；
 *  2. 空壳嵌入类 + 父类在**另一个模块**（`lib-module` 独立模块 + 依赖，模拟跨模块）→ 6 列；
 *  3. 父类不可解析（父类文件完全不落工程）→ 仍 4 列，**但** `warning`/`degradations` 非空且点名父类；
 *  4. 回归：字段**直写**在嵌入类上（无父链）→ 6 列且 `warning == null`（证明降级提示只对断链发声）。
 *
 * 判据双轨：`TableInfo` 级（列清单 + degradations，元数据层事实源）与 `previewHql` 全链
 * （`PreviewResult.sql` + `warning`，面板可见性）。两条都钉，避免「解析对了但面板没提示」。
 *
 * **夹具纪律**（UI-1203-03 探针实测教训）：必须把目录注册成**源根**（`PsiTestUtil.addSourceRoot`），
 * 包目录与声明包才对齐、同包类型引用才解析得出来。只靠 `myFixture.addFileToProject` 把文件塞进
 * `src/main/java/...` 这类**非源根子目录**时，类能按全限定名 `findClass` 到，但 `extends`/字段类型的
 * 同包简单名引用一律解析为 null——那是夹具伪影（实测：同一批文件在源根下 6 列、在子目录下 4 列），
 * 不是产品缺陷。Heavy 桶：每格独立工程 + 独立临时源根，避免源根跨格泄漏。
 */
class EmbeddedShellParentTest : HeavyPlatformTestCase() {

    private val dirs = mutableListOf<File>()
    private val roots = mutableMapOf<Module, VirtualFile>()
    private lateinit var service: SqlPreviewService

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
        service = project.getService(SqlPreviewService::class.java) ?: SqlPreviewService(project)
    }

    override fun tearDown() {
        try {
            PluginSettingsTestSupport.resetToFactoryDefaults()
            JpaEntityResolver.clearCache()
            HibernateNamingConfigProbe.clearCacheForTest()
            roots.clear()
            dirs.forEach { it.deleteRecursively() }
            dirs.clear()
        } finally {
            super.tearDown()
        }
    }

    // ==================================================================
    // 四格
    // ==================================================================

    /** 第 1 格：空壳嵌入类 + 父类在工程内（同一模块源根）→ 6 列齐全。 */
    fun test1_空壳嵌入类_父类在工程内_6列齐全() {
        stage(myModule, includeParents = true, directFields = false)
        assertSixColumns("格1")
    }

    /** 第 2 格：空壳嵌入类 + 父类在另一个模块（`lib-module` + 依赖）→ 6 列齐全。 */
    fun test2_空壳嵌入类_父类在另一模块_6列齐全() {
        val lib = newLibModule("lib-module")
        stage(lib, includeParents = true, directFields = false, entityInLib = false)
        ModuleRootModificationUtil.addDependency(myModule, lib)
        ready()
        assertSixColumns("格2")
    }

    /** 第 3 格：父类不可解析 → 4 列 + 可见降级（点名父类）。 */
    fun test3_父类不可解析_仍4列但可见降级() {
        stage(myModule, includeParents = false, directFields = false)

        JpaEntityResolver.clearCache()
        val table = JpaEntityResolver().resolve(entityClass())
        assertEquals(
            "断链形态仍应产出 4 列（id/warehouse_id + 两个降级单列），实际：${columnNames(table)}",
            listOf("id", "warehouse_id", "move_tool", "qty"),
            columnNames(table),
        )
        assertTrue(
            "父链断必须留痕（degradations 非空），实际：${table.degradations}",
            table.degradations.isNotEmpty(),
        )
        assertTrue(
            "降级说明应点名父类 AbstractWmsMoveTool，实际：${table.degradations}",
            table.degradations.any { it.contains("AbstractWmsMoveTool") },
        )
        assertTrue(
            "降级说明应点名父类 AbstractWmsInventoryQty，实际：${table.degradations}",
            table.degradations.any { it.contains("AbstractWmsInventoryQty") },
        )

        val result = previewOf()
        val warning = result.warning
        assertNotNull("断链形态预览应带 warning（面板可见），实际 sql=${result.sql}", warning)
        assertTrue(
            "warning 应点名父类 AbstractWmsMoveTool，实际：$warning",
            warning!!.contains("AbstractWmsMoveTool"),
        )
        assertFalse("父类字段不可得，不应凭空出现 box_no，实际：${result.sql}", result.sql.contains("box_no"))
    }

    /** 第 4 格：回归——字段直写在嵌入类上（无父链）→ 6 列且 `warning == null`。 */
    fun test4_字段直写在嵌入类上_6列且不误报() {
        stage(myModule, includeParents = false, directFields = true)

        JpaEntityResolver.clearCache()
        val table = JpaEntityResolver().resolve(entityClass())
        assertTrue(
            "字段直写形态必须留痕为空（只对断链发声），实际：${table.degradations}",
            table.degradations.isEmpty(),
        )
        assertEquals("字段直写形态应 6 列，实际：${columnNames(table)}", SIX_COLUMNS, columnNames(table))
        val result = previewOf()
        assertNull("字段直写形态不应有 warning（降级提示噪音化），实际：${result.warning}", result.warning)
    }

    // ==================================================================
    // 共用断言
    // ==================================================================

    private fun assertSixColumns(label: String) {
        JpaEntityResolver.clearCache()
        val table = JpaEntityResolver().resolve(entityClass())
        assertEquals("[$label] 展平后应 6 列，实际：${columnNames(table)}", SIX_COLUMNS, columnNames(table))
        assertTrue("[$label] 链完整时不应有降级，实际：${table.degradations}", table.degradations.isEmpty())

        val result = previewOf()
        assertTrue("[$label] SELECT 应含展开列 box_no，实际：${result.sql}", result.sql.contains("box_no"))
        assertTrue("[$label] SELECT 应含展开列 pallet_no，实际：${result.sql}", result.sql.contains("pallet_no"))
        assertTrue("[$label] SELECT 应含展开列 base_qty，实际：${result.sql}", result.sql.contains("base_qty"))
        assertTrue("[$label] SELECT 应含展开列 pack_qty，实际：${result.sql}", result.sql.contains("pack_qty"))
        assertFalse("[$label] SELECT 不应残留降级单列 move_tool，实际：${result.sql}", result.sql.contains("move_tool"))
        assertNull("[$label] 链完整时不应有 warning，实际：${result.warning}", result.warning)
    }

    private fun columnNames(table: TableInfo): List<String> = table.columns.map { it.columnName }

    // ==================================================================
    // 夹具装置
    // ==================================================================

    /**
     * 落一整套夹具到 [module] 的源根。
     *
     * @param includeParents 是否落 `@MappedSuperclass` 父类（false = 断链形态）
     * @param directFields   嵌入类是否**直写**字段（true = 第 4 格回归形态，无父链）
     * @param entityInLib    false 时实体与调用点落宿主模块（第 2 格跨模块形态）；true 时全在 [module]
     */
    private fun stage(
        module: Module,
        includeParents: Boolean,
        directFields: Boolean,
        entityInLib: Boolean = true,
    ) {
        val embedPkg = PKG_BASE
        if (includeParents) {
            write(module, "$embedPkg.AbstractWmsMoveTool", ABSTRACT_MOVE_TOOL)
            write(module, "$embedPkg.AbstractWmsInventoryQty", ABSTRACT_QTY)
        }
        write(module, "$embedPkg.WmsMoveTool", if (directFields) DIRECT_MOVE_TOOL else SHELL_MOVE_TOOL)
        write(module, "$embedPkg.WmsInventoryQty", if (directFields) DIRECT_QTY else SHELL_QTY)
        write(module, "$embedPkg.AbstractWmsInventory", ABSTRACT_INVENTORY)
        val entityModule = if (entityInLib) module else myModule
        write(entityModule, "$PKG_ENTITY.WmsInventory", INVENTORY)
        write(entityModule, "$PKG_DAO.WmsInventoryPlusManager", CALL_SITE)
        ready()
    }

    /** 在 [module] 的源根下落一个带 `package` 声明的 Java 文件，返回其 PSI 类。 */
    private fun write(module: Module, fqn: String, body: String): PsiClass {
        val root = rootFor(module)
        val pkg = fqn.substringBeforeLast('.')
        val simple = fqn.substringAfterLast('.')
        val file = com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(
            project,
            com.intellij.openapi.util.Computable {
                val vf = VfsUtil.createDirectoryIfMissing(root, pkg.replace('.', '/'))!!
                    .createChildData(this, "$simple.java")
                VfsUtil.saveText(vf, body.trimIndent())
                com.intellij.psi.PsiManager.getInstance(project).findFile(vf)!!
            },
        )
        return (file as com.intellij.psi.PsiJavaFile).classes.single()
    }

    /** 模块源根（首次调用时创建临时目录并注册为源根）。 */
    private fun rootFor(module: Module): VirtualFile = roots.getOrPut(module) {
        val dir = Files.createTempDirectory("shell-parent-").toFile().also { dirs += it }
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(dir)!!.also { PsiTestUtil.addSourceRoot(module, it) }
    }

    private fun newLibModule(name: String): Module {
        val moduleFile = File(Files.createTempDirectory("$name-").toFile(), "$name.iml")
        return WriteAction.compute<Module, RuntimeException> {
            ModuleManager.getInstance(project).newModule(moduleFile.absolutePath, "JAVA_MODULE")
        }
    }

    private fun ready() = IndexingTestUtil.waitUntilIndexesAreReady(project)

    private fun entityClass(): PsiClass =
        JavaPsiFacade.getInstance(project).findClass("$PKG_ENTITY.WmsInventory", GlobalSearchScope.allScope(project))
            ?: error("夹具实体应可解析")

    /** 调用点方法 `findInvByBoxNo` 内的 `createQuery(...)` → `previewHql` 全链。 */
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
        private val SIX_COLUMNS = listOf("id", "warehouse_id", "box_no", "pallet_no", "base_qty", "pack_qty")
        private const val PKG_BASE = "com.vtradex.wms.basemodel.entity.inventory"
        private const val PKG_ENTITY = "com.vtradex.wms.model.entity.inventory"
        private const val PKG_DAO = "com.vtradex.wms.dao"

        private const val ABSTRACT_MOVE_TOOL = """package com.vtradex.wms.basemodel.entity.inventory;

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

        private const val SHELL_MOVE_TOOL = """package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Embeddable;

@Embeddable
public class WmsMoveTool extends AbstractWmsMoveTool {
}
"""

        private const val ABSTRACT_QTY = """package com.vtradex.wms.basemodel.entity.inventory;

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

        private const val SHELL_QTY = """package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Embeddable;

@Embeddable
public class WmsInventoryQty extends AbstractWmsInventoryQty {
}
"""

        /** 第 4 格：字段直写（无父链）的嵌入类。 */
        private const val DIRECT_MOVE_TOOL = """package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public class WmsMoveTool {

    @Column
    protected String boxNo;

    @Column
    protected String palletNo;
}
"""

        private const val DIRECT_QTY = """package com.vtradex.wms.basemodel.entity.inventory;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public class WmsInventoryQty {

    @Column
    protected java.math.BigDecimal baseQty;

    @Column
    protected java.math.BigDecimal packQty;
}
"""

        private const val ABSTRACT_INVENTORY = """package com.vtradex.wms.basemodel.entity.inventory;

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

        private const val INVENTORY = """package com.vtradex.wms.model.entity.inventory;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "WMS_INVENTORY")
public class WmsInventory extends com.vtradex.wms.basemodel.entity.inventory.AbstractWmsInventory {
}
"""

        private const val CALL_SITE = """package com.vtradex.wms.dao;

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
