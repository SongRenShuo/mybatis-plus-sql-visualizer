package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.psi.ExpressionEvaluator
import cn.song.mybatisplus.visualizer.psi.PreviewReceiverResolver
import cn.song.mybatisplus.visualizer.psource.SqlStringConcatenator
import com.intellij.psi.PsiBinaryExpression
import com.intellij.psi.PsiCodeBlock
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiNewExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiVariable
import com.intellij.psi.util.PsiTreeUtil

/**
 * 自定义 DAO 方法的 HQL 查询信息（CustomDaoHqlLocator 产物）。
 *
 * @param hql            HQL 字符串（字面量直接取值；变量引用或拼接时为拼接结果）。
 *                       [kind] 为 NAMED_QUERY 时存**查询名**（如 "UserEntity.findByStatus"）而非 HQL
 * @param isLiteralHql   hql 是否为纯字面量（true=直接字面量；false=变量引用或拼接）
 * @param entityClassName 从 HQL 的 FROM 子句提取的实体类名（驼峰标识符）；null 表示未提取到。
 *                       [kind] 为 NAMED_QUERY 时恒为 null（实体须经 NamedQueryLocator.findByQueryName 按名回查）
 * @param parameters     参数列表（以 HQL 中 :paramName 为主，值从方法参数中按名匹配）
 * @param method         HQL 所在 PsiMethod；**可空**（D3 起）——Java 认领路径恒非空（[CustomDaoHqlLocator.locateFromCall]
 *                       拿不到宿主 `PsiMethod` 就返回 null，见 T-DemoPreviewAnchorGuard §五「不放宽 :337 的 PsiMethod 依赖」），
 *                       Kotlin 承载路径（[cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlKotlinLocator]）恒为 null：
 *                       Kotlin 的宿主是 `KtNamedFunction`（不是 `PsiMethod`），且 Kotlin 侧不做方法参数/分页解析。
 *                       可空化的依据＝全部消费点早已按可空处理（`SqlPreviewService` 内一律 `info.method ?: anchor`，
 *                       `buildJpaPreviewResult`/`isNumericParam`/`applyJpaMethodEnhancements`/`evaluatePageSort`/
 *                       `PreviewOriginScope.of` 的形参类型本就是 `PsiMethod?`），未新增任何分支
 * @param paramSource    参数传递方式（name-value 交替 / Map / 位置参数 / 无额外参数）
 * @param kind           查询承载类别（T-J12；默认 HQL，既有调用方语义不变）
 * @param limit          分页实参模型（T-CustomDaoPageArgs；null＝未识别到分页形参 / `max<=0` 不设分页 /
 *                       被调方法解析不到即 fail-open）。与 [cn.song.mybatisplus.visualizer.converter.jpa.JpaQueryEnhancer]
 *                       的 Pageable 链同一模型、同一渲染入口（`Dialect.renderLimit`）
 * @param limitParamNames 分页占位符名（升序＝SQL 中 `?` 出现顺序：先 offset 后 count）；字面量实参时为空
 */
data class CustomDaoHqlInfo(
    val hql: String,
    val isLiteralHql: Boolean,
    val entityClassName: String?,
    val parameters: List<HqlParameter>,
    val method: PsiMethod?,
    val paramSource: ParamSource,
    val kind: DaoQueryKind = DaoQueryKind.HQL,
    val limit: LimitClause? = null,
    val limitParamNames: List<String> = emptyList(),
)

/**
 * 查询承载类别（T-J12 / T-J21）。
 *
 * 区分 HibernateTemplate 家族不同首参形态：SqlPreviewService 按类别派发
 * （NAMED_QUERY → NamedQueryLocator.findByQueryName 按名回查真实 JPQL；QBC / ENTITY_OP
 * 无 SQL 字符串，由后续里程碑接线），本定位器只备好类别数据。
 */
enum class DaoQueryKind {
    /** HQL/SQL 字符串承载（默认）：hql 字段即真实查询文本。 */
    HQL,

    /**
     * 命名查询承载：首参是查询名字符串而非 HQL（如
     * `hibernateTemplate.findByNamedQuery("UserEntity.findByStatus")`），hql 字段存查询名。
     * SqlPreviewService 接线后续做：按名回查 [NamedQueryLocator.findByQueryName] 解析真实 JPQL。
     */
    NAMED_QUERY,

    /**
     * QBC 形态（`executeFind`，DetachedCriteria 实参，无 SQL 字符串）——
     * 占位类别，本定位器不认领（locate 返回 null），后续里程碑处理；不得误抛。
     * 注：`findByCriteria` 同属 QBC 形态，但按 T-J21 名单归入 [ENTITY_OP]。
     */
    QBC,

    /**
     * HibernateTemplate 实体操作（save/update/delete/get/load 等，无 SQL 字符串）——T-J21 名单。
     * SqlPreviewService 批量派发接线由 T-J1 里程碑做；本定位器不认领（locate 返回 null），
     * 这些方法名也不会绕过现有 HQL 内容启发（仅登记类别）。
     */
    ENTITY_OP,
}

/**
 * 自定义 DAO 方法调用中参数传递方式枚举。
 *
 * 用于描述 HQL 之后的参数列表组织形式：
 *  - NAME_VALUE_PAIRS：("name1", v1, "name2", v2) 交替传递
 *  - NAME_VALUE_ARRAYS：new String[]{"name1","name2"} + new Object[]{v1, v2} 双数组传递（老式 DAO）
 *  - MAP：单 Map 参数包含所有键值
 *  - POSITIONAL：仅传值，按位置顺序
 *  - NONE：无额外参数
 */
enum class ParamSource { NAME_VALUE_PAIRS, NAME_VALUE_ARRAYS, MAP, POSITIONAL, NONE }

