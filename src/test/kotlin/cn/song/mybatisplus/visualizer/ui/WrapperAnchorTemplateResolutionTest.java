package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate;
import cn.song.mybatisplus.visualizer.psi.MapperAnnotationTemplateLocator;
import cn.song.mybatisplus.visualizer.xml.XmlStatementKind;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * T-MapperAnnotationWrapperTemplate（D323 T2-3）**锚点解析**回归。
 *
 * <p>由来（2026-12-10 真机验收实测）：预览锚点是**变量声明**上的标识符
 * （{@code QueryWrapper<Order> qw = new QueryWrapper<>();} 里的 {@code qw}）时，
 * 消费调用的实参 {@code qw} 是 {@code PsiReferenceExpression}，与声明标识符既非祖先也非相等，
 * 于是候选调用列表恒为空、{@code MapperAnnotationTemplateLocator} 根本没被调用过 ⇒ 注解模版在真机上从不生效。
 * 判定层与渲染层各自的单测都是绿的，缺的就是这一条「声明锚点 → 消费调用」的桥。</p>
 *
 * <p>本类只钉 {@link SqlPreviewServiceEnhancementsKt} 的
 * {@code wrapperVariableName} / {@code resolveAnnotationTemplate} 配合（Light PSI，不起 GUI）。</p>
 */
public class WrapperAnchorTemplateResolutionTest extends BasePlatformTestCase {

    /** 用户原文形态：注解写在 Mapper 上，Service 侧把 wrapper 变量传给 mapper 方法。 */
    public void testDeclarationAnchorResolvesAnnotationTemplate() {
        configureFixture();
        PsiElement anchor = declarationAnchor("ew");
        assertEquals("声明锚点应取到变量名", "ew", SqlPreviewServiceEnhancementsKt.wrapperVariableName(anchor));

        SqlPreviewService service = getProject().getService(SqlPreviewService.class);
        MapperAnnotationTemplate template = SqlPreviewServiceEnhancementsKt.resolveAnnotationTemplate(
                service, anchor, SqlPreviewServiceEnhancementsKt.wrapperVariableName(anchor));
        assertNotNull("声明锚点必须能匹配到消费调用（真机实测曾在此恒为 null）", template);
        assertEquals("占位变量名来自 Mapper 形参的 @Param", "ew", template.variable());
        assertEquals("语句种类应跟随注解", XmlStatementKind.SELECT, template.statementKind());
    }

    /** 反向：wrapper 声明了但没有任何方法接收它 ⇒ 保持现状（null），不许瞎猜。 */
    public void testDeclarationAnchorWithoutConsumingCallReturnsNull() {
        myFixture.configureByText("Demo.java", """
                import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

                public class Demo {
                    public void unused() {
                        QueryWrapper<Object> lonely = new QueryWrapper<>();
                        lonely.eq("id", 1);
                    }
                }
                """.stripTrailing());
        PsiElement anchor = declarationAnchor("lonely");
        SqlPreviewService service = getProject().getService(SqlPreviewService.class);
        assertNull(
                "没有消费调用时不得命中模版",
                SqlPreviewServiceEnhancementsKt.resolveAnnotationTemplate(
                        service, anchor, SqlPreviewServiceEnhancementsKt.wrapperVariableName(anchor)));
    }

    private void configureFixture() {
        myFixture.configureByText("Demo.java", """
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
                    @Select("select c1, c2 from table1 t1 ${ew.customSqlSegment}")
                    List<Object> query(@Param("ew") QueryWrapper<Object> qw);
                }
                """.stripTrailing());
    }

    /** 找到变量声明里的那个标识符（真机里的预览锚点就是它）。 */
    private PsiElement declarationAnchor(String name) {
        return PsiTreeUtil.findChildrenOfType(myFixture.getFile(), PsiIdentifier.class).stream()
                .filter(it -> name.equals(it.getText()) && it.getParent() instanceof PsiVariable)
                .findFirst()
                .orElseThrow(() -> new AssertionError("未找到变量声明标识符 " + name));
    }
}
