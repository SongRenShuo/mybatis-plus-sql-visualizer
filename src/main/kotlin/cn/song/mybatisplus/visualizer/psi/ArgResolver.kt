package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassObjectAccessExpression
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiExpressionList
import com.intellij.psi.PsiLambdaExpression
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiMethodReferenceExpression
import com.intellij.psi.PsiNewExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.PsiPolyadicExpression
import com.intellij.psi.PsiPrefixExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiType
import com.intellij.psi.util.PsiTreeUtil

/**
 * 实参解析器：把 Wrapper 方法实参 [PsiExpression] 解析为 [WrapperArg]。
 *
 * 处理四种实参：
 *  - 方法引用 `Entity::getXxx` → [WrapperArg.ColumnArg]（列引用，F-13 Lambda 解析）
 *  - 字面量 / 变量 / 表达式 → [WrapperArg.ValueArg]（[ExpressionEvaluator] 求值）
 *  - Lambda `w -> w.eq(...)` → [WrapperArg.NestedArg]（and/or 嵌套，递归解析）
 *  - 其他（new 表达式、集合等）→ [WrapperArg.ValueArg] 占位
 */
object ArgResolver {

    /**
     * 解析单个实参表达式。
     *
     * @param expression     实参（PSI 表达式）
     * @param table          实体表信息（解析 Lambda 列引用用，可为 null）
     * @param entityClass    外层实体类名（嵌套链填充用，可为 null）
     * @param asAlias        true 表示该位置是 MPJ selectAs 的目标 VO 字段（方法引用 → [WrapperArg.AliasArg]，
     *                       保留驼峰属性名作别名，不做 snake_case 列名转换）
     * @param resolveVariables 变量求值开关（M14.6「替换 ? 占位符」配置）：false 时跳过
     *                         [ExpressionEvaluator] 变量追踪，可静态求值的变量也渲染为 `?`；
     *                         字面量（代码直接写的常量）恒内联，不受此开关影响
     * @return WrapperArg 模型
     */
    fun resolve(
        expression: PsiExpression,
        table: TableInfo?,
        entityClass: String?,
        asAlias: Boolean = false,
        resolveVariables: Boolean = true,
    ): WrapperArg {
        // selectAs(Entity::getX, VO::getY)：第二参方法引用 → 目标 VO 属性名（别名）+ 返回类型
        if (asAlias && expression is PsiMethodReferenceExpression) {
            val name = expression.referenceName ?: return WrapperArg.ValueArg(SqlValue.Placeholder(expression.text))
            val property = NamingStrategy.getterToProperty(name)
            // Extract return type for diagram column type display
            val returnType = (expression.functionalInterfaceType as? PsiClassType)?.parameters?.firstOrNull()?.canonicalText
            return if (property != null) {
                WrapperArg.AliasArg(property, returnType)
            } else {
                WrapperArg.ValueArg(SqlValue.Placeholder(expression.text))
            }
        }
        return when (expression) {
        // Lambda 方法引用：Entity::getXxx → 列引用
        is PsiMethodReferenceExpression ->
            WrapperArg.ColumnArg(resolveLambdaColumn(expression, table))

        // MPJ on(col1, col2)：两列比较实参（F-11）
        is PsiMethodCallExpression -> resolveMethodCallArg(expression, table, resolveVariables)

        // 字面量：直接求值（不受「替换 ? 占位符」开关影响，代码常量恒内联）
        is PsiLiteralExpression ->
            WrapperArg.ValueArg(ExpressionEvaluator.evaluate(expression))

        // Lambda 表达式体：and(w -> w.eq(...)) → 嵌套链
        is PsiLambdaExpression ->
            WrapperArg.NestedArg(resolveNestedLambda(expression, table, entityClass))

        // 变量 / 算术 / new 表达式：求值为字面量或占位符（开关关闭时恒为占位符）
        else ->
            resolveValueArg(expression, resolveVariables)
        }
    }

    /**
     * D315：形参 → 调用点实参的**一层**替换（列位与值位共用）。
     *
     * 为什么需要它：跨方法展开把 helper 方法体里的条件调用搬进主链时，条件实参常常正是 helper 的形参
     * （`applyNotIn(wrapper, Entity::getStationId, arr)` 的 `column` / `values`），
     * 没有替换表时 `SFunction` 形参求不出列，条件整条丢（RQ9 的 `notIn` 只留 warning）。
     *
     * 口径（计划 §一 第 4 条 + 风险 R1）：
     *  - 判据是 [PsiParameter] **身份**，不是名字——helper 内同名局部变量、别的方法同名形参都不会被换掉；
     *  - 只做一层：替换结果本身还是形参时不再追（实参是上层形参的情形已在建表时就地展开，
     *    见 `WrapperLocator.paramSubstitutions`），避免把嵌套工具类的形参链无限卷进来；
     *  - 集合字面量包装（`Arrays.asList(values)` / `List.of(values)`）再下钻一层取元素位：
     *    否则值位占位符会写上 helper 的形参名（调用点根本不存在这个名字，比不显示更误导）。
     *
     * @param expression 实参表达式
     * @param substitutions 形参替换表（空表 = 无跨方法上下文，原样返回——既有调用点零影响）
     */
    internal fun substituteParameter(
        expression: PsiExpression,
        substitutions: Map<PsiParameter, PsiExpression>,
    ): PsiExpression {
        if (substitutions.isEmpty()) return expression
        substitutedReference(expression, substitutions)?.let { return it }
        val call = expression as? PsiMethodCallExpression ?: return expression
        if (!isCollectionLiteralFactory(call)) return expression
        val element = call.argumentList.expressions.singleOrNull() ?: return expression
        return substitutedReference(element, substitutions) ?: expression
    }

