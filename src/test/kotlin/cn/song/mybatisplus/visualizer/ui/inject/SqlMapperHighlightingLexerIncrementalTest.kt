package cn.song.mybatisplus.visualizer.ui.inject

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.ex.util.LexerEditorHighlighter
import com.intellij.openapi.editor.highlighter.EditorHighlighter
import com.intellij.openapi.editor.highlighter.HighlighterClient
import com.intellij.openapi.project.Project
import com.intellij.psi.tree.IElementType
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-UsageViolations P5：`SqlMapperHighlightingLexer` 去掉 `RestartableLexer` 之后的
 * **增量重着色正确性**回归网。
 *
 * 去掉接口的行为风险写在类 KDoc 里（「编辑 `#{…}`/`${…}` 中段后平台会退到最近一个 SQL 顶层 token
 * 边界重扫」）。这条路径只由平台的 `LexerEditorHighlighter` 走（`documentChanged` →
 * `incrementalUpdate`），直接驱动 lexer 的单测碰不到它，故本类**用真的高亮器**：
 * `setText(原文)` → 改文档（改动点在参数中段）→ 把平台会收到的那条 `DocumentEvent` 交给高亮器
 * → 比对「增量重着色结果」与「全量重扫结果」逐 token 相等。
 *
 * 断言口径两条：
 *  1. 增量结果 == 全量重扫结果（token 类型 + 边界 + 文本）；
 *  2. 显式点名闭合 `}` 仍是 `PARAM_HASH`（**不得**退化成 `BRACE` 普通标点）——这正是去掉
 *     `RestartableLexer` 会踩到的那个坑的签名。
 */
class SqlMapperHighlightingLexerIncrementalTest : BasePlatformTestCase() {

    /** 参数中段插入一个字符后，增量重着色必须与全量重扫逐 token 一致。 */
    fun test编辑参数中段后增量重着色与全量重扫逐token一致() {
        assertIncrementalMatchesFullRelex(
            before = "SELECT * FROM t WHERE a = #{id} AND b = 1",
            insertAt = "SELECT * FROM t WHERE a = #{id".length,
            inserted = "x",
        )
    }

    /** `${…}` OGNL 子状态同样：中段编辑后嵌套花括号深度不丢。 */
    fun test编辑OGNL中段后增量重着色与全量重扫逐token一致() {
        assertIncrementalMatchesFullRelex(
            before = "SELECT * FROM t WHERE a = \${name} AND b = 1",
            insertAt = "SELECT * FROM t WHERE a = \${na".length,
            inserted = "me",
        )
    }

    /** 参数中段编辑后，闭合 `}` 必须仍是参数定界符 token（不得退化成普通标点 `BRACE`）。 */
    fun test编辑参数中段后闭合花括号仍是参数定界符() {
        val before = "SELECT * FROM t WHERE a = #{id} AND b = 1"
        val after = "SELECT * FROM t WHERE a = #{idx} AND b = 1"
        val highlighter = highlightThenEdit(before, "SELECT * FROM t WHERE a = #{id".length, "x")
        val closeIndex = after.indexOf('}')
        assertEquals(
            "闭合 `}` 必须与起头定界符同类（PARAM_HASH），不得退化成 BRACE",
            SqlMapperTT.PARAM_HASH,
            tokenTypeAt(highlighter, closeIndex),
        )
    }

    // ------------------------------------------------------------------
    // 驱动与比对
    // ------------------------------------------------------------------

    private fun assertIncrementalMatchesFullRelex(before: String, insertAt: Int, inserted: String) {
        val after = before.substring(0, insertAt) + inserted + before.substring(insertAt)
        val highlighter = highlightThenEdit(before, insertAt, inserted)
        assertEquals(
            "增量重着色结果必须与全量重扫逐 token 一致（不一致＝重扫起点状态丢了）",
            fullLex(after),
            highlighterTokens(highlighter, after),
        )
    }

    /**
     * 建高亮器 → `setText(原文)`（全量建段）→ 在 [insertAt] 处插入 [inserted] → 把平台会收到的
     * 那条 `DocumentEvent` 交给高亮器（走 `documentChanged` → `incrementalUpdate`）。
     */
    private fun highlightThenEdit(before: String, insertAt: Int, inserted: String): EditorHighlighter {
        val highlighter = LexerEditorHighlighter(
            SqlMapperSyntaxHighlighter(),
            EditorColorsManager.getInstance().globalScheme,
        )
        val document = EditorFactory.getInstance().createDocument(before)
        // 高亮器需要宿主（HighlighterClient）才能增量更新：它要取文档、并回调 repaint。
        highlighter.setEditor(object : HighlighterClient {
            override fun getProject(): Project = this@SqlMapperHighlightingLexerIncrementalTest.project
            override fun getDocument(): Document = document
            override fun repaint(start: Int, end: Int) = Unit
        })
        highlighter.setText(before)
        var captured: DocumentEvent? = null
        document.addDocumentListener(
            object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) {
                    captured = event
                }
            },
            testRootDisposable,
        )
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(insertAt, inserted) }
        val event = requireNotNull(captured) { "文档编辑未产生 DocumentEvent" }
        highlighter.documentChanged(event)
        return highlighter
    }

    /** 直接用 lexer 全量扫一遍（基准）。 */
    private fun fullLex(text: String): List<String> {
        val lexer = SqlMapperHighlightingLexer()
        lexer.start(text)
        val out = ArrayList<String>()
        while (lexer.tokenType != null) {
            out += "${lexer.tokenType} ${lexer.tokenStart}..${lexer.tokenEnd} ${text.substring(lexer.tokenStart, lexer.tokenEnd)}"
            lexer.advance()
        }
        return out
    }

    /** 高亮器当前的分段结果（增量重着色后）。 */
    private fun highlighterTokens(highlighter: EditorHighlighter, text: String): List<String> {
        val out = ArrayList<String>()
        val iterator = highlighter.createIterator(0)
        while (!iterator.atEnd()) {
            out += "${iterator.tokenType} ${iterator.start}..${iterator.end} ${text.substring(iterator.start, iterator.end)}"
            iterator.advance()
        }
        return out
    }

    private fun tokenTypeAt(highlighter: EditorHighlighter, offset: Int): IElementType? =
        highlighter.createIterator(offset).tokenType
}
