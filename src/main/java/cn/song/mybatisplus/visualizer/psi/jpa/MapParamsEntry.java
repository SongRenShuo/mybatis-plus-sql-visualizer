// T-SyncK2JMaster182：自 MapParamsQueryModel.java 拆出（Java 一文件一 public 类型约束）。
// laneB 侧件 MapParamsQueryModel.java 原承载 5 个包私有顶层类型；laneA 的 converter/jpa 跨包
// 消费这批类型（MapParamsConverter / MapParamsWriteConverter / MapParamsConditionBuilder），
// 包私有编译必红——按 k2j 拆件惯例各落独立 public 文件。
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.model.SqlValue;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Map 参数中的一个键值对（已按后缀拆解）（master data class MapParamsEntry）。
 *
 * @param rawKey            源码中的原始键（如 {@code name_like}）
 * @param propertyPath      去掉后缀后的属性路径（如 {@code name}；{@code user.name} 形态保留整段，不拆）
 * @param op                后缀算子；null = 未知后缀（{@link MapSuffixOperator#parse} 给出原文）
 * @param values            值列表：单值算子恒为 size=1；IN / NOT_IN / BETWEEN / NOT_BETWEEN 可多值
 * @param valueText         值源码文本（诊断用；不参与 SQL 渲染）
 * @param unsupportedSuffix 未知后缀原文（{@code name_foo} → {@code foo}）；{@code op} 非 null 时为 null
 */
public record MapParamsEntry(String rawKey, String propertyPath, MapSuffixOp op, List<SqlValue> values,
                             String valueText, String unsupportedSuffix) {

    // Bean 风格访问器（MapParamsQueryModel 同款双轨惯例）：laneA 消费方按 Kotlin 属性语义写成 getXxx()。
    public @NotNull String getRawKey() { return rawKey; }
    public @NotNull String getPropertyPath() { return propertyPath; }
    public @Nullable MapSuffixOp getOp() { return op; }
    public @NotNull List<SqlValue> getValues() { return values; }
    public @Nullable String getValueText() { return valueText; }
    public @Nullable String getUnsupportedSuffix() { return unsupportedSuffix; }

    public MapParamsEntry(String rawKey, String propertyPath, MapSuffixOp op, List<SqlValue> values) {
        this(rawKey, propertyPath, op, values, null, null);
    }

    public MapParamsEntry(String rawKey, String propertyPath, MapSuffixOp op, List<SqlValue> values, String valueText) {
        this(rawKey, propertyPath, op, values, valueText, null);
    }
}
