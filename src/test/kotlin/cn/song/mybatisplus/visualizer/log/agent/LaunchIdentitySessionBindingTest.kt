package cn.song.mybatisplus.visualizer.log.agent

import cn.song.mybatisplus.visualizer.log.SqlCaptureGate
import cn.song.mybatisplus.visualizer.log.SqlLogManager
import cn.song.mybatisplus.visualizer.testutil.AlreadyDisposedDiagnostics
import cn.song.mybatisplus.visualizer.testutil.SqlLogManagerProjectState
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * T-LogLaunchIdentity：会话事件入口把绑定身份写进条目（计划 §5.2 反向验证探针 4 的锚定用例）。
 *
 * 造一条 loopback 真会话（照 [AgentManagerIntakeGateTest] 惯例），把 [AgentSession] 的
 * `launchIdentity` 绑定为固定身份，发一帧 EVENT → 断言落进 SqlLogManager 的条目两字段非空。
 * 摘掉 `AgentSessionSupport` 事件入口的 identity 透传（`toEntry(event)` 不带 identity）时本类必红。
 */
class LaunchIdentitySessionBindingTest : BasePlatformTestCase() {

    private var serviceState: SqlLogManagerProjectState.Snapshot? = null
    private val sockets = mutableListOf<java.io.Closeable>()
    private val agentSide = mutableMapOf<Long, Socket>()

    override fun setUp() {
        super.setUp()
        serviceState = SqlLogManagerProjectState.capture(logManager())
        logManager().setCapturingForTest(true)
        logManager().entries.setPaused(false)
        SqlCaptureGate.paused.set(false)
    }

    override fun tearDown() {
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
        agentSide.clear()
        SqlCaptureGate.paused.set(false)
        SqlLogManagerProjectState.restore(serviceState)
        super.tearDown()
    }

    private fun logManager(): SqlLogManager =
        AlreadyDisposedDiagnostics.projectService(project, SqlLogManager::class.java, "launchIdentity.binding")

    private fun newSession(pid: Long, identity: LaunchIdentity?): AgentSession {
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
            java.util.function.LongSupplier { System.currentTimeMillis() },
            Runnable { },
            java.util.function.BiConsumer<Long, Runnable> { _, _ -> },
            Runnable { },
            java.util.function.BooleanSupplier { false },
            // SEC-01：本类只测身份绑定，直发 EVENT 不经 HELLO 握手——按 accept 链「首帧已校验」的
            // 合流态构造（expectedToken 占位 + initialHelloVerified=true），否则 pre-HELLO 门会丢弃事件。
            "test-token",
            true,
            identity,
        ).also { it.listenActiveProvider = { true } }
    }

    private fun writeEvent(pid: Long, sql: String) {
        val body = """{"sql":"$sql","ts":1}""".toByteArray(Charsets.UTF_8)
        val out = DataOutputStream(agentSide.getValue(pid).getOutputStream())
        out.writeInt(body.size)
        out.write(AgentProtocol.CMD_EVENT)
        out.write(body)
        out.flush()
    }

    private fun awaitTrue(what: String, timeoutMs: Long = 5_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(20)
        }
        fail("等待超时：$what")
    }

    fun test会话绑定身份_事件条目两字段非空() {
        val manager = logManager()
        val before = manager.entries.snapshot().size
        val identity = LaunchIdentity("demo", "com.example.JoinDemoApplication")
        newSession(9101L, identity)
        writeEvent(9101L, "select launch_identity_bound_1")

        awaitTrue("带身份的事件应入列表") { manager.entries.snapshot().size == before + 1 }
        val entry = manager.entries.snapshot().last()
        assertEquals("demo", entry.launchModuleName)
        assertEquals("com.example.JoinDemoApplication", entry.launchMainClass)
    }

    fun test会话无身份_事件条目两字段为null() {
        val manager = logManager()
        val before = manager.entries.snapshot().size
        newSession(9102L, null)
        writeEvent(9102L, "select launch_identity_absent_1")

        awaitTrue("无身份事件应入列表") { manager.entries.snapshot().size == before + 1 }
        val entry = manager.entries.snapshot().last()
        assertNull(entry.launchModuleName)
        assertNull(entry.launchMainClass)
    }
}
