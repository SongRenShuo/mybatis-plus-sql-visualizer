package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.ColumnNameCalibrator
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import com.intellij.openapi.project.Project

/**
 * 嵌入列命名档的**数据源反证**（T-NamingDatasourceFallback / UI-1203-05）。
 *
 * 为什么需要它：命名策略可以由框架代码**编程式**注入（`setImplicitNamingStrategy` 传
 * `ThornNamingStrategyImpl extends ImplicitNamingStrategyJpaCompliantImpl` 这类自研实现），此时
 * 工程内 `pom.xml` / `application*.yml` / `persistence.xml` / `hibernate.cfg.xml` / `orm.xml` 全无
 * 命名配置字样，[HibernateNamingConfigProbe] 必然探测不中，判定落到默认 [EmbeddedColumnNaming.NONE]，
 * 于是 `moveTool.boxNo` 产出 `box_no` 而真库是 `MOVE_TOOL_BOX_NO`——SQL 执行报「列不存在」。
 * 库里的真实列名是唯一真值，故在「探测不中」之后补一档**反证**。
 *
 * 判定顺序（完整四档，见 [EmbeddedColumnNamingResolver]）：
 * **显式设置 > 工程配置探测 > 数据源反证 > 默认 NONE**。
 *
 * 反证规则（只判命名档，不改列名——列名由命名档决定后统一重展平）：
 *  - 对每条嵌入路径 `parent.field` 算两个候选列名：`field`（NONE 口径）与 `parent_field`
 *    （COMPONENT_PATH 口径），**忽略大小写**与库列比较（SQL Server / Oracle 大写列名是常态；
 *    渲染仍按命名档产出小写，与既有口径一致）；
 *  - `field` 不存在且 `parent_field` 存在 ⇒ 判 [EmbeddedColumnNaming.COMPONENT_PATH]，来源
 *    [SOURCE]（`datasource-evidence`）；
 *  - 两者都存在 ⇒ **不猜**，保持 NONE，给「两候选列都在库中」的歧义 warning；
 *  - 两者都不存在 ⇒ 保持 NONE（该路径无证据，交给「未映射」降级链，见 UI-1203-04）；
 *  - 只有部分路径指向前缀形态、部分指向无前缀形态 ⇒ 同样**不猜**（证据自相矛盾），保持 NONE + warning；
 *  - 用户显式设置 NONE（`source = explicit`）时**永不被反证改判**，只在库列与之矛盾时给
 *    「与库列不符」warning——显式设置是用户的明确意志，反证只用于提示。
 *
 * 降级等价（零回归的硬口径）：无绑定数据源 / 数据源未连接 / 表不在库中 / 列集未热 → 一律返回
 * 入参命名档本身（保持 NONE），与「没有这一档」逐字段一致。取数走
 * [ColumnNameCalibrator.realColumnsFor]——即 `ColumnNameCalibrator` 已有的「只读 schema 缓存 +
 * 未命中投递一次后台预热」通路（零遍历、零阻塞），本类**不自建连接逻辑、不阻塞等待**。
 *
 * 缓存（性能红线，预览热路径不得每次查库）：
 *  - **表 → 列集**：[columnCache]，正命中按 [HIT_TTL_MS]、未命中（负缓存）按 [MISS_TTL_MS] 过期；
 *    负缓存必须带 TTL 而不能永久钉死——数据源晚连接后要靠过期恢复；
 *  - **表 + 命名档 → 判定**：[verdictCache]，只缓存**已定判**（改判为 COMPONENT_PATH）的结果，
 *    命中即零查表返回。未定判（歧义 / 无证据 / 无数据源）不缓存——它们的输入是上面那份列集缓存，
 *    重算只是几次集合查找，没有 IO。
 */
object EmbeddedNamingDatasourceFallback {

    /** 反证来源标签（[EmbeddedColumnNamingResolver.NamingResolution.source] 取值之一）。 */
    const val SOURCE = "datasource-evidence"

    /**
     * 一条嵌入路径的两个候选列名（均为 snake 后的**小写**形态，与命名档渲染口径一致）。
     *
     * @param path     实体根起的嵌入段驼峰路径（`moveToolBoxNo`，仅用于提示文案）
     * @param noneName NONE 口径候选（内层字段名，`box_no`）
     * @param pathName COMPONENT_PATH 口径候选（嵌入段并进列名，`move_tool_box_no`）
     */
    data class PathCandidates(val path: String, val noneName: String, val pathName: String)

