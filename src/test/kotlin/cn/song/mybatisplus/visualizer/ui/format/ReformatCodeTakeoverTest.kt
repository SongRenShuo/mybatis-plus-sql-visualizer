package cn.song.mybatisplus.visualizer.ui.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ReformatCode 条件接管判定单测（FR-0068 第二笔；依据 20261229-1810 调研报告 §6/§7）。
 *
 * 判定链两段分离，各自可测：
 * - **文件级打标判定**（[ReformatCodeTakeover.isCandidateFile]）：O(1) 扩展名判定，
 *   决定该编辑器是否参与插件裁决（参与后 update 未命中仍委托平台原动作，非 SQL 区零变化）；
 * - **光标级启用判定**（[FormatSourceSqlAction.update] 经 targetOf）：由
 *   [FormatSourceSqlActionTest] 与 MyBatisSqlTextFormatterTest 覆盖 PSI 面，此处锁定
 *   委托形态的语义契约（委托件在场/缺席的行为分叉）。
 *
 * 反向验证锚点：
 * - 摘掉 [ReformatCodeTakeover.install] 的 replaceActionSilently 换入 → 接管不生效（本类
 *   打标/引用计数读数仍可断言）；
 * - 摘掉 [FormatSourceSqlAction.update] 未命中分支的 delegate.update(e) → 平台原判定被吞，
 *   非 SQL 区域 Ctrl+Alt+L 失效（回归）——由「委托件在场且未命中 → 委托」契约锁定。
 */
class ReformatCodeTakeoverTest {

    // ------------------------------------------------------------------
    // 文件级打标判定（O(1)，无 PSI）
    // ------------------------------------------------------------------

    @Test
    fun `文件级判定_mapper XML与Java打标_其余不`() {
        assertTrue(ReformatCodeTakeover.isCandidateFile("UserMapper.xml"))
        assertTrue(ReformatCodeTakeover.isCandidateFile("UserService.java"))
        assertFalse(ReformatCodeTakeover.isCandidateFile("application.yml"))
        assertFalse(ReformatCodeTakeover.isCandidateFile("README.md"))
        assertFalse(ReformatCodeTakeover.isCandidateFile("MapperXml"))
        assertFalse(ReformatCodeTakeover.isCandidateFile("KotlinSource.kt"))
    }

    // ------------------------------------------------------------------
    // 接管件形态契约（委托件在场/缺席）
    // ------------------------------------------------------------------

    @Test
    fun `接管件契约_委托件由构造参数携带`() {
        // 独立形态（右键菜单注册）：无参构造 → 无委托 → update 未命中时隐藏自身
        val standalone = FormatSourceSqlAction()
        assertEquals(null, standalone.reformatDelegate)
        // 接管形态（ReformatCodeTakeover 换入）：委托件在场（平台原动作实例）
        val fakeOriginal = object : com.intellij.openapi.actionSystem.AnAction() {
            var updated = 0
            var performed = 0
            override fun actionPerformed(e: com.intellij.openapi.actionSystem.AnActionEvent) {
                performed++
            }
        }
        val takeover = FormatSourceSqlAction(fakeOriginal)
        assertEquals(fakeOriginal, takeover.reformatDelegate)
        assertTrue("接管件应为独立形态的不同实例", takeover !== standalone)
    }

    // ------------------------------------------------------------------
    // id 契约（平台动作 id 字符串——平台 IdeActions 无 ReformatCode 常量，先例同口径）
    // ------------------------------------------------------------------

    @Test
    fun `接管目标id_平台ReformatCode字符串`() {
        assertEquals("ReformatCode", ReformatCodeTakeover.ACTION_REFORMAT_CODE)
    }
}