    /** 表达式是**裸形参引用**且命中替换表时返回调用点实参；否则 null。 */
    private fun substitutedReference(
        expression: PsiExpression,
        substitutions: Map<PsiParameter, PsiExpression>,
    ): PsiExpression? {
        val reference = expression as? PsiReferenceExpression ?: return null
        // 带 qualifier 的引用（`this.x` / `holder.x`）不是形参本身，无需 resolve
        if (reference.qualifierExpression != null) return null
        val target = runCatching { reference.resolve() }.getOrNull() as? PsiParameter ?: return null
        return substitutions[target]
    }

    /**
     * 非字面量实参求值（M14.6）：resolveVariables=false 时跳过变量追踪，直接渲染 `?`（保留表达式原文作 source）。
     */
    private fun resolveValueArg(expression: PsiExpression, resolveVariables: Boolean): WrapperArg =
        WrapperArg.ValueArg(
            if (resolveVariables) ExpressionEvaluator.evaluate(expression)
            else SqlValue.Placeholder(expression.text),
        )

    /**
     * 解析方法调用实参：MPJ 的 `on(col1, col2)` → [WrapperArg.OnConditionArg]。
     * 其他方法调用（如集合工具调用）→ 占位符（受 resolveVariables 开关控制）。
     */
    private fun resolveMethodCallArg(call: PsiMethodCallExpression, table: TableInfo?, resolveVariables: Boolean): WrapperArg {
        val methodName = call.methodExpression.referenceName
        if (methodName == ON_METHOD) {
            val args = call.argumentList.expressions
            if (args.size >= 2) {
                val left = (args[0] as? PsiMethodReferenceExpression)?.let { resolveLambdaColumn(it, table) }
                val right = (args[1] as? PsiMethodReferenceExpression)?.let { resolveLambdaColumn(it, table) }
                if (left != null && right != null) {
                    return WrapperArg.OnConditionArg(left, right)
                }
            }
        }
        return resolveValueArg(call, resolveVariables)
    }

    /** MPJ on 函数名。 */
    private const val ON_METHOD = "on"

    // ------------------------------------------------------------------
    // Lambda 方法引用 → 列
    // ------------------------------------------------------------------

    /**
     * 解析 `Entity::getXxx` / `Entity::isXxx` 方法引用为列引用。
     *
     * getter 名 → 属性名（[NamingStrategy.getterToProperty]，与 MyBatis `PropertyNamer` 同规则）
     * → 查实体字段映射；无实体信息时按命名策略兜底推断。
     */
    private fun resolveLambdaColumn(methodRef: PsiMethodReferenceExpression, table: TableInfo?): ColumnRef {
        val methodName = methodRef.referenceName ?: return ColumnRef(columnName = methodRef.text)
        val propertyName = NamingStrategy.getterToProperty(methodName)
            ?: return ColumnRef(columnName = methodName)

        // 优先从实体字段映射取列名
        val mapped = table?.columnByField(propertyName)?.columnName
        val columnName = mapped ?: NamingStrategy.toSnakeCase(propertyName)

        // 提取方法引用接收者实体类名（用于 selectAs 图表列归属推断）
        val entityClass = (methodRef.qualifiedName?.substringBefore("::") ?: methodRef.firstChild?.text)

        return ColumnRef(columnName = columnName, entityClass = entityClass)
    }

    // ------------------------------------------------------------------
    // Lambda 体 → 嵌套调用链
    // ------------------------------------------------------------------

    /**
     * 嵌套 lambda 的最大祖先层数：超过即不再展开（配合逐层递归构成双保险，防病态嵌套栈溢出）。
     * 与 `WRAPPER_SUPER_CHAIN_MAX_DEPTH`（类型父链语义）无关，故意独立成常量。
     */
    private const val NESTED_LAMBDA_MAX_DEPTH = 5

