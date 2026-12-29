// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/LaunchIdentity.kt 移植
package cn.song.mybatisplus.visualizer.log.agent;

import org.jetbrains.annotations.Nullable;

/**
 * T-LogLaunchIdentity：一次应用启动的身份对——<b>模块名 + 启动类</b>（纯数据，无平台/PSI 依赖）。
 *
 * <p>采集侧（IDE 侧）把「这次启动是谁」登记到会话上，随事件落到
 * {@code cn.song.mybatisplus.visualizer.log.LogSqlEntry} 的 {@code launchModuleName} / {@code launchMainClass}
 * 两字段；显示侧经 {@code LaunchIdentityKt.launchIdentityLabel} 产出 {@code 模块名#启动类简名}。
 * 两条字段都可缺：缺一半只显示已知的一半，都缺返回 null（不占位）。
 *
 * @param moduleName 启动类所在模块名（运行配置选定模块，缺失时按主类 PSI 反查）；未知 null
 * @param mainClass  启动类全限定名（FQN，如 {@code com.example.JoinDemoApplication}）；未知 null
 */
public record LaunchIdentity(
    /** 启动类所在模块名（运行配置选定模块，缺失时按主类 PSI 反查）；未知 null。 */
    @Nullable String moduleName,
    /** 启动类全限定名（FQN，如 {@code com.example.JoinDemoApplication}）；未知 null。 */
    @Nullable String mainClass
) {
}
