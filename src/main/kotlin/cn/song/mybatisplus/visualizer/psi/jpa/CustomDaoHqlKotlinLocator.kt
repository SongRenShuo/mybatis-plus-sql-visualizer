package cn.song.mybatisplus.visualizer.psi.jpa

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression

/**
 * 自定义 DAO HQL 定位器——**Kotlin 承载入口**（T-DemoPreviewAnchorGuard D3）。
 *
 * ## 为什么需要它（缺口实证）
 *
 * Java 侧 [CustomDaoHqlLocator] 的入口参数是 `PsiMethodCallExpression`，
 * 判定内核还要求「首参是 String 承载式」并经 `PreviewReceiverResolver.classify(call)` 家族分派；
 * 而 `kotlin-optional.xml` 对 Kotlin 语言只注册了 [cn.song.mybatisplus.visualizer.ui.gutter.SqlGutterLineMarkerProvider]
 * （且它对 `.kt` 文件 fail-closed 直接返回 null，见 `WrapperAnchorDetector.anchorElement`）。
 * 结果：`.kt` 里 `commonDao.findByQuery(hql, ...)` 这类自定义 DAO HQL **零预览入口**——
 * Kotlin 的调用是 `KtCallExpression`，永远进不了 `PsiMethodCallExpression` 那条路径。
 *
 * ## 最小子集边界（D3 明确不做的事）
 *
 * 只做「识别 + 出图标 + 走预览」三件事，**不碰**方法参数/分页/实体类型解析：
 *  - 名字层判定与内容层判定**复用** [CustomDaoHqlLocator] 的纯文本启发（同一常量集，
 *    单一事实源），保证同一语句在 `.java` 与 `.kt` 里认领口径一致；
 *  - 只认 CUSTOM_DAO 名字启发（DAO qualifier 后缀 / 查询方法名关键字）。`getHibernateTemplate().find(...)`
 *    的 HIBERNATE_TEMPLATE 家族分派依赖 Java 类型解析，Kotlin 侧不做；
 *  - 参数按 HQL 里的 `:name` 逐个占位（[ParamSource.NONE] 口径），**不解析**调用点实参的值表达式，
 *    故 `parameters` 不携带 `valueExpr`；分页实参 → [CustomDaoHqlInfo.limit] 恒为 null
 *    （Kotlin 侧不做 `resolvePageLimit`，也不做被调方法解析）；
 *  - [CustomDaoHqlInfo.method] 恒为 null：Kotlin 的宿主是 `KtNamedFunction` 而非 `PsiMethod`，
 *    而该字段的全部消费点本就可空（见 `CustomDaoHqlInfo.method` KDoc）。
 *
 * ## 加载边界（Java-only 环境不许炸）
 *
 * 本文件静态引用 `org.jetbrains.kotlin.psi.*`，只允许被
 * [cn.song.mybatisplus.visualizer.ui.gutter.CustomDaoHqlKotlinGutterLineMarkerProvider] 引用，
 * 而后者**只**注册在 `META-INF/kotlin-optional.xml`（`org.jetbrains.kotlin` 可选依赖存在时才加载）。
 * 主 `plugin.xml` 与其余常驻类一律不得引用本对象——否则 Kotlin 插件缺席时会 `NoClassDefFoundError`。
 *
 * 线程与成本：全部方法只做 O(1)～O(局部变量个数) 的语法判定，零 resolve、零全项目扫描；
 * 仅在 gutter 快速路径（daemon 高亮 pass）与点击后的后台转换线程上调用。
 */
object CustomDaoHqlKotlinLocator {

    /**
     * 标准 JPA/Hibernate 方法排除集（与 Java 侧 `CustomDaoHqlGutterLineMarkerProvider.EXCLUDED_JPA_METHODS` 同口径）。
     *
     * 这些方法本该由 `HqlGutterLineMarkerProvider` 认领，而后者目前只注册 `language="JAVA"`——
     * 故 Kotlin 里它们现在仍然无图标；本排除项的意义是**别把双图标的地基先埋下**
     * （将来给 Hql 侧补 Kotlin 注册时不会与本文撞车）。
     */
    private val EXCLUDED_JPA_METHODS = setOf("createQuery", "createNamedQuery", "createNativeQuery")

