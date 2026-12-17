// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/HqlDefinitionSiteGutterLineMarkerProvider.kt
// （class → Java；companion → static；private object handler → 静态嵌套 enum 单例）
package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlInfo;
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator;
import cn.song.mybatisplus.visualizer.psi.jpa.DaoQueryKind;
import cn.song.mybatisplus.visualizer.psi.jpa.HqlParameter;
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProvider;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.IconLoader;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * HQL 定义处锚点预览图标（T-HqlPassthroughPreview 券1 / D2）：
 * 当方法把 HQL 拼好后存入<b>局部变量</b>、再把这个变量当实参<b>外传给某个 helper 方法</b>执行，
 * 而该 helper 又不在本方法体内直接调 DAO 时，在<b>方法名行</b>（{@code PsiMethod.nameIdentifier}）显示预览图标。
 *
 * <p>覆盖用户现场 {@code getBooking} 形态：HQL 在业务方法内拼好 → 存局部变量 → {@code oneOrThrow(label, hql, …)}
 * 泛型 helper 透传 → helper 内 {@code commonDao.findByQuery(hql, …)}。静态求值链止于方法边界，
 * 调用行（DAO 处）与本方法都取不到值（计划 §三），故在定义处补一枚入口：HQL 字面量本身在本方法内
 * 静态完全可求值，图标点开即预览该 HQL。</p>
 *
 * <p><b>性能红线</b>：daemon 快速路径（{@link #getLineMarkerInfo}）锚方法名 {@link PsiIdentifier}（每方法唯一 leaf）。
 * 前置全 O(1)：类型早退 → 单次取 state（总闸 + 组显隐共用）→ 方法体存在性；随后一次纯文本预筛
 * （{@code body.text} 含引号、含 {@code from}/{@code select}，单次 {@code indexOf}，零正则、零分配）；预筛放行后<b>一次</b>
 * 方法体子树遍历（{@link PsiTreeUtil#collectElements} 一次取全 {@code PsiLocalVariable} 与 {@code PsiMethodCallExpression}），
 * 与 {@link StringSqlMethodGutterLineMarkerProvider} 的 {@code hasStringSqlCall} 同量级。完整转换仅在点击时后台
 * ReadAction 执行（{@link SqlPreviewService#previewAsync}）。</p>
 *
 * <p><b>同语句让位（关键，防双图标）</b>：若本方法体内存在<b>已被现有 provider 认领</b>的 DAO HQL 调用
 * （{@link CustomDaoHqlLocator#locate} 非 null），本 provider 让位返回 null——否则同一条 HQL 会在方法名行
 * 与调用行各亮一枚（计划 §2.2 读数 3 是依据）。与 {@link StringSqlMethodGutterLineMarkerProvider} 亦天然
 * 互斥：后者认领白名单 JDBC 调用且对 CUSTOM_DAO 家族显式让位，本 provider 只在「HQL 局部变量外传且
 * body 内无已认领 DAO 调用」时认领，两者判据不相交。</p>
 *
 * <p>注册见 plugin.xml {@code <codeInsight.lineMarkerProvider language="JAVA" .../>}（紧随
 * {@link CustomDaoHqlGutterLineMarkerProvider} 注册块之后）。</p>
 */
public class HqlDefinitionSiteGutterLineMarkerProvider implements LineMarkerProvider {

    /** Kotlin object → Java 单例承载（测试与平台注册共用）。 */
    public static final HqlDefinitionSiteGutterLineMarkerProvider INSTANCE =
            new HqlDefinitionSiteGutterLineMarkerProvider();

    @Override
    public @Nullable LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element) {
        // LineMarker 框架只传递 leaf 元素：锚点为方法定义名 PsiIdentifier。
        // 最便宜的 O(1) 类型早退提到设置读取之前（与 StringSqlMethod 同口径）。
        if (!(element instanceof PsiIdentifier)) return null;
        if (!(element.getParent() instanceof PsiMethod method)) return null;
        // 锚点必须是方法自身的方法名 identifier（变量名 / 字段名 / 其它 identifier 一律早退）
        if (method.getNameIdentifier() != element) return null;
        // F36（T-PerfSweep16）：方法头单次取 state，总闸与组显隐共用（每到达元素 app 级查找收敛为 1 次）
        PluginSettings.State gutterState;
        try {
            gutterState = PluginSettings.getInstance().getState();
        } catch (Throwable e) { // Kotlin runCatching.getOrNull() 语义
            gutterState = null;
        }
        if (gutterState != null && !gutterState.getShowGutterIcon()) return null;
        if (!GutterGroups.enabledFor(getClass(), gutterState)) return null; // R2 分组显隐（本 provider 归 jpaHql 组）
        PsiCodeBlock body = method.getBody();
        if (body == null) return null;
        // O(1) 纯文本预筛（零正则、零 resolve、零分配）：HQL 承载变量必含字符串字面量（引号），
        // 且 HQL 必含 from/select。预筛不过 → 无候选，直接返回。
        if (!passesBodyPrefilter(body)) return null;
        if (findHqlDefinitionSiteInfo(method, body) == null) return null;
        return new LineMarkerInfo<>(
                element,
                element.getTextRange(),
                HQL_DEFINITION_SITE_ICON,
                elt -> MpSqlVisualizerBundle.message("gutter.hqlDefinitionSite.tooltip"),
                HqlDefinitionSiteNavigationHandler.INSTANCE,
                GutterIconRenderer.Alignment.CENTER,
                () -> MpSqlVisualizerBundle.message("gutter.hqlDefinitionSite.accessible.name"));
    }

    /** 方法体文本长度护栏（字符）：超限跳过（极端大方法护栏，沿用 StringSqlMethod 口径）。 */
    private static final int MAX_BODY_TEXT_LENGTH = 200_000;

    /** 测试缝：引号/关键字预筛放行后的方法体子树遍历次数（断言预筛零触达）。 */
    static final AtomicInteger BODY_SCAN_COUNT = new AtomicInteger(0);

    private static final javax.swing.Icon HQL_DEFINITION_SITE_ICON =
            IconLoader.getIcon("/icons/sqlGutter.svg", HqlDefinitionSiteGutterLineMarkerProvider.class);

    private HqlDefinitionSiteGutterLineMarkerProvider() {
    }

    /**
     * O(1) 纯文本预筛：方法体文本含引号（字符串字面量必在）且含 {@code from}/{@code select}（大小写不敏感，
     * 单次 {@code indexOf}，零正则零分配），且长度未超护栏。
     */
    private static boolean passesBodyPrefilter(@NotNull PsiCodeBlock body) {
        String text = body.getText();
        if (text.length() > MAX_BODY_TEXT_LENGTH) return false;
        if (text.indexOf('"') < 0) return false;
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.indexOf("from") < 0 && lower.indexOf("select") < 0) return false;
        return true;
    }

    /**
     * 结构判定（预筛放行后调用；一次方法体子树遍历）：
     * 找 {@code PsiLocalVariable}，其初始化式经 {@link CustomDaoHqlLocator#extractHqlTextForPreview} 求值后
     * {@link CustomDaoHqlLocator#hqlContentMatches} 为真，<b>且</b>该变量在本方法体内被当作实参传给某个
     * {@link PsiMethodCallExpression}（纯结构：某调用实参是 {@code PsiReferenceExpression} 且 resolve 到该变量）。
     * 命中且<b>方法体内无已认领的 DAO HQL 调用</b>时构造 {@link CustomDaoHqlInfo}；否则返回 null（让位）。
     *
     * <p>getLineMarkerInfo（快路径）与点击导航（后台 ReadAction）共用本函数，单一事实源。</p>
     */
    static @Nullable CustomDaoHqlInfo findHqlDefinitionSiteInfo(@NotNull PsiMethod method, @Nullable PsiCodeBlock body) {
        if (body == null) return null;
        BODY_SCAN_COUNT.incrementAndGet();
        // 一次子树遍历同时取全局部变量与方法调用（零重复遍历）
        List<PsiElement> elements = new ArrayList<>();
        com.intellij.psi.PsiElement[] collected = PsiTreeUtil.collectElements(body, el -> true);
        List<PsiMethodCallExpression> calls = new ArrayList<>();
        List<PsiLocalVariable> variables = new ArrayList<>();
        for (com.intellij.psi.PsiElement el : collected) {
            if (el instanceof PsiMethodCallExpression call) calls.add(call);
            else if (el instanceof PsiLocalVariable variable) variables.add(variable);
        }
        if (calls.isEmpty() || variables.isEmpty()) return null;
        for (PsiLocalVariable variable : variables) {
            PsiExpression initializer = variable.getInitializer();
            if (initializer == null) continue;
            CustomDaoHqlLocator.HqlStringResult extracted = CustomDaoHqlLocator.extractHqlTextForPreview(initializer);
            String text = extracted.getHql();
            if (!CustomDaoHqlLocator.hqlContentMatches(text)) continue;
            if (!isForwardedAsCallArgument(variable, calls)) continue;
            // 同语句让位：body 内已有被现有 provider 认领的 DAO HQL 调用 → 让位，防方法名行/调用行双图标
            boolean claimed = false;
            for (PsiMethodCallExpression call : calls) {
                if (CustomDaoHqlLocator.INSTANCE.locate(call) != null) {
                    claimed = true;
                    break;
                }
            }
            if (claimed) return null;
            if (text == null) continue;
            List<HqlParameter> parameters = new ArrayList<>();
            for (String name : CustomDaoHqlLocator.namedParamNamesOf(text)) {
                parameters.add(new HqlParameter(name, "", false));
            }
            return new CustomDaoHqlInfo(
                    text,
                    extracted.isLiteral(),
                    CustomDaoHqlLocator.entityNameOf(text),
                    parameters,
                    method,
                    ParamSource.NONE,
                    DaoQueryKind.HQL);
        }
        return null;
    }

    /** 该局部变量是否在本方法体内被当作实参传给某个方法调用（纯结构 + 一次 resolve）。 */
    private static boolean isForwardedAsCallArgument(
            @NotNull PsiLocalVariable variable, @NotNull List<PsiMethodCallExpression> calls) {
        for (PsiMethodCallExpression call : calls) {
            for (PsiExpression arg : call.getArgumentList().getExpressions()) {
                if (arg instanceof PsiReferenceExpression ref) {
                    try {
                        if (ref.resolve() == variable) return true;
                    } catch (Throwable ignored) {
                        // resolve 失败按「不是该变量」处理（与 Kotlin === 判空语义一致）
                    }
                }
            }
        }
        return false;
    }

    /**
     * 点击处理：EDT 捕获锚点方法，HQL 求值与转换在后台 ReadAction（{@link SqlPreviewService#previewAsync} 内），
     * 完成后 EDT 渲染——与 {@link CustomDaoHqlGutterLineMarkerProvider} 同形态。
     */
    private enum HqlDefinitionSiteNavigationHandler implements GutterIconNavigationHandler<PsiElement> {
        INSTANCE;

        @Override
        public void navigate(@Nullable MouseEvent e, @NotNull PsiElement elt) {
            PsiMethod method = PsiTreeUtil.getParentOfType(elt, PsiMethod.class, false);
            if (method == null) return;
            Project project = elt.getProject();
            SqlPreviewService service = project.getService(SqlPreviewService.class);
            SqlPreviewService.previewAsync(project, () -> {
                CustomDaoHqlInfo info = HqlDefinitionSiteGutterLineMarkerProvider
                        .findHqlDefinitionSiteInfo(method, method.getBody());
                return info != null ? service.previewCustomDaoHqlInfo(info, method) : null;
            }, result -> {
                SqlPreviewService.showResult(project, result);
                return kotlin.Unit.INSTANCE;
            });
        }
    }
}
