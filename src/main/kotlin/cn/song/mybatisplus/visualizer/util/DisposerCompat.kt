package cn.song.mybatisplus.visualizer.util

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.ComponentManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.CheckedDisposable
import com.intellij.openapi.util.Disposer
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * T-UsageViolations P4b：`Disposer.isDisposed(Disposable)` 的统一替代（243/253/263 均标 `@Deprecated`，
 * 平台建议改用 `CheckedDisposable.isDisposed()` / 自持标志位）。
 *
 * 三级判据（自持/公开面优先，反射只兜平台自有对象）：
 *  1. **`CheckedDisposable`** —— 平台推荐出口。**只读不实现**：该接口标了 `@ApiStatus.NonExtendable`，
 *     自己实现它会被 verifier 记 non-extendable usage（实测踩过）。故这里只接盘平台自建的可检查件
 *     （`Disposer.newCheckedDisposable()`）；本插件自有件用自持 boolean 标志（如
 *     `SqlPreviewPanel.previewDisposed`），调用点直接读标志。
 *  2. **`ComponentManager`** —— Project 等组件宿主自有 `isDisposed`（公开、三版本均在）。
 *  3. **其余 `Disposable`**（原生控制台 / 原生 view / session / output 等**平台自建、经反射取回**的对象）：
 *     平台面上没有公开等价物（243 只有 `Disposer.isDisposed` 这一个口），故按名反射调它——
 *     语义逐字不变（该重载三版本都在，只是被弃用），失败按「未销毁」处理并记一次 WARN 点名。
 */
internal fun Disposable.isDisposedCompat(): Boolean = when (this) {
    is CheckedDisposable -> isDisposed()
    is ComponentManager -> isDisposed
    else -> DisposerIsDisposedFallback.isDisposed(this)
}

/** 反射兜底：只服务平台自有 Disposable（见 [isDisposedCompat] 第 3 级）。 */
private object DisposerIsDisposedFallback {

    private val LOG = Logger.getInstance(DisposerIsDisposedFallback::class.java)

    /** 方法句柄 `lazy` 缓存（每进程只解析一次）；解析不到只记一次 WARN。 */
    private val isDisposedMethod: Method? by lazy {
        Disposer::class.java.methods.firstOrNull {
            it.name == "isDisposed" && it.parameterCount == 1 && it.parameterTypes[0] == Disposable::class.java
        } ?: null.also {
            LOG.warn("T-UsageViolations P4b: 找不到 Disposer.isDisposed(Disposable)（平台契约变化），按未销毁处理")
        }
    }

    fun isDisposed(disposable: Disposable): Boolean {
        val method = isDisposedMethod ?: return false
        return try {
            method.invoke(null, disposable) as? Boolean ?: false
        } catch (e: InvocationTargetException) {
            val cause = e.targetException ?: e
            if (FatalErrors.isFatal(cause)) throw cause
            LOG.warn("T-UsageViolations P4b: Disposer.isDisposed 反射调用失败，按未销毁处理", cause)
            false
        } catch (e: IllegalAccessException) {
            LOG.warn("T-UsageViolations P4b: Disposer.isDisposed 反射不可访问，按未销毁处理", e)
            false
        }
    }
}
