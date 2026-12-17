package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * D292 A9：条件族留痕进入 `unknownMethods` 之后，{@code SqlPreviewService} 的**零条件拒绝闸**会怎样响应。
 *
 * <p>计划册原 §五 的 A9 断言是「单条件失败 → 仍有预览」，主控侦察推翻了它：拒绝闸的判据是
 * 「{@code conditions.isEmpty()} 且 {@code unknownMethods.isNotEmpty()}」，所以**唯一条件失败**的链
 * 必然会进拒绝态。这个行为本身是**对的**——产出 {@code SELECT 全列 FROM 表}（无 WHERE）才是
 * 静默错误 SQL（R10 实测事故形态）。</p>
 *
 * <p>本类钉住两件事：
 * 1. **唯一条件失败 → 拒绝产出，且拒绝理由点名失败的方法名**；
 * 2. **失败条件旁边还有别的有效条件 → 照常产出预览 + 面板红字**。</p>
 *
 * <p>失败形态构造：{@code eq(字符串变量, 1L)} —— 列位是运行时 {@code String} 变量（方法参数不可静态追踪），
 * psi 层给 {@code ValueArg(Placeholder("colName"))}，{@code argAsColumn} 返回 null，正是 A 档的
 * 「列不可静态还原」。这是真实源码可达的形态，不是手工夹具。</p>
 */
public class ConditionDropRefusalGateTest extends BasePlatformTestCase {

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
        return PsiTreeUtil.getDeepestFirst(myFixture.getFile());
    }

    /**
     * A9-①：链上**唯一**的条件因列不可静态还原而消失 → 零条件 + 有留痕 → 拒绝产出。
     *
     * <p>拒绝理由必须点名 {@code eq}（本次留痕的价值就在这句里：用户能区分「我没写条件」与
     * 「我写了但插件解析不出来」）。</p>
     */
    public void testA9SoleConditionDroppedRefusesPreviewAndNamesMethod() {
        myFixture.configureByText("Demo.java", """
                import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

                public class Demo {
                    public void query(String colName) {
                        LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                        w.eq(colName, 1L);
                        mapper.selectList(w);
                    }

                    static class DeviceInfoEntity {
                        private Long id;
                        private Integer status;
                    }
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(anchor());
        assertNotNull("必须给出结果（拒绝也要给明确原因），不能静默 return null", result);
        String sql = result.getSql();
        assertTrue(
                "零条件下不得产出无 WHERE 的全表 SQL（R10 事故形态），实际：" + sql,
                sql.isEmpty());
        String warning = result.getWarning();
        assertNotNull("拒绝产出必须给明确原因", warning);
        assertTrue(
                "拒绝理由要点名失败的链方法（D299：标签形如 `eq(…)`，区分「没写条件」与「写了但解析不出）：" + warning,
                warning.contains("`eq("));
    }

    /**
     * A9-②：失败条件旁边还有一条有效条件 → **照常产出预览** + 面板红字。
     *
     * <p>这是「加留痕不得把体验变差」的护栏：留痕只加可见性，不改条件条数与产出资格。</p>
     */
    public void testA9DroppedConditionBesideValidOneStillProducesPreview() {
        myFixture.configureByText("Demo.java", """
                import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

                public class Demo {
                    public void query(String colName) {
                        LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                        w.eq(DeviceInfoEntity::getId, 1001L);
                        w.eq(colName, 1L);
                        mapper.selectList(w);
                    }

                    static class DeviceInfoEntity {
                        private Long id;
                        private Integer status;
                    }
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(anchor());
        assertNotNull("有有效条件时必须产出预览", result);
        String sql = result.getSql();
        assertTrue("有效条件要出现在 SQL 里：" + sql, sql.contains("WHERE") && sql.contains("id = 1001"));
        String warning = result.getWarning();
        assertNotNull("消失的那条条件必须可见（否则用户以为该过滤条件生效了）", warning);
        assertTrue("红字要点名失败的链方法（D299：标签形如 `eq(…)`）：" + warning, warning.contains("`eq("));
    }

    /**
     * A9-③（对照）：链上**全部条件都成功**时不进拒绝闸、也**不挂**任何红字。
     *
     * <p>证明上面两条的拒绝/红字不是「恒有」，而是确实由失败条件触发。</p>
     */
    public void testA9AllConditionsParsedNoWarning() {
        myFixture.configureByText("Demo.java", """
                import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

                public class Demo {
                    public void query() {
                        LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<>();
                        w.eq(DeviceInfoEntity::getId, 1001L);
                        mapper.selectList(w);
                    }

                    static class DeviceInfoEntity {
                        private Long id;
                        private Integer status;
                    }
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(anchor());
        assertNotNull(result);
        assertTrue("应正常产出带 WHERE 的 SQL：" + result.getSql(), result.getSql().contains("WHERE"));
        assertNull("全部解析成功时不得有红字：" + result.getWarning(), result.getWarning());
    }
}
