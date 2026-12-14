package cn.song.mybatisplus.visualizer.reverse

import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.EntityClassFinder
import cn.song.mybatisplus.visualizer.psi.EntityResolver
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiShortNamesCache

/**
 * SQL → Java 转换共享编排（T-M36.4）。
 *
 * 把 T-M36 系列的转换链路（parse → 实体查找 → 形态分发 → 生成）抽为公共组件，
 * 供两个入口复用（行为单一来源，防漂移）：
 *  - [cn.song.mybatisplus.visualizer.actions.ConvertSqlToJavaAction]（编辑器选中 SQL）；
 *  - [cn.song.mybatisplus.visualizer.log.SqlToJavaPanel]（工具窗口粘贴 SQL，T-M36.4）。
 *
 * 编排约定：parse / generateCode 为纯函数（EDT 安全）；findCandidates 访问 PSI 索引，
 * 必须在后台 ReadAction 内调用（2025.3+ 慢操作守卫）。
 *
 * T-BatchSql：批量 SQL → Java 转换（splitStatements 顶层分号拆分 + parseBatch 错误隔离 +
 * findCandidatesBatch 单次 ReadAction 批量查找 + generateBatchCode 拼接）。
 */
object SqlToJavaConverter {

    /** 实体候选（类 + 已解析表信息；PSI 访问完成后仅持纯数据）。 */
    data class EntityCandidate(
        val psiClass: PsiClass,
        val tableInfo: TableInfo,
    )

    /** 纯解析（可能抛 [SqlReverseException]）。 */
    fun parse(sqlText: String): SqlReverseResult = SqlReverseParser.parse(sqlText)

    /** 错误偏移量 → 行号（1 起）。 */
    fun errorLine(sqlText: String, offset: Int): Int = SqlReverseParser.lineOf(sqlText, offset)

    // ------------------------------------------------------------------
    // T-BatchSql：批量 SQL → Java 转换
    // ------------------------------------------------------------------

    /**
     * 按顶层分号拆分多语句文本（不拆分字符串/注释内的分号）。
     *
     * 空语句（纯空白）自动跳过；保留语句首尾空白 trim。
     * 拆分逻辑在调用层处理（不污染纯函数解析器 [SqlReverseParser]）。
     *
     * 边界处理：
     *  - 字符串内分号（`'a;b'`）不拆分；
     *  - 注释内分号（`-- a;` / `/* a; */`）不拆分；
     *  - 空语句（`SELECT 1;; SELECT 2`）跳过中间空段；
     *  - 末段无分号（`SELECT 1`）也作为一条。
     */
    fun splitStatements(text: String): List<String> =
        cn.song.mybatisplus.visualizer.util.SqlStatementSplitter.split(text)

    /** 单条解析结果（成功 or 失败）。 */
    data class BatchItemResult(
        val result: SqlReverseResult? = null,
        val error: SqlReverseException? = null,
        val sourceIndex: Int,
    )

    /**
     * 批量解析（纯函数，EDT 安全；错误隔离）。
     *
     * 单条解析失败不阻塞其他条——失败项 [BatchItemResult.error] 非 null，
     * 后续由 [generateBatchCode] 输出错误注释占位。
     */
    fun parseBatch(statements: List<String>): List<BatchItemResult> {
        return statements.mapIndexed { index, stmt ->
            try {
                BatchItemResult(result = SqlReverseParser.parse(stmt), sourceIndex = index)
            } catch (e: SqlReverseException) {
                BatchItemResult(error = e, sourceIndex = index)
            }
        }
    }

    /**
     * 批量实体查找（单次 ReadAction，所有语句共享）。
     *
     * @return 语句索引 → 主表候选 to 语句索引 → 副表候选（别名 → 列表）
     */
    fun findCandidatesBatch(
        project: Project,
        results: List<BatchItemResult>,
    ): Pair<Map<Int, List<EntityCandidate>>, Map<Int, Map<String, List<EntityCandidate>>>> {
        val mainCandidates = mutableMapOf<Int, List<EntityCandidate>>()
        val subCandidates = mutableMapOf<Int, Map<String, List<EntityCandidate>>>()
        results.forEachIndexed { index, item ->
            val result = item.result ?: return@forEachIndexed
            mainCandidates[index] = findCandidates(project, result.tableName)
            subCandidates[index] = findSubEntityCandidates(project, result.joins)
        }
        return mainCandidates to subCandidates
    }

    /**
     * 批量生成代码（单条失败输出错误注释占位，不中断整体）。
     *
     * 每条 SQL 独立生成一个 Wrapper 表达式/调用语句，按顺序拼接为一个代码块（双换行分隔）。
     * 失败语句输出 `// 第 N 条 SQL 转换失败：原因` 注释占位。
     *
     * @param format      设置页形态配置（对所有语句统一生效）
     * @param invocation  调用上下文（null → 纯表达式）
     */
    fun generateBatchCode(
        results: List<BatchItemResult>,
        mainCandidates: Map<Int, List<EntityCandidate>>,
        subCandidates: Map<Int, Map<String, List<EntityCandidate>>>,
        format: ReverseWrapperFormat,
        invocation: JavaCodeGenerator.InvocationTarget? = null,
        logicDeleteValue: String = DEFAULT_LOGIC_DELETE_VALUE,
    ): String {
        return results.mapIndexed { index, item ->
            val result = item.result
            if (result == null) {
                val err = item.error!!
                val message = MpSqlVisualizerBundle.message(err.key, err.detail)
                MpSqlVisualizerBundle.message("reverse.batch.error.placeholder", index + 1, message)
            } else {
                val candidates = mainCandidates[index].orEmpty()
                val subs = subCandidates[index].orEmpty()
                val subEntities = mutableMapOf<String, JavaCodeGenerator.EntityTarget>()
                for ((alias, candidateList) in subs) {
                    val first = candidateList.firstOrNull() ?: continue
                    val className = first.psiClass.name ?: continue
                    subEntities[alias] = JavaCodeGenerator.EntityTarget(
                        className = className,
                        columnToField = first.tableInfo.columns.associate { it.columnName to it.fieldName },
                        logicDeleteColumn = first.tableInfo.logicDeleteColumn,
                        logicDeleteValue = logicDeleteValue,
                    )
                }
                generateCode(result, candidates.firstOrNull(), format, invocation, subEntities, logicDeleteValue)
            }
        }.joinToString("\n\n")
    }

