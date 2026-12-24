package cn.song.mybatisplus.visualizer.ui
import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.context.ActualSqlPsiResolver
import cn.song.mybatisplus.visualizer.context.ModuleIdentityResolution
import cn.song.mybatisplus.visualizer.context.ModuleIdentityResolver
import cn.song.mybatisplus.visualizer.context.PreviewSourceContext
import cn.song.mybatisplus.visualizer.context.PreviewSourceOrigin
import cn.song.mybatisplus.visualizer.context.SqlPsiResolution
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.psi.XmlCrossNsFragmentResolver
import cn.song.mybatisplus.visualizer.sql.DialectRegistry
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.sql.ParameterReplacer
import cn.song.mybatisplus.visualizer.sql.interceptor.PaginationSimulator
import cn.song.mybatisplus.visualizer.sql.resolvedLimitShape
import cn.song.mybatisplus.visualizer.sql.withResolvedLimitShape
import cn.song.mybatisplus.visualizer.ui.highlight.SqlCompletionContext
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.computeReadAction
import cn.song.mybatisplus.visualizer.xml.MockObject
import cn.song.mybatisplus.visualizer.xml.XmlEwExpander
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser
import cn.song.mybatisplus.visualizer.xml.XmlParseException
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel
import cn.song.mybatisplus.visualizer.xml.XmlPreviewProfile
import cn.song.mybatisplus.visualizer.xml.XmlScriptException
import cn.song.mybatisplus.visualizer.xml.XmlSelectKey
import cn.song.mybatisplus.visualizer.xml.XmlStatement
import cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor
import cn.song.mybatisplus.visualizer.xml.XmlStatementKind
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag

/**
 * XML 预览服务（T-M24-04）：mapper 文件文本 → 语句 → 预览模型 → [PreviewResult]。
 *
 * 纯函数（fileText 输入，无 PSI 依赖），gutter / Action 负责取文件文本与定位语句 id；
 * 弹窗与面板完全复用 [SqlPreviewService.showResult] 链路。
 *
 * - [statementId] 为 null 或未命中 → 取文件首个语句；同 id 多方言变体由 [XmlStatementAnchor]
 *   精确锚定（「选中哪个 tag 就渲染哪个 tag」，见 [selectStatement]）；
 * - 解析失败（非 mapper / 非良构 / 未知标签）→ 返回带 warning 的空结果（面板红色提示，不抛异常）；
 * - 渲染期错误（foreach collection 为 null、未解析变量等）合并进 warning；
 * - 参数对照表复用 [ParameterReplacer.buildParamTable]（`#{}` 属性名清单，顺序对应 `?`）；
 * - T-M25.2：传入 [project] 时解析 `@class@field` 静态常量引用（用户项目常量类字段初始值，
 *   经 PSI 常量求值器取值）注入渲染——MyBatis mapper 常见 OGNL 常量写法。
 * - T-IC-02：传入 [project] 时另经 [XmlCrossNsFragmentResolver] 解析跨命名空间 include
 *   （`refid="otherNamespace.sqlId"`）并注入展开；无 [project]（纯文本链）传空表，
 *   行为与改动前逐字节一致。
 */
object XmlPreviewService {

    /** T-MbgPreviewParityAndOpenPerf P5：装配分段耗时埋点（超阈值才打一条，正常路径不刷屏）。 */
    private val LOG = Logger.getInstance(XmlPreviewService::class.java)

    /** 分段耗时日志阈值（毫秒）：低于此值不打，避免每次预览都写日志。 */
    private const val PERF_LOG_THRESHOLD_MS = 200L

    /**
     * O-145 W1：只在选定的 mapper 语句域解析实际 SQL 注入；文件内其他语句不能充当 owner。
     * 光标不在该语句内时不传精确偏移，由解析器完整扫描 owner 并对多注入返回歧义。
     * 仅在本次预览中携带 PSI，不写入模型、面板或历史。
     */
    @Suppress("DEPRECATION")
    fun resolveSourceContext(file: XmlFile, tag: XmlTag, caretOffset: Int? = null): PreviewSourceContext {
        val project = file.project
        return computeReadAction<PreviewSourceContext, RuntimeException> {
            val validOwner = tag.isValid && tag.containingFile == file &&
                tag.parentTag?.name == "mapper" && tag.name in setOf("select", "insert", "update", "delete")
            val offset = caretOffset?.takeIf { validOwner && it in tag.textRange.startOffset until tag.textRange.endOffset }
            val resolution = if (validOwner) ActualSqlPsiResolver.resolve(file, tag, offset) else SqlPsiResolution.None
            val module = file.virtualFile?.let { ModuleIdentityResolver.resolve(project, it) }
                ?: ModuleIdentityResolution.None
            PreviewSourceContext(
                project = project,
                origin = PreviewSourceOrigin.XML,
                hostPsiFile = file,
                sqlPsiResolution = resolution,
                moduleResolution = module,
            )
        }
    }

