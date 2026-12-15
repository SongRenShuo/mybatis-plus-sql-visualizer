package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.psi.ParamAnnotationName;
import cn.song.mybatisplus.visualizer.xml.EwPlaceholder;
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * MP 占位符 Java 侧关联（T-M26-B，P-立项-03）：`${ew.customSqlSegment}` 等占位 → wrapper 实参 → SQL 片段。
 *
 * <p>两个入口（D328 §四 R1/R2）：</p>
 * <ul>
 *   <li>{@link #resolve}：`namespace + statementId` → 方法（XML 链唯一调用点
 *       {@code XmlPreviewService.resolveEwPlaceholders}）；</li>
 *   <li>{@link #resolveForMethod}：<b>方法 → 调用处</b>（注解链
 *       {@code AnnotationSqlPreviewService} 用，锚点就是注解所属方法，零额外 PSI 查找）。</li>
 * </ul>
 * 两者同体不同首段：{@code resolve} 是 {@code resolveForMethod} 的薄封装，XML 链行为逐字不变。
 */
public final class XmlEwResolver {

    public static final XmlEwResolver INSTANCE = new XmlEwResolver();

    private static final com.intellij.openapi.diagnostic.Logger LOG =
            com.intellij.openapi.diagnostic.Logger.getInstance(XmlEwResolver.class);

    /** 失败原因文案里的实参/调用片段截断上限（D328：避免横幅被一行长代码撑爆）。 */
    private static final int SNIPPET_MAX = 80;

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    private XmlEwResolver() {
    }

    /**
     * 解析结果（D328 §4.2）：把「<b>没找到来源</b>」与「<b>找到但为空</b>」在类型上分开。
     *
     * <p>改动前 {@code resolve} 用 3 处裸 {@code return emptyMap()} 表达失败，与「wrapper 无条件
     * （合法空片段）」在 UI 上完全不可区分——用户只能看到一句含糊的「模拟参数下表达式求值为空」。
     * 本类型让失败原因能一路进横幅（用户红线：UI 不许吞失败结果）。</p>
     */
    public sealed interface EwResolution permits Resolved, FoundWithoutFragment, NotFound, ArgUnavailable {

        /** 找到 wrapper 实参并抽出<b>至少一段</b>片段：变量名 → （片段类型 → 片段文本）。 */
        record Resolved(Map<String, Map<String, String>> fragments) implements EwResolution {
        }

        /**
         * 找到 wrapper 实参，但模版声明的片段<b>一段也没抽到</b>（wrapper 无条件）。
         *
         * <p>这是<b>合法</b>形态（对齐 MP {@code getCustomSqlSegment} 的空串语义，不补 {@code WHERE 1=1}）：
         * 不进横幅，只在面板 meta 行留一句可查的「wrapper 未产生此片段」。</p>
         */
        record FoundWithoutFragment(String variable, java.util.Set<String> kinds) implements EwResolution {
        }

        /** 没找到片段来源：无 namespace / 无 Mapper 类 / 无方法 / 无 wrapper 形参 / 无调用处 / 索引未就绪。 */
        record NotFound(String reason) implements EwResolution {
        }

        /** 找到调用处但取不到可用实参：调用元素形态异常 / 实参缺失 / wrapper 生成 SQL 失败。 */
        record ArgUnavailable(String reason) implements EwResolution {
        }
    }

    /** 调用处查找器（可注入：生产用 ReferencesSearch，测试用轻量查找）。 */
    public interface CallFinder {
        @NotNull
        List<PsiElement> find(@NotNull PsiMethod method);
    }

    @NotNull
    public Map<String, Map<String, String>> resolve(
            @Nullable String namespace,
            @NotNull String statementId,
            @NotNull List<EwPlaceholder> placeholders,
            @NotNull Project project,
            @NotNull List<String> warnings) {
        return resolve(namespace, statementId, placeholders, project, warnings, null);
    }

    @NotNull
    public Map<String, Map<String, String>> resolve(
            @Nullable String namespace,
            @NotNull String statementId,
            @NotNull List<EwPlaceholder> placeholders,
            @NotNull Project project,
            @NotNull List<String> warnings,
            @Nullable CallFinder callFinder) {
        if (placeholders.isEmpty()) return Collections.emptyMap();
        if (namespace == null || namespace.isEmpty()) {
            warnings.add("mapper 缺 namespace，无法关联 Java Mapper 方法展开 ${" + placeholders.get(0).variable() + "...}");
            return Collections.emptyMap();
        }
        PsiClass mapperClass = JavaPsiFacade.getInstance(project)
                .findClass(namespace, GlobalSearchScope.allScope(project));
        if (mapperClass == null) {
            warnings.add("找不到 Mapper 接口 " + namespace + "，无法展开 MP 占位 ${" + placeholders.get(0).variable() + "...}");
            return Collections.emptyMap();
        }
        PsiMethod[] methods = mapperClass.findMethodsByName(statementId, false);
        if (methods.length == 0) {
            warnings.add("Mapper 接口 " + namespace + " 无方法 " + statementId + "，无法展开 MP 占位");
            return Collections.emptyMap();
        }
        return whenResolution(resolveForMethod(methods[0], placeholders, project, warnings, callFinder));
    }

    /** Kotlin `when (resolution)` 收口：Resolved/FoundWithoutFragment 进 map，其余空表（与改动前逐字等价）。 */
    @NotNull
    private static Map<String, Map<String, String>> whenResolution(@NotNull EwResolution resolution) {
        if (resolution instanceof EwResolution.Resolved r) {
            return r.fragments();
        }
        // 与改动前逐字等价：wrapper 无条件时仍注入一个空 MockObject（占位以 {{…}} 显式可见）
        if (resolution instanceof EwResolution.FoundWithoutFragment f) {
            Map<String, Map<String, String>> result = new HashMap<>();
            result.put(f.variable(), Collections.emptyMap());
            return result;
        }
        return Collections.emptyMap();
    }

    /**
     * 方法 → 调用处 → wrapper 实参 → 片段（D328 新增；注解链入口）。
     *
     * <p>与 {@link #resolve} 的差别只在首段：调用方<b>已经有</b> {@code PsiMethod}（注解所属方法），
     * 不需要 {@code findClass} + {@code findMethodsByName} 那两步。失败一律返回带 cause 的
     * {@link EwResolution}，并把同一句 reason 追加进 {@code warnings}（横幅唯一事实源）。</p>
     *
     * @param callFinder 调用处查找（测试注入轻量查找；null = 生产 ReferencesSearch，含 dumb 降级）
     */
    @NotNull
    public static EwResolution resolveForMethod(
            @NotNull PsiMethod method,
            @NotNull List<EwPlaceholder> placeholders,
            @NotNull Project project,
            @NotNull List<String> warnings,
            @Nullable CallFinder callFinder) {
        if (placeholders.isEmpty()) return new EwResolution.Resolved(Collections.emptyMap());
        // 索引未就绪与「真的没有调用处」必须分开说：前者是临时降级（稍后重试即可），
        // 后者要用户去查调用——混成一句会把人引向不存在的调用（D328 §九 D7）。
        // 判据放在**所有 PSI 解析之前**：dumb 期 `@Param` 求值（annotation.qualifiedName）本身就会抛
        // IndexNotReadyException，先判 dumb 才能保证这条分支真的可达、且分支内零索引访问。
        if (callFinder == null && com.intellij.openapi.project.DumbService.isDumb(project)) {
            LOG.info("[m2] resolve skip reason=dumb-mode stage=ew-refs elapsedMs=0 method=" + method.getName());
            return notFound(warnings,
                    "索引未就绪（dumb 模式），暂不展开 MP 占位 ${" + placeholders.get(0).variable() +
                            "...}；索引就绪后重试或点「刷新」");
        }
        PsiParameter wrapperParam = findWrapperParam(method, placeholders);
        if (wrapperParam == null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < placeholders.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(placeholders.get(i).variable());
            }
            return notFound(warnings,
                    "方法 " + method.getName() + " 无 Wrapper 参数（" + sb + "），无法展开 MP 占位");
        }

        // 「取第一处」= **文件中靠前的一处**（文档序），不是索引迭代序：`ReferencesSearch.findAll()`
        // 的顺序随索引装箱变化（实测同一夹具单独跑/联合跑取到的调用相反 ⇒ 片段随执行顺序漂移）。
        // 与 `resolveAnnotationTemplate` 的 `.sortedBy { textRange.startOffset }` 同口径。
        List<PsiElement> calls = new ArrayList<>(callFinder != null
                ? callFinder.find(method)
                : findCalls(method));
        calls.sort(java.util.Comparator.comparingInt(c -> c.getTextRange().getStartOffset()));
        if (calls.isEmpty()) {
            return notFound(warnings,
                    "未找到 Mapper 方法 " + method.getName() + " 的调用，无法展开 MP 占位（可在预览中填写覆盖值）");
        }
        if (calls.size() > 1) {
            warnings.add("Mapper 方法 " + method.getName() + " 有 " + calls.size() + " 处调用，取第一处展开");
        }
        PsiElement call = calls.get(0);
        PsiMethodCallExpression callExpression;
        if (call instanceof PsiMethodCallExpression) {
            callExpression = (PsiMethodCallExpression) call;
        } else {
            callExpression = PsiTreeUtil.getParentOfType(call, PsiMethodCallExpression.class);
        }
        if (callExpression == null) {
            return argUnavailable(warnings,
                    "Mapper 方法 " + method.getName() + " 的调用元素不是方法调用表达式（" + snippet(call.getText()) +
                            "），无法取 Wrapper 实参");
        }
        PsiParameter[] params = method.getParameterList().getParameters();
        int argIndex = -1;
        for (int i = 0; i < params.length; i++) {
            if (params[i].equals(wrapperParam)) {
                argIndex = i;
                break;
            }
        }
        if (argIndex < 0) {
            return argUnavailable(warnings,
                    "Wrapper 形参 " + wrapperParamName(wrapperParam) + " 不在方法 " + method.getName() +
                            " 的签名内，无法按位置取实参");
        }
        PsiExpression[] args = callExpression.getArgumentList().getExpressions();
        PsiExpression arg = argIndex < args.length ? args[argIndex] : null;
        if (arg == null) {
            return argUnavailable(warnings,
                    "调用处缺少第 " + (argIndex + 1) + " 个实参（Wrapper 形参 " + wrapperParamName(wrapperParam) +
                            "），无法展开 MP 占位");
        }

        // D328 R2 递归守卫：片段生成**必须**关掉注解模版——否则 `preview(实参)` 会在 wrapper 链上
        // 命中同一个 `@Select` 模版、返回「骨架 + 已注入」，抽出来的片段形态就不再是纯 wrapper SQL。
        SqlPreviewService service = project.getService(SqlPreviewService.class);
        PreviewResult preview = service.previewWithoutAnnotationTemplate(arg);
        String sql = preview != null ? preview.getSql() : null;
        if (sql == null) {
            return argUnavailable(warnings,
                    "Wrapper 实参 `" + snippet(arg.getText()) + "` 无法生成 SQL（解析失败或类型不支持），无法展开 MP 占位");
        }
        String variable = wrapperParamName(wrapperParam);
        Map<String, String> fragments = extractFragments(sql, placeholders);
        if (fragments.isEmpty()) {
            java.util.Set<String> kinds = new java.util.LinkedHashSet<>();
            for (EwPlaceholder ph : placeholders) kinds.add(ph.kind());
            return new EwResolution.FoundWithoutFragment(variable, kinds);
        }
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        result.put(variable, fragments);
        return new EwResolution.Resolved(result);
    }

    /** 失败也进横幅（reason 同时是返回值与 warnings 的唯一来源，禁止静默 {@code return emptyMap()}）。 */
    @NotNull
    private static EwResolution.NotFound notFound(@NotNull List<String> warnings, @NotNull String reason) {
        warnings.add(reason);
        return new EwResolution.NotFound(reason);
    }

    @NotNull
    private static EwResolution.ArgUnavailable argUnavailable(@NotNull List<String> warnings, @NotNull String reason) {
        warnings.add(reason);
        return new EwResolution.ArgUnavailable(reason);
    }

    /** 调用处检索（生产路径）：`ReferencesSearch` 依赖索引，只在非 dumb 时到达这里。 */
    @NotNull
    private static List<PsiElement> findCalls(@NotNull PsiMethod method) {
        // T-StartupReadLockFreeze S5（同族面）：`ReferencesSearch` 依赖索引，索引构建期会同步等待
        // ——预览装配线程在这里持锁等索引，撞上 EDT 的写锁升级就是冻结（计划 §三）。
        // dumb 判定在 [resolveForMethod] 里先做（要在 warning 上说清原因），这里只负责检索与计时。
        long startedMs = System.currentTimeMillis();
        List<PsiElement> result = new ArrayList<>();
        for (com.intellij.psi.PsiReference ref : ReferencesSearch.search(method).findAll()) {
            result.add(ref.getElement());
        }
        LOG.info("[m2] resolve stage=ew-refs elapsedMs=" + (System.currentTimeMillis() - startedMs) +
                " method=" + method.getName() + " calls=" + result.size());
        return result;
    }

    /** 失败原因文案里的实参/调用片段（长链截断，避免横幅被一行代码撑爆）。 */
    @NotNull
    private static String snippet(@Nullable String text) {
        if (text == null) return "";
        String compact = WHITESPACE_RUN.matcher(text).replaceAll(" ").trim();
        return compact.length() > SNIPPET_MAX ? compact.substring(0, SNIPPET_MAX) + "…" : compact;
    }

    /** 按片段类型提取（同变量多个占位 → 各自片段）。 */
    @NotNull
    private static Map<String, String> extractFragments(@NotNull String sql, @NotNull List<EwPlaceholder> placeholders) {
        Map<String, String> fragments = new HashMap<>();
        for (EwPlaceholder ph : placeholders) {
            String fragment;
            switch (ph.kind()) {
                case "customSqlSegment":
                    fragment = XmlEwExpander.extractWhere(sql);
                    break;
                case "sqlSelect":
                    fragment = XmlEwExpander.extractSelect(sql);
                    break;
                default:
                    fragment = XmlEwExpander.extractSet(sql);
            }
            if (fragment != null) fragments.put(ph.kind(), fragment);
        }
        return fragments;
    }

    /** 定位 wrapper 参数：@Param 名命中占位变量优先；否则类型简单名含 Wrapper。 */
    @Nullable
    private static PsiParameter findWrapperParam(@NotNull PsiMethod method, @NotNull List<EwPlaceholder> placeholders) {
        PsiParameter[] params = method.getParameterList().getParameters();
        for (EwPlaceholder ph : placeholders) {
            for (PsiParameter param : params) {
                // 2026-12-10 需求池补充：`@Param(Constants.WRAPPER)` 必须常量求值，
                // 直接取 text 会得到 "Constants.WRAPPER"，与占位变量 ew 永远对不上。
                String name = ParamAnnotationName.of(param);
                if (ph.variable().equals(name)) return param;
            }
        }
        for (PsiParameter param : params) {
            String canonical = param.getType().getCanonicalText();
            String simple = canonical.substring(canonical.lastIndexOf('.') + 1);
            if (simple.contains("Wrapper")) return param;
        }
        return null;
    }

    /** wrapper 参数名（@Param 值优先，用于 mock 变量名对齐占位）。 */
    @NotNull
    public static String wrapperParamName(@NotNull PsiParameter param) {
        // 同上：`@Param(Constants.WRAPPER)` 走常量求值；求值失败才回退形参名
        String name = ParamAnnotationName.of(param);
        return name != null ? name : param.getName();
    }

    /**
     * 面板 meta 行的「片段来源」摘要（D328 D3）。
     *
     * <p>判据只回答<b>有没有注入</b>：失败（{@link EwResolution.NotFound} /
     * {@link EwResolution.ArgUnavailable}）的原因已经在横幅上说过一遍，meta 不重复；
     * {@link EwResolution.FoundWithoutFragment} 是合法形态（wrapper 无条件），不进横幅，
     * 只在 meta 留一句可查的交代（计划 §4.2 ② 的落地位置）。</p>
     */
    @Nullable
    public static String metaSummary(@NotNull EwResolution resolution) {
        if (resolution instanceof EwResolution.Resolved r) {
            int total = 0;
            for (Map<String, String> fragments : r.fragments().values()) total += fragments.size();
            return cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle.message(
                    "panel.meta.ewFragment.injected", total);
        }
        if (resolution instanceof EwResolution.FoundWithoutFragment f) {
            return cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle.message("panel.meta.ewFragment.empty");
        }
        return null;
    }
}
