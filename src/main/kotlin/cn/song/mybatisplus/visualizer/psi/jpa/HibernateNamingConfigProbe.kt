package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.GlobalSearchScopes
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.search.TextOccurenceProcessor
import com.intellij.psi.search.UsageSearchContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 工程 Hibernate 命名约定探测（T-EmbeddedColPrefix 方案 A / T-JarEmbedded W1）。
 *
 * 实体本身不携带「嵌入列名怎么拼」这一信息——它由 Hibernate 的隐式命名策略决定
 * （见 [EmbeddedColumnNaming]）。本对象从工程里找这个信号。
 *
 * **扫描面分两档**（精度与覆盖的取舍，20261016 补第二档；20261201 T-EmbeddedNamingProbeGap 给模块档补到三路）：
 *  - **模块已知**（实体文件在工程源码里，能自路径上溯找到最近的 `pom.xml` / `build.gradle*`）：
 *    只看**该模块的子树**，三路并集：
 *      1. 该模块 `src/main/resources`（含 `META-INF/`）下的命名配置文件白名单（`application*` + JPA 标准文件）；
 *      2. **模块内源码里的代码式配置**：词索引找命名策略类名（判据同工程级第 2 路）；
 *      3. **模块内配置文件的命名策略键**：词索引找 `implicit_naming_strategy`，覆盖第 1 路白名单之外的
 *        位置（`bootstrap.yml`、嵌套的 `config/application.yml`、`persistence.xml` 副本等）。
 *    命名策略是**每个持久化单元**的事，按模块取范围可防兄弟模块配置外溢（demo 仓同时放「无前缀」与
 *    「组件路径」两套语料时必然踩到，20261013 修正）。**三路都限定在该模块子树内、绝不回落工程级**——
 *    这是 `6919d8ef8` 的契约（`EmbeddedValueObjectInJarTest` 的「兄弟模块不外溢」用例钉住）。
 *    ⚠ 历史（本轮缺陷的成因）：20261013~20261026 三笔修复只覆盖「实体在依赖 JAR」（模块不可知）与
 *    yml 配置两种形态，**「源码实体 + 代码式/bootstrap 配置」这一格从来没被覆盖**。于是同一个工程只要
 *    模块有了 `src/main/resources`，判定就从「回落工程级三路」翻成「只剩模块单路」，用户观感是
 *    「之前修好了、更几次又出现」——这是「把行为绑在目录是否存在这种偶然形态上」的典型代价。
 *  - **模块不可知**（实体来自**依赖 JAR**——条目路径不是本地文件，上溯找不到模块标记；或工程布局
 *    认不出；或模块有标记但**没有 `src/main/resources`**，这条回落判据 20261013 起就是既有行为，
 *    本轮原样保留并由用例钉住）：退到**工程级信号**，三类都看：
 *      1. 配置文件：`application*.{yml,yaml,properties}` + JPA/Hibernate 标准文件
 *        （`persistence.xml` / `orm.xml` / `hibernate.cfg.xml`，常直接写
 *        `<property name="hibernate.implicit_naming_strategy" value="component-path"/>`）；
 *      2. **源码里的代码式配置**：用词索引在工程源码中找命名策略类名
 *        （`props.put("hibernate.implicit_naming_strategy", ImplicitNamingStrategyComponentPathImpl.class)`
 *        这类写法在 `application*.yml` 里根本看不见——这是 A 此前最大的盲区，也是「实体在 JAR 里」
 *        场景下用户报障的直接嫌疑）；
 *      3. 工程里自定义的组件路径策略实现（[projectHasCustomComponentPathStrategy]）。
 *
 * 其它设计取舍：
 *  - **只认强信号**：匹配命名策略类名/关键字，不做「看着像」的模糊判定。判不出返回 false，
 *    由设置项兜底（[EmbeddedColumnNamingResolver]）——宁可漏判（用户可显式开）也不误判；
 *  - **纯文本判定与取文件分离**：[indicatesComponentPath] 与 [nearestModuleRootPath] 都不碰
 *    平台 API，可脱离工程单测；
 *  - **按「结构版本 + 内容签名 + TTL」缓存**（L64，2026-11-30 订正；见 [Cached]）：实体解析会被反复
 *    触发，每次读配置/搜索引不可接受。
 */
object HibernateNamingConfigProbe {

