package cn.song.mybatisplus.sqlvis.agent;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** [AgentArgs] 解析测试（§4.3 参数契约）。 */
public class AgentArgsTest {

    @Test
    public void 标准形态() {
        AgentArgs a = AgentArgs.parse("port=53210;logLevel=warn");
        assertEquals(53210, a.getPort());
        assertEquals("warn", a.getLogLevel());
        assertFalse(a.isStartDisabled());
    }

    @Test
    public void 逗号分隔与缺省() {
        AgentArgs a = AgentArgs.parse("port=123,logLevel=info,disable=true");
        assertEquals(123, a.getPort());
        assertEquals("info", a.getLogLevel());
        assertTrue(a.isStartDisabled());
    }

    @Test
    public void 无参缺省端口0放弃挂载() {
        assertEquals(0, AgentArgs.parse(null).getPort());
        assertEquals(0, AgentArgs.parse("").getPort());
        assertEquals(0, AgentArgs.parse("logLevel=warn").getPort());
    }

    @Test
    public void 非法端口容错() {
        assertEquals(0, AgentArgs.parse("port=abc").getPort());
        assertEquals(7, AgentArgs.parse("port=7,unknown=1").getPort());
    }

    /**
     * SEC-01：每会话握手 token 的读取——它是 HELLO 帧里回带给 IDE 侧的唯一认证凭据。
     *
     * <p>缺省空串（手工 {@code -javaagent} 兜底调试形态）：空 token 在 IDE 侧一律判握手失败，
     * 不做「无 token 放行」的兼容。
     */
    @Test
    public void 握手token读取与缺省() {
        final String token = "0123456789abcdef0123456789abcdef";
        AgentArgs a = AgentArgs.parse("port=53210;logLevel=warn;stackFrames=24;token=" + token);
        assertEquals("token 应原样读入（HELLO 回带用）", token, a.getToken());
        assertEquals("端口等既有键不受影响", 53210, a.getPort());
        assertEquals(24, a.getStackMaxFrames());
        // 逗号分隔同样容忍（与既有键同款）
        assertEquals(token, AgentArgs.parse("port=1,token=" + token).getToken());
        // 缺键/无参 → 空串（不猜、不复用其它键的值）
        assertEquals("", AgentArgs.parse("port=53210").getToken());
        assertEquals("", AgentArgs.parse(null).getToken());
        // 空值形态也读成空串（不得把 "token=" 当成某个默认 token）
        assertEquals("", AgentArgs.parse("port=53210;token=").getToken());
    }
}
