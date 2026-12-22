package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.model.BatchColumn
import cn.song.mybatisplus.visualizer.model.FieldFillSimulation
import cn.song.mybatisplus.visualizer.model.ConditionView
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.sql.MultiValueInput
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer
import cn.song.mybatisplus.visualizer.sql.PlaceholderCardinality
import cn.song.mybatisplus.visualizer.sql.PreQuotedLiteral
import cn.song.mybatisplus.visualizer.sql.SqlDateLiteral
import cn.song.mybatisplus.visualizer.sql.RuntimeSlot
import cn.song.mybatisplus.visualizer.sql.RuntimeSlotValues
import cn.song.mybatisplus.visualizer.sql.SlotKind
import cn.song.mybatisplus.visualizer.sql.SlotValue
import cn.song.mybatisplus.visualizer.sql.SlotWarning
import cn.song.mybatisplus.visualizer.sql.ValueType
import cn.song.mybatisplus.visualizer.sql.placeholderPositions
import cn.song.mybatisplus.visualizer.util.CaseFormatUtil
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.ui.components.labels.LinkLabel
import cn.song.mybatisplus.visualizer.xml.ExprReason
import cn.song.mybatisplus.visualizer.xml.ExprSupport
import cn.song.mybatisplus.visualizer.xml.ConditionOutcome
import cn.song.mybatisplus.visualizer.xml.RenderedXmlSql
import cn.song.mybatisplus.visualizer.xml.XmlConditionView
import cn.song.mybatisplus.visualizer.xml.XmlForEachView
import cn.song.mybatisplus.visualizer.xml.ParamKind
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel
import cn.song.mybatisplus.visualizer.xml.ibatis.IbatisConditionRow
import cn.song.mybatisplus.visualizer.xml.ibatis.IbatisDollarRow
import cn.song.mybatisplus.visualizer.xml.ibatis.IbatisIterateRow
import cn.song.mybatisplus.visualizer.xml.ibatis.IbatisParamModel
import cn.song.mybatisplus.visualizer.xml.ibatis.IbatisPlaceholderRow
import com.intellij.icons.AllIcons
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.fields.ExtendableTextComponent
import com.intellij.ui.components.fields.ExtendableTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.FlowLayout
import kotlin.math.max
import java.awt.Insets
import java.awt.FontMetrics
import javax.swing.border.Border
import javax.swing.AbstractButton
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.NOTIFICATION_GROUP_ID
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.presetSectionCollapsed
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.SCHEME_ROW_NAME
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.BIND_STATE_ROW_NAME
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.BIND_STATE_LABEL_NAME
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.BIND_STATE_SHOW_CONSOLE_NAME
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.SNAPSHOT_CHK
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.SNAPSHOT_CHK_BASE
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.SNAPSHOT_FNULL
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.SNAPSHOT_FEV
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.PROP_TOGGLE_ID
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.PROP_LABEL_FULL_TEXT
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.PROP_FIELD_SOURCE
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.PROP_FOREACH_NULL
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.NUMBER_REGEX
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.DATE_REGEX
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.PARAM_WARN_MARK
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.PARAM_WARN_FOREGROUND
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.COLLECTION_NAME_EXCEPTIONS
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.MIN_CHECKBOX_TEXT_WIDTH
import cn.song.mybatisplus.visualizer.history.SqlHistoryEntry
import cn.song.mybatisplus.visualizer.history.SqlHistoryManager
import cn.song.mybatisplus.visualizer.model.wrapperFlagOutcome
import cn.song.mybatisplus.visualizer.model.wrapperFlagOutcomeText
import cn.song.mybatisplus.visualizer.model.wrapperFlagOutcomeTooltip

// T-M53-II（2026-10-10）：以下为 SqlPreviewPanel 的「参数面板构建、方案/历史与参数值回填渲染」内聚成员，
// 以同包扩展函数形式搬出——方法体逐字符搬运，被触及的私有成员已按需放宽为 internal。

/** UI-006: keep the safety explanation visible, including unbroken identifiers in errors. */
private fun fieldFillText(text: String, font: java.awt.Font, limitPx: Int = JBUI.scale(260)): String {
    val metrics = javax.swing.JLabel().getFontMetrics(font)
    val limit = limitPx
    val lines = mutableListOf<String>()
    var line = StringBuilder()
    for (character in text) {
        if (character == '\n' || (line.isNotEmpty() && metrics.stringWidth(line.toString() + character) > limit)) {
            lines += line.toString()
            line = StringBuilder()
        }
        if (character != '\n') line.append(character)
    }
    lines += line.toString()
    return "<html>" + lines.joinToString("<br>") {
        it.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    } + "</html>"
}

/** 名称单元：字段名/复选框 + [fill=...] 角标同一行（角标不再单独占一行）。 */
private fun fieldFillNameCell(name: JComponent, fill: String): JBPanel<JBPanel<*>> =
    JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
        alignmentX = java.awt.Component.LEFT_ALIGNMENT
        add(name)
        add(JBLabel("[fill=$fill]").apply {
            toolTipText = MpSqlVisualizerBundle.message("fieldFill.simulation.annotation.tooltip")
        })
    }

/** Wrap the control in the same left-anchored row geometry as the other BoxLayout children. */
private fun fieldFillRow(control: JComponent): JBPanel<JBPanel<*>> =
    JBPanel<JBPanel<*>>(BorderLayout()).apply {
        alignmentX = java.awt.Component.LEFT_ALIGNMENT
        border = JBUI.Borders.empty(4, 16, 4, 8)
        add(control, BorderLayout.WEST)
    }

/** Actual 的无类型裸列表不是 SQL 字面量；展示脱敏时隐藏整段，不尝试逐值解析。 */
private fun shardingRouteDisplayText(actual: String): String =
    if (PluginSettings.getInstance().state.displayMaskEnabled) {
        MpSqlVisualizerBundle.message("log.preview.shardingRoutesMasked")
    } else actual

/** 就地替换现有文本，清掉选区；不重建参数区、不改原始条目或预览模型。 */
internal fun SqlPreviewPanel.refreshShardingRouteDisplay() {
    val actual = current?.actualSql ?: return
    val display = shardingRouteDisplayText(actual)
    UIUtil.uiTraverser(paramPanel).filter(javax.swing.JTextArea::class.java).forEach { text ->
        if (text.name == "shardingActualSqlText") {
            text.text = display
            text.caretPosition = 0
            text.toolTipText = null
        }
    }
}

internal fun SqlPreviewPanel.rebuildLeftPanel(result: PreviewResult) {
    resetFieldFillSimulation()
    fieldFillPreview = result
    fieldFillFields.clear()
    fieldFillNormalFields.clear()
    fieldFillSimulationComponents.clear()
    fieldFillCheckBox = null
    fieldFillStatus = null
    impactResultLabel = null
    paramPanel.removeAll()
    paramFields.clear()
    paramWarnLabels.clear()
    // T-ParamNameTruncation：标签/复选框截断态登记随本轮重建清场（控件引用不能跨预览复用）
    paramLabelRefs.clear()
    paramCheckRefs.clear()
    // T-RuntimeSlotFill 券 C：占位行随本轮重建清场（控件引用不能跨预览复用）
    runtimeSlotRows.clear()
    runtimeSlotWarningLabel = null
    conditionCheckBoxes.clear()
        conditionOutcomeLabels.clear()
    xmlConditionOutcomeLabels.clear()
    conditionValueFields.clear()
    batchCheckBoxes.clear()
    xmlForEachNullBoxes.clear()
    xmlForEachValueFields.clear()
    xmlForEachInertLabels.clear()
    // T-M26.3：按钮随场景重建（标题行右侧）——先清空上次场景的残留引用
    toggleSelectButton = null
    // D322：作用域复选框同口径随场景重建（上次场景有固定条件、这次没有 ⇒ 不能残留引用）
    fixedScopeCheckBox = null
    clearButton = null
    batchToggleSelectButton = null
    batchClearButton = null
    val views = result.previewModel?.conditionViews.orEmpty()
    val batchModel = result.batchModel
    // R22 T-04：先算 hasParams——方案行插在首个早退之后，xml 无控件早退场景必须覆盖
    // （xml 无控件时无参数可存召回，不插方案行，避免「方案下拉 + 无参数提示」同屏）
    val xmlModelForSchemeRow = result.xmlModel
    val xmlHasControls = xmlModelForSchemeRow != null &&
        (xmlModelForSchemeRow.conditionViews.isNotEmpty() || xmlModelForSchemeRow.forEachViews.isNotEmpty())

    // UI-008：沿用参数预设的标准折叠件，放在早退之前，无参数或歧义条目也能看路由。
    result.actualSql?.takeIf { it.isNotBlank() }?.let { actual ->
        val display = shardingRouteDisplayText(actual)
        val text = javax.swing.JTextArea(display, display.lineSequence().count().coerceIn(2, 6), 24).apply {
            name = "shardingActualSqlText"
            isEditable = false
            lineWrap = true
            wrapStyleWord = false
            caretPosition = 0
        }
        paramPanel.add(CollapsibleSection(
            MpSqlVisualizerBundle.message("log.preview.shardingRoutes"),
            false,
            com.intellij.ui.components.JBScrollPane(text),
        ).apply {
            name = "shardingActualSqlFold"
            alignmentX = java.awt.Component.LEFT_ALIGNMENT
        })
    }

    if (views.isEmpty() && result.unresolvedParams.isEmpty() && batchModel == null && !xmlHasControls &&
        result.runtimeSlots.isEmpty() && result.ibatisParamModel?.hasControls != true
    ) {
        // T-DevAcceptFix ①：绑定指示行已迁顶部常驻行——无参数早退不再重复建行
        paramPanel.add(JBLabel(MpSqlVisualizerBundle.message("panel.param.none")).apply {
            border = JBUI.Borders.empty(6, 8)
        })
        paramPanel.revalidate()
        paramPanel.repaint()
        return
    }

    // R22 T-04：方案行（设计定稿位置——首个早退之后、batchModel 分支之前）
    paramPanel.add(buildSchemeRow())

    // D337 / FR-0057（T-MultiValueGate）：本轮具备**多值消费语义**的 source 集合——值框上的
    // 「编辑多个值」图标（installMultiValueExtension）只对这些框挂载。判据 = 渲染层真的会拆：
    // IN 参数（hint 通道 / 形态兜底通道）、XML foreach、iBatis iterate（后两类自有展开链，恒入集）。
    // 计算放重建帧最前（先于任何行构建），所有分支共用；渲染链零改动，纯入口收窄。
    multiValueSources = multiValueSourcesOf(result)

    // T-M23-04：批量列级勾选（toggle 列：复选框 + 值输入框，勾选决定列是否进入 SQL；
    // fixed 列：仅值输入框，恒参与）——与动态条件区互斥（批量预览无 conditionViews）
    // T-M23.2（用户要求）：参数可选场景必须有【全选/全不选】按钮（标题行右侧，T-M26.3 回归）
    if (batchModel != null) {
        paramPanel.add(batchSectionHeader())
        if (batchModel.toggleColumns.any { it.fill != null && it.fill != "DEFAULT" }) {
            fieldFillCheckBox = JCheckBox(MpSqlVisualizerBundle.message("fieldFill.simulation.enabled"), false).apply {
                name = "fieldFillEnabled"
                text = fieldFillText(text, font)
                toolTipText = MpSqlVisualizerBundle.message("fieldFill.simulation.enabled.tooltip")
                addActionListener {
                    fieldFillEnabled = isSelected
                    applyFieldFillSimulationVisibility()
                    renderSql()
                }
            }
            paramPanel.add(fieldFillRow(fieldFillCheckBox!!))
            fieldFillStatus = JBLabel(MpSqlVisualizerBundle.message("fieldFill.simulation.status")).apply {
                name = "fieldFillStatus"
                toolTipText = text
                text = fieldFillText(text, font)
                foreground = UIUtil.getContextHelpForeground()
            }
            paramPanel.add(fieldFillRow(fieldFillStatus!!))
        }
        // T-M26.3：fixed 列标签参与列宽统一（toggle 列复选框文本独立截断上限）
        val labelWidth = labelColumnWidth(batchModel.fixedColumns.map { "#${it.source}" })
        batchModel.toggleColumns.forEach { paramPanel.add(buildBatchColumnRow(it, isToggle = true)) }
        batchModel.fixedColumns.forEach { paramPanel.add(buildBatchColumnRow(it, isToggle = false, labelWidth)) }
        // BoxLayout aligns all direct children on a common X anchor; do not mix centered panels
        // with standalone LEFT-aligned labels/check boxes (the cause of the shifted safety switch).
        paramPanel.components.filterIsInstance<JComponent>().forEach {
            it.alignmentX = java.awt.Component.LEFT_ALIGNMENT
        }
        // showResult 在构建控件前召回普通参数；模拟值须等新预览复位、输入框建好后，
        // 才从参数预设缓存恢复，不从 SQL 历史回落恢复。
        if (paramHistoryCache.isCurrentGeneration()) {
            historyCacheKey()
                ?.let { paramHistoryCache.recall(it) ?: paramHistoryCache.recallRecent(it) }
                ?.forEach { (key, value) ->
                if (key.startsWith(FieldFillSimulation.SNAPSHOT_PREFIX)) {
                    fieldFillFields[key.removePrefix(FieldFillSimulation.SNAPSHOT_PREFIX)]?.text = value
                }
            }
        }
        paramPanel.revalidate()
        paramPanel.repaint()
        return
    }

    // T-M24-04：XML 预览左栏——动态条件开关 + foreach 次数/null + 参数值输入
    // T-M26.4：bind 分区已删除——bind 求值结果由「参数」区回显（输入覆盖、清空恢复自动值）
    val xmlModel = result.xmlModel
    if (xmlModel != null) {
        val hasControls = xmlModel.conditionViews.isNotEmpty() || xmlModel.forEachViews.isNotEmpty()
        if (!hasControls && result.unresolvedParams.isEmpty()) {
            paramPanel.add(JBLabel(MpSqlVisualizerBundle.message("panel.param.none")).apply {
                border = JBUI.Borders.empty(6, 8)
            })
            paramPanel.revalidate()
            paramPanel.repaint()
            return
        }
        // #{} 参数值输入（T-M25.4：foreach 展开项不再单独建行——集合值由 foreach 输入框统一回填）
        val ordinarySources = result.unresolvedParams.distinct().filter { !it.startsWith("__frch_") }
        // D11：MBG 注入时占位符来源全是 `__frch_criterion_N.*`，上面那步会把它们全滤掉——
        // 左栏因此没有可填行。这里按真实占位键补行，标签用该 Criterion 的条件文本。
        val mbgRows = mbgParamRows(result, xmlModel)
        // T-M26.3：两列行标签列宽统一（foreach/参数按最长可见标签自适应 140~260）
        // T-M26.5：foreach 行标签即集合表达式（分区标题已含「foreach 集合」语义）
        // T-LabelInset：foreach 行的标签带左缩进边框（见 buildXmlForEachRow），预算必须把该内边距
        // 算进去——否则最宽的标签恰好差这一截、被 Swing 截尾成 `criteria.crit...`；其余行无边框补 0。
        val foreachInset = borderLeftInsetPx(indentedLabelBorder())
        val labelRows = xmlModel.forEachViews.map { it.collectionExpr to foreachInset } +
            ordinarySources.map { "#$it" to 0 } +
            mbgRows.map { it.second to 0 }
        val labelWidth = labelColumnWidth(labelRows.map { it.first }, labelRows.map { it.second })
        if (xmlModel.conditionViews.isNotEmpty()) {
            paramPanel.add(conditionSectionHeader())
            xmlModel.conditionViews.forEach { paramPanel.add(buildXmlConditionRow(it)) }
        }
        if (xmlModel.forEachViews.isNotEmpty()) {
            paramPanel.add(sectionHeaderRow(MpSqlVisualizerBundle.message("panel.xml.foreach.section")))
            xmlModel.forEachViews.forEach {
                paramPanel.add(
                    buildXmlForEachRow(it, labelWidth, xmlModel.collectionElements[it.collectionExpr]?.size),
                )
            }
        }
        if (ordinarySources.isNotEmpty() || mbgRows.isNotEmpty()) {
            if (hasControls) paramPanel.add(sectionHeaderRow(MpSqlVisualizerBundle.message("panel.param.section")))
            if (mbgRows.isNotEmpty()) {
                // D11b：这一区的行名取自条件文本，但「怎么填」不看提示猜不出来——给一行常驻说明。
                paramPanel.add(
                    JBLabel(MpSqlVisualizerBundle.message("panel.param.mbg.hint")).apply {
                        foreground = PARAM_WARN_FOREGROUND
                        border = JBUI.Borders.empty(0, 10, 2, 8)
                    },
                )
            }
            ordinarySources.forEach { paramPanel.add(buildParamRow(it, labelWidth)) }
            mbgRows.forEach { (source, label) ->
                paramPanel.add(
                    buildParamRow(source, labelWidth, label, MpSqlVisualizerBundle.message("panel.param.mbg.tooltip")),
                )
            }
        }
        paramPanel.revalidate()
        paramPanel.repaint()
        return
    }

    // T-Ibatis2Gap 券 A：iBatis 预览左栏——条件开关行（勾选 = Map 放 key）+ iterate 值列表行 +
    // 占位符/$ 直替值行。行清单来自 [IbatisParamModel]（基线 SQL 里没有 `?` 也照建——这正是
    // 「参数没识别」的正解：让用户看见语句需要哪些参数、能填值）；勾选/输入变更走 renderSql
    // 的 rerender 回调分支模型级重渲染。
    val ibatisModel = result.ibatisParamModel
    if (ibatisModel != null) {
        if (!ibatisModel.hasControls && result.unresolvedParams.isEmpty()) {
            paramPanel.add(JBLabel(MpSqlVisualizerBundle.message("panel.param.none")).apply {
                border = JBUI.Borders.empty(6, 8)
            })
            paramPanel.revalidate()
            paramPanel.repaint()
            return
        }
        // T-LabelInset：iterate 行与 `$` 直替行的标签带左缩进边框（见 buildIbatisIterateRow /
        // buildIbatisDollarRow），预算必须计入该内边距——否则最宽的那条标签被 Swing 截尾；
        // 占位符行 / 条件行无边框，补 0。
        val ibatisInset = borderLeftInsetPx(indentedLabelBorder())
        val labelRows = ibatisModel.placeholderRows.map { "#${it.name}" to 0 } +
            ibatisModel.dollarRows.map { "$${it.name}\$" to ibatisInset } +
            ibatisModel.iterateRows.map { "iterate: ${it.property}" to ibatisInset } +
            ibatisModel.conditionRows.map { ibatisModel.labelOf(it) to 0 }
        val labelWidth = labelColumnWidth(labelRows.map { it.first }, labelRows.map { it.second })
        val hasIbatisControls = ibatisModel.hasControls
        if (ibatisModel.conditionRows.isNotEmpty()) {
            paramPanel.add(conditionSectionHeader())
            ibatisModel.conditionRows.forEach { paramPanel.add(buildIbatisConditionRow(it, ibatisModel)) }
        }
        if (ibatisModel.iterateRows.isNotEmpty()) {
            paramPanel.add(sectionHeaderRow(MpSqlVisualizerBundle.message("panel.ibatis.iterate.section")))
            ibatisModel.iterateRows.forEach { paramPanel.add(buildIbatisIterateRow(it, labelWidth)) }
        }
        val coveredSources = ibatisModel.placeholderRows.map { it.name }.toSet() +
            ibatisModel.dollarRows.map { it.name }.toSet()
        if (ibatisModel.placeholderRows.isNotEmpty() || ibatisModel.dollarRows.isNotEmpty()) {
            if (hasIbatisControls) paramPanel.add(sectionHeaderRow(MpSqlVisualizerBundle.message("panel.param.section")))
            ibatisModel.placeholderRows.forEach { paramPanel.add(buildIbatisPlaceholderRow(it, labelWidth)) }
            ibatisModel.dollarRows.forEach { paramPanel.add(buildIbatisDollarRow(it, labelWidth)) }
        }
        // 手写 `?` 且无 parameterMap：参数名按 paramN 兜底（与既有口径一致），补普通参数行
        val fallbackSources = result.unresolvedParams.distinct().filter { it !in coveredSources }
        if (fallbackSources.isNotEmpty()) {
            if (hasIbatisControls) paramPanel.add(sectionHeaderRow(MpSqlVisualizerBundle.message("panel.param.section")))
            fallbackSources.forEach { paramPanel.add(buildParamRow(it, labelWidth)) }
        }
        paramPanel.revalidate()
        paramPanel.repaint()
        return
    }

    val viewSources = views.flatMap { it.valueSources }.toSet()
    // 普通参数行：未解析参数中不属于任何动态条件值输入框的来源（去重，同一 source 共享一个输入框）
    val ordinarySources = result.unresolvedParams.distinct().filter { it !in viewSources }
    val labelWidth = labelColumnWidth(ordinarySources.map { "#$it" })
    if (views.isNotEmpty()) {
        paramPanel.add(conditionSectionHeader())
        views.forEach { paramPanel.add(buildConditionRow(it)) }
    }
    if (ordinarySources.isNotEmpty()) {
        if (views.isNotEmpty()) paramPanel.add(sectionHeaderRow(MpSqlVisualizerBundle.message("panel.param.section")))
        ordinarySources.forEach { paramPanel.add(buildParamRow(it, labelWidth)) }
    }
    // T-JpaParamOrder F5：同名参数多次 setParameter 轻提示（JPA 覆盖语义，运行时以最后一次
    // 为准）——帮用户发现自身代码的写重；灰字注记行，不发通知、不弹窗
    if (result.duplicateParamNames.isNotEmpty()) {
        paramPanel.add(
            JBLabel(
                MpSqlVisualizerBundle.message(
                    "panel.param.duplicate.note",
                    result.duplicateParamNames.sorted().joinToString(", "),
                ),
            ).apply {
                foreground = JBColor.GRAY
                border = JBUI.Borders.empty(0, 8, 2, 8)
            },
        )
    }
    // T-RuntimeSlotFill 券 C：运行期占位（拼接片段的运行时值）——每个占位一行，控件按 kind。
    // 只在 [PreviewResult.runtimeSlots] 非空时出现；无占位时参数区与改动前逐字节相同（零变化）。
    if (result.runtimeSlots.isNotEmpty()) {
        paramPanel.add(runtimeSlotSectionHeader())
        result.runtimeSlots.forEachIndexed { index, slot ->
            paramPanel.add(buildRuntimeSlotRow(slot, index + 1))
        }
        // 券 B 的拒绝/风险必须可见（%s 计数不符 / 展开形态未知 / 方言不支持布尔 等）
        runtimeSlotWarningLabel = JBLabel().apply {
            name = RUNTIME_SLOT_WARNING_NAME
            foreground = PARAM_WARN_FOREGROUND
            isVisible = false
            border = JBUI.Borders.empty(0, 8, 4, 8)
        }
        paramPanel.add(runtimeSlotWarningLabel!!)
        refreshRuntimeSlotWarningLabel()
    }
    paramPanel.revalidate()
    paramPanel.repaint()
}

// ------------------------------------------------------------------
// R22 T-04：命名方案下拉 + 管理对话框接入（设计定稿：方案行 / 防串桶 / 对话框回调）
// ------------------------------------------------------------------

/**
 * R22 T-04：方案行——「预设: [下拉] [管理预设…]」（compactButton 同字号，非自创形态）。
 * 下拉项为原始方案名（默认方案 = 空串内部名），显示名经 bundle 本地化
 * （默认方案显示名与用户命名可撞名，故渲染器映射而非直接用显示名作条目）。
 * O-88：整行收进平台标准折叠件 [CollapsibleSection]（P4c 起；原 `HideableTitledPanel` 243 弃用），标题复用 `panel.scheme.label`，
 * 缺省折叠（20261006 T-DevAcceptFix 验收反馈：预设低频，默认不占竖向空间）；折叠时内容区
 * setVisible(false) 不占竖向空间。折叠态存静态字段（[presetSectionCollapsed]，
 * 跨预览重建且跨面板实例保留、不持久化）。
 */

