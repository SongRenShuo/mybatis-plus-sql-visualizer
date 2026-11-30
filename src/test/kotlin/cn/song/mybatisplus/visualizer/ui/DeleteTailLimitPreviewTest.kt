package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D287 产物级验收：删除族尾段在**面板预览**上真的不再丢内容（model 字段非空只是必要条件）。
 *
 * 另一条钉住 V2 结论：同一条 UPDATE 同时命中「SET 片段解析失败」与「链方法未识别」时，
 * 两段红字**都要给全**——它们归因不同、用户修法也不同，合并会丢归因。
 */
class DeleteTailLimitPreviewTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    private fun anchor(): PsiElement {
        val file = myFixture.file
        return PsiTreeUtil.findChildOfType(file, PsiMethodCallExpression::class.java)
            ?: PsiTreeUtil.findChildOfType(file, PsiLocalVariable::class.java)
            ?: PsiTreeUtil.getDeepestFirst(file)
    }

    private val entity = """
        static class Device {
            private Long id;
            private Integer status;
        }
    """.trimIndent()

    private fun deleteWrapperCode(last: String): String = """
        public class Demo {
            public void remove(DeviceService service) {
                LambdaDeleteWrapper<Device> w = new LambdaDeleteWrapper<Device>()
                    .eq(Device::getId, 9L)
                    .$last;
                service.remove(w);
            }

            static class DeviceService {
                public int remove(Object w) { return 0; }
            }

            $entity

            static class LambdaDeleteWrapper<T> {
                public LambdaDeleteWrapper<T> eq(java.util.function.Function<T, ?> col, Object val) { return this; }
                public LambdaDeleteWrapper<T> last(String s) { return this; }
            }
        }
    """.trimIndent()

    /**
     * 头号缺口：`LambdaDeleteWrapper` 上的合法 `last("LIMIT 10")` 此前在预览里整段消失
     * （`LambdaDeleteConverter` 丢弃了 `parsed.limit`）。改后必须出现在 SQL 末尾。
     */
    fun testDeleteWrapperLegalLimitReachesPreview() {
        myFixture.configureByText("Demo.java", deleteWrapperCode("last(\"LIMIT 10\")"))
        val result = SqlPreviewService(project).preview(anchor())
        assertNotNull("应产出预览", result)
        assertTrue(
            "DELETE 预览必须带出 LIMIT（改前整段丢失）：${result!!.sql}",
            result.sql.contains("LIMIT 10"),
        )
        assertTrue("条件也要在：${result.sql}", result.sql.contains("id = 9"))
    }

    /** 反向守卫：不带 `last` 时预览不得凭空出现 LIMIT。 */
    fun testDeleteWrapperWithoutLastHasNoLimit() {
        myFixture.configureByText("Demo.java", deleteWrapperCode("eq(Device::getStatus, 1)"))
        val result = SqlPreviewService(project).preview(anchor())
        assertNotNull("应产出预览", result)
        assertTrue(
            "无 last 时不得产出 LIMIT：${result!!.sql}",
            !result.sql.contains("LIMIT"),
        )
    }

    /**
     * V2：UPDATE 上「SET 片段解析失败」与「链方法未识别」并存——两段红字都给全，不互相覆盖。
     *
     * 判据是两条独立的归因线索各自可见：SET 侧点名 `setSql(sqlVar)`（用户该把运行期片段改静态），
     * 链方法侧点名 `statusEq`（用户该补齐条件）。合成一条会把两件事混成一句，用户分不清该修哪。
     */
    fun testUpdateDualWarningBothRetained() {
        myFixture.configureByText(
            "Demo.java",
            """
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

                $entity

                static class LambdaUpdateWrapper<T> {
                    public LambdaUpdateWrapper<T> setSql(String s) { return this; }
                    public LambdaUpdateWrapper<T> eq(java.util.function.Function<T, ?> col, Object val) { return this; }
                    public LambdaUpdateWrapper<T> statusEq(String s) { return this; }
                }
            }
            """.trimIndent(),
        )
        val result = SqlPreviewService(project).preview(anchor())
        assertNotNull("应产出预览", result)
        val warning = result!!.warning
        assertNotNull("双留痕必须产出红字：${result.sql}", warning)
        assertTrue("SET 片段归因必须可见：$warning", warning!!.contains("SET 片段无法静态解析"))
        assertTrue("SET 失败调用原文必须可见：$warning", warning.contains("setSql(sqlVar)"))
        assertTrue("链方法归因必须可见：$warning", warning.contains("链方法无法静态解析"))
        assertTrue("未识别方法名必须可见：$warning", warning.contains("statusEq"))
    }
}
