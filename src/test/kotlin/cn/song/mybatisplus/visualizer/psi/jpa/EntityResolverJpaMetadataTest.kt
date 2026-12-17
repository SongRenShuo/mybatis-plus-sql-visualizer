package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.model.ColumnRole
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.EntityResolver
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.ide.highlighter.JavaFileType
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File

/**
 * T-EntityResolverJpaMetadata：**MP 侧 [EntityResolver] 的 JPA 口径三格**（列名 / 主键 / 瞬态）。
 *
 * ## 为什么是 Heavy
 *
 * 计划册 §四 要求「jar 内注解」与「内联源码」两种呈现形态各验一遍：jar 里的类是**二进制 PSI**
 * （`ClsClassImpl`），注解只有 class 文件那一份字节，与源码 PSI 的可见性不同（`findFlex` 的
 * 短名兜底轨是这条路的唯一依靠）。Light 沙盒挂不了库根，故走 [HeavyPlatformTestCase]。
 * 内联源码在 Heavy 里没有 `configureByText`（那是 Light 夹具的东西），改用
 * [PsiFileFactory.createFileFromText] 造在内存 PSI 上——解析路径与源码形态一致。
 *
 * ## 八格（计划册 §四 表）
 *
 * | # | 形态 | 钉的是 |
 * |---|---|---|
 * | 1 | 纯 JPA 实体 `@Column(name="BOX_NO")` | 列名取显式值，不是推断值 `box_no` |
 * | 2 | `@TableField` 与 `@Column` 同时存在且冲突 | 取 `@TableField`（MP 显式短路在前） |
 * | 3 | `@Column(name="")` | 视为「未指定」→ 回落命名策略，不产出空列名 |
 * | 4 | `@Id` 单主键 | `isId`/`PRIMARY` 与 `@TableId` 形态逐项相同 |
 * | 5 | `@Transient`（jakarta / javax 两套 FQN） | 不进 `columns`，与 `@TableField(exist=false)` 同效 |
 * | 6 | `@Embedded` 展平列名 | 与 [JpaEntityResolver] 读数**逐字相同**（交叉断言） |
 * | 7 | 父类在 jar、`@Column` 在父类 | class 文件 PSI 上的 `@Column` 读得到（含跨 jar 父类链） |
 * | 8 | 两链一致性**总闸** | 同一实体过两链，列名集合 / 主键集合相等（表名见下） |
 *
 * ## 第 8 格为什么允许跳过表名比较
 *
 * `EntityResolver` 的表名只认 MP `@TableName`（`EntityResolver.kt` 的 `resolveInternal` 首行），
 * JPA `@Table` 归**并行券 UI-1203-01（t-revlookup）**。本券不碰表名格位，所以带 `@Table` 的实体
 * （8a 内联、8c jar）只比列名与主键；8b 用**不带 `@Table` 的实体**把表名也比一遍（两链都按类名
 * 推断，走同一套 `decorateTableName`），证明「跳过表名」只针对 `@Table` 这一个格位，不是总闸被放松。
 * 表名格位合流后，把 8a/8c 的 `compareTableName` 改成 true 即可收口。
 *
 * ## 反向验证（每条都读到红格数；主控串行执行，本类不自己跑）
 *
 * | 注入 | 写法（落点见回执） | 预期红 |
 * |---|---|---|
 * | 撤 `@Column` 读取 | 删 `resolveColumnName` 里的 `findFlex(FQN_COLUMN)` 两行 | #1、#7、#8a、#8b、#8c 红；**#2 仍绿**（证明优先级不是靠覆盖 `@TableField` 实现的）、#3 仍绿（回落到推断）、#6 仍绿（展平列的 `@Column` 由 helper `JpaMetadataReader.flattenEmbeddableColumns` 另读，与本处两行无关——#6 钉的是那条 helper） |
 * | 撤 `@Transient` 判定 | 删 `resolveColumns` 里的 `findFlex(FQN_TRANSIENT)` 分支 | #5、#8a、#8b 红 |
 * | 撤 `@Id` 支持 | `isId` 恢复成只读 `@TableId` | #4、#8a、#8b 红；#7 的 `isId` 断言红（列清单仍绿，见下） |
 * | 优先级写反（`@Column` 在前） | `resolveColumnName` 两段对调 | **仅 #2 红**（混合注解实体集体变列名） |
 *
 * 其它格位说明：#7 的列清单断言里 `tenant_id` / `warehouse_id` 恰好等于 snake 推断值（夹具父类
 * `SharedWmsBase.tenantId`、子类 `warehouseId`），**非判别性**；判别性由同一格的 `box_no_v2`
 * （jar 内 `@Column`，推断值是 `box_no`）与 `base_qty`（父类 `@Embedded` 展平，不展平时是 `qty`）承担。
 * 夹具 jar 是仓内钉住的字节（[JpaJarFixture]，[JpaJarFixturePinTest] 守漂移），本类不改它。
 */
