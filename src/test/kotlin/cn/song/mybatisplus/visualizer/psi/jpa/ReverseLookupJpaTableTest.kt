package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.psi.EntityClassFinder
import cn.song.mybatisplus.visualizer.psi.EntityResolver
import cn.song.mybatisplus.visualizer.reverse.JavaCodeGenerator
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
 * UI-1203-01（T-ReverseLookupJpaTable）S1 + S2：**表名反查**的两个缺陷格与判据。
 *
 * ## 缺陷与修法（一一对应下面的用例）
 *
 * | 缺陷 | 位置 | 修法 | 格 |
 * |---|---|---|---|
 * | A：全大写表名拆不出候选类名（`WMS_INVENTORY` → `WMSINVENTORY`） | `JavaCodeGenerator.entityClassName` | S1：段内无小写先 `lowercase()` 再首字母大写 | [test1_...]，[test2_...] |
 * | B：MP 侧表名只认 `@TableName`，不读 JPA `@Table`、不沿父类链 | `EntityResolver.resolveInternal` | S2：`@TableName` > JPA `@Table`（沿链）> 推断 | [test3_...]～[test6_...]，[test7_...] |
 *
 * 为什么是 Heavy：反查链路（[EntityClassFinder.find]）走的是 `PsiShortNamesCache` /
 * `JavaAnnotationIndex` 与项目级缓存，Light 沙盒下这些索引对夹具文件「不给结果」，用例会退化成
 * 全项目推断而**空绿**（`TableNameAnnotations` 类 KDoc 已记这条实证）。第 5 格还要挂真 jar
 * （[JpaJarFixture]），只能在 Heavy 沙盒里挂库根。
 *
 * ## 每格的判别性断言（反向验证时红哪几条）
 *
 * 反查命中可能是三条路之一：候选类名快路径（吃 `EntityResolver.resolve`）、注解索引（吃
 * `TableNameAnnotations`，MP/JPA 都认，**与本次改动无关**）、全项目推断回补（吃推断表名，
 * **与本次改动无关**且用例态下同步执行）。所以只看「`find` 非空」分不出有没有修好，
 * 每格都配一条**只有本次改动才能满足**的断言，并在反向验证清单里点名：
 *
 *  - 第 1 格：[JavaCodeGenerator.entityClassName] / `candidateClassNames` 的折叠读数是 S1 的唯一
 *    直接读数（`find` 侧被推断回补兜住，故不作为 S1 的判别性断言——这一点在回执里写明）；
 *  - 第 3 格：[EntityResolver.resolve] 的表名（注解索引也能 find 到，故 find 侧不算判别性）；
 *  - 第 4/5 格：`resolve` 的表名 **+** `find` 结果里必须有**空壳子类**（只读本类时它落到推断值，
 *    必然被表名校验拒掉）——这条把「沿链」单独钉住；
 *  - 第 6 格：优先级（`@TableName` 胜）。它**必须一直绿**，红了说明有人把 `@Table` 提到前面。
 */
class ReverseLookupJpaTableTest : HeavyPlatformTestCase() {

    /** 夹具 jar（第 5 格才用得着；缺件时该格显式绿跳并落 SKIP 读数）。 */
    private var jarAttached: Boolean = false

    override fun setUp() {
        super.setUp()
        // O-97 治理：进态恢复出厂默认（表名推断策略 = SNAKE，本类的推断期望值都基于它）
        PluginSettingsTestSupport.resetToFactoryDefaults()
        EntityResolver.clearCache()
        EntityClassFinder.clearReverseLookupCache(project)
        val jar = JpaJarFixture.locate()
        if (jar != null) {
            attachJar(jar)
            jarAttached = true
        }
    }

    override fun tearDown() {
        try {
            EntityResolver.clearCache()
            EntityClassFinder.clearReverseLookupCache(project)
            PluginSettingsTestSupport.resetToFactoryDefaults()
        } finally {
            super.tearDown()
        }
    }

    // ==================================================================
    // 第 1 格（S1）：全大写表名 + 类名约定实体（MP）——候选类名必须折得出驼峰
    // ==================================================================

