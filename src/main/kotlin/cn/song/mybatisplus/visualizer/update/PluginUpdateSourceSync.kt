package cn.song.mybatisplus.visualizer.update

import com.intellij.openapi.diagnostic.Logger
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 平台「插件更新来源」记账同步（T-UpdateSource T1 / T6，计划 §2.2、§2.4、§五）。
 *
 * ## 为什么需要它
 *
 * IDEA 2025+ 给「每个插件从哪儿更新」立了一条显式记账，落盘在 `<config>/options/pluginUpdateSources.xml`。
 * 插件页的黄字「无法更新插件。请选择其安装来源以接收更新」只有**一个**判据
 *（`PluginUpdateSourceService.isMissingPluginUpdateSource` → `PluginUtils.isUpdateable && getPluginUpdateSourceId(id) == null`）：
 * 该文件里没有这个 pluginId 的条目。
 *
 * 平台只在两个时机补记：启动时的「来源初始化」活动（`PluginUpdateSourceInitializer`），以及它自己发起的
 * 更新检查（查到 Marketplace 有这个 id 才补）。本插件的自研安装器直接往 `plugins/` 写目录，**绕过平台的
 * 安装流程**，所以装完那一刻账本是空的 → 黄字出现，直到平台某次自愈（真机时间线：13:17 黄字 →
 * 13:42:59 平台自己写条目 → 13:44:22 落盘，见计划 §2.5）。
 *
 * 本类把「补账」变成安装收尾的一步：装完立刻写，不等平台时机（A 案）。写失败/服务缺失时再反射触发
 * 平台自己的初始化（C 案，T6）——两条都失败也不影响安装，只是回到「等平台自愈」。
 *
 * ## 反射面收敛
 *
 * `PluginUpdateSourceService` 在 `intellij.platform.ide.impl.jar` 且标 `@ApiStatus.Internal`——没有稳定
 * API，只能在 [ReflectiveSourceApi] 里全链反射：
 * - `getInstance()`：`@JvmStatic` 静态形态与 Kotlin `Companion` 字段形态都试（再退 `INSTANCE` 字段）；
 * - `PluginId`：`PluginId.getId(String)`（同为静态/Companion 两形态，末位退 `PluginId(String)` 构造器）；
 * - **造来源对象两形态并存**（T-SourceProbe262 T1）：旧形态是服务类上的
 *   `createMarketplacePluginUpdateSourceId()` / `createCustomRepositoryPluginUpdateSourceId(String)`；
 *   新形态是文件级门面 `PluginUpdateSourceServiceImplKt.createRepository(String)`（`public static`）。
 *   版本边界（逐版扫 `ide-impl.jar` 实测，非文档推断）：**2026.2 全线**（262.8665.258 / 262.9437.185 /
 *   262.10315.125 / 262.10968.63 / 262.11879.125 / 262.13037.15）服务类上两个 `create*` 都是
 *   **0 命中**，来源对象只由门面造；**2026.3**（263.7307.200）两种都在；**243** 连服务类都没有。
 *   **两者都要支持**，顺序是「旧 → 新 → 都没有才算无能力」——只认新形态会打断 263 与 243~262.1x，
 *   只认旧形态正是本单在 2026.2 全线失效的原因；
 * - `setPluginUpdateSourceId(PluginId, PluginUpdateSource)` 写；`getPluginUpdateSourceId(PluginId)` 读。
 *
 * 方法按**名字 + 参数个数**查找，不解析参数类型（`PluginId` / `PluginUpdateSource` 跨版本是类还是接口
 * 不必知道）。**服务类缺失 / 能力开关关闭 → [Outcome.Unavailable] / [Outcome.Unsupported]**；
 * 类在但对不上方法形态 → [Outcome.ProbeFailed]（带原因，见下）。读侧与写侧同为必需项
 *（`getPluginUpdateSourceId` 缺失时 `currentHost()` 恒 null，无法判「已登记」，等于每次安装都重写）。
 *
 * ## 失败语义
 *
 * 本类是**安装收尾的附加动作**：任何异常都收敛成 [Outcome]，绝不外抛（T2 的调用方据此不把安装判失败）。
 * 反射链的 `NoClassDefFoundError`（LinkageError）也在此收口——243 平台上「服务缺失」正是这个形态，
 * 让它逃出去会把「来源记账不支持」升级成「安装失败」。失败只记 `LOG.info`，同类失败一个会话只记一条
 *（[logOnce]），避免每次安装刷屏。
 *
 * ## 测试缝
 *
 * [apiFactory]（反射面探测，返回 [Probe]）与 [initializerInvoker]（T6 兜底）可注入，单测**不依赖真实
 * IDE 平台**：fake 探测覆盖「有服务 / 无服务 / 读抛 / 写抛」四态，另有 fake 平台类走真实反射链——
 * 其中包括**新旧两种来源工厂形态**、两者皆无、能力开关关闭四组契约守卫（T-SourceProbe262 T4：
 * 手写 fake 若只按旧契约长，平台一改就假绿，本单正是这么漏的）。
 * 调用方放后台线程即可（本类不做 EDT 判定，也不读写 UI）。
 */
