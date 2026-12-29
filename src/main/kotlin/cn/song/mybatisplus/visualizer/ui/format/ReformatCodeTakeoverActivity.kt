package cn.song.mybatisplus.visualizer.ui.format

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.psi.PsiDocumentManager

/**
 * ReformatCode 条件接线的项目启动挂载（FR-0068 第二笔）。
 *
 * 项目打开后注册 [EditorFactoryListener]：对**候选文件**（mapper XML / Java 源码，
 * [ReformatCodeTakeover.isCandidateFile] O(1) 判定）的编辑器打标（[ReformatCodeTakeover.install]），
 * 编辑器关闭时摘标（[ReformatCodeTakeover.uninstall]）——最后一个打标编辑器关闭时全局动作换回。
 *
 * 打标是**文件级**的（只决定「本编辑器的 Ctrl+Alt+L 参与插件裁决」）；真正的启用判定在
 * [FormatSourceSqlAction.update]（光标级 O(1) PSI 锚点）——未命中 SQL 区域时逐字节委托平台
 * 原动作，非 SQL 区域零行为变化（调研报告 §0/§6）。
 *
 * 注意：`editorFactory.event.multicaster` 的监听**不随 project 生命周期注销**（应用级），
 * 因此判定里带 project 存活检查；多项目打开共用一个监听、按编辑器 userData 幂等打标。
 */
class ReformatCodeTakeoverActivity : ProjectActivity {

    override suspend fun execute(project: Project) {
        /** 文件级 O(1) 判定：mapper XML / Java 源码才值得打标（不读索引、不 resolve）。 */
        fun isCandidate(editor: Editor): Boolean {
            val name = ReadAction.compute<String?, RuntimeException> {
                PsiDocumentManager.getInstance(project).getPsiFile(editor.document)?.name
            } ?: return false
            return ReformatCodeTakeover.isCandidateFile(name)
        }

        val listener = object : EditorFactoryListener {
            override fun editorCreated(event: EditorFactoryEvent) {
                val editor = event.editor
                if (editor.project !== project) return
                if (!isCandidate(editor)) return
                ReformatCodeTakeover.install(editor)
            }

            override fun editorReleased(event: EditorFactoryEvent) {
                if (ReformatCodeTakeover.isMarked(event.editor)) {
                    ReformatCodeTakeover.uninstall(event.editor)
                }
            }
        }
        val factory = EditorFactory.getInstance()
        factory.addEditorFactoryListener(listener, project)
        markExistingEditors(project)
    }

    companion object {
        /**
         * 给**已存在**的编辑器补标：会话恢复的页签在 `postStartupActivity` **之前**就已创建，
         * `EditorFactoryListener` 只覆盖「之后新建」的——不补这一步，重启后被恢复出来的编辑器
         * 永远不打标、全局 `ReformatCode` 也从未换入（243 真机实测：重启后 Ctrl+Alt+L 走原生
         * Reformat，只有新开的页签才吃接管）。
         *
         * @return 本次新打标的编辑器数（测试/排障读数）
         */
        internal fun markExistingEditors(project: Project): Int {
            var marked = 0
            for (editor in EditorFactory.getInstance().allEditors) {
                if (editor.project !== project) continue
                // PSI 读取必须在读动作内：`ProjectActivity.execute` 跑在协程工作线程上，
                // 裸读 `PsiDocumentManager.getPsiFile` 会抛 ThreadingAssertions（243 真机实测：
                // 启动即 SEVERE、补标循环当场中断、接管件依然没换入）
                val name = ReadAction.compute<String?, RuntimeException> {
                    PsiDocumentManager.getInstance(project).getPsiFile(editor.document)?.name
                } ?: continue
                if (!ReformatCodeTakeover.isCandidateFile(name)) continue
                if (ReformatCodeTakeover.isMarked(editor)) continue
                ReformatCodeTakeover.install(editor)
                marked++
            }
            return marked
        }
    }
}
