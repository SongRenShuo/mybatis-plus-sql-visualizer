package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.JoinClause
import cn.song.mybatisplus.visualizer.model.JoinType
import cn.song.mybatisplus.visualizer.model.SqlFragment
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.psi.EntityResolver
import cn.song.mybatisplus.visualizer.sql.placeholderPositions
import com.intellij.openapi.project.Project

/**
 * Wrapper 转换器 SPI（T-M4-01，F-01/09/10/11/12 扩展点）。
 *
 * 每个 Wrapper 类型一个实现；新增类型只需实现本接口并注册进 [ConverterRegistry]，
 * UI 层（SqlPreviewService）无需改动即可接入（F-20 可扩展性要求）。
 */
interface WrapperConverter {

    /** 该转换器支持的 Wrapper 类型集合。 */
    val supportedTypes: Set<WrapperType>

    /**
     * 将 Wrapper 调用链转换为 SQL 语句模型。
     *
     * @param chain   调用链（PSI 解析产物）
     * @param table   实体解析的表信息
     * @param project 调用方项目（T-FS-04）：**类名兜底推断**（联表/collection 子表的实体类
     *   PSI 不可解析时）按该项目读取项目级表配置（前缀/后缀/推断策略）。null = 未提供，
     *   沿用「首个打开项目」的既有语义（见 [EntityResolver.inferDecoratedTableName]）——
     *   纯单测与无项目上下文的调用方不受影响，与改动前逐字节一致。
     * @return 语句模型（交给 SqlGenerator 渲染）
     */
    fun convert(chain: WrapperChain, table: TableInfo, project: Project? = null): SqlStatement
}

/**
 * 转换器注册表：按 Wrapper 类型分发到具体转换器。
 *
 * 新增 Wrapper 类型时在此追加实现（如 MPJ 联表、字符串版 QueryWrapper）。
 */
object ConverterRegistry {

    /** 全部已注册转换器（顺序即优先级；supportedTypes 互斥，顺序无实际影响）。 */
    val converters: List<WrapperConverter> = listOf(
        LambdaQueryConverter,
        LambdaUpdateConverter,
        LambdaDeleteConverter,
        MpjLambdaConverter,
        MpjQueryConverter,
        MpjLambdaQueryConverter,
        QueryWrapperConverter,
        UpdateWrapperConverter,
        // T-M21-08：MPJ 官方联表更新/删除（UpdateJoinWrapper / DeleteJoinWrapper）
        UpdateJoinConverter,
        DeleteJoinConverter,
        // XB（M44）：xbatis（原 mybatis-mp）QueryChain/UpdateChain/DeleteChain 同构链
        XbatisConverter,
    )

    /**
     * 转换调用链。
     *
     * @param chain   调用链
     * @param table   表信息
     * @param project 调用方项目（T-FS-04，语义见 [WrapperConverter.convert]）；null = 未提供
     * @return 语句模型；无匹配转换器时返回 null
     */
    fun convert(chain: WrapperChain, table: TableInfo, project: Project? = null): SqlStatement? =
        converters.firstOrNull { chain.wrapperType in it.supportedTypes }?.convert(chain, table, project)
}

// ---------------------------------------------------------------------------
// 共享实参解析辅助（各 converter 复用；对应 psi 层 WrapperArg 产物）
// ---------------------------------------------------------------------------

/**
 * 实参转列：ColumnArg 直接取；ValueArg(字面量) 视为字符串列名（MP 字符串字段版）。
 * 字符串列取 unquoted（如 `t.id AS device_id` 的 `t.id`），避免带引号。
 */
fun WrapperArg?.asColumn(): ColumnRef? = when (this) {
    is WrapperArg.ColumnArg -> column
    is WrapperArg.ValueArg -> (value as? SqlValue.Literal)?.let { ColumnRef(columnName = it.unquoted) }
    else -> null
}

/**
 * 实参转值。
 */
fun WrapperArg?.asValue(): SqlValue? = (this as? WrapperArg.ValueArg)?.value

/**
 * 实参转「原始 SQL 片段」（T-UpdateSetSqlConcat）：文本 + 占位符来源。
 *
 * 片段位置（setSql/setApply/apply/exists/last/having/inSql/compareSql/first/comment/applyFunc/selectFunc
 * /MPJ 字符串 join）的实参在 MP 里是**原样拼进语句的 SQL 文本**，不做 JDBC 参数绑定：静态段必须保留，
 * 运行期段用 `?` 近似（`"amount = amount * " + rate` → `amount = amount * ?`）。
 *
 * 值位置（eq/set 的值实参）**不得**用本函数——那里整个字符串是一个绑定参数，只能渲染 `?`
 * （`eq("name", "pre" + x)` 是 `name = ?`，不是 `name = pre?`）。
 *
 * @return 片段（文本 + 与文本中 `?` 一一对应的来源）；纯运行期片段（无任何静态段）返回 null，
 *         调用方按既有语义放弃该片段
 */
