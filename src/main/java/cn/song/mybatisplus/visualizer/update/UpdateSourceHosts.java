package cn.song.mybatisplus.visualizer.update;

import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 自定义插件仓库 host + 可达性预检（T-UpdateSource T3，计划 §4.1 保护 1、§九 风险表）。
 *
 * <h2>为什么要有预检</h2>
 *
 * <p>{@link PluginUpdateSourceSync} 装完就写「更新来源」记账，而来源的优先级是
 * 「自定义仓库 host → Marketplace」。计划 §4.1 的硬约束是：**没注册/不可达的 host 不许硬写**——
 * 写一条平台查不到的来源，平台下次更新检查会去请求它，行为未取证（计划 P-1）。
 * 故写入前先 HEAD 一次清单地址，不可达就回落 Marketplace（{@link PluginUpdateSourceSync#decideHost}
 * 对 null 的既有语义），把「通道没建好」表现成保守的 Marketplace，而不是一条悬空来源。</p>
 *
 * <h2>登记的是文件本身，不是目录</h2>
 *
 * <p>{@link #REPO_URL} 直指 {@code update/plugins.xml}。lane B 已实证平台**原样请求**登记的 URL、不自动补
 * {@code /plugins.xml}——若登记目录，平台会请求目录得到 404/HTML，来源等于悬空。JetBrains 自定义仓库
 * 约定「URL 指向目录」指的是**平台自带的仓库配置 UI**；我们经内部 API 直接写 host，按真实请求
 * 语义登记文件地址（详见 {@code docs/开发计划/…T-UpdateSource…} §五 T5 与 P-1）。</p>
 *
 * <h2>缓存与失败语义</h2>
 *
 * <p>预检是**安装收尾的附加动作**：超时/非 2xx/异常一律 {@code false}，绝不外抛；结果按 host 在进程内
 * 记一次（{@link #cache}），避免每次安装都打一次网络——安装是低频动作，一次误判的代价是「本次会话
 * 来源落 Marketplace」，与 §4.1 的保守策略方向一致，不会写出悬空来源。</p>
 *
 * <p>实测口径（2026-12-08，Gitee raw）：{@code HEAD update/update.json} → {@code 200}，{@code HEAD update/plugins.xml}
 * → {@code 404}（该文件尚未推上 master），证明 Gitee raw **支持 HEAD**（不会给 405），非 2xx 即真实的
 * 「不可达/未发布」，预检判定可用。</p>
 *
 * <h2>测试缝</h2>
 *
 * <p>{@link #probe} 可注入（单测不触网），{@link #resetForTest} 还原默认实现与缓存。</p>
 */
public final class UpdateSourceHosts {

    private static final Logger LOG = Logger.getInstance(UpdateSourceHosts.class);

    private UpdateSourceHosts() {
    }

    /**
     * 自定义插件仓库清单地址（内测通道，与 {@code update/update.json} 同目录）。
     *
     * <p>平台把这条 host 原样存进 {@code pluginUpdateSources.xml}；**登记的就是文件本身**，不要登记目录
     * （平台不补 {@code /plugins.xml}，见类 KDoc）。</p>
     */
    public static final String REPO_URL =
        "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update/plugins.xml";

    /** 预检默认超时（计划 §九：写来源前先 HEAD 一次，超时 3s——不拖慢安装）。 */
    public static final long DEFAULT_TIMEOUT_MS = 3000L;

    /** host → 可达（同一 host 进程内只探测一次，结果含失败态）。 */
    private static final Map<String, Boolean> cache = new ConcurrentHashMap<>();

    /** 测试缝：HEAD 探测实现（默认真发 HEAD；单测注入 fake 不触网）。 */
    private static volatile ProbeHook probe = UpdateSourceHosts::headReachableQuiet;

    /** 探测函数形态（Kotlin 函数类型 {@code (String, Long) -> Boolean} 的 Java 对应）。 */
    public interface ProbeHook {
        boolean probe(@NotNull String url, long timeoutMs);
    }

    /**
     * 自定义仓库 host 是否可达（HEAD 请求）。
     *
     * @param host 目标清单/仓库地址；null/空白直接 {@code false}（不探测——空 host 不是「可达的仓库」）
     * @param timeoutMs 连接与读取超时（默认 {@link #DEFAULT_TIMEOUT_MS}）
     * @return 2xx 视为可达；非 2xx、超时、异常、空白 host 一律 {@code false}；**不抛异常**
     */
    public static boolean reachable(@Nullable String host, long timeoutMs) {
        String key = host == null ? null : host.trim();
        if (key == null || key.isEmpty()) return false;
        Boolean cached = cache.get(key);
        if (cached != null) return cached;
        boolean result;
        try {
            result = probe.probe(key, timeoutMs);
        } catch (Exception failure) {
            LOG.info("update source host probe failed — " + key + " (" + failure.getMessage() + ")");
            result = false;
        }
        cache.putIfAbsent(key, result);
        LOG.info("update source host probe: " + key + " reachable=" + result + " (timeout=" + timeoutMs + "ms)");
        Boolean stored = cache.get(key);
        return stored != null ? stored : result;
    }

    /** {@link #reachable(String, long)} 的默认超时重载（与 Kotlin 默认参数同形）。 */
    public static boolean reachable(@Nullable String host) {
        return reachable(host, DEFAULT_TIMEOUT_MS);
    }

    /** 测试缝（包内）：替换探测实现。 */
    static void setProbe(@NotNull ProbeHook hook) {
        probe = hook;
    }

    /** 测试缝：还原默认探测实现并清空缓存（跨用例隔离——缓存是进程级）。 */
    static void resetForTest() {
        probe = UpdateSourceHosts::headReachableQuiet;
        cache.clear();
    }

    /** 方法引用适配：{@link #headReachable} 声明 throws Exception，ProbeHook 不抛——在此收口。 */
    private static boolean headReachableQuiet(@NotNull String url, long timeoutMs) {
        try {
            return headReachable(url, timeoutMs);
        } catch (Exception failure) {
            return false;
        }
    }

    /** 真实 HEAD 探测：只读状态码，立即断开连接（不读响应体，避免拖大流量）。 */
    private static boolean headReachable(@NotNull String url, long timeoutMs) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        try {
            connection.setRequestMethod("HEAD");
            connection.setConnectTimeout((int) timeoutMs);
            connection.setReadTimeout((int) timeoutMs);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            return connection.getResponseCode() >= 200 && connection.getResponseCode() <= 299;
        } finally {
            connection.disconnect();
        }
    }
}