    fun preview(
        fileText: String,
        statementId: String?,
        project: Project? = null,
        entityContext: SqlCompletionContext? = null,
        sourceContext: PreviewSourceContext? = null,
        /**
         * T-PreviewDatabaseIdAnchored（A5 任务 B）：用户**选中的**语句锚点（id + databaseId）。
         *
         * 传入时优先按锚点精确命中（`id` 与 `databaseId` 一并比对，`databaseId == null` 即默认版），
         * 命中不到再退回既有「按 [statementId] 取首条」——旧调用方不传，行为逐字节不变。
         * 缺此参数时同 `id` 的多方言变体永远渲染文档序第一条（默认版），是 A5 定性缺陷的根因。
         */
        statementAnchor: XmlStatementAnchor? = null,
    ): PreviewResult {
        // R12 T-PaginationSim：解析产物三元组（namespace/语句 id/语句类型）透出 try 块——分页模拟后处理用
        var parsedRef: Triple<String?, String, XmlStatementKind>? = null
        // T-PreviewOpenPerfM2 M9：本轮是否因 dumb mode 跳过了 M2（决定要不要挂「索引就绪后重算」）
        var m2Skipped = false
        // T-StartupReadLockFreeze §14.8：本轮 M2 是否转后台（决定要不要挂「解析落地后重算」）
        var m2AwaitKey: String? = null
        val (model, staticWarnings) = try {
            // T-IC-02：跨命名空间 include 片段表（无 project → 空表，纯文本链行为不变）
            // T-MbgPreviewParityAndOpenPerf P5：分段计时（把「打开慢」归因到具体一段）
            val perfStart = System.currentTimeMillis()
            // T-PreviewParseOnce（T4）：整份 DOM **只建一次**，跨命名空间扫描与语句建模共用它。
            // 此前这里是 `resolve(fileText, …)` + `parse(fileText, …)`，同一份文本被整份解析两遍。
            // **顺序硬约束**：scan 必须在 parse 之前——`XmlIncludeExpander.expand` 就地改写 DOM
            // （include 元素被展开内容替换），先建模后扫描会扫不到 refid、片段表静默变空。
            val parser = XmlMapperParser()
            val document = parser.parseDocument(fileText)
            // 零 include 的文件（真实语料里是多数）连这趟全树走查也不做：判据与 `scanIncludes` 的
            // 文本预筛同源（[XmlMapperParser.containsIncludeTag]，必要条件筛，允许假阳性）。
            val scan = if (XmlMapperParser.containsIncludeTag(fileText)) parser.scanIncludes(document) else null
            val crossNamespace = XmlCrossNsFragmentResolver.resolve(scan, project)
            val parsed = parser.parse(document, crossNamespace)
            val statement = selectStatement(parsed.statements, statementId, statementAnchor)
                ?: return emptyResult("未找到可预览的 SQL 语句（mapper 中无 select/insert/update/delete）。")
            // A5 后续（真机 §6.11 #11-A5）：meta 行回显「选中的是哪个 databaseId 变体」——
            // 口径与锚点选择严格同源（[anchoredVariantDatabaseId]），旧回退路径不标。
            val variantDatabaseId = anchoredVariantDatabaseId(statement, statementAnchor)
            parsedRef = Triple(parsed.namespace, statement.id, statement.kind)
            val warnings = mutableListOf<String>()
            // T-BindStaticRefCrossNs：静态常量扫描域必须与渲染域一致。跨命名空间 include 的片段在
            // 解析期被展开进语句树（T-IC-02），但片段文本在**另一个文件**里——只扫当前文件会把
            // 片段内 `<bind value="@类@字段"/>` 漏出注入表（表现：同语句里本地 bind 正常、
            // 片段内 bind 求值为空）。无跨命名空间引用时 fragments 为空表，本次扫描与改动前一致。
            val staticValues = resolveStaticFields(
                buildList {
                    add(fileText)
                    addAll(crossNamespace.fragments.values)
                },
                project,
                warnings,
            )
            // T-M26-B（P-立项-03）：MP 占位展开（${ew.customSqlSegment} 等）——Java 关联 wrapper 实参 → 片段注入
            // O-77 T-EwStatementScope：占位按语句域扫描（statement.rawText），他语句占位不再记账到本语句
            val ewBindings = resolveEwPlaceholders(fileText, statement.rawText, parsed.namespace, statement.id, project, warnings)
            // T-M29.5 / T-PT-01：mapper 方法参数类型 → 类型类别映射（引号由类别派生；
            // Map/解析失败不含键 → 面板兜底引号、无占位提示）
            val paramTypes = XmlParamTypeResolver.resolveTypes(project, parsed.namespace, statement.id)
            // T-MbgExamplePreview R5：MBG Example 参数类型 → 默认勾选档（distinct / orderByClause 不展开、
            // 集合按 1 项）；解析不到一律 null，行为与升级前一致
            val perfCtxParsed = System.currentTimeMillis()
            val profile = resolveExampleProfile(project, statement.parameterType, parsed.namespace)
            val perfProfile = System.currentTimeMillis()
            // T-MbgExamplePreview M2：Example 形态下再从调用点反推 Criterion（andXxx 方法体的
            // addCriterion 常量）——拿到真值后 ${criterion.condition} 不再落占位
            // T-PreviewOpenPerfM2 M8：dumb mode（索引未就绪 / 正在重建）时**跳过 M2 检索**。
            // `ReferencesSearch` 依赖索引，在索引构建期会同步等待——真机 2026-11-12 11:21 冷启动首次
            // 打开 request→dialog 4499ms，而同一时刻 xml 装配只有 417ms；热态同一语句仅 170ms。
            // 跳过后退回占位骨架（`{{criterion.condition}}`），热态打开或下次打开由缓存补齐。
            val m2Allowed = project != null && !DumbService.getInstance(project).isDumb
            m2Skipped = profile != null && !m2Allowed
            if (m2Skipped) LOG.info("[open-perf] m2 skipped: dumb mode (索引未就绪)")
            // T-StartupReadLockFreeze §14.8：首开**只读缓存**，未命中就转后台并挂「落地后重算」。
            // 依据（2026-11-13 沙盒日志）：`ReferencesSearch` 的开销藏在引擎内部——refsSeen 仅 13 条
            // 却耗 2.4s，逐条自查的截止判定只在两次 next() 之间生效，同步等必然慢（用户侧 30s 档）。
            val cachedM2 = if (profile == null || !m2Allowed) {
                null
            } else {
                MbgExampleCallResolver.resolveCachedOnly(project, parsed.namespace, statement.id)
            }
            if (profile != null && m2Allowed && cachedM2 == null) {
                m2AwaitKey = MbgExampleCallResolver.warmForPreview(project, parsed.namespace, statement.id)
            }
            val collectionElements = cachedM2.orEmpty()
            if (cachedM2 == null && profile != null) {
                LOG.info("[open-perf] m2 deferred（首开出骨架，后台补齐后自动刷新）")
            }
            val perfM2 = System.currentTimeMillis()
            val built = XmlPreviewModel.from(
                statement, parsed.errors,
                staticFieldValues = staticValues, extraBindings = ewBindings, paramTypes = paramTypes,
                profile = profile,
                collectionElements = collectionElements,
                variantDatabaseId = variantDatabaseId,
            )
            logPreviewPerf(perfStart, perfCtxParsed, perfProfile, perfM2, always = profile != null)
            built to warnings
        } catch (e: XmlParseException) {
            return emptyResult(e.message ?: "XML 解析失败。")
        } catch (e: XmlScriptException) {
            return emptyResult(e.message ?: "SQL 脚本解析失败。")
        }
        val result = toResult(model, staticWarnings, entityContext, includeRenderErrors = false).let { preview ->
            if (project == null) preview else {
                val decision = sourceContext?.takeIf { it.project == project }
                    ?.let { DialectRegistry.decision(it) } ?: DialectRegistry.decision(project)
                preview.copy(
                    renderedDialect = DialectRegistry.byName(decision.dialectName),
                    dialectDecision = decision,
                )
            }
        }
        val ref = parsedRef ?: return result

        val finalResult = applyPagination(
            result,
            project = project,
            namespace = ref.first,
            statementId = ref.second,
            kind = ref.third,
            // T-PreviewPerfAdviceWiring（UI-1202-01）：XML 链此前不填 perfWarnings，面板「性能建议」整行
            // 静默缺失。收口到公共扩展——方言取本链已写入的 renderedDialect（与面板同源），只有 SELECT 分析。
        ).withPerfAdvice(project, anchor = sourceContext?.hostPsiFile)
        // T-StartupReadLockFreeze §14.8：M2 已转后台 —— 带上等待 key，面板在解析落地后重算刷新。
        // 重算闭包与新结果都走同一入口；重算时缓存已热，`resolveCachedOnly` 直接命中，不会再转后台
        //（因此不会自激循环；万一仍未命中，新结果会再带一次 key，属于「再等一轮」而非空转）。
        m2AwaitKey?.let { key ->
            return finalResult.copy(
                m2AwaitKey = key,
                // A5 任务 B：重算必须带上同一个锚点，否则「索引落地后刷新」会把用户选中的方言变体
                // 悄悄换回文档序第一条（默认版）——重算口径与首算一致。
                retryWhenIndexReady = {
                    preview(fileText, statementId, project, entityContext, sourceContext, statementAnchor)
                },
            )
        }
        // T-PreviewOpenPerfM2 M9：索引未就绪时跳过过 M2 —— 挂「就绪后重算一次」的闭包，
        // 面板收到后由 `DumbService.runWhenSmart` 在 smart mode 重算并刷新
        //（冷态秒出骨架 + 索引就绪后自动补齐真实 Criterion，无需用户手动刷新）。
        return if (m2Skipped) {
            finalResult.copy(
                // A5 任务 B：同为重算口径——锚点随闭包一起带下去（见上一条注释）。
                retryWhenIndexReady = {
                    preview(fileText, statementId, project, entityContext, sourceContext, statementAnchor)
                },
            )
        } else {
            finalResult
        }
    }

