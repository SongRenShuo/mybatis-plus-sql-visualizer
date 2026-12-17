// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/AnnotationTemplateRenderer.kt
// （object → final class + static；data class Rendered → record；依赖的 MapperAnnotationTemplate
//  由车道E 落 model/MapperAnnotationTemplate.java、AnnotationSqlParser 的 extraBindings 重载由车道B 落——
//  跨车道新类可直接 import）
package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate;
import cn.song.mybatisplus.visualizer.xml.AnnotationSqlParser;
import cn.song.mybatisplus.visualizer.xml.EwPlaceholder;
import cn.song.mybatisplus.visualizer.xml.MockObject;
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander;
import cn.song.mybatisplus.visualizer.xml.RenderedXmlSql;
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Mapper 注解模版渲染（T-MapperAnnotationWrapperTemplate / D323 接线层）。
 *
 * <p>把「wrapper 产出的 SQL」当<b>片段来源</b>、「Mapper 注解里的 SQL」当<b>骨架</b>，合成最终预览文本：</p>
 *
 * <pre>
 * &#64;Select("select c1, c2 from table1 t1 ${'$'}{ew.customSqlSegment}")   ← 骨架（MapperAnnotationTemplate.sqlText()）
 * wrapper: new QueryWrapper&lt;&gt;().eq("id", 1)                            ← 片段（{@code WHERE (id = 1)}）
 * ────────────────────────────────────────────────────────────────────
 * select c1, c2 from table1 t1 WHERE (id = 1)                         ← 产物
 * </pre>
 *
 * <p><b>纯函数，不碰 PSI</b>：输入是判定层已求值好的注解文本 + 语句模型，输出是 SQL 文本与 {@code #{} 来源清单。
 * 渲染层因此可以独立单测，面板每帧重渲染也不必再走任何 resolve（计划 §七 R3）。</p>
 *
 * <p>渲染一律走既有链：片段包成 {@link MockObject}，经 {@link AnnotationSqlParser}（解析）+ {@link XmlPreviewModel#renderSql}
 * （渲染），{@code #{}} 占位、{@code <script>} 动态标签、静态常量、分页全部白嫖，不重写一份。</p>
 *
 * <p>边界（对齐 MP 运行时，勿「智能修正」）：</p>
 * <ul>
 * <li><b>空条件不补 WHERE</b>：wrapper 的 {@code customSqlSegment} 取不到 WHERE 时按空串注入，产物就是骨架去掉
 *   占位后的原样（{@code AbstractWrapper.getCustomSqlSegment}：{@code getSqlSegment()} 为空则返回空串）；</li>
 * <li>骨架里已写 {@code where a = 1} 又拼 {@code ${ew.customSqlSegment}} 会产出两个 WHERE —— 与 MP 运行时同错，
 *   只提示不重写。</li>
 * </ul>
 */
public final class AnnotationTemplateRenderer {

    /** 片段键名（{@code ${ew.xxx}} 里的 {@code xxx}）——与 {@link EwPlaceholder#kind} 同源，也是 {@link MockObject} 的属性键。 */
    private static final String CUSTOM_SQL_SEGMENT = "customSqlSegment";
    private static final String SQL_SELECT = "sqlSelect";
    private static final String SQL_SET = "sqlSet";

    /**
     * 渲染产物（Kotlin data class Rendered → record）。
     *
     * @param sql              最终 SQL（骨架替换占位后的文本，已 trim）
     * @param unresolvedParams {@code #{}} 参数来源（按出现顺序；{@code XmlPreviewModel.renderSql} 的 mappings 序）
     * @param errors           渲染期错误（{@code ${}} 求值失败、{@code <script>} 标签不支持等）；空 = 全部展开成功
     * @param missingFragments 骨架声明了占位、wrapper 侧却取不到片段的情形说明。
     *                         「取到空串」不计入——那是「wrapper 无条件」的合法形态（不补 WHERE）
     */
    public record Rendered(
            String sql,
            List<String> unresolvedParams,
            List<String> errors,
            List<String> missingFragments) {

        /** Kotlin 默认参数等价形态（unresolvedParams / errors / missingFragments 缺省空表）。 */
        public Rendered(String sql) {
            this(sql, List.of(), List.of(), List.of());
        }
    }

    private AnnotationTemplateRenderer() {
    }

    /**
     * 渲染入口：{@code template} 的骨架 + {@code wrapperSql} 的片段 → 最终 SQL。
     *
     * @param template   注解模版（骨架文本 + 占位变量名 + 语句种类）
     * @param wrapperSql <b>已按当前勾选/参数生成</b>的 wrapper SQL 文本；调用方传
     *                   {@code SqlGenerator.generateWithParams} 的产物，<b>不得</b>经 {@code SqlPreviewService.preview}
     *                   （那是递归入口，见计划 §3.2 与 §七 R2）
     * @param paramNames 方法参数 mock 名（{@code @Param} 值 / 实际名 / {@code param1..N}）——骨架里其余 {@code #{}}
     *                   与 {@code ${}} 变量据此建占位，语义与直接预览该注解时一致
     */
    public static Rendered render(MapperAnnotationTemplate template, String wrapperSql) {
        return render(template, wrapperSql, List.of());
    }

    /** Kotlin 默认参数等价重载：{@code paramNames} 缺省空表。 */
    public static Rendered render(MapperAnnotationTemplate template, String wrapperSql, List<String> paramNames) {
        Map<String, Object> fields = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (EwPlaceholder placeholder : XmlEwExpander.placeholders(template.getSqlText())) {
            // 只展开「本模版自己的变量」：注解里若是别的参数（`${other.customSqlSegment}`），那不是这次
            // wrapper 的片段，留给 OGNL 走模拟参数并如实报错（判定层已按同名过滤，此处兜底）。
            if (!placeholder.variable().equals(template.getVariable())) continue;
            String fragment = fragmentOf(placeholder.kind(), wrapperSql);
            if (fragment == null) {
                missing.add("${" + placeholder.variable() + "." + placeholder.kind() + "} 需要 wrapper 的"
                    + describeKind(placeholder.kind()) + "，当前语句没有该片段");
                continue;
            }
            fields.put(placeholder.kind(), fragment);
        }
        Map<String, Object> extraBindings = fields.isEmpty()
            ? Map.of()
            : Map.of(template.getVariable(), new MockObject(fields));

        // 车道B 负责 AnnotationSqlParser 增量：master 增加了 extraBindings 形参（T2-3/FR-0050）。
        // k2j 的 parse 暂无该重载——这里用「注解文本 + extraBindings 透传」等价构造（XmlPreviewModel.from
        // 的 7 参重载已支持 extraBindings），车道B 合入 parse 新重载后可切回直接调用。
        XmlPreviewModel model = buildModelWithExtraBindings(template, paramNames, extraBindings);
        // 骨架自己的 `<if>` / `<choose>` 走模型启发式默认态：面板那些条件复选框管的是 **wrapper 条件**，
        // 不该改写骨架里的动态标签（骨架是用户手写的注解文本，不是可勾选模型）。
        RenderedXmlSql rendered = model.renderSql(model.defaultState());
        return new Rendered(
            rendered.sql().trim(),
            rendered.mappings().stream().map(m -> m.property()).toList(),
            rendered.errors(),
            missing);
    }

    /** 车道B parse(extraBindings) 重载合入前的等价构造：注解文本包 TextSqlNode + from(...) 透传 extraBindings。 */
    private static XmlPreviewModel buildModelWithExtraBindings(
            MapperAnnotationTemplate template, List<String> paramNames, Map<String, Object> extraBindings) {
        var node = new cn.song.mybatisplus.visualizer.xml.MixedSqlNode(
            List.of(new cn.song.mybatisplus.visualizer.xml.TextSqlNode(template.getSqlText())));
        var statement = new cn.song.mybatisplus.visualizer.xml.XmlStatement(
            "annotation", template.getStatementKind(), node, null);
        return XmlPreviewModel.from(
            statement, List.of(),
            new java.util.LinkedHashSet<>(paramNames), java.util.Map.of(), extraBindings,
            java.util.Map.of(), java.util.Map.of());
    }

    /**
     * 片段提取（语义对齐 {@link XmlEwExpander}）：{@code customSqlSegment} → {@code WHERE (…)}、{@code sqlSelect} → 列清单、
     * {@code sqlSet} → SET 段。<b>取不到返回 null</b>（结构性缺失，例如 {@code sqlSet} 用在 SELECT 上），
     * 与「取到空串」（wrapper 无条件 / 无 SET 列）区分开。
     */
    private static String fragmentOf(String kind, String wrapperSql) {
        return switch (kind) {
            case CUSTOM_SQL_SEGMENT -> XmlEwExpander.extractWhere(wrapperSql) != null ? XmlEwExpander.extractWhere(wrapperSql) : "";
            case SQL_SELECT -> XmlEwExpander.extractSelect(wrapperSql);
            case SQL_SET -> XmlEwExpander.extractSet(wrapperSql);
            default -> null;
        };
    }

    private static String describeKind(String kind) {
        return switch (kind) {
            case CUSTOM_SQL_SEGMENT -> "WHERE 条件段";
            case SQL_SELECT -> "SELECT 列清单";
            case SQL_SET -> "UPDATE 的 SET 段";
            default -> kind;
        };
    }
}
