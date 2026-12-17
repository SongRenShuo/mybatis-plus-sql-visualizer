// T-SyncK2JMaster309 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/actions/SelectedTableSqlTemplateActions.kt 移植
// T-SyncK2JMaster104 波B 增量：T-SqlTemplateCaret（选区优先、光标处标识符退化）+ T-SqlTemplateUx P2（失败反馈富化）
// T-SyncK2JMaster136 C波 差距5：按捕获方言渲染（renderSelectedTableTemplate）+ 方言闸请求（Intent.TEMPLATE）
//  + 单表标识符校验（master 686f582f validatedTableIdentifier）
package cn.song.mybatisplus.visualizer.actions;

import cn.song.mybatisplus.visualizer.execute.ExecutionDialectGate;
import cn.song.mybatisplus.visualizer.execute.SqlExecutor;
import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.DialectRegistry;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * {@code ${table}} 快捷模板三动作（T-PreviewUx-Pack #3，吸收 DBX sqlShortcutActions 口径）：
 * mapper 编辑器 / SQL 预览编辑器内<b>经整串校验的表名</b>一键套模板送原生 Database 控制台执行——
 * EXPLAIN 执行计划 / COUNT 行数 / 抽样 10 行。三动作共享一个 action group 注册 EditorPopupMenu
 * （plugin.xml），与「生成 CRUD SQL」右键入口并存不合并菜单（目标互补：CRUD 生成 vs 诊断三动作）。
 *
 * <p>T-SqlTemplateCaret：目标文本<b>不再要求先划选区</b>——有非空选区时优先取选区，
 * 无选区（或选区为空白）时退化为<b>光标处的标识符</b>（identifierAtCaret）；
 * 两路都须通过单个表标识符整串校验，否则动作禁用且点击时再次拒绝。</p>
 *
 * <p>执行通道：既有内嵌控制台链路（execute/DataSourceSelector + {@link SqlExecutor}）——选数据源 →
 * 原生 Database 控制台执行，凭证不出 IDE；Community（无 database 插件）由 {@link SqlExecutor} 提示降级。
 * 三动作产物均为查询类语句（EXPLAIN/COUNT/SELECT），免 DML 二次确认（与 EXPLAIN 既有口径一致，
 * SqlTypeClassifier.QUERY 同族）。</p>
 */
public abstract class SelectedTableSqlTemplateAction extends AnAction {

    /** 提示通知组（O-4 预览操作 toast 同组）。 */
    public static final String NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview";

    private final String textKey;
    private final SelectedTableTemplateKind templateKind;

    protected SelectedTableSqlTemplateAction(String textKey, SelectedTableTemplateKind templateKind) {
        this.textKey = textKey;
        this.templateKind = templateKind;
    }

