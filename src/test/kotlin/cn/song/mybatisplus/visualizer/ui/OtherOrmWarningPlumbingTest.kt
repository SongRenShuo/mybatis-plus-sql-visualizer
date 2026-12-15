package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * D295：非 Wrapper 链（EasyQuery / MyBatis Dynamic SQL / Querydsl）的留痕水管。
 *
 * ## 问题（D295 修之前实测）
 *
 * 三家都走 `SqlPreviewService.convertOtherOrm`，那条路**只搬各自 Preview 的 `warning` 字段、
 * 从不调 `buildWarning`**。后果两层：
 *  1. 没有 conditionless 守卫——`whereObject(dto)` 这种「条件全在解析不了的段里」的链，
 *     静默渲染成 `SELECT 全列 FROM 表`（无 WHERE、零警示）；
 *  2. 即使把名字填进语句模型的 `unknownMethods`，面板也不显示。
 *
 * ## 本类钉什么
 *
 *  - **水管**：解析不了的 where 段名字必须出现在面板可见的 `warning` 上，且文本与 Wrapper 链
 *    **逐字同源**（直接调同一个纯函数比对，不复制字面量——L117 判据同源）；
 *  - **守卫**：零条件 + 有未识别条件段 → **不产出 SQL**，且明确说明「条件解析不了所以不给」，
 *    不能让用户看到一条看起来正常的全表 SQL；
 *  - **不误伤**：条件全部解析成功时 `warning` 必须为 null（否则正常代码变噪音红字）。
 *
 * 全部用例走真实 Java 源码（`BasePlatformTestCase` + `configureByText`），不手工拼链模型。
 */
class OtherOrmWarningPlumbingTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        PluginSettings.getInstance().state.injectTenantLine = false
    }

    override fun tearDown() {
        PluginSettings.getInstance().state.injectTenantLine = false
        PluginSettings.getInstance().state.dialect = PluginSettings.DEFAULT_DIALECT
        super.tearDown()
    }

    private fun newService() = SqlPreviewService(project)

    private fun call(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    // ------------------------------------------------------------------
    // EasyQuery
    // ------------------------------------------------------------------

    private val eqEntity = """
        @com.easy.query.core.annotation.Table("t_topic")
        class Topic {
            @com.easy.query.core.annotation.Column(value = "t_id", primaryKey = true)
            private String id;

            @com.easy.query.core.annotation.Column(value = "topic_name")
            private String name;
        }
    """.trimIndent()

    /**
     * 只写了 `whereObject(dto)`：条件整段落在 EasyQuery 的实体条件形态里，本转换器不建模。
     * 修之前：`SELECT t_id, topic_name FROM t_topic`（无 WHERE、零警示）。
     * 修之后：拒绝产出，并说明条件解析不了。
     */
    fun testEqWhereObjectOnlyRefusesFullTablePreview() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private EasyEntityQuery easyEntityQuery;

                public java.util.List<Topic> demo(Topic dto) {
                    return easyEntityQuery.queryable(Topic.class).whereObject(dto).toList();
                }
            }

            class EasyEntityQuery {}

            $eqEntity
            """.trimIndent(),
        )
        val result = newService().preview(call("queryable"))
        assertNotNull("识别为本家的链必须给结果（拒绝也要给明确原因），不能 return null 让下一家接手", result)
        assertEquals(
            "零条件 + 有未识别条件段时不得产出全表 SQL（R10 镜像形态）：${result!!.sql}",
            "",
            result.sql,
        )
        val warning = result.warning
        assertNotNull("拒绝产出必须给明确原因", warning)
        assertTrue("拒绝理由要点名解析不了的方法：$warning", warning!!.contains("whereObject"))
        assertTrue("拒绝文案要说明「因此不提供预览」：$warning", warning.contains("不提供预览"))
    }

    /**
     * 一条能解析的 `where` + 一条解析不了的 `whereObject`：条件非空 → 照常出 SQL，
     * 但必须红字点名漏掉的方法（这是「水管接通」的直接证据）。
     */
    fun testEqParsedWherePlusUnparsedWhereObjectWarns() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private EasyEntityQuery easyEntityQuery;

                public java.util.List<Topic> demo(Topic dto) {
                    return easyEntityQuery.queryable(Topic.class)
                        .where(o -> o.id().eq("123"))
                        .whereObject(dto)
                        .toList();
                }
            }

            class EasyEntityQuery {}

            $eqEntity
            """.trimIndent(),
        )
        val result = newService().preview(call("queryable"))
        assertNotNull(result)
        assertTrue("已解析的条件必须保留：${result!!.sql}", result.sql.contains("WHERE t_id = '123'"))
        val warning = result.warning
        assertNotNull("有链方法没解析出来必须可见（修前这条路完全不调 buildWarning）：${result.sql}", warning)
        assertTrue("红字要点名 whereObject：$warning", warning!!.contains("whereObject"))
        // L117 判据同源：这段文案必须与 Wrapper 链逐字相同（同一段 `[预览] 有 N 个链方法…`）
        assertTrue(
            "文案必须与 Wrapper 链同源（绿阶段改为直接比对共享纯函数产物）：$warning",
            warning.contains("个链方法无法静态解析，其条件未出现在 SQL 中"),
        )
    }

    /** 条件全部解析成功 → 不得出红字（否则正常代码被标成问题）。 */
    fun testEqFullyParsedChainHasNoWarning() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private EasyEntityQuery easyEntityQuery;

                public java.util.List<Topic> demo() {
                    return easyEntityQuery.queryable(Topic.class)
                        .where(o -> o.id().eq("123"))
                        .toList();
                }
            }

            class EasyEntityQuery {}

            $eqEntity
            """.trimIndent(),
        )
        val result = newService().preview(call("queryable"))
        assertNotNull(result)
        assertNull("全部解析成功不得出警示：${result!!.sql}", result.warning)
    }

    // ------------------------------------------------------------------
    // MyBatis Dynamic SQL
    // ------------------------------------------------------------------

    private val mdsStubs = """
        class SqlTable {
            protected SqlTable(String tableName) {}
            protected SqlColumn column(String name, int jdbcType) { return null; }
        }

        class SqlColumn {
            public SqlColumn descending() { return null; }
        }

        class SqlBuilder {
            public static SqlBuilder isEqualTo(Object value) { return null; }
            public SqlBuilder and(SqlColumn column, SqlBuilder predicate) { return null; }
        }

        class SqlTableHolder {
            public static final UserTable user = new UserTable();
            public static final SqlColumn userId = user.id;
            public static final SqlColumn userName = user.userName;

            public static class UserTable extends SqlTable {
                public final SqlColumn id = column("id", 0);
                public final SqlColumn userName = column("user_name", -1);
                public UserTable() { super("t_user"); }
            }
        }
    """.trimIndent()

    /**
     * `where(userId, pred)` 的谓词存在变量里（MDS 里极常见的 `buildCondition` 写法）——
     * 修之前 `parseWhereCall` 拿不到 `PsiMethodCallExpression` 就整段早退，
     * 产出 `SELECT id FROM t_user`（无 WHERE、零警示）。
     */
    fun testMdsWherePredicateVariableRefusesFullTablePreview() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public java.util.List<java.util.Map<String, Object>> demo(SqlBuilder pred) {
                    return org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                        .from(SqlTableHolder.user)
                        .where(SqlTableHolder.userId, pred)
                        .build()
                        .render(null);
                }
            }

            $mdsStubs
            """.trimIndent(),
        )
        val result = newService().preview(call("select"))
        assertNotNull("识别为 MDS 链必须给结果（拒绝也要给原因），不能 return null", result)
        assertEquals(
            "零条件 + 有未解析 where 段时不得产出全表 SQL：${result!!.sql}",
            "",
            result.sql,
        )
        val warning = result.warning
        assertNotNull("拒绝产出必须给明确原因", warning)
        assertTrue("拒绝理由要点名 where：$warning", warning!!.contains("where"))
        assertTrue("拒绝文案要说明「因此不提供预览」：$warning", warning.contains("不提供预览"))
    }

    /** 一条 where 解析成功 + 一条失败 → 出 SQL + 红字。 */
    fun testMdsParsedWherePlusUnparsedWhereWarns() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public java.util.List<java.util.Map<String, Object>> demo(SqlBuilder pred) {
                    return org.mybatis.dynamic.sql.dsl.SelectDSL.select(SqlTableHolder.userId)
                        .from(SqlTableHolder.user)
                        .where(SqlTableHolder.userId, org.mybatis.dynamic.sql.SqlBuilder.isEqualTo(1))
                        .where(SqlTableHolder.userName, pred)
                        .build()
                        .render(null);
                }
            }

            $mdsStubs
            """.trimIndent(),
        )
        val result = newService().preview(call("select"))
        assertNotNull(result)
        assertTrue("已解析条件保留：${result!!.sql}", result.sql.contains("WHERE id = 1"))
        val warning = result.warning
        assertNotNull("漏解析的 where 段必须可见：${result.sql}", warning)
        assertTrue("红字要点名 where：$warning", warning!!.contains("where"))
    }

    // ------------------------------------------------------------------
    // Querydsl
    // ------------------------------------------------------------------

    private val qdStubs = """
        class JPAQueryFactory {}

        class EntityPathBase<T> {}

        class NumberPath {
            public NumberPath eq(Object v) { return null; }
        }

        class StringPath {
            public StringPath eq(Object v) { return null; }
            public StringPath lower() { return null; }
        }

        class QUser extends EntityPathBase<User> {
            public static final QUser user = new QUser();
            public final NumberPath id = new NumberPath();
            public final StringPath name = new StringPath();
        }

        @jakarta.persistence.Entity
        @jakarta.persistence.Table(name = "t_user")
        class User {
            @jakarta.persistence.Id
            private Long id;

            private String name;
        }
    """.trimIndent()

    /**
     * `where(name.lower().eq("x"))`：`lower()` 这类函数表达式不在本转换器的表达式树覆盖范围内，
     * 修之前整条谓词静默丢弃 → `SELECT id, name FROM t_user`（无 WHERE、零警示）。
     */
    fun testQdUnsupportedExpressionRefusesFullTablePreview() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public User demo() {
                    return queryFactory.selectFrom(QUser.user)
                        .where(QUser.user.name.lower().eq("x"))
                        .fetchOne();
                }
            }

            $qdStubs
            """.trimIndent(),
        )
        val result = newService().preview(call("selectFrom"))
        assertNotNull("识别为 Querydsl 链必须给结果（拒绝也要给原因），不能 return null", result)
        assertEquals(
            "零条件 + 有未解析 where 段时不得产出全表 SQL：${result!!.sql}",
            "",
            result.sql,
        )
        val warning = result.warning
        assertNotNull("拒绝产出必须给明确原因", warning)
        // D301 起粒度是「方法名 + 实参摘要」：拒绝理由点名的是 `eq(...)` 而不是容器名 `where`。
        assertTrue("拒绝理由要点名丢掉的那条谓词：$warning", warning!!.contains("eq("))
        assertTrue("拒绝文案要说明「因此不提供预览」：$warning", warning.contains("不提供预览"))
    }

    /** where 变长实参里一条失败 → 条件非空 → 出 SQL + 红字（Q1 的可见性面）。 */
    fun testQdPartiallyParsedWhereWarns() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public User demo() {
                    return queryFactory.selectFrom(QUser.user)
                        .where(QUser.user.id.eq(1L), QUser.user.name.lower().eq("x"))
                        .fetchOne();
                }
            }

            $qdStubs
            """.trimIndent(),
        )
        val result = newService().preview(call("selectFrom"))
        assertNotNull(result)
        assertTrue("已解析条件保留：${result!!.sql}", result.sql.contains("WHERE id = 1"))
        val warning = result.warning
        assertNotNull("丢了一条谓词必须可见：${result.sql}", warning)
        // D301 起留痕粒度是「方法名 + 实参摘要」，丢的那条谓词标签形如 `eq(QUser.user.name.lower(), "x")`，
        // 不再叫 `where`——红字要点名的是**丢掉的谓词**（这正是用户能据此定位的东西），
        // 文案本身已写明「其条件未出现在 SQL 中」。
        assertTrue("红字要点名丢掉的那条谓词：$warning", warning!!.contains("eq("))
    }

    /** 条件全部解析成功 → 不得出红字。 */
    fun testQdFullyParsedChainHasNoWarning() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private JPAQueryFactory queryFactory;

                public User demo() {
                    return queryFactory.selectFrom(QUser.user)
                        .where(QUser.user.id.eq(1L))
                        .fetchOne();
                }
            }

            $qdStubs
            """.trimIndent(),
        )
        val result = newService().preview(call("selectFrom"))
        assertNotNull(result)
        assertNull("全部解析成功不得出警示：${result!!.sql}", result.warning)
    }
}
