// T-SyncK2JMaster482 波D2 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewServiceEnhancements.kt
// （T-M53-II 2026-10-10：SqlPreviewService 的「ORM 增强/条件注入/结果装配」内聚成员，以同包扩展函数
//   形式搬出——方法体逐字符搬运，被触及的私有成员已按需放宽为 internal）
// 扩展函数 fun SqlPreviewService.foo(...) → public static R foo(SqlPreviewService receiver, ...)。
package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.converter.EasyQueryConverter;
import cn.song.mybatisplus.visualizer.converter.MdsConverter;
import cn.song.mybatisplus.visualizer.converter.QuerydslConverter;
import cn.song.mybatisplus.visualizer.converter.jpa.JpaQueryEnhancer;
import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.ConditionView;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.JoinClause;
import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.OrderByItem;
import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SetClause;
import cn.song.mybatisplus.visualizer.model.SqlPreviewModel;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.psi.jpa.HbmXmlEntityResolver;
import cn.song.mybatisplus.visualizer.psi.jpa.HbmXmlMapping;
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver;
import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.ParamHint;
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code SqlPreviewServiceEnhancements.kt}（T-M53-II 拆分件）的 Java 承载类——扩展函数
 * {@code fun SqlPreviewService.foo(...)} 落为 {@code public static R foo(SqlPreviewService receiver, ...)}。
 *
 * <p>含 SqlPreviewService 的「ORM 增强 / 条件注入 / 结果装配」内聚成员。</p>
 */
public final class SqlPreviewServiceEnhancementsKt {

    private SqlPreviewServiceEnhancementsKt() {
    }

    // T-PerfSweep26 F104：本文件原六处函数体内现场 Regex/Pattern 构造提为文件级单例
    // （同一实例跨调用复用，模式逐字保留）。命名对齐 SqlPreviewService 同款常量
    // （SQL_WHITESPACE_RUN / LIMIT_OFFSET_FETCH_CLAUSE / ORDER_BY_CLAUSE，模式相同）。
    private static final Pattern SQL_WHITESPACE_RUN = Pattern.compile("\\s+");

    private static final Pattern LIMIT_OFFSET_FETCH_CLAUSE = Pattern.compile("(?i)\\b(LIMIT|OFFSET|FETCH)\\b");

    // T-RownumWarn：Oracle 分页形态横幅的判据（LIMIT_OFFSET_FETCH_CLAUSE + ROWNUM）。
    // 为什么不复用上面那份：那份还供 applyJpaMethodEnhancements 的「查询内已含分页子句 → 不重复追加方法分页」
    // 判定用，那是决定要不要追加分页的语义；把 ROWNUM 掺进去会改变追加行为（非本任务面）。
    // 故横幅单列一条判据，只多认 Hibernate 5.x 的 WHERE ROWNUM <= ? 包装形态。\bROWNUM\b 词边界：
    // rownum_（5.x 双层包装的别名）/ is_rownum 这类列名不命中。
    private static final Pattern ORACLE_LIMIT_SHAPE_CLAUSE = Pattern.compile("(?i)\\b(LIMIT|OFFSET|FETCH|ROWNUM)\\b");

    private static final Pattern ORDER_BY_CLAUSE = Pattern.compile("(?i)\\bORDER\\s+BY\\b");

    /**
     * 其他 ORM 第一批（M44）前置派发：Easy-Query proxy（EQ_PROXY）/ MyBatis Dynamic SQL（MDS）/
     * Querydsl（QD）。三者按 entry + receiver 启发认领（普通类同名方法不命中，负例守卫），
     * 不认领返回 null（交回 JPA CRUD / MP 批量管道）。
     */
    @Nullable
    public static PreviewResult convertOtherOrm(
            @NotNull SqlPreviewService p,
            @NotNull PsiMethodCallExpression call,
            boolean resolveVariables) {
        EasyQueryConverter.EqPreview eq = EasyQueryConverter.convert(call, resolveVariables);
        if (eq != null) {
            return new PreviewResult(
                    eq.getSql(),
                    SQL_WHITESPACE_RUN.matcher(eq.getSql()).replaceAll(" ").trim(),
                    eq.getParamSources(),
                    ParameterReplacer.buildParamTable(eq.getParamSources()),
                    WrapperType.EQ_PROXY,
                    eq.getTableName(),
                    eq.getWarning(),
                    eq.getColumns(),
                    Map.of(),
                    null,
                    null,
                    eq.getParamHints(),
                    List.of(),
                    eq.getBatchModel(),
                    null,
                    Map.of(),
                    null,
                    null,
                    null,
                    null);
        }
        MdsConverter.MdsPreview mds = MdsConverter.convert(call, resolveVariables);
        if (mds != null) {
            return new PreviewResult(
                    mds.getSql(),
                    SQL_WHITESPACE_RUN.matcher(mds.getSql()).replaceAll(" ").trim(),
                    mds.getParamSources(),
                    ParameterReplacer.buildParamTable(mds.getParamSources()),
                    WrapperType.MDS,
                    mds.getTableName(),
                    mds.getWarning(),
                    mds.getColumns(),
                    Map.of(),
                    null,
                    null,
                    mds.getParamHints(),
                    List.of(),
                    null,
                    null,
                    Map.of(),
                    null,
                    null,
                    null,
                    null);
        }
        QuerydslConverter.QdPreview qd = QuerydslConverter.convert(call, resolveVariables);
        if (qd != null) {
            return new PreviewResult(
                    qd.getSql(),
                    SQL_WHITESPACE_RUN.matcher(qd.getSql()).replaceAll(" ").trim(),
                    qd.getParamSources(),
                    ParameterReplacer.buildParamTable(qd.getParamSources()),
                    WrapperType.QD,
                    qd.getTableName(),
                    qd.getWarning(),
                    qd.getColumns(),
                    Map.of(),
                    null,
                    null,
                    qd.getParamHints(),
                    List.of(),
                    null,
                    null,
                    Map.of(),
                    null,
                    null,
                    null,
                    null);
        }
        return null;
    }

    /**
     * JPA 方法级 SQL 增强（T-J10/J15/J22，文本级后处理，previewDerivedQuery / previewJpql /
     * previewHql / previewCriteriaQuery 各路径共用）。
     *
     * <p>Kotlin 默认参数 {@code limitAppliedInModel = false, pageNotes = null, dialectOverride = null}
     * 由以下重载展开（Java 无默认参）。</p>
     */
    @NotNull
    public static String applyJpaMethodEnhancements(
            @NotNull SqlPreviewService p,
            @Nullable PsiMethod method,
            @NotNull String sql,
            @Nullable TableInfo table,
            boolean nativeQuery) {
        return applyJpaMethodEnhancements(p, method, sql, table, nativeQuery, false, null);
    }

    /** Kotlin 默认实参形态 {@code applyJpaMethodEnhancements(…, native = x, dialectOverride = d)} 的便捷重载。 */
    @NotNull
    public static String applyJpaMethodEnhancements(
            @NotNull SqlPreviewService p,
            @Nullable PsiMethod method,
            @NotNull String sql,
            @Nullable TableInfo table,
            boolean nativeQuery,
            @Nullable Dialect dialectOverride) {
        return applyJpaMethodEnhancements(p, method, sql, table, nativeQuery, false, null, dialectOverride);
    }

