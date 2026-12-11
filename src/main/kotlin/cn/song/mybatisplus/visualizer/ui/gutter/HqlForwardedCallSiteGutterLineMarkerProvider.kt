package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.PreviewReceiverResolver
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlInfo
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import cn.song.mybatisplus.visualizer.psi.jpa.DaoQueryKind
import cn.song.mybatisplus.visualizer.psi.jpa.HqlParameter
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.util.registry.Registry
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import java.awt.event.MouseEvent
import javax.swing.Icon

/**
 * HQL 经泛型 helper 透传的**调用行**预览图标（T-HqlPassthroughPreview 券2 / 计划 D1）。
 *
 * ## 覆盖形态（用户现场这一行现在零图标）
 *
 * ```java
 * private BaseLocation getLocation(String code, ...) {
 *     String hql = "from BaseLocation where ... :code" + " and status = 'E'" + ...;
 *     return getUniqueResult(field + "[" + code + "]", hql, names, values); // ← 本 provider 锚这一行
 * }
 * private <T> T getUniqueResult(String label, String hql, String[] names, Object[] values) {
 *     List<T> matches = commonDao.findByQuery(hql, names, values);        // ← 真正的 DAO 调用（别家 provider 的事）
 * }
 * ```
 *
 * 现有静态求值链只覆盖「**同方法体内**的表达式链」（字面量 / `+` 拼接 / 局部变量 / StringBuilder /
 * 源码可见方法返回值）。HQL 值从**调用方实参**流向**被调方法形参**这个方向没有覆盖，于是
 * `commonDao.findByQuery(hql, …)` 的首参在 DAO 调用行被降级成变量名 `"hql"`、内容正则必然失败、
 * 整条链零图标（根因见计划 §三.1，逐条有代码位置）。
 *
 * ## 认领链（慢趟；每步失败即止）
 *
 * ① **零 resolve 预筛** [PreviewReceiverResolver.hasStringLikeArg]（实参里至少一个字符串形态）；
 * ② `resolveMethod()`（每个候选 1 次，慢趟允许）——**解析不到即止**：jar 内 / 动态代理形态无源码，
 *    本通道不猜（计划 §六「被调方法在 jar 里 → 0 枚」）；
 * ③ 被调方法体内找「DAO HQL 调用」：`PreviewReceiverResolver.classify` 家族不是
 *    `JDBC_TEMPLATE` / `JPA_SESSION`，且 [CustomDaoHqlLocator.nameHeuristicMatches] 命中名字启发
 *    （qualifier 名取法照 [CustomDaoHqlGutterLineMarkerProvider] 的预筛形态）。**不跑内容正则**——
 *    该调用的 HQL 是形参，正则必然失败（这正是本通道存在的原因）；
 * ④ 该 inner 调用首参 `resolve()` 到**被调方法的 PsiParameter** → 记形参下标（[HqlForwardedParamIndex]
 *    正缓存，键含被调方法指针 + 所在文件 `modificationStamp`）；
 * ⑤ 形参下标映射回**调用处实参** → [CustomDaoHqlLocator.extractHqlTextForPreview] 求值
 *    （与认领判定同一实现，禁止复制第二份提取逻辑）→ [CustomDaoHqlLocator.hqlContentMatches] 判定。
 *    实参本身又是上层形参时求值只得到变量名，内容判定不成立 ⇒ 天然不出图标（多层透传的边界，
 *    计划 D4「不递归」，本实现**只跟一层**）；
 * ⑥ 命中 → 在**调用行的方法名 leaf**（`call.methodExpression.referenceNameElement`）挂图标。
 *
 * ## 快路径零 resolve（红线）
 *
 * [getLineMarkerInfo] **一律返回 null**——本通道的全部判定都要 `resolveMethod()` + 被调方法体遍历，
 * 放进逐 leaf 回调的热路径就是性能事故（计划 §五：D1 不进快趟）。图标全部由
 * [collectSlowLineMarkers] 产出，且**逐元素认领**（见下节）。
 *
 * ## 慢趟必须逐元素认领（平台一个高亮 pass 会把本函数调用两次）
 *
 * 平台 `LineMarkersPass` 把一个文件的元素按「脏区 / 可见区」切成两份，**分别**调一次慢趟 provider：
 * `queryProviders(elements.inside(), …)`（`LineMarkersPass.java:108`）与
 * `queryProviders(elements.outside(), …)`（`:114`），两次都落到
 * `provider.collectSlowLineMarkers(…)`（`:222`）；切分本身在 `LineMarkersPass.java:104`
 * （`Divider.divideInsideAndOutsideInOneRoot`）。由此推出三条硬约束：
 *
 * 1. **每个 leaf 在一个 pass 里只出现在 `inside` / `outside` 之一** ⇒ 逐元素认领天然幂等：
 *    一个 anchor 在一个 pass 里恰 1 枚；
 * 2. **禁止「整文件扫描 + 调用级去重集」**（D327 的根因）：`HashSet<PsiFile>` 的生命周期是
 *    「一次 provider 调用」，比平台的「一个 pass 两次调用」短一级 ⇒ 两次各扫一遍全文件、
 *    同一个 anchor 各产一枚；普通 `LineMarkerInfo` 不参与 `mergeLineMarkers`
 *    （`LineMarkersPass.java:130-141`），两枚都进 gutter ⇒ 同行两枚图标；
 * 3. **禁止任何跨调用的去重状态**：平台不向 provider 暴露 `passId`，跨调用的登记要么重复
 *    （pass 边界变了），要么把图标「粘性吞掉」（下一次 pass 不产出）。幂等性只能来自
 *    「逐元素认领」这个形态本身。
 *
 * 元素门 [candidateCall] 是 O(1) 语法判定（零 resolve、零子树遍历），形态照
 * `IbatisCallSiteTargets.candidateCall`。
 *
 * ## 与既有 provider 的边界
 *
 * - **同行双图标**：若该调用本身已被 [CustomDaoHqlLocator.locate] 认领（典型
 *   `commonDao.findByQuery(buildHql(), …)` 的 T-HqlHelperReturn 形态），本 provider **让位**——
 *   两枚图标会挂在同一个方法名 leaf 上。
 * - **字面量让位门不适用**：`IbatisCallYieldGate` / `CommandNameLiteralGate` 都要求 inner 调用首参是
 *   **字面量**，而本通道的 inner 首参按定义必然是形参（④），两道门恒为假，故不调用（零成本省略）。
 * - **定义处锚点**是另一张券（D2 `HqlDefinitionSiteGutterLineMarkerProvider`），锚方法与锚行不相交。
 *
 * ## 开关
 *
 * 总闸 `showGutterIcon` + 分组 `jpaHql`（[GutterGroups]，与本通道的语义家族一致）。
 * 通道开关＝**复用 T-CallSitePreview 的设置项** [cn.song.mybatisplus.visualizer.config.PluginSettings.State.callSiteSqlPreviewEnabled]
 * （设置页「调用处也显示预览图标（上一层）」，默认 **关**，计划 D5：一个语义族一个开关，不新增设置项）。
 * 关闭时本通道零产出，行为与加入本通道前逐字节一致。
 *
 * 历史：本通道落地时（T-HqlPassthroughPreview，2026-12-09）该设置项还在 T-CallSitePreview 车道里没进
 * master，为避免跨车道改同一文件，临时走过 Registry `sqlvis.gutter.hqlCallSitePreview`；csp 合流后
 * （2026-12-10）已按 D5 切回设置项，Registry 键与登记一并下线。
 *
 * 注册见 `plugin.xml` 的 JAVA `<codeInsight.lineMarkerProvider>`（紧跟
 * `JdbcTemplateSqlGutterLineMarkerProvider` 之后）。
 */