    /**
     * 缺陷 A 的直接读数：`WMS_INVENTORY` 派生出的候选类名必须是 `WmsInventory`（不是
     * `WMSINVENTORY`），并且 `find` 的两种大小写形态给同一结果集。
     *
     * 判别性断言是**候选类名/类名推导**那两条：撤掉 S1 的段内折小写，它们立刻红。
     * `find` 侧不判别（当前 HEAD 的「全项目推断回补」按小写表名建索引，会把大写查询一起兜住；
     * 真机上这条回补是**异步**的，所以用户侧仍表现为「大写查不到」——计划册 §一 的实测读数）。
     */
    fun test1_全大写表名_候选类名折成驼峰且两形态同集() {
        addSources(
            "src/main/java/cn/song/revlookup/mp/WmsInventory.java" to """
                package cn.song.revlookup.mp;

                /** 第 1 格夹具：MP 命名约定实体（无任何注解），推断表名 = wms_inventory。 */
                public class WmsInventory {
                    private Long id;
                    private String name;
                }
            """,
        )

        // —— S1 的唯一直接读数（撤掉段内折小写即红）——
        assertEquals(
            "S1：全大写表名必须折成驼峰类名（实际：${JavaCodeGenerator.entityClassName("WMS_INVENTORY")}）",
            "WmsInventory",
            JavaCodeGenerator.entityClassName("WMS_INVENTORY"),
        )
        val candidates = EntityClassFinder(project).candidateClassNames("WMS_INVENTORY")
        println("[RevJpa][1] candidateClassNames(WMS_INVENTORY)=$candidates")
        assertTrue(
            "S1：候选类名必须含 WmsInventory（实际：$candidates）",
            candidates.contains("WmsInventory"),
        )
        assertTrue(
            "S1：候选类名必须含去首段的 Inventory（实际：$candidates）",
            candidates.contains("Inventory"),
        )
        assertFalse(
            "S1：不得再出现全大写段原样拼接的旧候选 WMSINVENTORY（实际：$candidates）",
            candidates.contains("WMSINVENTORY"),
        )

        // —— 端到端：两种大小写形态同一结果集 ——
        val upper = findFqns("WMS_INVENTORY")
        val lower = findFqns("wms_inventory")
        println("[RevJpa][1] find(WMS_INVENTORY)=$upper find(wms_inventory)=$lower")
        assertTrue(
            "大写表名应能反查到实体（实际：$upper）",
            upper.contains(MP_INVENTORY),
        )
        assertEquals("大小写两形态结果集必须相同", lower, upper)
    }

    // ==================================================================
    // 第 2 格（S1）：混合大小写 / 驼峰段表名——大小写不制造分歧
    // ==================================================================

    /**
     * 混合大小写表名（`Wms_Inv`）与三种大小写形态查同一实体；另钉 D2 的「段内含小写保持原样」
     * （`wmsInventory` 段不得被折成 `Wmsinventory`）。
     *
     * 本格**不**吃 S1（`Wms`/`Inv` 段都含小写，折叠规则对它们无操作），所以反向验证时它应当
     * 一直绿——它的作用是钉住「比较侧不分大小写」（`EntityClassFinder:322`，本次刻意不动）。
     */
    fun test2_混合大小写表名_结果不因大小写分歧() {
        addSources(
            "src/main/java/cn/song/revlookup/mp/WmsInv.java" to """
                package cn.song.revlookup.mp;

                /** 第 2 格夹具：MP 命名约定实体，推断表名 = wms_inv。 */
                public class WmsInv {
                    private Long id;
                }
            """,
        )

        // D2：段内含小写 → 原样保留（不得产出 Wmsinventory）
        assertEquals(
            "驼峰表名的单段必须原样保留",
            "WmsInventory",
            JavaCodeGenerator.entityClassName("wmsInventory"),
        )
        assertEquals(
            "混合大小写段各自首字母大写",
            "WmsInv",
            JavaCodeGenerator.entityClassName("Wms_Inv"),
        )

        val lower = findFqns("wms_inv")
        val mixed = findFqns("Wms_Inv")
        val upper = findFqns("WMS_INV")
        println("[RevJpa][2] wms_inv=$lower Wms_Inv=$mixed WMS_INV=$upper")
        assertTrue("小写形态应命中（实际：$lower）", lower.contains(MP_INV))
        assertEquals("混合大小写形态必须与小写形态同集", lower, mixed)
        assertEquals("全大写形态必须与小写形态同集", lower, upper)
    }

    // ==================================================================
    // 第 3 格（S2）：JPA `@Table` 在类自身、表名 ≠ 类名推断值
    // ==================================================================

