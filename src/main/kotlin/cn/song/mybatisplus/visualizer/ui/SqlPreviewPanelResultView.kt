package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.model.ConsumptionKind
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SourceLanguage
import cn.song.mybatisplus.visualizer.model.WrapperConsumption
import cn.song.mybatisplus.visualizer.model.WrapperEntityOrigin
import cn.song.mybatisplus.visualizer.sql.JoinDiagramGenerator
import cn.song.mybatisplus.visualizer.sql.withResolvedDialect
import cn.song.mybatisplus.visualizer.ui.diagram.DiagramPanel
import cn.song.mybatisplus.visualizer.ui.diagram.DiagramModel
import cn.song.mybatisplus.visualizer.ui.diagram.nativefw.NativeJoinDiagramSupport
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.MpvsUiColors
import cn.song.mybatisplus.visualizer.util.UiTextClipboard
import cn.song.mybatisplus.visualizer.xml.XmlPreviewState
import cn.song.mybatisplus.visualizer.xml.PagesColumn
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FontMetrics
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.KeyStroke
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.COLUMN_INFO_TAB_TITLE
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.ORIGINAL_SQL_TAB_TITLE
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.MIN_META_BUDGET_PX
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.dollarMarkDismissedSession
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.Companion.DOLLAR_TOKEN
// T-M53-II：扩展函数看不见接收者类的**嵌套类型**（与 companion 同规则），须显式导入。
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel.MetaPerfSegment

// T-M53-II（2026-10-10）：以下为 SqlPreviewPanel 的「结果区/图表与列信息 Tab 装配、工具栏与元信息渲染」内聚成员，
// 以同包扩展函数形式搬出——方法体逐字符搬运，被触及的私有成员已按需放宽为 internal。

internal fun SqlPreviewPanel.toolbar(): JBPanel<JBPanel<*>> = JBPanel<JBPanel<*>>().apply {
    layout = BoxLayout(this, BoxLayout.X_AXIS)
    // T-PreviewStmtTypeScope D-3：预览目标切换（同一 wrapper 有多种消费写法时才可见，见 updateStmtTypeSwitch）
    stmtTypeButton = smallButton("") { showStmtTypePopup() }.apply { isVisible = false }
    add(stmtTypeButton)
    errorCopyButton = smallButton(MpSqlVisualizerBundle.message("panel.copyError")) {
        if (copyError()) {
            // T-ExecCopyFix：复制成功反馈（对齐 SqlClickPreview.flashCopied 对号语义）
            errorCopyButton?.let { cn.song.mybatisplus.visualizer.ui.flashCopied(it) }
        }
    }.apply { isVisible = false }
    add(errorCopyButton)
    modeButton = smallButton(modeButtonText()) {
        toggleCompact()
        modeButton.text = modeButtonText()
    }
    add(modeButton)
    add(smallButton(MpSqlVisualizerBundle.message("panel.format")) { formatSql() })
    // M-KeywordWrap：关键字换行（子句顶格换行、同行内容压一行）
    add(smallButton(MpSqlVisualizerBundle.message("panel.keywordWrap")) { formatClauseLine() })
    // T-VStack：竖向排列（INSERT 列清单/VALUES 逐行竖排 + 值行尾列名配对标注）
    add(smallButton(MpSqlVisualizerBundle.message("panel.vertical")) { formatVertical() })
    // M37.2：EXPLAIN（真实执行计划，静态规则标注同屏对照）。
    // T-MergeFollowup-01：master T-PreviewTopOverlap 重构按钮行时把 dev 的 add 行删掉而注释残留，
    // explainSql() 全树零调用（合并语义丢失无冲突标记实锤）——补回，保持内联高频位（对齐 M37M38 文档 §2.3）。
    add(smallButton(MpSqlVisualizerBundle.message("panel.explain")) { explainSql() })
    // D310（2026-11-30，用户原话「这个查看计划树按钮 移动到更多应该更合适吧」）：原 D273 的
    // 「查看计划树」按钮已从本行移入「更多」折叠菜单（见 moreActions() 末项）。搬走的理由与
    // D273 当初的定位一致：它与紧邻的「执行计划」是一对——后者走当前开关状态（高频、主路径），
    // 前者是「这次换个看法」（低频、旁路），两者并排要用户在一排按钮里辨差别，正是按钮行拥挤的
    // 来源。动作体一字未改（仍是 explainSql(forceStructured = true)），D273 红线不变。
    // 相应地 updatePlanTreeButtonVisibility() 与 planTreeButton 字段一并删除：菜单项**常驻**，
    // 不再有「按方言点亮」的可见性要刷新（理由见 moreActions() 末项注释）。
    // T-UiCoord F1（2026-09-21 用户要求）：回滚 SQL 折叠进「更多」——低频动作（只对
    // INSERT/UPDATE/DELETE 有意义）不再与格式化/刷新同列直显。**推翻** T-RollbackSql F3 与
    // T-MergeR2IntoMaster §3.2 的「一键直达 / 执行计划之后刷新之前」定案，改判依据见
    // docs/开发计划/20260921-1338-T-UiCoord-…-开发计划.md §三 F1；动作体 showRollbackSql() 一字未改。
    add(smallButton(MpSqlVisualizerBundle.message("panel.refresh")) { refreshView() })
    // T-PreviewTopOverlap F2：「更多」折叠菜单入口（低频动作收纳）
    add(smallButton(MpSqlVisualizerBundle.message("panel.more")) { showMoreActionsPopup() })
}

/**
 * 「更多」折叠菜单的低频动作（文案键沿用原工具栏按钮，执行体一字不差）。
 *
 * T-UiCoord F1：回滚 SQL 置于**首位**——十一项里它最常用，而折叠会降低可发现性，
 * 首项是成本最低的补偿（对齐「菜单按使用频率排序」）。
 *
 * 当前十一项（历史叠加：T-UiCoord F1 的三项 → O-91 导出可移植 SQL → R36 导出回放脚本 →
 * R37 复制为 AI 上下文 → T-AiContextLegibility 含表列名出口 → R42 DML 影响面 →
 * T-DialectGatePassDeadChain 换源常驻 → D310 查看计划树）。旧注释写的「四项」是
 * T-UiCoord 时代的读数，早已过期；「九项/十项」是漏数了「换源」的误读，已按 GUI
 * 逐项核对为十一项（2026-11-30 真机验收）。
 */

internal fun SqlPreviewPanel.moreActions(): List<Pair<String, () -> Unit>> = listOf(
    MpSqlVisualizerBundle.message("panel.rollbackSql") to { showRollbackSql() },
    // T-DialectGatePassDeadChain（2026-11-02 用户实测「换源没有反应」）：换源入口**常驻**——
    // 状态行那两段蓝字只在方言冲突态出现，一旦执行失败，错误行会把它们顶掉，而「想换源」恰恰
    // 最常发生在这时。原生控制台下拉靠不住：exec 文件被平台 per-file 关联钉在旧源上
    //（见 ExecFileBinding），只有插件入口会先 detach + 清 pin 再枚举全源。
    MpSqlVisualizerBundle.message("execute.dialectGate.action.switchDataSource") to { switchDataSourceInPlace() },
    MpSqlVisualizerBundle.message("panel.param.import") to { importParamsFromClipboard() },
    MpSqlVisualizerBundle.message("panel.compare") to { showSqlDiff() },
    MpSqlVisualizerBundle.message("panel.share") to { showShareDialog() },
    MpSqlVisualizerBundle.message("panel.portableExport") to { exportPortableSql() },
        // R36：回放脚本导出（参数已填回的可执行 .sql；沿用 O-91 同款入口与写盘/通知链）
        MpSqlVisualizerBundle.message("panel.replayExport") to { exportReplayScript() },
        // R37（T-LaneB D95）：安全 AI 上下文交递——脱敏参数化块进剪贴板（未接 MCP 用户的安全出口）
        MpSqlVisualizerBundle.message("panel.aiContext") to { copyAsAiContext() },
        // T-AiContextLegibility B：显式含表列名出口（值仍打码，引号内容不复制）
        MpSqlVisualizerBundle.message("panel.aiContext.identifiers") to { copyAsAiContext(includeIdentifiers = true) },
        // R42（阶段二合并批）：DML 影响面预演——UPDATE/DELETE 执行前的只读 COUNT 试算
        MpSqlVisualizerBundle.message("panel.dmlImpact") to { estimateDmlImpact() },
        // D310（2026-11-30）：D273 的「查看计划树」从主按钮行移到这里，**追加在末位**——
        // 既有十项的顺序零扰动（守卫 SqlPreviewTopRowLayoutTest 钉着那十项的顺序），语义上也
        // 与同族的「DML 影响面」相邻（都是一次性的只读旁路预演）。动作体一字未改。
        //
        // **常驻，不按方言过滤**（与 D273 原「只有支持的方言才点亮」是行为变更）：菜单项随方言
        // 忽隐忽现比「点了给一个明确理由」更难理解——用户在一个 PG 预览里见过它，换个 Oracle
        // 预览就找不到，只会怀疑是 bug。点击后走 explainSql(forceStructured = true) 内部既有的
        // 降级链：`ExplainPanelChannel.decide()` 的格式白名单（TEXT/XML 档不硬解析）已经会回退，
        // 并说明原因（`D273_强制也不能绕过不硬解析红线_*` 两例与 `D273_强制时*仍回退并给理由`
        // 三例钉住这条）。
        //
        // 红线（D273，不能破）：动作体只读、**不写任何设置项**——不新增「记住用户选择」之类
        // 的持久化。断言见 SqlPreviewTopRowLayoutTest 的
        // `test更多菜单查看计划树_点击不写结构化渲染配置`。
        MpSqlVisualizerBundle.message("panel.explain.planTree") to { explainSql(forceStructured = true) },
)

/**
 * F2：弹出「更多」折叠菜单（锚定按钮下方；JBPopupFactory + BaseListPopupStep 路线为本项目
 * 现网先例：SqlClickPreview / DataSourceSelector）。show 依赖真实屏幕，测试只构造 step 不弹层。
 */

    /**
     * R52：当前方言能力矩阵的 meta 悬停段（呈现层触点一）。
     *
     * 悬停而非可见行：meta 可见行受 F3 宽度预算中段省略（[applyMetaTruncation]），把四行矩阵
     * 塞进可见行会挤掉表名/调用栈摘要——矩阵信息密度高、按需查看即可，故落 tooltip（同仓
     * 惯例：完整信息进悬停、可见行留摘要）。方言取预览结果的实际生成方言，
     * 未记录方言时返回空串（不加段落）。
     */
    private fun dialectCapabilityTooltipSection(result: PreviewResult): String {
        val dialect = result.effectiveDialect ?: return ""
        return "\n\n" + MpSqlVisualizerBundle.message(
            "panel.meta.dialectCapabilities",
            dialect.name,
            cn.song.mybatisplus.visualizer.sql.DialectCapabilities.summaryText(dialect),
        )
    }

