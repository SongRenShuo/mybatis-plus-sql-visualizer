package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.converter.ConverterRegistry
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * D296：MPJ Str 族（`groupByStr` / `orderByStr` / `orderByAscStr` / `orderByDescStr`）**真实 PSI** 用例。
 *
 * ## 为什么必须是真实 PSI
 *
 * 上一轮计划册《EmitLossSweep》记的缺口描述是「布尔字面量变列名 → 产出 `GROUP BY true`」。
 * 该形态**只在手工拼 `WrapperCall` 的夹具里可达**：`QueryWrapperParserSelectTest` 直接用多个
 * `ValueArg(Literal)` 拼 `groupByStr`，真实代码走不到。真实源码里 MPJ 的官方唯一写法是
 *
 * ```java
 * wrapper.groupByStr(List.of("t.a", "t.b"));
 * ```
 *
 * 它在 PSI 层是一个 `PsiMethodCallExpression`（`List.of(...)`），经
 * `ArgResolver.resolveMethodCallArg` 落成 **一个** `ValueArg(Placeholder("List.of(...)"))`，
 * 而不是多个 `ValueArg(Literal)`。`argAsColumn` 只认 `Literal`，于是 `columnArgs` 零产出 →
 * `noteIfEmpty` 报红字 + SQL 里 GROUP BY 整段缺失。
 *
 * 手工夹具用例钉不住这条：它造的是「PSI 层不会产生的形态」。本类全部走
 * `myFixture.configureByText` + `WrapperLocator.locateWithTable` + `ConverterRegistry.convert`
 * 的真实链路（参照 `WrapperLocatorTest` 的 MPJ 夹具写法）。
 *
 * ## 官方签名（mybatis-plus-join-core 1.5.8 `FuncStr.java`）
 *
 * ```
 * Children groupByStr(boolean condition, List<String> columns);                 // :328
 * default Children groupByStr(List<String> columns)                             // :330
 * Children orderByStr(boolean condition, boolean isAsc, List<String> columns);  // :449
 * default Children orderByAscStr(boolean condition, List<String> columns)       // :359
 * default Children orderByAscStr(List<String> columns)                          // :363
 * default Children orderByDescStr(boolean condition, List<String> columns)      // :394
 * default Children orderByDescStr(List<String> columns)                         // :398
 * ```
 */
class MpjStrFamilyPsiTest : BasePlatformTestCase() {

    /** 三个集合字面量形态各留一个入口，避免只修 `List.of` 漏掉另外两个。 */
    private fun demoCode(query: String): String = """
        import com.github.yulichang.wrapper.MPJLambdaWrapper;
        import java.util.Arrays;
        import java.util.List;

        public class Demo {
            public void query() {
                mapper.selectJoinList(UserEntity.class, new MPJLambdaWrapper<UserEntity>()
                        .selectAll()
                        .eq(UserEntity::getId, 1001L)
                        $query);
            }

            static class UserEntity {
                private Long id;
                private Long stationId;
                private Long shareSchemeId;
                private java.time.LocalDateTime createTime;
            }
        }
    """.trimIndent()