object PluginUpdateSourceSync {

    private val LOG = Logger.getInstance(PluginUpdateSourceSync::class.java)

    /**
     * Marketplace 的更新来源 host：平台 `Repository(host=…)` 的原值（无尾斜杠，真机
     * `pluginUpdateSources.xml` 逐字如此）。未配自定义仓库时来源落这里（计划 §4.1）。
     */
    const val MARKETPLACE_HOST = "https://plugins.jetbrains.com/pluginManager"

    /** 自定义插件仓库 host 的系统属性（沙盒/内测仓库验证用；空白视为未设置）。 */
    const val REPO_HOST_PROPERTY = "mpvs.update.repo.host"

    /**
     * [apply] 的结果：调用方按态分流（成功 → 无黄字；不可用/不支持/探测失败 → T6 兜底已尝试过）。
     *
     * [Unavailable] 与 [ProbeFailed] 的区分是 T-SourceProbe262 的核心：2026.2 全线把
     * 「造来源对象」的工厂方法从服务类上撤掉了（改由 `PluginUpdateSourceServiceImplKt.createRepository`），
     * 旧代码据此判「平台没这个能力」，设置页就打
     * 「当前 IDE 版本不支持登记」——**把「我们对不上方法形态」说成了「平台没有能力」**。
     */
    sealed interface Outcome {

        /** 本次写入了来源记账，[host] 为写入值。 */
        data class Applied(val host: String) : Outcome

        /** 已有登记且与目标一致，未重复写入（平台只在值变化时落盘）。 */
        data class AlreadySet(val host: String) : Outcome

        /** 平台没有该服务（类缺失，如 243 及更早），无从记账——真「这个 IDE 版本不支持登记」。 */
        data object Unavailable : Outcome

        /**
         * 服务在，但平台自报能力关闭（静态 `isFunctionalitySupported()` 返回 false，T-SourceProbe262 T2）。
         *
         * 与 [Unavailable] 分开是为了日志能分辨「没找到」与「平台明确说不行」；UI 文案与
         * [Unavailable] 同档（都是「这个 IDE 版本不支持登记」），因为对用户而言结论一致。
         */
        data object Unsupported : Outcome

        /**
         * 服务在、能力开关没关，但反射面绑不上（实例 / `PluginId` / 读写方法 / 来源工厂对不上，
         * T-SourceProbe262 T1、T3）。
         *
         * 这是**我们**的探测问题，不是平台没有能力：UI 必须说「探测失败（详见 idea.log）」并允许重试，
         * 而不是打「不支持登记」把用户劝退。[reason] 同时进 `logOnce`（一句能定位到哪一步的话）。
         */
        data class ProbeFailed(val reason: String) : Outcome

        /** 平台有服务但读写失败（只记一条 info 日志，不影响安装）。 */
        data class Failed(val reason: String) : Outcome
    }

    /**
     * 反射面探测结果（T-SourceProbe262 T1 / T2）：把「卡在哪一步」带出来。
     *
     * 三档的语义边界：
     * - [Unavailable]：服务**类**缺失（243 及更早）——平台真没有这个服务；
     * - [Unsupported]：类在，但平台自报 `isFunctionalitySupported() == false`——平台明确说不行；
     * - [Failed]：类在、开关没关，但对不上实例/`PluginId`/读写方法/来源工厂——**我们的**探测失败。
     *
     * 这三档不能互相顶替：[Failed] 若被当成 [Unavailable] 报出去，就是本单修的那个假「不支持登记」。
     */
    internal sealed interface Probe {

        /** 绑定成功。 */
        data class Available(val api: SourceApi) : Probe

        /** 服务类缺失（[reason] 说明缺哪个类/为什么加载不到）。 */
        data class Unavailable(val reason: String) : Probe

        /** 平台自报能力关闭（[reason] 带方法名与返回值）。 */
        data class Unsupported(val reason: String) : Probe

        /** 绑定失败（[reason] 说明卡在哪一步）。 */
        data class Failed(val reason: String) : Probe
    }

