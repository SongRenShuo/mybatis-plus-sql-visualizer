package cn.song.mybatisplus.visualizer.model

/**
 * 动态条件元数据（M12）：布尔条件重载的解析产物，决定该条件在预览面板可否勾选开关。
 *
 * @param id             稳定标识（条件树 pre-order 序号，如 "c0" / "c1"），UI 复选框 ↔ 条件关联键；
 *                       面板维护的启用集合（Set<String>）以 id 为元素
 * @param flagSource     布尔条件实参源码文本（"true"/"false"/"isActive"/"StringUtils.isNotBlank(name)"），
 *                       用于复选框 tooltip 展示；null 表示该条件非布尔重载（保留扩展位）
 * @param defaultEnabled 默认勾选态（M13 简化）：字面量 true→true、false→false；运行时布尔→true；
 *                       不再做判空语义识别与静态求值
 * @param label          人读条件文本（如 "name = '张三'" / "name = ?"），复选框行标签
 * @param valueSource    关联的未解析参数来源（该条件有值输入框时非 null，用于按 source 绑定）；
 *                       多值条件（between 等）取第一个来源，完整列表见 [valueSources]
 * @param valueSources   关联的未解析参数来源全集（M19.5：between 双值 → 两个输入框，每个 source 一个）
 * @param fixed          固定条件标志（D322 / FR-0049）：**无判断条件**（`flagSource == null`，如
 *                       `qw.eq("status", 1)`），运行时恒参与、批量全选/全不选不影响。
 *                       用显式字段而不是拿 `flagSource == null` 隐式推断——语义若押在可空字段上，
 *                       将来谁给 flagSource 补默认值就会静默改掉批量行为。
 *                       默认表达式引用前面的参数，解析层唯一构造点 `QueryWrapperParser.bindToggle`
 *                       自动带出正确值；`EasyQueryConverter.toggleOf` 的 flagSource 恒非空 ⇒ `fixed = false`。
 */
data class ConditionToggle(
    val id: String,
    val flagSource: String?,
    val defaultEnabled: Boolean,
    val label: String,
    val valueSource: String? = null,
    val valueSources: List<String> = emptyList(),
    val fixed: Boolean = flagSource == null,
)
