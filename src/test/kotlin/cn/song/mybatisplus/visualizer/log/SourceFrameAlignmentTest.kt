package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.log.agent.AgentEvent
import cn.song.mybatisplus.visualizer.log.agent.AgentEventAdapter
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * T-SourceFrameAlignment 方案 A（入库期换帧）：主位置在工程内解析不到时，把条目改写成候选栈里首个
 * 可解析的业务帧，让**显示链与跳转链读同一份数据**（用户报障 FR-0053 F1：日志里显示公共包、
 * 点一下进了业务代码）。
 *
 * ## 判据（计划册 §七）
 * 1. 主位置不可解析 + 候选可解析 ⇒ 换帧：`sourceFile`/`sourceLine` 落业务帧、F3 标记清空、
 *    `类名#方法名` 跟着换（否则「业务文件 + 框架方法」是第三种误导）；
 * 2. 主位置可解析 ⇒ **原样返回同一个实例**（(b)/(c1)：两链本来就同源，禁止顺手归一化）；
 * 3. 旧 agent 事件（`cands` 三列、无方法名）⇒ 只换位置、`mapperStatement` 置 null（不显示错的）；
 * 4. 无候选 / 空位置 / MP 分页标记 ⇒ 原样返回（与修复前逐字一致）；
 * 5. 负结果按 `sourceFile` 缓存，工程模型变化时作废（JAR 形态每事件不重复付全量解析）。
 *
 * 条目一律走**真协议路径**（agent JSON → [AgentEvent.parse] → [AgentEventAdapter.toEntry]），
 * 与生产入库同一函数；工程内文件用真实磁盘写入 + VFS 刷新（`SourcePathResolver` 只认 LocalFileSystem）。
 *
 * 形态读数来源：计划册 §3.4（agent 侧 `raw`/`candidates`/`primary` 实测）与 §3.7（IDE 侧两链实测）。
 */
class SourceFrameAlignmentTest : BasePlatformTestCase() {

    /**
     * 本用例专属的框架源文件路径（`com/corp/engine/tN/SqlPrintInterceptor.java`）。
     *
     * <p>为什么不能用一个常量路径：`BasePlatformTestCase` 的 `project.basePath` 在同一测试类的各方法间
     * **复用同一份临时目录**——「框架源码在工程里」的用例写下的文件会漏给「框架源码不在工程里」的用例，
     * 形态判定随之翻转（首轮实测 3 例因此假红）。删文件 + 目录 refresh 会让测试卡住（实测 >10 min），
     * 故用「每例一个从不写入的路径」表达「源码不在工程」。
     */
    private val frameworkSource = "com/corp/engine/t${instanceCounter.incrementAndGet()}/SqlPrintInterceptor.java"

    override fun setUp() {
        super.setUp()
        SourceFrameAlignment.clearForTest()
    }

    override fun tearDown() {
        try {
            SourceFrameAlignment.clearForTest()
        } finally {
            super.tearDown()
        }
    }

    // ---------------- 夹具 ----------------

    private fun writeReal(relativePath: String) {
        val f = File(project.basePath!!, relativePath)
        f.parentFile?.mkdirs()
        f.writeText("package com.corp.biz;\npublic class OrderServiceImpl {}\n")
        VfsUtil.markDirtyAndRefresh(false, true, true, f)
        LocalFileSystem.getInstance().refreshAndFindFileByPath(f.absolutePath)
    }

    /** 业务源码在工程里（=「候选可解析」的前提）。 */
    private fun bizSources() {
        writeReal(BIZ_SERVICE)
        writeReal(BIZ_CONTROLLER)
    }

