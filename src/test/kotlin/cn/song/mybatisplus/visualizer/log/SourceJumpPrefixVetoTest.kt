package cn.song.mybatisplus.visualizer.log

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * T-ConsoleLogCaptureAbsorb P1-2（G）：跳源码前的 JDK 来源前缀否决。
 *
 * 立项动因：平台 Log Capture 的选帧启发式把 JDK 帧一律排除在跳转目标之外。本仓 agent 只回传单帧
 * `sourceFile`+`sourceLine`（没有多帧可选），整套选帧启发式搬不过来，只移植这条**否决**，作旧 agent /
 * 异常路径的兜底：`sourceFile` 落在 `java.` / `sun.`（含 `sun.nio.cs.`）等 JDK 保留命名空间时视为
 * 无效来源——不跳转，按既有状态机回落到候选帧 / `NotFound`（提示文案与 `SourceTarget` 状态机不动）。
 *
 * ## 守什么
 *
 * 1. 正常业务文件照旧精确跳转（否决不得误伤）；
 * 2. `sourceFile="java.util.ArrayList"` / `"sun.nio.cs.StreamEncoder"` 不跳主位置，回落 `NotFound`
 *    并原样带出 `sourceFile`（提示文案要能说出「跳哪去了」）；
 * 3. 工程内**真有**同路径文件（`<basePath>/java/util/ArrayList.java`）时也不跳——否决优先于解析；
 *    有可解析候选时落候选帧（回落链与「主位置不在工程内」完全同一条）；
 * 4. 两种形态同判：包式相对路径（agent 的 `sf` 形态）与类名形态（旧事件/异常路径）。
 *
 * ## 反向验证锚点
 *
 * [testJDK来源即使工程内存在同路径文件也不跳] 与 [testJDK来源且无候选_回落NotFound而非工程内同路径文件]
 * 是反向锚点：把 [EntryJumpResolver.resolve] 里的 `isJdkOnlySource` 判断注掉，二者必红
 * （主位置会解析到 `<basePath>/java/util/ArrayList.java` 并返回 `Precise`）。
 */
class SourceJumpPrefixVetoTest : BasePlatformTestCase() {

    private companion object {
        /** 每例一个独立业务路径：basePath 在同一测试类的各方法间复用，避免文件互相泄漏。 */
        val COUNTER = java.util.concurrent.atomic.AtomicInteger(0)
    }

    private val bizService = "com/corp/biz/v${COUNTER.incrementAndGet()}/OrderServiceImpl.java"

    private fun writeReal(relativePath: String, content: String) {
        val f = File(project.basePath!!, relativePath)
        f.parentFile?.mkdirs()
        f.writeText(content)
        VfsUtil.markDirtyAndRefresh(false, true, true, f)
        LocalFileSystem.getInstance().refreshAndFindFileByPath(f.absolutePath)
    }

    /** 工程内的「JDK 同路径」文件：否决必须压过它（否则就是跳进一个叫 java/util 的目录）。 */
    private fun writeJdkLookalike() {
        writeReal("java/util/ArrayList.java", "package java.util;\npublic class ArrayList {}\n")
    }

    private fun entry(
        sourceFile: String?,
        sourceLine: Int = 42,
        candidates: List<Pair<String, Int>> = emptyList(),
    ) = LogSqlEntry(
        rawSql = "SELECT 1",
        restoredSql = "SELECT 1",
        params = emptyList(),
        sourceFile = sourceFile,
        sourceLine = sourceLine,
        sourceCandidates = candidates,
    )

    // ---------- 1. 正常业务文件仍跳（否决不得误伤） ----------

    fun test正常业务文件仍精确跳转() {
        writeReal(bizService, "package com.corp.biz;\npublic class OrderServiceImpl {}\n")
        val target = EntryJumpResolver.resolve(project, entry(sourceFile = bizService, sourceLine = 42))
        assertTrue("业务文件必须仍走精确跳转：$target", target is EntryJumpResolver.JumpTarget.Precise)
        assertEquals(
            "行号仍为 1-based 转 0-based",
            41,
            (target as EntryJumpResolver.JumpTarget.Precise).line,
        )
    }

    // ---------- 2. JDK 来源不跳、回落 NotFound（原样带出 sourceFile） ----------

    fun testjava来源不跳转_回落NotFound() {
        writeJdkLookalike()
        val target = EntryJumpResolver.resolve(project, entry(sourceFile = "java.util.ArrayList", sourceLine = 10))
        assertTrue("JDK 来源不得精确跳转：$target", target is EntryJumpResolver.JumpTarget.NotFound)
        val nf = target as EntryJumpResolver.JumpTarget.NotFound
        assertEquals("提示文案要能说出跳哪去了（sourceFile 原样保留）", "java.util.ArrayList", nf.sourceFile)
        assertTrue("无候选 ⇒ 候选明细为空", nf.candidates.isEmpty())
    }

