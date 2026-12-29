// T-M53-II D2-4：master 把 DataSourceSelector.kt 的结果区/临时文件族成员搬为 execute 包顶层扩展函数
// （DataSourceSelectorResults.kt）；本类是其 Java 承载——k2j 侧原为 DataSourceSelector.java 的成员，
// 按 master 拆分结果外提（同包同可见性，零行为改动）。
package cn.song.mybatisplus.visualizer.execute;

import static cn.song.mybatisplus.visualizer.execute.DataSourceSelector.*;

import cn.song.mybatisplus.visualizer.log.SqlLogAutoSaver;
import cn.song.mybatisplus.visualizer.util.FatalErrors;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.util.ReadActionCompatKt;
import com.intellij.lang.Language;
import com.intellij.lang.LanguageExtension;
import com.intellij.lang.LanguageUtil;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.DataKey;
import com.intellij.openapi.actionSystem.DataSink;
import com.intellij.openapi.actionSystem.UiDataProvider;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.TransactionGuard;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentManager;
import com.intellij.ui.content.ContentManagerEvent;
import com.intellij.ui.content.ContentManagerListener;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.awt.LayoutManager;
import java.awt.event.ActionListener;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * {@code DataSourceSelectorResults.kt} 顶层扩展函数（结果区换入 / 临时文件 / 执行冲突探针族）的 Java 承载类。
 *
 * <p>本类方法经 {@code import static ...DataSourceSelector.*} 直引原 object 成员（master 侧为扩展函数接收者）。</p>
 */