internal fun SqlPreviewPanel.showMoreActionsPopup() {
    val actions = moreActions()
    val anchor = toolbarPanel.components.filterIsInstance<JButton>().lastOrNull() ?: return
    com.intellij.openapi.ui.popup.JBPopupFactory.getInstance()
        .createListPopup(moreActionsStep(actions))
        .show(com.intellij.ui.awt.RelativePoint(anchor, java.awt.Point(0, anchor.height)))
}

/** F2：构造折叠菜单 step（独立可测——items 与 onChosen 委托可直接断言，无需真实弹层）。 */

internal fun SqlPreviewPanel.moreActionsStep(actions: List<Pair<String, () -> Unit>>): com.intellij.openapi.ui.popup.util.BaseListPopupStep<String> =
    object : com.intellij.openapi.ui.popup.util.BaseListPopupStep<String>(null, actions.map { it.first }) {
        override fun onChosen(
            selectedValue: String?,
            finalChoice: Boolean,
        ): com.intellij.openapi.ui.popup.PopupStep<*>? {
            // N4 修复（2026-09-21）：动作体**一律延后到弹层销毁之后**执行。
            // 三项动作（导入参数 / 差异对比 / 分享）都会弹**模态对话框**，此前在 onChosen 内同步弹，
            // 平台判为焦点风险并记 SEVERE——原文即修法：「Showing dialogs in PopupStep.onChosen can
            // result in focus issues. Please put the dialog showing code into invokeLater…」
            // （`#c.i.u.p.u.PopupImplUtil`，栈指向本方法 :891 → importParamsFromClipboard:3482）。
            // **真机后果比日志噪音严重**：第一次点「确定」被弹层收走，用户感受是「点了没反应」。
            // 本方法返回 FINAL_CHOICE 后弹层即销毁，故 invokeLater 的体在弹层已销毁时才跑。
            val action = actions.firstOrNull { it.first == selectedValue }?.second
            if (action != null) {
                ApplicationManager.getApplication().invokeLater { action() }
            }
            return com.intellij.openapi.ui.popup.PopupStep.FINAL_CHOICE
        }
    }

/**
 * T-RollbackSql：回滚 SQL 视图入口（面板【回滚SQL】按钮）。
 *
 * 生成结果分层（计划 §2.2）：Complete/Partial 打开 [RollbackSqlDialog]；可解析的
 * UPDATE/DELETE（Unable 但有快照工作流）同样进视图——人工恢复指引 + 粘贴快照生成回滚；
 * 完全不可推导（解析失败/MERGE/DDL/SELECT）不弹视图，仅消息框说明原因与人工恢复路径。
 */

internal fun SqlPreviewPanel.showResult(input: PreviewResult) {
    // T-DialectInferFix：渲染方言与临时文件映射必须同源。来源自带的精确方言（日志/历史条目）
    // 优先，否则走统一决策链（数据源 → 项目配置/驱动依赖 → SQL 语法特征）。判不出来时保持 null，
    // 由映射侧继承平台设置——不再让渲染端与 PSI 各自落 MySQL。
    val result = input.withResolvedDialect(project)
    current = result
    // UI-004：新预览的结果区是干净的，旧方言提示不跨预览残留。
    lastDialectGateMessage = null
    // O-145 W7：在结果/渲染时冻结 AUTO/MANUAL，执行点击时只读取此快照；设置随后变化不改写历史事实。
    executionDialectRenderMode = project?.let {
        if (cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.getInstance(it).effectiveDialectAuto()) {
            cn.song.mybatisplus.visualizer.execute.ExecutionDialectGate.RenderMode.AUTO
        } else {
            cn.song.mybatisplus.visualizer.execute.ExecutionDialectGate.RenderMode.MANUAL
        }
    } ?: cn.song.mybatisplus.visualizer.execute.ExecutionDialectGate.RenderMode.UNKNOWN
    // T-M19-StorageClear：新预览会从结果模型重新初始化全部参数态，此刻才允许旧面板接纳清理后的
    // 新存储代际；停留在原预览的面板始终保持旧代际，其防抖/管理方案写回全部被拒。
    paramHistoryCache.adoptCurrentGenerationForFreshPreview()
    // O-145 W5：渲染方言与临时 PSI 使用同一事实；必须先于 renderSql/createEditor。
    syncPreviewDialectMapping(result)
    // 参数值按 source 初始化（T-M42：优先取预填初始值——日志识别 `param1` → 日志参数值；
    // 其余空字符串；多条件复用同一 source 共享一个值）
    paramValues.clear()
    result.unresolvedParams.forEach { source -> paramValues.putIfAbsent(source, result.initialParamValues[source] ?: "") }
    result.previewModel?.conditionViews.orEmpty().forEach { view -> view.valueSource?.let { paramValues.putIfAbsent(it, "") } }
    // T-RuntimeSlotFill 券 C：运行期占位值随新预览整表清空（D-6：不跨预览持久化）——
    // 旧占位 id 的值若残留，新预览里同 id 的占位会被「莫名其妙地填上」。
    slotValues.clear()
    slotRenderWarnings = emptyList()
    // 动态条件启用集合初始化（M13：复选框纯手动）——仅按 defaultEnabled，值空不联动勾选态
    enabledIds.clear()
    result.previewModel?.conditionViews.orEmpty().forEach { view ->
        if (view.defaultEnabled) enabledIds.add(view.id)
    }
    // T-M23-04：批量列级勾选初始化——按 BatchModel 默认勾选态（列名作 id，与条件 toggle 互斥）
    result.batchModel?.toggleColumns?.forEach { col ->
        if (col.checked) enabledIds.add(col.columnName)
    }
    // T-M24-04：XML 预览状态初始化。
    // T-MbgPreviewParityAndOpenPerf P7（面板口径对齐）：初始勾选必须与渲染**同源**。
    // 此前这里读 `view.defaultEnabled` 的朴素启发式（只判 `== null`），而 profile 抑制
    // （distinct / orderByClause 不展开）、choose 组互斥归并、M2 真实 kind 默认这三项都只在
    // `defaultState()` 里实现 ⇒ 它们在面板上**从未生效**：用户初始态仍带 DISTINCT、ORDER BY 1、
    // 四个互斥分支全勾（2026-11-12 真机截图实证）。现统一走 defaultState()，并把上方按 previewModel
    // 填的通用勾选清掉（XML 链以 XML 模型为准，batch/wrapper 链不共存）。
    result.xmlModel?.let { model ->
        val defaults = model.defaultState()
        enabledIds.clear()
        enabledIds.addAll(defaults.enabledIds)
        xmlForEachCounts.clear()
        xmlForEachCounts.putAll(defaults.forEachCounts)
        xmlForEachValues.clear()
        xmlForEachNulls.clear()
        xmlErrors = emptyList()
        // T-FullTableWriteRisk：风险态随新预览清场（渲染帧内按本轮产物重算，见 renderSql）
        writeRiskWarning = null
        xmlDollarSubstitutions = 0
        // T-M25.5：预渲染提取 bind 自动求值结果（参数行初始显示求值后的值，用户可覆盖）
        val initial = model.renderSql(XmlPreviewState(
            enabledIds = enabledIds.toSet(),
            forEachCounts = xmlForEachCounts.toMap(),
        ))
        initial.bindValues.forEach { (name, value) ->
            if (paramValues[name].isNullOrEmpty()) paramValues[name] = value
        }
    }
    // T-Ibatis2Gap 券 A：iBatis 交互态初始化——参数行/条件值输入按行清单播种（基线 SQL 里没有
    // `?` 也必须建行建输入框，这正是「参数没识别」的正解）；compareValue 预填条件值输入
    // （勾上 isEqual 即按比较值参与 WHERE）；iterate 列表与重渲染告警随新预览清场。
    result.ibatisParamModel?.let { ibatisModel ->
        ibatisModel.placeholderRows.forEach { paramValues.putIfAbsent(it.name, "") }
        ibatisModel.conditionRows.forEach { row ->
            row.property?.let { paramValues.putIfAbsent(it, row.compareValue ?: "") }
        }
        ibatisModel.dollarRows.forEach { paramValues.putIfAbsent(it.name, "") }
        ibatisIterateValues.clear()
        ibatisRenderWarnings = emptyList()
    }
    // P-05：历史召回（在 initialParamValues 之后，用户输入之前）
    recallFromHistory()
    // 模型级重生成路径：初始压缩/多行与格式化设置对齐（旧文本路径保持默认多行）
    result.previewModel?.let { compactMode = !it.formatSql }
    modeButton.text = modeButtonText()
    rebuildLeftPanel(result)
    refreshCompletionContext()
    // T-DbSchemaCompletion：后台预热本文档涉及表的数据源 schema，完成后再刷一次上下文
    //（数据源列进补全候选；不依赖 JOIN 图，落 T-PreviewExecDs 遗留的 P1-5）
    prefetchSchemaForCompletion(result)
    renderSql()
    updateMeta(result)
    // F-1：更新 JOIN 图标签页（仅 SELECT 含 JOIN 时显示）
    updateDiagramTab(result)
    // F-45：更新列信息标签页（仅 <pages> 预览时显示）
    updateColumnInfoTab(result)
    // T-PagesHql：HQL 转换前的原文标签页（仅转换过的预览显示）
    updateOriginalSqlTab(result)
    // O-4：缓存当前 SQL 供下次 Compare
    // UI-023：首渲染链上 editor 可能尚未创建（控制台/预热抢占），只读 editor 会恒 null——
    // 「差异对比」于是永远报「无上次预览可对比」。editor 缺失时用本次预览原文兜底（同一语义：
    // 缓存本次 SQL 供下次对比）。
    previousSql = editor?.document?.text ?: result.sql.takeIf { it.isNotBlank() }
    // M36.5：原生控制台准备（Ultimate 即刻展示原生控制台；Community 静默回退）。
    // T-PreviewExecWriteDefer：**惰性口径**（默认）下预览打开不准备控制台——这一步会写
    // `mpsql-exec.sql`，而该文件带方言映射，平台会为「语言替换」重算并推文件属性 ⇒ 整个工程进 dumb，
    // 还会在 EDT 上复活它的 PSI（`SlowOperations` SEVERE）。控制台交给用户第一次执行/切换数据源时由
    // 执行链 `selectAndExecute` 自行「准备 + 同步 exec 文件 + 执行」（既有行为）。
    if (PreviewConsoleEager.enabled()) {
        prepareDefaultConsole()
    } else {
        PreviewConsoleEager.recordDeferred()
        com.intellij.openapi.diagnostic.Logger.getInstance(SqlPreviewPanel::class.java).info(
            "[open-perf] console prep DEFERRED（惰性口径：预览打开不写 exec 文件）",
        )
    }
    // T-StartupReadLockFreeze §14.8：本次 M2 已转后台 —— 等**这一次解析落地**再重算。
    // 不能复用下面的 `runWhenSmart`：smart mode 现已就绪，它会立即触发并重算出同一份占位骨架，
    // 形成空转（每次空转还要再跑一遍装配）。这里等的是 `m2AwaitKey` 对应的那次检索完成。
    val m2AwaitKey = result.m2AwaitKey
    val m2Retry = result.retryWhenIndexReady
    if (m2AwaitKey != null && m2Retry != null) {
        val proj = project
        if (proj != null) {
            MbgExampleCallResolver.whenResolved(m2AwaitKey) {
                if (!Disposer.isDisposed(this)) {
                    SqlPreviewService.previewAsync(proj, { m2Retry() }) { fresh ->
                        if (fresh != null && !Disposer.isDisposed(this)) {
                            com.intellij.openapi.diagnostic.Logger
                                .getInstance(SqlPreviewPanel::class.java)
                                .info("[open-perf] m2 async ready applied")
                            showResult(fresh)
                        }
                    }
                }
            }
        }
    }
    // T-PreviewOpenPerfM2 M9：本次因索引未就绪（dumb mode）跳过过 M2 调用点反推——索引就绪后
    // **自动重算一次**。BGT 重算 + 回 EDT 重放 showResult；新结果的 retryWhenIndexReady 恒为 null
    //（那一刻已是 smart mode），因此不会自激循环；面板已 dispose 则放弃。
    if (m2AwaitKey == null) result.retryWhenIndexReady?.let { retry ->
        val proj = project
        if (proj != null) {
            DumbService.getInstance(proj).runWhenSmart {
                if (Disposer.isDisposed(this)) return@runWhenSmart
                SqlPreviewService.previewAsync(proj, { retry() }) { fresh ->
                    if (fresh != null && !Disposer.isDisposed(this)) {
                        com.intellij.openapi.diagnostic.Logger
                            .getInstance(SqlPreviewPanel::class.java)
                            .info("[open-perf] m2 retry after smart mode applied")
                        showResult(fresh)
                    }
                }
            }
        }
    }
}

