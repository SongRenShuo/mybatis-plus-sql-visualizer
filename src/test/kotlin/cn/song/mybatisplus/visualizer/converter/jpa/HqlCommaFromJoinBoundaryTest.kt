package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-JpaCommaFromJoin **边界/回归护栏**——本文件全部用例在**修复前即为绿**，
 * 修复后必须继续绿（改红 = 修复动作踩到了既有能力）。
 *
 * 与复现锚点 [HqlCommaFromInnerJoinReproTest] 的分工：
 *  - 那份文件钉的是「**该修好的东西**」（逗号副表换表名 / 副表属性映射 / `SELECT b` 展开），
 *    修复前以 `@Ignore` 挂红；
 *  - 本文件钉的是「**不该被碰坏的东西**」——逗号 FROM 列表的修复要动
 *    `JpaAliasTableResolver` / `JpaFromEntityMapper` / `SelectClauseExpander` 三处扫描器，
 *    而这三处同时服务显式 JOIN、子查询、隐式 `SELECT`、参数替换与字面量保护。
 *    这里逐条把那些**今天已经正确**的产物锁住，防止「补逗号」顺手改坏别的形态。
 *
 * 因此断言口径刻意只写「与修复无关的不变量」：
 *  - `SELECT *` 恒不展开（逗号副表换不换表名都不该让它变成列清单）；
 *  - 显式 `JOIN` / `LEFT JOIN` 副表映射（表名 + 属性）逐字不变；
 *  - 二次转换幂等（`convert(convert(x))` 与 `convert(x)` 逐字相同）；
 *  - 单引号字面量里的 `from WmsB` 原样保留（逗号解析器不得从字面量里认表）；
 *  - 派生表 `FROM (SELECT ...) sub` 作为 FROM 列表项原样跳过、不被当表引用；
 *  - 参数侧（`inClauseParams` / `placeholderParamNames` / `?` 个数）不受逗号列表影响；
 *  - **UI-1203-04 红线**：属性映射降级只进 `Result.degradations`，**绝不写进 SQL**，
 *    且解析不出列的条件**保留原文**（条件不许静默消失）。
 *
 * 夹具沿用 [HqlCommaFromInnerJoinReproTest] 的同一套手搓 TableInfo（`WmsA` / `WmsB`）加一张 `WmsC`
 * 供显式 JOIN 混排使用；`HqlConverter.convertWithEntityResolver` 注入形态免 PSI / 索引依赖。
 */
class HqlCommaFromJoinBoundaryTest {