    /**
     * 组件路径命名策略的识别标记（全名短名 + Hibernate 配置关键字写法）。
     *
     * `ImplicitNamingStrategyComponentPathImpl` 是 Hibernate 5/6 的实现类；
     * `DefaultComponentSafeNamingStrategy` 是它移植前的 Hibernate 4 源类（老工程仍可能配这个名字）。
     */
    internal val COMPONENT_PATH_MARKERS = listOf(
        "ImplicitNamingStrategyComponentPathImpl",
        "DefaultComponentSafeNamingStrategy",
        "component-path",
        "component_path",
    )

    /** 源码式配置的识别词（走词索引，按类名精确匹配）。 */
    private val COMPONENT_PATH_CLASS_NAMES = listOf(
        "ImplicitNamingStrategyComponentPathImpl",
        "DefaultComponentSafeNamingStrategy",
    )

    /**
     * Spring Boot 配置文件主名前缀（`application.yml` / `application-prod.yml` / `bootstrap.yml`）。
     *
     * `bootstrap*` 必须在内：Spring Cloud 工程把 `spring.jpa.properties.hibernate.naming.implicit-strategy`
     * 写在 `bootstrap.yml` 里是常态，而它既不是 `application*`、键又是**连字符**写法（词索引按标识符
     * 切词，`implicit-strategy` 切成 `implicit` + `strategy`，用整串查词永远 0 命中）——只能靠
     * 「文件名白名单 + 读正文匹配」这条路覆盖。20261201 用例实测：漏了 bootstrap 这条，模块档与
     * 工程级档同时判不出（T-EmbeddedNamingProbeGap）。
     */
    private val CONFIG_FILE_PREFIXES = listOf("application", "bootstrap")

    /** Spring Boot 配置文件扩展名。 */
    private val CONFIG_EXTENSIONS = setOf("yml", "yaml", "properties")

    /** JPA/Hibernate 标准配置文件（模块内扫描用；工程级另走设置键词索引，见 [configFileMentionsNamingStrategyKey]）。 */
    internal val JPA_CONFIG_FILE_NAMES = listOf("persistence.xml", "orm.xml", "hibernate.cfg.xml")

    /** 命名策略的设置键（词索引识别词；点分写法里的单个标识符段）。 */
    private const val NAMING_STRATEGY_KEY = "implicit_naming_strategy"

    /** 隐式命名策略的参与类型（工程里出现即说明命名策略被工程自己改写）。 */
    private val NAMING_STRATEGY_TYPES = listOf(
        "ImplicitNamingStrategy",
        "ImplicitNamingStrategyJpaCompliantImpl",
        "ImplicitNamingStrategyLegacyJpaImpl",
        "ImplicitNamingStrategyLegacyHbmImpl",
    )

    /** 属性路径类型（Hibernate 的 `AttributePath`）。 */
    private const val ATTRIBUTE_PATH_TYPE = "AttributePath"

    /**
     * 「把属性路径的父段并进列名」的语义特征。
     *
     * `AttributePath` 上只有 `getParent()` / `getFullPath()` / `getDepth()` 能拿到**父段/整条路径**；
     * 内置的组件路径策略正是 `getProperty()` + `getParent()` 递归拼接。只看末端属性名
     * （`getProperty()`）的策略不会碰这三个方法。
     */
    private val ATTRIBUTE_PATH_WALK_MARKERS = listOf("getParent", "getFullPath", "getDepth")

    /** 模块根标记文件（任一命中即视为模块根）。 */
    internal val MODULE_MARKER_FILES = listOf("pom.xml", "build.gradle", "build.gradle.kts")

    /** 模块内配置所在相对路径。 */
    private const val RESOURCES_RELATIVE_PATH = "src/main/resources"

    /** JPA 标准文件在资源目录下的子目录。 */
    private const val META_INF_DIR = "META-INF"

    /** 未识别出模块布局时的缓存键（工程级扫描）。 */
    private const val PROJECT_WIDE_KEY = "<project-wide>"

    /**
     * 命中来源标签：模块档第 1 路（`src/main/resources` + `META-INF/` 的命名配置白名单）。
     *
     * 与 [HIT_PROJECT] 同值（`probe-hit`）——工程级档命中在 20261016 起就用这个标签对外，
     * 本轮不改既有读数口径，只给模块档新增的两路各配一枚可区分的标签。
     */
    internal const val HIT_MODULE_RESOURCES = "probe-hit"