    /**
     * 来源记账的反射面：生产实现是 [ReflectiveSourceApi]（真反射），单测注入 fake。
     *
     * 只有两个动作——读当前 host、写目标 host——因为 `PluginUpdateSource` 对象的构造
     *（Marketplace / 自定义仓库两种）是反射实现内部的事，调用方不必知道。
     */
    internal interface SourceApi {

        /** 已登记来源的 host；未登记或读不到 → null。 */
        fun currentHost(): String?

        /** 写入来源：host 等于 [MARKETPLACE_HOST] 时用 Marketplace 来源，否则用自定义仓库来源。 */
        fun setSource(host: String)
    }

    /** 测试缝：反射面探测（返回 [Probe.Unavailable] = 平台无该服务）。 */
    @Volatile
    internal var apiFactory: () -> Probe = { ReflectiveSourceApi.probe() }

    /** 测试缝：T6 兜底的实际动作（返回是否真的触发了平台初始化）。 */
    @Volatile
    internal var initializerInvoker: () -> Boolean = { ReflectiveSourceApi.triggerPlatformInitialization() }

    /** 一个会话内各类失败只记一条 info 的分类键。 */
    private val loggedCategories = ConcurrentHashMap.newKeySet<String>()

    /** T6 兜底一个会话只尝试一次（写失败可能反复发生，反复触发平台初始化会真的刷屏）。 */
    private val initializerAttempted = AtomicBoolean(false)

    /** 测试缝：还原默认反射面与一次性状态（跨用例隔离）。 */
    internal fun resetForTest() {
        apiFactory = { ReflectiveSourceApi.probe() }
        initializerInvoker = { ReflectiveSourceApi.triggerPlatformInitialization() }
        loggedCategories.clear()
        initializerAttempted.set(false)
    }

    /** 测试缝：T6 兜底是否已被本会话尝试过。 */
    internal fun initializerAttemptedForTest(): Boolean = initializerAttempted.get()

    /**
     * 把本插件的更新来源记账同步到平台（安装收尾调用，放后台线程）。
     *
     * @param preferredHost 目标 host；null/空白 → [MARKETPLACE_HOST]。默认取
     *   [configuredRepoHost]（系统属性 `mpvs.update.repo.host`）。
     * @return 各态之一；**不抛异常**。得到 [Outcome.Unavailable] / [Outcome.ProbeFailed] /
     *   [Outcome.Failed] 时已顺手尝试 T6 兜底（反射触发平台自己的来源初始化），但返回值仍是原语义，
     *   不因兜底成功而变成成功——兜底是异步联网动作，成功与否无从在调用点判定。
     *   [Outcome.Unsupported] 不触发兜底：平台自报能力关闭，惊动它的初始化器只会多一条无意义日志。
     */
    fun apply(preferredHost: String? = configuredRepoHost()): Outcome {
        val target = decideHost(preferredHost)
        val outcome = runCatching { sync(target) }.getOrElse { failure ->
            logOnce(KEY_APPLY, "plugin update source sync failed — ${reasonOf(failure)}")
            Outcome.Failed(reasonOf(failure))
        }
        if (outcome is Outcome.Failed || outcome is Outcome.Unavailable || outcome is Outcome.ProbeFailed) {
            enforcePlatformInitialization()
        }
        return outcome
    }

    /** 平台当前登记的来源 host（未登记/服务缺失/读失败 → null）。 */
    fun currentHost(): String? {
        val probe = runCatching { apiFactory() }.getOrElse { failure ->
            logOnce(KEY_PROBE, "plugin update source service probe failed — ${reasonOf(failure)}")
            return null
        }
        val api = (probe as? Probe.Available)?.api ?: return null
        return runCatching { api.currentHost() }.getOrElse { failure ->
            logOnce(KEY_READ, "read plugin update source failed — ${reasonOf(failure)}")
            null
        }
    }

    /**
     * 来源决策（纯函数，计划 T3）：自定义仓库 host 优先，空白回落 [MARKETPLACE_HOST]。
     *
     * 归一化只做两件事——去首尾空白、去尾斜杠：平台条目里 Marketplace 那条就是无尾斜杠形态，
     * 两边口径统一后「已登记」判定才不会因为用户多打一个 `/` 而每次重写。
     *
     * **保守策略（计划 §4.1）**：没配自定义仓库时不硬造 host，直接落 Marketplace——写一条平台
     * 查不到的来源，行为未取证（计划 P-1）。
     */
    internal fun decideHost(preferredHost: String?): String {
        val raw = preferredHost?.trim().orEmpty()
        if (raw.isEmpty()) return MARKETPLACE_HOST
        val stripped = raw.trimEnd('/')
        // 只剩 scheme 的畸形值（如 "https://"）当空白处理，别把 "https:" 写进账本
        return if (stripped.isEmpty() || stripped.endsWith(":")) MARKETPLACE_HOST else stripped
    }