fun WrapperArg?.asSqlFragment(): SqlFragment? = when (val value = (this as? WrapperArg.ValueArg)?.value) {
    is SqlValue.Literal -> SqlFragment(
        value.unquoted,
        // 字面量里用户自写的 `?` 也是一次参数占位，须占位以保持参数表对齐
        List(placeholderPositions(value.unquoted).size) { UNKNOWN_PARAM },
    )
    is SqlValue.Placeholder -> value.fragment
    else -> null
}

/**
 * 首参是否为布尔条件前缀（`true`/`false` 字面量或运行时布尔表达式占位符）；列引用（ColumnArg）恒为列。
 *
 * D284：从三处（[MpjJoinSupport] / [MpjLambdaConverter] / 本文件的 [MpjQueryConverter]）收敛到一处——
 * 「哪些实参算条件前缀」是与 join 名族绑定的同一语义，三份私有副本一改就漂（L117）。
 */
internal fun isFlagArgument(arg: WrapperArg): Boolean {
    if (arg is WrapperArg.ColumnArg) return false
    val value = arg.asValue()
    // T-UpdateSetSqlConcat：带片段形态的运行期实参是 SQL 片段（`leftJoin("... " + x, ...)`），
    // 不是布尔前缀——否则片段会被当 flag 吞掉，真正的片段位被错取成第二参
    if (value is SqlValue.Placeholder && arg.asSqlFragment() != null) return false
    return when (value) {
        is SqlValue.Literal -> value.unquoted == "true" || value.unquoted == "false"
        is SqlValue.Placeholder -> true
        else -> false
    }
}

/**
 * D285/D290：解析失败的**结构方法**调用 → 面板留痕用的名字（`leftJoin(address t1)` / `union(RefundEntity)`）。
 *
 * 为什么带实参原文：失败时用户最需要知道「哪一条没了」。只写方法名的话，
 * 一条链上两个 `leftJoin`（或两个 `fill`）就无法区分——而这正是「子句静默消失」最难自查的地方
 * （少一张表 = 笛卡尔积、少一段 UNION = 结果集少一半，SQL 语法照常合法，肉眼根本看不出）。
 *
 * D290：入参从「仅 join」泛化为「任何结构方法调用」——join 与 union/from/around/fill/selectCollection
 * 共用同一份摘要实现（L117：名字族规则必须同源，不得复制第二份）。
 *
 * 形态与 [UpdateJoinConverter] 的 `unparsedSets` 同款（`setApply(...)` 原文摘要），
 * 两条留痕最终都进面板同一条红字（`unknownMethods` 池），措辞一致。
 */
internal fun callSummaryLabel(call: WrapperCall): String =
    "${call.methodName}(${call.args.joinToString(", ") { arg -> callArgLabel(arg) }})"

/**

 * D285/D290：该结构方法调用是**被条件前缀关掉**的（`leftJoin(false, "...")` / `around(false, f, l)`)
 * ——MPJ 整条跳过，正确的空语义。
 *
 * D290 泛化：判据本身与 join 名族解耦了——`around(boolean condition, String firstSql, String lastSql)`
 * 是 `Join` 接口上与 join 同款的 `maybeDo` 形态（MPJ 1.5.9 javap 实证），两处共用本判定。
 * 三个 join 解析入口 + MpjLambdaConverter 的 around 分支共用，避免「一处当失败留痕、一处当空语义」
 * 的口径漂移（L117）。

* D294：`selectAll(Class[, as])` 的列展开（MPJ 官方语义，两处 converter 共用）。
 *
 * MPJ 源码实证（`mybatis-plus-join-core-1.5.8-sources.jar`）：
 *
 * ```java
 * // MPJQueryWrapper.java:243-251 / MPJLambdaQueryWrapper.java:222-230
 * public final MPJQueryWrapper<T> selectAll(Class<?> clazz, String as) {
 *     TableInfo info = TableHelper.getAssert(clazz);
 *     if (mpjHasPK(info)) { selectColumns.add(as + DOT + info.getKeySqlSelect()); }
 *     selectColumns.addAll(info.getFieldList().stream()
 *         .map(i -> as + DOT + i.getSqlSelect()).collect(toList()));
 * }
 * ```
 *
 * 即**按指定实体的列 + 别名前缀展开**，与「无参全列」完全不是一回事。此前 `selectAll` 在
 * `SILENT_MPJ_QUERY` / `SILENT_MPJ_LAMBDA_QUERY` 白名单里（理由是「语义为全列，落 else 正确」），
 * 而两个 converter 都没实现它 → `selectAll(Address.class, "a")` 被静默渲染成**主表全列**，
 * SELECT 列表整段语义错且零提示。
 *
 * 本函数放在共享文件里而非各写一份：两处 converter 的语义逐字相同，复制必然漂移（L117）。
 *
 * @param call       `selectAll` 调用
 * @param mainTable  主表（单参形态的默认展开对象 + 别名来源）
 * @param mainAlias  主表别名（单参形态用它做前缀，与 MPJ 的 `alias` 字段等价）
 * @return 列清单；**解析不出实体时返回 null**（由调用方留痕——比静默产出主表全列安全）
 */
