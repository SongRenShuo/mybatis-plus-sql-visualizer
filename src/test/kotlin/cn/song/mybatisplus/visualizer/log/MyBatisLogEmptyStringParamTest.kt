package cn.song.mybatisplus.visualizer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BB-0005：MyBatis 日志还原遇到空字符串 `(String)` 会合并后一个参数。
 *
 * 报告断言：
 * 1. `Parameters: (String), 7(Integer)`（首参为空串、次参整数 7）被解析成 **1 个**参数
 *    （值 `(String), 7`、类型 `Integer`），而非 2 个；
 * 2. 单独一个空串 `Parameters: (String)` 被解析成值文本 `(String)`（类型 null），而非空串；
 * 3. 根因在 `PARAM_REGEX` 的值分组 `(.+?)`（要求至少 1 个字符），改成 `(.*?)` 后修复。
 *
 * 本文件只做「复现 + 断言」，不改 src/main。真实 MyBatis 日志形态依据
 * `PreparedStatementLogger`：`参数.toString() + "(" + 类型别名 + ")"`，String 不加引号，
 * 空串因此打印为裸 `(String)`。
 */
class MyBatisLogEmptyStringParamTest {

    // ---------- 工具 ----------

    private fun p(value: String?, type: String?) = LogSqlParam(value, type)

    private fun assertParams(expected: List<LogSqlParam>, actual: List<LogSqlParam>, hint: String) {
        assertEquals("$hint：参数个数", expected.size, actual.size)
        expected.forEachIndexed { i, e ->
            assertEquals("$hint：第 ${i + 1} 个参数的值", e.value, actual[i].value)
            assertEquals("$hint：第 ${i + 1} 个参数的类型", e.type, actual[i].type)
        }
    }

    private fun parseAndRestore(sql: String, paramLine: String): LogSqlEntry {
        val parser = MyBatisLogParser()
        parser.feed("==>  Preparing: $sql")
        parser.feed("==> Parameters: $paramLine")
        parser.closePending()
        val entries = parser.takeEntries()
        assertEquals("应产出 1 条条目", 1, entries.size)
        return entries[0]
    }

    // ---------- 1. 核心场景：空串 + 整数（报告主诉） ----------

    @Test
    fun `空串后接整数应解析成两个参数`() {
        val actual = MyBatisLogParserKt.parseParams("(String), 7(Integer)")
        assertParams(
            listOf(p("", "String"), p("7", "Integer")),
            actual,
            "`(String), 7(Integer)`",
        )
    }

    @Test
    fun `空串后接整数_还原后 SQL 两个占位符都有值`() {
        val entry = parseAndRestore(
            "select * from t where name = ? and age = ?",
            "(String), 7(Integer)",
        )
        assertEquals("select * from t where name = '' and age = 7", entry.restoredSql)
    }

    // ---------- 2. 单独空串 ----------

    @Test
    fun `单独空串应解析成空值而非类型名文本`() {
        val actual = MyBatisLogParserKt.parseParams("(String)")
        assertParams(listOf(p("", "String")), actual, "`(String)`")
    }

    @Test
    fun `单独空串_还原后应为空字符串字面量`() {
        val entry = parseAndRestore("select * from t where name = ?", "(String)")
        assertEquals("select * from t where name = ''", entry.restoredSql)
    }

    // ---------- 3. 空串 + null + 数字混合 ----------

    @Test
    fun `空串_null_数字混合`() {
        assertParams(
            listOf(p("", "String"), p(null, null), p("9", "Long")),
            MyBatisLogParserKt.parseParams("(String), null, 9(Long)"),
            "`(String), null, 9(Long)`",
        )
        assertParams(
            listOf(p(null, null), p("", "String"), p("7", "Integer")),
            MyBatisLogParserKt.parseParams("null, (String), 7(Integer)"),
            "`null, (String), 7(Integer)`",
        )
        assertParams(
            listOf(p("", "String"), p("", "String"), p("7", "Integer")),
            MyBatisLogParserKt.parseParams("(String), (String), 7(Integer)"),
            "`(String), (String), 7(Integer)`",
        )
        assertParams(
            listOf(p("7", "Integer"), p("", "String"), p(null, null)),
            MyBatisLogParserKt.parseParams("7(Integer), (String), null"),
            "`7(Integer), (String), null`",
        )
    }

    @Test
    fun `空串_null_数字混合_还原后占位符全有值`() {
        val entry = parseAndRestore(
            "select * from t where a = ? and b = ? and c = ?",
            "(String), null, 9(Long)",
        )
        assertEquals("select * from t where a = '' and b = NULL and c = 9", entry.restoredSql)
    }

