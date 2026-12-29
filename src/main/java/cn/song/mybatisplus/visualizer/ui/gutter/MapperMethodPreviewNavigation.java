// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/MapperMethodPreviewLineMarkerProvider.kt
// （同文件顶层 `internal object MapperMethodPreviewNavigation` → Java 顶层类，object → 全静态形态）
package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.psi.PsiSnapshot;
import cn.song.mybatisplus.visualizer.util.FatalErrors;
import cn.song.mybatisplus.visualizer.util.ReadActionCompatKt;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.xml.XmlTag;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 方法行 / 调用处预览图标的<b>共享点击链路</b>（T-FR0063CallSitePreview 提取）：
 * EDT 只做锚点快照与来源行号；候选解析（含索引）放后台 ReadAction，读取前用 {@code PsiSnapshot}
 * 校验（T-PCP-02 跨线程 PSI 纪律）；EDT 调 {@link XmlSqlGutterLineMarkerProvider#previewStatementTags}
 * 分发 0/1/多候选（多 {@code databaseId} 变体弹 {@code SqlSelectionDialog}），0 候选走同一条「未找到」提示。
 *
 * <p>两个 provider 共用本对象即保证「点击产物逐字节同源」；测试可换 {@link #dispatchOverrideForTest}
 * 截获分发入参（headless 不 show 模态框）。</p>
 *
 * <p>（Kotlin {@code internal object} 翻译：成员全静态——无实例状态，且既有 Kotlin 测试以
 * {@code MapperMethodPreviewNavigation.navigate(...)} / {@code .dispatchOverrideForTest = …}
 * 对象成员形态调用，静态承载可互操作。）</p>
 */
public final class MapperMethodPreviewNavigation {

    /** 测试缝：截获 {@code previewStatementTags} 入参；返回 true＝已处理，false/null＝走生产分发。 */
    public static volatile Function3<Project, List<XmlTag>, String, Boolean> dispatchOverrideForTest = null;

    private MapperMethodPreviewNavigation() {
    }

    public static void navigate(@NotNull Project project,
                                @Nullable PsiElement snapshotTarget,
                                @Nullable String sourceLocation,
                                @NotNull Function0<List<XmlTag>> resolveTags) {
        PsiSnapshot snapshot = snapshotTarget == null
                ? null
                : ReadActionCompatKt.<PsiSnapshot, RuntimeException>computeReadAction(
                        () -> PsiSnapshot.capture(snapshotTarget));
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            // 候选解析（含索引）只在后台 ReadAction；异常按空表降级（等同于「未找到」），
            // fatal（VME/LinkageError/ThreadDeath）透传，不制造吞异常点。
            List<XmlTag> tags;
            try {
                tags = ReadActionCompatKt.<List<XmlTag>, RuntimeException>computeReadAction(() -> {
                    if (snapshot != null && snapshot.validate() instanceof PsiSnapshot.Validity.Invalid) {
                        return List.of();
                    }
                    return resolveTags.invoke();
                });
            } catch (Throwable t) {
                if (FatalErrors.isFatal(t)) throw (Error) t;
                tags = List.of();
            }
            List<XmlTag> finalTags = tags;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (project.isDisposed()) return;
                Function3<Project, List<XmlTag>, String, Boolean> override = dispatchOverrideForTest;
                Boolean overrideResult = override != null ? override.invoke(project, finalTags, sourceLocation) : null;
                boolean handled = overrideResult != null
                        ? overrideResult
                        : XmlSqlGutterLineMarkerProvider.previewStatementTags(project, finalTags, sourceLocation);
                if (!handled) {
                    // 0 候选 → 保持现状：解析闭包返回 null，走同一条「未找到」提示。
                    XmlSqlGutterLineMarkerProvider.previewStatementTag(project, sourceLocation, () -> null);
                }
            });
        });
    }
}