    /**
     * 反证结论。
     *
     * @param naming           结论命名档（未改判时等于入参）
     * @param source           改判后的来源标签（仅 [changed] 为 true 时非 null）
     * @param changed          是否由反证改判为 [EmbeddedColumnNaming.COMPONENT_PATH]
     * @param evidenceAvailable 是否真拿到了库列集参与判定（false = 无绑定数据源/未热/表名未知）
     * @param warnings         需要冒到面板提示（`TableInfo.degradations`）与日志的提示语
     * @param detail           日志用的一行读数摘要
     */
    data class Outcome(
        val naming: EmbeddedColumnNaming,
        val source: String?,
        val changed: Boolean,
        val evidenceAvailable: Boolean,
        val warnings: List<String>,
        val detail: String,
    )

    /**
     * 从**已解析出的表**重建反证输入（缓存命中路径用，无 PSI 访问）。
     *
     * 只收「命名档相关」的嵌入列：显式名（`@Column(name=…)` / `@AttributeOverride`）不参与反证——
     * 它们的列名不经过命名策略，拿库列去反证它们只会得出错误结论。判据是
     * `columnName == snake(fieldName)`（NONE 口径的兜底形态）；命中该形态说明本列名由命名档产出。
     * 单段路径（`pathName == noneName`）无区分度，跳过。
     */
    fun candidatesOf(table: TableInfo): List<PathCandidates> =
        table.columns.mapNotNull { column ->
            if (!column.embedded) return@mapNotNull null
            val path = column.embeddedPath?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val noneName = NamingStrategy.hibernateSnakeCase(column.fieldName)
            if (column.columnName != noneName) return@mapNotNull null
            val pathName = NamingStrategy.hibernateSnakeCase(path)
            if (pathName == noneName) return@mapNotNull null
            PathCandidates(path, noneName, pathName)
        }

    /**
     * 生产入口：取列集（缓存 + 预热）+ 判定（缓存），返回结论。
     *
     * @param project    宿主工程（数据源按项目配置）；null 时取不到列集，直接保持 NONE
     * @param tableName  宿主表名（实体 `@Table(name)` 或推断名）；null/空 → 不反证
     * @param candidates 嵌入路径候选（[candidatesOf] 或展平现场构造）
     * @param current    当前已判定的命名档（非 NONE 直接原样返回——没有可反证的东西）
     * @param explicit   是否来自用户显式设置（true 时判定被锁定为 NONE，只出提示不改判）
     */
    fun evaluate(
        project: Project?,
        tableName: String?,
        candidates: Collection<PathCandidates>,
        current: EmbeddedColumnNaming,
        explicit: Boolean,
    ): Outcome {
        if (current != EmbeddedColumnNaming.NONE) {
            return unchanged(current, "naming=$current 非无前缀档，不做反证")
        }
        if (candidates.isEmpty()) return unchanged(current, "无命名档相关的嵌入列")
        if (tableName.isNullOrBlank()) return unchanged(current, "表名未知，不做反证")
        val verdictKey = cacheKey(project, tableName) + "|" + current.name + "|" + explicit
        verdictCache[verdictKey]?.let { return it.copy(detail = it.detail + "（判定缓存命中）") }
        val realColumns = columnsFor(project, tableName)
            ?: return unchanged(current, "无绑定数据源 / 列集未热（table=$tableName）")
        val outcome = decide(tableName, candidates, current, explicit, realColumns)
        if (outcome.changed) putBounded(verdictCache, verdictKey, outcome, MAX_VERDICTS)
        return outcome
    }