class EntityResolverJpaMetadataTest : HeavyPlatformTestCase() {

    /** 模型 jar（含实体/嵌入类）；null = 环境缺件，jar 格走显式绿跳。 */
    private var modelJar: File? = null

    override fun setUp() {
        super.setUp()
        // APP 级设置跨类共享：每类从出厂默认出发（O-97 治理口径），并清空两条链的解析缓存
        PluginSettingsTestSupport.resetToFactoryDefaults()
        EntityResolver.clearCache()
        JpaEntityResolver.clearCache()
        modelJar = JpaJarFixture.locate()
        modelJar?.let { attachJar(it) }
    }

    override fun tearDown() {
        try {
            EntityResolver.clearCache()
            JpaEntityResolver.clearCache()
            PluginSettingsTestSupport.resetToFactoryDefaults()
        } finally {
            super.tearDown()
        }
    }

    // ==================================================================
    // 1. 列名：@Column(name) 生效
    // ==================================================================

    /** 格 1：纯 JPA 实体的 `@Column(name="BOX_NO")` —— 全大写物理列名不是推断能猜到的。 */
    fun test1_纯JPA实体_Column显式列名生效() {
        val clazz = inline(
            "BoxEntity",
            """
            @jakarta.persistence.Entity
            public class BoxEntity {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "BOX_NO")
                private String boxNo;
            }
            """,
        )
        val table = EntityResolver().resolve(clazz)
        log(1, table)

        // 对照：命名策略推断值是 box_no——与期望值不同，本格才有判别力
        assertEquals("对照：推断值应为 box_no", "box_no", NamingStrategy.INSTANCE.toSnakeCase("boxNo"))
        assertEquals("@Column(name) 应作为列名", "BOX_NO", table.columnByField("boxNo")?.columnName)
        assertEquals("列清单只应有两列", listOf("id", "BOX_NO"), table.allColumnNames)
    }

    // ==================================================================
    // 2. 列名：@TableField 短路在前（防混合注解实体集体变列名）
    // ==================================================================

