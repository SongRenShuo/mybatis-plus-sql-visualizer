package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.LikePosition

/**
 * Map 参数 key 后缀算子（T-MSW 自研 JPA Map 后缀算子预览）。
 *
 * 场景：自定义 DAO 用 `Map<String, Object>` 传条件，key 形如 `name_like` / `age_gt` /
 * `case_id_eq` / `create_time_orderBy`。本枚举是「后缀 → 语义」的唯一事实源，
 * 供定位器（[MapParamsQueryLocator]）与条件构建器（`MapParamsConditionBuilder`）共用。
 *
 * 后缀匹配规则（见 [MapSuffixOperator.parse]）：
 *  - 按**最后一个** `_` 切分，故属性名里的下划线（`case_id_eq`）天然保留；
 *  - 后缀大小写不敏感（`name_LIKE` 等同 `name_like`）；
 *  - 无 `_` 的 key 视为等值（EQ），由调用方补 warning；
 *  - 未知后缀不猜语义（[ParsedMapSuffixKey.op] = null + [ParsedMapSuffixKey.unsupportedSuffix]）。
 *
 * 别名来源有两族（T-JpaGenericCoreMapParams T3）：
 *  - **通用约定**：`likeLeft` / `likeRight` / `startswith` / `contains` 这类语义化写法；
 *  - **用户薄封装框架的实际后缀**（`CoreCurdService.initPredicate`）：`likeR` / `likeL`、
 *    `gtFormatDate` / `gtFormatDateTime`（及 `lt` / `ge` / `le` 同族）、`sgt` / `slt` / `sge` / `sle`、
 *    `dgt` / `dlt` / `dge` / `dle`、`inInteger`，以及 `invokeMethod` 兜底的 CriteriaBuilder 方法名
 *    （`equal` / `notEqual` / `greaterThan` / `greaterThanOrEqualTo` / `lessThan` / `lessThanOrEqualTo` /
 *    `notLike`）。
 *
 * 只做「后缀 → 算子」映射：用户框架在这些分支里对**值**做的转换（`DateUtil.parse` 格式化、
 * `Integer.valueOf`）**不复现**，由 [MapSuffixOperator.valueTransform] 标出并在定位器侧给可见 warning。
 * 未知后缀仍按「不猜」处理。
 *
 * @param aliases    该算子的后缀别名集合（声明侧全小写，[MapSuffixOperator.parse] 比对时对输入做 lowercase）
 * @param queryLevel true 表示该算子作用于查询级子句（ORDER BY / GROUP BY），不进 WHERE
 */
enum class MapSuffixOp(val aliases: Set<String>, val queryLevel: Boolean = false) {
    EQ(setOf("eq", "equal", "is")),
    NE(setOf("ne", "neq", "noteq", "notequal")),
    GT(setOf("gt", "greaterthan", "gtformatdate", "gtformatdatetime", "sgt", "dgt")),
    GE(setOf("ge", "gte", "greaterthanorequalto", "geformatdate", "geformatdatetime", "sge", "dge")),
    LT(setOf("lt", "lessthan", "ltformatdate", "ltformatdatetime", "slt", "dlt")),
    LE(setOf("le", "lte", "lessthanorequalto", "leformatdate", "leformatdatetime", "sle", "dle")),
    LIKE(setOf("like", "contains", "contain")),
    LIKE_LEFT(setOf("likeleft", "likel", "endswith", "endwith")),
    LIKE_RIGHT(setOf("likeright", "liker", "startswith", "startwith")),
    LIKE_EXACT(setOf("likeexact", "streq")),
    NOT_LIKE(setOf("notlike", "notcontains")),
    IN(setOf("in", "ininteger")),
    NOT_IN(setOf("notin")),
    IS_NULL(setOf("isnull", "null")),
    IS_NOT_NULL(setOf("isnotnull", "notnull")),
    BETWEEN(setOf("between")),
    NOT_BETWEEN(setOf("notbetween")),
    ORDER_BY(setOf("orderby", "sort"), queryLevel = true),
    ASC(setOf("asc"), queryLevel = true),
    DESC(setOf("desc"), queryLevel = true),
    GROUP_BY(setOf("groupby"), queryLevel = true),
}

/**
 * key 解析结果。
 *
 * @param rawKey           原始 key（原样保留，用于 warning 与参数对照表）
 * @param propertyPath     去掉后缀后的属性路径（不做驼峰/下划线转换，`user.name` 保留原样）
 * @param op               算子；null 表示后缀未知（见 [unsupportedSuffix]）
 * @param unsupportedSuffix 未知后缀原文（按源码大小写保留），op 非 null 时为 null
 */
