package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.xml.EwPlaceholder
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil

/**
 * MP 占位符 Java 侧关联（T-M26-B，P-立项-03）：`${ew.customSqlSegment}` 等占位 → wrapper 实参 → SQL 片段。
 *
 * 流程（对齐 MP 运行时语义）：
 *  1. mapper 的 namespace → Java 接口类（findClass）；
 *  2. 语句 id → 接口同名方法（XML 链），或由调用方直接给出方法（注解链，D328）；
 *  3. 方法参数中定位 wrapper 参数（@Param 名 == 占位变量名，或类型为 MP Wrapper）；
 *  4. ReferencesSearch 找调用处 → 取 wrapper 实参表达式（按参数位置对应）；
 *  5. 实参走 [SqlPreviewService.previewWithoutAnnotationTemplate]（复用 Wrapper 全链路：消费语义/逻辑删除/方言）
 *     → 完整 SQL → 按片段类型提取（[XmlEwExpander]）；
 *  6. 多调用处取首个 + 提示；无调用处/类/方法 → warning（预览降级为占位求值为空提示）。
 *
 * 两个入口（D328 §四 R1/R2）：
 *  - [resolve]：`namespace + statementId` → 方法（XML 链唯一调用点 `XmlPreviewService.resolveEwPlaceholders`）；
 *  - [resolveForMethod]：**方法 → 调用处**（注解链 `AnnotationSqlPreviewService` 用，锚点就是注解所属方法，
 *    零额外 PSI 查找）。
 *  两者同体不同首段：`resolve` 是 `resolveForMethod` 的薄封装，XML 链行为逐字不变。
 *
 * 边界（文档化）：实参为跨方法传递的变量时依赖现有 WrapperLocator 追踪能力；
 * 多调用处仅展开第一处（提示其余数量）；wrapper 类型按简单名匹配（LambdaQueryWrapper/QueryWrapper/UpdateWrapper 等）。
 */
object XmlEwResolver {

    private val LOG = Logger.getInstance(XmlEwResolver::class.java)

    /**
     * 解析结果（D328 §4.2）：把「**没找到来源**」与「**找到但为空**」在类型上分开。
     *
     * 改动前 `resolve` 用 3 处裸 `return emptyMap()` 表达失败（`:97`/`:99`/`:103`），
     * 与「wrapper 无条件（合法空片段）」在 UI 上完全不可区分——用户只能看到一句含糊的
     * 「模拟参数下表达式求值为空」。本类型让失败原因能一路进横幅（用户红线：UI 不许吞失败结果）。
     */
    internal sealed interface EwResolution {

        /** 找到 wrapper 实参并抽出**至少一段**片段：变量名 → （片段类型 → 片段文本）。 */
        data class Resolved(val fragments: Map<String, Map<String, String>>) : EwResolution

        /**
         * 找到 wrapper 实参，但模版声明的片段**一段也没抽到**（wrapper 无条件）。
         *
         * 这是**合法**形态（对齐 MP `getCustomSqlSegment` 的空串语义，不补 `WHERE 1=1`）：
         * 不进横幅，只在面板 meta 行留一句可查的「wrapper 未产生此片段」。
         */
        data class FoundWithoutFragment(val variable: String, val kinds: Set<String>) : EwResolution

        /** 没找到片段来源：无 namespace / 无 Mapper 类 / 无方法 / 无 wrapper 形参 / 无调用处 / 索引未就绪。 */
        data class NotFound(val reason: String) : EwResolution

        /** 找到调用处但取不到可用实参：调用元素形态异常 / 实参缺失 / wrapper 生成 SQL 失败。 */
        data class ArgUnavailable(val reason: String) : EwResolution
    }

