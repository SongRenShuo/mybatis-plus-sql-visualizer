package cn.song.mybatisplus.visualizer.psi

import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiField
import com.intellij.psi.PsiParameter

/**
 * `@Param` 名的统一求值（FR-0050 需求池补充，2026-12-10）。
 *
 * 用户写法不一定是字面量：`@Param(Constants.WRAPPER)`（`Constants.WRAPPER == "ew"`）同样合法，
 * MyBatis 侧编译期就把常量展开成字符串。而 PSI 里 `Constants.WRAPPER` 是 `PsiReferenceExpression`：
 *  - 按 `PsiLiteralExpression` 取 → null（判定层旧实现会退回形参名）；
 *  - 按 `text` 取 → `"Constants.WRAPPER"`（XML 链旧实现拿它比占位变量）；
 * 两种都会与注解 SQL 里的 `${ew.customSqlSegment}` 对不上 ⇒ 功能静默降级、不报错。
 *
 * 所以统一走平台常量求值（字面量 / 文本块 / `+` 拼接 / 静态 final 引用），与既有
 * `AnnotationSqlPreviewService.constantString` 同一口径。
 *
 * 求值失败（引用不可解析、数组形态、非常量）返回 null，调用方各自回退（形参名 / 不命中）。
 */
object ParamAnnotationName {

    /** `@Param` 名；没有 @Param 或求值失败返回 null。 */
    fun of(param: PsiParameter): String? = annotationOf(param)?.let { nameFrom(it) }

    /** 形参上的 `@Param` 注解（按短名匹配，Light/未解析场景同样可用）。 */
    fun annotationOf(param: PsiParameter): PsiAnnotation? =
        param.annotations.firstOrNull { it.qualifiedName?.substringAfterLast('.') == "Param" }

    /**
     * 注解 value 的常量求值结果；不是可求值表达式时返回 null。
     *
     * **S0 实测（2026-12-10）**：平台 `computeConstantExpression` 对**限定引用**（`LocalConstants.WRAPPER`
     * / `Constants.WRAPPER`）返回 null——即便引用能 resolve 到 `public static final String WRAPPER = "ew"`。
     * 所以这里先 `resolve()`，拿到 `PsiField` 后对它的 **initializer** 求值；`resolve()` 拿不到再退回
     * 对表达式本身求值（覆盖字面量、拼接、常量变量）。
     */
    fun nameFrom(annotation: PsiAnnotation): String? {
        val value: PsiElement = annotation.findAttributeValue(null) ?: return null
        val expression = value as? PsiExpression ?: return null
        val helper = JavaPsiFacade.getInstance(expression.project).constantEvaluationHelper

        val fieldInitializer = (expression as? PsiReferenceExpression)
            ?.resolve()
            as? PsiField
        if (fieldInitializer != null) {
            val initializer = fieldInitializer.initializer ?: return null
            return (helper.computeConstantExpression(initializer) as? String)?.takeIf { it.isNotEmpty() }
        }
        return (helper.computeConstantExpression(expression) as? String)?.takeIf { it.isNotEmpty() }
    }
}