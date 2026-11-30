package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * **L94 守卫**：构建脚本的「环境硬校验」不得写在**任务配置期**。
 *
 * ## 守什么
 *
 * L94（2026-11-21 用户报「无法启动沙盒」，IDE 弹 `Unable to warm-up Gradle task model`）：`register` 块内的
 * `error(...)` / `throw` 在 IDE Gradle 同步时**必然被执行**——同步会遍历全部任务触发惰性创建（task model
 * warm-up 与 IdeaModelBuilder 两条路径）。任一任务配置期抛异常＝**整树同步失败**，IDE 里所有 Gradle 驱动能力
 * （runIde 沙盒、构建、测试、任务清单）全不可用。根因：本机 gradle 缓存丢 verifier-cli jar，
 * `buildSrc/src/main/kotlin/mpv-verification.gradle.kts` 三处 classpath 扫描 `?: error(...)` 在配置期抛
 * `IllegalStateException`。
 *
 * 判据（[configTimeEnvCheckViolations]）：一条硬失败语句同时满足
 *
 * 1. **在配置期**——不在执行期 lambda（`doFirst` / `doLast` / `argumentProviders` / `onlyIf` …）里，
 *    也不在构建脚本的 `fun` 体内（辅助函数的调用时机静态判不出，见「不守什么」第 3 条）；
 * 2. **由环境/产物探测触发**——语句 ±6 行内出现文件系统/缓存探测令牌（`isDirectory` / `isFile` /
 *    `.exists()` / `File(` / `resolve(` / `layout.` / `transforms` …）；
 * 3. **不依赖命令行任务名**——±12 行内没有 `startParameter` / `taskNames`（L94 原文：只拦「命令行直接点名」
 *    的守卫是允许的形态，它只在被点名时求值）；
 * 4. **不由显式 `-P` 属性门控**——±12 行内有 `gradleProperty("…").orNull == "true"` 这类显式开关时不算违规：
 *    默认同步路径不会进入该分支（L94 的病根是**无条件**求值）。反过来，谁把门控去掉，本判据立刻转红。
 *
 * ## 不守什么
 *
 * 1. **不判 `?: 默认值`**（elvis 取默认）：那不是硬校验，`?: false` / `?: 3` 在仓内是主流写法，
 *    一刀切会造几百条误报。只有 `error(...)` / `throw` / `require { }` / `check { }` 才算硬失败。
 * 2. **不判执行期里的同一批校验**：`doFirst { requireVerifierCliJar() }` 正是 L94 指定的修法，
 *    它就该在缺件时秒级红。
 * 3. **不判构建脚本 `fun` 体内的硬失败**：`mpv-testing.gradle.kts` / `engine-jar/build.gradle.kts` 有大批
 *    `fun` 体里的 `check { }`（引擎投影、桶覆盖自检），它们由 `doLast` 调用、读写产物，属执行期。静态判不出
 *    「这个函数被谁调用」，故按「不判」处理——漏报面，不是过报面；真正的回归形态（任务配置块里的
 *    `classpath(scan() ?: error(…))`）仍在面内。
 * 4. **不判 `StopExecutionException`**：那是「跳过本任务」的语义（`verifyMarketplaceRefresh` 的 doFirst 用它
 *    跳过缺件），不炸同步。
 */
class BuildScriptEnvCheckPhaseGuardTest {

