// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/CustomDaoHqlKotlinGutterLineMarkerProvider.kt
// （class → Java；companion object → static 嵌套；private object handler → 静态嵌套类）
// ⚠ 依赖 lane/k2j-sync182-psiB 的 CustomDaoHqlKotlinLocator.java（psi/jpa 包，同批同步）：
//   本类静态引用 org.jetbrains.kotlin.psi.*，只允许注册在 META-INF/kotlin-optional.xml（主 plugin.xml 不得引用）。
package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlInfo;
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlKotlinLocator;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProvider;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.IconLoader;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.kotlin.psi.KtCallExpression;
import org.jetbrains.kotlin.psi.KtNameReferenceExpression;

import java.awt.event.MouseEvent;
import javax.swing.Icon;

/**
 * 自定义 DAO 方法 HQL gutter 预览图标——<b>Kotlin 承载</b>（T-DemoPreviewAnchorGuard D3）。
 *
 * <p>与 Java 侧 {@link CustomDaoHqlGutterLineMarkerProvider} 一一对应：同一枚图标、同一族 tip/无障碍文案、
 * 同一个预览管道（{@code SqlPreviewService.previewCustomDaoHqlInfo}），差别只在认领入口——
 * 这里是 {@code KtCallExpression}（{@link CustomDaoHqlKotlinLocator}），Java 侧是 {@code PsiMethodCallExpression}。</p>
 *
 * <h2>缺口背景</h2>
 *
 * <p>{@code kotlin-optional.xml} 此前只给 Kotlin 注册了 {@link SqlGutterLineMarkerProvider}（Wrapper 链，且对 {@code .kt}
 * fail-closed），{@code CustomDaoHql} / {@code Hql} / {@code JdbcTemplate} 等 provider 都只注册 {@code language="JAVA"}——
 * {@code .kt} 文件里 {@code commonDao.findByQuery(hql, ...)} <b>零预览入口</b>（图标与主动入口同时静默）。</p>
 *
 * <h2>加载边界（Java-only 环境不许炸）</h2>
 *
 * <p>本类静态引用 Kotlin PSI（经 {@link CustomDaoHqlKotlinLocator}），<b>只</b>注册在 {@code META-INF/kotlin-optional.xml}，
 * 由 {@code org.jetbrains.kotlin} 可选依赖门控加载；主 {@code plugin.xml} 不得引用本类。</p>
 *
 * <h2>性能红线（与 Java 侧同口径）</h2>
 *
 * <p>{@link #getLineMarkerInfo} 逐 leaf 回调：开关判断 + 「leaf 是否方法名标识符」+ 名字启发（O(1) 文本）先行，
 * 内容正则与局部变量跟随仅在名字命中后执行；完整转换在点击后的
 * {@link SqlPreviewService#previewAsync} 后台线程（EDT 禁止 PSI 慢操作）。</p>
 */
public class CustomDaoHqlKotlinGutterLineMarkerProvider implements LineMarkerProvider {

    /** Kotlin object → Java 单例承载（测试侧 getInstance 等价）。 */
    public static final CustomDaoHqlKotlinGutterLineMarkerProvider INSTANCE =
            new CustomDaoHqlKotlinGutterLineMarkerProvider();

