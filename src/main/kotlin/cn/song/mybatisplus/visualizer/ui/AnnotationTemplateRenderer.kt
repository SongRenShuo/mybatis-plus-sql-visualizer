package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate
import cn.song.mybatisplus.visualizer.xml.AnnotationSqlParser
import cn.song.mybatisplus.visualizer.xml.EwPlaceholder
import cn.song.mybatisplus.visualizer.xml.MockObject
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel

/**
 * Mapper 注解模版渲染（T-MapperAnnotationWrapperTemplate / D323 接线层）。
 *
 * 把「wrapper 产出的 SQL」当**片段来源**、「Mapper 注解里的 SQL」当**骨架**，合成最终预览文本：
 *
 * ```
 * @Select("select c1, c2 from table1 t1 ${'$'}{ew.customSqlSegment}")   ← 骨架（[MapperAnnotationTemplate.sqlText]）
 * wrapper: new QueryWrapper<>().eq("id", 1)                            ← 片段（`WHERE (id = 1)`）
 * ────────────────────────────────────────────────────────────────────
 * select c1, c2 from table1 t1 WHERE (id = 1)                         ← 产物
 * ```
 *
 * **纯函数，不碰 PSI**：输入是判定层已求值好的注解文本 + 语句模型，输出是 SQL 文本与 `#{}` 来源清单。
 * 渲染层因此可以独立单测，面板每帧重渲染也不必再走任何 resolve（计划 §七 R3）。
 *
 * 渲染一律走既有链：片段包成 [MockObject]，经 [AnnotationSqlParser]（解析）+ [XmlPreviewModel.renderSql]
 * （渲染），`#{}` 占位、`<script>` 动态标签、静态常量、分页全部白嫖，不重写一份。
 *
 * 边界（对齐 MP 运行时，勿「智能修正」）：
 *  - **空条件不补 WHERE**：wrapper 的 `customSqlSegment` 取不到 WHERE 时按空串注入，产物就是骨架去掉
 *    占位后的原样（`AbstractWrapper.getCustomSqlSegment`：`getSqlSegment()` 为空则返回空串）；
 *  - 骨架里已写 `where a = 1` 又拼 `${ew.customSqlSegment}` 会产出两个 WHERE —— 与 MP 运行时同错，
 *    只提示不重写。
 */
object AnnotationTemplateRenderer {

    /** 片段键名（`${ew.xxx}` 里的 `xxx`）——与 [EwPlaceholder.kind] 同源，也是 [MockObject] 的属性键。 */
    private const val CUSTOM_SQL_SEGMENT = "customSqlSegment"
    private const val SQL_SELECT = "sqlSelect"
    private const val SQL_SET = "sqlSet"

    /**
     * 渲染产物。
     *
     * @param sql              最终 SQL（骨架替换占位后的文本，已 trim）
     * @param unresolvedParams `#{}` 参数来源（按出现顺序；[XmlPreviewModel.renderSql] 的 mappings 序）
     * @param errors           渲染期错误（`${}` 求值失败、`<script>` 标签不支持等）；空 = 全部展开成功
     * @param missingFragments 骨架声明了占位、wrapper 侧却取不到片段的情形说明。
     *                         「取到空串」不计入——那是「wrapper 无条件」的合法形态（不补 WHERE）
     */
    data class Rendered(
        val sql: String,
        val unresolvedParams: List<String> = emptyList(),
        val errors: List<String> = emptyList(),
        val missingFragments: List<String> = emptyList(),
    )

    /**
     * 渲染入口：[template] 的骨架 + [wrapperSql] 的片段 → 最终 SQL。
     *
     * @param template   注解模版（骨架文本 + 占位变量名 + 语句种类）
     * @param wrapperSql **已按当前勾选/参数生成**的 wrapper SQL 文本；调用方传
     *                   `SqlGenerator.generateWithParams` 的产物，**不得**经 `SqlPreviewService.preview`
     *                   （那是递归入口，见计划 §3.2 与 §七 R2）
     * @param paramNames 方法参数 mock 名（`@Param` 值 / 实际名 / `param1..N`）——骨架里其余 `#{}`
     *                   与 `${}` 变量据此建占位，语义与直接预览该注解时一致
     */
    fun render(
        template: MapperAnnotationTemplate,
        wrapperSql: String,
        paramNames: List<String> = emptyList(),
    ): Rendered {
        val fields = mutableMapOf<String, Any?>()
        val missing = mutableListOf<String>()
        XmlEwExpander.placeholders(template.sqlText).forEach { placeholder ->
            // 只展开「本模版自己的变量」：注解里若是别的参数（`${other.customSqlSegment}`），那不是这次
            // wrapper 的片段，留给 OGNL 走模拟参数并如实报错（判定层已按同名过滤，此处兜底）。
            if (placeholder.variable != template.variable) return@forEach
            val fragment = fragmentOf(placeholder.kind, wrapperSql)
            if (fragment == null) {
                missing += "${'$'}{${placeholder.variable}.${placeholder.kind}} 需要 wrapper 的" +
                    "${describeKind(placeholder.kind)}，当前语句没有该片段"
                return@forEach
            }
            fields[placeholder.kind] = fragment
        }
        val extraBindings = if (fields.isEmpty()) emptyMap() else mapOf(template.variable to MockObject(fields))

        val model = AnnotationSqlParser().parse(
            sqlText = template.sqlText,
            kind = template.statementKind,
            paramNames = paramNames,
            extraBindings = extraBindings,
        )
        // 骨架自己的 `<if>` / `<choose>` 走模型启发式默认态：面板那些条件复选框管的是 **wrapper 条件**，
        // 不该改写骨架里的动态标签（骨架是用户手写的注解文本，不是可勾选模型）。
        val rendered = model.renderSql(model.defaultState())
        return Rendered(
            sql = rendered.sql.trim(),
            unresolvedParams = rendered.mappings.map { it.property },
            errors = rendered.errors,
            missingFragments = missing,
        )
    }

    /**
     * 片段提取（语义对齐 [XmlEwExpander]）：`customSqlSegment` → `WHERE (…)`、`sqlSelect` → 列清单、
     * `sqlSet` → SET 段。**取不到返回 null**（结构性缺失，例如 `sqlSet` 用在 SELECT 上），
     * 与「取到空串」（wrapper 无条件 / 无 SET 列）区分开。
     */
    private fun fragmentOf(kind: String, wrapperSql: String): String? = when (kind) {
        CUSTOM_SQL_SEGMENT -> XmlEwExpander.extractWhere(wrapperSql) ?: ""
        SQL_SELECT -> XmlEwExpander.extractSelect(wrapperSql)
        SQL_SET -> XmlEwExpander.extractSet(wrapperSql)
        else -> null
    }

    private fun describeKind(kind: String): String = when (kind) {
        CUSTOM_SQL_SEGMENT -> "WHERE 条件段"
        SQL_SELECT -> "SELECT 列清单"
        SQL_SET -> "UPDATE 的 SET 段"
        else -> kind
    }
}
