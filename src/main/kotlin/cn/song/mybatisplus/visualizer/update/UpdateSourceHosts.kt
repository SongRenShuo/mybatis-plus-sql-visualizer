package cn.song.mybatisplus.visualizer.update

import com.intellij.openapi.diagnostic.Logger
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * 自定义插件仓库 host + 可达性预检（T-UpdateSource T3，计划 §4.1 保护 1、§九 风险表）。
 *
 * ## 为什么要有预检
 *
 * [PluginUpdateSourceSync] 装完就写「更新来源」记账，而来源的优先级是
 * 「自定义仓库 host → Marketplace」。计划 §4.1 的硬约束是：**没注册/不可达的 host 不许硬写**——
 * 写一条平台查不到的来源，平台下次更新检查会去请求它，行为未取证（计划 P-1）。
 * 故写入前先 HEAD 一次清单地址，不可达就回落 Marketplace（[PluginUpdateSourceSync.decideHost]
 * 对 null 的既有语义），把「通道没建好」表现成保守的 Marketplace，而不是一条悬空来源。
 *
 * ## 登记的是文件本身，不是目录
 *
 * [REPO_URL] 直指 `update/plugins.xml`。lane B 已实证平台**原样请求**登记的 URL、不自动补
 * `/plugins.xml`——若登记目录，平台会请求目录得到 404/HTML，来源等于悬空。JetBrains 自定义仓库
 * 约定「URL 指向目录」指的是**平台自带的仓库配置 UI**；我们经内部 API 直接写 host，按真实请求
 * 语义登记文件地址（详见 `docs/开发计划/…T-UpdateSource…` §五 T5 与 P-1）。
 *
 * ## 缓存与失败语义
 *
 * 预检是**安装收尾的附加动作**：超时/非 2xx/异常一律 `false`，绝不外抛；结果按 host 在进程内
 * 记一次（[cache]），避免每次安装都打一次网络——安装是低频动作，一次误判的代价是「本次会话
 * 来源落 Marketplace」，与 §4.1 的保守策略方向一致，不会写出悬空来源。
 *
 * 实测口径（2026-12-08，Gitee raw）：`HEAD update/update.json` → `200`，`HEAD update/plugins.xml`
 * → `404`（该文件尚未推上 master），证明 Gitee raw **支持 HEAD**（不会给 405），非 2xx 即真实的
 * 「不可达/未发布」，预检判定可用。
 *
 * ## 测试缝
 *
 * [probe] 可注入（单测不触网），[resetForTest] 还原默认实现与缓存。
 */
object UpdateSourceHosts {

    private val LOG = Logger.getInstance(UpdateSourceHosts::class.java)

    /**
     * 自定义插件仓库清单地址（内测通道，与 `update/update.json` 同目录）。
     *
     * 平台把这条 host 原样存进 `pluginUpdateSources.xml`；**登记的就是文件本身**，不要登记目录
     *（平台不补 `/plugins.xml`，见类 KDoc）。
     */
    const val REPO_URL = "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update/plugins.xml"

    /** 预检默认超时（计划 §九：写来源前先 HEAD 一次，超时 3s——不拖慢安装）。 */
    const val DEFAULT_TIMEOUT_MS = 3000L

    /** host → 可达（同一 host 进程内只探测一次，结果含失败态）。 */
    private val cache = ConcurrentHashMap<String, Boolean>()

    /** 测试缝：HEAD 探测实现（默认真发 HEAD；单测注入 fake 不触网）。 */
    @Volatile
    internal var probe: (String, Long) -> Boolean = { url, timeoutMs -> headReachable(url, timeoutMs) }

    /**
     * 自定义仓库 host 是否可达（HEAD 请求）。
     *
     * @param host 目标清单/仓库地址；null/空白直接 `false`（不探测——空 host 不是「可达的仓库」）
     * @param timeoutMs 连接与读取超时（默认 [DEFAULT_TIMEOUT_MS]）
     * @return 2xx 视为可达；非 2xx、超时、异常、空白 host 一律 `false`；**不抛异常**
     */
    internal fun reachable(host: String?, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val key = host?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        cache[key]?.let { return it }
        val result = runCatching { probe(key, timeoutMs) }.getOrElse { failure ->
            LOG.info("update source host probe failed — $key (${failure.message})")
            false
        }
        cache.putIfAbsent(key, result)
        LOG.info("update source host probe: $key reachable=$result (timeout=${timeoutMs}ms)")
        return cache[key] ?: result
    }

    /** 测试缝：还原默认探测实现并清空缓存（跨用例隔离——缓存是进程级）。 */
    internal fun resetForTest() {
        probe = { url, timeoutMs -> headReachable(url, timeoutMs) }
        cache.clear()
    }

    /** 真实 HEAD 探测：只读状态码，立即断开连接（不读响应体，避免拖大流量）。 */
    private fun headReachable(url: String, timeoutMs: Long): Boolean {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "HEAD"
            connection.connectTimeout = timeoutMs.toInt()
            connection.readTimeout = timeoutMs.toInt()
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            connection.responseCode in 200..299
        } finally {
            connection.disconnect()
        }
    }
}