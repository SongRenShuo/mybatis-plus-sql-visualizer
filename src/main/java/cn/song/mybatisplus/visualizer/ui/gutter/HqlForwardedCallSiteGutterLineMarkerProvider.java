// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/HqlForwardedCallSiteGutterLineMarkerProvider.kt
// （class → Java；companion → static；private object handler → 静态嵌套类；data class → record）
package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.psi.PreviewReceiverResolver;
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
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * HQL 经泛型 helper 透传的<b>调用行</b>预览图标（T-HqlPassthroughPreview 券2 / 计划 D1）。
 *
 * <h2>覆盖形态（用户现场这一行现在零图标）</h2>
 *
 * <pre>
 * private BaseLocation getLocation(String code, ...) {
 *     String hql = "from BaseLocation where ... :code" + " and status = 'E'" + ...;
 *     return getUniqueResult(field + "[" + code + "]", hql, names, values); // ← 本 provider 锚这一行
 * }
 * private &lt;T&gt; T getUniqueResult(String label, String hql, String[] names, Object[] values) {
 *     List&lt;T&gt; matches = commonDao.findByQuery(hql, names, values);        // ← 真正的 DAO 调用（别家 provider 的事）
 * }
 * </pre>
 *
 * <p>现有静态求值链只覆盖「<b>同方法体内</b>的表达式链」（字面量 / {@code +} 拼接 / 局部变量 / StringBuilder /
 * 源码可见方法返回值）。HQL 值从<b>调用方实参</b>流向<b>被调方法形参</b>这个方向没有覆盖，于是
 * {@code commonDao.findByQuery(hql, …)} 的首参在 DAO 调用行被降级成变量名 {@code "hql"}、内容正则必然失败、
 * 整条链零图标（根因见计划 §三.1，逐条有代码位置）。</p>
 *
 * <h2>认领链（慢趟；每步失败即止）</h2>
 *
 * <ol>
 * <li><b>零 resolve 预筛</b> {@link PreviewReceiverResolver#hasStringLikeArg}（实参里至少一个字符串形态）；</li>
 * <li>{@code resolveMethod()}（每个候选 1 次，慢趟允许）——<b>解析不到即止</b>：jar 内 / 动态代理形态无源码，
 *     本通道不猜（计划 §六「被调方法在 jar 里 → 0 枚」）；</li>
 * <li>被调方法体内找「DAO HQL 调用」：{@link PreviewReceiverResolver#classify} 家族不是
 *     {@code JDBC_TEMPLATE} / {@code JPA_SESSION}，且 {@link CustomDaoHqlLocator#nameHeuristicMatches} 命中名字启发
 *     （qualifier 名取法照 {@link CustomDaoHqlGutterLineMarkerProvider} 的预筛形态）。<b>不跑内容正则</b>——
 *     该调用的 HQL 是形参，正则必然失败（这正是本通道存在的原因）；</li>
 * <li>该 inner 调用首参 {@code resolve()} 到<b>被调方法的 PsiParameter</b> → 记形参下标（{@link HqlForwardedParamIndex}
 *     正缓存，键含被调方法指针 + 所在文件 {@code modificationStamp}）；</li>
 * <li>形参下标映射回<b>调用处实参</b> → {@link CustomDaoHqlLocator#extractHqlTextForPreview} 求值
 *     （与认领判定同一实现，禁止复制第二份提取逻辑）→ {@link CustomDaoHqlLocator#hqlContentMatches} 判定。
 *     实参本身又是上层形参时求值只得到变量名，内容判定不成立 ⇒ 天然不出图标（多层透传的边界，
 *     计划 D4「不递归」，本实现<b>只跟一层</b>）；</li>
 * <li>命中 → 在<b>调用行的方法名 leaf</b>（{@code call.methodExpression.referenceNameElement}）挂图标。</li>
 * </ol>
 *
 * <h2>快路径零 resolve（红线）</h2>
 *
 * <p>{@link #getLineMarkerInfo} <b>一律返回 null</b>——本通道的全部判定都要 {@code resolveMethod()} + 被调方法体遍历，
 * 放进逐 leaf 回调的热路径就是性能事故（计划 §五：D1 不进快趟）。图标全部由
 * {@link #collectSlowLineMarkers} 产出，且<b>逐元素认领</b>（见下节）。</p>
 *
 * <h2>慢趟必须逐元素认领（平台一个高亮 pass 会把本函数调用两次）</h2>
 *
 * <p>平台 {@code LineMarkersPass} 把一个文件的元素按「脏区 / 可见区」切成两份，<b>分别</b>调一次慢趟 provider：
 * {@code queryProviders(elements.inside(), …)} 与 {@code queryProviders(elements.outside(), …)}，两次都落到
 * {@code provider.collectSlowLineMarkers(…)}。由此推出三条硬约束：</p>
 *
 * <ol>
 * <li><b>每个 leaf 在一个 pass 里只出现在 {@code inside} / {@code outside} 之一</b> ⇒ 逐元素认领天然幂等：
 *     一个 anchor 在一个 pass 里恰 1 枚；</li>
 * <li><b>禁止「整文件扫描 + 调用级去重集」</b>（D327 的根因）：{@code HashSet<PsiFile>} 的生命周期是
 *     「一次 provider 调用」，比平台的「一个 pass 两次调用」短一级 ⇒ 两次各扫一遍全文件、
 *     同一个 anchor 各产一枚；普通 {@code LineMarkerInfo} 不参与 {@code mergeLineMarkers}，两枚都进 gutter
 *     ⇒ 同行两枚图标；</li>
 * <li><b>禁止任何跨调用的去重状态</b>：平台不向 provider 暴露 {@code passId}，跨调用的登记要么重复
 *     （pass 边界变了），要么把图标「粘性吞掉」（下一次 pass 不产出）。幂等性只能来自
 *     「逐元素认领」这个形态本身。</li>
 * </ol>
 *
 * <p>元素门 {@link #candidateCall} 是 O(1) 语法判定（零 resolve、零子树遍历），形态照
 * {@code IbatisCallSiteTargets.candidateCall}。</p>
 *
 * <h2>与既有 provider 的边界</h2>
 *
 * <ul>
 * <li><b>同行双图标</b>：若该调用本身已被 {@link CustomDaoHqlLocator#locate} 认领（典型
 *     {@code commonDao.findByQuery(buildHql(), …)} 的 T-HqlHelperReturn 形态），本 provider <b>让位</b>——
 *     两枚图标会挂在同一个方法名 leaf 上。</li>
 * <li><b>字面量让位门不适用</b>：{@code IbatisCallYieldGate} / {@code CommandNameLiteralGate} 都要求 inner 调用首参是
 *     <b>字面量</b>，而本通道的 inner 首参按定义必然是形参（④），两道门恒为假，故不调用（零成本省略）。</li>
 * <li><b>定义处锚点</b>是另一张券（D2 {@link HqlDefinitionSiteGutterLineMarkerProvider}），锚方法与锚行不相交。</li>
 * </ul>
 *
 * <h2>开关</h2>
 *
 * <p>总闸 {@code showGutterIcon} + 分组 {@code jpaHql}（{@link GutterGroups}，与本通道的语义家族一致）。
 * 通道开关＝<b>复用 T-CallSitePreview 的设置项</b> {@code PluginSettings.State.callSiteSqlPreviewEnabled}
 * （设置页「调用处也显示预览图标（上一层）」，默认 <b>关</b>，计划 D5：一个语义族一个开关，不新增设置项）。
 * 关闭时本通道零产出，行为与加入本通道前逐字节一致。</p>
 *
 * <p>注册见 {@code plugin.xml} 的 JAVA {@code <codeInsight.lineMarkerProvider>}（紧跟
 * {@link JdbcTemplateSqlGutterLineMarkerProvider} 之后）。</p>
 */
public class HqlForwardedCallSiteGutterLineMarkerProvider implements LineMarkerProvider {

    /**
     * 快路径<b>恒 null</b>（性能红线）：本通道全部判定需要 {@code resolveMethod()} + 被调方法体遍历，
     * 不得进逐 leaf 回调的热路径。图标只在 {@link #collectSlowLineMarkers} 产出。
     */
    @Override
    public @Nullable LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element) {
        return null;
    }

    @Override
    public void collectSlowLineMarkers(@NotNull List<? extends PsiElement> elements,
                                       @NotNull Collection<? super LineMarkerInfo<?>> result) {
        if (elements.isEmpty()) return;
        // F36 定例（GutterProviderSingleLookupGuardTest）：方法头单次取 state，总闸与组显隐共用
        PluginSettings.State gutterState;
        try {
            gutterState = PluginSettings.getInstance().getState();
        } catch (Throwable e) { // Kotlin runCatching.getOrNull() 语义
            gutterState = null;
        }
        if (gutterState != null && !gutterState.getShowGutterIcon()) return;
        if (!GutterGroups.enabledFor(getClass(), gutterState)) return; // R2 分组显隐（jpaHql 组）
        if (!enabledProvider.getAsBoolean()) return; // 通道开关（设置项 callSiteSqlPreviewEnabled，默认关）

        Project project = elements.get(0).getProject();
        HqlForwardedParamIndex index = project.getService(HqlForwardedParamIndex.class);
        // 逐元素认领（平台契约见类 KDoc「一个 pass 两次调用」）：只对 elements 里**自己这一枚** leaf
        // 认领，一个 leaf 只属于 inside / outside 之一 ⇒ 同一 anchor 每 pass 恰 1 枚。
        // 反例（D327）：整文件扫描 + 调用级 scannedFiles 会让两次调用各产一枚。
        for (PsiElement element : elements) {
            PsiMethodCallExpression call = candidateCall(element);
            if (call == null) continue;
            LineMarkerInfo<?> marker = createMarker(call, index);
            if (marker != null) result.add(marker);
        }
    }

    /**
     * 一个调用表达式 → 一枚 marker（null＝不是本通道的调用行）。
     *
     * <p>判定链见类 KDoc ①~⑥；任一步失败即返回 null（保守不标：宁可漏标不重复标，与 gutter 家族既有口径一致）。
     * <b>不 catch 任何异常</b>：{@code ProcessCanceledException} 必须上抛让本趟作废，吞掉等于把「没算完」
     * 写成「没有」（同族教训见 {@code IbatisJavaToXmlLineMarkerProvider.createMarkers}）。</p>
     */
    private static @Nullable LineMarkerInfo<?> createMarker(
            @NotNull PsiMethodCallExpression call, @NotNull HqlForwardedParamIndex index) {
        ForwardedHql forwarded = resolveForwardedHql(call, index);
        if (forwarded == null) return null;
        // 让位门：该调用本身已被 CustomDaoHql 通道认领（同一方法名 leaf 上会双图标）
        if (CustomDaoHqlLocator.locate(call) != null) return null;
        // 锚点＝调用行的方法名 leaf（`oneOrThrow(` 里的 `oneOrThrow`）
        if (!(call.getMethodExpression().getReferenceNameElement() instanceof PsiIdentifier anchor)) return null;
        return new LineMarkerInfo<>(
                anchor,
                anchor.getTextRange(),
                HQL_CALL_SITE_PREVIEW_ICON,
                elt -> MpSqlVisualizerBundle.message("gutter.hqlCallSitePreview.tooltip"),
                HqlCallSiteNavigationHandler.INSTANCE,
                GutterIconRenderer.Alignment.CENTER,
                () -> MpSqlVisualizerBundle.message("gutter.hqlCallSitePreview.accessible.name"));
    }

    /**
     * 点击 → 后台转换 → 弹预览（与 {@link CustomDaoHqlGutterLineMarkerProvider} 同一条管道）。
     *
     * <p>判定在后台读动作里<b>重做一次</b>（不在锚点上缓存判定结果）：锚点 PSI 在点击时可能已随文档改动
     * 失效，重做是最省心的「判定与转换为同一份 PSI 版本」保证。</p>
     */
    private enum HqlCallSiteNavigationHandler implements GutterIconNavigationHandler<PsiElement> {
        INSTANCE;

        @Override
        public void navigate(@Nullable MouseEvent e, @NotNull PsiElement elt) {
            Project project = elt.getProject();
            PsiMethodCallExpression call = callOf(elt);
            if (call == null) return;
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

    /** 被调方法体文本长度护栏（字符）：超限跳过（同 {@code StringSqlMethodGutterLineMarkerProvider} 口径）。 */
    private static final int MAX_BODY_TEXT_LENGTH = 200_000;

    private static final javax.swing.Icon HQL_CALL_SITE_PREVIEW_ICON =
            IconLoader.getIcon("/icons/sqlGutter.svg", HqlForwardedCallSiteGutterLineMarkerProvider.class);

    // ------------------------------------------------------------------
    // 成本取证缝（T-HqlPassthroughPreview 收口券，照 CustomDaoHqlLocator.path1Runs 范式）
    //
    // 生产侧纯自增计数、无行为影响；供 HqlForwardedCallSiteCostTest 断言「每候选只 resolve 一次、
    // 被调方法体只扫一次（其余趟走缓存）」——成本退化不改变行为，行为用例看不出来（LESSONS 的假绿形态）。
    // ------------------------------------------------------------------

    /** 走过 {@code call.resolveMethod()} 的次数（慢趟每候选 1 次，缓存命中不解）。 */
    static final AtomicInteger resolveCalls = new AtomicInteger(0);

    /** 真正遍历被调方法体（{@code collectForwardedParamIndices}）的次数；缓存命中不增。 */
    static final AtomicInteger calleeBodyScans = new AtomicInteger(0);

    /** 通过零 resolve 预筛（{@link PreviewReceiverResolver#hasStringLikeArg}）的候选调用数。 */
    static final AtomicInteger candidateCalls = new AtomicInteger(0);

    /** 测试缝：清零三段计数。 */
    static void resetCostCountersForTest() {
        resolveCalls.set(0);
        calleeBodyScans.set(0);
        candidateCalls.set(0);
    }

    /**
     * 测试缝：通道开关（生产＝读设置项 {@code PluginSettings.State.callSiteSqlPreviewEnabled}，默认关）。
     *
     * <p>与 {@code IbatisXmlToJavaLineMarkerProvider.requiresCallerProvider} 同形态——单测换掉再还原。
     * 设置读取失败（服务不可用）按<b>关</b>处理：调用处图标是显式开启的能力，读不到开关时不应擅自亮。</p>
     */
    static volatile java.util.function.BooleanSupplier enabledProvider =
            () -> {
                try {
                    return PluginSettings.getInstance().getState().getCallSiteSqlPreviewEnabled();
                } catch (Throwable t) {
                    return false;
                }
            };

    /**
     * 点击期取预览信息（<b>独立成函数</b>供 handler 与门禁用例共用：只用测试内联实现的话，
     * handler 改错时用例依然绿）。
     *
     * <p>构造口径照计划 §4.2 第 6 条：{@code hql}＝调用处求值文本、{@code isLiteralHql}＝求值是否纯字面量、
     * {@code entityClassName}＝FROM 提取、{@code parameters}＝HQL 命名参数（值留空、非位置参数）、
     * {@code method}＝<b>被调方法</b>（实体/模块/方言证据上下文）、{@code paramSource}＝NONE（参数名/值在调用方，
     * 本通道不做 name-value 解析）、{@code kind}＝HQL。</p>
     */
    static @Nullable CustomDaoHqlInfo previewInfoFor(@NotNull PsiMethodCallExpression call) {
        ForwardedHql forwarded = resolveForwardedHql(call, indexOf(call));
        if (forwarded == null) return null;
        String hql = forwarded.hql;
        List<HqlParameter> parameters = new ArrayList<>();
        for (String name : CustomDaoHqlLocator.namedParamNamesOf(hql)) {
            parameters.add(new HqlParameter(name, "", false));
        }
        return new CustomDaoHqlInfo(
                hql,
                forwarded.isLiteral,
                CustomDaoHqlLocator.entityNameOf(hql),
                parameters,
                forwarded.target,
                ParamSource.NONE,
                DaoQueryKind.HQL);
    }

    /** 锚点归一：hover/click 分发来的元素可能是方法名 identifier、引用表达式或调用表达式本身。 */
    static @Nullable PsiMethodCallExpression callOf(@NotNull PsiElement anchor) {
        if (anchor instanceof PsiMethodCallExpression call) return call;
        if (anchor instanceof PsiIdentifier) {
            if (anchor.getParent() instanceof PsiReferenceExpression ref) {
                if (ref.getParent() instanceof PsiMethodCallExpression call
                        && call.getMethodExpression() == ref
                        && ref.getReferenceNameElement() == anchor) {
                    return call;
                }
            }
        }
        return PsiTreeUtil.getParentOfType(anchor, PsiMethodCallExpression.class, false);
    }

    /**
     * <b>元素门</b>（D327）：{@code elements} 里的一枚 leaf → 它自己认领的那个调用表达式；不是候选返回 null
     * （<b>零 resolve、零子树遍历、零字符串求值</b>）。
     *
     * <p>形态照 {@link IbatisCallSiteTargets#candidateCall} 的前三道判据，三条都是 O(1) 语法级：</p>
     * <ol>
     * <li>叶子必须是 {@link PsiIdentifier}，且是某个 {@link PsiReferenceExpression} 的 {@code referenceNameElement}
     *     —— 排除限定符里的同名标识符（{@code a.b()} 里的 {@code a}）、变量名、类名、实参里的同名引用；</li>
     * <li>该引用表达式<b>就是</b>某个 {@link PsiMethodCallExpression} 的 {@code methodExpression}
     *     —— 排除实参 / 限定符位置的子表达式（它们同样挂在 {@code PsiReferenceExpression} 下）；</li>
     * <li>返回值与 {@link #createMarker} 的锚点判据（{@code call.methodExpression.referenceNameElement}）
     *     <b>逐字对齐</b>：门放行的 leaf ⇔ createMarker 能挂的 leaf。两处必须同源，否则会出现
     *     「门吃掉合法 leaf ⇒ 图标变少」的新缺陷（计划 R-1，{@code candidateCall完备性} 用例钉住）。</li>
     * </ol>
     *
     * <p><b>不做</b>「实参里有字符串形态」这一道：它需要读实参表与求值，属于重判定的第一道门，
     * 留在 {@link #resolveForwardedHql} ①（那条缝同时要记 {@code candidateCalls} 成本读数）。
     * <b>不做</b> qualifier / 方法名白名单那两道（iBatis 通道的语义约束，与本通道无关）：
     * 用户形态 {@code oneOrThrow(...)} 正是<b>裸调用</b>，加了限定符要求就会漏标。</p>
     */
    static @Nullable PsiMethodCallExpression candidateCall(@NotNull PsiElement element) {
        if (!(element instanceof PsiIdentifier identifier)) return null;
        if (!(identifier.getParent() instanceof PsiReferenceExpression ref)) return null;
        // 限定符里的同名标识符也挂在 PsiReferenceExpression 下，但不是 referenceNameElement
        if (ref.getReferenceNameElement() != identifier) return null;
        if (!(ref.getParent() instanceof PsiMethodCallExpression call)) return null;
        // 必须是被调方法的那个引用表达式，不是实参/限定符位置的子表达式
        if (call.getMethodExpression() != ref) return null;
        return call;
    }

    /** 该调用所属工程的形参下标缓存。 */
    private static @NotNull HqlForwardedParamIndex indexOf(@NotNull PsiMethodCallExpression call) {
        return call.getProject().getService(HqlForwardedParamIndex.class);
    }

    /**
     * 认领链 ②~⑤（{@link #createMarker} 与 {@link #previewInfoFor} 共用，避免两条路径形态漂移）。
     *
     * @return 调用处求得的 HQL 文本 + 是否纯字面量 + 被调方法；任一条件不成立返回 null
     */
    private static @Nullable ForwardedHql resolveForwardedHql(
            @NotNull PsiMethodCallExpression call, @NotNull HqlForwardedParamIndex index) {
        // ① 零 resolve 预筛：实参里至少一个字符串形态
        if (!PreviewReceiverResolver.hasStringLikeArg(call)) return null;
        candidateCalls.incrementAndGet(); // 成本取证缝：预筛放行数
        // ①.5（收口成本券）：**先在调用处把实参求成 HQL 文本**，一个都求不出就直接退出——
        // 把成本主项 `resolveMethod()` 从「预筛放行数」压到「实参真能求成 HQL 的调用数」。
        // 行为等价：原路径在 ⑤ 对同一批实参做同一份求值，求不出 HQL 时必然返回 null；
        // 这里只是把这次求值提前，跳过注定为空的 resolve + callee 体扫描。
        // 注意：`resolveCalls` 缝因此记的是「真正需要 resolve 的候选数」，正是要盯的成本项。
        com.intellij.psi.PsiExpression[] args = call.getArgumentList().getExpressions();
        List<CustomDaoHqlLocator.HqlStringResult> argTexts = new ArrayList<>(args.length);
        boolean hasHqlArg = false;
        for (com.intellij.psi.PsiExpression arg : args) {
            CustomDaoHqlLocator.HqlStringResult result = CustomDaoHqlLocator.extractHqlTextForPreview(arg);
            argTexts.add(result);
            if (CustomDaoHqlLocator.hqlContentMatches(result.getHql())) hasHqlArg = true;
        }
        if (!hasHqlArg) return null;
        // ② 被调方法（每个候选 1 次 resolve，慢趟允许）；解析不到＝jar/动态代理形态 → 不认领
        resolveCalls.incrementAndGet(); // 成本取证缝：resolve 次数
        PsiMethod target = call.resolveMethod();
        if (target == null) return null;
        // ③④ 被调方法体内「形参透传给 DAO HQL 调用」的形参下标（正结果缓存）
        List<Integer> paramIndices = index.paramIndicesOf(target, () -> collectForwardedParamIndices(target));
        if (paramIndices.isEmpty()) return null;
        // ⑤ 形参下标 → 已求好的实参文本 → HQL 内容判定
        for (Integer paramIndex : paramIndices) {
            if (paramIndex == null || paramIndex < 0 || paramIndex >= argTexts.size()) continue;
            CustomDaoHqlLocator.HqlStringResult result = argTexts.get(paramIndex);
            if (result.getHql() == null) continue;
            if (!CustomDaoHqlLocator.hqlContentMatches(result.getHql())) continue;
            return new ForwardedHql(result.getHql(), result.isLiteral(), target);
        }
        return null;
    }

    /**
     * 被调方法体里「第几个形参被透传给了 DAO HQL 调用的首参」。
     *
     * <p>只跟一层（计划 D4：不递归）；空结果＝该被调方法不承载透传（{@link HqlForwardedParamIndex} 不缓存它）。</p>
     */
    private static @NotNull List<Integer> collectForwardedParamIndices(@NotNull PsiMethod target) {
        // 无源码体（接口 / 抽象 / jar 内）→ 本通道不认领
        com.intellij.psi.PsiCodeBlock body = target.getBody();
        if (body == null) return List.of();
        if (body.getTextLength() > MAX_BODY_TEXT_LENGTH) return List.of();
        calleeBodyScans.incrementAndGet(); // 成本取证缝：真正扫体次数（缓存命中不进本函数）
        PsiParameter[] params = target.getParameterList().getParameters();
        if (params.length == 0) return List.of();
        Set<Integer> indices = new LinkedHashSet<>();
        for (PsiMethodCallExpression inner : PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression.class)) {
            // 家族分派：JDBC 模板 / JPA Session 家族的调用归各自 provider，本通道不跟
            PreviewReceiverResolver.Family family = PreviewReceiverResolver.classify(inner);
            if (family == PreviewReceiverResolver.Family.JDBC_TEMPLATE
                    || family == PreviewReceiverResolver.Family.JPA_SESSION) {
                continue;
            }
            String methodName = inner.getMethodExpression().getReferenceName();
            if (methodName == null) continue;
            // 名字启发（与 CustomDaoHqlLocator 同一事实源）；**不跑内容正则**——该调用的 HQL 是形参
            if (!CustomDaoHqlLocator.nameHeuristicMatches(methodName, qualifierNameOf(inner))) continue;
            // 首参必须是本方法的形参（局部变量 / 字面量 / 别的调用都不算「透传」）
            com.intellij.psi.PsiExpression[] innerArgs = inner.getArgumentList().getExpressions();
            if (innerArgs.length == 0 || !(innerArgs[0] instanceof PsiReferenceExpression firstArg)) continue;
            PsiElement resolved;
            try {
                resolved = firstArg.resolve();
            } catch (Throwable t) { // Kotlin runCatching { firstArg.resolve() }.getOrNull() 语义
                resolved = null;
            }
            if (!(resolved instanceof PsiParameter)) continue;
            for (int i = 0; i < params.length; i++) {
                if (params[i] == resolved) {
                    indices.add(i);
                    break;
                }
            }
        }
        return new ArrayList<>(indices);
    }

    /** qualifier 名取法照 {@link CustomDaoHqlGutterLineMarkerProvider} 的文本预筛（变量名 / 链式方法名）。 */
    private static @Nullable String qualifierNameOf(@NotNull PsiMethodCallExpression call) {
        com.intellij.psi.PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier instanceof PsiReferenceExpression ref) return ref.getReferenceName();
        if (qualifier instanceof PsiMethodCallExpression methodCall) {
            return methodCall.getMethodExpression().getReferenceName();
        }
        return null;
    }

    /** 认领链产物：调用处求得的 HQL 文本 + 是否纯字面量 + 被调方法（Kotlin private data class → 嵌套 record）。 */
    private record ForwardedHql(@NotNull String hql, boolean isLiteral, @NotNull PsiMethod target) {
    }
}
