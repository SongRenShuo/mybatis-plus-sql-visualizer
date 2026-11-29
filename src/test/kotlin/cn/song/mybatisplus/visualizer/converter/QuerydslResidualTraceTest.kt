package cn.song.mybatisplus.visualizer.converter

import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * D301：Querydsl 残留缺口（Q1~Q7）的真实 PSI 用例。
 *
 * 与 `ui/QuerydslConverterTest` 的分工：那边测「能解析的形态渲染成什么」，这边测
 * **解析失败时留下什么痕迹**——即 [cn.song.mybatisplus.visualizer.model.SqlStatement.unknownMethods]
 * 与 [cn.song.mybatisplus.visualizer.model.UpdateStatement.unparsedSets]。
 *
 * 为什么必须走真实 PSI：这些缺口的触发条件都是「实参形态不可静态还原」
 * （`Expressions.lower(...)` 做 receiver、路径变量不是 Q 类、`booleanTemplate` 这类未知 op），
 * 纯逻辑单测构造 `WrapperCall` 造不出这些形态。
 *
 * 面板红字由 D295 的水管（`convertOtherOrm` 追加 `buildWarning(statement)`）渲染，
 * 本类只钉住**数据层**——名字进没进池、SET 失败有没有进 unparsedSets。
 */
class QuerydslResidualTraceTest : BasePlatformTestCase() {

    private fun call(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    /** Q 类 + 路径类型 + Expressions 静态工厂（`lower` / `booleanTemplate` / `stringPath`）。 */
    private val stubs = """
        class JPAQueryFactory {}

        class EntityPathBase<T> {}

        class NumberPath {
            public NumberPath eq(Object v) { return null; }
            public NumberPath gt(Object v) { return null; }
            public NumberPath desc() { return null; }
            public NumberPath asc() { return null; }
            public NumberPath nullsLast() { return null; }
            public NumberPath and(Object pred) { return null; }
        }

        class StringPath {
            public StringPath eq(Object v) { return null; }
            public StringPath contains(Object v) { return null; }
        }

        class BooleanPath {
            public BooleanPath and(Object pred) { return null; }
        }

        class Expressions {
            public static StringPath lower(StringPath path) { return null; }
            public static StringPath stringPath(String property) { return null; }
            public static BooleanPath booleanTemplate(String template) { return null; }
        }

        class BooleanBuilder {
            public BooleanBuilder and(Object pred) { return null; }
            public BooleanBuilder or(Object pred) { return null; }
        }

        class QUser extends EntityPathBase<User> {
            public static final QUser user = new QUser();
            public final NumberPath id = new NumberPath();
            public final StringPath name = new StringPath();
            public final NumberPath status = new NumberPath();
        }

        @jakarta.persistence.Entity
        @jakarta.persistence.Table(name = "t_user")
        class User {
            @jakarta.persistence.Id
            private Long id;

            private String name;

            private Integer status;
        }
    """.trimIndent()

    // ------------------------------------------------------------------
    // Q5：columns(...) 与 values(...) 的下标对齐（数据错位，最危险）
    // ------------------------------------------------------------------

    /**
     * `columns(id, badPath, name)` 里 badPath 解析失败。
     * 修前：列清单压缩成 [id, name]，值按下标取 → `name = 2`（错位，且语法完全合法）。
     * 修后：失败列与它的值成对剔除 → `id = 1, name = 3`，失败项进留痕。
     */
    fun testQ5UnresolvedColumnDoesNotShiftValues() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public long demo() {
                    Object badPath = null;
                    return queryFactory.insert(QUser.user)
                        .columns(QUser.user.id, badPath, QUser.user.name)
                        .values(1, 2, 3)
                        .execute();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("insert"))
        assertNotNull("insert 链应产出预览", preview)
        val sql = preview!!.sql
        assertTrue("列清单应保留 id,name：$sql", sql.contains("(id, name)"))
        assertTrue("值必须与列同下标：id=1、name=3（不是 name=2）：$sql", sql.contains("VALUES (1, 3)"))
        assertFalse("不得把错位的值渲染出来：$sql", sql.contains("VALUES (1, 2)"))
        assertTrue(
            "失败列必须留痕（INSERT 无语句模型，走 QdPreview.warning）：${preview.warning}",
            preview.warning?.contains("badPath") == true,
        )
    }

    // ------------------------------------------------------------------
    // Q4：parseSet 无收集器 → 全失败产出无 SET 的非法 UPDATE
    // ------------------------------------------------------------------

