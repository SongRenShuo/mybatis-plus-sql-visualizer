package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.model.LimitClause;
import com.intellij.psi.PsiMethod;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 自定义 DAO 方法的 HQL 查询信息（CustomDaoHqlLocator 产物）。
 *
 * @param hql            HQL 字符串（字面量直接取值；变量引用或拼接时为拼接结果）
 * @param isLiteralHql   hql 是否为纯字面量（true=直接字面量；false=变量引用或拼接）
 * @param entityClassName 从 HQL 的 FROM 子句提取的实体类名（驼峰标识符）；null 表示未提取到。
 *                       {@code kind} 为 NAMED_QUERY 时恒为 null（实体须经 NamedQueryLocator.findByQueryName 按名回查）
 * @param parameters     参数列表（以 HQL 中 :paramName 为主，值从方法参数中按名匹配）
 * @param method         HQL 所在 PsiMethod；<b>可空</b>（D3 起）——Java 认领路径恒非空
 *                       （CustomDaoHqlLocator.locateFromCall 拿不到宿主 PsiMethod 就返回 null），
 *                       Kotlin 承载路径（CustomDaoHqlKotlinLocator / KtDaoHqlTextDetector）恒为 null：
 *                       Kotlin 的宿主是 KtNamedFunction（不是 PsiMethod），且 Kotlin 侧不做方法参数/分页解析。
 *                       可空化的依据＝全部消费点早已按可空处理（SqlPreviewService 内一律 {@code info.method ?: anchor}），
 *                       未新增任何分支
 * @param paramSource    参数传递方式（name-value 交替 / Map / 位置参数 / 无额外参数）
 * @param kind           查询承载类别（T-J12；默认 HQL，既有调用方语义不变）
 * @param limit          分页实参模型（T-CustomDaoPageArgs；null＝未识别到分页形参 / {@code max<=0} 不设分页 /
 *                       被调方法解析不到即 fail-open）。与 converter/jpa 的 JpaQueryEnhancer
 *                       的 Pageable 链同一模型、同一渲染入口（Dialect.renderLimit）
 * @param limitParamNames 分页占位符名（升序＝SQL 中 {@code ?} 出现顺序：先 offset 后 count）；字面量实参时为空
 */
public final class CustomDaoHqlInfo {
    /** HQL 字符串（字面量直接取值；变量引用或拼接时为拼接结果）。 */
    private final @NotNull String hql;
    /** hql 是否为纯字面量（true=直接字面量；false=变量引用或拼接）。 */
    private final boolean literalHql;
    /** 从 HQL 的 FROM 子句提取的实体类名（驼峰标识符）；null 表示未提取到。 */
    private final @Nullable String entityClassName;
    /** 参数列表（以 HQL 中 :paramName 为主，值从方法参数中按名匹配）。 */
    private final @NotNull List<HqlParameter> parameters;
    /** HQL 所在 PsiMethod（Kotlin 承载路径为 null）。 */
    private final @Nullable PsiMethod method;
    /** 参数传递方式（name-value 交替 / Map / 位置参数 / 无额外参数）。 */
    private final @NotNull ParamSource paramSource;

    private final @Nullable DaoQueryKind kind;
    /** T-CustomDaoPageArgs：分页实参模型；null＝不设分页。 */
    private final @Nullable LimitClause limit;
    /** T-CustomDaoPageArgs：分页占位符名（SQL 中 {@code ?} 出现顺序）；字面量实参时为空。 */
    private final @NotNull List<String> limitParamNames;

    public CustomDaoHqlInfo(@NotNull String hql, boolean isLiteralHql, @Nullable String entityClassName, @NotNull List<HqlParameter> parameters, @Nullable PsiMethod method, @NotNull ParamSource paramSource) {
        this(hql, isLiteralHql, entityClassName, parameters, method, paramSource, DaoQueryKind.HQL);
    }

