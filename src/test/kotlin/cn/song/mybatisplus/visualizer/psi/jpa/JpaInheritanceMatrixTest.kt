package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * T-EntityInheritanceMatrix（源码轨）：**实体继承形态矩阵**——类级注解沿继承链读（nearest-wins）。
 *
 * 覆盖计划册 §二 的 A / B / C / D / F 全格（E* 文件位置维度见 [JpaInheritanceMatrixJarTest] 的 jar 轨，
 * E5 另有一条源码轨降级用例——父类源码不可解析时同样必须给提示）。
 *
 * 核心口径（本类钉住的东西）：
 *  - **字段侧**沿 `superClass` 链收集（D254，既有 [EntityFieldCollector] 行为，本类只钉不改进）；
 *  - **类级注解侧**同样沿链读，且 **nearest-wins**：`@Table`(name/schema/catalog)、`@Entity`、
 *    `@Inheritance`、`@DiscriminatorColumn`、`@DiscriminatorValue`、`@SecondaryTable(s)`、
 *    类级 `@AttributeOverride`、`@IdClass`、限制子句/软删除等类级元数据；
 *  - 父类**不可解析**（显式 `extends` 了链上取不到的类）→ 显式降级提示，**不许静默丢列**（E5）。
 *
 * 注解一律以全限定名书写（沙盒无 JPA API 依赖，走 [JpaMetadataReader.findFlex] 的短名兜底轨——
 * 与 `JpaEntityResolverTest` / `JpaEntityResolverInheritanceFieldTest` 同款）。因此 F1/F2/F3
 * 三格覆盖的是「命名空间书写形态不炸、各自注解生效」，FQN 精确命中轨（JPA API 可解析时）不在源码轨
 * 判别范围内（jar 轨的 E1 用真实 javax 二进制类覆盖该轨）。
 */
class JpaInheritanceMatrixTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        // O-97 治理：进态恢复出厂默认，截断跨类全局设置态泄漏
        PluginSettingsTestSupport.resetToFactoryDefaults()
        JpaEntityResolver.clearCache()
    }

    override fun tearDown() {
        try {
            JpaEntityResolver.clearCache()
            PluginSettingsTestSupport.resetToFactoryDefaults()
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 夹具与断言辅助
    // ------------------------------------------------------------------

    /** 载入内联源码夹具（一个文件含多个类）。 */
    private fun load(code: String) {
        myFixture.configureByText("Matrix.java", code.trimIndent())
        JpaEntityResolver.clearCache()
    }

    private fun cls(name: String): PsiClass =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiClass::class.java)
            .firstOrNull { it.name == name }
            ?: error("夹具里应存在类 $name")

    private fun resolve(name: String): TableInfo = JpaEntityResolver().resolve(cls(name))

    private fun cols(table: TableInfo): String =
        table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}${if (it.isId) "(PK)" else ""}" }

    private fun hasColumn(table: TableInfo, column: String) =
        assertTrue("列 $column 缺失（实际：${cols(table)}）", table.columns.any { it.columnName == column })

    private fun noColumn(table: TableInfo, column: String) =
        assertTrue("列 $column 不应出现（实际：${cols(table)}）", table.columns.none { it.columnName == column })

    private fun assertColumns(table: TableInfo, vararg expected: String) =
        assertEquals("列清单不符（实际：${cols(table)}）", expected.toList(), table.allColumnNames)

    // ==================================================================
    // A. 类级注解位置
    // ==================================================================

    /** A1：`@Entity`+`@Table`+`@Id` 全在子类（现状常态）——回归基线，不得因沿链读而改变。 */
    fun testA1_类级注解全在子类_回归基线() {
        load(
            """
            class A1Base {
                @jakarta.persistence.Column(name = "base_no")
                private String baseNo;
            }

            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "a1_child_t")
            class A1Child extends A1Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("A1Child")
        assertEquals("a1_child_t", table.tableName)
        assertColumns(table, "id", "base_no")
        assertTrue("id 应判主键（实际：${cols(table)}）", table.columns.first { it.isId }.fieldName == "id")
        assertNull("父类无 @Table(schema) 时 schema 应为 null", table.schema)
    }

    /** A2（客户原文形态）：`@Entity`/`@Table`/`@Id` 全在父类，子类是**空壳**——表名/主键须取父类。 */
    fun testA2_类级注解全在父类_空壳子类() {
        load(
            """
            @jakarta.persistence.Embeddable
            class A2Qty {
                private Long baseQty;
            }

            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "WMS_INVENTORY")
            abstract class A2Base {
                @jakarta.persistence.Id
                @jakarta.persistence.GeneratedValue(strategy = jakarta.persistence.GenerationType.IDENTITY)
                private Long id;

                @jakarta.persistence.Column(name = "box_no")
                private String boxNo;

                @jakarta.persistence.Embedded
                private A2Qty qty;
            }

            class WmsInventory extends A2Base {
            }
            """,
        )
        val table = resolve("WmsInventory")
        assertEquals("表名应取父类 @Table(name=WMS_INVENTORY)（实际：${table.tableName}）", "WMS_INVENTORY", table.tableName)
        assertTrue("父类 @Id 应保留主键角色（实际：${cols(table)}）", table.columns.any { it.isId })
        hasColumn(table, "box_no")
        hasColumn(table, "base_qty")
        assertEquals("主键生成策略应沿链读到父类", "IDENTITY", table.columns.first { it.isId }.generatedValueStrategy)
    }

    /** A3：`@Entity` 在子类、`@Table` 在父类——表名取父类，实体归属仍是子类。 */
    fun testA3_Entity在子类_Table在父类() {
        load(
            """
            @jakarta.persistence.Table(name = "a3_parent_t")
            class A3Base {
                @jakarta.persistence.Column(name = "base_no")
                private String baseNo;
            }

            @jakarta.persistence.Entity
            class A3Child extends A3Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("A3Child")
        assertEquals("表名应取父类 @Table（实际：${table.tableName}）", "a3_parent_t", table.tableName)
        assertEquals("实体归属仍是子类", "A3Child", table.entityClassName)
        hasColumn(table, "base_no")
    }

    /** A4：`@Entity` 在父类、`@Table` 在子类——表名取**子类**（最近声明优先），父类 `@Entity` 不误扩实体名。 */
    fun testA4_Entity在父类_Table在子类_最近声明优先() {
        load(
            """
            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "a4_parent_t")
            class A4Base {
                @jakarta.persistence.Id
                private Long id;
            }

            @jakarta.persistence.Table(name = "a4_child_t")
            class A4Child extends A4Base {
            }
            """,
        )
        val table = resolve("A4Child")
        assertEquals("子类声明的 @Table 应盖掉父类（最近声明优先）（实际：${table.tableName}）", "a4_child_t", table.tableName)
        assertEquals("实体归属为子类，不被父类 @Entity 改名", "A4Child", table.entityClassName)
        assertTrue("父类 @Id 应保留（实际：${cols(table)}）", table.columns.any { it.isId })
    }

    /** A5：父子皆 `@Entity`（JPA 继承）——各自是实体，`@Inheritance`/判别列沿链读、`@DiscriminatorValue` 各自生效。 */
    fun testA5_父子皆Entity_Inheritance与判别列沿链读() {
        load(
            """
            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "a5_root_t")
            @jakarta.persistence.Inheritance(strategy = jakarta.persistence.InheritanceType.SINGLE_TABLE)
            @jakarta.persistence.DiscriminatorColumn(name = "dtype")
            class A5Base {
                @jakarta.persistence.Id
                private Long id;
            }

            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "a5_child_t")
            @jakarta.persistence.DiscriminatorValue("CH")
            class A5Child extends A5Base {
                @jakarta.persistence.Column(name = "child_no")
                private String childNo;
            }
            """,
        )
        val root = resolve("A5Base")
        val child = resolve("A5Child")
        // 各自是实体（表名各自独立）
        assertEquals("a5_root_t", root.tableName)
        assertEquals("a5_child_t", child.tableName)
        assertEquals("A5Base", root.entityClassName)
        assertEquals("A5Child", child.entityClassName)
        // 父类自身：策略与判别列就位，判别值未在任何类声明 → null
        assertEquals("SINGLE_TABLE", root.inheritanceStrategy)
        assertEquals("dtype", root.discriminatorColumn)
        assertNull("父类未声明 @DiscriminatorValue 时应为 null", root.discriminatorValue)
        // 子类：@Inheritance/@DiscriminatorColumn 沿链读到
        assertEquals("子类应沿链读到父类 @Inheritance（实际：${child.inheritanceStrategy}）", "SINGLE_TABLE", child.inheritanceStrategy)
        assertEquals("子类应沿链读到父类 @DiscriminatorColumn（实际：${child.discriminatorColumn}）", "dtype", child.discriminatorColumn)
        assertEquals("子类自身的 @DiscriminatorValue 生效", "CH", child.discriminatorValue)
    }

    // ==================================================================
    // B. 继承深度与父类种类
    // ==================================================================

    /** B1：单级继承——父类字段与 `@Table(name/schema)` 均生效。 */
    fun testB1_单级继承_父类注解与字段生效() {
        load(
            """
            @jakarta.persistence.Table(name = "b1_parent_t", schema = "wms")
            class B1Base {
                @jakarta.persistence.Column(name = "base_no")
                private String baseNo;
            }

            @jakarta.persistence.Entity
            class B1Child extends B1Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("B1Child")
        assertEquals("b1_parent_t", table.tableName)
        assertEquals("父类 @Table(schema) 应沿链读到", "wms", table.schema)
        hasColumn(table, "base_no")
    }

    /** B2：两级（三代）——字段顺序「最上→最下」，类级注解 **nearest-wins**（中间类声明优先于顶层）。 */
    fun testB2_三级继承_字段顺序与类级注解nearestWins() {
        load(
            """
            @jakarta.persistence.Table(name = "b2_base_t")
            class B2Base {
                @jakarta.persistence.Column(name = "base_col")
                private String baseField;
            }

            @jakarta.persistence.Table(name = "b2_mid_t")
            class B2Mid extends B2Base {
                @jakarta.persistence.Column(name = "mid_col")
                private String midField;
            }

            @jakarta.persistence.Entity
            class B2Child extends B2Mid {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("B2Child")
        assertEquals(
            "类级注解 nearest-wins：应取最近的中间类 @Table（实际：${table.tableName}）",
            "b2_mid_t",
            table.tableName,
        )
        assertColumns(table, "id", "base_col", "mid_col")
    }

    /** B3：父类 `@MappedSuperclass`——不因有该注解才认，字段照常沿链进列。 */
    fun testB3_父类MappedSuperclass() {
        load(
            """
            @jakarta.persistence.MappedSuperclass
            class B3Base {
                @jakarta.persistence.Column(name = "base_no")
                private String baseNo;
            }

            @jakarta.persistence.Entity
            class B3Child extends B3Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("B3Child")
        hasColumn(table, "base_no")
        assertTrue("主键应在（实际：${cols(table)}）", table.columns.any { it.isId })
    }

    /** B4：父类**完全无注解**（普通 POJO 基类）——字段仍持久化（JPA 规范），类级注解继续向上找。 */
    fun testB4_父类无注解普通POJO_类级注解继续向上() {
        load(
            """
            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "b4_root_t")
            class B4Root {
                @jakarta.persistence.Id
                private Long id;
            }

            class B4Mid extends B4Root {
                @jakarta.persistence.Column(name = "mid_no")
                private String midNo;
            }

            class B4Child extends B4Mid {
            }
            """,
        )
        val table = resolve("B4Child")
        assertEquals("类级注解应继续向上找到根（实际：${table.tableName}）", "b4_root_t", table.tableName)
        assertColumns(table, "id", "mid_no")
    }

    /** B5：父类是 `abstract class`（无注解）——与 B4 同口径，跨两级抽象类都能取到类级注解。 */
    fun testB5_父类抽象类() {
        load(
            """
            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "b5_root_t")
            abstract class B5Root {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "root_no")
                private String rootNo;
            }

            abstract class B5Mid extends B5Root {
                @jakarta.persistence.Column(name = "mid_no")
                private String midNo;
            }

            class B5Child extends B5Mid {
            }
            """,
        )
        val table = resolve("B5Child")
        assertEquals("b5_root_t", table.tableName)
        assertColumns(table, "id", "root_no", "mid_no")
    }

    // ==================================================================
    // C. 字段位置与覆盖
    // ==================================================================

    /** C1：父类普通 `@Column` 字段进列（字段侧已沿链，本格钉回归）。 */
    fun testC1_父类普通Column字段进列() {
        load(
            """
            class C1Base {
                @jakarta.persistence.Column(name = "tenant_id")
                private String tenantId;
            }

            @jakarta.persistence.Entity
            class C1Child extends C1Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        hasColumn(resolve("C1Child"), "tenant_id")
    }

    /** C2：父类 `@Embedded`（值对象同文件）——展平且带嵌入段路径。 */
    fun testC2_父类Embedded展平() {
        load(
            """
            @jakarta.persistence.Embeddable
            class C2Qty {
                private Long baseQty;
            }

            class C2Base {
                @jakarta.persistence.Embedded
                private C2Qty qty;
            }

            @jakarta.persistence.Entity
            class C2Child extends C2Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("C2Child")
        val embedded = table.columns.firstOrNull { it.columnName == "base_qty" }
        assertNotNull("父类 @Embedded 应展平出 base_qty（实际：${cols(table)}）", embedded)
        assertTrue("展平列应标记 embedded", embedded!!.isEmbedded)
        assertEquals("嵌入父字段名应为 qty", "qty", embedded.embeddedParent)
        assertEquals("嵌入段路径", "qtyBaseQty", embedded.embeddedPath)
    }

    /** C3：父类 `@Id`——空壳子类下主键角色仍成立（PRIMARY 置顶）。 */
    fun testC3_父类Id主键判定() {
        load(
            """
            class C3Base {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "biz_no")
                private String bizNo;
            }

            @jakarta.persistence.Entity
            class C3Child extends C3Base {
            }
            """,
        )
        val table = resolve("C3Child")
        assertColumns(table, "id", "biz_no")
        assertEquals("主键列应置顶", "id", table.columns.first().columnName)
    }

    /** C4：父类 `@IdClass` / `@EmbeddedId`——复合主键列清单成立（类级 `@IdClass` 沿链读）。 */
    fun testC4_父类IdClass与EmbeddedId复合主键() {
        load(
            """
            class C4Pk {
                private Long tenantId;
                private Long seq;
            }

            @jakarta.persistence.Embeddable
            class C4Key {
                @jakarta.persistence.Column(name = "k_tenant")
                private Long tenantId;

                @jakarta.persistence.Column(name = "k_seq")
                private Long seq;
            }

            @jakarta.persistence.IdClass(C4Pk.class)
            class C4IdClassBase {
                @jakarta.persistence.Id
                private Long tenantId;

                @jakarta.persistence.Id
                private Long seq;
            }

            @jakarta.persistence.Entity
            class C4IdClassChild extends C4IdClassBase {
            }

            class C4EmbeddedIdBase {
                @jakarta.persistence.EmbeddedId
                private C4Key key;

                @jakarta.persistence.Column(name = "box_no")
                private String boxNo;
            }

            @jakarta.persistence.Entity
            class C4EmbeddedIdChild extends C4EmbeddedIdBase {
            }
            """,
        )
        val idClass = resolve("C4IdClassChild")
        assertEquals("父类 @IdClass 应沿链读到（实际：${idClass.idClassType}）", "C4Pk", idClass.idClassType)
        assertColumns(idClass, "tenant_id", "seq")
        assertEquals("复合主键列清单应成立", listOf("tenant_id", "seq"), idClass.compositeIdColumns)

        val embeddedId = resolve("C4EmbeddedIdChild")
        assertEquals(
            "父类 @EmbeddedId 展平列应全部为主键（实际：${cols(embeddedId)}）",
            listOf("k_tenant", "k_seq"),
            embeddedId.compositeIdColumns,
        )
        assertTrue("复合主键列都应标记 isId", embeddedId.columns.filter { it.isId }.size == 2)
        hasColumn(embeddedId, "box_no")
    }

    /** C5：子类重写父类同名字段（改 `@Column`）——子类优先，父类同名字段不重复出列。 */
    fun testC5_子类重写父类同名字段() {
        load(
            """
            class C5Base {
                @jakarta.persistence.Column(name = "create_time")
                private java.time.LocalDateTime createTime;
            }

            @jakarta.persistence.Entity
            class C5Child extends C5Base {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "created_at")
                private java.time.LocalDateTime createTime;
            }
            """,
        )
        val table = resolve("C5Child")
        assertColumns(table, "id", "created_at")
        noColumn(table, "create_time")
    }

    /** C6：父类 `static` / Java `transient` 字段——不出列。 */
    fun testC6_父类static与transient不出列() {
        load(
            """
            class C6Base {
                private static final long serialVersionUID = 1L;

                private static String GLOBAL_CACHE;

                private transient String scratch;

                @jakarta.persistence.Column(name = "tenant_id")
                private String tenantId;
            }

            @jakarta.persistence.Entity
            class C6Child extends C6Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("C6Child")
        assertColumns(table, "id", "tenant_id")
        noColumn(table, "GLOBAL_CACHE")
        noColumn(table, "scratch")
    }

    /** C7：父类 `@Transient` 字段——不出列。 */
    fun testC7_父类Transient字段不出列() {
        load(
            """
            class C7Base {
                @jakarta.persistence.Transient
                private String cachedLabel;

                @jakarta.persistence.Column(name = "tenant_id")
                private String tenantId;
            }

            @jakarta.persistence.Entity
            class C7Child extends C7Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("C7Child")
        noColumn(table, "cached_label")
        hasColumn(table, "tenant_id")
    }

    /** C8：父类 `@Embedded` 里再套 `@Embedded`（三层）——全段路径累积（C8 与 D2 合看前缀口径）。 */
    fun testC8_父类Embedded三层嵌套_全段路径() {
        PluginSettings.getInstance().state.embeddedColumnNaming = PluginSettings.EMBEDDED_NAMING_COMPONENT_PATH
        load(
            """
            @jakarta.persistence.Embeddable
            class C8Zip {
                private String zip;
            }

            @jakarta.persistence.Embeddable
            class C8Zipcode {
                @jakarta.persistence.Embedded
                private C8Zip zipcode;
            }

            @jakarta.persistence.Embeddable
            class C8Address {
                @jakarta.persistence.Embedded
                private C8Zipcode city;
            }

            class C8Base {
                @jakarta.persistence.Embedded
                private C8Address address;
            }

            @jakarta.persistence.Entity
            class C8Child extends C8Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("C8Child")
        assertEquals(
            "三层嵌入列名应按段累积（实际：${cols(table)}）",
            "address_city_zipcode_zip",
            table.columns.firstOrNull { it.embeddedPath == "addressCityZipcodeZip" }?.columnName,
        )
    }

    // ==================================================================
    // D. 命名策略
    // ==================================================================

    /** D1：工程无配置（默认隐式命名）——嵌入列无段前缀。 */
    fun testD1_默认命名无前缀() {
        load(A_EMBEDDED_FIXTURE)
        val table = resolve("DChild")
        hasColumn(table, "base_qty")
        noColumn(table, "qty_base_qty")
    }

    /** D2：工程配 `component-path`——嵌入列带段前缀。 */
    fun testD2_componentPath带段前缀() {
        PluginSettings.getInstance().state.embeddedColumnNaming = PluginSettings.EMBEDDED_NAMING_COMPONENT_PATH
        load(A_EMBEDDED_FIXTURE)
        val table = resolve("DChild")
        hasColumn(table, "qty_base_qty")
        noColumn(table, "base_qty")
    }

    /** D3：`@AttributeOverride`——类级写在**父类**时沿链生效；字段级覆写优先于类级。 */
    fun testD3_AttributeOverride在父类_字段级优先类级() {
        load(
            """
            @jakarta.persistence.Embeddable
            class D3Qty {
                private Long baseQty;
            }

            @jakarta.persistence.Embeddable
            class D3Meta {
                private String code;
            }

            @jakarta.persistence.AttributeOverrides({
                @jakarta.persistence.AttributeOverride(
                    name = "qty.baseQty",
                    column = @jakarta.persistence.Column(name = "class_ov_qty")
                ),
                @jakarta.persistence.AttributeOverride(
                    name = "meta.code",
                    column = @jakarta.persistence.Column(name = "class_ov_code")
                )
            })
            class D3Base {
                @jakarta.persistence.Embedded
                private D3Qty qty;

                @jakarta.persistence.AttributeOverride(
                    name = "code",
                    column = @jakarta.persistence.Column(name = "field_ov_code")
                )
                @jakarta.persistence.Embedded
                private D3Meta meta;
            }

            @jakarta.persistence.Entity
            class D3Child extends D3Base {
                @jakarta.persistence.Id
                private Long id;
            }
            """,
        )
        val table = resolve("D3Child")
        assertEquals(
            "父类类级 @AttributeOverride 应沿链生效（实际：${cols(table)}）",
            "class_ov_qty",
            table.columns.firstOrNull { it.fieldName == "baseQty" }?.columnName,
        )
        assertEquals(
            "字段级 @AttributeOverride 优先于类级（实际：${cols(table)}）",
            "field_ov_code",
            table.columns.firstOrNull { it.fieldName == "code" }?.columnName,
        )
    }

    // ==================================================================
    // F. 注解命名空间
    // ==================================================================

    /** F1：全 `javax.persistence`（Boot 2.x 形态）。 */
    fun testF1_javax命名空间() {
        load(
            """
            @javax.persistence.Table(name = "f1_parent_t")
            class F1Base {
                @javax.persistence.Id
                private Long id;

                @javax.persistence.Column(name = "tenant_id")
                private String tenantId;
            }

            @javax.persistence.Entity
            class F1Child extends F1Base {
            }
            """,
        )
        val table = resolve("F1Child")
        assertEquals("f1_parent_t", table.tableName)
        assertColumns(table, "id", "tenant_id")
    }

    /** F2：全 `jakarta.persistence`（Boot 3.x 形态）。 */
    fun testF2_jakarta命名空间() {
        load(
            """
            @jakarta.persistence.Table(name = "f2_parent_t")
            class F2Base {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "tenant_id")
                private String tenantId;
            }

            @jakarta.persistence.Entity
            class F2Child extends F2Base {
            }
            """,
        )
        val table = resolve("F2Child")
        assertEquals("f2_parent_t", table.tableName)
        assertColumns(table, "id", "tenant_id")
    }

    /** F3：父子混用 `javax` / `jakarta`——不崩，两侧注解各自生效。 */
    fun testF3_父子混用命名空间() {
        load(
            """
            @javax.persistence.Table(name = "f3_parent_t")
            class F3Base {
                @javax.persistence.Id
                private Long id;

                @javax.persistence.Column(name = "tenant_id")
                private String tenantId;

                @javax.persistence.Embedded
                private F3Qty qty;
            }

            @javax.persistence.Embeddable
            class F3Qty {
                private Long baseQty;
            }

            @jakarta.persistence.Entity
            class F3Child extends F3Base {
            }
            """,
        )
        val table = resolve("F3Child")
        assertEquals("父类 javax @Table 应读出（实际：${table.tableName}）", "f3_parent_t", table.tableName)
        assertColumns(table, "id", "tenant_id", "base_qty")
    }

    // ==================================================================
    // 客户原文形态（2026-12-02 报障）：原生 SQL 预览链
    // ==================================================================

    /**
     * 客户原文：`FROM WMS_INVENTORY inv WHERE inv.box_no = ? AND inv.base_qty > 0`。
     *
     * 走 **`@Query(nativeQuery = true)` 的原生 SQL 预览链**（`SqlPreviewService.previewJpql` 的
     * `isNative` 分支）——这是本仓唯一会把「实体表名 + 列清单」一起带进 `PreviewResult` 的 JPA 链。
     *
     * 断言：表名能匹配到实体（**大小写不敏感**）、`box_no` / `base_qty` 能回填列信息。
     */
    fun test客户原文形态_原生SQL表名与列回填() {
        load(
            """
            @jakarta.persistence.Embeddable
            class WmsInventoryQty {
                private Long baseQty;
            }

            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "WMS_INVENTORY")
            abstract class WmsInventoryBaseEntity {
                @jakarta.persistence.Id
                private Long id;

                @jakarta.persistence.Column(name = "box_no")
                private String boxNo;

                @jakarta.persistence.Embedded
                private WmsInventoryQty qty;
            }

            class WmsInventory extends WmsInventoryBaseEntity {
            }

            interface JpaRepository<T, ID> {
            }

            interface WmsInventoryRepository extends JpaRepository<WmsInventory, Long> {
                @Query(value = "FROM WMS_INVENTORY inv WHERE inv.box_no = ?1 AND inv.base_qty > 0",
                       nativeQuery = true)
                java.util.List<WmsInventory> findAvailable(String boxNo);
            }

            @interface Query {
                String value();
                boolean nativeQuery() default false;
            }
            """,
        )
        val method = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethod::class.java)
            .first { it.name == "findAvailable" }
        val result = SqlPreviewService(project).previewJpql(method)
        assertNotNull("客户原文形态应可预览", result)
        assertEquals(
            "SQL 里的表名应匹配到实体表名（大小写不敏感）（实际：${result!!.tableName}）",
            "WMS_INVENTORY",
            result.tableName.orEmpty().uppercase(),
        )
        // 大小写不敏感匹配在「按子类名推断」下也碰巧成立（wms_inventory ≡ WMS_INVENTORY），
        // 故再钉一层**物理名原样**：真库表名来自父类 @Table，不是推断产物。
        assertEquals(
            "表名应取父类 @Table 的物理名原样（实际：${result.tableName}）",
            "WMS_INVENTORY",
            result.tableName,
        )
        assertTrue(
            "box_no 应回填列信息（实际：${result.columns}）",
            result.columns.any { it.equals("box_no", ignoreCase = true) },
        )
        assertTrue(
            "base_qty 应回填列信息（实际：${result.columns}）",
            result.columns.any { it.equals("base_qty", ignoreCase = true) },
        )
        assertTrue("原生 SQL 应原样保留（实际：${result.sql}）", result.sql.contains("WMS_INVENTORY"))
    }

    // ==================================================================
    // E5（源码轨）：父类不可解析必须显式降级，不许静默丢列
    // ==================================================================

    /**
     * E5 源码轨：`extends` 了一个**解析不到**的父类（缺依赖 jar / 源码缺失）——
     * 只出本类字段可以接受，但**必须**给一句「父类不可解析，列可能不全」的提示。
     */
    fun testE5_父类不可解析_显式降级提示() {
        load(
            """
            @jakarta.persistence.Entity
            @jakarta.persistence.Table(name = "e5_child_t")
            class E5Child extends com.missing.lib.AbstractMissingInventory {
                @jakarta.persistence.Id
                private Long id;
            }

            interface JpaRepository<T, ID> {
            }

            interface E5Repository extends JpaRepository<E5Child, Long> {
                @Query(value = "SELECT * FROM e5_child_t WHERE id = :id", nativeQuery = true)
                java.util.List<E5Child> findByIds(Long id);
            }

            @interface Query {
                String value();
                boolean nativeQuery() default false;
            }
            """,
        )
        val table = resolve("E5Child")
        assertNull("父类源码不可解析时 superClass 为空", cls("E5Child").superClass)
        assertColumns(table, "id")
        val hint = table.degradations.joinToString(" | ")
        assertTrue("应显式提示父类不可解析（实际 degradations=$hint）", hint.contains("父类"))
        assertTrue("提示应指明父类名（实际：$hint）", hint.contains("AbstractMissingInventory"))
        assertTrue("提示应说明列可能不全（实际：$hint）", hint.contains("列可能不全"))

        // 预览侧同样必须带出这句提示（E5 的验收面是「用户能看见」，不是「内部有字段」）
        val method = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethod::class.java)
            .first { it.name == "findByIds" }
        val result = SqlPreviewService(project).previewJpql(method)
        assertNotNull("E5 形态应可预览", result)
        val warning = result!!.warning.orEmpty()
        assertTrue("预览 warning 应带父类不可解析提示（实际：$warning）", warning.contains("父类"))
        assertTrue("预览 warning 应说明列可能不全（实际：$warning）", warning.contains("列可能不全"))
        assertTrue(
            "预览 degradations 应同步（实际：${result.degradations}）",
            result.degradations.any { it.contains("父类") },
        )
    }

    private companion object {
        /** D 轨共用夹具：父类 `@Embedded`（值对象零 `@Column`），用于默认命名 / component-path 两档对照。 */
        const val A_EMBEDDED_FIXTURE = """
            @jakarta.persistence.Embeddable
            class DQty {
                private Long baseQty;
            }

            class DBase {
                @jakarta.persistence.Embedded
                private DQty qty;
            }

            @jakarta.persistence.Entity
            class DChild extends DBase {
                @jakarta.persistence.Id
                private Long id;
            }
        """
    }
}