    /**
     * T-PreviewDatabaseIdAnchored（A5 任务 B）：从解析结果里取出要渲染的语句。
     *
     * 取值顺序（新增锚点只**插队**，不改变旧语义）：
     *  1. [anchor] 精确命中：`id` 与 `databaseId` 同时相等（`databaseId == null` 即默认版）——
     *     「选中哪个 tag 就渲染哪个 tag」；同 id 同 databaseId 的非法配置按文档序首条；
     *  2. 退回既有规则：按 [statementId] 取首条；
     *  3. 再退回文件首条语句（[statementId] 为 null / 未命中的历史行为）；
     *  4. 一条语句都没有 → null（调用方给「mapper 中无语句」提示）。
     *
     * 锚点命中失败（例如文件被外部改成只有变体）走 2/3，绝不返回空结果——旧调用方的容错不变。
     */
    internal fun selectStatement(
        statements: List<XmlStatement>,
        statementId: String?,
        anchor: XmlStatementAnchor? = null,
    ): XmlStatement? {
        val exact = anchor?.let { wanted ->
            statements.firstOrNull { it.id == wanted.id && it.databaseId == wanted.databaseId }
        }
        return exact
            ?: statements.firstOrNull { it.id == statementId }
            ?: statements.firstOrNull()
    }

