package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.config.ProjectPluginSettings
import cn.song.mybatisplus.visualizer.converter.ConverterRegistry
import cn.song.mybatisplus.visualizer.history.SqlHistoryEntry
import cn.song.mybatisplus.visualizer.history.SqlHistoryManager
import cn.song.mybatisplus.visualizer.log.SqlLogManager
import cn.song.mybatisplus.visualizer.log.sqlLogManagerIfCreated
import cn.song.mybatisplus.visualizer.sql.interceptor.DataPermissionPlaceholder
import cn.song.mybatisplus.visualizer.sql.interceptor.DynamicTableNameProcessor
import cn.song.mybatisplus.visualizer.sql.interceptor.PaginationSimulator
import cn.song.mybatisplus.visualizer.sql.interceptor.TenantLineEnhancer
import cn.song.mybatisplus.visualizer.converter.EasyQueryConverter
import cn.song.mybatisplus.visualizer.converter.MdsConverter
import cn.song.mybatisplus.visualizer.converter.QuerydslConverter
import cn.song.mybatisplus.visualizer.converter.QueryWrapperParser
import cn.song.mybatisplus.visualizer.converter.jpa.CriteriaQueryConverter
import cn.song.mybatisplus.visualizer.converter.jpa.DerivedQueryConverter
import cn.song.mybatisplus.visualizer.converter.jpa.HqlConverter
import cn.song.mybatisplus.visualizer.converter.jpa.JpaAliasPropertyMapper
import cn.song.mybatisplus.visualizer.converter.jpa.JpaCrudOperationConverter
import cn.song.mybatisplus.visualizer.converter.jpa.JpaQueryEnhancer
import cn.song.mybatisplus.visualizer.converter.jpa.JpqlConverter
import cn.song.mybatisplus.visualizer.converter.jpa.PartTreeParser
import cn.song.mybatisplus.visualizer.converter.jpa.QueryByExampleConverter
import cn.song.mybatisplus.visualizer.converter.jpa.SpecificationQueryConverter
import cn.song.mybatisplus.visualizer.psi.jpa.CriteriaQueryLocator
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import cn.song.mybatisplus.visualizer.psi.jpa.DaoQueryKind
import cn.song.mybatisplus.visualizer.psi.jpa.HqlEntityNameExtractor
import cn.song.mybatisplus.visualizer.psi.jpa.HqlQueryInfo
import cn.song.mybatisplus.visualizer.psi.jpa.HqlQueryLocator
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.ConditionView
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SetClause
import cn.song.mybatisplus.visualizer.model.SqlPreviewModel
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.AssociationInfo
import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate
import cn.song.mybatisplus.visualizer.psi.MapperAnnotationTemplateLocator
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.psi.BatchOperationConverter
import cn.song.mybatisplus.visualizer.psi.WrapperCache
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import cn.song.mybatisplus.visualizer.psi.jpa.DerivedMethodLocator
import cn.song.mybatisplus.visualizer.psi.jpa.HbmXmlEntityResolver
import cn.song.mybatisplus.visualizer.psi.jpa.HbmXmlMapping
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader
import cn.song.mybatisplus.visualizer.psi.jpa.JpqlQueryLocator
import cn.song.mybatisplus.visualizer.psi.jpa.NamedQueryLocator
import cn.song.mybatisplus.visualizer.psource.JdbcTemplateSqlLocator
import cn.song.mybatisplus.visualizer.psource.JdbcTemplateSqlPreviewService
import cn.song.mybatisplus.visualizer.sql.Dialect
import cn.song.mybatisplus.visualizer.sql.DialectRegistry
import cn.song.mybatisplus.visualizer.sql.OracleDialect
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer
import cn.song.mybatisplus.visualizer.sql.resolvedLimitShape
import cn.song.mybatisplus.visualizer.sql.withResolvedLimitShape
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import cn.song.mybatisplus.visualizer.sql.SqlPerfAnalyzer
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.TableConfigSignature
import cn.song.mybatisplus.visualizer.xml.directTextOf
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil

// 扩展函数看不到接收者类的 companion 成员，显式 import 引入：
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService.Companion.DEFAULT_TENANT_COLUMN
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService.Companion.LOG
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService.LogicDeleteState

// T-M53-II（2026-10-10）：以下为 SqlPreviewService 的「ORM 增强/条件注入/结果装配」内聚成员，
// 以同包扩展函数形式搬出——方法体逐字符搬运，被触及的私有成员已按需放宽为 internal。

// T-PerfSweep26 F104：本文件原六处函数体内现场 Regex(...) 构造提为文件级属性单例
// （同一 Regex 实例跨调用复用，模式逐字保留）。命名对齐 SqlPreviewService 伴生对象同款常量
// （SQL_WHITESPACE_RUN / LIMIT_OFFSET_FETCH_CLAUSE / ORDER_BY_CLAUSE，模式相同）；
// 不直接引用彼处常量：其为 private，且本文件是扩展函数文件无 companion——以文件级 private val
// 为同构形态。
private val SQL_WHITESPACE_RUN = Regex("\\s+")

private val LIMIT_OFFSET_FETCH_CLAUSE = Regex("(?i)\\b(LIMIT|OFFSET|FETCH)\\b")

// T-RownumWarn：Oracle 分页形态横幅的判据（[LIMIT_OFFSET_FETCH_CLAUSE] + `ROWNUM`）。
// 为什么不复用 [LIMIT_OFFSET_FETCH_CLAUSE]：本文件那份还供 [applyJpaMethodEnhancements] 的「查询内已含
// 分页子句 → 不重复追加方法分页」判定用，那是**决定要不要追加分页**的语义；把 `ROWNUM` 掺进去会改变
// 追加行为（非本任务面）。同理 SqlPreviewService 伴生对象那份供自定义 DAO 追加判定，也不动。
// 故横幅单列一条判据，只多认 Hibernate 5.x 的 `WHERE ROWNUM <= ?` 包装形态。
// `\bROWNUM\b` 词边界：`rownum_`（5.x 双层包装的别名）/ `is_rownum` 这类列名不命中。
private val ORACLE_LIMIT_SHAPE_CLAUSE = Regex("(?i)\\b(LIMIT|OFFSET|FETCH|ROWNUM)\\b")

private val ORDER_BY_CLAUSE = Regex("(?i)\\bORDER\\s+BY\\b")

