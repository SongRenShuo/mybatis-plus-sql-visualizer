package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.model.SqlValue;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertEquals;

/**
 * T-GetterNamer：`ExpressionEvaluator` 把 getter 调用求值为字段名时的 JavaBeans 口径。
 *
 * 修复前无条件小写首字母：`dto.getURL()` → `uRL`；修复后与 MyBatis `PropertyNamer` 一致
 * （第二字符大写不动首字母）：`dto.getURL()` → `URL`。
 */
public class ExpressionEvaluatorGetterTest extends BasePlatformTestCase {

    private SqlValue firstCall(String code) {
        myFixture.configureByText("Demo.java", code.stripIndent());
        PsiMethodCallExpression call =
                PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiMethodCallExpression.class);
        if (call == null) {
            throw new IllegalStateException("测试文件缺少方法调用");
        }
        return ExpressionEvaluator.evaluate(call);
    }

    public void testAcronymGetterPlaceholderUsesJavaBeansProperty() {
        SqlValue value = firstCall(
                """
                public class Demo {
                    void query(Dto dto) {
                        String url = dto.getURL();
                    }

                    static class Dto {
                        public String getURL() { return null; }
                    }
                }
                """);
        assertEquals(new SqlValue.Placeholder("URL"), value);
    }

    public void testRegularGetterPlaceholderUnchanged() {
        SqlValue value = firstCall(
                """
                public class Demo {
                    void query(Dto dto) {
                        String name = dto.getUserName();
                    }

                    static class Dto {
                        public String getUserName() { return null; }
                    }
                }
                """);
        assertEquals(new SqlValue.Placeholder("userName"), value);
    }
}