    fun testQ4UnresolvedSetGoesToUnparsedSets() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public long demo() {
                    return queryFactory.update(QUser.user)
                        .set(Expressions.stringPath("name"), "x")
                        .where(QUser.user.id.eq(1L))
                        .execute();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("update"))
        assertNotNull(preview)
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.UpdateStatement
        assertNotNull("update 链应产出 UpdateStatement", statement)
        assertTrue("SET 解析失败必须进 unparsedSets（修前为空）", statement!!.unparsedSets.isNotEmpty())
        assertTrue(
            "unparsedSets 应带实参摘要：${statement.unparsedSets}",
            statement.unparsedSets.any { it.startsWith("set(") },
        )
    }

    /**
     * 全部 SET 失败：`SqlGenerator` 的 `if (sets.isNotEmpty())` 使 SET 整段不渲染，
     * 产出 `UPDATE t_user WHERE id = 1`（语法非法）。修前零提示，修后 unparsedSets 兜住。
     */
    fun testQ4AllSetsFailLeavesIllegalUpdateButIsReported() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public long demo() {
                    return queryFactory.update(QUser.user)
                        .set(Expressions.stringPath("a"), 1)
                        .set(Expressions.stringPath("b"), 2)
                        .where(QUser.user.id.eq(1L))
                        .execute();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("update"))
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.UpdateStatement
        assertNotNull(statement)
        assertTrue("两处 SET 全失败 → 两条留痕：${statement!!.unparsedSets}", statement.unparsedSets.size == 2)
        assertTrue("修前产物就是这个非法 SQL：${preview.sql}", preview.sql.startsWith("UPDATE t_user\nWHERE id = 1"))
    }

    // ------------------------------------------------------------------
    // Q1：where(Predicate...) 变长实参丢一条 = 少一个 AND
    // ------------------------------------------------------------------

    fun testQ1VariadicWhereDroppedPredicateIsReported() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public Object demo() {
                    return queryFactory.selectFrom(QUser.user)
                        .where(QUser.user.status.eq(1), Expressions.lower(QUser.user.name).eq("x"))
                        .fetchOne();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("selectFrom"))
        assertNotNull(preview)
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.SelectStatement
        assertNotNull(statement)
        assertEquals("只解析出第一条谓词", 1, statement!!.conditions.size)
        assertTrue(
            "被丢弃的谓词必须留痕（修前为空）：${statement.unknownMethods}",
            statement.unknownMethods.isNotEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // Q2：and/or 单子收缩 —— 把 AND 悄悄消掉
    // ------------------------------------------------------------------

    fun testQ2AndWithUnsupportedChildIsReported() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public Object demo() {
                    return queryFactory.selectFrom(QUser.user)
                        .where(QUser.user.status.eq(1).and(Expressions.booleanTemplate("flag = 1")))
                        .fetchOne();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("selectFrom"))
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.SelectStatement
        assertNotNull(statement)
        assertTrue(
            "and 的子谓词解析失败必须留痕（否则 AND 被静默消掉）：${statement!!.unknownMethods}",
            statement.unknownMethods.isNotEmpty(),
        )
        assertTrue("SQL 仍只渲染能解析的那半：${preview.sql}", preview.sql.contains("WHERE status = 1"))
    }

    // ------------------------------------------------------------------
    // Q3：BooleanBuilder 单条 continue / 全部失败 → WHERE 整段消失
    // ------------------------------------------------------------------

    fun testQ3BooleanBuilderFailedEntryIsReported() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public Object demo() {
                    BooleanBuilder builder = new BooleanBuilder();
                    builder.and(Expressions.booleanTemplate("flag = 1"));
                    return queryFactory.selectFrom(QUser.user).where(builder).fetch();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("selectFrom"))
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.SelectStatement
        assertNotNull(statement)
        assertTrue("全部失败 → WHERE 整段消失，必须留痕：${statement!!.unknownMethods}", statement.unknownMethods.isNotEmpty())
        assertFalse("修前产物无 WHERE：${preview.sql}", preview.sql.contains("WHERE"))
    }

    // ------------------------------------------------------------------
    // Q6：parseOrderBy 变短
    // ------------------------------------------------------------------

    fun testQ6UnresolvedOrderByIsReported() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public Object demo() {
                    return queryFactory.selectFrom(QUser.user)
                        .orderBy(QUser.user.id.nullsLast())
                        .fetchOne();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("selectFrom"))
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.SelectStatement
        assertNotNull(statement)
        assertTrue("ORDER BY 变短必须留痕：${statement!!.unknownMethods}", statement.unknownMethods.isNotEmpty())
    }

    // ------------------------------------------------------------------
    // Q7：groupBy / having 整段静默
    // ------------------------------------------------------------------

    fun testQ7ResolvedGroupByRendersAndUnresolvedIsReported() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public Object demo() {
                    return queryFactory.selectFrom(QUser.user)
                        .groupBy(QUser.user.status, Expressions.stringPath("bad"))
                        .having(QUser.user.status.gt(1))
                        .fetch();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("selectFrom"))
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.SelectStatement
        assertNotNull(statement)
        assertEquals("能解析的分组列必须进 GROUP BY", listOf("status"), statement!!.groupBy.map { it.columnName })
        assertNotNull("having 必须被解析（修前整段丢弃）", statement.having)
        assertTrue("解析失败的分组列必须留痕：${statement.unknownMethods}", statement.unknownMethods.isNotEmpty())
        assertTrue("GROUP BY 应出现在 SQL：${preview.sql}", preview.sql.contains("GROUP BY status"))
        assertTrue("HAVING 应出现在 SQL：${preview.sql}", preview.sql.contains("HAVING status > 1"))
    }

    // ------------------------------------------------------------------
    // 反例守卫：全部能解析的链不得冒出留痕
    // ------------------------------------------------------------------

    fun testFullyResolvableChainHasNoTrace() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public Object demo() {
                    QUser qUser = QUser.user;
                    return queryFactory.selectFrom(QUser.user)
                        .where(QUser.user.status.eq(1), qUser.name.contains("x"))
                        .orderBy(QUser.user.id.desc())
                        .fetchOne();
                }
            }

            $stubs
            """.trimIndent(),
        )
        val preview = QuerydslConverter.convert(call("selectFrom"))
        val statement = preview!!.statement as? cn.song.mybatisplus.visualizer.model.SelectStatement
        assertNotNull(statement)
        assertEquals("正常链不得留痕：${statement!!.unknownMethods}", emptyList<String>(), statement.unknownMethods)
    }
}
