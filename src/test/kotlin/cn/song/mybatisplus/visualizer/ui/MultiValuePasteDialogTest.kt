package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.sql.RuntimeSlotValues
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.UiTextClipboard
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * FR-0052 / D332-D4（改方案）+ FR-0053 / D333：[MultiValuePasteDialog] 行为测试。
 *
 * 钉五条与真机口径相关的约束：
 *  1. 初值 = **调用方传入的值框当前文本**，原样回显（D333-D1：`1,2,3` / `"a4","b4"` / `O'Reilly`
 *     逐字进对话框）；值框为空 ⇒ 对话框为空；
 *  2. **不读系统剪贴板**：剪贴板预置哨兵文本时对话框内容必须不受影响（旧口径的病灶就是这个）；
 *  3. 光标置末尾、不选中（D333-D3：回显是为了续写/微调，全选会让「随手一敲」清空全部值）；
 *  4. 底部「已识别 N 项」随内容刷新，超 [RuntimeSlotValues.MAX_LOOP_ITEMS] 时改说「仅取前 N 项」；
 *  5. 确定按钮的可用性 = 「解析出 ≥1 项」（空白 / 纯分隔符禁用，否则点确定会写回空串把值抹掉）；
 *     **1 项也允许确定**——[cn.song.mybatisplus.visualizer.sql.MultiValueInput.normalize] 在 1 项时
 *     原样返回，写回去与用户手输逐字相同；≥2 项闸门是给普通 Ctrl+V 的误伤防护，对话框是显式动作。
 *
 * 面板侧接线（确定后写回哪个框、早退语义）由 `SqlPreviewPanelMultiValueInputTest` 钉。
 */
class MultiValuePasteDialogTest : BasePlatformTestCase() {

    // ------------------------------------------------------------------
    // 回显（D333-D1）
    // ------------------------------------------------------------------

    fun testInitialTextEchoesGivenValueVerbatim() {
        // 三种真机形态：纯逗号列表 / 双引号列表 / 带撇号的单值——都必须**逐字**回显，
        // 不做任何拆行或改引号（零语义漂移，确定后 normalize 往返幂等）
        listOf("1,2,3", "\"a4\",\"b4\"", "O'Reilly").forEach { seed ->
            val dialog = MultiValuePasteDialog(project, seed)
            try {
                assertEquals("初值必须逐字等于值框内容：$seed", seed, dialog.pastedText())
                assertTrue("解析出 ≥1 项，确定应可用：$seed", dialog.okEnabledForTest())
            } finally {
                Disposer.dispose(dialog.disposable)
            }
        }
    }