internal fun SqlPreviewPanel.buildSchemeRow(): JComponent {
    // O-88：懒惰捕获——上一份折叠件实例若被用户点标题折叠过，先回写静态字段再重建
    // （CollapsibleSection 未挂状态监听器；摘除后实例仍持有最后视觉态，clear/rebuild 均不丢）
    presetFold?.let { presetSectionCollapsed = !it.isExpanded }
    val combo = JComboBox<String>()
    schemeCombo = combo
    // P4c：`SimpleListCellRenderer.create(Customizer)` 263 弃用 → 平台指定的 DSL 渲染器
    // `textListCellRenderer`（243/253/263 三版本均在，非弃用）。取值可能为 null（无选中项），
    // 故类型参数取 `String?`，与旧 customizer 的 `value ?: DEFAULT` 同口径。
    combo.renderer = com.intellij.ui.dsl.listCellRenderer.textListCellRenderer<String?> {
        displaySchemeName(it ?: ParamHistoryCache.DEFAULT_SCHEME)
    }
    combo.addActionListener {
        if (schemeSyncingCombo) return@addActionListener
        val raw = combo.selectedItem as? String ?: return@addActionListener
        if (raw != paramHistoryCache.activeSchemeFor(historyCacheKey())) switchToScheme(raw)
    }
    syncSchemeCombo()
    val manageButton = compactButton(MpSqlVisualizerBundle.message("panel.scheme.manage")) {
        openSchemeManagerDialog()
    }
    val schemeRow = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 6)).apply {
        name = SCHEME_ROW_NAME
        add(JBLabel(MpSqlVisualizerBundle.message("panel.scheme.label")))
        add(combo)
        add(manageButton)
        border = JBUI.Borders.empty(0, 8, 2, 8)
    }
    // O-88：adjustWindow=false——预览面板嵌在弹窗/工具窗内容区，折叠/展开不得调整窗口尺寸
    // （[CollapsibleSection] 的 DSL 折叠行 packWindowHeight 缺省 false，等价于原 adjustWindow=false）
    return CollapsibleSection(
        MpSqlVisualizerBundle.message("panel.scheme.label"),
        !presetSectionCollapsed,
        schemeRow,
    ).also { presetFold = it }
}

/** R22 T-04：按 cache 当前态重建下拉模型与选中项（程序化填充，抑制切换语义）。
 *  T-DevAcceptFix2 ①（20261006 第二轮验收）：名单与选中项均**按当前方法/SQL 键**取——
 *  每个方法只列自己的预设（`schemeNamesFor(key)`），激活态取该键的指针（`activeSchemeFor(key)`）。 */

internal fun SqlPreviewPanel.syncSchemeCombo() {
    val combo = schemeCombo ?: return
    schemeSyncingCombo = true
    try {
        val key = historyCacheKey()
        val model = DefaultComboBoxModel<String>()
        model.addElement(ParamHistoryCache.DEFAULT_SCHEME)
        paramHistoryCache.schemeNamesFor(key).forEach { model.addElement(it) }
        val active = paramHistoryCache.activeSchemeFor(key)
        // T-PresetMethodBinding：同一方法改了 SQL 后，该方案在新键下没有快照（靠最近键指针回落），
        // 名单按键过滤会漏掉它，而激活态仍是它——补进名单，避免「下拉看不到却显示选中」。
        if (active != ParamHistoryCache.DEFAULT_SCHEME && model.getIndexOf(active) < 0) {
            model.addElement(active)
        }
        combo.model = model
        combo.selectedItem = active
        lastShownActiveScheme = active
    } finally {
        schemeSyncingCombo = false
    }
}

// ------------------------------------------------------------------
// O-95 T-PreviewEdtGuard S3：绑定数据源常驻指示行
//（T-DevAcceptFix ①：迁顶栏「更多」按钮下方右对齐常驻行，原参数区预设行之下位置废止）
// ------------------------------------------------------------------

/**
 * S3 指示行数据源名（null = 未绑定/取不到）。测试缝优先——无 Database 插件的 headless
 * 用例经 [bindStateNameProvider] 构造绑定态；生产走 [cn.song.mybatisplus.visualizer.execute.DataSourceSelector.boundConsoleDataSourceName]
 * （T-ConsoleDbContext 同源链：共享/已备控制台 + isValid 先探 + DBN 取名，全程 fail-closed）。
 */

internal fun SqlPreviewPanel.boundDataSourceNameForDisplay(): String? =
    bindStateNameProvider?.invoke()
        ?: runCatching {
            cn.song.mybatisplus.visualizer.execute.DataSourceSelector.boundConsoleDataSourceName()
        }.getOrNull()

/**
 * O-96 T-PreviewBindAssociation S1：last-used 记忆回退取名（指示行第二优先级——无活控制台时，
 * 经 [cn.song.mybatisplus.visualizer.execute.DataSourceSelector.rememberedDataSourceName] 按
 * T-SI-02 同一口径（UUID→名唯一→歧义弃）解析在籍数据源名；只读，歧义不清记忆不弹窗）。
 * project 为 null（无项目上下文）或解析异常 → null，回落未绑定。
 */

internal fun SqlPreviewPanel.rememberedDataSourceNameForDisplay(): String? {
    val proj = project ?: return null
    return runCatching {
        cn.song.mybatisplus.visualizer.execute.DataSourceSelector
            .rememberedDataSourceName(proj, sourceModuleKey)
    }.getOrNull()
}

/**
 * T-ModuleScopedLastUsed W3：本次显示的记忆名来自**模块级**还是**项目级兜底**。
 *
 * **判据必须是「模块级键本身有没有值」**，不能比较两个解析结果——沙盒验收实测到的缺陷：
 * `lastUsedRunner(proj, moduleKey)` 在模块级为空时会**回落项目级**，于是
 * `scoped == projectLevel` 恒成立，只有项目级记忆时也被误判成「本模块上次使用」
 * （真机实际状态：workspace.xml 只有 `mpsql.visualizer.last.runner`，无模块级键，
 * 灰字却显示「数据源（本模块上次使用）」）。
 *
 * 正确做法：直接读模块级那一层的原始键（[DataSourceSelector.LastUsedKeys]），有值才算模块级。
 * 只读、零副作用；仅用于文案限定词，不参与取源决策。
 */
internal fun SqlPreviewPanel.rememberedIsModuleScoped(): Boolean {
    val proj = project ?: return false
    val moduleKey = sourceModuleKey?.takeIf { it.isNotBlank() } ?: return false
    return runCatching {
        val pc = com.intellij.ide.util.PropertiesComponent.getInstance(proj)
        val keys = cn.song.mybatisplus.visualizer.execute.DataSourceSelector.LastUsedKeys
        val id = pc.getValue(keys.dataSourceIdKey(moduleKey))
        val name = pc.getValue(keys.displayNameKey(moduleKey))
        !id.isNullOrBlank() || !name.isNullOrBlank()
    }.getOrDefault(false)
}

/**
 * S3 指示行文案（O-96 S1 升级为三级）：活控制台绑定=「已绑定：<源名>」（panel.bindstate.bound，
 * 数据源名与 R33 结构化视图头部同源）；无活控制台但 last-used 记忆命中在籍数据源=
 * 「关联（上次使用）：<源名>」（panel.bindstate.associated——S2 证伪定案：EXPLAIN 直送通道
 * 走 selectAndExecute 不做记忆静默复用，与主执行链 prepareConsole 非严格同源，故记忆态
 * 文案区分，不冒称「已绑定」）；两者皆无=「未绑定数据源（在控制台执行一次查询即可绑定）」
 * （panel.bindstate.unbound，与 R33 回退通知同源文案族）。
 */

internal fun SqlPreviewPanel.bindStateText(): String {
    val name = boundDataSourceNameForDisplay()
    if (name != null) return MpSqlVisualizerBundle.message("panel.bindstate.bound", name)
    val remembered = rememberedDataSourceNameForDisplay()
    if (remembered != null) {
        // T-ModuleScopedLastUsed W3：模块级命中与项目级兜底文案区分（只改括号内限定词，
        // 不新增控件——W12 定案自研换源 UI 已全部退役）。
        val key = if (rememberedIsModuleScoped()) {
            "panel.bindstate.associatedModule"
        } else {
            "panel.bindstate.associated"
        }
        return MpSqlVisualizerBundle.message(key, remembered)
    }
    return MpSqlVisualizerBundle.message("panel.bindstate.unbound")
}

/**
 * S3 指示行（灰字文本行，D2=A 定案——轻量形态禁自创图形）：contextHelp 灰字与同面板
 * 既有灰字形态一致（degradation 提示行同款 UIUtil.getContextHelpForeground）。
 *
 * T-DevAcceptFix ①（20261006 验收）：容器改**顶栏「更多」按钮下方右对齐**常驻薄行
 * （FlowLayout.RIGHT，右缘边距与工具栏 8px 对齐）——与右侧内嵌控制台头部数据源显示相邻，
 * 不再挂在参数区预设行之下；init 一次构建，刷新仍走 [refreshBindStateRow] 单点收口。
 */

/**
 * 指示行（S3 三级文案 / O-96）。
 *
 * T-ExplainFailUx W2（2026-10-24）：曾在此升级为自研「数据源下拉」。
 * **T-ExplainSwitchNative W5/W12（同日修订）**：自研下拉被用户否决——「我希望选的优先是 idea
 * 原生的」；后续实测进一步定案（图三）：**平台原生工具栏自带 `Data Sources` 菜单**
 * （Detach Data Source + 全部源）就是理想形态，且平台 `getForcedDataSourceForExec` 的关联
 * 无公开清除 API，插件自建入口第二次起必被短路成单源。故本轮**彻底撤掉自研换源 UI**：
 * 指示行只保留纯文本三级文案（[bindStateText]），换源一律走右侧控制台头部的原生工具栏。
 *
 * **插件不可用（硬约束，W2 纪律沿用）**：社区版无 Database 插件时指示行仍为纯文本、不渲染任何
 * 控件、不报错、不弹提示（本轮撤掉按钮后该约束天然满足）。
 */
internal fun SqlPreviewPanel.buildBindStateRow(): JComponent {
    val label = JBLabel(bindStateText()).apply {
        name = BIND_STATE_LABEL_NAME
        foreground = UIUtil.getContextHelpForeground()
    }
    bindStateLabel = label
    // T-PreviewExecWriteDefer：惰性口径（默认）下预览打开不准备控制台——那一步会写带方言映射的
    // `mpsql-exec.sql`，平台为「语言替换」重算并推文件属性 ⇒ 工程短暂进 dumb。但用户要「先看控制台 /
    // 先换数据源」时得有入口：这里给一个**只准备控制台、不执行**的链接。控制台出现后换源仍走它自带的
    // Data Sources 菜单（与 T-ExplainSwitchNative W12 定案一致：**不自建换源 UI**）。
    val showConsoleLink = LinkLabel<Any>(
        MpSqlVisualizerBundle.message("panel.console.show"), null,
    ) { _, _ ->
        // T-ConsoleHintUx：这是**用户显式**要控制台，没挂上必须出声（未绑定数据源时给一次轻提示）；
        // 其余调用方（预览打开的 eager 预热 / 失联恢复）保持静默，故只有这里传 surfaceFailure。
        prepareDefaultConsole(surfaceFailure = true)
        refreshBindStateRow()
    }.apply {
        name = BIND_STATE_SHOW_CONSOLE_NAME
        toolTipText = MpSqlVisualizerBundle.message("panel.console.show.tip")
    }
    bindStateShowConsoleLink = showConsoleLink
    return JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 8, 2)).apply {
        name = BIND_STATE_ROW_NAME
        add(label)
        add(showConsoleLink)
        // T-ExplainSwitchNative W12（2026-10-24 用户实测三图）：
        // 图三证明**平台原生工具栏自带 `Data Sources` 菜单**（含 Detach Data Source + 全部源），
        // 那才是「切换数据源」的正确形态。插件侧自建入口（W2 下拉 / W5 链接）已被用户否决；
        // 且平台 `getForcedDataSourceForExec` 的关联无公开清除 API，自建入口做不到与原生一致
        // ——故**撤掉自研入口**，换源一律走原生工具栏（右侧控制台头部）的 Data Sources 菜单。
        border = JBUI.Borders.empty(0, 8, 2, 8)
    }
}

/**
 * S3 绑定态刷新：renderSql 尾部单点收口（循 R30 条件探镜「零监听器」口径——控制台上下文
 * 变更链〔attach/reuse/clearPrepared〕的既有 post-attach 渲染/清空路径都会走 renderSql，
 * 不另立监听器；纯文本读，write-safe 闸重投递亦无副作用）。
 */

internal fun SqlPreviewPanel.refreshBindStateRow() {
    val label = bindStateLabel ?: return
    label.text = bindStateText()
    // 惰性口径下、控制台还没挂上时给「显示执行控制台」入口；挂上后（或 eager 口径）隐藏
    bindStateShowConsoleLink?.isVisible = PreviewConsoleEager.showShowConsoleEntry() && !consoleAttachedToMe()
}

/**
 * R22 T-04：切换方案（下拉/对话框回调共用）——清态 → [ParamHistoryCache.switchScheme] →
 * [recallFromHistory]。清场含可见字段文本与勾选框视觉态（新方案快照未覆盖的键不得残留旧值）；
 * 末尾无条件 renderSql：召回未命中时 SQL 也必须反映清空后的参数态。
 */

internal fun SqlPreviewPanel.switchToScheme(name: String) {
    clearParamStateForSchemeSwitch()
    val key = historyCacheKey()
    if (key != null) paramHistoryCache.switchScheme(name, key)
    lastShownActiveScheme = name
    recallFromHistory()
    renderSql()
}

/** R22 T-04：方案切换清场（等价 clearStateForTest 的状态面 + 可见组件视觉态回默认）。
 *  顺序敏感：先清可见字段文本（DocumentListener 回写空值——onParamChanged 无条件 put，
 *  先清 map 会被复写），状态集清场放最后，保证 paramValues 干净、召回「已输入值优先」不误判。 */

internal fun SqlPreviewPanel.clearParamStateForSchemeSwitch() {
    resetFieldFillSimulation()
    paramFields.forEach { it.text = "" }
    xmlForEachValueFields.forEach { it.second.text = "" }
    // 编程式 isSelected 不触发 ActionListener，enabledIds 不受影响（末尾直接清）
    (conditionCheckBoxes + batchCheckBoxes).forEach { it.isSelected = false }
    xmlForEachNullBoxes.forEach { it.isSelected = false }
    enabledIds.clear()
    paramValues.clear()
    xmlForEachValues.clear()
    xmlForEachNulls.clear()
}

/** R22 T-04：管理方案对话框工厂（快照与回调在此接线——面板供给，对话框不知面板）。 */

internal fun SqlPreviewPanel.createSchemeManagerDialog(proj: Project): ParamSchemeManagerDialog =
    ParamSchemeManagerDialog(
        proj,
        paramHistoryCache,
        snapshotProvider = {
            val key = historyCacheKey()
            if (key == null) null else key to buildHistorySnapshot()
        },
        onSchemesChanged = { onSchemesChangedFromDialog() },
    )

/** R22 T-04：管理方案对话框（MODELESS 单实例——可见时置前，不堆叠）。 */

internal fun SqlPreviewPanel.openSchemeManagerDialog() {
    val proj = project ?: return
    schemeManagerDialog?.let { existing ->
        if (existing.isVisible) {
            existing.toFront()
            return
        }
    }
    createSchemeManagerDialog(proj).also {
        schemeManagerDialog = it
        it.show()
    }
}

/** R22 T-04：对话框回调——同步下拉；激活方案被对话框变更（另存为自动切换）时整面重召回。 */

internal fun SqlPreviewPanel.onSchemesChangedFromDialog() {
    val active = paramHistoryCache.activeSchemeFor(historyCacheKey())
    val activeChanged = active != lastShownActiveScheme
    syncSchemeCombo()
    if (activeChanged) switchToScheme(active)
}

/**
 * T-M23-04：批量列行——toggle 列渲染「复选框（列来源，tooltip 列名）+ 值输入框」，
 * 勾选变更重渲染（列名入 [enabledIds]）；fixed 列渲染「#来源 标签 + 值输入框」。
 * T-M26.3：fixed 列标签按统一列宽（labelWidth）构建。
 */

internal fun SqlPreviewPanel.buildBatchColumnRow(col: BatchColumn, isToggle: Boolean, labelWidth: Int = 0): JBPanel<JBPanel<*>> {
    val hasFill = col.fill != null && col.fill != "DEFAULT"
    val row = JBPanel<JBPanel<*>>(if (hasFill) java.awt.GridBagLayout() else FlowLayout(FlowLayout.LEFT, 8, 6))
    fun addCell(component: JComponent, x: Int, y: Int, span: Int = 1) {
        if (!hasFill) {
            row.add(component)
            return
        }
        row.add(component, java.awt.GridBagConstraints().apply {
            gridx = x; gridy = y; gridwidth = span
            anchor = java.awt.GridBagConstraints.WEST
            weightx = if (span == 2 || x == 1) 1.0 else 0.0
            insets = JBUI.insets(3, 8, 3, 0)
        })
    }
    if (isToggle) {
        val checkBox = JCheckBox(checkBoxText(col.source), col.columnName in enabledIds).apply {
            toolTipText = if (checkBoxText(col.source) != col.source) col.source else col.columnName
            putClientProperty(PROP_TOGGLE_ID, col.columnName) // R22 T-02：快照枚举/召回同步的 id 锚点
            addActionListener {
                if (isSelected) enabledIds.add(col.columnName) else enabledIds.remove(col.columnName)
                renderSql()
            }
        }
        if (hasFill) {
            // 角标并入字段名文本：名称、[fill=...]、普通值输入保持同一行；长名称按 200px 换行。
            checkBox.text = fieldFillText("${col.source} [fill=${col.fill}]", checkBox.font, JBUI.scale(200))
            checkBox.toolTipText = listOfNotNull(
                if (checkBoxText(col.source) != col.source) col.source else col.columnName,
                MpSqlVisualizerBundle.message("fieldFill.simulation.annotation.tooltip"),
            ).joinToString("\n")
        }
        batchCheckBoxes += checkBox
        addCell(checkBox, 0, 0)
    } else if (hasFill) {
        addCell(fieldFillNameCell(paramLabel(col.source, labelWidth), col.fill!!), 0, 0)
    } else {
        addCell(paramLabel(col.source, labelWidth), 0, 0)
    }
    val field = JBTextField(8).apply {
        toolTipText = "#${col.source}"
        text = paramValues[col.source] ?: ""
        putClientProperty(PROP_FIELD_SOURCE, col.source) // T-DevAcceptFix ⑤：召回回写的 source 锚点
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onParamChanged(col.source, this@apply.text)
            override fun removeUpdate(e: DocumentEvent?) = onParamChanged(col.source, this@apply.text)
            override fun changedUpdate(e: DocumentEvent?) = onParamChanged(col.source, this@apply.text)
        })
    }
    paramFields += field
    addCell(field, 1, 0)
    if (hasFill && isToggle) {
        fieldFillNormalFields[col.source] = field
        val simulation = JBTextField(8).apply {
            name = "fieldFill:${col.source}"
            toolTipText = MpSqlVisualizerBundle.message("fieldFill.simulation.value.tooltip")
            document.addDocumentListener(object : DocumentListener {
                private fun changed() {
                    if (fieldFillSyncing) return
                    fieldFillValues[col.source] = text
                    syncFieldFillNormalEnabled()
                    renderSql()
                    saveToHistory()
                }
                override fun insertUpdate(e: DocumentEvent?) = changed()
                override fun removeUpdate(e: DocumentEvent?) = changed()
                override fun changedUpdate(e: DocumentEvent?) = changed()
            })
        }
        fieldFillFields[col.source] = simulation
        // 模拟值行默认隐藏，只有勾选「FieldFill 安全模拟」时才出现（用户定案）。
        val simulationRow = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
            add(JBLabel(MpSqlVisualizerBundle.message("fieldFill.simulation.value.label")))
            add(simulation)
            isVisible = fieldFillEnabled
        }
        addCell(simulationRow, 0, 1, 2)
        fieldFillSimulationComponents += simulationRow
    }
    syncFieldFillNormalEnabled()
    row.border = JBUI.Borders.empty(0, 8, 2, 8)
    return row
}

/** T-PreviewSideQuery P1：预估影响行数内联结果；不触碰编辑器/控制台。 */
internal fun SqlPreviewPanel.showDmlImpactResult(text: String, error: Boolean, tooltip: String? = null) {
    val label = impactResultLabel ?: JBLabel().also {
        it.name = "dmlImpactResult"
        it.alignmentX = java.awt.Component.LEFT_ALIGNMENT
        it.border = JBUI.Borders.empty(4, 16, 4, 8)
        paramPanel.add(it)
        impactResultLabel = it
    }
    label.text = fieldFillText(text, label.font, JBUI.scale(260))
    label.toolTipText = tooltip ?: text
    label.foreground = if (error) JBColor.RED else UIUtil.getContextHelpForeground()
    // T-DmlImpactProminence（用户真机反馈：左下角灰字不够明显）：结果同时挂到顶部独立横幅
    // （蓝色加粗；失败红色），与降级/渲染警示各占一行、互不抢位。
    showDmlImpactBanner(text, error)
    paramPanel.revalidate()
    paramPanel.repaint()
}

/** T-DmlImpactProminence：影响行数结果横幅显隐与配色（独立行，见 [SqlPreviewPanel.dmlImpactBanner]）。 */
internal fun SqlPreviewPanel.showDmlImpactBanner(text: String, error: Boolean) {
    dmlImpactBannerLabel.text = text
    dmlImpactBannerLabel.foreground = if (error) JBColor.RED
    else JBColor.namedColor("Link.activeForeground", JBColor.BLUE)
    val base = com.intellij.util.ui.UIUtil.getLabelFont()
    dmlImpactBannerLabel.font = if (error) base else base.deriveFont(java.awt.Font.BOLD)
    dmlImpactBanner.isVisible = true
    dmlImpactBanner.revalidate()
    dmlImpactBanner.repaint()
}

internal fun SqlPreviewPanel.clearDmlImpactBanner() {
    dmlImpactBanner.isVisible = false
    dmlImpactBannerLabel.text = ""
}

/** 模拟值在场时置灰对应的普通参数输入框；清空模拟值后恢复。 */
internal fun SqlPreviewPanel.syncFieldFillNormalEnabled() {
    fieldFillNormalFields.forEach { (source, field) ->
        val overridden = fieldFillEnabled && !fieldFillValues[source].isNullOrBlank()
        field.isEnabled = !overridden
        field.toolTipText = if (overridden) {
            MpSqlVisualizerBundle.message("fieldFill.simulation.overrides")
        } else {
            "#$source"
        }
    }
}

/** 模拟值行显隐：仅「FieldFill 安全模拟」勾选时显示；开关切换后立即重排。 */
internal fun SqlPreviewPanel.applyFieldFillSimulationVisibility() {
    fieldFillSimulationComponents.forEach { it.isVisible = fieldFillEnabled }
    syncFieldFillNormalEnabled()
    paramPanel.revalidate()
    paramPanel.repaint()
}

/** R92：先清可见输入框再清状态表，并抑制文档监听器回写。 */
internal fun SqlPreviewPanel.resetFieldFillSimulation() {
    fieldFillEnabled = false
    fieldFillCheckBox?.isSelected = false
    fieldFillSyncing = true
    try {
        fieldFillFields.values.forEach { if (it.text.isNotEmpty()) it.text = "" }
    } finally {
        fieldFillSyncing = false
    }
    fieldFillValues.clear()
}

