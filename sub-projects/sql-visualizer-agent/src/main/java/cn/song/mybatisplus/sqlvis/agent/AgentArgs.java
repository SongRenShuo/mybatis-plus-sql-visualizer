package cn.song.mybatisplus.sqlvis.agent;

/**
 * loadAgent 参数契约（§4.3 端口前置协商）：k=v 逗号分隔——
 * {@code port=53210;logLevel=warn;disable=0;stackFrames=24;token=<hex>}。外部配置文件兜底不实现（优先级低于 args，
 * 一期由 IDE 独占下发，杜绝多方写配置的竞争面）。
 *
 * <p>T-StackHoverUi：新增可选键 {@code stackFrames}（调用栈快照总帧数，钳位见
 * [AgentState#setStackMaxFrames]；缺省 24）。旧 IDE 不下发该键 → 缺省值兜底；未知键继续容忍。
 *
 * <p>SEC-01：新增键 {@code token}（每会话握手 token，IDE 侧 {@code AgentProtocol.newSessionToken()}
 * 生成的 32 位小写十六进制）。本类只负责**读进来**，由 {@code AgentMain} 转交 {@code EventBus} →
 * 发送线程，在 HELLO 帧里原样回带（{@code SenderLoop.helloBody}）；IDE 侧未通过校验前丢弃一切非
 * HELLO 帧。缺省空串（手工 {@code -javaagent} 兜底调试场景）——空 token 在 IDE 侧一律判握手失败，
 * 即「不下发 token = 连不上」，不做「无 token 放行」的兼容。
 */
public final class AgentArgs {

    private final int port;
    private final String logLevel;
    private final boolean startDisabled;
    private final int stackMaxFrames;
    private final String token;

    private AgentArgs(int port, String logLevel, boolean startDisabled, int stackMaxFrames, String token) {
        this.port = port;
        this.logLevel = logLevel;
        this.startDisabled = startDisabled;
        this.stackMaxFrames = stackMaxFrames;
        this.token = token;
    }

    public static AgentArgs parse(String raw) {
        int port = 0;
        String logLevel = "warn";
        boolean startDisabled = false;
        int stackMaxFrames = 24;
        String token = "";
        if (raw != null && !raw.isEmpty()) {
            // loadAgent 的 args 按 Agentmain（或 -javaagent）原样传入：分号/逗号都容忍
            String[] pairs = raw.replace(';', ',').split(",");
            for (String pair : pairs) {
                if (pair == null || pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                final String k;
                final String v;
                if (eq < 0) {
                    k = pair.trim();
                    v = "";
                } else {
                    k = pair.substring(0, eq).trim();
                    v = pair.substring(eq + 1).trim();
                }
                if ("port".equals(k)) {
                    try {
                        port = Integer.parseInt(v);
                    } catch (NumberFormatException ignore) {
                        // 非法端口留 0——install 处放弃挂载
                    }
                } else if ("logLevel".equals(k)) {
                    logLevel = v.isEmpty() ? "warn" : v;
                } else if ("disable".equals(k)) {
                    startDisabled = "1".equals(v) || "true".equalsIgnoreCase(v);
                } else if ("stackFrames".equals(k)) {
                    try {
                        stackMaxFrames = Integer.parseInt(v);
                    } catch (NumberFormatException ignore) {
                        // 非法值留缺省——AgentState 写入口会再钳位
                    }
                } else if ("token".equals(k)) {
                    // SEC-01：每会话握手 token（原样回带进 HELLO；IDE 侧严格比对，空串一律判失败）
                    token = v;
                }
            }
        }
        return new AgentArgs(port, logLevel, startDisabled, stackMaxFrames, token);
    }

    public int getPort() {
        return port;
    }

    public String getLogLevel() {
        return logLevel;
    }

    public boolean isStartDisabled() {
        return startDisabled;
    }

    public int getStackMaxFrames() {
        return stackMaxFrames;
    }

    /** SEC-01：每会话握手 token（缺省空串 = 未下发，HELLO 回带空串，IDE 侧判握手失败）。 */
    public String getToken() {
        return token;
    }
}
