package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ConsumptionKind
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperConsumption
import cn.song.mybatisplus.visualizer.model.WrapperEntityOrigin
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiAssignmentExpression
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassObjectAccessExpression
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiExpressionList
import com.intellij.psi.PsiField
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiIfStatement
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiLambdaExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiMethodReferenceExpression
import com.intellij.psi.PsiNewExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.PsiParameterList
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiReturnStatement
import com.intellij.psi.PsiStatement
import com.intellij.psi.PsiType
import com.intellij.psi.PsiTypeParameter
import com.intellij.psi.PsiVariable
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import java.util.Optional
import java.util.WeakHashMap

/**
 * Wrapper 定位器（M1-02，F-01 入口）：从光标所在元素定位 Wrapper 调用链。
 *
 * 支持三种写法（对照 docs/项目介绍.md）：
 *  1. 链式：`new LambdaQueryWrapper<Entity>().eq(...).like(...)`
 *  2. 分步：`LambdaQueryWrapper<Entity> wrapper = new LambdaQueryWrapper<>(); wrapper.eq(...)`
 *  3. 混合：初始化链 + 后续分步调用
 *
 * 当前实现聚焦 Java PSI（项目示例为 Java 代码）；Kotlin 文件支持列入后续里程碑。
 */
object WrapperLocator {

    /**
     * D264 修 4：链内出现「非条件方法」时的留痕通道。
     *
     * 只在预览链路（[buildChain] 等 `private` 收集函数）里写，不进 gutter 热路径；
     * 留痕的意义是让「某个调用被判定为伪条件而剔除」这件事可被查证——
     * 计划 §二 L16 指出核心四文件原本零 Logger，本轮在此开一个口子（仅 debug）。
     */
    private val LOG = Logger.getInstance(WrapperLocator::class.java)

    /**
     * D264 修 1：跨方法展开（helper 递归 / return 裸变量 / 参数链递归）的**独立**深度上限。
     *
     * 与 [WRAPPER_SUPER_CHAIN_MAX_DEPTH]（类型父链语义，8）刻意分开：两者语义不同，
     * 复用会让类型链的调整牵制条件展开深度（计划 §六之二「低」区已点名）。
     * 量级对齐 [cn.song.mybatisplus.visualizer.psi.ExpressionEvaluator.MAX_TRACE_DEPTH] = 5。
     */
    private const val WRAPPER_CROSS_METHOD_MAX_DEPTH = 5

    /**
     * D264：链上一条调用 + 它在**锚点文件坐标系**里的逻辑位置。
     *
     * 跨方法展开出来的调用，其 `textRange` 属于 helper 文件，与调用方的赋值点偏移**不可比**——
     * 这正是 R4 实测 `[ne]`、R8 实测 `[]`（同语料只因类声明顺序不同而结果不同）的根因。
     * 因此所有排序与重新赋值分段一律用 [orderOffset]/[subOrder]（锚点文件的逻辑坐标），
     * 不用调用自身的源码偏移。
     *
     * @param orderOffset 逻辑位置：本地调用取其自身 `endOffset`，展开调用取**helper 调用点**的 `endOffset`
     * @param subOrder    同一逻辑位置内的展开顺序（helper 体内「自上而下 + 递归就地插入」的序号）
     * @param path        展开路径留痕（`调用点@offset>helper方法名/...`），仅用于排障与去重诊断
     * @param argSubstitutions D315：本次展开携带的「形参 → 调用点实参」替换表（默认空 = 本地调用，零影响）。
     *                    跨方法展开搬进来的条件调用，其列/值实参可能正是 helper 的形参
     *                    （`wrapper.notIn(column, Arrays.asList(values))`），解析期靠这张表回填调用点实参。
     */
    private class ChainCallEntry(
        val call: PsiMethodCallExpression,
        val orderOffset: Int,
        val subOrder: Int,
        val path: String,
        val argSubstitutions: Map<PsiParameter, PsiExpression> = emptyMap(),
    )

    /**
     * D316：lambda 体内的跨方法展开产物（供 [ArgResolver.resolveNestedLambda] 消费）。
     *
     * @param call         展开得到的 helper 方法体条件调用
     * @param substitutions 该调用携带的形参替换表（与 D315 同一套，helper 内的列/值形参同样能回填）
     * @param helperCall   展开入口——lambda 体内那次「把形参交给工具方法」的调用。
     *                    它不是条件：表达式体 lambda 里它会被当成链收进来，消费方按身份剔除。
     */
    internal class ExpandedFlowCall(
        val call: PsiMethodCallExpression,
        val substitutions: Map<PsiParameter, PsiExpression>,
        val helperCall: PsiMethodCallExpression,
    )

    /**
     * 从锚点元素定位并解析 Wrapper 调用链。
     *
     * @param anchor 光标所在元素（编辑器 PSI 元素）
     * @return 调用链模型；未找到 Wrapper 或类型不支持时返回 null
     */
    fun locate(anchor: PsiElement): WrapperChain? = locateWithTable(anchor)?.chain

    /**
     * 定位并同时返回实体表信息（供 converter 全链路使用）。
     *
     * 支持三类 Wrapper 来源：
     *  - 变量声明（`LambdaQueryWrapper<X> w = ...`，含分步续链）
     *  - 内联 new 表达式（`list(new MPJLambdaQueryWrapper<X>().select(...).eq(...))`，无变量）
     *  - Wrappers 静态工厂 / 服务链（`Wrappers.<X>lambdaQuery()...` / `service.lambdaQuery()...`）
     * T-M23.7：末尾追加 [locateFromChainCall] 兜底——链中/链尾（eq/list 调用处）任意位置定位。
     */
    fun locateWithTable(
        anchor: PsiElement,
        resolveVariables: Boolean = true,
        preferredConsumption: ConsumptionKind? = null,
    ): LocatedWrapper? {
        val extension = anchor.containingFile?.virtualFile?.extension
        if (extension == "kt" || extension == "kts") return null
        findWrapperVariable(anchor)?.let { return buildChain(it, resolveVariables, anchor, preferredConsumption) }
        findWrapperNewExpression(anchor)?.let { return buildChainFromNew(it, resolveVariables, anchor, preferredConsumption) }
        findWrapperFactoryCall(anchor)?.let { return buildChainFromFactory(it, resolveVariables, anchor, preferredConsumption) }
        locateFromChainCall(anchor, resolveVariables, preferredConsumption)?.let { return it }
        return null
    }

    // ------------------------------------------------------------------
    // T-M23.7：链中/链尾任意位置定位（eq/list 调用处）与选择区扫描
    // ------------------------------------------------------------------

    /**
     * 从**任意相关位置**定位 wrapper 链（用户需求：光标在 `eq` 调用处、`.list()` 调用处等
     * 链中/链尾也可触发）：
     *  1. 沿 parent 链找**最近的方法调用**（含锚点自身）；
     *  2. 沿 `methodExpression.qualifierExpression` **回溯到链首**（与工厂链收集同构）；
     *  3. 链首判定（[isChainHeadCall]）：new wrapper 构造 → [buildChainFromNew]；
     *     Wrappers 工厂/服务链 → [buildChainFromFactory]；
     *  4. 非 wrapper 链首（普通方法调用，如 `helper.applyFilter(w)`）→ null（防误伤）。
     *
     * 仅用户显式触发（快捷键/右键）时调用，无 M10 daemon 性能红线。
     */
    private fun locateFromChainCall(
        anchor: PsiElement,
        resolveVariables: Boolean,
        preferredConsumption: ConsumptionKind? = null,
    ): LocatedWrapper? {
        val call = generateSequence(anchor) { it.parent }
            .filterIsInstance<PsiMethodCallExpression>()
            .firstOrNull() ?: return null
        // 回溯到链首（qualifier 不再是方法调用为止）；sequence 至少含 call 自身，兜底自身
        val chainHead = generateSequence(call) {
            it.methodExpression.qualifierExpression as? PsiMethodCallExpression
        }.lastOrNull() ?: call
        return when {
            chainHead.methodExpression.qualifierExpression is PsiNewExpression ->
                (chainHead.methodExpression.qualifierExpression as PsiNewExpression)
                    .takeIf { detectWrapperTypeDeep(it.type) != null }
                    ?.let { buildChainFromNew(it, resolveVariables, anchor, preferredConsumption) }
            isWrapperFactoryCall(chainHead) -> buildChainFromFactory(chainHead, resolveVariables, anchor, preferredConsumption)
            else -> null
        }
    }

    /**
     * T-M23.7：调用是否为 wrapper **链首**（new wrapper 构造链首 / 工厂·服务链首）。
     * internal 供选择区扫描（[isSqlCandidate]）与 ConvertToSqlAction 复用。
     */
    internal fun isChainHeadCall(call: PsiMethodCallExpression): Boolean {
        val qualifier = call.methodExpression.qualifierExpression
        return (qualifier is PsiNewExpression && detectWrapperTypeDeep(qualifier.type) != null) ||
            isWrapperFactoryCall(call)
    }

    /** T-M23.7：链首 wrapper 类型（new 构造 → 构造类型；工厂/服务链 → 工厂类型）；非链首 null。 */
    private fun wrapperTypeOfChainHead(call: PsiMethodCallExpression): WrapperType? {
        val qualifier = call.methodExpression.qualifierExpression
        return when {
            qualifier is PsiNewExpression -> detectWrapperTypeDeep(qualifier.type)
            isWrapperFactoryCall(call) -> factoryWrapperType(call)
            else -> null
        }
    }

    /**
     * T-M23.7：调用是否为 SQL 候选——**wrapper 链首** 或 **批量操作方法调用**
     * （`getById`/`save`/`removeById`/`selectAll` 等，注册表 [BatchOperationConverter.batchOperationMethodNames]；
     * 用户实测：选择区含 `bannerService.getById(id)` 时也应进多 SQL 选择列表）。
     * T-WriteFamily（R4）：写族新增的 `delete`/`update`/`remove` 措辞与链工厂/终结点撞名，
     * 须叠加「空 Wrapper 精确形态 + MP receiver」门（[BatchOperationConverter.isBatchOperationCall]），
     * 否则 `redisTemplate.delete(null)` / `list.remove(0)` 会进候选列表。
     * internal 供选择区扫描（[sqlCandidatesInRange]）与 ConvertToSqlAction 复用。
     */
    internal fun isSqlCandidate(call: PsiMethodCallExpression): Boolean =
        isChainHeadCall(call) || BatchOperationConverter.isBatchOperationCall(call) ||
            isMpjJoinConsumerCall(call)

    /**
     * D256 M2：MPJ join 消费族方法名（`JoinMapper` / `MPJBaseService` 与自研 Service 封装的同名转发）。
     *
     * 这批名字**不进** [BatchOperationConverter] 的批量注册表——批量 SELECT 模板会拿首参
     * `XxxDTO.class` 当实体、产出 `WHERE id IN (?, ?, ...)` 的错误 SQL（M3 守卫兜底）；
     * 它们的 SQL 由 wrapper 链路径渲染，本集合只用于**锚点/候选入口**。
     * `selectJoinMaps` / `selectJoinMapsPage` 已在批量注册表且既有独立锚点契约，不在此列。
     */
    internal val mpjJoinConsumerMethodNames: Set<String> =
        setOf("selectJoinList", "selectJoinOne", "selectJoinMap", "selectJoinCount")

    /**
     * D256 M2：调用是否为 MPJ join 消费入口（锚点 / 选择区候选共用同一判定）。
     *
     * 三道门：方法名在 [mpjJoinConsumerMethodNames]、实参非空（无实参没有 SQL 可预览）、
     * receiver 属 MP Service/Mapper 家族（复用 [BatchOperationConverter.hasMpCrudReceiver]，
     * 普通类同名方法不亮）。
     */
    internal fun isMpjJoinConsumerCall(call: PsiMethodCallExpression): Boolean {
        val name = call.methodExpression.referenceName ?: return false
        if (name !in mpjJoinConsumerMethodNames) return false
        if (call.argumentList.expressions.isEmpty()) return false
        return BatchOperationConverter.hasMpCrudReceiver(call)
    }

    /**
     * T-M23.7：扫描选择区（offset 范围）内全部 SQL 候选调用（wrapper 链首 + 批量操作方法，
     * 按 offset 去重排序）——同一链的 eq/list 多处只计 1 个；批量方法（getById 等）单调用各计 1；
     * 嵌套子查询链首在实参子树内为独立链首（合理行为，文档化）。
     *
     * @param file  目标文件
     * @param start 选择区起始 offset（含）
     * @param end   选择区结束 offset（不含）
     */
    fun sqlCandidatesInRange(file: PsiFile, start: Int, end: Int): List<PsiMethodCallExpression> =
        PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
            .filter { it.textRange.startOffset in start until end && isSqlCandidate(it) }
            .distinctBy { it.textRange.startOffset }
            .sortedBy { it.textRange.startOffset }

    /**
     * T-M23.7：多 SQL 选择列表项摘要：`L{行号} {Wrapper 类型} {表名}`（wrapper 链首）/
     * `L{行号} {方法名}`（批量方法调用，如 `L18 getById`）。行号按文档行（1-based）。
     */
    fun sqlCandidateSummary(call: PsiMethodCallExpression): String {
        val line = runCatching {
            val doc = PsiDocumentManager.getInstance(call.project).getDocument(call.containingFile)
            doc?.getLineNumber(call.textRange.startOffset)?.plus(1) ?: 0
        }.getOrDefault(0)
        return if (isChainHeadCall(call)) {
            val typeName = wrapperTypeOfChainHead(call)?.name ?: "?"
            val tableName = locateWithTable(call)?.table?.tableName
            "L$line $typeName${tableName?.let { "  $it" } ?: ""}"
        } else {
            "L$line ${call.methodExpression.referenceName ?: "?"}"
        }
    }

    /**
     * T-M23.8：候选调用所在**代码行完整文本**（trim；选择弹窗第二行预览）。
     * 文档不可得时返回空串（兜底，不抛异常）。
     */
    fun sqlCandidateLineText(call: PsiMethodCallExpression): String {
        val doc = PsiDocumentManager.getInstance(call.project).getDocument(call.containingFile) ?: return ""
        val line = doc.getLineNumber(call.textRange.startOffset)
        return doc.getText(TextRange(doc.getLineStartOffset(line), doc.getLineEndOffset(line))).trim()
    }

    /**
     * T-M23.8：候选元素所在行的 `(行首, 行尾)` offset（编辑器定位跳转用——
     * 光标到行首 + 整行选中；T-M29.6 泛化支持任意 PSI 元素：Wrapper 链首/XML 语句/注解）。
     * 文档不可得时回退元素自身范围（兜底）。
     */
    fun lineOffsetsOf(element: PsiElement): Pair<Int, Int> {
        val doc = PsiDocumentManager.getInstance(element.project).getDocument(element.containingFile)
            ?: return element.textRange.startOffset to element.textRange.endOffset
        val line = doc.getLineNumber(element.textRange.startOffset)
        return doc.getLineStartOffset(line) to doc.getLineEndOffset(line)
    }

    // ------------------------------------------------------------------
    // 定位 Wrapper 变量
    // ------------------------------------------------------------------

    /**
     * 从锚点向上查找 Wrapper 类型变量。
     *
     * 查找路径：
     *  - 锚点本身/父链上的局部变量或字段（类型为 Wrapper）
     *  - 锚点在方法调用上时，其 qualifier 引用的变量
     */
    private fun findWrapperVariable(anchor: PsiElement): PsiVariable? {
        var current: PsiElement? = anchor
        while (current != null) {
            when (current) {
                is PsiLocalVariable -> if (isWrapperVariable(current)) return current
                is PsiField -> if (isWrapperVariable(current)) return current
                is PsiParameter -> if (isWrapperVariable(current)) return current
                // T-PreviewStmtTypeScope：赋值表达式右侧的 wrapper 构造/工厂链（`w = new LambdaQueryWrapper<>()`
                // 的 new 锚点、`w = Wrappers.lambdaQuery()...`）按目标变量走变量路径——buildChainFromNew /
                // buildChainFromFactory 只收集赋值表达式内部的链，会丢掉该变量后续的 .eq 语句与消费调用
                // （demo 语料 WrapperReuseRepro 重新赋值行实测：预览退化成无 WHERE 的 SELECT）。
                // LHS 不是 wrapper 变量时不命中，继续向上（不拦截普通赋值）。
                is PsiAssignmentExpression -> {
                    val target = (current.lExpression as? PsiReferenceExpression)?.resolve() as? PsiVariable
                    if (target != null && isWrapperVariable(target)) return target
                }
                // 实参位置的 wrapper 引用（`update(null, wrapper)` / `selectCount(wrapper)`，U08，T-M15-05）：
                // 直接 resolve 引用到 wrapper 变量即命中（isWrapperVariable 类型检查兜底，不会误判普通变量）
                is PsiReferenceExpression -> {
                    val resolved = current.resolve() as? PsiVariable
                    if (resolved != null && isWrapperVariable(resolved)) return resolved
                }
                is PsiMethodCallExpression -> {
                    // ① 直接 qualifier 引用：wrapper.eq(...) / wrapper.lambda()
                    val qualifier = current.methodExpression.qualifierExpression as? PsiReferenceExpression
                    val resolved = qualifier?.resolve() as? PsiVariable
                    if (resolved != null && isWrapperVariable(resolved)) return resolved
                    // ② 链式中间节点：set(...) 的 qualifier 是 eq 调用——沿 qualifier 回溯到链首
                    //    （`wrapper.lambda().eq(...).set(...)` 的 lambda()，U09-④），仅在当前表达式内，不会跨方法误命中
                    val chainHead = generateSequence(current) {
                        it.methodExpression.qualifierExpression as? PsiMethodCallExpression
                    }.lastOrNull()
                    val headQualifier = chainHead?.methodExpression?.qualifierExpression as? PsiReferenceExpression
                    val headResolved = headQualifier?.resolve() as? PsiVariable
                    if (headResolved != null && isWrapperVariable(headResolved)) return headResolved
                    // ③ 实参位置的 wrapper（`update(null, wrapper)` / `selectCount(wrapper)`，U08，T-M15-05）：
                    //    只查**直接实参**的引用（不递归嵌套调用，避免跨方法误命中；内联工厂走 findWrapperFactoryCall）
                    current.argumentList.expressions.firstNotNullOfOrNull { arg ->
                        ((arg as? PsiReferenceExpression)?.resolve() as? PsiVariable)?.takeIf { isWrapperVariable(it) }
                    }?.let { return it }
                }
            }
            current = current.parent
        }
        return null
    }

    /**
     * 变量是否为 Wrapper（含基类型降级）：类型直接是具体 Wrapper，或类型为抽象基类
     * （`Wrapper<X>` / `AbstractWrapper<X>`）但初始化表达式链首是具体 Wrapper 构造 / Wrappers 工厂。
     *
     * 降级必须限定基类型（T-M15-01 回归）：`long total = service.lambdaQuery()...count()` 的 total
     * 类型不是 Wrapper 基类，若仅按 initializer 链首判断会被误判为 wrapper 变量（链被截断、table 为 null）。
     *
     * O-8（缺陷 A）：`var` 声明（LightPlatform 下类型推断不可靠，常落 Object/未知类型）——
     * initializer 链头为 wrapper 构造/工厂 **且链上无终结消费方法** 时接受为 wrapper 变量，
     * 使 var 形态走变量路径（ReferencesSearch 消费检测天然生效：`service.remove(w)` 等不再整体丢失）。
     * 终结点黑名单守卫（[initializerIsWrapperChainWithoutTerminal]，单一来源 [chainTerminalMethodNames]）
     * 保住 T-M15-01/T-M19.5 反向语义：`var d = service.lambdaQuery()...one()` 的结果变量仍被拒绝。
     *
     * M19.5（T-M19.5-01a）起为 internal：供 [WrapperAnchorDetector] 复用（结果变量赋值形态
     * 不应抑制服务链锚点，见 20260813-1536 开发计划）。判定为 O(1) 纯语法（文本匹配 + initializer
     * 链首回溯，无 resolve），符合 M10 性能红线。
     */
    internal fun isWrapperVariable(variable: PsiVariable): Boolean {
        // T-ServiceJoinWrapperPreview（D256 M1）：自研 Wrapper 子类（声明类型不在浅层白名单）走父链识别。
        // 名字前门 + 类级缓存见 [detectWrapperTypeDeep]（gutter 热路径性能口径与 BATCH_CHAIN_COLLISION 例外同源）。
        if (detectWrapperTypeDeep(variable.type) != null) return true
        // var 声明的语法判定走 typeElement 文本（不依赖 getType() 推断成败，O(1) 纯文本）；
        // var 仅限局部变量，字段/形参不可能命中
        if ((variable as? PsiLocalVariable)?.typeElement?.text == "var") {
            return initializerIsWrapperChainWithoutTerminal(variable.initializer)
        }
        val typeName = (variable.type as? PsiClassType)?.className ?: return false
        if (typeName in wrapperBaseTypeNames) return detectWrapperTypeFromInitializer(variable.initializer) != null
        // T-ServiceJoinWrapperPreview（D256 M1 规则 4）：名字像 Wrapper（`*Wrapper`/`*Join`/`*Chain`）
        // 但父链完全接不到 MP/MPJ（内部复制改名库、依赖未索引）→ 用链方法启发兜底。
        // 只在名字前门命中后执行，普通类型零成本。
        if (looksLikeWrapperName(typeName)) return wrapperTypeFromChainMethods(variable) != null
        return false
    }