internal fun SqlPreviewPanel.fieldFillOverlay(): FieldFillSimulation.Overlay {
    if (fieldFillPreview !== current || !paramHistoryCache.isCurrentGeneration()) {
        // 此处可能在 DocumentListener 通知内执行，不修改输入框文档。
        fieldFillEnabled = false
        fieldFillCheckBox?.isSelected = false
        fieldFillValues.clear()
        syncFieldFillNormalEnabled()
    }
    val model = current?.batchModel ?: return FieldFillSimulation.Overlay(emptyMap(), emptySet())
    // 模拟值优先由模型层统一裁决（非空即覆盖普通参数；普通输入已置灰并给出覆盖提示），
    // 面板不再预剔 explicitValues——旧做法会漏掉 UPDATE 预览里的 [fill=INSERT] 字段。
    val overlay = FieldFillSimulation.overlay(model, enabledIds, fieldFillValues, fieldFillEnabled)
    fieldFillStatus?.apply {
        val message = if (overlay.invalidSources.isEmpty()) {
            MpSqlVisualizerBundle.message("fieldFill.simulation.status")
        } else {
            MpSqlVisualizerBundle.message("fieldFill.simulation.invalid", overlay.invalidSources.joinToString())
        }
        val wrapped = fieldFillText(message, font)
        if (text != wrapped) {
            text = wrapped
            // UI-006: a longer error changes the row's height, not just the label's text.
            // BoxLayout caches child SizeRequirements; JLabel.revalidate() alone does not
            // invalidate that cache when an ancestor is already invalid (e.g. before realization).
            parent?.invalidate()
            paramPanel.invalidate()
            paramPanel.parent?.invalidate()
            paramScroll.revalidate()
            paramScroll.repaint()
        }
        foreground = if (overlay.invalidSources.isEmpty()) UIUtil.getContextHelpForeground() else JBColor.RED
        toolTipText = message
    }
    return overlay
}

/**
 * T-M26.3：分区标题行（IDEA Group Header 惯例）——CENTER 为 TitledSeparator（短标题 + 分隔线），
 * EAST 为可选操作按钮组（全选/全不选回挂此处，T-M23.2 形态回归；T-M26.2 曾固定面板右上角，
 * 长文本截断后按钮不再被推出视口）。
 */

internal fun SqlPreviewPanel.sectionHeaderRow(title: String, buttons: List<AbstractButton> = emptyList()): JBPanel<JBPanel<*>> {
    val titleComponent = TitledSeparator(title)
    val actionsComponent = if (buttons.isEmpty()) null else JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 2, 2)).apply {
        buttons.forEach { add(it) }
    }
    val row = JBPanel<JBPanel<*>>(BorderLayout())
    row.border = JBUI.Borders.empty(0, 8, 2, 8)
    if (actionsComponent == null) {
        row.add(titleComponent, BorderLayout.CENTER)
        return row
    }
    val stacked = headerShouldStack(titleComponent, actionsComponent)
    if (stacked) {
        row.add(titleComponent, BorderLayout.NORTH)
        row.add(actionsComponent, BorderLayout.SOUTH)
    } else {
        row.add(titleComponent, BorderLayout.CENTER)
        row.add(actionsComponent, BorderLayout.EAST)
    }
    // 视口后续变宽/变窄：重新判定并换位（不在 layout 里换，避免两趟才收敛）
    row.addComponentListener(object : java.awt.event.ComponentAdapter() {
        override fun componentResized(e: java.awt.event.ComponentEvent) = reflowHeaderRow(row, titleComponent, actionsComponent)
    })
    return row
}

/**
 * D322（FR-0049 布局收口）：标题行「放不下就换行」的判定。
 *
 * 500px 分栏实测（`SqlPreviewPanelFixedScopeTest#testFixedScopeLayoutAt500PxSplit`）：加一个「含固定」
 * 复选框后操作组右缘到 290px、视口只有 250px ⇒ 参数面板被撑出横向滚动条、标题被挤没。砍控件（去掉
 * 「清除」）或砍标签（只留方框）都会丢信息，所以改成**换行**：标题独占一行、操作组整组下移，两个动作
 * 按钮的相邻关系与顺序完全不变。
 *
 * 判据用**视口宽**而不是行宽——行宽由 preferredSize 决定，用行宽判会自证「放得下」（面板被撑宽后
 * 行宽就变宽了）。视口未布局（width<=0）按不换行处理，行为同旧版。
 */
private fun SqlPreviewPanel.headerShouldStack(title: Component, actions: Component): Boolean {
    val available = paramScroll.viewport.width
    if (available <= 0) return false
    return available < title.preferredSize.width + actions.preferredSize.width + HEADER_STACK_GAP_PX
}

/** 视口尺寸变化后重排标题行：判定与构建期同源，只在状态翻转时换位并 revalidate。 */
private fun SqlPreviewPanel.reflowHeaderRow(row: JBPanel<*>, title: Component, actions: Component) {
    val layout = row.layout as? BorderLayout ?: return
    val currentlyStacked = layout.getLayoutComponent(BorderLayout.SOUTH) === actions
    if (headerShouldStack(title, actions) == currentlyStacked) return
    row.remove(actions)
    row.add(actions, if (currentlyStacked) BorderLayout.EAST else BorderLayout.SOUTH)
    row.revalidate()
    row.repaint()
}

/** 标题行换行余量：行内边距 16 + 8，贴着极限换行会让标题末尾与按钮组视觉粘连。 */
private const val HEADER_STACK_GAP_PX = 24

/**
 * 批量「参数列」分区标题行（T-M23.2 回归，T-M26.3 TitledSeparator 化）：左侧分区标题 +
 * 右侧单个全选/全不选切换按钮（T-SelToggle；操作 [batchCheckBoxes]，与动态条件区按钮互不影响）。
 */

internal fun SqlPreviewPanel.batchSectionHeader(): JBPanel<JBPanel<*>> {
    batchToggleSelectButton = compactButton(MpSqlVisualizerBundle.message("panel.condition.selectAll")) {
        setAllBatchColumns(!batchCheckBoxes.all { it.isSelected })
    }
    batchClearButton = compactButton(MpSqlVisualizerBundle.message("panel.param.clear")) { clearBatchValues() }
    return sectionHeaderRow(
        MpSqlVisualizerBundle.message("panel.batch.columns"),
        listOf(batchToggleSelectButton!!, batchClearButton!!),
    )
}

/**
 * 批量列全选/全不选（T-M23.2）：操作 [batchCheckBoxes] 与 [enabledIds]（列名作 id），
 * 同步复选框 UI 与 SQL 重渲染（全不选 → 空列清单形态，文档化边界）。
 * T-SelToggle：由单个切换按钮按当前勾选态取反调用。
 */

internal fun SqlPreviewPanel.setAllBatchColumns(enabled: Boolean) {
    val model = current?.batchModel ?: return
    model.toggleColumns.forEach { col ->
        if (enabled) enabledIds.add(col.columnName) else enabledIds.remove(col.columnName)
    }
    batchCheckBoxes.forEach { it.isSelected = enabled }
    renderSql()
}

/** D322：批量作用域复选框的组件名（测试与 UI 走查的锚点）。 */
internal const val FIXED_SCOPE_CHECKBOX_NAME: String = "includeFixedConditions"

/**
 * D322（D7）：读会话级「含固定条件」批量作用域——挂在 [PreviewUiState]（APP 级、内存态、不落盘）。
 *
 * 测试 / 无 Application 的环境（`BasePlatformTestCase` 之外的纯组件场景、early startup）取不到
 * 服务时**兜底 false**（= 安全默认：批量只切动态条件），不抛异常。
 */

internal fun bulkIncludeFixedState(): Boolean = runCatching {
    com.intellij.openapi.application.ApplicationManager.getApplication()
        ?.getService(PreviewUiState::class.java)
        ?.bulkIncludesFixedConditions
}.getOrNull() ?: false

/** D322（D7）：写回会话级「含固定条件」批量作用域（跨预览窗口粘住；IDE 重启回默认 false）。 */

internal fun writeBulkIncludeFixedState(value: Boolean) {
    runCatching {
        com.intellij.openapi.application.ApplicationManager.getApplication()
            ?.getService(PreviewUiState::class.java)
            ?.bulkIncludesFixedConditions = value
    }
}

/**
 * 动态条件分区标题行（T-M26.3）：TitledSeparator「动态条件」+ 右侧单个全选/全不选切换按钮
 * （T-M23.2 形态回归，IDEA 组操作惯例，T-SelToggle 双按钮合一；XML 条件开关同样复用，见 T-M24-04）。
 *
 * D322（FR-0049）：存在固定条件时，在切换按钮**左侧**挂一个默认不勾的 `[☐含固定]` 作用域复选框，
 * 顺序 `[☐含固定] [全不选] [清除]`——范围先于动作（中文语序），且不把非动作控件插进两个动作按钮中间
 * （按钮相邻关系与先后保持不变，FR-0049 的提交人点的是「全不选」，它的位置不能动）。
 * 标签取 3 字、5 字全称放 tooltip：500px 分栏下 `[☐含固定条件][全不选][清除]` ≈165px 会把标题
 * 挤到 44px 以下（§8.3 实测），3 字 ≈143px 才有余量。
 *
 * **显示判据唯一一条**：`current?.previewModel?.conditionViews.any { it.fixed }`。
 * - false（老场景：只有动态条件 / XML / iBatis）⇒ 复选框**不构建**（不是置灰），
 *   标题行与布局逐字节同今天；也**不改写** [PreviewUiState] 已记住的勾选态。
 * - 有固定条件但没有任何动态条件（全 fixed）⇒ **整套批量组（复选框 + 两个按钮）都不挂**，
 *   只剩标题行：按钮点了没有可切对象＝空转，这类场景固定条件通常就 1~3 条，单条点几下即可。
 */

internal fun SqlPreviewPanel.conditionSectionHeader(): JBPanel<JBPanel<*>> {
    // D322：每次重建先复位作用域控件引用，避免上一份预览（有固定条件）的复选框残留
    fixedScopeCheckBox = null
    val views = current?.previewModel?.conditionViews.orEmpty()
    val hasFixed = views.any { it.fixed }
    // 全固定场景：连「清除」也不必留（无可切的动态条件，批量组整体不挂），标题行原样返回
    val hasToggleable = views.any { !it.fixed }
    if (hasFixed && !hasToggleable) {
        toggleSelectButton = null
        clearButton = null
        return sectionHeaderRow(MpSqlVisualizerBundle.message("panel.condition.section"))
    }
    val actions = mutableListOf<AbstractButton>()
    if (hasFixed) {
        fixedScopeCheckBox = JCheckBox(
            MpSqlVisualizerBundle.message("panel.condition.includeFixed"),
            bulkIncludeFixedState(),
        ).apply {
            name = FIXED_SCOPE_CHECKBOX_NAME
            toolTipText = MpSqlVisualizerBundle.message("panel.condition.includeFixed.tooltip")
            // 字形与分区按钮同源（避开非整数磅值的次像素发虚，见 compactButton 注释）
            font = buttonFont()
            margin = JBUI.insets(0, 4, 0, 4)
            addActionListener {
                // 勾选变化即时写回会话级服务（跨预览粘住）→ 重渲染收尾刷文案与产物
                writeBulkIncludeFixedState(isSelected)
                renderSql()
            }
        }
        actions += fixedScopeCheckBox!!
    }
    toggleSelectButton = compactButton(MpSqlVisualizerBundle.message("panel.condition.selectAll")) {
        setAllConditions(!toggleableConditionBoxes().all { it.isSelected })
    }
    clearButton = compactButton(MpSqlVisualizerBundle.message("panel.param.clear")) { clearConditionValues() }
    actions += toggleSelectButton!!
    actions += clearButton!!
    return sectionHeaderRow(MpSqlVisualizerBundle.message("panel.condition.section"), actions)
}

/** 左栏分区内的紧凑按钮（比工具栏按钮更小，避免挤压复选框行）。
 *  T-DevAcceptFix2 ⑨（20261006 第三轮走查，用户对照工具栏按钮反馈「文字有些糊」）：
 *  字体改由 [buttonFont] 统一取——原 `deriveFont(10.5f)` 是**非整数磅值**，Java2D 走非整数
 *  度量/次像素 hinting 路径，字形边缘发虚；工具栏按钮（11f）则清晰。现与工具栏同源同值。 */

internal fun SqlPreviewPanel.compactButton(text: String, action: () -> Unit): JButton = JButton(text).apply {
    font = buttonFont()
    margin = JBUI.insets(0, 6, 0, 6)
    addActionListener { action() }
}

/**
 * T-SelToggle：切换按钮文案判定——复选框非空且全部勾选 → 「全不选」（点击清空），
 * 其余一切态（空集/部分勾选）→ 「全选」（点击填满）。以复选框 UI 态为基准
 * （enabledIds 跨场景共享可能残留本场景外 id，与用户所见不一致）。
 */

internal fun SqlPreviewPanel.toggleLabel(boxes: List<JCheckBox>): String =
    MpSqlVisualizerBundle.message(
        if (boxes.isNotEmpty() && boxes.all { it.isSelected }) "panel.condition.selectNone"
        else "panel.condition.selectAll",
    )

/**
 * D322：当前作用域内**可批量**的动态条件复选框——「含固定」未勾时排除固定条件行。
 *
 * 文案必须只看这一组：固定条件不受批量动作影响，若把它的勾选态也算进来，
 * 用户手动取消一条固定条件后文案会从「全不选」跳成「全选」（点了也没反应），
 * 全选/全不选之间来回抖。勾上「含固定」时作用域＝全量，固定条件自然参与判定。
 *
 * XML / iBatis 条件行没有 fixed 概念，原样保留在结果里（它们始终参与批量动作）。
 */

internal fun SqlPreviewPanel.toggleableConditionBoxes(): List<JCheckBox> {
    if (bulkIncludeFixedState()) return conditionCheckBoxes
    val fixedIds = current?.previewModel?.conditionViews.orEmpty().filter { it.fixed }.map { it.id }.toSet()
    if (fixedIds.isEmpty()) return conditionCheckBoxes
    return conditionCheckBoxes.filter { cb ->
        val id = cb.getClientProperty(PROP_TOGGLE_ID) as? String
        id == null || id !in fixedIds
    }
}

/**
 * T-SelToggle：切换按钮文案随勾选态刷新——挂在 [renderSql] 末尾单点收口
 * （三个勾选入口——切换按钮自身、批量列行/动态条件行/XML 条件行 listener——均以 renderSql 收尾）。
 * 文案未变化不 setText，避免每次重渲染触发标题行 FlowLayout 无谓重排。
 * D322：动态条件区只看 [toggleableConditionBoxes]（排除批量动作用不到的固定条件行）。
 */

internal fun SqlPreviewPanel.syncToggleSelectLabels() {
    toggleSelectButton?.let {
        val label = toggleLabel(toggleableConditionBoxes())
        if (it.text != label) it.text = label
    }
    batchToggleSelectButton?.let {
        val label = toggleLabel(batchCheckBoxes)
        if (it.text != label) it.text = label
    }
}

/**
 * 全选/全不选（M13.1）：批量设置动态条件勾选态（普通参数不受影响），
 * 同步复选框 UI 与 SQL 重渲染。T-M24-04：XML 预览的条件开关（id = test 表达式）一并处理。
 * T-SelToggle：由单个切换按钮按当前勾选态取反调用。
 * T-IbatisSelectAll：iBatis 预览的条件行（id = `ibatis-cond-N`，[IbatisParamModel] 持有）
 * 一并处理——此前只枚举 Wrapper/XML 两份 conditionViews，iBatis 链两份皆空 ⇒ 勾选态改了
 * UI、[enabledIds] 一个没动，重渲染与基线逐字节相同（20261111 录制现场实测）。
 *
 * D322（FR-0049）：**动作作用域收窄**——`eq("status", 1)` 这类没有判断条件的固定条件
 * （[ConditionView.fixed]）运行时恒参与，点「全不选」不该把它连 DELETE/UPDATE 唯一的那道
 * WHERE 一起关掉。作用域＝「含固定」复选框（[bulkIncludeFixedState]）未勾时排除 `fixedIds`，
 * 勾上时全量（保留用户对外说的「全不选这种模式还是要保留」）。
 * XML / iBatis 的条件行**没有 fixed 概念**，始终全量参与（口径不变）。
 */

internal fun SqlPreviewPanel.setAllConditions(enabled: Boolean) {
    val views = current?.previewModel?.conditionViews.orEmpty()
    val xmlViews = current?.xmlModel?.conditionViews.orEmpty()
    val ibatisRows = current?.ibatisParamModel?.conditionRows.orEmpty()
    // D322：先算固定条件 id 集合，再按当前作用域决定目标集合（未勾「含固定」＝只切动态条件）
    val fixedIds = views.filter { it.fixed }.map { it.id }.toSet()
    val scopedViews = if (bulkIncludeFixedState()) views else views.filter { it.id !in fixedIds }
    scopedViews.forEach { if (enabled) enabledIds.add(it.id) else enabledIds.remove(it.id) }
    xmlViews.forEach { if (enabled) enabledIds.add(it.id) else enabledIds.remove(it.id) }
    ibatisRows.forEach { if (enabled) enabledIds.add(it.id) else enabledIds.remove(it.id) }
    // D322：复选框同步走同一集合（按 PROP_TOGGLE_ID 反查 id），作用域外的保持原状——
    // 不能继续 `isSelected = enabled` 全量刷，否则 UI 与 enabledIds 会当场背离。
    val scopedIds = scopedViews.map { it.id }.toSet() +
        xmlViews.map { it.id }.toSet() +
        ibatisRows.map { it.id }.toSet()
    conditionCheckBoxes.forEach { cb ->
        val id = cb.getClientProperty(PROP_TOGGLE_ID) as? String
        if (id == null || id in scopedIds) cb.isSelected = enabled
    }
    renderSql()
}

/** 动态条件行：复选框（勾选开关）+（有值来源时）值输入框（M19.5：between 等多值条件每个 source 一个输入框）。 */

internal fun SqlPreviewPanel.buildConditionRow(view: ConditionView): JBPanel<JBPanel<*>> {
    val rawLabel = view.label
        // R49：Wrapper 布尔条件探镜——布尔首参求值结果标注（恒真/恒假/恒真·缺省），纯只读探针、
        // 渲染行为零变更。flagSource 为 null（非布尔重载/无标志）不标注；outcome 静态（flag 不随
        // 勾选/参数变化），构建期定稿即可（照 R30 的「行尾淡色标注」形态）。
        // 先建标注再算复选框文案：**标注宽度必须从复选框标签的截断预算里扣掉**——否则整行比原来
        // 宽出一截，窄视口下会把「动态条件」分区标题行右侧的全选/全不选按钮顶出视口
        //（`SqlPreviewPanelTest.testSelectAllButtonsOnConditionSectionHeader` 实测抓出，500px 分栏下转红）。
        val outcomeLabel = view.flagSource?.let { flag ->
            wrapperFlagOutcome(flag)?.let { outcome ->
                JBLabel(wrapperFlagOutcomeText(outcome)).apply {
                    foreground = UIUtil.getContextHelpForeground()
                    toolTipText = wrapperFlagOutcomeTooltip(flag, outcome)
                }
            }
        }
        val outcomeReserve = outcomeLabel?.preferredSize?.width ?: 0
        // D324（T-ConditionRowWidthBudget）：值输入框的实测宽度必须进预算——旧口径 `viewport - 56`
        // 只覆盖 insets + 图标带，一个 JBTextField(8) 约 90px 直接撑出横向滚动条（S0 实测
        // 500px 分栏下 250 视口 / 277 行宽）。先按本行真实子件算固定开销，再把标签填进剩余空间。
        val valueSources = view.valueSources.ifEmpty { listOfNotNull(view.valueSource) }
        val valueFieldsReserve = valueFieldsPreferredWidth(valueSources)
        val rowExtraWidth = outcomeReserve + valueFieldsReserve
        val rowChildCount = 1 + (if (outcomeLabel != null) 1 else 0) + valueSources.size
        // FR-0053 / D333：多值入口已改为值框**内嵌图标**（不占布局宽度），原先「按钮宽度与它那一个
        // hgap 不进标签预算」的口径随之作废——本行子件只剩复选框、行尾标注与值输入框。
        // 条件行放不下时整块折行（D324-A：[conditionRowPanel] 已把 preferred 宽钳到视口），行宽由换行
        // 兜住；再按别的子件宽度去扣标签，只会让 800px 分栏也白截一段（同 D324-A 实测的 211 < 216 形态）。
        // D324-A：既然条件行放不下会换行，标签就不再替值输入框让位——只与图标、行尾标注分享首行，
        // 值输入框排不下时整块折到第二行（信息不丢）。旧口径把字段宽度从预算里扣，是为了「一行塞下」；
        // 换行落地后继续扣只会让 800px 分栏也白截一段标签（实测 211 < 216）。
        val displayLabel = checkBoxText(
            rawLabel,
            checkBoxMaxWidth(outcomeReserve, CONDITION_ROW_HGAP, rowChildCount),
        )
    val checkBox = JCheckBox(displayLabel, view.id in enabledIds).apply {
        // T-M26.3：标签被截断时 tooltip 展示表达式原文（否则保留 flagSource 提示）
        toolTipText = if (displayLabel != rawLabel) wrappedLabelTooltip(rawLabel) else conditionTooltip(view)
        putClientProperty(PROP_TOGGLE_ID, view.id) // R22 T-02：快照枚举/召回同步的 id 锚点
        addActionListener {
            if (isSelected) enabledIds.add(view.id) else enabledIds.remove(view.id)
            renderSql()
        }
    }
    // T-ParamNameTruncation：登记全名与标注预留宽度，视口变化后按同一口径重排
    // D324：值输入框宽度一并登记——重排期才不会退回「不含值输入框」的旧预算
    registerCheckBoxLabel(
        checkBox, rawLabel, outcomeReserve, conditionTooltip(view),
        valueFieldsReservePx = valueFieldsReserve, rowChildCount = rowChildCount,
    )
    conditionCheckBoxes += checkBox
        // 不可标注时补 null 占位——本表按 **条件行下标** 与 [conditionCheckBoxes] 对齐，
        // 「跳着加」会让下标错位到别的条件上（前置无标志条件把后面的标注整段前移）。
        conditionOutcomeLabels.add(outcomeLabel)
    return conditionRowPanel().apply {
        add(checkBox)
            outcomeLabel?.let { add(it) }
        // M19.5：多值条件（between 等）每个 source 一个输入框；valueSources 为空时回退单值（旧路径兼容）
        valueSources.forEach { source ->
            val field = conditionValueField(view, source)
            add(field) // FR-0053 / D333：多值入口是框内图标，不再旁挂按钮
            paramFields += field
            conditionValueFields += field
        }
        border = JBUI.Borders.empty(0, 8, 2, 8)
    }
}

/**
 * D324：本行Σ值输入框 preferred 宽（按与 [conditionValueField] 同款 `ExtendableTextField(8)` 实测）。
 *
 * 不复用构建后的实例——预算要在建行**之前**算出来（标签文案定稿才能建复选框）。
 * 首选宽度由列数 × 字体字符宽决定：S0 实测 `JBTextField(8)` 为 92px（Dialog bold 12），
 * D333 实测 `ExtendableTextField(8)` 为 94px（UI/边框不同，差 2px）。
 *
 * FR-0053 / D333：值框换成 [ExtendableTextField] 后扩展图标画在框内、不参与布局，故值框宽度口径
 * 与 FR-0052 一致，理由见 [buildConditionRow] 里 `rowChildCount` 那段的注释
 * （行宽由折行兜住，不靠压标签腾位置）。
 */
internal fun SqlPreviewPanel.valueFieldsPreferredWidth(sources: List<String>): Int {
    if (sources.isEmpty()) return 0
    // D333：探针换成与真实值框同型的 [ExtendableTextField]（`ExtendableTextField(8)` 实测 94px，
    // `JBTextField(8)` 是 92px——它的 UI/边框不同，按旧探针算会少留 2px）
    val unit = ExtendableTextField(8).preferredSize.width
    return unit * sources.size
}

