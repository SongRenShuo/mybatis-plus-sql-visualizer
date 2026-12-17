package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.FillClause;
import cn.song.mybatisplus.visualizer.model.FromSubQuery;
import cn.song.mybatisplus.visualizer.model.JoinClause;
import cn.song.mybatisplus.visualizer.model.JoinType;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlFragment;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UnionClause;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.psi.EntityResolver;
import cn.song.mybatisplus.visualizer.psi.PsiDialect;
import cn.song.mybatisplus.visualizer.sql.GeneratedSql;
import cn.song.mybatisplus.visualizer.sql.MySqlDialect;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import com.intellij.openapi.project.Project;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MPJLambdaWrapper 转换器（F-11）：联表 SELECT（清单 P01~P20 的 MPJLambdaWrapper 形态）。
 *
 * 支持 selectAs/selectAll/distinct/selectMax/selectFunc、leftJoin/innerJoin/rightJoin（含 ON 多形态）、
 * selectCollection（子查询 JOIN）、from(子查询主表)、around、fill（MPJ 1.5.1+）等。
 * 其余条件 / 结构委托 [QueryWrapperParser]（主表别名前缀）。
 */
public final class MpjLambdaConverter implements WrapperConverter {

    /** MPJ 主表别名默认值（表别名构造未指定时）。 */
    private static final String MAIN_ALIAS_DEFAULT = "t";

    private static final String SELECT_AS = "selectAs";
    private static final String SELECT_AS_CLASS = "selectAsClass";
    private static final String SELECT_ALL = "selectAll";
    private static final String SELECT_SUB = "selectSub";
    private static final String SET_ALIAS = "setAlias";
    private static final String FILL_METHOD = "fill";
    private static final String FROM_METHOD = "from";
    private static final String AROUND_METHOD = "around";
    private static final String SELECT_COLLECTION = "selectCollection";
    private static final String SELECT_ASSOCIATION = "selectAssociation";
    private static final Set<String> NOOP_METHODS = Set.of("setTableName", "pageByMain");
    private static final Set<String> UNION_METHODS = Set.of("union", "unionAll");
    private static final Set<String> JOIN_METHODS = Set.of("leftJoin", "innerJoin", "rightJoin", "fullJoin", "join");

    /** 单例（Kotlin object 转换）。 */
    public static final MpjLambdaConverter INSTANCE = new MpjLambdaConverter();

    private MpjLambdaConverter() {
    }

    @Override
    public Set<WrapperType> getSupportedTypes() {
        return Set.of(WrapperType.MPJ_LAMBDA);
    }

