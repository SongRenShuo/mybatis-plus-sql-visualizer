package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * T-JpaCommaFromJoin 复现锚点：**逗号式内连接**（`FROM A a, B b`，隐式 JOIN）时，
 * FROM 列表里的**第二个实体/别名**未进入别名作用域，导致：
 *  1. 副表实体名不替换为表名（`WmsB` 原样残留，应为 `wms_b`）；
 *  2. 副表别名属性被错误地「借用根表列清单」映射（`b.wmsId → b.wms_id` 只是碰巧同名；
 *     若副表列名与根表不同则给出**错误列名**），根表没有的属性则报「未映射」保留原文
 *     （`b.asnCode` 不映射为 `b.asn_code`）；
 *  3. `SELECT b` 副表别名不展开（残留裸别名 `b`，MySQL 报 1054）。
 *
 * 真实产物（2026-12-14 用 demo 形态 20 / 手搓夹具实测，见开发计划
 * `docs/开发计划/20261214-1650-T-JpaCommaFromJoin-...md` §复现）：
 * ```
 * 输入 SELECT * FROM WmsA a, WmsB b WHERE a.wmsId=:x AND b.wmsId=:x
 * 产物 SELECT * FROM Wms_A a, WmsB b WHERE a.wms_id = ? AND b.wms_id = ?   // WmsB 未换表
 * 输入 SELECT a, b FROM WmsA a, WmsB b WHERE b.asnCode=:y
 * 产物 SELECT a.id, a.wms_id, b FROM Wms_A a, WmsB b WHERE b.asnCode = ?   // b 未展开、asnCode 未映射
 * 对照 SELECT a FROM WmsA a JOIN WmsB b ON a.id=b.id WHERE b.asnCode=:y
 * 产物 SELECT ... JOIN wms_b b ON ... WHERE b.asn_code = ?                 // 显式 JOIN 全对
 * ```
 *
 * 根因：`JpaAliasTableResolver.TABLE_REFERENCE` / `JpaFromEntityMapper.ENTITY_REFERENCE` /
 * `SelectClauseExpander.parseAliasColumns` 三处扫描器都只认 `FROM|JOIN <ident>`，不解析
 * 逗号分隔的 FROM 列表项（该限制在 `JpaAliasTableResolver` KDoc 里被显式记为「已接受的边界」）。
 *
 * 因此下面三条「期望正确产物」用例在修复前**必须红**，先 `@Ignore` 钉为验收契约；
 * T-JpaCommaFromJoin 修复转绿时去掉 `@Ignore`。最后一条「显式 JOIN 对照」今天即为绿，作回归护栏。
 */
class HqlCommaFromInnerJoinReproTest {

    private val wmsA = TableInfo(
        entityClassName = "WmsA",
        tableName = "Wms_A",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
        ),
    )

    /** 副表：真实表名 `wms_b`；`wmsId` 与根表同名列，`asnCode` 是根表没有的列（暴露「借用根表」与「未映射」）。 */
    private val wmsB = TableInfo(
        entityClassName = "WmsB",
        tableName = "wms_b",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
            ColumnInfo("asnCode", "asn_code"),
        ),
    )

    private fun convert(hql: String): HqlConverter.Result =
        HqlConverter.convertWithEntityResolver(hql, wmsA) { name -> if (name == "WmsB") wmsB else null }

    @Ignore("T-JpaCommaFromJoin 修复前为红：副表实体名未替换表名")
    @Test
    fun `commaFrom_secondaryEntity_mappedToTableName`() {
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.wmsId = :x")
        assertTrue("副表实体名 WmsB 应替换为表名 wms_b，实际：${r.sql}", r.sql.contains("wms_b b"))
        assertTrue("首表实体名 WmsA 应替换为表名 Wms_A，实际：${r.sql}", r.sql.contains("Wms_A a"))
    }

    @Ignore("T-JpaCommaFromJoin 修复前为红：副表别名属性未按副表列清单映射")
    @Test
    fun `commaFrom_secondaryAliasProperty_mappedBySecondaryColumns`() {
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.asnCode = :y")
        assertTrue("副表属性 b.asnCode 应映射为 b.asn_code，实际：${r.sql}", r.sql.contains("b.asn_code"))
    }

    @Ignore("T-JpaCommaFromJoin 修复前为红：SELECT 副表别名未展开为列清单")
    @Test
    fun `commaFrom_selectSecondaryAlias_expandsToColumnList`() {
        val r = convert("SELECT a, b FROM WmsA a, WmsB b WHERE b.asnCode = :y")
        assertEquals(
            "SELECT a.id, a.wms_id, b.id, b.wms_id, b.asn_code FROM Wms_A a, wms_b b WHERE b.asn_code = ?",
            r.sql,
        )
    }

    /**
     * 回归对照（今天即绿）：显式 `JOIN <实体> <别名>` 的副表映射一直是正常的——
     * 表名替换、`b.asnCode → asn_code` 都对。修复逗号列表时不得破坏这条既有能力。
     */
    @Test
    fun `explicitJoin_secondaryEntity_regressionGuard`() {
        val r = convert("SELECT a FROM WmsA a JOIN WmsB b ON a.id = b.id WHERE b.asnCode = :y")
        assertTrue("显式 JOIN 副表应换表名 wms_b，实际：${r.sql}", r.sql.contains("JOIN wms_b b"))
        assertTrue("显式 JOIN 副表属性应映射 asn_code，实际：${r.sql}", r.sql.contains("b.asn_code"))
    }
}