    /**
     * 解析 `and(w -> w.eq(...).like(...))` 的 Lambda 体为嵌套调用链。
     *
     * 支持两种体：
     *  - 表达式体（方法调用链）：直接收集链
     *  - 代码块体：只收「qualifier 落在本 lambda 形参（或其直接别名）上的调用」，见 [collectBlockBodyCalls]
     *
     * D316：体内「把形参继续交给工具方法」的调用（`x -> helper.applyStationOnBase(x, id)`）
     * 在收完体调用后按 [WrapperLocator.expandLambdaHelperFlows] 展开并与体调用合并——
     * 展开与 `WrapperLocator.collectWrapperFlow` 同源（同一实参判据、同一深度/环防护），本函数不另立判据。
     */
    private fun resolveNestedLambda(lambda: PsiLambdaExpression, table: TableInfo?, entityClass: String?): WrapperChain {
        val empty = WrapperChain(WrapperType.NESTED, entityClass, emptyList())
        // 深度防护先于任何 resolve：超限直接放弃展开，深嵌套上不做无效的引用解析
        if (lambdaAncestorDepth(lambda) > NESTED_LAMBDA_MAX_DEPTH) return empty
        val body = lambda.body ?: return empty

        val directCalls = when (body) {
            // 表达式体：w.eq(...).like(...)
            is PsiMethodCallExpression -> collectCallChain(body)

            // 代码块体：只收「属于本 lambda 的顶层语句链」（T-HiddenBugPerfScan 券 A 的语义已内聚到
            // collectBlockBodyCalls / BlockBodyScan：遍历时整棵跳过嵌套 lambda 子树，只登记
            // qualifier 命中本 lambda 形参/别名的链尾，链尾再回溯整链——故此处只需一条委托）。
            else -> collectBlockBodyCalls(lambda, body)
        }

        // D316：lambda 体内的 helper 调用展开。helper 调用本身**不是条件**——表达式体里它已经被
        // collectCallChain 当成链收进来了（那正是 D316 的现状：`applyStationOnBase` 挂在 warning 里），
        // 这里按 PSI 身份剔除，避免既渲染成「未知链方法」又展开出真正的条件。
        val expansions = WrapperLocator.expandLambdaHelperFlows(lambda)
        val helperSites = expansions.mapTo(mutableSetOf()) { it.helperCall }

        // 合并：以「体调用的自身位置 / 展开调用的 helper 调用点位置」为逻辑序（两者同属 lambda 所在文件，
        // 与 WrapperLocator 用 orderOffset 而非调用自身偏移的理由一致），再按 (文件, 起止偏移) 去重（计划 R2）。
        val merged = mutableListOf<NestedCallEntry>()
        directCalls.filterNot { it in helperSites }.forEach {
            merged += NestedCallEntry(it.textRange.startOffset, it, emptyMap())
        }
        expansions.forEach {
            merged += NestedCallEntry(it.helperCall.textRange.startOffset, it.call, it.substitutions)
        }
        val wrapperCalls = merged
            .distinctBy { Triple(it.call.containingFile, it.call.textRange.startOffset, it.call.textRange.endOffset) }
            .sortedBy { it.order }
            .map { toWrapperCall(it.call, table, entityClass, substitutions = it.substitutions) }
        return WrapperChain(WrapperType.NESTED, entityClass, wrapperCalls)
    }

    /** 嵌套链合并用的条目：逻辑序（[order]）+ 调用 + 该调用携带的形参替换表（D315/D316 共用）。 */
    private class NestedCallEntry(
        val order: Int,
        val call: PsiMethodCallExpression,
        val substitutions: Map<PsiParameter, PsiExpression>,
    )

    /** lambda 的祖先 lambda 层数（顶层 lambda 为 0）。 */
    private fun lambdaAncestorDepth(lambda: PsiLambdaExpression): Int {
        var depth = 0
        var cursor: PsiElement? = lambda.parent
        while (cursor != null) {
            if (cursor is PsiLambdaExpression) depth++
            cursor = cursor.parent
        }
        return depth
    }

    /**
     * 代码块体 lambda 的条件收集（D264 修 7 / L11）。
     *
     * 旧实现对块内**所有**方法调用无差别入链：`trim()` / `log.info(...)` 这类非 wrapper 调用
     * 也会变成 `WrapperCall`——下游按方法名分派，一旦撞上 `select` / `last` / `apply` 这类
     * MP 条件名，就会渲染出语义完全错误的 SQL（比丢弃更坏），其余则静默丢弃。
     *
     * 现按「qualifier 落在本 lambda 形参（或其直接别名）」筛选，成本口径：
     *  - 单遍 PSI 子节点遍历边遍历边筛，不做「全量收集 → 逐个 resolve → 过滤」；
     *  - 语法前门：qualifier 必须是**裸引用**且名字命中本 lambda 形参名（字符串比较），
     *    不命中立即返回、**不触发 resolve**——`log.info(...)`（名字 `log` 非形参）与
     *    `trim()`（无 qualifier）都在这一层被挡掉；
     *  - 命中的名字按名缓存 resolve 结论：同一 lambda 内一个名字最多 resolve 一次；
     *  - 跳过嵌套 lambda 子树：其条件由 [resolveNestedLambda] 递归解析为独立 NestedArg，
     *    本层再收一遍会造成重复条件（同族修复见 collectChainFromInitializer 的既有防线）；
     *  - 只取链尾再回溯整链：`x.eq(a).ne(b)` 的 `eq` 由 [collectCallChain] 补齐，不重复计。
     */
    private fun collectBlockBodyCalls(lambda: PsiLambdaExpression, body: PsiElement): List<PsiMethodCallExpression> {
        val paramByName = lambda.parameterList.parameters
            .mapNotNull { parameter -> parameter.name?.let { it to parameter } }
            .toMap()
        if (paramByName.isEmpty()) return emptyList()
        val scan = BlockBodyScan(paramByName)
        scan.visit(body)
        return scan.chainTails.sortedBy { it.textOffset }.flatMap { collectCallChain(it) }
    }

    /**
     * 块体遍历状态：形参名 → resolve 结论缓存、形参直接别名集合、命中的链尾。
     *
     * 独立成类只为把可变状态圈在单次 lambda 解析内（不跨 lambda 复用缓存——
     * 同名形参在不同 lambda 里可以指向不同参数，跨用会误判）。
     */
    private class BlockBodyScan(private val paramByName: Map<String, PsiParameter>) {

