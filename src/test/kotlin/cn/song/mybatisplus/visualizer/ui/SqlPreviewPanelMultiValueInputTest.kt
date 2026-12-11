package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.execute.DocWriteContext
import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.ConditionToggle
import cn.song.mybatisplus.visualizer.model.ConditionView
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlPreviewModel
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.MySqlDialect
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer
import cn.song.mybatisplus.visualizer.xml.ParamKind
import cn.song.mybatisplus.visualizer.xml.ParamTypeInfo
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBTextField
import java.awt.Component
import java.awt.Container
import javax.swing.JButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

/**
 * FR-0052 / D332-D4（改方案）面板级接线：集合类型参数值框认「多行 / 双引号 / 单引号」三种粘贴形态。
 *
 * ## 为什么不再走 `TransferHandler`（旧用例的通道已删，别再写回去）
 *
 * 旧实现给值框套 `TransferHandler` 想在粘贴进入文档前规范化换行。真机沙盒实测四种挂法全部无效
 * （`TransferHandler` 新旧 `importData` / 字段级 `InputMap` / AWT `KeyEventDispatcher` /
 * 重写 `paste()`，读数一律 `1 2 3`）：`JBTextField` 把 `\n` 换成空格发生在**进入文档之前**，
 * 任何拦截点都在那之后。旧用例直调 `field.transferHandler.importData(field, StringSelection(...))`
 * 是**假绿**——它证明了「我们挂的那层被调用到了」，而真机根本不走这条通道。
 *
 * ## 现在的通道
 *
 * 用户点「粘贴多值…」→ [MultiValuePasteDialog] 多行文本域 → 确定 → [applyMultiValuePasteText]
 * （规范化 + 显式触发该框的变更链）。面板级用例直接调这个 internal 函数，不真弹窗（headless 下
 * 点不了确定）；对话框自身（初值取剪贴板 / 确定可用性）由 `MultiValuePasteDialogTest` 钉。
 *
 * 断言落在**字段文本 + 预览产物**上（`a,b,c` / `IN ('a', 'b', 'c')` / foreach 展开项数 / iterate
 * 参数名），而不是「解析函数返回了什么」——纯逻辑口径由 `sql/MultiValueInputGuardTest` 钉。
 */
class SqlPreviewPanelMultiValueInputTest : BasePlatformTestCase() {

    private var panel: SqlPreviewPanel? = null

    override fun setUp() {
        super.setUp()
        // O-97 治理（T-TestPerf15）：进态恢复出厂默认，截断跨类全局设置态泄漏
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        runCatching { PluginSettings.getInstance().state.formatSql = false }
        runCatching { SqlPreviewPanel.resetPresetCollapsedForTest() }
    }

    override fun tearDown() {
        DocWriteContext.writeAllowedProbe = null
        runCatching { panel?.clear() }
        runCatching { PluginSettings.getInstance().state.formatSql = true }
        panel = null
        super.tearDown()
    }

    // ------------------------------------------------------------------
    // 夹具：XML 签名集合参数（`inList` hint 的来源，O-81 T-XmlListParamSplit 同源）
    // ------------------------------------------------------------------

    private val inListMapper = """
        <mapper namespace="com.example.ProbeMapper">
          <select id="probe">
            SELECT * FROM t_order
            WHERE code IN (#{codeList})
          </select>
        </mapper>
    """.trimIndent()

    private val foreachMapper = """
        <mapper namespace="com.example.ProbeMapper">
          <select id="probe">
            SELECT * FROM t_order
            <where>
              <if test="statusList != null and statusList.size() > 0">
                AND status IN
                <foreach collection="statusList" item="st" open="(" separator="," close=")">#{st}</foreach>
              </if>
            </where>
          </select>
        </mapper>
    """.trimIndent()

    private fun openInListPanel(): SqlPreviewPanel {
        val parsed = XmlMapperParser().parse(inListMapper)
        val model = XmlPreviewModel.from(
            parsed.statements.single(), parsed.errors,
            paramTypes = mapOf("codeList" to ParamTypeInfo(ParamKind.COLLECTION, elementKind = ParamKind.TEXT)),
        )
        return openPanel(model.renderSql().let { rendered ->
            PreviewResult(
                sql = rendered.sql,
                compactSql = rendered.sql.replace(Regex("\\s+"), " ").trim(),
                unresolvedParams = rendered.mappings.map { it.property },
                paramTable = ParameterReplacer.buildParamTable(rendered.mappings.map { it.property }),
                wrapperType = null,
                tableName = null,
                xmlModel = model,
            )
        })
    }