    /** 实体查找（须在 ReadAction 内；表名来自解析结果）。 */
    fun findCandidates(project: Project, tableName: String): List<EntityCandidate> =
        EntityClassFinder(project).find(tableName).map { clazz ->
            EntityCandidate(clazz, EntityResolver().resolve(clazz))
        }

    /** 手动选择的 PsiClass → 候选（实体选择弹窗回调用；单类解析，EDT 轻量读取）。 */
    fun candidateOf(psiClass: PsiClass): EntityCandidate =
        EntityCandidate(psiClass, EntityResolver().resolve(psiClass))

    /**
     * 调用类是否具备 MPJ 能力（须 ReadAction 内调用——PSI 索引访问）：
     * 遍历继承链（接口 + 父类递归）匹配 MPJ 1.5.6 实证接口——Service 侧
     * `MPJBaseService`/`JoinService`、Mapper 侧 `MPJBaseMapper`/`JoinMapper`。
     * 无匹配（含类找不到）→ false（生成器据此回落实体查询/报错，严禁生成不存在的 API）。
     * T-M42：特殊调用值 `this`/`baseMapper` 非类名无法反查，恒视为具备 MPJ 能力（函数开头直出）。
     */
    fun invocationHasMpj(project: Project, callerClass: String): Boolean {
        if (callerClass.isBlank()) return false
        // T-M42：特殊调用值（this=service 内、baseMapper=ServiceImpl 字段）非类名，索引反查必然落空——
        // 恒视为具备 MPJ 能力（JOIN/VO 查询放开 MPJ 方法族；单表查询本就生成普通方法不受影响）
        if (callerClass == "this" || callerClass == "baseMapper") return true
        val scope = GlobalSearchScope.projectScope(project)
        val clazz = PsiShortNamesCache.getInstance(project).getClassesByName(callerClass, scope)
            .firstOrNull() ?: return false
        return hasMpjInterface(clazz, project)
    }

    /**
     * 继承链遍历（超类 + 超接口递归）匹配 MPJ 接口；internal 供 Heavy 测试直接以 PsiClass 验证。
     * 使用 [PsiClass.superTypes]（PsiClassType[]）遍历——比 getInterfaces() 更稳：即使 jar-loaded
     * 泛型超类型因类型实参未完全解析导致 resolve() 失败，仍可通过 PsiShortNamesCache 按原始类名全项目查找匹配。
     * @param project PsiShortNamesCache 查找 scope 来源（resolve() 失败兜底用）。
     */
    internal fun hasMpjInterface(clazz: PsiClass, project: Project, seen: MutableSet<String> = mutableSetOf()): Boolean {
        val qn = clazz.qualifiedName ?: return false
        if (!seen.add(qn)) return false
        if (qn in MPJ_INTERFACES) return true
        return clazz.superTypes.any { type ->
            type.resolve()?.let { hasMpjInterface(it, project, seen) }
                ?: matchesMpjInterfaceFallback(type, project)
        }
    }