    fun testsunNioCs来源不跳转_回落NotFound() {
        val target = EntryJumpResolver.resolve(project, entry(sourceFile = "sun.nio.cs.StreamEncoder", sourceLine = 5))
        assertTrue("sun.nio.cs. 由 sun. 前缀覆盖，同样否决：$target", target is EntryJumpResolver.JumpTarget.NotFound)
        assertEquals(
            "sourceFile 原样带出",
            "sun.nio.cs.StreamEncoder",
            (target as EntryJumpResolver.JumpTarget.NotFound).sourceFile,
        )
    }

    // ---------- 3. 反向验证锚点：否决压过「工程内真有同路径文件」 ----------

    fun testJDK来源即使工程内存在同路径文件也不跳() {
        writeJdkLookalike()
        // 前提：该路径在工程内确实可解析——否则本用例是空绿（不否决也不会跳）
        assertNotNull(
            "前提：<basePath>/java/util/ArrayList.java 在工程内可解析",
            SourcePathResolver.resolveVirtualFile(project, "java/util/ArrayList.java"),
        )

        val target = EntryJumpResolver.resolve(
            project,
            entry(sourceFile = "java/util/ArrayList.java", sourceLine = 10),
        )
        assertTrue("包式路径形态的 JDK 来源同样否决，不得跳进 java/util：$target", target is EntryJumpResolver.JumpTarget.NotFound)
    }

    fun testJDK来源且无候选_回落NotFound而非工程内同路径文件() {
        writeJdkLookalike()
        val target = EntryJumpResolver.resolve(
            project,
            entry(sourceFile = "java.util.ArrayList", sourceLine = 10, candidates = emptyList()),
        )
        assertTrue("否决后无候选可回落 ⇒ NotFound（不是 Precise）：$target", target is EntryJumpResolver.JumpTarget.NotFound)
    }

    // ---------- 4. 回落链与「主位置不在工程内」同一条：候选可解析就落候选 ----------

    fun testJDK来源回落候选帧() {
        writeReal(bizService, "package com.corp.biz;\npublic class OrderServiceImpl {}\n")
        writeJdkLookalike()
        val target = EntryJumpResolver.resolve(
            project,
            entry(
                sourceFile = "java.util.ArrayList",
                sourceLine = 10,
                candidates = listOf(bizService to 36),
            ),
        )
        assertTrue("主位置被否决 ⇒ 按栈序落候选帧：$target", target is EntryJumpResolver.JumpTarget.Precise)
        val precise = target as EntryJumpResolver.JumpTarget.Precise
        assertEquals("命中候选的 1-based 行转 0-based", 35, precise.line)
        assertTrue("命中文件应为业务候选，不是 JDK 同路径文件", precise.virtualFile.path.endsWith(bizService))
    }

    fun test候选里的JDK帧也被跳过() {
        writeReal(bizService, "package com.corp.biz;\npublic class OrderServiceImpl {}\n")
        writeJdkLookalike()
        val target = EntryJumpResolver.resolve(
            project,
            entry(
                sourceFile = null,
                candidates = listOf("java/util/ArrayList.java" to 3, bizService to 36),
            ),
        )
        assertTrue("候选链不得选中 JDK 帧，应继续取下一个候选：$target", target is EntryJumpResolver.JumpTarget.Precise)
        assertTrue(
            "应落业务候选",
            (target as EntryJumpResolver.JumpTarget.Precise).virtualFile.path.endsWith(bizService),
        )
    }

    // ---------- 5. 纯函数判定（两种形态同判） ----------

    fun test前缀判定纯函数() {
        assertTrue("类名形态：java.", EntryJumpResolver.isJdkOnlySource("java.util.ArrayList"))
        assertTrue("类名形态：sun.nio.cs.", EntryJumpResolver.isJdkOnlySource("sun.nio.cs.StreamEncoder"))
        assertTrue("包式路径形态：java/", EntryJumpResolver.isJdkOnlySource("java/util/ArrayList.java"))
        assertTrue("包式路径形态：sun/", EntryJumpResolver.isJdkOnlySource("sun/nio/cs/StreamEncoder.java"))
        assertTrue("Windows 反斜杠形态同判", EntryJumpResolver.isJdkOnlySource("java\\util\\ArrayList.java"))
        assertTrue("javax./jdk./com.sun. 同属 JDK 保留命名空间", EntryJumpResolver.isJdkOnlySource("javax.sql.DataSource"))
        assertTrue(EntryJumpResolver.isJdkOnlySource("jdk.internal.misc.Unsafe"))
        assertTrue(EntryJumpResolver.isJdkOnlySource("com.sun.proxy.\$Proxy12"))

        assertFalse("业务文件不得被误伤", EntryJumpResolver.isJdkOnlySource("com/corp/biz/OrderServiceImpl.java"))
        assertFalse("javafx 前缀不是 java.（点号边界）", EntryJumpResolver.isJdkOnlySource("javafx.scene.Node"))
        assertFalse("sunrise 前缀不是 sun.（点号边界）", EntryJumpResolver.isJdkOnlySource("sunrise.tools.Helper"))
        assertFalse("空串不否决", EntryJumpResolver.isJdkOnlySource(""))
        assertFalse("空白不否决", EntryJumpResolver.isJdkOnlySource("   "))
    }
}