internal fun SqlPreviewService.convertOtherOrm(call: PsiMethodCallExpression, resolveVariables: Boolean): PreviewResult? {
    val eq = EasyQueryConverter.convert(call, resolveVariables)
    if (eq != null) {
        return PreviewResult(
            sql = eq.sql,
            compactSql = eq.sql.replace(SQL_WHITESPACE_RUN, " ").trim(),
            unresolvedParams = eq.paramSources,
            paramTable = ParameterReplacer.buildParamTable(eq.paramSources),
            paramHints = eq.paramHints,
            wrapperType = WrapperType.EQ_PROXY,
            tableName = eq.tableName,
            warning = eq.warning,
            columns = eq.columns,
            batchModel = eq.batchModel,
        )
    }
    val mds = MdsConverter.convert(call, resolveVariables)
    if (mds != null) {
        return PreviewResult(
            sql = mds.sql,
            compactSql = mds.sql.replace(SQL_WHITESPACE_RUN, " ").trim(),
            unresolvedParams = mds.paramSources,
            paramTable = ParameterReplacer.buildParamTable(mds.paramSources),
            paramHints = mds.paramHints,
            wrapperType = WrapperType.MDS,
            tableName = mds.tableName,
            warning = mds.warning,
            columns = mds.columns,
        )
    }
    val qd = QuerydslConverter.convert(call, resolveVariables)
    if (qd != null) {
        return PreviewResult(
            sql = qd.sql,
            compactSql = qd.sql.replace(SQL_WHITESPACE_RUN, " ").trim(),
            unresolvedParams = qd.paramSources,
            paramTable = ParameterReplacer.buildParamTable(qd.paramSources),
            paramHints = qd.paramHints,
            wrapperType = WrapperType.QD,
            tableName = qd.tableName,
            warning = qd.warning,
            columns = qd.columns,
        )
    }
    return null
}

/**
 * JPA 推导查询预览（F-14 阶段四）：解析 Repository 方法名 → PartTree → SqlStatement → PreviewResult。
 *
 * 供 [cn.song.mybatisplus.visualizer.ui.gutter.JpaGutterLineMarkerProvider] 点击调用与
 * T-J9 调用点反查（ConvertToSqlAction）调用。
 *
 * @param method   Repository 声明方法
 * @param callArgs T-J9 调用点实参（`userRepository.findByName(x, PageRequest.of(0, 20))` 的实参列表）；
 *                 非 null 时对 PageRequest.of / Sort.by 做静态求值（有字面量就内联渲染，无则 ? 占位）
 */

internal fun SqlPreviewService.applyJpaMethodEnhancements(
    method: PsiMethod?,
    sql: String,
    table: TableInfo?,
    native: Boolean,
    limitAppliedInModel: Boolean = false,
    pageNotes: List<String>? = null,
    dialectOverride: Dialect? = null,
): String = runCatching {
    if (method == null) return@runCatching sql
    // T-PS5-03：方言由调用入口求一次后透传（未传则本地求一次，语义不变）——单次预览的
    // `DialectRegistry.effective` 调用数由「增强/分页/结果构建各一次」收敛为入口一次
    val dialect = dialectOverride ?: currentDialect()
    val notes = mutableListOf<String>()
    var enhanced = sql
    // T-OracleLimitShape 第二步：分页形态（Oracle 5.x / 已知 ≤11g = 整条语句包装）要包住**最终**语句，
    // 故包装形态先记下来、等 JOIN 行与 @Lock 子句都拼完再落（尾段形态仍在原位追加，产物逐字不变）。
    var deferredWrapLimit: LimitClause? = null

    // T-J15：@EntityGraph → LEFT JOIN（JPQL/HQL 非原生路径；原生查询运行时不应用实体图）
    var joinLines: List<String> = emptyList()
    JpaQueryEnhancer.entityGraph(method)?.let { graph ->
        if (native || table == null) {
            notes += "@EntityGraph(attributePaths)：原生 SQL 查询运行时不应用实体图，预览不追加 JOIN"
        } else {
            val (joins, graphNotes) = JpaQueryEnhancer.resolveEntityGraphJoins(graph, table)
            notes += graphNotes
            val mainAlias = detectMainAlias(enhanced, table)
            joinLines = joins.map { JpaQueryEnhancer.renderJoinLine(it, mainAlias, dialect) }
            if (joins.isNotEmpty()) {
                notes += "@EntityGraph(attributePaths=${graph.paths.joinToString(", ")})：按实体图 LEFT JOIN 抓取（type=${graph.type ?: "LOAD"}）"
            }
        }
    }

    // T-J10：Pageable/Limit → LIMIT；Sort → ORDER BY（查询内已有子句时降级注释）。
    // limitAppliedInModel：派生/Criteria 路径 LIMIT 已在语句模型级挂载（传 true 跳过文本追加，
    // 避免同语句双 LIMIT）；
    // pageNotes 非 null：调用方已完成分页/排序分析（含调用点实参求值，T-J9/J10），notes 直接透传、
    // 跳过本方法内的二次分析（callArgs=null 的重分析会产出与实际内联结果相悖的「静态不可解析」注释）
    if (pageNotes != null) {
        notes += pageNotes
    } else {
        JpaQueryEnhancer.evaluatePageSort(method, null, dialect, table)?.let { pageSort ->
            notes += pageSort.notes
            pageSort.limit?.let { limit ->
                if (limitAppliedInModel ||
                    JpaQueryEnhancer.containsTopLevelClause(enhanced, LIMIT_OFFSET_FETCH_CLAUSE)
                ) {
                    if (!limitAppliedInModel) {
                        notes += "查询内已含分页子句，方法分页参数以查询内为准（预览不重复追加）"
                    }
                } else if (dialect.resolvedLimitShape(method.project).usesRownumWrapper) {
                    // 包装形态：留到 JOIN 行 / @Lock 之后落（见 deferredWrapLimit 声明处的说明）
                    deferredWrapLimit = limit
                } else {
                    enhanced = dialect.appendOrWrapLimit(enhanced, limit)
                }
            }
            if (pageSort.orderBy.isNotEmpty()) {
                if (JpaQueryEnhancer.containsTopLevelClause(enhanced, ORDER_BY_CLAUSE)) {
                    notes += "查询内已含 ORDER BY，Sort 参数运行时与其合并"
                } else {
                    enhanced += "\nORDER BY " + pageSort.orderBy.joinToString(", ") {
                        it.column.qualifiedName + if (it.asc) " ASC" else " DESC"
                    }
                }
            }
        }
    }

    // JOIN 行插入（置于 LIMIT/ORDER BY 之前的顶层位置）
    enhanced = JpaQueryEnhancer.insertJoinLines(enhanced, joinLines)

    // T-J15：@Lock → FOR UPDATE / 共享锁方言差异注释
    JpaQueryEnhancer.lockClause(method)?.let { (clause, note) ->
        notes += note
        if (clause != null) enhanced += " $clause"
    }
    // T-OracleLimitShape 第二步：包装形态的分页在**最终语句**上落（此刻 JOIN 行与 @Lock 都已就位，
    // 包装不会把它们切到子查询外面）。统一入口，尾段形态此处是空操作（deferredWrapLimit 为 null）。
    deferredWrapLimit?.let { limit ->
        enhanced = dialect.withResolvedLimitShape(method.project) {
            dialect.appendOrWrapLimit(enhanced.trimEnd(), limit)
        }
    }
    // T-J15：@QueryHints 逐条注释
    notes += JpaQueryEnhancer.queryHintNotes(method)
    // T-J22：返回类型 notes + Page 返回时展示 @Query.countQuery 的 count SQL
    notes += JpaQueryEnhancer.returnTypeNotes(method)
    notes += countQueryNotes(method, table)

    // 既有口径（不改）：没有任何注释产出就退回原 SQL（尾段形态同样在此被丢弃——两种形态保持同一取舍）
    if (notes.isEmpty()) return@runCatching sql
    enhanced + notes.filter { it.isNotBlank() }.joinToString("") { "\n-- $it" }
}.getOrDefault(sql)

