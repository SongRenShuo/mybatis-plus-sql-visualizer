// T-SyncK2JMaster183 自 master util/ReadActionCompat.kt 顶层函数移植
package cn.song.mybatisplus.visualizer.util;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.ThrowableComputable;
import org.jetbrains.annotations.NotNull;

/**
 * T-UsageViolations P3：阻塞读动作的唯一入口（替代 {@code ReadAction.compute(ThrowableComputable)}）。
 *
 * <p>平台在 262+ 把 {@code ReadAction.compute(ThrowableComputable)} 标为废弃，建议改用
 * {@code ReadAction.nonBlocking(Callable)} 或 {@code ReadAction.computeBlocking(ThrowableComputable)}；
 * 后者 <b>243 不存在</b>（243 的 {@code ReadAction} 只有 {@code run}/{@code compute}/{@code computeCancellable}/
 * {@code nonBlocking}），故不能直接换过去——那会让 243 编译目标过不去。</p>
 *
 * <p>本函数转调 {@code Application.runReadAction(ThrowableComputable)}：<b>243 的 {@code ReadAction.compute}
 * 实现体逐字就是它</b>（{@code ReadAction.java:65} {@code return ApplicationManager.getApplication()
 * .runReadAction(action);}），所以换过来在三个目标版本上都是同一段字节码语义，行为完全等价；
 * 而 {@code Application.runReadAction} 在 263 仍未废弃（只有 {@code hasWriteAction} 等少数方法被标废弃）。</p>
 *
 * <p>命名保留 {@code ReadAction} 字样：{@code convention} 的 {@code edtReadContract} /
 * {@code createFileFromText} 守卫按「文件内出现 ReadAction」判读权限自包，改叫别的名字会让这些文件
 * 静默落进违规面。</p>
 *
 * <p>Kotlin 顶层函数 {@code computeReadAction} 的 Java 承载（{@code internal} → {@code public}）。
 * 类型界照 master 写 {@code E extends Throwable}（平台 {@link ThrowableComputable} 的界实测是
 * {@code E extends Throwable}，javap 2024.1 util_rt.jar 复核）。</p>
 */
public final class ReadActionCompatKt {

    private ReadActionCompatKt() {
    }

    /**
     * 在阻塞读动作内求值 {@code computation}。
     *
     * @param computation 读动作体
     * @return 读动作体的返回值
     */
    public static <T, E extends Throwable> T computeReadAction(@NotNull ThrowableComputable<T, E> computation)
            throws E {
        return ApplicationManager.getApplication().runReadAction(computation);
    }
}
