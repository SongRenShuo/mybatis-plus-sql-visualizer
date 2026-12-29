package cn.song.mybatisplus.visualizer.psi.jpa;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.GlobalSearchScopes;
import com.intellij.psi.search.PsiSearchHelper;
import com.intellij.psi.search.TextOccurenceProcessor;
import com.intellij.psi.search.UsageSearchContext;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 工程 Hibernate 命名约定探测（T-EmbeddedColPrefix 方案 A）。
 *
 * <p>实体本身不携带「嵌入列名怎么拼」这一信息——它由 Hibernate 的隐式命名策略决定
 * （见 {@link EmbeddedColumnNaming}）。本类从工程配置里找这个信号：<b>在实体所在模块</b>的
 * {@code src/main/resources} 下扫 {@code application*.yml/.yaml/.properties}，命中组件路径命名策略的
 * 写法即视为该模块用前缀约定。</p>
 *
 * <p>为什么按<b>模块</b>而不是整个工程扫（20261013 修正）：命名策略是<b>每个持久化单元</b>的事，
 * 而多模块工程里各模块可以有各自的 {@code application.yml}。按工程全扫时，只要任何一个兄弟模块
 * 声明了 component-path，其它模块的嵌入列就会被错误套上前缀（demo 仓同时放了「无前缀」与
 * 「组件路径」两套语料，正是这种形态）。故取「实体文件所在模块」的资源目录为扫描范围；
 * 认不出模块布局（无 {@code pom.xml}/{@code build.gradle*} 上溯命中）时回落到工程全扫，行为与改前一致。</p>
 *
 * <p>其它设计取舍：
 * <ul>
 *   <li><b>只认强信号</b>：匹配命名策略类名/关键字，不做「看着像」的模糊判定。判不出返回 false，
 *       由设置项兜底（{@code EmbeddedColumnNamingResolver}）——宁可漏判（用户可显式开）也不误判；</li>
 *   <li><b>纯文本判定与取文件分离</b>：{@link #indicatesComponentPath} 与 {@link #nearestModuleRootPath}
 *       都不碰平台 API，可脱离工程单测；</li>
 *   <li><b>按 PSI 版本 + 扫描范围缓存</b>：实体解析会被反复触发，每次读配置不可接受。</li>
 * </ul></p>
 */
public final class HibernateNamingConfigProbe {

    /**
     * 组件路径命名策略的识别标记（全名短名 + Hibernate 配置关键字写法）。
     *
     * <p>{@code ImplicitNamingStrategyComponentPathImpl} 是 Hibernate 5/6 的实现类；
     * {@code DefaultComponentSafeNamingStrategy} 是它移植前的 Hibernate 4 源类（老工程仍可能配这个名字）。</p>
     */
    public static final List<String> COMPONENT_PATH_MARKERS = List.of(
            "ImplicitNamingStrategyComponentPathImpl",
            "DefaultComponentSafeNamingStrategy",
            "component-path",
            "component_path"
    );

    /**
     * Spring Boot 配置文件主名前缀（{@code application.yml} / {@code application-prod.yml} / {@code bootstrap.yml}）。
     *
     * <p>{@code bootstrap*} 必须在内：Spring Cloud 工程把 {@code spring.jpa.properties.hibernate.naming.implicit-strategy}
     * 写在 {@code bootstrap.yml} 里是常态，而它既不是 {@code application*}、键又是<b>连字符</b>写法（词索引按标识符
     * 切词，{@code implicit-strategy} 切成 {@code implicit} + {@code strategy}，用整串查词永远 0 命中）——只能靠
     * 「文件名白名单 + 读正文匹配」这条路覆盖。20261201 用例实测：漏了 bootstrap 这条，模块档与
     * 工程级档同时判不出（T-EmbeddedNamingProbeGap）。</p>
     */
    private static final List<String> CONFIG_FILE_PREFIXES = List.of("application", "bootstrap");

    /** 配置文件扩展名。 */
    private static final Set<String> CONFIG_EXTENSIONS = Set.of("yml", "yaml", "properties");

    /** 源码式配置走词索引按类名精确匹配，不遍历全部 Java 源文件。 */
    private static final List<String> COMPONENT_PATH_CLASS_NAMES = List.of(
        "ImplicitNamingStrategyComponentPathImpl", "DefaultComponentSafeNamingStrategy");
    /** 模块内标准 JPA/Hibernate 配置，工程级还按设置键搜索任意文件。 */
    public static final List<String> JPA_CONFIG_FILE_NAMES = List.of("persistence.xml", "orm.xml", "hibernate.cfg.xml");
    private static final String NAMING_STRATEGY_KEY = "implicit_naming_strategy";
    private static final List<String> NAMING_STRATEGY_TYPES = List.of(
        "ImplicitNamingStrategy", "ImplicitNamingStrategyJpaCompliantImpl",
        "ImplicitNamingStrategyLegacyJpaImpl", "ImplicitNamingStrategyLegacyHbmImpl");
    private static final String ATTRIBUTE_PATH_TYPE = "AttributePath";
    /** 只拿末端属性 getProperty 的策略不应命中；这三种调用能读取父段/整条路径。 */
    private static final List<String> ATTRIBUTE_PATH_WALK_MARKERS = List.of("getParent", "getFullPath", "getDepth");
    private static final String META_INF_DIR = "META-INF";

    /** 模块根标记文件（任一命中即视为模块根）。 */
    public static final List<String> MODULE_MARKER_FILES = List.of("pom.xml", "build.gradle", "build.gradle.kts");

    /** 模块内配置所在相对路径。 */
    private static final String RESOURCES_RELATIVE_PATH = "src/main/resources";

    /** 未识别出模块布局时的缓存键（工程级扫描）。 */
    private static final String PROJECT_WIDE_KEY = "<project-wide>";

    /**
     * 命中来源标签：模块档第 1 路（{@code src/main/resources} + {@code META-INF/} 的命名配置白名单）。
     *
     * <p>与 {@link #HIT_PROJECT} 同值（{@code probe-hit}）——工程级档命中在 20261016 起就用这个标签对外，
     * 本轮不改既有读数口径，只给模块档新增的两路各配一枚可区分的标签。</p>
     */
    static final String HIT_MODULE_RESOURCES = "probe-hit";

    /** 命中来源标签：模块档第 2 路（模块内<b>源码</b>里的代码式命名配置，T-EmbeddedNamingProbeGap）。 */
    static final String HIT_MODULE_SOURCE = "probe-hit-module-source";

    /** 命中来源标签：模块档第 3 路（模块内<b>白名单之外</b>的配置文件，如 {@code bootstrap.yml}）。 */
    static final String HIT_MODULE_CONFIG = "probe-hit-module-config";

    /** 命中来源标签：工程级档（模块不可知，或模块没有 {@code src/main/resources}）。 */
    static final String HIT_PROJECT = "probe-hit";

    /** 内容指纹的混合乘子（奇质数，避免不同目录/文件的指纹轻易相撞）。 */
    private static final long PRIME = 1_000_003L;

    /**
     * 探测结果缓存条目。
     *
     * <p><b>失效基准</b>（L64，2026-11-30 订正；原先挂 {@code PsiModificationTracker}）：</p>
     * <ul>
     *   <li>{@code structureStamp}＝项目结构版本（{@link ProjectRootModificationTracker}）——配置文件/源码文件增删、
     *       依赖与模块根变化才涨，<b>打字不涨</b>。原 PSI 版本对任何 PSI 变化都递增，而预览链自己就会写 PSI
     *       ⇒ 每次操作后都重扫一遍资源目录与词索引；</li>
     *   <li>{@code contentSignature}＝<b>模块档</b>的内容指纹（见 {@link #moduleContentSignature}）：该模块 {@code src/main/resources}
     *       下<b>全部</b>文件的「文件名 + {@code VirtualFile.modificationStamp}」+ 模块根目录代戳——改
     *       {@code application.yml}/新增 {@code bootstrap.yml} <b>立刻</b>失效，这是「改了不生效」那一族；取指纹只需一次
     *       浅目录列举 + 代戳读，远低于被缓存的三次扫描（读正文匹配标记 + 两趟词索引）；</li>
     *   <li>{@code builtAt}＝TTL 判据（{@link #cacheTtlMs}）——工程级档（实体来自依赖 JAR）没有逐文件指纹；模块档的
     *       源码路也看不到「改已有 {@code .java} 文件正文」这类结构版本与目录代戳都看不见的修改，都靠它兜住。</li>
     * </ul>
     */
    private static final class Cached {
        final long structureStamp;
        final long contentSignature;
        final long builtAt;
        /** 命中的来源标签（{@code NamingResolution.source} 口径）；null＝判否。 */
        final String source;

        Cached(long structureStamp, long contentSignature, long builtAt, @Nullable String source) {
            this.structureStamp = structureStamp;
            this.contentSignature = contentSignature;
            this.builtAt = builtAt;
            this.source = source;
        }
    }

    private static final ConcurrentHashMap<String, Cached> CACHE = new ConcurrentHashMap<>();

    /**
     * 缓存 TTL（生产＝5 分钟，照 {@code EntityClassFinder.reverseLookupTtlMs} 同口径；内部可写仅测试缝）。
     *
     * <p>只有工程级档依赖它兜底（模块档有内容指纹，改配置立刻生效）。</p>
     */
    public static volatile long cacheTtlMs = 300_000L;

    /**
     * 券03（T-PerfSweep28-03，R28-4）缓存容量上限：键含项目基路径与模块资源目录，多项目长会话
     * 缓慢累积且无项目关闭摘除。超限整体清空（HbmXml 负缓存/EntityResolver 同范式；值为纯布尔
     * 判定结果，重算成本 = 一次资源目录扫描，可接受）。可写仅测试缝。
     */
    public static volatile int maxCacheEntries = 512;

    /** 当前缓存条目数（测试 / 诊断用）。 */
    public static int cacheSize() {
        return CACHE.size();
    }

    /** 券03 测试缝：按给定键走同一写入守卫路径（灌键验证上限收敛；生产链路无调用点）。 */
    public static void putForTest(String key, long stamp, boolean value) {
        store(key, new Cached(stamp, 0L, System.currentTimeMillis(), value ? HIT_PROJECT : null));
    }

    /** 券03 测试缝：清空缓存（用例隔离；生产链路无调用点）。 */
    public static void clearCacheForTest() {
        CACHE.clear();
    }

    /** 写入守卫单一事实：超限整体清空再写（{@link #maxCacheEntries} 语义）。 */
    private static void store(String key, Cached entry) {
        if (CACHE.size() >= maxCacheEntries) {
            CACHE.clear();
        }
        CACHE.put(key, entry);
    }

    private HibernateNamingConfigProbe() {
    }

    /**
     * 工程（或更准确地说：{@code anchor} 所在模块）是否使用「组件路径」嵌入列命名。
     *
     * @param anchor 正在解析的实体文件；null、或实体来自依赖 JAR 时按工程级信号判定
     */
    public static boolean projectUsesComponentPath(@NotNull Project project, @Nullable VirtualFile anchor) {
        return componentPathHitSource(project, anchor) != null;
    }

    /**
     * 同 {@link #projectUsesComponentPath(Project, VirtualFile)}，但返回<b>命中的来源档标签</b>（诊断日志用；未命中返回 null）。
     *
     * <p>标签取值见 {@link #HIT_MODULE_RESOURCES} / {@link #HIT_MODULE_SOURCE} / {@link #HIT_MODULE_CONFIG} / {@link #HIT_PROJECT}：
     * 模块档三路与工程级档命中在排障时要能一眼区分——「模块档判不出」与「工程级判不出」是两种完全
     * 不同的工程形态（前者要看该模块子树，后者看整个工程）。</p>
     *
     * <p>模块档的三路<b>都限定在该模块子树内</b>（{@link #moduleScope}），绝不回落工程级：命名策略属于每个持久化
     * 单元，兄弟模块的配置外溢会把列名判反（{@code 6919d8ef8} 契约）。</p>
     *
     * @param anchor 正在解析的实体文件；null、或实体来自依赖 JAR、或模块没有 {@code src/main/resources}
     *               时按工程级信号判定
     */
    @Nullable
    public static String componentPathHitSource(@NotNull Project project, @Nullable VirtualFile anchor) {
        ModuleLayout layout = moduleLayout(anchor);
        VirtualFile resourcesDir = layout != null ? layout.resourcesDir : null;
        if (layout == null || resourcesDir == null) {
            // 模块不可知，或模块没有 src/main/resources（既有回落判据，20261013 起；用例钉住）
            return cached(project, PROJECT_WIDE_KEY, 0L,
                    () -> cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(() -> {
                if (scanProjectConfigs(project)) return HIT_PROJECT;
                if (sourcesReferenceComponentPathStrategy(project, GlobalSearchScope.projectScope(project))) {
                    return HIT_PROJECT;
                }
                if (projectHasCustomComponentPathStrategy(project)) return HIT_PROJECT;
                return null;
            }));
        }
        return cached(project, layout.root.getPath(), moduleContentSignature(layout),
                () -> cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(() -> {
                    GlobalSearchScope scope = moduleScope(project, layout.root);
                    if (scanResourcesDir(resourcesDir)) return HIT_MODULE_RESOURCES;
                    if (sourcesReferenceComponentPathStrategy(project, scope)) return HIT_MODULE_SOURCE;
                    if (configFileMentionsNamingStrategyKey(project, scope)) return HIT_MODULE_CONFIG;
                    return null;
                }));
    }

    /**
     * 取缓存判定（未命中时执行 {@code compute} 并落缓存）。
     *
     * <p>键含<b>项目身份</b>（{@code System.identityHashCode(project)}，同 {@code EntityResolver.EntityCacheKey} 口径）：
     * 失效判据从 PSI 版本换成结构版本 + TTL 后，两个生命周期不同的项目在单测里可能撞上同一 basePath、
     * 同一结构版本且都在 TTL 内 ⇒ 会读到对方的判定（{@code HibernateNamingConfigProbeProjectTest} 的多档
     * 判定用例正是这种形态）。身份入键后条目天然按项目隔离，同时不持有 project 引用（无泄漏）。</p>
     */
    @Nullable
    private static String cached(Project project, String scopeKey, long signature,
            java.util.function.Supplier<String> compute) {
        String basePath = project.getBasePath();
        String key = (basePath != null ? basePath : project.getName())
                + "|" + System.identityHashCode(project) + "|" + scopeKey;
        long structureStamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
        long now = System.currentTimeMillis();
        Cached cached = CACHE.get(key);
        if (cached != null) {
            long age = now - cached.builtAt;
            boolean fresh = age >= 0 && age < cacheTtlMs;
            if (cached.structureStamp == structureStamp && cached.contentSignature == signature && fresh) {
                return cached.source;
            }
        }
        String source = compute.get();
        // 券03（T-PerfSweep28-03）：写入走统一守卫（超限整体清空再写，语义见 maxCacheEntries）
        store(key, new Cached(structureStamp, signature, now, source));
        return source;
    }

    /**
     * 模块档的内容指纹：{@code src/main/resources}（含 {@code META-INF/}）下<b>全部</b>文件的「文件名 + 文件代戳」
     * ⊕ 模块根目录代戳。
     *
     * <p>为什么按<b>全部</b>文件取指纹（20261201 T-EmbeddedNamingProbeGap 改）：模块档的扫描面已经不止
     * {@code application*} 白名单——{@code bootstrap.yml}、嵌套 {@code config/application.yml}、任意 properties 都可能是
     * 命名配置的载体。按文件名枚举白名单会把「新增一个 {@code bootstrap.yml}」漏掉（正是本轮缺陷的形态），
     * 而列举目录本身已经把 {@code children} 数组读进来了，不筛反而更省事、也更保守（任何资源文件改动都失效）。
     * 模块根目录代戳补「模块顶层新增/删除文件」这一格。</p>
     *
     * <p>只读 VFS 目录列举与 {@code VirtualFile.modificationStamp}，不读正文、不建 PSI——比被缓存的三次扫描
     * （读正文匹配标记 + 两趟词索引）便宜一个量级。</p>
     *
     * <p>边界（如实登记，同 {@code XmlSymbolNameIndexCache} 口径）：文件代戳只随<b>落盘</b>变化，未保存的编辑要等
     * 保存才生效（保存后立刻生效，不等 TTL）；改已有 {@code .java} 文件正文不涨目录代戳、也不涨结构版本，靠 TTL 兜住。</p>
     */
    private static long moduleContentSignature(ModuleLayout layout) {
        VirtualFile resourcesDir = layout.resourcesDir;
        if (resourcesDir == null) return layout.root.getModificationStamp();
        VirtualFile metaInf = resourcesDir.findChild(META_INF_DIR);
        return ((signatureOfDir(resourcesDir) * PRIME + (metaInf != null ? signatureOfDir(metaInf) : 0L)) * PRIME)
                + layout.root.getModificationStamp();
    }

    private static long signatureOfDir(VirtualFile dir) {
        try {
            long acc = dir.getModificationStamp();
            for (VirtualFile file : dir.getChildren()) {
                if (file.isDirectory()) continue;
                acc = (acc * PRIME + file.getName().hashCode()) * PRIME + file.getModificationStamp();
            }
            return acc;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /** {@link #projectUsesComponentPath(Project, VirtualFile)} 的无锚文件形态（Kotlin 默认参数 {@code anchor = null}）。 */
    public static boolean projectUsesComponentPath(@NotNull Project project) {
        return projectUsesComponentPath(project, null);
    }

    /** 实体文件所在模块的布局；认不出模块布局时返回 null（回落工程级扫描）。 */
    @Nullable
    private static ModuleLayout moduleLayout(@Nullable VirtualFile anchor) {
        if (anchor == null) return null;
        LocalFileSystem fs = LocalFileSystem.getInstance();
        String moduleRootPath = nearestModuleRootPath(anchor.getPath(), path -> {
            VirtualFile dir = fs.findFileByPath(path);
            if (dir == null) return false;
            for (String marker : MODULE_MARKER_FILES) {
                if (dir.findChild(marker) != null) return true;
            }
            return false;
        });
        if (moduleRootPath == null) return null;
        VirtualFile moduleRoot = fs.findFileByPath(moduleRootPath);
        if (moduleRoot == null) return null;
        VirtualFile resources = VfsUtilCore.findRelativeFile(RESOURCES_RELATIVE_PATH, moduleRoot);
        return new ModuleLayout(moduleRoot, resources != null && resources.isDirectory() ? resources : null);
    }

    /**
     * 模块内容范围：模块根子树（{@code withSubdirectories = true}）。
     *
     * <p>用平台的 {@link GlobalSearchScopes#directoryScope} 而不是 {@code ModuleUtilCore.findModuleForFile} +
     * {@code GlobalSearchScope.moduleScope}——见 {@link #moduleLayout} 的理由（模块概念以构建标记为准）。目录 scope
     * 对词索引是「索引取候选 + 逐候选判归属」，不是遍历文件树；且整条判定被 {@link #cached} 包住，热路径
     * 不出现任何搜索。</p>
     */
    private static GlobalSearchScope moduleScope(Project project, VirtualFile moduleRoot) {
        return GlobalSearchScopes.directoryScope(project, moduleRoot, true);
    }

    /** 模块布局：模块根目录 + 其资源目录（模块没有 {@code src/main/resources} 时为 null）。 */
    private static final class ModuleLayout {
        final VirtualFile root;
        final @Nullable VirtualFile resourcesDir;

        ModuleLayout(VirtualFile root, @Nullable VirtualFile resourcesDir) {
            this.root = root;
            this.resourcesDir = resourcesDir;
        }
    }

    /** 模块资源目录本体 + META-INF，不越出该模块范围。 */
    private static boolean scanResourcesDir(VirtualFile resourcesDir) {
        try {
            VirtualFile metaInf = resourcesDir.findChild(META_INF_DIR);
            for (VirtualFile dir : new VirtualFile[]{resourcesDir, metaInf}) {
                if (dir == null) continue;
                for (VirtualFile child : dir.getChildren()) {
                    if (!child.isDirectory() && isNamingConfigFile(child.getName())
                            && indicatesComponentPath(readText(child))) return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean scanProjectConfigs(Project project) {
        try {
            return applicationConfigMentions(project)
                    || configFileMentionsNamingStrategyKey(project, GlobalSearchScope.projectScope(project));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Spring 配置族（{@code application*} / {@code bootstrap*}）按扩展名索引找（能覆盖 Boot 的连字符键 {@code naming.implicit-strategy}）。 */
    private static boolean applicationConfigMentions(Project project) {
        try {
            GlobalSearchScope scope = GlobalSearchScope.projectScope(project);
            for (String ext : CONFIG_EXTENSIONS) {
                for (VirtualFile file : FilenameIndex.getAllFilesByExt(project, ext, scope)) {
                    if (isSpringConfigFile(file.getName()) && indicatesComponentPath(readText(file))) {
                        return true;
                    }
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 按<b>设置键</b>词索引找 {@code scope} 里的命名策略声明。
     *
     * <p>{@code implicit_naming_strategy} 是单个标识符词，词索引能命中
     * {@code hibernate.implicit_naming_strategy} / {@code spring.jpa.properties.hibernate.implicit_naming_strategy}
     * 这类点分写法，且<b>不限文件类型</b>——{@code persistence.xml} / {@code orm.xml} / 自定义 properties 一并覆盖
     * （按文件名查表只能覆盖已知文件名）。命中后读该文件文本再走同一判据。</p>
     *
     * @param scope 搜索范围：工程级档传 {@code projectScope}；模块档传 {@link #moduleScope}（模块子树）——
     *              <b>判据一字不改，只收范围</b>，两档因此不会因为「谁看得到哪些文件」而给出不同结论。
     */
    private static boolean configFileMentionsNamingStrategyKey(Project project, GlobalSearchScope scope) {
        PsiSearchHelper helper = PsiSearchHelper.getInstance(project);
        short context = (short) (UsageSearchContext.IN_CODE | UsageSearchContext.IN_STRINGS
            | UsageSearchContext.IN_COMMENTS | UsageSearchContext.IN_PLAIN_TEXT);
        boolean[] found = {false};
        helper.processElementsWithWord((TextOccurenceProcessor) (element, offset) -> {
            var file = element.getContainingFile();
            if (file != null && indicatesComponentPath(file.getText())) {
                found[0] = true;
                return false;
            }
            return true;
        }, scope, NAMING_STRATEGY_KEY, context, true);
        return found[0];
    }

    /**
     * <b>源码里的代码式配置</b>——用词索引找命名策略类名。
     *
     * <p>为什么不能靠读文件：{@code ImplicitNamingStrategyComponentPathImpl} 出现在 Java 源码里
     * （{@code props.put(...)} / {@code setImplicitNamingStrategy(...)}），而 {@code application*.yml} 扫描看不见它。
     * 词索引是 O(命中) 的，比遍历模块内全部 {@code .java} 便宜得多。</p>
     *
     * @param scope 搜索范围：工程级档传 {@code projectScope}；模块档传 {@link #moduleScope}（模块子树）。
     *              范围收窄是本轮 W1 的核心——20261201 之前模块档根本不跑这一路，于是「源码实体 + 代码式命名
     *              配置」的工程被判成无前缀。
     */
    private static boolean sourcesReferenceComponentPathStrategy(Project project, GlobalSearchScope scope) {
        try {
            PsiSearchHelper helper = PsiSearchHelper.getInstance(project);
            short context = (short) (UsageSearchContext.IN_CODE | UsageSearchContext.IN_STRINGS);
            for (String className : COMPONENT_PATH_CLASS_NAMES) {
                boolean[] found = {false};
                helper.processElementsWithWord((TextOccurenceProcessor) (element, offset) -> {
                    if (element.getContainingFile() instanceof PsiJavaFile) {
                        found[0] = true;
                        return false;
                    }
                    return true;
                }, scope, className, context, true);
                if (found[0]) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 自定义组件路径策略须同时参与隐式命名并读取 AttributePath 父段/全路径；只改表名的不认。
     * 纯文本特征不解析控制流；依赖 JAR 内无源码的自定义实现、非下划线连接符仍是已知边界。
     */
    private static boolean projectHasCustomComponentPathStrategy(Project project) {
        try {
            PsiSearchHelper helper = PsiSearchHelper.getInstance(project);
            short context = (short) (UsageSearchContext.IN_CODE | UsageSearchContext.IN_STRINGS);
            for (String type : NAMING_STRATEGY_TYPES) {
                boolean[] found = {false};
                helper.processElementsWithWord((TextOccurenceProcessor) (element, offset) -> {
                    var file = element.getContainingFile();
                    if (file instanceof PsiJavaFile && looksLikeComponentPathStrategy(file.getText())) {
                        found[0] = true;
                        return false;
                    }
                    return true;
                }, GlobalSearchScope.projectScope(project), type, context, true);
                if (found[0]) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean looksLikeComponentPathStrategy(String text) {
        if (!text.contains(ATTRIBUTE_PATH_TYPE)) return false;
        for (String marker : ATTRIBUTE_PATH_WALK_MARKERS) if (text.contains(marker)) return true;
        return false;
    }

    private static boolean isNamingConfigFile(String name) {
        return isSpringConfigFile(name) || JPA_CONFIG_FILE_NAMES.contains(name);
    }

    /** Spring Boot 配置文件判定：{@code application*} / {@code bootstrap*} + 三个扩展名（见 {@link #CONFIG_FILE_PREFIXES}）。 */
    private static boolean isSpringConfigFile(String name) {
        for (String prefix : CONFIG_FILE_PREFIXES) {
            if (name.startsWith(prefix)) {
                for (String ext : CONFIG_EXTENSIONS) {
                    if (name.endsWith("." + ext)) return true;
                }
            }
        }
        return false;
    }

    private static String readText(VirtualFile file) {
        try {
            return VfsUtilCore.loadText(file);
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * 纯文本判定（可单测）：配置文本里出现组件路径命名策略的任一写法即命中。
     *
     * <p>先剔除整行注释（{@code #} / {@code !} 起首，覆盖 properties 与 yml 两种注释形态）——被注释掉的
     * 配置不是生效配置，把它当命中会把工程判定反。</p>
     */
    public static boolean indicatesComponentPath(String text) {
        StringBuilder active = new StringBuilder();
        boolean first = true;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("#") || trimmed.startsWith("!")) continue;
            if (!first) active.append('\n');
            active.append(line);
            first = false;
        }
        for (String marker : COMPONENT_PATH_MARKERS) {
            if (containsIgnoreCase(active.toString(), marker)) return true;
        }
        return false;
    }

    /** Kotlin {@code contains(ignoreCase = true)} 等价（区域无关大小写比对）。 */
    private static boolean containsIgnoreCase(String haystack, String needle) {
        if (haystack.length() < needle.length()) return false;
        for (int i = 0; i + needle.length() <= haystack.length(); i++) {
            if (haystack.regionMatches(true, i, needle, 0, needle.length())) return true;
        }
        return false;
    }

    /**
     * 纯路径判定（可单测）：自 {@code anchorPath} 向上找最近一个「含模块标记文件」的目录。
     *
     * @param anchorPath 实体文件的绝对路径（{@code /} 分隔）
     * @param isModuleDir 判定某目录是否为模块根（真实实现查 {@code pom.xml}/{@code build.gradle*} 是否存在）
     * @return 模块根路径；一路到根都没命中返回 null
     */
    @Nullable
    public static String nearestModuleRootPath(@NotNull String anchorPath, @NotNull Predicate<String> isModuleDir) {
        int idx = anchorPath.lastIndexOf('/');
        String dir = idx < 0 ? "" : anchorPath.substring(0, idx);
        while (!dir.isEmpty()) {
            if (isModuleDir.test(dir)) return dir;
            int parentIdx = dir.lastIndexOf('/');
            String parent = parentIdx < 0 ? "" : dir.substring(0, parentIdx);
            if (parent.equals(dir)) return null;
            dir = parent;
        }
        return null;
    }
}
