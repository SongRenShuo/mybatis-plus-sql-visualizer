package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate
import cn.song.mybatisplus.visualizer.ui.AnnotationSqlPreviewService
import cn.song.mybatisplus.visualizer.xml.EwPlaceholder
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander
import cn.song.mybatisplus.visualizer.xml.XmlStatementKind
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiAnnotationMemberValue
import com.intellij.psi.PsiArrayInitializerMemberValue
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiParameter

/**
 * Mapper 注解模版判定（T-MapperAnnotationWrapperTemplate / D323 判定层）。
 *
 * 输入一次「wrapper 作为实参的消费调用」，回答：被调用的 Mapper 方法是否用字面量 SQL 注解
 * 把 wrapper 片段拼进了 SQL；是则返回该注解的骨架 [MapperAnnotationTemplate]。
 *
 * 判定口径（对齐计划册 §3.2，勿擅自放宽）：
 *  1. `call.resolveMethod()` 成功，且方法所在类为接口（Mapper 形态）；失败一律返回 null，不猜。
 *  2. 方法上的 SQL 注解只认四种字面量注解（@Select / @Insert / @Update / @Delete）；
 *     Provider 注解与 `<script>` 之外的运行期拼串不做。
 *  3. 注解文本经常量求值取得；用 `XmlEwExpander.placeholders` 扫 `${x.customSqlSegment|sqlSelect|sqlSet}`。
 *  4. 占位变量名必须等于「wrapper 实参对应的形参」的 @Param 名（无 @Param 时取形参名）；
 *     不匹配（例如注解里用的是别的参数）→ 返回 null。
 *
 * **调用时机**：只在点击预览时调用（`SqlPreviewService.preview` 的 wrapper 分支）；
 * 禁止放进 gutter / 每行动画路径——单次 `resolveMethod` + 一次常量求值，大工程冷启动放大后是冻结源。
 * 本函数不做全项目扫描（不 `findClass`、不 `ReferencesSearch`），只沿已有 PSI 引用向上走。
 *
 * 契约说明：本文件由集成分支预先定义签名，判定层车道实现，接线层车道直接调用——
 * 两边并行，签名不得单方面改动（要改先回报主控）。
 */
object MapperAnnotationTemplateLocator {

    /** 字面量注解短名 → 语句类型（Provider 注解不在表内 ⇒ 天然不命中）。 */
    private val KIND_BY_ANNOTATION: Map<String, XmlStatementKind> = mapOf(
        "Select" to XmlStatementKind.SELECT,
        "Insert" to XmlStatementKind.INSERT,
        "Update" to XmlStatementKind.UPDATE,
        "Delete" to XmlStatementKind.DELETE,
    )

    /**
     * @param project     当前项目（PSI 解析用；Light 测试环境可为 null）
     * @param call        wrapper 作为实参的那次方法调用
     * @param wrapperName wrapper 变量名（同一调用多个同类型实参时用于定位；null 时取第一个 Wrapper 形参）
     * @return 命中返回模版；任何一步不成立返回 null
     */
    fun resolve(
        project: Project?,
        call: PsiMethodCallExpression,
        wrapperName: String?,
    ): MapperAnnotationTemplate? {
        // 1. 被调方法必须解析成功，且宿主为接口（Mapper 形态）；class/抽象类的同名方法一律不猜
        val method = call.resolveMethod() ?: return null
        val owner = method.containingClass ?: return null
        if (!owner.isInterface) return null

        // 2. 只认四种字面量注解；Provider 注解（运行期拼串）不在判定范围
        val (annotation, statementKind) = findLiteralSqlAnnotation(method) ?: return null

        // 3. 注解值常量求值；非常量（拼接变量/参数依赖）→ 空串 → 返回 null（不产半截模版）
        val sqlText = annotationSqlText(annotation, project ?: call.project)
        if (sqlText.isBlank()) return null

        // 4. 扫 MP 占位；无占位说明该 Mapper 方法没把 wrapper 拼进 SQL
        val placeholders = XmlEwExpander.placeholders(sqlText)
        if (placeholders.isEmpty()) return null

        // 5. 定位 wrapper 实参对应的形参，其名（@Param 优先）必须与占位变量名一致
        val wrapperParam = findWrapperParam(call, method, placeholders, wrapperName) ?: return null
        val (wrapperParamName, _) = describe(wrapperParam)
        val matched = placeholders.firstOrNull { it.variable == wrapperParamName } ?: return null

        return MapperAnnotationTemplate(
            sqlText = sqlText,
            variable = matched.variable,
            statementKind = statementKind,
            methodName = method.name,
            methodLine = methodLine(method),
        )
    }

    // ------------------------------------------------------------------
    // 注解提取
    // ------------------------------------------------------------------

    /** 方法上的字面量 SQL 注解 + 语句类型；无（或只有 Provider 注解）→ null。 */
    private fun findLiteralSqlAnnotation(method: PsiMethod): Pair<PsiAnnotation, XmlStatementKind>? {
        method.annotations.forEach { annotation ->
            val shortName = annotation.qualifiedName?.substringAfterLast('.')
            // 双重校验：AnnotationSqlPreviewService 的名单是口径来源，本地表提供映射，任一侧不认就不命中
            if (shortName == null || shortName !in AnnotationSqlPreviewService.LITERAL_ANNOTATIONS) return@forEach
            val kind = KIND_BY_ANNOTATION[shortName] ?: return@forEach
            return annotation to kind
        }
        return null
    }

