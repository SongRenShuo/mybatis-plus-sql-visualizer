// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/MapperCallSiteToXmlLineMarkerProvider.kt
// （class → Java；companion object → static 成员；internal → package-private；Triple → kotlin.Triple；
//   Kotlin 函数类型测试缝 → kotlin.jvm.functions.Function1）
package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.ui.icons.MpvsIcons;
import cn.song.mybatisplus.visualizer.ui.nav.MapperNavigationTargets;
import cn.song.mybatisplus.visualizer.util.FatalErrors;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.util.ReadActionCompatKt;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProvider;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.xml.XmlTag;
import kotlin.Triple;
import kotlin.jvm.functions.Function1;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;

/**
 * FR-0063：<b>调用处（上一层）跳转图标</b>——Service 类里对 Mapper 接口方法的调用行，点击一步跳到
 * 对应 mapper XML 语句（落点 = 语句 {@code id} 的文本 token，与 Ctrl+B 同口径）。
 *
 * <p>用户反馈（FR-0063）：光标在 Service 里 {@code userMapper.selectById()} 上按 Ctrl+Alt+B
 * （Navigate → Implementation(s)）找不到实现、停在 Java 接口；用户拍板「参考设置中的在调用处也显示
 * 预览图标（上一层），新增一个默认关闭的设置：在调用处也显示跳转图标（上一层）」。</p>
 *
 * <h2>判据（复用单一事实源，不另写一套解析）</h2>
 *
 * <p>锚 = 调用表达式方法名的叶子 identifier（{@code PsiMethodCallExpression.methodExpression.referenceNameElement}）；
 * 解析 {@code resolveMethod()} → 被调方法所属类是接口 → {@link MapperNavigationTargets#statementTagsFor}
 * 非空（含 {@code databaseId} 多方言变体、dumb 态返回空、非接口返回空）→ 产出图标。点击时重做同一解析，
 * 取 {@link MapperNavigationTargets#statementAnchor} 落点并 {@code OpenFileDescriptor} 跳转。</p>
 *
 * <h2>门控（四道全开 + 竞品不让位，同 iBatis 族）</h2>
 *
 * <ol>
 * <li><b>{@code callSiteNavIconEnabled} 必须显式读到 {@code true}</b>（默认<b>关</b>是用户明确定的硬要求；
 * state 不可读时不得产出，与 {@link IbatisCallSitePreviewLineMarkerProvider} 同款）；</li>
 * <li>总闸 {@code showGutterIcon}；</li>
 * <li>分组 {@code GutterGroups.enabledFor(getClass(), state)}（登记在 {@code mapperXml} 组，不新增组）；</li>
 * <li>{@code DumbService.isDumb(project)} 整趟零产出（resolve 不可靠）。</li>
 * </ol>
 *
 * <h2>竞品不让位（同 iBatis 族，T-CallSiteNavYieldExempt）</h2>
 *
 * <p>不读 {@code mapperNavYieldToCodeHelper}、不走 {@link MyBatisCompetitorGate}。依据：竞品
 * MyBatisCodeHelperPro 的 line marker 只有 XML 语句行与 Mapper 接口方法行两枚，<b>在 Service 调用行
 * 不画任何图标</b>——调用行不存在图标冲突，共用让位门只会把竞品根本不画的图标白白藏掉（用户 IDE 里装着
 * CodeHelperPro、让位开关默认勾选时，等于整个功能不存在）。设置页 tip 的让位范围本就写「Mapper XML
 * 语句行与 Mapper 接口方法行」，与这里一致。</p>
 *
 * <h2>只用慢趟</h2>
 *
 * <p>判定链要 {@code resolveMethod()} + 索引查询，不可能放进逐 leaf 的 {@code getLineMarkerInfo} 热路径；
 * 故 {@code getLineMarkerInfo} 只有一行 {@code = null}，全部工作在 {@link #collectSlowLineMarkers}（慢趟）。</p>
 *
 * <h2>与调用行既有预览图标的锚点互斥</h2>
 *
 * <p>同锚点（方法名 leaf）的其它 provider 都要求「被调方法有方法体」（iBatis 调用处预览
 * {@link IbatisCallSitePreviewLineMarkerProvider} / HQL 透传
 * {@link HqlForwardedCallSiteGutterLineMarkerProvider}），而 Mapper 接口方法恒无方法体（JDK 动态代理），
 * 两条判据天然互斥、不会在同一行叠双图标。</p>
 *
 * <p>注册见 {@code plugin.xml} 的 {@code <codeInsight.lineMarkerProvider language="JAVA" .../>}（紧跟
 * {@code MapperJavaToXmlLineMarkerProvider} 之后），不声明任何私有 keyboard-shortcut / mouse-shortcut。</p>
 */
public class MapperCallSiteToXmlLineMarkerProvider implements LineMarkerProvider {