/** T-J22：@Query.countQuery → count SQL 注释行（Page 返回语义；转换失败降级原文注释）。 */

/**
 * T-OracleLimitShape：Oracle 分页形态的 **Hibernate 大版本**边界提示（只提示，不改渲染形态）。
 *
 * 真机依据（hibernate-core **5.6.4** 的 `LimitHandler` 实跑，探针可复跑）：
 *  - Oracle 8i/9i/10g/12c 方言，max only → `select * from ( <sql> ) where rownum <= ?`；
 *  - Oracle 8i/10g/12c 方言，offset + max → `select * from ( select row_.*, rownum rownum_
 *    from ( <sql> ) row_ … ) where rownum_ > ?`；
 *  - **5.x 对 Oracle 从不输出 `FETCH FIRST`**；只有 6.x 的 `OracleDialect`（12c+）才用 `OFFSET…FETCH`。
 *
 * 故 [OracleDialect] 产出的 `FETCH FIRST …` / `OFFSET … FETCH NEXT …` 是 **12c+ 合法形态**、语义与
 * 5.x 的 ROWNUM 包装等价，但 11g 及以前不支持该语法、且与 5.x 真机不同形——预览不说这句，用户会把
 * 预览当运行时 SQL 的唯一真相，拷去 11g 直接语法错。
 *
 * 判据＝顶层分页子句（[ORACLE_LIMIT_SHAPE_CLAUSE] + [JpaQueryEnhancer.containsTopLevelClause]），
 * 关键词含 `LIMIT` / `OFFSET` / `FETCH` **与 `ROWNUM`**：文案同时解释 5.x 的 ROWNUM 包装与 6.x 的
 * `OFFSET…FETCH`，只认后三词等于让横幅在它自己描述的 5.x 形态（`SELECT * FROM ( … ) WHERE ROWNUM <= ?`）
 * 下永不出现（T-RownumWarn）。返回 null 即无提示（非 Oracle 方言 / 产物无分页）。
 */
private fun oracleLimitShapeWarning(dialect: Dialect, sql: String): String? {
    if (dialect !== OracleDialect) return null
    if (!JpaQueryEnhancer.containsTopLevelClause(sql, ORACLE_LIMIT_SHAPE_CLAUSE)) return null
    return "Oracle 分页形态取决于 Hibernate 大版本：5.x（Spring Boot 2.x）一律包成 ROWNUM 子查询，" +
        "6.x + 12c 才用 OFFSET…FETCH；Oracle 11g 及以前不支持 FETCH 语法"
}

internal fun SqlPreviewService.buildJpaPreviewResult(
    statement: SqlStatement,
    convertedSql: String,
    tableName: String,
    paramNames: List<String>,
    method: PsiMethod?,
    inClauseParams: Set<String> = emptySet(),
    dialectOverride: Dialect? = null,
    dialectDecision: cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision? = null,
    placeholderParamNames: List<String> = emptyList(),
    duplicateParamNames: Set<String> = emptySet(),
    initialParamValues: Map<String, String> = emptyMap(),
    /** T-PagesHql：转换降级清单（空 = 无降级）；pages 链据此并入 warning 展示。 */
    degradations: List<String> = emptyList(),
): PreviewResult {
    // T-PS5-03：方言由调用入口透传（未传则本地求一次）——见 applyJpaMethodEnhancements 同款说明
    val dialect = dialectOverride ?: currentDialect()
    val views = collectConditionViews(statement)
    // T-JpaParamOrder F3：占位符名序可用性判定——convertedSql 可能是增强后形态（LIMIT 等），
    // 但增强不增删 `?`；全部 `?` 均来自命名参数时启用按名回填，否则置空维持按序
    val usableNamedSources = usableNamedPlaceholderSources(convertedSql, placeholderParamNames).orEmpty()
    // T-JpaParamOrder F3：回填提示与「渲染实际用的 sources」平行——按名回填启用时随名序，
    // 否则随面板行序（paramNames），保证 backfillParamsBySource 的第 i 位提示对第 i 位来源
    val backfillSources = usableNamedSources.ifEmpty { paramNames }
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
    val effectiveInClauseParams = inClauseParams + collectInConditionSources(statement)
    val paramHints = if (backfillSources.isNotEmpty()) {
        backfillSources.map { name ->
            val inList = name in effectiveInClauseParams
            val isNumeric = isNumericParam(method, name)
            // 数值类型不加引号，其他类型（String/Date 等）加引号；
            // T-DateLiteralBackfill：日期族额外置 temporal，回填时产 ANSI 类型字面量
            ParamHint(quote = !isNumeric, inList = inList, temporal = isTemporalParam(method, name))
        }
    } else emptyList()
    // T-OracleLimitShape：Oracle + 顶层分页子句 → 追加一条 Hibernate 版本边界说明。
    // 「追加」不是「覆盖」：既有 BlockAttack 警示（UPDATE/DELETE 无 WHERE）原样保留，用「；」拼接。
    val baseWarning = buildJpaWarning(statement)
    val limitShapeWarning = oracleLimitShapeWarning(dialect, convertedSql)
    val warning = when {
        limitShapeWarning == null -> baseWarning
        baseWarning.isNullOrBlank() -> limitShapeWarning
        else -> "$baseWarning；$limitShapeWarning"
    }
    // T-EntityInheritanceMatrix E5：实体解析降级（父类不可解析等）必须随预览一起显示——
    // 并入 warning（面板 ⚠ 横幅）+ degradations（惰性清单），不许静默丢列。
    val tableDegradations = (statement.table as? TableInfo)?.degradations.orEmpty()
    // UI-1203-04：属性映射降级（未映射路径 / 列名存疑）**必须进 warning**。[PreviewResult.degradations]
    // 是惰性字段（JPA 链路只携带不展示），只塞清单等于用户看不见，而「条件被静默丢弃 / 列名存疑」
    // 正是要让人看见的那类缺陷。其余降级种类（关联路径注释、实体清单未展开等）沿用既有惰性口径，
    // 故只按标记词提升这两类；既有链路两者皆空 ⇒ warning 文本与改前逐字一致。
    val mappingNotes = degradations.filter {
        it.startsWith(JpaAliasPropertyMapper.UNMAPPED_MARKER) ||
            it.startsWith(JpaAliasPropertyMapper.NAMING_DOUBT_MARKER)
    }
    val panelDegradations = tableDegradations + mappingNotes
    return PreviewResult(
        sql = convertedSql,
        compactSql = convertedSql.replace(SQL_WHITESPACE_RUN, " ").trim(),
        unresolvedParams = paramNames,
        paramTable = ParameterReplacer.buildParamTable(paramNames),
        paramHints = paramHints,
        wrapperType = null,
        tableName = tableName,
        warning = mergeWarning(warning, panelDegradations),
        // T-OracleLimitShape：本条提示是**信息级说明**（渲染本身完整、SQL 可执行），不是「预览未完整还原」
        // ——仅在没有任何真降级警示（BlockAttack / 实体解析降级 / 属性映射降级）时才升为信息级横幅（`ℹ`）。
        informationalWarning = limitShapeWarning != null && baseWarning.isNullOrBlank() && panelDegradations.isEmpty(),
        columns = (statement.table as? TableInfo)?.allColumnNames ?: emptyList(),
        previewModel = if (views.isEmpty()) null else SqlPreviewModel(statement, dialect, formatSql(), views),
        renderedDialect = dialect,
        dialectDecision = dialectDecision,
        // F-1 修复：JPA 联表派生查询同款缺口——图 Tab 判据与 previewModel 解耦
        diagramStatement = (statement as? SelectStatement)?.takeIf { it.joins.isNotEmpty() },
        placeholderParamNames = usableNamedSources,
        duplicateParamNames = duplicateParamNames,
        initialParamValues = initialParamValues,
        // T-PresetMethodScope：HQL/JPA 链路不落历史条目（recordHistory 未调用），作用域必须在此写入，
        // 否则同一段 HQL 写在两个方法里仍共用「表名 + SQL 指纹」键。
        originScopeKey = cn.song.mybatisplus.visualizer.psi.PreviewOriginScope.of(method, project),
        degradations = degradations + tableDegradations,
    ).withPerfAdvice(project, anchor = method, statement = statement, dialectOf = { _, _, _ -> dialect })
}

