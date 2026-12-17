package cn.song.mybatisplus.sqlvis.agent.transport;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * T-PortWindow：ws 传输在 {@code [port, port+PORT_WINDOW)} 里绑第一个空闲端口。
 *
 * <p><b>为什么需要这组用例</b>：端口顺延是**跨仓契约**——OpenIDEA 插件（{@code src/capture/bridge.rs}
 * 的 {@code PORT_SPAN}）只按同一窗口逐端口「探针 → 拨号」，agent 侧一旦退回「只绑请求端口」，插件
 * 只会把整窗扫成「全被占用」，而两端各自的编译/单测都还是绿的（顺延失败没有任何编译期信号）。
 * 所以这里用**真 socket 占端口**（不是 mock）钉住三件事：请求端口空闲就绑它、被占就顺延到邻居、
 * 整窗被占就放弃并说清窗口范围；外加一条把窗口宽度钉成 10 的值断言。
 *
 * <p>占位套接字刻意**不开** {@code SO_REUSEADDR}（Java 在 Windows 上会转成
 * {@code SO_EXCLUSIVEADDRUSE}）——否则「被占用」在 Windows 上可能被后来的 binder 劫持，
 * 用例就变成自证。
 */
public class WsSenderLoopPortWindowTest {

    private static final Random PICK = new Random();