    /**
     * 格 2：MP `@TableField("mp_col")` 与 JPA `@Column(name="jpa_col")` **同时存在且冲突**——
     * 取 `@TableField`（与表名同口径：MP 显式优先）。
     *
     * 本格是「短路」写法的守门用例：若实现写成「两个都读再比」，混合注解实体（MP 工程里引入 JPA
     * 注解的存量类）会集体改列名；若写成「`@Column` 在前」，本格直接红。
     */
    fun test2_TableField与Column冲突时取TableField() {
        val clazz = inline(
            "MixedEntity",
            """
            public class MixedEntity {
                @com.baomidou.mybatisplus.annotation.TableField("mp_col")
                @jakarta.persistence.Column(name = "jpa_col")
                private String code;
            }
            """,
        )
        val table = EntityResolver().resolve(clazz)
        log(2, table)
        assertEquals("@TableField 应短路优先（MP 显式列名）", "mp_col", table.columnByField("code")?.columnName)

        // 同格附带（S1 的派生列名）：混合实体上 `@TableLogic` / `@Version` 字段若同时带 JPA
        // `@Column(name=…)`，`logicDeleteColumn` / `versionColumn` 必须与列清单**同一个名字**——
        // 两条链各算一套会产出「列清单 DEL_FLAG、DELETE 条件 del_flag」这种自相矛盾的 SQL 字面。
        val derived = inline(
            "MixedDerivedEntity",
            """
            public class MixedDerivedEntity {
                @com.baomidou.mybatisplus.annotation.TableLogic
                @jakarta.persistence.Column(name = "DEL_FLAG")
                private Integer deleted;

                @com.baomidou.mybatisplus.annotation.Version
                @jakarta.persistence.Column(name = "REVISION")
                private Integer revision;
            }
            """,
        )
        val derivedTable = EntityResolver().resolve(derived)
        log(2, derivedTable, "mixed-derived(logicDelete+version)")
        assertEquals(
            "逻辑删除列名应与列清单一致",
            derivedTable.columnByField("deleted")?.columnName,
            derivedTable.logicDeleteColumn,
        )
        assertEquals("逻辑删除列取 @Column 显式名", "DEL_FLAG", derivedTable.logicDeleteColumn)
        assertEquals("乐观锁列名应与列清单一致", "REVISION", derivedTable.versionColumn)
    }

    // ==================================================================
    // 3. 列名：@Column(name = "") 视为未指定
    // ==================================================================

    /** 格 3：`@Column(name = "")` 按 JPA 语义视为「未指定」→ 回落命名策略，不产出空列名。 */
    fun test3_Column空串视为未指定回落命名策略() {
        val clazz = inline(
            "EmptyNameEntity",
            """
            public class EmptyNameEntity {
                @jakarta.persistence.Column(name = "")
                private String orderNo;
            }
            """,
        )
        val table = EntityResolver().resolve(clazz)
        log(3, table)
        val columnName = table.columnByField("orderNo")?.columnName
        assertNotNull("字段不应消失", columnName)
        assertTrue("不得产出空列名（T-M16.3-03 同类问题）", columnName!!.isNotBlank())
        assertEquals("@Column(name=\"\") 应回落命名策略", "order_no", columnName)
    }

    // ==================================================================
    // 4. 主键：@Id
    // ==================================================================

    /**
     * 格 4：`@Id` 单主键——`isId` / `ColumnRole.PRIMARY` / 列名与 `@TableId` 形态**逐项相同**。
     *
     * 单主键不进 `compositeIdColumns`（与 JPA 轨口径一致：那栏只装 `@EmbeddedId` / `@IdClass` /
     * 多 `@Id`），本格一并钉住，避免把 `@Id` 误升级成复合键。
     */
    fun test4_Jpa的Id单主键与TableId形态一致() {
        val jpaClazz = inline(
            "JpaPkEntity",
            """
            public class JpaPkEntity {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "box_no")
                private String boxNo;
            }
            """,
        )
        val mpClazz = inline(
            "MpPkEntity",
            """
            public class MpPkEntity {
                @com.baomidou.mybatisplus.annotation.TableId
                private Long id;

                @com.baomidou.mybatisplus.annotation.TableField("box_no")
                private String boxNo;
            }
            """,
        )
        val jpa = EntityResolver().resolve(jpaClazz)
        val mp = EntityResolver().resolve(mpClazz)
        log(4, jpa, "jpa-track(@Id)")
        log(4, mp, "mp-track(@TableId)")

        val jpaId = jpa.columnByField("id")
        assertNotNull("`@Id` 字段应进列", jpaId)
        assertTrue("`@Id` 应标记主键", jpaId!!.isId)
        assertEquals("主键角色应为 PRIMARY（与 @TableId 同档）", ColumnRole.PRIMARY, jpaId.role)
        assertEquals("主键列应置顶", "id", jpa.columns.first().columnName)
        assertEquals("单主键不进复合主键清单", emptyList<String>(), jpa.compositeIdColumns)

        assertColumnsEqual(
            "（字段名 / 列名 / isId / role）应与 @TableId 形态逐项相同",
            expected = mp,
            actual = jpa,
        )
    }