    @Override
    public SqlStatement convert(WrapperChain chain, TableInfo table, Project project) {
        // 主表别名：构造别名 > setAlias("x") 方法 > 默认 t
        String mainAlias = chain.getConstructorAlias();
        if (mainAlias == null) mainAlias = findSetAlias(chain);
        if (mainAlias == null) mainAlias = MAIN_ALIAS_DEFAULT;

        List<WrapperCall> selectAsCalls = new ArrayList<>();
        List<WrapperCall> joinCalls = new ArrayList<>();
        List<WrapperCall> collectionCalls = new ArrayList<>();
        List<WrapperCall> selectAllCalls = new ArrayList<>();
        List<WrapperCall> fillCalls = new ArrayList<>();
        for (WrapperCall c : chain.getCalls()) {
            String mn = c.getMethodName();
            if (SELECT_AS.equals(mn) || SELECT_AS_CLASS.equals(mn) || SELECT_SUB.equals(mn)) selectAsCalls.add(c);
            else if (JOIN_METHODS.contains(mn)) joinCalls.add(c);
            else if (SELECT_COLLECTION.equals(mn)) {
                // D290：free 形态（首参是 VO 方法引用、没有子表类）是结果映射标记，不产生 SQL——
                // 不进「解析处理集」；判据与下方失败留痕侧同源（isFreeFormCollection）
                if (!isFreeFormCollection(c)) collectionCalls.add(c);
            } else if (SELECT_ALL.equals(mn)) selectAllCalls.add(c);
            else if (FILL_METHOD.equals(mn)) fillCalls.add(c);
        }

        // D311：序号按**链上全部 join** 分配（含随后被 selectCollection 去重掉的普通 join——它在 MPJ 里
        // 依然存在且占号）；同一份结果同时喂 FROM 侧 parseJoin、列归属与 fill。
        WrapperConverterKt.MpjJoinAliases joinAliases = WrapperConverterKt.assignMpjJoinAliases(joinCalls);
        Map<String, TableInfo> aliasToTable = joinAliases.getAliasToTable();
        Map<String, String> classToAlias = joinAliases.getClassToAlias();

        // D291：子语句（union/from/selectSub）与主链共用一个未识别方法收集器。
        // 主解析器通过 sink 参数写入，子解析器也写进同一个集合；传了 sink 的解析器从不清它，
        // 父链先收的名字不会被随后的子语句解析抹掉（顺序按出现先后自然保留）。
        LinkedHashSet<String> unknownSink = new LinkedHashSet<>();

        // 其余调用委托 Query 解析（列自动带主表别名前缀）；已知无对应分派方法的调用剔除
        List<WrapperCall> restCalls = new ArrayList<>();
        for (WrapperCall c : chain.getCalls()) {
            String mn = c.getMethodName();
            if (SELECT_AS.equals(mn) || SELECT_AS_CLASS.equals(mn) || SELECT_SUB.equals(mn)
                    || JOIN_METHODS.contains(mn) || UNION_METHODS.contains(mn)
                    || SELECT_ALL.equals(mn) || SELECT_COLLECTION.equals(mn)
                    || SELECT_ASSOCIATION.equals(mn) || SET_ALIAS.equals(mn)
                    || FROM_METHOD.equals(mn) || AROUND_METHOD.equals(mn) || NOOP_METHODS.contains(mn)) {
                continue;
            }
            restCalls.add(c);
        }
        // D311：aliasToTable / classToAlias 已由上面 assignMpjJoinAliases 统一分配（buildAliasToTable 退役）

        // T-MpjColAlias：MPJ 联表列归属——lambda 列接收者是关联实体（如
        // select(StationInfoEntity::getStationName)）时，列按 join 解析出的关联别名归属
        // （st.station_name）而非主表别名。QueryWrapperParser 的 columnPrefix 无条件补主表
        // 别名（withTableAlias 仅空别名时补），不改解析器（单表/MPJ 共用语义不变），
        // 在委托前重写调用树 ColumnArg 的 tableAlias，覆盖 select/条件/orderBy 全部列入口。
        List<WrapperCall> attributedRest = new ArrayList<>();
        for (WrapperCall c : restCalls) {
            attributedRest.add(attributeJoinColumns(c, classToAlias, chain.getEntityClass()));
        }
        SelectStatement base = new QueryWrapperParser(table, mainAlias, PsiDialect.currentDialect(), unknownSink, chain.getWrapperType())
                .parse(new WrapperChain(chain.getWrapperType(), chain.getEntityClass(), attributedRest, null, false, false, false, false, null));

        List<ColumnRef> selectAsColumns = new ArrayList<>();
        for (WrapperCall call : selectAsCalls) {
            if (SELECT_AS_CLASS.equals(call.getMethodName())) {
                selectAsColumns.addAll(parseSelectAsClass(call, mainAlias));
            } else if (SELECT_SUB.equals(call.getMethodName())) {
                // D291：子链写父收集器 + 继承父家族静默（同 parseUnion/parseFrom）
                selectAsColumns.addAll(parseSelectSub(call, unknownSink, chain.getWrapperType()));
            } else {
                ColumnRef col = parseSelectAs(call, mainAlias, classToAlias);
                if (col != null) selectAsColumns.add(col);
            }
        }
        List<ColumnRef> selectColumns;
        if (!selectAllCalls.isEmpty()) {
            selectColumns = new ArrayList<>();
            // D303：selectAll(Class) 按传入实体列展开（别名取 classToAlias 的 join 别名）
            for (WrapperCall call : selectAllCalls) selectColumns.addAll(parseSelectAll(call, mainAlias, table, classToAlias));
            selectColumns.addAll(base.getSelectColumns());
            selectColumns.addAll(selectAsColumns);
        } else {
            selectColumns = new ArrayList<>(base.getSelectColumns());
            selectColumns.addAll(selectAsColumns);
        }

        List<String> collectionChildClasses = new ArrayList<>();
        for (WrapperCall call : collectionCalls) {
            String cls = collectionChildClassOf(call);
            if (cls != null) collectionChildClasses.add(cls);
        }
        // D285/D290：解析失败的结构方法不能就这么消失——少一张 join = 笛卡尔积、少一段 UNION =
        // 结果集少一半、少一个 around = 首尾片段没了。名字带实参原文（leftJoin(address t1)）。
        // D290 泛化：本收集器不再只管 join，union/from/around/fill/selectCollection 一并进池。
        List<String> parseFailures = new ArrayList<>();
        List<JoinClause> joins = new ArrayList<>();
        for (WrapperCall call : chain.getCalls()) {
            String mn = call.getMethodName();
            if (JOIN_METHODS.contains(mn)) {
                // 条件前缀 false 的 join 在 MPJ 里整条跳过——正确的空语义，不留痕
                if (WrapperConverterKt.isSkippedByConditionFlag(call)) continue;
                boolean skip = false;
                for (String cls : collectionChildClasses) {
                    if (java.util.Objects.equals(joinEntityClassName(call), cls)) { skip = true; break; }
                }
                if (skip) continue;
                JoinClause join = parseJoin(call, mainAlias, project, classToAlias, joinAliases);
                if (join != null) joins.add(join); else parseFailures.add(WrapperConverterKt.callSummaryLabel(call));
            } else if (SELECT_COLLECTION.equals(mn)) {
                // free 形态是结果映射标记（合法跳过），不是失败——判据与上面 collectionCalls 同源
                if (isFreeFormCollection(call)) continue;
                JoinClause j = parseCollection(call, joinCalls, mainAlias, project, classToAlias, joinAliases);
                if (j != null) joins.add(j);
                else parseFailures.add(WrapperConverterKt.callSummaryLabel(call));
            }
        }

        List<UnionClause> unions = new ArrayList<>();
        for (WrapperCall call : chain.getCalls()) {
            if (UNION_METHODS.contains(call.getMethodName())) {
                // D291：子解析共享 sink + 继承父家族（否则子链里的 MPJ 自有方法会误报）
                // D290：UNION 段消失 = 结果集少一半，必须留痕
                UnionClause u = parseUnion(call, unknownSink, chain.getWrapperType());
                if (u != null) unions.add(u);
                else parseFailures.add(WrapperConverterKt.callSummaryLabel(call));
            }
        }

        FromSubQuery fromSubQuery = null;
        for (WrapperCall call : chain.getCalls()) {
            if (FROM_METHOD.equals(call.getMethodName())) {
                // D290：from 失败 = 主表替换失效，FROM 退回原表（子查询整个没了）
                fromSubQuery = parseFrom(call, table, mainAlias, unknownSink, chain.getWrapperType());
                if (fromSubQuery == null) parseFailures.add(WrapperConverterKt.callSummaryLabel(call));
                break;
            }
        }

        AroundFragment around = null;
        for (WrapperCall call : chain.getCalls()) {
            if (AROUND_METHOD.equals(call.getMethodName())) {
                // D290/V4：around(boolean condition, firstSql, lastSql)——条件前缀 false 时 MPJ 整条跳过
                // （Join.around 内部 first(condition) + last(condition)，1.5.9 javap 实证）。
                // 正确的空语义，与 join 的 false 前缀同档：既不渲染、也不留痕。
                // 形态守卫：官方布尔重载恰好三参——不按「首参是 false 字面量」泛判。
                if (call.getArgs().size() == 3 && WrapperConverterKt.isFalseLiteral(argAt(call.getArgs(), 0))) break;
                around = parseAround(call);
                if (around == null) parseFailures.add(WrapperConverterKt.callSummaryLabel(call));
                break;
            }
        }

        List<FillClause> fillClauses = new ArrayList<>();
        for (WrapperCall call : fillCalls) {
            // D290：fill 的 null 有两档——fill(..., false) 是合法跳过（与 join 的 false 前缀同档），
            // 其余（无 join 上下文 / 参数量不足 / 字符串 tagField 无实体上下文）是真失败，必须留痕。
            // D294：同时补「fill 在白名单里、失败却零提示」的缺口。
            FillClause f = parseFill(call, aliasToTable);
            if (f != null) {
                fillClauses.add(f);
            } else if (!isFillDisabledByCondition(call)) {
                parseFailures.add(WrapperConverterKt.callSummaryLabel(call));
            }
        }
        List<FillClause> fillClausesOrNull = fillClauses.isEmpty() ? null : fillClauses;

        String rawAround = around != null ? around.last() : null;
        String rawFirst;
        List<String> rawFirstParams;
        if (around != null && around.first() != null) {
            rawFirst = base.getRawFirst() != null ? base.getRawFirst() + " " + around.first() : around.first();
            // T-UpdateSetSqlConcat：first 片段合并后来源同序拼接（base 的在前）
            rawFirstParams = new ArrayList<>(base.getRawFirstParams());
            rawFirstParams.addAll(around.firstParams());
        } else {
            rawFirst = base.getRawFirst();
            rawFirstParams = base.getRawFirstParams();
        }

        // D285/D290：解析失败的结构方法进同一条红字（与 unparsedSets / 未识别方法同池，去重保序）
        // D291：清单取**共享 sink 的当前内容**而不是 base.getUnknownMethods()——后者是主链解析
        // 结束时的快照，子语句（selectSub/union/from）在那之后才写进 sink。
        List<String> unknownMethods = new ArrayList<>(unknownSink);
        for (String label : parseFailures) {
            if (!unknownMethods.contains(label)) unknownMethods.add(label);
        }

        return new SelectStatement(
                base.getTable(),
                selectColumns,
                mainAlias,
                joins,
                base.getDistinct(),
                base.getConditions(),
                base.getGroupBy(),
                base.getHaving(),
                base.getOrderBy(),
                base.getLimit(),
                rawFirst,
                rawAround,
                rawFirstParams,
                around != null ? around.lastParams() : List.of(),
                base.getComment(),
                unions,
                fromSubQuery,
                fillClausesOrNull,
                unknownMethods
        );
    }

    /** 查找 setAlias("x") 调用首参的字面量 unquoted（无则返回 null）。 */
    private static String findSetAlias(WrapperChain chain) {
        for (WrapperCall c : chain.getCalls()) {
            if (SET_ALIAS.equals(c.getMethodName())) {
                SqlValue v = WrapperConverterKt.asValue(argAt(c.getArgs(), 0));
                if (v instanceof SqlValue.Literal lit) return lit.getUnquoted();
            }
        }
        return null;
    }

    /**
     * union / unionAll → UNION (子查询)。
     *
     * <p>D291：子链的未识别方法写进父收集器 unknownSink；子解析按 silentFamily（父家族）判定静默，
     * 否则嵌套链的 NESTED 类型会让 selectAll 这类 MPJ 自有方法被误报。</p>
     */
    private UnionClause parseUnion(WrapperCall call, LinkedHashSet<String> unknownSink, WrapperType silentFamily) {
        WrapperArg.EntityRefArg subTable = argAt(call.getArgs(), 0) instanceof WrapperArg.EntityRefArg e ? e : null;
        if (subTable == null) return null;
        WrapperArg.NestedArg nested = argAt(call.getArgs(), 1) instanceof WrapperArg.NestedArg n ? n : null;
        if (nested == null) return null;
        SelectStatement subStatement = new QueryWrapperParser(subTable.getTableInfo(), null, PsiDialect.currentDialect(), unknownSink, silentFamily)
                .parse(nested.getChain());
        String keyword = "unionAll".equals(call.getMethodName()) ? "UNION ALL" : "UNION";
        // T-UpdateSetSqlConcat：子语句的占位符来源随子句一起带出（渲染点按序登记，否则主语句后面的参数错位）
        GeneratedSql generated = SqlGenerator.generateWithParams(subStatement, true);
        return new UnionClause(keyword, generated.getSql(), generated.getUnresolvedParams());
    }

