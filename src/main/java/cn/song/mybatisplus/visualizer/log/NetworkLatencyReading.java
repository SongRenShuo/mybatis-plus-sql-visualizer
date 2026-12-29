// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/NetworkLatencyAttribution.kt 移植
package cn.song.mybatisplus.visualizer.log;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * T-SlowQueryNetAttribution T1（BB-0009）：网络基线读数（master 侧 {@code data class NetworkLatencyReading}，
 * 与 {@link NetworkLatencyAttribution} 同文件声明——按 k2j 既定形态拆独立文件）。
 *
 * @param endpoint     端点键 {@code host:port}（{@link NetworkLatencyAttribution#endpointKey} 产出，含端口规范化）
 * @param latestRttMs  最近一次探测的 RTT（ms）；null = 探测失败/超时
 * @param baselineRttMs 样本环内成功样本的最小值（基线）；null = 无成功样本
 * @param sampledAtMs  最近一次探测的时刻（{@code System.currentTimeMillis}）
 * @param isLocal      该端点是否本机（{@link NetworkLatencyAttribution#isLocalHost}）
 */
public record NetworkLatencyReading(
    /** 端点键 {@code host:port}（{@link NetworkLatencyAttribution#endpointKey} 产出，含端口规范化）。 */
    @NotNull String endpoint,
    /** 最近一次探测的 RTT（ms）；null = 探测失败/超时。 */
    @Nullable Long latestRttMs,
    /** 样本环内成功样本的最小值（基线）；null = 无成功样本。 */
    @Nullable Long baselineRttMs,
    /** 最近一次探测的时刻（{@code System.currentTimeMillis}）。 */
    long sampledAtMs,
    /** 该端点是否本机（{@link NetworkLatencyAttribution#isLocalHost}）。 */
    boolean isLocal
) {
}
