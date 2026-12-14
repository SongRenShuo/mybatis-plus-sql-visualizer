package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * D278 缺口 C 产物级验收：UPDATE / DELETE 链上有未识别方法时，面板必须真的看到红字
 * （model 字段非空只是必要条件；这条钉住 buildWarning 的扩面真的接通了）。
 */
public class UnknownMethodsWriteChainPreviewTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
    }

    @Override
    protected void tearDown() throws Exception {
        PluginSettings.State state = PluginSettings.getInstance().getState();
        state.setInjectTenantLine(false);
        state.setTenantColumnName(PluginSettings.DEFAULT_TENANT_COLUMN_NAME);
        super.tearDown();
    }

    private SqlPreviewService newService() {
        return new SqlPreviewService(getProject());
    }

    private PsiElement anchor() {
        PsiMethodCallExpression call = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiMethodCallExpression.class);
        if (call != null) return call;
        PsiLocalVariable var = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiLocalVariable.class);
        if (var != null) return var;
        PsiLiteralExpression lit = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiLiteralExpression.class);
        if (lit != null) return lit;
        return PsiTreeUtil.getDeepestFirst(myFixture.getFile());
    }

    public void testD278UpdateUnknownMethodProducesWarning() {
        myFixture.configureByText("Demo.java", """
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
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(anchor());
        assertNotNull("UPDATE 链应产出预览", result);
        assertTrue("已知条件应正常渲染：" + result.getSql(), result.getSql().contains("id = 1001"));
        String warning = result.getWarning();
        assertNotNull("UPDATE 少条件必须产出面板红字：" + result.getSql(), warning);
        assertTrue("红字必须点名未识别方法：" + warning, warning.contains("statusEq"));
    }

    public void testD278DeleteUnknownMethodProducesWarning() {
        myFixture.configureByText("Demo.java", """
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
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(anchor());
        assertNotNull("删除链应产出预览", result);
        String warning = result.getWarning();
        assertNotNull("DELETE 少条件必须产出面板红字：" + result.getSql(), warning);
        assertTrue("红字必须点名未识别方法：" + warning, warning.contains("byKeyword"));
    }

    /** 写族全部识别时不得有红字（避免噪音）。 */
    public void testD278WriteChainFullyParsedHasNoWarning() {
        myFixture.configureByText("Demo.java", """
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
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(anchor());
        assertNotNull(result);
        assertNull("全部识别时不得有 warning：" + result.getWarning(), result.getWarning());
    }
}