/** 动态条件值输入框：值变更联动勾选态与 SQL 重渲染（按 source 绑定，多值条件每个来源一个输入框）。 */

internal fun SqlPreviewPanel.conditionValueField(view: ConditionView, source: String): ExtendableTextField =
    ExtendableTextField(8).apply {
        toolTipText = "#$source"
        text = paramValues[source] ?: ""
        putClientProperty(PROP_FIELD_SOURCE, source) // T-DevAcceptFix ⑤：召回回写的 source 锚点
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onConditionValueChanged(view, source, this@apply.text)
            override fun removeUpdate(e: DocumentEvent?) = onConditionValueChanged(view, source, this@apply.text)
            override fun changedUpdate(e: DocumentEvent?) = onConditionValueChanged(view, source, this@apply.text)
        })
        // FR-0053 / D333：多值输入的唯一入口（值框内嵌图标）
        // D337 / FR-0057：仅 IN 语义的 source 挂图标（multiValueSourcesOf 判据，见段头）
        if (source in multiValueSources) installMultiValueExtension(this)
    }

/** 清除按钮：清空动态条件分区所有参数值（不影响勾选态）。 */

internal fun SqlPreviewPanel.clearConditionValues() {
    // T-DevAcceptFix2 ⑧（20261006 第三轮走查，用户反馈「清除按钮失效」）：原实现只清
    // `previewModel.conditionViews` 的条件值字段——XML 预览**没有条件值字段**（XML 条件行只有
    // 复选框），其 `#{}` 参数落在「参数 / foreach」分区 ⇒ 在 XML/注解预览下这条路径
    // **无可清对象**（点按钮毫无反应）。现按「清空本预览全部参数输入」语义覆盖：
    // 模型预览的条件值来源 + 普通参数 + foreach 权威值。
    // 边界：批量列由批量分区自己的清除负责；勾选态不在此动（那是「全不选」的职责）；
    // `__frch_` 展开项随 foreach 权威值一并清（与参数行构建的过滤口径一致）。
    val conditionSources = current?.previewModel?.conditionViews.orEmpty()
        .flatMap { view -> view.valueSources.ifEmpty { listOfNotNull(view.valueSource) } }
    val ordinarySources = current?.unresolvedParams.orEmpty()
        .distinct()
        .filter { !it.startsWith("__frch_") }
    // T-IbatisSelectAll：iBatis 链的参数输入同语义清空——条件行内联值（property 与占位符行共享
    // paramValues 同键）+ 占位符/`$` 直替行。此前只枚举 previewModel.conditionViews 与
    // unresolvedParams（iBatis 基线两者皆空），点清除毫无反应（20261111 录制现场一并核实）。
    val ibatisModel = current?.ibatisParamModel
    val ibatisSources = ibatisModel?.let { model ->
        model.conditionRows.mapNotNull { it.property } +
            model.placeholderRows.map { it.name } +
            model.dollarRows.map { it.name }
    }.orEmpty()
    (conditionSources + ordinarySources + ibatisSources).forEach { source ->
        paramValues[source] = ""
        syncParamFieldText(source, "")
    }
    // foreach 权威值（可见字段文本）；监听链同步权威 map，权威 map 再显式清一遍兜底
    xmlForEachValueFields.forEach { it.second.text = "" }
    xmlForEachValues.clear()
    // D10（真机 2026-11-12）：展开项键必须一起清。`syncForEachItemValues` 负责回收 `__frch_*`，
    // 但它以 `xmlForEachValues` 非空为前提——上一步 clear 之后那条路径直接 return，值就永久残留
    // （真机：点「清除」后产物里仍是 `BETWEEN '11' AND ?`）。
    paramValues.keys.filter { it.startsWith("__frch_") }.toList().forEach { source ->
        paramValues.remove(source)
        syncParamFieldText(source, "")
    }
    // iBatis iterate 值（可见字段文本 + 权威 map）——与 foreach 同语义（留空 = 该段不展开）
    ibatisModel?.iterateRows?.forEach { row ->
        syncParamFieldText(row.property, "")
    }
    ibatisIterateValues.clear()
    renderSql()
    saveToHistory()
}

/** 清除按钮：清空批量参数列分区所有参数值（不影响勾选态）。 */

internal fun SqlPreviewPanel.clearBatchValues() {
    resetFieldFillSimulation()
    val model = current?.batchModel ?: return
    (model.toggleColumns + model.fixedColumns).forEach { col ->
        paramValues[col.source] = ""
        syncParamFieldText(col.source, "")
    }
    renderSql()
    saveToHistory()
}

/**
 * 动态条件复选框 tooltip：布尔条件源码提示（M13 起无判空语义提示，复选框纯手动）。
 *
 * D322（FR-0049）：固定条件（无判断条件、`flagSource == null`）没有源码可展示，tooltip 改成
 * 「无判断条件，运行时恒参与；未勾『含固定』时批量全选/全不选不影响」——不然它的 tooltip 是空的，
 * 用户点得动却看不出这条为什么在批量动作里纹丝不动（D2 定案：只补 tooltip，不加行尾标注省宽度）。
 */

internal fun SqlPreviewPanel.conditionTooltip(view: ConditionView): String = view.flagSource?.let {
    MpSqlVisualizerBundle.message("panel.condition.flag", it)
} ?: if (view.fixed) MpSqlVisualizerBundle.message("panel.condition.fixed.tooltip") else ""

/**
 * 动态条件值变更（M13：复选框纯手动）：仅更新按 source 绑定的参数值并重渲染，
 * 勾选态只由用户操作决定（值空保留 `?`，不自动取消勾选）。
 * T-Perf-04：击键路径——重渲染防抖（同 [onParamChanged]）。
 */

internal fun SqlPreviewPanel.onConditionValueChanged(view: ConditionView, source: String, text: String) {
    paramValues[source] = text
    scheduleRender { renderSql() }
    saveToHistory()
}

/**
 * T-M24-04：XML 动态条件行——复选框（label = test 表达式，id 进 [enabledIds]），
 * 与 Wrapper 动态条件交互一致（全选/全不选按钮共用）。
 */

internal fun SqlPreviewPanel.buildXmlConditionRow(view: XmlConditionView): JBPanel<JBPanel<*>> {
    val rawLabel = view.label
    val displayLabel = checkBoxText(rawLabel)
    val checkBox = JCheckBox(displayLabel, view.id in enabledIds).apply {
        // T-M26.3：标签被截断时 tooltip 展示 test 表达式原文（否则保留条件提示）
        toolTipText = if (displayLabel != rawLabel) wrappedLabelTooltip(rawLabel)
        else MpSqlVisualizerBundle.message("panel.xml.condition")
        putClientProperty(PROP_TOGGLE_ID, view.id) // R22 T-02：快照枚举/召回同步的 id 锚点（XML 条件行）
        addActionListener {
            if (isSelected) enabledIds.add(view.id) else enabledIds.remove(view.id)
            renderSql()
        }
    }
    // T-ParamNameTruncation：登记全名（XML 条件行无行尾标注，预留 0）
    registerCheckBoxLabel(checkBox, rawLabel, 0, MpSqlVisualizerBundle.message("panel.xml.condition"))
    conditionCheckBoxes += checkBox
    val outcomeLabel = JBLabel().apply {
        foreground = UIUtil.getContextHelpForeground()
    }.also { xmlConditionOutcomeLabels[view.id] = it }
    return JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
        add(checkBox)
        // T-ExprAstPrecheck T-EP-03：表达式超出支持面时补淡色标注（提示，不改展开行为）
        xmlConditionAnnotation(view)?.let { add(it) }
        // R30 探镜：本轮求值结果标注（真/假/未求值；占位空串，renderSql 首轮刷新）
        add(outcomeLabel)
        border = JBUI.Borders.empty(0, 8, 2, 8)
    }
}

/**
 * R30 条件求值探镜：渲染后按本轮判定结果刷新各条件行尾的三态标注（真/假/未求值）。
 * 只读探针——读 [XmlPreviewModel.conditionOutcomes] 判定产物，不参与渲染文本；零监听器
 * （刷新挂在 renderSql 单点，勾选/参数/foreach 变更后的每轮渲染自动跟上）。
 */

internal fun SqlPreviewPanel.syncXmlConditionOutcomeLabels(xml: XmlPreviewModel, rendered: RenderedXmlSql) {
    if (xmlConditionOutcomeLabels.isEmpty()) return
    val outcomes = xml.conditionOutcomes(rendered)
    xmlConditionOutcomeLabels.forEach { (id, label) ->
        val outcome = outcomes[id] ?: return@forEach
        val text = when (outcome) {
            ConditionOutcome.TRUE -> MpSqlVisualizerBundle.message("panel.xml.outcome.true")
            ConditionOutcome.FALSE -> MpSqlVisualizerBundle.message("panel.xml.outcome.false")
            ConditionOutcome.UNEVALUATED -> MpSqlVisualizerBundle.message("panel.xml.outcome.unevaluated")
        }
        label.text = text
        label.toolTipText = MpSqlVisualizerBundle.message("panel.xml.outcome.tooltip", text)
    }
}

/**
 * T-ExprAstPrecheck T-EP-03：条件行的支持面标注（SUPPORTED 返回 null 不占位）。
 * 用上下文提示色（淡）以与条件标签区分；理由进 tooltip，行内只留档位短句。
 */

internal fun SqlPreviewPanel.xmlConditionAnnotation(view: XmlConditionView): JBLabel? {
    val text = when (view.support) {
        ExprSupport.SUPPORTED -> return null
        ExprSupport.UNSUPPORTED_SYNTAX -> MpSqlVisualizerBundle.message("panel.xml.expr.unsupported")
        ExprSupport.EVAL_FALLBACK -> MpSqlVisualizerBundle.message("panel.xml.expr.fallback")
    }
    return JBLabel(text).apply {
        foreground = UIUtil.getContextHelpForeground()
        toolTipText = xmlConditionAnnotationTooltip(view)
    }
}

/** 标注 tooltip：按理由码取文案，附细节（方法名 / 静态字段引用 / 解析错误消息）。 */

internal fun SqlPreviewPanel.xmlConditionAnnotationTooltip(view: XmlConditionView): String {
    val detail = view.supportDetail.orEmpty()
    return when (view.supportReason) {
        ExprReason.SYNTAX -> MpSqlVisualizerBundle.message("panel.xml.expr.reason.syntax", detail)
        ExprReason.UNKNOWN_METHOD -> MpSqlVisualizerBundle.message("panel.xml.expr.reason.unknownMethod", detail)
        ExprReason.NARROW_CARRIER -> MpSqlVisualizerBundle.message("panel.xml.expr.reason.narrowCarrier", detail)
        ExprReason.STATIC_FIELD -> MpSqlVisualizerBundle.message("panel.xml.expr.reason.staticField", detail)
        null -> view.label
    }
}

/**
 * T-M25.4：foreach 行——集合表达式标签 + 集合值输入框 + null 复选框
 * （T-M26.5：标签即集合表达式，分区标题已含「foreach 集合」语义）。
 *
 * D9（真机 2026-11-12 用户实测）：M2 已按调用点还原出**元素对象**的集合，值框必须**只读**。
 * `oredCriteria` / `criteria.criteria` 这类集合的「值」是还原出来的 Criteria / Criterion 对象，
 * 用户在框里填 `1` 会把 `__frch_criterion_0` 从对象换成字符串——渲染时 `#{criterion.value}` 取到
 * 那个字符串、`#{criterion.secondValue}` 取不到，产物就成了 `BETWEEN '1' AND ?` 这种半填形态。
 * 旧工具提示还写着「MBG Example 这类集合通常只有 1 项，可填 1」，等于主动引导用户踩这个坑。
 */
internal fun SqlPreviewPanel.buildXmlForEachRow(
    view: XmlForEachView,
    labelWidth: Int,
    injectedCount: Int? = null,
): JBPanel<JBPanel<*>> {
    val row = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 6))
    row.add(columnLabel(view.collectionExpr, labelWidth, indentedLabelBorder()))
    // D14（真机 2026-11-12 17:0x，`deleteByExample`）：**条件对象容器**（`oredCriteria` /
    // `criteria.criteria`，item 是 criteria / criterion）一律只读——不管有没有 M2 注入。
    // 这类集合的元素是「条件对象」而不是值；用户填一个字符串会把对象换成字符串，
    // `${criterion.condition}` 塌成空、`#{criterion.value}` 取到那个字符串（真机 `({{condition}} '1')`）。
    // 真正该填的值走「参数」区的按条件行。
    val objectContainer = view.item == "criteria" || view.item == "criterion"
    val locked = injectedCount != null || objectContainer
    val valuesField = ExtendableTextField(8).apply {
        // 召回先于参数区重建；注册监听前回填权威值，避免初始文本写入触发保存或改写集合。
        text = if (locked) "" else xmlForEachValues[view.collectionExpr]?.joinToString(",").orEmpty()
        if (locked) emptyText.text = if (injectedCount != null) "已还原 $injectedCount 项" else "按条件对象展开"
        // D9：元素对象由调用点还原的集合不可改写（填值会冲掉还原出来的对象）
        isEnabled = !locked
        toolTipText = when {
            injectedCount != null ->
                "该集合已按调用点还原 $injectedCount 项对象，不能在此填值——" +
                    "填了会把还原出来的条件对象冲掉（产物出现半填形态）。要改值请改 SQL 或看「参数」区。"
            objectContainer ->
                "这个集合装的是条件对象而不是值，不能在此填值——" +
                    "要填值请用下面「参数」区里按条件列出的行（例如 cust_id = 值）。"
            else ->
                "集合值（逗号分隔，按该集合展开出的占位顺序依次填入；留空 = 默认展开 " +
                    "${XmlPreviewModel.DEFAULT_FOREACH_SIZE} 项）"
        }
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onXmlForEachValuesChanged(view, this@apply.text)
            override fun removeUpdate(e: DocumentEvent?) = onXmlForEachValuesChanged(view, this@apply.text)
            override fun changedUpdate(e: DocumentEvent?) = onXmlForEachValuesChanged(view, this@apply.text)
        })
    }
    // FR-0052 / D332-D4（改方案）：只有可填的值框才挂写回动作与多值入口——只读行没有可写对象
    if (!locked) {
        // FR-0053 / D333：多值输入的唯一入口（值框内嵌图标）
        // D337 / FR-0057：foreach 值框恒挂——自有按项展开消费链，不受 IN 判据约束
        installMultiValueExtension(valuesField)
    }
    row.add(valuesField)
    paramFields += valuesField
    xmlForEachValueFields += view.collectionExpr to valuesField // R22 T-03：召回时按 expr 同步字段文本
    // T-ForEachInert：值框本轮到底会不会参与渲染取决于**分支**有没有被走到（例如 `criterion.value`
    // 只在 `listValue` 分支里被展开）。只读行自带说明，不挂这条提示；可填行挂一枚灰字提示，
    // 由 [syncXmlForEachInertStates] 在渲染帧内按「本轮是否真展开」刷新可见性。
    if (!locked) {
        val inertHint = JBLabel().apply {
            isVisible = false
            foreground = PARAM_WARN_FOREGROUND
            border = JBUI.Borders.empty(0, 6, 0, 0)
            putClientProperty("html.disable", true)
        }
        row.add(inertHint)
        xmlForEachInertLabels += view.collectionExpr to inertHint
    }
    val nullBox = JCheckBox(MpSqlVisualizerBundle.message("panel.xml.foreach.null"), view.collectionExpr in xmlForEachNulls).apply {
        putClientProperty(PROP_FOREACH_NULL, view.collectionExpr) // R22 T-02：召回同步的 expr 锚点
        addActionListener {
            if (isSelected) xmlForEachNulls.add(view.collectionExpr) else xmlForEachNulls.remove(view.collectionExpr)
            renderSql()
        }
    }
    xmlForEachNullBoxes += nullBox // R22 T-02：召回视觉同步登记
    row.add(nullBox)
    row.border = JBUI.Borders.empty(0, 8, 2, 8)
    return row
}

/**
 * T-M25.4：foreach 集合值变更——逗号分隔值解析为展开项并**自动回填**：
 * `2,3` → 展开 2 项 + `IN ( 2 , 3 )`；留空 → 恢复默认展开次数并清空该 foreach 的参数值（`?` 保持）。
 *
 * O-78 T-ForeachItemRender：值以 collectionExpr 为键存入 [xmlForEachValues]，播种收进
 * [renderSql]（[syncForEachItemValues]）——原「渲染后同步读 xmlMappings 取键」在 write-unsafe
 * （防抖 Timer）上下文里 renderSql 被重投递、键清单滞后一拍，值按旧键播种丢尾巴
 * （真机形态 `IN ('1','2','4',?)`）；状态化后渲染延迟与否都按最新状态出图。
 *
 * T-Perf-04：击键路径防抖（停顿后以最终文本执行一次）语义不变。
 */

internal fun SqlPreviewPanel.onXmlForEachValuesChanged(view: XmlForEachView, text: String) {
    scheduleRender { applyXmlForEachValues(view, text) }
}

/** foreach 值应用（由防抖 Timer 调度）：存状态 + 设展开次数 + 单次渲染（播种在渲染帧内）。 */

internal fun SqlPreviewPanel.applyXmlForEachValues(view: XmlForEachView, text: String) {
    // FR-0052 / D332：拆分委派 [MultiValueInput]——原先只认逗号，从 DBX 复制一列（换行）
    // 会整段变成一个集合项，展开次数也停在 1
    val values = MultiValueInput.parse(text)
    xmlForEachValues[view.collectionExpr] = values
    xmlForEachCounts[view.collectionExpr] =
        if (values.isEmpty()) XmlPreviewModel.DEFAULT_FOREACH_SIZE else values.size
    renderSql()
    saveToHistory() // R22 T-03：foreach 权威态变更触发历史保存（原缺口③——权威态仅间接入库且不触发）
}

/**
 * O-78：foreach 值播种——在 renderSql 帧内（[xmlMappings] 刚按当前状态刷新，恒新鲜）按
 * collectionExpr → view.item 反查前缀回填/清除 `__frch_<item>_*` 参数值；多出键清除语义与
 * 原实现一致（留空 → `?` 保持）。
 */

internal fun SqlPreviewPanel.syncForEachItemValues(xml: XmlPreviewModel) {
    if (xmlForEachValues.isEmpty()) return
    xmlForEachValues.forEach { (expr, values) ->
        val item = xml.forEachViews.firstOrNull { it.collectionExpr == expr }?.item ?: return@forEach
        val keys = xmlMappings.map { it.property }.filter { it.startsWith("__frch_${item}_") }
        if (values.isEmpty()) {
            keys.forEach { paramValues.remove(it) }
        } else {
            keys.forEachIndexed { i, key ->
                if (i < values.size) paramValues[key] = values[i] else paramValues.remove(key)
            }
        }
    }
}

/**
 * T-ForEachInert：foreach 行「本轮是否真参与渲染」提示刷新（渲染帧内调用，[xmlMappings] 恒新鲜）。
 *
 * 判据与 [syncForEachItemValues] 同源：渲染器只为**被展开出来**的集合产 `__frch_<item>_<n>` 映射。
 * 缺席即「这一行本轮没被走到」——大多是承载它的 `<choose>`/`<if>` 分支没命中（真机 2026-11-12：
 * `criterion.value` 填了 `1`，而当前走的是 `singleValue` 分支 ⇒ 产物纹丝不动）。此时必须说清
 * 「为什么填了没用、怎么才生效」，否则用户以为插件坏了。
 */

internal fun SqlPreviewPanel.syncXmlForEachInertStates(xml: XmlPreviewModel) {
    if (xmlForEachInertLabels.isEmpty()) return
    val properties = xmlMappings.map { it.property }
    xmlForEachInertLabels.forEach { (expr, hint) ->
        val item = xml.forEachViews.firstOrNull { it.collectionExpr == expr }?.item
        val expanded = forEachExpandedThisRound(item, properties)
        hint.isVisible = !expanded
        if (!expanded) hint.text = MpSqlVisualizerBundle.message("panel.xml.foreach.inert")
    }
}

/**
 * T-ForEachInert：该 foreach 本轮是否展开过（纯函数）。
 *
 * [item] 未知（`<foreach>` 未写 item 属性）时保守判「展开」——宁可少提示，不可误报。
 */
internal fun forEachExpandedThisRound(item: String?, mappingProperties: List<String>): Boolean {
    if (item.isNullOrBlank()) return true
    val prefix = "__frch_${item}_"
    return mappingProperties.any { it.startsWith(prefix) }
}

// ------------------------------------------------------------------
// FR-0052 / D332-D4（改方案）：集合多值输入 = 显式多值编辑命令
// FR-0053 / D333：入口从独立 JButton 改为值框**内嵌图标**（ExtendableTextField 扩展点）
// ------------------------------------------------------------------


/**
 * 多值写回：**先规范化，再写回原单行框**——D332-D4 改方案 + D333-D5 早退的单点实现。
 *
 * ## 为什么不再是「粘贴拦截」（真机结论，勿再退回旧方案）
 *
 * 旧实现 `JBTextField.installMultiValuePaste()` 给值框套 `TransferHandler`，想在粘贴进入文档
 * **之前**把换行规范成逗号。真机沙盒四种挂法全部无效（`TransferHandler` 新旧两个 `importData` /
 * 字段级 `InputMap` / AWT `KeyEventDispatcher` / `JBTextField` 子类重写 `paste()`，读数一律
 * `1 2 3` 而不是三行值）：`JBTextField` 把换行换成空格发生在**进入文档之前**，任何拦截点都在那
 * 之后，那条路是死代码，已删。用户点值框里的图标是显式表达「这一段是多个值」，于是把
 * [MultiValueInput.normalize] 的结果写回单行框，等价于用户自己手输了一遍单行形态。
 *
 * ## 为什么文本未变就早退（D333-D5，实测无依赖）
 *
 * 回显上线后「打开对话框 → 直接点确定」变成高频路径。D332 时代的实现在文本未变时仍显式跑一遍
 * 登记的写回动作（理由是「`setText` 不产生文档事件，权威态会与框内文本脱节」；该登记随 D333 一并
 * 删除——生产路径不再有读者，早退语义改由用例的文档事件计数取证）。本轮
 * 把权威态的每一处写入都过了一遍，**没有一条依赖这个分支**：
 *  - 召回 `syncParamFieldText`、导入 `importParams`、foreach 快照恢复 `SNAPSHOT_FEV` 都是
 *    「先写权威态，再（或同时）写值框文本」，或在建框时用权威态当初始文本；
 *  - 所以「文本已等于规范化结果」只可能发生在用户**没有改动**对话框内容时，此时权威态本就等于
 *    框内文本，再跑一遍变更链只是重渲染一次（可能丢焦点/滚动位置），是纯损耗。
 *
 * 故文本未变直接返回；文本变了由 `setText` 的文档事件触发监听器（[onParamFieldText] /
 * [onConditionValueChanged] / [onXmlForEachValuesChanged] / [onIbatisIterateValuesChanged]），
 * 权威态与重渲染照旧。
 *
 * 闸门仍在 [MultiValueInput.normalize] 里（1 项原样返回）：本函数不自己判项数，单值写回与手输
 * 逐字相同（`O'Reilly` 不重排、`'abc'` 不被剥成 `abc`）。
 */
internal fun applyMultiValuePasteText(field: JBTextField, text: String) {
    val normalized = MultiValueInput.normalize(text)
    // 早退：文本没变就没有要写的东西，也没有要重跑的变更链（D333-D5，理由见段头）
    if (field.text == normalized) return
    field.text = normalized
}

