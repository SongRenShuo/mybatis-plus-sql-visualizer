package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.Connector;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.LikePosition;
import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.OrderByItem;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SetClause;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.psi.ArgResolver;
import cn.song.mybatisplus.visualizer.psi.ExpressionEvaluator;
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver;
import cn.song.mybatisplus.visualizer.sql.GeneratedSql;
import cn.song.mybatisplus.visualizer.sql.ParamHint;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import cn.song.mybatisplus.visualizer.util.NamingStrategy;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiNewExpression;
import com.intellij.psi.PsiParenthesizedExpression;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.search.searches.ReferencesSearch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Querydsl 转换器（QD，M44 其他 ORM 第一批，矩阵 §3）。
 *
 * <p>`JPAQueryFactory` receiver（`private JPAQueryFactory queryFactory = new JPAQueryFactory(em);`）链 +
 * **表达式树 walker**——where 实参是 Operation mixin 表达式树而非平铺链（javap querydsl-jpa 5.1.0 /
 * querydsl-core 5.1.1 实证）：</p>
 *
 * <pre>
 * queryFactory.selectFrom(QUser.user)
 *     .where(QUser.user.status.eq(1), user.name.contains("x"))
 *     .orderBy(QUser.user.id.desc())
 *     .limit(10).offset(5)
 *     .fetchOne()
 * </pre>
 *
 * <h2>表达式树解析</h2>
 * <ul>
 *  <li>根：Q 类静态字段（`QUser.user`）或 Q 类型变量（`QUser user = QUser.user;`）——
 *      Q 类 superType（EntityPathBase/BeanPath）泛型参数拿实体类 → [JpaEntityResolver] 出 TableInfo；</li>
 *  <li>receiver 链末段属性名（`status`）→ 实体列名（按 @Table/@Column 注解映射，缺省 snake 兜底）；</li>
 *  <li>op（javap SimpleExpression/ComparableExpression/StringExpression/BooleanExpression）：
 *      eq/ne/gt/goe/lt/loe → Simple；in/notIn → In；isNull/isNotNull → Unary；
 *      like/notLike → Like；contains/startsWith/endsWith → Like（% 位置映射）；
 *      between/notBetween → Between；isTrue/isFalse → = TRUE/FALSE；</li>
 *  <li>and/or/not → Group（嵌套表达式递归 [parsePredicate]，谓词变量有界追踪，深度 ≤ 5）；</li>
 *  <li>BooleanBuilder 动态累积（`b.and(p1).or(p2)`）→ ReferencesSearch 收集 and/or 链；</li>
 *  <li>Expressions.*Template 等未支持形态 → 该谓词跳过（不出错误 SQL）。</li>
 * </ul>
 *
 * <h2>链面</h2>
 * <ul>
 *  <li>selectFrom(Q 根)/select(...)/from(...)；orderBy(path.desc())；limit/offset → 分页；</li>
 *  <li>写路径：update(根).set(path, 值).where(...).execute() / delete(根).where(...).execute() /
 *      insert(根).columns(paths).values(vals).execute()；</li>
 *  <li>终结点 fetch/fetchOne/fetchFirst/execute（fetchCount/fetchResults 已弃用，忽略）。</li>
 * </ul>
 *
 * <h2>预览口径</h2>
 * <p>Q 类只携带 Java 属性名，列名 = 实体 JPA 注解映射（复用 [JpaEntityResolver]）——
 * 预览注释恒标注「按实体注解映射的近似 SQL」。</p>
 *
 * <h2>边界（MVP）</h2>
 * <p>join 基础形态暂不建模（出现 join 段降级注释）；JPAExpressions 子查询、Expressions.*Template、
 * CaseBuilder、PathBuilder 动态路径（get(String)）、GroupBy 投影暂不建模。</p>
 */
public final class QuerydslConverter {

    /** 单例（Kotlin object 转换）。 */
    public static final QuerydslConverter INSTANCE = new QuerydslConverter();

    // ------------------------------------------------------------------
    // 结果模型
    // ------------------------------------------------------------------

    /**
     * Querydsl 预览结果。
     *
     * @param methodName   entry 方法名
     * @param statement    语句模型（insert 路径为 null——语句手工拼接）
     * @param sql          生成的 SQL（含尾部注释）
     * @param paramSources 未解析参数来源
     * @param paramHints   与 paramSources 并行的回填提示
     * @param tableName    表名
     * @param columns      实体全列名
     * @param warning      警示文本（全表删除等）；null 表示无
     */
    public static final class QdPreview {
        private final String methodName;
        private final SqlStatement statement;
        private final String sql;
        private final List<String> paramSources;
        private final List<ParamHint> paramHints;
        private final String tableName;
        private final List<String> columns;
        private final String warning;

        public QdPreview(String methodName, SqlStatement statement, String sql, List<String> paramSources,
                         List<ParamHint> paramHints, String tableName, List<String> columns, String warning) {
            this.methodName = methodName;
            this.statement = statement;
            this.sql = sql;
            this.paramSources = paramSources;
            this.paramHints = paramHints;
            this.tableName = tableName;
            this.columns = columns;
            this.warning = warning;
        }

        /** 便捷构造：默认参数（paramSources/paramHints 空、tableName 空串、columns 空、warning null）。 */
        public QdPreview(String methodName, SqlStatement statement, String sql) {
            this(methodName, statement, sql, List.of(), List.of(), "", List.of(), null);
        }

        public String getMethodName() {
            return methodName;
        }

        public SqlStatement getStatement() {
            return statement;
        }

        public String getSql() {
            return sql;
        }

        public List<String> getParamSources() {
            return paramSources;
        }

        public List<ParamHint> getParamHints() {
            return paramHints;
        }

        public String getTableName() {
            return tableName;
        }

        public List<String> getColumns() {
            return columns;
        }

        public String getWarning() {
            return warning;
        }
    }

    // ------------------------------------------------------------------
    // 名单
    // ------------------------------------------------------------------

    /** JPAQueryFactory entry 方法（javap JPAQueryFactory：10 方法）。 */
    private static final Set<String> ENTRY_METHODS = Set.of(
            "select", "selectDistinct", "selectOne", "selectZero", "selectFrom", "from", "query",
            "update", "delete", "insert");

    /** 比较 op → SQL 操作符（javap SimpleExpression/ComparableExpression）。 */
    private static final Map<String, String> COMPARE_OPS = new LinkedHashMap<>();

    /** 集合 / 一元 / LIKE / BETWEEN op（javap SimpleExpression/StringExpression）。 */
    private static final Set<String> IN_OPS = Set.of("in", "notIn");
    private static final Map<String, String> UNARY_OPS = new LinkedHashMap<>();

    /** LIKE op → (position, negated)（contains→%v%、startsWith→v%、endsWith→%v）。 */
    private static final Map<String, LikeOp> LIKE_OPS = new LinkedHashMap<>();

