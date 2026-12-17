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
import static org.junit.Assert.assertTrue;

/**
 * D304：{@code select(Class, Predicate)} 的<b>真实 PSI</b> 端到端用例（白/黑名单）。
 *
 * <p>缺陷形态（D298 只改了 {@code QueryWrapperParser} 的 {@code select} 分支，{@code ArgResolver} 没有对应的
 * 类参/谓词规则）：
 * <ul>
 *   <li>真实 PSI 下首参 {@code AddressEntity.class} 走兜底 → {@code ValueArg(Literal("AddressEntity"))}，
 *       第二参 lambda 走兜底 → {@code NestedArg}；两个 {@code as?} 都拿不到 → 落 {@code selectColumnArgs}
 *       → 首参变 {@code ColumnRef("AddressEntity")}（伪列 {@code SELECT AddressEntity}）、谓词整段丢；</li>
 *   <li>同一分支服务两处官方入口：MP 本体 {@code QueryWrapper.select(Class, Predicate)}（3.4.3.2+）与
 *       MPJ 的 {@code select(Class, Predicate)}（已标 @Deprecated 但仍可用），都不能静默出错。</li>
 * </ul>
 *
 * <p>夹具形态同 {@code SelectFilterClassArgPsiTest}：内联伪造 Wrapper 的 import（LightPlatform 无
 * MP/MPJ 依赖索引），实体类在本文件内真实可解析；全程走 {@code WrapperLocator} →
 * {@code ConverterRegistry} → {@code SqlGenerator}，不手工构造 {@code WrapperArg}（D294/D298 教训：
 * 夹具可达 ≠ 真实可达）。
 */
public class SelectClassPredicatePsiTest extends BasePlatformTestCase {

    private PsiMethodCallExpression anchorSelect() {
        return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(),
                        e -> e instanceof PsiMethodCallExpression))
                .map(e -> (PsiMethodCallExpression) e)
                .filter(e -> "select".equals(e.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
    }

    /** 解析链 → 转换 → 语句模型（经 ConverterRegistry，真实 PSI 全链路）。 */
    private SelectStatement statementOf(String code) {
        myFixture.configureByText("Demo.java", code);
        LocatedWrapper located = WrapperLocator.locateWithTable(anchorSelect());
        assertNotNull("应定位到 select 所在 wrapper 链", located);
        cn.song.mybatisplus.visualizer.model.TableInfo table = located.getTable();
        assertNotNull("应解析出主表实体", table);
        SqlStatement converted = ConverterRegistry.INSTANCE.convert(located.getChain(), table);
        assertNotNull("wrapper 链应转换为 SelectStatement", converted);
        return (SelectStatement) converted;
    }

    /** 主表 UserEntity + 另一实体 AddressEntity（列名与主表不重叠，便于区分列集来源）。 */
    private static String demo(String chain, String prelude) {
        String pre = prelude.isEmpty() ? "" : "                " + prelude + "\n";
        return """
                import com.github.yulichang.wrapper.MPJLambdaWrapper;

                public class Demo {
                    public Object query() {
                $pre
                $chain;
                        return mapper.selectJoinList(UserEntity.class, wrapper);
                    }

                    static class UserEntity {
                        private Long id;
                        private String name;

                        public Long getId() { return id; }
                        public String getName() { return name; }
                    }

                    static class AddressEntity {
                        private Long id;
                        private Long userId;
                        private String city;
                    }
                }
                """.replace("$pre", pre).replace("$chain", chain).stripIndent();
    }

    private static String demo(String chain) {
        return demo(chain, "");
    }

    /**
     * 黑名单：{@code select(AddressEntity.class, s -> !s.getColumn().equals("id"))}
     * → AddressEntity 的列减 id（修复前是伪列 {@code AddressEntity}，谓词整段丢）。
     */
    public void testBlacklistUsesPassedClassColumns() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select(AddressEntity.class, s -> !s.getColumn().equals("id"))
                    .eq(UserEntity::getId, 1L)
                """.stripIndent()));
        assertEquals(
                "列集必须是传入类 AddressEntity 的列（id,user_id,city 减 id），不能是伪列 AddressEntity",
                List.of("user_id", "city"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                "列前缀 = wrapper 自身别名（MPJ 主表别名 t）",
                List.of("t", "t"),
                statement.getSelectColumns().stream().map(c -> c.getTableAlias()).toList());
        assertEquals(
                """
                        SELECT t.user_id, t.city
                        FROM user_entity t
                        WHERE t.id = 1
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /** 白名单：{@code select(AddressEntity.class, s -> s.getColumn().equals("city"))} → 只有 city。 */
    public void testWhitelistUsesPassedClassColumns() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select(AddressEntity.class, s -> s.getColumn().equals("city"))
                """.stripIndent()));
        assertEquals(
                "白名单命中的必须是传入类的列",
                List.of("city"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                """
                        SELECT t.city
                        FROM user_entity t
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /**
     * MP 本体入口：非 lambda 的 {@code QueryWrapper.select(Class, Predicate)}（3.4.3.2+）。
     * 单表无别名前缀，列集取传入类。
     */
    public void testPlainQueryWrapperClassPredicateUsesPassedClassColumns() {
        SelectStatement statement = statementOf("""
                import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

                public class Demo {
                    public Object query() {
                        QueryWrapper<AddressEntity> wrapper = new QueryWrapper<AddressEntity>()
                            .select(AddressEntity.class, s -> s.getColumn().equals("city"))
                            .eq("user_id", 1L);
                        return mapper.selectList(wrapper);
                    }

                    static class AddressEntity {
                        private Long id;
                        private Long userId;
                        private String city;
                    }
                }
                """.stripIndent());
        assertEquals(
                "列集取传入类 AddressEntity 的过滤结果",
                List.of("city"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                """
                        SELECT city
                        FROM address_entity
                        WHERE user_id = 1
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /** 回归守卫：{@code select("name", "status")} 字符串列形态行为不变、零留痕。 */
    public void testStringColumnsUnchanged() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select("name", "status")
                """.stripIndent()));
        assertEquals(
                List.of("name", "status"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                """
                        SELECT name, status
                        FROM user_entity t
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("字符串列形态不是失败，不得留痕", List.of(), statement.getUnknownMethods());
    }

    /** 回归守卫：{@code select(Entity::getName)} 方法引用形态行为不变、零留痕。 */
    public void testLambdaColumnUnchanged() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select(UserEntity::getName)
                """.stripIndent()));
        assertEquals(
                List.of("name"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                "方法引用列仍带主表别名",
                List.of("t"),
                statement.getSelectColumns().stream().map(c -> c.getTableAlias()).toList());
        assertEquals(
                """
                        SELECT t.name
                        FROM user_entity t
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("方法引用列形态不是失败，不得留痕", List.of(), statement.getUnknownMethods());
    }

    /**
     * 首参是运行期 Class 变量（静态不可知）→ 留痕，<b>不出伪列</b>。
     *
     * <p>类变量形态在 PSI 层不是 {@code PsiClassObjectAccessExpression}，收窄规则不命中；
     * 保底口径与 {@code selectMax/Sum/...} 一致：这一列真的丢了，进面板警示。
     */
    public void testUnresolvedClassVariableLeavesTrace() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .select(entityClass, s -> s.getColumn().equals("city"))
                """.stripIndent(), "Class<?> entityClass = AddressEntity.class;"));
        assertTrue(
                "首参不是可静态解析的类字面量 → 必须进 unknownMethods：" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("select(")));
        assertEquals(
                "列集不可知时不得混入伪列（selectAll 主表列原样）",
                List.of("id", "name"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
    }
}
