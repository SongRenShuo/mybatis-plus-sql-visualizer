package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.JoinClause
import cn.song.mybatisplus.visualizer.model.JoinType
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import com.intellij.openapi.project.Project

/**
 * MPJQueryWrapper 转换器（F-12）：字符串字段版联表 SELECT。
 *
 * 与 [MpjLambdaConverter] 的区别：列与 join 均为字符串形式，无需实体解析：
 *  - `select("t.id AS device_id", ...)` → SELECT 原样列
 *  - `leftJoin("car_station_share_scheme_merchant_info m on m.scheme_id = t.share_scheme_id")`
 *    → JOIN 子句（内联 ON 原样透传；MPJ `StringJoin` 的真实签名）
 *  - `leftJoin("car_station_share_scheme_merchant_info m", "m.scheme_id = t.share_scheme_id")`
 *    → JOIN 子句（表名 + 可选别名 + 独立 ON 字符串；本插件既有的预览约定）
 *  - `eq("t.id", "1001")` 等条件 → 字符串列名原样（QueryWrapperParser 的 ValueArg 分支）
 *
 * 字符串列已含表别名（如 `t.id`），不再补前缀。
 *
 * 联表方法全集（D284）= [JOIN_METHODS]：`leftJoin / innerJoin / rightJoin / fullJoin / join`
 * （与 MPJ `StringJoin` 接口逐条对齐，含自定义关键字 `join(keyWord, cond, sql, args)`）。
 * **解析失败不猜类型**——`parseJoin` 返回 null，由 [convert] 记入 `unknownMethods`（D285）。
 */
object MpjQueryConverter : WrapperConverter {

    /** MPJ 主表别名惯例（字符串写法中由调用方显式使用，如 `t.id`）。 */
    private const val MAIN_ALIAS = "t"

    override val supportedTypes: Set<WrapperType> = setOf(WrapperType.MPJ_QUERY)

    override fun convert(chain: WrapperChain, table: TableInfo, project: Project?): SqlStatement {
        val selectCalls = chain.calls.filter { it.methodName == "select" }
        // D294：selectAll 此前落 parser 的 else → 命中白名单 → 静默。但 MPJ 的 selectAll(Class[, as])
        // **不是**「无参全列」——它按指定实体 + 别名前缀展开列（MPJQueryWrapper.java:243-251）。
        // 不实现就等于「SELECT 列表整段语义错、零提示」。这里与 select 一样先收集、再统一展开。
        val selectAllCalls = chain.calls.filter { it.methodName == "selectAll" }
        val joinCalls = chain.calls.filter { it.methodName in JOIN_METHODS }
        // selectIgnore（T-M20-04）：MPJQueryWrapper 独有——selectAll 全列展开后剔除列（字符串形态）
        val ignoreCalls = chain.calls.filter { it.methodName == "selectIgnore" }

        // 其余调用（eq/orderBy 等）委托 Query 解析；字符串列原样（不补前缀）
        val restCalls = chain.calls.filterNot {
            it.methodName == "select" || it.methodName == "selectAll" ||
                it.methodName in JOIN_METHODS || it.methodName == "selectIgnore"
        }
        val base = QueryWrapperParser(table, MAIN_ALIAS)
            .parse(WrapperChain(chain.wrapperType, chain.entityClass, restCalls))

        // select("t.id AS device_id") 字符串列原样渲染（unquoted 去引号）
        var selectColumns = base.selectColumns + selectCalls.flatMap { call ->
            call.args.mapNotNull { arg ->
                (arg.asValue() as? SqlValue.Literal)?.let { ColumnRef(columnName = it.unquoted) }
            }
        }

        // D294：selectAll(Class[, as]) 按指定实体展开列（带别名前缀）；单参用主表别名。
        // 解析不出实体时留痕——比静默产出主表全列安全。
        val selectAllFailures = mutableListOf<String>()
        if (selectAllCalls.isNotEmpty()) {
            selectColumns += selectAllCalls.flatMap { call ->
                expandSelectAll(call, table, MAIN_ALIAS) ?: run {
                    selectAllFailures += callSummaryLabel(call)
                    emptyList()
                }
            }
        }

        // selectIgnore：仅当 selectColumns 为空（selectAll 语义，全列展开）且表有列时生效——
        // 直接产出 `全列 - 忽略列` 的显式列清单（带主表别名前缀），交由生成层原样渲染；
        // 显式 select 时忽略集合不生效（与 MPJ 语义一致）；表无列时无从剔除，保持原样（文档化边界）
        if (selectColumns.isEmpty() && table.columns.isNotEmpty()) {
            val ignored = ignoreCalls.flatMap { call -> call.args.mapNotNull { ignoredColumnName(it) } }.toSet()
            selectColumns = (table.allColumnNames - ignored).map { ColumnRef(columnName = "$MAIN_ALIAS.$it") }
        }


        val joinFailures = mutableListOf<String>()
        val joins = joinCalls.mapNotNull { call ->
            // 布尔条件前缀为 false 的 join 在 MPJ 里整条被跳过——这是**正确的空语义**，
            // 不是解析失败，绝不能留痕（否则正常代码被报成红字）。
            if (isSkippedByConditionFlag(call)) return@mapNotNull null
            parseJoin(call) ?: run {
                // D285：解析失败的 JOIN 不能就这么消失。少一张 join = 笛卡尔积，SQL 语法照常合法，
                // 用户在面板上完全看不出「少了张表」——比少一条 WHERE 更难自查。
                // 名字带实参原文（`leftJoin(address t1)`），一条链上多个 join 才分得清是谁。
                joinFailures += callSummaryLabel(call)
                null
            }
        }

        return base.copy(
            tableAlias = MAIN_ALIAS,
            selectColumns = selectColumns,
            joins = joins,
            // 与 restCalls 侧收集到的未识别方法合并（同一面板红字池，去重保序）
            // D294：selectAll 解析失败也进同池（否则 SELECT 列静默退回主表全列）
            unknownMethods = base.unknownMethods + joinFailures + selectAllFailures,
        )
    }