    /**
     * O-8（缺陷 A）：从 initializer 链头推断 Wrapper 类型（var 推断形态专用，仅 [buildChain] 的
     * var 分支调用，不改变非 var 声明的既有判定）。
     * 与 [detectWrapperTypeFromInitializer] 的差异：**工厂调用自身即链首**——
     * `Wrappers.<Device>query().eq(...)` 沿 qualifier 回溯的终点是 Wrappers 引用（非调用/new），
     * 原实现落 `else -> null` 恒不识别工厂链头；本实现取链上**最后一次调用**为链首候选
     * （isWrapperFactoryCall 门控，与 [findWrapperFactoryCall] 同一判定），new 构造链头同 [detectWrapperTypeFromInitializer]。
     */
    private fun wrapperTypeFromInitializerChain(init: PsiElement?): WrapperType? {
        var expr: PsiElement? = init ?: return null
        var lastCall: PsiMethodCallExpression? = null
        while (expr is PsiMethodCallExpression) {
            lastCall = expr
            expr = expr.methodExpression.qualifierExpression
        }
        return when {
            expr is PsiNewExpression -> detectWrapperTypeDeep(expr.type)
            lastCall != null && isWrapperFactoryCall(lastCall) -> factoryWrapperType(lastCall)
            else -> null
        }
    }

    /**
     * initializer 是否为「无终结消费方法」的 wrapper 构造/工厂链（O-8 缺陷 A 接受门）：
     * 链头经 [wrapperTypeFromInitializerChain] 判为 wrapper，且链上任一调用都不在
     * [chainTerminalMethodNames]（one/list/count/remove 等消费终结点）——
     * 链含终结点即为消费结果赋值（`var d = service.lambdaQuery()...one()`），不是 wrapper 变量。
     */
    private fun initializerIsWrapperChainWithoutTerminal(init: PsiElement?): Boolean {
        var expr: PsiElement? = init ?: return false
        while (expr is PsiMethodCallExpression) {
            // T-ExistsChainTerminal：带参 exists 是条件方法（非终结点），不得据此拒收 wrapper 变量
            if (expr.methodExpression.referenceName in chainTerminalMethodNames && !isExistsConditionCall(expr)) return false
            expr = expr.methodExpression.qualifierExpression
        }
        return wrapperTypeFromInitializerChain(init) != null
    }

    /** Wrapper 抽象基类型（基类型声明降级仅限这两类，见 [isWrapperVariable]）。 */
    private val wrapperBaseTypeNames: Set<String> = setOf("Wrapper", "AbstractWrapper")

    /**
     * 从初始化表达式链首推断 Wrapper 类型（基类型声明降级用）：
     * 沿 `methodExpression.qualifierExpression` 回溯到链起点，返回其 wrapper 类型。
     */
    private fun detectWrapperTypeFromInitializer(init: PsiElement?): WrapperType? {
        var expr: PsiElement? = init ?: return null
        while (expr is PsiMethodCallExpression) {
            expr = expr.methodExpression.qualifierExpression
        }
        return when (expr) {
            is PsiNewExpression -> detectWrapperTypeDeep(expr.type)
            is PsiMethodCallExpression -> factoryWrapperType(expr)
            else -> null
        }
    }

    /**
     * O-8（缺陷 A）：从 initializer 链头解析 (实体类, 类型参数类名)——var/推断形态变量声明类型
     * 无泛型实参可取。链头是 wrapper 构造（`new QueryWrapper<Device>()`）时取构造类型泛型；
     * 链头是工厂调用（`Wrappers.<Device>query()`）时取显式类型实参——链首候选为链上**最后一次调用**
     * （qualifier 回溯终点是引用，工厂调用自身即链首，同 [wrapperTypeFromInitializerChain]），
     * 解析顺位与 [buildChainFromFactory] 同源（显式类型实参 → Class 字面量实参 → 调用返回类型）。
     */
    private fun entityInfoFromInitializerChain(init: PsiElement?): Pair<PsiClass?, String?> {
        var expr: PsiElement? = init ?: return null to null
        var lastCall: PsiMethodCallExpression? = null
        while (expr is PsiMethodCallExpression) {
            lastCall = expr
            expr = expr.methodExpression.qualifierExpression
        }
        return when {
            expr is PsiNewExpression -> entityInfoFromType(expr.type)
            lastCall != null -> {
                val typeArg = lastCall.typeArguments.firstOrNull() as? PsiClassType
                val entityClass = typeArg?.resolve()?.takeIf { it !is PsiTypeParameter }
                    ?: entityClassFromFactoryArgs(lastCall)
                    ?: resolveEntityClass(lastCall.type)
                entityClass to typeArg?.className
            }
            else -> null to null
        }
    }

    /**
     * 表达式链首的最近消费调用：向上找到第一个实参列表（`PsiExpressionList`）的父方法调用。
     * 用于判断 wrapper 作为实参传给了哪个方法（`service.remove(new W()...)` 取 remove 而非更外层）。
     */
    private fun PsiElement.consumingCall(): PsiMethodCallExpression? {
        var cursor: PsiElement? = parent
        while (cursor != null) {
            when (cursor) {
                is PsiExpressionList -> return cursor.parent as? PsiMethodCallExpression
                is PsiStatement, is PsiMethod, is PsiClass -> return null
            }
            cursor = cursor.parent
        }
        return null
    }

    /**
     * 从锚点查找内联 Wrapper 构造表达式（`list(new MPJLambdaQueryWrapper<X>().eq(...))`，清单 P17）。
     *
     * 定位策略（防跨方法误命中）：
     *  - 向下扫锚点**子树**只在锚点初始位置执行一次（锚点可能是包裹调用，如 `list(new W()...)`）；
     *  - 沿祖先链只检查元素**自身**是否为 wrapper new 表达式——绝不能每层都向下扫，
     *    否则走到 PsiClass 级别会命中类内其他方法的 wrapper（回归：删除/修改被串成查询，2026-08-12）。
     */
    private fun findWrapperNewExpression(anchor: PsiElement): PsiNewExpression? {
        // T-M29-03：扫锚点子树全部 new 表达式取**首个 wrapper 构造**（原 findChildOfType 只取第一个——
        // `selectPage(new Page<>(...), new LambdaQueryWrapper<>()...)` 的 Page 先于 wrapper 时漏检）
        PsiTreeUtil.collectElementsOfType(anchor, PsiNewExpression::class.java)
            .firstOrNull { detectWrapperTypeDeep(it.type) != null }
            ?.let { return it }
        var current: PsiElement? = anchor
        while (current != null) {
            if (current is PsiNewExpression && detectWrapperTypeDeep(current.type) != null) return current
            current = current.parent
        }
        return null
    }

    /**
     * 从内联 new 表达式构建调用链（无变量声明场景）。
     *
     * 收集以该 new 表达式为链起点的所有链式调用（`new W().select(...).eq(...)`），
     * 按源码结束位置排序。
     *
     * @param anchor T-PreviewStmtTypeScope：触发预览的锚点（D-2 按它选判型依据）；null = 无锚点上下文
     * @param preferredConsumption T-PreviewStmtTypeScope D-3：强制档位（面板「预览目标」切换用）；null = 按 D-2 判
     */
    private fun buildChainFromNew(
        newExpr: PsiNewExpression,
        resolveVariables: Boolean,
        anchor: PsiElement? = null,
        preferredConsumption: ConsumptionKind? = null,
    ): LocatedWrapper? {
        // T-ServiceJoinWrapperPreview（D256 M1）：内联 new 的自研子类（`new CustomJoinWrapper<>()`）走父链识别
        val wrapperType = detectWrapperTypeDeep(newExpr.type) ?: return null
        // T-M20-03：`new MPJLambdaWrapper<>(userEntity)` 菱形 + 实体变量实参（无泛型实参，
        // entityInfoFromType 解析不到实体）时，从构造第一参表达式类型解析实体；
        // (Class) / (Class, alias) 构造（第一参 PsiClassObjectAccessExpression）不受影响
        val (entityClass, typeArgName) = entityInfoFromType(newExpr.type)
        val entityFromArg = if (entityClass == null) entityClassFromConstructorArg(newExpr) else null
        // 实参解析出的实体（T-M20-03）与类型实参解析结果一致地参与 table/chain 全链路
        val resolvedEntity = entityClass ?: entityFromArg
        // T-TS-07：兜底推断显式传本 new 表达式所属项目（多项目同开时不再受「首个打开项目」影响）
        val table: TableInfo? = resolveTableInfo(resolvedEntity, typeArgName ?: resolvedEntity?.name, newExpr.project)
        val constructorAlias = extractConstructorAlias(newExpr)

        // 宿主 = 包含该 new 表达式的最外层表达式（如 list(new W().select(...).eq(...)) 的整个调用）
        var host: PsiElement = newExpr
        var cursor: PsiElement? = newExpr.parent
        while (cursor != null) {
            if (cursor is PsiExpression) host = cursor
            cursor = cursor.parent
        }
        val wrapperCalls = PsiTreeUtil.collectElementsOfType(host, PsiMethodCallExpression::class.java)
            .filterNot { PsiTreeUtil.getParentOfType(it, PsiLambdaExpression::class.java) != null }
            .filter { call ->
                // 链首的 qualifier 是 newExpr（即以该 new 为起点的 wrapper 链）
                ArgResolver.collectCallChain(call).first().methodExpression.qualifierExpression === newExpr
            }
            .distinctBy { it.textRange.endOffset }
            .sortedBy { it.textRange.endOffset }
            .map { ArgResolver.toWrapperCall(it, table, resolvedEntity?.name, resolveVariables) }

        // 消费识别：wrapper 作为实参传给删除/计数/exists/实体更新方法（`service.remove(new W()...)` / `service.count(...)` / `service.exists(...)` / `service.update(entity, ...)`）
        // T-PreviewStmtTypeScope：先记**证据**（档位 + 方法名 + 行号 + 语句区间），再由 [decideConsumption]
        // 按锚点位置选出一条决定语句类型——旧口径「该 wrapper 任意一处被消费即改判」在「同一 wrapper
        // 多处消费」时会让判型与用户正在看的语句脱钩（真机报障：查询链预览出 UPDATE/DELETE）。
        val consumingCall = newExpr.consumingCall()
        val consumptions = mutableListOf<WrapperConsumption>()
        if (consumingCall != null) {
            consumptionOf(newExpr, consumingCall)?.let { consumptions += it }
        }
        val deciding = decideConsumption(consumptions, anchorOffsetOf(anchor), preferredConsumption)
        // T-M29-02/03：分页消费（`service.page(page, new W()...)`）——Page 实参解析为 LIMIT 子句
        // R12 T-PaginationSim：连同 searchCount 标志一并解析（D3=A）
        val pageArg = consumingCall?.let {
            if (it.methodExpression.referenceName in pageConsumerMethodNames) parsePageArg(it) else null
        }

        return LocatedWrapper(
            chain = WrapperChain(
                wrapperType, resolvedEntity?.name, wrapperCalls, constructorAlias,
                deciding?.kind == ConsumptionKind.DELETE, deciding?.kind == ConsumptionKind.COUNT,
                deciding?.kind == ConsumptionKind.EXISTS, deciding?.kind == ConsumptionKind.UPDATE_ENTITY,
                pageArg?.limit, pageArg?.searchCount ?: true,
                decidingConsumption = deciding, allConsumptions = consumptions.sortedBy { it.referenceOffset },
            ),
            table = table,
            entityFile = resolvedEntity?.containingFile,
        )
    }

    // ------------------------------------------------------------------
    // Wrappers 静态工厂链（getOne(Wrappers.<T>lambdaQuery().select(...).eq(...)) 等）
    // ------------------------------------------------------------------

    /**
     * 从锚点查找内联 Wrapper 工厂调用（`getOne(Wrappers.<T>lambdaQuery().select(...).eq(...))`）。
     *
     * `Wrappers.<T>lambdaQuery()` 是静态工厂调用，不产生 `new` 表达式、也不一定绑定 Wrapper 类型变量。
     * 定位策略同 [findWrapperNewExpression]：向下扫子树只在锚点初始位置一次，向上只检查元素自身，
     * 避免走到类级别时误命中其他方法的工厂调用。
     */
    private fun findWrapperFactoryCall(anchor: PsiElement): PsiMethodCallExpression? {
        PsiTreeUtil.collectElementsOfType(anchor, PsiMethodCallExpression::class.java)
            .firstOrNull { isWrapperFactoryCall(it) || isWrapperReturningToolCall(it) }
            ?.let { return it }
        var current: PsiElement? = anchor
        while (current != null) {
            if (current is PsiMethodCallExpression &&
                (isWrapperFactoryCall(current) || isWrapperReturningToolCall(current))
            ) {
                return current
            }
            current = current.parent
        }
        return null
    }

    /**
     * D264 修 2（R6 形态）：调用是否为「返回 Wrapper 的工具方法」——`mapper.selectList(FilterUtil.buildQuery(1))`
     * 的内联消费，工具调用本身不落变量、方法名也不在工厂名集合内，旧逻辑四顺位全落空 → 整链不可预览。
     *
     * 判定必须靠**返回类型**（不是方法名启发）：返回类型经 [detectWrapperTypeDeep] 认作 Wrapper 才算。
     * 这条只在 [findWrapperFactoryCall]（预览路径）里用，不进 [isSqlCandidate]/[isChainHeadCall]
     * 等入口判定——那四处一动就会破 `testPlainMethodChainNotMisdetected` 与候选数断言（计划 §六之二 高区）。
     */
    private fun isWrapperReturningToolCall(call: PsiMethodCallExpression): Boolean {
        if (isWrapperFactoryCall(call)) return false
        // 必须排除「链的延续」——链上条件/结构/联表/终结点方法返回的也是 Wrapper 本身，它们不是
        // 待展开的工具方法。误认的后果不是少一个条件，而是整链归零：[buildChainFromFactory] 里
        // toolCall=true → 改走 [expandWrapperToolCall] 展开该方法**体内**的链，而
        // `ChainWrappers.lambdaQueryChain(m).eq(...).one()` 的 `eq` 体内没有链 → 条件全丢。
        // D264 集成实证：锚点在 `one`/`eq` 时 [findWrapperFactoryCall] 先命中 `eq`
        // （返回 LambdaQueryChainWrapper），整条 SELECT 变无条件（CI 分片 2/3/4 红）。
        val name = call.methodExpression.referenceName ?: return false
        if (name in CONDITION_CHAIN_METHOD_NAMES) return false
        if (name in JOIN_CHAIN_METHOD_NAMES) return false
        if (name in MPJ_STRUCTURE_METHOD_NAMES) return false
        if (name in chainTerminalMethodNames) return false
        // 自研链方法（`w.statusEq(1)`）名字白名单挡不住，靠 qualifier 静态类型兜：是 Wrapper 即链延续。
        // 工具调用的 qualifier 是工具类/工具实例，不会命中。
        val qualifier = call.methodExpression.qualifierExpression
        if (qualifier != null &&
            detectWrapperTypeDeep(runCatching { qualifier.type }.getOrNull()) != null
        ) {
            return false
        }
        val returnType = runCatching { call.type }.getOrNull() ?: return false
        return detectWrapperTypeDeep(returnType) != null
    }

    /**
     * D264 修 2（R2/R5/R10 形态）：`w = FilterUtil.decorate(w, 1)` / `LambdaQueryWrapper<X> w = FilterUtil.buildQuery(1)`
     * 的工具调用展开——把工具方法体里的条件链（含 `return q` 裸变量）并进主链。
     *
     * 与 [expandFactoryCalls] 的差别只在**入口判定**：那条路要求 qualifier 为 null（裸调用），
     * 这条路接受带 qualifier 的工具调用（`FilterUtil.buildQuery(...)`），靠返回类型确认。
     * 内部完全复用同一套 return 链解析与深度/环防护。
     */
    private fun expandWrapperToolCall(call: PsiMethodCallExpression): List<PsiMethodCallExpression> {
        if (!isWrapperReturningToolCall(call)) return emptyList()
        val method = call.resolveMethod() ?: return emptyList()
        val visited = mutableSetOf<PsiMethod>()
        if (!visited.add(method)) return emptyList()
        return findFactoryReturnChain(method, 0, visited)
    }

    /**
     * 从内联工厂调用构建调用链（无变量声明场景）。
     *
     * 收集以该工厂调用为链起点的所有链式调用（`Wrappers.<T>lambdaQuery().select(...).eq(...)`、
     * `service.lambdaQuery()...one()` 服务链，T-M15-01），按源码结束位置排序；
     * 工厂调用自身（非 Wrapper 操作）不入链；链式终结点（one/list/count/update/remove 等）识别消费语义后剔除。
     *
     * @param anchor T-PreviewStmtTypeScope：触发预览的锚点（D-2 按它选判型依据）；null = 无锚点上下文
     * @param preferredConsumption T-PreviewStmtTypeScope D-3：强制档位（面板「预览目标」切换用）；null = 按 D-2 判
     */
    private fun buildChainFromFactory(
        factoryCall: PsiMethodCallExpression,
        resolveVariables: Boolean,
        anchor: PsiElement? = null,
        preferredConsumption: ConsumptionKind? = null,
    ): LocatedWrapper? {
        // D264 修 2（R6）：`mapper.selectList(FilterUtil.buildQuery(1))` —— 工厂调用实为「返回 Wrapper 的工具方法」，
        // 类型从**返回类型**取（方法名不在工厂名集合里，factoryWrapperType 会返回 null）
        val toolCall = isWrapperReturningToolCall(factoryCall)
        val wrapperType = if (toolCall) detectWrapperTypeDeep(factoryCall.type) else factoryWrapperType(factoryCall)
        wrapperType ?: return null
        // 实体类优先取显式类型实参（`Wrappers.<MerchantEntity>lambdaQuery()`），失败时用类名按命名策略兜底；
        // 服务链（`service.lambdaQuery()`，无类型实参）回退到调用表达式返回类型（LambdaQueryChainWrapper<T>），
        // 仍失败时从链内首个「首参方法引用」推断（T-M15-01）；
        // O-8（缺陷 B）第三通道：服务链 qualifier 变量的服务类型泛型实参（`DeviceService extends IService<Device>`）
        val typeArg = factoryCall.typeArguments.firstOrNull() as? PsiClassType
        // XB（M44）：xbatis 工厂实体**优先取 Class 字面量实参**（`QueryChain.of(mapper, User.class)`，
        // javap 实证签名）——stub/LightPlatform 下返回类型泛型常为未推断的类型形参 T，不可作实体
        val entityClass = when {
            wrapperType == WrapperType.XBATIS ->
                entityClassFromFactoryArgs(factoryCall)
                    ?: typeArg?.resolve()?.takeIf { it !is PsiTypeParameter }
                    ?: resolveEntityClass(factoryCall.type)
            else -> typeArg?.resolve() ?: resolveEntityClass(factoryCall.type)
                ?: entityClassFromFactoryArgs(factoryCall)
                ?: entityClassFromServiceQualifier(factoryCall)
        }
        val typeArgName = typeArg?.className
        // XB（M44）：xbatis 链实体解析——xbatis @Table 注解实体走 JpaEntityResolver
        // （@Table value / @TableField / @TableId / @Ignore 轨），MP 兼容注解实体走既有 MP EntityResolver
        var table: TableInfo? = when {
            wrapperType == WrapperType.XBATIS -> resolveTableInfoForXbatis(entityClass, typeArgName, factoryCall.project)
            else -> resolveTableInfo(entityClass, typeArgName, factoryCall.project)
        }
        if (table == null) {
            table = inferEntityFromChain(factoryCall)
        }

        // 宿主 = 包含该工厂调用的最外层表达式（如 getOne(Wrappers.<T>lambdaQuery()...) 的整个调用）
        var host: PsiElement = factoryCall
        var cursor: PsiElement? = factoryCall.parent
        while (cursor != null) {
            if (cursor is PsiExpression) host = cursor
            cursor = cursor.parent
        }
        val chainCalls = PsiTreeUtil.collectElementsOfType(host, PsiMethodCallExpression::class.java)
            .filterNot { PsiTreeUtil.getParentOfType(it, PsiLambdaExpression::class.java) != null }
            .filter { call ->
                // 链起点是工厂调用（沿 qualifier 回溯命中）；排除工厂调用自身
                call !== factoryCall && ArgResolver.collectCallChain(call).any { it === factoryCall }
            }
            .distinctBy { it.textRange.endOffset }
            .sortedBy { it.textRange.endOffset }
            // D264 修 2（R6）：工具方法返回 Wrapper 且内联消费时，链在**工具方法体内**（`return q` / `return w.eq()`），
            // 把该链展开前置——否则 `mapper.selectList(buildQuery(1))` 整条链为空
            .let { local -> if (toolCall) expandWrapperToolCall(factoryCall) + local else local }

        // 链式终结点（Q17/U07-④⑤/U11-⑤，T-M15-01）：`service.lambdaQuery()...one()` / `service.lambdaUpdate()...remove()`。
        // 终结点是链的消费方法（非 Wrapper 操作），从链中剔除并记录消费语义。
        // M19.6：wrapper.clear() 截断（MP 语义清空全部条件）——遇 clear 丢弃此前收集（与 buildChain 一致）
        val clearedCalls = mutableListOf<PsiMethodCallExpression>()
        for (call in chainCalls) {
            if (call.methodExpression.referenceName == CLEAR_METHOD) {
                clearedCalls.clear()
            } else {
                clearedCalls += call
            }
        }
        // T-ExistsChainTerminal：终结点判定排除「带参 exists」——它是条件方法而非终结点。裸工厂链直接作
        // service 实参时链内无真终结点，旧判定会选中带参 exists → 条件丢失 + 整链误包 SELECT EXISTS
        val terminal = clearedCalls.lastOrNull {
            it.methodExpression.referenceName in chainTerminalMethodNames && !isExistsConditionCall(it)
        }
        val nonTerminalCalls = if (terminal != null) clearedCalls.filterNot { it === terminal } else clearedCalls
        val terminalName = terminal?.methodExpression?.referenceName
        // XB（M44）：DeleteChain 条件链转 DELETE 语义（无 set 调用，终结点 execute 已入终结名单剔除）
        val chainDeleteConsumed = terminalName == REMOVE_TERMINAL ||
            xbatisChainFamilyOf(factoryCall) == XBATIS_DELETE_CHAIN
        val chainCountConsumed = terminalName == COUNT_TERMINAL
        val chainExistsConsumed = terminalName == EXISTS_TERMINAL
        // P1-04（M19.5）：链上 `update(entity)` 终结点（带实参）——实体字段展开 SET
        // （复用 SqlPreviewService.updateEntityConsumed 分支：实体全列 SET + 主键进 WHERE）
        val chainUpdateEntity = terminalName == UPDATE_TERMINAL &&
            terminal.argumentList.expressions.isNotEmpty()
        // T-M29-02/03：链式分页终结点（`service.lambdaQuery()...page(new Page<>(...))`）——Page 实参解析为 LIMIT
        // R12 T-PaginationSim：连同 searchCount 标志一并解析（D3=A）
        val chainPageArg = if (terminalName == PAGE_TERMINAL) parsePageArg(terminal) else null

        val wrapperCalls = nonTerminalCalls.map { ArgResolver.toWrapperCall(it, table, entityClass?.name, resolveVariables) }

        // 消费识别：wrapper 作为实参传给删除/计数/exists/实体更新方法（`service.remove(Wrappers.<T>lambdaQuery()...)` 等）
        // T-PreviewStmtTypeScope：链式终结点（`...remove()`）与实参形态（`service.remove(链)`）都先记成证据，
        // 再由 [decideConsumption] 按锚点位置推出决定语句类型的那一条。
        val consumingCall = factoryCall.consumingCall()
        val consumptions = mutableListOf<WrapperConsumption>()
        terminal?.let { t ->
            val terminalKind = when {
                chainDeleteConsumed -> ConsumptionKind.DELETE
                chainCountConsumed -> ConsumptionKind.COUNT
                chainExistsConsumed -> ConsumptionKind.EXISTS
                chainUpdateEntity -> ConsumptionKind.UPDATE_ENTITY
                terminalName == PAGE_TERMINAL -> ConsumptionKind.PAGE
                else -> null
            }
            if (terminalKind != null) {
                consumptions += consumptionEvidence(t, terminalKind, t.methodExpression.referenceName ?: "", t)
            }
        }
        // XB（M44）：DeleteChain 工厂链没有 remove 终结点，删除语义来自链类型本身——按链首位置记为证据，
        // 锚点落在链内任意位置（同一条语句）即命中。
        if (xbatisChainFamilyOf(factoryCall) == XBATIS_DELETE_CHAIN &&
            consumptions.none { it.kind == ConsumptionKind.DELETE }
        ) {
            consumptions += consumptionEvidence(factoryCall, ConsumptionKind.DELETE, XBATIS_DELETE_CHAIN, factoryCall)
        }
        consumingCall?.let { call -> consumptionOf(factoryCall, call)?.let { consumptions += it } }
        val deciding = decideConsumption(consumptions, anchorOffsetOf(anchor), preferredConsumption)
        // T-M29-02/03：分页消费（链式终结点 page / `service.page(page, Wrappers.lambdaQuery()...)` 实参形态）
        // R12 T-PaginationSim：链式终结点优先，实参形态次之；searchCount 取命中形态的解析值
        // （分页只影响 LIMIT/COUNT 包裹，不参与语句类型判型，故不走 [decideConsumption]）
        val pageArg = chainPageArg ?: consumingCall?.let {
            if (it.methodExpression.referenceName in pageConsumerMethodNames) parsePageArg(it) else null
        }
        val pageLimit = pageArg?.limit

        // O-8（缺陷 B）：字符串服务链实体解析失败标记（preview 侧显式降级，不再静默 null）——
        // 仅服务链形态（接收者非静态工厂类：Wrappers/ChainWrappers/MPJ/Db 解析为 PsiClass 排除，
        // this/无 qualifier 服务链同按服务链计），工厂形态维持既有 null 语义
        val serviceChainEntityUnresolved = table == null &&
            factoryCall.methodExpression.referenceName in serviceChainMethodNames &&
            (factoryCall.methodExpression.qualifierExpression as? PsiReferenceExpression)?.resolve() !is PsiClass

        return LocatedWrapper(
            chain = WrapperChain(
                wrapperType, table?.entityClassName ?: entityClass?.name, wrapperCalls, constructorAlias = null,
                deleteConsumed = deciding?.kind == ConsumptionKind.DELETE,
                countConsumed = deciding?.kind == ConsumptionKind.COUNT,
                existsConsumed = deciding?.kind == ConsumptionKind.EXISTS,
                updateEntityConsumed = deciding?.kind == ConsumptionKind.UPDATE_ENTITY,
                pageLimit = pageLimit,
                pageSearchCount = pageArg?.searchCount ?: true,
                decidingConsumption = deciding,
                allConsumptions = consumptions.sortedBy { it.referenceOffset },
            ),
            table = table,
            entityFile = entityClass?.containingFile,
            entityResolutionFailed = serviceChainEntityUnresolved,
        )
    }

