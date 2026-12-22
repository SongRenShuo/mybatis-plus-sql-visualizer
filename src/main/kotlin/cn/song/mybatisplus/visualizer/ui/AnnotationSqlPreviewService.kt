package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.context.ActualSqlPsiResolver
import cn.song.mybatisplus.visualizer.context.ModuleIdentityResolver
import cn.song.mybatisplus.visualizer.context.PreviewSourceContext
import cn.song.mybatisplus.visualizer.context.PreviewSourceOrigin
import cn.song.mybatisplus.visualizer.context.SqlPsiResolution
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.sql.DialectRegistry
import cn.song.mybatisplus.visualizer.ui.XmlEwResolver.EwResolution
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.computeReadAction
import cn.song.mybatisplus.visualizer.xml.AnnotationSqlParser
import cn.song.mybatisplus.visualizer.xml.ParamTypeInfo
import cn.song.mybatisplus.visualizer.xml.XmlParseException
import cn.song.mybatisplus.visualizer.xml.XmlScriptException
import cn.song.mybatisplus.visualizer.xml.XmlStatementKind
import com.intellij.openapi.project.Project
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiAnnotationMemberValue
import com.intellij.psi.PsiArrayInitializerMemberValue
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassObjectAccessExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiReturnStatement
import com.intellij.psi.util.PsiTreeUtil

/**
 * 注解 SQL 预览服务（T-M25-02/03）：Java Mapper 方法上的 MyBatis SQL 注解 → [PreviewResult]。
 *
 * 构建规则对齐 mybatis-3.5.19（MapperAnnotationBuilder）：
 * - 字面量注解（@Select/@Insert/@Update/@Delete）：value 元素（数组/单值）经**平台常量求值器**
 *   （computeConstantExpression：字面量/文本块/`+` 拼接/静态 final 引用）逐个求值 →
 *   `String.join(" ", values).trim()` → [AnnotationSqlParser]（script 检测与渲染）；
 * - Provider 注解（@SelectProvider 等，L1 常量折叠）：type → PsiClass、method → 同名方法或
 *   `provideSql` → return 表达式常量求值 → 同一渲染；含参数依赖/循环 → 降级提示
 *   「动态 SQL 由 Java 生成，无法静态预览」；
 * - @Param 参数名收集（@Param 值 > 实际参数名；多参数或含 @Param 时补 `param1..N`，
 *   对齐 ParamNameResolver 的 ParamMap 键）注入 mock；
 * - @Lang 非默认语言驱动 → 提示不支持预览。
 */
object AnnotationSqlPreviewService {

    /** 字面量 SQL 注解（qualifiedName 末段）。 */
    val LITERAL_ANNOTATIONS = setOf("Select", "Insert", "Update", "Delete")

    /** Provider 注解（SQL 由 Java 方法生成）。 */
    val PROVIDER_ANNOTATIONS = setOf("SelectProvider", "InsertProvider", "UpdateProvider", "DeleteProvider")

    /** 全部 SQL 注解（gutter/action 判定用）。 */
    val SQL_ANNOTATIONS = LITERAL_ANNOTATIONS + PROVIDER_ANNOTATIONS

    /** 注解是否为 MyBatis SQL 注解（按 qualifiedName 末段匹配，O(1) 语法判定）。 */
    fun isSqlAnnotation(annotation: PsiAnnotation): Boolean =
        annotation.qualifiedName?.substringAfterLast('.') in SQL_ANNOTATIONS

    /** M26-A：文件内全部 SQL 注解候选（文件级多候选——光标不在注解/Wrapper 上时回落）。 */
    fun annotationCandidates(file: com.intellij.psi.PsiFile): List<PsiAnnotation> =
        PsiTreeUtil.collectElementsOfType(file, PsiAnnotation::class.java).filter { isSqlAnnotation(it) }

    /**
     * T-M29.6：选择区内 SQL 注解候选（注解起始 offset 在选区范围内，按 offset 排序）——
     * ConvertToSqlAction 选择区候选回落复用（与 Java 选择区候选语义一致：注解开头在选择区内才计入）；
     * 纯 PSI 遍历零 resolve。
     */
    fun annotationCandidatesInRange(file: com.intellij.psi.PsiFile, start: Int, end: Int): List<PsiAnnotation> =
        annotationCandidates(file)
            .filter { it.textRange.startOffset in start until end }
            .sortedBy { it.textRange.startOffset }

