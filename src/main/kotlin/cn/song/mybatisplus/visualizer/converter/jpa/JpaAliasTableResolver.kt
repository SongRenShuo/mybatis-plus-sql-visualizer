package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.openapi.project.Project
import cn.song.mybatisplus.visualizer.psi.jpa.EntityAliasSweep
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement

/** 仅恢复普通 PSI 读取失败；取消与 VM/链接错误必须穿透转换管道。 */
internal inline fun <T> recoverJpaPsi(block: () -> T): T? = try {
    block()
} catch (cancelled: ProcessCanceledException) {
    throw cancelled
} catch (failure: Exception) {
    if (failure is com.intellij.openapi.diagnostic.ControlFlowException) throw failure
    null
}

/** 单次转换内共享解析结果；context 始终是查询宿主，不能换成已找到的实体文件。 */
internal class JpaQueryEntityLookup(private val project: Project?, private val context: PsiElement?) {
    private val classes = HashMap<String, PsiClass?>()
    private val tables = HashMap<String, TableInfo?>()

    fun resolveClass(name: String): PsiClass? {
        if (!classes.containsKey(name)) {
            classes[name] = recoverJpaPsi {
                project?.let { EntityAliasSweep.resolve(it, name, context).psiClass }
            }
        }
        return classes[name]
    }

    fun resolveTable(name: String): TableInfo? {
        if (!tables.containsKey(name)) {
            tables[name] = recoverJpaPsi { resolveClass(name)?.let { JpaEntityResolver().resolve(it) } }
        }
        return tables[name]
    }

    companion object {
        /**
         * 根实体名——**委托共享提取器** [cn.song.mybatisplus.visualizer.psi.jpa.HqlEntityNameExtractor.extract]
         * （T-EntityNameScope 收口）。
         *
         * 此前预览（[HqlEntityNameExtractor]）与转换链各有一套算法，对同一句 HQL 可能给出**不同**的根实体；
         * 而预览先产出的非空 TableInfo 会被转换链优先采用，于是弱提取压过强提取
         * （实测反例 `select (select max(d.id) from Detail d) from Inventory i`：预览认 `Detail`、
         * 转换链认 `Inventory`，最终按 `Detail` 渲染）。现生产只有一处实现。
         */
        fun rootEntity(sql: String): String? =
            cn.song.mybatisplus.visualizer.psi.jpa.HqlEntityNameExtractor.extract(sql)
    }
}

/**
 * 子句关键字表（沿用 [JpaJoinRewriter.normalizeAlias] 的口径，补 JOIN 族与集合运算词）。
 * O-71 T-01 起由 [JpaAliasPropertyMapper] 共用（裸词替换的排除表之一），故提为文件顶层。
 * T-JpaCommaFromJoin 起 [JpaFromClauseParser] 也共用它（表引用位的实体名与别名排除表）——
 * 「哪个词是子句关键字」必须全仓只有一份，否则解析器与映射器的口径会分叉。
 */
internal val CLAUSE_KEYWORDS = setOf(
    "ON", "WHERE", "SET", "GROUP", "ORDER", "HAVING", "INNER", "LEFT",
    "RIGHT", "OUTER", "CROSS", "FULL", "JOIN", "FETCH", "AS", "UNION", "WITH",
    "BY", "AND", "OR", "NOT", "IN", "IS", "NULL", "EXISTS", "BETWEEN", "LIKE",
    "SELECT", "FROM", "DELETE", "UPDATE", "INSERT", "INTO", "VALUES", "NEW",
    "DISTINCT", "LIMIT", "OFFSET", "USING", "ASC", "DESC", "CASE", "WHEN", "THEN", "ELSE", "END",
)

/**
 * HQL/JPQL 别名作用域解析产物（O-57）。
 *
 * @param byAlias 别名（以及无别名表的实体名/表名自身）→ 该实体的表信息；属性映射按限定符分派到它。
 * @param knownQualifiers FROM/JOIN 中出现过的全部限定符（别名、实体名、表名；**含解析失败者**）。
 *        与 [byAlias] 分开是因为两者语义不同：前者回答「这个限定符属于哪张表」，
 *        后者回答「这个限定符在 FROM/JOIN 里出现过吗」——ON 未映射诊断只该对「根本没出现过」
 *        的限定符报警，对「出现过但实体解析不出」保持沉默（那属于已知降级，不是异常）。
 * @param entityTableNames 实体标识符 → 真实表名；供 [JpaFromEntityMapper] 复用，免二次 PSI 检索。
 */
internal data class JpaAliasScope(
    val byAlias: Map<String, TableInfo>,
    val knownQualifiers: Set<String>,
    val entityTableNames: Map<String, String>,
) {
    companion object {
        /** 空作用域：属性映射回落「只看根实体列清单」的历史行为。 */
        val EMPTY = JpaAliasScope(emptyMap(), emptySet(), emptyMap())
    }
}

