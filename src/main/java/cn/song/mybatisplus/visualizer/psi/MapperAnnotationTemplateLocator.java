// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/MapperAnnotationTemplateLocator.kt 移植
package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate;
import cn.song.mybatisplus.visualizer.ui.AnnotationSqlPreviewService;
import cn.song.mybatisplus.visualizer.xml.EwPlaceholder;
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander;
import cn.song.mybatisplus.visualizer.xml.XmlStatementKind;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiParameter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Mapper 注解模版判定（T-MapperAnnotationWrapperTemplate / D323 判定层）。
 *
 * <p>输入一次「wrapper 作为实参的消费调用」，回答：被调用的 Mapper 方法是否用字面量 SQL 注解
 * 把 wrapper 片段拼进了 SQL；是则返回该注解的骨架 {@link MapperAnnotationTemplate}。</p>
 *
 * <p>判定口径（对齐计划册 §3.2，勿擅自放宽）：
 * <ol>
 *   <li>{@code call.resolveMethod()} 成功，且方法所在类为接口（Mapper 形态）；失败一律返回 null，不猜。</li>
 *   <li>方法上的 SQL 注解只认四种字面量注解（@Select / @Insert / @Update / @Delete）；
 *       Provider 注解与 {@code <script>} 之外的运行期拼串不做。</li>
 *   <li>注解文本经常量求值取得；用 {@link XmlEwExpander#placeholders} 扫 {@code ${x.customSqlSegment|sqlSelect|sqlSet}}。</li>
 *   <li>占位变量名必须等于「wrapper 实参对应的形参」的 @Param 名（无 @Param 时取形参名）；
 *       不匹配（例如注解里用的是别的参数）→ 返回 null。</li>
 * </ol></p>
 *
 * <p><b>调用时机</b>：只在点击预览时调用（SqlPreviewService.preview 的 wrapper 分支）；
 * 禁止放进 gutter / 每行动画路径——单次 {@code resolveMethod} + 一次常量求值，大工程冷启动放大后是冻结源。
 * 本类不做全项目扫描（不 {@code findClass}、不 {@code ReferencesSearch}），只沿已有 PSI 引用向上走。</p>
 *
 * <p>契约说明：master 由集成分支预先定义签名，判定层车道实现，接线层车道直接调用——
 * 两边并行，签名不得单方面改动（要改先回报主控）。</p>
 */
public final class MapperAnnotationTemplateLocator {

    /** 字面量注解短名 → 语句类型（Provider 注解不在表内 ⇒ 天然不命中）。 */
    private static final Map<String, XmlStatementKind> KIND_BY_ANNOTATION = Map.of(
            "Select", XmlStatementKind.SELECT,
            "Insert", XmlStatementKind.INSERT,
            "Update", XmlStatementKind.UPDATE,
            "Delete", XmlStatementKind.DELETE);

    private MapperAnnotationTemplateLocator() {
    }

    /**
     * @param project     当前项目（PSI 解析用；Light 测试环境可为 null）
     * @param call        wrapper 作为实参的那次方法调用
     * @param wrapperName wrapper 变量名（同一调用多个同类型实参时用于定位；null 时取第一个 Wrapper 形参）
     * @return 命中返回模版；任何一步不成立返回 null
     */
    public static @Nullable MapperAnnotationTemplate resolve(
            @Nullable Project project,
            @NotNull PsiMethodCallExpression call,
            @Nullable String wrapperName
    ) {
        // 1. 被调方法必须解析成功，且宿主为接口（Mapper 形态）；class/抽象类的同名方法一律不猜
        PsiMethod method = call.resolveMethod();
        if (method == null) return null;
        var owner = method.getContainingClass();
        if (owner == null || !owner.isInterface()) return null;

        // 2. 只认四种字面量注解；Provider 注解（运行期拼串）不在判定范围
        LiteralSqlAnnotation literal = findLiteralSqlAnnotation(method);
        if (literal == null) return null;

        // 3. 注解值常量求值；非常量（拼接变量/参数依赖）→ 空串 → 返回 null（不产半截模版）
        String sqlText = annotationSqlText(literal.annotation(), project != null ? project : call.getProject());
        if (sqlText.isBlank()) return null;

        // 4. 扫 MP 占位；无占位说明该 Mapper 方法没把 wrapper 拼进 SQL
        List<EwPlaceholder> placeholders = XmlEwExpander.placeholders(sqlText);
        if (placeholders.isEmpty()) return null;

        // 5. 定位 wrapper 实参对应的形参，其名（@Param 优先）必须与占位变量名一致
        PsiParameter wrapperParam = findWrapperParam(call, method, placeholders, wrapperName);
        if (wrapperParam == null) return null;
        String wrapperParamName = describe(wrapperParam).getKey();
        EwPlaceholder matched = null;
        for (EwPlaceholder placeholder : placeholders) {
            if (placeholder.variable().equals(wrapperParamName)) {
                matched = placeholder;
                break;
            }
        }
        if (matched == null) return null;

        return new MapperAnnotationTemplate(
                sqlText,
                matched.variable(),
                literal.statementKind(),
                method.getName(),
                methodLine(method));
    }

    /** 字面量 SQL 注解 + 语句类型二元组（master Pair(PsiAnnotation, XmlStatementKind)）。 */
    private record LiteralSqlAnnotation(PsiAnnotation annotation, XmlStatementKind statementKind) {
    }

    // ------------------------------------------------------------------
    // 注解提取
    // ------------------------------------------------------------------

    /** 方法上的字面量 SQL 注解 + 语句类型；无（或只有 Provider 注解）→ null。 */
    private static @Nullable LiteralSqlAnnotation findLiteralSqlAnnotation(@NotNull PsiMethod method) {
        for (PsiAnnotation annotation : method.getAnnotations()) {
            String qualifiedName = annotation.getQualifiedName();
            String shortName = qualifiedName != null
                    ? qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1)
                    : null;
            // 双重校验：AnnotationSqlPreviewService 的名单是口径来源，本地表提供映射，任一侧不认就不命中
            if (shortName == null || !AnnotationSqlPreviewService.LITERAL_ANNOTATIONS.contains(shortName)) continue;
            XmlStatementKind kind = KIND_BY_ANNOTATION.get(shortName);
            if (kind == null) continue;
            return new LiteralSqlAnnotation(annotation, kind);
        }
        return null;
    }

    /**
     * 注解 SQL 文本：{@code value} 元素（数组逐个 / 单值）经与 AnnotationSqlPreviewService 同一口径的常量求值，
     * 再按 MyBatis {@code String.join(" ", values).trim()} 拼接。
     *
     * <p>求值口径说明：{@code constantString} 在「带 project」时走平台 {@code computeConstantExpression}
     * （字面量/文本块/{@code +} 拼接/静态 final 引用）；Light 夹具等 {@code project} 为 null 的场景，
     * 该口径退化为直接取字面量。</p>
     */
    private static String annotationSqlText(@NotNull PsiAnnotation annotation, @Nullable Project project) {
        PsiAnnotationMemberValue rawValue = annotation.findAttributeValue(null);
        List<String> values = new ArrayList<>();
        if (rawValue instanceof PsiArrayInitializerMemberValue array) {
            for (PsiAnnotationMemberValue initializer : array.getInitializers()) {
                values.add(constantString(initializer, project));
            }
        } else {
            values.add(constantString(rawValue, project));
        }
        return String.join(" ", values).trim();
    }

    /** 与 AnnotationSqlPreviewService.constantString 同口径的常量求值（warning 丢弃，失败即空串）。 */
    private static String constantString(@Nullable PsiAnnotationMemberValue memberValue, @Nullable Project project) {
        return AnnotationSqlPreviewService.INSTANCE.constantString(memberValue, project, new ArrayList<>());
    }

    // ------------------------------------------------------------------
    // 形参定位
    // ------------------------------------------------------------------

    /**
     * wrapper 实参 → 形参（对齐 ui 层 XmlEwResolver.findWrapperParam 的口径，方向相反：这里从调用处出发）。
     *
     * <p>多参调用时的定位口径（三条，按优先级）：
     * <ol>
     *   <li><b>调用方指名</b>：{@code wrapperName} 非空时，按「实参文本 == 变量名」锁<b>位置</b>即可，
     *       <b>不校验形参名</b>——调用处的局部变量名与 Mapper 形参名本来就不必相同（Service 里 {@code qw}、
     *       Mapper 里 {@code @Param("ew") wrapper} 是常态）。占位匹配只认形参的 @Param 名/形参名，
     *       见 {@link #resolve} 第 4 步；实参文本对不上（内联链等）→ 退回按形参名匹配，
     *       再不行交给下面的兜底，不擅自换位置；</li>
     *   <li><b>注解指名</b>：无名时在「形参类型简单名含 Wrapper」的候选里，优先取「实参文本与 @Param 名都等于
     *       某个占位变量名」的那个位置（这正是注解 {@code ${x...}} 要展开的变量）；</li>
     *   <li><b>兜底</b>：候选里 @Param 名命中任一占位者，其次第一个 Wrapper 类型形参
     *       （与 XmlEwResolver 的既定兜底一致）。</li>
     * </ol>
     * 注意：候选筛选只看「位置 + 类型简单名」，不做类型全解析——Light 夹具与未索引场景 canonicalText 为短名。</p>
     */
    private static @Nullable PsiParameter findWrapperParam(
            @NotNull PsiMethodCallExpression call,
            @NotNull PsiMethod method,
            @NotNull List<EwPlaceholder> placeholders,
            @Nullable String wrapperName
    ) {
        PsiParameter[] parameters = method.getParameterList().getParameters();
        var arguments = call.getArgumentList().getExpressions();
        Set<String> placeholderNames = new java.util.HashSet<>();
        for (EwPlaceholder placeholder : placeholders) {
            placeholderNames.add(placeholder.variable());
        }
        // 形参描述（@Param 名 + 是否 Wrapper 类型）
        List<String> paramNames = new ArrayList<>(parameters.length);
        List<Boolean> paramWrapperTyped = new ArrayList<>(parameters.length);
        for (PsiParameter parameter : parameters) {
            java.util.AbstractMap.SimpleEntry<String, Boolean> described = describe(parameter);
            paramNames.add(described.getKey());
            paramWrapperTyped.add(described.getValue());
        }

        if (wrapperName != null) {
            // 实参文本（调用处所见）锁位置；不校验形参名——局部变量名与 Mapper 形参名本来就不必相同，
            // 占位匹配在 resolve 第 4 步只认形参的 @Param 名/形参名（2026-12-10 集成实测：
            // Service 变量 `qw` + `@Param("ew") UpdateWrapper wrapper` 曾被这条误杀）
            for (int i = 0; i < arguments.length; i++) {
                if (arguments[i].getText().trim().equals(wrapperName)) {
                    return i < parameters.length ? parameters[i] : null;
                }
            }
            // 实参不是裸变量（内联链 / 表达式）→ 按形参名兜位置，仍对不上交给下面的兜底
            for (int i = 0; i < paramNames.size(); i++) {
                if (paramNames.get(i).equals(wrapperName)) {
                    return parameters[i];
                }
            }
        }

        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < paramWrapperTyped.size(); i++) {
            if (paramWrapperTyped.get(i)) candidates.add(i);
        }
        if (candidates.isEmpty()) return null;

        // 注解指名：实参文本与形参名双双命中占位变量
        for (int index : candidates) {
            String argumentText = index < arguments.length ? arguments[index].getText().trim() : null;
            if (argumentText != null && placeholderNames.contains(argumentText)
                    && placeholderNames.contains(paramNames.get(index))) {
                return parameters[index];
            }
        }

        // 兜底：@Param 名命中占位 → 第一个 Wrapper 形参
        for (int index : candidates) {
            if (placeholderNames.contains(paramNames.get(index))) {
                return parameters[index];
            }
        }
        return parameters[candidates.get(0)];
    }

    /**
     * 形参描述：{@code @Param} 值优先（对齐 MyBatis ParamNameResolver / XmlEwResolver.wrapperParamName），
     * 其次形参名；第二项为「类型简单名含 Wrapper」（候选筛选用，不要求全限定名解析）。
     */
    private static java.util.AbstractMap.SimpleEntry<String, Boolean> describe(@NotNull PsiParameter param) {
        // 2026-12-10 需求池补充：`@Param(Constants.WRAPPER)` 是引用表达式，不能按字面量取
        // （旧实现退回形参名 ⇒ 与占位 `${ew...}` 对不上 ⇒ 判定静默失败）。统一走常量求值。
        String annotationName = ParamAnnotationName.of(param);
        String canonical = param.getType().getCanonicalText();
        String simpleName = canonical.substring(canonical.lastIndexOf('.') + 1);
        boolean wrapperTyped = simpleName.contains("Wrapper");
        return new java.util.AbstractMap.SimpleEntry<>(annotationName != null ? annotationName : param.getName(), wrapperTyped);
    }

    // ------------------------------------------------------------------
    // 行号
    // ------------------------------------------------------------------

    /** 方法声明所在行（1-based）；文档不可得（未提交/无 document/离线 PSI）时返回 0。 */
    private static int methodLine(@NotNull PsiMethod method) {
        var file = method.getContainingFile();
        if (file == null) return 0;
        var document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
        if (document == null) return 0;
        int offset = method.getTextRange() != null ? method.getTextRange().getStartOffset() : -1;
        if (offset < 0 || offset > document.getTextLength()) return 0;
        return document.getLineNumber(offset) + 1;
    }
}