    /**
     * 按本次动作捕获的项目/来源方言渲染模板；null 表示该方言不支持对应形态。
     *
     * <p>master 182 增量（T-OracleLimitShape 第二步）：增 {@code limitShapeProject} 形参——
     * SAMPLE 模板的分页形态按该工程探测（Oracle 5.x/11g → ROWNUM 包装）。k2j 现状：探测链
     * {@code OracleLimitShapeProbe} 属 laneE 车道文件面（本分支未合入），故此处按「探测未挂接」
     * 的回落口径直走尾段形态（与 master「探测不到 → FETCH 现行为」的 D-3 fail-closed 语义一致）；
     * laneE 合入后把 {@code renderLimit} 换成 {@code Dialect.appendOrWrapLimit} 统一入口即可。
     * 形参现在就位，调用方与测试的 5 参契约先对齐 master，避免合入后再动签名。</p>
     */
    @Nullable
    public static String renderSelectedTableTemplate(
            @NotNull SelectedTableTemplateKind kind,
            @NotNull String tableName,
            @NotNull Dialect dialect,
            int sampleLimit,
            @Nullable Project limitShapeProject) {
        switch (kind) {
            case EXPLAIN:
                return dialect.renderExplainStatement("SELECT * FROM " + tableName);
            case COUNT:
                return "SELECT COUNT(*) FROM " + tableName;
            case SAMPLE: {
                // coerceIn(1, 10000)：防 0/负数与误输入全表
                long clamped = Math.max(1L, Math.min(10_000L, sampleLimit));
                // T-OracleLimitShape 第二步：master 走统一入口 appendOrWrapLimit（Oracle 5.x/11g
                // 包成 ROWNUM 子查询）；探测链在 laneE，本分支先走尾段形态（FETCH 现行为）
                // 调用点一致性守卫：尾段/包装一律走统一入口，不直接碰 Dialect.renderLimit
                return dialect.appendOrWrapLimit("SELECT * FROM " + tableName,
                        new cn.song.mybatisplus.visualizer.model.LimitClause(null, clamped), " ");
            }
            default:
                return null;
        }
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        e.getPresentation().setText(MpSqlVisualizerBundle.message(textKey));
        e.getPresentation().setEnabled(
                SelectedTableSqlTemplateActionsKt.validatedTableIdentifier(selectedOrCaretText(e)) != null);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) return;
        String tableName = SelectedTableSqlTemplateActionsKt.validatedTableIdentifier(selectedOrCaretText(e));
        if (tableName == null) return;
        VirtualFile sourceFile = e.getData(CommonDataKeys.VIRTUAL_FILE);
        Dialect dialect = DialectRegistry.INSTANCE.effective(project, sourceFile);
        int sampleLimit;
        try {
            sampleLimit = cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().getState().getSampleLimit();
        } catch (Throwable t) {
            sampleLimit = 10; // runCatching{...}.getOrDefault(10)
        }
        // T-OracleLimitShape 第二步：模板里的分页形态按本工程探测（Oracle 5.x/11g → ROWNUM 包装）
        String sql = renderSelectedTableTemplate(templateKind, tableName, dialect, sampleLimit, project);
        // T-SqlTemplateUx P2：失败反馈与预览面板拉平——除气泡外挂「定位到出错语句」「复制错误信息」
        // 两个可操作项（做法②：不新建面板，直接给 Notification 挂 NotificationAction）。
        // 定位锚点在动作触发时（EDT）从**触发编辑器**捕获（用户选中表名处即语句来源）；
        // 解析不出（无编辑器 / 文件已失效）则不给定位动作，退化为只给「复制错误信息」——
        // 与面板 errorLocateAction 的「先解析、后显隐」同姿态，绝不虚标可点的定位。
        SelectedTableSqlTemplateActionsKt.ErrorLocateAnchor anchor = SelectedTableSqlTemplateActionsKt.resolveErrorLocateAnchor(
                e.getData(CommonDataKeys.EDITOR),
                e.getData(CommonDataKeys.VIRTUAL_FILE));
        Runnable locate = anchor != null
                ? () -> new OpenFileDescriptor(project, anchor.file(), anchor.line0(), 0).navigate(true)
                : null;
        if (sql == null) {
            SelectedTableSqlTemplateActionsKt.notifySqlTemplateError(
                    project,
                    MpSqlVisualizerBundle.message("panel.explain.unsupported", dialect.getName()),
                    locate);
            return;
        }
        ExecutionDialectGate.RenderMode renderMode =
                cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.getInstance(project)
                        .effectiveDialectAuto()
                        ? ExecutionDialectGate.RenderMode.AUTO
                        : ExecutionDialectGate.RenderMode.MANUAL;
        ExecutionDialectGate.Request request = new ExecutionDialectGate.Request(
                renderMode,
                dialect.getName(),
                ExecutionDialectGate.Intent.TEMPLATE,
                // 实际目标只在原生选择器确认后可知，当前执行 API 无法把同一目标固定给二次提交；
                // 因而目标不一致时诚实阻断，不把“可重新渲染模板”冒充为“可无损重提交通道”。
                false,
                true,
                null);
        executeTemplate(project, sql, locate, request);
    }

    protected void executeTemplate(
            Project project,
            String sql,
            @Nullable Runnable locate,
            @Nullable ExecutionDialectGate.Request request) {
        SqlExecutor.execute(
                project, sql, null, true,
                null,
                null,
                errorMsg -> SelectedTableSqlTemplateActionsKt.notifySqlTemplateError(project, errorMsg, locate),
                // 富通道优先（execute/DataSourceSelector.deliverError 二选一）：与面板同走 onErrorRich，
                // master 182：整条 ExecutionErrorInfo 进通知构造（formatter 拼全文 + 复制同文），
                // 不再只取 message 丢掉 sqlState/错误码/位置段。
                info -> SelectedTableSqlTemplateActionsKt.notifySqlTemplateError(project, info, locate),
                false,
                request, null, null, false);
    }

    /** 目标文本入口：从事件取编辑器，交 editorTemplateText 决策（选区优先、光标处退化）。 */
    private String selectedOrCaretText(AnActionEvent e) {
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        return editor != null ? SelectedTableSqlTemplateActionsKt.editorTemplateText(editor) : null;
    }

    // 仅访问编辑器选择区/光标（UI 状态，非 PSI）→ EDT 更新线程安全且无慢操作风险（ConvertSqlToJavaAction 同款）
    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }
}