/**
 * HQL/JPQL 别名作用域解析器（O-57）。
 *
 * 缺陷背景：属性→列名映射原先只遍历**根实体**列清单、且替换正则不带别名限定，于是
 * `join WmsPickTicketDetail detail on detail.pickTicketId = ...` 里的 `detail.pickTicketId`
 * 永远映射不到列名（真列是 `pick_ticket_id`），预览 SQL 复制出去执行报 `Unknown column`。
 * 副表实体的 [TableInfo] 其实已经算过一次（[JpaFromEntityMapper] 里的
 * `JpaEntityResolver().resolve`），只是当时只取了 `tableName` 就把列清单丢掉了。
 *
 * 本解析器把「FROM/JOIN 别名 → 该实体的 [TableInfo]」补上，供两条转换链按作用域分派属性映射。
 *
 * **扫描时点（关键）**：必须在实体名 → 表名替换**之前**——那时 FROM/JOIN 后面的实体标识符还在
 * SQL 里，一旦替换成小写表名，PSI 短名检索就不再命中。同时必须在 [JpaJoinRewriter] 的 JOIN
 * 改写**之后**，否则改写新增的副表别名（`JOIN u.rel r` → `INNER JOIN t_target r ON ...`）看不到。
 *
 * **解析失败静默跳过**：不抛异常、不按命名策略盲猜列名（猜错列名比保留属性名更误导，沿用
 * [JpaFromEntityMapper] 的既有原则）。已声明但未解析出的别名保持属性原文，不借根表列填补；
 * 未声明限定符及嵌入路径仍保留历史根表回退。明确绑定的根表别名正常映射。
 * [JpaAliasPropertyMapper] 的正则仍须**容忍限定符与点号之间的空白**
 * （`u .code` 这类合法写法改前会被旧实现替换，正则若要求紧邻就会漏掉，见该对象 KDoc）。
 *
 * **已接受的边界**：关联路径 JOIN（`JOIN 根别名.关联属性 副表别名`）的副表别名解析不出来——
 * 扫描时点 JOIN 后面跟的是根别名（`pickTicket`）而非实体名；即便在 [JpaJoinRewriter] 改写之后
 * 扫描，看到的也只是改写产物里的表名（如 `t_department`），按短名检索不到实体类，同样走
 * 未映射兜底（= 与改前行为一致）。`where d.createdTime = ...` 这类关联路径副表属性仍不映射。
 *
 * T-JpaCommaFromJoin 起，**逗号分隔的 FROM 列表**（`from A a, B b`，HQL 隐式内连接）不再是边界：
 * 表引用改由共享解析器 [JpaFromClauseParser] 统一给出（FROM 区段的逗号项 + 全 SQL 的
 * `FROM|JOIN` 项），副表别名因此进入 [JpaAliasScope.byAlias]、实体名进入
 * [JpaAliasScope.entityTableNames]。副表实体解析不出时别名仍在 [JpaAliasScope.knownQualifiers]，
 * 属性走「降级不借用根表」而非静默借用根表列清单。仍不解析的形态：派生表
 * `from (select ...) x`、`LATERAL` / `CROSS APPLY`、以及上面那条关联路径 JOIN。
 */
internal object JpaAliasTableResolver {

    /**
     * 生产入口：按实体短名经 PSI 检索实体类后解析表信息。
     *
     * @param sql 已过参数替换与 JOIN 改写、**尚未做实体名→表名替换**的 SQL
     * @param table 根实体表信息（调用方已解析，直接绑定其别名，免重复 PSI）
     * @param project 项目；null 时全部副表别名解析不出（回落既有根实体列清单行为）
     */
    fun resolveAliases(
        sql: String,
        table: TableInfo,
        project: Project?,
        context: PsiElement? = null,
    ): JpaAliasScope {
        return resolveAliases(sql, table) { entityName ->
            recoverJpaPsi {
                project?.let { EntityAliasSweep.resolve(it, entityName, context).psiClass }
                    ?.let { JpaEntityResolver().resolve(it) }
            }
        }
    }

