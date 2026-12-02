package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * LESSONS L98 的**行为**执行者：批量展开成多条 `col = ?` 时，**每条占位符必须携带逐条唯一的参数键**。
 *
 * 判据（规则原文）：`generateWithParams` 的 `unresolvedParams.distinct().size == 展开条数`。
 * 共用匿名 `"?"` 时预览参数面板会为每列建一个输入框、却全部读写同一个 `paramValues` 键——改一个框
 * 全列跟着变、清除只写回首框（真机表现：「点清除没清干净、重开预览才正常」）。
 *
 * ## 覆盖面
 *
 * 逐条钉**三种全列展开 API 里此前没有唯一键断言的两种**：
 *  - MP/MPJ `setUpdateEntity(entity)` / `setUpdateEntityAndNull(entity)`（[UpdateJoinConverter]，
 *    既有 `UpdateJoinDeleteJoinConverterTest` 只断言了 SET 列与 SQL 文本，没断言键唯一）；
 *  - Easy-Query `updatable(entity)`（未调 `setColumns` 时的实体全列近似）。
 *
 * `setEntity(entity)` 一侧已有 `QueryWrapperParserSetEntityParamKeyTest`（含 `query#2` 去重），本类不重复。
 *
 * 命名单点：三条链路都必须经 [ParamSourceNaming] 生成键（规则原文「命名走 `ParamSourceNaming` 单点」），
 * 因此断言一律对照 `ParamSourceNaming.source(...)` 的产物，而不是硬编码前缀。
 */
class L98EntitySetParamKeyUniquenessTest : BasePlatformTestCase() {

