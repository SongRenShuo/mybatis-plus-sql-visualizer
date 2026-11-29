package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D300：EasyQuery 链「解析失败留痕」全量回归（E1~E13，E14 除外）。
 *
 * 这些用例钉的是**静默丢弃**：条件/联表/SET 解析失败时，预览必须留痕
 * （`SqlStatement.unknownMethods` / `UpdateStatement.unparsedSets`），且不得静默降级成
 * 看起来合法的错 SQL（尤其 E10：setColumns 失败不能变成「实体全列 SET」）。
 *
 * 断言直接读模型字段而不是 `PreviewResult.warning`：水管（`convertOtherOrm` → `buildWarning`）
 * 属 D295 的另一条车道，本批只负责把名字填进模型，判断留痕是否到位不该依赖水管是否已接。
 */
class EasyQueryTraceTest : BasePlatformTestCase() {

    /** 实体（@Table value + @Column value/primaryKey）。 */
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

    /** 副表实体（无注解 → 表名按类名推断 user）。 */
    private val userEntity = """
        class User {
            private String id;
            private String uid;
        }
    """.trimIndent()

    /** 按方法名取文件内第一个方法调用表达式。 */
    private fun call(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    private fun convert(name: String): EasyQueryConverter.EqPreview {
        val result = EasyQueryConverter.convert(call(name))
        assertNotNull("链 $name 应产出预览", result)
        return result!!
    }

    private fun configure(body: String, extra: String = "") {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private EasyEntityQuery easyEntityQuery;

                $body
            }

            class EasyEntityQuery {}

            $topicEntity

            $userEntity

            $extra
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // E1：段分派无 else —— whereObject(dto) 整条 WHERE 消失
    // ------------------------------------------------------------------

    fun testE1WhereObjectMustBeTraced() {
        configure(
            """
            public java.util.List<Topic> demo(Object dto) {
                return easyEntityQuery.queryable(Topic.class).whereObject(dto).toList();
            }
            """.trimIndent(),
        )
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue(
            "E1：段分派必须有 else 留痕，实际 unknownMethods=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("whereObject(") },
        )
        // 留痕的同时不改变既有降级行为（WHERE 仍缺失，SQL 仍是全表查询）
        assertTrue("E1：WHERE 仍缺失（留痕不伪造条件）", statement.conditions.isEmpty())
    }

    fun testE1SelectProjectionMustBeTraced() {
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class).select(o -> o.id()).toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertTrue(
            "E1/E13：select 投影未建模，必须留痕，实际 unknownMethods=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("select(") },
        )
    }

    // ------------------------------------------------------------------
    // E10：setColumns 解析失败 → 不得降级成「实体全列 SET」
    // ------------------------------------------------------------------

    fun testE10SetColumnsFailureMustNotDegradeToAllColumns() {
        configure(
            """
            public void demo(Topic entity) {
                easyEntityQuery.updatable(entity)
                    .setColumns(this::applySet)
                    .where(o -> o.id().eq("1"))
                    .execute();
            }

            private void applySet(Object s) {}
            """.trimIndent(),
        )
        val preview = convert("updatable")
        val statement = preview.statement as UpdateStatement
        assertEquals("E10：判据改用 setColumnsSeen 后 sets 仍为空", emptyList<Any>(), statement.sets)
        assertTrue(
            "E10：setColumns 已出现但解析失败，必须进 unparsedSets，实际=${statement.unparsedSets}",
            statement.unparsedSets.any { it.startsWith("setColumns(") },
        )
        assertFalse(
            "E10：绝不能降级成实体全列 SET，实际 SQL=$preview",
            preview.sql.contains("SET create_time") || preview.sql.contains("SET topic_name"),
        )
    }

    // ------------------------------------------------------------------
    // E2：where 语句块里的非表达式语句整段消失
    // ------------------------------------------------------------------

    fun testE2DeclarationStatementInWhereBlockMustNotVanish() {
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class).where(o -> {
                    Object ignored = o.id().eq("1");
                    o.name().like("x");
                }).toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals(
            "E2：声明语句里的条件链也要收（1 条来自 Object 初始化，1 条来自表达式语句）",
            2,
            statement.conditions.size,
        )
    }

    // ------------------------------------------------------------------
    // E3/E4/E5/E6：单条条件解析失败必须留痕
    // ------------------------------------------------------------------

    fun testE3UnknownOneArityPredicateMustBeTraced() {
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class).where(o -> {
                    o.id().eq("1");
                    o.name().bogusPredicate("x");
                }).toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals(1, statement.conditions.size)
        assertTrue(
            "E4：带实参的未识别谓词不得被当列访问器，必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.contains("bogusPredicate(") },
        )
    }

    fun testE5CompareWithNonValueArgumentMustBeTraced() {
        // 实测修正（D300）：计划册举的 `in(col, 集合变量)` 并不丢——变量引用求值为 Placeholder，
        // `asValue()` 非 null，条件照常渲染 `IN (?)`。真正丢条件的是**实参解析成非值模型**的形态：
        // lambda 实参 → WrapperArg.NestedArg → asValue() 为 null → COMPARE 分支返回 null。
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class).where(o -> {
                    o.id().eq("1");
                    o.name().eq(x -> x.id());
                }).toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals("E5：lambda 实参的 eq 产出不了条件", 1, statement.conditions.size)
        assertTrue(
            "E5：eq(col, lambda) 丢条件必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.contains("eq(") },
        )
    }

    fun testE6RangeWithMissingEndpointMustBeTraced() {
        // 实测修正（D300）：计划册写「端点求不出 → BETWEEN 消失」，但 `asValue()` 对**占位符**也返回
        // 非 null（`null` 字面量求值为 SqlValue.Literal("NULL")，方法调用求值为 Placeholder）——
        // 真正让 rangeCondition 返回 null 的只有**实参不够两个**（`args.getOrNull(1)` 为 null）。
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class).where(o -> {
                    o.id().eq("1");
                    o.createTime().rangeClosed("2026-01-01");
                }).toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals("E6：缺端点的 rangeClosed 不产出 BETWEEN", 1, statement.conditions.size)
        assertTrue(
            "E6：BETWEEN 整条消失必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.contains("rangeClosed(") },
        )
    }

    // ------------------------------------------------------------------
    // E7/E8：联表 / ON 整条消失
    // ------------------------------------------------------------------

    fun testE7JoinWithUnparsableLambdaMustBeTraced() {
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class)
                    .leftJoin(User.class, a -> a.uid().eq(a.id()))
                    .toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertTrue("E7：整张联表消失", statement.joins.isEmpty())
        assertTrue(
            "E7：联表消失必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("leftJoin(") },
        )
    }

    fun testE8JoinWithoutAnyOnConditionMustBeTraced() {
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class)
                    .leftJoin(User.class, (a, b) -> a.uid().in(b.uid()))
                    .toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals("JOIN 本身仍在", 1, statement.joins.size)
        assertTrue("E8：全部 ON 失败 → 无 ON 的 JOIN", statement.joins[0].onConditions.isEmpty())
        assertTrue(
            "E8：ON 整条消失（笛卡尔积）必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.contains("in(") },
        )
    }

    // ------------------------------------------------------------------
    // E9：setColumns 里没有列访问器的 set
    // ------------------------------------------------------------------

    fun testE9SetWithoutColumnAccessorMustBeTraced() {
        configure(
            """
            public void demo(Topic entity) {
                easyEntityQuery.updatable(entity)
                    .setColumns(s -> {
                        s.name().set("x");
                        s.set("orphan");
                    })
                    .where(o -> o.id().eq("1"))
                    .execute();
            }
            """.trimIndent(),
        )
        val statement = convert("updatable").statement as UpdateStatement
        assertEquals("E9：有列访问器的那条正常进 SET", 1, statement.sets.size)
        assertTrue(
            "E9：无列访问器的 set 不得静默丢弃，实际 unparsedSets=${statement.unparsedSets}",
            statement.unparsedSets.any { it.contains("set(") },
        )
    }

    // ------------------------------------------------------------------
    // E11：orderBy 零实参修饰方法覆盖列名
    // ------------------------------------------------------------------

    fun testE11OrderByModifierMustNotOverrideColumn() {
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class)
                    .orderBy(o -> o.createTime().nullsLast().desc())
                    .toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals("E11：排序列应是 create_time 而非修饰方法名", 1, statement.orderBy.size)
        assertEquals("create_time", statement.orderBy[0].column.columnName)
        assertFalse("E11：排序列不应是 nulls_last", statement.orderBy[0].column.columnName.contains("nulls"))
    }