    /**
     * 解析函数注入形态（调用方已有 PsiClass / 解析缓存时直入，免按名检索；
     * LightPlatform 测试环境无需依赖索引）。
     *
     * [resolveEntity] 收到 FROM/JOIN 中的实体标识符（简单名），返回其表信息；
     * 返回 null 表示无元数据（该别名走未映射兜底）。
     */
    internal fun resolveAliases(
        sql: String,
        table: TableInfo,
        resolveEntity: (String) -> TableInfo?,
    ): JpaAliasScope {
        val byAlias = LinkedHashMap<String, TableInfo>()
        val knownQualifiers = LinkedHashSet<String>()
        val entityTableNames = LinkedHashMap<String, String>()
        // 同一实体名只解析一次（PSI 检索 + 注解遍历都不便宜）
        val memo = HashMap<String, TableInfo?>()

        if (table.entityClassName.isNotBlank() && JpaQueryEntityLookup.rootEntity(sql) == table.entityClassName) {
            memo[table.entityClassName] = table
            registerTableName(entityTableNames, table.entityClassName, table.tableName)
        }

        // T-JpaCommaFromJoin：表引用改由共享解析器给出——FROM 区段的**逗号项**（`from A a, B b`）
        // 与全 SQL 的 `FROM|JOIN` 项一并登记，副表别名/实体名/表名因此全部进作用域
        for (ref in JpaFromClauseParser.parse(sql)) {
            val rawEntity = ref.entityName
            if (rawEntity.uppercase() in CLAUSE_KEYWORDS) continue
            val entity = rawEntity.substringAfterLast('.')
            val alias = ref.alias

            // FQN 不可截成简单名后命中根表缓存：两个模块可声明同名实体。
            if (!memo.containsKey(rawEntity)) {
                memo[rawEntity] = recoverJpaPsi { resolveEntity(rawEntity) }
            }
            val info = memo[rawEntity]
            if (info != null) registerTableName(entityTableNames, rawEntity, info.tableName)

            // 登记限定符（含解析失败者）：ON 诊断据此区分「没出现过」与「出现过但解析不出」
            alias?.let { knownQualifiers.add(it) }
            knownQualifiers.add(entity)
            if (info != null && info.tableName.isNotBlank()) knownQualifiers.add(info.tableName)

            if (info == null) continue
            // 有别名按别名绑定；无别名（或别名与实体名混用）用实体名/表名自身作键，
            // 覆盖 `from Entity where Entity.col` 与 `from 表名 where 表名.col` 两种限定写法
            alias?.let { putIfAbsent(byAlias, it, info) }
            putIfAbsent(byAlias, entity, info)
            if (info.tableName.isNotBlank()) putIfAbsent(byAlias, info.tableName, info)
        }

        return JpaAliasScope(byAlias, knownQualifiers, entityTableNames)
    }

    private fun registerTableName(target: MutableMap<String, String>, entity: String, tableName: String) {
        if (tableName.isNotBlank() && tableName != "unknown_table") target[entity] = tableName
    }

    /** 先到先得：同一键（别名/实体名/表名撞名）以最先登记的绑定为准，避免后出现的覆盖已用绑定。 */
    private fun putIfAbsent(target: MutableMap<String, TableInfo>, key: String, value: TableInfo) {
        if (!target.containsKey(key)) target[key] = value
    }
}

/**
 * 别名作用域属性映射（O-57 T-01/T-02/T-06 的替换核心；O-71 T-01/T-02 扩展）。
 *
 * 放在本文件而非两个转换器内，是因为 [HqlConverter] 与 [JpqlConverter] 必须逐字一致——
 * 逻辑只有一份才谈得上「两条链行为一致」。
 *
 * 点号路径单遍扫描：每个 `限定符.中间段.属性` 命中时按限定符分派到已解析别名；未命中
 * （裸限定符 / 别名解析不出实体）回落根实体列清单。O-71 起该回落不再「原样透传」：
 * 限定符位是嵌入段（`updateInfo.beDelete`）时剥离，裸属性（无点号的独立词）按根实体列
 * 清单精确映射——**契约变更**：O-57 以「只收窄不丢失」为由保守排除裸属性（正则要求带
 * 点号），实测证明该排除使无别名/漏写前缀的 HQL 的 WHERE/SELECT 投影永不映射，产物必为
 * 无效 SQL，故推翻。O-57 的既有红线（不产生「原本会被替换、现在不替换」的回归）仍然成立：
 * 本次只新增替换面，点号路径的行为逐字未变。
 *
 * **UI-1203-04（P0：条件不许静默消失）**：解析不出列时**不删条件、也不往 SQL 里插注解**，
 * 而是把降级交给 [PropertyMapping.degradations]（面板 warning）。匹配改为两段式
 * （先属性路径 → 列元数据，列名只用于渲染），命名档判错最多列名不对，条件不会消失。
 */
internal object JpaAliasPropertyMapper {

    /**
     * 单引号字符串字面量（本仓唯一一份口径，属性映射/ON 诊断/[JpqlConverter] 子查询检测共用）。
     *
     * 标准 `''` 转义天然切成相邻两段（`'it''s b.c'` → `'it'` + `'s b.c'`），
     * 内层路径同样落在字面量分支里被保护。
     */
    internal val STRING_LITERAL = Regex("'[^']*'")

