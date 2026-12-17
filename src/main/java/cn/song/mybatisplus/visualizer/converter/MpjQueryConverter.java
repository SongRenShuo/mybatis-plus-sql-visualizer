package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.JoinClause;
import cn.song.mybatisplus.visualizer.model.JoinType;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlFragment;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import com.intellij.openapi.project.Project;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MPJQueryWrapper 转换器（F-12）：字符串字段版联表 SELECT。
 *
 * <p>与 MpjLambdaConverter 的区别：列与 join 均为字符串形式，无需实体解析：</p>
 * <ul>
 *   <li>{@code select("t.id AS device_id", ...)} → SELECT 原样列</li>
 *   <li>{@code leftJoin("car_station_share_scheme_merchant_info m on m.scheme_id = t.share_scheme_id")}
 *       → JOIN 子句（内联 ON 原样透传；MPJ StringJoin 的真实签名）</li>
 *   <li>{@code leftJoin("car_station_share_scheme_merchant_info m", "m.scheme_id = t.share_scheme_id")}
 *       → JOIN 子句（表名 + 可选别名 + 独立 ON 字符串；本插件既有的预览约定）</li>
 *   <li>{@code eq("t.id", "1001")} 等条件 → 字符串列名原样（QueryWrapperParser 的 ValueArg 分支）</li>
 * </ul>
 *
 * <p>字符串列已含表别名（如 {@code t.id}），不再补前缀。</p>
 *
 * <p>联表方法全集（D284）= JOIN_METHODS：{@code leftJoin / innerJoin / rightJoin / fullJoin / join}
 * （与 MPJ StringJoin 接口逐条对齐，含自定义关键字 {@code join(keyWord, cond, sql, args)}）。
 * <b>解析失败不猜类型</b>——parseJoin 返回 null，由 convert 记入 unknownMethods（D285）。</p>
 */
public final class MpjQueryConverter implements WrapperConverter {
    /** 单例（Kotlin object 转换）。 */
    public static final MpjQueryConverter INSTANCE = new MpjQueryConverter();

    /** MPJ 主表别名惯例（字符串写法中由调用方显式使用，如 t.id）。 */
    private static final String MAIN_ALIAS = "t";

    /** D284：联表方法全集（与 MPJ StringJoin 接口对齐，含自定义关键字 join）。 */
    private static final Set<String> JOIN_METHODS = Set.of("leftJoin", "innerJoin", "rightJoin", "fullJoin", "join");

    /** 内联 SQL 判定：一个独立的 {@code on} 关键字（词边界，忽略大小写）。 */
    private static final Pattern INLINE_ON = Pattern.compile("(?i)\\bon\\b");

    private MpjQueryConverter() {
    }

    @Override
    public Set<WrapperType> getSupportedTypes() {
        return Set.of(WrapperType.MPJ_QUERY);
    }

