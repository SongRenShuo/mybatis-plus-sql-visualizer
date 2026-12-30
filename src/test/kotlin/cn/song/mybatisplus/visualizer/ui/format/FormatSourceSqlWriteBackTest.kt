package cn.song.mybatisplus.visualizer.ui.format

import cn.song.mybatisplus.visualizer.ui.AnnotationSqlPreviewService
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.psi.PsiElement
import com.intellij.testFramework.MapDataContext
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * FormatSourceSqlAction 写回路径的平台面测试（FR-0068）：真实 PSI + Document。
 *
 * 与 [FormatSourceSqlActionTest]（纯逻辑面）的分工：本类跑**光标判定 → 写回 → 文档文本**
 * 全链，钉住两条真机验收才会暴露的判据：
 * 1. 注解串接：写回后 Java 语法仍合法、SQL 已重排、段形态保持（首段承载全文，其余段置空串）；
 * 2. XML 语句体：**只替换语句体**，`<select id="…">` 起止标签与属性逐字节不动（骨架保持红线
 *    在 action 层的落点——`tag.children` 含 XmlAttribute/XmlToken，范围取错会删掉起始标签）。
 */
class FormatSourceSqlWriteBackTest : BasePlatformTestCase() {

    /**
     * 编辑器上下文事件：**只放 PROJECT / PSI_FILE / EDITOR（+ caret offset）**，刻意不放
     * `CommonDataKeys.PSI_ELEMENT`——右键菜单与 ReformatCode（快捷键 / Find Action）两条真链路
     * 的 data context 都没有这个键（243 真机实测：放了它测试全绿、真机动作永远置灰）。
     * 本类的存在意义就是钉住这条真机形态。
     */
    private fun eventAt(offset: Int): AnActionEvent {
        myFixture.editor.caretModel.moveToOffset(offset)
        val dc = MapDataContext()
        dc.put(CommonDataKeys.PROJECT.name, project)
        dc.put(CommonDataKeys.PSI_FILE.name, myFixture.file)
        dc.put(CommonDataKeys.EDITOR.name, myFixture.editor)
        return AnActionEvent(null, dc, ActionPlaces.EDITOR_POPUP, Presentation(), ActionManager.getInstance(), 0)
    }

    /** 反向锁定：无 EDITOR 时（项目视图等）回落到 PSI_ELEMENT。 */
    private fun eventWithElementOnly(offset: Int): AnActionEvent {
        val element: PsiElement = requireNotNull(myFixture.file.findElementAt(offset)) { "offset $offset 处无 PSI 元素" }
        val dc = MapDataContext()
        dc.put(CommonDataKeys.PROJECT.name, project)
        dc.put(CommonDataKeys.PSI_FILE.name, myFixture.file)
        dc.put(CommonDataKeys.PSI_ELEMENT.name, element)
        return AnActionEvent(null, dc, ActionPlaces.EDITOR_POPUP, Presentation(), ActionManager.getInstance(), 0)
    }

    // ------------------------------------------------------------------
    // 注解侧
    // ------------------------------------------------------------------

    fun test注解单字面量_光标在注解内_可用且重排写回() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a, b from t_user where id = #{id}")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("select a, b")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertTrue("光标在注解内应可用", e.presentation.isEnabledAndVisible)

