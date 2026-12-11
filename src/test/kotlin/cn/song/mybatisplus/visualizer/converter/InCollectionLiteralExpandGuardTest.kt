package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * D331（需求池 FR-0051）：`in` / `notIn` **值位集合字面量**展开 + 空集合留痕 + 无表可见归因。
 *
 * ## 为什么必须是真实 PSI
 *
 * 本条反馈的源码形态是
 *
 * ```java
 * QueryWrapper qw = new QueryWrapper();
 * qw.in("Code", Arrays.asList("a", "b"));
 * ```
 *
 * 它坏在两个**只在真实 PSI 链路上出现**的地方：
 *  1. `Arrays.asList("a","b")` 在 PSI 层是**一个** `PsiMethodCallExpression`，通用分支把整段落成
 *     `ValueArg(Placeholder("Arrays.asList(\"a\", \"b\")"))` → 渲染 `IN (?)`；面板按这个 source 找
 *     历史值，找不到就给空输入框——用户看到的就是「这条条件没有值」；
 *  2. raw `QueryWrapper`（无实体泛型）在 `WrapperLocator` 侧 `table = null`，`SqlPreviewService`
 *     直接 `return null`（静默），面板什么都不显示。
 *
 * 手工拼 `WrapperCall` 的夹具**造不出** ①（它造的是「PSI 层不会产生的形态」），也造不出 ②
 * （那是定位层的事实）。故本类全部走
 * `myFixture.configureByText` → `WrapperLocator.locateWithTable` → `SqlPreviewService.preview`
 * 的真实链路，判据对齐计划册 §五.1 语义对照表与 §七.1 验收判据。
 *
 * ## 契约翻转记录（D292 V10 → D331-D1）
 *
 * | 源码 | 原契约（D292 V10） | 新契约（D331-D1） |
 * |---|---|---|
 * | `in(col, Arrays.asList("a","b"))` | `IN (?)` + 空值框 | `IN ('a', 'b')` + 无输入框 |
 * | `in(col, List.of())` | `IN (?)`（真实源码走不到空值分支） | 条件省略 + 红字留痕（D331-D2） |
 * | `in(col, codes)`（变量） | `IN (?)` | 不变 |
 * | `in(col, "a", "b")`（变参） | `IN ('a','b')` | 不变 |
 * | `in(col, Sub.class, w -> …)`（子查询） | `IN (子查询)` | 不变 |
 *
 * 翻转理由：V10 的顾虑是「没有用户输入时不臆造值」，而集合字面量的元素是**源码里写死的**，
 * 展开不是臆造；不展开则让「固定条件」在预览里恒为空，正是 FR-0051 的反馈。
 */
class InCollectionLiteralExpandGuardTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /**
     * 统一夹具：`qw` 声明 + 一条（可多条）被测调用 + 一个 `selectList` 消费点。
     *
     * `codes` 是**方法形参**（不是带初始值的局部变量）：这样它作为值位元素时静态求不出值，
     * 才落成占位符——局部变量 `String x = "v"` 会被 `ExpressionEvaluator` 追踪成字面量 `'v'`，
     * 那会把「变量元素 → 占位符」的用例变成假绿。
     *
     * @param raw `true` 时不带实体泛型（复现 FR-0051 的第二层：`table = null`）
     */
    private fun javaCode(call: String, raw: Boolean = false): String {
        val wrapperType = if (raw) "QueryWrapper" else "QueryWrapper<User>"
        val newExpr = if (raw) "new QueryWrapper()" else "new QueryWrapper<>()"
        val mapperParam = if (raw) "QueryWrapper qw" else "QueryWrapper<User> qw"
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
        """.trimIndent()
    }

    /** 按方法名取锚点调用（`selectList` = 消费点；其它名字用于非 wrapper 反例）。 */
    private fun anchor(callName: String = "selectList"): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == callName }

    /** 端到端：真实 PSI → 定位 → 预览（`PreviewResult` 是面板的唯一输入）。 */
    private fun preview(call: String, raw: Boolean = false): PreviewResult? {
        myFixture.configureByText("Demo.java", javaCode(call, raw))
        return SqlPreviewService(project).preview(anchor())
    }

    /** 语句级：留痕（`unknownMethods` 红字通道）与条件列表只能从语句模型读到。 */
    private fun statementOf(call: String) =
        myFixture.configureByText("Demo.java", javaCode(call)).let {
            val located = WrapperLocator.locateWithTable(anchor())
            assertNotNull("应定位到 wrapper 链：$call", located)
            assertNotNull("夹具的表应可解析：$call", located!!.table)
            QueryWrapperParser(located.table!!).parse(located.chain)
        }

    // ------------------------------------------------------------------
    // T1（§五.1 对照表逐行）：值位集合字面量展开
    // ------------------------------------------------------------------

    fun testArraysAsListExpandsToLiterals() {
        val result = preview("qw.in(\"Code\", Arrays.asList(\"a\", \"b\"));")!!
        assertTrue(
            "Arrays.asList 应逐元素展开：${result.sql}",
            result.sql.contains("Code IN ('a', 'b')"),
        )
        assertEquals(
            "全部是字面量时不应再有值输入框（占位符来源）：${result.unresolvedParams}",
            emptyList<String>(),
            result.unresolvedParams,
        )
        assertNull("正常展开不应有降级告警：${result.warning}", result.warning)
    }

    fun testListOfExpandsToLiterals() {
        val result = preview("qw.in(\"Code\", List.of(\"a\", \"b\"));")!!
        assertTrue("List.of 应逐元素展开：${result.sql}", result.sql.contains("Code IN ('a', 'b')"))
        assertEquals(emptyList<String>(), result.unresolvedParams)
    }

    fun testCollectionsSingletonListExpands() {
        val result = preview("qw.in(\"Code\", Collections.singletonList(\"a\"));")!!
        assertTrue(
            "Collections.singletonList 应展开成单个字面量：${result.sql}",
            result.sql.contains("Code IN ('a')"),
        )
        assertEquals(emptyList<String>(), result.unresolvedParams)
    }

    fun testCollectionsSingletonExpands() {
        // D331 把 `singleton` 补进 COLLECTION_LITERAL_FACTORIES（同族单元素工厂，此前只服务列名位）。
        val result = preview("qw.in(\"Code\", Collections.singleton(\"a\"));")!!
        assertTrue(
            "Collections.singleton 应展开成单个字面量：${result.sql}",
            result.sql.contains("Code IN ('a')"),
        )
        assertEquals(emptyList<String>(), result.unresolvedParams)
    }

    fun testSetOfExpandsToLiterals() {
        val result = preview("qw.in(\"Code\", Set.of(\"a\", \"b\"));")!!
        assertTrue("Set.of 应逐元素展开：${result.sql}", result.sql.contains("Code IN ('a', 'b')"))
        assertEquals(emptyList<String>(), result.unresolvedParams)
    }

    fun testNumericListOfExpandsWithoutQuotes() {
        val result = preview("qw.in(\"Code\", List.of(1, 2));")!!
        assertTrue("数字字面量不得被加引号：${result.sql}", result.sql.contains("Code IN (1, 2)"))
        assertEquals(emptyList<String>(), result.unresolvedParams)
    }

    fun testNotInExpandsToLiterals() {
        val result = preview("qw.notIn(\"Code\", List.of(\"a\", \"b\"));")!!
        assertTrue("notIn 同路径：${result.sql}", result.sql.contains("Code NOT IN ('a', 'b')"))
        assertEquals(emptyList<String>(), result.unresolvedParams)
    }

    fun testVariableElementBecomesPlaceholderBesideLiteral() {
        // D331-D4（已拍板接受）：`Arrays.asList(codes, "b")` 展开成 2 个占位——`IN (?, 'b')`，
        // 变量元素进值框、字面量元素直接进 SQL。与 MP 运行时的占位个数一致。
        val result = preview("qw.in(\"Code\", Arrays.asList(codes, \"b\"));")!!
        assertTrue(
            "变量元素应落成占位符、字面量元素原样：${result.sql}",
            result.sql.contains("Code IN (?, 'b')"),
        )
        assertEquals(
            "只有变量元素需要值框：${result.unresolvedParams}",
            listOf("codes"),
            result.unresolvedParams,
        )
    }

    // ------------------------------------------------------------------
    // T2（D331-D2）：空集合字面量 → 条件省略 + 留痕
    // ------------------------------------------------------------------

    fun testEmptyListOfOmitsConditionAndLeavesTrace() {
        val result = preview(
            """
            qw.eq("status", 1);
            qw.in("Code", List.of());
            """.trimIndent(),
        )!!
        assertTrue("空集合应省略 IN 条件（不产出 IN ()）：${result.sql}", !result.sql.contains("IN"))
        assertTrue(
            "省略必须留痕（既有 unknownMethods 红字通道），不许静默：${result.warning}",
            result.warning != null && result.warning!!.contains("in("),
        )
        assertTrue("留痕文案应点名丢失的调用：${result.warning}", result.warning!!.contains("Code"))
    }

    fun testEmptyArraysAsListOmitsConditionAndLeavesTrace() {
        // `Arrays.asList()` 是无参变参，与 `List.of()` 同形态；notIn 走同一分支。
        val statement = statementOf(
            """
            qw.eq("status", 1);
            qw.notIn("Code", Arrays.asList());
            """.trimIndent(),
        )
        assertTrue(
            "空集合应省略条件：${SqlGenerator.generate(statement)}",
            statement.conditions.none { it is Condition.In },
        )
        assertEquals(
            "notIn 空集合同样必须留痕（D331-D2）：${statement.unknownMethods}",
            listOf("notIn(Code)"),
            statement.unknownMethods,
        )
    }

    // ------------------------------------------------------------------
    // 回归零变化（§七.1.2）：变参 / 变量 / 子查询 / inSql
    // ------------------------------------------------------------------

    fun testVarargsFormUnchanged() {
        // 变参形态本来就正常（逐个实参 → 字面量），展开判据不得碰它。
        val result = preview("qw.in(\"Code\", \"a\", \"b\");")!!
        assertTrue("变参形态逐字不变：${result.sql}", result.sql.contains("Code IN ('a', 'b')"))
        assertEquals(emptyList<String>(), result.unresolvedParams)
    }

    fun testCollectionVariableFormUnchanged() {
        // 集合**变量**的元素个数运行时才定 → 仍是一个占位符 + 一个值框（不变）。
        val result = preview("qw.in(\"Code\", codes);")!!
        assertTrue("集合变量仍是单个占位符：${result.sql}", result.sql.contains("Code IN (?)"))
        assertEquals("集合变量需要值框：${result.unresolvedParams}", listOf("codes"), result.unresolvedParams)
    }

    fun testSubQueryFormUnchanged() {
        // 子查询形态：index=1 是类字面量、index=2 是 lambda → 三个实参一个都不许被展开。
        val code = "qw.in(\"Code\", Sub.class, w -> w.eq(\"status\", 1));"
        myFixture.configureByText("Demo.java", javaCode(code))
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到 wrapper 链", located)
        val call = located!!.chain.calls.first { it.methodName == "in" }
        assertEquals("子查询形态实参个数不变（列 / 类字面量 / lambda）：${call.args}", 3, call.args.size)
        assertTrue("index=1 仍是类字面量：${call.args[1]}", call.args[1] is WrapperArg.EntityRefArg)
        assertTrue("index=2 仍是嵌套链：${call.args[2]}", call.args[2] is WrapperArg.NestedArg)
    }

    fun testInSqlFormUnchanged() {
        // inSql 是片段位，不是集合字面量形态：展开判据不得接管。
        val result = preview("qw.inSql(\"Code\", \"select code from t where status = 1\");")!!
        assertTrue(
            "inSql 应原样渲染片段：${result.sql}",
            result.sql.contains("Code IN (select code from t where status = 1)"),
        )
    }

    // ------------------------------------------------------------------
    // T3（D331-D3）：有 wrapper 链但无表 → 可见归因（不再静默 return null）
    // ------------------------------------------------------------------

    fun testRawWrapperDegradesWithVisibleWarning() {
        // 原契约：raw `QueryWrapper`（无实体泛型）→ `preview()` 返回 null，用户侧零提示。
        // 新契约：只要解析出了 wrapper 链就必须给归因（warning 非空、sql 空）。
        val result = preview("qw.in(\"Code\", Arrays.asList(\"a\", \"b\"));", raw = true)
        assertNotNull("有 wrapper 链时不得再返回 null（用户会看到「什么都没发生」）", result)
        assertEquals("降级形态：SQL 为空", "", result!!.sql)
        assertTrue(
            "必须给出可见归因：${result.warning}",
            result.warning != null && result.warning!!.contains("实体"),
        )
    }

    fun testRawWrapperViaServiceChainDegradesWithVisibleWarning() {
        // 第二种消费形态（计划册 §三 夹具③）：raw wrapper 经 IService 链消费，同样 `table = null`。
        // 原契约同样是静默 return null；新契约同样必须给归因——两条独立夹具一起钉住，
        // 防止只修「mapper.selectList」一条路径。
        myFixture.configureByText(
            "Demo.java",
            """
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
            """.trimIndent(),
        )
        val result = SqlPreviewService(project).preview(anchor("list"))
        assertNotNull("服务链消费的 raw wrapper 也不得静默返回 null", result)
        assertEquals("降级形态：SQL 为空", "", result!!.sql)
        assertTrue(
            "必须给出可见归因：${result.warning}",
            result.warning != null && result.warning!!.contains("实体"),
        )
    }

    fun testNonWrapperAnchorStillReturnsNull() {
        // 「返回 null = 非 wrapper 锚点」的契约不变：降级只针对 located != null 的形态。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    StringBuilder sb = new StringBuilder();
                    sb.append("x");
                }
            }
            """.trimIndent(),
        )
        assertNull(
            "非 wrapper 锚点仍返回 null",
            SqlPreviewService(project).preview(anchor("append")),
        )
    }
}