    private fun openForEachPanel(): SqlPreviewPanel {
        val parsed = XmlMapperParser().parse(foreachMapper)
        val model = XmlPreviewModel.from(
            parsed.statements.single(), parsed.errors,
            paramTypes = mapOf("statusList" to ParamTypeInfo(ParamKind.COLLECTION, elementKind = ParamKind.TEXT)),
        )
        val rendered = model.renderSql()
        return openPanel(
            PreviewResult(
                sql = rendered.sql,
                compactSql = rendered.sql.replace(Regex("\\s+"), " ").trim(),
                unresolvedParams = rendered.mappings.map { it.property },
                paramTable = ParameterReplacer.buildParamTable(rendered.mappings.map { it.property }),
                wrapperType = null,
                tableName = null,
                xmlModel = model,
            ),
        )
    }

    /** 夹具：一条带单值输入框的 wrapper 动态条件（条件值框 = [conditionValueField]）。 */
    private fun openWrapperConditionPanel(): SqlPreviewPanel {
        val view = ConditionView(
            "c0", "code = ?", "StringUtils.isNotBlank(param1)", true,
            "param1", listOf("param1"),
        )
        return openPanel(
            PreviewResult(
                sql = "SELECT id, code FROM t_order",
                compactSql = "SELECT id, code FROM t_order",
                unresolvedParams = emptyList(),
                paramTable = null,
                wrapperType = WrapperType.LAMBDA_QUERY,
                tableName = "t_order",
                columns = listOf("id", "code"),
                previewModel = SqlPreviewModel(
                    SelectStatement(
                        table = TableInfo(
                            entityClassName = "OrderEntity",
                            tableName = "t_order",
                            columns = listOf(
                                ColumnInfo("id", "id", isId = true, fieldType = "java.lang.Long"),
                                ColumnInfo("code", "code", fieldType = "java.lang.String"),
                            ),
                        ),
                        conditions = listOf(
                            Condition.Simple(
                                ColumnRef(columnName = "code"), "=", SqlValue.Placeholder("param1"),
                                toggle = ConditionToggle(
                                    "c0", "StringUtils.isNotBlank(param1)", true,
                                    "code = ?", "param1", listOf("param1"),
                                ),
                            ),
                        ),
                    ),
                    MySqlDialect,
                    formatSql = false,
                    conditionViews = listOf(view),
                ),
            ),
        )
    }

    private fun openPanel(result: PreviewResult): SqlPreviewPanel {
        val p = SqlPreviewPanel(project)
        panel = p
        Disposer.register(testRootDisposable, p)
        p.showResult(result)
        return p
    }

    /**
     * 走「粘贴多值…」对话框的**确定路径**（不弹窗）：规范化后写回原单行框 + 显式触发该框变更链。
     *
     * 这就是用户点按钮 → 在多行框里确认 → 点确定的全部效果，只是把「弹窗 + 点确定」换成直接调用。
     */
    private fun applyDialogText(field: JBTextField, text: String) = applyMultiValuePasteText(field, text)

    /** 预览 SQL 的空白归一（断言只关心值序，不关心逗号后空格）。 */
    private fun sqlText(p: SqlPreviewPanel): String =
        p.editorForTest()!!.document.text.replace(Regex("\\s+"), " ").replace(", ", ",").trim()

    /** 组件树里挂了 [PROP_MULTI_VALUE_BUTTON] 的按钮（= 全部「粘贴多值…」按钮）。 */
    private fun multiValueButtons(p: SqlPreviewPanel): List<JButton> {
        val out = mutableListOf<JButton>()
        fun walk(c: Component) {
            if (c is JButton && c.getClientProperty(PROP_MULTI_VALUE_BUTTON) != null) out += c
            if (c is Container) c.components.forEach { walk(it) }
        }
        walk(p)
        return out
    }

    // ------------------------------------------------------------------
    // 普通参数值框（wrapper `inList` / XML `#{}` 的 inList hint 同一条渲染路径）
    // ------------------------------------------------------------------