    /** from(子查询主表) → 主表替换为子查询，返回 FromSubQuery（子查询 SQL + 外层别名，D291 带 params）。 */
    private FromSubQuery parseFrom(WrapperCall call, TableInfo table, String outerAlias,
                                           LinkedHashSet<String> unknownSink, WrapperType silentFamily) {
        WrapperArg.NestedArg nested = argAt(call.getArgs(), 0) instanceof WrapperArg.NestedArg n ? n : null;
        if (nested == null) return null;
        String subAlias = null;
        for (WrapperCall c : nested.getChain().getCalls()) {
            if (SET_ALIAS.equals(c.getMethodName())) {
                SqlValue v = WrapperConverterKt.asValue(argAt(c.getArgs(), 0));
                if (v instanceof SqlValue.Literal lit) { subAlias = lit.getUnquoted(); break; }
            }
        }
        if (subAlias == null) subAlias = "tb";
        // D291：子链写父收集器 + 继承父家族静默（同 parseUnion）
        SelectStatement subStatement = new QueryWrapperParser(table, subAlias, PsiDialect.currentDialect(), unknownSink, silentFamily)
                .parse(nested.getChain());
        SelectStatement subStatementWithAlias = copyWithTableAlias(subStatement, subAlias);
        // D291：子查询的占位符来源随结果一起带出（FROM 位渲染点按序登记，否则 WHERE 的参数整体错位）
        GeneratedSql generated = SqlGenerator.INSTANCE.generateWithParams(subStatementWithAlias, true);
        return new FromSubQuery(generated.getSql(), outerAlias, generated.getUnresolvedParams());
    }