    /**
     * A5 后续（真机 §6.11 #11-A5 体验缺口）：meta 行要回显的 `databaseId` 变体名。
     *
     * 判据与 [selectStatement] 的**锚点精确命中**分支同源：只有「锚点给的 id 与 databaseId 都
     * 恰好命中这条语句」且该语句带 `databaseId` 时才返回它（`mysql` → 面板拼 `[mysql]`）。
     *
     * 刻意不直接取 `statement.databaseId`：走「按 id 取首条」旧回退时（无锚点 / 锚点未命中，
     * 例如文件只写了变体、调用方只传 id），用户**并没有做过选择**，此时标出变体会被读成
     * 「选择器里挑过 mysql」——按 A5 验收口径属于不能有的第二处误导。默认语句
     * （`databaseId == null`）恒 null，meta 逐字节等于改动前。
     */
    internal fun anchoredVariantDatabaseId(
        statement: XmlStatement,
        anchor: XmlStatementAnchor?,
    ): String? {
        if (anchor == null) return null
        if (statement.id != anchor.id || statement.databaseId != anchor.databaseId) return null
        return statement.databaseId?.takeIf { it.isNotBlank() }
    }

    /**
     * R12 T-PaginationSim：XML 语句路径的分页拦截器模拟后处理（mapper 接口方法带 Page/IPage 形参时）。
     * 定位形参后委托 [applyPaginationShared]。
     */
    private fun applyPagination(
        result: PreviewResult,
        project: Project?,
        namespace: String?,
        statementId: String,
        kind: XmlStatementKind,
    ): PreviewResult = runCatching {
        if (!paginationSimEnabled()) return@runCatching result
        val paramName = MapperPageParamLocator.fromStatement(project, namespace, statementId)
            ?: return@runCatching result
        applyPaginationShared(result, project, paramName, kind)
    }.getOrDefault(result)

