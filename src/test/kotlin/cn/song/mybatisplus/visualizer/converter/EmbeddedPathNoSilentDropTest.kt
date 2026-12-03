package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.converter.jpa.HqlConverter
import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UI-1203-04：**任何 HQL 条件都不许静默消失**，且**降级绝不许写进 SQL**。
 *
 * 用户报障（`WmsInventory`，Hibernate 5.2 + 自定义 `ImplicitNamingStrategy`）：
 * ```
 * FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo AND inv.qty.baseQty > 0
 *   AND inv.warehouseId = :warehouseId
 * ```
 * 实际产物只剩 `where inv.WAREHOUSE_ID = ?`——前两个条件整段消失且无任何提示
 * （结果集从「某箱可拣库存」放大成「整仓正库存」）。
 *
 * 根因链：
 *  - `JpaAliasPropertyMapper.mapProperties` 用 `columnByField(fieldName)` 落列，命名档一错
 *    （`box_no` vs `move_tool_box_no`）就连路径都认不出来，只把原文透传给下游；
 *  - 嵌入列的展平在「空壳 `@Embeddable` + 字段在其父类」时整组缺失，
 *    `columnByField` 落空 → 同样只透传；
 *  - `HqlConverter$Degradations` 没有「嵌入属性未能落列」这一条，降级完全不可见。
 *
 * 本券三条契约（本类逐条钉住）：
 *  - **不删条件**：路径解析不出列时 SQL 保留原文（原路径文本 / 插件认为的列名），
 *    条件一个字都不许少；
 *  - **降级只走面板**：所有提示只出现在 [HqlConverter.Result.degradations]（面板 warning），
 *    **绝不**以 SQL 注释形式插进产物——上一版把注解贴在表达式中间
 *    （`WHERE inv.nope.x <注解> = ?`）产出非法 SQL，30 例既有断言全红，本类用
 *    「产物里不许出现任何注释标记」的断言把这条红线钉死；
 *  - **两段式匹配**：先「属性路径 → 列元数据」（`embeddedPath` 全路径 /
 *    `embeddedParent` + `fieldName` / 普通 `fieldName`），列名只用于渲染——
 *    同名字段分属两个嵌入对象时各归各列，命名档判错最多列名不对。
 *
 * 四格（按 issue 验收口径）：① 命名档 NONE + 嵌入路径条件保留 ② 属性真不存在时降级可见
 * ③ 正常路径逐字不变（回归）④ 带别名 / 无别名两形态都保留条件；另加第 ⑤ 格钉「两段式」。
 *
 * 纯字符串管道 + 手搓 [TableInfo]（免平台依赖，Light 桶可直接跑）。
 */
class EmbeddedPathNoSilentDropTest {

