package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-JpaCommaFromJoin Lane B：逗号式内连接（`FROM A a, B b`）的 SELECT 展开。
 *
 * 缺陷（用户实测，见 [HqlCommaFromInnerJoinReproTest]）：`SelectClauseExpander.parseAliasColumns`
 * 只登记 root 别名 + JOIN 别名，逗号列表项从不登记，且 `expand(sql, table)` 只有主表 TableInfo、
 * 拿不到副表列清单 → `SELECT b` 残留裸别名（MySQL `1054 Unknown column 'b'`），
 * `SELECT a, b` 只展开 `a`。
 *
 * 本类直接驱动 `SelectClauseExpander.expand(sql, tableA, mapOf("b" to tableB))`（纯 JUnit4，
 * 无平台依赖），钉住：逗号项别名登记、副表列清单来源、无元数据时的降级、`AS`/无别名项不误登记、
 * 显式 JOIN 与 DML/CTE/UNION 短路不回归。
 *
 * 末尾两条走 [HqlConverter] / [JpqlConverter] 的转换链。**注意**：逗号别名进入
 * `JpaAliasScope.byAlias` 由 kernel lane（`JpaAliasTableResolver`）负责，本 lane 不登记；
 * 因此这两条的断言写成「不残留裸别名」（`b.*` 降级与 `b.col` 展开两种产物都通过），
 * 待两 lane 合并后自动表现为真实列清单展开。
 */
class SelectClauseExpanderCommaJoinTest {

