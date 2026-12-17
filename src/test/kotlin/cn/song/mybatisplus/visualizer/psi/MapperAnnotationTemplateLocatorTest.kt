package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.xml.XmlStatementKind
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-MapperAnnotationWrapperTemplate（D323 判定层）单测：注解写法 → [cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate] 的纯判定。
 *
 * 装置照抄同目录 [WrapperToolClassReproTest]：Light Java PSI 真实夹具（[BasePlatformTestCase]），
 * 直接 `PsiTreeUtil.collectElementsOfType` 找消费调用，**不起 GUI、不装配预览面板**——本类只钉
 * [MapperAnnotationTemplateLocator.resolve] 一个函数。
 *
 * 覆盖（对应计划册 §五 T2-A / T2-D / T2-E / T2-F 与 T2 判定层边界）：
 *  ① 用户原文：@Select + @Param("ew") + QueryWrapper 形参 → 命中，sqlText / variable / statementKind 正确；
 *  ② @Update 的 sqlSet 形态 → statementKind=UPDATE；
 *  ③ 注解里没有占位 → null；
 *  ④ 非接口方法（空方法体的 class）→ null；
 *  ⑤ 占位变量名与 @Param 名不一致 → null；
 *  ⑥ Provider 注解 → null。
 */
class MapperAnnotationTemplateLocatorTest : BasePlatformTestCase() {

    // ------------------------------------------------------------------
    // ① 用户原文（T2-A 形态）
    // ------------------------------------------------------------------

    /**
     * 用户评论 122/123 原文形态：`@Select("select c1, c2 from table1 t1 ${ew.customSqlSegment}")`
     * + `List query(@Param("ew") QueryWrapper qw)`，Service 侧 `mapper.query(ew)`。
     */
    fun testUserCaseSelectWithParamEw() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;
            import java.util.List;

            public class Demo {
                private DemoMapper mapper;

                public void query() {
                    QueryWrapper<Object> ew = new QueryWrapper<>();
                    ew.eq("id", 1);
                    mapper.query(ew);
                }
            }

