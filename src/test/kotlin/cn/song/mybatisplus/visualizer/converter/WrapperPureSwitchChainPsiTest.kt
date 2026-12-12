package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * MP 的三个纯开关（`checkSqlInjection` / `enableAutoMapping` / `disableAutoMapping`）在**真实 PSI** 链上不出红字。
 *
 * 三个方法都不产出 SQL 片段：`checkSqlInjection` 是运行期的注入校验，另外两个（MP 3.5.18 起）只影响
 * 结果集自动映射。2026-12-13 两轮真实 PSI 探针实测：MP 依赖解析得到的工程里，链上带它们时预览出
 * 「有 1 个链方法无法静态解析，其条件未出现在 SQL 中」——用户会以为条件丢了，其实 SQL 一个字没少。
 *
 * 夹具形态同当时的探针：内联一个可解析的同名 `QueryWrapper`（LightPlatform 没有 MP 依赖索引，
 * 真实的 `QueryWrapper` 类型解析不出来时，这几个调用会被 [WrapperLocator] 当伪条件剔掉，看不到问题）。
 * 家族维度的静默判定见 [UnknownMethodsSilentByFamilyTest]。
 *
 * 用例按仓内平台测试的惯例写成 `testXxx`、不加 `@Test`：`BasePlatformTestCase` 是 `TestCase` 子类，JUnit 先按 JUnit 3
 * 认它，`@Test` 配反引号方法名在这里一个都发现不了，只会得到一条「No tests found」的失败（2026-12-13 实测）。
 */
class WrapperPureSwitchChainPsiTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    private fun code(call: String): String = """
        public class Demo {
            private UserMapper mapper;

            public void query() {
                QueryWrapper<User> qw = new QueryWrapper<>();
                $call
                mapper.selectList(qw);
            }

            interface UserMapper {
                java.util.List<User> selectList(QueryWrapper<User> qw);
            }

            static class User {
                private String code;
                private Integer status;
            }

            static class QueryWrapper<T> {
                public QueryWrapper<T> eq(String column, Object val) { return this; }
                public QueryWrapper<T> checkSqlInjection() { return this; }
                public QueryWrapper<T> enableAutoMapping() { return this; }
                public QueryWrapper<T> disableAutoMapping() { return this; }
                public QueryWrapper<T> statusEq(Object val) { return this; }
            }
        }
    """.trimIndent()

    private class Read(val sql: String?, val warning: String?, val unknownMethods: List<String>)

    /** 走与 gutter 相同的入口（`SqlPreviewService.preview`）预览 `mapper.selectList(qw)`，另取解析层的 unknownMethods。 */
    private fun previewOf(call: String): Read {
        myFixture.configureByText("Demo.java", code(call))
        val anchor = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "selectList" }
        val result: PreviewResult? = SqlPreviewService(project).preview(anchor)
        val located = WrapperLocator.locateWithTable(anchor)
        assertNotNull("应定位到 selectList 实参上的 wrapper 链", located)
        val statement = QueryWrapperParser(located!!.table!!).parse(located.chain)
        return Read(result?.sql, result?.warning, statement.unknownMethods)
    }

    fun testPureSwitchesNoWarningSqlUnchanged() {
        val baseline = previewOf("""qw.eq("code", "a");""")
        assertNull("基线本身不该有告警，实际：${baseline.warning}", baseline.warning)
        listOf("checkSqlInjection()", "enableAutoMapping()", "disableAutoMapping()").forEach { switch ->
            val read = previewOf("""qw.eq("code", "a").$switch;""")
            assertNull("$switch 是纯开关，不该被报成无法静态解析，实际：${read.warning}", read.warning)
            assertEquals("$switch 不该进 unknownMethods", emptyList<String>(), read.unknownMethods)
            assertEquals("$switch 不该改动 SQL", baseline.sql, read.sql)
        }
    }

    fun testUnknownMethodWithConditionStillReported() {
        val read = previewOf("""qw.eq("code", "a").statusEq(1);""")
        assertEquals(listOf("statusEq(1)"), read.unknownMethods)
        assertTrue("statusEq 的条件确实没进 SQL，必须留痕，实际：${read.warning}", read.warning?.contains("statusEq") == true)
    }
}
