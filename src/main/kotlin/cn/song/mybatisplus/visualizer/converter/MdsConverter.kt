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
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiField
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiNewExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiVariable
import com.intellij.psi.util.PsiTreeUtil

/** 链段调用的简短标签（方法名 + 截断实参原文），用于面板留痕。 */
private fun mdsCallLabel(call: PsiMethodCallExpression): String {
    val name = call.methodExpression.referenceName ?: "<expr>"
    val args = call.argumentList.expressions.joinToString(", ") { expr ->
        val text = expr.text.trim().replace(Regex("\\s+"), " ")
        if (text.length > 40) text.take(40) + "…" else text
    }
    return if (args.isEmpty()) name else "$name($args)"
}

/**
 * MyBatis Dynamic SQL 转换器（DS，M44 其他 ORM 第一批，矩阵 §7）。
 *
 * MyBatis 官方 DSL（javap org.mybatis.dynamic-sql 2.0.0 实证）：手写 SqlTable 常量（无生成代码）
 * → builder 链 → build() 出 SelectModel → render(RenderingStrategy) 出 SQL：
 * `SelectDSL.select(UserDynamicSqlSupport.userId).from(userTable).where(col, isEqualTo(1)
 * .and(col2, isIn(1, 2))).orderBy(col.descending()).limit(10).build().render(...)`
 *
 * ## 链面（javap SelectDSL / LimitAndOffsetOperations / WhereOperations）
 *  - entry：`SelectDSL.select(BasicColumn...)/selectDistinct(...)`（static，2.0 dsl 包）；
 *  - `from(SqlTable[, alias])`、`where(col, 谓词[.and(col, 谓词)/.or(...)])`、`orderBy(排序列...)`、
 *    `limit(n)`/`offset(n)`（build/render/union 段忽略）；
 *  - 谓词（SqlBuilder 静态工厂 / org.mybatis.dynamic.sql.condition.*）：isEqualTo/isNotEqualTo/
 *    isIn/notIn/isLike/isNull/isNotNull/isBetween/isNotBetween/greaterThan/greaterThanOrEqualTo/
 *    lessThan/lessThanOrEqualTo（WhenPresent 变体同法近似渲染）；
 *  - update/delete 基础形态：`UpdateDSL.update(table).set(col).equalTo(v).where(...)` /
 *    `DeleteDSL.deleteFrom(table).where(col, isEqualTo(...))`（1.x SqlBuilder 同名入口兼容）。
 *
 * ## 列常量解析（SqlColumn 字段声明处初始化，无生成代码依赖）
 *  `UserDynamicSqlSupport.userId` → 字段初始化 `user.id`（转发引用）→ SqlTable 子类字段
 *  `column("id", JDBCType.BIGINT)` → 列名 = 首个字符串字面量、所属表 = 子类构造 `super("t_user")`
 *  串 / `SqlTable.of("t_user")` / `new SqlTable("t_user")`。解析失败按字段名 snake 兜底。
 *
 * ## 占位符形态说明
 *  MDS 运行时渲染按 RenderingStrategy 产生 `#{parameters[..]}`（MyBatis3）或 `:name`
 *  （SpringNamedParameter）形态；本插件参数面板统一 `?` 顺序占位 + 参数行（预览尾部注释标注）。
 *
 * ## 边界（MVP）
 *  - insert/insertMultiple/insertSelect（记录形态）暂不建模；union/with/子查询条件暂不建模；
 *  - `and/or` 的两种官方形态均支持：链段 `.and(col, cond)` / `.or(col, cond)`（1.5.2/2.0.0
 *    `BooleanOperations`）与变长实参 `where(col, cond, and(...), or(...))`
 *    （`AbstractWhereStarter` / `WhereOperations` 的 `AndOrCriteriaGroup...`）；
 *  - `not(...)` 嵌套、`groupBy`/`having`/`join`/`union`/`fetchFirst` 等未建模段**记名**进
 *    `unknownMethods`（不再静默），SET 失败进 `unparsedSets`。
 */
object MdsConverter {

    // ------------------------------------------------------------------
    // 结果模型
    // ------------------------------------------------------------------

