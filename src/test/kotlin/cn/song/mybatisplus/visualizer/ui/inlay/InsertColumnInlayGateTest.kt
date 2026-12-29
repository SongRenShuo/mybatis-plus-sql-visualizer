package cn.song.mybatisplus.visualizer.ui.inlay

import cn.song.mybatisplus.visualizer.xml.XmlStatementKind
import com.intellij.codeInsight.hints.InlayDumpUtil
import com.intellij.codeInsight.hints.declarative.HintFormat
import com.intellij.codeInsight.hints.declarative.InlayPayload
import com.intellij.codeInsight.hints.declarative.InlayPosition
import com.intellij.codeInsight.hints.declarative.InlayProviderPassInfo
import com.intellij.codeInsight.hints.declarative.InlayTreeSink
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition
import com.intellij.codeInsight.hints.declarative.OwnBypassCollector
import com.intellij.codeInsight.hints.declarative.PresentationTreeBuilder
import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayHintsPass
import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayRenderer
import com.intellij.codeInsight.hints.declarative.impl.TextInlayPresentationEntry
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * INSERT 目标列 inlay 的**收集契约 + 规划缓存**测试（T-PerfSweep6 T-PS6-01）。
 *
 * ## T-UsageViolations P4 迁移后的口径变化（重要）
 *
 * 原实现走 legacy `com.intellij.codeInsight.hints` 的 `InlayHintsCollector.collect(element, editor, sink)`：
 * 平台真机 pass 把分片元素交给 `JobLauncher.invokeConcurrentlyUnderProgress` **并发**回调、
 * 且平台测试链对每个 PSI 元素都回调一次，故「一次性 `AtomicBoolean` 闸门」是当时唯一能保证
 * 「每 collector 只投一遍」的手段（T-PS6-01）。
 *
 * 迁到 declarative API 后收集器是 `OwnBypassCollector`：`DeclarativeInlayHintsPass.doCollectInformation`
 * **每 pass 恰好调一次** `collectHintsForFile(myFile, sink)`（243 源码实证：单线程普通 for 循环），
 * 「并发分片 + 逐元素回调」这一竞态面**由协议本身消除**，`AtomicBoolean` 闸门随之删除。
 * 故本类第 1 条用例从「并发下闸门只放一个线程」改写为等价的不变量——
 * **一次 declarative pass = 每个位点恰好一枚 inlay（无重复投递）**。
 *
 * 覆盖点：
 *  1. **一次 pass 一次收集、位点无重复**：跑真实 declarative pass 后按 offset 统计 inlay 数，
 *     每个 offset 恰 1 枚（若收集器退化成 `SharedBypassCollector` 式的逐元素投递，这里会读出重复）；
 *  2. **stamp 未变不重算**：同文档连续两次取 collector（模拟平台逐 pass 新建 collector）→
 *     `InsertColumnInlayPlanner.planInvocationCount` 第二次不增（缓存命中）；
 *  3. **stamp 变更后结果正确**：文档改写后重新规划，提示条数/位点随新文本；
 *  4. **越界防御 + 既有提示文案回归**：真实渲染链 dump 与改动前逐字节一致；全部投递位点落在
 *     文档范围内。
 *
 * 注：`InsertColumnInlayCollector` 是文件级 private，用例一律经公共 `createCollector` 取实例
 * （既有 `PreviewInsertColumnInlayProviderTest` 同路）。
 */
class InsertColumnInlayGateTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        // T-PreviewInlayNativeYield：让位门在测试平台（IU 2024.3.7.1，DatabaseTools 在位）会把 provider
        // 整体短路成零提示。本类验的是「让位门以内」的既有契约（收集器契约 + 规划缓存），故先钉死
        // 「原生不在位」，读数与该门上线前逐字一致；让位门本身另有 NativeColumnInlayYieldGateTest。
        NativeColumnInlayYieldGate.resetForTest()
        NativeColumnInlayYieldGate.probe = { false }
    }

    override fun tearDown() {
        try {
            NativeColumnInlayYieldGate.resetForTest()
        } finally {
            super.tearDown()
        }
    }

    private val provider = PreviewInsertColumnInlayProvider()

    private val insertSql = "INSERT INTO user (id, name) VALUES (1, 'admin')"

    /**
     * 只记位点的 sink：把 `addPresentation` 的 `InlineInlayPosition.offset` 记下来，不触碰真实 `InlayModel`。
     *
     * 平台侧每个 presentation 对应编辑器上一枚 inlay，故「投递条数」就是本类要断言的量。
     */
    private class CountingSink : InlayTreeSink {
        val offsets = ConcurrentLinkedQueue<Int>()

        override fun addPresentation(
            position: InlayPosition,
            payloads: List<InlayPayload>?,
            tooltip: String?,
            hintFormat: HintFormat,
            builder: PresentationTreeBuilder.() -> Unit,
        ) {
            if (position is InlineInlayPosition) offsets.add(position.offset)
        }

        override fun whenOptionEnabled(optionId: String, block: () -> Unit) = block()
    }

    /** 配好双锚点（预览文件名 + 语句类型载体），返回 (file, editor)。 */
    private fun configurePreview(sql: String): Pair<PsiFile, Editor> {
        myFixture.configureByText(PreviewInlayScope.PREVIEW_FILE_NAME_SAMPLE, sql)
        val file = myFixture.file
        val editor = myFixture.editor
        PreviewInlayScope.attach(editor, XmlStatementKind.INSERT)
        PreviewInlayScope.attach(file, XmlStatementKind.INSERT)
        return file to editor
    }

    /** 取一个新 collector（模拟平台逐 pass 新建）并收集一次，返回投递的 offset 列表。 */
    private fun collectOnce(file: PsiFile, editor: Editor): List<Int> {
        val sink = CountingSink()
        val collector = provider.createCollector(file, editor) as? OwnBypassCollector
            ?: error("预览文件名 + INSERT 载体下 provider 必须给出 collector（作用域闸门回归）")
        collector.collectHintsForFile(file, sink)
        return sink.offsets.toList()
    }

    /**
     * 跑一遍真实 declarative pass，返回编辑器上实际落地的 inlay 位点（含重复计数）。
     *
     * 线程纪律照平台自家 `DeclarativeInlayHintsProviderTestCase`：pass 的构造与收集必须在后台线程
     * （`TextEditorHighlightingPass` 构造期即 `assertBackgroundThread`），应用必须在 EDT
     * （`applyInlayData` 是 `@RequiresEdt`）。
     */
    private fun runRealPass(file: PsiFile, editor: Editor): List<Int> {
        val providerInfo = InlayProviderPassInfo(
            provider,
            PreviewInsertColumnInlayProvider.PROVIDER_ID,
            emptyMap(),
        )
        val pass = ActionUtil.underModalProgress(project, "") {
            DeclarativeInlayHintsPass(file, editor, listOf(providerInfo), isPreview = false)
        }
        ActionUtil.underModalProgress(project, "") {
            pass.doCollectInformation(EmptyProgressIndicator())
        }
        pass.applyInformationToEditor()
        val length = editor.document.textLength
        return editor.inlayModel.getInlineElementsInRange(0, length)
            .filter { it.renderer is DeclarativeInlayRenderer }
            .map { it.offset }
    }

    // ------------------------------------------------------------------
    // 1. 一次 pass 一次收集、位点无重复（原「一次性闸门」的等价不变量）
    // ------------------------------------------------------------------

    fun test一次pass内每个位点恰一枚inlay() {
        InsertColumnInlayPlanCache.clearForTest()
        val (file, editor) = configurePreview(insertSql)
        val offsets = runRealPass(file, editor)

        assertEquals(
            "INSERT INTO user (id, name) VALUES (1, 'admin') → 两枚目标列 inlay（id / name）",
            2,
            offsets.size,
        )
        assertEquals(
            "同一 offset 上不得出现重复 inlay（逐元素回调式投递会在这里读出重复）：$offsets",
            offsets.size,
            offsets.toSet().size,
        )
        // 再跑一遍同一 pass 形态（平台每次 highlighting 都新建 pass）：读数必须稳定、不累积
        val second = runRealPass(file, editor)
        assertEquals("重复跑 pass 不得让 inlay 累积（declarative pass 自会按 providerId 原位更新）", offsets, second)
    }

    // ------------------------------------------------------------------
    // 2. stamp 未变不重算（规划调用计数探针）
    // ------------------------------------------------------------------

    fun test同一文档stamp未变时不重算规划() {
        InsertColumnInlayPlanCache.clearForTest()
        val (file, editor) = configurePreview(insertSql)

        val base = InsertColumnInlayPlanner.planInvocationCount
        val first = collectOnce(file, editor)
        assertEquals("首次调用（空槽）必须真跑规划", base + 1, InsertColumnInlayPlanner.planInvocationCount)
        assertEquals("首次投递两条目标列提示", 2, first.size)

        val afterFirst = InsertColumnInlayPlanner.planInvocationCount
        // 平台每个 highlighting pass 都新建 collector，故「第二次」用新 collector 表达跨 pass 复用
        val second = collectOnce(file, editor)
        assertEquals(
            "stamp 未变 → 跨 collector（跨 pass）第二次不得重跑规划（缓存命中）",
            afterFirst,
            InsertColumnInlayPlanner.planInvocationCount,
        )
        assertEquals("缓存命中复用的结果须与首次逐条一致", first, second)
    }

    fun test不同文档不共享缓存() {
        InsertColumnInlayPlanCache.clearForTest()
        val (fileA, editorA) = configurePreview(insertSql)
        val hintsA = collectOnce(fileA, editorA)

        // 另一个文档（不同文本 → 不同条数）：缓存不得把 A 的结果搬到 B 上
        val (fileB, editorB) = configurePreview("INSERT INTO t (a, b, c) VALUES (1, 2, 3)")
        val hintsB = collectOnce(fileB, editorB)
        assertEquals("第二个文档必须重新规划（文档身份不匹配）", 3, hintsB.size)
        assertEquals("第一个文档的读数不受影响", 2, hintsA.size)
    }

    // ------------------------------------------------------------------
    // 3. stamp 变更后结果正确
    // ------------------------------------------------------------------

    fun test文档改写后重新规划且结果随新文本() {
        InsertColumnInlayPlanCache.clearForTest()
        val (file, editor) = configurePreview("INSERT INTO user (id, name) VALUES (1, 'a')")
        assertEquals("改写前两条提示", 2, collectOnce(file, editor).size)

        val rewritten = "INSERT INTO t (a, b, c) VALUES (1, 2, 3)"
        WriteCommandAction.runWriteCommandAction(project) {
            editor.document.setText(rewritten)
        }
        val after = collectOnce(file, editor)
        assertEquals(
            "stamp 变更 → 必须重规划：新文本 3 列 3 值 → 3 条提示（复用旧结果会得到 2 条）",
            3,
            after.size,
        )

        val countAfterRewrite = InsertColumnInlayPlanner.planInvocationCount
        collectOnce(file, editor)
        assertEquals(
            "改写后第二次收集再次命中缓存（同一新文本、stamp 未变）",
            countAfterRewrite,
            InsertColumnInlayPlanner.planInvocationCount,
        )
    }

    // ------------------------------------------------------------------
    // 4. 越界防御 + 既有提示文案回归
    // ------------------------------------------------------------------

    fun test全部投递位点落在文档范围内() {
        // 越界条目会被静默跳过（平台 addInlineElement 越界即硬断言，显示层功能不得升级成异常）。
        // 本例覆盖含截断/未闭合形态的语料，断言投递位点一律在 [0, textLength]。
        //
        // **判别力补齐（独立复核 minor）**：原先只断言「每个位点都落在范围内」——若规划器退化为
        // 「任何输入都零提示」（正是本防御要兜的场景），offsets 为空、循环体不执行、用例照样绿。
        // 故对**已知良好**的首条语料额外断言「投递非空」，把「退化即红」补上。
        for ((i, sql) in listOf(
            insertSql,
            "INSERT INTO user (id, name) VALUES (1, 'admin'), (2, 'root')",
            "INSERT INTO user (id, name) SELECT x, y FROM s",
            "INSERT INTO user (id, name) VALUES (1, 'admin'", // 未闭合 → 规划器放弃，零提示
            "INSERT INTO user (id, name) SELECT",
        ).withIndex()) {
            InsertColumnInlayPlanCache.clearForTest()
            val (file, editor) = configurePreview(sql)
            val offsets = collectOnce(file, editor)
            val length = editor.document.textLength
            if (i == 0) {
                assertTrue(
                    "已知良好的 INSERT 必须产出至少一条插入列提示（零提示＝规划器已退化，本用例必须变红）",
                    offsets.isNotEmpty(),
                )
            }
            for (offset in offsets) {
                assertTrue(
                    "投递位点 $offset 必须落在 [0, $length] 内（sql=$sql）",
                    offset in 0..length,
                )
            }
        }
    }

    fun test提示文案与渲染链逐字节回归() {
        // 走真实 declarative 渲染链（DeclarativeInlayHintsPass + InlayDumpUtil）断言渲染文本不变——
        // 收集契约/缓存改动只应省重复计算，不得改渲染。
        InsertColumnInlayPlanCache.clearForTest()
        val (file, editor) = configurePreview(insertSql)

        runRealPass(file, editor)
        val dumped = InlayDumpUtil.dumpHintsInternal(
            insertSql,
            renderer = { renderer, _ ->
                (renderer as DeclarativeInlayRenderer).presentationList.getEntries()
                    .joinToString("|") { entry -> (entry as TextInlayPresentationEntry).text }
            },
            file = file,
            editor = editor,
            document = myFixture.getDocument(file),
        )
        assertEquals(
            "收集契约/缓存改动后渲染文本必须逐字节不变",
            "INSERT INTO user (id, name) VALUES (/*<# id #>*/1, /*<# name #>*/'admin')",
            dumped,
        )
    }
}