/**
 * F-1：根据当前预览结果更新 JOIN 图标签页。
 *
 * 仅当 previewModel.statement 为 [SelectStatement] 且含非空 joins 时显示"JOIN 图"标签页；
 * 否则移除标签页（如有）。PlantUML 文本由 [JoinDiagramGenerator] 生成，渲染由 [DiagramPanel] 后台完成。
 */

internal fun SqlPreviewPanel.updateDiagramTab(result: PreviewResult) {
    // F-1 修复：previewModel 仅在「有动态条件」时才构造（无条件联表链为 null），故图判据先看它、
    // 缺失时回落到独立的 diagramStatement 载体——否则无条件的 JOIN 链拿不到「JOIN 图」标签页。
    val statement = result.previewModel?.statement ?: result.diagramStatement
    val hasJoins = statement is SelectStatement && statement.joins.isNotEmpty()
    if (hasJoins) {
        // 确保内容区已切换为标签页模式
        ensureTabbedContent()
        // T-Perf-09：schema 富化（数据源全量遍历）移后台预取——数千表冷缓存时 EDT 直跑冻结秒级；
        // 富化完成回 EDT 再展示。当前 PreviewResult 被替换（新预览）时作废迟到的应用。
        // T-Embed-02：数据源可用时把列类型/注释升级为 DB 真实值（int(11)/DB COMMENT），缺席静默回落
        val stmt = statement as SelectStatement
        val proj = project
        // T-F8：加载态包住「后台富化 + 回 EDT 换页」整段（showJoinDiagram 本体与 locateDbTables
        // 都在 EDT 同步跑，同一 EDT 事件内 startLoading 画不出来，故起止点必须跨事件）。
        // 这里只「进」；「出」的主收口点是 showJoinDiagram 末尾（正常路径两条分支都过它）。
        // T-TS-FixA：主收口点只在 showJoinDiagram **被进入**时生效——建模型抛在调用之前时
        // 它不会执行，故两条分支各自的 catch 内还必须显式摘圈（异常路径的收口点）。
        diagramPanel.showLoading()
        if (proj == null) {
            // T-TS-05：buildDiagramModel 移入 try——抛在 showJoinDiagram 调用**之前**时，
            // showJoinDiagram 的 finally 根本没机会执行，转圈会留在宿主层。
            try {
                showJoinDiagram(JoinDiagramGenerator.buildDiagramModel(stmt))
            } catch (t: Throwable) {
                // T-TS-FixA：本 catch 是这条分支的**唯一**收尾方——buildDiagramModel 是
                // showJoinDiagram 的**实参**，实参求值期抛出时方法根本没进入，其 finally
                // （唯一收口点）不会执行；此处不摘圈，上面 showLoading() 打开的转圈就永留宿主层，
                // 直到下一次预览或整图卸载（对照后台富化分支：那边同样在异常时显式摘圈，
                // 两条分支对同一异常的处理必须对称）。
                // 线程：updateDiagramTab 由 showResult 在 EDT 上同步调用，本 catch 亦在 EDT，
                // 直接摘即可——invokeLater 归位只服务于跨线程的后台富化分支。
                diagramPanel.hideLoading()
                com.intellij.openapi.diagnostic.Logger.getInstance(SqlPreviewPanel::class.java)
                    .warn("[T-F8] join diagram build failed (no project), loading cleared here", t)
            }
            return
        }
        com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread {
            // T-TS-05：建模型同样在 try 内——本拍一旦抛，pooled 线程终止、下面的 invokeLater
            // 永不投递，转圈就永远留在宿主层（收尾方只剩 showJoinDiagram，而它不会被调用）。
            val base = try {
                JoinDiagramGenerator.buildDiagramModel(stmt)
            } catch (t: Throwable) {
                com.intellij.openapi.diagnostic.Logger.getInstance(SqlPreviewPanel::class.java)
                    .warn("[T-F8] join diagram model build failed (background)", t)
                // 回 EDT 摘转圈：作废判定同下面那拍——转圈属于「当前加载」，不能摘后一次预览的
                com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                    if (current === result && project?.isDisposed != true) diagramPanel.hideLoading()
                }
                return@executeOnPooledThread
            }
            val enriched = try {
                cn.song.mybatisplus.visualizer.ui.diagram.DiagramSchemaEnricher.enrich(proj, base)
            } catch (t: Throwable) {
                com.intellij.openapi.diagnostic.Logger.getInstance(SqlPreviewPanel::class.java)
                    .warn("[T-Perf-09] diagram schema enrich failed, showing un-enriched model", t)
                base
            }
            // T-DbSchemaCompletion：本次富化是否一点数据源信息都没拿到（结构相等 = 没改动）。
            // 命中就说明模型未加载（预览打开常早于数据源建连）——记下来供数据源就绪后的补刷。
            val contributed = enriched != base
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                // T-F8：作废分支**不得**摘转圈——迟到的作废回调若停加载态，会把后一次预览
                // 刚打开的转圈一起摘掉（转圈是「当前加载」的状态，不是本次回调的状态）。
                // 此时加载态的归属方是后一次预览：它要么自己收尾（showJoinDiagram 末尾），
                // 要么走无 JOIN 分支（unloadJoinDiagram → diagramPanel.clear() 复位）。
                if (current !== result || project?.isDisposed == true) return@invokeLater
                if (!contributed) diagramEnrichRetryTarget = result
                // T-TS-05：建图异常不逃逸到平台事件泵——逃逸只会让平台记一条无上下文的错，
                // 而转圈已由 showJoinDiagram 的 finally 摘下；这里补一条带上下文的 warn 便于定位。
                try {
                    showJoinDiagram(enriched)
                } catch (t: Throwable) {
                    com.intellij.openapi.diagnostic.Logger.getInstance(SqlPreviewPanel::class.java)
                        .warn("[T-F8] join diagram build failed (post-enrich), loading cleared by finally", t)
                }
            }
        }
    } else {
        // 无 JOIN：整图卸载（移除 diagram 标签页 + 释放原生图 + 回收虚拟外键登记）
        removeDiagramTab()
        unloadJoinDiagram()
    }
}

/**
 * T-Dgm-04：按设置与 Diagrams 插件可用性渲染 JOIN 图。
 *
 * 原生路径：快照登记 → UmlEditorProvider.createEditor → 组件嵌入 [diagramTabHost]
 * （缩放/布局/折叠/导出全框架托管）；Diagrams 插件缺席或框架异常（buildTabComponent 返回 null）
 * 自动降级自绘 [DiagramPanel]，与 Community 行为一致。
 *
 * T-F8：本方法末尾是加载态的**主收口点**——两条调用分支（[updateDiagramTab] 的无 project
 * 同步分支与后台富化回 EDT 分支）正常路径都经此，故「摘转圈」写在这里而不是各调用点：结构上
 * 保证转圈一定晚于渲染被摘（原生图建图/自绘测量都在本方法内同步完成），调用方也不会漏收尾。
 * T-TS-FixA：主收口点只覆盖「进得来」的情形——建模型抛在**调用之前**（实参求值期）时本方法
 * 不会被进入，故两条分支的 catch 内各自还有一层异常收口（见 [updateDiagramTab]）。
 *
 * T-TS-05：收尾改成 `try { … } finally`——原生框架建图（`buildTabComponent` 反射链/文件编辑器
 * 创建）与自绘测量都可能抛，原先的「顺序执行 + 末尾摘转圈」在异常逃逸时直接跳过摘转圈那行，
 * 用户看到的是转圈永远留在宿主层（且异常还会顺着 EDT 事件泵往上冒）。finally 保证「进过加载态
 * 就一定出」，异常照旧向上抛给调用方的带日志兜底。
 */

internal fun SqlPreviewPanel.showJoinDiagram(model: DiagramModel) {
    try {
        // T-TS-05 测试缝：注入一个会抛的 render 复现建图异常路径（正常为 null）。
        // 为什么需要缝：结构合法的模型在测试沙盒里几乎不抛（同 DiagramPanel.renderGuarded 的
        // 单独成函数理由），异常兜底路径否则只能靠人工改线上代码才验得出来。
        val injectedRender = diagramRenderForTest
        if (injectedRender != null) {
            injectedRender(model)
            return
        }
        val nativeEnabled = PluginSettings.getInstance().state.joinDiagramNative
        // T-EmbedFkOrder F1：**必须先清旧图、再建新图**——旧图 dispose 会清空 JOIN 虚拟外键注册表
        //（JoinFkRegistry），顺序颠倒会把新图刚登记的 ON 条件整批抹掉：Database 原生图于是只剩节点
        // 没有连线（真机实证：同一面板里"一张图有连线、另一张没有"；含子查询的走 wrapper 路径不读
        // 注册表，故不受影响）。清理集中在此处（建图之前），登记之后不再有人清它。
        clearNativeDiagram()
        val native = if (nativeEnabled) {
            // T-Embed-03 降级链：Database 原生图（真实 DbTable + 虚拟外键 JOIN 线）优先，
            // 数据源缺席/表未定位/框架异常回落 A 路径自实现 Provider，再回落自绘渲染器
            (project?.let {
                cn.song.mybatisplus.visualizer.ui.diagram.nativefw.db.NativeDatabaseDiagramSupport
                    .buildTabComponent(it, model, MpSqlVisualizerBundle.message("diagram.tab.title"), this)
            })
                ?: NativeJoinDiagramSupport.buildTabComponent(project, model, MpSqlVisualizerBundle.message("diagram.tab.title"), this)
        } else {
            null
        }
        diagramTabHost.removeAll()
        if (native != null) {
            currentNativeDiagram = native
            diagramTabHost.add(native, java.awt.BorderLayout.CENTER)
        } else {
            diagramTabHost.add(diagramPanel, java.awt.BorderLayout.CENTER)
            diagramPanel.showDiagram(model)
        }
        diagramTabHost.revalidate()
        diagramTabHost.repaint()
    } finally {
        // T-F8：图已换入 → 退出加载态（渲染失败时 showDiagram 内部已落错误页并复位，此处幂等）。
        // T-TS-05：异常路径同样必须走到这里——否则转圈永留宿主层。
        diagramPanel.hideLoading()
    }
}

