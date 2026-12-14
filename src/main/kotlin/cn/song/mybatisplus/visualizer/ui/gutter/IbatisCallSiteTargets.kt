package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import com.intellij.openapi.diagnostic.Logger
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import java.util.ArrayDeque

/**
 * T-CallSitePreview 的**判据层**：G2 元素门（[candidateCall]）+ G4 体内扫描（[scanStatements]）。
 *
 * 纯 PSI 逻辑——不读设置、不碰缓存、不产出 marker，因此可单测（`IbatisCallSiteTargetsTest`）。
 * 装配（开关、三态、三层缓存、图标与点击）在
 * `IbatisCallSitePreviewLineMarkerProvider` 里，本对象不依赖它。
 *
 * ## 为什么不需要识别实体类 / 注解（计划 §5.1）
 *
 * 用户否定的是**类型识别**（无注解、命名不可靠），但「调用处能不能预览 SQL」真正需要的不是
 * 「这个类是不是实体」，而是「这个调用最终能不能落到一条可预览的语句」。所以判据改成行为判定：
 * 解析被调方法，看它体内有没有 `入口方法("语句id", …)`。于是 `R2954Entity`、`LocalEntity`、
 * `BusiEntity` 或任何别的类名一视同仁，**不需要注解、不需要命名规律、不需要实体类概念**；
 * 反过来的负例也成立：名字叫 `XxxEntity` 但体内没有 DAO 调用的类不会误出图标（计划 §七 N3/N4 成对钉住）。
 *
 * ## 成本（计划 §5.2 G2/G4、§5.4）
 *
 * - [candidateCall]：**O(1)、零 resolve、零遍历**——只走 `identifier → referenceExpression →
 *   methodCallExpression` 三跳父链 + 一次集合查表，可放在逐元素面（`getLineMarkerInfo`）而不破坏
 *   「热路径零 resolve」红线（`IbatisGutterHotPathTest` 的禁用词表照旧成立）。
 * - [scanStatements]：一次**有预算**的子树遍历（PSI 元素上限 [MAX_BODY_ELEMENTS]，含 token/空白，
 *   口径与 `ActualSqlPsiResolver` 的 `visited` 同源，故偏保守）；收集满 8 条语句即收工，
 *   不做索引查询、不做 resolve。L2 的 `CachedValuesManager` 缓存是调用方的事，不在本层。
 *
 * ## 边界：深度只 1 层，不递归
 *
 * 本层只看**被调方法自己的方法体**，不跟它体内的调用再往里跳（`a() → b() → baseDao` 时，
 * `a` 里调 `b` 的那行不出图标，`b` 里的 DAO 行照旧有图标），也不看调用方文件——多层要跨文件
 * 找调用方，成本不可控且图标会沿调用链撒满（计划 §八.2、§九 D2 定案深度 = 1）。
 * 「是不是本地文件（排除 jar/库方法）」也不在本层判：那是 G3 解析门的事（计划 §5.2），
 * 本层只对拿到的 [PsiMethod] 做纯 PSI 判定。
 *
 * ## 异常
 *
 * **不 catch 任何异常**：`ProcessCanceledException` 必须上抛让本趟作废，吞掉等于把「没算完」
 * 写成「没有」（与 `IbatisJavaToXmlLineMarkerProvider.createMarkers` 同一契约）。
 */
internal object IbatisCallSiteTargets {

    /** callee 体内找到的一处语句引用。 */
    internal data class StmtRef(
        val statementId: String,
        val ownerNamespace: String?,
        val call: PsiMethodCallExpression,
    )

    /**
     * 单 callee 体的 PSI 元素预算（计划 §5.4 P4 判据）。
     *
     * 超过即放弃该 callee、返回**已收集到的那部分**（不抛异常；每方法留一条 debug 痕迹，
     * 见 [logBudgetOnce]）——「大方法里突然没图标」比「偶尔少一条候选」更难解释，所以宁可少收，
     * 也不让慢趟在巨型方法体上失控。
     */
    const val MAX_BODY_ELEMENTS: Int = 2000

    private val LOG = Logger.getInstance(IbatisCallSiteTargets::class.java)

    /**
     * T-CallSitePerf：`scanStatements` 的实际调用次数（测试/探针读数用，生产零成本）。
     *
     * 用途不是装饰：性能结论必须能证明「这趟真的只扫描了 N 次」，否则「优化了」只是体感。
     */
    internal val scanCallCount: java.util.concurrent.atomic.AtomicInteger = java.util.concurrent.atomic.AtomicInteger()

    /** 单方法体最多收集的语句条数（多语句走 `SqlSelectionDialog`，再多就是选不过来了）。 */
    private const val MAX_STATEMENTS_PER_BODY: Int = 8