    /** 命中来源标签：模块档第 2 路（模块内**源码**里的代码式命名配置，T-EmbeddedNamingProbeGap）。 */
    internal const val HIT_MODULE_SOURCE = "probe-hit-module-source"

    /** 命中来源标签：模块档第 3 路（模块内**白名单之外**的配置文件，如 `bootstrap.yml`）。 */
    internal const val HIT_MODULE_CONFIG = "probe-hit-module-config"

    /** 命中来源标签：工程级档（模块不可知，或模块没有 `src/main/resources`）。 */
    internal const val HIT_PROJECT = "probe-hit"

    /** 内容指纹的混合乘子（奇质数，避免不同目录/文件的指纹轻易相撞）。 */
    private const val PRIME = 1_000_003L

    /**
     * 探测结果缓存条目。
     *
     * **失效基准**（L64，2026-11-30 订正；原先挂 `PsiModificationTracker`）：
     *  - [structureStamp]＝项目结构版本（[ProjectRootModificationTracker]）——配置文件/源码文件增删、
     *    依赖与模块根变化才涨，**打字不涨**。原 PSI 版本对任何 PSI 变化都递增，而预览链自己就会写 PSI
     *    ⇒ 每次操作后都重扫一遍资源目录与词索引；
     *  - [contentSignature]＝**模块档**的内容指纹（见 [moduleContentSignature]）：该模块 `src/main/resources`
     *    下**全部**文件的「文件名 + `VirtualFile.modificationStamp`」+ 模块根目录代戳——改
     *    `application.yml`/新增 `bootstrap.yml` **立刻**失效，这是「改了不生效」那一族；取指纹只需一次
     *    浅目录列举 + 代戳读，远低于被缓存的三次扫描（读正文匹配标记 + 两趟词索引）；
     *  - [builtAt]＝TTL 判据（[cacheTtlMs]）——工程级档（实体来自依赖 JAR）没有逐文件指纹；模块档的
     *    源码路也看不到「改已有 `.java` 文件正文」这类结构版本与目录代戳都看不见的修改，都靠它兜住。
     */
    private data class Cached(
        val structureStamp: Long,
        val contentSignature: Long,
        val builtAt: Long,
        /** 命中的来源标签（[NamingResolution.source] 口径）；null＝判否。 */
        val source: String?,
    )

    private val cache = ConcurrentHashMap<String, Cached>()

    /**
     * 缓存 TTL（生产＝5 分钟，照 `EntityClassFinder.reverseLookupTtlMs` 同口径；内部可写仅测试缝）。
     *
     * 只有工程级档依赖它兜底（模块档有内容指纹，改配置立刻生效）。
     */
    @JvmStatic
    internal var cacheTtlMs: Long = 300_000L

    /**
     * 券03（T-PerfSweep28-03，R28-4）缓存容量上限：键含项目基路径与模块资源目录，多项目长会话
     * 缓慢累积且无项目关闭摘除。超限整体清空（HbmXml 负缓存/EntityResolver 同范式；值为纯布尔
     * 判定结果，重算成本 = 一次资源目录扫描，可接受）。internal 可写仅测试缝。
     */
    @JvmStatic
    internal var maxCacheEntries: Int = 512

    /** 当前缓存条目数（测试 / 诊断用）。 */
    @JvmStatic
    internal fun cacheSize(): Int = cache.size

    /** 券03 测试缝：按给定键走同一写入守卫路径（灌键验证上限收敛；生产链路无调用点）。 */
    @JvmStatic
    internal fun putForTest(key: String, stamp: Long, value: Boolean) {
        store(
            key,
            Cached(
                structureStamp = stamp,
                contentSignature = 0L,
                builtAt = System.currentTimeMillis(),
                source = if (value) HIT_PROJECT else null,
            ),
        )
    }

    /** 券03 测试缝：清空缓存（用例隔离；生产链路无调用点）。 */
    @JvmStatic
    internal fun clearCacheForTest() = cache.clear()

    /** 写入守卫单一事实：超限整体清空再写（[maxCacheEntries] 语义）。 */
    private fun store(key: String, entry: Cached) {
        if (cache.size >= maxCacheEntries) cache.clear()
        cache[key] = entry
    }