    @NotNull
    public static String applyJpaMethodEnhancements(
            @NotNull SqlPreviewService p,
            @Nullable PsiMethod method,
            @NotNull String sql,
            @Nullable TableInfo table,
            boolean nativeQuery,
            boolean limitAppliedInModel,
            @Nullable List<String> pageNotes) {
        return applyJpaMethodEnhancements(p, method, sql, table, nativeQuery, limitAppliedInModel, pageNotes, null);
    }

    @NotNull
    public static String applyJpaMethodEnhancements(
            @NotNull SqlPreviewService p,
            @Nullable PsiMethod method,
            @NotNull String sql,
            @Nullable TableInfo table,
            boolean nativeQuery,
            boolean limitAppliedInModel,
            @Nullable List<String> pageNotes,
            @Nullable Dialect dialectOverride) {
        try {
            if (method == null) return sql;
            // T-PS5-03：方言由调用入口求一次后透传（未传则本地求一次，语义不变）——单次预览的
            // `DialectRegistry.effective` 调用数由「增强/分页/结果构建各一次」收敛为入口一次
            Dialect dialect = dialectOverride != null ? dialectOverride : p.currentDialect();
            List<String> notes = new ArrayList<>();
            String enhanced = sql;
            // T-OracleLimitShape 第二步：分页形态（Oracle 5.x / 已知 ≤11g = 整条语句包装）要包住最终语句，
            // 故包装形态先记下来、等 JOIN 行与 @Lock 子句都拼完再落（尾段形态仍在原位追加，产物逐字不变）。
            LimitClause deferredWrapLimit = null;

            // T-J15：@EntityGraph → LEFT JOIN（JPQL/HQL 非原生路径；原生查询运行时不应用实体图）
            List<String> joinLines = List.of();
            JpaQueryEnhancer.EntityGraphInfo graph = JpaQueryEnhancer.entityGraph(method);
            if (graph != null) {
                if (nativeQuery || table == null) {
                    notes.add("@EntityGraph(attributePaths)：原生 SQL 查询运行时不应用实体图，预览不追加 JOIN");
                } else {
                    JpaQueryEnhancer.GraphJoinResult graphResult =
                            JpaQueryEnhancer.resolveEntityGraphJoins(graph, table);
                    notes.addAll(graphResult.getNotes());
                    String mainAlias = p.detectMainAlias(enhanced, table);
                    List<String> rendered = new ArrayList<>();
                    for (JpaQueryEnhancer.GraphJoin join : graphResult.getJoins()) {
                        rendered.add(JpaQueryEnhancer.renderJoinLine(join, mainAlias, dialect));
                    }
                    joinLines = rendered;
                    if (!graphResult.getJoins().isEmpty()) {
                        notes.add("@EntityGraph(attributePaths=" + String.join(", ", graph.getPaths())
                                + ")：按实体图 LEFT JOIN 抓取（type=" + (graph.getType() != null ? graph.getType() : "LOAD") + "）");
                    }
                }
            }

            // T-J10：Pageable/Limit → LIMIT；Sort → ORDER BY（查询内已有子句时降级注释）。
            // limitAppliedInModel：派生/Criteria 路径 LIMIT 已在语句模型级挂载（传 true 跳过文本追加，
            // 避免同语句双 LIMIT）；
            // pageNotes 非 null：调用方已完成分页/排序分析（含调用点实参求值，T-J9/J10），notes 直接透传、
            // 跳过本方法内的二次分析（callArgs=null 的重分析会产出与实际内联结果相悖的「静态不可解析」注释）
            if (pageNotes != null) {
                notes.addAll(pageNotes);
            } else {
                JpaQueryEnhancer.PageSortEval pageSort = JpaQueryEnhancer.evaluatePageSort(method, null, dialect, table);
                if (pageSort != null) {
                    notes.addAll(pageSort.getNotes());
                    if (pageSort.getLimit() != null) {
                        if (limitAppliedInModel
                                || JpaQueryEnhancer.containsTopLevelClause(enhanced,
                                LIMIT_OFFSET_FETCH_CLAUSE)) {
                            if (!limitAppliedInModel) {
                                notes.add("查询内已含分页子句，方法分页参数以查询内为准（预览不重复追加）");
                            }
                        } else if (cn.song.mybatisplus.visualizer.sql.OracleLimitShapeProbe.resolvedLimitShape(
                                dialect, method.getProject()).usesRownumWrapper()) {
                            // 包装形态：留到 JOIN 行 / @Lock 之后落（见 deferredWrapLimit 声明处的说明）
                            deferredWrapLimit = pageSort.getLimit();
                        } else {
                            enhanced = cn.song.mybatisplus.visualizer.sql.Dialect.appendOrWrapLimit(
                                    dialect, enhanced, pageSort.getLimit(), "\n");
                        }
                    }
                    if (pageSort.getOrderBy() != null && !pageSort.getOrderBy().isEmpty()) {
                        if (JpaQueryEnhancer.containsTopLevelClause(enhanced, ORDER_BY_CLAUSE)) {
                            notes.add("查询内已含 ORDER BY，Sort 参数运行时与其合并");
                        } else {
                            StringBuilder ob = new StringBuilder();
                            for (OrderByItem item : pageSort.getOrderBy()) {
                                if (ob.length() > 0) ob.append(", ");
                                ob.append(item.getColumn().getQualifiedName()).append(item.isAsc() ? " ASC" : " DESC");
                            }
                            enhanced = enhanced + "\nORDER BY " + ob;
                        }
                    }
                }
            }

            // JOIN 行插入（置于 LIMIT/ORDER BY 之前的顶层位置）
            enhanced = JpaQueryEnhancer.insertJoinLines(enhanced, joinLines);

            // T-J15：@Lock → FOR UPDATE / 共享锁方言差异注释
            JpaQueryEnhancer.LockClause lock = JpaQueryEnhancer.lockClause(method);
            if (lock != null) {
                notes.add(lock.getNote());
                if (lock.getClause() != null) enhanced = enhanced + " " + lock.getClause();
            }
            // T-OracleLimitShape 第二步：包装形态的分页在最终语句上落（此刻 JOIN 行与 @Lock 都已就位，
            // 包装不会把它们切到子查询外面）。统一入口，尾段形态此处是空操作（deferredWrapLimit 为 null）。
            if (deferredWrapLimit != null) {
                final String base = enhanced;
                // lambda 捕获须 effectively final（deferredWrapLimit 上方已赋过值，此处定格）
                final LimitClause deferredWrapLimitFinal = deferredWrapLimit;
                enhanced = cn.song.mybatisplus.visualizer.sql.OracleLimitShapeProbe.withResolvedLimitShape(
                        dialect, method.getProject(), () ->
                                cn.song.mybatisplus.visualizer.sql.Dialect.appendOrWrapLimit(
                                        dialect, base.trim(), deferredWrapLimitFinal, "\n"));
            }
            // T-J15：@QueryHints 逐条注释
            notes.addAll(JpaQueryEnhancer.queryHintNotes(method));
            // T-J22：返回类型 notes + Page 返回时展示 @Query.countQuery 的 count SQL
            notes.addAll(JpaQueryEnhancer.returnTypeNotes(method));
            notes.addAll(p.countQueryNotes(method, table));

            if (notes.isEmpty()) return sql;
            StringBuilder suffix = new StringBuilder();
            for (String note : notes) {
                if (!note.isBlank()) suffix.append("\n-- ").append(note);
            }
            return enhanced + suffix;
        } catch (Throwable t) {
            return sql;
        }
    }