class HqlForwardedCallSiteGutterLineMarkerProvider : LineMarkerProvider {

    /**
     * 快路径**恒 null**（性能红线）：本通道全部判定需要 `resolveMethod()` + 被调方法体遍历，
     * 不得进逐 leaf 回调的热路径。图标只在 [collectSlowLineMarkers] 产出。
     */
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? = null

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>,
    ) {
        if (elements.isEmpty()) return
        // F36 定例（GutterProviderSingleLookupGuardTest）：方法头单次取 state，总闸与组显隐共用
        val gutterState = runCatching { PluginSettings.getInstance().state }.getOrNull()
        if (gutterState != null && !gutterState.showGutterIcon) return
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return // R2 分组显隐（jpaHql 组）
        if (!enabledProvider()) return // 通道开关（Registry，待设置项落地后改读设置）

        val project = elements.first().project
        val index = project.getService(HqlForwardedParamIndex::class.java)
        // 逐元素认领（平台契约见类 KDoc「一个 pass 两次调用」）：只对 elements 里**自己这一枚** leaf
        // 认领，一个 leaf 只属于 inside / outside 之一 ⇒ 同一 anchor 每 pass 恰 1 枚。
        // 反例（D327）：整文件扫描 + 调用级 scannedFiles 会让两次调用各产一枚。
        for (element in elements) {
            val call = candidateCall(element) ?: continue
            createMarker(call, index)?.let(result::add)
        }
    }

    /**
     * 一个调用表达式 → 一枚 marker（null＝不是本通道的调用行）。
     *
     * 判定链见类 KDoc ①~⑥；任一步失败即返回 null（保守不标：宁可漏标不重复标，与 gutter 家族既有口径一致）。
     * **不 catch 任何异常**：`ProcessCanceledException` 必须上抛让本趟作废，吞掉等于把「没算完」
     * 写成「没有」（同族教训见 `IbatisJavaToXmlLineMarkerProvider.createMarkers`）。
     */
    private fun createMarker(call: PsiMethodCallExpression, index: HqlForwardedParamIndex): LineMarkerInfo<*>? {
        val forwarded = resolveForwardedHql(call, index) ?: return null
        // 让位门：该调用本身已被 CustomDaoHql 通道认领（同一方法名 leaf 上会双图标）
        if (CustomDaoHqlLocator.locate(call) != null) return null
        // 锚点＝调用行的方法名 leaf（`oneOrThrow(` 里的 `oneOrThrow`）
        val anchor = call.methodExpression.referenceNameElement as? PsiIdentifier ?: return null
        return LineMarkerInfo(
            anchor,
            anchor.textRange,
            HQL_CALL_SITE_PREVIEW_ICON,
            { MpSqlVisualizerBundle.message("gutter.hqlCallSitePreview.tooltip") },
            HqlCallSiteNavigationHandler,
            GutterIconRenderer.Alignment.CENTER,
            { MpSqlVisualizerBundle.message("gutter.hqlCallSitePreview.accessible.name") },
        )
    }

    /**
     * 点击 → 后台转换 → 弹预览（与 [CustomDaoHqlGutterLineMarkerProvider] 同一条管道）。
     *
     * 判定在后台读动作里**重做一次**（不在锚点上缓存判定结果）：锚点 PSI 在点击时可能已随文档改动
     * 失效，重做是最省心的「判定与转换为同一份 PSI 版本」保证。
     */
    private object HqlCallSiteNavigationHandler : GutterIconNavigationHandler<PsiElement> {
        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val project: Project = elt.project
            val call = callOf(elt) ?: return
            val service = project.getService(SqlPreviewService::class.java)
            SqlPreviewService.previewAsync(project, {
                previewInfoFor(call)?.let { service.previewCustomDaoHqlInfo(it, call) }
            }) { result ->
                SqlPreviewService.showResult(project, result)
            }
        }
    }

    companion object {

        private val HQL_CALL_SITE_PREVIEW_ICON: Icon =
            IconLoader.getIcon("/icons/sqlGutter.svg", HqlForwardedCallSiteGutterLineMarkerProvider::class.java)

        /** 被调方法体文本长度护栏（字符）：超限跳过（同 `StringSqlMethodGutterLineMarkerProvider` 口径）。 */
        private const val MAX_BODY_TEXT_LENGTH = 200_000

        // ------------------------------------------------------------------
        // 成本取证缝（T-HqlPassthroughPreview 收口券，照 CustomDaoHqlLocator.path1Runs 范式）
        //
        // 生产侧纯自增计数、无行为影响；供 HqlForwardedCallSiteCostTest 断言「每候选只 resolve 一次、
        // 被调方法体只扫一次（其余趟走缓存）」——成本退化不改变行为，行为用例看不出来（LESSONS 的假绿形态）。
        // ------------------------------------------------------------------

        /** 走过 `call.resolveMethod()` 的次数（慢趟每候选 1 次，缓存命中不解）。 */
        internal val resolveCalls = java.util.concurrent.atomic.AtomicInteger(0)

        /** 真正遍历被调方法体（`collectForwardedParamIndices`）的次数；缓存命中不增。 */
        internal val calleeBodyScans = java.util.concurrent.atomic.AtomicInteger(0)

        /** 通过零 resolve 预筛（[PreviewReceiverResolver.hasStringLikeArg]）的候选调用数。 */
        internal val candidateCalls = java.util.concurrent.atomic.AtomicInteger(0)

        /** 测试缝：清零三段计数。 */
        internal fun resetCostCountersForTest() {
            resolveCalls.set(0)
            calleeBodyScans.set(0)
            candidateCalls.set(0)
        }

        /**
         * 测试缝：通道开关（生产＝读设置项 [PluginSettings.State.callSiteSqlPreviewEnabled]，默认关）。
         *
         * 与 `IbatisXmlToJavaLineMarkerProvider.requiresCallerProvider` 同形态——单测换掉再还原。
         * 设置读取失败（服务不可用）按**关**处理：调用处图标是显式开启的能力，读不到开关时不应擅自亮。
         */
        internal var enabledProvider: () -> Boolean = {
            runCatching { PluginSettings.getInstance().state.callSiteSqlPreviewEnabled }.getOrDefault(false)
        }

        /**
         * 点击期取预览信息（**独立成函数**供 handler 与门禁用例共用：只用测试内联实现的话，
         * handler 改错时用例依然绿）。
         *
         * 构造口径照计划 §4.2 第 6 条：`hql`＝调用处求值文本、`isLiteralHql`＝求值是否纯字面量、
         * `entityClassName`＝FROM 提取、`parameters`＝HQL 命名参数（值留空、非位置参数）、
         * `method`＝**被调方法**（实体/模块/方言证据上下文）、`paramSource`＝NONE（参数名/值在调用方，
         * 本通道不做 name-value 解析）、`kind`＝HQL。
         */
        internal fun previewInfoFor(call: PsiMethodCallExpression): CustomDaoHqlInfo? {
            val forwarded = resolveForwardedHql(call, indexOf(call)) ?: return null
            val hql = forwarded.hql
            return CustomDaoHqlInfo(
                hql = hql,
                isLiteralHql = forwarded.isLiteral,
                entityClassName = CustomDaoHqlLocator.entityNameOf(hql),
                parameters = CustomDaoHqlLocator.namedParamNamesOf(hql).map { HqlParameter(it, "", false) },
                method = forwarded.target,
                paramSource = ParamSource.NONE,
                kind = DaoQueryKind.HQL,
            )
        }

        /** 锚点归一：hover/click 分发来的元素可能是方法名 identifier、引用表达式或调用表达式本身。 */
        internal fun callOf(anchor: PsiElement): PsiMethodCallExpression? {
            if (anchor is PsiMethodCallExpression) return anchor
            if (anchor is PsiIdentifier) {
                val ref = anchor.parent as? PsiReferenceExpression
                val call = ref?.parent as? PsiMethodCallExpression
                if (call != null && call.methodExpression === ref && ref.referenceNameElement === anchor) return call
            }
            return PsiTreeUtil.getParentOfType(anchor, PsiMethodCallExpression::class.java, false)
        }

        /**
         * **元素门**（D327）：`elements` 里的一枚 leaf → 它自己认领的那个调用表达式；不是候选返回 null
         * （**零 resolve、零子树遍历、零字符串求值**）。
         *
         * 形态照 [IbatisCallSiteTargets.candidateCall] 的前三道判据，三条都是 O(1) 语法级：
         * 1. 叶子必须是 [PsiIdentifier]，且是某个 [PsiReferenceExpression] 的 `referenceNameElement`
         *    —— 排除限定符里的同名标识符（`a.b()` 里的 `a`）、变量名、类名、实参里的同名引用；
         * 2. 该引用表达式**就是**某个 [PsiMethodCallExpression] 的 `methodExpression`
         *    —— 排除实参 / 限定符位置的子表达式（它们同样挂在 `PsiReferenceExpression` 下）；
         * 3. 返回值与 [createMarker] 的锚点判据（`call.methodExpression.referenceNameElement`）
         *    **逐字对齐**：门放行的 leaf ⇔ createMarker 能挂的 leaf。两处必须同源，否则会出现
         *    「门吃掉合法 leaf ⇒ 图标变少」的新缺陷（计划 R-1，`candidateCall完备性` 用例钉住）。
         *
         * **不做**「实参里有字符串形态」这一道：它需要读实参表与求值，属于重判定的第一道门，
         * 留在 [resolveForwardedHql] ①（那条缝同时要记 `candidateCalls` 成本读数）。
         * **不做** qualifier / 方法名白名单那两道（iBatis 通道的语义约束，与本通道无关）：
         * 用户形态 `oneOrThrow(...)` 正是**裸调用**，加了限定符要求就会漏标。
         */
        internal fun candidateCall(element: PsiElement): PsiMethodCallExpression? {
            val identifier = element as? PsiIdentifier ?: return null
            val ref = identifier.parent as? PsiReferenceExpression ?: return null
            // 限定符里的同名标识符也挂在 PsiReferenceExpression 下，但不是 referenceNameElement
            if (ref.referenceNameElement !== identifier) return null
            val call = ref.parent as? PsiMethodCallExpression ?: return null
            // 必须是被调方法的那个引用表达式，不是实参/限定符位置的子表达式
            if (call.methodExpression !== ref) return null
            return call
        }

        /** 该调用所属工程的形参下标缓存。 */
        private fun indexOf(call: PsiMethodCallExpression): HqlForwardedParamIndex =
            call.project.getService(HqlForwardedParamIndex::class.java)

        /**
         * 认领链 ②~⑤（[createMarker] 与 [previewInfoFor] 共用，避免两条路径形态漂移）。
         *
         * @return 调用处求得的 HQL 文本 + 是否纯字面量 + 被调方法；任一条件不成立返回 null
         */
        private fun resolveForwardedHql(
            call: PsiMethodCallExpression,
            index: HqlForwardedParamIndex,
        ): ForwardedHql? {
            // ① 零 resolve 预筛：实参里至少一个字符串形态
            if (!PreviewReceiverResolver.hasStringLikeArg(call)) return null
            candidateCalls.incrementAndGet() // 成本取证缝：预筛放行数
            // ①.5（收口成本券）：**先在调用处把实参求成 HQL 文本**，一个都求不出就直接退出——
            // 把成本主项 `resolveMethod()` 从「预筛放行数」压到「实参真能求成 HQL 的调用数」。
            // 行为等价：原路径在 ⑤ 对同一批实参做同一份求值，求不出 HQL 时必然返回 null；
            // 这里只是把这次求值提前，跳过注定为空的 resolve + callee 体扫描。
            // 注意：`resolveCalls` 缝因此记的是「真正需要 resolve 的候选数」，正是要盯的成本项。
            val args = call.argumentList.expressions
            val argTexts = args.map { CustomDaoHqlLocator.extractHqlTextForPreview(it) }
            val hasHqlArg = argTexts.any { (text, _) -> CustomDaoHqlLocator.hqlContentMatches(text) }
            if (!hasHqlArg) return null
            // ② 被调方法（每个候选 1 次 resolve，慢趟允许）；解析不到＝jar/动态代理形态 → 不认领
            resolveCalls.incrementAndGet() // 成本取证缝：resolve 次数
            val target = call.resolveMethod() ?: return null
            // ③④ 被调方法体内「形参透传给 DAO HQL 调用」的形参下标（正结果缓存）
            val paramIndices = index.paramIndicesOf(target) { collectForwardedParamIndices(target) }
            if (paramIndices.isEmpty()) return null
            // ⑤ 形参下标 → 已求好的实参文本 → HQL 内容判定
            for (paramIndex in paramIndices) {
                val (text, isLiteral) = argTexts.getOrNull(paramIndex) ?: continue
                if (text == null) continue
                if (!CustomDaoHqlLocator.hqlContentMatches(text)) continue
                return ForwardedHql(text, isLiteral, target)
            }
            return null
        }

        /**
         * 被调方法体里「第几个形参被透传给了 DAO HQL 调用的首参」。
         *
         * 只跟一层（计划 D4：不递归）；空结果＝该被调方法不承载透传（[HqlForwardedParamIndex] 不缓存它）。
         */
        private fun collectForwardedParamIndices(target: PsiMethod): List<Int> {
            // 无源码体（接口 / 抽象 / jar 内）→ 本通道不认领
            val body = target.body ?: return emptyList()
            if (body.textLength > MAX_BODY_TEXT_LENGTH) return emptyList()
            calleeBodyScans.incrementAndGet() // 成本取证缝：真正扫体次数（缓存命中不进本函数）
            val params = target.parameterList.parameters
            if (params.isEmpty()) return emptyList()
            val indices = LinkedHashSet<Int>()
            for (inner in PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression::class.java)) {
                // 家族分派：JDBC 模板 / JPA Session 家族的调用归各自 provider，本通道不跟
                when (PreviewReceiverResolver.classify(inner)) {
                    PreviewReceiverResolver.Family.JDBC_TEMPLATE,
                    PreviewReceiverResolver.Family.JPA_SESSION,
                    -> continue
                    else -> Unit
                }
                val methodName = inner.methodExpression.referenceName ?: continue
                // 名字启发（与 CustomDaoHqlLocator 同一事实源）；**不跑内容正则**——该调用的 HQL 是形参
                if (!CustomDaoHqlLocator.nameHeuristicMatches(methodName, qualifierNameOf(inner))) continue
                // 首参必须是本方法的形参（局部变量 / 字面量 / 别的调用都不算「透传」）
                val firstArg = inner.argumentList.expressions.firstOrNull() as? PsiReferenceExpression ?: continue
                val resolved = runCatching { firstArg.resolve() }.getOrNull() as? PsiParameter ?: continue
                val paramIndex = params.indexOfFirst { it === resolved }
                if (paramIndex >= 0) indices.add(paramIndex)
            }
            return indices.toList()
        }

        /** qualifier 名取法照 [CustomDaoHqlGutterLineMarkerProvider] 的文本预筛（变量名 / 链式方法名）。 */
        private fun qualifierNameOf(call: PsiMethodCallExpression): String? {
            val qualifier = call.methodExpression.qualifierExpression
            return (qualifier as? PsiReferenceExpression)?.referenceName
                ?: (qualifier as? PsiMethodCallExpression)?.methodExpression?.referenceName
        }
    }

    /** 认领链产物：调用处求得的 HQL 文本 + 是否纯字面量 + 被调方法。 */
    private data class ForwardedHql(val hql: String, val isLiteral: Boolean, val target: PsiMethod)
}
