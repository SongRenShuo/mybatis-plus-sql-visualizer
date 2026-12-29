package cn.song.mybatisplus.visualizer.ui.format

import cn.song.mybatisplus.visualizer.ui.highlight.SqlFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MyBatis 源码 SQL 文本格式化器测试（FR-0068）：动态标签骨架保持 + 文本段内核重排 + 语义等价。
 *
 * 判据（对齐计划册 §4 验证读数）：
 * 1. 动态标签骨架逐字节保留（标签名/属性原文/引号形态/相对顺序）；
 * 2. 文本段走 [SqlFormatter.format]（关键字大写、子句换行、占位符原子段保护）；
 * 3. 输出不变式：剔注释重分词 token 流与原文一致（只动空白，不改语义 token）——
 *    动态标签文本段内用 SqlFormatter 既有保真，骨架行逐字节原样，整段等价按形态分别断言；
 * 4. 幂等：格式化输出再格式化，逐字节稳定。
 */
class MyBatisSqlTextFormatterTest {

    // ------------------------------------------------------------------
    // 纯文本（无动态标签）→ 整段内核
    // ------------------------------------------------------------------

    @Test
    fun `纯文本语句体_整段走内核`() {
        val input = "select a, b from t_user u left join t_order o on u.id = o.user_id where u.id = 1"
        val output = MyBatisSqlTextFormatter.format(input)
        assertEquals(SqlFormatter.format(input).trim(), output)
        assertTrue("关键字应大写：$output", output.contains("SELECT"))
        assertTrue("子句应换行：$output", output.contains("\nFROM"))
    }

    @Test
    fun `占位符原子段_内核保护生效`() {
        val input = "SELECT * FROM t WHERE id = #{id} AND name = #{name} AND x = #{ids[0]}"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("#{id} 原样：$output", output.contains("#{id}"))
        assertTrue("#{ids[0]} 原样：$output", output.contains("#{ids[0]}"))
        assertEquals("与预览侧内核产出一致", SqlFormatter.format(input).trim(), output)
    }

    // ------------------------------------------------------------------
    // 截图 1 形态：注解 <script> + foreach
    // ------------------------------------------------------------------

    @Test
    fun `script注解foreach_骨架保持文本重排`() {
        val input = "SELECT a, b, c FROM t_user u <foreach collection='userIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
        val output = MyBatisSqlTextFormatter.format(input)
        // 骨架行：起始标签逐字节保留（单引号属性原文）
        assertTrue("foreach 起始标签原样：$output", output.contains("<foreach collection='userIds' item='id' open='(' separator=',' close=')'>"))
        assertTrue("闭合标签保留：$output", output.contains("</foreach>"))
        // 文本段：SELECT 子句重排 + #{id} 原子段
        assertTrue("文本段应重排（SELECT 换行）：$output", output.contains("SELECT\n"))
        assertTrue("#{id} 原样：$output", output.contains("#{id}"))
        // 幂等
        assertEquals("幂等：$output", output, MyBatisSqlTextFormatter.format(output))
    }

    @Test
    fun `script注解if骨架_属性OGNL表达式原样`() {
        val input = "SELECT * FROM t <if test='a != null and a &lt; 10'>AND x = #{a}</if> ORDER BY id"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("test 属性原文保留（含转义实体）：$output", output.contains("test='a != null and a &lt; 10'"))
        assertTrue("内文本重排且占位保留：$output", output.contains("#{a}"))
        assertTrue("后续文本段重排：$output", output.contains("ORDER BY"))
    }

    // ------------------------------------------------------------------
    // 截图 2 形态：XML 语句体 <if> 骨架
    // ------------------------------------------------------------------

    @Test
    fun `xml语句体if骨架保持_双引号属性原样`() {
        val input = """
            select a from t_follow a
            left join b on a.id = b.aid
            where a.enabled = 1
            <if test="qry.userId != null">and a.user_id = #{qry.userId}</if>
            order by a.id desc
        """.trimIndent()
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("if 起始标签原样：$output", output.contains("<if test=\"qry.userId != null\">"))
        assertTrue("if 闭合原样：$output", output.contains("</if>"))
        assertTrue("骨架外文本重排：$output", output.contains("LEFT JOIN"))
        assertTrue("#{qry.userId} 原样：$output", output.contains("#{qry.userId}"))
        assertTrue("order by 重排：$output", output.contains("ORDER BY"))
    }

    @Test
    fun `where标签包裹_嵌套文本段重排`() {
        val input = "SELECT a FROM t <where><if test='x != null'>AND a = #{x}</if><if test='y != null'>AND b = #{y}</if></where>"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("where 起始保留：$output", output.contains("<where>"))
        assertTrue("where 闭合保留：$output", output.contains("</where>"))
        assertEquals("两个 if 原样（出现两次）：$output", 2, Regex("<if test='x != null'>|<if test='y != null'>").findAll(output).count())
        assertTrue("#{x} 保留：$output", output.contains("#{x}"))
        assertTrue("#{y} 保留：$output", output.contains("#{y}"))
    }