    // ==================================================================
    // 5. 瞬态：@Transient
    // ==================================================================

    /** 格 5：`@Transient` 字段不进 `columns`——jakarta / javax 两套 FQN，与 `@TableField(exist=false)` 同效。 */
    fun test5_Transient字段不进列_jakarta与javax两套() {
        val jakartaClazz = inline(
            "JakartaTransientEntity",
            """
            public class JakartaTransientEntity {
                @jakarta.persistence.Column(name = "box_no")
                private String boxNo;

                @jakarta.persistence.Transient
                private String uiFlag;
            }
            """,
        )
        val javaxClazz = inline(
            "JavaxTransientEntity",
            """
            public class JavaxTransientEntity {
                @javax.persistence.Column(name = "box_no")
                private String boxNo;

                @javax.persistence.Transient
                private String uiFlag;
            }
            """,
        )
        val mpClazz = inline(
            "MpExistFalseEntity",
            """
            public class MpExistFalseEntity {
                @com.baomidou.mybatisplus.annotation.TableField("box_no")
                private String boxNo;

                @com.baomidou.mybatisplus.annotation.TableField(exist = false)
                private String uiFlag;
            }
            """,
        )
        val jakarta = EntityResolver().resolve(jakartaClazz)
        val javax = EntityResolver().resolve(javaxClazz)
        val mp = EntityResolver().resolve(mpClazz)
        log(5, jakarta, "jakarta")
        log(5, javax, "javax")
        log(5, mp, "mp(exist=false)")

        for ((tag, table) in listOf("jakarta" to jakarta, "javax" to javax, "mp" to mp)) {
            assertNull("[$tag] @Transient / exist=false 字段不得进列", table.columnByField("uiFlag"))
            assertEquals("[$tag] 列清单只应有 box_no", listOf("box_no"), table.allColumnNames)
        }
    }

    // ==================================================================
    // 6. 嵌入展平：两链逐字相同
    // ==================================================================

    /**
     * 格 6：`@Embedded` 展平列名与 [JpaEntityResolver] **逐字相同**（含类级 `@AttributeOverride`
     * 覆写、内部字段 `@Column`、以及无注解的推断档）。
     *
     * 嵌入命名档显式钉成 `NONE`：MP 轨按 MP 运行时口径**恒** NONE（`resolveEmbeddedColumns` 不传
     * naming），JPA 轨跟随工程配置——只有同档才能逐字比，AUTO 档下探针结果会让本格随机。
     */
    fun test6_Embedded展平列名与JPA链逐字相同() {
        withEmbeddedNaming(PluginSettings.EMBEDDED_NAMING_NONE) {
            val clazz = inline(
                "OrderEntity",
                """
                @jakarta.persistence.Entity
                public class OrderEntity {
                    @jakarta.persistence.Id
                    private Long id;

                    @jakarta.persistence.Column(name = "order_no")
                    private String orderNo;

                    @jakarta.persistence.Embedded
                    @jakarta.persistence.AttributeOverride(
                        name = "city",
                        column = @jakarta.persistence.Column(name = "home_city")
                    )
                    private AddressVo address;
                }

                public class AddressVo {
                    @jakarta.persistence.Column(name = "city_name")
                    private String city;

                    @jakarta.persistence.Column(name = "street_name")
                    private String street;

                    private String district;
                }
                """,
            )
            val mp = EntityResolver().resolve(clazz)
            val jpa = JpaEntityResolver().resolve(clazz)
            log(6, mp, "mp-track")
            log(6, jpa, "jpa-track")

            val mpEmbedded = mp.columns.filter { it.isEmbedded }
            val jpaEmbedded = jpa.columns.filter { it.isEmbedded }
            assertTrue("嵌入字段应展平成列（mp=${mpEmbedded.size}）", mpEmbedded.isNotEmpty())
            assertEquals(
                "展平列（字段名 → 列名）应逐字相同",
                jpaEmbedded.map { it.fieldName to it.columnName },
                mpEmbedded.map { it.fieldName to it.columnName },
            )
            assertEquals(
                "展平列的嵌入路径（embeddedPath）应逐字相同",
                jpaEmbedded.map { it.embeddedPath },
                mpEmbedded.map { it.embeddedPath },
            )
            // 三档优先级各占一列（覆写 > 内部 @Column > 推断）：city 上两档争抢、street 上只剩 @Column、
            // district 无注解。city 的 @Column(name="city_name") 是被覆写吃掉的那一档——它仍留在夹具里，
            // 就是为了钉住「覆写优先」而不是「按声明顺序谁先谁赢」。
            assertEquals("覆写应生效（@AttributeOverride > 内部 @Column）", "home_city", mp.columnByField("city")?.columnName)
            assertEquals("内部 @Column 应生效（无覆写照 @Column）", "street_name", mp.columnByField("street")?.columnName)
            assertEquals("无注解字段回落推断档", "district", mp.columnByField("district")?.columnName)
            assertNull("嵌入字段本身不落伪列", mp.columnByField("address"))
        }
    }

