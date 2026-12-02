package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.SqlValue
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals

/**
 * T-GetterNamer：`ExpressionEvaluator` 把 getter 调用求值为字段名时的 JavaBeans 口径。
 *
 * 修复前无条件小写首字母：`dto.getURL()` → `uRL`；修复后与 MyBatis `PropertyNamer` 一致
 * （第二字符大写不动首字母）：`dto.getURL()` → `URL`。
 */
class ExpressionEvaluatorGetterTest : BasePlatformTestCase() {

    private fun firstCall(code: String): SqlValue {
        myFixture.configureByText("Demo.java", code.trimIndent())
        val call = PsiTreeUtil.findChildOfType(myFixture.file, PsiMethodCallExpression::class.java)
            ?: error("测试文件缺少方法调用")
        return ExpressionEvaluator.evaluate(call)
    }

    fun testAcronymGetterPlaceholderUsesJavaBeansProperty() {
        val value = firstCall(
            """
            public class Demo {
                void query(Dto dto) {
                    String url = dto.getURL();
                }

                static class Dto {
                    public String getURL() { return null; }
                }
            }
            """,
        )
        assertEquals(SqlValue.Placeholder("URL"), value)
    }

    fun testRegularGetterPlaceholderUnchanged() {
        val value = firstCall(
            """
            public class Demo {
                void query(Dto dto) {
                    String name = dto.getUserName();
                }

                static class Dto {
                    public String getUserName() { return null; }
                }
            }
            """,
        )
        assertEquals(SqlValue.Placeholder("userName"), value)
    }
}