        /** 命中「qualifier 是形参（或别名）」的链尾调用（源码顺序在调用方排）。 */
        val chainTails = mutableListOf<PsiMethodCallExpression>()

        /** 形参名 → 该名字的裸引用是否真的解析到本 lambda 形参（每个名字最多 resolve 一次）。 */
        private val resolvedParams = HashMap<String, Boolean>()

        /** 块内形参直接别名（`Wrapper w2 = x;` 的 `w2`）——纯语法判定，不 resolve。 */
        private val aliasNames = mutableSetOf<String>()

        /** 单遍子节点遍历：lambda 子树整棵跳过，其余容器递归。 */
        fun visit(element: PsiElement) {
            var child = element.firstChild
            while (child != null) {
                when {
                    // 嵌套 lambda：条件归属它自己的 NestedArg，本层不重复收集
                    child is PsiLambdaExpression -> Unit

                    child is PsiLocalVariable -> {
                        registerAlias(child)
                        visit(child)
                    }

                    child is PsiMethodCallExpression -> {
                        if (isChainTail(child) && isParamRooted(child)) chainTails += child
                        // 继续下钻以覆盖调用实参里的 lambda（跳过）与链中段之外的语句容器
                        visit(child)
                    }

                    else -> visit(child)
                }
                child = child.nextSibling
            }
        }

        /** 形参直接别名：`T alias = x;`（右值是裸引用且名字是形参名）。 */
        private fun registerAlias(variable: PsiLocalVariable) {
            val initializer = variable.initializer as? PsiReferenceExpression ?: return
            if (initializer.qualifierExpression != null) return
            val target = initializer.referenceName ?: return
            if (target in paramByName) aliasNames += variable.name
        }

        /** 是否为「另一调用 qualifier 引用」的调用（链中段）——只有链尾回溯整链，避免重复计。 */
        private fun isChainTail(call: PsiMethodCallExpression): Boolean {
            val parent = call.parent
            return !(parent is PsiReferenceExpression && parent.parent is PsiMethodCallExpression)
        }

        /** 沿链式 qualifier 回溯到链首，判断链首的 qualifier 是否指向本 lambda 形参。 */
        private fun isParamRooted(call: PsiMethodCallExpression): Boolean {
            var current: PsiMethodCallExpression = call
            while (true) {
                when (val qualifier = current.methodExpression.qualifierExpression) {
                    is PsiMethodCallExpression -> current = qualifier
                    is PsiReferenceExpression -> return isParamReference(qualifier)
                    else -> return false
                }
            }
        }

        /** 零成本前门：非裸引用 / 名字不命中形参名与别名 → 直接否；命中才 resolve，并按名缓存。 */
        private fun isParamReference(reference: PsiReferenceExpression): Boolean {
            // 带 qualifier 的引用（`this.x` / `holder.x`）不是形参的直接使用，且无需 resolve
            if (reference.qualifierExpression != null) return false
            val name = reference.referenceName ?: return false
            if (name in aliasNames) return true
            if (name !in paramByName) return false
            return resolvedParams.getOrPut(name) { reference.resolve() === paramByName[name] }
        }
    }

    // ------------------------------------------------------------------
    // 调用链收集
    // ------------------------------------------------------------------

    /**
     * 从链尾调用沿 qualifier 回溯收集整条链（含自身）。
     *
     * 如 `new W().eq(a).like(b)` 传入 like 调用 → [eq, like]。
     */
    internal fun collectCallChain(call: PsiMethodCallExpression): List<PsiMethodCallExpression> {
        val chain = mutableListOf<PsiMethodCallExpression>()
        var current: PsiMethodCallExpression? = call
        while (current != null) {
            chain.add(0, current)
            current = current.methodExpression.qualifierExpression as? PsiMethodCallExpression
        }
        return chain
    }

    /**
     * 收集初始化表达式中的链式调用（new LambdaQueryWrapper<>().eq(...) 部分）。
     *
     * 找出所有"不是其他调用 qualifier"的链尾调用，各自回溯整链。
     * 注意：跳过 lambda 体内的调用（如 `and(x -> x.eq(...))` 中的 x.eq），
     * 它们由 [resolveNestedLambda] 作为嵌套链解析，不应混入外层链。
     */
    internal fun collectChainFromInitializer(initializer: PsiElement): List<PsiMethodCallExpression> {
        val result = mutableListOf<PsiMethodCallExpression>()
        PsiTreeUtil.collectElementsOfType(initializer, PsiMethodCallExpression::class.java)
            .filter { call ->
                // 跳过 lambda 体内的调用
                if (PsiTreeUtil.getParentOfType(call, PsiLambdaExpression::class.java) != null) {
                    return@filter false
                }
                // 链尾：其父不是另一调用的 qualifier 引用
                val parent = call.parent
                !(parent is PsiReferenceExpression && parent.parent is PsiMethodCallExpression)
            }
            .forEach { chainTail -> result += collectCallChain(chainTail) }
        return result
    }