    /** 属性路径分支的 pattern 文本（[PROPERTY_OR_LITERAL] 与诊断扫描共用的唯一来源）。 */
    private const val PROPERTY_PATTERN =
        "\\b([a-zA-Z_][a-zA-Z0-9_]*)(\\s*\\.\\s*)" +
            "((?:[a-zA-Z_][a-zA-Z0-9_]*\\s*\\.\\s*)*)([a-zA-Z_][a-zA-Z0-9_]*)\\b"

    /**
     * 「字符串字面量 | 限定符.属性」单遍交替。
     *
     * 字面量分支**在前且不带捕获组**，命中即原样返回——引号内的 `x.createdTime`
     * 永远不被当属性路径改写（`where z.remark like '% x .createdTime %'` 必须逐字不变）。
     * 需要「抹平→还原」两段式，也就不会改写字面量内容。
     *
     * 未闭合单引号（`where x = 'abc` 到语句末尾）时字面量分支匹配不上，扫描继续向后，
     * 其后的合法属性照常映射——避让字面量不得顺手吞掉正常映射。
     *
     * 捕获组（只属于属性分支）：1 限定符 | 2 空白+点号 | 3 中间段（每段自带其后的空白+点号）| 4 属性名。
     * 限定符与点号之间的空白允许且**原样保留**（`u .code` / `u\n.code` 是合法写法，
     * 不容忍就会从「旧实现会替换」变成「不替换」，即回归）；中间段同样允许并保留空白。
     * 中间段本身按**解析出的列**的 `embeddedParent` 决定去留（见 [renderColumn]）：
     * `@Embedded` 展平列的路径要去掉嵌入段（`pickTicket.updateInfo.createdTime` → `pickTicket.created_time`），
     * 其余情况原样保留。
     */
    private val PROPERTY_OR_LITERAL = Regex("${STRING_LITERAL.pattern}|${PROPERTY_PATTERN}")

    /**
     * O-71 T-01：裸标识符分支（无点号路径的独立词）——「字面量 | 完整点号路径 | 裸词」交替。
     * 前两项不带捕获组，防止本轮重新处理限定属性、绕过上轮作用域判定。词后紧跟 `(` 的负前瞻排除
     * 函数调用（`count(1)` / `count (1)` 均覆盖）。
     */
    private val BARE_WORD_OR_LITERAL = Regex(
        "${STRING_LITERAL.pattern}|" +
            "\\b[a-zA-Z_][a-zA-Z0-9_]*(?:\\s*\\.\\s*[a-zA-Z_][a-zA-Z0-9_]*)+\\b|" +
            "\\b([a-zA-Z_][a-zA-Z0-9_]*)\\b(?!\\s*\\()",
    )

    /**
     * T-01 裸词替换的补充排除表：布尔/常量字面量与 HQL 特有操作词（子句关键字见文件顶层的
     * [CLAUSE_KEYWORDS]；函数调用已由负前瞻排除）。`OF` 是给 `MEMBER OF` 降级注释里残留词的
     * 双保险——该注释在本映射之前生成，其内的英文词不参与裸词替换。
     */
    private val BARE_WORD_EXCLUDED =
        setOf("TRUE", "FALSE", "EMPTY", "MEMBER", "ESCAPE", "SOME", "ANY", "ALL", "OF")

    /**
     * `ON <条件>` 区域：到下一个子句关键字为止（跨行，`.*?` 配 DOT_MATCHES_ALL）。
     *
     * 整体 `(?i)`——大小写不敏感必须覆盖**前瞻里的子句关键字**，否则小写 HQL（常态）下
     * 区域不停在 `join`/`where`，会一路扫到语句末尾：既点名根本不在 ON 里的限定符，
     * 又会把后续子句里的点号字符串字面量误判成 `限定符.属性`。
     */
    private val ON_CLAUSE = Regex(
        "(?i)\\bON\\s(.*?)(?=\\s*\\b(?:WHERE|GROUP\\s+BY|ORDER\\s+BY|HAVING|UNION|LIMIT|" +
            "LEFT|RIGHT|INNER|OUTER|CROSS|FULL|JOIN|ON)\\b|$)",
        RegexOption.DOT_MATCHES_ALL,
    )

    /**
     * 面板可见降级的标记词（UI-1203-04 P0-A）。**只**出现在 `degradations`/warning 文案里，
     * 绝不写进 SQL——见 [PropertyMapping] 的红线说明。
     */
    internal const val UNMAPPED_MARKER = "未映射: "

