package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.ConditionToggle;
import cn.song.mybatisplus.visualizer.model.Connector;
import cn.song.mybatisplus.visualizer.model.LikePosition;
import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.OrderByItem;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlFragment;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.psi.PsiDialect;
import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.GeneratedSql;
import cn.song.mybatisplus.visualizer.sql.MySqlDialect;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;

import kotlin.Pair;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LambdaQueryWrapper → SelectStatement 转换器（M1 核心，F-01）。
 *
 * 遍历 [WrapperChain.calls]，按方法名分派构建 SELECT 语句的各个部分。
 * 纯逻辑、无 PSI 依赖，可独立单测。
 *
 * @param table        实体表信息
 * @param columnPrefix 列引用表别名前缀（MPJ 联表场景传主表别名 "t"；单表查询为 null）
 * @param dialect      方言（解析期 raw 拼接的保留字引用；默认读当前设置，测试环境兜底 MySQL）
 */
public final class QueryWrapperParser {

    /** 动态条件 toggle id 序号（M12，pre-order 递增，同一 parse 树内稳定）。 */
    private int toggleSeq = 0;

    /** setEntity 展开序号（D255）：同一条链多次 setEntity 时用于区分参数键前缀。 */
    private int setEntitySeq = 0;

    private final TableInfo table;
    private final String columnPrefix;
    private final Dialect dialect;

    // ------------------------------------------------------------------
    // D264 修5 / D278 缺口 B / D291：未识别方法名收集
    // ------------------------------------------------------------------

    /** D278 缺口 B：自有收集器（仅在未传入 unknownSink 时创建）。 */
    private final LinkedHashSet<String> ownUnknownNames = new LinkedHashSet<>();

    /** D278 缺口 B：外部收集器（子查询沿用父实例的池；null = 用自有集合）。 */
    private final LinkedHashSet<String> unknownSink;

    /** D291：子语句解析继承的父家族（嵌套链恒为 NESTED，按链类型判家族会误报 MPJ 自有方法）。 */
    private final WrapperType silentFamily;

    LinkedHashSet<String> getUnknownMethodNames() {
        return unknownSink != null ? unknownSink : ownUnknownNames;
    }

    /** 单表查询（无列前缀，方言取当前设置）。 */
    public QueryWrapperParser(TableInfo table) {
        this(table, null, PsiDialect.currentDialect(), null, null);
    }

    /** 联表场景（指定列前缀，方言取当前设置）。 */
    public QueryWrapperParser(TableInfo table, String columnPrefix) {
        this(table, columnPrefix, PsiDialect.currentDialect(), null, null);
    }

    /** 完整构造（子查询递归沿用同一方言）。 */
    public QueryWrapperParser(TableInfo table, String columnPrefix, Dialect dialect) {
        this(table, columnPrefix, dialect, null, null);
    }

    /** D278 缺口 B + D291：子查询构造（沿用父实例的收集器与父家族白名单）。 */
    QueryWrapperParser(TableInfo table, String columnPrefix, Dialect dialect,
                       LinkedHashSet<String> unknownSink, WrapperType silentFamily) {
        this.table = table;
        this.columnPrefix = columnPrefix;
        this.dialect = dialect;
        this.unknownSink = unknownSink;
        this.silentFamily = silentFamily;
    }

    /** 支持布尔条件重载的方法集合（eq/like/in/between 等）。 */
    private static final Set<String> CONDITION_METHODS = Set.of(
            "eq", "ne", "gt", "ge", "lt", "le",
            "eqOrIsNull",
            "like", "notLike", "likeLeft", "likeRight",
            "in", "notIn", "between", "notBetween",
            "isNull", "isNotNull",
            "allEq"
    );

    /** 一元条件方法（isNull/isNotNull 布尔重载形态为 [flag, col] 2 参，区别于 3 参二元方法）。 */
    private static final Set<String> UNARY_METHODS = Set.of("isNull", "isNotNull");

    /** 支持布尔条件重载的分组方法（and/or/nested/not/func 的 condition 首参）。 */
    private static final Set<String> GROUP_FLAG_METHODS = Set.of("and", "or", "nested", "not", "func");

    /** LIMIT 解析正则（(?i)limit\s+(\d+)(?:\s*,\s*(\d+))?）。 */
    private static final Pattern LIMIT_PATTERN = Pattern.compile("(?i)limit\\s+(\\d+)(?:\\s*,\\s*(\\d+))?");

    /** M38.2：MySQL limit 的另一形态 "limit 5 OFFSET 10"（MP last 常用）。 */
    private static final Pattern OFFSET_PATTERN = Pattern.compile("(?i)offset\\s+(\\d+)");

    /** 占位 LIMIT 片段头（T-UpdateSetSqlConcat）：(?i)limit\s+(.+)$。 */
    private static final Pattern LIMIT_FRAGMENT_PATTERN = Pattern.compile("(?i)limit\\s+(.+)$");

    /** 占位 LIMIT 的 offset 形态（T-UpdateSetSqlConcat）：(?i)^(.+?)\s+offset\s+(.+)$。 */
    private static final Pattern LIMIT_FRAGMENT_OFFSET_PATTERN = Pattern.compile("(?i)^(.+?)\\s+offset\\s+(.+)$");

    /** 占位 LIMIT 数字 token（T-UpdateSetSqlConcat）：\d+。 */
    private static final Pattern LIMIT_DIGIT_PATTERN = Pattern.compile("\\d+");

    // ------------------------------------------------------------------
    // D278 缺口 D：静默白名单（按家族分区）
    // ------------------------------------------------------------------

    /**
     * D278 缺口 D：已知的静默方法名——它们不是条件方法、也不在本解析器产出 SQL 片段，
     * 静默忽略是既有且正确的语义。命中本集合的方法名不进 {@link #getUnknownMethodNames()}，
     * 否则用户会在面板上看到「无法解析 lambda / setTableName」这类噪音。
     *
     * <p>D278 缺口 D：本集合只放全族通用的名字。上一版把 MPJ 专属方法（fullJoin / union /
     * fill / from / around / lambdaJoin）也放进同一个全局集合，导致这些方法落到非 MPJ 家族的
     * 转换器时（那里根本没有渲染实现）命中白名单 → 不报警，而 JOIN / UNION 真的从 SQL 里消失了。
     * MPJ 专属名字按 WrapperType 分区，见 {@link #mpjSilentNamesFor}。
     */
    private static final Set<String> SILENT_METHOD_NAMES_COMMON = Set.of(
        // MP / MPJ 类型互转标记（两族都可能有）
        "lambda", "stringQuery",
        // MP 纯开关：checkSqlInjection（3.5.3.2+）是运行期的注入校验，enableAutoMapping /
        // disableAutoMapping（3.5.18+）只影响结果集自动映射。三个都不产出 SQL 片段，报出来是误报
        "checkSqlInjection", "enableAutoMapping", "disableAutoMapping",
        // 写族方法落在查询解析器里（UpdateJoin 剔除后的残余等）：写槽位由写转换器自己处理
        "set", "setSql", "setIncrBy", "setDecrBy", "setIfExists", "setApply",
        "setUpdateEntity", "setUpdateEntityAndNull",
        // 逻辑删除开关（MP 3.5.x）：只影响逻辑删除上下文，不产出片段
        "disableLogicDel", "enableLogicDel", "disableSubLogicDel", "enableSubLogicDel",
        "logicDelToOn", "logicDelToWhere"
    );

    /** MPJ lambda 联表族（WrapperType.MPJ_LAMBDA）：本家族真有渲染实现的专属方法。 */
    private static final Set<String> SILENT_MPJ_LAMBDA = Set.of(
        "lambdaJoin",
        "selectAll", "selectAs", "selectAsClass", "selectSub",
        "selectCollection", "selectAssociation", "selectFilter",
        "leftJoin", "innerJoin", "rightJoin", "fullJoin", "join", "on",
        "union", "unionAll", "fill", "setAlias", "setTableName", "pageByMain",
        "from", "around"
    );

    /** MPJ 联表写族（UPDATE_JOIN）：join 名 + setAlias。 */
    private static final Set<String> SILENT_MPJ_JOIN_WRITE = Set.of(
        "leftJoin", "innerJoin", "rightJoin", "fullJoin", "join", "on", "setAlias"
    );

    /** MPJ 联表删除族（DELETE_JOIN）：写族 + delete/deleteAll（converter 自行剔除）。 */
    private static final Set<String> SILENT_MPJ_DELETE_JOIN = unionOf(SILENT_MPJ_JOIN_WRITE, "delete", "deleteAll");

    /**
     * D278 缺口 D：字符串版 MPJ 查询（MPJ_QUERY）可静默的名字。只放 MpjQueryConverter
     * 真正剔除或渲染的五个。D294：selectAll 已从本集合移除——它不是「无参全列」，
     * 而是 {@code selectAll(Class[, as])} 按指定实体 + 别名前缀展开列（MPJ 源码实证）；
     * 解析不出实体的形态由 converter 自己留痕（与 join 失败同通道）。
     */
    private static final Set<String> SILENT_MPJ_QUERY = Set.of(
        "select", "selectIgnore",
        "leftJoin", "innerJoin", "rightJoin", "fullJoin", "join"
    );

    /** 字符串版 MPJ lambda 查询（MPJ_LAMBDA_QUERY）：converter 剔除后纯委托 parser。 */
    private static final Set<String> SILENT_MPJ_LAMBDA_QUERY = Set.of(
        "select", "selectIgnore"
    );

    private static Set<String> unionOf(Set<String> base, String... extra) {
        Set<String> out = new HashSet<>(base);
        for (String s : extra) out.add(s);
        return Set.copyOf(out);
    }

    /**
     * D278 缺口 D：按 WrapperChain.wrapperType 取该家族真正有处理实现的 MPJ 专属静默集合。
     *
     * <p>返回 null = 该家族不享受任何 MPJ 专属豁免。非 MPJ 家族收到 leftJoin / union 这类名字，
     * 说明写错了 wrapper 或本家族没实现——必须报出来。分区粒度是每个 WrapperType，
     * 不是「Mpj 家族 / 非 Mpj 家族」两档。
     */
    private static Set<String> mpjSilentNamesFor(WrapperType wrapperType) {
        if (wrapperType == null) return null;
        return switch (wrapperType) {
            case MPJ_LAMBDA -> SILENT_MPJ_LAMBDA;
            case UPDATE_JOIN -> SILENT_MPJ_JOIN_WRITE;
            case DELETE_JOIN -> SILENT_MPJ_DELETE_JOIN;
            case MPJ_QUERY -> SILENT_MPJ_QUERY;
            case MPJ_LAMBDA_QUERY -> SILENT_MPJ_LAMBDA_QUERY;
            // LAMBDA_QUERY / QUERY / LAMBDA_UPDATE / UPDATE / LAMBDA_DELETE / XBATIS / NESTED / …：
            // 没有任何 MPJ 专属豁免
            default -> null;
        };
    }