    /**
     * 把 PsiMethodCallExpression 转为模型 [WrapperCall]。
     *
     * MPJ 特殊参数位置：
     *  - `selectAs(Entity::getX, VO::getY)` / `selectCount(...)` 第二参按「目标 VO 字段」解析（[WrapperArg.AliasArg]）
     *  - `selectFunc(模板, func -> func.accept(列).values(值), 别名)` 第二参按「聚合函数」解析（[WrapperArg.FuncArg]）
     * 其余参数按常规实参解析。
     */
    internal fun toWrapperCall(
        call: PsiMethodCallExpression,
        table: TableInfo?,
        entityClass: String?,
        resolveVariables: Boolean = true,
        substitutions: Map<PsiParameter, PsiExpression> = emptyMap(),
    ): WrapperCall {
        val methodName = call.methodExpression.referenceName ?: call.methodExpression.text
        // D315：跨方法展开进来的调用，先把「helper 形参」换成「调用点实参」再解析（一层，空表时零影响）。
        // 整表一次性替换：所有按位置/形态分派的判据（类字面量位、集合字面量位、lambda 位）看到的是同一份实参。
        val expressions = call.argumentList.expressions.map { substituteParameter(it, substitutions) }
        // T-M21-04：allEq 重载的 null2IsNull 尾参（`allEq(Map, null2IsNull)` / `allEq(boolean, Map, null2IsNull)`
        // 末位布尔字面量）；运行时布尔（变量）不可静态判定 → 恒 false（仅字面量 true 生效）
        val allEqNull2IsNull = methodName == "allEq" &&
            (expressions.lastOrNull() as? PsiLiteralExpression)?.value == true
        // 每个实参表达式 → 若干实参（D296 的集合字面量展开会产出多条），最后拍平。
        val args = expressions.mapIndexed { index, expr ->
            // D296：MPJ Str 族的列名 **List 实参**展开——`List.of(...)` / `Arrays.asList(...)` /
            // `listOf(...)` 在 PSI 层是**一个**方法调用，通用分支只会落成
            // `ValueArg(Placeholder(表达式原文))`；而列位 `argAsColumn` 只认 `Literal`，于是整段
            // List 零产出（GROUP BY / ORDER BY 子句消失 + 红字）。这里把集合字面量的元素逐个展开
            // 成独立实参。
            //
            // 范围刻意只限这 4 个方法（官方签名里列名恒为 `List<String>`）：
            // 值列表位置（`in(col, List.of(1, 2))` → `IN (?)`）的既有口径是 D292 V10 实测钉住的，
            // 不随本任务改变。
            if (methodName in STR_COLUMN_LIST_METHODS) {
                expandStrColumnList(expr, table, entityClass, resolveVariables)?.let { return@mapIndexed it }
            }
            listOf(when {
                // T-M21-04：allEq 的 Map 实参——Map.of / Map.ofEntries 调用静态展开键值对；
                // 非布尔/非 lambda 实参（Map 变量、new HashMap 等）→ 空条目 MapArg（converter 渲染占位）
                methodName == "allEq" && expr !is PsiLambdaExpression && !isBooleanLiteral(expr) ->
                    resolveMapArg(expr, allEqNull2IsNull, resolveVariables)
                // T-M21-01：selectFilter(Class, Predicate) 第一参实体类引用、第二参谓词 lambda
                methodName == SELECT_FILTER && index == 0 ->
                    resolveJoinClass(expr, resolveVariables)
                methodName == SELECT_FILTER && index == 1 ->
                    resolveSelectPredicate(expr)
                // D304：QueryWrapper.select(Class, Predicate)（MP 3.4.3.2+；MPJ 同签名已废弃但仍可用）
                // 同样按「类字面量 / lambda」形态收窄——`select("col")` / `select(Entity::getX)`
                // 等既有形态不命中。类解析不出时给无片段占位符：select 列位禁止把类名落成伪列
                // （修复前 `select(AddressEntity.class, s -> ...)` 渲染 `SELECT AddressEntity`）。
                methodName == SELECT && index == 0 && expr is PsiClassObjectAccessExpression ->
                    (resolveJoinClass(expr, resolveVariables) as? WrapperArg.EntityRefArg)
                        ?: WrapperArg.ValueArg(SqlValue.Placeholder(expr.text))
                methodName == SELECT && index == 1 && expr is PsiLambdaExpression ->
                    resolveSelectPredicate(expr)
                // D303：selectAll(Class, ...) 首参实体类引用（联表实体按 join 别名展开列）
                methodName == SELECT_ALL && index == 0 ->
                    resolveJoinClass(expr, resolveVariables)
                methodName in JOIN_METHODS && index == 0 ->
                    resolveJoinClass(expr, resolveVariables)
                methodName == SELECT_AS_CLASS ->
                    resolveJoinClass(expr, resolveVariables)
                // union/unionAll/selectSub 的第一参为子查询实体类引用（官方 API，M15 增补）
                (methodName in UNION_METHODS || methodName == SELECT_SUB) && index == 0 ->
                    resolveJoinClass(expr, resolveVariables)
                // 子查询条件（官方 sub-query API）：eq(col, SubEntity.class, w -> ...) 的第二参为子表类引用
                methodName in SUBQUERY_CONDITION_METHODS && index == 1 &&
                    expressions.size >= 3 &&
                    expressions.getOrNull(2) is PsiLambdaExpression ->
                    resolveJoinClass(expr, resolveVariables)
                // T-1800：selectCollection / selectAssociation 的类参解析为 EntityRefArg（携带 @TableName 注解）。
                // prefix 形态（第 2 参为类名）> 普通形态（第 1 参为类名）> free 形态（无类参，不产生子查询）。
                (methodName == SELECT_COLLECTION || methodName == SELECT_ASSOCIATION) &&
                    isCollectionClassArg(expr, expressions, index) ->
                    resolveJoinClass(expr, resolveVariables)
                // T-1800：selectCollection / selectAssociation 的 VO getter（prefix 形态第 3 参 / 普通形态第 2 参）
                // 解析为 AliasArg（保留驼峰属性名）。
                (methodName == SELECT_COLLECTION || methodName == SELECT_ASSOCIATION) &&
                    isCollectionVoGetter(expressions, index) ->
                    resolve(expr, table, entityClass, asAlias = true, resolveVariables = resolveVariables)
                // selectSub 的第三参为结果别名（方法引用 → AliasArg 驼峰属性名）
                methodName == SELECT_SUB && index == 2 ->
                    resolve(expr, table, entityClass, asAlias = true, resolveVariables = resolveVariables)
                methodName in ALIAS_SECOND_ARG_METHODS && index == 1 ->
                    resolve(expr, table, entityClass, asAlias = true, resolveVariables = resolveVariables)
                // T-HiddenBugPerfScan 券 L：&& 优先于 ||——原式实为「selectFunc 任意位 ∪
                // apply 第 2 位」。按 KDoc（第二参聚合函数）与姊妹分支 SELECT_SUB && index == 2
                // 对齐：第 2 位走 resolveFuncLambda；selectFunc 第 3 位（别名位）走 asAlias
                // （方法引用 → AliasArg）——原式把别名位也喂给 resolveFuncLambda，恒产 FuncArg，
                // 解析端（QueryWrapperParser.parseSelectFunc）的别名位只认 AliasArg/ValueArg
                // → PSI 链路上别名恒丢失；别名位直落 else 的 resolve 对方法引用产 ColumnArg，
                // 同样进不了别名分支，故须显式 asAlias。
                (methodName == SELECT_FUNC || methodName == APPLY_FUNC) && index == 1 ->
                    resolveFuncLambda(expr, table)
                methodName == SELECT_FUNC && index == 2 ->
                    resolve(expr, table, entityClass, asAlias = true, resolveVariables = resolveVariables)
                else -> resolve(expr, table, entityClass, resolveVariables = resolveVariables)
            })
        }.flatten()
        return WrapperCall(methodName, args)
    }