    /** MyBatis Dynamic SQL 预览结果。 */
    data class MdsPreview(
        val methodName: String,
        val statement: SqlStatement,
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

    /** entry 工厂类（2.0 dsl 包 SelectDSL/UpdateDSL/DeleteDSL + 1.x SqlBuilder 兼容）。 */
    private val ENTRY_CLASSES: Set<String> = setOf("SelectDSL", "SqlBuilder", "DeleteDSL", "UpdateDSL")

    /** entry 方法名（select 系 SELECT；deleteFrom DELETE；update UPDATE）。 */
    private val ENTRY_METHODS: Set<String> = setOf("select", "selectDistinct", "deleteFrom", "update")

    /**
     * 比较谓词 → 操作符（SqlBuilder 静态工厂）。
     *
     * 名字以 mybatis-dynamic-sql 1.5.2 / 2.0.0 源码为准：**全部带 `is` 前缀**
     * （`isGreaterThan` / `isLessThan` / `isGreaterThanOrEqualTo` / `isLessThanOrEqualTo`）。
     * 无 `is` 前缀的旧写法不是官方签名，保留为兼容别名（历史夹具用过），不影响真实代码。
     */
    private val COMPARE_PREDICATES: Map<String, String> = mapOf(
        "isEqualTo" to "=",
        "isNotEqualTo" to "!=",
        "isGreaterThan" to ">",
        "isGreaterThanOrEqualTo" to ">=",
        "isLessThan" to "<",
        "isLessThanOrEqualTo" to "<=",
        // 兼容别名（非官方签名）
        "greaterThan" to ">",
        "greaterThanOrEqualTo" to ">=",
        "lessThan" to "<",
        "lessThanOrEqualTo" to "<=",
    )

    /** IN / LIKE / BETWEEN / 一元谓词（官方名字见 SqlBuilder）。 */
    private val IN_PREDICATES: Set<String> = setOf("isIn", "isNotIn", "in", "notIn")
    private val UNARY_PREDICATES: Map<String, String> = mapOf(
        "isNull" to "IS NULL", "isNotNull" to "IS NOT NULL",
    )

    /** LIKE 谓词 → 是否取反（官方 `isLike` / `isNotLike`）。 */
    private val LIKE_PREDICATES: Map<String, Boolean> = mapOf("isLike" to false, "isNotLike" to true)
    private val BETWEEN_PREDICATES: Set<String> = setOf("isBetween", "isNotBetween")
    private val PREDICATES: Set<String> =
        COMPARE_PREDICATES.keys + IN_PREDICATES + UNARY_PREDICATES.keys + LIKE_PREDICATES.keys + BETWEEN_PREDICATES

    /** where 谓词链连接方法（and(col, pred) / or(col, pred)）。 */
    private val CONNECTORS: Set<String> = setOf("and", "or")

    /** 列常量初始化方法名（SqlTable.column / SqlTable.of）。 */
    private val COLUMN_INITIALIZER_METHODS: Set<String> = setOf("column", "of")

    /** 链遍历深度守卫。 */
    private const val MAX_CHAIN_DEPTH = 32

    /** 无 SQL 语义的链段（终端/配置），静默忽略；其余未建模段一律记名（M5）。 */
    private val NO_SEMANTIC_SEGMENTS: Set<String> = setOf("build", "render", "configureStatement")

    /** M1：where 段存在却整段解析不出时的警示（与「没写 WHERE」区分）。 */
    private const val WHERE_PARSE_FAILED_WARNING =
        "⚠ WHERE 条件无法静态解析，已从 SQL 中省略（源码里有 where 调用）"

    /** D295：拒绝产出文案里的家族名（让用户知道是哪条链没解析出来）。 */
    private const val FAMILY_LABEL = "MyBatis Dynamic SQL"

    // ------------------------------------------------------------------
    // 识别与入口
    // ------------------------------------------------------------------

    /** 调用是否为 MDS DSL 链头（静态工厂类 + entry 方法名）。 */
    fun isMdsCall(call: PsiMethodCallExpression): Boolean = runCatching {
        val methodName = call.methodExpression.referenceName ?: return@runCatching false
        if (methodName !in ENTRY_METHODS) return@runCatching false
        val qualifierName = (call.methodExpression.qualifierExpression as? PsiReferenceExpression)?.referenceName
        qualifierName in ENTRY_CLASSES
    }.getOrDefault(false)

    /**
     * 转换 MDS 链（链上任意位置调用均可，自动回溯 entry）。
     * 解析失败（无 from 表等）返回 null——不做错误 SQL 降级。
     */
    fun convert(call: PsiMethodCallExpression, resolveVariables: Boolean = true): MdsPreview? = runCatching {
        convertInternal(call, resolveVariables)
    }.getOrNull()

    private fun convertInternal(call: PsiMethodCallExpression, resolveVariables: Boolean): MdsPreview? {
        val entry = findEntryCall(call, MAX_CHAIN_DEPTH) ?: return null
        val entryName = entry.methodExpression.referenceName ?: return null
        val segments = collectSegments(entry)

        val ctx = MdsCtx()
        // entry 实参 = SELECT 列清单（select(colA, colB)）。
        // 实参解析出零列时生成器会降级「全列展开」——投影语义被静默替换（M6）。
        // `allColumns()` 是合法的全列语义（不记名）；其余（count()/max()/表达式）还原不出列 → 记名。
        if (entryName == "select" || entryName == "selectDistinct") {
            val selectArgs = entry.argumentList.expressions
            var allColumnsMarker = false
            for (arg in selectArgs) {
                if (arg is PsiMethodCallExpression && arg.methodExpression.referenceName == "allColumns") {
                    allColumnsMarker = true
                    continue
                }
                resolveColumnName(arg, ctx)?.let { ctx.selectColumns.add(ColumnRef(columnName = it)) }
            }
            if (selectArgs.isNotEmpty() && ctx.selectColumns.isEmpty() && !allColumnsMarker) {
                ctx.noteUnparsed(entry)
            }
        }
        // update(table) / deleteFrom(table)：表名来自 entry 首参（SqlTable 常量）
        if (entryName == "deleteFrom" || entryName == "update") {
            ctx.tableName = entry.argumentList.expressions.firstOrNull()?.let { resolveSqlTableName(it) }
        }
        for (segment in segments.drop(1)) {
            when (segment.methodExpression.referenceName) {
                "from" -> parseFrom(segment, ctx)
                "where" -> ctx.addConditions(parseWhereCall(segment, ctx))
                // M2：官方（1.5.2 / 2.0.0）把 and/or 作为独立链段挂在 where 之后
                "and", "or" -> appendConnectorSegment(segment, ctx)
                "orderBy" -> ctx.addOrderBy(parseOrderBy(segment, ctx))
                "limit" -> ctx.limit = limitArg(segment)?.let { LimitClause(count = it) }
                "offset" -> ctx.offset = limitArg(segment)
                "set" -> parseSet(segment, ctx)
                "equalTo", "equalToWhenPresent" -> completeSet(segment, ctx)
                else -> {
                    val name = segment.methodExpression.referenceName
                    if (ctx.pendingSetColumn != null) {
                        // SET 完成方法未建模（equalToNull / equalToConstant / …）→ 该列 SET 丢失，留痕并清挂起
                        val label = ctx.pendingSetLabel?.let { "$it.$name()" } ?: mdsCallLabel(segment)
                        ctx.pendingSetColumn = null
                        ctx.pendingSetLabel = null
                        ctx.unparsedSets += label
                    } else if (name == null || name !in NO_SEMANTIC_SEGMENTS) {
                        // M5：有 SQL 语义但未实现（groupBy/having/join/union/fetchFirst/…）→ 记名
                        ctx.noteUnparsed(segment)
                    }
                }
            }
        }
        // 收尾：最后一个 set 没等到赋值 → 该列 SET 丢失
        if (ctx.pendingSetColumn != null) ctx.flushPendingSet()
        val tableName = ctx.tableName ?: return null
        val table = TableInfo(entityClassName = tableName, tableName = tableName, columns = emptyList())
        val notes = mutableListOf(
            "-- MyBatis Dynamic SQL：运行时渲染占位符为 #{parameters[..]}（MyBatis3 策略），预览统一 ? 顺序占位",
        )
        val statement: SqlStatement = when (entryName) {
            "select", "selectDistinct" -> SelectStatement(
                table,
                selectColumns = ctx.selectColumns,
                distinct = entryName == "selectDistinct",
                tableAlias = ctx.tableAlias,
                conditions = ctx.conditions,
                orderBy = ctx.orderBy,
                limit = ctx.limit?.let { LimitClause(offset = ctx.offset ?: it.offset, count = it.count) },
                unknownMethods = ctx.unknownMethods.toList(),
            )
            // D305：写语句的 limit 不再静默丢——update/deleteFrom 的 `.limit(n)` 都带进语句模型，
            // 渲染与否由 SqlGenerator 按方言（supportsUpdateLimit / supportsDeleteLimit）决定。
            "deleteFrom" -> DeleteStatement(
                table, ctx.conditions,
                limit = ctx.limit,
                unknownMethods = ctx.unknownMethods.toList(),
            )
            "update" -> UpdateStatement(
                table, ctx.sets, ctx.conditions,
                unparsedSets = ctx.unparsedSets.toList(),
                unknownMethods = ctx.unknownMethods.toList(),
                limit = ctx.limit,
            )
            else -> return null
        }
        // 普查批：update 无 where → 全表更新警示（此前只报 deleteFrom，不对称）。
        // M1：where 段存在却整段解析不出时，不能说「无 WHERE 条件（你没写）」——文案会误导用户，
        //     要明确是「WHERE 解析失败」。
        val warning = when {
            entryName == "deleteFrom" && ctx.conditions.isEmpty() ->
                if (ctx.whereUnparsed) WHERE_PARSE_FAILED_WARNING else "⚠ 无 WHERE 条件，将删除全表数据！"
            entryName == "update" && ctx.conditions.isEmpty() ->
                if (ctx.whereUnparsed) WHERE_PARSE_FAILED_WARNING else "⚠ 无 WHERE 条件，将更新全表数据！"
            else -> null
        }
        val generated = SqlGenerator.generateWithParams(statement)
        // D295：零条件 + 有未识别条件段 → 拒绝产出（与 Wrapper 路径 REFUSE_CONDITIONLESS 同判据）。
        // 家族自有的「无 WHERE 将写全表」在这形态下**不能说**——用户写了条件、只是我们解析不了。
        if (shouldRefuseConditionless(statement)) {
            return MdsPreview(
                methodName = entryName,
                statement = statement,
                sql = "",
                tableName = tableName,
                columns = ctx.selectColumns.map { it.columnName },
                warning = conditionlessUnknownsRefusal(FAMILY_LABEL, statement.unknownMethods),
            )
        }
        return MdsPreview(
            methodName = entryName,
            statement = statement,
            sql = generated.sql + notes.joinToString("") { "\n$it" },
            paramSources = generated.unresolvedParams,
            paramHints = generated.paramHints,
            tableName = tableName,
            columns = ctx.selectColumns.map { it.columnName },
            // D295：水管——statement 上的 unknownMethods / unparsedSets 由统一纯函数拼进警示（L117 同源）
            warning = mergedChainWarning(statement, warning),
        )
    }

    // ------------------------------------------------------------------
    // 段解析
    // ------------------------------------------------------------------

    /** from(table[, alias]) → 表名 + 别名。 */
    private fun parseFrom(segment: PsiMethodCallExpression, ctx: MdsCtx) {
        val args = segment.argumentList.expressions
        ctx.tableName = args.getOrNull(0)?.let { resolveSqlTableName(it) } ?: return
        val alias = (args.getOrNull(1) as? PsiLiteralExpression)?.value as? String
        if (!alias.isNullOrBlank()) ctx.tableAlias = alias
    }

    /**
     * where 段解析。官方形态（mybatis-dynamic-sql 1.5.2 与 2.0.0 源码核对，两者一致）：
     *  - `where(col, cond[, and(col2, cond2), or(col3, cond3) …])`——第 3 个起是
     *    `AndOrCriteriaGroup...` 变长实参（由 `SqlBuilder.and(...)` / `or(...)` 静态工厂产生）；
     *  - `where()` 只开构建器，条件由后续**独立链段** `.and(col, cond)` / `.or(col, cond)` 补齐；
     *  - `where(SqlCriterion)` / `where(ExistsPredicate)` 静态还原不出。
     * 任何一条还原不出都记名，并置 [MdsCtx.whereUnparsed]——不能让 WHERE 整段静默消失。
     */
    private fun parseWhereCall(segment: PsiMethodCallExpression, ctx: MdsCtx): List<Condition> {
        val args = segment.argumentList.expressions
        // where() 无参只开构建器——合法空语义，条件由后续 and/or 链段补齐
        if (args.isEmpty()) return emptyList()
        // where(SqlCriterion) / where(ExistsPredicate)：首参不是「列 + 谓词」形态
        if (args.size == 1) {
            ctx.whereUnparsed = true
            ctx.noteUnparsed(segment)
            return emptyList()
        }
        val firstColumn = resolveColumnName(args[0], ctx)
        val predicateCall = args[1] as? PsiMethodCallExpression
        if (firstColumn == null || predicateCall == null) {
            // 首参列还原不出 / 谓词存在变量里（args[1] 不是方法调用）
            ctx.whereUnparsed = true
            ctx.noteUnparsed(segment)
            return emptyList()
        }
        val result = mutableListOf<Condition>()
        parsePredicateChain(firstColumn, ArgResolver.collectCallChain(predicateCall), result, ctx)
        // M3：变长 AndOrCriteriaGroup 实参（where(col, cond, and(...), or(...))）
        for (i in 2 until args.size) appendConnectorArg(args[i], result, ctx)
        if (result.isEmpty()) {
            // 条件一条都没还原出来 → WHERE 整段会从 SQL 消失
            ctx.whereUnparsed = true
            ctx.noteUnparsed(segment)
        }
        return result
    }

    /** 谓词链 `isEqualTo(1).and(col2, isIn(1,2))`：链头 + 连接符遍历，逐条失败记名。 */
    private fun parsePredicateChain(
        firstColumn: String,
        chain: List<PsiMethodCallExpression>,
        result: MutableList<Condition>,
        ctx: MdsCtx,
    ) {
        var headConsumed = false
        var i = 0
        while (i < chain.size) {
            val predCall = chain[i]
            val name = predCall.methodExpression.referenceName
            if (name == null) {
                i++
                continue
            }
            when {
                name in PREDICATES -> {
                    // 链头谓词一旦失败/重复出现，后续条件无从挂载——记名，不让首条凭空消失
                    if (headConsumed) {
                        ctx.noteUnparsed(predCall)
                        i++
                        continue
                    }
                    headConsumed = true
                    // 官方 BETWEEN 是 Builder 形态：`isBetween(v1).and(v2)`（AndGatherer.and）
                    val betweenHi = if (name in BETWEEN_PREDICATES) {
                        chain.getOrNull(i + 1)
                            ?.takeIf {
                                it.methodExpression.referenceName == "and" &&
                                    it.argumentList.expressions.size == 1
                            }
                            ?.argumentList?.expressions?.firstOrNull()
                    } else {
                        null
                    }
                    val cond = buildPredicate(firstColumn, predCall, ctx, betweenHi)
                    if (cond == null) ctx.noteUnparsed(predCall) else result.add(cond)
                    if (betweenHi != null) i++ // 一并消费 .and(v2)
                }
                name in CONNECTORS -> appendConnectorCall(name, predCall, result, ctx)
                else -> ctx.noteUnparsed(predCall)
            }
            i++
        }
    }

    /** 链段级 and/or（`where(...).and(col, cond)`）：直接追加到主条件列表。 */
    private fun appendConnectorSegment(segment: PsiMethodCallExpression, ctx: MdsCtx) {
        val name = segment.methodExpression.referenceName ?: return
        appendConnectorCall(name, segment, ctx.conditions, ctx)
    }

    /** `and(col, cond)` / `or(col, cond)` → 解析一条条件并按连接符并入 [result]。 */
    private fun appendConnectorCall(
        connector: String,
        call: PsiMethodCallExpression,
        result: MutableList<Condition>,
        ctx: MdsCtx,
    ) {
        val cArgs = call.argumentList.expressions
        val column = cArgs.getOrNull(0)?.let { resolveColumnName(it, ctx) }
        val nested = cArgs.getOrNull(1) as? PsiMethodCallExpression
        val nestedName = nested?.methodExpression?.referenceName ?: ""
        if (cArgs.size < 2 || column == null || nested == null || nestedName !in PREDICATES) {
            ctx.noteUnparsed(call)
            return
        }
        val condition = buildPredicate(column, nested, ctx)
        if (condition == null) {
            ctx.noteUnparsed(call)
            return
        }
        appendWithConnector(connector, condition, result, ctx)
    }

    /** 变长实参里的 AndOrCriteriaGroup（`SqlBuilder.and(...)` / `or(...)` 静态工厂）。 */
    private fun appendConnectorArg(expr: PsiExpression, result: MutableList<Condition>, ctx: MdsCtx) {
        val call = expr as? PsiMethodCallExpression
        val name = call?.methodExpression?.referenceName ?: ""
        if (call == null || name !in CONNECTORS) {
            ctx.noteName(expr.text.trim().replace(Regex("\\s+"), " ").let { if (it.length > 48) it.take(48) + "…" else it })
            return
        }
        appendConnectorCall(name, call, result, ctx)
    }

    /**
     * 连接符并入：AND 直接追加；OR 与**前一条**组成 OR 组。
     *
     * 顶层条件恒以 AND 连接（生成器约束），故 `or` 若没有左操作数，直接追加就等于把 OR
     * 改写成 AND——这是**语义改向**而不只是缺失。这里记名并跳过：宁可条件缺席可见，
     * 也不静默反转语义。
     */
    private fun appendWithConnector(
        connector: String,
        condition: Condition,
        result: MutableList<Condition>,
        ctx: MdsCtx,
    ) {
        if (connector != "or") {
            result.add(condition)
            return
        }
        if (result.isEmpty()) {
            ctx.noteName("or")
            return
        }
        val prev = result.removeAt(result.size - 1)
        result.add(Condition.Group(Connector.OR, listOf(prev, condition)))
    }

    /**
     * 谓词调用 → Condition（谓词名单见类 KDoc；值实参静态求值）。
     *
     * @param betweenHi `isBetween(v1).and(v2)` 的 v2（官方 Builder 形态；普通形态为 null）
     */
    private fun buildPredicate(
        column: String,
        call: PsiMethodCallExpression,
        ctx: MdsCtx,
        betweenHi: PsiExpression? = null,
    ): Condition? {
        val name = call.methodExpression.referenceName ?: return null
        val columnRef = ctx.aliasedColumn(column)
        val args = call.argumentList.expressions
        return when {
            name in COMPARE_PREDICATES -> args.firstOrNull()?.let {
                Condition.Simple(columnRef, COMPARE_PREDICATES[name]!!, ExpressionEvaluator.evaluate(it))
            }
            name in IN_PREDICATES -> {
                val values = args.map { ExpressionEvaluator.evaluate(it) }
                if (values.isEmpty()) null else Condition.In(
                    columnRef,
                    negated = name == "isNotIn" || name == "notIn",
                    values = values,
                )
            }
            name in UNARY_PREDICATES -> Condition.Unary(columnRef, UNARY_PREDICATES[name]!!)
            name in LIKE_PREDICATES -> args.firstOrNull()?.let {
                Condition.Like(
                    columnRef,
                    negated = LIKE_PREDICATES[name]!!,
                    pattern = ExpressionEvaluator.evaluate(it),
                    position = LikePosition.NONE, // MDS isLike 不自动加 %——模式原样
                )
            }
            name in BETWEEN_PREDICATES -> {
                val lo = args.getOrNull(0)?.let { ExpressionEvaluator.evaluate(it) } ?: return null
                val hiExpr = args.getOrNull(1) ?: betweenHi ?: return null
                Condition.Between(
                    columnRef,
                    negated = name == "isNotBetween",
                    lo = lo,
                    hi = ExpressionEvaluator.evaluate(hiExpr),
                )
            }
            else -> null
        }
    }

    /** orderBy(col.descending(), col2) → ORDER BY（descending DESC / ascending/缺省 ASC）。 */
    private fun parseOrderBy(segment: PsiMethodCallExpression, ctx: MdsCtx): List<OrderByItem> =
        segment.argumentList.expressions.mapNotNull { arg ->
            when (arg) {
                is PsiMethodCallExpression -> {
                    val asc = when (arg.methodExpression.referenceName) {
                        "descending" -> false
                        "ascending" -> true
                        else -> return@mapNotNull null
                    }
                    val qualifier = arg.methodExpression.qualifierExpression
                    val column = qualifier?.let { resolveColumnName(it, ctx) } ?: return@mapNotNull null
                    OrderByItem(ctx.aliasedColumn(column), asc)
                }
                else -> resolveColumnName(arg, ctx)?.let { OrderByItem(ctx.aliasedColumn(it), asc = true) }
            }
        }

    /** update DSL：`set(col)` → 挂起列（`equalTo(v)` 完成）；列还原不出即留痕。 */
    private fun parseSet(segment: PsiMethodCallExpression, ctx: MdsCtx) {
        // 上一个 set 还没等到赋值就来了新的 set：旧列 SET 丢失，先留痕
        ctx.flushPendingSet()
        val column = segment.argumentList.expressions.firstOrNull()?.let { resolveColumnName(it, ctx) }
        if (column == null) {
            ctx.unparsedSets += mdsCallLabel(segment)
            return
        }
        ctx.pendingSetColumn = column
        ctx.pendingSetLabel = mdsCallLabel(segment)
    }

    /**
     * SET 赋值完成（`equalTo` / `equalToWhenPresent`）。
     *
     * **无论成功失败都在末尾清空挂起列**：否则值失败时 `pendingSetColumn` 残留，下一个 `set`
     * 若也失败，后续 `equalTo` 会把值挂到上一列上（数据错位）；全失败还会产出无 SET 的非法
     * UPDATE。失败一律进 [MdsCtx.unparsedSets]（`buildWarning` 已渲染该字段）。
     */
    private fun completeSet(segment: PsiMethodCallExpression, ctx: MdsCtx) {
        val column = ctx.pendingSetColumn
        if (column == null) {
            // 孤立赋值：没有对应 set（或前置 set 已失败）
            ctx.unparsedSets += mdsCallLabel(segment)
            return
        }
        val value = segment.argumentList.expressions.firstOrNull()?.let { ExpressionEvaluator.evaluate(it) }
        if (value == null) {
            ctx.unparsedSets += ctx.pendingSetLabel?.let { "$it.${segment.methodExpression.referenceName}()" }
                ?: mdsCallLabel(segment)
        } else {
            ctx.sets.add(SetClause(column = ctx.aliasedColumn(column), value = value))
        }
        ctx.pendingSetColumn = null
        ctx.pendingSetLabel = null
    }

    // ------------------------------------------------------------------
    // SqlColumn / SqlTable 常量解析（声明处初始化，无生成代码）
    // ------------------------------------------------------------------

    /**
     * 实参 → 列名：
     *  1. SqlColumn 字段引用（`UserDynamicSqlSupport.userId` / static import 的 `userId`）→
     *     字段初始化 `column("user_id", ...)` / `user.userId`（转发引用）递归解析；
     *  2. 解析失败 → 引用名 snake 兜底（`userId` → user_id），不出错误列名。
     */
    private fun resolveColumnName(expr: PsiExpression, ctx: MdsCtx): String? {
        val fieldRef = expr as? PsiReferenceExpression ?: return null
        (fieldRef.resolve() as? PsiField)?.let { field ->
            resolveColumnField(field, 0)?.let { return it }
        }
        return fieldRef.referenceName?.let { NamingStrategy.toSnakeCase(it) }
    }

    /** SqlColumn 字段 → 列名（转发引用递归，depth 守卫防循环）。 */
    private fun resolveColumnField(field: PsiField, depth: Int): String? {
        if (depth > 4) return null
        val initializer = field.initializer ?: return null
        // 形态 1：`column("user_id", JDBCType.X)` / `SqlTable.of(...)` 调用 → 首个字符串字面量
        (initializer as? PsiMethodCallExpression)?.let { call ->
            if (call.methodExpression.referenceName in COLUMN_INITIALIZER_METHODS) {
                return firstStringLiteral(call.argumentList.expressions.firstOrNull())
            }
        }
        // 形态 2：`user.userId` 转发引用 → 递归目标字段；
        // 引用不可解析（qualifier 静态类型未声明该字段等 stub 场景）→ 按引用名兜底（user.id → id）
        (initializer as? PsiReferenceExpression)?.let { ref ->
            (ref.resolve() as? PsiField)?.let { target -> return resolveColumnField(target, depth + 1) }
            ref.referenceName?.let { return NamingStrategy.toSnakeCase(it) }
        }
        return null
    }

    /** 实参 → SqlTable 表名（字段/变量引用 → `SqlTable.of("t_user")` / `new UserTable()` super 串）。 */
    private fun resolveSqlTableName(expr: PsiExpression): String? {
        // 直接形态：SqlTable.of("t_user")
        (expr as? PsiMethodCallExpression)?.let { call ->
            if (call.methodExpression.referenceName == "of") {
                return firstStringLiteral(call.argumentList.expressions.firstOrNull())
            }
        }
        // 直接形态：new SqlTable("t_user") / new UserTable()（子类 super 串）
        (expr as? PsiNewExpression)?.let { newExpr ->
            return sqlTableNameOf(newExpr)
        }
        // 引用形态：字段/变量持有 SqlTable 实例（`UserDynamicSqlSupport.user`）
        val ref = expr as? PsiReferenceExpression ?: return null
        return when (val resolved = ref.resolve()) {
            is PsiField -> sqlTableNameOfInitializer(resolved.initializer)
            is PsiVariable -> sqlTableNameOfInitializer(resolved.initializer)
            else -> null
        }
    }

    private fun sqlTableNameOfInitializer(initializer: PsiElement?): String? = when (initializer) {
        is PsiNewExpression -> sqlTableNameOf(initializer)
        is PsiMethodCallExpression ->
            if (initializer.methodExpression.referenceName == "of") {
                firstStringLiteral(initializer.argumentList.expressions.firstOrNull())
            } else {
                null
            }
        else -> null
    }

    /** new 形态表名：构造串字面量优先；SqlTable 子类构造器 `super("t_user")` 串兜底。 */
    private fun sqlTableNameOf(newExpr: PsiNewExpression): String? {
        firstStringLiteral(newExpr.argumentList?.expressions?.firstOrNull())?.let { return it }
        val clazz = newExpr.classReference?.resolve() as? PsiClass ?: return null
        var current: PsiClass? = clazz
        var depth = 0
        while (current != null && depth++ < 4) {
            for (ctor in current.constructors) {
                val body = ctor.body ?: continue
                // 形态 1：显式 super(...) 调用（若 PSI 建模为 PsiMethodCallExpression）
                val superCall = PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression::class.java)
                    .firstOrNull { it.methodExpression.referenceName == "super" }
                superCall?.let {
                    firstStringLiteral(it.argumentList.expressions.firstOrNull())?.let { name -> return name }
                }
                // 形态 2 兜底：构造器体内首个字符串字面量（super(...) 若非 PsiMethodCallExpression 形态，
                // 构造器仅含 super("t_user") 一句时字面量即表名）
                PsiTreeUtil.collectElementsOfType(body, PsiLiteralExpression::class.java)
                    .firstNotNullOfOrNull { it.value as? String }
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
            }
            current = current.superClass
        }
        return null
    }

