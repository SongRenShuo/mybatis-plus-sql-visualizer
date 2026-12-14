package cn.song.mybatisplus.visualizer.sql

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FR-0052 / D332：集合类型参数值的多值输入解析守卫（纯逻辑，零 PSI / 零 IDE 依赖）。
 *
 * 覆盖面 = 计划册 §7.2 的 18 条「输入 → 值序」矩阵（逐条钉住），外加：
 *  - D332-D3 的 JSON 数组整段（含「无法表示就整段放弃」的回退语义）；
 *  - [MultiValueInput.normalize] 的 ≥2 项闸门与**幂等/往返安全**（粘贴是幂等操作，不能引入新语义）；
 *  - [RuntimeSlotValues.splitList] 委派后的回归面（上限判定仍留在调用方）。
 *
 * 反向验证读数（`parse` 换回 `split(",")` / 去掉首字符引号态 / 去掉外壳剥离 / 恒改写）见计划实施记录，
 * 各组「恰红哪几条」在本类里逐条对得上——本类就是那四组反向探针的靶子。
 */
class MultiValueInputGuardTest {

    // ---- §7.2 输入 → 值序矩阵（#1-#18）-------------------------------

    @Test
    fun `矩阵1_逗号裸值`() {
        assertParses(listOf("a", "b", "c"), "a,b,c")
    }

    @Test
    fun `矩阵2_换行分隔`() {
        // DBX/表格工具复制一列的最常见形态
        assertParses(listOf("a", "b", "c"), "a\nb\nc")
        assertParses(listOf("a", "b", "c"), "a\r\nb\rc")
    }

    @Test
    fun `矩阵3_双引号`() {
        // JSON 入参 / Java 代码里拷出来的
        assertParses(listOf("a", "b"), "\"a\",\"b\"")
    }

    @Test
    fun `矩阵4_单引号`() {
        // 别处写好的 in 条件
        assertParses(listOf("a", "b"), "'a', 'b'")
    }

    @Test
    fun `矩阵5_中文逗号`() {
        assertParses(listOf("a", "b"), "a，b")
    }

    @Test
    fun `矩阵6_引号内的分隔符不拆`() {
        assertParses(listOf("a,b", "c"), "'a,b',c")
        assertParses(listOf("a\nb", "c"), "'a\nb',c")
    }

    @Test
    fun `矩阵7_引号内双写还原一层`() {
        assertParses(listOf("say \"hi\"", "x"), "\"say \"\"hi\"\"\",x")
        assertParses(listOf("O'Reilly", "Bob"), "('O''Reilly', 'Bob')")
    }

    @Test
    fun `矩阵8_空串字面量保留不丢项`() {
        // `''` 是「一个空字符串」而不是「没有值」——丢了它 IN 列表就少一项
        assertParses(listOf(""), "''")
        assertParses(listOf("", "a"), "'','a'")
    }

    @Test
    fun `矩阵9_未闭合引号原样保留并给一条提示`() {
        assertParses(listOf("'abc"), "'abc")
        assertEquals(listOf("有未闭合的引号，已按原文保留"), MultiValueInput.warnings("'abc"))
    }

    @Test
    fun `矩阵10_空行丢弃`() {
        assertParses(listOf("a", "b"), "a\n\nb")
        assertParses(listOf("a", "b"), " a ，b ,, \n")
    }

    @Test
    fun `矩阵11_超上限截断并给一条提示`() {
        val many = (1..RuntimeSlotValues.MAX_LOOP_ITEMS + 1).joinToString(",")
        val items = MultiValueInput.parse(many)
        assertEquals(RuntimeSlotValues.MAX_LOOP_ITEMS, items.size)
        assertEquals("1", items.first())
        assertEquals("${RuntimeSlotValues.MAX_LOOP_ITEMS}", items.last())
        val notes = MultiValueInput.warnings(many)
        assertEquals(1, notes.size)
        assertTrue("超限提示要报出真实项数: $notes", notes[0].contains("过多") && notes[0].contains("201"))
    }

    @Test
    fun `矩阵12_规范化幂等`() {
        assertEquals("a,b", MultiValueInput.normalize("a,b"))
        assertEquals("a,b", MultiValueInput.normalize(MultiValueInput.normalize("a,b")))
    }

    @Test
    fun `矩阵13_整段IN外壳剥离`() {
        assertParses(listOf("a", "b"), "IN ('a','b')")
        assertParses(listOf("a", "b"), "in (\"a\", \"b\")")
        assertParses(listOf("a", "b"), "  IN('a','b')  ")
    }

    @Test
    fun `矩阵14_NOT_IN与多层括号外壳剥离`() {
        assertParses(listOf("a"), "NOT IN (('a'))")
        assertParses(listOf("a", "b"), "not in (('a','b'))")
        // 首尾是括号但不止一层（`(a),(b)`）：不能当外壳剥掉，否则值会跨项粘连
        assertParses(listOf("(a)", "(b)"), "(a),(b)")
    }

