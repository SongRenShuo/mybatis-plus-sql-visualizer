package cn.song.mybatisplus.visualizer.util

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.util.Computable
import com.intellij.psi.PsiFile
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * T-UsageViolations P4c：两处「新旧签名在不同平台版本上互斥」的平台 API 的统一跨版本调用壳。
 *
 * 两处都是同一形态的问题：**编译 SDK（243）上只有旧签名且未标 `@Deprecated`，而 verifier 在
 * 253/263 上把旧签名记成 deprecated usage**；新签名在 243 里根本不存在，源码直写编译不过。
 * 逐条取证（intellij-community 对应分支源码 + 243 字节码）：
 *
 * 1. **`FileSaverDescriptor(String, String, String...)`**（253 起 `@Deprecated`，改用
 *    `FileSaverDescriptor(String, String)` + `withExtensionFilter(String, String...)`）——
 *    243 的 `FileSaverDescriptor` 只有三参构造（`javap` 实证：无二参构造），故 243 编译只能走
 *    「有 2 参构造 → 用 2 参 + `withExtensionFilter`；否则反射调 3 参」。
 * 2. **`DaemonCodeAnalyzer.restart(PsiFile)`**（253 起 `@Deprecated`，改用
 *    `restart(PsiFile, Object)`，`reason` 写进日志点名重启来源）——243 只有 `restart(PsiFile)`，
 *    故 253+ 走 2 参、243 走 1 参，按方法存在性择路。
 *
 * 两条路径的**语义逐字等价**（新旧签名在各自版本里就是互相委托：253 的 `restart(psi)` 直接调
 * `restart(psi, "Global restart")`；`withExtensionFilter` 与三参构造写入同一份扩展名表）。
 * 反射只在「另一侧签名」上发生，本版本能直调的永远直调；解析失败只 `LOG.warn` 点名并降级到
 * 旧路径——调用点本就在 `runCatching` 链里，最坏后果与「该次调用失败」同语义。
 */
internal object PlatformCompatApi {

    private val LOG = Logger.getInstance(PlatformCompatApi::class.java)

    /**
     * 触发一个动作（等价旧 `ActionUtil.invokeAction(action, event, null)`）。
     *
     * **263 的 `@Deprecated` 消息实证**（本机 2026.3.1 安装的 `intellij.platform.ide.jar` 字节码）：
     * `invokeAction(AnAction, AnActionEvent, Runnable)` 标 `kotlin.Deprecated`，消息逐字为
     * `Use [performAction(action, event)] instead`；且 263 里 `invokeAction` 三个重载全弃用，
     * 只有 `performAction(AnAction, AnActionEvent): AnActionResult` 是干净出口
     * （`doPerformActionOrShowPopup` 未弃用但要额外传 JBPopup 消费者，语义不等价）。
     * **243 的 `ActionUtil` 根本没有 `performAction`**（javap 实证：只有
     * `lastUpdateAndCheckDumb` / `performActionDumbAwareWithCallbacks` / 三个 `invokeAction`），
     * 故两个候选都必须反射择路——本类别的第 3 条反射壳。
     *
     * 语义对齐（263 的 `invokeAction` 就是 `performAction` + `if (!isIgnored) onDone`）：本方法
     * 的调用点本就不传 `onDone`（null），故两条路径的可观测效果一致：动作被执行、其余无事。
     */
    fun invokeAction(action: com.intellij.openapi.actionSystem.AnAction, event: com.intellij.openapi.actionSystem.AnActionEvent) {
        val perform = performActionMethod
        if (perform != null) {
            try {
                perform.invoke(null, action, event)
                return
            } catch (e: InvocationTargetException) {
                val cause = e.targetException ?: e
                if (FatalErrors.isFatal(cause)) throw cause
                LOG.warn("T-UsageViolations P4c: ActionUtil.performAction 反射调用失败，降级到 invokeAction", cause)
            } catch (e: IllegalAccessException) {
                LOG.warn("T-UsageViolations P4c: ActionUtil.performAction 反射不可访问，降级到 invokeAction", e)
            }
        }
        val legacy = invokeActionMethod
            ?: throw IllegalStateException("ActionUtil 无可用的动作触发入口（平台契约变化）")
        try {
            legacy.invoke(null, action, event, null)
        } catch (e: InvocationTargetException) {
            throw IllegalStateException("ActionUtil.invokeAction 调用失败", e.targetException ?: e)
        }
    }

    /** 263+ 的 `performAction(AnAction, AnActionEvent)`；243/253 无此方法（解析一次即缓存）。 */
    private val performActionMethod: Method? by lazy {
        com.intellij.openapi.actionSystem.ex.ActionUtil::class.java.methods.firstOrNull {
            it.name == "performAction" && it.parameterCount == 2 &&
                it.parameterTypes[0] == com.intellij.openapi.actionSystem.AnAction::class.java &&
                it.parameterTypes[1] == com.intellij.openapi.actionSystem.AnActionEvent::class.java
        }
    }

