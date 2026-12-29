// T-SyncK2JMaster482 波D1 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelResultView.kt
// （T-M53-II 2026-10-10：SqlPreviewPanel 的「结果区/图表与列信息 Tab 装配、工具栏与元信息渲染」内聚成员，
//   以同包扩展函数形式搬出——方法体逐字符搬运）
package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.model.BatchColumn;
import cn.song.mybatisplus.visualizer.model.ConditionView;
import cn.song.mybatisplus.visualizer.model.ConsumptionKind;
import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.WrapperConsumption;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlPreviewModel;
import cn.song.mybatisplus.visualizer.sql.JoinDiagramGenerator;
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity;
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning;
import cn.song.mybatisplus.visualizer.ui.diagram.DiagramModel;
import cn.song.mybatisplus.visualizer.ui.diagram.DiagramPanel;
import cn.song.mybatisplus.visualizer.ui.diagram.nativefw.NativeJoinDiagramSupport;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.util.MpvsUiColors;
import cn.song.mybatisplus.visualizer.util.UiTextClipboard;
import cn.song.mybatisplus.visualizer.xml.PagesColumn;
import cn.song.mybatisplus.visualizer.xml.XmlPreviewState;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.PopupStep;
import com.intellij.openapi.ui.popup.util.BaseListPopupStep;
import com.intellij.ui.JBColor;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import kotlin.Pair;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.AbstractAction;
import javax.swing.BoxLayout;
import javax.swing.InputMap;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JTabbedPane;
import javax.swing.KeyStroke;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * {@code SqlPreviewPanelResultView.kt}（T-M53-II 拆分件）的 Java 承载类——扩展函数
 * {@code fun SqlPreviewPanel.foo(...)} 落为 {@code public static R foo(SqlPreviewPanel receiver, ...)}。
 *
 * <p>含结果区/图表与列信息 Tab 装配、工具栏与元信息渲染相关成员。</p>
 */
public final class SqlPreviewPanelResultViewKt {

    private SqlPreviewPanelResultViewKt() {
    }

    /** 顶部工具栏：复制错误 / 压缩多行切换 / 格式化 / 关键字换行 / 竖向排列 / 执行计划 / 刷新 / 更多。 */
    @NotNull
    public static JBPanel<JBPanel<?>> toolbar(@NotNull SqlPreviewPanel p) {
        JBPanel<JBPanel<?>> panel = new JBPanel<JBPanel<?>>();
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        p.errorCopyButton = SqlPreviewPanelExecutionKt.smallButton(
                p, MpSqlVisualizerBundle.message("panel.copyError"), () -> {
                    if (copyError(p)) {
                        // T-ExecCopyFix：复制成功反馈（对齐 SqlClickPreview.flashCopied 对号语义）
                        if (p.errorCopyButton != null) CopyFeedback.flashCopied(p.errorCopyButton);
                    }
                });
        p.errorCopyButton.setVisible(false);
        panel.add(p.errorCopyButton);
        p.modeButton = SqlPreviewPanelExecutionKt.smallButton(
                p, SqlPreviewPanelExecutionKt.modeButtonText(p), () -> {
                    SqlPreviewPanelSqlViewKt.toggleCompact(p);
                    p.modeButton.setText(SqlPreviewPanelExecutionKt.modeButtonText(p));
                });
        panel.add(p.modeButton);
        panel.add(SqlPreviewPanelExecutionKt.smallButton(
                p, MpSqlVisualizerBundle.message("panel.format"), () -> SqlPreviewPanelSqlViewKt.formatSql(p)));
        // M-KeywordWrap：关键字换行（子句顶格换行、同行内容压一行）
        panel.add(SqlPreviewPanelExecutionKt.smallButton(
                p, MpSqlVisualizerBundle.message("panel.keywordWrap"), () -> SqlPreviewPanelSqlViewKt.formatClauseLine(p)));
        // T-VStack：竖向排列（INSERT 列清单/VALUES 逐行竖排 + 值行尾列名配对标注）
        panel.add(SqlPreviewPanelExecutionKt.smallButton(
                p, MpSqlVisualizerBundle.message("panel.vertical"), () -> SqlPreviewPanelSqlViewKt.formatVertical(p)));
        // M37.2：EXPLAIN（真实执行计划，静态规则标注同屏对照）。
        // T-MergeFollowup-01：master T-PreviewTopOverlap 重构按钮行时把 dev 的 add 行删掉而注释残留，
        // explainSql() 全树零调用（合并语义丢失无冲突标记实锤）——补回，保持内联高频位（对齐 M37M38 文档 §2.3）。
        panel.add(SqlPreviewPanelExecutionKt.smallButton(
                p, MpSqlVisualizerBundle.message("panel.explain"), () -> SqlPreviewPanelExecutionKt.explainSql(p)));
        // D310（2026-11-30，用户原话「这个查看计划树按钮 移动到更多应该更合适吧」）：原 D273 的
        // 「查看计划树」按钮已从本行移入「更多」折叠菜单（见 moreActions() 末项）。搬走的理由与
        // D273 当初的定位一致：它与紧邻的「执行计划」是一对——后者走当前开关状态（高频、主路径），
        // 前者是「这次换个看法」（低频、旁路），两者并排要用户在一排按钮里辨差别，正是按钮行拥挤的
        // 来源。动作体一字未改（仍是 explainSql(forceStructured = true)），D273 红线不变。
        // 菜单项**常驻**，不再有「按方言点亮」的可见性要刷新（理由见 moreActions() 末项注释）。
        // T-UiCoord F1（2026-09-21 用户要求）：回滚 SQL 折叠进「更多」——低频动作（只对
        // INSERT/UPDATE/DELETE 有意义）不再与格式化/刷新同列直显。**推翻** T-RollbackSql F3 与
        // T-MergeR2IntoMaster §3.2 的「一键直达 / 执行计划之后刷新之前」定案，改判依据见
        // docs/开发计划/20260921-1338-T-UiCoord-…-开发计划.md §三 F1；动作体 showRollbackSql() 一字未改。
        panel.add(SqlPreviewPanelExecutionKt.smallButton(
                p, MpSqlVisualizerBundle.message("panel.refresh"), () -> SqlPreviewPanelSqlViewKt.refreshView(p)));
        // T-PreviewTopOverlap F2：「更多」折叠菜单入口（低频动作收纳）
        panel.add(SqlPreviewPanelExecutionKt.smallButton(
                p, MpSqlVisualizerBundle.message("panel.more"), () -> showMoreActionsPopup(p)));
        return panel;
    }