    /**
     * O-8（缺陷 B）第三通道：服务链 qualifier 变量的服务类型泛型实参 → 实体 PsiClass。
     * `service.query()` 的 service 引用 resolve 到变量 → 其类型（`DeviceService`）→
     * 父接口/父类泛型实参（`IService<Device>`）→ 实体。真实 PSI 解析，LightPlatform 可测
     * （fixture 内声明 `interface IService<T>` 与 `interface DeviceService extends IService<Device>` 桩即可）。
     *
     * 实体取**末位**泛型实参：MP 惯例实体在末位（`IService<T>` 单参、`ServiceImpl<M, T>` 双参，
     * 首参可能是 Mapper）；类型自身已有泛型实参（`IService<Device> service` 形态）时优先。
     * PsiTypeParameter 守卫（宁可不识别不出错表），全失败返回 null 交由降级/推断链兜底。
     */
    private fun entityClassFromServiceQualifier(factoryCall: PsiMethodCallExpression): PsiClass? {
        val qualifier = factoryCall.methodExpression.qualifierExpression as? PsiReferenceExpression ?: return null
        val variable = qualifier.resolve() as? PsiVariable ?: return null
        val serviceType = variable.type as? PsiClassType ?: return null
        val serviceClass = serviceType.resolve() ?: return null
        fun lastEntityOf(type: PsiClassType): PsiClass? =
            (type.parameters.lastOrNull() as? PsiClassType)?.resolve()?.takeIf { it !is PsiTypeParameter }
        // ① 服务类型自身泛型实参（`IService<Device> service` 参数直以接口类型声明）
        lastEntityOf(serviceType)?.let { return it }
        // ② 父接口/父类泛型实参（`DeviceService extends IService<Device>`，接口 extends 与类 implements 皆扫）
        val supers = serviceClass.extendsList?.referencedTypes?.toList().orEmpty() +
            serviceClass.implementsList?.referencedTypes?.toList().orEmpty()
        return supers.firstNotNullOfOrNull { superType -> lastEntityOf(superType) }
    }

    /**
     * 服务链实体推断（T-M15-01）：`service.lambdaQuery()` 无类型实参时，从链内调用**首参**的方法引用
     * （`eq(Entity::getX, v)` / `set(Entity::getX, v)` 的列位置）推断实体与列。
     *
     * 优先 resolve 方法引用的所属类（真实 IDE 环境）；resolve 不可用时（LightPlatform 测试环境
     * 方法引用 resolve 返回 null，与既有「类型参数类名兜底」同一原则）按
     * qualifier 文本类名 + getter 反解属性列兜底。
     */
    private fun inferEntityFromChain(chainHead: PsiMethodCallExpression): TableInfo? {
        var host: PsiElement = chainHead
        var cursor: PsiElement? = chainHead.parent
        while (cursor != null) {
            if (cursor is PsiExpression) host = cursor
            cursor = cursor.parent
        }

        var resolvedClass: PsiClass? = null
        val refs = mutableListOf<Pair<String, String>>() // (类名文本, 属性名)
        PsiTreeUtil.collectElementsOfType(host, PsiMethodCallExpression::class.java)
            .asSequence()
            .filter { call -> call !== chainHead && ArgResolver.collectCallChain(call).any { it === chainHead } }
            // collectElementsOfType 为 pre-order（外层调用先于内层 qualifier 链）；
            // 链式调用各节点 textOffset 均指向链起点，须按 endOffset 恢复源码顺序（同 buildChainFromFactory）
            .sortedBy { it.textRange.endOffset }
            .forEach { call ->
                call.argumentList.expressions.forEachIndexed { index, expr ->
                    val ref = expr as? PsiMethodReferenceExpression ?: return@forEachIndexed
                    // 仅列位置：首参（eq/set/orderBy 等）+ select 的任意位置；selectAs 第二参（VO 字段）跳过
                    if (index != 0 && call.methodExpression.referenceName != "select") return@forEachIndexed
                    val property = NamingStrategy.getterToProperty(ref.referenceName ?: return@forEachIndexed)
                        ?: return@forEachIndexed
                    if (resolvedClass == null) {
                        resolvedClass = (ref.resolve() as? PsiMethod)?.containingClass
                    }
                    val qualifierName = (ref.qualifierExpression as? PsiReferenceExpression)?.referenceName
                    if (qualifierName != null) refs += qualifierName to property
                }
            }
        if (refs.isEmpty()) return null

        // resolve 优先（真实 IDE）：@TableName/@TableField 注解解析
        resolvedClass?.let { return EntityResolver().resolve(it) }

        // T-M23.10：方法引用 resolve 不可用时（LightPlatform 测试环境），按类名文本在**宿主文件**内
        // 解析 PsiClass（嵌套 static class 可解析；类声明不在表达式子树内，须以文件为遍历根），
        // 使 @TableLogic/@Version 等注解在 JoinWrappers.update/delete 等工厂形态同样生效；
        // 解析失败退回纯文本兜底（既有行为）
        val className = refs.firstNotNullOfOrNull { it.first } ?: return null
        PsiTreeUtil.collectElementsOfType(host.containingFile, PsiClass::class.java)
            .firstOrNull { it.name == className }
            ?.let { return EntityResolver().resolve(it) }

        // 文本兜底：类名推断表名（走统一推断策略 + 修饰链，T-M19.4 全局语义）+ getter 属性列（与既有命名策略兜底一致）
        // T-TS-07：显式传宿主表达式所属项目——多项目同开且项目级表配置不同时，兜底推断不再
        // 受「首个打开项目」影响（宿主是 PSI，project 必可得）
        val columns = refs.map { it.second }.distinct()
            .map { ColumnInfo(fieldName = it, columnName = NamingStrategy.toSnakeCase(it)) }
        return TableInfo(
            entityClassName = className,
            tableName = EntityResolver.inferDecoratedTableName(className, host.project),
            columns = columns,
        )
    }

    /**
     * 识别 Wrapper 工厂/链起点调用：
     *  - `Wrappers.<T>lambdaQuery()` 静态工厂 / `ChainWrappers.lambdaQueryChain(Class)` 等（P1-05，qualifier 指向工具类）；
     *  - `service.lambdaQuery()` / `service.lambdaUpdate()` 服务链（T-M15-01，qualifier 为任意 service 引用或
     *    隐式 this 无 qualifier）；仅放行 [serviceChainMethodNames]，避免把 `service.update(wrapper)` 等
     *    消费调用误判为链起点（P1-03：query/update 为歧义方法，需 [isServiceChainStart] 守卫）。
     */
    private fun isWrapperFactoryCall(call: PsiMethodCallExpression): Boolean {
        // XB（M44）：xbatis 双坐标静态工厂（QueryChain.of/create 等）优先识别
        if (isXbatisFactoryCall(call)) return true
        val methodName = call.methodExpression.referenceName
        if (methodName !in wrapperFactoryMethodNames) return false
        val qualifier = call.methodExpression.qualifierExpression as? PsiReferenceExpression
        if (qualifier == null) return methodName in serviceChainMethodNames && isServiceChainStart(call)
        val resolved = qualifier.resolve()
        return when (resolved) {
            is PsiClass -> resolved.name in wrapperFactoryClassNames
            else -> qualifier.referenceName in wrapperFactoryClassNames ||
                (methodName in serviceChainMethodNames && isServiceChainStart(call))
        }
    }

    /**
     * 服务链起点守卫（P1-03，M19.5）：`lambdaQuery`/`lambdaUpdate` 恒为链起点；
     * `query`/`update` 同时是**消费方法名**（`service.update(wrapper)`）——仅当调用**无实参**
     * 且存在**后续链调用**（该调用是某外层方法调用的 qualifier）时才按链起点识别。
     * 纯语法 O(1)（不 resolve），符合 M10 性能红线；internal 供 [WrapperAnchorDetector] 复用。
     */
    internal fun isServiceChainStart(call: PsiMethodCallExpression): Boolean {
        val methodName = call.methodExpression.referenceName
        if (methodName !in ambiguousServiceChainMethods) return true
        if (call.argumentList.expressions.isNotEmpty()) return false
        val parent = call.parent
        return parent is PsiReferenceExpression && parent.parent is PsiMethodCallExpression
    }

    /** 与消费方法名冲突的服务链起点方法（需 [isServiceChainStart] 守卫）。 */
    private val ambiguousServiceChainMethods: Set<String> = setOf("query", "update")

    /** MPJ 官方/旧工厂类名（T-M20-02）：JoinWrappers（com.github.yulichang.toolkit）与 MPJWrappers——
     *  query/update/lambda 的映射语义与 Wrappers/ChainWrappers 不同，需按 qualifier 区分。 */
    private val mpjFactoryClassNames: Set<String> = setOf("JoinWrappers", "MPJWrappers")

    // ------------------------------------------------------------------
    // XB（M44 其他 ORM 第一批）：xbatis（原 mybatis-mp）双坐标链识别
    // ------------------------------------------------------------------

    /**
     * xbatis 链类 FQN 前缀（双坐标）：新版 `cn.xbatis.`（1.10.8）与旧版 `cn.mybatis.mp.`
     * （坐标 cn.mybatis-mp，冻结 1.8.1-RC3——javap 实证 Java 包名为 cn.mybatis.mp）。
     * 变量/工厂类型的 canonicalText 前缀匹配即可区分，
     * 防与 MP `QueryWrapper` 等同名类混淆（按 FQN 前缀而非短名）。
     */
    private val XBATIS_FQN_PREFIXES: List<String> = listOf("cn.xbatis.", "cn.mybatis.mp.")

    /**
     * xbatis 工厂/链类简单名（javap cn.xbatis.core.sql.executor.chain 实证：QueryChain/UpdateChain/
     * DeleteChain/InsertChain；1.x 系无 QueryWrapper 类，QueryWrapper/UpdateWrapper 为防御性超集，
     * 仅在静态工厂形态 `Xxx.of(...)` 下生效——MP 的 QueryWrapper 无静态 of/create，不产生误判）。
     */
    private val XBATIS_FACTORY_CLASS_NAMES: Set<String> = setOf(
        "QueryChain", "UpdateChain", "DeleteChain", "InsertChain", "QueryWrapper", "UpdateWrapper",
    )

    /** xbatis 工厂/链类简单名（锚点快速路径 O(1) 文本匹配用；语义见上）。 */
    internal val xbatisFactoryClassNames: Set<String> = XBATIS_FACTORY_CLASS_NAMES

    /** xbatis 静态工厂方法名（javap 实证：`QueryChain.of(mapper, Class)` / `QueryChain.create()`）。 */
    private val XBATIS_FACTORY_METHOD_NAMES: Set<String> = setOf("of", "create")

    /** xbatis 静态工厂方法名（锚点快速路径 O(1) 文本匹配用）。 */
    internal val xbatisFactoryMethodNames: Set<String> = XBATIS_FACTORY_METHOD_NAMES

    /** xbatis 链家族（XbatisConverter UPDATE/DELETE 语义分派用）。 */
    private const val XBATIS_DELETE_CHAIN = "DeleteChain"

    /**
     * XB：调用是否为 xbatis 静态工厂（`QueryChain.of(userDao, UserEntity.class)` /
     * `QueryChain.create()`，双坐标同形）。qualifier 简名 + 工厂方法名双重门控——
     * `Optional.of` / `Map.of` 等通用 `of` 调用因 qualifier 不在 [XBATIS_FACTORY_CLASS_NAMES] 而天然排除。
     */
    internal fun isXbatisFactoryCall(call: PsiMethodCallExpression): Boolean {
        val methodName = call.methodExpression.referenceName ?: return false
        if (methodName !in XBATIS_FACTORY_METHOD_NAMES) return false
        val qualifierName = (call.methodExpression.qualifierExpression as? PsiReferenceExpression)?.referenceName
        return qualifierName in XBATIS_FACTORY_CLASS_NAMES
    }

    /** XB：类型是否为 xbatis 链类（canonicalText 按双坐标 FQN 前缀判定，不 resolve）。 */
    private fun isXbatisType(type: PsiType?): Boolean {
        val canonical = runCatching { type?.canonicalText }.getOrNull() ?: return false
        return XBATIS_FQN_PREFIXES.any { canonical.startsWith(it) }
    }