    // ==================================================================
    // 7. class 文件（jar）上的 @Column：含跨 jar 父类
    // ==================================================================

    /**
     * 格 7：**父类在 jar、`@Column` 在父类** —— 二进制 PSI 上的 `@Column` 读得到。
     *
     * 两件夹具都在仓内（[JpaJarFixture]，字节与 CI 同一份）：
     *  - `jpa-jar-model-lib`：`WmsInventoryFromBase`（实体）与 `WmsInventoryDupEntity`（子类重声明
     *    父类同名字段，`@Column(name="box_no_v2")`）；
     *  - `jpa-jar-base-lib`：`SharedWmsBase`（父类，`@Column(name="tenant_id")` + `@Embedded SharedQty`）。
     *
     * 判别性来自两处（`tenant_id` / `warehouse_id` 恰好等于 snake 推断值，只证「父类链走通了」）：
     *  - `box_no_v2`：jar 内 `@Column`，推断值是 `box_no` —— 撤掉 `@Column` 读取必红；
     *  - `base_qty`：父类 `@Embedded` 展平列，不展平时是伪列 `qty`。
     */
    fun test7_父类在jar上的Column读得到() {
        val baseLibJar = JpaJarFixture.locateBaseLib()
        if (modelJar == null || baseLibJar == null) {
            println("[T-EntityResolverJpaMetadata][#7] SKIP 夹具缺件（modelJar=$modelJar baseLibJar=$baseLibJar）")
            return
        }
        attachJar(baseLibJar)

        // --- 7a：父类在**另一个** jar，父类的 @Column 与 @Embedded 都要读到 ---
        val child = findClass(JAR_FROM_BASE)
        val superClass = child.superClass
        assertNotNull("父类应可解析（跨 jar：jpa-jar-base-lib）", superClass)
        val superPath = superClass?.containingFile?.virtualFile?.path
        println("[T-EntityResolverJpaMetadata][#7] ${child.qualifiedName}.superClass=$superPath")
        assertTrue(
            "判别性断言：父类应来自 jar（路径含 .jar!）（实际：$superPath）",
            superPath != null && superPath.contains(".jar!"),
        )
        EntityResolver.clearCache()
        val childTable = EntityResolver().resolve(child)
        log(7, childTable, "FromBase(父类在另一个jar)")
        assertTrue(
            "父类 @Column 应读到（tenant_id；实际：${cols(childTable)}）",
            childTable.columns.any { it.columnName == "tenant_id" },
        )
        assertTrue(
            "父类 @Embedded 应展平（base_qty；实际：${cols(childTable)}）",
            childTable.columns.any { it.columnName == "base_qty" },
        )
        assertTrue("子类自有 @Id 应识别", childTable.columnByField("id")?.isId == true)

        // --- 7b：class 文件（jar）上**非推断值**的 @Column —— 本格的真判别点 ---
        val dup = findClass(JAR_DUP)
        EntityResolver.clearCache()
        val dupTable = EntityResolver().resolve(dup)
        log(7, dupTable, "DupEntity(jar 内 @Column=box_no_v2)")
        assertTrue(
            "jar 内 @Column(name=box_no_v2) 应读得到（推断值是 box_no；实际：${cols(dupTable)}）",
            dupTable.columns.any { it.columnName == "box_no_v2" },
        )
        assertFalse(
            "不得回落到推断值 box_no（实际：${cols(dupTable)}）",
            dupTable.columns.any { it.columnName == "box_no" },
        )
        assertTrue("子类新增字段照常进列（extra_flag）", dupTable.columns.any { it.columnName == "extra_flag" })
        // 顺序契约（M16.2-02）：**父类字段在前、子类字段在后**，且同名归属「最具体声明」的那个字段
        // **在它自己的声明位置**产出——父类 `boxNo` 被剔除，子类 `boxNo`（`box_no_v2`）落在子类段。
        // 于是父类段先出 id（@Id）与 qty（@Embedded → base_qty），子类段再出 box_no_v2、extra_flag。
        // 独立旁证：`src/test/resources/fixtures/README.md` 对本格写死同一张清单
        // 「期望列：`id`(PK) / `base_qty` / `box_no_v2` / `extra_flag`」——那是夹具进仓（demo dc757b0c）
        // 时按 jar 字节算出的期望，与本券改动无关；`EntityFieldCollectorTest.testChildFieldHidesParentField`
        // 与 `EntityResolverInheritanceCacheHeavyTest` 的三处 allColumnNames 断言同向（父前子后、
        // 同名取子类声明）。别为「变绿」去动生产顺序：把 box_no_v2 挪回父类槽位会与这两处契约和夹具
        // 期望同时打架。
        // 2026-12-03：夹具换成 UI-1203-03 形态（`jpa-jar-model-lib` 15256 B，demo `f6d72bbc`）后，
        // `WmsInventoryQty` 的 `@MappedSuperclass` 父类多了 `packQty` 字段，父类段由 1 列变 2 列
        // （声明序 packQty 在前）。本断言按新 jar 的真实形状订正，`fixtures/README.md` 的 E6 期望
        // 已同步为同一张 5 列清单；顺序契约（父前子后、同名取子类声明）本身没动。
        assertEquals(
            "列清单（主键置顶 → 父类段 id/packQty+baseQty 展平 → 子类段同名字段 box_no_v2 + 新增 extra_flag）",
            listOf("id", "pack_qty", "base_qty", "box_no_v2", "extra_flag"),
            dupTable.allColumnNames,
        )
    }