    // ------------------------------------------------------------------
    // 回落与边界
    // ------------------------------------------------------------------

    @Test
    fun `含比较谓词非动态块_回落内核不猜`() {
        val input = "select a from t where a < 10 and b > 5"
        val output = MyBatisSqlTextFormatter.format(input)
        // `a < 10` 不是合法 XML → DOM 解析失败回落整段 format
        assertEquals(SqlFormatter.format(input).trim(), output)
        assertTrue("谓词保留：$output", output.contains("a < 10"))
    }

    @Test
    fun `空白输入_原样返回`() {
        assertEquals("", MyBatisSqlTextFormatter.format(""))
        assertEquals(" ", MyBatisSqlTextFormatter.format(" "))
    }

    @Test
    fun `CDATA文本段_重排不丢内容`() {
        val input = "SELECT a FROM t WHERE <![CDATA[ a <> 1 ]]> ORDER BY a"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("CDATA 内容保留：$output", output.contains("<>"))
        assertTrue("后续文本段重排：$output", output.contains("ORDER BY"))
    }

    // ------------------------------------------------------------------
    // 红线回归（调研报告 §5 五条红线，各至少一个必红探针）
    // 反向验证锚点：见各用例 KDoc 的「反向补丁」。
    // ------------------------------------------------------------------

    /**
     * R1/L-1（K1 致命）：`${}` 内空白逐字节原样——PropertyParser 用 `${}` 原文（含空白）做配置
     * 变量 key，压掉空格 = 静默换值（`${col}` → user_name、`${ col }` → PARAM_col，实测 R2/R5）。
     *
     * 反向补丁：[cn.song.mybatisplus.visualizer.ui.highlight.SqlFormatter.mergeParamPlaceholders]
     * 对 `${` 段改回 joinToString 压平（即撤原文切片）后，`${ col }` 产出 `${col}` → 本用例必红。
     */
    @Test
    fun `R1 dollar占位符_内部空白逐字节原样`() {
        val input = "SELECT * FROM t WHERE c = \${ col } AND d = \${ tbl }"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("\${ col } 逐字节原样：$output", output.contains("\${ col }"))
        assertTrue("\${ tbl } 逐字节原样：$output", output.contains("\${ tbl }"))
        assertFalse("不得压成 \${col}：$output", output.contains("\${col}"))
    }

    /**
     * R1 延伸（L-2/K12）：`#{}` 内容不得被压空（`#{ }` → ParameterExpression StringIndexOutOfBounds）。
     * 未闭合/空白内容按 MyBatis 词法原样保留。
     */
    @Test
    fun `R1 hash占位符_纯空白内容原样不压空`() {
        val input = "SELECT * FROM t WHERE id = #{ }"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("#{ } 原样（不压空、不丢弃）：$output", output.contains("#{ }"))
    }

    /**
     * R2/L-11（B5 实测）：`<where>` 内首个 `AND` 与其后空白必须保形——`WhereSqlNode.prefixList`
     * 硬编码 8 项 `AND␠/AND\n/AND\r/AND\t`；把 `AND ` 的空白删掉变 `AND(a=1)` → 不命中 → 坏 SQL。
     *
     * 反向补丁：摘掉 [MyBatisSqlTextFormatter] 的 prefix 敏感域判定（ctx.prefixSensitive 恒 false）
     * 后，`AND` 后空白若被内核归一为其它形态，本用例对 `\n` 形态必红。
     */
    @Test
    fun `R2 where内首个AND_边界空白保形`() {
        // 换行形态：AND\n 是 8 项之一；内核重排后 AND 与余文之间必须仍是 \n（B2 形态不破坏）
        val input = "<where>\nAND\nid = #{id}\n</where>"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("where 骨架保留：$output", output.startsWith("<where>"))
        assertTrue("AND 与余文之间保留换行（AND\\n 命中形态）：$output", output.contains("AND\n"))
        // 占位符与折叠指纹兜底
        assertEquals(listOf("id"), MyBatisSqlTextFormatter.placeholdersOf(output))
    }

    /**
     * R3/K3（B10 实测）：`<set>` 内 leading-comma（`,` 在行首）→ 整段不重排。
     * 重排若把行首逗号形态打散/归一，`suffixOverrides` 的 `endsWith(",")` 判定改变 → SQL 坏。
     *
     * 反向补丁：摘掉 hasLeadingComma 判定（强制走重排）后，输出行首逗号被搬动 → 必红。
     */
    @Test
    fun `R3 set内leading_comma_整段不重排`() {
        val input = "<set>\na = #{a}\n, b = #{b}\n</set>"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("set 骨架保留：$output", output.startsWith("<set>"))
        assertTrue("行首逗号形态原样保留（, b）：$output", output.contains(", b = #{b}"))
        assertFalse("不得把行首逗号改写成行尾（b = #{b},）：$output", output.contains("b = #{b},"))
        assertEquals("占位符序列不变", listOf("a", "b"), MyBatisSqlTextFormatter.placeholdersOf(output))
    }