/**
 * T-TS-05 异常兜底测试缝：非 null 时 [showJoinDiagram] 的换图动作改走它（注入会抛的 render）。
 *
 * 只在测试里赋值；生产恒 null（多一次空判，无语义影响）。
 */

internal fun SqlPreviewPanel.clearNativeDiagram() {
    currentNativeDiagram?.let {
        // 两条原生路径的 clientProperty key 不同，各 dispose 一次（未命中为 no-op）
        NativeJoinDiagramSupport.disposeNativeEditor(it)
        cn.song.mybatisplus.visualizer.ui.diagram.nativefw.db.NativeDatabaseDiagramSupport.disposeNativeEditor(it)
        diagramTabHost.remove(it)
    }
    currentNativeDiagram = null
}

/** T-EmbedFkOrder F2：整图卸载（无 JOIN/面板清空）——释放原生图并回收虚拟外键登记。 */

internal fun SqlPreviewPanel.unloadJoinDiagram() {
    clearNativeDiagram()
    diagramPanel.clear()
    cn.song.mybatisplus.visualizer.ui.diagram.nativefw.db.NativeDatabaseDiagramSupport.clearRegisteredFk()
}

/** 确保内容区为标签页模式（含 SQL + 可选的 JOIN 图）。 */

internal fun SqlPreviewPanel.ensureTabbedContent(addDiagramTab: Boolean = true) {
    val tabPane = contentTabPane
    if (tabPane != null) return // 已切换
    // 从当前布局中取出 split（SQL 视图）
    val center = (layout as BorderLayout).getLayoutComponent(BorderLayout.CENTER)
    if (center != null) remove(center)
    // 构建标签页
    val pane = JTabbedPane().apply {
        addTab(MpSqlVisualizerBundle.message("panel.tab.sql"), center)
        if (addDiagramTab) {
            // T-F8：标签页内容是加载面板（内含 diagramTabHost）——转圈盖住整页，
            // 原生/自绘两条路径共用同一个加载面
            addTab(MpSqlVisualizerBundle.message("diagram.tab.title"), diagramLoadingHost)
        }
    }
    // F-42 修复：渲染完成时组件可能处于 hidden（标签页未被选中），swapContent/revalidate
    // 对 hidden 组件无效——切到"JOIN 图"标签页时强制刷新，使图像真正显示
    if (addDiagramTab) {
        pane.addChangeListener {
            if (pane.selectedIndex == 1 && currentNativeDiagram == null) {
                diagramPanel.refreshAfterVisible()
            }
        }
    }
    add(pane, BorderLayout.CENTER)
    contentTabPane = pane
    revalidate()
    repaint()
}

/** 移除 JOIN 图标签页（恢复纯 SQL 视图）。 */

internal fun SqlPreviewPanel.removeDiagramTab() {
    val tabPane = contentTabPane ?: return
    val sqlContent = tabPane.getComponentAt(0)
    remove(tabPane)
    add(sqlContent, BorderLayout.CENTER)
    contentTabPane = null
    revalidate()
    repaint()
}

// ------------------------------------------------------------------
// F-45：maintainPage 列信息标签页
// ------------------------------------------------------------------

/**
 * F-45：根据当前预览结果更新列信息标签页。
 * 仅当 result.pagesColumns 非 null 时显示"列信息"标签页；否则移除标签页（如有）。
 */

internal fun SqlPreviewPanel.updateColumnInfoTab(result: PreviewResult) {
    if (result.pagesColumns != null) {
        ensureTabbedContent(addDiagramTab = false)
        val tabPane = contentTabPane ?: return
        // 已添加则不重复添加
        if (!hasTabTitle(tabPane, COLUMN_INFO_TAB_TITLE)) {
            val panel = buildColumnInfoPanel(result.pagesColumns)
            tabPane.addTab(COLUMN_INFO_TAB_TITLE, panel)
        }
    } else {
        removeColumnInfoTab()
    }
}

/** 构建列信息面板（列标识/标题/类型/可见性 表格）。 */

internal fun SqlPreviewPanel.buildColumnInfoPanel(columns: List<PagesColumn>): JComponent {
    val header = arrayOf(
        MpSqlVisualizerBundle.message("pages.columns.id"),
        MpSqlVisualizerBundle.message("pages.columns.title"),
        MpSqlVisualizerBundle.message("pages.columns.dataType"),
        MpSqlVisualizerBundle.message("pages.columns.visible"),
    )
    val data = columns.map {
        arrayOf(it.id, it.title, it.dataType, if (it.visible) "✅" else "❌")
    }.toTypedArray()
    val table = com.intellij.ui.table.JBTable(object : javax.swing.table.DefaultTableModel(data, header) {
        override fun isCellEditable(row: Int, column: Int): Boolean = false
    }).apply {
        autoResizeMode = com.intellij.ui.table.JBTable.AUTO_RESIZE_ALL_COLUMNS
        tableHeader.reorderingAllowed = false
    }
    // O-85：列信息表恢复 Ctrl+A 全选（IDEA 全局 Ctrl+A 被「选中文本」语义抢占、
    // JBTable 默认 selectAll 绑定在此场景不生效——显式绑 InputMap/ActionMap）。
    val selectAllKey = javax.swing.KeyStroke.getKeyStroke("control pressed A")
    table.setInputMap(javax.swing.JComponent.WHEN_FOCUSED, javax.swing.InputMap().apply {
        put(selectAllKey, "mpsv.selectAll")
    })
    table.actionMap.put("mpsv.selectAll", object : javax.swing.AbstractAction() {
        override fun actionPerformed(e: java.awt.event.ActionEvent) {
            table.selectAll()
        }
    })
    return JBScrollPane(table)
}

/** 移除列信息标签页。 */

internal fun SqlPreviewPanel.removeColumnInfoTab() {
    val tabPane = contentTabPane ?: return
    // 从末尾开始找列信息标签页（可能在 JOIN 图之后）
    for (i in tabPane.tabCount - 1 downTo 0) {
        if (tabPane.getTitleAt(i) == COLUMN_INFO_TAB_TITLE) {
            tabPane.removeTabAt(i)
            break
        }
    }
    // 只剩 SQL 标签页时恢复纯 SQL 视图
    if (tabPane.tabCount == 1) {
        val sqlContent = tabPane.getComponentAt(0)
        remove(tabPane)
        add(sqlContent, BorderLayout.CENTER)
        contentTabPane = null
        revalidate()
        repaint()
    }
}

/**
 * T-PagesHql：根据当前预览结果更新「原文」标签页。
 *
 * 仅当 [PreviewResult.originalSql] 非空（HQL/JPQL 被转换过）时显示；连续预览不同语句时替换内容，
 * 非 HQL 预览则移除页签并恢复纯 SQL 视图。原文只读、等宽字体、不参与编辑/执行。
 */
internal fun SqlPreviewPanel.updateOriginalSqlTab(result: PreviewResult) {
    val original = result.originalSql?.takeIf { it.isNotBlank() }
    if (original == null) {
        removeOriginalSqlTab()
        return
    }
    ensureTabbedContent(addDiagramTab = false)
    val tabPane = contentTabPane ?: return
    val panel = buildOriginalSqlPanel(original)
    val existing = (0 until tabPane.tabCount).firstOrNull { tabPane.getTitleAt(it) == ORIGINAL_SQL_TAB_TITLE }
    if (existing == null) {
        tabPane.addTab(ORIGINAL_SQL_TAB_TITLE, panel)
    } else {
        tabPane.setComponentAt(existing, panel)
    }
}

/** 构建原文只读面板（等宽字体 + 不折行，便于与转换后 SQL 逐行对照）。 */
internal fun SqlPreviewPanel.buildOriginalSqlPanel(text: String): JComponent {
    val area = JTextArea(text).apply {
        isEditable = false
        lineWrap = false
        font = com.intellij.openapi.editor.colors.EditorColorsManager.getInstance()
            .globalScheme.getFont(com.intellij.openapi.editor.colors.EditorFontType.PLAIN)
        border = JBUI.Borders.empty(6)
        caretPosition = 0
    }
    return JBScrollPane(area)
}

/** 移除原文标签页（只剩 SQL 时恢复纯 SQL 视图）。 */
internal fun SqlPreviewPanel.removeOriginalSqlTab() {
    val tabPane = contentTabPane ?: return
    for (i in tabPane.tabCount - 1 downTo 0) {
        if (tabPane.getTitleAt(i) == ORIGINAL_SQL_TAB_TITLE) {
            tabPane.removeTabAt(i)
            break
        }
    }
    if (tabPane.tabCount == 1) {
        val sqlContent = tabPane.getComponentAt(0)
        remove(tabPane)
        add(sqlContent, BorderLayout.CENTER)
        contentTabPane = null
        revalidate()
        repaint()
    }
}

/** 检查标签页是否已存在指定标题。 */
internal fun SqlPreviewPanel.hasTabTitle(tabPane: JTabbedPane, title: String): Boolean {
    for (i in 0 until tabPane.tabCount) {
        if (tabPane.getTitleAt(i) == title) return true
    }
    return false
}

/** 刷新补全上下文（表名/列名，可能随新预览变化）——M16.2 双载体：Editor userData 优先 + PSI 兜底。
 *  M34 回归修复：原生 SQL 高亮迁移后 Editor/PSI 对象在预览切换间复用（文档不变），
 *  三级回退的 Document→Context 映射需随上下文刷新同步更新，否则落入旧预览的过期表/列。 */

internal fun mergePreviewWarnings(initial: String?, current: List<String>): String? =
    (listOfNotNull(initial?.takeIf { it.isNotBlank() }) + current.filter { it.isNotBlank() })
        .distinct().joinToString("；").ifEmpty { null }

