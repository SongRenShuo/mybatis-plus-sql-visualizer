// T-SyncK2JMaster183 自 master util/DisposerCompat.kt 顶层函数移植
package cn.song.mybatisplus.visualizer.util;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.ComponentManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.util.CheckedDisposable;
import com.intellij.openapi.util.Disposer;
import org.jetbrains.annotations.NotNull;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * T-UsageViolations P4b：{@code Disposer.isDisposed(Disposable)} 的统一替代（243/253/263 均标
 * {@code @Deprecated}，平台建议改用 {@code CheckedDisposable.isDisposed()} / 自持标志位）。
 *
 * <p>三级判据（自持/公开面优先，反射只兜平台自有对象）：
 * <ol>
 *   <li><b>{@code CheckedDisposable}</b> —— 平台推荐出口。<b>只读不实现</b>：该接口标了
 *       {@code @ApiStatus.NonExtendable}，自己实现它会被 verifier 记 non-extendable usage（实测踩过）。
 *       故这里只接盘平台自建的可检查件（{@code Disposer.newCheckedDisposable()}）；本插件自有件用
 *       自持 boolean 标志（如 {@code SqlPreviewPanel.previewDisposed}），调用点直接读标志。</li>
 *   <li><b>{@code ComponentManager}</b> —— Project 等组件宿主自有 {@code isDisposed}（公开、三版本均在）。</li>
 *   <li>其余 {@code Disposable}（原生控制台 / 原生 view / session / output 等<b>平台自建、经反射取回</b>的对象）：
 *       平台面上没有公开等价物（243 只有 {@code Disposer.isDisposed} 这一个口），故按名反射调它——
 *       语义逐字不变（该重载三版本都在，只是被弃用），失败按「未销毁」处理并记一次 WARN 点名。</li>
 * </ol>
 *
 * <p>Kotlin 扩展函数 {@code Disposable.isDisposedCompat()} 的 Java 承载（receiver 落首参）。</p>
 */
public final class DisposerCompatKt {

    private DisposerCompatKt() {
    }

    /**
     * {@code Disposable.isDisposed()} 的三级判据兼容版。
     *
     * @param disposable 被查询的 {@code Disposable}
     * @return true = 已销毁
     */
    public static boolean isDisposedCompat(@NotNull Disposable disposable) {
        if (disposable instanceof CheckedDisposable) {
            return ((CheckedDisposable) disposable).isDisposed();
        }
        if (disposable instanceof ComponentManager) {
            return ((ComponentManager) disposable).isDisposed();
        }
        return DisposerIsDisposedFallback.isDisposed(disposable);
    }

    /** 反射兜底：只服务平台自有 Disposable（见 {@link #isDisposedCompat} 第 3 级）。 */
    private static final class DisposerIsDisposedFallback {

        private static final Logger LOG = Logger.getInstance(DisposerIsDisposedFallback.class);

        /** 方法句柄 lazy 缓存（每进程只解析一次）；解析不到只记一次 WARN。 */
        private static final Method isDisposedMethod = resolveIsDisposedMethod();

        private static Method resolveIsDisposedMethod() {
            for (Method m : Disposer.class.getMethods()) {
                if ("isDisposed".equals(m.getName()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == Disposable.class) {
                    return m;
                }
            }
            LOG.warn("T-UsageViolations P4b: 找不到 Disposer.isDisposed(Disposable)（平台契约变化），按未销毁处理");
            return null;
        }

        static boolean isDisposed(Disposable disposable) {
            Method method = isDisposedMethod;
            if (method == null) return false;
            try {
                Object result = method.invoke(null, disposable);
                return result instanceof Boolean && (Boolean) result;
            } catch (InvocationTargetException e) {
                Throwable cause = e.getTargetException() != null ? e.getTargetException() : e;
                if (FatalErrors.isFatal(cause)) throw (Error) cause;
                LOG.warn("T-UsageViolations P4b: Disposer.isDisposed 反射调用失败，按未销毁处理", cause);
                return false;
            } catch (IllegalAccessException e) {
                LOG.warn("T-UsageViolations P4b: Disposer.isDisposed 反射不可访问，按未销毁处理", e);
                return false;
            }
        }
    }
}
