package cn.song.mybatisplus.visualizer.model

import cn.song.mybatisplus.visualizer.sql.Dialect

/**
 * SQL 预览模型（M12）：供预览面板做**模型级重生成**（动态条件勾选）。
 *
 * @param statement      语句模型（含动态条件 toggle 元数据）
 * @param dialect        方言（重生成分页子句用）
 * @param formatSql      多行/压缩设置（false=压缩），面板据此对齐初始 compactMode
 * @param conditionViews 动态条件行（扁平化，含嵌套组内），供左栏复选框渲染
 * @param annotationTemplate T-MapperAnnotationWrapperTemplate（D323 契约）：非 null 时产物以该 Mapper 注解
 *        SQL 为骨架、wrapper 只提供 `${variable.xxx}` 片段；null = 按 wrapper 自身语义渲染（既有行为）。
 *        字段由集成分支预置，生产方是 `psi/MapperAnnotationTemplateLocator`，消费方是面板重渲染分支。
 */
data class SqlPreviewModel(
    val statement: SqlStatement,
    val dialect: Dialect,
    val formatSql: Boolean,
    val conditionViews: List<ConditionView>,
    val annotationTemplate: MapperAnnotationTemplate? = null,
)

/**
 * 动态条件行（M12）：一个可勾选开关的动态条件。
 *
 * @param id             条件标识（与 [ConditionToggle.id] 一致，启用集合元素）
 * @param label          人读条件文本（复选框标签）
 * @param flagSource     布尔条件实参源码（tooltip），null 表示非布尔重载
 * @param defaultEnabled 默认勾选态
 * @param valueSource    关联值输入框来源（首值）；null 表示 checkbox-only（无输入框）
 * @param valueSources   关联值输入框来源全集（M19.5：between 双值 → 两个输入框，每个 source 一个）
 * @param fixed          固定条件标志（D322 / FR-0049）：**无判断条件**，运行时恒参与；
 *                       批量全选/全不选不影响（面板批量动作的作用域判据）。
 *                       默认表达式与 [ConditionToggle.fixed] 同源，构造点不传即自动带出正确值。
 */
data class ConditionView(
    val id: String,
    val label: String,
    val flagSource: String?,
    val defaultEnabled: Boolean,
    val valueSource: String?,
    val valueSources: List<String> = emptyList(),
    val fixed: Boolean = flagSource == null,
)