internal fun expandSelectAll(call: WrapperCall, mainTable: TableInfo, mainAlias: String): List<ColumnRef>? {
    // 首参必须能取到实体元数据；取不到就是「无法静态还原」→ null 交调用方留痕
    val entity = (call.args.getOrNull(0) as? WrapperArg.EntityRefArg)?.tableInfo ?: return null
    val target = if (entity.columns.isEmpty()) mainTable else entity
    if (target.columns.isEmpty()) return null
    // 第二参为别名字符串（MPJ `as`）；缺省用主表别名
    val alias = (call.args.getOrNull(1).asValue() as? SqlValue.Literal)?.unquoted?.takeIf { it.isNotBlank() }
        ?: mainAlias
    return target.columns.map { ColumnRef(tableAlias = alias, columnName = it.columnName) }
}

/**
 * D311：MPJ 无显式别名 join 的默认别名——**`t` + 全局表序号**，不是实体类名首字母小写。
 *
 * 与 MPJ 1.5.8 真实渲染逐字核对（脱离数据源直接调 `getFrom()`，一次性探针实测）：
 * ```
 * leftJoin(AddressDO.class, AddressDO::getUserId, UserDO::getId)
 *   → LEFT JOIN user_address t1 ON (t1.user_id = t.id)
 * 再 leftJoin(AreaDO.class, ...) → ... LEFT JOIN user_area t2 ON (t2.user_id = t.id)
 * leftJoin(AddressDO.class, "addr", ...) → LEFT JOIN user_address addr  （但**仍占用一个序号**：
 *   其后第一个无别名 join 是 t2，不是 t1）
 * leftJoin("user_dept d ON d.user_id = t.id")（字符串 SQL 形态）→ **不占序号**（t1 仍给下一个类 join）
 * ```
 * 依据：`JoinAbstractLambdaWrapper.java:458-472` 取 `newIndex = tableIndex`（从 1 起、每个**类** join
 * 自增），无别名时写 `hasAlias=false` + `alias=subTableAlias("t")`；渲染时
 * `hasAlias ? alias : alias + index` 才补序号（同文件 :400，`TableList.java:89/165/175/190` 同口径）。
 * 字符串 SQL join 走 `instanceEmpty()`（:491），不进 `tableIndex`，所以不占号。
 *
 * 已知边界：`ConfigProperties.tableAlias` 默认 `t`，但 MPJ 允许用户全局改前缀；本仓固定按默认值推断
 * （计划册 §四 已登记为已知边界，不在本任务解决）。
 */
internal object MpjDefaultJoinAlias {
    /** 默认前缀（`ConfigProperties.tableAlias` 默认值）。 */
    const val PREFIX = "t"

    /**
     * 该 join 调用是否**参与表序号分配**（类形态）。
     *
     * 与 [MpjJoinSupport.parseJoin] 的形态 5/6 判定同源：首参为实体引用（`XxxDO.class`）或类名字面量
     * 才是类 join；字符串 SQL join（含空格/括号/`{`/独立 `on`）与自定义关键字 `join(keyWord, cond, sql)`
     * 走 `instanceEmpty()`，不占号。
     */
    fun isClassJoin(call: WrapperCall): Boolean {
        if (call.methodName !in MpjJoinSupport.JOIN_METHODS) return false
        if (call.methodName == "join") return false
        val first = call.args.getOrNull(0) ?: return false
        if (first is WrapperArg.EntityRefArg) return true
        if (first is WrapperArg.ValueArg) {
            // `leftJoin(false, "...")`：首参是条件前缀，不是表
            if (isFlagArgument(first)) return false
            val text = first.asSqlFragment()?.text ?: return false
            // 与 parseJoin 的字符串 SQL 判定互斥：含 SQL 结构的不是类 join（`.class` 明确是类）
            if (text.trimEnd().endsWith(".class")) return true
            return !(text.contains(' ') || text.contains('(') || text.contains('{'))
        }
        return false
    }
}

/**
 * D311：一次 join 解析的**唯一**别名事实来源——`parseJoin`（ON/FROM 两侧）、`buildAliasToTable`、
 * `attributeJoinColumns`（列归属）、`delete` 目标全部从这一份读，避免各算一份导致 ON 与 FROM 对不上
 * （A47 的 `Unknown column`）。键用**调用对象身份**而非内容：同一条链上两个逐字相同的 join 是两个不同
 * 的表序号，内容相等不能合并。
 */
