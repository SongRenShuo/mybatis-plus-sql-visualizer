package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.util.UiTextClipboard
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * FR-0052 / D332-D4（改方案）：[MultiValuePasteDialog] 行为测试。
 *
 * 钉三条与真机口径相关的约束：
 *  1. 初值优先取**系统剪贴板**（`从 DBX 复制一列` 后点按钮即可直接确定，不用再粘一次）；
 *  2. 确定按钮的可用性 = 「解析出 ≥1 项」（空白 / 纯分隔符禁用，否则点确定会写回空串把值抹掉）；
 *  3. **1 项也允许确定**——[cn.song.mybatisplus.visualizer.sql.MultiValueInput.normalize] 在 1 项时
 *     原样返回，写回去与用户手输逐字相同；≥2 项闸门是给普通 Ctrl+V 的误伤防护，对话框是显式动作。
 *
 * 面板侧接线（确定后写回哪个框、触发哪条变更链）由 `SqlPreviewPanelMultiValueInputTest` 钉。
 */
class MultiValuePasteDialogTest : BasePlatformTestCase() {

    fun testInitialTextComesFromSystemClipboard() {
        UiTextClipboard.copy("x\ny")
        val dialog = MultiValuePasteDialog(project, MultiValuePasteDialog.clipboardSeed())
        try {
            assertEquals("初值应取系统剪贴板原文（换行原样保留，多行框装得下）", "x\ny", dialog.pastedText())
            assertTrue("两行 = 两项，确定应可用", dialog.okEnabledForTest())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    fun testEmptyClipboardYieldsEmptyInitialText() {
        UiTextClipboard.copy("")
        assertEquals("剪贴板无文本时初值为空串", "", MultiValuePasteDialog.clipboardSeed())
        val dialog = MultiValuePasteDialog(project, "")
        try {
            assertFalse("空内容时确定必须禁用（否则一点就把值抹成空）", dialog.okEnabledForTest())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    fun testOkDisabledOnBlankOrSeparatorsOnly() {
        val dialog = MultiValuePasteDialog(project, "")
        try {
            dialog.setTextForTest("   \n\t ")
            assertFalse("只有空白 ⇒ 解析出 0 项 ⇒ 确定禁用", dialog.okEnabledForTest())
            dialog.setTextForTest(" , ,\n,")
            assertFalse("只有分隔符 ⇒ 解析出 0 项 ⇒ 确定禁用", dialog.okEnabledForTest())
            dialog.setTextForTest("a")
            assertTrue("解析出 1 项即可确定（显式动作，不套 ≥2 项闸门）", dialog.okEnabledForTest())
            dialog.setTextForTest("a\nb")
            assertTrue("多项当然可确定", dialog.okEnabledForTest())
            dialog.setTextForTest("")
            assertFalse("清空后重新禁用", dialog.okEnabledForTest())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    fun testSingleQuotedValueCountsAsOneItem() {
        // 判别力：`''` 包裹的单值是**一项**（不是两项）——引号感知拆分，不能让确定按钮在
        // 「看起来像多个值」的形态上误判
        val dialog = MultiValuePasteDialog(project, "'a,b'")
        try {
            assertEquals("引号内的逗号不拆", "'a,b'", dialog.pastedText())
            assertTrue("一项即可确定", dialog.okEnabledForTest())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }
}
