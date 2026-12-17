package cn.song.mybatisplus.visualizer.ui.highlight;

import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.sql.SqlClause;
import cn.song.mybatisplus.visualizer.sql.SqlTextAnalysis;
import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.completion.PrefixMatcher;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;

import cn.song.mybatisplus.visualizer.util.CaseFormatUtil;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * SQL 预览代码补全（M9-03，方案 A：Community 兼容自定义补全）。
 *
 * 为原生 SQL 编辑器（插件预览面板，language="SQL" + IS_PREVIEW_EDITOR 守卫）提供 Ctrl+Space 补全：
 *  - SQL 关键字（{@link SqlLexer#KEYWORDS}）
 *  - 当前预览实体的表名 / 列名 / 表别名（来自 {@link SqlCompletionContext}，经 Editor/PSI 双载体 userData 传递）
 *  - M16：列名/表名补全项**展示注释**（withTailText 灰色尾缀）且**支持注释关键词检索**
 *    （withLookupString——输入"设备名"可命中 {@code name} 列）；**位置感知**过滤
 *    （FROM/JOIN 后只提示表名、WHERE/ON/HAVING/GROUP BY/ORDER BY 后只提示列名）
 *  - T-DbSchemaCompletion：列候选加入**数据源 schema 列**（库里存在而实体类没有的列），
 *    同名列注释/类型取数据源，tailText 追加 DB 类型串（候选合并见
 *    {@link SqlCompletionCandidatesKt#mergeColumnCandidates}）
 *
 * M16.2 修复（M16 回归）：
 *  - 上下文载体由**仅 PSI 文件 userData** 改为 **Editor userData 优先 + PSI 兜底**（{@link #resolveContext}）——
 *    嵌入式编辑器中用户输入后 {@code PsiDocumentManager} commit 会重建非项目 PSI 文件（userData 丢失），
 *    而 Editor 对象编辑期间稳定不重建；
 *  - **ctx 为 null 时不再直接 return**：关键字补全不依赖上下文（恢复 M9 语义，{@code if (ctx != null)} 包裹实体补全）；
 *  - {@link SqlTextAnalysis#detectClause} 防御：offset clamp 到文本长度 + 空文本/异常回退 UNKNOWN
 *    （旧 PSI offset 与新文档长度不一致时 {@code substring} 越界抛异常 → Contributor 异常被 IDE 吞掉 → 补全静默失效）。
 *
 * T-M27-01（M27）：{@code detectClause} / {@code SqlClause} 迁入 {@code sql.SqlTextAnalysis} 纯函数模块
 * （零 PSI/IDE 依赖），本类改调公共 API——语义与防御行为不变（预览编辑器补全依赖，回归测试兜底）。
 *
 * 补全来源抽象见 {@link SqlCompletionProvider}（预留 Database 方案 B 切换点）。
 * 注册见 plugin.xml {@code <completion.contributor>}。
 */
public class SqlCompletionContributor extends CompletionContributor {

    private static final Logger LOG = Logger.getInstance(SqlCompletionContributor.class);

    /**
     * Document → SqlCompletionContext 映射（WeakHashMap，文档释放时自动清除）。
     *
     * 解决原生 SQL PSI 文件 commitDocument 重建后 PSI userData 丢失的问题：
     * 预览编辑器创建时存入，补全时按 Document 查找。
     *
     * T-PerfSweep35 券05d：必须 {@code synchronizedMap} 包装——{@link #registerContext} 在 EDT（预览面板
     * 创建 / 刷新）写入，{@code addCompletions} 在补全线程读取；裸 {@code WeakHashMap} 跨线程读写可致
     * 内部表损坏（扩容成环）或上下文丢失。不得换 {@code ConcurrentHashMap}（不支持弱键，换了是真泄漏）。
     */
    private static final java.util.Map<Document, SqlCompletionContext> documentContexts =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * §二十七：每个文档已打过几次补全日志（WeakHashMap，最多记 5 次）。
     * T-PerfSweep35 券05d：与 documentContexts 同理须同步包装；读-改-写在 addCompletions 里整段持锁。
     */
    private static final java.util.Map<Document, Integer> completionLogBudget =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());

    // ==================================================================
    // T-SyncK2JMaster179 生产补漏：master SqlCompletionContributor.kt companion 的列名别名纯函数。
    // ==================================================================

    /** 列名别名：原名 + 驼峰转蛇形 + 大写蛇形（去重、空白不产生）。 */
    @NotNull
    public static List<String> columnNameAliases(@NotNull String name) {
        if (name.isBlank()) return List.of();
        String snake = CaseFormatUtil.camelToSnake(name);
        Set<String> linked = new LinkedHashSet<>();
        linked.add(name);
        linked.add(snake);
        linked.add(snake.toUpperCase(Locale.ROOT));
        List<String> out = new ArrayList<>();
        for (String s : linked) if (!s.isBlank()) out.add(s);
        return out;
    }

    /** 插入形态跟随输入风格：全大写 → UPPER_SNAKE，全小写 → snake，混合/空 → 原名。 */
    @NotNull
    public static String preferredColumnVariant(@NotNull String name, @NotNull String prefixText) {
        List<String> aliases = columnNameAliases(name);
        if (aliases.size() == 1) return name;
        String upper = null;
        String lower = null;
        for (String a : aliases) {
            if (a.equals(a.toUpperCase(Locale.ROOT)) && !a.equals(name)) upper = a;
            if (lower == null && a.equals(a.toLowerCase(Locale.ROOT)) && !a.equals(name)) lower = a;
        }
        if (upper == null) return name;
        boolean hasUpper = false;
        boolean hasLower = false;
        for (int i = 0; i < prefixText.length(); i++) {
            char c = prefixText.charAt(i);
            if (Character.isUpperCase(c)) hasUpper = true;
            if (Character.isLowerCase(c)) hasLower = true;
        }
        if (hasUpper && !hasLower) return upper;
        if (hasLower && !hasUpper) return lower != null ? lower : name;
        return name;
    }

    public static void registerContext(Document document, SqlCompletionContext ctx) {
        documentContexts.put(document, ctx);
        LOG.debug("[SqlCompletion] registerContext: doc=" + document.hashCode() + ", table=" + ctx.tableName + ", mapSize=" + documentContexts.size());
    }

    public SqlCompletionContributor() {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new CompletionProvider<CompletionParameters>() {
            @Override
            protected void addCompletions(CompletionParameters parameters, ProcessingContext context, CompletionResultSet result) {
                PrefixMatcher prefix = result.getPrefixMatcher();
                SqlCompletionProvider provider = SqlCompletionProvider.Companion.getInstance();

                // ★ 调试：每次补全触发时打印关键信息
                // 券03（T-PerfSweep27-03）：isDebugEnabled 门控包裹——autopopup 下 addCompletions
                // 每敲一个标识符字符触发一次，急切插值（simpleName/文本截取/双 getUserData/
                // viewProvider.document/containsKey）在 debug 关闭态全部照付。门控后这些读取
                // 也一并免除；debug 开启态输出逐字不变。
                if (LOG.isDebugEnabled()) {
                    Editor editor = parameters.getEditor();
                    PsiElement position = parameters.getPosition();
                    PsiFile containingFile = position.getContainingFile();
                    LOG.debug("[SqlCompletion] addCompletions triggered");
                    LOG.debug("[SqlCompletion]   editor=" + editor.getClass().getSimpleName() + ", doc=" + editor.getDocument().hashCode());
                    String posText = position.getText();
                    LOG.debug("[SqlCompletion]   position=" + position.getClass().getSimpleName() + ", text='" + (posText != null ? posText.substring(0, Math.min(30, posText.length())) : "") + "'");
                    LOG.debug("[SqlCompletion]   containingFile=" + (containingFile != null ? containingFile.getName() : null) + ", lang=" + (containingFile != null && containingFile.getLanguage() != null ? containingFile.getLanguage().getID() : null));
                    SqlCompletionContext ctxEditor = editor.getUserData(SqlCompletionContext.KEY);
                    LOG.debug("[SqlCompletion]   editorUserData=" + (ctxEditor != null ? ctxEditor.tableName : null));
                    SqlCompletionContext ctxPsi = containingFile != null ? containingFile.getUserData(SqlCompletionContext.KEY) : null;
                    LOG.debug("[SqlCompletion]   psiUserData=" + (ctxPsi != null ? ctxPsi.tableName : null));
                    LOG.debug("[SqlCompletion]   documentContexts.size=" + documentContexts.size());
                    Document docFromViewProvider = containingFile != null && containingFile.getViewProvider() != null ? containingFile.getViewProvider().getDocument() : null;
                    LOG.debug("[SqlCompletion]   docFromViewProvider=" + (docFromViewProvider != null ? docFromViewProvider.hashCode() : null) + ", inMap=" + (docFromViewProvider != null && documentContexts.containsKey(docFromViewProvider)));
                }

                // 关键字（M16.2：不依赖上下文——ctx 缺失/丢失时关键字补全仍生效，恢复 M9 语义）
                for (String word : provider.keywords()) {
                    if (prefix.prefixMatches(word)) {
                        result.addElement(LookupElementBuilder.create(word));
                    }
                }

                // 当前实体表/列/别名（M16：位置感知 + 注释展示/检索）
                // M16.2：双载体读取（Editor userData 优先、PSI 兜底）；ctx 为 null 时跳过实体补全
                // M34 修复：level 3 兜底再补一次 editor.document 直接查（PSI viewProvider document
                // 与注册 document 可能因 commit 重建不同实例）
                SqlCompletionContext ctx = resolveContext(parameters.getEditor().getUserData(SqlCompletionContext.KEY), parameters.getPosition());
                if (ctx == null) {
                    ctx = documentContexts.get(parameters.getEditor().getDocument());
                }
                // §二十七：补全是否真的被触发、加进去了几条——每文档只记前 5 次。
                // T-PerfSweep35 券05d：读-改-写整段持锁（synchronizedMap 只保证单次读写原子）。
                Document docKey = parameters.getEditor().getDocument();
                final boolean shouldLog;
                synchronized (completionLogBudget) {
                    Integer logged = completionLogBudget.get(docKey);
                    int count = logged != null ? logged : 0;
                    if (count < 5) {
                        completionLogBudget.put(docKey, count + 1);
                        shouldLog = true;
                    } else {
                        shouldLog = false;
                    }
                }
                int addedColumns = 0;
                int addedTable = 0;
                int addedAlias = 0;
                if (LOG.isDebugEnabled()) LOG.debug("[SqlCompletion]   resolveContext result=" + (ctx != null ? ctx.tableName : null));
                if (ctx == null) {
                    return;
                }
                // 子句判定（T-M27-01：纯函数迁入 SqlTextAnalysis，语义与 M16.2 防御行为不变；异常/无文件回退 UNKNOWN）
                SqlClause clause;
                try {
                    // T-StartupReadLockFreeze §二十三：子句判定必须读编辑器文档文本，不能读 PSI 文本。
                    // 补全期文档刚被改、PSI 尚未 commit，读 PSI 得到的是改动前的 SQL（表名还能补、列名没了）。
                    // 与 master 口径一致：parameters.editor.document.text + offset clamp。
                    String docText = parameters.getEditor().getDocument().getText();
                    int off = Math.max(0, Math.min(parameters.getOffset(), docText.length()));
                    clause = SqlTextAnalysis.detectClause(docText, off);
                } catch (Throwable e) {
                    clause = SqlClause.UNKNOWN;
                }

                // 表名：全位置提示（主表 + 联表候选，前缀过滤——T-M27.4 用户需求
                // "表名也支持提示"：输入表名前缀即可命中，不再限定 FROM/JOIN 后；候选与主表去重）
                String tableName = provider.tableName(ctx);
                if (tableName != null && prefix.prefixMatches(tableName)) {
                    result.addElement(withComment(LookupElementBuilder.create(tableName), provider.tableComment(ctx)));
                    addedTable++;
                }
                for (TableInfo t : provider.candidateTables(ctx)) {
                    if (!t.getTableName().equals(ctx.tableName) && prefix.prefixMatches(t.getTableName())) {
                        result.addElement(withComment(LookupElementBuilder.create(t.getTableName()), t.getComment()));
                        addedTable++;
                    }
                }
                // 列名：WHERE/ON/HAVING/GROUP BY/ORDER BY 后、SELECT 列位或子句无法判定
                if (clause != SqlClause.TABLE) {
                    // T-DbSchemaCompletion：候选 = 实体列 ∪ 数据源 schema 列。此前数据源列只用于
                    // 覆盖同名列注释，**库里存在而实体类没有的列补不出来**（用户实测缺口）。
                    // 数据源列由预览预热写入 SqlCompletionContext（columnsCached 只读缓存），
                    // 本处零遍历——autopopup 每敲一个标识符字符都走这里（T-Perf-09 红线）；
                    // 同名列注释/类型取数据源（M35 优先级），tailText 追加 DB 类型串标注来源。
                    for (ColumnCandidate candidate : SqlCompletionCandidatesKt.mergeColumnCandidates(ctx)) {
                        if (prefix.prefixMatches(candidate.name())) {
                            result.addElement(SqlCompletionCandidatesKt.columnLookupElement(candidate));
                            addedColumns++;
                        }
                    }
                }
                // SELECT 列位：聚合函数（M16 位置感知补充）
                if (clause == SqlClause.SELECT_COLUMN) {
                    for (String fn : AGGREGATE_FUNCTIONS) {
                        if (prefix.prefixMatches(fn)) {
                            result.addElement(LookupElementBuilder.create(fn));
                        }
                    }
                }
                // 表别名：仅子句无法判定时（全量候选）
                if (clause == SqlClause.UNKNOWN) {
                    String tableAlias = provider.tableAlias(ctx);
                    if (tableAlias != null && prefix.prefixMatches(tableAlias)) {
                        result.addElement(LookupElementBuilder.create(tableAlias));
                        addedAlias++;
                    }
                }
                if (shouldLog) {
                    LOG.info("[completion] invoke: clause=" + clause + " prefix='" + prefix.getPrefix() + "' "
                            + "ctx=" + (ctx.tableName != null ? ctx.tableName : "-")
                            + " cols=" + ctx.columns.size() + " candidates=" + ctx.candidateTables.size()
                            + " schemaCols=" + ctx.schemaColumns.size()
                            + " added(tbl=" + addedTable + " col=" + addedColumns + " alias=" + addedAlias + ") "
                            + "sample=" + ctx.columns.subList(0, Math.min(3, ctx.columns.size()))
                            + " doc=" + docKey.hashCode());
                }
            }
        });
    }

    /**
     * 补全项注释装饰（M16 注释展示/检索；T-M16.3-02 修复）：
     * {@link LookupElementBuilder} **不可变**——{@code withTailText}/{@code withLookupString} 返回**新实例**，
     * 原实现丢弃返回值（{@code builder.withTailText(...)} 结果未使用）导致注释 tailText 从不展示——
     * 用户实测「字段可补全但看不到注释」根因。链式应用：注释灰色尾缀 + 注释关键词检索。
     */
    public LookupElementBuilder withComment(LookupElementBuilder builder, String comment) {
        return comment != null ? builder.withTailText("  " + comment).withLookupString(comment) : builder;
    }

    /** SELECT 列位补充的聚合函数（M16）。 */
    private static final List<String> AGGREGATE_FUNCTIONS = List.of("COUNT", "SUM", "MAX", "MIN", "AVG");

    /**
     * 上下文读取（三级回退）：
     *  1. Editor userData（编辑器实例未变时最快）
     *  2. PSI 文件 userData（编辑器重建但 PSI 未变时）
     *  3. Document → Context 映射（PSI 文件 commitDocument 重建后最终兜底）
     *
     * 抽为 internal 纯函数供测试。
     */
    public SqlCompletionContext resolveContext(SqlCompletionContext editorContext, PsiElement position) {
        if (editorContext != null) {
            LOG.debug("[SqlCompletion] resolveContext: hit level 1 (editor userData), table=" + editorContext.tableName);
            return editorContext;
        }
        PsiFile cf = position.getContainingFile();
        SqlCompletionContext ctxPsi = cf != null ? cf.getUserData(SqlCompletionContext.KEY) : null;
        if (ctxPsi != null) {
            LOG.debug("[SqlCompletion] resolveContext: hit level 2 (PSI userData), table=" + ctxPsi.tableName);
            return ctxPsi;
        }
        // 最终兜底：通过 Document 映射查找
        Document doc = cf != null && cf.getViewProvider() != null ? cf.getViewProvider().getDocument() : null;
        if (doc == null) {
            LOG.debug("[SqlCompletion] resolveContext: miss (doc is null)");
            return null;
        }
        SqlCompletionContext ctx = documentContexts.get(doc);
        LOG.debug("[SqlCompletion] resolveContext: hit level 3 (document map)=" + (ctx != null) + ", table=" + (ctx != null ? ctx.tableName : null));
        return ctx;
    }
}
