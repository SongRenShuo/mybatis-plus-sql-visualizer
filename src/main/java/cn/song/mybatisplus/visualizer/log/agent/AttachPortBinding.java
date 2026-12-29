// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/AgentSessionSupport.kt 移植
package cn.song.mybatisplus.visualizer.log.agent;

/**
 * SEC-01：attach 链的「端口 + 握手 token」登记（{@code AgentManager.attachPorts} 的值类型）。
 *
 * <p>为什么 token 必须与端口一起登记：attach 的一次性 {@code ServerSocket} 在 accept 后即关闭，agent 的
 * {@code SenderLoop} 仍对它无限重连；关再开时由 {@code AgentManager.resumeAttachPortIfHit} 原端口 re-bind 接住
 * 回连——此时<b>不能</b>重新生成 token（agent 手里的 args 是当初 attach 下发的那枚），必须沿用登记值，
 * 否则真回连会在 HELLO 校验处被全部拒掉（增强通道静默失效）。
 *
 * @param port  当初 attach 协商出的 loopback 端口
 * @param token 当初 attach 随 args 下发的那枚握手 token
 */
public record AttachPortBinding(
    /** 当初 attach 协商出的 loopback 端口。 */
    int port,
    /** 当初 attach 随 args 下发的那枚握手 token。 */
    String token
) {
}