    /**
     * `@Table(name = "b_wms_sku")` 配 `WmsSku`（推断值 `wms_sku`）——表名必须取注解值。
     *
     * 判别性断言是 `resolve(...).tableName`：撤掉 S2 的 `@Table` 读取就落回 `wms_sku`。
     * （`find` 侧本格**不**判别：`b_wms_sku` 这个表名会被平台注解索引直接索引到——那条路
     * 早于本券就认 JPA `@Table`，属于既有的跨 ORM 覆盖。）
     */
    fun test3_JPA_Table在类自身_表名取注解值() {
        addSources(
            "src/main/java/cn/song/revlookup/jpa/WmsSku.java" to """
                package cn.song.revlookup.jpa;

                /** 第 3 格夹具：表名与类名推断值不一致，只能靠 @Table 说明。
                 *  （与 jar 内 cn.song.jarlib.entity.WmsSku 同名不同包，断言一律按全限定名） */
                @jakarta.persistence.Entity
                @jakarta.persistence.Table(name = "b_wms_sku")
                public class WmsSku {
                    @jakarta.persistence.Id
                    private Long id;
                }
            """,
        )

        val clazz = findClass(FQN_SKU)
        assertEquals(
            "S2：JPA @Table 在类自身时表名应取注解值（实际：${resolveTable(clazz)}）",
            "b_wms_sku",
            resolveTable(clazz),
        )
        val found = findFqns("b_wms_sku")
        println("[RevJpa][3] find(b_wms_sku)=$found")
        assertTrue("@Table 表名应能反查到该实体（实际：$found）", found.contains(FQN_SKU))
    }

    // ==================================================================
    // 第 4 格（S2 + 沿链）：`@Table` 在父类、子类是空壳（源码态）
    // ==================================================================

    /**
     * 空壳子类 `WmsInv extends RevInvBase`，`@Table(name = "t_wms_inv")` 在**父类**——
     * 子类表名必须沿链读到 `t_wms_inv`（自身没有注解，只读本类会落回 `wms_inv`）。
     *
     * 判别性断言两条：
     *  1. `resolve(子类).tableName == "t_wms_inv"`（撤掉 S2 或撤掉沿链都红）；
     *  2. `find("t_wms_inv")` 的结果里必须有**子类**（父类名称 `RevInvBase` 不是
     *     `t_wms_inv` 的候选类名，能出现是靠注解索引；子类只有沿链读对表名才会被快路径接受）。
     */
    fun test4_JPA_Table在父类_空壳子类沿链取表名() {
        addSources(
            "src/main/java/cn/song/revlookup/jpa/base/RevInvBase.java" to """
                package cn.song.revlookup.jpa.base;

                /** 第 4 格夹具父类：类级注解（含表名）只写在父类上。 */
                @jakarta.persistence.Entity
                @jakarta.persistence.Table(name = "t_wms_inv")
                public abstract class RevInvBase {
                    @jakarta.persistence.Id
                    private Long id;
                }
            """,
            "src/main/java/cn/song/revlookup/jpa/WmsInv.java" to """
                package cn.song.revlookup.jpa;

                /** 第 4 格夹具子类：**空壳**（一行注解都没有），父类是 cn.song.revlookup.jpa.base.RevInvBase。 */
                public class WmsInv extends cn.song.revlookup.jpa.base.RevInvBase {
                }
            """,
        )

        val base = findClass(FQN_INV_BASE)
        val shell = findClass(FQN_INV_SHELL)
        println("[RevJpa][4] shell.superClass=${shell.superClass?.qualifiedName}")
        assertEquals("夹具有效性：子类父类应是源码态 RevInvBase", FQN_INV_BASE, shell.superClass?.qualifiedName)

        assertEquals(
            "S2：父类 @Table 的表名（实际：${resolveTable(base)}）",
            "t_wms_inv",
            resolveTable(base),
        )
        assertEquals(
            "S2+沿链：空壳子类应沿链取父类 @Table 的表名（实际：${resolveTable(shell)}）",
            "t_wms_inv",
            resolveTable(shell),
        )
        val found = findFqns("t_wms_inv")
        println("[RevJpa][4] find(t_wms_inv)=$found")
        // 只断言子类：`find` 在候选名快路径命中后**立即返回**，父类（`RevInvBase` 不是
        // `t_wms_inv` 的候选类名）不会出现在同一结果集里——它由注解索引单独覆盖，不是本格的判据。
        assertTrue("沿链命中：空壳子类必须出现在反查结果里（实际：$found）", found.contains(FQN_INV_SHELL))
    }

