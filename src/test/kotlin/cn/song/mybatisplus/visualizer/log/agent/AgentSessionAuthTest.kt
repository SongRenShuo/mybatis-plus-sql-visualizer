package cn.song.mybatisplus.visualizer.log.agent

import cn.song.mybatisplus.visualizer.log.SqlLogManager
import cn.song.mybatisplus.visualizer.testutil.AlreadyDisposedDiagnostics
import cn.song.mybatisplus.visualizer.testutil.SqlLogManagerProjectState
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * SEC-01：环回 Agent 会话认证（HELLO token）——**会话侧**三条拒绝路径 + 通过后的正常收事件。
 *
 * 立项动因（外部红队方案 A，源码只读核实成立）：`AgentSession` 的读循环收到任意帧直接进
 * `handleFrame`，`CMD_EVENT` 分支直接解析并入队——**没有任何 HELLO/token/对端校验**；而监听端口是
 * `ServerSocket(0)` 临时分配的 loopback 端口，本机任意进程直接连上就能往列表里注入事件（不需要抢占
 * 端口）。本类钉住修复后的四条语义：
 *
 *  1. **未 HELLO 先 EVENT 丢弃**（认证门在 `handleFrame` 入口，事件/回执/心跳一律不采信，只计数）；
 *  2. **无 token 的 HELLO 拒连**（旧形态 `{"pid":<n>}` 不再放行——不做旧 agent 兼容：agent jar 内嵌在
 *     本插件产物里，两侧恒同版本分发）；
 *  3. **错 token 的 HELLO 拒连**（WARN 留痕 + 关会话，事件继续进不来）；
 *  4. **正确 token 的 HELLO 后事件正常入队**（认证不是「一刀切拒收」，真 agent 照常工作）。
 *
 * 会话构造照 `AgentManagerIntakeGateTest` 惯例：loopback 真 socket 对（`AgentSession` internal 同包
 * 可构造）、时间源注入；`listenActiveProvider` 显式注入 `{ true }`（隔离共享服务状态，只测认证面）。
 * 共享项目服务级 `SqlLogManager` 状态经 [SqlLogManagerProjectState] 存初值/复位。
 *
 * **不新增真机依赖**：全部在本进程内用假 agent 帧驱动，不需要真 JVM/真库/真 agent jar。
 */
class AgentSessionAuthTest : BasePlatformTestCase() {

    private var serviceState: SqlLogManagerProjectState.Snapshot? = null
    private var now = 5_000_000L
    private val sockets = mutableListOf<java.io.Closeable>()

    /** agent 侧（假应用侧）socket：按 pid 记，供补发帧用。 */
    private val agentSide = mutableMapOf<Long, Socket>()

    /** 本类固定用的握手 token（32 位小写十六进制，形态与生产一致）。 */
    private val token = "0123456789abcdef0123456789abcdef"

    override fun setUp() {
        super.setUp()
        serviceState = SqlLogManagerProjectState.capture(logManager())
        now = 5_000_000L
    }

    override fun tearDown() {
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
        agentSide.clear()
        SqlLogManagerProjectState.restore(serviceState)
        super.tearDown()
    }

    // ---------- 夹具 ----------

    private fun logManager(): SqlLogManager =
        AlreadyDisposedDiagnostics.projectService(project, SqlLogManager::class.java, "auth.fixture")

    /**
     * loopback 真会话（**未通过 HELLO**：`initialHelloVerified` 缺省 false，须由 HELLO 帧置位）。
     *
     * 与生产 attach/premain 两条 accept 链的差别仅在这一点：那两条链在创建会话**之前**已校验过首帧
     * HELLO（`AgentManager.readHello`），故置 true；本类刻意从「未认证」态起步，直接测认证门本身。
     */
    private fun newSession(pid: Long, expectedToken: String = token): AgentSession {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val client = Socket("127.0.0.1", server.localPort)
        val accepted = server.accept()
        sockets += client
        sockets += accepted
        sockets += server
        agentSide[pid] = client
        return AgentSession(
            project,
            pid,
            accepted,
            Runnable { },
            java.util.function.LongSupplier { now },
            Runnable { },
            java.util.function.BiConsumer<Long, Runnable> { _, _ -> },
            Runnable { },
            java.util.function.BooleanSupplier { false },
            expectedToken,
            false,
            null,
        ).also {
            it.listenActiveProvider = { true } // 入队闸门放行，隔离共享服务 capturing 状态（只测认证面）
        }
    }

    /** agent → IDE 方向发一帧（协议帧：4 字节 len + 1 字节 cmd + UTF-8 body）。 */
    private fun writeFrame(pid: Long, cmd: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = DataOutputStream(agentSide.getValue(pid).getOutputStream())
        out.writeInt(bytes.size)
        out.write(cmd)
        out.write(bytes)
        out.flush()
    }

    private fun eventBody(sql: String): String = """{"sql":"$sql","ts":1}"""

