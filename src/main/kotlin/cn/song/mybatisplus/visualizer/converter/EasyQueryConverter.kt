package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.BatchColumn
import cn.song.mybatisplus.visualizer.model.BatchKind
import cn.song.mybatisplus.visualizer.model.BatchModel
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.ConditionToggle
import cn.song.mybatisplus.visualizer.model.Connector
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.JoinClause
import cn.song.mybatisplus.visualizer.model.JoinType
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.OrderByItem
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SetClause
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.psi.ArgResolver
import cn.song.mybatisplus.visualizer.psi.EntityFieldCollector
import cn.song.mybatisplus.visualizer.psi.ExpressionEvaluator
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader
import cn.song.mybatisplus.visualizer.sql.GeneratedSql
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.sql.ParamQuote
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassObjectAccessExpression
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiCodeBlock
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLambdaExpression
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiVariable

/**
 * Easy-Query proxy 风格转换器（EQ，M44 其他 ORM 第一批，矩阵 §4）。
 *
 * 官方主推 sql-api-proxy 的 APT 代理风格（javap sql-core/sql-api-proxy 3.2.15 实证）：
 * `easyEntityQuery.queryable(Topic.class).where(o -> o.id().eq("123")).orderBy(o -> o.createTime().desc())
 * .limit(1, 20).toList()`。where lambda 是 **void 注册式语句块**（多条 `o.col().op(args);` 分号分隔），
 * 按块内语句逐链收集（[parseConditionChain]），链形 = 列访问器（`o.id()` 无实参）+ 谓词方法。
 *
 * ## 条件映射（javap com.easy.query.core.proxy.predicate.* 实证）
 *  - 比较：eq/ne/gt/ge/lt/le（含 boolean 前缀重载 → ConditionToggle）；
 *  - 集合：in/notIn（Collection / 数组实参）；
 *  - 一元：isNull/isNotNull；字符串断言：isEmpty/isNotBlank（isNotEmpty/isBlank 同法近似）；
 *  - 模糊：like/notLike（%v%）、likeMatchLeft/likeMatchRight（%v / v%）；
 *  - 范围族：rangeClosed → BETWEEN；rangeOpen/rangeOpenClosed/rangeClosedOpen →
 *    开闭区间渲染为 AND 组（`col > ? AND col <= ?`，现有 Between 模型为闭区间，开区间语义在
 *    条件层组合表达）；
 *  - or/and 闭包嵌套 → Group（与前一条件 OR/AND 连接）；布尔前缀 where(boolean, lambda) → 整组 toggle。
 *
 * ## 链面
 *  - orderBy lambda 块 → ORDER BY（`o.createTime().desc()` / 缺省 ASC）；
 *  - limit(count) / limit(offset, count) → LIMIT/OFFSET；
 *  - leftJoin/innerJoin/rightJoin(Class, (a,b) -> a.uid().eq(b.id())) 双参 on lambda →
 *    JoinClause + ColumnComparison（首参=副表 proxy、次参=主表 proxy，主表别名 t / 副表 t1）；
 *  - 终结点 toList/firstOrNull/singleOrNull/count/any/toPageResult/toSQL（count → SELECT COUNT(*)）；
 *  - 写路径：insertable(entity/Class) → INSERT（BatchModel 模板）；updatable(...).setColumns(lambda)
 *    → UPDATE SET；deletable(...) → DELETE。
 *
 * ## 边界（MVP，KDoc 文档化）
 *  - core/String 风格（easyQueryClient.queryable + 字符串列名）与 sql-api4j 二期不做——
 *    本转换器只认 proxy 语句块 lambda；
 *  - select(lambda) 投影、group/having、@Navigate 关联展开、JPAExpressions 式子查询暂不建模
 *    （优雅降级：忽略该段，SELECT 按实体全列呈现，不出错误 SQL）。
 *
 * 识别（[isEasyQueryCall]）：entry 方法名 queryable/insertable/updatable/deletable +
 * receiver 变量名（easyEntityQuery/easyQueryClient）或类型（EasyEntityQuery/EasyQueryClient）
 * 启发——普通类同名方法不识别（宁可无图标不可误亮）。
 */
object EasyQueryConverter {

    // ------------------------------------------------------------------
    // 结果模型
    // ------------------------------------------------------------------

    /** Easy-Query 预览结果（与 SpecificationQueryConverter.SpecificationPreview 同构）。 */
    data class EqPreview(
        val methodName: String,
        val statement: SqlStatement?,
        val sql: String,
        val paramSources: List<String> = emptyList(),
        val paramHints: List<ParamHint> = emptyList(),
        val tableName: String = "",
        val columns: List<String> = emptyList(),
        val warning: String? = null,
        val batchModel: BatchModel? = null,
    )

    // ------------------------------------------------------------------
    // 名单
    // ------------------------------------------------------------------

    /** 链 entry 方法名（javap EasyQueryClient：queryable/insertable/updatable/deletable）。 */
    val ENTRY_METHODS: Set<String> = setOf("queryable", "insertable", "updatable", "deletable")

    /** receiver 变量名启发（官方文档示例名）。 */
    private val RECEIVER_VARIABLE_NAMES: Set<String> = setOf("easyentityquery", "easyqueryclient")

    /** receiver 类型启发（EasyEntityQuery 在 easy-query-core artifact，测试环境按 stub 简名判定）。 */
    private val RECEIVER_TYPE_NAMES: Set<String> = setOf("EasyEntityQuery", "EasyQueryClient")

    /** 比较 op → SQL 操作符（javap DSLValuePredicate：eq/ne/gt/ge/lt/le）。 */
    private val COMPARE_OPS: Map<String, String> = mapOf(
        "eq" to "=", "ne" to "!=", "gt" to ">", "ge" to ">=", "lt" to "<", "le" to "<=",
    )

    /** like 族 op → (position, negated)。 */
    private val LIKE_OPS: Map<String, Pair<LikePosition, Boolean>> = mapOf(
        "like" to (LikePosition.ANYWHERE to false),
        "notLike" to (LikePosition.ANYWHERE to true),
        "likeMatchLeft" to (LikePosition.LEFT to false),
        "notLikeMatchLeft" to (LikePosition.LEFT to true),
        "likeMatchRight" to (LikePosition.RIGHT to false),
        "notLikeMatchRight" to (LikePosition.RIGHT to true),
        "likeRaw" to (LikePosition.ANYWHERE to false),
        "notLikeRaw" to (LikePosition.ANYWHERE to true),
        "likeRawMatchLeft" to (LikePosition.LEFT to false),
        "likeRawMatchRight" to (LikePosition.RIGHT to false),
    )

    /** 一元 op → SQL 片段。 */
    private val UNARY_OPS: Map<String, String> = mapOf(
        "isNull" to "IS NULL", "isNotNull" to "IS NOT NULL",
    )

    /** 集合 op（javap DSLValuesPredicate）。 */
    private val VALUES_OPS: Set<String> = setOf("in", "notIn")

