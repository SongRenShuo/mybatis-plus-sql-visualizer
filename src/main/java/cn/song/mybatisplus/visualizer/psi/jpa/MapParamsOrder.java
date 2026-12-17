// T-SyncK2JMaster182：自 MapParamsQueryModel.java 拆出（Java 一文件一 public 类型约束）。
// laneB 侧件 MapParamsQueryModel.java 原承载 5 个包私有顶层类型；laneA 的 converter/jpa 跨包
// 消费这批类型，包私有编译必红——按 k2j 拆件惯例各落独立 public 文件。
package cn.song.mybatisplus.visualizer.psi.jpa;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 排序项（来自 {@code Sort} 实参或 {@code …_orderBy} 键）（master data class MapParamsOrder）。
 *
 * @param propertyPath 排序属性路径（列名或实体字段名，由条件构建器解析成列）
 * @param asc          true=ASC，false=DESC
 */
public record MapParamsOrder(String propertyPath, boolean asc) {

    // Bean 风格访问器（MapParamsQueryModel 同款双轨惯例）。
    public @NotNull String getPropertyPath() { return propertyPath; }
    public boolean isAsc() { return asc; }
}
