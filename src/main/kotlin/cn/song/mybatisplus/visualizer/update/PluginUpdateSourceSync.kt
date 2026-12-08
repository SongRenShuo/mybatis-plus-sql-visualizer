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
 * - `createMarketplacePluginUpdateSourceId()` / `createCustomRepositoryPluginUpdateSourceId(String)` 造来源对象；
 * - `setPluginUpdateSourceId(PluginId, PluginUpdateSource)` 写；`getPluginUpdateSourceId(PluginId)` 读。
 *
 * 方法按**名字 + 参数个数**查找，不解析参数类型（`PluginId` / `PluginUpdateSource` 跨版本是类还是接口
 * 不必知道）。**类缺失/方法缺失 → 返回 null**（= [Outcome.Unavailable]）。读侧缺失**不**视为不可用：
 * 此时 `currentHost()` 恒为 null（每次安装都写一遍），写侧仍在——目标是「黄字消失」，不是「少写一次」。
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
 * [apiFactory]（反射面）与 [initializerInvoker]（T6 兜底）可注入，单测**不依赖真实 IDE 平台**：
 * fake 反射面覆盖「有服务 / 无服务 / 读抛 / 写抛」四态，另有 fake 平台类走真实反射链。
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

    /** [apply] 的结果：调用方按四态分流（成功 → 无黄字；不可用/失败 → T6 兜底已尝试过）。 */
    sealed interface Outcome {

        /** 本次写入了来源记账，[host] 为写入值。 */
        data class Applied(val host: String) : Outcome

        /** 已有登记且与目标一致，未重复写入（平台只在值变化时落盘）。 */
        data class AlreadySet(val host: String) : Outcome

        /** 平台没有该服务（如 243 平台），无从记账。 */
        data object Unavailable : Outcome

        /** 平台有服务但读写失败（只记一条 info 日志，不影响安装）。 */
        data class Failed(val reason: String) : Outcome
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

    /** 测试缝：反射面工厂（返回 null = 平台无该服务）。 */
    @Volatile
    internal var apiFactory: () -> SourceApi? = { ReflectiveSourceApi.create() }

    /** 测试缝：T6 兜底的实际动作（返回是否真的触发了平台初始化）。 */
    @Volatile
    internal var initializerInvoker: () -> Boolean = { ReflectiveSourceApi.triggerPlatformInitialization() }

    /** 一个会话内各类失败只记一条 info 的分类键。 */
    private val loggedCategories = ConcurrentHashMap.newKeySet<String>()

    /** T6 兜底一个会话只尝试一次（写失败可能反复发生，反复触发平台初始化会真的刷屏）。 */
    private val initializerAttempted = AtomicBoolean(false)

    /** 测试缝：还原默认反射面与一次性状态（跨用例隔离）。 */
    internal fun resetForTest() {
        apiFactory = { ReflectiveSourceApi.create() }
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
     * @return 四态之一；**不抛异常**。得到 [Outcome.Unavailable] / [Outcome.Failed] 时已顺手尝试
     *   T6 兜底（反射触发平台自己的来源初始化），但返回值仍是原语义，不因兜底成功而变成成功——
     *   兜底是异步联网动作，成功与否无从在调用点判定。
     */
    fun apply(preferredHost: String? = configuredRepoHost()): Outcome {
        val target = decideHost(preferredHost)
        val outcome = runCatching { sync(target) }.getOrElse { failure ->
            logOnce(KEY_APPLY, "plugin update source sync failed — ${reasonOf(failure)}")
            Outcome.Failed(reasonOf(failure))
        }
        if (outcome is Outcome.Failed || outcome is Outcome.Unavailable) {
            enforcePlatformInitialization()
        }
        return outcome
    }

    /** 平台当前登记的来源 host（未登记/服务缺失/读失败 → null）。 */
    fun currentHost(): String? {
        val api = runCatching { apiFactory() }.getOrElse { failure ->
            logOnce(KEY_PROBE, "plugin update source service probe failed — ${reasonOf(failure)}")
            null
        } ?: return null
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
        val probe = runCatching { apiFactory() }
        val api = probe.getOrNull()
        if (api == null) {
            val detail = probe.exceptionOrNull()?.let { " — ${reasonOf(it)}" }.orEmpty()
            logOnce(KEY_UNAVAILABLE, "plugin update source service unavailable$detail — skip update source bookkeeping")
            return Outcome.Unavailable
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
 * [create] 返回 null 表示「平台没有这个能力」（类缺失、`getInstance()` 取不到实例、
 * 或写侧三个方法缺失），调用方据此返回 [PluginUpdateSourceSync.Outcome.Unavailable]。
 */
internal class ReflectiveSourceApi private constructor(
    private val service: Any,
    private val pluginId: Any,
    private val readMethod: Method?,
    private val writeMethod: Method,
    private val createMarketplace: Method,
    private val createCustomRepository: Method,
) : PluginUpdateSourceSync.SourceApi {

    override fun currentHost(): String? {
        val read = readMethod ?: return null
        val source = read.invoke(service, pluginId) ?: return null
        return hostOf(source)
    }

    override fun setSource(host: String) {
        val source = if (PluginUpdateSourceSync.sameHost(host, PluginUpdateSourceSync.MARKETPLACE_HOST)) {
            createMarketplace.invoke(service)
        } else {
            createCustomRepository.invoke(service, host)
        } ?: throw IllegalStateException("平台未返回 PluginUpdateSource 实例（host=$host）")
        writeMethod.invoke(service, pluginId, source)
    }

    /** 来源对象的 host：优先 `getHost()`，退 `host` 字段，末位解析 `Repository(host=…)` 的 toString。 */
    private fun hostOf(source: Any): String? {
        runCatching { source.javaClass.getMethod("getHost").invoke(source) as? String }
            .getOrNull()?.let { return it }
        runCatching {
            source.javaClass.getDeclaredField("host").apply { isAccessible = true }.get(source) as? String
        }.getOrNull()?.let { return it }
        return HOST_IN_TO_STRING.find(source.toString())?.groupValues?.get(1)
    }

    companion object {

        /** 平台来源服务（`intellij.platform.ide.impl.jar`，`@ApiStatus.Internal`）。 */
        internal const val SERVICE_CLASS = "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceService"

        /** 插件 id 类型（`PluginId.getId(String)` 造实例）。 */
        internal const val PLUGIN_ID_CLASS = "com.intellij.openapi.extensions.PluginId"

        /** 平台自己的来源初始化活动（T6 兜底）。 */
        internal const val INITIALIZER_CLASS =
            "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceInitializer"

        /** 真机日志里 `Repository(host=…)` 的 toString 形态（`hostOf` 末位兜底）。 */
        private val HOST_IN_TO_STRING = Regex("""host=([^,)\s]+)""")

        /**
         * 探测并绑定平台服务。
         *
         * @param serviceClassName 服务类 FQN（单测传 fake 平台类的名字，走**真实**反射链）
         * @param pluginIdClassName 插件 id 类 FQN（同上）
         * @return null = 平台无该能力（类缺失/实例取不到/写侧方法缺失）
         */
        internal fun create(
            serviceClassName: String = SERVICE_CLASS,
            pluginIdClassName: String = PLUGIN_ID_CLASS,
        ): PluginUpdateSourceSync.SourceApi? = runCatching {
            val loader = ReflectiveSourceApi::class.java.classLoader
            val serviceClass = Class.forName(serviceClassName, false, loader)
            val service = instanceOf(serviceClass) ?: return null
            val pluginId = pluginIdOf(pluginIdClassName, UpdateSource.PLUGIN_ID, loader) ?: return null
            // 写侧三件套缺一即视为不可用；读侧（getPluginUpdateSourceId）可选——缺了也能写
            val write = methodOf(serviceClass, "setPluginUpdateSourceId", 2) ?: return null
            val createMarketplace = methodOf(serviceClass, "createMarketplacePluginUpdateSourceId", 0) ?: return null
            val createCustom = methodOf(serviceClass, "createCustomRepositoryPluginUpdateSourceId", 1) ?: return null
            ReflectiveSourceApi(
                service = service,
                pluginId = pluginId,
                readMethod = methodOf(serviceClass, "getPluginUpdateSourceId", 1),
                writeMethod = write,
                createMarketplace = createMarketplace,
                createCustomRepository = createCustom,
            )
        }.getOrNull()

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
