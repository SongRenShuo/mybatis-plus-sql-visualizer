package cn.song.mybatisplus.visualizer.model;

import java.util.List;
import java.util.Objects;

/**
 * from 子查询主表（MPJ 官方 API {@code from(w -> ...)}，T-M21-07）→ 生成器渲染
 * {@code FROM (子查询SQL) 外层别名}。
 *
 * <p>D291：从 {@code Pair<String, String>} 扩成带 {@code params} 的三元组。子查询里的 {@code ?}
 * 由 FROM 位渲染点按序登记进参数表；装不下来源时（旧 Pair 形态）子查询的占位符会被当成后续条件
 * 的参数，面板回填错位。</p>
 *
 * @param sql        子查询 SQL（compact 单行渲染）
 * @param outerAlias 外层别名（主表别名）
 * @param params     {@code sql} 中占位符 {@code ?} 的来源（按出现顺序）
 */
public final class FromSubQuery {
    private final String sql;
    private final String outerAlias;
    private final List<String> params;

    public FromSubQuery(String sql, String outerAlias, List<String> params) {
        this.sql = sql;
        this.outerAlias = outerAlias;
        this.params = params == null ? List.of() : List.copyOf(params);
    }

    /** Kotlin 默认参数等价重载：{@code params} 缺省空表（D291 前形态，既有构造点零改动）。 */
    public FromSubQuery(String sql, String outerAlias) {
        this(sql, outerAlias, List.of());
    }

    public String getSql() {
        return sql;
    }

    public String getOuterAlias() {
        return outerAlias;
    }

    public List<String> getParams() {
        return params;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FromSubQuery)) {
            return false;
        }
        FromSubQuery that = (FromSubQuery) o;
        return Objects.equals(sql, that.sql) && Objects.equals(outerAlias, that.outerAlias)
                && Objects.equals(params, that.params);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sql, outerAlias, params);
    }

    @Override
    public String toString() {
        return "FromSubQuery(sql=" + sql + ", outerAlias=" + outerAlias + ", params=" + params + ")";
    }
}