    /**
     * 展平成功的形态：嵌入列已在列清单里（命名档 NONE ⇒ 列名不带嵌入前缀）。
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
     * 展平失败的形态（用户现场）：嵌入类是空壳 `@Embeddable`、字段在其 `@MappedSuperclass`
     * 父类上 ⇒ 只有 `moveTool` / `qty` 两个降级单列，内层 `boxNo` / `baseQty` **没有**列元数据。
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

    /** 两个嵌入对象各有一个 `createdTime`：只按 `fieldName` 取首条必错（两段式的反例靶子）。 */
    private val twinEmbedded = TableInfo(
        entityClassName = "WmsInventory",
        tableName = "WMS_INVENTORY",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo(
                "createdTime", "create_time",
                embedded = true, embeddedParent = "createInfo", embeddedPath = "createInfoCreatedTime",
            ),
            ColumnInfo(
                "createdTime", "update_time",
                embedded = true, embeddedParent = "updateInfo", embeddedPath = "updateInfoCreatedTime",
            ),
        ),
    )

    /** 单级嵌入（列名带嵌入前缀）+ 一个非嵌入中间段，用于钉「中间段不靠猜删」。 */
    private val pickTicket = TableInfo(
        entityClassName = "WmsPickTicket",
        tableName = "WMS_PICK_TICKET",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo(
                "createdTime", "update_info_created_time",
                embedded = true, embeddedParent = "updateInfo", embeddedPath = "updateInfoCreatedTime",
            ),
        ),
    )

    /** 用户报障 HQL 原文。 */
    private val userHql = "FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo " +
        "AND inv.qty.baseQty > 0 AND inv.warehouseId = :warehouseId"

    private fun convert(hql: String, table: TableInfo = flattened): HqlConverter.Result =
        HqlConverter.convert(hql, table)

    /** 产物里不许出现任何 SQL 注释标记（降级只许走面板）——上一版被退回的直接原因。 */
    private fun assertNoInlineAnnotation(sql: String) {
        assertFalse("降级绝不许以注释形式写进 SQL（会产出非法 SQL）: $sql", sql.contains("/*"))
        assertFalse("降级绝不许以注释形式写进 SQL（会产出非法 SQL）: $sql", sql.contains("*/"))
        assertFalse("「未映射」不许出现在 SQL 里: $sql", sql.contains("未映射"))
        assertFalse("「列名存疑」不许出现在 SQL 里: $sql", sql.contains("列名存疑"))
    }

    // ------------------------------------------------------------------
    // ① 命名档 NONE + 嵌入路径 → 条件保留（改前：条件整段消失 / 原文透传）
    // ------------------------------------------------------------------

    /**
     * ①-a 列元数据缺失（用户现场）：条件**必须保留**，按命名档 NONE 渲染出插件认为的列名
     * （`inv.box_no` / `inv.base_qty`），并在面板声明「列名存疑」。
     */
    @Test
    fun test嵌入路径_列元数据缺失_条件保留且列名存疑可见() {
        val result = convert(userHql, degraded)
        assertTrue("嵌入条件不得消失（应是 inv.box_no = ?）: ${result.sql}", result.sql.contains("inv.box_no = ?"))
        assertTrue("嵌入条件不得消失（应是 inv.base_qty > 0）: ${result.sql}", result.sql.contains("inv.base_qty > 0"))
        assertTrue("正常路径不受影响: ${result.sql}", result.sql.contains("inv.warehouse_id = ?"))
        // 三个条件都在：2 个等值占位 + 1 个字面量比较
        assertEquals("三个条件都应保留: ${result.sql}", 2, Regex("= \\?").findAll(result.sql).count())
        assertNoInlineAnnotation(result.sql)
        // 「列名存疑」必须冒到面板，且点名路径与命名档来源
        val namingNote = result.degradations.firstOrNull { it.contains("列名存疑") }
        assertTrue("应给「列名存疑」降级: ${result.degradations}", namingNote != null)
        assertTrue("降级应点名具体路径: $namingNote", namingNote!!.contains("inv.moveTool.boxNo"))
        assertTrue("降级应说明命名档来源: $namingNote", namingNote.contains("NONE"))
        assertTrue("降级应点出渲染所用列名: $namingNote", namingNote.contains("box_no"))
    }

    /** ①-b 列元数据齐全（既有工程）：条件保留且**不**产生任何降级（既有产物逐字不变）。 */
    @Test
    fun test嵌入路径_列元数据齐全_条件保留且无多余降级() {
        val result = convert(userHql)
        assertTrue("嵌入条件应映射为列名: ${result.sql}", result.sql.contains("inv.box_no = ?"))
        assertTrue("嵌入条件应映射为列名: ${result.sql}", result.sql.contains("inv.base_qty > 0"))
        assertNoInlineAnnotation(result.sql)
        assertEquals("元数据齐全时不得产生降级: ${result.degradations}", emptyList<String>(), result.degradations)
    }

    // ------------------------------------------------------------------
    // ② 属性真的不存在 → 降级可见（不得静默删条件）
    // ------------------------------------------------------------------

    /** ②-a 路径确实没有对应属性：SQL 保留原文（条件不消失）+ 面板降级点名该路径。 */
    @Test
    fun test属性不存在_条件保留且未映射可见() {
        val result = convert("FROM WmsInventory inv WHERE inv.nope.x = :v AND inv.warehouseId = :w")
        assertTrue("条件不得被删（原文保留）: ${result.sql}", result.sql.contains("inv.nope.x = ?"))
        assertTrue("正常路径不受影响: ${result.sql}", result.sql.contains("inv.warehouse_id = ?"))
        assertNoInlineAnnotation(result.sql)
        val unmappedNote = result.degradations.firstOrNull { it.contains("未映射") }
        assertTrue("应有「未映射」降级: ${result.degradations}", unmappedNote != null)
        assertTrue("降级应点名具体路径: $unmappedNote", unmappedNote!!.contains("inv.nope.x"))
    }

    /** ②-b 副表别名已声明却解析不出（元数据缺失）：同样保留原文 + 降级，不借根表列填补。 */
    @Test
    fun test副表别名解析不出_条件保留且未映射可见() {
        val result = convert("FROM WmsInventory inv WHERE detail.pickTicketId = :v", degraded)
        assertTrue("条件原文保留: ${result.sql}", result.sql.contains("detail.pickTicketId = ?"))
        assertNoInlineAnnotation(result.sql)
        val note = result.degradations.firstOrNull { it.contains("未映射") }
        assertTrue("应有「未映射」降级: ${result.degradations}", note != null)
        assertTrue("降级应点名具体路径: $note", note!!.contains("detail.pickTicketId"))
    }

    // ------------------------------------------------------------------
    // ③ 正常路径逐字不变（回归）
    // ------------------------------------------------------------------

    /** ③ 只含普通属性路径：产物逐字等于改前形态，且不产生任何降级。 */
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

    /**
     * ③-b 既有产物的代表性用例逐字不变（元数据齐全时的嵌入展平 / 非嵌入中间段 / 无别名形态）。
     *
     * 期望值取自改前（master）同一管道产物，本券**不得**改动其中任何一个字节。
     */
    @Test
    fun test既有产物_代表性用例逐字不变() {
        assertEquals(
            "元数据齐全的嵌入展平路径产物逐字不变",
            "SELECT inv.id, inv.warehouse_id, inv.box_no, inv.pallet_no, inv.base_qty" +
                " FROM WMS_INVENTORY inv WHERE inv.box_no = ?",
            convert("FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo").sql,
        )
        assertEquals(
            "非嵌入中间段原样保留（不靠猜测删段）",
            "SELECT pickTicket.id, pickTicket.update_info_created_time" +
                " FROM WMS_PICK_TICKET pickTicket WHERE pickTicket.unknownMiddle.update_info_created_time = ?",
            convert(
                "FROM WmsPickTicket pickTicket WHERE pickTicket.unknownMiddle.createdTime = :t",
                pickTicket,
            ).sql,
        )
        assertEquals(
            // 无别名形态的 SELECT 展开沿用表名自身作限定（T-BareFromSelect 既有口径），
            // 嵌入段占限定符位的 WHERE 则产裸列名——两者都不得改动。
            "无别名 + 嵌入段占限定符位的既有产物逐字不变",
            "SELECT WMS_INVENTORY.id, WMS_INVENTORY.warehouse_id, WMS_INVENTORY.box_no," +
                " WMS_INVENTORY.pallet_no, WMS_INVENTORY.base_qty" +
                " FROM WMS_INVENTORY WHERE box_no = ?",
            convert("FROM WmsInventory WHERE moveTool.boxNo = :boxNo").sql,
        )
    }

    // ------------------------------------------------------------------
    // ④ 带别名 / 无别名两形态都保留条件
    // ------------------------------------------------------------------

    /** ④-a 带别名：`inv.moveTool.boxNo` → `inv.box_no`（条件保留，降级可见）。 */
    @Test
    fun test带别名形态_条件保留() {
        val result = convert("FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo", degraded)
        assertTrue("带别名形态条件应保留: ${result.sql}", result.sql.contains("inv.box_no = ?"))
        assertNoInlineAnnotation(result.sql)
        assertTrue(
            "带别名形态应给「列名存疑」: ${result.degradations}",
            result.degradations.any { it.contains("列名存疑") },
        )
    }

    /** ④-b 无别名：嵌入段占限定符位（`moveTool.boxNo`）→ 裸列名 `box_no`（条件保留）。 */
    @Test
    fun test无别名形态_条件保留() {
        val result = convert("FROM WmsInventory WHERE moveTool.boxNo = :boxNo", degraded)
        assertTrue("无别名形态条件应保留（应是 box_no = ?）: ${result.sql}", result.sql.contains("box_no = ?"))
        assertNoInlineAnnotation(result.sql)
        assertTrue(
            "无别名形态应给「列名存疑」: ${result.degradations}",
            result.degradations.any { it.contains("列名存疑") },
        )
    }

    /** ④-c 无别名 + 属性不存在：同样保留原文并降级（不得因无别名而静默）。 */
    @Test
    fun test无别名属性不存在_可见降级() {
        val result = convert("FROM WmsInventory WHERE nope.x = :v", degraded)
        assertTrue("条件原文保留: ${result.sql}", result.sql.contains("nope.x = ?"))
        assertNoInlineAnnotation(result.sql)
        assertTrue(
            "应给「未映射」降级: ${result.degradations}",
            result.degradations.any { it.contains("未映射") && it.contains("nope.x") },
        )
    }

    // ------------------------------------------------------------------
    // ⑤ 两段式匹配：同名字段分属两个嵌入对象时各归各列
    // ------------------------------------------------------------------

    /**
     * ⑤ 两个嵌入对象各有一个 `createdTime`（`createInfo.createdTime` / `updateInfo.createdTime`）。
     *
     * 只按 `fieldName` 取首条的老口径会把后者渲染成 `x.updateInfo.create_time`（非法限定）；
     * 两段式按 `embeddedPath` 全路径匹配 ⇒ 各归各列，条件与列名都正确。
     */
    @Test
    fun test同名字段分属两个嵌入对象_各归各列() {
        val result = convert(
            "FROM WmsInventory x WHERE x.createInfo.createdTime = :a AND x.updateInfo.createdTime = :b",
            twinEmbedded,
        )
        assertTrue("createInfo 路径应落 create_time: ${result.sql}", result.sql.contains("x.create_time = ?"))
        assertTrue("updateInfo 路径应落 update_time: ${result.sql}", result.sql.contains("x.update_time = ?"))
        assertFalse(
            "第二个嵌入对象不得残留非法限定（x.updateInfo.…）: ${result.sql}",
            result.sql.contains("x.updateInfo."),
        )
        assertNoInlineAnnotation(result.sql)
        assertEquals("两条路径都命中列元数据，不该有降级: ${result.degradations}", emptyList<String>(), result.degradations)
    }
}
