package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.components.CopyExecutableSqlAction
import cn.song.mybatisplus.visualizer.util.UiTextClipboard
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D332 预览可读性最小补丁：展示层软折行纯函数 + 复制产物零影响的回归断言。
 *
 * 复制链取编辑器文档原文（`SqlPreviewPanel.copySql` / `CopyExecutableSqlAction.assembleProduct`），
 * [SqlReadability.softWrap] 只产出展示文本；这里同时断言纯函数契约与端到端复制一致性。
 */
class SqlReadabilityTest : BasePlatformTestCase() {

    private val longSelect = "SELECT id, user_name, email, created_at, updated_at " +
        "FROM t_user WHERE status = 1 AND deleted = 0 ORDER BY created_at DESC"

    fun test短SQL逐字不变() {
        val short = "SELECT id FROM user WHERE id = 1"
        assertEquals(short, SqlReadability.softWrap(short, 96))
        assertEquals(short, SqlReadability.softWrap(short, short.length))
        assertEquals("", SqlReadability.softWrap("", 40))
        assertEquals(short, SqlReadability.softWrap(short, 0))
    }

    fun test长SELECT按子句折行并缩进() {
        val wrapped = SqlReadability.softWrap(longSelect, 40)
        assertNotEquals(longSelect, wrapped)
        assertTrue("FROM 应顶格折行，实际=$wrapped", wrapped.contains("\n    FROM t_user"))
        assertTrue("WHERE 应顶格折行，实际=$wrapped", wrapped.contains("\n    WHERE status = 1"))
        assertTrue("ORDER BY 应顶格折行，实际=$wrapped", wrapped.contains("\n    ORDER BY created_at DESC"))
        assertTrue("每行须在宽度内，实际=$wrapped", wrapped.lines().all { it.length <= 40 })
        // 只插入换行 + 缩进，原 SQL 字符序列逐字保留
        assertEquals(longSelect, wrapped.replace("\n    ", ""))
    }

    fun test动态标签与占位符不被切断() {
        val tag = """<if test="name != null and name != ''"> AND name = #{name} </if>"""
        val sql = "SELECT id, user_name, email FROM t_user WHERE 1 = 1 $tag AND \${column} > #{minId} ORDER BY id DESC"
        val wrapped = SqlReadability.softWrap(sql, 32)
        assertNotEquals(sql, wrapped)
        assertTrue("动态标签须整段保留，实际=$wrapped", wrapped.contains(tag))
        assertTrue("\${} 占位须整段保留，实际=$wrapped", wrapped.contains("\${column}"))
        assertTrue("#{} 占位须整段保留，实际=$wrapped", wrapped.contains("#{minId}"))
        assertEquals(sql, wrapped.replace("\n    ", ""))
    }

    fun test复制产物不受展示折行影响() {
        val displayed = SqlReadability.softWrap(longSelect, 40)
        assertNotEquals(longSelect, displayed)
        val product = CopyExecutableSqlAction.assembleProduct(longSelect)
        assertEquals("复制产物须与原始 SQL 逐字一致", longSelect, product.text)
        assertFalse("复制产物不得含展示缩进", product.text.contains("\n    "))
        assertEquals(product.text, CopyExecutableSqlAction.assembleProduct(longSelect).text)
    }

    fun test展示折行后端到端复制仍逐字一致() {
        val state = PluginSettings.getInstance().state
        val originalFormat = state.formatSql
        state.formatSql = false
        try {
            val panel = SqlPreviewPanel(null)
            com.intellij.openapi.util.Disposer.register(testRootDisposable, panel)
            panel.showSql(longSelect)
            assertNotEquals("长 SQL 应有可读性展示文本", longSelect, SqlReadability.softWrap(longSelect, 40))
            val editor = panel.editorForTest()
            assertNotNull(editor)
            assertEquals("折行不得写回文档", longSelect, editor!!.document.text)
            assertTrue("复制应成功", panel.copySql())
            assertEquals("剪贴板产物须与原文逐字一致", longSelect, UiTextClipboard.readText())
            panel.clear()
        } finally {
            state.formatSql = originalFormat
        }
    }
}
