package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UI-1203-03 P0-A/P0-B：**任何 HQL 条件都不许静默消失**。
 *
 * 用户报障（`WmsInventory`，Hibernate 5.2 + 自定义 `ImplicitNamingStrategy`）：
 * ```
 * FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo AND inv.qty.baseQty > 0
 *   AND inv.warehouseId = :warehouseId
 * ```
 * 实际产物只剩 `where inv.WAREHOUSE_ID = ?`——前两个条件**整段消失且无任何提示**
 * （结果集从「某箱可拣库存」放大成「整仓正库存」）。
 *
 * 根因链：
 *  - `JpaAliasPropertyMapper.mapProperties` 用 `columnByField(fieldName)` 落列，命名档一错
 *    （`box_no` vs `move_tool_box_no`）就连路径都认不出来，只把原文透传给下游；
 *  - 嵌入列的展平在「空壳 `@Embeddable` + 字段在其父类」时整组缺失（R1），
 *    `columnByField` 落空 → 同样只透传；
 *  - `HqlConverter$Degradations` 没有「embedded 属性未能落列」这一条 ⇒ 降级完全不可见。
 *
 * 本券的两条契约（本类逐条钉住）：
 *  - **P0-A**：任何属性路径匹配不到列，SQL 里必须留 `/* 未映射: <路径> */` 注解，并进
 *    [HqlConverter.Result.degradations]（含具体路径）——不得只是把条件删掉；
 *  - **P0-B**：路径 → 列的匹配按**属性路径**做（`embeddedParent.field` / `embeddedPath` 全路径
 *    以及普通 `fieldName`），列名只用于渲染 ⇒ 命名档判错最多「列名不对」（附「列名存疑」提示），
 *    不会「条件消失」。
 *
 * 四格（按 issue 的验收口径）：① 命名档 NONE + `@Embedded` 路径条件保留 ② 属性真不存在时可见降级
 * ③ 正常路径逐字不变（回归）④ 带别名 / 无别名两形态都保留条件。
 *
 * 纯字符串管道 + 手搓 [TableInfo]（免平台依赖，Light 桶可直接跑）。
 */
class EmbeddedPathNoSilentDropTest {