    private static final Set<String> BETWEEN_OPS = Set.of("between", "notBetween");
    private static final Set<String> BOOLEAN_OPS = Set.of("isTrue", "isFalse");

    /** 逻辑组合 op（BooleanExpression/BooleanBuilder）。 */
    private static final Set<String> GROUP_OPS = Set.of("and", "or", "not");

    /** join 段方法（降级注释用；无 fullJoin——JPQL 限制）。 */
    private static final Set<String> JOIN_METHODS = Set.of("join", "innerJoin", "leftJoin", "rightJoin", "fetchJoin");

    /** 终结点（fetchCount/fetchResults 已弃用，忽略）。 */
    private static final Set<String> TERMINALS = Set.of("fetch", "fetchOne", "fetchFirst", "iterate", "stream", "execute");

    /** 谓词变量 / BooleanBuilder 追踪深度守卫。 */
    private static final int MAX_TRACE_DEPTH = 5;

    private static final int MAX_CHAIN_DEPTH = 32;

    /** 留痕摘要里单个实参的字符上限（超长表达式截断，避免挤爆面板红字）。 */
    static final int MAX_TRACE_ARG_LENGTH = 60;

    /** D295：拒绝产出文案里的家族名（让用户知道是哪条链没解析出来）。 */
    private static final String FAMILY_LABEL = "Querydsl";

    /** Q 路径类型后缀（javap EntityPathBase 系：StringPath/NumberPath/...）。 */
    private static final String PATH_TYPE_SUFFIX = "Path";

    /** Q 类基类简名（canonical 去泛参/包名后的匹配名单）。 */
    private static final Set<String> Q_BASE_SIMPLE_NAMES =
            Set.of("EntityPathBase", "BeanPath", "EntityPathBase<", "BeanPath<");

    static {
        COMPARE_OPS.put("eq", "=");
        COMPARE_OPS.put("ne", "!=");
        COMPARE_OPS.put("gt", ">");
        COMPARE_OPS.put("goe", ">=");
        COMPARE_OPS.put("lt", "<");
        COMPARE_OPS.put("loe", "<=");
        UNARY_OPS.put("isNull", "IS NULL");
        UNARY_OPS.put("isNotNull", "IS NOT NULL");
        LIKE_OPS.put("like", new LikeOp(LikePosition.NONE, false));
        LIKE_OPS.put("notLike", new LikeOp(LikePosition.NONE, true));
        LIKE_OPS.put("likeIgnoreCase", new LikeOp(LikePosition.NONE, false));
        LIKE_OPS.put("contains", new LikeOp(LikePosition.ANYWHERE, false));
        LIKE_OPS.put("containsIgnoreCase", new LikeOp(LikePosition.ANYWHERE, false));
        LIKE_OPS.put("startsWith", new LikeOp(LikePosition.RIGHT, false));
        LIKE_OPS.put("startsWithIgnoreCase", new LikeOp(LikePosition.RIGHT, false));
        LIKE_OPS.put("endsWith", new LikeOp(LikePosition.LEFT, false));
        LIKE_OPS.put("endsWithIgnoreCase", new LikeOp(LikePosition.LEFT, false));
    }

    private QuerydslConverter() {
    }

    // ------------------------------------------------------------------
    // 识别与入口
    // ------------------------------------------------------------------

