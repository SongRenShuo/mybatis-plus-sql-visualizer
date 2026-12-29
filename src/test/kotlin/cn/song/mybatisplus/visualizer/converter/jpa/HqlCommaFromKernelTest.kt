package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-JpaCommaFromJoin **内核 lane** 单测：逗号式内连接（`FROM WmsA a, WmsB b`）的
 * 表引用解析 + 别名作用域 + 实体名替换。
 *
 * 覆盖（对应开发计划 §四 A 中属于内核的部分）：
 *  1. 逗号两表：副表表名替换 + 副表属性按副表列清单映射 + 根表属性照旧；
 *  2. `SELECT *` 形态（不展开，但两表都换表名）；
 *  3. 三表逗号 + `AS` 别名、以及**无别名**逗号（`FROM WmsA, WmsB WHERE WmsA.wmsId = WmsB.wmsId`）；
 *  4. 副表实体解析失败：别名进 `knownQualifiers` → 属性**不借用根表列**、保留原文并产出
 *     「副表实体元数据缺失」降级；
 *  5. 字面量内 `'from WmsC c'` 不被替换（掩码口径）；
 *  6. 显式 `JOIN` 回归不破；
 *  7. 幂等（`convert(convert(x))` 稳定）；
 *  8. [JpaFromClauseParser] 自身的口径：逗号项顺序、子查询内 `JOIN` 覆盖面、派生表项跳过。
 *
 * **不在本 lane 断言**：`SELECT b` 展开为副表列清单（依赖 `SelectClauseExpander` 副表列来源，
 * 由另一 lane 负责，见 `HqlCommaFromInnerJoinReproTest` 的第三条用例）。
 */
class HqlCommaFromKernelTest {

