package cn.song.mybatisplus.visualizer.model;

import cn.song.mybatisplus.visualizer.sql.Dialect;
import java.util.List;
import java.util.Objects;

/**
 * SQL 预览模型（M12）：供预览面板做模型级重生成（动态条件勾选）。
 *
 * @param statement      语句模型（含动态条件 toggle 元数据）
 * @param dialect        方言（重生成分页子句用）
 * @param formatSql      多行/压缩设置（false=压缩），面板据此对齐初始 compactMode
 * @param conditionViews 动态条件行（扁平化，含嵌套组内），供左栏复选框渲染
 * @param annotationTemplate T-MapperAnnotationWrapperTemplate（D323 契约）：非 null 时产物以该 Mapper 注解
 *        SQL 为骨架、wrapper 只提供 {@code ${variable.xxx}} 片段；null = 按 wrapper 自身语义渲染（既有行为）。
 *        字段由集成分支预置，生产方是 {@code psi/MapperAnnotationTemplateLocator}，消费方是面板重渲染分支。
 */
public final class SqlPreviewModel {
    private final SqlStatement statement;
    private final Dialect dialect;
    private final boolean formatSql;
    private final List<ConditionView> conditionViews;
    private final MapperAnnotationTemplate annotationTemplate;

    public SqlPreviewModel(SqlStatement statement, Dialect dialect, boolean formatSql,
                           List<ConditionView> conditionViews) {
        this(statement, dialect, formatSql, conditionViews, null);
    }

    /** Kotlin 默认参数等价重载：{@code annotationTemplate} 缺省 null（D323）。 */
    public SqlPreviewModel(SqlStatement statement, Dialect dialect, boolean formatSql,
                           List<ConditionView> conditionViews, MapperAnnotationTemplate annotationTemplate) {
        this.statement = statement;
        this.dialect = dialect;
        this.formatSql = formatSql;
        this.conditionViews = conditionViews;
        this.annotationTemplate = annotationTemplate;
    }

    public SqlStatement getStatement() {
        return statement;
    }

    public Dialect getDialect() {
        return dialect;
    }

    public boolean isFormatSql() {
        return formatSql;
    }

    public boolean getFormatSql() {
        return formatSql;
    }

    public List<ConditionView> getConditionViews() {
        return conditionViews;
    }

    /** T-MapperAnnotationWrapperTemplate：命中 Mapper 注解模版时非 null（重渲染分支据此换骨架）。 */
    public MapperAnnotationTemplate getAnnotationTemplate() {
        return annotationTemplate;
    }

    public SqlPreviewModel copy(SqlStatement statement, Dialect dialect, boolean formatSql,
                                List<ConditionView> conditionViews) {
        return new SqlPreviewModel(statement, dialect, formatSql, conditionViews, annotationTemplate);
    }

    /** 目标方言无损重渲染：仅替换方言，其余字段原样。 */
    public SqlPreviewModel withDialect(Dialect target) {
        return new SqlPreviewModel(statement, target, formatSql, conditionViews, annotationTemplate);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SqlPreviewModel)) {
            return false;
        }
        SqlPreviewModel that = (SqlPreviewModel) o;
        return formatSql == that.formatSql
                && Objects.equals(statement, that.statement)
                && Objects.equals(dialect, that.dialect)
                && Objects.equals(conditionViews, that.conditionViews)
                && Objects.equals(annotationTemplate, that.annotationTemplate);
    }

    @Override
    public int hashCode() {
        return Objects.hash(statement, dialect, formatSql, conditionViews, annotationTemplate);
    }

    @Override
    public String toString() {
        return "SqlPreviewModel(statement=" + statement + ", dialect=" + dialect + ", formatSql=" + formatSql
                + ", conditionViews=" + conditionViews
                + ", annotationTemplate=" + annotationTemplate + ")";
    }
}