    /**
     * R12 T-PaginationSim：分页拦截器模拟后处理共享实现（XML 路径与注解路径共用，
     * [pageParamName] 非 null 且语句为 SELECT 时生效）。
     *
     *  - SELECT 语句 → 渲染文本尾部追加分页 LIMIT（方言形态，[DialectRegistry.effective]；
     *    形参运行时值静态不可得 → `LIMIT ?, ?` 占位，参数来源标注 IPage 访问器公式）；
     *  - 同产出 COUNT 包裹附第二条语句（`SELECT COUNT(*) FROM (原SQL) TOTAL`，MP 3.5.17
     *    getOriginalCountSql 逐字节形态，包裹体**不含** LIMIT——运行时 COUNT 先于 LIMIT 执行）；
     *    受 COUNT 子开关 [paginationCountEnabled] 独立控制（T-CountSimToggle，D129：关=只追加
     *    LIMIT 不产 COUNT；总开关在调用方判定，父开关优先）；
     *  - 语句已含 LIMIT（用户手写，V13c 边界）→ 不重复追加、不产 COUNT（预览保守口径，偏离
     *    MP 运行时「字面拼接」的偏离已登记）；
     *  - 非 SELECT（INSERT/UPDATE/DELETE）不分页（对齐 T-M29-03「仅 SELECT 生效」口径）。
     */
    internal fun applyPaginationShared(
        result: PreviewResult,
        project: Project?,
        pageParamName: String?,
        kind: XmlStatementKind,
    ): PreviewResult = runCatching {
        if (pageParamName == null) return@runCatching result
        if (kind != XmlStatementKind.SELECT) return@runCatching result
        if (PaginationSimulator.hasExistingLimit(result.sql)) return@runCatching result
        val limitClause = PaginationSimulator.placeholderLimitClause(pageParamName)
        val dialect = result.effectiveDialect ?: DialectRegistry.effective(project = project)
        // T-OracleLimitShape 第二步：Oracle 5.x / 已知 ≤11g 的分页不是尾段而是**整条语句包装**，
        // 故多行与压缩两份产物都走统一入口（未包装时逐字节等于旧写法 `sql + sep + renderLimit`）。
        val rownumWrapped = dialect.resolvedLimitShape(project).usesRownumWrapper
        val sqlOut = dialect.withResolvedLimitShape(project) {
            dialect.appendOrWrapLimit(result.sql.trimEnd(), limitClause)
        }
        val compactOut = dialect.withResolvedLimitShape(project) {
            dialect.appendOrWrapLimit(result.compactSql.trimEnd(), limitClause, " ")
        }
        // 尾段形态仍记录「一行尾段」（既有断言与旧载体用）；包装形态没有这一行 → null，改由
        // paginationLimitClause 承载、面板重渲染（D-5）。取尾段文本走 limitTailLine——计划册 §五-3
        // 的静态守卫要求调用点不直接碰 renderLimit（防新链自己拼尾段）。
        val limitLine = if (rownumWrapped) null else dialect.limitTailLine(limitClause)
        val countSql = if (paginationCountEnabled()) {
            PaginationSimulator.wrapCountSql(result.sql.replace(WHITESPACE_REGEX, " ").trim())
        } else {
            null
        }
        // 包装形态下 `?` 的出现序是「内层界（= offset + count）→ offset」，与尾段形态的
        // 「offset → count」相反：参数来源按 SQL 里的真实顺序给，面板行才与 `?` 位置对齐
        // （内层 `?` 实为 offset+count 的合成值，这一语义差已登记在计划册 §七，不假装逐字一致）。
        val extraSources = if (rownumWrapped) {
            PaginationSimulator.placeholderParamSources(pageParamName).reversed()
        } else {
            PaginationSimulator.placeholderParamSources(pageParamName)
        }
        result.copy(
            sql = sqlOut,
            compactSql = compactOut,
            unresolvedParams = result.unresolvedParams + extraSources,
            paramTable = ParameterReplacer.buildParamTable(result.unresolvedParams + extraSources),
            paramHints = result.paramHints + extraSources.map { ParamHint(quote = false) },
            countSql = countSql,
            paginationLimitLine = limitLine,
            paginationLimitClause = limitClause,
            paginationParamSources = extraSources,
        )
    }.getOrDefault(result)