    /** 范围族 op（javap DSLRangePredicate / DSLRangeColumnFunctionPredicate）。 */
    private val RANGE_OPS: Set<String> = setOf("rangeClosed", "rangeOpen", "rangeOpenClosed", "rangeClosedOpen")

    /** 谓词方法全集（列访问器 vs 谓词的区分依据）。 */
    private val OP_METHODS: Set<String> =
        COMPARE_OPS.keys + LIKE_OPS.keys + UNARY_OPS.keys + VALUES_OPS + RANGE_OPS +
            setOf("isEmpty", "isNotEmpty", "isBlank", "isNotBlank")

    /** 联表方法（javap Joinable1；on 双参 lambda）。 */
    private val JOIN_METHODS: Map<String, JoinType> = mapOf(
        "leftJoin" to JoinType.LEFT, "innerJoin" to JoinType.INNER, "rightJoin" to JoinType.RIGHT,
    )

    /** proxy 写路径 setColumns lambda 内的 set 方法（javap SQLColumnSet*）。 */
    private const val SET_OP = "set"

    /**
     * 链终结方法名（`toList` / `toSQL` / `execute` 等）——**不是**解析失败，落 `else` 时不得留痕。
     *
     * 只列已知终结点；未知名字（用户链上真有一条没建模的方法）照旧走 else 留痕，这是本类注释
     * 「优雅降级」口径的收紧：能降级、但要被看见。
     */
    private val TERMINAL_METHODS: Set<String> = setOf(
        "toList", "toListOrNull", "toUnorderedList", "toUnorderedListOrNull",
        "firstOrNull", "firstNotNullOrNull", "firstNotNull", "singleOrNull", "singleNotNull",
        "count", "any", "none", "all", "toPageResult", "toPageResultWith", "toPageGrouped",
        "toSQL", "toSQLList", "execute", "executeRows", "toMap", "toListPage",
    )

    /** 查询链遍历深度守卫（异常 PSI 防御）。 */
    private const val MAX_CHAIN_DEPTH = 32

    /** D295：拒绝产出文案里的家族名（让用户知道是哪条链没解析出来）。 */
    private const val FAMILY_LABEL = "EasyQuery"

    // ------------------------------------------------------------------
    // 识别（锚点 / preview 同源）
    // ------------------------------------------------------------------

    /**
     * 调用是否为 Easy-Query proxy 链（entry 方法名 + receiver 启发）。
     * 负例守卫：普通类同名方法（无 easyEntityQuery/easyQueryClient receiver）不识别。
     */
    fun isEasyQueryCall(call: PsiMethodCallExpression): Boolean = runCatching {
        isEntryCall(call)
    }.getOrDefault(false)

    private fun isEntryCall(call: PsiMethodCallExpression): Boolean {
        val methodName = call.methodExpression.referenceName ?: return false
        if (methodName !in ENTRY_METHODS) return false
        val qualifier = call.methodExpression.qualifierExpression ?: return false
        // 变量名启发（O(1) 文本）
        val qualifierText = (qualifier as? PsiReferenceExpression)?.referenceName ?: qualifier.text
        if (qualifierText?.lowercase() in RECEIVER_VARIABLE_NAMES) return true
        // 类型启发：qualifier 变量 resolve 声明类型 / 表达式类型
        val receiverType = when (qualifier) {
            is PsiReferenceExpression -> (qualifier.resolve() as? PsiVariable)?.type ?: qualifier.type
            else -> qualifier.type
        }
        val typeName = (receiverType as? PsiClassType)?.className ?: return false
        return typeName in RECEIVER_TYPE_NAMES
    }

    /**
     * 转换 Easy-Query proxy 链。
     *
     * @param call             链上任意位置的方法调用（自动回溯 entry）
     * @param resolveVariables 变量求值开关
     * @return 预览结果；非 Easy-Query 链 / 实体不可解析时 null（交回既有管道）
     */
    fun convert(call: PsiMethodCallExpression, resolveVariables: Boolean = true): EqPreview? = runCatching {
        convertInternal(call, resolveVariables)
    }.getOrNull()

    private fun convertInternal(call: PsiMethodCallExpression, resolveVariables: Boolean): EqPreview? {
        val entry = findEntryCall(call, MAX_CHAIN_DEPTH) ?: return null
        val methodName = entry.methodExpression.referenceName ?: return null
        // 实体：queryable(Class)/insertable(entity)/updatable(...)/deletable(...) 首参
        val entityClass = resolveEntityArg(entry) ?: return null
        val table = JpaEntityResolver().resolve(entityClass)
        if (table.entityClassName.isBlank()) return null

        val ctx = ParseCtx(table, entityClass, resolveVariables)
        val segments = collectSegments(entry)
        var terminal: String? = null
        for (segment in segments.drop(1)) {
            val name = segment.methodExpression.referenceName
            // 终结点之后不再是这条链的段：`...toList().size()` / `...firstOrNull().orElse(x)` 里的
            // `size`/`orElse` 是 Java 侧对结果的再加工，不是 Easy-Query 方法——继续按段解析会误报
            // 「未知方法」，`terminal` 也会取错（`count()` 的 COUNT(*) 分支因此收不到）。
            if (name != null && name in TERMINAL_METHODS) {
                terminal = name
                break
            }
            when (name) {
                "where" -> {
                    val tracedBefore = ctx.unknownMethods.size
                    val produced = parseWhereSegment(segment, ctx)
                    // D295：`where` 段存在、一条条件都没产出、且解析过程**零留痕**——说明整段连注册链
                    // 都没认出来（`where(o -> 谓词变量)`），必须补一条段级留痕，否则零条件闸门看不到
                    // 「用户写了 WHERE」。已留痕时不重复记（逐条条件留痕比段名更精确）。
                    if (produced.isEmpty() && ctx.unknownMethods.size == tracedBefore &&
                        ctx.isUnrecognizedWhereBody(segment)
                    ) {
                        ctx.recordUnknown(name)
                    }
                    ctx.addConditions(produced)
                }
                "orderBy" -> ctx.addOrderBy(parseOrderBySegment(segment, ctx))
                "limit" -> ctx.limit = parseLimit(segment)
                "distinct" -> ctx.distinct = true
                "setColumns" -> {
                    ctx.setColumnsSeen = true
                    val before = ctx.sets.size
                    ctx.addSets(parseSetColumns(segment, ctx))
                    // E10：整段一条列都没产出（`setColumns(this::applySet)` / 空 lambda）→
                    // 除 unparsedSets 的逐条留痕外，再把段名并进 unknownMethods，两条渲染路径都看得见。
                    if (ctx.sets.size == before) ctx.note(segment)
                }
                in JOIN_METHODS -> {
                    // E7：副表/on lambda 解析失败时整张联表消失（含 ON 过滤 → 笛卡尔积），必须留痕
                    val join = parseJoin(segment, ctx)
                    if (join != null) ctx.joins.add(join) else ctx.note(segment)
                }
                // E1：这些段各有自己的语义后果，显式列出而不是一律走 else——
                // 它们的留痕文案要能对上用户写的那个方法（「select 投影没建模」与「不认识的方法」不是同一件事）。
                //   whereObject(dto)：实体条件对象 → 整条 WHERE 消失，全表查询零提示；
                //   select(投影)：聚合/部分列投影被渲染成全列；
                //   groupBy/having/union/toPage：聚合行形状 / 结果集合并 / 分页语义整段缺失。
                "whereObject", "select", "groupBy", "having", "union", "toPage" -> ctx.note(segment)
                else -> if (name != null) ctx.note(segment)
            }
        }
        if (terminal == null) terminal = segments.lastOrNull()?.methodExpression?.referenceName

        return when (methodName) {
            "queryable" -> selectPreview(entry, table, ctx, terminal)
            "insertable" -> insertPreview(entry, table, ctx)
            "updatable" -> updatePreview(entry, table, ctx)
            "deletable" -> deletePreview(entry, table, ctx)
            else -> null
        }?.withChainPlumbing()
    }