/**
 * T-PreviewWarnBannerSummary：警示文本 → 分行清单（**只按 `\n` 切**，trim 后过滤空项）。
 *
 * **为什么要分**：`PreviewResult.warning` 是**多行**字符串（降级原因逐条一行，见
 * T-EmbeddedShellParentUnresolved 实测 4 行），而横幅 `JLabel` 与 Swing tooltip 都是单行控件，
 * `\n` 在 Swing 里不换行，直接喂原文只会连成一条超长串、尾部被裁成半句。
 *
 * **为什么不用全角「；」当分隔**（2026-12-04 决策，已实测踩到）：[mergePreviewWarnings] 确实用
 * 「；」连接**多来源**，但合并后来源边界已丢失，而中文技术文案里「；」本身就是常见标点——
 * 实测既有 `WarningVisibilityTest` 的一句散文警示被误切成 2 条，横幅显示「共 2 条」。
 * 按「；」切等于猜，猜错的代价是用户看到一条并不存在的「第 2 条」。
 * 取舍：只认数据层真实表达「多条」的 `\n`；「；」合并的多来源场景退化为「1 条不摘要」，
 * 等于改动前行为（通常也只有 2 句短文本，单行放得下），不会更差。
 *
 * 切分只在这里做：`currentWarning` 本身（复制按钮 / 点击弹框 / meta tooltip 的事实源）逐字不动，
 * 多行是分层信息，压平后不可再分。
 */
internal fun warningLines(text: String?): List<String> =
    text?.split('\n')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?: emptyList()

/**
 * T-PreviewWarnBannerSummary2：横幅**可见**文本里首条正文的字符上限。
 *
 * 60 是**估算值，不是精确像素预算**：横幅 `JBLabel` 实测可见宽度 600–800px，中文 12px 字号下约
 * 10–13 字符/100px，扣掉前缀（「⚠ 预览未完整还原（共 4 条）— 」）与尾部指引句占的份额，首条正文
 * 大约只剩 50–70 字。取 60 是想让「常见中英混排的字段名 + 原因」基本能在一行里说完。
 * 精确值要按字体度量算（[DegradationBanner] 的宽度预算走的是另一套），这里不做、也不值得为它引依赖；
 * 重要的是**被裁掉的是正文尾部，不是条数**（条数已前置，见 [warningBannerSummary]）。
 */
internal const val BANNER_FIRST_LINE_MAX_CHARS = 60

/**
 * T-PreviewWarnBannerSummary2：横幅**可见**文本的正文段——只取首条，超长按字符数截断。
 *
 *  - 0 条（`null` / `""` / 纯空白）→ `null`，调用方据此不挂横幅；
 *  - 1 条 → **原样返回**（逐字不变：绝大多数场景只出一条警示，视觉零变化是硬约束，
 *    也保证单条场景的产物与改动前逐字一致）；
 *  - ≥2 条 → 首条（超 [maxChars] 时截断后补 `…`）。
 *
 * **不再自己拼条数**（2026-12-04 二次修正）：上一版把「（共 N 条，点击查看全部）」拼在首条**之后**，
 * 而首条实测 206–222 字符 ≈ 2400px、横幅可见宽度只有 600–800px——后缀落在第 220 字符处，用户永远
 * 看不到，等于改动没生效。条数改由 `*Multi` 模板**前置**输出（见 [warningBannerText]），
 * 本函数只负责「首条 + 截断」。
 */
internal fun warningBannerSummary(text: String?, maxChars: Int = BANNER_FIRST_LINE_MAX_CHARS): String? {
    if (text == null) return null
    val lines = warningLines(text)
    return when (lines.size) {
        0 -> null
        1 -> text
        else -> {
            val first = lines.first()
            // trimEnd：截断点常落在中英混排的空格上，留着会出现「… 展平失败… 」这种半截词尾
            if (first.length <= maxChars) first else first.take(maxChars).trimEnd() + "…"
        }
    }
}

/**
 * T-PreviewWarnBannerSummary2：横幅**可见全文**——按条数分流模板。
 *
 *  - 单条（绝大多数场景）→ `panel.banner.renderFailed` / `renderNote` + **原文直出**，
 *    产物与改动前**逐字一致**（硬约束：视觉零变化）；
 *  - 多条 → `panel.banner.renderFailedMulti` / `renderNoteMulti`，条数**前置**在前缀后面，
 *    正文只留 [warningBannerSummary] 给的**截断首条**。
 *
 * **为什么条数必须前置**（2026-12-04 二次修正，实测取证）：上一版把「（共 4 条，点击查看全部）」
 * 拼在首条之后，而首条实测 206–222 字符 ≈ 2400px、横幅 `JBLabel` 可见宽度只有 600–800px——
 * 后缀落在第 220 字符处，**用户永远看不到**，「让用户知道有几条」这个目的完全没达成。
 * 放在前缀后面，任何宽度下都先于正文被看到。
 *
 * 抽成纯函数（而不是把拼接留在 [SqlPreviewPanel.updateMeta] 里）是为了让这条护栏能被单测直接
 * 钉住：测试若自己复述一遍模板拼接，自洽的复述不等于生产拼接正确。
 *
 * @param isNote UI-001 的信息级分档（ℹ 说明 / ⚠ 未完整还原），只切前缀、不切摘要策略
 */
internal fun warningBannerText(warning: String?, isNote: Boolean): String? {
    // 0 条（null / 空串 / 纯空白）→ null：与 [warningBannerSummary] / [warningTooltipHtml] 同口径，
    // 否则空白输入会渲染出「⚠ 预览未完整还原 —  可检查…」这种只有前缀和指引句的空横幅。
    val lineCount = warningLines(warning).size
    if (lineCount == 0) return null
    return if (lineCount > 1) {
        MpSqlVisualizerBundle.message(
            if (isNote) "panel.banner.renderNoteMulti" else "panel.banner.renderFailedMulti",
            warningBannerSummary(warning) ?: warning,
            lineCount,
        )
    } else {
        MpSqlVisualizerBundle.message(singleBannerKey(isNote), warning)
    }
}

/**
 * T-PreviewWarnBannerSummary2：tooltip 的事实源——**完整全文**套**单条**模板（前缀落首行、指引句
 * 落末行），再交给 [warningTooltipHtml] 分行转义。
 *
 * 不能拿 [warningBannerText] 的产物当 tooltip 源：多条模板里只剩截断首条，悬停会把后面几条
 * （连同被截掉的正文）整段丢掉——而 tooltip 存在的意义就是「正文被裁后还有路看全文」。
 */
internal fun warningTooltipSource(warning: String?, isNote: Boolean): String? =
    warning?.takeIf { warningLines(it).isNotEmpty() }
        ?.let { MpSqlVisualizerBundle.message(singleBannerKey(isNote), it) }

/** UI-001 前缀分档：真降级「⚠ 预览未完整还原」/ 信息性说明「ℹ 说明」。 */
private fun singleBannerKey(isNote: Boolean): String =
    if (isNote) "panel.banner.renderNote" else "panel.banner.renderFailed"

/**
 * T-PreviewWarnBannerSummary：横幅**悬停**提示——Swing tooltip 认 HTML，用 `<br>` 逐条分行。
 *
 * 必须转义 `&` `<` `>`（**先 `&` 再 `<`/`>`**，顺序反了会把刚生成的 `&lt;` 二次转义成 `&amp;lt;`）：
 * 警示文本里常出现 SQL 片段（`<`）、泛型（`<T>`）、`&&`，不转义会被 Swing 的 HTML 渲染吞掉或错乱。
 * 切分后逐条拼接，**不再保留原换行**（否则 `<br>` 与原 `\n` 会重复出空行）。
 */
internal fun warningTooltipHtml(text: String?): String? {
    val lines = warningLines(text)
    if (lines.isEmpty()) return null
    return "<html>" + lines.joinToString("<br>") { escapeWarningHtml(it) } + "</html>"
}

