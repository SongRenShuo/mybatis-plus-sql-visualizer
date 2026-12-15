package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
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

/**
 * MPJLambdaQueryConverter（F-12/P17）：MPJLambdaQueryWrapper → SELECT。
 * 无联表，转换语义与 [LambdaQueryConverter] 一致（委托 [QueryWrapperParser]）。
 * T-M20-04 增补 selectIgnore（selectAll 全列展开后剔除列）。
 */
public final class MpjLambdaQueryConverter implements WrapperConverter {
    /** 单例（Kotlin object 转换）。 */
    public static final MpjLambdaQueryConverter INSTANCE = new MpjLambdaQueryConverter();

    /** MPJ 主表别名惯例（{@code selectAll(Class)} 单参形态的默认前缀）。 */
    private static final String MAIN_ALIAS = "t";

    private MpjLambdaQueryConverter() {
    }

    @Override
    public Set<WrapperType> getSupportedTypes() {
        return Set.of(WrapperType.MPJ_LAMBDA_QUERY);
    }

    @Override
    public SqlStatement convert(WrapperChain chain, TableInfo table, Project project) {
        // D294：selectAll 此前落 parser 的 else → 命中白名单 → 静默，但 MPJ 的
        // selectAll(Class[, as]) 是「按指定实体 + 别名前缀展开列」，不是无参全列
        // （MPJLambdaQueryWrapper.java:222-230）。不实现 = SELECT 列表整段语义错且零提示。
        List<WrapperCall> selectAllCalls = new ArrayList<>();
        List<WrapperCall> ignoreCalls = new ArrayList<>();
        for (WrapperCall call : chain.getCalls()) {
            if ("selectIgnore".equals(call.getMethodName())) ignoreCalls.add(call);
            else if ("selectAll".equals(call.getMethodName())) selectAllCalls.add(call);
        }
        // 无 selectIgnore 且无 selectAll：纯委托（既有行为）
        if (ignoreCalls.isEmpty() && selectAllCalls.isEmpty()) return new QueryWrapperParser(table).parse(chain);

        // 剥离 selectAll / selectIgnore 调用后委托 QueryWrapperParser（其余方法不受影响）
        List<WrapperCall> baseCalls = new ArrayList<>();
        for (WrapperCall call : chain.getCalls()) {
            if (!"selectIgnore".equals(call.getMethodName()) && !"selectAll".equals(call.getMethodName())) {
                baseCalls.add(call);
            }
        }
        SelectStatement base = new QueryWrapperParser(table).parse(new WrapperChain(chain.getWrapperType(), chain.getEntityClass(), baseCalls, null, false, false, false, false, null));

        // D294：selectAll 按指定实体展开；单参用主表别名；解析不出实体时留痕
        List<String> selectAllFailures = new ArrayList<>();
        List<ColumnRef> selectAllColumns = new ArrayList<>();
        for (WrapperCall call : selectAllCalls) {
            List<ColumnRef> expanded = WrapperConverterKt.expandSelectAll(call, table, MAIN_ALIAS);
            if (expanded != null) selectAllColumns.addAll(expanded);
            else selectAllFailures.add(WrapperConverterKt.callSummaryLabel(call));
        }

        // selectAll 与 selectIgnore **可同时出现**（MPJ 语义：selectAll 展开后 selectIgnore 剔除），
        // 所以不能在此提前 return——两者要串起来（回归防线：mpjLambdaQuery_selectIgnore从全列剔除lambda列）。
        List<ColumnRef> withSelectAllColumns = new ArrayList<>(base.getSelectColumns());
        withSelectAllColumns.addAll(selectAllColumns);
        LinkedHashSet<String> unknownMethods = new LinkedHashSet<>(base.getUnknownMethods());
        unknownMethods.addAll(selectAllFailures);
        SelectStatement withSelectAll = new SelectStatement(base.getTable(), withSelectAllColumns, base.getTableAlias(),
                base.getJoins(), base.getDistinct(), base.getConditions(), base.getGroupBy(), base.getHaving(),
                base.getOrderBy(), base.getLimit(), base.getRawFirst(), base.getRawAround(),
                base.getRawFirstParams(), base.getRawAroundParams(), base.getComment(), base.getUnions(),
                base.getFromSubQuery(), base.getFillClauses(), List.copyOf(unknownMethods));

        // selectIgnore 仅对「全列展开」形态（selectColumns 为空）生效；表无列时无从剔除（文档化边界）
        if (!withSelectAll.getSelectColumns().isEmpty() || table.getColumns().isEmpty()) return withSelectAll;

        Set<String> ignored = new HashSet<>();
        for (WrapperCall call : ignoreCalls) {
            for (WrapperArg arg : call.getArgs()) {
                String col = ignoredColumnName(arg);
                if (col != null) ignored.add(col);
            }
        }
        List<ColumnRef> newCols = new ArrayList<>();
        for (String name : table.getAllColumnNames()) {
            if (!ignored.contains(name)) newCols.add(new ColumnRef(null, name));
        }
        return new SelectStatement(withSelectAll.getTable(), newCols, withSelectAll.getTableAlias(),
                withSelectAll.getJoins(), withSelectAll.getDistinct(), withSelectAll.getConditions(),
                withSelectAll.getGroupBy(), withSelectAll.getHaving(), withSelectAll.getOrderBy(),
                withSelectAll.getLimit(), withSelectAll.getRawFirst(), withSelectAll.getRawAround(),
                withSelectAll.getRawFirstParams(), withSelectAll.getRawAroundParams(), withSelectAll.getComment(),
                withSelectAll.getUnions(), withSelectAll.getFromSubQuery(), withSelectAll.getFillClauses(),
                withSelectAll.getUnknownMethods());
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
        if (core.startsWith("t.")) core = core.substring(2);
        return core;
    }
}
