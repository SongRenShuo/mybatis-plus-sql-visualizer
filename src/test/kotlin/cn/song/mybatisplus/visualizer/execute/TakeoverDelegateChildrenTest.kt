package cn.song.mybatisplus.visualizer.execute

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-RegressDsActions：接管组「委托原生组子项」分支的回归钉。
 *
 * 2026.12.24 把 `delegateChildren` 从直调 `ActionGroup.getChildren(AnActionEvent)`（override-only）
 * 改成「自覆写 → 反射转发；未覆写且是 `DefaultActionGroup` → 平台合规重载
 * `getChildren(ActionManager)`」。新分支若判错（`as? DefaultActionGroup` 落空、或重载取不到子项），
 * 非 exec 文件下控制台数据源下拉会整体空掉且不报错——本用例钉住这条不变量。
 */
class TakeoverDelegateChildrenTest : BasePlatformTestCase() {

    private class NamedAction(text: String) : AnAction(text) {
        override fun actionPerformed(e: AnActionEvent) {}
    }

    private fun emptyEvent(): AnActionEvent =
        AnActionEvent.createFromDataContext("test", Presentation(), DataContext { _ -> null })

    /** 原生 `DefaultActionGroup`（不覆写 getChildren）→ 走 `getChildren(ActionManager)` 合规重载。 */
    fun test未覆写getChildren的原生组走合规重载仍返回子项() {
        val original = DefaultActionGroup()
        original.add(NamedAction("plain-child"))
        val children = ChooseDataSourceTakeover.ChooseDataSourceTakeoverGroup(original).getChildren(emptyEvent())
        assertEquals("未覆写 getChildren 的 DefaultActionGroup 必须仍委托出子项", 1, children.size)
        assertEquals("plain-child", children.single().templateText)
    }

    /** 覆写了 `getChildren(AnActionEvent)` 的子类 → 必须仍走那条覆写（不得被合规重载顶掉）。 */
    fun test覆写了getChildren的子类仍走自身覆写() {
        var calls = 0
        val original = object : DefaultActionGroup() {
            override fun getChildren(e: AnActionEvent?): Array<AnAction> {
                calls++
                return arrayOf(NamedAction("overridden-child"))
            }
        }
        val children = ChooseDataSourceTakeover.ChooseDataSourceTakeoverGroup(original).getChildren(emptyEvent())
        assertEquals("覆写分支必须被走到", 1, calls)
        assertEquals("overridden-child", children.single().templateText)
    }

    /** 原生动作不是组（无子项可委托）→ 空数组，不得抛。 */
    fun test非ActionGroup原生动作委托为空数组() {
        val children = ChooseDataSourceTakeover.ChooseDataSourceTakeoverGroup(NamedAction("not-a-group")).getChildren(emptyEvent())
        assertEquals("非组动作无可委托子项", 0, children.size)
    }
}
