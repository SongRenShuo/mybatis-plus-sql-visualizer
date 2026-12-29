// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/OracleLimitShapeProbe.kt 整文件移植
package cn.song.mybatisplus.visualizer.sql;

import cn.song.mybatisplus.visualizer.util.FatalErrors;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.LibraryOrderEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.search.GlobalSearchScope;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只在 Oracle 方言上探测并装上下文——<b>非 Oracle 走原路，零成本零产物变化</b>。
 *
 * <p>{@code OracleDialect} 是单例（无 Project），故形态只能从环境读；探测代价（库条目 + 类查询 +
 * 有界配置扫描）只在这一个方言上付一次（且 {@link OracleLimitShapeProbe} 有缓存）。</p>
 *
 * <p>k2j 移植注：master 的 {@code internal fun Dialect.withResolvedLimitShape} /
 * {@code internal fun Dialect.resolvedLimitShape} 两个扩展函数按 {@code XxxKt} 惯例并入本类为静态方法
 * （唯一宿主就是 Oracle 探测链，独立 OracleLimitShapeProbeKt 无意义）。</p>
 */
public final class OracleLimitShapeProbe {

    private OracleLimitShapeProbe() {
    }

    // ------------------------------------------------------------------
    // Dialect 扩展函数（master 两个 internal 扩展的静态承载）
    // ------------------------------------------------------------------

    /**
     * 只在 Oracle 方言上探测并装上下文——非 Oracle 走原路，零成本零产物变化。
     *
     * @param project 当前预览来源工程的 Project；null = 无工程上下文 → 不装（回落 {@code FETCH}）
     */
    public static <T> T withResolvedLimitShape(@NotNull Dialect dialect, @Nullable Project project,
                                               @NotNull java.util.function.Supplier<T> body) {
        if (dialect == OracleDialect.INSTANCE) {
            return OracleLimitShapeContext.withShape(resolve(project), body);
        }
        return body.get();
    }

    /**
     * 本方言在 {@code project} 下的形态判定结果（非 Oracle 恒 {@link OracleLimitShape#UNKNOWN} → 不包装）。
     *
     * <p>用于<b>渲染之外的判定</b>（如「包装形态下 {@code ?} 的出现序与尾段相反，参数来源要跟着换序」）：
     * 探测结果有缓存，反复取同一工程不重复扫库。</p>
     */
    @NotNull
    public static OracleLimitShape resolvedLimitShape(@NotNull Dialect dialect, @Nullable Project project) {
        return dialect == OracleDialect.INSTANCE ? resolve(project) : OracleLimitShape.UNKNOWN;
    }

    // ------------------------------------------------------------------
    // 探测链
    // ------------------------------------------------------------------

    /** {@code hibernate-core} 在库条目名里的版本段（{@code hibernate-core:5.6.4.Final} / {@code hibernate-core-5.6.4.Final}）。 */
    private static final Pattern HIBERNATE_CORE_VERSION =
            Pattern.compile("hibernate-core[-:]v?(\\d+(?:\\.\\d+)*)", Pattern.CASE_INSENSITIVE);

    /** 配置里的点分/等号键（properties、{@code spring.jpa.properties} 扁平写法、{@code application.yml} 点分写法）。 */
    private static final Pattern HIBERNATE_DIALECT_KEY =
            Pattern.compile("(?i)hibernate\\.dialect[\"']?\\s*[:=]\\s*[\"']?([A-Za-z0-9_.$]+)");

    /** {@code persistence.xml} / {@code hibernate.cfg.xml} 的属性写法：{@code <property name="hibernate.dialect" value="…"/>}。 */
    private static final Pattern HIBERNATE_DIALECT_XML =
            Pattern.compile("(?i)name\\s*=\\s*[\"']hibernate\\.dialect[\"'][^>]*?value\\s*=\\s*[\"']([A-Za-z0-9_.$]+)[\"']");

    /** YAML 嵌套块里的 {@code hibernate:} 行。 */
    private static final Pattern HIBERNATE_BLOCK = Pattern.compile("^\\s*hibernate\\s*:\\s*$");

    /** YAML 嵌套块里的 {@code dialect: <类名>} 行。 */
    private static final Pattern DIALECT_LINE =
            Pattern.compile("^\\s*dialect\\s*:\\s*[\"']?([A-Za-z0-9_.$]+)", Pattern.CASE_INSENSITIVE);

