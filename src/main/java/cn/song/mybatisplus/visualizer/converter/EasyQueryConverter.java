package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.BatchColumn;
import cn.song.mybatisplus.visualizer.model.BatchKind;
import cn.song.mybatisplus.visualizer.model.BatchModel;
import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.ConditionToggle;
import cn.song.mybatisplus.visualizer.model.Connector;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.JoinClause;
import cn.song.mybatisplus.visualizer.model.JoinType;
import cn.song.mybatisplus.visualizer.model.LikePosition;
import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.OrderByItem;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SetClause;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.psi.ArgResolver;
import cn.song.mybatisplus.visualizer.psi.EntityFieldCollector;
import cn.song.mybatisplus.visualizer.psi.ExpressionEvaluator;
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver;
import cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader;
import cn.song.mybatisplus.visualizer.sql.GeneratedSql;
import cn.song.mybatisplus.visualizer.sql.ParamHint;
import cn.song.mybatisplus.visualizer.sql.ParamQuote;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import cn.song.mybatisplus.visualizer.util.NamingStrategy;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionStatement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiLambdaExpression;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.util.PsiTreeUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Easy-Query proxy 风格转换器（EQ，M44 其他 ORM 第一批，矩阵 §4）。
 *
 * <p>官方主推 sql-api-proxy 的 APT 代理风格（javap sql-core/sql-api-proxy 3.2.15 实证）：
 * `easyEntityQuery.queryable(Topic.class).where(o -&gt; o.id().eq("123")).orderBy(o -&gt; o.createTime().desc())
 * .limit(1, 20).toList()`。where lambda 是 **void 注册式语句块**（多条 `o.col().op(args);` 分号分隔），
 * 按块内语句逐链收集（[parseConditionChain]），链形 = 列访问器（`o.id()` 无实参）+ 谓词方法。</p>
 *
 * <h2>条件映射（javap com.easy.query.core.proxy.predicate.* 实证）</h2>
 * <ul>
 *  <li>比较：eq/ne/gt/ge/lt/le（含 boolean 前缀重载 → ConditionToggle）；</li>
 *  <li>集合：in/notIn（Collection / 数组实参）；</li>
 *  <li>一元：isNull/isNotNull；字符串断言：isEmpty/isNotBlank（isNotEmpty/isBlank 同法近似）；</li>
 *  <li>模糊：like/notLike（%v%）、likeMatchLeft/likeMatchRight（%v / v%）；</li>
 *  <li>范围族：rangeClosed → BETWEEN；rangeOpen/rangeOpenClosed/rangeClosedOpen →
 *      开闭区间渲染为 AND 组（`col &gt; ? AND col &lt;= ?`，现有 Between 模型为闭区间，开区间语义在
 *      条件层组合表达）；</li>
 *  <li>or/and 闭包嵌套 → Group（与前一条件 OR/AND 连接）；布尔前缀 where(boolean, lambda) → 整组 toggle。</li>
 * </ul>
 *
 * <h2>链面</h2>
 * <ul>
 *  <li>orderBy lambda 块 → ORDER BY（`o.createTime().desc()` / 缺省 ASC）；</li>
 *  <li>limit(count) / limit(offset, count) → LIMIT/OFFSET；</li>
 *  <li>leftJoin/innerJoin/rightJoin(Class, (a,b) -&gt; a.uid().eq(b.id())) 双参 on lambda →
 *      JoinClause + ColumnComparison（首参=副表 proxy、次参=主表 proxy，主表别名 t / 副表 t1）；</li>
 *  <li>终结点 toList/firstOrNull/singleOrNull/count/any/toPageResult/toSQL（count → SELECT COUNT(*)）；</li>
 *  <li>写路径：insertable(entity/Class) → INSERT（BatchModel 模板）；updatable(...).setColumns(lambda)
 *      → UPDATE SET；deletable(...) → DELETE。</li>
 * </ul>
 *
 * <h2>边界（MVP，KDoc 文档化）</h2>
 * <ul>
 *  <li>core/String 风格（easyQueryClient.queryable + 字符串列名）与 sql-api4j 二期不做——
 *      本转换器只认 proxy 语句块 lambda；</li>
 *  <li>select(lambda) 投影、group/having、@Navigate 关联展开、JPAExpressions 式子查询暂不建模
 *      （优雅降级：忽略该段，SELECT 按实体全列呈现，不出错误 SQL）。</li>
 * </ul>
 *
 * <p>识别（[isEasyQueryCall]）：entry 方法名 queryable/insertable/updatable/deletable +
 * receiver 变量名（easyEntityQuery/easyQueryClient）或类型（EasyEntityQuery/EasyQueryClient）
 * 启发——普通类同名方法不识别（宁可无图标不可误亮）。</p>
 */
public final class EasyQueryConverter {

    /** 单例（Kotlin object 转换）。 */
    public static final EasyQueryConverter INSTANCE = new EasyQueryConverter();

    // ------------------------------------------------------------------
    // 结果模型
    // ------------------------------------------------------------------

    /**
     * Easy-Query 预览结果（与 SpecificationQueryConverter.SpecificationPreview 同构）。
     *
     * @param methodName   entry 方法名（queryable/insertable/updatable/deletable）
     * @param statement    语句模型（insert 路径为 null——BatchModel 承载）
     * @param sql          生成的 SQL（含尾部注释）
     * @param paramSources 未解析参数来源
     * @param paramHints   与 paramSources 并行的回填提示
     * @param tableName    表名
     * @param columns      实体全列名
     * @param warning      警示文本（全表删除等）；null 表示无
     * @param batchModel   批量列勾选模型（insertable 路径非 null）
     */
    public static final class EqPreview {
        private final String methodName;
        private final SqlStatement statement;
        private final String sql;
        private final List<String> paramSources;
        private final List<ParamHint> paramHints;
        private final String tableName;
        private final List<String> columns;
        private final String warning;
        private final BatchModel batchModel;

        public EqPreview(String methodName, SqlStatement statement, String sql, List<String> paramSources,
                         List<ParamHint> paramHints, String tableName, List<String> columns, String warning,
                         BatchModel batchModel) {
            this.methodName = methodName;
            this.statement = statement;
            this.sql = sql;
            this.paramSources = paramSources;
            this.paramHints = paramHints;
            this.tableName = tableName;
            this.columns = columns;
            this.warning = warning;
            this.batchModel = batchModel;
        }

        /** 便捷构造：默认参数（batchModel null）。 */
        public EqPreview(String methodName, SqlStatement statement, String sql, List<String> paramSources,
                         List<ParamHint> paramHints, String tableName, List<String> columns, String warning) {
            this(methodName, statement, sql, paramSources, paramHints, tableName, columns, warning, null);
        }

        /** 便捷构造：默认参数（paramSources/paramHints 空、tableName 空串、columns 空、warning/batchModel null）。 */
        public EqPreview(String methodName, SqlStatement statement, String sql) {
            this(methodName, statement, sql, List.of(), List.of(), "", List.of(), null, null);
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

        public BatchModel getBatchModel() {
            return batchModel;
        }
    }

    // ------------------------------------------------------------------
    // 名单
    // ------------------------------------------------------------------

    /** 链 entry 方法名（javap EasyQueryClient：queryable/insertable/updatable/deletable）。 */
    public static final Set<String> ENTRY_METHODS = Set.of("queryable", "insertable", "updatable", "deletable");

    /** receiver 变量名启发（官方文档示例名）。 */
    private static final Set<String> RECEIVER_VARIABLE_NAMES = Set.of("easyentityquery", "easyqueryclient");

    /** receiver 类型启发（EasyEntityQuery 在 easy-query-core artifact，测试环境按 stub 简名判定）。 */
    private static final Set<String> RECEIVER_TYPE_NAMES = Set.of("EasyEntityQuery", "EasyQueryClient");

    /** 比较 op → SQL 操作符（javap DSLValuePredicate：eq/ne/gt/ge/lt/le）。 */
    private static final Map<String, String> COMPARE_OPS = new LinkedHashMap<>();

    /** like 族 op → (position, negated)。 */
    private static final Map<String, LikeOp> LIKE_OPS = new LinkedHashMap<>();

    /** 一元 op → SQL 片段。 */
    private static final Map<String, String> UNARY_OPS = new LinkedHashMap<>();

    /** 集合 op（javap DSLValuesPredicate）。 */
    private static final Set<String> VALUES_OPS = Set.of("in", "notIn");

    /** 范围族 op（javap DSLRangePredicate / DSLRangeColumnFunctionPredicate）。 */
    private static final Set<String> RANGE_OPS = Set.of("rangeClosed", "rangeOpen", "rangeOpenClosed", "rangeClosedOpen");

    /** 谓词方法全集（列访问器 vs 谓词的区分依据）。 */
    private static final Set<String> OP_METHODS = new LinkedHashSet<>();