    /** resolve() 失败时的回退：先以 canonicalText 剥泛型直接匹配全限定名（源文件 FQN 场景）；
     * 未命中时按简单名经 PsiShortNamesCache 全项目查找（jar-loaded 场景 canonicalText 退化为简单名）。 */
    private fun matchesMpjInterfaceFallback(type: PsiClassType, project: Project): Boolean {
        val raw = type.canonicalText.substringBefore('<')
        // 直接匹配全限定名（源文件 extends com.github.yulichang.base.MPJBaseService 场景）
        if (raw in MPJ_INTERFACES) return true
        // 按简单名全项目查找（jar-loaded 未解析泛型场景 canonicalText 退化为简单名）
        val rawName = raw.substringAfterLast('.')
        return PsiShortNamesCache.getInstance(project)
            .getClassesByName(rawName, GlobalSearchScope.allScope(project))
            .any { it.qualifiedName in MPJ_INTERFACES || hasMpjInterface(it, project) }
    }

    /**
     * T-M44：调用类继承链方法名集合（须 ReadAction 内调用——PSI 索引访问）——
     * 生成器按调用类**真实存在**的方法选择调用（用户实证：部分 MPJ 依赖的 MPJBaseMapper
     * 无 BaseMapper 的 selectPage 等普通方法，硬编码生成编译失败）。
     * 覆盖：本类方法 + 父接口 default/abstract 方法（递归）+ 父类方法；特殊值
     * `this`/`baseMapper` 非类名无法反查 → 空集（生成器保守用普通方法）；类找不到 → 空集。
     */
    fun invocationMethods(project: Project, callerClass: String): Set<String> {
        if (callerClass.isBlank()) return emptySet()
        if (callerClass == "this" || callerClass == "baseMapper") return emptySet()
        val clazz = PsiShortNamesCache.getInstance(project)
            .getClassesByName(callerClass, GlobalSearchScope.projectScope(project))
            .firstOrNull() ?: return emptySet()
        return collectMethodNames(clazz, mutableSetOf())
    }

    /** 继承链方法名收集（接口 + 父类递归，seen 防循环继承）。 */
    private fun collectMethodNames(clazz: PsiClass, seen: MutableSet<PsiClass>): Set<String> {
        if (!seen.add(clazz)) return emptySet()
        return clazz.methods.map { it.name }.toSet() +
            clazz.interfaces.flatMap { collectMethodNames(it, seen) } +
            (clazz.superClass?.let { collectMethodNames(it, seen) } ?: emptySet())
    }

    /** MPJ 1.5.6 能力接口（javap 实证全限定名）。 */
    private val MPJ_INTERFACES = setOf(
        "com.github.yulichang.base.MPJBaseService",
        "com.github.yulichang.base.JoinService",
        "com.github.yulichang.base.MPJBaseMapper",
        "com.github.yulichang.base.JoinMapper",
    )

    /**
     * 副表实体候选（T-M37 P1，须在 ReadAction 内调用）：按 join 表名查找**全部**匹配实体
     * （复用 [findCandidates]：EntityClassFinder.find + EntityResolver.resolve），
     * 键 = SQL 表别名（无别名的 join 不归属——P1 默认别名规则；未找到 → 空列表）。
     * 面板层按 joins 顺序逐表分发：多候选弹 [SqlSelectionDialog]，单候选直取，零候选回落。
     */
    fun findSubEntityCandidates(
        project: Project,
        joins: List<ReverseJoin>,
    ): Map<String, List<EntityCandidate>> {
        val result = mutableMapOf<String, List<EntityCandidate>>()
        for (join in joins) {
            val alias = join.alias ?: continue
            result[alias] = findCandidates(project, join.tableName)
        }
        return result
    }

    /**
     * 副表实体查找（T-M37 多表 JOIN，须在 ReadAction 内调用）：按 join 表名查找并解析，
     * 键 = SQL 表别名（无别名的 join 不归属——P1 默认别名规则）；副表取首个匹配。
     * 重构为复用 [findSubEntityCandidates] 取 first（行为与签名保持向后兼容）。
     */
    fun findSubEntities(
        project: Project,
        joins: List<ReverseJoin>,
    ): Map<String, JavaCodeGenerator.EntityTarget> {
        val result = mutableMapOf<String, JavaCodeGenerator.EntityTarget>()
        for ((alias, candidates) in findSubEntityCandidates(project, joins)) {
            val first = candidates.firstOrNull() ?: continue
            result[alias] = JavaCodeGenerator.EntityTarget(
                className = first.psiClass.name ?: continue,
                columnToField = first.tableInfo.columns.associate { it.columnName to it.fieldName },
            )
        }
        return result
    }

