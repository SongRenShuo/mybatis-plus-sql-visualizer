package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.Connector
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.OrderByItem
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SetClause
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.psi.ArgResolver
import cn.song.mybatisplus.visualizer.psi.ExpressionEvaluator
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiField
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiNewExpression
import com.intellij.psi.PsiParenthesizedExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiType
import com.intellij.psi.PsiVariable
import com.intellij.psi.search.searches.ReferencesSearch

/**
 * Querydsl 转换器（QD，M44 其他 ORM 第一批，矩阵 §3）。
 *
 * `JPAQueryFactory` receiver（`private JPAQueryFactory queryFactory = new JPAQueryFactory(em);`）链 +
 * **表达式树 walker**——where 实参是 Operation mixin 表达式树而非平铺链（javap querydsl-jpa 5.1.0 /
 * querydsl-core 5.1.1 实证）：
 *
 * ```
 * queryFactory.selectFrom(QUser.user)
 *     .where(QUser.user.status.eq(1), user.name.contains("x"))
 *     .orderBy(QUser.user.id.desc())
 *     .limit(10).offset(5)
 *     .fetchOne()
 * ```
 *
 * ## 表达式树解析
 *  - 根：Q 类静态字段（`QUser.user`）或 Q 类型变量（`QUser user = QUser.user;`）——
 *    Q 类 superType（EntityPathBase/BeanPath）泛型参数拿实体类 → [JpaEntityResolver] 出 TableInfo；
 *  - receiver 链末段属性名（`status`）→ 实体列名（按 @Table/@Column 注解映射，缺省 snake 兜底）；
 *  - op（javap SimpleExpression/ComparableExpression/StringExpression/BooleanExpression）：
 *    eq/ne/gt/goe/lt/loe → Simple；in/notIn → In；isNull/isNotNull → Unary；
 *    like/notLike → Like；contains/startsWith/endsWith → Like（% 位置映射）；
 *    between/notBetween → Between；isTrue/isFalse → = TRUE/FALSE；
 *  - and/or/not → Group（嵌套表达式递归 [parsePredicate]，谓词变量有界追踪，深度 ≤ 5）；
 *  - BooleanBuilder 动态累积（`b.and(p1).or(p2)`）→ ReferencesSearch 收集 and/or 链；
 *  - Expressions.*Template 等未支持形态 → 该谓词跳过（不出错误 SQL）。
 *
 * ## 链面
 *  - selectFrom(Q 根)/select(...)/from(...)；orderBy(path.desc())；limit/offset → 分页；
 *  - 写路径：update(根).set(path, 值).where(...).execute() / delete(根).where(...).execute() /
 *    insert(根).columns(paths).values(vals).execute()；
 *  - 终结点 fetch/fetchOne/fetchFirst/execute（fetchCount/fetchResults 已弃用，忽略）。
 *
 * ## 预览口径
 *  Q 类只携带 Java 属性名，列名 = 实体 JPA 注解映射（复用 [JpaEntityResolver]）——
 *  预览注释恒标注「按实体注解映射的近似 SQL」。
 *
 * ## 边界（MVP）
 *  - join 基础形态暂不建模（出现 join 段降级注释）；JPAExpressions 子查询、Expressions.*Template、
 *    CaseBuilder、PathBuilder 动态路径（get(String)）、GroupBy 投影暂不建模。
 */
object QuerydslConverter {

    // ------------------------------------------------------------------
    // 结果模型
    // ------------------------------------------------------------------

    /** Querydsl 预览结果。 */
    data class QdPreview(
        val methodName: String,
        val statement: SqlStatement?,
        val sql: String,
        val paramSources: List<String> = emptyList(),
        val paramHints: List<ParamHint> = emptyList(),
        val tableName: String = "",
        val columns: List<String> = emptyList(),
        val warning: String? = null,
    )

    // ------------------------------------------------------------------
    // 名单
    // ------------------------------------------------------------------

    /** JPAQueryFactory entry 方法（javap JPAQueryFactory：10 方法）。 */
    private val ENTRY_METHODS: Set<String> = setOf(
        "select", "selectDistinct", "selectOne", "selectZero", "selectFrom", "from", "query",
        "update", "delete", "insert",
    )

    /** 比较 op → SQL 操作符（javap SimpleExpression/ComparableExpression）。 */
    private val COMPARE_OPS: Map<String, String> = mapOf(
        "eq" to "=", "ne" to "!=",
        "gt" to ">", "goe" to ">=",
        "lt" to "<", "loe" to "<=",
    )

    /** 集合 / 一元 / LIKE / BETWEEN op（javap SimpleExpression/StringExpression）。 */
    private val IN_OPS: Set<String> = setOf("in", "notIn")
    private val UNARY_OPS: Map<String, String> = mapOf("isNull" to "IS NULL", "isNotNull" to "IS NOT NULL")

    /** LIKE op → (position, negated)（contains→%v%、startsWith→v%、endsWith→%v）。 */
    private val LIKE_OPS: Map<String, Pair<LikePosition, Boolean>> = mapOf(
        "like" to (LikePosition.NONE to false),
        "notLike" to (LikePosition.NONE to true),
        "likeIgnoreCase" to (LikePosition.NONE to false),
        "contains" to (LikePosition.ANYWHERE to false),
        "containsIgnoreCase" to (LikePosition.ANYWHERE to false),
        "startsWith" to (LikePosition.RIGHT to false),
        "startsWithIgnoreCase" to (LikePosition.RIGHT to false),
        "endsWith" to (LikePosition.LEFT to false),
        "endsWithIgnoreCase" to (LikePosition.LEFT to false),
    )