/**
 * 自定义 DAO HQL 定位器（F-JPA-02 / Wave2 扩展）。
 *
 * 从光标位置识别自定义 DAO 方法中的 HQL 字符串调用，弥补 [HqlQueryLocator] 仅识别标准 Hibernate Session.createQuery() 的不足。
 *
 * 识别模式：
 *  - `commonDao.findByQueryUniqueResult("select ... from Entity where ... :paramList", "paramList", value)`
 *  - `baseDao.executeHql("update Entity set ... where ...", paramMap)`
 *  - `xxxDao.findByQuery("from Entity where field = :id", "id", idValue)`
 *  - `getHibernateTemplate().find("from Entity ...")` / `.findByNamedParam(...)` / `.findByValueBean(...)`（T-GutterDedup）
 *  - `getHibernateTemplate().bulkUpdate("update Entity set ...")`（T-J12，HibernateTemplate 唯一 DML 入口）
 *  - `getHibernateTemplate().findByNamedQuery("Entity.method", ...)`（T-J12，kind=NAMED_QUERY，hql 存查询名）
 *  - QBC（`executeFind`；`findByCriteria` 归 ENTITY_OP 名单）与实体操作（`save`/`update`/...）
 *    仅登记类别名单，不认领、不产出预览（T-J12 / T-J21，SqlPreviewService 接线由后续里程碑做）
 *
 * 判定逻辑（T-GutterDedup：内容启发 + 按接收者归属分派，杜绝通用方法名跨家族重复图标）：
 *  1. **内容启发**：首参字符串匹配 HQL 语法模式（SELECT...FROM / UPDATE...SET / DELETE...FROM / FROM Entity）；
 *  2. 按 [PreviewReceiverResolver.classify] 接收者家族分派：
 *     - JDBC_TEMPLATE / JPA_SESSION → 交给各自 provider（本定位器不认领）；
 *     - HIBERNATE_TEMPLATE → 按类别名单分派（[classifyHibernateTemplateMethod]）：
 *       HQL / NAMED_QUERY 承载且首参为字符串时认领，QBC / ENTITY_OP 仅登记不认领；
 *     - CUSTOM_DAO / UNKNOWN → **qualifier 启发**（*Dao / *Mapper / *Repository / *BaseDao 等）OR
 *       **方法名启发**（Query / Hql / Jpql / findByQuery / findBySql 等具体关键字；通用名 execute 须 DAO qualifier）。
 *
 * 定位策略：
 *  1. 从光标向上找到 PsiMethod；
 *  2. 扫描方法体内全部 PsiMethodCallExpression；
 *  3. 对每个方法调用依次应用判定逻辑；
 *  4. 匹配成功时提取 HQL 字符串（支持字面量、拼接、变量引用）和参数信息；
 *  5. 从 HQL 的 FROM 子句提取实体类名。
 */
object CustomDaoHqlLocator {

    /**
     * T-PerfSweep35 券01 取证缝：`locate` 走路径 1（精确匹配单个调用）与路径 3
     * （扫整个方法体）的次数分账。生产无副作用（只自增计数），供测试断言
     * 「provider 走的是精确匹配，不是全方法体遍历」——这是**成本**性质，行为用例看不出来
     * （062 反向验证实证：把 provider 改成传方法名 identifier，所有行为用例仍全绿）。
     */
    internal val path1Runs = java.util.concurrent.atomic.AtomicInteger()
    internal val path3Runs = java.util.concurrent.atomic.AtomicInteger()
    internal val bodyScanCalls = java.util.concurrent.atomic.AtomicInteger()

    /** 测试缝：清零计数。 */
    internal fun resetCostCountersForTest() {
        path1Runs.set(0)
        path3Runs.set(0)
        bodyScanCalls.set(0)
    }

    /**
     * DAO 类名后缀集合。
     *
     * 用于 qualifier 启发：方法调用的 qualifier 变量名以任一后缀结尾即视为 DAO 对象。
     */
    private val DAO_QUALIFIER_SUFFIXES = setOf(
        "Dao", "DaoImpl", "Mapper", "Repository", "CommonDao", "DaoHelper", "BaseDao"
    )

    /**
     * 查询方法名关键字集合（T-GutterDedup：仅"具体查询"关键字）。
     *
     * 用于方法名启发：方法名包含任一关键字即视为潜在查询方法。通用名 `execute` 已移出——
     * 它被 JdbcTemplate / HibernateTemplate 复用，单靠方法名会跨家族误标；`execute` 现在
     * 必须由 DAO qualifier（[matchesDaoQualifier]）或 HIBERNATE_TEMPLATE 接收者门控放行。
     */
    private val QUERY_METHOD_KEYWORDS = setOf(
        "Query", "Hql", "Jpql", "findByQuery", "findBySql"
    )

    /**
     * HibernateTemplate 的 HQL 字符串查询方法名（T-GutterDedup：补齐缺失图标；T-J12 补 bulkUpdate）。
     *
     * 接收者为 [PreviewReceiverResolver.Family.HIBERNATE_TEMPLATE] 且方法名在此集合、首参为字符串时，
     * 由本定位器认领（否则 `getHibernateTemplate().find/findByNamedParam/findByValueBean/iterate` 无预览图标）。
     * T-J12：补 `bulkUpdate`——HibernateTemplate 唯一 DML 入口，首参为 UPDATE/DELETE HQL 字符串，
     * 直接走现有 HQL 提取路径（语句语义交给 HqlConverter 处理）。
     */
    private val HIBERNATE_HQL_METHODS = setOf(
        "find", "findByNamedParam", "findByValueBean", "iterate", "bulkUpdate",
    )

    /**
     * T-J12：HibernateTemplate 的命名查询方法名（首参是**查询名**字符串而非 HQL）。
     *
     * `findByNamedQuery` / `findByNamedQueryAndNamedParam` / `findByNamedQueryAndValueBean`。
     * 认领后 [CustomDaoHqlInfo.kind] = [DaoQueryKind.NAMED_QUERY]、hql 字段存查询名、
     * entityClassName 恒为 null；SqlPreviewService 按名回查 NamedQueryLocator.findByQueryName
     * 的接线后续做（见 [DaoQueryKind.NAMED_QUERY] KDoc）。
     */
    private val HIBERNATE_NAMED_QUERY_METHODS = setOf(
        "findByNamedQuery", "findByNamedQueryAndNamedParam", "findByNamedQueryAndValueBean",
    )

    /**
     * T-J12：HibernateTemplate 的 QBC 形态方法名（**仅登记名单，不认领**）。
     *
     * `executeFind` 的实参是 DetachedCriteria（无 SQL 字符串），
     * 本定位器不认领（locate 返回 null）、标记「QBC 形态」占位交给后续里程碑；不得误抛。
     * 经 [classifyHibernateTemplateMethod] 暴露类别供查询。
     *
     * 注意：`findByCriteria` 同属 QBC 形态，但已按 T-J21 归入 [HIBERNATE_ENTITY_OP_METHODS]
     * （两名单交集清干净，ENTITY_OP 优先归类）。
     */
    private val HIBERNATE_QBC_METHODS = setOf("executeFind")

    /**
     * T-J21：HibernateTemplate 实体操作方法名（**仅登记名单，不认领**）。
     *
     * save/saveOrUpdate/update/delete/deleteAll/get/load/loadAll/refresh/merge/persist/
     * replicate/lock/findByExample/findByCriteria——均无 SQL 字符串实参。
     * SqlPreviewService 批量派发接线由 T-J1 里程碑做；这些名字不会绕过现有 HQL 内容启发
     * （CUSTOM_DAO/UNKNOWN 家族仍需内容匹配 + DAO qualifier/查询关键字双重门控）。
     */
    private val HIBERNATE_ENTITY_OP_METHODS = setOf(
        "save", "saveOrUpdate", "update", "delete", "deleteAll",
        "get", "load", "loadAll", "refresh", "merge", "persist", "replicate", "lock",
        "findByExample", "findByCriteria",
    )