    /**
     * D295：留痕水管 + 零条件守卫（三条非 Wrapper 链共用判据，见 `UnknownMethodsWarning.kt`）。
     *
     * 修之前这条路只把家族自有 warning 原样搬给 `convertOtherOrm`，**从不调 `buildWarning`**——
     * 未识别方法名进不了面板，且「零条件 + 有未识别条件段」会静默产出全表 SQL。
     *
     * 拒绝形态与 Wrapper 路径对齐：**SQL 置空 + 说明为什么不给**。这里刻意不给家族自有的
     * 「无 WHERE 条件，将更新/删除全表数据！」——那条文案断言的是「用户没写条件」，而本形态下
     * 用户**写了**条件、只是我们解析不了，两条文案互相打脸。
     */
    private fun EqPreview.withChainPlumbing(): EqPreview {
        if (shouldRefuseConditionless(statement)) {
            return copy(
                sql = "",
                paramSources = emptyList(),
                paramHints = emptyList(),
                warning = conditionlessUnknownsRefusal(FAMILY_LABEL, statement!!.unknownMethods),
            )
        }
        return copy(warning = mergedChainWarning(statement, warning))
    }

    // ------------------------------------------------------------------
    // 查询（queryable）
    // ------------------------------------------------------------------

    private fun selectPreview(
        entry: PsiMethodCallExpression,
        table: TableInfo,
        ctx: ParseCtx,
        terminal: String?,
    ): EqPreview {
        val hasJoins = ctx.joins.isNotEmpty()
        val mainAlias = if (hasJoins) "t" else null
        ctx.applyMainAlias(mainAlias)
        val conditions = ctx.conditions
        val statement: SqlStatement = when (terminal) {
            "count" -> SelectStatement(
                table,
                selectColumns = listOf(ColumnRef(columnName = "*", function = "COUNT")),
                tableAlias = mainAlias,
                distinct = ctx.distinct,
                joins = ctx.joins,
                conditions = conditions,
                orderBy = ctx.orderBy,
                limit = ctx.limit,
                unknownMethods = ctx.unknownMethods.toList(),
            )
            else -> SelectStatement(
                table,
                tableAlias = mainAlias,
                distinct = ctx.distinct,
                joins = ctx.joins,
                conditions = conditions,
                orderBy = ctx.orderBy,
                limit = ctx.limit,
                unknownMethods = ctx.unknownMethods.toList(),
            )
        }
        val notes = mutableListOf<String>()
        if (terminal == "toSQL") notes += "toSQL()：仅生成 SQL 不执行"
        if (terminal != null && terminal in setOf("firstOrNull", "singleOrNull", "any")) {
            notes += "$terminal()：取单条语义（预览不追加 LIMIT 1，运行时按实现）"
        }
        if (terminal == "toPageResult") notes += "toPageResult()：分页查询（LIMIT/OFFSET 以链上 limit 段为准）"
        val generated = SqlGenerator.generateWithParams(statement)
        return previewOf(entry, statement, generated, notes, table, ctx)
    }

    // ------------------------------------------------------------------
    // 写路径（insertable / updatable / deletable）
    // ------------------------------------------------------------------

    private fun insertPreview(entry: PsiMethodCallExpression, table: TableInfo, ctx: ParseCtx): EqPreview {
        // EQ8：@Column(primaryKey = true, generatedKey = true) 主键应用端/数据库生成 → 不进 INSERT 列
        val insertColumns = table.columns.filter { it.insertable && it.columnName !in ctx.generatedKeyColumns }
        val toggleColumns = insertColumns.map { col ->
            BatchColumn(
                columnName = col.columnName,
                source = col.columnName,
                quote = ParamQuote.decide(col.fieldType),
                checked = true,
                temporal = ParamQuote.isTemporal(col.fieldType),
            )
        }
        val model = BatchModel(BatchKind.INSERT, table.tableName, toggleColumns)
        val active = toggleColumns.map { it.columnName }.toSet()
        val notes = mutableListOf<String>()
        if (ctx.generatedKeyColumns.isNotEmpty()) {
            notes += "主键 ${ctx.generatedKeyColumns.joinToString(", ")}：@Column(generatedKey = true) 应用端/数据库生成，不进 INSERT 列清单"
        }
        // insertable 链没有 SqlStatement（statement = null），留痕进不了 buildWarning 池——拼进 sql 注释，
        // 至少不静默（如 insertable(entity).someUnknownSegment() 的名字仍然看得见）。
        if (ctx.unknownMethods.isNotEmpty()) {
            notes += "未识别的链方法（未参与 INSERT）：" + ctx.unknownMethods.joinToString("、")
        }
        return EqPreview(
            methodName = entry.methodExpression.referenceName ?: "insertable",
            statement = null,
            sql = (listOf(model.renderSql(active)) + notes.map { "-- $it" }).joinToString("\n"),
            paramSources = model.orderedSources(active),
            paramHints = model.orderedHints(active),
            tableName = table.tableName,
            columns = table.allColumnNames,
            batchModel = model,
        )
    }

