package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.jar.JarFile

/**
 * **L93 守卫**：premain 入口类必须被 jar 字节钉住，而且插件侧的「目标 JVM 太老」闸门常量必须与产物一致。
 *
 * ## 守什么
 *
 * L93（T-OldJvmPremainGuard，2026-11-20 真机 Zulu JDK 1.6.0_119）：`-javaagent` 的 `Premain-Class` 加载失败
 * （最常见是类文件 major 高于目标 JVM 上限：JDK 6/7 只有 50/51）时，JVM 判 agent 处理失败并**直接终止启动**
 * （`FATAL ERROR in native method: processing of -javaagent failed`，主类一行都不跑）；同一个 jar 走
 * `loadAgent` 只抛 `AgentInitializationException`，宿主照常运行。两道防线：① 注入前判定目标 JVM 认不认我们
 * 的字节码（拿不到就放行）；② 入口类做成低版本引导类。
 *
 * 本守卫钉三件源码层看不出来的事：
 *
 * 1. **jar 字节**（[premainEntryVersionViolations]，无产物则 SKIP 并说明）：manifest 的 `Premain-Class` /
 *    `Agent-Class` 必须指向低版本引导类；引导类 class 头 major 必须是 50（Java 6）；
 * **`AgentMain` 的实际 major 必须等于插件侧闸门常量**。
 * 2. **闸门常量与编译目标**：`PremainInjection.MIN_TARGET_CLASS_MAJOR` 与 agent 子项目
 *    `tasks.compileJava { options.release = N }` 推出的 major（`44 + N`）必须相等——常量漂了，闸门就会
 *    放行一个目标 JVM 载不动的 jar（L93 ③ 的真身）。
 * 3. **常量必须真被闸门用**：`targetJvmSupported(...)` 里出现该常量（防「常量还在、判据被删」）。
 *
 * ## 为什么不再写一份 `AgentShimClassGuardTest`
 *
 * agent 子项目里已有 `AgentShimClassGuardTest`（钉 manifest 双入口 + shim major 50 + 常量池无 Java7 引用）。
 * 本类**不重复**那些判据，只补它覆盖不到的一层：**插件侧常量 ⇄ 产物实际字节**的一致性——那是「宿主被杀」
 * 的直接决定项，而 agent 子项目的测试看不见插件侧的常量。
 *
 * ## 不守什么
 *
 * 1. **不判常量池内容**（lambda/indy/Java7 类型引用）：`AgentShimClassGuardTest#test引导类常量池无Java7以上引用`
 *    已钉，重复实现只会两处漂移。
 * 2. **不判「注入前探测」的界面文案**：属于交互面。
 * 3. **无产物时不静默通过**：走 `Assume` 记为 SKIP 并在消息里写明缺哪个文件——L93 的教训正是
 *    「包是旧的/没构建」被当成「修好了」，静默绿等于再犯一次。
 */
class PremainEntryClassVersionGuardTest {

    /**
     * 判定内核（纯函数，便于合成样本自证）：
     *
     * @param premainClass manifest 的 `Premain-Class`（jar 缺席传 null = 不判）
     * @param agentClass manifest 的 `Agent-Class`
     * @param shimMajor 引导类 class 头 major
     * @param mainMajor 真正安装链入口（`AgentMain`）的 class 头 major
     * @param declaredMinMajor 插件侧闸门常量 `MIN_TARGET_CLASS_MAJOR`
     * @param buildScriptReleaseMajor `options.release = N` 推出的 major（`44 + N`，读不到传 null）
     */
    internal fun premainEntryVersionViolations(
        premainClass: String?,
        agentClass: String?,
        shimMajor: Int?,
        mainMajor: Int?,
        declaredMinMajor: Int?,
        buildScriptReleaseMajor: Int?,
    ): List<String> {
        val out = ArrayList<String>()
        if (premainClass != null && premainClass != SHIM_CLASS_NAME) {
            out += "manifest 的 Premain-Class 必须是低版本引导类 `$SHIM_CLASS_NAME`，实际 `$premainClass`——" +
                "直接指生产类时，JDK 6/7 会在 premain 阶段载不动入口类，JVM 启动即终止（宿主被杀）"
        }
        if (agentClass != null && agentClass != SHIM_CLASS_NAME) {
            out += "manifest 的 Agent-Class 必须是低版本引导类 `$SHIM_CLASS_NAME`，实际 `$agentClass`"
        }
        if (shimMajor != null && shimMajor != SHIM_EXPECTED_MAJOR) {
            out += "jar 内引导类 class 头 major 必须是 $SHIM_EXPECTED_MAJOR（Java 6），实际 $shimMajor——" +
                "降版本只发生在打包期（RelocateAsmMain），这一步失效等于引导类自己也不可加载"
        }
        if (declaredMinMajor == null) {
            out += "插件侧闸门常量 MIN_TARGET_CLASS_MAJOR 读不到（$PREMAIN_INJECTION_PATH）——" +
                "L93 ① 的「注入前判定目标 JVM 认不认我们的字节码」失去判据"
        } else {
            if (mainMajor != null && mainMajor != declaredMinMajor) {
                out += "jar 内 AgentMain 的实际 major=$mainMajor ≠ 插件侧闸门常量 $declaredMinMajor——" +
                    "闸门会放行一个目标 JVM 载不动的 jar（`FATAL ERROR … processing of -javaagent failed`）"
            }
            if (buildScriptReleaseMajor != null && buildScriptReleaseMajor != declaredMinMajor) {
                out += "agent 编译目标（options.release 推出的 major=$buildScriptReleaseMajor）≠ 插件侧闸门常量 " +
                    "$declaredMinMajor——常量与产物会各说各话，改任一处都必须同时改另一处"
            }
        }
        return out
    }

