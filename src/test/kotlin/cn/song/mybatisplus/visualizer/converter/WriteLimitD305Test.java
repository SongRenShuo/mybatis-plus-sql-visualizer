package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.execute.DmlImpactEstimator;
import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.JoinClause;
import cn.song.mybatisplus.visualizer.model.JoinType;
import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.SetClause;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.GaussDbDialect;
import cn.song.mybatisplus.visualizer.sql.MySqlDialect;
import cn.song.mybatisplus.visualizer.sql.OpenGaussDialect;
import cn.song.mybatisplus.visualizer.sql.OracleDialect;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D305：写语句（UPDATE/DELETE）的 {@code LIMIT} 不再静默丢。
 *
 * <p>缺口（改前实测）：
 * <ul>
 *   <li>UpdateStatement 无 {@code limit} 字段，MDS {@code update(...).limit(n)}、MP {@code last("LIMIT n")}
 *       解析成功后 limit 被整段丢弃 → 预览产出无 LIMIT 的 UPDATE（改得比用户写的多）；</li>
 *   <li>MDS {@code deleteFrom(...).limit(n)} 同样没传 {@code ctx.limit}（模型有字段、生成器也渲染，纯接线漏传）。</li>
 * </ul>
 *
 * <p>官方 API 取证（决定 EasyQuery 半边不做）：easy-query 3.2.16 的 {@code Updatable} / {@code EntityUpdatable} /
 * {@code ExpressionUpdatable} 源码<b>均无 {@code limit} 方法</b>，即 {@code updatable(...).limit(n)} 不是官方 API——
 * 本类不做 EasyQuery 侧用例。
 */
public class WriteLimitD305Test {

    // ==================================================================
    // 一、生成器层：UpdateLimitGeneratorD305Test
    // ==================================================================

