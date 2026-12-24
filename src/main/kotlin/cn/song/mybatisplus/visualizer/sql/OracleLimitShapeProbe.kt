package cn.song.mybatisplus.visualizer.sql

import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.search.GlobalSearchScope
import java.lang.ref.WeakReference

/**
 * 只在 Oracle 方言上探测并装上下文——**非 Oracle 走原路，零成本零产物变化**。
 *
 * `OracleDialect` 是 `object`（单例、无 Project），故形态只能从环境读；探测代价（库条目 + 类查询 +
 * 有界配置扫描）只在这一个方言上付一次（且 [OracleLimitShapeProbe] 有缓存）。
 *
 * @param project 当前预览来源工程的 Project；null = 无工程上下文 → 不装（回落 `FETCH`）
 */
internal fun <T> Dialect.withResolvedLimitShape(project: Project?, body: () -> T): T =
    if (this === OracleDialect) {
        OracleLimitShapeContext.withShape(OracleLimitShapeProbe.resolve(project), body)
    } else {
        body()
    }

/**
 * 本方言在 [project] 下的形态判定结果（非 Oracle 恒 [OracleLimitShape.UNKNOWN] → 不包装）。
 *
 * 用于**渲染之外的判定**（如「包装形态下 `?` 的出现序与尾段相反，参数来源要跟着换序」）：
 * 探测结果有缓存，反复取同一工程不重复扫库。
 */
internal fun Dialect.resolvedLimitShape(project: Project?): OracleLimitShape =
    if (this === OracleDialect) OracleLimitShapeProbe.resolve(project) else OracleLimitShape.UNKNOWN

/**
 * Hibernate 大版本 × Oracle 版本探测（计划册 §三-4 / D-2，按**强→弱**链式，任一命中即定档）。
 *
 * ## 三档实况（本轮实施结论，别按「计划写了三档」就当三档都能用）
 *
 * | 档 | 途径 | 本仓实况 |
 * |---|---|---|
 * | ① | 依赖里的 `hibernate-core` 版本 | **已实现**：读 IDE 已解析的库条目名（`Maven: org.hibernate:hibernate-core:5.6.4.Final` / Gradle 同形）。**只认库条目**，不解析 `pom.xml`/`build.gradle` 正文——IDE 解析出的库版本已经是「构建文件坐标」的最终结果，读正文严格更弱（会被注释、属性占位符、`dependencyManagement` 里的版本声明骗）。取不到（无库、非 Maven/Gradle 命名、无版本段）→ 本档未知，继续下一档。 |
 * | ② | `javax.persistence` vs `jakarta.persistence` | **已实现**：`JavaPsiFacade.findClass` 查 `jakarta.persistence.Entity` / `javax.persistence.Entity`（工程 classpath 全范围）。两者都在/都不在 → 本档未知（混搭不猜，照 §三-4 表「不可靠点」）。 |
 * | ③ | 配置里的 `hibernate.dialect` 类名 | **已实现**：`application*` / `bootstrap*` / `persistence.xml` / `hibernate.cfg.xml` 三种写法（点分键、XML 属性、YAML 嵌套块）。**只提供 Oracle 版本维度**（类名带 `Oracle10g` → ≤11g；`Oracle12c` / 裸 `OracleDialect` → ≥12c），判不出 Hibernate 大版本——§三-4 已登记该限制。 |
 *
 * 三档都失败 → [OracleLimitShape.UNKNOWN]（渲染回落 `FETCH` + 既有信息级警示）。
 *
 * ## 缓存
 *
 * 同一 Project 重复预览**不重复扫库**：`ProjectRootModificationTracker` 结构版本（库/模块/文件增删才涨，
 * 打字不涨）+ TTL（[ttlMs]，改已有配置正文这类结构版本看不见的修改靠它兜住）+ 项目身份（弱引用，
 * 不持 Project）。口径照既有 `ProjectDialectEvidence` / `HibernateNamingConfigProbe`。
 */
object OracleLimitShapeProbe {

    /** `hibernate-core` 在库条目名里的版本段（`hibernate-core:5.6.4.Final` / `hibernate-core-5.6.4.Final`）。 */
    private val HIBERNATE_CORE_VERSION = Regex("""hibernate-core[-:]v?(\d+(?:\.\d+)*)""", RegexOption.IGNORE_CASE)

    /** 配置里的点分/等号键（properties、`spring.jpa.properties` 扁平写法、`application.yml` 点分写法）。 */
    private val HIBERNATE_DIALECT_KEY = Regex(
        """(?i)hibernate\.dialect["']?\s*[:=]\s*["']?([A-Za-z0-9_.$]+)""",
    )

