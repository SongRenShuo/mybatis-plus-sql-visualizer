package cn.song.mybatisplus.visualizer.reverse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-SerialVersionUid（缺陷 C3）投影剔除留痕测试。
 *
 * serialVersionUID 不是数据库列（static final 序列化字段，MP 官方不映射），生成 `select("serialVersionUID")`
 * 会产出非法 SQL，所以**必须继续剔除**；但剔除必须留痕——它是唯一「既不保留列、也不留注释」的列类型：
 *  - 普通未映射列 → 保留为字符串 + `// 注意：以下列未在实体中找到对应字段…`
 *  - 逻辑删除列   → 剔除但无条件打印 `// 逻辑删除列 …`
 *  - serialVersionUID → 剔除且零留痕（且被 unmappedColumns 排除在「未映射」提示之外）
 *
 * 无痕后果：`SELECT serialVersionUID` 剔除后投影为空 → 不生成 `.select` → **静默放宽成全列**；
 * `SELECT id, serialVersionUID` → **静默收窄成只 id**。本文件把「剔除必须留痕」钉死。
 */
class SerialVersionUidProjectionTest {

    /** user 表实体（不含 serialVersionUID 列，对齐 MP 官方反射跳过 static 字段的真实形态）。 */
    private val user = JavaCodeGenerator.EntityTarget(
        "User",
        mapOf("id" to "id", "username" to "username"),
    )

    /** 剔除留痕的固定措辞（与本类同口径断言，改措辞须同步改此常量）。 */
    private val noteMarker = "不是数据库列"

    // ---------- C3-1：投影被整条剔空 ----------

    @Test
    fun `仅serialVersionUID投影_剔除后必须留痕`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT serialVersionUID FROM user")
        // 解析层仍如实保留该列（剔除发生在生成层）
        assertTrue(result.selectColumns.orEmpty().map { it.expr }.contains("serialVersionUID"))
        val code = JavaCodeGenerator.generate(result, user, GeneratedWrapper.LAMBDA)
        // 不得生成该列的引用（lambda getter 编译不过 / 字符串列名是非法 SQL）
        assertFalse(code, code.contains("User::getSerialVersionUID"))
        assertFalse(code, code.contains(".select(User::getSerialVersionUID"))
        // 剔除必须留痕：注释非空（本缺陷的核心诉求）
        assertTrue(code, code.contains(noteMarker))
        assertTrue(code, code.contains("serialVersionUID"))
        // 投影为空 ⇒ 无 .select 链式调用 ⇒ 会查全列，这一后果同样要交代
        // （断言链式调用行而非 ".select(" 子串——注释本身含「未生成 .select(...)」字样）
        assertFalse(code, code.contains("\n    .select"))
        assertTrue(code, code.contains("全部列"))
    }

    // ---------- C3-2：投影被静默收窄 ----------

    @Test
    fun `id加serialVersionUID投影_只留id且必须留痕`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT id, serialVersionUID FROM user")
        val code = JavaCodeGenerator.generate(result, user, GeneratedWrapper.LAMBDA)
        assertTrue(code, code.contains(".select(User::getId)"))
        assertFalse(code, code.contains("getSerialVersionUID"))
        assertTrue(code, code.contains(noteMarker))
        // 剩余投影非空 ⇒ 不应误报「查全部列」
        assertFalse(code, code.contains("全部列"))
    }

    // ---------- C3-3：snake 形态同样留痕 ----------

    @Test
    fun `snake形态serial_version_u_i_d投影_剔除后必须留痕`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT serial_version_u_i_d FROM user")
        val code = JavaCodeGenerator.generate(result, user, GeneratedWrapper.LAMBDA)
        assertFalse(code, code.contains("\n    .select"))
        assertTrue(code, code.contains(noteMarker))
        // 无实体（字符串 Wrapper 形态）同样留痕——MCP 入口恒传 entity = null
        val plain = JavaCodeGenerator.generate(result)
        assertFalse(plain, plain.contains(".select(\"serial_version_u_i_d\")"))
        assertTrue(plain, plain.contains(noteMarker))
    }

    // ---------- 对照 1：普通未映射列仍走「保留为字符串列名 + 未映射提示」 ----------

    @Test
    fun `对照_未映射列仍保留并走既有未映射提示`() {
        val result = SqlReverseParser.INSTANCE.parse("SELECT id, unknown_col FROM user")
        val code = JavaCodeGenerator.generate(result, user, GeneratedWrapper.LAMBDA)
        // 既有行为：未映射列保留为字符串列名，不剔除——含未映射列时整链回落字符串 Wrapper
        // （needsStringProjection：renderSelectRef 产出字符串列名 ⇒ 无法 lambda 化）
        assertTrue(code, code.contains(".select(\"id\", \"unknown_col\")"))
        assertTrue(code, code.contains("// 投影或分组需要字符串列，整条查询已回落字符串 Wrapper"))
        assertTrue(code, code.contains("以下列未在实体中找到对应字段，已回落字符串列名：unknown_col"))
        // 不得把「不是数据库列」的措辞串到未映射列上（两者语义不同）
        assertFalse(code, code.contains(noteMarker))
    }

    // ---------- 对照 2：逻辑删除列既有注释不受影响 ----------

    @Test
    fun `对照_逻辑删除列剔除注释不受影响且不串到serialVersionUID`() {
        val withLogicDelete = JavaCodeGenerator.EntityTarget(
            "User",
            mapOf("id" to "id", "username" to "username", "deleted" to "deleted"),
            mapOf(),
            "deleted",
            "0",
        )
        val result = SqlReverseParser.INSTANCE.parse("SELECT id, deleted FROM user WHERE deleted = 0")
        val code = JavaCodeGenerator.generate(result, withLogicDelete, GeneratedWrapper.LAMBDA)
        assertTrue(code, code.contains(".select(User::getId)"))
        assertTrue(code, code.contains("// 逻辑删除列 deleted 由 MP 依据 @TableLogic 自动追加，未重复生成该条件与投影"))
        assertFalse(code, code.contains(noteMarker))
    }
}