    /** 表达式内首个字符串字面量（拼接式递归）。 */
    private fun firstStringLiteral(expr: PsiExpression?): String? {
        if (expr == null) return null
        (expr as? PsiLiteralExpression)?.let { literal -> return literal.value as? String }
        for (child in expr.children) {
            if (child is PsiExpression) {
                firstStringLiteral(child)?.let { return it }
            }
        }
        return null
    }

    // ------------------------------------------------------------------
    // 链回溯（链上任意位置触发）
    // ------------------------------------------------------------------

    private fun findEntryCall(from: PsiMethodCallExpression, maxDepth: Int): PsiMethodCallExpression? {
        var current: PsiMethodCallExpression = from
        var depth = 0
        while (depth++ < maxDepth) {
            if (isMdsCall(current)) return current
            current = (current.methodExpression.qualifierExpression as? PsiMethodCallExpression) ?: return null
        }
        return null
    }

    /**
     * entry → 链尾完整段列表（头=entry，尾=build/render 等终端）。
     * 回溯处理调用层 + **引用层**（entry.parent 是外层调用的 methodExpression）两层延续——
     * 漏掉引用层则 segments 恒为 [entry]，from/where/orderBy/limit 全丢。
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
        return ArgResolver.collectCallChain(outermost)
    }

    /** limit/offset 实参求值。 */
    private fun limitArg(segment: PsiMethodCallExpression): SqlValue? =
        segment.argumentList.expressions.firstOrNull()?.let { ExpressionEvaluator.evaluate(it) }