    private val wmsA = TableInfo(
        entityClassName = "WmsA",
        tableName = "Wms_A",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
        ),
    )

    /** 副表：真实表名 `wms_b`；`wmsId` 与根表同名（暴露「借用根表列」），`asnCode` 是根表没有的列。 */
    private val wmsB = TableInfo(
        entityClassName = "WmsB",
        tableName = "wms_b",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
            ColumnInfo("asnCode", "asn_code"),
        ),
    )

    private val wmsC = TableInfo(
        entityClassName = "WmsC",
        tableName = "wms_c",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("cCode", "c_code"),
        ),
    )

    /**
     * 实体解析器：按**实体名**命中；表名同样命中是因为幂等复跑时 FROM 里已是表名
     * （`FROM Wms_A a, wms_b b`），那条用例要的是「产物再跑一遍逐字不变」。
     */
    private fun resolve(name: String): TableInfo? = when (name) {
        "WmsA", "Wms_A" -> wmsA
        "WmsB", "wms_b" -> wmsB
        "WmsC", "wms_c" -> wmsC
        else -> null
    }

    private fun convert(hql: String, resolveEntity: (String) -> TableInfo? = ::resolve): HqlConverter.Result =
        HqlConverter.convertWithEntityResolver(hql, wmsA, resolveEntity = resolveEntity)

    // ------------------------------------------------------------------
    // 1. 逗号两表：副表换表名 + 副表属性映射 + 根表属性照旧
    // ------------------------------------------------------------------

    @Test
    fun `commaFrom_secondaryTableRenamed_andBothAliasesMapped`() {
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.asnCode = :y")
        assertEquals(
            "副表应换表名、副表属性按副表列清单映射、根表属性照旧",
            "SELECT * FROM Wms_A a, wms_b b WHERE a.wms_id = ? AND b.asn_code = ?",
            r.sql,
        )
        assertTrue("无降级", r.degradations.isEmpty())
    }

    // ------------------------------------------------------------------
    // 2. `SELECT *` 形态
    // ------------------------------------------------------------------

    @Test
    fun `commaFrom_selectStar_notExpandedButBothTablesRenamed`() {
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.wmsId = :x")
        assertEquals(
            "`SELECT *` 不展开，但两表都换表名",
            "SELECT * FROM Wms_A a, wms_b b WHERE a.wms_id = ? AND b.wms_id = ?",
            r.sql,
        )
    }

    // ------------------------------------------------------------------
    // 3. 三表逗号（含 AS 别名）/ 无别名逗号
    // ------------------------------------------------------------------

    @Test
    fun `commaFrom_threeTables_withAsAlias_allMapped`() {
        val r = convert(
            "SELECT * FROM WmsA a, WmsB AS b, WmsC c " +
                "WHERE a.wmsId = :x AND b.asnCode = :y AND c.cCode = :z",
        )
        assertEquals(
            "三表逗号项全部换表名；`AS` 别名原样保留",
            "SELECT * FROM Wms_A a, wms_b AS b, wms_c c " +
                "WHERE a.wms_id = ? AND b.asn_code = ? AND c.c_code = ?",
            r.sql,
        )
    }

    @Test
    fun `commaFrom_noAliasItems_qualifiedByEntityNameStillMapped`() {
        val r = convert("SELECT * FROM WmsA, WmsB WHERE WmsA.wmsId = WmsB.wmsId")
        assertEquals(
            "无别名逗号项：实体名限定符同样按各自列清单映射（副表不再借用根表列）",
            "SELECT * FROM Wms_A, wms_b WHERE Wms_A.wms_id = wms_b.wms_id",
            r.sql,
        )
    }

    // ------------------------------------------------------------------
    // 4. 副表实体解析失败：不借用根表列 + 降级
    // ------------------------------------------------------------------

    @Test
    fun `commaFrom_secondaryEntityUnresolved_degradesWithoutBorrowingRootColumns`() {
        // 只有根实体可解析：副表 `WmsB` 的元数据缺失
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE b.wmsId = :x AND b.asnCode = :y") { name ->
            if (name == "WmsA" || name == "Wms_A") wmsA else null
        }
        assertFalse(
            "副表别名 `b` 已声明却解析不出，绝不能借用根表列清单产出 b.wms_id（会静默错列）：${r.sql}",
            r.sql.contains("b.wms_id"),
        )
        assertFalse("副表属性同样不得被猜成 b.asn_code：${r.sql}", r.sql.contains("b.asn_code"))
        assertTrue(
            "属性保留原文：${r.sql}",
            r.sql.contains("b.wmsId = ?") && r.sql.contains("b.asnCode = ?"),
        )
        assertTrue("副表实体名无元数据时不猜表名：${r.sql}", r.sql.contains("WmsB b"))
        assertTrue(
            "应产出「副表实体元数据缺失」降级：${r.degradations}",
            r.degradations.any { it.contains("副表实体元数据缺失") },
        )
    }

    // ------------------------------------------------------------------
    // 5. 字面量内 `from ...` 不被替换
    // ------------------------------------------------------------------

    @Test
    fun `commaFrom_literalFromTextNotRewritten`() {
        val r = convert(
            "SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.asnCode = 'from WmsC c'",
        )
        assertTrue("字面量内的 `from WmsC c` 必须逐字不变：${r.sql}", r.sql.contains("'from WmsC c'"))
        assertFalse("字面量内的实体名不得被替换成表名：${r.sql}", r.sql.contains("'from wms_c"))
        assertTrue("逗号项本身照常替换：${r.sql}", r.sql.contains("wms_b b"))
        assertEquals(
            "字面量逐字保留，逗号项与副表属性照常替换/映射（字面量里的 `from WmsC c` 不产生第三条表引用）",
            "SELECT * FROM Wms_A a, wms_b b WHERE a.wms_id = ? AND b.asn_code = 'from WmsC c'",
            r.sql,
        )
    }

    // ------------------------------------------------------------------
    // 6. 显式 JOIN 回归
    // ------------------------------------------------------------------

    @Test
    fun `explicitJoin_regressionGuard`() {
        val r = convert("SELECT a FROM WmsA a JOIN WmsB b ON a.id = b.id WHERE b.asnCode = :y")
        assertEquals(
            "显式 JOIN 副表映射不得回归",
            "SELECT a.id, a.wms_id FROM Wms_A a JOIN wms_b b ON a.id = b.id WHERE b.asn_code = ?",
            r.sql,
        )
    }

    @Test
    fun `commaFromMixedWithExplicitJoin_allTablesMapped`() {
        val r = convert(
            "SELECT * FROM WmsA a, WmsB b JOIN WmsC c ON b.id = c.id WHERE b.asnCode = :y AND c.cCode = :z",
        )
        assertEquals(
            "逗号项与显式 JOIN 混排：三张表都要换表名、别名属性都要映射",
            "SELECT * FROM Wms_A a, wms_b b JOIN wms_c c ON b.id = c.id " +
                "WHERE b.asn_code = ? AND c.c_code = ?",
            r.sql,
        )
    }

    // ------------------------------------------------------------------
    // 7. 幂等
    // ------------------------------------------------------------------

    @Test
    fun `commaFrom_convertTwice_isStable`() {
        val first = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.asnCode = :y")
        val second = convert(first.sql)
        assertEquals("二次转换产物必须逐字稳定", first.sql, second.sql)
    }

    // ------------------------------------------------------------------
    // 8. 解析器自身口径
    // ------------------------------------------------------------------

    @Test
    fun `parser_commaItemsInFromOrder_withKeywordJoinItems`() {
        val refs = JpaFromClauseParser.parse(
            "select * from WmsA a, WmsB AS b, WmsC c where a.id = b.id",
        )
        assertEquals(
            listOf("WmsA" to "a", "WmsB" to "b", "WmsC" to "c"),
            refs.map { it.entityName to it.alias },
        )
        assertTrue("FROM 区段项都不是 JOIN 项", refs.none { it.isJoin })
    }

    @Test
    fun `parser_keepsJoinCoverageIncludingSubquery`() {
        val refs = JpaFromClauseParser.parse(
            "select a from WmsA a where exists (select 1 from WmsB b join WmsC c on b.id = c.id)",
        )
        assertEquals(
            "括号内子查询的 FROM/JOIN 仍在覆盖面内（既有语义）",
            listOf("WmsA" to "a", "WmsB" to "b", "WmsC" to "c"),
            refs.map { it.entityName to it.alias },
        )
        assertEquals("只有 JOIN 关键字项标记 isJoin", listOf("WmsC"), refs.filter { it.isJoin }.map { it.entityName })
    }

    @Test
    fun `parser_skipsDerivedTableItem`() {
        val refs = JpaFromClauseParser.parse("select * from (select id from WmsA) t, WmsB b where t.id = b.id")
        assertTrue("派生表项被跳过（别名 t 不是表引用）", refs.none { it.alias == "t" })
        assertEquals("逗号项 WmsB 仍解析出来", "b", refs.first { it.entityName == "WmsB" }.alias)
    }

    @Test
    fun `parser_clauseKeywordIsNotTakenAsAlias`() {
        val refs = JpaFromClauseParser.parse("from WmsA where WmsA.wmsId = 1")
        assertEquals(listOf("WmsA" to null), refs.map { it.entityName to it.alias })
    }

    @Test
    fun `parser_literalFromTextIgnored`() {
        val refs = JpaFromClauseParser.parse("select * from WmsA a where a.note = 'from WmsB b'")
        assertEquals(listOf("WmsA" to "a"), refs.map { it.entityName to it.alias })
    }
}