    /**
     * 真协议路径造条目。[cands] 每项 = `file, line, className?, method?`；[threeColumn] 模拟旧 agent
     * （`cands` 只写三列，第四列缺席）。
     */
    private fun entry(
        sourceFile: String? = frameworkSource,
        sourceLine: Int = 196,
        frameFallback: Boolean = false,
        cands: List<Candidate> = listOf(
            Candidate(BIZ_SERVICE, 42, "com.corp.biz.OrderServiceImpl", "queryOrder"),
            Candidate(BIZ_CONTROLLER, 88, "com.corp.biz.OrderController", "get"),
        ),
        threeColumn: Boolean = false,
    ): LogSqlEntry {
        val candsJson = cands.joinToString(",") { c ->
            if (threeColumn) {
                "[\"${c.file}\",${c.line},\"${c.className}\"]"
            } else {
                "[\"${c.file}\",${c.line},\"${c.className}\",\"${c.method}\"]"
            }
        }
        val sfPart = if (sourceFile == null) "" else "\"sf\":\"$sourceFile\",\"sl\":$sourceLine,"
        val ffPart = if (frameFallback) "\"ff\":1," else ""
        val json = "{\"sql\":\"SELECT 1 FROM DUAL\",\"ts\":1765000000000,\"dn\":11000000," +
            sfPart + ffPart + "\"mk\":\"SqlPrintInterceptor\$StatementHandler#invoke\",\"cands\":[$candsJson]}"
        val event = AgentEvent.parse(json) ?: error("事件解析失败：$json")
        return AgentEventAdapter.toEntry(event)
    }

    private data class Candidate(val file: String, val line: Int, val className: String, val method: String)

    // ---------------- 1. (a) 换帧：主位置不可解析 + 候选可解析 ----------------

    fun `test形态a_主位置不可解析且候选可解析_换帧到业务帧`() {
        bizSources()
        val before = entry()
        assertNull(
            "前提：框架源码不在工程里（JAR 形态）",
            SourcePathResolver.resolveVirtualFile(project, frameworkSource),
        )

        val after = SourceFrameAlignment.align(project, before)

        assertEquals("换帧后位置落业务帧（候选栈序首个可解析项）", BIZ_SERVICE, after.sourceFile)
        assertEquals("行号取候选帧的真实行（1-based，与显示/跳转同口径）", 42, after.sourceLine)
        assertEquals(
            "`类名#方法名` 与位置同源（留着框架方法名就是「业务文件+框架方法」）",
            "OrderServiceImpl#queryOrder",
            after.mapperStatement,
        )
        assertFalse("位置已不是框架帧，F3 标记必须清（否则标着框架帧却指向业务帧）", after.sourceFrameFallback)
    }

    fun `test形态a_换帧后显示与跳转同源`() {
        bizSources()
        val after = SourceFrameAlignment.align(project, entry())

        val display = SqlEntryPresentation.headerSourceFragments(after).map { it.text }.joinToString("")
        assertTrue("显示链落业务帧：<$display>", display.contains("OrderServiceImpl.java:42"))
        assertFalse("显示链不得再出现框架帧：<$display>", display.contains("SqlPrintInterceptor"))

        val jump = EntryJumpResolver.resolve(project, after)
        assertTrue("跳转链落业务帧：$jump", jump is EntryJumpResolver.JumpTarget.Precise)
        assertEquals("com/corp/biz/OrderServiceImpl.java", BIZ_SERVICE)
        assertEquals(
            "两链同源：跳转行 = 显示行 - 1（Precise 用 0-based）",
            41,
            (jump as EntryJumpResolver.JumpTarget.Precise).line,
        )
    }

    // ---------------- 2. (b)/(c1) 主位置可解析 ⇒ 零动作 ----------------

    fun `test主位置可解析时原样返回同一实例`() {
        bizSources()
        writeReal(frameworkSource)
        val before = entry()

        val after = SourceFrameAlignment.align(project, before)

        assertSame("主位置可解析 ⇒ 两链已同源，禁止顺手归一化（返回同一实例）", before, after)
    }

    fun `test形态c1_F3回退但主位置可解析_保留标记与框架帧`() {
        bizSources()
        writeReal(frameworkSource)
        val before = entry(frameFallback = true, cands = emptyList())

        val after = SourceFrameAlignment.align(project, before)

        assertSame("(c1) 主位置可解析 ⇒ 不动（F3 的 ⚠ 标记与跳转本来就一致）", before, after)
        val display = SqlEntryPresentation.headerSourceFragments(after).map { it.text }.joinToString("")
        assertTrue("(c1) 仍显示框架帧 + 前缀标记：<$display>", display.contains(SqlLogPanelKt.SOURCE_PREFIX_FALLBACK_MARK))
    }

    // ---------------- 3. 旧 agent（三列，无方法名） ----------------

