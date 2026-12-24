package cn.song.mybatisplus.visualizer.util

import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.ThrowableComputable

/**
 * T-UsageViolations P3：阻塞读动作的唯一入口（替代 `ReadAction.compute(ThrowableComputable)`）。
 *
 * 平台在 262+ 把 `ReadAction.compute(ThrowableComputable)` 标为废弃，建议改用
 * `ReadAction.nonBlocking(Callable)` 或 `ReadAction.computeBlocking(ThrowableComputable)`；
 * 后者 **243 不存在**（243 的 `ReadAction` 只有 `run`/`compute`/`computeCancellable`/`nonBlocking`），
 * 故不能直接换过去——那会让 243 编译目标过不去。
 *
 * 本函数转调 `Application.runReadAction(ThrowableComputable)`：**243 的 `ReadAction.compute`
 * 实现体逐字就是它**（`ReadAction.java:65` `return ApplicationManager.getApplication()
 * .runReadAction(action);`），所以换过来在三个目标版本上都是同一段字节码语义，行为完全等价；
 * 而 `Application.runReadAction` 在 263 仍未废弃（只有 `hasWriteAction` 等少数方法被标废弃）。
 *
 * 命名保留 `ReadAction` 字样：`convention` 的 `edtReadContract` / `createFileFromText` 守卫按
 * 「文件内出现 ReadAction」判读权限自包，改叫别的名字会让这些文件静默落进违规面。
 */
internal fun <T, E : Throwable> computeReadAction(computation: ThrowableComputable<T, E>): T =
    ApplicationManager.getApplication().runReadAction(computation)