    private fun updatePreview(entry: PsiMethodCallExpression, table: TableInfo, ctx: ParseCtx): EqPreview {
        val conditions = ctx.conditions
        // E10：判据必须是「setColumns 是否出现过」，不能是「sets 是否为空」——
        // setColumns(this::applySet) / 值求不出的 set 都会让 sets 为空，用 sets.isEmpty() 判会降级成
        // 「实体全列 SET」：用户改 1 列、预览显示改全列，零提示（写族里最危险的形态）。
        return if (!ctx.setColumnsSeen && ctx.sets.isEmpty()) {
            // updatable(entity) 无 setColumns：实体全列更新 + 主键 WHERE（对齐 merge 语义的静态近似）
            // D255：每列占位符带唯一参数键（`entity.col`），否则参数面板只有一个 `#?` 行、一个值填满全列。
            val prefix = ParamSourceNaming.sanitize(entry.argumentList.expressions.firstOrNull()?.text)
            val idColumn = table.columns.firstOrNull { it.isId }
            val sets = table.columns
                .filter { !it.isId }
                .map {
                    SetClause(
                        column = ColumnRef(columnName = it.columnName),
                        value = SqlValue.Placeholder(ParamSourceNaming.source(prefix, it.columnName)),
                    )
                }
            val where = idColumn?.let {
                listOf(
                    Condition.Simple(
                        ColumnRef(columnName = it.columnName),
                        "=",
                        SqlValue.Placeholder(ParamSourceNaming.source(prefix, it.columnName)),
                    ),
                )
            } ?: conditions
            val statement = UpdateStatement(
                table, sets, where,
                unparsedSets = ctx.unparsedSets.toList(),
                unknownMethods = ctx.unknownMethods.toList(),
            )
            val generated = SqlGenerator.generateWithParams(statement)
            // 普查批：无主键且无 where 段 → WHERE 整体缺位（全表更新），notes 按实际 WHERE 语义给
            val whereNote = when {
                idColumn != null -> "主键 WHERE"
                conditions.isNotEmpty() -> "沿用 where 段条件"
                else -> "无 WHERE 条件，将更新全表"
            }
            previewOf(
                entry, statement, generated,
                listOf("updatable(entity)：未调用 setColumns，按实体全列 SET 近似（$whereNote）"),
                table, ctx,
                if (idColumn == null && conditions.isEmpty()) "⚠ 无 WHERE 条件，将更新全表数据！" else null,
            )
        } else {
            // E10：setColumns 出现过就按**解析出的列**渲染，绝不回填全列；全解析失败时 sets 为空，
            // 由 unparsedSets 在红字里点名「哪几条 SET 没了」（buildWarning 已渲染该字段）；
            // 整段一个都没成时，段分派处还会把这个 `setColumns(...)` 名字并进 unknownMethods。
            val statement = UpdateStatement(
                table, ctx.sets, conditions,
                unparsedSets = ctx.unparsedSets.toList(),
                unknownMethods = ctx.unknownMethods.toList(),
            )
            val generated = SqlGenerator.generateWithParams(statement)
            // 普查批：update 无 where → 全表更新警示（对齐同文件 deletePreview 既有形态）
            // E10：setColumns 出现过却一条都没解析出来 → SET 子句为空（`UPDATE t` 语法不完整）。
            // buildWarning 的 unparsedSets 红字已点名「哪几条没了」，这里再给一条**结论性**警示：
            // 否则用户看到的是一条缺 SET 的语句，却不知道该信哪一半。
            val warnings = listOfNotNull(
                if (conditions.isEmpty()) "⚠ 无 WHERE 条件，将更新全表数据！" else null,
                if (ctx.sets.isEmpty()) "⚠ setColumns 解析失败：SET 子句为空，该 UPDATE 语句不完整（见下方 SET 片段留痕）" else null,
            )
            previewOf(entry, statement, generated, emptyList(), table, ctx,
                warnings.joinToString("\n").ifBlank { null })
        }
    }

    private fun deletePreview(entry: PsiMethodCallExpression, table: TableInfo, ctx: ParseCtx): EqPreview {
        val conditions = ctx.conditions
        // E12：deletable(...).limit(n) 的 limit 段此前完全不进语句（同一条链的 queryable 却是带 LIMIT 的）
        val statement = DeleteStatement(
            table, conditions,
            limit = ctx.limit,
            unknownMethods = ctx.unknownMethods.toList(),
        )
        val generated = SqlGenerator.generateWithParams(statement)
        val warning = if (conditions.isEmpty()) "⚠ 无 WHERE 条件，将删除全表数据！" else null
        return previewOf(entry, statement, generated, emptyList(), table, ctx, warning)
    }

    // ------------------------------------------------------------------
    // 段解析：where / orderBy / limit / join / setColumns
    // ------------------------------------------------------------------

    /** where(boolean, lambda) / where(lambda) → 条件列表（布尔前缀 → 条件/组级 toggle）。 */
    private fun parseWhereSegment(segment: PsiMethodCallExpression, ctx: ParseCtx): List<Condition> {
        val args = segment.argumentList.expressions
        // 实参不是 lambda（如 `where(predicateWrapper)`）→ 整段 WHERE 消失，必须留痕
        val lambda = args.lastOrNull() as? PsiLambdaExpression ?: run {
            if (args.isNotEmpty()) ctx.note(segment)
            return emptyList()
        }
        val conditions = parseWhereLambda(lambda, ctx)
        if (args.size >= 2) {
            // 布尔前缀取不到（非布尔重载的误判）时条件照留，只是挂不上 toggle——不报红（§1.9）
            val flag = ctx.flagOf(args[0]) ?: return conditions
            if (conditions.isEmpty()) return emptyList()
            return if (conditions.size == 1) {
                // 单条件：toggle 直接挂条件（避免 Group 双层括号）
                listOf(conditions.first().withToggle(ctx.toggleOf(conditions.first(), flag)))
            } else {
                listOf(Condition.Group(Connector.AND, conditions).withToggle(ctx.toggleOf(Condition.Group(Connector.AND, conditions), flag)))
            }
        }
        return conditions
    }

    /**
     * 这处 `where` 是否「写了过滤内容、但我们连注册链都没认出来」（D295 段级留痕判据）。
     *
     * 三档排除，都是为了不误伤**合法的零条件查询**——D295 的零条件闸门一旦误伤，用户的
     * 全表查询会直接被拒绝产出：
     *  - 非 lambda 实参（`where(predicateWrapper)`）由 [parseWhereSegment] 自己 note，这里不重复；
     *  - 空语句块（`where(o -> {})`）就是没有任何过滤条件，合法；
     *  - 布尔前缀静态为 `false`（`where(false, ...)`）时本段本就不生效，条件为空是预期形态。
     *
     * 剩下的形态（`where(o -> 谓词变量)`、lambda 体不是可识别的链）确实丢了用户写的 WHERE。
     */
    private fun ParseCtx.isUnrecognizedWhereBody(segment: PsiMethodCallExpression): Boolean {
        val args = segment.argumentList.expressions
        val lambda = args.lastOrNull() as? PsiLambdaExpression ?: return false
        if ((lambda.body as? PsiCodeBlock)?.statements?.isEmpty() == true) return false
        if (args.size >= 2 && flagOf(args[0])?.enabled == false) return false
        return true
    }

    /**
     * where lambda 解析入口：语句块 `{ o.id().eq("1"); o.name().like("x"); }` 逐语句收集；
     * 表达式体 `o -> o.id().eq("1")` 直接收链。
     *
     * E2：块内语句此前只认 `PsiExpressionStatement`，声明语句（`Predicate p = o.id().eq(1);`）
     * 整段消失——用户以为有 WHERE、SQL 里没有。改为遍历语句内的**链尾调用**，任何语句形态都能收到。
     */
    private fun parseWhereLambda(lambda: PsiLambdaExpression, ctx: ParseCtx): List<Condition> =
        blockChains(lambda).flatMap { tail -> parseConditionChain(tail, ctx) }

