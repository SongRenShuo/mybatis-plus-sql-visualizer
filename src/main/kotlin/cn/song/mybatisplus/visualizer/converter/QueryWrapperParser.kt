package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.ConditionToggle
import cn.song.mybatisplus.visualizer.model.Connector
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.OrderByItem
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlFragment
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.psi.currentDialect
import cn.song.mybatisplus.visualizer.sql.Dialect
import cn.song.mybatisplus.visualizer.sql.SqlGenerator

/**
 * LambdaQueryWrapper → SelectStatement 转换器（M1 核心，F-01）。
 *
 * 遍历 [WrapperChain.calls]，按方法名分派构建 SELECT 语句的各个部分。
 * 纯逻辑、无 PSI 依赖，可独立单测。
 *
 * @param table        实体表信息
 * @param columnPrefix 列引用表别名前缀（MPJ 联表场景传主表别名 "t"；单表查询为 null）
 *
 * 已知简化（后续里程碑补齐）：
 *  - `or()` 无参调用（切换连接符）暂不建模，M1 条件间为隐式 AND
 *  - `having` 仅支持单条件
 *  - 集合实参（`in(column, collection)`）由 psi 层展开为多值
 */
class QueryWrapperParser(
    private val table: TableInfo,
    private val columnPrefix: String? = null,
    /**
     * T-M23.5：方言（解析期 raw 拼接的保留字引用；默认读当前设置，测试环境兜底 MySQL）。
     * 子查询递归（[subQueryCondition]）沿用同一方言。
     */
    private val dialect: Dialect = currentDialect(),
    /**
     * D278 缺口 B：未知方法名的**共享收集器**。子查询解析（[subQueryCondition]）此前 `new` 了独立
     * 解析器实例，其未识别方法名与主实例互不相通 → 子查询里未建模的链方法既不报也不留痕。
     * 传入父实例的 sink 后，子查询收集到的名字直接落在父实例的清单里（`and`/`or` 的递归本来就
     * 是同一实例，这里补齐唯一丢失的一处）。
     *
     * null = 自有一份（顶层解析器的默认形态）。
     */
    private val unknownSink: MutableSet<String>? = null,
    /**
     * D291：子语句解析器**继承父家族的静默白名单**。
     *
     * 嵌套链（`union(w -> ...)` / `from(w -> ...)` / `selectSub(...)` 的 lambda 体）在 PSI 层
     * 恒为 [WrapperType.NESTED]，而白名单按家族分区——若按链类型判定，子查询里的 `selectAll`
     * 这类 MPJ 自有方法会被报成「无法解析」，把一条完全正常的查询变成面板红字。
     * 传父家族后，子解析与父解析用同一份白名单。
     *
     * null = 沿用链自身的 [WrapperChain.wrapperType]（顶层解析器的默认形态）。
     */
    private val silentFamily: WrapperType? = null,
) {

    /** 动态条件 toggle id 序号（M12，pre-order 递增，同一 parse 树内稳定）。 */
    private var toggleSeq = 0

    /** setEntity 展开序号（D255）：同一条链多次 setEntity 时用于区分参数键前缀。 */
    private var setEntitySeq = 0

    /**
     * D264 修5（L9/L16）：本次解析中**未识别**的链方法名（按出现顺序去重）。
     *
     * D299：元素粒度是**方法名 + 实参摘要**（[callSummaryLabel]，如 `eq(colA, 1)` /
     * `orderByStr(sortVar)` / `statusEq(1)`），不再是裸方法名。裸名粒度下同链两个 `eq`
     * 都失败只留一条 `eq`——用户改掉一处、红字消失，另一处仍丢却不再提示（「假消失」）。
     * 汇总成 `LinkedHashSet<String>` 后，**完全相同**（方法 + 实参原文）的失败仍只留一条，
     * 不会因细化粒度而刷屏。
     * 为什么要收：`parseInternal` 的巨型 `when` 只枚举官方方法名，未命中即静默丢弃——这是
     * 「条件少了一部分」的第二条独立路径（收集层之外）。用户自研 wrapper 的语义化链方法
     * （`statusEq` / `byKeyword`）与未来版本的 MP 新方法都会落在这里，**无日志、无标记**，
     * 用户看到的是「这条查询本来就没有这个过滤条件」。
     *
     * 本字段只解决**可见性**：不改变条件条数、不尝试展开方法体（无 PSI 上下文，且属跨方法
     * 展开范畴）。由 [cn.song.mybatisplus.visualizer.ui.SqlPreviewService] 渲染成面板红字，
     * 与既有 `unparsedSets` 同款口径。
     *
     * 成本：命中 `when` 的 else 分支时一次集合 add（`LinkedHashSet` 去重，约 O(1)），
     * **不额外遍历调用列表**，不触达索引。
     */
    val unknownMethods: List<String>
        get() = unknownMethodNames.toList()

    /**
     * D278 缺口 B：自有收集器（仅在未传入 [unknownSink] 时创建）。
     *
     * 注意 `unknownMethodNames` 的 `by lazy` 语义：**不能**无条件初始化，否则即使传了 sink 也会
     * 多建一个永不使用的集合（纯浪费）。
     */
    private val ownUnknownNames: LinkedHashSet<String> by lazy { LinkedHashSet() }

    /**
     * 实际使用的收集器：传了 sink 用 sink，否则用自有的。**`clear()` 只作用于自有集合**——
     * 共享 sink 属于父实例，子查询解析绝不能把父实例已收集的名字清掉（计划册 §二修 B
     * 点名的「最容易写错的地方」）。
     */
    private val unknownMethodNames: MutableSet<String>
        get() = unknownSink ?: ownUnknownNames

    /**
     * D264 修5：**已知的静默方法名**——它们不是条件方法、也不在本解析器产出 SQL 片段，
     * 静默忽略是既有且正确的语义。命中本集合的方法名不进 [unknownMethods]，
     * 否则用户会在面板上看到「无法解析 lambda / setTableName」这类噪音。
     *
     * D278 缺口 D：本集合**只放全族通用的名字**。上一版把 MPJ 专属方法（`fullJoin` / `union` /
     * `fill` / `from` / `around` / `lambdaJoin`）也放进同一个全局集合，导致这些方法落到非 MPJ 家族的
     * 转换器时（那里根本没有渲染实现）命中白名单 → 不报警，而 JOIN / UNION **真的从 SQL 里消失了**。
     * MPJ 专属名字按 [WrapperType] 分区，见 [mpjSilentNamesFor] 下各 `SILENT_*` 集合。
     *
     * 集合内容的来源：
     *  - MP 类型互转标记（`lambda` / `stringQuery`）——两个 converter 家族都会先剔除大部分；
     *  - 写族 set 方法（`set` / `setSql` / …）——SET 子句来源，非 WHERE 条件；
     *  - MPJ 逻辑删除控制（`disableLogicDel` 等六方法）——语义已知，由 SqlPreviewService 消费；
     *  - MP 纯开关（`checkSqlInjection` / `enableAutoMapping` / `disableAutoMapping`）——不产出 SQL 片段，
     *    任何家族都没有、也不需要渲染实现。
     *
     * 只有**业务语义未知**的名字（自研 wrapper 的 `statusEq` / `byKeyword`、未来 MP 新方法）
     * 才会漏到 [unknownMethods]。
     */
    private val SILENT_METHOD_NAMES_COMMON: Set<String> = setOf(
        // MP / MPJ 类型互转标记（两族都可能有）
        "lambda", "stringQuery",
        // MP 纯开关：`checkSqlInjection`（3.5.3.2+）是运行期的注入校验，`enableAutoMapping` /
        // `disableAutoMapping`（3.5.18+）只影响结果集自动映射。三个都不产出 SQL 片段，报出来是误报——
        // MP 依赖可解析的真实工程里，链上带它们时面板会出「有 N 个链方法无法静态解析」的红字，
        // 用户以为条件丢了，其实 SQL 一个字没少（2026-12-13 真实 PSI 复现）。
        "checkSqlInjection", "enableAutoMapping", "disableAutoMapping",
        // 写族 set 方法（SET 子句来源，非 WHERE 条件）
        "set", "setSql", "setIncrBy", "setDecrBy", "setIfExists", "setApply",
        "setUpdateEntity", "setUpdateEntityAndNull",
        // MPJ 逻辑删除控制（T-M20-05 官方六方法）：语义已知——决定 deleted 是否注入，
        // 由 SqlPreviewService.evaluateLogicDeleteState 消费。
        "disableLogicDel", "enableLogicDel", "disableSubLogicDel", "enableSubLogicDel",
        "logicDelToOn", "logicDelToWhere",
    )

    /**
     * D278 缺口 D：**MPJ lambda 族**（[WrapperType.MPJ_LAMBDA]）可静默的名字——
     * [MpjLambdaConverter] 逐项有处理：JOIN_METHODS / UNION_METHODS / SELECT_ALL /
     * SELECT_COLLECTION / SELECT_ASSOCIATION / selectAs* / selectSub / setAlias / from /
     * around / fill / setTableName / pageByMain。
     */
    private val SILENT_MPJ_LAMBDA: Set<String> = setOf(
        "lambdaJoin",
        "selectAll", "selectAs", "selectAsClass", "selectSub",
        "selectCollection", "selectAssociation", "selectFilter",
        "leftJoin", "innerJoin", "rightJoin", "fullJoin", "join", "on",
        "union", "unionAll", "fill", "setAlias", "setTableName", "pageByMain",
        "from", "around",
    )

    /**
     * D278 缺口 D：**MPJ 联表写族**（[WrapperType.UPDATE_JOIN] / [WrapperType.DELETE_JOIN]）可静默
     * 的名字——[MpjJoinSupport.parseJoin] 覆盖五个 join 名，[UpdateJoinConverter] 剔除 setAlias，
     * [DeleteJoinConverter] 额外剔除 delete/deleteAll。
     */
    private val SILENT_MPJ_JOIN_WRITE: Set<String> = setOf(
        "leftJoin", "innerJoin", "rightJoin", "fullJoin", "join", "on", "setAlias",
    )

    private val SILENT_MPJ_DELETE_JOIN: Set<String> = SILENT_MPJ_JOIN_WRITE + setOf("delete", "deleteAll")

    /**
     * D278 缺口 D：**字符串版 MPJ 查询**（[WrapperType.MPJ_QUERY]）可静默的名字。
     *
     * ⚠ 只放 [MpjQueryConverter] 真正剔除或渲染的五个：`select`（converter 收集）、
     * `selectIgnore`（converter 剔除）、`selectAll`（字符串版即「全列」，parser 落 else 正确）、
     * `leftJoin/innerJoin/rightJoin/fullJoin/join`（[MpjQueryConverter.JOIN_METHODS] 全集）。
     *
     * **D284 变更**：上一版这里只有三个 join 名，`fullJoin` / `join` 一律不静默——那是对的判据
     * （当时 converter 确实没有这两个实现），但代价是用户会看到红字而 SQL 里依然没有该 JOIN。
     * 现在 `MpjQueryConverter.parseJoin` 补全了 `fullJoin`（→ `JoinType.FULL`）与自定义关键字
     * `join`，白名单同步放行，红字随之消失。
     *
     * ⚠ **放行不等于「解析成功就不报」**：`parseJoin` 失败时由 converter 自己把
     * `leftJoin(address t1)` 这类带实参原文的名字塞进 `unknownMethods`（D285），走的是与
     * 本白名单**不同的通道**（converter 侧的失败留痕），不会因白名单放行而被吞掉。
     *
     * 其余名字（`union` / `unionAll` / `fill` / `from` / `around` / `on` / `lambdaJoin` /
     * `selectAs*` / `selectCollection` / `selectAssociation` / `selectFilter` / `selectSub` /
     * `setAlias` / `setTableName` / `pageByMain` / `deleteAll`）**仍然一律不静默**——该 converter
     * 没有这些渲染实现，静默等于「从 SQL 消失而不报警」。
     */
    private val SILENT_MPJ_QUERY: Set<String> = setOf(
        // D294：`selectAll` 已从本集合移除——它不是「无参全列」，而是 `selectAll(Class[, as])`
        // 按指定实体 + 别名前缀展开列（MPJ 源码实证）。此前放行 + converter 未实现 =
        // `selectAll(Address.class, "a")` 被静默渲染成主表全列。现在 [MpjQueryConverter]
        // 真有实现；解析不出实体的形态由 converter 自己留痕（与 join 失败同通道）。
        "select", "selectIgnore",
        "leftJoin", "innerJoin", "rightJoin", "fullJoin", "join",
    )

    /**
     * D278 缺口 D：**字符串版 MPJ lambda 查询**（[WrapperType.MPJ_LAMBDA_QUERY]）可静默的名字。
     *
     * [MpjLambdaQueryConverter] 剔除 `selectIgnore` / `selectAll` 后纯委托 [QueryWrapperParser]：
     * `select` 由 parser 原生分派。
     *
     * D294：`selectAll` 已从本集合移除——同 [SILENT_MPJ_QUERY] 的理由（MPJ 的 `selectAll(Class[, as])`
     * 是按指定实体展开列，不是无参全列）；[MpjLambdaQueryConverter] 现在真有实现。
     */
    private val SILENT_MPJ_LAMBDA_QUERY: Set<String> = setOf(
        "select", "selectIgnore",
    )

    /**
     * D278 缺口 D：按 [WrapperChain.wrapperType] 取该家族**真正有处理实现**的 MPJ 专属静默集合。
     *
     * 返回 `null` = 该家族不享受任何 MPJ 专属豁免。非 MPJ 家族收到 `leftJoin` / `union` 这类名字，
     * 说明写错了 wrapper 或本家族没实现——必须报出来。
     *
     * 分区粒度是**每个 WrapperType**，不是「Mpj 家族 / 非 Mpj 家族」两档：计划册原推荐的
     * `isMpjFamily` 家族级判定仍会把 `MPJQueryWrapper.fullJoin` 判为静默（因为 MPJ_QUERY 属
     * MPJ 家族，而白名单里含 fullJoin），修不掉缺口 D 的头号案例。
     */
    private fun mpjSilentNamesFor(wrapperType: WrapperType): Set<String>? = when (wrapperType) {
        WrapperType.MPJ_LAMBDA -> SILENT_MPJ_LAMBDA
        WrapperType.UPDATE_JOIN -> SILENT_MPJ_JOIN_WRITE
        WrapperType.DELETE_JOIN -> SILENT_MPJ_DELETE_JOIN
        WrapperType.MPJ_QUERY -> SILENT_MPJ_QUERY
        WrapperType.MPJ_LAMBDA_QUERY -> SILENT_MPJ_LAMBDA_QUERY
        // LAMBDA_QUERY / QUERY / LAMBDA_UPDATE / UPDATE / LAMBDA_DELETE / XBATIS / NESTED / …：
        // 没有任何 MPJ 专属豁免
        else -> null
    }

    /**
     * D264 修5 + D278 缺口 D + D291：方法名是否应当静默。
     *
     * 家族取 [silentFamily]（子语句解析传父家族）优先，否则取链自身的
     * [WrapperChain.wrapperType]。子语句的 lambda 链恒为 `NESTED`，按链类型判家族会把 MPJ
     * 自有方法（`selectAll` / `setAlias` 等）当成未知方法报到面板上。
     *
     * @param name  链方法名
     * @param chain 所属链（仅在 [silentFamily] 为空时用于判定家族）
     */
    private fun isSilentMethod(name: String, chain: WrapperChain): Boolean =
        name in SILENT_METHOD_NAMES_COMMON ||
            mpjSilentNamesFor(silentFamily ?: chain.wrapperType)?.contains(name) == true

    /**
     * 解析调用链为 SELECT 语句模型。
     *
     * @param chain PSI 解析产物
     * @return 可直接交给 SqlGenerator 的语句模型（未识别方法名随 [SelectStatement.unknownMethods] 带出）
     */
    fun parse(chain: WrapperChain): SelectStatement {
        toggleSeq = 0
        setEntitySeq = 0
        // D278 缺口 B：只清自有集合。传了 sink 的解析器（子查询）在本函数里从不清 sink——
        // 它复用父实例的收集器，而父实例可能在本次子查询解析之前就已收集了名字。
        if (unknownSink == null) ownUnknownNames.clear()
        return parseInternal(chain)
    }

    /** 递归解析体：顶层 parse 重置 toggleSeq，嵌套调用走本方法（id 延续同一序列）。 */
    private fun parseInternal(chain: WrapperChain): SelectStatement {
        val selectColumns = mutableListOf<ColumnRef>()
        val conditions = mutableListOf<Condition>()
        val groupBy = mutableListOf<ColumnRef>()
        var having: Condition? = null
        val orderBy = mutableListOf<OrderByItem>()
        var limit: LimitClause? = null
        var rawFirst: String? = null
        var rawFirstParams: List<String> = emptyList()
        var comment: String? = null
        var distinct = false
        var orPending = false

        for (rawCall in chain.calls) {
            // IfExists / IfNotEmpty 条件族（MPJ 官方 API）：eqIfExists/neIfExists/likeIfExists、
            // inIfNotEmpty/notInIfNotEmpty 等——「值存在才拼接」的运行时语义，静态渲染为普通条件
            // （T-M21-09：inIfNotEmpty/notInIfNotEmpty 与 IfExists 同法剥离后缀归一化）
            val effectiveCall = when {
                rawCall.methodName.endsWith("IfExists") ->
                    rawCall.copy(methodName = rawCall.methodName.removeSuffix("IfExists"))
                rawCall.methodName.endsWith("IfNotEmpty") ->
                    rawCall.copy(methodName = rawCall.methodName.removeSuffix("IfNotEmpty"))
                else -> rawCall
            }
            // 布尔条件重载（P02/M12）：eq(boolean, col, val) 首参为布尔标志 →
            // 剥离标志并固化为动态条件 toggle 元数据（不再丢弃 false 条件，改由生成层默认排除）
            val analysis = effectiveCall.analyzeFlag()
            val call = analysis?.call ?: effectiveCall
            if (call.args.isEmpty() && call.methodName in CONDITION_METHODS) continue

            when (call.methodName) {
                // ---------- SELECT 列 ----------
                "select" -> {
                    // T-M21-01：select(Class, Predicate)（MP 3.4.3.2+）→ 谓词过滤列；其余形态保持原列解析
                    val classRef = call.args.getOrNull(0) as? WrapperArg.EntityRefArg
                    val predicate = call.args.getOrNull(1) as? WrapperArg.PredicateArg
                    if (classRef != null && predicate != null) {
                        // D298：列集取**传入类**的列（官方 chooseSelect(entityClass) / ColumnCache.getListField）
                        selectColumns += selectColumnsByPredicate(predicate, classRef.tableInfo)
                    } else {
                        // T-UpdateSetSqlConcat：字符串表达式按片段解析（运行期段写 `?` 并带来源，
                        // 在 SELECT 列表渲染点按序登记；列引用（Lambda）不受影响）
                        //
                        // D304：`select()` 无实参是「不指定列」的合法全列语义（见 [noteIfEmpty] 的
                        // 禁入说明）；但有实参却「一个列都没还原」或「首参不是合法列」（类变量 /
                        // 数组变量 / 谓词位放错）就是这次 select 真的丢了，必须留痕，不能静默
                        // 产出伪列或空列集。
                        val produced = selectColumnArgs(call)
                        selectColumns += produced
                        if (call.args.isNotEmpty() &&
                            (produced.isEmpty() || selectArgAsColumn(call.args.first()) == null)
                        ) {
                            noteParseFailure(call)
                        }
                    }
                }
                // T-M21-01：selectFilter(Class, Predicate<SelectCache>)（MPJ）→ 按谓词白/黑名单过滤列
                // D298：列集取**首参类**的列（官方 `ColumnCache.getListField(entityClass)`）；
                // 首参解析不出（运行期变量传 Class）时留痕，不静默退回主表列。
                "selectFilter" -> {
                    val classRef = call.args.getOrNull(0) as? WrapperArg.EntityRefArg
                    val predicate = call.args.firstOrNull { it is WrapperArg.PredicateArg } as? WrapperArg.PredicateArg
                    if (classRef != null && predicate != null) {
                        selectColumns += selectColumnsByPredicate(predicate, classRef.tableInfo)
                    } else {
                        // 列集不可知：进面板警示（与 D278/D290 同池），不静默按主表列兜底
                        noteParseFailure(call)
                    }
                }
                // D286：聚合列的实参还原不出列时**整列消失**（SELECT 列表少一列），
                // 与原 SQL 的语义差是用户可见的（聚合值被换成别的列或全列），必须留痕。
                // MPJ 的 `selectMax(Column)` 系列没有「空实参 = 全列」这类合法空语义——
                // 它总是往 selectColumns 里加一条，加不进去就是丢。
                "selectMax" -> selectColumns += parseAggregate(call, "MAX").also { noteIfEmpty(call, it) }
                "selectSum" -> selectColumns += parseAggregate(call, "SUM").also { noteIfEmpty(call, it) }
                "selectMin" -> selectColumns += parseAggregate(call, "MIN").also { noteIfEmpty(call, it) }
                "selectAvg" -> selectColumns += parseAggregate(call, "AVG").also { noteIfEmpty(call, it) }
                "selectLen" -> selectColumns += parseAggregate(call, "LENGTH").also { noteIfEmpty(call, it) }
                "selectCount" -> selectColumns += parseAggregate(call, "COUNT").also { noteIfEmpty(call, it) }
                // D286：selectFunc 的每条早退路径（第二参不是 func lambda / 枚举映射表外 /
                // 枚举形态缺列 / 首参不是 SQL 模板 / 模板 %s 数多于 accept 列数）都是**这一列丢了**。
                // 自定义 `BaseFuncEnum` 实现同样落在这里——那是合法 MPJ 用法，但静态还原不了，
                // 预览里那一列确实不存在；留痕让用户知道「少了什么」而不是以为写漏了。
                "selectFunc" -> selectColumns += parseSelectFunc(call).also { noteIfEmpty(call, it) }
                "distinct" -> distinct = true

                // ---------- 二元比较 ----------
                "eq" -> orPending = addConditionFlagged(conditions, simple(call, "=").flagged(analysis), orPending)
                // eqOrIsNull（MP 3.5.17 官方 API，T-M20-09）：值静态求值为 null → IS NULL，否则 = 值
                "eqOrIsNull" -> orPending = addConditionFlagged(conditions, eqOrIsNull(call).flagged(analysis), orPending)
                // ne 渲染 <>（M38.2 语义对照矩阵实证：MP SqlKeyword.NE = "<>"，原 "!=" 与 MP 不一致）
                "ne" -> orPending = addConditionFlagged(conditions, simple(call, "<>").flagged(analysis), orPending)
                "gt" -> orPending = addConditionFlagged(conditions, simple(call, ">").flagged(analysis), orPending)
                "ge" -> orPending = addConditionFlagged(conditions, simple(call, ">=").flagged(analysis), orPending)
                "lt" -> orPending = addConditionFlagged(conditions, simple(call, "<").flagged(analysis), orPending)
                "le" -> orPending = addConditionFlagged(conditions, simple(call, "<=").flagged(analysis), orPending)
                // 比较 SQL 片段（eqSql/gtSql/geSql/ltSql/leSql，3.4.3.2+/3.5.6，官方 API）：`col op (sql)`
                "eqSql" -> orPending = addConditionFlagged(conditions, compareSql(call, "=").flagged(analysis), orPending)
                "gtSql" -> orPending = addConditionFlagged(conditions, compareSql(call, ">").flagged(analysis), orPending)
                "geSql" -> orPending = addConditionFlagged(conditions, compareSql(call, ">=").flagged(analysis), orPending)
                "ltSql" -> orPending = addConditionFlagged(conditions, compareSql(call, "<").flagged(analysis), orPending)
                "leSql" -> orPending = addConditionFlagged(conditions, compareSql(call, "<=").flagged(analysis), orPending)
                // T-M21-04：allEq（MP 官方 API，6 重载）——Map 键值对展开为多条 `col = ?` AND 连接
                "allEq" -> orPending = addConditionFlagged(conditions, parseAllEq(call).flagged(analysis), orPending)
                // T-M21-05：setEntity(entity)（MP 官方 API）——实体全部列 `col = ?`（静态近似）
                "setEntity" -> {
                    val expanded = parseSetEntity(call)
                    // D292 A 档：实体表无列 → 一条都展开不出，条件（在写族上等于 WHERE）整条消失。
                    // 不留痕的话用户只看到 BlockAttack「无 WHERE」，会误以为是自己没写条件。
                    if (expanded.isEmpty()) noteDroppedCondition(call)
                    expanded.forEach { cond ->
                        orPending = addConditionFlagged(conditions, cond.flagged(analysis), orPending)
                    }
                }

                // ---------- 模糊 ----------
                "like" -> orPending = addConditionFlagged(conditions, like(call, negated = false, LikePosition.ANYWHERE).flagged(analysis), orPending)
                "notLike" -> orPending = addConditionFlagged(conditions, like(call, negated = true, LikePosition.ANYWHERE).flagged(analysis), orPending)
                "likeLeft" -> orPending = addConditionFlagged(conditions, like(call, negated = false, LikePosition.LEFT).flagged(analysis), orPending)
                "likeRight" -> orPending = addConditionFlagged(conditions, like(call, negated = false, LikePosition.RIGHT).flagged(analysis), orPending)
                "notLikeLeft" -> orPending = addConditionFlagged(conditions, like(call, negated = true, LikePosition.LEFT).flagged(analysis), orPending)
                "notLikeRight" -> orPending = addConditionFlagged(conditions, like(call, negated = true, LikePosition.RIGHT).flagged(analysis), orPending)

                // ---------- 范围 ----------
                "in" -> orPending = addConditionFlagged(conditions, inList(call, negated = false).flagged(analysis), orPending)
                "notIn" -> orPending = addConditionFlagged(conditions, inList(call, negated = true).flagged(analysis), orPending)
                "between" -> orPending = addConditionFlagged(conditions, between(call, negated = false).flagged(analysis), orPending)
                "notBetween" -> orPending = addConditionFlagged(conditions, between(call, negated = true).flagged(analysis), orPending)
                "inSql" -> orPending = addConditionFlagged(conditions, inSql(call, negated = false).flagged(analysis), orPending)
                "notInSql" -> orPending = addConditionFlagged(conditions, inSql(call, negated = true).flagged(analysis), orPending)

                // ---------- 空值 ----------
                "isNull" -> orPending = addConditionFlagged(conditions, unary(call, "IS NULL").flagged(analysis), orPending)
                "isNotNull" -> orPending = addConditionFlagged(conditions, unary(call, "IS NOT NULL").flagged(analysis), orPending)

                // ---------- 自定义片段 ----------
                // M19.6：applyFunc/exists/notExists 同样挂复选框（无布尔重载时 flagSource 为 null）；
                // apply 的布尔前缀与 toggle 由 parseApply 自含（parseRawTemplate），此处不加 flagged 避免覆盖
                //
                // D292 A 档（最严重一族）：`apply(sqlVar)` / `exists(cond, sqlVar)` 这类**纯运行期片段**
                // 在 [parseRawTemplate] 的 `asSqlFragment() ?: return null` 处整条消失。apply 常用于
                // `1 = 0` 短路、数据权限、复杂 AND 块——丢了它，SQL 仍然合法、只是**越权多读到数据**，
                // 是所有静默丢弃里最难自查的一种。`apply("")` 例外：它返回 `Condition.Raw("")`（非 null），
                // 由生成层空串剔除 → 合法空语义，不留痕。
                "apply" -> {
                    val cond = parseApply(call)
                    if (cond == null) noteDroppedCondition(call)
                    orPending = addConditionFlagged(conditions, cond, orPending)
                }
                "applyFunc" -> {
                    val cond = parseApplyFunc(call).flagged(analysis)
                    if (cond == null) noteDroppedCondition(call)
                    orPending = addConditionFlagged(conditions, cond, orPending)
                }
                "exists" -> {
                    val cond = parseExists(call, negated = false).flagged(analysis)
                    if (cond == null) noteDroppedCondition(call)
                    orPending = addConditionFlagged(conditions, cond, orPending)
                }
                "notExists" -> {
                    val cond = parseExists(call, negated = true).flagged(analysis)
                    if (cond == null) noteDroppedCondition(call)
                    orPending = addConditionFlagged(conditions, cond, orPending)
                }

                // ---------- 结构 ----------
                // D286：GROUP BY 是**整条子句**——一个列都解析不出来时 GROUP BY 从 SQL 里消失，
                // 而 SELECT 里的聚合列仍在，语义从「按 X 分组」变成「全表聚合」。这是静默丢内容，
                // 必须留痕。`groupBy()` 无实参在 MP 里也不产生子句（`appendSqlSegments(GROUP_BY, ...)`
                // 拿到空串会产出一条空的 group-by 段），同样归入「解析不出」，与 groupByStr 口径一致。
                //
                // D296：`groupByStr` 的官方签名是 `(boolean condition, List<String> columns)` 与
                // `(List<String> columns)` 两个重载——列名走 **List 实参**（真实源码唯一写法
                // `groupByStr(List.of("t.a", "t.b"))`），不是多字面量实参。集合实参已由
                // [cn.song.mybatisplus.visualizer.psi.ArgResolver] 展开成多个字面量，这里只需剥
                // condition 前缀：`false` = MPJ `maybeDo(false, ...)` 的**合法空语义**（整条不产出、
                // 不留痕），`true`/无前缀 = 正常产出。
                "groupBy" -> groupBy += columnArgs(call).also { noteIfEmpty(call, it) }
                "groupByStr" -> // `fixedAsc = true` 在这里只表示「本方法没有 isAsc 位、不要消费第二个布尔」
                strFamilyCall(call, fixedAsc = true)?.let { parsed ->
                    groupBy += columnArgs(parsed.call).also { noteIfEmpty(call, it) }
                }
                "having" -> having = parseHaving(call) ?: run {
                    // D278 缺口 E：**识别但解析失败**要留痕。null 在此分支只有一种含义——
                    // 实参既不是可透传的非空字符串片段、也不是 NestedArg（或嵌套条件全空），
                    // 即这条 HAVING 无法静态还原，不报就等于「HAVING 消失」。空字符串同理。
                    noteParseFailure(call)
                    null
                }
                // D286：排序项零产出 = 排序整条丢（`ORDER BY` 从 SQL 里消失）。注意
                // `orderItems` 有**两条返回路径**（MPJ 别名形态 `orderByAsc("alias", col)` 早退、
                // 普通形态走 columnArgs），两条都可能返回空，故判定放在**返回值**上而不是入参上。
                "orderByAsc" -> orderBy += orderItems(call, asc = true).also { noteIfEmpty(call, it) }
                "orderByDesc" -> orderBy += orderItems(call, asc = false).also { noteIfEmpty(call, it) }
                // MPJ Str 族（D296）：`orderByStr` / `orderByAscStr` / `orderByDescStr` 三者的实参
                // 形态同源——`orderByStr(condition, isAsc, List)`（官方无 3 参以下默认重载）与
                // `orderByAscStr|orderByDescStr(condition, List)`（升降序由方法名固定）。集合实参
                // 同样已展开成多个字面量，[strFamilyCall] 统一剥前缀并给出方向。
                "orderByStr" -> strFamilyCall(call, fixedAsc = null)?.let { parsed ->
                    val items = columnArgs(parsed.call).map { OrderByItem(it, parsed.asc) }
                    orderBy += items
                    // D278 缺口 E：**一个 OrderByItem 都没解析出来**说明实参不是可用列
                    // （既非 ColumnArg 也非字符串字面量）——识别了却零产出，必须留痕。
                    if (items.isEmpty() && call.args.isNotEmpty()) noteParseFailure(call)
                }
                "orderByAscStr" -> strFamilyCall(call, fixedAsc = true)?.let { parsed ->
                    orderBy += columnArgs(parsed.call).map { OrderByItem(it, parsed.asc) }.also { noteIfEmpty(call, it) }
                }
                "orderByDescStr" -> strFamilyCall(call, fixedAsc = false)?.let { parsed ->
                    orderBy += columnArgs(parsed.call).map { OrderByItem(it, parsed.asc) }.also { noteIfEmpty(call, it) }
                }
                // orderBy(condition?, isAsc, R...)：condition 布尔前缀（orderBy 不在 CONDITION_METHODS，手动剥离）
                // + isAsc 布尔字面量（true=ASC，false=DESC）。判据走 [booleanFlag]（D296 判据同源）。
                "orderBy" -> {
                    var orderArgs = call.args
                    if (orderArgs.size >= 3 && orderArgs.getOrNull(0).booleanFlag() != null) {
                        orderArgs = orderArgs.drop(1)
                    }
                    val asc = orderArgs.getOrNull(0).booleanFlag()
                    val columns = if (asc != null) call.copy(args = orderArgs.drop(1)) else call.copy(args = orderArgs)
                    // D286：同 orderByAsc/Desc——零产出即排序整条丢
                    orderBy += orderItems(columns, asc ?: true).also {
                        noteIfEmpty(call, it)
                    }
                }
                "last" -> limit = parseLimit(call) ?: run {
                    // D278 缺口 E：`last` 的 null 有两层含义，**只有一层该留痕**：
                    //  ① 片段前缀是 `limit`（MP 的 LIMIT 语义位），但形态解析不出来（`limit abc`）——
                    //     MP 会把它原样拼进 SQL 末尾；本插件不产出 LIMIT 是既有的安全口径
                    //     （`EdgeCaseTest.last非法片段_安全忽略`），**不留痕**（留痕会变成噪音红字）；
                    //  ② 片段根本不是 LIMIT 形态（`last("AND flag = 1")`）——这是 MP 的「原生尾缀透传」
                    //     语义，SELECT 链上无从渲染 → 该尾缀真的丢了，必须留痕。
                    // 注意写族（LambdaUpdate/UpdateJoin）把非 limit 的 last 渲染进 rawTail，**不走这里**。
                    if (!isLimitPrefixed(call)) noteParseFailure(call)
                    null
                }
                // first / comment（官方 API，M15 增补）：SQL 最前片段与注释原样透传
                // T-UpdateSetSqlConcat：片段位取 asSqlFragment；first 的来源随片段登记（SELECT 之前渲染）
                // ——comment 的 `?` 落在 `/* ... */` 注释里，placeholderPositions 不计，故无来源
                //
                // D293：原写法是 `?.let { ... }` / `?.text`——`asSqlFragment()` 返回 null 时
                // （实参是纯运行期片段：`SqlValue.Placeholder` 且 `fragment == null`）**整条静默丢失**，
                // 且因为分支被命中了，也不会进 `unknownMethods`。这不是「返回空集合」（D286 的形态），
                // 是「连赋值都没发生」，靠 KDoc 说明兜不住，必须显式处理。
                // `first` 丢了 = SQL 最前片段（hint / 分页前缀）消失，后果明确 → 留痕；
                // `comment` 丢了只是注释没了，留痕会变成噪音红字 → 结构显式化但**不留痕**。
                "first" -> {
                    val fragment = call.args.firstOrNull().asSqlFragment()
                    if (fragment == null) {
                        noteParseFailure(call)
                    } else {
                        rawFirst = fragment.text
                        rawFirstParams = fragment.params
                    }
                }
                "comment" -> comment = call.args.firstOrNull().asSqlFragment()?.text

                // ---------- 逻辑分组 ----------
                // 无参 or()（P14）：与前一条件组成 OR 分组（分隔符）；有参 and/or → 嵌套 lambda 分组
                // T-M29-01：分组方法布尔条件重载（`and(condition, w -> ...)`）——剥离标志、
                // 组挂动态条件开关（此前首参布尔被当 NestedArg 取 → 整组静默丢弃）
                "or" -> if (call.args.isEmpty()) {
                    orPending = true
                } else {
                    // M38.2：or(Consumer) = 外层 OR 连接 + 组内恒 AND（MP 语义）。强制 orPending
                    // 让组与前一条件组成 OR 分组（addCondition 的 OR 语义），无前条件时组直接落位。
                    // 原实现把 OR 用作组内连接词 → or(w -> w.eq(2).eq(3)) 错渲染为 `AND (2 OR 3)`（内外颠倒）。
                    val group = parseGroupFlagged(call)
                    if (group != null) {
                        orPending = addConditionFlagged(conditions, group, true)
                    }
                }
                "and" -> orPending = addConditionFlagged(conditions, parseGroupFlagged(call), orPending)
                // nested(consumer)：独立括号块（官方 API，语义与 and 等价——隐式 AND 连接）
                "nested" -> orPending = addConditionFlagged(conditions, parseGroupFlagged(call), orPending)
                // not(consumer)：NOT (条件)（官方 API）
                "not" -> orPending = addConditionFlagged(conditions, parseNotFlagged(call), orPending)
                // func(consumer)：条件分支动态构建（官方 API）——consumer 内条件按 AND 直接展开，不产生括号组；
                // func(condition, consumer) 布尔重载（T-M29-01）→ 子条件包成 AND 组挂开关（默认勾选按标志）
                "func" -> {
                    val analysis = stripGroupFlag(call)
                    val effective = analysis?.call ?: call
                    val nested = effective.args.firstOrNull() as? WrapperArg.NestedArg
                    if (nested != null) {
                        val children = parseInternal(nested.chain).conditions
                        if (analysis != null) {
                            if (children.isNotEmpty()) {
                                orPending = addConditionFlagged(
                                    conditions,
                                    Condition.Group(Connector.AND, children).flagged(analysis),
                                    orPending,
                                )
                            } else if (nested.chain.calls.isNotEmpty()) {
                                // D292 A 档：带布尔重载的 func 体内有调用但全失败 → 整组消失
                                noteDroppedCondition(call)
                            }
                        } else {
                            // D292 A 档：无布尔重载的 func 体内条件按 AND 直接展开（不产生组）。
                            // 体内有调用但全失败 → 那些条件真的从 WHERE 消失了，必须留痕；
                            // 体内零调用（`func(w -> {})`）是合法空语义，不留痕。
                            if (children.isEmpty() && nested.chain.calls.isNotEmpty()) {
                                noteDroppedCondition(call)
                            }
                            conditions += children
                        }
                    } else {
                        // D292 A 档：func 首参不是 lambda（形态还原不出）→ 整组消失
                        noteDroppedCondition(call)
                    }
                }

                // D264 修5（L9/L16）：未识别的方法名**留痕**而不是静默丢弃——
                // 只加可见性、不改条件条数（既有契约 `QueryWrapperParserTest.未知方法_安全忽略` 保持）。
                // 知识边界：不在这里展开自定义方法体（无 PSI 上下文，且属跨方法展开范畴）。
                // D278 缺口 D：静默判定按 chain.wrapperType 分区——MPJ 专属名字只在**本家族真有
                // 渲染实现**时才静默，否则报出来（字符串版 fullJoin 就是被白名单吞掉的头号案例）。
                else -> {
                    // D299：同一池内不留第二套口径——未识别方法名也带实参摘要
                    // （`statusEq(1)` / `statusEq(2)` 是两处不同的丢失，不能按方法名合并成一条）。
                    // 静默判定仍按**方法名**走白名单（白名单语义按名字定义）。
                    if (!isSilentMethod(call.methodName, chain)) unknownMethodNames += callSummaryLabel(call)
                }
            }
        }

        return SelectStatement(
            table = table,
            selectColumns = selectColumns,
            distinct = distinct,
            conditions = conditions,
            groupBy = groupBy,
            having = having,
            orderBy = orderBy,
            limit = limit,
            rawFirst = rawFirst,
            rawFirstParams = rawFirstParams,
            comment = comment,
            unknownMethods = unknownMethodNames.toList(),
        )
    }

    /**
     * 解析聚合列（selectCount/selectSum/selectMin/selectMax/selectAvg/selectLen，官方 API）：
     * `selectCount(Entity::getX, VO::getY)` → `COUNT(列) [AS 别名]`；selectLen → `LENGTH(列)`。
     *
     * 第一参为列（带主表前缀）；第二参为 [WrapperArg.AliasArg]（VO 属性名，保留驼峰）或字符串别名。
     */
    private fun parseAggregate(call: WrapperCall, function: String): List<ColumnRef> {
        val column = columnArgs(call).firstOrNull() ?: return emptyList()
        val alias = when (val arg = call.args.getOrNull(1)) {
            is WrapperArg.AliasArg -> arg.propertyName
            is WrapperArg.ValueArg -> (arg.value as? SqlValue.Literal)?.unquoted
            else -> null
        }
        return listOf(if (alias != null) column.copy(function = function, alias = alias) else column.copy(function = function))
    }

    /**
     * 解析 selectFunc(模板, func -> func.accept(列).values(值), 别名) → 完整聚合列（清单 P09）。
     *
     * 模板规则（对齐 MPJ）：
     *  - `%s`：列占位符，按 [WrapperArg.FuncArg.columns] 顺序替换（列带主表别名前缀）
     *  - `{0}`/`{1}`：绑定参数占位符，按 [WrapperArg.FuncArg.values] 顺序替换（字面量原样、运行时值渲染为 `?`）
     *
     * T-M21-06：枚举形态 `selectFunc(DefaultFuncEnum.SUM, col, alias)` 与 String 模板形态并存——
     * 第一参为枚举引用占位（source 形如 "DefaultFuncEnum.SUM" / "SUM"）→ 映射内置函数模板，
     * 列取 [WrapperArg.FuncArg.columns] 第一列（带主表别名）、别名取第三参（AliasArg/ValueArg）。
     */
    private fun parseSelectFunc(call: WrapperCall): List<ColumnRef> {
        val first = call.args.getOrNull(0).asValue()
        val func = call.args.getOrNull(1) as? WrapperArg.FuncArg ?: return emptyList()
        val alias = when (val arg = call.args.getOrNull(2)) {
            is WrapperArg.AliasArg -> arg.propertyName
            is WrapperArg.ValueArg -> (arg.value as? SqlValue.Literal)?.unquoted
            else -> null
        }
        // 枚举形态（T-M21-06）：`SUM(t.col) [AS alias]`
        if (first is SqlValue.Placeholder) {
            val fn = enumFunctionOf(first.source) ?: return emptyList()
            val column = func.columns.firstOrNull() ?: return emptyList()
            val qualified = columnPrefix?.let { column.withTableAlias(it) }?.qualifiedName(dialect) ?: column.qualifiedName(dialect)
            val expr = "$fn($qualified)"
            return listOf(ColumnRef(columnName = expr, rawExpr = expr, alias = alias))
        }
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（模板含运行期段时静态段保留、运行期段写 `?`）
        val template = call.args.getOrNull(0).asSqlFragment()?.text ?: return emptyList()

        var expr = template
        // %s 列占位替换（逐列、带主表别名前缀）；T-M23.5 列名按方言引用
        for (col in func.columns) {
            if (!expr.contains("%s")) break
            expr = expr.replaceFirst("%s", columnPrefix?.let { col.withTableAlias(it) }?.qualifiedName(dialect) ?: col.qualifiedName(dialect))
        }
        // {0}/{1} 绑定参数替换
        for ((index, value) in func.values.withIndex()) {
            expr = expr.replace("{$index}", renderFuncValue(value))
        }
        if (expr.contains("%s")) return emptyList() // 列数不足，无法完整渲染
        return listOf(ColumnRef(columnName = expr, rawExpr = expr, alias = alias))
    }

    /**
     * T-M21-06：MPJ 内置函数枚举名 → SQL 函数名映射（未知枚举返回 null，调用方忽略不崩溃）。
     * 枚举引用占位 source 形如 `DefaultFuncEnum.SUM` / `SUM`（取点号后末段、大写归一）。
     */
    private fun enumFunctionOf(source: String): String? {
        val enumName = source.substringAfterLast('.').trim().uppercase()
        return when (enumName) {
            "SUM" -> "SUM"
            "COUNT" -> "COUNT"
            "MAX" -> "MAX"
            "MIN" -> "MIN"
            "AVG" -> "AVG"
            "LEN" -> "LENGTH"
            "CONCAT" -> "CONCAT"
            else -> null
        }
    }

    /** selectFunc 绑定参数渲染：字面量原样（raw），运行时值渲染为 `?`。 */
    private fun renderFuncValue(value: SqlValue): String = when (value) {
        is SqlValue.Literal -> value.raw
        is SqlValue.Placeholder -> "?"
    }

    // ------------------------------------------------------------------
    // 各操作解析
    // ------------------------------------------------------------------

    /** 二元比较：`column op value`；列对列（MPJ 子查询内 `eq(子表列, 主表列)`）与子查询形态。 */
    private fun simple(call: WrapperCall, op: String): Condition? {
        // D292 A 档：首参不是列（运行期表达式 / 非列实参）→ 条件整条消失，必须留痕
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        // 子查询条件：eq(col, SubEntity.class, w -> w.select(...).eq(...)) → col = (SELECT ...)
        if (call.args.size >= 3 && call.args.getOrNull(2) is WrapperArg.NestedArg) {
            return subQueryCondition(call, op)
        }
        // 列对列比较（MPJ 官方）：eq(子表列, 主表列) → 列 = 列
        val right = call.args.getOrNull(1)
        if (right is WrapperArg.ColumnArg) {
            return Condition.ColumnComparison(left = column, right = right.column)
        }
        // D292 A 档：右值不是值（且不是列）→ 渲染不出 `col op ?`，条件整条消失
        val value = argAsValue(call.args.getOrNull(1)) ?: return noteAndNull(call)
        return Condition.Simple(column, op, value)
    }

    /**
     * eqOrIsNull（MP 3.5.17 官方 API，T-M20-09）：`eqOrIsNull(col, val)` → 值实参静态求值为 null 时
     * 生成 `col IS NULL`，否则 `col = 值`（与 eq 同语义）；布尔重载（condition 首参）由 analyzeFlag 剥离。
     *
     * null 判定：psi 层 Java `null` 字面量经 ExpressionEvaluator 求值为 [SqlValue.Literal]（raw/unquoted
     * 均为 `NULL`，无引号）——与字符串 `"NULL"`（raw 为带引号的 `'NULL'`）通过 raw 区分。
     * 占位符（运行时值）恒走 `= ?`（运行时才能确定是否 null）。
     */
    private fun eqOrIsNull(call: WrapperCall): Condition? {
        // D292 A 档：列或值还原不出 → 条件整条消失（同 simple）
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        val value = argAsValue(call.args.getOrNull(1)) ?: return noteAndNull(call)
        return if (value is SqlValue.Literal && value.raw == "NULL") {
            Condition.Unary(column, "IS NULL")
        } else {
            Condition.Simple(column, "=", value)
        }
    }

    /**
     * allEq（T-M21-04，MP 官方 API）：`allEq(Map)` / `allEq(Map, null2IsNull)` /
     * `allEq(boolean, Map)` / `allEq(boolean, Map, null2IsNull)` / `allEq(Map, BiPredicate)` /
     * `allEq(boolean, Map, BiPredicate, null2IsNull)` —— Map 键值对展开为多条 `col = ?` AND 连接；
     * null2IsNull=true 且值静态判 null（[SqlValue.Literal] raw == "NULL"）→ `col IS NULL`。
     *
     * Map 变量（[WrapperArg.MapArg.entries] 为空，运行时条目不可知）→ 可读占位条件。
     * 布尔条件前缀（condition 首参）由 [analyzeFlag] 剥离；null2IsNull 由 psi 层解析进 [WrapperArg.MapArg]。
     */
    private fun parseAllEq(call: WrapperCall): Condition? {
        // D292 A 档：实参里没有 MapArg（Map 不可还原）→ 展开不出任何 `col = ?`，条件整条消失
        val mapArg = call.args.firstOrNull { it is WrapperArg.MapArg } as? WrapperArg.MapArg
            ?: return noteAndNull(call)
        if (mapArg.entries.isEmpty()) {
            // 变量 Map：运行时键值对不可静态展开，渲染可读占位（近似语义）
            return Condition.Raw("<Map 等值条件: col = ? AND col = ? ...>")
        }
        val children = mapArg.entries.mapNotNull { (column, value) ->
            val qualified = columnPrefix?.let { column.withTableAlias(it) } ?: column
            if (mapArg.null2IsNull && value is SqlValue.Literal && value.raw == "NULL") {
                Condition.Unary(qualified, "IS NULL")
            } else {
                Condition.Simple(qualified, "=", value)
            }
        }
        // D292 A 档：MapArg 在但一条都展开不出 → 条件消失（entries 非空时 mapNotNull 不会丢，
        // 此分支是防御性口径，与入参不可还原同档）
        if (children.isEmpty()) return noteAndNull(call)
        return Condition.Group(Connector.AND, children)
    }

    /**
     * setEntity（T-M21-05，MP 官方 API）：`setEntity(entity)` → 实体**非 null 字段**追加 where 等值条件。
     *
     * 静态近似：运行时实体字段值不可知（实参变量忽略具体值），实体全部列展开为 `col = ?`
     * （列带主表别名前缀，与条件渲染一致；注释标注近似，运行时仅非 null 字段生效）。
     *
     * D255：每列的占位符必须带**唯一参数键**（`query.id`、`query.password`…），不能共用匿名 `"?"`。
     * 预览参数面板按 source 建输入框、按 source 取值回填——共用 `"?"` 会让 15 个输入框读写同一个
     * `paramValues` 键：改一个框全列跟着变，清除只写回第一个框。前缀取实参表达式（`setEntity(query)`
     * → `query`），不可命名时回退 `entity`；同一条链多次 setEntity 用序号区分。
     */
    private fun parseSetEntity(call: WrapperCall): List<Condition> {
        val prefix = ParamSourceNaming.uniquePrefix(
            ParamSourceNaming.prefixOf(call.args),
            ++setEntitySeq,
        )
        return table.columns.map { col ->
            val column = ColumnRef(columnName = col.columnName)
            val qualified = columnPrefix?.let { column.withTableAlias(it) } ?: column
            Condition.Simple(qualified, "=", SqlValue.Placeholder(ParamSourceNaming.source(prefix, col.columnName)))
        }
    }

    /**
     * 子查询条件（官方 sub-query API，1.5.2+）：`eq(col, SubEntity.class, w -> w.select(...).between(...))`
     * → `col op (SELECT ... FROM sub_entity WHERE ...)`。子查询用**独立解析器**（不继承主表别名前缀），
     * 渲染为单行（compact）嵌入条件。
     */
    private fun subQueryCondition(call: WrapperCall, op: String): Condition? {
        val column = argAsColumn(call.args.firstOrNull()) ?: return null
        val subTable = (call.args.getOrNull(1) as? WrapperArg.EntityRefArg)?.tableInfo ?: return null
        val nested = call.args.getOrNull(2) as? WrapperArg.NestedArg ?: return null
        // D278 缺口 B：子查询沿用**父实例的未识别方法收集器**——子查询里未建模的链方法
        // （`w.eq(...).byKeyword(...)`）从此与主链一起进 unknownMethods，不再既不报也不留痕。
        // D291：同时继承父家族的静默白名单（嵌套链在 PSI 层恒为 NESTED，按链类型判家族会误报
        // `selectAll` 这类 MPJ 自有方法）。
        val subStatement = QueryWrapperParser(
            subTable,
            dialect = dialect,
            unknownSink = unknownMethodNames,
            silentFamily = silentFamily,
        ).parse(nested.chain)
        // D291：子语句的占位符来源随条件一起带出——`Condition.Raw` 的渲染点按 `params` 顺序登记
        // 进参数表，不收集会让子查询里的 `?` 与参数表整体错位（面板把子查询占位符当成后续条件的参数）。
        val generated = SqlGenerator.generateWithParams(subStatement, compact = true)
        return Condition.Raw(
            "${column.qualifiedName(dialect)} $op (${generated.sql})",
            params = generated.unresolvedParams,
        )
    }

    /** LIKE 条件。 */
    private fun like(call: WrapperCall, negated: Boolean, position: LikePosition): Condition? {
        // D292 A 档：列或值还原不出 → `col LIKE ?` 渲染不出来，条件整条消失
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        val value = argAsValue(call.args.getOrNull(1)) ?: return noteAndNull(call)
        return Condition.Like(column, negated, value, position)
    }

    /** IN 列表条件：`column IN (v1, v2, ...)`；子查询形态 `column IN (SELECT ...)`（官方 sub-query API）。 */
    private fun inList(call: WrapperCall, negated: Boolean): Condition? {
        // D292 A 档：列还原不出 → `col IN (...)` 渲染不出来，条件整条消失
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        // 子查询形态：in(col, SubEntity.class, w -> ...) → col IN (子查询)
        if (call.args.size >= 3 && call.args.getOrNull(2) is WrapperArg.NestedArg) {
            return subQueryCondition(call, if (negated) "NOT IN" else "IN")
        }
        val values = call.args.drop(1).mapNotNull { argAsValue(it) }
        // D331-D2（FR-0051）：空集合字面量展开成**零个值** → 条件省略 + 留痕。
        //
        // 原契约（D292 V10 实测钉住）：真实源码 `in(col, List.of())` 在 psi 层是
        // `ValueArg(Placeholder("List.of()"))`（非空），本行「仅手工夹具可达」，故保持
        // 静默 `return null`、不加留痕——那时静默是安全的，因为真实源码走不到这里。
        //
        // 新契约（D331-D1 翻转 psi 层展开后）：`List.of()` / `Arrays.asList()` 展开成零个实参，
        // 本行成为**真实源码可达**路径。此时再静默省略，用户看到的是「我明明写了 in(...)，
        // 条件却凭空消失」——与 FR-0051 的诉求（条件不能没有）冲突。故改为 [noteAndNull]：
        // 条件仍然省略（MP 的 `inExpression` 对空集合产 `IN ()`，多数方言语法错，省略更接近
        // 安全口径），但必须走既有 `unknownMethods` 红字通道留痕，不许静默。
        if (values.isEmpty()) return noteAndNull(call)
        return Condition.In(column, negated, values)
    }

    /** BETWEEN 条件。 */
    private fun between(call: WrapperCall, negated: Boolean): Condition? {
        // D292 A 档：列或任一端点还原不出 → `col BETWEEN ? AND ?` 渲染不出来，条件整条消失
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        val lo = argAsValue(call.args.getOrNull(1)) ?: return noteAndNull(call)
        val hi = argAsValue(call.args.getOrNull(2)) ?: return noteAndNull(call)
        return Condition.Between(column, negated, lo, hi)
    }

    /** IN SQL 片段条件（inSql / notInSql，官方 API）：`column IN (sql 片段)`（支持子查询）。 */
    private fun inSql(call: WrapperCall, negated: Boolean): Condition? {
        // D292 A 档：列或片段还原不出 → 整条 `IN (子查询)` 消失（命中集从「子集」变「全表」）
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（`"SELECT id FROM t WHERE x = " + x` → `... x = ?`）
        val frag = call.args.getOrNull(1).asSqlFragment() ?: return noteAndNull(call)
        val op = if (negated) "NOT IN" else "IN"
        return Condition.Raw("${column.qualifiedName(dialect)} $op (${frag.text})", params = frag.params)
    }

    /** 比较 SQL 片段条件（eqSql/gtSql/geSql/ltSql/leSql，官方 API）：`column op (sql 片段)`。 */
    private fun compareSql(call: WrapperCall, op: String): Condition? {
        // D292 A 档：列或片段还原不出 → `col op (子查询)` 整条消失（命中集从子集变全表）
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        val frag = call.args.getOrNull(1).asSqlFragment() ?: return noteAndNull(call)
        return Condition.Raw("${column.qualifiedName(dialect)} $op (${frag.text})", params = frag.params)
    }

    /** NOT 嵌套条件（not(consumer)，官方 API）：`NOT (嵌套条件)`。 */
    private fun parseNot(call: WrapperCall): Condition? {
        // D292 A 档：首参不是嵌套链（形态还原不出）→ 整条 NOT 消失
        val nested = call.args.firstOrNull() as? WrapperArg.NestedArg ?: return noteAndNull(call)
        val children = parseInternal(nested.chain).conditions
        // D292 A/B 分档：体内**有调用但全失败** = 真丢（留痕）；体内**零调用**（`not(w -> {})`）
        // = 合法空组，与 and/nested 同口径，不得留痕
        if (children.isEmpty()) return if (nested.chain.calls.isEmpty()) null else noteAndNull(call)
        return Condition.Group(Connector.AND, children, negated = true)
    }

    /** 一元条件：IS NULL / IS NOT NULL。 */
    private fun unary(call: WrapperCall, op: String): Condition? {
        // D292 A 档：列还原不出 → `col IS NULL` 整条消失（换成不限空值的全表）
        val column = argAsColumn(call.args.firstOrNull()) ?: return noteAndNull(call)
        return Condition.Unary(column, op)
    }

    /** 逻辑分组：and(lambda) / or(lambda) / and(wrapper) / or(wrapper)。 */
    private fun parseGroup(call: WrapperCall): Condition? {
        // M38.2（语义对照矩阵实证）：组内连接词恒为 AND——lambda 内条件默认 AND 连接，lambda 内
        // 显式无参 or() 由嵌套解析自身的 orPending 产生 OR 子组（下方展平保留）。组与前条件的
        // **外层**连接词由调用方的 orPending 表达：or(Consumer) → OR，and/nested → AND。
        // 原实现把方法名 or 用作组内连接词 → or(w -> w.eq(2).eq(3)) 错渲染为 `AND (2 OR 3)`（内外颠倒）。
        val connector = Connector.AND
        // D292 A 档：首参不是嵌套链（形态还原不出）→ 整组消失
        val nested = call.args.firstOrNull() as? WrapperArg.NestedArg ?: return noteAndNull(call)
        // 递归解析嵌套链的条件列表，按连接符组装为分组（parseInternal 延续 toggle id 序列）
        val children = parseInternal(nested.chain).conditions
        // D292 A/B 分档（与 [parseNot] 同口径）：体内有调用但全失败 = 真丢；`and(w -> {})` 零调用
        // = 合法空组（MP 自身还会拼出非法 `AND ()`，省略更安全），不得留痕
        if (children.isEmpty()) return if (nested.chain.calls.isEmpty()) null else noteAndNull(call)
        // 展平单子组（M15-P0）：lambda 内 `w.eq(a).or().eq(b)` 的 or 分隔符已产生 Group(OR, [...])，
        // 直接返回该组避免 `AND ((a OR b))` 双层括号
        if (children.size == 1 && children[0] is Condition.Group) return children[0]
        return Condition.Group(connector, children)
    }

    /**
     * T-M29-01：分组方法布尔条件重载（`and(condition, w -> ...)` 等）——剥离布尔首参后
     * 解析嵌套组，组挂动态条件开关（默认勾选按标志：字面量 false 不勾选，运行时布尔勾选）。
     * 无布尔首参走原 [parseGroup]（不挂开关，回归不变）。
     */
    private fun parseGroupFlagged(call: WrapperCall): Condition? {
        val analysis = stripGroupFlag(call)
        val effective = analysis?.call ?: call
        val group = parseGroup(effective) ?: return null
        return if (analysis != null) group.flagged(analysis) else group
    }

    /** T-M29-01：not(condition, w -> ...) 布尔重载（与 [parseGroupFlagged] 同模式）。 */
    private fun parseNotFlagged(call: WrapperCall): Condition? {
        val analysis = stripGroupFlag(call)
        val effective = analysis?.call ?: call
        val group = parseNot(effective) ?: return null
        return if (analysis != null) group.flagged(analysis) else group
    }

    /** T-M29-01：支持布尔条件重载的分组方法（and/or/nested/not/func 的 condition 首参）。 */
    private val GROUP_FLAG_METHODS = setOf("and", "or", "nested", "not", "func")

    /**
     * T-M29-01：剥离分组方法的布尔条件首参（`and(StrUtil.isNotBlank(x), w -> ...)` 形态）。
     * 判定与 [analyzeFlag] 同一规则：首参仅 true/false 字面量或占位符（运行时布尔）为标志，
     * 首参即 NestedArg（无标志形态）或其他实参类型返回 null（走原逻辑）。
     */
    private fun stripGroupFlag(call: WrapperCall): FlagAnalysis? {
        if (call.methodName !in GROUP_FLAG_METHODS) return null
        val first = call.args.getOrNull(0) ?: return null
        if (first is WrapperArg.NestedArg) return null
        val firstValue = first.asValue() ?: return null
        val flagText = when (firstValue) {
            is SqlValue.Literal -> firstValue.unquoted
            is SqlValue.Placeholder -> firstValue.source
        }
        // 字符串字面量不可能是布尔标志（字符串版列名实参等），仅 true/false 字面量与占位符为条件重载
        if (firstValue is SqlValue.Literal && flagText != "true" && flagText != "false") return null
        val defaultEnabled = (firstValue as? SqlValue.Literal)?.unquoted != "false"
        return FlagAnalysis(WrapperCall(call.methodName, call.args.drop(1)), flagText, defaultEnabled)
    }

    /** HAVING：P1-06（M19.5）多条件支持——嵌套链**全部条件**组成 AND 组（M1 起仅取第一个）。 */
    private fun parseHaving(call: WrapperCall): Condition? {
        // M38.2（语义对照矩阵实证）：字符串版 having("count(*) > 3")（MP 官方 API）——
        // 原实现只认 lambda 嵌套形态，字符串片段被静默丢弃。按原生片段透传渲染。
        val first = call.args.firstOrNull()
        if (first is WrapperArg.ValueArg) {
            // T-UpdateSetSqlConcat：片段位取 asSqlFragment（`having("count(*) > " + n)` → `count(*) > ?`）
            first.asSqlFragment()?.let { frag ->
                if (frag.text.isNotBlank()) return Condition.Raw(frag.text, params = frag.params)
            }
        }
        val nested = call.args.firstOrNull() as? WrapperArg.NestedArg ?: return null
        val conditions = parseInternal(nested.chain).conditions
        if (conditions.isEmpty()) return null
        return if (conditions.size == 1) conditions.first() else Condition.Group(Connector.AND, conditions)
    }

    /** ORDER BY 项列表；支持 `orderByAsc("alias", Entity::getX)` 字符串别名前缀（清单 P11）。 */
    private fun orderItems(call: WrapperCall, asc: Boolean): List<OrderByItem> {
        val first = call.args.getOrNull(0)
        // 形式一：orderByAsc("alias", Entity::getX) —— 第一参为表别名
        if (first is WrapperArg.ValueArg && call.args.size >= 2) {
            val alias = (first.value as? SqlValue.Literal)?.unquoted
            if (!alias.isNullOrEmpty()) {
                return call.args.drop(1)
                    .mapNotNull { (it as? WrapperArg.ColumnArg)?.column?.withTableAlias(alias) }
                    .map { OrderByItem(it, asc) }
            }
        }
        // 形式二：orderByDesc(Entity::getX) / 字符串列
        return columnArgs(call).map { OrderByItem(it, asc) }
    }

    /**
     * D296：MPJ Str 族（`groupByStr` / `orderByStr` / `orderByAscStr` / `orderByDescStr`）的实参归一：
     * 剥 `boolean condition` 前缀，并按官方签名给出排序方向。
     *
     * 官方签名（`mybatis-plus-join-core` 1.5.8 `FuncStr.java`）：
     *  - `groupByStr(boolean condition, List<String> columns)`（:328）/ `groupByStr(List)`
     *  - `orderByStr(boolean condition, boolean isAsc, List<String> columns)`（:449）
     *  - `orderByAscStr(boolean condition, List<String>)`（:359）→ `orderByStr(condition, true, ...)`
     *  - `orderByDescStr(boolean condition, List<String>)`（:394）→ `orderByStr(condition, false, ...)`
     *
     * 列名的 `List` 实参已在 psi 层（[cn.song.mybatisplus.visualizer.psi.ArgResolver]）展开成多个字面量，
     * 这里只剩布尔前缀。判定走 [booleanFlag]，与 `orderBy` 分支同一判据（L117 判据同源）。
     *
     * `condition` 为字面量 `false` 是 MPJ `maybeDo(false, ...)` 的**合法空语义**（整条不拼进 SQL）：
     * 返回 null，调用方**不产出也不得留痕**——留痕就是用户可见的假告警。
     *
     * @param fixedAsc 由方法名固定的方向（`orderByAscStr`=true / `orderByDescStr`=false）；
     *                 null = 取 `orderByStr` 的第二参 `isAsc`（缺省 ASC）
     */
    private fun strFamilyCall(call: WrapperCall, fixedAsc: Boolean?): StrFamilyCall? {
        var args = call.args
        // 条件前缀：官方签名首参恒为 boolean condition（`groupByStr(List)` 等单参默认重载除外）
        val condition = args.firstOrNull().booleanFlag()
        if (condition == false) return null
        if (condition != null) args = args.drop(1)
        var asc = fixedAsc ?: true
        if (fixedAsc == null) {
            val isAsc = args.firstOrNull().booleanFlag()
            if (isAsc != null) {
                asc = isAsc
                args = args.drop(1)
            }
        }
        return StrFamilyCall(call.copy(args = args), asc)
    }

    /** [strFamilyCall] 的归一结果：剥掉布尔前缀后的调用 + 排序方向。 */
    private data class StrFamilyCall(val call: WrapperCall, val asc: Boolean)

    /**
     * 实参是否为**布尔字面量**（`true` / `false`），返回其值；其余（字符串列名、运行时占位符）返回 null。
     *
     * D296 / L117 判据同源：结构方法的布尔位判定只此一处——`orderBy(condition, isAsc, R...)`
     * 的两个前缀位与 MPJ Str 族的 `condition` / `isAsc` 共用本函数，不在分支里各写一份
     * `unquoted == "true" || unquoted == "false"`。
     *
     * 只认字面量（不认占位符）：结构方法里运行时布尔与「列名占位符」在静态层面无法区分
     * （`groupByStr(colsVar)` 的 `colsVar` 是 `List<String>` 变量，也会落成占位符），
     * 把占位符当条件前缀会把整条子句吞掉。
     */
    private fun WrapperArg?.booleanFlag(): Boolean? {
        val literal = (this as? WrapperArg.ValueArg)?.value as? SqlValue.Literal ?: return null
        return when (literal.unquoted) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    /**
     * D278 缺口 E + D286：记录「**已识别但解析失败**」的链方法。
     *
     * 与 [unknownMethodNames] 同池（面板同一条红字）——对用户而言「这个方法没解析出来」的后果
     * 完全一样：SQL 里少了它本该贡献的那部分。区别只在归因：else 分支是「不认识这个名字」，
     * 本函数是「认识名字但实参形态还原不了」。
     *
     * 只由**已确认空产出即失败**的分支调用。返回空属正确空语义的分支
     * （`select()` 无参 = 全列、`in(空集合)` = 命中零行、`select(Class, predicate)` 过滤出零列
     * = `select(i -> false)` 语义）**不得**调用。
     *
     * 已接入：`last`（非 limit 文本）/ `having` / `orderByStr`（D278），
     * `groupBy` / `groupByStr` / `orderByAsc` / `orderByDesc` / `orderBy` /
     * `selectMax|Sum|Min|Avg|Len|Count` / `selectFunc`（D286），
     * `orderByAscStr` / `orderByDescStr`（D296，与 `orderByStr` 同口径），
     * 条件族 A 档全部分支（D292，经 [noteDroppedCondition] 转发）。
     *
     * ⚠ D296：Str 族的 `condition = 字面量 false` 是官方 `maybeDo(false, ...)` 的**合法空语义**，
     * 走 [strFamilyCall] 返回 null 的路径直接跳过，**不得**经本函数留痕。
     */
    private fun noteParseFailure(call: WrapperCall) {
        // D299：留痕粒度 = 方法名 + 实参摘要（与 D290 的 [callSummaryLabel] 同一口径）。
        // 只记方法名时，同链两个 `eq`（列不同）都失败只留一条 `eq`——用户改掉一处、红字消失，
        // 另一处仍丢了却不再提示（「假消失」）。`LinkedHashSet` 仍按**完全相同**的摘要去重，
        // 不会因细化粒度而刷屏。
        unknownMethodNames += callSummaryLabel(call)
    }

    /**
     * D292：**条件族**解析失败留痕（条件从 WHERE 里消失）。
     *
     * 与 [noteIfEmpty] 的区别只在判据挂在哪：结构分支判「赋值函数返回空集合」，条件族每一条
     * `return null` 判的都是**实参形态**（列还原不出 / 值还原不出 / 片段不可静态还原）。
     *
     * ⚠ 两条硬约束（D292 计划册 §五 + 主控侦察结论）：
     *  1. **只记名字，绝不往 [conditions] 插占位条件**——[MutableList<Condition>.addCondition] 在
     *     `orPending == true` 时会消费 orPending 把 `(a OR c)` 改写成 `(a OR 占位 OR c)`，破坏分组。
     *     走 [unknownMethodNames] 名字池则完全不碰 orPending（既有实证：`having`、D286 十二个结构分支）。
     *  2. **只对 A 档调用**。B 档（条件语义本来就为空）调用它就是用户可见的假告警：
     *     - `and/or/nested/not` 体内**零调用**（`and(w -> {})`，MP 自身也会拼出非法 `AND ()`，省略更安全）
     *     - `selectFilter` 过滤出零列（上一册 §9.1 已论证）、`apply("")`（渲染层空串剔除）
     *
     * ⚠ `in/notIn` 空集合**已从本清单移出**（D331-D2）：D292 V10 时 `in(col, List.of())` 经 psi 层是
     * `ValueArg(Placeholder("List.of()"))`（非空）→ 渲染 `IN (?)`，`inList` 的 `values.isEmpty()` 早退
     * 「仅手工夹具可达」，故当时不加留痕是安全的。D331-D1 翻转 psi 层后集合字面量逐元素展开，
     * `List.of()` / `Arrays.asList()` 变成零个实参，该早退成为**真实源码可达**路径——静默省略就成了
     * 用户可见的「条件凭空消失」。现在它是 A 档：走 [noteAndNull] 留痕。
     *
     * 已接入（A 档）：`apply` / `exists` / `notExists`（纯运行期片段）、`applyFunc`、
     * `inSql/notInSql` 与 `eqSql/gtSql/geSql/ltSql/leSql` 的片段位、`setEntity`（实体表无列）、
     * `eq/ne/gt/ge/lt/le`（[simple] 列/值还原不出）、`eqOrIsNull`、`allEq`、`like` 六支、
     * `between`、`in/notIn` 的列位与**空值集合**（D331-D2）、`isNull/isNotNull`、`not` /
     * `and/or/nested` 的实参位与「体内有调用但全失败」的组。
     */
    private fun noteDroppedCondition(call: WrapperCall) = noteParseFailure(call)

    /**
     * D292：条件族 A 档的 `return noteAndNull(call)` 形态——留痕并返回 null（条件不加入）。
     *
     * 存在的意义是把「留痕 + 返回 null」写成一行，避免在 20 余处 `?: return null` 里重复展开；
     * 返回类型是 [Condition]? 以便 `?: return noteAndNull(call)` 直接成立。
     */
    private fun noteAndNull(call: WrapperCall): Condition? {
        noteDroppedCondition(call)
        return null
    }

    /**
     * D286：`when` 分支的**统一零产出判据**——赋值函数返回空集合即「这一项真的丢了」。
     *
     * 抽出来是因为结构分支（groupBy / orderBy* / select*）的形态完全一致：分支只管调赋值函数、
     * 把结果并进目标列表，实际是否产出只体现在返回值上。把判据挂在返回值上（而不是入参形态上）
     * 才能覆盖赋值函数内部的所有早退路径——`orderItems` 的别名形态早退、`parseSelectFunc` 的
     * 五条 `return emptyList()` 都在这里被一次兜住。
     *
     * ⚠ 不要用它判 `select` 分支：`select()` 无实参返回空是**合法全列语义**，不是失败。
     */
    private fun noteIfEmpty(call: WrapperCall, produced: Collection<*>) {
        if (produced.isEmpty()) noteParseFailure(call)
    }

    /**
     * D278 缺口 E：`last` 实参是否是 LIMIT 语义位（`limit ...`）。
     *
     * 用于区分 `last` 返回 null 的两层含义：`limit` 前缀但形态不合法 → 既有安全忽略口径
     * （不产出 LIMIT，也不该报红字）；非 `limit` 前缀 → MP 的原生尾缀透传，SELECT 链渲染不了，
     * 属于真丢东西。
     *
     * D297（L117）：判据与 [rawTailFragment] 同源——统一走 [isLimitTail]（`trimStart` + ignoreCase），
     * 不得在两侧各写一份。
     */
    private fun isLimitPrefixed(call: WrapperCall): Boolean {
        val literalText = (argAsValue(call.args.firstOrNull()) as? SqlValue.Literal)?.unquoted
        if (literalText != null) return isLimitTail(literalText)
        val fragment = call.args.firstOrNull().asSqlFragment() ?: return false
        return isLimitTail(fragment.text)
    }

    /**
     * LIMIT 解析：last("limit 10") / last("limit 5, 10")（MP 语义：offset, count）。
     *
     * T-UpdateSetSqlConcat：运行期段渲染成 `?` 后按**占位形态**建模（`last("LIMIT " + n)`）——
     * [LimitClause] 本就持有 [SqlValue]，生成器的 limit 渲染点会按序登记占位符来源。
     */
    private fun parseLimit(call: WrapperCall): LimitClause? {
        val literalText = (argAsValue(call.args.firstOrNull()) as? SqlValue.Literal)?.unquoted
        if (literalText != null) return parseLimitText(literalText)
        val fragment = call.args.firstOrNull().asSqlFragment() ?: return null
        return parseLimitFragment(fragment)
    }

    /** 纯文本 LIMIT（既有口径：数字 / `5, 10` / `5 OFFSET 10`）。 */
    private fun parseLimitText(text: String): LimitClause? {
        val limitMatch = QWP_LIMIT_PATTERN.find(text) ?: return null
        val first = limitMatch.groupValues[1].toLongOrNull() ?: return null
        val second = limitMatch.groupValues[2].toLongOrNull()
        // "limit 5, 10" → offset=5, count=10；"limit 10" → count=10
        if (second != null) return LimitClause(offset = first, count = second)
        // M38.2（语义对照矩阵实证）：MySQL 另一形态 "limit 5 OFFSET 10"（MP last 常用）——
        // 原正则不认 OFFSET，OFFSET 被静默丢弃
        val offsetMatch = Regex("""(?i)offset\s+(\d+)""").find(text)
        val offset = offsetMatch?.groupValues?.get(1)?.toLongOrNull()
        return if (offset != null) LimitClause(offset = offset, count = first)
        else LimitClause(count = first)
    }

    /**
     * 占位 LIMIT（T-UpdateSetSqlConcat）：`limit ?` / `limit ?, ?` / `limit ? offset ?`，
     * 也接受数字与占位混排（`limit 5, ?`）。占位符按片段来源顺序取名。
     */
    private fun parseLimitFragment(fragment: SqlFragment): LimitClause? {
        val match = Regex("""(?i)limit\s+(.+)$""").find(fragment.text.trim()) ?: return null
        val body = match.groupValues[1].trim()
        var paramIndex = 0
        fun valueOf(token: String): SqlValue? = when {
            token == "?" -> SqlValue.Placeholder(fragment.params.getOrNull(paramIndex++) ?: UNKNOWN_PARAM)
            token.matches(Regex("""\d+""")) -> SqlValue.Literal(token)
            else -> null
        }
        val offsetForm = Regex("""(?i)^(.+?)\s+offset\s+(.+)$""").find(body)
        if (offsetForm != null) {
            val count = valueOf(offsetForm.groupValues[1].trim()) ?: return null
            val offset = valueOf(offsetForm.groupValues[2].trim()) ?: return null
            return LimitClause(offset = offset, count = count)
        }
        val parts = body.split(",").map { it.trim() }
        return when (parts.size) {
            1 -> valueOf(parts[0])?.let { LimitClause(count = it) }
            2 -> {
                val offset = valueOf(parts[0]) ?: return null
                val count = valueOf(parts[1]) ?: return null
                LimitClause(offset = offset, count = count)
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // 参数辅助
    // ------------------------------------------------------------------

    /** 可空条件安全添加辅助（解析失败返回 null 时静默跳过）。 */
    private fun MutableList<Condition>.addNotNull(condition: Condition?) {
        if (condition != null) add(condition)
    }

    // ------------------------------------------------------------------
    // 条件布尔重载 / 无参 or() / apply（清单 P02/P10/P14）
    // ------------------------------------------------------------------

    /** 支持布尔条件重载的方法集合（eq/like/in/between 等）。 */
    private val CONDITION_METHODS = setOf(
        "eq", "ne", "gt", "ge", "lt", "le",
        "eqOrIsNull", // T-M20-09：MP 3.5.17，布尔重载形态 eqOrIsNull(condition, col, val)
        "like", "notLike", "likeLeft", "likeRight",
        "in", "notIn", "between", "notBetween",
        "isNull", "isNotNull",
        "allEq", // T-M21-04：allEq(boolean, Map[, null2IsNull]) 首布尔参剥离
    )

    /** 一元条件方法（isNull/isNotNull 布尔重载形态为 [flag, col] 2 参，区别于 3 参二元方法）。 */
    private val UNARY_METHODS = setOf("isNull", "isNotNull")

    /**
     * 布尔条件重载分析结果：剥离布尔标志后的调用 + 动态条件 toggle 预置信息（默认勾选态/标志来源）。
     */
    private data class FlagAnalysis(
        val call: WrapperCall,
        val flagSource: String?,
        val defaultEnabled: Boolean,
    )

    /**
     * 分析条件调用的布尔条件重载（P02/M12）：首参为布尔标志 → 剥离并固化动态条件元数据。
     * 非布尔重载（普通条件/其他方法）返回 null。
     *
     * 标志判定：一元方法（isNull/isNotNull）标志形态为 [flag, col]（2 参）；
     * 其余为 [flag, col, val...]（≥3 参）。首参为 ColumnArg 等列引用时恒非标志。
     *
     * M13 简化：不再识别判空语义（isNotBlank/isNotNull 等）、不做静态求值，
     * 默认勾选态仅按字面量 true/false 判定，运行时布尔一律默认勾选（复选框纯手动）。
     */
    private fun WrapperCall.analyzeFlag(): FlagAnalysis? {
        if (methodName !in CONDITION_METHODS) return null
        val first = args.getOrNull(0)
        if (first is WrapperArg.ColumnArg || first is WrapperArg.NestedArg || first is WrapperArg.OnConditionArg) return null
        val firstValue = first.asValue() ?: return null
        val flaggedArity = when {
            methodName in UNARY_METHODS -> args.size == 2
            // T-M21-04：allEq(boolean, Map) 双参重载的首参布尔即条件标志（3/4 参形态同理）
            methodName == "allEq" -> args.size >= 2
            else -> args.size >= 3
        }
        if (!flaggedArity) return null

        val flagText = when (firstValue) {
            is SqlValue.Literal -> firstValue.unquoted
            is SqlValue.Placeholder -> firstValue.source
        }
        // 字符串字面量是字符串版列名（F-17：`between("create_time", start, end)`），不可能是布尔标志；
        // 仅 true/false 字面量与占位符（运行时布尔）为条件重载
        if (firstValue is SqlValue.Literal && flagText != "true" && flagText != "false") return null
        val defaultEnabled = (firstValue as? SqlValue.Literal)?.unquoted != "false"
        return FlagAnalysis(WrapperCall(methodName, args.drop(1)), flagText, defaultEnabled)
    }

    /**
     * 为条件挂载动态条件元数据（值来源/标签由条件模型计算，id 按 pre-order 递增）。
     * M19.6：analysis 可为 null（无布尔重载的条件同样生成复选框）。
     */
    private fun Condition.bindToggle(analysis: FlagAnalysis?): Condition {
        val sources = valueSourcesOf(this)
        val toggle = ConditionToggle(
            id = "c${toggleSeq++}",
            flagSource = analysis?.flagSource,
            defaultEnabled = analysis?.defaultEnabled ?: true,
            label = SqlGenerator.renderConditionText(this),
            valueSource = sources.firstOrNull(),
            valueSources = sources,
        )
        return withToggle(toggle)
    }

    /**
     * 条件挂载动态条件元数据（M12 + M19.6 扩展，2026-08-13 用户实测建议）：
     * **所有条件**均可勾选开关——布尔重载（[FlagAnalysis]）携带 flagSource（tooltip）；
     * 无布尔重载的条件（`apply("1 = 0")` 短路、`in` 动态集合、`isNull` 等）同样生成复选框
     * （flagSource 为 null，默认勾选），面板可按需关停查看 SQL 变化。
     */
    private fun Condition?.flagged(analysis: FlagAnalysis?): Condition? =
        if (this == null) null else bindToggle(analysis)

    /**
     * 条件关联的未解析参数来源（M12 单值 + M19.5/M19.6 多值）：
     *  - Simple/Like：占位符 source（单值，条件行一个输入框）；
     *  - Between：lo/hi 两个占位符 source（M19.5：条件行两个输入框，2026-08-13 用户实测）；
     *  - In：values 各占位符 source（M19.6：in(col, List 变量) 的值来源进条件行输入框，
     *    多值逗号分割回填——2026-08-13 用户实测，替代普通参数区避免重复）；
     *  - 其余（一元/raw/分组）：无独立值输入框（checkbox-only）。
     */
    private fun valueSourcesOf(condition: Condition): List<String> = when (condition) {
        is Condition.Simple -> listOfNotNull((condition.value as? SqlValue.Placeholder)?.source)
        is Condition.Like -> listOfNotNull((condition.pattern as? SqlValue.Placeholder)?.source)
        is Condition.Between -> listOfNotNull(
            (condition.lo as? SqlValue.Placeholder)?.source,
            (condition.hi as? SqlValue.Placeholder)?.source,
        )
        is Condition.In -> condition.values.mapNotNull { (it as? SqlValue.Placeholder)?.source }
        else -> emptyList()
    }

    /**
     * 添加条件并维护 orPending 状态：条件成功加入后 orPending 复位（无参 or() 已被消费）。
     *
     * D297（A6）：条件解析失败（null）时 orPending **同样复位**。MP 的 `or()` 是**立即追加**
     * OR 关键字（`AbstractWrapper.java:255-257` 的 `appendSqlSegments(OR)`），早已被这条丢失的
     * 条件消耗掉，不该顺延给下一条好条件——否则 `eq(a).or().eq(bad).eq(c)` 产出 `(a OR c)`，
     * 而 MP 是 `a OR bad = ? AND c`：`a OR c` 是后者的**真超集**（写族 = 多删多改）。
     * 复位后产出 `a AND c`——对 SELECT 偏窄、对写族偏安全。
     *
     * 不插 `1=1` 占位（`(a OR 1=1 AND c)` 仍是错的），留痕仍由调用方 `noteDroppedCondition` 负责。
     */
    private fun addConditionFlagged(
        conditions: MutableList<Condition>,
        condition: Condition?,
        orPending: Boolean,
    ): Boolean {
        if (condition == null) return false
        conditions.addCondition(condition, orPending)
        return false
    }

    /**
     * 添加条件；orPending 为 true 时与上一条件组成 OR 分组（无参 or() 分隔符，清单 P14）。
     */
    private fun MutableList<Condition>.addCondition(condition: Condition, orPending: Boolean) {
        if (orPending && isNotEmpty()) {
            val prev = removeAt(size - 1)
            add(Condition.Group(Connector.OR, listOf(prev, condition)))
        } else {
            add(condition)
        }
    }

    /**
     * apply / exists 共用的「布尔前缀 + SQL 模板 + {i} 绑定参数」解析（T-M15-03）。
     *
     * 形态：
     *  - `apply("1 = 0")` → 无 flag、无参数
     *  - `apply(condition, "(rel.a, rel.id) > ({0}, {1})", a, b)` → 布尔前缀 + `{i}` 参数替换
     *  - `exists(dto.getStationId() != null, "SELECT 1 FROM rel WHERE ... = {0}", v)`（Q14-①）
     *
     * M12：布尔前缀不再丢弃 false 条件，而是固化为动态条件 toggle（默认排除，生成层过滤）。
     */
    private data class RawTemplate(
        val hasFlag: Boolean,
        val flagSource: String?,
        val defaultEnabled: Boolean,
        val sql: String,
        /** 片段中占位符 `?` 的来源（T-UpdateSetSqlConcat）：渲染时按序登记进参数表。 */
        val params: List<String> = emptyList(),
    )

    private fun parseRawTemplate(call: WrapperCall): RawTemplate? {
        val args = call.args
        if (args.isEmpty()) return null
        val first = args[0]
        // 布尔条件前缀：args>=2 且首参为布尔字面量（true/false）或运行时布尔表达式（占位符/非值实参）
        val flagValue = first.asValue()
        val hasFlag = args.size >= 2 && when {
            flagValue is SqlValue.Literal -> flagValue.unquoted == "true" || flagValue.unquoted == "false"
            // T-UpdateSetSqlConcat：带片段形态的运行期实参是 SQL 模板（`apply("x > " + v, w)`），
            // 不是布尔前缀——否则模板会被当 flag 吞掉，真正的模板位被错取成第二参
            flagValue is SqlValue.Placeholder -> first.asSqlFragment() == null
            first !is WrapperArg.ValueArg -> true
            else -> false
        }
        val startIndex = if (hasFlag) 1 else 0
        if (args.size <= startIndex) return null
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（`apply("amount > " + x)` → `amount > ?`）
        val template = args.getOrNull(startIndex).asSqlFragment() ?: return null
        // `{i}` 绑定参数替换 + 按最终文本顺序登记占位符来源（不登记会让面板回填整体错位）
        val rendered = renderSqlFragment(template, args.drop(startIndex + 1).map { it.asValue() })
        val sql = rendered.text
        val flagSource = if (hasFlag) {
            when (val f = first) {
                is WrapperArg.ValueArg -> when (val v = f.value) {
                    is SqlValue.Literal -> v.unquoted
                    is SqlValue.Placeholder -> v.source
                }
                else -> null
            }
        } else {
            null
        }
        return RawTemplate(hasFlag, flagSource, flagSource != "false", sql, rendered.params)
    }

    /**
     * 解析 apply（清单 P10）：原样 SQL 片段透传 + `{i}` 参数替换 + 布尔前缀 toggle。
     * M19.6（2026-08-13 用户实测）：**无布尔前缀同样挂复选框**（flagSource 为 null，默认勾选）——
     * `apply("1 = 0")` 短路空集可在参数面板勾选开关。
     */
    private fun parseApply(call: WrapperCall): Condition? {
        val t = parseRawTemplate(call) ?: return null
        return Condition.Raw(
            t.sql,
            toggle = ConditionToggle(
                id = "c${toggleSeq++}",
                flagSource = t.flagSource,
                defaultEnabled = t.defaultEnabled,
                label = SqlGenerator.renderConditionText(Condition.Raw(t.sql)),
            ),
            params = t.params,
        )
    }

    /**
     * 解析 applyFunc（MPJ 官方 API，1.4.13+）：`applyFunc("concat(%s,%s,{0}) is not null", func -> func.accept(列1, 列2).values("12"))`
     * → 条件片段。`%s` 列占位（按 accept 顺序替换）、`{i}` 绑定参数替换（与 selectFunc 占位语义一致）。
     */
    private fun parseApplyFunc(call: WrapperCall): Condition? {
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（模板含运行期段时静态段保留、运行期段写 `?`）
        val template = call.args.getOrNull(0).asSqlFragment() ?: return null
        val func = call.args.getOrNull(1) as? WrapperArg.FuncArg ?: return null
        var sql = template.text
        for (col in func.columns) {
            // MPJ 主表别名前缀（concat(t.order_code, t.code, ...)）；T-M23.5 列名按方言引用
            val qualified = columnPrefix?.let { col.withTableAlias(it) }?.qualifiedName(dialect)
                ?: col.qualifiedName(dialect)
            sql = sql.replaceFirst("%s", qualified)
        }
        if (sql.contains("%s")) return null
        // `{i}` 绑定参数替换 + 按最终文本顺序登记占位符来源
        val rendered = renderSqlFragment(SqlFragment(sql, template.params), func.values)
        return Condition.Raw(rendered.text, params = rendered.params)
    }

    /**
     * 解析 exists / notExists（Q14-①，T-M15-03）：
     * `exists(condition, "SELECT 1 FROM ... WHERE ... = {0}", v)` → `EXISTS (子查询)`，
     * 子查询模板原样透传 + `{i}` 绑定参数替换 + 布尔首参剥离（动态条件 toggle）。
     */
    private fun parseExists(call: WrapperCall, negated: Boolean): Condition? {
        val t = parseRawTemplate(call) ?: return null
        val sql = (if (negated) "NOT EXISTS" else "EXISTS") + " (" + t.sql + ")"
        return Condition.Raw(
            sql,
            toggle = if (t.hasFlag) {
                ConditionToggle(
                    id = "c${toggleSeq++}",
                    flagSource = t.flagSource,
                    defaultEnabled = t.defaultEnabled,
                    label = SqlGenerator.renderConditionText(Condition.Raw(sql)),
                )
            } else {
                null
            },
            params = t.params,
        )
    }

    /** 取调用中所有列实参（带主表别名前缀）。 */
    /** 列参数集合：Lambda 列（ColumnArg）与字符串列名（ValueArg，F-17 字符串版）统一经 [argAsColumn] 解析。 */
    private fun columnArgs(call: WrapperCall): List<ColumnRef> =
        call.args.mapNotNull { argAsColumn(it) }

    /**
     * SELECT 列表实参（T-UpdateSetSqlConcat）：字符串实参按**片段**解析——
     * `select("amount * " + x + " AS v")` 的运行期段渲染成 `?` 并带来源，由生成器在列列表渲染点按序登记。
     *
     * 与 [columnArgs] 的区别只在字符串实参：条件/排序/分组是**标识符**位置（拼运行期值会产出非法标识符，
     * 保持 `Literal` 口径），SELECT 列表才是「原样拼进语句的 SQL 表达式」位置。
     */
    private fun selectColumnArgs(call: WrapperCall): List<ColumnRef> =
        call.args.mapNotNull { selectArgAsColumn(it) }

    /**
     * SELECT 列表单个实参 → 列/片段；[selectColumnArgs] 与 D304 的「首参是否合法列」判据共用，
     * 避免两处各写一份（首参判据漂移就等于漏报或误报）。
     */
    private fun selectArgAsColumn(arg: WrapperArg): ColumnRef? = when (arg) {
        is WrapperArg.ColumnArg, is WrapperArg.AliasArg -> argAsColumn(arg)
        is WrapperArg.ValueArg -> arg.asSqlFragment()?.let {
            ColumnRef(columnName = it.text, rawParams = it.params)
        }
        else -> argAsColumn(arg)
    }

    /**
     * T-M21-01：按谓词白/黑名单过滤**传入实体**的列（静态近似，selectFilter / select(Class, Predicate)）。
     *
     *  - [WrapperArg.PredicateArg.include] 非空 → 白名单：取 include 中存在于实体表的列（按表列顺序）
     *  - include 空 → 全列减 [WrapperArg.PredicateArg.exclude]（黑名单）
     *  - include/exclude 均空（谓词无法静态分析）→ 回退该实体全列
     *
     * D298：列集取**首参 Class 的实体表**（[entity]）——官方
     * `ColumnCache.getListField(entityClass)` / `chooseSelect(entityClass)` 都是按传入类取列；
     * 此前用 `table.allColumnNames`（主表列），`selectFilter(Address.class, …)` 会按主表的列过滤。
     *
     * 列前缀用 [columnPrefix]（= wrapper 自身别名）。官方 `Query.java:70-76` 把 wrapper 的
     * `isHasAlias()` / `getAlias()`（主表别名，默认 `t`）交给 `SelectNormal`，
     * 渲染期（`MPJLambdaWrapper.getSqlSelect`）`hasTableAlias=true` 时直接用该别名，否则走
     * `tableList.getPrefix(index, clazz, …)`；传入类为主表时两支都等于 wrapper 别名，即本仓
     * [columnPrefix]（单表 MP 场景为 null → 不带前缀）。传入类是**已 join 的关联表**时官方用该
     * join 的别名，本层拿不到 join 别名表（在 MpjLambdaConverter 的 classToAlias 里），已知残差。
     */
    private fun selectColumnsByPredicate(predicate: WrapperArg.PredicateArg, entity: TableInfo): List<ColumnRef> {
        val allColumns = entity.allColumnNames
        // T-Perf-23：List.contains O(n^2) -> Set O(n)（列数多时显著）
        val includeSet = predicate.include.toSet()
        val excludeSet = predicate.exclude.toSet()
        val selected = if (includeSet.isNotEmpty()) {
            allColumns.filter { it in includeSet }
        } else {
            allColumns.filterNot { it in excludeSet }
        }
        return selected.map { col ->
            val ref = ColumnRef(columnName = col)
            columnPrefix?.let { ref.withTableAlias(it) } ?: ref
        }
    }

    /** 实参转列：Lambda 列（ColumnArg）补主表别名前缀；字符串列名（ValueArg）原样（MPJQuery 已含别名）。 */
    private fun argAsColumn(arg: WrapperArg?): ColumnRef? = when (arg) {
        is WrapperArg.ColumnArg -> columnPrefix?.let { arg.column.withTableAlias(it) } ?: arg.column
        is WrapperArg.ValueArg -> (arg.value as? SqlValue.Literal)?.let { ColumnRef(columnName = it.unquoted) }
        else -> null
    }

    /** 实参转值。 */
    private fun argAsValue(arg: WrapperArg?): SqlValue? = arg.asValue()
    // T-Perf-23：函数体内 Regex(...) 提为常量（热路径免重复编译 Pattern）
    private val QWP_LIMIT_PATTERN = Regex("""(?i)limit\s+(\d+)(?:\s*,\s*(\d+))?""")

}