    // ==================================================================
    // 8. 两链一致性总闸
    // ==================================================================

    /**
     * 格 8：**总闸** —— 同一实体分别过 `EntityResolver`（MP 侧）与 [JpaEntityResolver]（正向链），
     * 断言列名集合 / 字段→列映射 / 主键集合相等。
     *
     * 三小格：
     *  - 8a 内联 `@Table` 实体：**跳过表名比较**（`@Table` 归并行券 UI-1203-01，本券不碰表名格位）；
     *  - 8b 同一实体**去掉 `@Table`**：表名也比（两链都按类名推断，走同一套修饰链）——证明 8a 的
     *    跳过只针对 `@Table` 这一格，不是总闸被放松；
     *  - 8c jar 实体（含三层嵌套嵌入展平）：跳过表名比较，比列名与主键。
     */
    fun test8_两链一致性总闸() {
        // --- 8a：内联 + @Table（跳过表名） ---
        val withTable = inline(
            "WmsBoxParity",
            """
            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "WMS_BOX_PARITY")
            public class WmsBoxParity {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "BOX_NO")
                private String boxNo;

                private String remark;

                @jakarta.persistence.Transient
                private String uiFlag;
            }
            """,
        )
        assertChainParity(
            tag = "8a(内联 @Table)",
            entity = withTable,
            compareTableName = false,
            skipReason = "MP 侧表名只认 @TableName，@Table 归并行券 UI-1203-01（t-revlookup）；本券不碰表名格位",
        )

        // --- 8b：同一实体去掉 @Table（表名也一起比） ---
        val withoutTable = inline(
            "WmsBoxParityNoTable",
            """
            public class WmsBoxParityNoTable {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "BOX_NO")
                private String boxNo;

                private String remark;

                @jakarta.persistence.Transient
                private String uiFlag;
            }
            """,
        )
        assertChainParity(
            tag = "8b(内联 无@Table)",
            entity = withoutTable,
            compareTableName = true,
            skipReason = "",
        )

        // --- 8c：jar 实体（三层嵌套嵌入展平） ---
        if (modelJar == null) {
            println("[T-EntityResolverJpaMetadata][#8c] SKIP 夹具缺件（modelJar=null）")
            return
        }
        withEmbeddedNaming(PluginSettings.EMBEDDED_NAMING_NONE) {
            assertChainParity(
                tag = "8c(jar WmsInventoryEntity)",
                entity = findClass(JAR_ENTITY),
                compareTableName = false,
                skipReason = "同 8a：@Table(wms_inventory_jar_demo) 归并行券 UI-1203-01",
            )
        }
    }