    /** 「属性路径是真实属性、但列元数据缺失」的标记词（命名档可能判错，列名待核对）。 */
    internal const val NAMING_DOUBT_MARKER = "列名存疑: "

    /** 点号两侧空白抹平（降级文案里的路径按 `a.b.c` 书写，便于阅读与反解）。 */
    private val DOT_SPACES = Regex("\\s*\\.\\s*")

    /**
     * 属性映射产物：SQL + 可见降级清单（UI-1203-04 P0-A）。
     *
     * **红线（上一版被退回的直接原因）**：降级信息一律走面板（`PreviewResult.warning` /
     * `degradations`），**不得**以 SQL 注释形式插进产物。上一版把注解贴在表达式中间
     * （`WHERE inv.nope.x <注解> = ?`），产物成了非法 SQL，`HqlConverterAssociationTest` 等
     * 30 例既有断言全红。本数据类存在的意义就是：降级与 SQL 彻底分家，
     * [PropertyMapping.sql] 的字节由映射规则单独决定。
     */
    internal data class PropertyMapping(val sql: String, val degradations: List<String>)

    /**
     * 把 `限定符.属性` 映射为 `限定符.列名`，再对裸属性做同口径映射（O-71 T-01）。
     *
     * 该重载丢弃降级清单（既有调用方与测试的稳定入口）；需要面板可见降级的调用方
     * （[HqlConverter] / [JpqlConverter]）用 [mapPropertiesWithDegradations]。
     *
     * @param sql 已完成实体名→表名映射的 SQL（限定符是别名，不受实体名替换影响）
     * @param rootTable 根实体表信息（未映射别名的兜底来源，也是裸词映射的唯一来源）
     * @param scope 别名作用域（见 [JpaAliasTableResolver]）
     */
    fun mapProperties(sql: String, rootTable: TableInfo, scope: JpaAliasScope): String =
        mapPropertiesWithDegradations(sql, rootTable, scope).sql

    /**
     * 同 [mapProperties]，额外收集**面板可见降级**（UI-1203-04 P0-A：条件不许静默消失）。
     *
     * 三条契约（本对象逐条钉住，`EmbeddedPathNoSilentDropTest` 覆盖）：
     *  1. **不删条件**：任何路径解析不出列，SQL 里保留原文（原路径文本 / 插件认为的列名），
     *     降级进清单——绝不像上一版那样把注解塞进表达式、也绝不把条件整段丢掉；
     *  2. **两段式匹配**：先「属性路径 → 列元数据」（`embeddedPath` 全路径 /
     *     `embeddedParent` + `fieldName` / 普通 `fieldName`），列名只用于渲染——
     *     命名档判错最多列名不对，不会让条件消失；同名字段分属两个嵌入对象时各归各列；
     *  3. **既有产物逐字不变**：命中列元数据且属性名与列名同名的路径一律不改写，
     *     中间段去留仍按列自身的 `embeddedParent` 判定（与改前逐字一致）。
     */
    internal fun mapPropertiesWithDegradations(
        sql: String,
        rootTable: TableInfo,
        scope: JpaAliasScope,
    ): PropertyMapping {
        val degradations = LinkedHashSet<String>()
        val mapped = PROPERTY_OR_LITERAL.replace(sql) { match ->
            mapPropertyPath(match, rootTable, scope, degradations)
        }
        return PropertyMapping(
            sql = appendUnmappedOnHint(mapBareProperties(mapped, rootTable, scope), scope),
            degradations = degradations.toList(),
        )
    }