    // ==================================================================
    // 第 5 格（S2 + 沿链 + jar）：`@Table` 在**依赖 jar 里的父类**
    // ==================================================================

    /**
     * 源码空壳子类 `WmsInventory extends cn.song.jarlib.entity.WmsInventoryBaseEntity`，
     * 表名 `WMS_INVENTORY` 写在 **jar 内父类**的 `@Table` 上——这是客户原文形态（实体模型在共享
     * jar、业务侧只写空壳）。
     *
     * 读注解走的仍是 PSI（父类是二进制 PSI，`EntityClassMetaChain` → `findFlex` 在同一处读），
     * 本券**没有**引入 ASM 路径；两形态都要读得出来：
     *  - jar 内自身即空壳的 `cn.song.jarlib.entity.WmsInventory`（父类同 jar）；
     *  - 源码空壳 + jar 父类。
     *
     * 判别性断言是两条 `resolve(...).tableName`（撤掉 S2 或撤掉沿链即红）。`find` 侧只做
     * 「不退化」读数，并在末尾钉一条「重复调用零额外解析」（沿链读注解进反查热路径，必须靠
     * D254 的父类戳缓存兜住）。
     */
    fun test5_JPA_Table在jar里的父类_沿链取表名() {
        if (!jarAttached) {
            println("[RevJpa][5] SKIP 未找到夹具 jar（${JpaJarFixture.FILE_NAME}）——本格无法验 jar 态父类")
            return
        }
        addSources(
            "src/main/java/cn/song/revlookup/jpa/WmsInventory.java" to """
                package cn.song.revlookup.jpa;

                /** 第 5 格夹具：源码空壳子类，父类（含 @Table）在 demo jar 里。 */
                public class WmsInventory extends cn.song.jarlib.entity.WmsInventoryBaseEntity {
                }
            """,
        )

        val jarBase = findClass("cn.song.jarlib.entity.WmsInventoryBaseEntity")
        val jarShell = findClass("cn.song.jarlib.entity.WmsInventory")
        val srcShell = findClass("cn.song.revlookup.jpa.WmsInventory")
        println(
            "[RevJpa][5] jarBase.superClass=${jarBase.superClass?.qualifiedName} " +
                "jarShell.superClass=${jarShell.superClass?.qualifiedName} " +
                "srcShell.superClass=${srcShell.superClass?.qualifiedName}",
        )
        assertTrue(
            "夹具有效性：源码子类的父类必须来自 jar（路径含 .jar!，实际：${srcShell.superClass?.containingFile?.virtualFile?.path}）",
            srcShell.superClass?.containingFile?.virtualFile?.path?.contains(".jar!") == true,
        )

        assertEquals(
            "S2+jar：jar 内父类自身的 @Table 应读出（实际：${resolveTable(jarBase)}）",
            "WMS_INVENTORY",
            resolveTable(jarBase),
        )
        assertEquals(
            "S2+沿链+jar：jar 内空壳子类应沿链取父类 @Table（实际：${resolveTable(jarShell)}）",
            "WMS_INVENTORY",
            resolveTable(jarShell),
        )
        assertEquals(
            "S2+沿链+jar：源码空壳子类应沿链读 jar 父类的 @Table（实际：${resolveTable(srcShell)}）",
            "WMS_INVENTORY",
            resolveTable(srcShell),
        )

        val found = findFqns("WMS_INVENTORY")
        println("[RevJpa][5] find(WMS_INVENTORY)=$found")
        assertTrue("源码空壳子类应能反查到（实际：$found）", found.contains("cn.song.revlookup.jpa.WmsInventory"))

        // 风险 §六「沿链读注解进反查热路径」：重复解析必须命中缓存（不得每查一次都重走链）
        val before = EntityResolver.cacheSize()
        repeat(3) { resolveTable(srcShell) }
        val after = EntityResolver.cacheSize()
        println("[RevJpa][5] cacheSize $before → $after（重复 resolve 3 次）")
        assertEquals("重复 resolve 不得新增缓存条目（未命中即会重解析）", before, after)
    }

    // ==================================================================
    // 第 6 格（S2 优先级）：`@TableName` 与 `@Table` 并存且值冲突 → 取 `@TableName`
    // ==================================================================

