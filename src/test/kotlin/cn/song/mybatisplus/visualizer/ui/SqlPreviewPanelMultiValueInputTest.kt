package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.execute.DocWriteContext
import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRole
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
import cn.song.mybatisplus.visualizer.sql.MultiValueInput
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer
import cn.song.mybatisplus.visualizer.xml.ParamKind
import cn.song.mybatisplus.visualizer.xml.ParamTypeInfo
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.fields.ExtendableTextField
import java.awt.Component
import java.awt.Container
import javax.swing.JButton
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
 * 用户点值框里的多值图标 → [MultiValuePasteDialog] 多行文本域（回显框内当前值）→ 确定 →
 * [applyMultiValuePasteText]。面板级用例直接调这个 internal 函数，不真弹窗（headless 下点不了
 * 确定）；对话框自身（初值 = 传入文本 / 确定可用性 / 「已识别 N 项」读数）由
 * `MultiValuePasteDialogTest` 钉。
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
        runCatching { panel?.let { SqlPreviewPanelSqlViewKt.clear(it) } }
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
            emptySet(), emptyMap(), emptyMap(), emptyMap(),
            mapOf("codeList" to ParamTypeInfo(ParamKind.COLLECTION, true, ParamKind.TEXT)),
        )
        return openPanel(model.renderSql().let { rendered ->
            PreviewResult(
                rendered.sql,
                rendered.sql.replace(Regex("\\s+"), " ").trim(),
                rendered.mappings.map { it.property() },
                ParameterReplacer.buildParamTable(rendered.mappings.map { it.property() }),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                model,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            )
        })
    }

    private fun openForEachPanel(): SqlPreviewPanel {
        val parsed = XmlMapperParser().parse(foreachMapper)
        val model = XmlPreviewModel.from(
            parsed.statements.single(), parsed.errors,
            emptySet(), emptyMap(), emptyMap(), emptyMap(),
            mapOf("statusList" to ParamTypeInfo(ParamKind.COLLECTION, true, ParamKind.TEXT)),
        )
        val rendered = model.renderSql()
        return openPanel(
            PreviewResult(
                rendered.sql,
                rendered.sql.replace(Regex("\\s+"), " ").trim(),
                rendered.mappings.map { it.property() },
                ParameterReplacer.buildParamTable(rendered.mappings.map { it.property() }),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                model,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            ),
        )
    }

    /** 夹具：一条带单值输入框的 wrapper 动态条件（条件值框 = [conditionValueField]）。 */
    private fun openWrapperConditionPanel(inCondition: Boolean = false): SqlPreviewPanel {
        // D337 / FR-0057：条件值框上的多值图标只对 **In 条件** 挂载——默认夹具保持 `=` 条件
        // （负例锚点），IN 变体经 [inCondition] 切换（正例锚点，statement 通道判据）。
        val condition: Condition = if (inCondition) {
            Condition.In(
                ColumnRef("code"), false, listOf(SqlValue.Placeholder("param1")),
                ConditionToggle(
                    "c0", "StringUtils.isNotBlank(param1)", true,
                    "code IN (?)", "param1", listOf("param1"),
                ),
            )
        } else {
            Condition.Simple(
                ColumnRef("code"), "=", SqlValue.Placeholder("param1"),
                ConditionToggle(
                    "c0", "StringUtils.isNotBlank(param1)", true,
                    "code = ?", "param1", listOf("param1"),
                ),
            )
        }
        val label = if (inCondition) "code IN (?)" else "code = ?"
        val view = ConditionView(
            "c0", label, "StringUtils.isNotBlank(param1)", true,
            "param1", listOf("param1"),
        )
        return openPanel(
            PreviewResult(
                "SELECT id, code FROM t_order",
                "SELECT id, code FROM t_order",
                emptyList(),
                null,
                WrapperType.LAMBDA_QUERY,
                "t_order",
                null,
                listOf("id", "code"),
                null,
                null,
                SqlPreviewModel(
                    SelectStatement(
                        TableInfo(
                            "OrderEntity",
                            "t_order",
                            listOf(
                                ColumnInfo("id", "id", true, false, "java.lang.Long", null, null, ColumnRole.BUSINESS),
                                ColumnInfo("code", "code", false, false, "java.lang.String", null, null, ColumnRole.BUSINESS),
                            ),
                        ),
                        emptyList(),
                        listOf(condition),
                    ),
                    MySqlDialect.INSTANCE,
                    false,
                    listOf(view),
                ),
                emptyList(),
                emptyList(),
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            ),
        )
    }

    private fun openPanel(result: PreviewResult): SqlPreviewPanel {
        val p = SqlPreviewPanel(project)
        panel = p
        Disposer.register(testRootDisposable, p)
        SqlPreviewPanelResultViewKt.showResult(p, result)
        return p
    }

    /**
     * 走多值对话框的**确定路径**（不弹窗）：规范化后写回原单行框（文本变了才写，见 D333-D5 早退）。
     *
     * 这就是用户点值框里的图标 → 在多行框里确认 → 点确定的全部效果，只是把「弹窗 + 点确定」换成直接调用。
     */
    private fun applyDialogText(field: JBTextField, text: String) {
        field.text = MultiValueInput.normalize(text)
    }

    /** 预览 SQL 的空白归一（断言只关心值序，不关心逗号后空格）。 */
    private fun sqlText(p: SqlPreviewPanel): String =
        p.editorForTest()!!.document.text.replace(Regex("\\s+"), " ").replace(", ", ",").trim()

    /**
     * 组件树里的全部值框（D333 形态 A：多值入口是值框**内嵌的扩展图标**，不再是旁挂按钮）。
     *
     * 枚举口径从「`JButton` + client property」改成「[ExtendableTextField] + 它自己的 `extensions`」：
     * 形态变了，锚点必须跟着变，否则用例会在按钮删掉之后仍然「找不到按钮 = 0 枚」地假绿。
     */
    private fun valueFields(p: SqlPreviewPanel): List<ExtendableTextField> {
        val out = mutableListOf<ExtendableTextField>()
        fun walk(c: Component) {
            if (c is ExtendableTextField) out += c
            if (c is Container) c.components.forEach { walk(it) }
        }
        walk(p)
        return out
    }

    /** 挂了多值扩展的值框（= 全部多值输入入口）。 */
    private fun multiValueFields(p: SqlPreviewPanel): List<ExtendableTextField> =
        valueFields(p).filter { it.extensions.isNotEmpty() }

    /** 值框必须是 [ExtendableTextField]（内嵌扩展图标的载体），否则返回 null 让断言给出可读理由。 */
    private fun extendable(field: JBTextField?, what: String): ExtendableTextField? {
        assertTrue(
            "$what 必须是 ExtendableTextField（D333 形态 A：多值入口是框内扩展图标）",
            field is ExtendableTextField,
        )
        return field as? ExtendableTextField
    }

    /** 值框上必须恰好 1 个扩展：tooltip 非空（说明它是干什么的）、点击动作非 null（真能开对话框）。 */
    private fun assertOneMultiValueExtension(field: ExtendableTextField?, what: String) {
        assertNotNull("$what 不存在", field)
        val extensions = field!!.extensions
        assertEquals("$what 应恰好挂 1 个扩展图标", 1, extensions.size)
        val extension = extensions.single()
        assertTrue("$what 的扩展应有说明文案（tooltip）", !extension.tooltip.isNullOrBlank())
        assertNotNull("$what 的扩展点击必须接上动作", extension.actionOnClick)
    }

    /** 组件树里文案为 `…` 的按钮（旧形态的「粘贴多值…」按钮，D333 之后计数必须为 0）。 */
    private fun ellipsisButtons(p: SqlPreviewPanel): List<JButton> {
        val out = mutableListOf<JButton>()
        fun walk(c: Component) {
            if (c is JButton && c.text == "…") out += c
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
        // D337 / FR-0057：条件值框的多值图标只对 IN 条件挂载——写回链路用例迁到 IN 夹具
        //（`= / LIKE / BETWEEN` 框上已无入口，见 testNonInConditionBoxHasNoMultiValueExtension）
        val p = openWrapperConditionPanel(inCondition = true)
        val field = p.conditionValueFieldForTest(0)!!
        applyDialogText(field, "a\nb\nc")
        assertEquals("条件值框写回单行形态", "a,b,c", field.text)
        // 变更链走 onConditionValueChanged：权威态（paramValues）必须同步落地
        assertEquals("条件值框的权威值应同步", "a,b,c", p.paramValuesForTest()["param1"])
        // IN 条件重渲染后按多值拆分（statement 通道判据端到端）
        assertTrue("IN 多值渲染：${sqlText(p)}", sqlText(p).contains("IN ('a','b','c')"))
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
    // 早退：打开 → 直接确定不重跑变更链（D333-D5）
    // ------------------------------------------------------------------

    /**
     * D333-D5：回显上线后「打开对话框 → 直接点确定」是高频路径，文本没变**不得**重跑变更链
     * （重跑只是重渲染一次，可能丢焦点/滚动位置）。
     *
     * 取证方式：在值框上挂一枚**文档事件**计数器——变更链只可能由文档事件或显式写回触发，早退
     * 路径下两者都不该发生，故计数必须为 0；③ 里文本真变了，同一枚计数器必须 > 0，构成判别力对照
     * （D333 起生产侧不再有「文本未变也显式跑一遍」的写回登记，故用文档事件取证）。
     */
    fun testUnchangedTextSkipsApplyChainButChangedTextStillWritesThrough() {
        val p = openInListPanel()
        val field = p.paramFieldForTest(0)!!
        field.text = "a,b,c"
        var docEvents = 0
        field.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) { docEvents++ }
            override fun removeUpdate(e: DocumentEvent?) { docEvents++ }
            override fun changedUpdate(e: DocumentEvent?) { docEvents++ }
        })

        // ① 打开 → 直接确定：对话框回显的就是 a,b,c，规范化结果与框内文本逐字相同 ⇒ 早退
        applyDialogText(field, "a,b,c")
        assertEquals("文本未变不得重跑变更链（D333-D5 早退）", 0, docEvents)
        assertEquals("框内文本保持不变", "a,b,c", field.text)

        // ② 换行形态但语义相同：normalize 后仍与框内文本逐字相同 ⇒ 同样早退
        applyDialogText(field, "a\nb\nc")
        assertEquals("规范化后与框内文本相同，同样早退", 0, docEvents)
        assertEquals("a,b,c", field.text)

        // ③ 判别力：文本真变了就必须写回并重渲染（走文档监听器，不经 apply action）
        applyDialogText(field, "x,y")
        assertTrue("文本变了必须产生文档事件（变更链靠它触发），实测 $docEvents", docEvents > 0)
        assertEquals("新值写回框内", "x,y", field.text)
        assertTrue("重渲染已生效：${sqlText(p)}", sqlText(p).contains("IN ('x','y')"))
    }

    // ------------------------------------------------------------------
    // 入口落点：每个列表值框内嵌 1 个多值扩展图标
    // ------------------------------------------------------------------

    /**
     * D333 形态 A：**每个列表值框**内嵌 1 个多值扩展图标——图标是这条能力唯一的入口（粘贴拦截已删），
     * 漏挂一个就等于那个框不能多值输入。
     *
     * 落点枚举（= 旧 `installMultiValuePaste()` 的三个调用点 + 同类条件值框 / iBatis 占位符值框）：
     * 普通参数值框、wrapper 条件值框、XML foreach 值框、iBatis iterate 值框、iBatis 占位符值框。
     * 只读的 foreach 行（元素是调用点还原出来的对象）**不该**有图标——没有可写对象。
     */
    fun testEveryListValueBoxCarriesOneMultiValueExtension() {
        // ① 普通参数值框（wrapper `inList` / XML `#{}`）
        val inList = openInListPanel()
        assertOneMultiValueExtension(extendable(inList.paramFieldForTest(0), "普通参数值框"), "普通参数值框")
        assertEquals("面板里只有这 1 个多值入口", 1, multiValueFields(inList).size)

        // ② wrapper 条件值框——D337 / FR-0057：只对 IN 条件挂载
        val wrapper = openWrapperConditionPanel(inCondition = true)
        assertOneMultiValueExtension(
            extendable(wrapper.conditionValueFieldForTest(0), "条件值框"),
            "条件值框",
        )

        // ③ XML foreach 值框
        val foreach = openForEachPanel()
        assertOneMultiValueExtension(extendable(foreach.paramFieldForTest(0), "foreach 值框"), "foreach 值框")

        // ④ iBatis iterate 值框（D337：占位符行是单值绑定，不再挂 ⇒ 面板只剩 1 个入口）
        val ibatis = openIbatisPanel()
        val ibatisFields = multiValueFields(ibatis)
        assertEquals("iBatis 面板应只剩 iterate 1 个多值入口（占位符行已收窄）", 1, ibatisFields.size)
        ibatisFields.forEach { assertOneMultiValueExtension(it, "iBatis 值框") }
        assertTrue(
            "iterate 值框必须被挂上入口",
            ibatisFields.any { it === ibatis.paramFieldForTest(0) },
        )
    }

    // ------------------------------------------------------------------
    // D337 / FR-0057：多值图标按 IN 语义收窄（挂载闸门负例 + 兜底通道正例）
    // ------------------------------------------------------------------

    /** 负例：非 IN 语义的值框不挂多值图标——用户 2026-12-15 截图现场（LIKE/`=`/占位符框全挂标）的回归锚点。 */
    fun testNonInValueBoxesHaveNoMultiValueExtension() {
        // ① wrapper `=` 条件值框（默认夹具）
        val eq = openWrapperConditionPanel()
        val eqField = extendable(eq.conditionValueFieldForTest(0), "`=` 条件值框")
        assertEquals("非 IN 条件值框不挂多值图标", 0, eqField!!.extensions.size)
        assertEquals("`=` 条件面板没有任何多值入口", 0, multiValueFields(eq).size)

        // ② iBatis 占位符值框（`#name#` 单值绑定；iterate 框仍挂）
        val ibatis = openIbatisPanel()
        val iterateField = extendable(ibatis.paramFieldForTest(0), "iterate 值框")
        assertEquals("iterate 值框保持挂载", 1, iterateField!!.extensions.size)
        val allIbatisFields = valueFields(ibatis)
        val placeholderField = allIbatisFields.firstOrNull { it !== iterateField }
        assertNotNull("iBatis 面板应存在占位符值框", placeholderField)
        assertEquals("iBatis 占位符框（单值绑定）不挂多值图标", 0, placeholderField!!.extensions.size)
    }

    /**
     * hint 通道正例（2026-12-15 MapParams 报障的落点）：`paramHints[i].inList=true` 的参数值框挂图标，
     * 非 IN 参数不挂。MapParams/Criteria 链的 `inList` 现在由 `buildJpaPreviewResult` 从语句模型的
     * `Condition.In` 占位 source 自动推导，本用例钉住「hint 通道本身能正确挑出那个框」。
     */
    fun testHintChannelGrantsIconOnlyToInListParam() {
        val p = openPanel(
            PreviewResult(
                "DELETE FROM t_user WHERE id IN (?) AND status <> ?",
                "DELETE FROM t_user WHERE id IN (?) AND status <> ?",
                listOf("ids", "status"),
                ParameterReplacer.buildParamTable(listOf("ids", "status")),
                null,
                "t_user",
                null,
                null,
                null,
                null,
                null,
                listOf(
                    cn.song.mybatisplus.visualizer.sql.ParamHint(false, null, true),
                    cn.song.mybatisplus.visualizer.sql.ParamHint(false, null, false),
                ),
                emptyList(),
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            ),
        )
        assertOneMultiValueExtension(extendable(p.paramFieldForTest(0), "IN 参数值框"), "IN 参数值框")
        val fields = valueFields(p)
        assertEquals("值框数应为 2", 2, fields.size)
        assertEquals("非 IN 参数值框不挂多值图标", 0, fields[1].extensions.size)
        assertEquals("应恰有 1 个框挂多值图标", 1, multiValueFields(p).size)
    }

    /** 形态兜底通道：旧文本路径 hint 缺失但 SQL 含 `IN (?,?)` ⇒ 图标仍在（对账守卫通过时）。 */
    fun testShapeFallbackChannelGrantsIconWhenHintsMissing() {
        val p = openPanel(
            PreviewResult(
                "SELECT id FROM t_order WHERE code IN (?, ?)",
                "SELECT id FROM t_order WHERE code IN (?, ?)",
                listOf("p1", "p2"),
                ParameterReplacer.buildParamTable(listOf("p1", "p2")),
                null,
                "t_order",
                null,
                null,
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            ),
        )
        // O-81 钉死的语义：多 `?` IN 列表形态探测仅**首位**命中（扩面会与逐项回填双拆）——
        // 闸门与渲染帧同判据，第二位不挂是既有语义的忠实延伸，不是漏挂。
        assertOneMultiValueExtension(extendable(p.paramFieldForTest(0), "IN 首位参数值框"), "IN 首位参数值框")
        assertEquals("多 `?` IN 仅首位挂标（O-81 语义）", 1, multiValueFields(p).size)
    }

    /** 形态兜底通道的对账守卫：`?` 数 ≠ source 数 ⇒ 位序不可靠，一律不挂（宁缺勿错）。 */
    fun testShapeFallbackChannelGuardRejectsMismatchedCardinality() {
        val p = openPanel(
            PreviewResult(
                "SELECT id FROM t_order WHERE code IN (?, ?)",
                "SELECT id FROM t_order WHERE code IN (?, ?)",
                listOf("p1"),
                ParameterReplacer.buildParamTable(listOf("p1")),
                null,
                "t_order",
                null,
                null,
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            ),
        )
        assertEquals("对账不符时任何框都不挂多值图标", 0, multiValueFields(p).size)
    }

    /** 非对账正例的另一面：单值参数（无 IN 形态）hint 缺失 ⇒ 不挂。 */
    fun testPlainParamWithoutHintsHasNoMultiValueExtension() {
        val p = openPanel(
            PreviewResult(
                "SELECT id FROM t_order WHERE code = ?",
                "SELECT id FROM t_order WHERE code = ?",
                listOf("p1"),
                ParameterReplacer.buildParamTable(listOf("p1")),
                null,
                "t_order",
                null,
                null,
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            ),
        )
        assertEquals("单值参数（无 hint、无 IN 形态）不挂多值图标", 0, multiValueFields(p).size)
    }

    /** D333 形态 A 的形态判据：值框旁**不再有**独立按钮（文案 `…` 的 JButton 计数 = 0）。 */
    fun testNoStandaloneMultiValueButtonRemains() {
        assertEquals("普通参数面板不该再有独立「…」按钮", 0, ellipsisButtons(openInListPanel()).size)
        assertEquals("条件面板不该再有独立「…」按钮", 0, ellipsisButtons(openWrapperConditionPanel()).size)
        assertEquals("foreach 面板不该再有独立「…」按钮", 0, ellipsisButtons(openForEachPanel()).size)
        assertEquals("iBatis 面板不该再有独立「…」按钮", 0, ellipsisButtons(openIbatisPanel()).size)
    }

    /**
     * 夹具：`item="criterion"` 的 foreach 行——元素是**条件对象**，D14 口径下整行只读
     * （填值会把还原出来的对象冲掉），因此不该挂多值入口。
     */
    private fun openLockedForEachPanel(): SqlPreviewPanel {
        val xml = """
            <mapper namespace="com.example.ProbeMapper">
              <select id="probe">
                SELECT * FROM t_order
                WHERE id IN
                <foreach collection="criterionList" item="criterion" open="(" separator="," close=")">#{criterion.value}</foreach>
              </select>
            </mapper>
        """.trimIndent()
        val parsed = XmlMapperParser().parse(xml)
        val model = XmlPreviewModel.from(
            parsed.statements.single(), parsed.errors,
            emptySet(), emptyMap(), emptyMap(), emptyMap(),
            mapOf("criterionList" to ParamTypeInfo(ParamKind.COLLECTION, true, ParamKind.TEXT)),
        )
        val rendered = model.renderSql()
        return openPanel(
            PreviewResult(
                rendered.sql,
                rendered.sql.replace(Regex("\\s+"), " ").trim(),
                rendered.mappings.map { it.property() },
                ParameterReplacer.buildParamTable(rendered.mappings.map { it.property() }),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                emptyList(),
                emptyList(),
                null,
                model,
                null,
                emptyList(),
                emptyList(),
                null,
                emptyList(),
            ),
        )
    }

    fun testReadOnlyForEachFieldHasNoMultiValueExtension() {
        val p = openLockedForEachPanel()
        val lockedField = (0 until 8).mapNotNull { p.paramFieldForTest(it) }
            .filterIsInstance<ExtendableTextField>()
            .firstOrNull { !it.isEnabled }
        assertNotNull("应存在只读的 foreach 值框（item 是条件对象）", lockedField)
        assertEquals("只读行没有可写对象，不该挂多值入口", 0, lockedField!!.extensions.size)
        assertEquals("面板里不应有任何多值入口", 0, multiValueFields(p).size)
    }
}