    /**
     * 工厂/链起点调用 → Wrapper 类型映射（T-M20-02 起按 (qualifier 类名, 方法名) 映射，
     * 不能只按方法名——`Wrappers.query()` → QUERY 而 `JoinWrappers.query()` → MPJ_QUERY）：
     *  - Wrappers / ChainWrappers 静态工厂（P1-05）：lambdaQuery → LAMBDA_QUERY、query → QUERY 等；
     *  - MPJ 工厂（JoinWrappers / MPJWrappers）：`lambda()` / `lambdaJoin()` → MPJ_LAMBDA、
     *    `query()` / `queryJoin()` → MPJ_QUERY；`delete()` / `update()` 返回
     *    DeleteJoinWrapper / UpdateJoinWrapper（T-M21-08，原 P3-01 提前：UPDATE_JOIN/DELETE_JOIN）；
     *  - 服务链（`service.lambdaQuery()` 等，T-M15-01，qualifier 非工厂类）：按方法名映射。
     * qualifier 取引用文本（referenceName）即可分辨，无需 resolve（LightPlatform 无 MPJ classpath 也生效）。
     */
    private fun factoryWrapperType(call: PsiMethodCallExpression): WrapperType? {
        val methodName = call.methodExpression.referenceName
        val qualifierName = (call.methodExpression.qualifierExpression as? PsiReferenceExpression)?.referenceName
        // XB（M44）：xbatis 双坐标工厂（QueryChain/UpdateChain/DeleteChain/InsertChain 的 of/create）→ XBATIS，
        // 先于 MP 分支——"of"/"create" 不在 MP 工厂映射内，避免落到服务链兜底返回 null
        if (qualifierName in XBATIS_FACTORY_CLASS_NAMES && methodName in XBATIS_FACTORY_METHOD_NAMES) {
            return WrapperType.XBATIS
        }
        if (qualifierName in wrapperFactoryClassNames) {
            return when (methodName) {
                "lambdaQuery" -> WrapperType.LAMBDA_QUERY
                "lambdaUpdate" -> WrapperType.LAMBDA_UPDATE
                "lambdaDelete" -> WrapperType.LAMBDA_DELETE
                "query" -> if (qualifierName in mpjFactoryClassNames) WrapperType.MPJ_QUERY else WrapperType.QUERY
                // T-M21-08：JoinWrappers.update(Class) → UpdateJoinWrapper（UPDATE_JOIN）；
                // Wrappers.update()（字符串版 UpdateWrapper 工厂）仍为 UPDATE
                "update" -> if (qualifierName in mpjFactoryClassNames) WrapperType.UPDATE_JOIN else WrapperType.UPDATE
                // ChainWrappers 静态工厂（MP 官方 API，P1-05）
                "queryChain" -> WrapperType.QUERY
                "lambdaQueryChain" -> WrapperType.LAMBDA_QUERY
                "lambdaUpdateChain" -> WrapperType.LAMBDA_UPDATE
                "lambdaDeleteChain" -> WrapperType.LAMBDA_DELETE
                "updateChain" -> WrapperType.UPDATE
                "deleteChain" -> WrapperType.LAMBDA_DELETE
                // T-M20-02：MPJ 工厂方法（lambda/lambdaJoin/queryJoin 仅 JoinWrappers/MPJWrappers 收录）
                "lambda", "lambdaJoin" ->
                    if (qualifierName in mpjFactoryClassNames) WrapperType.MPJ_LAMBDA else null
                "queryJoin" -> if (qualifierName in mpjFactoryClassNames) WrapperType.MPJ_QUERY else null
                // T-M21-08：JoinWrappers.delete(Class) → DeleteJoinWrapper（DELETE_JOIN）；
                // 非 MPJ 工厂无 delete 静态工厂方法 → null
                "delete" -> if (qualifierName in mpjFactoryClassNames) WrapperType.DELETE_JOIN else null
                else -> null
            }
        }
        // 服务链（service.lambdaQuery() / service.lambdaUpdate()，T-M15-01）按方法名映射
        return when (methodName) {
            "lambdaQuery" -> WrapperType.LAMBDA_QUERY
            "lambdaUpdate" -> WrapperType.LAMBDA_UPDATE
            "query" -> WrapperType.QUERY
            "update" -> WrapperType.UPDATE
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // 构建调用链
    // ------------------------------------------------------------------

    /**
     * D264 修 1：wrapper 作为实参传入自定义 helper 方法
     * （`applyBusinessOpenInfoFilter(wrapper, dto)`，清单 P16 "wrapper 作为方法入参就地修改"形态）——
     * 展开方法体内对该形参的链式调用并入主链，并**递归**跟进到更深的方法边界。
     *
     * 相比 M19.6 的「只展开一层」，本次补三件事（用户反馈「跳转到其他方法就被舍弃」）：
     *  - 递归：helper 体内把 wrapper 继续传给另一个方法时，跟进那个方法体（`applyStatus → applyTenantScope`）；
     *  - 别名：helper 体内 `target = w` 的直接赋值视为形参别名（只跳一层，不追多层变换）；
     *  - 防护：深度上限 [WRAPPER_CROSS_METHOD_MAX_DEPTH] + 方法身份 visited 门，互递归 helper 有限步终止。
     *
     * 成本口径（M10 性能红线）：只被 [buildChain]（预览路径）调用；每次展开对方法体做一次
     * `collectElementsOfType`，visited 门保证同一方法体只遍历一次，故总遍历次数上界 = 不同方法数。
     * 不引入 `ReferencesSearch`，递归链不进入 gutter 热路径。
     *
     * @param callSiteOffset 调用点在**锚点文件**里的逻辑位置（展开结果全部锚定在此，不取 helper 内偏移）
     */
    private fun expandHelperCalls(
        call: PsiMethodCallExpression,
        ref: PsiReferenceExpression,
        callSiteOffset: Int,
    ): List<ChainCallEntry> {
        val paramIndex = call.argumentList.expressions.indexOfFirst { it === ref }
        if (paramIndex < 0) return emptyList()
        val method = call.resolveMethod() ?: return emptyList()
        val param = method.parameterList.getParameter(paramIndex) ?: return emptyList()
        val out = mutableListOf<ChainCallEntry>()
        collectWrapperFlow(
            method = method,
            wrapperVar = param,
            depth = 0,
            visitedMethods = mutableSetOf(),
            visitedVars = mutableSetOf(),
            callSiteOffset = callSiteOffset,
            path = "${call.methodExpression.referenceName ?: "?"}@$callSiteOffset",
            substitutions = paramSubstitutions(method, call),
            out = out,
        )
        return out
    }

    /**
     * D315：把调用点实参按位置绑定到被调方法的形参
     * （`applyNotIn(wrapper, Entity::getStationId, arr)` → `{column=Entity::getStationId, values=arr}`）。
     *
     * 这张表就是「工具类的列/值形参」能被解析的唯一来源：helper 体内的 `notIn(column, …)` 里
     * `column` 恒为 `PsiParameter`，没有替换表时 `ArgResolver` 求不出列，条件整条丢（RQ9）。
     *
     * 口径：
     *  - 只认 [PsiParameter] **身份**，不认名字——helper 内同名局部变量、别的方法同名形参都不受影响（计划 R1）；
     *  - 变长参数位（形参少于实参）逐个绑到**最后一个**（varargs）形参；同一位多次写入取最后一次
     *    （`applyNotIn(w, col, 0, -1)` 的 `values` → `-1`：单值口径，不影响列位）；
     *  - 继承表（[inherited]）先作用一层：helper 套 helper 时内层表必须记「调用点实参」而不是外层形参，
     *    否则解析期要做多层替换——而替换按设计只做一层（计划 §一 第 4 条）。
     */
    private fun paramSubstitutions(
        method: PsiMethod,
        call: PsiMethodCallExpression,
        inherited: Map<PsiParameter, PsiExpression> = emptyMap(),
    ): Map<PsiParameter, PsiExpression> {
        val args = call.argumentList.expressions
        val params = method.parameterList.parameters
        if (args.isEmpty() || params.isEmpty()) return emptyMap()
        val substitutions = LinkedHashMap<PsiParameter, PsiExpression>()
        args.forEachIndexed { index, arg ->
            val param = params.getOrNull(index)
                ?: params.last().takeIf { it.isVarArgs }
                ?: return@forEachIndexed
            substitutions[param] = ArgResolver.substituteParameter(arg, inherited)
        }
        return substitutions
    }

    /**
     * D316：lambda 体内的跨方法展开——与 [collectWrapperFlow] **同源**（同一实参判据、同一深度上限
     * [WRAPPER_CROSS_METHOD_MAX_DEPTH]、同一方法身份 visited 门），不另写一套判据。
     *
     * 形态：`wrapper.and(nested -> WrapperStaticHelpers.applyStationOnBase(nested, stationId));`
     * ——lambda 体把形参继续交给工具方法。旧实现只把 lambda 体当链收（表达式体 `collectCallChain` /
     * 块体 `collectBlockBodyCalls`），这条调用于是变成「未知链方法」被丢弃（D264 计划 §四 已登记的旁路）。
     *
     * 判据与 [collectWrapperFlow] 的实参分支一字不差：调用实参里有**裸引用**解析到本 lambda 形参。
     * 嵌套 lambda 子树整棵跳过——它的条件归它自己的 NestedArg，本层再收一遍会重复。
     *
     * 成本口径：只被 [ArgResolver.resolveNestedLambda]（预览路径）调用；方法体遍历次数由 visited 门
     * 保证上界 = 不同方法数，与 [expandHelperCalls] 同量级。
     */
    internal fun expandLambdaHelperFlows(lambda: PsiLambdaExpression): List<ExpandedFlowCall> {
        val body = lambda.body ?: return emptyList()
        val params = lambda.parameterList.parameters
        if (params.isEmpty()) return emptyList()
        val calls = PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression::class.java)
            .filter { PsiTreeUtil.getParentOfType(it, PsiLambdaExpression::class.java) === lambda }
            .sortedBy { it.textRange.startOffset }
        val out = mutableListOf<ExpandedFlowCall>()
        for (call in calls) {
            val argIndex = call.argumentList.expressions.indexOfFirst { arg ->
                val reference = arg as? PsiReferenceExpression ?: return@indexOfFirst false
                if (reference.qualifierExpression != null) return@indexOfFirst false
                val target = runCatching { reference.resolve() }.getOrNull() ?: return@indexOfFirst false
                params.any { it === target }
            }
            if (argIndex < 0) continue
            val method = call.resolveMethod() ?: continue
            val param = method.parameterList.getParameter(argIndex) ?: continue
            val entries = mutableListOf<ChainCallEntry>()
            collectWrapperFlow(
                method = method,
                wrapperVar = param,
                depth = 0,
                visitedMethods = mutableSetOf(),
                visitedVars = mutableSetOf(),
                callSiteOffset = call.textRange.startOffset,
                path = "${call.methodExpression.referenceName ?: "?"}@${call.textRange.startOffset}",
                substitutions = paramSubstitutions(method, call),
                out = entries,
            )
            entries.forEach { out += ExpandedFlowCall(it.call, it.argSubstitutions, call) }
        }
        return out
    }

    /**
     * D264 修 1：在 `method` 方法体内收集「wrapper 变量 [wrapperVar] 上发生的条件调用」，
     * 并对「把 wrapper 继续传给另一个方法」的调用递归展开。
     *
     * 三条收集规则：
     *  1. 链首 qualifier resolve 到 [wrapperVar]（或其别名）→ 收集整条链（`w.eq(a).like(b)` 全收）；
     *  2. [wrapperVar] 出现在某调用的**直接实参**里 → 递归展开该调用的对应形参；
     *  3. 其它调用（`log.info(...)` / 纯计算）不收集——伪条件的过滤另由 [isPseudoConditionCall] 兜底。
     *
     * lambda 体内的调用不在本函数收（由 [ArgResolver.resolveNestedLambda] 负责），
     * 否则 `w.and(x -> x.eq(...))` 会被重复计入。
     *
     * @param depth 当前深度（被展开方法的层数，入口 = 0）；达到上限后不再递归
     * @param visitedMethods 已展开方法（**PsiMethod 身份**，不是名字——避免重载/同名误共享）
     * @param visitedVars 已展开的裸变量（return 形态用；与 [visitedMethods] 同款身份门）
     * @param substitutions D315：本层方法「形参 → 调用点实参」替换表，随收集结果一起带给解析层
     */
    private fun collectWrapperFlow(
        method: PsiMethod,
        wrapperVar: PsiVariable,
        depth: Int,
        visitedMethods: MutableSet<PsiMethod>,
        visitedVars: MutableSet<PsiVariable>,
        callSiteOffset: Int,
        path: String,
        substitutions: Map<PsiParameter, PsiExpression>,
        out: MutableList<ChainCallEntry>,
    ) {
        // 环防护：add 的返回值即门——重入直接返回，方法体遍历次数严格等于「不同 method 数」
        if (!visitedMethods.add(method)) return
        if (depth >= WRAPPER_CROSS_METHOD_MAX_DEPTH) return
        val body = method.body ?: return

        val aliases = directAliasesOf(body, wrapperVar)
        val bodyCalls = PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression::class.java)
            .filter { PsiTreeUtil.getParentOfType(it, PsiLambdaExpression::class.java) == null }
            .sortedBy { it.textRange.startOffset }

        val emitted = mutableSetOf<PsiMethodCallExpression>()
        val bodyPath = "$path/${method.name}"
        for (bodyCall in bodyCalls) {
            if (bodyCall in emitted) continue
            // ① wrapper 变量（或别名）上的条件链
            val head = ArgResolver.collectCallChain(bodyCall).firstOrNull()
            val headQualifier = head?.methodExpression?.qualifierExpression as? PsiReferenceExpression
            val headTarget = headQualifier?.let { runCatching { it.resolve() }.getOrNull() }
            if (headTarget != null && isFlowTarget(headTarget, wrapperVar, aliases)) {
                collectExtendingChain(bodyCall).forEach { wrapperCall ->
                    if (emitted.add(wrapperCall)) {
                        out += ChainCallEntry(wrapperCall, callSiteOffset, out.size, bodyPath, substitutions)
                    }
                }
                continue
            }
            // ② wrapper 继续传给另一个方法 → 递归（先判深度，再 resolve）
            val argIndex = bodyCall.argumentList.expressions.indexOfFirst { arg ->
                val target = (arg as? PsiReferenceExpression)?.let { runCatching { it.resolve() }.getOrNull() }
                target != null && isFlowTarget(target, wrapperVar, aliases)
            }
            if (argIndex >= 0) {
                if (depth + 1 >= WRAPPER_CROSS_METHOD_MAX_DEPTH) continue
                val nested = bodyCall.resolveMethod() ?: continue
                val nestedParam = nested.parameterList.getParameter(argIndex) ?: continue
                collectWrapperFlow(
                    method = nested,
                    wrapperVar = nestedParam,
                    depth = depth + 1,
                    visitedMethods = visitedMethods,
                    visitedVars = visitedVars,
                    callSiteOffset = callSiteOffset,
                    path = bodyPath,
                    // D315：内层替换表就地展开外层形参，解析期因此只需做一层替换
                    substitutions = paramSubstitutions(nested, bodyCall, substitutions),
                    out = out,
                )
            }
        }
    }

    /** D264 修 1：`target` 是否就是 [wrapperVar] 本身或其**直接**别名（身份比较）。 */
    private fun isFlowTarget(target: PsiElement, wrapperVar: PsiVariable, aliases: List<PsiVariable>): Boolean {
        if (target === wrapperVar) return true
        return aliases.any { it === target }
    }

    /**
     * D264 修 1：方法体内由 [wrapperVar] **直接**赋值的局部别名（`W target = w;` / `target = w;`）。
     * 只跳一层——`target2 = target` 这种多层别名变换不追，避免过度推断把无关变量卷进链。
     */
    private fun directAliasesOf(body: PsiElement, wrapperVar: PsiVariable): List<PsiVariable> {
        val aliases = mutableListOf<PsiVariable>()
        PsiTreeUtil.collectElementsOfType(body, PsiLocalVariable::class.java).forEach { local ->
            val init = local.initializer as? PsiReferenceExpression ?: return@forEach
            if (runCatching { init.resolve() }.getOrNull() === wrapperVar) aliases += local
        }
        PsiTreeUtil.collectElementsOfType(body, PsiAssignmentExpression::class.java).forEach { assign ->
            val rhs = assign.rExpression as? PsiReferenceExpression ?: return@forEach
            if (runCatching { rhs.resolve() }.getOrNull() !== wrapperVar) return@forEach
            val lhs = (assign.lExpression as? PsiReferenceExpression)?.let { runCatching { it.resolve() }.getOrNull() }
            if (lhs is PsiVariable) aliases += lhs
        }
        return aliases
    }

    /**
     * 从 Wrapper 变量构建完整调用链。
     *
     * 调用来源（按源码 offset 合并排序、去重）：
     *  - 变量初始化表达式中的链式调用（new W().eq(...)）
     *  - 变量后续引用上的方法调用（wrapper.eq(...)）
     *
     * @param anchor T-PreviewStmtTypeScope：触发预览的锚点（D-2 按它选判型依据）；null = 无锚点上下文
     * @param preferredConsumption T-PreviewStmtTypeScope D-3：强制档位（面板「预览目标」切换用）；null = 按 D-2 判
     */
    private fun buildChain(
        variable: PsiVariable,
        resolveVariables: Boolean,
        anchor: PsiElement? = null,
        preferredConsumption: ConsumptionKind? = null,
    ): LocatedWrapper? {
        // 基类型声明降级：类型不是具体 Wrapper 时从初始化表达式链首推断（`Wrapper<X> w = new LambdaQueryWrapper<X>()...`）；
        // O-8（缺陷 A）：var 推断形态（typeElement 文本 "var"）工厂链头原实现不识别，补第三顺位
        val isVarDeclaration = (variable as? PsiLocalVariable)?.typeElement?.text == "var"
        // T-ServiceJoinWrapperPreview（D256 M1）：第一顺位走父链识别（自研 Wrapper 子类），后两顺位保持浅层
        val wrapperType = detectWrapperTypeDeep(variable.type)
            ?: detectWrapperTypeFromInitializer(variable.initializer)
            ?: (if (isVarDeclaration) wrapperTypeFromInitializerChain(variable.initializer) else null)
            // D256 M1 规则 4：父链全断时的链方法启发（与 isWrapperVariable 同源）
            ?: wrapperTypeFromChainMethods(variable)
            ?: return null
        // O-8（缺陷 A）：var/推断形态声明类型不可识别 → 泛型实参解析不到实体，
        // 从 initializer 链头补实体解析（`var w = Wrappers.<Device>query()` 显式类型实参 /
        // `var w = new QueryWrapper<Device>()` 构造类型），与工厂路径实体解析同源
        var (entityClass, typeArgName) = entityInfoFromType(variable.type)
        // T-RawWrapperEntity P0：声明类型**没有泛型实参**（裸 `QueryWrapper qw = new QueryWrapper<User>()`）
        // 时也要走构造链兜底。原门只判 `detectWrapperType(variable.type) == null`——裸 `QueryWrapper`
        // 本身是**能识别**的（非 null），于是整段兜底被跳过，构造上写的 `<User>` 永远读不到
        // （FR-0055 夹具 E：声明裸、构造带泛型 ⇒ 定位成功但 table=null、预览只剩归因 warning）。
        // 门收窄到「声明类型无类型实参」：`QueryWrapper<User> qw = new QueryWrapper<>()` 声明已有实参，
        // 不进兜底（既有行为逐字不变，夹具 C 由 WrapperLocatorTest 钉住）。
        val declaredWithoutTypeArg = (variable.type as? PsiClassType)?.parameters.isNullOrEmpty() ?: true
        if (entityClass == null && typeArgName == null &&
            (detectWrapperType(variable.type) == null || declaredWithoutTypeArg)
        ) {
            val (initEntity, initTypeArg) = entityInfoFromInitializerChain(variable.initializer)
            entityClass = initEntity
            typeArgName = initTypeArg
        }
        // XB（M44）：xbatis 变量声明形态实体解析与工厂形态同轨（xbatis @Table → JpaEntityResolver）
        // T-TS-07：兜底推断显式传变量所属项目（多项目同开时不再受「首个打开项目」影响）
        val declaredTable: TableInfo? = tableInfoFor(wrapperType, entityClass, typeArgName, variable.project)
        // T-RawWrapperEntity P1（D331-D3 / T4 实体回推）：声明与构造**都没写泛型**时，实体只能从
        // 消费方法形参读出来（`List<Map> search(@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper)`）。
        // 证据就在下面第 2 段遍历里（`consumerCallOf` 已经找到「这个 wrapper 交给了谁」），这里只负责收。
        // 刻意**不**在遍历中途改写 table：那会让先收集的调用用 null 表、后收集的用真表，
        // ArgResolver 两套口径产出同一条链里混着两种列解析结果。
        val paramEntityHits = mutableListOf<ParamEntityHit>()
        val constructorAlias = extractConstructorAlias(variable.initializer)

        val callElements = mutableListOf<ChainCallEntry>()
        // T-PreviewStmtTypeScope：消费识别产物是**证据清单**（档位 + 方法名 + 行号 + 语句区间），四个标志
        // 由 [decideConsumption] 按锚点位置单点决定，见循环内注释。
        val consumptions = mutableListOf<WrapperConsumption>()
        // T-PreviewStmtTypeScope：重新赋值点（赋值 LHS 是该变量）——wrapper 被重新赋值即开启一段新的
        // 条件生命周期，[filterCallsToAnchorSegment] 据此只收锚点所在段的链上调用。
        val assignmentOffsets = mutableListOf<Int>()
        // D264 修 3：`w = decorate(w, ...)` 这类**自引用赋值**（RHS 引用了 LHS 同一个变量）不是生命周期重置——
        // 它是对同一 wrapper 的继续加工，若按重置切段会把此前的 eq 全滤掉（R4 实测从 [eq,ne] 变 [ne]）。
        // 只放行自引用赋值，不放宽到所有赋值：`w = new LambdaQueryWrapper<>()` 必须仍然切段
        // （PreviewStmtTypeScopeTest:168/218/226 钉住「delete 段不得带 update 段条件」）。
        val selfRefAssignments = mutableSetOf<Int>()
        // XB（M44）：DeleteChain 变量分步形态（`DeleteChain c = DeleteChain.of(mapper, X.class); c.eq(...)`）
        // → DELETE 语义（XbatisConverter 按 deleteConsumed 分派）；删除语义来自链类型本身而非引用消费，
        // 按变量声明位置记为证据（锚点在声明语句内即命中）。
        if ((variable.type as? PsiClassType)?.className == "DeleteChain") {
            consumptions += consumptionEvidence(variable, ConsumptionKind.DELETE, XBATIS_DELETE_CHAIN)
        }
        // T-M29-02/03：分页消费（`service.page(new Page<>(...), wrapper)`）→ Page 实参解析的 LIMIT 子句
        // R12 T-PaginationSim：连同 searchCount 标志一并解析（D3=A，默认 true 对齐 MP Page 默认）
        var pageLimit: LimitClause? = null
        var pageSearchCount = true
        val anchorFile = variable.containingFile

        // 1. 初始化表达式中的链式调用；若链首为工厂方法调用（baseJoinWrapper()），展开其方法体内的 wrapper 链（P03）；
        //    Wrappers 静态工厂调用（Wrappers.<T>lambdaQuery()）不是 Wrapper 操作，从链中剔除。
        //    D264 修 2：`LambdaQueryWrapper<X> w = FilterUtil.buildQuery(1)` 这类「工具方法返回 wrapper」
        //    的初始化（qualifier 非 null，expandFactoryCalls 够不着）改走 [expandWrapperToolCall]。
        variable.initializer?.let { init ->
            val initCalls = ArgResolver.collectChainFromInitializer(init).dropWhile { isWrapperFactoryCall(it) }
            val toolChain = (init as? PsiMethodCallExpression)
                ?.takeIf { isWrapperReturningToolCall(it) }
                ?.let { expandWrapperToolCall(it) }
            val expanded = if (toolChain != null && toolChain.isNotEmpty()) toolChain else expandFactoryCalls(initCalls)
            val anchorOffset = initCalls.firstOrNull()?.textRange?.endOffset
            expanded.forEach { call ->
                // 跨文件展开（工厂方法在别的文件）锚定在调用点；本地链沿用自身偏移（与赋值点同坐标系）
                val offset = if (call.containingFile === anchorFile) call.textRange.endOffset else anchorOffset
                callElements += ChainCallEntry(call, offset ?: 0, callElements.size, "init")
            }
        }

        // 2. 变量引用上的方法调用（分步写法）+ 消费识别（`service.remove(wrapper)` / `service.count(wrapper)` 等）
        // T-PreviewStmtTypeScope：消费不再「任意一处即置标志」，而是收进证据清单——作用域收窄见 [decideConsumption]
        ReferencesSearch.search(variable).forEach { ref ->
            val refExpression = ref.element as? PsiReferenceExpression ?: return@forEach
            // T-PreviewStmtTypeScope：重新赋值点记录（`w = new LambdaQueryWrapper<>()` 的 LHS 引用）
            val parent = refExpression.parent
            if (parent is PsiAssignmentExpression && parent.lExpression === refExpression) {
                val offset = refExpression.textRange.startOffset
                assignmentOffsets += offset
                if (assignmentRhsReferences(parent, variable)) selfRefAssignments += offset
            }
            val consumerCall = consumerCallOf(refExpression)
            consumerCall?.let { consumptionOf(refExpression, it)?.let { evidence -> consumptions += evidence } }
            // T-RawWrapperEntity P1：实体回推——声明/构造都取不到实体时，看这次消费的**形参类型**。
            // 只在声明侧确实没有表时付出 resolve 成本（`declaredTable == null` 是窄路径）。
            if (declaredTable == null && consumerCall != null) {
                consumedParamEntity(consumerCall, refExpression, wrapperType, variable.project)
                    ?.let { paramEntityHits += it }
            }
            // T-M29-02：分页消费（`service.page(page, wrapper)` / `mapper.selectPage(page, wrapper)`）
            if (pageLimit == null) {
                pageConsumingCall(refExpression)?.let { call ->
                    parsePageArg(call)?.let { arg ->
                        pageLimit = arg.limit
                        pageSearchCount = arg.searchCount
                    }
                }
            }
            // w 引用的 PSI 结构：w.eq(...) 中 w 引用 → methodExpression(eq 引用) → PsiMethodCallExpression
            // 向上遍历找最近的调用表达式
            val call = generateSequence(refExpression.parent) { it.parent }
                .filterIsInstance<PsiMethodCallExpression>()
                .firstOrNull() ?: return@forEach
            // 仅收集 qualifier 是该引用的调用（wrapper.eq(...) 而非方法实参中的引用）；
            // 链式延续（`wrapper.set(a).set(b)` 的 set(b) / `wrapper.lambda().eq(...)` 的 eq）不直接引用
            // wrapper——由首个直接调用扩展收集整条延续链（T-M15-05/U09-④）
            val qualifier = call.methodExpression.qualifierExpression
            val isDirect = qualifier === refExpression
            if (isDirect) {
                val anchorOffset = call.textRange.endOffset
                collectExtendingChain(call).forEach { wrapperCall ->
                    callElements += ChainCallEntry(wrapperCall, anchorOffset, callElements.size, "direct")
                }
            }
            val isLambdaConverted = qualifier is PsiMethodCallExpression &&
                qualifier.methodExpression.referenceName == "lambda" &&
                qualifier.methodExpression.qualifierExpression === refExpression
            if (isLambdaConverted) {
                callElements += ChainCallEntry(call, call.textRange.endOffset, callElements.size, "lambda")
            }
            // M19.6（2026-08-13 用户实测）/ D264 修 1：wrapper 作为**实参**传入自定义 helper 方法
            // （`applyBusinessOpenInfoFilter(wrapper, dto)`，清单 P16）——递归展开方法体内对该形参的链式调用；
            // 展开调用一律**锚定在 helper 调用点**（逻辑顺序，源码偏移可能属于别的文件）
            if (call.argumentList.expressions.any { it === refExpression }) {
                callElements += expandHelperCalls(call, refExpression, call.textRange.endOffset)
            }
        }

        // 合并去重：D264 起按 **（文件, 调用表达式）** 身份去重——`distinctBy(endOffset)` 不含文件判定，
        // 跨文件展开时两条不同调用可能因 endOffset 相同而互相挤掉（条件永久消失）。
        // 展开路径（[ChainCallEntry.path]）刻意不进键：同一 helper 对同一变量调两次时，方法体内的调用
        // 表达式是同一个 PSI 元素，按路径分会重复计入（V6 要求 P1/P2 的收集结果不变）。
        val sortedCalls = callElements
            .distinctBy { Triple(it.call.containingFile, it.call.textRange.startOffset, it.call.textRange.endOffset) }
            .sortedWith(compareBy({ it.orderOffset }, { it.subOrder }))

        // M19.6（2026-08-13 用户实测）：wrapper.clear() 截断——MP 语义清空全部条件；
        // 按源码顺序遇 clear() 丢弃此前已收集的调用（clear 自身不入链）
        val truncatedCalls = mutableListOf<ChainCallEntry>()
        for (entry in sortedCalls) {
            if (entry.call.methodExpression.referenceName == CLEAR_METHOD) {
                truncatedCalls.clear()
            } else {
                truncatedCalls += entry
            }
        }

        // D264 修 4：伪条件守卫——非条件/非结构/非工厂方法不得静默入链（R5 的 `[buildQuery]`：
        // 工具方法名被 ArgResolver 当成 wrapper 条件方法，属「宁可不识别，不可出错误 SQL」的违例）。
        // 自研链方法（`w.statusEq(...)`）的 qualifier 解析到 wrapper 变量，属真条件，放行。
        val conditionCalls = truncatedCalls.filter { entry ->
            if (isPseudoConditionCall(entry.call)) {
                LOG.debug("D264 剔除伪条件调用: ${entry.call.text} @${entry.call.containingFile?.name}")
                false
            } else {
                true
            }
        }

        // P15（T-M15-05）/ D264 修 6：if/else 互斥分支——同一 if 语句内只保留**锚点所在分支**的调用
        // （锚点不在该 if 内时沿用源码序第一分支的既有口径）。同分支内的多个调用必须全部保留——
        // 旧实现是「同一 if 只留源码序第一个调用」，会杀掉 `if (x) { w.eq(a); w.ne(b); }` 的 ne。
        val dedupedCalls = dedupeIfBranches(conditionCalls, anchor)

        // T-PreviewStmtTypeScope：重新赋值分段——锚点落在哪一段条件生命周期，就只收那一段的链上调用
        // （demo 语料 WrapperReuseRepro：重新赋值行的锚点若收全量，DELETE 会带上 update 段的 user_id/status）
        val segmentCalls = filterEntriesToAnchorSegment(
            dedupedCalls,
            assignmentOffsets.filter { it !in selfRefAssignments },
            anchorOffsetOf(anchor),
        )
        // T-RawWrapperEntity P1：形参回推收口——**多处消费给出不同实体**时不替用户挑一个
        // （裸 `QueryWrapper` 可以同时喂给 `wrapper(User)` 与 `wrapper(Order)`，挑谁都是错表名）。
        // 宁可不出表，保留 SqlPreviewService 的可见归因（L164：推断不到 ≠ 真的没有）。
        val backfilled = paramEntityHits
            .takeIf { hits -> hits.map { it.origin.entityName }.distinct().size == 1 }
            ?.firstOrNull()
        val table: TableInfo? = declaredTable ?: backfilled?.table
        // 实体名与表同源：回推成功时 wrapper 链上的实体也换成形参给出的那个（converter 按它挑列/判 JPA 家族）
        val entityName = entityClass?.name ?: backfilled?.origin?.entityName
        // D315：展开调用带着「形参 → 调用点实参」替换表进解析层，工具类的列/值形参据此回填
        val wrapperCalls = segmentCalls.map {
            ArgResolver.toWrapperCall(
                it.call, table, entityName, resolveVariables, it.argSubstitutions,
            )
        }
        // T-PreviewStmtTypeScope M2（D-2）：从全部消费证据里按锚点位置选一条决定语句类型；
        // D-3 的强制档位（面板切换）优先于 D-2。
        val deciding = decideConsumption(consumptions, anchorOffsetOf(anchor), preferredConsumption)
        return LocatedWrapper(
            chain = WrapperChain(
                wrapperType, entityName, wrapperCalls, constructorAlias,
                deciding?.kind == ConsumptionKind.DELETE, deciding?.kind == ConsumptionKind.COUNT,
                deciding?.kind == ConsumptionKind.EXISTS, deciding?.kind == ConsumptionKind.UPDATE_ENTITY,
                pageLimit, pageSearchCount,
                decidingConsumption = deciding, allConsumptions = consumptions.sortedBy { it.referenceOffset },
            ),
            table = table,
            // P1 红线①（可解释性）：实体取自方法形参时随结果留痕，面板 meta 行明示，
            // 不让用户以为「表名是自己写的泛型推出来的」。
            entityOrigin = backfilled?.origin,
        )
    }

