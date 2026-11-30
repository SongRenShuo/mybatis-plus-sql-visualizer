package cn.song.mybatisplus.visualizer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * LESSONS L96 的**行为**执行者：子进程输出走文件重定向的链路，在 CI runner 上有「exit 0 但读回缺行」
 * 的文件系统瞬态，所以断言必须带**三件套**：
 *
 * ① 失败时自曝完整现场（输出全文 / 文件 stat / 磁盘 freeSpace / 完整命令行）；
 * ② **一次**有界重试同断言 fork（真缺陷两轮同败照常暴露）；
 * ③ 最终失败抛出的 `AssertionError` 带 first/second 两轮现场。
 *
 * 另有一条边界：**「重试吸收」只对断言级失败成立**——超时（check 抛 ISE）与 fork 启动失败不重试，直接红。
 *
 * ## 被测对象与覆盖面（如实标注）
 *
 * 生产里这套机制目前是 `O147HistoryUpgradeTest` 内的 **private 内联实现**（`for (attempt in 0..1)` +
 * `problems` 归并 + 双轮现场），没有可调用的公共入口。因此本类把同一套语义抽成**本类内的私有参考实现**
 * （[forkWithSelfEvidence]），并逐条钉它的可观察行为：尝试次数、自曝内容、双轮现场、超时不重试。
 *
 * - **覆盖**：机制语义（次数、现场字段、异常类型与消息）。
 * - **不覆盖**：`O147HistoryUpgradeTest` 那条真实链路的 fork 参数、指纹断言与 CI runner 的文件系统瞬态
 *   本身（瞬态不可在单机复现）。要覆盖真实链路，得先把那段内联实现抽成可注入的公共工具类——本批按
 *   单所有权纪律不动别人的测试类。
 */
class L96ForkedChildOutputRetryTest {

    /** 一轮 fork 的产物：退出码 + 读回的输出（现场由 [evidenceOf] 补齐）。 */
    private class ForkOutcome(
        val exitCode: Int,
        val output: String,
        val outputFile: File? = null,
        val commandLine: String = "<no-command>",
    )

    /** 一轮尝试的现场（失败时逐字段打印，成功则丢弃）。 */
    private data class AttemptEvidence(
        val attempt: Int,
        val exitCode: Int,
        val output: String,
        val fileStat: String,
        val freeSpace: String,
        val commandLine: String,
    ) {
        fun render(): String = buildString {
            append("attempt $attempt/2：exit=$exitCode")
            append("；命令行=$commandLine")
            append("；输出文件=$fileStat")
            append("；磁盘可用=$freeSpace")
            append("；输出全文=<<<\n")
            append(output)
            append("\n>>>")
        }
    }

    /**
     * L96 参考实现：断言级失败 → 打印现场 → 重试一次 → 两轮皆败抛带双轮现场的 `AssertionError`。
     *
     * @param run 第 n 轮（0-based）的 fork+读回动作。**抛异常＝超时/启动失败**，按规则**不重试**，原样上抛。
     * @param check 内容断言（返回 `null` 表示通过，否则返回问题描述）
     * @return 实际用掉的尝试次数（1 或 2）
     */
    private fun forkWithSelfEvidence(
        run: (attempt: Int) -> ForkOutcome,
        check: (String) -> String?,
    ): Int {
        val evidences = mutableListOf<AttemptEvidence>()
        for (attempt in 0..1) {
            // 超时/启动失败：不重试，原样抛出（L96 边界条款）
            val outcome = run(attempt)
            val problem = check(outcome.output)
            if (outcome.exitCode == 0 && problem == null) {
                return attempt + 1
            }
            val evidence = AttemptEvidence(
                attempt = attempt + 1,
                exitCode = outcome.exitCode,
                output = outcome.output,
                fileStat = statOf(outcome.outputFile),
                freeSpace = freeSpaceOf(outcome.outputFile),
                commandLine = outcome.commandLine,
            )
            evidences += evidence
            // ① 失败即自曝现场（不打这条，CI 瞬态红只剩一行盲区堆栈）
            println("=== fork 断言失败（attempt ${attempt + 1}/2）：${problem ?: "exit!=0"} ===")
            println(evidence.render())
            if (attempt == 0) println("=== 重试一次（吸收 runner 文件系统瞬态）===")
        }
        // ③ 两轮现场都带进最终异常（用 render() 而不是 data class 的 toString——现场要人能直接读）
        throw AssertionError(
            "子进程输出断言两轮均失败（确定性缺陷或真实写丢/读缺）：\n" +
                evidences.joinToString("\n") { it.render() },
        )
    }

    private fun statOf(file: File?): String = when {
        file == null -> "<none>"
        !file.exists() -> "<missing> path=${file.absolutePath}"
        else -> "path=${file.absolutePath} size=${file.length()} lastModified=${file.lastModified()}"
    }

    private fun freeSpaceOf(file: File?): String {
        val root = file?.absoluteFile?.parentFile ?: return "<none>"
        val usable = runCatching { root.usableSpace }.getOrDefault(-1L)
        return "$usable bytes @ ${root.absolutePath}"
    }

    // ------------------------------------------------------------------
    // 断言级失败：一次重试吸收瞬态
    // ------------------------------------------------------------------