    /** M26-A：注解 SQL 摘要（候选列表行文本——value 首个字符串元素，截断）。 */
    fun sqlSnippet(annotation: PsiAnnotation, maxLength: Int = 80): String {
        val value = annotation.findAttributeValue(null)
        val first = (value as? PsiArrayInitializerMemberValue)?.initializers?.firstOrNull() ?: value
        val text = (first as? com.intellij.psi.PsiLiteralExpression)?.value?.toString()?.trim().orEmpty()
        return if (text.length > maxLength) text.take(maxLength) + "…" else text
    }

    /** 预览注解 SQL（解析失败/降级场景返回带 warning 的空结果，不抛异常）。 */
    fun preview(annotation: PsiAnnotation, project: Project?, sourceContext: PreviewSourceContext? = null): PreviewResult {
        val shortName = annotation.qualifiedName?.substringAfterLast('.') ?: return nullResult()
        val context = sourceContext ?: project?.let { resolveSourceContext(annotation, it) }
        return if (shortName in PROVIDER_ANNOTATIONS) {
            previewProvider(annotation, shortName, project, context)
        } else {
            previewLiteral(annotation, shortName, project, context)
        }
    }

    internal fun resolveSourceContext(annotation: PsiAnnotation, project: Project): PreviewSourceContext {
        val shortName = annotation.qualifiedName?.substringAfterLast('.')
        val owner: com.intellij.psi.PsiElement = if (shortName in PROVIDER_ANNOTATIONS) {
            val providerClass = resolveProviderClass(annotation, project)
            val mapperMethod = PsiTreeUtil.getParentOfType(annotation, PsiMethod::class.java)
            val methodName = constantString(annotation.findDeclaredAttributeValue("method"), project, mutableListOf())
                ?: mapperMethod?.name ?: FALLBACK_METHOD_NAME
            providerClass?.findMethodsByName(methodName, false)?.firstOrNull() ?: annotation
        } else annotation
        val host = owner.containingFile
        val sqlResolution = if (host == null) SqlPsiResolution.None else runCatching {
            cn.song.mybatisplus.visualizer.util.computeReadAction<SqlPsiResolution, RuntimeException> {
                ActualSqlPsiResolver.resolve(host, owner, owner.textOffset)
            }
        }.getOrDefault(SqlPsiResolution.None)
        val moduleResolution = host?.virtualFile?.let { ModuleIdentityResolver.resolve(project, it) }
            ?: cn.song.mybatisplus.visualizer.context.ModuleIdentityResolution.None
        return PreviewSourceContext(
            project = project,
            origin = PreviewSourceOrigin.PSI,
            hostPsiFile = host,
            sqlPsiResolution = sqlResolution,
            moduleResolution = moduleResolution,
        )
    }

    // ------------------------------------------------------------------
    // 字面量注解
    // ------------------------------------------------------------------

    private fun previewLiteral(annotation: PsiAnnotation, shortName: String, project: Project?,
                               sourceContext: PreviewSourceContext?): PreviewResult {
        val warnings = mutableListOf<String>()
        checkLanguageDriver(annotation, warnings)

        val rawValue = annotation.findAttributeValue(null)
        val values = mutableListOf<String>()
        when (rawValue) {
            is PsiArrayInitializerMemberValue ->
                rawValue.initializers.forEach { values += constantString(it, project, warnings) }
            else -> values += constantString(rawValue, project, warnings)
        }
        if (values.isEmpty()) {
            return nullResult(MpSqlVisualizerBundle.message("annotation.value.notFound"))
        }
        val sql = values.joinToString(" ").trim()
        val method = PsiTreeUtil.getParentOfType(annotation, PsiMethod::class.java)
        return buildResult(sql, shortName, previewParamTypes(method), warnings, project, method, sourceContext)
    }

    // ------------------------------------------------------------------
    // Provider 注解（L1 常量折叠）
    // ------------------------------------------------------------------