    /**
     * 收集调用之后的整条链式延续（T-M15-05）：`wrapper.set(a).set(b)` 中 set(b) 不直接引用 wrapper 变量，
     * 由首个直接调用（set(a)）向上延伸「作为外层调用 qualifier 的延续链」后回溯收集。
     *
     * 仅当调用是外层调用的 qualifierExpression 时才延伸（链式延续）；
     * 实参容器（`service.list(wrapper.eq(a))` 的 list）不延伸，避免跨方法误收集。
     */
    private fun collectExtendingChain(call: PsiMethodCallExpression): List<PsiMethodCallExpression> {
        var outermost: PsiMethodCallExpression = call
        var cursor: PsiElement? = call.parent
        while (cursor != null) {
            when {
                // 链式延续：外层调用，其 qualifier 是当前链尾（wrapper.set(a).set(b)）
                cursor is PsiMethodCallExpression && cursor.methodExpression.qualifierExpression === outermost -> {
                    outermost = cursor
                    cursor = cursor.parent
                }
                // 引用层延续：`wrapper.lambda().eq(...)` 中 lambda() 的父是 eq 的 methodExpression 引用
                // （其 qualifier 是当前链尾）→ 延伸到引用所属的调用
                cursor is PsiReferenceExpression && cursor.qualifierExpression === outermost -> {
                    val next = cursor.parent as? PsiMethodCallExpression ?: break
                    outermost = next
                    cursor = next.parent
                }
                else -> break
            }
        }
        return ArgResolver.collectCallChain(outermost)
    }

    // ------------------------------------------------------------------
    // T-PreviewStmtTypeScope：消费证据（判型依据）与 D-2 作用域收窄
    // ------------------------------------------------------------------

    /** 实体更新消费方法名（`service.update(entity, wrapper)` 双参形态；updateJoin/updateJoinAndNull 为 MPJ 官方联表更新，M15 增补；
     *  T-M20-10：`saveOrUpdate(entity, wrapper)` 双参按实体字段展开 UPDATE（近似 MP 先更新语义，upsert 预览以 UPDATE 呈现））。 */
    private val UPDATE_CONSUMER_METHODS = setOf("update", "updateJoin", "updateJoinAndNull", "saveOrUpdate")

    /**
     * 引用所在**消费调用的实参列表父调用**（`wrapper` 作为实参传给谁）；引用不在实参位置
     * （链上 qualifier / 非调用上下文）返回 null。旧 isConsumerArgument / isEntityUpdateArgument /
     * pageConsumingCall 三处同构向上遍历收口于此。
     */
    private fun consumerCallOf(ref: PsiReferenceExpression): PsiMethodCallExpression? {
        var cursor: PsiElement? = ref.parent
        while (cursor != null) {
            when (cursor) {
                is PsiExpressionList -> return cursor.parent as? PsiMethodCallExpression
                // 引用是链调用的 qualifier / 语句 / 方法 / 类边界，不是消费实参
                is PsiMethodCallExpression, is PsiStatement, is PsiMethod, is PsiClass -> return null
            }
            cursor = cursor.parent
        }
        return null
    }

    /**
     * T-M29-02：引用是否作为**分页消费方法**的实参（`service.page(page, wrapper)` / `selectPage` 等）；
     * 命中返回消费调用（[parsePageLimit] 从其实参解析 Page），否则 null。
     */
    private fun pageConsumingCall(ref: PsiReferenceExpression): PsiMethodCallExpression? =
        consumerCallOf(ref)?.takeIf { it.methodExpression.referenceName in pageConsumerMethodNames }

    /**
     * T-PreviewStmtTypeScope：一处消费表达式的**档位**判定——方法名落在消费集合内 + 档位形态 + M3 接收者负门；
     * 不是消费返回 null。
     *
     * @param wrapperExpr 该 wrapper 在实参中的表达式（引用 / 内联链表达式），UPDATE 档位据它判「wrapper 非首参」
     */
    private fun consumptionKindOf(call: PsiMethodCallExpression, wrapperExpr: PsiElement): ConsumptionKind? {
        val name = call.methodExpression.referenceName ?: return null
        val kind = when {
            name in UPDATE_CONSUMER_METHODS -> ConsumptionKind.UPDATE_ENTITY
            name in deleteConsumerMethodNames -> ConsumptionKind.DELETE
            name in countConsumerMethodNames -> ConsumptionKind.COUNT
            name == EXISTS_CONSUMER -> ConsumptionKind.EXISTS
            name in pageConsumerMethodNames -> ConsumptionKind.PAGE
            else -> return null
        }
        if (hasNonDbReceiver(call)) return null
        if (kind == ConsumptionKind.UPDATE_ENTITY && !isEntityUpdateShape(call, wrapperExpr)) return null
        return kind
    }

    /**
     * 实体更新消费形态（U07-②，T-M15-04）：实参 >= 2、wrapper 位于**非首参**子树内（entity 在前、
     * wrapper 在后；`update(null, wrapper)` 首参 null 字面量为 mapper 批量更新，不算实体更新）。
     * 引用形态与内联链表达式共用同一判据。
     */
    private fun isEntityUpdateShape(call: PsiMethodCallExpression, wrapperExpr: PsiElement): Boolean {
        val args = call.argumentList.expressions
        if (args.size < 2) return false
        if (args[0] is PsiLiteralExpression && (args[0] as PsiLiteralExpression).value == null) return false
        return args.drop(1).any { arg -> PsiTreeUtil.isAncestor(arg, wrapperExpr, false) }
    }

    /** 消费表达式 → 证据（不是消费返回 null）。 */
    private fun consumptionOf(wrapperExpr: PsiElement, call: PsiMethodCallExpression): WrapperConsumption? =
        consumptionKindOf(call, wrapperExpr)?.let { kind ->
            // T-PreviewStmtTypeScope：实体更新档位带上**实体实参文本**（`update(patch, w)` 的 `patch`），
            // 让 SET 占位符能逐列生成参数来源（`patch.order_no`）而不是整列共用一个来源。
            val detail = if (kind == ConsumptionKind.UPDATE_ENTITY) {
                call.argumentList.expressions.firstOrNull()?.text
                    ?.takeIf { it.isNotBlank() && it.length <= ENTITY_ARG_TEXT_LIMIT } ?: ""
            } else {
                ""
            }
            consumptionEvidence(wrapperExpr, kind, call.methodExpression.referenceName ?: "", call, detail)
        }

    /** 实体实参文本上限（超出则不作为参数来源前缀，回落「实体」兜底文案）。 */
    private const val ENTITY_ARG_TEXT_LIMIT = 60

    /**
     * T-PreviewStmtTypeScope：构造一条消费证据（M1 展示载体 + D-2 排序依据）。
     *
     * @param offsetSource 偏移/行号取谁（引用优先；内联链取链首表达式）
     * @param kind         档位
     * @param methodName   方法名留痕；空串时回落到调用的方法名（DeleteChain 这类链类型事实需显式给）
     * @param call         消费调用；null 表示「不是调用形态」（如 DeleteChain 链类型事实）
     * @param detail       档位补充事实（实体更新档位＝实体实参文本，见 [consumptionOf]）
     */
    private fun consumptionEvidence(
        offsetSource: PsiElement,
        kind: ConsumptionKind,
        methodName: String,
        call: PsiMethodCallExpression? = null,
        detail: String = "",
    ): WrapperConsumption {
        val statement = PsiTreeUtil.getParentOfType(offsetSource, PsiStatement::class.java, false)
        val range = statement?.textRange?.let { it.startOffset..(it.endOffset - 1) } ?: IntRange.EMPTY
        val line = lineNumberOf(offsetSource)
        return WrapperConsumption(
            kind = kind,
            methodName = methodName.ifBlank { call?.methodExpression?.referenceName ?: "" },
            referenceOffset = offsetSource.textRange.startOffset,
            statementRange = range,
            line = line,
            fileName = offsetSource.containingFile?.name ?: "",
            detail = detail,
        )
    }

    /** 锚点偏移（D-2 判型用）；无锚点上下文返回 null（[decideConsumption] 退回档位优先级口径）。 */
    private fun anchorOffsetOf(anchor: PsiElement?): Int? = anchor?.textRange?.startOffset

    /**
     * T-PreviewStmtTypeScope M2（D-2）：从全部消费证据里选出**决定语句类型**的那一条。
     *
     *  1. 锚点所在语句里命中消费 → 取该语句内的消费（同语句多条按档位优先级 COUNT > EXISTS > UPDATE >
     *     DELETE > PAGE）；
     *  2. 否则取**锚点之后最近**的一条（保住 `w = new ...; service.remove(w);` 这类声明与消费分离的写法）；
     *  3. 都没有 → null，语句类型维持默认 SELECT。
     *
     * 旧口径是「该 wrapper 任意一处被消费即改判」——同一 wrapper 在方法里被多处消费时，判型与用户
     * 正在看的那条语句脱钩（真机报障：查询链预览出 UPDATE/DELETE，见 20261112-1740 开发计划 §二）。
     *
     * @param anchorOffset 触发预览的锚点偏移；null = 无锚点上下文，退回旧口径（按档位优先级取一条）
     * @param preferred    D-3 强制档位（面板「预览目标」切换）：命中该档时优先于下面的位置判定；
     *                     该档没有证据时回落 D-2（防御：UI 只会给出现过的档位，正常不会走到）
     */
    internal fun decideConsumption(
        consumptions: List<WrapperConsumption>,
        anchorOffset: Int?,
        preferred: ConsumptionKind? = null,
    ): WrapperConsumption? {
        if (consumptions.isEmpty()) return null
        fun byPriority(list: List<WrapperConsumption>): WrapperConsumption? =
            list.minWithOrNull(compareBy({ CONSUMPTION_PRIORITY.indexOf(it.kind) }, { it.referenceOffset }))
        if (preferred != null) {
            val pool = consumptions.filter { it.kind == preferred }
            if (pool.isNotEmpty()) {
                // 同档多条写法：锚点之后最近的一条优先（与 D-2 同口径），否则取最早的一条
                return anchorOffset?.let { anchor ->
                    pool.filter { it.referenceOffset >= anchor }.minByOrNull { it.referenceOffset }
                } ?: pool.minByOrNull { it.referenceOffset }
            }
        }
        if (anchorOffset == null) return byPriority(consumptions)
        byPriority(consumptions.filter { anchorOffset in it.statementRange })?.let { return it }
        return consumptions.filter { it.referenceOffset >= anchorOffset }.minByOrNull { it.referenceOffset }
    }

    /**
     * T-PreviewStmtTypeScope：重新赋值分段——wrapper 变量被重新赋值后，赋值点即新一段条件生命周期的起点；
     * 锚点落在哪一段，就只收那一段的链上调用。
     *
     *  - 锚点在某次重新赋值之后 → 只收该赋值之后的调用（`w = new ...; w.eq(b); delete(w)` 的锚点
     *    不再带上前一段的 `w.eq(a)`）；
     *  - 锚点在第一次重新赋值之前（含变量声明行）→ 只收该赋值之前的调用（声明段的链）；
     *  - 无重新赋值 / 无锚点 → 全量（存量行为零变化）。
     *
     * 消费证据**不在此过滤**：D-3 的「预览目标」切换需要全部档位（update 段的证据在 delete 段的
     * 锚点上仍要能切到）。纯函数，单测直接驱动。
     */
    internal fun filterCallsToAnchorSegment(
        calls: List<PsiMethodCallExpression>,
        assignmentOffsets: List<Int>,
        anchorOffset: Int?,
    ): List<PsiMethodCallExpression> {
        if (assignmentOffsets.isEmpty() || anchorOffset == null) return calls
        val segmentStart = assignmentOffsets.filter { it <= anchorOffset }.maxOrNull()
        return if (segmentStart != null) {
            calls.filter { it.textRange.startOffset > segmentStart }
        } else {
            val firstAssignment = assignmentOffsets.minOrNull() ?: return calls
            calls.filter { it.textRange.startOffset < firstAssignment }
        }
    }

    /**
     * D264 修 3：[filterCallsToAnchorSegment] 的条目版——分段判据用**逻辑位置**（[ChainCallEntry.orderOffset]）
     * 而不是调用自身的源码偏移。
     *
     * 为什么必须分开：跨方法展开出来的调用，`textRange` 属于 helper 文件（可能在另一个文件），
     * 拿它与调用方的 `assignmentOffsets` 比大小毫无意义——R4 实测 `[ne]`、R8 实测 `[]`
     * （同语料只因类声明顺序不同结果就变）就是这套位置机制互相打架的直接后果。
     *
     * 比较基准是 [ChainCallEntry.orderOffset]（**锚点文件**坐标系），不是调用自身的 `textRange`：
     * 跨文件展开出来的调用，其 textRange 属于 helper 文件，与调用方赋值点偏移不可比
     * （R4 实测 `[ne]`、R8 实测 `[]` 就是这套位置机制打架的直接后果）。
     */
    private fun filterEntriesToAnchorSegment(
        entries: List<ChainCallEntry>,
        assignmentOffsets: List<Int>,
        anchorOffset: Int?,
    ): List<ChainCallEntry> {
        if (assignmentOffsets.isEmpty() || anchorOffset == null) return entries
        val segmentStart = assignmentOffsets.filter { it <= anchorOffset }.maxOrNull()
        return if (segmentStart != null) {
            entries.filter { it.orderOffset > segmentStart }
        } else {
            val firstAssignment = assignmentOffsets.minOrNull() ?: return entries
            entries.filter { it.orderOffset < firstAssignment }
        }
    }

    /**
     * D264 修 3：赋值表达式是否为**自引用**（`w = decorate(w, 1)` 的 RHS 引用了 LHS 的同一个变量）。
     *
     * 只认「RHS 子树里出现解析到 [variable] 的引用」，且排除 LHS 自身那次引用。
     * 用于把这类赋值从「生命周期重置点」里摘出来——它是对同一 wrapper 的继续加工，
     * 而不是换了一个新 wrapper。`w = new LambdaQueryWrapper<>()`（RHS 无线索）仍然算重置。
     */
    private fun assignmentRhsReferences(assign: PsiAssignmentExpression, variable: PsiVariable): Boolean {
        val rhs = assign.rExpression ?: return false
        return PsiTreeUtil.collectElementsOfType(rhs, PsiReferenceExpression::class.java).any { ref ->
            runCatching { ref.resolve() }.getOrNull() === variable
        }
    }