    /**
     * 工程（或更准确地说：[anchor] 所在模块）是否使用「组件路径」嵌入列命名。
     *
     * @param anchor 正在解析的实体文件；null、或实体来自依赖 JAR 时按工程级信号判定
     */
    fun projectUsesComponentPath(project: Project, anchor: VirtualFile? = null): Boolean =
        componentPathHitSource(project, anchor) != null

    /**
     * 同 [projectUsesComponentPath]，但返回**命中的来源档标签**（诊断日志用；未命中返回 null）。
     *
     * 标签取值见 [HIT_MODULE_RESOURCES] / [HIT_MODULE_SOURCE] / [HIT_MODULE_CONFIG] / [HIT_PROJECT]：
     * 模块档三路与工程级档命中在排障时要能一眼区分——「模块档判不出」与「工程级判不出」是两种完全
     * 不同的工程形态（前者要看该模块子树，后者看整个工程）。
     *
     * 模块档的三路**都限定在该模块子树内**（[moduleScope]），绝不回落工程级：命名策略属于每个持久化
     * 单元，兄弟模块的配置外溢会把列名判反（`6919d8ef8` 契约）。
     *
     * @param anchor 正在解析的实体文件；null、或实体来自依赖 JAR、或模块没有 `src/main/resources`
     *   时按工程级信号判定
     */
    fun componentPathHitSource(project: Project, anchor: VirtualFile? = null): String? {
        val layout = moduleLayout(anchor)
        val resourcesDir = layout?.resourcesDir
        if (layout == null || resourcesDir == null) {
            // 模块不可知，或模块没有 src/main/resources（既有回落判据，20261013 起；用例钉住）
            return cached(project, PROJECT_WIDE_KEY) {
                computeReadAction<String?, RuntimeException> {
                    when {
                        scanProjectConfigs(project) -> HIT_PROJECT
                        sourcesReferenceComponentPathStrategy(project) -> HIT_PROJECT
                        projectHasCustomComponentPathStrategy(project) -> HIT_PROJECT
                        else -> null
                    }
                }
            }
        }
        return cached(project, layout.root.path, moduleContentSignature(layout)) {
            computeReadAction<String?, RuntimeException> {
                val scope = moduleScope(project, layout.root)
                when {
                    scanResourcesDir(resourcesDir) -> HIT_MODULE_RESOURCES
                    sourcesReferenceComponentPathStrategy(project, scope) -> HIT_MODULE_SOURCE
                    configFileMentionsNamingStrategyKey(project, scope) -> HIT_MODULE_CONFIG
                    else -> null
                }
            }
        }
    }

    /**
     * 取缓存判定（未命中时执行 [compute] 并落缓存）。
     *
     * 键含**项目身份**（`System.identityHashCode(project)`，同 `EntityResolver.EntityCacheKey` 口径）：
     * 失效判据从 PSI 版本换成结构版本 + TTL 后，两个生命周期不同的项目在单测里可能撞上同一 basePath、
     * 同一结构版本且都在 TTL 内 ⇒ 会读到对方的判定（`HibernateNamingConfigProbeProjectTest` 的多档
     * 判定用例正是这种形态）。身份入键后条目天然按项目隔离，同时不持有 project 引用（无泄漏）。
     */
    private fun cached(project: Project, scopeKey: String, signature: Long = 0L, compute: () -> String?): String? {
        val key = "${project.basePath ?: project.name}|${System.identityHashCode(project)}|$scopeKey"
        val structureStamp = ProjectRootModificationTracker.getInstance(project).modificationCount
        val now = System.currentTimeMillis()
        cache[key]?.let {
            val fresh = now - it.builtAt in 0 until cacheTtlMs
            if (it.structureStamp == structureStamp && it.contentSignature == signature && fresh) return it.source
        }
        val source = compute()
        // 券03（T-PerfSweep28-03）：写入走统一守卫（超限整体清空再写，语义见 maxCacheEntries）
        store(key, Cached(structureStamp, signature, now, source))
        return source
    }

