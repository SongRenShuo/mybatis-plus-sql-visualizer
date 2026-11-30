package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.execute.DmlImpactEstimator
import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.JoinClause
import cn.song.mybatisplus.visualizer.model.JoinType
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.SetClause
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.MySqlDialect
import cn.song.mybatisplus.visualizer.sql.OracleDialect
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D305：写语句（UPDATE/DELETE）的 `LIMIT` 不再静默丢。
 *
 * 缺口（改前实测）：
 *  - [UpdateStatement] 无 `limit` 字段，MDS `update(...).limit(n)`、MP `last("LIMIT n")`
 *    解析成功后 limit 被整段丢弃 → 预览产出无 LIMIT 的 UPDATE（改得比用户写的多）；
 *  - MDS `deleteFrom(...).limit(n)` 同样没传 `ctx.limit`（模型有字段、生成器也渲染，纯接线漏传）。
 *
 * 官方 API 取证（决定 EasyQuery 半边不做）：easy-query 3.2.16 的 `Updatable` / `EntityUpdatable` /
 * `ExpressionUpdatable` 源码（`.m2/.../sql-core-3.2.16-sources.jar`、`sql-api-proxy-3.2.16-sources.jar`）
 * **均无 `limit` 方法**，即 `updatable(...).limit(n)` 不是官方 API——本类不做 EasyQuery 侧用例。
 */
class UpdateLimitGeneratorD305Test {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "device_info",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private fun statement(
        limit: LimitClause?,
        joins: List<JoinClause> = emptyList(),
        tableAlias: String? = null,
    ) = UpdateStatement(
        table = table,
        sets = listOf(SetClause(ColumnRef(columnName = "status"), SqlValue.Literal("1"))),
        conditions = listOf(Condition.Simple(ColumnRef(columnName = "id"), "=", SqlValue.Literal("1"))),
        tableAlias = tableAlias,
        joins = joins,
        limit = limit,
    )

    private fun render(update: UpdateStatement, dialect: cn.song.mybatisplus.visualizer.sql.Dialect) =
        SqlGenerator.generate(update, compact = true, dialect = dialect)

    @Test
    fun `D305_MySQL单表UPDATE带limit渲染LIMIT`() {
        val sql = render(statement(LimitClause(count = 10)), MySqlDialect)
        assertEquals("UPDATE device_info SET status = 1 WHERE id = 1 LIMIT 10", sql)
    }

    @Test
    fun `D305_Oracle不支持UPDATE_LIMIT不渲染`() {
        val sql = render(statement(LimitClause(count = 10)), OracleDialect)
        assertEquals("UPDATE device_info SET status = 1 WHERE id = 1", sql)
        assertTrue("不得出现 LIMIT：$sql", !sql.contains("LIMIT"))
    }

    @Test
    fun `D305_联表UPDATE不渲染LIMIT且注释留痕`() {
        val join = JoinClause(
            type = JoinType.LEFT,
            tableName = "address",
            alias = "t1",
            onConditions = listOf(Condition.Simple(ColumnRef("t1", "user_id"), "=", SqlValue.Literal("1"))),
        )
        val sql = render(statement(LimitClause(count = 10), joins = listOf(join), tableAlias = "t"), MySqlDialect)
        assertTrue("联表 UPDATE ... LIMIT 是非法语法，不得渲染：$sql", !sql.contains("LIMIT 10"))
        assertTrue("不静默丢：必须有注释留痕：$sql", sql.contains("联表 UPDATE 不支持 LIMIT"))
    }

    @Test
    fun `D305_带表别名UPDATE保守不渲染LIMIT且注释留痕`() {
        val sql = render(statement(LimitClause(count = 10), tableAlias = "t"), MySqlDialect)
        assertTrue("带别名形态按任务守门不渲染：$sql", !sql.contains("LIMIT 10"))
        assertTrue("不静默丢：必须有注释留痕：$sql", sql.contains("带表别名的 UPDATE 不渲染 LIMIT"))
    }

    @Test
    fun `D305_OFFSET形态UPDATE不渲染且注释留痕`() {
        val sql = render(statement(LimitClause(offset = SqlValue.Literal("5"), count = SqlValue.Literal("10"))), MySqlDialect)
        assertTrue("UPDATE 无 LIMIT offset, count 语法，不得渲染：$sql", !sql.contains("LIMIT 5"))
        assertTrue("不静默丢：必须有注释留痕：$sql", sql.contains("LIMIT offset, count"))
    }

    @Test
    fun `D305_方言能力默认跟随DELETE`() {
        assertTrue("MySQL 支持 UPDATE LIMIT", MySqlDialect.supportsUpdateLimit)
        assertTrue("MySQL 两侧同源", MySqlDialect.supportsDeleteLimit)
        assertTrue("Oracle 不支持 UPDATE LIMIT", !OracleDialect.supportsUpdateLimit)
    }

    @Test
    fun `D308_openGauss族单表UPDATE带limit渲染LIMIT`() {
        // D308 后账：openGauss / GaussDB 的 `UPDATE ... LIMIT` 语义已用临时表验证（3 行表只改 1 行），
        // 能力面翻 true 之后渲染要跟上——少渲染的方向是「预览比用户语句宽，照预览复制就多改」。
        listOf(
            cn.song.mybatisplus.visualizer.sql.OpenGaussDialect,
            cn.song.mybatisplus.visualizer.sql.GaussDbDialect,
        ).forEach { dialect ->
            assertEquals(
                "${dialect.name}：UPDATE ... LIMIT 应渲染",
                "UPDATE device_info SET status = 1 WHERE id = 1 LIMIT 10",
                render(statement(LimitClause(count = 10)), dialect),
            )
        }
    }
}

