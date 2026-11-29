package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import com.intellij.openapi.project.Project

/**
 * xbatis（原 mybatis-mp）QueryChain / UpdateChain / DeleteChain 转换器（XB，M44 其他 ORM 第一批，矩阵 §6）。
 *
 * 结构镜像 [LambdaQueryConverter] → [QueryWrapperParser] 委派：xbatis 条件方法名与 MP lambda
 * **高度重合**（javap cn.xbatis 1.10.8 `db.sql.api.cmd.executor.method.IConditionMethod` 与
 * 旧坐标 cn.mybatis-mp 1.8.1-RC3 实证：eq/ne/gt/lt/between/notBetween/in/notIn/isNull/isNotNull/
 * orderByAsc/orderByDesc/limit 与 MP 同名），差异方法名逐一归一化后委托 MP 解析器：
 *
 *  - `gte` / `lte`（xbatis 无 `ge`/`le` 短名）→ `ge` / `le`；
 *  - `like(LikeMode, col, v)`：xbatis 首参为 `db.sql.api.cmd.LikeMode` 枚举（ALL/LEFT/RIGHT）——
 *    映射 like / likeLeft / likeRight；`notLike` 同法；`iLike`/`notILike`（大小写不敏感）近似
 *    like/notLike（MySQL 默认 CI，方言差异注释见矩阵口径）；
 *  - `andNested(Consumer)` / `orNested(Consumer)` → `and` / `or`（嵌套 lambda 组）；
 *  - `empty/notEmpty`（xbatis 空串语义）→ **不归一化、不删除**：原样交给 [QueryWrapperParser]，
 *    由 parser 的未识别分支记名。此前在这里 `emptyList()` 是主动把一条本来能报的名字藏起来
 *    （DELETE 少 `notEmpty` = 多删空串以外的行），现在错误方向一致地变成可见（D302 X1）；
 *  - `where(Getter, Function)` / `and(Getter, Function)` 复杂 Function 条件形态 → 暂不建模。
 *
 * 终结点（get/getOptional/list/cursor/count/exists/paging/execute）由 WrapperLocator
 * chainTerminalMethodNames 剔除，不入链。链家族语义分派：
 *  - UpdateChain：`set(...)` 家族调用（javap IUpdateSetMethod）→ [UpdateStatement]；
 *  - DeleteChain：WrapperLocator 置 deleteConsumed → [DeleteStatement]；
 *  - QueryChain（默认）→ [QueryWrapperParser] SELECT。
 *
 * 双坐标（cn.xbatis. / cn.mybatis-mp.）识别见 WrapperLocator（FQN 前缀 + 工厂简名双重门控）。
 */
object XbatisConverter : WrapperConverter {

    override val supportedTypes: Set<WrapperType> = setOf(WrapperType.XBATIS)

    /** xbatis LikeMode 枚举引用占位文本特征（`LikeMode.ALL` / `db.sql.api.cmd.LikeMode.LEFT`）。 */
    private const val LIKE_MODE_MARKER = "LikeMode"

    /** xbatis set 家族方法名（javap IUpdateSetMethod：`set(...)` 全重载）。 */
    private val SET_METHODS: Set<String> = setOf("set")

    override fun convert(chain: WrapperChain, table: TableInfo, project: Project?): SqlStatement {
        // 归一化阶段丢弃/近似的名字（X3：未知 LikeMode 值）与 parser 的未识别名合并后一并带出
        val droppedNames = mutableListOf<String>()
        val calls = normalize(chain.calls, droppedNames)
        // 1. UpdateChain：set 调用存在 → UPDATE（set 列赋值 + 其余条件 WHERE）
        if (calls.any { it.methodName in SET_METHODS }) {
            return updateStatement(table, calls, droppedNames)
        }
        // 2. DeleteChain：条件链转 DELETE
        if (chain.deleteConsumed) {
            // D290：解析产物整体带出——只取 `.conditions` 会**丢掉 `.unknownMethods`**，
            // 于是 xbatis 自研链方法（如 `byKeyword`）在 DELETE 上零提示；DELETE 少条件是清表级别的
            // 后果，比 SELECT 少条件更危险，必须可见。
            val parsed = parseConditions(table, calls)
            return DeleteStatement(
                table, parsed.conditions,
                unknownMethods = (parsed.unknownMethods + droppedNames).distinct(),
            )
        }
        // 3. QueryChain（默认）：SELECT（方法名归一后与 MP lambda 语义一致，直接委托）
        val parsed = QueryWrapperParser(table).parse(chain.copy(calls = calls))
        return if (droppedNames.isEmpty()) {
            parsed
        } else {
            parsed.copy(unknownMethods = (parsed.unknownMethods + droppedNames).distinct())
        }
    }

    /**
     * 条件子集解析（嵌套链形态，复用 QueryWrapperParser 的条件树）。
     *
     * D290：返回**完整解析产物**而不是 `List<Condition>`——只取 conditions 会把解析期为
     * 「已识别但没还原出来」和「压根不认识」的方法名（[cn.song.mybatisplus.visualizer.model.SqlStatement.unknownMethods]）
     * 丢掉，DELETE / UPDATE 于是静默少条件。
     */
    private fun parseConditions(table: TableInfo, calls: List<WrapperCall>): SelectStatement {
        val nested = WrapperChain(WrapperType.NESTED, table.entityClassName, calls)
        return QueryWrapperParser(table).parse(nested)
    }

    // ------------------------------------------------------------------
    // 方法名归一化（xbatis → MP 解析器语义）
    // ------------------------------------------------------------------