    /**
     * 纯判定核心（无 IO、无缓存）：列集 → 结论。单测直测这一层。
     *
     * 判定细则见类 KDoc 的「反证规则」；大小写一律忽略（`lowercase()` 后比集合）。
     */
    internal fun decide(
        tableName: String,
        candidates: Collection<PathCandidates>,
        current: EmbeddedColumnNaming,
        explicit: Boolean,
        realColumns: Set<String>,
    ): Outcome {
        if (current != EmbeddedColumnNaming.NONE) {
            return Outcome(current, null, false, true, emptyList(), "naming=$current 非无前缀档，不做反证")
        }
        val known = realColumns.mapTo(HashSet(realColumns.size)) { it.lowercase() }
        // 逐路径归类：只有前缀形态 / 只有无前缀形态 / 两者都有 / 两者都无
        val prefixOnly = ArrayList<PathCandidates>()
        val bothPresent = ArrayList<PathCandidates>()
        var bareOnly = 0
        for (candidate in candidates) {
            if (candidate.noneName.isBlank() || candidate.pathName.isBlank()) continue
            // 单段路径两候选同形，没有区分度（口径见 [candidatesOf]）
            if (candidate.noneName.equals(candidate.pathName, ignoreCase = true)) continue
            val bare = candidate.noneName.lowercase() in known
            val prefixed = candidate.pathName.lowercase() in known
            when {
                prefixed && !bare -> prefixOnly += candidate
                bare && !prefixed -> bareOnly++
                bare && prefixed -> bothPresent += candidate
                else -> Unit
            }
        }
        val detail = "table=$tableName 前缀形态=${prefixOnly.size} 无前缀形态=$bareOnly " +
            "两者都在=${bothPresent.size} 无证据=${candidates.size - prefixOnly.size - bareOnly - bothPresent.size}"

        // 显式设置优先（硬规则）：反证绝不改判，只在库列与之矛盾时提示
        if (explicit) {
            val warnings = if (prefixOnly.isNotEmpty()) listOf(mismatchWarning(tableName, prefixOnly)) else emptyList()
            return Outcome(EmbeddedColumnNaming.NONE, null, false, true, warnings, "显式设置锁定 NONE；$detail")
        }
        // 两候选列都在库中：不猜（真库两种命名都成立，任何选择都可能错）
        if (bothPresent.isNotEmpty()) {
            return Outcome(
                EmbeddedColumnNaming.NONE, null, false, true,
                listOf(ambiguityWarning(tableName, bothPresent)), detail,
            )
        }
        // 证据自相矛盾（部分路径指前缀、部分指无前缀）：同样不猜
        if (prefixOnly.isNotEmpty() && bareOnly > 0) {
            return Outcome(
                EmbeddedColumnNaming.NONE, null, false, true,
                listOf(conflictWarning(tableName)), detail,
            )
        }
        if (prefixOnly.isNotEmpty()) {
            return Outcome(
                EmbeddedColumnNaming.COMPONENT_PATH, SOURCE, true, true,
                listOf(evidenceNote(tableName, prefixOnly)), detail,
            )
        }
        // 两者都不存在：无证据，保持 NONE（交给「未映射」降级链，见 UI-1203-04）
        return Outcome(EmbeddedColumnNaming.NONE, null, false, true, emptyList(), detail)
    }

    private fun unchanged(naming: EmbeddedColumnNaming, detail: String): Outcome =
        Outcome(naming, null, false, false, emptyList(), detail)

    private fun ambiguityWarning(tableName: String, both: List<PathCandidates>): String {
        val sample = both.first()
        val more = if (both.size > 1) " 等 ${both.size} 条路径" else ""
        return "嵌入列命名档无法确定（两候选列都在库中）：表 $tableName 的 ${sample.path} 同时存在 " +
            "${sample.noneName} / ${sample.pathName}$more，按无前缀继续；如需纠正请在设置「嵌入列命名」显式指定"
    }

    private fun conflictWarning(tableName: String): String =
        "嵌入列命名档无法确定（库列证据互相矛盾）：表 $tableName 的部分嵌入列只有前缀形态、部分只有无前缀形态，" +
            "按无前缀继续；如需纠正请在设置「嵌入列命名」显式指定"

    /**
     * 改判提示（面板展示）：正向结论也留一句带 [SOURCE] 标签的说明，用户核对「列名为什么变了」时
     * 不必翻日志——「库列反证」与「工程配置探测」在面板上必须可区分。
     */
    private fun evidenceNote(tableName: String, prefixOnly: List<PathCandidates>): String {
        val sample = prefixOnly.first()
        val more = if (prefixOnly.size > 1) " 等 ${prefixOnly.size} 条路径" else ""
        return "嵌入列命名档=组件路径（来源 $SOURCE）：表 $tableName 的 ${sample.path} 库中只有 " +
            "${sample.pathName}（无 ${sample.noneName}）$more"
    }