    fun `test旧agent三列事件_只换位置不显示方法名`() {
        bizSources()
        val before = entry(threeColumn = true)
        assertEquals("旧 agent 事件没有方法名列", emptyList<String>(), before.candidateMethods)

        val after = SourceFrameAlignment.align(project, before)

        assertEquals("位置照换（位置不依赖方法名列）", BIZ_SERVICE, after.sourceFile)
        assertNull(
            "方法名拿不到就置 null（mapperStatementLabel 对 null 不显示）——" +
                "绝不能把框架的 `SqlPrintInterceptor\$StatementHandler#invoke` 留在业务文件旁边",
            after.mapperStatement,
        )
    }

    // ---------------- 4. 零动作形态 ----------------

    fun `test无候选时不换帧`() {
        bizSources()
        val before = entry(cands = emptyList())

        assertSame("候选为空 ⇒ 没有可换的帧，原样返回", before, SourceFrameAlignment.align(project, before))
    }

    fun `test位置为空时不换帧`() {
        bizSources()
        val before = entry(sourceFile = null, sourceLine = 0)

        assertSame("主位置为空（F3 之前的旧 agent）不换帧：无缓存键也无候选语义可对齐", before, SourceFrameAlignment.align(project, before))
    }

    fun `testMP分页计数标记不换帧`() {
        bizSources()
        val before = entry(
            sourceFile = SourceMarkers.MP_PAGINATION_COUNT,
            sourceLine = 1,
            cands = listOf(Candidate(BIZ_SERVICE, 42, "com.corp.biz.OrderServiceImpl", "queryOrder")),
        )

        assertSame("分页计数是纯提示（无用户调用点），换帧只会造出一条假位置", before, SourceFrameAlignment.align(project, before))
    }

    fun `test候选全不可解析时不换帧`() {
        bizSources()
        val before = entry(
            cands = listOf(
                Candidate("com/corp/engine/Engine.java", 84, "com.corp.engine.Engine", "run"),
            ),
        )

        assertSame("候选一个都解析不到 ⇒ 无从换帧，原样返回", before, SourceFrameAlignment.align(project, before))
    }

    // ---------------- 5. 负缓存 ----------------

    fun `test负缓存_工程模型不变时不重复判定且不改变结论`() {
        bizSources()
        val first = SourceFrameAlignment.align(project, entry())
        assertEquals(BIZ_SERVICE, first.sourceFile)
        assertTrue("首次判定后须留下 memo 条目（否则 JAR 形态每事件都付全量解析）", SourceFrameAlignment.memoSize() > 0)

        // 新写一份框架源码：工程模型没变 ⇒ memo 仍说「不可解析」（这正是负缓存的意义：一次判定服务后续事件）
        writeReal(frameworkSource)
        assertEquals(
            "负缓存命中：工程模型未变时沿用既有结论（不每事件重解析）",
            BIZ_SERVICE,
            SourceFrameAlignment.align(project, entry()).sourceFile,
        )

        // 清场后重新判定 ⇒ 结论翻转（证明上面那一条真的是缓存，不是解析不出）
        SourceFrameAlignment.clearForTest()
        val fresh = entry()
        assertSame(
            "清缓存后主位置可解析 ⇒ 回到零动作",
            fresh,
            SourceFrameAlignment.align(project, fresh),
        )
    }

    // ---------------- 6. (c2)：换不了帧 ⇒ 明示不可跳转 ----------------

    /** (c2) 真机形态：回退路径的候选是同一框架的另一个 `.java`（同样只在 JAR 里），工程内一个都解析不到。 */
    private fun c2Entry() = entry(
        frameFallback = true,
        cands = listOf(Candidate("com/corp/engine/Engine.java", 84, "com.corp.engine.Engine", "run")),
    )

    fun `test形态c2_框架在JAR_置不可跳转标记并改标显示`() {
        bizSources()
        val before = c2Entry()

        val after = SourceFrameAlignment.align(project, before)

        assertTrue("F3 回退帧在工程内无源码 ⇒ 置不可跳转标记", after.sourceFrameJarOnly)
        assertEquals("位置不动（换不了帧，只能承认它）", frameworkSource, after.sourceFile)
        assertEquals(196, after.sourceLine)
        val display = SqlEntryPresentation.headerSourceFragments(after).map { it.text }.joinToString("")
        assertTrue("显示须明说不可跳转：<$display>", display.contains(SqlLogPanelKt.SOURCE_FRAME_JAR_ONLY_MARK))
        assertFalse(
            "同一句话不能既表示「点一下能到」：<$display>",
            display.contains(SqlLogPanelKt.SOURCE_PREFIX_FALLBACK_MARK),
        )
    }

