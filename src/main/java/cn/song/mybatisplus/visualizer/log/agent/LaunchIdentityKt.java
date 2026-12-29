// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/LaunchIdentity.kt 移植
package cn.song.mybatisplus.visualizer.log.agent;

import org.jetbrains.annotations.Nullable;

/**
 * T-LogLaunchIdentity：启动身份的纯函数门面（master 侧 {@code LaunchIdentity.kt} 的顶层函数，
 * {@code internal} → {@code public}）。
 */
public final class LaunchIdentityKt {

    private LaunchIdentityKt() {
    }

    /** 空白/纯空白一律按 null 归一（采集侧各来源字符串清洗共用）。 */
    @Nullable
    public static String cleanLaunchIdentityPart(@Nullable String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 采集侧归一（T-LogLaunchIdentity）：把三条来源（premain / processStarted / attach 命令行）拿到的
     * 原始模块名与主类 FQN 清洗成一个 {@link LaunchIdentity}。
     *
     * <p>两者清洗后皆空 → null（不产出一条「什么都没有」的身份，调用方据 null 走无身份路径）。
     * 只有一半有值 → 原样保留该一半（显示侧 {@link #launchIdentityLabel} 如实只显示已知的一半）。
     */
    @Nullable
    public static LaunchIdentity launchIdentityOf(@Nullable String moduleName, @Nullable String mainClass) {
        String module = cleanLaunchIdentityPart(moduleName);
        String main = cleanLaunchIdentityPart(mainClass);
        return (module == null && main == null) ? null : new LaunchIdentity(module, main);
    }

    /**
     * 启动类 FQN → 显示用简单类名（取最后一个 {@code .} 之后；内部类 {@code Outer$Inner} 原样保留 {@code $}）。
     * 空/空白返回 null——宁可不显示，不显示错的。
     */
    @Nullable
    public static String launchMainClassSimpleName(@Nullable String fqn) {
        String raw = cleanLaunchIdentityPart(fqn);
        if (raw == null) return null;
        int idx = raw.lastIndexOf('.');
        String simple = (idx < 0 ? raw : raw.substring(idx + 1)).trim();
        return simple.isEmpty() ? null : simple;
    }

    /**
     * T-LogLaunchIdentity：启动身份 → 显示串（{@code 模块名#启动类简名}）。
     *
     * <p>规则（宁可不显示，不显示错的；与 {@code mapperStatementLabel} 同精神）：
     * <ul>
     *   <li>两者都有 → {@code 模块名#主类简名}；</li>
     *   <li>只有主类 → {@code 主类简名}；只有模块 → {@code 模块名}（如实只显示已知的一半）；</li>
     *   <li>都没有 → null（不占位）。</li>
     * </ul>
     */
    @Nullable
    public static String launchIdentityLabel(@Nullable String moduleName, @Nullable String mainClass) {
        String module = cleanLaunchIdentityPart(moduleName);
        String main = launchMainClassSimpleName(mainClass);
        if (module != null && main != null) return module + "#" + main;
        if (main != null) return main;
        if (module != null) return module;
        return null;
    }
}
