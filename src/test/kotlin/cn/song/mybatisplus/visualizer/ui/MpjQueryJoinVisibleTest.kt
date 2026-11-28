package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D284 + D285 产物级验收：JOIN 缺失 / 语义错 / 解析失败都要在**面板上真的看到**。
 *
 * model 字段非空只是必要条件——这里钉住 [SqlPreviewService] 从锚点找到链、走 converter、
 * 一路到 `buildWarning` 的整条路真的接通了（改前面板完全无提示）。
 *
 * 验收口径（计划册 §七）：
 *  1. 产物级：改前面板看不到提示 / 改后能看到；
 *  2. 不误伤：能正常解析的 join 不得出红字。
 */
class MpjQueryJoinVisibleTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    override fun tearDown() {
        PluginSettings.getInstance().state.injectTenantLine = false
        PluginSettings.getInstance().state.tenantColumnName = PluginSettings.DEFAULT_TENANT_COLUMN_NAME
        super.tearDown()
    }

    private fun newService() = SqlPreviewService(project)

    private fun anchor(): PsiElement {
        val file = myFixture.file
        return PsiTreeUtil.findChildOfType(file, PsiMethodCallExpression::class.java)
            ?: PsiTreeUtil.findChildOfType(file, PsiLocalVariable::class.java)
            ?: PsiTreeUtil.findChildOfType(file, PsiLiteralExpression::class.java)
            ?: PsiTreeUtil.getDeepestFirst(file)
    }

    /**
     * D284：字符串版 `fullJoin` 必须**真的出现在 SQL 里**，且是 FULL JOIN 不是 RIGHT JOIN。
     *
     * 改前：`fullJoin` 不在 `JOIN_METHODS` → 落到 restCalls → parser 不认 → 进 unknownMethods 报红字，
     * 但 SQL 里根本没有这条 JOIN（用户知道少了东西，却拿不到 SQL）。
     */
    fun testD284StringFullJoinAppearsAsFullJoin() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    MPJQueryWrapper<OrderEntity> w = new MPJQueryWrapper<OrderEntity>()
                        .select("t.id")
                        .fullJoin("user_address ua on ua.user_id = t.id")
                        .eq("t.id", 1001);
                }

                static class OrderEntity { private Long id; }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("fullJoin 应产出预览", result)
        assertTrue("SQL 里必须有 FULL JOIN：${result!!.sql}", result.sql.contains("FULL JOIN user_address ua"))
        assertTrue("绝不能是 RIGHT JOIN：${result.sql}", !result.sql.contains("RIGHT JOIN"))
    }

    /**
     * D284：`join("CROSS JOIN", ...)` 自定义关键字必须原样成为连接词。
     */
    fun testD284StringCustomKeywordJoinAppears() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    MPJQueryWrapper<OrderEntity> w = new MPJQueryWrapper<OrderEntity>()
                        .select("t.id")
                        .join("CROSS JOIN", true, "rel t2 on t2.order_id = t.id")
                        .eq("t.id", 1001);
                }

                static class OrderEntity { private Long id; }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("自定义关键字 join 应产出预览", result)
        assertTrue("SQL 里必须有自定义连接词：${result!!.sql}", result.sql.contains("CROSS JOIN rel t2"))
    }

    /**
     * D285：解析失败的 JOIN 必须在面板上点名（带实参原文），不能静默消失。
     *
     * 形态：join 的 SQL 片段是运行期变量（无静态片段）→ 无法还原 → 面板红字必须点名。
     */
    fun testD285UnparsableJoinProducesWarning() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query(String joinSql) {
                    MPJQueryWrapper<OrderEntity> w = new MPJQueryWrapper<OrderEntity>()
                        .select("t.id")
                        .leftJoin(joinSql)
                        .eq("t.id", 1001);
                }

                static class OrderEntity { private Long id; }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("即使 join 解析失败，其余部分仍应产出预览", result)
        val warning = result!!.warning
        assertNotNull("JOIN 静默消失必须产出面板红字：${result.sql}", warning)
        assertTrue("红字必须点名 join：$warning", warning!!.contains("leftJoin("))
    }

    /** 不误伤：能正常解析的 join 不得出红字。 */
    fun testD284ParsableJoinHasNoWarning() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    MPJQueryWrapper<OrderEntity> w = new MPJQueryWrapper<OrderEntity>()
                        .select("t.id")
                        .leftJoin("user_address ua on ua.user_id = t.id")
                        .eq("t.id", 1001);
                }

                static class OrderEntity { private Long id; }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull(result)
        assertTrue("SQL 应含 LEFT JOIN：${result!!.sql}", result.sql.contains("LEFT JOIN user_address ua"))
        assertTrue("能解析的 join 不得报红字：${result.warning}", result.warning == null || !result.warning!!.contains("leftJoin("))
    }
}