    /**
     * JPA 预览结果构建统一入口（派生查询 / JPQL / CriteriaQuery 共用）。
     *
     * <p>Kotlin 默认参数 {@code inClauseParams = emptySet(), dialectOverride = null,
     * placeholderParamNames = emptyList(), duplicateParamNames = emptySet(), initialParamValues = emptyMap()}
     * 由以下重载展开。</p>
     */
    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method) {
        return buildJpaPreviewResult(p, statement, convertedSql, tableName, paramNames, method, Set.of());
    }

    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method,
            @NotNull Set<String> inClauseParams) {
        return buildJpaPreviewResult(p, statement, convertedSql, tableName, paramNames, method, inClauseParams, null);
    }

    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method,
            @NotNull Set<String> inClauseParams,
            @Nullable Dialect dialectOverride) {
        return buildJpaPreviewResult(p, statement, convertedSql, tableName, paramNames, method, inClauseParams,
                dialectOverride, null, List.of(), Set.of(), Map.of());
    }

    /**
     * JPA 预览结果构建统一入口（T-JpaParamOrder：带占位符名序 + 初值预填，方言取本地）。
     * Kotlin 默认参数 {@code duplicateParamNames = emptySet()} 等价重载。
     */
    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method,
            @NotNull Set<String> inClauseParams,
            @Nullable Dialect dialectOverride,
            @Nullable cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision dialectDecision) {
        return buildJpaPreviewResult(p, statement, convertedSql, tableName, paramNames, method, inClauseParams,
                dialectOverride, dialectDecision, List.of(), Set.of(), Map.of());
    }

    /** Kotlin 默认参数 {@code dialectOverride/dialectDecision} 为 null 的显式重载。 */
    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method,
            @NotNull Set<String> inClauseParams,
            @NotNull List<String> placeholderParamNames,
            @NotNull Map<String, String> initialParamValues) {
        return buildJpaPreviewResult(p, statement, convertedSql, tableName, paramNames, method, inClauseParams,
                null, null, placeholderParamNames, Set.of(), initialParamValues);
    }

    /**
     * JPA 预览结果构建统一入口（全量形态，T-JpaParamOrder F3/F5/F6）。
     *
     * @param placeholderParamNames JPA 命名参数占位符名序（HQL {@code :name} 首现序）；空 = 按序回填
     * @param duplicateParamNames   同名命名参数多次 setParameter 的参数名集合；空集 = 无重复
     * @param initialParamValues    参数行初值预填（静态可求值的字面量/枚举常量）
     */
    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method,
            @NotNull Set<String> inClauseParams,
            @Nullable Dialect dialectOverride,
            @NotNull List<String> placeholderParamNames,
            @NotNull Set<String> duplicateParamNames,
            @NotNull Map<String, String> initialParamValues) {
        return buildJpaPreviewResult(p, statement, convertedSql, tableName, paramNames, method, inClauseParams,
                dialectOverride, null, placeholderParamNames, duplicateParamNames, initialParamValues);
    }

    /** Kotlin 默认参数等价全量形态：{@code dialectDecision} 显式透传（O-145 方言决策入结果）。 */
    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method,
            @NotNull Set<String> inClauseParams,
            @Nullable Dialect dialectOverride,
            @Nullable cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision dialectDecision,
            @NotNull List<String> placeholderParamNames,
            @NotNull Set<String> duplicateParamNames,
            @NotNull Map<String, String> initialParamValues) {
        return buildJpaPreviewResult(p, statement, convertedSql, tableName, paramNames, method, inClauseParams,
                dialectOverride, dialectDecision, placeholderParamNames, duplicateParamNames, initialParamValues,
                List.of());
    }

    /**
     * T-PagesHql 全参形态。
     *
     * @param degradations 转换降级清单（空 = 无降级）；pages 链据此并入 warning 展示
     */
    @NotNull
    public static PreviewResult buildJpaPreviewResult(
            @NotNull SqlPreviewService p,
            @NotNull SqlStatement statement,
            @NotNull String convertedSql,
            @NotNull String tableName,
            @NotNull List<String> paramNames,
            @Nullable PsiMethod method,
            @NotNull Set<String> inClauseParams,
            @Nullable Dialect dialectOverride,
            @Nullable cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision dialectDecision,
            @NotNull List<String> placeholderParamNames,
            @NotNull Set<String> duplicateParamNames,
            @NotNull Map<String, String> initialParamValues,
            @NotNull List<String> degradations) {
        // T-PS5-03：方言由调用入口透传（未传则本地求一次）——见 applyJpaMethodEnhancements 同款说明
        Dialect dialect = dialectOverride != null ? dialectOverride : p.currentDialect();
        List<ConditionView> views = p.collectConditionViews(statement);
        // T-JpaParamOrder F3：占位符名序可用性判定——convertedSql 可能是增强后形态（LIMIT 等），
        // 但增强不增删 `?`；全部 `?` 均来自命名参数时启用按名回填，否则置空维持按序
        List<String> usableNamed = p.usableNamedPlaceholderSources(convertedSql, placeholderParamNames);
        List<String> usableNamedSources = usableNamed != null ? usableNamed : List.of();
        // T-JpaParamOrder F3：回填提示与「渲染实际用的 sources」平行——按名回填启用时随名序，
        // 否则随面板行序（paramNames），保证 backfillParamsBySource 的第 i 位提示对第 i 位来源
        List<String> backfillSources = !usableNamedSources.isEmpty() ? usableNamedSources : paramNames;
        // 参数回填提示：根据方法签名参数类型判定是否需要引号
        // - IN 子句参数：数值类型不加引号，字符串加引号
        // - 非 IN 参数：数值类型不加引号，字符串加引号（quote=true）
        // - 无法判定类型时默认加引号（保守策略）
        // T-MapParamsInList（2026-12-15 用户反馈 `deleteByParams` 的 `id_in` 参数没有多值图标）：
        // IN 语义不能只靠调用方显式传 inClauseParams——MapParams（`_in` 后缀 → Condition.In 占位符 source
        // = 变量名）与 CriteriaQuery（`.in(...)` 占位符 source = 实参文本）两条链此前都没传，`inList`
        // 恒 false ⇒ 门控收窄后（D337）这些 IN 参数框没有「编辑多个值」入口，且输入逗号串也不按多值拆分。
        // 统一从**语句模型**的 `Condition.In` 占位符 source 自动推导（与显式集合取并集）：语句模型里的
        // `Condition.In` 本身就是「这个 source 将承接 IN 多值」的权威判据，与面板门控 statement 通道同源。
        java.util.Set<String> effectiveInClauseParams = new java.util.LinkedHashSet<>(inClauseParams);
        effectiveInClauseParams.addAll(SqlPreviewPanelParamPanelKt.collectInConditionSources(statement));
        List<ParamHint> paramHints;
        if (!backfillSources.isEmpty()) {
            paramHints = new ArrayList<>();
            for (String name : backfillSources) {
                boolean inList = effectiveInClauseParams.contains(name);
                boolean isNumeric = p.isNumericParam(method, name);
                // 数值类型不加引号，其他类型（String/Date 等）加引号；
                // T-DateLiteralBackfill：日期族额外置 temporal，回填时产 ANSI 类型字面量
                paramHints.add(new ParamHint(Boolean.valueOf(!isNumeric), null, inList,
                        p.isTemporalParam(method, name)));
            }
        } else {
            paramHints = List.of();
        }
        // T-OracleLimitShape：Oracle + 顶层分页子句 → 追加一条 Hibernate 版本边界说明。
        // 「追加」不是「覆盖」：既有 BlockAttack 警示（UPDATE/DELETE 无 WHERE）原样保留，用「；」拼接。
        String baseWarning = p.buildJpaWarning(statement);
        String limitShapeWarning = oracleLimitShapeWarning(dialect, convertedSql);
        String warning;
        if (limitShapeWarning == null) {
            warning = baseWarning;
        } else if (baseWarning == null || baseWarning.isBlank()) {
            warning = limitShapeWarning;
        } else {
            warning = baseWarning + "；" + limitShapeWarning;
        }
        // T-EntityInheritanceMatrix E5：实体解析降级（父类不可解析等）必须随预览一起显示——
        // 并入 warning（面板 ⚠ 横幅）+ degradations（惰性清单），不许静默丢列。
        TableInfo stmtTable = (statement.getTable() instanceof TableInfo) ? (TableInfo) statement.getTable() : null;
        List<String> tableDegradations = (stmtTable != null && stmtTable.getDegradations() != null)
                ? stmtTable.getDegradations() : List.of();
        // UI-1203-04：属性映射降级（未映射路径 / 列名存疑）必须进 warning。PreviewResult.degradations
        // 是惰性字段（JPA 链路只携带不展示），只塞清单等于用户看不见。其余降级种类沿用既有惰性口径，
        // 故只按标记词提升这两类；既有链路两者皆空 ⇒ warning 文本与改前逐字一致。
        // 跨车道依赖注记：master 判据引 converter.jpa.JpaAliasPropertyMapper 的 UNMAPPED_MARKER /
        // NAMING_DOUBT_MARKER（JpaAliasTableResolver.kt 内嵌 object，归 laneA 面）——laneA 合入前
        // 本地持有同值常量（词面与 master 逐字节一致）；laneA 落地后可切换回常量引用，产物不变。
        List<String> mappingNotes = new ArrayList<>();
        for (String d : degradations) {
            if (d != null && (d.startsWith("未映射: ") || d.startsWith("列名存疑: "))) {
                mappingNotes.add(d);
            }
        }
        List<String> panelDegradations = new ArrayList<>(tableDegradations);
        panelDegradations.addAll(mappingNotes);
        List<String> columns = (stmtTable != null) ? stmtTable.getAllColumnNames() : List.of();
        // F-1 修复：JPA 联表派生查询同款缺口——图 Tab 判据与 previewModel 解耦
        SelectStatement selForDiagram = (statement instanceof SelectStatement) ? (SelectStatement) statement : null;
        SelectStatement diagramStatement = (selForDiagram != null && !selForDiagram.getJoins().isEmpty()) ? selForDiagram : null;
        PreviewResult result = new PreviewResult(
                convertedSql,
                SQL_WHITESPACE_RUN.matcher(convertedSql).replaceAll(" ").trim(),
                paramNames,
                ParameterReplacer.buildParamTable(paramNames),
                null,
                tableName,
                mergeWarning(warning, panelDegradations),
                columns,
                Map.of(),
                null,
                views.isEmpty() ? null : new SqlPreviewModel(statement, dialect, p.formatSql(), views),
                paramHints,
                List.of(),
                null,
                null,
                initialParamValues,
                null,
                null,
                null,
                null,
                Map.of(),
                null,
                // threadName（T-StackBizFrame S3）无值传 null——39 参规范构造器的位置实参槽位
                null,
                // hasDollarRawSegments：JPA 链无裸 $ 段
                false,
                null,
                null,
                usableNamedSources,
                duplicateParamNames,
                diagramStatement,
                // historyFingerprintSeed 未用（JPA 链无注入前文本种子）；下方透传 renderedDialect/dialectDecision
                null,
                null,
                dialect,
                dialectDecision,
                null,
                null,
                // T-PagesHql：降级清单随结果透传（默认空，既有 JPA 链行为不变）
                cn.song.mybatisplus.visualizer.model.SourceLanguage.SQL,
                null,
                // T-EntityInheritanceMatrix E5：实体解析降级并入惰性清单（面板侧已并入 warning）
                java.util.stream.Stream.concat(degradations.stream(), tableDegradations.stream()).toList(),
                List.of(),
                // 全参构造器：retryWhenIndexReady / m2AwaitKey / informationalWarning
                null, null,
                // T-OracleLimitShape：仅当没有真降级警示时，版本边界说明才升为信息级横幅（ℹ）
                limitShapeWarning != null && (baseWarning == null || baseWarning.isBlank())
                        && panelDegradations.isEmpty(),
                // ibatisParamModel / rerender / decidingConsumption / otherConsumptions /
                // statementTypeOptions / statementTypeSwitch / dollarRawCount / missingFragmentIds /
                // paginationLimitClause / ewFragmentSource / entityOrigin
                null, null, null, null, null, null, 0, null, null, null, null);
        // T-PresetMethodScope：HQL/JPA 链路不落历史条目（recordHistory 未调用），作用域必须在此写入，
        // 否则同一段 HQL 写在两个方法里仍共用「表名 + SQL 指纹」键。
        result.setOriginScopeKey(
                cn.song.mybatisplus.visualizer.psi.PreviewOriginScope.of(method, p.project));
        // F-2（T-PreviewPerfAdviceWiring / UI-1202-01）：JPA 链接性能建议——方言用本链已决策值
        //（与面板同源），SELECT 判定走语句模型。
        return withPerfAdvice(result, p.project, method, statement, true, (r, a) -> dialect);
    }

    /**
     * 由语句模型构建预览结果（应用方言与格式化配置）。
     *
     * <p>Kotlin 默认参数 {@code countSql = null} 的等价重载。</p>
     */
    @NotNull
    public static PreviewResult buildPreviewResult(
            @NotNull SqlPreviewService p,
            @Nullable WrapperType wrapperType,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement) {
        return buildPreviewResult(p, wrapperType, table, statement, null);
    }

    @NotNull
    public static PreviewResult buildPreviewResult(
            @NotNull SqlPreviewService p,
            @Nullable WrapperType wrapperType,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement,
            @Nullable String countSql) {
        return buildPreviewResult(p, wrapperType, table, statement, countSql, null);
    }

    /**
     * 由语句模型构建预览结果（应用方言与格式化配置）。
     *
     * @param historyFingerprintSeed 注入前语句文本（参数历史键指纹种子）；null = 面板回落用 result.sql 算键
     */
    @NotNull
    public static PreviewResult buildPreviewResult(
            @NotNull SqlPreviewService p,
            @Nullable WrapperType wrapperType,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement,
            @Nullable String countSql,
            @Nullable String historyFingerprintSeed) {
        return buildPreviewResult(p, wrapperType, table, statement, countSql, historyFingerprintSeed,
                p.currentDialect(), null);
    }

    /** Kotlin 默认参数等价全量形态：{@code dialect}/{@code dialectDecision} 显式透传（O-145 方言决策入结果）。 */
    @NotNull
    public static PreviewResult buildPreviewResult(
            @NotNull SqlPreviewService p,
            @Nullable WrapperType wrapperType,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement,
            @Nullable String countSql,
            @Nullable String historyFingerprintSeed,
            @NotNull Dialect dialect,
            @Nullable cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision dialectDecision) {
        return buildPreviewResult(p, wrapperType, table, statement, countSql, historyFingerprintSeed,
                dialect, dialectDecision, null, List.of(), null);
    }

    /**
     * T-RawWrapperEntity P1：实体回推来历的携带形态（Kotlin 默认参 {@code entityOrigin = null} 等价）。
     */
    @NotNull
    public static PreviewResult buildPreviewResult(
            @NotNull SqlPreviewService p,
            @Nullable WrapperType wrapperType,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement,
            @Nullable String countSql,
            @Nullable String historyFingerprintSeed,
            @NotNull Dialect dialect,
            @Nullable cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision dialectDecision,
            @Nullable cn.song.mybatisplus.visualizer.model.WrapperConsumption decidingConsumption,
            @NotNull List<cn.song.mybatisplus.visualizer.model.WrapperConsumption> otherConsumptions) {
        return buildPreviewResult(p, wrapperType, table, statement, countSql, historyFingerprintSeed,
                dialect, dialectDecision, decidingConsumption, otherConsumptions, null);
    }

    /**
     * T-PreviewStmtTypeScope：携带判型依据 / 全部消费候选的构建形态（Kotlin 具名实参
     * {@code decidingConsumption/otherConsumptions} 等价），其余与全量形态一致。
     */
    @NotNull
    public static PreviewResult buildPreviewResult(
            @NotNull SqlPreviewService p,
            @Nullable WrapperType wrapperType,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement,
            @Nullable String countSql,
            @Nullable String historyFingerprintSeed,
            @NotNull Dialect dialect,
            @Nullable cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision dialectDecision,
            @Nullable cn.song.mybatisplus.visualizer.model.WrapperConsumption decidingConsumption,
            @NotNull List<cn.song.mybatisplus.visualizer.model.WrapperConsumption> otherConsumptions,
            @Nullable cn.song.mybatisplus.visualizer.model.WrapperEntityOrigin entityOrigin) {
        boolean compact = !p.formatSql();
        cn.song.mybatisplus.visualizer.sql.GeneratedSql generated =
                SqlGenerator.generateWithParams(statement, compact, dialect, null);
        // 动态条件视图（扁平化，含嵌套组内）；无动态条件时 previewModel 为 null → 面板走旧文本渲染路径
        List<ConditionView> views = p.collectConditionViews(statement);
        // M16：列注释与表注释（补全 tailText / 关键词检索；来自 EntityResolver 的四级优先级提取）
        java.util.Map<String, String> columnComments = new java.util.HashMap<>();
        for (ColumnInfo col : table.getColumns()) {
            if (col.getComment() != null && !col.getComment().isBlank()) {
                columnComments.put(col.getColumnName(), col.getComment());
            }
        }
        List<cn.song.mybatisplus.visualizer.model.FillClause> fillClauses = (statement instanceof SelectStatement)
                ? ((SelectStatement) statement).getFillClauses() : null;
        // F-1 修复：JOIN 图判据独立于 previewModel（无条件联表链 previewModel 为 null，但仍含 JOIN 可画图）
        SelectStatement selForDiagram = (statement instanceof SelectStatement) ? (SelectStatement) statement : null;
        SelectStatement diagramStatement = (selForDiagram != null && !selForDiagram.getJoins().isEmpty()) ? selForDiagram : null;
        PreviewResult result = new PreviewResult(
                generated.getSql(),
                SqlGenerator.generate(statement, true, dialect, null),
                generated.getUnresolvedParams(),
                ParameterReplacer.buildParamTable(generated.getUnresolvedParams()),
                wrapperType,
                table.getTableName(),
                p.buildWarning(statement),
                table.getAllColumnNames(),
                columnComments,
                table.getComment(),
                views.isEmpty() ? null : new SqlPreviewModel(statement, dialect, p.formatSql(), views),
                generated.getParamHints(),
                List.of(),
                null,
                null,
                Map.of(),
                // F-2：SQL 性能分析（仅 SELECT）：委托 SqlPerfAnalyzer；UPDATE/DELETE 走既有 buildWarning 路径
                p.analyzePerf(generated.getSql(), statement, dialect),
                fillClauses,
                null,
                null,
                Map.of(),
                null,
                null,
                false,
                countSql,
                null,
                List.of(),
                Set.of(),
                diagramStatement,
                // 缺陷②修复：参数历史键指纹用「注入前」文本（开关切换不再改键，回填不丢）
                historyFingerprintSeed,
                null,
                dialect,
                dialectDecision,
                null,
                null,
                // 以下为 34 参历史形态取默认值的尾参（T-PagesHql / T-RuntimeSlotFill / T-DollarPlainSqlBanner /
                // T-PreviewActionRow 各轮新增），此处显式写全是为了把 entityOrigin 透传进结果。
                cn.song.mybatisplus.visualizer.model.SourceLanguage.SQL,
                null,
                List.of(),
                List.of(),
                null,
                null,
                false,
                null,
                null,
                null,
                List.of(),
                List.of(),
                null,
                0,
                List.of(),
                null,
                null,
                // T-RawWrapperEntity P1：实体回推来历（面板 meta 行；声明/构造写好泛型的链路恒 null）
                entityOrigin);
        // T-PreviewStmtTypeScope：判型依据随结果进面板（meta 行 + 悬停）
        return result.withStatementTypeInfo(decidingConsumption, otherConsumptions, List.of(), null);
    }

    /**
     * T-M15-07 + T-M20-05 精确化：逻辑删除条件注入。
     */
    @NotNull
    public static SqlStatement injectLogicDeleteCondition(
            @NotNull SqlPreviewService p,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement,
            @NotNull SqlPreviewService.LogicDeleteState state) {
        // T-M31.18：逻辑删除值可配置（默认 0，用户可调整——对齐 MP logic-delete-value）
        // T-SettingsTruth P4：项目级 logicDeleteValue 覆盖（空回退全局，再兜底 "0"）
        String logicDeleteValue = p.effectiveLogicDeleteValue();
        if (logicDeleteValue.isBlank()) logicDeleteValue = "0";
        if (statement instanceof SelectStatement) {
            SelectStatement sel = (SelectStatement) statement;
            List<Condition> conditions = new ArrayList<>(sel.getConditions());
            if (state.mainActive && table.getLogicDeleteColumn() != null) {
                conditions.add(new Condition.Simple(
                        new ColumnRef(sel.getTableAlias(), table.getLogicDeleteColumn(), null, null, null, null, null),
                        "=", new SqlValue.Literal(logicDeleteValue, logicDeleteValue), null));
            }
            // 副表注入：ON 追加 / WHERE 末尾（子查询形态 tableName 以 '(' 开头无 logicDeleteColumn，天然跳过）
            List<Condition> subWhere = new ArrayList<>();
            List<JoinClause> joins = new ArrayList<>();
            for (JoinClause join : sel.getJoins()) {
                String column = join.getLogicDeleteColumn();
                if (column == null) { joins.add(join); continue; }
                if (!state.subActive) { joins.add(join); continue; }
                Condition cond = new Condition.Simple(
                        new ColumnRef(join.getAlias(), column, null, null, null, null, null),
                        "=", new SqlValue.Literal(logicDeleteValue, logicDeleteValue), null);
                if (state.subToWhere) {
                    subWhere.add(cond);
                    joins.add(join);
                } else {
                    List<Condition> onConditions = new ArrayList<>(join.getOnConditions());
                    onConditions.add(cond);
                    joins.add(new JoinClause(join.getType(), join.getTableName(), join.getAlias(), onConditions,
                            join.getRawSql(), join.getCustomKeyword(), join.getLogicDeleteColumn(), join.getTableInfo()));
                }
            }
            if (!subWhere.isEmpty()) conditions.addAll(subWhere);
            // master statement.copy(conditions, joins)：19 参全量构造，unknownMethods / raw 段 /
            // fromSubQuery 等原样继承——旧 16 参构造会把 D264/D278 留痕整段丢掉（少条件零提示）。
            return new SelectStatement(sel.getTable(), sel.getSelectColumns(), sel.getTableAlias(), joins, sel.getDistinct(),
                    conditions, sel.getGroupBy(), sel.getHaving(), sel.getOrderBy(), sel.getLimit(), sel.getRawFirst(),
                    sel.getRawAround(), sel.getRawFirstParams(), sel.getRawAroundParams(), sel.getComment(),
                    sel.getUnions(), sel.getFromSubQuery(), sel.getFillClauses(), sel.getUnknownMethods());
        } else if (statement instanceof DeleteStatement) {
            DeleteStatement del = (DeleteStatement) statement;
            String column = table.getLogicDeleteColumn();
            if (column == null || !state.mainActive) return del;
            List<Condition> conditions = new ArrayList<>(del.getConditions());
            conditions.add(new Condition.Simple(
                    new ColumnRef(del.getTableAlias(), column, null, null, null, null, null),
                    "=", new SqlValue.Literal(logicDeleteValue, logicDeleteValue), null));
            // master statement.copy(conditions)：全量构造保住 rawTail / unknownMethods。
            return new DeleteStatement(del.getTable(), conditions, del.getDeleteTargets(), del.getTableAlias(),
                    del.getJoins(), del.getLimit(), del.getRawTail(), del.getRawTailParams(), del.getUnknownMethods());
        }
        return statement;
    }

    /**
     * T-TenantLine：多租户条件注入（TenantLineInnerInterceptor 模拟）。
     */
    @NotNull
    public static SqlStatement injectTenantLineCondition(
            @NotNull SqlPreviewService p,
            @NotNull TableInfo table,
            @NotNull SqlStatement statement,
            boolean hasInterceptorIgnore) {
        PluginSettings.State settings = PluginSettings.getInstance().getState();
        if (!settings.getInjectTenantLine()) {
            SqlPreviewService.LOG.info("injectTenantLine: SKIP switch=off, stmt=" + statement.getClass().getSimpleName()
                    + ", table=" + table.getTableName());
            return statement;
        }
        if (hasInterceptorIgnore) {
            SqlPreviewService.LOG.info("injectTenantLine: SKIP @InterceptorIgnore(tenantLine=true), stmt="
                    + statement.getClass().getSimpleName());
            return statement;
        }
        String tenantColumn = settings.getTenantColumnName();
        if (tenantColumn == null || tenantColumn.isBlank()) tenantColumn = SqlPreviewService.DEFAULT_TENANT_COLUMN;
        if (statement instanceof SelectStatement) {
            SelectStatement sel = (SelectStatement) statement;
            if (p.conditionReferencesColumn(sel.getConditions(), tenantColumn)) {
                SqlPreviewService.LOG.info("injectTenantLine: SKIP column already in WHERE, col=" + tenantColumn + ", stmt=SELECT");
                return statement;
            }
            SqlPreviewService.LOG.info("injectTenantLine: INJECT col=" + tenantColumn + ", stmt=SELECT, table=" + table.getTableName());
            List<Condition> conditions = new ArrayList<>(sel.getConditions());
            conditions.add(new Condition.Simple(
                    new ColumnRef(sel.getTableAlias(), tenantColumn, null, null, null, null, null),
                    "=", new SqlValue.Placeholder(tenantColumn + " (= ?)"), null));
            return new SelectStatement(sel.getTable(), sel.getSelectColumns(), sel.getTableAlias(), sel.getJoins(), sel.getDistinct(),
                    conditions, sel.getGroupBy(), sel.getHaving(), sel.getOrderBy(), sel.getLimit(), sel.getRawFirst(),
                    sel.getRawAround(), sel.getRawFirstParams(), sel.getRawAroundParams(), sel.getComment(),
                    sel.getUnions(), sel.getFromSubQuery(), sel.getFillClauses(), sel.getUnknownMethods());
        } else if (statement instanceof UpdateStatement) {
            UpdateStatement upd = (UpdateStatement) statement;
            for (SetClause set : upd.getSets()) {
                if (set.getColumn() != null && tenantColumn.equals(set.getColumn().getColumnName())) {
                    SqlPreviewService.LOG.info("injectTenantLine: SKIP column in SET, col=" + tenantColumn + ", stmt=UPDATE");
                    return statement;
                }
            }
            if (p.conditionReferencesColumn(upd.getConditions(), tenantColumn)) {
                SqlPreviewService.LOG.info("injectTenantLine: SKIP column already in WHERE, col=" + tenantColumn + ", stmt=UPDATE");
                return statement;
            }
            SqlPreviewService.LOG.info("injectTenantLine: INJECT col=" + tenantColumn + ", stmt=UPDATE, table=" + table.getTableName());
            List<Condition> conditions = new ArrayList<>(upd.getConditions());
            conditions.add(new Condition.Simple(
                    new ColumnRef(upd.getTableAlias(), tenantColumn, null, null, null, null, null),
                    "=", new SqlValue.Placeholder(tenantColumn + " (= ?)"), null));
            return new UpdateStatement(upd.getTable(), upd.getSets(), conditions, upd.getRawTail(), upd.getTableAlias(), upd.getJoins());
        } else if (statement instanceof DeleteStatement) {
            DeleteStatement del = (DeleteStatement) statement;
            if (p.conditionReferencesColumn(del.getConditions(), tenantColumn)) {
                SqlPreviewService.LOG.info("injectTenantLine: SKIP column already in WHERE, col=" + tenantColumn + ", stmt=DELETE");
                return statement;
            }
            SqlPreviewService.LOG.info("injectTenantLine: INJECT col=" + tenantColumn + ", stmt=DELETE, table=" + table.getTableName());
            List<Condition> conditions = new ArrayList<>(del.getConditions());
            conditions.add(new Condition.Simple(
                    new ColumnRef(del.getTableAlias(), tenantColumn, null, null, null, null, null),
                    "=", new SqlValue.Placeholder(tenantColumn + " (= ?)"), null));
            return new DeleteStatement(del.getTable(), conditions, del.getDeleteTargets(), del.getTableAlias(), del.getJoins());
        }
        return statement;
    }

    /**
     * 解析 HQL 对应的实体表信息。
     *
     * <p>优先使用 entityClass（PsiClass 直接解析）；否则按 entityClassName 查找 {@code @Entity} 类
     * （含 {@code @Entity(name=...)} 实体别名反查）；最后从 HQL 的 FROM 子句提取类名查找 / hbm 映射兜底。</p>
     */
    @Nullable
    public static TableInfo resolveHqlTable(
            @NotNull SqlPreviewService p,
            @Nullable PsiClass entityClass,
            @Nullable String entityClassName,
            @NotNull String hql) {
        return resolveHqlTable(p, entityClass, entityClassName, hql, null);
    }

    @Nullable
    public static TableInfo resolveHqlTable(@NotNull SqlPreviewService p, @Nullable PsiClass entityClass,
            @Nullable String entityClassName, @NotNull String hql, @Nullable PsiElement context) {
        // 查询根实体才是权威；TypedQuery 结果类型、NamedQuery 宿主和查询名前缀都可能不是根实体。
        String rootName = p.extractEntityNameFromHql(hql);
        String className = rootName != null ? rootName : entityClassName;
        if (className == null) return null;
        var resolution = cn.song.mybatisplus.visualizer.psi.jpa.EntityAliasSweep.resolve(p.project, className, context);
        // 歧义是终态，不借显式类、XML 或别名 fallback 偷偷挑选一个。
        if (resolution.getAmbiguous()) {
            // T-EmbeddedIdentify W1：实体解析诊断日志——外部报障「@Embedded 不识别」排障锚点之一
            StringBuilder candidates = new StringBuilder();
            for (PsiClass candidate : resolution.getCandidates()) {
                if (candidates.length() > 0) candidates.append(", ");
                candidates.append(candidate.getQualifiedName() != null ? candidate.getQualifiedName()
                        : candidate.getName() != null ? candidate.getName() : "?");
            }
            SqlPreviewService.LOG.info("[T-EmbeddedIdentify] resolveHqlTable entity=" + className + " → 歧义终态 "
                    + "candidates=[" + candidates + "]");
            return null;
        }
        PsiClass target = resolution.psiClass();
        if (target == null && entityClass != null && classMatchesQueryEntity(entityClass, className)
                && isVisibleInQueryScope(entityClass, context)) target = entityClass;
        // 纯 XML 映射工程可以没有 Java 类，保留 HBM 路径。
        if (target == null) {
            SqlPreviewService.LOG.info("[T-EmbeddedIdentify] resolveHqlTable entity=" + className
                    + " → 未解析（走 HBM 回退判定） hasContext=" + (context != null));
            var hbmOnly = HbmXmlEntityResolver.resolve(className, p.project, context);
            return hbmOnly == null ? null : p.convertHbmMappingToTableInfo(hbmOnly);
        }
        TableInfo resolved = new JpaEntityResolver().resolve(target, context);
        // T-EmbeddedIdentify W1：实体解析诊断日志——解析成功路径（列数/嵌入列数供报障比对）
        String entityUrl = target.getContainingFile() != null && target.getContainingFile().getVirtualFile() != null
                ? target.getContainingFile().getVirtualFile().getUrl() : null;
        int embeddedCount = 0;
        for (ColumnInfo col : resolved.getColumns()) {
            if (col.isEmbedded()) embeddedCount++;
        }
        SqlPreviewService.LOG.info("[T-EmbeddedIdentify] resolveHqlTable entity=" + className + " → class="
                + target.getQualifiedName() + " url=" + entityUrl + " columns=" + resolved.getColumns().size()
                + " embedded=" + embeddedCount);
        if (!resolved.getColumns().isEmpty()) return resolved;
        var hbm = HbmXmlEntityResolver.resolve(className, p.project, context);
        return hbm == null ? resolved : p.convertHbmMappingToTableInfo(hbm);
    }

    private static boolean classMatchesQueryEntity(PsiClass clazz, String rootName) {
        String name = cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader.entityNameOf(clazz);
        if (name == null || name.isBlank()) name = clazz.getName();
        return rootName.equals(clazz.getQualifiedName()) || rootName.equals(name);
    }

    private static boolean isVisibleInQueryScope(PsiClass clazz, PsiElement context) {
        Boolean visible = cn.song.mybatisplus.visualizer.converter.jpa.JpaAliasTableResolver.recoverJpaPsi(() -> {
            var scope = cn.song.mybatisplus.visualizer.psi.EntityClassResolver.searchScope(clazz.getProject(), context);
            return clazz.getContainingFile() != null && clazz.getContainingFile().getVirtualFile() != null
                    && scope.contains(clazz.getContainingFile().getVirtualFile());
        });
        return Boolean.TRUE.equals(visible);
    }

    /**
     * T-OracleLimitShape：Oracle 顶层分页子句的 Hibernate 版本边界提示（buildJpaPreviewResult 追加段）。
     *
     * 判据＝顶层分页子句（ORACLE_LIMIT_SHAPE_CLAUSE + JpaQueryEnhancer.containsTopLevelClause），
     * 关键词含 {@code LIMIT}/{@code OFFSET}/{@code FETCH} <b>与 {@code ROWNUM}</b>（T-RownumWarn）：
     * 文案同时解释 5.x 的 ROWNUM 包装与 6.x 的 {@code OFFSET…FETCH}，只认后三词等于让横幅在它自己描述的
     * 5.x 形态（{@code SELECT * FROM ( … ) WHERE ROWNUM <= ?}）下永不出现。
     * 返回 null 即无提示（非 Oracle 方言 / 产物无分页）。
     */
    @Nullable
    private static String oracleLimitShapeWarning(@NotNull Dialect dialect, @NotNull String sql) {
        if (dialect != cn.song.mybatisplus.visualizer.sql.OracleDialect.INSTANCE) return null;
        if (!JpaQueryEnhancer.containsTopLevelClause(sql, ORACLE_LIMIT_SHAPE_CLAUSE)) return null;
        return "Oracle 分页形态取决于 Hibernate 大版本：5.x（Spring Boot 2.x）一律包成 ROWNUM 子查询，"
                + "6.x + 12c 才用 OFFSET…FETCH；Oracle 11g 及以前不支持 FETCH 语法";
    }

    /**
     * 合并两段警示文本（T-EntityInheritanceMatrix E5）：空段跳过、非空段以换行连接；
     * 两段都为空返回 null（面板不显示横幅，既有链路零变化）。
     */
    @Nullable
    static String mergeWarning(@Nullable String base, @NotNull List<String> extra) {
        List<String> parts = new ArrayList<>();
        if (base != null && !base.isBlank()) parts.add(base);
        for (String e : extra) {
            if (e != null && !e.isBlank()) parts.add(e);
        }
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    // ------------------------------------------------------------------
    // UI-1202-01（F-2 / T-PreviewPerfAdviceWiring）：性能建议的单点事实源
    // ------------------------------------------------------------------

    /**
     * F-2 性能建议的<b>单点事实源</b>（T-PreviewPerfAdviceWiring，UI-1202-01）：注解 / XML / pages /
     * Wrapper 五条预览链共用一份「SELECT 判定 + 方言同源 + ifEmpty」逻辑。
     *
     * <p>面板只按字段渲染（{@code result.perfWarnings == null} ⇒ 整行不出现），所以「性能建议」必须是
     * <b>预览结果的公共属性</b>，不能只在某条链上顺手补。此前注解 / XML / maintainPage 三条文本链各自
     * 拼 {@link PreviewResult} 时谁也没传该字段，同一条 SQL 换个预览入口就静默少一行（D272 真机证据：
     * Oracle 档 + 1001 项 IN，注解预览无建议、Wrapper 预览有）。</p>
     *
     * <p>判定口径（各链共用，禁止各写一份）：方言与面板同源（{@link PreviewResult#getEffectiveDialect}
     * 优先，缺席走 {@code DialectRegistry.decision} 既有证据链）；{@code ifEmpty} 置 null（空建议不占位）；
     * 分析复用 {@link cn.song.mybatisplus.visualizer.sql.SqlPerfAnalyzer}（自带 LRU 缓存）。</p>
     *
     * @param project    方言决策与绑定数据源探测用项目（null = 无项目上下文，仍可分析，方言按全局证据）
     * @param anchor     锚点 PSI（宿主方法 / 标签 / 文件），仅用于方言决策链取来源文件与模块；可为 null
     * @param statement  已知语句模型（Wrapper/JPA 链透传）；null 时回落 {@code previewModel} 的语句，
     *                   两者都没有才按 SQL 首关键字判 SELECT
     * @param selectOnly 是否只在<b>能判出 SELECT</b> 时分析。默认 true = ORM/注解/XML/pages 链的既有边界
     *                   （UPDATE/DELETE/INSERT 不跑性能建议——各自链上另有 BlockAttack 警示，再来一份是双报）
     * @param dialectOf  方言解析：返回 null = 本次无方言上下文（方言感知规则自动不判）。
     *                   Wrapper/JPA 链显式传「结果自带方言」（master {@code dialectOf = { _, _, _ -> dialect }}）
     */
    @NotNull
    public static PreviewResult withPerfAdvice(
            @NotNull PreviewResult result,
            @Nullable com.intellij.openapi.project.Project project,
            @Nullable PsiElement anchor,
            @Nullable SqlStatement statement,
            boolean selectOnly,
            @Nullable java.util.function.BiFunction<PreviewResult, PsiElement, Dialect> dialectOf) {
        if (result.getSql() == null || result.getSql().isBlank()) return result;
        if (selectOnly) {
            SqlStatement known = statement != null
                    ? statement
                    : (result.getPreviewModel() != null ? result.getPreviewModel().getStatement() : null);
            if (known != null) {
                if (!(known instanceof SelectStatement)) return result;
            } else if (!startsWithSelectKeyword(result.getSql())) {
                return result;
            }
        }
        Dialect dialect = dialectOf != null ? dialectOf.apply(result, anchor) : perfAdviceDialect(result, project, anchor);
        List<cn.song.mybatisplus.visualizer.sql.perf.PerfWarning> warnings = cn.song.mybatisplus.visualizer.sql.SqlPerfAnalyzer
                .analyze(result.getSql(), dialect, boundAnsiQuotesOrNull(project));
        return result.withPerfWarnings(warnings == null || warnings.isEmpty() ? null : warnings);
    }

    /** Kotlin 默认参数等价重载：{@code statement} 缺省（XML/pages/iBatis 链没有语句模型时）。 */
    @NotNull
    public static PreviewResult withPerfAdvice(
            @NotNull PreviewResult result,
            @Nullable com.intellij.openapi.project.Project project,
            @Nullable PsiElement anchor) {
        return withPerfAdvice(result, project, anchor, null, true, null);
    }

    /** 结果自带方言优先；缺席时走 {@code DialectRegistry.decision} 同一条证据链（与面板同源）。 */
    @NotNull
    private static Dialect perfAdviceDialect(@NotNull PreviewResult result,
                                             @Nullable com.intellij.openapi.project.Project project,
                                             @Nullable PsiElement anchor) {
        Dialect effective = result.getEffectiveDialect();
        if (effective != null) return effective;
        String name;
        try {
            name = cn.song.mybatisplus.visualizer.sql.DialectRegistry.INSTANCE.decision(
                    project,
                    anchor != null && anchor.getContainingFile() != null
                            ? anchor.getContainingFile().getVirtualFile() : null,
                    anchor != null ? anchor.getContainingFile() : null,
                    null,
                    null,
                    result.getSql(),
                    null).dialectName();
        } catch (Throwable t) {
            // getOrNull 语义：决策链任何失败回落 MySQL 默认（与既有 decision 链的兜底一致）
            name = null;
        }
        return cn.song.mybatisplus.visualizer.sql.DialectRegistry.INSTANCE.byName(name);
    }

    /**
     * 文本链的 SELECT 判定：剥掉前导空白与注释后取首个关键字，<b>只认 {@code SELECT}</b>。
     *
     * <p>刻意不解析 SQL（JSqlParser 在 SqlPerfAnalyzer 里还会再解析一次，这里不该付两遍代价），
     * 也刻意不猜形态：{@code WITH … SELECT}、{@code (SELECT …) UNION …} 这类首关键字不是 SELECT 的
     * 写法判不出就不分析——漏一条建议比把 UPDATE 当 SELECT 报（假建议）更容易被用户接受。</p>
     */
    private static boolean startsWithSelectKeyword(@NotNull String sql) {
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                while (i < n && sql.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) i++;
                i = (i + 1 < n) ? i + 2 : n;
            } else {
                int start = i;
                while (i < n && Character.isLetter(sql.charAt(i))) i++;
                return i - start == "SELECT".length()
                        && sql.regionMatches(true, start, "SELECT", 0, "SELECT".length());
            }
        }
        return false;
    }

    /**
     * T-DialectQuoteWarn §十二：绑定数据源是否<b>已声明</b> {@code sql_mode} 含 {@code ANSI_QUOTES}
     * （三态：{@code true}/{@code false}/{@code null}＝未知）。性能分析的三态参数与面板指示行同源，
     * 见 {@link cn.song.mybatisplus.visualizer.sql.SqlPerfAnalyzer#analyze}。
     *
     * <p>绑定源与预览面板指示行<b>同源同优先级</b>：活控制台绑定 &gt; last-used 记忆 &gt; 未绑定（null）。
     * 拿到名字后按名取 URL，<b>不用</b> firstUrl——首个数据源与绑定源可以不同且 ANSI_QUOTES 状态相反。
     * 取不到名字/URL/无法判定 → null（未知），规则据此降级 WARN（不假装知道连接选项）。
     * 全程自吞异常：无项目/无 Database 插件/反射失败一律回落 null，绝不影响预览主流程。</p>
     */
    @Nullable
    static Boolean boundAnsiQuotesOrNull(@Nullable com.intellij.openapi.project.Project project) {
        String name;
        try {
            name = cn.song.mybatisplus.visualizer.execute.DataSourceSelector.boundConsoleDataSourceName();
        } catch (Throwable ignored) {
            name = null; // getOrNull 语义
        }
        if (name == null && project != null) {
            try {
                name = cn.song.mybatisplus.visualizer.execute.DataSourceSelector.rememberedDataSourceName(project);
            } catch (Throwable ignored) {
                name = null;
            }
        }
        if (name == null) return null;
        String url;
        try {
            url = project != null
                    ? cn.song.mybatisplus.visualizer.sql.DataSourceUrlProbe.urlByName(project, name) : null;
        } catch (Throwable ignored) {
            url = null;
        }
        if (url == null) return null;
        try {
            return cn.song.mybatisplus.visualizer.sql.DataSourceUrlProbe.ansiQuotesFromUrl(url);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