    /** 旧版 Oracle 方言类（8i/9i/10g；Hibernate 没有 11g 方言类，11g 工程配 10g）。 */
    private static final Pattern LEGACY_ORACLE_DIALECT =
            Pattern.compile("(?i)\\boracle(?:8i|9i|10g)");

    /** 12c 起的 Oracle 方言类（含裸 {@code OracleDialect}——6.x 起它即「最低 12c」）。 */
    private static final Pattern MODERN_ORACLE_DIALECT =
            Pattern.compile("(?i)\\boracle(?:12c|18c|19c|21c|23ai)|dialect\\.oracledialect");

    /** 参与 Oracle 版本维度扫描的 JPA/Hibernate 标准文件（{@code application*} / {@code bootstrap*} 另按前缀收）。 */
    private static final List<String> JPA_CONFIG_FILE_NAMES = List.of("persistence.xml", "hibernate.cfg.xml");

    private static final List<String> CONFIG_EXTENSIONS = List.of("yml", "yaml", "properties");

    private static final int MAX_CONFIG_FILES = 24;
    private static final int MAX_TEXT_CHARS = 262_144;

    private static final class Slot {
        final WeakReference<Project> project;
        final long stamp;
        final long atMs;
        final OracleLimitShape shape;

        Slot(WeakReference<Project> project, long stamp, long atMs, OracleLimitShape shape) {
            this.project = project;
            this.stamp = stamp;
            this.atMs = atMs;
            this.shape = shape;
        }
    }

    private static volatile Slot slot = null;

    /** 缓存 TTL（结构版本覆盖不到「改已有配置正文」，靠它兜住；照 {@code ProjectDialectEvidence} 同口径）。 */
    public static volatile long ttlMs = 30_000L;

    /** 时钟（测试缝）。 */
    public static volatile java.util.function.LongSupplier clockMs = System::currentTimeMillis;

    /**
     * 真实探测闸（单测默认关闭，语义用例走 {@link #configFilesForTest} / {@link #shapeForTest} 缝）。
     *
     * <p>为什么连<b>库条目与类查询</b>也一起关：单测环境的 classpath 是插件测试自身（平台 jar + 测试依赖），
     * 不是用户工程——放它去读会得到「本仓/平台的」事实，把别人的断言污染成任意档
     * （与 {@code ProjectDialectEvidence.enabled} 同口径）。探测途径本身由用例显式开闸验证。</p>
     */
    public static volatile boolean enabled =
            ApplicationManager.getApplication() == null || !ApplicationManager.getApplication().isUnitTestMode();

    /** 测试缝：配置文件替身（null = 走真实扫描）。 */
    public static volatile Function<Project, List<ProjectDialectEvidence.ConfigFile>> configFilesForTest = null;

    /**
     * 测试缝：直接指定探测结果（null = 走真实链路）。
     *
     * <p>用于「形态未知」这一格——单测环境的 classpath 是<b>插件测试自身</b>的，不是用户工程，
     * 真实链路可能读到与本仓无关的 {@code javax/jakarta.persistence}，结论不可控。</p>
     */
    public static volatile Function<Project, OracleLimitShape> shapeForTest = null;

    /**
     * 解析工程（更准确说是「本工程已解析的依赖/配置」）的 Oracle 分页形态。
     *
     * @param project 预览来源工程；null / 已释放 → {@link OracleLimitShape#UNKNOWN}（回落现行为）
     */
    @NotNull
    public static OracleLimitShape resolve(@Nullable Project project) {
        if (project == null || project.isDisposed()) {
            return OracleLimitShape.UNKNOWN;
        }
        long stamp;
        try {
            stamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
        } catch (Throwable t) {
            stamp = -1L;
        }
        long now = clockMs.getAsLong();
        Slot current = slot;
        if (current != null
                && current.project.get() == project
                && current.stamp == stamp
                && now - current.atMs >= 0
                && now - current.atMs < ttlMs) {
            return current.shape;
        }
        OracleLimitShape shape;
        try {
            Function<Project, OracleLimitShape> forced = shapeForTest;
            if (forced != null) {
                OracleLimitShape result = forced.apply(project);
                shape = result != null ? result : OracleLimitShape.UNKNOWN;
            } else if (!enabled) {
                shape = OracleLimitShape.UNKNOWN; // 单测模式的 classpath 不是用户工程，一律不猜
            } else {
                shape = cn.song.mybatisplus.visualizer.util.ReadActionCompatKt
                        .computeReadAction(() -> probe(project));
            }
        } catch (Throwable t) {
            // BannedApi 口径：fatal（OOM / 类加载失败等）必须重抛，不得吞成「形态未知」
            if (FatalErrors.isFatal(t)) {
                throw t;
            }
            shape = OracleLimitShape.UNKNOWN;
        }
        slot = new Slot(new WeakReference<>(project), stamp, now, shape);
        return shape;
    }