    private static final TableInfo TABLE = new TableInfo(
            "DeviceInfoEntity",
            "device_info",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("status", "status")
            ));

    private static UpdateStatement statement(LimitClause limit, List<JoinClause> joins, String tableAlias) {
        // 8 参构造是 D305 改造后的形态（rawTailParams 之后追加 limit；车道A1 生产侧同步落位）。
        return new UpdateStatement(TABLE,
                List.of(new SetClause(new ColumnRef("status"), new SqlValue.Literal("1"))),
                List.<Condition>of(new Condition.Simple(new ColumnRef("id"), "=", new SqlValue.Literal("1"), null)),
                null, tableAlias, joins, List.<String>of(), List.<String>of(), List.<String>of(), limit);
    }

    private static String render(UpdateStatement update, Dialect dialect) {
        return SqlGenerator.generate(update, true, dialect, null);
    }

    @Test
    public void D305_MySQL单表UPDATE带limit渲染LIMIT() {
        String sql = render(statement(new LimitClause((Long) null, 10), List.of(), null), MySqlDialect.INSTANCE);
        assertEquals("UPDATE device_info SET status = 1 WHERE id = 1 LIMIT 10", sql);
    }

    @Test
    public void D305_Oracle不支持UPDATE_LIMIT不渲染() {
        String sql = render(statement(new LimitClause((Long) null, 10), List.of(), null), OracleDialect.INSTANCE);
        assertEquals("UPDATE device_info SET status = 1 WHERE id = 1", sql);
        assertTrue("不得出现 LIMIT：" + sql, !sql.contains("LIMIT"));
    }

    @Test
    public void D305_联表UPDATE不渲染LIMIT且注释留痕() {
        JoinClause join = new JoinClause(
                JoinType.LEFT,
                "address",
                "t1",
                List.of(new Condition.Simple(new ColumnRef("t1", "user_id"), "=", new SqlValue.Literal("1"), null)));
        String sql = render(statement(new LimitClause((Long) null, 10), List.of(join), "t"), MySqlDialect.INSTANCE);
        assertTrue("联表 UPDATE ... LIMIT 是非法语法，不得渲染：" + sql, !sql.contains("LIMIT 10"));
        assertTrue("不静默丢：必须有注释留痕：" + sql, sql.contains("联表 UPDATE 不支持 LIMIT"));
    }

    @Test
    public void D305_带表别名UPDATE保守不渲染LIMIT且注释留痕() {
        String sql = render(statement(new LimitClause((Long) null, 10), List.of(), "t"), MySqlDialect.INSTANCE);
        assertTrue("带别名形态按任务守门不渲染：" + sql, !sql.contains("LIMIT 10"));
        assertTrue("不静默丢：必须有注释留痕：" + sql, sql.contains("带表别名的 UPDATE 不渲染 LIMIT"));
    }

    @Test
    public void D305_OFFSET形态UPDATE不渲染且注释留痕() {
        String sql = render(statement(
                new LimitClause(new SqlValue.Literal("5"), new SqlValue.Literal("10")), List.of(), null),
                MySqlDialect.INSTANCE);
        assertTrue("UPDATE 无 LIMIT offset, count 语法，不得渲染：" + sql, !sql.contains("LIMIT 5"));
        assertTrue("不静默丢：必须有注释留痕：" + sql, sql.contains("LIMIT offset, count"));
    }

    @Test
    public void D305_方言能力默认跟随DELETE() {
        assertTrue("MySQL 支持 UPDATE LIMIT", MySqlDialect.INSTANCE.getSupportsUpdateLimit());
        assertTrue("MySQL 两侧同源", MySqlDialect.INSTANCE.getSupportsDeleteLimit());
        assertTrue("Oracle 不支持 UPDATE LIMIT", !OracleDialect.INSTANCE.getSupportsUpdateLimit());
    }

    @Test
    public void D308_openGauss族单表UPDATE带limit渲染LIMIT() {
        // D308 后账：openGauss / GaussDB 的 `UPDATE ... LIMIT` 语义已用临时表验证（3 行表只改 1 行），
        // 能力面翻 true 之后渲染要跟上——少渲染的方向是「预览比用户语句宽，照预览复制就多改」。
        for (Dialect dialect : List.of(OpenGaussDialect.INSTANCE, GaussDbDialect.INSTANCE)) {
            assertEquals(
                    dialect.getName() + "：UPDATE ... LIMIT 应渲染",
                    "UPDATE device_info SET status = 1 WHERE id = 1 LIMIT 10",
                    render(statement(new LimitClause((Long) null, 10), List.of(), null), dialect));
        }
    }

    // ==================================================================
    // 二、MP Wrapper 链接线：UpdateTailLimitWrapperD305Test
    // ==================================================================

    private static WrapperCall eqCall(String column, String value) {
        return new WrapperCall("eq", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(new SqlValue.Literal(value))));
    }

    private static WrapperCall lastCall(String text) {
        return new WrapperCall("last", List.of(new WrapperArg.ValueArg(new SqlValue.Literal(text))));
    }

    private static WrapperChain updateChain(WrapperCall... calls) {
        return new WrapperChain(WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity", List.of(calls));
    }

    @Test
    public void D305_LambdaUpdate的last_LIMIT进语句模型并渲染() {
        UpdateStatement statement = (UpdateStatement) LambdaUpdateConverter.INSTANCE.convert(
                updateChain(
                        new WrapperCall("set", List.of(
                                new WrapperArg.ColumnArg(new ColumnRef("status")),
                                new WrapperArg.ValueArg(new SqlValue.Literal("1")))),
                        eqCall("id", "1"),
                        lastCall("LIMIT 10")),
                TABLE);
        assertNotNull("last(\"LIMIT 10\") 解析成功，limit 必须进语句模型（改前为 null）", statement.getLimit());
        assertEquals(
                "UPDATE device_info SET status = 1 WHERE id = 1 LIMIT 10",
                SqlGenerator.generate(statement, true, MySqlDialect.INSTANCE, null));
    }

    @Test
    public void D305_无last时UPDATE的limit为空() {
        UpdateStatement statement = (UpdateStatement) LambdaUpdateConverter.INSTANCE.convert(
                updateChain(eqCall("id", "1")),
                TABLE);
        assertNull(statement.getLimit());
    }

    // ==================================================================
    // 三、DML 影响面预演：UpdateLimitImpactD305Test
    // ==================================================================

    private static DmlImpactEstimator.Probe probe(String sql, Dialect dialect) {
        DmlImpactEstimator.Plan plan = DmlImpactEstimator.plan(sql, dialect);
        assertTrue("应可试算：" + plan, plan instanceof DmlImpactEstimator.Applicable);
        return ((DmlImpactEstimator.Applicable) plan).probe();
    }

    @Test
    public void D305_UPDATE带LIMIT方言支持时收窄到n行() {
        DmlImpactEstimator.Probe p = probe("UPDATE t_user SET user_name = 'x' WHERE id > 0 LIMIT 10",
                MySqlDialect.INSTANCE);
        assertEquals(10L, (long) p.rowCap());
        assertTrue("试算也必须收窄：" + p.probeSql(), p.probeSql().contains("LIMIT 10"));
    }

    @Test
    public void D305_UPDATE带LIMIT方言不支持时不收窄() {
        DmlImpactEstimator.Probe p = probe("UPDATE t_user SET user_name = 'x' WHERE id > 0 LIMIT 10",
                OracleDialect.INSTANCE);
        assertNull(p.rowCap());
        assertTrue("不得收窄：" + p.probeSql(), !p.probeSql().contains("LIMIT"));
    }

    @Test
    public void D305_联表UPDATE带LIMIT判不适用() {
        DmlImpactEstimator.Plan plan = DmlImpactEstimator.plan(
                "UPDATE t_user t LEFT JOIN address a ON a.user_id = t.id SET t.user_name = 'x' WHERE t.id > 0 LIMIT 10",
                MySqlDialect.INSTANCE);
        assertTrue("多表 UPDATE 改写不等价，应判不适用：" + plan,
                plan instanceof DmlImpactEstimator.NotApplicable);
    }

    // ==================================================================
    // 四、MDS 端到端（真实 PSI）：MdsWriteLimitD305Test
    // ==================================================================

    /**
     * MDS 端到端（真实 PSI）：{@code update(...).limit(n)} / {@code deleteFrom(...).limit(n)} 必须进语句模型。
     * （k2j 布局：同文件多测试类在 Java 里合为一个嵌套组，方法名保留 master 原名。）
     */
    public static class MdsWriteLimitD305 extends BasePlatformTestCase {

        private PsiMethodCallExpression call(String name) {
            return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(),
                            e -> e instanceof PsiMethodCallExpression))
                    .map(e -> (PsiMethodCallExpression) e)
                    .filter(e -> name.equals(e.getMethodExpression().getReferenceName()))
                    .findFirst().orElseThrow();
        }

        private static final String STUBS = """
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
                """.stripIndent();

        private static String wrap(String body) {
            return """
                    public class Demo {
                        $body
                    }

                    $stubs
                    """.replace("$body", body).replace("$stubs", STUBS).stripIndent();
        }

        public void testD305MdsUpdateLimitEntersModelAndSql() {
            myFixture.configureByText("Demo.java", wrap("""
                    public void demo() {
                        int rows = org.mybatis.dynamic.sql.dsl.UpdateDSL.update(SqlTableHolder.user)
                            .set(SqlTableHolder.userName).equalTo("b")
                            .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1))
                            .limit(10)
                            .build()
                            .render(null);
                    }
                    """.stripIndent()));
            MdsConverter.MdsPreview preview = MdsConverter.INSTANCE.convert(call("update"));
            assertNotNull("update 链应产出预览", preview);
            UpdateStatement statement = (UpdateStatement) preview.getStatement();
            assertNotNull("update(...).limit(10) 的 limit 必须进语句模型（改前为 null）", statement.getLimit());
            assertTrue("SQL 必须带 LIMIT 10：" + preview.getSql(), preview.getSql().contains("LIMIT 10"));
        }

        public void testD305MdsDeleteFromLimitEntersModel() {
            myFixture.configureByText("Demo.java", wrap("""
                    public void demo() {
                        int rows = org.mybatis.dynamic.sql.dsl.DeleteDSL.deleteFrom(SqlTableHolder.user)
                            .where(SqlTableHolder.userId, SqlBuilder.isEqualTo(1))
                            .limit(10)
                            .build()
                            .render(null);
                    }
                    """.stripIndent()));
            MdsConverter.MdsPreview preview = MdsConverter.INSTANCE.convert(call("deleteFrom"));
            assertNotNull("deleteFrom 链应产出预览", preview);
            DeleteStatement statement = (DeleteStatement) preview.getStatement();
            assertNotNull("deleteFrom(...).limit(10) 的 limit 必须进语句模型（改前为 null）", statement.getLimit());
            assertTrue("SQL 必须带 LIMIT 10：" + preview.getSql(), preview.getSql().contains("LIMIT 10"));
        }
    }
}
