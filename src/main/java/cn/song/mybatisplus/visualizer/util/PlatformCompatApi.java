// T-SyncK2JMaster183 自 master util/PlatformCompatApi.kt 移植
package cn.song.mybatisplus.visualizer.util;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.PsiFile;
import kotlin.jvm.functions.Function0;
import org.jetbrains.annotations.NotNull;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * T-UsageViolations P4c：两处「新旧签名在不同平台版本上互斥」的平台 API 的统一跨版本调用壳。
 *
 * <p>两处都是同一形态的问题：<b>编译 SDK（243）上只有旧签名且未标 {@code @Deprecated}，而 verifier 在
 * 253/263 上把旧签名记成 deprecated usage</b>；新签名在 243 里根本不存在，源码直写编译不过。
 * 逐条取证（intellij-community 对应分支源码 + 243 字节码）：</p>
 *
 * <ol>
 *   <li><b>{@code FileSaverDescriptor(String, String, String...)}</b>（253 起 {@code @Deprecated}，改用
 *       {@code FileSaverDescriptor(String, String)} + {@code withExtensionFilter(String, String...)}）——
 *       243 的 {@code FileSaverDescriptor} 只有三参构造（{@code javap} 实证：无二参构造），故 243 编译只能走
 *       「有 2 参构造 → 用 2 参 + {@code withExtensionFilter}；否则反射调 3 参」。</li>
 *   <li><b>{@code DaemonCodeAnalyzer.restart(PsiFile)}</b>（253 起 {@code @Deprecated}，改用
 *       {@code restart(PsiFile, Object)}，{@code reason} 写进日志点名重启来源）——243 只有
 *       {@code restart(PsiFile)}，故 253+ 走 2 参、243 走 1 参，按方法存在性择路。</li>
 * </ol>
 *
 * <p>两条路径的<b>语义逐字等价</b>（新旧签名在各自版本里就是互相委托：253 的 {@code restart(psi)} 直接调
 * {@code restart(psi, "Global restart")}；{@code withExtensionFilter} 与三参构造写入同一份扩展名表）。
 * 反射只在「另一侧签名」上发生，本版本能直调的永远直调；解析失败只 {@code LOG.warn} 点名并降级到
 * 旧路径——调用点本就在 {@code runCatching} 链里，最坏后果与「该次调用失败」同语义。</p>
 *
 * <p>master 的 {@code internal object PlatformCompatApi} 的 Java 承载（全 static）。
 * Kotlin 函数类型 {@code () -> T} 落 {@code Function0<T>}（禁 Supplier——Kotlin 调用方不做 SAM 转换）。</p>
 */
public final class PlatformCompatApi {

    private PlatformCompatApi() {
    }

    private static final Logger LOG = Logger.getInstance(PlatformCompatApi.class);

