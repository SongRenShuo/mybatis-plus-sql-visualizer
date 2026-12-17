package cn.song.mybatisplus.visualizer.ui.highlight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T-PerfSweep35 券05d 守卫：[SqlCompletionContributor] 伴生对象里两张 Document 弱键表
 * （`documentContexts` / `completionLogBudget`）必须是 `Collections.synchronizedMap` 包装，
 * 且补全日志预算的读-改-写必须整段持锁。
 *
 * ## 为什么钉这个
 *
 * `registerContext`（预览面板创建 / 刷新，EDT）写 `documentContexts`，`addCompletions`
 * （补全线程）读它；`completionLogBudget` 在补全线程上做「读计数 → 判额 → 写回」三步。
 * 裸 `WeakHashMap` 跨线程读写可致内部表损坏（扩容成环）或上下文丢失；`synchronizedMap`
 * 只保证单次读写原子，三步不持锁时预算会被少记。不得换 `ConcurrentHashMap`——不支持弱键。
 *
 * ## 防空绿（对齐 pitfall-fake-green-test-assertions）
 *
 * 只断「没有裸声明」会空绿：两张表都被删掉时同样成立。故同时断「同步包装恰 2 处」，
 * 并要求能切出持锁块且块内同时含读与写。源码先剥注释再判（KDoc 里有意的旧写法留痕不得误报）。
 *
 * ## 灵敏度（实施轮实测，读数见计划册 §六）
 *
 * 把任一声明改回裸 `WeakHashMap`，或拆掉 `synchronized` 块 → 主用例红；合成样本自证用例照绿。
 */
class SqlCompletionContributorContainerSyncGuardTest {

    // K2J：生产承载类在 src/main/java（.java）；Kotlin 树在本分支不存在，扫描根随之适配
    private val sourcePath = "src/main/java/cn/song/mybatisplus/visualizer/ui/highlight/SqlCompletionContributor.java"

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

    /** 声明上「裸 WeakHashMap」命中数：等号之后直接跟 `WeakHashMap<`。 */
    internal fun bareDeclCount(code: String): Int =
        Regex("=\\s*(?:new\\s+)?(?:java\\.util\\.)?WeakHashMap\\s*<").findAll(code).count()

    /** 声明上「同步包装」命中数：等号之后是 `Collections.synchronizedMap(new WeakHashMap<>()`。 */
    internal fun wrappedDeclCount(code: String): Int =
        Regex("=\\s*(?:java\\.util\\.)?Collections\\.synchronizedMap\\(\\s*(?:new\\s+)?(?:java\\.util\\.)?WeakHashMap\\s*<")
            .findAll(code).count()

    /** 切出 `synchronized (completionLogBudget) { … }` 整块（花括号配平到闭合）；不存在返回空串。 */
    internal fun budgetBlock(code: String): String {
        val javaHead = code.indexOf("synchronized (completionLogBudget)")
        val head = if (javaHead >= 0) javaHead else code.indexOf("synchronized(completionLogBudget)")
        if (head < 0) return ""
        val open = code.indexOf('{', head)
        if (open < 0) return ""
        var depth = 0
        for (i in open until code.length) {
            when (code[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return code.substring(head, i + 1)
                }
            }
        }
        return ""
    }

    /**
     * 去掉行注释与块注释；字符串 / 字符字面量内的注释起始记号原样保留。
     *
     * 注意：本 KDoc 不得写出块注释的起止字面记号——Kotlin 的块注释可嵌套，写进 KDoc 会让
     * 编译器把它与后面的 KDoc 结束记号配错，报「Missing } / Unclosed comment」。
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

    @Test
    fun `两张弱键表必须同步包装且日志预算读改写整段持锁`() {
        val code = stripComments(readSource())
        assertEquals(
            "伴生对象里不得再有裸 WeakHashMap 声明：registerContext 在 EDT 写、addCompletions 在补全线程读",
            0,
            bareDeclCount(code),
        )
        assertEquals(
            "documentContexts 与 completionLogBudget 两张表都必须是 Collections.synchronizedMap 包装",
            2,
            wrappedDeclCount(code),
        )
        val block = budgetBlock(code)
        assertTrue(
            "必须能切出 synchronized(completionLogBudget) { … } 块（切不出=读-改-写退回无锁三步）",
            block.isNotBlank(),
        )
        assertTrue(
            "持锁块内必须含预算读取",
            block.contains("completionLogBudget.get(docKey)") || block.contains("completionLogBudget[docKey]"),
        )
        assertTrue(
            "持锁块内必须含预算写回",
            Regex("completionLogBudget\\.put\\(docKey\\s*,").containsMatchIn(block)
                || Regex("completionLogBudget\\[docKey\\]\\s*=").containsMatchIn(block),
        )
    }

    @Test
    fun `判据自证_旧形态被识别_修复形态放行`() {
        val legacy = """
            private val completionLogBudget = WeakHashMap<Document, Int>()

            fun addCompletions() {
                val logged = completionLogBudget[docKey] ?: 0
                val shouldLog = logged < 5
                if (shouldLog) completionLogBudget[docKey] = logged + 1
            }
        """.trimIndent()
        val fixed = """
            private val completionLogBudget = java.util.Collections.synchronizedMap(WeakHashMap<Document, Int>())

            fun addCompletions() {
                val shouldLog = synchronized(completionLogBudget) {
                    val logged = completionLogBudget[docKey] ?: 0
                    if (logged < 5) {
                        completionLogBudget[docKey] = logged + 1
                        true
                    } else {
                        false
                    }
                }
            }
        """.trimIndent()
        assertEquals("旧形态（裸声明）必须被识别，否则守卫对真实回退失明", 1, bareDeclCount(legacy))
        assertEquals("旧形态不得被认成同步包装", 0, wrappedDeclCount(legacy))
        assertEquals("旧形态没有持锁块", "", budgetBlock(legacy))
        assertEquals("修复形态的裸声明必须为 0", 0, bareDeclCount(fixed))
        assertEquals("修复形态必须认出同步包装", 1, wrappedDeclCount(fixed))
        val block = budgetBlock(fixed)
        assertTrue("修复形态必须切得出持锁块", block.isNotBlank())
        assertTrue("持锁块必须把读与写都圈进去", block.contains("completionLogBudget[docKey] = logged + 1"))
    }
}
