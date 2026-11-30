package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.SelectStatement
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * LESSONS L125 的**行为**执行者：「拒绝产出/拦截」类闸门必须**同时枚举应放行的合法形态**。
 *
 * 规则原文：拒绝类缺陷的表现是「预览一片空白 + 一句解释」，用户不会报 bug，测试也不会红——所以用例必须
 * 成对：「该拒绝的形态必须拒绝」**和**「合法形态必须放行」。判据越宽，误伤面越大。
 *
 * 证据形态（2026-11-30 T-EmitLossResidual）：D295 的零条件闸门 + EasyQuery 段级留痕判据过粗，把两种
 * **合法零条件查询**打成「条件全丢」：
 *  - `where(o -> {})`（空语句块，本来就是无过滤全表）；
 *  - `where(false, ...)`（布尔前缀静态 false，本段本就不生效）。
 *
 * ## 本类钉什么（合法输入表逐条）
 *
 * | 合法形态 | 判据 |
 * |---|---|
 * | 空 lambda `where(o -> {})` | 放行（不拒绝、不留痕） |
 * | **静态 false 前缀 + 空体** `where(false, o -> { })` | 放行（摘掉 `isUnrecognizedWhereBody` 的静态 false 排除即红） |
 * | 静态 false 前缀 + 有体 `where(false, o -> o.id().eq("1"))` | 放行，且条件带禁用 toggle（不拼进 WHERE） |
 * | 无 where 的空链 `queryable(T).toList()` | 放行 |
 * | 只有结构段 `orderBy(...)` | 放行 |
 *
 * 对照（成对的另一半）：`where(o -> pred)`（非空、不可识别的 lambda 体）必须拒绝产出。
 *
 * ## 与既有用例的分工
 *
 * `EasyQueryTraceTest.testEmptyWhereLambdaMustNotBeRefused` / `testUnrecognizedWhereBodyMustBeRefused`
 * 钉了上表第 1 行与对照组；本类补的是规则原文要求的**「合法形态表」的其余形态**（静态 false 前缀、
 * 空链、只有结构段），其中第 2 行是 `isUnrecognizedWhereBody` 静态 false 排除的**唯一可判别形态**
 * （有体形态 produced 非空，走不到段级留痕，摘掉该排除也不会红）。
 *
 * ## 不覆盖面
 *
 * - 不覆盖 Wrapper（MP）路径的 `REFUSE_CONDITIONLESS`（那是 `SqlPreviewService` 的车道）；
 * - 不覆盖另外两条非 Wrapper 链（MyBatis Dynamic SQL / Querydsl）的同类闸门（同判据不同转换器）。
 */
class L125ZeroConditionGateLegalFormsTest : BasePlatformTestCase() {

    private val topicEntity = """
        @com.easy.query.core.annotation.Table("t_topic")
        class Topic {
            @com.easy.query.core.annotation.Column(value = "t_id", primaryKey = true)
            private String id;

            @com.easy.query.core.annotation.Column(value = "create_time")
            private java.time.LocalDateTime createTime;

            @com.easy.query.core.annotation.Column(value = "topic_name")
            private String name;
        }
    """.trimIndent()

    private fun configure(body: String) {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private EasyEntityQuery easyEntityQuery;

                $body
            }

            class EasyEntityQuery {}