    private val BETWEEN_OPS: Set<String> = setOf("between", "notBetween")
    private val BOOLEAN_OPS: Set<String> = setOf("isTrue", "isFalse")

    /** 逻辑组合 op（BooleanExpression/BooleanBuilder）。 */
    private val GROUP_OPS: Set<String> = setOf("and", "or", "not")

    /** join 段方法（降级注释用；无 fullJoin——JPQL 限制）。 */
    private val JOIN_METHODS: Set<String> = setOf("join", "innerJoin", "leftJoin", "rightJoin", "fetchJoin")

    /** 终结点（fetchCount/fetchResults 已弃用，忽略）。 */
    private val TERMINALS: Set<String> = setOf("fetch", "fetchOne", "fetchFirst", "iterate", "stream", "execute")

    /** 谓词变量 / BooleanBuilder 追踪深度守卫。 */
    private const val MAX_TRACE_DEPTH = 5

    private const val MAX_CHAIN_DEPTH = 32

    /** 留痕摘要里单个实参的字符上限（超长表达式截断，避免挤爆面板红字）。 */
    internal const val MAX_TRACE_ARG_LENGTH = 60

    /** D295：拒绝产出文案里的家族名（让用户知道是哪条链没解析出来）。 */
    private const val FAMILY_LABEL = "Querydsl"

    /** Q 路径类型后缀（javap EntityPathBase 系：StringPath/NumberPath/...）。 */
    private const val PATH_TYPE_SUFFIX = "Path"

    // ------------------------------------------------------------------
    // 识别与入口
    // ------------------------------------------------------------------

    /** 调用是否为 Querydsl 链头（entry 方法名 + receiver 类型启发）。 */
    fun isQuerydslCall(call: PsiMethodCallExpression): Boolean = runCatching {
        val methodName = call.methodExpression.referenceName ?: return@runCatching false
        if (methodName !in ENTRY_METHODS) return@runCatching false
        receiverIsFactory(call)
    }.getOrDefault(false)

    /** receiver 是否为 JPAQueryFactory（变量声明类型 / 表达式类型；负例守卫：普通 receiver 不识别）。 */
    private fun receiverIsFactory(call: PsiMethodCallExpression): Boolean {
        val qualifier = call.methodExpression.qualifierExpression ?: return false
        if (qualifier is PsiReferenceExpression) {
            (qualifier.resolve() as? PsiVariable)?.let { variable ->
                if ((variable.type as? PsiClassType)?.className == "JPAQueryFactory") return true
            }
        }
        return (qualifier.type as? PsiClassType)?.className == "JPAQueryFactory"
    }

    /**
     * 转换 Querydsl 链（链上任意位置调用均可，自动回溯 entry）。
     * 非 Querydsl 链 / 实体不可解析 → null（交回既有管道）。
     */
    fun convert(call: PsiMethodCallExpression, resolveVariables: Boolean = true): QdPreview? = runCatching {
        convertInternal(call, resolveVariables)
    }.getOrNull()