/**
 * 合并两段警示文本（T-EntityInheritanceMatrix E5）：空段跳过、非空段以换行连接；
 * 两段都为空返回 null（面板不显示横幅，既有链路零变化）。
 */
internal fun mergeWarning(base: String?, extra: List<String>): String? =
    (listOfNotNull(base?.takeIf { it.isNotBlank() }) + extra.filter { it.isNotBlank() })
        .takeIf { it.isNotEmpty() }
        ?.joinToString("\n")

/**
 * F-2 / T-PreviewPerfAdviceWiring（UI-1202-01）：性能建议的**单点事实源**。
 *
 * 面板只按字段渲染（`result.perfWarnings == null` ⇒ 整行不出现，不占高、不给提示），所以「性能建议」
 * 必须是**预览结果的公共属性**，不能只在某条链上顺手补。此前它被当成 Wrapper 预览的附加物：注解 SQL /
 * XML / maintainPage 三条文本链各自拼 [PreviewResult] 时谁也没传该字段，同一条 SQL 换个预览入口就静默
 * 少一行（D272 真机证据：Oracle 档 + 1001 项 IN，注解预览无建议、Wrapper 预览有）。
 *
 * 判定口径（各链共用，禁止各写一份）：
 *  - **方言与面板同源**：结果自带的渲染方言（面板 `withResolvedDialect` 的 `capturedDialect`；
 *    模型载体的 `previewModel.dialect` / `batchModel.dialect` 同义）优先，缺席时才走
 *    [DialectRegistry.decision] 那条既有证据链（数据源 → 项目配置/依赖 → SQL 语法特征 → 平台设置）。
 *    不在这里另立一套判断——否则会出现「面板写 Oracle、分析按 MySQL」的二义：1001 项 IN 在 MySQL 下
 *    不报，用户就以为 Oracle 也安全（D272 的风险项）；
 *  - `ifEmpty { null }`：空建议不占位，与接线前逐字同口径；
 *  - 分析本身复用 [SqlPerfAnalyzer]（自带 LRU 缓存：同 SQL + 同方言 + 同 ANSI_QUOTES 三态只算一次）。
 *
 * @param project 方言决策与绑定数据源探测用项目（null = 无项目上下文，仍可分析，方言按全局证据）
 * @param anchor 锚点 PSI（宿主方法 / 标签 / 文件），仅用于方言决策链取来源文件与模块；可为 null
 * @param statement 已知语句模型（Wrapper/JPA 链透传）；null 时回退 [PreviewResult.previewModel] 的语句，
 *                  两者都没有才按 SQL 首关键字判 SELECT
 * @param selectOnly 是否只在**能判出 SELECT** 时分析。默认 true = ORM/注解/XML/pages 链的既有边界
 *                  （UPDATE / DELETE / INSERT 不跑性能建议——它们在各自链上另有 BlockAttack 警示，
 *                  再来一份性能建议是双报）；裸 SQL 粘贴链传 false 保持「行为不变」（见 [dialectOf]）
 * @param dialectOf 方言解析：返回 null = 本次无方言上下文（方言感知规则自动不判）。默认与面板同源；
 *                  裸 SQL 链显式传 null
 */
internal fun PreviewResult.withPerfAdvice(
    project: Project?,
    anchor: PsiElement? = null,
    statement: SqlStatement? = null,
    selectOnly: Boolean = true,
    dialectOf: (PreviewResult, Project?, PsiElement?) -> Dialect? = ::perfAdviceDialect,
): PreviewResult {
    if (sql.isBlank()) return this
    if (selectOnly) {
        val known = statement ?: previewModel?.statement
        if (known != null) {
            if (known !is SelectStatement) return this
        } else if (!startsWithSelectKeyword(sql)) {
            return this
        }
    }
    val warnings = SqlPerfAnalyzer.analyze(sql, dialectOf(this, project, anchor), boundAnsiQuotesOrNull(project))
    return copy(perfWarnings = warnings.ifEmpty { null })
}

/** 结果自带方言优先；缺席时走 [DialectRegistry.decision] 同一条证据链（与面板的 `withResolvedDialect` 同源）。 */
private fun perfAdviceDialect(result: PreviewResult, project: Project?, anchor: PsiElement?): Dialect {
    result.effectiveDialect?.let { return it }
    val name = DialectRegistry.decision(
        project = project,
        sourceFile = anchor?.containingFile?.virtualFile,
        sqlPsiFile = anchor?.containingFile,
        sqlText = result.sql,
    ).dialectName
    return DialectRegistry.byName(name)
}

/**
 * 文本链的 SELECT 判定：剥掉前导空白与注释后取首个关键字，**只认 `SELECT`**。
 *
 * 刻意不解析 SQL（JSqlParser 在 [SqlPerfAnalyzer] 里还会再解析一次，这里不该付两遍代价），也刻意不
 * 猜形态：`WITH … SELECT`、`(SELECT …) UNION …` 这类首关键字不是 `SELECT` 的写法判不出就不分析——
 * 漏一条建议比把 UPDATE 当 SELECT 报（假建议）更容易被用户接受；Wrapper/JPA 链有语句模型走模型判据，
 * 不受此限。
 */