private fun escapeWarningHtml(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

/**
 * T-PreviewStmtTypeScope：判型依据的可见行片段——「类型依据: remove() 消费（第 120 行）」。
 *
 * 行号取不到时（文档不可用 / 跨文件证据）退到不带行号的文案，不显示「第 0 行」这种噪声。
 */
internal fun stmtTypeSourceText(evidence: WrapperConsumption): String =
    if (evidence.line > 0) {
        MpSqlVisualizerBundle.message("panel.meta.stmtTypeSource", evidence.methodName, evidence.line)
    } else {
        MpSqlVisualizerBundle.message("panel.meta.stmtTypeSourceNoLine", evidence.methodName)
    }

/**
 * T-RawWrapperEntity P1：实体回推来历的可见行片段——「实体来源: 方法形参 `QueryWrapper<XxEntity>`
 * （search 第 12 行）」。
 *
 * 行号取不到时退到不带行号的文案（不显示「第 0 行」这种噪声），与 [stmtTypeSourceText] 同口径。
 */
internal fun entityOriginText(origin: WrapperEntityOrigin): String =
    if (origin.line > 0) {
        MpSqlVisualizerBundle.message("panel.meta.entityFromParam", origin.paramTypeText, origin.methodName, origin.line)
    } else {
        MpSqlVisualizerBundle.message("panel.meta.entityFromParamNoLine", origin.paramTypeText, origin.methodName)
    }

/** T-PreviewStmtTypeScope：判型档位 → 产物语句形态标签（SQL 关键字，双语不译）。 */
internal fun stmtTypeKindLabel(kind: ConsumptionKind): String = when (kind) {
    ConsumptionKind.DELETE -> "DELETE"
    ConsumptionKind.COUNT -> "SELECT COUNT(*)"
    ConsumptionKind.EXISTS -> "SELECT EXISTS"
    ConsumptionKind.UPDATE_ENTITY -> "UPDATE"
    ConsumptionKind.PAGE -> "LIMIT"
}

/**
 * T-PreviewStmtTypeScope：判型依据的悬停段——列出该 wrapper 上识别到的**全部**消费调用。
 *
 * 长度 > 1 才产出：判型只取一条（D-2：锚点所在语句 > 锚点之后最近一条），把落选的摊开，
 * 用户才能看懂「为什么这一行不是它」而不必去猜或翻源码。
 */
internal fun stmtTypeCandidatesSection(result: PreviewResult): String {
    if (result.otherConsumptions.isEmpty()) return ""
    val lines = result.otherConsumptions.joinToString("\n") { consumption ->
        val where = if (consumption.line > 0) {
            "${consumption.fileName}:${consumption.line}"
        } else {
            consumption.fileName
        }
        "  $where  ${consumption.methodName}() → ${stmtTypeKindLabel(consumption.kind)}"
    }
    return "\n\n" + MpSqlVisualizerBundle.message("panel.meta.stmtTypeCandidates", lines)
}

/**
 * T-PreviewStmtTypeScope D-3：把「预览目标」按钮与当前结果对齐。
 *
 * 判定依据可能来自同方法另一条语句——同一个 wrapper 变量先喂 `update(entity, w)`、重新赋值后再喂
 * `delete(w)`，这是真实工程里很常见的复用写法。此时不替用户拍板：按钮列出全部档位，默认落在
 * D-2 命中的那一档。只有一档（或多档但没挂重算闭包）时按钮隐藏，常规预览零占位。
 */
internal fun SqlPreviewPanel.updateStmtTypeSwitch(result: PreviewResult) {
    stmtTypeOptions = result.statementTypeOptions
    stmtTypeSwitcher = result.statementTypeSwitch
    stmtTypeCurrent = result.decidingConsumption?.kind
    stmtTypeEvidences = listOfNotNull(result.decidingConsumption) + result.otherConsumptions
    val button = stmtTypeButton ?: return
    if (result.statementTypeOptions.size < 2 || result.statementTypeSwitch == null) {
        button.isVisible = false
        return
    }
    button.isVisible = true
    button.text = MpSqlVisualizerBundle.message("panel.stmtType.button", stmtTypeKindLabelOf(stmtTypeCurrent))
}

/**
 * D310（2026-11-30）：原 D273 的 `updatePlanTreeButtonVisibility()` 已**删除**，不保留空实现。
 *
 * 它存在的唯一职责是「按渲染方言点亮/隐藏那个直显按钮」；入口搬进「更多」菜单后，菜单项是
 * 常驻的（不按方言过滤，理由见 [moreActions] 末项注释），没有任何可见性需要刷新。留一个空壳
 * 函数只会成为「看起来还在管什么」的死代码诱饵——下次有人按它加过滤逻辑，菜单项就会重新
 * 开始忽隐忽现。方言不支持时的出路是点击后的降级链（`ExplainPanelChannel.decide()` 的格式
 * 白名单 + 三条回退理由），与 D273 原按钮「点了给理由」的收口口径一致。
 */

/** T-PreviewStmtTypeScope D-3：档位标签（null = 默认 SELECT，即该链上没有被消费改判）。 */
internal fun stmtTypeKindLabelOf(kind: ConsumptionKind?): String =
    kind?.let { stmtTypeKindLabel(it) } ?: "SELECT"

/** T-PreviewStmtTypeScope D-3：弹层条目文案——档位 + 依据（方法名/行号），当前生效项打勾。 */
internal fun stmtTypeOptionLabel(
    kind: ConsumptionKind,
    current: Boolean,
    evidence: WrapperConsumption?,
): String {
    val mark = if (current) "✓ " else "   "
    val detail = evidence?.let { c ->
        c.methodName + "()" + if (c.line > 0) MpSqlVisualizerBundle.message("panel.stmtType.line", c.line) else ""
    }
    return mark + stmtTypeKindLabel(kind) + (detail?.let { " · $it" } ?: "")
}

/**
 * T-PreviewStmtTypeScope D-3：弹出「预览目标」列表（复用 [moreActionsStep] 的 BaseListPopupStep 先例，
 * 本仓现网风格；动作体延后到弹层销毁之后执行，避免平台判焦点风险）。
 */
internal fun SqlPreviewPanel.showStmtTypePopup() {
    if (stmtTypeOptions.size < 2) return
    val anchorButton = stmtTypeButton ?: return
    val items = stmtTypeOptions.map { kind ->
        stmtTypeOptionLabel(kind, kind == stmtTypeCurrent, stmtTypeEvidences.firstOrNull { it.kind == kind })
    }
    val step = object : com.intellij.openapi.ui.popup.util.BaseListPopupStep<String>(
        MpSqlVisualizerBundle.message("panel.stmtType.popupHint"),
        items,
    ) {
        override fun onChosen(
            selectedValue: String?,
            finalChoice: Boolean,
        ): com.intellij.openapi.ui.popup.PopupStep<*>? {
            if (!finalChoice) return null
            val kind = stmtTypeOptions.getOrNull(items.indexOf(selectedValue))
            if (kind != null) {
                // 与「更多」菜单同款：动作延后到弹层销毁后执行（平台焦点风险已知）
                ApplicationManager.getApplication().invokeLater { switchStmtType(kind) }
            }
            return com.intellij.openapi.ui.popup.PopupStep.FINAL_CHOICE
        }
    }
    com.intellij.openapi.ui.popup.JBPopupFactory.getInstance()
        .createListPopup(step)
        .show(com.intellij.ui.awt.RelativePoint(anchorButton, java.awt.Point(0, anchorButton.height)))
}

/**
 * T-PreviewStmtTypeScope D-3：按指定档位重算当前预览并重放结果。
 *
 * 重算走 [SqlPreviewService.previewAsync]（后台 ReadAction + EDT 回调），与 `retryWhenIndexReady`
 * 同一先例；面板已销毁则丢弃（不允许晚到产物回写）。
 */
internal fun SqlPreviewPanel.switchStmtType(kind: ConsumptionKind) {
    val switcher = stmtTypeSwitcher ?: return
    val proj = project ?: return
    SqlPreviewService.previewAsync(proj, { switcher(kind) }) { fresh ->
        if (fresh != null && !Disposer.isDisposed(this)) showResult(fresh)
    }
}

internal fun SqlPreviewPanel.updateMeta(result: PreviewResult) {
    val meta = buildList {
        result.wrapperType?.let { add("${MpSqlVisualizerBundle.message("panel.meta.type")}: ${it.name}") }
        result.tableName?.let { add("${MpSqlVisualizerBundle.message("panel.meta.table")}: $it") }
        // T-PagesHql：源语言非 SQL 时明示「已转换」（用户投诉的一半是「不知道插件做了什么」）
        if (result.sourceLanguage != SourceLanguage.SQL) {
            add(MpSqlVisualizerBundle.message("panel.meta.sourceLanguage", result.sourceLanguage.name))
        }
        // T-PreviewStmtTypeScope：判型依据——语句类型来自哪一次消费调用（方法名 + 行号）。
        // 用户报障「查询链被识别成 UPDATE」的真实成因是判型依据落在同方法另一条语句上，本段把它摆到明面。
        result.decidingConsumption?.let { add(stmtTypeSourceText(it)) }
        // T-RawWrapperEntity P1：实体回推来历——裸 wrapper 的表名来自消费方法形参的泛型，
        // 不是用户写的；meta 行把这件事摆明，用户不必怀疑插件在猜。
        result.entityOrigin?.let { add(entityOriginText(it)) }
        // D328 D3：注解链的 MP 占位片段来源。`XML select: annotation` 对「注解直显」与
        // 「注解 + wrapper 片段注入」两路逐字相同，排障时看不出片段到底有没有进来；
        // 失败原因仍走横幅（warning 唯一事实源），本行只说「有没有注入」。
        result.ewFragmentSource?.let { add(it) }
        // T-M24-04：XML 语句元信息（类型 + parameterType）
        result.xmlModel?.let { xml ->
            // A5 后续（真机 §6.11 #11-A5）：同 id 的 `databaseId` 变体被选中时正文已切换，meta 却只写
            // 语句 id——用户看不出自己选的是哪个变体。变体后缀与 gutter / 导航项同款 ` [mysql]`
            // （见 XmlSqlGutterLineMarkerProvider.statementName / MapperNavigationGotoRelatedProvider）。
            // `variantDatabaseId` 仅在锚点精确命中时非 null（见 XmlPreviewService.anchoredVariantDatabaseId），
            // 默认语句与「按 id 取首条」旧回退路径不拼，逐字节等于改动前。
            val variant = xml.variantDatabaseId?.let { " [$it]" }.orEmpty()
            add("XML ${xml.kind.name.lowercase()}: ${xml.statementId}$variant")
            xml.parameterType?.let { add("parameterType: $it") }
        }
    }.joinToString("   ")
    // UI-001：告警唯一事实源分档——MyBatis XML 链维持「基线告警 + 本轮 xmlErrors」合并；
    // iBatis rerender 链以「本轮重渲染结果」为唯一事实源：基线无参渲染的降级告警在供值后
    // 必须消失（架构口径「触发即显示、恢复即隐藏」），不做会话级残留——「刷新」重走 renderSql
    // 同一分支，同样收敛。
    currentWarningIsNote = if (result.rerender != null) ibatisRenderWarningIsNote else result.informationalWarning
    currentWarning = if (result.rerender != null) {
        mergePreviewWarnings(null, ibatisRenderWarnings)
    } else {
        mergePreviewWarnings(
            result.warning,
            if (result.xmlModel != null) xmlErrors else emptyList(),
        )
    }
    // T-PreviewActionRow D-5：缺失片段补齐入口随本轮载荷刷新（无缺失 / 无注入方即隐藏，不占高度）
    refreshMissingFragmentHint(result.missingFragmentIds)
    val warningLine = currentWarning?.let { if (currentWarningIsNote) "   ℹ $it" else "   ⚠ $it" } ?: ""
    // T-SourceJumpFunnel P2-2：调用栈快照并入 meta 提示行（截断展示；T-StackHoverUi 起
    // 完整链归悬停弹层）。
    // 文案组装抽为纯函数 [buildStackDigestInlineLine]（同文件顶层）——§3.3 验收项
    // 单测直断截断长度/截断标记，无需真机目视。
    val stackInline = buildStackDigestInlineLine(result.stackDigest)
    // T-SqlPerf：性能建议文案单独一行（HTML 换行）。
    // T-PreviewTopOverlap F3：原文分段缓存，label 文本按宽度预算重拼（applyMetaTruncation）
    // T-SourceJumpFunnel P5 修复：调用栈摘要并入**可见行**——验收项前半句「meta 行显示调用栈」
    // 在可见行上成立。该行受 F3 宽度预算约束，故按**主体 / 摘要**两段缓存（见 metaLineHead /
    // metaLineDigest）：预算不足时先截摘要、主体仅在自身超预算时才中段省略（复核 20260920 修正
    // ——把摘要直接拼进单段文本会让 F3 的中段省略在窄窗下连主体一起挤掉，只剩「…」+ 栈底帧，
    // 优先级倒挂）。
    // T-DialectStatusLiveRefresh：方言决策与其余分段分开缓存——执行/绑定后只重组方言段
    // （recomposeDialectStatusText），不重跑本函数的警示/横幅/错误按钮全链。
    currentDialectDecision = result.dialectDecision
    // T-PreviewInfoLayout D-2：meta 行**不再拼警告正文**——同一句 warning 已在黄色横幅里（含 tooltip、
    // 点击看全文、「复制错误信息」），meta 再贴一份只会跟表名/判型依据抢那点可见宽度，还会被截成半句。
    // 悬停仍要看得到完整原因：warningLine 单独补进 tooltip（见下 metaTooltipCore）。
    metaCoreText = meta
    metaLineDigest = stackInline
    metaPerfSegments = buildPerfSegments(result)
    // T-PreviewStmtTypeScope：判型依据的「全部候选」进悬停（可见行只留命中的那一条，避免挤掉表名）
    metaTooltipCore = meta + warningLine + metaPerfSegments.joinToString("；") { it.text } +
        stmtTypeCandidatesSection(result)
    // T-PreviewStmtTypeScope D-3：同步「预览目标」切换入口（多档可见，单档隐藏）
    updateStmtTypeSwitch(result)
    // D310：「查看计划树」自本条起是「更多」菜单的常驻项，方言支持与否由点击后的既有降级链
    // 说明——不再有「按方言点亮/隐藏按钮」这道可见性要在这里刷新
    // （原 D273 的 updatePlanTreeButtonVisibility() 已随入口迁移删除）。
    metaTooltipSuffix = dialectCapabilityTooltipSection(result)
    applyDialectStatusSegment()
    // T-StackBizFrame S3：线程名随快照一起喂弹层（标题展示；null 时标题退回纯「调用栈」）
    stackHover.updateDigest(result.stackDigest, result.threadName)
    metaLabel.foreground = if (currentWarning != null) {
        // T-DarkTheme：IDE 标准错误前景命名色（亮暗主题自适应；暗色下非亮红不刺眼）
        JBColor.namedColor("ErrorForeground", JBColor.RED)
    } else {
        JBUI.CurrentTheme.Label.foreground()
    }
    // T-M25.3：错误复制按钮的刷新放在横幅同步**之后**（见函数末尾）——D321 起横幅本身也是
    // 分档来源（[copyMessageKind] 读 [errorTierBanner]），先刷按钮就会用上一帧的横幅状态定档。
    // T-PreviewUx-Pack #2：渲染警示横幅（三要素：哪段没还原=渲染产物，为什么=warning 原文，
    // 能做什么=指引）；警示存在即显示，恢复即清除（降级链横幅 DEGRADED 不受本清除影响）
    if (currentWarning != null) {
        val warning = currentWarning ?: ""
        degradationBanner.show(
            DegradationBanner.Kind.RENDER_WARNING,
            // T-PreviewWarnBannerSummary2：可见全文（单条原文直出 / 多条条数前置 + 截断首条），
            // 分流逻辑在 [warningBannerText]——抽成纯函数是为了让「计数前置」这条护栏能被单测
            // 直接钉住，而不是在测试里复述一遍模板拼接（复述自洽 ≠ 生产拼接正确）。
            warningBannerText(warning, currentWarningIsNote) ?: warning,
            // T-StandaloneHintAndWarning：横幅是单行 JLabel，超宽必被裁——tooltip 给完整文案，
            // 与「点击横幅看全文」两条路都通（组件早就支持第三参，此前调用点漏传）。
            // T-PreviewWarnBannerSummary：完整文案改为**分行** HTML（`<br>`），转义后悬停才看得清。
            // T-PreviewWarnBannerSummary2：事实源始终是**完整全文**套单条模板——`*Multi` 模板里
            // 只有截断首条，拿它做 tooltip 会把后面几条（连同被截掉的正文）整段丢掉。
            warningTooltipHtml(warningTooltipSource(warning, currentWarningIsNote)),
        )
        // T-StandaloneHintAndWarning：横幅正文可点 → 完整提示对话框（可选中/复制/滚动）。
        // 回调只在有警示时挂，清除时摘掉（避免空点）。
        degradationBanner.onDetailsRequested = { showWarningDetails() }
    } else {
        degradationBanner.onDetailsRequested = null
        degradationBanner.clear(DegradationBanner.Kind.RENDER_WARNING)
    }
    // T-FullTableWriteRisk：无 WHERE 的 DELETE/UPDATE（XML 链产物随勾选实时变化，最典型是勾掉
    // `_parameter != null` 后变成全表写）。**优先级高于上面那条「预览未完整还原」**——预览可能是
    // 完整还原的，用户最该知道的是这一句；故独占写风险类别、用不带「未完整还原」前缀的文案，
    // 两者互不冒充（同档优先级下后写者占位，见 DegradationBanner.priority）。
    val writeRisk = result.xmlModel?.let { writeRiskWarning }
    if (writeRisk != null) {
        degradationBanner.show(
            DegradationBanner.Kind.WRITE_RISK,
            MpSqlVisualizerBundle.message(writeRisk.bundleKey),
        )
    } else {
        degradationBanner.clear(DegradationBanner.Kind.WRITE_RISK)
    }
    // T-DollarInjectMark：`${}` 直替信息提示（最低优先——警示/降级挂起时让位，
    // 清除后下次 updateMeta 回位；✕ 关闭后会话级记忆不再弹）。只加元数据不改渲染文本。
    // D252 T-DollarPlainSqlBanner：计数来源按形态互斥取值——XML 渲染链沿用面板渲染计数
    // （xmlDollarSubstitutions，XML 引擎「字符串内同样计数」口径）；非 XML 形态（裸 SQL 直贴，
    // 独立工作台/弹窗同一内嵌面板）读产物计数（dollarRawCount，string-aware 口径——字符串
    // 字面量内的 ${} 是字面量不标记）。两链各自忠实各自引擎，不跨链统一。iBatis 链与
    // Wrapper/JPA/日志链两计数恒 0 不挂（iBatis 可见性走 `$x$` 风险行，既有渠道）。
    // 互斥取值而非「或」拼接：xmlDollarSubstitutions 是面板渲染态（仅 xmlModel != null 轮复位），
    // 纯 SQL 结果读它会残留上一轮 XML 计数造成误挂。
    val dollarBannerCount = if (result.xmlModel != null) xmlDollarSubstitutions else result.dollarRawCount
    if (currentWarning == null && dollarBannerCount > 0 && !dollarMarkDismissedSession) {
        degradationBanner.show(
            DegradationBanner.Kind.DOLLAR_INJECT,
            MpSqlVisualizerBundle.message("panel.banner.dollarInject", DOLLAR_TOKEN, dollarBannerCount),
        )
    } else {
        degradationBanner.clear(DegradationBanner.Kind.DOLLAR_INJECT)
    }
    // T-M25.3 / D309 / D320 / D321：错误复制按钮随「屏幕上此刻的信息」可见——横幅同步完成后
    // 才能定档，故这一处必须留在本函数**末尾**（全部横幅 show/clear 之后）。
    // D309：可见面含性能建议（此前性能建议只有渲染没有出口——用户视角：屏幕上明明有一条 ⚠ 却拿不走）。
    // D320：可见性之外**文案也随内容走**（错误→「复制错误信息」/ 只有诊断→「复制诊断信息」）。
    // D321：只有横幅、没有警示槽时同样归错误档。
    // 三者同出单一入口 [applyCopyButtonState]（→ [copyMessageKind]），文案、显隐、复制内容不各说各话。
    applyCopyButtonState()
    // F3：复制错误按钮显隐改变工具栏理想宽，预算随显隐重算（lastMetaBudget 复位后应用）
    lastMetaBudget = -1
    applyMetaTruncation()
}

/**
 * T-PreviewTopOverlap F3：元信息宽度预算截断。
 *
 * 预算 = topRow 宽 − 工具栏理想宽 − topRow 边距 − metaLabel 左右边距；未布局（width<=0）跳过，
 * 等组件首显/拉伸时由 ComponentListener 触发。超预算时 meta 行中段省略（复用 T-M26.3 ellipsize）。
 * T-PreviewInfoLayout D-2/D-3：meta 只剩单行（不含警告、不含性能建议），第二行的宽度问题整体消失。
 */

internal fun SqlPreviewPanel.applyMetaTruncation() {
    // T-PreviewInfoLayout D-3：性能建议有自己的整行，先刷新它（与 meta 预算互不牵连）
    applyPerfRow()
    if (metaLineText.isEmpty()) return
    val width = topRow.width
    if (width <= 0) {
        // 未布局（showResult 先于首帧布局 / headless 测试）：先展示全文，布局后由 ComponentListener 按预算重截
        metaLabel.text = fullDisplayText()
        return
    }
    val budget = (width - toolbarPanel.preferredSize.width - topRow.insets.let { it.left + it.right } - 16)
        .coerceAtLeast(MIN_META_BUDGET_PX)
    if (budget == lastMetaBudget) return
    lastMetaBudget = budget
    val metrics = metaLabel.getFontMetrics(metaLabel.font)
    val widthOf = { s: String -> metrics.stringWidth(s) }
    metaLabel.text = metaLineWithinBudget(metaLineText, metaLineHead, metaLineDigest, widthOf, budget)
}

/**
 * T-PreviewInfoLayout D-3：刷新性能建议整行。
 *
 * 宿主是 `northHost` 里 topRow 正下方的独立行，宽度＝面板宽（不再减去工具栏），所以同样的建议
 * 不会再被截成「…集，建议添加 LIMIT」。预算按行自身宽度算，放不下时沿用 [perfLineHtml] 的
 * 「丢尾段 + …」策略；tooltip 恒全文。
 */
internal fun SqlPreviewPanel.applyPerfRow() {
    if (metaPerfSegments.isEmpty()) {
        perfLabel.isVisible = false
        perfLabel.text = ""
        perfLabel.toolTipText = null
        return
    }
    val plain = metaPerfSegments.joinToString("；") { it.text }
    perfLabel.isVisible = true
    perfLabel.toolTipText = plain
    val rowWidth = perfRow.width
    if (rowWidth <= 0) {
        // 未布局：先给全文（含原着色），布局后由 perfRow 的 ComponentListener 按预算重截
        perfLabel.text = "<html>" + metaPerfSegments.joinToString("；") {
            "<font color=\"${it.color}\">${it.text}</font>"
        } + "</html>"
        return
    }
    val insets = perfRow.insets.let { it.left + it.right } + perfLabel.insets.let { it.left + it.right }
    val budget = (rowWidth - insets).coerceAtLeast(MIN_META_BUDGET_PX)
    perfLabel.text = "<html>${perfLineHtml(budget, perfLabel.getFontMetrics(perfLabel.font))}</html>"
}

/** F3：全文展示文本（未布局/预算充裕时）——meta 行单行；性能建议走 [applyPerfRow]。 */

internal fun SqlPreviewPanel.fullDisplayText(): String = metaLineText

/** F3：perf 行预算内重拼——逐段（含「；」分隔宽）按像素累计，放得下保留原着色；放不下丢尾段并加省略号。 */

internal fun SqlPreviewPanel.perfLineHtml(budget: Int, metrics: FontMetrics): String {
    val segments = metaPerfSegments
    if (segments.isEmpty()) return ""
    val indent = "   "
    var used = metrics.stringWidth(indent)
    val rendered = StringBuilder(indent)
    var kept = 0
    segments.forEachIndexed { index, segment ->
        val piece = (if (index > 0) "；" else "") + segment.text
        val pieceWidth = metrics.stringWidth(piece)
        if (kept > 0 && used + pieceWidth > budget) return@forEachIndexed
        if (kept == 0 && used + pieceWidth > budget) {
            // 首段放不下：首段文本尾部省略至预算，后续段全弃（HTML 标签外截断，tooltip 恒全文）
            val text = ellipsize(segment.text, metrics, (budget - used).coerceAtLeast(MIN_META_BUDGET_PX / 2))
            rendered.append("<font color=\"").append(segment.color).append("\">").append(text).append("</font>")
            return rendered.toString()
        }
        rendered.append(if (index > 0) "；" else "")
            .append("<font color=\"").append(segment.color).append("\">").append(segment.text).append("</font>")
        used += pieceWidth
        kept++
    }
    if (kept < segments.size) {
        rendered.append("<font color=\"").append(segments[kept - 1].color).append("\">…</font>")
    }
    return rendered.toString()
}

/**
 * F2/T-SqlPerf：构建性能建议分段（可见文本 + 颜色）。ERROR/WARN 红前缀 ⚠，INFO 蓝前缀 ℹ。
 */

internal fun SqlPreviewPanel.buildPerfSegments(result: PreviewResult): List<MetaPerfSegment> {
    val warnings = result.perfWarnings ?: return emptyList()
    if (warnings.isEmpty()) return emptyList()
    return warnings.map { warning ->
        val isError = warning.severity == PerfSeverity.ERROR || warning.severity == PerfSeverity.WARN
        val prefix = if (isError) "⚠ " else "ℹ "
        MetaPerfSegment(
            text = prefix + localizeWarning(warning),
            // T-UN-13（T-UiNative）：HTML 段色写死 hex → namedColor 取主题色再注入（亮值不变，
            // HTML 结构与截断逻辑不动）
            color = MpvsUiColors.htmlHex(if (isError) MpvsUiColors.PERF_ERROR_TEXT else MpvsUiColors.PERF_INFO_TEXT),
        )
    }
}

/**
 * F-2：本地化单条性能警告（取 i18n 文案 + 参数替换）。
 */

internal fun SqlPreviewPanel.localizeWarning(warning: PerfWarning): String {
    val args = warning.messageArgs.toTypedArray()
    return if (args.isNotEmpty()) {
        MpSqlVisualizerBundle.message(warning.messageKey, *args)
    } else {
        MpSqlVisualizerBundle.message(warning.messageKey)
    }
}

/**
 * T-M25.3：一键复制完整错误信息（用户实测：弹窗顶部 ⚠ 警示文本难以选中复制；
 * 复制内容为完整 warning——解析/渲染错误合并文本，非显示截断）。
 *
 * D309：性能建议纳入同一出口。此前 perf 行（[metaPerfSegments] → perfLabel）**只有渲染没有复制路径**，
 * 用户想拿走屏幕上的那条建议只能手选 HTML 渲染的 label——粘出来带 `<font>` 标签残渣。现在复制文本
 * 直接取 [metaPerfSegments]（＝与 perf 行同源的「⚠/ℹ 前缀 + [localizeWarning]」，不经宽度预算截断），
 * 粘出来就是屏幕上那句话的原文；与可见性判据 [hasCopyableMessage] 同源，避免「按钮出现但复制空」。
 *
 * 分隔符用换行而非 perf 行可见的「；」：单条建议本身常含逗号与分号（如「标识符使用了 " 引用，
 * {1} 方言默认不接受（其标识符引号是 {2}）。在 {1} 下，…；…，故该语句仍可能报语法错」），
 * 继续用「；」会把多条黏成一句分不清边界的流水账；换行是复制给 issue/聊天/日志时的自然段落
 * 边界，也与 warning 内部的既有分隔语言一致（日志链「执行报错 + 参数未还原」本身就是 "\n" 拼接）。
 * 顺序：警示在前（真降级/报错更紧急），性能建议按 perf 行原顺序随后。
 * 无警示也无性能建议时返回 false（不闪对号、不动剪贴板）。
 *
 * D320 修订：上面这段「警示在前、性能建议随后」的拼接只适用于**只有诊断建议**时多段之间的
 * 分隔与顺序；两类**并存**时不再拼接——错误优先，只复制警示（见 [copyMessageKind] 与函数体）。
 */

internal fun SqlPreviewPanel.copyError(): Boolean {
    // D320（2026-12-07，用户原话「应该根据内容动态显示的，例如有错误信息和诊断信息，
    // 那就是错误信息优先」）：复制内容按 [copyMessageKind] 分档，与按钮文案/可见性同一判据——
    // 有警示槽内容时**只**复制警示（错误优先，不掺诊断）；只有诊断建议时复制诊断原文。
    // 旧实现在两者并存时把警示与 perf 段一起拼进剪贴板，与「文案写着错误信息」不符：用户
    // 复制一条报错去贴 issue，却连带粘上几句与报错无关的性能建议。
    val text = when (copyMessageKind()) {
        // D321：错误档按「警示槽 > 横幅 > 诊断建议」取**唯一**来源（文案与内容同源，不拼接）。
        // [errorCopySource] 在 ERROR 档下必然非 null（分档判据即「两个来源任一在场」），
        // 兜底 `?: return false` 只为不把空串写进剪贴板。
        CopyMessageKind.ERROR -> errorCopySource() ?: return false
        CopyMessageKind.DIAGNOSTICS -> metaPerfSegments.joinToString("\n") { it.text }
        CopyMessageKind.NONE -> return false
    }
    UiTextClipboard.copy(text)
    return true
}

/**
 * D321：错误档的**唯一**复制来源——警示槽 [SqlPreviewPanel.currentWarning] 优先，其次才是
 * 面板内嵌横幅里属于错误类的那一条（[errorTierBanner]）。
 *
 * 顺序即「屏幕上哪条更权威」：警示槽是同一轮 [SqlPreviewPanel.updateMeta] 里驱动横幅的源文本
 * （横幅只是它在单行里被套了前缀/计数的呈现），所以警示槽在场时复制原文，不复制横幅的呈现文案。
 */
private fun SqlPreviewPanel.errorCopySource(): String? =
    currentWarning ?: errorTierBanner()?.second

/**
 * D321：横幅里**算「错误信息」**的那一条（null = 没有，或只有不属于错误档的提示）。
 *
 * - 计入 [DegradationBanner.Kind.DEGRADED] / [DegradationBanner.Kind.WRITE_RISK] /
 *   [DegradationBanner.Kind.RENDER_WARNING]：三者都在讲「产物本身有问题」（没完整还原、全表写、
 *   渲染失败），屏幕上是一条 ⚠/降级横幅，用户要拿走的就是它；
 * - **不计入** [DegradationBanner.Kind.DOLLAR_INJECT]：`${}` 直替是措辞中性的可关闭信息提示
 *   （✕ 可关、橙色信息档），把它套上「复制错误信息」等于把中性提示说成本插件出错。
 *
 * 用白名单而非「排除 DOLLAR_INJECT」：将来新增类别时默认**不**冒充错误信息，误报比漏报贵。
 * 同档多条并存时取横幅**当前显示**的那一条（优先级已由 [DegradationBanner.priority] 定序，
 * 这里不重排）：DEGRADED > WRITE_RISK/RENDER_WARNING（同档后写者占位）。
 */
internal fun SqlPreviewPanel.errorTierBanner(): Pair<DegradationBanner.Kind, String>? =
    degradationBanner.visibleProblem()?.takeIf { (kind, _) ->
        when (kind) {
            DegradationBanner.Kind.DEGRADED,
            DegradationBanner.Kind.WRITE_RISK,
            DegradationBanner.Kind.RENDER_WARNING,
            -> true
            DegradationBanner.Kind.DOLLAR_INJECT -> false
        }
    }

/**
 * D320：工具栏复制按钮的**产物类别**——文案、可见性、复制内容三者的唯一事实源。
 *
 * 分档依据是「屏幕上此刻哪一类信息在场」：
 *  - [CopyMessageKind.ERROR]：警示槽 [SqlPreviewPanel.currentWarning] 非空（渲染/解析错误、
 *    降级告警（DEGRADED 链）、执行报错、`${}`/空剪贴板等行内提示，以及信息级 note），
 *    **或**面板内嵌横幅里属于错误类的那一条（D321，见 [errorTierBanner]）——
 *    屏幕上是一条 ⚠（或 ℹ）横幅/红字，用户要拿走的就是它 → 文案「复制错误信息」；
 *  - [CopyMessageKind.DIAGNOSTICS]：上述两类皆空、只有性能/诊断建议
 *    ([SqlPreviewPanel.metaPerfSegments]，屏幕上是独立的「⚠/ℹ 建议」行）→ 文案「复制诊断信息」；
 *  - [CopyMessageKind.NONE]：三者皆空 → 按钮隐藏、点击不复制。
 *
 * 错误优先：并存时归 [CopyMessageKind.ERROR]（真降级/报错比优化建议更紧急，且按钮只有
 * 一个文案位）。这也意味着「文案是错误信息」时复制内容里**不会**出现诊断段——文案与复制内容
 * 不允许各说各话。错误档内部同样只取**一个**来源（警示槽 > 横幅），见 [copyError]。
 */
internal enum class CopyMessageKind {
    NONE,
    ERROR,
    DIAGNOSTICS,
}

/**
 * D309/D320：可复制面判据——渲染/解析警示（[currentWarning]）或性能建议（[metaPerfSegments]）任一在场。
 *
 * 抽成单一函数是为了让**可见性**与 [copyError] 的**复制内容**同源：只放宽可见性而不改复制内容，
 * 就会出现「按钮出现、点了复制出 null」的半截修法（用户点了等于没反应）。
 * 调用点必须在 `metaPerfSegments` 按本轮结果赋值之后求值（[updateMeta] 内的既有顺序已满足）。
 */

internal fun SqlPreviewPanel.hasCopyableMessage(): Boolean =
    copyMessageKind() != CopyMessageKind.NONE

/** D320：单一分档判据（可见性 / 文案 / 复制内容共用）。 */
internal fun SqlPreviewPanel.copyMessageKind(): CopyMessageKind = when {
    currentWarning != null -> CopyMessageKind.ERROR
    // D321：屏幕上只有横幅（警示槽为空）时也算错误档——降级/写风险/渲染警示横幅本身就是
    // 「产物有问题」的呈现，此时按钮若无来源就整条隐藏，用户看着一条 ⚠ 却拿不走
    // （D309 修过的同款半截缺口，只是那时漏了横幅这条信道）。DOLLAR_INJECT 不算，见 [errorTierBanner]。
    errorTierBanner() != null -> CopyMessageKind.ERROR
    metaPerfSegments.isNotEmpty() -> CopyMessageKind.DIAGNOSTICS
    else -> CopyMessageKind.NONE
}

/**
 * D320：分档 → 按钮文案。文案只随类别变，不随条数/严重度变（[CopyMessageKind.NONE] 时按钮
 * 隐藏，给「错误信息」作锚点文案，下次可见时由 [applyCopyButtonState] 立即改正）。
 */
internal fun copyButtonLabel(kind: CopyMessageKind): String = when (kind) {
    CopyMessageKind.DIAGNOSTICS -> MpSqlVisualizerBundle.message("panel.copyDiagnostics")
    CopyMessageKind.ERROR, CopyMessageKind.NONE -> MpSqlVisualizerBundle.message("panel.copyError")
}

/**
 * D320：按钮「文案 + 可见性」的唯一刷新入口——两者出自同一个 [copyMessageKind]，结构上排除
 * 「文案写错误信息、点的却是诊断」或「按钮现、复制空」这类不同源漂移。
 *
 * 每个改动了警示槽或 perf 段的路径都必须走这里（[updateMeta]、[showEmptyClipboardHint]）；
 * [clear] 是唯一例外，理由见该处注释（此刻两槽不同步，直写 false 才是终态正确写法）。
 */
internal fun SqlPreviewPanel.applyCopyButtonState() {
    val button = errorCopyButton ?: return
    val kind = copyMessageKind()
    button.isVisible = kind != CopyMessageKind.NONE
    button.text = copyButtonLabel(kind)
}