    @Override
    public SqlStatement convert(WrapperChain chain, TableInfo table, Project project) {
        List<WrapperCall> selectCalls = new ArrayList<>();
        // D294：selectAll 此前落 parser 的 else → 命中白名单 → 静默。但 MPJ 的 selectAll(Class[, as])
        // **不是**「无参全列」——它按指定实体 + 别名前缀展开列（MPJQueryWrapper.java:243-251）。
        // 不实现就等于「SELECT 列表整段语义错、零提示」。这里与 select 一样先收集、再统一展开。
        List<WrapperCall> selectAllCalls = new ArrayList<>();
        List<WrapperCall> joinCalls = new ArrayList<>();
        List<WrapperCall> ignoreCalls = new ArrayList<>();
        List<WrapperCall> restCalls = new ArrayList<>();
        for (WrapperCall call : chain.getCalls()) {
            String m = call.getMethodName();
            if ("select".equals(m)) selectCalls.add(call);
            else if ("selectAll".equals(m)) selectAllCalls.add(call);
            else if (JOIN_METHODS.contains(m)) joinCalls.add(call);
            else if ("selectIgnore".equals(m)) ignoreCalls.add(call);
            else restCalls.add(call);
        }

        SelectStatement base = new QueryWrapperParser(table, MAIN_ALIAS)
                .parse(new WrapperChain(chain.getWrapperType(), chain.getEntityClass(), restCalls, null, false, false, false, false, null));

        // select("t.id AS device_id") 字符串列原样渲染（unquoted 去引号）
        List<ColumnRef> selectColumns = new ArrayList<>(base.getSelectColumns());
        for (WrapperCall call : selectCalls) {
            for (WrapperArg arg : call.getArgs()) {
                SqlValue v = WrapperConverterKt.asValue(arg);
                if (v instanceof SqlValue.Literal lit) {
                    selectColumns.add(new ColumnRef(null, lit.getUnquoted()));
                }
            }
        }

        // D294：selectAll(Class[, as]) 按指定实体展开列（带别名前缀）；单参用主表别名。
        // 解析不出实体时留痕——比静默产出主表全列安全。
        List<String> selectAllFailures = new ArrayList<>();
        if (!selectAllCalls.isEmpty()) {
            for (WrapperCall call : selectAllCalls) {
                List<ColumnRef> expanded = WrapperConverterKt.expandSelectAll(call, table, MAIN_ALIAS);
                if (expanded != null) {
                    selectColumns.addAll(expanded);
                } else {
                    selectAllFailures.add(WrapperConverterKt.callSummaryLabel(call));
                }
            }
        }

        // selectIgnore：仅当 selectColumns 为空（selectAll 语义，全列展开）且表有列时生效——
        // 直接产出 `全列 - 忽略列` 的显式列清单（带主表别名前缀），交由生成层原样渲染；
        // 显式 select 时忽略集合不生效（与 MPJ 语义一致）；表无列时无从剔除，保持原样（文档化边界）
        if (selectColumns.isEmpty() && !table.getColumns().isEmpty()) {
            Set<String> ignored = new HashSet<>();
            for (WrapperCall call : ignoreCalls) {
                for (WrapperArg arg : call.getArgs()) {
                    String col = ignoredColumnName(arg);
                    if (col != null) ignored.add(col);
                }
            }
            selectColumns = new ArrayList<>();
            for (String name : table.getAllColumnNames()) {
                if (!ignored.contains(name)) {
                    selectColumns.add(new ColumnRef(MAIN_ALIAS, name));
                }
            }
        }

        List<String> joinFailures = new ArrayList<>();
        List<JoinClause> joins = new ArrayList<>();
        for (WrapperCall call : joinCalls) {
            // 布尔条件前缀为 false 的 join 在 MPJ 里整条被跳过——这是**正确的空语义**，
            // 不是解析失败，绝不能留痕（否则正常代码被报成红字）。
            if (WrapperConverterKt.isSkippedByConditionFlag(call)) continue;
            // D285：解析失败的 JOIN 不能就这么消失。少一张 join = 笛卡尔积，SQL 语法照常合法，
            // 用户在面板上完全看不出「少了张表」——比少一条 WHERE 更难自查。
            // 名字带实参原文（`leftJoin(address t1)`），一条链上多个 join 才分得清是谁。
            JoinClause j = parseJoin(call);
            if (j != null) joins.add(j);
            else joinFailures.add(WrapperConverterKt.callSummaryLabel(call));
        }

        // 与 restCalls 侧收集到的未识别方法合并（同一面板红字池，去重保序）
        // D294：selectAll 解析失败也进同池（否则 SELECT 列静默退回主表全列）
        LinkedHashSet<String> unknownMethods = new LinkedHashSet<>(base.getUnknownMethods());
        unknownMethods.addAll(joinFailures);
        unknownMethods.addAll(selectAllFailures);

        return new SelectStatement(base.getTable(), selectColumns, MAIN_ALIAS, joins, base.getDistinct(),
                base.getConditions(), base.getGroupBy(), base.getHaving(), base.getOrderBy(), base.getLimit(),
                base.getRawFirst(), base.getRawAround(), base.getRawFirstParams(), base.getRawAroundParams(),
                base.getComment(), base.getUnions(), base.getFromSubQuery(), base.getFillClauses(),
                List.copyOf(unknownMethods));
    }