    /**
     * around 解析：双字符串片段或模板形态。
     *
     * <ul>
     *   <li>双字符串片段形态：模板不含 {@code {i}} 占位、双参且第二参为 SQL 片段 → first/last 各带来源</li>
     *   <li>模板形态 {@code around("sql {0}", v, ...)}（任务规约兼容）：模板 + {@code {i}} 绑定参数替换
     *       （复用 {@link #renderJoinSql} 思路），first=null、last=替换结果</li>
     * </ul>
     */
    private AroundFragment parseAround(WrapperCall call) {
        // T-UpdateSetSqlConcat：片段位取 asSqlFragment；来源随片段带出（渲染点按序登记）
        SqlFragment first = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 0));
        if (first == null) return null;
        // 双字符串片段形态：模板不含 {i} 占位、双参且第二参为 SQL 片段
        if (!first.getText().contains("{") && call.getArgs().size() == 2) {
            SqlFragment second = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), 1));
            if (second != null) {
                return new AroundFragment(first.getText(), first.getParams(), second.getText(), second.getParams());
            }
        }
        // 模板形态：模板 + {i} 绑定参数替换
        SqlFragment rendered = renderJoinSql(first, call.getArgs().size() > 1 ? call.getArgs().subList(1, call.getArgs().size()) : java.util.List.of());
        return new AroundFragment(null, List.of(), rendered.getText(), rendered.getParams());
    }

    /** `around` 解析产物（T-UpdateSetSqlConcat：文本与占位符来源成对携带）。 */
    private record AroundFragment(String first, List<String> firstParams, String last, List<String> lastParams) {
    }

    /** 解析 fill 调用 → FillClause（MPJ 1.5.1+）。 */
    private FillClause parseFill(WrapperCall call, Map<String, TableInfo> aliasToTable) {
        List<WrapperArg> args = call.getArgs();
        if (args.size() < 2) return null;
        WrapperArg.ColumnArg fieldColumnArg = argAt(args, 0) instanceof WrapperArg.ColumnArg ca ? ca : null;
        if (fieldColumnArg == null) return null;

        WrapperArg tagFieldArg = argAt(args, 1);
        TableInfo childTable;
        String childAlias;
        String tagField;
        if (tagFieldArg instanceof WrapperArg.ColumnArg ca) {
            String lookupAlias = ca.getColumn().getTableAlias();
            if (lookupAlias == null) return null;
            TableInfo ti = aliasToTable.get(lookupAlias);
            if (ti == null) return null;
            childTable = ti;
            // D311：fill 内部新建独立 wrapper，渲染别名恒为 ConfigProperties.tableAlias 默认值 "t"，
            // 不复用 join 的显式别名（也不是类名首字母小写）。lookupAlias 只用于定位关联表。
            childAlias = WrapperConverterKt.MpjDefaultJoinAlias.PREFIX;
            tagField = ca.getColumn().getColumnName();
        } else if (tagFieldArg instanceof WrapperArg.EntityRefArg er) {
            // D294：MPJ 官方 3 参形态 fill(SFunction field, Class<X> oneClass, SFunction tagField)
            // ——关联表以实体类字面量传入，直接取 PSI 解析出的 TableInfo。
            childTable = er.getTableInfo();
            if (childTable.getColumns().isEmpty()) return null;
            childAlias = WrapperConverterKt.MpjDefaultJoinAlias.PREFIX;
            WrapperArg tagFieldCol = argAt(args, 2);
            if (!(tagFieldCol instanceof WrapperArg.ColumnArg ca)) return null;
            tagField = ca.getColumn().getColumnName();
        } else {
            // ValueArg（字符串列名）无实体上下文，无法推断关联表（文档化边界）
            return null;
        }

        Integer limit = null;
        Boolean condition = null;
        SqlValue data = null;
        switch (args.size()) {
            case 2, 3 -> { /* 形态 1/2：无可选参数 */ }
            case 4 -> {
                WrapperArg arg3 = argAt(args, 3);
                SqlValue value3 = arg3 instanceof WrapperArg.ValueArg va ? va.getValue() : null;
                if (value3 instanceof SqlValue.Literal lit) {
                    Integer li = parseIntOrNull(lit.getUnquoted());
                    if (li != null) limit = li;
                    else if ("true".equals(lit.getUnquoted()) || "false".equals(lit.getUnquoted())) {
                        condition = parseBooleanStrictOrNull(lit.getUnquoted());
                    } else data = WrapperConverterKt.asValue(arg3);
                } else {
                    data = WrapperConverterKt.asValue(arg3);
                }
            }
            case 5 -> {
                SqlValue value3 = argAt(args, 3) instanceof WrapperArg.ValueArg va ? va.getValue() : null;
                if (value3 instanceof SqlValue.Literal lit && parseIntOrNull(lit.getUnquoted()) != null) {
                    limit = parseIntOrNull(lit.getUnquoted());
                }
                data = WrapperConverterKt.asValue(argAt(args, 4));
            }
            default -> { /* 6+ 形态：仅取前 5 参语义 */ }
        }

        if (Boolean.FALSE.equals(condition)) return null;

        List<ColumnRef> selectColumns = new ArrayList<>();
        for (ColumnInfo col : childTable.getColumns()) {
            selectColumns.add(new ColumnRef(childAlias, col.getColumnName(), null, null, null, null, null));
        }
        return new FillClause(childTable, childAlias, selectColumns, tagField, limit, condition, data);
    }

    /**
     * 构建关联表别名 → TableInfo 映射。
     *
     * <p>D311：别名改由 assignMpjJoinAliases 统一分配（显式别名优先，否则 {@code t} + MPJ 全局表序号），
     * 与 parseJoin / FROM 侧读<b>同一份</b> MpjJoinAliases——此前这里与 parseJoin 各算一份
     * 「类名首字母小写」，既与 MPJ 真实 SQL 不符，也存在两处漂移风险。</p>
     */
    private Map<String, TableInfo> buildAliasToTable(WrapperConverterKt.MpjJoinAliases aliases) {
        return aliases.getAliasToTable();
    }

    /**
     * T-MpjColAlias：委托 QueryWrapperParser 前重写调用树中的列别名归属——lambda 列接收者
     * 实体类命中 join 关联映射（classToAlias）且非主实体类时，把 ColumnArg 列的 tableAlias
     * 预置为 join 别名；解析器 columnPrefix（withTableAlias 仅空别名补前缀）保留既有归属，
     * select/条件/orderBy/聚合全部列入口一并修正。
     *
     * 根因场景：`select(StationInfoEntity::getStationName)` 原被无条件补主表别名 →
     * `t.station_name`（car_device_info 无此列，执行报 1054 Unknown column）。
     * NestedArg 递归处理（and/or 嵌套 lambda 体内的关联列）；字符串列（ValueArg）已含
     * 别名原样，不触碰。
     */
    private static WrapperCall attributeJoinColumns(
            WrapperCall call, Map<String, String> classToAlias, String mainEntityClass) {
        if (classToAlias.isEmpty()) return call;
        boolean changed = false;
        List<WrapperArg> newArgs = new ArrayList<>();
        for (WrapperArg arg : call.getArgs()) {
            if (arg instanceof WrapperArg.ColumnArg columnArg) {
                ColumnRef attributed = attributeColumn(columnArg.getColumn(), classToAlias, mainEntityClass);
                if (attributed != columnArg.getColumn()) {
                    changed = true;
                    newArgs.add(new WrapperArg.ColumnArg(attributed));
                } else {
                    newArgs.add(arg);
                }
            } else if (arg instanceof WrapperArg.NestedArg nestedArg) {
                WrapperChain oldChain = nestedArg.getChain();
                List<WrapperCall> newCalls = new ArrayList<>();
                for (WrapperCall inner : oldChain.getCalls()) {
                    newCalls.add(attributeJoinColumns(inner, classToAlias, mainEntityClass));
                }
                if (!newCalls.equals(oldChain.getCalls())) {
                    changed = true;
                    newArgs.add(new WrapperArg.NestedArg(new WrapperChain(
                            oldChain.getWrapperType(), oldChain.getEntityClass(), newCalls,
                            oldChain.getConstructorAlias(), oldChain.isDeleteConsumed(), oldChain.isCountConsumed(),
                            oldChain.isExistsConsumed(), oldChain.isUpdateEntityConsumed(), oldChain.getPageLimit())));
                } else {
                    newArgs.add(arg);
                }
            } else if (arg instanceof WrapperArg.FuncArg funcArg) {
                List<ColumnRef> cols = new ArrayList<>();
                boolean colsChanged = false;
                for (ColumnRef col : funcArg.getColumns()) {
                    ColumnRef attributed = attributeColumn(col, classToAlias, mainEntityClass);
                    if (attributed != col) colsChanged = true;
                    cols.add(attributed);
                }
                if (colsChanged) {
                    changed = true;
                    newArgs.add(funcArg.copy(cols, funcArg.getValues()));
                } else {
                    newArgs.add(arg);
                }
            } else {
                newArgs.add(arg);
            }
        }
        return changed ? call.copy(call.getMethodName(), newArgs) : call;
    }

    /** 单列归属：仅无别名 lambda 列、接收者实体类 ≠ 主实体类、且命中 join 映射时改写（self-join 主列保主表）。 */
    private static ColumnRef attributeColumn(ColumnRef column, Map<String, String> classToAlias, String mainEntityClass) {
        String receiver = column.getEntityClass();
        if (receiver == null) return column;
        if (column.getTableAlias() != null) return column;
        if (receiver.equals(mainEntityClass)) return column;
        String alias = classToAlias.get(receiver);
        if (alias == null) return column;
        return column.copy(alias, column.getColumnName(), column.getAlias(), column.getFunction(),
                column.getRawExpr(), column.getEntityClass(), column.getType());
    }

    /**
     * 解析 selectSub → 子查询列。
     *
     * <p>D291：子链写父收集器 unknownSink、按 silentFamily 判静默、占位符来源挂到
     * ColumnRef.rawParams（SELECT 列表渲染点按序登记，否则 WHERE 的参数整体错位）。</p>
     */
    private List<ColumnRef> parseSelectSub(WrapperCall call, LinkedHashSet<String> unknownSink, WrapperType silentFamily) {
        WrapperArg.EntityRefArg subTableArg = argAt(call.getArgs(), 0) instanceof WrapperArg.EntityRefArg e ? e : null;
        if (subTableArg == null) return List.of();
        WrapperArg.NestedArg nested = argAt(call.getArgs(), 1) instanceof WrapperArg.NestedArg n ? n : null;
        if (nested == null) return List.of();
        String alias = null;
        WrapperArg arg2 = argAt(call.getArgs(), 2);
        if (arg2 instanceof WrapperArg.AliasArg aa) alias = aa.getPropertyName();
        else if (arg2 instanceof WrapperArg.ColumnArg ca) alias = ca.getColumn().getColumnName();
        else if (arg2 instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) alias = lit.getUnquoted();
        }
        if (alias == null) return List.of();
        SelectStatement subStatement = new QueryWrapperParser(subTableArg.getTableInfo(), null, PsiDialect.currentDialect(), unknownSink, silentFamily)
                .parse(nested.getChain());
        GeneratedSql subGenerated = SqlGenerator.generateWithParams(subStatement, true);
        String subSql = subGenerated.getSql();
        return List.of(new ColumnRef(null, subSql, alias, null, "(" + subSql + ")", null, null, subGenerated.getUnresolvedParams()));
    }

    /** 解析 selectAs → 带别名的列。 */
    private ColumnRef parseSelectAs(WrapperCall call, String mainAlias, Map<String, String> classToAlias) {
        WrapperArg arg0 = argAt(call.getArgs(), 0);
        ColumnRef column = null;
        if (arg0 instanceof WrapperArg.ColumnArg ca) column = ca.getColumn();
        else if (arg0 instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) column = new ColumnRef(null, lit.getUnquoted(), null, null, null, null, null);
        }
        if (column == null) return null;

        String colType = null;
        String alias = null;
        WrapperArg arg1 = argAt(call.getArgs(), 1);
        if (arg1 instanceof WrapperArg.AliasArg aa) { colType = aa.getReturnType(); alias = aa.getPropertyName(); }
        else if (arg1 instanceof WrapperArg.ColumnArg ca) alias = ca.getColumn().getColumnName();
        else if (arg1 instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) alias = lit.getUnquoted();
        }
        if (alias == null) return null;

        String tableAlias;
        if (arg0 instanceof WrapperArg.ValueArg && column.getColumnName().contains(".")) {
            tableAlias = null;
        } else if (column.getEntityClass() != null && classToAlias.containsKey(column.getEntityClass())) {
            tableAlias = classToAlias.get(column.getEntityClass());
        } else {
            tableAlias = mainAlias;
        }
        return new ColumnRef(tableAlias, column.getColumnName(), alias, null, null, null, colType);
    }

    /**
     * 解析 join → 联表子句（支持 6 种 ON 形态）。
     *
     * <p>⚠️ T-A47（2026-10-12）：常见写法里 ON 两侧是「关联表字段 / 主表字段」，但这不是 MPJ 语义——
     * MPJ 对 ON 两侧的列<b>各自按列自己的实体类</b>定别名。凡能识别出去重实体类的列，别名一律经
     * {@link #onColumnAlias} 解析（查不到才回落默认值）。显式右别名（{@code leftJoin(Class, "别名", 左列,
     * "右别名", 右列)} 形态）不受影响。</p>
     */
    private JoinClause parseJoin(WrapperCall call, String mainAlias, Project project,
                                 Map<String, String> classToAlias, WrapperConverterKt.MpjJoinAliases aliases) {
        JoinType type;
        switch (call.getMethodName()) {
            case "leftJoin" -> type = JoinType.LEFT;
            case "innerJoin" -> type = JoinType.INNER;
            case "rightJoin" -> type = JoinType.RIGHT;
            case "fullJoin" -> type = JoinType.FULL;
            // 自定义关键字：实际连接词来自首参（customKeyword 覆盖 type），type 只是占位
            case "join" -> type = JoinType.INNER;
            // D284：**不再兜底猜类型**。调用方已按 JOIN_METHODS 过滤，走到这里说明名字不在集合内——
            // 返回 null 由调用方（convert 的 parseFailures）留痕，不猜测。
            default -> {
                return null;
            }
        }
        List<WrapperArg> args = call.getArgs();

        // 6. 自定义关键字 join：join("FULL JOIN", condition, "address t1 on ..."[, args])
        if ("join".equals(call.getMethodName())) {
            String keyword = literalUnquoted(argAt(args, 0));
            if (keyword == null) return null;
            // T-UpdateSetSqlConcat：片段位取 asSqlFragment 并带来源（join 里的 `?` 须按序登记）
            SqlFragment joinSql = WrapperConverterKt.asSqlFragment(argAt(args, 2));
            if (joinSql == null) return null;
            SqlFragment rendered = renderJoinSql(joinSql, args.size() > 3 ? args.subList(3, args.size()) : java.util.List.of());
            return new JoinClause(type, "", "", List.of(),
                    rendered.getText(), keyword, null, null, rendered.getParams());
        }

        // 5. 字符串 SQL join：leftJoin("address t1 on ...", args) /
        //    leftJoin(condition, "sql"[, args])——首参为含 SQL 结构（空格/括号/{i} 占位）的 SQL 片段；
        //    纯类名（CamelCase，无空格）走下方类名降级（converter 测试手工构造形态）
        WrapperArg first = argAt(args, 0);
        if (first instanceof WrapperArg.ValueArg) {
            // T-UpdateSetSqlConcat：字符串 join 片段位取 asSqlFragment——首参含运行期段时
            // 静态结构（空格/括号/{i}）仍在，不再整段丢弃
            SqlFragment firstFragment = WrapperConverterKt.asSqlFragment(first);
            String text = firstFragment != null ? firstFragment.getText() : null;
            if (text == null) return null;
            if (!text.stripTrailing().endsWith(".class")
                    && (text.contains(" ") || text.contains("(") || text.contains("{"))) {
                int startIndex = (args.size() >= 2 && isFlagArgument(args.get(0))) ? 1 : 0;
                SqlFragment sql = WrapperConverterKt.asSqlFragment(argAt(args, startIndex));
                if (sql == null) return null;
                SqlFragment rendered = renderJoinSql(sql, args.size() > startIndex + 1 ? args.subList(startIndex + 1, args.size()) : java.util.List.of());
                return new JoinClause(type, "", "", List.of(),
                        rendered.getText(), null, null, null, rendered.getParams());
            }
        }

        // 主表推断
        TableInfo tableInfo;
        String className;
        WrapperArg arg0 = argAt(args, 0);
        if (arg0 instanceof WrapperArg.EntityRefArg e) {
            tableInfo = e.getTableInfo();
            className = e.getTableInfo().getEntityClassName();
        } else if (arg0 instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) {
                className = lit.getRaw().replaceAll("\\.class$", "").trim();
                tableInfo = null;
            } else {
                return null;
            }
        } else {
            return null;
        }
        if (className.isEmpty()) return null;

        // T-FS-04：类名兜底推断显式传调用方 project——多项目同开且项目级表配置不同时，
        // 表名修饰不再受「首个打开项目」影响（project 由 SPI 入参透传，null 时行为不变）
        String tableName = tableInfo != null ? tableInfo.getTableName() : EntityResolver.inferDecoratedTableName(className, project);
        // D311：别名优先取全链预分配值（显式别名 / MPJ 真实 `t`+序号），不再回落类名首字母小写。
        // 子查询形态（子表 MConsumer / selectCollection）另有自己的别名规则，见对应分支覆盖。
        String alias = aliases != null && aliases.aliasOf(call) != null
                ? aliases.aliasOf(call)
                : (WrapperConverterKt.explicitJoinAliasForSupport(call) != null
                    ? WrapperConverterKt.explicitJoinAliasForSupport(call)
                    : (WrapperConverterKt.MpjDefaultJoinAlias.PREFIX + 1));
        List<Condition> onConditions = new ArrayList<>();
        String logicDelete = tableInfo != null ? tableInfo.getLogicDeleteColumn() : null;

        List<WrapperArg> rest = args.size() > 1 ? args.subList(1, args.size()) : java.util.List.of();
        WrapperArg firstRest = argAt(rest, 0);

        if (args.size() == 5 && args.get(1) instanceof WrapperArg.ValueArg && args.get(2) instanceof WrapperArg.ColumnArg
                && args.get(3) instanceof WrapperArg.ValueArg && args.get(4) instanceof WrapperArg.ColumnArg) {
            // 5 参右别名：leftJoin(Class, "别名", 左列, "右别名", 右列)
            String a = literalUnquoted(args.get(1));
            if (a != null) alias = a;
            onConditions.add(new Condition.ColumnComparison(
                    withAlias(args.get(2), alias),
                    withAlias(args.get(4), literalOr(mainAlias, argAt(args, 3)))
            , null));
        } else if (args.size() == 4 && args.get(1) instanceof WrapperArg.ColumnArg && args.get(2) instanceof WrapperArg.ValueArg
                && args.get(3) instanceof WrapperArg.ColumnArg) {
            // 4 参右别名
            onConditions.add(new Condition.ColumnComparison(
                    withAlias(args.get(1), alias),
                    withAlias(args.get(3), literalOr(mainAlias, argAt(args, 2)))
            , null));
        } else if (args.size() == 4 && args.get(1) instanceof WrapperArg.ColumnArg && args.get(2) instanceof WrapperArg.ColumnArg
                && args.get(3) instanceof WrapperArg.NestedArg) {
            // ext 函数
            ColumnRef onLeft = ((WrapperArg.ColumnArg) args.get(1)).getColumn();
            ColumnRef onRight = ((WrapperArg.ColumnArg) args.get(2)).getColumn();
            onConditions.add(new Condition.ColumnComparison(
                    WrapperConverterKt.withTableAlias(onLeft, onColumnAlias(onLeft, classToAlias, alias)),
                    WrapperConverterKt.withTableAlias(onRight, onColumnAlias(onRight, classToAlias, mainAlias)), null));
            onConditions.addAll(parseOnLambda(((WrapperArg.NestedArg) args.get(3)).getChain(), alias, mainAlias, classToAlias));
        } else if (args.size() == 5 && args.get(1) instanceof WrapperArg.ValueArg && args.get(2) instanceof WrapperArg.ColumnArg
                && args.get(3) instanceof WrapperArg.ColumnArg && args.get(4) instanceof WrapperArg.NestedArg) {
            // 别名 + ext
            String a = literalUnquoted(args.get(1));
            if (a != null) alias = a;
            ColumnRef onLeft = ((WrapperArg.ColumnArg) args.get(2)).getColumn();
            ColumnRef onRight = ((WrapperArg.ColumnArg) args.get(3)).getColumn();
            onConditions.add(new Condition.ColumnComparison(
                    WrapperConverterKt.withTableAlias(onLeft, onColumnAlias(onLeft, classToAlias, alias)),
                    WrapperConverterKt.withTableAlias(onRight, onColumnAlias(onRight, classToAlias, mainAlias)), null));
            onConditions.addAll(parseOnLambda(((WrapperArg.NestedArg) args.get(4)).getChain(), alias, mainAlias, classToAlias));
        } else if (args.size() == 4 && args.get(1) instanceof WrapperArg.NestedArg && args.get(2) instanceof WrapperArg.ColumnArg
                && args.get(3) instanceof WrapperArg.ColumnArg) {
            // 子表 MConsumer 子查询
            TableInfo childTable = tableInfo;
            if (childTable == null) return null;
            WrapperChain subChain = ((WrapperArg.NestedArg) args.get(1)).getChain();
            String subAlias = null;
            for (WrapperCall c : subChain.getCalls()) {
                if (SET_ALIAS.equals(c.getMethodName())) {
                    SqlValue v = WrapperConverterKt.asValue(argAt(c.getArgs(), 0));
                    if (v instanceof SqlValue.Literal lit) { subAlias = lit.getUnquoted(); break; }
                }
            }
            // D311：对齐 MPJ 真实渲染（1.5.8 探针实测）——
            //   leftJoin(C.class, t -> t.selectAll(), 左, 右)
            //     → LEFT JOIN (SELECT t.id ... FROM user_c t) t1 ON ...
            //   子查询内别名走 fromInstance 的 ConfigProperties.tableAlias（"t"，不带序号），
            //   外层别名走本 join 的序号（t1）；lambda 内 setAlias("tt") 只改内层（外层仍是 t1）。
            if (subAlias == null) subAlias = WrapperConverterKt.MpjDefaultJoinAlias.PREFIX;
            String outerAlias = aliases != null && aliases.aliasOf(call) != null
                    ? aliases.aliasOf(call)
                    : (WrapperConverterKt.MpjDefaultJoinAlias.PREFIX + 1);
            SelectStatement subStatement = new QueryWrapperParser(childTable, subAlias).parse(subChain);
            SelectStatement subStatementWithAlias = copyWithTableAlias(subStatement, subAlias);
            tableName = "(" + SqlGenerator.INSTANCE.generate(subStatementWithAlias, true, MySqlDialect.INSTANCE, null) + ")";
            alias = outerAlias;
            logicDelete = null;
            ColumnRef onRight = ((WrapperArg.ColumnArg) args.get(3)).getColumn();
            onConditions.add(new Condition.ColumnComparison(
                    WrapperConverterKt.withTableAlias(((WrapperArg.ColumnArg) args.get(2)).getColumn(), outerAlias),
                    WrapperConverterKt.withTableAlias(onRight, onColumnAlias(onRight, classToAlias, mainAlias)), null));
        } else if (firstRest instanceof WrapperArg.NestedArg na) {
            // 4. lambda ON
            onConditions.addAll(parseOnLambda(na.getChain(), alias, mainAlias, classToAlias));
        } else {
            int index = 0;
            if (firstRest instanceof WrapperArg.ValueArg va) {
                SqlValue v = va.getValue();
                String aliasText = v instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
                if (aliasText != null && !aliasText.isEmpty()) {
                    alias = aliasText;
                    index = 1;
                }
            }
            WrapperArg aliasNext = argAt(rest, index);
            if (aliasNext instanceof WrapperArg.NestedArg na) {
                onConditions.addAll(parseOnLambda(na.getChain(), alias, mainAlias, classToAlias));
            } else if (aliasNext instanceof WrapperArg.OnConditionArg oca) {
                List<WrapperArg> tailArgs = rest.size() > index ? rest.subList(index, rest.size()) : java.util.Collections.emptyList();
                for (WrapperArg restArg : tailArgs) {
                    if (restArg instanceof WrapperArg.OnConditionArg oc) {
                        onConditions.add(new Condition.ColumnComparison(
                                WrapperConverterKt.withTableAlias(oc.getLeft(), onColumnAlias(oc.getLeft(), classToAlias, mainAlias)),
                                WrapperConverterKt.withTableAlias(oc.getRight(), onColumnAlias(oc.getRight(), classToAlias, alias))
                        , null));
                    }
                }
            } else {
                WrapperArg.ColumnArg left = argAt(rest, index) instanceof WrapperArg.ColumnArg ca ? ca : null;
                WrapperArg.ColumnArg right = argAt(rest, index + 1) instanceof WrapperArg.ColumnArg ca ? ca : null;
                if (left != null && right != null) {
                    onConditions.add(new Condition.ColumnComparison(
                            WrapperConverterKt.withTableAlias(left.getColumn(), onColumnAlias(left.getColumn(), classToAlias, alias)),
                            WrapperConverterKt.withTableAlias(right.getColumn(), onColumnAlias(right.getColumn(), classToAlias, mainAlias))
                    , null));
                }
            }
        }

        return new JoinClause(type, tableName, alias, onConditions, null, null, logicDelete, tableInfo);
    }

    /**
     * T-A47：ON 条件里列的表别名——<b>优先按列自己的实体类</b>在链内别名表里查，查不到再回落 {@code fallback}。
     *
     * <p>对齐 MPJ 真实行为（1.5.8 {@code JoinAbstractLambdaWrapper.columnToString}）：先
     * {@code LambdaUtils.getEntityClass(column)}，再按该类查前缀（{@code tableList.getPrefix(index, clazz, false)}）——
     * <b>与「是不是主表」无关</b>。</p>
     *
     * <p>修复前的写法把 ON 右侧列一律按主表别名渲染，于是
     * {@code rightJoin(AreaDO.class, AreaDO::getId, AddressDO::getAreaId)} 渲染成 {@code areaDO.id = t.area_id}，
     * 而 MPJ 真实执行的是 {@code areaDO.id = addressDO.area_id}——预览 SQL 与执行 SQL 不一致，该句还直接报
     * {@code [42S22][1054] Unknown column 't.area_id' in 'on clause'}（2026-10-12 录制 A13 时实测）。</p>
     *
     * <p>兼容性：{@code ColumnRef.entityClass} 为空（PSI 未解析出接收者，例如手工构造的链）时逐字节回落到
     * 修复前行为；实体类就是主实体（不在 join 别名表内）时同样回落 {@code fallback}，故常见写法结果不变。
     * 该值可能是简单类名或全限定名，两种形状都查一遍。</p>
     */
    private static String onColumnAlias(ColumnRef column, Map<String, String> classToAlias, String fallback) {
        String raw = column.getEntityClass() != null ? column.getEntityClass().trim() : "";
        if (raw.isEmpty()) return fallback;
        String alias = classToAlias.get(raw);
        if (alias == null) {
            alias = classToAlias.get(raw.substring(raw.lastIndexOf('.') + 1));
        }
        return alias != null ? alias : fallback;
    }

    /**
     * 字符串 join 的 `{i}` 绑定参数替换（官方示例：`leftJoin("(select ... where addr.id = {0})", 1)`）。
     *
     * <p>T-UpdateSetSqlConcat：统一走 {@link WrapperConverterKt#renderSqlFragment}——替换 `{i}` 的同时按序登记
     * 占位符来源，否则 join 里的 `?` 会占用后面条件的参数位。</p>
     */
    private SqlFragment renderJoinSql(SqlFragment template, List<WrapperArg> values) {
        List<SqlValue> bindings = new ArrayList<>();
        for (WrapperArg value : values) {
            bindings.add(WrapperConverterKt.asValue(value));
        }
        return WrapperConverterKt.renderSqlFragment(template, bindings);
    }

    /** 首参是否为布尔条件前缀；列引用（ColumnArg）恒为列。 */
    private static boolean isFlagArgument(WrapperArg arg) {
        if (arg instanceof WrapperArg.ColumnArg) return false;
        SqlValue value = WrapperConverterKt.asValue(arg);
        // T-UpdateSetSqlConcat：带片段形态的运行期实参是 SQL 片段（`leftJoin("... " + x, ...)`），
        // 不是布尔前缀——否则片段会被当 flag 吞掉，真正的片段位被错取成第二参
        if (value instanceof SqlValue.Placeholder && WrapperConverterKt.asSqlFragment(arg) != null) return false;
        if (value instanceof SqlValue.Literal lit) {
            return "true".equals(lit.getUnquoted()) || "false".equals(lit.getUnquoted());
        }
        return value instanceof SqlValue.Placeholder;
    }

    /** 解析 lambda ON（leftJoin(Class, on -> on.eq(...))）。 */
    private List<Condition> parseOnLambda(WrapperChain chain, String alias, String mainAlias,
                                          Map<String, String> classToAlias) {
        List<Condition> result = new ArrayList<>();
        for (WrapperCall call : chain.getCalls()) {
            switch (call.getMethodName()) {
                case "eq", "ne" -> {
                    WrapperArg left = argAt(call.getArgs(), 0);
                    ColumnRef leftCol = null;
                    if (left instanceof WrapperArg.ColumnArg ca) {
                        // T-A47：ON 内的列一律**按列自己的实体类**定别名（MPJ 真实行为），
                        // 查不到才回落关联表别名 / 主表别名
                        leftCol = WrapperConverterKt.withTableAlias(ca.getColumn(),
                                onColumnAlias(ca.getColumn(), classToAlias, alias));
                    } else if (left instanceof WrapperArg.ValueArg va) {
                        SqlValue v = va.getValue();
                        if (v instanceof SqlValue.Literal lit) {
                            leftCol = new ColumnRef(null, lit.getUnquoted(), null, null, null, null, null);
                        }
                    }
                    if (leftCol == null) continue;
                    WrapperArg right = argAt(call.getArgs(), 1);
                    if (right instanceof WrapperArg.ColumnArg ca) {
                        result.add(new Condition.ColumnComparison(leftCol,
                                WrapperConverterKt.withTableAlias(ca.getColumn(),
                                        onColumnAlias(ca.getColumn(), classToAlias, mainAlias)), null));
                    } else if (right instanceof WrapperArg.ValueArg va) {
                        SqlValue lit = va.getValue();
                        if (lit instanceof SqlValue.Literal l && l.getUnquoted().contains(".")) {
                            result.add(new Condition.ColumnComparison(leftCol,
                                    new ColumnRef(null, l.getUnquoted(), null, null, null, null, null), null));
                        } else {
                            SqlValue value = WrapperConverterKt.asValue(right);
                            if (value == null) continue;
                            result.add(new Condition.Simple(leftCol, "ne".equals(call.getMethodName()) ? "<>" : "=", value, null));
                        }
                    } else {
                        SqlValue value = right != null ? WrapperConverterKt.asValue(right) : null;
                        if (value == null) continue;
                        result.add(new Condition.Simple(leftCol, "ne".equals(call.getMethodName()) ? "<>" : "=", value, null));
                    }
                }
                case "apply" -> {
                    SqlValue raw = WrapperConverterKt.asValue(argAt(call.getArgs(), 0));
                    if (raw instanceof SqlValue.Literal lit) result.add(new Condition.Raw(lit.getUnquoted(), null));
                }
                default -> { /* ignore */ }
            }
        }
        return result;
    }

    /** 解析 selectAsClass（取两表交集字段 → 主表列 AS 属性名）。 */
    private List<ColumnRef> parseSelectAsClass(WrapperCall call, String mainAlias) {
        WrapperArg.EntityRefArg source = argAt(call.getArgs(), 0) instanceof WrapperArg.EntityRefArg e ? e : null;
        if (source == null) return List.of();
        WrapperArg.EntityRefArg target = argAt(call.getArgs(), 1) instanceof WrapperArg.EntityRefArg e ? e : null;
        if (target == null) return List.of();
        Set<String> targetFields = new HashSet<>();
        for (ColumnInfo col : target.getTableInfo().getColumns()) targetFields.add(col.getFieldName());
        List<ColumnRef> result = new ArrayList<>();
        for (ColumnInfo col : source.getTableInfo().getColumns()) {
            if (targetFields.contains(col.getFieldName())) {
                result.add(new ColumnRef(mainAlias, col.getColumnName(), col.getFieldName(), null, null, null, null));
            }
        }
        return result;
    }

    /**
     * 解析 selectAll → 全列展开。
     *
     * <ul>
     *   <li>无参 {@code selectAll()} → 主表全列（MPJLambdaQueryWrapper.java:222-224：selectAll(getEntityClass())）</li>
     *   <li>{@code selectAll(Class)} → <b>传入实体</b>的全列，前缀取该实体的 join 别名（D303）</li>
     *   <li>{@code selectAll(Class, "prefix")} → 传入实体全列 + 别名前缀（官方 SelectNormal(..., true, prefix)）</li>
     * </ul>
     *
     * <p>D303：首参解析为实体引用（EntityRefArg）的形态委托共享实现 expandSelectAll，
     * 联表实体的别名取 classToAlias 的 join 别名而非主表别名；exclude 变长尾参由本处剔除。
     * 首参不是实体引用（类名字面量 / 运行期变量）时沿用既有主表全列口径。</p>
     */
    private List<ColumnRef> parseSelectAll(WrapperCall call, String mainAlias, TableInfo table,
                                           Map<String, String> classToAlias) {
        List<WrapperArg> args = call.getArgs();
        WrapperArg entityArg = args.isEmpty() ? null : args.get(0);
        if (entityArg instanceof WrapperArg.EntityRefArg) {
            String entityAlias = classToAlias.get(((WrapperArg.EntityRefArg) entityArg).getTableInfo().getEntityClassName());
            List<ColumnRef> expanded = WrapperConverterKt.expandSelectAll(call, table, entityAlias != null ? entityAlias : mainAlias);
            if (expanded != null) {
                // 官方 exclude 是变长 SFunction 尾参：selectAll(Class, exclude...) 从第 2 参起、
                // selectAll(Class, prefix, exclude...) 从第 3 参起。
                SqlValue secondValue = WrapperConverterKt.asValue(argAt(args, 1));
                boolean prefixPresent = secondValue instanceof SqlValue.Literal lit
                        && lit.getUnquoted() != null && !lit.getUnquoted().isBlank();
                int excludeStart = prefixPresent ? 2 : 1;
                Set<String> exclude = new HashSet<>();
                List<WrapperArg> rest = args.size() > excludeStart ? args.subList(excludeStart, args.size()) : List.of();
                for (WrapperArg a : rest) {
                    ColumnRef col = WrapperConverterKt.asColumn(a);
                    if (col != null) exclude.add(col.getColumnName());
                }
                List<ColumnRef> filtered = new ArrayList<>();
                for (ColumnRef col : expanded) {
                    if (!exclude.contains(col.getColumnName())) filtered.add(col);
                }
                return filtered;
            }
        }
        WrapperArg second = argAt(args, 1);
        String prefix = null;
        SqlValue sv = WrapperConverterKt.asValue(second);
        if (sv instanceof SqlValue.Literal lit) {
            String unquoted = lit.getUnquoted();
            if (!unquoted.trim().endsWith(".class")) prefix = unquoted;
        }
        int excludeStart = prefix != null ? 2 : 1;
        Set<String> exclude = new HashSet<>();
        // Kotlin drop(n) 语义：入参不足 n 个时返回空表（subList 会越界）
        List<WrapperArg> rest = args.size() > excludeStart ? args.subList(excludeStart, args.size()) : List.of();
        for (WrapperArg a : rest) {
            ColumnRef col = WrapperConverterKt.asColumn(a);
            if (col != null) exclude.add(col.getColumnName());
        }
        List<ColumnRef> result = new ArrayList<>();
        for (String cn : table.getAllColumnNames()) {
            if (!exclude.contains(cn)) {
                result.add(new ColumnRef(mainAlias, prefix != null ? prefix + cn : cn, null, null, null, null, null));
            }
        }
        return result;
    }

    /**
     * D290：selectCollection 是否为 <b>free 形态</b>（首参是 VO 方法引用、没有子表类）。
     *
     * <p>MPJ 的自由映射重载 {@code selectCollection(SFunction dtoField, MFunction<MybatisLabelFree.Builder>)}
     * 只登记结果映射标签，<b>不产生 SQL</b>（子表不可知，文档化边界）。所以它既不该进
     * 「解析处理集」，也不该进「失败留痕集」——两处必须用同一条判据（L117），否则 free 形态
     * 会被报成「selectCollection 解析失败」的误报红字。</p>
     */
    private static boolean isFreeFormCollection(WrapperCall call) {
        WrapperArg first = argAt(call.getArgs(), 0);
        return first instanceof WrapperArg.ColumnArg || first instanceof WrapperArg.AliasArg;
    }

    /**
     * D290：fill 调用的第 4 参是否为 {@code false} 字面量（{@code fill(field, tagField, mapperTagField, false)}）。
     *
     * <p>MPJ 语义：condition=false 时该次 fill 被禁用——与 {@code leftJoin(false, ...)} 同档的<b>合法空语义</b>，
     * 不是解析失败。判据复用 isFalseLiteral（与 isSkippedByConditionFlag 同一实现，L117）。</p>
     */
    private static boolean isFillDisabledByCondition(WrapperCall call) {
        return call.getArgs().size() >= 4 && WrapperConverterKt.isFalseLiteral(argAt(call.getArgs(), 3));
    }

    /** 实参是否为类名字面量。 */
    private static boolean isClassNameArg(WrapperArg arg) {
        SqlValue v = WrapperConverterKt.asValue(arg);
        if (!(v instanceof SqlValue.Literal lit)) return false;
        String trimmed = lit.getUnquoted().trim();
        return trimmed.endsWith(".class") || (!trimmed.isEmpty() && Character.isUpperCase(trimmed.charAt(0))
                && !trimmed.contains(" ") && !trimmed.contains("("));
    }

    /** selectCollection 调用是否为 prefix 形态（第 1 参为字符串 prefix，第 2 参为类参）。 */
    private static boolean isPrefixForm(WrapperCall call) {
        WrapperArg arg1 = argAt(call.getArgs(), 1);
        if (arg1 instanceof WrapperArg.EntityRefArg) return true;
        return isClassNameArg(arg1);
    }

    /** selectCollection 调用对应的子表类名。 */
    private static String collectionChildClassOf(WrapperCall call) {
        WrapperArg childArg = isPrefixForm(call) ? argAt(call.getArgs(), 1) : argAt(call.getArgs(), 0);
        if (childArg instanceof WrapperArg.EntityRefArg e) return e.getTableInfo().getEntityClassName();
        SqlValue v = WrapperConverterKt.asValue(childArg);
        return v instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
    }

    /** 从 selectCollection 调用提取子表 TableInfo（EntityRefArg 优先）。 */
    private static TableInfo collectionTableInfo(WrapperCall call) {
        WrapperArg.EntityRefArg entityRef = isPrefixForm(call)
                ? (argAt(call.getArgs(), 1) instanceof WrapperArg.EntityRefArg e ? e : null)
                : (argAt(call.getArgs(), 0) instanceof WrapperArg.EntityRefArg e ? e : null);
        return entityRef != null ? entityRef.getTableInfo() : null;
    }

    /** 从 join 调用提取关联实体类名（用于去重比较）。 */
    private static String joinEntityClassName(WrapperCall call) {
        WrapperArg first = argAt(call.getArgs(), 0);
        if (first instanceof WrapperArg.EntityRefArg e) return e.getTableInfo().getEntityClassName();
        SqlValue v = WrapperConverterKt.asValue(first);
        return v instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
    }

    /** 解析 selectCollection → LEFT JOIN 子查询。 */
    private JoinClause parseCollection(WrapperCall call, List<WrapperCall> joinCalls, String mainAlias, Project project,
                                       Map<String, String> classToAlias, WrapperConverterKt.MpjJoinAliases aliases) {
        boolean prefixForm = isPrefixForm(call);
        String childClass;
        String alias;
        int mapIndex;
        if (prefixForm) {
            WrapperArg classArg = argAt(call.getArgs(), 1);
            if (classArg instanceof WrapperArg.EntityRefArg e) childClass = e.getTableInfo().getEntityClassName();
            else {
                SqlValue v = WrapperConverterKt.asValue(classArg);
                childClass = v instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
            }
            if (childClass == null) return null;
            SqlValue a = WrapperConverterKt.asValue(argAt(call.getArgs(), 0));
            alias = a instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
            if (alias == null) return null;
            mapIndex = 3;
        } else {
            WrapperArg classArg = argAt(call.getArgs(), 0);
            if (classArg instanceof WrapperArg.EntityRefArg e) childClass = e.getTableInfo().getEntityClassName();
            else {
                SqlValue v = WrapperConverterKt.asValue(classArg);
                childClass = v instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
            }
            if (childClass == null) return null;
            // D311：普通形态的对齐目标只有「同子表 leftJoin 的别名」——MPJ 真实 SQL 里 selectCollection
            // 只登记结果映射标签、不产生额外别名，实际 JOIN 别名就是那条 leftJoin 的 t+序号。
            // 没有匹配 join 时（正常 MPJ 代码不允许，官方注释「必需要调用对应的 left join」）保持既有
            // 类名兜底，不凭空发明一个链上不存在的 t 序号。
            String mappedAlias = aliases != null ? aliases.getClassToAlias().get(childClass) : null;
            alias = mappedAlias != null ? mappedAlias : lowerFirst(childClass);
            mapIndex = 2;
        }
        TableInfo childInfo = collectionTableInfo(call);
        // T-1800（Bug1 修复）：优先从 EntityRefArg 取真实 @TableName，不再仅靠 snake_case 推断。
        // 例：AddressDO(@TableName("user_address")) → EntityRefArg 直接得 user_address，避免 address_d_o。
        // T-FS-04：类名兜底推断显式传调用方 project（实体类 PSI 不可解析时按该项目读项目级表配置）
        String childTable = childInfo != null ? childInfo.getTableName() : EntityResolver.inferDecoratedTableName(childClass, project);

        String subSelect = renderCollectionSubSelect(call, childTable, alias, mapIndex, project);

        List<Condition> onConditions = new ArrayList<>();
        for (WrapperCall joinCall : joinCalls) {
            WrapperArg first = argAt(joinCall.getArgs(), 0);
            boolean match;
            if (first instanceof WrapperArg.EntityRefArg e) {
                match = e.getTableInfo().getEntityClassName().equals(childClass);
            } else {
                SqlValue v = WrapperConverterKt.asValue(first);
                match = v instanceof SqlValue.Literal lit && lit.getUnquoted().equals(childClass);
            }
            if (!match) continue;
            JoinClause joinClause = parseJoin(joinCall, mainAlias, project, classToAlias, aliases);
            if (joinClause == null) continue;
            String joinAlias = joinClause.getAlias();
            for (Condition cond : joinClause.getOnConditions()) {
                if (cond instanceof Condition.ColumnComparison cc) {
                    ColumnRef newLeft = (cc.getLeft().getTableAlias() != null && cc.getLeft().getTableAlias().equals(joinAlias))
                            ? copyColumnWithAlias(cc.getLeft(), alias) : cc.getLeft();
                    ColumnRef newRight = (cc.getRight().getTableAlias() != null && cc.getRight().getTableAlias().equals(joinAlias))
                            ? copyColumnWithAlias(cc.getRight(), alias) : cc.getRight();
                    onConditions.add(new Condition.ColumnComparison(newRight, newLeft, null));
                } else {
                    onConditions.add(cond);
                }
            }
        }

        return new JoinClause(JoinType.LEFT, "(" + subSelect + ")", alias, onConditions, null, null, null, null);
    }

    /**
     * 渲染 selectCollection 的子查询文本（递归支持嵌套 collection）。
     *
     * @param project 调用方项目（T-FS-04）：孙表类名兜底推断按该项目读项目级表配置；null = 未提供
     */
    private String renderCollectionSubSelect(WrapperCall call, String childTable, String alias, int mapIndex, Project project) {
        List<String> subColumns = new ArrayList<>();
        List<String> nestedJoins = new ArrayList<>();
        WrapperArg.NestedArg mapping = argAt(call.getArgs(), mapIndex) instanceof WrapperArg.NestedArg n ? n : null;
        if (mapping != null) {
            for (WrapperCall c : mapping.getChain().getCalls()) {
                switch (c.getMethodName()) {
                    case "id", "result" -> {
                        ColumnRef col = WrapperConverterKt.asColumn(argAt(c.getArgs(), 0));
                        if (col != null) subColumns.add(col.getColumnName());
                    }
                    case "collection" -> {
                        SqlValue gv = WrapperConverterKt.asValue(argAt(c.getArgs(), 0));
                        if (!(gv instanceof SqlValue.Literal lit)) continue;
                        String grandChild = lit.getUnquoted();
                        // T-M19.4：孙表推断走统一入口（策略 + 修饰链，全局语义）
                        // T-FS-04：类名兜底推断显式传调用方 project（同 parseJoin）
                        String grandTable = EntityResolver.inferDecoratedTableName(grandChild, project);
                        String grandAlias = lowerFirst(grandChild);
                        String grandSub = renderCollectionSubSelect(c, grandTable, grandAlias, 2, project);
                        nestedJoins.add("LEFT JOIN (" + grandSub + ") " + grandAlias
                                + " ON " + grandAlias + "." + alias + "_id = " + alias + ".id");
                    }
                    default -> { /* ignore */ }
                }
            }
        }
        if (subColumns.isEmpty()) subColumns.add("*");
        String select = "SELECT " + String.join(", ", subColumns) + " FROM " + childTable + " " + alias;
        return nestedJoins.isEmpty() ? select : select + " " + String.join(" ", nestedJoins);
    }

    /** 取列实参（ColumnArg）补别名的便捷方法。 */
    private static ColumnRef withAlias(WrapperArg arg, String alias) {
        ColumnRef column = ((WrapperArg.ColumnArg) arg).getColumn();
        return WrapperConverterKt.withTableAlias(column, alias);
    }

    /** 类名字面量取第二参字面量，否则 fallback。 */
    private static String literalOr(String fallback, WrapperArg arg) {
        String s = literalUnquoted(arg);
        return s != null ? s : fallback;
    }

    /** 列引用（替换为新别名，其余字段保持不变）。 */
    private static ColumnRef copyColumnWithAlias(ColumnRef col, String alias) {
        return new ColumnRef(alias, col.getColumnName(), col.getAlias(), col.getFunction(),
                col.getRawExpr(), col.getEntityClass(), col.getType());
    }

    /** SelectStatement 复制（仅替换主表别名，其余沿用）。 */
    private static SelectStatement copyWithTableAlias(SelectStatement stmt, String tableAlias) {
        return new SelectStatement(
                stmt.getTable(), stmt.getSelectColumns(), tableAlias, stmt.getJoins(),
                stmt.getDistinct(), stmt.getConditions(), stmt.getGroupBy(), stmt.getHaving(),
                stmt.getOrderBy(), stmt.getLimit(), stmt.getRawFirst(), stmt.getRawAround(),
                stmt.getComment(), stmt.getUnions(), stmt.getFromSubQuery(), stmt.getFillClauses());
    }

    /** 安全取列表元素（越界返回 null）。 */
    private static WrapperArg argAt(List<WrapperArg> args, int i) {
        return (i >= 0 && i < args.size()) ? args.get(i) : null;
    }

    /** 列名实参字面量 unquoted（非字面量返回 null）。 */
    private static String literalUnquoted(WrapperArg arg) {
        SqlValue v = WrapperConverterKt.asValue(arg);
        if (v instanceof SqlValue.Literal lit) return lit.getUnquoted();
        return null;
    }

    /** 类名首字母小写。 */
    private static String lowerFirst(String name) {
        if (name.isEmpty()) return name;
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    /** Integer 解析（失败返回 null）。 */
    private static Integer parseIntOrNull(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 严格布尔解析（仅 "true"/"false" 返回对应值，否则 null）。 */
    private static Boolean parseBooleanStrictOrNull(String s) {
        if ("true".equals(s)) return Boolean.TRUE;
        if ("false".equals(s)) return Boolean.FALSE;
        return null;
    }
}