internal class MpjJoinAliases(
    private val byCall: Map<WrapperCall, String>,
    /** 实体类名（简单名/全限定名都登记）→ join 别名；同一类多次 join 取**首个**（对齐 `TableList.getByClassFirst`）。 */
    val classToAlias: Map<String, String>,
    /** join 别名 → 关联表 [TableInfo]（供 fill 等按别名反查）。 */
    val aliasToTable: Map<String, TableInfo>,
) {
    /** 该次 join 的别名；非类 join 或未分配返回 null。 */
    fun aliasOf(call: WrapperCall): String? = byCall[call]
}

/**
 * D311：显式别名（`leftJoin(Class, "rel", ...)`）——优先于序号，但**仍占用一个序号**。
 *
 * 覆盖 MpjLambdaConverter 既有分派的别名位形态（L117：`parseJoin` 与 [assignMpjJoinAliases] 共用本函数，
 * 不各写一份）：
 *  - 5 参右别名 `(Class, "别名", 左列, "右别名", 右列)` → 第 2 参
 *  - 5 参别名 + ext `(Class, "别名", 左列, 右列, ext -> ...)` → 第 2 参
 *  - 4 参带别名 `(Class, "别名", 左列, 右列)` / `(Class, "别名", on -> ...)` → 第 2 参
 *  - 子表 MConsumer 带别名 `(Class, table -> ..., "别名", 左列, 右列)` → 第 3 参
 *  - 4 参右别名 `(Class, 左列, "右别名", 右列)` → 右别名作用于**主表**，不是本表别名 → null
 */
internal fun explicitJoinAlias(call: WrapperCall): String? {
    val args = call.args
    fun literal(index: Int): String? =
        (args.getOrNull(index) as? WrapperArg.ValueArg)?.value
            ?.let { (it as? SqlValue.Literal)?.unquoted?.takeIf { text -> text.isNotEmpty() } }

    return when {
        // 子表 MConsumer 带别名：(Class, MConsumer, "别名", 左列, 右列)
        args.size >= 5 && args[1] is WrapperArg.NestedArg && args[2] is WrapperArg.ValueArg &&
            args[3] is WrapperArg.ColumnArg -> literal(2)
        // 5 参右别名 / 别名 + ext：第 2 参为别名
        args.size == 5 && args[1] is WrapperArg.ValueArg && args[2] is WrapperArg.ColumnArg -> literal(1)
        // 4 参带别名（列对 / on lambda）
        args.size == 4 && args[1] is WrapperArg.ValueArg && args[2] !is WrapperArg.ColumnArg -> literal(1)
        args.size == 4 && args[1] is WrapperArg.ValueArg && args[2] is WrapperArg.ColumnArg &&
            args[3] is WrapperArg.ColumnArg -> literal(1)
        else -> null
    }
}

/**
 * D311：按**调用顺序**给类 join 分配 MPJ 真实别名（`t1`、`t2`…；显式别名优先但仍占号）。
 *
 * @param joinCalls 链上全部 join 调用（**必须是完整列表**：被 selectCollection 去重掉的普通 join
 *   在 MPJ 里依然存在且占号，少传会导致其后所有序号前移）
 */
internal fun assignMpjJoinAliases(joinCalls: List<WrapperCall>): MpjJoinAliases {
    val byCall = java.util.IdentityHashMap<WrapperCall, String>()
    val classToAlias = LinkedHashMap<String, String>()
    val aliasToTable = LinkedHashMap<String, TableInfo>()
    var nextIndex = 1
    for (call in joinCalls) {
        if (!MpjDefaultJoinAlias.isClassJoin(call)) continue
        val index = nextIndex++
        val alias = explicitJoinAlias(call) ?: (MpjDefaultJoinAlias.PREFIX + index)
        byCall[call] = alias
        val tableInfo = (call.args.getOrNull(0) as? WrapperArg.EntityRefArg)?.tableInfo
        if (tableInfo != null) {
            classToAlias.putIfAbsent(tableInfo.entityClassName, alias)
            aliasToTable.putIfAbsent(alias, tableInfo)
        } else {
            val className = (call.args.getOrNull(0).asValue() as? SqlValue.Literal)
                ?.raw?.removeSuffix(".class")?.trim()
            if (!className.isNullOrEmpty()) classToAlias.putIfAbsent(className, alias)
        }
    }
    return MpjJoinAliases(byCall, classToAlias, aliasToTable)
}

/**
 * D285：该 join 调用是**被条件前缀关掉**的（`leftJoin(false, "...")`）——MPJ 整条跳过，正确的空语义。

 *
 * 只认**静态可判的 false 字面量**：运行期布尔占位符无从定值，按「可能存在」处理
 * （与 [QueryWrapperParser] 的 toggle 口径一致——宁可多渲染一条也不静默丢）。
 *
 * ⚠ 不是所有布尔实参都是条件前缀：`union(Class, boolean brackets, Consumer)` 的布尔是
 * **括号开关**（false=不加括号，UNION 本身照常拼接），绝不能按本函数判跳过。
 */