    /**
     * 归一化 xbatis 差异方法名（见类 KDoc）；MP 同名方法原样保留。
     * like 族 LikeMode 首参移除并按模式归位 like/likeLeft/likeRight。
     *
     * @param dropped 归一化期无法确定语义的名字（X3：未知 LikeMode 值）——原样带出到面板，
     *                不做静默近似；由调用方并入语句的 `unknownMethods`。
     */
    private fun normalize(calls: List<WrapperCall>, dropped: MutableList<String>): List<WrapperCall> =
        calls.flatMap { call ->
            when {
                call.methodName in LIKE_MODE_METHODS -> normalizeLikeMode(call, dropped)
                call.methodName == "gte" -> listOf(call.copy(methodName = "ge"))
                call.methodName == "lte" -> listOf(call.copy(methodName = "le"))
                call.methodName == "andNested" -> listOf(call.copy(methodName = "and"))
                call.methodName == "orNested" -> listOf(call.copy(methodName = "or"))
                else -> listOf(call)
            }
        }

    /** xbatis like 族方法（javap IConditionMethod：like/notLike/iLike/notILike，首参 LikeMode）。 */
    private val LIKE_MODE_METHODS: Set<String> = setOf("like", "notLike", "iLike", "notILike")

    /**
     * like 族 LikeMode 首参归一化：`like(LikeMode.LEFT, col, v)` → `likeLeft(col, v)`。
     * 形态守卫：3 参且首参为非列引用（LikeMode 枚举引用占位）才按模式形态解析，
     * 其余形态（2 参直接 like）原样降级为 ANYWHERE。
     */
    private fun normalizeLikeMode(call: WrapperCall, dropped: MutableList<String>): List<WrapperCall> {
        val args = call.args
        if (args.size < 2) return listOf(call)
        val first = args.firstOrNull() as? WrapperArg.ValueArg
        val modeText = (first?.value as? SqlValue.Placeholder)?.source
            ?: (first?.value as? SqlValue.Literal)?.unquoted
        val hasMode = args.size >= 3 && modeText?.contains(LIKE_MODE_MARKER) == true
        val rest = if (hasMode) args.drop(1) else args
        val position = if (hasMode) likePositionOf(modeText.orEmpty()) else cn.song.mybatisplus.visualizer.model.LikePosition.ANYWHERE
        if (hasMode && position == null) {
            // X3：枚举值不在 LEFT/RIGHT/ALL 内（新版本 LikeMode 常量）——% 位置无法判定，
            // 按 ANYWHERE 近似渲染的同时必须记名，不能把未知模式当成 %v%。
            dropped += callSummaryLabel(call)
        }
        val effective = position ?: cn.song.mybatisplus.visualizer.model.LikePosition.ANYWHERE
        val baseName = when (call.methodName) {
            "iLike" -> "like"
            "notILike" -> "notLike"
            else -> call.methodName
        }
        val mapped = when (effective) {
            cn.song.mybatisplus.visualizer.model.LikePosition.LEFT -> if (baseName == "like") "likeLeft" else "notLikeLeft"
            cn.song.mybatisplus.visualizer.model.LikePosition.RIGHT -> if (baseName == "like") "likeRight" else "notLikeRight"
            else -> baseName
        }
        return listOf(WrapperCall(mapped, rest))
    }

    /** LikeMode 枚举文本（ALL/LEFT/RIGHT，末段大写）→ LikePosition；未知值返回 null（调用方记名）。 */
    private fun likePositionOf(modeText: String): cn.song.mybatisplus.visualizer.model.LikePosition? =
        when (modeText.substringAfterLast('.').uppercase()) {
            "LEFT" -> cn.song.mybatisplus.visualizer.model.LikePosition.LEFT
            "RIGHT" -> cn.song.mybatisplus.visualizer.model.LikePosition.RIGHT
            "ALL" -> cn.song.mybatisplus.visualizer.model.LikePosition.ANYWHERE
            else -> null
        }

    // ------------------------------------------------------------------
    // UPDATE / DELETE 语句构建
    // ------------------------------------------------------------------

    /**
     * UpdateChain set 调用 → SET 子句：`set(User::getName, "x")` → `SET user_name = 'x'`。
     *
     * X2：列/值还原不出时该列**不能静默不写**——`sets` 全空时生成器不拼 SET，产出
     * `UPDATE t_user WHERE ...`（语法非法）。失败调用原文进 [UpdateStatement.unparsedSets]，
     * `buildWarning` 已渲染该字段，故零 UI 改动即可见。
     */
    private fun updateStatement(
        table: TableInfo,
        calls: List<WrapperCall>,
        droppedNames: List<String>,
    ): SqlStatement {
        val unparsedSets = mutableListOf<String>()
        val sets = calls.filter { it.methodName in SET_METHODS }.mapNotNull { call ->
            val column = call.args.getOrNull(0).asColumn()?.columnName
            if (column == null) {
                unparsedSets += callSummaryLabel(call)
                return@mapNotNull null
            }
            val value = call.args.getOrNull(1).asValue()
            if (value == null) {
                unparsedSets += callSummaryLabel(call)
                return@mapNotNull null
            }
            cn.song.mybatisplus.visualizer.model.SetClause(column = ColumnRef(columnName = column), value = value)
        }
        // D290：同 DELETE——未识别方法名随语句带出（少条件的 UPDATE 命中行集合比预期大得多）
        val parsed = parseConditions(table, calls.filterNot { it.methodName in SET_METHODS })
        return UpdateStatement(
            table, sets, parsed.conditions,
            unparsedSets = unparsedSets,
            unknownMethods = (parsed.unknownMethods + droppedNames).distinct(),
        )
    }
}