    private fun previewProvider(annotation: PsiAnnotation, shortName: String, project: Project?,
                                sourceContext: PreviewSourceContext?): PreviewResult {
        val warnings = mutableListOf<String>()
        checkLanguageDriver(annotation, warnings)

        val providerClass = resolveProviderClass(annotation, project)
        val mapperMethod = PsiTreeUtil.getParentOfType(annotation, PsiMethod::class.java)
        if (providerClass == null) {
            return nullResult(MpSqlVisualizerBundle.message("annotation.provider.classNotFound"))
        }
        val methodName = constantString(annotation.findDeclaredAttributeValue("method"), project, warnings)
            ?: mapperMethod?.name
            ?: FALLBACK_METHOD_NAME
        val providerMethod = providerClass.findMethodsByName(methodName, false).firstOrNull()
        if (providerMethod == null) {
            return nullResult(MpSqlVisualizerBundle.message("annotation.provider.methodNotFound", methodName, providerClass.qualifiedName))
        }
        // return 表达式常量折叠（L1）；任一成功即用，失败/无 return → 降级提示
        val sql = providerMethod.body?.statements?.filterIsInstance<PsiReturnStatement>()
            ?.mapNotNull { it.returnValue?.let { rv -> constantExpression(rv, project) } }
            ?.firstOrNull()
        if (sql == null) {
            return nullResult(MpSqlVisualizerBundle.message("annotation.provider.notSupported"))
        }
        return buildResult(sql, shortName, previewParamTypes(mapperMethod), warnings, project, mapperMethod, sourceContext)
    }

    /** Provider type 解析：value/type 属性（PsiClassObjectAccessExpression）→ PsiClass。 */
    private fun resolveProviderClass(annotation: PsiAnnotation, project: Project?): PsiClass? {
        val value = annotation.findDeclaredAttributeValue("type") ?: annotation.findAttributeValue("value")
        val access = value as? PsiClassObjectAccessExpression ?: return null
        return (access.operand.type as? com.intellij.psi.PsiClassType)?.resolve() as? PsiClass
    }

    // ------------------------------------------------------------------
    // 共享
    // ------------------------------------------------------------------

    /** 元素常量求值：字面量/文本块/`+` 拼接/静态 final 引用；失败返回 null（含参数依赖等）。 */
    private fun constantExpression(memberValue: PsiAnnotationMemberValue?, project: Project?): String? {
        if (memberValue == null) return null
        val value = project?.let { p ->
            JavaPsiFacade.getInstance(p).constantEvaluationHelper.computeConstantExpression(memberValue)
        } ?: return null
        return value?.toString()
    }

    /** 数组元素/单值常量求值：失败记录 warning（元素缺失/非常量）。 */
    internal fun constantString(memberValue: PsiAnnotationMemberValue?, project: Project?, warnings: MutableList<String>): String {
        val result = constantExpression(memberValue, project)
        if (result == null && memberValue != null) {
            warnings += MpSqlVisualizerBundle.message("annotation.constant.failed")
        }
        return result.orEmpty()
    }

    /** @Lang 检测：方法存在 @Lang 且 value 非默认 XML 语言驱动 → 提示。 */
    private fun checkLanguageDriver(annotation: PsiAnnotation, warnings: MutableList<String>) {
        val method = PsiTreeUtil.getParentOfType(annotation, PsiMethod::class.java) ?: return
        val lang = method.annotations.firstOrNull { it.qualifiedName?.substringAfterLast('.') == "Lang" } ?: return
        val driverClass = (lang.findAttributeValue(null) as? PsiClassObjectAccessExpression)
            ?.operand?.type?.canonicalText
        if (driverClass != null && driverClass != "org.apache.ibatis.scripting.xmltags.XMLLanguageDriver") {
            warnings += MpSqlVisualizerBundle.message("annotation.lang.notSupported", driverClass)
        }
    }

    /**
     * 方法参数 mock 名（对齐 ParamNameResolver）：@Param 值优先，否则实际参数名；
     * 多参数或含 @Param 时补 `param1..N`（GENERIC_NAME_CACHE）。
     *
     * T-PT-01：同步扩为「名字 + 类型类别」对——`param1..N` 按位置继承对应参数的类型类别，
     * 供参数面板按签名挂占位提示与 mock 值分派。
     *
     * T-PC2-03 差异登记（**有意不擅改**）：本门槛 = 「多参数或含 @Param 就补 paramN」，
     * 比 XML 路径 [XmlParamTypeResolver.resolveTypes] 的「全或无（全部参数都有显式 @Param）」
     * 宽一档——注解路径现状已随 `paramNames` 供补全上下文消费（`XmlSqlCompletionContextResolver`
     * 按键序取参名），收紧会连带补全候选变化；两条路径语义分叉已记入 T-ParamContract2 计划 §八。
     */
    internal fun paramTypes(method: PsiMethod?): Map<String, ParamTypeInfo> {
        if (method == null) return emptyMap()
        val parameters = method.parameterList.parameters
        if (parameters.isEmpty()) return emptyMap()
        var hasParamAnnotation = false
        val named = parameters.map { param ->
            val paramAnno = param.annotations.firstOrNull { it.qualifiedName?.substringAfterLast('.') == "Param" }
            val name = if (paramAnno != null) {
                hasParamAnnotation = true
                paramAnno.findAttributeValue(null)?.let { (it as? com.intellij.psi.PsiLiteralExpression)?.value?.toString() }
                    ?: param.name
            } else {
                param.name
            }
            name to XmlParamTypeResolver.typeInfoOf(param.type)
        }
        val result = named.toMap().toMutableMap()
        if (parameters.size > 1 || hasParamAnnotation) {
            // param1..N 与位置参数同类别（MyBatis ParamMap 键名，类型跟随被命名参数）
            named.forEachIndexed { index, (_, info) -> result["param${index + 1}"] = info }
        }
        return result
    }