/**
 * 值框**内嵌**的多值编辑入口（D333 形态 A）：`AllIcons.Actions.AddList` 图标贴在框内右缘。
 *
 * 用 [ExtendableTextField] 的平台扩展点，而不是旁挂一枚 `JButton`——独立按钮要吃掉整个按钮宽度
 * （值框在窄分栏下本就被压到极限），内嵌图标不占布局宽度，值框把这段宽度拿了回来。
 *
 * 点击 → [MultiValuePasteDialog]（**初值 = 该框当前文本**，不读系统剪贴板）→ 确定 →
 * [applyMultiValuePasteText]。漏挂一枚 = 那个框不能多值输入。
 */
internal fun SqlPreviewPanel.installMultiValueExtension(field: ExtendableTextField) {
    field.addExtension(
        ExtendableTextComponent.Extension.create(
            AllIcons.Actions.AddList,
            AllIcons.Actions.AddList,
            MpSqlVisualizerBundle.message("panel.multiValue.paste.tooltip"),
            Runnable {
                val dialog = MultiValuePasteDialog(project, field.text)
                if (dialog.showAndGet()) applyMultiValuePasteText(field, dialog.pastedText())
            },
        ),
    )
}

/**
 * D337 / FR-0057（T-MultiValueGate）：**多值图标挂载闸门**的判据集合——本轮预览里，哪些参数
 * source 的值框具备「渲染层真的会拆多值」的消费语义。规则：
 *
 * > 挂「编辑多个值」图标 ⇔ source ∈ 本集合（foreach / iterate 自有展开链，恒入集）。
 *
 * 四条通道（按链路分派，均复用既有实现，零新探测逻辑）：
 *
 *  - **hint 通道**（wrapper / JPA / 注解 / iBatis-fallback / iBatis-rerender 链）：
 *    `paramHints` 与 `unresolvedParams` 平行（`PreviewResult` 契约），取 `inList = true` 位；
 *    `placeholderParamNames`（T-JpaParamOrder F3）优先于 `unresolvedParams`，与渲染回填同源；
 *  - **statement 通道**（wrapper 动态条件的值框）：`Condition.In` 的占位符 source（`SqlGenerator.kt`
 *    的 `renderCondition` 只给**初始渲染帧**收 hint，初始关闭的 IN 条件勾选后重渲染才进产物 ⇒
 *    hint 通道覆盖不到这些 source）。纯模型直查，与勾选态无关——IN 条件无论开没开，
 *    框都可能在其启用后承接多值；
 *  - **XML 通道**：对 `xmlModel` 用与渲染帧同源同参的 `xmlBackfillHints` 现算（签名 COLLECTION
 *    + `detectInClauseParams` 形态双通道），按 source 建 Map（序无关，防面板行序与渲染映射漂移）；
 *  - **形态兜底通道**（旧文本路径）：hint 缺失时按 SQL 形态探测 IN 位 `?`，带「`?` 数 = source 数」
 *    对账守卫（错位宁可少挂）；
 *  - **恒入集**：XML foreach 的集合表达式、iBatis iterate 的 property——它们不在 `paramHints`
 *    体系里，但 `applyXmlForEachValues` / iBatis rerender 的 `MultiValueInput.parse` 消费链真实拆分。
 *
 * 查不到判据的 source（含批量表、运行时占位）不进集合 ⇒ 不挂图标——宁缺勿错（§计划 3.1）。
 */
internal fun SqlPreviewPanel.multiValueSourcesOf(result: PreviewResult): Set<String> {
    val sources = mutableSetOf<String>()

    // hint 通道：与渲染回填同源的位序对齐（placeholderParamNames 优先，同 backfillParamsBySource 调用方）
    val backfillSources = result.placeholderParamNames.ifEmpty { result.unresolvedParams }
    result.paramHints.forEachIndexed { index, hint ->
        if (hint.inList && index < backfillSources.size) sources += backfillSources[index]
    }

    // statement 通道：wrapper/JPA 动态条件里 **In 条件**的占位 source（勾选后参与重渲染）。
    // 不用 ConditionView.valueSources（那会把 = / LIKE / BETWEEN 的 source 全放进来）——
    // 直查条件模型，只收 `Condition.In` 占位符（`groupValueSources` 的 In 分支同款口径）。
    result.previewModel?.statement?.let { statement ->
        collectInConditionSources(statement).forEach { source -> sources += source }
    }

    // 形态兜底通道：旧文本路径（无 previewModel / xmlModel）hint 缺失时，按 SQL 形态探测
    // IN 位 `?`（与 XML 链的形态通道同一实现）。对账守卫：`?` 位点数与 source 数一致才启用
    //（PreviewResult 契约「unresolvedParams 顺序对应 SQL 中 ?」在计数不符时不可靠，
    // 错位会把单值参数误标成 IN——宁缺勿错）。模型级重渲染路径的初始产物只含已启用条件的
    // `?`，位序不可靠 ⇒ 不走此通道（statement 通道已覆盖其 IN 条件）。
    if (result.paramHints.isEmpty() && result.previewModel == null && result.xmlModel == null) {
        val positions = placeholderPositions(result.sql)
        if (positions.size == backfillSources.size) {
            detectInClauseParams(result.sql).forEach { index ->
                backfillSources.getOrNull(index)?.let { sources += it }
            }
        }
    }

    // XML 通道：与渲染帧同参现算 hint（签名 + 形态双通道），按 source 收 inList
    result.xmlModel?.let { xml ->
        val rendered = xml.renderSql(defaultXmlPreviewStateForHints())
        val inListIndices = detectInClauseParams(rendered.sql)
        val hints = xmlBackfillHints(xml, rendered.mappings.map { it.property }, inListIndices, xmlMappings)
        rendered.mappings.forEachIndexed { index, mapping ->
            if (hints.getOrNull(index)?.inList == true) sources += mapping.property
        }
        // 恒入集：foreach 集合表达式（值框按项展开，自有消费链）
        xml.forEachViews.forEach { view -> sources += view.collectionExpr }
    }

    // 恒入集：iBatis iterate（collections 经 MultiValueInput.parse 按项展开）
    result.ibatisParamModel?.iterateRows?.forEach { row -> sources += row.property }

    return sources
}

/**
 * D337：XML 通道 hint 现算用的预览状态——`rebuildLeftPanel` 跑在 `showResult` 播种之后
 * （`enabledIds` / `xmlForEachCounts` 已按 `defaultState()` 对齐），但为免与「勾选后重渲染」
 * 的时序耦合，这里**显式取 defaultState** 而不是读面板可变状态：IN 判定只取决于 SQL 形态与
 * 参数签名，条件勾选态不会把单值参数变成 IN（两帧对同一 source 的 inList 判定天然一致）。
 */
private fun SqlPreviewPanel.defaultXmlPreviewStateForHints(): cn.song.mybatisplus.visualizer.xml.XmlPreviewState =
    current?.xmlModel?.defaultState() ?: cn.song.mybatisplus.visualizer.xml.XmlPreviewState()

/**
 * D337 statement 通道：条件树里全部 `Condition.In` 的占位 source（含嵌套 Group，按渲染序）。
 * 与 `Condition.groupValueSources` 的 In 分支同口径（`values.mapNotNull { Placeholder.source }`），
 * 但按**条件类型**过滤而非全量收集——本通道只回答「这个框将来会不会承接 IN 多值」。
 */
internal fun collectInConditionSources(condition: cn.song.mybatisplus.visualizer.model.Condition): List<String> =
    when (condition) {
        is cn.song.mybatisplus.visualizer.model.Condition.In ->
            condition.values.mapNotNull { (it as? cn.song.mybatisplus.visualizer.model.SqlValue.Placeholder)?.source }
        is cn.song.mybatisplus.visualizer.model.Condition.Group ->
            condition.children.flatMap { collectInConditionSources(it) }
        else -> emptyList()
    }

internal fun collectInConditionSources(statement: cn.song.mybatisplus.visualizer.model.SqlStatement): List<String> =
    when (statement) {
        is cn.song.mybatisplus.visualizer.model.SelectStatement -> statement.conditions.flatMap { collectInConditionSources(it) }
        is cn.song.mybatisplus.visualizer.model.UpdateStatement -> statement.conditions.flatMap { collectInConditionSources(it) }
        is cn.song.mybatisplus.visualizer.model.DeleteStatement -> statement.conditions.flatMap { collectInConditionSources(it) }
    }

/** 普通参数行：`#<source>` 标签 + 值输入框（T-PT-02：按签名类型类别挂占位提示与行尾校验警示）。 */

internal fun SqlPreviewPanel.buildParamRow(
    source: String,
    labelWidth: Int,
    labelOverride: String? = null,
    tooltipOverride: String? = null,
): JBPanel<JBPanel<*>> {
    val kind = paramKindOf(source)
    // T-PT-02：行尾淡色警示标（校验是提示不是闸门——值照原样渲染，渲染链 renderValue 行为不动）
    val warnLabel = JBLabel("").apply {
        foreground = PARAM_WARN_FOREGROUND
        isVisible = false
    }
    // T-HibDualCapture：8 列放不下 16 字符日期值（视口滚到尾部被当成「值截断」），下限放宽到 16 列
    val field = ExtendableTextField(16).apply {
        text = paramValues[source] ?: ""
        putClientProperty(PROP_FIELD_SOURCE, source) // T-DevAcceptFix ⑤：召回回写的 source 锚点
        emptyText.text = paramEmptyText(source, kind)
        // 长值超框宽时光标钉回首字符，视口停在头部；完整值以 tooltip 兜底
        if (text.isNotEmpty()) caretPosition = 0
        toolTipText = tooltipOverride ?: paramTooltip(source, text)
        updateParamWarning(warnLabel, kind, text)
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onParamFieldText(source, this@apply, warnLabel, kind)
            override fun removeUpdate(e: DocumentEvent?) = onParamFieldText(source, this@apply, warnLabel, kind)
            override fun changedUpdate(e: DocumentEvent?) = onParamFieldText(source, this@apply, warnLabel, kind)
        })
    }
    // FR-0053 / D333：多值输入的唯一入口（值框内嵌图标，不再旁挂按钮）
    // D337 / FR-0057：仅 IN 语义的 source 挂图标（multiValueSourcesOf 判据，见段头）
    if (source in multiValueSources) installMultiValueExtension(field)
    paramFields += field
    paramWarnLabels += warnLabel
    // T-M19.4-01：FlowLayout 间距 (4,2) → (8,6)——参数名较长时视觉"贴太近"（用户实测）
    return JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 6)).apply {
        add(if (labelOverride != null) columnLabel(labelOverride, labelWidth) else paramLabel(source, labelWidth))
        add(field)
        add(warnLabel)
        border = JBUI.Borders.empty(0, 8, 2, 8)
    }
}

/**
 * D11（真机 2026-11-12）：MBG 预览的可填行。
 *
 * M2 注入后，语句里的占位符来源全是 `__frch_criterion_N.value` / `.secondValue` 这类**展开项键**，
 * 而参数区按既有口径把 `__frch_` 前缀全部过滤掉了（那是给 foreach 值框统一回填的）——结果左栏
 * 一个可填行都没有，用户只能去 foreach 值框填，而那会冲掉还原出来的 Criterion 对象（D9 已改只读）。
 *
 * 标签口径（**D11b 修正**）：`__frch_criterion_N` 的 `N` 是渲染期唯一编号，**不是** criterion 下标
 * （真机因此显示成「条件 2 值」——查不到第 2 条条件，只能退化成编号）。改为按**首次出现顺序**分组，
 * 与注入的 criterion 顺序对齐；区间条件两个占位再区分「起始值 / 结束值」。
 */
internal fun mbgParamRows(result: PreviewResult, xml: XmlPreviewModel): List<Pair<String, String>> {
    if (xml.collectionElements.isEmpty()) return emptyList()
    val conditions = xml.collectionElements["criteria.criteria"].orEmpty()
        .map { it.properties["condition"] as? String }
    return mbgParamRowsOf(result.unresolvedParams, conditions)
}

/** 纯逻辑（单测入口）：占位符来源 + 各 criterion 的条件文本 → (source, 用户可读标签)。 */
internal fun mbgParamRowsOf(
    sources: List<String>,
    conditions: List<String?>,
): List<Pair<String, String>> {
    val prefixRegex = Regex("""^__frch_criterion_(\d+)""")
    val groups = LinkedHashMap<String, MutableList<String>>()
    sources.forEach { source ->
        val number = prefixRegex.find(source)?.groupValues?.getOrNull(1) ?: return@forEach
        groups.getOrPut(number) { mutableListOf() }.add(source)
    }
    val rows = mutableListOf<Pair<String, String>>()
    groups.values.forEachIndexed { index, groupSources ->
        val condition = conditions.getOrNull(index)?.takeIf { it.isNotBlank() }?.trim()
        val base = condition ?: "条件 ${index + 1}"
        val between = groupSources.size >= 2
        groupSources.distinct().forEachIndexed { k, source ->
            val suffix = when {
                between && k == 0 -> " 起始值"
                between && k == 1 -> " 结束值"
                else -> " 值"
            }
            rows += source to (base + suffix)
        }
    }
    return rows
}

// ------------------------------------------------------------------
// T-Ibatis2Gap 券 A：iBatis 预览左栏行构造器（条件开关 / iterate 值列表 / 占位符与 $ 直替值）
// ------------------------------------------------------------------

/**
 * iBatis 条件开关行：复选框（label = `isNotNull: id` / `isEqual: status == "1"` 形态摘要，
 * id 进 [enabledIds]）+ 值输入框（property 未被占位符行覆盖时在此给值，否则与 `#prop#` 行共享
 * paramValues 同键）。isNotEmpty/isEmpty 行尾标注「空值 ⇒ 条件不成立」的引擎语义——
 * 避免用户以为「勾了没生效是坏了」。
 */
internal fun SqlPreviewPanel.buildIbatisConditionRow(row: IbatisConditionRow, model: IbatisParamModel): JBPanel<JBPanel<*>> {
    val rawLabel = model.labelOf(row)
    val displayLabel = checkBoxText(rawLabel)
    val checkBox = JCheckBox(displayLabel, row.id in enabledIds).apply {
        toolTipText = rawLabel
        putClientProperty(PROP_TOGGLE_ID, row.id) // R22 T-02：快照枚举/召回同步的 id 锚点（与 XML 条件行同形态）
        addActionListener {
            if (isSelected) enabledIds.add(row.id) else enabledIds.remove(row.id)
            renderSql()
        }
    }
    // T-ParamNameTruncation：登记全名（iBatis 条件行无行尾标注，预留 0）
    registerCheckBoxLabel(checkBox, rawLabel, 0, rawLabel)
    conditionCheckBoxes += checkBox
    return JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
        add(checkBox)
        row.property?.let { prop ->
            val coveredByPlaceholder = model.placeholderRows.any { it.name == prop }
            if (!coveredByPlaceholder) add(ibatisValueField(prop))
        }
        if (row.kindTagName == "isNotEmpty" || row.kindTagName == "isEmpty") {
            add(
                JBLabel(MpSqlVisualizerBundle.message("panel.ibatis.condition.emptyString.note")).apply {
                    foreground = UIUtil.getContextHelpForeground()
                    toolTipText = MpSqlVisualizerBundle.message("panel.ibatis.condition.emptyString.tooltip")
                },
            )
        }
        border = JBUI.Borders.empty(0, 8, 2, 8)
    }
}

/** iBatis 迭代行：`iterate: ids` 标签 + 值列表输入（逗号/换行分隔）——留空 = 该段不展开（引擎降级，现状一致）。 */
internal fun SqlPreviewPanel.buildIbatisIterateRow(row: IbatisIterateRow, labelWidth: Int): JBPanel<JBPanel<*>> {
    val labelText = "iterate: ${row.property}"
    val panel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 6))
    // T-ParamNameTruncation：标签列宽取本分区统一列宽（旧实现按「本行单条文本」自算，
    // 与同区占位符/参数行不齐，输入框左缘对不上）
    panel.add(columnLabel(labelText, labelWidth, indentedLabelBorder()))
    val field = ExtendableTextField(16).apply {
        // 召回先于参数区重建；注册监听前回填权威值（与 xmlForEachValues 同口径）
        text = ibatisIterateValues[row.property].orEmpty()
        toolTipText = MpSqlVisualizerBundle.message("panel.ibatis.iterate.tooltip")
        putClientProperty(PROP_FIELD_SOURCE, row.property)
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onIbatisIterateValuesChanged(row, this@apply.text)
            override fun removeUpdate(e: DocumentEvent?) = onIbatisIterateValuesChanged(row, this@apply.text)
            override fun changedUpdate(e: DocumentEvent?) = onIbatisIterateValuesChanged(row, this@apply.text)
        })
        // FR-0053 / D333：多值输入的唯一入口（值框内嵌图标）
        // D337 / FR-0057：iterate 值框恒挂——自有按项展开消费链（collections 经 MultiValueInput.parse）
        installMultiValueExtension(this)
    }
    panel.add(field)
    paramFields += field
    panel.border = JBUI.Borders.empty(0, 8, 2, 8)
    return panel
}

/** iterate 值变更：即时写状态，渲染走防抖（T-Perf-04 同口径；值装配收进 renderSql 帧）。 */
internal fun SqlPreviewPanel.onIbatisIterateValuesChanged(row: IbatisIterateRow, text: String) {
    ibatisIterateValues[row.property] = text
    scheduleRender { renderSql() }
}

/** iBatis 占位符行：`#name` 标签 + jdbcType 类型提示（emptyText/tooltip）+ 值输入框。 */
internal fun SqlPreviewPanel.buildIbatisPlaceholderRow(row: IbatisPlaceholderRow, labelWidth: Int): JBPanel<JBPanel<*>> {
    val panel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 6))
    panel.add(paramLabel(row.name, labelWidth))
    val field = ExtendableTextField(16).apply {
        text = paramValues[row.name] ?: ""
        putClientProperty(PROP_FIELD_SOURCE, row.name)
        emptyText.text = ibatisEmptyTextHint(row.jdbcType)
        toolTipText = if (row.jdbcType != null) "#${row.name}:${row.jdbcType}" else "#${row.name}"
        if (text.isNotEmpty()) caretPosition = 0
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onParamFieldText(row.name, this@apply)
            override fun removeUpdate(e: DocumentEvent?) = onParamFieldText(row.name, this@apply)
            override fun changedUpdate(e: DocumentEvent?) = onParamFieldText(row.name, this@apply)
        })
        // FR-0053 / D333：多值输入的唯一入口（值框内嵌图标）
        // D337 / FR-0057：iBatis 占位符是单值绑定（`#name#`），不挂多值图标
        if (row.name in multiValueSources) installMultiValueExtension(this)
    }
    paramFields += field
    panel.add(field)
    panel.border = JBUI.Borders.empty(0, 8, 2, 8)
    return panel
}

/** `$x$` 直替行：`$name$` 标签 + 值输入框 + 行尾注入面标注（接既有 `${}` 确认闸门，不新开无闸门路径）。 */
internal fun SqlPreviewPanel.buildIbatisDollarRow(row: IbatisDollarRow, labelWidth: Int): JBPanel<JBPanel<*>> {
    val panel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 6))
    panel.add(columnLabel("$${row.name}\$", labelWidth, indentedLabelBorder()))
    val field = JBTextField(16).apply {
        text = paramValues[row.name] ?: ""
        putClientProperty(PROP_FIELD_SOURCE, row.name)
        toolTipText = MpSqlVisualizerBundle.message("panel.ibatis.dollar.tooltip")
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onParamFieldText(row.name, this@apply)
            override fun removeUpdate(e: DocumentEvent?) = onParamFieldText(row.name, this@apply)
            override fun changedUpdate(e: DocumentEvent?) = onParamFieldText(row.name, this@apply)
        })
    }
    paramFields += field
    panel.add(field)
    panel.add(
        JBLabel(MpSqlVisualizerBundle.message("panel.ibatis.dollar.note")).apply {
            foreground = PARAM_WARN_FOREGROUND
        },
    )
    panel.border = JBUI.Borders.empty(0, 8, 2, 8)
    return panel
}

/** 条件行内联值输入框（property 未被占位符行覆盖时用；与普通参数共享 paramValues 同键）。 */
internal fun SqlPreviewPanel.ibatisValueField(source: String): JBTextField =
    JBTextField(12).apply {
        text = paramValues[source] ?: ""
        putClientProperty(PROP_FIELD_SOURCE, source)
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = onParamFieldText(source, this@apply)
            override fun removeUpdate(e: DocumentEvent?) = onParamFieldText(source, this@apply)
            override fun changedUpdate(e: DocumentEvent?) = onParamFieldText(source, this@apply)
        })
    }.also { paramFields += it }

/** jdbcType → 输入框占位提示（复用既有键；不认识的类型给空提示，不做猜测）。 */
private fun ibatisEmptyTextHint(jdbcType: String?): String {
    val numeric = setOf("INTEGER", "INT", "BIGINT", "SMALLINT", "TINYINT", "DECIMAL", "NUMERIC", "FLOAT", "REAL", "DOUBLE")
    val temporal = setOf("DATE", "TIME", "TIMESTAMP", "DATETIME")
    val upper = jdbcType?.uppercase().orEmpty()
    return when {
        upper in numeric -> MpSqlVisualizerBundle.message("panel.param.emptyText.number")
        upper in temporal -> MpSqlVisualizerBundle.message("panel.param.emptyText.temporal")
        else -> ""
    }
}

// ------------------------------------------------------------------
// T-PT-02：按签名类型类别的占位提示与校验（提示不是闸门——渲染链零改动）
// ------------------------------------------------------------------

/** 参数 source 的类型类别（无类型信息 → UNKNOWN，行为=升级前）。 */

internal fun SqlPreviewPanel.paramKindOf(source: String): ParamKind =
    if (source in current?.paginationParamSources.orEmpty()) ParamKind.NUMBER
    else current?.xmlModel?.kindFor(source) ?: ParamKind.UNKNOWN

/** 占位提示（emptyText）：有类型信息按类别；UNKNOWN 走参数命名启发式（zMyBatis 同款，仅提示）。 */

internal fun SqlPreviewPanel.paramEmptyText(source: String, kind: ParamKind): String = when (kind) {
    ParamKind.NUMBER -> MpSqlVisualizerBundle.message("panel.param.emptyText.number")
    ParamKind.TEMPORAL -> MpSqlVisualizerBundle.message("panel.param.emptyText.temporal")
    ParamKind.COLLECTION -> MpSqlVisualizerBundle.message("panel.param.emptyText.collection")
    ParamKind.OBJECT -> MpSqlVisualizerBundle.message("panel.param.emptyText.object")
    ParamKind.TEXT -> ""
    ParamKind.UNKNOWN -> if (looksLikeCollectionName(source)) {
        MpSqlVisualizerBundle.message("panel.param.emptyText.collection")
    } else {
        ""
    }
}

/**
 * 集合命名启发式（T-PT-02，zMyBatis ParameterInputDialog 同款）：参数名以 `s` 结尾
 * （排除 status/address 等单数词）或含 list/ids/array/collection → 按数组提示。
 * O-111 追加（用户 demo 实测 locationStatus 误配集合占位）：排除词改**后缀匹配**——
 * 复合驼峰词（locationStatus/orderStatus/userAddress）以单数词结尾同样不是集合。
 */

internal fun SqlPreviewPanel.looksLikeCollectionName(source: String): Boolean {
    val name = source.substringAfterLast('.').lowercase()
    if (name in COLLECTION_NAME_EXCEPTIONS || COLLECTION_NAME_EXCEPTIONS.any { name.endsWith(it) }) {
        return false
    }
    if (name.contains("list") || name.contains("ids") || name.contains("array") || name.contains("collection")) {
        return true
    }
    return name.endsWith("s") && !name.endsWith("ss")
}

/** 行尾校验警示（NUMBER 非数字 / TEMPORAL 非可解析日期）：淡色标记 + tooltip 说明，不阻塞渲染。 */

internal fun SqlPreviewPanel.updateParamWarning(label: JBLabel, kind: ParamKind, value: String?) {
    val message = paramWarningOf(kind, value)
    label.text = if (message == null) "" else PARAM_WARN_MARK
    label.toolTipText = message
    label.isVisible = message != null
}