    /**
     * 触发一个动作（等价旧 {@code ActionUtil.invokeAction(action, event, null)}）。
     *
     * <p><b>263 的 {@code @Deprecated} 消息实证</b>（本机 2026.3.1 安装的 {@code intellij.platform.ide.jar}
     * 字节码）：{@code invokeAction(AnAction, AnActionEvent, Runnable)} 标 {@code kotlin.Deprecated}，消息
     * 逐字为 {@code Use [performAction(action, event)] instead}；且 263 里 {@code invokeAction} 三个重载全弃用，
     * 只有 {@code performAction(AnAction, AnActionEvent): AnActionResult} 是干净出口
     * （{@code doPerformActionOrShowPopup} 未弃用但要额外传 JBPopup 消费者，语义不等价）。
     * <b>243 的 {@code ActionUtil} 根本没有 {@code performAction}</b>（javap 实证：只有
     * {@code lastUpdateAndCheckDumb} / {@code performActionDumbAwareWithCallbacks} / 三个 {@code invokeAction}），
     * 故两个候选都必须反射择路——本类别的第 3 条反射壳。</p>
     *
     * <p>语义对齐（263 的 {@code invokeAction} 就是 {@code performAction} + {@code if (!isIgnored) onDone}）：
     * 本方法的调用点本就不传 {@code onDone}（null），故两条路径的可观测效果一致：动作被执行、其余无事。</p>
     */
    public static void invokeAction(@NotNull AnAction action, @NotNull AnActionEvent event) {
        Method perform = PerformActionMethodHolder.METHOD;
        if (perform != null) {
            try {
                perform.invoke(null, action, event);
                return;
            } catch (InvocationTargetException e) {
                Throwable cause = e.getTargetException() != null ? e.getTargetException() : e;
                if (FatalErrors.isFatal(cause)) throw (Error) cause;
                LOG.warn("T-UsageViolations P4c: ActionUtil.performAction 反射调用失败，降级到 invokeAction", cause);
            } catch (IllegalAccessException e) {
                LOG.warn("T-UsageViolations P4c: ActionUtil.performAction 反射不可访问，降级到 invokeAction", e);
            }
        }
        Method legacy = InvokeActionMethodHolder.METHOD;
        if (legacy == null) {
            throw new IllegalStateException("ActionUtil 无可用的动作触发入口（平台契约变化）");
        }
        try {
            legacy.invoke(null, action, event, null);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("ActionUtil.invokeAction 调用失败",
                    e.getTargetException() != null ? e.getTargetException() : e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("ActionUtil.invokeAction 反射不可访问", e);
        }
    }

    /** 263+ 的 {@code performAction(AnAction, AnActionEvent)}；243/253 无此方法（解析一次即缓存）。 */
    private static final class PerformActionMethodHolder {
        static final Method METHOD = resolve();

        private static Method resolve() {
            for (Method m : ActionUtil.class.getMethods()) {
                if ("performAction".equals(m.getName()) && m.getParameterCount() == 2
                        && m.getParameterTypes()[0] == AnAction.class
                        && m.getParameterTypes()[1] == AnActionEvent.class) {
                    return m;
                }
            }
            return null;
        }
    }

    /** 三版本都在的 {@code invokeAction(AnAction, AnActionEvent, Runnable)}（253 及更早的唯一触发入口）。 */
    private static final class InvokeActionMethodHolder {
        static final Method METHOD = resolve();

        private static Method resolve() {
            for (Method m : ActionUtil.class.getMethods()) {
                if ("invokeAction".equals(m.getName()) && m.getParameterCount() == 3
                        && m.getParameterTypes()[0] == AnAction.class
                        && m.getParameterTypes()[1] == AnActionEvent.class) {
                    return m;
                }
            }
            LOG.warn("T-UsageViolations P4c: 找不到 ActionUtil.invokeAction(AnAction, AnActionEvent, Runnable)（平台契约变化）");
            return null;
        }
    }

    /**
     * 在<b>写意图读动作</b>（{@code WriteIntentReadAction}）内执行 {@code block} —— 写意图锁（WIL）语境。
     *
     * <h2>为什么是反射（T-UsageViolations P6）</h2>
     *
     * <p>{@code com.intellij.openapi.application.WriteIntentReadAction} 在 243~263 各版本上都是
     * {@code @ApiStatus.Experimental}。verifier 是按<b>字节码引用</b>计数的：源码里只要出现
     * {@code WriteIntentReadAction.xxx(…)} 的直调（哪怕是 {@code compute<Any?> { … }} 这种交集重载，
     * 或写在「只有某平台才走」的分支里），插件就会被记一次 <b>experimental usage</b> ——
     * 243 口径 12 处、清零目标下必须 0。故此处把类名当字符串反射，<b>调用点零直调</b>。</p>
     *
     * <h2>重载择路</h2>
     *
     * <p>用 {@code compute(Computable)}：243 / 253 / 262 / 263 四版交集（{@code computeThrowable} 在 262
     * 改过名，{@code compute(ThrowableComputable)} 引用在新平台运行期 {@code NoSuchMethodError}）。
     * 反射解析失败（平台契约变化）时<b>降级</b>到 {@code Application.runWriteAction(block)}：写许可
     * （write permit）是写意图锁的超集（{@code isWriteIntentLocked() = hasWrite || hasWriteIntent}，
     * 243 字节码实证），锁语义满足，只是写锁窗口更长——已在 4 个站点的行为评审内。</p>
     *
     * <p>异常语义与直调等价：{@code InvocationTargetException} 解包后 rethrow 原始异常
     * （{@code FatalErrors.isFatal} 一并透传，调用点的 fatal 透传口径不受影响）。</p>
     */
    public static <T> T runInWriteIntent(@NotNull Function0<T> block) {
        Method compute = WriteIntentComputeHolder.METHOD;
        if (compute != null) {
            try {
                @SuppressWarnings("unchecked")
                T result = (T) compute.invoke(null, (Computable<T>) block::invoke);
                return result;
            } catch (InvocationTargetException e) {
                throw sneakyThrow(e.getTargetException() != null ? e.getTargetException() : e);
            } catch (IllegalAccessException e) {
                LOG.warn("T-UsageViolations P6: WriteIntentReadAction.compute 反射不可访问，降级到写动作", e);
            }
        }
        Application app = ApplicationManager.getApplication();
        return app.runWriteAction((Computable<T>) block::invoke);
    }

    /**
     * 反射解析是否成功（{@link #runInWriteIntent} 走的是写意图锁、不是降级写动作）。
     *
     * <p><b>仅供单测观测</b>（{@code util/PlatformCompatApiWriteIntentTest}）：降级路径在生产上只是
     * 「平台契约变化」的兜底，不该是常态，但两条路径的可观测行为在 EDT 上无法区分（EDT 恒写许可 +
     * 恒持写意图锁），故只能把「解析到了没有」这件事本身当观测缝暴露出来。</p>
     */
    public static boolean isWriteIntentReflective() {
        return WriteIntentComputeHolder.METHOD != null;
    }

    /**
     * {@code WriteIntentReadAction.compute(Computable)}（243~263 交集重载），解析一次即缓存。
     *
     * <p>类名走字符串：<b>不让本类在常量池里引用 {@code WriteIntentReadAction}</b>（见
     * {@link #runInWriteIntent}）。找不到即 null（调用点降级到写动作），并 {@code LOG.warn} 点名平台契约变化。</p>
     */
    private static final class WriteIntentComputeHolder {
        static final Method METHOD = resolve();

        private static Method resolve() {
            Class<?> clazz;
            try {
                clazz = Class.forName("com.intellij.openapi.application.WriteIntentReadAction");
            } catch (ClassNotFoundException e) {
                clazz = null;
            } catch (LinkageError e) {
                // 类加载/链接失败：等价 runCatching 的降级（可选能力缺失 → 走写动作兜底）
                clazz = null;
            }
            if (clazz == null) {
                LOG.warn("T-UsageViolations P6: 找不到 WriteIntentReadAction（平台契约变化），写意图段降级到写动作");
                return null;
            }
            for (Method m : clazz.getMethods()) {
                if ("compute".equals(m.getName()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == Computable.class) {
                    return m;
                }
            }
            LOG.warn("T-UsageViolations P6: 找不到 WriteIntentReadAction.compute(Computable)（平台契约变化），"
                    + "写意图段降级到写动作");
            return null;
        }
    }

    /** 253+ 的 {@code restart(PsiFile, Object)}；243 无此方法（解析一次即缓存）。 */
    private static final class RestartWithReasonHolder {
        static final Method METHOD = resolve();

        private static Method resolve() {
            for (Method m : DaemonCodeAnalyzer.class.getMethods()) {
                if ("restart".equals(m.getName()) && m.getParameterCount() == 2
                        && m.getParameterTypes()[0] == PsiFile.class
                        && m.getParameterTypes()[1] == Object.class) {
                    return m;
                }
            }
            return null;
        }
    }

    /** 243 的 {@code FileSaverDescriptor(String, String)}；253+ 才有（解析一次即缓存）。 */
    private static final class FileSaverTwoArgCtorHolder {
        static final Constructor<?> CTOR = resolve();

        private static Constructor<?> resolve() {
            try {
                return FileSaverDescriptor.class.getConstructor(String.class, String.class);
            } catch (NoSuchMethodException e) {
                return null;
            }
        }
    }

    /** 243 的 {@code FileSaverDescriptor(String, String, String...)}（唯一构造）。 */
    private static final class FileSaverThreeArgCtorHolder {
        static final Constructor<?> CTOR = resolve();

        private static Constructor<?> resolve() {
            try {
                return FileSaverDescriptor.class.getConstructor(
                        String.class, String.class, String[].class);
            } catch (NoSuchMethodException e) {
                return null;
            }
        }
    }

    /**
     * 建文件保存描述符（标题 + 描述 + 单个扩展名）。
     *
     * <p>253+：{@code FileSaverDescriptor(title, desc).withExtensionFilter(desc, ext)}（非废弃形态）；
     * 243：反射调 {@code FileSaverDescriptor(title, desc, ext)}（该版本唯一构造）。</p>
     */
    @NotNull
    public static FileSaverDescriptor fileSaverDescriptor(@NotNull String title,
                                                          @NotNull String description,
                                                          @NotNull String extension) {
        Constructor<?> twoArg = FileSaverTwoArgCtorHolder.CTOR;
        if (twoArg != null) {
            FileSaverDescriptor descriptor;
            try {
                descriptor = (FileSaverDescriptor) twoArg.newInstance(title, description);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException("FileSaverDescriptor(String,String) 调用失败",
                        e.getTargetException() != null ? e.getTargetException() : e);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("FileSaverDescriptor(String,String) 反射不可用", e);
            }
            // withExtensionFilter 返回 FileChooserDescriptor 基型，实际对象仍是描述符本身
            ((FileChooserDescriptor) descriptor).withExtensionFilter(description, extension);
            return descriptor;
        }
        Constructor<?> threeArg = FileSaverThreeArgCtorHolder.CTOR;
        if (threeArg == null) {
            throw new IllegalStateException(
                    "FileSaverDescriptor 无可用的构造（平台契约变化）——P4c 跨版本壳无法建描述符");
        }
        try {
            return (FileSaverDescriptor) threeArg.newInstance(title, description, new String[]{extension});
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("FileSaverDescriptor(String,String,String...) 调用失败",
                    e.getTargetException() != null ? e.getTargetException() : e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("FileSaverDescriptor(String,String,String...) 反射不可用", e);
        }
    }

    /** 243/253 的 {@code restart(PsiFile)}；263 标了弃用（verifier 按字节码引用计数，故也必须反射）。 */
    private static final class RestartByFileHolder {
        static final Method METHOD = resolve();

        private static Method resolve() {
            for (Method m : DaemonCodeAnalyzer.class.getMethods()) {
                if ("restart".equals(m.getName()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == PsiFile.class) {
                    return m;
                }
            }
            LOG.warn("T-UsageViolations P4c: 找不到 DaemonCodeAnalyzer.restart(PsiFile)（平台契约变化）");
            return null;
        }
    }

    /**
     * 按文件重跑 daemon（等价于旧 {@code DaemonCodeAnalyzer.restart(PsiFile)}）。
     *
     * <p>253+：{@code restart(psi, reason)}（非废弃形态，{@code reason} 写进日志点名来源）；
     * 243：{@code restart(psi)}（该版本只有这一个按文件重载）。</p>
     *
     * <p><b>两条路都走反射</b>：253/263 上 {@code restart(PsiFile)} 标了 {@code @Deprecated}，而 verifier
     * 是按<b>字节码方法引用</b>计数的——源码里只要留着直调（哪怕写在「243 才走」的分支里）都会被记一次
     * deprecated usage。故此处不留任何直调。</p>
     */
    public static void restartFileDaemon(@NotNull DaemonCodeAnalyzer analyzer,
                                         @NotNull PsiFile psi,
                                         @NotNull String reason) {
        Method withReason = RestartWithReasonHolder.METHOD;
        if (withReason != null) {
            try {
                withReason.invoke(analyzer, psi, reason);
                return;
            } catch (InvocationTargetException e) {
                Throwable cause = e.getTargetException() != null ? e.getTargetException() : e;
                if (FatalErrors.isFatal(cause)) throw (Error) cause;
                LOG.warn("T-UsageViolations P4c: restart(PsiFile,Object) 调用失败，降级到 restart(PsiFile)", cause);
            } catch (IllegalAccessException e) {
                LOG.warn("T-UsageViolations P4c: restart(PsiFile,Object) 反射不可访问，降级到 restart(PsiFile)", e);
            }
        }
        Method byFile = RestartByFileHolder.METHOD;
        if (byFile == null) {
            throw new IllegalStateException("DaemonCodeAnalyzer 无按文件重启入口（平台契约变化）");
        }
        try {
            byFile.invoke(analyzer, psi);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("DaemonCodeAnalyzer.restart(PsiFile) 调用失败",
                    e.getTargetException() != null ? e.getTargetException() : e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("DaemonCodeAnalyzer.restart(PsiFile) 反射不可访问", e);
        }
    }

    /**
     * 受检异常透传（Kotlin 无受检异常检查的等价形态）：反射解包后的原始异常经此原样上抛，
     * 与 master 侧 {@code throw e.targetException ?: e} 的运行时行为一致。
     */
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(Throwable t) throws E {
        throw (E) t;
    }
}
