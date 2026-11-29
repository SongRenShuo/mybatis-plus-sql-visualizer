package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D299：留痕去重粒度从「方法名」升级到「方法名 + 实参摘要」。
 *
 * ## 缺口（实测）
 *
 * `unknownMethodNames` 是 `LinkedHashSet<String>`、元素曾为 `call.methodName`。同一条链上两个
 * `eq` 都解析失败时只留一条 `eq`（`ConditionNullSemanticsTest` 里旧版
 * `A_条件族与结构分支留痕同池去重` 把这条旧行为当契约钉住了）。用户看到一条 `eq` 红字，
 * 改掉一处还剩一处，**红字消失 ≠ 全修好**。
 *
 * ## 口径统一
 *
 * D285/D290 的结构方法（join / union / from / around / fill / selectCollection）早已用
 * [callSummaryLabel]（`union(RefundEntity)`、`leftJoin(address t1)`）。本类把条件族与结构分支
 * 全部对齐到同一份摘要实现，并保留「完全相同（方法 + 实参原文）的两次失败只留一条」的降噪语义。
 *
 * ## 为什么必须是真实 PSI 用例
 *
 * 手工 `WrapperCall` 夹具能证明「集合里放得下两条字符串」，证明不了「真实源码里两个不同的
 * `eq` 在 psi 层展开成**可区分**的实参摘要」——列名是方法参数时能不能取到原文、数值字面量
 * 求值后是什么形态，只有走 `WrapperLocator` 的真实解析才成立。
 */
class UnknownMethodsLabelGranularityTest : BasePlatformTestCase() {

    private fun anchor(): PsiElement {
        val file = myFixture.file
        return PsiTreeUtil.findChildOfType(file, PsiMethodCallExpression::class.java)
            ?: error("测试文件缺少可用的锚点元素")
    }

    private fun parseLocated(): SelectStatement {
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到 Wrapper 链", located)
        return QueryWrapperParser(located!!.table!!).parse(located.chain)
    }

    // ------------------------------------------------------------------
    // 核心用例：同链两个列名不同的 eq 都失败 → 必须产出两条可区分的标签
    // ------------------------------------------------------------------

    fun testTwoDistinctFailingEqProduceTwoLabels() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query(String colA, String colB) {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                    w.eq(colA, 1L);
                    w.eq(colB, 2L);
                    mapper.selectList(w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Integer status;
                }
            }
            """.trimIndent(),
        )
        val statement = parseLocated()
        // 两条条件都因列名不可静态还原而消失（真实形态：列名是方法参数）
        assertTrue("两条条件都应消失，实际=${statement.conditions}", statement.conditions.isEmpty())
        assertEquals(
            "同链两个 eq 都失败必须产出两条**带实参**的可区分标签（修复前只有一条 `eq`）：${statement.unknownMethods}",
            listOf("eq(colA, 1)", "eq(colB, 2)"),
            statement.unknownMethods,
        )
    }

    /** 反向：同一个方法、同样的实参原文失败两次 → 只留一条（面板不刷屏）。 */
    fun testIdenticalFailuresCollapseToOneLabel() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query(String colA) {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                    w.eq(colA, 1L);
                    w.eq(colA, 1L);
                    mapper.selectList(w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        assertEquals(
            "完全相同（方法 + 实参原文）的两次失败只留一条：${parseLocated().unknownMethods}",
            listOf("eq(colA, 1)"),
            parseLocated().unknownMethods,
        )
    }

    // ------------------------------------------------------------------
    // 结构分支同样带实参（甲口径：全族统一，不留第二套）
    // ------------------------------------------------------------------

    fun testStructuralBranchFailureCarriesArgs() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query(String sortVar) {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                    w.eq(DeviceInfoEntity::getId, 1001L);
                    w.orderByStr(sortVar);
                    mapper.selectList(w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        assertEquals(
            "结构分支（orderByStr）失败也必须带实参：${parseLocated().unknownMethods}",
            listOf("orderByStr(sortVar)"),
            parseLocated().unknownMethods,
        )
    }

    /** 条件族与结构分支同池：两类失败都带实参、按出现顺序排。 */
    fun testConditionAndStructuralShareLabeledPool() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query(String colA, String sortVar) {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                    w.eq(colA, 1L);
                    w.orderByStr(sortVar);
                    w.eq(DeviceInfoEntity::getStatus, 2L);
                    mapper.selectList(w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Integer status;
                }
            }
            """.trimIndent(),
        )
        val statement = parseLocated()
        assertEquals(
            "失败项都要带实参、按出现顺序：${statement.unknownMethods}",
            listOf("eq(colA, 1)", "orderByStr(sortVar)"),
            statement.unknownMethods,
        )
        // 只加可见性：成功解析的条件照常进 WHERE
        assertTrue("成功条件不得受影响：${statement.conditions}", statement.conditions.size == 1)
    }

    /** 全部解析成功时清单为空（不得把正常预览变成告警）。 */
    fun testAllResolvedProducesNoLabels() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                    w.eq(DeviceInfoEntity::getId, 1001L);
                    w.orderByStr("t.create_time");
                    mapper.selectList(w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        assertEquals("全部识别成功时不得留痕：${parseLocated().unknownMethods}", emptyList<String>(), parseLocated().unknownMethods)
    }
}
