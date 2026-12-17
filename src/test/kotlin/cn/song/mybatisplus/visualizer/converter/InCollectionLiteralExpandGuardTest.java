package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.psi.LocatedWrapper;
import cn.song.mybatisplus.visualizer.psi.WrapperLocator;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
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
 * D331（需求池 FR-0051）：{@code in} / {@code notIn} <b>值位集合字面量</b>展开 + 空集合留痕 + 无表可见归因。
 *
 * <h2>为什么必须是真实 PSI</h2>
 *
 * <p>本条反馈的源码形态是
 *
 * <pre>{@code
 * QueryWrapper qw = new QueryWrapper();
 * qw.in("Code", Arrays.asList("a", "b"));
 * }</pre>
 *
 * <p>它坏在两个<b>只在真实 PSI 链路上出现</b>的地方：
 * <ol>
 *   <li>{@code Arrays.asList("a","b")} 在 PSI 层是<b>一个</b> {@code PsiMethodCallExpression}，通用分支把整段落成
 *       {@code ValueArg(Placeholder("Arrays.asList(\"a\", \"b\")"))} → 渲染 {@code IN (?)}；面板按这个 source 找
 *       历史值，找不到就给空输入框——用户看到的就是「这条条件没有值」；</li>
 *   <li>raw {@code QueryWrapper}（无实体泛型）在 {@code WrapperLocator} 侧 {@code table = null}，{@code SqlPreviewService}
 *       直接 {@code return null}（静默），面板什么都不显示。</li>
 * </ol>
 *
 * <p>手工拼 {@code WrapperCall} 的夹具<b>造不出</b> ①（它造的是「PSI 层不会产生的形态」），也造不出 ②
 * （那是定位层的事实）。故本类全部走
 * {@code myFixture.configureByText} → {@code WrapperLocator.locateWithTable} → {@code SqlPreviewService.preview}
 * 的真实链路，判据对齐计划册 §五.1 语义对照表与 §七.1 验收判据。
 *
 * <h2>契约翻转记录（D292 V10 → D331-D1）</h2>
 *
 * <table border="1">
 *   <tr><th>源码</th><th>原契约（D292 V10）</th><th>新契约（D331-D1）</th></tr>
 *   <tr><td>{@code in(col, Arrays.asList("a","b"))}</td><td>{@code IN (?)} + 空值框</td><td>{@code IN ('a', 'b')} + 无输入框</td></tr>
 *   <tr><td>{@code in(col, List.of())}</td><td>{@code IN (?)}（真实源码走不到空值分支）</td><td>条件省略 + 红字留痕（D331-D2）</td></tr>
 *   <tr><td>{@code in(col, codes)}（变量）</td><td>{@code IN (?)}</td><td>不变</td></tr>
 *   <tr><td>{@code in(col, "a", "b")}（变参）</td><td>{@code IN ('a','b')}</td><td>不变</td></tr>
 *   <tr><td>{@code in(col, Sub.class, w -> …)}（子查询）</td><td>{@code IN (子查询)}</td><td>不变</td></tr>
 * </table>
 *
 * <p>翻转理由：V10 的顾虑是「没有用户输入时不臆造值」，而集合字面量的元素是<b>源码里写死的</b>，
 * 展开不是臆造；不展开则让「固定条件」在预览里恒为空，正是 FR-0051 的反馈。
 */
public class InCollectionLiteralExpandGuardTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /**
     * 统一夹具：{@code qw} 声明 + 一条（可多条）被测调用 + 一个 {@code selectList} 消费点。
     *
     * <p>{@code codes} 是<b>方法形参</b>（不是带初始值的局部变量）：这样它作为值位元素时静态求不出值，
     * 才落成占位符——局部变量 {@code String x = "v"} 会被 {@code ExpressionEvaluator} 追踪成字面量 {@code 'v'}，
     * 那会把「变量元素 → 占位符」的用例变成假绿。
     *
     * @param raw {@code true} 时不带实体泛型（复现 FR-0051 的第二层：{@code table = null}）
     */
    private static String javaCode(String call, boolean raw) {
        String wrapperType = raw ? "QueryWrapper" : "QueryWrapper<User>";
        String newExpr = raw ? "new QueryWrapper()" : "new QueryWrapper<>()";
        String mapperParam = raw ? "QueryWrapper qw" : "QueryWrapper<User> qw";
        return """
                import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
                import java.util.Arrays;
                import java.util.Collections;
                import java.util.List;
                import java.util.Set;

                public class Demo {
                    private UserMapper mapper;

                    public void query(String codes) {
                        $wrapperType qw = $newExpr;
                        $call
                        mapper.selectList(qw);
                    }

                    interface UserMapper {
                        java.util.List<User> selectList($mapperParam);
                    }

                    static class User {
                        private String code;
                        private Integer status;
                    }

                    /** 子查询形态的类字面量靶子（`in(col, Sub.class, w -> …)`）——必须是可解析的类，
                     *  否则 `resolveJoinClass` 会降级成类名字面量，把「类字面量位未被展开」的断言变成假红。 */
                    static class Sub {
                        private Integer status;
                    }
                }
                """.replace("$wrapperType", wrapperType).replace("$newExpr", newExpr)
                .replace("$call", call).replace("$mapperParam", mapperParam).stripIndent();
    }

    private static String javaCode(String call) {
        return javaCode(call, false);
    }

    /** 按方法名取锚点调用（{@code selectList} = 消费点；其它名字用于非 wrapper 反例）。 */
    private PsiMethodCallExpression anchor(String callName) {
        return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(),
                        e -> e instanceof PsiMethodCallExpression))
                .map(e -> (PsiMethodCallExpression) e)
                .filter(e -> callName.equals(e.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
    }

    private PsiMethodCallExpression anchor() {
        return anchor("selectList");
    }

    /** 端到端：真实 PSI → 定位 → 预览（{@code PreviewResult} 是面板的唯一输入）。 */
    private PreviewResult preview(String call, boolean raw) {
        myFixture.configureByText("Demo.java", javaCode(call, raw));
        return new SqlPreviewService(getProject()).preview(anchor());
    }

    private PreviewResult preview(String call) {
        return preview(call, false);
    }

    /** 语句级：留痕（{@code unknownMethods} 红字通道）与条件列表只能从语句模型读到。 */
    private SelectStatement statementOf(String call) {
        myFixture.configureByText("Demo.java", javaCode(call));
        LocatedWrapper located = WrapperLocator.locateWithTable(anchor());
        assertNotNull("应定位到 wrapper 链：" + call, located);
        assertNotNull("夹具的表应可解析：" + call, located.getTable());
        return new QueryWrapperParser(located.getTable()).parse(located.getChain());
    }

    // ------------------------------------------------------------------
    // T1（§五.1 对照表逐行）：值位集合字面量展开
    // ------------------------------------------------------------------

    public void testArraysAsListExpandsToLiterals() {
        PreviewResult result = preview("qw.in(\"Code\", Arrays.asList(\"a\", \"b\"));");
        assertNotNull(result);
        assertTrue(
                "Arrays.asList 应逐元素展开：" + result.getSql(),
                result.getSql().contains("Code IN ('a', 'b')"));
        assertEquals(
                "全部是字面量时不应再有值输入框（占位符来源）：" + result.getUnresolvedParams(),
                List.of(),
                result.getUnresolvedParams());
        assertNull("正常展开不应有降级告警：" + result.getWarning(), result.getWarning());
    }

    public void testListOfExpandsToLiterals() {
        PreviewResult result = preview("qw.in(\"Code\", List.of(\"a\", \"b\"));");
        assertNotNull(result);
        assertTrue("List.of 应逐元素展开：" + result.getSql(), result.getSql().contains("Code IN ('a', 'b')"));
        assertEquals(List.of(), result.getUnresolvedParams());
    }

    public void testCollectionsSingletonListExpands() {
        PreviewResult result = preview("qw.in(\"Code\", Collections.singletonList(\"a\"));");
        assertNotNull(result);
        assertTrue(
                "Collections.singletonList 应展开成单个字面量：" + result.getSql(),
                result.getSql().contains("Code IN ('a')"));
        assertEquals(List.of(), result.getUnresolvedParams());
    }

    public void testCollectionsSingletonExpands() {
        // D331 把 `singleton` 补进 COLLECTION_LITERAL_FACTORIES（同族单元素工厂，此前只服务列名位）。
        PreviewResult result = preview("qw.in(\"Code\", Collections.singleton(\"a\"));");
        assertNotNull(result);
        assertTrue(
                "Collections.singleton 应展开成单个字面量：" + result.getSql(),
                result.getSql().contains("Code IN ('a')"));
        assertEquals(List.of(), result.getUnresolvedParams());
    }

    public void testSetOfExpandsToLiterals() {
        PreviewResult result = preview("qw.in(\"Code\", Set.of(\"a\", \"b\"));");
        assertNotNull(result);
        assertTrue("Set.of 应逐元素展开：" + result.getSql(), result.getSql().contains("Code IN ('a', 'b')"));
        assertEquals(List.of(), result.getUnresolvedParams());
    }

    public void testNumericListOfExpandsWithoutQuotes() {
        PreviewResult result = preview("qw.in(\"Code\", List.of(1, 2));");
        assertNotNull(result);
        assertTrue("数字字面量不得被加引号：" + result.getSql(), result.getSql().contains("Code IN (1, 2)"));
        assertEquals(List.of(), result.getUnresolvedParams());
    }

    public void testNotInExpandsToLiterals() {
        PreviewResult result = preview("qw.notIn(\"Code\", List.of(\"a\", \"b\"));");
        assertNotNull(result);
        assertTrue("notIn 同路径：" + result.getSql(), result.getSql().contains("Code NOT IN ('a', 'b')"));
        assertEquals(List.of(), result.getUnresolvedParams());
    }

    public void testVariableElementBecomesPlaceholderBesideLiteral() {
        // D331-D4（已拍板接受）：`Arrays.asList(codes, "b")` 展开成 2 个占位——`IN (?, 'b')`，
        // 变量元素进值框、字面量元素直接进 SQL。与 MP 运行时的占位个数一致。
        PreviewResult result = preview("qw.in(\"Code\", Arrays.asList(codes, \"b\"));");
        assertNotNull(result);
        assertTrue(
                "变量元素应落成占位符、字面量元素原样：" + result.getSql(),
                result.getSql().contains("Code IN (?, 'b')"));
        assertEquals(
                "只有变量元素需要值框：" + result.getUnresolvedParams(),
                List.of("codes"),
                result.getUnresolvedParams());
    }

    // ------------------------------------------------------------------
    // T2（D331-D2）：空集合字面量 → 条件省略 + 留痕
    // ------------------------------------------------------------------

    public void testEmptyListOfOmitsConditionAndLeavesTrace() {
        PreviewResult result = preview("""
                qw.eq("status", 1);
                qw.in("Code", List.of());
                """.stripIndent());
        assertNotNull(result);
        assertTrue("空集合应省略 IN 条件（不产出 IN ()）：" + result.getSql(), !result.getSql().contains("IN"));
        assertTrue(
                "省略必须留痕（既有 unknownMethods 红字通道），不许静默：" + result.getWarning(),
                result.getWarning() != null && result.getWarning().contains("in("));
        assertTrue("留痕文案应点名丢失的调用：" + result.getWarning(), result.getWarning().contains("Code"));
    }

    public void testEmptyArraysAsListOmitsConditionAndLeavesTrace() {
        // `Arrays.asList()` 是无参变参，与 `List.of()` 同形态；notIn 走同一分支。
        SelectStatement statement = statementOf("""
                qw.eq("status", 1);
                qw.notIn("Code", Arrays.asList());
                """.stripIndent());
        assertTrue(
                "空集合应省略条件：" + SqlGenerator.generate(statement),
                statement.getConditions().stream().noneMatch(c -> c instanceof Condition.In));
        assertEquals(
                "notIn 空集合同样必须留痕（D331-D2）：" + statement.getUnknownMethods(),
                List.of("notIn(Code)"),
                statement.getUnknownMethods());
    }

    // ------------------------------------------------------------------
    // 回归零变化（§七.1.2）：变参 / 变量 / 子查询 / inSql
    // ------------------------------------------------------------------

    public void testVarargsFormUnchanged() {
        // 变参形态本来就正常（逐个实参 → 字面量），展开判据不得碰它。
        PreviewResult result = preview("qw.in(\"Code\", \"a\", \"b\");");
        assertNotNull(result);
        assertTrue("变参形态逐字不变：" + result.getSql(), result.getSql().contains("Code IN ('a', 'b')"));
        assertEquals(List.of(), result.getUnresolvedParams());
    }

    public void testCollectionVariableFormUnchanged() {
        // 集合**变量**的元素个数运行时才定 → 仍是一个占位符 + 一个值框（不变）。
        PreviewResult result = preview("qw.in(\"Code\", codes);");
        assertNotNull(result);
        assertTrue("集合变量仍是单个占位符：" + result.getSql(), result.getSql().contains("Code IN (?)"));
        assertEquals("集合变量需要值框：" + result.getUnresolvedParams(),
                List.of("codes"), result.getUnresolvedParams());
    }

    public void testSubQueryFormUnchanged() {
        // 子查询形态：index=1 是类字面量、index=2 是 lambda → 三个实参一个都不许被展开。
        String code = "qw.in(\"Code\", Sub.class, w -> w.eq(\"status\", 1));";
        myFixture.configureByText("Demo.java", javaCode(code));
        LocatedWrapper located = WrapperLocator.locateWithTable(anchor());
        assertNotNull("应定位到 wrapper 链", located);
        WrapperCall call = located.getChain().getCalls().stream()
                .filter(c -> "in".equals(c.getMethodName())).findFirst().orElseThrow();
        assertEquals("子查询形态实参个数不变（列 / 类字面量 / lambda）：" + call.getArgs(), 3, call.getArgs().size());
        assertTrue("index=1 仍是类字面量：" + call.getArgs().get(1),
                call.getArgs().get(1) instanceof WrapperArg.EntityRefArg);
        assertTrue("index=2 仍是嵌套链：" + call.getArgs().get(2),
                call.getArgs().get(2) instanceof WrapperArg.NestedArg);
    }

    public void testInSqlFormUnchanged() {
        // inSql 是片段位，不是集合字面量形态：展开判据不得接管。
        PreviewResult result = preview("qw.inSql(\"Code\", \"select code from t where status = 1\");");
        assertNotNull(result);
        assertTrue(
                "inSql 应原样渲染片段：" + result.getSql(),
                result.getSql().contains("Code IN (select code from t where status = 1)"));
    }

    // ------------------------------------------------------------------
    // T3（D331-D3）：有 wrapper 链但无表 → 可见归因（不再静默 return null）
    // ------------------------------------------------------------------

    public void testRawWrapperDegradesWithVisibleWarning() {
        // 原契约：raw `QueryWrapper`（无实体泛型）→ `preview()` 返回 null，用户侧零提示。
        // 新契约：只要解析出了 wrapper 链就必须给归因（warning 非空、sql 空）。
        PreviewResult result = preview("qw.in(\"Code\", Arrays.asList(\"a\", \"b\"));", true);
        assertNotNull("有 wrapper 链时不得再返回 null（用户会看到「什么都没发生」）", result);
        assertEquals("降级形态：SQL 为空", "", result.getSql());
        assertTrue(
                "必须给出可见归因：" + result.getWarning(),
                result.getWarning() != null && result.getWarning().contains("实体"));
    }

    public void testRawWrapperViaServiceChainDegradesWithVisibleWarning() {
        // 第二种消费形态（计划册 §三 夹具③）：raw wrapper 经 IService 链消费，同样 `table = null`。
        // 原契约同样是静默 return null；新契约同样必须给归因——两条独立夹具一起钉住，
        // 防止只修「mapper.selectList」一条路径。
        myFixture.configureByText("Demo.java", """
                import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
                import java.util.Arrays;

                public class Demo {
                    private UserService userService;

                    public void query() {
                        QueryWrapper qw = new QueryWrapper();
                        qw.in("Code", Arrays.asList("a", "b"));
                        userService.list(qw);
                    }

                    interface Wrapper<T> {}

                    class QueryWrapper<T> implements Wrapper<T> {
                        public QueryWrapper<T> in(String column, java.util.Collection<?> values) { return this; }
                    }

                    interface IService<T> { java.util.List<T> list(Wrapper<T> wrapper); }

                    class UserService implements IService<User> {}

                    static class User {
                        private String code;
                    }
                }
                """.stripIndent());
        PreviewResult result = new SqlPreviewService(getProject()).preview(anchor("list"));
        assertNotNull("服务链消费的 raw wrapper 也不得静默返回 null", result);
        assertEquals("降级形态：SQL 为空", "", result.getSql());
        assertTrue(
                "必须给出可见归因：" + result.getWarning(),
                result.getWarning() != null && result.getWarning().contains("实体"));
    }

    public void testNonWrapperAnchorStillReturnsNull() {
        // 「返回 null = 非 wrapper 锚点」的契约不变：降级只针对 located != null 的形态。
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    public void query() {
                        StringBuilder sb = new StringBuilder();
                        sb.append("x");
                    }
                }
                """.stripIndent());
        assertNull(
                "非 wrapper 锚点仍返回 null",
                new SqlPreviewService(getProject()).preview(anchor("append")));
    }
}