    private fun convertInternal(call: PsiMethodCallExpression, resolveVariables: Boolean): QdPreview? {
        val entry = findEntryCall(call, MAX_CHAIN_DEPTH) ?: return null
        val entryName = entry.methodExpression.referenceName ?: return null
        val segments = collectSegments(entry)

        val ctx = QdCtx(resolveVariables)
        for (segment in segments.drop(1)) {
            when (segment.methodExpression.referenceName) {
                "where" -> {
                    for (arg in segment.argumentList.expressions) {
                        parsePredicate(arg, ctx, 0)?.let { ctx.conditions.add(it) }
                    }
                }
                "orderBy" -> ctx.addOrderBy(parseOrderBy(segment, ctx))
                "limit" -> ctx.limit = segment.argumentList.expressions.firstOrNull()
                    ?.let { ExpressionEvaluator.evaluate(it) }?.let { LimitClause(count = it) }
                "offset" -> ctx.offset = segment.argumentList.expressions.firstOrNull()
                    ?.let { ExpressionEvaluator.evaluate(it) }
                "set" -> parseSet(segment, ctx)
                "columns" -> {
                    ctx.columnsSegmentSeen = true
                    ctx.insertColumnSlots = parsePathColumns(segment, ctx)
                }
                "values" -> ctx.insertValues = segment.argumentList.expressions.map { ExpressionEvaluator.evaluate(it) }.toMutableList()
                in JOIN_METHODS -> ctx.joinSegmentSeen = true
                // D301 Q7：GROUP BY / HAVING 此前整段丢弃（`-> Unit`）——聚合行形状会反转
                // （按 X 分组变成全表聚合），且零提示。restrict 继续静默：它对 SQL 无副作用。
                "groupBy" -> parseGroupBy(segment, ctx)
                "having" -> parseHaving(segment, ctx)
                "restrict" -> Unit
                else -> Unit
            }
        }

        // entry 实参：selectFrom(QUser.user)/update(根)/delete(根)/insert(根) 的根路径；
        // select(...) 的投影列
        if (entryName == "select" || entryName == "selectDistinct") {
            for (arg in entry.argumentList.expressions) {
                val path = resolvePath(arg, ctx, 0)
                if (path == null) {
                    // D306b：此前 `resolvePath(...)?.let{}` 把失败项静默跳过——`selectColumns` 空时
                    // `SqlGenerator` 无条件回退「全部列」，投影语义被静默替换成 SELECT *。
                    // 走与 orderBy/groupBy 同一留痕池（`select` 属结构族，不触发零条件闸门）。
                    ctx.traceUnparsed(entryName, arg)
                    continue
                }
                ctx.selectColumns.add(ctx.columnRefOf(path))
            }
        }
        val rootPath = entry.argumentList.expressions.firstOrNull()?.let { resolveRootPath(it, ctx, 0) }
        val entityClass = rootPath?.entityClass ?: run {
            // select(QUser.user.id, ...) 形态：从首个投影路径反查实体
            entry.argumentList.expressions.firstNotNullOfOrNull { resolvePath(it, ctx, 0) }?.entityClass
        } ?: return null
        val table = ctx.tableOf(entityClass)

        val notes = mutableListOf("Querydsl：Q 类仅携带 Java 属性名，列名按实体注解映射的近似 SQL")
        if (ctx.joinSegmentSeen) notes += "join(...)：基础 join 形态本版本暂不建模，预览不含 JOIN 子句"
        val statement: SqlStatement?
        val sql: String
        val params: List<String>
        val hints: List<ParamHint>
        when (entryName) {
            "update" -> {
                // 普查批：update 无 where → notes + 警示（对齐同函数 delete 分支既有形态）
                if (ctx.conditions.isEmpty()) notes += "无 WHERE 条件：update(根).execute() 将更新全表（运行时 Querydsl update 无条件即全改）"
                statement = UpdateStatement(
                    table, ctx.sets, ctx.conditions,
                    unparsedSets = ctx.unparsedSets.toList(),
                    unknownMethods = ctx.unknownMethods.toList(),
                )
                val generated = SqlGenerator.generateWithParams(statement)
                sql = generated.sql
                params = generated.unresolvedParams
                hints = generated.paramHints
            }
            "delete" -> {
                if (ctx.conditions.isEmpty()) notes += "无 WHERE 条件：delete(根).execute() 将删除全表（运行时 Querydsl delete 无条件即全删）"
                statement = DeleteStatement(
                    table, ctx.conditions,
                    unknownMethods = ctx.unknownMethods.toList(),
                )
                val generated = SqlGenerator.generateWithParams(statement)
                sql = generated.sql
                params = generated.unresolvedParams
                hints = generated.paramHints
            }
            "insert" -> {
                // insert(根).columns(path...).values(v...)：列/值按位置对齐（D301 Q5：绝不压缩下标）。
                // 无 columns 段 → 实体全列（运行时 Querydsl insert 的默认语义）。
                val pairs: List<InsertPair> = if (!ctx.columnsSegmentSeen) {
                    table.allColumnNames.mapIndexed { index, name ->
                        InsertPair(ColumnRef(columnName = name), ctx.insertValues.getOrNull(index), index)
                    }
                } else {
                    // 列解析失败时**整对剔除**（列 + 它的值一起丢），而不是只丢列——
                    // 只丢列会让后续值整体前移，渲染出「语法合法、数据错位」的 INSERT。
                    ctx.insertColumnSlots.mapIndexedNotNull { index, column ->
                        column?.let { InsertPair(it, ctx.insertValues.getOrNull(index), index) }
                    }
                }
                val colNames = pairs.map { it.column.columnName }
                val valueTexts = pairs.map { (it.value as? SqlValue.Literal)?.raw ?: "?" }
                sql = "INSERT INTO ${table.tableName} (${colNames.joinToString(", ")})\nVALUES (${valueTexts.joinToString(", ")})"
                params = pairs.map { (it.value as? SqlValue.Placeholder)?.source ?: "values[${it.valueIndex}]" }
                hints = pairs.map { ParamHint(quote = it.value?.let { value -> value is SqlValue.Placeholder } ?: true) }
                statement = null
            }
            else -> {
                statement = SelectStatement(
                    table,
                    selectColumns = ctx.selectColumns,
                    tableAlias = null,
                    conditions = ctx.conditions,
                    groupBy = ctx.groupBy,
                    having = ctx.having,
                    orderBy = ctx.orderBy,
                    limit = ctx.limit?.let { LimitClause(offset = ctx.offset ?: it.offset, count = it.count) },
                    unknownMethods = ctx.unknownMethods.toList(),
                )
                val generated = SqlGenerator.generateWithParams(statement)
                sql = generated.sql
                params = generated.unresolvedParams
                hints = generated.paramHints
            }
        }
        // D295：零条件 + 有未识别条件段 → 拒绝产出（与 Wrapper 路径 REFUSE_CONDITIONLESS 同判据）。
        // 拒绝时**连 notes 一起丢**：`-- 无 WHERE 条件：…将更新全表` 这类附注断言的是「用户没写条件」，
        // 与本形态（写了但解析不了）互相打脸。
        if (shouldRefuseConditionless(statement)) {
            return QdPreview(
                methodName = entryName,
                statement = statement,
                sql = "",
                tableName = table.tableName,
                columns = table.allColumnNames,
                warning = conditionlessUnknownsRefusal(FAMILY_LABEL, statement!!.unknownMethods),
            )
        }
        return QdPreview(
            methodName = entryName,
            statement = statement,
            sql = sql + notes.joinToString("") { "\n-- $it" },
            paramSources = params,
            paramHints = hints,
            tableName = table.tableName,
            columns = table.allColumnNames,
            // D301 的 buildWarningText 管「无 statement 的链（INSERT）+ 写族无 WHERE」，
            // D295 的 mergedChainWarning 管「statement 上的 unknownMethods / unparsedSets」，两者互补。
            warning = mergedChainWarning(statement, buildWarningText(entryName, ctx, statement)),
        )
    }

    /** INSERT 的一对「列 → 对应值」（[valueIndex] 保留原 values 下标，供参数来源描述）。 */
    private data class InsertPair(val column: ColumnRef, val value: SqlValue?, val valueIndex: Int)

