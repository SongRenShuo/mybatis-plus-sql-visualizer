package cn.song.mybatisplus.visualizer.log

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * LESSONS **L96** 的**唯一实现**：测试侧 fork 子进程跑「输出走文件重定向 → 读回 → 断言内容」这条链路的
 * 共享基建。抽自 `O147HistoryUpgradeTest.verifyLargeStringsInOneChildJvm` 里原有的 private 内联实现，
 * 目的只有一个：**让行为测试钉的是真在用的那份代码**，而不是另写一份参考复刻。
 *
 * ## 规则原文的三件套（逐条对应到本文件的字段/分支）
 *
 * ① **输出走文件**：子进程一律 `redirectErrorStream(true) + redirectOutput(file)`，父侧读文件而不是管道
 *    （[FileForkLauncher]）。
 * ② **失败自曝现场**：断言级失败时打印 `attempt n/2：<problems>；log size=…B mtime=… <盘>/盘 free=…MB`
 *    + 输出全文 + 完整命令行 + 诊断拷贝钩子（[run] 的首轮失败分支）。
 * ③ **一次有界重试**：断言级失败重试**一次**（[MAX_ATTEMPTS] = 2，不是无限重试）；两轮均败抛
 *    `AssertionError`，消息里 first/second 两轮现场都在。
 *
 * ## 边界条款：只有「断言级」失败才重试
 *
 * 超时与 fork 启动失败由 [ForkLauncher] 以**异常**形式抛出，[run] 不捕获、不重试，原样上抛——它们不是
 * 文件系统瞬态，重试只会把真问题拖成两倍耗时。对应 L96 原文「重试吸收只对断言级失败成立」。
 *
 * ## 为什么在测试侧而不是 `src/main`
 *
 * `src/main` 里没有等价实现（`ProcessHandle` 那套是 attach 链路，不是 fork 子进程），这条规则约束的是
 * **测试基建**的代码形态，抽进生产源码会让 CI 专用诊断设施进入插件运行时。
 */

/** 一轮 fork 的产物：退出码 + 读回的输出全文（其余现场字段由 [ForkedChildRunner.run] 补齐）。 */
class ForkOutcome(val exitCode: Int, val output: String)

/**
 * 一次 fork 的启动器：给定完整命令行与输出文件，跑完并读回输出。
 *
 * **契约**：超时 / 启动失败必须以**异常**形式抛出（[ForkedChildRunner.run] 视为非断言级失败，不重试）；
 * 正常退出（无论退出码）一律返回 [ForkOutcome]，由调用方的断言策略判成败。
 */
fun interface ForkLauncher {
    fun launch(args: List<String>, output: File): ForkOutcome
}

/**
 * 默认启动器：`redirectErrorStream(true) + redirectOutput(file)` + 有界等待 + 读回文件。
 *
 * 输出走文件而不是管道，是因为管道在高并发 runner 上会因父侧未及时读而阻塞子进程；代价是引入
 * 「进程 exit 0 但读回缺行」的文件系统瞬态（L96 的成因），对策即本文件的现场 + 一次重试。
 *
 * @param timeoutSeconds 有界等待上限；超时抛 `IllegalStateException`（[run] 不重试，原样上抛）
 * @param timeoutMessage 超时消息模板（保留各调用方既有措辞，CI 日志按它排障）
 */