    /** 分页模拟开关（测试环境未注册设置服务时按默认开）。 */
    internal fun paginationSimEnabled(): Boolean =
        runCatching { PluginSettings.getInstance().state.paginationSimEnabled }.getOrDefault(true)

    /** 分页 COUNT 子开关（T-CountSimToggle；测试环境未注册设置服务时按默认开，父开关优先在调用方判定）。 */
    internal fun paginationCountEnabled(): Boolean =
        runCatching { PluginSettings.getInstance().state.paginationCountEnabled }.getOrDefault(true)

    /**
     * T-M26-B：MP 占位展开——扫描 `${变量.customSqlSegment/sqlSelect/sqlSet}`，
     * 经 [XmlEwResolver] 关联 Java Mapper 方法 wrapper 实参展开为 SQL 片段，
     * 包装为 MockObject（`ew.customSqlSegment` 属性访问求值）注入 mock bindings。
     *
     * O-77 T-EwStatementScope：扫描域为当前语句原文（[statementText]，include 展开后内容，
     * 不含他语句与注释），识别域对齐解析域——同文件他语句的 ew 占位不再触发本语句的关联与警示；
     * [statementText] 为 null（注解 `<script>` 等非 mapper 解析链构造）回落文件全文，行为不变。
     */
    private fun resolveEwPlaceholders(
        fileText: String,
        statementText: String?,
        namespace: String?,
        statementId: String,
        project: Project?,
        warnings: MutableList<String>,
    ): Map<String, Any?> {
        val placeholders = XmlEwExpander.placeholders(statementText ?: fileText)
        if (placeholders.isEmpty() || project == null) return emptyMap()
        val resolved = XmlEwResolver.resolve(namespace, statementId, placeholders, project, warnings)
        return resolved.mapValues { (_, fragments) -> MockObject(fragments) }
    }

    /**
     * 静态字段引用解析（T-M25.2）：扫描文本中的 `@类全名@字段名`（OGNL 静态访问），
     * 经 PSI 定位用户项目中的常量类与字段初始值（computeConstantExpression）；
     * 无 project（纯文本测试环境）→ 空映射；类/字段缺失或非常量 → warning + 不注入。
     *
     * T-BindStaticRefCrossNs：多文本入口——调用方必须把**所有会被渲染的文本**传进来
     * （当前 mapper 文件 + 跨命名空间 include 片段），保证扫描域与渲染域一致；
     * 引用按 `类@字段` 跨文本去重，同一个常量只解析一次。
     */
    internal fun resolveStaticFields(
        texts: Collection<String>,
        project: Project?,
        warnings: MutableList<String>,
    ): Map<String, Any?> {
        if (project == null) return emptyMap()
        val refs = texts.asSequence()
            .flatMap { text -> STATIC_REF_REGEX.findAll(text).map { "${it.groupValues[1]}@${it.groupValues[2]}" } }
            .toSet()
        if (refs.isEmpty()) return emptyMap()
        return refs.mapNotNull { ref ->
            val (className, fieldName) = ref.split('@', limit = 2)
            val value = resolveStaticFieldValue(project, className, fieldName)
            if (value == null) {
                warnings += "静态常量 $ref 无法解析（类/字段不存在或非常量），预览按空值处理，可在预览中填写覆盖值"
                null
            } else {
                ref to value
            }
        }.toMap()
    }

    /** 单文本入口（注解 `<script>` 链等只有一段文本的调用方）。 */
    internal fun resolveStaticFields(
        fileText: String,
        project: Project?,
        warnings: MutableList<String>,
    ): Map<String, Any?> = resolveStaticFields(listOf(fileText), project, warnings)