    /** 自定义仓库 host（系统属性覆盖；空白/读取失败 → null = 未配置）。 */
    internal fun configuredRepoHost(): String? =
        runCatching { System.getProperty(REPO_HOST_PROPERTY) }.getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** host 等价判定（首尾空白/尾斜杠不计差异）；两侧都为空视为等价。 */
    internal fun sameHost(left: String?, right: String?): Boolean = normalizeHost(left) == normalizeHost(right)

    /**
     * T6 兜底：反射触发平台自己的来源初始化（`PluginUpdateSourceInitializer.initialize()` /
     * `enforceInitialization()`）。类缺失/方法缺失一律静默；一个会话只尝试一次。
     *
     * @return 是否真的调到了平台方法（单测在无平台环境下恒为 false，属预期）。
     */
    internal fun enforcePlatformInitialization(): Boolean {
        if (!initializerAttempted.compareAndSet(false, true)) return false
        val triggered = runCatching { initializerInvoker() }.getOrElse { failure ->
            logOnce(KEY_INITIALIZER, "platform update source initialization failed — ${reasonOf(failure)}")
            false
        }
        if (triggered) {
            LOG.info("platform update source initialization triggered as fallback")
        } else {
            logOnce(KEY_INITIALIZER_MISSING, "platform update source initializer unavailable — leave bookkeeping to the platform")
        }
        return triggered
    }

    // ---------- 内部实现 ----------

    private fun sync(target: String): Outcome {
        // 探测本身炸了（反射面实现缺陷，不该发生）：按「拿不到服务」收口，但原因照旧进日志
        val probe = runCatching { apiFactory() }.getOrElse { failure -> Probe.Unavailable(reasonOf(failure)) }
        val api = when (probe) {
            is Probe.Available -> probe.api
            is Probe.Unavailable -> {
                logOnce(
                    KEY_UNAVAILABLE,
                    "plugin update source service unavailable — ${probe.reason} — skip update source bookkeeping",
                )
                return Outcome.Unavailable
            }
            is Probe.Unsupported -> {
                logOnce(
                    KEY_UNSUPPORTED,
                    "plugin update source functionality not supported by this IDE build — ${probe.reason}" +
                        " — skip update source bookkeeping",
                )
                return Outcome.Unsupported
            }
            is Probe.Failed -> {
                // 这条是 T-SourceProbe262 的现场：平台把来源工厂撤了/换了形态时，
                // 日志必须说清卡在哪一步（此前这里只有一句无 detail 的 info）
                logOnce(
                    KEY_PROBE_FAILED,
                    "plugin update source probe failed — ${probe.reason} — skip update source bookkeeping",
                )
                return Outcome.ProbeFailed(probe.reason)
            }
        }

        val current = runCatching { api.currentHost() }.getOrElse { failure ->
            // 读不到就当「未登记」：宁可多写一次，也不要因为读侧坏了留着黄字
            logOnce(KEY_READ, "read plugin update source failed — ${reasonOf(failure)}")
            null
        }
        if (current != null && sameHost(current, target)) {
            LOG.info("plugin update source already set: $target")
            return Outcome.AlreadySet(target)
        }

        return runCatching { api.setSource(target) }.fold(
            onSuccess = {
                LOG.info("plugin update source set: $target (previous=${current ?: "<none>"})")
                Outcome.Applied(target)
            },
            onFailure = { failure ->
                logOnce(KEY_WRITE, "set plugin update source failed — ${reasonOf(failure)}")
                Outcome.Failed(reasonOf(failure))
            },
        )
    }

    private fun normalizeHost(host: String?): String? = host?.trim()?.trimEnd('/')

    /** 异常 → 一行原因（反射链先解包 `InvocationTargetException`，否则只剩一句 "null"）。 */
    private fun reasonOf(failure: Throwable): String {
        var cause = failure
        while (cause is InvocationTargetException && cause.targetException != null) {
            cause = cause.targetException
        }
        return cause.message?.takeIf { it.isNotBlank() } ?: cause.javaClass.simpleName
    }

    /** 同类失败一个会话只记一条（安装收尾会被反复调用，逐次 info 会刷屏）。 */
    private fun logOnce(category: String, message: String) {
        if (loggedCategories.add(category)) LOG.info(message)
    }

