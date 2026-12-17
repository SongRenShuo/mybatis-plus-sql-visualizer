package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.sql.GeneratedSql;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * LESSONS L98 的<b>行为</b>执行者：批量展开成多条 {@code col = ?} 时，<b>每条占位符必须携带逐条唯一的参数键</b>。
 *
 * <p>判据（规则原文）：{@code generateWithParams} 的 {@code unresolvedParams.distinct().size == 展开条数}。
 * 共用匿名 {@code "?"} 时预览参数面板会为每列建一个输入框、却全部读写同一个 {@code paramValues} 键——改一个框
 * 全列跟着变、清除只写回首框（真机表现：「点清除没清干净、重开预览才正常」）。
 *
 * <h2>覆盖面</h2>
 *
 * <p>逐条钉<b>三种全列展开 API 里此前没有唯一键断言的两种</b>：
 * <ul>
 *   <li>MP/MPJ {@code setUpdateEntity(entity)} / {@code setUpdateEntityAndNull(entity)}（UpdateJoinConverter，
 *       既有 UpdateJoinDeleteJoinConverterTest 只断言了 SET 列与 SQL 文本，没断言键唯一）；</li>
 *   <li>Easy-Query {@code updatable(entity)}（未调 {@code setColumns} 时的实体全列近似）。</li>
 * </ul>
 *
 * <p>{@code setEntity(entity)} 一侧已有 {@code QueryWrapperParserSetEntityParamKeyTest}（含 {@code query#2} 去重），本类不重复。
 *
 * <p>命名单点：三条链路都必须经 {@link ParamSourceNaming} 生成键（规则原文「命名走 {@code ParamSourceNaming} 单点」），
 * 因此断言一律对照 {@code ParamSourceNaming.source(...)} 的产物，而不是硬编码前缀。
 */
public class L98EntitySetParamKeyUniquenessTest extends BasePlatformTestCase {

    /** 主表：user（对应 UserEntity，MPJ 默认主别名 t）。 */
    private static final TableInfo TABLE = new TableInfo(
            "UserEntity",
            "user",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("name", "name"),
                    new ColumnInfo("updateBy", "update_by"),
                    new ColumnInfo("age", "age")
            ));

    /** 非主键列（全列展开时的 SET 面）。 */
    private static final List<String> SET_COLUMNS = List.of("name", "update_by", "age");

    private static WrapperCall eqCall(String column, SqlValue value) {
        return new WrapperCall("eq", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(value)));
    }

    private static WrapperChain updateChain(WrapperCall... calls) {
        return new WrapperChain(WrapperType.UPDATE_JOIN, "UserEntity", List.of(calls));
    }

    private static List<String> paramsOf(WrapperChain chain) {
        GeneratedSql generated = SqlGenerator.generateWithParams(
                UpdateJoinConverter.INSTANCE.convert(chain, TABLE));
        return generated.getUnresolvedParams();
    }

    // ------------------------------------------------------------------
    // 1. MPJ setUpdateEntity / setUpdateEntityAndNull
    // ------------------------------------------------------------------

    /** {@code setUpdateEntity(entity)}：非主键每列一个唯一键，条数 == 键数，SQL 文本仍是逐列 {@code ?}。 */
    public void testSetUpdateEntity每列唯一参数键() {
        WrapperChain chain = updateChain(
                new WrapperCall("setUpdateEntity", List.of(new WrapperArg.ValueArg(new SqlValue.Placeholder("entity")))));
        List<String> params = paramsOf(chain);
        assertEquals(
                "展开条数必须等于唯一键数（共用 \"?\" 时这里只有 1 个键）",
                SET_COLUMNS.size(),
                params.stream().distinct().count());
        assertEquals(
                "键必须是 ParamSourceNaming 的产物（entity.<列名>）",
                SET_COLUMNS.stream().map(c -> ParamSourceNaming.source("entity", c)).toList(),
                params);
        String sql = SqlGenerator.generate(UpdateJoinConverter.INSTANCE.convert(chain, TABLE));
        assertTrue("SQL 文本必须保持逐列占位符形态：" + sql,
                sql.contains("SET t.name = ?, t.update_by = ?, t.age = ?"));
        assertTrue("SQL 里不得出现参数键（键只影响参数元数据）：" + sql, !sql.contains("entity."));
    }

    /** {@code setUpdateEntityAndNull(entity)}：同一判据（官方语义含 null 字段，静态不可区分，但键唯一性不变）。 */
    public void testSetUpdateEntityAndNull每列唯一参数键() {
        List<String> params = paramsOf(updateChain(
                new WrapperCall("setUpdateEntityAndNull", List.of(new WrapperArg.ValueArg(new SqlValue.Placeholder("query"))))));
        assertEquals(SET_COLUMNS.size(), params.stream().distinct().count());
        assertEquals(
                "实参名必须作前缀（query.<列名>）",
                SET_COLUMNS.stream().map(c -> ParamSourceNaming.source("query", c)).toList(),
                params);
    }

    /** 不可命名实参（{@code new UserEntity()}）回退 {@code entity} 前缀，但<b>仍然逐条唯一</b>。 */
    public void testSetUpdateEntity不可命名实参回退且仍唯一() {
        List<String> params = paramsOf(updateChain(
                new WrapperCall("setUpdateEntity", List.of(new WrapperArg.ValueArg(new SqlValue.Placeholder("new UserEntity()"))))));
        assertEquals(SET_COLUMNS.size(), params.stream().distinct().count());
        assertEquals(
                SET_COLUMNS.stream().map(c -> ParamSourceNaming.source(ParamSourceNaming.FALLBACK_PREFIX, c)).toList(),
                params);
    }

    /** SET 与 WHERE 两段的键域不得互撞（撞了就是「改 SET 框把 WHERE 值也改了」）。 */
    public void testSetUpdateEntity与条件段键域不互撞() {
        WrapperChain chain = updateChain(
                new WrapperCall("setUpdateEntity", List.of(new WrapperArg.ValueArg(new SqlValue.Placeholder("entity")))),
                eqCall("id", new SqlValue.Placeholder("req.id")));
        List<String> params = paramsOf(chain);
        assertEquals(
                "SET " + SET_COLUMNS.size() + " 条 + WHERE 1 条 ⇒ " + (SET_COLUMNS.size() + 1) + " 个唯一键",
                SET_COLUMNS.size() + 1,
                params.stream().distinct().count());
        assertTrue("WHERE 侧的键必须原样保留：" + params, params.contains("req.id"));
    }

    // ------------------------------------------------------------------
    // 2. Easy-Query updatable(entity)（未调 setColumns 的实体全列近似）
    // ------------------------------------------------------------------

    private static String easyEntity(String primaryKey) {
        return """
                @com.easy.query.core.annotation.Table("t_topic")
                class Topic {
                    @com.easy.query.core.annotation.Column(value = "$primaryKey", primaryKey = true)
                    private String id;

                    @com.easy.query.core.annotation.Column(value = "create_time")
                    private java.time.LocalDateTime createTime;

                    @com.easy.query.core.annotation.Column(value = "topic_name")
                    private String name;
                }
                """.replace("$primaryKey", primaryKey).stripIndent();
    }

    private EasyQueryConverter.EqPreview convertEasy(String body) {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private EasyEntityQuery easyEntityQuery;

                    $body
                }

                class EasyEntityQuery {}

                $entity
                """.replace("$body", body).replace("$entity", easyEntity("t_id")).stripIndent());
        PsiMethodCallExpression call = Arrays.stream(
                        PsiTreeUtil.collectElements(myFixture.getFile(), e -> e instanceof PsiMethodCallExpression))
                .map(e -> (PsiMethodCallExpression) e)
                .filter(e -> "updatable".equals(e.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
        EasyQueryConverter.EqPreview preview = EasyQueryConverter.convert(call);
        assertNotNull("updatable 链应产出预览", preview);
        return preview;
    }

    /**
     * {@code updatable(entity)}：SET 全列 + 主键 WHERE 每处一个唯一键。
     *
     * <p>修前形态：全部匿名 {@code ?} ⇒ 参数面板只有一个 {@code #?} 行、一个值填满全列（规则证据里的真机形态
     * 「15 列全被改成 2」）。
     */
    public void testEasyQueryUpdatable实体全列每处唯一参数键() {
        EasyQueryConverter.EqPreview preview = convertEasy("""
                public void update() {
                    Topic entity = new Topic();
                    easyEntityQuery.updatable(entity).execute();
                }
                """.stripIndent());
        List<String> sources = preview.getParamSources();
        assertEquals(
                "SET 2 列（非主键）+ 主键 WHERE 1 处 ⇒ 3 个键（修前是 1 个匿名键）",
                3,
                sources.size());
        assertEquals(
                "每处占位符必须各有一个唯一键：" + sources,
                sources.size(),
                sources.stream().distinct().count());
        assertEquals(
                "键必须是 ParamSourceNaming 的产物（entity.<列名>，列名取 @Column 的 value）：" + sources,
                List.of("entity.create_time", "entity.t_id", "entity.topic_name"),
                sources.stream().sorted().toList());
        assertTrue("SQL 必须是逐列 ? 占位：" + preview.getSql(), preview.getSql().contains("SET"));
        assertTrue("SQL 里不得出现参数键：" + preview.getSql(), !preview.getSql().contains("entity."));
    }
}