    fun `test形态c2_跳转读到标记就不做候选回退`() {
        bizSources()
        val after = SourceFrameAlignment.align(project, c2Entry())

        val jump = EntryJumpResolver.resolve(project, after)
        assertTrue("位置工程内无源码 ⇒ NotFound（不是 Precise）：$jump", jump is EntryJumpResolver.JumpTarget.NotFound)
        assertTrue(
            "明示不可跳转的条目不得把候选帧再摆出来（候选全是用户自己登记前缀剔掉的帧）：$jump",
            (jump as EntryJumpResolver.JumpTarget.NotFound).candidates.isEmpty(),
        )
    }

    fun `test形态c2_候选为空时同样置不可跳转标记`() {
        bizSources()
        val after = SourceFrameAlignment.align(project, entry(frameFallback = true, cands = emptyList()))

        assertTrue("真机 (c2) 的候选恒为空（同源文件被 buildFrame 去重）⇒ 同样只能明示不可跳转", after.sourceFrameJarOnly)
    }

    fun `test非回退条目候选全落空_不置不可跳转标记`() {
        bizSources()
        val before = entry(
            frameFallback = false,
            cands = listOf(Candidate("com/corp/engine/Engine.java", 84, "com.corp.engine.Engine", "run")),
        )

        assertSame(
            "非 F3 回退条目的「有位置但跳不到」是修复前就有的形态，不属本册判据，不得顺手改",
            before,
            SourceFrameAlignment.align(project, before),
        )
    }

    fun `test不可跳转标记_历史载荷往返与旧载荷兼容`() {
        val flagged = LogSqlEntry(
            "SELECT 1", "SELECT 1", emptyList(), System.currentTimeMillis(), null, null, SqlSource.UNKNOWN,
            null, frameworkSource, 196, emptyList(), emptyList(), null, null, 0L, null,
            null, null, null, null, null, null, CaptureProvenance.UNKNOWN, null,
            emptyList(), true, true, null, null, null,
        )
        val decoded = SqlLogParamCodec.decode(SqlLogParamCodec.encodeEntry(flagged))
            ?: throw AssertionError("decode 失败")
        assertTrue("历史页读回后标记不得丢（否则同条目两页显示不一致）", decoded.sourceFrameJarOnly)

        // 旧载荷（无 `fj` 键）→ false：行为与修复前一致，旧文件不迁移
        val legacy = SqlLogParamCodec.decode(
            SqlLogParamCodec.encodeEntry(
                LogSqlEntry(
                    "SELECT 1", "SELECT 1", emptyList(), System.currentTimeMillis(), null, null, SqlSource.UNKNOWN,
                    null, "a/B.java", 0, emptyList(), emptyList(), null, null, 0L, null,
                    null, null, null, null, null, null, CaptureProvenance.UNKNOWN, null,
                    emptyList(), false, false, null, null, null,
                ),
            ),
        ) ?: throw AssertionError("decode 失败")
        assertFalse("旧条目无该键 ⇒ 保持可跳判定（与修复前一致）", legacy.sourceFrameJarOnly)
    }

    // ---------------- 7. 协议第四列 ----------------

    fun `test协议第四列_候选方法名解析`() {
        val e = entry()
        assertEquals("第四列 method 必须恢复解析（换帧要靠它换 `类名#方法名`）", 2, e.candidateMethods.size)
        assertEquals(listOf("queryOrder", "get"), e.candidateMethods)
        assertEquals(listOf("com.corp.biz.OrderServiceImpl", "com.corp.biz.OrderController"), e.candidateClasses)
        assertEquals(listOf(BIZ_SERVICE to 42, BIZ_CONTROLLER to 88), e.sourceCandidates)
    }

    private companion object {
        /** 每个用例一个独立的框架包路径：`project.basePath` 在同类各方法间复用，共用一个路径会互相污染。 */
        val instanceCounter = java.util.concurrent.atomic.AtomicInteger()

        const val BIZ_SERVICE = "com/corp/biz/OrderServiceImpl.java"
        const val BIZ_CONTROLLER = "com/corp/biz/OrderController.java"
    }
}
