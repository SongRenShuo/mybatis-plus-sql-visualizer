package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.UpdateStatement

/**
 * 语句模型「留痕」→ 面板文案的唯一来源（D295）。
 *
 * ## 为什么单独成文件
 *
 * 这段文案原先内联在 [cn.song.mybatisplus.visualizer.ui.SqlPreviewService.buildWarning] 里，
 * 只有 Wrapper 链能用到（`buildPreviewResult` → `buildWarning`）。非 Wrapper 的三个家族
 * （EasyQuery / MyBatis Dynamic SQL / Querydsl）走 `SqlPreviewService.convertOtherOrm`，
 * 那条路**从不调 `buildWarning`**——于是同一批「解析不出来的链方法」在 Wrapper 链上有红字、
 * 在这三家上完全静默。
 *
 * D295 的本意不是让三条链各写一份相似的文案（那必然漂移，L117），而是让它们与 Wrapper 链
 * **逐字同源**：`buildWarning` 调这里的纯函数，三家 converter 也调这里的纯函数。
 *
 * ## 边界
 *
 * 这里**只**管两段与语句模型字段一一对应的文案：
 *  - [unknownMethodsWarning] ← [cn.song.mybatisplus.visualizer.model.SqlStatement.unknownMethods]
 *  - [unparsedSetsWarning] ← [cn.song.mybatisplus.visualizer.model.UpdateStatement.unparsedSets]
 *
 * 「无 WHERE 的 UPDATE/DELETE」那段（BlockAttack）**不在**这里——三条非 Wrapper 链各有自己的
 * 全表写警示（且措辞与 MP 的 BlockAttack 拦截器无关），拆出来会让两处文案互相污染。
 *
 * [conditionlessUnknownsRefusal] 是 D295 新增的拒绝文案：三条链此前在「零条件 + 有未识别方法」
 * 时会产出 `SELECT 全列 FROM 表`（无 WHERE、零警示）。拒绝形态与 Wrapper 路径（`SqlPreviewService`
 * 的 REFUSE_CONDITIONLESS）对齐：**SQL 置空 + 明确说明为什么不给**，绝不输出看起来正常的全表 SQL。
 * 判据后续收窄两档（[shouldRefuseConditionless] 的 KDoc 有实证）：只对 SELECT 生效、只认条件族留痕。
 */

/**
 * 未识别链方法留痕文案（D264 修5 / D278 缺口 C 的原文案，逐字搬来）。
 *
 * @param names 解析期未识别的链方法名（按出现顺序、已去重）
 * @return 文案；空表返回 null（无留痕即无红字）
 */
internal fun unknownMethodsWarning(names: List<String>): String? =
    names.takeIf { it.isNotEmpty() }?.let { list ->
        "⚠ [预览] 有 ${list.size} 个链方法无法静态解析，其条件未出现在 SQL 中：" +
            list.joinToString("、") { name -> "`$name`" }
    }

/**
 * SET 片段留痕文案（T-UpdateSetSqlConcat 原文案，逐字搬来）。
 *
 * @param sets 解析失败的 SET 调用原文
 * @return 文案；空表返回 null
 */
internal fun unparsedSetsWarning(sets: List<String>): String? =
    sets.takeIf { it.isNotEmpty() }?.let { list ->
        "⚠ [预览] 有 ${list.size} 处 SET 片段无法静态解析，已省略：" + list.joinToString("；")
    }

/**
 * 零条件 + 有未识别**条件族**段 → 拒绝产出文案（D295，对齐 Wrapper 路径 REFUSE_CONDITIONLESS）。
 *
 * 「零条件」本身不是问题（`queryable(X.class).selectAll()` 就是合法的全表查询）；问题是
 * **链上有我们解析不了的条件方法**——那些方法很可能正是 WHERE 的来源。此时产出全表 SQL，用户会
 * 以为该查询本就没有过滤条件（R10 事故形态的镜像）。
 *
 * 判据见 [shouldRefuseConditionless]（只对 SELECT、只认条件族留痕）。
 *
 * @param family 家族名（EasyQuery / MyBatis Dynamic SQL / Querydsl），进文案便于用户定位
 * @param names  未识别的链方法名
 */
internal fun conditionlessUnknownsRefusal(family: String, names: List<String>): String =
    "⚠ 检测到 $family 链，但无法解析其条件链：链上 " +
        names.joinToString("、") { "`$it`" } +
        " 无法静态展开，而其余调用不产生任何 WHERE 条件。" +
        "为避免输出**缺少 WHERE 的全表 SQL**，此处不提供预览。"

