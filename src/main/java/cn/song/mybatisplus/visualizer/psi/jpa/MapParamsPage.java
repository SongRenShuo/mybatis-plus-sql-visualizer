// T-SyncK2JMaster182：自 MapParamsQueryModel.java 拆出（Java 一文件一 public 类型约束）。
// laneB 侧件 MapParamsQueryModel.java 原承载 5 个包私有顶层类型；laneA 的 converter/jpa 跨包
// 消费这批类型，包私有编译必红——按 k2j 拆件惯例各落独立 public 文件。
package cn.song.mybatisplus.visualizer.psi.jpa;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 分页参数（来自 {@code Pageable} / {@code PageRequest.of(page, size)} 实参）（master data class MapParamsPage）。
 *
 * @param page Spring Data 语义的<b>零基</b>页码（{@code PageRequest.of(0, 10)} → 0）；不可静态解析时为 null
 * @param size 每页条数；不可静态解析时为 null
 */
public record MapParamsPage(Integer page, Integer size) {

    // Bean 风格访问器（MapParamsQueryModel 同款双轨惯例）。
    public @Nullable Integer getPage() { return page; }
    public @Nullable Integer getSize() { return size; }
}
