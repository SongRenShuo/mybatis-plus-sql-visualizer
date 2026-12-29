// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/MapperCallSitePreviewLineMarkerProvider.kt
// （class → Java；companion object → static 成员；internal → package-private；嵌套 private object → static 嵌套单例类；
//   Kotlin 函数类型测试缝 → kotlin.jvm.functions.Function0/Function1）
package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.ui.nav.MapperNavigationTargets;
import cn.song.mybatisplus.visualizer.util.FatalErrors;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProvider;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * T-FR0063CallSitePreview：<b>MyBatis Mapper XML 调用处（上一层）预览 SQL 图标</b>。
 *
 * <p>用户诉求：Service 等调用方里 {@code mapper.selectById(...)} 的调用行（锚 = 被调方法名 identifier）
 * 也显示 SQL 预览图标，点击后看到的预览与 mapper.java 方法行
 * {@link MapperMethodPreviewLineMarkerProvider} <b>逐字节同源</b>（同一个
 * {@link XmlSqlGutterLineMarkerProvider#previewStatementTags} 渲染入口；同 id 的 {@code databaseId}
 * 多变体弹 {@code SqlSelectionDialog} 选择）。</p>
 *
 * <h2>复用既有开关（D5：一个语义族一个开关）</h2>
 *
 * <p>不新增设置项，直接复用 {@link PluginSettings.State#getCallSiteSqlPreviewEnabled()}（「在调用处也显示
 * 预览图标（上一层）」，默认 {@code false}）——与 {@link IbatisCallSitePreviewLineMarkerProvider}、
 * {@link HqlForwardedCallSiteGutterLineMarkerProvider} 同一先例。<b>state 不可读或开关非 true 即整趟
 * 零产出</b>（默认关是硬要求，读不到开关不擅自亮）。</p>
 *
 * <h2>只用慢趟：{@code getLineMarkerInfo} 恒 null</h2>
 *
 * <p>判定链要 {@code resolveMethod()} + {@link MapperNavigationTargets#statementTagsFor}（索引查询），
 * 不能放进平台逐元素热路径。故本类 {@code getLineMarkerInfo} 只有一行 {@code = null}，全部工作在
 * {@link #collectSlowLineMarkers}（{@code IbatisGutterHotPathTest} 扫描面已扩到本文件）。</p>
 *
 * <h2>逐元素认领（防 D327 双图标）</h2>
 *
 * <p>平台 {@code LineMarkersPass} 每趟会按 inside/outside 两次调慢趟；本类只对 {@code elements} 里
 * <b>自己这一枚</b> leaf 认领（{@link #candidateCall} 严格判定调用名 identifier），同一 anchor 每趟恰 1 枚。</p>
 *
 * <h2>dumb 窗整趟零产出</h2>
 *
 * <p>dumb 期 {@code resolveMethod()} 不可靠，乐观产出会把别的语句挂到这一行；且
 * {@code MapperNavigationTargets.statementTagsFor} 本身在 dumb 期返回空。故 dumb 窗直接早退
 * （与 {@link IbatisCallSitePreviewLineMarkerProvider} 同口径；点击期 dumb 则 {@code runWhenSmart} 重试）。</p>
 *
 * <h2>图标与共存</h2>
 *
 * <ul>
 * <li>图标复用 {@link MapperMethodPreviewLineMarkerProvider#SQL_PREVIEW_ICON}；</li>
 * <li>{@code Alignment.LEFT}：预览恒在左。另一车道（调用处跳转图标）用 {@code CENTER}，平台按 Alignment
 * 分列（LEFT 整体排在 CENTER 左侧），互不依赖注册顺序；</li>
 * <li>锚点互斥：{@link MapperMethodPreviewLineMarkerProvider} 锚声明行，本类锚调用行；
 * {@link IbatisCallSitePreviewLineMarkerProvider} / {@link HqlForwardedCallSiteGutterLineMarkerProvider}
 * 都要求被调方法<b>有方法体</b>（接口方法无方法体），Mapper 接口方法天然不被它们认领。</li>
 * </ul>
 *
 * <h2>点击</h2>
 *
 * <p>共用 {@link MapperMethodPreviewNavigation}（EDT 快照 + 后台 ReadAction 解析 + EDT 分发），与
 * mapper.java 方法行点击走同一条 {@code previewStatementTags(project, tags, sourceLocation)}；
 * 来源行号取调用行。</p>
 *
 * <p>注册见 {@code plugin.xml} 的 JAVA {@code codeInsight.lineMarkerProvider}（紧邻
 * {@code MapperMethodPreviewLineMarkerProvider} 之后，不加任何快捷键）；{@link GutterGroups} 归
 * {@code mapperXml} 组。</p>
 */
public class MapperCallSitePreviewLineMarkerProvider implements LineMarkerProvider {

    /**
     * 快速路径恒 null：本 provider 的判定全部在慢趟（理由见类注释「只用慢趟」）。
     *
     * <p><b>本方法体只允许这一行</b>：{@code IbatisGutterHotPathTest} 按此形态扫描热路径禁用词表。</p>
     */
    @Override
    public @Nullable LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element) {
        return null;
    }

    @Override
    public void collectSlowLineMarkers(@NotNull List<? extends PsiElement> elements,
                                       @NotNull Collection<? super LineMarkerInfo<?>> result) {
        if (elements.isEmpty()) return;
        // 方法头单次取 state，四道开关共用（GutterProviderSingleLookupGuardTest 口径）
        PluginSettings.State gutterState = stateProvider.invoke();
        // 设置门：复用既有开关，默认关；state 不可读或非 true 一律不产出
        if (gutterState == null || !gutterState.getCallSiteSqlPreviewEnabled()) return;
        if (!gutterState.getShowGutterIcon()) return;
        if (!GutterGroups.enabledFor(getClass(), gutterState)) return; // mapperXml 组
        Project project = elements.get(0).getProject();
        if (isDumbProvider.invoke(project)) return;
        // 元素门先整体过一遍（零 resolve），同时为密度门提供候选数
        List<PsiMethodCallExpression> candidates = new ArrayList<>();
        for (PsiElement element : elements) {
            PsiMethodCallExpression call = candidateCall(element);
            if (call != null) candidates.add(call);
        }
        if (candidates.isEmpty()) return;
        // 密度门：超上限整趟放弃（半残形态无法向用户解释「为什么只有前 N 个调用有图标」）
        Integer maxCandidates = maxCandidatesProvider.invoke();
        if (maxCandidates != null && maxCandidates > 0 && candidates.size() > maxCandidates) return;
        // 趟内 memo：同一 callee 一趟只查一次索引
        Map<PsiMethod, List<XmlTag>> tagsMemo = new HashMap<>();
        for (PsiMethodCallExpression call : candidates) {
            LineMarkerInfo<?> marker = markerFor(call, tagsMemo);
            if (marker != null) result.add(marker);
        }
    }

    /**
     * 一个候选调用 → 至多一枚调用处预览图标。
     *
     * <p><b>不 catch {@code ProcessCanceledException}</b>：取消必须上抛让本趟作废（同族契约）。</p>
     */
    private @Nullable LineMarkerInfo<?> markerFor(@NotNull PsiMethodCallExpression call,
                                                  @NotNull Map<PsiMethod, List<XmlTag>> tagsMemo) {
        PsiMethod callee = resolveCallee(call);
        if (callee == null) return null;
        PsiClass owner = callee.getContainingClass();
        if (owner == null) return null;
        if (!owner.isInterface()) return null;
        // getOrPut：同一 callee 一趟只查一次索引
        List<XmlTag> tags = tagsMemo.get(callee);
        if (tags == null) {
            tags = statementTagsProvider.invoke(callee);
            tagsMemo.put(callee, tags);
        }
        if (tags.isEmpty()) return null;
        // 锚必须是叶子（平台要求 LineMarker 注册在 leaf 元素）：被调方法名 identifier
        PsiElement anchor = call.getMethodExpression().getReferenceNameElement();
        if (anchor == null) return null;
        return new LineMarkerInfo<PsiElement>(
                anchor,
                anchor.getTextRange(),
                MapperMethodPreviewLineMarkerProvider.SQL_PREVIEW_ICON,
                elt -> MpSqlVisualizerBundle.message("gutter.mapperCallSitePreview.tooltip"),
                MapperCallSitePreviewNavigationHandler.INSTANCE,
                // 预览恒左：与另一车道调用处跳转图标（CENTER）按 Alignment 分列，不依赖收集顺序
                GutterIconRenderer.Alignment.LEFT,
                () -> MpSqlVisualizerBundle.message("gutter.mapperCallSitePreview.accessible.name")
        );
    }

    /** 解析被调方法：{@code ProcessCanceledException} 上抛；fatal 透传；其余异常按 null 降级。 */
    private @Nullable PsiMethod resolveCallee(@NotNull PsiMethodCallExpression call) {
        try {
            return call.resolveMethod();
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e;
            LOG.debug("[gutter] mapper call-site callee resolve failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * 调用处点击：与 mapper.java 方法行预览共用 {@link MapperMethodPreviewNavigation}。
     *
     * <p>判定在点击时按同一份 PSI 版本重做（后台 ReadAction 内 {@code resolveMethod()} +
     * {@code statementTagsFor}），EDT 只做锚点快照与来源行号。</p>
     */
    private static final class MapperCallSitePreviewNavigationHandler
            implements GutterIconNavigationHandler<PsiElement> {

        static final MapperCallSitePreviewNavigationHandler INSTANCE =
                new MapperCallSitePreviewNavigationHandler();

        @Override
        public void navigate(@Nullable MouseEvent e, PsiElement elt) {
            Project project = elt.getProject();
            boolean dumb;
            try {
                dumb = DumbService.isDumb(project);
            } catch (Throwable t) {
                dumb = false;
            }
            if (dumb) {
                DumbService.getInstance(project).runWhenSmart(() -> navigate(e, elt));
                return;
            }
            PsiMethodCallExpression call = PsiTreeUtil.getParentOfType(elt, PsiMethodCallExpression.class, false);
            if (call == null) return;
            String sourceLocation;
            try {
                var containingFile = call.getContainingFile();
                var document = containingFile != null ? containingFile.getViewProvider().getDocument() : null;
                Integer line = document != null
                        ? document.getLineNumber(call.getTextRange().getStartOffset()) + 1 : null;
                sourceLocation = line != null && containingFile != null
                        ? containingFile.getName() + ":" + line : null;
            } catch (Throwable t) {
                sourceLocation = null;
            }
            MapperMethodPreviewNavigation.navigate(project, call, sourceLocation, () -> {
                PsiMethod method = call.resolveMethod();
                return method == null ? List.of() : MapperNavigationTargets.statementTagsFor(method);
            });
        }
    }

    private static final Logger LOG = Logger.getInstance(MapperCallSitePreviewLineMarkerProvider.class);

    /** 密度门默认阈值：单趟单文件候选调用上限（0/负数＝关闭）。 */
    static final int DEFAULT_MAX_CANDIDATES = 2000;

    private static final Function0<PluginSettings.State> DEFAULT_STATE_PROVIDER = () -> {
        try {
            return PluginSettings.getInstance().getState();
        } catch (Throwable t) { // Kotlin runCatching.getOrNull() 语义
            return null;
        }
    };

    private static final Function1<Project, Boolean> DEFAULT_IS_DUMB = project -> {
        try {
            return DumbService.isDumb(project);
        } catch (Throwable t) {
            return false;
        }
    };

    private static final Function0<Integer> DEFAULT_MAX_CANDIDATES_PROVIDER = () -> DEFAULT_MAX_CANDIDATES;

    private static final Function1<PsiMethod, List<XmlTag>> DEFAULT_STATEMENT_TAGS_PROVIDER =
            MapperNavigationTargets::statementTagsFor;

    /** 测试缝：设置读取（生产＝{@code PluginSettings.getInstance().state}）。 */
    static volatile Function0<PluginSettings.State> stateProvider = DEFAULT_STATE_PROVIDER;

    /** 测试缝：dumb 判定（生产＝{@code DumbService.isDumb}）。 */
    static volatile Function1<Project, Boolean> isDumbProvider = DEFAULT_IS_DUMB;

    /** 测试缝：密度门阈值（0/负数＝关闭密度门）。 */
    static volatile Function0<Integer> maxCandidatesProvider = DEFAULT_MAX_CANDIDATES_PROVIDER;

    /** 测试缝：callee → XML 语句候选（生产＝{@code MapperNavigationTargets.statementTagsFor}）。 */
    static volatile Function1<PsiMethod, List<XmlTag>> statementTagsProvider = DEFAULT_STATEMENT_TAGS_PROVIDER;

    /** 测试缝：恢复生产默认门与解析器（生产代码不调用）。 */
    static void resetForTest() {
        stateProvider = DEFAULT_STATE_PROVIDER;
        isDumbProvider = DEFAULT_IS_DUMB;
        maxCandidatesProvider = DEFAULT_MAX_CANDIDATES_PROVIDER;
        statementTagsProvider = DEFAULT_STATEMENT_TAGS_PROVIDER;
    }

    /**
     * 候选调用：{@code element} 必须是 {@code PsiMethodCallExpression.methodExpression} 的
     * {@code referenceNameElement}（调用名 identifier），限定符里的同名 identifier 不算。
     */
    static @Nullable PsiMethodCallExpression candidateCall(@NotNull PsiElement element) {
        if (!(element instanceof PsiIdentifier identifier)) return null;
        if (!(identifier.getParent() instanceof PsiReferenceExpression ref)) return null;
        if (ref.getReferenceNameElement() != identifier) return null;
        if (!(ref.getParent() instanceof PsiMethodCallExpression call)) return null;
        if (call.getMethodExpression() != ref) return null;
        return call;
    }
}