    /**
     * T-MbgPreviewParityAndOpenPerf P5：装配分段耗时（总耗时低于阈值不打，正常路径零噪音）。
     *
     * 现场（2026-11-12）`prewarm done` 到首次 `showSql` 之间有 **5.67s 空档**且插件侧零日志，
     * 无法归因。这条把装配切成四段：解析+上下文 / profile（PSI 类解析）/ M2（PSI 调用点检索）/
     * 建模——下次真机复现即可读出是哪一段。
     */
    private fun logPreviewPerf(start: Long, ctxEnd: Long, profileEnd: Long, m2End: Long, always: Boolean = false) {
        val end = System.currentTimeMillis()
        val total = end - start
        // MBG Example 档恒记（`always`）：缓存命中的热态打开常在 200ms 以下，阈值会把
        // 「第二次 m2 是否接近 0」这条唯一可证伪的读数一起吞掉（T-PreviewOpenPerfM2 M1 验收缺口）。
        if (!always && total < PERF_LOG_THRESHOLD_MS) return
        LOG.info(
            "[open-perf] total=${total}ms parse+ctx=${ctxEnd - start} " +
                "profile=${profileEnd - ctxEnd} m2=${m2End - profileEnd} model=${end - m2End}",
        )
    }

    /**
     * T-MbgExamplePreview R5：`parameterType` 是否为 MBG 生成器的 Example 类。
     *
     * 判据（任一命中即可，都是 MBG 生成模板的固定结构）：类里有 `oredCriteria` 字段，
     * 或有 `createCriteria()` 方法。命中 → [XmlPreviewProfile.MBG_EXAMPLE]；无 project、
     * 空 parameterType、类解析不到 → null（不改任何默认值，行为与升级前一致）。
     *
     * `parameterType` 可能是全限定名（MBG 默认）也可能是短名；短名按 mapper 接口所在包补全
     * （namespace 是 mapper 接口全名，Example 类与之同包）。
     */
    internal fun resolveExampleProfile(
        project: Project?,
        parameterType: String?,
        namespace: String?,
    ): XmlPreviewProfile? {
        if (project == null || parameterType.isNullOrBlank()) return null
        val fqn = if ('.' in parameterType) {
            parameterType
        } else {
            val pkg = namespace?.substringBeforeLast('.', "")
            if (pkg.isNullOrEmpty()) return null else "$pkg.$parameterType"
        }
        val psiClass = runCatching {
            JavaPsiFacade.getInstance(project).findClass(fqn, GlobalSearchScope.allScope(project))
        }.getOrNull() ?: return null
        val isExample = runCatching {
            psiClass.findFieldByName("oredCriteria", true) != null ||
                psiClass.findMethodsByName("createCriteria", true).isNotEmpty()
        }.getOrDefault(false)
        return if (isExample) XmlPreviewProfile.MBG_EXAMPLE else null
    }

    /**
     * 单字段求值：findClass → findFieldByName → 字段初始值常量求值。
     *
     * T-BindStaticRefCrossNs S2：常量可能声明在父类或接口上（`@子类@CONST` 这种写法在真机上能跑，
     * 因为 MyBatis/OGNL 走反射 `Class.getField`，**含**继承的 public 字段）——故按 `checkBases = true`
     * 查，与运行时口径一致。
     */
    internal fun resolveStaticFieldValue(project: Project, className: String, fieldName: String): String? {
        val psiClass = JavaPsiFacade.getInstance(project)
            .findClass(className, GlobalSearchScope.allScope(project)) ?: return null
        val field = psiClass.findFieldByName(fieldName, true) ?: return null
        val initializer = field.initializer ?: return null
        return JavaPsiFacade.getInstance(project)
            .constantEvaluationHelper.computeConstantExpression(initializer)?.toString()
    }

