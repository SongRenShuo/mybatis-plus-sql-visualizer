package cn.song.mybatisplus.visualizer.psi

import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * T-PerfSweep36 券02：[WrapperLocator.wrapperTypeFromChainMethods] 变量级 memo 的定向测试。
 *
 * 守的缺陷：gutter 快趟（`WrapperAnchorDetector.anchorElement` 场景 B → `isWrapperVariable`
 * 规则 4）对命中名字前门（`*Wrapper`/`*Join`/`*Chain`）的变量，每个 daemon 趟都会重进
 * 链方法启发——ReferencesSearch + initializer 遍历从「预览一次」退化成「每趟重付」。
 * 修法 = 按 variable + psiModCount 的短期 memo（形态照 [WrapperLocator] 既有
 * `wrapperSuperChainCache`：弱键 + 锁 + 否定结果也缓存；帽 256 超限整包清空）。
 *
 * 判据用计算体执行次数（`chainMethodMemoComputeCountForTest`）：PSI 未变时重复询问不重算；
 * PSI 变更（修改计数递增）后重算——「失效后重算」的正反两个方向都钉住。
 */
class WrapperChainMethodMemoTest : BasePlatformTestCase() {

    /** 规则 4 语料：名字前门命中（`CustomJoinWrapper`）+ 父链接不到 MP/MPJ + 链含联表方法。 */
    private fun fixture(): Pair<com.intellij.psi.PsiFile, PsiLocalVariable> {
        val file = myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                void run() {
                    CustomJoinWrapper<Object> w = new CustomJoinWrapper<>();
                    w.leftJoin(Object.class, "a", "b").eq("x", 1);
                }
            }

            class CustomJoinWrapper<T> {
                CustomJoinWrapper<T> leftJoin(Class<?> c, String a, String b) { return this; }
                CustomJoinWrapper<T> eq(String column, Object value) { return this; }
            }
            """.trimIndent(),
        )
        val variable = PsiTreeUtil.findChildrenOfType(file, PsiLocalVariable::class.java)
            .first { it.name == "w" }
        return file to variable
    }

    /** memo 命中：同修改计数内重复询问（模拟 daemon 连续趟）只付一次计算体。 */
    fun testMemoHitWithinSameModificationCount() {
        val (_, variable) = fixture()
        WrapperLocator.resetChainMethodMemoForTest()
        val first = WrapperLocator.isWrapperVariable(variable)
        assertTrue("规则 4 语料应识别为 wrapper（夹具自检）", first)
        val afterFirst = WrapperLocator.chainMethodMemoComputeCountForTest
        assertEquals("首次询问必须真实计算（夹具自检）", 1, afterFirst)
        // 模拟同一 daemon 窗口内的重复趟：PSI 未变，再次走 isWrapperVariable
        repeat(3) {
            assertTrue(WrapperLocator.isWrapperVariable(variable))
        }
        assertEquals(
            "PSI 未变时重复询问必须命中 memo，不得重付 ReferencesSearch（计算体只跑 1 次）",
            1,
            WrapperLocator.chainMethodMemoComputeCountForTest,
        )
    }

    /** memo 失效：PSI 变更（修改计数递增）后重算，且新结果仍正确。 */
    fun testMemoInvalidatedAfterPsiChange() {
        val (file, variable) = fixture()
        WrapperLocator.resetChainMethodMemoForTest()
        assertTrue(WrapperLocator.isWrapperVariable(variable))
        assertEquals(1, WrapperLocator.chainMethodMemoComputeCountForTest)
        // 打字（文档变更）→ psiModCount 递增 → memo 判旧重算
        com.intellij.openapi.command.WriteCommandAction.writeCommandAction(project).run<Throwable> {
            file.viewProvider.document!!.insertString(0, "// touch\n")
            com.intellij.psi.PsiDocumentManager.getInstance(project).commitDocument(file.viewProvider.document!!)
        }
        assertTrue("PSI 变更后重算的结果必须仍然正确", WrapperLocator.isWrapperVariable(variable))
        assertEquals(
            "PSI 变更后 memo 必须失效重算（计算体共 2 次）",
            2,
            WrapperLocator.chainMethodMemoComputeCountForTest,
        )
    }

    /** 失效后 memo 再命中：重算一次之后回到「不重算」稳态。 */
    fun testMemoReHitAfterInvalidationRecompute() {
        val (file, variable) = fixture()
        WrapperLocator.resetChainMethodMemoForTest()
        assertTrue(WrapperLocator.isWrapperVariable(variable))
        com.intellij.openapi.command.WriteCommandAction.writeCommandAction(project).run<Throwable> {
            file.viewProvider.document!!.insertString(0, "// touch\n")
            com.intellij.psi.PsiDocumentManager.getInstance(project).commitDocument(file.viewProvider.document!!)
        }
        assertTrue(WrapperLocator.isWrapperVariable(variable))
        assertEquals(2, WrapperLocator.chainMethodMemoComputeCountForTest)
        assertTrue(WrapperLocator.isWrapperVariable(variable))
        assertEquals(
            "失效重算后同计数内再次询问应重新命中 memo（计算体停在 2 次）",
            2,
            WrapperLocator.chainMethodMemoComputeCountForTest,
        )
    }
}