    /**
     * 判定内核：入参是**原始脚本文本**（内部自己 [LessonsSourceScan.codeOnly] 涂白字符串——脚本里
     * `"…"` 中含花括号的模板不少，涂白后块结构才配得准）。
     *
     * 门控窗口另取一份**剥注释但保留字符串**的等长文本（[LessonsSourceScan.commentFree]）：属性门控的
     * 形态是 `gradleProperty("gifRobotServer").orNull == "true"`，属性名就在字符串里——在涂白文本上判，
     * 属性名变成空串，`"[^"]+"` 永不匹配，于是**每一处 `-P` 门控过的检查都被误判成违规**
     * （2026-11-30 实测：`build.gradle.kts:203` 的 `-PgifRobotServer` 分支被点名）。两份文本等长、
     * 行号不变（夹具的共同约定），故下标可以混用。
     */
    internal fun configTimeEnvCheckViolations(scripts: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, raw) in scripts) {
            val code = LessonsSourceScan.codeOnly(raw)
            val keepStrings = LessonsSourceScan.commentFree(raw)
            val fns = LessonsSourceScan.fnSites(code)
            for (m in HARD_FAIL.findAll(code)) {
                val at = m.range.first
                if (LessonsSourceScan.enclosingFn(fns, at) != null) continue // 函数体：调用时机判不出
                if (enclosingHeaders(code, at).any { header -> EXECUTION_PHASE.any { header.contains(it) } }) continue
                val envWindow = window(keepStrings, at, 6, 6)
                if (!ENV_PROBE.containsMatchIn(envWindow)) continue
                val gateWindow = window(keepStrings, at, 12, 12)
                if (TASK_NAME_GATE.containsMatchIn(gateWindow)) continue
                if (PROPERTY_GATE.containsMatchIn(gateWindow)) continue
                out += "$path:${LessonsSourceScan.lineOf(code, at)} 配置期的环境硬校验 " +
                    "`${m.value.trim()}`（±6 行内有 `${ENV_PROBE.find(envWindow)?.value?.trim()}` 探测）" +
                    "——IDE Gradle 同步会遍历全部任务触发惰性创建，任一任务配置期抛异常即整树同步失败、" +
                    "runIde 沙盒与全部 Gradle 驱动能力不可用（L94）。把校验挪进 `doFirst { }`，配置期用哨兵值占位"
            }
        }
        return out
    }

    /** [index] 处外层大括号块的块头文本（由内到外；用于认 `doFirst {` 这类执行期标记）。 */
    internal fun enclosingHeaders(code: String, index: Int): List<String> {
        val opens = ArrayList<Int>()
        var i = 0
        val limit = minOf(index, code.length)
        while (i < limit) {
            when (code[i]) {
                '{' -> opens.add(i)
                '}' -> if (opens.isNotEmpty()) opens.removeAt(opens.size - 1)
            }
            i++
        }
        return opens.asReversed().map { open ->
            code.substring((open - 130).coerceAtLeast(0), open).replace('\n', ' ').trim()
        }
    }

    /** [index] 前后各 [back]/[forward] 行的窗口文本。 */
    private fun window(code: String, index: Int, back: Int, forward: Int): String {
        val line = LessonsSourceScan.lineOf(code, index)
        val lines = code.split('\n')
        val lo = (line - 1 - back).coerceAtLeast(0)
        val hi = (line - 1 + forward).coerceAtMost(lines.size - 1)
        return if (lo > hi) "" else lines.subList(lo, hi + 1).joinToString("\n")
    }

    @Test
    fun `构建脚本的环境硬校验必须在执行期`() {
        val scripts = buildScripts()
        assertTrue(
            "扫描面异常：只读到 ${scripts.size} 个构建脚本（应 ≥ 6：根脚本 + settings + buildSrc 四个预设 + " +
                "两个子项目）——空扫描面下的 0 命中是空绿",
            scripts.size >= 6,
        )
        val hardFailSites = scripts.sumOf { (_, raw) ->
            HARD_FAIL.findAll(LessonsSourceScan.codeOnly(raw)).count()
        }
        assertTrue(
            "识别面异常：全部构建脚本里只认出 $hardFailSites 处硬失败（应 ≥ 10）——" +
                "识别规则退化时本判据会静默空转",
            hardFailSites >= 10,
        )
        val violations = configTimeEnvCheckViolations(scripts)
        assertTrue(
            "L94：构建脚本在**配置期**做了环境/产物硬校验（IDE Gradle 同步会执行它，一次缺件就整树同步失败）。" +
                "违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /**
     * 自证：配置期 `?: error(...)` 必被点名（L94 事故的逐字形态）/ `doFirst` 里的同一语句不报 /
     * 任务名门控不报 / 显式 `-P` 门控不报 / 纯 elvis 默认值不报 / 函数体内不报。
     */
    @Test
    fun `自证_配置期环境硬校验必被点名而执行期与门控形态不报`() {
        val configTime = """
            val verifyGate = tasks.register<JavaExec>("verifyGate") {
                classpath(privateFiles(File("build/verifier").listFiles() ?: error("先跑一次 verifyPlugin 重建缓存")))
            }
        """.trimIndent()
        val bad = configTimeEnvCheckViolations(
            listOf("synthetic/build.gradle.kts" to configTime),
        )
        assertTrue(
            "配置期 `?: error(...)` 必须被点名（L94 事故形态）：$bad",
            bad.size == 1 && bad[0].startsWith("synthetic/build.gradle.kts:2"),
        )

        val executionPhase = """
            val verifyGate = tasks.register<JavaExec>("verifyGate") {
                doFirst {
                    val jar = scanCacheJar() ?: error("先跑一次 verifyPlugin 重建缓存")
                    classpath(privateFiles(jar))
                }
            }
        """.trimIndent()
        assertTrue(
            "doFirst 里的同一语句不得误报：${configTimeEnvCheckViolations(listOf("synthetic/build.gradle.kts" to executionPhase))}",
            configTimeEnvCheckViolations(listOf("synthetic/build.gradle.kts" to executionPhase)).isEmpty(),
        )

        val taskNameGated = """
            if (gradle.startParameter.taskNames.contains("buildPlugin")) {
                throw GradleException("发行任务不许用录制基准: " + File(recordDir).exists())
            }
        """.trimIndent()
        assertTrue(
            "任务名门控（L94 明文允许的形态）不得误报：" +
                "${configTimeEnvCheckViolations(listOf("synthetic/build.gradle.kts" to taskNameGated))}",
            configTimeEnvCheckViolations(
                listOf("synthetic/build.gradle.kts" to taskNameGated),
            ).isEmpty(),
        )

        val propertyGated = """
            if (providers.gradleProperty("gifRobotServer").orNull == "true") {
                require(File("record/robot-plugins/robot-server-plugin/lib").isDirectory) {
                    "缺少 robot-server：先运行 record/bootstrap-robot-server.py"
                }
            }
        """.trimIndent()
        assertTrue(
            "显式 -P 门控的检查不得误报（默认同步路径不进入该分支）：" +
                "${configTimeEnvCheckViolations(listOf("synthetic/build.gradle.kts" to propertyGated))}",
            configTimeEnvCheckViolations(
                listOf("synthetic/build.gradle.kts" to propertyGated),
            ).isEmpty(),
        )

        val elvisDefault = """
            val maxLane = providers.gradleProperty("testShardMaxLane").orNull?.toIntOrNull() ?: 3
            val out = File(layout.buildDirectory.get().asFile, "x")
        """.trimIndent()
        assertTrue(
            "elvis 默认值不是硬校验，不得误报：${configTimeEnvCheckViolations(listOf("synthetic/build.gradle.kts" to elvisDefault))}",
            configTimeEnvCheckViolations(listOf("synthetic/build.gradle.kts" to elvisDefault)).isEmpty(),
        )

        val inFunction = """
            fun verifyEngineProjection(root: File) {
                val dir = File(root, "engine")
                check(dir.isDirectory) { "引擎包根不存在：${'$'}dir" }
            }
        """.trimIndent()
        assertTrue(
            "构建脚本 fun 体内的 check 不判（调用时机静态判不出）：" +
                "${configTimeEnvCheckViolations(listOf("synthetic/build.gradle.kts" to inFunction))}",
            configTimeEnvCheckViolations(
                listOf("synthetic/build.gradle.kts" to inFunction),
            ).isEmpty(),
        )
    }

    /** 构建脚本扫描面（按相对路径点名；不整树遍历，避免把 `build/`、`bin/` 里的副本扫进来）。 */
    internal fun buildScripts(): List<Pair<String, String>> {
        val root = LessonsSourceScan.repoRoot()
        val pinned = listOf(
            "build.gradle.kts",
            "settings.gradle.kts",
            "buildSrc/build.gradle.kts",
            "sub-projects/engine-jar/build.gradle.kts",
            "sub-projects/sql-visualizer-agent/build.gradle.kts",
        )
        val presets = File(root, "buildSrc/src/main/kotlin").let { dir ->
            if (!dir.isDirectory) emptyList()
            else dir.walkTopDown().filter { it.isFile && it.name.endsWith(".gradle.kts") }
                .map { LessonsSourceScan.relPath(it) }
                .sorted().toList()
        }
        return (pinned + presets)
            .mapNotNull { rel -> File(root, rel).takeIf { it.isFile }?.let { file -> rel to file.readText() } }
    }

    private companion object {
        /** 硬失败语句（L94 的「环境硬校验」形态；`StopExecutionException` 刻意不收，见类头）。 */
        val HARD_FAIL = Regex(
            """\berror\s*\(|\bthrow\s+(?:GradleException|IllegalStateException|IllegalArgumentException)\s*\(|""" +
                """\b(?<!fun )(?:require|check)\s*\(""",
        )

        /** 执行期标记（块头文本包含任一即视为执行期）。 */
        val EXECUTION_PHASE = listOf(
            "doFirst", "doLast", "argumentProviders", "jvmArgumentProviders",
            "CommandLineArgumentProvider", "onlyIf", "doNotTrackState", "upToDateWhen",
        )

        /**
         * 环境/产物探测令牌。
         *
         * 只收「读文件系统/缓存/发行目录」的形态；`providers.gradleProperty` 之类的**配置读取**不收——
         * 那不是环境探测，取值失败也是 compile-time 可见的。
         */
        val ENV_PROBE = Regex(
            """\bisDirectory\b|\bisFile\b|\.exists\s*\(\)|\bFile\s*\(|\bfile\s*\(|\bresolve\s*\(|""" +
                """\btransforms\b|\blayout\s*\.|\bSystem\s*\.\s*getenv\b|\blistFiles\s*\(|\bwalkTopDown\s*\(""",
        )

        /** 任务名门控（L94 明文允许：只在命令行点名时求值）。 */
        val TASK_NAME_GATE = Regex("""\bstartParameter\b|\btaskNames\b|\binvokedTaskNames\b""")

        /** 显式 `-P` 属性门控（默认同步路径不进入该分支）。 */
        val PROPERTY_GATE = Regex("""gradleProperty\s*\(\s*"[^"]+"\s*\)\s*\.orNull\s*==\s*"true\"""")

    }
}