    /**
     * T-FCA-02（N-32）：**预览绑定构造**用的参数类型映射 = [paramTypes]（命名参数 + `paramN`）
     * + foreach 集合快捷别名（`list` / `collection` / `array`）。
     *
     * 别名门槛与键集由 [XmlParamTypeResolver.collectionAliasTypes] 单一实现（真引擎实测钉住，
     * 见 `xml/fidelity/RealEngineFidelityTest` 的「别名键集钉」用例）——注解路径与 XML 路径共用同一
     * 判定，避免两份门槛漂移。规则来源标注：`mybatis-3.5.19-param-name-resolver-wrap-to-map-if-collection`。
     *
     * **刻意不并入 [paramTypes]**：该函数的**键序**是补全候选来源（[XmlSqlCompletionContextResolver.resolveCommon]
     * 取 `keys` 作 `SourceSqlContext.paramNames`，被 `test` 与 `collection` 两个属性共用），并入会把集合
     * 别名灌进 `test` 候选（T-FCA-03 明确要求只影响 `collection`）。故别名走「预览绑定」这条渠道，
     * 补全候选的别名由 `XmlSqlCompletionContributor` 按属性收窄注入，两处互不污染。
     */
    internal fun previewParamTypes(method: PsiMethod?): Map<String, ParamTypeInfo> {
        val named = paramTypes(method)
        val parameters = method?.parameterList?.parameters ?: return named
        return named + XmlParamTypeResolver.collectionAliasTypes(parameters)
    }

    /** 模型 → 结果（解析异常兜底 warning；T-M25.2 静态常量引用经 project 解析注入）。
     *  T-PT-01：paramTypes 为「参数名 → 类型类别」，名字作 mock 键、类别入预览模型（占位提示/mock 分派）。
     *  R12 T-PaginationSim：[method] 非 null 且带 Page/IPage 形参 → 分页模拟后处理（LIMIT 追加 + COUNT 包裹）。 */
    private fun buildResult(
        sql: String,
        shortName: String,
        paramTypes: Map<String, ParamTypeInfo>,
        warnings: MutableList<String>,
        project: Project?,
        method: PsiMethod? = null,
        sourceContext: PreviewSourceContext? = null,
    ): PreviewResult {
        val kind = when (shortName.removeSuffix("Provider")) {
            "Select" -> XmlStatementKind.SELECT
            "Insert" -> XmlStatementKind.INSERT
            "Update" -> XmlStatementKind.UPDATE
            else -> XmlStatementKind.DELETE
        }
        return try {
            val staticValues = XmlPreviewService.resolveStaticFields(sql, project, warnings)
            // D328：MP 占位（${ew.customSqlSegment} 等）的**片段来源**——注解链此前把注解文本整条当
            // SQL 渲染，却没有任何片段可注入，`${ew.customSqlSegment}` 必然求值 null 并落成
            // `{{ew.customSqlSegment}}`（骨架即全部）。片段来自「注解所属方法 → 调用处 → wrapper 实参」，
            // 与 XML 链同一个 [XmlEwResolver]，只是入口从「namespace+id」换成「方法」。
            val ewResolution = resolveEwBindings(sql, project, method, warnings)
            val model = AnnotationSqlParser().parse(
                sql, kind, paramTypes.keys.toList(), staticValues, paramTypes, ewResolution.bindings,
            )
            val dialectDecision = sourceDecision(project, sourceContext)
            XmlPreviewService.applyPaginationShared(
                XmlPreviewService.toResult(model, warnings).copy(
                    renderedDialect = dialectDecision?.let { DialectRegistry.byName(it.dialectName) },
                    dialectDecision = dialectDecision,
                    // D328 D3：片段来源进 meta 行（失败原因已进横幅，这里只说「有没有注入」）
                    ewFragmentSource = ewResolution.resolution?.metaSummary(),
                ),
                project = project,
                pageParamName = if (XmlPreviewService.paginationSimEnabled()) {
                    MapperPageParamLocator.fromMethod(method)
                } else {
                    null
                },
                kind = kind,
                // T-PreviewPerfAdviceWiring（UI-1202-01）：注解链此前不填 perfWarnings，面板「性能建议」
                // 整行静默缺失（同一条 SQL 从 Wrapper 预览有、从这里没有）。收口到公共扩展：
                // SELECT 判定 + 方言同源（本链已把 sourceDecision 的方言写进 renderedDialect）一次完成。
            ).withPerfAdvice(project, anchor = method ?: sourceContext?.hostPsiFile, statement = null)
        } catch (e: XmlParseException) {
            nullResult(e.message ?: "SQL 解析失败。")
        } catch (e: XmlScriptException) {
            nullResult(e.message ?: "SQL 脚本解析失败。")
        }
    }

