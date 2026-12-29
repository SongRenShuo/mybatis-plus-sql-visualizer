package cn.song.mybatisplus.visualizer.log.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-01：环回 Agent 会话认证的**纯逻辑**面（零平台依赖，进快桶）。
 *
 * 覆盖面 = 认证链上不依赖 socket/平台的三个判定点：
 *  1. **token 生成**（[AgentProtocol.newSessionToken]）：每会话一枚、32 位小写十六进制——长度/字符集
 *     是两侧契约（IDE 侧严格正则、agent 侧原样回带），漂移即握手全败或校验失准；
 *  2. **HELLO 编解码**（[AgentProtocol.helloBody] / [AgentProtocol.parseHello]）：互逆 + **严格形态**
 *     （带空格、缺键、错序、大写十六进制、错长度、多余键一律解析失败——宽容解析正是「无 token 的
 *     旧形态也能过」的入口）；
 *  3. **token 比对**（[AgentProtocol.tokenMatches]）：**fail closed**——空期望值对空串也不匹配
 *     （否则「忘了下发 token」就变成「谁都能连」），异值不匹配。
 *
 * 会话侧（真 socket + 真事件链）的「未 HELLO 先 EVENT / 无 token / 错 token 均拒绝，正确 token 后
 * 正常收事件」见 [AgentSessionAuthTest]；跨侧（agent Java 侧）同形守卫见 [AgentProtocolSyncTest]。
 */
class AgentProtocolAuthTest {

    private val token = "0123456789abcdef0123456789abcdef"

    // ---------- ① token 生成 ----------

    @Test
    fun 每会话token随机且形态固定() {
        val a = AgentProtocol.newSessionToken()
        val b = AgentProtocol.newSessionToken()
        assertEquals("token 长度须等于协议常量", AgentProtocol.SESSION_TOKEN_HEX_LEN, a.length)
        assertEquals("token 应为 32 位十六进制", 32, a.length)
        assertEquals("常量应为字节数的 2 倍", AgentProtocol.SESSION_TOKEN_BYTES * 2, AgentProtocol.SESSION_TOKEN_HEX_LEN)
        assertTrue("token 只含小写十六进制字符：$a", Regex("[0-9a-f]{32}").matches(a))
        assertFalse("每会话一枚，两次生成不得相同", a == b)
    }

    /** 生成器的字符集不得漂移出 [0-9a-f]（大写或其它字符会让严格正则整批判失败 → 全量拒连）。 */
    @Test
    fun 生成器只产小写十六进制() {
        repeat(64) {
            val t = AgentProtocol.newSessionToken()
            assertTrue("第 $it 枚 token 形态不符：$t", Regex("[0-9a-f]{32}").matches(t))
        }
    }

    // ---------- ② HELLO 编解码 ----------

    @Test
    fun HELLO编解码互逆() {
        val body = AgentProtocol.helloBody(4321L, token)
        assertEquals("""{"pid":4321,"token":"$token"}""", body)
        val hello = AgentProtocol.parseHello(body)
        assertTrue("helloBody 与 parseHello 必须互逆", hello != null && hello.pid == 4321L && hello.token == token)
    }

    /**
     * 严格形态判据（**逐条都是拒连形态**）：两侧各自手写 JSON，宽容解析会把「非本插件进程的畸形帧」
     * 也当成握手请求放进来。判据只认一种字面形态：键序 pid→token、无空格、token 定长小写十六进制。
     */
    @Test
    fun HELLO严格形态_偏差一律判失败() {
        assertNull("带空格的旧形态（pid 后空格）", AgentProtocol.parseHello("""{"pid": 4321,"token":"$token"}"""))
        assertNull("缺 token 键（旧 agent 形态）", AgentProtocol.parseHello("""{"pid":4321}"""))
        assertNull("键序反了", AgentProtocol.parseHello("""{"token":"$token","pid":4321}"""))
        assertNull("多余键", AgentProtocol.parseHello("""{"pid":4321,"token":"$token","x":1}"""))
        assertNull("token 大写", AgentProtocol.parseHello("""{"pid":4321,"token":"${token.uppercase()}"}"""))
        assertNull("token 过短", AgentProtocol.parseHello("""{"pid":4321,"token":"${token.dropLast(1)}"}"""))
        assertNull("token 过长", AgentProtocol.parseHello("""{"pid":4321,"token":"${token}0"}"""))
        assertNull("token 非十六进制", AgentProtocol.parseHello("""{"pid":4321,"token":"${"z".repeat(32)}"}"""))
        assertNull("空 body", AgentProtocol.parseHello(""))
        assertNull("pid 非数字", AgentProtocol.parseHello("""{"pid":abc,"token":"$token"}"""))
        assertNull("整体形态不是 JSON", AgentProtocol.parseHello("pid=4321;token=$token"))
        // 正对照：同一判据对合法形态必须放行（否则上面十条「拒」可能只是判据恒假）
        assertTrue("合法形态必须解析成功", AgentProtocol.parseHello(AgentProtocol.helloBody(4321L, token)) != null)
    }

    // ---------- ③ token 比对（fail closed） ----------

    @Test
    fun token比对_空期望值一律不通过() {
        assertFalse("空期望 + 空回带不得匹配（否则不下发 token 就变成放行）", AgentProtocol.tokenMatches("", ""))
        assertFalse("空期望 + 任意回带不得匹配", AgentProtocol.tokenMatches("", token))
    }

    @Test
    fun token比对_同值通过异值不通过() {
        assertTrue("同值应匹配", AgentProtocol.tokenMatches(token, token))
        assertFalse("异值不得匹配", AgentProtocol.tokenMatches(token, "00000000000000000000000000000000"))
        assertFalse("前缀不得匹配", AgentProtocol.tokenMatches(token, token.dropLast(1)))
        assertFalse("后缀不得匹配", AgentProtocol.tokenMatches(token, token.drop(1)))
        assertFalse("大小写不同不得匹配", AgentProtocol.tokenMatches(token, token.uppercase()))
    }

    // ---------- ④ args 下发（token 随参数串到达目标 JVM） ----------

    @Test
    fun 参数串下发token键() {
        val args = AgentProtocol.agentArgs(53210, token = token)
        assertEquals("port=53210;logLevel=warn;stackFrames=24;token=$token", args)
        // 键序固定：agent 侧按 `k=v` 分号契约解析，token 列尾（既有键位置不变）
        assertEquals("token 须列尾（既有键序不变）", token, args.substringAfter("token="))
    }
}