    /**
     * 面板警示文案。
     *
     * SELECT / UPDATE / DELETE 的「未识别方法 / SET 失败」走 `SqlStatement` 字段，由
     * [cn.song.mybatisplus.visualizer.ui.SqlPreviewService.buildWarning] 统一渲染（D295 起
     * `convertOtherOrm` 对三家 ORM 也调用它）——这里**不重复造一套措辞**（L117：判据与文案同源）。
     * INSERT 没有语句模型（`statement = null`），够不上那条通道，只能就地给一句。
     */
    private fun buildWarningText(entryName: String, ctx: QdCtx, statement: SqlStatement?): String? {
        val parts = mutableListOf<String>()
        when {
            entryName == "delete" && ctx.conditions.isEmpty() -> parts += "⚠ 无 WHERE 条件，将删除全表数据！"
            entryName == "update" && ctx.conditions.isEmpty() -> parts += "⚠ 无 WHERE 条件，将更新全表数据！"
        }
        if (statement == null && ctx.unknownMethods.isNotEmpty()) {
            parts += "⚠ Querydsl：有 ${ctx.unknownMethods.size} 处语句成分无法静态解析，未出现在 SQL 中：" +
                ctx.unknownMethods.joinToString("、") { "`$it`" }
        }
        return parts.joinToString("\n").ifBlank { null }
    }

    // ------------------------------------------------------------------
    // 段解析
    // ------------------------------------------------------------------

    /** orderBy(QUser.user.id.desc(), ...) → ORDER BY。 */
    private fun parseOrderBy(segment: PsiMethodCallExpression, ctx: QdCtx): List<OrderByItem> {
        val items = mutableListOf<OrderByItem>()
        for (arg in segment.argumentList.expressions) {
            // D301 Q6：ORDER BY 变短会配合分页把行错位（第 2 页渲染成第 1 页的后续）——失败项必须留痕
            val call = arg as? PsiMethodCallExpression
            val asc = when (call?.methodExpression?.referenceName) {
                "desc" -> false
                "asc" -> true
                else -> null
            }
            if (call == null || asc == null) {
                ctx.traceUnparsed("orderBy", arg)
                continue
            }
            val path = resolvePath(call.methodExpression.qualifierExpression, ctx, 0)
            if (path == null) {
                ctx.traceUnparsed("orderBy", arg)
                continue
            }
            items += OrderByItem(ctx.columnRefOf(path), asc)
        }
        return items
    }

    /** groupBy(path...) → GROUP BY 列（D301 Q7：此前整段丢弃）。 */
    private fun parseGroupBy(segment: PsiMethodCallExpression, ctx: QdCtx) {
        for (arg in segment.argumentList.expressions) {
            val path = resolvePath(arg, ctx, 0)
            if (path == null) {
                ctx.traceUnparsed("groupBy", arg)
                continue
            }
            ctx.groupBy.add(ctx.columnRefOf(path))
        }
    }

    /** having(谓词) → HAVING 条件（D301 Q7：此前整段丢弃）。 */
    private fun parseHaving(segment: PsiMethodCallExpression, ctx: QdCtx) {
        for (arg in segment.argumentList.expressions) {
            val before = ctx.unknownMethods.size
            val condition = parsePredicate(arg, ctx, 0)
            if (condition == null) {
                // 谓词叶子多半已留痕；只在什么都没记下时补一条 having 级别的
                if (ctx.unknownMethods.size == before) ctx.traceUnparsed("having", arg)
                continue
            }
            // SelectStatement.having 是单条件模型；多个实参时按 AND 组折叠，不丢任何一个。
            ctx.having = ctx.having?.let { Condition.Group(Connector.AND, listOf(it, condition)) } ?: condition
        }
    }

    /** update 系 set(path, 值) → SET 子句。 */
    private fun parseSet(segment: PsiMethodCallExpression, ctx: QdCtx) {
        // D301 Q4：此前失败静默 return，而 sets 全空会让 SqlGenerator 的
        // `if (sets.isNotEmpty())` 整段不渲染 → 产出 `UPDATE t_user WHERE id = 1`（语法非法）零提示。
        // 走已存在的 unparsedSets 通道（buildWarning 已渲染它）。
        val args = segment.argumentList.expressions
        val path = args.firstOrNull()?.let { resolvePath(it, ctx, 0) }
        val value = args.getOrNull(1)?.let { ExpressionEvaluator.evaluate(it) }
        if (path == null || value == null) {
            ctx.traceUnparsedSet(segment)
            return
        }
        ctx.sets.add(SetClause(column = ctx.columnRefOf(path), value = value))
    }

    /**
     * columns(path...) → INSERT 列槽（与实参**等长**）。
     *
     * D301 Q5：**列解析失败时保留占位、绝不压缩下标**。原实现用 `mapNotNull` 直接滤掉失败列，
     * 于是 `columns(a, b, c)` 里只有 `b` 失败时列清单变成 `[a, c]`，而 values 仍按下标取——
     * `c` 拿到了 `b` 的值，产出**语法合法、数据错位**的 INSERT（比少列危险得多）。
     * 返回等长槽列表（失败位 null），由渲染点成对剔除列与对应值。
     */
    private fun parsePathColumns(segment: PsiMethodCallExpression, ctx: QdCtx): List<ColumnRef?> =
        segment.argumentList.expressions.map { arg ->
            val path = resolvePath(arg, ctx, 0)
            if (path == null) {
                ctx.traceUnparsed("columns", arg)
                null
            } else {
                ctx.columnRefOf(path)
            }
        }

    // ------------------------------------------------------------------
    // 表达式树 walker（谓词 → Condition）
    // ------------------------------------------------------------------