/**
 * 同文件内的 MP Wrapper 链接线用例：`LambdaUpdateWrapper.last("LIMIT n")` 与删除族同形态
 * （解析成功却被整段丢弃），D305 一并接回。
 */
class UpdateTailLimitWrapperD305Test {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "device_info",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    private fun lastCall(text: String) =
        WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal(text))))

    private fun updateChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity", calls.toList())

    @Test
    fun `D305_LambdaUpdate的last_LIMIT进语句模型并渲染`() {
        val statement = LambdaUpdateConverter.convert(
            updateChain(
                WrapperCall("set", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")), WrapperArg.ValueArg(SqlValue.Literal("1")))),
                eqCall("id", "1"),
                lastCall("LIMIT 10"),
            ),
            table,
        ) as UpdateStatement
        assertNotNull("last(\"LIMIT 10\") 解析成功，limit 必须进语句模型（改前为 null）", statement.limit)
        assertEquals(
            "UPDATE device_info SET status = 1 WHERE id = 1 LIMIT 10",
            SqlGenerator.generate(statement, compact = true, dialect = MySqlDialect),
        )
    }

    @Test
    fun `D305_无last时UPDATE的limit为空`() {
        val statement = LambdaUpdateConverter.convert(
            updateChain(eqCall("id", "1")),
            table,
        ) as UpdateStatement
        assertNull(statement.limit)
    }
}

/**
 * DML 影响面预演：UPDATE 带 LIMIT 后读数必须同步收窄（否则说「命中行全改」而实际只改 n 行）。
 */
class UpdateLimitImpactD305Test {

    private fun probe(sql: String, dialect: cn.song.mybatisplus.visualizer.sql.Dialect): DmlImpactEstimator.Probe {
        val plan = DmlImpactEstimator.plan(sql, dialect)
        assertTrue("应可试算：$plan", plan is DmlImpactEstimator.Plan.Applicable)
        return (plan as DmlImpactEstimator.Plan.Applicable).probe
    }

    @Test
    fun `D305_UPDATE带LIMIT方言支持时收窄到n行`() {
        val p = probe("UPDATE t_user SET user_name = 'x' WHERE id > 0 LIMIT 10", MySqlDialect)
        assertEquals(10L, p.rowCap)
        assertTrue("试算也必须收窄：${p.probeSql}", p.probeSql.contains("LIMIT 10"))
    }

    @Test
    fun `D305_UPDATE带LIMIT方言不支持时不收窄`() {
        val p = probe("UPDATE t_user SET user_name = 'x' WHERE id > 0 LIMIT 10", OracleDialect)
        assertNull(p.rowCap)
        assertTrue("不得收窄：${p.probeSql}", !p.probeSql.contains("LIMIT"))
    }

    @Test
    fun `D305_联表UPDATE带LIMIT判不适用`() {
        val plan = DmlImpactEstimator.plan(
            "UPDATE t_user t LEFT JOIN address a ON a.user_id = t.id SET t.user_name = 'x' WHERE t.id > 0 LIMIT 10",
            MySqlDialect,
        )
        assertTrue("多表 UPDATE 改写不等价，应判不适用：$plan", plan is DmlImpactEstimator.Plan.NotApplicable)
    }
}

/**
 * MDS 端到端（真实 PSI）：`update(...).limit(n)` / `deleteFrom(...).limit(n)` 必须进语句模型。
 */
class MdsWriteLimitD305Test : BasePlatformTestCase() {

    private fun call(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    private val stubs = """
        class SqlTable {
            protected SqlTable(String tableName) {}
            protected SqlColumn column(String name, int jdbcType) { return null; }
        }

        class SqlColumn {
            public SqlColumn descending() { return null; }
        }

        class SqlBuilder {
            public static SqlBuilder isEqualTo(Object value) { return null; }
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

    private fun wrap(body: String): String = """
        public class Demo {
            $body
        }

        $stubs
    """.trimIndent()

    fun testD305MdsUpdateLimitEntersModelAndSql() {
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    int rows = org.mybatis.dynamic.sql.dsl.UpdateDSL.update(SqlTableHolder.user)
                        .set(SqlTableHolder.userName).equalTo("b")
                        .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1))
                        .limit(10)
                        .build()
                        .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("update"))
        assertNotNull("update 链应产出预览", preview)
        val statement = preview!!.statement as UpdateStatement
        assertNotNull("update(...).limit(10) 的 limit 必须进语句模型（改前为 null）", statement.limit)
        assertTrue("SQL 必须带 LIMIT 10：${preview.sql}", preview.sql.contains("LIMIT 10"))
    }

    fun testD305MdsDeleteFromLimitEntersModel() {
        myFixture.configureByText(
            "Demo.java",
            wrap(
                """
                public void demo() {
                    int rows = org.mybatis.dynamic.sql.dsl.DeleteDSL.deleteFrom(SqlTableHolder.user)
                        .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1))
                        .limit(10)
                        .build()
                        .render(null);
                }
                """,
            ),
        )
        val preview = MdsConverter.convert(call("deleteFrom"))
        assertNotNull("deleteFrom 链应产出预览", preview)
        val statement = preview!!.statement as DeleteStatement
        assertNotNull("deleteFrom(...).limit(10) 的 limit 必须进语句模型（改前为 null）", statement.limit)
        assertTrue("SQL 必须带 LIMIT 10：${preview.sql}", preview.sql.contains("LIMIT 10"))
    }
}
