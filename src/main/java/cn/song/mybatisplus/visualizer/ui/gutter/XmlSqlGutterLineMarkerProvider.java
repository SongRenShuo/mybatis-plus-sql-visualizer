package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import cn.song.mybatisplus.visualizer.ui.SqlSelectionDialog;
import cn.song.mybatisplus.visualizer.ui.XmlPreviewService;
import cn.song.mybatisplus.visualizer.ui.XmlSqlCompletionContextResolver;
import cn.song.mybatisplus.visualizer.ui.highlight.SqlCompletionContext;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProvider;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.IconLoader;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import com.intellij.psi.xml.XmlToken;
import com.intellij.psi.xml.XmlTokenType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;

import java.awt.event.MouseEvent;
import javax.swing.Icon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * XML mapper 语句预览图标（T-M24-04）：`<select|insert|update|delete>` 语句行显示预览图标，
 * 点击弹出动态 SQL 预览（复用 {@link SqlPreviewService#showResult} 链路）。
 *
 * <p><b>性能红线</b>：快速路径只做 O(1) 语法判定（tag 名 + 父标签名），零 resolve、零遍历、
 * 零转换；tooltip 静态文案；点击转换走 {@link SqlPreviewService#previewAsync} 后台线程。
 *
 * <p>注册见 plugin.xml {@code <codeInsight.lineMarkerProvider language="XML" .../>}。
 */
public class XmlSqlGutterLineMarkerProvider implements LineMarkerProvider {

    /** 语句标签集合（select/insert/update/delete）。 */
    public static final Set<String> STATEMENT_TAGS = Set.of("select", "insert", "update", "delete");

    @Override
    @Nullable
    public LineMarkerInfo<PsiElement> getLineMarkerInfo(@NotNull PsiElement element) {
        // LineMarker 必须注册在 leaf 元素：只接受语句标签的 name token（O(1) 判定，零 resolve）
        if (!(element instanceof XmlToken)) return null;
        XmlToken token = (XmlToken) element;
        if (token.getTokenType() != XmlTokenType.XML_NAME) return null;
        XmlTag tag = token.getParent() instanceof XmlTag ? (XmlTag) token.getParent() : null;
        if (tag == null) return null;
        // 语句标签 + 直接父级是 <mapper>（避免非 mapper XML 误显）
        if (!STATEMENT_TAGS.contains(tag.getName())) return null;
        if (tag.getParentTag() == null || !"mapper".equals(tag.getParentTag().getName())) return null;
        // F36（T-PerfSweep16）：单次取 state，总闸与组显隐共用（原 gutterEnabled + enabledFor
        // 双路径每到达元素 3 次 app 级查找收敛为 1 次）
        PluginSettings.State gutterState;
        try {
            gutterState = PluginSettings.getInstance().getState();
        } catch (Throwable e) { // Kotlin runCatching.getOrNull() 语义
            gutterState = null;
        }
        if (gutterState != null && !gutterState.getShowGutterIcon()) return null;
        if (!GutterGroups.enabledFor(getClass(), gutterState)) return null; // R2 分组显隐
        // F2（T-GutterFirstOpenDelay）：三条预热链合并为一个调度点——工程 smart 后延迟
        // `sqlvis.gutter.warmDelayMs`（默认 5000ms；0 = 旧行为立即踢）再踢一次，避免冷打开窗口里
        // 与快/慢趟 pass、索引重建抢 BGT（实测首开重活：反查索引 3337ms + 跨 ORM 回补 15017ms +
        // assembly warm 17095ms）。调度语义、边角与回退通道见 GutterWarmScheduler 的 KDoc。
        try {
            GutterWarmScheduler.onGutterFirstRender(tag);
        } catch (Throwable ignored) {
            // 预热是有价值非必需：调度链任何失败都不影响图标本体
        }
        // 七参构造器（2020.3+）：末参 accessibleNameProvider 供屏幕阅读器使用
        return new LineMarkerInfo<PsiElement>(
                element,
                element.getTextRange(),
                SQL_PREVIEW_ICON,
                elt -> MpSqlVisualizerBundle.message("gutter.xml.tooltip"),
                XmlGutterNavigationHandler.INSTANCE,
                GutterIconRenderer.Alignment.CENTER,
                () -> MpSqlVisualizerBundle.message("gutter.xml.accessible.name")
        );
    }

    /** 点击处理：后台解析 + 渲染（EDT 禁止 PSI 慢操作），结果走统一展示入口。 */
    private static final class XmlGutterNavigationHandler implements GutterIconNavigationHandler<PsiElement> {
        static final XmlGutterNavigationHandler INSTANCE = new XmlGutterNavigationHandler();

        @Override
        public void navigate(MouseEvent e, PsiElement elt) {
            XmlTag tag = elt.getParent() instanceof XmlTag ? (XmlTag) elt.getParent() : null;
            if (tag == null) return;
            XmlFile file = tag.getContainingFile() instanceof XmlFile ? (XmlFile) tag.getContainingFile() : null;
            if (file == null) return;
            previewStatementTag(elt.getProject(), null, () -> new kotlin.Pair<>(file, tag));
        }
    }

    private static final Icon SQL_PREVIEW_ICON =
            IconLoader.getIcon("/icons/sqlGutter.svg", XmlSqlGutterLineMarkerProvider.class);

    private static final com.intellij.openapi.diagnostic.Logger LOG =
            com.intellij.openapi.diagnostic.Logger.getInstance(XmlSqlGutterLineMarkerProvider.class);

    /**
     * A5 任务 B：mapper 语句 tag → 纯文本链的锚点（{@code id} + {@code databaseId}，空属性归一为 null）。
     * 有 PSI 依赖，故不入 {@code xml} 纯文本包（XmlStatementAnchor 只存数据；laneB 已落）。
     */
    static cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor statementAnchorOf(@NotNull XmlTag tag) {
        String id = tag.getAttributeValue("id");
        String databaseId = tag.getAttributeValue("databaseId");
        return new cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor(
                id, databaseId != null && !databaseId.isBlank() ? databaseId : null);
    }

    /**
     * A5 任务 C：候选分发（与 {@code ConvertToSqlAction.tryMapperXmlMethodFallback} 同款，两侧共用本函数）——
     * 0 → false（调用方自决：「未找到」提示 or 继续回落）；1 → 直出预览 + true；
     * 多 → 弹 {@link SqlSelectionDialog}（行文案见 {@link #xmlStatementSelectionRows}），选中后预览 + true。
     *
     * <p><b>必须在 EDT 调用</b>（弹窗）；候选解析由调用方在 ReadAction / 后台线程里完成
     * （与 {@code ConvertToSqlAction.mapperXmlTagsFor} 同款，L110 红线：EDT 不查索引）。</p>
     */
    static boolean previewStatementTags(@NotNull Project project,
                                        @NotNull List<XmlTag> tags,
                                        @Nullable String sourceLocation) {
        switch (candidateDispatch(tags)) {
            case NONE -> {
                return false;
            }
            case SINGLE -> previewStatementTag(project, sourceLocation,
                    () -> tagAndFile(tags.get(0)));
            case MULTIPLE -> {
                List<SqlSelectionDialog.Row> rows = xmlStatementSelectionRows(tags);
                new SqlSelectionDialog<>(project, tags, rows, (XmlTag selected) ->
                        previewStatementTag(project, sourceLocation, () -> tagAndFile(selected))).show();
            }
        }
        return true;
    }

    /** 候选数 → 分发档（拆成纯函数供单测断言「多 → 选择器 / 1 → 直出」；弹窗本身不便在测试里 show）。 */
    @NotNull
    static StatementCandidateDispatch candidateDispatch(@NotNull List<XmlTag> tags) {
        if (tags.isEmpty()) return StatementCandidateDispatch.NONE;
        if (tags.size() == 1) return StatementCandidateDispatch.SINGLE;
        return StatementCandidateDispatch.MULTIPLE;
    }

    /**
     * 候选行文案（A5 任务 C 抽公共：gutter 方法行与 {@code ConvertToSqlAction} 兜底<b>逐字一致</b>，
     * 摘要形如 {@code select [mysql]（XML 第 12 行）}，详情为该语句正文）。
     */
    @NotNull
    static List<SqlSelectionDialog.Row> xmlStatementSelectionRows(@NotNull List<XmlTag> tags) {
        List<SqlSelectionDialog.Row> rows = new ArrayList<>(tags.size());
        for (XmlTag tag : tags) {
            String databaseId = tag.getAttributeValue("databaseId");
            int line = 0;
            try {
                if (tag.getContainingFile() != null && tag.getContainingFile().getViewProvider() != null
                        && tag.getContainingFile().getViewProvider().getDocument() != null) {
                    line = tag.getContainingFile().getViewProvider().getDocument()
                            .getLineNumber(tag.getTextRange().getStartOffset()) + 1;
                }
            } catch (Throwable ignored) {
                // 行号取不到（PSI 失效）按 0 处理，与 ConvertToSqlAction 同口径
            }
            StringBuilder label = new StringBuilder();
            label.append(tag.getName());
            if (databaseId != null && !databaseId.isBlank()) {
                label.append(" [").append(databaseId).append(']');
            }
            label.append("（XML 第 ").append(line).append(" 行）");
            rows.add(SqlSelectionDialog.Row.of(label.toString(), tag.getText()));
        }
        return rows;
    }

    /** tag → (文件, tag)：解析闭包只认 mapper 文件里的 tag，其余形态按「未找到」处理。 */
    private static kotlin.Pair<XmlFile, XmlTag> tagAndFile(@NotNull XmlTag tag) {
        return tag.getContainingFile() instanceof XmlFile file
                ? new kotlin.Pair<>(file, tag) : null;
    }

    /**
     * 语句标签的预览入口（T-MapperMethodSqlPreview）：XML 语句行与 Mapper 接口方法行共用，
     * 保证两处点击的装配与渲染逐字节一致（动态 SQL、参数表、<code>&lt;include&gt;</code>、
     * <code>${}</code> 注入都在同一条链上）。
     *
     * <p>{@code resolve} 在 {@link SqlPreviewService#previewAsync} 的 ReadAction 内执行——两处调用方
     * 锚点形态不同（XML 侧叶子直接给 tag；Java 侧方法名要先解析出同名语句），把解析放在后台，
     * EDT 上不做 PSI 慢操作。解析不到返回 null，按「未找到」轻提示（不制造点了必空的入口）。</p>
     */
    public static void previewStatementTag(
            @NotNull Project project,
            @Nullable String sourceLocation,
            @NotNull Function0<kotlin.Pair<XmlFile, XmlTag>> resolve) {
        java.util.concurrent.atomic.AtomicReference<cn.song.mybatisplus.visualizer.context.PreviewSourceContext> contextRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        SqlPreviewService.previewAsync(project, () -> {
            kotlin.Pair<XmlFile, XmlTag> resolved = resolve.invoke();
            if (resolved == null) return null;
            XmlFile file = resolved.getFirst();
            XmlTag tag = resolved.getSecond();
            long t0 = System.currentTimeMillis();
            var context = XmlPreviewService.INSTANCE.resolveSourceContext(file, tag, null);
            contextRef.set(context);
            long t1 = System.currentTimeMillis();
            // T-StartupReadLockFreeze §十八（2026-11-13 14:48 真机）：索引期**不做**实体/表上下文解析。
            // 它依赖索引，冷启动时会跟着 JavaBuilder/索引一起等——实测「点击 → compute 开始」11s，
            // 其中 8s 是 IDE 在建索引/编译，而我们这段闭包就排在哪里等读锁；
            // 实体上下文只影响补全提示（表/列来源），缺席不影响 SQL 预览本身。
            boolean dumb;
            try {
                dumb = com.intellij.openapi.project.DumbService.isDumb(project);
            } catch (Throwable t) {
                dumb = false;
            }
            // §二十：预览打开不解析联表候选（实测 2~3s、最终只得 1 个候选），候选留给补全触发时再算
            var src = dumb ? null
                    : XmlSqlCompletionContextResolver.INSTANCE.resolveXml(project, tag, false);
            long t2 = System.currentTimeMillis();
            LOG.info(
                    "[open-perf] pre-assembly: sourceCtx=" + (t1 - t0) + "ms completion=" + (t2 - t1)
                            + "ms dumb=" + dumb
                            + (dumb ? "（索引未就绪，已跳过实体上下文）" : ""));
            SqlCompletionContext entity = null;
            var main = src != null ? src.getMain() : null;
            if (main != null) {
                entity = new SqlCompletionContext(main.tableName, main.columns, main.tableAlias,
                        main.columnComments, main.tableComment, src.getCandidates());
            }
            return XmlPreviewService.INSTANCE.preview(
                    file.getText(),
                    tag.getAttributeValue("id"),
                    project,
                    entity,
                    context,
                    // A5 任务 B：传**这个 tag 的锚点**（id + databaseId）——只传 id 时预览链会按 id 取
                    // 文档序首条，同 id 的 `[mysql]` 变体永远渲染成默认版正文（真缺陷根因）。
                    // ⚠ 六参重载（含 statementAnchor）由 ui 车道 XmlPreviewService 增量同步提供；
                    //   本车道与其同仓不同文件，主控合并时两件同入即编译闭合。
                    statementAnchorOf(tag));
        }, result -> {
            // master 默认参展开：sourceLocation + sourceContext（autoParseOnPaste=false）
            SqlPreviewService.showResult(project, result, sourceLocation, contextRef.get(), false);
            return kotlin.Unit.INSTANCE;
        });
    }

    /**
     * F2（T-GutterFirstOpenDelay）：三条预热链的统一踢出点，{@link GutterWarmScheduler} 到点
     * （或立即踢回退通道）时调用，顺序与原「首渲染直踢」一致；链内部各自去重、失败静默。
     */
    public static void kickFileWarmers(@NotNull XmlTag tag) {
        // T-PreviewOpenPerfM2 M11：MBG Example 语句的首次预览慢在 M2 引用检索（真机 1628~2042ms，
        // 弹窗 2.7~4.6s），第二次起只有 200ms 级。渲染 gutter 时顺手在后台预取一次——用户从
        // 「看到图标」到「点开」通常有秒级延迟，届时缓存已热；不改变任何交互，失败静默。
        try {
            prefetchMbgExample(tag);
        } catch (Throwable ignored) {
        }
        // §二十七：文件首次渲染 gutter 时后台预热一次「补全上下文」（实体解析冷态实测 13.3s）。
        // 原来这笔成本压在点击预览里（pre-assembly:completion=13280ms）；挪到文件打开时，
        // 用户真去点预览/补全时已经是热态。每个文件只做一次，dumb 期跳过（等下次渲染再试）。
        try {
            warmCompletionContextOnce(tag);
        } catch (Throwable ignored) {
        }
        // T-PreviewAssemblyWarm：同一信号再预热一次**装配**（只算不建 UI，结果丢弃）——把首次预览里
        // 那 351ms 的冷类加载/JIT 提前消化掉；与上面 ctx 预热不同文件级去重、互不替代。
        // 开关：Registry `sqlvis.preview.assemblyWarm`（默认开）；dumb 期跳过；失败静默。
        try {
            cn.song.mybatisplus.visualizer.ui.PreviewAssemblyWarm.warmOnce(tag);
        } catch (Throwable ignored) {
        }
    }

    /**
     * M11 预取入口：只对 MBG Example 形态（parameterType 以 Example 结尾）的语句触发，
     * 其余语句（普通 mapper SQL）M2 根本不参与，预取纯属白烧。
     * （F2 起从实例方法挪进 companion——统一踢出点 kickFileWarmers 在 companion，三条链须同域。）
     */
    private static void prefetchMbgExample(@NotNull XmlTag tag) {
        // 只预取 select：真机上 countByExample / deleteByExample 这些语句多数没有调用点，
        // 预取它们只会白烧一轮检索（实测 6 秒内同一语句重跑 4 轮）。
        if (!"select".equals(tag.getName())) {
            return;
        }
        String paramType = tag.getAttributeValue("parameterType");
        if (paramType == null || !paramType.endsWith("Example")) {
            return;
        }
        String id = tag.getAttributeValue("id");
        if (id == null) {
            return;
        }
        String namespace = tag.getParentTag() != null ? tag.getParentTag().getAttributeValue("namespace") : null;
        if (namespace == null) {
            return;
        }
        cn.song.mybatisplus.visualizer.ui.MbgExampleCallResolver.prefetch(tag.getProject(), namespace, id);
    }

    /**
     * §二十七：已预热过补全上下文的文件（按 VirtualFile.url，每文件一次）。
     * T-PerfSweep32 券02 补登（性能分析第九期 §5.2）：会话级、无失效、键=文件 URL 无撞键面、
     * 量级=每文件一条——登记即可，不做项目身份改造（与 PreviewAssemblyWarm.warmedFiles 同档）。
     */
    private static final java.util.Set<String> WARMED_CONTEXT_FILES =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * T-PerfSweep34 券03（2026-11-26 第十一期性能调研 §4.3）：每项目的补全上下文预热额度。
     *
     * <p>背景：同一条 kickFileWarmers 信号踢出的另一条链（{@code PreviewAssemblyWarm.warmOnce}）有
     * {@code WARM_FILES_PER_PROJECT = 2} 的每项目额度，而<b>更贵的</b>本链（历史实测冷态 13.3s，
     * {@code pre-assembly:completion=13280ms}）只有「每文件一次」去重、<b>没有项目级预算</b>——用户
     * 冷启动后连续打开 10 个 mapper 就会踢 10 次实体解析预热。此处补上与装配预热对齐的额度。</p>
     *
     * <p>键用 {@code project.locationHash}（与 PreviewAssemblyWarm.usedPerProject 同口径）：会话级、
     * 项目关闭残留一条 map entry（量级可忽略，键含位置哈希无跨项目撞键面）。</p>
     */
    private static final java.util.Map<String, java.util.concurrent.atomic.AtomicInteger> CTX_WARM_BUDGET_PER_PROJECT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 每项目预热额度（与装配预热对齐；取值依据见计划 §券03 的 P-2，暖态实测后再调）。 */
    static final int CTX_WARM_FILES_PER_PROJECT = 2;

    /**
     * 后台预热补全上下文（实体解析 + 参数名）。**不解析联表候选**（那条另有预热链）。
     * 读动作走 nonBlocking + inSmartMode：等索引不持读锁，可取消。
     */
    private static void warmCompletionContextOnce(@NotNull XmlTag tag) {
        Project project = tag.getProject();
        String fileUrl = tag.getContainingFile() != null && tag.getContainingFile().getVirtualFile() != null
                ? tag.getContainingFile().getVirtualFile().getUrl() : null;
        if (fileUrl == null) {
            return;
        }
        if (!WARMED_CONTEXT_FILES.add(fileUrl)) {
            return;
        }
        // T-PerfSweep34 券03：加每项目额度（CTX_WARM_FILES_PER_PROJECT）——超限即退并回滚
        // 去重标记，与 PreviewAssemblyWarm 的额度口径一致；失败/取消/索引期同样回滚额度，
        // 保证「踢没成功不占额度」。
        java.util.concurrent.atomic.AtomicInteger used = CTX_WARM_BUDGET_PER_PROJECT
                .computeIfAbsent(project.getLocationHash(), k -> new java.util.concurrent.atomic.AtomicInteger());
        if (used.incrementAndGet() > CTX_WARM_FILES_PER_PROJECT) {
            used.decrementAndGet();
            WARMED_CONTEXT_FILES.remove(fileUrl);
            return;
        }
        boolean dumb;
        try {
            dumb = com.intellij.openapi.project.DumbService.isDumb(project);
        } catch (Throwable t) {
            dumb = false;
        }
        if (dumb) {
            // 索引期不预热，等下一次渲染再试——额度一并退回，不占预算。
            used.decrementAndGet();
            WARMED_CONTEXT_FILES.remove(fileUrl);
            return;
        }
        long started = System.currentTimeMillis();
        com.intellij.openapi.application.ReadAction.nonBlocking(() -> {
            XmlSqlCompletionContextResolver.INSTANCE.resolveXml(project, tag, false);
            return kotlin.Unit.INSTANCE;
        })
                .inSmartMode(project)
                .expireWith(project)
                .submit(com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService())
                .onSuccess(r ->
                        LOG.info("[open-perf] ctx warm done in " + (System.currentTimeMillis() - started)
                                + "ms file=" + fileUrl))
                .onError(t -> {
                    used.decrementAndGet();
                    WARMED_CONTEXT_FILES.remove(fileUrl);
                    LOG.info("[open-perf] ctx warm fail " + t.getClass().getSimpleName() + ": " + t.getMessage());
                });
    }

    /**
     * T-M29.6：选择区内 mapper 语句候选（tag 起始 offset 在选区范围内，按 offset 排序）——
     * ConvertToSqlAction 选择区候选交互复用（与 Java 选择区候选语义一致：语句开头在选择区内才计入）；
     * 纯 PSI 遍历零 resolve。
     *
     * @param file  待扫描的 XML 文件
     * @param start 选区起始 offset（含）
     * @param end   选区结束 offset（不含）
     * @return 命中的 mapper 语句标签列表（按起始 offset 升序）
     */
    public static List<XmlTag> statementsInRange(XmlFile file, int start, int end) {
        List<XmlTag> all = new ArrayList<>(PsiTreeUtil.collectElementsOfType(file, XmlTag.class));
        List<XmlTag> result = new ArrayList<>();
        for (XmlTag it : all) {
            if (STATEMENT_TAGS.contains(it.getName())
                    && it.getTextRange().getStartOffset() >= start
                    && it.getTextRange().getStartOffset() < end) {
                result.add(it);
            }
        }
        result.sort(Comparator.comparingInt(t -> t.getTextRange().getStartOffset()));
        return result;
    }
}

/**
 * A5 任务 C：同名语句候选的分发档（0 未找到 / 1 直出 / 多 弹选择器）。
 *
 * <p>从 {@link XmlSqlGutterLineMarkerProvider#previewStatementTags} 里拆出来只为可测：真实弹窗在单测里
 * {@code show()} 会阻塞，行为面只能断言「多候选会走选择器分支」+ 行数/行文案，再配合源码守卫钉住分支。</p>
 */
enum StatementCandidateDispatch {
    NONE, SINGLE, MULTIPLE
}
