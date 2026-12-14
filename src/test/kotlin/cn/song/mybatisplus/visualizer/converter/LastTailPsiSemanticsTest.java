package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.psi.LocatedWrapper;
import cn.song.mybatisplus.visualizer.psi.WrapperLocator;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * D297：{@code last} 覆盖语义 / 删除族尾缀 / OR 挂载点复位——<b>真实 PSI</b>（Java 源码 → WrapperLocator →
 * ConverterRegistry → SqlGenerator），不是模型级拼 {@code WrapperCall}。
 *
 * <p>语义基线 MyBatis-Plus 3.5.17（源码实证）：
 * <ul>
 *   <li>{@code AbstractWrapper.last()}：{@code this.lastSql.setStringValue(SPACE + lastSql)}——<b>单槽覆盖</b>，
 *       多次调用只有最后一次生效，limit 与非 limit 文本共用同一个槽（{@code getSqlSegment()} =
 *       {@code expression.getSqlSegment() + lastSql.getStringValue()}）；</li>
 *   <li>{@code AbstractMethod.java:249}：DELETE 模板在 WHERE 之后拼 {@code LAST_SQL_SEGMENT}，即删除族尾缀同样生效；</li>
 *   <li>{@code or()} 是<b>立即追加</b> OR 关键字（不是「下一条条件的前缀惰性状态」），所以中间条件丢失时
 *       MP 仍产出 {@code a OR bad AND c}——本仓降级为 {@code a AND c}（对 SELECT 偏窄、对写族偏安全）。</li>
 * </ul>
 */
public class LastTailPsiSemanticsTest extends BasePlatformTestCase {

    private static final String DEVICE = """
            static class Device {
                private Long id;
                private Integer status;
                private Integer flag;
            }
            """.stripIndent();