    /** selectIgnore 实参 → 列名（归一化）。 */
    private String ignoredColumnName(WrapperArg arg) {
        if (arg instanceof WrapperArg.ColumnArg ca) return normalizeIgnored(ca.getColumn().getColumnName());
        if (arg instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) return normalizeIgnored(lit.getUnquoted());
        }
        return null;
    }

    /** 归一化忽略列名：去空白、AS 别名后缀、主表别名前缀。 */
    private String normalizeIgnored(String name) {
        String core = name.trim();
        int as1 = core.indexOf(" AS ");
        int as2 = core.indexOf(" as ");
        int cut = -1;
        if (as1 >= 0) cut = as1;
        if (as2 >= 0 && (cut < 0 || as2 < cut)) cut = as2;
        if (cut >= 0) core = core.substring(0, cut);
        core = core.trim();
        if (core.startsWith(MAIN_ALIAS + ".")) core = core.substring((MAIN_ALIAS + ".").length());
        return core;
    }

    /**
     * 解析 join 调用 → 联表子句。<b>解析不出来就返回 null</b>（由调用方记入 unknownMethods），
     * 绝不猜一个类型出来。
     *
     * <p>四种形态（与 MPJ StringJoin 官方签名对齐）：</p>
     * <ol>
     *   <li><b>内联 SQL</b>：{@code leftJoin("address t1 on t1.user_id = t.id"[, args])}——MPJQueryWrapper
     *       的真实写法，整段原样透传（{i} 绑定参数按序替换）。首参含 {@code {} / {@code (} / 独立 on 时判定。</li>
     *   <li><b>表名 + ON 两参</b>：{@code leftJoin("address t1", "t1.user_id = t.id")}——本插件既有的预览约定。</li>
     *   <li><b>纯表名</b>：{@code leftJoin("address")}——无 ON，别名回落表名。</li>
     *   <li><b>自定义关键字</b>：{@code join(keyWord, cond, "sql {i}"[, args])} → 关键字 + 原样透传
     *      （照 MpjJoinSupport.parseJoin 形态 6 / MpjLambdaConverter.parseJoin 形态 6）。</li>
     * </ol>
     */
    private JoinClause parseJoin(WrapperCall call) {
        JoinType type;
        switch (call.getMethodName()) {
            case "leftJoin" -> type = JoinType.LEFT;
            case "innerJoin" -> type = JoinType.INNER;
            case "rightJoin" -> type = JoinType.RIGHT;
            case "fullJoin" -> type = JoinType.FULL;
            // 自定义关键字：连接词由 join 的第一参决定（见下面的 customKeyword）
            case "join" -> type = JoinType.INNER;
            // D284：兜底**不再猜 RIGHT**。猜错类型比缺 JOIN 更糟——缺 JOIN 至少还能被 D278 的
            // unknownMethods 看见；猜成 RIGHT JOIN 则是「语法合法、语义错、零提示」。
            default -> {
                return null;
            }
        }

        // 4. 自定义关键字 join：join("FULL JOIN", condition, "address t1 on ..."[, args])
        if ("join".equals(call.getMethodName())) {
            SqlValue kw = WrapperConverterKt.asValue(argAt(call.getArgs(), 0));
            String keyword = kw instanceof SqlValue.Literal lit ? lit.getUnquoted().trim() : null;
            if (keyword == null || keyword.isEmpty()) return null;
            // 条件位（布尔前缀）不是 SQL；片段位解析不出来就无法还原
            int sqlIndex = 2;
            SqlFragment fragment = WrapperConverterKt.asSqlFragment(argAt(call.getArgs(), sqlIndex));
            if (fragment == null) return null;
            List<SqlValue> bindings = new ArrayList<>();
            List<WrapperArg> rest = call.getArgs().size() > sqlIndex + 1
                    ? call.getArgs().subList(sqlIndex + 1, call.getArgs().size()) : List.of();
            for (WrapperArg a : rest) bindings.add(WrapperConverterKt.asValue(a));
            SqlFragment rendered = WrapperConverterKt.renderSqlFragment(fragment, bindings);
            return new JoinClause(type, "", "", List.of(),
                    rendered.getText(), keyword, null, null, rendered.getParams());
        }

        WrapperArg first = argAt(call.getArgs(), 0);
        SqlValue fv = WrapperConverterKt.asValue(first);
        String firstText = fv instanceof SqlValue.Literal lit ? lit.getUnquoted().trim() : null;
        if (firstText == null || firstText.isEmpty()) return null;

        // 1. 内联 SQL（真实写法）：整段原样透传，{i} 按序替换
        if (hasInlineSqlStructure(firstText)) {
            SqlFragment fragment = WrapperConverterKt.asSqlFragment(first);
            if (fragment == null) return null;
            List<SqlValue> bindings = new ArrayList<>();
            List<WrapperArg> rest = call.getArgs().size() > 1 ? call.getArgs().subList(1, call.getArgs().size()) : List.of();
            for (WrapperArg a : rest) bindings.add(WrapperConverterKt.asValue(a));
            SqlFragment rendered = WrapperConverterKt.renderSqlFragment(fragment, bindings);
            return new JoinClause(type, "", "", List.of(),
                    rendered.getText(), null, null, null, rendered.getParams());
        }

        // 2./3. 表名 [+ 别名] [+ ON 字符串]
        String[] parts = firstText.split("\\s+");
        String tableName = parts[0];
        String alias = parts.length > 1 ? parts[1] : tableName;

        SqlValue ov = WrapperConverterKt.asValue(argAt(call.getArgs(), 1));
        String onText = ov instanceof SqlValue.Literal lit ? lit.getUnquoted() : null;
        List<Condition> onConditions = onText != null && !onText.isBlank()
                ? List.of(new Condition.Raw(onText, null)) : List.of();
        return new JoinClause(type, tableName, alias, onConditions, null, null, null, null);
    }

    /**
     * 首参是否「自带 SQL 结构」（内联 ON / 子查询 / {i} 绑定参数）——是则整段原样透传。
     *
     * <p>与 MpjJoinSupport.parseJoin 形态 5 同口径（空格 / 括号 / {@code {}），额外认独立 {@code on} 关键字：
     * MPJQueryWrapper 的真实写法是 {@code leftJoin("address t1 on t1.user_id = t.id")}，ON 就在同一个字符串里。
     * 旧实现按空白 split 只取前两段，ON 整段静默丢失（JOIN 还在，退化成了无关联的笛卡尔积）。</p>
     */
    private static boolean hasInlineSqlStructure(String text) {
        return text.indexOf('(') >= 0 || text.indexOf('{') >= 0 || INLINE_ON.matcher(text).find();
    }

    private static WrapperArg argAt(List<WrapperArg> args, int i) {
        return (i >= 0 && i < args.size()) ? args.get(i) : null;
    }
}