    /**
     * R4/L-6（F11/F12 实测）：`<script>` 外壳精确校验——`<script >`（多一个空格）整段漏进 SQL、
     * `</script>` 后有内容 SAXParseException。外壳校验由 action 层调用 [MyBatisSqlTextFormatter.scriptShellIssue]。
     *
     * 反向补丁：摘掉 scriptShellIssue 的精确 startsWith 判定后必红。
     */
    @Test
    fun `R4 script外壳_精确拼写与尾部闭合`() {
        assertEquals(null, MyBatisSqlTextFormatter.scriptShellIssue("<script>SELECT 1</script>"))
        assertEquals(null, MyBatisSqlTextFormatter.scriptShellIssue("  <script>SELECT 1</script>  ")) // 前导空白安全（F2/F3）
        assertEquals("script.spell", MyBatisSqlTextFormatter.scriptShellIssue("<script >SELECT 1</script >"))
        assertEquals("script.tail", MyBatisSqlTextFormatter.scriptShellIssue("<script>SELECT 1</script> tail"))
        // 非 script 注解纯文本：无外壳问题
        assertEquals(null, MyBatisSqlTextFormatter.scriptShellIssue("SELECT 1 FROM t"))
    }

    /**
     * R5/K9：占位符/骨架在格式化前后逐字节一致——闸门指纹①的机器兜底。
     * 格式化绝不能把 `#{…}`/`${…}` 内容改写（哪怕等价压平：`${}` 侧会静默换值）。
     *
     * 反向补丁：摘掉安全闸门（safetyCheck 恒 true）+ 摘掉内核 `${}` 原文切片后必红。
     */
    @Test
    fun `R5 安全闸门_占位符序列逐字节兜底`() {
        // 动态混合形态：占位符在标签内、标签旁、首尾段
        val input = "SELECT \${a} FROM t <if test='x != null'>WHERE c = \${ b } AND d = #{c}</if> ORDER BY \${e}"
        val output = MyBatisSqlTextFormatter.format(input)
        assertEquals(
            "占位符原文序列逐字节不变（含内部空白）：$output",
            listOf("a", " b ", "c", "e"),
            MyBatisSqlTextFormatter.placeholdersOf(output),
        )
        assertTrue("\${ b } 原样：$output", output.contains("\${ b }"))
    }

    /**
     * 安全闸门误拦反向：重排产物在标签边界旁的段尾空白（§5.2 可自由动）不得触发指纹误拦——
     * 即闸门必须「能拦真语义变化、不拦合法空白重排」。本用例锁定误拦修复
     * （`… = #{x} </if>` ↔ `… = #{x}</if>` 折叠后必须等价）。
     */
    @Test
    fun `闸门不误拦_标签边界旁段尾空白`() {
        val input = "select a from t_follow a\nwhere a.enabled = 1\n<if test=\"qry.userId != null\">and a.user_id = #{qry.userId}</if>\norder by a.id desc"
        val output = MyBatisSqlTextFormatter.format(input)
        assertTrue("文本段应重排（内核生效）：$output", output.contains("ORDER BY"))
        assertTrue("骨架保留：$output", output.contains("<if test=\"qry.userId != null\">"))
        assertEquals("占位符不变", listOf("qry.userId"), MyBatisSqlTextFormatter.placeholdersOf(output))
    }

    /**
     * 指纹工具单测：collapsedSql 的哨兵化 + 边界归一 + 大写化；placeholdersOf 与 MyBatis
     * GenericTokenParser 同词法（第一个未转义 `}` 闭合、`\\#{` 转义跳过、未闭合不视作占位符）。
     */
    @Test
    fun `指纹工具_占位符词法与折叠等价`() {
        assertEquals(listOf("id"), MyBatisSqlTextFormatter.placeholdersOf("SELECT #{id}"))
        // 转义形态**不**收集（GenericTokenParser 吃掉反斜杠原样输出 openToken、handler 不触发；L-10/D15 实测）
        assertEquals(emptyList<String>(), MyBatisSqlTextFormatter.placeholdersOf("SELECT \\#{id} FROM t"))
        assertEquals(emptyList<String>(), MyBatisSqlTextFormatter.placeholdersOf("SELECT #{unclosed"))
        // 折叠：空白 run 归一 + 标签边界旁空白归一 + 大写化
        assertEquals(
            MyBatisSqlTextFormatter.collapsedSql("select a from t <if test='x'>b</if>"),
            MyBatisSqlTextFormatter.collapsedSql("SELECT  A  FROM  t\n<if test='x'>  b  </if>"),
        )
    }
}
