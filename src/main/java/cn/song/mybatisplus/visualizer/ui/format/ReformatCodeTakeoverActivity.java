// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/ReformatCodeTakeoverActivity.kt 移植
// （Kotlin `suspend fun execute` → ProjectActivity.execute(Project, Continuation) 返回 Unit.INSTANCE；
//  execute 内的局部函数 isCandidate → private static 方法（project 由参数带入，等价闭包捕获）；
//  `ReadAction.compute` → 仓内唯一阻塞读动作入口 ReadActionCompatKt.computeReadAction，
//  243 逐字同一段字节码，且避免 262+ 的 deprecated usage 计数）
package cn.song.mybatisplus.visualizer.ui.format;

import cn.song.mybatisplus.visualizer.util.ReadActionCompatKt;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.EditorFactoryEvent;
import com.intellij.openapi.editor.event.EditorFactoryListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.openapi.util.ThrowableComputable;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import org.jetbrains.annotations.NotNull;

/**
 * ReformatCode 条件接线的项目启动挂载（FR-0068 第二笔）。
 *
 * <p>项目打开后注册 {@link EditorFactoryListener}：对<b>候选文件</b>（mapper XML / Java 源码，
 * {@link ReformatCodeTakeover#isCandidateFile} O(1) 判定）的编辑器打标（{@link ReformatCodeTakeover#install}），
 * 编辑器关闭时摘标（{@link ReformatCodeTakeover#uninstall}）——最后一个打标编辑器关闭时全局动作换回。</p>
 *
 * <p>打标是<b>文件级</b>的（只决定「本编辑器的 Ctrl+Alt+L 参与插件裁决」）；真正的启用判定在
 * {@code FormatSourceSqlAction.update}（光标级 O(1) PSI 锚点）——未命中 SQL 区域时逐字节委托平台
 * 原动作，非 SQL 区域零行为变化（调研报告 §0/§6）。</p>
 *
 * <p>注意：{@code editorFactory.event.multicaster} 的监听<b>不随 project 生命周期注销</b>（应用级），
 * 因此判定里带 project 存活检查；多项目打开共用一个监听、按编辑器 userData 幂等打标。</p>
 */
public class ReformatCodeTakeoverActivity implements ProjectActivity {

    @Override
    public Object execute(Project project, Continuation<? super Unit> continuation) {
        doExecute(project);
        return Unit.INSTANCE;
    }

    private void doExecute(Project project) {
        EditorFactoryListener listener = new EditorFactoryListener() {
            @Override
            public void editorCreated(@NotNull EditorFactoryEvent event) {
                Editor editor = event.getEditor();
                if (editor.getProject() != project) return;
                if (!isCandidate(project, editor)) return;
                ReformatCodeTakeover.install(editor);
            }

            @Override
            public void editorReleased(@NotNull EditorFactoryEvent event) {
                if (ReformatCodeTakeover.isMarked(event.getEditor())) {
                    ReformatCodeTakeover.uninstall(event.getEditor());
                }
            }
        };
        EditorFactory factory = EditorFactory.getInstance();
        factory.addEditorFactoryListener(listener, project);
        markExistingEditors(project);
    }

    /** 文件级 O(1) 判定：mapper XML / Java 源码才值得打标（不读索引、不 resolve）。 */
    private static boolean isCandidate(Project project, Editor editor) {
        String name = ReadActionCompatKt.computeReadAction((ThrowableComputable<String, RuntimeException>) () -> {
            PsiFile psiFile = PsiDocumentManager.getInstance(project).getPsiFile(editor.getDocument());
            return psiFile == null ? null : psiFile.getName();
        });
        if (name == null) return false;
        return ReformatCodeTakeover.isCandidateFile(name);
    }

    /**
     * 给<b>已存在</b>的编辑器补标：会话恢复的页签在 {@code postStartupActivity} <b>之前</b>就已创建，
     * {@code EditorFactoryListener} 只覆盖「之后新建」的——不补这一步，重启后被恢复出来的编辑器
     * 永远不打标、全局 {@code ReformatCode} 也从未换入（243 真机实测：重启后 Ctrl+Alt+L 走原生
     * Reformat，只有新开的页签才吃接管）。
     *
     * @return 本次新打标的编辑器数（测试/排障读数）
     */
    public static int markExistingEditors(@NotNull Project project) {
        int marked = 0;
        for (Editor editor : EditorFactory.getInstance().getAllEditors()) {
            if (editor.getProject() != project) continue;
            // PSI 读取必须在读动作内：`ProjectActivity.execute` 跑在协程工作线程上，
            // 裸读 `PsiDocumentManager.getPsiFile` 会抛 ThreadingAssertions（243 真机实测：
            // 启动即 SEVERE、补标循环当场中断、接管件依然没换入）
            String name = ReadActionCompatKt.computeReadAction((ThrowableComputable<String, RuntimeException>) () -> {
                PsiFile psiFile = PsiDocumentManager.getInstance(project).getPsiFile(editor.getDocument());
                return psiFile == null ? null : psiFile.getName();
            });
            if (name == null) continue;
            if (!ReformatCodeTakeover.isCandidateFile(name)) continue;
            if (ReformatCodeTakeover.isMarked(editor)) continue;
            ReformatCodeTakeover.install(editor);
            marked++;
        }
        return marked;
    }
}