    private PsiElement anchor() {
        PsiElement found = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiMethodCallExpression.class);
        if (found == null) {
            found = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiLocalVariable.class);
        }
        if (found == null) {
            throw new IllegalStateException("测试文件缺少可用的锚点元素");
        }
        return found;
    }

    /** 真实 PSI 链路：定位 wrapper 链 → 按类型分派 converter → 渲染压缩 SQL。 */
    private String previewSql(String code) {
        myFixture.configureByText("Demo.java", code.stripIndent());
        LocatedWrapper located = WrapperLocator.locateWithTable(anchor());
        assertNotNull("应定位到 wrapper 链（真实 PSI）", located);
        WrapperChain chain = located.getChain();
        cn.song.mybatisplus.visualizer.model.TableInfo table = located.getTable();
        assertNotNull("应解析出实体表信息", table);
        cn.song.mybatisplus.visualizer.model.SqlStatement statement =
                ConverterRegistry.INSTANCE.convert(chain, table, getProject());
        assertNotNull("应分派出转换器，wrapperType=" + chain.getWrapperType(), statement);
        return SqlGenerator.generate(statement, true);
    }

    private static String updateCode(String... lasts) {
        String joined = String.join("\n                    ", lasts);
        return """
                public class Demo {
                    public void update() {
                        LambdaUpdateWrapper<Device> w = new LambdaUpdateWrapper<Device>()
                            .set(Device::getStatus, 1)
                            .eq(Device::getId, 9L)
                            $lasts
                            ;
                    }

                    $device

                    static class LambdaUpdateWrapper<T> {
                        public LambdaUpdateWrapper<T> set(java.util.function.Function<T, ?> col, Object v) { return this; }
                        public LambdaUpdateWrapper<T> eq(java.util.function.Function<T, ?> col, Object v) { return this; }
                        public LambdaUpdateWrapper<T> last(String s) { return this; }
                    }
                }
                """.replace("$lasts", joined).replace("$device", DEVICE).stripIndent();
    }

    // ------------------------------------------------------------------
    // A3：混合 last 链——MP 单槽覆盖，只有最后一条生效
    // ------------------------------------------------------------------

    /** {@code last("AND flag = 1").last("limit 10")}：MP 只执行 {@code limit 10}，{@code AND flag = 1} 整条被覆盖。 */
    public void testMixedLastChainLastIsLimitDoesNotRenderOverriddenTail() {
        String sql = previewSql(updateCode(".last(\"AND flag = 1\")", ".last(\"limit 10\")"));
        assertNotNull(sql);
        org.junit.Assert.assertTrue("被覆盖的 AND 尾缀不得渲染（MP 只执行最后一条）：" + sql, !sql.contains("flag = 1"));
    }

    /** 反向：{@code last("limit 10").last("AND flag = 1")}——MP 只执行 {@code AND flag = 1}，必须渲染出来。 */
    public void testMixedLastChainLastIsTailRendersTail() {
        String sql = previewSql(updateCode(".last(\"limit 10\")", ".last(\"AND flag = 1\")"));
        assertEquals("UPDATE device SET status = 1 WHERE id = 9 AND flag = 1", sql);
    }

    // ------------------------------------------------------------------
    // A4：删除族非 limit 尾缀（MP DELETE 模板含 LAST_SQL_SEGMENT）
    // ------------------------------------------------------------------

    private static final String DELETE_WRAPPER_STUB = """
            static class LambdaDeleteWrapper<T> {
                public LambdaDeleteWrapper<T> eq(java.util.function.Function<T, ?> col, Object v) { return this; }
                public LambdaDeleteWrapper<T> last(String s) { return this; }
            }

            static class DeviceService {
                public int remove(Object w) { return 0; }
            }
            """.stripIndent();

    public void testDeleteRendersRawTail() {
        String sql = previewSql("""
                public class Demo {
                    public void remove(DeviceService service) {
                        LambdaDeleteWrapper<Device> w = new LambdaDeleteWrapper<Device>()
                            .eq(Device::getId, 9L)
                            .last("AND flag = 1");
                        service.remove(w);
                    }

                    $device

                    $stub
                }
                """.replace("$device", DEVICE).replace("$stub", DELETE_WRAPPER_STUB).stripIndent());
        assertEquals("DELETE FROM device WHERE id = 9 AND flag = 1", sql);
    }

    /** 尾缀片段里的 {@code ?} 必须按序登记来源（否则面板回填错位）。 */
    public void testDeleteRawTailPlaceholderRegistersParam() {
        String sql = previewSql("""
                public class Demo {
                    public void remove(DeviceService service, int seq) {
                        LambdaDeleteWrapper<Device> w = new LambdaDeleteWrapper<Device>()
                            .eq(Device::getId, 9L)
                            .last("AND status > " + seq);
                        service.remove(w);
                    }

                    $device

                    $stub
                }
                """.replace("$device", DEVICE).replace("$stub", DELETE_WRAPPER_STUB).stripIndent());
        assertEquals("DELETE FROM device WHERE id = 9 AND status > ?", sql);
    }

    // ------------------------------------------------------------------
    // A6：or() 后紧跟失败条件——orPending 必须被消耗，不得顺延给下一条条件
    // ------------------------------------------------------------------

    public void testOrBeforeDroppedConditionDoesNotLeakToNextCondition() {
        String sql = previewSql("""
                public class Demo {
                    public void query(String dynamicColumn) {
                        LambdaQueryWrapper<Device> w = new LambdaQueryWrapper<Device>()
                            .eq(Device::getId, 1L)
                            .or()
                            .eq(dynamicColumn, 9L)
                            .eq(Device::getId, 2L);
                    }

                    $device

                    static class LambdaQueryWrapper<T> {
                        public LambdaQueryWrapper<T> eq(java.util.function.Function<T, ?> col, Object v) { return this; }
                        public LambdaQueryWrapper<T> eq(String col, Object v) { return this; }
                        public LambdaQueryWrapper<T> or() { return this; }
                    }
                }
                """.replace("$device", DEVICE).stripIndent());
        assertEquals("SELECT id, status, flag FROM device WHERE id = 1 AND id = 2", sql);
    }
}