    /**
     * HQL 内容匹配正则模式集合。
     *
     * 用于内容启发：字符串参数需匹配至少一个模式才视为 HQL。
     */
    private val HQL_CONTENT_PATTERNS = listOf(
        Regex("""\bSELECT\b.*\bFROM\b""", RegexOption.IGNORE_CASE),
        Regex("""\bUPDATE\b.*\bSET\b""", RegexOption.IGNORE_CASE),
        Regex("""\bDELETE\b.*\bFROM\b""", RegexOption.IGNORE_CASE),
        Regex("""\bFROM\b\s+[A-Z][a-zA-Z0-9_]*\b""", RegexOption.IGNORE_CASE),
    )

    /**
     * HQL 命名参数正则。
     *
     * 匹配 `:paramName` 形式的命名参数（排除 `::` 类型转换运算符）。
     */
    private val NAMED_PARAM_PATTERN = Regex("""(?<!:):([a-zA-Z_][a-zA-Z0-9_]*)""")

    // ------------------------------------------------------------------
    // T-CustomDaoPageArgs：分页形参名白名单（D-2 参数名优先，未命中再走「末两个整型」兜底）
    // ------------------------------------------------------------------

    /**
     * 分页形参名白名单——**offset 语义**（0 基「跳过多少行」，对应 Hibernate `setFirstResult`）。
     *
     * 与 [cn.song.mybatisplus.visualizer.converter.jpa.JpaQueryEnhancer] 的 Pageable 链同口径：
     * `start <= 0` 只出行数限制、`> 0` 加 OFFSET（见 [pageLimitClause]）。
     * 小写比较（[PsiParameter.getName] 原样大小写，形参名大小写各工程不一）。
     */
    private val PAGE_OFFSET_ARG_NAMES = setOf("firstresult", "firstrow", "start", "offset")

    /**
     * 分页形参名白名单——**行数语义**（最多返回多少行，对应 Hibernate `setMaxResults`）。
     */
    private val PAGE_COUNT_ARG_NAMES = setOf("maxresults", "max", "limit", "pagesize", "rows")

    /**
     * 分页形参名白名单——**1 基页码语义**（第几页，`offset = (pageNo - 1) * pageSize`）。
     *
     * 不能当 offset 直接用：`pageNo=1` 指的正是首行（offset 0），直接内联会得到 `OFFSET 1`（差一页）。
     * 仅在「页码 + 行数」两个形参都认出时才换算（[pageNumberOffset]）。
     */
    private val PAGE_NUMBER_ARG_NAMES = setOf("pageno", "pagenum", "pageindex")

    /** 「末两个整型兜底」认的整型形参类型（简名 / 全名两形态，去泛型后比较）。 */
    private val INTEGRAL_PARAM_TYPES = setOf(
        "int", "Integer", "long", "Long", "short", "Short", "byte", "Byte", "java.lang.Number",
    )

    /**
     * 分页实参识别的最小实参个数。
     *
     * `findByQueryMaxNum(hql, names, values, start, max)`＝5；`findByQueryPaged(hql, start, max)`＝3。
     * 少于 3 个实参不可能同时承载「查询 + 两个分页实参」——先按个数短路，避免为普通 DAO 调用白付
     * 一次 `resolveMethod`（本定位器在 gutter 判定里被逐调用调用，解析成本要省）。
     */
    private const val MIN_ARGS_WITH_PAGING = 3

    /** 分页实参在源码中的可静态求值形态：纯整数字面量（`0` / `10` / `10L`）。 */
    private val INT_LITERAL = Regex("""-?\d+""")

    /** 分页形参定位结果（T-CustomDaoPageArgs）。 */
    private data class PagingParamPair(
        /** offset 语义形参下标（[pageNumberStyle] 为 true 时是 1 基页码形参）。 */
        val offsetIndex: Int,
        /** 行数语义形参下标。 */
        val countIndex: Int,
        /** offset 形参实为 1 基页码（需换算 `(pageNo - 1) * pageSize`）。 */
        val pageNumberStyle: Boolean = false,
    )

    // ------------------------------------------------------------------
    // 公开 API
    // ------------------------------------------------------------------

    /**
     * 从光标位置定位自定义 DAO 方法中的 HQL 调用。
     *
     * 定位策略（精确匹配）：
     *  1. 如果 anchor 是 PsiMethodCallExpression，直接检查该调用本身是否为 DAO HQL 调用；
     *  2. 如果 anchor 是 PsiMethod（测试场景），取方法体内第一个匹配；
     *  3. 否则向上查找宿主方法，扫描体内全部调用。
     *
     * @param anchor 光标所在 PSI 元素
     * @return CustomDaoHqlInfo；未识别到自定义 DAO HQL 调用时返回 null
     */
    fun locate(anchor: PsiElement): CustomDaoHqlInfo? {
        // 路径 1：anchor 是 PsiMethodCallExpression → 精确匹配该调用
        if (anchor is PsiMethodCallExpression) {
            path1Runs.incrementAndGet() // T-PerfSweep35 券01 取证缝
            return locateFromCall(anchor)
        }

        // 路径 2：anchor 是 PsiMethod 自身（测试场景）→ 取方法体内第一个匹配
        val method = anchor as? PsiMethod ?: PsiTreeUtil.getParentOfType(anchor, PsiMethod::class.java) ?: return null
        val body = method.body ?: return null
        val allCalls = PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression::class.java)
        // T-PerfSweep35 券01 取证缝：路径 3 的成本 = 体内调用总数（下面对每个 call 各判一次）
        path3Runs.incrementAndGet()
        bodyScanCalls.addAndGet(allCalls.size)

        // 路径 3：扫描方法体内全部方法调用，识别自定义 DAO HQL 调用
        for (call in allCalls) {
            val info = locateFromCall(call)
            if (info != null) return info
        }