    /**
     * D264 修 6：if/else 互斥分支去重——同一 if 语句内保留**锚点所在分支**的调用，
     * 同分支内的多个调用全部保留。
     *
     * 规则：
     *  - 锚点落在该 if 的某一分支内 → 只保留那一分支的调用（`if (x) { w.eq(a); w.ne(b); }` 两条都留）；
     *  - 锚点不在该 if 内 → 沿用旧口径（源码序第一分支），保住
     *    `SqlPreviewServiceUpdateTest.testIfElseBranchesKeepFirstBranchOnly` 的既有语义；
     *  - 无外层 if 的调用不受影响。
     */
    private fun dedupeIfBranches(
        entries: List<ChainCallEntry>,
        anchor: PsiElement?,
    ): List<ChainCallEntry> {
        if (entries.isEmpty()) return entries
        // 锚点所在的分支链：从锚点向上每个 if 语句，记「锚点落在 then 还是 else」。
        val anchorBranchOfIf = mutableMapOf<PsiIfStatement, Boolean>()
        var cursor: PsiElement? = anchor
        while (cursor != null) {
            val ifStmt = cursor as? PsiIfStatement
            val anchorElement = anchor
            if (ifStmt != null && anchorElement != null) {
                val thenBranch = ifStmt.thenBranch
                val elseBranch = ifStmt.elseBranch
                if (thenBranch != null && PsiTreeUtil.isAncestor(thenBranch, anchorElement, true)) {
                    anchorBranchOfIf[ifStmt] = true
                } else if (elseBranch != null && PsiTreeUtil.isAncestor(elseBranch, anchorElement, true)) {
                    anchorBranchOfIf[ifStmt] = false
                }
            }
            cursor = cursor.parent
        }
        val chosenBranch = mutableMapOf<PsiIfStatement, Boolean>()
        return entries.filter { entry ->
            val enclosingIf = PsiTreeUtil.getParentOfType(entry.call, PsiIfStatement::class.java, false)
                ?: return@filter true
            val wantThen = anchorBranchOfIf[enclosingIf] ?: chosenBranch.getOrPut(enclosingIf) {
                // 锚点不在该 if 内：旧口径——源码序第一分支（then 有调用即选 then）
                entries.any { candidate ->
                    val owner = PsiTreeUtil.getParentOfType(candidate.call, PsiIfStatement::class.java, false)
                    owner === enclosingIf && enclosingIf.thenBranch != null &&
                        PsiTreeUtil.isAncestor(enclosingIf.thenBranch, candidate.call, true)
                }
            }
            val branch = if (wantThen) enclosingIf.thenBranch else enclosingIf.elseBranch
            branch != null && PsiTreeUtil.isAncestor(branch, entry.call, true)
        }
    }

    /**
     * D264 修 4：伪条件守卫——链内调用既不是已知条件/结构方法、也不在工厂方法名集合内时，
     * 判定为**不能进链**（R5 的 `[buildQuery]` 就是这类：工具方法名被当成条件方法渲染）。
     *
     * 例外（都属真条件，必须放行）：
     *  - qualifier resolve 到 wrapper 变量本身或 wrapper 类型的表达式 → 自研链方法
     *    （`w.statusEq(1)`，P5 实测其方法体内的 eq 已能落条件），按条件处理；
     *  - 链式延续里的中间方法名由 [CONDITION_CHAIN_METHOD_NAMES] 覆盖（`and`/`or`/`nested`/`func` 等）。
     */
    private fun isPseudoConditionCall(call: PsiMethodCallExpression): Boolean {
        val name = call.methodExpression.referenceName ?: return true
        if (name in CONDITION_CHAIN_METHOD_NAMES) return false
        // 条件族的**变体后缀**（MPJ 官方 API）：`eqIfExists` / `inIfNotEmpty` 等。
        // 解析侧 [QueryWrapperParser] 用 `endsWith("IfExists")/endsWith("IfNotEmpty")` 剥后缀归一化到
        // 基底条件方法，收集侧若只枚举基底名就会把整个变体族当伪条件剔除——
        // D264 集成实证：`eqIfExists(...)`/`likeRightIfExists(...)` 被剔 → WHERE 里两条 `AND` 静默消失。
        // 判定必须与解析侧同源（同一条后缀规则），不能靠再枚举一遍变体名。
        if (stripConditionVariantSuffix(name) in CONDITION_CHAIN_METHOD_NAMES) return false
        if (name in JOIN_CHAIN_METHOD_NAMES) return false
        if (name in wrapperFactoryMethodNames) return false
        if (name in MPJ_STRUCTURE_METHOD_NAMES) return false
        // 自研链方法：qualifier 是 Wrapper 类型（变量声明类型 / 表达式类型均可判定）
        val qualifier = call.methodExpression.qualifierExpression ?: return false
        val qualifierType = runCatching { qualifier.type }.getOrNull()
        return detectWrapperTypeDeep(qualifierType) == null
    }

    /**
     * 剥离条件变体的运行时存在性后缀，返回基底条件方法名。
     *
     * 单一来源约束：后缀集合必须与 [QueryWrapperParser] 的归一化分支一致
     * （`endsWith("IfExists")` / `endsWith("IfNotEmpty")`）。两侧漂移会让「解析器认识、收集器不认识」
     * 的方法在链上被静默剔除——这正是 D264 集成期两例红的形态。
     */
    private fun stripConditionVariantSuffix(name: String): String = when {
        name.endsWith("IfExists") -> name.removeSuffix("IfExists")
        name.endsWith("IfNotEmpty") -> name.removeSuffix("IfNotEmpty")
        else -> name
    }

    /**
     * MPJ / MP 结构方法（既非条件也非工厂，但属于链结构，必须允许入链——
     * 剔除它们会把 `selectAs` / `leftJoin` / `selectFilter` 这类真结构从链里挖掉）。
     */
    private val MPJ_STRUCTURE_METHOD_NAMES: Set<String> = setOf(
        "selectAs", "selectAsClass", "selectSub", "selectCollection", "selectAssociation",
        "selectFilter", "selectFunc", "selectIgnore", "selectString", "selectMaps", "selectObjs",
        "selectLen", "allEq", "setEntity", "eqOrIsNull", "applyFunc",
        "groupByStr", "orderByStr", "first", "lambda",
        // D296：MPJ Str 族的另两个别名（`FuncStr.java` :359 / :394，语义同 orderByStr 的
        // `isAsc=true` / `isAsc=false`）。漏了它们 → `isPseudoConditionCall` 会把调用当伪条件剔除，
        // 表现为「解析器没实现」的假象：链上根本没有这条调用（不是解析失败，是定位不到）。
        "orderByAscStr", "orderByDescStr",
        "leftJoin", "rightJoin", "innerJoin", "fullJoin", "join", "on",
        "of", "create", "execute", "updateAndNull", "getOptional", "paging", "cursor",
    )

    /** 消费档位优先级（与 SqlPreviewService 分派顺序同源：count > exists > update > delete > page）。 */
    private val CONSUMPTION_PRIORITY: List<ConsumptionKind> = listOf(
        ConsumptionKind.COUNT, ConsumptionKind.EXISTS, ConsumptionKind.UPDATE_ENTITY,
        ConsumptionKind.DELETE, ConsumptionKind.PAGE,
    )

    /**
     * T-PreviewStmtTypeScope M3：接收者负门——`list.remove(wrapper)` / `map.remove(k, wrapper)` 这类
     * JDK 容器/常见非 DB 类型上的同名调用不是 SQL 消费语义，不该把查询链改判成删除/更新
     * （判型侧此前只看方法名字符串，与锚点侧带家族判定的口径不一致）。
     *
     * 取**负门**而非「正向要求 MP CRUD 家族」是有意的：正向白名单（[WrapperAnchorDetector] 侧
     * `hasMpCrudReceiver` 的口径）要求接收者类型能解析到 BaseMapper/IService 家族，而真实工程与测试语料
     * 大量使用「未接入依赖的自有 Service 桩 / 自有 Component 中间层」，正向判定会把它们的
     * `service.remove(w)` / `service.update(entity, w)` 一并否掉（存量语义大面积回退）。负门只切掉
     * 「明确不是 DB 接收者」的那一小撮，宁缺毋滥的方向与锚点侧一致。
     */
    private fun hasNonDbReceiver(call: PsiMethodCallExpression): Boolean {
        val qualifier = call.methodExpression.qualifierExpression as? PsiReferenceExpression ?: return false
        val type = runCatching { qualifier.type as? PsiClassType }.getOrNull() ?: return false
        return isNonDbReceiverType(type, 0)
    }

    /** 类型父链（含自身，深度上限 [NON_DB_RECEIVER_DEPTH]）是否命中 JDK 容器/常见非 DB 类型。 */
    private fun isNonDbReceiverType(type: PsiClassType, depth: Int): Boolean {
        if (depth > NON_DB_RECEIVER_DEPTH) return false
        val resolved = runCatching { type.resolve()?.qualifiedName }.getOrNull()
        if (resolved != null) {
            if (resolved in NON_DB_RECEIVER_FQNS) return true
        } else {
            // 类型不可解析（依赖未索引 / 桩语料）时按简单名兜底：裸 `List` / `Map` 不可能是工程自有 DB 类型
            val simple = type.canonicalText.substringBefore('<').substringAfterLast('.')
            if (simple in NON_DB_RECEIVER_SIMPLE_NAMES) return true
        }
        return runCatching { type.superTypes }.getOrNull()
            ?.any { it is PsiClassType && isNonDbReceiverType(it, depth + 1) } == true
    }

    /** JDK 容器/常见非 DB 接收者类型（解析成功时按全限定名判定）。 */
    private val NON_DB_RECEIVER_FQNS: Set<String> = setOf(
        "java.util.Collection", "java.util.List", "java.util.Set", "java.util.Map",
        "java.util.Iterator", "java.lang.Iterable", "java.util.Optional",
        "java.util.stream.Stream", "java.lang.CharSequence", "java.lang.String",
        "java.lang.StringBuilder", "java.lang.StringBuffer", "java.lang.Class",
        "java.lang.Thread", "java.lang.ThreadLocal", "java.io.Writer", "java.io.OutputStream",
    )

    /** 类型不可解析时的简单名兜底集合（与 [NON_DB_RECEIVER_FQNS] 同口径）。 */
    private val NON_DB_RECEIVER_SIMPLE_NAMES: Set<String> =
        NON_DB_RECEIVER_FQNS.mapTo(mutableSetOf()) { it.substringAfterLast('.') }

    /** 类型父链遍历深度上限（接收者至多几跳；防病态继承链的无界递归）。 */
    private const val NON_DB_RECEIVER_DEPTH = 4

    /**
     * T-M29-03：解析分页消费调用的 Page 实参（`new Page<>(current, size)`）为 [LimitClause]。
     *
     *  - Page 实参：直接 new 表达式，或可解析到 new Page 初始化表达式的变量引用（分步写法）；
     *  - 空构造 `new Page<>()` → 默认 current=1、size=10（对齐 MP 默认）；
     *  - current/size 字面量 → 直接计算 offset=(current-1)*size（current<=0 按 0，对齐 MP getOffet）；
     *  - 任一为运行时值 → `?` 占位（offset 来源标注计算公式，面板回填后即真实偏移）；
     *  - 解析失败（Page 变量不可解析 / 非 Page 类型等）→ null（不渲染 LIMIT，维持现状）。
     */
    private fun parsePageLimit(call: PsiMethodCallExpression): LimitClause? = parsePageArg(call)?.limit

    /**
     * R12 T-PaginationSim：解析分页消费调用的 Page 实参全量（LIMIT 子句 + searchCount 标志）。
     *
     * searchCount 判定（D3=A）：Page 构造器第 3/4 参的布尔字面量（MP 3.5.17 反编译实证构造器全集
     * `(long,long)` / `(long,long,long)` / `(long,long,boolean)` / `(long,long,long,boolean)`，
     * boolean 位于下标 2 或 3）；布尔字面量缺失（无此参 / 变量实参静态不可判）→ 保守 true
     * （对齐 MP `Page()` 默认 searchCount=true，宁多勿少）。
     */
    private fun parsePageArg(call: PsiMethodCallExpression): PageArg? {
        val pageExpr = call.argumentList.expressions.firstNotNullOfOrNull { arg -> resolvePageNewExpression(arg) }
            ?: return null
        val args = pageExpr.argumentList?.expressions.orEmpty()
        val current = args.getOrNull(0)?.let { ExpressionEvaluator.evaluate(it) } ?: SqlValue.Literal("1")
        val size = args.getOrNull(1)?.let { ExpressionEvaluator.evaluate(it) } ?: SqlValue.Literal("10")
        val offset = when {
            current is SqlValue.Literal && size is SqlValue.Literal -> {
                val c = current.unquoted.toLongOrNull()
                val s = size.unquoted.toLongOrNull()
                if (c != null && s != null) {
                    SqlValue.Literal((if (c > 0) (c - 1) * s else 0L).toString())
                } else {
                    pageOffsetPlaceholder(current, size)
                }
            }
            else -> pageOffsetPlaceholder(current, size)
        }
        val searchCount = args.drop(2)
            .filterIsInstance<PsiLiteralExpression>()
            .mapNotNull { it.value as? Boolean }
            .firstOrNull() ?: true
        return PageArg(LimitClause(offset = offset, count = size), searchCount)
    }

    /** Page 实参解析产物（R12 T-PaginationSim）：LIMIT 子句 + searchCount 标志（见 [parsePageArg]）。 */
    private data class PageArg(val limit: LimitClause, val searchCount: Boolean)

    /** new Page 表达式解析：直接 new 表达式，或变量引用 → 初始化表达式（分步写法 `Page p = new Page<>(...); service.page(p, w)`）。 */
    private fun resolvePageNewExpression(expr: PsiExpression): PsiNewExpression? {
        if (expr is PsiNewExpression && isPageType(expr)) return expr
        if (expr is PsiReferenceExpression) {
            val variable = expr.resolve() as? PsiVariable ?: return null
            val init = variable.initializer as? PsiNewExpression ?: return null
            return init.takeIf { isPageType(it) }
        }
        return null
    }

    /** Page 类型判定（Page / PageImpl 简单类名，不 resolve——LightPlatform 无 MP classpath 也生效）。 */
    private fun isPageType(newExpr: PsiNewExpression): Boolean {
        val className = (newExpr.type as? PsiClassType)?.className ?: return false
        return className == "Page" || className == "PageImpl"
    }

    /** 分页 offset 运行时占位来源：`(current - 1) * size` 计算公式文本（对齐 MP getOffet 语义）。 */
    private fun pageOffsetPlaceholder(current: SqlValue, size: SqlValue): SqlValue {
        val currentText = when (current) {
            is SqlValue.Literal -> current.unquoted
            is SqlValue.Placeholder -> current.source
        }
        val sizeText = when (size) {
            is SqlValue.Literal -> size.unquoted
            is SqlValue.Placeholder -> size.source
        }
        return SqlValue.Placeholder("($currentText - 1) * $sizeText")
    }

    /**
     * 提取表别名构造的别名（清单 C4/P11）：`new MPJLambdaWrapper<>(Entity.class, "apply_info")` 的第二参。
     * 非两参构造或无字符串第二参时返回 null（使用默认主表别名）。
     */
    private fun extractConstructorAlias(initializer: PsiElement?): String? {
        val newExpr = when (initializer) {
            is PsiNewExpression -> initializer
            else -> initializer?.let { PsiTreeUtil.findChildOfType(it, PsiNewExpression::class.java) }
        } ?: return null
        val args = newExpr.argumentList?.expressions ?: return null
        if (args.size < 2) return null
        val alias = (args[1] as? PsiLiteralExpression)?.value as? String
        return alias?.takeIf { it.isNotEmpty() }
    }

    /**
     * 从构造实参第一参解析实体类（T-M20-03）：`new MPJLambdaWrapper<>(userEntity)` 菱形 + 实体变量实参
     * （无泛型实参，[entityInfoFromType] 解析为 null）时，从第一参表达式类型
     * （PsiClassType → resolve → PsiClass）解析实体，供 [resolveTableInfo] 走既有流程接表名。
     * `(Class)` / `(Class, alias)` 构造的第一参是 PsiClassObjectAccessExpression（类字面量，非实体实例）→
     * 返回 null；字面量实参（字符串等）同理跳过。
     */
    private fun entityClassFromConstructorArg(newExpr: PsiNewExpression): PsiClass? {
        val firstArg = newExpr.argumentList?.expressions?.firstOrNull() ?: return null
        if (firstArg is PsiClassObjectAccessExpression || firstArg is PsiLiteralExpression) return null
        return (firstArg.type as? PsiClassType)?.resolve()
    }

    /**
     * XB（M44）：从工厂调用实参解析实体类——扫描全部实参取首个 Class 字面量
     * （`QueryChain.of(userDao, UserEntity.class)` 的第二参，javap 实证签名）。
     * 与 [entityClassFromConstructorArg] 相反：Class 字面量即目标，其余实参跳过。
     */
    private fun entityClassFromFactoryArgs(call: PsiMethodCallExpression): PsiClass? =
        call.argumentList.expressions.firstNotNullOfOrNull { arg ->
            (arg as? PsiClassObjectAccessExpression)?.operand?.type?.let { type ->
                (type as? PsiClassType)?.resolve()
            }
        }

    /**
     * XB（M44）：xbatis 链家族语义分派——qualifier 类名 → "delete"（DeleteChain 条件链转 DELETE）；
     * QueryChain/UpdateChain 返回 null（SELECT 由 XbatisConverter 默认、UPDATE 由 set 家族调用判定）。
     */
    private fun xbatisChainFamilyOf(call: PsiMethodCallExpression): String? =
        (call.methodExpression.qualifierExpression as? PsiReferenceExpression)?.referenceName
            ?.takeIf { it == XBATIS_DELETE_CHAIN || it == "UpdateChain" }

    /**
     * XB（M44）：xbatis 链实体表解析。实体类标注 xbatis @Table → [JpaEntityResolver]
     * （@Table value / @TableField / @TableId / @Ignore 轨）；MP 兼容注解（@TableName）实体
     * → 既有 MP [EntityResolver]。实体类缺失时类型参数类名按命名策略兜底（与 resolveTableInfo 一致）。
     *
     * @param project 调用方 PSI 元素所属项目（T-TS-07）；null = 未提供，兜底推断沿用
     *   「首个打开项目」的既有语义（纯单测/无 PSI 上下文）
     */
    private fun resolveTableInfoForXbatis(
        entityClass: PsiClass?,
        typeArgName: String?,
        project: Project? = null,
    ): TableInfo? {
        // PsiTypeParameter 守卫：变量声明 `QueryChain<T>` 等未推断泛型场景下实体解析到类型形参，
        // 不可作实体（推断表名 "t"、列清单空——宁缺不可错）
        if (entityClass == null || entityClass is PsiTypeParameter) {
            val name = typeArgName?.takeIf { it != entityClass?.name } ?: return null
            return TableInfo(
                entityClassName = name,
                tableName = EntityResolver.inferDecoratedTableName(name, project),
                columns = emptyList(),
            )
        }
        return if (JpaMetadataReader.findFlex(entityClass, JpaMetadataReader.FQN_XBATIS_TABLE) != null) {
            JpaEntityResolver().resolve(entityClass)
        } else {
            EntityResolver().resolve(entityClass)
        }
    }

    // ------------------------------------------------------------------
    // 跨方法工厂链（清单 P03/P16）：baseJoinWrapper() 返回 wrapper，调用方继续续链
    // ------------------------------------------------------------------

    /**
     * 展开工厂方法调用：当初始化链首元素是「非构造的独立方法调用」（如 `baseJoinWrapper()`）时，
     * 通过 [PsiMethodCallExpression.resolveMethod] 找到方法定义，解析其 `return` 表达式中的 wrapper 链，
     * 返回「工厂内部链 + 续链」的完整调用列表。
     *
     * D264 修 2：入口显式带上深度与 visited（原来自递归无任何防护——两个方法互相 return 对方调用
     * 会直接栈溢出，而这是 EDT 预览热路径）。深度先判后 resolve，visited 先建后 resolve。
     *
     * 非工厂调用（new 构造链）或解析失败时原样返回。
     */
    private fun expandFactoryCalls(
        calls: List<PsiMethodCallExpression>,
        depth: Int = 0,
        visited: MutableSet<PsiMethod> = mutableSetOf(),
    ): List<PsiMethodCallExpression> {
        if (calls.isEmpty()) return calls
        if (depth >= WRAPPER_CROSS_METHOD_MAX_DEPTH) return calls
        val first = calls.first()
        val qualifier = first.methodExpression.qualifierExpression
        val isFactoryCall = qualifier == null && first.methodExpression.referenceName != null &&
            !(first is PsiNewExpression)
        if (!isFactoryCall) return calls

        val method = first.resolveMethod() ?: return calls
        // 环防护：add 的返回值即门——互递归方法第二次进入直接原样返回
        if (!visited.add(method)) return calls
        val factoryChain = findFactoryReturnChain(method, depth, visited)
        if (factoryChain.isEmpty()) return calls
        // P03 3 级链（T-M15-05）：工厂方法 return 链首的 qualifier 是**方法参数**
        // （`applyWithdrawFilters(baseWithdrawQueryWrapper(), dto)` 中 return `wrapper.like(...)`）时，
        // 把调用点对应实参（baseWithdrawQueryWrapper()）的初始链递归展开并前置
        val argumentChain = resolveFactoryArgumentChain(first, method, depth, visited)
        return argumentChain + factoryChain + calls.drop(1)
    }

