package cn.song.mybatisplus.visualizer.log.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-M56Phase2-Premain：注入决策纯函数表驱动（T-M56P2-05）。
 *
 * 覆盖各闸门的顺序敏感组合——真机跑不出「jar 缺失 + 端口为 0」这类交叉面，
 * 而闸门顺序错一位的后果是「未开启也去开 ServerSocket」或「端口为 0 也注入 → agent 侧
 * AgentMain.install 直接放弃挂载、白注入一条 VM 参数」。
 *
 * T-EnhancedCaptureDefaultOn（2026-10-19）：注入确认闸门已移除，表驱动收敛为三道闸门。
 * T-OldJvmPremainGuard（2026-11-20）：新增目标 JVM 类版本闸（JDK 6/7 载不动 major 52 的入口类，
 * premain 失败会让宿主 JVM 直接终止），顺序在开关之后、jar/端口之前。
 */
class PremainInjectionTest {

    private data class Row(
        val enabled: Boolean,
        val jarAvailable: Boolean,
        val port: Int?,
        val expect: String,
        val targetJvm: Int? = null,
    )

    private fun outcomeOf(row: Row): String =
        when (val d = PremainInjection.decide(row.enabled, row.jarAvailable, row.port, row.targetJvm)) {
            is PremainInjection.Decision.Inject -> "inject:${d.port}"
            is PremainInjection.Decision.Skip -> "skip:${d.reason}"
        }

    @Test
    fun 四闸门表驱动_顺序敏感全组合() {
        val rows = listOf(
            // 开关关：后续事实一律不参与判定（调用方据此跳过 jar 提取与端口协商）
            Row(false, false, null, "skip:enhanced-disabled"),
            Row(false, true, 53210, "skip:enhanced-disabled"),
            Row(false, true, 53210, "skip:enhanced-disabled", targetJvm = 50),
            // T-OldJvmPremainGuard：目标 JVM 太老优先于 jar/端口（老 JVM 上不落盘 jar、不开 ServerSocket）
            Row(true, false, null, "skip:target-jvm-too-old", targetJvm = 50),
            Row(true, true, 53210, "skip:target-jvm-too-old", targetJvm = 50),
            Row(true, true, 53210, "skip:target-jvm-too-old", targetJvm = 51),
            // jar 不可用优先于端口判定（端口此时压根没协商）
            Row(true, false, null, "skip:agent-jar-unavailable"),
            Row(true, false, 53210, "skip:agent-jar-unavailable", targetJvm = 52),
            // 端口协商失败：null 与 <=0 同判（0 会被 agent 侧 AgentMain.install 放弃）
            Row(true, true, null, "skip:port-negotiation-failed"),
            Row(true, true, 0, "skip:port-negotiation-failed"),
            Row(true, true, -1, "skip:port-negotiation-failed", targetJvm = 61),
            // 全闸门通过（52 = 恰好等于 agent 产物，必须放行；null = 未知也放行）
            Row(true, true, 53210, "inject:53210"),
            Row(true, true, 1, "inject:1", targetJvm = 52),
            Row(true, true, 53210, "inject:53210", targetJvm = 69),
        )
        for (row in rows) {
            assertEquals(
                "enabled=${row.enabled} jar=${row.jarAvailable} port=${row.port} jvm=${row.targetJvm}",
                row.expect,
                outcomeOf(row),
            )
        }
    }

    @Test
    fun 目标JVM判定_未知放行_恰好等于产物放行_更低拦下() {
        assertTrue("未知（null）必须放行——探测失败不能把能力整体关掉", PremainInjection.targetJvmSupported(null))
        assertTrue("52 = agent 产物版本，必须放行", PremainInjection.targetJvmSupported(52))
        assertTrue("69 明确支持", PremainInjection.targetJvmSupported(69))
        assertFalse("51 = JDK 7，载不动 major 52", PremainInjection.targetJvmSupported(51))
        assertFalse("50 = JDK 6，载不动 major 52", PremainInjection.targetJvmSupported(50))
        assertEquals(52, PremainInjection.MIN_TARGET_CLASS_MAJOR)
    }

    @Test
    fun 默认参数不注入_端口缺省即协商失败() {
        // 端口默认 null → 按协商失败处理（调用方在闸门通过后才协商端口，缺省即无端口可注入）
        assertEquals(
            PremainInjection.Decision.Skip(PremainInjection.REASON_NO_PORT),
            PremainInjection.decide(enhancedEnabled = true),
        )
        // jar 缺省 true（调用方在闸门通过后必然已提取）；显式传 false 时按 jar 不可用处理
        assertEquals(
            PremainInjection.Decision.Skip(PremainInjection.REASON_NO_JAR),
            PremainInjection.decide(enhancedEnabled = true, agentJarAvailable = false),
        )
    }

    @Test
    fun 原因常量与断言用字面量一致() {
        // 原因串进日志，改动会打断既有排障检索；此处钉死字面量
        assertEquals("enhanced-disabled", PremainInjection.REASON_DISABLED)
        assertEquals("agent-jar-unavailable", PremainInjection.REASON_NO_JAR)
        assertEquals("port-negotiation-failed", PremainInjection.REASON_NO_PORT)
        assertEquals("target-jvm-too-old", PremainInjection.REASON_TARGET_JVM_TOO_OLD)
    }

    @Test
    fun vm选项形态与agent侧args契约逐字对齐() {
        val token = AgentProtocol.newSessionToken()
        val option = PremainInjection.vmOption(
            "C:/tmp/mpsv-agent/mps-sql-agent-123.jar", 53210, token = token,
        )
        assertEquals(
            "-javaagent:C:/tmp/mpsv-agent/mps-sql-agent-123.jar=port=53210;logLevel=warn;stackFrames=24;token=$token",
            option,
        )
        // args 段即 AgentProtocol.agentArgs 产物（agent 侧 AgentArgs.parse 的 k=v 分号契约）
        assertEquals(AgentProtocol.agentArgs(53210, token = token), option.substringAfter("="))
        // 端口可被注入侧原样取回（AgentManager 之外的调用方/测试的取端口口径）
        assertEquals(53210, Regex("port=(\\d+)").find(option)!!.groupValues[1].toInt())
        // T-StackHoverUi：帧数预算随选项下发（显式传参透传，缺省 24 与 PluginSettings 缺省同值）
        assertEquals(30, Regex("stackFrames=(\\d+)").find(
            PremainInjection.vmOption("C:/tmp/mpsv-agent/mps-sql-agent-123.jar", 53210, 30, token),
        )!!.groupValues[1].toInt())
        // SEC-01：握手 token 随选项下发且原样可取回（agent 侧照 args 原样回带进 HELLO）
        assertEquals(
            "token 应原样出现在 args 段",
            token,
            Regex("token=([0-9a-f]+)").find(option)!!.groupValues[1],
        )
    }

    /**
     * SEC-01：token 的形态与不可预测性——每会话一枚（两次调用必不同），32 位小写十六进制
     * （IDE 侧 HELLO 严格正则与 agent 侧回带都按这个形态，长度/字符集漂移即两侧契约破裂）。
     */
    @Test
    fun 每会话token随机且形态固定() {
        val a = AgentProtocol.newSessionToken()
        val b = AgentProtocol.newSessionToken()
        assertEquals(AgentProtocol.SESSION_TOKEN_HEX_LEN, a.length)
        assertEquals(32, a.length)
        assertTrue("token 应为小写十六进制：$a", Regex("[0-9a-f]{32}").matches(a))
        assertFalse("每会话一枚随机 token，不得复用", a == b)
    }
}