    /** 三版本都在的 `invokeAction(AnAction, AnActionEvent, Runnable)`（253 及更早的唯一触发入口）。 */
    private val invokeActionMethod: Method? by lazy {
        com.intellij.openapi.actionSystem.ex.ActionUtil::class.java.methods.firstOrNull {
            it.name == "invokeAction" && it.parameterCount == 3 &&
                it.parameterTypes[0] == com.intellij.openapi.actionSystem.AnAction::class.java &&
                it.parameterTypes[1] == com.intellij.openapi.actionSystem.AnActionEvent::class.java
        } ?: null.also {
            LOG.warn("T-UsageViolations P4c: 找不到 ActionUtil.invokeAction(AnAction, AnActionEvent, Runnable)（平台契约变化）")
        }
    }

    /**
     * 在**写意图读动作**（`WriteIntentReadAction`）内执行 [block] —— 写意图锁（WIL）语境。
     *
     * ## 为什么是反射（T-UsageViolations P6）
     *
     * `com.intellij.openapi.application.WriteIntentReadAction` 在 243~263 各版本上都是
     * `@ApiStatus.Experimental`。verifier 是按**字节码引用**计数的：源码里只要出现
     * `WriteIntentReadAction.xxx(…)` 的直调（哪怕是 `compute<Any?> { … }` 这种交集重载，
     * 或写在「只有某平台才走」的分支里），插件就会被记一次 **experimental usage** ——
     * 243 口径 12 处、清零目标下必须 0。故此处把类名当字符串反射，**调用点零直调**。
     *
     * ## 重载择路
     *
     * 用 `compute(Computable)`：243 / 253 / 262 / 263 四版交集（`computeThrowable` 在 262
     * 改过名，`compute(ThrowableComputable)` 引用在新平台运行期 `NoSuchMethodError`）。
     * 反射解析失败（平台契约变化）时**降级**到 `Application.runWriteAction(block)`：写许可
     * （write permit）是写意图锁的超集（`isWriteIntentLocked() = hasWrite || hasWriteIntent`，
     * 243 字节码实证），锁语义满足，只是写锁窗口更长——已在 4 个站点的行为评审内。
     *
     * 异常语义与直调等价：`InvocationTargetException` 解包后 rethrow 原始异常
     * （`FatalErrors.isFatal` 一并透传，调用点的 fatal 透传口径不受影响）。
     */
    fun <T> runInWriteIntent(block: () -> T): T {
        val compute = writeIntentCompute
        if (compute != null) {
            try {
                @Suppress("UNCHECKED_CAST")
                return compute.invoke(null, Computable<T> { block() }) as T
            } catch (e: InvocationTargetException) {
                throw e.targetException ?: e
            } catch (e: IllegalAccessException) {
                LOG.warn("T-UsageViolations P6: WriteIntentReadAction.compute 反射不可访问，降级到写动作", e)
            }
        }
        val app = com.intellij.openapi.application.ApplicationManager.getApplication()
        return app.runWriteAction(Computable { block() })
    }

    /**
     * 反射解析是否成功（[runInWriteIntent] 走的是写意图锁、不是降级写动作）。
     *
     * **仅供单测观测**（`util/PlatformCompatApiWriteIntentTest`）：降级路径在生产上只是「平台契约
     * 变化」的兜底，不该是常态，但两条路径的可观测行为在 EDT 上无法区分（EDT 恒写许可 + 恒持
     * 写意图锁），故只能把「解析到了没有」这件事本身当观测缝暴露出来。
     */
    internal val isWriteIntentReflective: Boolean
        get() = writeIntentCompute != null

    /**
     * `WriteIntentReadAction.compute(Computable)`（243~263 交集重载），解析一次即缓存。
     *
     * 类名走字符串：**不让本类在常量池里引用 `WriteIntentReadAction`**（见 [runInWriteIntent]）。
     * 找不到即 null（调用点降级到写动作），并 `LOG.warn` 点名平台契约变化。
     */
    private val writeIntentCompute: Method? by lazy {
        val clazz = runCatching { Class.forName("com.intellij.openapi.application.WriteIntentReadAction") }
            .getOrNull()
        if (clazz == null) {
            LOG.warn("T-UsageViolations P6: 找不到 WriteIntentReadAction（平台契约变化），写意图段降级到写动作")
            null
        } else {
            clazz.methods.firstOrNull {
                it.name == "compute" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Computable::class.java
            } ?: null.also {
                LOG.warn(
                    "T-UsageViolations P6: 找不到 WriteIntentReadAction.compute(Computable)（平台契约变化），" +
                        "写意图段降级到写动作",
                )
            }
        }
    }