private fun startsWithSelectKeyword(sql: String): Boolean {
    var i = 0
    val n = sql.length
    while (i < n) {
        val c = sql[i]
        when {
            c.isWhitespace() -> i++
            c == '-' && i + 1 < n && sql[i + 1] == '-' -> {
                while (i < n && sql[i] != '\n') i++
            }
            c == '/' && i + 1 < n && sql[i + 1] == '*' -> {
                i += 2
                while (i + 1 < n && !(sql[i] == '*' && sql[i + 1] == '/')) i++
                i = if (i + 1 < n) i + 2 else n
            }
            else -> {
                val start = i
                while (i < n && sql[i].isLetter()) i++
                return i - start == "SELECT".length &&
                    sql.regionMatches(start, "SELECT", 0, "SELECT".length, ignoreCase = true)
            }
        }
    }
    return false
}

/**
 * T-DialectQuoteWarn §十二：绑定数据源是否**已声明** `sql_mode` 含 `ANSI_QUOTES`（三态：
 * `true`/`false`/`null`＝未知）。性能分析的三态参数与面板指示行同源，见 [SqlPerfAnalyzer.analyze]。
 *
 * 绑定源与预览面板指示行**同源同优先级**（[cn.song.mybatisplus.visualizer.ui.boundDataSourceNameForDisplay]
 * 的链）：活控制台绑定 [DataSourceSelector.boundConsoleDataSourceName] > last-used 记忆
 * [DataSourceSelector.rememberedDataSourceName]（面板 `bindstate.associated`）> 未绑定（null）。
 * 拿到名字后按名取 URL（[DataSourceUrlProbe.urlByName]），**不用** [DataSourceUrlProbe.firstUrl]
 * ——首个数据源与绑定源可以不同且 `ANSI_QUOTES` 状态相反（本项目 demo：首个 jpa_demo、绑定 mpj_demo），
 * 拿首个当绑定源会给出错误结论。
 *
 * 取不到名字/URL/无法判定 → null（未知），规则据此降级 WARN（不假装知道连接选项）。
 * 全程 runCatching：无项目/无 Database 插件/反射失败一律回落 null，绝不影响预览主流程。
 */
internal fun boundAnsiQuotesOrNull(project: Project?): Boolean? {
    val name = runCatching {
        cn.song.mybatisplus.visualizer.execute.DataSourceSelector.boundConsoleDataSourceName()
    }.getOrNull() ?: runCatching {
        project?.let { cn.song.mybatisplus.visualizer.execute.DataSourceSelector.rememberedDataSourceName(it) }
    }.getOrNull() ?: return null
    val url = runCatching {
        project?.let { cn.song.mybatisplus.visualizer.sql.DataSourceUrlProbe.urlByName(it, name) }
    }.getOrNull() ?: return null
    return runCatching { cn.song.mybatisplus.visualizer.sql.DataSourceUrlProbe.ansiQuotesFromUrl(url) }.getOrNull()
}

/**
 * 判断方法参数是否为数值类型（Integer/Long/BigDecimal 等）。
 *
 * 用于 IN 子句参数回填时决定是否需要引号：数值类型不加引号，字符串加引号。
 * 支持 Collection<NumericType>、NumericType[] 等集合/数组形态。
 */

/**
 * 锚点对应的 wrapper 变量名（判定层定位形参用）：锚点若是 `qw` 这样的引用表达式取 `qw`；
 * 内联链 / 方法实参（`mapper.query(new QueryWrapper<>().eq("id", 1))`）返回 null——
 * 那种形态没有变量名，判定层按「第一个 Wrapper 形参」兜底（见 locator KDoc）。
 */
internal fun wrapperVariableName(anchor: PsiElement): String? {
    (anchor as? com.intellij.psi.PsiReferenceExpression)?.referenceName
        ?.takeIf { it.isNotBlank() }
        ?.let { return it }
    // 声明锚点（`QueryWrapper<Order> qw = new QueryWrapper<>();` 上的标识符）：变量名挂在父节点上。
    // 真机实测（2026-12-10）：这条路径此前直接返回 null ⇒ 消费调用一个都匹配不上 ⇒ 注解模版从不生效。
    return (anchor.parent as? com.intellij.psi.PsiVariable)?.name?.takeIf { it.isNotBlank() }
}

/**
 * 注解模版骨架里 `#{}` / `${}` 的方法参数 mock 名。
 *
 * 模版是纯数据契约（[MapperAnnotationTemplate] 不带 `PsiMethod`），故这里只能提供**占位变量名本身**：
 * 骨架里其余 `#{}` 的名字在注解原文里可直接读到，回填层按 source 名字定位参数行，不必在此穷举；
 * 强行替它猜一堆 `param1..N` 反而会多出用户没有的参数行。
 */
internal fun templateParamNames(template: MapperAnnotationTemplate): List<String> =
    listOf(template.variable)

/**
 * T-MapperAnnotationWrapperTemplate / D323（T2-3）：在锚点所在**方法体内就地扫描**实参含该 wrapper 的
 * 消费调用，交给判定层 [MapperAnnotationTemplateLocator] 取注解模版；未命中返回 null。
 *
 * 为什么不用 `ReferencesSearch`：那条链依赖索引，索引构建期会同步等待（`XmlEwResolver` 已有 dumb 降级
 * 先例），把索引风险引到 Wrapper 预览链上是计划 §六明确排除的。就地扫描只看当前方法体的 AST——锚点
 * 一定在某处方法里，`new QueryWrapper<>().eq(...)` 的内联链则退到最近的调用表达式（它自己就是实参）。
 *
 * 判定层当前是**桩实现**（返回 null，由判定层车道落地），故本函数在接线完成前恒返回 null ——
 * 既有产物逐字节不变（`annotationTemplate == null` 走原路径）。
 *
 * @param anchor      预览锚点（wrapper 变量 / 内联链所在表达式）
 * @param wrapperName wrapper 变量名（同一方法内多处消费时定位用；null = 判定层取第一个 Wrapper 形参）
 */
internal fun SqlPreviewService.resolveAnnotationTemplate(
    anchor: PsiElement,
    wrapperName: String?,
): MapperAnnotationTemplate? {
    val method = PsiTreeUtil.getParentOfType(anchor, com.intellij.psi.PsiMethod::class.java, false) ?: return null
    // 锚点本身可能就是消费调用的实参（内联链 / 变量引用），否则向内层找最近的调用表达式
    val calls = if (anchor is PsiMethodCallExpression) listOf(anchor) else emptyList()
    // 声明锚点要把「实参里对那个变量的引用」也算命中：`mapper.query(qw)` 里的 `qw` 是 PsiReferenceExpression，
    // 与变量声明的标识符既非祖先也非相等（真机实测：只按 ancestry 判，候选调用列表恒为空，判定层根本没被调用过）。
    val anchorVariable = PsiTreeUtil.getParentOfType(
        anchor, com.intellij.psi.PsiVariable::class.java, false,
    )
    val bodyCalls = PsiTreeUtil.collectElementsOfType(method, PsiMethodCallExpression::class.java)
        .asSequence()
        .filter { call ->
            call.argumentList.expressions.any { arg ->
                arg == anchor ||
                    PsiTreeUtil.isAncestor(arg, anchor, false) ||
                    (wrapperName != null && arg.text.trim() == wrapperName) ||
                    (anchorVariable != null && arg is com.intellij.psi.PsiReferenceExpression && arg.resolve() == anchorVariable)
            }
        }
        .toList()
    // 优先「锚点作为实参」的调用；同一方法内命中多处时取文件中靠前者（与 XmlEwResolver「取第一处」口径一致）
    val candidates = (calls + bodyCalls).distinct().sortedBy { it.textRange.startOffset }
    for (call in candidates) {
        val template = MapperAnnotationTemplateLocator.resolve(project, call, wrapperName)
        if (template != null) return template
    }
    return null
}