    /** 根实体：真实表名 `Wms_A`。 */
    private val wmsA = TableInfo(
        entityClassName = "WmsA",
        tableName = "Wms_A",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
        ),
    )

    /** 逗号列表里的副表：真实表名 `wms_b`（与根表 `Wms_A` 大小写风格刻意不同，便于区分谁被替换）。 */
    private val wmsB = TableInfo(
        entityClassName = "WmsB",
        tableName = "wms_b",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("wmsId", "wms_id"),
            ColumnInfo("asnCode", "asn_code"),
        ),
    )

    /** 显式 JOIN 的副表（对照用）：真实表名 `wms_c`。 */
    private val wmsC = TableInfo(
        entityClassName = "WmsC",
        tableName = "wms_c",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("regionCode", "region_code"),
        ),
    )

    private fun convert(hql: String): HqlConverter.Result =
        HqlConverter.convertWithEntityResolver(hql, wmsA) { name ->
            when (name) {
                "WmsB" -> wmsB
                "WmsC" -> wmsC
                else -> null
            }
        }

    // ------------------------------------------------------------------
    // 1. `SELECT *` 恒不展开（逗号列表不影响展开器的「非裸别名不展开」判定）
    // ------------------------------------------------------------------

    /**
     * `SELECT *` 保持通配：逗号 FROM 列表修好后 `*` 仍是 `*`（不得被展开成列清单），
     * 根实体表名与根别名属性映射照旧。
     *
     * 注：本用例**不断言**副表 `WmsB` 是否已换表名——那是 [HqlCommaFromInnerJoinReproTest]
     * 的修复目标（修复前为红）；此处只钉「与修复无关的那一半」。
     */
    @Test
    fun `selectStar_isNeverExpanded_rootMappingUnaffected`() {
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.wmsId = :x")
        assertTrue("SELECT * 应原样保留通配，实际：${r.sql}", r.sql.startsWith("SELECT * FROM "))
        assertFalse("SELECT * 不应被展开为列清单，实际：${r.sql}", r.sql.contains("a.id"))
        assertTrue("根实体应换表名 Wms_A，实际：${r.sql}", r.sql.contains("FROM Wms_A a"))
        assertTrue("根别名属性应映射为 wms_id，实际：${r.sql}", r.sql.contains("a.wms_id = ?"))
        // 副表同名属性（`wmsId` 与根表同名）今天因「借用根表列清单」碰巧给出正确列名，
        // 修复后由副表列清单给出同一列名——两种路径产物一致，故可安全钉住
        assertTrue("副表同名属性应映射为 wms_id，实际：${r.sql}", r.sql.contains("b.wms_id = ?"))
        assertEquals("参数占位符个数应与命名参数个数一致，实际：${r.sql}", 2, r.sql.count { it == '?' })
    }

    // ------------------------------------------------------------------
    // 2. 显式 JOIN 回归（含与逗号列表混排）
    // ------------------------------------------------------------------

    /** 显式 `JOIN <实体> <别名>` 副表映射：表名替换 + 属性映射，逐字不变。 */
    @Test
    fun `explicitJoin_secondaryEntityAndProperty_unchanged`() {
        val r = convert("SELECT a FROM WmsA a JOIN WmsB b ON a.id = b.id WHERE b.asnCode = :y")
        assertTrue("显式 JOIN 副表应换表名 wms_b，实际：${r.sql}", r.sql.contains("JOIN wms_b b"))
        assertTrue("显式 JOIN 副表属性应映射为 asn_code，实际：${r.sql}", r.sql.contains("b.asn_code = ?"))
        assertTrue("根别名应展开为列清单，实际：${r.sql}", r.sql.contains("SELECT a.id, a.wms_id FROM "))
    }

    /** `LEFT JOIN` 同族形态（JOIN 族关键字前缀）同样不受逗号列表修复影响。 */
    @Test
    fun `explicitLeftJoin_secondaryEntityAndProperty_unchanged`() {
        val r = convert("SELECT a FROM WmsA a LEFT JOIN WmsB b ON a.id = b.id WHERE b.asnCode = :y")
        assertTrue("LEFT JOIN 副表应换表名 wms_b，实际：${r.sql}", r.sql.contains("LEFT JOIN wms_b b"))
        assertTrue("LEFT JOIN 副表属性应映射为 asn_code，实际：${r.sql}", r.sql.contains("b.asn_code = ?"))
        assertFalse("LEFT JOIN 不应被当逗号列表项吞掉，实际：${r.sql}", r.sql.contains("WmsB"))
    }

    /**
     * **逗号 + 显式 JOIN 混排**：`FROM A a, B b JOIN C c ON ...`。
     *
     * 只断言**显式 JOIN 那一段**（`wms_c` 表名 + `c.regionCode → region_code`）与根实体段，
     * 逗号项 `WmsB` 是否换表名属修复目标，不在本护栏内。
     */
    @Test
    fun `commaMixedWithExplicitJoin_joinPartKeepsMapping`() {
        val r = convert("SELECT a FROM WmsA a, WmsB b JOIN WmsC c ON b.id = c.id WHERE c.regionCode = :r")
        assertTrue("根实体应换表名 Wms_A，实际：${r.sql}", r.sql.contains("FROM Wms_A a"))
        assertTrue("显式 JOIN 副表应换表名 wms_c，实际：${r.sql}", r.sql.contains("JOIN wms_c c"))
        assertTrue("显式 JOIN 副表属性应映射为 region_code，实际：${r.sql}", r.sql.contains("c.region_code = ?"))
        assertTrue("根别名应展开为列清单，实际：${r.sql}", r.sql.contains("SELECT a.id, a.wms_id FROM "))
        assertTrue("ON 条件应原样保留，实际：${r.sql}", r.sql.contains("ON b.id = c.id"))
    }

    // ------------------------------------------------------------------
    // 3. 隐式 SELECT（裸 `from 实体`）回归
    // ------------------------------------------------------------------

    /**
     * 无 SELECT 子句的裸 `from 实体`（T-BareFromSelect）：补列清单、且以**表名本身**限定列
     * （SQL 允许 `表名.列`），逗号 FROM 列表的解析不得把这条无逗号形态改坏。
     *
     * 逐字黄金比对（与 [HqlConverterSelectExpandTest] 既有口径一致：表名限定 + 原大小写保留）。
     */
    @Test
    fun `bareFromWithoutSelect_fillsColumnList_unchanged`() {
        val r = convert("from WmsA where wmsId = :x")
        assertEquals("SELECT Wms_A.id, Wms_A.wms_id from Wms_A where wms_id = ?", r.sql)
    }

    // ------------------------------------------------------------------
    // 4. 幂等
    // ------------------------------------------------------------------

    /**
     * 二次转换幂等：把产物再喂一次转换器，SQL 逐字不变。
     *
     * 幂等是「修复不得引入重复替换」的直接判据——逗号列表解析若在第二轮把已换好的表名
     * 或已映射好的列名再处理一次（例如把 `wms_b` 当实体名再查一次、或把 `asn_code` 当属性名），
     * 这里会立刻红。
     */
    @Test
    fun `commaFromConversion_isIdempotent`() {
        val once = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.asnCode = :y").sql
        assertTrue("首轮产物应含根表名 Wms_A，实际：$once", once.contains("FROM Wms_A a"))
        val twice = convert(once).sql
        assertEquals("二次转换应与首轮逐字相同", once, twice)
    }

    // ------------------------------------------------------------------
    // 5. 字面量保护（逗号解析器不得从字面量里认表）
    // ------------------------------------------------------------------

    /**
     * 单引号字面量里的 `from WmsB` 不是 FROM 子句：字面量内容必须原样保留。
     *
     * 修复逗号 FROM 列表时若新增的扫描器不做字面量掩码（现有
     * [JpaFromEntityMapper.mapSubqueryEntities] / [HqlConverter.mapEntityToTable] 都做了），
     * 就会把 `'from WmsB ...'` 里的实体名替换成 `wms_b`，把用户数据改坏。
     */
    @Test
    fun `literalContainingFromEntity_isNotRewritten`() {
        val literal = "'from WmsB where WmsB.id = 1'"
        val r = convert("SELECT a FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.asnCode <> $literal")
        assertTrue("字面量内容应逐字保留，实际：${r.sql}", r.sql.contains(literal))
        assertTrue("根实体应换表名 Wms_A，实际：${r.sql}", r.sql.contains("FROM Wms_A a"))
        assertEquals("参数占位符个数应为 1，实际：${r.sql}", 1, r.sql.count { it == '?' })
    }

    // ------------------------------------------------------------------
    // 6. 派生表（FROM 列表里的子查询）不被当表引用
    // ------------------------------------------------------------------

    /**
     * `FROM A a, (SELECT ...) sub`：括号项是派生表，不是「实体 别名」形态。
     *
     * 修复方案（开发计划 §3.1/§3.3）明确不解析派生表：逗号项以 `(` 开头时必须原样跳过。
     * 这里钉住派生表整段文本与别名 `sub` 不被改动，同时根别名展开照旧。
     */
    @Test
    fun `derivedTableItemInFromList_isLeftUntouched`() {
        val r = convert("SELECT a FROM WmsA a, (SELECT b.id FROM WmsB b) sub WHERE a.id = sub.id")
        assertTrue("派生表别名 sub 应原样保留，实际：${r.sql}", r.sql.contains(") sub"))
        assertTrue("派生表结构应原样保留，实际：${r.sql}", r.sql.contains("(SELECT b.id FROM "))
        assertFalse("派生表项不应被改写成表引用，实际：${r.sql}", r.sql.contains(", wms_b"))
        assertTrue("根别名应展开为列清单，实际：${r.sql}", r.sql.contains("SELECT a.id, a.wms_id FROM "))
    }

    // ------------------------------------------------------------------
    // 7. 参数侧不受逗号列表影响
    // ------------------------------------------------------------------

    /** `inClauseParams` / `placeholderParamNames` / `IN (?)` 改写：逗号 FROM 列表不参与这些判定。 */
    @Test
    fun `commaFrom_inClauseParamsAndPlaceholderOrder_unchanged`() {
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId IN :ids AND b.wmsId = :x")
        assertEquals(setOf("ids"), r.inClauseParams)
        assertEquals(listOf("ids", "x"), r.placeholderParamNames)
        assertTrue("IN 命名参数应改写为 IN (?)，实际：${r.sql}", r.sql.contains("IN (?)"))
        assertEquals("占位符个数应为 2，实际：${r.sql}", 2, r.sql.count { it == '?' })
    }

    // ------------------------------------------------------------------
    // 8. UI-1203-04 红线：降级只进面板，条件不消失
    // ------------------------------------------------------------------

    /**
     * 解析不出列时：SQL 里**不插注解**（降级只走 `Result.degradations`），条件**保留原文**。
     *
     * 断言口径与修复无关：无论副表别名在不在作用域里，`b.nopeCode` 都解析不出列，
     * 于是「产物保留 `b.nopeCode = ?`」+「降级清单点名该路径」+「SQL 内无注解」三条同时成立。
     */
    @Test
    fun `unmappedCommaSecondaryProperty_keepsConditionAndKeepsSqlClean`() {
        val r = convert("SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = :x AND b.nopeCode = :z")
        assertTrue("解析不出列的条件应保留原文，实际：${r.sql}", r.sql.contains("b.nopeCode = ?"))
        assertTrue("降级清单应点名该路径，实际：${r.degradations}", r.degradations.any { it.contains("b.nopeCode") })
        assertFalse("降级不得以注解形式写进 SQL，实际：${r.sql}", r.sql.contains("未映射"))
        assertFalse("降级不得以注解形式写进 SQL，实际：${r.sql}", r.sql.contains("列名存疑"))
        assertFalse("产物不应被插入任何注释，实际：${r.sql}", r.sql.contains("/*"))
        assertEquals("参数占位符个数应为 2，实际：${r.sql}", 2, r.sql.count { it == '?' })
    }
}