    fun testEmptyInitialTextStaysEmptyAndIgnoresClipboard() {
        // D333-D1：初值只来自值框，**不读剪贴板**。哨兵文本必须一个字符都不进对话框
        UiTextClipboard.copy(SENTINEL_CLIP)
        val dialog = MultiValuePasteDialog(project, "")
        try {
            assertEquals("空值框 ⇒ 对话框为空，且不得读剪贴板", "", dialog.pastedText())
            assertFalse("空内容时确定必须禁用（否则一点就把值抹成空）", dialog.okEnabledForTest())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    fun testNonEmptyValueIgnoresClipboardToo() {
        // 回显优先于剪贴板的另一半：值框有内容时剪贴板也不能混进来
        UiTextClipboard.copy(SENTINEL_CLIP)
        val dialog = MultiValuePasteDialog(project, "a4,b4")
        try {
            assertEquals("初值只能是值框内容", "a4,b4", dialog.pastedText())
            assertFalse(
                "剪贴板内容不得混入：${dialog.pastedText()}",
                dialog.pastedText().contains(SENTINEL_CLIP),
            )
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    // ------------------------------------------------------------------
    // 光标位置（D333-D3）
    // ------------------------------------------------------------------

    fun testCaretSitsAtEndWithoutSelection() {
        val dialog = MultiValuePasteDialog(project, "1,2,3")
        try {
            assertEquals("光标置末尾（续写/微调）", 5, dialog.caretForTest())
            assertEquals("不得全选（全选会被随手一敲清空）", "", dialog.selectionForTest())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    // ------------------------------------------------------------------
    // 标题与读数（D333：标题自适应 + 「已识别 N 项」）
    // ------------------------------------------------------------------

    /**
     * D333 真机走查补充：文本域里 Enter 是**换行**（「一行一个值」要求如此），DialogWrapper 的默认
     * 按钮吃不到 Enter——必须另给 Ctrl+Enter，否则用户会以为「回车就能确定」却毫无反应。
     */
    fun testCtrlEnterBindingConfirmsOnlyWithContent() {
        val empty = MultiValuePasteDialog(null, "")
        val emptyAction = empty.confirmActionForTest()
        assertNotNull("Ctrl+Enter 绑定必须存在（否则只能点按钮）", emptyAction)
        emptyAction!!.actionPerformed(null)
        assertFalse("空内容时 Ctrl+Enter 不得关闭对话框（与确定按钮同闸门）", empty.isOK)

        val filled = MultiValuePasteDialog(null, "1,2")
        filled.confirmActionForTest()!!.actionPerformed(null)
        assertTrue("有内容时 Ctrl+Enter 应确认关闭", filled.isOK)
    }

    fun testTitleAdaptsToEmptyOrNonEmptyValue() {
        val empty = MultiValuePasteDialog(project, "")
        try {
            assertEquals(
                "空框是「粘贴」",
                MpSqlVisualizerBundle.message("panel.multiValue.paste.title"),
                empty.title,
            )
        } finally {
            Disposer.dispose(empty.disposable)
        }
        val filled = MultiValuePasteDialog(project, "1,2,3")
        try {
            assertEquals(
                "有内容时是「编辑」（回显上线后的常态）",
                MpSqlVisualizerBundle.message("panel.multiValue.edit.title"),
                filled.title,
            )
        } finally {
            Disposer.dispose(filled.disposable)
        }
    }

    fun testCountLabelReportsRecognizedItems() {
        val dialog = MultiValuePasteDialog(project, "")
        try {
            dialog.setTextForTest("1,2,3")
            assertEquals(
                "三项",
                MpSqlVisualizerBundle.message("panel.multiValue.paste.count", 3),
                dialog.countTextForTest(),
            )
            dialog.setTextForTest("'a,b'")
            assertEquals(
                "引号内的逗号不拆，仍是一项",
                MpSqlVisualizerBundle.message("panel.multiValue.paste.count", 1),
                dialog.countTextForTest(),
            )
            dialog.setTextForTest(" , \n,")
            assertEquals(
                "只有分隔符 ⇒ 0 项",
                MpSqlVisualizerBundle.message("panel.multiValue.paste.count", 0),
                dialog.countTextForTest(),
            )
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    fun testCountLabelReportsTruncationBeyondLoopLimit() {
        val limit = RuntimeSlotValues.MAX_LOOP_ITEMS
        val dialog = MultiValuePasteDialog(project, (1..limit + 1).joinToString(","))
        try {
            assertEquals(
                "超过 $limit 项要明说只取前 $limit 项（截断的唯一可见处）",
                MpSqlVisualizerBundle.message("panel.multiValue.paste.count.truncated", limit, limit + 1),
                dialog.countTextForTest(),
            )
            assertTrue("超限也仍可确定（取前 $limit 项）", dialog.okEnabledForTest())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    // ------------------------------------------------------------------
    // 确定可用性
    // ------------------------------------------------------------------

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

    // ------------------------------------------------------------------
    // 按钮文案跟随插件语言（2026-12-15 用户真机反馈：中文插件下显示 OK / Cancel）
    // ------------------------------------------------------------------

    fun testOkAndCancelButtonTextsFollowPluginLanguage() {
        // DialogWrapper 默认 OK/Cancel 文案取自平台 bundle（跟随 IDE 语言，英文 IDE 下即英文），
        // 必须按插件 bundle 覆盖——与 ExplainPlanDialog/SqlPreviewDialog 既有做法同口径。
        val dialog = MultiValuePasteDialog(project, "1,2")
        try {
            assertEquals(
                "确定按钮必须跟插件语言（不受 IDE 语言影响）",
                MpSqlVisualizerBundle.message("dialog.ok"),
                dialog.okButtonTextForTest(),
            )
            assertEquals(
                "取消按钮必须跟插件语言（不受 IDE 语言影响）",
                MpSqlVisualizerBundle.message("dialog.preview.cancel"),
                dialog.cancelButtonTextForTest(),
            )
        } finally {
            Disposer.dispose(dialog.disposable)
        }
    }

    private companion object {
        /** 剪贴板哨兵：只要它出现在对话框里，就说明还在读剪贴板（D333-D1 红线）。 */
        const val SENTINEL_CLIP = "SENTINEL-CLIP"
    }
}