    private fun awaitTrue(what: String, timeoutMs: Long = 5_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(20)
        }
        fail("等待超时：$what")
    }

    // ---------- ① 未 HELLO 先 EVENT：丢弃 ----------

    /**
     * 缺陷形态本身：认证前投递的事件**一条都进不了列表**（`preHelloDropped` 计数是「有人握手前说话」
     * 的量化证据）。摘掉 `handleFrame` 入口的 `if (!helloVerified)` 分支本用例必红。
     */
    fun test未HELLO先发事件_丢弃且不入列表() {
        val manager = logManager()
        manager.entries.setPaused(false)
        manager.setCapturingForTest(true)
        val before = manager.entries.size()

        val session = newSession(9_001L)
        writeFrame(9_001L, AgentProtocol.CMD_EVENT, eventBody("select unauth_before_hello"))

        awaitTrue("认证前的事件应被丢弃并计数") { session.preHelloDropped.get() == 1L }
        assertEquals("认证前的事件不得入列表", before, manager.entries.size())
        assertFalse("未通过 HELLO 前不得置认证态", session.helloVerified)
    }

    /** 认证前的 CONFIG 回执同样不采信（否则攻击者可伪造「应用侧已停采」污染桥闸门判据）。 */
    fun test未HELLO先发配置回执_不采信() {
        val session = newSession(9_002L)
        writeFrame(9_002L, AgentProtocol.CMD_CONFIG_ACK, AgentProtocol.configAckBody(false, true, 0, 0))

        awaitTrue("认证前的回执应被丢弃并计数") { session.preHelloDropped.get() == 1L }
        assertEquals("认证前的回执不得计入回执数", 0L, session.configAckCount.get())
        assertEquals("认证前的回执不得写入生效值", null, session.configAckDisabled)
    }

    // ---------- ② 无 token / 错 token 的 HELLO：拒连 ----------

    /** 旧形态 `{"pid":<n>}`（无 token）必须拒连——不做旧 agent 兼容（两侧同制品分发）。 */
    fun test无token的HELLO_拒连且后续事件不入列表() {
        val manager = logManager()
        manager.entries.setPaused(false)
        manager.setCapturingForTest(true)
        val before = manager.entries.size()

        val session = newSession(9_003L)
        writeFrame(9_003L, AgentProtocol.CMD_HELLO, """{"pid":9003}""")

        awaitTrue("无 token 的 HELLO 应被拒并计数") { session.helloRejected.get() == 1L }
        // 拒连与关会话在读循环线程里先后发生（计数在前、close() 置 alive=false 在后），二者之间存在
        // 一个 LOG.warn 时窗；这里必须等 alive 真正翻假，不能紧跟计数立即断言（否则读到的是竞态中间态）。
        awaitTrue("拒连后会话应关闭（alive=false，巡检随后摘除）") { !session.alive }
        assertFalse("拒连不得置认证态", session.helloVerified)

        // 拒连后继续投事件：连接已关，帧进不来（写失败或读到 EOF 都算通过——关键是列表不长）
        runCatching { writeFrame(9_003L, AgentProtocol.CMD_EVENT, eventBody("select after_rejected_hello")) }
        Thread.sleep(300)
        assertEquals("拒连后的事件不得入列表", before, manager.entries.size())
    }

    /** 错 token（形态合法但值不对）同样拒连——token 比对不是「有没有这个键」而是值相等。 */
    fun test错token的HELLO_拒连() {
        val session = newSession(9_004L)
        val wrong = "00000000000000000000000000000000"
        writeFrame(9_004L, AgentProtocol.CMD_HELLO, AgentProtocol.helloBody(9_004L, wrong))

        awaitTrue("错 token 的 HELLO 应被拒并计数") { session.helloRejected.get() == 1L }
        assertFalse("错 token 不得置认证态", session.helloVerified)
        // 同上：close() 置 alive=false 发生在计数之后，等其真正生效再断言，避免竞态误判。
        awaitTrue("错 token 后会话应关闭（alive=false）") { !session.alive }
    }

    /**
     * 空期望 token 的会话一律拒连（fail closed）：这是「忘了下发 token」的形态——若空期望值被当成
     * 「不校验」，认证就整体退化成空转。`tokenMatches` 对空期望值恒 false，本用例钉住会话侧接线。
     */
    fun test期望token为空_一律拒连() {
        val session = newSession(9_005L, expectedToken = "")
        writeFrame(9_005L, AgentProtocol.CMD_HELLO, AgentProtocol.helloBody(9_005L, ""))

        awaitTrue("空期望 token 的 HELLO 应被拒") { session.helloRejected.get() == 1L }
        assertFalse("空期望 token 不得置认证态", session.helloVerified)
    }

    // ---------- ③ 正确 token：正常收事件 ----------

    /** 正向对照：正确 token 的 HELLO 通过后，事件照常入队（认证不是「一刀切拒收」）。 */
    fun test正确token的HELLO后_事件正常入队() {
        val manager = logManager()
        manager.entries.setPaused(false)
        manager.setCapturingForTest(true)
        val before = manager.entries.size()

        val session = newSession(9_006L)
        writeFrame(9_006L, AgentProtocol.CMD_HELLO, AgentProtocol.helloBody(9_006L, token))
        awaitTrue("正确 token 的 HELLO 应置认证态") { session.helloVerified }

        writeFrame(9_006L, AgentProtocol.CMD_EVENT, eventBody("select authed_event_1"))
        awaitTrue("认证通过后的事件应入列表") { manager.entries.size() == before + 1 }

        assertEquals("认证通过后不得计丢弃", 0L, session.preHelloDropped.get())
        assertEquals("认证通过后不得计拒连", 0L, session.helloRejected.get())
    }

    /** 认证通过后回执同样恢复采信（证明认证门只挡「未认证」，不影响任何既有控制通道语义）。 */
    fun test正确token的HELLO后_配置回执照常采信() {
        val session = newSession(9_007L)
        writeFrame(9_007L, AgentProtocol.CMD_HELLO, AgentProtocol.helloBody(9_007L, token))
        awaitTrue("正确 token 的 HELLO 应置认证态") { session.helloVerified }

        writeFrame(9_007L, AgentProtocol.CMD_CONFIG_ACK, AgentProtocol.configAckBody(false, true, 0, 0))
        awaitTrue("认证通过后的回执应被采信") { session.configAckCount.get() == 1L }
        assertEquals("回执生效值应写入", false, session.configAckDisabled)
        assertTrue("回执不得计入握手前丢弃", session.preHelloDropped.get() == 0L)
    }
}