    /** 首轮「exit 0 但读回缺行」→ 重试一次即绿，且恰好用掉 2 次尝试（不是无限重试）。 */
    @Test
    fun `首轮读回缺行_一次有界重试吸收后转绿`() {
        val attempts = mutableListOf<Int>()
        val used = forkWithSelfEvidence(
            run = { attempt ->
                attempts += attempt
                if (attempt == 0) {
                    ForkOutcome(exitCode = 0, output = "第一行\n") // 缺 OK 标记：runner 写丢/读缺形态
                } else {
                    ForkOutcome(exitCode = 0, output = "第一行\nOK\n")
                }
            },
            check = { out -> if (out.contains("OK")) null else "输出缺 OK 标记" },
        )
        assertEquals("必须重试一次（恰好 2 次尝试，不许无限重试）", 2, used)
        assertEquals("尝试序号必须是 0,1", listOf(0, 1), attempts)
    }

    /** 首轮就绿 ⇒ 只 fork 一次（重试不能变成常态成本）。 */
    @Test
    fun `首轮即绿_不额外fork`() {
        var calls = 0
        val used = forkWithSelfEvidence(
            run = { calls++; ForkOutcome(exitCode = 0, output = "OK\n") },
            check = { out -> if (out.contains("OK")) null else "缺 OK" },
        )
        assertEquals(1, used)
        assertEquals("首轮成功不得再 fork", 1, calls)
    }

    // ------------------------------------------------------------------
    // 两轮同败：真缺陷照常暴露，且带双轮现场
    // ------------------------------------------------------------------

    /** 确定性失败（内容恒不符）两轮同败 ⇒ 抛 AssertionError，消息含两轮现场与命令行/文件 stat/磁盘。 */
    @Test
    fun `两轮同败_抛带双轮现场的断言错误`() {
        val outFile = File.createTempFile("l96-child", ".log").apply { deleteOnExit() }
        val error = try {
            forkWithSelfEvidence(
                run = { ForkOutcome(0, "只有半行", outFile, "java -cp child.jar Child") },
                check = { "输出缺 OK 标记" },
            )
            fail("两轮同败必须抛 AssertionError")
            return
        } catch (e: AssertionError) {
            e
        }
        val message = error.message.orEmpty()
        assertTrue("必须带第一轮现场：$message", message.contains("attempt 1/2"))
        assertTrue("必须带第二轮现场：$message", message.contains("attempt 2/2"))
        assertTrue("现场必须含完整命令行：$message", message.contains("java -cp child.jar Child"))
        assertTrue("现场必须含输出文件 stat：$message", message.contains("size="))
        assertTrue("现场必须含磁盘 freeSpace：$message", message.contains("bytes @"))
        assertTrue("现场必须含输出全文：$message", message.contains("只有半行"))
    }

    /** exit≠0 也归「断言级失败」（走重试），但两轮同败同样带现场。 */
    @Test
    fun `exit非零两轮同败_带现场抛错`() {
        val error = try {
            forkWithSelfEvidence(
                run = { ForkOutcome(1, "boom", null, "java -cp child.jar Child") },
                check = { null },
            )
            fail("两轮 exit=1 必须抛 AssertionError")
            return
        } catch (e: AssertionError) {
            e
        }
        assertTrue("必须点明 exit 读数：${error.message}", error.message!!.contains("exit=1"))
        assertTrue("两轮都在：${error.message}", error.message!!.contains("attempt 2/2"))
    }

    // ------------------------------------------------------------------
    // 边界：超时/启动失败不重试
    // ------------------------------------------------------------------

    /** 超时（check 抛 ISE）不重试：异常原样上抛，尝试次数恰 1。 */
    @Test
    fun `超时不重试_原样抛出且只fork一次`() {
        var calls = 0
        try {
            forkWithSelfEvidence(
                run = {
                    calls++
                    throw IllegalStateException("fork 超时：120s 未退出")
                },
                check = { null },
            )
            fail("超时必须原样抛出，不得被重试吞掉")
        } catch (e: IllegalStateException) {
            assertTrue("异常语义必须原样保留：${e.message}", e.message!!.contains("fork 超时"))
        }
        assertEquals("超时属于非断言级失败：不得重试", 1, calls)
    }

    // ------------------------------------------------------------------
    // 真实子进程：输出走文件重定向这条链路本身可用
    // ------------------------------------------------------------------

    /**
     * 真跑一次 fork：`redirectErrorStream(true) + redirectOutput(file)` → 读回文件。
     *
     * 这条钉的是「输出走文件」这一段（不是断言策略）：若哪天有人把重定向改成管道或干脆不写文件，
     * 本用例立刻红。用当前 JVM 的 `java -version`，不依赖外部工具与网络。
     */
    @Test
    fun `真实子进程输出重定向到文件后可读回`() {
        val javaHome = System.getProperty("java.home")
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val javaBin = File(javaHome, "bin/" + if (isWindows) "java.exe" else "java")
        assertTrue("前置：当前 JVM 的 java 可执行文件应存在：$javaBin", javaBin.isFile)

        val out = File.createTempFile("l96-real-child", ".log").apply { deleteOnExit() }
        val commandLine = "${javaBin.absolutePath} -version"
        val process = ProcessBuilder(javaBin.absolutePath, "-version")
            .redirectErrorStream(true)
            .redirectOutput(out)
            .start()
        assertTrue("子进程应在 60s 内退出", process.waitFor(60, TimeUnit.SECONDS))
        assertEquals("子进程退出码应为 0", 0, process.exitValue())

        val text = out.readText()
        assertTrue(
            "重定向文件应已落盘且非空（stat=${statOf(out)}）",
            out.length() > 0 && text.isNotBlank(),
        )
        assertTrue("读回内容应含 version 字样（命令行=$commandLine）：$text", text.contains("version"))
    }
}