internal fun isSkippedByConditionFlag(call: WrapperCall): Boolean =
    call.args.size >= 2 && isFalseLiteral(call.args.getOrNull(0))

/**
 * D290：实参是否为**静态可判的 `false` 字面量**。
 *
 * 「条件为 false 即整条跳过」是 MPJ 结构方法（join / around / converter 侧的 fill）共有的
 * 空语义口径，不是 join 专有——D290 把最底层的判据抽出来，[isSkippedByConditionFlag]（首参形态）
 * 与 fill 的「第 4 参 condition=false」共用它（L117）。
 */
internal fun isFalseLiteral(arg: WrapperArg?): Boolean =
    (arg?.asValue() as? SqlValue.Literal)?.unquoted == "false"

/**
 * D289：从链上取 `last(...)` 的**原生尾缀**（`AND (last_total - 1 >= 0)` 这类防超发兜底）。
 *
 * 为什么抽成共享函数：这条判据此前在 [LambdaUpdateConverter] / [UpdateJoinConverter] 里各有一份
 * 逐字相同的实现，而 [cn.song.mybatisplus.visualizer.ui.SqlPreviewService] 的实体更新分支
 * **整个没取**（`rawTail` 一次都没被渲染过）。三处描述的是同一个语义——「写族把 last 渲染进
 * rawTail」——按 L117，同语义规则的副本必须同源，否则一处改判据另两处跟不动。
 *
 * 语义边界（与 [QueryWrapperParser] 的 `last` 分支互补）：
 *  - 前缀是 `limit` → MP 的 LIMIT 语义位，由 [QueryWrapperParser.parseLimit] 处理，这里返回 null；
 *  - 其余形态 → MP 的原生尾缀透传，原样追加到语句末尾。
 *
 * **D293**：取**最后**一条，不是第一条。MP 的 `last()` 是覆盖语义
 * （`AbstractWrapper.java:264-269` 的 `lastSql.setStringValue(SPACE + lastSql)`），
 * 多次调用只有最后一次生效。`firstOrNull` 恰好取反——链上写两次 `last(...)` 时，
 * 预览渲染的是用户实际**不执行**的那条条件。这不是「少渲染」而是「渲染错内容」，
 * 面板上看着完全正常，比丢弃更难察觉。
 *
 * **D297**：覆盖语义的完整形态——先取**最后一条**，再按形态分流。D293 的「最后一条**非** limit」
 * 只修了一半：`last("AND x = 1").last("limit 10")` 在 MP 里的最终 lastSql 是 `" limit 10"`，
 * 非 limit 那条根本不执行，而旧判据会把它渲染出来（同样是「渲染了不执行的」）。
 * 现在最后一条是 LIMIT 形态 → 返回 null（LIMIT 由 `limit` 字段处理，见 [QueryWrapperParser.parseLimit]）；
 * 否则原样透传。
 *
 * @return 最后一条 `last(...)` 的尾缀片段（文本 + 占位符来源成对）；末条为 LIMIT 形态或没有则 null
 */
internal fun rawTailFragment(chain: WrapperChain): SqlFragment? {
    val lastCall = chain.calls.lastOrNull { it.methodName == RAW_TAIL_METHOD } ?: return null
    val fragment = lastCall.args.firstOrNull().asSqlFragment() ?: return null
    return if (isLimitTail(fragment.text)) null else fragment
}

/** [rawTailFragment] 对应的 MP 链方法名（`last`）。 */
internal const val RAW_TAIL_METHOD = "last"

/**
 * 留痕标签是否属于 `last`（尾缀方法）。
 *
 * **必须用这个判据，不要再写 `it == RAW_TAIL_METHOD`**：D299 把留痕粒度升级为
 * `方法名(实参摘要)` 之后，标签形态是 `last(AND flag = 1)` 而不是 `last`，
 * 等值比较全部失配——本轮合并态实测因此有 4 条用例变红（三处过滤点里只有一处跟着改了）。
 *
 * 判据两侧同源（L117）：`== "last"`（裸名，D299 之前的旧标签/无实参时的兜底）与
 * `startsWith("last(")`（带摘要）都算命中。
 */
internal fun isRawTailLabel(label: String): Boolean =
    label == RAW_TAIL_METHOD || label.startsWith("$RAW_TAIL_METHOD(")

/**
 * D297（L117）：`last(...)` 片段是否落在 MP 的 **LIMIT 语义位**（`limit ...`，前导空白容忍）。
 *
 * [rawTailFragment] 与 [QueryWrapperParser] 的 `isLimitPrefixed` 共用本函数——此前两侧各写一份，
 * 且 rawTailFragment 少了 `trimStart()`：`last("  LIMIT 10")` 一侧判成 limit、另一侧判成尾缀，
 * 同一条调用能同时被渲染成 LIMIT 和尾缀（判据不同源）。
 */