    @Override
    public @Nullable LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element) {
        // F36 定例（GutterProviderSingleLookupGuardTest）：方法头单次取 state，总闸与组显隐共用
        PluginSettings.State gutterState;
        try {
            gutterState = PluginSettings.getInstance().getState();
        } catch (Throwable e) { // Kotlin runCatching.getOrNull() 语义
            gutterState = null;
        }
        if (gutterState != null && !gutterState.getShowGutterIcon()) return null;
        if (!GutterGroups.enabledFor(getClass(), gutterState)) return null; // R2 分组显隐（jpaHql 组）
        if (CustomDaoHqlKotlinLocator.locate(element) == null) return null;
        return new LineMarkerInfo<>(
                element,
                element.getTextRange(),
                CUSTOM_DAO_HQL_KOTLIN_PREVIEW_ICON,
                elt -> MpSqlVisualizerBundle.message("gutter.customDaoHql.tooltip"),
                CustomDaoHqlKotlinNavigationHandler.INSTANCE,
                GutterIconRenderer.Alignment.CENTER,
                () -> MpSqlVisualizerBundle.message("gutter.customDaoHql.accessible.name"));
    }

    /**
     * 点击 → 后台转换 → 弹预览（Java 侧同款链路）。
     *
     * <p><b>认领判定在后台读动作里重做一次</b>（而不是把 {@code getLineMarkerInfo} 时刻的判定结果缓存到锚点上）：
     * 与 Java 侧 NavigationHandler 同口径——锚点 PSI 在点击时可能已随文档改动失效，重做是最省心的
     * 「判定与转换为同一份 PSI 版本」保证；重复成本只是 1 次名字启发 + 1 次内容正则。</p>
     *
     * <p>T-KotlinGutterIconClick：平台 hover 与 click 回调的 PSI 形态不保证一致，必须先经
     * {@link #callExpressionForNavigation} 归一；归一失败不再静默 {@code return}，走既有 null 结果轻通知。</p>
     */
    private enum CustomDaoHqlKotlinNavigationHandler implements GutterIconNavigationHandler<PsiElement> {
        INSTANCE;

        @Override
        public void navigate(@Nullable MouseEvent e, @NotNull PsiElement elt) {
            Project project = elt.getProject();
            KtCallExpression call = callExpressionForNavigation(elt);
            if (call == null) {
                SqlPreviewService.showResult(project, null);
                return;
            }
            SqlPreviewService service = project.getService(SqlPreviewService.class);
            SqlPreviewService.previewAsync(project, () -> {
                CustomDaoHqlInfo info = previewInfoFor(call);
                return info != null ? service.previewCustomDaoHqlInfo(info, call) : null;
            }, result -> {
                SqlPreviewService.showResult(project, result);
                return kotlin.Unit.INSTANCE;
            });
        }
    }

    private static final Icon CUSTOM_DAO_HQL_KOTLIN_PREVIEW_ICON =
            IconLoader.getIcon("/icons/sqlGutter.svg", CustomDaoHqlKotlinGutterLineMarkerProvider.class);

    private CustomDaoHqlKotlinGutterLineMarkerProvider() {
    }

    // ------------------------------------------------------------------
    // companion object（Kotlin）→ static 成员区
    // ------------------------------------------------------------------

    /**
     * navigate 取预览信息——<b>必须走 {@link CustomDaoHqlKotlinLocator#locateCall}</b>（面向 {@code KtCallExpression}）。
     *
     * <p>T-KotlinGutterLocateMisuse（真机 beta.4 定案）：此处曾误用 {@code CustomDaoHqlKotlinLocator.locate(call)}。
     * {@code locate} 的入参语义是<b>锚点 leaf</b>（方法名标识符），内部第一句即 {@code callExpressionOf(anchor)}，
     * 而 {@code KtCallExpression.parent} 是 {@code KtDotQualifiedExpression} 而非 {@code KtNameReferenceExpression}，于是必然归一失败
     * 返回 null ⇒ navigate 走进 {@code showResult(project, null)} ⇒ 用户看到「未在关联处找到可预览的 SQL 源」，
     * 而点击分派、归一、handler 调用<b>全程正常</b>。真机探针读数：
     * {@code detail: parentClass=KtNameReferenceExpression call=true locateCall=true} 紧接 {@code preview: info=false}。</p>
     *
     * <p>独立成函数是为了让门禁用例<b>直接调用生产实现</b>，反向验证才能生效
     * （若只用测试内联 {@code locateCall}，handler 改错时测试依然绿）。</p>
     */
    static @Nullable CustomDaoHqlInfo previewInfoFor(@NotNull KtCallExpression call) {
        return CustomDaoHqlKotlinLocator.locateCall(call);
    }

    /**
     * navigate 锚点形态归一（T-KotlinGutterIconClick，供 handler 与测试共用）。
     *
     * <p>真机 beta.3 读数：hover 出图标、点击静默——{@code getLineMarkerInfo} 收到的是 IDENTIFIER leaf，
     * 而 click 分发的 {@link PsiElement} 可能是方法名引用、调用表达式或实参内部的包装节点。
     * 依次尝试四种形态；每个候选都交给既有 {@link CustomDaoHqlKotlinLocator#locateCall} 校验
     * （callee 必须是 {@code findByQuery} 类方法且首参是 HQL 承载），不新写判定逻辑。</p>
     *
     * <p>兜底只向上找<b>最多 2 个 {@code KtCallExpression} 祖先</b>，零 resolve、零全文件扫描。</p>
     */
    public static @Nullable KtCallExpression callExpressionForNavigation(@NotNull PsiElement anchor) {
        if (anchor instanceof KtCallExpression directCall
                && CustomDaoHqlKotlinLocator.locateCall(directCall) != null) {
            return directCall;
        }

        if (anchor instanceof KtNameReferenceExpression nameRef) {
            if (nameRef.getParent() instanceof KtCallExpression direct
                    && direct.getCalleeExpression() == nameRef
                    && CustomDaoHqlKotlinLocator.locateCall(direct) != null) {
                return direct;
            }
        }

        KtCallExpression viaLocator = CustomDaoHqlKotlinLocator.callExpressionOf(anchor);
        if (viaLocator != null && CustomDaoHqlKotlinLocator.locateCall(viaLocator) != null) {
            return viaLocator;
        }

        PsiElement cursor = anchor;
        for (int i = 0; i < 2; i++) {
            KtCallExpression call = PsiTreeUtil.getParentOfType(cursor, KtCallExpression.class, true);
            if (call == null) return null;
            if (CustomDaoHqlKotlinLocator.locateCall(call) != null) return call;
            cursor = call;
        }
        return null;
    }
}