    /**
     * D328：注解链的 MP 占位片段来源（`${ew.customSqlSegment}` / `sqlSelect` / `sqlSet`）。
     *
     * 与 XML 链同一个 [XmlEwResolver]，入口换成「注解所属 `PsiMethod` → 调用处」（[XmlEwResolver.resolveForMethod]）：
     * `previewLiteral` 早就把 `method` 取到了（`:135`），直接下传，零额外 PSI。
     *
     * 三条边界（计划 §五 S2 / §八 R4）：
     *  1. `project == null`（纯文本 / Light 夹具）→ 空表，产物逐字等于接线前；
     *  2. 注解文本无 `${x.kind}` 占位 → **不进 resolver**（`@Select("select 1")` 不挂「未找到调用」）；
     *  3. 只注入本模版自己声明的片段种类（[EwResolution.FoundWithoutFragment] 注入空串），
     *     `${ew.otherProp}` 之类其余属性仍是 mock 行为，不被 `extraBindings` 压成 null。
     *
     * 失败原因由 resolver 直接写进 [warnings]（横幅唯一事实源），本函数不再二次包装——
     * 「没找到调用」「实参不可用」「wrapper 无条件」三种情形在 UI 上必须可区分（用户红线）。
     */
    private fun resolveEwBindings(
        sql: String,
        project: Project?,
        method: PsiMethod?,
        warnings: MutableList<String>,
    ): EwBindings {
        if (project == null || method == null) return EwBindings(emptyMap(), null)
        val placeholders = cn.song.mybatisplus.visualizer.xml.XmlEwExpander.placeholders(sql)
        if (placeholders.isEmpty()) return EwBindings(emptyMap(), null)
        val resolution = XmlEwResolver.resolveForMethod(method, placeholders, project, warnings)
        val bindings: Map<String, Any?> = when (resolution) {
            is EwResolution.Resolved -> resolution.fragments.mapValues { (_, fragments) ->
                cn.song.mybatisplus.visualizer.xml.MockObject(fragments)
            }
            // wrapper 无条件 = MP `getCustomSqlSegment` 的空串语义（不补 WHERE）：注入空串让占位消失，
            // 而不是留 `{{ew.customSqlSegment}}`（那是「没有来源」的形态，两者必须分开）。
            is EwResolution.FoundWithoutFragment -> mapOf(
                resolution.variable to
                    cn.song.mybatisplus.visualizer.xml.MockObject(resolution.kinds.associateWith { "" }),
            )
            is EwResolution.NotFound, is EwResolution.ArgUnavailable -> emptyMap()
        }
        return EwBindings(bindings, resolution)
    }

    /**
     * 片段绑定 + 解析结果（后者只供 meta 行；`resolution == null` = 本链没有 MP 占位）。
     */
    private data class EwBindings(
        val bindings: Map<String, Any?>,
        val resolution: EwResolution?,
    )

    private fun sourceDecision(project: Project?, context: PreviewSourceContext?):
        cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision? {
        if (project == null) return null
        return context?.let { DialectRegistry.decision(it) } ?: DialectRegistry.decision(project)
    }

    private fun nullResult(message: String? = null): PreviewResult = PreviewResult(
        sql = "",
        compactSql = "",
        unresolvedParams = emptyList(),
        paramTable = null,
        wrapperType = null,
        tableName = null,
        warning = message,
    )

    private const val FALLBACK_METHOD_NAME = "provideSql"
}
