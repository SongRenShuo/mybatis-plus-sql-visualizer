package cn.song.mybatisplus.visualizer.update;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 磁盘上的一份「本插件」副本（T-MultiCopy T1）。
 *
 * <p>判据只有一条：**描述符里的 {@code <id>} 逐字等于 {@link UpdateSource#PLUGIN_ID}**——不按目录名猜
 * （{@code .backup-mybatis-beta1-20261205} 这类点号目录的目录形态与正常安装逐字相同，平台照常把它当插件加载，
 * 见计划 §2.3/§十）。</p>
 *
 * @param dir     副本目录（{@code plugins/} 的**直接子目录**，可能是点号开头）。
 * @param jar     携带描述符的那个 jar（{@code lib/} 下的 {@code *.jar}）；描述符来自目录根 {@code META-INF/plugin.xml} 时为 null。
 * @param version 描述符里的 {@code <version>}；缺失时为空串（id 已逐字匹配，仍算本插件副本）。
 */
record PluginCopy(@NotNull Path dir, @Nullable Path jar, @NotNull String version) {
}

/**
 * 一次副本体检的结果（T-MultiCopy T1）。
 *
 * <p>纯 Java 记录 + 派生只读属性（Kotlin data class 的 {@code get()} 计算属性在此展开为方法）。
 * master 侧为公开 data class（UpdateSection 跨包消费）——k2j 前轮误降包私有导致
 * {@code config.UpdateSection} 的跨包 import 编译必红（2026-12-15 接力代理 javac 实证），
 * 订正回 public。</p>
 *
 * @param formal 目录名恰为 {@link UpdateSource#INSTALL_DIR_NAME} 的那一份（平台惯例的正式安装目录）。
 * @param others 其余全部命中项——正是「同 id 多副本」的元凶集合。
 */
record Copies(@Nullable PluginCopy formal, @NotNull List<PluginCopy> others) {

    /** 多副本现场：{@code others} 非空即为「同 id 多副本」（正式目录在不在都算）。 */
    boolean hasDuplicates() {
        return !others.isEmpty();
    }

    /** 正式目录缺失但插件仍在跑（真机 13:04/13:16 那两次加载只能来自 {@code .backup-*}）。 */
    boolean formalMissingButOthersPresent() {
        return formal == null && !others.isEmpty();
    }
}

/**
 * 同 id 插件副本体检与一键隔离（T-MultiCopy T1 + T3 隔离动作）。
 *
 * <p><b>为什么需要</b>（计划 §三 R1/R4）：{@code plugins/} 下出现两份以上携带同一 {@code <id>} 的目录时，
 * 平台动态卸载只排掉「一份」描述符 → 后置校验失败 → {@code unloaded=false} → 我们按设计回退重启脚本；
 * 平台「卸载」也只删描述符自己那一个路径，N 份副本就要卸载 N 次，中间每次重启都会被剩下的副本装回来
 * （真机读数：13:12 两份备份 → 13:32 只剩一份，加载版本 beta.2 → beta.1）。所以把
 * 「单副本唯一性」做成安装前的可观测前置条件：先体检，再决定能不能进卸载分支。</p>
 *
 * <p><b>扫描口径</b>（T1）：</p>
 * <ul>
 * - 只扫 {@link PathManager#getPluginsDir} 的**直接子目录，含点号开头**——263 的
 *   {@code PluginDescriptorLoader.loadDescriptorsFromDir} 反编译只有 {@code Files.isDirectory} +
 *   {@code Files.newDirectoryStream}，**没有任何点号前缀过滤**（计划 §十），所以 {@code .backup-*} 必须被认出来；
 * - 对每个子目录找描述符，两形态：① 目录根 {@code META-INF/plugin.xml}；② {@code lib/} 下的 {@code *.jar} 内
 *   {@code META-INF/plugin.xml}（IPGP buildPlugin 布局，与 {@link DynamicInstallSupport#validateArtifact} 同序）；
 * - 读取有界（单文件 {@link #MAX_DESCRIPTOR_BYTES}，超限跳过该候选），损坏 zip / 不可读目录只跳过并记
 *   {@code LOG.info}，**任何单点异常都不得让整次扫描抛**（体检是安装前置门，抛了就等于把安装卡死）。
 * </ul>
 *
 * <p><b>隔离</b>（T3 后半）：把 {@link Copies#others} 逐个移到
 * {@code <config>/mpvs-quarantine/<yyyyMMdd-HHmmss>/<原目录名>}——**移出 plugins 根之外、不删除用户数据**
 * （计划 §七「不删除用户任何备份目录」）。安全校验：每个源目录 {@code toRealPath()} 必须仍在
 * {@code pluginsDir.toRealPath()} 之下且是其直接子目录，目标必须落在隔离根之下，越界一律
 * {@code SecurityException}（调用方处理）。先全量校验再动手，避免「移了一半」的半死态。</p>
 *
 * <p>纯 JVM 文件操作（唯一平台依赖 {@code PathManager} 取默认参数、{@code Logger} 记日志），单测直接覆盖；
 * 文件系统调用是同步快照，调用方放 BGT（不新增 EDT 工作，计划 §四 T1「性能」）。</p>
 */
public final class PluginCopies {

    private static final Logger LOG = Logger.getInstance(PluginCopies.class);

    private PluginCopies() {
    }

    /** 隔离根目录名（在配置目录下，即 {@code plugins/} 根之外）。 */
    static final String QUARANTINE_DIR_NAME = "mpvs-quarantine";

    /**
     * 单份 {@code plugin.xml} 读取上限。
     *
     * <p><b>不能用「KB 级」估</b>：本插件的描述符实测 **114,676 字节**（Marketplace 全量描述 + 中文条目都写在
     * {@code plugin.xml} 里），早期按 64KB 设上限，{@code readBounded} 直接返回 null → 一个副本都认不出来 →
     * 前置门形同不存在（2026-12-08 沙盒真机实证）。现与 {@link DynamicInstallSupport#MAX_DESCRIPTOR_XML_BYTES}
     * 对齐取 1 MiB，并由 {@code PluginCopiesTest} 的「大描述符」用例与一致性断言双守。</p>
     */
    public static final int MAX_DESCRIPTOR_BYTES = DynamicInstallSupport.MAX_DESCRIPTOR_XML_BYTES;

    /** jar 内描述符精确路径查不到时的兜底扫描条目上限。 */
    private static final int MAX_INNER_ENTRIES = 2000;

    /** 隔离目标重名时的序号尝试上限（防病态死循环）。 */
    private static final int MAX_TARGET_ATTEMPTS = 1000;

    private static final Pattern ID_TAG = Pattern.compile("<id>(.*?)</id>", Pattern.DOTALL);
    private static final Pattern VERSION_TAG = Pattern.compile("<version>(.*?)</version>", Pattern.DOTALL);

    private static final DateTimeFormatter STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /**
     * 副本体检（纯文件读取）。
     *
     * @param pluginsDir 插件根目录（默认取平台 {@code PathManager.getPluginsDir()}；单测注入临时目录）。
     * @param pluginId 本插件 id，必须逐字相等才算命中（默认 {@link UpdateSource#PLUGIN_ID}）。
     * @return {@link Copies}：目录名恰为 {@link UpdateSource#INSTALL_DIR_NAME} 的进 {@link Copies#formal()}，
     *     其余进 {@link Copies#others()}。插件根不存在/不可读时返回「空现场」（{@code formal=null, others=[]}），不抛。
     */
    @NotNull
    public static Copies detect(@NotNull Path pluginsDir, @NotNull String pluginId) {
        List<PluginCopy> hits = new ArrayList<>();
        for (Path dir : listChildDirs(pluginsDir)) {
            try {
                PluginCopy copy = inspect(dir, pluginId);
                if (copy != null) {
                    hits.add(copy);
                }
            } catch (Exception e) {
                // 单个子目录异常只跳过（权限、坏链、并发删除），不影响整次体检
                LOG.info("plugin copies: skip " + dir.getFileName() + " ("
                    + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            }
        }
        PluginCopy formal = null;
        for (PluginCopy hit : hits) {
            String name = hit.dir().getFileName() != null ? hit.dir().getFileName().toString() : "";
            if (UpdateSource.INSTALL_DIR_NAME.equals(name)) {
                formal = hit;
                break;
            }
        }
        List<PluginCopy> others = new ArrayList<>();
        for (PluginCopy hit : hits) {
            if (formal == null || !hit.dir().equals(formal.dir())) {
                others.add(hit);
            }
        }
        if (formal != null || !others.isEmpty()) {
            LOG.info("plugin copies: formal=" + (formal != null ? formal.version() + "@" + fileNameOf(formal.dir()) : "<missing>")
                + " others=" + others.size() + " " + describeOthers(others));
        }
        return new Copies(formal, others);
    }

    /** Kotlin 默认参数等价重载。 */
    @NotNull
    public static Copies detect() {
        return detect(PathManager.getPluginsDir(), UpdateSource.PLUGIN_ID);
    }

    /** {@link #detect(Path, String)} 的只省 pluginId 重载。 */
    @NotNull
    public static Copies detect(@NotNull Path pluginsDir) {
        return detect(pluginsDir, UpdateSource.PLUGIN_ID);
    }

    /**
     * 一键隔离（T3 后半）：把 {@code others} 逐个移到
     * {@code <config>/mpvs-quarantine/<stamp>/<原目录名>}，返回落点根（即 {@code <stamp>} 那一层）。
     *
     * <p>目标根固定为 {@code PathManager.getConfigDir()/mpvs-quarantine}——正常布局下配置目录就是
     * {@code plugins/} 的父目录，因此落点天然在**插件根之外**（平台不会再把它当插件目录扫）。</p>
     *
     * <p>安全校验（全部通过后才动手，避免移一半的半死态）：</p>
     * <ul>
     * - 每个源目录 {@code toRealPath()} 必须仍在 {@code pluginsDir.toRealPath()} 之下，且是其**直接子目录**；
     * - 落点与 {@code stamp} 必须仍在隔离根之下（防路径穿越/误移）；
     * - 任一越界 → {@code SecurityException}（调用方处理，原目录一个都不动）。
     * </ul>
     *
     * <p>目标已存在（同名副本）时加 {@code -2}、{@code -3}… 序号后缀，**绝不覆盖**已有数据。
     * 目录移动优先 {@code Files.move}，跨盘（{@code FileSystemException}）回退 copy + delete。</p>
     *
     * @param others 待隔离副本（通常来自 {@link #detect} 的 {@link Copies#others()}）。
     * @param pluginsDir 插件根目录（默认平台值；单测注入临时目录）。
     * @param stamp 落点时间戳目录名（默认 {@link #defaultStamp()}；单测注入唯一值以免互相踩）。
     * @return 隔离落点根（{@code <config>/mpvs-quarantine/<stamp>}）。
     */
    @NotNull
    public static Path quarantine(@NotNull List<PluginCopy> others, @NotNull Path pluginsDir, @NotNull String stamp)
        throws IOException {
        Path quarantineRoot = defaultQuarantineRoot().toAbsolutePath().normalize();
        Path targetRoot = resolveInside(quarantineRoot, stamp);
        Path realPlugins;
        try {
            realPlugins = pluginsDir.toRealPath();
        } catch (IOException e) {
            throw new IOException("插件根不可解析，无法校验隔离边界: " + pluginsDir, e);
        }

        // 第一遍：全量校验（含目标名冲突预演），任一越界即整体拒绝
        List<Path[]> plan = new ArrayList<>();
        for (PluginCopy copy : others) {
            plan.add(new Path[]{copy.dir(), uniqueTarget(targetRoot, fileNameOf(copy.dir()))});
        }
        for (Path[] pair : plan) {
            Path source = pair[0];
            Path target = pair[1];
            Path realSource;
            try {
                realSource = source.toRealPath();
            } catch (IOException e) {
                throw new IOException("隔离源不可解析（可能已被删除）: " + source, e);
            }
            if (!realSource.startsWith(realPlugins) || realSource.equals(realPlugins)) {
                throw new SecurityException("隔离源不在插件根之下，拒绝移动: " + source);
            }
            if (!realSource.getParent().equals(realPlugins)) {
                throw new SecurityException("隔离源不是插件根的直接子目录，拒绝移动: " + source);
            }
            if (!target.toAbsolutePath().normalize().startsWith(quarantineRoot)) {
                throw new SecurityException("隔离目标不在隔离根之下，拒绝移动: " + target);
            }
        }

        // 第二遍：动手（先建落点根，再逐个移）
        Files.createDirectories(targetRoot);
        for (Path[] pair : plan) {
            moveOut(pair[0], pair[1]);
            LOG.info("plugin copies: quarantined " + fileNameOf(pair[0]) + " -> " + pair[1]);
        }
        return targetRoot;
    }

    /** Kotlin 默认参数等价重载。 */
    @NotNull
    public static Path quarantine(@NotNull List<PluginCopy> others) throws IOException {
        return quarantine(others, PathManager.getPluginsDir(), defaultStamp());
    }

    /** {@link #quarantine(List, Path, String)} 的只省 stamp 重载。 */
    @NotNull
    public static Path quarantine(@NotNull List<PluginCopy> others, @NotNull Path pluginsDir) throws IOException {
        return quarantine(others, pluginsDir, defaultStamp());
    }

    /** 落点时间戳（{@code yyyyMMdd-HHmmss}，本地时区）。 */
    @NotNull
    static String defaultStamp() {
        return LocalDateTime.now().format(STAMP_FORMAT);
    }

    /** 隔离根（{@code <config>/mpvs-quarantine}，插件根之外）。 */
    @NotNull
    static Path defaultQuarantineRoot() {
        return PathManager.getConfigDir().resolve(QUARANTINE_DIR_NAME);
    }

    // ------------------------------------------------------------------
    // 体检
    // ------------------------------------------------------------------

    /** 插件根的**直接子目录**（含点号开头；按名字排序保证读数稳定）。读不到返回空表，不抛。 */
    @NotNull
    private static List<Path> listChildDirs(@NotNull Path pluginsDir) {
        try (Stream<Path> stream = Files.list(pluginsDir)) {
            List<Path> dirs = new ArrayList<>();
            stream.filter(Files::isDirectory).forEach(dirs::add);
            dirs.sort(Comparator.comparing(PluginCopies::fileNameOf));
            return dirs;
        } catch (Exception e) {
            LOG.info("plugin copies: cannot list " + pluginsDir + " ("
                + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            return List.of();
        }
    }

    /** 单个子目录 → 命中的副本（描述符 id 逐字匹配才算），否则 null。 */
    @Nullable
    private static PluginCopy inspect(@NotNull Path dir, @NotNull String pluginId) throws IOException {
        // ① 目录根 META-INF/plugin.xml（平坦/解包态布局）
        Path direct = dir.resolve("META-INF").resolve("plugin.xml");
        if (Files.isRegularFile(direct)) {
            String xml = readBoundedFile(direct);
            if (xml != null) {
                String version = versionOf(xml, pluginId);
                if (version != null) {
                    return new PluginCopy(dir, null, version);
                }
            }
        }
        // ② lib/*.jar 内 META-INF/plugin.xml（IPGP buildPlugin 布局，与 validateArtifact 同序）
        for (Path jar : listLibJars(dir)) {
            String xml = readDescriptorInJar(jar);
            if (xml == null) continue;
            String version = versionOf(xml, pluginId);
            if (version != null) {
                return new PluginCopy(dir, jar, version);
            }
        }
        return null;
    }

    /** {@code lib/} 下的 {@code *.jar}（直接子文件，按名字排序）。 */
    @NotNull
    private static List<Path> listLibJars(@NotNull Path dir) {
        Path libDir = dir.resolve("lib");
        if (!Files.isDirectory(libDir)) return List.of();
        try (Stream<Path> stream = Files.list(libDir)) {
            List<Path> jars = new ArrayList<>();
            stream.filter(Files::isRegularFile)
                .filter(p -> fileNameOf(p).toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))
                .forEach(jars::add);
            jars.sort(Comparator.comparing(PluginCopies::fileNameOf));
            return jars;
        } catch (Exception e) {
            LOG.info("plugin copies: cannot list " + libDir + " ("
                + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            return List.of();
        }
    }

    /** jar 内 {@code META-INF/plugin.xml} 有界读取；损坏 zip / 无描述符 / 超限 → null（不抛）。 */
    @Nullable
    private static String readDescriptorInJar(@NotNull Path jar) {
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            ZipEntry entry = zf.getEntry("META-INF/plugin.xml");
            if (entry == null) entry = findDescriptorEntryCaseInsensitive(zf);
            if (entry == null) return null;
            try (InputStream in = zf.getInputStream(entry)) {
                return readBounded(in);
            }
        } catch (Exception e) {
            LOG.info("plugin copies: skip jar " + fileNameOf(jar) + " ("
                + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            return null;
        }
    }

    /** 大小写变体兜底（有界扫描，避免为畸形 jar 走全表）。 */
    @Nullable
    private static ZipEntry findDescriptorEntryCaseInsensitive(@NotNull ZipFile zf) {
        int scanned = 0;
        java.util.Enumeration<? extends ZipEntry> entries = zf.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (scanned++ >= MAX_INNER_ENTRIES) return null;
            if (!entry.isDirectory() && entry.getName().equalsIgnoreCase("META-INF/plugin.xml")) return entry;
        }
        return null;
    }

    @Nullable
    private static String readBoundedFile(@NotNull Path path) {
        try (InputStream in = Files.newInputStream(path)) {
            return readBounded(in);
        } catch (Exception e) {
            LOG.info("plugin copies: skip descriptor " + path + " ("
                + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            return null;
        }
    }

    /** 有界读取（超过 {@link #MAX_DESCRIPTOR_BYTES} 即放弃该候选——谎报头的畸形描述符不进字符串）。 */
    @Nullable
    private static String readBounded(@NotNull InputStream input) throws IOException {
        byte[] buf = new byte[8 * 1024];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int total = 0;
        try (input) {
            while (true) {
                int n = input.read(buf);
                if (n < 0) break;
                total += n;
                if (total > MAX_DESCRIPTOR_BYTES) return null;
                out.write(buf, 0, n);
            }
        }
        return out.toString("UTF-8");
    }

    /** 描述符文本 → 版本号；{@code <id>} 不逐字等于 {@code pluginId} 时返回 null。 */
    @Nullable
    private static String versionOf(@NotNull String xml, @NotNull String pluginId) {
        Matcher idMatcher = ID_TAG.matcher(xml);
        if (!idMatcher.find()) return null;
        String id = idMatcher.group(1);
        if (id == null) return null;
        id = id.trim();
        if (!id.equals(pluginId)) return null;
        Matcher versionMatcher = VERSION_TAG.matcher(xml);
        if (!versionMatcher.find()) return "";
        String version = versionMatcher.group(1);
        return version != null ? version.trim() : "";
    }

    // ------------------------------------------------------------------
    // 隔离
    // ------------------------------------------------------------------

    /** {@code root/<segment>}，段内不允许分隔符与 {@code .}/{@code ..}（防路径穿越）。 */
    @NotNull
    private static Path resolveInside(@NotNull Path root, @NotNull String segment) {
        if (segment.isBlank() || segment.equals(".") || segment.equals("..")
            || segment.contains("/") || segment.contains("\\")) {
            throw new SecurityException("隔离落点段名非法，拒绝移动: \"" + segment + "\"");
        }
        Path target = root.resolve(segment).toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            throw new SecurityException("隔离落点越界，拒绝移动: " + target);
        }
        return target;
    }

    /** 重名则加 {@code -2}、{@code -3}… 后缀（不覆盖已有数据）。 */
    @NotNull
    private static Path uniqueTarget(@NotNull Path targetRoot, @NotNull String baseName) {
        Path candidate = targetRoot.resolve(baseName);
        int index = 2;
        while (Files.exists(candidate) && index <= MAX_TARGET_ATTEMPTS) {
            candidate = targetRoot.resolve(baseName + "-" + index);
            index++;
        }
        return candidate;
    }

    /** 目录移动：{@code Files.move} 优先，跨盘（同一卷内移动失败）回退 copy + delete。 */
    private static void moveOut(@NotNull Path source, @NotNull Path target) throws IOException {
        try {
            Files.move(source, target);
            return;
        } catch (IOException e) {
            LOG.info("plugin copies: direct move failed (" + fileNameOf(source) + " -> " + target + "): "
                + e.getMessage() + "; copy+delete");
        }
        if (!Files.exists(source)) return;
        copyRecursively(source, target);
        deleteRecursively(source);
    }

    private static void copyRecursively(@NotNull Path source, @NotNull Path target) throws IOException {
        try (Stream<Path> stream = Files.walk(source)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                Path dest = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    if (dest.getParent() != null) {
                        Files.createDirectories(dest.getParent());
                    }
                    Files.copy(path, dest, StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteRecursively(@NotNull Path source) throws IOException {
        try (Stream<Path> stream = Files.walk(source)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        }
    }

    @Nullable
    private static String fileNameOf(@NotNull Path path) {
        Path name = path.getFileName();
        return name != null ? name.toString() : "";
    }

    @NotNull
    private static String describeOthers(@NotNull List<PluginCopy> others) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < others.size(); i++) {
            if (i > 0) sb.append(", ");
            PluginCopy copy = others.get(i);
            sb.append(copy.version()).append('@').append(fileNameOf(copy.dir()));
        }
        return sb.append(']').toString();
    }
}