    /** 只有缓存命中才返回（EDT 路径可用：绝不触发扫描）。 */
    @Nullable
    public static OracleLimitShape cachedOrNull(@Nullable Project project) {
        if (project == null) {
            return null;
        }
        Slot current = slot;
        if (current == null || current.project.get() != project) {
            return null;
        }
        if (clockMs.getAsLong() - current.atMs > ttlMs) {
            return null;
        }
        return current.shape;
    }

    /** 三档链式探测（调用方已持有读锁）。 */
    private static OracleLimitShape probe(Project project) {
        // ① 依赖里的 hibernate-core 版本（最强：直接是编译期坐标）
        HibernateMajor majorFromLibrary = null;
        String libraryVersion = null;
        try {
            LibraryProbeResult r = hibernateMajorFromLibraries(project);
            majorFromLibrary = r.major;
            libraryVersion = r.version;
        } catch (Throwable ignored) {
            // getOrDefault(null to null) 等价
        }
        // ② 命名空间（次强；① 命中即不再问）
        HibernateMajor majorFromNamespace = null;
        String namespaceNote = null;
        if (majorFromLibrary == null) {
            majorFromNamespace = hibernateMajorFromNamespace(project);
        }
        HibernateMajor major = majorFromLibrary != null ? majorFromLibrary : majorFromNamespace;
        LimitShapeSource majorSource = majorFromLibrary != null
                ? LimitShapeSource.HIBERNATE_LIBRARY
                : (majorFromNamespace != null ? LimitShapeSource.JPA_NAMESPACE : LimitShapeSource.UNKNOWN);
        // ③ 配置里的 hibernate.dialect（只给 Oracle 版本维度）
        String dialectClass = hibernateDialectClass(project);
        OracleServerVersion oracleVersion = oracleVersionOf(dialectClass);
        OracleLimitShape shape = new OracleLimitShape(
                major,
                majorSource,
                oracleVersion,
                oracleVersion != null ? LimitShapeSource.DIALECT_CONFIG : LimitShapeSource.UNKNOWN);
        if (Boolean.getBoolean("mpv.debug.oracleLimitShape")) {
            System.out.println(
                    "[OracleLimitShape] " + shape.describe() + " libraryVersion=" + libraryVersion
                            + " dialectClass=" + dialectClass + " namespace=" + namespaceNote);
        }
        return shape;
    }

    private static final class LibraryProbeResult {
        final HibernateMajor major;
        final String version;

        LibraryProbeResult(HibernateMajor major, String version) {
            this.major = major;
            this.version = version;
        }
    }

    /**
     * ① 读 IDE 已解析的库条目名里的 {@code hibernate-core} 版本。
     *
     * <p>多处命中且<b>大版本不一致</b> → (null, null)（不猜，继续下一档）。</p>
     */
    private static LibraryProbeResult hibernateMajorFromLibraries(Project project) {
        LinkedHashSet<String> versions = new LinkedHashSet<>();
        // 逐模块取库条目（**不是** `OrderEnumerator.orderEntries(project)`：那个枚举面不含模块挂的
        // 依赖库，实测拿不到 `Maven: org.hibernate:hibernate-core:5.6.4.Final` 这类条目名）。
        for (Module module : ModuleManager.getInstance(project).getModules()) {
            for (com.intellij.openapi.roots.OrderEntry entry : ModuleRootManager.getInstance(module).getOrderEntries()) {
                if (entry instanceof LibraryOrderEntry libraryEntry) {
                    String name = libraryEntry.getLibraryName();
                    if (name == null) {
                        continue;
                    }
                    Matcher m = HIBERNATE_CORE_VERSION.matcher(name);
                    if (m.find()) {
                        versions.add(m.group(1));
                    }
                }
            }
        }
        LinkedHashSet<HibernateMajor> majors = new LinkedHashSet<>();
        for (String version : versions) {
            HibernateMajor major = hibernateMajorOf(version);
            if (major != null) {
                majors.add(major);
            }
        }
        if (majors.size() == 1) {
            String first = versions.isEmpty() ? null : versions.iterator().next();
            return new LibraryProbeResult(majors.iterator().next(), first);
        }
        return new LibraryProbeResult(null, null);
    }