data class ParsedMapSuffixKey(
    val rawKey: String,
    val propertyPath: String,
    val op: MapSuffixOp?,
    val unsupportedSuffix: String? = null,
)

/**
 * 后缀背后的「值转换族」——算子映射之外的**值**处理（T-JpaGenericCoreMapParams T3）。
 *
 * 用户薄封装框架（`CoreCurdService.initPredicate`）在部分算子分支里先对值做转换再进
 * `CriteriaBuilder`：
 *  - `gtFormatDate` / `ltFormatDateTime` / `sgt` / `dgt` 一族 → `DateUtil.parse(...)` 按格式解析；
 *  - `inInteger` → `split(str, ",")` 后逐项 `Integer.valueOf(...)`。
 *
 * 本插件只映射**算子**，不复现值转换（不复现 `DateUtil.parse` / `Integer.valueOf`），
 * 由 [MapSuffixOperator.valueTransform] 标出族别，定位器据此在 `unresolvedReason` 里给可见 warning。
 */
enum class MapSuffixValueTransform {
    /** 日期格式转换族：不复现，值按字面量保留。 */
    DATE_FORMAT,

    /**
     * 整数转换族（`inInteger`）：不复现 `Integer.valueOf`（用户框架先按逗号拆分、再逐项整数化），
     * 本插件只把值原样当 IN 的值传入，差异由定位器 warning 说明。
     */
    INTEGER,
}

/**
 * Map key 后缀解析器。
 *
 * 纯字符串规则，无 PSI 依赖（可在纯 JUnit 下测试），也不读配置——语义与 Hutool
 * `MapUtil` 的 `_like` / `_in` 约定一致。
 */
object MapSuffixOperator {

    /** 后缀分隔符：只按最后一个 `_` 切分，保留属性名中的下划线。 */
    private const val SEPARATOR = '_'

    /**
     * 显式算子清单（T-MSW）：顺序按「最长后缀优先」排，`notBetween` / `isNotNull` / `likeLeft`
     * 这类长后缀排在短后缀前，避免同一 key 被短后缀抢先匹配。
     *
     * 同时充当 `EnumReachabilityGuardTest` 的产出点——每个常量在这里各出现一次；
     * 缺一个就会被守卫判为「有消费、零产出」的死分支。
     */
    private val ALL_OPS: List<MapSuffixOp> = listOf(
        MapSuffixOp.NOT_BETWEEN,
        MapSuffixOp.IS_NOT_NULL,
        MapSuffixOp.LIKE_LEFT,
        MapSuffixOp.LIKE_RIGHT,
        MapSuffixOp.LIKE_EXACT,
        MapSuffixOp.NOT_LIKE,
        MapSuffixOp.NOT_IN,
        MapSuffixOp.IS_NULL,
        MapSuffixOp.ORDER_BY,
        MapSuffixOp.GROUP_BY,
        MapSuffixOp.BETWEEN,
        MapSuffixOp.DESC,
        MapSuffixOp.ASC,
        MapSuffixOp.EQ,
        MapSuffixOp.NE,
        MapSuffixOp.GT,
        MapSuffixOp.GE,
        MapSuffixOp.LT,
        MapSuffixOp.LE,
        MapSuffixOp.LIKE,
        MapSuffixOp.IN,
    )

    /** 别名 → 算子（小写别名，重复别名后者覆盖前者；构建期由枚举声明保证无跨算子重名）。 */
    private val BY_ALIAS: Map<String, MapSuffixOp> =
        ALL_OPS.flatMap { op -> op.aliases.map { alias -> alias.lowercase() to op } }.toMap()