internal fun SqlPreviewPanel.paramWarningOf(kind: ParamKind, value: String?): String? {
    if (value.isNullOrBlank()) return null
    val trimmed = value.trim()
    return when (kind) {
        ParamKind.NUMBER -> if (NUMBER_REGEX.matches(trimmed)) null
        else MpSqlVisualizerBundle.message("panel.param.warn.number")
        ParamKind.TEMPORAL -> if (DATE_REGEX.matches(trimmed)) null
        else MpSqlVisualizerBundle.message("panel.param.warn.temporal")
        else -> null
    }
}

/**
 * 参数行标签（T-M19.4-01 自适应 + T-M26.3 统一列宽）：`#source` 超列宽时中段省略显示、
 * tooltip 全名（IDEA 长文本惯例，用户 T-M19.4-01"长参数名显示不全"诉求由 tooltip 兜底）。
 */

internal fun SqlPreviewPanel.paramLabel(source: String, columnWidth: Int): JBLabel = columnLabel("#$source", columnWidth)

/**
 * T-M26.3：两列行标签——统一列宽（输入框左缘对齐，IDEA 表单惯例），
 * 文本超列宽时中段省略（保留尾部）。
 *
 * T-ParamNameTruncation：全名 tooltip **无条件**设置——旧实现只在「构建那一刻判定超宽」的分支里设，
 * 而列宽会随视口变化（见 [relabelParamLabels]），一旦事后变窄就会「截断了却没有 tooltip」，
 * 正是用户「悬停也看不到全名」的成因面。标签同时登记进 [SqlPreviewPanel.paramLabelRefs]，
 * 供视口变化时原地重排（不重建左栏——重建会丢输入焦点与未保存文本）。
 */

internal fun SqlPreviewPanel.columnLabel(
    fullText: String,
    columnWidth: Int,
    border: Border? = null,
): JBLabel = JBLabel().apply {
    // T-LabelInset：边框必须在 [applyLabelColumn] **之前**落地——它带来的内边距会缩掉可绘文本
    // 宽度，度量晚于边框就等于按「没有内边距」算可用宽度（这正是真机截尾的成因）。
    if (border != null) this.border = border
    putClientProperty(PROP_LABEL_FULL_TEXT, fullText)
    applyLabelColumn(this, fullText, columnWidth)
    paramLabelRefs += ParamLabelRef(label = this, fullText = fullText)
}

/** T-ParamNameTruncation：单个标签的截断态落定（构建期与视口变化重排共用同一套度量）。 */

internal fun SqlPreviewPanel.applyLabelColumn(label: JBLabel, fullText: String, columnWidth: Int) {
    val metrics = getFontMetrics(UIUtil.getLabelFont())
    // T-LabelInset：Swing 只按「组件宽 − 内边距」画文本，放不下时它**自己**把尾部换成 `...`
    // （headless 实证：`layoutCompoundLabel(avail=70)` → `criteria.crit...`），而不是走我们的
    // [ellipsize]（那套保留尾部）。故判定必须用可绘宽度，否则最宽的标签必被 Swing 截尾。
    val insets = label.insets ?: EMPTY_INSETS
    val avail = paramLabelTextAvailPx(columnWidth, insets.left, insets.right)
    val display = if (metrics.stringWidth(fullText) > avail) ellipsize(fullText, metrics, avail) else fullText
    if (label.text != display) label.text = display
    val tooltip = wrappedLabelTooltip(fullText)
    if (label.toolTipText != tooltip) label.toolTipText = tooltip
    label.preferredSize = Dimension(columnWidth, label.preferredSize.height)
}

/**
 * T-ParamNameTruncation：tooltip 文本——短名原样，超长名改用 `<html>` 软折行。
 *
 * Swing 对**纯文本** tooltip 不做折行，单行超屏宽时会被裁掉（「悬停也看不全」的第二个成因面）；
 * 断行优先落在 `.` / `_` / `)` 之后，`criteria.criteriaValue` 这类层级名折行后仍可读。
 */

internal fun wrappedLabelTooltip(fullText: String, charsPerLine: Int = LABEL_TOOLTIP_WRAP_CHARS): String {
    if (fullText.length <= charsPerLine) return fullText
    return "<html>" + softWrapLines(fullText, charsPerLine).joinToString("<br>") { escapeTooltipHtml(it) } + "</html>"
}

/** 软折行（纯函数）：每段 ≤ [width]，优先在层级分隔符后断，找不到就硬断。 */
private fun softWrapLines(text: String, width: Int): List<String> {
    val lines = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        if (text.length - start <= width) {
            lines += text.substring(start)
            break
        }
        var end = start + width
        for (i in end downTo start + (width / 2).coerceAtLeast(1)) {
            val ch = text[i - 1]
            if (ch == '.' || ch == '_' || ch == ')') {
                end = i
                break
            }
        }
        lines += text.substring(start, end)
        start = end
    }
    return lines
}

private fun escapeTooltipHtml(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

/**
 * T-M26.3：两列行标签列宽——按最长可见标签自适应，上限跟随左栏视口宽度。
 *
 * T-ParamNameTruncation：旧实现把它算成「构建时定稿一次」（`viewport` 取自弹窗定尺前的瞬时宽度，
 * 且上限硬编码 260px），于是**拉宽弹窗、拖宽分隔条都不会变**，30 多个字符以上的名字永远截断。
 * 现改为「视口 × [LABEL_COLUMN_VIEWPORT_RATIO]，硬上限 [LABEL_COLUMN_MAX_PX]」，
 * 并由 [relabelParamLabels] 在视口变化后重算。
 */

internal fun SqlPreviewPanel.labelColumnWidth(texts: List<String>, insets: List<Int> = emptyList()): Int {
    if (texts.isEmpty()) return LABEL_COLUMN_MIN_PX
    val metrics = getFontMetrics(UIUtil.getLabelFont())
    return paramLabelColumnWidth(texts.map { metrics.stringWidth(it) }, paramScroll.viewport.width, insets)
}

/**
 * 列宽预算的纯函数形态（脱 FontMetrics/组件，headless 可直测）：内容宽度按「视口 × 比例」封顶，
 * 再夹在 [[LABEL_COLUMN_MIN_PX]]/[LABEL_COLUMN_MAX_PX] 之间；[viewportPx] <= 0（未布局）
 * 时按 [LABEL_COLUMN_FALLBACK_VIEWPORT_PX] 估算。
 */

internal fun paramLabelColumnWidth(textWidths: List<Int>, viewportPx: Int, insets: List<Int> = emptyList()): Int {
    if (textWidths.isEmpty()) return LABEL_COLUMN_MIN_PX
    val viewport = if (viewportPx > 0) viewportPx else LABEL_COLUMN_FALLBACK_VIEWPORT_PX
    val budget = (viewport * LABEL_COLUMN_VIEWPORT_RATIO).toInt()
        .coerceIn(LABEL_COLUMN_MIN_PX, LABEL_COLUMN_MAX_PX)
    // T-LabelInset：列宽是**标签总宽**，而 Swing 只用「总宽 − 内边距」画文本（见
    // [paramLabelTextAvailPx]）。需求宽度按「文本 + 该行内边距」取最大，否则最宽的标签恰好差
    // 一个内边距、必然被 Swing 截成 `criteria.crit...`（真机 2026-11-12 截图 + headless 实证）。
    val need = textWidths.indices.maxOf { textWidths[it] + (insets.getOrNull(it) ?: 0) }
    return need.coerceIn(LABEL_COLUMN_MIN_PX, budget)
}

/** T-LabelInset：标签可绘文本宽度 = 列宽 − 该标签左右内边距（Swing 按此判定是否截尾）。 */

internal fun paramLabelTextAvailPx(columnWidth: Int, leftInset: Int, rightInset: Int): Int =
    (columnWidth - leftInset - rightInset).coerceAtLeast(0)

/**
 * T-LabelInset：左栏**无边框**标签的内边距替身（`JComponent.insets` 恒非 null，这里只为
 * 省一处 `!!`/空判；数值与真实标签一致）。
 */
internal val EMPTY_INSETS = Insets(0, 0, 0, 0)

/**
 * T-LabelInset：**带左缩进**的行标签边框（foreach / iBatis iterate / `$` 直替三类行共用）——
 * 预算侧 [borderLeftInsetPx] 与绘制侧 [columnLabel] 取同一族实例，数值不会漂。
 */

internal fun indentedLabelBorder(): Border = JBUI.Borders.empty(0, LABEL_LEFT_INDENT_PX, 0, 0)

/** T-LabelInset：取边框左内边距（[JBEmptyBorder] 忽略组件参数，传 null 安全）。 */

internal fun borderLeftInsetPx(border: Border): Int = border.getBorderInsets(null).left

/** T-LabelInset：带缩进行标签的左内边距（px，未缩放值；实际值按 JBUI 缩放由 [indentedLabelBorder] 定）。 */
internal const val LABEL_LEFT_INDENT_PX = 8

/** MBG Criterion 的四个 kind 分支后缀（D13c：快照恢复时据此判定“过期勾选”）。 */
internal val KIND_BRANCH_SUFFIXES: Set<String> = setOf("noValue", "singleValue", "betweenValue", "listValue")

/** T-ParamNameTruncation：标签列宽预算常量（视口比例 / 硬上下限 / 未布局兜底视口 / tooltip 折行宽度）。 */
internal const val LABEL_COLUMN_VIEWPORT_RATIO = 0.55
internal const val LABEL_COLUMN_MAX_PX = 480
internal const val LABEL_COLUMN_MIN_PX = 80
internal const val LABEL_COLUMN_FALLBACK_VIEWPORT_PX = 640
internal const val LABEL_TOOLTIP_WRAP_CHARS = 64

/** T-ParamNameTruncation：视口变化 → 重排的防抖窗口（拖分隔条时连续触发，按次重排会抖）。 */
internal const val LABEL_RELABEL_DEBOUNCE_MS = 120

/** T-ParamNameTruncation：左栏标签/复选框的截断态登记（视口变化后原地重排的依据）。 */
internal data class ParamLabelRef(val label: JBLabel, val fullText: String)

internal data class ParamCheckRef(
    val box: JCheckBox,
    val fullText: String,
    /** 行尾标注预留宽度（R49 求值探镜）；无标注为 0。 */
    val reservePx: Int,
    /** 未被截断时沿用的原有提示（条件语义/flagSource 提示）。 */
    val fallbackTooltip: String?,
    /** D324：本行Σ值输入框 preferred 宽（无值输入框的 XML / iBatis / 复选框-only 行为 0）。 */
    val valueFieldsReservePx: Int = 0,
    /** D324：本行子件数（含复选框自身），用于 hgap 间隔数。 */
    val rowChildCount: Int = 1,
)

/**
 * T-ParamNameTruncation：视口尺寸变化后重排（防抖由调用方 [scheduleParamLabelRelabel] 负责）。
 * 只改已有标签的文本/首选尺寸/tooltip；不重建左栏、不碰参数值状态表与召回链。
 */

internal fun SqlPreviewPanel.relabelParamLabels() {
    if (paramLabelRefs.isEmpty() && paramCheckRefs.isEmpty()) return
    val metrics = getFontMetrics(UIUtil.getLabelFont())
    val columnWidth = paramLabelColumnWidth(
        paramLabelRefs.map { metrics.stringWidth(it.fullText) },
        paramScroll.viewport.width,
        // T-LabelInset：重排时边框已落地，直接读各行真实内边距（与构建期同口径）
        paramLabelRefs.map { it.label.insets?.let { i -> i.left + i.right } ?: 0 },
    )
    paramLabelRefs.forEach { applyLabelColumn(it.label, it.fullText, columnWidth) }
    val boxBudget = checkBoxMaxWidth()
    paramCheckRefs.forEach { ref ->
        // D324：重排与构建期走同一口径——值输入框宽度同样从预算里扣（否则缩窄视口后标签
        // 又按「不含值输入框」的旧预算铺开，横向滚动条复现）
        applyCheckBoxLabel(
            ref.box,
            ref.fullText,
            checkBoxMaxWidth(
                ref.reservePx,
                CONDITION_ROW_HGAP,
                ref.rowChildCount,
            ),
            ref.fallbackTooltip,
        )
    }
    paramPanel.revalidate()
    paramPanel.repaint()
}

/** T-ParamNameTruncation：左栏视口变化 → 防抖登记一次重排（Alarm 随面板 Disposer 树释放）。 */

internal fun SqlPreviewPanel.scheduleParamLabelRelabel() {
    val alarm = labelRelabelAlarm
        ?: com.intellij.util.Alarm(com.intellij.util.Alarm.ThreadToUse.SWING_THREAD, this)
            .also { labelRelabelAlarm = it }
    alarm.cancelAllRequests()
    alarm.addRequest({ relabelParamLabels() }, LABEL_RELABEL_DEBOUNCE_MS)
}

/**
 * T-ParamNameTruncation：复选框标签截断态落定——被截断时 tooltip 换成全名（T-M26.3 既有口径），
 * 未被截断时退回行内原有提示；构建期与视口变化重排共用。
 */

internal fun SqlPreviewPanel.applyCheckBoxLabel(
    box: JCheckBox,
    fullText: String,
    maxWidth: Int,
    fallbackTooltip: String?,
) {
    val display = checkBoxText(fullText, maxWidth)
    if (box.text != display) box.text = display
    val tooltip = if (display != fullText) wrappedLabelTooltip(fullText) else fallbackTooltip
    if (box.toolTipText != tooltip) box.toolTipText = tooltip
}

/** T-ParamNameTruncation：复选框标签登记（全名 + 标注预留宽度 + 未截断时的原有提示）。 */

internal fun SqlPreviewPanel.registerCheckBoxLabel(
    box: JCheckBox,
    fullText: String,
    reservePx: Int,
    fallbackTooltip: String?,
    /** D324：本行Σ值输入框 preferred 宽（XML / iBatis / 复选框-only 行不传 ⇒ 0，行为不变）。 */
    valueFieldsReservePx: Int = 0,
    /** D324：本行子件数（含复选框），用于重排期按同一口径算 hgap。 */
    rowChildCount: Int = 1,
) {
    paramCheckRefs += ParamCheckRef(
        box, fullText, reservePx, fallbackTooltip, valueFieldsReservePx, rowChildCount,
    )
}

/**
 * T-M26.3：长文本中段省略——保留尾部（bind 字段名/参数名尾部有意义），超宽时显示 `头…尾`。
 *
 * 度量以 `(String) -> Int` 注入（[ellipsizeMiddle] 纯函数），使 meta 行的宽度预算组装
 * （[metaLineWithinBudget]）可脱 FontMetrics 单测。
 */

internal fun SqlPreviewPanel.ellipsize(text: String, metrics: FontMetrics, maxWidth: Int): String =
    ellipsizeMiddle(text, { metrics.stringWidth(it) }, maxWidth)

/**
 * T-ConditionRowWidthBudget（D324）S0 取证读数（500px 分栏 → 视口 250，带 1 个值输入框的条件行）：
 *
 * ```
 * viewport.width            = 250
 * condRow preferredSize.w   = 277  (= paramPanel 最宽子件 ⇒ 撑出横向滚动条)
 * condRow insets            = 左 8 + 右 8 = 16
 * FlowLayout                = hgap 4（2 个间隔 = 8）
 * Σ child preferredSize.w   = 245
 *   JCheckBox   101（insets 4+4，icon=null，iconTextGap=4，文本度量 76）
 *   JBTextField  92（JBTextField(8) 的值输入框）
 * ```
 *
 * 旧预算 `viewport - 56` 只覆盖「insets 16 + 图标带约 20 + 少量余量」，**值输入框 92 与 hgap 8
 * 完全没进预算**——这才是 1px 溢出的真源（差额量级实际是 92+8 的量级，只因该行标签恰好只有
 * 76px 宽、离预算上限还有富余，才表现为「差一点点」）。
 *
 * 改成按行实测：标签预算 = 视口 − 行内固定开销（insets + hgap×间隔数 + 图标列 + 图标与文本间距
 * + Σ 非复选框子件 preferred 宽 + 探镜标注预留）。无值输入框的行（XML / iBatis / 复选框-only）
 * 固定开销里没有值输入框项，预算与旧口径持平，行为不变。
 *
 * 单一来源仍是本函数，调用点不变（[buildConditionRow] / [buildXmlConditionRow] /
 * [buildIbatisConditionRow] / [relabelParamLabels]）。
 */
/**
 * D324-A（用户拍板）：条件行容器——流式排布，放不下就按视口宽换行。
 *
 * 天然 preferred 宽是「所有子件排一行」之和；带值输入框 + 行尾探镜标注的行在 500px 分栏
 * （视口 250）下实测 261 > 250，会把参数面板撑出横向滚动条。标签预算已经压到下限
 * （`MIN_CHECKBOX_TEXT_WIDTH`）仍差 11px，物理上排不下——所以这里把 preferred 宽**钳到视口**，
 * 并按 FlowLayout 同一套规则算出换行后的高度：信息一点不丢，只是折成两行（与标题行 D322 同思路）。
 *
 * 视口未布局（<=0）或天然宽度本来就放得下时，行为与旧版逐像素一致。
 */
internal fun SqlPreviewPanel.conditionRowPanel(): JBPanel<JBPanel<*>> =
    object : JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, CONDITION_ROW_HGAP, 2)) {
        override fun getPreferredSize(): Dimension {
            val natural = super.getPreferredSize()
            val viewportWidth = paramScroll.viewport.width
            if (viewportWidth <= 0 || natural.width <= viewportWidth) return natural
            val contentWidth = viewportWidth - insets.left - insets.right
            if (contentWidth <= 0) return natural
            var lineWidth = 0
            var lineHeight = 0
            var total = insets.top
            for (child in components) {
                if (!child.isVisible) continue
                val childSize = child.preferredSize
                if (lineWidth > 0 && lineWidth + CONDITION_ROW_HGAP + childSize.width > contentWidth) {
                    total += lineHeight + (layout as FlowLayout).vgap
                    lineWidth = 0
                    lineHeight = 0
                }
                lineWidth += (if (lineWidth == 0) 0 else CONDITION_ROW_HGAP) + childSize.width
                lineHeight = maxOf(lineHeight, childSize.height)
            }
            total += lineHeight + insets.bottom
            return Dimension(viewportWidth, maxOf(total, natural.height))
        }
    }

internal fun SqlPreviewPanel.checkBoxMaxWidth(
    /** 本行除复选框以外的子件（值输入框 / 行尾标注 / 提示标注）——按实测宽度从视口里扣。 */
    rowExtraWidth: Int = 0,
    /** 本行 FlowLayout 的 hgap（与 buildConditionRow 的 FlowLayout(LEFT, 4, 2) 一致）。 */
    rowHgap: Int = CONDITION_ROW_HGAP,
    /** 本行子件个数（含复选框本身）——hgap 间隔数 = 子件数 − 1。 */
    rowChildCount: Int = 1,
): Int {
    val viewport = paramScroll.viewport.width
    // 构建期视口可能尚未布局（headless/首帧）：退回滚动区自身宽度，再不行才用兜底常数。
    // 只认 0/负数，避免把真实窄视口误判成「未布局」。
    val effectiveViewport = when {
        viewport > 0 -> viewport
        paramScroll.width > 0 -> paramScroll.width
        else -> return CHECKBOX_BUDGET_FALLBACK_PX
    }
    // 复选框自身的非文本开销（insets + 图标列 + iconTextGap）按**实测**反推，不信任常数：
    // JCheckBox 的 preferredSize − 文本度量 即这部分，随 LAF/字体/DPI 自动跟上。
    val chrome = checkboxChromeWidthPx()
    val fixed = CONDITION_ROW_INSET_LR_PX * 2 + rowHgap * (rowChildCount - 1).coerceAtLeast(0) +
        chrome + rowExtraWidth
    // 视口已知时不设 280 上限：上限的存在意义只是「未布局时别无限放大」，宽面板下继续截断标签
    // 与「预算按行实测」的目标相反（800px 分栏实测曾被这条截成 `...an…ation_id = ?`）。
    return (effectiveViewport - fixed).coerceAtLeast(MIN_CHECKBOX_TEXT_WIDTH)
}

/**
 * D324：`JCheckBox` 的非文本开销实测值（insets 4+4 + 图标列 + iconTextGap 4）。
 *
 * 用一个与真实复选框同字体、同 LAF 的探针量：`preferredSize.width − 文本度量宽`。
 * 量不到时回退 [CHECKBOX_ICON_RESERVE_PX]（S0 实测 17）。
 */
internal fun SqlPreviewPanel.checkboxChromeWidthPx(): Int {
    val probe = JCheckBox(PROBE_TEXT)
    probe.font = checkBoxFont
    val textWidth = probe.getFontMetrics(probe.font).stringWidth(PROBE_TEXT)
    val measured = probe.preferredSize.width - textWidth
    return if (measured > 0) measured else CHECKBOX_ICON_RESERVE_PX
}

/** D324：量复选框非文本开销用的探针文案（只用其度量，不显示）。 */
private const val PROBE_TEXT = "Xg"

/**
 * D324：条件行里**不属于标签**的固定开销（px）——按 A 案由真实子件实测得出。
 *
 * - `insets`：行边框 `JBUI.Borders.empty(0, 8, 2, 8)` ⇒ 左 8 + 右 8 = 16（S0 实测 condRow.insets）
 * - `hgap × (子件数 − 1)`：FlowLayout 每个间隔 4px（S0 实测 hgap=4；3 子件 ⇒ 8）
 * - 图标列 + 图标与文本间距：复选框自身的 insets 左 4 + 图标列 + iconTextGap 4。
 *   `icon` 为 null 时 Swing 仍按默认图标列记账（S0 实测 JCheckBox pref 101 = 4 + 13 + 4 + 76 + 4），
 *   故按复选框 preferred 与文本度量的实测差反推，不写死常数。
 * - `rowExtraWidth`：值输入框 / 行尾标注等实测 preferred 之和。
 *
 * @param rowExtraWidth 本行非复选框子件 preferred 宽之和
 * @param rowHgap 本行 FlowLayout hgap
 * @param rowChildCount 本行子件数（含复选框）
 */
internal fun SqlPreviewPanel.conditionRowFixedOverhead(
    rowExtraWidth: Int,
    rowHgap: Int = CONDITION_ROW_HGAP,
    rowChildCount: Int = 1,
): Int {
    val insets = rowInsetsWidth()
    val gaps = rowHgap * (rowChildCount - 1).coerceAtLeast(0)
    return insets + gaps + rowExtraWidth + CHECKBOX_ICON_RESERVE_PX
}

/** D324：条件行左右 insets 实测（边框 `empty(0, 8, 2, 8)` ⇒ 16；未布局时回退同一常量）。 */
private fun rowInsetsWidth(): Int = CONDITION_ROW_INSET_LR_PX * 2

/** 复选框图标列 + 图标与文本间距的预留（按 JCheckBox 实测反推：pref 101 − insets 4/4 − 文本 76 ≈ 17）。 */
internal const val CHECKBOX_ICON_RESERVE_PX = 17

/** 条件行 FlowLayout 的水平间隔（与 buildConditionRow 的 `FlowLayout(LEFT, 4, 2)` 同源）。 */
internal const val CONDITION_ROW_HGAP = 4

/** 条件行边框左右内边距（与 `JBUI.Borders.empty(0, 8, 2, 8)` 同源）。 */
internal const val CONDITION_ROW_INSET_LR_PX = 8

/** 未布局时（viewport ≤ 0）的标签预算兜底——保持旧口径的 280 上限，行为不变。 */
internal const val CHECKBOX_BUDGET_FALLBACK_PX = 280

/** 标签预算上限（宽面板下不无限放大，旧口径同值）。 */
internal const val CHECKBOX_BUDGET_MAX_PX = 280

/** 复选框字体（与渲染一致，截断度量用——UIUtil.getLabelFont 与复选框字体在 headless 下可能不一致）。 */