    /**
     * 模块档的内容指纹：`src/main/resources`（含 `META-INF/`）下**全部**文件的「文件名 + 文件代戳」
     * ⊕ 模块根目录代戳。
     *
     * 为什么按**全部**文件取指纹（20261201 T-EmbeddedNamingProbeGap 改）：模块档的扫描面已经不止
     * `application*` 白名单——`bootstrap.yml`、嵌套 `config/application.yml`、任意 properties 都可能是
     * 命名配置的载体。按文件名枚举白名单会把「新增一个 `bootstrap.yml`」漏掉（正是本轮缺陷的形态），
     * 而列举目录本身已经把 `children` 数组读进来了，不筛反而更省事、也更保守（任何资源文件改动都失效）。
     * 模块根目录代戳补「模块顶层新增/删除文件」这一格。
     *
     * 只读 VFS 目录列举与 `VirtualFile.modificationStamp`，不读正文、不建 PSI——比被缓存的三次扫描
     * （读正文匹配标记 + 两趟词索引）便宜一个量级。
     *
     * 边界（如实登记，同 `XmlSymbolNameIndexCache` 口径）：
     *  - 文件代戳只随**落盘**变化，未保存的编辑要等保存才生效（保存后立刻生效，不等 TTL）；
     *  - **改已有 `.java` 文件正文**（往现成的配置类里补 `props.put(...)`）不涨目录代戳、也不涨结构版本，
     *    这条只能靠 TTL 兜（与工程级档同一边界）；
     *  - 目录代戳在部分文件系统上只在子项增删时变化，故「改已有文件正文」仍归 TTL。
     */
    private fun moduleContentSignature(layout: ModuleLayout): Long {
        val resourcesDir = layout.resourcesDir ?: return layout.root.modificationStamp
        val metaInf = resourcesDir.findChild(META_INF_DIR)
        return ((signatureOfDir(resourcesDir) * PRIME + (metaInf?.let { signatureOfDir(it) } ?: 0L)) * PRIME) +
            layout.root.modificationStamp
    }

    private fun signatureOfDir(dir: VirtualFile): Long = runCatching {
        dir.children
            .filter { !it.isDirectory }
            .fold(dir.modificationStamp) { acc, file -> (acc * PRIME + file.name.hashCode()) * PRIME + file.modificationStamp }
    }.getOrDefault(0L)

    /**
     * 实体文件所在模块的布局；认不出模块标记（含实体来自 JAR）时返回 null。
     *
     * 模块根的判据沿用 [nearestModuleRootPath] 的构建标记，**不是** IDE 的
     * [com.intellij.openapi.module.Module] 模型：一个 IDE module 可以挂多个 Maven 模块的源码根
     * （多模块工程整体导入、测试夹具都是这种形态），按 IDE module 取范围会把兄弟模块一起收进来。
     */
    private fun moduleLayout(anchor: VirtualFile?): ModuleLayout? {
        val anchorFile = anchor ?: return null
        val fs = LocalFileSystem.getInstance()
        val moduleRootPath = nearestModuleRootPath(anchorFile.path) { path ->
            val dir = fs.findFileByPath(path) ?: return@nearestModuleRootPath false
            MODULE_MARKER_FILES.any { dir.findChild(it) != null }
        } ?: return null
        val moduleRoot = fs.findFileByPath(moduleRootPath) ?: return null
        val resources = VfsUtilCore.findRelativeFile(RESOURCES_RELATIVE_PATH, moduleRoot)
        return ModuleLayout(moduleRoot, resources?.takeIf { it.isDirectory })
    }

    /**
     * 模块内容范围：模块根子树（`withSubdirectories = true`）。
     *
     * 用平台的 `GlobalSearchScopes.directoryScope` 而不是 `ModuleUtilCore.findModuleForFile` +
     * `GlobalSearchScope.moduleScope`——见 [moduleLayout] 的理由（模块概念以构建标记为准）。目录 scope
     * 对词索引是「索引取候选 + 逐候选判归属」，不是遍历文件树；且整条判定被 [cached] 包住，热路径
     * 不出现任何搜索。
     */
    private fun moduleScope(project: Project, moduleRoot: VirtualFile): GlobalSearchScope =
        GlobalSearchScopes.directoryScope(project, moduleRoot, true)

    /** 模块布局：模块根目录 + 其资源目录（模块没有 `src/main/resources` 时为 null）。 */
    private class ModuleLayout(val root: VirtualFile, val resourcesDir: VirtualFile?)

    /** 模块内扫描：资源目录本体 + `META-INF/`（JPA 标准文件在那儿）。 */
    private fun scanResourcesDir(resourcesDir: VirtualFile): Boolean = runCatching {
        val dirs = listOfNotNull(resourcesDir, resourcesDir.findChild(META_INF_DIR))
        dirs.asSequence()
            .flatMap { it.children.asSequence() }
            .filter { !it.isDirectory && isNamingConfigFile(it.name) }
            .any { indicatesComponentPath(readText(it)) }
    }.getOrDefault(false)

