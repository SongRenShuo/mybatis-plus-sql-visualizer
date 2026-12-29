// T-SyncK2JMaster183 自 master util/ExtensionPointCompat.kt 移植
package cn.song.mybatisplus.visualizer.util;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.ExtensionPoint;
import org.jetbrains.annotations.NotNull;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * T-UsageViolations P4b：{@code ExtensionPoint.registerExtension(T)} /
 * {@code unregisterExtension(T)} 的跨版本调用壳。
 *
 * <p><b>为什么必须反射</b>（243 字节码实证，{@code lib/util-8.jar} 的 {@code ExtensionPoint}）：
 * <ul>
 *   <li>单参 {@code registerExtension(T)} / {@code unregisterExtension(T)} 在 243/253/263
 *       <b>三版本都标 {@code java.lang.Deprecated}</b>（verifier 按此计数）；</li>
 *   <li>其余三个 {@code registerExtension} 重载（{@code (T, Disposable)} /
 *       {@code (T, PluginDescriptor, Disposable)} / {@code (T, LoadingOrder, Disposable)}）全部标
 *       {@code @TestOnly}——生产代码不能用；</li>
 *   <li>{@code unregisterExtension(Class)} 只能按类型摘、摘不掉运行期生成的单实例（壳类 / JDK Proxy）。</li>
 * </ul>
 * ⇒ 没有非废弃的公开替代：{@code ExtensionPointName.create<Any>(...)} 那一侧是擦除泛型，唯一可行路径
 * 是按名反射调「擦除后参数为 Object 的单参重载」。</p>
 *
 * <p><b>擦除后重载识别</b>：{@code registerExtension} 只有 1 个单参重载（{@code (Object)}）；
 * {@code unregisterExtension} 有 2 个单参重载（{@code (Object)} 与 {@code (Class)}），故后者额外按
 * 「首参 = {@code java.lang.Object}」筛。方法句柄用懒加载缓存（每进程只解析一次），解析失败只
 * {@code LOG.warn} 点名——调用点本就在 {@code runCatching}/降级链里，最坏后果与「注册失败」同语义
 * （功能退化，插件其余部分不受影响）。</p>
 *
 * <p>master 的 {@code internal object ExtensionPointCompat} 的 Java 承载（全 static）。</p>
 */
public final class ExtensionPointCompat {

    private ExtensionPointCompat() {
    }

    private static final Logger LOG = Logger.getInstance(ExtensionPointCompat.class);

    /** {@code registerExtension(T)} 擦除后的唯一单参重载。 */
    private static final class RegisterExtensionHolder {
        static final Method METHOD = resolveRegisterExtension();
    }

    /** {@code unregisterExtension(T)}——同名单参重载还有一个 {@code (Class)}，按首参 Object 区分。 */
    private static final class UnregisterExtensionHolder {
        static final Method METHOD = resolveUnregisterExtension();
    }

    private static Method resolveRegisterExtension() {
        for (Method m : ExtensionPoint.class.getMethods()) {
            if ("registerExtension".equals(m.getName()) && m.getParameterCount() == 1) {
                return m;
            }
        }
        LOG.warn("T-UsageViolations P4b: 找不到 ExtensionPoint.registerExtension 的单参重载（平台契约变化）");
        return null;
    }

    private static Method resolveUnregisterExtension() {
        for (Method m : ExtensionPoint.class.getMethods()) {
            if ("unregisterExtension".equals(m.getName()) && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == Object.class) {
                return m;
            }
        }
        LOG.warn("T-UsageViolations P4b: 找不到 ExtensionPoint.unregisterExtension 的单参重载（平台契约变化）");
        return null;
    }

    /** {@code ep.registerExtension(extension)} 的反射等价体；失败抛异常，由调用点 {@code runCatching} 记录。 */
    public static void register(@NotNull ExtensionPoint<?> ep, @NotNull Object extension) {
        Method method = RegisterExtensionHolder.METHOD;
        if (method == null) throw new IllegalStateException("ExtensionPoint.registerExtension(T) 反射入口缺失");
        invoke(method, ep, extension, "registerExtension");
    }

    /** {@code ep.unregisterExtension(extension)} 的反射等价体；语义同 {@link #register}。 */
    public static void unregister(@NotNull ExtensionPoint<?> ep, @NotNull Object extension) {
        Method method = UnregisterExtensionHolder.METHOD;
        if (method == null) throw new IllegalStateException("ExtensionPoint.unregisterExtension(T) 反射入口缺失");
        invoke(method, ep, extension, "unregisterExtension");
    }

    private static void invoke(Method method, ExtensionPoint<?> ep, Object extension, String name) {
        try {
            method.invoke(ep, extension);
        } catch (InvocationTargetException e) {
            // 解包目标异常：让调用点的 WARN 里看到平台真实抛的那个（而非 java.lang.reflect 壳）
            throw new IllegalStateException("ExtensionPoint." + name + "(T) 调用失败",
                    e.getTargetException() != null ? e.getTargetException() : e);
        } catch (IllegalAccessException e) {
            // Kotlin 无受检异常检查，该异常会原样上抛；Java 侧受检必须接住——包成 IllegalStateException
            // 上抛，调用点的 runCatching/降级链照旧接住（可观测后果相同）。
            throw new IllegalStateException("ExtensionPoint." + name + "(T) 反射不可访问", e);
        }
    }
}
