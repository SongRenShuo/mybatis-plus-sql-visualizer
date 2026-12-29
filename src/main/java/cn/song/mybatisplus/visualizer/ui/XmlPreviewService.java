package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.context.ActualSqlPsiResolver;
import cn.song.mybatisplus.visualizer.context.PreviewSourceContext.ModuleIdentityResolution;
import cn.song.mybatisplus.visualizer.context.ModuleIdentityResolver;
import cn.song.mybatisplus.visualizer.context.PreviewSourceContext;
import cn.song.mybatisplus.visualizer.context.PreviewSourceContext.PreviewSourceOrigin;
import cn.song.mybatisplus.visualizer.context.PreviewSourceContext.SqlPsiResolution;
import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.psi.XmlCrossNsFragmentResolver;
import cn.song.mybatisplus.visualizer.sql.DialectRegistry;
import cn.song.mybatisplus.visualizer.sql.ParamHint;
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer;
import cn.song.mybatisplus.visualizer.sql.interceptor.PaginationSimulator;
import cn.song.mybatisplus.visualizer.ui.highlight.SqlCompletionContext;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.xml.CrossNamespaceFragments;
import cn.song.mybatisplus.visualizer.xml.MockObject;
import cn.song.mybatisplus.visualizer.xml.ParameterMapping;
import cn.song.mybatisplus.visualizer.xml.ParamTypeInfo;
import cn.song.mybatisplus.visualizer.xml.RenderedXmlSql;
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander;
import cn.song.mybatisplus.visualizer.ui.XmlEwResolver;
import cn.song.mybatisplus.visualizer.xml.XmlMapperModel;
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser;
import cn.song.mybatisplus.visualizer.xml.XmlParseException;
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel;
import cn.song.mybatisplus.visualizer.xml.XmlPreviewProfile;
import cn.song.mybatisplus.visualizer.xml.XmlScriptException;
import cn.song.mybatisplus.visualizer.xml.XmlStatement;
import cn.song.mybatisplus.visualizer.xml.XmlStatementKind;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * XML 预览服务（T-M24-04）：mapper 文件文本 → 语句 → 预览模型 → PreviewResult。
 *
 * 纯函数（fileText 输入，无 PSI 依赖），gutter / Action 负责取文件文本与定位语句 id；
 * 弹窗与面板完全复用 SqlPreviewService.showResult 链路。
 *
 * <ul>
 * <li>参数对照表复用 {@link ParameterReplacer#buildParamTable}（`#{}` 属性名清单，顺序对应 `?`）；</li>
 * <li>T-M25.2：传入 project 时解析 `@class@field` 静态常量引用（用户项目常量类字段初始值，
 * 经 PSI 常量求值器取值）注入渲染——MyBatis mapper 常见 OGNL 常量写法。</li>
 * <li>T-IC-02：传入 project 时另经 {@link XmlCrossNsFragmentResolver} 解析跨命名空间 include
 * （`refid="otherNamespace.sqlId"`）并注入展开；无 project（纯文本链）传空表，
 * 行为与改动前逐字节一致。</li>
 * </ul>
 */
public final class XmlPreviewService {

    public static final XmlPreviewService INSTANCE = new XmlPreviewService();

    private static final Pattern WHITESPACE_REGEX = Pattern.compile("\\s+");
    /** T-M25.2：OGNL 静态字段引用 `@类全名@字段名`（类名可含 `$` 内部类）。 */
    private static final Pattern STATIC_REF_REGEX = Pattern.compile("@([A-Za-z_$][\\w.$]*)@(\\w+)");

    private XmlPreviewService() {
    }

    @NotNull
    public PreviewResult preview(@NotNull String fileText, @Nullable String statementId) {
        return preview(fileText, statementId, null, null, null);
    }

    @NotNull
    public PreviewResult preview(@NotNull String fileText, @Nullable String statementId, @Nullable Project project) {
        return preview(fileText, statementId, project, null, null);
    }

    @NotNull
    public PreviewResult preview(@NotNull String fileText, @Nullable String statementId,
                                 @Nullable Project project, @Nullable SqlCompletionContext entityContext) {
        return preview(fileText, statementId, project, entityContext, null);
    }

    /** Kotlin 默认参数等价重载：{@code sourceContext} 缺省 null。 */
    @NotNull
    public PreviewResult preview(@NotNull String fileText, @Nullable String statementId,
                                 @Nullable Project project, @Nullable SqlCompletionContext entityContext,
                                 @Nullable PreviewSourceContext sourceContext) {
        return preview(fileText, statementId, project, entityContext, sourceContext, null);
    }

    /**
     * T-PreviewDatabaseIdAnchored（A5 任务 B）：带语句锚点的预览入口。
     *
     * <p>传入 {@code statementAnchor} 时优先按锚点精确命中（{@code id} 与 {@code databaseId} 一并比对，
     * {@code databaseId == null} 即默认版），命中不到再退回既有「按 statementId 取首条」——旧调用方不传，
     * 行为逐字节不变。缺此参数时同 {@code id} 的多方言变体永远渲染文档序第一条（默认版），
     * 是 A5 定性缺陷的根因。</p>
     */
    @NotNull
    public PreviewResult preview(@NotNull String fileText, @Nullable String statementId,
                                 @Nullable Project project, @Nullable SqlCompletionContext entityContext,
                                 @Nullable PreviewSourceContext sourceContext,
                                 @Nullable cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor statementAnchor) {
        // A5 任务 B：重算必须带上同一个锚点，否则「索引落地后刷新」会把用户选中的方言变体
        // 悄悄换回文档序第一条（默认版）——锚点经 m2Await 闭包透传（见下方 retry 构造）。
        return previewInternal(fileText, statementId, project, entityContext, sourceContext, statementAnchor);
    }

    /**
     * O-145 W1：只在选定的 mapper 语句域解析实际 SQL 注入；文件内其他语句不能充当 owner。
     * 光标不在该语句内时不传精确偏移，由解析器完整扫描 owner 并对多注入返回歧义。
     * 仅在本次预览中携带 PSI，不写入模型、面板或历史。
     */
    @NotNull
    public PreviewSourceContext resolveSourceContext(@NotNull XmlFile file, @NotNull XmlTag tag,
                                                     @Nullable Integer caretOffset) {
        Project project = file.getProject();
        return cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(() -> {
            boolean validOwner = tag.isValid() && tag.getContainingFile() == file
                    && tag.getParentTag() != null && "mapper".equals(tag.getParentTag().getName())
                    && ("select".equals(tag.getName()) || "insert".equals(tag.getName())
                    || "update".equals(tag.getName()) || "delete".equals(tag.getName()));
            Integer offset = caretOffset;
            if (offset != null && !(validOwner
                    && offset >= tag.getTextRange().getStartOffset()
                    && offset < tag.getTextRange().getEndOffset())) {
                offset = null;
            }
            SqlPsiResolution resolution = validOwner
                    ? ActualSqlPsiResolver.resolve(file, tag, offset)
                    : SqlPsiResolution.None.INSTANCE;
            ModuleIdentityResolution module = file.getVirtualFile() != null
                    ? ModuleIdentityResolver.resolve(project, file.getVirtualFile())
                    : null;
            if (module == null) {
                module = PreviewSourceContext.ModuleIdentityResolution.None.INSTANCE;
            }
            return new PreviewSourceContext(
                    project,
                    PreviewSourceOrigin.XML,
                    file,
                    file.getVirtualFile(),
                    resolution,
                    module);
        });
    }

    @NotNull
    private PreviewResult previewInternal(@NotNull String fileText, @Nullable String statementId,
                                          @Nullable Project project, @Nullable SqlCompletionContext entityContext,
                                          @Nullable PreviewSourceContext sourceContext,
                                          @Nullable cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor statementAnchor) {
        // R12 T-PaginationSim：解析产物三元组（namespace/语句 id/语句类型）透出 try 块——分页模拟后处理用
        ParsedRef[] parsedRef = new ParsedRef[1];
        XmlPreviewModel model;
        List<String> staticWarnings;
        // T-StartupReadLockFreeze §14.8：本轮 M2 是否转后台（决定要不要挂「解析落地后重算」）
        String[] m2AwaitKey = {null};
        try {
            // T-PreviewParseOnce（master T3 同段）：一次整份解析 → 先扫 include → 跨命名空间片段 →
            // 在**同一份 DOM** 上建模。旧路径 resolve(fileText) + parse(fileText) 会解析两次。
            XmlMapperParser parser = new XmlMapperParser();
            org.w3c.dom.Document document = parser.parseDocument(fileText);
            cn.song.mybatisplus.visualizer.xml.XmlIncludeScan scan =
                    XmlMapperParser.containsIncludeTag(fileText) ? parser.scanIncludes(document) : null;
            CrossNamespaceFragments crossNamespace = XmlCrossNsFragmentResolver.INSTANCE.resolve(scan, project);
            XmlMapperModel parsed = parser.parse(document, crossNamespace);
            // T-PreviewDatabaseIdAnchored（A5 任务 B）：锚点精确命中优先（id + databaseId 同比），
            // 命中不到退回既有「按 statementId 取首条」，再退回文件首条（容错不变）。
            XmlStatement statement = selectStatement(parsed.statements(), statementId, statementAnchor);
            if (statement == null) {
                return emptyResult("未找到可预览的 SQL 语句（mapper 中无 select/insert/update/delete）。");
            }
            parsedRef[0] = new ParsedRef(parsed.namespace(), statement.id(), statement.kind());
            List<String> warnings = new ArrayList<>();
            // T-BindStaticRefCrossNs：静态常量扫描域必须与渲染域一致。跨命名空间 include 的片段在
            // 解析期被展开进语句树（T-IC-02），但片段文本在**另一个文件**里——只扫当前文件会把
            // 片段内 `<bind value="@类@字段"/>` 漏出注入表（表现：同语句里本地 bind 正常、
            // 片段内 bind 求值为空）。无跨命名空间引用时 fragments 为空表，本次扫描与改动前一致。
            List<String> staticTexts = new ArrayList<>(1 + crossNamespace.fragments().size());
            staticTexts.add(fileText);
            staticTexts.addAll(crossNamespace.fragments().values());
            Map<String, Object> staticValues = resolveStaticFields(staticTexts, project, warnings);
            // O-77 T-EwStatementScope：占位按语句域扫描（statement.rawText），他语句占位不再记账到本语句
            Map<String, Object> ewBindings = resolveEwPlaceholders(fileText, statement.rawText(), parsed.namespace(), statement.id(), project, warnings);
            // T-M29.5 / T-PT-01：mapper 方法参数类型 → 类型类别映射（引号由类别派生；
            // Map/解析失败不含键 → 面板兜底引号、无占位提示）
            Map<String, ParamTypeInfo> paramTypes = XmlParamTypeResolver.INSTANCE.resolveTypes(project, parsed.namespace(), statement.id());
            // T-MbgExamplePreview R5：parameterType → MBG Example profile
            XmlPreviewProfile profile = resolveExampleProfile(project, statement.parameterType(), parsed.namespace());
            // T-PreviewOpenPerfM2 M8：dumb mode 跳过 M2
            boolean m2Allowed = project != null && !isDumb(project);
            // T-StartupReadLockFreeze §14.8：首开只读缓存；未命中转后台并挂「落地后重算」。
            Map<String, List<MockObject>> cachedM2 = null;
            if (profile != null && m2Allowed) {
                cachedM2 = MbgExampleCallResolver.resolveCachedOnly(project, parsed.namespace(), statement.id());
                if (cachedM2 == null) {
                    m2AwaitKey[0] = MbgExampleCallResolver.warmForPreview(project, parsed.namespace(), statement.id());
                }
            }
            Map<String, List<MockObject>> collectionElements = cachedM2 != null ? new HashMap<>(cachedM2) : Map.of();
            // A5 后续：锚点精确命中时变体名随模型走（meta 行回显 [mysql]，默认语句恒 null）
            model = XmlPreviewModel.from(statement, parsed.errors(), Set.of(), staticValues, ewBindings, Map.of(), paramTypes, profile, collectionElements)
                    .withVariantDatabaseId(anchoredVariantDatabaseId(statement, statementAnchor));
            staticWarnings = warnings;
        } catch (XmlParseException e) {
            return emptyResult(e.getMessage() != null ? e.getMessage() : "XML 解析失败。");
        } catch (XmlScriptException e) {
            return emptyResult(e.getMessage() != null ? e.getMessage() : "SQL 脚本解析失败。");
        }

        // 面板口径：本轮基线渲染错误由 xmlErrors 单独显示，不并入 warning（toResult 传 false）。
        // D330（拍板 2）：合法位 <selectKey> 被摘除后必须留痕——无失败档时产出 ℹ 信息级说明。
        // 跨车道依赖注记：selectKeys 生产段（XmlStatement.selectKeys / D330 parser 摘除）归 laneB
        // xml 面（a1d7caba3）；laneB 合并前本链拿到的是无 selectKeys 的旧模型 → 恒空表，行为等于改动前。
        List<String> d330Notes = selectKeyNotes(model);
        PreviewResult preview = toResult(model, staticWarnings, entityContext, false);
        if (!d330Notes.isEmpty()) {
            List<String> merged = new ArrayList<>(staticWarnings);
            merged.addAll(d330Notes);
            // master：ℹ 档＝「无失败档、只有信息级说明」；模型解析错误在时不得冒充 ℹ
            boolean informational = staticWarnings.isEmpty() && model.getErrors().isEmpty();
            preview = preview.withWarning(String.join("；", merged), informational);
        }
        PreviewResult result = preview;
        if (project != null) {
            PreviewSourceContext contextForDecision = sourceContext != null && project.equals(sourceContext.project())
                    ? sourceContext
                    : null;
            cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision decision =
                    contextForDecision != null
                            ? DialectRegistry.INSTANCE.decision(contextForDecision)
                            : DialectRegistry.INSTANCE.decision(project);
            result = copyWithDialectDecision(preview,
                    DialectRegistry.INSTANCE.byName(decision.dialectName()), decision);
        }

        ParsedRef ref = parsedRef[0];
        PreviewResult finalResult = ref == null ? result : applyPagination(
                result,
                project,
                ref.namespace(),
                ref.statementId(),
                ref.kind());
        // T-PreviewPerfAdviceWiring（UI-1202-01）：XML 链此前不填 perfWarnings，面板「性能建议」整行
        // 静默缺失。收口到公共扩展——方言取本链已写入的 renderedDialect（与面板同源），只有 SELECT 分析。
        finalResult = SqlPreviewServiceEnhancementsKt.withPerfAdvice(
                finalResult, project, sourceContext != null ? sourceContext.hostPsiFile() : null);
        if (m2AwaitKey[0] == null) return finalResult;
        // T-StartupReadLockFreeze §14.8：M2 已转后台 —— 带上等待 key，面板在解析落地后重算刷新。
        // A5 任务 B：重算必须带上同一个锚点（变体不漂回默认版，见 preview KDoc）。
        final String anchorStatementId = statementId;
        final cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor anchor = statementAnchor;
        kotlin.jvm.functions.Function0<PreviewResult> retry = () ->
                preview(fileText, anchorStatementId, project, entityContext, sourceContext, anchor);
        return copyWithM2Await(finalResult, m2AwaitKey[0], retry);
    }

    /**
     * T-PreviewDatabaseIdAnchored（A5 任务 B）：从解析结果里取出要渲染的语句。
     *
     * 取值顺序（新增锚点只<b>插队</b>，不改变旧语义）：
     * 1. anchor 精确命中：{@code id} 与 {@code databaseId} 同时相等（null 即默认版）——
     *    「选中哪个 tag 就渲染哪个 tag」；同 id 同 databaseId 的非法配置按文档序首条；
     * 2. 退回既有规则：按 statementId 取首条；
     * 3. 再退回文件首条语句（statementId 为 null / 未命中的历史行为）；
     * 4. 一条语句都没有 → null（调用方给「mapper 中无语句」提示）。
     *
     * 锚点命中失败（例如文件被外部改成只有变体）走 2/3，绝不返回空结果——旧调用方的容错不变。
     */
    @Nullable
    static XmlStatement selectStatement(@NotNull List<XmlStatement> statements,
                                        @Nullable String statementId,
                                        @Nullable cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor anchor) {
        if (anchor != null) {
            String anchorDatabaseId = statementDatabaseId(anchor.databaseId());
            for (XmlStatement s : statements) {
                String dbId = statementDatabaseId(statementDatabaseId(s));
                if (java.util.Objects.equals(s.id(), anchor.id())
                        && java.util.Objects.equals(dbId, anchorDatabaseId)) {
                    return s;
                }
            }
        }
        if (statementId != null) {
            for (XmlStatement s : statements) {
                if (statementId.equals(s.id())) return s;
            }
        }
        for (XmlStatement s : statements) return s;
        return null;
    }

    /**
     * A5 支撑：{@code XmlStatement.databaseId()} 访问（跨车道依赖登记——字段归 laneB xml 面；
     * laneB 合并前恒 null = 每条语句都是默认版，锚点精确命中退化为「按 id 取首条」= 旧行为）。
     */
    @Nullable
    private static String statementDatabaseId(@Nullable XmlStatement statement) {
        return statementDatabaseIdReflect(statement);
    }

    @Nullable
    private static String statementDatabaseId(@Nullable String databaseId) {
        return databaseId;
    }

    @Nullable
    private static String statementDatabaseIdReflect(@Nullable XmlStatement statement) {
        if (statement == null) return null;
        try {
            Object v = statement.getClass().getMethod("databaseId").invoke(statement);
            return v instanceof String s ? s : null;
        } catch (Throwable t) {
            return null; // laneB 的 databaseId 字段合并前恒 null（旧行为）
        }
    }

    /**
     * A5 后续（真机 §6.11 #11-A5）：锚点精确命中时的变体名（meta 行回显 {@code [mysql]} 后缀）。
     * 命中的语句与锚点 databaseId 一致才返回——默认语句与「按 id 取首条」旧回退路径一律 null
     * （用户没做过选择，标出变体会让人以为自己在选择器里挑过）。
     */
    @Nullable
    static String anchoredVariantDatabaseId(@Nullable XmlStatement statement,
                                            @Nullable cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor anchor) {
        if (statement == null || anchor == null) return null;
        if (!java.util.Objects.equals(statement.id(), anchor.id())) return null;
        // laneB 合并前走反射（5 组件 record 无 databaseId 组件 → 恒 null = 恒不命中，meta 行不标变体）。
        String databaseId = statementDatabaseId(statement);
        if (!java.util.Objects.equals(databaseId, anchor.databaseId())) return null;
        // master 语义 statement.databaseId?.takeIf { it.isNotBlank() }
        return databaseId != null && !databaseId.isBlank() ? databaseId : null;
    }

    /**
     * D330（拍板 2）：被摘除的 {@code <selectKey>} 的信息级说明（面板横幅走 ℹ 档）。
     *
     * <p><b>跨车道依赖登记</b>：{@code XmlStatement.selectKeys} 生产段（parser 摘除 + 模型透传 +
     * {@code xml.preview.selectKeySkipped.note} 等 bundle keys）归 laneB xml 面（其 a1d7caba3 已落
     * XmlSelectKey/XmlStatementAnchor/XmlStatement.databaseId）。laneB 合并前本树模型无该字段，
     * 本函数恒返回空表 = 行为与改动前逐字节一致；主控合并后在此接
     * {@code model.getSelectKeys()} → {@code MpSqlVisualizerBundle.message("xml.preview.selectKeySkipped.note", …)}
     * 即闭环（文案在 master L338-346）。</p>
     */
    @NotNull
    private static List<String> selectKeyNotes(@NotNull XmlPreviewModel model) {
        // laneB 的 XmlStatement.selectKeys 透传已合入：按 master 拍板 2/3 回显子语句 id 与 order 语义。
        List<String> notes = new ArrayList<>();
        for (cn.song.mybatisplus.visualizer.xml.XmlSelectKey key : model.getSelectKeys()) {
            notes.add(MpSqlVisualizerBundle.message("xml.preview.selectKeySkipped.note",
                    key.id(), selectKeyOrderPhrase(key)));
        }
        return notes;
    }

    /** order 原文回显 + 引擎执行时机；缺省写「order 未写（按 AFTER）」，不做 iBatis 位置推断。 */
    @NotNull
    private static String selectKeyOrderPhrase(@NotNull cn.song.mybatisplus.visualizer.xml.XmlSelectKey key) {
        String timing = MpSqlVisualizerBundle.message(
                key.runBefore() ? "xml.preview.selectKeyOrder.before" : "xml.preview.selectKeyOrder.after");
        return key.order() == null
                ? MpSqlVisualizerBundle.message("xml.preview.selectKeyOrder.default")
                : MpSqlVisualizerBundle.message("xml.preview.selectKeyOrder.explicit", key.order(), timing);
    }

    /** dumb-mode 判定（测试环境 DumbService 不可用时按 false 兜底）。 */
    private static boolean isDumb(Project project) {
        try {
            return DumbService.getInstance(project).isDumb();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 以全参构造器复制 PreviewResult，仅替换 m2AwaitKey / retryWhenIndexReady。 */
    private static PreviewResult copyWithM2Await(PreviewResult src, String m2AwaitKey,
                                                 kotlin.jvm.functions.Function0<PreviewResult> retry) {
        return new PreviewResult(
                src.getSql(), src.getCompactSql(), src.getUnresolvedParams(), src.getParamTable(),
                src.getWrapperType(), src.getTableName(), src.getWarning(), src.getColumns(),
                src.getColumnComments(), src.getTableComment(), src.getPreviewModel(),
                src.getParamHints(), src.getCandidateTables(), src.getBatchModel(),
                src.getXmlModel(), src.getInitialParamValues(), src.getPerfWarnings(),
                src.getFillClauses(), src.getPreviousSql(), src.getPagesColumns(),
                src.getNamedParamHints(), src.getStackDigest(), src.getThreadName(),
                src.isHasDollarRawSegments(), src.getCountSql(), src.getPaginationLimitLine(),
                src.getPlaceholderParamNames(), src.getDuplicateParamNames(),
                src.getDiagramStatement(), src.getHistoryFingerprintSeed(),
                src.getPaginationParamSources(), src.getRenderedDialect(), src.getDialectDecision(),
                src.getHistoryEntryId(), src.getActualSql(), src.getSourceLanguage(), src.getOriginalSql(),
                src.getDegradations(), src.getRuntimeSlots(), retry, m2AwaitKey,
                src.isInformationalWarning(), src.getIbatisParamModel(), src.getRerender(),
                src.getDecidingConsumption(), src.getOtherConsumptions(),
                src.getStatementTypeOptions(), src.getStatementTypeSwitch());
    }

    /** Kotlin data class {@code copy(renderedDialect=…, dialectDecision=…)} 等价：其余字段原样保留。 */
    static PreviewResult copyWithDialectDecision(
            @NotNull PreviewResult src,
            @Nullable cn.song.mybatisplus.visualizer.sql.Dialect renderedDialect,
            @Nullable cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision dialectDecision) {
        return new PreviewResult(
                src.getSql(),
                src.getCompactSql(),
                src.getUnresolvedParams(),
                src.getParamTable(),
                src.getWrapperType(),
                src.getTableName(),
                src.getWarning(),
                src.getColumns(),
                src.getColumnComments(),
                src.getTableComment(),
                src.getPreviewModel(),
                src.getParamHints(),
                src.getCandidateTables(),
                src.getBatchModel(),
                src.getXmlModel(),
                src.getInitialParamValues(),
                src.getPerfWarnings(),
                src.getFillClauses(),
                src.getPreviousSql(),
                src.getPagesColumns(),
                src.getNamedParamHints(),
                src.getStackDigest(),
                src.isHasDollarRawSegments(),
                src.getCountSql(),
                src.getPaginationLimitLine(),
                src.getPlaceholderParamNames(),
                src.getDuplicateParamNames(),
                src.getDiagramStatement(),
                src.getHistoryFingerprintSeed(),
                src.getPaginationParamSources(),
                renderedDialect,
                dialectDecision,
                src.getHistoryEntryId(),
                src.getActualSql());
    }

    /**
     * R12 T-PaginationSim：XML 语句路径的分页拦截器模拟后处理（mapper 接口方法带 Page/IPage 形参时）。
     * 定位形参后委托 {@link #applyPaginationShared}。
     */
    private PreviewResult applyPagination(
            PreviewResult result,
            Project project,
            String namespace,
            String statementId,
            XmlStatementKind kind) {
        try {
            if (!paginationSimEnabled()) return result;
            String paramName = MapperPageParamLocator.fromStatement(project, namespace, statementId);
            if (paramName == null) return result;
            return applyPaginationShared(result, project, paramName, kind);
        } catch (Throwable t) {
            return result;
        }
    }

    /**
     * R12 T-PaginationSim：分页拦截器模拟后处理共享实现（XML 路径与注解路径共用，
     * {@code pageParamName} 非 null 且语句为 SELECT 时生效）。
     *
     * <ul>
     *  <li>SELECT 语句 → 渲染文本尾部追加分页 LIMIT（方言形态，{@link DialectRegistry#effective}；
     *    形参运行时值静态不可得 → {@code LIMIT ?, ?} 占位，参数来源标注 IPage 访问器公式）；</li>
     *  <li>同产出 COUNT 包裹附第二条语句（{@code SELECT COUNT(*) FROM (原SQL) TOTAL}，MP 3.5.17
     *    getOriginalCountSql 逐字节形态，包裹体**不含** LIMIT——运行时 COUNT 先于 LIMIT 执行）；
     *    受 COUNT 子开关 {@link #paginationCountEnabled} 独立控制（T-CountSimToggle，D129：关=只追加
     *    LIMIT 不产 COUNT；总开关在调用方判定，父开关优先）；</li>
     *  <li>语句已含 LIMIT（用户手写，V13c 边界）→ 不重复追加、不产 COUNT（预览保守口径，偏离
     *    MP 运行时「字面拼接」的偏离已登记）；</li>
     *  <li>非 SELECT（INSERT/UPDATE/DELETE）不分页（对齐 T-M29-03「仅 SELECT 生效」口径）。</li>
     * </ul>
     */
    public static PreviewResult applyPaginationShared(
            PreviewResult result,
            Project project,
            String pageParamName,
            XmlStatementKind kind) {
        try {
            if (pageParamName == null) return result;
            if (kind != XmlStatementKind.SELECT) return result;
            if (PaginationSimulator.hasExistingLimit(result.getSql())) return result;
            cn.song.mybatisplus.visualizer.model.LimitClause limitClause =
                    PaginationSimulator.placeholderLimitClause(pageParamName);
            cn.song.mybatisplus.visualizer.sql.Dialect dialect = result.getEffectiveDialect() != null
                    ? result.getEffectiveDialect() : DialectRegistry.INSTANCE.effective(project);
            // T-OracleLimitShape：Oracle 5.x / ≤11g 的分页是整条 ROWNUM 包装而非尾段，
            // 两份产物都走统一入口（未包装时逐字节等于旧写法 sql + sep + renderLimit）。
            boolean rownumWrapped = cn.song.mybatisplus.visualizer.sql.OracleLimitShapeProbe
                    .resolvedLimitShape(dialect, project).usesRownumWrapper();
            String sqlOut = cn.song.mybatisplus.visualizer.sql.OracleLimitShapeProbe.withResolvedLimitShape(
                    dialect, project, () -> dialect.appendOrWrapLimit(trimEnd(result.getSql()), limitClause));
            String compactOut = cn.song.mybatisplus.visualizer.sql.OracleLimitShapeProbe.withResolvedLimitShape(
                    dialect, project, () -> dialect.appendOrWrapLimit(trimEnd(result.getCompactSql()), limitClause, " "));
            // 包装形态没有「一行尾段」→ null，由 paginationLimitClause 承载面板重渲染；
            // 取尾段文本走 limitTailLine，调用点不直接碰 renderLimit（调用点一致性守卫）。
            String limitLine = rownumWrapped ? null : cn.song.mybatisplus.visualizer.sql.Dialect.limitTailLine(dialect, limitClause);
            String countSql = paginationCountEnabled()
                    ? PaginationSimulator.wrapCountSql(WHITESPACE_REGEX.matcher(result.getSql()).replaceAll(" ").trim())
                    : null;
            List<String> extraSources = new ArrayList<>(PaginationSimulator.placeholderParamSources(pageParamName));
            if (rownumWrapped) java.util.Collections.reverse(extraSources);
            List<String> unresolvedParams = new ArrayList<>(result.getUnresolvedParams());
            unresolvedParams.addAll(extraSources);
            List<ParamHint> paramHints = new ArrayList<>(result.getParamHints());
            for (String s : extraSources) paramHints.add(new ParamHint(false));
            // Kotlin data class copy 语义：未覆盖字段（含 diagramStatement/historyFingerprintSeed/
            // renderedDialect/dialectDecision/historyEntryId/actualSql）原样保留。
            return new PreviewResult(
                    sqlOut,
                    compactOut,
                    unresolvedParams,
                    ParameterReplacer.buildParamTable(unresolvedParams),
                    result.getWrapperType(),
                    result.getTableName(),
                    result.getWarning(),
                    result.getColumns(),
                    result.getColumnComments(),
                    result.getTableComment(),
                    result.getPreviewModel(),
                    paramHints,
                    result.getCandidateTables(),
                    result.getBatchModel(),
                    result.getXmlModel(),
                    result.getInitialParamValues(),
                    result.getPerfWarnings(),
                    result.getFillClauses(),
                    result.getPreviousSql(),
                    result.getPagesColumns(),
                    result.getNamedParamHints(),
                    result.getStackDigest(),
                    result.isHasDollarRawSegments(),
                    countSql,
                    limitLine,
                    result.getPlaceholderParamNames(),
                    result.getDuplicateParamNames(),
                    result.getDiagramStatement(),
                    result.getHistoryFingerprintSeed(),
                    extraSources,
                    result.getRenderedDialect(),
                    result.getDialectDecision(),
                    result.getHistoryEntryId(),
                    result.getActualSql())
                    // master copy(paginationLimitClause = limitClause)：包装形态的面板重渲染据此还原
                    .withLimitClauseAndEwSource(limitClause, result.getEwFragmentSource());
        } catch (Throwable t) {
            return result;
        }
    }

    /** 分页模拟开关（测试环境未注册设置服务时按默认开）。 */
    public static boolean paginationSimEnabled() {
        try {
            return PluginSettings.getInstance().getState().getPaginationSimEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    /** 分页 COUNT 子开关（T-CountSimToggle；测试环境未注册设置服务时按默认开，父开关优先在调用方判定）。 */
    public static boolean paginationCountEnabled() {
        try {
            return PluginSettings.getInstance().getState().getPaginationCountEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    /** Kotlin {@code String.trimEnd()} 等价（去尾部空白）。 */
    private static String trimEnd(String s) {
        int end = s.length();
        while (end > 0 && Character.isWhitespace(s.charAt(end - 1))) end--;
        return s.substring(0, end);
    }

    /** R12 T-PaginationSim：解析产物三元组（namespace/语句 id/语句类型）。 */
    private record ParsedRef(String namespace, String statementId, XmlStatementKind kind) {
    }

    /**
     * T-M26-B：MP 占位展开——扫描 `${变量.customSqlSegment/sqlSelect/sqlSet}`，
     * 经 XmlEwResolver 关联 Java Mapper 方法 wrapper 实参展开为 SQL 片段，
     * 包装为 MockObject 注入 mock bindings。
     *
     * <p>O-77 T-EwStatementScope：扫描域为当前语句原文（{@code statementText}，include 展开后内容，
     * 不含他语句与注释），识别域对齐解析域——同文件他语句的 ew 占位不再触发本语句的关联与警示；
     * {@code statementText} 为 null（注解 {@code <script>} 等非 mapper 解析链构造）回落文件全文，行为不变。</p>
     */
    private Map<String, Object> resolveEwPlaceholders(String fileText, String statementText, String namespace,
                                                     String statementId, Project project, List<String> warnings) {
        List<cn.song.mybatisplus.visualizer.xml.EwPlaceholder> placeholders =
                XmlEwExpander.placeholders(statementText != null ? statementText : fileText);
        if (placeholders.isEmpty() || project == null) return java.util.Collections.emptyMap();
        Map<String, Map<String, String>> resolved =
                XmlEwResolver.INSTANCE.resolve(namespace, statementId, placeholders, project, warnings);
        Map<String, Object> result = new HashMap<>();
        for (Map.Entry<String, Map<String, String>> e : resolved.entrySet()) {
            result.put(e.getKey(), new MockObject(new HashMap<>(e.getValue())));
        }
        return result;
    }

    /**
     * 静态字段引用解析（T-M25.2）：扫描文本中的 `@类全名@字段名`（OGNL 静态访问），
     * 经 PSI 定位用户项目中的常量类与字段初始值。
     *
     * <p>T-BindStaticRefCrossNs：多文本入口——调用方必须把**所有会被渲染的文本**传进来
     * （当前 mapper 文件 + 跨命名空间 include 片段），保证扫描域与渲染域一致；
     * 引用按 `类@字段` 跨文本去重，同一个常量只解析一次。</p>
     */
    public Map<String, Object> resolveStaticFields(Collection<String> texts, Project project, List<String> warnings) {
        if (project == null) return java.util.Collections.emptyMap();
        Set<String> refs = new java.util.LinkedHashSet<>();
        for (String text : texts) {
            Matcher m = STATIC_REF_REGEX.matcher(text);
            while (m.find()) {
                refs.add(m.group(1) + "@" + m.group(2));
            }
        }
        if (refs.isEmpty()) return java.util.Collections.emptyMap();
        Map<String, Object> result = new HashMap<>();
        for (String ref : refs) {
            String[] parts = ref.split("@", 2);
            String className = parts[0];
            String fieldName = parts[1];
            String value = resolveStaticFieldValue(project, className, fieldName);
            if (value == null) {
                warnings.add("静态常量 " + ref + " 无法解析（类/字段不存在或非常量），预览按空值处理，可在预览中填写覆盖值");
            } else {
                result.put(ref, value);
            }
        }
        return result;
    }

    /** 单文本入口（注解 `<script>` 链等只有一段文本的调用方）。 */
    public Map<String, Object> resolveStaticFields(String fileText, Project project, List<String> warnings) {
        return resolveStaticFields(java.util.List.of(fileText), project, warnings);
    }

    /** 单字段求值：findClass → findFieldByName → 字段初始值常量求值。 */
    public String resolveStaticFieldValue(Project project, String className, String fieldName) {
        PsiClass psiClass = JavaPsiFacade.getInstance(project)
                .findClass(className, GlobalSearchScope.allScope(project));
        if (psiClass == null) return null;
        PsiField field = psiClass.findFieldByName(fieldName, false);
        if (field == null) return null;
        PsiExpression initializer = field.getInitializer();
        if (initializer == null) return null;
        Object constVal = JavaPsiFacade.getInstance(project).getConstantEvaluationHelper()
                .computeConstantExpression(initializer);
        return constVal != null ? constVal.toString() : null;
    }

    /** 预览模型 → PreviewResult（T-M25-02 注解预览共用）：初始渲染 + 参数对照 + 错误合并。 */
    public PreviewResult toResult(XmlPreviewModel model) {
        return toResult(model, java.util.Collections.emptyList(), null, true);
    }

    public PreviewResult toResult(XmlPreviewModel model, List<String> extraWarnings) {
        return toResult(model, extraWarnings, null, true);
    }

    public PreviewResult toResult(XmlPreviewModel model, List<String> extraWarnings, SqlCompletionContext entityContext) {
        return toResult(model, extraWarnings, entityContext, true);
    }

    /**
     * T-SyncK2JMaster179 补漏：静态入口，支持 {@code includeRenderErrors}——面板链传 false，
     * 避免基线渲染错误与当前勾选态产物混装（master XmlPreviewService.toResult 的默认参数）。
     */
    public static PreviewResult toResult(XmlPreviewModel model, boolean includeRenderErrors) {
        return INSTANCE.toResult(model, java.util.Collections.emptyList(), null, includeRenderErrors);
    }

    public PreviewResult toResult(XmlPreviewModel model, List<String> extraWarnings,
                                  SqlCompletionContext entityContext, boolean includeRenderErrors) {
        RenderedXmlSql rendered = model.renderSql();
        List<String> errors = new ArrayList<>(model.getErrors());
        errors.addAll(extraWarnings);
        if (includeRenderErrors) errors.addAll(rendered.errors());

        String sql = rendered.sql();
        List<String> unresolvedParams = new ArrayList<>();
        for (ParameterMapping mp : rendered.mappings()) {
            unresolvedParams.add(mp.property());
        }
        String paramTable = ParameterReplacer.buildParamTable(unresolvedParams);

        String joined = String.join("；", errors);
        String warning = joined.isEmpty() ? null : joined;

        return new PreviewResult(
                sql,
                WHITESPACE_REGEX.matcher(sql).replaceAll(" ").trim(),
                unresolvedParams,
                paramTable,
                null,
                entityContext != null ? entityContext.tableName : null,
                warning,
                entityContext != null ? entityContext.columns : List.of(),
                entityContext != null ? entityContext.columnComments : Map.of(),
                entityContext != null ? entityContext.tableComment : null,
                null,
                List.of(),
                List.of(),
                null,
                model,
                Map.of(),
                null,
                null,
                null,
                null,
                // T-InjectionGate T-IG-01：`${}` raw 拼接事实透传（解析期 token 收集，非最终文本 regex——
                // 成功替换为模拟值后文本里已无 `${}` 痕迹）
                Map.of(),
                null,
                model.hasDollarRawSegments(),
                List.of(),
                Set.of()
        );
    }

    /**
     * T-SyncK2JMaster179 补漏：MBG Example 形态判定（master XmlPreviewService.resolveExampleProfile）。
     * parameterType 全限定名直接用；短名按 namespace 所在包补全；命中带 oredCriteria 字段 /
     * createCriteria 方法的类判为 MBG_EXAMPLE。
     */
    @Nullable
    public static XmlPreviewProfile resolveExampleProfile(@Nullable Project project,
                                                          @Nullable String parameterType,
                                                          @Nullable String namespace) {
        if (project == null || parameterType == null || parameterType.isBlank()) return null;
        String fqn;
        if (parameterType.contains(".")) {
            fqn = parameterType;
        } else {
            int lastDot = namespace == null ? -1 : namespace.lastIndexOf('.');
            String pkg = lastDot < 0 ? "" : namespace.substring(0, lastDot);
            if (pkg.isEmpty()) return null;
            fqn = pkg + "." + parameterType;
        }
        PsiClass psiClass;
        try {
            psiClass = JavaPsiFacade.getInstance(project).findClass(fqn, GlobalSearchScope.allScope(project));
        } catch (Throwable t) {
            return null;
        }
        if (psiClass == null) return null;
        boolean isExample;
        try {
            isExample = psiClass.findFieldByName("oredCriteria", true) != null
                    || psiClass.findMethodsByName("createCriteria", true).length > 0;
        } catch (Throwable t) {
            isExample = false;
        }
        return isExample ? XmlPreviewProfile.MBG_EXAMPLE : null;
    }

    private PreviewResult emptyResult(String message) {
        return new PreviewResult(
                "",
                "",
                List.of(),
                null,
                null,
                null,
                message,
                List.of(),
                Map.of(),
                null,
                null,
                List.of(),
                List.of(),
                null,
                null,
                Map.of(),
                null,
                null,
                null,
                null
        );
    }
}