    /** 单个 `限定符.中间段.属性` 的映射（解析不出列时只记降级，SQL 保留原文）。 */
    private fun mapPropertyPath(
        match: MatchResult,
        rootTable: TableInfo,
        scope: JpaAliasScope,
        degradations: MutableSet<String>,
    ): String {
        // 字面量分支（无捕获组）→ 原样返回：引号内的路径不是属性引用
        if (match.groupValues[1].isEmpty()) return match.value
        val qualifier = match.groupValues[1]
        val dot = match.groupValues[2]
        val middle = match.groupValues[3]
        val field = match.groupValues[4]
        val owner = scope.byAlias[qualifier]
        val rawPath = (qualifier + "." + middle + field).replace(DOT_SPACES, ".")
        // 已声明却解析失败（含歧义）的副表不能借用根表列；未知限定符/嵌入路径仍沿用旧契约。
        // P0-A：原文照旧保留（条件不消失），但不再静默——降级进面板清单。
        if (owner == null && qualifier in scope.knownQualifiers) {
            degradations += unmappedNote(rawPath, "副表实体元数据缺失")
            return match.value
        }
        val table = owner ?: rootTable
        // 列清单整段为空（实体没解析出任何列）时**无从判定**路径是否存在——这种情况由实体级降级
        // （「存在无法解析的实体（列清单未展开）」）统一负责；若在此逐路径报「未映射」，一个
        // 空壳实体会刷出与属性数相同的提示，把真信号淹掉，也让与本次缺陷无关的链路凭空多出警示。
        if (table.columns.isEmpty()) return match.value
        val segments = middleSegments(middle)
        // O-71 T-02：无别名 HQL 下嵌入段可能占限定符位（`updateInfo.beDelete`）——嵌入对象没有
        // 自己的表，产物一律是裸列名（`updateInfo.BE_DELETE` 在 SQL 语义下被当成「库.表」限定）。
        // 判据是「限定符本身是实体的嵌入属性」，据此把限定符并回路径段一起判定。
        val qualifierIsEmbedded = owner == null && isEmbeddedAttribute(table, qualifier)
        val pathSegments = if (qualifierIsEmbedded) listOf(qualifier) + segments else segments
        return when (val resolved = resolveColumn(table, pathSegments, field)) {
            is Resolved.Column -> renderColumn(resolved, qualifier, dot, middle, qualifierIsEmbedded, match.value)
            // 路径**是**真实属性（首段是实体的嵌入对象），只是内层列没展平出来（空壳
            // @Embeddable / 父类不可解析）→ 按命名档 NONE 渲染出插件认为的列名，条件必须保留，
            // 并声明「列名存疑」。这是 P0-B 的落点：命名档错最多列名不对，不会条件消失。
            is Resolved.NamingGuess -> {
                val rendered = if (qualifierIsEmbedded) {
                    resolved.columnName
                } else {
                    "$qualifier$dot${resolved.columnName}"
                }
                degradations += namingDoubtNote(rawPath, resolved.columnName)
                rendered
            }
            // 属性路径确实没有对应属性 → 保留原文（绝不删条件）+ 可见降级
            Resolved.Unmapped -> {
                degradations += unmappedNote(rawPath, "属性路径未命中实体列清单")
                match.value
            }
        }
    }

    /**
     * 命中列元数据时的渲染（与改前逐字一致）。
     *
     * 属性名与列名同名（`id` → `id`）时**一律不改写**——这是既有契约，也是「既有产物逐字不变」
     * 的来源；嵌入段占限定符位时产裸列名（嵌入对象没有自己的表）；列的 `embeddedParent`
     * 命中路径首段时丢掉嵌入段（`pickTicket.updateInfo.createdTime` → `pickTicket.created_time`，
     * 保留 `updateInfo.` 会产出无效 SQL）；其余只换属性名，中间段及其间空白原样拼回。
     */
    private fun renderColumn(
        resolved: Resolved.Column,
        qualifier: String,
        dot: String,
        middle: String,
        qualifierIsEmbedded: Boolean,
        original: String,
    ): String {
        val column = resolved.column
        if (column.fieldName == column.columnName) return original
        return when {
            qualifierIsEmbedded -> column.columnName
            resolved.dropMiddle -> "$qualifier$dot${column.columnName}"
            // 替换产物是列名（小写 snake），不再命中本规则，天然幂等
            else -> "$qualifier$dot$middle${column.columnName}"
        }
    }

    /**
     * 路径解析产物（两段式的第一段）。
     *
     * - [Column]：路径命中了列元数据，列名只用于渲染；[Column.dropMiddle] 表示嵌入段要去掉。
     * - [NamingGuess]：路径**是**真实属性（首段是实体的嵌入对象），但内层列没有展平出来——
     *   按命名档 NONE 渲染出插件认为的列名（[NamingGuess.columnName]），降级里声明列名存疑。
     * - [Unmapped]：路径确实没有对应属性 → 保留原文 + 降级。
     */
    private sealed class Resolved {
        class Column(val column: ColumnInfo, val dropMiddle: Boolean) : Resolved()
        class NamingGuess(val columnName: String) : Resolved()
        object Unmapped : Resolved()
    }