    /**
     * 语句内**注册链链尾**调用（D300，E2）：
     *
     * `o.id().eq("1");` → `o.id().eq("1")`；`Predicate p = o.id().eq(1);` → 初始化表达式里的链尾；
     * 判据 = 「其父不是另一个调用的 qualifier」（链尾），父链不会被重复解析。
     *
     * 嵌套 lambda 体内的调用**排除**：它们由 `or(...)`/`and(...)` 分支经 [parseWhereLambda] 递归收，
     * 这里再收一次就是同一条条件进两次 WHERE。
     */
    private fun registrationTails(statement: PsiElement, paramNames: Set<String>): List<PsiMethodCallExpression> =
        com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(statement, PsiMethodCallExpression::class.java)
            .filter { call ->
                (call.parent as? PsiReferenceExpression)?.parent as? PsiMethodCallExpression == null &&
                    !isInsideNestedLambda(call, statement) &&
                    // 只认 proxy 起头的链：`log.info(...)` / `String.valueOf(...)` 这类块内普通调用
                    // 不是注册语句，收进来会把无关代码报成「未识别链方法」
                    rootQualifierName(call) in paramNames
            }

    /**
     * 调用链最左端的 qualifier 名（`o.id().eq(1)` → `o`）：沿 qualifier 一路下到最里层调用，
     * 再取它的 qualifier 文本。根不是简单引用（`getProxy().id().eq(1)`）时返回 null——判不出就不收。
     */
    private fun rootQualifierName(call: PsiMethodCallExpression): String? {
        var cursor = call
        while (true) {
            val qualifier = cursor.methodExpression.qualifierExpression ?: return null
            if (qualifier !is PsiMethodCallExpression) {
                return (qualifier as? PsiReferenceExpression)?.referenceName
            }
            cursor = qualifier
        }
    }

    /** [call] 与 [scope] 之间是否隔着一层 lambda（嵌套闭包体内的调用不归本层语句解析）。 */
    private fun isInsideNestedLambda(call: PsiElement, scope: PsiElement): Boolean {
        var cursor: PsiElement? = call.parent
        while (cursor != null && cursor !== scope) {
            if (cursor is PsiLambdaExpression) return true
            cursor = cursor.parent
        }
        return false
    }

    /** 代码块 lambda → 块内各语句的注册链链尾列表（四个解析入口共用，L117：形态只写一份）。 */
    private fun blockChains(lambda: PsiLambdaExpression): List<PsiMethodCallExpression> {
        val paramNames = lambda.parameterList.parameters.mapNotNull { it.name }.toSet()
        return when (val body = lambda.body) {
            is PsiCodeBlock -> body.statements.flatMap { registrationTails(it, paramNames) }
            is PsiMethodCallExpression -> if (rootQualifierName(body) in paramNames) listOf(body) else emptyList()
            else -> emptyList()
        }
    }

    /**
     * 单条注册语句链解析：`o.id().eq("1")` / `o.age().gt(1).or(o2 -> o2.name().eq("2"))`。
     * 链形 = 若干列访问器（无实参 proxy 列方法）+ 谓词/闭包方法；
     * or/and 闭包与**前一条件**组成 Group（Easy-Query 注册式语义）。
     */
    private fun parseConditionChain(tailCall: PsiMethodCallExpression, ctx: ParseCtx): List<Condition> {
        val chain = ArgResolver.collectCallChain(tailCall)
        val conditions = mutableListOf<Condition>()
        var pendingColumn: String? = null
        for (call in chain) {
            val name = call.methodExpression.referenceName ?: continue
            when {
                name in OP_METHODS -> {
                    val column = pendingColumn
                    if (column == null) {
                        // E3：谓词前面没有列访问器（链首就是 eq(...)，或上一个谓词已消耗掉列）——
                        // 这条条件从 SQL 里消失且零痕迹
                        ctx.note(call)
                    } else {
                        // E3/E5/E6：buildCondition 返回 null 的条件不加入 WHERE——必须留痕
                        val built = buildCondition(column, name, call, ctx)
                        if (built != null) conditions.add(built) else ctx.note(call)
                    }
                    pendingColumn = null
                }
                name == "or" || name == "and" -> {
                    val lambda = call.argumentList.expressions.firstOrNull() as? PsiLambdaExpression
                    val nested = lambda?.let { parseWhereLambda(it, ctx) }.orEmpty()
                    if (nested.isNotEmpty()) {
                        val connector = if (name == "or") Connector.OR else Connector.AND
                        val last = conditions.removeLastOrNull()
                        conditions.add(Condition.Group(connector, listOfNotNull(last) + nested))
                    } else {
                        // or/and 闭包整段解析不出：组消失，语义从 (a OR b) 退化成 a
                        ctx.note(call)
                    }
                    pendingColumn = null
                }
                else -> {
                    if (call.argumentList.expressions.isEmpty()) {
                        // 零实参 = proxy 列访问器（`o.name()`），合法形态
                        pendingColumn = name
                    } else {
                        // E4：带实参的未识别谓词——不能再被当列访问器（否则后面的谓词会挂到错误列上），
                        // 也不能静默忽略
                        ctx.note(call)
                        pendingColumn = null
                    }
                }
            }
        }
        // 链尾只剩列访问器（`o.name()` 后面没跟谓词）：这条注册语句不产生条件，无从判断意图，留痕
        if (pendingColumn != null && conditions.isEmpty()) ctx.note(tailCall)
        return conditions
    }

    /** 谓词方法 → Condition（op 名单见类 KDoc）；属性名按实体注解映射列名；布尔前缀剥离并挂 toggle。 */
    private fun buildCondition(column: String, op: String, call: PsiMethodCallExpression, ctx: ParseCtx): Condition? {
        val columnRef = ColumnRef(columnName = ctx.columnNameOf(column))
        val wrapperCall = ArgResolver.toWrapperCall(call, ctx.table, ctx.table.entityClassName, ctx.resolveVariables)
        var args = wrapperCall.args
        // boolean 前缀重载（eq(boolean, v) / rangeClosed(boolean, lo, hi) / in(boolean, values)...）
        var flag: Flag? = null
        if (args.size >= 2) {
            ctx.flagOfArg(args.first())?.let {
                flag = it
                args = args.drop(1)
            }
        }
        val condition = when {
            op in COMPARE_OPS -> {
                args.getOrNull(0).asValue()?.let { Condition.Simple(columnRef, COMPARE_OPS[op]!!, it) }
            }
            op in UNARY_OPS -> Condition.Unary(columnRef, UNARY_OPS[op]!!)
            op in VALUES_OPS -> {
                val values = args.mapNotNull { it.asValue() }
                if (values.isEmpty()) null else Condition.In(columnRef, negated = op == "notIn", values = values)
            }
            op in LIKE_OPS -> {
                val (position, negated) = LIKE_OPS[op]!!
                args.getOrNull(0).asValue()?.let { Condition.Like(columnRef, negated, it, position) }
            }
            op in RANGE_OPS -> rangeCondition(columnRef, op, args)
            op == "isEmpty" || op == "isBlank" ->
                Condition.Raw("( ${columnRef.columnName} = '' OR ${columnRef.columnName} IS NULL )")
            op == "isNotEmpty" || op == "isNotBlank" ->
                Condition.Raw("( ${columnRef.columnName} IS NOT NULL AND ${columnRef.columnName} <> '' )")
            else -> null
        } ?: return null
        return if (flag != null) {
            condition.withToggle(ctx.toggleOf(condition, flag!!))
        } else {
            condition
        }
    }

