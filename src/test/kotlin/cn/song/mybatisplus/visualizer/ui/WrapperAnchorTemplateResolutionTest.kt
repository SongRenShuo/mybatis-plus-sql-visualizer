package cn.song.mybatisplus.visualizer.ui

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiVariable
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-MapperAnnotationWrapperTemplate（D323 T2-3）**锚点解析**回归。
 *
 * 由来（2026-12-10 真机验收实测）：预览锚点是**变量声明**上的标识符
 * （`QueryWrapper<Order> qw = new QueryWrapper<>();` 里的 `qw`）时，
 * 消费调用的实参 `qw` 是 `PsiReferenceExpression`，与声明标识符既非祖先也非相等，
 * 于是候选调用列表恒为空、`MapperAnnotationTemplateLocator` 根本没被调用过 ⇒ 注解模版在真机上从不生效。
 * 判定层与渲染层各自的单测都是绿的，缺的就是这一条「声明锚点 → 消费调用」的桥。
 *
 * 本类只钉 [SqlPreviewService.resolveAnnotationTemplate] 与 [wrapperVariableName] 的配合（Light PSI，不起 GUI）。
 */
class WrapperAnchorTemplateResolutionTest : BasePlatformTestCase() {

    /** 用户原文形态：注解写在 Mapper 上，Service 侧把 wrapper 变量传给 mapper 方法。 */
    fun testDeclarationAnchorResolvesAnnotationTemplate() {
        configureFixture()
        val anchor = declarationAnchor("ew")
        assertEquals("声明锚点应取到变量名", "ew", wrapperVariableName(anchor))

        val service = project.getService(SqlPreviewService::class.java)
        val template = service.resolveAnnotationTemplate(anchor, wrapperVariableName(anchor))
        assertNotNull("声明锚点必须能匹配到消费调用（真机实测曾在此恒为 null）", template)
        assertEquals("占位变量名来自 Mapper 形参的 @Param", "ew", template!!.variable)
        assertEquals("语句种类应跟随注解", cn.song.mybatisplus.visualizer.xml.XmlStatementKind.SELECT, template.statementKind)
    }

    /** 反向：wrapper 声明了但没有任何方法接收它 ⇒ 保持现状（null），不许瞎猜。 */
    fun testDeclarationAnchorWithoutConsumingCallReturnsNull() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

            public class Demo {
                public void unused() {
                    QueryWrapper<Object> lonely = new QueryWrapper<>();
                    lonely.eq("id", 1);
                }
            }
            """.trimIndent(),
        )
        val anchor = declarationAnchor("lonely")
        val service = project.getService(SqlPreviewService::class.java)
        assertNull(
            "没有消费调用时不得命中模版",
            service.resolveAnnotationTemplate(anchor, wrapperVariableName(anchor)),
        )
    }

    private fun configureFixture() {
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
    }

    /** 找到变量声明里的那个标识符（真机里的预览锚点就是它）。 */
    private fun declarationAnchor(name: String): PsiElement {
        val file = myFixture.file
        return PsiTreeUtil.findChildrenOfType(file, PsiIdentifier::class.java)
            .first { it.text == name && it.parent is PsiVariable }
    }
}