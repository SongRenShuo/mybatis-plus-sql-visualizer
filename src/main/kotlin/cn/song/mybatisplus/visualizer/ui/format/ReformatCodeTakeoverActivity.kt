package cn.song.mybatisplus.visualizer.ui.format

import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile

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

            /** 文件级 O(1) 判定：mapper XML / Java 源码才值得打标（不读索引、不 resolve）。 */
            private fun isCandidate(editor: com.intellij.openapi.editor.Editor): Boolean {
                val file: PsiFile = PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: return false
                return ReformatCodeTakeover.isCandidateFile(file.name)
            }
        }
        com.intellij.openapi.editor.EditorFactory.getInstance().addEditorFactoryListener(listener, project)
    }
}
