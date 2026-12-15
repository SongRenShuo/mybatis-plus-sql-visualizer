// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/ParamAnnotationName.kt 移植
package cn.song.mybatisplus.visualizer.psi;

import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiReferenceExpression;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@code @Param} 名的统一求值（FR-0050 需求池补充，2026-12-10）。
 *
 * <p>用户写法不一定是字面量：{@code @Param(Constants.WRAPPER)}（{@code Constants.WRAPPER == "ew"}）同样合法，
 * MyBatis 侧编译期就把常量展开成字符串。而 PSI 里 {@code Constants.WRAPPER} 是 {@code PsiReferenceExpression}：
 * 按 {@code PsiLiteralExpression} 取 → null（判定层旧实现会退回形参名）；按 {@code text} 取 →
 * {@code "Constants.WRAPPER"}（XML 链旧实现拿它比占位变量）。两种都会与注解 SQL 里的
 * {@code ${ew.customSqlSegment}} 对不上 ⇒ 功能静默降级、不报错。</p>
 *
 * <p>所以统一走平台常量求值（字面量 / 文本块 / {@code +} 拼接 / 静态 final 引用），与既有
 * AnnotationSqlPreviewService.constantString 同一口径。</p>
 *
 * <p>求值失败（引用不可解析、数组形态、非常量）返回 null，调用方各自回退（形参名 / 不命中）。</p>
 */
public final class ParamAnnotationName {

    private ParamAnnotationName() {
    }

    /** {@code @Param} 名；没有 @Param 或求值失败返回 null。 */
    public static @Nullable String of(@NotNull PsiParameter param) {
        PsiAnnotation annotation = annotationOf(param);
        return annotation != null ? nameFrom(annotation) : null;
    }

    /** 形参上的 {@code @Param} 注解（按短名匹配，Light/未解析场景同样可用）。 */
    public static @Nullable PsiAnnotation annotationOf(@NotNull PsiParameter param) {
        for (PsiAnnotation annotation : param.getAnnotations()) {
            String qualifiedName = annotation.getQualifiedName();
            if (qualifiedName != null) {
                int dot = qualifiedName.lastIndexOf('.');
                String shortName = dot >= 0 ? qualifiedName.substring(dot + 1) : qualifiedName;
                if (shortName.equals("Param")) return annotation;
            }
        }
        return null;
    }

    /**
     * 注解 value 的常量求值结果；不是可求值表达式时返回 null。
     *
     * <p><b>S0 实测（2026-12-10）</b>：平台 {@code computeConstantExpression} 对<b>限定引用</b>
     * （{@code LocalConstants.WRAPPER} / {@code Constants.WRAPPER}）返回 null——即便引用能 resolve 到
     * {@code public static final String WRAPPER = "ew"}。所以这里先 {@code resolve()}，拿到
     * {@link PsiField} 后对它的 <b>initializer</b> 求值；{@code resolve()} 拿不到再退回
     * 对表达式本身求值（覆盖字面量、拼接、常量变量）。</p>
     */
    public static @Nullable String nameFrom(@NotNull PsiAnnotation annotation) {
        PsiElement value = annotation.findAttributeValue(null);
        if (!(value instanceof PsiExpression expression)) return null;
        var helper = JavaPsiFacade.getInstance(expression.getProject()).getConstantEvaluationHelper();

        PsiField fieldInitializer = expression instanceof PsiReferenceExpression reference
                && reference.resolve() instanceof PsiField field ? field : null;
        if (fieldInitializer != null) {
            PsiElement initializer = fieldInitializer.getInitializer();
            if (initializer == null) return null;
            Object computed = helper.computeConstantExpression(initializer);
            return computed instanceof String s && !s.isEmpty() ? s : null;
        }
        Object computed = helper.computeConstantExpression(expression);
        return computed instanceof String s && !s.isEmpty() ? s : null;
    }
}
