package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D297：`last` 覆盖语义 / 删除族尾缀 / OR 挂载点复位——**真实 PSI**（Java 源码 → WrapperLocator →
 * ConverterRegistry → SqlGenerator），不是模型级拼 `WrapperCall`。
 *
 * 语义基线 MyBatis-Plus 3.5.17（源码实证）：
 *  - `AbstractWrapper.last()`：`this.lastSql.setStringValue(SPACE + lastSql)`——**单槽覆盖**，
 *    多次调用只有最后一次生效，limit 与非 limit 文本共用同一个槽（`getSqlSegment()` =
 *    `expression.getSqlSegment() + lastSql.getStringValue()`）；
 *  - `AbstractMethod.java:249`：DELETE 模板在 WHERE 之后拼 `LAST_SQL_SEGMENT`，即删除族尾缀同样生效；
 *  - `or()` 是**立即追加** OR 关键字（不是「下一条条件的前缀惰性状态」），所以中间条件丢失时
 *    MP 仍产出 `a OR bad AND c`——本仓降级为 `a AND c`（对 SELECT 偏窄、对写族偏安全）。
 */
class LastTailPsiSemanticsTest : BasePlatformTestCase() {

    private val device = """
        static class Device {
            private Long id;
            private Integer status;
            private Integer flag;
        }
    """.trimIndent()

    private fun anchor(): PsiElement {
        val file = myFixture.file
        return PsiTreeUtil.findChildOfType(file, PsiMethodCallExpression::class.java)
            ?: PsiTreeUtil.findChildOfType(file, PsiLocalVariable::class.java)
            ?: error("测试文件缺少可用的锚点元素")
    }

    /** 真实 PSI 链路：定位 wrapper 链 → 按类型分派 converter → 渲染压缩 SQL。 */
    private fun previewSql(code: String): String {
        myFixture.configureByText("Demo.java", code.trimIndent())
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到 wrapper 链（真实 PSI）", located)
        val chain = located!!.chain
        val table = located.table
        assertNotNull("应解析出实体表信息", table)
        val statement = ConverterRegistry.convert(chain, table!!, project)
        assertNotNull("应分派出转换器，wrapperType=${chain.wrapperType}", statement)
        return SqlGenerator.generate(statement!!, compact = true)
    }

    private fun updateCode(vararg lasts: String): String = """
        public class Demo {
            public void update() {
                LambdaUpdateWrapper<Device> w = new LambdaUpdateWrapper<Device>()
                    .set(Device::getStatus, 1)
                    .eq(Device::getId, 9L)
                    ${lasts.joinToString("\n                    ")}
                    ;
            }

            $device

            static class LambdaUpdateWrapper<T> {
                public LambdaUpdateWrapper<T> set(java.util.function.Function<T, ?> col, Object v) { return this; }
                public LambdaUpdateWrapper<T> eq(java.util.function.Function<T, ?> col, Object v) { return this; }
                public LambdaUpdateWrapper<T> last(String s) { return this; }
            }
        }
    """.trimIndent()

    // ------------------------------------------------------------------
    // A3：混合 last 链——MP 单槽覆盖，只有最后一条生效
    // ------------------------------------------------------------------

    /** `last("AND flag = 1").last("limit 10")`：MP 只执行 `limit 10`，`AND flag = 1` 整条被覆盖。 */
    fun testMixedLastChainLastIsLimitDoesNotRenderOverriddenTail() {
        val sql = previewSql(updateCode(".last(\"AND flag = 1\")", ".last(\"limit 10\")"))
        assertTrue("被覆盖的 AND 尾缀不得渲染（MP 只执行最后一条）：$sql", !sql.contains("flag = 1"))
    }

    /** 反向：`last("limit 10").last("AND flag = 1")`——MP 只执行 `AND flag = 1`，必须渲染出来。 */
    fun testMixedLastChainLastIsTailRendersTail() {
        val sql = previewSql(updateCode(".last(\"limit 10\")", ".last(\"AND flag = 1\")"))
        assertEquals("UPDATE device SET status = 1 WHERE id = 9 AND flag = 1", sql)
    }

    // ------------------------------------------------------------------
    // A4：删除族非 limit 尾缀（MP DELETE 模板含 LAST_SQL_SEGMENT）
    // ------------------------------------------------------------------

    private val deleteWrapperStub = """
        static class LambdaDeleteWrapper<T> {
            public LambdaDeleteWrapper<T> eq(java.util.function.Function<T, ?> col, Object v) { return this; }
            public LambdaDeleteWrapper<T> last(String s) { return this; }
        }

        static class DeviceService {
            public int remove(Object w) { return 0; }
        }
    """.trimIndent()

    fun testDeleteRendersRawTail() {
        val sql = previewSql(
            """
            public class Demo {
                public void remove(DeviceService service) {
                    LambdaDeleteWrapper<Device> w = new LambdaDeleteWrapper<Device>()
                        .eq(Device::getId, 9L)
                        .last("AND flag = 1");
                    service.remove(w);
                }

                $device

                $deleteWrapperStub
            }
            """,
        )
        assertEquals("DELETE FROM device WHERE id = 9 AND flag = 1", sql)
    }

    /** 尾缀片段里的 `?` 必须按序登记来源（否则面板回填错位）。 */
    fun testDeleteRawTailPlaceholderRegistersParam() {
        val sql = previewSql(
            """
            public class Demo {
                public void remove(DeviceService service, int seq) {
                    LambdaDeleteWrapper<Device> w = new LambdaDeleteWrapper<Device>()
                        .eq(Device::getId, 9L)
                        .last("AND status > " + seq);
                    service.remove(w);
                }

                $device

                $deleteWrapperStub
            }
            """,
        )
        assertEquals("DELETE FROM device WHERE id = 9 AND status > ?", sql)
    }

    // ------------------------------------------------------------------
    // A6：or() 后紧跟失败条件——orPending 必须被消耗，不得顺延给下一条条件
    // ------------------------------------------------------------------

    fun testOrBeforeDroppedConditionDoesNotLeakToNextCondition() {
        val sql = previewSql(
            """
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
            """,
        )
        assertEquals("SELECT id, status, flag FROM device WHERE id = 1 AND id = 2", sql)
    }
}