internal fun SqlPreviewPanel.checkBoxText(raw: String, maxWidth: Int = checkBoxMaxWidth()): String {
    val metrics = getFontMetrics(checkBoxFont)
    return if (metrics.stringWidth(raw) > maxWidth) ellipsize(raw, metrics, maxWidth) else raw
}

/** 普通参数值变更：更新回填表并重渲染 SQL（T-Perf-04：重渲染防抖——逐键全量重生成+格式化
 *  +重分词在大 SQL 下构成卡顿；paramValues 即时更新，渲染合并到停顿后一次）。 */

internal fun SqlPreviewPanel.onParamChanged(source: String, value: String) {
    paramValues[source] = value
    scheduleRender { renderSql() }
    saveToHistory()
}

/**
 * T-HibDualCapture：参数框文本变更（含导入回填等程序化 setText 触发的文档事件）——
 * tooltip 随值同步，其余走既有回填链路。
 * T-PT-02：行尾校验警示随值同步（默认参数无警示标，调用方为 buildParamRow）。
 */

internal fun SqlPreviewPanel.onParamFieldText(
    source: String,
    field: JBTextField,
    warnLabel: JBLabel? = null,
    kind: ParamKind = ParamKind.UNKNOWN,
) {
    field.toolTipText = paramTooltip(source, field.text)
    warnLabel?.let { updateParamWarning(it, kind, field.text) }
    onParamChanged(source, field.text)
}

/** T-HibDualCapture：参数框 tooltip——`#source = 完整值`，框宽放不下的长值以此兜底可见。 */

internal fun SqlPreviewPanel.paramTooltip(source: String, value: String?): String =
    "#$source" + if (value.isNullOrEmpty()) "" else " = $value"


// ------------------------------------------------------------------
// P-05：参数批量导入 / 历史召回
// ------------------------------------------------------------------

/**
 * P-05.1：弹参数导入手动输入弹窗（工具栏按钮触发）。
 * 默认回显当前 SQL 参数（JSON 格式），用户可在此基础上修改后导入。
 * 用户粘贴/编辑文本后走 [ParamImportParser.parse] → [importParams] 回填。
 */

internal fun SqlPreviewPanel.importParamsFromClipboard() {
    val proj = project ?: return
    // 有参数时预填当前 paramValues（JSON 格式），无参数时弹空框 + 占位示例
    val preFill = if (paramValues.isEmpty()) null else serializeParamsToJson()
    ParamImportDialog(proj, preFill) { input ->
        importParams(ParamImportParser.parse(input))
    }.show()
}

/**
 * P-05.1：将当前 paramValues 序列化为 JSON 字符串（自实现，不依赖 Jackson）。
 * 过滤空值参数（未填写的不显示），key 按插入顺序排列。
 */

internal fun SqlPreviewPanel.serializeParamsToJson(): String {
    val allSources = buildAllSources()
    val entries = paramValues.entries
        .filter { it.value.isNotEmpty() }
        .joinToString(",\n") { (key, value) ->
            val outKey = shortestUniqueKey(key, allSources)
            val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
            """  "$outKey": "${escaped}""""
        }
    return if (entries.isEmpty()) "" else "{\n$entries\n}"
}

/**
 * T-ParamImportColumnKey：预填键取最短唯一形态——末段在全部 source 中唯一时用列名
 * （`status`），否则保留完整 source（多实体同名列需要前缀消歧）。导入侧
 * [resolveSource] 同时接受两种形态。
 */
private fun shortestUniqueKey(source: String, sources: Set<String>): String {
    val segment = source.substringAfterLast('.')
    if (segment == source || segment.isEmpty()) return source
    return if (sources.count { it.substringAfterLast('.') == segment } == 1) segment else source
}

/**
 * P-05：按 source 模糊匹配导入参数值并回填。
 *
 * 模糊匹配规则：key ≡ source 或 key ≡ `#source`。
 * 回填 paramValues + 更新对应输入框文本 + 触发 renderSql()。
 * 未匹配项计入通知。
 *
 * @param params 导入的参数映射（key → value）
 */

internal fun SqlPreviewPanel.importParams(params: Map<String, String>) {
    if (params.isEmpty()) {
        showImportResult(0, 0, emptyList(), isEmptyClipboard = true)
        return
    }
    val allSources = buildAllSources()
    var matched = 0
    val unmatchedKeys = mutableListOf<String>()
    params.forEach { (key, value) ->
        val source = resolveSource(key, allSources)
        if (source != null) {
            paramValues[source] = value
            syncParamFieldText(source, value)
            matched++
        } else {
            unmatchedKeys += key
        }
    }
    renderSql()
    showImportResult(matched, unmatchedKeys.size, unmatchedKeys, isEmptyClipboard = false)
}

/** P-05：构建当前面板所有参数 source 集合（用于模糊匹配）。 */

internal fun SqlPreviewPanel.buildAllSources(): Set<String> {
    val result = current ?: return emptySet()
    val sources = linkedSetOf<String>()
    sources += result.unresolvedParams
    result.previewModel?.conditionViews?.forEach { view ->
        view.valueSources.ifEmpty { listOfNotNull(view.valueSource) }.forEach { sources += it }
    }
    result.batchModel?.toggleColumns?.forEach { sources += it.source }
    result.batchModel?.fixedColumns?.forEach { sources += it.source }
    result.xmlModel?.forEachViews?.forEach { sources += it.collectionExpr }
    return sources
}

/**
 * P-05.1：模糊匹配 source（三级 fallback）。
 *
 *  1. 精确命中（key ≡ source）
 *  2. 去 `#` 前缀精确命中（key ≡ `#source`）
 *  3. 驼峰/下划线互转命中（`userName` ≡ `user_name`）
 *
 * 精确匹配优先，互转匹配兜底，避免风格差异导致漏匹配。
 */

internal fun SqlPreviewPanel.resolveSource(key: String, sources: Set<String>): String? {
    // 1. 精确命中
    if (sources.contains(key)) return key
    // 2. 去 # 前缀精确命中
    val stripped = if (key.startsWith("#")) key.substring(1) else key
    if (sources.contains(stripped)) return stripped
    // 3. 驼峰/下划线互转命中
    val snake = CaseFormatUtil.camelToSnake(stripped)
    if (sources.contains(snake)) return snake
    val camel = CaseFormatUtil.snakeToCamel(stripped)
    if (sources.contains(camel)) return camel
    // 4. 末段唯一匹配（T-ParamImportColumnKey）：wrapper 预览的 source 带实体变量前缀
    //    （`order.status`——BatchOperationConverter.entityPrefix 取调用首参表达式，不是 SQL 别名），
    //    用户按列名导入（`status`）应唯一命中；多实体同名列（歧义）保持未匹配，不猜。
    val segment = stripped.substringAfterLast('.')
    if (segment.isNotEmpty()) {
        val variants = setOf(segment, CaseFormatUtil.camelToSnake(segment), CaseFormatUtil.snakeToCamel(segment))
        val matches = sources.filter { it.substringAfterLast('.') in variants }
        if (matches.size == 1) return matches.single()
    }
    return null
}

/** P-05：同步参数输入框文本（导入回填时更新 UI 显示）。 */

internal fun SqlPreviewPanel.syncParamFieldText(source: String, value: String) {
    // T-DevAcceptFix ⑤（20261006 验收）：按 source 锚点显式映射——原实现以 paramValues 插入序
    // 对位 paramFields 行序（currentParamFieldIndex），方案切换后 map 重填序=另一方案快照保存序，
    // 与其后的面板行构建序漂移时回写错位（值写进别家输入框）。锚点挂在输入框 clientProperty 上，
    // 与任何遍历序解耦。反向验证读数：退回插入序对位，跨方案键序漂移用例即 ComparisonFailure 红。
    // D255：同 source 可能有多个输入框（逐列展开的批量条件共用键时，历史上 setEntity 就是 15 框共用一个
    // `"?"`）。写回必须覆盖全部同键字段——只写 firstOrNull 会让清除/召回只改第一个框，可见值与
    // paramValues 分叉（用户看到的「点清除没清干净、重开预览才正常」）。
    paramFields.forEach { field ->
        if (field.getClientProperty(PROP_FIELD_SOURCE) == source && field.text != value) {
            field.text = value
        }
    }
}

/**
 * P-05：显示导入结果通知。
 *
 * @param matched    匹配数
 * @param unmatched  未匹配数
 * @param unmatchedKeys 未匹配的 key 列表
 * @param isEmptyClipboard 是否剪贴板无有效内容（true=空内容提示，false=匹配结果提示）
 */

internal fun SqlPreviewPanel.showImportResult(matched: Int, unmatched: Int, unmatchedKeys: List<String>, isEmptyClipboard: Boolean) {
    // T-Perf-20：空剪贴板提示是**纯行内状态更新**（不弹任何窗），与下面的通知分支性质不同，
    // 故前置到测试模式闸门之前——闸门只为避开 Messages/TestDialog 拦截器，行内提示无此依赖，
    // 前置后该提示态可被 headless 测试驱动（T-SourceJumpFunnel P6 的 tooltip 契约据此断言）。
    if (isEmptyClipboard) {
        showEmptyClipboardHint()
        return
    }
    // 测试环境跳过弹窗（Messages 在 test mode 下触发 TestDialog 拦截器抛异常）
    if (ApplicationManager.getApplication().isUnitTestMode) return
    val title = MpSqlVisualizerBundle.message("panel.param.import.result.title")
    val proj = project ?: return
    when {
        unmatched == 0 -> {
            // T-UiNative T-UN-02：导入结果改轻通知（原模态弹窗——纯告知无需打断）
            runCatching {
                Notification(
                    NOTIFICATION_GROUP_ID,
                    title,
                    MpSqlVisualizerBundle.message("panel.param.import.result.success", matched),
                    NotificationType.INFORMATION,
                ).notify(proj)
            }
        }
        else -> {
            // T-UiNative T-UN-02：部分匹配改轻通知（原模态警示框；WARNING 保留原警示图标语义）
            runCatching {
                Notification(
                    NOTIFICATION_GROUP_ID,
                    title,
                    MpSqlVisualizerBundle.message(
                        "panel.param.import.result.partial", matched, unmatched, unmatchedKeys.joinToString(", "),
                    ),
                    NotificationType.WARNING,
                ).notify(proj)
            }
        }
    }
}

/**
 * T-Perf-20：空剪贴板（未识别到有效参数）的**行内**提示——元信息行红字 + 错误复制按钮可见，
 * 不弹模态框（toast 语义：下次 [updateMeta] 覆盖）。
 *
 * T-SourceJumpFunnel P6 修复：提示态 tooltip 由「覆写」改「拼接」——[updateMeta] 写入的
 * [metaTooltipBase]（T-StackHoverUi 起只含 meta/警示/perf，完整调用链在悬停弹层）不能被提示
 * 覆写丢掉——故提示态按「提示 + 换行 + 基线」拼接，
 * 本字段是拼接的基线来源（也保证提示重复触发时幂等，不会叠加自身）。
 *
 * P10 修复（2026-09-20 真机走查发现）：提示此前**只写** `metaLabel.text`，不进 [metaLineHead] /
 * [metaLineText]。而 `errorCopyButton.isVisible = true` 会改变工具栏理想宽 → topRow 重排 →
 * 紧接着的 [applyMetaTruncation]（预算变了故不短路）用旧的 `metaLineText` 把提示**当场覆盖**——
 * 真机走查实测「提示态根本看不到」（红字与复制按钮都没出现），即本项此前只在单测里成立。
 * 现把提示写进同一套分段缓存并复位 [lastMetaBudget]，可见行统一由 [applyMetaTruncation] 收口渲染
 * （含宽度预算与 perf 段），提示因此参与布局且不再被覆盖；`toast 语义`不变——下次 [updateMeta]
 * 重写分段缓存即覆盖。
 */

internal fun SqlPreviewPanel.showEmptyClipboardHint() {
    val hint = MpSqlVisualizerBundle.message("panel.param.import.result.empty")
    currentWarning = hint
    val hintLine = "⚠ $hint"
    metaLineHead = hintLine
    metaLineDigest = ""
    metaLineText = hintLine
    lastMetaBudget = -1
    metaLabel.toolTipText = if (metaTooltipBase.isEmpty()) hint else "$hint\n$metaTooltipBase"
    metaLabel.foreground = JBColor.namedColor("ErrorForeground", JBColor.RED)
    // D309 结论：这里**保持直写 true**，不改成 hasCopyableMessage()。本函数上一行已把
    // currentWarning 置成提示文案——它是「警示槽的临时占用者」（toast 语义，下次 updateMeta 覆盖），
    // 因此两种写法恒等价，改用判据只是多一层间接；且本提示与 perf 无因果关系，perf 段是否在场
    // 不该成为本按钮出现的理由（真实理由是 alert 槽非空）。copyError() 此时复制提示本身
    // （警示槽非空 → 错误优先，D320 前是「提示 + 当前 perf 段」），不存在「按钮出现但复制空」。
    //
    // D320 修订：可见性之外**文案必须一起刷**——本函数不走 updateMeta，若只写 isVisible，
    // 上一轮只有诊断建议时留下的「复制诊断信息」文案会残留在这条提示上（提示属警示槽，
    // 该显示「复制错误信息」），点下去的复制内容也会是警示槽而非诊断。故改调单一入口
    // [applyCopyButtonState]（D309 的「恒等价」结论不变：此处 kind 恒为 ERROR）。
    applyCopyButtonState()
    applyMetaTruncation()
}

/** P-05：计算当前预览的缓存键（R22 T-01 起：无表名以 SQL 文本规范化指纹为键，恒非 null）。 */

internal fun SqlPreviewPanel.historyCacheKey(): String? {
    val result = current ?: return null
    val tableName = result.tableName
    // 缺陷②修复：优先用「注入前」稳定文本当指纹种子——逻辑删除/多租户等拦截器模拟会改写
    // result.sql，直接拿它算键会让开关一切换就召回 miss（已回填参数退回占位符）。
    val rawSql = result.historyFingerprintSeed ?: result.sql
    // T-PresetMethodScope：追加声明作用域——同一段 SQL 写在两个方法里不再共用预设与参数历史；
    // 无方法上下文（日志/历史双击）保持旧键。
    return paramHistoryCache.computeKey(tableName, rawSql, result.originScopeKey.ifEmpty { null })
}

/**
 * P-05：从历史缓存召回参数值（showResult 后调用）。
 *
 * 命中时按 source 回填（用户已输入值优先，不覆盖）。
 * 召回成功显示淡入提示。
 *
 * R22 T-02/T-03：快照特殊键一并还原——`__chk__:<id>`=1/0 勾选态（1 加 0 移，可复现
 * 「关掉默认勾选」的方案）、`__fnull__:<expr>`=1 foreach null 勾选、`__fev__:<expr>`=
 * 逗号分隔 foreach 权威值（还原权威 map + 同步可见输入框）。还原后 renderSql 收敛。
 */



/**
 * T-PresetMethodBinding：当前预览实际存在的参数来源（回落白名单——只回填这些行）。
 *
 * 为什么不用 `paramValues.keys`：方案切换路径先 [clearParamStateForSchemeSwitch] 清场，
 * 到召回时 paramValues 已空，白名单会把所有参数都挡掉。这里从结果模型取「当前 SQL 有哪些来源」。
 */
internal fun SqlPreviewPanel.currentParamSources(): Set<String> {
    val result = current ?: return emptySet()
    val sources = linkedSetOf<String>()
    sources += result.unresolvedParams
    result.previewModel?.conditionViews.orEmpty().forEach { view ->
        sources += view.valueSources
        view.valueSource?.let(sources::add)
    }
    result.batchModel?.let { model ->
        model.toggleColumns.forEach { sources += it.source }
        model.fixedColumns.forEach { sources += it.source }
    }
    result.xmlModel?.let { model -> model.forEachViews.forEach { sources += it.collectionExpr } }
    return sources
}

internal fun SqlPreviewPanel.recallFromHistory() {
    val key = historyCacheKey() ?: return
    val cached = paramHistoryCache.recall(key)
    // T-PresetMethodBinding：同一方法里改了 SQL（键的 SQL 指纹段变化）时，精确键与旧键都未命中，
    // 按「该方案在该方法下最近一次保存」回落。回落只恢复参数值与 FieldFill——结构态（勾选/foreach）
    // 不参与，见下方分支；且只回填当前面板存在的 source（白名单），防止旧参数名越积越多。
    val recovered = if (cached == null) paramHistoryCache.recallRecent(key) else null
    val history = cached ?: recovered ?: historySnapshotFallback(key) ?: return
    if (history.isEmpty()) return
    // 回落来源只回填当前预览真实存在的参数（不能用 paramValues.keys：方案切换前刚被清场）
    val allowedSources = if (recovered != null) currentParamSources() else emptySet()
    var applied = 0
    var stateRestored = false
    history.forEach { (source, value) ->
        when {
            source.startsWith(FieldFillSimulation.SNAPSHOT_PREFIX) -> {
                // SQL 历史快照无权恢复模拟值；只接受当前代际的参数预设缓存（精确或同方法回落）
                val fieldSource = source.removePrefix(FieldFillSimulation.SNAPSHOT_PREFIX)
                if ((cached != null || recovered != null) && fieldFillPreview === current &&
                    paramHistoryCache.isCurrentGeneration() &&
                    fieldSource in fieldFillFields && fieldFillValues[fieldSource].isNullOrEmpty()) {
                    fieldFillValues[fieldSource] = value
                    fieldFillFields[fieldSource]?.text = value
                    stateRestored = true
                }
            }
            source.startsWith(SNAPSHOT_CHK) -> {
                // T-PresetMethodBinding：跨 SQL 回落不恢复勾选态——条件 id 是按解析序递增的序号，
                // SQL 增删条件后整体移位，套用旧快照会把勾选落到别的条件上（错位比丢失更难排查）。
                // T-PreviewOpenPerfM2 P8：按「相对当时默认基线」的**差异**恢复。快照里的 SNAPSHOT_CHK
                // 是全量勾选态，直接覆盖会把规则升级后的新默认（profile 抑制 / choose 组归并 /
                // M2 真实 kind）整体冲掉；无基线键的旧快照（升级前保存）一律不应用。
                if (recovered == null) {
                    val id = source.removePrefix(SNAPSHOT_CHK)
                    val baseValue = history[SNAPSHOT_CHK_BASE + id]
                    // D13c：MBG 无元素注入时 kind 分支已收敛到 singleValue（D13b），快照不得再把它打开——
                    // 否则旧方案里那次手动勾选会重放，面板上出现「勾着却永远轮不到」的 betweenValue。
                    val kindBranch = id.substringAfterLast('.') in KIND_BRANCH_SUFFIXES
                    // 只在「无元素注入」这一档拦（D13b 的收敛口径）；有 M2 元素时 kind 由数据决定，
                    // 用户显式勾过就照旧恢复。
                    val noInjection = current?.xmlModel?.collectionElements.isNullOrEmpty()
                    val defaultKeepsIt = current?.xmlModel?.defaultState()?.enabledIds?.contains(id) == true
                    val staleKindRestore = value == "1" && kindBranch && noInjection && !defaultKeepsIt
                    if (baseValue != null && !staleKindRestore && (value == "1") != (baseValue == "1")) {
                        if (value == "1") enabledIds.add(id) else enabledIds.remove(id)
                        stateRestored = true
                    }
                }
            }
            source.startsWith(SNAPSHOT_FNULL) -> {
                if (recovered == null) {
                    val expr = source.removePrefix(SNAPSHOT_FNULL)
                    if (value == "1") xmlForEachNulls.add(expr) else xmlForEachNulls.remove(expr)
                    stateRestored = true
                }
            }
            source.startsWith(SNAPSHOT_FEV) -> {
                val expr = source.removePrefix(SNAPSHOT_FEV)
                // D12：注入集合的值框已只读且不回显——历史里的旧值不再恢复（否则会显示成
                // 「框里有值但改不动」，反而更像 bug）。
                val injected = current?.xmlModel?.collectionElements?.containsKey(expr) == true
                if (recovered == null && !injected) {
                    // FR-0052 / D332：快照里的值可能是 `'a', 'b'` / 换行形态（与写入侧同源解析）
                    val values = MultiValueInput.parse(value)
                    if (values.isNotEmpty()) {
                        xmlForEachValues[expr] = values
                        // 首次召回尚无字段监听，必须在渲染映射前同步展开长度，不能依赖文本变更补齐。
                        xmlForEachCounts[expr] = values.size
                        xmlForEachValueFields.firstOrNull { it.first == expr }?.second?.text = value
                        stateRestored = true
                    }
                }
            }
            // 用户已输入值优先（不覆盖）；回落来源只认当前预览存在的参数名
            else -> {
                if (recovered != null && source !in allowedSources) return@forEach
                if (paramValues[source].isNullOrEmpty()) {
                    paramValues[source] = value
                    syncParamFieldText(source, value)
                    applied++
                }
            }
        }
    }
    if (stateRestored) syncToggleChecksFromState()
    if (applied > 0 || stateRestored) {
        renderSql()
    }
}

/** R22 T-02：把当前状态集同步到可见勾选框（召回路径——勾选框初始态在渲染时定型，
 *  召回发生在面板已建之后，须显式回写 isSelected）。 */

internal fun SqlPreviewPanel.syncToggleChecksFromState() {
    (conditionCheckBoxes + batchCheckBoxes).forEach { cb ->
        val id = cb.getClientProperty(PROP_TOGGLE_ID) as? String ?: return@forEach
        cb.isSelected = id in enabledIds
    }
    xmlForEachNullBoxes.forEach { cb ->
        val expr = cb.getClientProperty(PROP_FOREACH_NULL) as? String ?: return@forEach
        cb.isSelected = expr in xmlForEachNulls
    }
}

/** R22 T-02：参数历史快照构建——paramValues 之外并入勾选态与 foreach 权威态：
 *  - `__chk__:<id>` = "1"/"0"：条件/批量勾选**全量 1/0 编码**（可见组件逐个枚举 + enabledIds
 *    残留项补 "1"）——只存 "1" 无法复现「关掉默认勾选」的方案；
 *  - `__fnull__:<expr>` = "1"：foreach null 勾选（默认态=未勾，只存勾选侧）；
 *  - `__fev__:<expr>` = 逗号分隔值：foreach 集合权威值（空值不存=默认展开）。 */

internal fun SqlPreviewPanel.buildHistorySnapshot(): Map<String, String> {
    val snapshot = paramValues.toMutableMap()
    if (paramHistoryCache.isCurrentGeneration()) {
        fieldFillValues.forEach { (source, value) ->
            if (value.isNotEmpty()) snapshot[FieldFillSimulation.SNAPSHOT_PREFIX + source] = value
        }
    }
    val seenToggles = mutableSetOf<String>()
    // T-PreviewOpenPerfM2 P8：同时记录「当时的默认基线」。
    // - XML 链：= defaultState().enabledIds（规则升级后基线变化，召回只应用用户的改变）；
    // - 其他链（Wrapper/JPA，无 defaultState）：基线全 "0" ⇒ 差异＝全部勾选项，召回等价于旧的
    //   「全量还原」语义，行为不变。
    val defaults = current?.xmlModel?.defaultState()?.enabledIds.orEmpty()
    (conditionCheckBoxes + batchCheckBoxes).forEach { cb ->
        val id = cb.getClientProperty(PROP_TOGGLE_ID) as? String ?: return@forEach
        seenToggles += id
        snapshot["$SNAPSHOT_CHK$id"] = if (id in enabledIds) "1" else "0"
        snapshot["$SNAPSHOT_CHK_BASE$id"] = if (id in defaults) "1" else "0"
    }
    enabledIds.forEach {
        if (it !in seenToggles) {
            snapshot["$SNAPSHOT_CHK$it"] = "1"
            snapshot["$SNAPSHOT_CHK_BASE$it"] = if (it in defaults) "1" else "0"
        }
    }
    xmlForEachNulls.forEach { snapshot["$SNAPSHOT_FNULL$it"] = "1" }
    // D12：注入集合的值框只读且不回显，其权威值不该进出历史（存了也没人恢复，只会让快照里留下
    // 与界面不一致的旧值）。
    val injectedCollections = current?.xmlModel?.collectionElements?.keys.orEmpty()
    xmlForEachValues.forEach { (expr, values) ->
        if (values.isNotEmpty() && expr !in injectedCollections) {
            snapshot["$SNAPSHOT_FEV$expr"] = values.joinToString(",")
        }
    }
    return snapshot
}

