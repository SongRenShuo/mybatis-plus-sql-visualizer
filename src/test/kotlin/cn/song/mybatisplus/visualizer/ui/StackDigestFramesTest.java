package cn.song.mybatisplus.visualizer.ui;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * T-StackHoverUi §M1：调用栈快照解析器（{@link StackDigestFrames#parse}）的自动化断言。
 *
 * <p>样本形态对齐 agent 侧 {@code StackDigest.build} 逐字契约（{@code <-} 连接、栈顶在左、行号负数不写、
 * 触顶追加 {@code …}）与用户真机截图实态（{@code $Proxy151} 无行号帧、hikari/ibatis 长链）：
 * 帧拆分/行号解析/截断末段丢弃/容错（垃圾段跳过、空入参空表）。</p>
 *
 * <p>k2j 适配：{@code StackFrameEntry}/{@code StackDigestItem}/{@code StackFramesNode} 为 Java
 * record/sealed——访问器 {@code fqcn()/method()/line()}；投影节点模式匹配改
 * {@code instanceof} + 强转；{@code frames.getOrNull(2)} 改显式边界判断。</p>
 */
public class StackDigestFramesTest {

    /** 用户真机截图实态：agent 埋点两帧 + JDK 代理 + hikari + ibatis（含无行号帧）。 */
    private final String realShape =
            "cn.song.mybatisplus.sqlvis.agent.hook.StatementHandler#emitEvent:132"
                    + "<-cn.song.mybatisplus.sqlvis.agent.hook.StatementHandler#executeWithCapture:107"
                    + "<-com.sun.proxy.$Proxy151#execute"
                    + "<-com.zaxxer.hikari.pool.HikariProxyPreparedStatement#execute:44"
                    + "<-org.apache.ibatis.executor.SimpleExecutor#doQuery:63";

    @Test
    public void test真实形态_全链拆回帧列表_栈顶在左() {
        List<StackFrameEntry> frames = StackDigestFrames.parse(realShape);
        assertEquals(5, frames.size());
        // 栈顶在顶（串序即展示序）
        assertEquals("cn.song.mybatisplus.sqlvis.agent.hook.StatementHandler", frames.get(0).fqcn());
        assertEquals("emitEvent", frames.get(0).method());
        assertEquals(132, frames.get(0).line());
        assertEquals("org.apache.ibatis.executor.SimpleExecutor", frames.get(4).fqcn());
        assertEquals("doQuery", frames.get(4).method());
        assertEquals(63, frames.get(4).line());
    }

    @Test
    public void test无行号帧_行号为0_方法名完整() {
        List<StackFrameEntry> frames = StackDigestFrames.parse(realShape);
        assertEquals(0, frames.get(2).line());
        assertEquals("com.sun.proxy.$Proxy151", frames.get(2).fqcn());
        assertEquals("execute", frames.get(2).method());
    }

    @Test
    public void test内嵌类与lambda方法名_原样保留() {
        List<StackFrameEntry> frames = StackDigestFrames.parse(
                "com.corp.Outer$Inner#run:42<-com.corp.Biz#lambda$doIt$0:7");
        assertEquals(2, frames.size());
        assertEquals("com.corp.Outer$Inner", frames.get(0).fqcn());
        assertEquals("run", frames.get(0).method());
        assertEquals(42, frames.get(0).line());
        assertEquals("lambda$doIt$0", frames.get(1).method());
        assertEquals(7, frames.get(1).line());
    }

    @Test
    public void testagent自身帧判定() {
        List<StackFrameEntry> frames = StackDigestFrames.parse(realShape);
        assertTrue("埋点链两帧应判 agent 帧", StackDigestFrames.isAgentFrame(frames.get(0)));
        assertTrue(StackDigestFrames.isAgentFrame(frames.get(1)));
        assertFalse("业务/框架帧不判 agent 帧", StackDigestFrames.isAgentFrame(frames.get(2)));
        assertFalse(StackDigestFrames.isAgentFrame(frames.get(3)));
    }

    @Test
    public void test帧数触顶截断_完整末帧随标记丢弃() {
        // agent 帧数触顶：完整帧后追加 …——末段（第 3 帧）随标记丢弃，前两帧保留
        List<StackFrameEntry> frames = StackDigestFrames.parse("a.A#m1:1<-b.B#m2:2<-c.C#m3:3…");
        assertEquals(2, frames.size());
        assertEquals("a.A", frames.get(0).fqcn());
        assertEquals("b.B", frames.get(1).fqcn());
    }

    @Test
    public void test长度触顶截断_半帧末段不造假展示() {
        // 2000 字符硬截把末帧切半：`c.C#doQu` 解析出残缺方法名也不展示（末段丢弃）
        List<StackFrameEntry> frames = StackDigestFrames.parse("a.A#m1:1<-b.B#m2:2<-c.C#doQu…");
        assertEquals(2, frames.size());
        assertTrue("第 3 帧应不存在（getOrNull(2) 等价）", frames.size() <= 2);
        assertEquals("m1", frames.get(0).method());
    }

    @Test
    public void test非数字行号段_按无行号处理() {
        List<StackFrameEntry> frames = StackDigestFrames.parse("a.A#native<-b.B#run:-1");
        assertEquals(0, frames.get(0).line());
        // 负号行号（agent 不产出，容错）：`-1` 非全数字 → 整段当方法名，行号 0
        assertEquals("run:-1", frames.get(1).method());
        assertEquals(0, frames.get(1).line());
    }

    @Test
    public void test溢出行号不能让历史快照解析抛异常() {
        List<StackFrameEntry> parsed = StackDigestFrames.parse("com.acme.OrderController#list:999999999999999999");
        assertEquals(1, parsed.size());
        StackFrameEntry frame = parsed.get(0);
        assertEquals(0, frame.line());
    }

    @Test
    public void test容错_null_空串_纯空白() {
        assertEquals(0, StackDigestFrames.parse(null).size());
        assertEquals(0, StackDigestFrames.parse("").size());
        assertEquals(0, StackDigestFrames.parse("   ").size());
        assertEquals(0, StackDigestFrames.parse("…").size());
    }

    @Test
    public void test容错_无井号垃圾段跳过_有效帧保留() {
        List<StackFrameEntry> frames = StackDigestFrames.parse("garbage-without-hash<-a.A#m1:1<-<-b.B#m2:2");
        assertEquals(2, frames.size());
        assertEquals("a.A", frames.get(0).fqcn());
        assertEquals("b.B", frames.get(1).fqcn());
    }

    @Test
    public void test容错_整串不可解析返回空表() {
        assertEquals(0, StackDigestFrames.parse("not-a-stack").size());
        assertEquals(0, StackDigestFrames.parse("#-only-method").size());
    }

    @Test
    public void test前后空白与段间空白容忍() {
        // 历史条目/日志链路可能的空格形态：段前后空白 trim 后解析
        List<StackFrameEntry> frames = StackDigestFrames.parse(" a.A#m1:1 <- b.B#m2:2 ");
        assertEquals(2, frames.size());
        assertEquals("a.A", frames.get(0).fqcn());
        assertEquals(1, frames.get(0).line());
    }

    @Test
    public void test两端采样省略标记段_保留不可展开且不计作真实帧() {
        String digest = "com.a.F1#m1:1<-com.a.F2#m2:2<-<…中间省略 37 帧…><-com.biz.Controller#list:42";
        List<StackDigestItem> items = StackDigestFrames.parseItems(digest);
        assertEquals(4, items.size());
        assertEquals(37, (int) ((StackDigestItem.Omitted) items.get(2)).count());
        assertEquals("com.biz.Controller", ((StackDigestItem.Frame) items.get(3)).entry().fqcn());
        assertEquals(3, items.stream().filter(i -> i instanceof StackDigestItem.Frame).count());
        assertEquals(digest, StackFramesProjection.build(digest).original());
        // 旧版纯帧解析入口仍兼容，不将缺失 37 帧伪装成采到的帧。
        assertEquals(3, StackDigestFrames.parse(digest).size());
    }

    @Test
    public void test投影反向判别_业务夹在两段内部调用之间默认可见且展开保序() {
        String digest = "cn.song.mybatisplus.sqlvis.agent.hook.StatementHandler#emit:1"
                + "<-java.lang.reflect.Method#invoke:2"
                + "<-com.acme.service.OrderService#query:3"
                + "<-org.apache.ibatis.executor.SimpleExecutor#doQuery:4"
                + "<-com.acme.web.OrderEndpoint#list:5"
                + "<-com.zaxxer.hikari.pool.HikariProxyPreparedStatement#execute:6";
        StackFramesProjection projection = StackFramesProjection.build(digest);
        assertEquals(digest, projection.original());
        assertEquals(5, projection.nodes().size());
        assertEquals(2, ((StackFramesNode.Internal) projection.nodes().get(0)).frames().size());
        assertEquals("com.acme.service.OrderService",
                ((StackFramesNode.Visible) projection.nodes().get(1)).frame().fqcn());
        assertEquals("com.acme.web.OrderEndpoint",
                ((StackFramesNode.Visible) projection.nodes().get(3)).frame().fqcn());
        assertEquals(6, projection.nodes().stream().flatMapToInt(n -> n.frames().stream().mapToInt(f -> 1)).sum());
        assertEquals(StackDigestFrames.parse(digest),
                projection.nodes().stream().flatMap(n -> n.frames().stream()).toList());
        assertFalse(projection.noProjectFrames());
    }

    @Test
    public void test分类保守_框架命名空间中的项目类和未知包不被误折() {
        String digest = "org.springframework.web.myapp.CustomController#run:1"
                + "<-com.company.generated.$Proxy5#invoke"
                + "<-org.example.inventory.Inventory#save:9"
                + "<-org.springframework.web.servlet.myapp.OrderController#list:10"
                + "<-sun.reflect.NativeMethodAccessorImpl#invoke0";
        StackFramesProjection projection = StackFramesProjection.build(digest);
        assertEquals(5, projection.nodes().size());
        assertTrue(projection.nodes().subList(0, 4).stream().allMatch(n -> n instanceof StackFramesNode.Visible));
        assertEquals(0, ((StackFramesNode.Visible) projection.nodes().get(1)).frame().line());
        assertTrue(projection.nodes().get(4) instanceof StackFramesNode.Internal);
    }

    @Test
    public void test截图中的Web过滤链默认折叠但不误折项目同前缀类() {
        String digest = "org.apache.catalina.core.ApplicationFilterChain#doFilter:138"
                + "<-cn.dev33.satoken.filter.SaServletFilter#doFilter:52"
                + "<-org.springframework.web.servlet.DispatcherServlet#doDispatch:12"
                + "<-org.springframework.web.myapp.CustomController#run:15";
        List<StackFramesNode> nodes = StackFramesProjection.build(digest).nodes();
        assertEquals(2, nodes.size());
        assertEquals(3, ((StackFramesNode.Internal) nodes.get(0)).frames().size());
        assertEquals("org.springframework.web.myapp.CustomController",
                ((StackFramesNode.Visible) nodes.get(1)).frame().fqcn());
    }

    @Test
    public void test常见Spring过滤器纯内部链不能伪装有业务帧() {
        String digest = "org.springframework.web.filter.FormContentFilter#doFilter:10"
                + "<-org.springframework.web.filter.CharacterEncodingFilter#doFilter:11"
                + "<-org.springframework.web.servlet.DispatcherServlet#doDispatch:12";
        StackFramesProjection projection = StackFramesProjection.build(digest);
        assertTrue(projection.noProjectFrames());
        assertEquals(1, projection.nodes().size());
        assertEquals(3, ((StackFramesNode.Internal) projection.nodes().get(0)).frames().size());
    }

    @Test
    public void test中间省略切断内部组_纯内部无业务提示_空快照保真() {
        String digest = "java.lang.Thread#run:1<-<…中间省略 9 帧…><-jdk.internal.Foo#bar:2";
        StackFramesProjection projection = StackFramesProjection.build(digest);
        assertEquals(3, projection.nodes().size());
        assertEquals(9, (int) ((StackFramesNode.Omission) projection.nodes().get(1)).count());
        assertEquals(2, projection.nodes().stream().flatMapToInt(n -> n.frames().stream().mapToInt(f -> 1)).sum());
        assertTrue(projection.noProjectFrames());
        assertTrue(StackFramesProjection.build(null).nodes().isEmpty());
    }

    // ------------------------------------------------------------------
    // T-StackBizFrame S3：驱动族/MyBatis 日志族折叠 + 内联摘要取景
    // ------------------------------------------------------------------

    @Test
    public void test驱动族与MyBatis日志族_按内部帧折叠_不再冒充可见帧() {
        String digest = "org.postgresql.jdbc.PgPreparedStatement#execute:182"
                + "<-org.apache.ibatis.logging.jdbc.PreparedStatementLogger#invoke:58"
                + "<-org.apache.ibatis.binding.MapperMethod#execute:79"
                + "<-com.acme.service.OrderService#find:42";
        StackFramesProjection projection = StackFramesProjection.build(digest);
        assertEquals(2, projection.nodes().size());
        assertEquals(3, ((StackFramesNode.Internal) projection.nodes().get(0)).frames().size());
        assertEquals("com.acme.service.OrderService",
                ((StackFramesNode.Visible) projection.nodes().get(1)).frame().fqcn());
        assertFalse(projection.noProjectFrames());
    }

    @Test
    public void test取景_头部全为内部帧时跳到首个项目帧() {
        String digest = "cn.song.mybatisplus.sqlvis.agent.hook.WovenEvents#emit:70"
                + "<-org.postgresql.jdbc.PgPreparedStatement#execute:182"
                + "<-<…中间省略 40 帧…>"
                + "<-com.acme.service.OrderService#find:42"
                + "<-com.acme.task.OrderTask#run:45";
        assertEquals(
                "com.acme.service.OrderService#find:42<-com.acme.task.OrderTask#run:45",
                StackDigestFrames.projectExcerpt(digest));
    }

    @Test
    public void test取景_首个非内部帧就在开头时原样返回() {
        String digest = "com.acme.service.OrderService#find:42<-java.lang.Thread#run:1";
        assertEquals(digest, StackDigestFrames.projectExcerpt(digest));
    }

    @Test
    public void test取景_全内部帧或空串时原样返回() {
        String allInternal = "java.lang.Thread#run:1<-org.postgresql.jdbc.PgPreparedStatement#execute:2";
        assertEquals(allInternal, StackDigestFrames.projectExcerpt(allInternal));
        assertEquals("", StackDigestFrames.projectExcerpt(""));
    }

    /**
     * T-StackFrameJumpAnchor S3：摘要段 → 落点档的端到端纯函数链（解析 → 决策）。
     *
     * <p>{@code $Proxy} 反解后行号段本就缺席（代理帧行号恒 -1），{@code decodeForDisplay} 只换类名不造行号——
     * 这一条把「摘要里没有行号」与「不得喂行号」钉在一起。</p>
     */
    @Test
    public void test代理帧反解后无行号段_落方法声明() {
        StackFrameEntry frame = StackDigestFrames.parseSegment("cn.song.mybatisplusdemo.mapper.UserMapper#selectById");
        assertEquals(0, frame.line());
        FrameJumpAnchor.FrameAnchor anchor = FrameJumpAnchor.decideFrameAnchor(
                true,
                frame.line(),
                100,
                List.of(3, 9),
                1);
        assertEquals(new FrameJumpAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), anchor);
    }

    /** 库类帧的字节码行号越界（`invoke:425` 远大于反编译文本行数）⇒ 落方法声明，不得夹到末行。 */
    @Test
    public void test库类越界行号段_落方法声明() {
        StackFrameEntry frame = StackDigestFrames.parseSegment(
                "org.mybatis.spring.SqlSessionTemplate$SqlSessionInterceptor#invoke:425");
        assertEquals(425, frame.line());
        FrameJumpAnchor.FrameAnchor anchor = FrameJumpAnchor.decideFrameAnchor(
                false,
                frame.line(),
                0,
                FrameJumpAnchor.UNKNOWN_METHOD_RANGE,
                FrameJumpAnchor.CLASS_LINE_RESOLVED);
        assertEquals(new FrameJumpAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), anchor);
    }
}