    /**
     * 「属性路径 → [ColumnInfo]」（两段式匹配的核心）。
     *
     * 匹配按**属性路径**做，不靠最终列名反比路径——命名档（`box_no` / `move_tool_box_no` / 大写）
     * 只影响 [ColumnInfo.columnName] 的渲染值，不影响「这条路径属于哪个属性」的判定：
     *  1. [ColumnInfo.embeddedPath] 全路径等值（`moveTool.boxNo` → `moveToolBoxNo`，多级嵌入链同样命中；
     *     两个嵌入对象各有 `createdTime` 时各归各列——改前只按 `fieldName` 取首条，第二个必错）；
     *  2. `embeddedParent` 与路径首段相等且 `fieldName` 相等（手搓 TableInfo 夹具 / 单级嵌入的
     *     等价形态，`embeddedPath` 缺省时兜底）；
     *  3. 普通字段名（既有口径）——中间段去留仍由列自身的 `embeddedParent` 决定，
     *     `pickTicket.unknownMiddle.createdTime` 这类非嵌入中间段**原样保留**（不靠猜测删段）。
     *
     * 列元数据整段缺失（空壳 `@Embeddable`、父类在不可解析的 jar 里）时：首段是实体的嵌入对象
     * ⇒ [Resolved.NamingGuess]（属性存在、列名待核对）；否则 [Resolved.Unmapped]。
     */
    private fun resolveColumn(table: TableInfo, segments: List<String>, field: String): Resolved {
        if (segments.isNotEmpty()) {
            table.columnByEmbeddedPath(embeddedPathOf(segments, field))?.let {
                return Resolved.Column(it, dropMiddle = isFlattenedEmbeddedPath(segments, it))
            }
            val head = segments.first()
            table.columns.firstOrNull { it.embedded && it.embeddedParent == head && it.fieldName == field }?.let {
                return Resolved.Column(it, dropMiddle = true)
            }
        }
        val plain = table.columnByField(field)
        if (plain != null) {
            return Resolved.Column(plain, dropMiddle = isFlattenedEmbeddedPath(segments, plain))
        }
        return if (segments.isNotEmpty() && isEmbeddedAttribute(table, segments.first())) {
            Resolved.NamingGuess(NamingStrategy.hibernateSnakeCase(field))
        } else {
            Resolved.Unmapped
        }
    }

    /**
     * 该路径是否为「嵌入对象路径」——即 [column] 是 [segments] 首个嵌入段的展平列。
     *
     * 只认**首个**段：嵌套 `@Embedded` 展平后列名已按 `@AttributeOverride` 链算准，整条中间段都该丢；
     * 而 `@Embedded` 的字段名记录的是最外层那个字段（见 [ColumnInfo.embeddedParent] 的写入点），
     * 故与首段比较即可。
     *
     * 路径段为空（裸属性 / 普通两段路径）恒为 false；首段与列的 `embeddedParent` 不等时为 false
     * ——即**不丢**中间段，保持既有行为（`pickTicket.unknownMiddle.createdTime` 原样保留）。
     */
    private fun isFlattenedEmbeddedPath(segments: List<String>, column: ColumnInfo): Boolean {
        val parent = column.embeddedParent ?: return false
        if (segments.isEmpty()) return false
        return segments.first() == parent
    }

    /** 路径段 + 属性名 → [ColumnInfo.embeddedPath] 口径的驼峰全路径（`addr` + `zip` + `code` → `addrZipCode`）。 */
    private fun embeddedPathOf(segments: List<String>, field: String): String =
        segments.joinToString("") { it.replaceFirstChar { c -> c.uppercaseChar() } } +
            field.replaceFirstChar { c -> c.uppercaseChar() }

    /** 中间段（`middle` 自带其后的点号）→ 段清单；`moveTool.` → `[moveTool]`，空 → `[]`。 */
    private fun middleSegments(middle: String): List<String> =
        middle.split('.').map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * [name] 是否为实体上的**嵌入对象属性**（`@Embedded` 字段本身，或某个展平列的嵌入父/嵌入路径首段）。
     *
     * 用于两处判定：限定符是否占了嵌入段位（`updateInfo.beDelete`），以及「列元数据缺失时该路径
     * 是否仍是真实属性」（决定 `列名存疑` 还是 `未映射`）。
     */
    private fun isEmbeddedAttribute(table: TableInfo, name: String): Boolean =
        table.columns.any { column ->
            column.embedded && (
                column.fieldName == name ||
                    column.embeddedParent == name ||
                    column.embeddedPath?.startsWith(name) == true
                )
        }

    /** 「未映射」降级文案：点名路径 + 说明条件已保留原文（面板可见，SQL 不变）。 */
    private fun unmappedNote(path: String, reason: String): String =
        "$UNMAPPED_MARKER$path —— $reason，条件已保留原文（请核对 @Column / @Embedded 映射）"

    /** 「列名存疑」降级文案：点名路径与渲染所用列名 + 命名档来源（面板可见，SQL 已按 NONE 渲染）。 */
    private fun namingDoubtNote(path: String, columnName: String): String =
        "$NAMING_DOUBT_MARKER$path → $columnName —— 嵌入列元数据缺失，已按命名档 NONE 渲染，" +
            "执行前请核对真实列名"

