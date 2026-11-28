package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * D278 缺口 C 产物级验收：UPDATE / DELETE 链上有未识别方法时，面板必须真的看到红字
 * （model 字段非空只是必要条件；这条钉住 buildWarning 的扩面真的接通了）。
 */
class UnknownMethodsWriteChainPreviewTest : BasePlatformTestCase() {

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

    fun testD278UpdateUnknownMethodProducesWarning() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void update() {
                    LambdaUpdateWrapper<OrderEntity> w = new LambdaUpdateWrapper<OrderEntity>();
                    w.set(OrderEntity::getStatus, 1);
                    w.eq(OrderEntity::getId, 1001L);
                    w.statusEq("1");
                }

                static class OrderEntity {
                    private Long id;
                    private Integer status;
                }

                static class LambdaUpdateWrapper<T> {
                    public LambdaUpdateWrapper<T> set(java.util.function.Function<T, ?> col, Object val) { return this; }
                    public LambdaUpdateWrapper<T> eq(java.util.function.Function<T, ?> col, Object val) { return this; }
                    /** 自研语义化链方法：收集层靠 qualifier 静态类型放行，解析层不认。 */
                    public LambdaUpdateWrapper<T> statusEq(String status) { return this; }
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("UPDATE 链应产出预览", result)
        assertTrue("已知条件应正常渲染：${result!!.sql}", result.sql.contains("id = 1001"))
        val warning = result.warning
        assertNotNull("UPDATE 少条件必须产出面板红字：${result.sql}", warning)
        assertTrue("红字必须点名未识别方法：$warning", warning!!.contains("statusEq"))
    }

    fun testD278DeleteUnknownMethodProducesWarning() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void remove() {
                    LambdaQueryWrapper<OrderEntity> w = new LambdaQueryWrapper<OrderEntity>();
                    w.eq(OrderEntity::getId, 1001L);
                    w.byKeyword("abc");
                    mapper.delete(w);
                }

                static class OrderEntity {
                    private Long id;
                }

                static class LambdaQueryWrapper<T> {
                    public LambdaQueryWrapper<T> eq(java.util.function.Function<T, ?> col, Object val) { return this; }
                    /** 自研语义化链方法：收集层靠 qualifier 静态类型放行，解析层不认。 */
                    public LambdaQueryWrapper<T> byKeyword(String keyword) { return this; }
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("删除链应产出预览", result)
        val warning = result!!.warning
        assertNotNull("DELETE 少条件必须产出面板红字：${result.sql}", warning)
        assertTrue("红字必须点名未识别方法：$warning", warning!!.contains("byKeyword"))
    }

    /** 写族全部识别时不得有红字（避免噪音）。 */
    fun testD278WriteChainFullyParsedHasNoWarning() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void update() {
                    LambdaUpdateWrapper<OrderEntity> w = new LambdaUpdateWrapper<OrderEntity>();
                    w.set(OrderEntity::getStatus, 1);
                    w.eq(OrderEntity::getId, 1001L);
                }

                static class OrderEntity {
                    private Long id;
                    private Integer status;
                }

                static class LambdaUpdateWrapper<T> {
                    public LambdaUpdateWrapper<T> set(java.util.function.Function<T, ?> col, Object val) { return this; }
                    public LambdaUpdateWrapper<T> eq(java.util.function.Function<T, ?> col, Object val) { return this; }
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull(result)
        assertNull("全部识别时不得有 warning：${result!!.warning}", result.warning)
    }
}