    /** 解析结果：变量名 → mock 属性值（customSqlSegment/sqlSelect/sqlSet 片段）。 */
    fun resolve(
        namespace: String?,
        statementId: String,
        placeholders: List<EwPlaceholder>,
        project: Project,
        warnings: MutableList<String>,
        callFinder: ((PsiMethod) -> List<PsiElement>)? = null,
    ): Map<String, Map<String, String>> {
        if (placeholders.isEmpty()) return emptyMap()
        if (namespace.isNullOrEmpty()) {
            warnings += "mapper 缺 namespace，无法关联 Java Mapper 方法展开 \${${placeholders.first().variable}...}"
            return emptyMap()
        }
        val mapperClass = JavaPsiFacade.getInstance(project)
            .findClass(namespace, GlobalSearchScope.allScope(project))
        if (mapperClass == null) {
            warnings += "找不到 Mapper 接口 $namespace，无法展开 MP 占位 \${${placeholders.first().variable}...}"
            return emptyMap()
        }
        val method = mapperClass.findMethodsByName(statementId, false).firstOrNull()
        if (method == null) {
            warnings += "Mapper 接口 $namespace 无方法 $statementId，无法展开 MP 占位"
            return emptyMap()
        }
        return when (val resolution = resolveForMethod(method, placeholders, project, warnings, callFinder)) {
            is EwResolution.Resolved -> resolution.fragments
            // 与改动前逐字等价：wrapper 无条件时仍注入一个空 MockObject（占位以 {{…}} 显式可见）
            is EwResolution.FoundWithoutFragment -> mapOf(resolution.variable to emptyMap())
            is EwResolution.NotFound, is EwResolution.ArgUnavailable -> emptyMap()
        }
    }