    /**
     * ② {@code jakarta.persistence} vs {@code javax.persistence} 命名空间。
     *
     * <p>只有<b>恰好一档在场</b>才给结论：6.0/6.1 早期与 {@code hibernate-core-jakarta} 变体存在混搭，两档同时
     * 可解析时不猜（§三-4「不可靠点」已登记）。</p>
     */
    private static HibernateMajor hibernateMajorFromNamespace(Project project) {
        try {
            JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
            GlobalSearchScope scope = GlobalSearchScope.allScope(project);
            boolean jakarta;
            try {
                jakarta = facade.findClass("jakarta.persistence.Entity", scope) != null;
            } catch (Throwable t) {
                jakarta = false;
            }
            boolean javax;
            try {
                javax = facade.findClass("javax.persistence.Entity", scope) != null;
            } catch (Throwable t) {
                javax = false;
            }
            if (jakarta && !javax) {
                return HibernateMajor.H6;
            }
            if (javax && !jakarta) {
                return HibernateMajor.H5;
            }
            return null;
        } catch (Throwable ignored) {
            return null; // getOrNull 语义
        }
    }

    /** ③ 配置里 {@code hibernate.dialect} 的类名（多个文件取值不一致 → null，不猜）。 */
    private static String hibernateDialectClass(Project project) {
        try {
            Function<Project, List<ProjectDialectEvidence.ConfigFile>> seam = configFilesForTest;
            List<ProjectDialectEvidence.ConfigFile> files =
                    seam != null ? seam.apply(project) : readConfigFiles(project);
            LinkedHashSet<String> values = new LinkedHashSet<>();
            for (ProjectDialectEvidence.ConfigFile file : files) {
                String value = hibernateDialectClassIn(file.text());
                if (value != null) {
                    values.add(value);
                }
            }
            return values.size() == 1 ? values.iterator().next() : null;
        } catch (Throwable ignored) {
            return null; // getOrNull 语义
        }
    }

    /** 有界读取配置文件（复用 {@code ProjectDialectEvidence} 的有界扫描：测试资源不参与、读失败静默跳过）。 */
    private static List<ProjectDialectEvidence.ConfigFile> readConfigFiles(Project project) {
        return ProjectDialectEvidence.readProjectTexts(
                project,
                null,
                MAX_CONFIG_FILES,
                file -> {
                    String name = file.getName().toLowerCase();
                    return isSpringConfigName(name) || JPA_CONFIG_FILE_NAMES.contains(name);
                },
                JPA_CONFIG_FILE_NAMES,
                CONFIG_EXTENSIONS,
                MAX_TEXT_CHARS);
    }