    /**
     * O-71 T-01：裸属性（无点号路径的独立词）→ 列名映射。
     *
     * 覆盖两类形态：完全无别名的 HQL（`from WorkstationStatus where stationCode = ...`，用户报障
     * 场景），与有别名但个别属性漏写前缀的混合形态（`where z.createdTime > :t and beAutoZone = true`）。
     * 这两类产物此前原样透传，而 Hibernate 真实生成的列名是大写下划线——透传产物执行必报
     * `Unknown column`，故 O-57 的保守契约（裸属性不替换）被推翻（契约变更登记见类 KDoc）。
     *
     * 替换口径从严（误伤面压到最小）：
     *  - `columnByField` **精确命中**且 `fieldName != columnName` 才替换，不猜命名规则；
     *  - 子句关键字（[CLAUSE_KEYWORDS]）、布尔/常量词（[BARE_WORD_EXCLUDED]）不替换，
     *    词后紧跟 `(` 的（函数调用，`count(1)`）由正则负前瞻排除；
     *  - `scope.knownQualifiers`（FROM/JOIN 出现过的别名、实体名、表名）不替换——防「别名/实体名
     *    恰好撞字段名」的误伤；
     *  - 单引号字面量内不替换（与 [PROPERTY_OR_LITERAL] 同款「字面量分支在前」手法；
     *    未闭合单引号其后裸词照常映射，与点号路径口径一致）；
     *  - 多别名歧义场景沿用根实体列清单（与既有「未命中回落根实体」原则一致，不猜副表）。
     *
     * 替换产物是列名，再次扫描不命中（fieldName 是驼峰、列名是 snake/大写），天然幂等。
     */
    private fun mapBareProperties(sql: String, rootTable: TableInfo, scope: JpaAliasScope): String =
        BARE_WORD_OR_LITERAL.replace(sql) { match ->
            val word = match.groupValues[1]
            // 字面量分支（无捕获组）→ 原样返回：引号内的词不是属性引用
            if (word.isEmpty()) return@replace match.value
            val upper = word.uppercase()
            if (upper in CLAUSE_KEYWORDS || upper in BARE_WORD_EXCLUDED) return@replace match.value
            if (word in scope.knownQualifiers) return@replace match.value
            val column = rootTable.columnByField(word)
            if (column == null || column.fieldName == column.columnName) match.value else column.columnName
        }

    /**
     * 收集文本里的属性路径限定符。
     *
     * 复用 [PROPERTY_OR_LITERAL] 的同一份匹配（过滤掉字面量分支），
     * 因此诊断与属性映射对「引号内的 `a.b` 不是限定符路径」是同一口径，不存在第二套实现。
     */
    private fun propertyQualifiers(text: String): List<String> =
        PROPERTY_OR_LITERAL.findAll(text)
            .filter { it.groupValues[1].isNotEmpty() } // 空 = 命中的是字面量分支
            .map { it.groupValues[1] }
            .toList()

    /**
     * T-06：ON 条件里出现「在 FROM/JOIN 中根本没出现过的限定符」时附一次性注释。
     *
     * 只提升可发现性，不改写属性（§八：不猜列名）；注释附在语句末尾，不改变 SQL 语义。
     * 判定口径刻意保守——「出现过但实体解析不出」不报警（那是已知降级，报警会淹没真实信号）。
     *
     * 只对 SELECT/FROM 语句追加：UPDATE/DELETE 的 HQL 不支持 JOIN ON，本提示对它们无意义，
     * 而尾注一旦落到 UPDATE 上，会让 [JpaUpdateParser] 的 WHERE 解析因尾注释降级为 Raw
     * （条件树渲染退化）。判定在语句类型分派之前完成，故必须在此处显式短路。
     *
     * **不变量（改本文案前必读）**：注释文本内不得出现 `FROM`/`JOIN` 后紧跟空白 + 标识符。
     * 下游 [SelectClauseExpander] 的 joinPattern 与 [JpaFromEntityMapper] 的 ENTITY_REFERENCE
     * 都是纯文本正则、不识别注释，会把它当成 FROM/JOIN 子句或实体名去解析。
     * 现文案写的是 `FROM/JOIN，`——`FROM`/`JOIN` 后紧跟的是 `/` 与全角逗号（非 `\s`），
     * 两个扫描器都不会命中，满足该不变量。
     */
    private fun appendUnmappedOnHint(sql: String, scope: JpaAliasScope): String {
        val head = sql.trimStart().uppercase()
        if (!head.startsWith("SELECT") && !head.startsWith("FROM")) return sql
        val unknown = ON_CLAUSE.findAll(sql)
            .flatMap { propertyQualifiers(it.groupValues[1]) }
            .filter { it !in scope.knownQualifiers }
            .distinct()
            .toList()
        if (unknown.isEmpty()) return sql
        return "$sql /* ON 条件中的 ${unknown.joinToString("、")} 未出现在 FROM/JOIN，其属性未映射，请核对实体注解 */"
    }
}
