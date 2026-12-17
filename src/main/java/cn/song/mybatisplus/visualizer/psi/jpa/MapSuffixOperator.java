// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/MapSuffixOperator.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.model.LikePosition;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * key 解析结果（master data class ParsedMapSuffixKey）。
 *
 * @param rawKey            原始 key（原样保留，用于 warning 与参数对照表）
 * @param propertyPath      去掉后缀后的属性路径（不做驼峰/下划线转换，{@code user.name} 保留原样）
 * @param op                算子；null 表示后缀未知（见 {@link #unsupportedSuffix()}）
 * @param unsupportedSuffix 未知后缀原文（按源码大小写保留），op 非 null 时为 null
 */
record ParsedMapSuffixKey(String rawKey, String propertyPath, MapSuffixOp op, String unsupportedSuffix) {

    ParsedMapSuffixKey(String rawKey, String propertyPath, MapSuffixOp op) {
        this(rawKey, propertyPath, op, null);
    }
}

/**
 * 后缀背后的「值转换族」——算子映射之外的<b>值</b>处理（T-JpaGenericCoreMapParams T3）。
 *
 * <p>用户薄封装框架（{@code CoreCurdService.initPredicate}）在部分算子分支里先对值做转换再进
 * {@code CriteriaBuilder}：{@code gtFormatDate} 族 → {@code DateUtil.parse(...)} 按格式解析；
 * {@code inInteger} → {@code split(str, ",")} 后逐项 {@code Integer.valueOf(...)}。</p>
 *
 * <p>本插件只映射<b>算子</b>，不复现值转换，由 {@link MapSuffixOperator#valueTransform} 标出族别，
 * 定位器据此在 {@code unresolvedReason} 里给可见 warning。</p>
 */
enum MapSuffixValueTransform {
    /** 日期格式转换族：不复现，值按字面量保留。 */
    DATE_FORMAT,

    /**
     * 整数转换族（{@code inInteger}）：不复现 {@code Integer.valueOf}（用户框架先按逗号拆分、再逐项整数化），
     * 本插件只把值原样当 IN 的值传入，差异由定位器 warning 说明。
     */
    INTEGER,
}

/**
 * Map key 后缀解析器（master object MapSuffixOperator 的静态承载）。
 */
public final class MapSuffixOperator {

    /** 后缀分隔符：只按最后一个 {@code _} 切分，保留属性名中的下划线。 */
    private static final char SEPARATOR = '_';

    /**
     * 显式算子清单（T-MSW）：顺序按「最长后缀优先」排，{@code notBetween} / {@code isNotNull} / {@code likeLeft}
     * 这类长后缀排在短后缀前，避免同一 key 被短后缀抢先匹配。
     *
     * <p>同时充当 EnumReachabilityGuardTest 的产出点——每个常量在这里各出现一次；
     * 缺一个就会被守卫判为「有消费、零产出」的死分支。</p>
     */
    private static final List<MapSuffixOp> ALL_OPS = List.of(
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
            MapSuffixOp.IN);

    /** 别名 → 算子（小写别名，重复别名后者覆盖前者；构建期由枚举声明保证无跨算子重名）。 */
    private static final Map<String, MapSuffixOp> BY_ALIAS;

    static {
        Map<String, MapSuffixOp> byAlias = new HashMap<>();
        for (MapSuffixOp op : ALL_OPS) {
            for (String alias : op.aliases()) {
                byAlias.put(alias.toLowerCase(Locale.ROOT), op);
            }
        }
        BY_ALIAS = Map.copyOf(byAlias);
    }

    /**
     * 日期格式族后缀（声明侧全小写）：{@code *FormatDate} / {@code *FormatDateTime} 全名 +
     * 用户框架的 {@code s*}（直接比较）与 {@code d*}（补 {@code 00:00:00} / {@code 23:59:59}）简写。
     * 三者都走 {@code DateUtil.parse}，故同属「日期格式转换未复现」。
     */
    private static final Set<String> DATE_FORMAT_SUFFIXES = Set.of(
            "gtformatdate", "gtformatdatetime",
            "ltformatdate", "ltformatdatetime",
            "geformatdate", "geformatdatetime",
            "leformatdate", "leformatdatetime",
            "sgt", "slt", "sge", "sle",
            "dgt", "dlt", "dge", "dle");

    /** 整数转换族后缀（{@code inInteger}：用户框架逐项 {@code Integer.valueOf}）。 */
    private static final Set<String> INTEGER_SUFFIXES = Set.of("ininteger");

    private MapSuffixOperator() {
    }

    /**
     * 解析 key。
     *
     * <p>例：
     * <ul>
     *   <li>{@code name_like}   → property={@code name}, op={@link MapSuffixOp#LIKE}</li>
     *   <li>{@code case_id_eq}  → property={@code case_id}, op={@link MapSuffixOp#EQ}</li>
     *   <li>{@code user.name_like} → property={@code user.name}（属性路径不拆）</li>
     *   <li>{@code name}        → property={@code name}, op={@link MapSuffixOp#EQ}（无后缀，调用方补 warning）</li>
     *   <li>{@code name_foo}    → property={@code name}, op=null, unsupportedSuffix={@code foo}</li>
     * </ul>
     * 边界：
     * <ul>
     *   <li>末尾裸分隔符（{@code name_}）→ 后缀为空串，按未知后缀返回（op=null, unsupportedSuffix=""）；</li>
     *   <li>空 key（{@code ""}）→ property=""，op={@link MapSuffixOp#EQ}（与「无后缀」同口径，列名在下游兜底告警）；</li>
     *   <li>大小写：后缀大小写不敏感，属性路径与 rawKey 保留源码原样。</li>
     * </ul></p>
     */
    public static ParsedMapSuffixKey parse(String rawKey) {
        int separatorIndex = rawKey.lastIndexOf(SEPARATOR);
        // 无分隔符（含空 key）：整体当属性名，按等值处理
        if (separatorIndex < 0) {
            return new ParsedMapSuffixKey(rawKey, rawKey, MapSuffixOp.EQ);
        }
        String propertyPath = rawKey.substring(0, separatorIndex);
        String rawSuffix = rawKey.substring(separatorIndex + 1);
        MapSuffixOp op = BY_ALIAS.get(rawSuffix.toLowerCase(Locale.ROOT));
        if (op == null) {
            return new ParsedMapSuffixKey(rawKey, propertyPath, null, rawSuffix);
        }
        return new ParsedMapSuffixKey(rawKey, propertyPath, op);
    }

    /**
     * 算子对应的 like 通配位置；非 like 族返回 null。
     *
     * <p>口径与 {@code ModelCondition.Like} 的 {@link LikePosition} 一致：
     * {@link MapSuffixOp#LIKE} / {@link MapSuffixOp#NOT_LIKE} → ANYWHERE（{@code %v%}）；
     * {@link MapSuffixOp#LIKE_LEFT} → LEFT（{@code %v}）；
     * {@link MapSuffixOp#LIKE_RIGHT} → RIGHT（{@code v%}）；
     * {@link MapSuffixOp#LIKE_EXACT} → NONE（{@code v}）。</p>
     */
    public static LikePosition likePosition(MapSuffixOp op) {
        return switch (op) {
            case LIKE, NOT_LIKE -> LikePosition.ANYWHERE;
            case LIKE_LEFT -> LikePosition.LEFT;
            case LIKE_RIGHT -> LikePosition.RIGHT;
            case LIKE_EXACT -> LikePosition.NONE;
            default -> null;
        };
    }

    /** 是否为 like 族算子（含否定式的 {@link MapSuffixOp#NOT_LIKE}）。 */
    public static boolean isLikeOp(MapSuffixOp op) {
        return likePosition(op) != null;
    }

    /** 是否作用于查询级子句（ORDER BY / GROUP BY），true 时不该进 WHERE。 */
    public static boolean isQueryLevel(MapSuffixOp op) {
        return op.queryLevel();
    }

    /**
     * 该 key 的后缀是否属于「值转换族」（用户框架对值做了转换、本插件不复现的那一族）。
     *
     * <p>只做<b>后缀级</b>判定，不看算子：{@code gt} 与 {@code gtFormatDate} 都映射到
     * {@link MapSuffixOp#GT}，但只有后者需要提示「日期格式转换未复现」——算子粒度不足以区分，
     * 故按后缀原文比对。</p>
     *
     * @param rawKey 原始 key（大小写不敏感；无 {@code _} 的 key 返回 null，与 {@link #parse} 的等值口径一致）
     * @return {@link MapSuffixValueTransform} 族别；无需提示时 null
     */
    public static MapSuffixValueTransform valueTransform(String rawKey) {
        int separatorIndex = rawKey.lastIndexOf(SEPARATOR);
        if (separatorIndex < 0) return null;
        String suffix = rawKey.substring(separatorIndex + 1).toLowerCase(Locale.ROOT);
        if (DATE_FORMAT_SUFFIXES.contains(suffix)) return MapSuffixValueTransform.DATE_FORMAT;
        if (INTEGER_SUFFIXES.contains(suffix)) return MapSuffixValueTransform.INTEGER;
        return null;
    }
}