    /** 范围族 → 开闭区间条件（BETWEEN 闭区间 / AND 组表达开区间，见类 KDoc）。 */
    private fun rangeCondition(columnRef: ColumnRef, op: String, args: List<WrapperArg>): Condition? {
        // E6：任一端点求不出 → 整条 BETWEEN/区间组消失（少一个范围约束，DELETE/UPDATE 会多吃行）。
        // 留痕在调用方 buildCondition 失败分支统一做；这里判干净。
        val lo = args.getOrNull(0).asValue() ?: return null
        val hi = args.getOrNull(1).asValue() ?: return null
        return when (op) {
            "rangeClosed" -> Condition.Between(columnRef, negated = false, lo = lo, hi = hi)
            "rangeOpen" -> Condition.Group(
                Connector.AND,
                listOf(Condition.Simple(columnRef, ">", lo), Condition.Simple(columnRef, "<", hi)),
            )
            "rangeOpenClosed" -> Condition.Group(
                Connector.AND,
                listOf(Condition.Simple(columnRef, ">", lo), Condition.Simple(columnRef, "<=", hi)),
            )
            "rangeClosedOpen" -> Condition.Group(
                Connector.AND,
                listOf(Condition.Simple(columnRef, ">=", lo), Condition.Simple(columnRef, "<", hi)),
            )
            else -> null
        }
    }

    /** orderBy lambda 块 → ORDER BY（`o.createTime().desc()` / 缺省 ASC）。 */
    private fun parseOrderBySegment(segment: PsiMethodCallExpression, ctx: ParseCtx): List<OrderByItem> {
        val lambda = segment.argumentList.expressions.lastOrNull() as? PsiLambdaExpression ?: run {
            ctx.note(segment)
            return emptyList()
        }
        val body = lambda.body ?: return emptyList()
        val chains = blockChains(lambda)
        val items = mutableListOf<OrderByItem>()
        for (chainTail in chains) {
            val chain = ArgResolver.collectCallChain(chainTail)
            var column: String? = null
            var asc = true
            var produced = false
            for (call in chain) {
                when (call.methodExpression.referenceName) {
                    "asc" -> asc = true
                    "desc" -> asc = false
                    else -> {
                        // E11：`o.createTime().nullsLast().desc()` 里 `nullsLast()` 也是零实参方法——
                        // 此前的 `column = name` 会让它**覆盖**列名，产出 `ORDER BY nulls_last`（内容错而非缺失）。
                        // 现在只取**首个**列访问器，其余零实参方法按「排序修饰符」收集留痕。
                        if (call.argumentList.expressions.isEmpty()) {
                            if (column == null) {
                                column = call.methodExpression.referenceName
                                produced = true
                            } else {
                                ctx.note(call)
                            }
                        } else {
                            ctx.note(call)
                        }
                    }
                }
            }
            column?.let { items += OrderByItem(ctx.columnWithAliasRef(it), asc) }
            if (!produced) ctx.note(chainTail)
        }
        return items
    }

    /** limit(count) / limit(offset, count) → LimitClause（运行时值渲染 `?`）。 */
    private fun parseLimit(segment: PsiMethodCallExpression): LimitClause? {
        val args = segment.argumentList.expressions
        if (args.isEmpty()) return null
        val values = args.map { ExpressionEvaluator.evaluate(it) }
        return when {
            values.size >= 2 -> LimitClause(offset = values[0], count = values[1])
            else -> LimitClause(count = values[0])
        }
    }

    /** leftJoin(Class, (a,b) -> a.uid().eq(b.id())) → JoinClause（首参=副表、次参=主表）。 */
    private fun parseJoin(segment: PsiMethodCallExpression, ctx: ParseCtx): JoinClause? {
        val args = segment.argumentList.expressions
        // E7：以下每个 return null 都会让整张联表从 SQL 消失（连同 ON 过滤）——调用方负责留痕，
        // 这里只把「为什么没了」判干净。
        if (args.size < 2) return null
        val joinType = JOIN_METHODS[segment.methodExpression.referenceName] ?: return null
        // 副表实体：Class 字面量或实体类型实参
        val joinEntity = resolveEntityArgFrom(args[0]) ?: return null
        val joinTable = JpaEntityResolver().resolve(joinEntity)
        if (joinTable.entityClassName.isBlank()) return null
        val joinAlias = "t1"
        val lambda = args[1] as? PsiLambdaExpression ?: return null
        val params = lambda.parameterList.parameters
        if (params.size < 2) return null
        val joinParamName = params[0].name
        val mainParamName = params[1].name
        val onConditions = parseOnLambda(lambda, ctx, joinTable, joinAlias, joinParamName, mainParamName)
        // E8：ON 条件一条都没解析出来 → `LEFT JOIN t1 t1`（无 ON）是笛卡尔积，SQL 语法照常合法，
        // 肉眼看不出来。留痕点名这条 join；不返回 null（联表本身还在，丢的是 ON）。
        if (onConditions.isEmpty()) ctx.note(segment)
        return JoinClause(joinType, joinTable.tableName, joinAlias, onConditions, tableInfo = joinTable)
    }