    /** 窗口内端口全部空闲时：绑定请求端口，且**不**打顺延行。 */
    @Test(timeout = 20_000L)
    public void 请求端口空闲_绑请求端口且不打顺延行() throws Exception {
        final int base = freeWindow();
        final PrintStream originalErr = System.err;
        final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(captured, true, "UTF-8"));
            final WsSenderLoop loop = startLoop(base);
            assertEquals("请求端口空闲时必须绑请求端口（首选端口优先，老插件的探针仍先命中）",
                    base, awaitBound(loop));
            System.err.flush();
            final String err = captured.toString("UTF-8");
            assertFalse("没有顺延时不得打印顺延行（否则真机日志会误导排障）：\n" + err,
                    err.contains("已顺延到"));
        } finally {
            System.setErr(originalErr);
        }
    }

    /** 请求端口被占：顺延到下一个空闲端口，并打一行带两个端口的顺延说明。 */
    @Test(timeout = 20_000L)
    public void 请求端口被占_顺延到下一个空闲端口并打一行说明() throws Exception {
        final int base = freeWindow();
        final ServerSocket holder = hold(base);
        final PrintStream originalErr = System.err;
        final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(captured, true, "UTF-8"));
            final WsSenderLoop loop = startLoop(base);
            assertEquals("请求端口被别的进程占住时必须顺延到下一个空闲端口",
                    base + 1, awaitBound(loop));
            System.err.flush();
            final String err = captured.toString("UTF-8");
            assertTrue("顺延时必须留一行说明（应用日志里要能对上插件面板说的端口）：\n" + err,
                    err.contains("已顺延到"));
            assertTrue("说明里必须带上被占的请求端口 " + base + "：\n" + err,
                    err.contains(String.valueOf(base)));
            assertTrue("说明里必须带上实际端口 " + (base + 1) + "：\n" + err,
                    err.contains(String.valueOf(base + 1)));
        } finally {
            System.setErr(originalErr);
            closeQuietly(holder);
        }
    }

    /**
     * 窗口宽度行为侧锚点：只占满前 9 个端口时，agent 必须落在第 10 个（窗口末端）。
     *
     * <p>与下一条「整窗被占 → 放弃」合起来才把宽度钉成**恰好 10**：只测顺延到 +1 证明不了宽度，
     * 只测整窗放弃证明不了「末端正好是 +9」。
     */
    @Test(timeout = 20_000L)
    public void 只占前九个端口_落到窗口末端第十个() throws Exception {
        final int base = freeWindow();
        final List<ServerSocket> held = new ArrayList<ServerSocket>();
        try {
            for (int i = 0; i < WsSenderLoop.PORT_WINDOW - 1; i++) {
                held.add(hold(base + i));
            }
            final WsSenderLoop loop = startLoop(base);
            assertEquals("窗口宽度为 " + WsSenderLoop.PORT_WINDOW + " 时，第 10 个候选必须仍可落",
                    base + WsSenderLoop.PORT_WINDOW - 1, awaitBound(loop));
        } finally {
            for (ServerSocket server : held) {
                closeQuietly(server);
            }
        }
    }

    /** 整窗被占：放弃监听（run 返回）、boundPort 保持 -1，stderr 说清窗口范围。 */
    @Test(timeout = 20_000L)
    public void 整窗被占_放弃监听且报出窗口范围() throws Exception {
        final int base = freeWindow();
        final int last = base + WsSenderLoop.PORT_WINDOW - 1;
        final List<ServerSocket> held = new ArrayList<ServerSocket>();
        final PrintStream originalErr = System.err;
        final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            for (int port = base; port <= last; port++) {
                held.add(hold(port));
            }
            System.setErr(new PrintStream(captured, true, "UTF-8"));
            final WsSenderLoop loop = new WsSenderLoop(base);
            final Thread thread = new Thread(loop, "ws-port-window-exhausted");
            thread.setDaemon(true);
            thread.start();
            thread.join(10_000L);
            assertFalse("整窗被占时必须放弃监听（run 返回），而不是反复重试或假装绑上",
                    thread.isAlive());
            assertEquals("放弃监听时不得留下「已绑定」的假读数", -1, loop.boundPort());
            System.err.flush();
            final String err = captured.toString("UTF-8");
            assertTrue("放弃时必须报「整个窗口都被占用」：\n" + err, err.contains("整个窗口都被占用"));
            assertTrue("错误里必须含窗口起点 " + base + "：\n" + err, err.contains(String.valueOf(base)));
            assertTrue("错误里必须含窗口末端 " + last + "：\n" + err, err.contains(String.valueOf(last)));
        } finally {
            System.setErr(originalErr);
            for (ServerSocket server : held) {
                closeQuietly(server);
            }
        }
    }

    /**
     * 跨仓常量契约：窗口宽度必须与插件仓 {@code src/capture/bridge.rs} 的 {@code PORT_SPAN} 同值。
     *
     * <p>改一侧不改另一侧时，两端窗口错位、顺延静默失效（插件扫到 agent 扫不到的端口），
     * 而这在两端各自的编译与单测里都没有任何信号——只有这条断言会红。
     */
    @Test
    public void 窗口宽度与插件契约同值() {
        assertEquals("PORT_WINDOW 必须等于 OpenIDEA 插件仓 bridge::PORT_SPAN（当前 10）",
                10, WsSenderLoop.PORT_WINDOW);
    }

    // ---------------------------------------------------------------- 夹具

    private static WsSenderLoop startLoop(int port) {
        final WsSenderLoop loop = new WsSenderLoop(port);
        final Thread thread = new Thread(loop, "ws-port-window-" + port);
        thread.setDaemon(true);
        thread.start();
        return loop;
    }

    /** 等发送线程把 {@link WsSenderLoop#boundPort()} 回填（绑定在 run 开头同步完成，轮询即可）。 */
    private static int awaitBound(WsSenderLoop loop) throws Exception {
        final long deadline = System.currentTimeMillis() + 10_000L;
        while (System.currentTimeMillis() < deadline) {
            final int port = loop.boundPort();
            if (port != -1) {
                return port;
            }
            Thread.sleep(10L);
        }
        throw new AssertionError("10s 内未观察到绑定端口（boundPort 仍为 -1）");
    }

    /**
     * 找一段连续 {@link WsSenderLoop#PORT_WINDOW} 个端口都空闲的窗口当夹具基底。
     *
     * <p>随机起点而不是写死 17890：写死会与真机上真的被占的端口（现场 {@code motty.exe} 占 17890）
     * 撞车，用例就变成「看本机运气」。探完即全部释放，随后由各用例按需重新占。
     */
    private static int freeWindow() throws IOException {
        for (int attempt = 0; attempt < 200; attempt++) {
            final int base = 20_000 + PICK.nextInt(40_000 - WsSenderLoop.PORT_WINDOW);
            final List<ServerSocket> held = new ArrayList<ServerSocket>();
            boolean ok = true;
            try {
                for (int i = 0; i < WsSenderLoop.PORT_WINDOW; i++) {
                    held.add(hold(base + i));
                }
            } catch (IOException busy) {
                ok = false;
            } finally {
                for (ServerSocket server : held) {
                    closeQuietly(server);
                }
            }
            if (ok) {
                return base;
            }
        }
        throw new IllegalStateException("找不到连续 " + WsSenderLoop.PORT_WINDOW + " 个空闲端口");
    }

    /** 占住一个 loopback 端口（刻意不开 SO_REUSEADDR，见类注释）。 */
    private static ServerSocket hold(int port) throws IOException {
        final ServerSocket server = new ServerSocket();
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port));
        return server;
    }

    private static void closeQuietly(ServerSocket server) {
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignore) {
                // 夹具清理失败不影响断言
            }
        }
    }
}