    /**
     * 展平成功的形态：`@Embedded` 展平列已在列清单里（命名档 NONE ⇒ 无嵌入前缀）。
     *
     * 列名取小写 snake（Spring 物理命名策略 + `ImplicitNamingStrategyJpaCompliantImpl` 的默认产物）。
     */
    private val flattened = TableInfo(
        entityClassName = "WmsInventory",
        tableName = "WMS_INVENTORY",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("warehouseId", "warehouse_id"),
            ColumnInfo("boxNo", "box_no", embedded = true, embeddedParent = "moveTool", embeddedPath = "moveToolBoxNo"),
            ColumnInfo("palletNo", "pallet_no", embedded = true, embeddedParent = "moveTool", embeddedPath = "moveToolPalletNo"),
            ColumnInfo("baseQty", "base_qty", embedded = true, embeddedParent = "qty", embeddedPath = "qtyBaseQty"),
        ),
    )

    /**
     * 展平失败的形态（用户现场 R1）：嵌入类是空壳 `@Embeddable`、字段在其 `@MappedSuperclass`
     * 父类上 ⇒ 只有 `moveTool` / `qty` 两个「降级单列」，内层 `boxNo` / `baseQty` **没有**列元数据。
     */
    private val degraded = TableInfo(
        entityClassName = "WmsInventory",
        tableName = "WMS_INVENTORY",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("warehouseId", "warehouse_id"),
            ColumnInfo("moveTool", "move_tool", embedded = true, embeddedParent = "moveTool"),
            ColumnInfo("qty", "qty", embedded = true, embeddedParent = "qty"),
        ),
    )

    /** 用户报障 HQL 原文。 */
    private val userHql = "FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo " +
        "AND inv.qty.baseQty > 0 AND inv.warehouseId = :warehouseId"

    private fun convert(hql: String, table: TableInfo = flattened): HqlConverter.Result =
        HqlConverter.convert(hql, table)

    // ------------------------------------------------------------------
    // ① 命名档 NONE + @Embedded 路径 → 条件保留（改前：条件整段消失 / 原文透传）
    // ------------------------------------------------------------------

    /**
     * ①-a 列元数据缺失（用户现场）：条件**必须保留**，按命名档 NONE 渲染出插件认为的列名
     * （`inv.box_no` / `inv.base_qty`），并声明「列名存疑」——这是 P0-B 的落点。
     */
    @Test
    fun test嵌入路径_列元数据缺失_条件保留且列名存疑可见() {
        val result = convert(userHql, degraded)
        assertTrue("嵌入条件不得消失（应是 inv.box_no = ?）: ${result.sql}", result.sql.contains("inv.box_no = ?"))
        assertTrue("嵌入条件不得消失（应是 inv.base_qty > 0）: ${result.sql}", result.sql.contains("inv.base_qty > 0"))
        assertTrue("正常路径不受影响: ${result.sql}", result.sql.contains("inv.warehouse_id = ?"))
        // 三个条件都在：2 个等值占位 + 1 个字面量比较
        assertEquals("三个条件都应保留: ${result.sql}", 2, Regex("= \\?").findAll(result.sql).count())
        // 列名存疑必须可见，且点名路径与命名档来源
        val namingNote = result.degradations.firstOrNull { it.contains("列名存疑") }
        assertTrue("应给「列名存疑」降级: ${result.degradations}", namingNote != null)
        assertTrue("降级应点名具体路径: $namingNote", namingNote!!.contains("inv.moveTool.boxNo"))
        assertTrue("降级应说明命名档来源: $namingNote", namingNote.contains("NONE"))
        assertTrue("SQL 内联注解同样要点名: ${result.sql}", result.sql.contains("/* 列名存疑: inv.moveTool.boxNo"))
    }

    /** ①-b 列元数据齐全（既有工程）：条件保留且**不**产生多余注解（既有产物逐字不变）。 */
    @Test
    fun test嵌入路径_列元数据齐全_条件保留且无多余注解() {
        val result = convert(userHql)
        assertTrue("嵌入条件应映射为列名: ${result.sql}", result.sql.contains("inv.box_no = ?"))
        assertTrue("嵌入条件应映射为列名: ${result.sql}", result.sql.contains("inv.base_qty > 0"))
        assertFalse("元数据齐全时不得报存疑: ${result.sql}", result.sql.contains("列名存疑"))
        assertFalse("元数据齐全时不得报未映射: ${result.sql}", result.sql.contains("未映射"))
        assertTrue("降级清单应为空: ${result.degradations}", result.degradations.isEmpty())
    }

    // ------------------------------------------------------------------
    // ② 属性真的不存在 → 可见降级（不得静默删条件）
    // ------------------------------------------------------------------

    /** ② 路径确实没有对应属性：SQL 保留原文 + `/* 未映射: … *\/`，降级清单含该路径。 */
    @Test
    fun test属性不存在_未映射注解与降级清单() {
        val result = convert("FROM WmsInventory inv WHERE inv.nope.x = :v AND inv.warehouseId = :w")
        assertTrue("应输出未映射注解: ${result.sql}", result.sql.contains("/* 未映射: inv.nope.x */"))
        assertTrue("条件不得被删（原文保留）: ${result.sql}", result.sql.contains("inv.nope.x = ?"))
        assertTrue("正常路径不受影响: ${result.sql}", result.sql.contains("inv.warehouse_id = ?"))
        val unmappedNote = result.degradations.firstOrNull { it.contains("嵌入属性未能落列") }
        assertTrue("应有「嵌入属性未能落列」降级: ${result.degradations}", unmappedNote != null)
        assertTrue("降级应点名具体路径: $unmappedNote", unmappedNote!!.contains("inv.nope.x"))
    }

    /** ②-b 副表元数据缺失（别名已声明但解析不出）同样是「未映射」——不得静默透传。 */
    @Test
    fun test副表别名解析不出_同样可见降级() {
        val result = convert("FROM WmsInventory inv WHERE detail.pickTicketId = :v", degraded)
        assertTrue("应输出未映射注解: ${result.sql}", result.sql.contains("/* 未映射: detail.pickTicketId */"))
        assertTrue("条件原文保留: ${result.sql}", result.sql.contains("detail.pickTicketId = ?"))
    }

    // ------------------------------------------------------------------
    // ③ 正常路径逐字不变（回归）
    // ------------------------------------------------------------------

    /** ③ 只含普通属性路径：产物逐字等于改前形态，且不产生任何注解/降级。 */
    @Test
    fun test正常路径_产物逐字不变() {
        val result = convert("FROM WmsInventory inv WHERE inv.warehouseId = :warehouseId")
        assertEquals(
            "普通属性路径产物必须逐字不变",
            "SELECT inv.id, inv.warehouse_id, inv.box_no, inv.pallet_no, inv.base_qty" +
                " FROM WMS_INVENTORY inv WHERE inv.warehouse_id = ?",
            result.sql,
        )
        assertEquals("普通属性路径不得产生降级", emptyList<String>(), result.degradations)
    }

    // ------------------------------------------------------------------
    // ④ 带别名 / 无别名两形态都保留条件
    // ------------------------------------------------------------------

    /** ④-a 带别名：`inv.moveTool.boxNo` → `inv.box_no`（条件保留）。 */
    @Test
    fun test带别名形态_条件保留() {
        val result = convert("FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo", degraded)
        assertTrue("带别名形态条件应保留: ${result.sql}", result.sql.contains("inv.box_no = ?"))
    }

    /** ④-b 无别名：嵌入段占限定符位（`moveTool.boxNo`）→ 裸列名 `box_no`（条件保留）。 */
    @Test
    fun test无别名形态_条件保留() {
        val result = convert("FROM WmsInventory WHERE moveTool.boxNo = :boxNo", degraded)
        assertTrue("无别名形态条件应保留（应是 box_no = ?）: ${result.sql}", result.sql.contains("box_no = ?"))
        assertTrue("无别名形态应给「列名存疑」: ${result.degradations}", result.degradations.any { it.contains("列名存疑") })
    }

    /** ④-c 无别名 + 属性不存在：同样保留原文并标注（不得因无别名而静默）。 */
    @Test
    fun test无别名属性不存在_可见降级() {
        val result = convert("FROM WmsInventory WHERE nope.x = :v", degraded)
        assertTrue("应输出未映射注解: ${result.sql}", result.sql.contains("/* 未映射: nope.x */"))
        assertTrue("条件原文保留: ${result.sql}", result.sql.contains("nope.x = ?"))
    }

    // ------------------------------------------------------------------
    // 附加不变量：幂等（注解不叠加）
    // ------------------------------------------------------------------

    /** 转换产物再次过管道：注解不叠加、产物逐字一致（注解先摘后生）。 */
    @Test
    fun test重复转换_注解不叠加() {
        val once = convert("FROM WmsInventory inv WHERE inv.nope.x = :v AND inv.moveTool.boxNo = :b", degraded).sql
        val twice = HqlConverter.convert(once, degraded).sql
        assertEquals("重复转换产物必须一致（注解不得叠加）", once, twice)
    }
}