    /**
     * D264 修5 + D278 缺口 D + D291：方法名是否应当静默。
     *
     * <p>家族取 silentFamily（子语句解析传父家族）优先，否则取链自身的 wrapperType。
     * 子语句的 lambda 链恒为 NESTED，按链类型判家族会把 MPJ 自有方法（selectAll / setAlias 等）
     * 当成未知方法报到面板上。
     */
    private boolean isSilentMethod(String name, WrapperChain chain) {
        if (SILENT_METHOD_NAMES_COMMON.contains(name)) return true;
        Set<String> mpjNames = mpjSilentNamesFor(silentFamily != null ? silentFamily : chain.getWrapperType());
        return mpjNames != null && mpjNames.contains(name);
    }

    /**
     * 解析调用链为 SELECT 语句模型。
     *
     * @param chain PSI 解析产物
     * @return 可直接交给 SqlGenerator 的语句模型（未识别方法名随 SelectStatement.unknownMethods 带出）
     */
    public SelectStatement parse(WrapperChain chain) {
        toggleSeq = 0;
        setEntitySeq = 0;
        // D278 缺口 B：只清自有集合。传了 sink 的解析器（子查询）在本函数里从不清 sink——
        // 它复用父实例的收集器，而父实例可能在本次子查询解析之前就已收集了名字。
        if (unknownSink == null) ownUnknownNames.clear();
        return parseInternal(chain);
    }

