package cn.song.mybatisplus.visualizer.reverse

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.Connector
import cn.song.mybatisplus.visualizer.model.JoinType
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.OrderByItem
import cn.song.mybatisplus.visualizer.model.SqlValue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-MpjWrapperApi（立项册 20261214-0125 §六）：MPJ **回落字符串 Wrapper** 时的列参数形态。
 *
 * 缺陷：`MPJQueryWrapper<T> extends AbstractWrapper<T, String, …>`——列类型是 **String**，
 * `eq/groupBy/orderByAsc` 只吃字符串列名（javap 实证），而生成器在 JOIN 链回落
 * `MPJQueryWrapper` 时仍把 where/groupBy/orderBy 渲染成 SFunction（`User::getId`）⇒ javac
 * `incompatible types: String is not a functional interface`，产物直接编译不过。
 *
 * 触发条件（比初判窄，见立项册 §6.4）：**至少一个 JOIN 不能 lambda 化**（副表别名不在
 * subEntities、ON 不是「恰好一个列等值对 + 副表简单条件」、join key 列未映射）导致整链回落
 * MPJ_QUERY。`MPJLambdaWrapper`（MPJ_LAMBDA）本身编译正常，本用例集只锁「不得回退成字符串」。
 *
 * 修法（方案 (a)）：MPJ_QUERY 支的 groupBy/orderBy/条件列/可 lambda 化的 join 一并渲染字符串
 * 形态，与同链既有的 `leftJoin("address a ON …")`、`selectAll(User.class)` 风格一致。
 *
 * 门禁：本文件对 MPJ 产物做**真 javac 编译**断言（`GeneratedProjectionCompiler.assertMpjCompiles`），
 * 不再只做文本匹配——「只有文本断言」正是这个缺陷能活到今天的根因。
 */
class MpjWrapperApiTest {

    /** 主实体 User（id/status/name）+ 副实体 Address（别名 a）。 */
    private fun userWithAddress() = JavaCodeGenerator.EntityTarget(
        "User",
        mapOf("id" to "id", "status" to "status", "name" to "name"),
        mapOf(
            "a" to JavaCodeGenerator.EntityTarget(
                "Address",
                mapOf("id" to "id", "user_id" to "userId", "street" to "street"),
            ),
        ),
    )

    /**
     * k2j 生产侧 `SqlReverseResult` 是 Java record（无默认值，只能 18 个位置实参），
     * 此处按 master Kotlin 的默认参数口径复刻一个具名入口，避免位置实参逐处错位。
     */
    private fun sqlResult(
        tableName: String,
        selectColumns: List<SelectColumn>? = null,
        conditions: List<Condition> = emptyList(),
        orderBy: List<OrderByItem> = emptyList(),
        joins: List<ReverseJoin> = emptyList(),
        groupBy: List<ColumnRef> = emptyList(),
        having: Condition? = null,
    ): SqlReverseResult = SqlReverseResult(
        tableName,
        selectColumns,
        conditions,
        orderBy,
        null,
        emptyList(),
        ReverseStatementKind.SELECT,
        emptyList(),
        emptyList(),
        emptyList(),
        joins,
        emptyList(),
        null,
        false,
        groupBy,
        having,
        emptyList(),
        false,
    )

    private fun eq(alias: String?, column: String, value: String) =
        Condition.Simple(ColumnRef(alias, column), "=", SqlValue.Literal(value), null)

    private fun join(
        alias: String?,
        rawOn: String,
        vararg on: Condition,
    ) = ReverseJoin(
        JoinType.LEFT,
        "address",
        alias,
        on.toList(),
        rawOn,
        null,
    )

    // ------------------------------------------------------------------
    // 1. 回落 MPJ_QUERY（JOIN 无别名）：条件/分组/排序列一律字符串，且真 javac 通过
    // ------------------------------------------------------------------

