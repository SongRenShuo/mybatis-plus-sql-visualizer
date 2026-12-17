package cn.song.mybatisplus.visualizer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T-PerfSweep35 券04 守卫：SQL 日志面板的诊断拍取数**不得**为状态栏实例化 `AgentManager`。
 *
 * ## 判据为什么按方法体切片
 *
 * 同文件里合法的 `AgentManager.getInstance(project)` 还有多处（暂停动作的 `actionPerformed`
 * 等用户主动入口），全文扫描会把它们一起判红。诊断拍只有两个取数点——
 * [SqlLogPanel] 的 `syncDiagnosticsImpl()`（空态文案）与 `syncCaptureStatusBar()`（状态栏），
 * 切片到这两个方法体后判据才精确：方法体内出现 `AgentManager.getInstance(` 即退回旧形态，
 * 且每个方法体必须真的经 `getServiceIfCreated(AgentManager::class.java)` 取数（防「摘了不补」的空绿）。
 *
 * ## 防空绿（对齐 pitfall-fake-green-test-assertions）
 *
 * 方法体提取失败（签名漂移）时切片为空串，断言照样通过。故补三条——①切片非空；
 * ②切片内必须有 `getServiceIfCreated(AgentManager` 形态；③合成样本自证（把旧形态喂给判据必须被识别）。
 * 两个方法体的注释里有意保留了「旧写法长什么样」的留痕，故判据先剥注释再数。
 *
 * ## 本守卫钉的是口径，不是性能
 *
 * 实施时证伪了计划册的原前提（详见计划 §六）：生产链路上 `SqlLogManager.startCapture()` /
 * `stopCapture()` 两态都**先于**诊断拍无条件 `AgentManager.getInstance(project)`，而诊断拍只在
 * 捕捉期间跑 ⇒ 首拍时服务必然已建，`getServiceIfCreated` 恒返回同一实例。本改动零性能收益，
 * 保留为防御性口径对齐（若将来 `startCapture` 的取数改成条件式，本守卫才是那道防线）。
 */
class DiagnosticsTickAgentLookupGuardTest {

    private val sourcePath = "src/main/java/cn/song/mybatisplus/visualizer/log/SqlLogPanel.java"

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "src/main/java").isDirectory) return dir
            dir = dir.parentFile
        }
        error("未定位到仓库根（src/main/java 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    private fun readSource(): String {
        val f = File(repoRoot(), sourcePath)
        assertTrue("源文件必须存在：$sourcePath（工作目录=${File(".").absolutePath}）", f.isFile)
        return f.readText(Charsets.UTF_8)
    }

    /** 从 [source] 切出 [signature] 起始的方法体（到下一个 4 空格缩进的成员函数声明或文本尾）；签名不存在返回空串。 */
    internal fun bodyOf(source: String, signature: String): String {
        val start = source.indexOf(signature)
        if (start < 0) return ""
        val rest = source.substring(start)
        val nextMember = Regex("\\n    (?:private |protected |public )*(?:static )*(?:synchronized )*(?:void |boolean |int |long |String |List<|Map<)")
            .find(rest)?.range?.first
        return if (nextMember == null) rest else rest.substring(0, nextMember)
    }

    /**
     * 去掉行注释与块注释；字符串 / 字符字面量内的注释起始记号原样保留（守卫只关心代码形态）。
     *
     * 注意：本 KDoc 不得写出块注释的起止字面记号——Kotlin 的块注释可嵌套，写进 KDoc 会让
     * 编译器把它与后面的 KDoc 结束记号配错，报「Missing } / Unclosed comment」（实施轮实测）。
     */
    internal fun stripComments(code: String): String {
        val out = StringBuilder(code.length)
        var i = 0
        var inString = false
        var inChar = false
        while (i < code.length) {
            val c = code[i]
            when {
                inString || inChar -> {
                    out.append(c)
                    if (c == '\\' && i + 1 < code.length) {
                        out.append(code[i + 1])
                        i++
                    } else if (inString && c == '"') {
                        inString = false
                    } else if (inChar && c == '\'') {
                        inChar = false
                    }
                }
                c == '"' -> {
                    inString = true
                    out.append(c)
                }
                c == '\'' -> {
                    inChar = true
                    out.append(c)
                }
                c == '/' && i + 1 < code.length && code[i + 1] == '/' -> {
                    while (i < code.length && code[i] != '\n') i++
                    continue
                }
                c == '/' && i + 1 < code.length && code[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < code.length && !(code[i] == '*' && code[i + 1] == '/')) i++
                    i = (i + 2).coerceAtMost(code.length)
                    continue
                }
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    /** 方法体内实例化式取数（`AgentManager.getInstance(`）的命中数。 */
    internal fun eagerCount(body: String): Int =
        Regex("AgentManager\\.getInstance\\(").findAll(body).count()

    /** 方法体内已建实例取数（`getServiceIfCreated(AgentManager`）的命中数。 */
    internal fun lazyCount(body: String): Int =
        Regex("getServiceIfCreated\\(\\s*(?:cn\\.song\\.mybatisplus\\.visualizer\\.log\\.agent\\.)?AgentManager").findAll(body).count()

    @Test
    fun `诊断拍两个取数点不得为状态栏实例化AgentManager`() {
        val source = readSource()
        listOf(
            "private void syncDiagnosticsImpl()" to "空态文案取数点",
            "private void syncCaptureStatusBar()" to "状态栏取数点",
        ).forEach { (signature, label) ->
            val raw = bodyOf(source, signature)
            assertTrue(
                "必须能切出 ${signature.substringAfter("void ")} 的方法体（切不出=签名漂移，本守卫会空绿）",
                raw.isNotBlank(),
            )
            val code = stripComments(raw)
            assertEquals(
                "$label 不得再为状态栏实例化 AgentManager（应走 getServiceIfCreated）",
                0,
                eagerCount(code),
            )
            assertEquals(
                "$label 必须保留已建实例取数（摘了不补=增强段恒空）",
                1,
                lazyCount(code),
            )
        }
    }

    @Test
    fun `判据自证_旧形态必须被识别_注释留痕不误报`() {
        val legacy = """
            private void syncCaptureStatusBar() {
                AgentManager am = AgentManager.getInstance(project);
                render(agentStatus = am.statusSummary());
            }
        """.trimIndent()
        val fixed = """
            private void syncCaptureStatusBar() {
                // 旧写法 `AgentManager.getInstance(project)` 首拍即实例化（留痕）
                AgentManager am = project.getServiceIfCreated(AgentManager.class);
                render(agentStatus = am != null ? am.statusSummary() : null);
            }
        """.trimIndent()
        val fixedBody = bodyOf(fixed, "private void syncCaptureStatusBar()")
        assertTrue("切片自证：合成样本必须切得出方法体", fixedBody.isNotBlank())
        assertEquals("旧形态必须被识别，否则守卫对真实回退失明", 1, eagerCount(legacy))
        assertEquals(
            "修复形态的实例化式取数必须为 0（注释里的留痕不得误报）",
            0,
            eagerCount(stripComments(fixedBody)),
        )
        assertEquals("修复形态必须认出已建实例取数", 1, lazyCount(fixedBody))
        assertEquals(
            "签名不存在时切片必须返回空串（由主用例的非空断言接住）",
            "",
            bodyOf(legacy, "private void syncDiagnosticsImpl()"),
        )
    }
}