    /** 递归解析体：顶层 parse 重置 toggleSeq，嵌套调用走本方法（id 延续同一序列）。 */
    private SelectStatement parseInternal(WrapperChain chain) {
        List<ColumnRef> selectColumns = new ArrayList<>();
        List<Condition> conditions = new ArrayList<>();
        List<ColumnRef> groupBy = new ArrayList<>();
        Condition having = null;
        List<OrderByItem> orderBy = new ArrayList<>();
        LimitClause limit = null;
        String rawFirst = null;
        List<String> rawFirstParams = List.of();
        String comment = null;
        boolean distinct = false;
        boolean orPending = false;

        for (WrapperCall rawCall : chain.getCalls()) {
            // IfExists / IfNotEmpty 条件族：剥离后缀归一化为普通方法名
            String rawName = rawCall.getMethodName();
            String effectiveName = rawName;
            if (rawName.endsWith("IfExists")) {
                effectiveName = rawName.substring(0, rawName.length() - "IfExists".length());
            } else if (rawName.endsWith("IfNotEmpty")) {
                effectiveName = rawName.substring(0, rawName.length() - "IfNotEmpty".length());
            }
            WrapperCall effectiveCall = new WrapperCall(effectiveName, rawCall.getArgs());

            // 布尔条件重载（P02/M12）：eq(boolean, col, val) 首参为布尔标志 →
            // 剥离标志并固化为动态条件 toggle 元数据（不再丢弃 false 条件，改由生成层默认排除）
            FlagAnalysis analysis = analyzeFlag(effectiveCall);
            WrapperCall call = analysis != null ? analysis.call() : effectiveCall;
            if (call.getArgs().isEmpty() && CONDITION_METHODS.contains(call.getMethodName())) continue;

            switch (call.getMethodName()) {
                // ---------- SELECT 列 ----------
                case "select" -> {
                    WrapperArg.EntityRefArg classRef = argAt(call.getArgs(), 0) instanceof WrapperArg.EntityRefArg e ? e : null;
                    WrapperArg.PredicateArg predicate = null;
                    for (WrapperArg a : call.getArgs()) {
                        if (a instanceof WrapperArg.PredicateArg p) { predicate = p; break; }
                    }
                    if (classRef != null && predicate != null) {
                        // D298：列集取传入类的列（官方 chooseSelect(entityClass) / ColumnCache.getListField）
                        selectColumns.addAll(selectColumnsByPredicate(predicate, classRef.getTableInfo()));
                    } else {
                        // T-UpdateSetSqlConcat：字符串表达式按片段解析（运行期段写 `?` 并带来源，
                        // 在 SELECT 列表渲染点按序登记；列引用（Lambda）不受影响）
                        //
                        // D304：select() 无实参是「不指定列」的合法全列语义；但有实参却「一个列都没还原」
                        // 或「首参不是合法列」（类变量 / 数组变量 / 谓词位放错）就是这次 select 真的丢了，
                        // 必须留痕，不能静默产出伪列或空列集。
                        List<ColumnRef> produced = selectColumnArgs(call);
                        selectColumns.addAll(produced);
                        if (!call.getArgs().isEmpty()
                                && (produced.isEmpty() || selectArgAsColumn(call.getArgs().get(0)) == null)) {
                            noteParseFailure(call);
                        }
                    }
                }
                case "selectFilter" -> {
                    // D298：列集取首参类的实体表（官方 ColumnCache.getListField(entityClass)）；
                    // 首参解析不出（运行期变量传 Class）时留痕，不静默退回主表列。
                    WrapperArg.EntityRefArg classRef = argAt(call.getArgs(), 0) instanceof WrapperArg.EntityRefArg e ? e : null;
                    WrapperArg.PredicateArg predicate = null;
                    for (WrapperArg a : call.getArgs()) {
                        if (a instanceof WrapperArg.PredicateArg p) { predicate = p; break; }
                    }
                    if (classRef != null && predicate != null) {
                        selectColumns.addAll(selectColumnsByPredicate(predicate, classRef.getTableInfo()));
                    } else {
                        // 列集不可知：进面板警示（与 D278/D290 同池），不静默按主表列兜底
                        noteParseFailure(call);
                    }
                }
                // D286：聚合列的实参还原不出列时整列消失（SELECT 列表少一列），
                // 与原 SQL 的语义差是用户可见的（聚合值被换成别的列或全列），必须留痕。
                // MPJ 的 selectMax(Column) 系列没有「空实参 = 全列」这类合法空语义——
                // 它总是往 selectColumns 里加一条，加不进去就是丢。
                case "selectMax" -> noteIfEmpty(call, parseAggregate(call, "MAX"), selectColumns);
                case "selectSum" -> noteIfEmpty(call, parseAggregate(call, "SUM"), selectColumns);
                case "selectMin" -> noteIfEmpty(call, parseAggregate(call, "MIN"), selectColumns);
                case "selectAvg" -> noteIfEmpty(call, parseAggregate(call, "AVG"), selectColumns);
                case "selectLen" -> noteIfEmpty(call, parseAggregate(call, "LENGTH"), selectColumns);
                case "selectCount" -> noteIfEmpty(call, parseAggregate(call, "COUNT"), selectColumns);
                // D286：selectFunc 的每条早退路径（第二参不是 func lambda / 枚举映射表外 /
                // 枚举形态缺列 / 首参不是 SQL 模板 / 模板 %s 数多于 accept 列数）都是这一列丢了。
                // 自定义 BaseFuncEnum 实现同样落在这里——那是合法 MPJ 用法，但静态还原不了，
                // 预览里那一列确实不存在；留痕让用户知道「少了什么」而不是以为写漏了。
                case "selectFunc" -> noteIfEmpty(call, parseSelectFunc(call), selectColumns);
                case "distinct" -> distinct = true;

                // ---------- 二元比较 ----------
                case "eq" -> orPending = addConditionFlagged(conditions, flagged(simple(call, "="), analysis), orPending);
                case "eqOrIsNull" -> orPending = addConditionFlagged(conditions, flagged(eqOrIsNull(call), analysis), orPending);
                // ne 渲染 <>（M38.2 语义对照矩阵实证：MP SqlKeyword.NE = "<>"，原 "!=" 与 MP 不一致）
                case "ne" -> orPending = addConditionFlagged(conditions, flagged(simple(call, "<>"), analysis), orPending);
                case "gt" -> orPending = addConditionFlagged(conditions, flagged(simple(call, ">"), analysis), orPending);
                case "ge" -> orPending = addConditionFlagged(conditions, flagged(simple(call, ">="), analysis), orPending);
                case "lt" -> orPending = addConditionFlagged(conditions, flagged(simple(call, "<"), analysis), orPending);
                case "le" -> orPending = addConditionFlagged(conditions, flagged(simple(call, "<="), analysis), orPending);
                case "eqSql" -> orPending = addConditionFlagged(conditions, flagged(compareSql(call, "="), analysis), orPending);
                case "gtSql" -> orPending = addConditionFlagged(conditions, flagged(compareSql(call, ">"), analysis), orPending);
                case "geSql" -> orPending = addConditionFlagged(conditions, flagged(compareSql(call, ">="), analysis), orPending);
                case "ltSql" -> orPending = addConditionFlagged(conditions, flagged(compareSql(call, "<"), analysis), orPending);
                case "leSql" -> orPending = addConditionFlagged(conditions, flagged(compareSql(call, "<="), analysis), orPending);
                case "allEq" -> orPending = addConditionFlagged(conditions, flagged(parseAllEq(call), analysis), orPending);
                case "setEntity" -> {
                    List<Condition> expanded = parseSetEntity(call);
                    // D292 A 档：实体表无列 → 一条都展开不出，条件（在写族上等于 WHERE）整条消失。
                    // 不留痕的话用户只看到 BlockAttack「无 WHERE」，会误以为是自己没写条件。
                    if (expanded.isEmpty()) noteDroppedCondition(call);
                    for (Condition cond : expanded) {
                        orPending = addConditionFlagged(conditions, flagged(cond, analysis), orPending);
                    }
                }

                // ---------- 模糊 ----------
                case "like" -> orPending = addConditionFlagged(conditions, flagged(like(call, false, LikePosition.ANYWHERE), analysis), orPending);
                case "notLike" -> orPending = addConditionFlagged(conditions, flagged(like(call, true, LikePosition.ANYWHERE), analysis), orPending);
                case "likeLeft" -> orPending = addConditionFlagged(conditions, flagged(like(call, false, LikePosition.LEFT), analysis), orPending);
                case "likeRight" -> orPending = addConditionFlagged(conditions, flagged(like(call, false, LikePosition.RIGHT), analysis), orPending);
                case "notLikeLeft" -> orPending = addConditionFlagged(conditions, flagged(like(call, true, LikePosition.LEFT), analysis), orPending);
                case "notLikeRight" -> orPending = addConditionFlagged(conditions, flagged(like(call, true, LikePosition.RIGHT), analysis), orPending);

                // ---------- 范围 ----------
                case "in" -> orPending = addConditionFlagged(conditions, flagged(inList(call, false), analysis), orPending);
                case "notIn" -> orPending = addConditionFlagged(conditions, flagged(inList(call, true), analysis), orPending);
                case "between" -> orPending = addConditionFlagged(conditions, flagged(between(call, false), analysis), orPending);
                case "notBetween" -> orPending = addConditionFlagged(conditions, flagged(between(call, true), analysis), orPending);
                case "inSql" -> orPending = addConditionFlagged(conditions, flagged(inSql(call, false), analysis), orPending);
                case "notInSql" -> orPending = addConditionFlagged(conditions, flagged(inSql(call, true), analysis), orPending);

                // ---------- 空值 ----------
                case "isNull" -> orPending = addConditionFlagged(conditions, flagged(unary(call, "IS NULL"), analysis), orPending);
                case "isNotNull" -> orPending = addConditionFlagged(conditions, flagged(unary(call, "IS NOT NULL"), analysis), orPending);

                // ---------- 自定义片段 ----------
                //
                // D292 A 档（最严重一族）：apply(sqlVar) / exists(cond, sqlVar) 这类纯运行期片段
                // 在 parseRawTemplate 的 `asSqlFragment() ?: return null` 处整条消失。apply 常用于
                // `1 = 0` 短路、数据权限、复杂 AND 块——丢了它，SQL 仍然合法、只是越权多读到数据，
                // 是所有静默丢弃里最难自查的一种。apply("") 例外：它返回 Condition.Raw("")（非 null），
                // 由生成层空串剔除 → 合法空语义，不留痕。
                case "apply" -> {
                    Condition cond = parseApply(call);
                    if (cond == null) noteDroppedCondition(call);
                    orPending = addConditionFlagged(conditions, cond, orPending);
                }
                case "applyFunc" -> {
                    Condition cond = flagged(parseApplyFunc(call), analysis);
                    if (cond == null) noteDroppedCondition(call);
                    orPending = addConditionFlagged(conditions, cond, orPending);
                }
                case "exists" -> {
                    Condition cond = flagged(parseExists(call, false), analysis);
                    if (cond == null) noteDroppedCondition(call);
                    orPending = addConditionFlagged(conditions, cond, orPending);
                }
                case "notExists" -> {
                    Condition cond = flagged(parseExists(call, true), analysis);
                    if (cond == null) noteDroppedCondition(call);
                    orPending = addConditionFlagged(conditions, cond, orPending);
                }

                // ---------- 结构 ----------
                //
                // D286：GROUP BY 是整条子句——一个列都解析不出来时 GROUP BY 从 SQL 里消失，
                // 而 SELECT 里的聚合列仍在，语义从「按 X 分组」变成「全表聚合」。这是静默丢内容，
                // 必须留痕。groupBy() 无实参在 MP 里也不产生子句，同样归入「解析不出」，
                // 与 groupByStr 口径一致。
                //
                // D296：groupByStr 的官方签名是 (boolean condition, List<String> columns) 与
                // (List<String> columns) 两个重载——列名走 List 实参（真实源码唯一写法
                // groupByStr(List.of("t.a", "t.b"))），不是多字面量实参。集合实参已由 ArgResolver
                // 展开成多个字面量，这里只需剥 condition 前缀：false = MPJ maybeDo(false, ...) 的
                // 合法空语义（整条不产出、不留痕），true/无前缀 = 正常产出。
                case "groupBy" -> noteIfEmpty(call, columnArgs(call), groupBy);
                case "groupByStr" -> {
                    // fixedAsc=true 在这里只表示「本方法没有 isAsc 位、不要消费第二个布尔」
                    StrFamilyCall parsed = strFamilyCall(call, true);
                    if (parsed != null) {
                        noteIfEmpty(call, columnArgs(parsed.call()), groupBy);
                    }
                }
                case "having" -> {
                    Condition parsed = parseHaving(call);
                    if (parsed == null) {
                        // D278 缺口 E：识别但解析失败要留痕。null 在此分支只有一种含义——
                        // 实参既不是可透传的非空字符串片段、也不是 NestedArg（或嵌套条件全空），
                        // 即这条 HAVING 无法静态还原，不报就等于「HAVING 消失」。空字符串同理。
                        noteParseFailure(call);
                    }
                    having = parsed;
                }
                // D286：排序项零产出 = 排序整条丢（ORDER BY 从 SQL 里消失）。注意
                // orderItems 有两条返回路径（MPJ 别名形态 orderByAsc("alias", col) 早退、
                // 普通形态走 columnArgs），两条都可能返回空，故判定放在返回值上而不是入参上。
                case "orderByAsc" -> noteIfEmpty(call, orderItems(call, true), orderBy);
                case "orderByDesc" -> noteIfEmpty(call, orderItems(call, false), orderBy);
                // MPJ Str 族（D296）：orderByStr / orderByAscStr / orderByDescStr 三者的实参
                // 形态同源——orderByStr(condition, isAsc, List)（官方无 3 参以下默认重载）与
                // orderByAscStr|orderByDescStr(condition, List)（升降序由方法名固定）。集合实参
                // 同样已展开成多个字面量，strFamilyCall 统一剥前缀并给出方向。
                case "orderByStr" -> {
                    StrFamilyCall parsed = strFamilyCall(call, null);
                    if (parsed != null) {
                        List<OrderByItem> items = new ArrayList<>();
                        for (ColumnRef col : columnArgs(parsed.call())) items.add(new OrderByItem(col, parsed.asc()));
                        orderBy.addAll(items);
                        // D278 缺口 E：一个 OrderByItem 都没解析出来说明实参不是可用列
                        // （既非 ColumnArg 也非字符串字面量）——识别了却零产出，必须留痕。
                        if (items.isEmpty() && !call.getArgs().isEmpty()) noteParseFailure(call);
                    }
                }
                case "orderByAscStr" -> {
                    StrFamilyCall parsed = strFamilyCall(call, true);
                    if (parsed != null) noteIfEmpty(call, orderItemsOf(parsed, orderBy), orderBy);
                }
                case "orderByDescStr" -> {
                    StrFamilyCall parsed = strFamilyCall(call, false);
                    if (parsed != null) noteIfEmpty(call, orderItemsOf(parsed, orderBy), orderBy);
                }
                case "orderBy" -> {
                    List<WrapperArg> orderArgs = call.getArgs();
                    Boolean condition = booleanFlag(argAt(orderArgs, 0));
                    if (orderArgs.size() >= 3 && condition != null) {
                        orderArgs = orderArgs.size() > 1 ? orderArgs.subList(1, orderArgs.size()) : java.util.List.of();
                    }
                    Boolean asc = booleanFlag(argAt(orderArgs, 0));
                    WrapperCall columnsCall;
                    if (asc != null) {
                        columnsCall = new WrapperCall(call.getMethodName(), orderArgs.size() > 1 ? orderArgs.subList(1, orderArgs.size()) : java.util.List.of());
                    } else {
                        columnsCall = new WrapperCall(call.getMethodName(), orderArgs);
                    }
                    // D286：同 orderByAsc/Desc——零产出即排序整条丢
                    noteIfEmpty(call, orderItems(columnsCall, asc != null ? asc : true), orderBy);
                }
                case "last" -> {
                    LimitClause parsedLimit = parseLimit(call);
                    if (parsedLimit == null) {
                        // D278 缺口 E：last 的 null 有两层含义，只有一层该留痕：
                        //  ① 片段前缀是 limit（MP 的 LIMIT 语义位），但形态解析不出来（limit abc）——
                        //     MP 会把它原样拼进 SQL 末尾；本插件不产出 LIMIT 是既有的安全口径，
                        //     不留痕（留痕会变成噪音红字）；
                        //  ② 片段根本不是 LIMIT 形态（last("AND flag = 1")）——这是 MP 的「原生尾缀透传」
                        //     语义，SELECT 链上无从渲染 → 该尾缀真的丢了，必须留痕。
                        // 注意写族（LambdaUpdate/UpdateJoin）把非 limit 的 last 渲染进 rawTail，不走这里。
                        if (!isLimitPrefixed(call)) noteParseFailure(call);
                    }
                    limit = parsedLimit;
                }
                // first / comment（官方 API，M15 增补）：SQL 最前片段与注释原样透传
                // T-UpdateSetSqlConcat：片段位取 asSqlFragment；first 的来源随片段登记（SELECT 之前渲染）
                // ——comment 的 `?` 落在 `/* ... */` 注释里，placeholderPositions 不计，故无来源
                //
                // D293：原写法是 `?.let { ... }`——asSqlFragment() 返回 null 时（实参是纯运行期片段：
                // SqlValue.Placeholder 且 fragment == null）整条静默丢失，且因为分支被命中了，
                // 也不会进 unknownMethods。first 丢了 = SQL 最前片段（hint / 分页前缀）消失，
                // 后果明确 → 留痕；comment 丢了只是注释没了，留痕会变成噪音红字 → 不留痕。
                case "first" -> {
                    SqlFragment firstFragment = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 0));
                    if (firstFragment == null) {
                        noteParseFailure(call);
                    } else {
                        rawFirst = firstFragment.getText();
                        rawFirstParams = firstFragment.getParams();
                    }
                }
                case "comment" -> {
                    SqlFragment commentFragment = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 0));
                    if (commentFragment != null) comment = commentFragment.getText();
                }

                // ---------- 逻辑分组 ----------
                case "or" -> {
                    if (call.getArgs().isEmpty()) {
                        orPending = true;
                    } else {
                        // M38.2：or(Consumer) = 外层 OR 连接 + 组内恒 AND（MP 语义）。强制 orPending
                        // 让组与前一条件组成 OR 分组（addCondition 的 OR 语义），无前条件时组直接落位。
                        // 原实现把 OR 用作组内连接词 → or(w -> w.eq(2).eq(3)) 错渲染为 `AND (2 OR 3)`（内外颠倒）。
                        Condition group = parseGroupFlagged(call);
                        if (group != null) {
                            orPending = addConditionFlagged(conditions, group, true);
                        }
                    }
                }
                case "and" -> orPending = addConditionFlagged(conditions, parseGroupFlagged(call), orPending);
                case "nested" -> orPending = addConditionFlagged(conditions, parseGroupFlagged(call), orPending);
                case "not" -> orPending = addConditionFlagged(conditions, parseNotFlagged(call), orPending);
                case "func" -> {
                    FlagAnalysis funcAnalysis = stripGroupFlag(call);
                    WrapperCall effective = funcAnalysis != null ? funcAnalysis.call() : call;
                    WrapperArg.NestedArg nested = argAt(effective.getArgs(), 0) instanceof WrapperArg.NestedArg n ? n : null;
                    if (nested != null) {
                        List<Condition> children = parseInternal(nested.getChain()).getConditions();
                        if (funcAnalysis != null) {
                            if (!children.isEmpty()) {
                                orPending = addConditionFlagged(conditions,
                                        flagged(new Condition.Group(Connector.AND, children, null, false), funcAnalysis), orPending);
                            } else if (!nested.getChain().getCalls().isEmpty()) {
                                // D292 A 档：带布尔重载的 func 体内有调用但全失败 → 整组消失
                                noteDroppedCondition(call);
                            }
                        } else {
                            // D292 A 档：无布尔重载的 func 体内条件按 AND 直接展开（不产生组）。
                            // 体内有调用但全失败 → 那些条件真的从 WHERE 消失了，必须留痕；
                            // 体内零调用（func(w -> {})）是合法空语义，不留痕。
                            conditions.addAll(children);
                            if (children.isEmpty() && !nested.getChain().getCalls().isEmpty()) {
                                noteDroppedCondition(call);
                            }
                        }
                    } else {
                        // D292 A 档：func 首参不是 lambda（形态还原不出）→ 整组消失
                        noteDroppedCondition(call);
                    }
                }

                // D264 修5（L9/L16）：未识别的方法名留痕而不是静默丢弃——
                // 只加可见性、不改条件条数（既有契约 QueryWrapperParserTest.未知方法_安全忽略 保持）。
                // 知识边界：不在这里展开自定义方法体（无 PSI 上下文，且属跨方法展开范畴）。
                // D278 缺口 D：静默判定按 chain.wrapperType 分区——MPJ 专属名字只在本家族真有
                // 渲染实现时才静默，否则报出来（字符串版 fullJoin 就是被白名单吞掉的头号案例）。
                //
                // D299：同一池内不留第二套口径——未识别方法名也带实参摘要
                // （statusEq(1) / statusEq(2) 是两处不同的丢失，不能按方法名合并成一条）。
                // 静默判定仍按方法名走白名单（白名单语义按名字定义）。
                default -> {
                    if (!isSilentMethod(call.getMethodName(), chain)) {
                        getUnknownMethodNames().add(WrapperConverterKt.callSummaryLabel(call));
                    }
                }
            }
        }

        return new SelectStatement(
                table,
                selectColumns,
                null,
                List.of(),
                distinct,
                conditions,
                groupBy,
                having,
                orderBy,
                limit,
                rawFirst,
                null,
                rawFirstParams,
                List.of(),
                comment,
                List.of(),
                null,
                null,
                new ArrayList<>(getUnknownMethodNames())
        );
    }

    /**
     * 解析聚合列（selectCount/selectSum/selectMin/selectMax/selectAvg/selectLen，官方 API）。
     *
     * @param call     聚合调用
     * @param function SQL 聚合函数名（MAX/SUM/...）
     * @return 聚合列（带别名时返回 AS 别名）
     */
    private List<ColumnRef> parseAggregate(WrapperCall call, String function) {
        List<ColumnRef> cols = columnArgs(call);
        ColumnRef column = cols.isEmpty() ? null : cols.get(0);
        if (column == null) return List.of();
        String alias = null;
        WrapperArg arg1 = argAt(call.getArgs(), 1);
        if (arg1 instanceof WrapperArg.AliasArg aa) alias = aa.getPropertyName();
        else if (arg1 instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) alias = lit.getUnquoted();
        }
        if (alias != null) {
            return List.of(new ColumnRef(column.getTableAlias(), column.getColumnName(), alias, function,
                    column.getRawExpr(), column.getEntityClass(), column.getType()));
        }
        return List.of(new ColumnRef(column.getTableAlias(), column.getColumnName(), column.getAlias(), function,
                column.getRawExpr(), column.getEntityClass(), column.getType()));
    }

    /**
     * 解析 selectFunc（模板 + FuncArg）。
     *
     * @param call selectFunc 调用
     * @return 完整聚合列
     */
    private List<ColumnRef> parseSelectFunc(WrapperCall call) {
        SqlValue first = WrapperConverterKt.asValue(argAt(call.getArgs(), 0));
        WrapperArg.FuncArg func = argAt(call.getArgs(), 1) instanceof WrapperArg.FuncArg fa ? fa : null;
        if (func == null) return List.of();
        String alias = null;
        WrapperArg arg2 = argAt(call.getArgs(), 2);
        if (arg2 instanceof WrapperArg.AliasArg aa) alias = aa.getPropertyName();
        else if (arg2 instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) alias = lit.getUnquoted();
        }
        // 枚举形态（T-M21-06）：SUM(t.col) [AS alias]
        if (first instanceof SqlValue.Placeholder ph) {
            String fn = enumFunctionOf(ph.getSource());
            if (fn == null) return List.of();
            ColumnRef column = func.getColumns().isEmpty() ? null : func.getColumns().get(0);
            if (column == null) return List.of();
            ColumnRef withPrefix = columnPrefix != null ? WrapperConverterKt.withTableAlias(column, columnPrefix) : column;
            String expr = fn + "(" + withPrefix.qualifiedName(dialect) + ")";
            return List.of(new ColumnRef(null, expr, alias, null, expr, null, null));
        }
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（模板含运行期段时静态段保留、运行期段写 `?`）
        SqlFragment templateFragment = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 0));
        if (templateFragment == null) return List.of();
        String template = templateFragment.getText();
        String expr = template;
        for (ColumnRef col : func.getColumns()) {
            if (!expr.contains("%s")) break;
            ColumnRef withPrefix = columnPrefix != null ? WrapperConverterKt.withTableAlias(col, columnPrefix) : col;
            expr = expr.replaceFirst("%s", withPrefix.qualifiedName(dialect));
        }
        int idx = 0;
        for (SqlValue value : func.getValues()) {
            expr = expr.replace("{" + idx + "}", renderFuncValue(value));
            idx++;
        }
        if (expr.contains("%s")) return List.of();
        return List.of(new ColumnRef(null, expr, alias, null, expr, null, null));
    }

    /**
     * MPJ 内置函数枚举名 → SQL 函数名映射（未知枚举返回 null）。
     *
     * @param source 枚举引用占位（形如 "DefaultFuncEnum.SUM" / "SUM"）
     * @return SQL 函数名；未识别返回 null
     */
    private static String enumFunctionOf(String source) {
        int dot = source.lastIndexOf('.');
        String enumName = (dot >= 0 ? source.substring(dot + 1) : source).trim().toUpperCase();
        return switch (enumName) {
            case "SUM" -> "SUM";
            case "COUNT" -> "COUNT";
            case "MAX" -> "MAX";
            case "MIN" -> "MIN";
            case "AVG" -> "AVG";
            case "LEN" -> "LENGTH";
            case "CONCAT" -> "CONCAT";
            default -> null;
        };
    }

    /** selectFunc 绑定参数渲染：字面量原样（raw），运行时值渲染为 `?`。 */
    private static String renderFuncValue(SqlValue value) {
        if (value instanceof SqlValue.Literal lit) return lit.getRaw();
        if (value instanceof SqlValue.Placeholder) return "?";
        return "";
    }

    /** 二元比较：`column op value`；列对列与子查询形态。 */
    private Condition simple(WrapperCall call, String op) {
        // D292 A 档：首参不是列（运行期表达式 / 非列实参）→ 条件整条消失，必须留痕
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        if (call.getArgs().size() >= 3 && argAt(call.getArgs(), 2) instanceof WrapperArg.NestedArg) {
            return subQueryCondition(call, op);
        }
        WrapperArg right = argAt(call.getArgs(), 1);
        if (right instanceof WrapperArg.ColumnArg ca) {
            return new Condition.ColumnComparison(column, ca.getColumn(), null);
        }
        // D292 A 档：右值不是值（且不是列）→ 渲染不出 `col op ?`，条件整条消失
        SqlValue value = argAsValue(argAt(call.getArgs(), 1));
        if (value == null) return noteAndNull(call);
        return new Condition.Simple(column, op, value, null);
    }

    /** eqOrIsNull：值静态求值为 null 时 `col IS NULL`，否则 `col = 值`。 */
    private Condition eqOrIsNull(WrapperCall call) {
        // D292 A 档：列或值还原不出 → 条件整条消失（同 simple）
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        SqlValue value = argAsValue(argAt(call.getArgs(), 1));
        if (value == null) return noteAndNull(call);
        if (value instanceof SqlValue.Literal lit && "NULL".equals(lit.getRaw())) {
            return new Condition.Unary(column, "IS NULL", null);
        }
        return new Condition.Simple(column, "=", value, null);
    }

    /** allEq：Map 键值对展开为多条 `col = ?` AND 连接。 */
    private Condition parseAllEq(WrapperCall call) {
        WrapperArg.MapArg mapArg = null;
        for (WrapperArg a : call.getArgs()) {
            if (a instanceof WrapperArg.MapArg ma) { mapArg = ma; break; }
        }
        // D292 A 档：实参里没有 MapArg（Map 不可还原）→ 展开不出任何 `col = ?`，条件整条消失
        if (mapArg == null) return noteAndNull(call);
        if (mapArg.getEntries().isEmpty()) {
            return new Condition.Raw("<Map 等值条件: col = ? AND col = ? ...>", null);
        }
        List<Condition> children = new ArrayList<>();
        for (Pair<ColumnRef, SqlValue> entry : mapArg.getEntries()) {
            ColumnRef column = entry.getFirst();
            SqlValue value = entry.getSecond();
            ColumnRef qualified = columnPrefix != null ? WrapperConverterKt.withTableAlias(column, columnPrefix) : column;
            if (mapArg.getNull2IsNull() && value instanceof SqlValue.Literal lit && "NULL".equals(lit.getRaw())) {
                children.add(new Condition.Unary(qualified, "IS NULL", null));
            } else {
                children.add(new Condition.Simple(qualified, "=", value, null));
            }
        }
        // D292 A 档：MapArg 在但一条都展开不出 → 条件消失（entries 非空时 mapNotNull 不会丢，
        // 此分支是防御性口径，与入参不可还原同档）
        if (children.isEmpty()) return noteAndNull(call);
        return new Condition.Group(Connector.AND, children, null, false);
    }

    /**
     * setEntity：实体非 null 字段追加 where 等值条件（静态近似：全列 {@code col = ?}）。
     *
     * <p>D255：每列的占位符必须带<b>唯一参数键</b>（{@code query.id}、{@code query.password}…），
     * 不能共用匿名 {@code "?"}。预览参数面板按 source 建输入框、按 source 取值回填——共用 {@code "?"}
     * 会让 15 个输入框读写同一个 {@code paramValues} 键：改一个框全列跟着变，清除只写回第一个框。
     * 前缀取实参表达式（{@code setEntity(query)} → {@code query}），不可命名时回退 {@code entity}；
     * 同一条链多次 setEntity 用序号区分。</p>
     */
    private List<Condition> parseSetEntity(WrapperCall call) {
        String prefix = ParamSourceNaming.uniquePrefix(
                ParamSourceNaming.prefixOf(call.getArgs()), ++setEntitySeq);
        List<Condition> result = new ArrayList<>();
        for (ColumnInfo col : table.getColumns()) {
            ColumnRef column = new ColumnRef(null, col.getColumnName(), null, null, null, null, null);
            ColumnRef qualified = columnPrefix != null ? WrapperConverterKt.withTableAlias(column, columnPrefix) : column;
            result.add(new Condition.Simple(qualified, "=",
                    new SqlValue.Placeholder(ParamSourceNaming.source(prefix, col.getColumnName())), null));
        }
        return result;
    }

    /** 子查询条件：`col op (SELECT ...)`。 */
    private Condition subQueryCondition(WrapperCall call, String op) {
        // D292 A 档：列还原不出 → 整条 `IN (子查询)` 消失（命中集从「子集」变「全表」）
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        WrapperArg.EntityRefArg subTable = argAt(call.getArgs(), 1) instanceof WrapperArg.EntityRefArg e ? e : null;
        if (subTable == null) return noteAndNull(call);
        WrapperArg.NestedArg nested = argAt(call.getArgs(), 2) instanceof WrapperArg.NestedArg n ? n : null;
        if (nested == null) return noteAndNull(call);
        // D278 缺口 B：子查询沿用父实例的未识别方法收集器——子查询里未建模的链方法
        // （w.eq(...).byKeyword(...)）从此与主链一起进 unknownMethods，不再既不报也不留痕。
        // D291：同时继承父家族的静默白名单（嵌套链在 PSI 层恒为 NESTED，按链类型判家族会误报
        // selectAll 这类 MPJ 自有方法）。
        SelectStatement subStatement = new QueryWrapperParser(subTable.getTableInfo(), null, dialect,
                getUnknownMethodNames(), silentFamily).parse(nested.getChain());
        // D291：子语句的占位符来源随条件一起带出——Condition.Raw 的渲染点按 params 顺序登记
        // 进参数表，不收集会让子查询里的 `?` 与参数表整体错位（面板把子查询占位符当成后续条件的参数）。
        GeneratedSql generated = SqlGenerator.generateWithParams(subStatement, true);
        return new Condition.Raw(column.qualifiedName(dialect) + " " + op + " (" + generated.getSql() + ")",
                null, generated.getUnresolvedParams());
    }

    /** LIKE 条件。 */
    private Condition like(WrapperCall call, boolean negated, LikePosition position) {
        // D292 A 档：列或值还原不出 → `col LIKE ?` 渲染不出来，条件整条消失
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        SqlValue value = argAsValue(argAt(call.getArgs(), 1));
        if (value == null) return noteAndNull(call);
        return new Condition.Like(column, negated, value, position, null);
    }

    /** IN 列表条件；子查询形态 `column IN (SELECT ...)`。 */
    private Condition inList(WrapperCall call, boolean negated) {
        // D292 A 档：列还原不出 → `col IN (...)` 渲染不出来，条件整条消失
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        if (call.getArgs().size() >= 3 && argAt(call.getArgs(), 2) instanceof WrapperArg.NestedArg) {
            return subQueryCondition(call, negated ? "NOT IN" : "IN");
        }
        List<SqlValue> values = new ArrayList<>();
        List<WrapperArg> callArgsTail = call.getArgs().size() > 1 ? call.getArgs().subList(1, call.getArgs().size()) : java.util.Collections.emptyList();
        for (WrapperArg a : callArgsTail) {
            SqlValue v = argAsValue(a);
            if (v != null) values.add(v);
        }
        // D331-D2（FR-0051）：空集合字面量展开成零个值 → 条件省略 + 留痕。
        // D331-D1 翻转 psi 层后 `List.of()` / `Arrays.asList()` 展开成零个实参，本行成为
        // 真实源码可达路径——静默省略就成了用户可见的「条件凭空消失」，
        // 故改为 noteAndNull：条件仍然省略（MP 的 inExpression 对空集合产 `IN ()`，
        // 多数方言语法错，省略更接近安全口径），但必须走 unknownMethods 红字通道留痕。
        if (values.isEmpty()) return noteAndNull(call);
        return new Condition.In(column, negated, values, null);
    }

    /** BETWEEN 条件。 */
    private Condition between(WrapperCall call, boolean negated) {
        // D292 A 档：列或任一端点还原不出 → `col BETWEEN ? AND ?` 渲染不出来，条件整条消失
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        SqlValue lo = argAsValue(argAt(call.getArgs(), 1));
        if (lo == null) return noteAndNull(call);
        SqlValue hi = argAsValue(argAt(call.getArgs(), 2));
        if (hi == null) return noteAndNull(call);
        return new Condition.Between(column, negated, lo, hi, null);
    }

    /** IN SQL 片段条件（inSql / notInSql）。 */
    private Condition inSql(WrapperCall call, boolean negated) {
        // D292 A 档：列或片段还原不出 → 整条 `IN (子查询)` 消失（命中集从「子集」变「全表」）
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（`"SELECT id FROM t WHERE x = " + x` → `... x = ?`）
        SqlFragment frag = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 1));
        if (frag == null) return noteAndNull(call);
        String op = negated ? "NOT IN" : "IN";
        return new Condition.Raw(column.qualifiedName(dialect) + " " + op + " (" + frag.getText() + ")", null, frag.getParams());
    }

    /** 比较 SQL 片段条件（eqSql/gtSql/geSql/ltSql/leSql）。 */
    private Condition compareSql(WrapperCall call, String op) {
        // D292 A 档：列或片段还原不出 → `col op (子查询)` 整条消失（命中集从子集变全表）
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        SqlFragment frag = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 1));
        if (frag == null) return noteAndNull(call);
        return new Condition.Raw(column.qualifiedName(dialect) + " " + op + " (" + frag.getText() + ")", null, frag.getParams());
    }

    /** NOT 嵌套条件（not(consumer)）。 */
    private Condition parseNot(WrapperCall call) {
        // D292 A 档：首参不是嵌套链（形态还原不出）→ 整条 NOT 消失
        WrapperArg.NestedArg nested = argAt(call.getArgs(), 0) instanceof WrapperArg.NestedArg n ? n : null;
        if (nested == null) return noteAndNull(call);
        List<Condition> children = parseInternal(nested.getChain()).getConditions();
        // D292 A/B 分档：体内有调用但全失败 = 真丢（留痕）；体内零调用（not(w -> {})）
        // = 合法空组，与 and/nested 同口径，不得留痕
        if (children.isEmpty()) return nested.getChain().getCalls().isEmpty() ? null : noteAndNull(call);
        return new Condition.Group(Connector.AND, children, null, true);
    }

    /** 一元条件：IS NULL / IS NOT NULL。 */
    private Condition unary(WrapperCall call, String op) {
        // D292 A 档：列还原不出 → `col IS NULL` 整条消失（换成不限空值的全表）
        ColumnRef column = argAsColumn(argAt(call.getArgs(), 0));
        if (column == null) return noteAndNull(call);
        return new Condition.Unary(column, op, null);
    }

    /** 逻辑分组：and(lambda) / or(lambda) / and(wrapper) / or(wrapper)。 */
    private Condition parseGroup(WrapperCall call) {
        // M38.2（语义对照矩阵实证）：组内连接词恒为 AND——lambda 内条件默认 AND 连接，lambda 内
        // 显式无参 or() 由嵌套解析自身的 orPending 产生 OR 子组（下方展平保留）。组与前条件的
        // **外层**连接词由调用方的 orPending 表达：or(Consumer) → OR，and/nested → AND。
        // 原实现把方法名 or 用作组内连接词 → or(w -> w.eq(2).eq(3)) 错渲染为 `AND (2 OR 3)`（内外颠倒）。
        Connector connector = Connector.AND;
        // D292 A 档：首参不是嵌套链（形态还原不出）→ 整组消失
        WrapperArg.NestedArg nested = argAt(call.getArgs(), 0) instanceof WrapperArg.NestedArg n ? n : null;
        if (nested == null) return noteAndNull(call);
        List<Condition> children = parseInternal(nested.getChain()).getConditions();
        // D292 A/B 分档（与 parseNot 同口径）：体内有调用但全失败 = 真丢；and(w -> {}) 零调用
        // = 合法空组（MP 自身还会拼出非法 `AND ()`，省略更安全），不得留痕
        if (children.isEmpty()) return nested.getChain().getCalls().isEmpty() ? null : noteAndNull(call);
        if (children.size() == 1 && children.get(0) instanceof Condition.Group) return children.get(0);
        return new Condition.Group(connector, children, null, false);
    }

    /** 分组方法布尔条件重载（and/or/nested/not/func 的 condition 首参）。 */
    private Condition parseGroupFlagged(WrapperCall call) {
        FlagAnalysis analysis = stripGroupFlag(call);
        WrapperCall effective = analysis != null ? analysis.call() : call;
        Condition group = parseGroup(effective);
        if (group == null) return null;
        return analysis != null ? flagged(group, analysis) : group;
    }

    /** not(condition, w -> ...) 布尔重载（与 parseGroupFlagged 同模式）。 */
    private Condition parseNotFlagged(WrapperCall call) {
        FlagAnalysis analysis = stripGroupFlag(call);
        WrapperCall effective = analysis != null ? analysis.call() : call;
        Condition group = parseNot(effective);
        if (group == null) return null;
        return analysis != null ? flagged(group, analysis) : group;
    }

    /** 剥离分组方法的布尔条件首参。 */
    private FlagAnalysis stripGroupFlag(WrapperCall call) {
        if (!GROUP_FLAG_METHODS.contains(call.getMethodName())) return null;
        WrapperArg first = argAt(call.getArgs(), 0);
        if (first == null) return null;
        if (first instanceof WrapperArg.NestedArg) return null;
        SqlValue firstValue = WrapperConverterKt.asValue(first);
        if (firstValue == null) return null;
        String flagText;
        if (firstValue instanceof SqlValue.Literal lit) flagText = lit.getUnquoted();
        else if (firstValue instanceof SqlValue.Placeholder ph) flagText = ph.getSource();
        else flagText = null;
        if (firstValue instanceof SqlValue.Literal && !"true".equals(flagText) && !"false".equals(flagText)) return null;
        boolean defaultEnabled = !(firstValue instanceof SqlValue.Literal lit && "false".equals(lit.getUnquoted()));
        return new FlagAnalysis(new WrapperCall(call.getMethodName(), call.getArgs().size() > 1 ? call.getArgs().subList(1, call.getArgs().size()) : java.util.List.of()),
                flagText, defaultEnabled);
    }

    /** HAVING：嵌套链全部条件组成 AND 组。 */
    private Condition parseHaving(WrapperCall call) {
        // M38.2（语义对照矩阵实证）：字符串版 having("count(*) > 3")（MP 官方 API）——
        // 原实现只认 lambda 嵌套形态，字符串片段被静默丢弃。按原生片段透传渲染。
        WrapperArg firstArg = argAt(call.getArgs(), 0);
        if (firstArg instanceof WrapperArg.ValueArg) {
            // T-UpdateSetSqlConcat：片段位取 asSqlFragment（`having("count(*) > " + n)` → `count(*) > ?`）
            SqlFragment frag = WrapperConverterKt.asSqlFragment(firstArg);
            if (frag != null && !frag.getText().isBlank()) {
                return new Condition.Raw(frag.getText(), null, frag.getParams());
            }
        }
        WrapperArg.NestedArg nested = argAt(call.getArgs(), 0) instanceof WrapperArg.NestedArg n ? n : null;
        if (nested == null) return null;
        List<Condition> conditions = parseInternal(nested.getChain()).getConditions();
        if (conditions.isEmpty()) return null;
        return conditions.size() == 1 ? conditions.get(0) : new Condition.Group(Connector.AND, conditions, null, false);
    }

    /** ORDER BY 项列表；支持 orderByAsc("alias", Entity::getX) 字符串别名前缀。 */
    private List<OrderByItem> orderItems(WrapperCall call, boolean asc) {
        WrapperArg first = argAt(call.getArgs(), 0);
        if (first instanceof WrapperArg.ValueArg va && call.getArgs().size() >= 2) {
            SqlValue v = va.getValue();
            String alias = v instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
            if (alias != null && !alias.isEmpty()) {
                List<OrderByItem> result = new ArrayList<>();
                List<WrapperArg> callArgsTail = call.getArgs().size() > 1 ? call.getArgs().subList(1, call.getArgs().size()) : java.util.Collections.emptyList();
        for (WrapperArg a : callArgsTail) {
                    if (a instanceof WrapperArg.ColumnArg ca) {
                        result.add(new OrderByItem(WrapperConverterKt.withTableAlias(ca.getColumn(), alias), asc));
                    }
                }
                return result;
            }
        }
        List<OrderByItem> result = new ArrayList<>();
        for (ColumnRef col : columnArgs(call)) result.add(new OrderByItem(col, asc));
        return result;
    }

    /**
     * D296：MPJ Str 族（groupByStr / orderByStr / orderByAscStr / orderByDescStr）的实参归一：
     * 剥 boolean condition 前缀，并按官方签名给出排序方向。
     *
     * <p>官方签名（mybatis-plus-join-core 1.5.8 FuncStr.java）：
     * groupByStr(boolean condition, List&lt;String&gt; columns)（:328）/ groupByStr(List)；
     * orderByStr(boolean condition, boolean isAsc, List&lt;String&gt; columns)（:449）；
     * orderByAscStr(condition, List)（:359）→ orderByStr(condition, true, ...)；
     * orderByDescStr(condition, List)（:394）→ orderByStr(condition, false, ...)。
     *
     * <p>列名的 List 实参已在 psi 层（ArgResolver）展开成多个字面量，这里只剩布尔前缀。
     * 判定走 {@link #booleanFlag}，与 orderBy 分支同一判据（L117 判据同源）。
     *
     * <p>condition 为字面量 false 是 MPJ {@code maybeDo(false, ...)} 的合法空语义
     * （整条不拼进 SQL）：返回 null，调用方不产出也不得留痕——留痕就是用户可见的假告警。
     *
     * @param fixedAsc 由方法名固定的方向（orderByAscStr=true / orderByDescStr=false）；
     *                 null = 取 orderByStr 的第二参 isAsc（缺省 ASC）
     */
    private StrFamilyCall strFamilyCall(WrapperCall call, Boolean fixedAsc) {
        List<WrapperArg> args = new ArrayList<>(call.getArgs());
        // 条件前缀：官方签名首参恒为 boolean condition（groupByStr(List) 等单参默认重载除外）
        Boolean condition = booleanFlag(args.isEmpty() ? null : args.get(0));
        if (condition == Boolean.FALSE) return null;
        if (condition != null) args.remove(0);
        boolean asc = fixedAsc != null ? fixedAsc : true;
        if (fixedAsc == null) {
            Boolean isAsc = booleanFlag(args.isEmpty() ? null : args.get(0));
            if (isAsc != null) {
                asc = isAsc;
                args.remove(0);
            }
        }
        return new StrFamilyCall(new WrapperCall(call.getMethodName(), args), asc);
    }

    /** strFamilyCall 的归一结果：剥掉布尔前缀后的调用 + 排序方向。 */
    private record StrFamilyCall(WrapperCall call, boolean asc) {
    }

    /** orderByAscStr/orderByDescStr：归一后的调用按固定方向转 ORDER BY 项。 */
    private List<OrderByItem> orderItemsOf(StrFamilyCall parsed, List<OrderByItem> sink) {
        List<OrderByItem> result = new ArrayList<>();
        for (ColumnRef col : columnArgs(parsed.call())) result.add(new OrderByItem(col, parsed.asc()));
        return result;
    }

    /**
     * 实参是否为布尔字面量（true / false），返回其值；其余（字符串列名、运行时占位符）返回 null。
     *
     * <p>D296 / L117 判据同源：结构方法的布尔位判定只此一处——orderBy(condition, isAsc, R...)
     * 的两个前缀位与 MPJ Str 族的 condition / isAsc 共用本函数，不在分支里各写一份。
     * 只认字面量（不认占位符）：结构方法里运行时布尔与「列名占位符」在静态层面无法区分
     * （groupByStr(colsVar) 的 colsVar 是 List&lt;String&gt; 变量，也会落成占位符），
     * 把占位符当条件前缀会把整条子句吞掉。
     */
    private static Boolean booleanFlag(WrapperArg arg) {
        if (!(arg instanceof WrapperArg.ValueArg va)) return null;
        if (!(va.getValue() instanceof SqlValue.Literal lit)) return null;
        if ("true".equals(lit.getUnquoted())) return true;
        if ("false".equals(lit.getUnquoted())) return false;
        return null;
    }

    /**
     * D278 缺口 E + D286：记录「已识别但解析失败」的链方法。
     *
     * <p>与 {@link #getUnknownMethodNames()} 同池（面板同一条红字）——对用户而言「这个方法没解析出来」
     * 的后果完全一样：SQL 里少了它本该贡献的那部分。区别只在归因：else 分支是「不认识这个名字」，
     * 本函数是「认识名字但实参形态还原不了」。
     *
     * <p>只由已确认空产出即失败的分支调用。返回空属正确空语义的分支（select() 无参 = 全列、
     * select(Class, predicate) 过滤出零列 = select(i -> false) 语义）不得调用。
     *
     * <p>D299：留痕粒度 = 方法名 + 实参摘要（与 callSummaryLabel 同一口径）。LinkedHashSet
     * 仍按完全相同的摘要去重，不会因细化粒度而刷屏。
     */
    private void noteParseFailure(WrapperCall call) {
        getUnknownMethodNames().add(WrapperConverterKt.callSummaryLabel(call));
    }

    /** D292：条件族解析失败留痕（条件从 WHERE 里消失）。转发 {@link #noteParseFailure}。 */
    private void noteDroppedCondition(WrapperCall call) {
        noteParseFailure(call);
    }

    /**
     * D292：条件族 A 档的 return noteAndNull(call) 形态——留痕并返回 null（条件不加入）。
     * 存在的意义是把「留痕 + 返回 null」写成一行；返回类型是 Condition 以便
     * {@code ?: return noteAndNull(call)} 直接成立。
     */
    private Condition noteAndNull(WrapperCall call) {
        noteDroppedCondition(call);
        return null;
    }

    /**
     * D286：when 分支的统一零产出判据——赋值函数返回空集合即「这一项真的丢了」。
     * 把判据挂在返回值上（而不是入参形态上）才能覆盖赋值函数内部的所有早退路径。
     * 不要用它判 select 分支：select() 无实参返回空是合法全列语义，不是失败。
     */
    private <T> void noteIfEmpty(WrapperCall call, List<T> produced, List<T> sink) {
        sink.addAll(produced);
        if (produced.isEmpty()) noteParseFailure(call);
    }

    /**
     * D278 缺口 E：last 实参是否是 LIMIT 语义位（limit ...）。
     *
     * <p>用于区分 last 返回 null 的两层含义：limit 前缀但形态不合法 → 既有安全忽略口径
     * （不产出 LIMIT，也不该报红字）；非 limit 前缀 → MP 的原生尾缀透传，SELECT 链渲染不了，
     * 属于真丢东西。D297（L117）：判据与 rawTailFragment 同源——统一走 isLimitTail。
     */
    private boolean isLimitPrefixed(WrapperCall call) {
        SqlValue v = argAsValue(argAt(call.getArgs(), 0));
        if (v instanceof SqlValue.Literal lit && lit.getUnquoted() != null) {
            return WrapperConverterKt.isLimitTailForParser(lit.getUnquoted());
        }
        SqlFragment fragment = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 0));
        return fragment != null && WrapperConverterKt.isLimitTailForParser(fragment.getText());
    }

    /**
     * LIMIT 解析：last("limit 10") / last("limit 5, 10")（MP 语义：offset, count）。
     *
     * <p>T-UpdateSetSqlConcat：运行期段渲染成 {@code ?} 后按<b>占位形态</b>建模（{@code last("LIMIT " + n)}）——
     * LimitClause 本就持有 SqlValue，生成器的 limit 渲染点会按序登记占位符来源。
     */
    private LimitClause parseLimit(WrapperCall call) {
        SqlValue v = argAsValue(argAt(call.getArgs(), 0));
        String literalText = v instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
        if (literalText != null) return parseLimitText(literalText);
        SqlFragment fragment = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 0));
        if (fragment == null) return null;
        return parseLimitFragment(fragment);
    }

    /** 纯文本 LIMIT（既有口径：数字 / `5, 10` / `5 OFFSET 10`）。 */
    private LimitClause parseLimitText(String text) {
        Matcher m = LIMIT_PATTERN.matcher(text);
        if (!m.find()) return null;
        Long first = parseLongOrNull(m.group(1));
        if (first == null) return null;
        Long second = parseLongOrNull(m.group(2));
        if (second != null) return new LimitClause(first, second);
        // M38.2（语义对照矩阵实证）：MySQL 另一形态 "limit 5 OFFSET 10"（MP last 常用）——
        // 原正则不认 OFFSET，OFFSET 被静默丢弃
        Matcher om = OFFSET_PATTERN.matcher(text);
        Long offset = om.find() ? parseLongOrNull(om.group(1)) : null;
        return offset != null ? new LimitClause(offset, first) : new LimitClause(null, first);
    }

    /**
     * 占位 LIMIT（T-UpdateSetSqlConcat）：{@code limit ?} / {@code limit ?, ?} / {@code limit ? offset ?}，
     * 也接受数字与占位混排（{@code limit 5, ?}）。占位符按片段来源顺序取名。
     */
    private LimitClause parseLimitFragment(SqlFragment fragment) {
        Matcher m = LIMIT_FRAGMENT_PATTERN.matcher(fragment.getText().trim());
        if (!m.find()) return null;
        String body = m.group(1).trim();
        int[] paramIndex = {0};
        Matcher om = LIMIT_FRAGMENT_OFFSET_PATTERN.matcher(body);
        if (om.find()) {
            SqlValue count = limitValueOf(om.group(1).trim(), fragment, paramIndex);
            if (count == null) return null;
            SqlValue offset = limitValueOf(om.group(2).trim(), fragment, paramIndex);
            if (offset == null) return null;
            return new LimitClause(offset, count);
        }
        String[] parts = body.split(",");
        if (parts.length == 1) {
            SqlValue count = limitValueOf(parts[0].trim(), fragment, paramIndex);
            return count != null ? new LimitClause(null, count) : null;
        }
        if (parts.length == 2) {
            SqlValue offset = limitValueOf(parts[0].trim(), fragment, paramIndex);
            if (offset == null) return null;
            SqlValue count = limitValueOf(parts[1].trim(), fragment, paramIndex);
            if (count == null) return null;
            return new LimitClause(offset, count);
        }
        return null;
    }

    /** LIMIT 片段 token 取值：`?` 按来源顺序取占位来源、纯数字为字面量、其余无效。 */
    private SqlValue limitValueOf(String token, SqlFragment fragment, int[] paramIndex) {
        if ("?".equals(token)) {
            List<String> params = fragment.getParams();
            String source = paramIndex[0] < params.size() ? params.get(paramIndex[0]) : WrapperConverterKt.UNKNOWN_PARAM;
            paramIndex[0]++;
            return new SqlValue.Placeholder(source);
        }
        if (LIMIT_DIGIT_PATTERN.matcher(token).matches()) {
            return new SqlValue.Literal(token);
        }
        return null;
    }

    /**
     * 布尔条件重载分析结果：剥离布尔标志后的调用 + 动态条件 toggle 预置信息。
     *
     * @param call          剥离布尔标志后的调用
     * @param flagSource    布尔条件实参源码文本（tooltip）；null 表示非布尔重载
     * @param defaultEnabled 默认勾选态（字面量 true→true、false→false；运行时布尔→true）
     */
    private record FlagAnalysis(WrapperCall call, String flagSource, boolean defaultEnabled) {
    }

    /**
     * 分析条件调用的布尔条件重载（P02/M12）：首参为布尔标志 → 剥离并固化动态条件元数据。
     *
     * 标志判定：一元方法（isNull/isNotNull）标志形态为 [flag, col]（2 参）；
     * 其余为 [flag, col, val...]（≥3 参）。首参为列引用时恒非标志。
     *
     * @param call 条件调用
     * @return 分析结果；非布尔重载（普通条件/其他方法）返回 null
     */
    private FlagAnalysis analyzeFlag(WrapperCall call) {
        if (!CONDITION_METHODS.contains(call.getMethodName())) return null;
        WrapperArg first = argAt(call.getArgs(), 0);
        if (first instanceof WrapperArg.ColumnArg || first instanceof WrapperArg.NestedArg
                || first instanceof WrapperArg.OnConditionArg) return null;
        SqlValue firstValue = WrapperConverterKt.asValue(first);
        if (firstValue == null) return null;
        boolean flaggedArity;
        if (UNARY_METHODS.contains(call.getMethodName())) {
            flaggedArity = call.getArgs().size() == 2;
        } else if ("allEq".equals(call.getMethodName())) {
            flaggedArity = call.getArgs().size() >= 2;
        } else {
            flaggedArity = call.getArgs().size() >= 3;
        }
        if (!flaggedArity) return null;

        String flagText;
        if (firstValue instanceof SqlValue.Literal lit) flagText = lit.getUnquoted();
        else if (firstValue instanceof SqlValue.Placeholder ph) flagText = ph.getSource();
        else flagText = null;
        if (firstValue instanceof SqlValue.Literal && !"true".equals(flagText) && !"false".equals(flagText)) return null;
        boolean defaultEnabled = !(firstValue instanceof SqlValue.Literal lit && "false".equals(lit.getUnquoted()));
        return new FlagAnalysis(new WrapperCall(call.getMethodName(), call.getArgs().size() > 1 ? call.getArgs().subList(1, call.getArgs().size()) : java.util.List.of()),
                flagText, defaultEnabled);
    }

    /** 为条件挂载动态条件元数据（值来源/标签由条件模型计算，id 按 pre-order 递增）。 */
    private Condition bindToggle(Condition condition, FlagAnalysis analysis) {
        List<String> sources = valueSourcesOf(condition);
        ConditionToggle toggle = new ConditionToggle(
                "c" + (toggleSeq++),
                analysis != null ? analysis.flagSource() : null,
                analysis != null ? analysis.defaultEnabled() : true,
                SqlGenerator.renderConditionText(condition),
                sources.isEmpty() ? null : sources.get(0),
                sources
        );
        return condition.withToggle(toggle);
    }

    /** 条件挂载动态条件元数据（M12 + M19.6）：所有条件均可勾选开关。 */
    private Condition flagged(Condition condition, FlagAnalysis analysis) {
        if (condition == null) return null;
        return bindToggle(condition, analysis);
    }

    /** 条件关联的未解析参数来源（Simple/Like 单值；Between 双值；In 各值）。 */
    private static List<String> valueSourcesOf(Condition condition) {
        if (condition instanceof Condition.Simple s) {
            return listOfNotNull(s.getValue() instanceof SqlValue.Placeholder ph ? ph.getSource() : null);
        }
        if (condition instanceof Condition.Like l) {
            return listOfNotNull(l.getPattern() instanceof SqlValue.Placeholder ph ? ph.getSource() : null);
        }
        if (condition instanceof Condition.Between b) {
            List<String> r = new ArrayList<>();
            if (b.getLo() instanceof SqlValue.Placeholder ph) r.add(ph.getSource());
            if (b.getHi() instanceof SqlValue.Placeholder ph) r.add(ph.getSource());
            return r;
        }
        if (condition instanceof Condition.In i) {
            List<String> r = new ArrayList<>();
            for (SqlValue v : i.getValues()) {
                if (v instanceof SqlValue.Placeholder ph) r.add(ph.getSource());
            }
            return r;
        }
        return List.of();
    }

    /**
     * 添加条件并维护 orPending 状态：条件成功加入后 orPending 复位（无参 or() 已被消费）。
     *
     * <p>D297（A6）：条件解析失败（null）时 orPending 同样复位。MP 的 or() 是立即追加
     * OR 关键字（AbstractWrapper.java:255-257 的 appendSqlSegments(OR)），早已被这条丢失的
     * 条件消耗掉，不该顺延给下一条好条件——否则 eq(a).or().eq(bad).eq(c) 产出 (a OR c)，
     * 而 MP 是 {@code a OR bad = ? AND c}：a OR c 是后者的真超集（写族 = 多删多改）。
     * 复位后产出 a AND c——对 SELECT 偏窄、对写族偏安全。
     * 不插 1=1 占位（(a OR 1=1 AND c) 仍是错的），留痕仍由调用方 noteDroppedCondition 负责。
     */
    private boolean addConditionFlagged(List<Condition> conditions, Condition condition, boolean orPending) {
        if (condition == null) return false;
        addCondition(conditions, condition, orPending);
        return false;
    }

    /** 添加条件；orPending 为 true 时与上一条件组成 OR 分组。 */
    private void addCondition(List<Condition> conditions, Condition condition, boolean orPending) {
        if (orPending && !conditions.isEmpty()) {
            Condition prev = conditions.remove(conditions.size() - 1);
            conditions.add(new Condition.Group(Connector.OR, List.of(prev, condition), null, false));
        } else {
            conditions.add(condition);
        }
    }

    /**
     * apply / exists 共用的「布尔前缀 + SQL 模板 + {i} 绑定参数」解析。
     *
     * @param call apply / exists 调用
     * @return 解析模板；参数不足返回 null
     */
    private RawTemplate parseRawTemplate(WrapperCall call) {
        List<WrapperArg> args = call.getArgs();
        if (args.isEmpty()) return null;
        WrapperArg first = args.get(0);
        SqlValue flagValue = WrapperConverterKt.asValue(first);
        boolean hasFlag;
        if (args.size() >= 2) {
            if (flagValue instanceof SqlValue.Literal lit) {
                hasFlag = "true".equals(lit.getUnquoted()) || "false".equals(lit.getUnquoted());
            } else if (flagValue instanceof SqlValue.Placeholder) {
                // T-UpdateSetSqlConcat：带片段形态的运行期实参是 SQL 模板（`apply("x > " + v, w)`），
                // 不是布尔前缀——否则模板会被当 flag 吞掉，真正的模板位被错取成第二参
                hasFlag = WrapperConverterKt.asSqlFragment(first) == null;
            } else {
                hasFlag = !(first instanceof WrapperArg.ValueArg);
            }
        } else {
            hasFlag = false;
        }
        int startIndex = hasFlag ? 1 : 0;
        if (args.size() <= startIndex) return null;
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（`apply("amount > " + x)` → `amount > ?`）
        SqlFragment templateFragment = WrapperConverterKt.asSqlFragment(argAt(args, startIndex));
        if (templateFragment == null) return null;
        // `{i}` 绑定参数替换 + 按最终文本顺序登记占位符来源（不登记会让面板回填整体错位）
        // 注意：null 值保留在列表里（{i} 索引对齐），缺失绑定原样保留 `{i}`
        List<SqlValue> values = new ArrayList<>();
        List<WrapperArg> tailArgs = args.size() > startIndex + 1 ? args.subList(startIndex + 1, args.size()) : java.util.Collections.emptyList();
        for (WrapperArg a : tailArgs) {
            values.add(WrapperConverterKt.asValue(a));
        }
        SqlFragment rendered = WrapperConverterKt.renderSqlFragment(templateFragment, values);
        String sql = rendered.getText();
        String flagSource = null;
        if (hasFlag && first instanceof WrapperArg.ValueArg va) {
            SqlValue fv = va.getValue();
            if (fv instanceof SqlValue.Literal fl) flagSource = fl.getUnquoted();
            else if (fv instanceof SqlValue.Placeholder ph) flagSource = ph.getSource();
        }
        boolean defaultEnabled = !"false".equals(flagSource);
        return new RawTemplate(hasFlag, flagSource, defaultEnabled, sql, rendered.getParams());
    }

    /** 解析 apply：原样 SQL 片段透传 + {i} 参数替换 + 布尔前缀 toggle。 */
    private Condition parseApply(WrapperCall call) {
        RawTemplate t = parseRawTemplate(call);
        if (t == null) return null;
        return new Condition.Raw(t.sql(), new ConditionToggle(
                "c" + (toggleSeq++),
                t.flagSource(),
                t.defaultEnabled(),
                SqlGenerator.renderConditionText(new Condition.Raw(t.sql(), null)),
                null,
                List.of()
        ), t.params());
    }

    /** 解析 applyFunc（MPJ 官方 API，1.4.13+）。 */
    private Condition parseApplyFunc(WrapperCall call) {
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment（模板含运行期段时静态段保留、运行期段写 `?`）
        SqlFragment template = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 0));
        if (template == null) return null;
        WrapperArg.FuncArg func = argAt(call.getArgs(), 1) instanceof WrapperArg.FuncArg fa ? fa : null;
        if (func == null) return null;
        String sql = template.getText();
        for (ColumnRef col : func.getColumns()) {
            ColumnRef withPrefix = columnPrefix != null ? WrapperConverterKt.withTableAlias(col, columnPrefix) : col;
            sql = sql.replaceFirst("%s", withPrefix.qualifiedName(dialect));
        }
        if (sql.contains("%s")) return null;
        // `{i}` 绑定参数替换 + 按最终文本顺序登记占位符来源
        SqlFragment rendered = WrapperConverterKt.renderSqlFragment(new SqlFragment(sql, template.getParams()), func.getValues());
        return new Condition.Raw(rendered.getText(), null, rendered.getParams());
    }

    /** 解析 exists / notExists。 */
    private Condition parseExists(WrapperCall call, boolean negated) {
        RawTemplate t = parseRawTemplate(call);
        if (t == null) return null;
        String sql = (negated ? "NOT EXISTS" : "EXISTS") + " (" + t.sql() + ")";
        ConditionToggle toggle = null;
        if (t.hasFlag()) {
            toggle = new ConditionToggle(
                    "c" + (toggleSeq++),
                    t.flagSource(),
                    t.defaultEnabled(),
                    SqlGenerator.renderConditionText(new Condition.Raw(sql, null)),
                    null,
                    List.of()
            );
        }
        return new Condition.Raw(sql, toggle, t.params());
    }

    /** 取调用中所有列实参（带主表别名前缀）。 */
    private List<ColumnRef> columnArgs(WrapperCall call) {
        List<ColumnRef> result = new ArrayList<>();
        for (WrapperArg arg : call.getArgs()) {
            ColumnRef col = argAsColumn(arg);
            if (col != null) result.add(col);
        }
        return result;
    }

    /**
     * SELECT 列表实参（T-UpdateSetSqlConcat）：字符串实参按<b>片段</b>解析——
     * {@code select("amount * " + x + " AS v")} 的运行期段渲染成 {@code ?} 并带来源，由生成器在列列表渲染点按序登记。
     *
     * <p>与 {@link #columnArgs} 的区别只在字符串实参：条件/排序/分组是<b>标识符</b>位置（拼运行期值会产出非法标识符，
     * 保持 {@code Literal} 口径），SELECT 列表才是「原样拼进语句的 SQL 表达式」位置。
     */
    private List<ColumnRef> selectColumnArgs(WrapperCall call) {
        List<ColumnRef> result = new ArrayList<>();
        for (WrapperArg arg : call.getArgs()) {
            ColumnRef col = selectArgAsColumn(arg);
            if (col != null) result.add(col);
        }
        return result;
    }

    /**
     * SELECT 列表单个实参 → 列/片段；selectColumnArgs 与 D304 的「首参是否合法列」判据共用，
     * 避免两处各写一份（首参判据漂移就等于漏报或误报）。
     */
    private ColumnRef selectArgAsColumn(WrapperArg arg) {
        if (arg instanceof WrapperArg.ColumnArg || arg instanceof WrapperArg.AliasArg) {
            return argAsColumn(arg);
        }
        if (arg instanceof WrapperArg.ValueArg) {
            SqlFragment frag = WrapperConverterKt.asSqlFragment(arg);
            if (frag != null) {
                return new ColumnRef(null, frag.getText(), null, null, null, null, null, frag.getParams());
            }
            return null;
        }
        return argAsColumn(arg);
    }

    /**
     * 按谓词白/黑名单过滤实体列（静态近似，selectFilter / select(Class, Predicate)）。
     *
     * @param predicate 谓词（白名单 include / 黑名单 exclude）
     * @return 过滤后的列（带主表别名前缀）
     */
    private List<ColumnRef> selectColumnsByPredicate(WrapperArg.PredicateArg predicate, TableInfo entity) {
        // D298：列集取首参 Class 的实体表（官方 ColumnCache.getListField(entityClass) /
        // chooseSelect(entityClass) 都是按传入类取列）；此前用主表列，selectFilter(Address.class, …)
        // 会按主表的列过滤。列前缀用 columnPrefix（= wrapper 自身别名，官方 Query.java:70-76 同口径）。
        // 传入类是已 join 的关联表时官方用该 join 的别名，本层拿不到（已知残差）。
        List<String> allColumns = entity.getAllColumnNames();
        // T-Perf-23：List.contains O(n^2) -> Set O(n)（列数多时显著）
        Set<String> includeSet = new HashSet<>(predicate.getInclude());
        Set<String> excludeSet = new HashSet<>(predicate.getExclude());
        List<String> selected;
        if (!includeSet.isEmpty()) {
            selected = new ArrayList<>();
            for (String c : allColumns) {
                if (includeSet.contains(c)) selected.add(c);
            }
        } else {
            selected = new ArrayList<>();
            for (String c : allColumns) {
                if (!excludeSet.contains(c)) selected.add(c);
            }
        }
        List<ColumnRef> result = new ArrayList<>();
        for (String col : selected) {
            ColumnRef ref = new ColumnRef(null, col, null, null, null, null, null);
            result.add(columnPrefix != null ? WrapperConverterKt.withTableAlias(ref, columnPrefix) : ref);
        }
        return result;
    }

    /** 实参转列：Lambda 列补主表别名前缀；字符串列名原样。 */
    private ColumnRef argAsColumn(WrapperArg arg) {
        if (arg instanceof WrapperArg.ColumnArg ca) {
            return columnPrefix != null ? WrapperConverterKt.withTableAlias(ca.getColumn(), columnPrefix) : ca.getColumn();
        }
        if (arg instanceof WrapperArg.ValueArg va) {
            SqlValue value = va.getValue();
            if (value instanceof SqlValue.Literal lit) {
                return new ColumnRef(null, lit.getUnquoted(), null, null, null, null, null);
            }
        }
        return null;
    }

    /** 实参转值。 */
    private SqlValue argAsValue(WrapperArg arg) {
        return WrapperConverterKt.asValue(arg);
    }

    /** 安全取列表元素（越界返回 null）。 */
    private static WrapperArg argAt(List<WrapperArg> args, int i) {
        return (i >= 0 && i < args.size()) ? args.get(i) : null;
    }

    /** Long 解析（失败返回 null）。 */
    private static Long parseLongOrNull(String s) {
        if (s == null) return null;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 单元素/空列表归一化。 */
    private static List<String> listOfNotNull(String s) {
        return s != null ? List.of(s) : List.of();
    }

    /**
     * apply / exists 共用的解析模板。
     *
     * @param hasFlag       是否含布尔条件前缀
     * @param flagSource    布尔条件实参源码文本（tooltip）
     * @param defaultEnabled 默认勾选态
     * @param sql           替换后的 SQL 片段
     * @param params        片段中占位符 {@code ?} 的来源（T-UpdateSetSqlConcat）：渲染时按序登记进参数表
     */
    private record RawTemplate(boolean hasFlag, String flagSource, boolean defaultEnabled, String sql,
                               List<String> params) {
    }
}
