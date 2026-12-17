package cn.song.mybatisplus.visualizer.ui;

import java.awt.event.MouseEvent;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 弹层点击链：摘要单击开弹层与 T-StackFrameJumpAnchor S3 的逐帧跳转落点（{@code navigateOpener} 测试缝）。
 *
 * <p>落点断言的判据只有一条：**无行号帧与库类帧都不得产出带行号的跳转**——旧实现把无行号帧送到
 * offset 0（文件第一行）、把库类帧的字节码行号送进反编译视图（夹到末行/落到无关代码）。</p>
 */
public class StackFrameHoverClickTest {

    @Test
    public void test单击摘要立即打开_无栈和右键不触发() throws Exception {
        AtomicInteger opened = new AtomicInteger();
        JLabel label = new JLabel("调用栈: a.A#run:1");
        StackFrameHover hover = new StackFrameHover(null, opened::incrementAndGet);
        onEdt(() -> {
            try {
                hover.attach(label);
                java.awt.event.MouseListener listener = label.getMouseListeners()[label.getMouseListeners().length - 1];
                listener.mouseClicked(click(label, MouseEvent.BUTTON1));
                assertEquals(0, opened.get());

                hover.updateDigest("a.A#run:1");
                listener.mouseClicked(click(label, MouseEvent.BUTTON3));
                assertEquals(0, opened.get());
                listener.mouseClicked(click(label, MouseEvent.BUTTON1));
                assertEquals(1, opened.get());
            } finally {
                hover.dispose();
            }
        });
    }

    @Test
    public void test库类帧不喂行号_落方法声明() {
        // 用户报障帧：SqlSessionTemplate#selectOne:160（jar 内 .class，无源码文档）
        FrameJumpAnchor.FrameJumpPlan plan = jump(
                new StackFrameEntry("org.mybatis.spring.SqlSessionTemplate", "selectOne", 160), libraryTarget());
        assertEquals(new FrameJumpAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), plan.anchor);
        assertEquals(FrameJumpAnchor.FrameJumpPlan.NO_LINE, plan.line0());
    }

    @Test
    public void test库类帧越界行号不被夹到末行() {
        // 用户报障帧：SqlSessionTemplate$SqlSessionInterceptor#invoke:425（旧实现 OpenFileDescriptor 夹到末行）
        FrameJumpAnchor.FrameJumpPlan plan = jump(
                new StackFrameEntry("org.mybatis.spring.SqlSessionTemplate$SqlSessionInterceptor", "invoke", 425),
                libraryTarget());
        assertEquals(new FrameJumpAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), plan.anchor);
        assertEquals(FrameJumpAnchor.FrameJumpPlan.NO_LINE, plan.line0());
    }

    @Test
    public void test无行号代理帧不落文件第一行() {
        // 代理帧：UserMapper#selectById，摘要里没有行号段（line = 0），继承方法在 BaseMapper
        FrameJumpAnchor.FrameJumpPlan plan = jump(
                new StackFrameEntry("cn.song.mybatisplusdemo.mapper.UserMapper", "selectById", 0),
                sourceTarget(List.of(3, 9)));
        assertEquals(new FrameJumpAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), plan.anchor);
        assertEquals(FrameJumpAnchor.FrameJumpPlan.NO_LINE, plan.line0());
    }

    @Test
    public void test项目帧仍按行精确落点() {
        FrameJumpAnchor.FrameJumpPlan plan = jump(
                new StackFrameEntry("cn.song.mybatisplusdemo.task.SchedulerDemoTask", "pollUser", 40),
                sourceTarget(List.of(35, 60)));
        assertEquals(new FrameJumpAnchor.AtLine(39, FrameJumpAnchor.JumpReason.PRECISE), plan.anchor);
        assertEquals(39, plan.line0());
    }

    @Test
    public void test解析不到_给轻通知且不产出跳转() throws Exception {
        AtomicReference<String> notified = new AtomicReference<>();
        AtomicInteger opened = new AtomicInteger();
        StackFrameHover hover = new StackFrameHover(null, null, p -> opened.incrementAndGet());
        hover.frameTargetResolver = f -> unresolvedTarget();
        FrameJumpAnchor.jumpNotFoundNoticeForTest = notified::set;
        try {
            onEdt(() -> hover.navigateTo(new StackFrameEntry("no.such.Clazz", "run", 12)));
            assertEquals(0, opened.get());
            assertTrue("解析不到必须有可见反馈", notified.get() != null && !notified.get().isBlank());
        } finally {
            FrameJumpAnchor.jumpNotFoundNoticeForTest = null;
            hover.dispose();
        }
    }

    @Test
    public void test解析不到_没有工程时静默不抛() throws Exception {
        AtomicInteger opened = new AtomicInteger();
        StackFrameHover hover = new StackFrameHover(null, null, p -> opened.incrementAndGet());
        hover.frameTargetResolver = f -> unresolvedTarget();
        try {
            onEdt(() -> hover.navigateTo(new StackFrameEntry("no.such.Clazz", "run", 0)));
            assertEquals("解析不到不得产出跳转", 0, opened.get());
        } finally {
            hover.dispose();
        }
    }

    // ------------------------------------------------------------------
    // 夹具：用替身解析产物驱动生产决策链（headless 无 PSI/无索引）
    // ------------------------------------------------------------------

    /** 走与点击完全相同的决策链，返回被 `navigateOpener` 捕获的跳转计划。 */
    private FrameJumpAnchor.FrameJumpPlan jump(StackFrameEntry frame, FrameJumpAnchor.FrameJumpTarget target) {
        AtomicReference<FrameJumpAnchor.FrameJumpPlan> captured = new AtomicReference<>();
        StackFrameHover hover = new StackFrameHover(null, null, captured::set);
        hover.frameTargetResolver = f -> target;
        try {
            try {
                onEdt(() -> {
                    try {
                        hover.navigateTo(frame);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        } finally {
            hover.dispose();
        }
        assertNotNull("决策链应产出跳转计划", captured.get());
        return captured.get();
    }

    private FrameJumpAnchor.FrameJumpTarget sourceTarget(List<Integer> methodRange) {
        return new FrameJumpAnchor.FrameJumpTarget(
                null, null, null, true, 100, methodRange, 1, null, "/src/SchedulerDemoTask.java");
    }

    private FrameJumpAnchor.FrameJumpTarget libraryTarget() {
        return new FrameJumpAnchor.FrameJumpTarget(
                null, null, null, false, 0, FrameJumpAnchor.UNKNOWN_METHOD_RANGE,
                FrameJumpAnchor.CLASS_LINE_RESOLVED, null, "org.mybatis.spring.SqlSessionTemplate");
    }

    private FrameJumpAnchor.FrameJumpTarget unresolvedTarget() {
        return new FrameJumpAnchor.FrameJumpTarget(
                null, null, null, false, 0, null, FrameJumpAnchor.CLASS_LINE_UNRESOLVED, null, "no.such.Clazz");
    }

    private MouseEvent click(JLabel label, int button) {
        return new MouseEvent(
                label, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                20, 5, 1, button == MouseEvent.BUTTON3, button);
    }

    private void onEdt(Runnable action) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeAndWait(action);
        }
    }
}