            $topicEntity
            """.trimIndent(),
        )
    }

    private fun convert(name: String): EasyQueryConverter.EqPreview {
        val call = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }
        val preview = EasyQueryConverter.convert(call)
        assertNotNull("链 $name 应产出预览", preview)
        return preview!!
    }

    /** 合法形态的公共判据：产出 SQL、且**不得**是拒绝形态（空 SQL + 「不提供预览」）。 */
    private fun assertNotRefused(preview: EasyQueryConverter.EqPreview, form: String) {
        assertFalse("合法形态「$form」不得拒绝产出（SQL 被置空）", preview.sql.isEmpty())
        assertFalse(
            "合法形态「$form」不得给拒绝文案：${preview.warning}",
            preview.warning?.contains("不提供预览") == true,
        )
    }

    // ------------------------------------------------------------------
    // 合法输入表：逐条放行
    // ------------------------------------------------------------------

    /** 合法 1：空语句块（既有用例同款，列在表里保证本类的表是完整的）。 */
    fun testLegalEmptyWhereLambda() {
        configure("public void q() { easyEntityQuery.queryable(Topic.class).where(o -> { }).toList(); }")
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue("空 lambda 条件本就为空：${statement.conditions}", statement.conditions.isEmpty())
        assertEquals("空 lambda 不得留痕（否则零条件闸门误伤）", emptyList<String>(), statement.unknownMethods)
        assertNotRefused(preview, "空 lambda")
    }

    /**
     * 合法 2：静态 false 前缀 + 空体。
     *
     * 这是 `isUnrecognizedWhereBody` 的「布尔前缀静态 false」排除项的**唯一可判别形态**：
     * 段级零产出 + 零留痕会命中闸门，只有该排除能放行。摘掉排除 ⇒ 本用例红。
     */
    fun testLegalStaticFalsePrefixWithEmptyBody() {
        configure("public void q() { easyEntityQuery.queryable(Topic.class).where(false, o -> { }).toList(); }")
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue("静态 false 段的空体条件本就为空：${statement.conditions}", statement.conditions.isEmpty())
        assertEquals(
            "静态 false 前缀本段不生效 ⇒ 不得补段级留痕（补了就被零条件闸门拒绝）：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertNotRefused(preview, "静态 false 前缀 + 空体")
    }

    /** 合法 3：静态 false 前缀 + 有体 ⇒ 放行，条件带**禁用 toggle**（默认不拼进 WHERE）。 */
    fun testLegalStaticFalsePrefixWithBodyUsesDisabledToggle() {
        configure("""public void q() { easyEntityQuery.queryable(Topic.class).where(false, o -> o.id().eq("1")).toList(); }""")
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertEquals("条件应保留在模型里（不是丢弃）", 1, statement.conditions.size)
        assertEquals("条件必须挂禁用 toggle（静态 false）", false, statement.conditions.first().toggle?.defaultEnabled)
        assertNotRefused(preview, "静态 false 前缀 + 有体")
        assertFalse(
            "禁用 toggle 的条件不得拼进 WHERE：${preview.sql}",
            preview.sql.contains("WHERE"),
        )
    }

    /** 合法 4：整条链没有 where（无过滤全表查询）。 */
    fun testLegalChainWithoutWhere() {
        configure("public void q() { easyEntityQuery.queryable(Topic.class).toList(); }")
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue("无 where 段 ⇒ 零条件", statement.conditions.isEmpty())
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertNotRefused(preview, "无 where 的空链")
    }

    /** 合法 5：只有结构段（orderBy），条件为零是预期形态，不是「条件全丢」。 */
    fun testLegalStructuralOnlyChain() {
        configure(
            "public void q() { easyEntityQuery.queryable(Topic.class).orderBy(o -> o.createTime().desc()).toList(); }",
        )
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue("只有结构段 ⇒ 零条件", statement.conditions.isEmpty())
        assertEquals("结构段不得留痕成条件族：${statement.unknownMethods}", emptyList<String>(), statement.unknownMethods)
        assertEquals("ORDER BY 必须真的产出", 1, statement.orderBy.size)
        assertNotRefused(preview, "只有结构段")
    }

    // ------------------------------------------------------------------
    // 成对的另一半：该拒绝的必须拒绝（防「为放行而放宽」）
    // ------------------------------------------------------------------

    /** 对照：非空且不可识别的 lambda 体 ⇒ 整条 WHERE 丢了，必须拒绝产出并说明原因。 */
    fun testIllegalUnrecognizedWhereBodyIsRefused() {
        configure("public void q() { boolean pred = true; easyEntityQuery.queryable(Topic.class).where(o -> pred).toList(); }")
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue("条件应全丢：${statement.conditions}", statement.conditions.isEmpty())
        assertEquals("段级留痕必须点名 where", listOf("where"), statement.unknownMethods)
        assertTrue("拒绝形态必须 SQL 置空", preview.sql.isEmpty())
        assertTrue(
            "必须说明为什么不给：${preview.warning}",
            preview.warning?.contains("不提供预览") == true,
        )
    }
}
