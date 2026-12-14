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
 * D298：{@code selectFilter(Class, Predicate)} / {@code select(Class, Predicate)} 必须按<b>传入类</b>取列
 * （真实 PSI 用例，MyBatis-Plus-Join 官方语义）。
 *
 * <p>官方源码（mybatis-plus-join-core-1.5.8-sources.jar,
 * com/github/yulichang/wrapper/interfaces/Query.java:70-76）：
 * {@code selectFilter(Class<E> entityClass, Predicate<SelectCache>)} 里
 * {@code ColumnCache.getListField(entityClass)} ← 按<b>传入类</b>取列。
 *
 * <p>修复前本仓用主表 {@code table.allColumnNames}（首参 Class 完全没读），于是
 * {@code selectFilter(AddressEntity.class, s -> ...)} 过滤的是<b>主表</b>的列（列集错）。本类用两个实体类
 * （主表 {@code UserEntity} + 另一实体 {@code AddressEntity}）钉住「取的是传入类的列」。
 *
 * <p>夹具形态：内联伪造 {@code MPJLambdaWrapper}（LightPlatform 无 MPJ 依赖索引；同
 * {@code CustomWrapperServicePreviewTest} 先例），{@code AddressEntity.class} 是本文件内真实可解析的类字面量
 * ——{@code ArgResolver} 的 {@code selectFilter} 首参路径（{@code resolveJoinClass}）据此产出 {@code EntityRefArg}。
 */
public class SelectFilterClassArgPsiTest extends BasePlatformTestCase {

    private PsiMethodCallExpression anchorSelectFilter() {
        return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(),
                        e -> e instanceof PsiMethodCallExpression))
                .map(e -> (PsiMethodCallExpression) e)
                .filter(e -> "selectFilter".equals(e.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
    }

    /** 解析链 → 转换 → 语句模型（经 MpjLambdaConverter，真实 PSI 全链路）。 */
    private SelectStatement statementOf(String code) {
        myFixture.configureByText("Demo.java", code);
        LocatedWrapper located = WrapperLocator.locateWithTable(anchorSelectFilter());
        assertNotNull("应定位到 selectFilter 所在 wrapper 链", located);
        cn.song.mybatisplus.visualizer.model.TableInfo table = located.getTable();
        assertNotNull("应解析出主表实体", table);
        SqlStatement converted = ConverterRegistry.INSTANCE.convert(located.getChain(), table);
        assertNotNull("MPJLambdaWrapper 链应转换为 SelectStatement", converted);
        return (SelectStatement) converted;
    }

    /** 主表 UserEntity + 另一实体 AddressEntity（列名与主表不重叠）。 */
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
     * 黑名单：{@code s -> !s.getColumn().equals("id")} → AddressEntity 的列减 id。
     *
     * <p>修复前：过滤的是 UserEntity 的列（id, name 减 id → name），且与 selectAll 的主表列无关。
     */
    public void testSelectFilterBlacklistUsesPassedClassColumns() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .selectFilter(AddressEntity.class, s -> !s.getColumn().equals("id"))
                    .eq(UserEntity::getId, 1L)
                """.stripIndent()));
        assertEquals(
                "列集必须是传入类 AddressEntity 的列（id,user_id,city 减 id）",
                List.of("id", "name", "user_id", "city"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                "列前缀 = wrapper 自身别名（MPJ 主表别名 t）",
                List.of("t", "t", "t", "t"),
                statement.getSelectColumns().stream().map(c -> c.getTableAlias()).toList());
        assertEquals(
                """
                        SELECT t.id, t.name, t.user_id, t.city
                        FROM user_entity t
                        WHERE t.id = 1
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /** 白名单：{@code s -> s.getColumn().equals("city")} → 只有 AddressEntity 的 city。 */
    public void testSelectFilterWhitelistUsesPassedClassColumns() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .selectFilter(AddressEntity.class, s -> s.getColumn().equals("city"))
                """.stripIndent()));
        assertEquals(
                "白名单命中的必须是传入类的列",
                List.of("id", "name", "city"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
        assertEquals(
                """
                        SELECT t.id, t.name, t.city
                        FROM user_entity t
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("正常解析不应留痕", List.of(), statement.getUnknownMethods());
    }

    /**
     * 零列合法：谓词把所有列都过滤掉（{@code s -> false} 的静态等价形态）→ <b>零列且不留痕</b>。
     *
     * <p>官方 {@code selectFilter(X.class, x -> false)} 的结果就是零列（D286 已有结论），不是解析失败。
     */
    public void testSelectFilterZeroColumnsIsLegalAndSilent() {
        SelectStatement statement = statementOf(demo(
                "MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()\n"
                        + "            .selectFilter(AddressEntity.class, s -> s.getColumn().equals(\"no_such_column\"))"));
        assertEquals("过滤出零列：selectColumns 为空", List.of(), statement.getSelectColumns());
        assertEquals("零列是合法语义，不得留痕", List.of(), statement.getUnknownMethods());
        // 渲染层语义：空 selectColumns = 「未显式指定」→ 展开主表全列（既有口径，D286 记录）
        assertEquals(
                """
                        SELECT t.id, t.name
                        FROM user_entity t
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
    }

    /**
     * 首参解析不出（运行期变量传 Class）→ 留痕（面板红字），不静默按主表列兜底。
     */
    public void testSelectFilterUnresolvedClassArgLeavesTrace() {
        SelectStatement statement = statementOf(demo("""
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .selectFilter(entityClass, s -> s.getColumn().equals("city"))
                """.stripIndent(), "Class<?> entityClass = AddressEntity.class;"));
        assertTrue(
                // D299 之后留痕粒度是「方法名 + 实参摘要」（`selectFilter(entityClass, …)`），
                // 等值比较会失配，改用前缀判据。
                "首参不是可静态解析的类字面量 → 必须进 unknownMethods：" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("selectFilter")));
        assertEquals(
                "列集不可知时不得混入主表列的谓词过滤结果",
                List.of("id", "name"),
                statement.getSelectColumns().stream().map(c -> c.getColumnName()).toList());
    }
}