    /** 局部变量承载的最大解引用深度（`val a = b` → `val b = "FROM X"` 这类串接的兜底上限）。 */
    private const val MAX_VARIABLE_DEPTH = 3

    /**
     * 从锚点定位自定义 DAO HQL 调用（与 [CustomDaoHqlLocator.locate] 对称的 Kotlin 入口）。
     *
     * @param anchor gutter 锚点 **leaf**（方法名标识符，`parent` 为 [KtNameReferenceExpression]）
     * @return 认领时的 [CustomDaoHqlInfo]；未认领返回 null
     */
    fun locate(anchor: PsiElement): CustomDaoHqlInfo? {
        val call = callExpressionOf(anchor) ?: return null
        return locateFromCall(call)
    }

    /** 直接以调用表达式认领（点击处理器与测试用；不经过 leaf 归一）。 */
    fun locateCall(call: KtCallExpression): CustomDaoHqlInfo? = locateFromCall(call)

    /**
     * 锚点 leaf → 被调 [KtCallExpression]（锚点必须是**方法名**标识符，不是 qualifier）。
     *
     * 平台 LineMarker 遍历只回调 **leaf**：Kotlin 的标识符 leaf 是 `IDENTIFIER` 的 `LeafPsiElement`
     * （`node.elementType == KtTokens.IDENTIFIER`），`parent` 即 [KtNameReferenceExpression]——真机实测证据见
     * 首轮跑测的平台告警（把 marker 挂到复合节点 `REFERENCE_EXPRESSION` 上会被平台判为性能违规）。
     * `dao.findByQuery(...)` 的树形是 `KtDotQualifiedExpression(receiver=KtNameReferenceExpression(dao),
     * selector=KtCallExpression(callee=findByQuery))`，故「ref 的 parent 是 KtCallExpression 且它就是
     * calleeExpression」即精确到方法名（等价于 Java 侧 `methodExpression.referenceName == element.text`）。
     * `dao` 那个 leaf 的 ref 父节点是 `KtDotQualifiedExpression`，天然落空——同一调用只会有 1 枚图标。
     */
    fun callExpressionOf(anchor: PsiElement): KtCallExpression? {
        val ref = anchor.parent as? KtNameReferenceExpression ?: return null
        val call = ref.parent as? KtCallExpression ?: return null
        if (call.calleeExpression != ref) return null
        return call
    }

    /**
     * 从 [KtCallExpression] 提取 [CustomDaoHqlInfo]：名字启发 → HQL 文本提取 → 内容启发。
     *
     * 三步与 Java 路径同序，且**先名字后内容**（名字不命中就零正则开销，与 T-Perf-02 一致）。
     */
    private fun locateFromCall(call: KtCallExpression): CustomDaoHqlInfo? {
        val methodName = (call.calleeExpression as? KtNameReferenceExpression)?.getReferencedName() ?: return null
        if (methodName in EXCLUDED_JPA_METHODS) return null
        if (!CustomDaoHqlLocator.nameHeuristicMatches(methodName, qualifierNameOf(call))) return null
        val firstArg = call.valueArguments.firstOrNull()?.getArgumentExpression()
        val hql = hqlTextOf(firstArg) ?: return null
        if (!CustomDaoHqlLocator.hqlContentMatches(hql)) return null
        return CustomDaoHqlInfo(
            hql = hql,
            isLiteralHql = firstArg is KtStringTemplateExpression,
            entityClassName = CustomDaoHqlLocator.entityNameOf(hql),
            parameters = CustomDaoHqlLocator.namedParamNamesOf(hql)
                .map { HqlParameter(paramName = it, valueExpr = "", isPositional = false) },
            method = null,
            paramSource = ParamSource.NONE,
        )
    }