    // ------------------------------------------------------------------
    // D296：MPJ Str 族的列名 List 实参展开
    // ------------------------------------------------------------------

    /**
     * 官方签名里列名恒以 `List<String>` 传入的 MPJ 方法（`mybatis-plus-join-core` 1.5.8
     * `com/github/yulichang/wrapper/interfaces/FuncStr.java`：`groupByStr` :328、`orderByStr` :449、
     * `orderByAscStr` :359、`orderByDescStr` :394）。
     *
     * 只有这些方法的实参位才做集合字面量展开——其余位置的集合实参保持原口径
     * （典型：`in(col, List.of(1, 2))` 渲染 `IN (?)`，D292 V10 实测钉住）。
     */
    private val STR_COLUMN_LIST_METHODS = setOf("groupByStr", "orderByStr", "orderByAscStr", "orderByDescStr")

    /** 可静态展开的集合字面量工厂：`List.of` / `Arrays.asList` / `Collections.singletonList` / Kotlin `listOf`。 */
    private val COLLECTION_LITERAL_FACTORIES: Map<String, Set<String>> = mapOf(
        "of" to setOf("List", "ImmutableList", "Set", "ImmutableSet"),
        "asList" to setOf("Arrays"),
        "singletonList" to setOf("Collections"),
        "listOf" to setOf(""),
    )

    /**
     * 集合字面量 → 展开后的实参列表；非集合字面量返回 null（调用方走常规单实参解析）。
     *
     * 空字面量（`List.of()`）展开成空列表——官方语义即「零个列」，由解析器的零产出判据留痕。
     * 元素沿用 [resolve]，故字符串字面量 → [WrapperArg.ValueArg] 的 `Literal`（列名可被
     * `argAsColumn` 识别），运行时变量仍是占位符。
     */
    private fun expandStrColumnList(
        expression: PsiExpression,
        table: TableInfo?,
        entityClass: String?,
        resolveVariables: Boolean,
    ): List<WrapperArg>? {
        val call = expression as? PsiMethodCallExpression ?: return null
        if (!isCollectionLiteralFactory(call)) return null
        return call.argumentList.expressions.map { resolve(it, table, entityClass, resolveVariables = resolveVariables) }
    }

    /** [call] 是否为可静态展开的集合字面量工厂（`List.of` / `Arrays.asList` / Kotlin `listOf` 等）。 */
    private fun isCollectionLiteralFactory(call: PsiMethodCallExpression): Boolean {
        val methodName = call.methodExpression.referenceName ?: return false
        val allowedReceivers = COLLECTION_LITERAL_FACTORIES[methodName] ?: return false
        val receiver = call.methodExpression.qualifierExpression?.text?.substringAfterLast('.') ?: ""
        return receiver in allowedReceivers
    }