    /** 联表方法（javap Joinable1；on 双参 lambda）。 */
    private static final Map<String, JoinType> JOIN_METHODS = new LinkedHashMap<>();

    /** proxy 写路径 setColumns lambda 内的 set 方法（javap SQLColumnSet*）。 */
    private static final String SET_OP = "set";

    /** 查询链遍历深度守卫（异常 PSI 防御）。 */
    private static final int MAX_CHAIN_DEPTH = 32;

    /**
     * 链终结方法名（`toList` / `toSQL` / `execute` 等）——**不是**解析失败，落 `else` 时不得留痕。
     *
     * <p>只列已知终结点；未知名字（用户链上真有一条没建模的方法）照旧走 else 留痕，这是本类注释
     * 「优雅降级」口径的收紧：能降级、但要被看见。</p>
     */
    private static final Set<String> TERMINAL_METHODS = Set.of(
            "toList", "toListOrNull", "toUnorderedList", "toUnorderedListOrNull",
            "firstOrNull", "firstNotNullOrNull", "firstNotNull", "singleOrNull", "singleNotNull",
            "count", "any", "none", "all", "toPageResult", "toPageResultWith", "toPageGrouped",
            "toSQL", "toSQLList", "execute", "executeRows", "toMap", "toListPage");

    /** D295：拒绝产出文案里的家族名（让用户知道是哪条链没解析出来）。 */
    private static final String FAMILY_LABEL = "EasyQuery";

    static {
        COMPARE_OPS.put("eq", "=");
        COMPARE_OPS.put("ne", "!=");
        COMPARE_OPS.put("gt", ">");
        COMPARE_OPS.put("ge", ">=");
        COMPARE_OPS.put("lt", "<");
        COMPARE_OPS.put("le", "<=");
        LIKE_OPS.put("like", new LikeOp(LikePosition.ANYWHERE, false));
        LIKE_OPS.put("notLike", new LikeOp(LikePosition.ANYWHERE, true));
        LIKE_OPS.put("likeMatchLeft", new LikeOp(LikePosition.LEFT, false));
        LIKE_OPS.put("notLikeMatchLeft", new LikeOp(LikePosition.LEFT, true));
        LIKE_OPS.put("likeMatchRight", new LikeOp(LikePosition.RIGHT, false));
        LIKE_OPS.put("notLikeMatchRight", new LikeOp(LikePosition.RIGHT, true));
        LIKE_OPS.put("likeRaw", new LikeOp(LikePosition.ANYWHERE, false));
        LIKE_OPS.put("notLikeRaw", new LikeOp(LikePosition.ANYWHERE, true));
        LIKE_OPS.put("likeRawMatchLeft", new LikeOp(LikePosition.LEFT, false));
        LIKE_OPS.put("likeRawMatchRight", new LikeOp(LikePosition.RIGHT, false));
        UNARY_OPS.put("isNull", "IS NULL");
        UNARY_OPS.put("isNotNull", "IS NOT NULL");
        OP_METHODS.addAll(COMPARE_OPS.keySet());
        OP_METHODS.addAll(LIKE_OPS.keySet());
        OP_METHODS.addAll(UNARY_OPS.keySet());
        OP_METHODS.addAll(VALUES_OPS);
        OP_METHODS.addAll(RANGE_OPS);
        OP_METHODS.add("isEmpty");
        OP_METHODS.add("isNotEmpty");
        OP_METHODS.add("isBlank");
        OP_METHODS.add("isNotBlank");
        JOIN_METHODS.put("leftJoin", JoinType.LEFT);
        JOIN_METHODS.put("innerJoin", JoinType.INNER);
        JOIN_METHODS.put("rightJoin", JoinType.RIGHT);
    }

    private EasyQueryConverter() {
    }

    // ------------------------------------------------------------------
    // 识别（锚点 / preview 同源）
    // ------------------------------------------------------------------

    /**
     * 调用是否为 Easy-Query proxy 链（entry 方法名 + receiver 启发）。
     * 负例守卫：普通类同名方法（无 easyEntityQuery/easyQueryClient receiver）不识别。
     */
    public static boolean isEasyQueryCall(PsiMethodCallExpression call) {
        try {
            return isEntryCall(call);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isEntryCall(PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null || !ENTRY_METHODS.contains(methodName)) {
            return false;
        }
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier == null) {
            return false;
        }
        // 变量名启发（O(1) 文本）
        String qualifierText = qualifier instanceof PsiReferenceExpression reference
                ? reference.getReferenceName()
                : qualifier.getText();
        if (qualifierText != null && RECEIVER_VARIABLE_NAMES.contains(qualifierText.toLowerCase(Locale.ROOT))) {
            return true;
        }
        // 类型启发：qualifier 变量 resolve 声明类型 / 表达式类型
        PsiType receiverType;
        if (qualifier instanceof PsiReferenceExpression reference) {
            PsiType variableType = reference.resolve() instanceof PsiVariable variable ? variable.getType() : null;
            receiverType = variableType != null ? variableType : qualifier.getType();
        } else {
            receiverType = qualifier.getType();
        }
        String typeName = receiverType instanceof PsiClassType classType ? classType.getClassName() : null;
        return typeName != null && RECEIVER_TYPE_NAMES.contains(typeName);
    }

    /**
     * 转换 Easy-Query proxy 链。
     *
     * @param call             链上任意位置的方法调用（自动回溯 entry）
     * @param resolveVariables 变量求值开关
     * @return 预览结果；非 Easy-Query 链 / 实体不可解析时 null（交回既有管道）
     */
    public static EqPreview convert(PsiMethodCallExpression call) {
        return convert(call, true);
    }