/**
 * P-05：保存当前参数值到历史缓存（debounce 500ms）。
 *
 * 每次击键 restart 计时器（取消前次 + 重新调度），避免频繁序列化。
 */

internal fun SqlPreviewPanel.saveToHistory() {
    historyAlarm.restart()
}

/** P-05：Timer 动作——实际写回缓存（由 historyAlarm 调度）。
 * T-Perf-24：序列化/持久化写挪 pooled 线程（EDT 只做取值快照）。
 * R22 T-04 防串桶：取快照（EDT）与写回（pooled 线程）之间用户可能切换方案——
 * 快照时捕获方案名随行落库（saveForScheme），不再依赖写回时刻的激活态。
 *
 * T-DevAcceptFix2 ⑦（20261006 第三轮走查，用户实测复现）：自动保存**恒写默认（工作区）桶**。
 * 原实现按「当前激活预设」归桶——用户流程「输入 zhangsan → 另存为『zhangsan』 → 改参数为 lisi」
 * 中，第 2 步后激活指针指向 zhangsan 预设，第 3 步的编辑经本例 500ms 防抖直接**就地覆写该预设**
 * （schemes["zhangsan"][key] 变成 lisi），于是「切回 zhangsan 预设仍显示 lisi」。
 * 现语义：**命名预设＝快照**，只经「另存为/管理预设」显式写入；参数编辑只更新工作区（默认桶），
 * 切预设时按目标预设快照召回。防串桶目标（异步写回不落到别的桶）由「恒默认」天然满足。
 */

internal fun SqlPreviewPanel.flushHistoryToCache() {
    val key = historyCacheKey() ?: return
    val snapshot = buildHistorySnapshot()
    // T-M19-StorageClear：与快照同刻捕获存储代际。清理动作若发生在 pooled 写回之前，旧代际
    // saveForScheme 会被拒绝，已清参数不会被已打开面板的迟到任务复活。
    val storageGeneration = paramHistoryCache.generationToken()
    // R51（O-105 余半）：参数快照随 flush 链同步回写最新匹配历史条目（recordHistory 早于
    // 参数输入，快照只能在此补进；历史条目因此携带当次预览实际使用的参数）
    updateHistoryEntrySnapshot(key, snapshot)
    // headless 单测：同步执行保持既有测试语义
    if (ApplicationManager.getApplication().isUnitTestMode) {
        paramHistoryCache.saveForScheme(ParamHistoryCache.DEFAULT_SCHEME, key, snapshot, storageGeneration)
        return
    }
    ApplicationManager.getApplication().executeOnPooledThread {
        paramHistoryCache.saveForScheme(ParamHistoryCache.DEFAULT_SCHEME, key, snapshot, storageGeneration)
    }
}

/**
 * 按出现顺序把 SQL 中的 `?` 替换为用户输入（按 source 定位参数值，取代位置绑定，见 M12-R2）。
 * 值渲染按回填提示 [ParamHint]（M13）：LIKE 位置拼 `%`、String 列恒引号、数值列恒原样；
 * 提示缺失/类型未知 → 数字启发式；空值一律保留 `?`（复选框纯手动，不联动勾选态）。
 */
/**
 * 检测 SQL 中 IN 子句的参数索引。
 *
 * 扫描 `IN (?, ?, ...)` 模式，返回 IN 子句内 `?` 的参数索引集合。
 * 面板回填时这些参数按逗号分割多值渲染。
 *
 * T-Perf-04：单趟 O(N) 扫描——旧实现对每个 `?` 复制并大写化整个前缀（O(L×P)）；
 * 现改为就地回扫（跳过空白 → `(` → 可选一个空格 → `IN`，与旧 trimEnd+endsWith 语义一致），
 * 零分配。
 *
 * O-81 T-XmlListParamSplit：`IN` 与 `(` 之间从「可选一个空格」放宽为**任意空白串**——
 * mapper 排版 `IN\n(`（先红读数实证：升级前漏判 → 集合参数整串单值 `'PI,WP'`）不再漏。
 * 多 `?` IN 列表仍仅首位命中（foreach 已有逐项回填通道，扩面会双拆，语义钉住不变）。
 */

internal fun SqlPreviewPanel.detectInClauseParams(sql: String): Set<Int> {
    val result = mutableSetOf<Int>()
    var paramIndex = 0
    for (i in sql.indices) {
        if (sql[i] != '?') continue
        var j = i - 1
        while (j >= 0 && sql[j].isWhitespace()) j--
        if (j >= 0 && sql[j] == '(') {
            j--
            while (j >= 0 && sql[j].isWhitespace()) j--
            if (j >= 1 && (sql[j] == 'N' || sql[j] == 'n') && (sql[j - 1] == 'I' || sql[j - 1] == 'i')) {
                result.add(paramIndex)
            }
        }
        paramIndex++
    }
    return result
}

/**
 * T-PSG-03（N-33）：按 source 回填 `?` 占位符——位点判定走 [placeholderPositions]
 * （string-aware），字符串字面量与 `--` / 块注释内的 `?` 不再被替换（改前朴素逐字符
 * `c == '?'` 会错位：引号内 `?` 吃掉了本属真占位符的参数值）。
 *
 * 值渲染语义不变（[renderParamValue] / [renderSingleValue] 一行未动）；不含这类 `?` 的
 * SQL 回填结果与改前逐字节一致。
 *
 * T-PSG-04：同一趟记下「位点数 vs 参数条数」对账结论（[placeholderReconciliation]），
 * 执行前由 [warnOnPlaceholderMismatch] 如实标注——不阻断。
 */

internal fun SqlPreviewPanel.backfillParamsBySource(
    sql: String,
    sources: List<String>,
    hints: List<ParamHint> = emptyList(),
    simulatedLiterals: Map<Int, String> = emptyMap(),
): String {
    if (sources.isEmpty()) return sql
    val positions = placeholderPositions(sql)
    placeholderReconciliation = PlaceholderCardinality.mismatchMarker(positions.size, sources.size)
    if (positions.isEmpty()) return sql
    val sb = StringBuilder(sql.length + 32)
    var paramIndex = 0
    var prev = 0
    for (pos in positions) {
        sb.append(sql, prev, pos)
        val source = sources.getOrNull(paramIndex)
        val v = source?.let { paramValues[it] }
        sb.append(simulatedLiterals[paramIndex] ?: renderParamValue(v, hints.getOrNull(paramIndex), source))
        paramIndex++
        prev = pos + 1
    }
    sb.append(sql, prev, sql.length)
    return sb.toString()
}


internal fun SqlPreviewPanel.renderParamValue(v: String?, hint: ParamHint?, source: String? = null): String {
    // 未填写（paramValues 未播种的 source，非标准路径）保留 `?` 兜底提示
    if (v == null) return "?"
    // T-PT-04 / O-79：空输入按设置策略出 ?（默认占位档）/ NULL / ''——**仅对带签名类型信息的
    // 参数**生效；无类型信息（UNKNOWN）恒 `?` 占位提示（宁缺勿错）
    if (v.isBlank()) return if (hasSignatureTypeInfo(source)) emptyParamLiteral() else "?"
    val like = hint?.likePosition
    // M19.6（用户实测）：IN 列表多值回填——多值拆分后每个值独立渲染（引号规则同单值），
    // 输入 `1,2` → `('1','2')`（原实现拼成 `'1,2'` 单值）
    // FR-0052 / D332：拆分委派 [MultiValueInput]（逗号/中文逗号/换行 + 剥引号 + `IN (...)` 外壳），
    // 用户从 DBX 复制一列、从 JSON 拷 `"a","b"`、从别处拷整段 `IN ('a','b')` 都落到这里
    if (hint?.inList == true) {
        val parts = MultiValueInput.parse(v)
        // 拆分后无有效值（如 `,` 形态）：按空输入档处理
        if (parts.isEmpty()) return if (hasSignatureTypeInfo(source)) emptyParamLiteral() else "?"
        return parts.joinToString(", ") { renderSingleValue(it, hint) }
    }
    // T-PreQuotedLiteral：LIKE 模式下用户已手工加引号（`'abc'`）→ 剥外引号按内层内容拼 %，
    // 不再对引号本身转义（`'%'''abc'''%'` 翻倍形态，先红读数见开发计划 §一）
    val likeBody = if (PreQuotedLiteral.isComplete(v)) {
        PreQuotedLiteral.stripQuotes(v).replace("'", "''")
    } else {
        v.replace("'", "''")
    }
    return when {
        // LIKE 模式：恒引号 + 按位置拼 %（值本身转义）
        like != null -> when (like) {
            LikePosition.ANYWHERE -> "'%$likeBody%'"
            LikePosition.LEFT -> "'%$likeBody'"
            LikePosition.RIGHT -> "'$likeBody%'"
            LikePosition.NONE -> "'$likeBody'"
        }
        else -> renderSingleValue(v, hint)
    }
}

/**
 * T-PT-04 / O-79：空参数填充字面量——按设置「空参数填充策略」出 `?`（默认占位档，保留待填
 * 提示，SQL 不臆造语义）/ `NULL` / `''`。作用于 [renderParamValue] 的空值分支，且仅当参数带
 * 签名类型信息（[hasSignatureTypeInfo]）；未知策略值按占位档兜底。
 */

internal fun SqlPreviewPanel.emptyParamLiteral(): String = when (PluginSettings.getInstance().state.emptyParamFill) {
    PluginSettings.EMPTY_PARAM_FILL_EMPTY_STRING -> "''"
    PluginSettings.EMPTY_PARAM_FILL_NULL -> "NULL"
    else -> "?"
}

/** T-PT-04：参数是否带签名类型信息（XML/注解 mapper 参数行）——决定空输入是否走填充策略。 */

internal fun SqlPreviewPanel.hasSignatureTypeInfo(source: String?): Boolean =
    source != null && paramKindOf(source) != ParamKind.UNKNOWN

/** 单值渲染（M19.6 抽取，IN 列表各值与普通参数共用）：String 列恒引号、数值恒原样、未知走数字启发式。 */

internal fun SqlPreviewPanel.renderSingleValue(raw: String, hint: ParamHint?): String {
    // T-DateLiteralBackfill：日期族优先走 ANSI 类型字面量（Oracle/达梦等裸引号隐式转换恒败），
    // 形态不匹配或方言不支持时回落既有引号渲染。LIKE 已在 renderParamValue 先行分流，不进本函数。
    if (hint?.temporal == true && hint.likePosition == null) {
        SqlDateLiteral.renderByShape(raw, current?.effectiveDialect?.name)?.let { return it }
    }
    // T-PreQuotedLiteral：值已是完整引号字面量（用户手工加的 `'abc'`）→ 原样渲染，不再转义包裹
    //（否则引号翻倍 `'''abc'''` / `''''`——int 参数走 quote 兜底引号档时最常见，先红读数见开发计划 §一）
    val trimmed = raw.trim()
    if (PreQuotedLiteral.isComplete(trimmed)) return trimmed
    val escaped = trimmed.replace("'", "''")
    return when {
        hint?.quote == true -> "'$escaped'"
        hint?.quote == false -> trimmed
        else -> {
            if (NUMBER_REGEX.matches(trimmed)) trimmed else "'$escaped'"
        }
    }
}

// ------------------------------------------------------------------
// 元信息
// ------------------------------------------------------------------

// ------------------------------------------------------------------
// T-RuntimeSlotFill 券 C：运行期占位行（一个占位一行，控件按 SlotKind）
// ------------------------------------------------------------------

/** 参数区「运行时值」分区标题的组件名（测试锚点）。 */
internal const val RUNTIME_SLOT_SECTION_NAME = "runtimeSlotSection"

/** 占位诊断行（[SqlPreviewPanel.slotRenderWarnings] 的展示位）组件名（测试锚点）。 */
internal const val RUNTIME_SLOT_WARNING_NAME = "runtimeSlotWarning"

/** 占位行标签列宽（`运行时值 #n · 表达式摘要`，超宽中段省略 + tooltip 全名）。 */
private const val RUNTIME_SLOT_LABEL_WIDTH = 220

/**
 * 一个运行期占位行的控件组。
 *
 * 按 [kind] 只有对应控件非 null（VALUE → [typeCombo]；LOOP → [previewLabel]；
 * TERNARY → [branchCombo]；OPTIONAL → [includeBox]）；[field] 四类都有。
 * 面板与测试都经 [SqlPreviewPanel.runtimeSlotRows] 取它——kind ↔ 控件类型的对应关系可断言。
 */
internal data class RuntimeSlotRowControls(
    val kind: SlotKind,
    val field: JBTextField,
    val typeCombo: JComboBox<ValueType>? = null,
    val branchCombo: JComboBox<String>? = null,
    val includeBox: JCheckBox? = null,
    val previewLabel: JBLabel? = null,
)

/** 占位分区标题（「运行时值」）。 */
internal fun SqlPreviewPanel.runtimeSlotSectionHeader(): JBPanel<JBPanel<*>> =
    sectionHeaderRow(MpSqlVisualizerBundle.message("panel.slot.section")).apply {
        name = RUNTIME_SLOT_SECTION_NAME
    }

/** 占位行标签：`运行时值 #<n> · <表达式摘要>`（摘要已由券 A 清洗成安全文本）。 */
internal fun runtimeSlotRowLabel(slot: RuntimeSlot, index: Int): String =
    MpSqlVisualizerBundle.message("panel.slot.label", index, slot.expression)

/** 类型下拉的显示名（[ValueType] → 本地化文案）。 */
internal fun slotTypeText(type: ValueType): String = MpSqlVisualizerBundle.message(
    when (type) {
        ValueType.AUTO -> "panel.slot.type.auto"
        ValueType.STRING -> "panel.slot.type.string"
        ValueType.NUMBER -> "panel.slot.type.number"
        ValueType.BOOLEAN -> "panel.slot.type.boolean"
        ValueType.NULL -> "panel.slot.type.sqlNull"
        ValueType.LIST -> "panel.slot.type.list"
    },
)

/** 占位输入框的空态提示（按 kind 给一句「该填什么」）。 */
internal fun slotEmptyText(slot: RuntimeSlot): String = MpSqlVisualizerBundle.message(
    when (slot.kind) {
        SlotKind.VALUE -> "panel.slot.emptyText.value"
        SlotKind.LOOP -> "panel.slot.emptyText.loop"
        SlotKind.TERNARY -> "panel.slot.emptyText.ternary"
        SlotKind.OPTIONAL -> "panel.slot.emptyText.optional"
    },
)

/** 三元分支预览文本（模板取不到时如实说「未知」，不编造）。 */
internal fun slotBranchPreview(slot: RuntimeSlot, branch: Int): String {
    val template = if (branch == 0) slot.firstTemplate else slot.restTemplate
    return template?.trim()?.takeIf { it.isNotEmpty() }
        ?: MpSqlVisualizerBundle.message("panel.slot.template.unknown")
}

/**
 * 建一个运行期占位行。
 *
 * 控件按 [RuntimeSlot.kind]：
 *  - VALUE：类型下拉 + 文本框；
 *  - LOOP：文本框 + 右侧灰字展开预览（前 3 项，走真实回填引擎算，不另写一套拼接）；
 *  - TERNARY：分支下拉（两支模板预览）+ 文本框；
 *  - OPTIONAL：「包含这段」复选框 + 文本框。
 *
 * 任何控件变更都只更新本占位那一项（其余字段保留），再走既有防抖渲染链 [scheduleRender]。
 */
internal fun SqlPreviewPanel.buildRuntimeSlotRow(slot: RuntimeSlot, index: Int): JBPanel<JBPanel<*>> {
    val stored = slotValues[slot.id]
    val field = JBTextField(16).apply {
        text = stored?.text ?: ""
        emptyText.text = slotEmptyText(slot)
        if (text.isNotEmpty()) caretPosition = 0
        toolTipText = MpSqlVisualizerBundle.message("panel.slot.value.tooltip")
    }
    var typeCombo: JComboBox<ValueType>? = null
    var branchCombo: JComboBox<String>? = null
    var includeBox: JCheckBox? = null
    var previewLabel: JBLabel? = null

    /** 控件 → 值：只覆盖本控件负责的字段，未变的字段沿用当前值（含「未动作」）。 */
    fun pushValue() {
        val previous = slotValues[slot.id] ?: SlotValue.UNSET
        val combo = branchCombo
        val box = includeBox
        val selectedType = (typeCombo?.selectedItem as? ValueType) ?: previous.type
        // 选「布尔」时走 SlotValue.bool（归一化 true/false 并带上 BOOLEAN 类型）；
        // 其余类型沿用 copy 语义——只覆盖本控件负责的字段，未动作的字段保持不变
        val base = if (selectedType == ValueType.BOOLEAN) {
            SlotValue.bool(field.text)
        } else {
            previous.copy(type = selectedType, text = field.text)
        }
        val next = base.copy(
            // 三元：下拉明确选了「未选」时 branch 必须回到 null（不能沿用上一次的分支）
            branch = if (combo != null) runtimeSlotBranchOf(combo.selectedIndex) else previous.branch,
            include = if (box != null) box.isSelected else previous.include,
        )
        slotValues[slot.id] = next
        previewLabel?.let { updateRuntimeSlotPreviewLabel(slot, it, next) }
        scheduleRender { renderSql() }
    }

    when (slot.kind) {
        SlotKind.VALUE -> {
            typeCombo = JComboBox(ValueType.values()).apply {
                // P4c：`SimpleListCellRenderer.create(Customizer)` 263 弃用 → DSL
                // `textListCellRenderer`（三版本均非弃用）；取值可能为 null，类型参数取 `ValueType?`。
                renderer = com.intellij.ui.dsl.listCellRenderer.textListCellRenderer<ValueType?> {
                    slotTypeText(it ?: ValueType.AUTO)
                }
                selectedItem = stored?.type ?: ValueType.AUTO
                toolTipText = MpSqlVisualizerBundle.message("panel.slot.type.tooltip")
                addActionListener { pushValue() }
            }
        }
        SlotKind.LOOP -> {
            previewLabel = JBLabel().apply {
                name = "runtimeSlotPreview_${slot.id}"
                foreground = JBColor.GRAY
                toolTipText = MpSqlVisualizerBundle.message("panel.slot.loop.tooltip")
                isVisible = false
            }
        }
        SlotKind.TERNARY -> {
            branchCombo = JComboBox(
                arrayOf(
                    MpSqlVisualizerBundle.message("panel.slot.ternary.none"),
                    MpSqlVisualizerBundle.message("panel.slot.ternary.branch0", slotBranchPreview(slot, 0)),
                    MpSqlVisualizerBundle.message("panel.slot.ternary.branch1", slotBranchPreview(slot, 1)),
                ),
            ).apply {
                selectedIndex = when (stored?.branch) {
                    0 -> 1
                    1 -> 2
                    else -> 0
                }
                toolTipText = MpSqlVisualizerBundle.message("panel.slot.ternary.tooltip")
                addActionListener { pushValue() }
            }
        }
        SlotKind.OPTIONAL -> {
            includeBox = JCheckBox(MpSqlVisualizerBundle.message("panel.slot.include")).apply {
                isSelected = stored?.include ?: true
                toolTipText = MpSqlVisualizerBundle.message("panel.slot.optional.tooltip")
                addActionListener { pushValue() }
            }
        }
    }

    field.document.addDocumentListener(object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent?) = pushValue()
        override fun removeUpdate(e: DocumentEvent?) = pushValue()
        override fun changedUpdate(e: DocumentEvent?) = pushValue()
    })

    runtimeSlotRows[slot.id] = RuntimeSlotRowControls(
        kind = slot.kind,
        field = field,
        typeCombo = typeCombo,
        branchCombo = branchCombo,
        includeBox = includeBox,
        previewLabel = previewLabel,
    )
    previewLabel?.let { updateRuntimeSlotPreviewLabel(slot, it, slotValues[slot.id] ?: SlotValue.UNSET) }

    return JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 6)).apply {
        name = "runtimeSlotRow_${slot.id}"
        add(columnLabel(runtimeSlotRowLabel(slot, index), RUNTIME_SLOT_LABEL_WIDTH))
        when (slot.kind) {
            SlotKind.VALUE -> {
                add(typeCombo)
                add(field)
            }
            SlotKind.LOOP -> {
                add(field)
                add(previewLabel)
            }
            SlotKind.TERNARY -> {
                add(branchCombo)
                add(field)
            }
            SlotKind.OPTIONAL -> {
                add(includeBox)
                add(field)
            }
        }
        border = JBUI.Borders.empty(0, 8, 2, 8)
    }
}

/** 分支下拉下标 → [SlotValue.branch]（0 = 未选，1 = 真分支，2 = 假分支）。 */
internal fun runtimeSlotBranchOf(selectedIndex: Int): Int? = when (selectedIndex) {
    1 -> 0
    2 -> 1
    else -> null
}

/**
 * LOOP 行的展开预览：只取前 3 项喂**真实回填引擎**（[ParameterReplacer.replaceRuntimeSlots]），
 * 渲染成什么就显示什么——不另写一套拼接逻辑，避免「预览与产物两套口径」。
 * 无值 / 展开形态未知 / 引擎拒绝时返回 null（标签隐藏）。
 */
internal fun SqlPreviewPanel.slotLoopPreview(slot: RuntimeSlot, value: SlotValue): String? {
    val items = RuntimeSlotValues.splitList(value.text)
    if (items.isEmpty()) return null
    val head = items.take(3)
    val render = ParameterReplacer.replaceRuntimeSlots(
        sql = slot.token,
        slots = listOf(slot),
        values = RuntimeSlotValues.of(slot.id to value.copy(text = head.joinToString("\n"))),
        dialectName = current?.effectiveDialect?.name,
    )
    val text = render.sql.trim()
    if (text.isEmpty() || text == slot.token) return null
    return if (items.size > head.size) "$text …" else text
}

/** 刷新 LOOP 行的展开预览标签。 */
internal fun SqlPreviewPanel.updateRuntimeSlotPreviewLabel(slot: RuntimeSlot, label: JBLabel, value: SlotValue) {
    val preview = slotLoopPreview(slot, value)
    label.text = preview ?: ""
    label.isVisible = preview != null
}

/**
 * 把本轮渲染的占位诊断写进面板并刷新展示位。
 *
 * 券 B 的拒绝（模板 `%s` 个数不符 / 展开形态未知 / 方言无布尔字面量 等）必须在界面上可见，
 * 否则用户只看到「填了没生效」。诊断只展示，不阻断渲染（未填进去的占位按 D-5 原样保留）。
 */
internal fun SqlPreviewPanel.publishRuntimeSlotWarnings(warnings: List<SlotWarning>) {
    slotRenderWarnings = warnings
    refreshRuntimeSlotWarningLabel()
}

/** 刷新占位诊断行：首条内联 + 条数，完整清单进 tooltip。 */
internal fun SqlPreviewPanel.refreshRuntimeSlotWarningLabel() {
    val label = runtimeSlotWarningLabel ?: return
    val warnings = slotRenderWarnings
    if (warnings.isEmpty()) {
        label.text = ""
        label.toolTipText = null
        label.isVisible = false
        return
    }
    label.text = MpSqlVisualizerBundle.message(
        "panel.slot.warning.summary",
        warnings.first().toString(),
        warnings.size,
    )
    label.toolTipText = warnings.joinToString("\n") { it.toString() }
    label.isVisible = true
}