/**
 * 判定注解模版命中后，用它算出**模版骨架**的初始 SQL 与参数来源（T2-3）。
 *
 * 片段此刻由 `SqlGenerator.generateWithParams` 产出（**绝不**再走 [SqlPreviewService.preview]——
 * 那会回到本条链的入口，是递归面；见计划 §3.2 第 1 条与 §七 R2）。面板之后的每次勾选/输入变化，
 * 都按同一公式重算（[AnnotationTemplateRenderer] 纯函数），所以这里与重渲染路径必须共用它。
 *
 * @param template  注解模版
 * @param statement 已跑完全部注入（逻辑删除 / 乐观锁 / 租户 / 分页）的最终语句模型
 * @param dialect   渲染方言
 * @param compact   是否压缩输出（面板格式设置）
 * @param paramNames 方法参数 mock 名（骨架里其余 `#{}` 与 `${}` 变量据此建占位）
 * @return 骨架渲染产物；**片段全缺失**（例如 `sqlSet` 用在 SELECT 上，骨架要的片段一个也取不到）时
 *         返回 null，调用方保持现状渲染——那种产物只会是骨架原文，比现状更不可信
 */
internal fun SqlPreviewService.renderAnnotationTemplateSql(
    template: MapperAnnotationTemplate,
    statement: SqlStatement,
    dialect: cn.song.mybatisplus.visualizer.sql.Dialect,
    compact: Boolean,
    paramNames: List<String> = emptyList(),
    enabledConditionIds: Set<String>? = null,
): AnnotationTemplateRenderer.Rendered? {
    val wrapperSql = SqlGenerator.generateWithParams(
        statement = statement,
        compact = compact,
        dialect = dialect,
        enabledConditionIds = enabledConditionIds,
    ).sql
    val rendered = AnnotationTemplateRenderer.render(template, wrapperSql, paramNames)
    // 片段结构性全缺失 = 一个也没注入成 → 不接管（保持现状渲染）。注意 `customSqlSegment` 取到空串
    // 不算缺失——那是「wrapper 无条件」的合法形态，产物就该是「骨架去掉占位」（对齐 MP，不补 WHERE）。
    val total = template.fragmentKinds().size
    return rendered.takeIf { it.missingFragments.size < total }
}

/** 模版声明的片段种类（按变量同名的占位去重）；无占位返回空。 */
private fun MapperAnnotationTemplate.fragmentKinds(): List<String> =
    cn.song.mybatisplus.visualizer.xml.XmlEwExpander.placeholders(sqlText)
        .filter { it.variable == variable }
        .map { it.kind }
        .distinct()

internal fun SqlPreviewService.buildPreviewResult(
    wrapperType: cn.song.mybatisplus.visualizer.model.WrapperType?,
    table: cn.song.mybatisplus.visualizer.model.TableInfo,
    statement: SqlStatement,
    countSql: String? = null,
    /** 注入前语句文本（参数历史键指纹种子）；null = 面板回落用 result.sql 算键。 */
    historyFingerprintSeed: String? = null,
    dialect: cn.song.mybatisplus.visualizer.sql.Dialect = currentDialect(),
    dialectDecision: cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine.Decision? = null,
    /** T-PreviewStmtTypeScope：判型依据（消费调用）与全部候选；面板 meta 行/悬停展示。 */
    decidingConsumption: cn.song.mybatisplus.visualizer.model.WrapperConsumption? = null,
    otherConsumptions: List<cn.song.mybatisplus.visualizer.model.WrapperConsumption> = emptyList(),
    /**
     * T-MapperAnnotationWrapperTemplate（D323）：命中 Mapper 注解模版时非 null——产物改用注解 SQL 当骨架、
     * wrapper 只出片段；null 时逐字节等于接线前的产物。
     */
    annotationTemplate: cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate? = null,
    /** 命中注解模版时骨架里 `#{}` / `${}` 的方法参数 mock 名（`@Param` 值 / 实际名 / `param1..N`）。 */
    annotationParamNames: List<String> = emptyList(),
    /**
     * T-RawWrapperEntity P1：实体来自**消费方法形参**的来历（回推成功时非 null）——
     * 面板 meta 行据此明示「表名是谁给的」，不让用户以为是自己写的泛型。
     */
    entityOrigin: cn.song.mybatisplus.visualizer.model.WrapperEntityOrigin? = null,
): PreviewResult {
    val compact = !formatSql()
    val generated = SqlGenerator.generateWithParams(statement, compact = compact, dialect = dialect)
    // 动态条件视图（扁平化，含嵌套组内）；无动态条件时 previewModel 为 null → 面板走旧文本渲染路径
    val views = collectConditionViews(statement)
    // T-MapperAnnotationWrapperTemplate：命中注解模版时产物换骨架（列清单/WHERE 都来自注解 + wrapper 片段），
    // 未命中保持原有产物逐字不变。片段走 SqlGenerator 直出，不经 preview（递归面）。
    val templated = annotationTemplate?.let {
        renderAnnotationTemplateSql(it, statement, dialect, compact, annotationParamNames)
    }
    return PreviewResult(
        sql = templated?.sql ?: generated.sql,
        compactSql = if (templated != null) {
            renderAnnotationTemplateSql(annotationTemplate, statement, dialect, true, annotationParamNames)?.sql
                ?: templated.sql
        } else SqlGenerator.generate(statement, compact = true, dialect = dialect),
        unresolvedParams = templated?.unresolvedParams ?: generated.unresolvedParams,
        paramTable = ParameterReplacer.buildParamTable(templated?.unresolvedParams ?: generated.unresolvedParams),
        wrapperType = wrapperType,
        tableName = table.tableName,
        warning = buildWarning(statement),
        columns = table.allColumnNames,
        // M16：列注释与表注释（补全 tailText / 关键词检索；来自 EntityResolver 的四级优先级提取）
        columnComments = table.columns.mapNotNull { col ->
            col.comment?.takeIf { it.isNotBlank() }?.let { col.columnName to it }
        }.toMap(),
        tableComment = table.comment,
        // T-MapperAnnotationWrapperTemplate：模版随模型进面板——勾选/输入变化时面板据此重算骨架
        // （见 SqlPreviewPanelSqlView 的 `model != null` 分支）。null 时构造与接线前逐值相同。
        previewModel = if (views.isEmpty()) {
            // 无动态条件时既有面板走旧文本路径，模型为 null；命中模版则仍需模型（重渲染分支靠它取 statement）
            annotationTemplate?.let { SqlPreviewModel(statement, dialect, formatSql(), views, it) }
        } else {
            SqlPreviewModel(statement, dialect, formatSql(), views, annotationTemplate)
        },
        renderedDialect = dialect,
        dialectDecision = dialectDecision,
        // F-1 修复：JOIN 图判据独立于 previewModel（无条件联表链 previewModel 为 null，但仍含 JOIN 可画图）
        diagramStatement = (statement as? SelectStatement)?.takeIf { it.joins.isNotEmpty() },
        paramHints = generated.paramHints,
        // T-MpjFill：fill 附加查询子句（MPJ 1.5.1+）——透传至面板追加渲染
        fillClauses = (statement as? SelectStatement)?.fillClauses,
        // R12 T-PaginationSim：分页 COUNT 包裹（面板在主 SQL 后并列渲染第二条语句）
        countSql = countSql,
        // 缺陷②修复：参数历史键指纹用「注入前」文本（开关切换不再改键，回填不丢）
        historyFingerprintSeed = historyFingerprintSeed,
        // T-PreviewStmtTypeScope：判型依据（面板 meta 行 + 悬停）
        decidingConsumption = decidingConsumption,
        otherConsumptions = otherConsumptions,
        // T-RawWrapperEntity P1：实体回推来历（面板 meta 行；声明/构造写好泛型的链路恒 null）
        entityOrigin = entityOrigin,
        // F-2：SQL 性能分析（仅 SELECT）——T-PreviewPerfAdviceWiring 起与注解/XML/pages 链共用
        // [withPerfAdvice] 单点判定（此处不再自带一份「SELECT + ifEmpty」逻辑）
    ).withPerfAdvice(project, statement = statement)
}

