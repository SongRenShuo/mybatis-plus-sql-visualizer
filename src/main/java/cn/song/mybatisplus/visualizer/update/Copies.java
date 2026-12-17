// T-SyncK2JMaster182：自 PluginCopies.java 拆出（Java 一文件一 public 类型约束——
// master 的 PluginCopies.kt 三个顶层类型按 k2j 拆件惯例各落一文件；D 代理前轮误降包私有导致
// config.UpdateSection / update.DynamicInstallSupport 的跨包消费编译必红，订正回 public）。
package cn.song.mybatisplus.visualizer.update;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;

/**
 * 一次副本体检的结果（T-MultiCopy T1）。
 *
 * <p>纯 Java 记录 + 派生只读属性（Kotlin data class 的 {@code get()} 计算属性在此展开为方法）。
 * master 侧为公开 data class（UpdateSection 跨包消费）——k2j 前轮误降包私有导致
 * {@code config.UpdateSection} 的跨包 import 编译必红（2026-12-15 接力代理 javac 实证），
 * 订正回 public。</p>
 *
 * @param formal 目录名恰为 {@link UpdateSource#INSTALL_DIR_NAME} 的那一份（平台惯例的正式安装目录）。
 * @param others 其余全部命中项——正是「同 id 多副本」的元凶集合。
 */
public record Copies(@Nullable PluginCopy formal, @NotNull List<PluginCopy> others) {

    /** 多副本现场：{@code others} 非空即为「同 id 多副本」（正式目录在不在都算）。 */
    public boolean hasDuplicates() {
        return !others.isEmpty();
    }

    /** 正式目录缺失但插件仍在跑（真机 13:04/13:16 那两次加载只能来自 {@code .backup-*}）。 */
    public boolean formalMissingButOthersPresent() {
        return formal == null && !others.isEmpty();
    }
}