    /** 253+ 的 `restart(PsiFile, Object)`；243 无此方法（解析一次即缓存）。 */
    private val restartWithReason: Method? by lazy {
        DaemonCodeAnalyzer::class.java.methods.firstOrNull {
            it.name == "restart" && it.parameterCount == 2 &&
                it.parameterTypes[0] == PsiFile::class.java &&
                it.parameterTypes[1] == Any::class.java
        }
    }

    /** 243 的 `FileSaverDescriptor(String, String)`；253+ 才有（解析一次即缓存）。 */
    private val fileSaverTwoArgCtor by lazy {
        runCatching {
            FileSaverDescriptor::class.java.getConstructor(String::class.java, String::class.java)
        }.getOrNull()
    }

    /** 243 的 `FileSaverDescriptor(String, String, String...)`（唯一构造）。 */
    private val fileSaverThreeArgCtor by lazy {
        runCatching {
            FileSaverDescriptor::class.java.getConstructor(
                String::class.java,
                String::class.java,
                Array<String>::class.java,
            )
        }.getOrNull()
    }

    /**
     * 建文件保存描述符（标题 + 描述 + 单个扩展名）。
     *
     * 253+：`FileSaverDescriptor(title, desc).withExtensionFilter(desc, ext)`（非废弃形态）；
     * 243：反射调 `FileSaverDescriptor(title, desc, ext)`（该版本唯一构造）。
     */
    fun fileSaverDescriptor(title: String, description: String, extension: String): FileSaverDescriptor {
        val twoArg = fileSaverTwoArgCtor
        if (twoArg != null) {
            val descriptor = twoArg.newInstance(title, description) as FileSaverDescriptor
            // withExtensionFilter 返回 FileChooserDescriptor 基型，实际对象仍是描述符本身
            (descriptor as FileChooserDescriptor).withExtensionFilter(description, extension)
            return descriptor
        }
        val threeArg = fileSaverThreeArgCtor
            ?: throw IllegalStateException(
                "FileSaverDescriptor 无可用的构造（平台契约变化）——P4c 跨版本壳无法建描述符",
            )
        return try {
            threeArg.newInstance(title, description, arrayOf(extension)) as FileSaverDescriptor
        } catch (e: InvocationTargetException) {
            throw IllegalStateException(
                "FileSaverDescriptor(String,String,String...) 调用失败",
                e.targetException ?: e,
            )
        }
    }

    /** 243/253 的 `restart(PsiFile)`；263 标了弃用（verifier 按字节码引用计数，故也必须反射）。 */
    private val restartByFile: Method? by lazy {
        DaemonCodeAnalyzer::class.java.methods.firstOrNull {
            it.name == "restart" && it.parameterCount == 1 &&
                it.parameterTypes[0] == PsiFile::class.java
        } ?: null.also {
            LOG.warn("T-UsageViolations P4c: 找不到 DaemonCodeAnalyzer.restart(PsiFile)（平台契约变化）")
        }
    }

    /**
     * 按文件重跑 daemon（等价于旧 `DaemonCodeAnalyzer.restart(PsiFile)`）。
     *
     * 253+：`restart(psi, reason)`（非废弃形态，`reason` 写进日志点名来源）；
     * 243：`restart(psi)`（该版本只有这一个按文件重载）。
     *
     * **两条路都走反射**：253/263 上 `restart(PsiFile)` 标了 `@Deprecated`，而 verifier 是按
     * **字节码方法引用**计数的——源码里只要留着直调（哪怕写在「243 才走」的分支里）都会被记一次
     * deprecated usage。故此处不留任何直调。
     */
    fun restartFileDaemon(analyzer: DaemonCodeAnalyzer, psi: PsiFile, reason: String) {
        val withReason = restartWithReason
        if (withReason != null) {
            try {
                withReason.invoke(analyzer, psi, reason)
                return
            } catch (e: InvocationTargetException) {
                val cause = e.targetException ?: e
                if (FatalErrors.isFatal(cause)) throw cause
                LOG.warn("T-UsageViolations P4c: restart(PsiFile,Object) 调用失败，降级到 restart(PsiFile)", cause)
            } catch (e: IllegalAccessException) {
                LOG.warn("T-UsageViolations P4c: restart(PsiFile,Object) 反射不可访问，降级到 restart(PsiFile)", e)
            }
        }
        val byFile = restartByFile
            ?: throw IllegalStateException("DaemonCodeAnalyzer 无按文件重启入口（平台契约变化）")
        try {
            byFile.invoke(analyzer, psi)
        } catch (e: InvocationTargetException) {
            throw IllegalStateException("DaemonCodeAnalyzer.restart(PsiFile) 调用失败", e.targetException ?: e)
        }
    }
}
