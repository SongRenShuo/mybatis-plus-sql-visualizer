package cn.song.mybatisplus.visualizer.update

/**
 * 更新来源策略（T-ChannelBridge T1，计划 §二 §五 T1）。
 *
 * ## 为什么需要一层策略
 *
 * 平台给每个插件只留**一条**「更新来源」记账，且来源之间不能串
 *（`PluginUpdateSource.canInstallUpdatesFrom`：`marketplace↔marketplace`、`nightly↔nightly`、
 * 同一自定义 host↔同一 host）。自研安装器原先按「自定义仓库可达就用它」把这条账写成了 Gitee，
 * 于是 Marketplace 的正式版在平台判定层就被排除——内测用户永远收不到正式版更新
 *（真值表读数见计划 §2.7 V1：GITEE 行只有自己那一列 YES）。
 *
 * 所以来源必须**恒写 Marketplace**：正式版交给平台推，`-beta.N` 交给自研更新器
 *（[UpdateSource] / [PluginUpdateRunner]）。本类只做这一条决策，且决策结果与「怎么写」解耦——
 * 调用方拿到 `null` 即表示「Marketplace 语义」，必须由
 * [PluginUpdateSourceSync] 内部走 `createMarketplacePluginUpdateSourceId()`，**不许拼 host 字符串**
 *（计划 §八第一条：写死 host 会让企业内网镜像 `idea.plugins.host` 指向错误地址）。
 *
 * ## 默认路径零网络
 *
 * 旧决策每次安装都 HEAD 一次 Gitee（`UpdateSourceHosts.reachable`）。默认策略（[MARKETPLACE]）下
 * 本类**根本不调用** [UpdateSourceHosts.reachable]——可达性只对 [CUSTOM] 有意义，而 [CUSTOM] 是
 * 显式 opt-in 的兼容档（老行为回滚开关，计划 §九「回滚：一行开关切回 custom」）。
 *
 * ## 取值与覆盖：只认系统属性，不做设置项
 *
 * - [MARKETPLACE]（默认）：目标 = Marketplace；
 * - [CUSTOM]：目标 = [UpdateSourceHosts.REPO_URL]，**仅当可达**，不可达回落 Marketplace
 *  （写一条平台查不到的来源，行为未取证，见 [UpdateSourceHosts] 类 KDoc）；
 * - 只由系统属性 [POLICY_PROPERTY] 决定：**不做设置项、不做持久化、不进 UI**（计划 §十二 M8）——
 *   「只想待在内测、不要正式版」不是产品需求（本单要的恰恰是内测用户也能收到正式版），
 *   所以不给用户这个开关；`custom` 只服务两个场景：内网/离线部署（市场不可达，内测仓库是唯一通道）
 *   与沙盒验证，都通过 `-D` 属性配置，与 `mpvs.update.manifest.url` 等既有属性同源；
 * - 空白/未知取值一律按 Marketplace 处理（保守：默认档永远不会把用户锁进排他通道）。
 */
object UpdateSourcePolicy {

    /** 策略值：来源恒写 Marketplace（默认，计划 §四 A 案）。 */
    const val MARKETPLACE = "marketplace"

    /**
     * 策略值：来源写自研内测仓库（[UpdateSourceHosts.REPO_URL]，仅当可达）。
     *
     * 保留它是为了**回滚与内网部署**（计划 §九）：企业内网把内测仓库当作唯一通道时切这一档，行为与
     * T-ChannelBridge 之前逐字一致。它不是产品默认值——默认档选它就会复现「收不到市场更新」。
     */
    const val CUSTOM = "custom"

    /** 策略覆盖系统属性（沙盒/内网/验证用；空白视为未设置）。 */
    const val POLICY_PROPERTY = "mpvs.update.source"

    /**
     * 市场双源探测开关的系统属性（内网/离线部署可关；空白、未知值一律视为开）。
     *
     * 为什么不是设置项：它和 [POLICY_PROPERTY] 服务同一类场景（内网/离线），而那个已经是属性了；
     * 再加一个用户可见开关，就是用两套机制表达同一件事（与 §十二 M8 同一口径）。
     */
    const val PROBE_PROPERTY = "mpvs.update.probe"

    /** [PROBE_PROPERTY] 的「关闭」取值（大小写不敏感）。 */
    private val PROBE_OFF_VALUES = setOf("false", "0", "off", "no")

    /**
     * 决策结果：只有两态——Marketplace 语义，或某个自定义仓库 host。
     *
     * [Marketplace] 刻意**不携带 host**：携带就等于给了调用方写死字符串的机会。
     */
    sealed interface Target {

        /** 走平台 Marketplace 来源（`createMarketplacePluginUpdateSourceId()`）。 */
        data object Marketplace : Target

        /** 走自定义仓库来源（[host] 已通过可达性预检）。 */
        data class Custom(val host: String) : Target
    }

    /**
     * 当前生效策略：系统属性 > 默认 [MARKETPLACE]。
     *
     * 刻意**不读 [cn.song.mybatisplus.visualizer.config.PluginSettings]**：这是部署形态，不是用户偏好。
     */
    fun policy(): String = normalize(System.getProperty(POLICY_PROPERTY)) ?: MARKETPLACE

    /**
     * 市场双源探测是否开启（默认开）。
     *
     * 只有显式的 `false` / `0` / `off` / `no` 才关，空白与未知值一律按开：探测本身失败会静默降级成
     * 纯 Gitee 通道（[cn.song.mybatisplus.visualizer.update.MarketplaceUpdateProbe] 失败语义），
     * 所以「多探一次」的最坏后果只是一次注定失败的超时，而「少探一次」的后果是内测用户看不到正式版。
     */
    fun probeEnabled(): Boolean {
        val raw = System.getProperty(PROBE_PROPERTY)?.trim()?.lowercase() ?: return true
        if (raw.isEmpty()) return true
        return raw !in PROBE_OFF_VALUES
    }

    /**
     * 来源决策（纯函数，表驱动单测覆盖）：只有 [CUSTOM] 且目标 host 可达才返回 [Target.Custom]。
     *
     * @param policy 策略原文（大小写/空白不敏感；null、空白、未知值 → [Target.Marketplace]）
     * @param reachable 可达性预检；**只有 custom 分支会调用**（默认档零网络，见类 KDoc）
     */
    fun decide(policy: String?, reachable: (String) -> Boolean = { url -> UpdateSourceHosts.reachable(url) }): Target {
        if (normalize(policy) != CUSTOM) return Target.Marketplace
        val host = UpdateSourceHosts.REPO_URL
        // 预检自己抛异常也按不可达收口：安装收尾不能让一次 HEAD 把安装判失败
        return if (runCatching { reachable(host) }.getOrDefault(false)) Target.Custom(host) else Target.Marketplace
    }

    /**
     * 安装收尾要传给 [PluginUpdateSourceSync.apply] 的 host：`null` = Marketplace 语义
     *（[PluginUpdateSourceSync.decideHost] 对 null 的既有语义，计划 §五 T1）。
     *
     * 默认策略下**不触网**——这是 T2 的硬要求（旧实现每次安装都 HEAD 一次 Gitee）。
     */
    fun targetHostForInstall(reachable: (String) -> Boolean = { url -> UpdateSourceHosts.reachable(url) }): String? =
        when (val target = decide(policy(), reachable)) {
            Target.Marketplace -> null
            is Target.Custom -> target.host
        }

    /** 归一化策略值：去空白 + 小写；空白 → null（视为未设置）。 */
    internal fun normalize(policy: String?): String? =
        policy?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
}