    /**
     * 生成代码：候选非 null → 按设置形态生成 lambda 版本；null → 字符串列名形态
     * （QUERY → new QueryWrapper；WRAPPERS → Wrappers.<E>query()，T-M36.6）。
     * T-M37：多表 JOIN → 强制 MPJ 形态（主表实体可用 → MPJLambdaWrapper；否则 MPJQueryWrapper）。
     *
     * @param format      设置页形态配置（QUERY 档同样应传**已解析候选**——实体只用于类型参数与
     *                    头部「由表名匹配」注释，列名恒字符串，见 [resolveGeneratedWrapper]）
     * @param invocation  T-M36.7：调用上下文（Service/Mapper + 可选 VO），null → 纯表达式
     * @param subEntities T-M37：联表副实体（别名 → 实体），多表列归属用
     * @param logicDeleteValue T-ReverseGroupLogicDelete：逻辑删除「未删除」值（设置页
     *                    `logicDeleteValue`，默认 "0"）——生成器据此识别 MP 自动注入的
     *                    `AND <列> = <值>` 并跳过；由调用方读取配置传入，保持本组件纯函数。
     */
    fun generateCode(
        result: SqlReverseResult,
        candidate: EntityCandidate?,
        format: ReverseWrapperFormat,
        invocation: JavaCodeGenerator.InvocationTarget? = null,
        subEntities: Map<String, JavaCodeGenerator.EntityTarget> = emptyMap(),
        logicDeleteValue: String = DEFAULT_LOGIC_DELETE_VALUE,
    ): String {
        val wrapper = resolveGeneratedWrapper(result, candidate != null, format)
        val target = candidate?.let {
            JavaCodeGenerator.EntityTarget(
                className = it.psiClass.name ?: JavaCodeGenerator.entityClassName(result.tableName),
                columnToField = it.tableInfo.columns.associate { col -> col.columnName to col.fieldName },
                subEntities = subEntities,
                logicDeleteColumn = it.tableInfo.logicDeleteColumn,
                logicDeleteValue = logicDeleteValue,
            )
        }
        // T-QueryModeEntityType：QUERY 档的实体只进类型参数与头部注释——映射面按无实体渲染，
        // 否则同一 SQL 切到该档会静默丢逻辑删除条件/投影列、并把 UPDATE/DELETE 列名换成 SFunction
        val usage = if (format == ReverseWrapperFormat.QUERY) {
            JavaCodeGenerator.EntityUsage.TYPE_ONLY
        } else {
            JavaCodeGenerator.EntityUsage.FULL
        }
        return JavaCodeGenerator.generate(result, target, wrapper, invocation, usage)
    }

    /**
     * 形态分发（纯函数，可单测）：配置档位 + 是否有已解析实体 + 是否 JOIN → 最终生成形态。
     *
     * T-QueryModeEntityType：QUERY 档**恒**字符串列名——即便实体已解析出来（列名仍走字符串），
     * 单表 → QueryWrapper，JOIN → MPJQueryWrapper（字符串 join）。这条显式分支不可省：
     * 原先「JOIN + 有实体 → MPJ_LAMBDA」是排在前面无条件生效的，QUERY 档一旦开始传实体，
     * 就会被它整链换成 SFunction 形态（`.eq(Order::getId, 1)`），与档位语义直接冲突。
     */
    fun resolveGeneratedWrapper(
        result: SqlReverseResult,
        hasEntity: Boolean,
        format: ReverseWrapperFormat,
    ): GeneratedWrapper {
        val isJoin = result.joins.isNotEmpty()
        return when {
            format == ReverseWrapperFormat.QUERY -> if (isJoin) GeneratedWrapper.MPJ_QUERY else GeneratedWrapper.QUERY
            isJoin && hasEntity -> GeneratedWrapper.MPJ_LAMBDA
            isJoin -> GeneratedWrapper.MPJ_QUERY
            else -> resolveWrapperFormat(format, hasEntity = hasEntity)
        }
    }

    /** 逻辑删除「未删除」值默认值（与 MP `logic-not-delete-value` 默认一致）。 */
    const val DEFAULT_LOGIC_DELETE_VALUE = "0"
}
