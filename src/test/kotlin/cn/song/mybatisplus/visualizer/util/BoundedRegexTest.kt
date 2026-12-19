package cn.song.mybatisplus.visualizer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BoundedRegex 单元测试（T-SAF-25，dynamic-tablename-rule.regex-unbounded）：
 * 给 java.util.regex 求值加字符读预算，防导入/低信任来源的正则模式灾难性回溯（ReDoS）。
 *
 * 纯 JVM，无需 IDE 平台。
 */
class BoundedRegexTest {

    // ------------------------------------------------------------------
    // find / matches 的普通路径（预算内）
    // ------------------------------------------------------------------

    @Test
    fun `find 命中返回匹配结果`() {
        val m = BoundedRegex.find(Regex("user_(\\d+)"), "user_2024")
        assertNotNull("预算内应命中", m)
        assertEquals("2024", m!!.groupValues[1])
    }

    @Test
    fun `find 无匹配返回 null`() {
        assertNull("无匹配返回 null", BoundedRegex.find(Regex("user"), "product"))
    }

    @Test
    fun `matches 普通路径`() {
        assertTrue("完整匹配返回 true", BoundedRegex.matches(Regex("[a-z]+"), "abcdef"))
        assertFalse("不匹配返回 false", BoundedRegex.matches(Regex("[a-z]+"), "abc123"))
    }

    // ------------------------------------------------------------------
    // 预算强制：显式小预算下，即便本应命中也视为无匹配（不放大为异常）
    // ------------------------------------------------------------------

    @Test
    fun `find 超预算返回 null 而不抛异常`() {
        // 输入 10 字符，故意把预算压到 3 次读——必然超预算
        val m = BoundedRegex.find(Regex("abcdefghij"), "abcdefghij", maxCharReads = 3)
        assertNull("超预算应视为无匹配（fail-safe）", m)
    }

    @Test
    fun `matches 超预算返回 false 而不抛异常`() {
        val result = BoundedRegex.matches(Regex("abcdefghij"), "abcdefghij", maxCharReads = 3)
        assertFalse("超预算应视为不匹配（fail-safe）", result)
    }

    // ------------------------------------------------------------------
    // 病态回溯（ReDoS）：现实长度输入上有界快速返回
    // ------------------------------------------------------------------

    /**
     * `(a+)+b` 对 48 个 'a' 的非匹配输入，在无预算 java.util.regex 下是灾难性回溯
     * （约 2^48 引擎步，永远等不到结果）。有界求值应快速返回 null 而非挂死。
     */
    @Test
    fun `病态回溯模式有界返回_T-SAF-25`() {
        val adversarial = "a".repeat(48)
        val start = System.nanoTime()
        val result = BoundedRegex.find(Regex("(a+)+b"), adversarial)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertNull("超预算应视为无匹配", result)
        assertTrue("病态回溯应在有界时间内返回（实际 ${elapsedMs}ms）", elapsedMs < 5_000)
    }

    /** matches 路径同构的 ReDoS 防护。 */
    @Test
    fun `病态回溯模式 matches 有界返回_T-SAF-25`() {
        val adversarial = "a".repeat(48)
        val start = System.nanoTime()
        val result = BoundedRegex.matches(Regex("(a+)+b"), adversarial)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertFalse("超预算应视为不匹配", result)
        assertTrue("病态回溯应在有界时间内返回（实际 ${elapsedMs}ms）", elapsedMs < 5_000)
    }

    // ------------------------------------------------------------------
    // 默认预算不误伤普通长输入
    // ------------------------------------------------------------------

    @Test
    fun `正常规则在默认预算内照常命中`() {
        val input = "t_" + "a".repeat(1000)
        val m = BoundedRegex.find(Regex("t_(a+)"), input)
        assertNotNull("正常长输入应命中", m)
        assertEquals(1000, m!!.groupValues[1].length)
    }
}