        action.actionPerformed(e)
        val text = myFixture.file.text
        assertTrue("注解仍合法（保留 @Select 与括号）：$text", text.contains("@Select(\""))
        assertTrue("关键字应大写重排：$text", text.contains("SELECT"))
        assertTrue("占位符原样：$text", text.contains("#{id}"))
    }

    fun test注解串接多段_首段承载全文其余段删除_语法仍合法() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a, b, c " + "from t_user u " + "where u.id = #{id}")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("select a, b, c")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertTrue("光标在注解串接内应可用", e.presentation.isEnabledAndVisible)

        action.actionPerformed(e)
        val text = myFixture.file.text
        assertTrue("SELECT 重排：$text", text.contains("SELECT"))
        assertFalse("不得留下空串段（`+ \"\"`）：$text", text.contains("\"\" + \"\""))
        assertFalse("不得把多段合成一段（跨段边界不猜）：$text", text.contains("c from t_user"))
        // Java 语法仍合法：PSI 无错误元素
        val errors = com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(
            myFixture.file,
            com.intellij.psi.PsiErrorElement::class.java,
        )
        assertTrue("写回后不应有 PSI 语法错误：${errors.map { it.errorDescription }}", errors.isEmpty())
    }

    /** 写回后的**段取值**（按 PSI 文档序，空串段也在列——空段清理用它来验）。 */
    private fun literalSegments(): List<String> {
        val annotation = com.intellij.psi.util.PsiTreeUtil
            .collectElementsOfType(myFixture.file, com.intellij.psi.PsiAnnotation::class.java)
            .first { AnnotationSqlPreviewService.isSqlAnnotation(it) }
        val value = requireNotNull(annotation.findAttributeValue(null))
        return com.intellij.psi.util.PsiTreeUtil
            .collectElementsOfType(value, com.intellij.psi.PsiLiteralExpression::class.java)
            .map { (it.value as? String).orEmpty() }
    }

    private fun assertNoSyntaxErrors() {
        val errors = com.intellij.psi.util.PsiTreeUtil
            .collectElementsOfType(myFixture.file, com.intellij.psi.PsiErrorElement::class.java)
        assertTrue("写回后不应有 PSI 语法错误：${errors.map { it.errorDescription }}", errors.isEmpty())
    }

    // ------------------------------------------------------------------
    // 字面量形态（FR-0068 缺陷修复 2026-12-30：JDK 1.8 项目不得产出 text block）
    // ------------------------------------------------------------------

    /**
     * 用户报障主症状：JDK 1.8 项目里普通字符串字面量被写成 `"""…"""`（模板字符串要 15+）→ 编译不过。
     * 写回形态必须跟随原首段：原普通字符串 → 普通字符串，多行用 `"…\n" +` 串接（JDK 8 合法）。
     */
    fun test注解普通字符串_多行重排写回仍为普通字符串_不产出文本块() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a, b from t_user where id = #{id}")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val expected = MyBatisSqlTextFormatter.format("select a, b from t_user where id = #{id}")
        assertTrue("前提：格式化产物是多行的", expected.contains("\n"))

        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("select a, b")))

        val text = myFixture.file.text
        assertFalse("JDK 8 项目：不得产出 text block 定界符：$text", text.contains("\"\"\""))
        assertTrue("多行用 `\"…\\n\" +` 串接写回：$text", text.contains("\" +\n"))
        assertEquals("取值与内核产物逐字节一致", expected, literalValues().first())
        assertNoSyntaxErrors()
    }

    /** 反向锁定：原首段是 text block 的，写回仍走 text block（形态跟随原字面量，不许一刀切）。 */
    fun test注解文本块源_写回维持文本块形态() {
        myFixture.configureByText(
            "UserMapper.java",
            "public interface UserMapper {\n" +
                "    @Select(\"\"\"\n" +
                "        select a, b from t_user where id = #{id}\n" +
                "        \"\"\")\n" +
                "    Object find(Long id);\n" +
                "}\n",
        )
        val expected = MyBatisSqlTextFormatter.format("select a, b from t_user where id = #{id}")

        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("select a, b")))

        val text = myFixture.file.text
        assertTrue("原 text block → 仍写 text block：$text", text.contains("\"\"\""))
        assertEquals("取值与内核产物逐字节一致", expected, literalValues().first())
        assertNoSyntaxErrors()
    }

    // ------------------------------------------------------------------
    // 空串段清理（FR-0068 缺陷修复 2026-12-30 第二症状）
    // ------------------------------------------------------------------

    /**
     * 用户报障第二症状：写回产物尾部留下 `+ "" + "" + ""`（旧版把其余段置空串）。
     * 现在其余段连同连接符一并删除——不得新增空段，取值仍逐字节一致。
     */
    fun test注解串接含空串段_写回后空段被清掉() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a, b " + "from t_user " + "" + "where id = #{id}")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val expected = MyBatisSqlTextFormatter.format("select a, b from t_user where id = #{id}")

        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("select a, b")))

        val text = myFixture.file.text
        assertFalse("不得残留空串段：$text", text.contains("+ \"\""))
        assertTrue("非空多段仍按原语义合并进首段：$text", text.contains("SELECT"))
        val segments = literalSegments()
        assertTrue("写回结果里不应有空串段：$segments", segments.none { it.isEmpty() })
        assertEquals("取值与内核产物逐字节一致", expected, segments.joinToString(""))
        assertNoSyntaxErrors()
    }

    /** 数组形态的空元素（`{"a", "b", ""}`）同样清掉，数组语法仍合法、取值一致。 */
    fun test注解数组含空元素_写回后空元素被清掉() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select({"select a, b", "from t_user", ""})
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val expected = MyBatisSqlTextFormatter.format("select a, b from t_user")

        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("select a, b")))

        val text = myFixture.file.text
        assertTrue("数组形态保留：$text", text.contains("{"))
        assertEquals("数组只剩一个元素（空元素被清掉）：$text", 1, literalValues().size)
        assertTrue("写回结果里不应有空串段：$text", literalSegments().none { it.isEmpty() })
        assertEquals("取值与内核产物逐字节一致", expected, literalValues().first())
        assertNoSyntaxErrors()
    }

    /**
     * 旧版写回的残留态：SQL 已是最简、尾部却挂着 `+ "" + ""`。再格式化一次必须把残留清掉
     * （否则残留永久化），且清理后幂等。
     */
    fun test注解已最简但残留空串段_清掉且幂等() {
        val formatted = MyBatisSqlTextFormatter.format("select a, b from t_user")
        val literal = "\"" + formatted
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n") + "\""
        myFixture.configureByText(
            "UserMapper.java",
            "public interface UserMapper {\n" +
                "    @Select($literal + \"\" + \"\")\n" +
                "    Object find(Long id);\n" +
                "}\n",
        )

        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("@Select")))
        val once = myFixture.file.text
        assertFalse("残留空串段应被清掉：$once", once.contains("+ \"\""))
        assertEquals("取值不变", formatted, literalValues().first())
        assertNoSyntaxErrors()

        action.actionPerformed(eventAt(myFixture.file.text.indexOf("@Select")))
        assertEquals("清理后幂等", once, myFixture.file.text)
    }

    fun test注解含运行时拼接_动作不可用() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a from t_user where id = " + SQL_TAIL)
                Object find(Long id);
                String SQL_TAIL = "#{id}";
            }
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("select a from")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertFalse("含运行时拼接（静态引用）不可重排", e.presentation.isEnabledAndVisible)
    }

    fun test注解外光标_动作不可用() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a from t_user")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("Object find")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertFalse("光标不在注解内不可用", e.presentation.isEnabledAndVisible)
    }

    /** 写回后的字面量取值（text block 的 incidental indentation / 转义必须还原成格式化原文）。 */
    private fun literalValues(): List<String> {
        val annotation = com.intellij.psi.util.PsiTreeUtil
            .collectElementsOfType(myFixture.file, com.intellij.psi.PsiAnnotation::class.java)
            .first { AnnotationSqlPreviewService.isSqlAnnotation(it) }
        val value = requireNotNull(annotation.findAttributeValue(null))
        val groups = (value as? com.intellij.psi.PsiArrayInitializerMemberValue)?.initializers ?: arrayOf(value)
        return groups.map { group ->
            com.intellij.psi.util.PsiTreeUtil
                .collectElementsOfType(group, com.intellij.psi.PsiLiteralExpression::class.java)
                .joinToString("") { (it.value as? String).orEmpty() }
        }
    }

    fun test注解串接写回_取值与内核产物逐字节一致() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a, b " + "from t_user " + "where id = #{id} and c = ${'$'}{ col }")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val expected = MyBatisSqlTextFormatter.format("select a, b from t_user where id = #{id} and c = ${'$'}{ col }")
        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("select a, b")))
        assertEquals("首段取值 == 内核产物（缩进/转义保真）", expected, literalValues().first())
        assertTrue("R1：${'$'}{ col } 内部空白逐字节保留：${myFixture.file.text}", myFixture.file.text.contains("${'$'}{ col }"))
        // 其余段不是「置空串」而是**删掉**（FR-0068 缺陷修复 2026-12-30）——不得留 `+ ""`
        assertTrue("其余段应删除，不得留空串段", literalSegments().none { it.isEmpty() })
        assertEquals("整体取值仍等于内核产物", expected, literalSegments().joinToString(""))
    }

    fun test注解数组形态_可格式化且取值一致() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select({"select a, b", "from t_user"})
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val action = FormatSourceSqlAction()
        val e = eventAt(myFixture.file.text.indexOf("select a, b"))
        action.update(e)
        assertTrue("数组形态应可用", e.presentation.isEnabledAndVisible)
        action.actionPerformed(e)
        val expected = MyBatisSqlTextFormatter.format("select a, b from t_user")
        assertEquals("数组元素以空格连接后重排", expected, literalValues().first())
        val errors = com.intellij.psi.util.PsiTreeUtil
            .collectElementsOfType(myFixture.file, com.intellij.psi.PsiErrorElement::class.java)
        assertTrue("写回后无语法错误", errors.isEmpty())
    }

    /** R4/L-6：`<script >`（多一个空格）整段漏进 SQL —— 插件不替用户改外壳，提示且不写回。 */
    fun test注解script外壳不规范_提示且不写回() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("<script >select a from t_user</script >")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val before = myFixture.file.text
        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(before.indexOf("select a from")))
        assertEquals("外壳不规范不得写回", before, myFixture.file.text)
    }

    /** R4 尾部：`</script>` 后有内容（MyBatis 侧 SAXParseException）——同样不写回。 */
    fun test注解script尾部有多余内容_不写回() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("<script>select a from t_user</script> tail")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val before = myFixture.file.text
        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(before.indexOf("select a from")))
        assertEquals("尾部多余内容不得写回", before, myFixture.file.text)
    }

    /** 反向锁定：无 EDITOR（项目视图等场景）时回落 PSI_ELEMENT，判定不得失效。 */
    fun test无编辑器_回落PSI_ELEMENT仍可判定() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a from t_user")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val e = eventWithElementOnly(myFixture.file.text.indexOf("select a from"))
        val action = FormatSourceSqlAction()
        action.update(e)
        assertTrue("PSI_ELEMENT 回落路径应可用", e.presentation.isEnabledAndVisible)
        action.actionPerformed(e)
        assertTrue("应已重排：${myFixture.file.text}", myFixture.file.text.contains("SELECT"))
    }

    fun test注解_连续格式化两次结果一致() {
        myFixture.configureByText(
            "UserMapper.java",
            """
            public interface UserMapper {
                @Select("select a, b from t_user where id = #{id}")
                Object find(Long id);
            }
            """.trimIndent(),
        )
        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("select a, b")))
        val once = myFixture.file.text
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("SELECT")))
        assertEquals("幂等：连续格式化两次结果一致", once, myFixture.file.text)
    }

    // ------------------------------------------------------------------
    // XML 侧
    // ------------------------------------------------------------------

    fun testXML语句体_只重排语句体_起止标签与属性逐字节不动() {
        myFixture.configureByText(
            "UserMapper.xml",
            """
            <mapper namespace="demo.UserMapper">
                <select id="find" resultType="map">
                    select a, b from t_user where id = #{id}
                </select>
            </mapper>
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("select a, b")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertTrue("光标在语句 tag 内应可用", e.presentation.isEnabledAndVisible)

        action.actionPerformed(e)
        val text = myFixture.file.text
        assertTrue("起始标签与属性必须原样（骨架保持）：$text", text.contains("<select id=\"find\" resultType=\"map\">"))
        assertTrue("闭合标签必须原样：$text", text.contains("</select>"))
        assertTrue("<mapper> 外壳不动：$text", text.contains("<mapper namespace=\"demo.UserMapper\">"))
        assertTrue("SQL 已重排（关键字大写）：$text", text.contains("SELECT"))
        assertTrue("占位符原样：$text", text.contains("#{id}"))
        assertEquals("语句 tag 数不变（没吃掉标签）", 1, Regex("<select ").findAll(text).count())
        assertEquals("闭合 tag 数不变", 1, Regex("</select>").findAll(text).count())
    }

    fun testXML含动态标签_骨架逐字节保留_只重排文本() {
        myFixture.configureByText(
            "FollowMapper.xml",
            """
            <mapper namespace="demo.FollowMapper">
                <select id="list" resultType="map">
                    select a from t_follow a
                    <if test="qry.userId != null">and a.user_id = #{qry.userId}</if>
                    order by a.id desc
                </select>
            </mapper>
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("select a from")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertTrue("光标在语句 tag 内应可用", e.presentation.isEnabledAndVisible)

        action.actionPerformed(e)
        val text = myFixture.file.text
        assertTrue("if 起始标签原文保留：$text", text.contains("<if test=\"qry.userId != null\">"))
        assertTrue("if 闭合保留：$text", text.contains("</if>"))
        assertTrue("语句 tag 保留：$text", text.contains("<select id=\"list\" resultType=\"map\">"))
        assertTrue("SQL 重排：$text", text.contains("SELECT"))
        assertTrue("占位符原样：$text", text.contains("#{qry.userId}"))
    }

    fun testXML_sql片段tag_同样可格式化() {
        myFixture.configureByText(
            "FollowMapper.xml",
            """
            <mapper namespace="demo.FollowMapper">
                <sql id="Base_Column_List">
                    a.id, a.user_id, a.enabled
                </sql>
            </mapper>
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("a.id, a.user_id")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertTrue("光标在 <sql> 片段内应可用", e.presentation.isEnabledAndVisible)
        action.actionPerformed(e)
        val text = myFixture.file.text
        assertTrue("<sql id> 属性原样：$text", text.contains("<sql id=\"Base_Column_List\">"))
        assertTrue("闭合保留：$text", text.contains("</sql>"))
        assertTrue("列清单仍在：$text", text.contains("a.user_id"))
    }

    /** 光标在**动态子标签内**（`<if>`/`<where>`）时仍应命中外层语句 tag —— 真机常态形态。 */
    fun testXML光标在动态子标签内_仍命中语句tag() {
        myFixture.configureByText(
            "FollowMapper.xml",
            """
            <mapper namespace="demo.FollowMapper">
                <select id="list" resultType="map">
                    select a from t_follow a
                    <where>
                        <if test="qry.userId != null">and a.user_id = #{qry.userId}</if>
                    </where>
                </select>
            </mapper>
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("and a.user_id")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertTrue("光标在 <if> 内应可用（爬回 <select>）", e.presentation.isEnabledAndVisible)

        action.actionPerformed(e)
        val text = myFixture.file.text
        assertTrue("语句 tag 原样：$text", text.contains("<select id=\"list\" resultType=\"map\">"))
        assertTrue("动态标签骨架原样：$text", text.contains("<if test=\"qry.userId != null\">"))
        assertTrue("SQL 已重排：$text", text.contains("SELECT"))
    }

    /** 闸门兜底：红线形态（`<where>AND(...)`，AND 后无空白）不得被改成能命中 overrides 的形态。 */
    fun testXML红线形态_闸门拒绝写回且幂等() {
        myFixture.configureByText(
            "RedlineMapper.xml",
            """
            <mapper namespace="demo.RedlineMapper">
                <select id="selectWhereAndParen" parameterType="map" resultType="map">
                    SELECT id, name FROM t_user
                    <where>AND(id = #{id})</where>
                </select>
            </mapper>
            """.trimIndent(),
        )
        val before = myFixture.file.text
        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(before.indexOf("AND(id")))
        assertEquals("红线形态必须放弃写回（闸门不一致）", before, myFixture.file.text)
        // 再跑一次：仍不得出现「只有空白变化的假写回」（否则空行会无限增长、不幂等）
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("AND(id")))
        assertEquals("重复格式化不得累积空行", before, myFixture.file.text)
    }

    fun testXML非语句tag_动作不可用() {
        myFixture.configureByText(
            "UserMapper.xml",
            """
            <mapper namespace="demo.UserMapper">
                <resultMap id="rm" type="map">
                    <id column="id" property="id"/>
                </resultMap>
            </mapper>
            """.trimIndent(),
        )
        val offset = myFixture.file.text.indexOf("column=\"id\"")
        val action = FormatSourceSqlAction()
        val e = eventAt(offset)
        action.update(e)
        assertFalse("非语句 tag 不可用", e.presentation.isEnabledAndVisible)
    }

    // ------------------------------------------------------------------
    // 幂等（action 层）
    // ------------------------------------------------------------------

    fun testXML语句体_连续格式化两次结果一致() {
        myFixture.configureByText(
            "UserMapper.xml",
            """
            <mapper namespace="demo.UserMapper">
                <select id="find" resultType="map">
                    select a, b from t_user where id = #{id}
                </select>
            </mapper>
            """.trimIndent(),
        )
        val action = FormatSourceSqlAction()
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("select a, b")))
        val once = myFixture.file.text
        action.actionPerformed(eventAt(myFixture.file.text.indexOf("SELECT")))
        val twice = myFixture.file.text
        assertEquals("幂等：连续格式化两次结果一致", once, twice)
    }
}