    /**
     * on 双参 lambda 解析：`a.uid().eq(b.id())` → ColumnComparison（a=副表列 + 副表别名 t1，
     * b=主表列 + 主表别名 t）。列名按各自实体注解映射（副表 joinTable / 主表 ctx.table），
     * 未知属性降级 snake。实参为 `<param>.<col>()` 方法调用形态（列对列），值形态降级 `col = ?`。
     * 链沿 qualifier 收集（on 实参里的列调用不在链内，无双重计数）。
     */
    private fun parseOnLambda(
        lambda: PsiLambdaExpression,
        ctx: ParseCtx,
        joinTable: TableInfo,
        joinAlias: String,
        joinParamName: String?,
        @Suppress("UNUSED_PARAMETER") mainParamName: String?,
    ): List<Condition> {
        val body = lambda.body ?: return emptyList()
        val chains = blockChains(lambda)
        val conditions = mutableListOf<Condition>()
        for (chainTail in chains) {
            val chain = ArgResolver.collectCallChain(chainTail)
            var pending: Pair<String, Boolean>? = null // (属性名, 是否副表列)
            var failed = false
            for (call in chain) {
                val name = call.methodExpression.referenceName ?: continue
                when {
                    name in COMPARE_OPS.keys -> {
                        val (property, isJoinColumn) = pending ?: run {
                            failed = true
                            continue
                        }
                        val columnName = if (isJoinColumn) {
                            joinTable.columnByField(property)?.columnName ?: NamingStrategy.toSnakeCase(property)
                        } else {
                            ctx.columnNameOf(property)
                        }
                        val left = ColumnRef(columnName = columnName, tableAlias = if (isJoinColumn) joinAlias else "t")
                        val arg = call.argumentList.expressions.firstOrNull()
                        val rightCall = arg as? PsiMethodCallExpression
                        val rightColumn = rightCall?.methodExpression?.referenceName
                        val rightQualifier = (rightCall?.methodExpression?.qualifierExpression as? PsiReferenceExpression)?.referenceName
                        conditions += if (rightColumn != null && rightQualifier != null) {
                            val rightIsJoin = rightQualifier == joinParamName
                            val rightTableName = if (rightIsJoin) {
                                joinTable.columnByField(rightColumn)?.columnName ?: NamingStrategy.toSnakeCase(rightColumn)
                            } else {
                                ctx.columnNameOf(rightColumn)
                            }
                            Condition.ColumnComparison(
                                left = left,
                                right = ColumnRef(columnName = rightTableName, tableAlias = if (rightIsJoin) joinAlias else "t"),
                            )
                        } else {
                            Condition.Simple(
                                left,
                                COMPARE_OPS[name] ?: "=",
                                arg?.let { ExpressionEvaluator.evaluate(it) } ?: SqlValue.Placeholder("?"),
                            )
                        }
                        pending = null
                    }
                    call.argumentList.expressions.isEmpty() -> {
                        val qualifierName = (call.methodExpression.qualifierExpression as? PsiReferenceExpression)?.referenceName
                        pending = name to (qualifierName == joinParamName || joinParamName == null)
                    }
                    else -> failed = true
                }
            }
            // E8：单条 ON 解析失败 → 该条 ON 消失；整条 lambda 全部失败时由 parseJoin 汇总留痕
            if (failed || pending != null) ctx.note(chainTail)
        }
        return conditions
    }

    /**
     * setColumns lambda 块 → SET 子句（`s -> s.name().set("x")`）。
     *
     * E9/E10：任何一条 SET 解析不出（没有列访问器、值求不出、lambda 不是表达式体）都写进
     * [ParseCtx.unparsedSets]——`UpdateStatement.unparsedSets` 已由 `buildWarning` 渲染，
     * 用户能看到「哪几条 SET 没了」。**不再静默空返**：`parseJoin` 之外这里也是 E10 的触发源
     * （setColumns 出现过但一条没成 → 不能退回实体全列 SET）。
     */
    private fun parseSetColumns(segment: PsiMethodCallExpression, ctx: ParseCtx): List<SetClause> {
        val lambda = segment.argumentList.expressions.firstOrNull() as? PsiLambdaExpression ?: run {
            ctx.noteSet(segment)
            return emptyList()
        }
        val body = lambda.body ?: run {
            ctx.noteSet(segment)
            return emptyList()
        }
        val chains = blockChains(lambda)
        if (chains.isEmpty()) {
            ctx.noteSet(segment)
            return emptyList()
        }
        val sets = mutableListOf<SetClause>()
        for (chainTail in chains) {
            val chain = ArgResolver.collectCallChain(chainTail)
            var pendingColumn: String? = null
            var produced = false
            for (call in chain) {
                when (call.methodExpression.referenceName) {
                    SET_OP -> {
                        val column = pendingColumn
                        val valueArg = call.argumentList.expressions.firstOrNull()
                        if (column != null && valueArg != null) {
                            sets += SetClause(
                                column = ColumnRef(columnName = ctx.columnNameOf(column)),
                                value = ExpressionEvaluator.evaluate(valueArg),
                            )
                            produced = true
                        } else {
                            ctx.noteSet(call)
                        }
                        pendingColumn = null
                    }
                    else -> {
                        if (call.argumentList.expressions.isEmpty()) {
                            pendingColumn = call.methodExpression.referenceName
                        } else {
                            ctx.noteSet(call)
                            pendingColumn = null
                        }
                    }
                }
            }
            // 这条链一个 SET 都没产出来（lambda 只调了别的方法 / 链尾只挂列访问器）
            if (!produced) ctx.noteSet(chainTail)
        }
        return sets
    }

    // ------------------------------------------------------------------
    // 公共辅助
    // ------------------------------------------------------------------

    /** 从 entry 沿 qualifier 链回溯找到 entry 调用（深度守卫防异常 PSI）。 */
    private fun findEntryCall(from: PsiMethodCallExpression, maxDepth: Int): PsiMethodCallExpression? {
        var current: PsiMethodCallExpression = from
        var depth = 0
        while (depth++ < maxDepth) {
            if (isEntryCall(current)) return current
            current = (current.methodExpression.qualifierExpression as? PsiMethodCallExpression) ?: return null
        }
        return null
    }

    /**
     * 收集 entry → 链尾的完整段列表（头=entry）。
     *
     * 回溯必须处理**两层**延续（与 WrapperLocator.collectExtendingChain 同构）：
     *  - 调用层：外层调用的 qualifier 是当前链尾；
     *  - **引用层**：链式调用中 entry.parent 是外层调用的 methodExpression（PsiReferenceExpression），
     *    其 qualifier 才是 entry——漏掉这层则回溯第一步即 break，segments 恒为 [entry]，全部链段丢失
     *    （表名来自 entry 实参而 where/orderBy/limit/join 全丢的共性根因）。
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

    /** 实体实参解析：Class 字面量（queryable(Topic.class)/insertable(Topic.class)）或实体类型实参。 */
    private fun resolveEntityArg(call: PsiMethodCallExpression): PsiClass? =
        call.argumentList.expressions.firstNotNullOfOrNull { resolveEntityArgFrom(it) }

    private fun resolveEntityArgFrom(expr: com.intellij.psi.PsiExpression): PsiClass? {
        (expr as? PsiClassObjectAccessExpression)?.let { access ->
            return (access.operand.type as? PsiClassType)?.resolve()
        }
        return (expr.type as? PsiClassType)?.resolve()
    }

    /**
     * 布尔前缀标志解析（true/false 字面量或运行时布尔占位）。
     *
     * R49 口径统一：字面量 true 与 false 一样携带源码文本（`"true"`/`"false"`）——null 保留给
     * 「非布尔重载」（见 [cn.song.mybatisplus.visualizer.model.ConditionToggle.flagSource] 契约）。
     * 此前 true 被折叠成 null，与 QueryWrapperParser 侧（`QueryWrapperParserTest` 钉 `flagSource=="true"`）
     * 不一致，且使同一用户表达式在两条解析链上标注不同（R49 Wrapper 布尔条件探镜据此显示）。
     * `enabled` 语义不变（字面量 true 仍默认勾选）。
     */
    private data class Flag(val source: String?, val enabled: Boolean)