    // ==================================================================
    // 工具
    // ==================================================================

    /**
     * 两链一致性断言（总闸的执行体）。
     *
     * @param compareTableName 是否连表名一起比——`@Table` 存在的形态传 false（见类 KDoc），
     *   并在 [skipReason] 里写明原因；跳过时打印读数，避免「静默不比」被当「比过且相等」
     */
    private fun assertChainParity(
        tag: String,
        entity: PsiClass,
        compareTableName: Boolean,
        skipReason: String,
    ) {
        EntityResolver.clearCache()
        JpaEntityResolver.clearCache()
        val mp = EntityResolver().resolve(entity)
        val jpa = JpaEntityResolver().resolve(entity)
        log(8, mp, "$tag/mp-track")
        log(8, jpa, "$tag/jpa-track")

        if (compareTableName) {
            assertEquals("[$tag] 表名应两链相等", jpa.tableName, mp.tableName)
        } else {
            println("[T-EntityResolverJpaMetadata][#8][$tag] SKIP 表名比较：$skipReason（mp=${mp.tableName} jpa=${jpa.tableName}）")
            assertTrue("[$tag] 跳过的原因必须写明（不许静默跳过）", skipReason.isNotBlank())
        }
        assertEquals(
            "[$tag] 字段→列映射应两链相等（mp=${cols(mp)} jpa=${cols(jpa)}）",
            jpa.columns.map { it.fieldName to it.columnName },
            mp.columns.map { it.fieldName to it.columnName },
        )
        assertEquals(
            "[$tag] 列名集合应两链相等",
            jpa.allColumnNames,
            mp.allColumnNames,
        )
        assertEquals(
            "[$tag] 主键集合应两链相等",
            jpa.columns.filter { it.isId }.map { it.columnName },
            mp.columns.filter { it.isId }.map { it.columnName },
        )
        assertEquals(
            "[$tag] 复合主键清单应两链相等",
            jpa.compositeIdColumns,
            mp.compositeIdColumns,
        )
        assertTrue("[$tag] 主键不应为空（否则总闸是空断言）", mp.columns.any { it.isId })
    }