internal fun isLimitTail(text: String): Boolean = text.trimStart().startsWith("limit", ignoreCase = true)

/** 结构方法实参的短标签：字面量原文、列名、嵌套/lambda 体用省略号。 */
private fun callArgLabel(arg: WrapperArg): String = when (arg) {
    is WrapperArg.ColumnArg -> arg.column.columnName
    is WrapperArg.ValueArg -> when (val value = arg.value) {
        is SqlValue.Literal -> value.unquoted
        is SqlValue.Placeholder -> value.source
    }
    else -> "…"
}

/**
 * 片段模板渲染（T-UpdateSetSqlConcat）：`{i}` 绑定参数替换 + 按最终文本顺序收集占位符来源。
 *
 * - `{i}`：替换为第 i 个绑定值（字面量取 `raw`、运行期值写 `?` 并登记来源）；
 *   绑定值缺失（null）时保留 `{i}` 原样（与既有 `replace` 跳过语义一致）
 * - 模板自带的 `?`：按顺序消耗 [fragment] 的来源，**只认真实占位符位点**
 *   （字符串字面量/注释内的 `?` 不消耗、不登记——`first("/*+ ...(" + ms + ") */")` 这类不能凭空多出来源）
 * - 自带来源不足时补中性来源 [UNKNOWN_PARAM]，**宁可名字含糊也不能让参数表整体错位**
 */
internal fun renderSqlFragment(fragment: SqlFragment, values: List<SqlValue?>): SqlFragment {
    val template = fragment.text
    val templatePlaceholders = placeholderPositions(template).toSet()
    val text = StringBuilder(template.length + 8)
    // 输出文本位点 → 来源；最后按输出的真实占位符位点过滤（`{i}` 插进注释/引号时不留痕）
    val marks = mutableListOf<Pair<Int, String>>()
    var index = 0
    var paramIndex = 0
    while (index < template.length) {
        if (template[index] == '{') {
            val close = template.indexOf('}', index)
            val binding = if (close > index) template.substring(index + 1, close).toIntOrNull() else null
            if (binding != null && binding < values.size) {
                when (val value = values[binding]) {
                    null -> text.append(template, index, close + 1)
                    is SqlValue.Literal -> {
                        value.raw.forEachIndexed { i, ch ->
                            if (ch == '?') marks += (text.length + i) to UNKNOWN_PARAM
                        }
                        text.append(value.raw)
                    }
                    is SqlValue.Placeholder -> {
                        marks += text.length to value.source
                        text.append('?')
                    }
                }
                index = close + 1
                continue
            }
        }
        if (template[index] == '?' && index in templatePlaceholders) {
            marks += text.length to (fragment.params.getOrNull(paramIndex) ?: UNKNOWN_PARAM)
            paramIndex++
        }
        text.append(template[index])
        index++
    }
    val effective = placeholderPositions(text.toString()).toSet()
    return SqlFragment(text.toString(), marks.filter { it.first in effective }.map { it.second })
}

/** 片段中无来源可追溯的占位符所用的中性来源名。 */
internal const val UNKNOWN_PARAM = "?"

/**
 * 为列引用补表别名（MPJ 主表场景），已有别名时保持不变。
 */
fun ColumnRef.withTableAlias(alias: String): ColumnRef =
    if (tableAlias == null) copy(tableAlias = alias) else this

/**
 * MPJ join 解析共享辅助（T-M21-08）：UpdateJoin/DeleteJoinConverter 复用。
 *
 * 复用策略说明：[MpjLambdaConverter.parseJoin] 为 private 且含 T-M21-02 扩展重载
 * （5 参右别名 / ext MFunction / 子表 MConsumer 子查询 join），不在本任务改动范围——
 * 此处实现联表更新/删除需要的**核心 ON 形态**（与 MpjLambdaConverter 既有分派对齐）：
 *  1. 三参 `leftJoin(Class, 关联表字段, 主表字段)` → ON 别名.左 = 主别名.右
 *  2. 四参带别名 `leftJoin(Class, "rel", 关联表字段, 主表字段)`
 *  3. `on(col1, col2)` 两列比较（left 主表列、right 关联表列）
 *  4. lambda ON `leftJoin(Class, on -> on.eq(...))`（含四参别名 + lambda ON）
 *  5. 字符串 SQL join `leftJoin("address t1 on t1.user_id = t.id"[, args])` 原样透传（{i} 参数替换）
 *  6. 自定义关键字 `join("FULL JOIN", condition, "sql"[, args])`
 *
 * 关联表信息：优先 psi 层解析的 [WrapperArg.EntityRefArg]（F-13 注解），否则按类名 snake_case 兜底
 * （统一入口 [EntityResolver.inferDecoratedTableName]）。
 */