    /**
     * qualifier 名（`commonDao.findByQuery(...)` 的 `commonDao`）。
     *
     * 只认「本调用是该 qualified expression 的 selector」的形态；receiver 若是复合表达式
     * （`this.commonDao.findByQuery(...)`），取源码文本的末段——名字启发只做后缀匹配，够用。
     */
    private fun qualifierNameOf(call: KtCallExpression): String? {
        val qualified = call.parent as? KtQualifiedExpression ?: return null
        if (qualified.selectorExpression != call) return null
        val receiver = qualified.receiverExpression
        (receiver as? KtNameReferenceExpression)?.let { return it.getReferencedName() }
        return receiver.text.substringAfterLast('.').takeIf { it.isNotBlank() }
    }

    /**
     * 首参 → HQL 文本（静态可求值才返回，否则 null = 不是 HQL 承载）。
     *
     * 承载形态（与 Java 侧 extractHqlString 的最小可移植子集对齐）：
     *  - 纯字面量字符串模板：`dao.findByQuery("FROM X WHERE id = :id")`；
     *  - 局部变量承载：`val hql = "FROM X"; dao.findByQuery(hql, "id", id)`（跟随同作用域初始化式）；
     *  - `+` 拼接（两端均可静态求值时）；
     *  - 括号包裹（`("FROM X")`）。
     *
     * **不做**：插值（`"FROM $table"` / `${expr}`，运行期才确定）、`StringBuilder` 聚合、
     * 方法返回值跟随——这些在 Java 侧是 T-HqlBufConcat / T-HqlHelperReturn 的能力，Kotlin 留在后续券。
     */
    private fun hqlTextOf(expression: KtExpression?, depth: Int = 0): String? {
        val expr = expression ?: return null
        if (depth > MAX_VARIABLE_DEPTH) return null
        return when (expr) {
            is KtStringTemplateExpression -> literalText(expr)
            is KtParenthesizedExpression -> hqlTextOf(expr.expression, depth + 1)
            is KtNameReferenceExpression -> hqlTextOf(localInitializer(ref = expr, depth = depth), depth + 1)
            is KtBinaryExpression -> concatenatedText(expr, depth)
            else -> null
        }
    }

    /**
     * 字面量字符串模板 → 文本值。
     *
     * 任一条目不是字面量（插值 / 转义）就整体放弃——转义序列的源码文本与运行值不等价
     * （`\n` 与换行），拿源文本当 SQL 会把 `\n` 两个字面字符带进预览。
     */
    private fun literalText(template: KtStringTemplateExpression): String? {
        val entries = template.entries
        if (entries.isEmpty()) return null
        if (entries.any { it !is KtLiteralStringTemplateEntry }) return null
        return entries.joinToString("") { it.text }.takeIf { it.isNotBlank() }
    }

    /**
     * 局部变量承载：在同 [KtNamedFunction]（无函数则整文件）里找**声明于引用之前**的同名
     * `val`/`var` 初始化式。
     *
     * 按文本偏移取「最后一个声明」，即 Kotlin 的最近遮蔽；不做类型解析（Kotlin 类型解析要 Analysis API，
     * 属 D3 明确不碰的深水区），故非 String 初始化式会在下一层 hqlTextOf 里自然落空。
     */
    private fun localInitializer(ref: KtNameReferenceExpression, depth: Int): KtExpression? {
        if (depth > MAX_VARIABLE_DEPTH) return null
        val name = ref.getReferencedName()
        if (name.isEmpty()) return null
        val scope: PsiElement = PsiTreeUtil.getParentOfType(ref, KtNamedFunction::class.java)
            ?: PsiTreeUtil.getParentOfType(ref, KtFile::class.java)
            ?: return null
        return PsiTreeUtil.collectElementsOfType(scope, KtProperty::class.java)
            .lastOrNull { it.name == name && it.initializer != null && it.textOffset < ref.textOffset }
            ?.initializer
    }

    /** `+` 拼接：两端均可静态求值时拼接，否则放弃（不猜运行期内容）。 */
    private fun concatenatedText(expr: KtBinaryExpression, depth: Int): String? {
        if (expr.operationReference.getReferencedName() != "+") return null
        val left = hqlTextOf(expr.left, depth + 1) ?: return null
        val right = hqlTextOf(expr.right, depth + 1) ?: return null
        return left + right
    }
}