    /** 主表：user（对应 UserEntity，MPJ 默认主别名 t）。 */
    private val table = TableInfo(
        entityClassName = "UserEntity",
        tableName = "user",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("name", "name"),
            ColumnInfo("updateBy", "update_by"),
            ColumnInfo("age", "age"),
        ),
    )

    /** 非主键列（全列展开时的 SET 面）。 */
    private val setColumns = listOf("name", "update_by", "age")

    private fun eqCall(column: String, value: SqlValue) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(value)),
    )

    private fun updateChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.UPDATE_JOIN, "UserEntity", calls.toList())

    private fun paramsOf(chain: WrapperChain): List<String> =
        SqlGenerator.generateWithParams(UpdateJoinConverter.convert(chain, table)).unresolvedParams

    // ------------------------------------------------------------------
    // 1. MPJ setUpdateEntity / setUpdateEntityAndNull
    // ------------------------------------------------------------------

    /** `setUpdateEntity(entity)`：非主键每列一个唯一键，条数 == 键数，SQL 文本仍是逐列 `?`。 */
    fun testSetUpdateEntity每列唯一参数键() {
        val chain = updateChain(
            WrapperCall("setUpdateEntity", listOf(WrapperArg.ValueArg(SqlValue.Placeholder("entity")))),
        )
        val params = paramsOf(chain)
        assertEquals(
            "展开条数必须等于唯一键数（共用 \"?\" 时这里只有 1 个键）",
            setColumns.size,
            params.distinct().size,
        )
        assertEquals(
            "键必须是 ParamSourceNaming 的产物（entity.<列名>）",
            setColumns.map { ParamSourceNaming.source("entity", it) },
            params,
        )
        val sql = SqlGenerator.generate(UpdateJoinConverter.convert(chain, table))
        assertTrue("SQL 文本必须保持逐列占位符形态：$sql", sql.contains("SET t.name = ?, t.update_by = ?, t.age = ?"))
        assertTrue("SQL 里不得出现参数键（键只影响参数元数据）：$sql", !sql.contains("entity."))
    }

    /** `setUpdateEntityAndNull(entity)`：同一判据（官方语义含 null 字段，静态不可区分，但键唯一性不变）。 */
    fun testSetUpdateEntityAndNull每列唯一参数键() {
        val params = paramsOf(
            updateChain(
                WrapperCall("setUpdateEntityAndNull", listOf(WrapperArg.ValueArg(SqlValue.Placeholder("query")))),
            ),
        )
        assertEquals(setColumns.size, params.distinct().size)
        assertEquals(
            "实参名必须作前缀（query.<列名>）",
            setColumns.map { ParamSourceNaming.source("query", it) },
            params,
        )
    }

    /** 不可命名实参（`new UserEntity()`）回退 `entity` 前缀，但**仍然逐条唯一**。 */
    fun testSetUpdateEntity不可命名实参回退且仍唯一() {
        val params = paramsOf(
            updateChain(
                WrapperCall("setUpdateEntity", listOf(WrapperArg.ValueArg(SqlValue.Placeholder("new UserEntity()")))),
            ),
        )
        assertEquals(setColumns.size, params.distinct().size)
        assertEquals(
            setColumns.map { ParamSourceNaming.source(ParamSourceNaming.FALLBACK_PREFIX, it) },
            params,
        )
    }

    /** SET 与 WHERE 两段的键域不得互撞（撞了就是「改 SET 框把 WHERE 值也改了」）。 */
    fun testSetUpdateEntity与条件段键域不互撞() {
        val chain = updateChain(
            WrapperCall("setUpdateEntity", listOf(WrapperArg.ValueArg(SqlValue.Placeholder("entity")))),
            eqCall("id", SqlValue.Placeholder("req.id")),
        )
        val params = paramsOf(chain)
        assertEquals(
            "SET ${setColumns.size} 条 + WHERE 1 条 ⇒ ${setColumns.size + 1} 个唯一键",
            setColumns.size + 1,
            params.distinct().size,
        )
        assertTrue("WHERE 侧的键必须原样保留：$params", params.contains("req.id"))
    }

    // ------------------------------------------------------------------
    // 2. Easy-Query updatable(entity)（未调 setColumns 的实体全列近似）
    // ------------------------------------------------------------------

    private fun easyEntity(primaryKey: String) = """
        @com.easy.query.core.annotation.Table("t_topic")
        class Topic {
            @com.easy.query.core.annotation.Column(value = "$primaryKey", primaryKey = true)
            private String id;

            @com.easy.query.core.annotation.Column(value = "create_time")
            private java.time.LocalDateTime createTime;

            @com.easy.query.core.annotation.Column(value = "topic_name")
            private String name;
        }
    """.trimIndent()

    private fun convertEasy(body: String): EasyQueryConverter.EqPreview {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private EasyEntityQuery easyEntityQuery;

                $body
            }

            class EasyEntityQuery {}

            ${easyEntity("t_id")}
            """.trimIndent(),
        )
        val call = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "updatable" }
        val preview = EasyQueryConverter.convert(call)
        assertNotNull("updatable 链应产出预览", preview)
        return preview!!
    }

    /**
     * `updatable(entity)`：SET 全列 + 主键 WHERE 每处一个唯一键。
     *
     * 修前形态：全部匿名 `?` ⇒ 参数面板只有一个 `#?` 行、一个值填满全列（规则证据里的真机形态
     * 「15 列全被改成 2」）。
     */
    fun testEasyQueryUpdatable实体全列每处唯一参数键() {
        val preview = convertEasy("""
            public void update() {
                Topic entity = new Topic();
                easyEntityQuery.updatable(entity).execute();
            }
        """.trimIndent())
        val sources = preview.paramSources
        assertEquals(
            "SET 2 列（非主键）+ 主键 WHERE 1 处 ⇒ 3 个键（修前是 1 个匿名键）",
            3,
            sources.size,
        )
        assertEquals(
            "每处占位符必须各有一个唯一键：$sources",
            sources.size,
            sources.distinct().size,
        )
        assertEquals(
            "键必须是 ParamSourceNaming 的产物（entity.<列名>，列名取 @Column 的 value）：$sources",
            listOf("entity.create_time", "entity.t_id", "entity.topic_name").sorted(),
            sources.sorted(),
        )
        assertTrue("SQL 必须是逐列 ? 占位：${preview.sql}", preview.sql.contains("SET"))
        assertTrue("SQL 里不得出现参数键：${preview.sql}", !preview.sql.contains("entity."))
    }
}