    /**
     * 谓词表达式 → Condition（递归）：
     *  - 谓词变量（`Predicate p = ...`）有界追踪初始化式；BooleanBuilder 变量收集 and/or 引用链；
     *  - 方法调用形态：op = 方法名，receiver = 属性路径，实参求值；
     *  - and/or/not → Group 递归组合。
     *
     * D301（Q1/Q2）：**每个失败点都留痕**。此前失败一律 `return null`，后果分两档：
     *  - `where(p1, p2, ...)` 变长实参里丢一条 = 少一个 AND（触发面很宽：receiver 是方法调用时
     *    `resolvePath` 进不了 `while` 循环 → null，`Expressions.*Template`、`eqAny/eqAll` 同样落空）；
     *  - `a.and(不支持的谓词)` 退化成 `a` —— **把 AND 悄悄消掉**，SQL 看起来完全正常。
     *
     * 空集合 IN 早退（`values.isEmpty()`）**不留痕**：那是合法空语义，不是解析失败（计划册 §1.9.7）。
     */
    private fun parsePredicate(expr: PsiExpression?, ctx: QdCtx, depth: Int): Condition? {
        if (expr == null || depth > MAX_TRACE_DEPTH) return null
        // 括号包裹（`where((a.or(b)))`）：剥开后按内层语义解析，不因 PSI 多包一层就整条丢弃
        if (expr is PsiParenthesizedExpression) {
            return parsePredicate(expr.expression, ctx, depth)
        }
        // 谓词变量追踪
        if (expr is PsiReferenceExpression) {
            val resolved = expr.resolve()
            if (resolved is PsiVariable) {
                // BooleanBuilder 必须先分流：它的初始化式是 `new BooleanBuilder(...)`（PsiNewExpression），
                // 走下面的初始式解析会落进「不是方法调用」分支留下假告警（空 builder 是合法形态）。
                if (isBooleanBuilderType(resolved.type)) {
                    return booleanBuilderCondition(resolved, ctx, depth)
                }
                // 初始化式能解析出来 → 用它；初始化式自己失败时已在叶子处留痕，这里不重复记变量名
                val before = ctx.unknownMethods.size
                resolved.initializer?.let { init ->
                    parsePredicate(init, ctx, depth + 1)?.let { return it }
                }
                if (ctx.unknownMethods.size == before) ctx.traceExpression(expr)
                return null
            }
            // 谓词变量（方法参数、跨方法 builder 等）静态不可还原 —— 条件消失，必须可见
            ctx.traceExpression(expr)
            return null
        }
        if (expr !is PsiMethodCallExpression) {
            ctx.traceExpression(expr)
            return null
        }
        val op = expr.methodExpression.referenceName ?: run {
            ctx.traceExpression(expr)
            return null
        }
        val receiver = expr.methodExpression.qualifierExpression
        return when {
            op in GROUP_OPS -> {
                val connector = if (op == "or") Connector.OR else Connector.AND
                if (op == "not") {
                    val before = ctx.unknownMethods.size
                    val child = receiver?.let { parsePredicate(it, ctx, depth + 1) }
                    if (child == null) {
                        // 子谓词已在叶子处留痕；只有「什么都没记下」时才补一条，避免同一事实说两遍
                        if (ctx.unknownMethods.size == before) ctx.traceLabel(callLabel(expr))
                        return null
                    }
                    return Condition.Group(Connector.AND, listOf(child), negated = true)
                } else {
                    val before = ctx.unknownMethods.size
                    val left = receiver?.let { parsePredicate(it, ctx, depth + 1) }
                    val right = expr.argumentList.expressions.firstOrNull()
                        ?.let { parsePredicate(it, ctx, depth + 1) }
                    return when {
                        left != null && right != null -> Condition.Group(connector, listOf(left, right))
                        // 单子收缩：能解析的那半原样出，丢掉的 AND 由失败侧留痕说明
                        left != null -> left
                        right != null -> right
                        else -> {
                            if (ctx.unknownMethods.size == before) ctx.traceLabel(callLabel(expr))
                            null
                        }
                    }
                }
            }
            op in COMPARE_OPS -> {
                val column = receiver?.let { resolvePath(it, ctx, depth) }?.let { ctx.columnRefOf(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                val value = expr.argumentList.expressions.firstOrNull()?.let { ExpressionEvaluator.evaluate(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                Condition.Simple(column, COMPARE_OPS[op]!!, value)
            }
            op in IN_OPS -> {
                val column = receiver?.let { resolvePath(it, ctx, depth) }?.let { ctx.columnRefOf(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                val values = expr.argumentList.expressions.map { ExpressionEvaluator.evaluate(it) }
                if (values.isEmpty()) null else Condition.In(column, negated = op == "notIn", values = values)
            }
            op in UNARY_OPS -> {
                val column = receiver?.let { resolvePath(it, ctx, depth) }?.let { ctx.columnRefOf(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                Condition.Unary(column, UNARY_OPS[op]!!)
            }
            op in LIKE_OPS -> {
                val column = receiver?.let { resolvePath(it, ctx, depth) }?.let { ctx.columnRefOf(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                val (position, negated) = LIKE_OPS[op]!!
                val value = expr.argumentList.expressions.firstOrNull()?.let { ExpressionEvaluator.evaluate(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                Condition.Like(column, negated, value, position)
            }
            op in BETWEEN_OPS -> {
                val column = receiver?.let { resolvePath(it, ctx, depth) }?.let { ctx.columnRefOf(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                val lo = expr.argumentList.expressions.getOrNull(0)?.let { ExpressionEvaluator.evaluate(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                val hi = expr.argumentList.expressions.getOrNull(1)?.let { ExpressionEvaluator.evaluate(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                Condition.Between(column, negated = op == "notBetween", lo = lo, hi = hi)
            }
            op in BOOLEAN_OPS -> {
                val column = receiver?.let { resolvePath(it, ctx, depth) }?.let { ctx.columnRefOf(it) }
                    ?: run { ctx.traceLabel(callLabel(expr)); return null }
                Condition.Simple(column, "=", SqlValue.Literal(if (op == "isTrue") "TRUE" else "FALSE"))
            }
            // 不在任何 op 名单里的方法（`Expressions.*Template` / `eqAny` / `eqAll` / case builder /
            // 自研扩展谓词）：条件整条消失且此前零提示 —— 这是 Q1 触发面最宽的一处。
            else -> {
                ctx.traceLabel(callLabel(expr))
                null
            }
        }
    }

    /**
     * 谓词调用的可读摘要：`eq(Expressions.lower(QUser.user.name), "x")`。
     *
     * receiver 是**方法调用**时把它作为首项带上（那正是 `resolvePath` 解析不了、条件丢失的形态，
     * 只写 `eq("x")` 用户对不上是哪一条）；receiver 是普通路径时列名已在 SQL 里可见，不重复。
     */
    private fun callLabel(call: PsiMethodCallExpression): String {
        val op = call.methodExpression.referenceName ?: return argLabel(call)
        val parts = mutableListOf<String>()
        val receiver = call.methodExpression.qualifierExpression
        if (receiver is PsiMethodCallExpression) parts += argLabel(receiver)
        parts += call.argumentList.expressions.map { argLabel(it) }
        return if (parts.isEmpty()) op else "$op(${parts.joinToString(", ")})"
    }

    /** BooleanBuilder 变量 and/or 引用链收集（`b.and(p1).or(p2)`）→ AND 组（OR 内嵌组）；按源码顺序连接。 */
    private fun booleanBuilderCondition(variable: PsiVariable, ctx: QdCtx, depth: Int): Condition? {
        if (depth > MAX_TRACE_DEPTH) {
            return null
        }
        // 初始谓词。两种 initializer 形态都要认（D306a）：
        //  - `new BooleanBuilder(pred)`      → initializer 是 PsiNewExpression（构造器实参）
        //  - `new BooleanBuilder().and(pred)` → initializer 是 PsiMethodCallExpression（链式首参）
        // 此前只认后者，`as? PsiMethodCallExpression` 对前者恒为 null → 初始谓词整条丢失；
        // 若变量此后没有 and/or 引用，conditions 空且零留痕 → 静默产出无 WHERE 的 SELECT。
        // `new BooleanBuilder()` 无参形态仍必须「零初始谓词」（合法空 builder，不得留痕）。
        val initArg = when (val init = variable.initializer) {
            is PsiNewExpression -> init.argumentList?.expressions?.firstOrNull()
            is PsiMethodCallExpression -> init.argumentList.expressions.firstOrNull()
            else -> null
        }
        val initPredicate = initArg?.let { arg ->
            val before = ctx.unknownMethods.size
            val parsed = parsePredicate(arg, ctx, depth + 1)
            // 谓词叶子自己留过痕（未知 op / 变量）就不重复记；什么都没记下才补一条构造器级别的
            if (parsed == null && ctx.unknownMethods.size == before) {
                ctx.traceUnparsed("BooleanBuilder", arg)
            }
            parsed
        }
        val conditions = mutableListOf<Condition>()
        initPredicate?.let { conditions.add(it) }
        var sawOr = false
        data class RefEntry(val offset: Int, val op: String?, val call: PsiMethodCallExpression)
        // T-HiddenBugPerfScan 券 Y17：ReferencesSearch 仓内定性「较重」（psi/WrapperCache.kt）——
        // 曾每次预览裸跑全默认 scope（字段变量时为全项目）；限 useScope 到变量可见域。
        val refs = ReferencesSearch.search(variable, variable.useScope).mapNotNull { reference ->
            val ref = reference.element as? PsiReferenceExpression ?: return@mapNotNull null
            // .and(pred) / .or(pred)：引用的父是 methodExpression → 调用
            val call = ref.parent?.parent as? PsiMethodCallExpression ?: return@mapNotNull null
            val op = call.methodExpression.referenceName
            if (op != "and" && op != "or") return@mapNotNull null
            RefEntry(call.textRange.startOffset, op, call)
        }.sortedBy { it.offset }
        for (entry in refs) {
            // D301 Q3：单条失败此前是裸 `continue`——该条条件从 WHERE 里消失且零提示；
            // 全部失败时 WHERE 整段消失，比「少一条」更危险。
            val before = ctx.unknownMethods.size
            val arg = entry.call.argumentList.expressions.firstOrNull()?.let { parsePredicate(it, ctx, depth + 1) }
            if (arg == null) {
                if (ctx.unknownMethods.size == before) ctx.traceUnparsed(entry.op ?: "and", entry.call)
                continue
            }
            if (entry.op == "or" && conditions.isNotEmpty()) {
                sawOr = true
                val prev = conditions.removeAt(conditions.size - 1)
                conditions.add(Condition.Group(Connector.OR, listOf(prev, arg)))
            } else {
                conditions.add(arg)
            }
        }
        if (conditions.isEmpty()) {
            // 空 builder 是合法形态（`new BooleanBuilder()` 无 and/or 引用），不能报；
            // 但**有引用却一条都没还原出来**说明条件真的丢了，必须留痕（计划册 Q3 修法）。
            if (refs.isNotEmpty()) ctx.traceName(variable.name ?: "BooleanBuilder")
            return null
        }
        return if (sawOr || conditions.size == 1) {
            conditions.first()
        } else {
            Condition.Group(Connector.AND, conditions)
        }
    }

    private fun isBooleanBuilderType(type: PsiType?): Boolean =
        (type as? PsiClassType)?.className == "BooleanBuilder"

    // ------------------------------------------------------------------
    // Q 路径解析（根 → 实体；属性 → 列）
    // ------------------------------------------------------------------

    /**
     * 路径解析产物。
     *
     * @param entityClass 根 Q 类对应的实体类
     * @param property    receiver 链末段属性名（`QUser.user.status` → status）；根本身为 null
     * @param nestedDepth 属性段数（>1 = 嵌套路径，末段近似 + 注释）
     */
    private data class QdPath(val entityClass: PsiClass, val property: String?, val nestedDepth: Int = 0)

    /** 表达式 → Q 路径（根 = Q 类静态字段 / Q 类型变量；属性段沿 qualifier 外扩收集）。 */
    private fun resolvePath(expr: PsiExpression?, ctx: QdCtx, depth: Int): QdPath? {
        if (expr == null || depth > MAX_TRACE_DEPTH) return null
        val segments = mutableListOf<String>()
        var current: PsiElement? = expr
        while (current is PsiReferenceExpression) {
            val resolved = current.resolve() ?: return null
            // 根形态 1：Q 类静态字段（`QUser.user`）——字段类型即 Q 类
            if (resolved is PsiField && isQClass((resolved.type as? PsiClassType)?.resolve())) {
                val qClass = (resolved.type as? PsiClassType)?.resolve() ?: return null
                val entity = entityOfQClass(qClass) ?: return null
                return QdPath(entity, segments.lastOrNull(), segments.size)
            }
            // 根形态 2：Q 类型变量（`QUser user = QUser.user;`）
            if (resolved is PsiVariable && isQClass((resolved.type as? PsiClassType)?.resolve())) {
                val qClass = (resolved.type as? PsiClassType)?.resolve() ?: return null
                val entity = entityOfQClass(qClass) ?: return null
                return QdPath(entity, segments.lastOrNull(), segments.size)
            }
            // 属性段（Q 类实例字段：StringPath/NumberPath/...）
            segments.add(current.referenceName ?: return null)
            current = current.qualifierExpression
        }
        return null
    }

    /** 根路径（selectFrom/update/delete/insert 实参）：忽略属性段，仅取实体。 */
    private fun resolveRootPath(expr: PsiExpression, ctx: QdCtx, depth: Int): QdPath? =
        resolvePath(expr, ctx, depth)?.let { it.copy(property = null) }

    /** 类是否为 Q 类（简名 Q 前缀 + EntityPathBase/BeanPath 系 superType）。 */
    private fun isQClass(clazz: PsiClass?): Boolean {
        if (clazz == null) return false
        val name = clazz.name ?: return false
        if (!name.startsWith("Q")) return false
        for (superType in clazz.superTypes) {
            val canonical = superType.canonicalText ?: continue
            val simple = canonical.substringBefore('<').substringAfterLast('.')
            if (simple in setOf("EntityPathBase", "BeanPath", "EntityPathBase<", "BeanPath<")) return true
            if (canonical.startsWith("com.querydsl.core.types.dsl.EntityPathBase") ||
                canonical.startsWith("com.querydsl.core.types.dsl.BeanPath")
            ) {
                return true
            }
        }
        return false
    }

    /** Q 类 → 实体类（superType EntityPathBase/BeanPath 泛型第一参；测试环境 stub 按简名匹配）。 */
    private fun entityOfQClass(qClass: PsiClass): PsiClass? {
        for (superType in qClass.superTypes) {
            val canonical = superType.canonicalText ?: continue
            val simple = canonical.substringBefore('<').substringAfterLast('.')
            if (simple in setOf("EntityPathBase", "BeanPath") ||
                canonical.startsWith("com.querydsl.core.types.dsl.EntityPathBase") ||
                canonical.startsWith("com.querydsl.core.types.dsl.BeanPath")
            ) {
                val param = (superType as? PsiClassType)?.parameters?.firstOrNull() as? PsiClassType ?: continue
                return param.resolve()
            }
        }
        return null
    }

    // ------------------------------------------------------------------
    // 链回溯与上下文
    // ------------------------------------------------------------------

    private fun findEntryCall(from: PsiMethodCallExpression, maxDepth: Int): PsiMethodCallExpression? {
        var current: PsiMethodCallExpression = from
        var depth = 0
        while (depth++ < maxDepth) {
            if (isQuerydslCall(current)) return current
            current = (current.methodExpression.qualifierExpression as? PsiMethodCallExpression) ?: return null
        }
        return null
    }

    /**
     * entry → 链尾完整段列表（头=entry）。
     * 回溯处理调用层 + **引用层**（entry.parent 是外层调用的 methodExpression）两层延续——
     * 漏掉引用层则 segments 恒为 [entry]，where/orderBy/limit/set 全丢（表名来自 entry 实参不受影响）。
     */
    private fun collectSegments(entry: PsiMethodCallExpression): List<PsiMethodCallExpression> {
        var outermost: PsiMethodCallExpression = entry
        var cursor: PsiElement? = entry.parent
        while (cursor != null) {
            when {
                cursor is PsiMethodCallExpression && cursor.methodExpression.qualifierExpression === outermost -> {
                    outermost = cursor
                    cursor = cursor.parent
                }
                cursor is PsiReferenceExpression && cursor.qualifierExpression === outermost -> {
                    val next = cursor.parent as? PsiMethodCallExpression ?: break
                    outermost = next
                    cursor = next.parent
                }
                else -> break
            }
        }
        // query() 中转形态：queryFactory.query().from(...) —— from 段成为 entry
        return ArgResolver.collectCallChain(outermost)
    }

    /** 转换上下文（每次 convert 独立实例）。 */
    private class QdCtx(val resolveVariables: Boolean) {
        val selectColumns = mutableListOf<ColumnRef>()
        val conditions = mutableListOf<Condition>()
        val orderBy = mutableListOf<OrderByItem>()
        val sets = mutableListOf<SetClause>()
        val groupBy = mutableListOf<ColumnRef>()
        var having: Condition? = null
        /** INSERT 列槽：与 `columns(...)` 实参**等长**，失败位为 null（D301 Q5：绝不压缩下标）。 */
        var insertColumnSlots: List<ColumnRef?> = emptyList()
        var columnsSegmentSeen = false
        var insertValues = mutableListOf<SqlValue>()
        var limit: LimitClause? = null
        var offset: SqlValue? = null
        var joinSegmentSeen = false

        /**
         * D301：解析失败时的留痕池（[LinkedHashSet] 保序去重）。
         *
         * 只收「命名认得、实参还原不出来」的项，**不收「不是我的链」**——后者由 `convert` 的
         * `runCatching{}.getOrNull()` 与根路径失败处的 `return null` 承担（那是探针语义，
         * 留痕会让所有 MP/MPJ/EasyQuery 链带假告警，见计划册 §1.9.1）。
         */
        val unknownMethods = LinkedHashSet<String>()

        /**
         * UPDATE 的 SET 失败项（`UpdateStatement.unparsedSets` 通道）。
         *
         * 与 [unknownMethods] 分开：这条通道的文案是「SET 片段无法解析，已省略」，
         * 比「链方法无法解析」更准确——`set(...)` 的方法名本身是认得的。
         */
        val unparsedSets = mutableListOf<String>()

        /** 实体类 → TableInfo 缓存（QD 预览口径：实体注解映射）。 */
        private val tableCache = mutableMapOf<PsiClass, TableInfo>()

        fun tableOf(entityClass: PsiClass): TableInfo =
            tableCache.getOrPut(entityClass) { JpaEntityResolver().resolve(entityClass) }

        fun addOrderBy(items: List<OrderByItem>) {
            orderBy.addAll(items)
        }

        /** 丢一个语句成分并留痕（[method] 为所属段方法名，[arg] 原文进摘要）。 */
        fun traceUnparsed(method: String, arg: PsiExpression) {
            unknownMethods += "${method}(${argLabel(arg)})"
        }

        /** 直接收录一条已拼好的留痕标签（谓词摘要本身已是 `op(args)` 形态，不二次包裹）。 */
        fun traceLabel(label: String) {
            unknownMethods += label
        }

        /** 谓词整体无法还原（变量 / 未知表达式形态）：直接把原文作为名字。 */
        fun traceExpression(expr: PsiElement) {
            traceLabel(argLabel(expr))
        }

        /** 只剩一个名字可说时的留痕（如 builder 变量名）。 */
        fun traceName(name: String) {
            unknownMethods += name
        }

        /** D295：按段名留痕（`where` 段零产出入口；与 [traceName] 同池，API 与另两家对齐）。 */
        fun recordUnknown(name: String) = traceName(name)

        /** set(...) 失败：进 unparsedSets（专用文案通道）。 */
        fun traceUnparsedSet(call: PsiMethodCallExpression) {
            unparsedSets += callSummaryOf(call)
        }

        /** 路径 → 列引用：属性列名 = 实体注解映射（columnByField）或 snake 兜底；嵌套路径末段近似。 */
        fun columnRefOf(path: QdPath): ColumnRef {
            val property = path.property
            val columnName = if (property == null) {
                path.entityClass.name?.let { NamingStrategy.toSnakeCase(it) } ?: "id"
            } else {
                tableOf(path.entityClass).columnByField(property)?.columnName ?: NamingStrategy.toSnakeCase(property)
            }
            return ColumnRef(columnName = columnName)
        }
    }
}

// ------------------------------------------------------------------
// 留痕摘要（文件级：QdCtx 是嵌套类，走不到 object 的私有成员）
// ------------------------------------------------------------------

/**
 * 实参短标签：取 PSI 原文、压平空白、按 [QuerydslConverter.MAX_TRACE_ARG_LENGTH] 截断。
 *
 * 与 `WrapperConverter.callSummaryLabel` 同口径（名字带实参摘要）——但那条通道吃的是
 * `WrapperCall`（已解析模型），本转换器手上只有 PSI，故共用不了同一实现（L117 的
 * 「同源」约束在这里落在「形态与措辞一致」上，不是同一函数）。
 */
private fun argLabel(arg: PsiElement): String {
    val text = arg.text.replace(Regex("\\s+"), " ").trim()
    return when {
        text.length <= QuerydslConverter.MAX_TRACE_ARG_LENGTH -> text
        // 极端长表达式（嵌套三元 / 多行构造）截断，避免把面板红字挤爆
        else -> text.take(QuerydslConverter.MAX_TRACE_ARG_LENGTH - 1) + "…"
    }
}

/** `set(path, 值)` 的原文摘要（保序去重由调用侧负责）。 */
private fun callSummaryOf(call: PsiMethodCallExpression): String {
    val methodName = call.methodExpression.referenceName ?: call.methodExpression.text
    return "$methodName(${call.argumentList.expressions.joinToString(", ") { argLabel(it) }})"
}