    /**
     * selectIgnore 实参 → 列名（归一化）：ColumnArg 取 columnName；ValueArg 取字面量（原样字符串列）。
     */
    private fun ignoredColumnName(arg: WrapperArg): String? = when (arg) {
        is WrapperArg.ColumnArg -> normalizeIgnored(arg.column.columnName)
        is WrapperArg.ValueArg -> (arg.value as? SqlValue.Literal)?.unquoted?.let(::normalizeIgnored)
        else -> null
    }

    /** 归一化忽略列名：去空白、AS 别名后缀、主表别名前缀（`"t.station_id"` / `"t.station_id AS device_id"` → `station_id`）。 */
    private fun normalizeIgnored(name: String): String {
        var core = name.trim()
        core = core.substringBefore(" AS ").substringBefore(" as ").trim()
        return core.removePrefix("$MAIN_ALIAS.")
    }

    /**
     * 解析 join 调用 → 联表子句。**解析不出来就返回 null**（由调用方记入 `unknownMethods`），
     * 绝不猜一个类型出来。
     *
     * 三种形态（与 MPJ `StringJoin` 官方签名对齐）：
     *  1. **内联 SQL**：`leftJoin("address t1 on t1.user_id = t.id"[, args])`——MPJQueryWrapper 的真实写法，
     *     整段原样透传（`{i}` 绑定参数按序替换）。首参含 `{` / `(` / 独立的 `on` 关键字时判定。
     *  2. **表名 + ON 两参**：`leftJoin("address t1", "t1.user_id = t.id")`——本插件既有的预览约定
     *     （MPJ 侧第二参其实是 `{0}` 绑定值，这里按「静态预览可读」口径解释成 ON 条件，见 KDoc 类注释）。
     *  3. **纯表名**：`leftJoin("address")`——无 ON，别名回落表名。
     *  4. **自定义关键字**：`join(keyWord, cond, "sql {i}"[, args])` → 关键字 + 原样透传
     *     （照 [MpjJoinSupport.parseJoin] 形态 6 / [MpjLambdaConverter.parseJoin] 形态 6）。
     *
     * @param call join 调用（实参已由 PSI 层解析）
     */
    private fun parseJoin(call: WrapperCall): JoinClause? {
        val type = when (call.methodName) {
            "leftJoin" -> JoinType.LEFT
            "innerJoin" -> JoinType.INNER
            "rightJoin" -> JoinType.RIGHT
            "fullJoin" -> JoinType.FULL
            // 自定义关键字：连接词由 join 的第一参决定（见下面的 customKeyword）
            "join" -> JoinType.INNER
            // D284：兜底**不再猜 RIGHT**。猜错类型比缺 JOIN 更糟——缺 JOIN 至少还能被 D278 的
            // unknownMethods 看见；猜成 RIGHT JOIN 则是「语法合法、语义错、零提示」。
            // 返回 null 交给调用方留痕。
            else -> return null
        }

        // 4. 自定义关键字 join：join("FULL JOIN", condition, "address t1 on ..."[, args])
        if (call.methodName == "join") {
            val keyword = (call.args.getOrNull(0).asValue() as? SqlValue.Literal)?.unquoted?.trim()
            if (keyword.isNullOrEmpty()) return null
            // 条件位（布尔前缀）不是 SQL；片段位解析不出来就无法还原
            val sqlIndex = 2
            val fragment = call.args.getOrNull(sqlIndex).asSqlFragment() ?: return null
            val rendered = renderSqlFragment(fragment, call.args.drop(sqlIndex + 1).map { it.asValue() })
            return JoinClause(
                type, "", "", emptyList(),
                rawSql = rendered.text, rawParams = rendered.params, customKeyword = keyword,
            )
        }

        val first = call.args.getOrNull(0)
        val firstText = (first.asValue() as? SqlValue.Literal)?.unquoted?.trim() ?: return null
        if (firstText.isEmpty()) return null

        // 1. 内联 SQL（真实写法）：整段原样透传，`{i}` 按序替换
        if (hasInlineSqlStructure(firstText)) {
            val fragment = first.asSqlFragment() ?: return null
            val rendered = renderSqlFragment(fragment, call.args.drop(1).map { it.asValue() })
            return JoinClause(type, "", "", emptyList(), rawSql = rendered.text, rawParams = rendered.params)
        }

        // 2./3. 表名 [+ 别名] [+ ON 字符串]
        val parts = firstText.split(Regex("\\s+"))
        val tableName = parts[0]
        val alias = parts.getOrNull(1) ?: tableName

        val onText = (call.args.getOrNull(1).asValue() as? SqlValue.Literal)?.unquoted
        val onConditions = if (!onText.isNullOrBlank()) listOf(Condition.Raw(onText)) else emptyList()

        return JoinClause(type, tableName, alias, onConditions)
    }

    /**
     * 首参是否「自带 SQL 结构」（内联 ON / 子查询 / `{i}` 绑定参数）——是则整段原样透传。
     *
     * 与 [MpjJoinSupport.parseJoin] 形态 5 同口径（空格 / 括号 / `{`），额外认独立 `on` 关键字：
     * MPJQueryWrapper 的真实写法是 `leftJoin("address t1 on t1.user_id = t.id")`，ON 就在同一个字符串里。
     * 旧实现按空白 split 只取前两段，ON 整段静默丢失（JOIN 还在，退化成了无关联的笛卡尔积）。
     */
    private fun hasInlineSqlStructure(text: String): Boolean =
        text.contains('(') || text.contains('{') || INLINE_ON.containsMatchIn(text)

    /** 内联 SQL 判定：一个独立的 `on` 关键字（词边界，忽略大小写）。 */
    private val INLINE_ON = Regex("(?i)\\bon\\b")

    private val JOIN_METHODS = setOf("leftJoin", "innerJoin", "rightJoin", "fullJoin", "join")
}
