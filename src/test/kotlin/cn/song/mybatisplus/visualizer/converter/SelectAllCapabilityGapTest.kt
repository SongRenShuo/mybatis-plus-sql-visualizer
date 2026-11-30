package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D294：白名单放行但 converter **没实现**——`selectAll` 与 `fill(…, Class, …)`。
 *
 * ## 为什么这是最严重一档
 *
 * D278 建立白名单时的判据是「该系统家族里 converter 真有的处理实现」。但 `selectAll` 在两处
 * MPJ 白名单里（`SILENT_MPJ_QUERY` / `SILENT_MPJ_LAMBDA_QUERY`），注释写的理由是
 * 「`selectAll` 语义为『全列』，parser 落 else 正确」——**这个判断是错的**。
 *
 * MPJ 官方源码实证（`mybatis-plus-join-core-1.5.8-sources.jar`）：
 *
 * ```java
 * // query/MPJQueryWrapper.java:243-251 / query/MPJLambdaQueryWrapper.java:222-230
 * public final MPJQueryWrapper<T> selectAll(Class<?> clazz, String as) {
 *     TableInfo info = TableHelper.getAssert(clazz);
 *     if (mpjHasPK(info)) { selectColumns.add(as + DOT + info.getKeySqlSelect()); }
 *     selectColumns.addAll(info.getFieldList().stream()
 *         .map(i -> as + DOT + i.getSqlSelect()).collect(toList()));
 *     return typedThis;
 * }
 * ```
 *
 * `selectAll(Class, String as)` 是「按**指定实体** + 别名前缀展开列」：双参形态根本不是无参的全列语义，
 * 而且第一个参标的是**哪个实体**，与主表无关。
 *
 * ## 用户可感后果
 *
 * | 写法 | MPJ 真实产出 | 我方现状 |
 * |---|---|---|
 * | `selectAll(Address.class, "a")` | `SELECT a.id, a.user_id, ...`（**关联表的列**） | `SELECT 主表全列` |
 * | `selectAll(User.class, "u")` | `SELECT u.id, u.name, ...`（带 `u.` 前缀） | `SELECT 主表全列`（拿不到 `u.` 前缀） |
 *
 * SELECT 列表整段语义错，且**零提示**——D278 建的可见性机制对这类完全无效，因为名字在白名单里。
 *
 * ## 本类的判据
 *
 * 1. `selectAll(Class, String)` 必须按指定实体的列 + 别名前缀展开（不是主表全列）；
 * 2. `selectAll(Class)` 单参形态用主表别名（MPJ 用 `alias` 字段，即 `setAlias` 的值）；
 * 3. 无参 `selectAll()` 仍是全列（既有正确行为，回归护栏）。
 */
class SelectAllCapabilityGapTest {

