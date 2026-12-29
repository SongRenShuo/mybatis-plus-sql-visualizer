package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.util.NamingStrategy;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.psi.PsiCatchSection;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiDeclarationStatement;
import com.intellij.psi.PsiDoWhileStatement;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiExpressionStatement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiForStatement;
import com.intellij.psi.PsiForeachStatement;
import com.intellij.psi.PsiIfStatement;
import com.intellij.psi.PsiLambdaExpression;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiNewExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiParameterList;
import com.intellij.psi.PsiParenthesizedExpression;
import com.intellij.psi.PsiPrefixExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.PsiSwitchStatement;
import com.intellij.psi.PsiThisExpression;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeElement;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.PsiWhileStatement;
import com.intellij.psi.util.PsiTreeUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 实参解析器：把 Wrapper 方法实参 {@link PsiExpression} 解析为 {@link WrapperArg}。
 *
 * <p>处理四种实参：</p>
 * <ul>
 *  <li>方法引用 {@code Entity::getXxx} → {@link WrapperArg.ColumnArg}（列引用，F-13 Lambda 解析）</li>
 *  <li>字面量 / 变量 / 表达式 → {@link WrapperArg.ValueArg}（{@link ExpressionEvaluator} 求值）</li>
 *  <li>Lambda {@code w -> w.eq(...)} → {@link WrapperArg.NestedArg}（and/or 嵌套，递归解析）</li>
 *  <li>其他（new 表达式、集合等）→ {@link WrapperArg.ValueArg} 占位</li>
 * </ul>
 */
public final class ArgResolver {

    private ArgResolver() {}

    /** MPJ on 函数名。 */
    private static final String ON_METHOD = "on";

    /** T-1800：selectCollection / selectAssociation 方法名（类参需解析为 EntityRefArg）。 */
    private static final String SELECT_COLLECTION = "selectCollection";
    private static final String SELECT_ASSOCIATION = "selectAssociation";

    /** MPJ selectFunc / applyFunc 方法名（第二参为 {@code func -> func.accept(...).values(...)} lambda）。 */
    private static final String SELECT_FUNC = "selectFunc";
    private static final String APPLY_FUNC = "applyFunc";

    /** MPJ selectFilter 方法名（T-M21-01：第一参实体类引用、第二参谓词 lambda）。 */
    private static final String SELECT_FILTER = "selectFilter";

    /** QueryWrapper.select 方法名（D304：两参形态为 Class + Predicate，按实参形态收窄）。 */
    private static final String SELECT = "select";

    /** MPJ selectAll 方法名（D303：第一参实体类引用，converter 按该实体 + 别名展开列）。 */
    private static final String SELECT_ALL = "selectAll";

    /** MPJ selectAsClass 方法名（两个实参均为实体类引用，converter 按字段交集映射）。 */
    private static final String SELECT_AS_CLASS = "selectAsClass";

    /** selectSub 方法（子查询列，第一参为子查询实体类引用）。 */
    private static final String SELECT_SUB = "selectSub";

    /** allEq 方法名（T-M21-04：Map 实参静态展开为键值对）。 */
    private static final String ALL_EQ = "allEq";

    /** MPJ join 方法名集合（第一参为关联实体类引用；join 为自定义关键字形态，第一参为关键字字符串）。 */
    private static final Set<String> JOIN_METHODS =
        Set.of("leftJoin", "innerJoin", "rightJoin", "fullJoin", "join");

    /** 支持子查询条件的比较方法（{@code eq(col, Sub.class, wrapper)} 等官方 sub-query API）。 */
    private static final Set<String> SUBQUERY_CONDITION_METHODS =
        Set.of("eq", "ne", "gt", "ge", "lt", "le", "in", "notIn");

    /** UNION 方法（第一参为子查询实体类引用）。 */
    private static final Set<String> UNION_METHODS = Set.of("union", "unionAll");

    /** MPJ 中第二参为「目标 VO 字段/别名」的方法名集合（selectAs、selectCount、selectSum/Min/Max/Avg/Len）。 */
    private static final Set<String> ALIAS_SECOND_ARG_METHODS = Set.of(
        "selectAs", "selectCount", "selectSum", "selectMin", "selectMax", "selectAvg", "selectLen");

    /**
     * D315：形参 → 调用点实参的<b>一层</b>替换（列位与值位共用）。
     *
     * <p>为什么需要它：跨方法展开把 helper 方法体里的条件调用搬进主链时，条件实参常常正是 helper 的形参
     * （{@code applyNotIn(wrapper, Entity::getStationId, arr)} 的 {@code column} / {@code values}），
     * 没有替换表时 {@code SFunction} 形参求不出列，条件整条丢（RQ9 的 {@code notIn} 只留 warning）。</p>
     *
     * <p>口径（计划 §一 第 4 条 + 风险 R1）：</p>
     * <ul>
     *  <li>判据是 {@link PsiParameter} <b>身份</b>，不是名字——helper 内同名局部变量、别的方法同名形参都不会被换掉；</li>
     *  <li>只做一层：替换结果本身还是形参时不再追（实参是上层形参的情形已在建表时就地展开，
     *      见 {@code WrapperLocator.paramSubstitutions}），避免把嵌套工具类的形参链无限卷进来；</li>
     *  <li>集合字面量包装（{@code Arrays.asList(values)} / {@code List.of(values)}）再下钻一层取元素位：
     *      否则值位占位符会写上 helper 的形参名（调用点根本不存在这个名字，比不显示更误导）。</li>
     * </ul>
     *
     * @param expression    实参表达式
     * @param substitutions 形参替换表（空表 = 无跨方法上下文，原样返回——既有调用点零影响）
     */
    static PsiExpression substituteParameter(
        @NotNull PsiExpression expression,
        @NotNull Map<PsiParameter, PsiExpression> substitutions
    ) {
        if (substitutions.isEmpty()) return expression;
        PsiExpression substituted = substitutedReference(expression, substitutions);
        if (substituted != null) return substituted;
        if (!(expression instanceof PsiMethodCallExpression)) return expression;
        PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
        if (!isCollectionLiteralFactory(call)) return expression;
        PsiExpression[] elements = call.getArgumentList().getExpressions();
        if (elements.length != 1) return expression;
        PsiExpression element = substitutedReference(elements[0], substitutions);
        return element != null ? element : expression;
    }

    /** 表达式是<b>裸形参引用</b>且命中替换表时返回调用点实参；否则 null。 */
    @Nullable
    private static PsiExpression substitutedReference(
        @NotNull PsiExpression expression,
        @NotNull Map<PsiParameter, PsiExpression> substitutions
    ) {
        if (!(expression instanceof PsiReferenceExpression)) return null;
        PsiReferenceExpression reference = (PsiReferenceExpression) expression;
        // 带 qualifier 的引用（this.x / holder.x）不是形参本身，无需 resolve
        if (reference.getQualifierExpression() != null) return null;
        PsiElement target;
        try {
            target = reference.resolve();
        } catch (Throwable ignored) {
            return null;
        }
        if (!(target instanceof PsiParameter)) return null;
        return substitutions.get(target);
    }

    /**
     * 解析单个实参表达式。
     *
     * @param expression     实参（PSI 表达式）
     * @param table          实体表信息（解析 Lambda 列引用用，可为 null）
     * @param entityClass    外层实体类名（嵌套链填充用，可为 null）
     * @param asAlias        true 表示该位置是 MPJ selectAs 的目标 VO 字段（方法引用 → {@link WrapperArg.AliasArg}，
     *                       保留驼峰属性名作别名，不做 snake_case 列名转换）
     * @param resolveVariables 变量求值开关（M14.6「替换 ? 占位符」配置）：false 时跳过
     *                         {@link ExpressionEvaluator} 变量追踪，可静态求值的变量也渲染为 {@code ?}；
     *                         字面量（代码直接写的常量）恒内联，不受此开关影响
     * @return WrapperArg 模型
     */
    public static WrapperArg resolve(
        PsiExpression expression,
        TableInfo table,
        String entityClass,
        boolean asAlias,
        boolean resolveVariables
    ) {
        // selectAs(Entity::getX, VO::getY)：第二参方法引用 → 目标 VO 属性名（别名）+ 返回类型
        if (asAlias && expression instanceof PsiMethodReferenceExpression) {
            PsiMethodReferenceExpression methodRef = (PsiMethodReferenceExpression) expression;
            String name = methodRef.getReferenceName();
            if (name == null) {
                return new WrapperArg.ValueArg(new SqlValue.Placeholder(expression.getText()));
            }
            String property = NamingStrategy.INSTANCE.getterToProperty(name);
            // Extract return type for diagram column type display
            String returnType = null;
            PsiType functionalInterfaceType = methodRef.getFunctionalInterfaceType();
            if (functionalInterfaceType instanceof PsiClassType) {
                PsiType[] parameters = ((PsiClassType) functionalInterfaceType).getParameters();
                if (parameters.length > 0) {
                    returnType = parameters[0].getCanonicalText();
                }
            }
            return property != null
                ? new WrapperArg.AliasArg(property, returnType)
                : new WrapperArg.ValueArg(new SqlValue.Placeholder(expression.getText()));
        }
        if (expression instanceof PsiMethodReferenceExpression) {
            // Lambda 方法引用：Entity::getXxx → 列引用
            return new WrapperArg.ColumnArg(resolveLambdaColumn((PsiMethodReferenceExpression) expression, table));
        }
        if (expression instanceof PsiMethodCallExpression) {
            // MPJ on(col1, col2)：两列比较实参（F-11）
            return resolveMethodCallArg((PsiMethodCallExpression) expression, table, resolveVariables);
        }
        if (expression instanceof PsiLiteralExpression) {
            // 字面量：直接求值（不受「替换 ? 占位符」开关影响，代码常量恒内联）
            return new WrapperArg.ValueArg(ExpressionEvaluator.evaluate(expression));
        }
        if (expression instanceof PsiLambdaExpression) {
            // Lambda 表达式体：and(w -> w.eq(...)) → 嵌套链
            return new WrapperArg.NestedArg(
                resolveNestedLambda((PsiLambdaExpression) expression, table, entityClass));
        }
        // 变量 / 算术 / new 表达式：求值为字面量或占位符（开关关闭时恒为占位符）
        return resolveValueArg(expression, resolveVariables);
    }

    /** 便捷重载：非别名位置（asAlias = false）。 */
    public static WrapperArg resolve(
        PsiExpression expression,
        TableInfo table,
        String entityClass,
        boolean resolveVariables
    ) {
        return resolve(expression, table, entityClass, false, resolveVariables);
    }

    /**
     * 非字面量实参求值（M14.6）：resolveVariables=false 时跳过变量追踪，直接渲染 {@code ?}（保留表达式原文作 source）。
     */
    private static WrapperArg resolveValueArg(PsiExpression expression, boolean resolveVariables) {
        return new WrapperArg.ValueArg(
            resolveVariables
                ? ExpressionEvaluator.evaluate(expression)
                : new SqlValue.Placeholder(expression.getText()));
    }

