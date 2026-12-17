// T-SyncK2JMaster182：自 MapSuffixOperator.java 拆出（Java 一文件一 public 类型约束；
// laneA 的 converter/jpa MapParamsConditionBuilder 跨包消费，原包私有/合住文件编译必红）
package cn.song.mybatisplus.visualizer.psi.jpa;

import java.util.Map;
import java.util.Set;

/**
 * Map key 后缀算子枚举（T-MSW 自研 JPA Map 后缀算子预览）。
 *
 * <p>解析入口在 {@link MapSuffixOperator#parse}；值转换族见 {@code MapSuffixValueTransform}。</p>
 *
 * <p>场景：自定义 DAO 用 {@code Map<String, Object>} 传条件，key 形如 {@code name_like} / {@code age_gt} /
 * {@code case_id_eq} / {@code create_time_orderBy}。本枚举是「后缀 → 语义」的唯一事实源，
 * 供定位器（MapParamsQueryLocator）与条件构建器（MapParamsConditionBuilder）共用。</p>
 *
 * <p>后缀匹配规则（见 {@link MapSuffixOperator#parse}）：
 * <ul>
 *   <li>按<b>最后一个</b> {@code _} 切分，故属性名里的下划线（{@code case_id_eq}）天然保留；</li>
 *   <li>后缀大小写不敏感（{@code name_LIKE} 等同 {@code name_like}）；</li>
 *   <li>无 {@code _} 的 key 视为等值（EQ），由调用方补 warning；</li>
 *   <li>未知后缀不猜语义（{@link ParsedMapSuffixKey#op()} = null + {@link ParsedMapSuffixKey#unsupportedSuffix()}）。</li>
 * </ul></p>
 *
 * <p>别名来源有两族（T-JpaGenericCoreMapParams T3）：
 * <b>通用约定</b>（{@code likeLeft} / {@code likeRight} / {@code startswith} / {@code contains}）与
 * <b>用户薄封装框架的实际后缀</b>（{@code CoreCurdService.initPredicate}：{@code likeR} / {@code likeL}、
 * {@code gtFormatDate} / {@code gtFormatDateTime}、{@code sgt} / {@code slt} / {@code sge} / {@code sle}、
 * {@code dgt} / {@code dlt} / {@code dge} / {@code dle}、{@code inInteger}，以及 {@code invokeMethod}
 * 兜底的 CriteriaBuilder 方法名）。</p>
 *
 * <p>只做「后缀 → 算子」映射：用户框架在这些分支里对<b>值</b>做的转换（{@code DateUtil.parse} 格式化、
 * {@code Integer.valueOf}）<b>不复现</b>，由 {@link MapSuffixOperator#valueTransform} 标出并在定位器侧给可见 warning。
 * 未知后缀仍按「不猜」处理。</p>
 *
 * <p>纯字符串规则，无 PSI 依赖（可在纯 JUnit 下测试），也不读配置——语义与 Hutool
 * {@code MapUtil} 的 {@code _like} / {@code _in} 约定一致。</p>
 */
public enum MapSuffixOp {

    EQ(Set.of("eq", "equal", "is")),
    NE(Set.of("ne", "neq", "noteq", "notequal")),
    GT(Set.of("gt", "greaterthan", "gtformatdate", "gtformatdatetime", "sgt", "dgt")),
    GE(Set.of("ge", "gte", "greaterthanorequalto", "geformatdate", "geformatdatetime", "sge", "dge")),
    LT(Set.of("lt", "lessthan", "ltformatdate", "ltformatdatetime", "slt", "dlt")),
    LE(Set.of("le", "lte", "lessthanorequalto", "leformatdate", "leformatdatetime", "sle", "dle")),
    LIKE(Set.of("like", "contains", "contain")),
    LIKE_LEFT(Set.of("likeleft", "likel", "endswith", "endwith")),
    LIKE_RIGHT(Set.of("likeright", "liker", "startswith", "startwith")),
    LIKE_EXACT(Set.of("likeexact", "streq")),
    NOT_LIKE(Set.of("notlike", "notcontains")),
    IN(Set.of("in", "ininteger")),
    NOT_IN(Set.of("notin")),
    IS_NULL(Set.of("isnull", "null")),
    IS_NOT_NULL(Set.of("isnotnull", "notnull")),
    BETWEEN(Set.of("between")),
    NOT_BETWEEN(Set.of("notbetween")),
    ORDER_BY(Set.of("orderby", "sort"), true),
    ASC(Set.of("asc"), true),
    DESC(Set.of("desc"), true),
    GROUP_BY(Set.of("groupby"), true);

    /** 该算子的后缀别名集合（声明侧全小写，{@link MapSuffixOperator#parse} 比对时对输入做 lowercase）。 */
    private final Set<String> aliases;

    /** true 表示该算子作用于查询级子句（ORDER BY / GROUP BY），不进 WHERE。 */
    private final boolean queryLevel;

    MapSuffixOp(Set<String> aliases) {
        this(aliases, false);
    }

    MapSuffixOp(Set<String> aliases, boolean queryLevel) {
        this.aliases = aliases;
        this.queryLevel = queryLevel;
    }

    public Set<String> aliases() {
        return aliases;
    }

    public boolean queryLevel() {
        return queryLevel;
    }

    /** master internal val queryLevel 的取值方法（JavaBean 形态）。 */
    public boolean isQueryLevel() {
        return queryLevel;
    }
}