    /** 调用是否为 Querydsl 链头（entry 方法名 + receiver 类型启发）。 */
    public static boolean isQuerydslCall(PsiMethodCallExpression call) {
        try {
            String methodName = call.getMethodExpression().getReferenceName();
            if (methodName == null || !ENTRY_METHODS.contains(methodName)) {
                return false;
            }
            return receiverIsFactory(call);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** receiver 是否为 JPAQueryFactory（变量声明类型 / 表达式类型；负例守卫：普通 receiver 不识别）。 */
    private static boolean receiverIsFactory(PsiMethodCallExpression call) {
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier == null) {
            return false;
        }
        if (qualifier instanceof PsiReferenceExpression reference
                && reference.resolve() instanceof PsiVariable variable
                && variable.getType() instanceof PsiClassType variableType
                && "JPAQueryFactory".equals(variableType.getClassName())) {
            return true;
        }
        return qualifier.getType() instanceof PsiClassType qualifierType
                && "JPAQueryFactory".equals(qualifierType.getClassName());
    }

    /**
     * 转换 Querydsl 链（链上任意位置调用均可，自动回溯 entry）。
     * 非 Querydsl 链 / 实体不可解析 → null（交回既有管道）。
     */
    public static QdPreview convert(PsiMethodCallExpression call) {
        return convert(call, true);
    }

    public static QdPreview convert(PsiMethodCallExpression call, boolean resolveVariables) {
        try {
            return convertInternal(call, resolveVariables);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static QdPreview convertInternal(PsiMethodCallExpression call, boolean resolveVariables) {
        PsiMethodCallExpression entry = findEntryCall(call, MAX_CHAIN_DEPTH);
        if (entry == null) {
            return null;
        }
        String entryName = entry.getMethodExpression().getReferenceName();
        if (entryName == null) {
            return null;
        }
        List<PsiMethodCallExpression> segments = collectSegments(entry);

        QdCtx ctx = new QdCtx(resolveVariables);
        for (int index = 1; index < segments.size(); index++) {
            PsiMethodCallExpression segment = segments.get(index);
            String name = segment.getMethodExpression().getReferenceName();
            if (name == null) {
                continue;
            }
            switch (name) {
                case "where" -> {
                    for (PsiExpression arg : segment.getArgumentList().getExpressions()) {
                        Condition condition = parsePredicate(arg, ctx, 0);
                        if (condition != null) {
                            ctx.conditions.add(condition);
                        }
                    }
                }
                case "orderBy" -> ctx.addOrderBy(parseOrderBy(segment, ctx));
                case "limit" -> {
                    PsiExpression[] args = segment.getArgumentList().getExpressions();
                    ctx.limit = args.length > 0 ? new LimitClause(null, ExpressionEvaluator.evaluate(args[0])) : null;
                }
                case "offset" -> {
                    PsiExpression[] args = segment.getArgumentList().getExpressions();
                    ctx.offset = args.length > 0 ? ExpressionEvaluator.evaluate(args[0]) : null;
                }
                case "set" -> parseSet(segment, ctx);
                case "columns" -> {
                    ctx.columnsSegmentSeen = true;
                    ctx.insertColumnSlots = parsePathColumns(segment, ctx);
                }
                case "values" -> {
                    List<SqlValue> values = new ArrayList<>();
                    for (PsiExpression arg : segment.getArgumentList().getExpressions()) {
                        values.add(ExpressionEvaluator.evaluate(arg));
                    }
                    ctx.insertValues = values;
                }
                default -> {
                    if (JOIN_METHODS.contains(name)) {
                        ctx.joinSegmentSeen = true;
                    }
                    // D301 Q7：GROUP BY / HAVING 此前整段丢弃（`-> Unit`）——聚合行形状会反转
                    // （按 X 分组变成全表聚合），且零提示。restrict 继续静默：它对 SQL 无副作用。
                    if ("groupBy".equals(name)) {
                        parseGroupBy(segment, ctx);
                    } else if ("having".equals(name)) {
                        parseHaving(segment, ctx);
                    }
                    // restrict 与其余段：MVP 边界，忽略
                }
            }
        }

        // entry 实参：selectFrom(QUser.user)/update(根)/delete(根)/insert(根) 的根路径；
        // select(...) 的投影列
        if ("select".equals(entryName) || "selectDistinct".equals(entryName)) {
            for (PsiExpression arg : entry.getArgumentList().getExpressions()) {
                QdPath path = resolvePath(arg, ctx, 0);
                if (path == null) {
                    // D306b：此前 `resolvePath(...)?.let{}` 把失败项静默跳过——`selectColumns` 空时
                    // `SqlGenerator` 无条件回退「全部列」，投影语义被静默替换成 SELECT *。
                    // 走与 orderBy/groupBy 同一留痕池（`select` 属结构族，不触发零条件闸门）。
                    ctx.traceUnparsed(entryName, arg);
                    continue;
                }
                ctx.selectColumns.add(ctx.columnRefOf(path));
            }
        }
        QdPath rootPath = null;
        PsiExpression[] entryArgs = entry.getArgumentList().getExpressions();
        if (entryArgs.length > 0) {
            rootPath = resolveRootPath(entryArgs[0], ctx, 0);
        }
        PsiClass entityClass;
        if (rootPath != null) {
            entityClass = rootPath.entityClass;
        } else {
            // select(QUser.user.id, ...) 形态：从首个投影路径反查实体
            entityClass = null;
            for (PsiExpression arg : entryArgs) {
                QdPath path = resolvePath(arg, ctx, 0);
                if (path != null) {
                    entityClass = path.entityClass;
                    break;
                }
            }
        }
        if (entityClass == null) {
            return null;
        }
        TableInfo table = ctx.tableOf(entityClass);

        List<String> notes = new ArrayList<>();
        notes.add("Querydsl：Q 类仅携带 Java 属性名，列名按实体注解映射的近似 SQL");
        if (ctx.joinSegmentSeen) {
            notes.add("join(...)：基础 join 形态本版本暂不建模，预览不含 JOIN 子句");
        }
        SqlStatement statement;
        String sql;
        List<String> params;
        List<ParamHint> hints;
        switch (entryName) {
            case "update" -> {
                // 普查批：update 无 where → notes + 警示（对齐同函数 delete 分支既有形态）
                if (ctx.conditions.isEmpty()) {
                    notes.add("无 WHERE 条件：update(根).execute() 将更新全表（运行时 Querydsl update 无条件即全改）");
                }
                statement = new UpdateStatement(table, ctx.sets, ctx.conditions, null, null, List.of(),
                        List.copyOf(ctx.unparsedSets), List.of(), List.copyOf(ctx.unknownMethods), null);
                GeneratedSql generated = SqlGenerator.generateWithParams(statement);
                sql = generated.getSql();
                params = generated.getUnresolvedParams();
                hints = generated.getParamHints();
            }
            case "delete" -> {
                if (ctx.conditions.isEmpty()) {
                    notes.add("无 WHERE 条件：delete(根).execute() 将删除全表（运行时 Querydsl delete 无条件即全删）");
                }
                statement = new DeleteStatement(table, ctx.conditions, List.of(), null, List.of(),
                        null, null, List.of(), List.copyOf(ctx.unknownMethods));
                GeneratedSql generated = SqlGenerator.generateWithParams(statement);
                sql = generated.getSql();
                params = generated.getUnresolvedParams();
                hints = generated.getParamHints();
            }
            case "insert" -> {
                // insert(根).columns(path...).values(v...)：列/值按位置对齐（D301 Q5：绝不压缩下标）。
                // 无 columns 段 → 实体全列（运行时 Querydsl insert 的默认语义）。
                List<InsertPair> pairs = new ArrayList<>();
                if (!ctx.columnsSegmentSeen) {
                    List<String> allColumns = table.getAllColumnNames();
                    for (int index = 0; index < allColumns.size(); index++) {
                        pairs.add(new InsertPair(new ColumnRef(allColumns.get(index)),
                                index < ctx.insertValues.size() ? ctx.insertValues.get(index) : null, index));
                    }
                } else {
                    // 列解析失败时**整对剔除**（列 + 它的值一起丢），而不是只丢列——
                    // 只丢列会让后续值整体前移，渲染出「语法合法、数据错位」的 INSERT。
                    for (int index = 0; index < ctx.insertColumnSlots.size(); index++) {
                        ColumnRef column = ctx.insertColumnSlots.get(index);
                        if (column != null) {
                            pairs.add(new InsertPair(column,
                                    index < ctx.insertValues.size() ? ctx.insertValues.get(index) : null, index));
                        }
                    }
                }
                List<String> colNames = new ArrayList<>();
                List<String> valueTexts = new ArrayList<>();
                for (InsertPair pair : pairs) {
                    colNames.add(pair.column().getColumnName());
                    valueTexts.add(pair.value() instanceof SqlValue.Literal literal ? literal.getRaw() : "?");
                }
                sql = "INSERT INTO " + table.getTableName() + " (" + String.join(", ", colNames)
                        + ")\nVALUES (" + String.join(", ", valueTexts) + ")";
                List<String> insertParams = new ArrayList<>();
                List<ParamHint> insertHints = new ArrayList<>();
                for (InsertPair pair : pairs) {
                    insertParams.add(pair.value() instanceof SqlValue.Placeholder placeholder
                            ? placeholder.getSource()
                            : "values[" + pair.valueIndex() + "]");
                    insertHints.add(new ParamHint(pair.value() == null || pair.value() instanceof SqlValue.Placeholder));
                }
                params = insertParams;
                hints = insertHints;
                statement = null;
            }
            default -> {
                LimitClause limit = null;
                if (ctx.limit != null) {
                    limit = new LimitClause(ctx.offset != null ? ctx.offset : ctx.limit.getCount(),
                            ctx.limit.getCount());
                }
                statement = new SelectStatement(table, ctx.selectColumns, null, List.of(), false,
                        ctx.conditions, ctx.groupBy, ctx.having, ctx.orderBy, limit,
                        null, null, null, List.of(), null, null, null, List.of(),
                        List.copyOf(ctx.unknownMethods));
                GeneratedSql generated = SqlGenerator.generateWithParams(statement);
                sql = generated.getSql();
                params = generated.getUnresolvedParams();
                hints = generated.getParamHints();
            }
        }
        // D295：零条件 + 有未识别条件段 → 拒绝产出（与 Wrapper 路径 REFUSE_CONDITIONLESS 同判据）。
        // 拒绝时**连 notes 一起丢**：`-- 无 WHERE 条件：…将更新全表` 这类附注断言的是「用户没写条件」，
        // 与本形态（写了但解析不了）互相打脸。
        if (UnknownMethodsWarning.shouldRefuseConditionless(statement)) {
            // master 数据类默认值口径：paramSources/paramHints 永不 null（否则 convertOtherOrm
            // 的 buildParamTable 在拒绝路径 NPE）——拒绝产出 SQL 时传空表。
            return new QdPreview(entryName, statement, "", List.of(), List.of(), table.getTableName(),
                    table.getAllColumnNames(),
                    UnknownMethodsWarning.conditionlessUnknownsRefusal(FAMILY_LABEL,
                            UnknownMethodsWarning.unknownMethodsOf(statement)));
        }
        StringBuilder finalSql = new StringBuilder(sql);
        for (String note : notes) {
            finalSql.append("\n-- ").append(note);
        }
        // D301 的 buildWarningText 管「无 statement 的链（INSERT）+ 写族无 WHERE」，
        // D295 的 mergedChainWarning 管「statement 上的 unknownMethods / unparsedSets」，两者互补。
        String warning = UnknownMethodsWarning.mergedChainWarning(statement,
                buildWarningText(entryName, ctx, statement));
        return new QdPreview(entryName, statement, finalSql.toString(), params, hints, table.getTableName(),
                table.getAllColumnNames(), warning);
    }

    /** INSERT 的一对「列 → 对应值」（valueIndex 保留原 values 下标，供参数来源描述）。 */
    private record InsertPair(ColumnRef column, SqlValue value, int valueIndex) {
    }

    /**
     * 面板警示文案。
     *
     * <p>SELECT / UPDATE / DELETE 的「未识别方法 / SET 失败」走 {@code SqlStatement} 字段，由
     * {@code ui.SqlPreviewService.buildWarning} 统一渲染（D295 起 `convertOtherOrm` 对三家 ORM 也调用它）
     * ——这里**不重复造一套措辞**（L117：判据与文案同源）。
     * INSERT 没有语句模型（`statement = null`），够不上那条通道，只能就地给一句。</p>
     */
    private static String buildWarningText(String entryName, QdCtx ctx, SqlStatement statement) {
        List<String> parts = new ArrayList<>();
        if ("delete".equals(entryName) && ctx.conditions.isEmpty()) {
            parts.add("⚠ 无 WHERE 条件，将删除全表数据！");
        } else if ("update".equals(entryName) && ctx.conditions.isEmpty()) {
            parts.add("⚠ 无 WHERE 条件，将更新全表数据！");
        }
        if (statement == null && !ctx.unknownMethods.isEmpty()) {
            parts.add("⚠ Querydsl：有 " + ctx.unknownMethods.size() + " 处语句成分无法静态解析，未出现在 SQL 中："
                    + String.join("、", ctx.unknownMethods.stream()
                    .map(name -> "`" + name + "`").toList()));
        }
        String joined = String.join("\n", parts);
        return joined.isBlank() ? null : joined;
    }

    // ------------------------------------------------------------------
    // 段解析
    // ------------------------------------------------------------------

    /** orderBy(QUser.user.id.desc(), ...) → ORDER BY。 */
    private static List<OrderByItem> parseOrderBy(PsiMethodCallExpression segment, QdCtx ctx) {
        List<OrderByItem> items = new ArrayList<>();
        for (PsiExpression arg : segment.getArgumentList().getExpressions()) {
            // D301 Q6：ORDER BY 变短会配合分页把行错位（第 2 页渲染成第 1 页的后续）——失败项必须留痕
            if (!(arg instanceof PsiMethodCallExpression call)) {
                ctx.traceUnparsed("orderBy", arg);
                continue;
            }
            String referenceName = call.getMethodExpression().getReferenceName();
            Boolean asc;
            if ("desc".equals(referenceName)) {
                asc = false;
            } else if ("asc".equals(referenceName)) {
                asc = true;
            } else {
                asc = null;
            }
            if (asc == null) {
                ctx.traceUnparsed("orderBy", arg);
                continue;
            }
            QdPath path = resolvePath(call.getMethodExpression().getQualifierExpression(), ctx, 0);
            if (path == null) {
                ctx.traceUnparsed("orderBy", arg);
                continue;
            }
            items.add(new OrderByItem(ctx.columnRefOf(path), asc));
        }
        return items;
    }

    /** groupBy(path...) → GROUP BY 列（D301 Q7：此前整段丢弃）。 */
    private static void parseGroupBy(PsiMethodCallExpression segment, QdCtx ctx) {
        for (PsiExpression arg : segment.getArgumentList().getExpressions()) {
            QdPath path = resolvePath(arg, ctx, 0);
            if (path == null) {
                ctx.traceUnparsed("groupBy", arg);
                continue;
            }
            ctx.groupBy.add(ctx.columnRefOf(path));
        }
    }

    /** having(谓词) → HAVING 条件（D301 Q7：此前整段丢弃）。 */
    private static void parseHaving(PsiMethodCallExpression segment, QdCtx ctx) {
        for (PsiExpression arg : segment.getArgumentList().getExpressions()) {
            int before = ctx.unknownMethods.size();
            Condition condition = parsePredicate(arg, ctx, 0);
            if (condition == null) {
                // 谓词叶子多半已留痕；只在什么都没记下时补一条 having 级别的
                if (ctx.unknownMethods.size() == before) {
                    ctx.traceUnparsed("having", arg);
                }
                continue;
            }
            // SelectStatement.having 是单条件模型；多个实参时按 AND 组折叠，不丢任何一个。
            ctx.having = ctx.having != null
                    ? new Condition.Group(Connector.AND, List.of(ctx.having, condition), null)
                    : condition;
        }
    }

    /** update 系 set(path, 值) → SET 子句。 */
    private static void parseSet(PsiMethodCallExpression segment, QdCtx ctx) {
        // D301 Q4：此前失败静默 return，而 sets 全空会让 SqlGenerator 的
        // `if (sets.isNotEmpty())` 整段不渲染 → 产出 `UPDATE t_user WHERE id = 1`（语法非法）零提示。
        // 走已存在的 unparsedSets 通道（buildWarning 已渲染它）。
        PsiExpression[] args = segment.getArgumentList().getExpressions();
        QdPath path = args.length > 0 ? resolvePath(args[0], ctx, 0) : null;
        SqlValue value = args.length > 1 ? ExpressionEvaluator.evaluate(args[1]) : null;
        if (path == null || value == null) {
            ctx.traceUnparsedSet(segment);
            return;
        }
        ctx.sets.add(new SetClause(ctx.columnRefOf(path), value));
    }

    /**
     * columns(path...) → INSERT 列槽（与实参**等长**）。
     *
     * <p>D301 Q5：**列解析失败时保留占位、绝不压缩下标**。原实现用 `mapNotNull` 直接滤掉失败列，
     * 于是 `columns(a, b, c)` 里只有 `b` 失败时列清单变成 `[a, c]`，而 values 仍按下标取——
     * `c` 拿到了 `b` 的值，产出**语法合法、数据错位**的 INSERT（比少列危险得多）。
     * 返回等长槽列表（失败位 null），由渲染点成对剔除列与对应值。</p>
     */
    private static List<ColumnRef> parsePathColumns(PsiMethodCallExpression segment, QdCtx ctx) {
        List<ColumnRef> slots = new ArrayList<>();
        for (PsiExpression arg : segment.getArgumentList().getExpressions()) {
            QdPath path = resolvePath(arg, ctx, 0);
            if (path == null) {
                ctx.traceUnparsed("columns", arg);
                slots.add(null);
            } else {
                slots.add(ctx.columnRefOf(path));
            }
        }
        return slots;
    }

    // ------------------------------------------------------------------
    // 表达式树 walker（谓词 → Condition）
    // ------------------------------------------------------------------

    /**
     * 谓词表达式 → Condition（递归）：
     * <ul>
     *  <li>谓词变量（`Predicate p = ...`）有界追踪初始化式；BooleanBuilder 变量收集 and/or 引用链；</li>
     *  <li>方法调用形态：op = 方法名，receiver = 属性路径，实参求值；</li>
     *  <li>and/or/not → Group 递归组合。</li>
     * </ul>
     *
     * <p>D301（Q1/Q2）：**每个失败点都留痕**。此前失败一律 `return null`，后果分两档：</p>
     * <ul>
     *  <li>`where(p1, p2, ...)` 变长实参里丢一条 = 少一个 AND（触发面很宽：receiver 是方法调用时
     *      `resolvePath` 进不了 `while` 循环 → null，`Expressions.*Template`、`eqAny/eqAll` 同样落空）；</li>
     *  <li>`a.and(不支持的谓词)` 退化成 `a` —— **把 AND 悄悄消掉**，SQL 看起来完全正常。</li>
     * </ul>
     *
     * <p>空集合 IN 早退（`values.isEmpty()`）**不留痕**：那是合法空语义，不是解析失败（计划册 §1.9.7）。</p>
     */
    private static Condition parsePredicate(PsiExpression expr, QdCtx ctx, int depth) {
        if (expr == null || depth > MAX_TRACE_DEPTH) {
            return null;
        }
        // 括号包裹（`where((a.or(b)))`）：剥开后按内层语义解析，不因 PSI 多包一层就整条丢弃
        if (expr instanceof PsiParenthesizedExpression parenthesized) {
            return parsePredicate(parenthesized.getExpression(), ctx, depth);
        }
        // 谓词变量追踪
        if (expr instanceof PsiReferenceExpression reference) {
            PsiElement resolved = reference.resolve();
            if (resolved instanceof PsiVariable variable) {
                // BooleanBuilder 必须先分流：它的初始化式是 `new BooleanBuilder(...)`（PsiNewExpression），
                // 走下面的初始式解析会落进「不是方法调用」分支留下假告警（空 builder 是合法形态）。
                if (isBooleanBuilderType(variable.getType())) {
                    return booleanBuilderCondition(variable, ctx, depth);
                }
                // 初始化式能解析出来 → 用它；初始化式自己失败时已在叶子处留痕，这里不重复记变量名
                int before = ctx.unknownMethods.size();
                PsiExpression init = variable.getInitializer();
                if (init != null) {
                    Condition fromInit = parsePredicate(init, ctx, depth + 1);
                    if (fromInit != null) {
                        return fromInit;
                    }
                }
                if (ctx.unknownMethods.size() == before) {
                    ctx.traceExpression(expr);
                }
                return null;
            }
            // 谓词变量（方法参数、跨方法 builder 等）静态不可还原 —— 条件消失，必须可见
            ctx.traceExpression(expr);
            return null;
        }
        if (!(expr instanceof PsiMethodCallExpression call)) {
            ctx.traceExpression(expr);
            return null;
        }
        String op = call.getMethodExpression().getReferenceName();
        if (op == null) {
            ctx.traceExpression(expr);
            return null;
        }
        PsiExpression receiver = call.getMethodExpression().getQualifierExpression();
        PsiExpression[] args = call.getArgumentList().getExpressions();
        if (GROUP_OPS.contains(op)) {
            Connector connector = "or".equals(op) ? Connector.OR : Connector.AND;
            if ("not".equals(op)) {
                int before = ctx.unknownMethods.size();
                Condition child = receiver != null ? parsePredicate(receiver, ctx, depth + 1) : null;
                if (child == null) {
                    // 子谓词已在叶子处留痕；只有「什么都没记下」时才补一条，避免同一事实说两遍
                    if (ctx.unknownMethods.size() == before) {
                        ctx.traceLabel(callLabel(call));
                    }
                    return null;
                }
                return new Condition.Group(Connector.AND, List.of(child), null, true);
            }
            int before = ctx.unknownMethods.size();
            Condition left = receiver != null ? parsePredicate(receiver, ctx, depth + 1) : null;
            Condition right = args.length > 0 ? parsePredicate(args[0], ctx, depth + 1) : null;
            if (left != null && right != null) {
                return new Condition.Group(connector, List.of(left, right), null);
            }
            // 单子收缩：能解析的那半原样出，丢掉的 AND 由失败侧留痕说明
            if (left != null) {
                return left;
            }
            if (right != null) {
                return right;
            }
            if (ctx.unknownMethods.size() == before) {
                ctx.traceLabel(callLabel(call));
            }
            return null;
        }
        if (COMPARE_OPS.containsKey(op)) {
            ColumnRef column = columnRefOrTrace(receiver, ctx, depth, call);
            if (column == null) {
                return null;
            }
            if (args.length == 0) {
                ctx.traceLabel(callLabel(call));
                return null;
            }
            SqlValue value = ExpressionEvaluator.evaluate(args[0]);
            return new Condition.Simple(column, COMPARE_OPS.get(op), value, null);
        }
        if (IN_OPS.contains(op)) {
            ColumnRef column = columnRefOrTrace(receiver, ctx, depth, call);
            if (column == null) {
                return null;
            }
            List<SqlValue> values = new ArrayList<>();
            for (PsiExpression arg : args) {
                values.add(ExpressionEvaluator.evaluate(arg));
            }
            // 空集合 IN 是合法空语义，不是解析失败——不留痕（计划册 §1.9.7）
            if (values.isEmpty()) {
                return null;
            }
            return new Condition.In(column, "notIn".equals(op), values, null);
        }
        if (UNARY_OPS.containsKey(op)) {
            ColumnRef column = columnRefOrTrace(receiver, ctx, depth, call);
            if (column == null) {
                return null;
            }
            return new Condition.Unary(column, UNARY_OPS.get(op), null);
        }
        if (LIKE_OPS.containsKey(op)) {
            ColumnRef column = columnRefOrTrace(receiver, ctx, depth, call);
            if (column == null) {
                return null;
            }
            LikeOp likeOp = LIKE_OPS.get(op);
            if (args.length == 0) {
                ctx.traceLabel(callLabel(call));
                return null;
            }
            SqlValue value = ExpressionEvaluator.evaluate(args[0]);
            return new Condition.Like(column, likeOp.negated, value, likeOp.position, null);
        }
        if (BETWEEN_OPS.contains(op)) {
            ColumnRef column = columnRefOrTrace(receiver, ctx, depth, call);
            if (column == null) {
                return null;
            }
            if (args.length == 0) {
                ctx.traceLabel(callLabel(call));
                return null;
            }
            SqlValue lo = ExpressionEvaluator.evaluate(args[0]);
            if (args.length < 2) {
                ctx.traceLabel(callLabel(call));
                return null;
            }
            SqlValue hi = ExpressionEvaluator.evaluate(args[1]);
            return new Condition.Between(column, "notBetween".equals(op), lo, hi, null);
        }
        if (BOOLEAN_OPS.contains(op)) {
            ColumnRef column = columnRefOrTrace(receiver, ctx, depth, call);
            if (column == null) {
                return null;
            }
            return new Condition.Simple(column, "=",
                    new SqlValue.Literal("isTrue".equals(op) ? "TRUE" : "FALSE"), null);
        }
        // 不在任何 op 名单里的方法（`Expressions.*Template` / `eqAny` / `eqAll` / case builder /
        // 自研扩展谓词）：条件整条消失且此前零提示 —— 这是 Q1 触发面最宽的一处。
        ctx.traceLabel(callLabel(call));
        return null;
    }

    /** 列引用解析 + 失败留痕（receiver 缺失/路径解析不出统一走 callLabel 摘要）。 */
    private static ColumnRef columnRefOrTrace(PsiExpression receiver, QdCtx ctx, int depth,
                                              PsiMethodCallExpression call) {
        if (receiver == null) {
            ctx.traceLabel(callLabel(call));
            return null;
        }
        QdPath path = resolvePath(receiver, ctx, depth);
        if (path == null) {
            ctx.traceLabel(callLabel(call));
            return null;
        }
        return ctx.columnRefOf(path);
    }

    /**
     * 谓词调用的可读摘要：`eq(Expressions.lower(QUser.user.name), "x")`。
     *
     * <p>receiver 是**方法调用**时把它作为首项带上（那正是 `resolvePath` 解析不了、条件丢失的形态，
     * 只写 `eq("x")` 用户对不上是哪一条）；receiver 是普通路径时列名已在 SQL 里可见，不重复。</p>
     */
    private static String callLabel(PsiMethodCallExpression call) {
        String op = call.getMethodExpression().getReferenceName();
        if (op == null) {
            return argLabel(call);
        }
        List<String> parts = new ArrayList<>();
        PsiExpression receiver = call.getMethodExpression().getQualifierExpression();
        if (receiver instanceof PsiMethodCallExpression receiverCall) {
            parts.add(argLabel(receiverCall));
        }
        for (PsiExpression arg : call.getArgumentList().getExpressions()) {
            parts.add(argLabel(arg));
        }
        return parts.isEmpty() ? op : op + "(" + String.join(", ", parts) + ")";
    }

    /** BooleanBuilder 变量 and/or 引用链收集（`b.and(p1).or(p2)`）→ AND 组（OR 内嵌组）；按源码顺序连接。 */
    private static Condition booleanBuilderCondition(PsiVariable variable, QdCtx ctx, int depth) {
        if (depth > MAX_TRACE_DEPTH) {
            return null;
        }
        // 初始谓词。两种 initializer 形态都要认（D306a）：
        //  - `new BooleanBuilder(pred)`      → initializer 是 PsiNewExpression（构造器实参）
        //  - `new BooleanBuilder().and(pred)` → initializer 是 PsiMethodCallExpression（链式首参）
        // 此前只认后者，`as? PsiMethodCallExpression` 对前者恒为 null → 初始谓词整条丢失；
        // 若变量此后没有 and/or 引用，conditions 空且零留痕 → 静默产出无 WHERE 的 SELECT。
        // `new BooleanBuilder()` 无参形态仍必须「零初始谓词」（合法空 builder，不得留痕）。
        PsiExpression initArg = null;
        if (variable.getInitializer() instanceof PsiNewExpression newInit) {
            PsiExpression[] newArgs = newInit.getArgumentList() != null
                    ? newInit.getArgumentList().getExpressions() : new PsiExpression[0];
            initArg = newArgs.length > 0 ? newArgs[0] : null;
        } else if (variable.getInitializer() instanceof PsiMethodCallExpression initCall) {
            PsiExpression[] initArgs = initCall.getArgumentList().getExpressions();
            initArg = initArgs.length > 0 ? initArgs[0] : null;
        }
        Condition initPredicate = null;
        if (initArg != null) {
            int before = ctx.unknownMethods.size();
            Condition parsed = parsePredicate(initArg, ctx, depth + 1);
            // 谓词叶子自己留过痕（未知 op / 变量）就不重复记；什么都没记下才补一条构造器级别的
            if (parsed == null && ctx.unknownMethods.size() == before) {
                ctx.traceUnparsed("BooleanBuilder", initArg);
            }
            initPredicate = parsed;
        }
        List<Condition> conditions = new ArrayList<>();
        if (initPredicate != null) {
            conditions.add(initPredicate);
        }
        boolean sawOr = false;
        List<RefEntry> refs = new ArrayList<>();
        for (PsiReference reference : ReferencesSearch.search(variable).findAll()) {
            if (!(reference.getElement() instanceof PsiReferenceExpression ref)) {
                continue;
            }
            // .and(pred) / .or(pred)：引用的父是 methodExpression → 调用
            PsiElement parent = ref.getParent();
            PsiElement grandParent = parent != null ? parent.getParent() : null;
            if (!(grandParent instanceof PsiMethodCallExpression call)) {
                continue;
            }
            String op = call.getMethodExpression().getReferenceName();
            if (!"and".equals(op) && !"or".equals(op)) {
                continue;
            }
            refs.add(new RefEntry(call.getTextRange().getStartOffset(), op, call));
        }
        refs.sort(Comparator.comparingInt((QuerydslConverter.RefEntry entry) -> entry.offset));
        for (RefEntry entry : refs) {
            // D301 Q3：单条失败此前是裸 `continue`——该条条件从 WHERE 里消失且零提示；
            // 全部失败时 WHERE 整段消失，比「少一条」更危险。
            int before = ctx.unknownMethods.size();
            PsiExpression[] entryArgs = entry.call.getArgumentList().getExpressions();
            Condition arg = entryArgs.length > 0 ? parsePredicate(entryArgs[0], ctx, depth + 1) : null;
            if (arg == null) {
                if (ctx.unknownMethods.size() == before) {
                    ctx.traceUnparsed(entry.op != null ? entry.op : "and", entry.call);
                }
                continue;
            }
            if ("or".equals(entry.op) && !conditions.isEmpty()) {
                sawOr = true;
                Condition prev = conditions.remove(conditions.size() - 1);
                conditions.add(new Condition.Group(Connector.OR, List.of(prev, arg), null));
            } else {
                conditions.add(arg);
            }
        }
        if (conditions.isEmpty()) {
            // 空 builder 是合法形态（`new BooleanBuilder()` 无 and/or 引用），不能报；
            // 但**有引用却一条都没还原出来**说明条件真的丢了，必须留痕（计划册 Q3 修法）。
            if (!refs.isEmpty()) {
                ctx.traceName(variable.getName() != null ? variable.getName() : "BooleanBuilder");
            }
            return null;
        }
        if (sawOr || conditions.size() == 1) {
            return conditions.get(0);
        }
        return new Condition.Group(Connector.AND, conditions, null);
    }

    private static boolean isBooleanBuilderType(PsiType type) {
        return type instanceof PsiClassType classType && "BooleanBuilder".equals(classType.getClassName());
    }

    // ------------------------------------------------------------------
    // Q 路径解析（根 → 实体；属性 → 列）
    // ------------------------------------------------------------------

    /**
     * 路径解析产物。
     *
     * @param entityClass 根 Q 类对应的实体类
     * @param property    receiver 链末段属性名（`QUser.user.status` → status）；根本身为 null
     * @param nestedDepth 属性段数（&gt;1 = 嵌套路径，末段近似 + 注释）
     */
    private static final class QdPath {
        final PsiClass entityClass;
        final String property;
        final int nestedDepth;

        QdPath(PsiClass entityClass, String property, int nestedDepth) {
            this.entityClass = entityClass;
            this.property = property;
            this.nestedDepth = nestedDepth;
        }
    }

    /** 表达式 → Q 路径（根 = Q 类静态字段 / Q 类型变量；属性段沿 qualifier 外扩收集）。 */
    private static QdPath resolvePath(PsiExpression expr, QdCtx ctx, int depth) {
        if (expr == null || depth > MAX_TRACE_DEPTH) {
            return null;
        }
        List<String> segments = new ArrayList<>();
        PsiElement current = expr;
        while (current instanceof PsiReferenceExpression reference) {
            PsiElement resolved = reference.resolve();
            if (resolved == null) {
                return null;
            }
            // 根形态 1：Q 类静态字段（`QUser.user`）——字段类型即 Q 类
            if (resolved instanceof PsiField field && isQClass(psiClassOfType(field.getType()))) {
                PsiClass qClass = psiClassOfType(field.getType());
                if (qClass == null) {
                    return null;
                }
                PsiClass entity = entityOfQClass(qClass);
                if (entity == null) {
                    return null;
                }
                return new QdPath(entity, segments.isEmpty() ? null : segments.get(segments.size() - 1),
                        segments.size());
            }
            // 根形态 2：Q 类型变量（`QUser user = QUser.user;`）
            if (resolved instanceof PsiVariable variable && isQClass(psiClassOfType(variable.getType()))) {
                PsiClass qClass = psiClassOfType(variable.getType());
                if (qClass == null) {
                    return null;
                }
                PsiClass entity = entityOfQClass(qClass);
                if (entity == null) {
                    return null;
                }
                return new QdPath(entity, segments.isEmpty() ? null : segments.get(segments.size() - 1),
                        segments.size());
            }
            // 属性段（Q 类实例字段：StringPath/NumberPath/...）
            String referenceName = reference.getReferenceName();
            if (referenceName == null) {
                return null;
            }
            segments.add(referenceName);
            current = reference.getQualifierExpression();
        }
        return null;
    }

    /** 根路径（selectFrom/update/delete/insert 实参）：忽略属性段，仅取实体。 */
    private static QdPath resolveRootPath(PsiExpression expr, QdCtx ctx, int depth) {
        QdPath path = resolvePath(expr, ctx, depth);
        return path != null ? new QdPath(path.entityClass, null, path.nestedDepth) : null;
    }

    /** PsiType → PsiClass（非类类型返回 null）。 */
    private static PsiClass psiClassOfType(PsiType type) {
        return type instanceof PsiClassType classType ? classType.resolve() : null;
    }

    /** 类是否为 Q 类（简名 Q 前缀 + EntityPathBase/BeanPath 系 superType）。 */
    private static boolean isQClass(PsiClass clazz) {
        if (clazz == null) {
            return false;
        }
        String name = clazz.getName();
        if (name == null || !name.startsWith("Q")) {
            return false;
        }
        for (PsiClassType superType : clazz.getSuperTypes()) {
            String canonical = superType.getCanonicalText();
            int genericStart = canonical.indexOf('<');
            String base = genericStart >= 0 ? canonical.substring(0, genericStart) : canonical;
            int lastDot = base.lastIndexOf('.');
            String simple = lastDot >= 0 ? base.substring(lastDot + 1) : base;
            if (Q_BASE_SIMPLE_NAMES.contains(simple)) {
                return true;
            }
            if (canonical.startsWith("com.querydsl.core.types.dsl.EntityPathBase")
                    || canonical.startsWith("com.querydsl.core.types.dsl.BeanPath")) {
                return true;
            }
        }
        return false;
    }

    /** Q 类 → 实体类（superType EntityPathBase/BeanPath 泛型第一参；测试环境 stub 按简名匹配）。 */
    private static PsiClass entityOfQClass(PsiClass qClass) {
        for (PsiClassType superType : qClass.getSuperTypes()) {
            String canonical = superType.getCanonicalText();
            int genericStart = canonical.indexOf('<');
            String base = genericStart >= 0 ? canonical.substring(0, genericStart) : canonical;
            int lastDot = base.lastIndexOf('.');
            String simple = lastDot >= 0 ? base.substring(lastDot + 1) : base;
            if ("EntityPathBase".equals(simple) || "BeanPath".equals(simple)
                    || canonical.startsWith("com.querydsl.core.types.dsl.EntityPathBase")
                    || canonical.startsWith("com.querydsl.core.types.dsl.BeanPath")) {
                PsiType[] parameters = superType.getParameters();
                if (parameters.length == 0 || !(parameters[0] instanceof PsiClassType paramType)) {
                    continue;
                }
                return paramType.resolve();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 链回溯与上下文
    // ------------------------------------------------------------------

    private static PsiMethodCallExpression findEntryCall(PsiMethodCallExpression from, int maxDepth) {
        PsiMethodCallExpression current = from;
        int depth = 0;
        while (depth++ < maxDepth) {
            if (isQuerydslCall(current)) {
                return current;
            }
            PsiExpression qualifier = current.getMethodExpression().getQualifierExpression();
            if (!(qualifier instanceof PsiMethodCallExpression qualifierCall)) {
                return null;
            }
            current = qualifierCall;
        }
        return null;
    }

    /**
     * entry → 链尾完整段列表（头=entry）。
     * 回溯处理调用层 + **引用层**（entry.parent 是外层调用的 methodExpression）两层延续——
     * 漏掉引用层则 segments 恒为 [entry]，where/orderBy/limit/set 全丢（表名来自 entry 实参不受影响）。
     */
    private static List<PsiMethodCallExpression> collectSegments(PsiMethodCallExpression entry) {
        PsiMethodCallExpression outermost = entry;
        PsiElement cursor = entry.getParent();
        while (cursor != null) {
            if (cursor instanceof PsiMethodCallExpression cursorCall
                    && cursorCall.getMethodExpression().getQualifierExpression() == outermost) {
                outermost = cursorCall;
                cursor = cursorCall.getParent();
            } else if (cursor instanceof PsiReferenceExpression cursorRef
                    && cursorRef.getQualifierExpression() == outermost) {
                if (!(cursorRef.getParent() instanceof PsiMethodCallExpression next)) {
                    break;
                }
                outermost = next;
                cursor = next.getParent();
            } else {
                break;
            }
        }
        // query() 中转形态：queryFactory.query().from(...) —— from 段成为 entry
        return ArgResolver.collectCallChain(outermost);
    }

    /** LIKE op 的 (position, negated) 二元组。 */
    private static final class LikeOp {
        final LikePosition position;
        final boolean negated;

        LikeOp(LikePosition position, boolean negated) {
            this.position = position;
            this.negated = negated;
        }
    }

    /** BooleanBuilder 引用链条目（按源码偏移排序）。 */
    private static final class RefEntry {
        final int offset;
        final String op;
        final PsiMethodCallExpression call;

        RefEntry(int offset, String op, PsiMethodCallExpression call) {
            this.offset = offset;
            this.op = op;
            this.call = call;
        }
    }

    /** 转换上下文（每次 convert 独立实例）。 */
    private static final class QdCtx {
        final boolean resolveVariables;
        final List<ColumnRef> selectColumns = new ArrayList<>();
        final List<Condition> conditions = new ArrayList<>();
        final List<OrderByItem> orderBy = new ArrayList<>();
        final List<SetClause> sets = new ArrayList<>();
        final List<ColumnRef> groupBy = new ArrayList<>();
        Condition having;
        /** INSERT 列槽：与 `columns(...)` 实参**等长**，失败位为 null（D301 Q5：绝不压缩下标）。 */
        List<ColumnRef> insertColumnSlots = new ArrayList<>();
        boolean columnsSegmentSeen;
        List<SqlValue> insertValues = new ArrayList<>();
        LimitClause limit;
        SqlValue offset;
        boolean joinSegmentSeen;

        /**
         * D301：解析失败时的留痕池（LinkedHashSet 保序去重）。
         *
         * <p>只收「命名认得、实参还原不出来」的项，**不收「不是我的链」**——后者由 `convert` 的
         * `runCatching{}.getOrNull()` 与根路径失败处的 `return null` 承担（那是探针语义，
         * 留痕会让所有 MP/MPJ/EasyQuery 链带假告警，见计划册 §1.9.1）。</p>
         */
        final LinkedHashSet<String> unknownMethods = new LinkedHashSet<>();

        /**
         * UPDATE 的 SET 失败项（`UpdateStatement.unparsedSets` 通道）。
         *
         * <p>与 unknownMethods 分开：这条通道的文案是「SET 片段无法解析，已省略」，
         * 比「链方法无法解析」更准确——`set(...)` 的方法名本身是认得的。</p>
         */
        final List<String> unparsedSets = new ArrayList<>();

        /** 实体类 → TableInfo 缓存（QD 预览口径：实体注解映射）。 */
        private final Map<PsiClass, TableInfo> tableCache = new HashMap<>();

        QdCtx(boolean resolveVariables) {
            this.resolveVariables = resolveVariables;
        }

        TableInfo tableOf(PsiClass entityClass) {
            return tableCache.computeIfAbsent(entityClass, key -> new JpaEntityResolver().resolve(key));
        }

        void addOrderBy(List<OrderByItem> items) {
            orderBy.addAll(items);
        }

        /** 丢一个语句成分并留痕（method 为所属段方法名，arg 原文进摘要）。 */
        void traceUnparsed(String method, PsiExpression arg) {
            unknownMethods.add(method + "(" + argLabel(arg) + ")");
        }

        /** 直接收录一条已拼好的留痕标签（谓词摘要本身已是 `op(args)` 形态，不二次包裹）。 */
        void traceLabel(String label) {
            unknownMethods.add(label);
        }

        /** 谓词整体无法还原（变量 / 未知表达式形态）：直接把原文作为名字。 */
        void traceExpression(PsiElement expr) {
            traceLabel(argLabel(expr));
        }

        /** 只剩一个名字可说时的留痕（如 builder 变量名）。 */
        void traceName(String name) {
            unknownMethods.add(name);
        }

        /** D295：按段名留痕（`where` 段零产出入口；与 traceName 同池，API 与另两家对齐）。 */
        void recordUnknown(String name) {
            traceName(name);
        }

        /** set(...) 失败：进 unparsedSets（专用文案通道）。 */
        void traceUnparsedSet(PsiMethodCallExpression call) {
            unparsedSets.add(callSummaryOf(call));
        }

        /** 路径 → 列引用：属性列名 = 实体注解映射（columnByField）或 snake 兜底；嵌套路径末段近似。 */
        ColumnRef columnRefOf(QdPath path) {
            String columnName;
            if (path.property == null) {
                String className = path.entityClass.getName();
                columnName = className != null ? NamingStrategy.INSTANCE.toSnakeCase(className) : "id";
            } else {
                ColumnInfo column = tableOf(path.entityClass).columnByField(path.property);
                columnName = column != null ? column.getColumnName()
                        : NamingStrategy.INSTANCE.toSnakeCase(path.property);
            }
            return new ColumnRef(columnName);
        }
    }

    /**
     * 实参短标签：取 PSI 原文、压平空白、按 MAX_TRACE_ARG_LENGTH 截断。
     *
     * <p>与 `WrapperConverter.callSummaryLabel` 同口径（名字带实参摘要）——但那条通道吃的是
     * `WrapperCall`（已解析模型），本转换器手上只有 PSI，故共用不了同一实现（L117 的
     * 「同源」约束在这里落在「形态与措辞一致」上，不是同一函数）。</p>
     */
    private static String argLabel(PsiElement arg) {
        String text = arg.getText().replaceAll("\\s+", " ").trim();
        // 极端长表达式（嵌套三元 / 多行构造）截断，避免把面板红字挤爆
        return text.length() <= MAX_TRACE_ARG_LENGTH ? text
                : text.substring(0, MAX_TRACE_ARG_LENGTH - 1) + "…";
    }

    /** `set(path, 值)` 的原文摘要（保序去重由调用侧负责）。 */
    private static String callSummaryOf(PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName() != null
                ? call.getMethodExpression().getReferenceName()
                : call.getMethodExpression().getText();
        List<String> argLabels = new ArrayList<>();
        for (PsiExpression arg : call.getArgumentList().getExpressions()) {
            argLabels.add(argLabel(arg));
        }
        return methodName + "(" + String.join(", ", argLabels) + ")";
    }
}