        return null
    }

    /**
     * 从指定的 PsiMethodCallExpression 提取 CustomDaoHqlInfo。
     * 仅当该调用匹配 DAO HQL 三重启发检测时才返回非 null。
     */
    private fun locateFromCall(call: PsiMethodCallExpression): CustomDaoHqlInfo? {
        if (!isCustomDaoHqlCall(call)) return null

        val (hql, isLiteral) = extractHqlFromCall(call)
        if (hql.isNullOrBlank()) return null

        val method = PsiTreeUtil.getParentOfType(call, PsiMethod::class.java) ?: return null
        val entityClassName = extractEntityClassNameFromHql(hql)
        val paramSource = detectParamSource(call)
        val hqlParamNames = extractNamedParams(hql)
        val parameters = resolveParameters(call, hqlParamNames)
        // T-J12：HibernateTemplate 家族按类别名单标记（NAMED_QUERY 时 hql 字段为查询名、
        // entityClassName 恒为 null——FROM/UPDATE/DELETE 模式对查询名不匹配）；其余家族恒为 HQL。
        val kind = if (PreviewReceiverResolver.classify(call) == PreviewReceiverResolver.Family.HIBERNATE_TEMPLATE) {
            classifyHibernateTemplateMethod(call.methodExpression.referenceName) ?: DaoQueryKind.HQL
        } else {
            DaoQueryKind.HQL
        }
        // T-CustomDaoPageArgs：分页实参 → LimitClause（识别不出 / 方法解析不到 → null，维持既有产物）
        val (limit, limitParamNames) = resolvePageLimit(call)

        return CustomDaoHqlInfo(
            hql = hql,
            isLiteralHql = isLiteral,
            entityClassName = entityClassName,
            parameters = parameters,
            method = method,
            paramSource = paramSource,
            kind = kind,
            limit = limit,
            limitParamNames = limitParamNames,
        )
    }

    // ------------------------------------------------------------------
    // T-CustomDaoPageArgs：分页实参 → LimitClause
    // ------------------------------------------------------------------

    /**
     * 把自定义 DAO 调用的分页实参求成 [LimitClause]（T-CustomDaoPageArgs / D-1 真实分页渲染）。
     *
     * 只对**能解析到 [PsiMethod]** 的调用生效（解析不到一律 fail-open：不改写、不报错），
     * 形参识别按 D-2（参数名白名单优先 → 末两个整型兜底 → 都落空不改写），
     * 实参求值按 D-3（字面量内联、非字面量 `?` + 参数行）。
     *
     * 语义与 [cn.song.mybatisplus.visualizer.converter.jpa.JpaQueryEnhancer] 的 Pageable 链同口径
     * （Hibernate `setFirstResult` / `setMaxResults`）：`start<=0` 只出行数、`start>0` 加 OFFSET、
     * `max<=0` 不出分页（登记边界，见计划册 §三——真机 `setMaxResults(0)` 返回 0 行，不在这里猜）。
     *
     * @return Pair(分页模型, 分页占位符名)；不设分页时 `(null, emptyList())`
     */
    private fun resolvePageLimit(call: PsiMethodCallExpression): Pair<LimitClause?, List<String>> {
        val noPaging: Pair<LimitClause?, List<String>> = null to emptyList()
        val args = call.argumentList.expressions
        if (args.size < MIN_ARGS_WITH_PAGING) return noPaging
        // fail-open：解析不到被调方法（跨模块未编译、动态代理接口等）就维持现状，不加分页、不抛
        val callee = runCatching { call.resolveMethod() }.getOrNull() ?: return noPaging
        val params = callee.parameterList.parameters
        val paging = matchPagingParams(params) ?: return noPaging
        // 实参少于形参（可变参尾部形态等）→ 位置对不上，按「认不出」处理
        val offsetArg = args.getOrNull(paging.offsetIndex) ?: return noPaging
        val countArg = args.getOrNull(paging.countIndex) ?: return noPaging

        val countValue = pageArgValue(countArg, params[paging.countIndex].name)
        val countLiteral = (countValue as? SqlValue.Literal)?.unquoted?.toLongOrNull()
        // §三 已登记边界：max <= 0 按「不设」处理（demo CommonDao KDoc 同口径）
        if (countLiteral != null && countLiteral <= 0L) return noPaging

        val offsetValue = if (paging.pageNumberStyle) {
            pageNumberOffset(pageArgValue(offsetArg, params[paging.offsetIndex].name), countValue)
        } else {
            when (val startValue = pageArgValue(offsetArg, params[paging.offsetIndex].name)) {
                // start <= 0 → 只出 count（与 PageRequest.of(0, size) 内联成 LIMIT size 同口径）
                is SqlValue.Literal -> startValue.takeIf { startValue.unquoted.toLong() > 0L }
                // 非字面量 → `?` 占位（D-3），值由面板参数行回填
                is SqlValue.Placeholder -> startValue
            }
        }
        val limit = LimitClause(offset = offsetValue, count = countValue)
        // 占位名按 SQL 中 `?` 出现顺序给出（Dialect.renderLimit 恒先 offset 后 count）
        val placeholderNames = listOfNotNull(
            (offsetValue as? SqlValue.Placeholder)?.source,
            (countValue as? SqlValue.Placeholder)?.source,
        )
        return limit to placeholderNames
    }

    /**
     * 在形参表里定位「分页形参对」（D-2：白名单优先，未命中按末两个整型兜底）。
     *
     * 白名单命中要求形参是整型——名为 `start` 的 `String` 形参不是分页；
     * 兜底要求最后两个形参都是整型，两者都不成立时返回 null（＝不改写）。
     */
    private fun matchPagingParams(params: Array<PsiParameter>): PagingParamPair? {
        if (params.size < 2) return null
        val nameOf = params.map { it.name?.lowercase() ?: "" }
        val offsetIndex = params.indices.firstOrNull {
            nameOf[it] in PAGE_OFFSET_ARG_NAMES && isIntegralParam(params[it])
        }
        val pageNumberIndex = params.indices.firstOrNull {
            nameOf[it] in PAGE_NUMBER_ARG_NAMES && isIntegralParam(params[it])
        }
        val countIndex = params.indices.firstOrNull {
            nameOf[it] in PAGE_COUNT_ARG_NAMES && isIntegralParam(params[it])
        }
        if (countIndex != null) {
            if (pageNumberIndex != null && pageNumberIndex != countIndex) {
                return PagingParamPair(pageNumberIndex, countIndex, pageNumberStyle = true)
            }
            if (offsetIndex != null && offsetIndex != countIndex) {
                return PagingParamPair(offsetIndex, countIndex)
            }
        }
        // 兜底：末两个整型形参（签名不规范但位置规矩的 DAO）
        val startCandidate = params.size - 2
        val countCandidate = params.size - 1
        if (isIntegralParam(params[startCandidate]) && isIntegralParam(params[countCandidate])) {
            return PagingParamPair(startCandidate, countCandidate)
        }
        return null
    }

    /** 形参是否为整型（去泛型后比简名/全名；`Integer`/`long` 等均收）。 */
    private fun isIntegralParam(param: PsiParameter): Boolean {
        val typeName = runCatching { param.type.canonicalText.substringBefore('<') }.getOrNull() ?: return false
        return INTEGRAL_PARAM_TYPES.any { typeName == it || typeName.endsWith(".$it") }
    }

    /**
     * 求值一个分页实参：可静态求值的整数字面量 → [SqlValue.Literal]；其余 → [SqlValue.Placeholder]。
     *
     * 占位名优先取调用点实参的引用名（`start`），退回形参名，再退回表达式源码文本——
     * 面板参数行据此回填，与 `?` 位置一一对应（D-3）。
     */
    private fun pageArgValue(expr: PsiExpression, paramName: String?): SqlValue {
        val literal = runCatching { ExpressionEvaluator.evaluate(expr) }
            .getOrNull()
            .let { (it as? SqlValue.Literal)?.unquoted }
        if (literal != null && INT_LITERAL.matches(literal)) return SqlValue.Literal(literal)
        val source = (expr as? PsiReferenceExpression)?.referenceName
            ?: paramName?.takeIf { it.isNotBlank() }
            ?: expr.text
        return SqlValue.Placeholder(source)
    }

    /**
     * 1 基页码 → offset 换算：`(pageNo - 1) * pageSize`。
     *
     * 双字面量时直接内联（`pageNo=3, pageSize=20` → offset 40）；任一为运行时值则给出占位符，
     * 来源名写成算式文本（`(pageNo - 1) * pageSize`），保证 `?` 数与参数行条目数一致且可读。
     * 换算结果 `<= 0`（首页）按「无 OFFSET」处理，与 `start<=0` 同口径。
     */
    private fun pageNumberOffset(pageValue: SqlValue, countValue: SqlValue): SqlValue? {
        val pageLiteral = (pageValue as? SqlValue.Literal)?.unquoted?.toLongOrNull()
        val sizeLiteral = (countValue as? SqlValue.Literal)?.unquoted?.toLongOrNull()
        if (pageLiteral != null && sizeLiteral != null) {
            val offset = (pageLiteral - 1L) * sizeLiteral
            return if (offset > 0L) SqlValue.Literal(offset.toString()) else null
        }
        val pageSource = (pageValue as? SqlValue.Placeholder)?.source
            ?: (pageValue as? SqlValue.Literal)?.unquoted ?: return null
        val sizeSource = (countValue as? SqlValue.Placeholder)?.source
            ?: (countValue as? SqlValue.Literal)?.unquoted ?: return null
        return SqlValue.Placeholder("($pageSource - 1) * $sizeSource")
    }

    // ------------------------------------------------------------------
    // 三重启发检测
    // ------------------------------------------------------------------

    /**
     * 判断方法调用是否为自定义 DAO HQL 调用。
     *
     * 判定逻辑（T-GutterDedup：按接收者归属消歧，杜绝通用方法名跨家族重复图标）：
     *  1. 按接收者 [PreviewReceiverResolver.classify] 家族分派：
     *     - JDBC_TEMPLATE / JPA_SESSION → 交给各自 provider（不认领）；
     *     - HIBERNATE_TEMPLATE → 仅 HQL 首参的 find/findByNamedParam/findByValueBean/iterate；
     *     - CUSTOM_DAO / UNKNOWN → (DAO qualifier OR 具体查询方法名) AND HQL 内容启发
     *       （T-Perf-02：O(1) 名字启发先行，正则内容匹配最后）。
     *
     * @param call 目标方法调用
     * @return 是否匹配自定义 DAO HQL 调用
     */
    private fun isCustomDaoHqlCall(call: PsiMethodCallExpression): Boolean {
        return when (PreviewReceiverResolver.classify(call)) {
            // JDBC 模板（queryForList/update/execute 等）与 JPA 原生（Session/EntityManager）交给各自 provider
            PreviewReceiverResolver.Family.JDBC_TEMPLATE,
            PreviewReceiverResolver.Family.JPA_SESSION -> false
            // HibernateTemplate：按 T-J12/T-J21 类别名单分派——仅 HQL 字符串承载（find/.../bulkUpdate）
            // 与命名查询名承载（findByNamedQuery...）认领，且要求首参为字符串形态（`execute(callback)`
            // 非字符串实参不认领）；QBC / 实体操作无 SQL 字符串，仅登记类别、不认领。
            PreviewReceiverResolver.Family.HIBERNATE_TEMPLATE -> {
                val kind = classifyHibernateTemplateMethod(call.methodExpression.referenceName)
                (kind == DaoQueryKind.HQL || kind == DaoQueryKind.NAMED_QUERY) &&
                    PreviewReceiverResolver.isStringLikeFirstArg(call)
            }
            // 自定义 DAO / 无法判定：T-Perf-02 判定顺序反转——先 O(1) 名字启发（qualifier 名 →
            // 方法名），命中后才跑 HQL 内容正则；名字不命中零正则开销。布尔语义不变（AND 可交换）。
            else -> (matchesDaoQualifier(call) || matchesQueryMethodName(call)) && matchesHqlContent(call)
        }
    }

    /**
     * T-J12/T-J21：按方法名归类 HibernateTemplate 家族调用的查询承载类别。
     *
     * **登记名单入口**（SqlPreviewService / 后续里程碑查询用）：
     *  - [DaoQueryKind.HQL]：find / findByNamedParam / findByValueBean / iterate / bulkUpdate（首参 HQL 字符串）；
     *  - [DaoQueryKind.NAMED_QUERY]：findByNamedQuery / findByNamedQueryAndNamedParam /
     *    findByNamedQueryAndValueBean（首参查询名字符串）；
     *  - [DaoQueryKind.QBC]：executeFind（DetachedCriteria 实参，占位，后续里程碑处理；
     *    findByCriteria 虽同属 QBC 形态，按 T-J21 名单归类 ENTITY_OP，两名单无交集）；
     *  - [DaoQueryKind.ENTITY_OP]：save/update/delete 等实体操作（无 SQL 字符串，T-J1 批量派发接线）。
     *
     * @param methodName 方法调用名
     * @return 类别；不在任何名单返回 null（调用方按未知方法处理，不认领）
     */
    fun classifyHibernateTemplateMethod(methodName: String?): DaoQueryKind? = when {
        methodName == null -> null
        methodName in HIBERNATE_HQL_METHODS -> DaoQueryKind.HQL
        methodName in HIBERNATE_NAMED_QUERY_METHODS -> DaoQueryKind.NAMED_QUERY
        methodName in HIBERNATE_QBC_METHODS -> DaoQueryKind.QBC
        methodName in HIBERNATE_ENTITY_OP_METHODS -> DaoQueryKind.ENTITY_OP
        else -> null
    }

    /**
     * qualifier 启发检测。
     *
     * 检查方法调用的 qualifier 变量名是否以 DAO 后缀结尾。
     * 例如：`commonDao.findByQuery(...)` 的 qualifier 为 `commonDao`，以 `Dao` 结尾即匹配。
     *
     * @param call 目标方法调用
     * @return qualifier 是否匹配 DAO 模式
     */
    private fun matchesDaoQualifier(call: PsiMethodCallExpression): Boolean {
        val qualifier = call.methodExpression.qualifierExpression ?: return false
        val referenceExpr = qualifier as? PsiReferenceExpression ?: return false
        return daoQualifierSuffixMatches(referenceExpr.referenceName)
    }

    // ------------------------------------------------------------------
    // D3：Kotlin 侧（kotlin-optional 注册）复用的**纯文本**启发——单一事实源
    // ------------------------------------------------------------------
    //
    // 以下 4 个函数是 Java 认领判定内核的文本层切片，供
    // [CustomDaoHqlKotlinLocator]（KtCallExpression 入口）复用：Kotlin 的调用不是
    // `PsiMethodCallExpression`，无法直接进 Java 路径，但**判定口径必须完全一致**——
    // 否则同一段 `commonDao.findByQuery(...)` 在 .java 与 .kt 里会有两套认领标准
    // （本仓已因「两套提取逻辑分叉」吃过 T-EmbeddedColPrefix 的亏，见 extractArgumentText KDoc）。
    // 全是 O(1) 字符串/正则操作，零 PSI，Java-only 环境下加载无风险（不引用 Kotlin PSI）。

    /** Kotlin 侧复用：qualifier 名是否以 DAO 后缀结尾（口径＝[DAO_QUALIFIER_SUFFIXES]）。 */
    internal fun daoQualifierSuffixMatches(qualifierName: String?): Boolean =
        qualifierName != null && DAO_QUALIFIER_SUFFIXES.any { qualifierName.endsWith(it) }

    /** Kotlin 侧复用：方法名是否含具体查询关键字（口径＝[QUERY_METHOD_KEYWORDS]）。 */
    internal fun queryMethodNameMatches(methodName: String?): Boolean =
        methodName != null && QUERY_METHOD_KEYWORDS.any { methodName.contains(it, ignoreCase = true) }

    /**
     * Kotlin 侧复用的名字层总判定（= Java 路径 `matchesDaoQualifier || matchesQueryMethodName`）。
     *
     * 只覆盖 CUSTOM_DAO 家族的名字启发；HIBERNATE_TEMPLATE 家族（`getHibernateTemplate().find(...)`）
     * 与 JDBC/JPA 家族分派依赖 Java 类型解析，Kotlin 最小子集不做（见 D3 报告「不做」清单）。
     */
    internal fun nameHeuristicMatches(methodName: String?, qualifierName: String?): Boolean =
        queryMethodNameMatches(methodName) || daoQualifierSuffixMatches(qualifierName)

    /** Kotlin 侧复用：文本是否匹配 HQL 内容模式（口径＝[HQL_CONTENT_PATTERNS]）。 */
    internal fun hqlContentMatches(text: String?): Boolean =
        text != null && HQL_CONTENT_PATTERNS.any { pattern -> pattern.containsMatchIn(text) }

    /** Kotlin 侧复用：从 HQL 提取实体类名（口径＝[extractEntityClassNameFromHql]）。 */
    internal fun entityNameOf(hql: String): String? = extractEntityClassNameFromHql(hql)

    /** Kotlin 侧复用：从 HQL 提取命名参数名（口径＝[extractNamedParams]）。 */
    internal fun namedParamNamesOf(hql: String): List<String> = extractNamedParams(hql)

    /**
     * 方法名启发检测。
     *
     * 检查方法名是否包含查询关键字（Query / Hql / Jpql / execute 等）。
     *
     * @param call 目标方法调用
     * @return 方法名是否包含查询关键字
     */
    private fun matchesQueryMethodName(call: PsiMethodCallExpression): Boolean =
        queryMethodNameMatches(call.methodExpression.referenceName)

    /**
     * 内容启发检测。
     *
     * 检查第一个字符串参数是否匹配 HQL 语法模式（SELECT...FROM / UPDATE...SET / DELETE...FROM / FROM Entity）。
     *
     * T-GutterDupFreeze（S1）：**首参必须是字符串承载式**（String 字面量 / `+` 拼接 / 解析为
     * String 的变量引用 / `xx.toString()`），先于内容正则判定。此前无此门控，非字符串表达式
     * （典型＝wrapper 调用链）会被 [extractArgumentText] 兜底成**整条链的源码文本**，
     * 链内嵌的 SQL 串（`.exists("select 1 from t_order ...")` / `.apply` / `.inSql` / `.last`）
     * 令 `SELECT...FROM` 正则命中——纯 MyBatis-Plus 的 `userMapper.selectList(<wrapper 链>)`
     * 因此被误认成自定义 DAO HQL 调用，凭空亮出预览图标（20261008 用户真机实证）。
     * 与 HIBERNATE_TEMPLATE 家族同款门控（[PreviewReceiverResolver.isStringLikeFirstArg]），
     * 属既有口径对齐而非常规收紧。
     *
     * @param call 目标方法调用
     * @return 字符串参数是否匹配 HQL 内容模式
     */
    private fun matchesHqlContent(call: PsiMethodCallExpression): Boolean {
        if (!PreviewReceiverResolver.isStringLikeFirstArg(call)) return false
        val firstArg = call.argumentList.expressions.firstOrNull() ?: return false
        return hqlContentMatches(extractArgumentText(firstArg))
    }

    // ------------------------------------------------------------------
    // HQL 字符串提取
    // ------------------------------------------------------------------

    /**
     * 从自定义 DAO 方法调用提取 HQL 字符串。
     *
     * 支持：
     *  - 字符串字面量（PsiLiteralExpression）→ 直接取值
     *  - 字符串拼接（"..." + "..."）→ 递归收集 PsiLiteralExpression 子节点并拼接
     *  - 变量引用（PsiReferenceExpression）→ 尝试解析为常量；StringBuffer/StringBuilder 变量
     *    （`new StringBuilder()` 初始化）→ 聚合其 append 序列（T-HqlBufConcat）
     *  - `sb.toString()` / `sb.append(x).toString()`（PsiMethodCallExpression）→ 解包后聚合（T-HqlBufConcat）
     *
     * @param call 目标方法调用
     * @return Pair(HQL 字符串, 是否为纯字面量)
     */
    private fun extractHqlFromCall(call: PsiMethodCallExpression): Pair<String?, Boolean> {
        val args = call.argumentList.expressions
        if (args.isEmpty()) return null to false

        val firstArg = args[0]
        return extractHqlString(firstArg)
    }

    /**
     * 从表达式提取 HQL 字符串。
     *
     * @param expression HQL 参数表达式
     * @return Pair(HQL 字符串, 是否为纯字面量)
     */
    private fun extractHqlString(expression: PsiExpression): Pair<String?, Boolean> {
        return when (expression) {
            is PsiLiteralExpression -> {
                val value = expression.value as? String
                (value ?: expression.text) to true
            }
            is PsiBinaryExpression, is com.intellij.psi.PsiPolyadicExpression -> {
                // 字符串拼接："..." + "..."（含链式 `+`，如 `"a" + "b" + "c"`——链式在 PSI 中为 PsiPolyadicExpression，
                // 与 PsiBinaryExpression 互不继承）→ 递归收集所有 PsiLiteralExpression 子节点
                val parts = collectStringLiterals(expression)
                if (parts.isNotEmpty()) {
                    parts.joinToString("") to true
                } else {
                    // T-GutterDupFreeze（S1）：全无字面量部分（`a + b` 形态）静态不可求值 →
                    // 不得回退成表达式源码文本充当 HQL（源码文本不是 SQL）
                    null to false
                }
            }
            is PsiReferenceExpression -> {
                // 变量引用：尝试解析为常量
                val resolved = expression.resolve()
                if (resolved is PsiVariable) {
                    val initializer = resolved.initializer
                    when {
                        initializer == null -> expression.referenceName to false
                        // T-HqlBufConcat：StringBuffer/StringBuilder 变量（`new StringBuilder()` 初始化）
                        // → 聚合其同方法体内 append 序列；聚合不出内容时保持既有「回退变量名」行为
                        initializer is PsiNewExpression ->
                            aggregateHqlText(expression) ?: (expression.referenceName to false)
                        else -> extractHqlString(initializer)
                    }
                } else {
                    expression.referenceName to false
                }
            }
            // T-HqlBufConcat：`sb.toString()` / `sb.append(x).toString()`（方法调用表达式承载的
            // StringBuilder/StringBuffer 拼接串）→ 解包到变量后聚合 append 序列；
            // 非字符串方法调用（典型＝wrapper 调用链）聚合不出内容 → null，维持「不是 HQL 承载」判定
            is PsiMethodCallExpression -> aggregateHqlText(expression) ?: (null to false)
            // T-GutterDupFreeze（S1）：兜底分支原为 `expression.text to false`——把**任意表达式的
            // 源码文本**当字符串返回，是「wrapper 链源码被当成 HQL」这一误判的最终落点（链、new、
            // toString() 调用等都会走到这里）。改为「无法静态取得字符串」= 不是 HQL 承载：
            // 上游 matchesHqlContent 因 hql 为空判否、locateFromCall 亦不产出 info。
            else -> null to false
        }
    }

    /**
     * 从参数表达式提取文本内容（用于内容启发检测）。
     *
     * 与 [extractHqlString] 共用同一提取逻辑（单一来源）：字面量直接取值；拼接表达式拼接
     * 所有字面量部分；变量引用递归解析初始化式（含拼接初始化式）。此前的独立实现只处理
     * 字面量初始化式，拼接变量回退为变量名导致内容启发误判（2026-09-03 用户反馈
     * `String hql = "select" + " ..."` 后传入自定义 DAO 无预览图标，根因即两套逻辑分叉）。
     *
     * @param expression 参数表达式
     * @return 提取的文本内容；无法提取时返回 null
     */
    private fun extractArgumentText(expression: PsiExpression): String? {
        return extractHqlString(expression).first
    }

    /**
     * T-HqlPassthroughPreview（定义处 / 调用处两个 gutter provider 的**共用出口**）：
     * 把任意表达式按与认领判定**同一实现**求成 HQL 文本。
     *
     * 只暴露求值结果，不改任何判据。调用方用它把「局部变量初始化式」「调用处实参」求成 HQL 文本，
     * 再配 [hqlContentMatches] 做内容判定——禁止在 provider 里复制第二份提取逻辑
     * （本仓已因两套提取逻辑分叉吃过 T-EmbeddedColPrefix 的亏，见 [extractArgumentText] KDoc）。
     *
     * @param expression 待求值表达式（字面量 / `+` 拼接 / 变量引用 / 源码可见方法返回值 / StringBuilder 承载）
     * @return Pair(HQL 文本, 是否纯字面量)；不可静态求值时为 `(null, false)`
     */
    internal fun extractHqlTextForPreview(expression: PsiExpression): Pair<String?, Boolean> =
        extractHqlString(expression)

    /**
     * T-HqlBufConcat：借用 [SqlStringConcatenator] 聚合 StringBuilder/StringBuffer 承载的 SQL
     * （`sb` 变量 / `sb.toString()` / `sb.append(x).toString()`）。
     *
     * 与内容启发共用同一提取逻辑（单一来源）：此前 `sb.toString()` 落入 [extractHqlString] 兜底
     * 返回 null，导致用户「StringBuffer 逐句 append + sb.toString() 传自定义 DAO」的调用不被认领
     * （2026-10-13 用户报障 commonDao.findByQueryMaxNum）。
     *
     * @return Pair(聚合文本, 是否完全静态)；空串或无法聚合返回 null（＝不是 HQL 承载）
     */
    private fun aggregateHqlText(expression: PsiExpression): Pair<String?, Boolean>? {
        val result = SqlStringConcatenator.concatUnwrappingToString(expression) ?: return null
        if (result.sql.isBlank()) return null
        return result.sql to result.complete
    }

    /**
     * 递归收集 PSI 树中所有 PsiLiteralExpression 的字符串值。
     *
     * 用于处理字符串拼接表达式（"..." + "..."）和嵌套拼接。
     *
     * @param element 起始 PSI 元素
     * @return 收集到的字符串列表
     */
    private fun collectStringLiterals(element: PsiElement): List<String> {
        if (element is PsiLiteralExpression) {
            val value = element.value as? String ?: return emptyList()
            return listOf(value)
        }
        return element.children.flatMap { collectStringLiterals(it) }
    }

    // ------------------------------------------------------------------
    // 实体类名提取
    // ------------------------------------------------------------------

    /**
     * 从 HQL 字符串提取实体类名（T-HqlUpdateEntityMap S1 起收敛到共享提取器）。
     *
     * 口径由本类先例的「FROM 优先」统一为语句头优先（UPDATE/DELETE 头先行）：
     * 无 FROM 子句的 UPDATE 同样命中，且 `UPDATE ... SET x = (SELECT ... FROM y)`
     * 不再误命中子查询实体；SELECT / 裸 from 行为不变。
     *
     * @param hql HQL 字符串
     * @return 实体类名；未匹配到时返回 null
     */
    private fun extractEntityClassNameFromHql(hql: String): String? {
        return HqlEntityNameExtractor.extract(hql)
    }

    // ------------------------------------------------------------------
    // 参数提取与解析
    // ------------------------------------------------------------------

    /**
     * 从 HQL 字符串提取命名参数名列表。
     *
     * 匹配 `:paramName` 形式的命名参数（排除 `::` 运算符）。
     *
     * @param hql HQL 字符串
     * @return 参数名列表（去重，保持出现顺序）
     */
    private fun extractNamedParams(hql: String): List<String> {
        return NAMED_PARAM_PATTERN.findAll(hql)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
    }

    /**
     * 检测方法调用的参数传递方式。
     *
     * 分析 HQL 参数之后的额外参数列表，判断组织形式：
     *  - 字符串与值交替出现 → NAME_VALUE_PAIRS
     *  - 无额外参数 → NONE
     *  - 仅非字符串值（可能为 Map 参数）→ MAP（启发判断）
     *  - 其他 → POSITIONAL
     *
     * @param call 目标方法调用
     * @return 参数传递方式
     */
    private fun detectParamSource(call: PsiMethodCallExpression): ParamSource {
        val args = call.argumentList.expressions
        if (args.size <= 1) return ParamSource.NONE

        val extraParams = args.drop(1)
        return when {
            extraParams.isEmpty() -> ParamSource.NONE
            isNameValuePairs(extraParams) -> ParamSource.NAME_VALUE_PAIRS
            isNameValueArrays(extraParams) -> ParamSource.NAME_VALUE_ARRAYS
            extraParams.size == 1 && extraParams[0] !is PsiLiteralExpression -> ParamSource.MAP
            else -> ParamSource.POSITIONAL
        }
    }

    /**
     * 判断额外参数是否为「名字数组 + 值数组」双数组形式（老式 DAO 常用）。
     *
     * 即 `findByQueryUniqueResult(hql, new String[]{"name1","name2"}, new Object[]{v1, v2})`：
     * 第一个额外参数为字符串数组创建表达式，数组元素全部是字符串字面量（参数名）。
     *
     * @param extraParams HQL 参数之后的额外参数列表
     * @return 是否为名字数组+值数组形式
     */
    private fun isNameValueArrays(extraParams: List<PsiExpression>): Boolean {
        if (extraParams.size < 2) return false
        val namesArg = extraParams[0] as? PsiNewExpression ?: return false
        val elements = namesArg.arrayInitializer?.initializers ?: return false
        if (elements.isEmpty()) return false
        // 名字数组元素必须全部是字符串字面量（参数名），排除 Object[] 等值数组误判
        return elements.all { it is PsiLiteralExpression && (it.value as? String) != null }
    }

    /**
     * 判断额外参数列表是否为 name-value 交替形式。
     *
     * 即：("name1", v1, "name2", v2) 模式——奇数索引参数为字符串字面量。
     *
     * @param extraParams HQL 参数之后的额外参数列表
     * @return 是否为 name-value 交替形式
     */
    private fun isNameValuePairs(extraParams: List<PsiExpression>): Boolean {
        if (extraParams.size < 2) return false
        // 检查偶数索引参数（0, 2, 4...）是否为字符串字面量（参数名）
        for (i in extraParams.indices step 2) {
            val arg = extraParams[i]
            if (arg !is PsiLiteralExpression) return false
            val value = arg.value
            if (value !is String) return false
        }
        return true
    }

    /**
     * 解析 HQL 参数列表。
     *
     * 以 HQL 中提取的 :paramName 为主键，从方法参数中按名匹配值：
     *  - NAME_VALUE_PAIRS：从交替参数中提取 {paramName: valueExpr}
     *  - NAME_VALUE_ARRAYS：名字数组 + 值数组，按名匹配、按索引取值
     *  - MAP：标注参数名，值表达式引用 Map 变量
     *  - POSITIONAL/NONE：仅标注参数名，无值信息
     *
     * @param call 目标方法调用
     * @param hqlParamNames HQL 中提取的参数名列表
     * @return 解析后的 HqlParameter 列表
     */
    private fun resolveParameters(call: PsiMethodCallExpression, hqlParamNames: List<String>): List<HqlParameter> {
        if (hqlParamNames.isEmpty()) return emptyList()

        val paramSource = detectParamSource(call)
        return when (paramSource) {
            ParamSource.NAME_VALUE_PAIRS -> {
                val nameValueMap = extractNameValueMap(call)
                hqlParamNames.map { paramName ->
                    val valueExpr = nameValueMap[paramName] ?: ""
                    HqlParameter(paramName = paramName, valueExpr = valueExpr, isPositional = false)
                }
            }
            ParamSource.NAME_VALUE_ARRAYS -> {
                // 名字数组 + 值数组（老式 DAO）：如 findByQueryUniqueResult(hql,
                // new String[]{"warehouseId","startTime"}, new Object[]{warehouseId, startTime})
                val extraParams = call.argumentList.expressions.drop(1)
                val names = (extraParams.getOrNull(0) as? PsiNewExpression)
                    ?.arrayInitializer?.initializers
                    ?.mapNotNull { (it as? PsiLiteralExpression)?.value as? String }
                    ?: emptyList()
                val valueTexts = (extraParams.getOrNull(1) as? PsiNewExpression)
                    ?.arrayInitializer?.initializers
                    ?.map { it.text }
                    ?: emptyList()
                hqlParamNames.map { paramName ->
                    val index = names.indexOf(paramName)
                    HqlParameter(
                        paramName = paramName,
                        valueExpr = if (index >= 0) valueTexts.getOrNull(index) ?: "" else "",
                        isPositional = false,
                    )
                }
            }
            ParamSource.MAP -> {
                // Map 传参：值表达式引用 Map 变量（第二个参数）
                val mapArg = call.argumentList.expressions.getOrNull(1)
                val mapVarName = when (mapArg) {
                    is PsiReferenceExpression -> mapArg.referenceName ?: mapArg.text
                    else -> mapArg?.text ?: "paramMap"
                }
                hqlParamNames.map { paramName ->
                    HqlParameter(paramName = paramName, valueExpr = "$mapVarName.get(\"$paramName\")", isPositional = false)
                }
            }
            ParamSource.POSITIONAL -> {
                // 位置参数：按索引顺序匹配
                val extraParams = call.argumentList.expressions.drop(1)
                hqlParamNames.mapIndexed { index, paramName ->
                    val valueExpr = extraParams.getOrNull(index)?.text ?: ""
                    HqlParameter(paramName = paramName, valueExpr = valueExpr, isPositional = true)
                }
            }
            ParamSource.NONE -> {
                hqlParamNames.map { paramName ->
                    HqlParameter(paramName = paramName, valueExpr = "", isPositional = false)
                }
            }
        }
    }

    /**
     * 从 name-value 交替参数中提取参数名到值表达式的映射。
     *
     * 格式：("name1", v1, "name2", v2) → {name1: v1.text, name2: v2.text}
     *
     * @param call 目标方法调用
     * @return 参数名到值表达式文本的映射
     */
    private fun extractNameValueMap(call: PsiMethodCallExpression): Map<String, String> {
        val args = call.argumentList.expressions
        if (args.size < 2) return emptyMap()

        val result = mutableMapOf<String, String>()
        val extraParams = args.drop(1)

        for (i in extraParams.indices step 2) {
            val nameArg = extraParams.getOrNull(i) as? PsiLiteralExpression ?: continue
            val paramName = nameArg.value as? String ?: continue
            val valueExpr = extraParams.getOrNull(i + 1)?.text ?: ""
            result[paramName] = valueExpr
        }

        return result
    }
}