    private fun ParseCtx.flagOf(expr: com.intellij.psi.PsiExpression): Flag? {
        val value = ExpressionEvaluator.evaluate(expr)
        return when (value) {
            is SqlValue.Literal -> when (value.unquoted) {
                "true" -> Flag("true", true)
                "false" -> Flag("false", false)
                else -> null
            }
            is SqlValue.Placeholder -> Flag(value.source, true)
        }
    }

    private fun ParseCtx.flagOfArg(arg: WrapperArg): Flag? {
        if (arg is WrapperArg.ColumnArg || arg is WrapperArg.NestedArg) return null
        val value = arg.asValue() ?: return null
        return when (value) {
            is SqlValue.Literal -> when (value.unquoted) {
                "true" -> Flag("true", true)
                "false" -> Flag("false", false)
                else -> null
            }
            is SqlValue.Placeholder -> Flag(value.source, true)
        }
    }

    private fun previewOf(
        entry: PsiMethodCallExpression,
        statement: SqlStatement,
        generated: GeneratedSql,
        notes: List<String>,
        table: TableInfo,
        ctx: ParseCtx,
        warning: String? = null,
    ): EqPreview {
        val sql = if (notes.isEmpty()) generated.sql else generated.sql + notes.joinToString("") { "\n-- $it" }
        return EqPreview(
            methodName = entry.methodExpression.referenceName ?: "",
            statement = statement,
            sql = sql,
            paramSources = generated.unresolvedParams,
            paramHints = generated.paramHints,
            tableName = table.tableName,
            columns = table.allColumnNames,
            warning = warning,
        )
    }

    /** 转换过程上下文（每次 convert 独立实例——object 无状态可重入）。 */
    private class ParseCtx(
        val table: TableInfo,
        val entityClass: PsiClass,
        val resolveVariables: Boolean,
    ) {
        var conditions = mutableListOf<Condition>()
        var orderBy = mutableListOf<OrderByItem>()
        var joins = mutableListOf<JoinClause>()
        var sets = mutableListOf<SetClause>()
        var limit: LimitClause? = null
        var mainAlias: String? = null
        var distinct = false
        var toggleSeq = 0

        /**
         * D300：解析失败留痕（保序 + 去重）。
         *
         * 与 wrapper 链同一口径——`(方法名 + 实参摘要)` 摊给用户，经 `SqlStatement.unknownMethods`
         * 汇入 [cn.song.mybatisplus.visualizer.ui.SqlPreviewService.buildWarning]。**只收集「看得懂但没还原」
         * 的调用**：链不是 EasyQuery、实体解析不出这类「不是我的链」不在此列（见 convertInternal 的
         * 三处 `return null`——那里留痕会让全部 MP/MPJ/JPA 链带假告警）。
         */
        val unknownMethods = LinkedHashSet<String>()

        /** E10：setColumns **出现过**（哪怕一条都没解析出来）——降级判据不能是 `sets.isEmpty()`。 */
        var setColumnsSeen = false

        /** E9：SET 侧解析失败的调用摘要（`UpdateStatement.unparsedSets` 的输入，UI 侧同款红字）。 */
        val unparsedSets = LinkedHashSet<String>()

        /** 留痕：`方法名(实参摘要)`，摘要复用 wrapper 链那一份实现（L117 同族规则不得复制第二份）。 */
        fun note(call: PsiMethodCallExpression) {
            unknownMethods += labelOf(call)
        }

        /** SET 侧留痕（走 `unparsedSets` 池——`buildWarning` 对它的文案是「SET 片段无法静态解析」）。 */
        fun noteSet(call: PsiMethodCallExpression) {
            unparsedSets += labelOf(call)
        }

        private fun labelOf(call: PsiMethodCallExpression): String =
            callSummaryLabel(ArgResolver.toWrapperCall(call, table, table.entityClassName, resolveVariables))

        /** D295：按**段名**留痕（`where` 段零产出等没有现成 call 的入口；与 [note] 同池）。 */
        fun recordUnknown(name: String) {
            unknownMethods += name
        }

        /** EQ8：@Column(primaryKey = true, generatedKey = true) 的主键列（INSERT 排除）。 */
        val generatedKeyColumns: Set<String> by lazy {
            // D254：allFields 不按名去重、不过静态——按实体列语义收（同名取子类定义、排除 static/transient）
            EntityFieldCollector.collectColumns(entityClass).mapNotNull { field ->
                val column = JpaMetadataReader.findFlex(field, JpaMetadataReader.FQN_EASY_QUERY_COLUMN)
                    ?: return@mapNotNull null
                val fieldName = field.name ?: return@mapNotNull null
                if (JpaMetadataReader.attrBoolean(column, "primaryKey") == true &&
                    JpaMetadataReader.attrBoolean(column, "generatedKey") == true
                ) {
                    JpaMetadataReader.columnValueOrSnake(field, fieldName)
                } else {
                    null
                }
            }.toSet()
        }

        fun addConditions(conditions: List<Condition>) {
            this.conditions.addAll(conditions)
        }

        fun addOrderBy(items: List<OrderByItem>) {
            orderBy.addAll(items)
        }

        fun addSets(sets: List<SetClause>) {
            this.sets.addAll(sets)
        }

        /** join 存在时主表别名 t——渲染前统一回填条件/排序列别名（条件构建期别名未定，逐项补齐）。 */
        fun applyMainAlias(alias: String?) {
            mainAlias = alias
            if (alias == null) return
            conditions = conditions.map { it.withMainAlias(alias) }.toMutableList()
            orderBy = orderBy.map { it.copy(column = it.column.withTableAlias(alias)) }.toMutableList()
        }

        /** proxy 列访问器方法名（Java 属性名）→ 数据库列名（@Column 注解映射，缺省 snake 兜底）。 */
        fun columnNameOf(property: String): String =
            table.columnByField(property)?.columnName ?: NamingStrategy.toSnakeCase(property)

        /** toggle 构造（id 按 pre-order 递增）。 */
        fun toggleOf(condition: Condition, flag: Flag): ConditionToggle = ConditionToggle(
            id = "c${toggleSeq++}",
            flagSource = flag.source,
            defaultEnabled = flag.enabled,
            label = SqlGenerator.renderConditionText(condition),
        )

        fun columnWithAliasRef(column: String): ColumnRef =
            mainAlias?.let { ColumnRef(columnName = columnNameOf(column), tableAlias = it) }
                ?: ColumnRef(columnName = columnNameOf(column))

        private fun Condition.withMainAlias(alias: String): Condition = when (this) {
            is Condition.Simple -> copy(column = column.withTableAlias(alias))
            is Condition.Unary -> copy(column = column.withTableAlias(alias))
            is Condition.In -> copy(column = column.withTableAlias(alias))
            is Condition.Between -> copy(column = column.withTableAlias(alias))
            is Condition.Like -> copy(column = column.withTableAlias(alias))
            is Condition.ColumnComparison -> copy(left = left.withTableAlias(alias))
            is Condition.Raw -> this
            is Condition.Group -> copy(children = children.map { it.withMainAlias(alias) })
        }
    }
}