class FileForkLauncher(
    private val timeoutSeconds: Long,
    private val timeoutMessage: (File) -> String = { "子进程超时（${timeoutSeconds}s 未退出）：$it" },
) : ForkLauncher {

    override fun launch(args: List<String>, output: File): ForkOutcome {
        val process = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(output).start()
        try {
            check(process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) { timeoutMessage(output) }
            return ForkOutcome(process.exitValue(), output.readText())
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}

/**
 * 一次带自曝现场与一次有界重试的 fork 规格。字段全部与「现场」一一对应：
 * [label] / [failureHeadline] 决定文案，[commandText] / [output] / [freeSpaceRoot] 决定现场字段，
 * [onFirstFailure] 决定诊断拷贝，[log] 决定现场往哪打印（测试里可注入收集器，生产默认 stdout）。
 *
 * @param label 诊断标签：失败横幅 `=== <label> FAILED（…）attempt 1，重试一次 ===` 与收尾
 *   `=== end <label> diag ===`
 * @param args 完整命令行（原样喂给 [launcher]）
 * @param output 子进程输出文件（`redirectOutput` 目标；现场里的 size/mtime 读数也取自它）
 * @param successMarkers 输出必须包含的标记，缺一即断言级失败（可空列表＝只判退出码）
 * @param failureHeadline 两轮均败时 `AssertionError` 的头部文案（各调用方保留自己的措辞）
 * @param commandText 完整命令行文本，首轮失败时打印在 `=== command ===` 之后
 * @param freeSpaceRoot 现场里磁盘可用空间的读数基准
 * @param diskLabel 现场里磁盘读数的前缀标签（如 `build/`，拼成 `<diskLabel>盘 free=…MB`）
 * @param timeoutSeconds 有界等待上限（默认 [ForkedChildRunner.DEFAULT_TIMEOUT_SECONDS]）
 * @param timeoutMessage 超时消息模板（透传给默认 [FileForkLauncher]）
 * @param log 现场打印出口（默认 stdout；测试注入收集器以免动全局 `System.out`）
 * @param onFirstFailure 首轮失败时的诊断拷贝钩子（抛异常不影响主流程，也不会吞掉最终断言错误）
 * @param launcher 启动器（默认真 fork；测试可注入以确定性构造瞬态/超时）
 */
class ForkSpec(
    val label: String,
    val args: List<String>,
    val output: File,
    val successMarkers: List<String>,
    val failureHeadline: String,
    val commandText: () -> String,
    val freeSpaceRoot: File = File(System.getProperty("user.dir")),
    val diskLabel: String = "build/",
    val timeoutSeconds: Long = ForkedChildRunner.DEFAULT_TIMEOUT_SECONDS,
    val timeoutMessage: (File) -> String = { "子进程超时（${timeoutSeconds}s 未退出）：$it" },
    val log: (String) -> Unit = { println(it) },
    val onFirstFailure: (() -> Unit)? = null,
    val launcher: ForkLauncher = FileForkLauncher(timeoutSeconds, timeoutMessage),
)

/**
 * 一次 [ForkedChildRunner.run] 的读数。
 *
 * @param attempts 实际用掉的尝试次数（1＝首轮即绿或非断言级失败上抛；2＝重试一次后成功）
 * @param exitCode 最终那一轮的退出码
 * @param output 最终那一轮读回的输出全文
 * @param firstFailure 首轮失败现场（首轮即绿时 `null`）
 */
class ForkRunResult(
    val attempts: Int,
    val exitCode: Int,
    val output: String,
    val firstFailure: String?,
)

/**
 * L96 执行器：**一次**有界重试 + 失败自曝现场 + 两轮均败带双轮现场抛错。
 *
 * 调用方（`O147HistoryUpgradeTest` 的真实子 JVM 验证、`L96ForkedChildOutputRetryTest` 的机制断言）
 * 用的是同一份实现——这正是本类存在的理由：规则被钉在真在用的代码上。
 */
object ForkedChildRunner {

    /** 有界等待默认上限。单 JVM 顺序解析全部大夹具（含 129MiB）实测需放宽到 300s。 */
    const val DEFAULT_TIMEOUT_SECONDS = 300L

    /** 尝试上限：原始一轮 + 重试一轮。**不许无限重试**，也不许多轮（真缺陷只该多付一次 fork）。 */
    const val MAX_ATTEMPTS = 2

    /**
     * 跑一轮带自曝现场与一次有界重试的 fork。
     *
     * @return 成功时的读数（[ForkRunResult.attempts] 为 1 或 2）
     * @throws AssertionError 两轮均断言级失败——消息含 first/second 两轮现场
     * @throws Exception [ForkLauncher] 抛出的超时/启动失败异常，原样上抛（**不重试**，L96 边界条款）
     */
    fun run(spec: ForkSpec): ForkRunResult {
        var firstFailure: String? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            // 超时/启动失败：launcher 抛异常 ⇒ 这里不捕获、不重试，原样上抛（L96 边界条款）
            val outcome = spec.launcher.launch(spec.args, spec.output)
            val problems = buildList {
                if (outcome.exitCode != 0) add("exit=${outcome.exitCode}（期望 0）")
                spec.successMarkers
                    .filterNot { outcome.output.contains(it) }
                    .forEach { add("输出缺 $it 标记") }
            }
            if (problems.isEmpty()) {
                return ForkRunResult(attempt + 1, outcome.exitCode, outcome.output, firstFailure)
            }
            val failure = "attempt ${attempt + 1}/$MAX_ATTEMPTS：${problems.joinToString("; ")}；" +
                "log size=${spec.output.length()}B mtime=${spec.output.lastModified()} " +
                "${spec.diskLabel}盘 free=${spec.freeSpaceRoot.freeSpace / (1024 * 1024)}MB\n${outcome.output}"
            if (attempt == 0) {
                // ① 失败即自曝现场（不打这段，CI 瞬态红只剩一行盲区堆栈）
                spec.log("=== ${spec.label} FAILED（${problems.joinToString("; ")}）attempt 1，重试一次 ===")
                spec.log(failure)
                spec.log("=== command ===")
                spec.log(spec.commandText())
                spec.onFirstFailure?.let { hook ->
                    runCatching(hook).onFailure { spec.log("${spec.label} diag hook failed: $it") }
                }
                spec.log("=== end ${spec.label} diag ===")
                firstFailure = failure
            } else {
                // ③ 两轮现场都带进最终异常——指纹不符这类真缺陷照常暴露，瞬态已被上一轮重试吸收
                throw AssertionError(
                    "${spec.failureHeadline}:\nfirst: $firstFailure\n\nsecond: $failure",
                )
            }
        }
        // MAX_ATTEMPTS >= 2 时循环内必 return 或 throw；留兜底只为让编译器满意。
        throw IllegalStateException("ForkedChildRunner 未产出结果（MAX_ATTEMPTS=$MAX_ATTEMPTS）")
    }
}