    /** 快路径恒 null（性能红线）：全部判定在慢趟（见类注释「只用慢趟」）。 */
    @Override
    public @Nullable LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element) {
        return null;
    }

    @Override
    public void collectSlowLineMarkers(@NotNull List<? extends PsiElement> elements,
                                       @NotNull Collection<? super LineMarkerInfo<?>> result) {
        if (elements.isEmpty()) return;
        PluginSettings.State gutterState;
        try {
            gutterState = PluginSettings.getInstance().getState();
        } catch (Throwable t) { // Kotlin runCatching.getOrNull() 语义
            gutterState = null;
        }
        // 新开关默认关：必须**显式读到 true**（state 不可读时不得产出——默认关是硬要求）
        if (gutterState == null || !gutterState.getCallSiteNavIconEnabled()) return;
        if (!gutterState.getShowGutterIcon()) return;
        if (!GutterGroups.enabledFor(getClass(), gutterState)) return;
        Project project = elements.get(0).getProject();
        if (isDumbProvider.invoke(project)) return;
        // 竞品不让位（T-CallSiteNavYieldExempt）：竞品在调用行不画图标，共用让位门只会把图标白白藏掉
        for (PsiElement element : elements) {
            LineMarkerInfo<?> marker = createMarker(element);
            if (marker != null) result.add(marker);
        }
    }

    /** 一个叶子元素 → 至多一枚调用处跳转图标（不是 Mapper 接口方法调用即 null）。 */
    private @Nullable LineMarkerInfo<?> createMarker(@NotNull PsiElement element) {
        if (!(element instanceof PsiIdentifier anchor)) return null;
        PsiMethodCallExpression call = callOf(anchor);
        if (call == null) return null;
        PsiMethod method = resolveCallee(call);
        if (method == null) return null;
        PsiClass owner = method.getContainingClass();
        if (owner == null) return null;
        if (!owner.isInterface()) return null;
        List<XmlTag> tags;
        try {
            tags = MapperNavigationTargets.statementTagsFor(method);
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e;
            tags = null;
        }
        if (tags == null || tags.isEmpty()) return null;
        return new LineMarkerInfo<PsiElement>(
                anchor,
                anchor.getTextRange(),
                MpvsIcons.MapperMethod,
                elt -> MpSqlVisualizerBundle.message("gutter.mapperMethod.tooltip"),
                (mouseEvent, elt) -> navigateToStatement(elt),
                GutterIconRenderer.Alignment.CENTER,
                () -> MpSqlVisualizerBundle.message("gutter.mapperMethod.accessible.name")
        );
    }

    /** 调用名叶子 → 所属方法调用表达式（O(1) 结构判定，不 resolve）。 */
    private static @Nullable PsiMethodCallExpression callOf(@NotNull PsiElement anchor) {
        if (!(anchor.getParent() instanceof PsiReferenceExpression ref)) return null;
        if (ref.getReferenceNameElement() != anchor) return null;
        if (!(ref.getParent() instanceof PsiMethodCallExpression call)) return null;
        return call.getMethodExpression() == ref ? call : null;
    }

    /** 解析被调方法；异常安静回落 null（不吞取消/致命错误）。 */
    private static @Nullable PsiMethod resolveCallee(@NotNull PsiMethodCallExpression call) {
        try {
            return call.resolveMethod();
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e;
            return null;
        }
    }

    /** 点击 → 重做解析 → 跳到对应 XML 语句 {@code id} 文本（与 Ctrl+B 落点同口径）。 */
    private void navigateToStatement(@NotNull PsiElement elt) {
        PsiMethodCallExpression call = callOf(elt);
        if (call == null) return;
        Project project = elt.getProject();
        Triple<VirtualFile, Integer, Integer> target;
        try {
            target = ReadActionCompatKt.<Triple<VirtualFile, Integer, Integer>, RuntimeException>computeReadAction(() -> {
                PsiMethod method = resolveCallee(call);
                if (method == null) return null;
                List<XmlTag> tags = MapperNavigationTargets.statementTagsFor(method);
                XmlTag tag = tags.isEmpty() ? null : tags.get(0);
                if (tag == null) return null;
                PsiElement anchor = MapperNavigationTargets.statementAnchor(tag);
                PsiFile file = anchor.getContainingFile();
                if (file == null) return null;
                VirtualFile virtualFile = file.getVirtualFile();
                if (virtualFile == null || !virtualFile.isValid()) return null;
                Document document = PsiDocumentManager.getInstance(project).getDocument(file);
                if (document == null) return new Triple<>(virtualFile, 0, 0);
                // coerceIn(0, document.textLength)：PSI 偏移与文档长度可能瞬时不同步，钳到合法区间
                int offset = Math.min(Math.max(anchor.getTextRange().getStartOffset(), 0), document.getTextLength());
                int line = document.getLineNumber(offset);
                return new Triple<>(virtualFile, line, offset - document.getLineStartOffset(line));
            });
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e;
            target = null;
        }
        if (target == null) return;
        new OpenFileDescriptor(project, target.getFirst(), target.getSecond(), target.getThird()).navigate(true);
    }

    /** 测试缝：dumb 判定（生产＝{@code DumbService.isDumb}），与 {@code MapperXmlToJavaLineMarkerProvider} 同形态。 */
    static volatile Function1<Project, Boolean> isDumbProvider = project -> {
        try {
            return DumbService.isDumb(project);
        } catch (Throwable t) {
            return false;
        }
    };
}