    /** `persistence.xml` / `hibernate.cfg.xml` 的属性写法：`<property name="hibernate.dialect" value="…"/>`。 */
    private val HIBERNATE_DIALECT_XML = Regex(
        """(?i)name\s*=\s*["']hibernate\.dialect["'][^>]*?value\s*=\s*["']([A-Za-z0-9_.$]+)["']""",
    )

    /** YAML 嵌套块里的 `hibernate:` 行。 */
    private val HIBERNATE_BLOCK = Regex("""^\s*hibernate\s*:\s*$""")

    /** YAML 嵌套块里的 `dialect: <类名>` 行。 */
    private val DIALECT_LINE = Regex("""^\s*dialect\s*:\s*["']?([A-Za-z0-9_.$]+)""", RegexOption.IGNORE_CASE)

    /** 旧版 Oracle 方言类（8i/9i/10g；Hibernate 没有 11g 方言类，11g 工程配 10g）。 */
    private val LEGACY_ORACLE_DIALECT = Regex("""(?i)\boracle(?:8i|9i|10g)""")

    /** 12c 起的 Oracle 方言类（含裸 `OracleDialect`——6.x 起它即「最低 12c」）。 */
    private val MODERN_ORACLE_DIALECT = Regex("""(?i)\boracle(?:12c|18c|19c|21c|23ai)|dialect\.oracledialect""")

    /** 参与 Oracle 版本维度扫描的 JPA/Hibernate 标准文件（`application*` / `bootstrap*` 另按前缀收）。 */
    private val JPA_CONFIG_FILE_NAMES = listOf("persistence.xml", "hibernate.cfg.xml")

    private val CONFIG_EXTENSIONS = listOf("yml", "yaml", "properties")

    private const val MAX_CONFIG_FILES = 24
    private const val MAX_TEXT_CHARS = 262_144

    private class Slot(
        val project: WeakReference<Project>,
        val stamp: Long,
        val atMs: Long,
        val shape: OracleLimitShape,
    )

    private var slot: Slot? = null

    /** 缓存 TTL（结构版本覆盖不到「改已有配置正文」，靠它兜住；照 `ProjectDialectEvidence` 同口径）。 */
    @Volatile
    internal var ttlMs: Long = 30_000L

    /** 时钟（测试缝）。 */
    @Volatile
    internal var clockMs: () -> Long = { System.currentTimeMillis() }

    /**
     * 真实探测闸（单测默认关闭，语义用例走 [configFilesForTest] / [shapeForTest] 缝）。
     *
     * 为什么连**库条目与类查询**也一起关：单测环境的 classpath 是插件测试自身（平台 jar + 测试依赖），
     * 不是用户工程——放它去读会得到「本仓/平台的」事实，把别人的断言污染成任意档
     * （与 `ProjectDialectEvidence.enabled` 同口径）。探测途径本身由用例显式开闸验证。
     */
    @Volatile
    internal var enabled: Boolean =
        ApplicationManager.getApplication()?.isUnitTestMode != true

    /** 测试缝：配置文件替身（null = 走真实扫描）。 */
    @Volatile
    internal var configFilesForTest: ((Project) -> List<ProjectDialectEvidence.ConfigFile>)? = null

    /**
     * 测试缝：直接指定探测结果（null = 走真实链路）。
     *
     * 用于「形态未知」这一格——单测环境的 classpath 是**插件测试自身**的，不是用户工程，
     * 真实链路可能读到与本仓无关的 `javax/jakarta.persistence`，结论不可控。
     */
    @Volatile
    internal var shapeForTest: ((Project) -> OracleLimitShape?)? = null

    /**
     * 解析工程（更准确说是「本工程已解析的依赖/配置」）的 Oracle 分页形态。
     *
     * @param project 预览来源工程；null / 已释放 → [OracleLimitShape.UNKNOWN]（回落现行为）
     */
    fun resolve(project: Project?): OracleLimitShape {
        if (project == null || project.isDisposed) return OracleLimitShape.UNKNOWN
        val stamp = runCatching { ProjectRootModificationTracker.getInstance(project).modificationCount }.getOrDefault(-1L)
        val now = clockMs()
        slot?.let {
            if (it.project.get() === project && it.stamp == stamp && now - it.atMs in 0 until ttlMs) return it.shape
        }
        val shape = try {
            val forced = shapeForTest?.invoke(project)
            when {
                forced != null -> forced
                !enabled -> OracleLimitShape.UNKNOWN // 单测模式的 classpath 不是用户工程，一律不猜
                else -> computeReadAction<OracleLimitShape, Throwable> { probe(project) }
            }
        } catch (t: Throwable) {
            // BannedApi 口径：fatal（OOM / 类加载失败等）必须重抛，不得吞成「形态未知」
            if (cn.song.mybatisplus.visualizer.util.FatalErrors.isFatal(t)) throw t
            OracleLimitShape.UNKNOWN
        }
        slot = Slot(WeakReference(project), stamp, now, shape)
        return shape
    }