    /**
     * 方法 → 调用处 → wrapper 实参 → 片段（D328 新增；注解链入口）。
     *
     * 与 [resolve] 的差别只在首段：调用方**已经有** `PsiMethod`（注解所属方法），不需要
     * `findClass` + `findMethodsByName` 那两步。失败一律返回带 cause 的 [EwResolution]，
     * 并把同一句 reason 追加进 [warnings]（横幅唯一事实源）。
     *
     * @param callFinder 调用处查找（测试注入轻量查找；null = 生产 ReferencesSearch，含 dumb 降级）
     */
    internal fun resolveForMethod(
        method: PsiMethod,
        placeholders: List<EwPlaceholder>,
        project: Project,
        warnings: MutableList<String>,
        callFinder: ((PsiMethod) -> List<PsiElement>)? = null,
    ): EwResolution {
        if (placeholders.isEmpty()) return EwResolution.Resolved(emptyMap())
        // 索引未就绪与「真的没有调用处」必须分开说：前者是临时降级（稍后重试即可），
        // 后者要用户去查调用——混成一句会把人引向不存在的调用（D328 §九 D7）。
        // 判据放在**所有 PSI 解析之前**：dumb 期 `@Param` 求值（annotation.qualifiedName）本身就会抛
        // IndexNotReadyException，先判 dumb 才能保证这条分支真的可达、且分支内零索引访问。
        if (callFinder == null && DumbService.isDumb(project)) {
            LOG.info("[m2] resolve skip reason=dumb-mode stage=ew-refs elapsedMs=0 method=${method.name}")
            return notFound(
                warnings,
                "索引未就绪（dumb 模式），暂不展开 MP 占位 \${${placeholders.first().variable}...}；索引就绪后重试或点「刷新」",
            )
        }
        // 占位变量名 → wrapper 参数（@Param 名匹配优先，其次按类型）
        val wrapperParam = findWrapperParam(method, placeholders)
        if (wrapperParam == null) {
            return notFound(
                warnings,
                "方法 ${method.name} 无 Wrapper 参数（${placeholders.joinToString(", ") { it.variable }}），无法展开 MP 占位",
            )
        }
        // 「取第一处」= **文件中靠前的一处**（文档序），不是索引迭代序：`ReferencesSearch.findAll()`
        // 的顺序随索引装箱变化（实测同一夹具单独跑/联合跑取到的调用相反 ⇒ 片段随执行顺序漂移）。
        // 与 `resolveAnnotationTemplate` 的 `.sortedBy { textRange.startOffset }` 同口径。
        val calls = (callFinder?.invoke(method) ?: findCalls(method)).sortedBy { it.textRange.startOffset }
        if (calls.isEmpty()) {
            return notFound(
                warnings,
                "未找到 Mapper 方法 ${method.name} 的调用，无法展开 MP 占位（可在预览中填写覆盖值）",
            )
        }
        if (calls.size > 1) {
            warnings += "Mapper 方法 ${method.name} 有 ${calls.size} 处调用，取第一处展开"
        }
        val call = calls.first()
        // 调用元素可能是方法名标识符（生产 ReferencesSearch）或调用表达式本身（轻量查找）→ 统一取调用表达式
        val callExpression = if (call is PsiMethodCallExpression) call
        else PsiTreeUtil.getParentOfType(call, PsiMethodCallExpression::class.java)
        if (callExpression == null) {
            return argUnavailable(
                warnings,
                "Mapper 方法 ${method.name} 的调用元素不是方法调用表达式（${snippet(call.text)}），无法取 Wrapper 实参",
            )
        }
        val argIndex = method.parameterList.parameters.indexOf(wrapperParam)
        if (argIndex < 0) {
            return argUnavailable(
                warnings,
                "Wrapper 形参 ${wrapperParamName(wrapperParam)} 不在方法 ${method.name} 的签名内，无法按位置取实参",
            )
        }
        val arg = callExpression.argumentList.expressions.getOrNull(argIndex)
        if (arg == null) {
            return argUnavailable(
                warnings,
                "调用处缺少第 ${argIndex + 1} 个实参（Wrapper 形参 ${wrapperParamName(wrapperParam)}），无法展开 MP 占位",
            )
        }

        // wrapper 实参 → 完整 SQL（复用 Wrapper 预览全链路）→ 按片段类型提取
        val service = project.getService(SqlPreviewService::class.java)
        // D328 R2 递归守卫：片段生成**必须**关掉注解模版——否则 `preview(实参)` 会在 wrapper 链上
        // 命中同一个 `@Select` 模版、返回「骨架 + 已注入」，抽出来的片段形态就不再是纯 wrapper SQL。
        val sql = service.previewWithoutAnnotationTemplate(arg)?.sql
        if (sql == null) {
            return argUnavailable(
                warnings,
                "Wrapper 实参 `${snippet(arg.text)}` 无法生成 SQL（解析失败或类型不支持），无法展开 MP 占位",
            )
        }
        val variable = wrapperParamName(wrapperParam)
        val fragments = extractFragments(sql, placeholders)
        return if (fragments.isEmpty()) {
            EwResolution.FoundWithoutFragment(variable, placeholders.map { it.kind }.toSet())
        } else {
            EwResolution.Resolved(mapOf(variable to fragments))
        }
    }

    /** 失败也进横幅（reason 同时是返回值与 warnings 的唯一来源，禁止静默 `return emptyMap()`）。 */
    private fun notFound(warnings: MutableList<String>, reason: String): EwResolution.NotFound {
        warnings += reason
        return EwResolution.NotFound(reason)
    }

    private fun argUnavailable(warnings: MutableList<String>, reason: String): EwResolution.ArgUnavailable {
        warnings += reason
        return EwResolution.ArgUnavailable(reason)
    }

    /** 调用处检索（生产路径）：`ReferencesSearch` 依赖索引，只在非 dumb 时到达这里。 */
    private fun findCalls(method: PsiMethod): List<PsiElement> {
        // T-StartupReadLockFreeze S5（同族面）：`ReferencesSearch` 依赖索引，索引构建期会同步等待
        // ——预览装配线程在这里持锁等索引，撞上 EDT 的写锁升级就是冻结（计划 §三）。
        // dumb 判定在 [resolveForMethod] 里先做（要在 warning 上说清原因），这里只负责检索与计时。
        val startedMs = System.currentTimeMillis()
        val calls = ReferencesSearch.search(method).findAll().map { it.element }
        LOG.info(
            "[m2] resolve stage=ew-refs elapsedMs=${System.currentTimeMillis() - startedMs} " +
                "method=${method.name} calls=${calls.size}",
        )
        return calls
    }