            interface DemoMapper {
                @Select("select c1, c2 from table1 t1 ${'$'}{ew.customSqlSegment}")
                List<Object> query(@Param("ew") QueryWrapper<Object> qw);
            }
            """.trimIndent(),
        )
        val template = resolveAt("query", "ew")
        assertNotNull("用户原文形态应命中注解模版", template)
        template!!
        assertEquals(
            "注解 SQL 文本必须原样保留（不预览、不替换占位）",
            "select c1, c2 from table1 t1 ${'$'}{ew.customSqlSegment}",
            template.sqlText,
        )
        assertEquals("占位变量名取形参的 @Param 名", "ew", template.variable)
        assertEquals("类型依据：@Select", XmlStatementKind.SELECT, template.statementKind)
        assertEquals("方法名供 meta 行使用", "query", template.methodName)
        assertTrue("方法声明行号应为正数（1-based）：${template.methodLine}", template.methodLine > 0)
    }

    // ------------------------------------------------------------------
    // ② @Update 的 sqlSet 形态（T2-D 判定层半边）
    // ------------------------------------------------------------------

    /** `@Update("update t1 set a = 1 ${ew.sqlSet}")` → UPDATE + 同一个 variable 口径。 */
    fun testUpdateWithSqlSet() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Update;

            public class Demo {
                private DemoMapper mapper;

                public void update() {
                    UpdateWrapper<Object> qw = new UpdateWrapper<>();
                    qw.set("b", 2);
                    mapper.touch(qw);
                }
            }

            interface DemoMapper {
                @Update("update t1 set a = 1 ${'$'}{ew.sqlSet}")
                int touch(@Param("ew") UpdateWrapper<Object> wrapper);
            }
            """.trimIndent(),
        )
        val template = resolveAt("touch", "qw")
        assertNotNull("@Update + sqlSet 形态应命中", template)
        template!!
        assertEquals(XmlStatementKind.UPDATE, template.statementKind)
        assertEquals("ew", template.variable)
        assertEquals("update t1 set a = 1 ${'$'}{ew.sqlSet}", template.sqlText)
        assertEquals("touch", template.methodName)
    }

    // ------------------------------------------------------------------
    // ③ 注解里没有占位（T2-E 判定层半边）
    // ------------------------------------------------------------------

    /** `@Select("select 1")` 不含 MP 占位 → 判定层返回 null（调用方据此给 warning，仍按现状渲染）。 */
    fun testLiteralAnnotationWithoutPlaceholderReturnsNull() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;

            public class Demo {
                private DemoMapper mapper;

                public void query() {
                    QueryWrapper<Object> ew = new QueryWrapper<>();
                    ew.eq("id", 1);
                    mapper.count(ew);
                }
            }

            interface DemoMapper {
                @Select("select 1")
                int count(@Param("ew") QueryWrapper<Object> qw);
            }
            """.trimIndent(),
        )
        assertNull("注解无 ${'$'}{...} 占位 ⇒ 不得产出模版", resolveAt("count", "ew"))
    }

    // ------------------------------------------------------------------
    // ④ 非接口方法（T2-F 反向：普通 Service 类）
    // ------------------------------------------------------------------

    /** 同名的普通 class 方法（空方法体）→ 不是 Mapper 接口形态 → null，不猜。 */
    fun testNonInterfaceMethodReturnsNull() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;

            public class Demo {
                public void run() {
                    QueryWrapper<Object> ew = new QueryWrapper<>();
                    ew.eq("id", 1);
                    new DemoService().query(ew);
                }
            }

            class DemoService {
                @Select("select c1 from table1 t1 ${'$'}{ew.customSqlSegment}")
                public Object query(@Param("ew") QueryWrapper<Object> qw) {
                    return null;
                }
            }
            """.trimIndent(),
        )
        assertNull("class 方法即使挂了 @Select 也不是 Mapper ⇒ null", resolveAt("query", "ew"))
    }

    // ------------------------------------------------------------------
    // ⑤ 占位变量名与 @Param 名不一致
    // ------------------------------------------------------------------

    /**
     * 注解里写 `${params.customSqlSegment}`，形参却是 `@Param("ew")`；
     * 该调用另外还有一个 `@Param("params")` 形参——占位变量名对不上 wrapper 实参对应的形参 ⇒ null。
     */
    fun testPlaceholderVariableMismatchParamNameReturnsNull() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;

            public class Demo {
                private DemoMapper mapper;

                public void query() {
                    QueryWrapper<Object> ew = new QueryWrapper<>();
                    ew.eq("id", 1);
                    mapper.query(ew, "ignored");
                }
            }

            interface DemoMapper {
                @Select("select c1 from table1 t1 ${'$'}{params.customSqlSegment}")
                Object query(@Param("ew") QueryWrapper<Object> qw, @Param("other") String other);
            }
            """.trimIndent(),
        )
        assertNull("占位变量名 ≠ wrapper 形参名 ⇒ null", resolveAt("query", "ew"))
    }

    // ------------------------------------------------------------------
    // ⑥ Provider 注解
    // ------------------------------------------------------------------

    /** `@SelectProvider` 的 SQL 由 Java 方法运行期拼，静态折叠不可靠 ⇒ 判定层不做 ⇒ null。 */
    fun testProviderAnnotationReturnsNull() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.SelectProvider;

            public class Demo {
                private DemoMapper mapper;

                public void query() {
                    QueryWrapper<Object> ew = new QueryWrapper<>();
                    ew.eq("id", 1);
                    mapper.query(ew);
                }
            }

            interface DemoMapper {
                @SelectProvider(type = DemoProvider.class, method = "provideSql")
                Object query(@Param("ew") QueryWrapper<Object> qw);
            }

            class DemoProvider {
                public String provideSql() {
                    return "select c1 from table1 t1 ${'$'}{ew.customSqlSegment}";
                }
            }
            """.trimIndent(),
        )
        assertNull("Provider 注解不做模版 ⇒ null", resolveAt("query", "ew"))
    }

    // ------------------------------------------------------------------
    // 装置
    // ------------------------------------------------------------------

    /**
     * 取文件里方法名匹配的那次调用表达式（含同名调用时取第一处），交给判定层。
     *
     * @param methodName 被调方法名（`mapper.<methodName>(...)`）
     * @param wrapperName wrapper 变量名
     */
    /**
     * 需求池补充（2026-12-10）`@Param(LocalConstants.WRAPPER)`：常量引用形态同样要命中。
     *
     * 旧实现只认 `PsiLiteralExpression`，引用形态会退回形参名 ⇒ 与占位 `${ew...}` 对不上 ⇒ 静默不命中。
     * 夹具用同文件常量类：Light 沙箱没有 MP jar，`com.baomidou...Constants` 解析不了（`QueryWrapper` 一直是按短名判的），
     * 但求值机制与真实 `Constants.WRAPPER` 完全同一路径（resolve → PsiField → initializer）。
     */
    fun testParamViaConstantsWrapperReference() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;
            import java.util.List;

            class LocalConstants { public static final String WRAPPER = "ew"; }

            public class Demo {
                private DemoMapper mapper;

                public void query() {
                    QueryWrapper<Object> qw = new QueryWrapper<>();
                    qw.eq("id", 1);
                    mapper.query(qw);
                }
            }

            interface DemoMapper {
                @Select("select c1, c2 from table1 t1 ${'$'}{ew.customSqlSegment}")
                List<Object> query(@Param(LocalConstants.WRAPPER) QueryWrapper<Object> qw);
            }
            """.trimIndent(),
        )
        val template = resolveAt("query", "qw")
        assertNotNull("@Param(LocalConstants.WRAPPER) 形态应命中注解模版", template)
        assertEquals("占位变量名应经常量求值得 ew", "ew", template!!.variable)
    }

    private fun resolveAt(methodName: String, wrapperName: String) = MapperAnnotationTemplateLocator.resolve(
        null,
        callOf(methodName),
        wrapperName,
    )

    private fun callOf(methodName: String): PsiMethodCallExpression {
        val call = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .firstOrNull { it.methodExpression.referenceName == methodName }
        assertNotNull("夹具缺少 $methodName 消费调用", call)
        return call!!
    }
}
