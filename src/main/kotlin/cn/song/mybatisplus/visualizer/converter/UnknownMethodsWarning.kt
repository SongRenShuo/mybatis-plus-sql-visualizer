package cn.song.mybatisplus.visualizer.converter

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
 * 零条件 + 有未识别条件段 → 拒绝产出文案（D295，对齐 Wrapper 路径 REFUSE_CONDITIONLESS）。
 *
 * 「零条件」本身不是问题（`queryable(X.class).selectAll()` 就是合法的全表查询）；问题是
 * **链上有我们解析不了的方法**——那些方法很可能正是 WHERE 的来源。此时产出全表 SQL，用户会
 * 以为该查询本就没有过滤条件（R10 事故形态的镜像）。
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
 * 需要拒绝产出吗：零 WHERE 条件 **且** 链上有未识别的条件段。
 *
 * 判据与 Wrapper 路径的 `conditionlessUnknowns` 同源
 * （`conditions.isEmpty() && unknownMethods.isNotEmpty()`），三条非 Wrapper 链共用同一实现，
 * 避免三处各写一份后漂移。`statement == null`（写路径的 INSERT 模板）不适用本判据。
 */
internal fun shouldRefuseConditionless(statement: SqlStatement?): Boolean =
    statement != null &&
        statement.conditions.isEmpty() &&
        statement.unknownMethods.isNotEmpty()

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