    /**
     * 同一实体两种表名注解并存时取 MP 的 `@TableName`——这是本仓既有的「显式 MP 注解优先」
     * 口径（S2 只是在其下面**插一级**，不改既有顺序）。
     *
     * 本格必须**一直绿**：红了说明实现把 `@Table` 提到了 `@TableName` 前面（口径变更，不是修复）。
     */
    fun test6_TableName与Table并存_取TableName() {
        addSources(
            "src/main/java/cn/song/revlookup/jpa/WmsDual.java" to """
                package cn.song.revlookup.jpa;

                /** 第 6 格夹具：MP 与 JPA 表名注解并存，值故意不同。 */
                @com.baomidou.mybatisplus.annotation.TableName("mp_wms_dual")
                @jakarta.persistence.Table(name = "jpa_wms_dual")
                public class WmsDual {
                    @com.baomidou.mybatisplus.annotation.TableId
                    private Long id;
                }
            """,
        )

        val clazz = findClass(FQN_DUAL)
        assertEquals(
            "优先级：@TableName 必须胜过 @Table（实际：${resolveTable(clazz)}）",
            "mp_wms_dual",
            resolveTable(clazz),
        )
        val found = findFqns("mp_wms_dual")
        println("[RevJpa][6] find(mp_wms_dual)=$found")
        assertTrue("@TableName 表名应能反查到该实体（实际：$found）", found.contains(FQN_DUAL))
    }

    // ==================================================================
    // 第 7 格（S2 边界）：`@Table(name = SOME_CONST)` 非字面量 → 退回推断，不抛异常
    // ==================================================================

    /**
     * `@Table(name = WmsConst.SOME_TABLE)`（常量引用）取不到字面量——与 `@TableName(SOME_CONST)`
     * 的既有边界同形：**退回命名策略推断**（`wms_const`），且链上不得抛异常。
     *
     * 计划册 §五 第 7 格只要求「不抛异常」，故本格**不**去钉「常量值取不到」这个边界本身
     * （那是另一件事：要做就得全链解析常量，超出本券范围）。
     */
    fun test7_Table非字面量_退回命名策略推断不抛异常() {
        addSources(
            "src/main/java/cn/song/revlookup/jpa/WmsConst.java" to """
                package cn.song.revlookup.jpa;

                /** 第 7 格夹具：表名是常量引用（非字面量）。 */
                @jakarta.persistence.Entity
                @jakarta.persistence.Table(name = WmsConst.SOME_TABLE)
                public class WmsConst {

                    public static final String SOME_TABLE = "c_wms_const";

                    @jakarta.persistence.Id
                    private Long id;
                }
            """,
        )

        val clazz = findClass(FQN_CONST)
        val resolved = runCatching { resolveTable(clazz) }
        println("[RevJpa][7] resolve=${resolved.getOrNull()}")
        assertTrue("非字面量 @Table 不得抛异常（实际：${resolved.exceptionOrNull()}）", resolved.isSuccess)
        assertEquals(
            "非字面量 @Table 应退回命名策略推断（实际：${resolved.getOrNull()}）",
            "wms_const",
            resolved.getOrNull(),
        )
        val found = findFqns("wms_const")
        println("[RevJpa][7] find(wms_const)=$found")
        assertTrue("推断表名应仍能反查到该实体（实际：$found）", found.contains(FQN_CONST))
    }

    // ==================================================================
    // 附加格：`find` 两形态（全大写 / 全小写）结果集恒等，且放宽候选后不误配
    // ==================================================================