    /** T-M21-04：布尔字面量实参（allEq 的条件标志 / null2IsNull 尾参，不做 Map 解析）。 */
    private fun isBooleanLiteral(expression: PsiExpression): Boolean =
        (expression as? PsiLiteralExpression)?.value is Boolean

    /**
     * T-1800：判断 selectCollection / selectAssociation 的当前实参是否为类参（需解析为 EntityRefArg）。
     *
     * 形态判定：
     *  - prefix 形态：第 2 参（index=1）为类参（第 1 参为字符串 prefix）
     *  - 普通形态：第 1 参（index=0）为类参
     *  - free 形态：无类参（首参为 VO 方法引用），返回 false
     *
     * 判定规则：当前实参是 PsiClassObjectAccessExpression（XxxEntity.class）即视为类参。
     */
    private fun isCollectionClassArg(expr: PsiExpression, allArgs: List<PsiExpression>, index: Int): Boolean {
        if (expr !is PsiClassObjectAccessExpression) return false
        // prefix 形态：第 2 参（index=1）且第 1 参为字符串字面量
        if (index == 1 && allArgs.getOrNull(0) is PsiLiteralExpression) return true
        // 普通形态：第 1 参（index=0）
        if (index == 0) return true
        return false
    }

    /**
     * T-1800：判断 selectCollection / selectAssociation 的当前实参是否为 VO getter（解析为 AliasArg）。
     *
     * 形态判定：
     *  - prefix 形态：第 3 参（index=2）为 VO getter
     *  - 普通形态：第 2 参（index=1）为 VO getter
     */
    private fun isCollectionVoGetter(allArgs: List<PsiExpression>, index: Int): Boolean {
        // prefix 形态：第 1 参为字符串字面量 → VO getter 在第 3 参
        if (allArgs.getOrNull(0) is PsiLiteralExpression) return index == 2
        // 普通形态：VO getter 在第 2 参
        return index == 1
    }

    /** MPJ join 方法名集合（第一参为关联实体类引用；join 为自定义关键字形态，第一参为关键字字符串）。 */
    private val JOIN_METHODS = setOf("leftJoin", "innerJoin", "rightJoin", "fullJoin", "join")

    /**
     * 解析 join 的关联实体引用：`leftJoin(XxxEntity.class, ...)` → [WrapperArg.EntityRefArg]（F-13 关联实体注解解析）。
     * 无法解析为实体类时降级为类名字面量（converter 按命名策略兜底）。
     */
    private fun resolveJoinClass(expr: PsiExpression, resolveVariables: Boolean): WrapperArg {
        val classAccess = expr as? PsiClassObjectAccessExpression
        val psiClass = (classAccess?.operand?.type as? PsiClassType)?.resolve()
        return if (psiClass != null) {
            WrapperArg.EntityRefArg(EntityResolver().resolve(psiClass))
        } else {
            resolveValueArg(expr, resolveVariables)
        }
    }

    /** T-1800：selectCollection / selectAssociation 方法名（类参需解析为 EntityRefArg）。 */
    private const val SELECT_COLLECTION = "selectCollection"
    private const val SELECT_ASSOCIATION = "selectAssociation"

    /** MPJ selectAs 方法名（第二参为别名位置）。 */
    private const val SELECT_AS = "selectAs"

    /** MPJ selectFunc / applyFunc 方法名（第二参为 func -> func.accept(...).values(...) lambda）。 */
    private const val SELECT_FUNC = "selectFunc"
    private const val APPLY_FUNC = "applyFunc"

    /** MPJ selectFilter 方法名（T-M21-01：第一参实体类引用、第二参谓词 lambda）。 */
    private const val SELECT_FILTER = "selectFilter"

    /** QueryWrapper.select 方法名（D304：两参形态为 Class + Predicate，按实参形态收窄）。 */
    private const val SELECT = "select"

    /** MPJ selectAll 方法名（D303：第一参实体类引用，converter 按该实体 + 别名展开列）。 */
    private const val SELECT_ALL = "selectAll"

    /** MPJ selectAsClass 方法名（两个实参均为实体类引用，converter 按字段交集映射）。 */
    private const val SELECT_AS_CLASS = "selectAsClass"

    /** 支持子查询条件的比较方法（eq(col, Sub.class, wrapper) 等官方 sub-query API）。 */
    private val SUBQUERY_CONDITION_METHODS = setOf("eq", "ne", "gt", "ge", "lt", "le", "in", "notIn")

    /** UNION 方法（第一参为子查询实体类引用）。 */
    private val UNION_METHODS = setOf("union", "unionAll")

    /** selectSub 方法（子查询列，第一参为子查询实体类引用）。 */
    private const val SELECT_SUB = "selectSub"

    /** MPJ 中第二参为「目标 VO 字段/别名」的方法名集合（selectAs、selectCount、selectSum/Min/Max/Avg/Len）。 */
    private val ALIAS_SECOND_ARG_METHODS = setOf(
        "selectAs", "selectCount", "selectSum", "selectMin", "selectMax", "selectAvg", "selectLen",
    )