internal object MpjJoinSupport {

    /** 联表方法全集（leftJoin/innerJoin/rightJoin/fullJoin + join 自定义关键字，官方 API）。 */
    val JOIN_METHODS: Set<String> = setOf("leftJoin", "innerJoin", "rightJoin", "fullJoin", "join")

    /**
     * 解析 join 调用 → 联表子句（核心形态，见类 KDoc）。
     *
     * @param call      join 调用（psi 层已解析实参）
     * @param mainAlias 主表别名（ON 右列归属）
     * @param project   调用方项目（T-FS-04）：类名兜底推断（关联实体类 PSI 不可解析时）
     *   按该项目读项目级表配置；null = 未提供（沿用「首个打开项目」既有语义）
     * @param aliases   D311：调用方按**完整 joinCalls 列表**预先分配好的别名表（见 [assignMpjJoinAliases]）。
     *   必须与 FROM 侧同一份——传 null 时该次 join 单独算别名（只用于没有序号语义的旁路调用，
     *   会让连续多个无别名 join 都得到 `t1`，勿在正常解析路径使用）
     */
    fun parseJoin(
        call: WrapperCall,
        mainAlias: String,
        project: Project? = null,
        aliases: MpjJoinAliases? = null,
    ): JoinClause? {
        val type = when (call.methodName) {
            "leftJoin" -> JoinType.LEFT
            "innerJoin" -> JoinType.INNER
            "rightJoin" -> JoinType.RIGHT
            "fullJoin" -> JoinType.FULL
            // 自定义关键字：实际连接词来自首参（customKeyword 覆盖 type），type 只是占位
            "join" -> JoinType.INNER
            // D284：**不再兜底猜类型**。写族此前用的是 INNER，同样属「语法合法、语义错、零提示」。
            // 调用方已按 JOIN_METHODS 过滤，走到这里说明名字不在集合内——返回 null 由调用方留痕。
            else -> return null
        }
        val args = call.args

        // 6. 自定义关键字 join：join("FULL JOIN", condition, "address t1 on ..."[, args])
        if (call.methodName == "join") {
            val keyword = (args.getOrNull(0).asValue() as? SqlValue.Literal)?.unquoted ?: return null
            // T-UpdateSetSqlConcat：片段位取 asSqlFragment（模板含运行期段时静态段保留、运行期段写 `?`）
            val joinSql = args.getOrNull(2).asSqlFragment() ?: return null
            val rendered = renderSqlFragment(joinSql, args.drop(3).map { it.asValue() })
            return JoinClause(
                type, "", "", emptyList(),
                rawSql = rendered.text, rawParams = rendered.params, customKeyword = keyword,
            )
        }

        // 5. 字符串 SQL join：leftJoin("address t1 on t1.user_id = t.id"[, args])——
        //    首参为含 SQL 结构（空格/括号/{i} 占位）的 SQL 片段；纯类名（CamelCase，无空格）走类名形态
        val first = args.getOrNull(0)
        if (first is WrapperArg.ValueArg) {
            // T-UpdateSetSqlConcat：首参含运行期段时静态结构仍在，不再整段丢弃
            val text = first.asSqlFragment()?.text ?: return null
            if (!text.trimEnd().endsWith(".class") &&
                (text.contains(' ') || text.contains('(') || text.contains('{'))
            ) {
                val startIndex = if (args.size >= 2 && isFlagArgument(args[0])) 1 else 0
                val sql = args.getOrNull(startIndex).asSqlFragment() ?: return null
                val rendered = renderSqlFragment(sql, args.drop(startIndex + 1).map { it.asValue() })
                return JoinClause(type, "", "", emptyList(), rawSql = rendered.text, rawParams = rendered.params)
            }
        }

        val (tableInfo, className) = when (val arg = call.args.getOrNull(0)) {
            is WrapperArg.EntityRefArg -> arg.tableInfo to arg.tableInfo.entityClassName
            is WrapperArg.ValueArg -> {
                val cn = (arg.value as? SqlValue.Literal)?.raw?.removeSuffix(".class")?.trim() ?: return null
                null to cn
            }
            else -> return null
        }
        if (className.isEmpty()) return null

        // T-M19.4：子表推断走统一入口（策略 + 修饰链，全局语义）
        // T-FS-04：类名兜底推断显式传调用方 project——多项目同开且项目级表配置不同时，
        // 表名修饰不再受「首个打开项目」影响（project 由 SPI 入参透传，null 时行为不变）
        val tableName = tableInfo?.tableName ?: EntityResolver.inferDecoratedTableName(className, project)
        // D311：别名优先取调用方预分配的 MPJ 真实值（显式别名 / t+全局序号）；缺省时按单条 join 现算
        // （显式别名形态仍优先于序号；序号兜底用共享函数，不再回落「类名首字母小写」）
        var alias = aliases?.aliasOf(call)
            ?: explicitJoinAlias(call)
            ?: (MpjDefaultJoinAlias.PREFIX + 1)
        val onConditions = mutableListOf<Condition>()

        val rest = call.args.drop(1)
        val firstRest = rest.getOrNull(0)
        when {
            // 4. lambda ON：leftJoin(Class, on -> on.eq(...).eq(...))
            firstRest is WrapperArg.NestedArg ->
                onConditions += parseOnLambda(firstRest.chain, alias, mainAlias)

            else -> {
                var index = 0
                // 2. 四参带别名：leftJoin(Class, "rel", 关联表字段, 主表字段)
                if (firstRest is WrapperArg.ValueArg) {
                    val aliasText = (firstRest.value as? SqlValue.Literal)?.unquoted
                    if (!aliasText.isNullOrEmpty()) {
                        alias = aliasText
                        index = 1
                    }
                }
                val aliasNext = rest.getOrNull(index)
                when {
                    // 4b. 四参别名 + lambda ON：leftJoin(Class, "t1", on -> ...)
                    aliasNext is WrapperArg.NestedArg ->
                        onConditions += parseOnLambda(aliasNext.chain, alias, mainAlias)
                    // 3. on(col1, col2)：left 主表列、right 关联表列
                    aliasNext is WrapperArg.OnConditionArg ->
                        onConditions += rest.drop(index).mapNotNull { arg ->
                            (arg as? WrapperArg.OnConditionArg)?.let { oc ->
                                Condition.ColumnComparison(
                                    left = oc.left.withTableAlias(mainAlias),
                                    right = oc.right.withTableAlias(alias),
                                )
                            }
                        }
                    else -> {
                        // 1. 三参：leftJoin(Class, 关联表字段, 主表字段) → ON alias.左 = mainAlias.右
                        val left = rest.getOrNull(index) as? WrapperArg.ColumnArg
                        val right = rest.getOrNull(index + 1) as? WrapperArg.ColumnArg
                        if (left != null && right != null) {
                            onConditions += Condition.ColumnComparison(
                                left = left.column.withTableAlias(alias),
                                right = right.column.withTableAlias(mainAlias),
                            )
                        }
                    }
                }
            }
        }
        return JoinClause(type, tableName, alias, onConditions)
    }

