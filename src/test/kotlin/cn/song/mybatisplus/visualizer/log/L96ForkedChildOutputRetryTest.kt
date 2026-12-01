package cn.song.mybatisplus.visualizer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * LESSONS **L96** 的**行为**执行者，打的是**真在用的链路**：`ForkedChildRunner`（`log/ForkedChildRunner.kt`）
 * ——`O147HistoryUpgradeTest.verifyLargeStringsInOneChildJvm` 调的就是它，两边共用同一份实现。
 *
 * ## 钉住的语义（逐条对应 L96 三件套 + 边界条款）
 *
 * ① **输出走文件**：真跑一次 `redirectErrorStream(true) + redirectOutput(file)` → 读回（[真实子进程输出重定向到文件后可读回]）。
 * ② **失败自曝现场**：断言级失败即打印横幅 + `attempt n/2` + exit + `log size=`/`mtime=`/`盘 free=` + 输出全文 + 完整命令行。
 * ③ **一次有界重试**：断言级失败恰好重试一次（attempts=2），首轮即绿不多 fork（attempts=1）。
 * ④ **两轮均败**：抛 `AssertionError`，消息里 first/second 两轮现场都在，真缺陷照常暴露。
 * ⑤ **边界**：超时（launcher 抛 ISE）与 fork 启动失败（`ProcessBuilder.start` 抛 IOException）**不重试**，原样上抛。
 *
 * ## 覆盖与不覆盖（如实标注）
 *
 * - **覆盖**：重试次数、现场字段、现场打印、双轮现场、异常类型与消息、真实重定向链路。
 * - **不覆盖**：CI runner 上那条「子 JVM exit 0 但读回缺行」的文件系统瞬态**本身**（单机不可复现）——
 *   本类用注入 [ForkLauncher] 的确定性形态代替它，钉的是「遇到该形态时机制怎么反应」。
 *
 * 现场打印走注入的 [ForkSpec.log] 收集器而不是重定向 `System.out`：不动全局状态，读数确定。
 */
class L96ForkedChildOutputRetryTest {

    private val logLines = mutableListOf<String>()

    @Before
    fun resetLog() {
        logLines.clear()
    }

    private fun spec(
        args: List<String> = listOf("java", "-cp", "child.jar", "Child"),
        output: File = File.createTempFile("l96-child", ".log").apply { deleteOnExit() },
        markers: List<String> = listOf("OK"),
        commandLine: String = "java -cp child.jar Child",
        launcher: ForkLauncher,
    ) = ForkSpec(
        label = "L96 test-child",
        args = args,
        output = output,
        successMarkers = markers,
        failureHeadline = "L96 子进程输出断言两轮均失败（确定性缺陷或真实写丢/读缺）",
        commandText = { commandLine },
        log = { logLines += it },
        launcher = launcher,
    )

    // ------------------------------------------------------------------
    // 断言级失败：一次重试吸收瞬态
    // ------------------------------------------------------------------

    /** 首轮「exit 0 但读回缺行」→ 重试一次即绿，且恰好用掉 2 次尝试（不是无限重试），首轮现场必须已打印。 */
    @Test
    fun `首轮读回缺行_一次有界重试吸收后转绿`() {
        var calls = 0
        val result = ForkedChildRunner.run(
            spec(
                launcher = { _, _ ->
                    calls++
                    if (calls == 1) {
                        ForkOutcome(exitCode = 0, output = "第一行\n") // 缺 OK 标记：runner 写丢/读缺形态
                    } else {
                        ForkOutcome(exitCode = 0, output = "第一行\nOK\n")
                    }
                },
            ),
        )
        assertEquals("必须重试一次（恰好 2 次尝试，不许无限重试）", 2, result.attempts)
        assertEquals("首轮失败后应再 fork 一次", 2, calls)
        assertEquals("最终一轮退出码应为 0", 0, result.exitCode)
        assertTrue("最终输出应含 OK：${result.output}", result.output.contains("OK"))
        assertTrue("首轮现场必须留在返回值里：${result.firstFailure}", result.firstFailure!!.contains("attempt 1/2"))
        assertTrue(
            "首轮失败必须打印横幅（不打＝CI 瞬态红只剩盲区堆栈）：$logLines",
            logLines.any { it == "=== L96 test-child FAILED（输出缺 OK 标记）attempt 1，重试一次 ===" },
        )
        assertTrue(
            "首轮现场必须含 attempt/exit/文件 stat/磁盘/输出全文：$logLines",
            logLines.any {
                it.contains("attempt 1/2：输出缺 OK 标记") && it.contains("log size=") &&
                    it.contains("mtime=") && it.contains("盘 free=") && it.contains("第一行")
            },
        )
        assertTrue("首轮现场必须含完整命令行：$logLines", logLines.any { it.contains("java -cp child.jar Child") })
        assertTrue("首轮现场必须有收尾标记：$logLines", logLines.contains("=== end L96 test-child diag ==="))
    }