/**
 * R12 T-PaginationSim：分页 COUNT 包裹预览文本（D2=A 基础包裹形态）。
 *
 * MP PaginationInnerInterceptor 运行时先对**原语句（不含 LIMIT）**执行 COUNT、再给分页语句
 * 追加 LIMIT（willDoQuery → autoCountSql → handlerLimit 顺序，3.5.17 反编译实证）——故包裹体
 * 取 `copy(limit = null)` 的语句重生成（模型级去 LIMIT，避免文本截断）。
 *
 * 产出条件（全部满足）：
 *  - 设置开关 [PluginSettings.State.paginationSimEnabled]（默认开）；
 *  - 子开关 [PluginSettings.State.paginationCountEnabled]（T-CountSimToggle，默认开；
 *    关=只追加 LIMIT 不产 COUNT，父开关优先）；
 *  - 语句为 SELECT 且已应用分页 LIMIT（`mapper.selectList(page, w)` 等分页消费产物）；
 *  - 非 count/exists 消费（其本身即计数语义，不再包裹——对齐 T-M29-02/03 分页消费排除口径）；
 *  - Page.searchCount != false（D3=A；MP 运行时 searchCount=false 不执行 COUNT，反编译实证）。
 */

internal fun SqlPreviewService.injectLogicDeleteCondition(
    table: TableInfo,
    statement: SqlStatement,
    state: LogicDeleteState,
): SqlStatement {
    // T-M31.18：逻辑删除值可配置（默认 0，用户可调整——对齐 MP logic-delete-value）
    // T-SettingsTruth P4：项目级 logicDeleteValue 覆盖（空回退全局，再兜底 "0"）
    val logicDeleteValue = effectiveLogicDeleteValue().ifBlank { "0" }
    return when (statement) {
        is SelectStatement -> {
            var conditions = statement.conditions
            if (state.mainActive) {
                table.logicDeleteColumn?.let { column ->
                    conditions = conditions + Condition.Simple(
                        ColumnRef(tableAlias = statement.tableAlias, columnName = column), "=", SqlValue.Literal(logicDeleteValue),
                    )
                }
            }
            // 副表注入：ON 追加 / WHERE 末尾（子查询形态 tableName 以 '(' 开头无 logicDeleteColumn，天然跳过）
            val subWhere = mutableListOf<Condition>()
            val joins = statement.joins.map { join ->
                val column = join.logicDeleteColumn ?: return@map join
                if (!state.subActive) return@map join
                val cond = Condition.Simple(
                    ColumnRef(tableAlias = join.alias, columnName = column), "=", SqlValue.Literal(logicDeleteValue),
                )
                if (state.subToWhere) {
                    subWhere += cond
                    join
                } else {
                    join.copy(onConditions = join.onConditions + cond)
                }
            }
            if (subWhere.isNotEmpty()) conditions = conditions + subWhere
            statement.copy(conditions = conditions, joins = joins)
        }
        is DeleteStatement -> {
            val column = table.logicDeleteColumn ?: return statement
            if (!state.mainActive) return statement
            statement.copy(
                conditions = statement.conditions + Condition.Simple(
                    ColumnRef(tableAlias = statement.tableAlias, columnName = column), "=", SqlValue.Literal(logicDeleteValue),
                ),
            )
        }
        else -> statement
    }
}

/**
 * T-M22-02：乐观锁条件注入（@Version 实体 + MP OptimisticLockerInnerInterceptor 语义）——
 * UPDATE 语句自动追加 `SET version = version + 1` 与 WHERE 末尾 `AND version = ?`；
 * 语句已显式涉及 version 列（SET 赋值或 WHERE 条件）时不重复注入。
 * **不依赖配置开关**（对齐 MP 拦截器默认行为，无 @Version 字段的实体零影响）；
 * 仅 [UpdateStatement] 注入——SelectStatement/DeleteStatement 不注入。
 *
 * 边界（文档化，不实现）：
 *  - `@InterceptorIgnore`（方法级注解，静态代码不可映射调用方意图）不做抑制处理；
 *  - `@KeySequence`（序列取主键）不在主键解析范围内——主键恒以列名占位。
 */