    @Test
    fun `premain入口类与闸门常量必须被jar字节钉住`() {
        val jar = LessonsSourceScan.repoFile(AGENT_JAR_PATH)
        Assume.assumeTrue(
            "SKIP：agent fat jar 不存在（${LessonsSourceScan.repoRoot().resolve(AGENT_JAR_PATH)}）——" +
                "先跑 `gradlew :sql-visualizer-agent:agentFatJar`（或任意一次 agent 测试）再验；" +
                "本用例刻意不静默通过，见类头「不守什么」第 3 条",
            jar != null,
        )
        val values = readJarFacts(jar!!)
        val violations = premainEntryVersionViolations(
            premainClass = values.premainClass,
            agentClass = values.agentClass,
            shimMajor = values.shimMajor,
            mainMajor = values.mainMajor,
            declaredMinMajor = declaredMinMajor(),
            buildScriptReleaseMajor = null, // 由另一个用例单独验，避免两条判据互相掩盖
        )
        assertTrue(
            "L93：jar 字节与 premain 入口/闸门常量不一致（产物 $AGENT_JAR_PATH）。问题 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun `agent编译目标必须与插件侧闸门常量一致`() {
        val releaseMajor = buildScriptReleaseMajor()
        assertTrue(
            "agent 子项目构建脚本里读不到 `tasks.compileJava { options.release = N }`（$AGENT_BUILD_SCRIPT）——" +
                "编译目标一改，L93 的类版本闸门常量就失去锚点",
            releaseMajor != null,
        )
        val declared = declaredMinMajor()
        assertTrue(
            "读不到 $PREMAIN_INJECTION_PATH 里的 `MIN_TARGET_CLASS_MAJOR = N`——闸门判据被改名/删除",
            declared != null,
        )
        val violations = premainEntryVersionViolations(
            premainClass = null,
            agentClass = null,
            shimMajor = null,
            mainMajor = null,
            declaredMinMajor = declared,
            buildScriptReleaseMajor = releaseMajor,
        )
        assertTrue(
            "L93：agent 编译目标与插件侧闸门常量不一致。问题 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
        // 常量必须真被闸门用上：`targetJvmSupported` 里出现它，否则「常量还在、判据被删」是静默的。
        val injectionSource = LessonsSourceScan.repoFile(PREMAIN_INJECTION_PATH)?.readText().orEmpty()
        val gate = LessonsSourceScan.commentFree(injectionSource)
        assertTrue(
            "`MIN_TARGET_CLASS_MAJOR` 没被 `targetJvmSupported` 用上（L93 ① 的注入前判定形同虚设）：\n" +
                gate.substringAfter("fun targetJvmSupported", "<找不到 targetJvmSupported>").take(300),
            Regex("""fun\s+targetJvmSupported\b""").containsMatchIn(gate) &&
                gate.substringAfter("fun targetJvmSupported").take(300).contains("MIN_TARGET_CLASS_MAJOR"),
        )
    }

    /**
     * 自证：入口类指错 / 引导类 major 不是 50 / AgentMain major 与常量不一致 / 编译目标与常量不一致
     * 四态各必被点名；而「全部对齐」的合成输入必须干净（含闸门常量读不到这一态）。
     */
    @Test
    fun `自证_入口类与major不一致各必被点名且全对齐不报`() {
        val aligned = premainEntryVersionViolations(
            premainClass = SHIM_CLASS_NAME,
            agentClass = SHIM_CLASS_NAME,
            shimMajor = 50,
            mainMajor = 52,
            declaredMinMajor = 52,
            buildScriptReleaseMajor = 52,
        )
        assertTrue("全对齐的合成输入不得报违规：$aligned", aligned.isEmpty())

        val wrongEntry = premainEntryVersionViolations(
            premainClass = "cn.song.mybatisplus.sqlvis.agent.AgentMain",
            agentClass = "cn.song.mybatisplus.sqlvis.agent.AgentMain",
            shimMajor = 52,
            mainMajor = 52,
            declaredMinMajor = 52,
            buildScriptReleaseMajor = 52,
        )
        assertEquals("入口指生产类 + 引导类 major 未降，必须各点一条（共 3 条）：$wrongEntry", 3, wrongEntry.size)
        assertTrue(
            "要指出「宿主被杀」的后果：$wrongEntry",
            wrongEntry.any { it.contains("宿主被杀") || it.contains("JVM 启动即终止") },
        )

        val mainDrift = premainEntryVersionViolations(
            premainClass = SHIM_CLASS_NAME,
            agentClass = SHIM_CLASS_NAME,
            shimMajor = 50,
            mainMajor = 55,
            declaredMinMajor = 52,
            buildScriptReleaseMajor = 52,
        )
        assertEquals("AgentMain major 与常量不一致必须点名：$mainDrift", 1, mainDrift.size)
        assertTrue("要点明是闸门放行了载不动的 jar：$mainDrift", mainDrift[0].contains("载不动"))

        val scriptDrift = premainEntryVersionViolations(
            premainClass = SHIM_CLASS_NAME,
            agentClass = SHIM_CLASS_NAME,
            shimMajor = 50,
            mainMajor = 52,
            declaredMinMajor = 52,
            buildScriptReleaseMajor = 55,
        )
        assertEquals("编译目标与常量不一致必须点名：$scriptDrift", 1, scriptDrift.size)

        val missingConstant = premainEntryVersionViolations(
            premainClass = null,
            agentClass = null,
            shimMajor = null,
            mainMajor = null,
            declaredMinMajor = null,
            buildScriptReleaseMajor = 52,
        )
        assertEquals("常量读不到必须点名（不许静默放行）：$missingConstant", 1, missingConstant.size)
    }

    // ------------------------------------------------------------------
    // 产物与源码读取（零平台依赖：只用 JDK 的 jar/zip 与文件读取）
    // ------------------------------------------------------------------

    private data class JarFacts(
        val premainClass: String?,
        val agentClass: String?,
        val shimMajor: Int?,
        val mainMajor: Int?,
    )

    private fun readJarFacts(jar: File): JarFacts = JarFile(jar).use { jf ->
        val attrs = jf.manifest?.mainAttributes
        JarFacts(
            premainClass = attrs?.getValue("Premain-Class"),
            agentClass = attrs?.getValue("Agent-Class"),
            shimMajor = majorOfEntry(jf, SHIM_ENTRY),
            mainMajor = majorOfEntry(jf, MAIN_ENTRY),
        )
    }

    /** jar 内条目的 class 头 major（无该条目返回 null）。 */
    private fun majorOfEntry(jf: JarFile, entry: String): Int? {
        val e = jf.getJarEntry(entry) ?: return null
        val bytes = jf.getInputStream(e).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        if (bytes.size < 8) return null
        if ((bytes[0].toInt() and 0xFF) != 0xCA || (bytes[1].toInt() and 0xFF) != 0xFE ||
            (bytes[2].toInt() and 0xFF) != 0xBA || (bytes[3].toInt() and 0xFF) != 0xBE
        ) {
            return null
        }
        return ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
    }

    /** 插件侧闸门常量（从源码文本读，不加载类）。 */
    private fun declaredMinMajor(): Int? =
        LessonsSourceScan.repoFile(PREMAIN_INJECTION_PATH)
            ?.readText()
            ?.let { LessonsSourceScan.commentFree(it) }
            ?.let { Regex("""\bMIN_TARGET_CLASS_MAJOR\s*=\s*(\d+)""").find(it) }
            ?.groupValues?.get(1)?.toIntOrNull()

    /** agent 子项目 `tasks.compileJava { options.release = N }` → class 文件 major（`44 + N`）。 */
    private fun buildScriptReleaseMajor(): Int? =
        LessonsSourceScan.repoFile(AGENT_BUILD_SCRIPT)
            ?.readText()
            ?.let { LessonsSourceScan.commentFree(it) }
            ?.let { code ->
                val blockStart = Regex("""tasks\.compileJava\s*\{""").find(code)?.range?.first ?: return@let null
                Regex("""options\.release\s*=\s*(\d+)""").find(code.substring(blockStart))
                    ?.groupValues?.get(1)?.toIntOrNull()
            }
            ?.let { CLASS_MAJOR_BASE + it }

    private companion object {
        /** `java.class.version` 与 `options.release` 的差值（release 8 ⇒ major 52）。 */
        const val CLASS_MAJOR_BASE = 44

        const val SHIM_CLASS_NAME = "cn.song.mybatisplus.sqlvis.agent.AgentShim"
        const val SHIM_ENTRY = "cn/song/mybatisplus/sqlvis/agent/AgentShim.class"
        const val MAIN_ENTRY = "cn/song/mybatisplus/sqlvis/agent/AgentMain.class"

        /** 引导类的目标 major：Java 6（JDK 6 的 `java.class.version` 上限）。 */
        const val SHIM_EXPECTED_MAJOR = 50

        const val PREMAIN_INJECTION_PATH =
            "src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/PremainInjection.kt"
        const val AGENT_BUILD_SCRIPT = "sub-projects/sql-visualizer-agent/build.gradle.kts"
        const val AGENT_JAR_PATH = "sub-projects/sql-visualizer-agent/build/dist/mps-sql-agent.jar"
    }
}