    private fun mismatchWarning(tableName: String, prefixOnly: List<PathCandidates>): String {
        val sample = prefixOnly.first()
        val more = if (prefixOnly.size > 1) " 等 ${prefixOnly.size} 条路径" else ""
        return "嵌入列命名档与库列不符：表 $tableName 的 ${sample.path} 只有 ${sample.pathName}" +
            "（无 ${sample.noneName}）$more，当前按显式设置使用无前缀，生成的 SQL 可能报列不存在"
    }

    // ------------------------------------------------------------------
    // 取数（复用 ColumnNameCalibrator 的只读缓存 + 预热通路）与缓存
    // ------------------------------------------------------------------

    /**
     * 表 → 列集（带 TTL 的两级缓存）。null = 取不到（无绑定数据源 / 未热 / 表不在库中）。
     *
     * 正命中缓存 [HIT_TTL_MS]、未命中缓存 [MISS_TTL_MS]：后者必须有 TTL，否则数据源晚连接后
     * 该表会被永久判成「没有列」，反证再也恢复不了。
     */
    private fun columnsFor(project: Project?, tableName: String): Set<String>? {
        val key = cacheKey(project, tableName)
        val now = System.currentTimeMillis()
        columnCache[key]?.let { cached ->
            val ttl = if (cached.names == null) MISS_TTL_MS else HIT_TTL_MS
            if (now - cached.at <= ttl) return cached.names
            synchronized(columnCache) { columnCache.remove(key) }
        }
        // 取数走既有通路：只读 schema 缓存（零遍历），未命中只投递一次后台预热、本次不等
        val real = runCatching { ColumnNameCalibrator.realColumnsFor(project, tableName) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        putBounded(columnCache, key, CachedColumns(real, now), MAX_TABLES)
        return real
    }

    private fun cacheKey(project: Project?, tableName: String): String {
        val projectKey = runCatching { project?.locationHash }.getOrNull() ?: ""
        return "$projectKey|$tableName"
    }

    private fun <V> putBounded(map: MutableMap<String, V>, key: String, value: V, max: Int) {
        synchronized(map) {
            if (map.size >= max && !map.containsKey(key)) map.keys.firstOrNull()?.let { map.remove(it) }
            map[key] = value
        }
    }

    /** 表 → 列集缓存条目；[names] 为 null 表示「取不到」（负缓存，带 TTL）。 */
    private data class CachedColumns(val names: Set<String>?, val at: Long)

    /** 表 → 列集（插入序 LinkedHashMap，溢出淘汰最旧一条；容量见 [MAX_TABLES]）。 */
    private val columnCache =
        java.util.Collections.synchronizedMap(LinkedHashMap<String, CachedColumns>())

    /** 表 + 命名档 → 已定判结论（只存改判为 COMPONENT_PATH 的结果）。 */
    private val verdictCache = java.util.Collections.synchronizedMap(LinkedHashMap<String, Outcome>())

    /** 列集正命中缓存时长（毫秒）：DDL 变更口径由 DatabaseSchemaResolver 自己的缓存失效负责。 */
    internal const val HIT_TTL_MS = 60_000L

    /** 列集负命中（取不到）缓存时长（毫秒）：给数据源晚连接留恢复窗口，又不让每次预览都枚举数据源。 */
    internal const val MISS_TTL_MS = 2_000L

    /** 列集缓存容量上界（溢出淘汰最旧一条）。 */
    internal const val MAX_TABLES = 256

    /** 判定缓存容量上界（溢出淘汰最旧一条）。 */
    internal const val MAX_VERDICTS = 256

    /** 清空全部缓存（用例间隔离 / 诊断重置；生产不调）。 */
    internal fun resetCacheForTest() {
        synchronized(columnCache) { columnCache.clear() }
        synchronized(verdictCache) { verdictCache.clear() }
    }

    /** 当前缓存条目数（测试读数用）：列集 / 判定。 */
    internal fun cacheSizesForTest(): Pair<Int, Int> = columnCache.size to verdictCache.size
}