    // ---------- 4. 值文本自带逗号/括号、字符串 null、单引号 ----------

    @Test
    fun `值内含逗号与括号`() {
        assertParams(
            listOf(p("a, b(x)", "String"), p("7", "Integer")),
            MyBatisLogParserKt.parseParams("a, b(x)(String), 7(Integer)"),
            "`a, b(x)(String), 7(Integer)`",
        )
    }

    @Test
    fun `字符串 null 与 null 字面量不可混淆`() {
        assertParams(
            listOf(p("null", "String"), p("7", "Integer")),
            MyBatisLogParserKt.parseParams("null(String), 7(Integer)"),
            "`null(String), 7(Integer)`",
        )
        assertParams(
            listOf(p(null, null), p("7", "Integer")),
            MyBatisLogParserKt.parseParams("null, 7(Integer)"),
            "`null, 7(Integer)`",
        )
    }

    @Test
    fun `值内含单引号`() {
        val entry = parseAndRestore("select * from t where s = ?", "it's ok(String)")
        assertEquals("select * from t where s = 'it''s ok'", entry.restoredSql)
    }

    @Test
    fun `空串与值内含逗号括号同时出现`() {
        assertParams(
            listOf(p("", "String"), p("a, b(x)", "String")),
            MyBatisLogParserKt.parseParams("(String), a, b(x)(String)"),
            "`(String), a, b(x)(String)`",
        )
    }

    // ---------- 5. 回归：无空串的普通参数行 ----------

    @Test
    fun `回归_普通两参数仍正确`() {
        assertParams(
            listOf(p("7", "Integer"), p("x", "String")),
            MyBatisLogParserKt.parseParams("7(Integer), x(String)"),
            "`7(Integer), x(String)`",
        )
        assertParams(
            listOf(p("42", "java.lang.Long")),
            MyBatisLogParserKt.parseParams("42(java.lang.Long)"),
            "`42(java.lang.Long)`",
        )
        assertParams(
            listOf(p(null, null)),
            MyBatisLogParserKt.parseParams("null"),
            "`null`",
        )
        assertParams(
            listOf(p("1", "Long"), p("abc", "String"), p(null, null), p("2.5", "BigDecimal")),
            MyBatisLogParserKt.parseParams("1(Long), abc(String), null, 2.5(BigDecimal)"),
            "`1(Long), abc(String), null, 2.5(BigDecimal)`",
        )
    }

    // ---------- 6. 报告的组合扫（8 种取值、长度 1~4、含空串的 1880 组） ----------

    /**
     * 取值表（MyBatis 打印形态 → 期望 (value, type)）：空串/null/7/9L/x/a, b(x)/字符串 "null"/it's ok。
     * 期望值文本 = `toString()` 原样，期望类型 = 包装类型简单名。
     */
    private val corpus: List<Pair<String, LogSqlParam>> = listOf(
        "(String)" to p("", "String"),
        "null" to p(null, null),
        "7(Integer)" to p("7", "Integer"),
        "9(Long)" to p("9", "Long"),
        "x(String)" to p("x", "String"),
        "a, b(x)(String)" to p("a, b(x)", "String"),
        "null(String)" to p("null", "String"),
        "it's ok(String)" to p("it's ok", "String"),
    )

    private fun combos(len: Int): List<List<Int>> {
        var acc: List<List<Int>> = listOf(emptyList())
        repeat(len) {
            acc = acc.flatMap { prefix -> corpus.indices.map { prefix + it } }
        }
        return acc
    }

    @Test
    fun `组合扫_含空串的 1 到 4 元组合全部逐值逐类型匹配`() {
        val emptyIdx = 0 // corpus[0] 即空串
        var total = 0
        var matched = 0
        val failures = mutableListOf<String>()
        for (len in 1..4) {
            for (combo in combos(len)) {
                if (emptyIdx !in combo) continue
                total++
                val text = combo.joinToString(", ") { corpus[it].first }
                val expected = combo.map { corpus[it].second }
                val actual = MyBatisLogParserKt.parseParams(text)
                val ok = actual.size == expected.size &&
                    expected.indices.all { i ->
                        actual[i].value == expected[i].value && actual[i].type == expected[i].type
                    }
                if (ok) {
                    matched++
                } else if (failures.size < 8) {
                    failures += "输入=`$text` 期望=$expected 实际=$actual"
                }
            }
        }
        assertTrue(
            "含空串组合共 $total 组，完全匹配 $matched 组，不匹配 ${total - matched} 组；" +
                "前几例：\n" + failures.joinToString("\n"),
            failures.isEmpty() && matched == total,
        )
    }
}