    public CustomDaoHqlInfo(@NotNull String hql, boolean isLiteralHql, @Nullable String entityClassName, @NotNull List<HqlParameter> parameters, @Nullable PsiMethod method, @NotNull ParamSource paramSource, @Nullable DaoQueryKind kind) {
        this(hql, isLiteralHql, entityClassName, parameters, method, paramSource, kind, null, List.of());
    }

    public CustomDaoHqlInfo(@NotNull String hql, boolean isLiteralHql, @Nullable String entityClassName, @NotNull List<HqlParameter> parameters, @Nullable PsiMethod method, @NotNull ParamSource paramSource, @Nullable DaoQueryKind kind, @Nullable LimitClause limit, @NotNull List<String> limitParamNames) {

        this.hql = hql;
        this.literalHql = isLiteralHql;
        this.entityClassName = entityClassName;
        this.parameters = parameters;
        this.method = method;
        this.paramSource = paramSource;
        this.kind = kind;
        this.limit = limit;
        this.limitParamNames = List.copyOf(limitParamNames);
    }

    public @NotNull String getHql() { return hql; }
    public @NotNull String hql() { return hql; }
    public boolean isLiteralHql() { return literalHql; }
    public @Nullable String getEntityClassName() { return entityClassName; }
    public @Nullable String entityClassName() { return entityClassName; }
    public @NotNull List<HqlParameter> getParameters() { return parameters; }
    public @NotNull List<HqlParameter> parameters() { return parameters; }
    /** @deprecated D3 起可空——Kotlin 承载路径恒 null；调用方应改用 {@link #methodNullable()}。 */
    @Deprecated
    public @NotNull PsiMethod getMethod() { return java.util.Objects.requireNonNull(method, "method==null (Kotlin 承载路径)；改用 methodNullable()"); }
    /** @deprecated D3 起可空——Kotlin 承载路径恒 null；调用方应改用 {@link #methodNullable()}。 */
    @Deprecated
    public @NotNull PsiMethod method() { return getMethod(); }
    /** D3：可空 method 访问器（Kotlin 承载路径恒 null，消费方按 {@code method ?: anchor} 回退）。 */
    public @Nullable PsiMethod methodNullable() { return method; }
    public @NotNull ParamSource getParamSource() { return paramSource; }
    public @Nullable DaoQueryKind getKind() { return kind; }
    public @Nullable DaoQueryKind kind() { return kind; }
    public @NotNull ParamSource paramSource() { return paramSource; }
    /** T-CustomDaoPageArgs：分页实参模型；null＝不设分页。 */
    public @Nullable LimitClause getLimit() { return limit; }
    public @Nullable LimitClause limit() { return limit; }
    /** T-CustomDaoPageArgs：分页占位符名（SQL 中 {@code ?} 出现顺序）；字面量实参时为空。 */
    public @NotNull List<String> getLimitParamNames() { return limitParamNames; }
    public @NotNull List<String> limitParamNames() { return limitParamNames; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CustomDaoHqlInfo)) return false;
        CustomDaoHqlInfo that = (CustomDaoHqlInfo) o;
        return java.util.Objects.equals(this.hql, that.hql) && java.util.Objects.equals(this.literalHql, that.literalHql) && java.util.Objects.equals(this.entityClassName, that.entityClassName) && java.util.Objects.equals(this.parameters, that.parameters) && java.util.Objects.equals(this.method, that.method) && java.util.Objects.equals(this.paramSource, that.paramSource) && java.util.Objects.equals(this.limit, that.limit) && java.util.Objects.equals(this.limitParamNames, that.limitParamNames);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(hql, literalHql, entityClassName, parameters, method, paramSource, limit, limitParamNames);
    }

    @Override
    public String toString() {
        return "CustomDaoHqlInfo[" + "hql=" + hql + ", " + "isLiteralHql=" + literalHql + ", " + "entityClassName=" + entityClassName + ", " + "parameters=" + parameters + ", " + "method=" + method + ", " + "paramSource=" + paramSource + ", " + "limit=" + limit + ", " + "limitParamNames=" + limitParamNames + "]";
    }
}