    /** 只有缓存命中才返回（EDT 路径可用：绝不触发扫描）。 */
    fun cachedOrNull(project: Project?): OracleLimitShape? {
        if (project == null) return null
        val cached = slot ?: return null
        if (cached.project.get() !== project) return null
        if (clockMs() - cached.atMs > ttlMs) return null
        return cached.shape
    }

    /** 三档链式探测（调用方已持有读锁）。 */
    private fun probe(project: Project): OracleLimitShape {
        // ① 依赖里的 hibernate-core 版本（最强：直接是编译期坐标）
        val (majorFromLibrary, libraryVersion) = hibernateMajorFromLibraries(project)
        // ② 命名空间（次强；① 命中即不再问）
        val (majorFromNamespace, namespaceNote) = if (majorFromLibrary == null) {
            hibernateMajorFromNamespace(project) to null
        } else {
            null to null
        }
        val major = majorFromLibrary ?: majorFromNamespace
        val majorSource = when {
            majorFromLibrary != null -> LimitShapeSource.HIBERNATE_LIBRARY
            majorFromNamespace != null -> LimitShapeSource.JPA_NAMESPACE
            else -> LimitShapeSource.UNKNOWN
        }
        // ③ 配置里的 hibernate.dialect（只给 Oracle 版本维度）
        val dialectClass = hibernateDialectClass(project)
        val oracleVersion = oracleVersionOf(dialectClass)
        val shape = OracleLimitShape(
            hibernateMajor = major,
            hibernateSource = majorSource,
            oracleVersion = oracleVersion,
            oracleSource = if (oracleVersion != null) LimitShapeSource.DIALECT_CONFIG else LimitShapeSource.UNKNOWN,
        )
        if (java.lang.Boolean.getBoolean("mpv.debug.oracleLimitShape")) {
            println(
                "[OracleLimitShape] ${shape.describe()} libraryVersion=$libraryVersion " +
                    "dialectClass=$dialectClass namespace=$namespaceNote",
            )
        }
        return shape
    }

    /**
     * ① 读 IDE 已解析的库条目名里的 `hibernate-core` 版本。
     *
     * @return (大版本档, 命中的原始版本号)；多处命中且**大版本不一致** → (null, null)（不猜，继续下一档）
     */
    private fun hibernateMajorFromLibraries(project: Project): Pair<HibernateMajor?, String?> = runCatching {
        val versions = LinkedHashSet<String>()
        // 逐模块取库条目（**不是** `OrderEnumerator.orderEntries(project)`：那个枚举面不含模块挂的
        // 依赖库，实测拿不到 `Maven: org.hibernate:hibernate-core:5.6.4.Final` 这类条目名）。
        ModuleManager.getInstance(project).modules.forEach { module ->
            ModuleRootManager.getInstance(module).orderEntries
                .filterIsInstance<LibraryOrderEntry>()
                .forEach { entry ->
                    val name = entry.libraryName ?: return@forEach
                    HIBERNATE_CORE_VERSION.find(name)?.groupValues?.get(1)?.let { versions += it }
                }
        }
        val majors = versions.mapNotNull { hibernateMajorOf(it) }.distinct()
        when {
            majors.size == 1 -> majors.single() to versions.firstOrNull()
            else -> null to null
        }
    }.getOrDefault(null to null)

    /**
     * ② `jakarta.persistence` vs `javax.persistence` 命名空间。
     *
     * 只有**恰好一档在场**才给结论：6.0/6.1 早期与 `hibernate-core-jakarta` 变体存在混搭，两档同时
     * 可解析时不猜（§三-4「不可靠点」已登记）。
     */
    private fun hibernateMajorFromNamespace(project: Project): HibernateMajor? = runCatching {
        val facade = JavaPsiFacade.getInstance(project)
        val scope = GlobalSearchScope.allScope(project)
        val jakarta = runCatching { facade.findClass("jakarta.persistence.Entity", scope) }.getOrNull() != null
        val javax = runCatching { facade.findClass("javax.persistence.Entity", scope) }.getOrNull() != null
        when {
            jakarta && !javax -> HibernateMajor.H6
            javax && !jakarta -> HibernateMajor.H5
            else -> null
        }
    }.getOrNull()

    /** ③ 配置里 `hibernate.dialect` 的类名（多个文件取值不一致 → null，不猜）。 */
    private fun hibernateDialectClass(project: Project): String? = runCatching {
        val seam = configFilesForTest
        val files = seam?.invoke(project) ?: readConfigFiles(project)
        files.mapNotNull { hibernateDialectClassIn(it.text) }.distinct().singleOrNull()
    }.getOrNull()