    private static boolean isSpringConfigName(String name) {
        String stem = name;
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            stem = name.substring(0, dot);
        }
        String ext = dot >= 0 ? name.substring(dot + 1) : "";
        return (stem.equals("application") || stem.equals("bootstrap")
                || stem.startsWith("application-") || stem.startsWith("bootstrap-"))
                && CONFIG_EXTENSIONS.contains(ext);
    }

    // ------------------------------------------------------------------
    // 纯函数（可脱离 IDE 单测）
    // ------------------------------------------------------------------

    /** 版本号 → 大版本档：{@code 5.6.4.Final} → H5、{@code 6.3.1.Final} → H6；判不出 null。 */
    @Nullable
    public static HibernateMajor hibernateMajorOf(@Nullable String version) {
        if (version == null) {
            return null;
        }
        String trimmed = version.trim();
        int dot = trimmed.indexOf('.');
        String head = dot >= 0 ? trimmed.substring(0, dot) : trimmed;
        Integer major;
        try {
            major = Integer.valueOf(head);
        } catch (NumberFormatException e) {
            return null;
        }
        if (major == 5) {
            return HibernateMajor.H5;
        }
        // 6.x 及以上一律 H6：Oracle 12c+ 都走 OFFSET…FETCH，与 6.x 同形
        if (major >= 6) {
            return HibernateMajor.H6;
        }
        // 4.x 及更早：ROWNUM 更老形态（`rownum < n+1` 等），本册不猜
        return null;
    }

    /**
     * 配置文本 → {@code hibernate.dialect} 类名（三种写法；被注释掉的行不算生效配置）。
     *
     * <p>覆盖：{@code hibernate.dialect: org.hibernate.dialect.Oracle12cDialect}（yml 点分/properties）、
     * {@code <property name="hibernate.dialect" value="…"/>}（persistence.xml）、
     * {@code hibernate:} + 更深缩进 {@code dialect: …}（{@code spring.jpa.properties} 嵌套块）。</p>
     */
    @Nullable
    public static String hibernateDialectClassIn(@NotNull String text) {
        StringBuilder active = new StringBuilder(text.length());
        for (String line : text.split("\n", -1)) {
            String trimmed = stripLeadingWhitespace(line);
            if (trimmed.startsWith("#") || trimmed.startsWith("!")) {
                continue;
            }
            active.append(line).append('\n');
        }
        String activeText = active.toString();
        Matcher xml = HIBERNATE_DIALECT_XML.matcher(activeText);
        if (xml.find()) {
            return xml.group(1);
        }
        Matcher key = HIBERNATE_DIALECT_KEY.matcher(activeText);
        if (key.find()) {
            return key.group(1);
        }
        // YAML 嵌套块：`hibernate:` 之后、缩进更深的 `dialect:`
        List<String> lines = activeText.lines().toList();
        for (int index = 0; index < lines.size(); index++) {
            if (!HIBERNATE_BLOCK.matcher(lines.get(index)).matches()) {
                continue;
            }
            int baseIndent = indentOf(lines.get(index));
            for (int next = index + 1; next < lines.size(); next++) {
                String candidate = lines.get(next);
                if (candidate.isBlank()) {
                    continue;
                }
                int indent = indentOf(candidate);
                if (indent <= baseIndent) {
                    break;
                }
                Matcher m = DIALECT_LINE.matcher(candidate);
                if (m.find()) {
                    return m.group(1);
                }
            }
        }
        return null;
    }

    private static String stripLeadingWhitespace(String line) {
        int i = 0;
        while (i < line.length() && Character.isWhitespace(line.charAt(i))) {
            i++;
        }
        return line.substring(i);
    }

    private static int indentOf(String line) {
        int i = 0;
        while (i < line.length() && Character.isWhitespace(line.charAt(i))) {
            i++;
        }
        return i;
    }

    /**
     * Oracle 方言类名 → 服务端版本档。
     *
     * <p>{@code Oracle8i/9i/10g} → ≤11g（Hibernate 没有 11g 方言类，11g 工程配 10g）；
     * {@code Oracle12c/18c/19c/21c/23ai} 与裸 {@code org.hibernate.dialect.OracleDialect}（6.x 起即「最低 12c」）→ ≥12c；
     * 非 Oracle 类/null → null。</p>
     */
    @Nullable
    public static OracleServerVersion oracleVersionOf(@Nullable String dialectClassName) {
        if (dialectClassName == null) {
            return null;
        }
        String name = dialectClassName.trim();
        if (name.isEmpty()) {
            return null;
        }
        if (LEGACY_ORACLE_DIALECT.matcher(name).find()) {
            return OracleServerVersion.AT_MOST_11G;
        }
        if (MODERN_ORACLE_DIALECT.matcher(name).find()) {
            return OracleServerVersion.AT_LEAST_12C;
        }
        return null;
    }

    /** 用例隔离：清缓存、清缝、恢复默认。 */
    public static void resetForTest() {
        slot = null;
        configFilesForTest = null;
        shapeForTest = null;
        enabled = ApplicationManager.getApplication() == null || !ApplicationManager.getApplication().isUnitTestMode();
        ttlMs = 30_000L;
        clockMs = System::currentTimeMillis;
        OracleLimitShapeContext.clearForTest();
    }
}