    private val mainTable = TableInfo(
        entityClassName = "UserEntity",
        tableName = "user_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("userName", "user_name"),
        ),
    )

    private val addressTable = TableInfo(
        entityClassName = "AddressEntity",
        tableName = "address_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("userId", "user_id"),
            ColumnInfo("city", "city"),
        ),
    )

    private fun lit(v: String) = WrapperArg.ValueArg(SqlValue.Literal(v))

    /** `selectAll(AddressEntity.class, "a")`：首参实体引用 + 第二参别名字符串。 */
    private fun selectAllCall(vararg args: WrapperArg) = WrapperCall("selectAll", args.toList())

    private fun mpjQueryChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.MPJ_QUERY, "UserEntity", calls.toList())

    private fun mpjLambdaQueryChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.MPJ_LAMBDA_QUERY, "UserEntity", calls.toList())

    private fun convertQuery(calls: List<WrapperCall>): SelectStatement =
        MpjQueryConverter.convert(mpjQueryChain(*calls.toTypedArray()), mainTable, null) as SelectStatement

    private fun convertLambdaQuery(calls: List<WrapperCall>): SelectStatement =
        MpjLambdaQueryConverter.convert(mpjLambdaQueryChain(*calls.toTypedArray()), mainTable, null) as SelectStatement

    // ------------------------------------------------------------------
    // 判据 1：selectAll(Class, "as") —— 按指定实体展开，带别名前缀
    // ------------------------------------------------------------------
    @Test
    fun `D294_string_selectAll带实体与别名_必须按该实体展开而不是主表全列`() {
        val statement = convertQuery(
            listOf(selectAllCall(WrapperArg.EntityRefArg(addressTable), lit("a"))),
        )
        val rendered = statement.selectColumns.map { it.qualifiedName }
        assertEquals(
            "selectAll(AddressEntity.class, \"a\") 必须展开成关联表的 3 列（带 a. 前缀），实际=$rendered",
            listOf("a.id", "a.user_id", "a.city"),
            rendered,
        )
    }

    // ------------------------------------------------------------------
    // 判据 2：selectAll(Class) 单参 —— 用主表别名（MPJ alias 字段）
    // ------------------------------------------------------------------
    @Test
    fun `D294_string_selectAll单参_用主表别名展开`() {
        val statement = convertQuery(
            listOf(selectAllCall(WrapperArg.EntityRefArg(mainTable))),
        )
        val rendered = statement.selectColumns.map { it.qualifiedName }
        assertEquals(
            "selectAll(UserEntity.class) 应展开主表列并带主表别名 t，实际=$rendered",
            listOf("t.id", "t.user_name"),
            rendered,
        )
    }

    // ------------------------------------------------------------------
    // 判据 3：无参 selectAll() 在 MPJ 里**不存在**（javap/sources 实证只有 1 参 / 2 参两个重载）
    //   → 遇到它只能是源码写错（或未来版本新增）。此时不该静默当全列，
    //     而应留痕让用户看到「这个调用没被还原」。
    // ------------------------------------------------------------------
    @Test
    fun `D294_无参selectAll_MPJ无该重载_必须留痕而不是静默当全列`() {
        val statement = convertQuery(listOf(selectAllCall()))
        assertTrue(
            "无参 selectAll() 在 MPJ 里没有该重载，无法还原实体 → 必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("selectAll") },
        )
    }

    // ------------------------------------------------------------------
    // 判据 4：MPJLambdaQueryWrapper 同样的 selectAll(Class, "as")
    // ------------------------------------------------------------------
    @Test
    fun `D294_lambdaQuery_selectAll带实体与别名_同样按该实体展开`() {
        val statement = convertLambdaQuery(
            listOf(selectAllCall(WrapperArg.EntityRefArg(addressTable), lit("a"))),
        )
        val rendered = statement.selectColumns.map { it.qualifiedName }
        assertEquals(
            "MPJLambdaQueryWrapper.selectAll(AddressEntity.class, \"a\") 同样必须展开成 a.* 列表，实际=$rendered",
            listOf("a.id", "a.user_id", "a.city"),
            rendered,
        )
    }

    // ==================================================================
    // 缺口 B：fill(SFunction, Class<X>, SFunction) —— 官方 3 参形态此前 return null
    // ==================================================================

    private fun colArg(c: String) = WrapperArg.ColumnArg(cn.song.mybatisplus.visualizer.model.ColumnRef(columnName = c))

    private fun mpjLambdaChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.MPJ_LAMBDA, "UserEntity", calls.toList())

    @Test
    fun `D294_fill带实体类字面量_必须产出FillClause而不是静默消失`() {
        // fill(User::getDeptId, AddressEntity.class, AddressEntity::getUserId)
        val statement = MpjLambdaConverter.convert(
            mpjLambdaChain(
                WrapperCall(
                    "fill",
                    listOf(colArg("user_id"), WrapperArg.EntityRefArg(addressTable), colArg("user_id")),
                ),
            ),
            mainTable, null,
        ) as SelectStatement
        val fill = statement.fillClauses
        assertEquals(
            "fill(SFunction, Class<X>, SFunction) 是 MPJ 官方 3 参形态，必须产出 1 条 FillClause，实际=$fill",
            1, fill?.size ?: 0,
        )
        assertEquals("关联表应为 AddressEntity 的表名", "address_entity", fill!![0].childTable.tableName)
        assertEquals("IN 条件列取第 3 参", "user_id", fill[0].tagField)
    }

    @Test
    fun `D294_fill实体类无列时留痕而不是静默`() {
        val emptyEntity = TableInfo("EmptyEntity", "empty_entity", emptyList())
        val statement = MpjLambdaConverter.convert(
            mpjLambdaChain(
                WrapperCall(
                    "fill",
                    listOf(colArg("user_id"), WrapperArg.EntityRefArg(emptyEntity), colArg("user_id")),
                ),
            ),
            mainTable, null,
        ) as SelectStatement
        assertTrue(
            "fill 实体无列时无法还原 → 必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("fill") },
        )
    }
}
