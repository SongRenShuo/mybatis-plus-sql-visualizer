package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BB-0006 回归用例：JPA 派生查询的 OrderBy 子句拆分。
 *
 * 缺陷：`PartTreeParser.splitOrderByParts` 只把 `And` / `Or` 当分隔符，
 * 完全不认识 `Asc` / `Desc` 之后紧跟下一属性的边界，导致
 *  - 多列排序被合成单列伪属性：`findByStateOrderByScoreDescIdAsc`
 *    → 尾缀判 `Asc` → 属性 `ScoreDescId` → `ORDER BY score_desc_id ASC`（实体无此列）；
 *  - 属性名中段的 `Or` / `And` 被无条件吃掉：`PurchaseOrderDesc` → `purchase` + `der`。
 *
 * 断言方式：
 *  - 排序项列表按 `属性 方向` 渲染成字符串后整体比对，失败信息里能直接看到真实产物；
 *  - 关键用例再下钻到 [DerivedQueryConverter] + [SqlGenerator]，断言最终 ORDER BY 片段；
 *  - 同时收录既有写法（`LastNameAscAndFirstNameDesc`、单列 `ScoreDesc`、无 OrderBy）
 *    作为回归护栏。
 */
class PartTreeOrderBySplitTest {

    /** 报告同构夹具：实体只有 score / id 两个参与排序的字段。 */
    private val stateTable = TableInfo(
        entityClassName = "OrderState",
        tableName = "order_state",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("score", "score"),
            ColumnInfo("state", "state"),
            ColumnInfo("purchaseOrder", "purchase_order"),
            ColumnInfo("orderNumber", "order_number"),
            ColumnInfo("androidVersion", "android_version"),
        ),
    )

    /** 把解析出的排序项渲染成 `属性 方向` 串，便于整体断言 + 失败时看到真实值。 */
    private fun renderOrderBy(methodName: String): String =
        PartTreeParser.parse(methodName).orderBy.joinToString(", ") { "${it.propertyPath} ${it.direction}" }

    /** 派生查询 → 最终 SQL 文本（走真实转换链）。 */
    private fun renderSql(methodName: String): String {
        val partTree = PartTreeParser.parse(methodName)
        val statement = DerivedQueryConverter.convert(partTree, stateTable) as SelectStatement
        return SqlGenerator.generate(statement)
    }

    // ========================================================================
    // A. 报告主诉：多列排序被合成单列伪属性
    // ========================================================================

    @Test
    fun `BB0006_A1_ScoreDescIdAsc_应拆成两列排序`() {
        assertEquals(
            "findByStateOrderByScoreDescIdAsc 应为 [score DESC, id ASC]",
            "score DESC, id ASC",
            renderOrderBy("findByStateOrderByScoreDescIdAsc"),
        )
    }

    @Test
    fun `BB0006_A2_ScoreAscIdDesc_应拆成两列排序`() {
        assertEquals(
            "findByStateOrderByScoreAscIdDesc 应为 [score ASC, id DESC]",
            "score ASC, id DESC",
            renderOrderBy("findByStateOrderByScoreAscIdDesc"),
        )
    }

    @Test
    fun `BB0006_A3_三列排序_DescAscDesc_应拆成三列`() {
        assertEquals(
            "findByStateOrderByScoreDescIdAscPurchaseOrderDesc 应为三列",
            "score DESC, id ASC, purchaseOrder DESC",
            renderOrderBy("findByStateOrderByScoreDescIdAscPurchaseOrderDesc"),
        )
    }

    // ========================================================================
    // B. 报告主诉：属性名被 Or / And 切碎
    // ========================================================================

    @Test
    fun `BB0006_B1_属性名含Or_PurchaseOrderDesc`() {
        // 报告原文写的是 `findByPurchaseOrderDesc`；但无 OrderBy 关键字时 Spring Data 语义
        // 就是「属性 purchaseOrderDesc」，故这里用带 OrderBy 的真实形态复现拆分缺陷。
        assertEquals(
            "OrderByPurchaseOrderDesc 应为单列 [purchaseOrder DESC]",
            "purchaseOrder DESC",
            renderOrderBy("findByStateOrderByPurchaseOrderDesc"),
        )
    }

    @Test
    fun `BB0006_B2_属性名中段含And_SortedAndroidDesc`() {
        // 合成属性名（现实实体里中段含 And 的驼峰名少见，但报告主张「没判断 And 后是否大写」）
        assertEquals(
            "OrderBySortedAndroidDesc 应为单列 [sortedAndroid DESC]",
            "sortedAndroid DESC",
            renderOrderBy("findByStateOrderBySortedAndroidDesc"),
        )
    }

    @Test
    fun `BB0006_B3_属性名以Or开头_OrderNumberAsc`() {
        // 报告称 `OrderNumber` 的「开头被当连接词吞掉」——核实点：开头位置是否真的被吞
        assertEquals(
            "OrderByOrderNumberAsc 应为单列 [orderNumber ASC]",
            "orderNumber ASC",
            renderOrderBy("findByStateOrderByOrderNumberAsc"),
        )
    }

    @Test
    fun `BB0006_B4_属性名以And开头_AndroidVersionDesc`() {
        assertEquals(
            "OrderByAndroidVersionDesc 应为单列 [androidVersion DESC]",
            "androidVersion DESC",
            renderOrderBy("findByStateOrderByAndroidVersionDesc"),
        )
    }

    @Test
    fun `BB0006_B5_谓词位置OrderNumber_不被Or切碎`() {
        val tree = PartTreeParser.parse("findByOrderNumberAndState")
        assertEquals(1, tree.predicates.size)
        assertEquals(2, tree.predicates[0].conditions.size)
        assertEquals("orderNumber", tree.predicates[0].conditions[0].propertyPath)
        assertEquals("state", tree.predicates[0].conditions[1].propertyPath)
    }

    @Test
    fun `BB0006_B6_谓词位置AndroidVersion_不被And切碎`() {
        val tree = PartTreeParser.parse("findByAndroidVersion")
        assertEquals(1, tree.predicates[0].conditions.size)
        assertEquals("androidVersion", tree.predicates[0].conditions[0].propertyPath)
    }

    @Test
    fun `BB0006_B7_报告字面示例findByPurchaseOrderDesc_实为谓词不是排序`() {
        // 报告原文把 `findByPurchaseOrderDesc` 当成「单列排序」示例；但该方法名里没有
        // OrderBy 关键字，Spring Data 语义下它是「属性 purchaseOrderDesc 的等值条件」。
        // 这里记录真实解析结果，用于判定报告示例写法是否精确。
        val tree = PartTreeParser.parse("findByPurchaseOrderDesc")
        assertTrue("无 OrderBy 关键字时排序项应为空: ${tree.orderBy}", tree.orderBy.isEmpty())
        assertEquals(1, tree.predicates.size)
        assertEquals(
            "无 OrderBy 时应按属性 purchaseOrderDesc 处理",
            "purchaseOrderDesc",
            tree.predicates[0].conditions[0].propertyPath,
        )
    }

    // ========================================================================
    // C. 既有写法回归护栏（必须始终通过）
    // ========================================================================

    @Test
    fun `BB0006_C1_单列ScoreDesc`() {
        assertEquals("score DESC", renderOrderBy("findByStateOrderByScoreDesc"))
    }

    @Test
    fun `BB0006_C2_既有写法_LastNameAscAndFirstNameDesc`() {
        assertEquals(
            "既有 And 连接写法必须保持两列",
            "lastName ASC, firstName DESC",
            renderOrderBy("findByStatusOrderByLastNameAscAndFirstNameDesc"),
        )
    }

    @Test
    fun `BB0006_C3_既有写法_Or连接排序`() {
        assertEquals(
            "既有 Or 连接写法必须保持两列",
            "lastName DESC, firstName ASC",
            renderOrderBy("findByStatusOrderByLastNameDescOrFirstNameAsc"),
        )
    }

    @Test
    fun `BB0006_C4_默认升序_无方向后缀`() {
        assertEquals("createdAt ASC", renderOrderBy("findByStatusOrderByCreatedAt"))
    }

    @Test
    fun `BB0006_C5_连续大写缩写属性_URLPath`() {
        assertEquals("URLPath DESC", renderOrderBy("findByNameOrderByURLPathDesc"))
    }

    @Test
    fun `BB0006_C6_无OrderBy_派生查询回归`() {
        val tree = PartTreeParser.parse("findByStateAndScoreGreaterThan")
        assertTrue("无 OrderBy 时排序项应为空: ${tree.orderBy}", tree.orderBy.isEmpty())
        assertEquals(1, tree.predicates.size)
        assertEquals(2, tree.predicates[0].conditions.size)
        assertEquals("state", tree.predicates[0].conditions[0].propertyPath)
        assertEquals("score", tree.predicates[0].conditions[1].propertyPath)
        assertEquals(PartType.GREATER_THAN, tree.predicates[0].conditions[1].type)
    }

    // ========================================================================
    // D. 下钻到 SQL：复现「合成不存在的列」
    // ========================================================================

    @Test
    fun `BB0006_D1_SQL_ScoreDescIdAsc_不得产出伪列score_desc_id`() {
        val sql = renderSql("findByStateOrderByScoreDescIdAsc")
        assertFalse("不得合成不存在的列 score_desc_id: $sql", sql.contains("score_desc_id"))
        assertTrue("应为两列排序: $sql", sql.contains("ORDER BY score DESC, id ASC"))
    }

    @Test
    fun `BB0006_D2_SQL_PurchaseOrderDesc_不得切成purchase与der`() {
        val sql = renderSql("findByStateOrderByPurchaseOrderDesc")
        assertTrue("应为单列 purchase_order DESC: $sql", sql.contains("ORDER BY purchase_order DESC"))
        assertFalse("不得出现被切碎的 purchase 列: $sql", sql.contains("purchase ASC"))
    }
}