    private val wmsA = TableInfo(
        entityClassName = "WmsA",
        tableName = "Wms_A",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
        ),
    )

    private val wmsB = TableInfo(
        entityClassName = "WmsB",
        tableName = "wms_b",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
            ColumnInfo("asnCode", "asn_code"),
        ),
    )

    private val userTable = TableInfo(
        entityClassName = "UserEntity",
        tableName = "user_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("username", "username"),
            ColumnInfo("departmentId", "department_id"),
        ),
    )

    private val departmentTable = TableInfo(
        entityClassName = "Department",
        tableName = "department",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("name", "name"),
        ),
    )

    private fun expand(
        sql: String,
        table: TableInfo = wmsA,
        secondary: Map<String, TableInfo> = emptyMap(),
    ): String = SelectClauseExpander.expand(sql, table, secondary)

    // ------------------------------------------------------------------
    // 1. 逗号项别名登记 + 副表列清单来源
    // ------------------------------------------------------------------

    /** 两个别名都展开为**各自的**列清单，顺序按 TableInfo.columns，格式 `alias.col`。 */
    @Test
    fun `commaFrom_bothAliases_expandToTheirOwnColumns`() {
        val sql = "SELECT a, b FROM Wms_A a, wms_b b WHERE a.wms_id = ? AND b.asn_code = ?"
        assertEquals(
            "SELECT a.id, a.wms_id, b.id, b.wms_id, b.asn_code FROM Wms_A a, wms_b b " +
                "WHERE a.wms_id = ? AND b.asn_code = ?",
            expand(sql, wmsA, mapOf("b" to wmsB)),
        )
    }

    /** 只选副表别名：改前残留裸 `b`（MySQL 1054），改后展开为副表列清单。 */
    @Test
    fun `commaFrom_secondaryAliasOnly_expandsSecondaryColumns`() {
        val sql = "SELECT b FROM Wms_A a, wms_b b WHERE b.asn_code = ?"
        assertEquals(
            "SELECT b.id, b.wms_id, b.asn_code FROM Wms_A a, wms_b b WHERE b.asn_code = ?",
            expand(sql, wmsA, mapOf("b" to wmsB)),
        )
    }

    /** 展开不得污染 WHERE / FROM 区段（别名前缀在谓词里必须原样保留）。 */
    @Test
    fun `commaFrom_whereClauseUntouched`() {
        val sql = "SELECT b FROM Wms_A a, wms_b b WHERE a.wms_id = ? AND b.asn_code = ?"
        val expanded = expand(sql, wmsA, mapOf("b" to wmsB))
        assertTrue("WHERE 区段应逐字保留: $expanded", expanded.endsWith("FROM Wms_A a, wms_b b WHERE a.wms_id = ? AND b.asn_code = ?"))
    }

    /** DISTINCT 与逗号副表共存：DISTINCT 保留在列清单之前。 */
    @Test
    fun `commaFrom_distinct_keepsKeywordBeforeExpandedColumns`() {
        val sql = "SELECT DISTINCT a, b FROM Wms_A a, wms_b b"
        assertEquals(
            "SELECT DISTINCT a.id, a.wms_id, b.id, b.wms_id, b.asn_code FROM Wms_A a, wms_b b",
            expand(sql, wmsA, mapOf("b" to wmsB)),
        )
    }

    /** 无 SELECT 子句（隐式查询）仍只补主表列清单——既有口径不变，逗号项不参与补列。 */
    @Test
    fun `commaFrom_noSelectClause_prependsRootColumnsOnly`() {
        val sql = "FROM Wms_A a, wms_b b WHERE a.wms_id = ?"
        assertEquals(
            "SELECT a.id, a.wms_id FROM Wms_A a, wms_b b WHERE a.wms_id = ?",
            expand(sql, wmsA, mapOf("b" to wmsB)),
        )
    }

    // ------------------------------------------------------------------
    // 2. 无副表元数据 → 降级 alias.*（不残留裸别名）
    // ------------------------------------------------------------------

    /** 副表列元数据不可得：降级 `b.*` + 注释（注释回落主表实体名，旧文案逐字不变）。 */
    @Test
    fun `commaFrom_noSecondaryMetadata_degradesToStarWithComment`() {
        val sql = "SELECT b FROM Wms_A a, wms_b b WHERE b.asn_code = ?"
        assertEquals(
            "SELECT b.* /* 实体 WmsA 列信息未解析（检查继承链父类映射），降级为 b.* */ " +
                "FROM Wms_A a, wms_b b WHERE b.asn_code = ?",
            expand(sql, wmsA),
        )
    }

    /** 副表实体可解析但列空：注释用**副表**实体名（两档注释按副表元数据分派）。 */
    @Test
    fun `commaFrom_secondaryTableWithoutColumns_commentUsesSecondaryEntityName`() {
        val emptyB = TableInfo(entityClassName = "EmptyB", tableName = "empty_b", columns = emptyList())
        val sql = "SELECT b FROM Wms_A a, empty_b b"
        assertEquals(
            "SELECT b.* /* 实体 EmptyB 列信息未解析（检查继承链父类映射），降级为 b.* */ " +
                "FROM Wms_A a, empty_b b",
            expand(sql, wmsA, mapOf("b" to emptyB)),
        )
    }

    /** 降级分支同样不得残留裸别名（用户报障的直接判据）。 */
    @Test
    fun `commaFrom_degrades_neverLeavesBareAliasInFieldList`() {
        val expanded = expand("SELECT a, b FROM Wms_A a, wms_b b", wmsA)
        val fieldList = expanded.substringAfter("SELECT ").substringBefore(" FROM")
        val items = fieldList.split(",").map { it.trim() }
        assertFalse("SELECT 子句不得残留裸别名 b: $expanded", items.any { it == "b" })
        assertTrue("副表别名应至少带上限定符: $expanded", items.any { it.startsWith("b.") })
    }

    // ------------------------------------------------------------------
    // 3. 不误登记：AS 形态 / 无别名项 / JOIN 族关键字 / 派生表
    // ------------------------------------------------------------------

    /** `实体 AS 别名` 形态的逗号项同样登记。 */
    @Test
    fun `commaFrom_asAliasForm_expandsBothAliases`() {
        val sql = "SELECT a, b FROM Wms_A AS a, wms_b AS b"
        assertEquals(
            "SELECT a.id, a.wms_id, b.id, b.wms_id, b.asn_code FROM Wms_A AS a, wms_b AS b",
            expand(sql, wmsA, mapOf("b" to wmsB)),
        )
    }

    /** 无别名的逗号项（`FROM A a, B`）不登记任何别名——`SELECT B` 原样保留，不误展开。 */
    @Test
    fun `commaFrom_aliaslessItem_notRegistered`() {
        val sql = "SELECT B FROM Wms_A a, WmsB"
        assertEquals("无别名逗号项不得被登记为别名", sql, expand(sql, wmsA, mapOf("B" to wmsB)))
    }

    /** 未登记的标识符仍不展开（既有白名单口径：保守优先）。 */
    @Test
    fun `commaFrom_unknownIdentifier_notExpanded`() {
        val sql = "SELECT x, a FROM Wms_A a, wms_b b"
        assertEquals(
            "SELECT x, a.id, a.wms_id FROM Wms_A a, wms_b b",
            expand(sql, wmsA, mapOf("b" to wmsB)),
        )
    }

    /** JOIN 族关键字不得被当作逗号项别名（否则会产出 `SELECT left.id` 语法错）。 */
    @Test
    fun `commaFrom_joinKeywordNeverRegisteredAsAlias`() {
        val sql = "SELECT left, a FROM Wms_A a LEFT JOIN wms_b b ON b.id = a.id"
        val expanded = expand(sql, wmsA, mapOf("b" to wmsB))
        assertFalse("LEFT 不得被当别名展开: $expanded", expanded.contains("left.id"))
        assertTrue("主表别名仍应展开: $expanded", expanded.contains("SELECT left, a.id, a.wms_id FROM"))
    }

    /** 派生表项（`(` 开头）跳过，且括号内的逗号不参与顶层切分；其后的逗号项照常登记。 */
    @Test
    fun `commaFrom_derivedTableSkipped_parenCommaNotSplit`() {
        val sql = "SELECT a, b FROM Wms_A a, (SELECT id, name FROM t) x, wms_b b"
        val expanded = expand(sql, wmsA, mapOf("b" to wmsB))
        assertTrue("括号内逗号不得切分列表项: $expanded", expanded.contains("(SELECT id, name FROM t) x"))
        assertTrue("派生表别名 x 不得被展开: $expanded", !expanded.contains("x.id, x.name"))
        assertTrue("派生表之后的逗号项仍应登记: $expanded", expanded.contains("b.id, b.wms_id, b.asn_code"))
    }

    /** 逗号项与显式 JOIN 混排：两者都登记，各取自己的列清单。 */
    @Test
    fun `commaFrom_mixedWithExplicitJoin_allAliasesExpand`() {
        val sql = "SELECT a, b, d FROM Wms_A a, wms_b b JOIN department d ON d.id = a.id"
        val expanded = expand(sql, wmsA, mapOf("b" to wmsB, "d" to departmentTable))
        assertEquals(
            "SELECT a.id, a.wms_id, b.id, b.wms_id, b.asn_code, d.id, d.name " +
                "FROM Wms_A a, wms_b b JOIN department d ON d.id = a.id",
            expanded,
        )
    }

    // ------------------------------------------------------------------
    // 4. 显式 JOIN 回归（既有行为不变）
    // ------------------------------------------------------------------

    /** 既有形态：JOIN 副表无副表元数据 → 降级 `d.*` + 主表实体名注释（逐字不变）。 */
    @Test
    fun `explicitJoin_noSecondaryMetadata_degradesToStar_legacyText`() {
        val sql = "SELECT u, d FROM user_entity u LEFT JOIN department d ON d.id = u.department_id"
        assertEquals(
            "SELECT u.id, u.username, u.department_id, " +
                "d.* /* 实体 UserEntity 列信息未解析（检查继承链父类映射），降级为 d.* */ " +
                "FROM user_entity u LEFT JOIN department d ON d.id = u.department_id",
            expand(sql, userTable),
        )
    }

    /** JOIN 副表元数据可得（`byAlias` 有该别名）→ 取副表真实列清单，不再降级。 */
    @Test
    fun `explicitJoin_withSecondaryMetadata_expandsJoinedColumns`() {
        val sql = "SELECT u, d FROM user_entity u LEFT JOIN department d ON d.id = u.department_id"
        assertEquals(
            "SELECT u.id, u.username, u.department_id, d.id, d.name " +
                "FROM user_entity u LEFT JOIN department d ON d.id = u.department_id",
            expand(sql, userTable, mapOf("d" to departmentTable)),
        )
    }

    /** 主表列空（继承链两档注释）不回归。 */
    @Test
    fun `rootEmptyColumns_twoTierComment_unchanged`() {
        val emptyRoot = TableInfo(entityClassName = "EmptyEntity", tableName = "empty_table", columns = emptyList())
        assertEquals(
            "SELECT u.* /* 实体 EmptyEntity 列信息未解析（检查继承链父类映射），降级为 u.* */ FROM empty_table u",
            expand("SELECT u FROM empty_table u", emptyRoot),
        )
    }

    // ------------------------------------------------------------------
    // 5. 短路边界（DML / CTE / UNION）不受影响
    // ------------------------------------------------------------------

    @Test
    fun `shortCircuit_delete_untouched`() {
        val sql = "DELETE FROM Wms_A a, wms_b b"
        assertEquals(sql, expand(sql, wmsA, mapOf("b" to wmsB)))
    }

    @Test
    fun `shortCircuit_update_untouched`() {
        val sql = "UPDATE Wms_A a SET a.wms_id = ?"
        assertEquals(sql, expand(sql, wmsA, mapOf("b" to wmsB)))
    }

    @Test
    fun `shortCircuit_insertSelect_untouched`() {
        val sql = "INSERT INTO t(a) SELECT a FROM Wms_A a"
        assertEquals(sql, expand(sql, wmsA, mapOf("b" to wmsB)))
    }

    @Test
    fun `shortCircuit_cte_untouched`() {
        val sql = "WITH c AS (SELECT 1) SELECT a, b FROM Wms_A a, wms_b b"
        assertEquals(sql, expand(sql, wmsA, mapOf("b" to wmsB)))
    }

    @Test
    fun `shortCircuit_union_untouched`() {
        val sql = "SELECT a FROM Wms_A a UNION SELECT b FROM wms_b b"
        assertEquals(sql, expand(sql, wmsA, mapOf("b" to wmsB)))
    }

    // ------------------------------------------------------------------
    // 6. 转换链（HqlConverter / JpqlConverter 传 scope.byAlias）
    // ------------------------------------------------------------------

    /**
     * HQL 转换链：`SELECT a, b FROM WmsA a, WmsB b` 的 SELECT 子句不得残留裸别名 `b`。
     *
     * 断言对「逗号别名是否已进 `JpaAliasScope.byAlias`」不敏感：kernel lane 未合并时产物是
     * `b.*` 降级，合并后是 `b.id, b.wms_id, b.asn_code`——两态都满足本条（真正的裸别名两种都不满足）。
     */
    @Test
    fun `hqlConverter_commaFromSelectSecondaryAlias_noBareAliasLeak`() {
        val result = HqlConverter.convertWithEntityResolver(
            "SELECT a, b FROM WmsA a, WmsB b WHERE b.asnCode = :y",
            wmsA,
        ) { name -> if (name == "WmsB") wmsB else null }
        assertNoBareAliasInFieldList(result.sql, "b")
        assertTrue("主表别名应展开为列清单: ${result.sql}", result.sql.startsWith("SELECT a.id, a.wms_id, b."))
    }

    /** JPQL 转换链同形：与 HQL 链共用展开器，同样不得残留裸别名。 */
    @Test
    fun `jpqlConverter_commaFromSelectSecondaryAlias_noBareAliasLeak`() {
        val result = JpqlConverter.convert(
            "SELECT a, b FROM WmsA a, WmsB b WHERE b.asnCode = :y",
            wmsA,
        )
        assertNoBareAliasInFieldList(result.sql, "b")
        assertTrue("主表别名应展开为列清单: ${result.sql}", result.sql.startsWith("SELECT a.id, a.wms_id, b."))
    }

    /** SELECT 字段清单中不得出现裸别名（`alias.col` 与 `alias.*` 都算已限定）。 */
    private fun assertNoBareAliasInFieldList(sql: String, alias: String) {
        val fieldList = sql.substringAfter("SELECT ").substringBefore(" FROM")
        val items = fieldList.split(",").map { it.trim() }
        assertFalse("SELECT 子句不得残留裸别名 $alias: $sql", items.any { it == alias })
        assertTrue("别名 $alias 应至少带上限定符: $sql", items.any { it.startsWith("$alias.") })
    }
}