    @Test
    fun `矩阵15_词中撇号不进引号态`() {
        // dbx sqlInListPaste.ts:106 口径：只有 token 首字符进引号态——`it's` 不该把后文全吞掉，
        // 更不该被误判成「未闭合引号」
        assertParses(listOf("it's", "ok"), "it's,ok")
        assertEquals(emptyList<String>(), MultiValueInput.warnings("it's,ok"))
    }

    @Test
    fun `矩阵16_双引号内反斜杠跳过一字符`() {
        // JSON 粘过来的 `"a\"b"` 必须能活（dbx sqlParameters.ts:353 口径）
        assertParses(listOf("a\"b", "c"), "\"a\\\"b\",c")
    }

    @Test
    fun `矩阵17_单引号内不认反斜杠`() {
        // SQL 标准靠双写，`\` 是 MySQL 族方言特例（属渲染层职责，见计划 §九）——这里按原文保留
        assertParses(listOf("a\\'b"), "'a\\'b'")
    }

    @Test
    fun `矩阵18_单值规范化原样不改写`() {
        // dbx sqlInListPaste.ts:38 的 not-list 语义：单值不转，绝不静默改写
        assertEquals("O'Reilly", MultiValueInput.normalize("O'Reilly"))
        assertEquals("a", MultiValueInput.normalize("a"))
        assertEquals("'a'", MultiValueInput.normalize("'a'"))
        assertEquals("", MultiValueInput.normalize(""))
    }

    // ---- D332-D3：JSON 数组整段 --------------------------------------

    @Test
    fun `JSON数组_字符串与标量元素`() {
        assertParses(listOf("a", "b"), "[\"a\",\"b\"]")
        assertParses(listOf("a", "b"), " [ \"a\" , \"b\" ] ")
        assertParses(listOf("1", "2", "true"), "[1,2,true]")
        // 裸 null 按文本保留：不猜 SQL NULL（NULL 是渲染层 ValueType.NULL 的职责）
        assertParses(listOf("a", "null"), "[\"a\",null]")
    }

    @Test
    fun `JSON数组_无法表示的元素整段回退并留痕`() {
        val nested = "[{\"id\":1}]"
        assertEquals(1, MultiValueInput.parse(nested).size)
        assertTrue(
            "回退必须留痕（不静默）: ${MultiValueInput.warnings(nested)}",
            MultiValueInput.warnings(nested).any { it.contains("JSON") },
        )
        assertTrue(
            "未闭合的 JSON 串也回退并留痕",
            MultiValueInput.warnings("[\"a]").any { it.contains("JSON") },
        )
    }

    // ---- 规范化：闸门 + 往返安全 -------------------------------------

    @Test
    fun `规范化_多行与引号形态都收敛成单行逗号形态`() {
        assertEquals("a,b,c", MultiValueInput.normalize("a\nb\nc"))
        assertEquals("a,b", MultiValueInput.normalize("\"a\",\"b\""))
        assertEquals("a,b", MultiValueInput.normalize("'a', 'b'"))
        assertEquals("a,b", MultiValueInput.normalize("IN ('a','b')"))
    }

    @Test
    fun `规范化_项内含分隔符时补引号保证往返安全`() {
        // 直接 join 会变成三项：`'a,b',c` → `a,b,c` → 再解析多出一个值
        val normalized = MultiValueInput.normalize("'a,b',c")
        assertEquals("'a,b',c", normalized)
        assertEquals(listOf("a,b", "c"), MultiValueInput.parse(normalized))
        // 首尾空白、空串同样要能往返
        assertEquals(listOf(" a ", ""), MultiValueInput.parse(MultiValueInput.normalize("\" a \",''")))
    }

    // ---- 委派后的 splitList 回归面 ------------------------------------

    @Test
    fun `splitList_委派后口径一致且上限判定留给调用方`() {
        assertEquals(listOf("a", "b"), RuntimeSlotValues.splitList("'a',\"b\""))
        assertEquals(listOf("a", "b"), RuntimeSlotValues.splitList("IN ('a','b')"))
        // 不截断：下游 `> MAX_LOOP_ITEMS` 的「值过多」拒绝分支必须仍然可达
        val many = (1..RuntimeSlotValues.MAX_LOOP_ITEMS + 1).joinToString(",")
        assertEquals(RuntimeSlotValues.MAX_LOOP_ITEMS + 1, RuntimeSlotValues.splitList(many).size)
    }

    // ---- 空输入 ------------------------------------------------------

    @Test
    fun `空输入不产生任何项`() {
        assertEquals(emptyList<String>(), MultiValueInput.parse(""))
        assertEquals(emptyList<String>(), MultiValueInput.parse("  ,\n "))
        assertEquals(emptyList<String>(), MultiValueInput.parse("()"))
        assertEquals(emptyList<String>(), MultiValueInput.warnings(""))
    }

    // ---- 断言助手 ----------------------------------------------------

    private fun assertParses(expected: List<String>, input: String) {
        assertEquals("输入 [${show(input)}]", expected, MultiValueInput.parse(input))
    }

    /** 读数里换行/回车要看得见（断言消息与报告同口径）。 */
    private fun show(text: String): String = text.replace("\r", "\\r").replace("\n", "\\n")
}