    /**
     * 内联源码 → [PsiClass]（内存 PSI，非物理文件）。
     *
     * Heavy 夹具没有 `configureByText`（Light 专用），用 [PsiFileFactory] 造同等形态的源码 PSI：
     * 注解仍按文本解析，同文件内的类引用（嵌入值对象）照常解析。
     */
    private fun inline(simpleName: String, body: String): PsiClass {
        val file = PsiFileFactory.getInstance(project)
            .createFileFromText("$simpleName.java", JavaFileType.INSTANCE, body.trimIndent())
        val javaFile = file as? PsiJavaFile ?: error("内联源码应解析为 PsiJavaFile：$simpleName")
        return javaFile.classes.firstOrNull { it.name == simpleName }
            ?: error("内联源码里找不到主类 $simpleName")
    }

    /** 显式设置嵌入列命名档位并执行断言，finally 还原（APP 级设置跨用例共享）。 */
    private fun <T> withEmbeddedNaming(value: String, block: () -> T): T {
        val settings = PluginSettings.getInstance()
        val snapshot = PluginSettingsTestSupport.snapshot()
        try {
            settings.state.embeddedColumnNaming = value
            EntityResolver.clearCache()
            JpaEntityResolver.clearCache()
            return block()
        } finally {
            PluginSettingsTestSupport.restore(snapshot)
            EntityResolver.clearCache()
            JpaEntityResolver.clearCache()
        }
    }

    private fun findClass(fqn: String): PsiClass =
        JavaPsiFacade.getInstance(project).findClass(fqn, GlobalSearchScope.allScope(project))
            ?: error("类应可解析：$fqn")

    /**
     * 把夹具 jar 挂成测试模块的库根（口径与 [JpaInheritanceMatrixJarTest]/[JpaJarClassFileAnnotationTest] 一致）。
     *
     * 先拷进 `java.io.tmpdir` 再挂：`HeavyPlatformTestCase` 的 `VfsRootAccess` 只放行测试临时目录
     * 白名单，仓外路径直接 refresh 会抛 `VfsRootAccessNotAllowedError`。
     */
    private fun attachJar(jar: File) {
        val staged = File(File(System.getProperty("java.io.tmpdir")), "jpa-meta-jar-${jar.name}")
        jar.copyTo(staged, overwrite = true)
        val jarVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged)
        assertNotNull("夹具 jar 应可刷新：${staged.absolutePath}", jarVf)
        val jarRootUrl = "jar://" + staged.absolutePath.replace('\\', '/') + "!/"
        ModuleRootModificationUtil.addModuleLibrary(myModule, jarRootUrl)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun cols(table: TableInfo): String =
        table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}${if (it.isId) "(PK)" else ""}" }

    /** 按「字段名 / 列名 / isId / role」逐列比对（格 4 的形态等价断言）。 */
    private fun assertColumnsEqual(message: String, expected: TableInfo, actual: TableInfo) {
        fun signature(table: TableInfo): List<String> =
            table.columns.map { "${it.fieldName}|${it.columnName}|${it.isId}|${it.role}" }
        assertEquals("$message（expected=${cols(expected)} actual=${cols(actual)}）", signature(expected), signature(actual))
    }

    /** 读数落盘（失败时能直接判读「是没读到」还是「读到了别的值」）。 */
    private fun log(cell: Int, table: TableInfo, track: String = "mp-track") {
        println(
            "[T-EntityResolverJpaMetadata][#$cell][$track] entity=${table.entityClassName} " +
                "table=${table.tableName} columns=[${cols(table)}] compositeId=${table.compositeIdColumns}",
        )
    }

    private companion object {
        /** 实体在 jar、父类在**另一个** jar（格 7a）。 */
        const val JAR_FROM_BASE = "cn.song.jarlib.entity.WmsInventoryFromBase"

        /** 子类重声明父类同名字段，`@Column(name="box_no_v2")`（格 7b 的判别点）。 */
        const val JAR_DUP = "cn.song.jarlib.entity.WmsInventoryDupEntity"

        /** jar 内实体 + 三层嵌套嵌入展平（格 8c）。 */
        const val JAR_ENTITY = "cn.song.jarlib.entity.WmsInventoryEntity"
    }
}