    /**
     * 解析 key。
     *
     * 例：
     *  - `name_like`   → property=`name`, op=[MapSuffixOp.LIKE]
     *  - `case_id_eq`  → property=`case_id`, op=[MapSuffixOp.EQ]
     *  - `user.name_like` → property=`user.name`（属性路径不拆）
     *  - `name`        → property=`name`, op=[MapSuffixOp.EQ]（无后缀，调用方补 warning）
     *  - `name_foo`    → property=`name`, op=null, unsupportedSuffix=`foo`
     *
     * 边界：
     *  - 末尾裸分隔符（`name_`）→ 后缀为空串，按未知后缀返回（op=null, unsupportedSuffix=""）；
     *  - 空 key（`""`）→ property=`""`, op=[MapSuffixOp.EQ]（与「无后缀」同口径，列名在下游兜底告警）；
     *  - 大小写：后缀大小写不敏感，属性路径与 rawKey 保留源码原样。
     */
    fun parse(rawKey: String): ParsedMapSuffixKey {
        val separatorIndex = rawKey.lastIndexOf(SEPARATOR)
        // 无分隔符（含空 key）：整体当属性名，按等值处理
        if (separatorIndex < 0) {
            return ParsedMapSuffixKey(rawKey = rawKey, propertyPath = rawKey, op = MapSuffixOp.EQ)
        }
        val propertyPath = rawKey.substring(0, separatorIndex)
        val rawSuffix = rawKey.substring(separatorIndex + 1)
        val op = BY_ALIAS[rawSuffix.lowercase()]
            ?: return ParsedMapSuffixKey(
                rawKey = rawKey,
                propertyPath = propertyPath,
                op = null,
                unsupportedSuffix = rawSuffix,
            )
        return ParsedMapSuffixKey(rawKey = rawKey, propertyPath = propertyPath, op = op)
    }

    /**
     * 算子对应的 like 通配位置；非 like 族返回 null。
     *
     * 口径与 `ModelCondition.Like` 的 [LikePosition] 一致：
     *  - [MapSuffixOp.LIKE] / [MapSuffixOp.NOT_LIKE] → [LikePosition.ANYWHERE]（`%v%`）
     *  - [MapSuffixOp.LIKE_LEFT] → [LikePosition.LEFT]（`%v`）
     *  - [MapSuffixOp.LIKE_RIGHT] → [LikePosition.RIGHT]（`v%`）
     *  - [MapSuffixOp.LIKE_EXACT] → [LikePosition.NONE]（`v`）
     */
    fun likePosition(op: MapSuffixOp): LikePosition? = when (op) {
        MapSuffixOp.LIKE, MapSuffixOp.NOT_LIKE -> LikePosition.ANYWHERE
        MapSuffixOp.LIKE_LEFT -> LikePosition.LEFT
        MapSuffixOp.LIKE_RIGHT -> LikePosition.RIGHT
        MapSuffixOp.LIKE_EXACT -> LikePosition.NONE
        else -> null
    }

    /** 是否为 like 族算子（含否定式的 [MapSuffixOp.NOT_LIKE]）。 */
    fun isLikeOp(op: MapSuffixOp): Boolean = likePosition(op) != null

    /** 是否作用于查询级子句（ORDER BY / GROUP BY），true 时不该进 WHERE。 */
    fun isQueryLevel(op: MapSuffixOp): Boolean = op.queryLevel

    /**
     * 该 key 的后缀是否属于「值转换族」（用户框架对值做了转换、本插件不复现的那一族）。
     *
     * 只做**后缀级**判定，不看算子：`gt` 与 `gtFormatDate` 都映射到 [MapSuffixOp.GT]，
     * 但只有后者需要提示「日期格式转换未复现」——算子粒度不足以区分，故按后缀原文比对。
     *
     * @param rawKey 原始 key（大小写不敏感；无 `_` 的 key 返回 null，与 [parse] 的等值口径一致）
     * @return [MapSuffixValueTransform] 族别；无需提示时 null
     */
    fun valueTransform(rawKey: String): MapSuffixValueTransform? {
        val separatorIndex = rawKey.lastIndexOf(SEPARATOR)
        if (separatorIndex < 0) return null
        val suffix = rawKey.substring(separatorIndex + 1).lowercase()
        return when {
            suffix in DATE_FORMAT_SUFFIXES -> MapSuffixValueTransform.DATE_FORMAT
            suffix in INTEGER_SUFFIXES -> MapSuffixValueTransform.INTEGER
            else -> null
        }
    }

    /**
     * 日期格式族后缀（声明侧全小写）：`*FormatDate` / `*FormatDateTime` 全名 +
     * 用户框架的 `s*`（直接比较）与 `d*`（补 `00:00:00` / `23:59:59`）简写。
     * 三者都走 `DateUtil.parse`，故同属「日期格式转换未复现」。
     */
    private val DATE_FORMAT_SUFFIXES: Set<String> = setOf(
        "gtformatdate", "gtformatdatetime",
        "ltformatdate", "ltformatdatetime",
        "geformatdate", "geformatdatetime",
        "leformatdate", "leformatdatetime",
        "sgt", "slt", "sge", "sle",
        "dgt", "dlt", "dge", "dle",
    )

    /** 整数转换族后缀（`inInteger`：用户框架逐项 `Integer.valueOf`）。 */
    private val INTEGER_SUFFIXES: Set<String> = setOf("ininteger")
}
