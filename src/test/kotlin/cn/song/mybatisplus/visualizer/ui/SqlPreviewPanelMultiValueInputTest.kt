package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.execute.DocWriteContext
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer
import cn.song.mybatisplus.visualizer.xml.ParamKind
import cn.song.mybatisplus.visualizer.xml.ParamTypeInfo
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBTextField
import java.awt.datatransfer.StringSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * FR-0052 / D332 面板级接线：集合类型参数值输入框认「多行 / 双引号 / 单引号」三种粘贴形态。
 *
 * 覆盖三个列表输入框（条件值框 / XML foreach 值框 / iBatis iterate 值框）各自走**真实粘贴通道**
 * （`TransferHandler.importData`，与 Ctrl+V 同一条路），因为 T0 实测证明单行控件在文档写入时把
 * `\n` 吞成空格（`"a\nb\nc"` → `a b c`）——只测 `field.text = "…"` 会绕过拦截器、也测不到真实形态。
 *
 * 断言落在**预览产物**上（`IN ('a', 'b', 'c')` / foreach 展开项数 / iterate 参数名），
 * 而不是「解析函数返回了什么」——纯逻辑口径由 `sql/MultiValueInputGuardTest` 钉。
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

    private fun openPanel(result: PreviewResult): SqlPreviewPanel {
        val p = SqlPreviewPanel(project)
        panel = p
        Disposer.register(testRootDisposable, p)
        p.showResult(result)
        return p
    }

    /** 与 Ctrl+V 同一条通道：真实 `TransferHandler.importData`（含我们挂的规范化拦截）。 */
    private fun paste(field: JBTextField, text: String) {
        val accepted = field.transferHandler.importData(field, StringSelection(text))
        assertTrue("粘贴未被接受（文本 [$text]）", accepted)
    }

    /** 预览 SQL 的空白归一（断言只关心值序，不关心逗号后空格）。 */
    private fun sqlText(p: SqlPreviewPanel): String =
        p.editorForTest()!!.document.text.replace(Regex("\\s+"), " ").replace(", ", ",").trim()

    // ------------------------------------------------------------------
    // 条件值框（wrapper IN / XML `#{}` 的 inList hint 同一条渲染路径）
    // ------------------------------------------------------------------

    fun testConditionValueFieldPasteMultilineRendersThreeLiterals() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        paste(field, "a\nb\nc")
        assertTrue("换行粘贴应落成单行逗号形态：${field.text}", !field.text.contains('\n'))
        assertTrue("三项齐全：${sqlText(p)}", sqlText(p).contains("IN ('a','b','c')"))
    }

    fun testConditionValueFieldPasteDoubleQuotedRendersTwoLiterals() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        paste(field, "\"a\",\"b\"")
        assertTrue("双引号剥一层：${sqlText(p)}", sqlText(p).contains("IN ('a','b')"))
    }

    fun testConditionValueFieldPasteWholeInClauseStripsShell() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        paste(field, "IN ('a','b')")
        assertTrue("整段 IN 外壳剥离：${sqlText(p)}", sqlText(p).contains("IN ('a','b')"))
    }

    fun testConditionValueFieldSingleValuePasteIsNotRewritten() {
        // D332-D4 / dbx not-list 闸门：单值粘贴必须原样落进框里，不得被逗号重排
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        paste(field, "O'Reilly")
        assertEquals("单值粘贴后文本必须原样", "O'Reilly", field.text)
        assertTrue("单值仍按单值渲染（撇号转义）：${sqlText(p)}", sqlText(p).contains("IN ('O''Reilly')"))

        // 判别力补充：`'abc'` 是「单值 + 会被规范化改写」的形态——没有闸门时它会被剥成 `abc`
        //（`O'Reilly` 两种口径同结果，故单靠它测不出闸门是否还在）
        field.text = ""
        paste(field, "'abc'")
        assertEquals("单值带引号也必须原样（闸门：1 项不改写）", "'abc'", field.text)
        assertTrue("单值引号形态仍按预引号字面量渲染：${sqlText(p)}", sqlText(p).contains("IN ('abc')"))
    }

    // ------------------------------------------------------------------
    // XML foreach 值框
    // ------------------------------------------------------------------

    fun testForEachValueFieldPasteMultilineExpandsThreeItems() {
        val p = openForEachPanel()
        val field = p.paramFieldForTest(0)!!
        paste(field, "a\nb\nc")
        assertEquals("foreach 权威值三项", listOf("a", "b", "c"), p.forEachValuesForTest()["statusList"])
        assertTrue("三项展开进 IN：${sqlText(p)}", sqlText(p).contains("IN ('a','b','c')"))
    }

    fun testForEachValueFieldPasteQuotedValuesExpandsTwoItems() {
        val p = openForEachPanel()
        val field = p.paramFieldForTest(0)!!
        paste(field, "'7', '9'")
        assertEquals("foreach 权威值两项", listOf("7", "9"), p.forEachValuesForTest()["statusList"])
        assertTrue("两项展开进 IN：${sqlText(p)}", sqlText(p).contains("IN ('7','9')"))
    }

    // ------------------------------------------------------------------
    // iBatis iterate 值框
    // ------------------------------------------------------------------

    fun testIbatisIterateValueFieldPasteSingleQuotedSeedsTwoParams() {
        val xml = """
            <sqlMap namespace="user">
                <select id="selectByIterate" parameterClass="java.util.Map">
                    SELECT ID, USER_NAME FROM T_USER
                    <dynamic prepend="WHERE">
                        <iterate property="ids" open="(" close=")" conjunction="OR"> ID = #ids[]# </iterate>
                    </dynamic>
                </select>
            </sqlMap>
        """.trimIndent()
        val p = openPanel(IbatisXmlPreviewService.preview(xml, "selectByIterate"))
        val field = p.paramFieldForTest(0)!!
        paste(field, "'a', 'b'")
        assertEquals("iterate 值框剥引号后两项落进框", "a,b", field.text)
        assertEquals("按值序播种 ids[0]", "a", p.paramValuesForTest()["ids[0]"])
        assertEquals("按值序播种 ids[1]", "b", p.paramValuesForTest()["ids[1]"])
        // 两项各成一节 OR 链（值已回填成字面量：`?` 被按值序替换）
        assertTrue("OR 链两项：${sqlText(p)}", sqlText(p).contains("( ID = 'a' OR ID = 'b' )"))
    }
}