    private const val KEY_PROBE = "probe"
    private const val KEY_UNAVAILABLE = "unavailable"
    private const val KEY_UNSUPPORTED = "unsupported"
    private const val KEY_PROBE_FAILED = "probe-failed"
    private const val KEY_READ = "read"
    private const val KEY_WRITE = "write"
    private const val KEY_APPLY = "apply"
    private const val KEY_INITIALIZER = "initializer"
    private const val KEY_INITIALIZER_MISSING = "initializer-missing"
}

/**
 * [PluginUpdateSourceSync.SourceApi] 的反射实现（平台内部 API 唯一收口点，计划 T1）。
 *
 * 平台类/方法全按 FQN 与「名字 + 参数个数」查找，**不** import 任何
 * `com.intellij.openapi.updateSettings.impl.*` 类型——263 与后续版本的签名差异只需改本类一处。
 *
 * [probe] 返回 [PluginUpdateSourceSync.Probe]（带「卡在哪一步」的原因）；[create] 是它
 * 只取成功态的兼容入口（null = 拿不到反射面）。
 */
internal class ReflectiveSourceApi private constructor(
    private val service: Any,
    private val pluginId: Any,
    private val readMethod: Method,
    private val writeMethod: Method,
    private val sourceFactory: SourceFactory,
) : PluginUpdateSourceSync.SourceApi {

    override fun currentHost(): String? {
        val source = readMethod.invoke(service, pluginId) ?: return null
        return hostOf(source)
    }

    override fun setSource(host: String) {
        val source = sourceFactory.create(service, host)
            ?: throw IllegalStateException("平台未返回 PluginUpdateSource 实例（host=$host）")
        // 新形态只有一个工厂（createRepository(String)），marketplace 语义**不靠 host 字符串断言**：
        // 造出来先问平台（isMarketplace()），问不到才退回 host 等价判定（零劣化）。
        // 两者不一致只记 info、照写不误——平台账本记的就是 host，不写反而留黄字。
        if (sourceFactory is SourceFactory.Repository) {
            val byHost = PluginUpdateSourceSync.sameHost(host, PluginUpdateSourceSync.MARKETPLACE_HOST)
            val byPlatform = marketplaceVerdictOf(source)
            if (byPlatform != null && byPlatform != byHost) {
                LOG.info(
                    "plugin update source shape mismatch: host=$host platformSaysMarketplace=$byPlatform" +
                        " hostSaysMarketplace=$byHost — writing anyway",
                )
            }
        }
        writeMethod.invoke(service, pluginId, source)
    }

    /**
     * marketplace 语义判定（T1）：平台自报 `isMarketplace()` 优先，拿不到（方法缺失/抛异常）
     * 退回 [PluginUpdateSourceSync.sameHost] 的 host 等价判定。
     *
     * 抽成可测的单点，是为了钉住「新形态不许靠字符串比」这条——字符串兜底只允许作为**退路**。
     */
    internal fun isMarketplaceSource(source: Any, host: String): Boolean =
        marketplaceVerdictOf(source) ?: PluginUpdateSourceSync.sameHost(host, PluginUpdateSourceSync.MARKETPLACE_HOST)

    /** 平台自报的 marketplace 语义；方法缺失/抛异常 → null（= 平台没这条信息）。 */
    private fun marketplaceVerdictOf(source: Any): Boolean? =
        runCatching { source.javaClass.getMethod("isMarketplace").invoke(source) as? Boolean }.getOrNull()

    /** 来源对象的 host：优先 `getHost()`，退 `host` 字段，末位解析 `Repository(host=…)` 的 toString。 */
    private fun hostOf(source: Any): String? {
        runCatching { source.javaClass.getMethod("getHost").invoke(source) as? String }
            .getOrNull()?.let { return it }
        runCatching {
            source.javaClass.getDeclaredField("host").apply { isAccessible = true }.get(source) as? String
        }.getOrNull()?.let { return it }
        return HOST_IN_TO_STRING.find(source.toString())?.groupValues?.get(1)
    }

    /**
     * 造来源对象的平台形态（T-SourceProbe262 T1，两版并存）：
     *
     * - [Legacy]：`createMarketplacePluginUpdateSourceId()`(0) +
     *   `createCustomRepositoryPluginUpdateSourceId(String)`(1) 在**服务类**上
     *   （2026.3 / 263.7307.200 实测两种都有，走这条；更早平台版本的 `create*` 形态见
     *   T-UpdateSource 计划册取证——本单未逐版复扫，别把本行当取证读数）；
     * - [Repository]：**2026.2 全线**（262.8665.258 ~ 262.13037.15）服务类上两个 `create*` 都 0 命中，
     *   来源对象只由文件级门面 `PluginUpdateSourceServiceImplKt.createRepository(String)` 造
     *   （`public static`，`acc=0x0019`，反射直接 invoke，无需 `setAccessible`）。
     */
    private sealed interface SourceFactory {

        /** 按目标 host 造来源对象；返回 null = 平台没返回实例。 */
        fun create(service: Any, host: String): Any?

        class Legacy(
            private val createMarketplace: Method,
            private val createCustomRepository: Method,
        ) : SourceFactory {
            override fun create(service: Any, host: String): Any? =
                if (PluginUpdateSourceSync.sameHost(host, PluginUpdateSourceSync.MARKETPLACE_HOST)) {
                    createMarketplace.invoke(service)
                } else {
                    createCustomRepository.invoke(service, host)
                }
        }

        class Repository(private val createRepository: Method) : SourceFactory {
            override fun create(service: Any, host: String): Any? = createRepository.invoke(null, host)
        }
    }

    companion object {

        private val LOG = Logger.getInstance(ReflectiveSourceApi::class.java)

        /** 平台来源服务（`intellij.platform.ide.impl.jar`，`@ApiStatus.Internal`）。 */
        internal const val SERVICE_CLASS = "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceService"

        /**
         * 来源工厂门面（2026.2 全线的**唯一**来源工厂形态，`public static createRepository(String)`）。
         *
         * 是 `PluginUpdateSourceServiceImpl.kt` 编译出的文件门面类——**不是**服务类本身，
         * 所以必须单独按 FQN 找。
         */
        internal const val SERVICE_FACADE_CLASS =
            "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceServiceImplKt"

        /** 插件 id 类型（`PluginId.getId(String)` 造实例）。 */
        internal const val PLUGIN_ID_CLASS = "com.intellij.openapi.extensions.PluginId"

        /** 平台自己的来源初始化活动（T6 兜底）。 */
        internal const val INITIALIZER_CLASS =
            "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceInitializer"

        /** 真机日志里 `Repository(host=…)` 的 toString 形态（`hostOf` 末位兜底）。 */
        private val HOST_IN_TO_STRING = Regex("""host=([^,)\s]+)""")

        /**
         * 探测并绑定平台服务（T-SourceProbe262 T1 / T2），失败原因随结果带出。
         *
         * 顺序：服务类 → 能力开关 `isFunctionalitySupported()`（false 立刻收手）→ 实例 → `PluginId`
         * → 读写方法 → 来源工厂（旧形态 → 新形态）。
         *
         * @param serviceClassName 服务类 FQN（单测传 fake 平台类的名字，走**真实**反射链）
         * @param pluginIdClassName 插件 id 类 FQN（同上）
         * @param facadeClassName 来源工厂门面类 FQN（新形态；单测传 fake 门面类）
         */
        internal fun probe(
            serviceClassName: String = SERVICE_CLASS,
            pluginIdClassName: String = PLUGIN_ID_CLASS,
            facadeClassName: String = SERVICE_FACADE_CLASS,
        ): PluginUpdateSourceSync.Probe {
            val loader = ReflectiveSourceApi::class.java.classLoader
            val serviceClass = runCatching { Class.forName(serviceClassName, false, loader) }.getOrElse { failure ->
                // 类缺失 = 平台真没有这个服务（243 及更早，或 FQN 变了）——「不支持登记」档
                return PluginUpdateSourceSync.Probe.Unavailable("$serviceClassName 加载不到（${describe(failure)}）")
            }
            // 平台自报的能力开关（262.13 / 263 有）：false 就是平台明说不行，别再猜方法形态；
            // true 或缺失都继续往下探——**绝不许**因为工厂方法缺失在这里报「不支持」。
            if (functionalitySupported(serviceClass) == false) {
                return PluginUpdateSourceSync.Probe.Unsupported(
                    "$serviceClassName.isFunctionalitySupported() == false",
                )
            }
            val service = runCatching { instanceOf(serviceClass) }.getOrElse { failure ->
                return PluginUpdateSourceSync.Probe.Failed("$serviceClassName 取不到服务实例（${describe(failure)}）")
            } ?: return PluginUpdateSourceSync.Probe.Failed(
                "$serviceClassName 取不到服务实例（无静态 getInstance()/Companion/INSTANCE 字段）",
            )
            val pluginId = runCatching {
                pluginIdOf(pluginIdClassName, UpdateSource.PLUGIN_ID, loader)
            }.getOrElse { failure ->
                return PluginUpdateSourceSync.Probe.Failed("$pluginIdClassName 造不出插件 id（${describe(failure)}）")
            } ?: return PluginUpdateSourceSync.Probe.Failed(
                "$pluginIdClassName 造不出插件 id（无静态 getId(String)，也无 (String) 构造器）",
            )
            // 读写两件套同为必需项：读侧缺失就无法判「已登记」，等于每次安装都重写一遍
            val writeMethod = methodOf(serviceClass, "setPluginUpdateSourceId", 2)
                ?: return PluginUpdateSourceSync.Probe.Failed("$serviceClassName 缺 setPluginUpdateSourceId/2")
            val readMethod = methodOf(serviceClass, "getPluginUpdateSourceId", 1)
                ?: return PluginUpdateSourceSync.Probe.Failed("$serviceClassName 缺 getPluginUpdateSourceId/1")
            val factory = sourceFactoryOf(serviceClass, facadeClassName)
                ?: return PluginUpdateSourceSync.Probe.Failed(
                    "$serviceClassName 上无 createMarketplacePluginUpdateSourceId /" +
                        " createCustomRepositoryPluginUpdateSourceId，$facadeClassName 上也无" +
                        " createRepository(String) — 平台改过来源工厂形态，本插件这一版还不认识",
                )
            return PluginUpdateSourceSync.Probe.Available(
                ReflectiveSourceApi(service, pluginId, readMethod, writeMethod, factory),
            )
        }

        /**
         * 探测并绑定平台服务（兼容入口：只取成功态）。
         *
         * @return null = 拿不到反射面（真无能力**或**探测失败）；需要原因时用 [probe]
         */
        internal fun create(
            serviceClassName: String = SERVICE_CLASS,
            pluginIdClassName: String = PLUGIN_ID_CLASS,
            facadeClassName: String = SERVICE_FACADE_CLASS,
        ): PluginUpdateSourceSync.SourceApi? =
            (probe(serviceClassName, pluginIdClassName, facadeClassName) as? PluginUpdateSourceSync.Probe.Available)
                ?.api

        /**
         * T6 兜底：调用平台自己的来源初始化。先试静态 `initialize()` / `enforceInitialization()`，
         * 再试 `Companion` / `INSTANCE` 上的同名实例方法。类或方法缺失 → false（静默）。
         *
         * @param initializerClassName 初始化器类 FQN（单测传不存在的名字验「类缺失静默」，
         *   **不在单测里调真初始化器**——它会联网查 Marketplace）
         */
        internal fun triggerPlatformInitialization(
            initializerClassName: String = INITIALIZER_CLASS,
        ): Boolean = runCatching {
            val loader = ReflectiveSourceApi::class.java.classLoader
            val initializerClass = Class.forName(initializerClassName, false, loader)
            val instance = instanceOf(initializerClass)
            for (name in INITIALIZER_METHODS) {
                methodOf(initializerClass, name, 0, staticOnly = true)?.let {
                    it.invoke(null)
                    return@runCatching true
                }
                val holder = instance ?: continue
                methodOf(holder.javaClass, name, 0)?.let {
                    it.invoke(holder)
                    return@runCatching true
                }
            }
            false
        }.getOrElse { false }

        /** `initialize` 优先（幂等、平台常规入口），`enforceInitialization` 兜底（绕过「已初始化」短路）。 */
        private val INITIALIZER_METHODS = listOf("initialize", "enforceInitialization")

        /** 按名字 + 参数个数找方法（不解析参数类型，跨版本类/接口形态都能命中）。 */
        private fun methodOf(clazz: Class<*>, name: String, arity: Int, staticOnly: Boolean = false): Method? =
            clazz.methods.firstOrNull { candidate ->
                candidate.name == name && candidate.parameterCount == arity &&
                    (!staticOnly || Modifier.isStatic(candidate.modifiers))
            }

        /**
         * 平台能力开关（静态 `isFunctionalitySupported()`，262.13 / 263 实测有）。
         *
         * @return null = 平台没这个方法或调用失败（= 未知，继续按方法形态探测）
         */
        private fun functionalitySupported(serviceClass: Class<*>): Boolean? = runCatching {
            methodOf(serviceClass, "isFunctionalitySupported", 0, staticOnly = true)?.invoke(null) as? Boolean
        }.getOrNull()

        /**
         * 来源工厂探测（T1，顺序固定）：旧形态（服务类上的两个 `create*`，**两个都要在**）→
         * 新形态（文件门面 `createRepository(String)`，public static）→ null（真没有）。
         *
         * 顺序取「旧 → 新」：2026.3（263.7307.200）两种都在，走旧形态与历史行为逐字一致
         *（Marketplace 来源由平台工厂造，语义最准）；2026.2 全线只有新形态，自然落到门面分支。
         * 顺序不影响正确性，两条分支各自独立可测（T4 的 `FakePluginUpdateSourceService` 与
         * `FakeModernPluginUpdateSourceService` 就是为此存在的）。
         */
        private fun sourceFactoryOf(serviceClass: Class<*>, facadeClassName: String): SourceFactory? {
            val legacyMarketplace = methodOf(serviceClass, "createMarketplacePluginUpdateSourceId", 0)
            val legacyCustom = methodOf(serviceClass, "createCustomRepositoryPluginUpdateSourceId", 1)
            if (legacyMarketplace != null && legacyCustom != null) {
                return SourceFactory.Legacy(legacyMarketplace, legacyCustom)
            }
            val facade = runCatching {
                Class.forName(facadeClassName, false, ReflectiveSourceApi::class.java.classLoader)
            }.getOrNull() ?: return null
            val createRepository = stringRepositoryFactory(facade) ?: return null
            return SourceFactory.Repository(createRepository)
        }

        /**
         * 门面上的 `createRepository` —— **必须按参数类型挑 String 那个**，不能只按名字 + 个数。
         *
         * 真门面（`PluginUpdateSourceServiceImplKt`，262.11879.100 实测）有**两个** arity=1 的
         * `public static createRepository`：
         *   `createRepository(String): PluginUpdateSourceId`
         *   `createRepository(PluginUiModel): PluginUpdateSourceId`
         * `Class.getMethods()` 的返回顺序没有规范保证，只按「名字 + 参数个数」取 `firstOrNull` 会
         * 有概率绑到 `PluginUiModel` 那个，`invoke(null, host)` 直接抛
         * `IllegalArgumentException: argument type mismatch` —— 2026.2 上的来源写入会以「随机失败」
         * 的形态复现，比原 bug 更难查。
         *
         * 判据取「形参能接受 String」（`isAssignableFrom`），比死比 `== String::class.java` 宽容一档：
         * 平台若改成 `CharSequence` / `Object` 形参仍然可用，而 `PluginUiModel` 必然被排除。
         */
        private fun stringRepositoryFactory(facade: Class<*>): Method? =
            facade.methods.firstOrNull { candidate ->
                candidate.name == "createRepository" &&
                    candidate.parameterCount == 1 &&
                    Modifier.isStatic(candidate.modifiers) &&
                    candidate.parameterTypes[0].isAssignableFrom(String::class.java)
            }

        /** 异常 → 一行原因（反射链先解包 `InvocationTargetException`，否则只剩一句 "null"）。 */
        private fun describe(failure: Throwable): String {
            var cause = failure
            while (cause is InvocationTargetException && cause.targetException != null) {
                cause = cause.targetException
            }
            return cause.message?.takeIf { it.isNotBlank() } ?: cause.javaClass.simpleName
        }

        /** 服务/初始化器实例：静态 `getInstance()` → `Companion.getInstance()` → `INSTANCE` 字段。 */
        private fun instanceOf(clazz: Class<*>): Any? {
            methodOf(clazz, "getInstance", 0, staticOnly = true)?.let { return it.invoke(null) }
            clazz.fields.firstOrNull { it.name == "Companion" && Modifier.isStatic(it.modifiers) }?.let { field ->
                val companion = field.get(null) ?: return null
                methodOf(companion.javaClass, "getInstance", 0)?.let { return it.invoke(companion) }
            }
            clazz.fields.firstOrNull { it.name == "INSTANCE" && Modifier.isStatic(it.modifiers) }?.let { return it.get(null) }
            return null
        }

        /** `PluginId.getId(String)`：静态形态 → `Companion` 形态 → `PluginId(String)` 构造器。 */
        private fun pluginIdOf(className: String, pluginId: String, loader: ClassLoader?): Any? {
            val clazz = Class.forName(className, false, loader)
            methodOf(clazz, "getId", 1, staticOnly = true)?.let { return it.invoke(null, pluginId) }
            clazz.fields.firstOrNull { it.name == "Companion" && Modifier.isStatic(it.modifiers) }?.let { field ->
                val companion = field.get(null) ?: return null
                methodOf(companion.javaClass, "getId", 1)?.let { return it.invoke(companion, pluginId) }
            }
            clazz.constructors.firstOrNull { it.parameterCount == 1 && it.parameterTypes[0] == String::class.java }
                ?.let { return it.newInstance(pluginId) }
            return null
        }
    }
}