    /** 有界读取配置文件（复用 `ProjectDialectEvidence` 的有界扫描：测试资源不参与、读失败静默跳过）。 */
    private fun readConfigFiles(project: Project): List<ProjectDialectEvidence.ConfigFile> =
        ProjectDialectEvidence.readProjectTexts(
            project = project,
            module = null,
            maxFiles = MAX_CONFIG_FILES,
            accept = { file ->
                val name = file.name.lowercase()
                isSpringConfigName(name) || name in JPA_CONFIG_FILE_NAMES
            },
            byName = JPA_CONFIG_FILE_NAMES,
            byExtensions = CONFIG_EXTENSIONS,
            maxTextChars = MAX_TEXT_CHARS,
        )

    private fun isSpringConfigName(name: String): Boolean {
        val stem = name.substringBeforeLast('.')
        return (stem == "application" || stem == "bootstrap" ||
            stem.startsWith("application-") || stem.startsWith("bootstrap-")) &&
            name.substringAfterLast('.', "") in CONFIG_EXTENSIONS
    }

    // ------------------------------------------------------------------
    // 纯函数（可脱离 IDE 单测）
    // ------------------------------------------------------------------

    /** 版本号 → 大版本档：`5.6.4.Final` → [HibernateMajor.H5]、`6.3.1.Final` → [HibernateMajor.H6]；判不出 null。 */
    fun hibernateMajorOf(version: String?): HibernateMajor? {
        val major = version?.trim()?.substringBefore('.')?.toIntOrNull() ?: return null
        return when {
            major == 5 -> HibernateMajor.H5
            // 6.x 及以上一律 [HibernateMajor.H6]：Oracle 12c+ 都走 OFFSET…FETCH，与 6.x 同形
            major >= 6 -> HibernateMajor.H6
            else -> null // 4.x 及更早：ROWNUM 更老形态（`rownum < n+1` 等），本册不猜
        }
    }

    /**
     * 配置文本 → `hibernate.dialect` 类名（三种写法；被注释掉的行不算生效配置）。
     *
     * 覆盖：`hibernate.dialect: org.hibernate.dialect.Oracle12cDialect`（yml 点分/properties）、
     * `<property name="hibernate.dialect" value="…"/>`（persistence.xml）、
     * `hibernate:` + 更深缩进 `dialect: …`（`spring.jpa.properties` 嵌套块）。
     */
    fun hibernateDialectClassIn(text: String): String? {
        val active = text.lineSequence()
            .filterNot {
                val trimmed = it.trimStart()
                trimmed.startsWith("#") || trimmed.startsWith("!")
            }
            .joinToString("\n")
        HIBERNATE_DIALECT_XML.find(active)?.let { return it.groupValues[1] }
        HIBERNATE_DIALECT_KEY.find(active)?.let { return it.groupValues[1] }
        // YAML 嵌套块：`hibernate:` 之后、缩进更深的 `dialect:`
        val lines = active.lines()
        lines.forEachIndexed { index, line ->
            if (!HIBERNATE_BLOCK.matches(line)) return@forEachIndexed
            val baseIndent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            for (next in index + 1 until lines.size) {
                val candidate = lines[next]
                if (candidate.isBlank()) continue
                val indent = candidate.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
                if (indent <= baseIndent) break
                DIALECT_LINE.find(candidate)?.let { return it.groupValues[1] }
            }
        }
        return null
    }

    /**
     * Oracle 方言类名 → 服务端版本档。
     *
     * `Oracle8i/9i/10g` → ≤11g（Hibernate 没有 11g 方言类，11g 工程配 10g）；`Oracle12c/18c/19c/21c/23ai`
     * 与裸 `org.hibernate.dialect.OracleDialect`（6.x 起即「最低 12c」）→ ≥12c；非 Oracle 类/null → null。
     */
    fun oracleVersionOf(dialectClassName: String?): OracleServerVersion? {
        val name = dialectClassName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            LEGACY_ORACLE_DIALECT.containsMatchIn(name) -> OracleServerVersion.AT_MOST_11G
            MODERN_ORACLE_DIALECT.containsMatchIn(name) -> OracleServerVersion.AT_LEAST_12C
            else -> null
        }
    }

    /** 用例隔离：清缓存、清缝、恢复默认。 */
    internal fun resetForTest() {
        slot = null
        configFilesForTest = null
        shapeForTest = null
        enabled = ApplicationManager.getApplication()?.isUnitTestMode != true
        ttlMs = 30_000L
        clockMs = { System.currentTimeMillis() }
        OracleLimitShapeContext.clearForTest()
    }
}
