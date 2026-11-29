package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D302：MyBatis Dynamic SQL 残留静默丢弃的留痕（真实 PSI 用例）。
 *
 * 覆盖计划册 §1.8 Mds 清单里本次修的部分：
 *  - M4：`set(col)` 未等到赋值 / SET 完成方法未建模 → 该列 SET 丢失必须进 `unparsedSets`；
 *  - M1：where 段存在却整段解析不出 → 警示必须是「WHERE 解析失败」而不是「无 WHERE 条件」；
 *  - M2：官方形态的**链段级** `.and(col, cond)` / `.or(col, cond)` 不再被丢弃；
 *  - M3：`where(col, cond, and(...), or(...))` 的变长 AndOrCriteriaGroup 实参不再被丢弃；
 *  - M5：未建模段（groupBy）记名；
 *  - M6：select(...) 非列投影记名；`allColumns()` 属合法全列语义，不得误报。
 *
 * 官方 API 形态以 mybatis-dynamic-sql 1.5.2 / 2.0.0 源码为准（`AbstractWhereStarter`、
 * `WhereOperations`、`BooleanOperations`、`UpdateDSL.SetClauseFinisher`）。
 */
class MdsResidualEmitTraceTest : BasePlatformTestCase() {

    /** 按方法名取文件内第一个方法调用表达式。 */
    private fun call(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    private fun convertUpdate(code: String): UpdateStatement {
        myFixture.configureByText("Demo.java", wrap(code))
        val preview = MdsConverter.convert(call("update"))
        assertNotNull("update 链应产出预览", preview)
        return preview!!.statement as UpdateStatement
    }

    /**
     * javap 镜像的最小 stub（SqlTable/SqlColumn 常量声明处解析 + 官方静态工厂）。
     * 只声明「会被 resolve 到」的类型与字段；链上方法名不要求可解析（PSI 层按名字分派）。
     */
    private val stubs = """
        class SqlTable {
            protected SqlTable(String tableName) {}
            protected SqlColumn column(String name, int jdbcType) { return null; }
            public BasicColumn allColumns() { return null; }
        }

        class SqlColumn {
            public SqlColumn descending() { return null; }
            public SqlColumn ascending() { return null; }
        }

        class BasicColumn {}

        class AndOrCriteriaGroup {}

        class SqlBuilder {
            public static SqlBuilder isEqualTo(Object value) { return null; }
            public static SqlBuilder isNotEqualTo(Object value) { return null; }
            public static SqlBuilder isGreaterThan(Object value) { return null; }
            public static SqlBuilder isGreaterThanOrEqualTo(Object value) { return null; }
            public static SqlBuilder isLessThan(Object value) { return null; }
            public static SqlBuilder isLessThanOrEqualTo(Object value) { return null; }
            public static SqlBuilder isLike(Object value) { return null; }
            public static SqlBuilder isNotLike(Object value) { return null; }
            public static BetweenBuilder isBetween(Object value) { return null; }
            public static AndOrCriteriaGroup and(SqlColumn column, SqlBuilder predicate) { return null; }
            public static AndOrCriteriaGroup or(SqlColumn column, SqlBuilder predicate) { return null; }
            public static BasicColumn count() { return null; }
        }

        class BetweenBuilder {
            public SqlBuilder and(Object value2) { return null; }
        }

        class SqlTableHolder {
            public static final UserTable user = new UserTable();
            public static final SqlColumn userId = user.id;
            public static final SqlColumn userName = user.userName;
            public static final SqlColumn age = user.age;

            public static class UserTable extends SqlTable {
                public final SqlColumn id = column("id", 0);
                public final SqlColumn userName = column("user_name", -1);
                public final SqlColumn age = column("age", 0);
                public UserTable() { super("t_user"); }
            }
        }
    """.trimIndent()

    private fun wrap(body: String): String = """
        public class Demo {
            $body
        }

        $stubs
    """.trimIndent()

    // ------------------------------------------------------------------
    // M4：SET 失败留痕
    // ------------------------------------------------------------------

    fun testM4UnfinishedSetIsTraced() {
        // `set(col)` 后直接 where：该列 SET 从未赋值 → 列丢失，必须可见
        val statement = convertUpdate(
            """
            public void demo() {
                int rows = org.mybatis.dynamic.sql.dsl.UpdateDSL.update(SqlTableHolder.user)
                    .set(SqlTableHolder.userName)
                    .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1))
                    .build()
                    .render(null);
            }
            """,
        )
        assertTrue("未完成的 set 必须留痕，实际=${statement.unparsedSets}", statement.unparsedSets.isNotEmpty())
        assertTrue("未完成的 set 不应产出 SET 子句", statement.sets.isEmpty())
    }

    fun testM4UnmodelledSetFinisherIsTracedAndPendingCleared() {
        // equalToNull()（官方 SetClauseFinisher 方法）本转换器未建模 → 该列 SET 丢失；
        // 且挂起列必须清空，不能让后续 set 的值串到上一列。
        val statement = convertUpdate(
            """
            public void demo() {
                int rows = org.mybatis.dynamic.sql.dsl.UpdateDSL.update(SqlTableHolder.user)
                    .set(SqlTableHolder.age)
                    .equalToNull()
                    .set(SqlTableHolder.userName)
                    .equalTo("b")
                    .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1))
                    .build()
                    .render(null);
            }
            """,
        )
        assertTrue("equalToNull 的列设置丢失必须留痕，实际=${statement.unparsedSets}", statement.unparsedSets.isNotEmpty())
        assertEquals("后续 set 必须挂在自己列上（数据不能错位）", 1, statement.sets.size)
        assertEquals("user_name", statement.sets[0].column?.columnName)
    }

    // ------------------------------------------------------------------
    // M1：WHERE 解析失败 vs 没写 WHERE
    // ------------------------------------------------------------------

    fun testM1WherePredicateInVariableReportsParseFailure() {
        // 谓词存在变量里：整条 WHERE 解析不出——警示不能是「无 WHERE 条件（你没写）」
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    Object cond = null;
                    int rows = org.mybatis.dynamic.sql.dsl.DeleteDSL.deleteFrom(SqlTableHolder.user)
                        .where(cond)
                        .build()
                        .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("deleteFrom"))
        assertNotNull(preview)
        val warning = preview!!.warning.orEmpty()
        assertTrue("必须是 WHERE 解析失败文案，实际=$warning", warning.contains("WHERE 条件无法静态解析"))
        assertFalse("不得说成「无 WHERE 条件」", warning.contains("无 WHERE 条件"))
        val statement = preview.statement as DeleteStatement
        assertTrue("WHERE 解析失败必须记名，实际=${statement.unknownMethods}", statement.unknownMethods.isNotEmpty())
        assertTrue("WHERE 段确实从 SQL 消失", !preview.sql.contains("WHERE"))
    }