    /** 转换上下文（每次 convert 独立实例）。 */
    private class MdsCtx {
        var tableName: String? = null
        var tableAlias: String? = null
        val selectColumns = mutableListOf<ColumnRef>()
        val conditions = mutableListOf<Condition>()
        val orderBy = mutableListOf<OrderByItem>()
        val sets = mutableListOf<SetClause>()
        var limit: LimitClause? = null
        var offset: SqlValue? = null
        var pendingSetColumn: String? = null
        var pendingSetLabel: String? = null

        /** 解析不出内容的链段/方法名（留痕池，由 converter 水路渲染到面板）。 */
        val unknownMethods = LinkedHashSet<String>()

        /** 解析失败、被省略的 SET 赋值调用原文（`buildWarning` 已渲染该字段）。 */
        val unparsedSets = mutableListOf<String>()

        /** 存在 where 段但一个条件都没还原出来（「WHERE 解析失败」≠「没写 WHERE」）。 */
        var whereUnparsed = false

        fun addConditions(conditions: List<Condition>) {
            this.conditions.addAll(conditions)
        }

        fun addOrderBy(items: List<OrderByItem>) {
            orderBy.addAll(items)
        }

        fun noteUnparsed(call: PsiMethodCallExpression) {
            unknownMethods += mdsCallLabel(call)
        }

        fun noteName(name: String) {
            unknownMethods += name
        }

        /** D295：按段名留痕（`where` 段零产出入口；与 [noteName] 同池，API 与另两家对齐）。 */
        fun recordUnknown(name: String) = noteName(name)

        /** 记录并清空「有列无值」的未完成 set。 */
        fun flushPendingSet() {
            pendingSetLabel?.let { unparsedSets += it }
            pendingSetColumn = null
            pendingSetLabel = null
        }

        /** 别名存在时列引用补别名（对齐 MDS 渲染 `u.user_id`）。 */
        fun aliasedColumn(column: String): ColumnRef =
            tableAlias?.let { ColumnRef(columnName = column, tableAlias = it) } ?: ColumnRef(columnName = column)
    }
}
