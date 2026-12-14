package cn.song.mybatisplus.visualizer.update;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 更新来源策略（T-ChannelBridge T1，计划 §二 §五 T1）。
 *
 * <h2>为什么需要一层策略</h2>
 *
 * <p>平台给每个插件只留**一条**「更新来源」记账，且来源之间不能串
 * （{@code PluginUpdateSource.canInstallUpdatesFrom}：{@code marketplace↔marketplace}、{@code nightly↔nightly}、
 * 同一自定义 host↔同一 host）。自研安装器原先按「自定义仓库可达就用它」把这条账写成了 Gitee，
 * 于是 Marketplace 的正式版在平台判定层就被排除——内测用户永远收不到正式版更新
 * （真值表读数见计划 §2.7 V1：GITEE 行只有自己那一列 YES）。</p>
 *
 * <p>所以来源必须**恒写 Marketplace**：正式版交给平台推，{@code -beta.N} 交给自研更新器
 * （{@link UpdateSource} / {@link PluginUpdateRunner}）。本类只做这一条决策，且决策结果与「怎么写」解耦——
 * 调用方拿到 {@code null} 即表示「Marketplace 语义」，必须由
 * {@link PluginUpdateSourceSync} 内部走 {@code createMarketplacePluginUpdateSourceId()}，**不许拼 host 字符串**
 * （计划 §八第一条：写死 host 会让企业内网镜像 {@code idea.plugins.host} 指向错误地址）。</p>
 *
 * <h2>默认路径零网络</h2>
 *
 * <p>旧决策每次安装都 HEAD 一次 Gitee（{@link UpdateSourceHosts#reachable}）。默认策略（{@link #MARKETPLACE}）下
 * 本类**根本不调用** {@link UpdateSourceHosts#reachable}——可达性只对 {@link #CUSTOM} 有意义，而 {@link #CUSTOM} 是
 * 显式 opt-in 的兼容档（老行为回滚开关，计划 §九「回滚：一行开关切回 custom」）。</p>
 *
 * <h2>取值与覆盖：只认系统属性，不做设置项</h2>
 *
 * <ul>
 * - {@link #MARKETPLACE}（默认）：目标 = Marketplace；
 * - {@link #CUSTOM}：目标 = {@link UpdateSourceHosts#REPO_URL}，**仅当可达**，不可达回落 Marketplace
 *   （写一条平台查不到的来源，行为未取证，见 {@link UpdateSourceHosts} 类 KDoc）；
 * - 只由系统属性 {@link #POLICY_PROPERTY} 决定：**不做设置项、不做持久化、不进 UI**（计划 §十二 M8）——
 *   「只想待在内测、不要正式版」不是产品需求（本单要的恰恰是内测用户也能收到正式版），
 *   所以不给用户这个开关；{@code custom} 只服务两个场景：内网/离线部署（市场不可达，内测仓库是唯一通道）
 *   与沙盒验证，都通过 {@code -D} 属性配置，与 {@code mpvs.update.manifest.url} 等既有属性同源；
 * - 空白/未知取值一律按 Marketplace 处理（保守：默认档永远不会把用户锁进排他通道）。
 * </ul>
 */
public final class UpdateSourcePolicy {

    private UpdateSourcePolicy() {
    }

    /** 策略值：来源恒写 Marketplace（默认，计划 §四 A 案）。 */
    public static final String MARKETPLACE = "marketplace";

    /**
     * 策略值：来源写自研内测仓库（{@link UpdateSourceHosts#REPO_URL}，仅当可达）。
     *
     * <p>保留它是为了**回滚与内网部署**（计划 §九）：企业内网把内测仓库当作唯一通道时切这一档，行为与
     * T-ChannelBridge 之前逐字一致。它不是产品默认值——默认档选它就会复现「收不到市场更新」。</p>
     */
    public static final String CUSTOM = "custom";

    /** 策略覆盖系统属性（沙盒/内网/验证用；空白视为未设置）。 */
    public static final String POLICY_PROPERTY = "mpvs.update.source";

    /**
     * 市场双源探测开关的系统属性（内网/离线部署可关；空白、未知值一律视为开）。
     *
     * <p>为什么不是设置项：它和 {@link #POLICY_PROPERTY} 服务同一类场景（内网/离线），而那个已经是属性了；
     * 再加一个用户可见开关，就是用两套机制表达同一件事（与 §十二 M8 同一口径）。</p>
     */
    public static final String PROBE_PROPERTY = "mpvs.update.probe";

    /** {@link #PROBE_PROPERTY} 的「关闭」取值（大小写不敏感）。 */
    private static final java.util.Set<String> PROBE_OFF_VALUES = java.util.Set.of("false", "0", "off", "no");

    /** 默认可达性预检实现（安装收尾不触网，只有 custom 分支会用到）。 */
    private static final java.util.function.Predicate<String> DEFAULT_REACHABLE = url -> UpdateSourceHosts.reachable(url);

    /**
     * 决策结果：只有两态——Marketplace 语义，或某个自定义仓库 host。
     *
     * <p>{@code Marketplace} 刻意**不携带 host**：携带就等于给了调用方写死字符串的机会。</p>
     */
    public sealed interface Target permits Marketplace, Custom {
    }

    /** 走平台 Marketplace 来源（{@code createMarketplacePluginUpdateSourceId()}）。 */
    public static final class Marketplace implements Target {

        public static final Marketplace INSTANCE = new Marketplace();

        private Marketplace() {
        }
    }

    /** 走自定义仓库来源（{@code host()} 已通过可达性预检）。 */
    public record Custom(@NotNull String host) implements Target {
    }

    /**
     * 当前生效策略：系统属性 &gt; 默认 {@link #MARKETPLACE}。
     *
     * <p>刻意**不读 {@code cn.song.mybatisplus.visualizer.config.PluginSettings}**：这是部署形态，不是用户偏好。</p>
     */
    @NotNull
    public static String policy() {
        String normalized = normalize(System.getProperty(POLICY_PROPERTY));
        return normalized != null ? normalized : MARKETPLACE;
    }

    /**
     * 市场双源探测是否开启（默认开）。
     *
     * <p>只有显式的 {@code false} / {@code 0} / {@code off} / {@code no} 才关，空白与未知值一律按开：探测本身失败会静默降级成
     * 纯 Gitee 通道（{@link MarketplaceUpdateProbe} 失败语义），
     * 所以「多探一次」的最坏后果只是一次注定失败的超时，而「少探一次」的后果是内测用户看不到正式版。</p>
     */
    public static boolean probeEnabled() {
        String raw = System.getProperty(PROBE_PROPERTY);
        if (raw == null) return true;
        String trimmed = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (trimmed.isEmpty()) return true;
        return !PROBE_OFF_VALUES.contains(trimmed);
    }

    /**
     * 来源决策（纯函数，表驱动单测覆盖）：只有 {@link #CUSTOM} 且目标 host 可达才返回 {@link Target.Custom}。
     *
     * @param policy 策略原文（大小写/空白不敏感；null、空白、未知值 → {@link Target.Marketplace}）
     * @param reachable 可达性预检；**只有 custom 分支会调用**（默认档零网络，见类 KDoc）
     */
    @NotNull
    public static Target decide(@Nullable String policy, @NotNull java.util.function.Predicate<String> reachable) {
        if (!CUSTOM.equals(normalize(policy))) return Marketplace.INSTANCE;
        String host = UpdateSourceHosts.REPO_URL;
        // 预检自己抛异常也按不可达收口：安装收尾不能让一次 HEAD 把安装判失败
        boolean ok;
        try {
            ok = reachable.test(host);
        } catch (Exception e) {
            ok = false;
        }
        return ok ? new Custom(host) : Marketplace.INSTANCE;
    }

    /** {@link #decide(String, Predicate)} 的默认预检重载（与 Kotlin 默认参数同形）。 */
    @NotNull
    public static Target decide(@Nullable String policy) {
        return decide(policy, DEFAULT_REACHABLE);
    }

    /**
     * 安装收尾要传给 {@link PluginUpdateSourceSync#apply} 的 host：{@code null} = Marketplace 语义
     * （{@link PluginUpdateSourceSync#decideHost} 对 null 的既有语义，计划 §五 T1）。
     *
     * <p>默认策略下**不触网**——这是 T2 的硬要求（旧实现每次安装都 HEAD 一次 Gitee）。</p>
     */
    @Nullable
    public static String targetHostForInstall(@NotNull java.util.function.Predicate<String> reachable) {
        Target target = decide(policy(), reachable);
        if (target instanceof Custom custom) {
            return custom.host();
        }
        return null;
    }

    /** {@link #targetHostForInstall(Predicate)} 的默认预检重载（与 Kotlin 默认参数同形）。 */
    @Nullable
    public static String targetHostForInstall() {
        return targetHostForInstall(DEFAULT_REACHABLE);
    }

    /** 归一化策略值：去空白 + 小写；空白 → null（视为未设置）。 */
    @Nullable
    static String normalize(@Nullable String policy) {
        if (policy == null) return null;
        String trimmed = policy.trim().toLowerCase(java.util.Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }
}