    fun testM1WhereColumnUnresolvableIsTraced() {
        // 两参形态但谓词是变量：同样不能静默丢掉整条 WHERE
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    Object cond = null;
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                            .from(SqlTableHolder.user)
                            .where(SqlTableHolder.userId, cond)
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        val statement = preview!!.statement as SelectStatement
        assertTrue(
            "解析不出 WHERE 的 where 调用要进 unknownMethods，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("where(") },
        )
    }

    // ------------------------------------------------------------------
    // M2：链段级 and/or
    // ------------------------------------------------------------------

    fun testM2ChainSegmentAndOrAreRendered() {
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                            .from(SqlTableHolder.user)
                            .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1))
                            .and(SqlTableHolder.userName, SqlBuilder.isEqualTo("a"))
                            .or(SqlTableHolder.age, SqlBuilder.isGreaterThan(18))
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        val sql = preview!!.sql
        assertTrue("链段 .and(...) 的条件不能消失，实际=$sql", sql.contains("user_name = 'a'"))
        assertTrue("链段 .or(...) 必须是 OR 而不是被改写成 AND，实际=$sql", sql.contains(" OR "))
        val statement = preview.statement as SelectStatement
        assertTrue("链段 and/or 都建模成功时不应留痕，实际=${statement.unknownMethods}", statement.unknownMethods.isEmpty())
    }

    fun testM2OfficialPredicateNamesAreRendered() {
        // 官方工厂名带 is 前缀（isGreaterThan / isLessThanOrEqualTo / isNotLike），
        // 名字表写错会让整条比较条件消失——这里连同取反 LIKE 一起钉住
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                            .from(SqlTableHolder.user)
                            .where(SqlTableHolder.userId, SqlBuilder.isGreaterThan(1))
                            .and(SqlTableHolder.age, SqlBuilder.isLessThanOrEqualTo(60))
                            .and(SqlTableHolder.userName, SqlBuilder.isNotLike("x%"))
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        val sql = preview!!.sql
        assertTrue("isGreaterThan 必须渲染，实际=$sql", sql.contains("id > 1"))
        assertTrue("isLessThanOrEqualTo 必须渲染，实际=$sql", sql.contains("age <= 60"))
        assertTrue("isNotLike 必须取反，实际=$sql", sql.contains("NOT LIKE 'x%'"))
        val statement = preview.statement as SelectStatement
        assertTrue("官方谓词名都应建模成功，实际=${statement.unknownMethods}", statement.unknownMethods.isEmpty())
    }

    fun testM2BetweenBuilderFormIsRendered() {
        // 官方 BETWEEN 是 Builder 形态：isBetween(v1).and(v2)（AndGatherer.and）
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                            .from(SqlTableHolder.user)
                            .where(SqlTableHolder.age, SqlBuilder.isBetween(18).and(60))
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        assertTrue("isBetween(v1).and(v2) 必须渲染成 BETWEEN，实际=${preview!!.sql}", preview.sql.contains("age BETWEEN 18 AND 60"))
    }

    // ------------------------------------------------------------------
    // M3：where 变长 AndOrCriteriaGroup 实参
    // ------------------------------------------------------------------

    fun testM3WhereVarargAndOrCriteriaAreRendered() {
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                            .from(SqlTableHolder.user)
                            .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1),
                                SqlBuilder.and(SqlTableHolder.userName, SqlBuilder.isEqualTo("a")))
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        assertTrue(
            "where 的第 3 个起实参（AndOrCriteriaGroup）不能丢，实际=${preview!!.sql}",
            preview.sql.contains("user_name = 'a'"),
        )
    }

    // ------------------------------------------------------------------
    // M5：未建模段记名
    // ------------------------------------------------------------------

    fun testM5UnmodelledSegmentIsTraced() {
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                            .from(SqlTableHolder.user)
                            .groupBy(SqlTableHolder.userName)
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        val statement = preview!!.statement as SelectStatement
        assertTrue(
            "未建模的 groupBy 段必须记名，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("groupBy(") },
        )
    }

    fun testM5TerminalSegmentsStaySilent() {
        // 反向守卫：build/render 无 SQL 语义，不得记名
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                            .from(SqlTableHolder.user)
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        val statement = preview!!.statement as SelectStatement
        assertTrue("build/render 不得记名，实际=${statement.unknownMethods}", statement.unknownMethods.isEmpty())
    }

    // ------------------------------------------------------------------
    // M6：select 投影
    // ------------------------------------------------------------------

    fun testM6SelectNonColumnArgIsTraced() {
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlBuilder.count())
                            .from(SqlTableHolder.user)
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        val statement = preview!!.statement as SelectStatement
        assertTrue(
            "非列投影（count()）会被降级成全列展开，必须记名，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("select(") },
        )
    }

    fun testM6AllColumnsIsLegalEmptyProjection() {
        // 反向守卫：allColumns() 就是「全列」语义，不得误报
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    java.util.List<java.util.Map<String, Object>> rows =
                        org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.user.allColumns())
                            .from(SqlTableHolder.user)
                            .build()
                            .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("select"))
        assertNotNull(preview)
        val statement = preview!!.statement as SelectStatement
        assertTrue("allColumns() 不得记名，实际=${statement.unknownMethods}", statement.unknownMethods.isEmpty())
    }
}