    /**
     * 计划册 §五 矩阵外的附加格：同一个表名的**大写与小写两形态**必须给同一结果集。
     *
     * 用 `@TableName("WMS_INVENTORY")` 的实体做基准（两条路都稳：命中注解索引与候选快路径），
     * 同时放一个**只靠类名撞候选**的 `Inventory`（推断 `inventory` ≠ `WMS_INVENTORY`）——它必须
     * **不在**结果里：S1 把候选名从 `INVENTORY` 修成 `Inventory` 之后，「类名撞上」不再等于
     * 「表名对上」，防误配的校验（`EntityClassFinder:322`，大小写不敏感比对）必须照旧拦住。
     */
    fun test8_find大小写两形态结果集相同且不误配() {
        addSources(
            "src/main/java/cn/song/revlookup/mp/WmsInventory.java" to """
                package cn.song.revlookup.mp;

                /** 附加格基准：表名注解写成大写物理名。 */
                @com.baomidou.mybatisplus.annotation.TableName("WMS_INVENTORY")
                public class WmsInventory {
                    private Long id;
                }
            """,
            "src/main/java/cn/song/revlookup/other/Inventory.java" to """
                package cn.song.revlookup.other;

                /** 附加格反例：类名恰好是 WMS_INVENTORY 的去首段候选，但表名推断值是 inventory。 */
                public class Inventory {
                    private Long id;
                }
            """,
        )

        val upper = findFqns("WMS_INVENTORY")
        val lower = findFqns("wms_inventory")
        println("[RevJpa][8] WMS_INVENTORY=$upper wms_inventory=$lower")
        assertEquals("两形态结果集必须恒等", lower, upper)
        assertTrue("基准实体应命中（实际：$upper）", upper.contains("cn.song.revlookup.mp.WmsInventory"))
        assertFalse(
            "候选名撞上但表名不符的类不得被误配（实际：$upper）",
            upper.contains("cn.song.revlookup.other.Inventory"),
        )
    }

    // ------------------------------------------------------------------
    // 夹具与读数工具
    // ------------------------------------------------------------------

    /** 第 1/8 格的 MP 约定实体全限定名。 */
    private companion object {
        const val MP_INVENTORY = "cn.song.revlookup.mp.WmsInventory"
        const val MP_INV = "cn.song.revlookup.mp.WmsInv"
        const val FQN_SKU = "cn.song.revlookup.jpa.WmsSku"
        const val FQN_INV_BASE = "cn.song.revlookup.jpa.base.RevInvBase"
        const val FQN_INV_SHELL = "cn.song.revlookup.jpa.WmsInv"
        const val FQN_DUAL = "cn.song.revlookup.jpa.WmsDual"
        const val FQN_CONST = "cn.song.revlookup.jpa.WmsConst"
    }

    /** 表名反查：只取全限定名（排序，便于直接做结果集相等断言）。须在 ReadAction 内。 */
    private fun findFqns(tableName: String): List<String> =
        EntityClassFinder(project).find(tableName).mapNotNull { it.qualifiedName }.sorted()

    /** MP 侧表名事实源（反查校验用的就是它）。 */
    private fun resolveTable(clazz: PsiClass): String {
        val table = EntityResolver().resolve(clazz)
        println("[RevJpa] resolve(${clazz.qualifiedName}).tableName=${table.tableName}")
        return table.tableName
    }

    private fun findClass(fqn: String): PsiClass =
        JavaPsiFacade.getInstance(project).findClass(fqn, GlobalSearchScope.allScope(project))
            ?: error("类应可解析：$fqn")

    /** 把若干源码文件写进一个临时源根（带 `pom.xml` 模块标记）并等索引就绪。 */
    private fun addSources(vararg files: Pair<String, String>) {
        val base = Files.createTempDirectory("revlookup-src-").toFile()
        File(base, "pom.xml").writeText("<project/>")
        for ((relativePath, content) in files) {
            File(base, relativePath).apply {
                parentFile.mkdirs()
                writeText(content.trimIndent())
            }
        }
        val rootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base)
        assertNotNull("源根应可刷新：${base.absolutePath}", rootVf)
        PsiTestUtil.addSourceRoot(myModule, rootVf!!)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        // 源根变化后清掉两级缓存（结构版本也会失效，但显式清更省得等版本抖动）
        EntityResolver.clearCache()
        EntityClassFinder.clearReverseLookupCache(project)
    }

    /**
     * 挂夹具 jar 为模块库根。
     *
     * 先拷到临时目录再挂：`HeavyPlatformTestCase` 的 `VfsRootAccess` 只放行临时目录与默认白名单，
     * 仓内资源路径直接 `refreshAndFindFileByIoFile` 会抛 `VfsRootAccessNotAllowedError`
     * （口径与 [JpaInheritanceMatrixJarTest.attachJar] 一致）。
     */
    private fun attachJar(jar: File) {
        val staged = File(File(System.getProperty("java.io.tmpdir")), "revlookup-jar-${jar.name}")
        jar.copyTo(staged, overwrite = true)
        val jarVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged)
        assertNotNull("夹具 jar 应可刷新：${staged.absolutePath}", jarVf)
        val jarRootUrl = "jar://" + staged.absolutePath.replace('\\', '/') + "!/"
        ModuleRootModificationUtil.addModuleLibrary(myModule, jarRootUrl)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }
}