    @Test
    fun `回落MPJ_QUERY_无别名JOIN_条件分组排序全字符串_可编译`() {
        val result = sqlResult(
            tableName = "user",
            conditions = listOf(
                eq("t", "status", "1"),
                Condition.In(
                    ColumnRef("t", "id"),
                    false,
                    listOf(SqlValue.Literal("1"), SqlValue.Literal("2")),
                    null,
                ),
                Condition.Between(
                    ColumnRef("t", "id"),
                    false,
                    SqlValue.Literal("1"),
                    SqlValue.Literal("9"),
                    null,
                ),
                Condition.Like(
                    ColumnRef("t", "name"),
                    false,
                    SqlValue.Literal("'%x%'", "%x%"),
                    LikePosition.ANYWHERE,
                    null,
                ),
            ),
            // 无别名 JOIN → canLambdaJoin 为 false → 整链回落 MPJ_QUERY
            joins = listOf(
                join(
                    null,
                    "t.id = address.user_id",
                    Condition.ColumnComparison(
                        ColumnRef("address", "user_id"),
                        ColumnRef("t", "id"),
                        null,
                    ),
                ),
            ),
            groupBy = listOf(ColumnRef("t", "id")),
            having = Condition.Simple(ColumnRef("cnt"), ">", SqlValue.Literal("1"), null),
            orderBy = listOf(OrderByItem(ColumnRef("t", "id"), true)),
        )

        val code = JavaCodeGenerator.generate(result, userWithAddress(), GeneratedWrapper.MPJ_LAMBDA)

        assertTrue(code, code.contains("new MPJQueryWrapper<>(User.class)"))
        assertTrue(code, code.contains(".leftJoin(\"address ON t.id = address.user_id\")"))
        assertTrue("条件列必须是字符串列名", code.contains(".eq(\"t.status\", 1)"))
        assertTrue("IN 列必须是字符串列名", code.contains(".in(\"t.id\", 1, 2)"))
        assertTrue("BETWEEN 列必须是字符串列名", code.contains(".between(\"t.id\", 1, 9)"))
        assertTrue("LIKE 列必须是字符串列名", code.contains(".like(\"t.name\", \"%x%\")"))
        assertTrue("groupBy 必须是字符串列名", code.contains(".groupBy(\"t.id\")"))
        assertTrue("orderBy 必须是字符串列名", code.contains(".orderByAsc(\"t.id\")"))
        assertTrue(code, code.contains(".having(\"cnt > 1\")"))
        assertFalse("MPJQueryWrapper 只吃字符串列，不得残留 SFunction：\n$code", code.contains("::get"))

        GeneratedProjectionCompiler.assertMpjCompiles(code)
    }

    // ------------------------------------------------------------------
    // 2. 回落 MPJ_QUERY（ON 多列等值对）：副表列同样是字符串 + 真 javac 通过
    // ------------------------------------------------------------------

    @Test
    fun `回落MPJ_QUERY_多条件ON_副表列也是字符串_可编译`() {
        val result = sqlResult(
            tableName = "user",
            conditions = listOf(
                Condition.Simple(
                    ColumnRef("a", "street"),
                    "=",
                    SqlValue.Literal("'x'", "x"),
                    null,
                ),
            ),
            joins = listOf(
                join(
                    "a",
                    "t.id = a.user_id AND a.type = t.type",
                    // 两个列等值对 → extractJoinKey 只接受「恰好一个 key」→ 不可 lambda 化
                    Condition.ColumnComparison(
                        ColumnRef("a", "user_id"),
                        ColumnRef("t", "id"),
                        null,
                    ),
                    Condition.ColumnComparison(
                        ColumnRef("a", "type"),
                        ColumnRef("t", "type"),
                        null,
                    ),
                ),
            ),
            orderBy = listOf(OrderByItem(ColumnRef("a", "street"), false)),
        )

        val code = JavaCodeGenerator.generate(result, userWithAddress(), GeneratedWrapper.MPJ_LAMBDA)

        assertTrue(code, code.contains("new MPJQueryWrapper<>(User.class)"))
        assertTrue(code, code.contains(".leftJoin(\"address a ON t.id = a.user_id AND a.type = t.type\")"))
        assertTrue("副表条件列必须是字符串列名", code.contains(".eq(\"a.street\", \"x\")"))
        assertTrue("副表排序列必须是字符串列名", code.contains(".orderByDesc(\"a.street\")"))
        assertFalse("不得残留 SFunction：\n$code", code.contains("::get"))

        GeneratedProjectionCompiler.assertMpjCompiles(code)
    }

    // ------------------------------------------------------------------
    // 3. 对照：MPJ_LAMBDA 形态仍吐 SFunction，且编译通过（不得回退成字符串）
    // ------------------------------------------------------------------

    @Test
    fun `MPJ_LAMBDA形态_保持SFunction_可编译`() {
        val result = sqlResult(
            tableName = "user",
            conditions = listOf(eq("t", "status", "1")),
            // 单列等值对 + 副表别名在 subEntities + 列均映射 → 可 lambda 化 → MPJ_LAMBDA
            joins = listOf(
                join(
                    "a",
                    "t.id = a.user_id",
                    Condition.ColumnComparison(
                        ColumnRef("a", "user_id"),
                        ColumnRef("t", "id"),
                        null,
                    ),
                ),
            ),
            groupBy = listOf(ColumnRef("t", "id")),
            orderBy = listOf(OrderByItem(ColumnRef("t", "id"), true)),
        )

        val code = JavaCodeGenerator.generate(result, userWithAddress(), GeneratedWrapper.MPJ_LAMBDA)

        assertTrue(code, code.contains("new MPJLambdaWrapper<User>()"))
        assertTrue(code, code.contains(".leftJoin(Address.class, Address::getUserId, User::getId)"))
        assertTrue("lambda 形态条件列必须是 SFunction", code.contains(".eq(User::getStatus, 1)"))
        assertTrue("lambda 形态 groupBy 必须是 SFunction", code.contains(".groupBy(User::getId)"))
        assertTrue("lambda 形态 orderBy 必须是 SFunction", code.contains(".orderByAsc(User::getId)"))

        GeneratedProjectionCompiler.assertMpjCompiles(code)
    }

    // ------------------------------------------------------------------
    // 4. 混合链：一条 JOIN 可 lambda 化、另一条不可 → 整链 MPJ_QUERY，join 也必须字符串
    // ------------------------------------------------------------------

