package cn.song.mybatisplus.visualizer.ui.format

import cn.song.mybatisplus.visualizer.ui.ref.MybatisXmlTargets
import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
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
        /**
         * 文件级判定：mapper XML / Java 源码才值得打标（不读索引、不 resolve）。
         *
         * T-PerfSweep37 券04：**二次收窄**——[ReformatCodeTakeover.isCandidateFile] 的 `.xml` 是
         * 扩展名宽口径（pom.xml / AndroidManifest / spring 配置都命中），会导致任意 XML 编辑器
         * 都把全局 `ReformatCode` 换成本接管件。这里已在读动作内、单次读 PSI 根标签，
         * 用既有 O(1) 判定 [MybatisXmlTargets.isMapperFile] 收窄到真正的 mapper XML。
         * `.java` 不收窄：注解 SQL 可能写在任意 Java 文件里。
         *
         * T-VerifierDeprecation（2026-12-31）：读动作走 [computeReadAction] 而非裸
         * `ReadAction.compute`。后者在 262+ 标 `@Deprecated`（替代品 `computeBlocking` 243 不存在），
         * 裸用会让 Marketplace 把 262/263 判 `Warnings`（2026.12.30 版本实录：`2 usages of
         * deprecated API`）。封装转调 `Application.runReadAction`，与 243 的 `compute` 实现体逐字
         * 等价，三目标行为不变。
         */
        fun isCandidate(editor: Editor): Boolean {
            val file = computeReadAction<PsiFile?, RuntimeException> {
                PsiDocumentManager.getInstance(project).getPsiFile(editor.document)
            } ?: return false
            val name = file.name
            if (!ReformatCodeTakeover.isCandidateFile(name)) return false
            // .xml 追加 rootTag 名判定（`<mapper>` 才算）；.java 直接放行
            return name.endsWith(".java") || MybatisXmlTargets.isMapperFile(file)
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
                // T-PerfSweep37 券04：与 execute 内 isCandidate 同口径（扩展名预筛 + mapper XML rootTag 收窄），
                // 两处判定必须一致，否则「恢复的页签」与「新开的页签」打标范围会漂移。
                // T-VerifierDeprecation：读动作同走 computeReadAction（理由见 isCandidate 处注释）。
                val file = computeReadAction<PsiFile?, RuntimeException> {
                    PsiDocumentManager.getInstance(project).getPsiFile(editor.document)
                } ?: continue
                if (!ReformatCodeTakeover.isCandidateFile(file.name)) continue
                if (!file.name.endsWith(".java") && !MybatisXmlTargets.isMapperFile(file)) continue
                if (ReformatCodeTakeover.isMarked(editor)) continue
                ReformatCodeTakeover.install(editor)
                marked++
            }
            return marked
        }
    }
}