    /**
     * G2 元素门：元素 → 候选调用表达式；不是候选返回 `null`（**零 resolve、零遍历**）。
     *
     * 四道判据（全部 O(1) 语法级）：
     * 1. 叶子是 [PsiIdentifier]，且是某个 [PsiReferenceExpression] 的 `referenceNameElement`
     *    ——排除限定符里的标识符（`a.b()` 里的 `a`）、变量名、类名；
     * 2. 该引用表达式**就是**某个 [PsiMethodCallExpression] 的 `methodExpression`；
     * 3. **必须有限定符**（`methodExpression.qualifierExpression != null`）：`this.x()` 算，
     *    裸 `x()` 不算——裸调用（含同类内直调）候选面暴涨且噪声大，用户形态是跨对象调用
     *    （计划 §八.3、N6）；
     * 4. 方法名 **∉** [IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS]：那些是「定义处」锚点，
     *    已被 `IbatisJavaToXmlLineMarkerProvider` 认领，这里再认领就是同一行双图标（计划 §八.5）。
     */
    fun candidateCall(element: PsiElement): PsiMethodCallExpression? {
        val identifier = element as? PsiIdentifier ?: return null
        val ref = identifier.parent as? PsiReferenceExpression ?: return null
        // 限定符里的同名标识符也挂在 PsiReferenceExpression 下，但不是 referenceNameElement
        if (ref.referenceNameElement !== identifier) return null
        val call = ref.parent as? PsiMethodCallExpression ?: return null
        // 必须是被调方法的那个引用表达式，不是实参/限定符位置的子表达式
        if (call.methodExpression !== ref) return null
        if (ref.qualifierExpression == null) return null
        val methodName = ref.referenceName
        if (methodName != null && methodName in IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS) return null
        return call
    }

    /**
     * G4 体内扫描：`method.body` 里的 `入口方法(首参 String 字面量)` 调用。
     *
     * - `body == null` → 空列表（接口 / 抽象方法在此自然淘汰，计划 §七 A6）；
     * - 判据只有两条：方法名 ∈ [IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS]，且**首参是
     *   [PsiLiteralExpression] 且 value 是 trim 后非空的 String**——首参是变量（`queryForObject(id, in)`）
     *   或非字符串字面量一律不收（id 无法静态确定）；
     * - 按 `statementId` **去重**（保留首次出现），最多 [MAX_STATEMENTS_PER_BODY] 条即收工；
     * - 预算 [MAX_BODY_ELEMENTS]：遍历到的 PSI 元素数超限即返回已收集结果；
     * - **不递归**进别的方法体；lambda / 匿名类内部仍属本方法体，照扫（不做剪枝）；
     * - `ownerNamespace` 取**体内那个 DAO 调用**所在类的限定名（[IbatisCallTargets.ownerNamespace]），
     *   **不是**调用方——裸 id 的「同 namespace 优先」排序与正缓存键都靠它（见
     *   `IbatisJavaToXmlLineMarkerProvider.createMarkers` 里的同款注释）。
     */
    fun scanStatements(method: PsiMethod): List<StmtRef> {
        scanCallCount.incrementAndGet()
        val body = method.body ?: return emptyList()
        val refs = ArrayList<StmtRef>(4)
        val seen = HashSet<String>(MAX_STATEMENTS_PER_BODY)
        val stack = ArrayDeque<PsiElement>()
        stack.addLast(body)
        var visited = 0
        var budgetExhausted = false
        while (stack.isNotEmpty()) {
            if (visited >= MAX_BODY_ELEMENTS) {
                budgetExhausted = true
                break
            }
            val element = stack.removeLast()
            visited++
            if (element is PsiMethodCallExpression) {
                val ref = stmtRefOf(element)
                if (ref != null && seen.add(ref.statementId)) {
                    refs.add(ref)
                    if (refs.size >= MAX_STATEMENTS_PER_BODY) return refs
                }
            }
            // 逆序压栈 = 出栈顺序为文档序（去重的「首次出现」才有确定含义）
            var child = element.lastChild
            while (child != null) {
                stack.addLast(child)
                child = child.prevSibling
            }
        }
        // P4（2026-12-09 收口）：预算耗尽必须**留一条痕迹**——否则「这个 callee 为什么没图标」
        // 只剩「静默返回空列表」一种解释。每方法只记一次（daemon 每趟都会重算，不去重会刷屏）。
        if (budgetExhausted) logBudgetOnce(method, visited)
        return refs
    }

    /**
     * 预算耗尽日志去重集（键＝类限定名#方法名，不持有 PSI）。
     *
     * T-PerfSweep36 券01 家族收口：应用级「项目关闭不清理」正缓存——补 [MAX_ENTRIES] 帽 +
     * 超帽整包清空（样板 = `HqlForwardedParamIndex.cache`）；internal 供帽语义定向单测
     * 预置读数（生产只增查）。
     */
    internal val budgetLoggedKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * T-PerfSweep36 券01 家族收口：[budgetLoggedKeys] 条目数上界（超过即整包清空；
     * 「类#方法」数级的量，正常工程远达不到，取值与 WrapperCache.DEFAULT_MAX_ENTRIES 对齐）。
     */
    internal const val MAX_ENTRIES = 512

    private fun logBudgetOnce(method: PsiMethod, visited: Int) {
        val key = "${method.containingClass?.qualifiedName ?: "?"}#${method.name}"
        // T-PerfSweep36 券01：超帽整包清空（家族收口，样板 = HqlForwardedParamIndex.cache）
        if (budgetLoggedKeys.size >= MAX_ENTRIES) budgetLoggedKeys.clear()
        if (!budgetLoggedKeys.add(key)) return
        LOG.debug(
            "[gutter] call-site body budget exhausted: $key visited=$visited " +
                "(MAX_BODY_ELEMENTS=$MAX_BODY_ELEMENTS) — 该 callee 的调用处不出图标",
        )
    }

    /** 单个调用表达式 → [StmtRef]；不满足「入口方法名 + 首参非空 String 字面量」返回 `null`。 */
    private fun stmtRefOf(call: PsiMethodCallExpression): StmtRef? {
        val methodName = call.methodExpression.referenceName ?: return null
        if (methodName !in IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS) return null
        val first = call.argumentList?.expressions?.firstOrNull() as? PsiLiteralExpression ?: return null
        val statementId = (first.value as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return StmtRef(statementId, IbatisCallTargets.ownerNamespace(call), call)
    }
}