    /** 工程级扫描（模块不可知时）：配置文件全扫——两条互补的路。 */
    private fun scanProjectConfigs(project: Project): Boolean = runCatching {
        applicationConfigMentions(project) || configFileMentionsNamingStrategyKey(project)
    }.getOrDefault(false)

    /** Spring 配置族（`application*` / `bootstrap*`）按扩展名索引找（能覆盖 Boot 的连字符键 `naming.implicit-strategy`）。 */
    private fun applicationConfigMentions(project: Project): Boolean = runCatching {
        val scope = GlobalSearchScope.projectScope(project)
        CONFIG_EXTENSIONS.asSequence()
            .flatMap { ext -> FilenameIndex.getAllFilesByExt(project, ext, scope).asSequence() }
            .filter { isSpringConfigFile(it.name) }
            .any { indicatesComponentPath(readText(it)) }
    }.getOrDefault(false)

    /**
     * 按**设置键**词索引找 [scope] 里的命名策略声明。
     *
     * `implicit_naming_strategy` 是单个标识符词，词索引能命中
     * `hibernate.implicit_naming_strategy` / `spring.jpa.properties.hibernate.implicit_naming_strategy`
     * 这类点分写法，且**不限文件类型**——`persistence.xml` / `orm.xml` / 自定义 properties 一并覆盖
     * （按文件名查表只能覆盖已知文件名，且见下方测试口径说明）。命中后读该文件文本再走同一判据。
     *
     * @param scope 搜索范围：工程级档传 `projectScope`；模块档传 [moduleScope]（模块子树）——
     *   **判据一字不改，只收范围**，两档因此不会因为「谁看得到哪些文件」而给出不同结论。
     */
    private fun configFileMentionsNamingStrategyKey(
        project: Project,
        scope: GlobalSearchScope = GlobalSearchScope.projectScope(project),
    ): Boolean {
        val helper = PsiSearchHelper.getInstance(project)
        val context = (
            UsageSearchContext.IN_CODE.toInt() or UsageSearchContext.IN_STRINGS.toInt() or
                UsageSearchContext.IN_COMMENTS.toInt() or UsageSearchContext.IN_PLAIN_TEXT.toInt()
            ).toShort()
        var found = false
        helper.processElementsWithWord(
            TextOccurenceProcessor { element: PsiElement, _: Int ->
                val file = element.containingFile
                if (file != null && indicatesComponentPath(file.text)) {
                    found = true
                    false // 命中即停
                } else {
                    true
                }
            },
            scope,
            NAMING_STRATEGY_KEY,
            context,
            true,
        )
        return found
    }

    /**
     * **源码里的代码式配置**——用词索引找命名策略类名。
     *
     * 为什么不能靠读文件：`ImplicitNamingStrategyComponentPathImpl` 出现在 Java 源码里
     * （`props.put(...)` / `setImplicitNamingStrategy(...)`），而 `application*.yml` 扫描看不见它。
     * 词索引是 O(命中) 的，比遍历模块内全部 `.java` 便宜得多。
     *
     * @param scope 搜索范围：工程级档传 `projectScope`；模块档传 [moduleScope]（模块子树）。
     *   范围收窄是本轮 W1 的核心——20261201 之前模块档根本不跑这一路，于是「源码实体 + 代码式命名
     *   配置」的工程被判成无前缀。
     */
    private fun sourcesReferenceComponentPathStrategy(
        project: Project,
        scope: GlobalSearchScope = GlobalSearchScope.projectScope(project),
    ): Boolean = runCatching {
        val helper = PsiSearchHelper.getInstance(project)
        val context = (UsageSearchContext.IN_CODE.toInt() or UsageSearchContext.IN_STRINGS.toInt()).toShort()
        COMPONENT_PATH_CLASS_NAMES.any { className ->
            var found = false
            helper.processElementsWithWord(
                TextOccurenceProcessor { element: PsiElement, _: Int ->
                    if (element.containingFile is PsiJavaFile) {
                        found = true
                        false // 命中即停
                    } else {
                        true
                    }
                },
                scope,
                className,
                context,
                true,
            )
            found
        }
    }.getOrDefault(false)