    /**
     * T-M21-04：解析 allEq 的 Map 实参为键值对列表。
     *
     *  - `Map.of(k1, v1, k2, v2, ...)`：实参按两两一组解析；
     *  - `Map.ofEntries(Map.entry(k, v), ...)`：每个实参为 entry 调用，取其前两参；
     * 键为字符串字面量 → [WrapperArg.MapArg.entries]（[ColumnRef]，columnName = 键）；
     * 值为字面量/可追踪变量 → [SqlValue]（其余占位符）；非 Map.of 的 Map 变量 → 空条目（converter 渲染占位）。
     */
    private fun resolveMapArg(expression: PsiExpression, null2IsNull: Boolean, resolveVariables: Boolean): WrapperArg {
        val call = expression as? PsiMethodCallExpression ?: return WrapperArg.MapArg(emptyList(), null2IsNull)
        val methodName = call.methodExpression.referenceName
        val rawArgs = call.argumentList.expressions
        val pairs: List<Pair<PsiExpression, PsiExpression>> = if (methodName == "ofEntries") {
            // Map.ofEntries(Map.entry(k, v), ...)：每个实参为 entry 调用，取其前两参
            rawArgs.mapNotNull { entry ->
                val entryCall = entry as? PsiMethodCallExpression ?: return@mapNotNull null
                val entryArgs = entryCall.argumentList.expressions
                if (entryArgs.size < 2) null else entryArgs[0] to entryArgs[1]
            }
        } else {
            // Map.of(k1, v1, k2, v2, ...)：实参按两两一组解析
            val result = mutableListOf<Pair<PsiExpression, PsiExpression>>()
            var index = 0
            while (index + 1 < rawArgs.size) {
                result += rawArgs[index] to rawArgs[index + 1]
                index += 2
            }
            result
        }
        val entries = pairs.mapNotNull { (keyExpr, valueExpr) ->
            val key = (keyExpr as? PsiLiteralExpression)?.value as? String ?: return@mapNotNull null
            val value = if (resolveVariables) ExpressionEvaluator.evaluate(valueExpr)
            else SqlValue.Placeholder(valueExpr.text)
            ColumnRef(columnName = key) to value
        }
        return WrapperArg.MapArg(entries, null2IsNull)
    }

    /**
     * T-M21-01：解析 selectFilter 的谓词 lambda（`t -> !t.getProperty().equals("xxx")` 黑名单 /
     * `t -> t.getColumn().equals("col_name")` 白名单）为静态白/黑名单。
     *
     * 收集 lambda 体内方法调用实参中的字符串字面量作为候选字段名；
     * 体内含 `!` 前缀表达式（negated equals）→ 黑名单 [WrapperArg.PredicateArg.exclude]，否则白名单 [include]。
     * 无法静态分析（无字符串字面量）→ 双空列表（converter 回退全列）。
     */
    private fun resolveSelectPredicate(expression: PsiExpression): WrapperArg {
        val lambda = expression as? PsiLambdaExpression ?: return WrapperArg.PredicateArg(emptyList(), emptyList())
        val body = lambda.body ?: return WrapperArg.PredicateArg(emptyList(), emptyList())
        val names = PsiTreeUtil.collectElementsOfType(body, PsiLiteralExpression::class.java)
            .filter { it.parent is PsiExpressionList } // 仅方法调用实参（排除其他位置的字符串）
            .mapNotNull { it.value as? String }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val hasNegation = PsiTreeUtil.collectElementsOfType(body, PsiPrefixExpression::class.java)
            .any { it.operationSign.text == "!" }
        return if (hasNegation) {
            WrapperArg.PredicateArg(include = emptyList(), exclude = names)
        } else {
            WrapperArg.PredicateArg(include = names, exclude = emptyList())
        }
    }

    /**
     * 解析 selectFunc 的聚合 lambda：`func -> func.accept(列1, 列2).values(值1, 值2)`。
     *
     * 收集 accept 的列引用与 values 的绑定参数值（清单 P09）。
     * T-M21-06：枚举形态 `selectFunc(DefaultFuncEnum.SUM, Entity::getX, ...)` 的第二参为列方法引用
     * → 单列 FuncArg（无绑定参数），与 lambda 形态并存。
     * 实参不是 lambda / 方法引用（异常代码）时降级为占位值。
     */
    private fun resolveFuncLambda(expression: PsiExpression, table: TableInfo?): WrapperArg {
        if (expression is PsiMethodReferenceExpression) {
            return WrapperArg.FuncArg(listOf(resolveLambdaColumn(expression, table)), emptyList())
        }
        val lambda = expression as? PsiLambdaExpression
            ?: return WrapperArg.ValueArg(ExpressionEvaluator.evaluate(expression))
        val body = lambda.body
        val calls = if (body is PsiMethodCallExpression) collectCallChain(body) else emptyList()
        var columns = emptyList<ColumnRef>()
        var values = emptyList<SqlValue>()
        for (call in calls) {
            when (call.methodExpression.referenceName) {
                "accept" -> columns = call.argumentList.expressions.mapNotNull { expr ->
                    (expr as? PsiMethodReferenceExpression)?.let { resolveLambdaColumn(it, table) }
                }
                "values" -> values = call.argumentList.expressions.map { ExpressionEvaluator.evaluate(it) }
            }
        }
        return WrapperArg.FuncArg(columns, values)
    }
}