    /** 失败原因文案里的实参/调用片段（长链截断，避免横幅被一行代码撑爆）。 */
    private fun snippet(text: String): String {
        val compact = text.replace(Regex("\\s+"), " ").trim()
        return if (compact.length > 80) compact.take(80) + "…" else compact
    }

    /** 按片段类型提取（同变量多个占位 → 各自片段）。 */
    private fun extractFragments(sql: String, placeholders: List<EwPlaceholder>): Map<String, String> {
        val fragments = mutableMapOf<String, String>()
        placeholders.forEach { ph ->
            val fragment = when (ph.kind) {
                "customSqlSegment" -> XmlEwExpander.extractWhere(sql)
                "sqlSelect" -> XmlEwExpander.extractSelect(sql)
                else -> XmlEwExpander.extractSet(sql)
            }
            if (fragment != null) fragments[ph.kind] = fragment
        }
        return fragments
    }

    /** 定位 wrapper 参数：@Param 名命中占位变量优先；否则类型简单名含 Wrapper。 */
    private fun findWrapperParam(method: PsiMethod, placeholders: List<EwPlaceholder>): PsiParameter? {
        val params = method.parameterList.parameters
        // 1. @Param 名匹配
        placeholders.forEach { ph ->
            params.firstOrNull { param ->
                // 2026-12-10 需求池补充：`@Param(Constants.WRAPPER)` 必须常量求值，
                // 直接取 text 会得到 "Constants.WRAPPER"，与占位变量 ew 永远对不上。
                cn.song.mybatisplus.visualizer.psi.ParamAnnotationName.of(param) == ph.variable
            }?.let { return it }
        }
        // 2. 类型简单名含 Wrapper（LambdaQueryWrapper/QueryWrapper/UpdateWrapper/AbstractWrapper 等；
        //     Light 测试等类型未解析场景 canonicalText 为短名，不要求全限定名）
        return params.firstOrNull { param ->
            param.type.canonicalText.substringAfterLast('.').contains("Wrapper")
        }
    }

    /** wrapper 参数名（@Param 值优先，用于 mock 变量名对齐占位）。 */
    fun wrapperParamName(param: PsiParameter): String =
        // 同上：`@Param(Constants.WRAPPER)` 走常量求值；求值失败才回退形参名
        cn.song.mybatisplus.visualizer.psi.ParamAnnotationName.of(param) ?: param.name
}

/**
 * 面板 meta 行的「片段来源」摘要（D328 D3）。
 *
 * 判据只回答**有没有注入**：失败（[XmlEwResolver.EwResolution.NotFound] /
 * [XmlEwResolver.EwResolution.ArgUnavailable]）的原因已经在横幅上说过一遍，meta 不重复；
 * [XmlEwResolver.EwResolution.FoundWithoutFragment] 是合法形态（wrapper 无条件），
 * 不进横幅，只在 meta 留一句可查的交代（计划 §4.2 ② 的落地位置）。
 */
internal fun XmlEwResolver.EwResolution.metaSummary(): String? = when (this) {
    is XmlEwResolver.EwResolution.Resolved ->
        cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle.message(
            "panel.meta.ewFragment.injected",
            fragments.values.sumOf { it.size },
        )
    is XmlEwResolver.EwResolution.FoundWithoutFragment ->
        cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle.message("panel.meta.ewFragment.empty")
    is XmlEwResolver.EwResolution.NotFound, is XmlEwResolver.EwResolution.ArgUnavailable -> null
}