    /**
     * 解析工厂方法「参数 wrapper 实参」的初始链（P03 3 级链，T-M15-05）：
     * `applyWithdrawFilters(baseWithdrawQueryWrapper(), dto)` 的 return 链首 `wrapper.like(...)` 的 qualifier
     * 是方法参数 wrapper —— 取调用点对应位置的实参（baseWithdrawQueryWrapper()），
     * 若实参本身是工厂调用则递归展开其 return 链（参数链前置到方法内部链之前）。
     */
    private fun resolveFactoryArgumentChain(
        call: PsiMethodCallExpression,
        method: PsiMethod,
        depth: Int = 0,
        visited: MutableSet<PsiMethod> = mutableSetOf(),
    ): List<PsiMethodCallExpression> {
        val returnChain = findFactoryReturnChain(method, depth, visited)
        val headCall = returnChain.firstOrNull() ?: return emptyList()
        val headQualifier = headCall.methodExpression.qualifierExpression as? PsiReferenceExpression ?: return emptyList()
        val param = headQualifier.resolve() as? PsiParameter ?: return emptyList()
        val paramList = param.parent as? PsiParameterList ?: return emptyList()
        if (paramList.parent !== method.parameterList.parent) return emptyList()
        val arg = call.argumentList.expressions.getOrNull(paramList.getParameterIndex(param)) ?: return emptyList()
        val argCall = arg as? PsiMethodCallExpression ?: return emptyList()
        // 递归展开实参工厂；过滤掉工厂调用自身（其 return 链并入）。深度 +1，visited 透传（跨层防环）
        return expandFactoryCalls(listOf(argCall), depth + 1, visited).filter { it !== argCall }
    }

    /**
     * 解析工厂方法体 `return` 表达式中的 wrapper 构造链。
     * 如 `return new MPJLambdaWrapper<>().selectAll(...).leftJoin(...)` → [new, selectAll, leftJoin]。
     *
     * D264 修 2 的三项补强：
     *  - **裸变量 return**（R5/R10 形态 `return q;`）：`q` resolve 到方法体内的局部 wrapper 变量时，
     *    递归收集该变量自身的链（`q.eq(...)` / `q.isNotNull(...)`），而不是把 `return q` 当空链
     *    ——旧实现让 `buildQuery` 这种工具方法名被当条件方法送进解析器（`[buildQuery]` 伪条件）；
     *  - **多 return 规则**（照 `psource/SqlStringConcatenator.concatMethodReturn`）：多个分支 return 的
     *    文本不一致时放弃（不猜分支），一致才采用；收集时排除嵌套 lambda / 内部类的 return；
     *  - **深度 + 环防护**：`a(){return b(w);} b(){return a(w);}` 这种互递归在 [visitedMethods] 处终止。
     */
    private fun findFactoryReturnChain(
        method: PsiMethod,
        depth: Int = 0,
        visitedMethods: MutableSet<PsiMethod> = mutableSetOf(),
    ): List<PsiMethodCallExpression> {
        val body = method.body ?: return emptyList()
        // 只收本方法自身的 return：排除嵌套方法 / lambda 体内的（`SqlStringConcatenator:483-484` 同款写法）
        val returns = PsiTreeUtil.collectElementsOfType(body, PsiReturnStatement::class.java)
            .filter { PsiTreeUtil.getParentOfType(it, PsiMethod::class.java) === method }
            .filter { PsiTreeUtil.getParentOfType(it, PsiLambdaExpression::class.java, true) == null }
        if (returns.isEmpty()) return emptyList()
        val chains = returns.mapNotNull { stmt ->
            val expr = stmt.returnValue ?: return@mapNotNull null
            collectReturnChain(expr, depth, visitedMethods)
        }
        if (chains.isEmpty()) return emptyList()
        // 多 return 一致性：按「方法名序列」比对，不一致即放弃（不猜哪条分支）
        val signatures = chains.map { chain -> chain.map { it.methodExpression.referenceName } }.distinct()
        if (signatures.size != 1) {
            LOG.debug("D264 多 return 分支不一致，放弃展开: ${method.name} -> $signatures")
            return emptyList()
        }
        return chains.first()
    }

    /**
     * D264 修 2：单个 return 表达式的链收集。
     *
     *  - 链式形态（`return new W().eq(...)` / `return Wrappers.lambdaQuery()...`）→ [ArgResolver.collectChainFromInitializer]；
     *  - 裸变量形态（`return q;`）→ q 是方法体内局部 wrapper 变量时，收集该变量上的全部条件调用
     *    （初始化链 + 变量引用上的链式调用，都按 `LexicographicOrder` 排序）；
     *  - 其余（`return null` / 字面量）→ 空。
     */
    private fun collectReturnChain(
        expr: PsiExpression,
        depth: Int,
        visitedMethods: MutableSet<PsiMethod>,
    ): List<PsiMethodCallExpression>? {
        if (expr !is PsiReferenceExpression) return ArgResolver.collectChainFromInitializer(expr)
        val target = runCatching { expr.resolve() }.getOrNull() as? PsiVariable ?: return emptyList()
        if (detectWrapperTypeDeep(target.type) == null) return emptyList()
        // 裸变量 return：收集该变量自身的链。深度先判，resolve 在后（visited 复用方法集合，变量也在内）
        if (depth + 1 >= WRAPPER_CROSS_METHOD_MAX_DEPTH) return emptyList()
        val collected = mutableListOf<PsiMethodCallExpression>()
        target.initializer?.let { init ->
            collected += ArgResolver.collectChainFromInitializer(init).dropWhile { isWrapperFactoryCall(it) }
        }
        runCatching {
            ReferencesSearch.search(target).forEach { ref ->
                val refExpression = ref.element as? PsiReferenceExpression ?: return@forEach
                val call = generateSequence(refExpression.parent) { it.parent }
                    .filterIsInstance<PsiMethodCallExpression>()
                    .firstOrNull() ?: return@forEach
                if (call.methodExpression.qualifierExpression === refExpression) {
                    collected += collectExtendingChain(call)
                }
            }
        }
        return collected.distinctBy { Triple(it.containingFile, it.textRange.startOffset, it.textRange.endOffset) }
            .sortedBy { it.textRange.endOffset }
    }

    // ------------------------------------------------------------------
    // 类型识别
    // ------------------------------------------------------------------

    /** Wrappers 静态工厂方法名（`Wrappers.<T>lambdaQuery()` 等）。M10 起 internal 供 [WrapperAnchorDetector] 复用。
     *  P1-05（M19.5）：ChainWrappers 工厂方法（queryChain/lambdaQueryChain 等）一并收录。
     *  T-M20-02：MPJ 官方工厂 JoinWrappers（lambda/delete；query/update 已在集合中，映射按 qualifier 区分）
     *  与旧工厂 MPJWrappers（lambdaJoin/queryJoin）方法名一并收录。 */
    internal val wrapperFactoryMethodNames: Set<String> = setOf(
        "lambdaQuery", "lambdaUpdate", "lambdaDelete", "query", "update",
        "queryChain", "lambdaQueryChain", "lambdaUpdateChain", "lambdaDeleteChain", "updateChain", "deleteChain",
        "lambda", "delete", "lambdaJoin", "queryJoin",
    )

    /**
     * Wrappers / ChainWrappers 静态工厂类名（P1-05，M19.5）；
     * T-M20-02：MPJ 官方工厂 JoinWrappers（com.github.yulichang.toolkit）与旧工厂 MPJWrappers 一并收录。
     * T-M22-04：Db kit（com.baomidou.mybatisplus.extension.toolkit.Db 静态工具）——
     * `Db.lambdaQuery(User.class)...` 与 Wrappers 同映射（lambdaQuery → LAMBDA_QUERY，
     * factoryWrapperType 的 qualifier 分支恒映射；实体从链内方法引用推断）。
     * M10 起 internal 供 [WrapperAnchorDetector] 复用（gutter 锚点快速路径文本匹配）。
     */
    internal val wrapperFactoryClassNames: Set<String> = setOf("Wrappers", "ChainWrappers", "JoinWrappers", "MPJWrappers", "Db")

    /**
     * 服务链起点方法名（`service.lambdaQuery()` / `service.lambdaUpdate()`，T-M15-01；
     * P1-03 扩展 `service.query()` / `service.update()` 字符串链——歧义方法经 [isServiceChainStart] 守卫）。
     * 与 [wrapperFactoryMethodNames] 不同：只放行这些方法（`service.update(wrapper)` 等消费调用
     * 不在此列，避免误判为链起点）。
     */
    internal val serviceChainMethodNames: Set<String> = setOf("lambdaQuery", "lambdaUpdate", "query", "update")

    /**
     * 链式 wrapper 终结点（消费方法，非 Wrapper 操作，T-M15-01）：
     * `service.lambdaQuery()...one()/.list()/.count()/.exists()/.page()` 与
     * `service.lambdaUpdate()...update()/.remove()`。
     * 官方 API 补充（M15-P0）：MPJ Chain 的 `first`（取首条）与 `mapOne/mapFirst/mapList/mapPage`（Map 结果）。
     * T-M20-06：ChainQuery（MP 3.5.4+）的 `getObj()`（取单条字段值）补注册为终结点——
     * 消费方法全集核对发现缺口（此前按普通链调用入链，被解析器静默忽略）。
     * T-M21-08：UpdateJoin 链终结点 `updateAndNull()` / `updateAndNull(T)`（MPJ 1.4.10+，
     * 含 null 字段一并 set 的联表更新）——与 `update`/`update(T)` 同列剔除出链。
     */
    private val chainTerminalMethodNames: Set<String> = setOf(
        "one", "oneOpt", "list", "count", "exists", "page",
        "getOne", "getMap", "listMaps", "listObjs", "getObj", "map",
        "first", "mapOne", "mapFirst", "mapList", "mapPage",
        "update", "updateAndNull", "remove",
        // XB（M44）：xbatis 链终结点（javap QueryChain/UpdateChain/DeleteChain 实证）——
        // get/getOptional/list/cursor/count/exists/paging（查询）、execute（更新/删除）。
        // 仅在已识别的 wrapper 链内参与终结判定，普通 Stream/map 调用不受影响
        "get", "getOptional", "paging", "cursor", "execute",
    )

    private const val REMOVE_TERMINAL = "remove"
    private const val COUNT_TERMINAL = "count"
    private const val EXISTS_TERMINAL = "exists"
    private const val UPDATE_TERMINAL = "update"
    /** T-M29-02：链式分页终结点（`service.lambdaQuery()...page(Page)`）。 */
    private const val PAGE_TERMINAL = "page"
    private const val CLEAR_METHOD = "clear"

    /**
     * exists 双语义守卫（T-ExistsChainTerminal）：`exists` 在 MP 里同时是**条件方法**与**链终结点**——
     * `AbstractWrapper.exists(boolean, String, Object...)` 是条件（Q14-①，javap 实证 3.5.7/3.5.15/3.5.17 均只有带参形态），
     * `ChainQuery.exists()` 无参才是终结点（Q14-③）。二者落在链尾时结构完全同形，**只能按实参个数区分**。
     *
     * 带参形态被当终结点会同时错两处（裸工厂链直接作 service 实参、链内无真终结点时暴露）：
     * ①该调用被剔除 → `EXISTS (...)` 条件整条丢失；②`existsConsumed` 置位 → 整链被误包成 `SELECT EXISTS (...)`。
     *
     * 单一来源：终结点筛选（[buildChainFromFactory]）与 wrapper 变量接受门
     * （[initializerIsWrapperChainWithoutTerminal]）共用，避免同一语义两处各判一遍。
     */
    private fun isExistsConditionCall(call: PsiMethodCallExpression): Boolean =
        call.methodExpression.referenceName == EXISTS_TERMINAL &&
            call.argumentList.expressions.isNotEmpty()

    /** 删除类消费方法：wrapper 作为实参传入时，即使类型为查询类也应转 DELETE（MP 惯用删除写法；
     *  deleteJoin 为 MPJ 官方联表删除，M15 增补）。 */
    internal val deleteConsumerMethodNames: Set<String> = setOf("remove", "delete", "deleteJoin")

    /**
     * T-M29-02：分页类消费方法——wrapper 作为实参传入时查询转分页渲染（LIMIT 子句）：
     * `IService.page(Page, wrapper)` / `BaseMapper.selectPage(Page, wrapper)` / MPJ `selectJoinPage` /
     * `Db.page(Page, wrapper)`（链式 `lambdaQuery()...page(...)` 终结点由 [PAGE_TERMINAL] 单独识别）。
     *
     * R12 T-PaginationSim：补注册 BaseMapper 3.5.17 的 IPage 重载族（本地 jar 反编译实证全集 =
     * selectList(IPage,Wrapper) / selectMaps(IPage,Wrapper) / selectPage / selectMapsPage，
     * **无 selectObjs(IPage,...) 重载故不收**）——`mapper.selectList(page, w)` 此前按无分页
     * SELECT 渲染（LIMIT 缺失）。
     */
    internal val pageConsumerMethodNames: Set<String> =
        setOf("page", "selectPage", "selectJoinPage", "selectJoinMapsPage", "selectList", "selectMaps", "selectMapsPage")

    /**
     * 计数类消费方法：wrapper 作为实参传入时，查询类 wrapper 转 `SELECT COUNT(*) FROM ...`。
     * T-M20-06：BaseMapper.selectCount(wrapper) 补注册（消费方法全集核对缺口——
     * 此前 selectCount 消费被默认 SELECT 分支吞掉，SQL 形态错误）。
     */
    internal val countConsumerMethodNames: Set<String> = setOf("count", "selectJoinCount", "selectCount")

    /** exists 消费方法（Q14-②，T-M15-03）：`service.exists(wrapper)` / `mapper.exists(wrapper)` → `SELECT EXISTS (...)`。 */
    private const val EXISTS_CONSUMER = "exists"