    /** 首轮就绿 ⇒ 只 fork 一次（重试不能变成常态成本），且不打印任何现场噪音。 */
    @Test
    fun `首轮即绿_不额外fork`() {
        var calls = 0
        val result = ForkedChildRunner.run(
            spec(launcher = { _, _ -> calls++; ForkOutcome(exitCode = 0, output = "OK\n") }),
        )
        assertEquals(1, result.attempts)
        assertEquals("首轮成功不得再 fork", 1, calls)
        assertEquals(null, result.firstFailure)
        assertTrue("成功路径不得打印现场噪音：$logLines", logLines.isEmpty())
    }

    // ------------------------------------------------------------------
    // 两轮同败：真缺陷照常暴露，且带双轮现场
    // ------------------------------------------------------------------

    /** 确定性失败（内容恒不符）两轮同败 ⇒ 抛 AssertionError，消息含两轮现场与命令行/文件 stat/磁盘/输出全文。 */
    @Test
    fun `两轮同败_抛带双轮现场的断言错误`() {
        val outFile = File.createTempFile("l96-child", ".log").apply { deleteOnExit() }
        val error = try {
            ForkedChildRunner.run(spec(output = outFile, launcher = { _, _ -> ForkOutcome(0, "只有半行") }))
            fail("两轮同败必须抛 AssertionError")
            return
        } catch (e: AssertionError) {
            e
        }
        val message = error.message.orEmpty()
        assertTrue("必须带头部文案：$message", message.contains("L96 子进程输出断言两轮均失败"))
        assertTrue("必须带第一轮现场：$message", message.contains("attempt 1/2"))
        assertTrue("必须带第二轮现场：$message", message.contains("attempt 2/2"))
        assertTrue("现场必须含输出文件 stat：$message", message.contains("log size=") && message.contains("mtime="))
        assertTrue("现场必须含磁盘 freeSpace：$message", message.contains("盘 free=") && message.contains("MB"))
        assertTrue("现场必须含输出全文：$message", message.contains("只有半行"))
        // 完整命令行不在最终异常里（O147 的既有形态：异常只带 first/second 现场，命令行走 `=== command ===` 段），
        // 所以这里钉打印面——「自曝现场」这条规则的判据是**日志里有**，不是异常里有。
        assertTrue("现场必须打印完整命令行：$logLines", logLines.any { it.contains("java -cp child.jar Child") })
        assertTrue("命令行必须有独立分段标记：$logLines", logLines.contains("=== command ==="))
        assertTrue("两轮现场都要打印过：$logLines", logLines.any { it.contains("attempt 1/2") })
    }

    /** exit≠0 也归「断言级失败」（走重试），但两轮同败同样带现场。 */
    @Test
    fun `exit非零两轮同败_带现场抛错`() {
        val error = try {
            ForkedChildRunner.run(spec(launcher = { _, _ -> ForkOutcome(1, "boom") }))
            fail("两轮 exit=1 必须抛 AssertionError")
            return
        } catch (e: AssertionError) {
            e
        }
        val message = error.message.orEmpty()
        assertTrue("必须点明 exit 读数：$message", message.contains("exit=1（期望 0）"))
        assertTrue("两轮都在：$message", message.contains("attempt 2/2"))
        assertTrue("exit≠0 走的是重试通道：$logLines", logLines.any { it.contains("attempt 1/2") })
    }