    /** 预览模型 → [PreviewResult]（T-M25-02 注解预览共用）：初始渲染 + 参数对照 + 错误合并。 */
    internal fun toResult(
        model: XmlPreviewModel,
        extraWarnings: List<String> = emptyList(),
        entityContext: SqlCompletionContext? = null,
        /**
         * T-MbgExamplePreview R6：是否把基线渲染（默认 state）的错误并入 warning。
         *
         * 预览面板传 false——面板随后会按用户当前勾选重渲染，并把本轮错误放进 `xmlErrors`；
         * 两份混装会让告警描述一个与当前产物不一致的状态（用户截图里两条互相矛盾的错误即此形态）。
         * 注解预览链没有交互态，保持 true（默认），行为不变。
         */
        includeRenderErrors: Boolean = true,
    ): PreviewResult {
        val rendered = model.renderSql()
        val errors = model.errors + extraWarnings + if (includeRenderErrors) rendered.errors else emptyList()
        val sql = rendered.sql
        // D330（拍板 2）：合法位 `<selectKey>` 被摘除后必须留痕，否则用户以为插件把这段 SQL 吞了。
        // 走 UI-001 既有分档（同 iBatis 链 `failureWarnings` / `noteWarnings` 口径）：
        // 有失败档（含 DTD 非法位诊断）时只显示失败档且 ⚠；纯「引擎行为说明」时才走 ℹ。
        val warningsForLine = if (errors.isEmpty()) selectKeyNotes(model.selectKeys) else errors
        return PreviewResult(
            sql = sql,
            compactSql = sql.replace(WHITESPACE_REGEX, " ").trim(),
            unresolvedParams = rendered.mappings.map { it.property },
            paramTable = ParameterReplacer.buildParamTable(rendered.mappings.map { it.property }),
            wrapperType = null,
            // T-M27.3：XML 预览注入实体上下文（namespace → Mapper 接口 → 主实体）——
            // 预览弹窗 SQL 编辑器补全的表名/列名/注释来源（此前恒 null，仅关键字可补）
            tableName = entityContext?.tableName,
            columns = entityContext?.columns.orEmpty(),
            columnComments = entityContext?.columnComments.orEmpty(),
            tableComment = entityContext?.tableComment,
            warning = warningsForLine.joinToString("；").ifEmpty { null },
            xmlModel = model,
            // T-InjectionGate T-IG-01：`${}` raw 拼接事实透传（解析期 token 收集，非最终文本 regex——
            // 成功替换为模拟值后文本里已无 `${}` 痕迹）
            hasDollarRawSegments = model.hasDollarRawSegments,
            // UI-001：ℹ 档判据＝「只有信息级说明、没有失败档」——D330 的摘除说明是唯一新增来源。
            informationalWarning = errors.isEmpty() && warningsForLine.isNotEmpty(),
        )
    }

    /**
     * D330（拍板 2）：被摘除的 `<selectKey>` 的信息级说明（面板横幅走 `ℹ`，见
     * `SqlPreviewPanelResultView.kt:1021` 的 `informationalWarning` 分支）。
     *
     * 文案口径（拍板 3）：回显 `order` **原文** + 一句引擎语义；`order` 缺省时写「order 未写（按 AFTER）」——
     * `executeBefore = "BEFORE".equals(order)` 是引擎的确定映射（`XMLStatementBuilder:153`），
     * **不做** iBatis 2 那种「按位置推断 pre/post」。
     */
    internal fun selectKeyNotes(selectKeys: List<XmlSelectKey>): List<String> =
        selectKeys.map { key ->
            MpSqlVisualizerBundle.message("xml.preview.selectKeySkipped.note", key.id, selectKeyOrderPhrase(key))
        }

    /** `order` 语义短语：原文回显 + 相对主语句的执行时机（缺省按 AFTER）。 */
    private fun selectKeyOrderPhrase(key: XmlSelectKey): String {
        val timing = MpSqlVisualizerBundle.message(
            if (key.runBefore) "xml.preview.selectKeyOrder.before" else "xml.preview.selectKeyOrder.after",
        )
        return if (key.order == null) {
            MpSqlVisualizerBundle.message("xml.preview.selectKeyOrder.default")
        } else {
            MpSqlVisualizerBundle.message("xml.preview.selectKeyOrder.explicit", key.order, timing)
        }
    }

    private fun emptyResult(message: String): PreviewResult = PreviewResult(
        sql = "",
        compactSql = "",
        unresolvedParams = emptyList(),
        paramTable = null,
        wrapperType = null,
        tableName = null,
        warning = message,
    )

    private val WHITESPACE_REGEX = Regex("\\s+")

    /** T-M25.2：OGNL 静态字段引用 `@类全名@字段名`（类名可含 `$` 内部类）。 */
    private val STATIC_REF_REGEX = Regex("@([A-Za-z_$][\\w.$]*)@(\\w+)")
}