internal fun SqlPreviewService.injectTenantLineCondition(
    table: TableInfo,
    statement: SqlStatement,
    hasInterceptorIgnore: Boolean,
): SqlStatement {
    val settings = PluginSettings.getInstance().state
    if (!settings.injectTenantLine) {
        LOG.info("injectTenantLine: SKIP switch=off, stmt=${statement::class.simpleName}, table=${table.tableName}")
        return statement
    }
    if (hasInterceptorIgnore) {
        LOG.info("injectTenantLine: SKIP @InterceptorIgnore(tenantLine=true), stmt=${statement::class.simpleName}")
        return statement
    }
    val tenantColumn = settings.tenantColumnName.ifBlank { DEFAULT_TENANT_COLUMN }
    return when (statement) {
        is SelectStatement -> {
            if (conditionReferencesColumn(statement.conditions, tenantColumn)) {
                LOG.info("injectTenantLine: SKIP column already in WHERE, col=$tenantColumn, stmt=SELECT")
                return statement
            }
            LOG.info("injectTenantLine: INJECT col=$tenantColumn, stmt=SELECT, table=${table.tableName}")
            statement.copy(
                conditions = statement.conditions + Condition.Simple(
                    ColumnRef(tableAlias = statement.tableAlias, columnName = tenantColumn),
                    "=", SqlValue.Placeholder("$tenantColumn (= ?)"),
                ),
            )
        }
        is UpdateStatement -> {
            if (statement.sets.any { it.column?.columnName == tenantColumn }) {
                LOG.info("injectTenantLine: SKIP column in SET, col=$tenantColumn, stmt=UPDATE")
                return statement
            }
            if (conditionReferencesColumn(statement.conditions, tenantColumn)) {
                LOG.info("injectTenantLine: SKIP column already in WHERE, col=$tenantColumn, stmt=UPDATE")
                return statement
            }
            LOG.info("injectTenantLine: INJECT col=$tenantColumn, stmt=UPDATE, table=${table.tableName}")
            statement.copy(
                conditions = statement.conditions + Condition.Simple(
                    ColumnRef(tableAlias = statement.tableAlias, columnName = tenantColumn),
                    "=", SqlValue.Placeholder("$tenantColumn (= ?)"),
                ),
            )
        }
        is DeleteStatement -> {
            if (conditionReferencesColumn(statement.conditions, tenantColumn)) {
                LOG.info("injectTenantLine: SKIP column already in WHERE, col=$tenantColumn, stmt=DELETE")
                return statement
            }
            LOG.info("injectTenantLine: INJECT col=$tenantColumn, stmt=DELETE, table=${table.tableName}")
            statement.copy(
                conditions = statement.conditions + Condition.Simple(
                    ColumnRef(tableAlias = statement.tableAlias, columnName = tenantColumn),
                    "=", SqlValue.Placeholder("$tenantColumn (= ?)"),
                ),
            )
        }
    }
}

/**
 * F-6 Phase B：动态表名替换——按用户配置的 [TableNameRule] 列表逐条匹配替换表名。
 *
 * 规则按列表顺序应用（首个匹配即停）；正则编译失败时跳过该规则并日志警告（不中断预览）。
 * 替换模板支持 `$1`/`$2` 引用捕获组、`$tableName` 引用完整原始表名。
 *
 * @param table     当前语句关联的实体表（用于 DynamicTableNameProcessor 的上下文）
 * @param statement 当前语句模型
 * @return 表名替换后的新语句（无规则命中时返回原实例）
 */

internal fun SqlPreviewService.resolveHqlTable(
    entityClass: PsiClass?,
    entityClassName: String?,
    hql: String,
    context: PsiElement? = null,
): TableInfo? {
    // 查询中的根实体才是权威；TypedQuery 的结果类型、NamedQuery 宿主、查询名前缀都可能不是根实体。
    val className = extractEntityNameFromHql(hql) ?: entityClassName ?: return null
    val resolver = JpaEntityResolver()
    val resolution = cn.song.mybatisplus.visualizer.psi.jpa.EntityAliasSweep.resolve(project, className, context)
    // 歧义是终态：不借显式类、XML 映射或别名 fallback 再偷偷挑一个。
    if (resolution.ambiguous) {
        // T-EmbeddedIdentify W1：实体解析诊断日志——外部报障「@Embedded 不识别」排障锚点之一
        LOG.info(
            "[T-EmbeddedIdentify] resolveHqlTable entity=$className → 歧义终态 " +
                "candidates=[${resolution.candidates.joinToString { it.qualifiedName ?: it.name ?: "?" }}]",
        )
        return null
    }
    // 显式传入的类（TypedQuery 结果类型 / @NamedQuery 宿主）**不是旁路**——scope 内解析出根实体时以它为准；
    // 解析不出时，只有显式类本身在查询宿主可见范围内才可用。否则它属于别的模块/持久化单元，拿它当根实体会
    // 渲染出另一张表（T-EntityNameScope：同名实体跨模块误选即此形态）。
    val explicit = entityClass?.takeIf { classMatchesQueryEntity(it, className) }
    val target = resolution.psiClass
        ?: explicit?.takeIf { isVisibleInQueryScope(it, context) }
    // 类解析不到不是终态：HBM 纯 XML 映射工程里根本没有 Java 类（既有路径必须保持可达）。
    if (target == null) {
        LOG.info("[T-EmbeddedIdentify] resolveHqlTable entity=$className → 未解析（走 HBM 回退判定） hasContext=${context != null}")
        val hbmOnly = HbmXmlEntityResolver.resolve(className, project, context)
        return hbmOnly?.let { convertHbmMappingToTableInfo(it) }
    }
    val resolved = resolver.resolve(target, context)
    LOG.info(
        "[T-EmbeddedIdentify] resolveHqlTable entity=$className → class=${target.qualifiedName} " +
            "url=${target.containingFile?.virtualFile?.url} columns=${resolved.columns.size} " +
            "embedded=${resolved.columns.count { it.embedded }}",
    )
    if (resolved.columns.isNotEmpty()) return resolved
    val hbmMapping = HbmXmlEntityResolver.resolve(className, project, context)
    return hbmMapping?.let { convertHbmMappingToTableInfo(it) } ?: resolved
}

/** 显式类是否就是查询里那个实体（根实体名匹配；FQN 与 `@Entity(name)` 两种写法都认）。 */
private fun classMatchesQueryEntity(clazz: PsiClass, rootName: String): Boolean {
    val entityName = cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader.entityNameOf(clazz)
        ?.takeIf(String::isNotBlank) ?: clazz.name
    return rootName == clazz.qualifiedName || rootName == entityName
}

/** 显式类是否落在查询宿主的可见范围内（模块 + 依赖 + 库）。 */
private fun isVisibleInQueryScope(clazz: PsiClass, context: PsiElement?): Boolean = runCatching {
    val scope = cn.song.mybatisplus.visualizer.psi.EntityClassResolver.searchScope(clazz.project, context)
    clazz.containingFile?.virtualFile?.let(scope::contains) == true
}.getOrDefault(false)

/**
 * T-HqlInhCols：按 @Entity(name=...) 实体别名查找实体类。
 *
 * HQL `FROM Alias` 的 Alias 可为实体名（JPA 语义）而非类名——
 * 类名快路径（findClass/findClassByShortName）未命中时按注解值反查。
 * 扫描结果（实体名 → 全限定名）缓存于 Project userData，以
 * PsiModificationTracker.modificationCount 失效（照抄 EntityClassFinder 的
 * @TableName 反查同款缓存惯例；未命中也入缓存防重复全量扫描）。
 *
 * T-GutterDupFreeze（S3，20261008 冻结事故）：慢路径原为**无上限全项目扫描**，且不判索引就绪；
 * 误判输入（链源码里抓到的表名 `t_order`）在索引构建期实测 70 秒、读锁全程不放。现两道护栏：
 *  1. 索引构建期（dumb）直接按未命中降级，**不写负缓存**（索引就绪后重试仍可命中）；
 *  2. 扫描改有界（上限 + 取消检查），收口 [cn.song.mybatisplus.visualizer.psi.jpa.EntityAliasSweep]。
 */