    /**
     * 识别 PsiType 对应的 Wrapper 类型（按简单类名匹配）。
     *
     * 注意：不能用 `canonicalText.substringAfterLast('.')` 提取类名——当泛型实参带包名时
     * （真实项目常态，如 `LambdaQueryWrapper<com.biz.BikeDeviceProductInfoEntity>`），
     * 最后一个 `.` 会落在泛型参数内导致提取错误（回归：M10 gutter 图标 + WrapperLocator 定位）。
     * `PsiClassType.getClassName()` 在第一个 `<` 之前取末段，语义正确且无需 resolve（快速路径安全）。
     *
     * M10 起为 internal：供 [WrapperAnchorDetector] 复用（gutter 锚点判定，快速路径
     * 只做 canonicalText 文本匹配，不 resolve），保证 Wrapper 类名集合单一来源。
     */
    internal fun detectWrapperType(type: PsiType?): WrapperType? {
        val simpleName = (type as? PsiClassType)?.className ?: return null
        // XB（M44）：双坐标 FQN 前缀识别（cn.xbatis. / cn.mybatis-mp.）——QueryChain/UpdateChain/
        // DeleteChain/InsertChain 变量声明；防与 MP QueryWrapper 撞类名（canonicalText 文本匹配，不 resolve）。
        // 前缀命中后须叠加链类简单名白名单：用户工程 cn.xbatis.* 包下的任意类（实体/DAO/枚举等）
        // 均命中前缀，若仅凭前缀会把「like(LikeMode.LEFT, ...) 实参解析到的字段变量」等非链类型
        // 误判为链变量（实证：字段类型 cn.xbatis.core.LikeMode → 变量路径抢跑 → table=null）
        if (isXbatisType(type) && simpleName in XBATIS_FACTORY_CLASS_NAMES) return WrapperType.XBATIS
        return when (simpleName) {
            "LambdaQueryWrapper" -> WrapperType.LAMBDA_QUERY
            "LambdaUpdateWrapper" -> WrapperType.LAMBDA_UPDATE
            "LambdaDeleteWrapper" -> WrapperType.LAMBDA_DELETE
            "MPJLambdaWrapper" -> WrapperType.MPJ_LAMBDA
            "MPJQueryWrapper" -> WrapperType.MPJ_QUERY
            "MPJLambdaQueryWrapper" -> WrapperType.MPJ_LAMBDA_QUERY
            "QueryWrapper" -> WrapperType.QUERY
            "UpdateWrapper" -> WrapperType.UPDATE
            // T-M21-08：MPJ 官方联表更新/删除 wrapper（1.4.5+，UpdateJoinWrapper / DeleteJoinWrapper）
            "UpdateJoinWrapper" -> WrapperType.UPDATE_JOIN
            "DeleteJoinWrapper" -> WrapperType.DELETE_JOIN
            // 链式 wrapper 显式声明（`LambdaQueryChainWrapper<X> w = lambdaQuery()...`，Q17，T-M15-01）
            "LambdaQueryChainWrapper" -> WrapperType.LAMBDA_QUERY
            "LambdaUpdateChainWrapper" -> WrapperType.LAMBDA_UPDATE
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // T-ServiceJoinWrapperPreview（D256 M1）：Wrapper 类型父链识别
    // ------------------------------------------------------------------

    /** MPJ 官方包前缀——父链命中该族任何类型/接口即联表 wrapper（最强证据）。 */
    private const val MPJ_FQN_PREFIX = "com.github.yulichang."

    /** MyBatis-Plus 官方包前缀——父链命中共根基类/接口，确认 MP 家族后再细分。 */
    private const val MP_FQN_PREFIX = "com.baomidou.mybatisplus."

    /** 父链识别深度上限：F13 实测用户四层自研 + MPJ 基类链路为 0~6 跳，留一档余量。 */
    private const val WRAPPER_SUPER_CHAIN_MAX_DEPTH = 8

    /** 父链遍历节点上限（防御性：宽接口 / 异常 PSI 下避免遍历爆炸）。 */
    private const val WRAPPER_SUPER_CHAIN_MAX_NODES = 64

    /**
     * 父链识别结果**类级缓存**：键 = resolve 后的 [PsiClass]。
     *
     * 用 [WeakHashMap] 而非项目级 / PSI 版本缓存：键随类 PSI 释放自动回收，改文件后旧 [PsiClass]
     * 实例被新实例取代、旧条目自然失效（L64 口径：反查类缓存别挂 `PsiModificationTracker`；
     * 本链路的键本身就是 PSI 元素，失效随重建发生）。
     * `WeakHashMap` 不保存 null 值，故用 [Optional] 包一层，使「确认不是 Wrapper」的否定结果
     * 也能缓存（自研子类常见：名字像 Wrapper 但父链不接 MP/MPJ，每次重复 resolve 无意义）。
     */
    private val wrapperSuperChainCache = WeakHashMap<PsiClass, Optional<WrapperType>>()
    private val wrapperSuperChainCacheLock = Any()

    /**
     * 链方法启发（D256 M1 规则 4）的**变量级 memo**（T-PerfSweep36 券02）：键 = [PsiVariable]。
     *
     * 形态照 [wrapperSuperChainCache]：弱键随变量 PSI 释放自动回收；否定结果也缓存
     * （gutter 快趟对前门命中变量的否定询问同样是每 daemon 趟重问）。
     *
     * 失效策略（T-PerfSweep36 券02）：条目记写入时的 `PsiModificationTracker.modificationCount`
     * 快照，命中时**比对现值**——不一致即视为陈旧重算（短期 memo 语义）：
     *  - PSI 一动（含本插件自己写临时 SQL 文档，L64 场景）计数即涨 ⇒ 条目立即失效，
     *    不存在「改了代码还看旧判定」的窗口（准确优先于省钱）；
     *  - 插件自写 PSI 会让 memo 失配，但失配的后果只是回到现状（重付一次单变量引用搜索），
     *    不是 L64 里「全库反查缓存挂 PSI 版本退化成每次重扫」的病态；daemon 趟的常态
     *    （两次击键之间的连续高亮/滚动重绘）正是本 memo 要兜的主场景。
     *
     * 容量帽 [CHAIN_METHOD_MEMO_MAX_ENTRIES]：超帽整包清空（不设 LRU：条目极轻，清空比重排便宜，
     * 同 `HqlForwardedParamIndex` 口径）。变量数级上界，正常工程远达不到。
     */
    private class ChainMethodMemoEntry(val psiModCount: Long, val type: WrapperType?)

    private val chainMethodMemo = WeakHashMap<PsiVariable, ChainMethodMemoEntry>()
    private val chainMethodMemoLock = Any()

    /** memo 容量帽：超过即整包清空（条目极轻，清空比重排便宜）。 */
    private const val CHAIN_METHOD_MEMO_MAX_ENTRIES = 256

    /** 测试缝（T-PerfSweep36 券02）：计算体执行次数——同修改计数内的重复询问应命中 memo 不再执行。 */
    internal var chainMethodMemoComputeCountForTest: Int = 0

    /** 测试缝（T-PerfSweep36 券02）：清空 memo 与计数（`BasePlatformTestCase` 复用 project 会跨用例串缓存）。 */
    internal fun resetChainMethodMemoForTest() {
        synchronized(chainMethodMemoLock) { chainMethodMemo.clear() }
        chainMethodMemoComputeCountForTest = 0
    }

    /**
     * T-ServiceJoinWrapperPreview（D256 M1）：Wrapper 类型识别——先走浅层白名单
     * （[detectWrapperType]，命中时零额外成本），未命中时按**父链**识别，覆盖自研子类
     * （`CustomJoinWrapper extends ... -> MPJLambdaWrapper`）。
     *
     * 性能红线（M10）：只有简单名以 `Wrapper` / `Join` / `Chain` 结尾才 resolve（O(1) 文本前门），
     * 其余类型直接返回 null——gutter / 预览每次判型都会经过这里，不能对任意类型做 `resolve()`。
     * 与 [WrapperAnchorDetector] 的 `BATCH_CHAIN_COLLISION_NAMES` 例外同款口径：名字前门 + 类级缓存。
     *
     * 接入范围：仅预览定位链路（[buildChain] 三顺位、[isWrapperVariable]、内联 new 判定）；
     * [detectWrapperType] 保持浅层语义，供补全 / 锚点快速路径复用。
     */
    internal fun detectWrapperTypeDeep(type: PsiType?): WrapperType? {
        detectWrapperType(type)?.let { return it }
        val className = (type as? PsiClassType)?.className ?: return null
        if (!looksLikeWrapperName(className)) return null
        return runCatching { wrapperTypeFromSuperChain(type) }.getOrNull()
    }

    /** 名字前门：只对「像 Wrapper 的简单名」付出 resolve 成本（见 [detectWrapperTypeDeep]）。 */
    private fun looksLikeWrapperName(simpleName: String): Boolean =
        simpleName.endsWith("Wrapper") || simpleName.endsWith("Join") || simpleName.endsWith("Chain")

    /**
     * 沿 `PsiClass.superTypes` 递归识别 Wrapper 家族（深度上限 [WRAPPER_SUPER_CHAIN_MAX_DEPTH]）。
     * `superTypes` 同时含 extends 类与 implements 接口，故「自研类继承自研抽象类、抽象类实现
     * MPJ 接口」这类链路可见。resolve 失败按未命中处理（[runCatching]，索引未就绪不抛）。
     * 结果按类缓存（含否定结果），见 [wrapperSuperChainCache]。
     */
    private fun wrapperTypeFromSuperChain(type: PsiType?): WrapperType? {
        val root = (type as? PsiClassType)?.resolve() ?: return null
        synchronized(wrapperSuperChainCacheLock) {
            wrapperSuperChainCache[root]?.let { return it.orElse(null) }
        }
        val result = runCatching { classifySuperChain(root) }.getOrNull()
        synchronized(wrapperSuperChainCacheLock) {
            wrapperSuperChainCache[root] = Optional.ofNullable(result)
        }
        return result
    }

    /**
     * 收集 root 自身与全部祖先/接口（canonicalText + 简单名），按固定优先级判定：
     *  1. 任一祖先/接口 canonicalText 以 `com.github.yulichang.` 开头 → [WrapperType.MPJ_LAMBDA]；
     *  2. 接口同名组合 `QueryJoin` + (`Chain` | `SelectWrapper` | `MPJBaseJoin`) → MPJ_LAMBDA
     *     （复制改名内部库的兜底；单个 `Query` / `Chain` 属泛名，不认）；
     *  3. 命中 `com.baomidou.mybatisplus.` 的 `*Wrapper` / `*Abstract*` → MP 家族确认，细分：
     *     链上有简单名含 `Join` → MPJ_LAMBDA；含 `Lambda` → [WrapperType.LAMBDA_QUERY]；否则 [WrapperType.QUERY]；
     *  4. 全落空 → null。
     *
     * 第 2 步先于第 3 步：用户自研最底层 `Wrapper`（F12/F14）若 `implements com.baomidou...Wrapper`，
     * 仅按 MP 家族细分只能得到 QUERY，会丢掉联表语义；而 `QueryJoin` + `Chain`/`SelectWrapper`
     * 组合是该内部库确认联表家族的更强证据。第 3 步细分按 `Join` 优先于 `Lambda`
     * （用户链上 `AbstractLambdaJoinBaseWrapper` 两者都含，Join 才是家族信号）。
     */
    private fun classifySuperChain(root: PsiClass): WrapperType? {
        val ancestors = mutableListOf<Pair<String, String?>>()
        collectSuperChain(root, 0, HashSet(), ancestors)
        val simpleNames = ancestors.mapNotNull { it.second }.toSet()
        if (ancestors.any { it.first.startsWith(MPJ_FQN_PREFIX) }) return WrapperType.MPJ_LAMBDA
        val interfaceCombo = simpleNames.contains("QueryJoin") &&
            (simpleNames.contains("Chain") ||
                simpleNames.contains("SelectWrapper") ||
                simpleNames.contains("MPJBaseJoin"))
        if (interfaceCombo) return WrapperType.MPJ_LAMBDA
        val hasMpFamily = ancestors.any { (canonical, simple) ->
            canonical.startsWith(MP_FQN_PREFIX) &&
                simple != null && (simple.contains("Wrapper") || simple.contains("Abstract"))
        }
        if (!hasMpFamily) return null
        return when {
            simpleNames.any { it.contains("Join") } -> WrapperType.MPJ_LAMBDA
            simpleNames.any { it.contains("Lambda") } -> WrapperType.LAMBDA_QUERY
            else -> WrapperType.QUERY
        }
    }

    /**
     * DFS 收集 root 及其祖先/接口（含 resolve 失败父类型的**文本** canonicalText / 简单名——
     * 源码里的名字仍可为接口同名组合提供线索）。
     *
     * @param depth 当前节点深度（root = 0）；达到 [WRAPPER_SUPER_CHAIN_MAX_DEPTH] 后不再展开
     */
    private fun collectSuperChain(
        clazz: PsiClass,
        depth: Int,
        visited: MutableSet<PsiClass>,
        out: MutableList<Pair<String, String?>>,
    ) {
        if (visited.size >= WRAPPER_SUPER_CHAIN_MAX_NODES) return
        if (!visited.add(clazz)) return
        val simpleName = clazz.name
        out += (runCatching { clazz.qualifiedName }.getOrNull() ?: simpleName ?: "") to simpleName
        if (depth >= WRAPPER_SUPER_CHAIN_MAX_DEPTH) return
        clazz.superTypes.forEach { superType ->
            val canonical = runCatching { superType.canonicalText }.getOrNull()
            if (canonical != null) out += canonical to (superType as? PsiClassType)?.className
            val resolved = runCatching { superType.resolve() }.getOrNull() ?: return@forEach
            collectSuperChain(resolved, depth + 1, visited, out)
        }
    }

    /**
     * D256 M1 规则 4：**链方法启发**——父链完全接不到 MP/MPJ（内部复制改名库、依赖未索引）时的最后兜底。
     *
     * 判据（严格，只在前置名字前门 `*Wrapper` / `*Join` / `*Chain` 命中后执行）：
     *  - 链（**初始化表达式 + 变量引用上的分步调用**，如 `w = new X(); w.leftJoin(...)`）含任一联表方法
     *    （`leftJoin`/`rightJoin`/`innerJoin`/`selectAs`/`selectCollection`/`on`）→ MPJ_LAMBDA；
     *  - 否则链非空、**每个**方法名都在已知条件/结构方法集合内，且该变量被已知 MP 消费方法
     *    （`selectList`/`list`/`page` 等，receiver 属 MP Service/Mapper 家族）引用 → LAMBDA_QUERY；
     *  - 其它（链上有未知方法名 / 无消费引用）→ null，宁可不识别不可误判。
     *
     * 成本：只在名字前门命中且父链失败的兜底路径执行；需要一次 `ReferencesSearch` 收集分步调用
     * （用户现场 `w = new CustomJoinWrapper<>(); w.eq(...)` 的链在后续语句，只看 initializer 会漏）。
     * 与 [WrapperAnchorDetector] 的 `BATCH_CHAIN_COLLISION_NAMES` 变量 resolve 同款文档化例外；
     * 预览链路 [buildChain] 本就要为同一变量做一次引用扫描，实际增量有限。
     *
     * T-PerfSweep36 券02：gutter 快趟（[WrapperAnchorDetector.anchorElement] 场景 B）经
     * [isWrapperVariable] 对前门命中变量每个 daemon 趟都会走到这里，引用搜索从「预览一次」
     * 变成「每趟重付」——现按 variable + psiModCount 加短期 memo（形态与失效策略见
     * [chainMethodMemo]），daemon 趟只在 PSI 变化后的第一趟付费，其余趟命中缓存。
     */
    private fun wrapperTypeFromChainMethods(variable: PsiVariable): WrapperType? {
        // T-PerfSweep36 券02：先查变量级 memo（命中即免掉 ReferencesSearch + initializer 遍历）。
        // 取不到项目（纯单测/无 PSI 上下文）或读不到计数 ⇒ 无失效基准，退化为不缓存直接算。
        val psiModCount = runCatching {
            com.intellij.psi.util.PsiModificationTracker.getInstance(variable.project).modificationCount
        }.getOrNull() ?: return computeWrapperTypeFromChainMethods(variable)
        synchronized(chainMethodMemoLock) {
            chainMethodMemo[variable]?.let { entry ->
                if (entry.psiModCount == psiModCount) return entry.type
            }
        }
        val result = computeWrapperTypeFromChainMethods(variable)
        chainMethodMemoComputeCountForTest++
        synchronized(chainMethodMemoLock) {
            if (chainMethodMemo.size >= CHAIN_METHOD_MEMO_MAX_ENTRIES) chainMethodMemo.clear()
            chainMethodMemo[variable] = ChainMethodMemoEntry(psiModCount, result)
        }
        return result
    }

    /** [wrapperTypeFromChainMethods] 的计算体（memo 未命中时执行；T-PerfSweep36 券02 拆出）。 */
    private fun computeWrapperTypeFromChainMethods(variable: PsiVariable): WrapperType? {
        val methodNames = mutableSetOf<String>()
        // ① 初始化表达式内的链（`new X().eq(...)` / `Wrappers.lambdaQuery()...`）
        variable.initializer?.let { init ->
            runCatching { ArgResolver.collectChainFromInitializer(init) }.getOrNull()
                ?.mapNotNullTo(methodNames) { it.methodExpression.referenceName }
        }
        // ② 变量引用上的分步调用（`w.eq(...)` / `w.leftJoin(...)`）——现场主形态
        runCatching {
            ReferencesSearch.search(variable).forEach { ref ->
                val refExpression = ref.element as? PsiReferenceExpression ?: return@forEach
                val call = generateSequence(refExpression.parent) { it.parent }
                    .filterIsInstance<PsiMethodCallExpression>()
                    .firstOrNull() ?: return@forEach
                if (call.methodExpression.qualifierExpression === refExpression) {
                    call.methodExpression.referenceName?.let { methodNames += it }
                }
            }
        }
        if (methodNames.isEmpty()) return null
        if (methodNames.any { it in JOIN_CHAIN_METHOD_NAMES }) return WrapperType.MPJ_LAMBDA
        if (!methodNames.all { it in CONDITION_CHAIN_METHOD_NAMES }) return null
        return if (isReferencedByMpConsumer(variable)) WrapperType.LAMBDA_QUERY else null
    }

    /** 变量是否被已知 MP 消费方法引用（实参位置 + receiver 属 MP 家族）——规则 4 第二半的证据门。 */
    private fun isReferencedByMpConsumer(variable: PsiVariable): Boolean = runCatching {
        ReferencesSearch.search(variable).any { ref ->
            val refExpression = ref.element as? PsiReferenceExpression ?: return@any false
            val call = consumerCallOf(refExpression) ?: return@any false
            call.methodExpression.referenceName in MP_CONSUMER_METHOD_NAMES &&
                BatchOperationConverter.hasMpCrudReceiver(call)
        }
    }.getOrDefault(false)

    /** 联表链方法（规则 4 第一判据）：出现任一即视为 MPJ 语义。 */
    private val JOIN_CHAIN_METHOD_NAMES: Set<String> = setOf(
        "leftJoin", "rightJoin", "innerJoin", "fullJoin", "join",
        "selectAs", "selectAsClass", "selectCollection", "selectAssociation", "on",
    )

    /**
     * 已知条件 / 结构方法（规则 4 第二判据的闭集）：链上方法名全落此集合、且被 MP 消费方法引用，
     * 才认作普通 lambda wrapper。**不做「未知方法也算」**——那是误判源头。
     */
    private val CONDITION_CHAIN_METHOD_NAMES: Set<String> = setOf(
        "eq", "ne", "gt", "ge", "lt", "le", "like", "notLike", "likeLeft", "likeRight",
        "notLikeLeft", "notLikeRight", "in", "notIn", "between", "notBetween", "isNull", "isNotNull",
        "orderBy", "orderByAsc", "orderByDesc", "groupBy", "having", "exists", "notExists",
        "and", "or", "nested", "not", "func", "last", "set", "select", "selectAll", "distinct",
        "selectCount", "selectSum", "selectMax", "selectMin", "selectAvg",
        "eqSql", "gtSql", "geSql", "ltSql", "leSql", "inSql", "notInSql", "apply", "comment",
        // D264 集成期补全（CI 分片实测回归）：UPDATE 族的官方赋值方法全集。
        // 缺了它们，修 4 的 `isPseudoConditionCall` 会把它们当伪条件剔除——而 `LambdaUpdateConverter` /
        // `UpdateJoinConverter` 明明支持（前者 SET_METHODS 五个、后者含 setApply/setUpdateEntity*/setAlias
        // 共九个），产物退化成 `SET status = 2`（少了 `updated_at = now()`）或整段 SET 为空。
        "setSql", "setIncrBy", "setDecrBy", "setIfExists",
        "setApply", "setUpdateEntity", "setUpdateEntityAndNull", "setAlias",
        // D264 集成期补全（第二轮 CI 实测：分片 2/3/4 共 13 例红）：MPJ 逻辑删除控制族、UNION 族、
        // xbatis 结构族、分页结构族。它们是**链上语义已知的方法**，`QueryWrapperParser` 的静默白名单
        // （修 5）已收录，但修 4 的收集侧白名单没同步——链式写法下 qualifier 是方法调用、类型兜底失效，
        // 于是被当伪条件剔除：
        //   - `disableLogicDel` 族被剔 → 逻辑删除仍注入（`WHERE t.id = 1001 AND t.deleted = 0` 而期望无 deleted）
        //   - `union`/`unionAll` 被剔 → UNION 片段丢
        //   - xbatis `QueryChain.of(...)` 链断
        // 修法口径：白名单必须与 `QueryWrapperParser` 的静默白名单同源，
        // 由 `PsiConditionWhitelistCoverageGuardTest` 双向对账兜住。
        "disableLogicDel", "enableLogicDel", "disableSubLogicDel", "enableSubLogicDel",
        "logicDelToOn", "logicDelToWhere",
        "union", "unionAll", "fill", "setTableName", "pageByMain",
        "from", "around", "deleteAll",
    )

    /**
     * MP 消费方法（规则 4 第二判据的消费侧门）。
     *
     * 含 **MPJ join 消费族**（`selectJoin*`）：用户现场的 wrapper 只被
     * `repository.selectJoinList(Dto.class, w)` 消费，漏掉这一族会让规则 4 在自研封装场景失效
     * （D256 实施期实测：`WrapperTypeSuperChainTest` 绿而 `CustomWrapperServicePreviewTest` 四条红）。
     */
    private val MP_CONSUMER_METHOD_NAMES: Set<String> = setOf(
        "selectList", "selectOne", "selectMaps", "selectObjs", "selectById", "selectCount", "selectPage",
        "list", "listByIds", "getOne", "getById", "getOptById", "page", "one", "oneOpt", "count",
        "remove", "delete", "update",
        "selectJoinList", "selectJoinOne", "selectJoinMap", "selectJoinCount",
        "selectJoinMaps", "selectJoinMapsPage", "selectJoinPage",
    )

    /**
     * 从 Wrapper 泛型参数解析实体类：`LambdaQueryWrapper<DeviceInfoEntity>` → PsiClass。
     */
    private fun resolveEntityClass(type: PsiType?): PsiClass? {
        val classType = type as? PsiClassType ?: return null
        val parameters = classType.parameters
        if (parameters.isEmpty()) return null
        val entityType = parameters[0] as? PsiClassType ?: return null
        // PsiTypeParameter 守卫（XB/M44）：LightPlatform/stub 下 `QueryChain<T>` 的泛型参数可能
        // 仍为类型形参 T（未被推断替换），resolve() 返回 PsiTypeParameter（PsiClass 子类）——
        // 若当实体解析，表名推断成 "t"、列清单为空（宁可不识别不可出错误 SQL）
        return entityType.resolve()?.takeIf { it !is PsiTypeParameter }
    }

    /**
     * 从 Wrapper 类型解析 (实体类, 类型参数类名)。
     *
     * 实体类可能不可解析（如粘贴片段无实体类定义）：此时类型参数类名仍可获取，
     * 供 [resolveTableInfo] 按命名策略兜底推断表名。
     */
    private fun entityInfoFromType(type: PsiType?): Pair<PsiClass?, String?> {
        val classType = type as? PsiClassType ?: return null to null
        val param = classType.parameters.firstOrNull() as? PsiClassType
        return param?.resolve() to param?.className
    }

    /**
     * 实体 → 表信息：XB（M44）与 MP 两条解析轨道的**单点**分派。
     *
     * T-RawWrapperEntity P1：声明路径与形参回推路径必须走同一口径——否则回推到的 xbatis 链会掉进
     * MP 的 @TableName 解析器（xbatis 用 @Table），表名凭空变空。
     */
    private fun tableInfoFor(
        wrapperType: WrapperType,
        entityClass: PsiClass?,
        typeArgName: String?,
        project: Project?,
    ): TableInfo? = when (wrapperType) {
        WrapperType.XBATIS -> resolveTableInfoForXbatis(entityClass, typeArgName, project)
        else -> resolveTableInfo(entityClass, typeArgName, project)
    }

    /** T-RawWrapperEntity P1：形参回推命中的一组事实（表 + 来历）。 */
    private class ParamEntityHit(val table: TableInfo?, val origin: WrapperEntityOrigin)

    /**
     * T-RawWrapperEntity P1（D331-D3 / T4 实体回推）：从**消费方法形参**的泛型回推实体。
     *
     * 用户原形（FR-0055）：
     * ```java
     * QueryWrapper queryWrapper = new QueryWrapper();   // 声明裸、构造也裸——泛型只写在消费侧
     * queryWrapper.le("pr.date", date);
     * mapper.search(queryWrapper);
     * // List<Map> search(@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper);
     * ```
     * 运行时 MyBatis-Plus 正是按 `search` 的形参泛型取表，所以「从形参回推」不是猜，是**对齐运行时**。
     *
     * 三道门（宁可不识别，不可出错误 SQL）：
     *  1. **形参类型必须是 MP Wrapper**（[detectWrapperTypeDeep]：类名白名单 + 父链，命中白名单时零 resolve）——
     *     `Map` / `Object` / `List` 这类泛型容器上的第一个类型实参是**载荷类型**不是实体，放进来会推出
     *     `FROM string` / `FROM object` 这种错表；
     *  2. **类型实参必须已绑定**（不是 [PsiTypeParameter]）——泛型基类/接口上的 `Wrapper<T>` 未经代换，
     *     把 `T` 当实体会推出表名 `t`（与 [resolveEntityClass] 的类型形参守卫同款）；
     *  3. **方法名不设门**：证据是形参类型本身，不是方法名——用户的 `search` 不在任何消费方法名集合里，
     *     按方法名设门就正好把它挡在外面（这正是本条反馈的原始形态）。
     *
     * 只在**实体解析已失败**时调用（调用点在 buildChain 的引用遍历里由 `declaredTable == null` 守门），
     * 正常链路零成本。
     *
     * @param call 消费调用（wrapper 作为它的实参）
     * @param ref  该 wrapper 的那处引用（定位它落在第几个实参 → 取对应形参）
     */
    private fun consumedParamEntity(
        call: PsiMethodCallExpression,
        ref: PsiReferenceExpression,
        wrapperType: WrapperType,
        project: Project?,
    ): ParamEntityHit? {
        val method = runCatching { call.methodExpression.resolve() }.getOrNull() as? PsiMethod ?: return null
        val args = call.argumentList.expressions
        // 引用所在实参下标（`search(dto, qw)` 取 1；引用自身或嵌在实参子树里都算）
        val index = args.indexOfFirst { it === ref || PsiTreeUtil.isAncestor(it, ref, false) }
        if (index < 0) return null
        val parameter = method.parameterList.parameters.getOrNull(index) ?: return null
        val paramType = parameter.type as? PsiClassType ?: return null
        if (detectWrapperTypeDeep(paramType) == null) return null
        val typeArg = paramType.parameters.firstOrNull() as? PsiClassType ?: return null
        val resolvedEntity = runCatching { typeArg.resolve() }.getOrNull()
        if (resolvedEntity is PsiTypeParameter) return null
        return ParamEntityHit(
            table = tableInfoFor(wrapperType, resolvedEntity, typeArg.className, project),
            origin = WrapperEntityOrigin(
                methodName = call.methodExpression.referenceName ?: "",
                paramTypeText = paramType.presentableText,
                entityName = typeArg.className,
                line = lineNumberOf(call),
                fileName = call.containingFile?.name ?: "",
            ),
        )
    }

    /** 元素所在行号（1-based）；文档不可得返回 0（不显示「第 0 行」这种噪声）。 */
    private fun lineNumberOf(element: PsiElement): Int = runCatching {
        val file = element.containingFile ?: return@runCatching 0
        val document = PsiDocumentManager.getInstance(element.project).getDocument(file) ?: return@runCatching 0
        document.getLineNumber(element.textRange.startOffset) + 1
    }.getOrDefault(0)

    /**
     * 解析实体表信息；实体类不可解析时，用类型参数类名按命名策略推断表名
     * （列名由 getter → 命名策略兜底，见 [cn.song.mybatisplus.visualizer.psi.ArgResolver.resolveLambdaColumn]）。
     * T-M19.4：兜底推断走统一入口（策略 + 修饰链，全局语义，与 [EntityResolver.resolve] 一致）。
     *
     * @param project 调用方 PSI 元素所属项目（T-TS-07）；null = 未提供，兜底推断沿用
     *   「首个打开项目」的既有语义（纯单测/无 PSI 上下文）
     */
    private fun resolveTableInfo(
        entityClass: PsiClass?,
        typeArgName: String?,
        project: Project? = null,
    ): TableInfo? {
        entityClass?.let { return EntityResolver().resolve(it) }
        val name = typeArgName ?: return null
        return TableInfo(
            entityClassName = name,
            tableName = EntityResolver.inferDecoratedTableName(name, project),
            columns = emptyList(),
        )
    }
}

