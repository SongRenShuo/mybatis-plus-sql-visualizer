package cn.song.mybatisplus.visualizer.util

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.ExtensionPoint
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * T-UsageViolations P4b：`ExtensionPoint.registerExtension(T)` / `unregisterExtension(T)` 的跨版本调用壳。
 *
 * **为什么必须反射**（243 字节码实证，`lib/util-8.jar` 的 `ExtensionPoint`）：
 *  - 单参 `registerExtension(T)` / `unregisterExtension(T)` 在 243/253/263 **三版本都标
 *    `java.lang.Deprecated`**（verifier 按此计数）；
 *  - 其余三个 `registerExtension` 重载（`(T, Disposable)` / `(T, PluginDescriptor, Disposable)` /
 *    `(T, LoadingOrder, Disposable)`）全部标 `@TestOnly`——生产代码不能用；
 *  - `unregisterExtension(Class)` 只能按类型摘、摘不掉运行期生成的单实例（壳类 / JDK Proxy）。
 *  ⇒ 没有非废弃的公开替代：`ExtensionPointName.create<Any>(...)` 那一侧是擦除泛型，唯一可行路径
 *    是按名反射调「擦除后参数为 Object 的单参重载」。
 *
 * **擦除后重载识别**：`registerExtension` 只有 1 个单参重载（`(Object)`）；`unregisterExtension`
 * 有 2 个单参重载（`(Object)` 与 `(Class)`），故后者额外按「首参 = `java.lang.Object`」筛。
 * 方法句柄用 `lazy` 缓存（每进程只解析一次），解析失败只 `LOG.warn` 点名——调用点本就在
 * `runCatching`/降级链里，最坏后果与「注册失败」同语义（功能退化，插件其余部分不受影响）。
 */
internal object ExtensionPointCompat {

    private val LOG = Logger.getInstance(ExtensionPointCompat::class.java)

    /** `registerExtension(T)` 擦除后的唯一单参重载。 */
    private val registerExtension: Method? by lazy { resolve("registerExtension") { it.parameterCount == 1 } }

    /** `unregisterExtension(T)`——同名单参重载还有一个 `(Class)`，按首参 Object 区分。 */
    private val unregisterExtension: Method? by lazy {
        resolve("unregisterExtension") {
            it.parameterCount == 1 && it.parameterTypes[0] == Any::class.java
        }
    }

    private fun resolve(name: String, predicate: (Method) -> Boolean): Method? =
        ExtensionPoint::class.java.methods.firstOrNull { it.name == name && predicate(it) }
            ?: null.also {
                LOG.warn("T-UsageViolations P4b: 找不到 ExtensionPoint.$name 的单参重载（平台契约变化）")
            }

    /** `ep.registerExtension(extension)` 的反射等价体；失败抛异常，由调用点 `runCatching` 记录。 */
    fun register(ep: ExtensionPoint<*>, extension: Any) {
        val method = registerExtension
            ?: throw IllegalStateException("ExtensionPoint.registerExtension(T) 反射入口缺失")
        invoke(method, ep, extension, "registerExtension")
    }

    /** `ep.unregisterExtension(extension)` 的反射等价体；语义同 [register]。 */
    fun unregister(ep: ExtensionPoint<*>, extension: Any) {
        val method = unregisterExtension
            ?: throw IllegalStateException("ExtensionPoint.unregisterExtension(T) 反射入口缺失")
        invoke(method, ep, extension, "unregisterExtension")
    }

    private fun invoke(method: Method, ep: ExtensionPoint<*>, extension: Any, name: String) {
        try {
            method.invoke(ep, extension)
        } catch (e: InvocationTargetException) {
            // 解包目标异常：让调用点的 WARN 里看到平台真实抛的那个（而非 java.lang.reflect 壳）
            throw IllegalStateException("ExtensionPoint.$name(T) 调用失败", e.targetException ?: e)
        }
    }
}
