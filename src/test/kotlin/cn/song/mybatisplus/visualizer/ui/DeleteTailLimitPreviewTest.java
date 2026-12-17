package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * D287 产物级验收：删除族尾段在**面板预览**上真的不再丢内容（model 字段非空只是必要条件）。
 *
 * <p>另一条钉住 V2 结论：同一条 UPDATE 同时命中「SET 片段解析失败」与「链方法未识别」时，
 * 两段红字**都要给全**——它们归因不同、用户修法也不同，合并会丢归因。</p>
 */
public class DeleteTailLimitPreviewTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
    }

    private PsiElement anchor() {
        PsiMethodCallExpression call = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiMethodCallExpression.class);
        if (call != null) return call;
        PsiLocalVariable var = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiLocalVariable.class);
        if (var != null) return var;
        return PsiTreeUtil.getDeepestFirst(myFixture.getFile());
    }

    private final String entity = """
            static class Device {
                private Long id;
                private Integer status;
            }
            """.stripTrailing();

    private String deleteWrapperCode(String last) {
        return """
                public class Demo {
                    public void remove(DeviceService service) {
                        LambdaDeleteWrapper<Device> w = new LambdaDeleteWrapper<Device>()
                            .eq(Device::getId, 9L)
                            .%s;
                        service.remove(w);
                    }

                    static class DeviceService {
                        public int remove(Object w) { return 0; }
                    }

                    %s

                    static class LambdaDeleteWrapper<T> {
                        public LambdaDeleteWrapper<T> eq(java.util.function.Function<T, ?> col, Object val) { return this; }
                        public LambdaDeleteWrapper<T> last(String s) { return this; }
                    }
                }
                """.formatted(last, entity).stripTrailing();
    }

    /**
     * 头号缺口：`LambdaDeleteWrapper` 上的合法 `last("LIMIT 10")` 此前在预览里整段消失
     * （`LambdaDeleteConverter` 丢弃了 `parsed.limit`）。改后必须出现在 SQL 末尾。
     */
    public void testDeleteWrapperLegalLimitReachesPreview() {
        myFixture.configureByText("Demo.java", deleteWrapperCode("last(\"LIMIT 10\")"));
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                new SqlPreviewService(getProject()).preview(anchor());
        assertNotNull("应产出预览", result);
        assertTrue(
                "DELETE 预览必须带出 LIMIT（改前整段丢失）：" + result.getSql(),
                result.getSql().contains("LIMIT 10"));
        assertTrue("条件也要在：" + result.getSql(), result.getSql().contains("id = 9"));
    }

    /** 反向守卫：不带 `last` 时预览不得凭空出现 LIMIT。 */
    public void testDeleteWrapperWithoutLastHasNoLimit() {
        myFixture.configureByText("Demo.java", deleteWrapperCode("eq(Device::getStatus, 1)"));
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                new SqlPreviewService(getProject()).preview(anchor());
        assertNotNull("应产出预览", result);
        assertTrue(
                "无 last 时不得产出 LIMIT：" + result.getSql(),
                !result.getSql().contains("LIMIT"));
    }

    /**
     * V2：UPDATE 上「SET 片段解析失败」与「链方法未识别」并存——两段红字都给全，不互相覆盖。
     *
     * <p>判据是两条独立的归因线索各自可见：SET 侧点名 {@code setSql(sqlVar)}（用户该把运行期片段改静态），
     * 链方法侧点名 {@code statusEq}（用户该补齐条件）。合成一条会把两件事混成一句，用户分不清该修哪。</p>
     */
    public void testUpdateDualWarningBothRetained() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    public void update(DeviceService service, String sqlVar) {
                        LambdaUpdateWrapper<Device> w = new LambdaUpdateWrapper<Device>()
                            .setSql(sqlVar)
                            .eq(Device::getId, 9L)
                            .statusEq("1");
                        service.update(w);
                    }

                    static class DeviceService {
                        public int update(Object w) { return 0; }
                    }

                    %s

                    static class LambdaUpdateWrapper<T> {
                        public LambdaUpdateWrapper<T> setSql(String s) { return this; }
                        public LambdaUpdateWrapper<T> eq(java.util.function.Function<T, ?> col, Object val) { return this; }
                        public LambdaUpdateWrapper<T> statusEq(String s) { return this; }
                    }
                }
                """.formatted(entity).stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                new SqlPreviewService(getProject()).preview(anchor());
        assertNotNull("应产出预览", result);
        String warning = result.getWarning();
        assertNotNull("双留痕必须产出红字：" + result.getSql(), warning);
        assertTrue("SET 片段归因必须可见：" + warning, warning.contains("SET 片段无法静态解析"));
        assertTrue("SET 失败调用原文必须可见：" + warning, warning.contains("setSql(sqlVar)"));
        assertTrue("链方法归因必须可见：" + warning, warning.contains("链方法无法静态解析"));
        assertTrue("未识别方法名必须可见：" + warning, warning.contains("statusEq"));
    }
}