@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public final class DataSourceSelectorResultsKt {

    private DataSourceSelectorResultsKt() {
    }

    /** 结果 Tab 激活重试。（T-ExecSilentNoop：dsName/demotedOverride 供 40 拍超时窗口提示三分流） */
    public static void startResultTabRetry(
            @NotNull Project project,
            Object ui,
            @Nullable Consumer<String> onError,
            Set<String> preExistingNames,
            int generation,
            String dsName,
            boolean demotedOverride,
            @Nullable String sqlText,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich) {
        startResultTabRetry(project, ui, onError, preExistingNames, generation, dsName, demotedOverride, sqlText,
                onErrorRich, null);
    }

    /** 全参 + 中性信息通道（T8）：onInfo 提供时完成态提示走 showStatus 灰字而非红条错误通道。 */
    public static void startResultTabRetry(
            @NotNull Project project,
            Object ui,
            @Nullable Consumer<String> onError,
            Set<String> preExistingNames,
            int generation,
            String dsName,
            boolean demotedOverride,
            @Nullable String sqlText,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            @Nullable Consumer<String> onInfo) {
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        final javax.swing.Timer[] timerHolder = {null};
        final int[] attempts = {0};
        ActionListener listener = e -> {
            attempts[0]++;
            if (generation != swapGeneration) {
                timerHolder[0].stop();
                LOG.debug("[M36] result tab retry cancelled (generation " + generation + " != " + swapGeneration + ")");
                return;
            }
            String err = extractConsoleError(sharedConsole != null ? sharedConsole : preparedConsole, LOG, sqlText, project);
            if (err != null && !err.equals(lastReportedError)) {
                timerHolder[0].stop();
                runPostExecutionInvalidate(sqlText, LOG);
                lastReportedError = err;
                LOG.info("[M36] early console error detected (attempts=" + attempts[0] + "): " + (err.length() > 120 ? err.substring(0, 120) : err));
                // write-safe: UI-only（纯 Swing/只读，无文档写）
                // T-ELU-01/03：DBN 写进 console history 的**语句级**错误也走富通道——
                // 这是「正常 SQL 执行失败」的主路径（提交链不抛异常，错误只落在 history），
                // 原实现只投旧 onError ⇒ 定位按钮永不出现。cause 传 null（文本里已有
                // 位置 marker，SQLState/errorCode 由驱动器在 history 文本中给出）。
                final String fErr = err;
                ApplicationManager.getApplication().invokeLater(() -> {
                    deliverError(onErrorRich, onError, null, fErr, sqlText != null ? sqlText.length() : null);
                }, ModalityState.any());
                return;
            }
            Content[] contents;
            try {
                Object c = ui.getClass().getMethod("getContents").invoke(ui);
                contents = c instanceof Content[] ? (Content[]) c : new Content[0];
            } catch (Throwable ignored) {
                contents = new Content[0];
            }
            Content result = pickResultTab(contents, preExistingNames, attempts[0]);
            if (result != null && preExistingNames.contains(result.getDisplayName())) {
                LOG.info("[M36] result tab reused (name=" + result.getDisplayName() + ") - accepting existing tab");
            }
            // T-PerfSweep2-01：列表构建仅喂 LOG.debug——debug 关闭时不再逐拍白建两份列表
            //（400ms 定时器最长 100 拍，此前每拍 2 次 map 空转）。
            if (LOG.isDebugEnabled()) {
                List<String> all = Arrays.stream(contents).map(Content::getDisplayName).collect(Collectors.toList());
                List<Integer> ids = Arrays.stream(contents).map(System::identityHashCode).collect(Collectors.toList());
                LOG.debug("[M36] retry#" + attempts[0] + " contents=" + all + ", ids=" + ids + ", select="
                        + (result != null ? result.getDisplayName() : "null") + ", preExisting=" + preExistingNames);
            }
            if (result != null) {
                timerHolder[0].stop();
                runPostExecutionInvalidate(sqlText, LOG);
                // M36.5.48 勘误：此处**不**调用 extractConsoleError——结果 Tab 复用成功时
                // console history 含正常 SQL 文本（如 "WHERE t.id = 1"），会被误判为错误并
                // onError（日志实证 `extracted console error: WHERE t.id = 1`，误报 + 一闪而过）。
                try {
                    Method select = ui.getClass().getMethod("selectAndFocus", Content.class, Boolean.TYPE, Boolean.TYPE);
                    select.invoke(ui, result, false, true);
                } catch (Throwable ex) {
                    LOG.warn("[M36] select result tab FAILED: " + ex.getMessage());
                }
                refreshResultsComponent(ui, LOG, true, generation, onError, onErrorRich, sqlText);
            } else {
                boolean dumb = false;
                try { dumb = DumbService.isDumb(project); } catch (Throwable ignored) { /* ignore */ }
                int limit = dumb ? 100 : 40;
                if (attempts[0] >= limit) {
                    timerHolder[0].stop();
                    runPostExecutionInvalidate(sqlText, LOG);
                    LOG.info("[M36] result tab not appeared after " + attempts[0] + " attempts (dumb=" + dumb + ")");
                    String realError = extractConsoleError(sharedConsole != null ? sharedConsole : preparedConsole, LOG, sqlText, project);
                    // T-CEC-03：判据认不出的失败也要有下文——控制台确有新增输出（去掉本次 SQL
                    // 回显后的残余）时如实呈现，而不是把语法错归因成密码/驱动（真机 P15 实证）。
                    String residue = realError == null
                            ? extractConsoleResidue(sharedConsole != null ? sharedConsole : preparedConsole, sqlText, LOG)
                            : null;
                    // T-ExecSilentNoop：40 拍超时窗口与 8s 监控共用 executionHintReported 去重。
                    // 真实错误优先（DBN 已把失败写进 history 才叫真失败/真超时）；无错误痕迹时
                    // 不再一律归因凭据——先看本次是否探到"未提交"（freshModel 回落，DBN 侧静默
                    // 拒绝），按情况给 notSubmitted / timeout / indexing 三种真实提示。
                    // T8：无错误、无残余时再看完成证据——use/DML 这类无结果 Tab 的语句成功时
                    // 完成回显就写在 Output，走中性 showStatus 而不是超时提示（onInfo 缺席的
                    // 调用方保持既有行为不动）。
                    boolean completed = false;
                    if (realError == null && residue == null) {
                        completed = DataSourceSelector.hasConsoleCompletionEvidence(
                                sharedConsole != null ? sharedConsole : preparedConsole);
                    }
                    if (realError == null && !executionHintReported) {
                        executionHintReported = true;
                        String message;
                        if (residue != null) {
                            // 如实标注：这是控制台新增输出，**不是**已识别的错误形态（不猜原因）
                            message = MpSqlVisualizerBundle.message("execute.error.unknownShape") + "\n" + residue;
                        } else if (completed && onInfo != null) {
                            message = MpSqlVisualizerBundle.message("execute.toolStatementDone");
                        } else if (dumb) {
                            message = MpSqlVisualizerBundle.message("execute.indexing.hint");
                        } else if (demotedOverride) {
                            message = MpSqlVisualizerBundle.message("execute.notSubmitted.hint", dsName != null ? dsName : "");
                        } else {
                            message = MpSqlVisualizerBundle.message("execute.timeout.hint");
                        }
                        LOG.info("[M36] result tab not appeared, no console error (dumb=" + dumb + ", "
                                + "demoted=" + demotedOverride + ", residue=" + (residue != null)
                                + ", completed=" + completed + ") - hint via 40-tick window");
                        // write-safe: UI-only（纯 Swing/只读，无文档写）
                        // T8：完成态走中性通道（showStatus 灰字），不进红条错误通道——把成功
                        // 说成失败与 T-CEC-03 的「错向归因」同性质。onInfo 缺席时维持旧路径。
                        final boolean deliverToInfo = completed && onInfo != null;
                        final String fHint = message;
                        ApplicationManager.getApplication().invokeLater(() -> {
                            if (deliverToInfo) {
                                if (onInfo != null) onInfo.accept(fHint);
                            } else if (onError != null) {
                                onError.accept(fHint);
                            }
                        }, ModalityState.any());
                    } else if (realError != null) {
                        // write-safe: UI-only（纯 Swing/只读，无文档写）
                        // T-ELU-01/03：语句级错误同早检路径，走富通道收口
                        final String fErr = realError;
                        ApplicationManager.getApplication().invokeLater(() -> {
                            deliverError(onErrorRich, onError, null, fErr, sqlText != null ? sqlText.length() : null);
                        }, ModalityState.any());
                    }
                }
            }
        };
        Timer timer = new Timer(400, listener);
        timerHolder[0] = timer;
        timer.start();
    }

    /** 结果 Tab 激活重试（使用当前 swapGeneration 作为监听代际，Kotlin 默认参缺省形态）。 */
    public static void startResultTabRetry(
            @NotNull Project project,
            Object ui,
            @Nullable Consumer<String> onError,
            Set<String> preExistingNames,
            String dsName,
            boolean demotedOverride) {
        startResultTabRetry(project, ui, onError, preExistingNames, swapGeneration, dsName, demotedOverride, null, null);
    }


    /** T-DialectGateExit：是否允许复用已准备好的共享控制台。forceChoose（用户显式要求换数据源）必须跳过复用。 */
    static boolean allowsSharedConsoleReuse(boolean forceChoose) {
        return !forceChoose;
    }

    /** T-DialectGateExit：是否允许 last-used 数据源静默命中（显式执行本来就不静默；forceChoose 也不静默）。 */
    static boolean allowsSilentLastUsed(boolean executeAfterPrepare, boolean forceChoose) {
        return !executeAfterPrepare && !forceChoose;
    }

    /**
     * T-ConsoleBind263 P0-2：显式指定的数据源在<b>可选 runner 集合里完全不存在</b>时必须阻断。
     *
     * <p>2026-11-07 现场：工具栏挑 {@code mpj_demo@localhost}，runner 集合只有被平台 forced 关联钉住的
     * Oracle 源（{@code runners=1}）→ 旧链落到「single runner, run directly」，<b>静默把会话建在 Oracle 上</b>，
     * 用户以为换成了 MySQL。错库代价远高于「让用户重试」：找不到就阻断并给可行动文案。</p>
     *
     * <p>同名多条不在此列（那是歧义，交弹窗让用户亲手挑，不算静默错源）；空白名也不在此列
     * （取不到名字不是「用户点了某个源」，按旧行为回落弹窗）；<b>空集合</b>也不在此列——那由
     * {@code runners.isEmpty()} 分支做方言/平台归因（跳过它会把可行动文案换成一句「找不到源」）。</p>
     */
    static boolean blocksPreferredRunnerMiss(@Nullable String preferredRunnerName, List<String> runnerNames) {
        return preferredRunnerName != null && !preferredRunnerName.isBlank()
                && !runnerNames.isEmpty()
                && runnerNames.stream().noneMatch(it -> it.equals(preferredRunnerName));
    }

    public static void chooseAndPrepare(
            @NotNull Project project,
            @NotNull String sql,
            boolean executeAfterPrepare,
            @Nullable Consumer<JComponent> onConsole,
            @Nullable Consumer<Editor> onEditor,
            @Nullable Consumer<String> onError,
            @Nullable Consumer<Boolean> callback,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            boolean wholeScriptExec) {
        chooseAndPrepare(project, sql, executeAfterPrepare, onConsole, onEditor, onError, callback, onErrorRich,
                wholeScriptExec, null, null, null, false);
    }

    public static void chooseAndPrepare(
            @NotNull Project project,
            @NotNull String sql,
            boolean executeAfterPrepare,
            @Nullable Consumer<JComponent> onConsole,
            @Nullable Consumer<Editor> onEditor,
            @Nullable Consumer<String> onError,
            @Nullable Consumer<Boolean> callback,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            boolean wholeScriptExec,
            @Nullable ExecutionDialectGate.Request dialectGateRequest,
            @Nullable Consumer<ExecutionDialectGate.Verdict> onDialectGate,
            @Nullable Consumer<ExecutionSubmission> onSubmission,
            boolean forceChoose) {
        chooseAndPrepare(project, sql, executeAfterPrepare, onConsole, onEditor, onError, callback, onErrorRich,
                wholeScriptExec, dialectGateRequest, onDialectGate, onSubmission, null, forceChoose, null, false, null);
    }

    /**
     * T-ExplainFailUx W4 / T-ExplainSwitchNative W6 / UI-049 / T8 全参形态。
     *
     * @param onInfo               T8：中性信息回调（工具语句成功完成时面板 showStatus；穿层见 startResultTabRetry 注释）。
     * @param preferredRunnerName  T-ExplainFailUx W4（2026-10-24 用户实测「为什么我需要选两次数据源」）：
     *                             <b>用户已显式指定数据源名</b>——按名在 runner 枚举里唯一命中就直接建链，
     *                             <b>不再弹平台选择器</b>（此前预览的数据源下拉调 {@code prepareConsole(forceChoose=true)}，
     *                             而 forceChoose 的语义恰是「强制弹窗」，于是用户在自己的下拉里选一次、
     *                             平台选择器又让他选第二次）。语义边界：只跳过「选择」这一步，不跳过方言闸
     *                             （闸门在 sessionConsumer 内照旧执行）；名字未命中/同名歧义 → 回落既有弹窗（不猜）。
     * @param forceChoosePopup     T-ExplainSwitchNative W6：必须弹选择器（跳过 {@code shouldBeChosenIfAlone} 直选分支）。
     * @param onDialectMismatchHint UI-049：空 Runner「方言不匹配」态的结构化提示通道。与 {@code onError}
     *                             <b>互斥</b>（同 {@code deliverError} 的富/旧通道纪律）：提供本回调时不再投递旧的长文案，
     *                             由面板渲染成「下一步」信息/警示态 + 可点入口；null = 保持既有文案（控制台、MCP、回滚弹窗等
     *                             未接入方零回归）。只在「平台正常返回零个 Runner 且项目有在册数据源」这一态触发；无源/平台调用失败（归因由
     *                             {@code emptyRunnersReason} 判定）绝不走本通道。
     */
    public static void chooseAndPrepare(
            @NotNull Project project,
            @NotNull String sql,
            boolean executeAfterPrepare,
            @Nullable Consumer<JComponent> onConsole,
            @Nullable Consumer<Editor> onEditor,
            @Nullable Consumer<String> onError,
            @Nullable Consumer<Boolean> callback,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            boolean wholeScriptExec,
            @Nullable ExecutionDialectGate.Request dialectGateRequest,
            @Nullable Consumer<ExecutionDialectGate.Verdict> onDialectGate,
            @Nullable Consumer<ExecutionSubmission> onSubmission,
            @Nullable Consumer<String> onInfo,
            boolean forceChoose,
            @Nullable String preferredRunnerName,
            boolean forceChoosePopup,
            @Nullable Consumer<DialectMismatchHint> onDialectMismatchHint) {
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        if (!ExecuteSqlSupport.isAvailable()) {
            LOG.warn("[M36] database plugin NOT available, abort");
            if (onSubmission != null) onSubmission.accept(ExecutionSubmission.BLOCKED);
            if (onError != null) onError.accept(MpSqlVisualizerBundle.message("execute.noDatabase"));
            if (callback != null) callback.accept(false);
            return;
        }

        // T-FirstExecResultInvisible F1：准备链单飞 + 执行意图排队——打开预览的准备链（远程 PG
        // 会话需数秒）未落地时点执行，旧代码在下方无任何去重，会再建第二条临时文件/会话/控制台；
        // 两条链的 executionGeneration++ 与提交/取消判定交错 → 提交被取消或结果组件被换掉
        //（结果区空白、二击正常的 H1 根因）。单飞判定先于共享复用：冷启时 sharedConsole 尚未
        // 落地，复用必不命中，单飞是唯一闸门。
        // 预览也持有身份，超时后旧 session 回调不能消费下一链的队列。
        QueuedExecuteIntent queuedIntent = new QueuedExecuteIntent(onConsole, onEditor, onError, onErrorRich,
                wholeScriptExec, dialectGateRequest, onDialectGate, onSubmission, onDialectMismatchHint);
        Consumer<ExecutionSubmission> submission = queuedIntent.onSubmission();
        PrepareGateDecision gateDecision = prepareGate.tryEnter(executeAfterPrepare, queuedIntent);
        if (gateDecision == PrepareGateDecision.QUEUE_ONLY) {
            LOG.info("[M36][T-FirstExec F1] prepare chain in flight: execute intent queued, no second session/console chain");
            // T-DialectInferPollution W11（2026-10-24 用户真机「点执行 SQL 卡住」）：排队意图
            // 原本只能等 owner 的 60s 逃生被下一链接管才结算——排队者自身无触发点，UI 永远
            // 「执行中…」。给排队意图自己的有界结算：15s 未消费即 BLOCKED 解除加载态（门不动，
            // owner 链照常；用户重试即可）。
            final QueuedExecuteIntent queuedForTimeout = queuedIntent;
            javax.swing.Timer pendingTimer = new javax.swing.Timer((int) DataSourceSelector.PENDING_EXECUTE_TIMEOUT_MS,
                    event -> {
                        if (prepareGate.expirePendingExecute(queuedForTimeout, DataSourceSelector.pendingExecuteTimeoutMessage())) {
                            ((javax.swing.Timer) event.getSource()).stop();
                        }
                    });
            pendingTimer.setRepeats(false);
            pendingTimer.start();
            if (callback != null) callback.accept(true);
            return;
        }
        final boolean ownsGate = gateDecision == PrepareGateDecision.PROCEED;
        if (gateDecision == PrepareGateDecision.PROCEED) {
            LOG.info("[M36][T-FirstExec F1] prepare gate PROCEED: owning prepare chain (executeAfterPrepare=" + executeAfterPrepare + ")");
        }
        if (gateDecision == PrepareGateDecision.PASS_THROUGH) {
            LOG.info("[M36][T-FirstExec F1] prepare chain in flight: preview prepare passes through (no gate ownership)");
        }

        final QueuedExecuteIntent prepareOwner = ownsGate ? queuedIntent : null;
        // 只有 owner 看守后台；排队 B 不另开计时器截断 A 的用户交互。
        if (prepareOwner != null) {
            javax.swing.Timer expiryTimer = new javax.swing.Timer(1000, event -> {
                if (prepareGate.expire(prepareOwner)) {
                    ((javax.swing.Timer) event.getSource()).stop();
                }
            });
            expiryTimer.start();
        }

        // T-MysqlGStrip T-MG-02：提交链总口——SQL 文本进入 exec 文件/控制台文档之前剥离 MySQL CLI
        // 的 `\G` 后缀（DBX #35）。此点数据源尚未选定（runner 弹窗在下方），方言不可得 → 按计划
        // §三 定案默认剥离（`\G` 非任何方言合法语法，剥离无害）。剥后文本写入 exec 文件，
        // 控制台编辑器所见即所执行；历史链在预览侧记录原文，不受此处影响（两态分离）。
        String submitSql = stripGSuffixForSubmit(sql, null).submitText();

        // M36.5.5：共享控制台命中（绑定数据源一致且控制台仍有效）→ 直接复用——
        // 不同步 session/连接/临时文件/方言映射，规避"第二个会话连接永不发起"挂死（见字段注释）。
        // 显式执行路径同样复用（结果落在已嵌入面板）；用户切换数据源走弹窗 → 新建并替换共享缓存。
        // T-ConsoleBind：复用判定升级为身份制——预览有明确绑定目标（UUID）时，共享控制台
        // 「当前实际绑定」必须同一数据源才可复用（此前按「记忆名 == 建缓存记录名」字符串比较，
        // 控制台被翻转后照旧放行，跑错库——20261028 录制现场实证）。
        String moduleKey = dialectGateRequest != null ? dialectGateRequest.moduleKey() : null;
        Object intendedDs = ExecFileBinding.resolveIntendedDataSource(project, moduleKey, preferredRunnerName);
        String intendedDsId = null;
        if (intendedDs != null) {
            try {
                intendedDsId = DataSourceSettings.getUniqueId(intendedDs);
            } catch (Throwable t) {
                intendedDsId = null;
            }
        }
        // lambda 捕获要求有效终态：try/catch 重赋值后落最终副本（仅供下方异步续接链使用）
        final String intendedDsIdFinal = intendedDsId;
        if (allowsSharedConsoleReuse(forceChoose) && reuseSharedConsole(project, submitSql, executeAfterPrepare,
                onConsole, onEditor, onError, callback, onErrorRich, wholeScriptExec,
                dialectGateRequest, onDialectGate, submission, prepareOwner, moduleKey, intendedDsId)) {
            // T-FirstExecResultInvisible F1：复用路径同步收敛（不建链、不经 prepareAfterEditorResolved）
            // ——门持有链就地终结复位；PASS_THROUGH 预览链不动门。
            if (ownsGate) prepareGate.finishPrepare(prepareOwner);
            return;
        }

        // 临时文件 + VF + PsiFile：Runner 上下文 + 控制台挂载点（VF 须保持引用）
        // T-ExecSlowOps-BP（2026-11-04 回 port dev ba314f42）：本段含 VFS refresh 与
        // PsiManager.findFile 两个平台慢操作（243/262「Slow operations are prohibited on EDT」
        // 断言实证，栈见 createTempPsiFileAsync KDoc）——**EDT 上只做派发**，结果经
        // invokeLater(nonModal) 回到 EDT 续接准备链（弹窗/内嵌控制台/结果面板仍全部在 EDT）。
        // 契约影响：本函数的后续全链已迁入 continuePrepareAfterTempFile，由 onReady 驱动。
        createTempPsiFileAsync(project, submitSql,
                dialectGateRequest != null ? dialectGateRequest.renderedDialectName() : null,
                temp -> continuePrepareAfterTempFile(
                        project, temp, sql, submitSql, executeAfterPrepare,
                        onConsole, onEditor, onError, callback, onErrorRich, wholeScriptExec,
                        dialectGateRequest, onDialectGate, submission, onInfo,
                        forceChoose, forceChoosePopup, preferredRunnerName,
                        intendedDs, intendedDsIdFinal, prepareOwner, queuedIntent, onDialectMismatchHint));
    }

    /**
     * T-ExecSlowOps-BP：{@code chooseAndPrepare} 的<b>后半链</b>——临时文件就绪（异步回调形态）之后的
     * 数据源绑定对齐 / Runner 枚举 / last-used 静默命中 / 选择器弹窗 / 建链执行。
     *
     * <p>为什么单独成函数：{@code createTempPsiFile} 的慢段必须离开 EDT（见 {@link #createTempPsiFileAsync}），
     * 续接只能写在回调里；而回调体内原先的 {@code return@chooseAndPrepare}（S2-12 绑定回落与重映射重试
     * 两处）在 lambda 里不成立，故整段逐字搬出。<b>本函数必须在 EDT 上执行</b>（弹窗/内嵌控制台/
     * 结果组件全是 UI 动作）——异步入口保证经 {@code invokeLater} 回到 EDT。</p>
     *
     * @param temp         createTempPsiFileAsync 的产物；null = 建链失败（阶段原因在 {@code lastTempFileFailure}）
     * @param sql          面板/调用方原文（重映射重试按原文重入 {@code chooseAndPrepare}，与 submitSql 不同）
     * @param prepareOwner 门持有链的排队意图（null = PASS_THROUGH 预览链，不持有单飞门）
     * @param queuedIntent 本链的排队意图（isPrepareActive 判定与弹窗回调消费用）
     */
    public static void continuePrepareAfterTempFile(
            @NotNull Project project,
            @Nullable DataSourceSelector.TempPsiFile temp,
            @NotNull String sql,
            @NotNull String submitSql,
            boolean executeAfterPrepare,
            @Nullable Consumer<JComponent> onConsole,
            @Nullable Consumer<Editor> onEditor,
            @Nullable Consumer<String> onError,
            @Nullable Consumer<Boolean> callback,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            boolean wholeScriptExec,
            @Nullable ExecutionDialectGate.Request dialectGateRequest,
            @Nullable Consumer<ExecutionDialectGate.Verdict> onDialectGate,
            @NotNull Consumer<ExecutionSubmission> onSubmission,
            @Nullable Consumer<String> onInfo,
            boolean forceChoose,
            boolean forceChoosePopup,
            @Nullable String preferredRunnerName,
            @Nullable Object intendedDs,
            @Nullable String intendedDsId,
            @Nullable QueuedExecuteIntent prepareOwner,
            @NotNull QueuedExecuteIntent queuedIntent,
            @Nullable Consumer<DialectMismatchHint> onDialectMismatchHint) {
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        if (temp == null) {
            // T-ExecCopyFix F2a：携带阶段原因（stage 标识/异常摘要），本地化文案——
            // 用户真机曾只见笼统英文 "Failed to create temporary SQL file"，无从归因
            LOG.warn("[M36] createTempPsiFile failed (reason=" + lastTempFileFailure + "), abort");
            PrepareSingleFlightGateKt.failPrepareRequests(prepareGate, prepareOwner, onSubmission, onError, null,
                    MpSqlVisualizerBundle.message("execute.tempFile.failed",
                            lastTempFileFailure != null ? lastTempFileFailure : "unknown"));
            if (callback != null) callback.accept(false);
            return;
        }
        VirtualFile vf = temp.vf;
        PsiFile psiFile = temp.psi;

        // T-ConsoleBind：平台 forced 关联对齐——exec 文件路径稳定，平台 attachConsole 会把
        // 「文件→数据源」per-file 关联写死并挂控制台；getAttachDataSourceRunners 入口
        // getForcedDataSourceForExec 命中即返回单 runner，本插件的选择链（last-used 静默命中 /
        // preferredRunnerName / 选择器弹窗）全部被短路（262 字节码实证，见 ExecFileBinding KDoc）。
        // 绑定目标明确且 pin 不一致 → 对齐到目标；用户显式要求换源 → 清 pin 恢复全源弹窗；
        // pin 已一致或目标不可知（无记忆/冲突不猜）→ 不动平台状态（既有行为逐字保持）。
        if (forceChoose || forceChoosePopup || intendedDsId != null) {
            ExecFileBinding.ExecBindProbe bindProbe = ExecFileBinding.probeExecBind(project, vf);
            ExecFileBinding.BindAction bindAction = ExecFileBinding.resolveBindAction(
                    forceChoose || forceChoosePopup, intendedDsId, bindProbe);
            if (bindAction.action() != ExecFileBinding.Action.NOOP) {
                LOG.info("[T-ConsoleBind] exec file pin=" + bindProbe.pinnedDsId()
                        + ", intended=" + (bindAction.intendedDsId() != null ? bindAction.intendedDsId() : "(clear)")
                        + " → " + bindAction.action());
                ExecFileBinding.RealignReport realign = ExecFileBinding.realignExecBind(
                        project, vf,
                        bindAction.action() == ExecFileBinding.Action.REALIGN ? intendedDs : null);
                if (realign.applied()) {
                    // 被 detach 的可能正是共享/已备控制台（内嵌在预览面板里）——缓存作废，
                    // 本链全量重建（onConsole 回调会重嵌新控制台）。
                    dropSharedConsole();
                    clearPrepared();
                } else if (bindAction.action() == ExecFileBinding.Action.REALIGN && !realign.mapped()) {
                    // T-ConsoleBind263 P1-5：写没落地 → 本链紧接着的 runner 枚举仍会被平台 forced 关联
                    // 短路成被钉住的源；在这里就地说明「实际目标 ≠ 请求目标」，别让用户以为换成功了。
                    // 只在**关联没写进去**时提示：仅 detach 失败（mapped=true）时关联已指向目标，
                    // 说「绑定仍指向别的源」是假话——那种情况由 realignExecBind 的日志交代。
                    LOG.warn("[T-ConsoleBind] realign NOT applied: strategy="
                            + (realign.strategy() != null ? realign.strategy().id() : "none")
                            + ", expected=" + realign.expectedId() + ", observed=" + realign.observedId()
                            + ", failure=" + realign.failure());
                    String expectedName = null;
                    if (bindAction.intendedDsId() != null) {
                        try {
                            Object expectedDs = DataSourceSettings.getDataSourceById(project, bindAction.intendedDsId());
                            expectedName = expectedDs != null ? DataSourceSettings.getName(expectedDs) : null;
                        } catch (Throwable ignored) {
                            expectedName = null;
                        }
                    }
                    if (expectedName == null) {
                        expectedName = bindAction.intendedDsId() != null ? bindAction.intendedDsId() : "";
                    }
                    String observedName = null;
                    if (realign.observedId() != null) {
                        try {
                            Object observedDs = DataSourceSettings.getDataSourceById(project, realign.observedId());
                            observedName = observedDs != null ? DataSourceSettings.getName(observedDs) : null;
                        } catch (Throwable ignored) {
                            observedName = null;
                        }
                    }
                    if (observedName == null) {
                        observedName = realign.observedId() != null ? realign.observedId() : "";
                    }
                    Consumer<String> realignSink = onError != null ? onError : onInfo;
                    if (realignSink != null) {
                        realignSink.accept(MpSqlVisualizerBundle.message(
                                "execute.datasource.realignNotApplied",
                                expectedName,
                                observedName.isBlank()
                                        ? MpSqlVisualizerBundle.message("execute.datasource.realignObservedNone")
                                        : observedName));
                    }
                }
            }
        }

        final String[] chosenRunnerName = {null};
        java.util.function.Supplier<Boolean> isPrepareActive = () ->
                !queuedIntent.isCompleted()
                        && (prepareOwner == null || prepareGate.isOwner(queuedIntent));
        final Consumer<String> runnerError = message -> {
            if (isPrepareActive.get()) {
                PrepareSingleFlightGateKt.failPrepareRequests(prepareGate, prepareOwner, onSubmission, onError,
                        null, message);
            }
        };
        com.intellij.util.Consumer<Object> sessionConsumer = session -> {
            if (!isPrepareActive.get()) {
                // T-DialectGatePassDeadChain：早退必须结算单飞门（见下方同款注释）。
                DataSourceSelector.abortPrepareGate(prepareOwner, MpSqlVisualizerBundle.message("execute.prepare.superseded"), LOG);
                return;
            }
            ExecutionDialectGate.Target actualTarget = ExecutionDialectGate.fromSession(session);
            LOG.info("[M36][O-145] session created: "
                    + (session != null ? session.getClass().getName() : "null")
                    + ", target=" + (actualTarget != null ? actualTarget.stableId() : null) + "/"
                    + (actualTarget != null ? actualTarget.dialectName() : null)
                    + ", execute=" + executeAfterPrepare);
            boolean allowed = prepareGate.duringInteraction(prepareOwner, () ->
                    DataSourceSelector.allowDialectGate(project, dialectGateRequest, actualTarget, onDialectGate,
                            onError, onSubmission));
            if (!allowed) {
                DataSourceSelector.abortPrepareGate(prepareOwner,
                        dialectGateRequest != null
                                ? DataSourceSelector.dialectGateMessage(ExecutionDialectGate.evaluate(
                                        dialectGateRequest,
                                        actualTarget != null ? actualTarget.dialectName() : null))
                                : null,
                        LOG);
                if (callback != null) callback.accept(false);
                return;
            }
            // 确认框的模态事件泵期间可能超时/被替代，返回 Yes 也不能复活旧准备链。
            // T-DialectGatePassDeadChain：早退**必须**结算单飞门——门是进程级单例状态，悬挂一次就是
            // 60s 内执行/换源全部只排队（用户可见「控制台准备超时」）。abort 按 owner 幂等，重复调用无害。
            if (!isPrepareActive.get()) {
                DataSourceSelector.abortPrepareGate(prepareOwner, MpSqlVisualizerBundle.message("execute.prepare.superseded"), LOG);
                return;
            }
            DataSourceSelectorConsoleKt.prepareInConsole(project, session, vf, executeAfterPrepare,
                    chosenRunnerName[0], onConsole, onEditor, onError, onErrorRich, wholeScriptExec,
                    prepareOwner, dialectGateRequest, onDialectGate, onSubmission, isPrepareActive, onInfo);
        };

        // T-ExecSlowOps-BP：**迟到的续接守卫**——临时文件构建已改为异步（池线程 → invokeLater），
        // 窗口内门可能已被 60s 逃生/用户取消终结，或本链已不是 owner。此时继续枚举 Runner/弹选择器
        // 会在新链上建第二条会话/控制台（T-FirstExecResultInvisible F1 的单飞纪律）。原生同步链没有
        // 这个窗口，是异步化引入的新竞态面，必须在这里收口。
        if (!isPrepareActive.get()) {
            LOG.info("[M36][T-ExecSlowOps-BP] temp file ready but prepare chain no longer active — abandoned");
            return;
        }

        // T-Exec262ReadLock A：改用详情版枚举——runners 为空时区分「平台调用抛异常」与「正常零可用源」
        //（见下方 PLATFORM_CALL_FAILED 分支；归因函数 emptyRunnersReason 为纯函数，测试直测）。
        RunnerEnumeration enumeration = enumerateDataSourceRunners(psiFile, submitSql, sessionConsumer, false, null);
        List<Object> enumerated = enumeration.runners();
        // O-136 T-PreviewExecDsDialect：组 Runner 展开——平台在「方言匹配集 ≠ 全部数据源」时返回
        // "All" 组 Runner（getSubRunners 携带全部数据源的 Runner，组项自身 runnable 为空操作），
        // 插件弹窗不展开子级 → 方言不匹配的数据源（DM 等）藏在死项里不可选。展开后按显示名去重，
        // 方言不匹配的数据源在弹窗内直接可见可选（计划 §三「按可选数据源的方言出 Runner」）。
        List<Object> runners = ExecDialectRouting.expandGroupRunners(enumerated);
        if (runners.size() != enumerated.size()) {
            LOG.info("[M36] runners=" + enumerated.size() + " expanded to " + runners.size()
                    + " (O-136 group runners flattened)");
        } else {
            LOG.info("[M36] runners=" + runners.size());
        }

        // M36.5：last-used 数据源静默命中（仅 prepareConsole 路径；显式执行保持弹窗可选）
        // T-SI-02：命中判定升级为「UUID 精确命中 → 名字唯一命中」，同名多条判歧义弃记忆走弹窗
        //（旧实现 firstOrNull 静默取首条，选错数据源时用户无从察觉）。
        // T-DialectGateExit：forceChoose（用户点「切换数据源」）同样跳过——否则点了等于没点。
        if (allowsSilentLastUsed(executeAfterPrepare, forceChoose)) {
            // T-ModuleScopedLastUsed W2：静默复用也按模块读——模块 A 上次用的源不该被模块 B 复用。
            String moduleKeyForLastUsed = dialectGateRequest != null ? dialectGateRequest.moduleKey() : null;
            LastUsedMemory memory = lastUsedRunner(project, moduleKeyForLastUsed);
            LastUsedResolution resolution = resolveLastUsedRunnerIndex(memory,
                    runners.stream().map(DataSourceSelector::getRunnerName).collect(java.util.stream.Collectors.toList()),
                    id -> {
                        try {
                            Object ds = DataSourceSettings.getDataSourceById(project, id);
                            return ds != null ? DataSourceSettings.getName(ds) : null;
                        } catch (Throwable ignored) {
                            return null;
                        }
                    });
            Object matched = (resolution.index() != null && resolution.index() >= 0 && resolution.index() < runners.size())
                    ? runners.get(resolution.index()) : null;
            if (matched != null) {
                String matchedName = getRunnerName(matched);
                LOG.info("[M36] silent reuse last runner: " + matchedName + " (memory id=" + memory.dataSourceId() + ")");
                chosenRunnerName[0] = matchedName;
                runRunner(project, matched, true, runnerError, moduleKeyForLastUsed);
                if (callback != null) callback.accept(true);
                return;
            }
            if (resolution.ambiguous()) {
                LOG.info("[M36] last-used memory ambiguous (id=" + memory.dataSourceId() + ", name=" + memory.displayName()
                        + ") - drop memory, show popup");
                // 只清该模块那一层：其它模块的记忆与项目级兜底不该被一处的歧义连坐。
                forgetLastRunner(project, moduleKeyForLastUsed);
            } else if (!runners.isEmpty()) {
                // T-HdAbsorb D218：UUID/名字两级全落空（数据源改名 / UUID 重排）时按**连接事实指纹**
                // （url+user+dbms 归一哈希，DataSourceFingerprint）兜底——指纹唯一命中且该名在 runner
                // 集合里才静默复用；歧义/零命中/枚举失败一律照旧弹窗，不新增绕过方言闸的路径。
                String fpName0 = null;
                try {
                    fpName0 = DataSourceFingerprint.resolveRunnerName(project, moduleKeyForLastUsed);
                } catch (Throwable ignored) {
                    // 枚举失败照旧弹窗
                }
                final String fpName = fpName0; // lambda 捕获需 effectively final（try 内改写后固化副本）
                Object fpMatched = fpName != null
                        ? runners.stream().filter(r -> getRunnerName(r).equals(fpName)).findFirst().orElse(null)
                        : null;
                if (fpMatched != null) {
                    LOG.info("[M36] silent reuse last runner by fingerprint: " + fpName
                            + " (moduleKey=" + moduleKeyForLastUsed + ")");
                    chosenRunnerName[0] = fpName;
                    runRunner(project, fpMatched, true, runnerError, moduleKeyForLastUsed);
                    if (callback != null) callback.accept(true);
                    return;
                }
            }
        }

        if (blocksPreferredRunnerMiss(preferredRunnerName,
                runners.stream().map(DataSourceSelector::getRunnerName).collect(java.util.stream.Collectors.toList()))) {
            // T-ConsoleBind263 P0-2（2026-11-07 用户实测「点了 mpj_demo 却跑到 Oracle」）：**偏好名在
            // runner 集合里完全不存在**时必须阻断，绝不能掉进下面任何一个分支——
            //  - 「单 runner 直跑」会拿被平台 forced 关联钉住的 A 源静默建链（现场正是这个形态：
            //    偏好=mpj_demo@localhost、runner 集合只有 FREEPDB1 的 Oracle 源）；
            //  - 「弹窗」也会用错集合，用户选完仍旧是 A 源。
            // 只有「同名多条」这种歧义仍走弹窗（让用户亲手挑，不算静默错源）。
            // 判据口径：runner 显示名 = DbDataSource.getName() = 数据源显示名（263 字节码实证，
            // createDataSourceRunner 走 getName()），与偏好名同源，故字符串比对成立。
            LOG.warn("[M36] preferred runner NOT FOUND: '" + preferredRunnerName + "', runners=" + runners.size()
                    + " [" + runners.stream().map(DataSourceSelector::getRunnerName)
                            .collect(java.util.stream.Collectors.joining(", "))
                    + "] — blocked (refuse to run on pinned source)");
            Consumer<String> missSink = onError != null ? onError : onInfo;
            if (missSink != null) {
                missSink.accept(MpSqlVisualizerBundle.message("execute.datasource.preferredNotFound",
                        preferredRunnerName != null ? preferredRunnerName : ""));
            }
            // 收尾口径同 runners.isEmpty()：链就此终结，单飞门必须结算（否则下一次执行排队到超时）。
            onSubmission.accept(ExecutionSubmission.BLOCKED);
            if (prepareOwner != null) prepareGate.abort(prepareOwner, ExecutionSubmission.BLOCKED, null);
            if (callback != null) callback.accept(false);
        } else if (preferredRunnerName != null
                && runners.stream().filter(r -> getRunnerName(r).equals(preferredRunnerName)).count() == 1) {
            // T-ExplainFailUx W4：用户已在下拉里显式指定源名 → 按名唯一命中直接建链，不再弹选择器
            //（一次选择即生效；名字未命中/歧义回落弹窗，不猜）。
            Object picked = runners.stream().filter(r -> getRunnerName(r).equals(preferredRunnerName)).findFirst().orElse(null);
            LOG.info("[M36] preferred runner by name: " + preferredRunnerName + " (skip platform chooser)");
            chosenRunnerName[0] = preferredRunnerName;
            String moduleKeyForPreferred = dialectGateRequest != null ? dialectGateRequest.moduleKey() : null;
            if (!executeAfterPrepare) rememberRunnerName(project, preferredRunnerName, moduleKeyForPreferred);
            runRunner(project, picked, !executeAfterPrepare, runnerError, moduleKeyForPreferred);
            if (callback != null) callback.accept(true);
        } else if (runners.isEmpty()) {
            // O-136 T-PreviewExecDsDialect D3：空 Runner 二分归因——有在册数据源 = 方言不匹配
            //（或数据源均不可连接），给可行动文案（V3），不再让用户笼统「没数据源」或等超时；
            // 真无数据源保持既有引导文案。
            List<Object> registered = java.util.List.of();
            try {
                registered = DataSourceSettings.getAllDataSources(project);
            } catch (Throwable ignored) {
                registered = java.util.List.of();
            }
            LOG.warn("[M36] runners empty (execute=" + executeAfterPrepare + ", registered=" + registered.size() + ")");
            // T-DsCover：仅显式执行引导打开 Database 工具窗；预览默认准备静默——
            // 补全 M36.5 预览路径（onError=null）设计意图，避免每次双击预览抢占侧边栏。
            if (executeAfterPrepare) openDatabaseToolWindow(project);
            // 用户定案（2026-10-25）：「方言不能影响最终的执行。哪怕方言是错的，用户手动选了
            // 数据源，可以正常提示方言不一致，但是还是要能成功执行」。
            //
            // 平台 runner 枚举按 **psiFile 已映射的 SQL 方言**筛；数据源在平台侧没有 Dialects
            // 映射时，该方言一条 runner 都筛不出（runners=0）——数据源其实完全可用。
            // 兜底＝按**目标源方言**把 exec 文件重映射一次，再枚举一遍 runner：命中即走既有
            // 全链（控制台、结果表、审计全部复用），不新建任何执行通道。
            Object remapLanguage = null;
            try {
                Object targetDs = ExecDialectRouting.resolveTargetDataSource(project);
                remapLanguage = ExecDialectRouting.resolveTargetLanguage(project, targetDs);
            } catch (Throwable t) {
                remapLanguage = null;
            }
            if (remapLanguage != null && ExecDialectRouting.remapExecFileDialect(project, vf, remapLanguage)) {
                List<Object> retry;
                try {
                    retry = ExecDialectRouting.expandGroupRunners(
                            getAttachDataSourceRunners(psiFile, submitSql, sessionConsumer));
                } catch (Throwable t) {
                    retry = List.of();
                }
                LOG.info("[M36] runners empty → remapped exec file to target dialect, retry runners=" + retry.size());
                if (!retry.isEmpty()) {
                    // 用重映射后的 runner 集重新进入同一分派逻辑（递归一次，runner 非空不会再回到本分支）。
                    // T-ExecSlowOps-BP：本函数已从 chooseAndPrepare 拆出，原「标签返回」改普通递归调用 + return
                    //（递归结果同为 Unit）。
                    // 合并说明（T-TestGapSpeed × UI-049）：onInfo（T8）插在 onSubmission 与 forceChoose
                    // 之间后，尾部位置传参会错位——此处保持全参位置形态（与具名传参等价）。
                    chooseAndPrepare(project, sql, executeAfterPrepare, onConsole, onEditor, onError, callback,
                            onErrorRich, wholeScriptExec, dialectGateRequest, onDialectGate, onSubmission, onInfo,
                            forceChoose, preferredRunnerName, forceChoosePopup, onDialectMismatchHint);
                    return;
                }
            }
            EmptyRunnersReason emptyReason = emptyRunnersReason(registered.isEmpty(), enumeration.failure());
            if (emptyReason == EmptyRunnersReason.NO_DATASOURCE) {
                if (onError != null) onError.accept(MpSqlVisualizerBundle.message("execute.datasource.empty"));
            } else if (emptyReason == EmptyRunnersReason.PLATFORM_CALL_FAILED) {
                // T-Exec262ReadLock A'：平台调用本身抛异常（262 EDT 读锁硬抛等）——runner 为空
                // 不是「方言不匹配」，把用户引去改 Dialects 只会白折腾（2026-11-02 实测现场：
                // `Read access is allowed from inside read-action only` 被 runCatching 吞成
                // 方言不匹配红条）。报异常首行 + 反馈指引，真实原因看 idea.log。
                Throwable platformFailure = enumeration.failure();
                LOG.warn("[M36] runners empty due to platform call failure: " + platformFailure);
                if (onError != null) {
                    onError.accept(MpSqlVisualizerBundle.message(
                            "execute.datasource.platformCallFailed",
                            platformFailure != null ? rootCauseFirstLine(platformFailure) : ""));
                }
            } else {
                // runners 为空的原因是「**SQL 渲染方言**在在册数据源里找不到匹配」，所以文案里的
                // 方言必须报渲染方言。此前只从目标数据源反推（resolveTargetLanguage），而目标源是
                // 上次使用的 MySQL 源 → 推出 MySQL → 用户看到「没有与该 SQL 方言（MySQL）匹配的
                // 数据源」，可他眼前预览里明明写着 `方言: PostgreSQL（手动指定）`、SQL 也是 PG 语法，
                // 文案自相矛盾（2026-10-25 实测）。O-145 W7 已让 mapDialectBeforePsi 跟随渲染方言，
                // 这里同步跟上：有渲染事实优先用它，没有才回退旧的按源推断。
                String renderedName = dialectGateRequest != null ? dialectGateRequest.renderedDialectName() : null;
                if (renderedName != null && renderedName.isBlank()) renderedName = null;
                String dialectDisplay = renderedName;
                if (dialectDisplay == null) {
                    Object targetDs = ExecDialectRouting.resolveTargetDataSource(project);
                    Object targetLanguage = ExecDialectRouting.resolveTargetLanguage(project, targetDs);
                    dialectDisplay = targetLanguage instanceof Language language
                            ? language.getID() : ExecDialectRouting.MYSQL_LANGUAGE_ID;
                }
                StringBuilder names = new StringBuilder();
                for (Object ds : registered) {
                    if (names.length() > 0) names.append(", ");
                    names.append(DataSourceSettings.getName(ds));
                }
                // UI-049：结构化提示与旧文案**互斥**。面板侧用 URL 子协议挑出「看起来是目标方言」
                // 的源（unique/multiple/none 三种点名口径），渲染成「下一步」+ 可点入口；没有接入
                // 新通道的调用方（控制台/MCP/回滚弹窗）保持原文案，归因与既有读法零变化。
                if (onDialectMismatchHint != null) {
                    try {
                        onDialectMismatchHint.accept(
                                DialectMismatchHintKt.buildDialectMismatchHint(dialectDisplay, registered));
                    } catch (Throwable e) {
                        // 呈现层异常不得打断准备链的收尾（onSubmission/单飞门 abort 在下方）——
                        // 退化回旧文案，至少用户仍能看到原因。
                        LOG.warn("[UI-049] dialect mismatch hint sink FAILED: " + e.getClass().getSimpleName()
                                + ": " + e.getMessage());
                        if (onError != null) {
                            onError.accept(MpSqlVisualizerBundle.message("execute.datasource.dialectMismatch",
                                    dialectDisplay, names.toString()));
                        }
                    }
                } else if (onError != null) {
                    onError.accept(MpSqlVisualizerBundle.message("execute.datasource.dialectMismatch",
                            dialectDisplay, names.toString()));
                }
            }
            // M36.3：无数据源时通知 UI 从「执行中」恢复
            // T-FirstExecResultInvisible F1：链就此终结，复位单飞位（否则后续执行被永久排队）
            onSubmission.accept(ExecutionSubmission.BLOCKED);
            if (prepareOwner != null) prepareGate.abort(prepareOwner, ExecutionSubmission.BLOCKED, null);
            if (callback != null) callback.accept(false);
        } else if (runners.size() == 1 && shouldBeChosenIfAlone(runners.get(0)) && !forceChoosePopup) {
            LOG.info("[M36] single runner, run directly");
            chosenRunnerName[0] = getRunnerName(runners.get(0));
            runRunner(project, runners.get(0), !executeAfterPrepare, runnerError,
                    dialectGateRequest != null ? dialectGateRequest.moduleKey() : null);
            if (callback != null) callback.accept(true);
        } else {
            // UI-003（2026-11-04 真机）：**预览默认准备不再弹「选择数据源」模态列表**。
            // 现场：打开 XML 预览即弹 7 源列表、面板右上仍是「未绑定数据源」——与本函数
            // T-DsCover 注释声明的意图（「预览默认准备静默」）相反。判据收口在 PreviewPreparePick。
            //
            // master 侧只实施 A 方案（dev 的「学习绑定静默选源」依赖 ExecBindFallback，master 无
            // 该文件）：走到本分支的预览准备必然是「多源且无记忆」——last-used 静默命中与单源
            // 直选已在本分支之前各自建链（allowsSilentLastUsed / shouldBeChosenIfAlone）。
            if (!PreviewPreparePick.shouldPopup(executeAfterPrepare, forceChoose, forceChoosePopup)) {
                LOG.info("[UI-003] preview prepare: no unique target among " + runners.size()
                        + " runners — stay unbound, wait for explicit execute");
                // 不弹窗、不建链、不投递 onError（面板保持「未绑定」灰字）。
                // 单飞门**必须结算**：不结算会让下一次执行排队到 60s 超时（门持有链不复位）。
                if (prepareOwner != null) prepareGate.finishPrepare(prepareOwner);
                if (callback != null) callback.accept(false);
                return;
            }
            LOG.info("[M36] show popup with " + runners.size() + " runners");
            prepareGate.beginInteraction(prepareOwner);
            showRunnerPopup(project, runners, runner -> {
                prepareGate.endInteraction(prepareOwner);
                if (!isPrepareActive.get()) {
                    // T-DialectGatePassDeadChain：用户已选源但本链已被替代——结算门，别让它悬挂。
                    DataSourceSelector.abortPrepareGate(prepareOwner, MpSqlVisualizerBundle.message("execute.prepare.superseded"), LOG);
                    return;
                }
                LOG.info("[M36] popup selected: " + (runner != null ? getRunnerName(runner) : "null"));
                if (!executeAfterPrepare && runner != null) {
                    rememberRunnerName(project, getRunnerName(runner),
                            dialectGateRequest != null ? dialectGateRequest.moduleKey() : null);
                }
                if (runner != null) chosenRunnerName[0] = getRunnerName(runner);
                if (callback != null) callback.accept(runner != null);
                // T-FirstExecResultInvisible F1：用户取消弹窗 = 链就此终结，复位单飞位
                if (runner == null) {
                    if (prepareOwner != null) prepareGate.abort(prepareOwner, ExecutionSubmission.CANCELLED, null);
                    onSubmission.accept(ExecutionSubmission.CANCELLED);
                }
                // 弹窗中用户刚做了主动选择，失败仍需模态引导（silent=false）
                if (runner != null) runRunner(project, runner, false, runnerError,
                        dialectGateRequest != null ? dialectGateRequest.moduleKey() : null);
            });
        }
    }


    public static boolean reuseSharedConsole(
            @NotNull Project project,
            @NotNull String sql,
            boolean executeAfterPrepare,
            @Nullable Consumer<JComponent> onConsole,
            @Nullable Consumer<Editor> onEditor,
            @Nullable Consumer<String> onError,
            @Nullable Consumer<Boolean> callback,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            boolean wholeScriptExec) {
        return reuseSharedConsole(project, sql, executeAfterPrepare, onConsole, onEditor, onError, callback,
                onErrorRich, wholeScriptExec, null, null, null, null);
    }

    public static boolean reuseSharedConsole(
            @NotNull Project project,
            @NotNull String sql,
            boolean executeAfterPrepare,
            @Nullable Consumer<JComponent> onConsole,
            @Nullable Consumer<Editor> onEditor,
            @Nullable Consumer<String> onError,
            @Nullable Consumer<Boolean> callback,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            boolean wholeScriptExec,
            @Nullable ExecutionDialectGate.Request dialectGateRequest,
            @Nullable Consumer<ExecutionDialectGate.Verdict> onDialectGate,
            @Nullable Consumer<ExecutionSubmission> onSubmission,
            @Nullable QueuedExecuteIntent prepareOwner) {
        return reuseSharedConsole(project, sql, executeAfterPrepare, onConsole, onEditor, onError, callback,
                onErrorRich, wholeScriptExec, dialectGateRequest, onDialectGate, onSubmission, prepareOwner,
                null, null);
    }

    /**
     * @param moduleKey    T-ConsoleBind：本次预览的模块键（无身份目标时保留旧项目级名字判定的记忆来源）。
     * @param intendedDsId T-ConsoleBind：本次预览的绑定目标数据源 UUID（null = 无可信目标 → 旧名字判定）。
     */
    public static boolean reuseSharedConsole(
            @NotNull Project project,
            @NotNull String sql,
            boolean executeAfterPrepare,
            @Nullable Consumer<JComponent> onConsole,
            @Nullable Consumer<Editor> onEditor,
            @Nullable Consumer<String> onError,
            @Nullable Consumer<Boolean> callback,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            boolean wholeScriptExec,
            @Nullable ExecutionDialectGate.Request dialectGateRequest,
            @Nullable Consumer<ExecutionDialectGate.Verdict> onDialectGate,
            @Nullable Consumer<ExecutionSubmission> onSubmission,
            @Nullable QueuedExecuteIntent prepareOwner,
            @Nullable String moduleKey,
            @Nullable String intendedDsId) {
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        Object console = sharedConsole;
        if (console == null) return false;
        Editor editor = sharedEditor;
        if (editor == null) return false;
        JComponent top = sharedTopBlock;
        if (top == null) return false;
        String dsName = sharedDataSourceName;
        if (dsName == null) return false;
        Object scriptModel = sharedScriptModel;
        if (scriptModel == null) return false;
        Object execOption = sharedExecOption;
        if (execOption == null) return false;
        // T-ConsoleBind：复用身份判定——有预览目标时必须「当前实际绑定」同一数据源；
        // 此前只比「记忆名 == 建缓存记录名」两个字符串，控制台被任何路径重绑（native 切换/
        // 被钉源翻转）后照旧放行，执行落在旧库（20261028 录制现场实证）。
        String liveDsId = consoleDataSourceId(console);
        if (!ExecFileBinding.resolveSharedConsoleReuse(intendedDsId, liveDsId,
                lastUsedRunner(project, moduleKey).displayName(), dsName)) {
            LOG.info("[T-ConsoleBind] shared console reuse rejected (intended=" + intendedDsId
                    + ", live=" + liveDsId + ", recorded=" + dsName + ") - drop session, rebuild on intended source");
            // 共享控制台已证伪（绑在别的数据源上）——弃缓存；不清 last-used 记忆
            //（记忆可能是对的，错的是控制台；由后续全链按目标重建并覆盖记忆）。
            dropSharedConsole();
            return false;
        }

        executionGeneration++;
        boolean valid;
        try {
            Object isValid = console.getClass().getMethod("isValid").invoke(console);
            valid = Boolean.TRUE.equals(isValid) && !editor.isDisposed();
        } catch (Throwable ignored) {
            valid = false;
        }
        // T-SI-01：复用身份 fail-closed——复用判定从「显示名相等 + isValid」升级为「显示名相等 +
        // isValid + 三分量探测的 dsInFacade 分量」（复用 attach 路径既有探测，不重造）。复用是
        // 低频路径，探测是内存级反查（DbPsiFacade.findDataSource），成本可接受。
        // 身份被拒时弃共享会话并清 last-used 记忆——旧实现只丢会话不清记忆，下一轮仍会按显示名
        // 静默命中（同名数据源场景直接钉错库），与 attach 路径同规：身份不可信即弃，不猜。
        ConsoleValidity identity = probeConsoleValidity(console, project, LOG);
        if (!valid || !reuseIdentityAccepted(identity)) {
            LOG.warn("[M36] shared console identity rejected (ds=" + dsName + ", isValid=" + valid + ", " + identity + "), drop session");
            dropSharedConsole();
            if (identity != null && Boolean.FALSE.equals(identity.dsInFacade)) {
                forgetLastRunner(project, dialectGateRequest != null ? dialectGateRequest.moduleKey() : null);
            }
            return false;
        }
        try {
            // T-UserFreezeTriage：与仓内其余写点同规——内容已一致就不开写命令（每次写都要抢写锁，
            // 外部长读锁在场时这笔白等会被用户读成「插件卡住」）。
            if (!editor.getDocument().getText().equals(sql)) {
                WriteCommandAction.runWriteCommandAction(project, () -> {
                    editor.getDocument().setText(sql);
                });
            }
        } catch (Throwable ignored) {
            // ignore
        }
        Object refreshedModel = scriptModel;
        try {
            Object consoleVf = console.getClass().getMethod("getVirtualFile").invoke(console);
            if (consoleVf instanceof VirtualFile) {
                VirtualFile cvf = (VirtualFile) consoleVf;
                WriteAction.run(() -> {
                    // T-ExecDocSync2 F1：同步收口为 writeVfTextViaDocument（T-EC-01 语义超集：
                    // setText-if-differ + commit + saveDocument；fileDoc==null 走 setBinaryContent）。
                    // 原实现只 commit 不落盘——console document 即 exec 文件 document（attachConsole
                    // 挂载点同文件），滞留「已修改未保存」+ 窗口期任意外部改盘 + VFS refresh =
                    // File Cache Conflict 弹窗（第四轮根因 G2，开发计划 §1.2）
                    writeVfTextViaDocument(project, cvf, sql);
                });
                // T-ConsoleDbContext B：复用链同样对齐库上下文（控制台可能来自别的库记忆）
                LOG.info("[M36] shared console db-context: " + ExecConsoleContext.alignToDataSourceDatabase(console));
                final Object consoleForModel = console;
                final VirtualFile vfForModel = cvf;
                DumbService.getInstance(project).runWhenSmart(() ->
                        // write-safe: 无 document 写（反射替换 DBN script model）
                        ApplicationManager.getApplication().invokeLater(() -> {
                            try {
                                DataSourceSelectorConsoleKt.refreshConsoleModel(project, consoleForModel, vfForModel, LOG);
                            } catch (Throwable e) {
                                LOG.warn("[M36] shared scriptModel refresh (smart) FAILED: " + e.getMessage());
                            }
                        }, ModalityState.any()));
            }
        } catch (Throwable e) {
            LOG.warn("[M36] shared scriptModel vf-sync FAILED (keep cached): " + e.getMessage());
        }
        if (!executeAfterPrepare) {
            clearResultContents(sharedUi, LOG);
            DataSourceSelector.clearConsoleHistory(project, console, LOG);
        }
        JComponent liveResult = null;
        try {
            Object c = sharedUi != null ? sharedUi.getClass().getMethod("getComponent").invoke(sharedUi) : null;
            liveResult = c instanceof JComponent ? (JComponent) c : null;
        } catch (Throwable ignored) {
            // ignore
        }
        // ★A49：**无嵌入宿主（onConsole == null）时不重摘 DBN 结果组件**——prepare 侧已 gate，但复用链
        // 若仍 swap 会再次把结果区组件从 DBN 原生宿主摘进我方永不展示的 SplitPane（swapResultIntoPersistentConsole
        // 的强制换入分支会 remove 外部宿主 + 设 bottomComponent）。无宿主时摘取无收益、只扰动 DBN 组件树
        //（详见 shouldComposeEmbedSplitPane 的归因更正：这是排查「网格 0 rows」时顺带发现的收敛，
        // 该现象真因是调用方传了不存在的表名）。无宿主时沿用既有缓存（可能为 null）；有宿主（预览面板
        // 复用）时判据化简后与改前逐字等价，行为不变。
        boolean hasHost = onConsole != null;
        boolean composeNow = shouldComposeEmbedSplitPane(hasHost, liveResult != null);
        JComponent full;
        JComponent sharedFull = sharedFullComponent;
        if (composeNow && liveResult != null) {
            // M36.5.43：swap 助手强制换入（不再返回 null）——结果区从 DBN 宿主摘入本 SplitPane
            full = swapResultIntoPersistentConsole(sharedFull, liveResult, top, LOG);
        } else {
            full = sharedFull;
        }
        if (hasHost && full == null) return false;
        if (liveResult != null) lastLiveResultSwapped = liveResult;
        if (hasHost) sharedFullComponent = full;
        preparedConsole = console;
        preparedEditor = editor;
        preparedScriptModel = refreshedModel != null ? refreshedModel : scriptModel;
        preparedExecOption = execOption;
        sharedScriptModel = refreshedModel != null ? refreshedModel : scriptModel;
        preparedUi = sharedUi;
        preparedTopBlock = top;
        preparedResultComponent = liveResult instanceof JComponent ? (JComponent) liveResult : null;
        if (hasHost) preparedFullComponent = full;
        if (onEditor != null) onEditor.accept(editor);
        if (full != null && onConsole != null) onConsole.accept(full);
        if (!executeAfterPrepare) {
            // write-safe: UI-only（纯 Swing/只读，无文档写）
            if (full instanceof JSplitPane) {
                final JComponent fullX = full;
                // T-FirstExecResultInvisible F3：折叠归口 embedMode——仅 PREVIEW 且结果区无内容才折叠
                //（上方清空失败/竞态下已有内容则保持展开，不吞用户可见的结果）。
                boolean collapse = ConsoleEmbedMode.PREVIEW.shouldCollapseDivider(resultAreaHasContent(sharedUi));
                if (collapse) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        // T-PreviewBottomCollapse：折叠连最小高度一起管；高度未就绪不设（h=0 上算出的
                        // divider=0 会让后续布局把新增高度全给底部）
                        if (fullX.getHeight() > 0) {
                            applyConsoleBottomCollapse((JSplitPane) fullX, true, "reuse-preview");
                        }
                    }, ModalityState.any());
                }
            }
        }
        pendingOnConsole = onConsole;
        DataSourceSelectorConsoleKt.logDataContextCheck(top, console, editor, execOption, LOG);
        clearConsolePrompt(console, LOG);
        LOG.info("[M36] shared console reused (ds=" + dsName + ", execute=" + executeAfterPrepare + ", liveResult=" + (liveResult != null) + ")");
        if (executeAfterPrepare) {
            if (prepareOwner != null && !prepareGate.beginSubmission(prepareOwner)) {
                return true;
            }
            DataSourceSelectorConsoleKt.executeOnConsole(project, console, editor,
                    refreshedModel != null ? refreshedModel : scriptModel, execOption, sharedUi, null, onError,
                    onErrorRich, wholeScriptExec,
                    dialectGateRequest != null ? dialectGateRequest : DataSourceSelector.sharedDialectGateRequest,
                    onDialectGate != null ? onDialectGate : DataSourceSelector.sharedDialectGateCallback,
                    onSubmission);
        }
        if (callback != null) callback.accept(true);
        return true;
    }


    /** M36.5.6：结果区换入监听。 */
    public static void attachResultsHook(
            Object ui,
            JComponent topBlock,
            JComponent resultComponent,
            Object console,
            String sql,
            Logger LOG) {
        if (ui == null || resultComponent == null) return;
        try {
            Object cm = ui.getClass().getMethod("getContentManager").invoke(ui);
            if (!(cm instanceof ContentManager)) return;
            ContentManager contentManager = (ContentManager) cm;
            contentManager.addContentManagerListener(new ContentManagerListener() {
                @Override
                public void contentAdded(@NotNull ContentManagerEvent event) {
                    Content content = event.getContent();
                    String name = content != null ? content.getDisplayName() : null;
                    if (name == null) return;
                    LOG.info("[M36] contentAdded: " + name);
                    if (name.equalsIgnoreCase("Output") || name.equalsIgnoreCase("输出")) return;
                    // T-ExplainFirstNative：空名占位（DBN 先 add 后改名）换入必然过早——网格未构建，
                    // 交由 startResultTabRetry 在改名后 select+换入
                    if (name.isBlank()) return;
                    Consumer<JComponent> callback = pendingOnConsole;
                    if (callback == null) {
                        LOG.info("[M36] contentAdded swap-in SKIPPED (pendingOnConsole=null)");
                        return;
                    }
                    // T-ResultAreaFlicker T4：**不在 DBN 的 ContentManagerListener 事件内同步换入**——
                    // 旧实现同步调 swapResultIntoPersistentConsole（在事件里摘/挂组件，重入 DBN 的
                    // 内容树），与回收守卫、600ms 拍的换入三路互踩。改为 invokeLater + 协调器单飞：
                    // 同拍内的重复 contentAdded（DBN 先 add 空名占位再改名）合并为一次换入。
                    LOG.info("[M36][ResultFlicker] swap tick=contentAdded name=" + name);
                    ResultReclaimCoordinator.requestSwap("contentAdded", LOG, () -> {
                        // 换入时重新取结果区组件——RunnerLayoutUi 可能在面板分离/重挂后重建组件，
                        // prepare 时捕获的引用可能已非当前展示实例（M36.5.5 复用面板空显示的疑因）。
                        JComponent liveResult = null;
                        try {
                            Object c = ui.getClass().getMethod("getComponent").invoke(ui);
                            liveResult = c instanceof JComponent ? (JComponent) c : null;
                        } catch (Throwable ignored) {
                            // ignore
                        }
                        if (liveResult == null) liveResult = resultComponent;
                        boolean instanceChanged = liveResult != lastLiveResultSwapped;
                        lastLiveResultSwapped = liveResult;
                        // M36.5.41-A4：持久整控台原位换底（不重建 SplitPane，身份稳定）；持久容器
                        // 缺失时 swap 助手回退 buildConsoleSplitPane（feature flag，可回退旧路径）。
                        JComponent full = swapResultIntoPersistentConsole(
                                sharedFullComponent != null ? sharedFullComponent : preparedFullComponent,
                                liveResult, topBlock, LOG);
                        preparedFullComponent = full;
                        sharedFullComponent = full;
                        sharedTopBlock = topBlock;
                        LOG.info("[M36][ResultFlicker] swap tick=contentAdded name=" + name
                                + " instanceChanged=" + instanceChanged + " namesChanged=true reclaimed=false"
                                + " result=" + System.identityHashCode(liveResult));
                        LOG.info("[M36] contentAdded swap-in dispatched (name=" + name + ", rebuilt=true)");
                        ApplicationManager.getApplication().invokeLater(() -> {
                            try {
                                callback.accept(full);
                            } catch (Throwable ex) {
                                LOG.warn("[M36] contentAdded swap-in FAILED: " + ex.getClass().getSimpleName() + ": " + ex.getMessage(), ex);
                            }
                            // M36.5.25c：换入后重写 SQL 到 console document——topBlock reparent 到新
                            // SplitPane 后 editor 内容可能被清空（图1 SQL 区域空白根因），用**当前** SQL
                            // 文本写回 console document 保证编辑器显示完整 SQL。
                            // M36.5.56 修复：原实现用 attachResultsHook 捕获的**准备时 sql 快照**
                            // 重写——用户执行新 SQL 后 contentAdded 触发时用它覆盖，导致 SQL 回退
                            // 成上一个（日志实证：执行 417 后 `console doc rewritten (len=183)`，SQL
                            // 变回 183）。改用**当前编辑器文档文本**（用户当前 SQL），不再用过期快照。
                            try {
                                Editor ed = (sharedEditor != null ? sharedEditor : preparedEditor);
                                String currentSql = (ed != null && ed.getDocument().getText() != null && !ed.getDocument().getText().isBlank())
                                        ? ed.getDocument().getText() : sql;
                                Object consoleDoc = console.getClass().getMethod("getDocument").invoke(console);
                                if (consoleDoc instanceof Document) {
                                    Document cd = (Document) consoleDoc;
                                    if (!cd.getText().equals(currentSql)) {
                                        Project proj = null;
                                        try {
                                            Object p = console.getClass().getMethod("getProject").invoke(console);
                                            proj = p instanceof Project ? (Project) p : null;
                                        } catch (Throwable ignored) {
                                            // ignore
                                        }
                                        if (proj == null) return;
                                        final Project fProj = proj;
                                        final String fSql = currentSql;
                                        WriteCommandAction.runWriteCommandAction(fProj, () -> {
                                            cd.setText(fSql);
                                            // T-ExecDocSync2 F3：同临界区落盘——console document 即 exec 文件
                                            // document（attachConsole 挂载点），只 setText 不落盘滞留
                                            // 「已修改未保存」窗口（第四轮根因 G4，开发计划 §1.2）。
                                            // 落盘失败不回滚改写本身（显示优先），仅记录
                                            try {
                                                Object p = console.getClass().getMethod("getProject").invoke(console);
                                                Project p2 = p instanceof Project ? (Project) p : null;
                                                if (p2 != null) {
                                                    PsiDocumentManager.getInstance(p2).commitDocument(cd);
                                                    FileDocumentManager.getInstance().saveDocument(cd);
                                                }
                                            } catch (Throwable e2) {
                                                LOG.warn("[M36] contentAdded post-rewrite save FAILED: " + e2.getMessage());
                                            }
                                        });
                                        // 光标移到文档开头（用户体验：能立即看到第一条 SQL）
                                        try {
                                            Editor e2 = Arrays.stream(EditorFactory.getInstance().getEditors(cd)).findFirst().orElse(null);
                                            if (e2 != null) {
                                                e2.getSelectionModel().removeSelection();
                                                e2.getCaretModel().moveToOffset(0);
                                            }
                                        } catch (Throwable ignored) {
                                            // ignore
                                        }
                                        LOG.info("[M36] contentAdded: console doc rewritten (len=" + cd.getTextLength() + ")");
                                    }
                                }
                            } catch (Throwable e) {
                                LOG.warn("[M36] contentAdded rewrite FAILED: " + e.getMessage());
                            }
                            // T-WSC-02：本回调写 console 文档（setText + commitDocument + saveDocument）且用的是
                            // 快照文本、不幂等——必须「投递时即 write-safe」，不能用重投递自愈，故 any() 改
                            // nonModal（any() 恒 write-unsafe，见 DocWriteContext KDoc）。
                        }, ModalityState.nonModal());
                    });
                }
            });
            LOG.info("[M36] results hook attached (contentAdded -> embed results)");
        } catch (Throwable e) {
            LOG.warn("[M36] results hook attach FAILED: " + e.getMessage());
        }
    }


    /**
     * M36.5.70：用 DBN ConsoleView 原生 print API 把文本写入 Output 控制台可视区。
     *
     * <p>T-FatalPassthrough T-FP-02b：{@code public} 供 {@code FatalPassthroughTest} 直测本函数的<b>外层
     * runCatching 边界</b>（同 {@link #execFileContentMatches} / {@link #isExecDocOpenInEditor} 先例）
     * ——私有则行为用例无处注入。</p>
     */
    public static void writeConsoleOutput(Object console, String text, boolean isError) {
        if (console == null || text.isBlank()) return;
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        try {
            Object consoleView = console.getClass().getMethod("getConsoleView").invoke(console);
            if (consoleView == null) { LOG.info("[M36] writeConsoleOutput: consoleView null"); return; }
            Object historyViewer = consoleView.getClass().getMethod("getHistoryViewer").invoke(consoleView);
            if (historyViewer != null) {
                Object doc = historyViewer.getClass().getMethod("getDocument").invoke(historyViewer);
                if (doc instanceof Document) {
                    Document d = (Document) doc;
                    String append = (!d.getText().isEmpty() && !d.getText().endsWith("\n")) ? "\n" : "";
                    try {
                        Project proj = (console instanceof Project) ? (Project) console : null;
                        if (proj == null) {
                            try {
                                Object p = console.getClass().getMethod("getProject").invoke(console);
                                proj = p instanceof Project ? (Project) p : null;
                            } catch (Throwable ignored) {
                                // ignore
                            }
                        }
                        final Project fProj = proj;
                        WriteCommandAction.runWriteCommandAction(fProj, () -> d.insertString(d.getTextLength(), append + text));
                        // 滚到末尾（新输出可见）
                        // write-safe: 无 document 写（反射替换 DBN script model）
                        ApplicationManager.getApplication().invokeLater(() -> {
                            try {
                                Editor ed = Arrays.stream(EditorFactory.getInstance().getEditors(d)).findFirst().orElse(null);
                                if (ed != null) {
                                    ed.getCaretModel().moveToOffset(d.getTextLength());
                                    ed.getScrollingModel().scrollToCaret(com.intellij.openapi.editor.ScrollType.RELATIVE);
                                }
                            } catch (Throwable ignored) {
                                // ignore
                            }
                        }, ModalityState.any());
                        LOG.info("[M36] writeConsoleOutput: appended to history doc len=" + d.getTextLength());
                        return;
                    } catch (Throwable e) {
                        // T-FatalPassthrough T-FP-02：JVM 级致命错误透传（见 util/FatalErrors.kt）——
                        // 本文件是执行链长驻路径，捕获面覆盖 Error：普通异常（含可选能力探测的
                        // ClassNotFoundException）仍走既有降级，VirtualMachineError/LinkageError 不得
                        // 被吞成一条日志后让执行链带病继续。
                        // Java 形态：isFatal 蕴含 Error，显式收窄后 throw（裸 `throw e` 在 try 含受检异常时
                        // 因精确重抛分析要求方法声明该受检异常而不可编译；语义与原对象逐字一致，不包装）。
                        if (FatalErrors.isFatal(e)) throw (Error) e;
                        LOG.info("[M36] writeConsoleOutput doc-append FAILED: " + e.getMessage());
                    }
                }
            }
            Class<?> contentClass = null;
            try {
                contentClass = Class.forName("com.intellij.execution.ui.ConsoleViewContentType");
            } catch (Throwable ignored) {
                // ignore
            }
            if (contentClass != null) {
                Object ct;
                try {
                    String fieldName = isError ? "ERROR_OUTPUT" : "NORMAL_OUTPUT";
                    ct = contentClass.getField(fieldName).get(null);
                } catch (Throwable e) {
                    if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
                    ct = Arrays.stream(contentClass.getFields()).findFirst().map(f -> {
                        try { return f.get(null); } catch (Throwable ignored) { return null; }
                    }).orElse(null);
                }
                Method print = Arrays.stream(consoleView.getClass().getMethods())
                        .filter(m -> m.getName().equals("print") && m.getParameterCount() >= 2
                                && m.getParameterTypes()[0] == String.class)
                        .findFirst().orElse(null);
                if (ct != null && print != null) {
                    print.invoke(consoleView, text, ct);
                    LOG.info("[M36] writeConsoleOutput: ConsoleView.print ok");
                    return;
                } else {
                    LOG.info("[M36] writeConsoleOutput: ct=" + (ct != null) + " print=" + (print != null));
                }
            } else {
                LOG.info("[M36] writeConsoleOutput: ConsoleViewContentType class not found");
            }
        } catch (Throwable e) {
            // T-FatalPassthrough T-FP-02b（独立复核阻断 1 修正）：本函数的 runCatching 包住上面两处
            // fatal 透传（doc-append 捕获块 / ConsoleViewContentType 字段回退捕获块）——在此把 fatal
            // 吞成一行 INFO 等于透传无效（改前实测：fatal 被转成 "[M36] writeConsoleOutput FAILED: …"
            // 后执行链带病继续，正是上面捕获块注释声称的反面）。反射链先解包 InvocationTargetException
            // 再判（同本文件原生执行链 :2604-2607 形态；只判外层会漏判目标方法抛出的 fatal）。
            // 非 fatal 路径行为逐字节不变：仍只记原 INFO 行，函数返回 void、调用方（EDT 排出的
            // writeConsoleOutput + onError 回调）行为不变；fatal 则透传到平台 EDT 处理器记录现场。
            Throwable cause = (e instanceof InvocationTargetException) ? ((InvocationTargetException) e).getTargetException() : e;
            if (FatalErrors.isFatal(cause)) throw (Error) cause;
            LOG.info("[M36] writeConsoleOutput FAILED: " + e.getMessage());
        }
    }

    /** isError 缺省重载（Kotlin 默认参数 {@code isError = false} 的缺省形态）。 */
    public static void writeConsoleOutput(Object console, String text) {
        writeConsoleOutput(console, text, false);
    }


    /** M36.5.60：运行时组件边界取证。 */
    public static void dumpSplitBounds(JSplitPane sp, Logger log) {
        // T-Perf-13：取证 dump 降 debug 门控（非 debug 模式零开销）
        if (!log.isDebugEnabled()) return;
        try {
            java.util.function.Function<Component, String> b = c -> {
                if (c == null) return "null";
                return c.getClass().getSimpleName() + "@" + System.identityHashCode(c) + " bounds=" + c.getBounds()
                        + " pref=" + c.getPreferredSize() + " min=" + c.getMinimumSize() + " max=" + c.getMaximumSize();
            };
            log.info("[M36][BOUNDS] sp=" + b.apply(sp) + " divider=" + sp.getDividerLocation());
            log.info("[M36][BOUNDS]   top=" + b.apply(sp.getTopComponent()));
            Container top = sp.getTopComponent() instanceof Container ? (Container) sp.getTopComponent() : null;
            if (top != null) {
                Component[] tc = top.getComponents();
                for (int i = 0; i < tc.length; i++) {
                    log.info("[M36][BOUNDS]   top.child[" + i + "]=" + b.apply(tc[i]));
                    if (tc[i] instanceof Container) {
                        Component[] dc = ((Container) tc[i]).getComponents();
                        for (int j = 0; j < dc.length; j++) {
                            log.info("[M36][BOUNDS]   top.child[" + i + "].child[" + j + "]=" + b.apply(dc[j]));
                            if (dc[j] instanceof Container) {
                                Component[] ec = ((Container) dc[j]).getComponents();
                                for (int k = 0; k < ec.length; k++) {
                                    log.info("[M36][BOUNDS]   top.child[" + i + "].child[" + j + "].child[" + k + "]=" + b.apply(ec[k]));
                                    if (ec[k] instanceof JScrollPane) {
                                        JScrollPane sp2 = (JScrollPane) ec[k];
                                        log.info("[M36][BOUNDS]     scrollpane viewport=" + (sp2.getViewport() != null
                                                ? b.apply(sp2.getViewport()) + " vsbV=" + (sp2.getVerticalScrollBar() != null && sp2.getVerticalScrollBar().isVisible())
                                                : "null"));
                                    }
                                }
                            }
                        }
                    }
                }
            }
            log.info("[M36][BOUNDS]   bottom=" + b.apply(sp.getBottomComponent()));
            Container bottom = sp.getBottomComponent() instanceof Container ? (Container) sp.getBottomComponent() : null;
            if (bottom != null) {
                Component[] bc = bottom.getComponents();
                for (int i = 0; i < bc.length; i++) {
                    log.info("[M36][BOUNDS]   bottom.child[" + i + "]=" + b.apply(bc[i]));
                    if (bc[i] instanceof Container) {
                        Component[] dc = ((Container) bc[i]).getComponents();
                        for (int j = 0; j < dc.length; j++) dumpDeep(dc[j], 2, "bottom.child[" + i + "].child[" + j + "]", log);
                    }
                }
            }
            if (bottom != null) scanTextViews(bottom, "bottom", log);
        } catch (Throwable e) {
            log.info("[M36][BOUNDS] dump failed: " + e.getMessage());
        }
    }

    public static void dumpDeep(Component c, int depth, String path, Logger log) {
        if (c == null || depth > 12) return;
        String extra = c instanceof JSplitPane ? " div=" + ((JSplitPane) c).getDividerLocation() + " split(" + ((JSplitPane) c).getOrientation() + ")" : "";
        log.info("[M36][BOUNDS]   " + path + "=" + c.getClass().getSimpleName() + "@" + System.identityHashCode(c) + " bounds=" + c.getBounds() + extra);
        if (c instanceof Container) {
            int idx = 0;
            for (Component d : ((Container) c).getComponents()) {
                dumpDeep(d, depth + 1, path + ".child[" + idx + "]", log);
                idx++;
            }
        }
    }

    public static void scanTextViews(Component c, String path, Logger log) {
        if (c == null) return;
        String cls = c.getClass().getName();
        if (c instanceof JScrollPane || cls.contains("ConsoleView") || cls.contains("EditorImpl") || c instanceof javax.swing.text.JTextComponent) {
            log.info("[M36][BOUNDS][TEXT] " + path + " " + cls.substring(cls.lastIndexOf('.') + 1) + " bounds=" + c.getBounds() + " pref=" + c.getPreferredSize());
            if (c instanceof JScrollPane) {
                JScrollPane jsp = (JScrollPane) c;
                log.info("[M36][BOUNDS][TEXT]   viewport=" + (jsp.getViewport() != null ? jsp.getViewport().getBounds().toString() : "null")
                        + " vsbV=" + (jsp.getVerticalScrollBar() != null && jsp.getVerticalScrollBar().isVisible()));
                if (jsp.getViewport() != null) scanTextViews(jsp.getViewport().getView(), path + ".view", log);
            }
        }
        if (c instanceof Container) {
            int idx = 0;
            for (Component d : ((Container) c).getComponents()) {
                scanTextViews(d, path + ".child[" + idx + "]", log);
                idx++;
            }
        }
    }


    /** M36.5.22：真实提交后的统一收尾。（T-ExecSilentNoop：dsName/demotedOverride 供提示三分流与去重） */
    public static void afterSubmitted(
            @NotNull Project project,
            Object ui,
            Object console,
            @Nullable Consumer<JComponent> onResultsReady,
            @Nullable Consumer<String> onError,
            Logger LOG,
            String dsName,
            boolean demotedOverride,
            @Nullable String sqlText,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich) {
        afterSubmitted(project, ui, console, onResultsReady, onError, LOG, dsName, demotedOverride, sqlText,
                onErrorRich, null);
    }

    public static void afterSubmitted(
            @NotNull Project project,
            Object ui,
            Object console,
            @Nullable Consumer<JComponent> onResultsReady,
            @Nullable Consumer<String> onError,
            Logger LOG,
            String dsName,
            boolean demotedOverride,
            @Nullable String sqlText,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            @Nullable Consumer<ExecutionSubmission> onSubmission) {
        afterSubmitted(project, ui, console, onResultsReady, onError, LOG, dsName, demotedOverride, sqlText,
                onErrorRich, onSubmission, null);
    }

    /** 全参 + 中性信息通道（T8）：穿层至 startResultTabRetry 的完成证据分流。 */
    public static void afterSubmitted(
            @NotNull Project project,
            Object ui,
            Object console,
            @Nullable Consumer<JComponent> onResultsReady,
            @Nullable Consumer<String> onError,
            Logger LOG,
            String dsName,
            boolean demotedOverride,
            @Nullable String sqlText,
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            @Nullable Consumer<ExecutionSubmission> onSubmission,
            @Nullable Consumer<String> onInfo) {
        if (onSubmission != null) onSubmission.accept(ExecutionSubmission.SUBMITTED);
        swapGeneration++;
        // write-safe: UI-only（纯 Swing/只读，无文档写）
        ApplicationManager.getApplication().invokeLater(() -> {
            List<Content> pre = resultContents(ui);
            Set<String> preExistingNames = pre.stream().map(Content::getDisplayName).collect(Collectors.toSet());
            LOG.info("[M36] result watch started (pre-existing-names=" + preExistingNames + ", ids=" + pre.stream().map(System::identityHashCode).toList() + ")");
            // ★A49 取证：提交时刻结果区组件的**宿主**——判「有没有被摘走」的决定性读数（无论本拍是否
            // 发生 swap 都打）。`parent` 全类名是判别力所在：`…ServiceViewComponentWrapper` = 仍在 DBN
            // 原生宿主（未摘）；`…buildConsoleSplitPane$1` = 已在我方容器（摘了）。
            try {
                JComponent liveNow = null;
                try {
                    Object c = ui != null ? ui.getClass().getMethod("getComponent").invoke(ui) : null;
                    liveNow = c instanceof JComponent ? (JComponent) c : null;
                } catch (Throwable ignored) {
                    // getOrNull 语义
                }
                JComponent mySp = sharedFullComponent != null ? sharedFullComponent : preparedFullComponent;
                Component myBottom = mySp instanceof JSplitPane ? ((JSplitPane) mySp).getBottomComponent() : null;
                Object viewShowing;
                try {
                    Object v = console.getClass().getMethod("getView").invoke(console);
                    viewShowing = v != null ? v.getClass().getMethod("isShowing").invoke(v) : null;
                } catch (Throwable ignored) {
                    viewShowing = null; // getOrNull 语义
                }
                LOG.info("[M36][A49] result host at submit: parent="
                        + (liveNow != null && liveNow.getParent() != null ? liveNow.getParent().getClass().getName() : "null")
                        + ", mySplitBottom=" + (myBottom != null ? myBottom.getClass().getName() : "null")
                        + ", stolen=" + (liveNow != null && mySp != null && liveNow == myBottom && liveNow.getParent() == mySp)
                        + ", viewShowing=" + viewShowing);
            } catch (Throwable t) {
                if (FatalErrors.isFatal(t)) throw (Error) t; // T-FP-02：fatal 透传
                // 取证失败只略过（runCatching 语义）
            }
            if (ui != null && onError != null) {
                final Object uiForWatch = ui;
                final Consumer<String> hintOnError = onError;
                final Object consoleForWatch = console;
                Timer watch = new Timer(8000, null);
                watch.addActionListener(e -> {
                    watch.stop();
                    boolean newTab = resultContents(uiForWatch).stream().anyMatch(c ->
                            c.getDisplayName() != null && !c.getDisplayName().isBlank()
                                    && !preExistingNames.contains(c.getDisplayName()));
                    boolean namespaceOk;
                    try {
                        Object ns = consoleForWatch.getClass().getMethod("getCurrentNamespace").invoke(consoleForWatch);
                        namespaceOk = ns != null && !ns.toString().isBlank();
                    } catch (Throwable ignored) {
                        namespaceOk = true;
                    }
                    if (!newTab && !namespaceOk) {
                        // T-ExecSilentNoop：提交后 8s 回执——namespace 都出来了说明连接<b>已建立</b>、
                        // 探针显示未提交（freshModel 回落）则归因"未提交"而非凭据；否则才落到
                        // 凭据/驱动。与 40 拍窗口共用 executionHintReported 去重，同次执行只报一次。
                        if (!executionHintReported) {
                            executionHintReported = true;
                            String hint = demotedOverride
                                    ? MpSqlVisualizerBundle.message("execute.notSubmitted.hint", dsName != null ? dsName : "")
                                    : MpSqlVisualizerBundle.message("execute.credential.hint");
                            LOG.info("[M36] no NEW result tab AND no namespace within 8s (newTab=" + newTab + ", namespaceOk=" + namespaceOk
                                    + ", demotedOverride=" + demotedOverride + ") - hint=" + (demotedOverride ? "notSubmitted" : "credential"));
                            hintOnError.accept(hint);
                        }
                    } else {
                        LOG.info("[M36] result/layout OK within 8s (newTab=" + newTab + ", namespaceOk=" + namespaceOk + ") - no hint");
                    }
                });
                watch.setRepeats(false);
                watch.start();
            }
            if (onResultsReady != null) {
                JComponent top = preparedTopBlock;
                JComponent liveResult = null;
                try {
                    Object c = ui != null ? ui.getClass().getMethod("getComponent").invoke(ui) : null;
                    liveResult = c instanceof JComponent ? (JComponent) c : null;
                } catch (Throwable ignored) {
                    // ignore
                }
                if (liveResult == null) liveResult = preparedResultComponent;
                if (top != null && liveResult != null) {
                    JComponent full = swapResultIntoPersistentConsole(preparedFullComponent, liveResult, top, LOG);
                    onResultsReady.accept(full);
                    clearConsolePrompt(console, LOG);
                }
            }
            if (ui != null) {
                Set<String> names = preExistingNames;
                startResultTabRetry(project, ui, onError, names, swapGeneration, dsName, demotedOverride, sqlText,
                        onErrorRich, onInfo);
            }
        }, ModalityState.any());
    }


    /**
     * ★A48：结果换入判定（纯函数，{@link #refreshResultsComponent} 每拍调用）——在既有三条判据
     * （强制首换 / 组件实例变化 / 结果页签名称集合变化）之外补**第四判据：已换入组件被 DBN 挂回原生宿主**。
     *
     * <p>根因（M36.5.43 沙盒实证，见 {@link #swapResultIntoPersistentConsole} KDoc）：DBN 结果区组件的
     * 「长期老家」是 {@code ServiceViewComponentWrapper}，DBN 在**本次提交新建结果页签**时会把它重新
     * 挂回该宿主（同一实例，仅 parent 变）。原判据只比较**组件身份**（live !== lastLiveResultSwapped）
     * 与**页签名称集合**——re-parent 两者都不变，判据恒 false，SplitPane 底部因此滞留空组件，
     * 结果只落在 IDE 底部原生控制台（用户实证「同一会话第一次点执行预览窗内看不到结果，再点一次
     * 才有」）。复用旧页签路径不新建内容、不触发挂父，故不中招——与两次执行日志对照一致
     * （newTab=true 坏 / newTab=false 好）。M36.5.43 声称的「被 DBN 抢走则下拍换回」正是该判据，
     * 但身份去重把它短路成了**一次性换入**。</p>
     *
     * @param host        持久整控台 SplitPane（换入目标；非分栏形态传 null）
     * @param hostBottom  host 当前底部组件
     * @param live        本拍从 {@code ui.getComponent()} 取到的结果组件
     * @param lastSwapped 上一次换入的组件（去重基线）
     * @return true = 本拍需要（重新）换入
     */
    public static boolean resultSwapNeeded(
            @Nullable Component host,
            @Nullable Component hostBottom,
            @Nullable Component live,
            @Nullable Component lastSwapped,
            boolean namesChanged,
            boolean forceSwapIn,
            boolean alreadySwapped) {
        if (live == null) return false;
        if (forceSwapIn && !alreadySwapped) return true;
        if (live != lastSwapped) return true;
        if (namesChanged) return true;
        // 第四判据：身份/名称都未变，但组件已不在本 SplitPane 底部（被 DBN 挂回原生宿主）——
        // 身份去重看不见 re-parent，须按「仍在位」判定，幂等重挂回底部。
        // T-ResultAreaFlicker T1：底部现在是常驻底槽 resultHost，「在位」= 组件仍挂在底槽内。
        return host != null && !resultBottomInPlace(host, hostBottom, live);
    }

    /**
     * T-ResultAreaFlicker T1：结果组件是否**在位**（{@link #resultSwapNeeded} 第四判据的判据体）。
     *
     * <p>两种形态（T1 前后）用同一判定：</p>
     * <ul>
     *   <li>T1 形态：底部是常驻底槽 {@code resultHost}（{@link #RESULT_HOST_MARK}），组件仍挂在底槽内即在位；</li>
     *   <li>T1 前形态（旧 SplitPane / 直建 split 的测试）：底部直接挂结果组件，看它是否仍以 {@code host} 为父。</li>
     * </ul>
     */
    public static boolean resultBottomInPlace(
            @Nullable Component host,
            @Nullable Component hostBottom,
            @Nullable Component live) {
        if (live == null) return false;
        if (hostBottom == live) return host != null && live.getParent() == host;
        return hostBottom instanceof Container && ((Container) hostBottom).isAncestorOf(live);
    }

    /**
     * ★A49：是否组我方整控台 SplitPane——即是否允许把 DBN 结果区组件（{@code ui.getComponent()}）摘进
     * 本插件容器（{@link #buildConsoleSplitPane} / {@link #swapResultIntoPersistentConsole}）。**只有存在嵌入宿主
     * （onConsole 回调）时才允许。**
     *
     * <p>无宿主路径（SQL 快捷模板三动作 / 日志转 SQL 的「执行」，二者都走
     * {@code SqlExecutor.execute(onConsole = null)}）只把语句交给**原生 Database 控制台**执行，控制台由
     * DBN 在 IDE 底部 Services 视图自行展示。此时组出来的 SplitPane **永不展示**（{@code onConsole?.invoke}
     * 是 no-op，{@code pendingOnConsole} 也为 null 故 {@link #refreshResultsComponent} 直接早退、无人回收），
     * 摘取结果组件对本路径**无任何收益**，却扰动 DBN 自己的组件树（把结果区组件从原生宿主
     * {@code ServiceViewComponentWrapper} 摘下、再挂进我方容器）——属 ★A48 的**同族现象**（A48 修的是嵌入
     * 路径上「回收判据看不见 re-parent」，本判据消的是无宿主路径上「本就不该摘」）。</p>
     *
     * <p><b>归因更正（2026-10-13）</b>：本判据最初的立项依据是「录制里原生控制台结果网格停在 0 rows」，
     * 后经沙盒控制台 <b>Output 页原文</b>查明该现象真因是**调用方传了不存在的表名**——录制脚本的右键
     * 锚点按单宽估算 CJK 列宽、落到 {@code schema.sql} 注释里的中文词上，动作据其拼出
     * {@code SELECT … FROM 对齐插件测试}，DBN 正确报 {@code [42S02][1146] Table 'mpj_demo.对齐插件测试' doesn't exist}，
     * 网格 0 rows 是该报错的**正常表现**，**与插件行为无关**（锚点 x 610→740 修正后重录一次通过，
     * 网格 4 行）。故本判据是排查该现象时**顺带发现并收敛**的隐患，**不是该现象的修复**；保留理由＝
     * 无宿主路径摘取原生组件无收益、有扰动风险，去掉后更安全。</p>
     *
     * <p>两处组入点（prepare 侧 {@code prepareAfterEditorResolved}、复用侧 {@link #reuseSharedConsole}）同用本判据；
     * 嵌入/预览路径（{@code onConsole != null}）的判据在条件化简后与改前**逐字等价**，行为不变。</p>
     *
     * @param hasEmbedHost       本次准备/执行是否带嵌入宿主回调（{@code onConsole != null}）
     * @param hasResultComponent DBN 结果区组件是否取到（{@code resultComponent}/{@code liveResult} != null）
     * @return true = 组 SplitPane 并换入（有宿主）；false = 不组不摘，保持原生控制台渲染
     */
    public static boolean shouldComposeEmbedSplitPane(boolean hasEmbedHost, boolean hasResultComponent) {
        return hasEmbedHost && hasResultComponent;
    }

    /**
     * T-SqlTemplateUx P2 补：{@link #refreshResultsComponent} 的**组件换入**段是否需要执行——需同时具备
     * 嵌入宿主（{@code pendingOnConsole}）与持久容器（topBlock）。无宿主时摘 DBN 结果组件无收益、
     * 只扰动其组件树（{@link #shouldComposeEmbedSplitPane} 的 A49 口径）。
     *
     * <p><b>错误晚检段不受本判据约束</b>：无嵌入宿主路径（SQL 快捷模板三动作 / 日志转 SQL 的「执行」，
     * 均 {@code SqlExecutor.execute(onConsole = null)}）同样需要执行失败反馈——本函数拆两段正是为此，
     * 详见 {@link #refreshResultsComponent} 的 T-SqlTemplateUx P2 补说明。</p>
     */
    public static boolean refreshSwapEnabled(boolean hasEmbedHost, boolean hasTopBlock) {
        return hasEmbedHost && hasTopBlock;
    }

    /** M36.5.8/M36.5.9/M36.5.13：执行后结果区刷新——限时多次重取。 */
    public static void refreshResultsComponent(Object ui, Logger LOG, boolean forceSwapIn, int generation,
                                                @Nullable Consumer<String> onError,
                                                @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
                                                @Nullable String sqlText) {
        // T-SqlTemplateUx P2 补（真机 2026-10-13 录制实录）：本函数是「结果页签已出现、错误晚到」的
        // **唯一**晚检通道（startResultTabRetry 一旦找到结果 Tab 即停、不再扫错误）。此前首行以
        // `pendingOnConsole` 非空判定整体早退，把**无嵌入宿主**路径（SQL 快捷模板三动作 / 日志转 SQL
        // 的「执行」，均 SqlExecutor.execute(onConsole = null)）一并挡在门外——DBN 错误晚于结果页签写入
        // history 时无人检测，执行失败对用户完全静默（画面只剩控制台报错 + 0 rows）。故拆两段：
        // **错误晚检恒跑**（与宿主无关）；**组件换入**用 refreshSwapEnabled 收窄（无宿主不摘 DBN 组件，A49 口径）。
        Consumer<JComponent> callback = pendingOnConsole;
        JComponent top = sharedTopBlock != null ? sharedTopBlock : preparedTopBlock;
        boolean swapEnabled = refreshSwapEnabled(callback != null, top != null);
        Object shared = sharedConsole;
        final int[] ticks = {0};
        final boolean[] swapped = {false};
        // T-ExplainFirstNative：结果 Tab 名称集合逐拍快照——集合变化（空名占位改名/新 Tab 出现）
        // 说明结果内容更新，即使组件实例未变也要补一次换入重绘（首点网格晚于换入构建的兜底）
        @SuppressWarnings("unchecked")
        final Set<String>[] lastResultNames = new Set[1];
        Timer timer = new Timer(600, null);
        timer.addActionListener(e -> {
            ticks[0]++;
            if (generation != swapGeneration) {
                timer.stop();
                LOG.info("[M36] results refresh cancelled (generation " + generation + " != " + swapGeneration + ")");
                return;
            }
            // T-ExplainConsoleFirst W7：本函数没有 project 参数（结果区刷新的通用组件），
            // 故不传升格所需的工程上下文——跨源列证据在另两处（早检 / 超时兜底）生效。
            String err = extractConsoleError(shared != null ? shared : preparedConsole, LOG, sqlText);
            if (err != null && !err.equals(lastReportedError)) {
                timer.stop();
                lastReportedError = err;
                LOG.info("[M36] refresh console error detected (tick=" + ticks[0] + "): " + (err.length() > 120 ? err.substring(0, 120) : err));
                // T-WSC-02：writeConsoleOutput 内部是文档写（runWriteCommandAction + insertString），
                // 且上游是 Swing Timer 拍（Timer 活动同样非用户活动）——必须 write-safe 模态投递，
                // any() 恒 write-unsafe（见 DocWriteContext KDoc）。
                final String fErr = err;
                ApplicationManager.getApplication().invokeLater(() -> {
                    writeConsoleOutput(shared != null ? shared : preparedConsole, EXEC_FAILURE_ECHO_PREFIX + " " + fErr + "\n", true);
                    // T-ELU-01/03：语句级错误同 startResultTabRetry 的早检路径——走富通道收口
                    deliverError(onErrorRich, onError, null, fErr, sqlText != null ? sqlText.length() : null);
                }, ModalityState.nonModal());
                return;
            }
            if (shared != null) clearConsolePrompt(shared, LOG);
            Set<String> names = resultContents(ui).stream().map(Content::getDisplayName).collect(Collectors.toSet());
            boolean namesChanged = lastResultNames[0] != null && !names.equals(lastResultNames[0]);
            lastResultNames[0] = names;
            JComponent live = null;
            try {
                Object c = ui.getClass().getMethod("getComponent").invoke(ui);
                live = c instanceof JComponent ? (JComponent) c : null;
            } catch (Throwable ignored) {
                // ignore
            }
            // ★A48：第四判据（re-parent 回收）参与换入决策——详见 resultSwapNeeded KDoc。
            JComponent host = sharedFullComponent;
            boolean instanceChanged = live != lastLiveResultSwapped;
            boolean shouldSwap = resultSwapNeeded(
                    host,
                    host instanceof JSplitPane ? ((JSplitPane) host).getBottomComponent() : null,
                    live,
                    lastLiveResultSwapped,
                    namesChanged,
                    forceSwapIn,
                    swapped[0]);
            // 仅第四判据为真 = 身份与名称都没变、组件被 DBN 挂回原生宿主 → 本拍是「回收重挂」
            boolean reclaimed = shouldSwap && !(forceSwapIn && !swapped[0]) && !instanceChanged && !namesChanged;
            // 无宿主（swapEnabled=false）时不做换入——错误晚检已在上方独立完成
            if (swapEnabled && top != null && shouldSwap && live != null) {
                // M36.5.41-A4：持久整控台原位换底（不重建 SplitPane，身份稳定）；
                // M36.5.43：swap 助手不再返回 null（强制换入），持久容器缺失时回退
                // buildConsoleSplitPane（feature flag）。
                // T-ResultAreaFlicker T2：换入收口到协调器（单飞）——与 `contentAdded`（T4）同入口，
                // 两路在 DBN 建结果页签的同一拍里都会触发，旧实现各自同步摘/挂组件。
                final JComponent liveTick = live;
                ResultReclaimCoordinator.requestSwap("refresh", LOG, () -> {
                    // 换入前重取实时结果组件——DBN 可能在排队期间又换了实例
                    JComponent liveNow = null;
                    try {
                        Object c = ui.getClass().getMethod("getComponent").invoke(ui);
                        liveNow = c instanceof JComponent ? (JComponent) c : null;
                    } catch (Throwable ignored) {
                        // ignore
                    }
                    if (liveNow == null) liveNow = liveTick;
                    JComponent full = swapResultIntoPersistentConsole(sharedFullComponent, liveNow, top, LOG);
                    boolean changed = liveNow != lastLiveResultSwapped;
                    swapped[0] = true;
                    lastLiveResultSwapped = liveNow;
                    sharedFullComponent = full;
                    preparedFullComponent = full;
                    Consumer<JComponent> cb = pendingOnConsole;
                    if (cb != null) {
                        // Timer 回调已在 EDT，直接换入（模态 pump 中 Timer 照常 fire）
                        cb.accept(full);
                    }
                    LOG.info("[M36] results refreshed (tick=" + ticks[0] + ", forced=" + forceSwapIn + ", instanceChanged=" + changed + ", namesChanged=" + namesChanged + ", reclaimed=" + reclaimed + ", gen=" + generation + ")");
                    LOG.info("[M36][ResultFlicker] swap tick=" + ticks[0] + " instanceChanged=" + changed + " namesChanged=" + namesChanged + " reclaimed=" + reclaimed);
                });
            }
            if (ticks[0] >= 8) {
                timer.stop();
                LOG.info("[M36] results refresh watch finished (ticks=" + ticks[0] + ")");
            }
        });
        timer.start();
    }


    /** M36.5.75：Output 控制台布局替换修复。 */
    public static void installOutputHistoryFillLayout(Component root, Logger log) {
        try {
            JSplitPane sp = root instanceof JSplitPane ? (JSplitPane) root : null;
            Component searchRoot = sp != null ? sp.getBottomComponent() : root;
            if (!(searchRoot instanceof Container)) return;
            Container sr = (Container) searchRoot;
            List<Component> targets = new ArrayList<>();
            findAllOutputs(sr, 0, targets);
            if (targets.isEmpty()) {
                log.debug("[M36][OUTFILL] no output editor (EditorImpl$PanelWithFloatingToolbar) in result area; skip");
                return;
            }
            boolean installedAny = false;
            for (Component t : targets) {
                if (t.getParent() != null && t.getParent().getLayout() instanceof FillTargetLayout) continue;
                List<Container> chain = new ArrayList<>();
                boolean anchored = false;
                Container cur = t.getParent();
                while (cur != null) {
                    chain.add(cur);
                    if (cur.getLayout() != null && cur.getLayout().getClass().getName().contains("EditorMergedHorizontalScrollBarLayout")) {
                        anchored = true;
                        break;
                    }
                    if (cur == searchRoot) break;
                    cur = cur.getParent();
                }
                if (!anchored) {
                    long now = System.currentTimeMillis();
                    if (now - lastOutFillDiagAt > 2000) {
                        lastOutFillDiagAt = now;
                        StringBuilder chainDesc = new StringBuilder();
                        Container p = t.getParent();
                        int lvl = 0;
                        while (p != null && lvl < 10) {
                            chainDesc.append("\n  ↑").append(lvl).append(" ").append(p.getClass().getName())
                                    .append(" layout=").append(p.getLayout() != null ? p.getLayout().getClass().getName() : "null")
                                    .append(" bounds=").append(p.getBounds());
                            if (p == searchRoot) break;
                            p = p.getParent();
                            lvl++;
                        }
                        log.debug("[M36][OUTFILL] EMHSBL panel not found above output editor; ancestors=" + chainDesc);
                    }
                    continue;
                }
                Component child = t;
                for (Container c : chain) {
                    if (c instanceof JScrollPane) {
                        log.debug("[M36][OUTFILL] chain node is JScrollPane (" + c.getClass().getName() + "), keep its layout");
                    } else if (!(c.getLayout() instanceof FillTargetLayout)) {
                        String oldLayout = c.getLayout() != null ? c.getLayout().getClass().getName() : "null";
                        java.awt.Rectangle before = c.getBounds();
                        c.setLayout(new FillTargetLayout(child));
                        c.revalidate();
                        log.debug("[M36][OUTFILL] installed on " + c.getClass().getName() + " (was " + oldLayout + ") target=" + child.getClass().getSimpleName() + " before=" + before);
                        installedAny = true;
                    }
                    child = c;
                }
            }
            if (installedAny) {
                sr.revalidate();
                sr.repaint();
            }
        } catch (Throwable e) {
            log.warn("[M36][OUTFILL] install failed: " + e.getMessage());
        }
    }

    public static void findAllOutputs(Component c, int depth, List<Component> targets) {
        if (targets.size() >= 4 || depth > 24) return;
        if (c.getClass().getName().contains("EditorImpl$PanelWithFloatingToolbar")) {
            targets.add(c);
            return;
        }
        if (c instanceof Container) {
            for (Component d : ((Container) c).getComponents()) findAllOutputs(d, depth + 1, targets);
        }
    }


    /**
     * T-ExecSlowOps-BP：<b>EDT 入口</b>——把 {@link #createTempPsiFile} 的慢段整体挪出 EDT。
     *
     * <p>缺陷实证（2026-11-04 真机 master 包 {@code v2026.11.4-beta.1}，{@code idea.log} 一轮 36 条）：</p>
     * <pre>
     * SqlPreviewDialog.&lt;init&gt; → showResult → prepareDefaultConsole
     *   → SqlExecutor.prepareConsole → DataSourceSelector.prepareConsole
     *     → chooseAndPrepare → createTempPsiFile
     *       → ReadAction.compute { PsiManager.getInstance(project).findFile(vf) }
     *         → FileManagerImpl.findDirectory → ProjectFileIndexImpl.isUnderIgnored
     *           → WorkspaceFileIndexDataImpl.ensureIsUpToDate     ← 慢操作
     * </pre>
     * <p>{@code ReadAction.compute} 只保证读语义、<b>不改变线程</b>——PSI 首次实例化照跑在 EDT 上，平台
     * {@code SlowOperations} 断言必然 SEVERE。冷路径（缓存未命中）三路皆可达：执行 SQL / 执行计划 /
     * 回滚快照都走 {@code prepareConsole → chooseAndPrepare → createTempPsiFile}。</p>
     *
     * <p><b>线程契约</b>：</p>
     * <ul>
     *   <li><b>EDT 调用</b>（生产唯一形态）：立刻返回，慢段在池线程执行，结果经<b>write-safe 投递</b>回到 EDT
     *       交给 {@code onReady}——续接链里的弹窗/内嵌控制台/结果面板动作因此仍全部在 EDT；</li>
     *   <li>非 EDT 调用（防御分支，生产不可达）：慢段在调用线程就地跑（BGT 上合法），<b>回调同样经
     *       write-safe 投递回 EDT</b>——续接链是 UI + 文档写，不能由后台线程承接。</li>
     * </ul>
     *
     * <p><b>写安全</b>：投递模态必须是 {@code ModalityState.nonModal()}，<b>不能用 {@code any()}</b>。
     * {@code TransactionGuardImpl} 构造期只把 {@code nonModal} 登记为 write-safe；{@code any()} 排出的回调不套
     * {@code runWithWritingAllowed}，而续接链 {@code continuePrepareAfterTempFile} 内含文档写（共享控制台
     * {@code editor.document.setText}、控制台文档 {@code setText} + {@code PsiDocumentManager.commitDocument}），
     * 于是每次执行都紧跟一条 {@code SEVERE TransactionGuardImpl … Write-unsafe context}
     * （dev 2026-11-01 真机三连实证；仓内定案见 {@code ExecWriteSafeDispatchGuardTest}）。</p>
     *
     * <p>契约影响：本函数<b>异步</b>——调用方不得在调用返回后立即使用临时文件，必须写在 {@code onReady} 里
     * （{@code chooseAndPrepare} 的后续全链已按此迁入 {@link #continuePrepareAfterTempFile}）。</p>
     *
     * @param onReady 结果回调；null = 建链失败（阶段原因在 {@code lastTempFileFailure}）。EDT 调用时
     *   回调保证在 EDT 上、且处于 write-safe 上下文（可写文档）。
     */
    public static void createTempPsiFileAsync(
            @NotNull Project project,
            @NotNull String sql,
            @Nullable String renderedDialectName,
            @NotNull Consumer<DataSourceSelector.TempPsiFile> onReady) {
        Application app = ApplicationManager.getApplication();
        // T-PreviewOpenPerfM2 M7 / ExecTempFileEdtGuardTest：PSI 有效性校验（revalidateOnEdt 内
        // psi.isValid → ensureIsUpToDate）是平台标注的慢操作，必须在**后台段**完成；EDT 上判会
        // 触发 SlowOperations 断言并给插件记「Plugin to blame: SQL Visualizer」。回调只投递结果。
        java.util.function.Supplier<Runnable> runSlow = () -> {
            DataSourceSelector.TempPsiFile pair = createTempPsiFile(project, sql, renderedDialectName);
            DataSourceSelector.TempPsiFile revalidated = revalidateOnEdt(project, pair);
            return () -> onReady.accept(revalidated);
        };
        if (!app.isDispatchThread()) {
            // 已是后台线程：慢段就地跑（合法），但回调仍回 EDT + write-safe——续接链是 UI + 文档写，
            // 不能让调用方线程直接承接（否则弹窗越线程、文档写无写安全资格）
            Runnable report = runSlow.get();
            app.invokeLater(report, ModalityState.nonModal());
            return;
        }
        app.executeOnPooledThread(() -> {
            Runnable report = runSlow.get();
            app.invokeLater(report, ModalityState.nonModal());
        });
    }

    /**
     * T-ExecPsiInvalid：异步窗口内的 <b>PSI 失效兜底</b>。
     *
     * <p>缺陷形态：{@code createTempPsiFile} 在池线程 {@code findFile} 拿到的 {@code PsiFile} 到 EDT 回调消费之间有一个
     * 空窗。空窗里只要该文件内容发生一次变化（doc 驱动的三方同步落盘、防抖自动落盘、用户/其他写方
     * 覆盖 {@code mpsql-exec.sql}），平台就会丢掉旧 PSI——{@code vf.isValid} 仍为 true（<b>只有内容变了</b>），
     * 而 {@code psi.text} 硬抛 {@code PsiInvalidElementAccessException}。旧同步实现把整段压在 EDT 上，EDT 被
     * 占住时排队的内容变化落不下来，所以该窗口一直没暴露；改异步后它成了真窗口（dev 全量门禁实证）。</p>
     *
     * <p>兜底口径：<b>只有 PSI 失效才重解析</b>（有效即原样返回，热路径零额外开销）；重解析仍失败则
     * 按建链失败返回 null（续接链会走既有失败文案，不把死 PSI 递进 Runner 枚举）。</p>
     *
     * <p>线程契约（UI-002）：本函数在 <b>EDT</b>（write-safe 投递内）执行，但 {@code psi.isValid} / {@code findFile}
     * 都是 PSI API，<b>读权限一律显式取</b>——不依赖 EDT 隐式读权限（新线程模型下
     * {@code Application.isReadAccessAllowed()} 只看本线程读许可；{@code TransactionGuard} 的 write-safe 只放开
     * 文档写、不放读）。后台误调本函数也不会打平台读锁断言。</p>
     */
    @Nullable
    public static DataSourceSelector.TempPsiFile revalidateOnEdt(
            @NotNull Project project,
            @Nullable DataSourceSelector.TempPsiFile pair) {
        if (pair == null) return null;
        VirtualFile vf = pair.vf;
        PsiFile psi = pair.psi;
        boolean stillValid;
        try {
            stillValid = Boolean.TRUE.equals(ReadActionCompatKt.computeReadAction(
                    (com.intellij.openapi.util.ThrowableComputable<Boolean, Exception>) psi::isValid));
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw sneakyThrow(e);
            stillValid = false;
        }
        if (stillValid) return pair;
        // 重解析 + 有效性判定同一次读锁内完成——判出的 fresh 出了锁再判 isValid 会多一次读权限要求
        //（且中间仍有失效窗口），合并后只读一次平台状态。
        PsiFile fresh;
        try {
            fresh = ReadActionCompatKt.computeReadAction((com.intellij.openapi.util.ThrowableComputable<PsiFile, Exception>) () -> {
                PsiFile found = PsiManager.getInstance(project).findFile(vf);
                return found != null && found.isValid() ? found : null;
            });
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw sneakyThrow(e);
            fresh = null;
        }
        return fresh != null ? new DataSourceSelector.TempPsiFile(vf, fresh) : null;
    }

    /** 受检异常透传（Kotlin 无受检异常检查的等价形态，同 DataSourceSelector/ExecFileBinding 既有形态）：
     * {@code ReadAction.compute(ThrowableComputable)} 的 catch(Throwable) 分支经此透传 fatal，绕开 Java 受检声明。 */
    private static <E extends Throwable> RuntimeException sneakyThrow(Throwable t) throws E {
        throw (E) t;
    }

    /**
     * 创建临时 .sql 文件。
     *
     * <p>T-ExecCopyFix：失败可见化——原实现整段 runCatching{}.getOrNull() 吞异常零日志，
     * 用户真机 "Failed to create temporary SQL file" 无法归因。现分级记录每个 return null
     * 站点（stage 标识 + ioFile 路径/exists 状态），异常级 warn 带堆栈，并向调用方回传
     * 阶段原因（{@link #lastTempFileFailure}）供错误文案携带。</p>
     *
     * <p>T-ExecCopyFix F2b：冷路径 refresh 段当时换 {@code WriteIntentReadAction.compute}（Computable 单类型
     * 实参，243~262 交集——T-Wia262）——修 262 真机最可能根因：refreshAndFindFileByIoFile 同步
     * VFS refresh 要求 write-safe 语境，262 平台 RefreshSessionImpl.launch 对 EDT-ReadAction
     * 硬抛 "Access is allowed from write thread only"（T-PreviewWiLock 同 API 先例）。</p>
     *
     * <p><b>T-UsageViolations P6：该 WIRA 包装已拆除</b>（{@link #createTempPsiFile} 的 refresh 段现一律裸调）——
     * {@code RefreshSessionImpl} 的同步 refresh 自己会在 EDT 上开写动作（字节码实证），裸调即平台自持写锁
     * 的那条路，不需要（也不能）再包一层锁；而 {@code WriteIntentReadAction} 是
     * {@code @ApiStatus.Experimental}，直调会被 verifier 按字节码引用记一次 experimental usage
     * （243 口径 12 处清零目标）。</p>
     *
     * <p>T-ExecSlowOps F2：<b>本方法自此退化为兜底路径</b>——预览链成功后
     * {@link #prewarmExecTempFile} 已在后台线程完成 写盘→refresh→方言映射→findFile→填缓存槽，
     * 弹窗打开后这里 {@link #consumeCachedTempPsiFile} 必命中，EDT 上不再执行 refresh/findFile
     *（262 真机 "Slow operations are prohibited on EDT" SEVERE 本体，WorkspaceFileIndex
     * .ensureIsUpToDate）。冷路径仅存于无预览链触达的显式执行首跑等场景。原"后台化经评估
     * 否决"（BGT 无法安全做 EDT-only 的 setMapping）已被 {@link DialectPreMapping#ensureMapped}
     * 两段式（BGT 读探测 + invokeLater 派 EDT + 有界 latch 等待，绝不 invokeAndWait）解决。</p>
     */
    public static TempPsiFile createTempPsiFile(Project project, String sql) {
        return createTempPsiFile(project, sql, null);
    }

    public static TempPsiFile createTempPsiFile(Project project, String sql, @Nullable String renderedDialectName) {
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        // T-ExecSlowOps-BP：**慢段本体，只允许后台线程调用**（EDT 调用会撞平台
        // "Slow operations are prohibited on EDT"）。EDT 侧唯一入口是 createTempPsiFileAsync，
        // 由它派发到池线程；prewarmExecTempFileInner 走同款 BGT 裸调形态。
        // T-ExecCopyFix F2a：失败阶段记录（onError 文案携带，见 chooseAndPrepare 错误文案）
        lastTempFileFailure = null;
        final File ioFile;
        try {
            ioFile = projectExecFile(project, sql);
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
            // projectExecFile 尾段 FileUtil.writeToFile 可抛 IOException——原实现靠外层
            // runCatching 吞掉，拆除后这里必须自接，否则异常直冲 EDT
            return failTempFile("writeFile", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        if (ioFile == null) {
            return failTempFile("writeFile", "projectExecFile null (basePath=" + project.getBasePath() + ")");
        }
        // T-PreviewFlash：EDT 同步 VFS refresh + PsiManager.findFile 已被跨点击缓存吸收——
        // mpsql-exec.sql 路径稳定，vf 仍有效时直接复用配对缓存，把
        // WorkspaceFileIndex.ensureIsUpToDate 的 SEVERE 断言移出每次预览的热路径。
        TempPsiFile cached = consumeCachedTempPsiFile(project);
        if (cached != null) {
            // O-136：缓存命中路径同样对齐方言映射（幂等读探测稳态零写）——目标数据源方言切换后
            // 缓存复用不得携带旧映射进 Runner 枚举。
            mapDialectBeforePsi(project, cached.vf, LOG, renderedDialectName);
            return cached;
        }
        // T-ExecDocSync2 F4：refresh 前强制收敛——写点之后、refresh 之前若被用户键入/其他写方
        // 插入（doc modified-unsaved + 磁盘≠文档），refresh 恰会命中 MemoryDiskConflictResolver
        // 弹窗条件；findFileByIoFile（与 projectExecFile 内裸调同形态）命中即过一遍分叉探测 +
        // EDT 派发 doc 写收敛，正常恒 no-op。详见 prewarmExecTempFileInner 同款注释。
        try {
            VirtualFile vf0 = LocalFileSystem.getInstance().findFileByIoFile(ioFile);
            if (vf0 != null) {
                syncExecVfContentIfNeeded(project, vf0, sql);
            }
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
            return failTempFile("preRefreshConverge", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        // T-ExecCopyFix F2b：refresh 段曾包 WriteIntentReadAction（详见方法 Javadoc）；
        // T-UsageViolations P6：**去锁**——本段两支现均**裸调** refresh。
        //   · BGT 支：T-ExecSlowOps-BP 起即裸调（BGT 上包 WIRA × 同步 refresh 会自锁——
        //     T-PrewarmWilDeadlock：持写意向锁等 RefreshSession 推进，而会话推进需 WIL/EDT，
        //     2026.2 真机 threadDump 全 IDE not responding 实证）。
        //   · EDT 支（本券后生产不可达，仅防御）：同样去锁。F2b 当年要解决的是「262 平台 EDT +
        //     plain ReadAction 内同步 refresh 硬抛 write thread only」——`RefreshSessionImpl` 的
        //     同步 refresh 自己会在 EDT 上开写动作（字节码实证），故**不能**换成写动作包装
        //     （嵌套写动作不合法），裸调即是平台自持写锁的那条路。原 WIRA 包装的唯一作用是
        //     拿 `@ApiStatus.Experimental` 的类，verifier 按字节码引用计数会记一次 experimental usage。
        // 守卫：SyncRefreshWriteIntentGuardTest 规则一/规则三 + ExecTempFileEdtGuardTest。
        // 两支去锁后形同一处，故直接裸调（EDT/BGT 均平台合法：EDT 上同步 refresh 由
        // RefreshSessionImpl 自持写锁推进，BGT 上裸调是 T-ExecSlowOps-BP 的既定形态）。
        VirtualFile vf;
        try {
            vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile);
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
            return failTempFile("refreshVfs", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        if (vf == null) {
            return failTempFile("refreshVfs",
                    "VFS not visible after refresh (" + ioFile.getPath() + ", exists=" + ioFile.exists() + ")");
        }
        // T-EC-04：VFS 缺条目裸写路径的防御收口——正常恒 no-op，异常残留在此收敛（含落盘）
        try {
            syncExecVfContentIfNeeded(project, vf, sql);
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
            return failTempFile("syncVfContent", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        mapDialectBeforePsi(project, vf, LOG, renderedDialectName);
        PsiFile psi;
        try {
            psi = ReadActionCompatKt.computeReadAction(() -> PsiManager.getInstance(project).findFile(vf));
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
            return failTempFile("findPsi", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        if (psi == null) {
            return failTempFile("findPsi", "PsiManager.findFile null (" + vf.getName() + ")");
        }
        // T-PerfSweep2-04：写点统一走 markCachedTempPsiFile（挂一次性项目关闭钩子）
        markCachedTempPsiFile(project, vf, psi);
        return new TempPsiFile(vf, psi);
    }

    /** T-ExecCopyFix F2a：失败阶段记录与日志（stage 标识 + 详情），恒返 null 供上层透传。 */
    public static TempPsiFile failTempFile(String stage, String detail) {
        lastTempFileFailure = (detail == null || detail.isEmpty()) ? stage : stage + ": " + detail;
        Logger.getInstance(DataSourceSelector.class)
                .warn("[M36] createTempPsiFile FAILED at " + stage
                        + ((detail == null || detail.isEmpty()) ? "" : " (" + detail + ")"));
        return null;
    }


    /**
     * M36.5.12：项目内执行文件路径——{@code <projectBase>/.idea/sql-visualizer/exec/mpsql-exec.sql}
     *（F-44-4：目录随插件更名，旧名 mybatis-plus-sql-visualizer 不再使用）。
     * 目录不存在则创建；文件写入 SQL（覆盖）。与 sql-history 同根（.idea/sql-visualizer/），
     * 但<b>独立子目录</b> exec（sql-history 读取器只扫 sql-history 子目录，互不污染）。
     *
     * <p>M36.5.13/M36.5.43：VFS 已知文件走 document 驱动写（历史：裸 FileUtil.writeToFile 覆盖
     * 磁盘触发 "File Cache Conflict" 模态弹窗，MemoryDiskConflictResolver，沙盒 12:08:06/
     * 16:05:39 两次实证）。T-ExecDocSync 三点收口（同一问题族第三轮）：</p>
     * <ul>
     *  <li><b>① 同临界区落盘</b>（T-EC-01，{@link #writeVfTextViaDocument}）——补 saveDocument，磁盘即时
     *      与内存一致，不再留「已修改未保存」窗口（M36.5.43 只改内存、磁盘靠自动保存追赶，
     *      窗口期内任何外部改盘即弹冲突窗，easy-code-demo 真机截图实证）；</li>
     *  <li><b>② document 写统一派 EDT</b>（{@link #dispatchDocWriteOnEdt}，DialectPreMapping 两段式同款）——
     *      262 平台文件 document 的 setText 包 CommandProcessor BGT 硬抛 EDT-only（javap+沙盒
     *      堆栈双实证）：旧实现 BGT 预热的 document 分支每次必炸、静默掉进裸写兜底 = 真机
     *      File Cache Conflict 链本体。BGT 预热自此不再降级；</li>
     *  <li><b>③ 裸写兜底守卫</b>（T-EC-02，{@code canFallBackToRawWrite}）——document 写失败（含注入缝）
     *      时只有无已加载 document 才允许裸写盘；有 document 一律抛 writeConflictGuard 拒写
     *     （宁内容旧一拍，执行前 console doc 同步链会重写并落盘，执行内容不受影响），
     *      失败原因 Throwable 必达日志（原 getOrDefault(false) 吞掉）；
     *      → <b>T-ExecDocSync3 退役</b>（第四轮真机日志实证判据不可靠，见方法内注释）：改为
     *      「VFS 已有该文件即绝不裸写」，冷启动 EDT 忙场景彻底无冲突面；</li>
     *  <li><b>④ 单写方锁</b>（T-EC-03，{@link #execFileWriteLock}）——串行化 BGT 预热与 EDT 冷路径。</li>
     * </ul>
     * <p>VFS 缺条目路径维持裸写 + 调用方 refresh + {@link #syncExecVfContentIfNeeded} 防御收口（T-EC-04）。</p>
     * T-PreviewFast P1/P2：差量快路径（内容已一致即返回）+ 预热非阻塞派发（{@code nonBlocking=true}）。
     * public 供测试。
     *
     * @param nonBlocking true = 预热等投机性调用：BGT 派发不等 EDT（fire-and-forget，P2）
     */
    /** Kotlin 默认参形态 {@code projectExecFile(project, sql)}（master 终态：无 nonBlocking 参数，
     * T-PreviewLockInversion 重写后派发等待一律在锁外、有界预算兜底）。 */
    public static File projectExecFile(Project project, String sql) throws java.io.IOException {
        return projectExecFile(project, sql, false);
    }

    /** T-ExecPsiGate R6：{@code preferProjectRoot} 全参形态（true = 项目根备用落点 {@code <base>/.sql-visualizer/exec}）。 */
    public static File projectExecFile(Project project, String sql, boolean preferProjectRoot)
            throws java.io.IOException {
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        // T-PerfSweep30 01a 测试缝：入口计数（cache-only 命中应完全不进本函数——它后面的两次
        // syncExecVfContentIfNeeded 收敛各付一次 EDT 派发探测，正是本券要省的）
        cn.song.mybatisplus.visualizer.execute.ExecFileWriteMetrics.countProjectFileCall();
        // T-UiFixGate9：生命周期守卫——dispose（含 temporarily-disposed）后放弃整个写链。首建形态
        //（VFS 无条目）的裸写 FileUtil.writeToFile 不经 document、无任何 dispose 检查，死项目上照写
        // 磁盘即第二冲突源的一部分；返回 null 走既有「writeFile 失败 → 跳过」降级。
        if (project.isDisposed()) {
            LOG.info("[M36] projectExecFile abandoned (project disposed, T-UiFixGate9): project=" + project.getName());
            return null;
        }
        String base = project.getBasePath();
        if (base == null) {
            // T-ExecCopyFix F2a：basePath null 是「无异常的 null」，原来连日志都没有
            LOG.warn("[M36] projectExecFile FAILED: project.basePath null (project=" + project.getName() + ")");
            return null;
        }
        File dir = preferProjectRoot
                ? new File(new File(base, ".sql-visualizer"), "exec")
                : new File(base, ".idea" + File.separator + SqlLogAutoSaver.DATA_DIR_NAME + File.separator + "exec");
        if (!dir.exists() && !dir.mkdirs()) {
            // T-ExecCopyFix F2a：mkdirs 返回值原来被忽略，目录建不起来后写盘抛异常再被吞
            LOG.warn("[M36] projectExecFile FAILED: mkdirs false (" + dir.getPath() + ")");
            return null;
        }
        File f = new File(dir, "mpsql-exec.sql");
        // T-PreviewLockInversion（2026-11-02 性能分析）：临界区**只留「存在性 + 判等 + 首建裸写」**，
        // 跨线程等待（dispatchDocWriteOnEdt 最长 2s）必须移到锁外。
        // 原实现把 2s 有界等待放在 synchronized 里：后台预热线程先持锁等 EDT，而 EDT 随后在
        // `createTempPsiFile → projectExecFile` 阻塞在同一 monitor 上 → 自锁烧满 2000ms，
        // 六次真机预览每次都稳定吃掉 1.7–2.0s（日志铁证：超时后 12–18ms 立刻写完）。
        VirtualFile vf = null;
        synchronized (execFileWriteLock) {
            VirtualFile existing = LocalFileSystem.getInstance().findFileByIoFile(f);
            if (existing != null) {
                // T-PreviewFast P1：差量快路径——内容已等于目标 SQL 就不派发、不落盘、不等 EDT。
                if (execFileContentMatches(project, existing, sql)) {
                    LOG.info("[M36] exec file content already matches — write SKIPPED (T-PreviewFast P1): " + f.getName());
                    return f;
                }
                vf = existing;
            } else {
                // VFS 无该条目（首次创建）：不可能存在 document（无 vf 可挂），裸写安全
                cn.song.mybatisplus.visualizer.execute.ExecFileWriteMetrics.countWrite(); // T-PerfSweep30 01c：首建裸写计入写次数缝
                com.intellij.openapi.util.io.FileUtil.writeToFile(f, sql);
                return f;
            }
        }
        // ---- 以下在锁外：等待 EDT 期间不持锁，避免与 EDT 侧同一 monitor 互锁 ----
        if (vf == null) return null;
        if (dispatchDocWriteOnEdt(project, vf, sql)) {
            LOG.info("[M36] exec file updated via document+save (disk synced out-of-critical-section): " + f.getName());
            return f;
        }
        // 等待失败：重进锁复核（另一条链可能已写好），仍不一致则按 T-ExecDocSync3 不裸写。
        synchronized (execFileWriteLock) {
            if (execFileContentMatches(project, vf, sql)) {
                LOG.info("[M36] exec file content converged by another chain: " + f.getName());
                return f;
            }
            LOG.warn("[M36] exec doc-write not completed (EDT dispatch timeout/WriteAction failure); "
                    + "raw write SKIPPED to avoid File Cache Conflict (T-ExecDocSync3): " + f.getName());
            return f;
        }
    }


    /** {@link #prewarmExecTempFileInner} 的 Kotlin 默认参等价重载（renderedDialectName 缺省 null）。 */
    public static void prewarmExecTempFileInner(Project project, String sql, Logger LOG) {
        prewarmExecTempFileInner(project, sql, LOG, null);
    }

    /** {@link #prewarmExecTempFileInner(project, sql, LOG, renderedDialectName)} 的真实链（已持有 in-flight 标记；仅后台线程调用）。 */
    public static void prewarmExecTempFileInner(Project project, String sql, Logger LOG,
                                                @Nullable String renderedDialectName) {
        prewarmExecTempFileInner(project, sql, LOG, renderedDialectName, false);
    }

    /** 全参形态（master 默认参展开）：{@code cacheOnly=true} 时内容已一致即零写盘（T-PerfSweep30 01a）。 */
    public static void prewarmExecTempFileInner(Project project, String sql, Logger LOG,
                                                @Nullable String renderedDialectName, boolean cacheOnly) {
        lastTempFileFailure = null;
        // T-PerfSweep30 01a（dev ead67d725 移植，T-PerfSweep31 券03）：cache-only 形态——VFS 已有
        // exec 条目且内容与本次 SQL 一致时**跳过写盘**，只做 refresh＋方言映射＋findFile＋填缓存槽
        // （性能分析第八期 §三 账本①：同一预览打开内预热原文写盘与渲染回填/方言重渲染预热重复改写
        // 同一文件）。两条不变量保持不变：
        //  ① 首建（VFS 无条目）裸写仍在 execFileWriteLock 锁内、与存在性检查原子（下方 projectExecFile 未走）；
        //  ② VFS 已有条目绝不裸写（T-ExecDocSync3）——cache-only 判等成立即返回，判等不成立才走既有写路径。
        // 判等口径与写路径**同函数**（projectExecFile 锁内即用它）：document 文本优先、否则读「最近写入
        // 内容+写入时 VFS 时间戳」快照；两者皆不可用（外部写入/无 document）时不采信 → 保守走写路径。
        boolean cacheOnlyHit = false;
        File cacheOnlyTarget = null;
        if (cacheOnly) {
            String base = project.getBasePath();
            if (base == null) {
                LOG.warn("[M36] exec prewarm cache-only abandoned: project.basePath null");
                return;
            }
            // 落点判据与 projectExecFile **同口径**（master 侧 T-ExecPsiGate R6：主落点可能被项目根
            // 备用落点接管——dev 原版固定 .idea 路径在本仓形态下会判错文件）：
            File rootDir = DataSourceSelector.execRootFallbackProjects.contains(project)
                    ? new File(base, ".sql-visualizer") : null;
            File dir = rootDir != null ? new File(rootDir, "exec") : execPrimaryDir(project);
            if (dir == null) {
                LOG.warn("[M36] exec prewarm cache-only abandoned: exec dir unavailable");
                return;
            }
            File f = new File(dir, "mpsql-exec.sql");
            // 判等前先 refresh 到 VFS 可见——首次裸写（FileUtil.writeToFile）后 VFS 条目可能尚未建立，
            // findFileByIoFile 会返回 null（误判「not visible」→ 保守走写路径）。refresh 是只读操作，
            // 不触写；与下方主链 refresh 段同款（BGT 裸调合法）。
            VirtualFile existing = null;
            try {
                existing = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(f);
            } catch (Throwable ignored) {
                // 保守走写路径
            }
            if (existing != null && execFileContentMatches(project, existing, sql)) {
                LOG.info("[M36] exec prewarm cache-only: content already matches — write SKIPPED (T-PerfSweep30 01a)");
                // 零写盘：跳过下方 projectExecFile（其差量快路径同判据，但会多一次 document 派发探测），
                // 保留 refresh＋映射＋findFile＋填槽。
                cacheOnlyHit = true;
                cacheOnlyTarget = f;
            } else {
                LOG.info("[M36] exec prewarm cache-only: content mismatch (or not visible) — falling back to write path "
                        + "(T-PerfSweep30 01a)");
            }
        }
        // BGT 不得持写意向锁同步 refresh：刷新会话推进也需要 WIL/EDT，会互等自锁。
        // EDT 冷路径 createTempPsiFile 的 WIRA 语境不同，必须保留；这里只移除后台预热包装。
        File ioFile;
        if (cacheOnlyHit) {
            ioFile = cacheOnlyTarget;
        } else {
            try {
                ioFile = projectExecFile(project, sql,
                        DataSourceSelector.execRootFallbackProjects.contains(project));
            } catch (Throwable e) {
                // T-FatalPassthrough T-FP-02b（独立复核阻断 2）：fatal 上浮（预热跑在 BGT，透传由平台
                // 记录现场）；非 fatal 仍返回（writeFile 失败 → 跳过预热，语义逐字不变）。
                if (FatalErrors.isFatal(e)) throw (Error) e;
                LOG.warn("[M36] exec prewarm writeFile failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                return;
            }
            if (ioFile == null) return;
        }
        // T-ExecDocSync2 F4：refresh 前强制收敛——projectExecFile 的 doc 写在 EDT 落盘后、本
        // refresh 之前，用户在控制台（document 即 exec 文件 document）键入可插入 modified-unsaved
        // 态；此时 refresh 命中「doc 已修改 && 磁盘≠文档」即弹 File Cache Conflict（第四轮残余竞态，
        // 开发计划 §1.3）。findFileByIoFile（与 projectExecFile 内裸调同形态，prewarm DONE 日志
        // 实证 BGT 可调）命中即过一遍分叉探测 + EDT 派发收敛，正常恒 no-op。
        // T-PerfSweep30 01a（dev 移植）：cache-only 命中形态**跳过本收敛**——判等已证内容一致
        // （document 文本或写入快照），不存在分叉面；且本收敛的 dispatchDocWriteOnEdt 会把相同
        // 内容再派一次 document 写（旧实现下 cache-only 快路径形同虚设）。
        if (!cacheOnlyHit) {
            try {
                VirtualFile vf0 = LocalFileSystem.getInstance().findFileByIoFile(ioFile);
                if (vf0 != null) {
                    syncExecVfContentIfNeeded(project, vf0, sql);
                }
            } catch (Throwable e) {
                if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
                LOG.warn("[M36] exec prewarm pre-refresh converge FAILED: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
        VirtualFile vf;
        try {
            vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile);
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传（prewarm 跑在 BGT，透传由平台记录现场）
            LOG.warn("[M36] exec prewarm refreshVfs failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return;
        }
        if (vf == null) {
            LOG.warn("[M36] exec prewarm: VFS not visible after refresh (" + ioFile.getPath() + ", exists=" + ioFile.exists() + ")");
            return;
        }
        // T-EC-04：同冷路径——裸写残留的防御收口（正常恒 no-op）
        // T-PerfSweep30 01a（dev 移植）：cache-only 命中同样跳过（判等已证内容一致，无防御面；避免重复派写）
        if (!cacheOnlyHit) {
            try {
                syncExecVfContentIfNeeded(project, vf, sql);
            } catch (Throwable e) {
                if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
                LOG.warn("[M36] exec prewarm syncVfContent failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                return;
            }
        }
        // T-ExecSlowOps F1：BGT 两段式映射（读探测稳态跳过 / 首见派 EDT + 有界等待）。
        // O-145 W7：预览提供了渲染方言时 exec PSI 同步该事实；旧调用仍走 O-136 数据源路由
        //（mapDialectBeforePsi 内部维护 dialectMappedVf/dialectMappedLanguageId 幂等短路）。
        DataSourceSelector.mapDialectBeforePsi(project, vf, LOG, renderedDialectName);
        PsiFile psi;
        try {
            psi = ReadActionCompatKt.computeReadAction(() -> PsiManager.getInstance(project).findFile(vf));
        } catch (Throwable e) {
            if (FatalErrors.isFatal(e)) throw (Error) e; // T-FP-02：fatal 透传
            LOG.warn("[M36] exec prewarm findPsi failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return;
        }
        if (psi == null) {
            LOG.warn("[M36] exec prewarm: findFile null (" + vf.getName() + ")");
            return;
        }
        if (project.isDisposed()) return;
        markCachedTempPsiFile(project, vf, psi);
        LOG.info("[M36] exec prewarm DONE (cache filled off EDT): " + vf.getName());
    }


    /**
     * T-ResultAreaFlicker T1：常驻底槽标记（客户端属性，值是底槽 {@code JPanel} 本体）。
     *
     * <p>持久整控台 SplitPane 的 {@code bottomComponent} <b>恒为底槽</b>，DBN 的结果区组件挂在底槽内。
     * DBN 把结果组件 reparent 回 {@code ServiceViewComponentWrapper} 时只从底槽摘走一个子组件——
     * split 结构与 divider 都不动（旧形态下 {@code JSplitPane.remove} 会把 {@code rightComponent} 置 null，
     * 下半区整块消失、编辑器撑满）。</p>
     */
    public static final String RESULT_HOST_MARK = "mpsql.resultHost";

    /** T1：取 {@code sp} 的常驻底槽（非 T1 形态的旧 SplitPane / 测试直建 split 返回 null）。 */
    @Nullable
    public static JComponent resultHostOf(@NotNull JSplitPane sp) {
        Object host = sp.getClientProperty(RESULT_HOST_MARK);
        return host instanceof JComponent ? (JComponent) host : null;
    }

    /**
     * T1：确保 {@code sp} 底部是常驻底槽（幂等）——{@link #buildConsoleSplitPane} 已建；既有 split 缺底槽
     * （T1 之前构造的实例、测试直建的 split）时就地补建并把现有底部组件搬进底槽。
     */
    @NotNull
    public static JComponent ensureResultHost(@NotNull JSplitPane sp) {
        JComponent existing = resultHostOf(sp);
        if (existing != null) return existing;
        JPanel host = new JPanel(new BorderLayout());
        Dimension hmin = host.getMinimumSize();
        host.setMinimumSize(new Dimension(hmin != null ? hmin.width : 400, 160));
        Component current = sp.getBottomComponent();
        if (current != null && current != host) {
            sp.remove(current);
            host.add(current, BorderLayout.CENTER);
        }
        sp.putClientProperty(RESULT_HOST_MARK, host);
        sp.setBottomComponent(host);
        return host;
    }

    /**
     * T1：「结果组件是否在位」的唯一判据。
     *
     * <p>底槽在 → 组件仍挂在底槽内即在位（DBN reparent 走了就是不在位）；底槽不在（T1 前形态）
     * → 退化为「split 底部直接挂着它」。</p>
     */
    public static boolean resultMountedIn(@NotNull JSplitPane sp, @Nullable Component live) {
        if (live == null) return false;
        JComponent host = resultHostOf(sp);
        if (host == null) return sp.getBottomComponent() == live;
        return host.isAncestorOf(live) && sp.getBottomComponent() == host;
    }

    /** M36.5.2：主题化完整控制台 SplitPane。 */
    public static JComponent buildConsoleSplitPane(JComponent topBlock, JComponent resultComponent) {
        Dimension min = topBlock.getMinimumSize();
        topBlock.setMinimumSize(new Dimension(min != null ? min.width : 400, 260));
        // T-ResultAreaFlicker T1：底部改为**常驻底槽** resultHost（JPanel BorderLayout），DBN 结果区
        // 组件挂在底槽内。DBN reparent 拿走结果组件时，只是从底槽被摘走——split 的 bottomComponent
        // 恒非空，分隔位置/高度不跳、编辑器不抽动（旧形态下 `JSplitPane.remove` 把 rightComponent
        // 置 null，下半区整块消失 = 录屏里的消失帧）。
        JPanel resultHost = new JPanel(new BorderLayout());
        // M36.5.64：给底（结果区）设最小高度兜底——DBN 结果区（RunnerLayoutUi grid）preferred=84px
        // （只够 Output 一行），re-parent 后 JSplitPane 每次重排都会把 bottom 拉回 preferred
        // （沙盒实证 `topH=569 total=656`=86%，bottom=84px）。minimumSize 让 JSplitPane 无法把
        // 结果区压到 84px，至少留 160px，配合 realignSplitDivider 双向校正 60%，结果网格不再塌缩。
        // T1：兜底设在**底槽**上（折叠/展开改的也是它，见 applyConsoleBottomCollapse）。
        Dimension hmin = resultHost.getMinimumSize();
        resultHost.setMinimumSize(new Dimension(hmin != null ? hmin.width : 400, 160));
        Dimension rmin = resultComponent.getMinimumSize();
        resultComponent.setMinimumSize(new Dimension(rmin != null ? rmin.width : 400, 160));
        resultHost.add(resultComponent, BorderLayout.CENTER);
        JSplitPane sp = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topBlock, resultHost) {
            @Override
            public void paint(Graphics g) {
                super.paint(g);
                g.setColor(UIUtil.getPanelBackground());
                g.fillRect(0, getDividerLocation(), getWidth(), getDividerSize());
            }
        };
        sp.setResizeWeight(0.6);
        sp.setContinuousLayout(true);
        sp.setOneTouchExpandable(false);
        sp.setDividerSize(3);
        sp.setBorder(JBUI.Borders.empty());
        sp.setBackground(UIUtil.getPanelBackground());
        // T-ResultAreaFlicker T1：登记常驻底槽——所有「是否在位 / 换入 / 回收」判据都经它取槽。
        sp.putClientProperty(RESULT_HOST_MARK, resultHost);
        // T-ResultReclaimGuard：装底部回收守卫（DBN 把结果组件挂回 ServiceViewComponentWrapper
        // 时 JSplitPane 的 rightComponent 会被置 null，执行后下半区空白——事件驱动抢回）。
        // T-ResultAreaFlicker T2：守卫的抢回改为「记失联 → 静默期到期后回收一次」（见协调器）。
        installResultReclaimGuard(sp, Logger.getInstance(DataSourceSelector.class));
        sp.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (sp.getHeight() < 200) return;
                sp.removeComponentListener(this);
                // T-PreviewBottomCollapse：预览折叠态已由面板侧定好落点，这里不得再无条件弹回 0.6
                if (Boolean.TRUE.equals(sp.getClientProperty(BOTTOM_COLLAPSED_MARK))) {
                    Logger.getInstance(DataSourceSelector.class).info(
                            "[M36][Collapse] buildSplit-firstResize skipped (collapsed) h=" + sp.getHeight()
                                    + " divider=" + sp.getDividerLocation());
                    return;
                }
                sp.setDividerLocation(0.6);
                sp.revalidate();
                sp.repaint();
                // 2026-11-03 取证：本监听是「无条件 0.6」，若它排在面板折叠之后执行就会把折叠弹开
                Logger.getInstance(DataSourceSelector.class).info(
                        "[M36][Collapse] buildSplit-firstResize → 0.6 (unconditional) h=" + sp.getHeight()
                                + " divider=" + sp.getDividerLocation());
            }
        });
        return sp;
    }


    /**
     * T-EC-01/T-EC-03 编排：document 写统一派发 EDT——EDT 调用方同步直执行；BGT 两段式
     * invokeLater + 有界 latch 等待（DialectPreMapping.ensureMapped 同款：BGT 等 EDT，
     * EDT 永不反向阻塞，超时自愈不互锁）。失败注入缝 {@link #execWriteActionFailureInjection}
     * 在 {@link #docWriteOnce} 内统一生效（EDT/BGT 两形态等价）。
     *
     * <p>T-PreviewFast P2：{@code waitBudgetMs <= 0} 时走 <b>fire-and-forget</b>（派发后立即返回 true）——
     * 预热是投机性写入，T-ExecDocSync3 取消裸写后超时已无副作用，没必要让 BGT 白等 2 秒。</p>
     *
     * <p>T-FixWriteSafe（T-WriteSafeCtx 留档补口）：两处投递原用 1 参 {@code invokeLater}，即隐式
     * {@code ModalityState.defaultModalityState()}。平台源码实证（{@code openapi/application/modality.kt}：
     * {@code defaultModalityImpl()} 依次取 {@code ProgressManager.currentProgressModality} → 线程/协程上下文
     * modality → NON_MODAL）：BGT 常态取到 NON_MODAL（{@code TransactionGuardImpl:37} 构造期即登记为
     * write-safe，与显式 {@code nonModal()} 等价），但<b>在模态进度/带 modality 上下文里会取到该模态</b>；
     * 若该模态本身是「写不安全进入」的（{@code enteredModality:188-190} 存的是进入那一刻
     * {@code myWritingAllowed} 的快照），排队的 runnable 就在该模态事件泵内以 write-unsafe 身份执行 →
     * 改文档即 {@code Write-unsafe context!}。故两处投递的<b>写体</b>统一过 {@link DocWriteContext} 闸门：</p>
     * <ul>
     *  <li>fire-and-forget：整拍改以 nonModal 投递（{@code invokeLaterWriteSafe}）——本路径无有界等待，
     *      模态存续期延后一拍正是「模态期间禁改文档」的正确语义，不会撞任何预算；</li>
     *  <li>有界等待：<b>保留默认模态投递</b>（保证能在该模态事件泵内执行，常态与改前逐字一致），
     *      只把写体过闸（{@code runWriteSafe}）：常态判为可写 → 就地写 + 同拍 countDown；仅当判为不安全
     *      才转 nonModal 投递并<b>立即</b> countDown（ok=false）——不让调用方白等 2 秒预算。延后那一拍
     *      重跑 {@link #docWriteOnce} 是幂等的（内容相同不 setText、已落盘不 saveDocument），且该超时/未完成
     *      路径已由 T-ExecDocSync3 定为无害（不裸写、内容旧一拍由后续同步链收敛）。</li>
     * </ul>
     */
    public static boolean dispatchDocWriteOnEdt(Project project, VirtualFile vf, String sql) {
        return dispatchDocWriteOnEdt(project, vf, sql, EDT_EXEC_DOC_SYNC_WAIT_MS);
    }

    /** waitBudgetMs 显式重载（Kotlin 默认参数 {@code waitBudgetMs = EDT_EXEC_DOC_SYNC_WAIT_MS} 的显式形态）。 */
    public static boolean dispatchDocWriteOnEdt(Project project, VirtualFile vf, String sql, long waitBudgetMs) {
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        com.intellij.openapi.application.Application app = ApplicationManager.getApplication();
        if (app.isDispatchThread()) {
            // T-StartupReadLockFreeze S4-a（master 同款）：EDT 分支不再就地写——就地 WriteAction 要在
            // 本拍把写意图读锁升级为写锁，与后台阻塞读互等即冻结。改与 BGT 分支同构：nonModal 投递
            // 一拍 + 有界等待；已在 EDT 时投递后立即交还（invokeLaterWriteSafeAndWait 自等保护）。
            // 写体 docWriteOnce 幂等，延后一拍不改终态。
            return DocWriteContext.invokeLaterWriteSafeAndWait(
                    project, "exec doc sync (edt→nonModal, S4-a)", waitBudgetMs,
                    () -> docWriteOnce(project, vf, sql));
        }
        if (waitBudgetMs <= 0L) {
            // project 即 owner disposable：项目关闭后丢弃该拍（写目标就是项目内临时文件，重跑无意义）
            DocWriteContext.invokeLaterWriteSafe(project, "exec prewarm doc write (fire-and-forget)", () -> {
                try {
                    docWriteOnce(project, vf, sql);
                } catch (Throwable ignored) {
                    // runCatching 语义
                }
            });
            LOG.info("[M36] exec doc write dispatched fire-and-forget (T-PreviewFast P2)");
            return true;
        }
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final boolean[] ok = {false};
        app.invokeLater(() -> {
            try {
                DocWriteContext.runWriteSafe(project, "exec doc sync (bounded)", () ->
                        ok[0] = docWriteOnce(project, vf, sql));
            } finally {
                done.countDown();
            }
        });
        boolean signaled;
        try {
            signaled = done.await(waitBudgetMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException t) {
            signaled = false;
            Thread.currentThread().interrupt();
        }
        if (!signaled) {
            LOG.warn("[M36] exec doc write EDT dispatch timeout after " + waitBudgetMs + "ms (EDT busy?)");
        }
        return signaled && ok[0];
    }


    /** M36.5.41-A4：持久整控台——结果刷新时原位换底。 */
    public static JComponent swapResultIntoPersistentConsole(
            JComponent full,
            JComponent liveResult,
            JComponent topBlock,
            Logger LOG) {
        JSplitPane sp = full instanceof JSplitPane ? (JSplitPane) full : null;
        if (sp == null) return buildConsoleSplitPane(topBlock, liveResult);
        // ★A49 取证修正：换入**前**记录结果组件的真实宿主。旧日志在 `sp.bottomComponent = liveResult`
        // 之后才读 parent，恒打印本 SplitPane，证明不了「有没有从 DBN 宿主摘走」。改在改动前取，
        // 并用**全类名**（判别力所在）：`…ServiceViewComponentWrapper` = 仍在 DBN 原生宿主；
        // `…DataSourceSelectorResultsKt$buildConsoleSplitPane$1`（Java 匿名类形态 `…$1`）= 已在我方容器。
        Component prevParent = liveResult.getParent();
        // T-ResultAreaFlicker T1：换入目标是**常驻底槽**（split 的 bottomComponent 恒为底槽）。
        JComponent host = ensureResultHost(sp);
        if (resultMountedIn(sp, liveResult)) {
            // M36.5.45：同实例也要强制重绘——DBN 复用同一 Content 组件（DataGrid），实例不变
            // 但内容已更新（如重复查询同一表），不重绘则用户仍看到上一个 SQL 结果（"执行 A
            // 仍显示 B"沙盒实证 17:04:41 `instanceChanged=false`）。repaint 触发 DBN 重渲染。
            // M36.5.46：同步校准 divider——同实例换入时 DBN 可能已 reparent/重挂，divider 落点
            // 漂移到顶部（编辑器被压缩，用户截图"执行 A 后布局塌缩"实证）。布局初无尺寸不强改，
            // 下一拍（尺寸就绪）再强制 60%。force=true：执行换入覆盖预览折叠的 divider=1.0。
            // M36.5.64：同实例路径也设底部最小高度——否则 JSplitPane 重排时把结果区压回
            // preferred(84px)，结果网格塌缩（沙盒 topH=569 total=656 实证）。T1：兜底设在底槽上。
            Dimension hmin = host.getMinimumSize();
            host.setMinimumSize(new Dimension(hmin != null ? hmin.width : 400, 160));
            realignSplitDivider(sp, true);
            sp.revalidate();
            sp.repaint();
            return sp;
        }
        // 强制换入：从外部宿主（ServiceView 等）摘出，挂进常驻底槽。
        // ★A48：显式从**外部宿主**摘出——DBN 在新建结果页签时会把结果组件重新挂回
        // ServiceViewComponentWrapper（同一实例、仅 parent 变），不摘会让组件继续留在原生宿主
        // （预览窗内空白、结果只出现在 IDE 底部原生控制台）。parent 为底槽/无父时本行 no-op。
        java.awt.Container extHost = liveResult.getParent();
        if (extHost != null && extHost != host) extHost.remove(liveResult);
        host.removeAll();
        host.add(liveResult, BorderLayout.CENTER);
        // T1：底槽恒为 split 底部（T1 前形态的旧 split 在 ensureResultHost 里已复位）。
        if (sp.getBottomComponent() != host) sp.setBottomComponent(host);
        // M36.5.64：换入路径也设底部最小高度——防 JSplitPane 重排时把结果区压回 preferred。
        Dimension hostMin = host.getMinimumSize();
        host.setMinimumSize(new Dimension(hostMin != null ? hostMin.width : 400, 160));
        try {
            LOG.info("[M36] liveResult class=" + liveResult.getClass().getName() + ", hasSplit=" + (liveResult instanceof JSplitPane));
            if (liveResult instanceof JSplitPane) {
                JSplitPane lsp = (JSplitPane) liveResult;
                LOG.info("[M36] liveResult divider=" + lsp.getDividerLocation() + " orientation=" + lsp.getOrientation()
                        + " top=" + (lsp.getTopComponent() != null ? lsp.getTopComponent().getClass().getSimpleName() : "null")
                        + " bottom=" + (lsp.getBottomComponent() != null ? lsp.getBottomComponent().getClass().getSimpleName() : "null"));
            }
        } catch (Throwable ignored) {
            // ignore
        }
        realignSplitDivider(sp, true);
        sp.revalidate();
        sp.repaint();
        // T-ResultReclaimGuard：复用既有 split 的路径也要确保守卫在位（幂等）。
        installResultReclaimGuard(sp, LOG);
        LOG.info("[M36] persistent console bottom swapped (result id=" + System.identityHashCode(liveResult)
                + ", prevParent=" + (prevParent != null ? prevParent.getClass().getName() : "null")
                + ", fromExternalHost=" + (prevParent != null && prevParent != host)
                + ", host=" + System.identityHashCode(host) + ")");
        return sp;
    }

    // ---- T-ResultReclaimGuard（2026-11-02 真机「执行后下半区空白」）----

    private static final String RESULT_RECLAIM_MARK = "mpsql.resultReclaimGuard";

    /**
     * T-ResultReclaimGuard：持久整控台 SplitPane 的<b>底部回收守卫</b>。
     *
     * <p>根因链（代理逐段实证）：DBN 在新建结果页签时会把同一个结果组件重新挂回
     * {@code ServiceViewComponentWrapper}（Database 工具窗侧宿主）；AWT 重挂父时从旧容器摘除，
     * 而 {@code JSplitPane.remove(Component)} 会把 {@code rightComponent} 置 null —— 于是
     * {@code [A49] result host at submit} 里出现 {@code mySplitBottom=null}。既有兜底只有
     * {@code refreshResultsComponent} 的 600ms×8 拍轮询，且<b>首次检测到控制台错误就 stop</b>，
     * 失败语句场景下最后一拍之后被抽走的部分无人修复 → 下半区永久空白。</p>
     *
     * <p>T-ResultAreaFlicker 两项改造：</p>
     * <ul>
     *   <li><b>T1</b>：被摘的对象从「split 底部」变成「底槽里的结果组件」——底槽（{@link #RESULT_HOST_MARK}）
     *       常驻，split 的 {@code bottomComponent} 恒非空，所以本守卫监听<b>底槽</b>的
     *       {@code componentRemoved}（旧形态的 split 仍挂一个监听兜底：底部被置空时记失联）；</li>
     *   <li><b>T2</b>：事件不再直接抢回，改为 {@link ResultReclaimCoordinator#noteDetach}（静默期去抖 +
     *       单发 Timer + 单飞），静默窗口内的多次 detach 合并为一次回收——旧实现的
     *       {@code RESULT_RECLAIM_MIN_INTERVAL_MS = 300L} 节流把窗口内的移除<b>直接丢弃且零日志</b>，
     *       与 DBN reparent 形成「拿走→挂回→再拿走」的 ≈300ms 拉锯（用户录屏实证）。</li>
     * </ul>
     */
    public static void installResultReclaimGuard(JSplitPane sp, Logger log) {
        if (sp.getClientProperty(RESULT_RECLAIM_MARK) != null) return;
        sp.putClientProperty(RESULT_RECLAIM_MARK, true);
        JComponent host = ensureResultHost(sp);
        java.awt.event.ContainerListener listener = new java.awt.event.ContainerAdapter() {
            @Override
            public void componentRemoved(java.awt.event.ContainerEvent e) {
                if (!(e.getChild() instanceof JComponent)) return;
                JComponent removed = (JComponent) e.getChild();
                if (removed == sp.getTopComponent()) return;
                if (removed == host) {
                    // T1：底槽自身被摘（不该发生——我方容器 DBN 不碰）→ 立即复位底槽，
                    // 绝不进回收流程（回收的对象是底槽里的结果组件，不是底槽）。
                    log.warn("[M36][ResultFlicker] host detached from split (re-attach slot, id="
                            + System.identityHashCode(host) + ")");
                    if (sp.getBottomComponent() != host) {
                        sp.setBottomComponent(host);
                        sp.revalidate();
                        sp.repaint();
                    }
                    return;
                }
                // T1：底槽内被摘 = DBN 把结果组件 reparent 走；split 底部被置空 = T1 前形态。
                boolean fromHost = e.getContainer() == host;
                if (!fromHost && sp.getBottomComponent() != null) return;
                ResultReclaimCoordinator.noteDetach(
                        sp,
                        removed,
                        log,
                        null,
                        false,
                        fromHost ? "componentRemoved" : "hostBottom-null",
                        System.currentTimeMillis());
            }
        };
        host.addContainerListener(listener);
        sp.addContainerListener(listener);
    }

    /** 单次回收尝试（{@code force}=true 跳过 {@code isShowing}，供 headless 测试直测）。 */
    public static boolean reclaimResultBottom(JSplitPane sp, JComponent candidate, long[] state, Logger log) {
        return reclaimResultBottom(sp, candidate, state, log, false);
    }

    /**
     * 单次回收尝试（{@code force}=true 跳过 {@code isShowing}，供 headless 测试直测）。
     *
     * <p>T-ResultAreaFlicker：判据由「split 底部是否为空」改为「结果组件是否仍在底槽内」
     * （{@link #resultMountedIn}）；节流由协调器的静默窗口统一决策（{@link ResultReclaimCoordinator#decideReclaim}），
     * 回收对象是<b>底槽里的结果组件</b>，底槽本身恒为 {@code bottomComponent}。</p>
     */
    public static boolean reclaimResultBottom(JSplitPane sp, JComponent candidate, long[] state, Logger log, boolean force) {
        if (!force && !sp.isShowing()) return false;
        JComponent host = ensureResultHost(sp);
        boolean mounted = resultMountedIn(sp, candidate);
        long now = System.currentTimeMillis();
        ResultReclaimCoordinator.ReclaimDecision decision = ResultReclaimCoordinator.decideReclaim(
                now,
                state[1],
                ResultReclaimCoordinator.quietMs,
                mounted,
                (int) state[0],
                ResultReclaimCoordinator.RESULT_RECLAIM_MAX_ATTEMPTS);
        if (decision instanceof ResultReclaimCoordinator.ReclaimDecision.Wait wait) {
            // 静默窗口内：不再「直接丢弃且零日志」，把等待时长如实记下来（下一次静默窗口到期再收）
            log.info("[M36][ResultFlicker] quiet-wait delay=" + wait.delayMs()
                    + "ms (reclaim deferred, n=" + state[0] + ")");
            return false;
        }
        if (!(decision instanceof ResultReclaimCoordinator.ReclaimDecision.ReclaimNow)) {
            // 已在位 / 达上限——幂等空转（旧实现在此处 return false，语义一致）
            return false;
        }
        state[0]++;
        state[1] = now;
        int dividerBefore = sp.getDividerLocation();
        Container parent = candidate.getParent();
        if (parent != null && parent != host) parent.remove(candidate);
        if (sp.getBottomComponent() != host) sp.setBottomComponent(host);
        if (candidate.getParent() != host) {
            host.removeAll();
            host.add(candidate, BorderLayout.CENTER);
        }
        boolean collapsed = Boolean.TRUE.equals(sp.getClientProperty(BOTTOM_COLLAPSED_MARK));
        // T-PreviewBottomCollapse：预览折叠态下回收**不得**把 160px 兜底写回去——否则 DBN 每次把
        // 结果组件抢走、守卫抢回的这 2.5 秒后，divider 立刻被钳回 ~0.68，折叠白做（真机 2026-11-03
        // 日志实证：collapse=true divider=304→508 之后紧跟 result reclaim guard: bottom re-mounted）。
        // T1：兜底设在**底槽**上（split 底部就是底槽）。
        if (collapsed) {
            host.setMinimumSize(new Dimension(0, 0));
            sp.setDividerLocation(1.0);
        } else {
            Dimension min = host.getMinimumSize();
            host.setMinimumSize(new Dimension(min != null ? min.width : 400, 160));
        }
        sp.revalidate();
        sp.repaint();
        log.info("[M36][ResultFlicker] reclaim n=" + state[0] + " id=" + System.identityHashCode(candidate)
                + " divider=" + dividerBefore + "→" + sp.getDividerLocation() + " host=resultHost"
                + " collapsed=" + collapsed);
        return true;
    }


    /**
     * F6：冲突探针——「文件缓冲区冲突」弹窗（MemoryDiskConflictResolver）响应的是平台对修改中
     * document 发起的 reload，reload 前平台经 FileDocumentManagerListener.beforeFileContentReload
     * 广播（与弹窗实现同 topic，监听先后不保证，故仅取证不拦截）。exec 文件命中即落 warn 指纹
     * （doc/vf 长度与 stamp、unsaved 态）：F1-F5 全上后若真机仍复发，idea.log 直出现场数据，
     * 替代人工复现排查。经项目 messageBus 连接（随项目 disposable 自动断开）。
     */
    public static void installExecConflictProbe(Project project) {
        if (!conflictProbeProjects.add(project)) return;
        project.getMessageBus().connect(project).subscribe(
                com.intellij.openapi.fileEditor.FileDocumentManagerListener.TOPIC,
                new com.intellij.openapi.fileEditor.FileDocumentManagerListener() {
                    @Override
                    public void beforeFileContentReload(@NotNull VirtualFile vf, @NotNull Document document) {
                        if (!isExecVfPath(vf.getPath())) return;
                        FileDocumentManager fdm = FileDocumentManager.getInstance();
                        Boolean unsaved = null;
                        try {
                            unsaved = fdm.isDocumentUnsaved(document);
                        } catch (Throwable ignored) {
                            // getOrNull 语义
                        }
                        Logger.getInstance(DataSourceSelector.class)
                                .warn("[T-ExecDocSync2][conflict-probe] reload-with-unsaved-doc: " + vf.getPath()
                                        + ", docLen=" + document.getTextLength() + ", docStamp=" + document.getModificationStamp()
                                        + ", vfLen=" + vf.getLength() + ", vfStamp=" + vf.getModificationStamp()
                                        + ", unsaved=" + unsaved);
                    }
                });
    }


    /**
     * T-PreviewBottomCollapse：整控台 SplitPane 的「结果区折叠态」标记（客户端属性）。
     * {@code true} = 底部已压到 0 高（预览态），{@link #realignDividerOnce} 的非 force 校正必须让路。
     */
    static final String BOTTOM_COLLAPSED_MARK = "mpsql.bottomCollapsed";

    /** T-PreviewBottomCollapse：折叠态常驻 resize 监听（见 {@link #applyConsoleBottomCollapse}）。 */
    private static final String BOTTOM_COLLAPSE_LISTENER = "mpsql.bottomCollapseListener";

    /**
     * T-PreviewBottomCollapse：折叠/展开结果区——<b>连最小高度与后续放大一起管</b>。
     *
     * <p>两个坑叠在一起（真机 2026-11-03 截图实证：bottom≈165px、divider≈0.67）：</p>
     * <ol>
     *  <li>{@code setDividerLocation(1.0)} 被子组件 {@code minimumSize} 钳制——结果区为「执行后不被压回
     *      preferred 84px」设了 160px 兜底（M36.5.64），折叠必须同时把兜底让出来；</li>
     *  <li>折叠往往发生在<b>对话框还没布局完</b>的那一拍（split 只有几十像素高），此后 split 长高时
     *      divider 停在旧的<b>绝对</b>位置，新增高度全分给结果区——于是折叠又"长"回来了。
     *      故折叠态挂常驻 resize 监听，每次放大重新贴底；展开时摘掉。</li>
     * </ol>
     */
    public static void applyConsoleBottomCollapse(JSplitPane sp, boolean collapse, String tag) {
        // T-ResultAreaFlicker T1：`bottomComponent` 现在是常驻底槽 resultHost——最小高度兜底与
        // 折叠放开都落在底槽上（结果组件挂在底槽内，自身 minimumSize 不再影响 split 分配）。
        JComponent bottom = (JComponent) sp.getBottomComponent();
        Dimension minBefore = bottom != null ? bottom.getMinimumSize() : null;
        int dividerBefore = sp.getDividerLocation();
        if (bottom != null) {
            if (collapse) {
                bottom.setMinimumSize(new Dimension(0, 0));
            } else {
                Dimension min = bottom.getMinimumSize();
                bottom.setMinimumSize(new Dimension(min != null ? min.width : 400, 160));
            }
        }
        sp.putClientProperty(BOTTOM_COLLAPSED_MARK, collapse);
        sp.setResizeWeight(collapse ? 1.0 : 0.6);
        Object existingObj = sp.getClientProperty(BOTTOM_COLLAPSE_LISTENER);
        ComponentAdapter existing = existingObj instanceof ComponentAdapter ? (ComponentAdapter) existingObj : null;
        if (collapse) {
            if (existing == null) {
                ComponentAdapter listener = new ComponentAdapter() {
                    @Override
                    public void componentResized(ComponentEvent e) {
                        if (!Boolean.TRUE.equals(sp.getClientProperty(BOTTOM_COLLAPSED_MARK))) return;
                        sp.setDividerLocation(1.0);
                    }
                };
                sp.addComponentListener(listener);
                sp.putClientProperty(BOTTOM_COLLAPSE_LISTENER, listener);
            }
        } else if (existing != null) {
            sp.removeComponentListener(existing);
            sp.putClientProperty(BOTTOM_COLLAPSE_LISTENER, null);
        }
        sp.setDividerLocation(collapse ? 1.0 : 0.6);
        sp.revalidate();
        sp.repaint();
        Logger.getInstance(DataSourceSelector.class).info(
                "[M36][Collapse] " + tag + " collapse=" + collapse + " h=" + sp.getHeight()
                        + " divider=" + dividerBefore + "→" + sp.getDividerLocation()
                        + " bottomMin=" + minBefore + "→" + (bottom != null ? bottom.getMinimumSize() : null));
    }

    /**
     * T-ResultAreaFlicker T3：<b>重挂/换入后统一复位分隔</b>。
     *
     * <p>旧形态下回收/补挂只把组件挂回底部、<b>不重置 divider</b>（仅折叠态才 {@code setDividerLocation(1.0)}）——
     * 底部为空的那段时间 JSplitPane 会把分隔位置推到末端，重挂后先呈「0 高折叠外观」，要等
     * {@code embedConsole} 的 {@code invokeLater} 补拍或 {@code componentResized} 首触才展开。这是「消失↔出现」之外的
     * <b>第二重闪烁来源</b>（同一机制族的半拍）。现在回收/换入成功后一律走本函数：</p>
     * <ul>
     *   <li>EXECUTE → 展开（divider=0.6，tag {@code reclaim-execute}）；</li>
     *   <li>PREVIEW 且结果区无内容 → 折叠（divider=1.0，tag {@code reclaim-preview}）；</li>
     *   <li>PREVIEW 且结果区有内容 → 展开（0.6，tag {@code reclaim-preview}）。</li>
     * </ul>
     *
     * <p>折叠/展开归口 {@link ConsoleEmbedMode#shouldCollapseDivider(boolean)}，与 DS 侧两处折叠点同判据
     * （不两侧漂移）。</p>
     */
    public static void restoreResultDivider(JSplitPane sp, ConsoleEmbedMode embedMode) {
        restoreResultDivider(sp, embedMode, Logger.getInstance(DataSourceSelector.class));
    }

    /** {@link #restoreResultDivider(JSplitPane, ConsoleEmbedMode)} 的显式 logger 重载（默认参落 Java 重载）。 */
    public static void restoreResultDivider(JSplitPane sp, ConsoleEmbedMode embedMode, Logger log) {
        // 高度未就绪不设（h=0 上算出的 divider=0 会让后续布局把新增高度全给底部，见
        // applyConsoleBottomCollapse 的 T-PreviewBottomCollapse 说明）——T1 底槽常驻后，重挂本身
        // 不再改变 split 结构，divider 由下一次真实布局接管。
        if (sp.getHeight() <= 0) {
            log.info("[M36][ResultFlicker] restoreResultDivider skipped (h=" + sp.getHeight()
                    + ", mode=" + embedMode + ")");
            return;
        }
        boolean collapse = embedMode.shouldCollapseDivider(currentResultAreaHasContent());
        int dividerBefore = sp.getDividerLocation();
        applyConsoleBottomCollapse(
                sp,
                collapse,
                embedMode == ConsoleEmbedMode.EXECUTE ? "reclaim-execute" : "reclaim-preview");
        log.info("[M36][ResultFlicker] restoreResultDivider mode=" + embedMode + " collapse=" + collapse
                + " divider=" + dividerBefore + "→" + sp.getDividerLocation() + " h=" + sp.getHeight());
    }

    /**
     * T3：调用方不知道当前嵌入模式时（回收守卫 / 换入）的兜底判定——结果区有内容按 EXECUTE
     * 口径展开，无内容按 PREVIEW 口径折叠（等价于「有结果就展开、没结果就收起」）。
     */
    public static ConsoleEmbedMode currentEmbedModeForRestore() {
        return DataSourceSelector.currentResultAreaHasContent()
                ? ConsoleEmbedMode.EXECUTE : ConsoleEmbedMode.PREVIEW;
    }

    public static void realignDividerOnce(JSplitPane sp, boolean force) {
        if (sp.getHeight() < 100) return;   // 布局初无尺寸，等下次
        // T-PreviewBottomCollapse：预览态（底部已折叠）不做自动展开校正——否则任何一次 resize
        // 都会把 topH > total*0.68 判成「结果区塌缩」再拉回 0.6，折叠态被自己弹开。
        if (!force && Boolean.TRUE.equals(sp.getClientProperty(BOTTOM_COLLAPSED_MARK))) return;
        // force = 执行换入：折叠态作废（底部即将显示结果）
        if (force) sp.putClientProperty(BOTTOM_COLLAPSED_MARK, false);
        int topH = sp.getTopComponent() != null ? sp.getTopComponent().getHeight() : 0;
        int total = sp.getHeight();
        Logger log = Logger.getInstance(DataSourceSelector.class);
        boolean tooAuto = force || topH < total * 0.35 || topH > total * 0.68;
        if (tooAuto) {
            log.debug("[M36] divider realign(force=" + force + "): topH=" + topH + " total=" + total + " → 0.6");
            // 展开态：resizeWeight 一并复位（折叠期被置 1.0，否则后续放大不会分给结果区）
            sp.setResizeWeight(0.6);
            sp.setDividerLocation(0.6);
            sp.revalidate();
            sp.repaint();
            dumpSplitBounds(sp, log);
        } else {
            log.debug("[M36] divider OK: topH=" + topH + " total=" + total + " (no change)");
        }
        ApplicationManager.getApplication().invokeLater(() -> installOutputHistoryFillLayout(sp, log), ModalityState.any());
    }


    /**
     * M36.5.48：从 console 历史文档提取真实错误文本——仅当<b>超时无结果</b>（真失败/真超时）时
     * 调用。DBN 查询执行失败（SQL 语法错/表不存在等）会把错误消息写入 console history。
     *
     * <p>提取规则（防误判）：只认<b>明确的 SQL 错误判据</b>（{@link #isErrorSignatureLine}），且错误行不得是
     * 纯 SQL 语句（含 SELECT/FROM/WHERE/JOIN 等 SQL 词），避免把正常 SQL 历史误判为错误
     * （日志实证 {@code extracted console error: WHERE t.id = 1}——A 并无真失败，正常 SQL 片段被误报）。</p>
     *
     * <p>M36.5.57：只扫 <b>consoleErrorBaseline 之后</b>的文本——历史残留错误（上个失败 SQL 写入的
     * Unknown column 等）不在本次范围，正常 SQL 执行后不会"带过来"旧错误。</p>
     *
     * <p>T-CEC-02（用户真机 P15）：判据由「短语词表」升级为「结构性判据 + 短语族」——原词表对
     * {@code [42000][1064] You have an error in your SQL syntax}（MySQL 语法错）一条都不含，面板因此
     * 全程无红字、无复制按钮，用户只能在 Output 页自己找。同批漏检的还有 Oracle {@code ORA-00933}、
     * MySQL 1062/1451 等；历史真机验证过的错误恰好全是 {@code Unknown column} 系，故缺口长期未现。</p>
     */
    @Nullable
    public static String extractConsoleError(Object console, Logger LOG) {
        return extractConsoleError(console, LOG, null, null);
    }

    /** Kotlin 默认参等价重载：project 缺省 null（不判跨源升格）。 */
    @Nullable
    public static String extractConsoleError(Object console, Logger LOG, @Nullable String sqlText) {
        return extractConsoleError(console, LOG, sqlText, null);
    }

    /**
     * @param sqlText T-ExplainConsoleFirst W7：被执行 SQL——用于 {@code Unknown column} 的跨源升格判定（null = 不判定）。
     * @param project T-ExplainConsoleFirst W7：升格判定要枚举在籍数据源（null = 不判定）。
     */
    @Nullable
    public static String extractConsoleError(Object console, Logger LOG, @Nullable String sqlText,
                                             @Nullable Project project) {
        if (console == null) return null;
        try {
            String text = newConsoleText(console);
            if (text == null) return null;
            if (text.isBlank()) return null;
            List<String> lines = Arrays.stream(text.split("\n", -1))
                    .filter(s -> !s.isBlank()).collect(Collectors.toList());
            // 从末尾往前找"命中错误判据"且"非纯 SQL / 非本插件自写回显"的行
            String errorLine = null;
            for (int i = lines.size() - 1; i >= 0; i--) {
                String line = lines.get(i);
                if (isErrorSignatureLine(line) && !isSqlLine(line) && !isOwnEchoLine(line)) {
                    errorLine = line;
                    break;
                }
            }
            if (errorLine == null) {
                // T-CEC-01：未命中即取证——记下本次新增文本的尾部（有界 + 每次执行只记一次），
                // 下次扩判据时以真机报文为准，不照用户截图猜形态。
                logUnrecognizedConsoleTail(lines, LOG);
                return null;
            }
            // 取错误行及其后非空行构成可读上下文——错误消息常跨多行（MySQL 语法错把 "near …" 的
            // SQL 片段跟在其后）。T-CEC-02：4 行放宽到 8 行，并剥掉逐行的 `[时间戳] ` 与提示符。
            String prompt = consolePrompt(console);
            int idx = lines.indexOf(errorLine);
            int end = Math.min(idx + EXCERPT_MAX_LINES, lines.size());
            StringBuilder excerptBuilder = new StringBuilder();
            for (int i = idx; i < end; i++) {
                if (i > idx) excerptBuilder.append('\n');
                excerptBuilder.append(stripConsolePrefix(lines.get(i), prompt));
            }
            String excerpt = excerptBuilder.toString();
            // T-ConsoleDbContext A：附「当前库 / 数据源 / 数据源默认库」上下文——真实事故中 SQL 本身
            // 没问题，是执行落在了错的库（mpj_demo 的 user 表没有 username → 1054），而裸 MySQL 报文
            // 看不出这一层；带上上下文后一眼可归因
            String ctxLine = ExecConsoleContext.describeContext(console);
            // T-ExplainConsoleFirst W7（2026-10-24 用户实测 `Unknown column 'first_name' in 'field list'`
            // ＋上下文三处全是 mp_demo）：源没选错、错的是「SQL 与库」这一对——`first_name` 属 jpa_demo
            // 的同名 user 表，而 mp_demo 的 user 没有该列。既有分类把 `Unknown column` 一律排除在
            // WRONG_TARGET 外（「列级问题换源解决不了」），对拼错列名成立，对「同名表不同列集」漏判。
            // 这里按证据升格：当前源确证无此列 ∧ 另一在籍源的同名表带此列 → 明说「换个源能解决」。
            // 纯加法：判据不成立（缓存未热/任何源都没有/当前源其实有）一律不附加，报错原文不变。
            String crossSourceHint = null;
            try {
                if (sqlText != null && !sqlText.isBlank() && project != null) {
                    List<Object> dataSources = cn.song.mybatisplus.visualizer.ui.highlight.DatabaseSchemaResolver
                            .allDataSourcesForEvidence(project);
                    Object current = null;
                    if (dataSources != null) {
                        // 反射取控制台数据源（`JdbcConsole.getDataSource()`，与 consoleDataSourceId 同口径）——
                        // 本文件在 Community 下也会加载，不得直接引用 DBN 类。
                        try {
                            current = console.getClass().getMethod("getDataSource").invoke(console);
                        } catch (Throwable ignored) {
                            current = null;
                        }
                    }
                    if (dataSources != null && current != null) {
                        int currentIdx = -1;
                        for (int i = 0; i < dataSources.size(); i++) {
                            if (dataSources.get(i) == current) {
                                currentIdx = i;
                                break;
                            }
                        }
                        if (currentIdx >= 0) {
                            List<java.util.function.Function<String, java.util.Set<String>>> sources =
                                    cn.song.mybatisplus.visualizer.ui.highlight.DatabaseSchemaResolver
                                            .columnNameSourcesCached(dataSources);
                            CrossSourceColumnEvidence.Evidence evidence = CrossSourceColumnEvidence.assess(
                                    /* errorText = */ excerpt,
                                    /* sql = */ sqlText,
                                    /* currentSourceColumns = */ currentIdx < sources.size() ? sources.get(currentIdx) : null,
                                    /* otherSourcesColumns = */ filterIndexesExcept(sources, currentIdx));
                            if (evidence != null) {
                                LOG.info("[W7] cross-source column evidence hit: table=" + evidence.table()
                                        + ", column=" + evidence.column());
                                crossSourceHint = MpSqlVisualizerBundle.message("execute.error.crossSourceColumn",
                                        evidence.column(), evidence.table());
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                crossSourceHint = null;   // runCatching{...}.getOrNull() 语义：升格失败不附加
            }
            StringBuilder enrichedBuilder = new StringBuilder();
            if (excerpt != null) enrichedBuilder.append(excerpt);
            if (ctxLine != null) {
                if (enrichedBuilder.length() > 0) enrichedBuilder.append('\n');
                enrichedBuilder.append(ctxLine);
            }
            if (crossSourceHint != null) {
                if (enrichedBuilder.length() > 0) enrichedBuilder.append('\n');
                enrichedBuilder.append(crossSourceHint);
            }
            String enriched = enrichedBuilder.toString();
            LOG.info("[M36] extracted console error: " + (enriched.length() > 200 ? enriched.substring(0, 200) : enriched));
            return enriched;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** T-ExplainConsoleFirst W7：filterIndexed { i, _ -> i != currentIdx } 的 Java 等价（升格的「其余在籍源」清单）。 */
    private static List<java.util.function.Function<String, java.util.Set<String>>> filterIndexesExcept(
            List<java.util.function.Function<String, java.util.Set<String>>> sources, int exceptIndex) {
        List<java.util.function.Function<String, java.util.Set<String>>> out = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            if (i != exceptIndex) out.add(sources.get(i));
        }
        return out;
    }


    /** Kotlin 默认参等价重载：moduleKey 缺省 null（既有项目级行为）。 */
    public static void runRunner(Project project, Object runner, boolean silent, Consumer<String> onError) {
        runRunner(project, runner, silent, onError, null);
    }

    /** 反射调用 Runner.run：建 session → consumer 回调续接执行。失败（常见：驱动未下载）→ 面板行内回调 + 按 silent 决定是否模态引导。
     * T-PreviewExecDs-02 F4：显式传 project——失败路径曾用 openProjects.firstOrNull() 清 last-used
     * /弹错误框，多项目同开时清的是「第一个打开项目」的记忆（错项目 bug，见开发计划 §2.2）。
     * @param moduleKey T-ModuleScopedLastUsed：失败清理只清该模块那一层（不传＝既有项目级行为）。 */
    public static void runRunner(Project project, Object runner, boolean silent, Consumer<String> onError,
                                 @Nullable String moduleKey) {
        // 空操作 Runner（平台组项的 EmptyRunnable）不能执行：run() 立即返回且永不回调 session，
        // 只会把准备门拖到 60s 超时。立即结算错误，让面板红字给出可行动原因。
        if (ExecDialectRouting.isNoOpRunner(runner)) {
            String name = getRunnerName(runner);
            Logger.getInstance(DataSourceSelector.class).warn("[M36] runner '" + name
                    + "' has EmptyRunnable; refusing to run (would wait for prepare timeout)");
            if (onError != null) {
                onError.accept(MpSqlVisualizerBundle.message("execute.datasource.noRunnable", name));
            }
            return;
        }
        Logger LOG = Logger.getInstance(DataSourceSelector.class);
        try {
            Method method = runner.getClass().getMethod("run");
            method.setAccessible(true);
            method.invoke(runner);
            LOG.info("[M36] runRunner invoked OK");
        } catch (Throwable e) {
            Throwable cause = (e instanceof InvocationTargetException) ? ((InvocationTargetException) e).getTargetException() : e;
            // T-FP-02 定例（守卫解包锚点尾款收口）：反射包装层是普通异常，只判外层会漏判——
            // 解包后判 fatal 并透传给调用方捕获边界；非 fatal 路径行为不变（仍走 onError 面板回调降级）。
            if (FatalErrors.isFatal(cause)) throw (Error) cause;
            LOG.warn("[M36] runRunner FAILED: " + cause.getClass().getSimpleName() + ": " + cause.getMessage(), cause);
            // T-DsCover：预览默认准备路径静默失败（被动展示不应弹模态打断）；
            // 并清 last-used 记忆，避免驱动损坏的数据源每次预览都白失败一次。
            // T-Perf-01：失败同时回调 onError（面板行内红字 + 「执行中」态恢复），静默与非静默路径都回调。
            String failMsg = MpSqlVisualizerBundle.message("execute.datasource.failed",
                    cause.getMessage() != null ? cause.getMessage() : cause.toString());
            if (onError != null) onError.accept(failMsg);
            if (silent) {
                // T-SI-02：两个键一起清（只清旧键会留下指认另一个数据源的 UUID 身份）
                // T-ModuleScopedLastUsed：带上模块键，只清该模块层（项目级兜底不动）
                forgetLastRunner(project, moduleKey);
                return;
            }
            // 驱动缺失/连接失败等：提示用户到数据源设置解决（原生 Download Driver 弹窗由 Database 插件触发）
            // T-UiNative T-UN-02：改 ERROR 轻通知（原模态错误框——失败仍醒目，但不打断）；
            // 测试模式跳过 + runCatching 兜底（对齐 CopyExecutableSqlAction.showToast 约定）
            if (!ApplicationManager.getApplication().isUnitTestMode()) {
                try {
                    new com.intellij.notification.Notification(
                            NOTIFICATION_GROUP_ID,
                            MpSqlVisualizerBundle.message("execute.title"),
                            failMsg,
                            com.intellij.notification.NotificationType.ERROR
                    ).notify(project);
                } catch (Throwable ignored) {
                    // headless 无通知系统依赖，与原 runCatching 等价
                }
            }
        }
    }


    /**
     * T-ExecSilentNoop F1a 探针：提交前的一次性可执行性预检 + 现场埋点。
     *
     * DBN 侧存在两条<b>全静默出口</b>（javap 实证，database-plugin.jar）：{@code chooseStatements}
     * 空选集且 {@code execOutside==1} 时既不消费 model 也不提示、直接 return；{@code beforeExecuteQueries}
     * 遇 {@code model.statements().isEmpty()} 或 {@code console.isValid()==false} 返回 false → 整段跳过。
     * 两者都无输出、无结果 Tab、无异常。此探针把这两个出口对应的现场量提前照出来，
     * 归因"查询没提交"具体撞的是哪一条，并据此决定是否走 {@code executeQueries(freshModel)} 兜底。
     * 纯反射 + try/catch，任何一步失败降级为 null，绝不阻断执行。
     *
     * @return null 表示"DBN 侧可执行（或探不到），按 native 链走"；
     *         非 null 表示"预检判定 DBN 侧会静默拒绝"，返回真实原因描述。
     */
    public static String execSilentProbe(Object console, Object freshModel, boolean demoted, String destDsName, Logger LOG) {
        Object isValid = null;
        try {
            isValid = console.getClass().getMethod("isValid").invoke(console);
        } catch (Throwable ignored) {
            // 探不到按 null 呈现
        }
        String stmts = "null";
        try {
            Object result = freshModel != null ? freshModel.getClass().getMethod("statements").invoke(freshModel) : null;
            if (result instanceof Iterable) {
                int n = 0;
                for (Object ignored : (Iterable<?>) result) n++;
                stmts = String.valueOf(n);
            }
        } catch (Throwable ignored) {
            // 探不到按 null 呈现
        }
        LOG.info("[M36][EXEC] probe start (console isValid=" + isValid + ", freshModel stmts=" + stmts + ", ds=" + destDsName + ")");
        if (demoted) {
            String reason = "freshModel demoted (vf PSI resolved 0 statements, fell back to console model)";
            LOG.info("[M36][EXEC] probe demoted -> " + reason);
            return reason;
        }
        return null;
    }


    /**
     * T-ErrorLocate T-ELU-01/03：错误投递<b>统一收口</b>——富通道优先，富通道缺席才回退旧
     * {@code onError(String)}；两者<b>互斥</b>，不再先后各投一次。
     *
     * <p><b>为什么必须互斥</b>（T-ELU-01 实测的真相，与计划 §一.1 的「按钮可见但点了没反应」不同）：
     * 消费方 {@code SqlPreviewPanel} 的 {@code onError} 恒为 {@code resultPanel.showError(errorMsg)}，而
     * {@code showError} 会清掉定位动作与定位按钮（{@code ui/SqlResultPanel.kt} 的
     * {@code locateHandler = null} + {@code errorLocateButton.isVisible = false}）。原实现先投富通道
     * （{@code showErrorRich} 置按钮可见）、紧接着无条件投旧通道——<b>同一 EDT 任务内</b>后者立刻把
     * 前者抹掉，端态恒为「按钮不可见」，T-ELU-01 的「先解析后显隐」因此形同 no-op。
     * 两者呈现的文本同源（富通道 {@code showErrorRich} 内部就是 {@code showError(info.message)}），
     * 故富通道成功时不再投旧通道，展示行为等价而定位态得以保留。</p>
     *
     * <p>富通道自身抛异常（{@code runCatching}）时<b>回退旧通道</b>——不让「结构化」这一增强把错误呈现吞掉。</p>
     *
     * <p><b>2026-09-23 真机走查补记（本函数曾丢失过，勿再删）</b>：本函数在分支上实现于 {@code 4186231}，
     * 但 {@code 914724c}（「O-48/O-49 采信 master 侧已合入实现」）把 O-49 整体改回 master 侧形态，
     * 该收口随之消失，端态退回「按钮永不出现」——真机走查实证：一条锚点可解析的失败语句
     * （{@code DELETE FROM no_such_table_xyz}）面板只出现红字 +「复制错误信息」，<b>没有定位按钮</b>。</p>
     *
     * @param cause        解包后的异常（取 SQLState/errorCode；控制台历史文本错误传 null）
     * @param message      错误文本（位置 marker 从它提取）
     * @param sqlMaxLength 提交/被执行文本长度（T-ELU-03 越界钳制上界）；null = 不钳制
     */
    public static void deliverError(
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            @Nullable Consumer<String> onError,
            @Nullable Throwable cause,
            @NotNull String message,
            @Nullable Integer sqlMaxLength) {
        if (onErrorRich != null) {
            try {
                onErrorRich.accept(ErrorPositionExtractor.buildInfo(cause, message, sqlMaxLength));
            } catch (Throwable t) {
                Logger.getInstance(DataSourceSelector.class)
                        .warn("[T-ErrorLocate] onErrorRich invoke failed → fallback to onError", t);
                if (onError != null) onError.accept(message);
            }
        } else {
            if (onError != null) onError.accept(message);
        }
    }

    /** Kotlin 默认参 {@code sqlMaxLength = null} 的缺省形态。 */
    public static void deliverError(
            @Nullable Consumer<ExecutionErrorInfo> onErrorRich,
            @Nullable Consumer<String> onError,
            @Nullable Throwable cause,
            @NotNull String message) {
        deliverError(onErrorRich, onError, cause, message, null);
    }

    /**
     * T-Exec262ReadLock A'：取异常链最内层的首行消息（「调用 IDE 数据库接口失败」文案用）。
     *
     * <p>反射调用抛的是 {@code InvocationTargetException}，真正原因在 cause 链末端（如 262 的
     * {@code Read access is allowed from inside read-action only}）。取首行并截断，避免把整段
     * {@code RuntimeExceptionWithAttachments} 塞进红条。</p>
     */
    public static String rootCauseFirstLine(@NotNull Throwable error) {
        Throwable cur = error;
        int guard = 0;
        while (cur.getCause() != null && cur.getCause() != cur && guard++ < 32) {
            cur = cur.getCause();
        }
        String text = cur.getMessage() != null ? cur.getMessage() : cur.getClass().getSimpleName();
        for (String line : text.lines().toArray(String[]::new)) {
            if (!line.isBlank()) {
                String trimmed = line.trim();
                return trimmed.length() > 300 ? trimmed.substring(0, 300) : trimmed;
            }
        }
        return cur.getClass().getSimpleName();
    }

    /** Runner 为空的归因（T-Exec262ReadLock A'）：决定给哪种红条。 */
    public enum EmptyRunnersReason {
        /** 项目里一条数据源都没有 → 既有配置引导。 */
        NO_DATASOURCE,
        /** 有在册数据源，但平台调用本身抛了异常 → 报异常首行（不是方言问题）。 */
        PLATFORM_CALL_FAILED,
        /** 有在册数据源、平台正常返回零个可用 Runner → 方言不匹配/不可连接（既有文案）。 */
        DIALECT_MISMATCH,
    }

    /**
     * Runner 为空的三态归因（纯函数，供单测钉住分支）。
     *
     * <p>判定顺序有讲究：真无数据源时即使平台也抛了异常，用户最需要的是「先配数据源」，
     * 故 {@link EmptyRunnersReason#NO_DATASOURCE} 优先；其余按平台调用有没有抛分流——这是 2026-11-02
     * 实测现场被误导去改 Dialects 的直接原因（262 读锁硬抛被当成方言不匹配）。</p>
     */
    public static EmptyRunnersReason emptyRunnersReason(boolean registeredEmpty, @Nullable Throwable platformFailure) {
        if (registeredEmpty) return EmptyRunnersReason.NO_DATASOURCE;
        if (platformFailure != null) return EmptyRunnersReason.PLATFORM_CALL_FAILED;
        return EmptyRunnersReason.DIALECT_MISMATCH;
    }


    // ===== T-SyncK2JMaster178 补译：master DataSourceSelectorResults.kt ExecPsiGate 族（f933 同版，master 183c98b3d→冻结 tip 未改本族） =====

    public static PsiFile findExecPsi(@NotNull Project project, @NotNull VirtualFile vf) {
        return ReadActionCompatKt.computeReadAction(() -> PsiManager.getInstance(project).findFile(vf));
    }

    public static PsiFile healExecPsi(@NotNull Project project, @NotNull VirtualFile vf,
                                      @NotNull Logger LOG) {
        return healExecPsi(project, vf, LOG, null);
    }

    public static PsiFile healExecPsi(@NotNull Project project, @NotNull VirtualFile vf,
                                      @NotNull Logger LOG, @Nullable File ioFile) {
        // 支 1：vf 失效 → 重新定位
        boolean vfValid;
        try {
            vfValid = vf.isValid();
        } catch (Throwable ignored) {
            vfValid = false; // getOrDefault(false) 语义
        }
        if (!vfValid) {
            if (ioFile == null) {
                LOG.warn("[M36][T-ExecPsiGate] exec vf invalid and no ioFile for re-locate: " + vf.getName());
                return null;
            }
            VirtualFile refound = null;
            try {
                refound = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile);
            } catch (Throwable ignored) {
                // getOrNull 语义
            }
            if (refound != null) {
                PsiFile psi = null;
                try {
                    psi = findExecPsi(project, refound);
                } catch (Throwable ignored) {
                    // getOrNull 语义
                }
                if (psi != null) {
                    LOG.warn("[M36][T-ExecPsiGate] exec vf was INVALID — re-located by refresh and rebuilt PSI: "
                            + refound.getPath());
                    return psi;
                }
            }
            LOG.warn("[M36][T-ExecPsiGate] exec vf invalid and re-locate FAILED (exists=" + ioFile.exists()
                    + "): " + ioFile.getPath());
            return null;
        }
        // 支 2：vf 有效但 PSI 建不出来 → 清映射重建
        String before = null;
        try {
            before = ReadActionCompatKt.computeReadAction(
                    (com.intellij.openapi.util.ThrowableComputable<String, Exception>) () ->
                            DialectPreMapping.configuredLanguageId(project, vf));
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        boolean cleared = false;
        try {
            cleared = DialectPreMapping.clearMapping(project, vf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        PsiFile healed = null;
        try {
            healed = findExecPsi(project, vf);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        if (healed != null) {
            LOG.warn("[M36][T-ExecPsiGate] exec PSI rebuilt after clearing dialect mapping (was=" + before
                    + ", cleared=" + cleared + "): " + vf.getName());
        } else {
            LOG.warn("[M36][T-ExecPsiGate] exec PSI still null after clearing dialect mapping (was=" + before
                    + ", cleared=" + cleared + "): " + vf.getName());
        }
        if (healed != null) return healed;
        // 支 3（R4，2026-11-11 双平台真机五元组驱动）：清映射没用 ⇒ 毒源不是**我们写的**映射，
        // 而是**继承来的**方言——项目根目录映射 / 全局默认 SQL 方言（Settings → SQL Dialects）/
        // `SqlDialectPusher` 按数据源推的方言。这三者都靠“没有显式映射”生效，所以清掉我们的映射
        // 反而把它们请回来了：PSI 语言依旧没有可用 ParserDefinition，findFile 恒 null。
        // 唯一能覆盖继承值的手段是**显式钉一个已知可建 SQL PSI 的方言**（`canCreateSqlPsiFor` 判过）。
        for (String pinId : List.of(ExecDialectRouting.MYSQL_LANGUAGE_ID, ExecDialectRouting.GENERIC_LANGUAGE_ID)) {
            Object pinLanguage = null;
            try {
                pinLanguage = DialectPreMapping.languageById(project, pinId);
            } catch (Throwable ignored) {
                // getOrNull 语义
            }
            if (pinLanguage == null) continue;
            if (!cn.song.mybatisplus.visualizer.sql.SqlPsiCapabilityKt.canCreateSqlPsiFor(pinLanguage)) continue;
            boolean mapped = false;
            try {
                mapped = DialectPreMapping.ensureMapped(project, vf, pinLanguage, false);
            } catch (Throwable ignored) {
                // getOrDefault(false) 语义
            }
            if (!mapped) continue;
            PsiFile pinned = null;
            try {
                pinned = findExecPsi(project, vf);
            } catch (Throwable ignored) {
                // getOrNull 语义
            }
            if (pinned != null) {
                LOG.warn("[M36][T-ExecPsiGate] exec PSI rebuilt by PINNING dialect '" + pinId
                        + "' — the poison was an INHERITED dialect (project-root mapping / global default / pusher), "
                        + "not our own: " + vf.getName());
                return pinned;
            }
        }
        String inherited = null;
        try {
            inherited = DialectPreMapping.inheritedLanguageId(project);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        LOG.warn("[M36][T-ExecPsiGate] exec PSI still unavailable after pinning MySQL/GenericSQL — inherited="
                + inherited + ": " + vf.getName());
        // 注意（2026-11-11 用户定案）：这里**不再自动换落点**。`.sql-visualizer` 是兜底而不是默认——
        // 由用户在失败行上点「改用项目根落点重试」触发（那一支会先把项目记进
        // DataSourceSelector.execRootFallbackProjects，之后执行直接走备用落点）。自动换落点会把
        // 用户项目配置的问题藏起来，正是要避免的。
        return null;
    }

    public static ExecPsiFailureHintKt.ExecPsiFailureCause execDirFailureCause(@NotNull Project project,
                                                                             @NotNull File dir) {
        if (execDirCanHostPsi(project, dir)) return null;
        VirtualFile dirVf = null;
        try {
            dirVf = LocalFileSystem.getInstance().findFileByIoFile(dir);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        if (dirVf == null) return null;
        com.intellij.openapi.roots.ProjectFileIndex fileIndex =
                com.intellij.openapi.roots.ProjectFileIndex.getInstance(project);
        boolean excluded = false;
        try {
            excluded = fileIndex.isExcluded(dirVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean regHideExcluded = false;
        try {
            regHideExcluded = com.intellij.openapi.util.registry.Registry.is("ide.hide.excluded.files");
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean fileTypesIgnored = false;
        try {
            fileTypesIgnored = com.intellij.openapi.fileTypes.FileTypeManager.getInstance().isFileIgnored(dirVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean underIgnored = false;
        try {
            underIgnored = fileIndex.isUnderIgnored(dirVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        return ExecPsiFailureHintKt.classifyExecPsiFailure(
                excluded,
                regHideExcluded,
                fileTypesIgnored,
                underIgnored,
                "GenericSQL",
                true,
                Boolean.FALSE);
    }

    public static File execPrimaryDir(@NotNull Project project) {
        String base = project.getBasePath();
        if (base == null) return null;
        String sep = File.separator;
        return new File(base, ".idea" + sep + SqlLogAutoSaver.DATA_DIR_NAME + sep + "exec");
    }

    public static File projectRootExecFile(@NotNull Project project, @NotNull String sql) throws java.io.IOException {
        return projectExecFile(project, sql, true);
    }

    public static ExecPsiFailureHintKt.ExecPsiFailureCause execPsiFailureCauseNow(
            @NotNull Project project, @NotNull VirtualFile vf) {
        com.intellij.openapi.roots.ProjectFileIndex fileIndex =
                com.intellij.openapi.roots.ProjectFileIndex.getInstance(project);
        boolean excluded = false;
        try {
            excluded = fileIndex.isExcluded(vf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean regHideExcluded = false;
        try {
            regHideExcluded = com.intellij.openapi.util.registry.Registry.is("ide.hide.excluded.files");
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean underIgnored = false;
        try {
            underIgnored = fileIndex.isUnderIgnored(vf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean fileTypesIgnored = false;
        try {
            fileTypesIgnored = com.intellij.openapi.fileTypes.FileTypeManager.getInstance().isFileIgnored(vf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        com.intellij.lang.Language psiLanguage = null;
        try {
            psiLanguage = ReadActionCompatKt.computeReadAction(
                    (com.intellij.openapi.util.ThrowableComputable<com.intellij.lang.Language, Exception>) () ->
                            com.intellij.lang.LanguageUtil.getLanguageForPsi(project, vf, vf.getFileType()));
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        // F5（2026-11-11 真机）：**平台闸门问的是父目录**，四项文件谓词看不见父目录的待遇。
        // 真机上出现过「文件级全绿、findFile 恒 null」，只靠文件谓词只能判成 UNKNOWN（= 只丢红字，
        // 没有可点入口，正是这一轮的验收问题）。所以目录级的「排除 / 忽略 / 忽略模式 / 能否建 PSI」
        // 一律与文件级取**并集**：闸门只要被父目录挡住就返回 null，取并集才与闸门口径一致。
        VirtualFile parentVf = null;
        try {
            parentVf = vf.getParent();
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        boolean parentExcluded = false;
        try {
            parentExcluded = parentVf != null && fileIndex.isExcluded(parentVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean parentUnderIgnored = false;
        try {
            parentUnderIgnored = parentVf != null && fileIndex.isUnderIgnored(parentVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean parentTypeIgnored = false;
        try {
            parentTypeIgnored = parentVf != null
                    && com.intellij.openapi.fileTypes.FileTypeManager.getInstance().isFileIgnored(parentVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        Boolean dirCanHostPsi = null;
        final VirtualFile parentVfFinal = parentVf;
        try {
            dirCanHostPsi = parentVfFinal != null && Boolean.TRUE.equals(ReadActionCompatKt.computeReadAction(
                    () -> PsiManager.getInstance(project).findDirectory(parentVfFinal) != null));
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        boolean canPsiActual = false;
        try {
            canPsiActual = cn.song.mybatisplus.visualizer.sql.SqlPsiCapabilityKt.canCreateSqlPsiFor(psiLanguage);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        return ExecPsiFailureHintKt.classifyExecPsiFailure(
                excluded || parentExcluded,
                regHideExcluded,
                fileTypesIgnored || parentTypeIgnored,
                underIgnored || parentUnderIgnored,
                psiLanguage != null ? psiLanguage.getID() : null,
                canPsiActual,
                dirCanHostPsi);
    }

    public static String execPsiDiagnostics(@NotNull Project project, @NotNull VirtualFile vf) {
        String mappedId = null;
        try {
            mappedId = ReadActionCompatKt.computeReadAction(
                    (com.intellij.openapi.util.ThrowableComputable<String, Exception>) () ->
                            DialectPreMapping.configuredLanguageId(project, vf));
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        boolean canPsi = false;
        try {
            canPsi = cn.song.mybatisplus.visualizer.sql.SqlPsiCapabilityKt.canCreateSqlPsiFor(
                    mappedId != null ? DialectPreMapping.languageById(project, mappedId) : null);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        // 继承链（项目根映射 → 全局默认）：这才是「没有显式映射」时真正生效的方言
        String inheritedId = null;
        try {
            inheritedId = DialectPreMapping.inheritedLanguageId(project);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        boolean canPsiInherited = false;
        try {
            canPsiInherited = cn.song.mybatisplus.visualizer.sql.SqlPsiCapabilityKt.canCreateSqlPsiFor(
                    inheritedId != null ? DialectPreMapping.languageById(project, inheritedId) : null);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean vfValid = false;
        try {
            vfValid = vf.isValid();
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean isDir = false;
        try {
            isDir = vf.isDirectory();
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        String fileTypeName = "?";
        try {
            fileTypeName = vf.getFileType().getName();
        } catch (Throwable ignored) {
            // getOrDefault("?") 语义
        }
        String path = "?";
        try {
            path = vf.getPath();
        } catch (Throwable ignored) {
            // getOrDefault("?") 语义
        }
        // R5（2026-11-11）：真机两台的设置里 exec 文件显式映射为 MySQL、全局/项目方言都是 <None>，
        // 却仍拿不到 PSI——说明「映射到什么」和「平台实际给这个文件什么语言」已经对不上了。
        // 直接把平台**实际选中的 PSI 语言**与 IDE Build 打进失败文案：前者是决定性证据（若它抛异常，
        // 就是方言替换器在用户那台机器上直接崩），后者是唯一还没拿到的环境变量。
        com.intellij.lang.Language psiLangProbe = null;
        String psiLangEx = null;
        try {
            psiLangProbe = ReadActionCompatKt.computeReadAction(
                    (com.intellij.openapi.util.ThrowableComputable<com.intellij.lang.Language, Exception>) () ->
                            com.intellij.lang.LanguageUtil.getLanguageForPsi(project, vf, vf.getFileType()));
        } catch (Throwable e) {
            // probe 抛异常形态：psiLang 记 EX:SimpleName（方言替换器在用户机器上直接崩的决定性证据）
            psiLangEx = e.getClass().getSimpleName();
        }
        String psiLang = psiLangProbe != null ? psiLangProbe.getID()
                : (psiLangEx != null ? "EX:" + psiLangEx : null);
        // 决定性组合：psiLang=MySQL 而 canPsiActual=false ⇒ 那台机器上 MySQL 方言没有可用的
        // ParserDefinition（SQL 方言模块缺失/版本不匹配），与本插件无关，但我们可以绕开（钉别的方言）。
        boolean canPsiActual = false;
        try {
            canPsiActual = cn.song.mybatisplus.visualizer.sql.SqlPsiCapabilityKt.canCreateSqlPsiFor(psiLangProbe);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        String ideBuild = null;
        try {
            ideBuild = com.intellij.openapi.application.ApplicationInfo.getInstance().getBuild().asString();
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        // 2026.3 的 shouldCreatePsi 只看「忽略集」或（Registry 勾选时）「排除」；Project 视图里看不到
        // 不等于被排除——这两个是两个独立谓词。三项一次打全，用户截一张图就能判型。
        Boolean excluded = null;
        try {
            excluded = com.intellij.openapi.roots.ProjectFileIndex.getInstance(project).isExcluded(vf);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        Boolean underIgnored = null;
        try {
            underIgnored = com.intellij.openapi.roots.ProjectFileIndex.getInstance(project).isUnderIgnored(vf);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        Boolean regHideExcluded = null;
        try {
            regHideExcluded = com.intellij.openapi.util.registry.Registry.is("ide.hide.excluded.files");
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        // F5：**文件级谓词看不见父目录**——平台闸门问的是 `findDirectory(父目录)`。真机上出现过
        // 文件级四项全绿而 findFile 恒 null 的形态，只打文件级等于把唯一能判型的信息落下了。
        VirtualFile parentVf = null;
        try {
            parentVf = vf.getParent();
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        Boolean dirCanHostPsi = null;
        final VirtualFile parentVfFinal = parentVf;
        try {
            dirCanHostPsi = parentVfFinal != null && ReadActionCompatKt.computeReadAction(
                    () -> PsiManager.getInstance(project).findDirectory(parentVfFinal)) != null;
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        Boolean dirExcluded = null;
        try {
            dirExcluded = parentVf != null
                    && com.intellij.openapi.roots.ProjectFileIndex.getInstance(project).isExcluded(parentVf);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        Boolean dirUnderIgnored = null;
        try {
            dirUnderIgnored = parentVf != null
                    && com.intellij.openapi.roots.ProjectFileIndex.getInstance(project).isUnderIgnored(parentVf);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        return "name=" + vf.getName() + ", vfValid=" + vfValid + ", dir=" + isDir + ", fileType=" + fileTypeName + ", "
                + "mappedLang=" + mappedId + ", canPsi=" + canPsi + ", inheritedLang=" + inheritedId + ", "
                + "canPsiInherited=" + canPsiInherited + ", psiLang=" + psiLang + ", canPsiActual=" + canPsiActual + ", "
                + "excluded=" + excluded + ", underIgnored=" + underIgnored + ", regHideExcluded=" + regHideExcluded + ", "
                + "dirPsi=" + dirCanHostPsi + ", dirExcluded=" + dirExcluded + ", dirUnderIgnored=" + dirUnderIgnored + ", "
                + "ideBuild=" + ideBuild + ", path=" + path;
    }

    public static String execDirDiagnostics(@NotNull Project project, @NotNull File dir) {
        VirtualFile dirVf = null;
        try {
            dirVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(dir);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        boolean dirPsi = false;
        final VirtualFile dirVfFinal = dirVf;
        try {
            if (dirVfFinal != null) {
                dirPsi = ReadActionCompatKt.computeReadAction(
                        () -> PsiManager.getInstance(project).findDirectory(dirVfFinal)) != null;
            }
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        com.intellij.openapi.roots.ProjectFileIndex fileIndex =
                com.intellij.openapi.roots.ProjectFileIndex.getInstance(project);
        boolean dirExcluded = false;
        try {
            dirExcluded = dirVf != null && fileIndex.isExcluded(dirVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean dirUnderIgnored = false;
        try {
            dirUnderIgnored = dirVf != null && fileIndex.isUnderIgnored(dirVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean dirTypeIgnored = false;
        try {
            dirTypeIgnored = dirVf != null
                    && com.intellij.openapi.fileTypes.FileTypeManager.getInstance().isFileIgnored(dirVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean regHideExcluded = false;
        try {
            regHideExcluded = com.intellij.openapi.util.registry.Registry.is("ide.hide.excluded.files");
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        boolean inContent = false;
        try {
            inContent = dirVf != null && fileIndex.isInContent(dirVf);
        } catch (Throwable ignored) {
            // getOrDefault(false) 语义
        }
        String ideBuild = null;
        try {
            ideBuild = com.intellij.openapi.application.ApplicationInfo.getInstance().getBuild().asString();
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        return "dir=" + dir.getPath() + ", dirVfValid=" + (dirVf != null) + ", dirPsi=" + dirPsi + ", inContent=" + inContent + ", "
                + "dirExcluded=" + dirExcluded + ", dirUnderIgnored=" + dirUnderIgnored + ", dirTypeIgnored=" + dirTypeIgnored + ", "
                + "regHideExcluded=" + regHideExcluded + ", ideBuild=" + ideBuild;
    }

    public static boolean execDirCanHostPsi(@NotNull Project project, @NotNull File dir) {
        if (project.isDisposed()) return true;
        // T-ExecPsiGate F4（2026-11-11 验收失败）：**不缓存结论**。原实现按目录路径记忆到会话结束，
        // 而「目录能不能建 PSI」取决于内容模型与 Registry（用户随时会改：排除/取消排除、勾/取消
        // ide.hide.excluded.files）——旧结论会让落点判定恒留在错的一侧（预览实测：改了状态仍写 .idea
        // → 降级横幅不消失）。探针成本只是一次 VFS 查找 + 一次 PsiDirectory 查找，调用点也不在键盘热路径。
        if (!dir.exists() && !dir.mkdirs()) return true;
        VirtualFile dirVf = null;
        try {
            dirVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(dir);
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        if (dirVf == null) return true;
        boolean capable = false;
        final VirtualFile dirVfFinal = dirVf;
        try {
            capable = ReadActionCompatKt.computeReadAction(
                    () -> PsiManager.getInstance(project).findDirectory(dirVfFinal)) != null;
        } catch (Throwable ignored) {
            // getOrNull 语义
        }
        return capable;
    }

}