    // ------------------------------------------------------------------
    // E12：写路径 limit
    // ------------------------------------------------------------------

    fun testE12DeleteLimitMustReachStatement() {
        configure(
            """
            public void demo() {
                easyEntityQuery.deletable(Topic.class)
                    .where(o -> o.id().eq("1"))
                    .limit(10)
                    .execute();
            }
            """.trimIndent(),
        )
        val statement = convert("deletable").statement as DeleteStatement
        assertNotNull("E12：DELETE 的 limit 段不能丢", statement.limit)
    }

    // ------------------------------------------------------------------
    // 反例守卫：解析成功的链不得留痕（留痕不能变成全量红字）
    // ------------------------------------------------------------------

    fun testCleanChainCarriesNoTrace() {
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class)
                    .where(o -> {
                        o.id().eq("1");
                        o.name().like("x");
                    })
                    .orderBy(o -> o.createTime().desc())
                    .limit(1, 20)
                    .toList();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals("正常链不得留痕：${statement.unknownMethods}", emptyList<String>(), statement.unknownMethods)
    }

    fun testJavaSidePostProcessingAfterTerminalIsNotTraced() {
        // 终结点之后是 Java 侧对结果的再加工（`toList().size()` / `firstOrNull().orElse(...)`），
        // 不是 Easy-Query 段——不得算「未知链方法」，且 `count()` 的 COUNT(*) 分支要继续收得到终结点。
        configure(
            """
            public int demo() {
                return easyEntityQuery.queryable(Topic.class).where(o -> o.id().eq("1")).toList().size();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals("终结点后的 Java 方法不得留痕：${statement.unknownMethods}", emptyList<String>(), statement.unknownMethods)
        assertEquals(1, statement.conditions.size)
    }

    fun testCountTerminalStillRendersCountStar() {
        // 回归守卫：终结点识别改造后，`.count()` 的 COUNT(*) 渲染不能退化。
        configure(
            """
            public long demo() {
                return easyEntityQuery.queryable(Topic.class).where(o -> o.id().eq("1")).count();
            }
            """.trimIndent(),
        )
        val statement = convert("queryable").statement as SelectStatement
        assertEquals(1, statement.selectColumns.size)
        assertEquals("COUNT", statement.selectColumns[0].function)
        assertEquals("终结点 count 不得留痕：${statement.unknownMethods}", emptyList<String>(), statement.unknownMethods)
    }

    // ------------------------------------------------------------------
    // D295 闸门的 EasyQuery 边界（主控合并态补）：段级留痕不能把**合法的零条件查询**打成拒绝
    // ------------------------------------------------------------------

    fun testEmptyWhereLambdaMustNotBeRefused() {
        // `where(o -> {})` 是「本段没有条件」的合法写法（全表查询）。D295 的零条件闸门判据是
        // 「零条件 + 有留痕」，若段级留痕不看 lambda 体是否为空，用户的全表查询会被拒绝产出。
        configure(
            """
            public java.util.List<Topic> demo() {
                return easyEntityQuery.queryable(Topic.class).where(o -> { }).toList();
            }
            """.trimIndent(),
        )
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue("空 lambda 合法：条件本就为空，实际=${statement.conditions}", statement.conditions.isEmpty())
        assertEquals(
            "空 lambda 不得留痕（否则零条件闸门误伤），实际=${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertFalse("不得拒绝产出", preview.sql.isEmpty())
        assertFalse("不提供预览" in (preview.warning ?: ""))
    }

    fun testUnrecognizedWhereBodyMustBeRefused() {
        // `where(o -> pred)` 的 lambda 体不是可识别的注册链：整条 WHERE 丢了，且逐条解析零留痕。
        // 段级留痕必须补上，零条件闸门据此拒绝产出（否则面板给一条看起来正常的全表 SELECT）。
        configure(
            """
            public java.util.List<Topic> demo() {
                boolean pred = true;
                return easyEntityQuery.queryable(Topic.class).where(o -> pred).toList();
            }
            """.trimIndent(),
        )
        val preview = convert("queryable")
        val statement = preview.statement as SelectStatement
        assertTrue("条件应全丢，实际=${statement.conditions}", statement.conditions.isEmpty())
        assertEquals(
            "段级留痕必须点名 where，实际=${statement.unknownMethods}",
            listOf("where"),
            statement.unknownMethods,
        )
        assertTrue("SQL 应置空", preview.sql.isEmpty())
        assertTrue("要说明为什么不给：${preview.warning}", preview.warning?.contains("不提供预览") == true)
    }
}