    /**
     * 「更多」折叠菜单的四项低频动作（文案键沿用原工具栏按钮，执行体一字不差）。
     *
     * <p>T-UiCoord F1：回滚 SQL 置于<b>首位</b>——四项里它最常用，而折叠会降低可发现性，
     * 首项是成本最低的补偿（对齐「菜单按使用频率排序」）。</p>
     */
    @NotNull
    public static List<Pair<String, Runnable>> moreActions(@NotNull SqlPreviewPanel p) {
        List<Pair<String, Runnable>> list = new ArrayList<>();
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.rollbackSql"),
                () -> SqlPreviewPanelExecutionKt.showRollbackSql(p)));
        // T-DialectGatePassDeadChain（2026-11-02 用户实测「换源没有反应」）：换源入口**常驻**——
        // 状态行那两段蓝字只在方言冲突态出现，一旦执行失败，错误行会把它们顶掉，而「想换源」恰恰
        // 最常发生在这时。原生控制台下拉靠不住：exec 文件被平台 per-file 关联钉在旧源上
        //（见 ExecFileBinding），只有插件入口会先 detach + 清 pin 再枚举全源。
        list.add(new Pair<>(MpSqlVisualizerBundle.message("execute.dialectGate.action.switchDataSource"),
                () -> SqlPreviewPanelExecutionKt.switchDataSourceInPlace(p)));
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.param.import"),
                () -> SqlPreviewPanelParamPanelKt.importParamsFromClipboard(p)));
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.compare"),
                () -> SqlPreviewPanelSqlViewKt.showSqlDiff(p)));
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.share"),
                () -> SqlPreviewPanelSqlViewKt.showShareDialog(p)));
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.portableExport"),
                () -> SqlPreviewPanelExecutionKt.exportPortableSql(p)));
        // R36：回放脚本导出（参数已填回的可执行 .sql；沿用 O-91 同款入口与写盘/通知链）
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.replayExport"),
                () -> SqlPreviewPanelExecutionKt.exportReplayScript(p)));
        // R37（T-LaneB D95）：安全 AI 上下文交递——脱敏参数化块进剪贴板（未接 MCP 用户的安全出口）
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.aiContext"),
                () -> SqlPreviewPanelExecutionKt.copyAsAiContext(p)));
        // T-AiContextLegibility B：显式含表列名出口（值仍打码，引号内容不复制）
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.aiContext.identifiers"),
                () -> SqlPreviewPanelExecutionKt.copyAsAiContext(p, true)));
        // R42（阶段二合并批）：DML 影响面预演——UPDATE/DELETE 执行前的只读 COUNT 试算
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.dmlImpact"),
                () -> SqlPreviewPanelExecutionKt.estimateDmlImpact(p)));
        // D310（2026-11-30）：D273 的「查看计划树」从主按钮行移到这里，**追加在末位**——
        // 既有十项的顺序零扰动（守卫 SqlPreviewTopRowLayoutTest 钉着那十项的顺序），语义上也
        // 与同族的「DML 影响面」相邻（都是一次性的只读旁路预演）。动作体一字未改（D273 红线
        // 不变：explainSql(forceStructured = true) 不写任何设置项）。
        //
        // **常驻，不按方言过滤**（与 D273 原「只有支持的方言才点亮」是行为变更）：菜单项随方言
        // 忽隐忽现比「点了给一个明确理由」更难理解。点击后走 explainSql(forceStructured = true)
        // 内部既有的降级链：ExplainPanelChannel.decide() 的格式白名单（TEXT/XML 档不硬解析）
        // 已经会回退，无需在这里复刻第二套方言白名单。
        list.add(new Pair<>(MpSqlVisualizerBundle.message("panel.explain.planTree"),
                () -> SqlPreviewPanelExecutionKt.explainSql(p, true)));
        return list;
    }

    /**
     * F2：弹出「更多」折叠菜单（锚定按钮下方；JBPopupFactory + BaseListPopupStep 路线为本项目
     * 现网先例：SqlClickPreview / DataSourceSelector）。show 依赖真实屏幕，测试只构造 step 不弹层。
     */
    public static void showMoreActionsPopup(@NotNull SqlPreviewPanel p) {
        List<Pair<String, Runnable>> actions = moreActions(p);
        JButton anchor = null;
        for (Component c : p.toolbarPanel.getComponents()) {
            if (c instanceof JButton) anchor = (JButton) c;
        }
        if (anchor == null) return;
        JBPopupFactory.getInstance()
                .createListPopup(moreActionsStep(p, actions))
                .show(new RelativePoint(anchor, new Point(0, anchor.getHeight())));
    }

    /** F2：构造折叠菜单 step（独立可测——items 与 onChosen 委托可直接断言，无需真实弹层）。 */
    @NotNull
    public static BaseListPopupStep<String> moreActionsStep(
            @NotNull SqlPreviewPanel p, @NotNull List<Pair<String, Runnable>> actions) {
        List<String> items = new ArrayList<>();
        for (Pair<String, Runnable> a : actions) items.add(a.getFirst());
        return new BaseListPopupStep<String>(null, items) {
            @Override
            public PopupStep<?> onChosen(@Nullable String selectedValue, boolean finalChoice) {
                // N4 修复（2026-09-21）：动作体**一律延后到弹层销毁之后**执行。
                // 三项动作（导入参数 / 差异对比 / 分享）都会弹**模态对话框**，此前在 onChosen 内同步弹，
                // 平台判为焦点风险并记 SEVERE——原文即修法：「Showing dialogs in PopupStep.onChosen can
                // result in focus issues. Please put the dialog showing code into invokeLater…」
                // （`#c.i.u.p.u.PopupImplUtil`，栈指向本方法 :891 → importParamsFromClipboard:3482）。
                // **真机后果比日志噪音严重**：第一次点「确定」被弹层收走，用户感受是「点了没反应」。
                // 本方法返回 FINAL_CHOICE 后弹层即销毁，故 invokeLater 的体在弹层已销毁时才跑。
                Runnable action = null;
                for (Pair<String, Runnable> a : actions) {
                    if (a.getFirst().equals(selectedValue)) {
                        action = a.getSecond();
                        break;
                    }
                }
                if (action != null) {
                    final Runnable actionFinal = action;
                    ApplicationManager.getApplication().invokeLater(actionFinal);
                }
                return PopupStep.FINAL_CHOICE;
            }
        };
    }

    /**
     * T-RollbackSql：回滚 SQL 视图入口（面板【回滚SQL】按钮）。
     *
     * <p>生成结果分层（计划 §2.2）：Complete/Partial 打开 RollbackSqlDialog；可解析的
     * UPDATE/DELETE（Unable 但有快照工作流）同样进视图——人工恢复指引 + 粘贴快照生成回滚；
     * 完全不可推导（解析失败/MERGE/DDL/SELECT）不弹视图，仅消息框说明原因与人工恢复路径。</p>
     */
    public static void showResult(@NotNull SqlPreviewPanel p, PreviewResult input) {
        // T-DialectInferFix：渲染方言与临时文件映射必须同源。来源自带的精确方言（日志/历史条目）
        // 优先，否则走统一决策链（数据源 → 项目配置/驱动依赖 → SQL 语法特征）。判不出来时保持 null，
        // 由映射侧继承平台设置——不再让渲染端与 PSI 各自落 MySQL。
        PreviewResult result = cn.song.mybatisplus.visualizer.sql.PreviewDialectResolver
                .withResolvedDialect(input, p.project);
        p.current = result;
        // UI-004：新预览的结果区是干净的，旧方言提示不跨预览残留。
        p.lastDialectGateMessage = null;
        // O-145 W7：在结果/渲染时冻结 AUTO/MANUAL，执行点击时只读取此快照；设置随后变化不改写历史事实。
        p.executionDialectRenderMode = p.project != null
                ? (cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.getInstance(p.project)
                        .effectiveDialectAuto()
                        ? cn.song.mybatisplus.visualizer.execute.ExecutionDialectGate.RenderMode.AUTO
                        : cn.song.mybatisplus.visualizer.execute.ExecutionDialectGate.RenderMode.MANUAL)
                : cn.song.mybatisplus.visualizer.execute.ExecutionDialectGate.RenderMode.UNKNOWN;
        // T-M19-StorageClear：新预览会从结果模型重新初始化全部参数态，此刻才允许旧面板接纳清理后的
        // 新存储代际；停留在原预览的面板始终保持旧代际，其防抖/管理方案写回全部被拒。
        // T-SyncK2JMaster82：对齐 master showResult 两行——此前 k2j 漏译（adopt 与方言同步均未接线）。
        p.paramHistoryCache.adoptCurrentGenerationForFreshPreview();
        // O-145 W5：渲染方言与临时 PSI 使用同一事实；必须先于 renderSql/createEditor。
        SqlPreviewPanelEditorLifecycleKt.syncPreviewDialectMapping(p, result);
        // 参数值按 source 初始化（T-M42：优先取预填初始值——日志识别 `param1` → 日志参数值；
        // 其余空字符串；多条件复用同一 source 共享一个值）
        p.paramValues.clear();
        for (String source : result.getUnresolvedParams()) {
            String initial = result.getInitialParamValues().get(source);
            p.paramValues.putIfAbsent(source, initial != null ? initial : "");
        }
        List<ConditionView> conditionViews = result.getPreviewModel() != null
                ? result.getPreviewModel().getConditionViews() : null;
        if (conditionViews == null) conditionViews = List.of();
        for (ConditionView view : conditionViews) {
            if (view.getValueSource() != null) p.paramValues.putIfAbsent(view.getValueSource(), "");
        }
        // T-RuntimeSlotFill 券 C：运行期占位值随新预览整表清空（D-6：不跨预览持久化）——
        // 旧占位 id 的值若残留，新预览里同 id 的占位会被「莫名其妙地填上」。
        p.slotValues.clear();
        p.slotRenderWarnings = List.of();
        // 动态条件启用集合初始化（M13：复选框纯手动）——仅按 defaultEnabled，值空不联动勾选态
        p.enabledIds.clear();
        for (ConditionView view : conditionViews) {
            if (view.isDefaultEnabled()) p.enabledIds.add(view.getId());
        }
        // T-M23-04：批量列级勾选初始化——按 BatchModel 默认勾选态（列名作 id，与条件 toggle 互斥）
        if (result.getBatchModel() != null) {
            List<BatchColumn> toggleColumns = result.getBatchModel().getToggleColumns();
            if (toggleColumns != null) {
                for (BatchColumn col : toggleColumns) {
                    if (col.isChecked()) p.enabledIds.add(col.getColumnName());
                }
            }
        }
        // T-M24-04：XML 预览状态初始化（条件开关走 enabledIds，按启发式默认勾选；foreach/bind 独立状态）
        if (result.getXmlModel() != null) {
            cn.song.mybatisplus.visualizer.xml.XmlPreviewModel model = result.getXmlModel();
            // T-MbgPreviewParityAndOpenPerf P7：初始勾选与渲染同源——走 defaultState()（含 choose 组
            // 互斥归并 / profile 抑制），不再用朴素 defaultEnabled 造成四个互斥分支全勾。
            p.enabledIds.clear();
            p.enabledIds.addAll(model.defaultState().enabledIds());
            p.xmlForEachCounts.clear();
            p.xmlForEachCounts.putAll(model.defaultState().forEachCounts());
            p.xmlForEachValues.clear();
            p.xmlForEachNulls.clear();
            p.xmlErrors = List.of();
            p.xmlDollarSubstitutions = 0;
            p.writeRiskWarning = null; // T-FullTableWriteRisk：风险态随新预览清场，渲染帧内重算
            // T-M25.5：预渲染提取 bind 自动求值结果（参数行初始显示求值后的值，用户可覆盖）
            cn.song.mybatisplus.visualizer.xml.RenderedXmlSql initial = model.renderSql(new XmlPreviewState(
                    new LinkedHashSet<>(p.enabledIds),
                    new LinkedHashMap<>(p.xmlForEachCounts),
                    new LinkedHashSet<>(p.xmlForEachNulls),
                    java.util.Collections.emptyMap()));
            for (Map.Entry<String, String> e : initial.bindValues().entrySet()) {
                String name = e.getKey();
                String value = e.getValue();
                if (p.paramValues.get(name) == null || p.paramValues.get(name).isEmpty()) {
                    p.paramValues.put(name, value);
                }
            }
        }
        // T-Ibatis2Gap 券 A：iBatis 交互态随新预览清场（iterate 供值 + 本轮重渲染告警）；
        // 参数行/条件值输入按行清单播种（基线 SQL 没有 `?` 也要建行，参数识别的正解）。
        if (result.getIbatisParamModel() != null) {
            cn.song.mybatisplus.visualizer.xml.ibatis.IbatisParamModel ibatisModel = result.getIbatisParamModel();
            for (var row : ibatisModel.getPlaceholderRows()) p.paramValues.putIfAbsent(row.name(), "");
            for (var row : ibatisModel.getConditionRows()) {
                if (row.property() != null) {
                    p.paramValues.putIfAbsent(row.property(),
                            row.compareValue() != null ? row.compareValue() : "");
                }
            }
            for (var row : ibatisModel.getDollarRows()) p.paramValues.putIfAbsent(row.name(), "");
            p.ibatisIterateValues.clear();
            p.ibatisRenderWarnings = List.of();
        }
        // P-05：历史召回（在 initialParamValues 之后，用户输入之前）
        SqlPreviewPanelParamPanelKt.recallFromHistory(p);
        // 模型级重生成路径：初始压缩/多行与格式化设置对齐（旧文本路径保持默认多行）
        if (result.getPreviewModel() != null) p.compactMode = !result.getPreviewModel().getFormatSql();
        p.modeButton.setText(SqlPreviewPanelExecutionKt.modeButtonText(p));
        SqlPreviewPanelParamPanelKt.rebuildLeftPanel(p, result);
        SqlPreviewPanelSqlViewKt.refreshCompletionContext(p);
        // T-DbSchemaCompletion：后台预热本文档涉及表的数据源 schema，完成后再刷一次上下文
        //（数据源列进补全候选；不依赖 JOIN 图，落 T-PreviewExecDs 遗留的 P1-5）
        SqlPreviewPanelSqlViewKt.prefetchSchemaForCompletion(p, result);
        SqlPreviewPanelSqlViewKt.renderSql(p);
        updateMeta(p, result);
        // F-1：更新 JOIN 图标签页（仅 SELECT 含 JOIN 时显示）
        updateDiagramTab(p, result);
        // F-45：更新列信息标签页（仅 <pages> 预览时显示）
        updateColumnInfoTab(p, result);
        // T-PagesHql：HQL 转换前的原文标签页（仅转换过的预览显示）
        updateOriginalSqlTab(p, result);
        // O-4：缓存当前 SQL 供下次 Compare
        p.previousSql = p.editor != null ? p.editor.getDocument().getText() : null;
        // M36.5：默认发起原生控制台准备（Ultimate 即刻展示原生控制台；Community 静默回退）
        SqlPreviewPanelExecutionKt.prepareDefaultConsole(p);
    }

    /**
     * F-1：根据当前预览结果更新 JOIN 图标签页。
     *
     * <p>仅当 previewModel.statement 为 {@link SelectStatement} 且含非空 joins 时显示"JOIN 图"标签页；
     * 否则移除标签页（如有）。PlantUML 文本由 {@link JoinDiagramGenerator} 生成，渲染由 {@link DiagramPanel} 后台完成。</p>
     */
    public static void updateDiagramTab(@NotNull SqlPreviewPanel p, PreviewResult result) {
        // F-1 修复：previewModel 仅在「有动态条件」时才构造（无条件联表链为 null），故图判据先看它、
        // 缺失时回落到独立的 diagramStatement 载体——否则无条件的 JOIN 链拿不到「JOIN 图」标签页。
        cn.song.mybatisplus.visualizer.model.SqlStatement statement =
                result.getPreviewModel() != null ? result.getPreviewModel().getStatement() : null;
        if (statement == null) statement = result.getDiagramStatement();
        boolean hasJoins = statement instanceof SelectStatement
                && !((SelectStatement) statement).getJoins().isEmpty();
        if (hasJoins) {
            // 确保内容区已切换为标签页模式
            ensureTabbedContent(p);
            // T-Perf-09：schema 富化（数据源全量遍历）移后台预取——数千表冷缓存时 EDT 直跑冻结秒级；
            // 富化完成回 EDT 再展示。当前 PreviewResult 被替换（新预览）时作废迟到的应用。
            // T-Embed-02：数据源可用时把列类型/注释升级为 DB 真实值（int(11)/DB COMMENT），缺席静默回落
            SelectStatement stmt = (SelectStatement) statement;
            final com.intellij.openapi.project.Project proj = p.project;
            // T-F8：加载态包住「后台富化 + 回 EDT 换页」整段（showJoinDiagram 本体与 locateDbTables
            // 都在 EDT 同步跑，同一 EDT 事件内 startLoading 画不出来，故起止点必须跨事件）。
            // 这里只「进」；「出」的主收口点是 showJoinDiagram 末尾（正常路径两条分支都过它）。
            // T-TS-FixA：主收口点只在 showJoinDiagram **被进入**时生效——建模型抛在调用之前时
            // 它不会执行，故两条分支各自的 catch 内还必须显式摘圈（异常路径的收口点）。
            p.diagramPanel.showLoading();
            if (proj == null) {
                // T-TS-05：buildDiagramModel 移入 try——抛在 showJoinDiagram 调用**之前**时，
                // showJoinDiagram 的 finally 根本没机会执行，转圈会留在宿主层。
                try {
                    showJoinDiagram(p, JoinDiagramGenerator.buildDiagramModel(stmt));
                } catch (Throwable t) {
                    // T-TS-FixA：本 catch 是这条分支的**唯一**收尾方——buildDiagramModel 是
                    // showJoinDiagram 的**实参**，实参求值期抛出时方法根本没进入，其 finally
                    // （唯一收口点）不会执行；此处不摘圈，上面 showLoading() 打开的转圈就永留宿主层，
                    // 直到下一次预览或整图卸载（对照后台富化分支：那边同样在异常时显式摘圈，
                    // 两条分支对同一异常的处理必须对称）。
                    // 线程：updateDiagramTab 由 showResult 在 EDT 上同步调用，本 catch 亦在 EDT，
                    // 直接摘即可——invokeLater 归位只服务于跨线程的后台富化分支。
                    p.diagramPanel.hideLoading();
                    Logger.getInstance(SqlPreviewPanel.class)
                            .warn("[T-F8] join diagram build failed (no project), loading cleared here", t);
                }
                return;
            }
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                // T-TS-05：建模型同样在 try 内——本拍一旦抛，pooled 线程终止、下面的 invokeLater
                // 永不投递，转圈就永远留在宿主层（收尾方只剩 showJoinDiagram，而它不会被调用）。
                DiagramModel base;
                try {
                    base = JoinDiagramGenerator.buildDiagramModel(stmt);
                } catch (Throwable t) {
                    Logger.getInstance(SqlPreviewPanel.class)
                            .warn("[T-F8] join diagram model build failed (background)", t);
                    // 回 EDT 摘转圈：作废判定同下面那拍——转圈属于「当前加载」，不能摘后一次预览的
                    final PreviewResult resultFinal = result;
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (p.current == resultFinal && !(p.project != null && p.project.isDisposed())) {
                            p.diagramPanel.hideLoading();
                        }
                    });
                    return;
                }
                final DiagramModel baseFinal = base;
                DiagramModel enriched;
                try {
                    enriched = cn.song.mybatisplus.visualizer.ui.diagram.DiagramSchemaEnricher.enrich(proj, baseFinal);
                } catch (Throwable t) {
                    Logger.getInstance(SqlPreviewPanel.class)
                            .warn("[T-Perf-09] diagram schema enrich failed, showing un-enriched model", t);
                    enriched = baseFinal;
                }
                // T-DbSchemaCompletion：本次富化是否一点数据源信息都没拿到（结构相等 = 没改动）。
                // 命中就说明模型未加载（预览打开常早于数据源建连）——记下来供数据源就绪后的补刷。
                final boolean contributed = !enriched.equals(baseFinal);
                final DiagramModel enrichedFinal = enriched;
                final PreviewResult resultFinal = result;
                ApplicationManager.getApplication().invokeLater(() -> {
                    // T-F8：作废分支**不得**摘转圈——迟到的作废回调若停加载态，会把后一次预览
                    // 刚打开的转圈一起摘掉（转圈是「当前加载」的状态，不是本次回调的状态）。
                    // 此时加载态的归属方是后一次预览：它要么自己收尾（showJoinDiagram 末尾），
                    // 要么走无 JOIN 分支（unloadJoinDiagram → diagramPanel.clear() 复位）。
                    if (p.current != resultFinal || (p.project != null && p.project.isDisposed())) return;
                    if (!contributed) p.diagramEnrichRetryTarget = resultFinal;
                    // T-TS-05：建图异常不逃逸到平台事件泵——逃逸只会让平台记一条无上下文的错，
                    // 而转圈已由 showJoinDiagram 的 finally 摘下；这里补一条带上下文的 warn 便于定位。
                    try {
                        showJoinDiagram(p, enrichedFinal);
                    } catch (Throwable t) {
                        Logger.getInstance(SqlPreviewPanel.class)
                                .warn("[T-F8] join diagram build failed (post-enrich), loading cleared by finally", t);
                    }
                });
            });
        } else {
            // 无 JOIN：整图卸载（移除 diagram 标签页 + 释放原生图 + 回收虚拟外键登记）
            removeDiagramTab(p);
            unloadJoinDiagram(p);
        }
    }

    /**
     * T-Dgm-04：按设置与 Diagrams 插件可用性渲染 JOIN 图。
     *
     * <p>原生路径：快照登记 → UmlEditorProvider.createEditor → 组件嵌入 {@code diagramTabHost}
     * （缩放/布局/折叠/导出全框架托管）；Diagrams 插件缺席或框架异常（buildTabComponent 返回 null）
     * 自动降级自绘 {@link DiagramPanel}，与 Community 行为一致。</p>
     *
     * <p>T-F8：本方法末尾是加载态的<b>主收口点</b>——两条调用分支（{@link #updateDiagramTab} 的无 project
     * 同步分支与后台富化回 EDT 分支）正常路径都经此，故「摘转圈」写在这里而不是各调用点。</p>
     *
     * <p>T-TS-05：收尾改成 {@code try { … } finally}——原生框架建图与自绘测量都可能抛，原先的
     * 「顺序执行 + 末尾摘转圈」在异常逃逸时直接跳过摘转圈那行。finally 保证「进过加载态就一定出」。</p>
     */
    public static void showJoinDiagram(@NotNull SqlPreviewPanel p, DiagramModel model) {
        try {
            // T-TS-05 测试缝：注入一个会抛的 render 复现建图异常路径（正常为 null）。
            // 为什么需要缝：结构合法的模型在测试沙盒里几乎不抛（同 DiagramPanel.renderGuarded 的
            // 单独成函数理由），异常兜底路径否则只能靠人工改线上代码才验得出来。
            if (p.diagramRenderForTest != null) {
                p.diagramRenderForTest.accept(model);
                return;
            }
            boolean nativeEnabled = PluginSettings.getInstance().getState().getJoinDiagramNative();
            // T-EmbedFkOrder F1：**必须先清旧图、再建新图**——旧图 dispose 会清空 JOIN 虚拟外键注册表
            //（JoinFkRegistry），顺序颠倒会把新图刚登记的 ON 条件整批抹掉：Database 原生图于是只剩节点
            // 没有连线（真机实证：同一面板里"一张图有连线、另一张没有"；含子查询的走 wrapper 路径不读
            // 注册表，故不受影响）。清理集中在此处（建图之前），登记之后不再有人清它。
            clearNativeDiagram(p);
            JComponent native_ = null;
            if (nativeEnabled) {
                // T-Embed-03 降级链：Database 原生图（真实 DbTable + 虚拟外键 JOIN 线）优先，
                // 数据源缺席/表未定位/框架异常回落 A 路径自实现 Provider，再回落自绘渲染器
                native_ = p.project != null
                        ? cn.song.mybatisplus.visualizer.ui.diagram.nativefw.db.NativeDatabaseDiagramSupport
                                .buildTabComponent(p.project, model,
                                        MpSqlVisualizerBundle.message("diagram.tab.title"), p)
                        : null;
                if (native_ == null) {
                    native_ = NativeJoinDiagramSupport.buildTabComponent(
                            p.project, model, MpSqlVisualizerBundle.message("diagram.tab.title"), p);
                }
            }
            p.diagramTabHost.removeAll();
            if (native_ != null) {
                p.currentNativeDiagram = native_;
                p.diagramTabHost.add(native_, BorderLayout.CENTER);
            } else {
                p.diagramTabHost.add(p.diagramPanel, BorderLayout.CENTER);
                p.diagramPanel.showDiagram(model);
            }
            p.diagramTabHost.revalidate();
            p.diagramTabHost.repaint();
        } finally {
            // T-F8：图已换入 → 退出加载态（渲染失败时 showDiagram 内部已落错误页并复位，此处幂等）。
            // T-TS-05：异常路径同样必须走到这里——否则转圈永留宿主层。
            p.diagramPanel.hideLoading();
        }
    }

    /**
     * T-TS-05 异常兜底测试缝：非 null 时 {@link #showJoinDiagram} 的换图动作改走它（注入会抛的 render）。
     *
     * <p>只在测试里赋值；生产恒 null（多一次空判，无语义影响）。</p>
     */
    public static void clearNativeDiagram(@NotNull SqlPreviewPanel p) {
        if (p.currentNativeDiagram != null) {
            JComponent it = p.currentNativeDiagram;
            // 两条原生路径的 clientProperty key 不同，各 dispose 一次（未命中为 no-op）
            NativeJoinDiagramSupport.disposeNativeEditor(it);
            cn.song.mybatisplus.visualizer.ui.diagram.nativefw.db.NativeDatabaseDiagramSupport.disposeNativeEditor(it);
            p.diagramTabHost.remove(it);
        }
        p.currentNativeDiagram = null;
    }

    /** T-EmbedFkOrder F2：整图卸载（无 JOIN/面板清空）——释放原生图并回收虚拟外键登记。 */
    public static void unloadJoinDiagram(@NotNull SqlPreviewPanel p) {
        clearNativeDiagram(p);
        p.diagramPanel.clear();
        cn.song.mybatisplus.visualizer.ui.diagram.nativefw.db.NativeDatabaseDiagramSupport.clearRegisteredFk();
    }

    /** 确保内容区为标签页模式（含 SQL + 可选的 JOIN 图）。 */
    public static void ensureTabbedContent(@NotNull SqlPreviewPanel p) {
        ensureTabbedContent(p, true);
    }

    /** Java 形态：Kotlin 默认参数 {@code addDiagramTab: Boolean = true} → 两重载。 */
    public static void ensureTabbedContent(@NotNull SqlPreviewPanel p, boolean addDiagramTab) {
        JTabbedPane tabPane = p.contentTabPane;
        if (tabPane != null) return; // 已切换
        // 从当前布局中取出 split（SQL 视图）
        Component center = ((BorderLayout) p.getLayout()).getLayoutComponent(BorderLayout.CENTER);
        if (center != null) p.remove(center);
        // 构建标签页
        JTabbedPane pane = new JTabbedPane();
        pane.addTab(MpSqlVisualizerBundle.message("panel.tab.sql"), center);
        if (addDiagramTab) {
            // T-F8：标签页内容是加载面板（内含 diagramTabHost）——转圈盖住整页，
            // 原生/自绘两条路径共用同一个加载面
            pane.addTab(MpSqlVisualizerBundle.message("diagram.tab.title"), p.diagramLoadingHost);
        }
        // F-42 修复：渲染完成时组件可能处于 hidden（标签页未被选中），swapContent/revalidate
        // 对 hidden 组件无效——切到"JOIN 图"标签页时强制刷新，使图像真正显示
        if (addDiagramTab) {
            pane.addChangeListener(e -> {
                if (pane.getSelectedIndex() == 1 && p.currentNativeDiagram == null) {
                    p.diagramPanel.refreshAfterVisible();
                }
            });
        }
        p.add(pane, BorderLayout.CENTER);
        p.contentTabPane = pane;
        p.revalidate();
        p.repaint();
    }

    /** 移除 JOIN 图标签页（恢复纯 SQL 视图）。 */
    public static void removeDiagramTab(@NotNull SqlPreviewPanel p) {
        JTabbedPane tabPane = p.contentTabPane;
        if (tabPane == null) return;
        Component sqlContent = tabPane.getComponentAt(0);
        p.remove(tabPane);
        p.add(sqlContent, BorderLayout.CENTER);
        p.contentTabPane = null;
        p.revalidate();
        p.repaint();
    }

    // ------------------------------------------------------------------
    // F-45：maintainPage 列信息标签页
    // ------------------------------------------------------------------

    /**
     * F-45：根据当前预览结果更新列信息标签页。
     * 仅当 result.pagesColumns 非 null 时显示"列信息"标签页；否则移除标签页（如有）。
     */
    public static void updateColumnInfoTab(@NotNull SqlPreviewPanel p, PreviewResult result) {
        if (result.getPagesColumns() != null) {
            ensureTabbedContent(p, false);
            JTabbedPane tabPane = p.contentTabPane;
            if (tabPane == null) return;
            // 已添加则不重复添加
            if (!hasTabTitle(p, tabPane, SqlPreviewPanel.COLUMN_INFO_TAB_TITLE)) {
                JComponent panel = buildColumnInfoPanel(p, result.getPagesColumns());
                tabPane.addTab(SqlPreviewPanel.COLUMN_INFO_TAB_TITLE, panel);
            }
        } else {
            removeColumnInfoTab(p);
        }
    }

    /** 构建列信息面板（列标识/标题/类型/可见性 表格）。 */
    @NotNull
    public static JComponent buildColumnInfoPanel(@NotNull SqlPreviewPanel p, List<PagesColumn> columns) {
        String[] header = {
                MpSqlVisualizerBundle.message("pages.columns.id"),
                MpSqlVisualizerBundle.message("pages.columns.title"),
                MpSqlVisualizerBundle.message("pages.columns.dataType"),
                MpSqlVisualizerBundle.message("pages.columns.visible"),
        };
        Object[][] data = new Object[columns.size()][];
        for (int i = 0; i < columns.size(); i++) {
            PagesColumn it = columns.get(i);
            data[i] = new Object[]{it.id(), it.title(), it.dataType(), it.visible() ? "✅" : "❌"};
        }
        JBTable table = new JBTable(new DefaultTableModel(data, header) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        });
        table.setAutoResizeMode(JBTable.AUTO_RESIZE_ALL_COLUMNS);
        table.getTableHeader().setReorderingAllowed(false);
        // O-85：列信息表恢复 Ctrl+A 全选（IDEA 全局 Ctrl+A 被「选中文本」语义抢占、
        // JBTable 默认 selectAll 绑定在此场景不生效——显式绑 InputMap/ActionMap）。
        KeyStroke selectAllKey = KeyStroke.getKeyStroke("control pressed A");
        InputMap inputMap = new InputMap();
        inputMap.put(selectAllKey, "mpsv.selectAll");
        table.setInputMap(JComponent.WHEN_FOCUSED, inputMap);
        table.getActionMap().put("mpsv.selectAll", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                table.selectAll();
            }
        });
        return new JBScrollPane(table);
    }

    /** 移除列信息标签页。 */
    public static void removeColumnInfoTab(@NotNull SqlPreviewPanel p) {
        JTabbedPane tabPane = p.contentTabPane;
        if (tabPane == null) return;
        // 从末尾开始找列信息标签页（可能在 JOIN 图之后）
        for (int i = tabPane.getTabCount() - 1; i >= 0; i--) {
            if (SqlPreviewPanel.COLUMN_INFO_TAB_TITLE.equals(tabPane.getTitleAt(i))) {
                tabPane.removeTabAt(i);
                break;
            }
        }
        // 只剩 SQL 标签页时恢复纯 SQL 视图
        if (tabPane.getTabCount() == 1) {
            Component sqlContent = tabPane.getComponentAt(0);
            p.remove(tabPane);
            p.add(sqlContent, BorderLayout.CENTER);
            p.contentTabPane = null;
            p.revalidate();
            p.repaint();
        }
    }

    /** 检查标签页是否已存在指定标题。 */
    public static boolean hasTabTitle(@NotNull SqlPreviewPanel p, JTabbedPane tabPane, String title) {
        for (int i = 0; i < tabPane.getTabCount(); i++) {
            if (title.equals(tabPane.getTitleAt(i))) return true;
        }
        return false;
    }

    /**
     * T-PagesHql：根据当前预览结果更新「原文」标签页。
     *
     * <p>仅当 {@code PreviewResult.originalSql} 非空（HQL/JPQL 被转换过）时显示；连续预览不同语句时
     * 替换内容，非 HQL 预览则移除页签并恢复纯 SQL 视图。原文只读、等宽字体、不参与编辑/执行。</p>
     */
    public static void updateOriginalSqlTab(@NotNull SqlPreviewPanel p, PreviewResult result) {
        String original = result.getOriginalSql();
        if (original == null || original.isBlank()) {
            removeOriginalSqlTab(p);
            return;
        }
        ensureTabbedContent(p, false);
        JTabbedPane tabPane = p.contentTabPane;
        if (tabPane == null) return;
        JComponent panel = buildOriginalSqlPanel(original);
        Integer existing = null;
        for (int i = 0; i < tabPane.getTabCount(); i++) {
            if (SqlPreviewPanel.ORIGINAL_SQL_TAB_TITLE.equals(tabPane.getTitleAt(i))) {
                existing = i;
                break;
            }
        }
        if (existing == null) {
            tabPane.addTab(SqlPreviewPanel.ORIGINAL_SQL_TAB_TITLE, panel);
        } else {
            tabPane.setComponentAt(existing, panel);
        }
    }

    /** 构建原文只读面板（等宽字体 + 不折行，便于与转换后 SQL 逐行对照）。 */
    public static JComponent buildOriginalSqlPanel(String text) {
        javax.swing.JTextArea area = new javax.swing.JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(false);
        area.setFont(com.intellij.openapi.editor.colors.EditorColorsManager.getInstance()
                .getGlobalScheme().getFont(com.intellij.openapi.editor.colors.EditorFontType.PLAIN));
        area.setBorder(com.intellij.util.ui.JBUI.Borders.empty(6));
        area.setCaretPosition(0);
        return new JBScrollPane(area);
    }

    /** 移除原文标签页（只剩 SQL 时恢复纯 SQL 视图）。 */
    public static void removeOriginalSqlTab(@NotNull SqlPreviewPanel p) {
        JTabbedPane tabPane = p.contentTabPane;
        if (tabPane == null) return;
        for (int i = tabPane.getTabCount() - 1; i >= 0; i--) {
            if (SqlPreviewPanel.ORIGINAL_SQL_TAB_TITLE.equals(tabPane.getTitleAt(i))) {
                tabPane.removeTabAt(i);
                break;
            }
        }
        if (tabPane.getTabCount() == 1) {
            Component sqlContent = tabPane.getComponentAt(0);
            p.remove(tabPane);
            p.add(sqlContent, BorderLayout.CENTER);
            p.contentTabPane = null;
            p.revalidate();
            p.repaint();
        }
    }

    /**
     * 刷新补全上下文（表名/列名，可能随新预览变化）——M16.2 双载体：Editor userData 优先 + PSI 兜底。
     * M34 回归修复：原生 SQL 高亮迁移后 Editor/PSI 对象在预览切换间复用（文档不变），
     * 三级回退的 Document→Context 映射需随上下文刷新同步更新，否则落入旧预览的过期表/列。
     */
    /** 合并基线告警与本轮告警，逐条去重、跳过空白，空则返回 null（同 master mergePreviewWarnings）。 */
    @Nullable
    public static String mergePreviewWarnings(@Nullable String initial, @NotNull List<String> current) {
        List<String> parts = new ArrayList<>();
        if (initial != null && !initial.isBlank()) parts.add(initial);
        for (String c : current) if (c != null && !c.isBlank() && !parts.contains(c)) parts.add(c);
        return parts.isEmpty() ? null : String.join("；", parts);
    }

    public static void updateMeta(@NotNull SqlPreviewPanel p, PreviewResult result) {
        List<String> metaParts = new ArrayList<>();
        if (result.getWrapperType() != null) {
            metaParts.add(MpSqlVisualizerBundle.message("panel.meta.type") + ": " + result.getWrapperType().name());
        }
        if (result.getTableName() != null) {
            metaParts.add(MpSqlVisualizerBundle.message("panel.meta.table") + ": " + result.getTableName());
        }
        // T-PagesHql：源语言非 SQL 时明示「已转换」（用户投诉的一半是「不知道插件做了什么」）
        if (result.getSourceLanguage() != cn.song.mybatisplus.visualizer.model.SourceLanguage.SQL) {
            metaParts.add(MpSqlVisualizerBundle.message("panel.meta.sourceLanguage", result.getSourceLanguage().name()));
        }
        // D328 D3（master 同段）：注解链的 MP 占位片段来源。`XML select: annotation` 两路逐字相同，
        // 排障看不出片段有没有进来；失败原因仍走横幅，本行只说「有没有注入」。
        if (result.getEwFragmentSource() != null) {
            metaParts.add(result.getEwFragmentSource());
        }
        // T-RawWrapperEntity P1：实体回推来历——裸 wrapper 的表名来自消费方法形参的泛型，
        // 不是用户写的；meta 行把这件事摆明，用户不必怀疑插件在猜。
        if (result.getEntityOrigin() != null) {
            metaParts.add(entityOriginText(result.getEntityOrigin()));
        }
        // T-M24-04：XML 语句元信息（类型 + parameterType）
        if (result.getXmlModel() != null) {
            cn.song.mybatisplus.visualizer.xml.XmlPreviewModel xml = result.getXmlModel();
            // A5 后续（master 同文）：databaseId 变体被选中时 meta 行回显 ` [mysql]`，
            // 旧回退路径（variantDatabaseId == null）逐字节保持改动前文本。
            String variant = xml.getVariantDatabaseId() == null ? "" : " [" + xml.getVariantDatabaseId() + "]";
            metaParts.add("XML " + xml.getKind().name().toLowerCase() + ": " + xml.getStatementId() + variant);
            if (xml.getParameterType() != null) metaParts.add("parameterType: " + xml.getParameterType());
        }
        String meta = String.join("   ", metaParts);
        // UI-001：告警唯一事实源分档——iBatis rerender 链以本轮重渲染结果为唯一事实源（供值后
        // 基线告警消失）；其余链维持「基线告警 + 本轮 xmlErrors」合并。
        boolean rerender = result.getRerender() != null;
        p.currentWarningIsNote = rerender
                ? p.ibatisRenderWarningIsNote : result.isInformationalWarning();
        p.currentWarning = rerender
                ? mergePreviewWarnings(null, p.ibatisRenderWarnings)
                : mergePreviewWarnings(result.getWarning(),
                        result.getXmlModel() != null ? p.xmlErrors : List.of());
        // T-PreviewActionRow D-5：缺失片段补齐入口随本轮载荷刷新（无缺失 / 无注入方即隐藏，不占高度）
        p.refreshMissingFragmentHint(result.getMissingFragmentIds());
        String warningLine = p.currentWarning == null ? "" : "   " + (p.currentWarningIsNote ? "ℹ " : "⚠ ") + p.currentWarning;
        // T-SourceJumpFunnel P2-2：调用栈快照并入 meta 提示行（截断展示；T-StackHoverUi 起
        // 完整链归悬停弹层）。
        // 文案组装抽为纯函数 buildStackDigestInlineLine（SqlPreviewPanelTextKt）——§3.3 验收项
        // 单测直断截断长度/截断标记，无需真机目视。
        String stackInline = SqlPreviewPanelTextKt.buildStackDigestInlineLine(result.getStackDigest());
        // T-SqlPerf：性能建议文案单独一行（HTML 换行）。
        // T-PreviewTopOverlap F3：原文分段缓存，label 文本按宽度预算重拼（applyMetaTruncation）
        // T-SourceJumpFunnel P5 修复：调用栈摘要并入**可见行**——验收项前半句「meta 行显示调用栈」
        // 在可见行上成立。该行受 F3 宽度预算约束，故按**主体 / 摘要**两段缓存（见 metaLineHead /
        // metaLineDigest）：预算不足时先截摘要、主体仅在自身超预算时才中段省略（复核 20260920 修正
        // ——把摘要直接拼进单段文本会让 F3 的中段省略在窄窗下连主体一起挤掉，只剩「…」+ 栈底帧，
        // 优先级倒挂）。
        // T-StackHoverUi：完整调用链不再进 tooltip（旧实现把截断摘要+全文重复拼进 tooltip，
        // 超长单行折成文本墙）——改由 stackHover 悬停弹层承接（调试器 Frames 风格）。
        // T-PreviewInfoLayout D-2：meta 行<b>不再拼警告正文</b>——同一句 warning 已在黄色横幅里（含 tooltip、
        // 点击看全文、「复制错误信息」），meta 再贴一份只会跟表名/判型依据抢那点可见宽度，还会被截成半句。
        // 悬停仍要看得到完整原因：warningLine 单独补进 tooltip（见下 metaTooltipBase）。
        p.metaLineHead = meta;
        p.metaLineDigest = stackInline;
        p.metaLineText = p.metaLineHead + p.metaLineDigest;
        p.metaPerfSegments = buildPerfSegments(p, result);
        List<String> segTexts = new ArrayList<>();
        for (SqlPreviewPanel.MetaPerfSegment seg : p.metaPerfSegments) segTexts.add(seg.text());
        p.metaTooltipBase = meta + warningLine + String.join("；", segTexts);
        p.metaLabel.setToolTipText(p.metaTooltipBase);
        // T-StackBizFrame S3：线程名随快照一起喂弹层（标题展示；null 时标题退回纯「调用栈」）
        p.stackHover.updateDigest(result.getStackDigest(), result.getThreadName());
        p.metaLabel.setForeground(p.currentWarning != null
                // T-DarkTheme：IDE 标准错误前景命名色（亮暗主题自适应；暗色下非亮红不刺眼）
                ? JBColor.namedColor("ErrorForeground", JBColor.RED)
                : JBUI.CurrentTheme.Label.foreground());
        // T-M25.3：错误复制按钮的刷新移到函数**末尾**（D321 起横幅本身也是分档来源，
        // 先刷按钮就会用上一帧的横幅状态定档——见函数末尾 applyCopyButtonState）。
        // T-PreviewUx-Pack #2：渲染警示横幅（三要素：哪段没还原=渲染产物，为什么=warning 原文，
        // 能做什么=指引）；警示存在即显示，恢复即清除（降级链横幅 DEGRADED 不受本清除影响）
        if (p.currentWarning != null) {
            String bannerText = p.currentWarningIsNote
                    ? MpSqlVisualizerBundle.message("panel.banner.renderNote", p.currentWarning)
                    : MpSqlVisualizerBundle.message("panel.banner.renderFailed", p.currentWarning);
            p.degradationBanner.show(
                    DegradationBanner.Kind.RENDER_WARNING,
                    bannerText,
                    // T-StandaloneHintAndWarning：横幅是单行 JLabel，超宽必被裁——tooltip 给完整文案，
                    // 与「点击横幅看全文」两条路都通（组件早就支持第三参，此前调用点漏传）。
                    bannerText);
            // T-StandaloneHintAndWarning：横幅正文可点 → 完整提示对话框（可选中/复制/滚动）。
            // 回调只在有警示时挂，清除时摘掉（避免空点）。
            p.degradationBanner.onDetailsRequested = () -> WarningDetailDialog.showWarningDetails(p);
        } else {
            p.degradationBanner.onDetailsRequested = null;
            p.degradationBanner.clear(DegradationBanner.Kind.RENDER_WARNING);
        }
        // T-FullTableWriteRisk：无 WHERE 的 DELETE/UPDATE（XML 链产物随勾选实时变化）。
        // 优先级高于渲染警示——用独立横幅类别与不带「未完整还原」前缀的文案。
        if (result.getXmlModel() != null && p.writeRiskWarning != null) {
            p.degradationBanner.show(
                    DegradationBanner.Kind.WRITE_RISK,
                    MpSqlVisualizerBundle.message(p.writeRiskWarning.getBundleKey()));
        } else {
            p.degradationBanner.clear(DegradationBanner.Kind.WRITE_RISK);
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
        int dollarBannerCount = result.getXmlModel() != null ? p.xmlDollarSubstitutions : result.getDollarRawCount();
        if (p.currentWarning == null && dollarBannerCount > 0 && !SqlPreviewPanel.dollarMarkDismissedSession) {
            p.degradationBanner.show(
                    DegradationBanner.Kind.DOLLAR_INJECT,
                    MpSqlVisualizerBundle.message("panel.banner.dollarInject",
                            SqlPreviewPanel.DOLLAR_TOKEN, dollarBannerCount));
        } else {
            p.degradationBanner.clear(DegradationBanner.Kind.DOLLAR_INJECT);
        }
        // T-M25.3 / D309 / D320 / D321：错误复制按钮随「屏幕上此刻的信息」可见——横幅同步完成后
        // 才能定档，故这一处必须留在本函数**末尾**（全部横幅 show/clear 之后）。
        // D309：可见面含性能建议（此前性能建议只有渲染没有出口）。
        // D320：可见性之外**文案也随内容走**（错误→「复制错误信息」/ 只有诊断→「复制诊断信息」）。
        // D321：只有横幅、没有警示槽时同样归错误档。
        // 三者同出单一入口 applyCopyButtonState（→ copyMessageKind），文案、显隐、复制内容不各说各话。
        applyCopyButtonState(p);
        // F3：复制错误按钮显隐改变工具栏理想宽，预算随显隐重算（lastMetaBudget 复位后应用）
        p.lastMetaBudget = -1;
        applyMetaTruncation(p);
    }

    /**
     * T-PreviewTopOverlap F3：元信息宽度预算截断。
     *
     * <p>预算 = topRow 宽 − 工具栏理想宽 − topRow 边距 − metaLabel 左右边距；未布局（width&lt;=0）跳过，
     * 等组件首显/拉伸时由 ComponentListener 触发。超预算时 meta 行中段省略（复用 T-M26.3 ellipsize），
     * perf 行丢尾段加省略号（HTML 标签外截断）；tooltip 恒全文。宽度未变短路防重算抖动。</p>
     */
    public static void applyMetaTruncation(@NotNull SqlPreviewPanel p) {
        // T-PreviewInfoLayout D-3：性能建议有自己的整行，先刷新它（与 meta 预算互不牵连）
        applyPerfRow(p);
        if (p.metaLineText.isEmpty()) return;
        int width = p.topRow.getWidth();
        if (width <= 0) {
            // 未布局（showResult 先于首帧布局 / headless 测试）：先展示全文，布局后由 ComponentListener 按预算重截
            p.metaLabel.setText(fullDisplayText(p));
            return;
        }
        Insets insets = p.topRow.getInsets();
        int budget = width - p.toolbarPanel.getPreferredSize().width - (insets.left + insets.right) - 16;
        budget = Math.max(budget, SqlPreviewPanel.MIN_META_BUDGET_PX);
        if (budget == p.lastMetaBudget) return;
        p.lastMetaBudget = budget;
        FontMetrics metrics = p.metaLabel.getFontMetrics(p.metaLabel.getFont());
        ToIntFunction<String> widthOf = s -> metrics.stringWidth(s);
        p.metaLabel.setText(SqlPreviewPanelTextKt.metaLineWithinBudget(
                p.metaLineText, p.metaLineHead, p.metaLineDigest, widthOf, budget));
    }

    /**
     * T-PreviewInfoLayout D-3：刷新性能建议整行。
     *
     * <p>宿主是 {@code northHost} 里 topRow 正下方的独立行，宽度＝面板宽（不再减去工具栏），所以同样的建议
     * 不会再被截成「…集，建议添加 LIMIT」。预算按行自身宽度算，放不下时沿用 {@link #perfLineHtml} 的
     * 「丢尾段 + …」策略；tooltip 恒全文。</p>
     */
    public static void applyPerfRow(@NotNull SqlPreviewPanel p) {
        if (p.metaPerfSegments.isEmpty()) {
            p.perfLabel.setVisible(false);
            p.perfLabel.setText("");
            p.perfLabel.setToolTipText(null);
            return;
        }
        List<String> texts = new ArrayList<>();
        for (SqlPreviewPanel.MetaPerfSegment seg : p.metaPerfSegments) texts.add(seg.text());
        p.perfLabel.setVisible(true);
        p.perfLabel.setToolTipText(String.join("；", texts));
        int rowWidth = p.perfRow.getWidth();
        if (rowWidth <= 0) {
            // 未布局：先给全文（含原着色），布局后由 perfRow 的 ComponentListener 按预算重截
            StringBuilder markup = new StringBuilder();
            for (int i = 0; i < p.metaPerfSegments.size(); i++) {
                SqlPreviewPanel.MetaPerfSegment it = p.metaPerfSegments.get(i);
                if (i > 0) markup.append("；");
                markup.append("<font color=\"").append(it.color()).append("\">").append(it.text()).append("</font>");
            }
            p.perfLabel.setText("<html>" + markup + "</html>");
            return;
        }
        Insets rowInsets = p.perfRow.getInsets();
        Insets labelInsets = p.perfLabel.getInsets();
        int insets = rowInsets.left + rowInsets.right + labelInsets.left + labelInsets.right;
        int budget = Math.max(rowWidth - insets, SqlPreviewPanel.MIN_META_BUDGET_PX);
        p.perfLabel.setText("<html>"
                + perfLineHtml(p, budget, p.perfLabel.getFontMetrics(p.perfLabel.getFont())) + "</html>");
    }

    /** F3：全文展示文本（未布局/预算充裕时）——meta 行单行；性能建议走 {@link #applyPerfRow}。 */
    @NotNull
    public static String fullDisplayText(@NotNull SqlPreviewPanel p) {
        return p.metaLineText;
    }

    /** F3：perf 行预算内重拼——逐段（含「；」分隔宽）按像素累计，放得下保留原着色；放不下丢尾段并加省略号。 */
    @NotNull
    public static String perfLineHtml(@NotNull SqlPreviewPanel p, int budget, FontMetrics metrics) {
        List<SqlPreviewPanel.MetaPerfSegment> segments = p.metaPerfSegments;
        if (segments.isEmpty()) return "";
        String indent = "   ";
        int used = metrics.stringWidth(indent);
        StringBuilder rendered = new StringBuilder(indent);
        int kept = 0;
        for (int index = 0; index < segments.size(); index++) {
            SqlPreviewPanel.MetaPerfSegment segment = segments.get(index);
            String piece = (index > 0 ? "；" : "") + segment.text();
            int pieceWidth = metrics.stringWidth(piece);
            if (kept > 0 && used + pieceWidth > budget) continue;
            if (kept == 0 && used + pieceWidth > budget) {
                // 首段放不下：首段文本尾部省略至预算，后续段全弃（HTML 标签外截断，tooltip 恒全文）
                String text = SqlPreviewPanelParamPanelKt.ellipsize(
                        p, segment.text(), metrics, Math.max(budget - used, SqlPreviewPanel.MIN_META_BUDGET_PX / 2));
                rendered.append("<font color=\"").append(segment.color()).append("\">").append(text).append("</font>");
                return rendered.toString();
            }
            if (index > 0) rendered.append("；");
            rendered.append("<font color=\"").append(segment.color()).append("\">")
                    .append(segment.text()).append("</font>");
            used += pieceWidth;
            kept++;
        }
        if (kept < segments.size()) {
            rendered.append("<font color=\"").append(segments.get(kept - 1).color()).append("\">…</font>");
        }
        return rendered.toString();
    }

    /**
     * F2/T-SqlPerf：构建性能建议分段（可见文本 + 颜色）。ERROR/WARN 红前缀 ⚠，INFO 蓝前缀 ℹ。
     */
    @NotNull
    public static List<SqlPreviewPanel.MetaPerfSegment> buildPerfSegments(
            @NotNull SqlPreviewPanel p, PreviewResult result) {
        List<PerfWarning> warnings = result.getPerfWarnings();
        if (warnings == null) return List.of();
        if (warnings.isEmpty()) return List.of();
        List<SqlPreviewPanel.MetaPerfSegment> out = new ArrayList<>();
        for (PerfWarning warning : warnings) {
            boolean isError = warning.getSeverity() == PerfSeverity.ERROR || warning.getSeverity() == PerfSeverity.WARN;
            String prefix = isError ? "⚠ " : "ℹ ";
            out.add(new SqlPreviewPanel.MetaPerfSegment(
                    prefix + localizeWarning(p, warning),
                    // T-UN-13（T-UiNative）：HTML 段色写死 hex → namedColor 取主题色再注入（亮值不变，
                    // HTML 结构与截断逻辑不动）
                    MpvsUiColors.htmlHex(isError ? MpvsUiColors.PERF_ERROR_TEXT : MpvsUiColors.PERF_INFO_TEXT)));
        }
        return out;
    }

    /** F-2：本地化单条性能警告（取 i18n 文案 + 参数替换）。 */
    @NotNull
    public static String localizeWarning(@NotNull SqlPreviewPanel p, PerfWarning warning) {
        Object[] args = warning.getMessageArgs().toArray();
        return args.length > 0
                ? MpSqlVisualizerBundle.message(warning.getMessageKey(), args)
                : MpSqlVisualizerBundle.message(warning.getMessageKey());
    }

    /**
     * T-M25.3：一键复制完整错误信息（用户实测：弹窗顶部 ⚠ 警示文本难以选中复制；
     * 复制内容为完整 warning——解析/渲染错误合并文本，非显示截断）。
     *
     * <p>D309：性能建议纳入同一出口。此前 perf 行（{@code metaPerfSegments} → perfLabel）**只有渲染没有
     * 复制路径**，用户想拿走屏幕上的那条建议只能手选 HTML 渲染的 label。现在复制文本直接取
     * {@code metaPerfSegments}（＝与 perf 行同源的「⚠/ℹ 前缀 + {@link #localizeWarning}」，不经宽度
     * 预算截断）；与可见性判据 {@link #hasCopyableMessage} 同源，避免「按钮出现但复制空」。</p>
     *
     * <p>D320 修订（2026-12-07，用户原话「应该根据内容动态显示的，例如有错误信息和诊断信息，
     * 那就是错误信息优先」）：复制内容按 {@link #copyMessageKind} 分档，与按钮文案/可见性同一判据——
     * 有警示槽内容时**只**复制警示（错误优先，不掺诊断）；只有诊断建议时复制诊断原文。
     * 旧实现在两者并存时把警示与 perf 段一起拼进剪贴板，与「文案写着错误信息」不符。</p>
     */
    public static boolean copyError(@NotNull SqlPreviewPanel p) {
        CopyMessageKind kind = copyMessageKind(p);
        String text = null;
        switch (kind) {
            // D321：错误档按「警示槽 > 横幅」取**唯一**来源（文案与内容同源，不拼接）。
            // errorCopySource 在 ERROR 档下必然非 null（分档判据即「两个来源任一在场」），
            // 兜底 null 只为不把空串写进剪贴板。
            case ERROR -> {
                String source = errorCopySource(p);
                if (source == null) return false;
                text = source;
            }
            case DIAGNOSTICS -> {
                StringBuilder joined = new StringBuilder();
                for (SqlPreviewPanel.MetaPerfSegment seg : p.metaPerfSegments) {
                    if (joined.length() > 0) joined.append('\n');
                    joined.append(seg.text());
                }
                text = joined.toString();
            }
            case NONE -> {
                return false;
            }
        }
        if (text == null) return false;
        UiTextClipboard.copy(text);
        return true;
    }

    /** D320：单一分档（可见性 / 文案 / 复制内容三者唯一事实源）。 */
    public enum CopyMessageKind {
        NONE,
        ERROR,
        DIAGNOSTICS,
    }

    /** D309/D320：可复制面判据——渲染/解析警示、错误档横幅或性能建议任一在场。 */
    public static boolean hasCopyableMessage(@NotNull SqlPreviewPanel p) {
        return copyMessageKind(p) != CopyMessageKind.NONE;
    }

    /** D320：单一分档判据（可见性 / 文案 / 复制内容共用）。 */
    @NotNull
    public static CopyMessageKind copyMessageKind(@NotNull SqlPreviewPanel p) {
        if (p.currentWarning != null) return CopyMessageKind.ERROR;
        // D321：屏幕上只有横幅（警示槽为空）时也算错误档——降级/写风险/渲染警示横幅本身就是
        // 「产物有问题」的呈现，此时按钮若无来源就整条隐藏。DOLLAR_INJECT 不算，见 errorTierBanner。
        if (errorTierBanner(p) != null) return CopyMessageKind.ERROR;
        if (!p.metaPerfSegments.isEmpty()) return CopyMessageKind.DIAGNOSTICS;
        return CopyMessageKind.NONE;
    }

    /** D320：分档 → 按钮文案。文案只随类别变，不随条数/严重度变。 */
    @NotNull
    public static String copyButtonLabel(@NotNull CopyMessageKind kind) {
        return switch (kind) {
            case DIAGNOSTICS -> MpSqlVisualizerBundle.message("panel.copyDiagnostics");
            case ERROR, NONE -> MpSqlVisualizerBundle.message("panel.copyError");
        };
    }

    /**
     * D320：按钮「文案 + 可见性」的唯一刷新入口——两者出自同一个 {@link #copyMessageKind}，结构上排除
     * 「文案写错误信息、点的却是诊断」或「按钮现、复制空」这类不同源漂移。
     *
     * <p>每个改动了警示槽或 perf 段的路径都必须走这里（{@code updateMeta}、{@code showEmptyClipboardHint}）；
     * {@code clear} 是唯一例外（此刻两槽不同步，直写 false 才是终态正确写法）。</p>
     */
    public static void applyCopyButtonState(@NotNull SqlPreviewPanel p) {
        JButton button = p.errorCopyButton;
        if (button == null) return;
        CopyMessageKind kind = copyMessageKind(p);
        button.setVisible(kind != CopyMessageKind.NONE);
        button.setText(copyButtonLabel(kind));
    }

    /**
     * D321：错误档的**唯一**复制来源——警示槽优先，其次才是面板内嵌横幅里属于错误类的那一条。
     *
     * <p>顺序即「屏幕上哪条更权威」：警示槽是同一轮 {@code updateMeta} 里驱动横幅的源文本
     * （横幅只是它在单行里被套了前缀/计数的呈现），所以警示槽在场时复制原文，不复制横幅的呈现文案。</p>
     */
    @Nullable
    static String errorCopySource(@NotNull SqlPreviewPanel p) {
        if (p.currentWarning != null) return p.currentWarning;
        java.util.Map.Entry<DegradationBanner.Kind, String> banner = errorTierBanner(p);
        return banner != null ? banner.getValue() : null;
    }

    /**
     * D321：横幅里**算「错误信息」**的那一条（null = 没有，或只有不属于错误档的提示）。
     *
     * <p>计入 DEGRADED / WRITE_RISK / RENDER_WARNING：三者都在讲「产物本身有问题」；
     * **不计入** DOLLAR_INJECT：`${}` 直替是措辞中性的可关闭信息提示，套「复制错误信息」等于
     * 把中性提示说成本插件出错。用白名单而非「排除 DOLLAR_INJECT」：将来新增类别时默认**不**
     * 冒充错误信息，误报比漏报贵。</p>
     */
    @Nullable
    static java.util.Map.Entry<DegradationBanner.Kind, String> errorTierBanner(@NotNull SqlPreviewPanel p) {
        java.util.AbstractMap.SimpleEntry<DegradationBanner.Kind, String> problem =
                p.degradationBanner.visibleProblem();
        if (problem == null) return null;
        return switch (problem.getKey()) {
            case DEGRADED, WRITE_RISK, RENDER_WARNING -> problem;
            case DOLLAR_INJECT -> null;
        };
    }

    // ==================================================================
    // T-SyncK2JMaster179 生产补漏：master SqlPreviewPanelResultView.kt 的 T-PreviewStmtTypeScope internal 函数。
    // ==================================================================

    /**
     * T-RawWrapperEntity P1：实体回推来历的可见行片段——「实体来源: 方法形参 `QueryWrapper<XxEntity>`
     * （search 第 12 行）」。
     *
     * <p>行号取不到时退到不带行号的文案（不显示「第 0 行」这种噪声），与 {@link #stmtTypeSourceText} 同口径。</p>
     */
    @NotNull
    public static String entityOriginText(
            @NotNull cn.song.mybatisplus.visualizer.model.WrapperEntityOrigin origin) {
        if (origin.getLine() > 0) {
            return MpSqlVisualizerBundle.message("panel.meta.entityFromParam",
                    origin.getParamTypeText(), origin.getMethodName(), origin.getLine());
        }
        return MpSqlVisualizerBundle.message("panel.meta.entityFromParamNoLine",
                origin.getParamTypeText(), origin.getMethodName());
    }

    /** 判型依据的可读文案（行号取不到时不显示「第 0 行」噪声）。 */
    @NotNull
    public static String stmtTypeSourceText(@NotNull WrapperConsumption evidence) {
        if (evidence.line() > 0) {
            return MpSqlVisualizerBundle.message("panel.meta.stmtTypeSource", evidence.methodName(), evidence.line());
        }
        return MpSqlVisualizerBundle.message("panel.meta.stmtTypeSourceNoLine", evidence.methodName());
    }

    /** 判型档位 → 产物语句形态标签（SQL 关键字，双语不译）。 */
    @NotNull
    public static String stmtTypeKindLabel(@NotNull ConsumptionKind kind) {
        return switch (kind) {
            case DELETE -> "DELETE";
            case COUNT -> "SELECT COUNT(*)";
            case EXISTS -> "SELECT EXISTS";
            case UPDATE_ENTITY -> "UPDATE";
            case PAGE -> "LIMIT";
        };
    }

    /** 判型依据的悬停段：列出该 wrapper 上识别到的全部消费调用（> 1 才产出）。 */
    @NotNull
    public static String stmtTypeCandidatesSection(@NotNull PreviewResult result) {
        List<WrapperConsumption> others = result.getOtherConsumptions();
        if (others == null || others.isEmpty()) return "";
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < others.size(); i++) {
            if (i > 0) lines.append('\n');
            WrapperConsumption c = others.get(i);
            String where = c.line() > 0 ? c.fileName() + ":" + c.line() : c.fileName();
            lines.append("  ").append(where).append("  ").append(c.methodName())
                    .append("() → ").append(stmtTypeKindLabel(c.kind()));
        }
        return "\n\n" + MpSqlVisualizerBundle.message("panel.meta.stmtTypeCandidates", lines.toString());
    }
}