/**
 * 结构性留痕的方法名（投影 / 分组 / 排序 / 联表 / 分页 / 集合运算）。
 *
 * 这族方法丢失会让 SQL 少一段**结构**，但它们**不是 WHERE 的来源**——零条件闸门不能用它们
 * 作为「条件全丢」的证据。判据用「方法名 + `(`」精确匹配（不用裸前缀）：自研 wrapper 的
 * `selectByStatus(...)` 这类**可能**是条件来源的方法名不能被误判进结构族。
 *
 * 这张表只留这一份：Wrapper 路径的 REFUSE_CONDITIONLESS 与三条非 Wrapper 链共用（L117）。
 * **未列出的方法名一律按「可能是 WHERE 来源」处理**——保守方向是宁可拒绝，不产出缺条件的 SQL。
 */
private val STRUCTURAL_TRACE_METHODS = listOf(
    // 投影（SELECT 列表）/ INSERT 的列清单
    "select", "selectAll", "selectFilter", "selectAs", "selectMax", "selectMin",
    "selectSum", "selectCount", "selectAvg", "selectDistinct", "selectIgnore",
    "columns", "values",
    // 分组 / 排序 / 去重 / 分页
    "groupBy", "groupByStr", "having", "orderBy", "orderByStr",
    "orderByAsc", "orderByDesc", "orderByAscStr", "orderByDescStr",
    "limit", "last", "distinct", "fetchFirst", "offsetWhenPresent", "toPage", "toPageResult",
    // 联表 / 集合运算
    "join", "innerJoin", "leftJoin", "rightJoin", "fullJoin", "crossJoin", "fetchJoin",
    "union", "unionAll",
)

/** 留痕标签是否属于结构族（见 [STRUCTURAL_TRACE_METHODS]）。 */
internal fun isStructuralTrace(label: String): Boolean =
    STRUCTURAL_TRACE_METHODS.any { label == it || label.startsWith("$it(") }

/**
 * 留痕里是否存在**条件族**（可能是 WHERE 来源）的丢失。
 *
 * 只有条件族的丢失才能证明「用户写了 WHERE、我们没拿到」；结构族丢失说明的是
 * 「投影/分组/排序/联表少了一段」，与 WHERE 是否存在无关。
 */
internal fun hasConditionFamilyTrace(names: List<String>): Boolean =
    names.any { !isStructuralTrace(it) }

/**
 * 需要拒绝产出吗：**查询**零 WHERE 条件 **且** 留痕里有**条件族**丢失。
 *
 * 两条收窄都是合并态实测逼出来的（判据与 Wrapper 路径 `conditionlessUnknowns` 同源）：
 *  - **只对 SELECT 生效**：写语句沿用各家既有的「无 WHERE 将写全表」警示并照常渲染，
 *    与 Wrapper 路径的 BlockAttack 口径一致；整段拒绝会让用户连语句都看不到
 *    （MDS `deleteFrom(t).where(cond)`：条件全丢但语句本身仍要呈现 + 红字）。
 *  - **只认条件族留痕**：`selectFrom(x).groupBy(bad)` 这类本来就没有 WHERE 的查询，
 *    留痕全是结构族，拿它当「条件全丢」的证据会把合法查询整条拒掉（Querydsl Q7）。
 */
internal fun shouldRefuseConditionless(statement: SqlStatement?): Boolean =
    statement is SelectStatement &&
        statement.conditions.isEmpty() &&
        hasConditionFamilyTrace(statement.unknownMethods)

/**
 * 三条非 Wrapper 链的 warning 合成（D295）：家族自有警示 + 共享两段留痕。
 *
 * 顺序对齐 Wrapper 链的 `buildWarning` 口径：家族自有（全表写警示等）在前，
 * SET 片段留痕次之，链方法留痕最后。任何一段为空即不占位；全空返回 null（不出红字）。
 *
 * @param statement   语句模型（null = 写路径的 INSERT 模板，无 WHERE 语义）
 * @param ownWarning  家族自有警示（MDS/QD/EQ 的全表写警示）；无则 null
 */
internal fun mergedChainWarning(statement: SqlStatement?, ownWarning: String?): String? =
    listOfNotNull(
        ownWarning,
        unparsedSetsWarning((statement as? UpdateStatement)?.unparsedSets.orEmpty()),
        unknownMethodsWarning(statement?.unknownMethods.orEmpty()),
    ).joinToString("\n").ifBlank { null }
