package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-MSW 车道 C：[MapParamsWriteConverter] 的纯 JUnit 测试（不依赖 PSI / IDE 平台）。
 *
 * 手搓 [TableInfo] 与 [MapParamsQueryModel]（`entityClass = null`——本转换器只用列清单，
 * 不碰 PSI，模型里的实体类字段与写路径无关），逐条对齐契约 §4.1 的产物口径：
 *  - UPDATE 双 Map → `sets` / `conditions` 各归其位；
 *  - DELETE 有 WHERE → 条件进语句、无警示；
 *  - DELETE 空 WHERE → 全表删除警示；
 *  - UPDATE 空 SET / 空 WHERE → 各自警示（两者可并存）；
 *  - SET 值形态 → 占位符在渲染后仍是 `?`、字面量原样；
 *  - SET 守门 → 非等值算子 / 列函数赋值 warning + 跳过。
 */
class MapParamsWriteConverterTest {

    /** 手搓实体映射：列名与属性名同形（SET / WHERE 解析的最常见形态）。 */
    private val userTable = TableInfo(
        entityClassName = "UserEntity",
        tableName = "user",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("name", "name"),
            ColumnInfo("status", "status"),
            ColumnInfo("age", "age"),
        ),
    )

    /** 实体属性名与列名不同形（`userName` → `user_name`），用于验证列解析口径。 */
    private val accountTable = TableInfo(
        entityClassName = "AccountEntity",
        tableName = "t_account",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("userName", "user_name"),
        ),
    )

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun entry(
        key: String,
        op: MapSuffixOp?,
        vararg values: SqlValue,
        valueText: String? = null,
        unsupportedSuffix: String? = null,
    ): MapParamsEntry = MapParamsEntry(
        rawKey = key,
        propertyPath = key,
        op = op,
        values = values.toList(),
        valueText = valueText,
        unsupportedSuffix = unsupportedSuffix,
    )

    private fun model(
        kind: MapParamsKind,
        methodName: String,
        whereEntries: List<MapParamsEntry> = emptyList(),
        setEntries: List<MapParamsEntry> = emptyList(),
        unresolved: Boolean = false,
        unresolvedReason: String? = null,
    ): MapParamsQueryModel = MapParamsQueryModel(
        methodName = methodName,
        kind = kind,
        entityClass = null,
        entityClassName = "UserEntity",
        whereEntries = whereEntries,
        setEntries = setEntries,
        unresolved = unresolved,
        unresolvedReason = unresolvedReason,
    )

    private fun literal(text: String) = SqlValue.Literal(text, text)

    // ------------------------------------------------------------------
    // UPDATE
    // ------------------------------------------------------------------

    /** 契约 §4.1：UPDATE 双 Map 形态（WHERE 一个 Map、SET 最后一个 Map）→ SET / WHERE 各归其位。 */
    @Test
    fun `update 双 Map 时 SET 与 WHERE 各归其位`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                setEntries = listOf(
                    entry("status", MapSuffixOp.EQ, literal("2")),
                    entry("age", MapSuffixOp.EQ, literal("30")),
                ),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue("UPDATE 应产出 UpdateStatement，实际 ${statement?.javaClass?.simpleName}", statement is UpdateStatement)
        val update = statement as UpdateStatement
        assertEquals("user", update.table.tableName)

        assertEquals("SET 条数应按 Map 键顺序展开", 2, update.sets.size)
        assertEquals("status", update.sets[0].column?.columnName)
        assertEquals("2", (update.sets[0].value as SqlValue.Literal).raw)
        assertEquals("age", update.sets[1].column?.columnName)
        assertEquals("30", (update.sets[1].value as SqlValue.Literal).raw)

        assertEquals("WHERE 只应含 whereEntries 的条目", 1, update.conditions.size)
        val where = update.conditions[0]
        assertTrue("WHERE 应为 Simple 条件，实际 ${where.javaClass.simpleName}", where is Condition.Simple)
        assertEquals("id", (where as Condition.Simple).column.columnName)
        assertEquals("=", where.op)

        assertTrue(
            "SET 与 WHERE 齐备时不应出现空条件 / 空 SET 警示，实际 ${conversion.warnings}",
            conversion.warnings.none { it.contains("BlockAttack") || it.contains("无 SET 赋值") },
        )
    }

    /** 契约 §4.1：SET 为空 → warning（缺 SET 的 UPDATE 语句非法）。 */
    @Test
    fun `update 空 SET 给出缺 SET 赋值警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is UpdateStatement)
        assertTrue("空 SET 不应凭空产生赋值", (statement as UpdateStatement).sets.isEmpty())
        assertTrue(
            "警示应包含「无 SET 赋值」，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("无 SET 赋值") },
        )
        // WHERE 存在 → 不应额外报全表更新
        assertTrue(
            "有 WHERE 时不应出现全表更新警示，实际 ${conversion.warnings}",
            conversion.warnings.none { it.contains("无 WHERE 全表更新") },
        )
    }

    /** 契约 §4.1：空 WHERE → warning「无 WHERE 全表更新」。 */
    @Test
    fun `update 空 WHERE 给出全表更新警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateAllByParams",
                setEntries = listOf(entry("status", MapSuffixOp.EQ, literal("2"))),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is UpdateStatement)
        assertTrue("空 WHERE 不应凭空产生条件", (statement as UpdateStatement).conditions.isEmpty())
        assertTrue(
            "警示应包含「无 WHERE 全表更新」，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("无 WHERE 全表更新") },
        )
    }

    /** 契约 §4.1：SET 值占位符保持 `?`（渲染后仍是占位，不被字面量吞掉）。 */
    @Test
    fun `update SET 值与 WHERE 值占位符渲染后仍为问号`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, SqlValue.Placeholder("id"))),
                setEntries = listOf(entry("status", MapSuffixOp.EQ, SqlValue.Placeholder("status"))),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is UpdateStatement)
        val update = statement as UpdateStatement
        assertTrue("SET 值应保持占位符", update.sets[0].value?.isPlaceholder == true)

        val sql = SqlGenerator.generate(update, compact = true)
        assertTrue("SET 占位符应渲染为 ?，实际：$sql", sql.contains("status = ?"))
        assertTrue("WHERE 占位符应渲染为 ?，实际：$sql", sql.contains("id = ?"))

        val generated = SqlGenerator.generateWithParams(update, compact = true)
        assertEquals(
            "两个占位符应各登记一条参数来源，实际 ${generated.unresolvedParams}",
            2,
            generated.unresolvedParams.size,
        )
        assertTrue(
            "SET 占位符的来源应登记进参数表，实际 ${generated.unresolvedParams}",
            generated.unresolvedParams.contains("status"),
        )
    }

    /** SET 守门：非等值算子（条件算子进了 SET Map）→ warning + 跳过，不留半真赋值。 */
    @Test
    fun `update SET 非等值算子跳过并警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                setEntries = listOf(
                    entry("name_like", MapSuffixOp.LIKE, literal("'a%'")),
                    entry("status", MapSuffixOp.EQ, literal("2")),
                ),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is UpdateStatement)
        val update = statement as UpdateStatement
        assertEquals("只有 EQ 条目应成为 SET", 1, update.sets.size)
        assertEquals("status", update.sets[0].column?.columnName)
        assertTrue(
            "应警示 SET 不接受条件算子，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("LIKE") && it.contains("name_like") },
        )
    }

    /** SET 守门：带了不支持后缀（`op == null`）的键 → warning + 跳过。 */
    @Test
    fun `update SET 不支持的后缀跳过并警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                setEntries = listOf(
                    entry("status_foo", null, literal("2"), unsupportedSuffix = "foo"),
                    entry("age", MapSuffixOp.EQ, literal("30")),
                ),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is UpdateStatement)
        val update = statement as UpdateStatement
        assertEquals("不支持后缀的键不应成为 SET", 1, update.sets.size)
        assertEquals("age", update.sets[0].column?.columnName)
        assertTrue(
            "应警示不支持的后缀，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("不支持的后缀") && it.contains("status_foo") },
        )
    }

    /** SET 守门：列 / 函数赋值（模型里只能以 valueText 表达）→ warning + 跳过。 */
    @Test
    fun `update SET 列函数赋值跳过并警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                setEntries = listOf(
                    entry("age", MapSuffixOp.EQ, valueText = "age + 1"),
                ),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is UpdateStatement)
        assertTrue("列函数赋值本版不支持，不应产生 SET", (statement as UpdateStatement).sets.isEmpty())
        assertTrue(
            "应警示列 / 函数赋值，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("列 / 函数赋值") },
        )
    }

    /** SET 列解析：属性名与列名不同形时按原样渲染并警示（口径与 WHERE 侧一致，不偷换列名）。 */
    @Test
    fun `update SET 属性名未命中列时原样渲染并警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                setEntries = listOf(entry("userName", MapSuffixOp.EQ, literal("'tom'"))),
            ),
            accountTable,
        )

        val statement = conversion.statement
        assertTrue(statement is UpdateStatement)
        val update = statement as UpdateStatement
        assertEquals("userName", update.sets[0].column?.columnName)
        assertTrue(
            "列名未命中实体映射时应留痕，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("userName") && it.contains("未匹配到实体列") },
        )
    }

    // ------------------------------------------------------------------
    // DELETE
    // ------------------------------------------------------------------

    /** 契约 §4.1：DELETE 有 WHERE → 条件进语句，无警示。 */
    @Test
    fun `delete 有 WHERE 时条件进语句且无警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.DELETE,
                methodName = "deleteByParams",
                whereEntries = listOf(
                    entry("id", MapSuffixOp.EQ, literal("1")),
                    entry("status", MapSuffixOp.EQ, literal("0")),
                ),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue("DELETE 应产出 DeleteStatement，实际 ${statement?.javaClass?.simpleName}", statement is DeleteStatement)
        val delete = statement as DeleteStatement
        assertEquals("user", delete.table.tableName)
        assertEquals(2, delete.conditions.size)
        assertTrue(
            "有 WHERE 时不应出现全表删除警示，实际 ${conversion.warnings}",
            conversion.warnings.none { it.contains("无 WHERE 全表删除") },
        )

        val sql = SqlGenerator.generate(delete, compact = true)
        assertTrue("DELETE SQL 应带 WHERE，实际：$sql", sql.contains("WHERE"))
        assertTrue("DELETE 条件应按条目渲染，实际：$sql", sql.contains("id = 1") && sql.contains("status = 0"))
    }

    /** 契约 §4.1：DELETE 空 WHERE → warning「无 WHERE 全表删除」。 */
    @Test
    fun `delete 空 WHERE 给出全表删除警示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(kind = MapParamsKind.DELETE, methodName = "deleteAllByParams"),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is DeleteStatement)
        val delete = statement as DeleteStatement
        assertTrue("空 WHERE 不应凭空产生条件", delete.conditions.isEmpty())
        assertTrue(
            "警示应包含「无 WHERE 全表删除」，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("无 WHERE 全表删除") },
        )

        val sql = SqlGenerator.generate(delete, compact = true)
        assertTrue("全表删除的 SQL 形态应为单条 DELETE FROM，实际：$sql", !sql.contains("WHERE"))
    }

    // ------------------------------------------------------------------
    // 边界：不可解析 / 非写方法 / 查询级键
    // ------------------------------------------------------------------

    /** 不可静态解析 → 不出语句，只回原因（路由层据此提示）。 */
    @Test
    fun `unresolved 模型不出语句只回原因`() {
        val conversion = MapParamsWriteConverter.convert(
            MapParamsQueryModel(
                methodName = "updateByParams",
                kind = MapParamsKind.UPDATE,
                entityClass = null,
                entityClassName = "UserEntity",
                whereEntries = emptyList(),
                setEntries = emptyList(),
                unresolved = true,
                unresolvedReason = "Map 实参由方法调用返回，键值不可静态解析",
            ),
            userTable,
        )

        assertNull("unresolved 时不应产出语句", conversion.statement)
        assertEquals(1, conversion.warnings.size)
        assertNotNull(conversion.warnings.first())
        assertTrue(conversion.warnings.first().contains("不可静态解析"))
    }

    /** 非写方法（SELECT / COUNT / PAGE）→ 不出语句 + 提示改走读转换器。 */
    @Test
    fun `非写方法交给读转换器并提示`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.SELECT,
                methodName = "findByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
            ),
            userTable,
        )

        assertNull("读方法不应产出写语句", conversion.statement)
        assertTrue(
            "应提示改走读转换器，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("MapParamsConverter") },
        )
    }

    /** `_orderBy` / `_groupBy` 键进不了写语句模型 → 留痕（不静默丢用户写的排序意图）。 */
    @Test
    fun `写操作忽略排序分组键并留痕`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.DELETE,
                methodName = "deleteByParams",
                whereEntries = listOf(
                    entry("id", MapSuffixOp.EQ, literal("1")),
                    entry("age_orderBy", MapSuffixOp.ORDER_BY, literal("age")),
                ),
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue(statement is DeleteStatement)
        assertEquals("排序键不应进 WHERE", 1, (statement as DeleteStatement).conditions.size)
        assertTrue(
            "应留痕 ORDER BY / GROUP BY 被忽略，实际 ${conversion.warnings}",
            conversion.warnings.any { it.contains("ORDER BY") },
        )
    }

    // ------------------------------------------------------------------
    // 非阻断降级说明（T-MapParamsWriteWarnings）
    // ------------------------------------------------------------------

    /** DELETE：`unresolved=false` 的 reason 是降级说明，必须透出到 warnings，且不阻断语句。 */
    @Test
    fun `delete 非阻断降级说明并入 warning 且仍出语句`() {
        val reason = "条件块/循环内的 put 未静态还原，条件可能不完整"
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.DELETE,
                methodName = "deleteByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                unresolvedReason = reason,
            ),
            userTable,
        )

        assertNotNull("非阻断说明不应阻断语句", conversion.statement)
        assertTrue(conversion.statement is DeleteStatement)
        assertTrue(
            "DELETE 预览应透出非阻断降级说明，实际 ${conversion.warnings}",
            conversion.warnings.any { it == reason },
        )
    }

    /** UPDATE：同一口径透出，且 SET / WHERE 仍正常生成。 */
    @Test
    fun `update 非阻断降级说明并入 warning 且 SET WHERE 正常`() {
        val reason = "putAll 的源不可静态解析，条件可能不完整"
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.UPDATE,
                methodName = "updateByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                setEntries = listOf(entry("status", MapSuffixOp.EQ, literal("2"))),
                unresolvedReason = reason,
            ),
            userTable,
        )

        val statement = conversion.statement
        assertTrue("非阻断说明不应阻断语句", statement is UpdateStatement)
        val update = statement as UpdateStatement
        assertEquals("SET 仍应正常生成", 1, update.sets.size)
        assertEquals("WHERE 仍应正常生成", 1, update.conditions.size)
        assertTrue(
            "UPDATE 预览应透出非阻断降级说明，实际 ${conversion.warnings}",
            conversion.warnings.any { it == reason },
        )
    }

    /** 空/空白 reason 不应产生空串 warning。 */
    @Test
    fun `空白非阻断说明不产生空 warning`() {
        val conversion = MapParamsWriteConverter.convert(
            model(
                kind = MapParamsKind.DELETE,
                methodName = "deleteByParams",
                whereEntries = listOf(entry("id", MapSuffixOp.EQ, literal("1"))),
                unresolvedReason = "   ",
            ),
            userTable,
        )

        assertTrue(
            "空白 reason 不应进入 warnings，实际 ${conversion.warnings}",
            conversion.warnings.none { it.isBlank() },
        )
    }
}