    fun testParamValueBoxMultilineTextBecomesThreeLiterals() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "a\nb\nc")
        assertEquals("换行文本应写回成单行逗号形态", "a,b,c", field.text)
        assertTrue("三项齐全：${sqlText(p)}", sqlText(p).contains("IN ('a','b','c')"))
    }

    fun testParamValueBoxSingleQuotedTextBecomesTwoLiterals() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "'a','b'")
        assertEquals("单引号剥一层后写回单行形态", "a,b", field.text)
        assertTrue("两项齐全：${sqlText(p)}", sqlText(p).contains("IN ('a','b')"))
    }

    fun testParamValueBoxDoubleQuotedTextBecomesTwoLiterals() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "\"a\",\"b\"")
        assertEquals("双引号剥一层后写回单行形态", "a,b", field.text)
        assertTrue("双引号形态：${sqlText(p)}", sqlText(p).contains("IN ('a','b')"))
    }

    fun testParamValueBoxWholeInClauseStripsShell() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "IN ('a','b')")
        assertEquals("整段 IN 外壳剥离后写回单行形态", "a,b", field.text)
        assertTrue("外壳剥离：${sqlText(p)}", sqlText(p).contains("IN ('a','b')"))
    }

    fun testParamValueBoxSingleValueIsWrittenBackVerbatim() {
        // 闸门仍在 MultiValueInput.normalize 里：1 项原样返回。对话框是显式动作，允许写回，
        // 但写回内容必须与用户手输逐字相同（不重排、不剥引号、不丢撇号）。
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "O'Reilly")
        assertEquals("单值必须原样写回", "O'Reilly", field.text)
        assertTrue("单值仍按单值渲染（撇号转义）：${sqlText(p)}", sqlText(p).contains("IN ('O''Reilly')"))

        // 判别力补充：`'abc'` 是「单值 + 会被规范化改写」的形态——闸门不在时它会被剥成 `abc`
        //（`O'Reilly` 两种口径同结果，故单靠它测不出闸门是否还在）
        field.text = ""
        applyDialogText(field, "'abc'")
        assertEquals("单值带引号也必须原样（闸门：1 项不改写）", "'abc'", field.text)
        assertTrue("单值引号形态仍按预引号字面量渲染：${sqlText(p)}", sqlText(p).contains("IN ('abc')"))
    }

    // ------------------------------------------------------------------
    // wrapper 动态条件值框（conditionValueField）
    // ------------------------------------------------------------------

    fun testConditionValueBoxMultilineTextWritesThroughItsOwnCallback() {
        val p = openWrapperConditionPanel()
        val field = p.conditionValueFieldForTest(0)!!
        applyDialogText(field, "a\nb\nc")
        assertEquals("条件值框写回单行形态", "a,b,c", field.text)
        // 变更链走 onConditionValueChanged：权威态（paramValues）必须同步落地
        assertEquals("条件值框的权威值应同步", "a,b,c", p.paramValuesForTest()["param1"])
    }

    // ------------------------------------------------------------------
    // XML foreach 值框
    // ------------------------------------------------------------------

    fun testForEachValueBoxMultilineTextExpandsThreeItems() {
        val p = openForEachPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "a\nb\nc")
        assertEquals("foreach 值框写回单行形态", "a,b,c", field.text)
        assertEquals("foreach 权威值三项", listOf("a", "b", "c"), p.forEachValuesForTest()["statusList"])
        assertTrue("三项展开进 IN：${sqlText(p)}", sqlText(p).contains("IN ('a','b','c')"))
    }

    fun testForEachValueBoxQuotedTextExpandsTwoItems() {
        val p = openForEachPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "'7', '9'")
        assertEquals("foreach 值框剥引号后两项", "7,9", field.text)
        assertEquals("foreach 权威值两项", listOf("7", "9"), p.forEachValuesForTest()["statusList"])
        assertTrue("两项展开进 IN：${sqlText(p)}", sqlText(p).contains("IN ('7','9')"))
    }

    // ------------------------------------------------------------------
    // iBatis iterate / 占位符值框
    // ------------------------------------------------------------------

    /** iBatis 夹具：`iterate` 值框 + 占位符值框（`#userName#`）同在一个语句里。 */
    private fun openIbatisPanel(): SqlPreviewPanel {
        val xml = """
            <sqlMap namespace="user">
                <select id="selectByIterate" parameterClass="java.util.Map">
                    SELECT ID, USER_NAME FROM T_USER
                    <dynamic prepend="WHERE">
                        USER_NAME = #userName#
                        AND
                        <iterate property="ids" open="(" close=")" conjunction="OR"> ID = #ids[]# </iterate>
                    </dynamic>
                </select>
            </sqlMap>
        """.trimIndent()
        return openPanel(IbatisXmlPreviewService.preview(xml, "selectByIterate"))
    }

    fun testIbatisIterateValueBoxQuotedTextSeedsTwoParams() {
        val p = openIbatisPanel()
        val field = p.paramFieldForTest(0)!!
        applyDialogText(field, "'a', 'b'")
        assertEquals("iterate 值框剥引号后两项落进框", "a,b", field.text)
        assertEquals("按值序播种 ids[0]", "a", p.paramValuesForTest()["ids[0]"])
        assertEquals("按值序播种 ids[1]", "b", p.paramValuesForTest()["ids[1]"])
        // 两项各成一节 OR 链（值已回填成字面量：`?` 被按值序替换）
        assertTrue("OR 链两项：${sqlText(p)}", sqlText(p).contains("( ID = 'a' OR ID = 'b' )"))
    }

    // ------------------------------------------------------------------
    // 按钮落点：每个列表值框旁都要有「粘贴多值…」
    // ------------------------------------------------------------------

    /**
     * FR-0052（改方案）：**每个列表值框**旁都要挂「粘贴多值…」按钮——按钮是这条能力唯一的入口
     * （粘贴拦截已删），漏挂一个就等于那个框不能多值输入。
     *
     * 落点枚举（= 旧 `installMultiValuePaste()` 的三个调用点 + 同类条件值框 / iBatis 占位符值框）：
     * 普通参数值框、wrapper 条件值框、XML foreach 值框、iBatis iterate 值框、iBatis 占位符值框。
     * 只读的 foreach 行（元素是调用点还原出来的对象）**不该**有按钮——没有可写对象。
     */
    fun testEveryListValueBoxCarriesMultiValuePasteButton() {
        // ① 普通参数值框（wrapper `inList` / XML `#{}`）
        val inList = openInListPanel()
        val paramField = inList.paramFieldForTest(0)!!
        val paramButtons = multiValueButtons(inList)
        assertEquals("普通参数值框应挂 1 枚「粘贴多值…」", 1, paramButtons.size)
        assertSame(
            "按钮必须指向它服务的那个值框",
            paramField,
            paramButtons.single().getClientProperty(PROP_MULTI_VALUE_BUTTON),
        )
        assertTrue("按钮应有说明文案", !paramButtons.single().toolTipText.isNullOrBlank())

        // ② wrapper 条件值框
        val wrapper = openWrapperConditionPanel()
        val condField = wrapper.conditionValueFieldForTest(0)!!
        val condButtons = multiValueButtons(wrapper)
        assertEquals("条件值框应挂 1 枚「粘贴多值…」", 1, condButtons.size)
        assertSame(condField, condButtons.single().getClientProperty(PROP_MULTI_VALUE_BUTTON))

        // ③ XML foreach 值框
        val foreach = openForEachPanel()
        val forEachField = foreach.paramFieldForTest(0)!!
        val forEachButtons = multiValueButtons(foreach)
        assertEquals("foreach 值框应挂 1 枚「粘贴多值…」", 1, forEachButtons.size)
        assertSame(forEachField, forEachButtons.single().getClientProperty(PROP_MULTI_VALUE_BUTTON))

        // ④ iBatis iterate 值框 + ⑤ iBatis 占位符值框（同一面板两个框各一枚）
        val ibatis = openIbatisPanel()
        val ibatisButtons = multiValueButtons(ibatis)
        assertEquals("iBatis 面板应挂 2 枚「粘贴多值…」（iterate + 占位符行）", 2, ibatisButtons.size)
        val served = ibatisButtons.mapNotNull { it.getClientProperty(PROP_MULTI_VALUE_BUTTON) }
        assertEquals("两枚按钮各自指向不同的值框", served.size, served.distinct().size)
        assertTrue(
            "iterate 值框必须被某枚按钮服务",
            served.any { it === ibatis.paramFieldForTest(0) },
        )
    }
}