    /**
     * 解析方法调用实参：MPJ 的 {@code on(col1, col2)} → {@link WrapperArg.OnConditionArg}。
     * 其他方法调用（如集合工具调用）→ 占位符（受 resolveVariables 开关控制）。
     */
    private static WrapperArg resolveMethodCallArg(
        PsiMethodCallExpression call,
        TableInfo table,
        boolean resolveVariables
    ) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (ON_METHOD.equals(methodName)) {
            PsiExpression[] args = call.getArgumentList().getExpressions();
            if (args.length >= 2) {
                ColumnRef left = args[0] instanceof PsiMethodReferenceExpression
                    ? resolveLambdaColumn((PsiMethodReferenceExpression) args[0], table) : null;
                ColumnRef right = args[1] instanceof PsiMethodReferenceExpression
                    ? resolveLambdaColumn((PsiMethodReferenceExpression) args[1], table) : null;
                if (left != null && right != null) {
                    return new WrapperArg.OnConditionArg(left, right);
                }
            }
        }
        return resolveValueArg(call, resolveVariables);
    }

    // ------------------------------------------------------------------
    // Lambda 方法引用 → 列
    // ------------------------------------------------------------------

    /**
     * 解析 {@code Entity::getXxx} / {@code Entity::isXxx} 方法引用为列引用。
     *
     * <p>getter 名 → 属性名（{@link NamingStrategy#getterToProperty}，与 MyBatis {@code PropertyNamer} 同规则）
     * → 查实体字段映射；无实体信息时按命名策略兜底推断。</p>
     */
    private static ColumnRef resolveLambdaColumn(PsiMethodReferenceExpression methodRef, TableInfo table) {
        String methodName = methodRef.getReferenceName();
        if (methodName == null) {
            return new ColumnRef(null, methodRef.getText(), null, null, null, null, null);
        }
        String propertyName = NamingStrategy.INSTANCE.getterToProperty(methodName);
        if (propertyName == null) {
            return new ColumnRef(null, methodName, null, null, null, null, null);
        }

        // 优先从实体字段映射取列名
        ColumnInfo mapped = table != null ? table.columnByField(propertyName) : null;
        String columnName = mapped != null
            ? mapped.getColumnName()
            : NamingStrategy.INSTANCE.toSnakeCase(propertyName);

        // 提取方法引用接收者实体类名（用于 selectAs 图表列归属推断）
        String qualifiedName = methodRef.getQualifiedName();
        String entityClass;
        if (qualifiedName != null) {
            int separator = qualifiedName.indexOf("::");
            entityClass = separator >= 0 ? qualifiedName.substring(0, separator) : qualifiedName;
        } else {
            PsiElement firstChild = methodRef.getFirstChild();
            entityClass = firstChild != null ? firstChild.getText() : null;
        }

        return new ColumnRef(null, columnName, null, null, null, entityClass, null);
    }

    // ------------------------------------------------------------------
    // Lambda 体 → 嵌套调用链
    // ------------------------------------------------------------------

    /**
     * 嵌套 lambda 的最大祖先层数：超过即不再展开（配合逐层递归构成双保险，防病态嵌套栈溢出）。
     * 与 {@code WRAPPER_SUPER_CHAIN_MAX_DEPTH}（类型父链语义）无关，故意独立成常量。
     */
    private static final int NESTED_LAMBDA_MAX_DEPTH = 5;

    /**
     * 解析 {@code and(w -> w.eq(...).like(...))} 的 Lambda 体为嵌套调用链。
     *
     * <p>支持两种体：</p>
     * <ul>
     *  <li>表达式体（方法调用链）：直接收集链</li>
     *  <li>代码块体：只收「qualifier 落在本 lambda 形参（或其直接别名）上的调用」，见 {@link #collectBlockBodyCalls}</li>
     * </ul>
     *
     * <p>D316：体内「把形参继续交给工具方法」的调用（{@code x -> helper.applyStationOnBase(x, id)}）
     * 在收完体调用后按 {@link WrapperLocator#expandLambdaHelperFlows} 展开并与体调用合并——
     * 展开与 {@code WrapperLocator.collectWrapperFlow} 同源（同一实参判据、同一深度/环防护），本函数不另立判据。</p>
     */
    private static WrapperChain resolveNestedLambda(
        PsiLambdaExpression lambda,
        TableInfo table,
        String entityClass
    ) {
        WrapperChain empty = new WrapperChain(WrapperType.NESTED, entityClass, List.of());
        // 深度防护先于任何 resolve：超限直接放弃展开，深嵌套上不做无效的引用解析
        if (lambdaAncestorDepth(lambda) > NESTED_LAMBDA_MAX_DEPTH) return empty;
        PsiElement body = lambda.getBody();
        if (body == null) {
            return empty;
        }
        List<PsiMethodCallExpression> directCalls;
        if (body instanceof PsiMethodCallExpression) {
            // 表达式体：w.eq(...).like(...)
            directCalls = collectCallChain((PsiMethodCallExpression) body);
        } else {
            // 代码块体
            directCalls = collectBlockBodyCalls(lambda, body);
        }

        // D316：lambda 体内的 helper 调用展开。helper 调用本身**不是条件**——表达式体里它已经被
        // collectCallChain 当成链收进来了（那正是 D316 的现状：applyStationOnBase 挂在 warning 里），
        // 这里按 PSI 身份剔除，避免既渲染成「未知链方法」又展开出真正的条件。
        List<WrapperLocator.ExpandedFlowCall> expansions = WrapperLocator.expandLambdaHelperFlows(lambda);
        Set<PsiMethodCallExpression> helperSites = new LinkedHashSet<>();
        for (WrapperLocator.ExpandedFlowCall expansion : expansions) {
            helperSites.add(expansion.helperCall);
        }

        // 合并：以「体调用的自身位置 / 展开调用的 helper 调用点位置」为逻辑序（两者同属 lambda 所在文件，
        // 与 WrapperLocator 用 orderOffset 而非调用自身偏移的理由一致），再按 (文件, 起止偏移) 去重（计划 R2）。
        List<NestedCallEntry> merged = new ArrayList<>();
        for (PsiMethodCallExpression call : directCalls) {
            if (!helperSites.contains(call)) {
                merged.add(new NestedCallEntry(call.getTextRange().getStartOffset(), call, Map.of()));
            }
        }
        for (WrapperLocator.ExpandedFlowCall expansion : expansions) {
            merged.add(new NestedCallEntry(
                expansion.helperCall.getTextRange().getStartOffset(), expansion.call, expansion.substitutions));
        }
        List<WrapperCall> wrapperCalls = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        for (NestedCallEntry entry : merged) {
            String key = entry.call.getContainingFile() + "|"
                + entry.call.getTextRange().getStartOffset() + "|"
                + entry.call.getTextRange().getEndOffset();
            if (seenKeys.add(key)) {
                wrapperCalls.add(toWrapperCall(entry.call, table, entityClass, true, entry.substitutions));
            }
        }
        return new WrapperChain(WrapperType.NESTED, entityClass, wrapperCalls);
    }

    /** 嵌套链合并用的条目：逻辑序（{@link #order}）+ 调用 + 该调用携带的形参替换表（D315/D316 共用）。 */
    private static final class NestedCallEntry {
        final int order;
        final PsiMethodCallExpression call;
        final Map<PsiParameter, PsiExpression> substitutions;

        NestedCallEntry(int order, PsiMethodCallExpression call,
                        Map<PsiParameter, PsiExpression> substitutions) {
            this.order = order;
            this.call = call;
            this.substitutions = substitutions;
        }
    }

    /** lambda 的祖先 lambda 层数（顶层 lambda 为 0）。 */
    private static int lambdaAncestorDepth(PsiLambdaExpression lambda) {
        int depth = 0;
        PsiElement cursor = lambda.getParent();
        while (cursor != null) {
            if (cursor instanceof PsiLambdaExpression) depth++;
            cursor = cursor.getParent();
        }
        return depth;
    }

    /**
     * 代码块体 lambda 的条件收集（D264 修 7 / L11）。
     *
     * <p>旧实现对块内<b>所有</b>方法调用无差别入链：{@code trim()} / {@code log.info(...)} 这类非 wrapper 调用
     * 也会变成 {@code WrapperCall}——下游按方法名分派，一旦撞上 {@code select} / {@code last} / {@code apply} 这类
     * MP 条件名，就会渲染出语义完全错误的 SQL（比丢弃更坏），其余则静默丢弃。</p>
     *
     * <p>现按「qualifier 落在本 lambda 形参（或其直接别名）」筛选，成本口径：</p>
     * <ul>
     *  <li>单遍 PSI 子节点遍历边遍历边筛，不做「全量收集 → 逐个 resolve → 过滤」；</li>
     *  <li>语法前门：qualifier 必须是<b>裸引用</b>且名字命中本 lambda 形参名（字符串比较），
     *      不命中立即返回、<b>不触发 resolve</b>——{@code log.info(...)}（名字 {@code log} 非形参）与
     *      {@code trim()}（无 qualifier）都在这一层被挡掉；</li>
     *  <li>命中的名字按名缓存 resolve 结论：同一 lambda 内一个名字最多 resolve 一次；</li>
     *  <li>跳过嵌套 lambda 子树：其条件由 {@link #resolveNestedLambda} 递归解析为独立 NestedArg，
     *      本层再收一遍会造成重复条件（同族修复见 collectChainFromInitializer 的既有防线）；</li>
     *  <li>只取链尾再回溯整链：{@code x.eq(a).ne(b)} 的 {@code eq} 由 {@link #collectCallChain} 补齐，不重复计。</li>
     * </ul>
     */
    @NotNull
    private static List<PsiMethodCallExpression> collectBlockBodyCalls(
        @NotNull PsiLambdaExpression lambda, @NotNull PsiElement body) {
        Map<String, PsiParameter> paramByName = new HashMap<>();
        for (PsiParameter parameter : lambda.getParameterList().getParameters()) {
            if (parameter.getName() != null) paramByName.put(parameter.getName(), parameter);
        }
        if (paramByName.isEmpty()) return List.of();
        BlockBodyScan scan = new BlockBodyScan(paramByName);
        scan.visit(body);
        List<PsiMethodCallExpression> tails = new ArrayList<>(scan.chainTails);
        tails.sort(Comparator.comparingInt(PsiElement::getTextOffset));
        List<PsiMethodCallExpression> out = new ArrayList<>();
        for (PsiMethodCallExpression tail : tails) {
            out.addAll(collectCallChain(tail));
        }
        return out;
    }

    /**
     * 块体遍历状态：形参名 → resolve 结论缓存、形参直接别名集合、命中的链尾。
     *
     * <p>独立成类只为把可变状态圈在单次 lambda 解析内（不跨 lambda 复用缓存——
     * 同名形参在不同 lambda 里可以指向不同参数，跨用会误判）。</p>
     */
    private static final class BlockBodyScan {

        /** 命中「qualifier 是形参（或别名）」的链尾调用（源码顺序在调用方排）。 */
        final List<PsiMethodCallExpression> chainTails = new ArrayList<>();

        /** 形参名 → 该名字的裸引用是否真的解析到本 lambda 形参（每个名字最多 resolve 一次）。 */
        private final Map<String, Boolean> resolvedParams = new HashMap<>();

        /** 块内形参直接别名（{@code Wrapper w2 = x;} 的 {@code w2}）——纯语法判定，不 resolve。 */
        private final Set<String> aliasNames = new LinkedHashSet<>();

        private final Map<String, PsiParameter> paramByName;

        BlockBodyScan(Map<String, PsiParameter> paramByName) {
            this.paramByName = paramByName;
        }

        /** 单遍子节点遍历：lambda 子树整棵跳过，其余容器递归。 */
        void visit(PsiElement element) {
            PsiElement child = element.getFirstChild();
            while (child != null) {
                if (child instanceof PsiLambdaExpression) {
                    // 嵌套 lambda：条件归属它自己的 NestedArg，本层不重复收集
                } else if (child instanceof PsiLocalVariable) {
                    registerAlias((PsiLocalVariable) child);
                    visit(child);
                } else if (child instanceof PsiMethodCallExpression) {
                    PsiMethodCallExpression call = (PsiMethodCallExpression) child;
                    if (isChainTail(call) && isParamRooted(call)) chainTails.add(call);
                    // 继续下钻以覆盖调用实参里的 lambda（跳过）与链中段之外的语句容器
                    visit(child);
                } else {
                    visit(child);
                }
                child = child.getNextSibling();
            }
        }

        /** 形参直接别名：{@code T alias = x;}（右值是裸引用且名字是形参名）。 */
        private void registerAlias(PsiLocalVariable variable) {
            if (!(variable.getInitializer() instanceof PsiReferenceExpression)) return;
            PsiReferenceExpression initializer = (PsiReferenceExpression) variable.getInitializer();
            if (initializer.getQualifierExpression() != null) return;
            String target = initializer.getReferenceName();
            if (target != null && paramByName.containsKey(target) && variable.getName() != null) {
                aliasNames.add(variable.getName());
            }
        }

        /** 是否为「另一调用 qualifier 引用」的调用（链中段）——只有链尾回溯整链，避免重复计。 */
        private static boolean isChainTail(PsiMethodCallExpression call) {
            PsiElement parent = call.getParent();
            return !(parent instanceof PsiReferenceExpression && parent.getParent() instanceof PsiMethodCallExpression);
        }

        /** 沿链式 qualifier 回溯到链首，判断链首的 qualifier 是否指向本 lambda 形参。 */
        private boolean isParamRooted(PsiMethodCallExpression call) {
            PsiMethodCallExpression current = call;
            while (true) {
                PsiExpression qualifier = current.getMethodExpression().getQualifierExpression();
                if (qualifier instanceof PsiMethodCallExpression) {
                    current = (PsiMethodCallExpression) qualifier;
                } else if (qualifier instanceof PsiReferenceExpression) {
                    return isParamReference((PsiReferenceExpression) qualifier);
                } else {
                    return false;
                }
            }
        }

        /** 零成本前门：非裸引用 / 名字不命中形参名与别名 → 直接否；命中才 resolve，并按名缓存。 */
        private boolean isParamReference(PsiReferenceExpression reference) {
            // 带 qualifier 的引用（this.x / holder.x）不是形参的直接使用，且无需 resolve
            if (reference.getQualifierExpression() != null) return false;
            String name = reference.getReferenceName();
            if (name == null) return false;
            if (aliasNames.contains(name)) return true;
            if (!paramByName.containsKey(name)) return false;
            Boolean cached = resolvedParams.get(name);
            if (cached != null) return cached;
            boolean resolved;
            try {
                resolved = reference.resolve() == paramByName.get(name);
            } catch (Throwable ignored) {
                resolved = false;
            }
            resolvedParams.put(name, resolved);
            return resolved;
        }
    }

    // ------------------------------------------------------------------
    // 调用链收集
    // ------------------------------------------------------------------

    /**
     * 从链尾调用沿 qualifier 回溯收集整条链（含自身）。
     *
     * <p>如 {@code new W().eq(a).like(b)} 传入 like 调用 → {@code [eq, like]}。</p>
     */
    public static List<PsiMethodCallExpression> collectCallChain(PsiMethodCallExpression call) {
        List<PsiMethodCallExpression> chain = new ArrayList<>();
        PsiMethodCallExpression current = call;
        while (current != null) {
            chain.add(0, current);

            PsiExpression qualifier = current.getMethodExpression().getQualifierExpression();
            current = qualifier instanceof PsiMethodCallExpression ? (PsiMethodCallExpression) qualifier : null;
        }
        return chain;
    }

    /**
     * 收集初始化表达式中的链式调用（{@code new LambdaQueryWrapper<>().eq(...)} 部分）。
     *
     * <p>找出所有「不是其他调用 qualifier」的链尾调用，各自回溯整链。
     * 注意：跳过 lambda 体内的调用（如 {@code and(x -> x.eq(...))} 中的 x.eq），
     * 它们由嵌套链解析处理，不应混入外层链。</p>
     */
    public static List<PsiMethodCallExpression> collectChainFromInitializer(PsiElement initializer) {
        List<PsiMethodCallExpression> result = new ArrayList<>();
        Collection<PsiMethodCallExpression> all =
            PsiTreeUtil.collectElementsOfType(initializer, PsiMethodCallExpression.class);
        for (PsiMethodCallExpression call : all) {
            // 跳过 lambda 体内的调用
            if (PsiTreeUtil.getParentOfType(call, PsiLambdaExpression.class) != null) {
                continue;
            }
            // 链尾：其父不是另一调用的 qualifier 引用
            PsiElement parent = call.getParent();
            if (parent instanceof PsiReferenceExpression && parent.getParent() instanceof PsiMethodCallExpression) {
                continue;
            }
            result.addAll(collectCallChain(call));
        }
        return result;
    }

    /**
     * 把 PsiMethodCallExpression 转为模型 {@link WrapperCall}。
     *
     * <p>MPJ 特殊参数位置：</p>
     * <ul>
     *  <li>{@code selectAs(Entity::getX, VO::getY)} / {@code selectCount(...)} 第二参按「目标 VO 字段」解析
     *      （{@link WrapperArg.AliasArg}）</li>
     *  <li>{@code selectFunc(模板, func -> func.accept(列).values(值), 别名)} 第二参按「聚合函数」解析
     *      （{@link WrapperArg.FuncArg}）</li>
     *  <li>其余参数按常规实参解析</li>
     * </ul>
     */
    public static WrapperCall toWrapperCall(
        PsiMethodCallExpression call,
        TableInfo table,
        String entityClass
    ) {
        return toWrapperCall(call, table, entityClass, true);
    }

    /** @see #toWrapperCall(PsiMethodCallExpression, TableInfo, String) */
    public static WrapperCall toWrapperCall(
        PsiMethodCallExpression call,
        TableInfo table,
        String entityClass,
        boolean resolveVariables
    ) {
        return toWrapperCall(call, table, entityClass, resolveVariables, Map.of());
    }

    /**
     * @param substitutions D315：跨方法展开进来的调用携带的形参替换表（空表 = 无跨方法上下文）
     */
    public static WrapperCall toWrapperCall(
        PsiMethodCallExpression call,
        TableInfo table,
        String entityClass,
        boolean resolveVariables,
        Map<PsiParameter, PsiExpression> substitutions
    ) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null) {
            methodName = call.getMethodExpression().getText();
        }
        // D315：跨方法展开进来的调用，先把「helper 形参」换成「调用点实参」再解析（一层，空表时零影响）。
        // 整表一次性替换：所有按位置/形态分派的判据（类字面量位、集合字面量位、lambda 位）看到的是同一份实参。
        List<PsiExpression> expressionList = new ArrayList<>();
        for (PsiExpression expression : call.getArgumentList().getExpressions()) {
            expressionList.add(substituteParameter(expression, substitutions));
        }
        // T-M21-04：allEq 重载的 null2IsNull 尾参（allEq(Map, null2IsNull) / allEq(boolean, Map, null2IsNull)
        // 末位布尔字面量）；运行时布尔（变量）不可静态判定 → 恒 false（仅字面量 true 生效）
        boolean allEqNull2IsNull = ALL_EQ.equals(methodName)
            && !expressionList.isEmpty()
            && expressionList.get(expressionList.size() - 1) instanceof PsiLiteralExpression
            && Boolean.TRUE.equals(
                ((PsiLiteralExpression) expressionList.get(expressionList.size() - 1)).getValue());

        // 每个实参表达式 → 若干实参（D296 的集合字面量展开会产出多条），最后拍平。
        List<WrapperArg> args = new ArrayList<>();
        for (int index = 0; index < expressionList.size(); index++) {
            PsiExpression expr = expressionList.get(index);
            // D296：MPJ Str 族的列名 **List 实参**展开——List.of(...) / Arrays.asList(...) /
            // listOf(...) 在 PSI 层是**一个**方法调用，通用分支只会落成
            // ValueArg(Placeholder(表达式原文))；而列位 argAsColumn 只认 Literal，于是整段
            // List 零产出（GROUP BY / ORDER BY 子句消失 + 红字）。这里把集合字面量的元素逐个展开
            // 成独立实参。范围刻意只限这 4 个方法（官方签名里列名恒为 List<String>）。
            if (STR_COLUMN_LIST_METHODS.contains(methodName)) {
                List<WrapperArg> expanded = expandCollectionLiteral(expr, table, entityClass, resolveVariables);
                if (expanded != null) {
                    args.addAll(expanded);
                    continue;
                }
            }
            // D331（FR-0051）：in / notIn 的**值位**集合字面量也展开（index>=1；index=0 是列位）。
            //
            // 原契约（D292 V10 实测钉住）：值位集合字面量**不**展开，整段 Arrays.asList("a","b")
            // 落成一个 ValueArg(Placeholder(表达式原文)) → 渲染 IN (?)。面板不知道括号里有什么，
            // 只能给一个**空**输入框——用户看到的就是「这条条件没有值 / 条件消失了」（FR-0051 原文）。
            //
            // 新契约（D331-D1 翻转）：字面量逐元素展开 → IN ('a', 'b')；元素该是字面量就是字面量、
            // 该是占位符（变量元素）就是占位符（D331-D4：Arrays.asList(x, "b") → IN (?, 'b')）。
            // 为什么翻转：V10 的顾虑是「没有用户输入时不臆造值」，而集合字面量里的元素是**源码里写死的**，
            // 展开不是臆造；反过来不展开，等于让「固定条件」在预览里恒为空，与 FR-0051 的诉求直接冲突。
            //
            // 判据与 D296 同源（同一张 COLLECTION_LITERAL_FACTORIES + 同一 isCollectionLiteralFactory
            // 形态判定），范围只限 in/notIn：inSql / notInSql / between / allEq / apply 以及
            // 子查询形态（in(col, Sub.class, w -> …) 的 index=1 是类字面量、index=2 是 NestedArg）
            // 都不是集合字面量形态，走原分支，行为零变化。
            if (IN_VALUE_LIST_METHODS.contains(methodName) && index >= 1) {
                List<WrapperArg> expanded = expandCollectionLiteral(expr, table, entityClass, resolveVariables);
                if (expanded != null) {
                    args.addAll(expanded);
                    continue;
                }
            }
            if (ALL_EQ.equals(methodName)
                && !(expr instanceof PsiLambdaExpression)
                && !isBooleanLiteral(expr)) {
                // T-M21-04：allEq 的 Map 实参——Map.of / Map.ofEntries 调用静态展开键值对；
                // 非布尔/非 lambda 实参（Map 变量、new HashMap 等）→ 空条目 MapArg（converter 渲染占位）
                args.add(resolveMapArg(expr, allEqNull2IsNull, resolveVariables));
            } else if (SELECT_FILTER.equals(methodName) && index == 0) {
                // T-M21-01：selectFilter(Class, Predicate) 第一参实体类引用
                args.add(resolveJoinClass(expr, resolveVariables));
            } else if (SELECT_FILTER.equals(methodName) && index == 1) {
                // T-M21-01：第二参谓词 lambda
                args.add(resolveSelectPredicate(expr));
            } else if (SELECT.equals(methodName) && index == 0 && expr instanceof PsiClassObjectAccessExpression) {
                // D304：QueryWrapper.select(Class, Predicate)（MP 3.4.3.2+；MPJ 同签名已废弃但仍可用）
                // 同样按「类字面量 / lambda」形态收窄——select("col") / select(Entity::getX)
                // 等既有形态不命中。类解析不出时给无片段占位符：select 列位禁止把类名落成伪列
                // （修复前 select(AddressEntity.class, s -> ...) 渲染 SELECT AddressEntity）。
                WrapperArg resolved = resolveJoinClass(expr, resolveVariables);
                args.add(resolved instanceof WrapperArg.EntityRefArg
                    ? resolved : new WrapperArg.ValueArg(new SqlValue.Placeholder(expr.getText())));
            } else if (SELECT.equals(methodName) && index == 1 && expr instanceof PsiLambdaExpression) {
                // D304：第二参谓词 lambda
                args.add(resolveSelectPredicate(expr));
            } else if (SELECT_ALL.equals(methodName) && index == 0) {
                // D303：selectAll(Class, ...) 首参实体类引用（联表实体按 join 别名展开列）
                args.add(resolveJoinClass(expr, resolveVariables));
            } else if (JOIN_METHODS.contains(methodName) && index == 0) {
                args.add(resolveJoinClass(expr, resolveVariables));
            } else if (SELECT_AS_CLASS.equals(methodName)) {
                args.add(resolveJoinClass(expr, resolveVariables));
            } else if ((UNION_METHODS.contains(methodName) || SELECT_SUB.equals(methodName)) && index == 0) {
                // union/unionAll/selectSub 的第一参为子查询实体类引用（官方 API，M15 增补）
                args.add(resolveJoinClass(expr, resolveVariables));
            } else if (SUBQUERY_CONDITION_METHODS.contains(methodName) && index == 1
                && expressionList.size() >= 3
                && expressionList.get(2) instanceof PsiLambdaExpression) {
                // 子查询条件（官方 sub-query API）：eq(col, SubEntity.class, w -> ...) 的第二参为子表类引用
                args.add(resolveJoinClass(expr, resolveVariables));
            } else if ((SELECT_COLLECTION.equals(methodName) || SELECT_ASSOCIATION.equals(methodName))
                && isCollectionClassArg(expr, expressionList, index)) {
                // T-1800：selectCollection / selectAssociation 的类参解析为 EntityRefArg（携带 @TableName 注解）。
                // prefix 形态（第 2 参为类名）> 普通形态（第 1 参为类名）> free 形态（无类参，不产生子查询）。
                args.add(resolveJoinClass(expr, resolveVariables));
            } else if ((SELECT_COLLECTION.equals(methodName) || SELECT_ASSOCIATION.equals(methodName))
                && isCollectionVoGetter(expressionList, index)) {
                // T-1800：selectCollection / selectAssociation 的 VO getter（prefix 形态第 3 参 / 普通形态第 2 参）
                // 解析为 AliasArg（保留驼峰属性名）。
                args.add(resolve(expr, table, entityClass, true, resolveVariables));
            } else if (SELECT_SUB.equals(methodName) && index == 2) {
                // selectSub 的第三参为结果别名（方法引用 → AliasArg 驼峰属性名）
                args.add(resolve(expr, table, entityClass, true, resolveVariables));
            } else if (ALIAS_SECOND_ARG_METHODS.contains(methodName) && index == 1) {
                args.add(resolve(expr, table, entityClass, true, resolveVariables));
            } else if (SELECT_FUNC.equals(methodName) || APPLY_FUNC.equals(methodName) && index == 1) {
                args.add(resolveFuncLambda(expr, table));
            } else {
                args.add(resolve(expr, table, entityClass, resolveVariables));
            }
        }
        return new WrapperCall(methodName, args);
    }

    // ------------------------------------------------------------------
    // D296 / D331：集合字面量实参展开（D296 列名位、D331 in/notIn 值位）
    // ------------------------------------------------------------------

    /**
     * 官方签名里列名恒以 {@code List<String>} 传入的 MPJ 方法（{@code mybatis-plus-join-core} 1.5.8
     * {@code com/github/yulichang/wrapper/interfaces/FuncStr.java}：{@code groupByStr} :328、{@code orderByStr} :449、
     * {@code orderByAscStr} :359、{@code orderByDescStr} :394）。
     *
     * <p>这些方法的列名实参位做集合字面量展开（D296）。</p>
     */
    private static final Set<String> STR_COLUMN_LIST_METHODS =
        Set.of("groupByStr", "orderByStr", "orderByAscStr", "orderByDescStr");

    /**
     * D331（FR-0051）：值位集合字面量需要展开的条件方法。
     *
     * <p>只认<b>基底名</b> {@code in} / {@code notIn}。MPJ 的变体后缀族（{@code inIfNotEmpty} / {@code notInIfNotEmpty}）不在本表内：
     * 后缀归一化在 {@code WrapperLocator.stripConditionVariantSuffix} 与 {@code QueryWrapperParser} 各有一处
     * 同源实现（L117：判据两侧同源、不得出现第三份规则），而 {@link #toWrapperCall} 拿到的是<b>原始</b>方法名。
     * 故变体族本单保持 {@code IN (?)} 旧口径——它至少与 D292 V10 一致，不是新引入的静默丢失。</p>
     */
    private static final Set<String> IN_VALUE_LIST_METHODS = Set.of("in", "notIn");

    /**
     * 可静态展开的集合字面量工厂：{@code List.of} / {@code Arrays.asList} / {@code Collections.singletonList} /
     * {@code Collections.singleton} / Kotlin {@code listOf}（D331 起 {@code singleton} 也收——它是同族的单元素工厂，
     * 此前只服务 D296 的列名位，值位展开需要它，加进本表即两处同时生效，不另立白名单）。
     */
    private static final Map<String, Set<String>> COLLECTION_LITERAL_FACTORIES = createCollectionLiteralFactories();

    private static Map<String, Set<String>> createCollectionLiteralFactories() {
        Map<String, Set<String>> factories = new LinkedHashMap<>();
        factories.put("of", Set.of("List", "ImmutableList", "Set", "ImmutableSet"));
        factories.put("asList", Set.of("Arrays"));
        factories.put("singletonList", Set.of("Collections"));
        factories.put("singleton", Set.of("Collections"));
        factories.put("listOf", Set.of(""));
        return factories;
    }

    /**
     * 集合字面量 → 展开后的实参列表；非集合字面量返回 null（调用方走常规单实参解析）。
     *
     * <p>空字面量（{@code List.of()} / {@code Arrays.asList()}）展开成空列表：D296 的列名位由解析器的零产出判据
     * 留痕；D331 的值位则让 {@code in} / {@code notIn} 落到「零个值」分支（条件省略 + 留痕，见
     * {@code QueryWrapperParser.inList}）。</p>
     *
     * <p>元素沿用 {@link #resolve}，故字符串字面量 → {@link WrapperArg.ValueArg} 的 {@code Literal}（列名位可被
     * {@code argAsColumn} 识别，值位可直接渲染成 {@code 'a'}），运行时变量仍是占位符。</p>
     *
     * <p>两处调用点共用本实现（D296 列名位 / D331 值位）——形态判定只有一份，
     * 不要为任一侧另写集合工厂白名单。</p>
     */
    @Nullable
    private static List<WrapperArg> expandCollectionLiteral(
        PsiExpression expression,
        TableInfo table,
        String entityClass,
        boolean resolveVariables
    ) {
        if (!(expression instanceof PsiMethodCallExpression)) return null;
        PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
        if (!isCollectionLiteralFactory(call)) return null;
        List<WrapperArg> out = new ArrayList<>();
        for (PsiExpression element : call.getArgumentList().getExpressions()) {
            out.add(resolve(element, table, entityClass, resolveVariables));
        }
        return out;
    }

    /** {@code call} 是否为可静态展开的集合字面量工厂（{@code List.of} / {@code Arrays.asList} / Kotlin {@code listOf} 等）。 */
    private static boolean isCollectionLiteralFactory(PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null) return false;
        Set<String> allowedReceivers = COLLECTION_LITERAL_FACTORIES.get(methodName);
        if (allowedReceivers == null) return false;
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        String receiver = qualifier != null ? qualifier.getText() : "";
        int dot = receiver.lastIndexOf('.');
        if (dot >= 0) receiver = receiver.substring(dot + 1);
        return allowedReceivers.contains(receiver);
    }

    /** T-M21-04：布尔字面量实参（allEq 的条件标志 / null2IsNull 尾参，不做 Map 解析）。 */
    private static boolean isBooleanLiteral(PsiExpression expression) {
        return expression instanceof PsiLiteralExpression
            && ((PsiLiteralExpression) expression).getValue() instanceof Boolean;
    }

    /**
     * T-1800：判断 selectCollection / selectAssociation 的当前实参是否为类参（需解析为 EntityRefArg）。
     *
     * <p>形态判定：</p>
     * <ul>
     *  <li>prefix 形态：第 2 参（index=1）为类参（第 1 参为字符串 prefix）</li>
     *  <li>普通形态：第 1 参（index=0）为类参</li>
     *  <li>free 形态：无类参（首参为 VO 方法引用），返回 false</li>
     * </ul>
     *
     * <p>判定规则：当前实参是 {@code PsiClassObjectAccessExpression}（{@code XxxEntity.class}）即视为类参。</p>
     */
    private static boolean isCollectionClassArg(PsiExpression expr, List<PsiExpression> allArgs, int index) {
        if (!(expr instanceof PsiClassObjectAccessExpression)) return false;
        // prefix 形态：第 2 参（index=1）且第 1 参为字符串字面量
        if (index == 1 && !allArgs.isEmpty() && allArgs.get(0) instanceof PsiLiteralExpression) return true;
        // 普通形态：第 1 参（index=0）
        return index == 0;
    }

    /**
     * T-1800：判断 selectCollection / selectAssociation 的当前实参是否为 VO getter（解析为 AliasArg）。
     *
     * <p>形态判定：</p>
     * <ul>
     *  <li>prefix 形态：第 3 参（index=2）为 VO getter</li>
     *  <li>普通形态：第 2 参（index=1）为 VO getter</li>
     * </ul>
     */
    private static boolean isCollectionVoGetter(List<PsiExpression> allArgs, int index) {
        // prefix 形态：第 1 参为字符串字面量 → VO getter 在第 3 参
        if (!allArgs.isEmpty() && allArgs.get(0) instanceof PsiLiteralExpression) return index == 2;
        // 普通形态：VO getter 在第 2 参
        return index == 1;
    }

    /**
     * 解析 join 的关联实体引用：{@code leftJoin(XxxEntity.class, ...)} → {@link WrapperArg.EntityRefArg}
     * （F-13 关联实体注解解析）。无法解析为实体类时降级为类名字面量（converter 按命名策略兜底）。
     */
    private static WrapperArg resolveJoinClass(PsiExpression expr, boolean resolveVariables) {
        PsiClassObjectAccessExpression classAccess =
            expr instanceof PsiClassObjectAccessExpression ? (PsiClassObjectAccessExpression) expr : null;
        PsiClass psiClass = null;
        if (classAccess != null && classAccess.getOperand() != null) {
            PsiType operandType = classAccess.getOperand().getType();
            if (operandType instanceof PsiClassType) {
                psiClass = ((PsiClassType) operandType).resolve();
            }
        }
        return psiClass != null
            ? new WrapperArg.EntityRefArg(new EntityResolver().resolve(psiClass))
            : resolveValueArg(expr, resolveVariables);
    }

    /**
     * T-M21-04：解析 allEq 的 Map 实参为键值对列表。
     *
     * <ul>
     *  <li>{@code Map.of(k1, v1, k2, v2, ...)}：实参按两两一组解析；</li>
     *  <li>{@code Map.ofEntries(Map.entry(k, v), ...)}：每个实参为 entry 调用，取其前两参；</li>
     * </ul>
     *
     * <p>键为字符串字面量 → {@link WrapperArg.MapArg} 的条目（{@link ColumnRef}，columnName = 键）；
     * 值为字面量/可追踪变量 → {@link SqlValue}（其余占位符）；非 Map.of 的 Map 变量 → 空条目（converter 渲染占位）。</p>
     */
    private static WrapperArg resolveMapArg(
        PsiExpression expression,
        boolean null2IsNull,
        boolean resolveVariables
    ) {
        if (!(expression instanceof PsiMethodCallExpression)) {
            return new WrapperArg.MapArg(List.of(), null2IsNull);
        }
        PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
        String methodName = call.getMethodExpression().getReferenceName();
        PsiExpression[] rawArgs = call.getArgumentList().getExpressions();
        List<kotlin.Pair<PsiExpression, PsiExpression>> pairs = new ArrayList<>();
        if ("ofEntries".equals(methodName)) {
            // Map.ofEntries(Map.entry(k, v), ...)：每个实参为 entry 调用，取其前两参
            for (PsiExpression entry : rawArgs) {
                if (!(entry instanceof PsiMethodCallExpression)) continue;
                PsiExpression[] entryArgs = ((PsiMethodCallExpression) entry).getArgumentList().getExpressions();
                if (entryArgs.length < 2) continue;
                pairs.add(new kotlin.Pair<>(entryArgs[0], entryArgs[1]));
            }
        } else {
            // Map.of(k1, v1, k2, v2, ...)：实参按两两一组解析
            int index = 0;
            while (index + 1 < rawArgs.length) {
                pairs.add(new kotlin.Pair<>(rawArgs[index], rawArgs[index + 1]));
                index += 2;
            }
        }
        List<kotlin.Pair<ColumnRef, SqlValue>> entries = new ArrayList<>();
        for (kotlin.Pair<PsiExpression, PsiExpression> pair : pairs) {
            PsiExpression keyExpr = pair.getFirst();
            PsiExpression valueExpr = pair.getSecond();
            if (!(keyExpr instanceof PsiLiteralExpression)) continue;
            Object keyValue = ((PsiLiteralExpression) keyExpr).getValue();
            if (!(keyValue instanceof String)) continue;
            SqlValue value = resolveVariables
                ? ExpressionEvaluator.evaluate(valueExpr)
                : new SqlValue.Placeholder(valueExpr.getText());
            entries.add(new kotlin.Pair<>(new ColumnRef(null, (String) keyValue, null, null, null, null, null), value));
        }
        return new WrapperArg.MapArg(entries, null2IsNull);
    }

    /**
     * T-M21-01：解析 selectFilter 的谓词 lambda
     * （{@code t -> !t.getProperty().equals("xxx")} 黑名单 / {@code t -> t.getColumn().equals("col_name")} 白名单）
     * 为静态白/黑名单。
     *
     * <p>收集 lambda 体内方法调用实参中的字符串字面量作为候选字段名；
     * 体内含 {@code !} 前缀表达式（negated equals）→ 黑名单，否则白名单。
     * 无法静态分析（无字符串字面量）→ 双空列表（converter 回退全列）。</p>
     */
    private static WrapperArg resolveSelectPredicate(PsiExpression expression) {
        if (!(expression instanceof PsiLambdaExpression)) {
            return new WrapperArg.PredicateArg(List.of(), List.of());
        }
        PsiElement body = ((PsiLambdaExpression) expression).getBody();
        if (body == null) {
            return new WrapperArg.PredicateArg(List.of(), List.of());
        }
        Set<String> names = new LinkedHashSet<>();
        for (PsiLiteralExpression literal : PsiTreeUtil.collectElementsOfType(body, PsiLiteralExpression.class)) {
            // 仅方法调用实参（排除其他位置的字符串）
            if (!(literal.getParent() instanceof PsiExpressionList)) continue;
            Object value = literal.getValue();
            if (!(value instanceof String)) continue;
            String name = ((String) value).trim();
            if (name.isEmpty()) continue;
            names.add(name);
        }
        boolean hasNegation = false;
        for (PsiPrefixExpression prefix : PsiTreeUtil.collectElementsOfType(body, PsiPrefixExpression.class)) {
            if ("!".equals(prefix.getOperationSign().getText())) {
                hasNegation = true;
                break;
            }
        }
        return hasNegation
            ? new WrapperArg.PredicateArg(List.of(), new ArrayList<>(names))
            : new WrapperArg.PredicateArg(new ArrayList<>(names), List.of());
    }

    /**
     * 解析 selectFunc 的聚合 lambda：{@code func -> func.accept(列1, 列2).values(值1, 值2)}。
     *
     * <p>收集 accept 的列引用与 values 的绑定参数值（清单 P09）。
     * T-M21-06：枚举形态 {@code selectFunc(DefaultFuncEnum.SUM, Entity::getX, ...)} 的第二参为列方法引用
     * → 单列 FuncArg（无绑定参数），与 lambda 形态并存。
     * 实参不是 lambda / 方法引用（异常代码）时降级为占位值。</p>
     */
    private static WrapperArg resolveFuncLambda(PsiExpression expression, TableInfo table) {
        if (expression instanceof PsiMethodReferenceExpression) {
            return new WrapperArg.FuncArg(
                List.of(resolveLambdaColumn((PsiMethodReferenceExpression) expression, table)), List.of());
        }
        if (!(expression instanceof PsiLambdaExpression)) {
            return new WrapperArg.ValueArg(ExpressionEvaluator.evaluate(expression));
        }
        PsiElement body = ((PsiLambdaExpression) expression).getBody();
        List<PsiMethodCallExpression> calls = body instanceof PsiMethodCallExpression
            ? collectCallChain((PsiMethodCallExpression) body)
            : List.of();
        List<ColumnRef> columns = List.of();
        List<SqlValue> values = List.of();
        for (PsiMethodCallExpression call : calls) {
            String name = call.getMethodExpression().getReferenceName();
            if ("accept".equals(name)) {
                List<ColumnRef> collected = new ArrayList<>();
                for (PsiExpression expr : call.getArgumentList().getExpressions()) {
                    if (expr instanceof PsiMethodReferenceExpression) {
                        collected.add(resolveLambdaColumn((PsiMethodReferenceExpression) expr, table));
                    }
                }
                columns = collected;
            } else if ("values".equals(name)) {
                List<SqlValue> collected = new ArrayList<>();
                for (PsiExpression expr : call.getArgumentList().getExpressions()) {
                    collected.add(ExpressionEvaluator.evaluate(expr));
                }
                values = collected;
            }
        }
        return new WrapperArg.FuncArg(columns, values);
    }

    // ------------------------------------------------------------------
    // T-MSW 车道 A：Map 字面量静态展开（自研 JPA Map 后缀算子预览的共同基础）
    // ------------------------------------------------------------------

    /**
     * Map 字面量的静态展开结果。
     *
     * @param entries  有序键值对，<b>保持源码 put/of 顺序</b>（builder 链按语义反转，见 {@link #resolveMapLiteral}）
     * @param resolved false 表示「确认是 Map 形态但键或值不可静态解析」——调用方应据此降级为
     *                 占位渲染 + warning，而不是把缺失的条目当成「没有条件」
     * @param multiEntries T-MSW：多值条目（{@code _in} / {@code _between} 用）。
     *                     {@code entries} 一个 key 只带一个 {@link SqlValue}；{@code Map.of("id_in", List.of(1, 2))} 的单值形态
     *                     会把整个 {@code List.of(1, 2)} 变成一个占位符，拿不到两个元素。本字段把列表/数组字面量
     *                     展开成多值；非多值条目退化为单元素列表，与 {@code entries} 一一对应。
     * @param notes    可见降级说明（<b>非阻断</b>）：静态还原时遇到的「不确定形态」——条件块/循环里的 put、
     *                 变量重新赋值或交给别的方法、{@code putAll} 源不可解析、其他 Map 变更方法等。
     *                 与 {@code resolved=false} 的分工：{@code resolved=false} 表示「结构本身不可知」→ 调用方阻断；
     *                 {@code notes} 表示「已知条目照常出，但条件可能不完整」→ 调用方照常出 SQL 并把说明当 warning
     *                 呈现（{@code MapParamsQueryLocator} 会把它们并进 {@code unresolvedReason}）。
     */
    public static final class ResolvedMapLiteral {
        @NotNull final List<kotlin.Pair<String, SqlValue>> entries;
        final boolean resolved;
        @NotNull final List<kotlin.Pair<String, List<SqlValue>>> multiEntries;
        @NotNull final List<String> notes;

        public ResolvedMapLiteral(@NotNull List<kotlin.Pair<String, SqlValue>> entries, boolean resolved) {
            this(entries, resolved, defaultMultiEntries(entries), List.of());
        }

        public ResolvedMapLiteral(@NotNull List<kotlin.Pair<String, SqlValue>> entries, boolean resolved,
                @NotNull List<kotlin.Pair<String, List<SqlValue>>> multiEntries, @NotNull List<String> notes) {
            this.entries = entries;
            this.resolved = resolved;
            this.multiEntries = multiEntries;
            this.notes = notes;
        }

        private static List<kotlin.Pair<String, List<SqlValue>>> defaultMultiEntries(
                List<kotlin.Pair<String, SqlValue>> entries) {
            List<kotlin.Pair<String, List<SqlValue>>> out = new ArrayList<>();
            for (kotlin.Pair<String, SqlValue> entry : entries) {
                out.add(new kotlin.Pair<>(entry.getFirst(), List.of(entry.getSecond())));
            }
            return out;
        }

        public List<kotlin.Pair<String, SqlValue>> getEntries() { return entries; }
        public List<kotlin.Pair<String, SqlValue>> entries() { return entries; }
        public boolean isResolved() { return resolved; }
        public boolean resolved() { return resolved; }
        public List<kotlin.Pair<String, List<SqlValue>>> getMultiEntries() { return multiEntries; }
        public List<kotlin.Pair<String, List<SqlValue>>> multiEntries() { return multiEntries; }
        public List<String> getNotes() { return notes; }
        public List<String> notes() { return notes; }

        /** master {@code copy} 等价：替换部分字段，其余沿用。 */
        public ResolvedMapLiteral copy(@Nullable List<kotlin.Pair<String, SqlValue>> entries,
                boolean resolved, @Nullable List<kotlin.Pair<String, List<SqlValue>>> multiEntries,
                @Nullable List<String> notes) {
            return new ResolvedMapLiteral(
                entries != null ? entries : this.entries,
                resolved,
                multiEntries != null ? multiEntries : this.multiEntries,
                notes != null ? notes : this.notes);
        }

        /** master {@code copy(notes = …)} 等价。 */
        public ResolvedMapLiteral withNotes(@NotNull List<String> notes) {
            return new ResolvedMapLiteral(entries, resolved, multiEntries, notes);
        }
    }

    /** 「是 Map 形态、内容不可知」的共享结果（不可变，可安全复用）。 */
    private static final ResolvedMapLiteral UNRESOLVED_MAP = new ResolvedMapLiteral(List.of(), false);

    /** 字面量 / 变量追踪的最大深度（防循环引用；与 {@link ExpressionEvaluator} 的追踪深度同量级）。 */
    private static final int MAP_LITERAL_MAX_DEPTH = 4;

    /** key 变量追踪的最大深度。 */
    private static final int MAP_KEY_MAX_DEPTH = 5;

    /** Hutool {@code MapBuilder} 的 put 方法名（链式，返回自身）。 */
    private static final String PUT_METHOD = "put";

    /** {@code java.util.Map.putAll}：源可静态解析时按源码位置合并（见 {@link #appendPutAllChanges}）。 */
    private static final String PUT_ALL_METHOD = "putAll";

    /** 多行调用文本压成一行用的空白切分（warning 文案不保留换行）。 */
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /** {@code java.util.Map} 的全限定名（继承判定用）。 */
    private static final String JAVA_UTIL_MAP = "java.util.Map";

    /** builder 链的终结方法：{@code build()} / Hutool {@code map()}。 */
    private static final Set<String> MAP_BUILDER_TERMINALS = Set.of("build", "map");

    /** builder 链的起点方法名（{@code MapUtil.builder(...)} / {@code MapBuilder.create()}）。 */
    private static final Set<String> MAP_BUILDER_ROOT_METHODS = Set.of("builder", "create");

    /** builder 链起点的接收者简单类名。 */
    private static final Set<String> MAP_BUILDER_RECEIVERS =
        Set.of("MapUtil", "MapBuilder", "ImmutableMap", "ImmutableSortedMap");

    /** 静态工厂形态的接收者简单类名（{@code Map.of} / {@code MapUtil.of} / {@code ImmutableMap.of} 等）。 */
    private static final Set<String> MAP_FACTORY_RECEIVERS =
        Set.of("Map", "ImmutableMap", "MapUtil", "HashMap", "LinkedHashMap", "TreeMap");

    /** 直接按类名识别的 Map 实现（类型解析失败时的兜底判据）。 */
    private static final Set<String> MAP_TYPE_NAMES = Set.of(
        "Map", "SortedMap", "NavigableMap", "ConcurrentMap", "ConcurrentNavigableMap",
        "HashMap", "LinkedHashMap", "TreeMap", "Hashtable", "WeakHashMap", "IdentityHashMap",
        "EnumMap", "ConcurrentHashMap", "ConcurrentSkipListMap", "ImmutableMap", "ImmutableSortedMap",
        "java.util.Map", "java.util.HashMap", "java.util.LinkedHashMap", "java.util.TreeMap",
        "java.util.Hashtable", "java.util.SortedMap", "java.util.NavigableMap",
        "java.util.concurrent.ConcurrentMap", "java.util.concurrent.ConcurrentHashMap",
        "java.util.concurrent.ConcurrentNavigableMap", "java.util.concurrent.ConcurrentSkipListMap",
        "java.util.WeakHashMap", "java.util.IdentityHashMap", "java.util.EnumMap");

    /**
     * T-PerfSweep36 券03：{@code resolveMapLiteral} 的 <b>O(1) 前置</b>——实参表达式「是不是 Map 形态」的
     * 纯文本浅判定，零 resolve、零类型推断（gutter 快趟专用，性能分析第十一期 §5.2 #2）。
     *
     * <p>判据与 {@link #resolveMapLiteral} 认领的形态<b>同源</b>（复用同一组接收者/类名/方法名常量），保证：</p>
     * <ul>
     *  <li>门放行的形态 resolveMapLiteral 大概率认领（点击链拿到预览，无死图标）；</li>
     *  <li>门拒掉的形态 resolveMapLiteral 也必拒（无漏图标：文本形态本就解析不出 Map）；</li>
     *  <li>判据<b>拿不到证据</b>时按保守方向拒（宁可漏判去点击链补判，不在快趟误付 resolve——
     *      计划 T6 保守方向）。</li>
     * </ul>
     *
     * <p>逐形态判据（对应 {@code resolveMapLiteral} 的形态 1~4，全部取<b>文本</b>）：</p>
     * <ol>
     *  <li>静态工厂 {@code Map.of(...)} / {@code Map.ofEntries(...)} / {@code Maps.newHashMap(...)}：调用文本头
     *      {@code 接收者.方法}，接收者 ∈ {@link #MAP_FACTORY_RECEIVERS} 且方法名 ∈ {@link #MAP_FACTORY_METHOD_NAMES}；</li>
     *  <li>builder 链 {@code MapUtil.builder(...).put(...).build()}：文本头接收者 ∈ {@link #MAP_BUILDER_RECEIVERS}
     *      且方法名 ∈ {@link #MAP_BUILDER_ROOT_METHODS}；</li>
     *  <li>{@code new HashMap<...>(...)} / {@code new HashMap<>() {{ ... }}}：{@code new} 后类名 ∈ {@link #MAP_TYPE_NAMES}；</li>
     *  <li>变量/字段引用 {@code params}：<b>两级</b>判据——① 名字词根门：引用名含 {@code param} / {@code map}
     *      （<b>大小写不敏感</b>，故 {@code params} 与驼峰 {@code queryMap} 都进 ②）；② 声明类型文本门：由
     *      {@link #declaredTypeTextOf} 零 resolve 地取声明的类型文本，裸类型简单名须 ∈ {@link #MAP_TYPE_NAMES}
     *      或以 {@link #MAP_TYPE_SUFFIX} 结尾。</li>
     * </ol>
     *
     * <p>为什么要两级（真机验收回归修复，2026-12-14）：只做 ① 时，全小写词根名（{@code paramStr} /
     * {@code mapKey} / {@code paramsJson}）会让 {@code String paramStr} 这类<b>非 Map</b> 实参也过门——快趟出图标、
     * 点击链 {@code MapParamsQueryLocator.locate} 拿不到 SQL → <b>死图标</b>（券03 前的
     * {@code MapParamsQueryLocator.isAnchor(call)} 会 resolve 出 {@code String} 而拒，故属券03 引入的回归）。
     * ② 把「名字巧合」从放行面挪回早退面：{@code params} / {@code queryMap}（声明 {@code Map<String, Object>} /
     * {@code HashMap<...>}）仍放行；{@code String paramStr} 拒。</p>
     *
     * <p>② 的取舍（为什么是文本而不是 resolve）：{@code (reference.resolve() as? PsiVariable)} 能拿到
     * 精确声明，但 resolve 正是快趟红线；改为沿祖先链<b>按作用域由内向外</b>找同名声明的
     * {@code typeElement.text}（见 {@link #declaredTypeTextOf}，零 resolve）。代价是几类声明文本取不到——
     * 跨类/带非 {@code this} 限定符的引用、继承字段、{@code var} 推断、try-with-resources 资源——这些一律
     * 按保守方向<b>拒</b>（最坏结果是该调用不出图标、用户仍可走既有 Wrapper/JPA 入口，不会出现
     * 点了没反应的死图标）。</p>
     *
     * @param expression 实参表达式（可 null——null 直接放行，交给点击链定论）
     * @return true = 可能是 Map 形态（快趟照常出标记，点击链完整判定）；false = 必不是（快趟早退）
     */
    public static boolean looksLikeMapArgument(@Nullable PsiExpression expression) {
        if (expression == null) return true;
        PsiElement current = expression;
        if (current instanceof PsiParenthesizedExpression) {
            PsiExpression inner = ((PsiParenthesizedExpression) current).getExpression();
            if (inner == null) return true;
            current = inner;
        }
        if (current instanceof PsiMethodCallExpression) {
            // 文本头 = 首个 `(` 之前的部分：Map.of / MapUtil.builder / 链式调用的链首
            String head = ((PsiMethodCallExpression) current).getText().trim();
            int paren = head.indexOf('(');
            if (paren >= 0) head = head.substring(0, paren);
            head = head.trim();
            int dot = head.lastIndexOf('.');
            if (dot <= 0) return false;
            String receiver = head.substring(0, dot);
            int receiverDot = receiver.lastIndexOf('.');
            if (receiverDot >= 0) receiver = receiver.substring(receiverDot + 1);
            String method = head.substring(dot + 1);
            return (MAP_FACTORY_RECEIVERS.contains(receiver) && MAP_FACTORY_METHOD_NAMES.contains(method))
                || (MAP_BUILDER_RECEIVERS.contains(receiver) && MAP_BUILDER_ROOT_METHODS.contains(method));
        }
        if (current instanceof PsiNewExpression) {
            // new HashMap<String, Object>() {{ ... }} → 类名取 `new ` 后、`<`/`(` 前
            String text = current.getText().trim();
            if (!text.startsWith("new ")) return false;
            String className = text.substring("new ".length()).trim()
                .split("[<(]", 2)[0].trim();
            int lastDot = className.lastIndexOf('.');
            if (lastDot >= 0) className = className.substring(lastDot + 1);
            return MAP_TYPE_NAMES.contains(className);
        }
        if (current instanceof PsiReferenceExpression) {
            String name = ((PsiReferenceExpression) current).getReferenceName();
            if (name == null) return false;
            // ① 名字词根门（O(1)）：demo 形态二的真实命名 `params` / `queryMap`。
            //    大小写不敏感——`queryMap` 这类驼峰命名要能进 ② 由类型文本定论。
            if (!name.toLowerCase(Locale.ROOT).contains(MAP_VAR_ROOT_PARAM)
                    && !name.toLowerCase(Locale.ROOT).contains(MAP_VAR_ROOT_MAP)) {
                return false;
            }
            // ② 声明类型文本门（零 resolve）：词根命中只说明「名字像」，还要看声明类型，
            //    否则 `String paramStr` 这类全小写词根名会误放行 → 死图标（见 KDoc）。
            String rawTypeName = declaredTypeTextOf((PsiReferenceExpression) current, name);
            if (rawTypeName == null) return false;
            int lt = rawTypeName.indexOf('<');
            if (lt >= 0) rawTypeName = rawTypeName.substring(0, lt);
            rawTypeName = rawTypeName.trim();
            int lastDot = rawTypeName.lastIndexOf('.');
            if (lastDot >= 0) rawTypeName = rawTypeName.substring(lastDot + 1);
            return MAP_TYPE_NAMES.contains(rawTypeName) || rawTypeName.endsWith(MAP_TYPE_SUFFIX);
        }
        // 字面量/数组/lambda/方法引用等：resolveMapLiteral 对这些形态同样一律不认领
        return false;
    }

    /**
     * 变量引用的<b>声明类型文本</b>（{@link #looksLikeMapArgument} 形态 4 的第二级判据，零 resolve）。
     *
     * <p>做法：沿祖先链按 Java 作用域<b>由内向外</b>找同名声明，命中即返回其 {@code typeElement.text}：
     * <ol>
     *  <li>局部变量——所在 {@link PsiCodeBlock} 的声明语句（含 {@code foreach} 形参）；</li>
     *  <li>形参——所在方法/构造器的形参表、lambda 形参表、{@code catch} 形参；</li>
     *  <li>字段——所在类的字段声明。</li>
     * </ol>
     *
     * <p>为什么不用 {@code reference.resolve()}：resolve 是 gutter 快趟红线（性能分析第十一期 §5.2 #2），
     * 快趟只为「形似」判定付费；声明文本够用且零 resolve。</p>
     *
     * <p><b>拿不到就返回 null</b>（调用方按保守方向拒）：带非 {@code this} 限定符的跨类引用（{@code other.params}）、
     * 继承字段、{@code var} 推断声明（{@code typeElement.text} 是 {@code var}，非 Map 名）、try-with-resources
     * 资源等。代价是这些形态<b>不出图标</b>（漏判），而不是出点了没反应的死图标。</p>
     *
     * @param reference 实参里的引用表达式
     * @param name      引用名（已过名字词根门）
     * @return 声明类型文本；声明拿不到返回 null
     */
    @Nullable
    private static String declaredTypeTextOf(@NotNull PsiReferenceExpression reference, @NotNull String name) {
        // 限定符只认 `this`（`this.params` 与裸 `params` 同作用域）；`other.params` 的声明在别处，取不到
        PsiExpression qualifier = reference.getQualifierExpression();
        if (qualifier != null && !(qualifier instanceof PsiThisExpression)) return null;
        PsiElement scope = reference.getParent();
        while (scope != null) {
            String found = null;
            if (scope instanceof PsiCodeBlock) {
                found = declaredTypeTextInBlock((PsiCodeBlock) scope, name);
            } else if (scope instanceof PsiMethod) {
                for (PsiParameter parameter : ((PsiMethod) scope).getParameterList().getParameters()) {
                    if (name.equals(parameter.getName())) {
                        found = typeText(parameter);
                        break;
                    }
                }
            } else if (scope instanceof PsiLambdaExpression) {
                PsiParameterList parameterList = ((PsiLambdaExpression) scope).getParameterList();
                if (parameterList != null) {
                    for (PsiParameter parameter : parameterList.getParameters()) {
                        if (name.equals(parameter.getName())) {
                            found = typeText(parameter);
                            break;
                        }
                    }
                }
            } else if (scope instanceof PsiCatchSection) {
                PsiParameter parameter = ((PsiCatchSection) scope).getParameter();
                if (parameter != null && name.equals(parameter.getName())) found = typeText(parameter);
            } else if (scope instanceof PsiClass) {
                for (PsiField field : ((PsiClass) scope).getFields()) {
                    if (name.equals(field.getName())) {
                        found = typeText(field);
                        break;
                    }
                }
            }
            if (found != null) return found;
            scope = scope.getParent();
        }
        return null;
    }

    /**
     * 在 {@code block} 的直接语句里找名为 {@code name} 的局部变量声明，返回其类型文本（零 resolve）。
     *
     * <p>只看<b>直接语句</b>（{@link PsiDeclarationStatement} / {@code foreach} 形参），不下钻嵌套块——嵌套块里的
     * 同名变量是另一个作用域，且下钻会引入无界遍历。{@code for (Map<..> params = ...; ...)} 这种
     * 初始化区声明不在本扫描面内（拿不到 → 调用方保守拒）。</p>
     */
    @Nullable
    private static String declaredTypeTextInBlock(@NotNull PsiCodeBlock block, @NotNull String name) {
        for (PsiStatement statement : block.getStatements()) {
            List<PsiVariable> declared;
            if (statement instanceof PsiDeclarationStatement) {
                declared = declaredVariablesOf(((PsiDeclarationStatement) statement).getDeclaredElements());
            } else if (statement instanceof PsiForeachStatement) {
                PsiParameter iterationParameter = ((PsiForeachStatement) statement).getIterationParameter();
                declared = iterationParameter == null ? List.of() : List.of(iterationParameter);
            } else {
                declared = List.of();
            }
            for (PsiVariable variable : declared) {
                if (name.equals(variable.getName())) return typeText(variable);
            }
        }
        return null;
    }

    /** 声明语句的元素数组里的变量部分（{@link PsiVariable} 过滤，零 resolve）。 */
    private static List<PsiVariable> declaredVariablesOf(PsiElement[] elements) {
        List<PsiVariable> out = new ArrayList<>(elements.length);
        for (PsiElement element : elements) {
            if (element instanceof PsiVariable) out.add((PsiVariable) element);
        }
        return out;
    }

    /** 声明的类型元素文本（Kotlin {@code typeElement?.text}）；无类型元素返回 null。 */
    @Nullable
    private static String typeText(@NotNull PsiVariable variable) {
        PsiTypeElement typeElement = variable.getTypeElement();
        return typeElement == null ? null : typeElement.getText();
    }

    /** 静态工厂形态的方法名（与 {@link #resolveMapFactoryCall} 的分支同源）。 */
    private static final Set<String> MAP_FACTORY_METHOD_NAMES = Set.of(
        "of", "ofEntries", "newHashMap", "newLinkedHashMap", "newTreeMap", "newConcurrentHashMap"
    );

    /** 变量名词根之一：{@code params} / {@code param} / {@code queryParams}（demo 形态二的真实命名，大小写不敏感匹配）。 */
    private static final String MAP_VAR_ROOT_PARAM = "param";

    /** 变量名词根之二：{@code ...Map} / {@code map}（{@code dataMap} / {@code conditionMap} / {@code queryMap}，大小写不敏感匹配）。 */
    private static final String MAP_VAR_ROOT_MAP = "map";

    /**
     * 声明类型简单名后缀：{@code *Map}（{@code QueryParamMap} / 自定义 {@code MyPageMap} 等 {@link #MAP_TYPE_NAMES}
     * 未列全的 Map 实现/别名）。与 {@link #MAP_TYPE_NAMES} 一起构成形态 4 的类型门。
     */
    private static final String MAP_TYPE_SUFFIX = "Map";

    /**
     * T-MSW：把 Map 字面量表达式静态展开为有序键值对。
     *
     * <p>识别形态（其余表达式返回 null，表示「不是 Map，不认领」）：</p>
     * <ol>
     *  <li>{@code Map.of(k1, v1, k2, v2, ...)} / {@code Map.ofEntries(Map.entry(k, v), ...)}
     *      （{@code ImmutableMap.of} / {@code MapUtil.of} 等同类静态工厂同口径）</li>
     *  <li>{@code MapUtil.builder(...).put(a, 1).put(b, 2).build()} / {@code .map()}：PSI 链由外向内，
     *      收集 put 后<b>反转成源码顺序</b>（{@link #collectCallChain} 返回由内向外，恰好即源码顺序）</li>
     *  <li>{@code new HashMap<>() {{ put(k, v); ... }}} 双括号初始化（块内语句按文档顺序）</li>
     *  <li>局部变量 / 字段引用 → 初始化表达式（仅 resolveVariables=true 时追踪），
     *      并上「变量声明之后、调用点之前」的逐条 {@code 变量.put(k, v)}（见 {@link #appendLocalPuts}）</li>
     * </ol>
     *
     * <p>键必须是字符串字面量或可追踪到字符串字面量的变量；键/值不可解析时仍返回结果，
     * 但 {@code resolved=false} 且 {@code entries} 只含已解析部分。</p>
     *
     * @param expression       待识别的表达式
     * @param resolveVariables 是否追踪局部变量初始化（false 时变量实参一律返回 null，
     *                         与 M14.6「替换 ? 占位符」配置口径一致）
     */
    @Nullable
    public static ResolvedMapLiteral resolveMapLiteral(@NotNull PsiExpression expression, boolean resolveVariables) {
        return resolveMapLiteral(expression, resolveVariables, 0);
    }

    /** Kotlin 默认参数 {@code resolveVariables = true} 等价重载。 */
    @Nullable
    public static ResolvedMapLiteral resolveMapLiteral(@NotNull PsiExpression expression) {
        return resolveMapLiteral(expression, true, 0);
    }

    @Nullable
    private static ResolvedMapLiteral resolveMapLiteral(
        @NotNull PsiExpression expression, boolean resolveVariables, int depth) {
        if (depth > MAP_LITERAL_MAX_DEPTH) return null;
        if (expression instanceof PsiParenthesizedExpression) {
            // 括号表达式：`(Map.of(...))` 剥一层括号再判
            PsiExpression inner = ((PsiParenthesizedExpression) expression).getExpression();
            return inner != null ? resolveMapLiteral(inner, resolveVariables, depth + 1) : null;
        }
        if (expression instanceof PsiMethodCallExpression) {
            // Map.of / Map.ofEntries / MapUtil.of；不是静态工厂时再试 builder 链（build/map 终结）
            PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
            ResolvedMapLiteral factory = resolveMapFactoryCall(call, resolveVariables);
            return factory != null ? factory : resolveMapBuilderChain(call, resolveVariables);
        }
        if (expression instanceof PsiNewExpression) {
            // new HashMap<>() / new HashMap<>() {{ put(...) }}
            return resolveNewMapLiteral((PsiNewExpression) expression, resolveVariables);
        }
        if (expression instanceof PsiReferenceExpression) {
            // 变量引用 → 初始化表达式（关闭变量追踪时不认领）
            return resolveVariables
                ? resolveVariableMap((PsiReferenceExpression) expression, resolveVariables, depth) : null;
        }
        return null;
    }

    /**
     * 变量引用 → 初始化表达式递归解析，再并上<b>变量声明之后、调用点之前</b>的逐条 {@code put}。
     *
     * <p>初始化表达式不是 Map 字面量（或没有初始化，例如方法形参）时，只有<b>声明类型确为 Map</b>
     * 才返回「Map 形态但不可解析」——类型不是 Map 的变量不认领（返回 null），避免把任意
     * 变量实参当成 Map 条件容器。</p>
     */
    @Nullable
    private static ResolvedMapLiteral resolveVariableMap(
        @NotNull PsiReferenceExpression reference, boolean resolveVariables, int depth) {
        PsiElement target;
        try {
            target = reference.resolve();
        } catch (Throwable ignored) {
            return null;
        }
        if (!(target instanceof PsiVariable)) return null;
        PsiVariable variable = (PsiVariable) target;
        PsiExpression initializer = variable.getInitializer();
        if (initializer != null) {
            ResolvedMapLiteral base = resolveMapLiteral(initializer, resolveVariables, depth + 1);
            if (base != null) {
                // 初始化内容不可知（new HashMap<>(source) / MapUtil.newHashMap(capacity)）时保持原结论：
                // 此时后续 put 只是**部分**内容，合并进来会把「部分条件」伪装成「全部条件」，比不还原更误导
                if (!base.resolved) return base;
                return appendLocalPuts(base, variable, reference, resolveVariables, depth);
            }
        }
        return isMapType(variable.getType()) ? UNRESOLVED_MAP : null;
    }

    /**
     * 把「局部变量逐条 {@code put} / {@code putAll}」并进初始化结果（初始化条目在前，其余按源码顺序追加）。
     *
     * <p>场景（用户代码里最常见的形态，{@code CoreCurdService.findById} 同形）：</p>
     * <pre>{@code
     * Map<String, Object> params = new HashMap<>();
     * params.put("username_like", username);
     * params.putAll(baseParams);              // 源可静态解析 → 按源码位置合并
     * params.put("status_eq", status);
     * return repository.findAllByParams(params);
     * }</pre>
     * <p>修复前只取 {@code variable.initializer}，空 {@code new HashMap<>()} 被当成<b>空 Map</b>——WHERE 整段消失、
     * 面板退化成全表查询。这里按 {@link #collectLocalPuts} 的保守判据把 put / putAll 语句并进来；
     * 静态判不了的形态（条件块/循环里的 put、重新赋值、{@code putAll} 源不可解析、其他变更方法）
     * <b>不猜内容</b>，只把说明写进 {@link ResolvedMapLiteral#notes}——已知条目照常出，warning 说明条件
     * 可能不完整（这些 warning <b>不得</b>把 {@code resolved} 置 false，否则整条 SQL 都不出了）。</p>
     */
    @NotNull
    private static ResolvedMapLiteral appendLocalPuts(
        @NotNull ResolvedMapLiteral base,
        @NotNull PsiVariable variable,
        @NotNull PsiReferenceExpression reference,
        boolean resolveVariables,
        int depth) {
        LocalChangeScan scan = collectLocalPuts(variable, reference, resolveVariables, depth);
        List<String> notes = new ArrayList<>(base.notes);
        for (String note : scan.notes) {
            if (!notes.contains(note)) notes.add(note);
        }
        if (scan.items.isEmpty()) return notes.equals(base.notes) ? base : base.withNotes(notes);
        List<kotlin.Pair<String, SqlValue>> entries = new ArrayList<>(base.entries);
        List<kotlin.Pair<String, List<SqlValue>>> multiEntries = new ArrayList<>(base.multiEntries);
        boolean resolved = base.resolved;
        for (LocalChange item : scan.items) {
            if (item instanceof LocalChangePut) {
                PsiMethodCallExpression call = ((LocalChangePut) item).call;
                PsiExpression[] args = call.getArgumentList().getExpressions();
                String key = args.length < 2 ? null : resolveMapKeyText(args[0], 0);
                if (key == null) {
                    resolved = false;
                    continue;
                }
                entries.add(new kotlin.Pair<>(key, mapValueOf(args[1], resolveVariables)));
                multiEntries.add(new kotlin.Pair<>(key, mapValuesOf(args[1], resolveVariables)));
            } else if (item instanceof LocalChangeEntries) {
                LocalChangeEntries change = (LocalChangeEntries) item;
                entries.addAll(change.entries);
                multiEntries.addAll(change.multiEntries);
            }
        }
        return new ResolvedMapLiteral(entries, resolved, multiEntries, notes);
    }

    /** 局部变量变更：一条 {@code 变量.put(k, v)}。 */
    private static final class LocalChangePut extends LocalChange {
        final PsiMethodCallExpression call;

        LocalChangePut(PsiMethodCallExpression call) {
            this.call = call;
        }
    }

    /** 局部变量变更：{@code 变量.putAll(source)} 且 source 已静态展开成键值对。 */
    private static final class LocalChangeEntries extends LocalChange {
        final List<kotlin.Pair<String, SqlValue>> entries;
        final List<kotlin.Pair<String, List<SqlValue>>> multiEntries;

        LocalChangeEntries(List<kotlin.Pair<String, SqlValue>> entries,
                           List<kotlin.Pair<String, List<SqlValue>>> multiEntries) {
            this.entries = entries;
            this.multiEntries = multiEntries;
        }
    }

    /** 局部变量变更基类（master {@code sealed class LocalChange} 的静态承载）。 */
    private abstract static class LocalChange {
    }

    /**
     * 局部变量变更的收集结果。
     *
     * @param items 按源码顺序、可静态合并的变更（{@code put} / 可解析的 {@code putAll}）
     * @param notes 静态判不了但<b>必须让用户看见</b>的降级说明（条件块或循环里的 put、重新赋值、
     *              {@code putAll} 源不可解析、其他 Map 变更方法等）——不阻断，只说明条件可能不完整
     */
    private static final class LocalChangeScan {
        final List<LocalChange> items;
        final List<String> notes;

        LocalChangeScan(List<LocalChange> items, List<String> notes) {
            this.items = items;
            this.notes = notes;
        }
    }

    /** 「收不到任何变更、也没有 warning」的共享结果（字段 / 形参 / for-init 落不到代码块的形态）。 */
    private static final LocalChangeScan EMPTY_LOCAL_CHANGE = new LocalChangeScan(List.of(), List.of());

    /**
     * 收集「变量声明之后、引用表达式之前」的局部 Map 变更。
     *
     * <p>保守口径（宁可少还原，不可猜错）：</p>
     * <ul>
     *  <li>只认<b>同一个 {@link PsiCodeBlock}</b> 内、变量声明语句之后、调用语句之前的语句；</li>
     *  <li>{@code 变量.put(k, v)} 直接收；{@code 变量.putAll(source)} 只在 source 能用 {@link #resolveMapLiteral}
     *      静态展开时收（按源码位置合并），否则保留已知条目 + warning；</li>
     *  <li>调用点本身也必须落在同一代码块（其直接语句是块的孩子）——条件块 / 循环 / 嵌套 lambda
     *      里的调用与 put 的相对顺序不可静态判定，内容一律从初始化结论起算，只给 warning；</li>
     *  <li>块内出现「提到本变量的其他顶层语句」（重新赋值、{@code remove} / {@code clear}、把变量传给别的方法）
     *      或任何非顶层语句提到本变量（{@code if (x) params.put(...)} / {@code for (...) { params.put(...) }}）
     *      → 记一条 {@link LocalChangeScan#notes}，<b>不丢弃已收集到的条目</b>。</li>
     * </ul>
     */
    @NotNull
    private static LocalChangeScan collectLocalPuts(
        @NotNull PsiVariable variable,
        @NotNull PsiReferenceExpression reference,
        boolean resolveVariables,
        int depth) {
        // 局部变量：PsiLocalVariable 的父是声明语句、祖父才是代码块；字段/形参/for-init 都落不到代码块
        if (!(variable.getParent() != null && variable.getParent().getParent() instanceof PsiCodeBlock)) {
            return EMPTY_LOCAL_CHANGE;
        }
        PsiCodeBlock block = (PsiCodeBlock) variable.getParent().getParent();
        PsiElement declaration = variable.getParent();
        PsiStatement callStatement = PsiTreeUtil.getParentOfType(reference, PsiStatement.class);
        if (callStatement == null) return EMPTY_LOCAL_CHANGE;
        if (callStatement.getParent() != block) {
            return new LocalChangeScan(List.of(), List.of(noteCallNotTopLevel(variable)));
        }
        List<LocalChange> items = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (PsiStatement statement : block.getStatements()) {
            if (statement == declaration) continue;
            if (statement == callStatement) break;
            PsiMethodCallExpression call = null;
            if (statement instanceof PsiExpressionStatement) {
                PsiExpression expression = ((PsiExpressionStatement) statement).getExpression();
                if (expression instanceof PsiMethodCallExpression) call = (PsiMethodCallExpression) expression;
            }
            if (call != null && refersToVariable(call.getMethodExpression().getQualifierExpression(), variable)) {
                String name = call.getMethodExpression().getReferenceName();
                if (PUT_METHOD.equals(name)) {
                    items.add(new LocalChangePut(call));
                } else if (PUT_ALL_METHOD.equals(name)) {
                    appendPutAllChanges(call, items, notes, resolveVariables, depth);
                } else {
                    // params.remove(...) / params.clear() 同样改了内容，静态不可知
                    notes.add(noteOtherMutation(call));
                }
                continue;
            }
            appendMentionNote(statement, variable, notes);
        }
        List<String> distinctNotes = new ArrayList<>(new LinkedHashSet<>(notes));
        return new LocalChangeScan(items, distinctNotes);
    }

    /**
     * {@code 变量.putAll(source)} 的合并。
     *
     * <ul>
     *  <li>source 可静态展开 → 按<b>源码位置</b>并入（前面的 put 在前、后面的 put 在后，顺序由
     *      {@link #collectLocalPuts} 的循环保证），source 自身的 warning 一并带出；</li>
     *  <li>source 不可解析（{@code null}）或只部分可解析 → 已解析条目照样并入，另加一条 warning。</li>
     * </ul>
     *
     * <p>部分可解析（{@code resolved=false} 但已有条目，例如源 Map 里混了运行时 key）<b>不</b>把
     * {@code resolved} 置 false：那会让整条 SQL 都不出，用户连已解析的那几条也看不到；这里靠
     * warning 说明「条件可能不完整」。</p>
     */
    private static void appendPutAllChanges(
        @NotNull PsiMethodCallExpression call,
        @NotNull List<LocalChange> items,
        @NotNull List<String> notes,
        boolean resolveVariables,
        int depth) {
        PsiExpression[] expressions = call.getArgumentList().getExpressions();
        PsiExpression source = expressions.length == 1 ? expressions[0] : null;
        ResolvedMapLiteral literal = source != null
            ? resolveMapLiteral(source, resolveVariables, depth + 1) : null;
        if (literal != null) {
            if (!literal.entries.isEmpty()) {
                items.add(new LocalChangeEntries(literal.entries, literal.multiEntries));
            }
            notes.addAll(literal.notes);
            if (literal.resolved) return;
        }
        notes.add("putAll 的源不可静态解析，条件可能不完整: " + oneLine(call.getText()));
    }

    /** 非顶层语句里提到本变量时的可见说明（条件块/循环 vs 重新赋值/交给别的方法）。 */
    private static void appendMentionNote(PsiElement statement, PsiVariable variable, List<String> notes) {
        List<PsiReferenceExpression> references = variableReferences(statement, variable);
        if (references.isEmpty()) return;
        boolean conditional = false;
        for (PsiReferenceExpression reference : references) {
            if (isInsideConditionalOrLoop(reference, statement)) {
                conditional = true;
                break;
            }
        }
        notes.add(conditional
            ? "条件块/循环内的 put 未静态还原，条件可能不完整: " + variable.getName()
            : "局部变量在调用前被重新赋值或交给其他方法，未静态还原: " + variable.getName());
    }

    /** {@code element} 是否为「裸引用且解析到 {@code variable}」（按 PSI 身份判定，不看名字）。 */
    private static boolean refersToVariable(@Nullable PsiElement element, @NotNull PsiVariable variable) {
        if (!(element instanceof PsiReferenceExpression)) return false;
        PsiReferenceExpression reference = (PsiReferenceExpression) element;
        if (reference.getQualifierExpression() != null) return false;
        if (!java.util.Objects.equals(reference.getReferenceName(), variable.getName())) return false;
        try {
            return reference.resolve() == variable;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** {@code element} 子树内解析到 {@code variable} 的引用（先按名字筛，命中才 resolve）。 */
    @NotNull
    private static List<PsiReferenceExpression> variableReferences(
        @NotNull PsiElement element, @NotNull PsiVariable variable) {
        String name = variable.getName();
        List<PsiReferenceExpression> out = new ArrayList<>();
        for (PsiReferenceExpression reference : PsiTreeUtil.collectElementsOfType(
                element, PsiReferenceExpression.class)) {
            if (!java.util.Objects.equals(reference.getReferenceName(), name)) continue;
            try {
                if (reference.resolve() == variable) out.add(reference);
            } catch (Throwable ignored) {
                // resolve 失败按未命中处理
            }
        }
        return out;
    }

    /**
     * {@code reference} 与 {@code boundary} 之间是否隔着条件 / 循环 / 闭包结构——隔着时该变更在运行期可能
     * 执行 0 次或多次，条目数与顺序都不可静态判定。
     */
    private static boolean isInsideConditionalOrLoop(@NotNull PsiElement reference, @NotNull PsiElement boundary) {
        PsiElement current = reference;
        while (current != null) {
            // 边界语句自身就是条件/循环时（if (x) params.put(...) / for (…) params.put(...)）
            // 也属于「可能执行 0 次或多次」——先判类型再看是否走到边界
            if (current instanceof PsiIfStatement || current instanceof PsiForStatement
                || current instanceof PsiForeachStatement
                || current instanceof PsiWhileStatement || current instanceof PsiDoWhileStatement
                || current instanceof PsiSwitchStatement
                || current instanceof PsiLambdaExpression) {
                return true;
            }
            if (current == boundary) return false;
            current = current.getParent();
        }
        return false;
    }

    /** 调用点不在代码块顶层（{@code if (x) repo.findByParams(params)}）：与 put 的相对顺序不可静态判定。 */
    @NotNull
    private static String noteCallNotTopLevel(@NotNull PsiVariable variable) {
        return "调用点不在代码块顶层，变量填充未静态还原，条件可能不完整: " + variable.getName();
    }

    /** 变量上的其他变更方法（{@code remove} / {@code clear} / {@code replaceAll}…）：内容静态不可知。 */
    @NotNull
    private static String noteOtherMutation(@NotNull PsiMethodCallExpression call) {
        return "局部变量的其他变更方法未静态还原，条件可能不完整: " + oneLine(call.getText());
    }

    /** 多行调用文本压成一行（warning 是面板上的一句话，不保留换行与缩进）。 */
    @NotNull
    private static String oneLine(@NotNull String text) {
        return WHITESPACE.matcher(text.trim()).replaceAll(" ").trim();
    }

    /**
     * 静态工厂形态：{@code Map.of} / {@code Map.ofEntries} / {@code MapUtil.of} / {@code MapUtil.newHashMap()}。
     *
     * <p>返回 null 表示「接收者/方法名不构成 Map 静态工厂」（交给 builder 链分支继续判）。</p>
     */
    @Nullable
    private static ResolvedMapLiteral resolveMapFactoryCall(
        @NotNull PsiMethodCallExpression call, boolean resolveVariables) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null) return null;
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier == null) return null;
        String receiver = qualifier.getText();
        int dot = receiver.lastIndexOf('.');
        if (dot >= 0) receiver = receiver.substring(dot + 1);
        if (!MAP_FACTORY_RECEIVERS.contains(receiver)) return null;
        PsiExpression[] expressions = call.getArgumentList().getExpressions();
        switch (methodName) {
            case "of":
                return entriesOfPairs(expressions, resolveVariables);
            case "ofEntries":
                return entriesOfEntries(expressions, resolveVariables);
            // Hutool MapUtil.newHashMap(...)：无实参 = 空 Map；带实参（容量/源 Map）内容不可知
            case "newHashMap":
            case "newLinkedHashMap":
            case "newTreeMap":
            case "newConcurrentHashMap":
                return expressions.length == 0
                    ? new ResolvedMapLiteral(List.of(), true) : UNRESOLVED_MAP;
            default:
                return null;
        }
    }

    /** {@code Map.of(k1, v1, k2, v2, ...)}：实参两两一组；奇数个实参视为不可解析（源码不会编译过）。 */
    @NotNull
    private static ResolvedMapLiteral entriesOfPairs(PsiExpression[] expressions, boolean resolveVariables) {
        List<kotlin.Pair<String, SqlValue>> entries = new ArrayList<>();
        List<kotlin.Pair<String, List<SqlValue>>> multiEntries = new ArrayList<>();
        boolean resolved = expressions.length % 2 == 0;
        int index = 0;
        while (index + 1 < expressions.length) {
            String key = resolveMapKeyText(expressions[index], 0);
            if (key == null) {
                resolved = false;
            } else {
                entries.add(new kotlin.Pair<>(key, mapValueOf(expressions[index + 1], resolveVariables)));
                multiEntries.add(new kotlin.Pair<>(key, mapValuesOf(expressions[index + 1], resolveVariables)));
            }
            index += 2;
        }
        return new ResolvedMapLiteral(entries, resolved, multiEntries, List.of());
    }

    /** {@code Map.ofEntries(Map.entry(k, v), ...)}：每个实参必须是 {@code entry(k, v)} 调用。 */
    @NotNull
    private static ResolvedMapLiteral entriesOfEntries(PsiExpression[] expressions, boolean resolveVariables) {
        List<kotlin.Pair<String, SqlValue>> entries = new ArrayList<>();
        List<kotlin.Pair<String, List<SqlValue>>> multiEntries = new ArrayList<>();
        boolean resolved = true;
        for (PsiExpression expression : expressions) {
            PsiMethodCallExpression entryCall = expression instanceof PsiMethodCallExpression
                ? (PsiMethodCallExpression) expression : null;
            PsiExpression[] entryArgs = entryCall != null
                ? entryCall.getArgumentList().getExpressions() : null;
            if (entryCall == null || !"entry".equals(entryCall.getMethodExpression().getReferenceName())
                || entryArgs == null || entryArgs.length < 2) {
                resolved = false;
                continue;
            }
            String key = resolveMapKeyText(entryArgs[0], 0);
            if (key == null) {
                resolved = false;
            } else {
                entries.add(new kotlin.Pair<>(key, mapValueOf(entryArgs[1], resolveVariables)));
                multiEntries.add(new kotlin.Pair<>(key, mapValuesOf(entryArgs[1], resolveVariables)));
            }
        }
        return new ResolvedMapLiteral(entries, resolved, multiEntries, List.of());
    }

    /**
     * builder 链形态：{@code MapUtil.builder(...).put(a, 1).put(b, 2).build()} / {@code .map()}。
     *
     * <p>顺序：PSI 外层是<b>最后一次</b> put，{@link #collectCallChain} 由内向外回溯，得到的 put 列表
     * 恰好是源码顺序（{@code a} 在前），无需再反转。</p>
     *
     * <p>链上与链首的对象识别：</p>
     * <ul>
     *  <li>链首若是 {@code MapUtil.builder(...)} / {@code MapBuilder.create()} 调用，从第二个元素起算 put；</li>
     *  <li>链首落在<b>指向 builder 初始化的变量</b>上（{@code MapBuilder<K, V> b = MapUtil.builder(); b.put(...)}）
     *      时按同一口径识别；</li>
     *  <li>链上出现 put 以外的中段调用（{@code remove} / {@code extend} 等）、或链首不是上述两种形态，
     *      一律返回 null（不猜语义，防止误吃 Lombok {@code Xxx.builder()...build()} 这类非 Map 链）。</li>
     * </ul>
     */
    @Nullable
    private static ResolvedMapLiteral resolveMapBuilderChain(
        @NotNull PsiMethodCallExpression call, boolean resolveVariables) {
        String terminal = call.getMethodExpression().getReferenceName();
        if (terminal == null || !MAP_BUILDER_TERMINALS.contains(terminal)) return null;
        List<PsiMethodCallExpression> chain = collectCallChain(call);
        // 链首是否就是 builder 根调用（是则跳过它，它自己不是 put）
        boolean rootIsCall = chain.size() >= 2 && isMapBuilderRoot(chain.get(0), 0);
        int from = rootIsCall ? 1 : 0;
        List<PsiMethodCallExpression> puts =
            chain.subList(from, Math.max(from, chain.size() - 1));
        for (PsiMethodCallExpression put : puts) {
            if (!PUT_METHOD.equals(put.getMethodExpression().getReferenceName())) return null;
        }
        if (!rootIsCall) {
            // 链首不是 builder 根调用时，它必须挂在指向 builder 的变量/字段上
            PsiExpression rootQualifier = puts.isEmpty()
                ? call.getMethodExpression().getQualifierExpression()
                : puts.get(0).getMethodExpression().getQualifierExpression();
            if (!isMapBuilderRoot(rootQualifier, 0)) return null;
        }
        List<kotlin.Pair<String, SqlValue>> entries = new ArrayList<>();
        List<kotlin.Pair<String, List<SqlValue>>> multiEntries = new ArrayList<>();
        boolean resolved = true;
        for (PsiMethodCallExpression put : puts) {
            PsiExpression[] args = put.getArgumentList().getExpressions();
            if (args.length < 2) {
                resolved = false;
                continue;
            }
            String key = resolveMapKeyText(args[0], 0);
            if (key == null) {
                resolved = false;
            } else {
                entries.add(new kotlin.Pair<>(key, mapValueOf(args[1], resolveVariables)));
                multiEntries.add(new kotlin.Pair<>(key, mapValuesOf(args[1], resolveVariables)));
            }
        }
        return new ResolvedMapLiteral(entries, resolved, multiEntries, List.of());
    }

    /**
     * builder 链起点判定：{@code MapUtil.builder(...)} / {@code MapBuilder.create()}，
     * 或指向这种初始化的局部变量（{@code MapBuilder<K, V> b = MapUtil.builder();} 之后的 {@code b.put(...)}）。
     */
    private static boolean isMapBuilderRoot(@Nullable PsiExpression expression, int depth) {
        if (expression == null || depth > MAP_LITERAL_MAX_DEPTH) return false;
        if (expression instanceof PsiReferenceExpression) {
            PsiElement target;
            try {
                target = ((PsiReferenceExpression) expression).resolve();
            } catch (Throwable ignored) {
                return false;
            }
            if (!(target instanceof PsiVariable)) return false;
            return isMapBuilderRoot(((PsiVariable) target).getInitializer(), depth + 1);
        }
        if (!(expression instanceof PsiMethodCallExpression)) return false;
        PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
        String rootMethodName = call.getMethodExpression().getReferenceName();
        if (rootMethodName == null || !MAP_BUILDER_ROOT_METHODS.contains(rootMethodName)) return false;
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier == null) return false;
        String receiver = qualifier.getText();
        int dot = receiver.lastIndexOf('.');
        if (dot >= 0) receiver = receiver.substring(dot + 1);
        return MAP_BUILDER_RECEIVERS.contains(receiver);
    }

    /**
     * {@code new HashMap<>()} / {@code new HashMap<>() {{ put(k, v); ... }}}。
     *
     * <ul>
     *  <li>无匿名类体：无实参 = 空 Map（可解析）；带实参（{@code new HashMap<>(source)}）内容不可知；</li>
     *  <li>双括号初始化：块内 {@code put} 调用按<b>文档顺序</b>收集（就是源码顺序，不需反转）。</li>
     * </ul>
     */
    @Nullable
    private static ResolvedMapLiteral resolveNewMapLiteral(
        @NotNull PsiNewExpression expression, boolean resolveVariables) {
        if (!isMapType(expression.getType())) return null;
        PsiElement[] initializers = expression.getAnonymousClass() != null
            ? expression.getAnonymousClass().getInitializers() : null;
        if (initializers == null || initializers.length == 0) {
            boolean hasConstructorArgs = expression.getArgumentList() != null
                && expression.getArgumentList().getExpressions().length > 0;
            return hasConstructorArgs ? UNRESOLVED_MAP : new ResolvedMapLiteral(List.of(), true);
        }
        List<kotlin.Pair<String, SqlValue>> entries = new ArrayList<>();
        List<kotlin.Pair<String, List<SqlValue>>> multiEntries = new ArrayList<>();
        boolean resolved = true;
        for (PsiElement initializer : initializers) {
            for (PsiMethodCallExpression put : PsiTreeUtil.collectElementsOfType(
                    initializer, PsiMethodCallExpression.class)) {
                if (!PUT_METHOD.equals(put.getMethodExpression().getReferenceName())) continue;
                PsiExpression[] args = put.getArgumentList().getExpressions();
                if (args.length < 2) {
                    resolved = false;
                    continue;
                }
                String key = resolveMapKeyText(args[0], 0);
                if (key == null) {
                    resolved = false;
                } else {
                    entries.add(new kotlin.Pair<>(key, mapValueOf(args[1], resolveVariables)));
                    multiEntries.add(new kotlin.Pair<>(key, mapValuesOf(args[1], resolveVariables)));
                }
            }
        }
        return new ResolvedMapLiteral(entries, resolved, multiEntries, List.of());
    }

    /**
     * Map key → 字符串：只认字符串字面量，或<b>可追踪到字符串字面量</b>的变量/字段引用
     * （{@code static final String K = "name_like";}）。追踪不到 → null（调用方置 resolved=false）。
     *
     * <p>key 是结构信息（决定列与算子），不受 resolveVariables 开关影响——关掉变量替换只影响
     * <b>值</b>是否内联，不该让整条条件消失。</p>
     */
    @Nullable
    private static String resolveMapKeyText(@Nullable PsiExpression expression, int depth) {
        if (expression == null || depth > MAP_KEY_MAX_DEPTH) return null;
        if (expression instanceof PsiLiteralExpression) {
            Object value = ((PsiLiteralExpression) expression).getValue();
            return value instanceof String ? (String) value : null;
        }
        if (expression instanceof PsiParenthesizedExpression) {
            PsiExpression inner = ((PsiParenthesizedExpression) expression).getExpression();
            return resolveMapKeyText(inner, depth + 1);
        }
        if (expression instanceof PsiReferenceExpression) {
            PsiElement target;
            try {
                target = ((PsiReferenceExpression) expression).resolve();
            } catch (Throwable ignored) {
                return null;
            }
            if (!(target instanceof PsiVariable)) return null;
            PsiExpression initializer = ((PsiVariable) target).getInitializer();
            if (initializer == null) return null;
            return resolveMapKeyText(initializer, depth + 1);
        }
        return null;
    }

    /**
     * Map 多值求值（T-MSW {@code _in} / {@code _between}）：把 {@code List.of(...)} / {@code Set.of(...)} /
     * {@code Arrays.asList(...)} / 数组字面量展开成多个 {@link SqlValue}；其余表达式退化为单元素列表。
     */
    private static List<SqlValue> mapValuesOf(@NotNull PsiExpression expression, boolean resolveVariables) {
        if (expression instanceof PsiMethodCallExpression) {
            PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
            String name = call.getMethodExpression().getReferenceName();
            PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
            String receiver = qualifier != null ? qualifier.getText() : null;
            if (receiver != null) {
                int dot = receiver.lastIndexOf('.');
                if (dot >= 0) receiver = receiver.substring(dot + 1);
            }
            if (receiver != null && MULTI_VALUE_RECEIVERS.contains(receiver)
                && name != null && MULTI_VALUE_METHODS.contains(name)) {
                List<SqlValue> out = new ArrayList<>();
                for (PsiExpression element : call.getArgumentList().getExpressions()) {
                    out.add(mapValueOf(element, resolveVariables));
                }
                return out;
            }
        }
        if (expression instanceof PsiNewExpression) {
            PsiNewExpression newExpression = (PsiNewExpression) expression;
            if (newExpression.getArrayInitializer() != null) {
                List<SqlValue> out = new ArrayList<>();
                for (PsiElement element : newExpression.getArrayInitializer().getInitializers()) {
                    if (element instanceof PsiExpression) {
                        out.add(mapValueOf((PsiExpression) element, resolveVariables));
                    }
                }
                return out;
            }
        }
        return List.of(mapValueOf(expression, resolveVariables));
    }

    /** 多值静态工厂的接收者简单类名。 */
    private static final Set<String> MULTI_VALUE_RECEIVERS =
        Set.of("List", "Set", "Arrays", "CollUtil", "CollectionUtil");

    /** 多值静态工厂的方法名。 */
    private static final Set<String> MULTI_VALUE_METHODS = Set.of(
        "of", "asList", "newArrayList", "newHashSet", "singletonList", "singleton"
    );

    /** Map 值求值：与常规实参同口径（开关关闭时恒占位符，源码常量恒内联）。 */
    private static SqlValue mapValueOf(@NotNull PsiExpression expression, boolean resolveVariables) {
        return resolveVariables
            ? ExpressionEvaluator.evaluate(expression)
            : new SqlValue.Placeholder(expression.getText());
    }

    /** 类型是否为 Map：先按类名（{@code resolve()} 失败时用 presentableText 兜底），再按继承链判定。 */
    private static boolean isMapType(@Nullable PsiType type) {
        if (type == null) return false;
        String className = null;
        if (type instanceof PsiClassType) {
            PsiClass resolved = ((PsiClassType) type).resolve();
            if (resolved != null) className = resolved.getName();
        }
        if (className == null) {
            String presentable = type.getPresentableText();
            int lt = presentable.indexOf('<');
            if (lt >= 0) presentable = presentable.substring(0, lt);
            int dot = presentable.lastIndexOf('.');
            className = dot >= 0 ? presentable.substring(dot + 1) : presentable;
        }
        if (MAP_TYPE_NAMES.contains(className)) return true;
        try {
            return InheritanceUtil.isInheritor(type, JAVA_UTIL_MAP);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