    /**
     * 注解 SQL 文本：`value` 元素（数组逐个 / 单值）经与 [AnnotationSqlPreviewService] 同一口径的常量求值，
     * 再按 MyBatis `String.join(" ", values).trim()` 拼接。
     *
     * 求值口径说明：`constantString` 在「带 project」时走平台 `computeConstantExpression`（字面量/文本块/
     * `+` 拼接/静态 final 引用）；Light 夹具等 `project` 为 null 的场景，该口径退化为直接取字面量。
     */
    private fun annotationSqlText(annotation: PsiAnnotation, project: Project?): String {
        val rawValue: PsiAnnotationMemberValue? = annotation.findAttributeValue(null)
        val values = mutableListOf<String>()
        when (rawValue) {
            is PsiArrayInitializerMemberValue ->
                rawValue.initializers.forEach { values += constantString(it, project) }
            else -> values += constantString(rawValue, project)
        }
        return values.joinToString(" ").trim()
    }

    /** 与 [AnnotationSqlPreviewService.constantString] 同口径的常量求值（warning 丢弃，失败即空串）。 */
    private fun constantString(memberValue: PsiAnnotationMemberValue?, project: Project?): String =
        AnnotationSqlPreviewService.constantString(memberValue, project, mutableListOf())

    // ------------------------------------------------------------------
    // 形参定位
    // ------------------------------------------------------------------

    /**
     * wrapper 实参 → 形参（对齐 `XmlEwResolver.findWrapperParam` 的口径，方向相反：这里从调用处出发）。
     *
     * 多参调用时的定位口径（三条，按优先级）：
     *  1. **调用方指名**：`wrapperName` 非空时，按「实参文本 == 变量名」锁**位置**即可，**不校验形参名**——
     *     调用处的局部变量名与 Mapper 形参名本来就不必相同（Service 里 `qw`、Mapper 里 `@Param("ew") wrapper`
     *     是常态）。占位匹配只认形参的 @Param 名/形参名，见 [resolve] 第 4 步；
     *     实参文本对不上（内联链等）→ 退回按形参名匹配，再不行交给下面的兜底，不擅自换位置；
     *  2. **注解指名**：无名时在「形参类型简单名含 Wrapper」的候选里，优先取「实参文本与 @Param 名都等于
     *     某个占位变量名」的那个位置（这正是注解 `${x...}` 要展开的变量）；
     *  3. **兜底**：候选里 @Param 名命中任一占位者，其次第一个 Wrapper 类型形参
     *     （与 `XmlEwResolver` 的既定兜底一致）。
     *
     * 注意：候选筛选只看「位置 + 类型简单名」，不做类型全解析——Light 夹具与未索引场景 canonicalText 为短名。
     */
    private fun findWrapperParam(
        call: PsiMethodCallExpression,
        method: PsiMethod,
        placeholders: List<EwPlaceholder>,
        wrapperName: String?,
    ): PsiParameter? {
        val parameters = method.parameterList.parameters
        val arguments = call.argumentList.expressions
        val placeholderNames = placeholders.map { it.variable }.toSet()
        val described = parameters.map { describe(it) }

        if (wrapperName != null) {
            // 实参文本（调用处所见）锁位置；**不校验形参名**——局部变量名与 Mapper 形参名本来就不必相同，
            // 占位匹配在 resolve 第 4 步只认形参的 @Param 名/形参名（2026-12-10 集成实测：
            // Service 变量 `qw` + `@Param("ew") UpdateWrapper wrapper` 曾被这条误杀）
            arguments.withIndex()
                .firstOrNull { (_, argument) -> argument.text.trim() == wrapperName }
                ?.let { return parameters.getOrNull(it.index) }
            // 实参不是裸变量（内联链 / 表达式）→ 按形参名兜位置，仍对不上交给下面的兜底
            described.indexOfFirst { it.first == wrapperName }
                .takeIf { it >= 0 && it < parameters.size }
                ?.let { return parameters[it] }
        }

        val candidates = described.withIndex().filter { (_, info) -> info.second }
        if (candidates.isEmpty()) return null

        // 注解指名：实参文本与形参名双双命中占位变量
        candidates.firstOrNull { (index, info) ->
            val argumentText = arguments.getOrNull(index)?.text?.trim()
            argumentText != null && argumentText in placeholderNames && info.first in placeholderNames
        }?.let { return parameters[it.index] }

        // 兜底：@Param 名命中占位 → 第一个 Wrapper 形参
        return candidates.firstOrNull { (_, info) -> info.first in placeholderNames }
            ?.let { parameters[it.index] }
            ?: parameters[candidates.first().index]
    }

    /**
     * 形参描述：`@Param` 值优先（对齐 MyBatis ParamNameResolver / `XmlEwResolver.wrapperParamName`），
     * 其次形参名；第二项为「类型简单名含 Wrapper」（候选筛选用，不要求全限定名解析）。
     */
    private fun describe(param: PsiParameter): Pair<String, Boolean> {
        val paramAnnotation = param.annotations.firstOrNull { it.qualifiedName?.substringAfterLast('.') == "Param" }
        val literal = paramAnnotation?.findAttributeValue(null) as? PsiLiteralExpression
        val annotationName = literal?.value?.toString()?.takeIf { it.isNotEmpty() }
        val wrapperTyped = param.type.canonicalText.substringAfterLast('.').contains("Wrapper")
        return (annotationName ?: param.name) to wrapperTyped
    }

    // ------------------------------------------------------------------
    // 行号
    // ------------------------------------------------------------------

    /** 方法声明所在行（1-based）；文档不可得（未提交/无 document/离线 PSI）时返回 0。 */
    private fun methodLine(method: PsiMethod): Int {
        val file = method.containingFile ?: return 0
        val document = PsiDocumentManager.getInstance(file.project).getDocument(file) ?: return 0
        val offset = method.textRange?.startOffset ?: return 0
        if (offset < 0 || offset > document.textLength) return 0
        return document.getLineNumber(offset) + 1
    }
}