    @Test
    fun `回落MPJ_QUERY_混合JOIN链_可lambda化的join也走字符串_可编译`() {
        val result = sqlResult(
            tableName = "user",
            conditions = listOf(eq("t", "status", "1")),
            joins = listOf(
                // 可 lambda 化（别名 a 在 subEntities、单列等值对）
                join(
                    "a",
                    "t.id = a.user_id",
                    Condition.ColumnComparison(
                        ColumnRef("a", "user_id"),
                        ColumnRef("t", "id"),
                        null,
                    ),
                ),
                // 不可 lambda 化（无别名）→ 整链回落 MPJ_QUERY
                join(
                    null,
                    "t.id = address.user_id",
                    Condition.ColumnComparison(
                        ColumnRef("address", "user_id"),
                        ColumnRef("t", "id"),
                        null,
                    ),
                ),
            ),
        )

        val code = JavaCodeGenerator.generate(result, userWithAddress(), GeneratedWrapper.MPJ_LAMBDA)

        assertTrue(code, code.contains("new MPJQueryWrapper<>(User.class)"))
        assertTrue(
            "MPJQueryWrapper 无 leftJoin(Class, SFunction, SFunction) 重载（javap 实证：只有 StringJoin），" +
                "混合链的可 lambda 化 join 必须回落字符串形态：\n$code",
            code.contains(".leftJoin(\"address a ON t.id = a.user_id\")"),
        )
        assertFalse("不得残留 SFunction：\n$code", code.contains("::get"))

        GeneratedProjectionCompiler.assertMpjCompiles(code)
    }

    // ------------------------------------------------------------------
    // 5. 回落 MPJ_QUERY：嵌套组内条件同样字符串（组递归不得漏改）
    // ------------------------------------------------------------------

    @Test
    fun `回落MPJ_QUERY_嵌套组内条件也是字符串_可编译`() {
        val result = sqlResult(
            tableName = "user",
            conditions = listOf(
                Condition.Group(
                    Connector.OR,
                    listOf(eq("t", "status", "1"), eq("t", "status", "2")),
                    null,
                ),
            ),
            joins = listOf(
                join(
                    null,
                    "t.id = address.user_id",
                    Condition.ColumnComparison(
                        ColumnRef("address", "user_id"),
                        ColumnRef("t", "id"),
                        null,
                    ),
                ),
            ),
        )

        val code = JavaCodeGenerator.generate(result, userWithAddress(), GeneratedWrapper.MPJ_LAMBDA)

        assertTrue(code, code.contains("new MPJQueryWrapper<>(User.class)"))
        assertTrue("组内条件列必须是字符串：\n$code", code.contains("nested(w -> w"))
        assertTrue(code, code.contains(".eq(\"t.status\", 1)"))
        assertTrue(code, code.contains(".eq(\"t.status\", 2)"))
        assertFalse("组内不得残留 SFunction：\n$code", code.contains("::get"))

        GeneratedProjectionCompiler.assertMpjCompiles(code)
    }

    // ------------------------------------------------------------------
    // 6. 门禁自检：本用例集的 javac 门禁确实能抓住「MPJQueryWrapper 吐 SFunction」
    // ------------------------------------------------------------------

    @Test
    fun `门禁自检_MPJQueryWrapper吐SFunction必须编译失败`() {
        // 立项册 §6.4 C4-3 实测形态：不加此用例，门禁可能因夹具缺件/classpath 缺 MPJ jar 而空转
        GeneratedProjectionCompiler.assertMpjDoesNotCompile(
            """
            new MPJQueryWrapper<>(User.class)
                .selectAll(User.class)
                .leftJoin("address ON t.id = address.user_id")
                .eq(User::getStatus, 1);
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // 7. 对照：单表 GROUP BY 字符串回落与 lambda 映射均不变
    // ------------------------------------------------------------------

    @Test
    fun `单表GROUP_BY字符串回落_对照不变`() {
        val result = sqlResult(
            tableName = "user",
            groupBy = listOf(ColumnRef("unknown_col")),
        )
        val code = JavaCodeGenerator.generate(result, userWithAddress(), GeneratedWrapper.LAMBDA)
        // 未映射分组列 → 整链回落字符串 QueryWrapper（既有契约，本任务不改）
        assertTrue(code, code.contains("new QueryWrapper<User>()"))
        assertTrue(code, code.contains(".groupBy(\"unknown_col\")"))
        assertFalse(code, code.contains("MPJ"))
    }

    @Test
    fun `单表GROUP_BY可映射列_lambda形态不变`() {
        val result = sqlResult(
            tableName = "user",
            groupBy = listOf(ColumnRef("id")),
            orderBy = listOf(OrderByItem(ColumnRef("id"), true)),
        )
        val code = JavaCodeGenerator.generate(result, userWithAddress(), GeneratedWrapper.LAMBDA)
        assertTrue(code, code.contains("new LambdaQueryWrapper<User>()"))
        assertTrue(code, code.contains(".groupBy(User::getId)"))
        assertTrue(code, code.contains(".orderByAsc(User::getId)"))
    }
}
