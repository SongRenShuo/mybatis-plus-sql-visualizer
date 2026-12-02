package cn.song.mybatisplus.visualizer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.event.MouseEvent
import javax.swing.JLabel
import javax.swing.SwingUtilities

/**
 * 弹层点击链：摘要单击开弹层（[StackFrameHoverClickTest.test单击摘要立即打开_无栈和右键不触发]）与
 * T-StackFrameJumpAnchor S3 的逐帧跳转落点（`navigateOpener` 测试缝）。
 *
 * 落点断言的判据只有一条：**无行号帧与库类帧都不得产出带行号的跳转**——旧实现把无行号帧送到
 * offset 0（文件第一行）、把库类帧的字节码行号送进反编译视图（夹到末行/落到无关代码）。
 */
class StackFrameHoverClickTest {

    @Test
    fun test单击摘要立即打开_无栈和右键不触发() {
        var opened = 0
        val label = JLabel("调用栈: a.A#run:1")
        val hover = StackFrameHover(null, popupOpener = { opened++ })
        onEdt {
            try {
                hover.attach(label)
                val listener = label.mouseListeners.last()
                listener.mouseClicked(click(label, MouseEvent.BUTTON1))
                assertEquals(0, opened)

                hover.updateDigest("a.A#run:1")
                listener.mouseClicked(click(label, MouseEvent.BUTTON3))
                assertEquals(0, opened)
                listener.mouseClicked(click(label, MouseEvent.BUTTON1))
                assertEquals(1, opened)
            } finally {
                hover.dispose()
            }
        }
    }

    @Test
    fun test库类帧不喂行号_落方法声明() {
        // 用户报障帧：SqlSessionTemplate#selectOne:160（jar 内 .class，无源码文档）
        val plan = jump(StackFrameEntry("org.mybatis.spring.SqlSessionTemplate", "selectOne", 160), libraryTarget())
        assertEquals(FrameAnchor.AtMethod(JumpReason.METHOD_START), plan?.anchor)
        assertEquals(FrameJumpPlan.NO_LINE, plan?.line0)
    }

    @Test
    fun test库类帧越界行号不被夹到末行() {
        // 用户报障帧：SqlSessionTemplate$SqlSessionInterceptor#invoke:425（旧实现 OpenFileDescriptor 夹到末行）
        val plan = jump(
            StackFrameEntry("org.mybatis.spring.SqlSessionTemplate\$SqlSessionInterceptor", "invoke", 425),
            libraryTarget(),
        )
        assertEquals(FrameAnchor.AtMethod(JumpReason.METHOD_START), plan?.anchor)
        assertEquals(FrameJumpPlan.NO_LINE, plan?.line0)
    }

    @Test
    fun test无行号代理帧不落文件第一行() {
        // 代理帧：UserMapper#selectById，摘要里没有行号段（line = 0），继承方法在 BaseMapper
        val plan = jump(
            StackFrameEntry("cn.song.mybatisplusdemo.mapper.UserMapper", "selectById", 0),
            sourceTarget(methodRange = 3..9),
        )
        assertEquals(FrameAnchor.AtMethod(JumpReason.METHOD_START), plan?.anchor)
        assertEquals(FrameJumpPlan.NO_LINE, plan?.line0)
    }

    @Test
    fun test项目帧仍按行精确落点() {
        val plan = jump(
            StackFrameEntry("cn.song.mybatisplusdemo.task.SchedulerDemoTask", "pollUser", 40),
            sourceTarget(methodRange = 35..60),
        )
        assertEquals(FrameAnchor.AtLine(39, JumpReason.PRECISE), plan?.anchor)
        assertEquals(39, plan?.line0)
    }

    @Test
    fun test解析不到_给轻通知且不产出跳转() {
        var notified: String? = null
        var opened = 0
        val hover = StackFrameHover(null, null) { opened++ }
        hover.frameTargetResolver = { unresolvedTarget() }
        jumpNotFoundNoticeForTest = { notified = it }
        try {
            onEdt { hover.navigateTo(StackFrameEntry("no.such.Clazz", "run", 12)) }
            assertEquals(0, opened)
            assertTrue("解析不到必须有可见反馈", notified?.isNotBlank() == true)
        } finally {
            jumpNotFoundNoticeForTest = null
            hover.dispose()
        }
    }

    @Test
    fun test解析不到_没有工程时静默不抛() {
        var opened = 0
        val hover = StackFrameHover(null, null) { opened++ }
        hover.frameTargetResolver = { unresolvedTarget() }
        try {
            onEdt { hover.navigateTo(StackFrameEntry("no.such.Clazz", "run", 0)) }
            assertEquals("解析不到不得产出跳转", 0, opened)
        } finally {
            hover.dispose()
        }
    }

    // ------------------------------------------------------------------
    // 夹具：用替身解析产物驱动生产决策链（headless 无 PSI/无索引）
    // ------------------------------------------------------------------

    /** 走与点击完全相同的决策链，返回被 `navigateOpener` 捕获的跳转计划。 */
    private fun jump(frame: StackFrameEntry, target: FrameJumpTarget): FrameJumpPlan? {
        var captured: FrameJumpPlan? = null
        val hover = StackFrameHover(null, null) { captured = it }
        hover.frameTargetResolver = { target }
        try {
            onEdt { hover.navigateTo(frame) }
        } finally {
            hover.dispose()
        }
        return captured
    }

    private fun sourceTarget(methodRange: IntRange?) = FrameJumpTarget(
        psiClass = null,
        psiMethod = null,
        virtualFile = null,
        hasSource = true,
        lineCount = 100,
        methodRange = methodRange,
        classLine = 1,
        label = "/src/SchedulerDemoTask.java",
    )

    private fun libraryTarget() = FrameJumpTarget(
        psiClass = null,
        psiMethod = null,
        virtualFile = null,
        hasSource = false,
        lineCount = 0,
        methodRange = UNKNOWN_METHOD_RANGE,
        classLine = CLASS_LINE_RESOLVED,
        label = "org.mybatis.spring.SqlSessionTemplate",
    )

    private fun unresolvedTarget() = FrameJumpTarget(
        psiClass = null,
        psiMethod = null,
        virtualFile = null,
        hasSource = false,
        lineCount = 0,
        methodRange = null,
        classLine = CLASS_LINE_UNRESOLVED,
        label = "no.such.Clazz",
    )

    private fun click(label: JLabel, button: Int): MouseEvent = MouseEvent(
        label, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
        20, 5, 1, button == MouseEvent.BUTTON3, button,
    )

    private fun onEdt(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action()
        else SwingUtilities.invokeAndWait(action)
    }
}
