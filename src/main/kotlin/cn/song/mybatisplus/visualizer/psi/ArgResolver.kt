package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.psi.PsiCatchSection
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassObjectAccessExpression
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiCodeBlock
import com.intellij.psi.PsiDeclarationStatement
import com.intellij.psi.PsiDoWhileStatement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiExpressionList
import com.intellij.psi.PsiExpressionStatement
import com.intellij.psi.PsiForStatement
import com.intellij.psi.PsiForeachStatement
import com.intellij.psi.PsiIfStatement
import com.intellij.psi.PsiLambdaExpression
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiMethodReferenceExpression
import com.intellij.psi.PsiNewExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.PsiParenthesizedExpression
import com.intellij.psi.PsiPolyadicExpression
import com.intellij.psi.PsiPrefixExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiStatement
import com.intellij.psi.PsiSwitchStatement
import com.intellij.psi.PsiThisExpression
import com.intellij.psi.PsiType
import com.intellij.psi.PsiVariable
import com.intellij.psi.PsiWhileStatement
import com.intellij.psi.util.InheritanceUtil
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

            // 代码块体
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
            // 范围刻意只限这 4 个方法（官方签名里列名恒为 `List<String>`）。
            if (methodName in STR_COLUMN_LIST_METHODS) {
                expandCollectionLiteral(expr, table, entityClass, resolveVariables)?.let { return@mapIndexed it }
            }
            // D331（FR-0051）：`in` / `notIn` 的**值位**集合字面量也展开（index>=1；index=0 是列位）。
            //
            // 原契约（D292 V10 实测钉住）：值位集合字面量**不**展开，整段 `Arrays.asList("a","b")`
            // 落成一个 `ValueArg(Placeholder(表达式原文))` → 渲染 `IN (?)`。面板不知道括号里有什么，
            // 只能给一个**空**输入框——用户看到的就是「这条条件没有值 / 条件消失了」（FR-0051 原文）。
            //
            // 新契约（D331-D1 翻转）：字面量逐元素展开 → `IN ('a', 'b')`；元素该是字面量就是字面量、
            // 该是占位符（变量元素）就是占位符（D331-D4：`Arrays.asList(x, "b")` → `IN (?, 'b')`）。
            // 为什么翻转：V10 的顾虑是「没有用户输入时不臆造值」，而集合字面量里的元素是**源码里写死的**，
            // 展开不是臆造；反过来不展开，等于让「固定条件」在预览里恒为空，与 FR-0051 的诉求直接冲突。
            //
            // 判据与 D296 同源（同一张 [COLLECTION_LITERAL_FACTORIES] + 同一 [isCollectionLiteralFactory]
            // 形态判定），范围只限 in/notIn：`inSql` / `notInSql` / `between` / `allEq` / `apply` 以及
            // 子查询形态（`in(col, Sub.class, w -> …)` 的 index=1 是类字面量、index=2 是 NestedArg）
            // 都不是集合字面量形态，走原分支，行为零变化。
            if (methodName in IN_VALUE_LIST_METHODS && index >= 1) {
                expandCollectionLiteral(expr, table, entityClass, resolveVariables)?.let { return@mapIndexed it }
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
                methodName == SELECT_FUNC || methodName == APPLY_FUNC && index == 1 ->
                    resolveFuncLambda(expr, table)
                else -> resolve(expr, table, entityClass, resolveVariables = resolveVariables)
            })
        }.flatten()
        return WrapperCall(methodName, args)
    }

    // ------------------------------------------------------------------
    // D296 / D331：集合字面量实参展开（D296 列名位、D331 in/notIn 值位）
    // ------------------------------------------------------------------

    /**
     * 官方签名里列名恒以 `List<String>` 传入的 MPJ 方法（`mybatis-plus-join-core` 1.5.8
     * `com/github/yulichang/wrapper/interfaces/FuncStr.java`：`groupByStr` :328、`orderByStr` :449、
     * `orderByAscStr` :359、`orderByDescStr` :394）。
     *
     * 这些方法的列名实参位做集合字面量展开（D296）。
     */
    private val STR_COLUMN_LIST_METHODS = setOf("groupByStr", "orderByStr", "orderByAscStr", "orderByDescStr")

    /**
     * D331（FR-0051）：值位集合字面量需要展开的条件方法。
     *
     * 只认**基底名** `in` / `notIn`。MPJ 的变体后缀族（`inIfNotEmpty` / `notInIfNotEmpty`）不在本表内：
     * 后缀归一化在 `WrapperLocator.stripConditionVariantSuffix` 与 `QueryWrapperParser` 各有一处
     * 同源实现（L117：判据两侧同源、不得出现第三份规则），而 [toWrapperCall] 拿到的是**原始**方法名。
     * 故变体族本单保持 `IN (?)` 旧口径——它至少与 D292 V10 一致，不是新引入的静默丢失。
     */
    private val IN_VALUE_LIST_METHODS = setOf("in", "notIn")

    /**
     * 可静态展开的集合字面量工厂：`List.of` / `Arrays.asList` / `Collections.singletonList` /
     * `Collections.singleton` / Kotlin `listOf`（D331 起 `singleton` 也收——它是同族的单元素工厂，
     * 此前只服务 D296 的列名位，值位展开需要它，加进本表即两处同时生效，不另立白名单）。
     */
    private val COLLECTION_LITERAL_FACTORIES: Map<String, Set<String>> = mapOf(
        "of" to setOf("List", "ImmutableList", "Set", "ImmutableSet"),
        "asList" to setOf("Arrays"),
        "singletonList" to setOf("Collections"),
        "singleton" to setOf("Collections"),
        "listOf" to setOf(""),
    )

    /**
     * 集合字面量 → 展开后的实参列表；非集合字面量返回 null（调用方走常规单实参解析）。
     *
     * 空字面量（`List.of()` / `Arrays.asList()`）展开成空列表：D296 的列名位由解析器的零产出判据
     * 留痕；D331 的值位则让 `in` / `notIn` 落到「零个值」分支（条件省略 + 留痕，见
     * `QueryWrapperParser.inList`）。
     *
     * 元素沿用 [resolve]，故字符串字面量 → [WrapperArg.ValueArg] 的 `Literal`（列名位可被
     * `argAsColumn` 识别，值位可直接渲染成 `'a'`），运行时变量仍是占位符。
     *
     * 两处调用点共用本实现（D296 列名位 / D331 值位）——形态判定只有一份，
     * 不要为任一侧另写集合工厂白名单。
     */
    private fun expandCollectionLiteral(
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

    // ------------------------------------------------------------------
    // T-MSW 车道 A：Map 字面量静态展开（自研 JPA Map 后缀算子预览的共同基础）
    // ------------------------------------------------------------------

    /**
     * Map 字面量的静态展开结果。
     *
     * @param entries  有序键值对，**保持源码 put/of 顺序**（builder 链按语义反转，见 [resolveMapLiteral]）
     * @param resolved false 表示「确认是 Map 形态但键或值不可静态解析」——调用方应据此降级为
     *                 占位渲染 + warning，而不是把缺失的条目当成「没有条件」
     */
    data class ResolvedMapLiteral(
        val entries: List<Pair<String, SqlValue>>,
        val resolved: Boolean,
        /**
         * T-MSW：多值条目（`_in` / `_between` 用）。
         *
         * [entries] 一个 key 只带一个 [SqlValue]；`Map.of("id_in", List.of(1, 2))` 的单值形态
         * 会把整个 `List.of(1, 2)` 变成一个占位符，拿不到两个元素。本字段把列表/数组字面量
         * 展开成多值；非多值条目退化为单元素列表，与 [entries] 一一对应。
         */
        val multiEntries: List<Pair<String, List<SqlValue>>> = entries.map { it.first to listOf(it.second) },
        /**
         * 可见降级说明（**非阻断**）：静态还原时遇到的「不确定形态」——条件块/循环里的 put、
         * 变量重新赋值或交给别的方法、`putAll` 源不可解析、其他 Map 变更方法等。
         *
         * 与 `resolved=false` 的分工：`resolved=false` 表示「结构本身不可知」→ 调用方阻断；
         * [notes] 表示「已知条目照常出，但条件可能不完整」→ 调用方照常出 SQL 并把说明当 warning
         * 呈现（`MapParamsQueryLocator` 会把它们并进 `unresolvedReason`）。
         */
        val notes: List<String> = emptyList(),
    )

    /** 「是 Map 形态、内容不可知」的共享结果（不可变，可安全复用）。 */
    private val UNRESOLVED_MAP = ResolvedMapLiteral(emptyList(), resolved = false)

    /** 字面量 / 变量追踪的最大深度（防循环引用；与 [ExpressionEvaluator] 的追踪深度同量级）。 */
    private const val MAP_LITERAL_MAX_DEPTH = 4

    /** key 变量追踪的最大深度。 */
    private const val MAP_KEY_MAX_DEPTH = 5

    /** Hutool `MapBuilder` 的 put 方法名（链式，返回自身）。 */
    private const val PUT_METHOD = "put"

    /** `java.util.Map.putAll`：源可静态解析时按源码位置合并（见 [appendPutAllChanges]）。 */
    private const val PUT_ALL_METHOD = "putAll"

    /** 多行调用文本压成一行用的空白切分（warning 文案不保留换行）。 */
    private val WHITESPACE = Regex("\\s+")

    /** `java.util.Map` 的全限定名（继承判定用）。 */
    private const val JAVA_UTIL_MAP = "java.util.Map"

    /** builder 链的终结方法：`build()` / Hutool `map()`。 */
    private val MAP_BUILDER_TERMINALS = setOf("build", "map")

    /** builder 链的起点方法名（`MapUtil.builder(...)` / `MapBuilder.create()`）。 */
    private val MAP_BUILDER_ROOT_METHODS = setOf("builder", "create")

    /** builder 链起点的接收者简单类名。 */
    private val MAP_BUILDER_RECEIVERS = setOf("MapUtil", "MapBuilder", "ImmutableMap", "ImmutableSortedMap")

    /** 静态工厂形态的接收者简单类名（`Map.of` / `MapUtil.of` / `ImmutableMap.of` 等）。 */
    private val MAP_FACTORY_RECEIVERS = setOf("Map", "ImmutableMap", "MapUtil", "HashMap", "LinkedHashMap", "TreeMap")

    /** 直接按类名识别的 Map 实现（类型解析失败时的兜底判据）。 */
    private val MAP_TYPE_NAMES = setOf(
        "Map", "SortedMap", "NavigableMap", "ConcurrentMap", "ConcurrentNavigableMap",
        "HashMap", "LinkedHashMap", "TreeMap", "Hashtable", "WeakHashMap", "IdentityHashMap",
        "EnumMap", "ConcurrentHashMap", "ConcurrentSkipListMap", "ImmutableMap", "ImmutableSortedMap",
    )

    /**
     * T-PerfSweep36 券03：`resolveMapLiteral` 的 **O(1) 前置**——实参表达式「是不是 Map 形态」的
     * 纯文本浅判定，零 resolve、零类型推断（gutter 快趟专用，性能分析第十一期 §5.2 #2）。
     *
     * 判据与 [resolveMapLiteral] 认领的形态**同源**（复用同一组接收者/类名/方法名常量），保证：
     *  - 门放行的形态 resolveMapLiteral 大概率认领（点击链拿到预览，无死图标）；
     *  - 门拒掉的形态 resolveMapLiteral 也必拒（无漏图标：文本形态本就解析不出 Map）；
     *  - 判据**拿不到证据**时按保守方向拒（宁可漏判去点击链补判，不在快趟误付 resolve——
     *    计划 T6 保守方向）。
     *
     * 逐形态判据（对应 [resolveMapLiteral] 的形态 1~4，全部取**文本**）：
     *  1. 静态工厂 `Map.of(...)` / `Map.ofEntries(...)` / `Maps.newHashMap(...)`：调用文本头
     *     `接收者.方法`，接收者 ∈ [MAP_FACTORY_RECEIVERS] 且方法名 ∈ [MAP_FACTORY_METHOD_NAMES]；
     *  2. builder 链 `MapUtil.builder(...).put(...).build()`：文本头接收者 ∈ [MAP_BUILDER_RECEIVERS]
     *     且方法名 ∈ [MAP_BUILDER_ROOT_METHODS]；
     *  3. `new HashMap<...>(...)` / `new HashMap<>() {{ ... }}`：`new` 后类名 ∈ [MAP_TYPE_NAMES]；
     *  4. 变量/字段引用 `params`：**两级**判据——① 名字词根门：引用名含 `param` / `map`
     *     （**大小写不敏感**，故 `params` 与驼峰 `queryMap` 都进 ②）；② 声明类型文本门：由
     *     [declaredTypeTextOf] 零 resolve 地取声明的类型文本，裸类型简单名须 ∈ [MAP_TYPE_NAMES]
     *     或以 [MAP_TYPE_SUFFIX] 结尾。
     *
     * 为什么要两级（真机验收回归修复，2026-12-14）：只做 ① 时，全小写词根名（`paramStr` /
     * `mapKey` / `paramsJson`）会让 `String paramStr` 这类**非 Map** 实参也过门——快趟出图标、
     * 点击链 `MapParamsQueryLocator.locate` 拿不到 SQL → **死图标**（券03 前的
     * `MapParamsQueryLocator.isAnchor(call)` 会 resolve 出 `String` 而拒，故属券03 引入的回归）。
     * ② 把「名字巧合」从放行面挪回早退面：`params` / `queryMap`（声明 `Map<String, Object>` /
     * `HashMap<...>`）仍放行；`String paramStr` 拒。
     *
     * ② 的取舍（为什么是文本而不是 resolve）：`(reference.resolve() as? PsiVariable)` 能拿到
     * 精确声明，但 resolve 正是快趟红线；改为沿祖先链**按作用域由内向外**找同名声明的
     * `typeElement.text`（见 [declaredTypeTextOf]，零 resolve）。代价是几类声明文本取不到——
     * 跨类/带非 `this` 限定符的引用、继承字段、`var` 推断、try-with-resources 资源——这些一律
     * 按保守方向**拒**（最坏结果是该调用不出图标、用户仍可走既有 Wrapper/JPA 入口，不会出现
     * 点了没反应的死图标）。
     *
     * @param expression 实参表达式（可 null——null 直接放行，交给点击链定论）
     * @return true = 可能是 Map 形态（快趟照常出标记，点击链完整判定）；false = 必不是（快趟早退）
     */
    fun looksLikeMapArgument(expression: PsiExpression?): Boolean {
        if (expression == null) return true
        var current = expression
        if (current is PsiParenthesizedExpression) {
            current = current.expression ?: return true
        }
        when (current) {
            is PsiMethodCallExpression -> {
                // 文本头 = 首个 `(` 之前的部分：`Map.of` / `MapUtil.builder` / 链式调用的链首
                val head = current.text.trim().substringBefore('(').trim()
                val dot = head.lastIndexOf('.')
                if (dot <= 0) return false
                val receiver = head.substring(0, dot).substringAfterLast('.')
                val method = head.substring(dot + 1)
                return (receiver in MAP_FACTORY_RECEIVERS && method in MAP_FACTORY_METHOD_NAMES) ||
                    (receiver in MAP_BUILDER_RECEIVERS && method in MAP_BUILDER_ROOT_METHODS)
            }
            is PsiNewExpression -> {
                // `new HashMap<String, Object>() {{ ... }}` → 类名取 `new ` 后、`<`/`(` 前
                val text = current.text.trim()
                if (!text.startsWith("new ")) return false
                val className = text.removePrefix("new ").trim()
                    .substringBefore('<').substringBefore('(').trim().substringAfterLast('.')
                return className in MAP_TYPE_NAMES
            }
            is PsiReferenceExpression -> {
                val name = current.referenceName ?: return false
                // ① 名字词根门（O(1)）：demo 形态二的真实命名 `params` / `queryMap`。
                //    大小写不敏感——`queryMap` 这类驼峰命名要能进 ② 由类型文本定论。
                if (!name.contains(MAP_VAR_ROOT_PARAM, ignoreCase = true) &&
                    !name.contains(MAP_VAR_ROOT_MAP, ignoreCase = true)
                ) return false
                // ② 声明类型文本门（零 resolve）：词根命中只说明「名字像」，还要看声明类型，
                //    否则 `String paramStr` 这类全小写词根名会误放行 → 死图标（见 KDoc）。
                val rawTypeName = declaredTypeTextOf(current, name)
                    ?.substringBefore('<')?.trim()?.substringAfterLast('.')
                    ?: return false
                return rawTypeName in MAP_TYPE_NAMES || rawTypeName.endsWith(MAP_TYPE_SUFFIX)
            }
            else -> {
                // 字面量/数组/lambda/方法引用等：resolveMapLiteral 对这些形态同样一律不认领
                return false
            }
        }
    }

    /**
     * 变量引用的**声明类型文本**（[looksLikeMapArgument] 形态 4 的第二级判据，零 resolve）。
     *
     * 做法：沿祖先链按 Java 作用域**由内向外**找同名声明，命中即返回其 `typeElement.text`：
     *  1. 局部变量——所在 [PsiCodeBlock] 的声明语句（含 `foreach` 形参）；
     *  2. 形参——所在方法/构造器的形参表、lambda 形参表、`catch` 形参；
     *  3. 字段——所在类的字段声明。
     *
     * 为什么不用 `reference.resolve()`：resolve 是 gutter 快趟红线（性能分析第十一期 §5.2 #2），
     * 快趟只为「形似」判定付费；声明文本够用且零 resolve。
     *
     * **拿不到就返回 null**（调用方按保守方向拒）：带非 `this` 限定符的跨类引用（`other.params`）、
     * 继承字段、`var` 推断声明（`typeElement.text` 是 `var`，非 Map 名）、try-with-resources
     * 资源等。代价是这些形态**不出图标**（漏判），而不是出点了没反应的死图标。
     *
     * @param reference 实参里的引用表达式
     * @param name      引用名（已过名字词根门）
     * @return 声明类型文本；声明拿不到返回 null
     */
    private fun declaredTypeTextOf(reference: PsiReferenceExpression, name: String): String? {
        // 限定符只认 `this`（`this.params` 与裸 `params` 同作用域）；`other.params` 的声明在别处，取不到
        val qualifier = reference.qualifier
        if (qualifier != null && qualifier !is PsiThisExpression) return null
        var scope: PsiElement? = reference.parent
        while (scope != null) {
            val found: String? = when (scope) {
                is PsiCodeBlock -> declaredTypeTextInBlock(scope, name)
                is PsiMethod -> scope.parameterList.parameters
                    .firstOrNull { it.name == name }?.typeElement?.text
                is PsiLambdaExpression -> scope.parameterList?.parameters
                    ?.firstOrNull { it.name == name }?.typeElement?.text
                is PsiCatchSection -> scope.parameter?.takeIf { it.name == name }?.typeElement?.text
                is PsiClass -> scope.fields.firstOrNull { it.name == name }?.typeElement?.text
                else -> null
            }
            if (found != null) return found
            scope = scope.parent
        }
        return null
    }

    /**
     * 在 [block] 的直接语句里找名为 [name] 的局部变量声明，返回其类型文本（零 resolve）。
     *
     * 只看**直接语句**（`PsiDeclarationStatement` / `foreach` 形参），不下钻嵌套块——嵌套块里的
     * 同名变量是另一个作用域，且下钻会引入无界遍历。`for (Map<..> params = ...; ...)` 这种
     * 初始化区声明不在本扫描面内（拿不到 → 调用方保守拒）。
     */
    private fun declaredTypeTextInBlock(block: PsiCodeBlock, name: String): String? {
        for (statement in block.statements) {
            val declared: List<PsiVariable> = when (statement) {
                is PsiDeclarationStatement -> declaredVariablesOf(statement.declaredElements)
                is PsiForeachStatement -> listOfNotNull(statement.iterationParameter)
                else -> emptyList()
            }
            declared.firstOrNull { it.name == name }?.let { return it.typeElement?.text }
        }
        return null
    }

    /** 声明语句的元素数组里的变量部分（`PsiVariable` 过滤，零 resolve）。 */
    private fun declaredVariablesOf(elements: Array<PsiElement>): List<PsiVariable> {
        val out = ArrayList<PsiVariable>(elements.size)
        for (element in elements) {
            if (element is PsiVariable) out += element
        }
        return out
    }

    /** 静态工厂形态的方法名（与 [resolveMapFactoryCall] 的 when 分支同源）。 */
    private val MAP_FACTORY_METHOD_NAMES = setOf(
        "of", "ofEntries", "newHashMap", "newLinkedHashMap", "newTreeMap", "newConcurrentHashMap",
    )

    /** 变量名词根之一：`params` / `param` / `queryParams`（demo 形态二的真实命名，大小写不敏感匹配）。 */
    private const val MAP_VAR_ROOT_PARAM = "param"

    /** 变量名词根之二：`...Map` / `map`（`dataMap` / `conditionMap` / `queryMap`，大小写不敏感匹配）。 */
    private const val MAP_VAR_ROOT_MAP = "map"

    /**
     * 声明类型简单名后缀：`*Map`（`QueryParamMap` / 自定义 `MyPageMap` 等 [MAP_TYPE_NAMES]
     * 未列全的 Map 实现/别名）。与 [MAP_TYPE_NAMES] 一起构成形态 4 的类型门。
     */
    private const val MAP_TYPE_SUFFIX = "Map"

    /**
     * T-MSW：把 Map 字面量表达式静态展开为有序键值对。
     *
     * 识别形态（其余表达式返回 null，表示「不是 Map，不认领」）：
     *  1. `Map.of(k1, v1, k2, v2, ...)` / `Map.ofEntries(Map.entry(k, v), ...)`
     *     （`ImmutableMap.of` / `MapUtil.of` 等同类静态工厂同口径）
     *  2. `MapUtil.builder(...).put(a, 1).put(b, 2).build()` / `.map()`：PSI 链由外向内，
     *     收集 put 后**反转成源码顺序**（[collectCallChain] 返回由内向外，恰好即源码顺序）
     *  3. `new HashMap<>() {{ put(k, v); ... }}` 双括号初始化（块内语句按文档顺序）
     *  4. 局部变量 / 字段引用 → 初始化表达式（仅 resolveVariables=true 时追踪），
     *     并上「变量声明之后、调用点之前」的逐条 `变量.put(k, v)`（见 [appendLocalPuts]）
     *
     * 键必须是字符串字面量或可追踪到字符串字面量的变量；键/值不可解析时仍返回结果，
     * 但 `resolved=false` 且 `entries` 只含已解析部分。
     *
     * @param expression       待识别的表达式
     * @param resolveVariables 是否追踪局部变量初始化（false 时变量实参一律返回 null，
     *                         与 M14.6「替换 ? 占位符」配置口径一致）
     */
    fun resolveMapLiteral(expression: PsiExpression, resolveVariables: Boolean = true): ResolvedMapLiteral? =
        resolveMapLiteral(expression, resolveVariables, 0)

    private fun resolveMapLiteral(
        expression: PsiExpression,
        resolveVariables: Boolean,
        depth: Int,
    ): ResolvedMapLiteral? {
        if (depth > MAP_LITERAL_MAX_DEPTH) return null
        return when (expression) {
            // 括号表达式：`(Map.of(...))` 剥一层括号再判
            is PsiParenthesizedExpression ->
                expression.expression?.let { resolveMapLiteral(it, resolveVariables, depth + 1) }

            // Map.of / Map.ofEntries / MapUtil.of；不是静态工厂时再试 builder 链（build/map 终结）
            is PsiMethodCallExpression ->
                resolveMapFactoryCall(expression, resolveVariables)
                    ?: resolveMapBuilderChain(expression, resolveVariables)

            // new HashMap<>() / new HashMap<>() {{ put(...) }}
            is PsiNewExpression -> resolveNewMapLiteral(expression, resolveVariables)

            // 变量引用 → 初始化表达式（关闭变量追踪时不认领）
            is PsiReferenceExpression ->
                if (resolveVariables) resolveVariableMap(expression, resolveVariables, depth) else null

            else -> null
        }
    }

    /**
     * 变量引用 → 初始化表达式递归解析，再并上**变量声明之后、调用点之前**的逐条 `put`。
     *
     * 初始化表达式不是 Map 字面量（或没有初始化，例如方法形参）时，只有**声明类型确为 Map**
     * 才返回「Map 形态但不可解析」——类型不是 Map 的变量不认领（返回 null），避免把任意
     * 变量实参当成 Map 条件容器。
     */
    private fun resolveVariableMap(
        reference: PsiReferenceExpression,
        resolveVariables: Boolean,
        depth: Int,
    ): ResolvedMapLiteral? {
        val variable = runCatching { reference.resolve() }.getOrNull() as? PsiVariable ?: return null
        val initializer = variable.initializer
        if (initializer != null) {
            val base = resolveMapLiteral(initializer, resolveVariables, depth + 1)
            if (base != null) {
                // 初始化内容不可知（`new HashMap<>(source)` / `MapUtil.newHashMap(capacity)`）时保持原结论：
                // 此时后续 put 只是**部分**内容，合并进来会把「部分条件」伪装成「全部条件」，比不还原更误导
                if (!base.resolved) return base
                return appendLocalPuts(base, variable, reference, resolveVariables, depth)
            }
        }
        return if (isMapType(variable.type)) UNRESOLVED_MAP else null
    }

    /**
     * 把「局部变量逐条 `put` / `putAll`」并进初始化结果（初始化条目在前，其余按源码顺序追加）。
     *
     * 场景（用户代码里最常见的形态，`CoreCurdService.findById` 同形）：
     * ```
     * Map<String, Object> params = new HashMap<>();
     * params.put("username_like", username);
     * params.putAll(baseParams);              // 源可静态解析 → 按源码位置合并
     * params.put("status_eq", status);
     * return repository.findAllByParams(params);
     * ```
     * 修复前只取 `variable.initializer`，空 `new HashMap<>()` 被当成**空 Map**——WHERE 整段消失、
     * 面板退化成全表查询。这里按 [collectLocalPuts] 的保守判据把 put / putAll 语句并进来；
     * 静态判不了的形态（条件块/循环里的 put、重新赋值、`putAll` 源不可解析、其他变更方法）
     * **不猜内容**，只把说明写进 [ResolvedMapLiteral.notes]——已知条目照常出，warning 说明条件
     * 可能不完整（这些 warning **不得**把 `resolved` 置 false，否则整条 SQL 都不出了）。
     */
    private fun appendLocalPuts(
        base: ResolvedMapLiteral,
        variable: PsiVariable,
        reference: PsiReferenceExpression,
        resolveVariables: Boolean,
        depth: Int,
    ): ResolvedMapLiteral {
        val scan = collectLocalPuts(variable, reference, resolveVariables, depth)
        val notes = (base.notes + scan.notes).distinct()
        if (scan.items.isEmpty()) return if (notes.isEmpty()) base else base.copy(notes = notes)
        val entries = base.entries.toMutableList()
        val multiEntries = base.multiEntries.toMutableList()
        var resolved = base.resolved
        for (item in scan.items) {
            when (item) {
                is LocalChange.Put -> {
                    val args = item.call.argumentList.expressions
                    val key = if (args.size < 2) null else resolveMapKeyText(args[0])
                    if (key == null) {
                        resolved = false
                        continue
                    }
                    entries += key to mapValueOf(args[1], resolveVariables)
                    multiEntries += key to mapValuesOf(args[1], resolveVariables)
                }
                is LocalChange.Entries -> {
                    entries += item.entries
                    multiEntries += item.multiEntries
                }
            }
        }
        return ResolvedMapLiteral(entries, resolved, multiEntries, notes)
    }

    /**
     * 局部变量在调用前的**可静态合并**变更（按源码顺序）。
     *
     *  - [Put]：一条 `变量.put(k, v)`
     *  - [Entries]：`变量.putAll(source)` 且 source 已静态展开成键值对
     */
    private sealed class LocalChange {
        class Put(val call: PsiMethodCallExpression) : LocalChange()

        class Entries(
            val entries: List<Pair<String, SqlValue>>,
            val multiEntries: List<Pair<String, List<SqlValue>>>,
        ) : LocalChange()
    }

    /**
     * 局部变量变更的收集结果。
     *
     * @param items 按源码顺序、可静态合并的变更（`put` / 可解析的 `putAll`）
     * @param notes 静态判不了但**必须让用户看见**的降级说明（条件块或循环里的 put、重新赋值、
     *              `putAll` 源不可解析、其他 Map 变更方法等）——不阻断，只说明条件可能不完整
     */
    private class LocalChangeScan(
        val items: List<LocalChange>,
        val notes: List<String>,
    )

    /** 「收不到任何变更、也没有 warning」的共享结果（字段 / 形参 / for-init 落不到代码块的形态）。 */
    private val EMPTY_LOCAL_CHANGE = LocalChangeScan(emptyList(), emptyList())

    /**
     * 收集「变量声明之后、引用表达式之前」的局部 Map 变更。
     *
     * 保守口径（宁可少还原，不可猜错）：
     *  - 只认**同一个 [PsiCodeBlock]** 内、变量声明语句之后、调用语句之前的语句；
     *  - `变量.put(k, v)` 直接收；`变量.putAll(source)` 只在 source 能用 [resolveMapLiteral]
     *    静态展开时收（按源码位置合并），否则保留已知条目 + warning；
     *  - 调用点本身也必须落在同一代码块（其直接语句是块的孩子）——条件块 / 循环 / 嵌套 lambda
     *    里的调用与 put 的相对顺序不可静态判定，内容一律从初始化结论起算，只给 warning；
     *  - 块内出现「提到本变量的其他顶层语句」（重新赋值、`remove` / `clear`、把变量传给别的方法）
     *    或任何非顶层语句提到本变量（`if (x) params.put(...)` / `for (...) { params.put(...) }`）
     *    → 记一条 [LocalChangeScan.notes]，**不丢弃已收集到的条目**。
     */
    private fun collectLocalPuts(
        variable: PsiVariable,
        reference: PsiReferenceExpression,
        resolveVariables: Boolean,
        depth: Int,
    ): LocalChangeScan {
        // 局部变量：`PsiLocalVariable` 的父是声明语句、祖父才是代码块；字段/形参/for-init 都落不到代码块
        val block = variable.parent?.parent as? PsiCodeBlock ?: return EMPTY_LOCAL_CHANGE
        val declaration = variable.parent
        val callStatement = PsiTreeUtil.getParentOfType(reference, PsiStatement::class.java)
            ?: return EMPTY_LOCAL_CHANGE
        if (callStatement.parent !== block) {
            return LocalChangeScan(emptyList(), listOf(noteCallNotTopLevel(variable)))
        }
        val items = mutableListOf<LocalChange>()
        val notes = mutableListOf<String>()
        for (statement in block.statements) {
            if (statement === declaration) continue
            if (statement === callStatement) break
            val call = (statement as? PsiExpressionStatement)?.expression as? PsiMethodCallExpression
            if (call != null && refersToVariable(call.methodExpression.qualifierExpression, variable)) {
                when (call.methodExpression.referenceName) {
                    PUT_METHOD -> items += LocalChange.Put(call)
                    PUT_ALL_METHOD -> appendPutAllChanges(call, items, notes, resolveVariables, depth)
                    // `params.remove(...)` / `params.clear()` 同样改了内容，静态不可知
                    else -> notes += noteOtherMutation(call)
                }
                continue
            }
            appendMentionNote(statement, variable, notes)
        }
        return LocalChangeScan(items, notes.distinct())
    }

    /**
     * `变量.putAll(source)` 的合并。
     *
     *  - source 可静态展开 → 按**源码位置**并入（前面的 put 在前、后面的 put 在后，顺序由
     *    [collectLocalPuts] 的循环保证），source 自身的 warning 一并带出；
     *  - source 不可解析（`null`）或只部分可解析 → 已解析条目照样并入，另加一条 warning。
     *
     * 部分可解析（`resolved=false` 但已有条目，例如源 Map 里混了运行时 key）**不**把
     * `resolved` 置 false：那会让整条 SQL 都不出，用户连已解析的那几条也看不到；这里靠
     * warning 说明「条件可能不完整」。
     */
    private fun appendPutAllChanges(
        call: PsiMethodCallExpression,
        items: MutableList<LocalChange>,
        notes: MutableList<String>,
        resolveVariables: Boolean,
        depth: Int,
    ) {
        val source = call.argumentList.expressions.singleOrNull()
        val literal = source?.let { resolveMapLiteral(it, resolveVariables, depth + 1) }
        if (literal != null) {
            if (literal.entries.isNotEmpty()) {
                items += LocalChange.Entries(literal.entries, literal.multiEntries)
            }
            notes += literal.notes
            if (literal.resolved) return
        }
        notes += "putAll 的源不可静态解析，条件可能不完整: ${oneLine(call.text)}"
    }

    /** 非顶层语句里提到本变量时的可见说明（条件块/循环 vs 重新赋值/交给别的方法）。 */
    private fun appendMentionNote(statement: PsiElement, variable: PsiVariable, notes: MutableList<String>) {
        val references = variableReferences(statement, variable)
        if (references.isEmpty()) return
        notes += if (references.any { isInsideConditionalOrLoop(it, statement) }) {
            "条件块/循环内的 put 未静态还原，条件可能不完整: ${variable.name}"
        } else {
            "局部变量在调用前被重新赋值或交给其他方法，未静态还原: ${variable.name}"
        }
    }

    /** [element] 是否为「裸引用且解析到 [variable]」（按 PSI 身份判定，不看名字）。 */
    private fun refersToVariable(element: PsiElement?, variable: PsiVariable): Boolean {
        val reference = element as? PsiReferenceExpression ?: return false
        if (reference.qualifierExpression != null) return false
        if (reference.referenceName != variable.name) return false
        return runCatching { reference.resolve() }.getOrNull() === variable
    }

    /** [element] 子树内解析到 [variable] 的引用（先按名字筛，命中才 resolve）。 */
    private fun variableReferences(element: PsiElement, variable: PsiVariable): List<PsiReferenceExpression> {
        val name = variable.name
        return PsiTreeUtil.collectElementsOfType(element, PsiReferenceExpression::class.java)
            .filter { it.referenceName == name && runCatching { it.resolve() }.getOrNull() === variable }
    }

    /**
     * [reference] 与 [boundary] 之间是否隔着条件 / 循环 / 闭包结构——隔着时该变更在运行期可能
     * 执行 0 次或多次，条目数与顺序都不可静态判定。
     */
    private fun isInsideConditionalOrLoop(reference: PsiElement, boundary: PsiElement): Boolean {
        var current: PsiElement? = reference
        while (current != null) {
            // 边界语句自身就是条件/循环时（`if (x) params.put(...)` / `for (…) params.put(...)`）
            // 也属于「可能执行 0 次或多次」——先判类型再看是否走到边界
            if (current is PsiIfStatement || current is PsiForStatement || current is PsiForeachStatement ||
                current is PsiWhileStatement || current is PsiDoWhileStatement || current is PsiSwitchStatement ||
                current is PsiLambdaExpression
            ) {
                return true
            }
            if (current === boundary) return false
            current = current.parent
        }
        return false
    }

    /** 调用点不在代码块顶层（`if (x) repo.findByParams(params)`）：与 put 的相对顺序不可静态判定。 */
    private fun noteCallNotTopLevel(variable: PsiVariable): String =
        "调用点不在代码块顶层，变量填充未静态还原，条件可能不完整: ${variable.name}"

    /** 变量上的其他变更方法（`remove` / `clear` / `replaceAll`…）：内容静态不可知。 */
    private fun noteOtherMutation(call: PsiMethodCallExpression): String =
        "局部变量的其他变更方法未静态还原，条件可能不完整: ${oneLine(call.text)}"

    /** 多行调用文本压成一行（warning 是面板上的一句话，不保留换行与缩进）。 */
    private fun oneLine(text: String): String = text.split(WHITESPACE).joinToString(" ").trim()

    /**
     * 静态工厂形态：`Map.of` / `Map.ofEntries` / `MapUtil.of` / `MapUtil.newHashMap()`。
     *
     * 返回 null 表示「接收者/方法名不构成 Map 静态工厂」（交给 builder 链分支继续判）。
     */
    private fun resolveMapFactoryCall(
        call: PsiMethodCallExpression,
        resolveVariables: Boolean,
    ): ResolvedMapLiteral? {
        val methodName = call.methodExpression.referenceName ?: return null
        val receiver = call.methodExpression.qualifierExpression?.text?.substringAfterLast('.') ?: return null
        if (receiver !in MAP_FACTORY_RECEIVERS) return null
        return when (methodName) {
            "of" -> entriesOfPairs(call.argumentList.expressions.asList(), resolveVariables)
            "ofEntries" -> entriesOfEntries(call.argumentList.expressions.asList(), resolveVariables)
            // Hutool MapUtil.newHashMap(...)：无实参 = 空 Map；带实参（容量/源 Map）内容不可知
            "newHashMap", "newLinkedHashMap", "newTreeMap", "newConcurrentHashMap" ->
                if (call.argumentList.expressions.isEmpty()) ResolvedMapLiteral(emptyList(), resolved = true)
                else UNRESOLVED_MAP
            else -> null
        }
    }

    /** `Map.of(k1, v1, k2, v2, ...)`：实参两两一组；奇数个实参视为不可解析（源码不会编译过）。 */
    private fun entriesOfPairs(
        expressions: List<PsiExpression>,
        resolveVariables: Boolean,
    ): ResolvedMapLiteral {
        val entries = mutableListOf<Pair<String, SqlValue>>()
        val multiEntries = mutableListOf<Pair<String, List<SqlValue>>>()
        var resolved = expressions.size % 2 == 0
        var index = 0
        while (index + 1 < expressions.size) {
            val key = resolveMapKeyText(expressions[index])
            if (key == null) {
                resolved = false
            } else {
                entries += key to mapValueOf(expressions[index + 1], resolveVariables)
                multiEntries += key to mapValuesOf(expressions[index + 1], resolveVariables)
            }
            index += 2
        }
        return ResolvedMapLiteral(entries, resolved, multiEntries)
    }

    /** `Map.ofEntries(Map.entry(k, v), ...)`：每个实参必须是 `entry(k, v)` 调用。 */
    private fun entriesOfEntries(
        expressions: List<PsiExpression>,
        resolveVariables: Boolean,
    ): ResolvedMapLiteral {
        val entries = mutableListOf<Pair<String, SqlValue>>()
        val multiEntries = mutableListOf<Pair<String, List<SqlValue>>>()
        var resolved = true
        for (expression in expressions) {
            val entryCall = expression as? PsiMethodCallExpression
            val entryArgs = entryCall?.argumentList?.expressions
            if (entryCall == null || entryCall.methodExpression.referenceName != "entry" ||
                entryArgs == null || entryArgs.size < 2
            ) {
                resolved = false
                continue
            }
            val key = resolveMapKeyText(entryArgs[0])
            if (key == null) {
                resolved = false
            } else {
                entries += key to mapValueOf(entryArgs[1], resolveVariables)
                multiEntries += key to mapValuesOf(entryArgs[1], resolveVariables)
            }
        }
        return ResolvedMapLiteral(entries, resolved, multiEntries)
    }

    /**
     * builder 链形态：`MapUtil.builder(...).put(a, 1).put(b, 2).build()` / `.map()`。
     *
     * 顺序：PSI 外层是**最后一次** put，[collectCallChain] 由内向外回溯，得到的 put 列表
     * 恰好是源码顺序（`a` 在前），无需再反转。
     *
     * 链上与链首的对象识别：
     *  - 链首若是 `MapUtil.builder(...)` / `MapBuilder.create()` 调用，从第二个元素起算 put；
     *  - 链首落在**指向 builder 初始化的变量**上（`MapBuilder<K, V> b = MapUtil.builder(); b.put(...)`）
     *    时按同一口径识别；
     *  - 链上出现 put 以外的中段调用（`remove` / `extend` 等）、或链首不是上述两种形态，
     *    一律返回 null（不猜语义，防止误吃 Lombok `Xxx.builder()...build()` 这类非 Map 链）。
     */
    private fun resolveMapBuilderChain(
        call: PsiMethodCallExpression,
        resolveVariables: Boolean,
    ): ResolvedMapLiteral? {
        val terminal = call.methodExpression.referenceName ?: return null
        if (terminal !in MAP_BUILDER_TERMINALS) return null
        val chain = collectCallChain(call)
        // 链首是否就是 builder 根调用（是则跳过它，它自己不是 put）
        val rootIsCall = chain.size >= 2 && isMapBuilderRoot(chain[0])
        val puts = chain.subList(if (rootIsCall) 1 else 0, chain.size - 1)
        if (puts.any { it.methodExpression.referenceName != PUT_METHOD }) return null
        if (!rootIsCall) {
            // 链首不是 builder 根调用时，它必须挂在指向 builder 的变量/字段上
            val rootQualifier = (puts.firstOrNull() ?: call).methodExpression.qualifierExpression
            if (!isMapBuilderRoot(rootQualifier)) return null
        }
        val entries = mutableListOf<Pair<String, SqlValue>>()
        val multiEntries = mutableListOf<Pair<String, List<SqlValue>>>()
        var resolved = true
        for (put in puts) {
            val args = put.argumentList.expressions
            if (args.size < 2) {
                resolved = false
                continue
            }
            val key = resolveMapKeyText(args[0])
            if (key == null) {
                resolved = false
            } else {
                entries += key to mapValueOf(args[1], resolveVariables)
                multiEntries += key to mapValuesOf(args[1], resolveVariables)
            }
        }
        return ResolvedMapLiteral(entries, resolved, multiEntries)
    }

    /**
     * builder 链起点判定：`MapUtil.builder(...)` / `MapBuilder.create()`，
     * 或指向这种初始化的局部变量（`MapBuilder<K, V> b = MapUtil.builder();` 之后的 `b.put(...)`）。
     */
    private fun isMapBuilderRoot(expression: PsiExpression?, depth: Int = 0): Boolean {
        if (expression == null || depth > MAP_LITERAL_MAX_DEPTH) return false
        if (expression is PsiReferenceExpression) {
            val variable = runCatching { expression.resolve() }.getOrNull() as? PsiVariable ?: return false
            return isMapBuilderRoot(variable.initializer, depth + 1)
        }
        val call = expression as? PsiMethodCallExpression ?: return false
        val rootMethodName = call.methodExpression.referenceName ?: return false
        if (rootMethodName !in MAP_BUILDER_ROOT_METHODS) return false
        val receiver = call.methodExpression.qualifierExpression?.text?.substringAfterLast('.') ?: return false
        return receiver in MAP_BUILDER_RECEIVERS
    }

    /**
     * `new HashMap<>()` / `new HashMap<>() {{ put(k, v); ... }}`。
     *
     *  - 无匿名类体：无实参 = 空 Map（可解析）；带实参（`new HashMap<>(source)`）内容不可知；
     *  - 双括号初始化：块内 `put` 调用按**文档顺序**收集（就是源码顺序，不需反转）。
     */
    private fun resolveNewMapLiteral(
        expression: PsiNewExpression,
        resolveVariables: Boolean,
    ): ResolvedMapLiteral? {
        if (!isMapType(expression.type)) return null
        val initializers = expression.anonymousClass?.initializers.orEmpty()
        if (initializers.isEmpty()) {
            val hasConstructorArgs = expression.argumentList?.expressions?.isNotEmpty() == true
            return if (hasConstructorArgs) UNRESOLVED_MAP else ResolvedMapLiteral(emptyList(), resolved = true)
        }
        val entries = mutableListOf<Pair<String, SqlValue>>()
        val multiEntries = mutableListOf<Pair<String, List<SqlValue>>>()
        var resolved = true
        for (initializer in initializers) {
            for (put in PsiTreeUtil.collectElementsOfType(initializer, PsiMethodCallExpression::class.java)) {
                if (put.methodExpression.referenceName != PUT_METHOD) continue
                val args = put.argumentList.expressions
                if (args.size < 2) {
                    resolved = false
                    continue
                }
                val key = resolveMapKeyText(args[0])
                if (key == null) {
                    resolved = false
                } else {
                    entries += key to mapValueOf(args[1], resolveVariables)
                    multiEntries += key to mapValuesOf(args[1], resolveVariables)
                }
            }
        }
        return ResolvedMapLiteral(entries, resolved, multiEntries)
    }

    /**
     * Map key → 字符串：只认字符串字面量，或**可追踪到字符串字面量**的变量/字段引用
     * （`static final String K = "name_like";`）。追踪不到 → null（调用方置 resolved=false）。
     *
     * key 是结构信息（决定列与算子），不受 resolveVariables 开关影响——关掉变量替换只影响
     * **值**是否内联，不该让整条条件消失。
     */
    private fun resolveMapKeyText(expression: PsiExpression, depth: Int = 0): String? {
        if (depth > MAP_KEY_MAX_DEPTH) return null
        return when (expression) {
            is PsiLiteralExpression -> expression.value as? String
            is PsiParenthesizedExpression -> expression.expression?.let { resolveMapKeyText(it, depth + 1) }
            is PsiReferenceExpression -> {
                val variable = runCatching { expression.resolve() }.getOrNull() as? PsiVariable ?: return null
                val initializer = variable.initializer ?: return null
                resolveMapKeyText(initializer, depth + 1)
            }
            else -> null
        }
    }

    /**
     * Map 多值求值（T-MSW `_in` / `_between`）：把 `List.of(...)` / `Set.of(...)` /
     * `Arrays.asList(...)` / 数组字面量展开成多个 [SqlValue]；其余表达式退化为单元素列表。
     */
    private fun mapValuesOf(expression: PsiExpression, resolveVariables: Boolean): List<SqlValue> {
        val call = expression as? PsiMethodCallExpression
        if (call != null) {
            val name = call.methodExpression.referenceName
            val receiver = call.methodExpression.qualifierExpression?.text?.substringAfterLast('.')
            if (receiver in MULTI_VALUE_RECEIVERS && name in MULTI_VALUE_METHODS) {
                return call.argumentList.expressions.map { mapValueOf(it, resolveVariables) }
            }
        }
        val newExpression = expression as? PsiNewExpression
        val arrayInitializer = newExpression?.arrayInitializer
        if (arrayInitializer != null) {
            return arrayInitializer.initializers.map { mapValueOf(it, resolveVariables) }
        }
        return listOf(mapValueOf(expression, resolveVariables))
    }

    /** 多值静态工厂的接收者简单类名。 */
    private val MULTI_VALUE_RECEIVERS = setOf("List", "Set", "Arrays", "CollUtil", "CollectionUtil")

    /** 多值静态工厂的方法名。 */
    private val MULTI_VALUE_METHODS = setOf(
        "of", "asList", "newArrayList", "newHashSet", "singletonList", "singleton",
    )

    /** Map 值求值：与常规实参同口径（开关关闭时恒占位符，源码常量恒内联）。 */
    private fun mapValueOf(expression: PsiExpression, resolveVariables: Boolean): SqlValue =
        if (resolveVariables) ExpressionEvaluator.evaluate(expression) else SqlValue.Placeholder(expression.text)

    /** 类型是否为 Map：先按类名（`resolve()` 失败时用 presentableText 兜底），再按继承链判定。 */
    private fun isMapType(type: PsiType?): Boolean {
        if (type == null) return false
        val className = (type as? PsiClassType)?.resolve()?.name
            ?: type.presentableText.substringBefore('<').substringAfterLast('.')
        if (className in MAP_TYPE_NAMES) return true
        return runCatching { InheritanceUtil.isInheritor(type, JAVA_UTIL_MAP) }.getOrDefault(false)
    }
}