    /** 锚在 `eq` 上：链内任意位置都应定位到同一条链（与 WrapperLocatorTest 的 MPJ 夹具同法）。 */
    private fun parse(query: String): SelectStatement {
        myFixture.configureByText("Demo.java", demoCode(query))
        val anchor = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "eq" }
        val located = WrapperLocator.locateWithTable(anchor)
        assertNotNull("真实 PSI 夹具应定位到 MPJ 链：\n${demoCode(query)}", located)
        return ConverterRegistry.convert(located!!.chain, located.table!!) as SelectStatement
    }

    // ------------------------------------------------------------------
    // groupByStr：List 展开
    // ------------------------------------------------------------------

    fun testGroupByStrListOfExpandsColumns() {
        // 官方唯一写法。修前：ArgResolver 把它落成一个 Placeholder → columnArgs 零产出
        // → GROUP BY 整段缺失 + unknownMethods 报 groupByStr。
        val statement = parse("""
            .groupByStr(List.of("t.station_id", "t.share_scheme_id"))
        """.trimIndent())
        assertEquals(
            "List.of 必须展开成两列（修前 groupBy 为空）",
            listOf("t.station_id", "t.share_scheme_id"),
            statement.groupBy.map { it.columnName },
        )
        assertEquals("正常展开不得留痕", emptyList<String>(), statement.unknownMethods)
        assertTrue(
            "SQL 应含 GROUP BY：${SqlGenerator.generate(statement)}",
            SqlGenerator.generate(statement).contains("GROUP BY t.station_id, t.share_scheme_id"),
        )
    }

    fun testGroupByStrArraysAsListExpandsColumns() {
        val statement = parse("""
            .groupByStr(Arrays.asList("t.station_id", "t.share_scheme_id"))
        """.trimIndent())
        assertEquals(
            listOf("t.station_id", "t.share_scheme_id"),
            statement.groupBy.map { it.columnName },
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
    }

    fun testGroupByStrBooleanPrefixStripped() {
        // groupByStr(boolean condition, List) 重载：首参 condition 不是列。
        // 修前：condition 与整个 List 一起落成 Placeholder → 零产出。
        // 修后若只展开 List 不剥前缀，会产出 GROUP BY true, a, b（荒谬但合法的 SQL）——
        // 这正是登记描述里的形态，真实可达性靠本用例钉住。
        val statement = parse("""
            .groupByStr(true, List.of("t.station_id", "t.share_scheme_id"))
        """.trimIndent())
        assertEquals(
            "布尔 condition 前缀必须剥掉，只剩列",
            listOf("t.station_id", "t.share_scheme_id"),
            statement.groupBy.map { it.columnName },
        )
        assertTrue(
            "GROUP BY 不得含 true：${SqlGenerator.generate(statement)}",
            !SqlGenerator.generate(statement).contains("GROUP BY true"),
        )
    }

    fun testGroupByStrFalseConditionEmitsNothingAndNoWarn() {
        // 反例守卫：`groupByStr(false, ...)` 在 MPJ 是 `maybeDo(false, ...)` = 什么都不拼。
        // 合法空语义 → 不得产出 GROUP BY，也不得留痕（留痕即用户可见的假告警）。
        val statement = parse("""
            .groupByStr(false, List.of("t.station_id"))
        """.trimIndent())
        assertEquals("condition=false 应整条不产出", emptyList<String>(), statement.groupBy.map { it.columnName })
        assertEquals("condition=false 是合法空语义，不得留痕", emptyList<String>(), statement.unknownMethods)
        assertTrue(
            "SQL 不得含 GROUP BY：${SqlGenerator.generate(statement)}",
            !SqlGenerator.generate(statement).contains("GROUP BY"),
        )
    }

    // ------------------------------------------------------------------
    // orderByStr：isAsc 必须生效
    // ------------------------------------------------------------------

    fun testOrderByStrIsAscTrueRendersAsc() {
        val statement = parse("""
            .orderByStr(true, true, List.of("t.create_time", "t.id"))
        """.trimIndent())
        assertEquals(listOf("t.create_time", "t.id"), statement.orderBy.map { it.column.columnName })
        assertTrue("isAsc=true → ASC：${SqlGenerator.generate(statement)}", statement.orderBy.all { it.asc })
    }

    fun testOrderByStrIsAscFalseRendersDesc() {
        // 修前恒 ASC（orderByStrItems 硬编码 asc = true，且 isAsc 参数被当成列）。
        val statement = parse("""
            .orderByStr(true, false, List.of("t.create_time"))
        """.trimIndent())
        assertEquals(listOf("t.create_time"), statement.orderBy.map { it.column.columnName })
        assertTrue(
            "isAsc=false → DESC：${SqlGenerator.generate(statement)}",
            statement.orderBy.all { !it.asc },
        )
        assertTrue(
            "SQL 应含 DESC：${SqlGenerator.generate(statement)}",
            SqlGenerator.generate(statement).contains("ORDER BY t.create_time DESC"),
        )
    }

    fun testOrderByStrConditionFalseEmitsNothingAndNoWarn() {
        val statement = parse("""
            .orderByStr(false, true, List.of("t.create_time"))
        """.trimIndent())
        assertEquals("condition=false 应整条不产出", 0, statement.orderBy.size)
        assertEquals("condition=false 是合法空语义，不得留痕", emptyList<String>(), statement.unknownMethods)
        assertTrue(!SqlGenerator.generate(statement).contains("ORDER BY"))
    }

    // ------------------------------------------------------------------
    // orderByAscStr / orderByDescStr：本仓此前完全不识别（grep 零命中 → 走 else → unknownMethods）
    // ------------------------------------------------------------------

    fun testOrderByAscStrRecognized() {
        val statement = parse("""
            .orderByAscStr(List.of("t.create_time"))
        """.trimIndent())
        assertEquals(
            "orderByAscStr 是 orderByStr(condition, true, columns) 的别名，必须识别",
            listOf("t.create_time"),
            statement.orderBy.map { it.column.columnName },
        )
        assertEquals("不得报未知方法", emptyList<String>(), statement.unknownMethods)
        assertTrue(statement.orderBy.all { it.asc })
    }

    fun testOrderByDescStrRecognized() {
        val statement = parse("""
            .orderByDescStr(List.of("t.create_time", "t.id"))
        """.trimIndent())
        assertEquals(
            listOf("t.create_time", "t.id"),
            statement.orderBy.map { it.column.columnName },
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(
            "orderByDescStr → DESC：${SqlGenerator.generate(statement)}",
            statement.orderBy.all { !it.asc },
        )
    }

    fun testOrderByDescStrBooleanConditionStripped() {
        // orderByDescStr(boolean condition, List) 双参重载
        val statement = parse("""
            .orderByDescStr(true, List.of("t.create_time"))
        """.trimIndent())
        assertEquals(listOf("t.create_time"), statement.orderBy.map { it.column.columnName })
        assertTrue(
            "双参重载的 condition 必须剥离，不得渲染成列：${SqlGenerator.generate(statement)}",
            !SqlGenerator.generate(statement).contains("ORDER BY true"),
        )
    }

    /**
     * 工厂链写法（`JoinWrappers.lambda(Class).orderByDescStr(...)`）——与内联 `new` 构造、变量分步
     * 调用一起构成三种链形态，钉住 `orderByDescStr` 在链上被收进来并渲染成 DESC。
     *
     * 说明：本类**没能**造出「只因 `MPJ_STRUCTURE_METHOD_NAMES` 缺这两个名字就丢调用」的夹具——
     * `isPseudoConditionCall` 在 qualifier 是方法调用时还有按名称文本识别 Wrapper 的兜底，
     * 三种形态实测都放行。故 `WrapperLocator` 里补的两个名字属结构性对齐（与既有的
     * `groupByStr` / `orderByStr` 同池），不是本任务由红转绿的直接原因。
     */
    fun testOrderByDescStrInFactoryChainLocated() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.toolkit.JoinWrappers;
            import java.util.List;

            public class Demo {
                public void query() {
                    mapper.selectJoinList(UserEntity.class, JoinWrappers.lambda(UserEntity.class)
                            .selectAll()
                            .orderByDescStr(List.of("t.create_time")));
                }

                static class UserEntity {
                    private Long id;
                    private java.time.LocalDateTime createTime;
                }
            }
            """.trimIndent(),
        )
        val anchor = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "orderByDescStr" }
        val located = WrapperLocator.locateWithTable(anchor)
        assertNotNull("工厂链应可定位", located)
        assertEquals(
            "orderByDescStr 不得被伪条件过滤剔除（否则解析器无从生效）",
            listOf("selectAll", "orderByDescStr"),
            located!!.chain.calls.map { it.methodName },
        )
        val statement = ConverterRegistry.convert(located.chain, located.table!!) as SelectStatement
        assertEquals(listOf("t.create_time"), statement.orderBy.map { it.column.columnName })
        assertTrue("orderByDescStr → DESC", statement.orderBy.all { !it.asc })
        assertTrue(
            "orderByDescStr 不得进未知方法名单：${statement.unknownMethods}",
            statement.unknownMethods.none { it.startsWith("orderByDescStr") },
        )
    }

    // ------------------------------------------------------------------
    // in(...) 现有语义守卫：集合实参展开不得改坏 IN
    // ------------------------------------------------------------------

    fun testInWithArraysAsListStillRendersInList() {
        // 现有链路：`in(col, Arrays.asList("a","b"))` 经 psi 是单个 Placeholder → 渲染 IN (?)。
        // D292 V10 实测并固化了这个口径（ConditionNullSemanticsTest）。本任务若把集合字面量
        // 无差别展开，这里会变成 IN ('a','b')——语义上更准，但会推翻既有钉住的口径，
        // 且值列表位置的展开属另一个任务范畴。本用例保证「至少不退回成空条件 / 不报红字」。
        val statement = parse("""
            .in(UserEntity::getStationId, Arrays.asList("a", "b"))
        """.trimIndent())
        assertEquals("IN 的集合实参不得导致留痕", emptyList<String>(), statement.unknownMethods)
        val sql = SqlGenerator.generate(statement)
        assertTrue("IN 条件必须仍在：$sql", sql.contains("IN ("))
        assertTrue("IN 不得渲染成空括号：$sql", !sql.contains("IN ()"))
    }
}