    public static EqPreview convert(PsiMethodCallExpression call, boolean resolveVariables) {
        try {
            return convertInternal(call, resolveVariables);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static EqPreview convertInternal(PsiMethodCallExpression call, boolean resolveVariables) {
        PsiMethodCallExpression entry = findEntryCall(call, MAX_CHAIN_DEPTH);
        if (entry == null) {
            return null;
        }
        String methodName = entry.getMethodExpression().getReferenceName();
        if (methodName == null) {
            return null;
        }
        // 实体：queryable(Class)/insertable(entity)/updatable(...)/deletable(...) 首参
        PsiClass entityClass = resolveEntityArg(entry);
        if (entityClass == null) {
            return null;
        }
        TableInfo table = new JpaEntityResolver().resolve(entityClass);
        if (table.getEntityClassName().isBlank()) {
            return null;
        }

        ParseCtx ctx = new ParseCtx(table, entityClass, resolveVariables);
        List<PsiMethodCallExpression> segments = collectSegments(entry);
        String terminal = null;
        for (int index = 1; index < segments.size(); index++) {
            PsiMethodCallExpression segment = segments.get(index);
            String name = segment.getMethodExpression().getReferenceName();
            // 终结点之后不再是这条链的段：`...toList().size()` / `...firstOrNull().orElse(x)` 里的
            // `size`/`orElse` 是 Java 侧对结果的再加工，不是 Easy-Query 方法——继续按段解析会误报
            // 「未知方法」，`terminal` 也会取错（`count()` 的 COUNT(*) 分支因此收不到）。
            if (name != null && TERMINAL_METHODS.contains(name)) {
                terminal = name;
                break;
            }
            if (name == null) {
                continue;
            }
            if ("where".equals(name)) {
                int tracedBefore = ctx.unknownMethodsSnapshot().size();
                List<Condition> produced = parseWhereSegment(segment, ctx);
                // D295：`where` 段存在、一条条件都没产出、且解析过程**零留痕**——说明整段连注册链
                // 都没认出来（`where(o -> 谓词变量)`），必须补一条段级留痕，否则零条件闸门看不到
                // 「用户写了 WHERE」。已留痕时不重复记（逐条条件留痕比段名更精确）。
                if (produced.isEmpty() && ctx.unknownMethodsSnapshot().size() == tracedBefore
                        && isUnrecognizedWhereBody(ctx, segment)) {
                    ctx.recordUnknown(name);
                }
                ctx.addConditions(produced);
            } else if ("orderBy".equals(name)) {
                ctx.addOrderBy(parseOrderBySegment(segment, ctx));
            } else if ("limit".equals(name)) {
                ctx.limit = parseLimit(segment);
            } else if ("distinct".equals(name)) {
                ctx.distinct = true;
            } else if ("setColumns".equals(name)) {
                ctx.setColumnsSeen = true;
                int before = ctx.sets.size();
                ctx.addSets(parseSetColumns(segment, ctx));
                // E10：整段一条列都没产出（`setColumns(this::applySet)` / 空 lambda）→
                // 除 unparsedSets 的逐条留痕外，再把段名并进 unknownMethods，两条渲染路径都看得见。
                if (ctx.sets.size() == before) {
                    ctx.note(segment);
                }
            } else if (JOIN_METHODS.containsKey(name)) {
                // E7：副表/on lambda 解析失败时整张联表消失（含 ON 过滤 → 笛卡尔积），必须留痕
                JoinClause join = parseJoin(segment, ctx);
                if (join != null) {
                    ctx.joins.add(join);
                } else {
                    ctx.note(segment);
                }
            } else if ("whereObject".equals(name) || "select".equals(name) || "groupBy".equals(name)
                    || "having".equals(name) || "union".equals(name) || "toPage".equals(name)) {
                // E1：这些段各有自己的语义后果，显式列出而不是一律走 else——
                // 它们的留痕文案要能对上用户写的那个方法（「select 投影没建模」与「不认识的方法」不是同一件事）。
                //   whereObject(dto)：实体条件对象 → 整条 WHERE 消失，全表查询零提示；
                //   select(投影)：聚合/部分列投影被渲染成全列；
                //   groupBy/having/union/toPage：聚合行形状 / 结果集合并 / 分页语义整段缺失。
                ctx.note(segment);
            } else {
                ctx.note(segment);
            }
        }
        if (terminal == null && !segments.isEmpty()) {
            terminal = segments.get(segments.size() - 1).getMethodExpression().getReferenceName();
        }

        EqPreview preview;
        switch (methodName) {
            case "queryable":
                preview = selectPreview(entry, table, ctx, terminal);
                break;
            case "insertable":
                preview = insertPreview(entry, table, ctx);
                break;
            case "updatable":
                preview = updatePreview(entry, table, ctx);
                break;
            case "deletable":
                preview = deletePreview(entry, table, ctx);
                break;
            default:
                return null;
        }
        return withChainPlumbing(preview);
    }

    /**
     * D295：留痕水管 + 零条件守卫（三条非 Wrapper 链共用判据，见 {@code UnknownMethodsWarning}）。
     *
     * <p>修之前这条路只把家族自有 warning 原样搬给 {@code convertOtherOrm}，**从不调 {@code buildWarning}**——
     * 未识别方法名进不了面板，且「零条件 + 有未识别条件段」会静默产出全表 SQL。</p>
     *
     * <p>拒绝形态与 Wrapper 路径对齐：**SQL 置空 + 说明为什么不给**。这里刻意不给家族自有的
     * 「无 WHERE 条件，将更新/删除全表数据！」——那条文案断言的是「用户没写条件」，而本形态下
     * 用户**写了**条件、只是我们解析不了，两条文案互相打脸。</p>
     */
    private static EqPreview withChainPlumbing(EqPreview preview) {
        SqlStatement statement = preview.getStatement();
        if (UnknownMethodsWarning.shouldRefuseConditionless(statement)) {
            return new EqPreview(preview.getMethodName(), statement, "",
                    List.of(), List.of(), preview.getTableName(), preview.getColumns(),
                    UnknownMethodsWarning.conditionlessUnknownsRefusal(FAMILY_LABEL,
                            UnknownMethodsWarning.unknownMethodsOf(statement)),
                    preview.getBatchModel());
        }
        // master 用 data class copy() 只改 warning —— 其余字段（尤其 insertable 的 batchModel）必须全量保留。
        return new EqPreview(preview.getMethodName(), statement, preview.getSql(),
                preview.getParamSources(), preview.getParamHints(), preview.getTableName(),
                preview.getColumns(), UnknownMethodsWarning.mergedChainWarning(statement, preview.getWarning()),
                preview.getBatchModel());
    }

    // ------------------------------------------------------------------
    // 查询（queryable）
    // ------------------------------------------------------------------

    private static EqPreview selectPreview(PsiMethodCallExpression entry, TableInfo table, ParseCtx ctx,
                                           String terminal) {
        boolean hasJoins = !ctx.joins.isEmpty();
        String mainAlias = hasJoins ? "t" : null;
        ctx.applyMainAlias(mainAlias);
        List<Condition> conditions = ctx.conditions;
        SqlStatement statement;
        if ("count".equals(terminal)) {
            statement = new SelectStatement(table,
                    List.of(new ColumnRef(null, "*", null, "COUNT")),
                    mainAlias, ctx.joins, ctx.distinct, conditions, List.of(), null, ctx.orderBy, ctx.limit,
                    null, null, null, List.of(), null, null, null, null, ctx.unknownMethodsSnapshot());
        } else {
            statement = new SelectStatement(table, List.of(), mainAlias, ctx.joins, ctx.distinct, conditions,
                    List.of(), null, ctx.orderBy, ctx.limit, null, null, null, List.of(), null, null,
                    null, null, ctx.unknownMethodsSnapshot());
        }
        List<String> notes = new ArrayList<>();
        if ("toSQL".equals(terminal)) {
            notes.add("toSQL()：仅生成 SQL 不执行");
        }
        if (terminal != null && Set.of("firstOrNull", "singleOrNull", "any").contains(terminal)) {
            notes.add(terminal + "()：取单条语义（预览不追加 LIMIT 1，运行时按实现）");
        }
        if ("toPageResult".equals(terminal)) {
            notes.add("toPageResult()：分页查询（LIMIT/OFFSET 以链上 limit 段为准）");
        }
        GeneratedSql generated = SqlGenerator.generateWithParams(statement);
        return previewOf(entry, statement, generated, notes, table, ctx, null);
    }

    // ------------------------------------------------------------------
    // 写路径（insertable / updatable / deletable）
    // ------------------------------------------------------------------

    private static EqPreview insertPreview(PsiMethodCallExpression entry, TableInfo table, ParseCtx ctx) {
        // EQ8：@Column(primaryKey = true, generatedKey = true) 主键应用端/数据库生成 → 不进 INSERT 列
        List<BatchColumn> toggleColumns = new ArrayList<>();
        for (ColumnInfo col : table.getColumns()) {
            if (col.isInsertable() && !ctx.generatedKeyColumns().contains(col.getColumnName())) {
                toggleColumns.add(new BatchColumn(col.getColumnName(), col.getColumnName(),
                        ParamQuote.decide(col.getFieldType()), true, false, null,
                        ParamQuote.isTemporal(col.getFieldType())));
            }
        }
        BatchModel model = new BatchModel(BatchKind.INSERT, table.getTableName(), toggleColumns);
        Set<String> active = new LinkedHashSet<>();
        for (BatchColumn col : toggleColumns) {
            active.add(col.getColumnName());
        }
        List<String> notes = new ArrayList<>();
        if (!ctx.generatedKeyColumns().isEmpty()) {
            notes.add("主键 " + String.join(", ", ctx.generatedKeyColumns())
                    + "：@Column(generatedKey = true) 应用端/数据库生成，不进 INSERT 列清单");
        }
        // insertable 链没有 SqlStatement（statement = null），留痕进不了 buildWarning 池——拼进 sql 注释，
        // 至少不静默（如 insertable(entity).someUnknownSegment() 的名字仍然看得见）。
        if (!ctx.unknownMethodsSnapshot().isEmpty()) {
            notes.add("未识别的链方法（未参与 INSERT）：" + String.join("、", ctx.unknownMethodsSnapshot()));
        }
        List<String> sqlParts = new ArrayList<>();
        sqlParts.add(model.renderSql(active));
        for (String note : notes) {
            sqlParts.add("-- " + note);
        }
        String referenceName = entry.getMethodExpression().getReferenceName();
        return new EqPreview(referenceName != null ? referenceName : "insertable",
                null,
                String.join("\n", sqlParts),
                model.orderedSources(active),
                model.orderedHints(active),
                table.getTableName(),
                table.getAllColumnNames(),
                null,
                model);
    }

    private static EqPreview updatePreview(PsiMethodCallExpression entry, TableInfo table, ParseCtx ctx) {
        List<Condition> conditions = ctx.conditions;
        // E10：判据必须是「setColumns 是否出现过」，不能是「sets 是否为空」——
        // setColumns(this::applySet) / 值求不出的 set 都会让 sets 为空，用 sets.isEmpty() 判会降级成
        // 「实体全列 SET」：用户改 1 列、预览显示改全列，零提示（写族里最危险的形态）。
        if (!ctx.setColumnsSeen && ctx.sets.isEmpty()) {
            // updatable(entity) 无 setColumns：实体全列更新 + 主键 WHERE（对齐 merge 语义的静态近似）
            // D255：每列占位符带唯一参数键（`entity.col`），否则参数面板只有一个 `#?` 行、一个值填满全列。
            String prefix = ParamSourceNaming.sanitize(firstArgumentText(entry));
            ColumnInfo idColumn = null;
            for (ColumnInfo col : table.getColumns()) {
                if (col.isId()) {
                    idColumn = col;
                    break;
                }
            }
            List<SetClause> sets = new ArrayList<>();
            for (ColumnInfo col : table.getColumns()) {
                if (!col.isId()) {
                    sets.add(new SetClause(new ColumnRef(col.getColumnName()),
                            new SqlValue.Placeholder(ParamSourceNaming.source(prefix, col.getColumnName()))));
                }
            }
            List<Condition> where = idColumn != null
                    ? List.of(new Condition.Simple(new ColumnRef(idColumn.getColumnName()), "=",
                            new SqlValue.Placeholder(ParamSourceNaming.source(prefix, idColumn.getColumnName())), null))
                    : conditions;
            SqlStatement statement = new UpdateStatement(table, sets, where, null, null, List.of(),
                    ctx.unparsedSetsSnapshot(), List.of(), ctx.unknownMethodsSnapshot(), null);
            GeneratedSql generated = SqlGenerator.generateWithParams(statement);
            // 普查批：无主键且无 where 段 → WHERE 整体缺位（全表更新），notes 按实际 WHERE 语义给
            String whereNote = idColumn != null ? "主键 WHERE"
                    : !conditions.isEmpty() ? "沿用 where 段条件"
                    : "无 WHERE 条件，将更新全表";
            return previewOf(entry, statement, generated,
                    List.of("updatable(entity)：未调用 setColumns，按实体全列 SET 近似（" + whereNote + "）"),
                    table, ctx,
                    idColumn == null && conditions.isEmpty() ? "⚠ 无 WHERE 条件，将更新全表数据！" : null);
        }
        // E10：setColumns 出现过就按**解析出的列**渲染，绝不回填全列；全解析失败时 sets 为空，
        // 由 unparsedSets 在红字里点名「哪几条 SET 没了」（buildWarning 已渲染该字段）；
        // 整段一个都没成时，段分派处还会把这个 `setColumns(...)` 名字并进 unknownMethods。
        SqlStatement statement = new UpdateStatement(table, ctx.sets, conditions, null, null, List.of(),
                ctx.unparsedSetsSnapshot(), List.of(), ctx.unknownMethodsSnapshot(), null);
        GeneratedSql generated = SqlGenerator.generateWithParams(statement);
        // 普查批：update 无 where → 全表更新警示（对齐同文件 deletePreview 既有形态）
        // E10：setColumns 出现过却一条都没解析出来 → SET 子句为空（`UPDATE t` 语法不完整）。
        // buildWarning 的 unparsedSets 红字已点名「哪几条没了」，这里再给一条**结论性**警示：
        // 否则用户看到的是一条缺 SET 的语句，却不知道该信哪一半。
        List<String> warnings = new ArrayList<>();
        if (conditions.isEmpty()) {
            warnings.add("⚠ 无 WHERE 条件，将更新全表数据！");
        }
        if (ctx.sets.isEmpty()) {
            warnings.add("⚠ setColumns 解析失败：SET 子句为空，该 UPDATE 语句不完整（见下方 SET 片段留痕）");
        }
        String joined = String.join("\n", warnings);
        return previewOf(entry, statement, generated, List.of(), table, ctx, joined.isBlank() ? null : joined);
    }

    private static EqPreview deletePreview(PsiMethodCallExpression entry, TableInfo table, ParseCtx ctx) {
        List<Condition> conditions = ctx.conditions;
        // E12：deletable(...).limit(n) 的 limit 段此前完全不进语句（同一条链的 queryable 却是带 LIMIT 的）
        SqlStatement statement = new DeleteStatement(table, conditions, List.of(), null, List.of(),
                ctx.limit, null, List.of(), ctx.unknownMethodsSnapshot());
        GeneratedSql generated = SqlGenerator.generateWithParams(statement);
        String warning = conditions.isEmpty() ? "⚠ 无 WHERE 条件，将删除全表数据！" : null;
        return previewOf(entry, statement, generated, List.of(), table, ctx, warning);
    }

    // ------------------------------------------------------------------
    // 段解析：where / orderBy / limit / join / setColumns
    // ------------------------------------------------------------------

    /** where(boolean, lambda) / where(lambda) → 条件列表（布尔前缀 → 条件/组级 toggle）。 */
    private static List<Condition> parseWhereSegment(PsiMethodCallExpression segment, ParseCtx ctx) {
        PsiExpression[] args = segment.getArgumentList().getExpressions();
        // 实参不是 lambda（如 `where(predicateWrapper)`）→ 整段 WHERE 消失，必须留痕
        if (args.length == 0) {
            return List.of();
        }
        if (!(args[args.length - 1] instanceof PsiLambdaExpression lambda)) {
            ctx.note(segment);
            return List.of();
        }
        List<Condition> conditions = parseWhereLambda(lambda, ctx);
        if (args.length >= 2) {
            // 布尔前缀取不到（非布尔重载的误判）时条件照留，只是挂不上 toggle——不报红（§1.9）
            Flag flag = ctx.flagOf(args[0]);
            if (flag == null) {
                return conditions;
            }
            if (conditions.isEmpty()) {
                return List.of();
            }
            if (conditions.size() == 1) {
                // 单条件：toggle 直接挂条件（避免 Group 双层括号）
                Condition first = conditions.get(0);
                return List.of(first.withToggle(ctx.toggleOf(first, flag)));
            }
            Condition.Group group = new Condition.Group(Connector.AND, conditions, null);
            return List.of(group.withToggle(ctx.toggleOf(group, flag)));
        }
        return conditions;
    }

    /**
     * 这处 `where` 是否「写了过滤内容、但我们连注册链都没认出来」（D295 段级留痕判据）。
     *
     * <p>三档排除，都是为了不误伤**合法的零条件查询**——D295 的零条件闸门一旦误伤，用户的
     * 全表查询会直接被拒绝产出：</p>
     * <ul>
     *   <li>非 lambda 实参（`where(predicateWrapper)`）由 [parseWhereSegment] 自己 note，这里不重复；</li>
     *   <li>空语句块（`where(o -> {})`）就是没有任何过滤条件，合法；</li>
     *   <li>布尔前缀静态为 `false`（`where(false, ...)`）时本段本就不生效，条件为空是预期形态。</li>
     * </ul>
     *
     * <p>剩下的形态（`where(o -> 谓词变量)`、lambda 体不是可识别的链）确实丢了用户写的 WHERE。</p>
     */
    private static boolean isUnrecognizedWhereBody(ParseCtx ctx, PsiMethodCallExpression segment) {
        PsiExpression[] args = segment.getArgumentList().getExpressions();
        if (!(args[args.length - 1] instanceof PsiLambdaExpression lambda)) {
            return false;
        }
        if (lambda.getBody() instanceof PsiCodeBlock codeBlock && codeBlock.getStatements().length == 0) {
            return false;
        }
        if (args.length >= 2) {
            Flag flag = ctx.flagOf(args[0]);
            if (flag != null && !flag.enabled) {
                return false;
            }
        }
        return true;
    }

    /**
     * where lambda 解析入口：语句块 `{ o.id().eq("1"); o.name().like("x"); }` 逐语句收集；
     * 表达式体 `o -&gt; o.id().eq("1")` 直接收链。
     *
     * <p>E2：块内语句此前只认 `PsiExpressionStatement`，声明语句（`Predicate p = o.id().eq(1);`）
     * 整段消失——用户以为有 WHERE、SQL 里没有。改为遍历语句内的**链尾调用**，任何语句形态都能收到。</p>
     */
    private static List<Condition> parseWhereLambda(PsiLambdaExpression lambda, ParseCtx ctx) {
        List<Condition> result = new ArrayList<>();
        for (PsiMethodCallExpression tail : blockChains(lambda)) {
            result.addAll(parseConditionChain(tail, ctx));
        }
        return result;
    }

    /**
     * 语句内**注册链链尾**调用（D300，E2）：
     *
     * <p>`o.id().eq("1");` → `o.id().eq("1")`；`Predicate p = o.id().eq(1);` → 初始化表达式里的链尾；
     * 判据 = 「其父不是另一个调用的 qualifier」（链尾），父链不会被重复解析。</p>
     *
     * <p>嵌套 lambda 体内的调用**排除**：它们由 `or(...)`/`and(...)` 分支经 [parseWhereLambda] 递归收，
     * 这里再收一次就是同一条条件进两次 WHERE。</p>
     */
    private static List<PsiMethodCallExpression> registrationTails(PsiElement statement, Set<String> paramNames) {
        List<PsiMethodCallExpression> tails = new ArrayList<>();
        for (PsiElement element : PsiTreeUtil.collectElementsOfType(statement, PsiMethodCallExpression.class)) {
            if (!(element instanceof PsiMethodCallExpression call)) {
                continue;
            }
            boolean parentIsQualifier = call.getParent() instanceof PsiReferenceExpression parentRef
                    && parentRef.getParent() instanceof PsiMethodCallExpression;
            if (!parentIsQualifier && !isInsideNestedLambda(call, statement)
                    && paramNames.contains(rootQualifierName(call))) {
                // 只认 proxy 起头的链：`log.info(...)` / `String.valueOf(...)` 这类块内普通调用
                // 不是注册语句，收进来会把无关代码报成「未识别链方法」
                tails.add(call);
            }
        }
        return tails;
    }

    /**
     * 调用链最左端的 qualifier 名（`o.id().eq(1)` → `o`）：沿 qualifier 一路下到最里层调用，
     * 再取它的 qualifier 文本。根不是简单引用（`getProxy().id().eq(1)`）时返回 null——判不出就不收。
     */
    private static String rootQualifierName(PsiMethodCallExpression call) {
        PsiMethodCallExpression cursor = call;
        while (true) {
            PsiExpression qualifier = cursor.getMethodExpression().getQualifierExpression();
            if (qualifier == null) {
                return null;
            }
            if (!(qualifier instanceof PsiMethodCallExpression qualifierCall)) {
                return qualifier instanceof PsiReferenceExpression ref ? ref.getReferenceName() : null;
            }
            cursor = qualifierCall;
        }
    }

    /** [call] 与 [scope] 之间是否隔着一层 lambda（嵌套闭包体内的调用不归本层语句解析）。 */
    private static boolean isInsideNestedLambda(PsiElement call, PsiElement scope) {
        PsiElement cursor = call.getParent();
        while (cursor != null && cursor != scope) {
            if (cursor instanceof PsiLambdaExpression) {
                return true;
            }
            cursor = cursor.getParent();
        }
        return false;
    }

    /** 代码块 lambda → 块内各语句的注册链链尾列表（四个解析入口共用，L117：形态只写一份）。 */
    private static List<PsiMethodCallExpression> blockChains(PsiLambdaExpression lambda) {
        Set<String> paramNames = new LinkedHashSet<>();
        for (PsiParameter parameter : lambda.getParameterList().getParameters()) {
            if (parameter.getName() != null) {
                paramNames.add(parameter.getName());
            }
        }
        PsiElement body = lambda.getBody();
        List<PsiMethodCallExpression> chains = new ArrayList<>();
        if (body instanceof PsiCodeBlock codeBlock) {
            for (PsiStatement statement : codeBlock.getStatements()) {
                chains.addAll(registrationTails(statement, paramNames));
            }
        } else if (body instanceof PsiMethodCallExpression call) {
            if (paramNames.contains(rootQualifierName(call))) {
                chains.add(call);
            }
        }
        return chains;
    }

    /**
     * 单条注册语句链解析：`o.id().eq("1")` / `o.age().gt(1).or(o2 -&gt; o2.name().eq("2"))`。
     * 链形 = 若干列访问器（无实参 proxy 列方法）+ 谓词/闭包方法；
     * or/and 闭包与**前一条件**组成 Group（Easy-Query 注册式语义）。
     */
    private static List<Condition> parseConditionChain(PsiMethodCallExpression tailCall, ParseCtx ctx) {
        List<PsiMethodCallExpression> chain = ArgResolver.collectCallChain(tailCall);
        List<Condition> conditions = new ArrayList<>();
        String pendingColumn = null;
        for (PsiMethodCallExpression call : chain) {
            String name = call.getMethodExpression().getReferenceName();
            if (name == null) {
                continue;
            }
            if (OP_METHODS.contains(name)) {
                String column = pendingColumn;
                if (column == null) {
                    // E3：谓词前面没有列访问器（链首就是 eq(...)，或上一个谓词已消耗掉列）——
                    // 这条条件从 SQL 里消失且零痕迹
                    ctx.note(call);
                } else {
                    // E3/E5/E6：buildCondition 返回 null 的条件不加入 WHERE——必须留痕
                    Condition built = buildCondition(column, name, call, ctx);
                    if (built != null) {
                        conditions.add(built);
                    } else {
                        ctx.note(call);
                    }
                }
                pendingColumn = null;
            } else if ("or".equals(name) || "and".equals(name)) {
                PsiExpression[] callArgs = call.getArgumentList().getExpressions();
                PsiLambdaExpression lambda = callArgs.length > 0 && callArgs[0] instanceof PsiLambdaExpression le
                        ? le
                        : null;
                List<Condition> nested = lambda != null ? parseWhereLambda(lambda, ctx) : List.of();
                if (!nested.isEmpty()) {
                    Connector connector = "or".equals(name) ? Connector.OR : Connector.AND;
                    Condition last = conditions.isEmpty() ? null : conditions.remove(conditions.size() - 1);
                    List<Condition> children = new ArrayList<>();
                    if (last != null) {
                        children.add(last);
                    }
                    children.addAll(nested);
                    conditions.add(new Condition.Group(connector, children, null));
                } else {
                    // or/and 闭包整段解析不出：组消失，语义从 (a OR b) 退化成 a
                    ctx.note(call);
                }
                pendingColumn = null;
            } else {
                if (call.getArgumentList().getExpressions().length == 0) {
                    // 零实参 = proxy 列访问器（`o.name()`），合法形态
                    pendingColumn = name;
                } else {
                    // E4：带实参的未识别谓词——不能再被当列访问器（否则后面的谓词会挂到错误列上），
                    // 也不能静默忽略
                    ctx.note(call);
                    pendingColumn = null;
                }
            }
        }
        // 链尾只剩列访问器（`o.name()` 后面没跟谓词）：这条注册语句不产生条件，无从判断意图，留痕
        if (pendingColumn != null && conditions.isEmpty()) {
            ctx.note(tailCall);
        }
        return conditions;
    }

    /** 谓词方法 → Condition（op 名单见类 KDoc）；属性名按实体注解映射列名；布尔前缀剥离并挂 toggle。 */
    private static Condition buildCondition(String column, String op, PsiMethodCallExpression call, ParseCtx ctx) {
        ColumnRef columnRef = new ColumnRef(ctx.columnNameOf(column));
        WrapperCall wrapperCall = ArgResolver.toWrapperCall(call, ctx.table, ctx.table.getEntityClassName(),
                ctx.resolveVariables);
        List<WrapperArg> args = wrapperCall.getArgs();
        // boolean 前缀重载（eq(boolean, v) / rangeClosed(boolean, lo, hi) / in(boolean, values)...）
        Flag flag = null;
        if (args.size() >= 2) {
            Flag candidate = ctx.flagOfArg(args.get(0));
            if (candidate != null) {
                flag = candidate;
                args = new ArrayList<>(args.subList(1, args.size()));
            }
        }
        Condition condition = null;
        if (COMPARE_OPS.containsKey(op)) {
            SqlValue value = !args.isEmpty() ? WrapperConverterKt.asValue(args.get(0)) : null;
            if (value != null) {
                condition = new Condition.Simple(columnRef, COMPARE_OPS.get(op), value, null);
            }
        } else if (UNARY_OPS.containsKey(op)) {
            condition = new Condition.Unary(columnRef, UNARY_OPS.get(op), null);
        } else if (VALUES_OPS.contains(op)) {
            List<SqlValue> values = new ArrayList<>();
            for (WrapperArg arg : args) {
                SqlValue value = WrapperConverterKt.asValue(arg);
                if (value != null) {
                    values.add(value);
                }
            }
            if (!values.isEmpty()) {
                condition = new Condition.In(columnRef, "notIn".equals(op), values, null);
            }
        } else if (LIKE_OPS.containsKey(op)) {
            LikeOp likeOp = LIKE_OPS.get(op);
            SqlValue value = !args.isEmpty() ? WrapperConverterKt.asValue(args.get(0)) : null;
            if (value != null) {
                condition = new Condition.Like(columnRef, likeOp.negated, value, likeOp.position, null);
            }
        } else if (RANGE_OPS.contains(op)) {
            condition = rangeCondition(columnRef, op, args);
        } else if ("isEmpty".equals(op) || "isBlank".equals(op)) {
            condition = new Condition.Raw("( " + columnRef.getColumnName() + " = '' OR "
                    + columnRef.getColumnName() + " IS NULL )");
        } else if ("isNotEmpty".equals(op) || "isNotBlank".equals(op)) {
            condition = new Condition.Raw("( " + columnRef.getColumnName() + " IS NOT NULL AND "
                    + columnRef.getColumnName() + " <> '' )");
        }
        if (condition == null) {
            return null;
        }
        return flag != null ? condition.withToggle(ctx.toggleOf(condition, flag)) : condition;
    }

    /** 范围族 → 开闭区间条件（BETWEEN 闭区间 / AND 组表达开区间，见类 KDoc）。 */
    private static Condition rangeCondition(ColumnRef columnRef, String op, List<WrapperArg> args) {
        SqlValue lo = !args.isEmpty() ? WrapperConverterKt.asValue(args.get(0)) : null;
        if (lo == null) {
            // E6：任一端点求不出 → 整条 BETWEEN/区间组消失（少一个范围约束，DELETE/UPDATE 会多吃行）。
            // 留痕在调用方 buildCondition 失败分支统一做；这里判干净。
            return null;
        }
        SqlValue hi = args.size() > 1 ? WrapperConverterKt.asValue(args.get(1)) : null;
        if (hi == null) {
            return null;
        }
        switch (op) {
            case "rangeClosed":
                return new Condition.Between(columnRef, false, lo, hi, null);
            case "rangeOpen":
                return new Condition.Group(Connector.AND, List.of(
                        new Condition.Simple(columnRef, ">", lo, null),
                        new Condition.Simple(columnRef, "<", hi, null)), null);
            case "rangeOpenClosed":
                return new Condition.Group(Connector.AND, List.of(
                        new Condition.Simple(columnRef, ">", lo, null),
                        new Condition.Simple(columnRef, "<=", hi, null)), null);
            case "rangeClosedOpen":
                return new Condition.Group(Connector.AND, List.of(
                        new Condition.Simple(columnRef, ">=", lo, null),
                        new Condition.Simple(columnRef, "<", hi, null)), null);
            default:
                return null;
        }
    }

    /** orderBy lambda 块 → ORDER BY（`o.createTime().desc()` / 缺省 ASC）。 */
    private static List<OrderByItem> parseOrderBySegment(PsiMethodCallExpression segment, ParseCtx ctx) {
        PsiExpression[] args = segment.getArgumentList().getExpressions();
        if (args.length == 0 || !(args[args.length - 1] instanceof PsiLambdaExpression lambda)) {
            ctx.note(segment);
            return List.of();
        }
        List<PsiMethodCallExpression> chains = blockChains(lambda);
        List<OrderByItem> items = new ArrayList<>();
        for (PsiMethodCallExpression chainTail : chains) {
            List<PsiMethodCallExpression> chain = ArgResolver.collectCallChain(chainTail);
            String column = null;
            boolean asc = true;
            boolean produced = false;
            for (PsiMethodCallExpression call : chain) {
                String name = call.getMethodExpression().getReferenceName();
                if ("asc".equals(name)) {
                    asc = true;
                } else if ("desc".equals(name)) {
                    asc = false;
                } else {
                    // E11：`o.createTime().nullsLast().desc()` 里 `nullsLast()` 也是零实参方法——
                    // 此前的 `column = name` 会让它**覆盖**列名，产出 `ORDER BY nulls_last`（内容错而非缺失）。
                    // 现在只取**首个**列访问器，其余零实参方法按「排序修饰符」收集留痕。
                    if (call.getArgumentList().getExpressions().length == 0) {
                        if (column == null) {
                            column = name;
                            produced = true;
                        } else {
                            ctx.note(call);
                        }
                    } else {
                        ctx.note(call);
                    }
                }
            }
            if (column != null) {
                items.add(new OrderByItem(ctx.columnWithAliasRef(column), asc));
            }
            if (!produced) {
                ctx.note(chainTail);
            }
        }
        return items;
    }

    /** limit(count) / limit(offset, count) → LimitClause（运行时值渲染 `?`）。 */
    private static LimitClause parseLimit(PsiMethodCallExpression segment) {
        PsiExpression[] args = segment.getArgumentList().getExpressions();
        if (args.length == 0) {
            return null;
        }
        List<SqlValue> values = new ArrayList<>();
        for (PsiExpression arg : args) {
            values.add(ExpressionEvaluator.evaluate(arg));
        }
        if (values.size() >= 2) {
            return new LimitClause(values.get(0), values.get(1));
        }
        return new LimitClause(null, values.get(0));
    }

    /** leftJoin(Class, (a,b) -&gt; a.uid().eq(b.id())) → JoinClause（首参=副表、次参=主表）。 */
    private static JoinClause parseJoin(PsiMethodCallExpression segment, ParseCtx ctx) {
        PsiExpression[] args = segment.getArgumentList().getExpressions();
        // E7：以下每个 return null 都会让整张联表从 SQL 消失（连同 ON 过滤）——调用方负责留痕，
        // 这里只把「为什么没了」判干净。
        if (args.length < 2) {
            return null;
        }
        JoinType joinType = JOIN_METHODS.get(segment.getMethodExpression().getReferenceName());
        if (joinType == null) {
            return null;
        }
        // 副表实体：Class 字面量或实体类型实参
        PsiClass joinEntity = resolveEntityArgFrom(args[0]);
        if (joinEntity == null) {
            return null;
        }
        TableInfo joinTable = new JpaEntityResolver().resolve(joinEntity);
        if (joinTable.getEntityClassName().isBlank()) {
            return null;
        }
        String joinAlias = "t1";
        if (!(args[1] instanceof PsiLambdaExpression lambda)) {
            return null;
        }
        PsiParameter[] params = lambda.getParameterList().getParameters();
        if (params.length < 2) {
            return null;
        }
        String joinParamName = params[0].getName();
        String mainParamName = params[1].getName();
        List<Condition> onConditions = parseOnLambda(lambda, ctx, joinTable, joinAlias, joinParamName, mainParamName);
        // E8：ON 条件一条都没解析出来 → `LEFT JOIN t1 t1`（无 ON）是笛卡尔积，SQL 语法照常合法，
        // 肉眼看不出来。留痕点名这条 join；不返回 null（联表本身还在，丢的是 ON）。
        if (onConditions.isEmpty()) {
            ctx.note(segment);
        }
        return new JoinClause(joinType, joinTable.getTableName(), joinAlias, onConditions, null, null, null, joinTable);
    }

    /**
     * on 双参 lambda 解析：`a.uid().eq(b.id())` → ColumnComparison（a=副表列 + 副表别名 t1，
     * b=主表列 + 主表别名 t）。列名按各自实体注解映射（副表 joinTable / 主表 ctx.table），
     * 未知属性降级 snake。实参为 `&lt;param&gt;.&lt;col&gt;()` 方法调用形态（列对列），值形态降级 `col = ?`。
     * 链沿 qualifier 收集（on 实参里的列调用不在链内，无双重计数）。
     */
    private static List<Condition> parseOnLambda(PsiLambdaExpression lambda, ParseCtx ctx, TableInfo joinTable,
                                                 String joinAlias, String joinParamName,
                                                 @SuppressWarnings("unused") String mainParamName) {
        List<PsiMethodCallExpression> chains = blockChains(lambda);
        List<Condition> conditions = new ArrayList<>();
        for (PsiMethodCallExpression chainTail : chains) {
            List<PsiMethodCallExpression> chain = ArgResolver.collectCallChain(chainTail);
            String pendingProperty = null;
            boolean pendingIsJoinColumn = false;
            boolean failed = false;
            for (PsiMethodCallExpression call : chain) {
                String name = call.getMethodExpression().getReferenceName();
                if (name == null) {
                    continue;
                }
                if (COMPARE_OPS.containsKey(name)) {
                    if (pendingProperty == null) {
                        failed = true;
                        continue;
                    }
                    String columnName;
                    if (pendingIsJoinColumn) {
                        ColumnInfo joinColumn = joinTable.columnByField(pendingProperty);
                        columnName = joinColumn != null ? joinColumn.getColumnName()
                                : NamingStrategy.INSTANCE.toSnakeCase(pendingProperty);
                    } else {
                        columnName = ctx.columnNameOf(pendingProperty);
                    }
                    ColumnRef left = new ColumnRef(pendingIsJoinColumn ? joinAlias : "t", columnName);
                    PsiExpression[] callArgs = call.getArgumentList().getExpressions();
                    PsiExpression arg = callArgs.length > 0 ? callArgs[0] : null;
                    String rightColumn = null;
                    String rightQualifier = null;
                    if (arg instanceof PsiMethodCallExpression rightCall) {
                        rightColumn = rightCall.getMethodExpression().getReferenceName();
                        if (rightCall.getMethodExpression().getQualifierExpression()
                                instanceof PsiReferenceExpression rightRef) {
                            rightQualifier = rightRef.getReferenceName();
                        }
                    }
                    if (rightColumn != null && rightQualifier != null) {
                        boolean rightIsJoin = rightQualifier.equals(joinParamName);
                        String rightColumnName;
                        if (rightIsJoin) {
                            ColumnInfo joinColumn = joinTable.columnByField(rightColumn);
                            rightColumnName = joinColumn != null ? joinColumn.getColumnName()
                                    : NamingStrategy.INSTANCE.toSnakeCase(rightColumn);
                        } else {
                            rightColumnName = ctx.columnNameOf(rightColumn);
                        }
                        conditions.add(new Condition.ColumnComparison(
                                left,
                                new ColumnRef(rightIsJoin ? joinAlias : "t", rightColumnName),
                                null));
                    } else {
                        conditions.add(new Condition.Simple(
                                left,
                                COMPARE_OPS.containsKey(name) ? COMPARE_OPS.get(name) : "=",
                                arg != null ? ExpressionEvaluator.evaluate(arg) : new SqlValue.Placeholder("?"),
                                null));
                    }
                    pendingProperty = null;
                    pendingIsJoinColumn = false;
                } else if (call.getArgumentList().getExpressions().length == 0) {
                    String qualifierName = call.getMethodExpression().getQualifierExpression()
                            instanceof PsiReferenceExpression qualifierRef
                            ? qualifierRef.getReferenceName()
                            : null;
                    pendingProperty = name;
                    pendingIsJoinColumn = Objects.equals(qualifierName, joinParamName) || joinParamName == null;
                } else {
                    failed = true;
                }
            }
            // E8：单条 ON 解析失败 → 该条 ON 消失；整条 lambda 全部失败时由 parseJoin 汇总留痕
            if (failed || pendingProperty != null) {
                ctx.note(chainTail);
            }
        }
        return conditions;
    }

    /**
     * setColumns lambda 块 → SET 子句（`s -&gt; s.name().set("x")`）。
     *
     * <p>E9/E10：任何一条 SET 解析不出（没有列访问器、值求不出、lambda 不是表达式体）都写进
     * {@code ParseCtx.unparsedSets}——`UpdateStatement.unparsedSets` 已由 `buildWarning` 渲染，
     * 用户能看到「哪几条 SET 没了」。**不再静默空返**：`parseJoin` 之外这里也是 E10 的触发源
     * （setColumns 出现过但一条没成 → 不能退回实体全列 SET）。</p>
     */
    private static List<SetClause> parseSetColumns(PsiMethodCallExpression segment, ParseCtx ctx) {
        PsiExpression[] args = segment.getArgumentList().getExpressions();
        if (args.length == 0 || !(args[0] instanceof PsiLambdaExpression lambda)) {
            ctx.noteSet(segment);
            return List.of();
        }
        if (lambda.getBody() == null) {
            ctx.noteSet(segment);
            return List.of();
        }
        List<PsiMethodCallExpression> chains = blockChains(lambda);
        if (chains.isEmpty()) {
            ctx.noteSet(segment);
            return List.of();
        }
        List<SetClause> sets = new ArrayList<>();
        for (PsiMethodCallExpression chainTail : chains) {
            List<PsiMethodCallExpression> chain = ArgResolver.collectCallChain(chainTail);
            String pendingColumn = null;
            boolean produced = false;
            for (PsiMethodCallExpression call : chain) {
                String name = call.getMethodExpression().getReferenceName();
                if (SET_OP.equals(name)) {
                    String column = pendingColumn;
                    PsiExpression[] callArgs = call.getArgumentList().getExpressions();
                    PsiExpression valueArg = callArgs.length > 0 ? callArgs[0] : null;
                    if (column != null && valueArg != null) {
                        sets.add(new SetClause(new ColumnRef(ctx.columnNameOf(column)),
                                ExpressionEvaluator.evaluate(valueArg)));
                        produced = true;
                    } else {
                        ctx.noteSet(call);
                    }
                    pendingColumn = null;
                } else {
                    if (call.getArgumentList().getExpressions().length == 0) {
                        pendingColumn = name;
                    } else {
                        ctx.noteSet(call);
                        pendingColumn = null;
                    }
                }
            }
            // 这条链一个 SET 都没产出来（lambda 只调了别的方法 / 链尾只挂列访问器）
            if (!produced) {
                ctx.noteSet(chainTail);
            }
        }
        return sets;
    }

    // ------------------------------------------------------------------
    // 公共辅助
    // ------------------------------------------------------------------

    /** 从 entry 沿 qualifier 链回溯找到 entry 调用（深度守卫防异常 PSI）。 */
    private static PsiMethodCallExpression findEntryCall(PsiMethodCallExpression from, int maxDepth) {
        PsiMethodCallExpression current = from;
        int depth = 0;
        while (depth++ < maxDepth) {
            if (isEntryCall(current)) {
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
     * 收集 entry → 链尾的完整段列表（头=entry）。
     *
     * <p>回溯必须处理**两层**延续（与 WrapperLocator.collectExtendingChain 同构）：</p>
     * <ul>
     *  <li>调用层：外层调用的 qualifier 是当前链尾；</li>
     *  <li>**引用层**：链式调用中 entry.parent 是外层调用的 methodExpression（PsiReferenceExpression），
     *      其 qualifier 才是 entry——漏掉这层则回溯第一步即 break，segments 恒为 [entry]，全部链段丢失
     *      （表名来自 entry 实参而 where/orderBy/limit/join 全丢的共性根因）。</li>
     * </ul>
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
        return ArgResolver.collectCallChain(outermost);
    }

    /** 实体实参解析：Class 字面量（queryable(Topic.class)/insertable(Topic.class)）或实体类型实参。 */
    private static PsiClass resolveEntityArg(PsiMethodCallExpression call) {
        for (PsiExpression expr : call.getArgumentList().getExpressions()) {
            PsiClass resolved = resolveEntityArgFrom(expr);
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    private static PsiClass resolveEntityArgFrom(PsiExpression expr) {
        if (expr instanceof PsiClassObjectAccessExpression access) {
            return access.getOperand().getType() instanceof PsiClassType classType ? classType.resolve() : null;
        }
        return expr.getType() instanceof PsiClassType classType ? classType.resolve() : null;
    }

    /** 布尔前缀标志（true/false 字面量或运行时布尔占位）。 */
    private static final class Flag {
        final String source;
        final boolean enabled;

        Flag(String source, boolean enabled) {
            this.source = source;
            this.enabled = enabled;
        }
    }

    /** like 族 op 的 (position, negated) 二元组。 */
    private static final class LikeOp {
        final LikePosition position;
        final boolean negated;

        LikeOp(LikePosition position, boolean negated) {
            this.position = position;
            this.negated = negated;
        }
    }

    /**
     * D255：实体全列 API 的首参源码文本（{@code updatable(entity)} → {@code "entity"}）。
     *
     * <p>前缀只用于参数键命名，之后再经 {@link ParamSourceNaming#sanitize} 清洗——不可命名的表达式
     * （字面量 / {@code new Xxx()} / 静态可求值式）回退 {@code entity}。形参缺失回退 null。</p>
     */
    private static String firstArgumentText(PsiMethodCallExpression entry) {
        PsiExpression[] args = entry.getArgumentList().getExpressions();
        return args.length > 0 ? args[0].getText() : null;
    }

    private static String joinNotes(List<String> notes) {
        StringBuilder sb = new StringBuilder();
        for (String note : notes) {
            sb.append("\n-- ").append(note);
        }
        return sb.toString();
    }

    private static EqPreview previewOf(PsiMethodCallExpression entry, SqlStatement statement, GeneratedSql generated,
                                       List<String> notes, TableInfo table, ParseCtx ctx, String warning) {
        String sql = notes.isEmpty() ? generated.getSql() : generated.getSql() + joinNotes(notes);
        String referenceName = entry.getMethodExpression().getReferenceName();
        return new EqPreview(referenceName != null ? referenceName : "",
                statement,
                sql,
                generated.getUnresolvedParams(),
                generated.getParamHints(),
                table.getTableName(),
                table.getAllColumnNames(),
                warning);
    }

    /** 转换过程上下文（每次 convert 独立实例——object 无状态可重入）。 */
    private static final class ParseCtx {
        final TableInfo table;
        final PsiClass entityClass;
        final boolean resolveVariables;
        List<Condition> conditions = new ArrayList<>();
        List<OrderByItem> orderBy = new ArrayList<>();
        List<JoinClause> joins = new ArrayList<>();
        List<SetClause> sets = new ArrayList<>();
        LimitClause limit;
        String mainAlias;
        boolean distinct = false;
        private int toggleSeq = 0;

        /**
         * D300：解析失败留痕（保序 + 去重）。
         *
         * <p>与 wrapper 链同一口径——`(方法名 + 实参摘要)` 摊给用户，经 `SqlStatement.unknownMethods`
         * 汇入 `ui.SqlPreviewService.buildWarning`。**只收集「看得懂但没还原」的调用**：链不是 EasyQuery、
         * 实体解析不出这类「不是我的链」不在此列（见 convertInternal 的三处 `return null`——
         * 那里留痕会让全部 MP/MPJ/JPA 链带假告警）。</p>
         */
        final LinkedHashSet<String> unknownMethods = new LinkedHashSet<>();

        /** E10：setColumns **出现过**（哪怕一条都没解析出来）——降级判据不能是 `sets.isEmpty()`。 */
        boolean setColumnsSeen = false;

        /** E9：SET 侧解析失败的调用摘要（`UpdateStatement.unparsedSets` 的输入，UI 侧同款红字）。 */
        final LinkedHashSet<String> unparsedSets = new LinkedHashSet<>();

        /** EQ8：generatedKeyColumns 惰性求值缓存（对应 Kotlin by lazy）。 */
        private Set<String> generatedKeyColumnsCache;

        ParseCtx(TableInfo table, PsiClass entityClass, boolean resolveVariables) {
            this.table = table;
            this.entityClass = entityClass;
            this.resolveVariables = resolveVariables;
        }

        /** 留痕：`方法名(实参摘要)`，摘要复用 wrapper 链那一份实现（L117 同族规则不得复制第二份）。 */
        void note(PsiMethodCallExpression call) {
            unknownMethods.add(WrapperConverterKt.callSummaryLabel(
                    ArgResolver.toWrapperCall(call, table, table.getEntityClassName(), resolveVariables)));
        }

        /** SET 侧留痕（走 `unparsedSets` 池——`buildWarning` 对它的文案是「SET 片段无法静态解析」）。 */
        void noteSet(PsiMethodCallExpression call) {
            unparsedSets.add(WrapperConverterKt.callSummaryLabel(
                    ArgResolver.toWrapperCall(call, table, table.getEntityClassName(), resolveVariables)));
        }

        /** D295：按**段名**留痕（`where` 段零产出等没有现成 call 的入口；与 note 同池）。 */
        void recordUnknown(String name) {
            unknownMethods.add(name);
        }

        /** 语句构造点取留痕快照（不可变 List，构造器不持有可变集合）。 */
        List<String> unknownMethodsSnapshot() {
            return List.copyOf(unknownMethods);
        }

        /** SET 留痕快照。 */
        List<String> unparsedSetsSnapshot() {
            return List.copyOf(unparsedSets);
        }

        /** EQ8：@Column(primaryKey = true, generatedKey = true) 的主键列（INSERT 排除）。 */
        Set<String> generatedKeyColumns() {
            if (generatedKeyColumnsCache == null) {
                Set<String> result = new LinkedHashSet<>();
                // D254：allFields 不按名去重、不过静态——按实体列语义收（同名取子类定义、排除 static/transient）
                for (PsiField field : EntityFieldCollector.collectColumns(entityClass)) {
                    PsiAnnotation column = JpaMetadataReader.findFlex(field, JpaMetadataReader.FQN_EASY_QUERY_COLUMN);
                    if (column == null) {
                        continue;
                    }
                    String fieldName = field.getName();
                    if (fieldName == null) {
                        continue;
                    }
                    if (Boolean.TRUE.equals(JpaMetadataReader.attrBoolean(column, "primaryKey"))
                            && Boolean.TRUE.equals(JpaMetadataReader.attrBoolean(column, "generatedKey"))) {
                        result.add(JpaMetadataReader.columnValueOrSnake(field, fieldName));
                    }
                }
                generatedKeyColumnsCache = result;
            }
            return generatedKeyColumnsCache;
        }

        /**
         * 布尔前缀标志解析（true/false 字面量或运行时布尔占位）。
         *
         * <p>R49 口径统一：字面量 true 与 false 一样携带源码文本（{@code "true"}/{@code "false"}）——null 保留给
         * 「非布尔重载」（见 ConditionToggle.flagSource 契约）。此前 true 被折叠成 null，与 QueryWrapperParser 侧
         * 不一致，且使同一用户表达式在两条解析链上标注不同（R49 Wrapper 布尔条件探镜据此显示）。
         * {@code enabled} 语义不变（字面量 true 仍默认勾选）。
         */
        Flag flagOf(PsiExpression expr) {
            SqlValue value = ExpressionEvaluator.evaluate(expr);
            if (value instanceof SqlValue.Literal literal) {
                if ("true".equals(literal.getUnquoted())) {
                    return new Flag("true", true);
                }
                if ("false".equals(literal.getUnquoted())) {
                    return new Flag("false", false);
                }
                return null;
            }
            if (value instanceof SqlValue.Placeholder placeholder) {
                return new Flag(placeholder.getSource(), true);
            }
            return null;
        }

        /** WrapperArg 实参形态的布尔前缀标志解析。 */
        Flag flagOfArg(WrapperArg arg) {
            if (arg instanceof WrapperArg.ColumnArg || arg instanceof WrapperArg.NestedArg) {
                return null;
            }
            SqlValue value = WrapperConverterKt.asValue(arg);
            if (value == null) {
                return null;
            }
            if (value instanceof SqlValue.Literal literal) {
                if ("true".equals(literal.getUnquoted())) {
                    return new Flag("true", true);
                }
                if ("false".equals(literal.getUnquoted())) {
                    return new Flag("false", false);
                }
                return null;
            }
            if (value instanceof SqlValue.Placeholder placeholder) {
                return new Flag(placeholder.getSource(), true);
            }
            return null;
        }

        void addConditions(List<Condition> conditions) {
            this.conditions.addAll(conditions);
        }

        void addOrderBy(List<OrderByItem> items) {
            orderBy.addAll(items);
        }

        void addJoin(JoinClause join) {
            if (join != null) {
                joins.add(join);
            }
        }

        void addSets(List<SetClause> sets) {
            this.sets.addAll(sets);
        }

        /** join 存在时主表别名 t——渲染前统一回填条件/排序列别名（条件构建期别名未定，逐项补齐）。 */
        void applyMainAlias(String alias) {
            mainAlias = alias;
            if (alias == null) {
                return;
            }
            List<Condition> mappedConditions = new ArrayList<>();
            for (Condition condition : conditions) {
                mappedConditions.add(withMainAlias(condition, alias));
            }
            conditions = mappedConditions;
            List<OrderByItem> mappedOrderBy = new ArrayList<>();
            for (OrderByItem item : orderBy) {
                mappedOrderBy.add(new OrderByItem(WrapperConverterKt.withTableAlias(item.getColumn(), alias),
                        item.isAsc()));
            }
            orderBy = mappedOrderBy;
        }

        /** proxy 列访问器方法名（Java 属性名）→ 数据库列名（@Column 注解映射，缺省 snake 兜底）。 */
        String columnNameOf(String property) {
            ColumnInfo column = table.columnByField(property);
            return column != null ? column.getColumnName() : NamingStrategy.INSTANCE.toSnakeCase(property);
        }

        /** toggle 构造（id 按 pre-order 递增）。 */
        ConditionToggle toggleOf(Condition condition, Flag flag) {
            return new ConditionToggle("c" + (toggleSeq++), flag.source, flag.enabled,
                    SqlGenerator.renderConditionText(condition));
        }

        ColumnRef columnWithAliasRef(String column) {
            return mainAlias != null
                    ? new ColumnRef(mainAlias, columnNameOf(column))
                    : new ColumnRef(columnNameOf(column));
        }

        private static Condition withMainAlias(Condition condition, String alias) {
            if (condition instanceof Condition.Simple simple) {
                return simple.copy(WrapperConverterKt.withTableAlias(simple.getColumn(), alias),
                        simple.getOp(), simple.getValue(), simple.getToggle());
            }
            if (condition instanceof Condition.Unary unary) {
                return unary.copy(WrapperConverterKt.withTableAlias(unary.getColumn(), alias),
                        unary.getOp(), unary.getToggle());
            }
            if (condition instanceof Condition.In inCondition) {
                return inCondition.copy(WrapperConverterKt.withTableAlias(inCondition.getColumn(), alias),
                        inCondition.isNegated(), inCondition.getValues(), inCondition.getToggle());
            }
            if (condition instanceof Condition.Between between) {
                return between.copy(WrapperConverterKt.withTableAlias(between.getColumn(), alias),
                        between.isNegated(), between.getLo(), between.getHi(), between.getToggle());
            }
            if (condition instanceof Condition.Like like) {
                return like.copy(WrapperConverterKt.withTableAlias(like.getColumn(), alias),
                        like.isNegated(), like.getPattern(), like.getPosition(), like.getToggle());
            }
            if (condition instanceof Condition.ColumnComparison comparison) {
                return comparison.copy(WrapperConverterKt.withTableAlias(comparison.getLeft(), alias),
                        comparison.getRight(), comparison.getToggle());
            }
            if (condition instanceof Condition.Raw raw) {
                return raw;
            }
            if (condition instanceof Condition.Group group) {
                List<Condition> children = new ArrayList<>();
                for (Condition child : group.getChildren()) {
                    children.add(withMainAlias(child, alias));
                }
                return group.copy(group.getConnector(), children, group.getToggle(), group.isNegated());
            }
            return condition;
        }
    }
}
