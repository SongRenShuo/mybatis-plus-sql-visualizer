package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.psi.LocatedWrapper;
import cn.song.mybatisplus.visualizer.psi.WrapperLocator;
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * MP 的三个纯开关（{@code checkSqlInjection} / {@code enableAutoMapping} / {@code disableAutoMapping}）在<b>真实 PSI</b> 链上不出红字。
 *
 * <p>三个方法都不产出 SQL 片段：{@code checkSqlInjection} 是运行期的注入校验，另外两个（MP 3.5.18 起）只影响
 * 结果集自动映射。2026-12-13 两轮真实 PSI 探针实测：MP 依赖解析得到的工程里，链上带它们时预览出
 * 「有 1 个链方法无法静态解析，其条件未出现在 SQL 中」——用户会以为条件丢了，其实 SQL 一个字没少。
 *
 * <p>夹具形态同当时的探针：内联一个可解析的同名 {@code QueryWrapper}（LightPlatform 没有 MP 依赖索引，
 * 真实的 {@code QueryWrapper} 类型解析不出来时，这几个调用会被 {@link WrapperLocator} 当伪条件剔掉，看不到问题）。
 * 家族维度的静默判定见 {@code UnknownMethodsSilentByFamilyTest}。
 *
 * <p>用例按仓内平台测试的惯例写成 {@code testXxx}、不加 {@code @Test}：JUnit 先按 JUnit 3
 * 认 TestCase 子类，反引号方法名在这里一个都发现不了，只会得到一条「No tests found」的失败（2026-12-13 实测）。
 */
public class WrapperPureSwitchChainPsiTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
    }

    private static String code(String call) {
        return """
                public class Demo {
                    private UserMapper mapper;

                    public void query() {
                        QueryWrapper<User> qw = new QueryWrapper<>();
                        $call
                        mapper.selectList(qw);
                    }

                    interface UserMapper {
                        java.util.List<User> selectList(QueryWrapper<User> qw);
                    }

                    static class User {
                        private String code;
                        private Integer status;
                    }

                    static class QueryWrapper<T> {
                        public QueryWrapper<T> eq(String column, Object val) { return this; }
                        public QueryWrapper<T> checkSqlInjection() { return this; }
                        public QueryWrapper<T> enableAutoMapping() { return this; }
                        public QueryWrapper<T> disableAutoMapping() { return this; }
                        public QueryWrapper<T> statusEq(Object val) { return this; }
                    }
                }
                """.replace("$call", call).stripIndent();
    }

    private record Read(String sql, String warning, List<String> unknownMethods) {
    }

    /** 走与 gutter 相同的入口（{@code SqlPreviewService.preview}）预览 {@code mapper.selectList(qw)}，另取解析层的 unknownMethods。 */
    private Read previewOf(String call) throws Exception {
        myFixture.configureByText("Demo.java", code(call));
        PsiMethodCallExpression anchor = Arrays.stream(
                        PsiTreeUtil.collectElements(myFixture.getFile(), e -> e instanceof PsiMethodCallExpression))
                .map(e -> (PsiMethodCallExpression) e)
                .filter(e -> "selectList".equals(e.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
        PreviewResult result = new SqlPreviewService(getProject()).preview(anchor);
        LocatedWrapper located = WrapperLocator.locateWithTable(anchor);
        assertNotNull("应定位到 selectList 实参上的 wrapper 链", located);
        SelectStatement statement = new QueryWrapperParser(located.getTable()).parse(located.getChain());
        return new Read(result != null ? result.getSql() : null,
                result != null ? result.getWarning() : null,
                statement.getUnknownMethods());
    }

    public void testPureSwitchesNoWarningSqlUnchanged() throws Exception {
        Read baseline = previewOf("qw.eq(\"code\", \"a\");");
        assertNull("基线本身不该有告警，实际：" + baseline.warning(), baseline.warning());
        for (String switchCall : List.of("checkSqlInjection()", "enableAutoMapping()", "disableAutoMapping()")) {
            Read read = previewOf("qw.eq(\"code\", \"a\")." + switchCall + ";");
            assertNull(switchCall + " 是纯开关，不该被报成无法静态解析，实际：" + read.warning(), read.warning());
            assertEquals(switchCall + " 不该进 unknownMethods", List.of(), read.unknownMethods());
            assertEquals(switchCall + " 不该改动 SQL", baseline.sql(), read.sql());
        }
    }

    public void testUnknownMethodWithConditionStillReported() throws Exception {
        Read read = previewOf("qw.eq(\"code\", \"a\").statusEq(1);");
        assertEquals(List.of("statusEq(1)"), read.unknownMethods());
        assertTrue("statusEq 的条件确实没进 SQL，必须留痕，实际：" + read.warning(),
                read.warning() != null && read.warning().contains("statusEq"));
    }
}