    // ------------------------------------------------------------------
    // 边界：超时/启动失败不重试
    // ------------------------------------------------------------------

    /** 超时（launcher 抛 ISE）不重试：异常原样上抛，只 fork 一次，且不打印重试横幅。 */
    @Test
    fun `超时不重试_原样抛出且只fork一次`() {
        var calls = 0
        val error = try {
            ForkedChildRunner.run(
                spec(launcher = { _, _ ->
                    calls++
                    throw IllegalStateException("String child timeout: build/o147-string-child.log")
                }),
            )
            fail("超时必须原样抛出，不得被重试吞掉")
            return
        } catch (e: IllegalStateException) {
            e
        }
        assertTrue("异常语义必须原样保留：${error.message}", error.message!!.contains("String child timeout"))
        assertEquals("超时属于非断言级失败：不得重试", 1, calls)
        assertTrue("超时不得打印断言级失败横幅：$logLines", logLines.isEmpty())
    }

    /** fork 启动失败（`ProcessBuilder.start` 抛 IOException）不重试：真跑一次不存在的可执行文件。 */
    @Test
    fun `启动失败不重试_原样抛出`() {
        val out = File.createTempFile("l96-no-such-child", ".log").apply { deleteOnExit() }
        val bogus = File(System.getProperty("java.io.tmpdir"), "l96-no-such-binary-${System.nanoTime()}")
        val error = try {
            ForkedChildRunner.run(
                spec(
                    args = listOf(bogus.absolutePath),
                    output = out,
                    launcher = FileForkLauncher(timeoutSeconds = 60),
                ),
            )
            fail("启动失败必须原样上抛，不得被重试吞掉")
            return
        } catch (e: IOException) {
            e
        }
        assertTrue("异常应来自 ProcessBuilder.start：${error.message}", error.message.orEmpty().isNotEmpty())
        assertTrue("启动失败属于非断言级失败：不得打印重试横幅，实际=$logLines", logLines.isEmpty())
        assertEquals("启动失败不得产生输出文件内容", 0L, out.length())
    }

    // ------------------------------------------------------------------
    // 真实子进程：输出走文件重定向这条链路本身可用
    // ------------------------------------------------------------------

    /**
     * 真跑一次 fork：`redirectErrorStream(true) + redirectOutput(file)` → 读回文件。
     *
     * 走的是 [ForkSpec] 的**默认** [FileForkLauncher]（不注入），钉的正是「输出走文件」这一段：若哪天有人把
     * 重定向改成管道或干脆不写文件，本用例立刻红。用当前 JVM 的 `java -version`，不依赖外部工具与网络。
     */
    @Test
    fun `真实子进程输出重定向到文件后可读回`() {
        val javaHome = System.getProperty("java.home")
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val javaBin = File(javaHome, "bin/" + if (isWindows) "java.exe" else "java")
        assertTrue("前置：当前 JVM 的 java 可执行文件应存在：$javaBin", javaBin.isFile)

        val out = File.createTempFile("l96-real-child", ".log").apply { deleteOnExit() }
        val result = ForkedChildRunner.run(
            ForkSpec(
                label = "L96 real-child",
                args = listOf(javaBin.absolutePath, "-version"),
                output = out,
                successMarkers = listOf("version"),
                failureHeadline = "L96 真实子进程输出重定向失败",
                commandText = { "${javaBin.absolutePath} -version" },
                timeoutSeconds = 60,
                log = { logLines += it },
            ),
        )
        assertEquals("首轮即绿：真跑不该触发重试", 1, result.attempts)
        assertEquals("子进程退出码应为 0", 0, result.exitCode)
        assertTrue(
            "重定向文件应已落盘且非空（size=${out.length()}B）",
            out.length() > 0 && out.readText().isNotBlank(),
        )
        assertTrue("读回内容应含 version 字样：${result.output}", result.output.contains("version"))
        assertTrue("成功路径不得打印现场噪音：$logLines", logLines.isEmpty())
    }
}
