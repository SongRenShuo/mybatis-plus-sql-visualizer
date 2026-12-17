// T-SyncK2JMaster182：自 PluginCopies.java 拆出（Java 一文件一 public 类型约束——
// master 的 PluginCopies.kt 三个顶层类型按 k2j 拆件惯例各落一文件；D 代理前轮误降包私有导致
// config.UpdateSection / update.DynamicInstallSupport 的跨包消费编译必红，订正回 public）。
package cn.song.mybatisplus.visualizer.update;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;

/**
 * 磁盘上的一份「本插件」副本（T-MultiCopy T1）。
 *
 * <p>判据只有一条：**描述符里的 {@code <id>} 逐字等于 {@link UpdateSource#PLUGIN_ID}**——不按目录名猜
 * （{@code .backup-mybatis-beta1-20261205} 这类点号目录的目录形态与正常安装逐字相同，平台照常把它当插件加载，
 * 见计划 §2.3/§十）。</p>
 *
 * @param dir     副本目录（{@code plugins/} 的**直接子目录**，可能是点号开头）。
 * @param jar     携带描述符的那个 jar（{@code lib/} 下的 {@code *.jar}）；描述符来自目录根 {@code META-INF/plugin.xml} 时为 null。
 * @param version 描述符里的 {@code <version>}；缺失时为空串（id 已逐字匹配，仍算本插件副本）。
 */
public record PluginCopy(@NotNull Path dir, @Nullable Path jar, @NotNull String version) {
}