    /**
     * 工程里是否存在**自定义**的组件路径命名策略实现（T-JarEmbedded W1b）。
     *
     * 为什么不能「见到自定义策略就算」：多数自定义 `ImplicitNamingStrategy` 只改**表名**（加前缀、
     * 去后缀等），对嵌入列命名毫无影响——那种工程若被当成组件路径档，反而会把列名改错。故这里看
     * **语义特征**：文件既参与隐式命名（`implements`/`extends` 命名策略类型），又用到 `AttributePath`
     * 的父段/全路径（`getParent` / `getFullPath` / `getDepth`）——那正是「把父路径并进列名」的写法。
     *
     * 已知边界（如实登记，勿当已解决）：
     *  - 自定义策略类若在**依赖 JAR** 里（工程无源码），本探测看不到 → 仍需设置项或数据源校正；
     *  - 自定义策略若用**别的连接符/形态**（不是 `_` 连接 + snake 化），插件按内置 component-path
     *    口径渲染仍可能与真库不同（本轮不猜连接符）；
     *  - 纯文本特征匹配，不解析控制流——`AttributePath` 与 `getParent` 出现在同一文件即视为命中。
     */
    private fun projectHasCustomComponentPathStrategy(project: Project): Boolean = runCatching {
        val helper = PsiSearchHelper.getInstance(project)
        val scope = GlobalSearchScope.projectScope(project)
        val context = (UsageSearchContext.IN_CODE.toInt() or UsageSearchContext.IN_STRINGS.toInt()).toShort()
        NAMING_STRATEGY_TYPES.any { type ->
            var found = false
            helper.processElementsWithWord(
                TextOccurenceProcessor { element: PsiElement, _: Int ->
                    val file = element.containingFile
                    if (file is PsiJavaFile && looksLikeComponentPathStrategy(file.text)) {
                        found = true
                        false
                    } else {
                        true
                    }
                },
                scope,
                type,
                context,
                true,
            )
            found
        }
    }.getOrDefault(false)

    /** 文件文本是否呈现「把属性路径的父段/全路径并进列名」的形态。 */
    private fun looksLikeComponentPathStrategy(text: String): Boolean =
        text.contains(ATTRIBUTE_PATH_TYPE) && ATTRIBUTE_PATH_WALK_MARKERS.any { text.contains(it) }

    private fun isNamingConfigFile(name: String): Boolean =
        isSpringConfigFile(name) || name in JPA_CONFIG_FILE_NAMES

    /** Spring Boot 配置文件判定：`application*` / `bootstrap*` + 三个扩展名（见 [CONFIG_FILE_PREFIXES]）。 */
    private fun isSpringConfigFile(name: String): Boolean =
        CONFIG_FILE_PREFIXES.any { name.startsWith(it) } && CONFIG_EXTENSIONS.any { name.endsWith(".$it") }

    private fun readText(file: VirtualFile): String = runCatching { VfsUtilCore.loadText(file) }.getOrDefault("")

    /**
     * 纯文本判定（可单测）：配置文本里出现组件路径命名策略的任一写法即命中。
     *
     * 先剔除整行注释（`#` / `!` 起首，覆盖 properties 与 yml 两种注释形态）——被注释掉的
     * 配置不是生效配置，把它当命中会把工程判定反。
     */
    internal fun indicatesComponentPath(text: String): Boolean {
        val active = text.lineSequence()
            .filterNot {
                val trimmed = it.trimStart()
                trimmed.startsWith("#") || trimmed.startsWith("!")
            }
            .joinToString("\n")
        return COMPONENT_PATH_MARKERS.any { active.contains(it, ignoreCase = true) }
    }

    /**
     * 纯路径判定（可单测）：自 [anchorPath] 向上找最近一个「含模块标记文件」的目录。
     *
     * @param anchorPath 实体文件的绝对路径（`/` 分隔）
     * @param isModuleDir 判定某目录是否为模块根（真实实现查 `pom.xml`/`build.gradle*` 是否存在）
     * @return 模块根路径；一路到根都没命中返回 null（JAR 条目路径必落此档 → 工程级信号）
     */
    internal fun nearestModuleRootPath(anchorPath: String, isModuleDir: (String) -> Boolean): String? {
        var dir = anchorPath.substringBeforeLast('/', "")
        while (dir.isNotEmpty()) {
            if (isModuleDir(dir)) return dir
            val parent = dir.substringBeforeLast('/', "")
            if (parent == dir) return null
            dir = parent
        }
        return null
    }
}