    /**
     * lambda ON 条件解析（P13 形态）：`leftJoin(Class, on -> on.eq(...))`。
     *  - `eq/ne(col, 列|值)`：列可为方法引用（按左右归属加别名）或字符串列/表达式（原样透传）；
     *  - 右参为字符串且含 `.`（`eq("t1.workflow_id", "t.id")`）→ 字符串列引用，生成列对列比较；
     *    否则为字符串值（`eq("t2.script_status", "1")` → `= '1'`）；
     *  - `apply(sql)`：Raw 条件原样透传。
     */
    private fun parseOnLambda(chain: WrapperChain, alias: String, mainAlias: String): List<Condition> =
        chain.calls.mapNotNull { call ->
            when (call.methodName) {
                "eq", "ne" -> {
                    val left = call.args.getOrNull(0)
                    val leftCol = when (left) {
                        is WrapperArg.ColumnArg -> left.column.withTableAlias(alias)
                        is WrapperArg.ValueArg ->
                            (left.value as? SqlValue.Literal)?.let { ColumnRef(columnName = it.unquoted) }
                        else -> null
                    } ?: return@mapNotNull null
                    val right = call.args.getOrNull(1)
                    when (right) {
                        is WrapperArg.ColumnArg ->
                            Condition.ColumnComparison(
                                left = leftCol,
                                right = right.column.withTableAlias(mainAlias),
                            )
                        is WrapperArg.ValueArg -> {
                            val literal = right.value as? SqlValue.Literal
                            if (literal != null && literal.unquoted.contains('.')) {
                                // 字符串列引用形态（"t.id"）→ 列对列比较
                                Condition.ColumnComparison(
                                    left = leftCol,
                                    right = ColumnRef(columnName = literal.unquoted),
                                )
                            } else {
                                val value = right.asValue() ?: return@mapNotNull null
                                Condition.Simple(leftCol, if (call.methodName == "ne") "<>" else "=", value)
                            }
                        }
                        else -> {
                            val value = right?.asValue() ?: return@mapNotNull null
                            Condition.Simple(leftCol, if (call.methodName == "ne") "<>" else "=", value)
                        }
                    }
                }
                "apply" -> {
                    // T-UpdateSetSqlConcat：片段位取 asSqlFragment 并带来源（ON 里的 `?` 须按序登记）
                    val frag = call.args.firstOrNull().asSqlFragment() ?: return@mapNotNull null
                    Condition.Raw(frag.text, params = frag.params)
                }
                else -> null
            }
        }
}
