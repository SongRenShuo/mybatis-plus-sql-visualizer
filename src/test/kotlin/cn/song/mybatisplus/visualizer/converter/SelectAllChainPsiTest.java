package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.psi.LocatedWrapper;
import cn.song.mybatisplus.visualizer.psi.WrapperLocator;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * D303：MPJ_LAMBDA（{@code MPJLambdaWrapper}）链上 {@code selectAll} 的<b>真实 PSI</b> 端到端用例。
 *
 * <p>修复前两层问题：
 * <ul>
 *   <li>{@code ArgResolver} 没有 {@code selectAll} 的类参规则 → 首参落成类名字面量 ValueArg，不是 EntityRefArg；</li>
 *   <li>{@code MpjLambdaConverter.parseSelectAll} 首参完全不读、第二参被当成<b>列名前缀</b>拼进 columnName
 *       → {@code selectAll(AddressEntity.class, "a")} 产出 {@code t.aid}（该是 {@code a.id}）。</li>
 * </ul>
 *
 * <p>官方源码（mybatis-plus-join-core-1.5.8-sources.jar）：
 * {@code MPJLambdaWrapper.java:187-212}：{@code selectAll(Class)} / {@code selectAll(Class, SFunction...)} /
 * {@code selectAll(Class, String, SFunction...)} 均转 {@code Query.super.selectAll(...)}，列取<b>传入类</b>、
 * 别名取该类的 index/alias（联表实体即 join 别名）；{@code :222-224}：无参 {@code selectAll()} =
 * {@code selectAll(getEntityClass())}（主表全列）。
 *
 * <p>夹具形态同 {@code SelectFilterClassArgPsiTest}：内联伪造 {@code MPJLambdaWrapper} 的 import（LightPlatform
 * 无 MPJ 依赖索引），实体类在本文件内真实可解析。
 */
public class SelectAllChainPsiTest extends BasePlatformTestCase {

    private PsiMethodCallExpression anchorSelectAll() {
        return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(),
                        e -> e instanceof PsiMethodCallExpression))
                .map(e -> (PsiMethodCallExpression) e)
                .filter(e -> "selectAll".equals(e.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
    }

    /** 解析链 → 转换 → 语句模型（经 MpjLambdaConverter，真实 PSI 全链路）。 */
    private SelectStatement statementOf(String code) {
        myFixture.configureByText("Demo.java", code);
        LocatedWrapper located = WrapperLocator.locateWithTable(anchorSelectAll());
        assertNotNull("应定位到 selectAll 所在 wrapper 链", located);
        cn.song.mybatisplus.visualizer.model.TableInfo table = located.getTable();
        assertNotNull("应解析出主表实体", table);
        SqlStatement converted = ConverterRegistry.INSTANCE.convert(located.getChain(), table);
        assertNotNull("MPJLambdaWrapper 链应转换为 SelectStatement", converted);
        return (SelectStatement) converted;
    }

    /** 主表 UserEntity + 联表 AddressEntity（join 别名 "a"）。 */
    private static String demo(String chain) {
        return """
                import com.github.yulichang.wrapper.MPJLambdaWrapper;

                public class Demo {
                    public Object query() {
                        MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                            .leftJoin(AddressEntity.class, "a", AddressEntity::getUserId, UserEntity::getId)
                            .$chain;
                        return mapper.selectJoinList(UserEntity.class, wrapper);
                    }

                    static class UserEntity {
                        private Long id;
                        private String name;
                    }

                    static class AddressEntity {
                        private Long id;
                        private Long userId;
                        private String city;
                    }
                }
                """.replace("$chain", chain).stripIndent();
    }

    private SelectStatement joined(String code) {
        return statementOf(demo(code));
    }

    /** {@code selectAll(Joined.class)} → 联表实体的列 + <b>join 别名</b>（a.xxx），不是主表列。 */
    public void testSelectAllJoinedClassUsesJoinAlias() {
        SelectStatement statement = joined("selectAll(AddressEntity.class)");
        assertEquals(
                "列集必须是传入类 AddressEntity 的列（不是主表）",
                List.of("id", "user_id", "city"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                "列前缀必须是 join 别名 a（不是主表别名 t）",
                List.of("a", "a", "a"),
                statement.getSelectColumns().stream().map(c -> c.getTableAlias()).toList());
        assertEquals(
                """
                        SELECT a.id, a.user_id, a.city
                        FROM user_entity t
                        LEFT JOIN address_entity a ON a.user_id = t.id
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /** {@code selectAll(Joined.class, "a")} → a.xxx（修复前是 {@code t.aid} 这类拼坏形态）。 */
    public void testSelectAllJoinedClassWithPrefix() {
        SelectStatement statement = joined("selectAll(AddressEntity.class, \"a\")");
        assertEquals(
                "列集必须是传入类 AddressEntity 的列",
                List.of("id", "user_id", "city"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                "列前缀必须是字符串别名 a",
                List.of("a", "a", "a"),
                statement.getSelectColumns().stream().map(c -> c.getTableAlias()).toList());
        assertEquals(
                """
                        SELECT a.id, a.user_id, a.city
                        FROM user_entity t
                        LEFT JOIN address_entity a ON a.user_id = t.id
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /** {@code selectAll(Main.class)} → 主表列（回归守卫：不能因修联表而变成 association 列）。 */
    public void testSelectAllMainClassUsesMainAlias() {
        SelectStatement statement = joined("selectAll(UserEntity.class)");
        assertEquals(
                "列集必须是主表 UserEntity 的列",
                List.of("id", "name"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                "列前缀必须是主表别名 t",
                List.of("t", "t"),
                statement.getSelectColumns().stream().map(c -> c.getTableAlias()).toList());
        assertEquals(
                """
                        SELECT t.id, t.name
                        FROM user_entity t
                        LEFT JOIN address_entity a ON a.user_id = t.id
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /** 无参 {@code selectAll()} → 现状不变（主表全列 + 主表别名；回归守卫）。 */
    public void testNoArgSelectAllKeepsMainTableColumns() {
        SelectStatement statement = joined("selectAll()");
        assertEquals(
                "无参 selectAll() 是主表全列（MPJLambdaWrapper.java:222-224）",
                List.of("id", "name"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                "列前缀必须是主表别名 t",
                List.of("t", "t"),
                statement.getSelectColumns().stream().map(c -> c.getTableAlias()).toList());
        assertEquals(
                """
                        SELECT t.id, t.name
                        FROM user_entity t
                        LEFT JOIN address_entity a ON a.user_id = t.id
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("无参形态不得留痕", List.of(), statement.getUnknownMethods());
    }
}
