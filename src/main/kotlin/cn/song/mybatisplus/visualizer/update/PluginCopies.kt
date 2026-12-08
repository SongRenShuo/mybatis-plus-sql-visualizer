package cn.song.mybatisplus.visualizer.update

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.Logger
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipFile

/**
 * 磁盘上的一份「本插件」副本（T-MultiCopy T1）。
 *
 * 判据只有一条：**描述符里的 `<id>` 逐字等于 [UpdateSource.PLUGIN_ID]**——不按目录名猜
 * （`.backup-mybatis-beta1-20261205` 这类点号目录的目录形态与正常安装逐字相同，平台照常把它当插件加载，
 * 见计划 §2.3/§十）。
 */
data class PluginCopy(
    /** 副本目录（`plugins/` 的**直接子目录**，可能是点号开头）。 */
    val dir: Path,
    /** 携带描述符的那个 jar（`lib/` 下的 `*.jar`）；描述符来自目录根 `META-INF/plugin.xml` 时为 null。 */
    val jar: Path?,
    /** 描述符里的 `<version>`；缺失时为空串（id 已逐字匹配，仍算本插件副本）。 */
    val version: String,
)

/**
 * 一次副本体检的结果（T-MultiCopy T1）。
 *
 * - [formal]：目录名恰为 [UpdateSource.INSTALL_DIR_NAME] 的那一份（平台惯例的正式安装目录）；
 * - [others]：其余全部命中项——正是「同 id 多副本」的元凶集合，动态卸载只排除其中一个描述符实例，
 *   另一份还在 module graph 里，平台后置校验（`new plugins state did not meet expectations`）
 *   把这次卸载判死 → 恒回退重启（计划 §2.1）。
 */
data class Copies(val formal: PluginCopy?, val others: List<PluginCopy>) {
    /** 多副本现场：`others` 非空即为「同 id 多副本」（正式目录在不在都算）。 */
    val hasDuplicates: Boolean get() = others.isNotEmpty()

    /** 正式目录缺失但插件仍在跑（真机 13:04/13:16 那两次加载只能来自 `.backup-*`）。 */
    val formalMissingButOthersPresent: Boolean get() = formal == null && others.isNotEmpty()
}

/**
 * 同 id 插件副本体检与一键隔离（T-MultiCopy T1 + T3 隔离动作）。
 *
 * **为什么需要**（计划 §三 R1/R4）：`plugins/` 下出现两份以上携带同一 `<id>` 的目录时，
 * 平台动态卸载只排掉「一份」描述符 → 后置校验失败 → `unloaded=false` → 我们按设计回退重启脚本；
 * 平台「卸载」也只删描述符自己那一个路径，N 份副本就要卸载 N 次，中间每次重启都会被剩下的副本装回来
 * （真机读数：13:12 两份备份 → 13:32 只剩一份，加载版本 beta.2 → beta.1）。所以把
 * 「单副本唯一性」做成安装前的可观测前置条件：先体检，再决定能不能进卸载分支。
 *
 * **扫描口径**（T1）：
 * - 只扫 [PathManager.getPluginsDir] 的**直接子目录，含点号开头**——263 的
 *   `PluginDescriptorLoader.loadDescriptorsFromDir` 反编译只有 `Files.isDirectory` +
 *   `Files.newDirectoryStream`，**没有任何点号前缀过滤**（计划 §十），所以 `.backup-*` 必须被认出来；
 * - 对每个子目录找描述符，两形态：① 目录根 `META-INF/plugin.xml`；② `lib/` 下的 `*.jar` 内
 *   `META-INF/plugin.xml`（IPGP buildPlugin 布局，与 [DynamicInstallSupport.validateArtifact] 同序）；
 * - 读取有界（单文件 [MAX_DESCRIPTOR_BYTES]，超限跳过该候选），损坏 zip / 不可读目录只跳过并记
 *   `LOG.info`，**任何单点异常都不得让整次扫描抛**（体检是安装前置门，抛了就等于把安装卡死）。
 *
 * **隔离**（T3 后半）：把 [Copies.others] 逐个移到
 * `<config>/mpvs-quarantine/<yyyyMMdd-HHmmss>/<原目录名>`——**移出 plugins 根之外、不删除用户数据**
 * （计划 §七「不删除用户任何备份目录」）。安全校验：每个源目录 `toRealPath()` 必须仍在
 * `pluginsDir.toRealPath()` 之下且是其直接子目录，目标必须落在隔离根之下，越界一律
 * `SecurityException`（调用方处理）。先全量校验再动手，避免「移了一半」的半死态。
 *
 * 纯 JVM 文件操作（唯一平台依赖 `PathManager` 取默认参数、`Logger` 记日志），单测直接覆盖；
 * 文件系统调用是同步快照，调用方放 BGT（不新增 EDT 工作，计划 §四 T1「性能」）。
 */
object PluginCopies {

    private val LOG = Logger.getInstance(PluginCopies::class.java)

    /** 隔离根目录名（在配置目录下，即 `plugins/` 根之外）。 */
    internal const val QUARANTINE_DIR_NAME = "mpvs-quarantine"

    /**
     * 单份 `plugin.xml` 读取上限。
     *
     * **不能用「KB 级」估**：本插件的描述符实测 **114,676 字节**（Marketplace 全量描述 + 中文条目都写在
     * `plugin.xml` 里），早期按 64KB 设上限，`readBounded` 直接返回 null → 一个副本都认不出来 →
     * 前置门形同不存在（2026-12-08 沙盒真机实证：`plugins/` 下明明有两份同 id 目录，安装仍落到
     * 「重启生效」）。现与 [DynamicInstallSupport.MAX_DESCRIPTOR_XML_BYTES] 对齐取 1 MiB，
     * 并由 `PluginCopiesTest` 的「大描述符」用例与一致性断言双守。
     */
    internal const val MAX_DESCRIPTOR_BYTES = DynamicInstallSupport.MAX_DESCRIPTOR_XML_BYTES

    /** jar 内描述符精确路径查不到时的兜底扫描条目上限（与 [DynamicInstallSupport.MAX_INNER_ENTRIES] 同量级）。 */
    private const val MAX_INNER_ENTRIES = 2000

    /** 隔离目标重名时的序号尝试上限（防病态死循环）。 */
    private const val MAX_TARGET_ATTEMPTS = 1000

    private val ID_TAG = Regex("<id>(.*?)</id>", RegexOption.DOT_MATCHES_ALL)
    private val VERSION_TAG = Regex("<version>(.*?)</version>", RegexOption.DOT_MATCHES_ALL)

    private val STAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /**
     * 副本体检（纯文件读取）。
     *
     * @param pluginsDir 插件根目录（默认取平台 `PathManager.getPluginsDir()`；单测注入临时目录）。
     * @param pluginId 本插件 id，必须逐字相等才算命中（默认 [UpdateSource.PLUGIN_ID]）。
     * @return [Copies]：目录名恰为 [UpdateSource.INSTALL_DIR_NAME] 的进 [Copies.formal]，其余进 [Copies.others]。
     *   插件根不存在/不可读时返回「空现场」（`formal=null, others=[]`），不抛。
     */
    fun detect(
        pluginsDir: Path = PathManager.getPluginsDir(),
        pluginId: String = UpdateSource.PLUGIN_ID,
    ): Copies {
        val hits = listChildDirs(pluginsDir).mapNotNull { dir ->
            try {
                inspect(dir, pluginId)
            } catch (e: Exception) {
                // 单个子目录异常只跳过（权限、坏链、并发删除），不影响整次体检
                LOG.info("plugin copies: skip ${dir.fileName} (${e.javaClass.simpleName}: ${e.message})")
                null
            }
        }
        val formal = hits.firstOrNull { it.dir.fileName?.toString() == UpdateSource.INSTALL_DIR_NAME }
        val others = hits.filter { it.dir != formal?.dir }
        if (formal != null || others.isNotEmpty()) {
            LOG.info(
                "plugin copies: formal=${formal?.let { "${it.version}@${it.dir.fileName}" } ?: "<missing>"} " +
                    "others=${others.size} ${others.map { "${it.version}@${it.dir.fileName}" }}"
            )
        }
        return Copies(formal, others)
    }

    /**
     * 一键隔离（T3 后半）：把 [others] 逐个移到
     * `<config>/mpvs-quarantine/<stamp>/<原目录名>`，返回落点根（即 `<stamp>` 那一层）。
     *
     * 目标根固定为 `PathManager.getConfigDir()/mpvs-quarantine`——正常布局下配置目录就是
     * `plugins/` 的父目录，因此落点天然在**插件根之外**（平台不会再把它当插件目录扫）。
     *
     * 安全校验（全部通过后才动手，避免移一半的半死态）：
     * - 每个源目录 `toRealPath()` 必须仍在 `pluginsDir.toRealPath()` 之下，且是其**直接子目录**；
     * - 落点与 [stamp] 必须仍在隔离根之下（防路径穿越/误移）；
     * - 任一越界 → `SecurityException`（调用方处理，原目录一个都不动）。
     *
     * 目标已存在（同名副本）时加 `-2`、`-3`… 序号后缀，**绝不覆盖**已有数据。
     * 目录移动优先 `Files.move`，跨盘（`FileSystemException`）回退 copy + delete。
     *
     * @param others 待隔离副本（通常来自 [detect] 的 [Copies.others]）。
     * @param pluginsDir 插件根目录（默认平台值；单测注入临时目录）。
     * @param stamp 落点时间戳目录名（默认 [defaultStamp]；单测注入唯一值以免互相踩）。
     * @return 隔离落点根（`<config>/mpvs-quarantine/<stamp>`）。
     */
    fun quarantine(
        others: List<PluginCopy>,
        pluginsDir: Path = PathManager.getPluginsDir(),
        stamp: String = defaultStamp(),
    ): Path {
        val quarantineRoot = defaultQuarantineRoot().toAbsolutePath().normalize()
        val targetRoot = resolveInside(quarantineRoot, stamp)
        val realPlugins = try {
            pluginsDir.toRealPath()
        } catch (e: IOException) {
            throw IOException("插件根不可解析，无法校验隔离边界: $pluginsDir", e)
        }

        // 第一遍：全量校验（含目标名冲突预演），任一越界即整体拒绝
        val plan = others.map { copy -> copy.dir to uniqueTarget(targetRoot, copy.dir.fileName.toString()) }
        for ((source, target) in plan) {
            val realSource = try {
                source.toRealPath()
            } catch (e: IOException) {
                throw IOException("隔离源不可解析（可能已被删除）: $source", e)
            }
            if (!realSource.startsWith(realPlugins) || realSource == realPlugins) {
                throw SecurityException("隔离源不在插件根之下，拒绝移动: $source")
            }
            if (realSource.parent != realPlugins) {
                throw SecurityException("隔离源不是插件根的直接子目录，拒绝移动: $source")
            }
            if (!target.toAbsolutePath().normalize().startsWith(quarantineRoot)) {
                throw SecurityException("隔离目标不在隔离根之下，拒绝移动: $target")
            }
        }

        // 第二遍：动手（先建落点根，再逐个移）
        Files.createDirectories(targetRoot)
        for ((source, target) in plan) {
            moveOut(source, target)
            LOG.info("plugin copies: quarantined ${source.fileName} -> $target")
        }
        return targetRoot
    }

    /** 落点时间戳（`yyyyMMdd-HHmmss`，本地时区）。 */
    internal fun defaultStamp(): String = LocalDateTime.now().format(STAMP_FORMAT)

    /** 隔离根（`<config>/mpvs-quarantine`，插件根之外）。 */
    internal fun defaultQuarantineRoot(): Path = PathManager.getConfigDir().resolve(QUARANTINE_DIR_NAME)

    // ------------------------------------------------------------------
    // 体检
    // ------------------------------------------------------------------

    /** 插件根的**直接子目录**（含点号开头；按名字排序保证读数稳定）。读不到返回空表，不抛。 */
    private fun listChildDirs(pluginsDir: Path): List<Path> = try {
        Files.newDirectoryStream(pluginsDir).use { stream ->
            stream.filter { Files.isDirectory(it) }
                .sortedBy { it.fileName?.toString().orEmpty() }
        }
    } catch (e: Exception) {
        LOG.info("plugin copies: cannot list $pluginsDir (${e.javaClass.simpleName}: ${e.message})")
        emptyList()
    }

    /** 单个子目录 → 命中的副本（描述符 id 逐字匹配才算），否则 null。 */
    private fun inspect(dir: Path, pluginId: String): PluginCopy? {
        // ① 目录根 META-INF/plugin.xml（平坦/解包态布局）
        val direct = dir.resolve("META-INF").resolve("plugin.xml")
        if (Files.isRegularFile(direct)) {
            readBoundedFile(direct)?.let { xml ->
                versionOf(xml, pluginId)?.let { return PluginCopy(dir, null, it) }
            }
        }
        // ② lib/*.jar 内 META-INF/plugin.xml（IPGP buildPlugin 布局，与 validateArtifact 同序）
        for (jar in listLibJars(dir)) {
            val xml = readDescriptorInJar(jar) ?: continue
            versionOf(xml, pluginId)?.let { return PluginCopy(dir, jar, it) }
        }
        return null
    }

    /** `lib/` 下的 `*.jar`（直接子文件，按名字排序）。 */
    private fun listLibJars(dir: Path): List<Path> {
        val libDir = dir.resolve("lib")
        if (!Files.isDirectory(libDir)) return emptyList()
        return try {
            Files.newDirectoryStream(libDir).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".jar", ignoreCase = true) }
                    .sortedBy { it.fileName.toString() }
            }
        } catch (e: Exception) {
            LOG.info("plugin copies: cannot list $libDir (${e.javaClass.simpleName}: ${e.message})")
            emptyList()
        }
    }

    /** jar 内 `META-INF/plugin.xml` 有界读取；损坏 zip / 无描述符 / 超限 → null（不抛）。 */
    private fun readDescriptorInJar(jar: Path): String? = try {
        ZipFile(jar.toFile()).use { zf ->
            val entry = zf.getEntry("META-INF/plugin.xml") ?: findDescriptorEntryCaseInsensitive(zf)
            if (entry == null) null else readBounded(zf.getInputStream(entry))
        }
    } catch (e: Exception) {
        LOG.info("plugin copies: skip jar ${jar.fileName} (${e.javaClass.simpleName}: ${e.message})")
        null
    }

    /** 大小写变体兜底（有界扫描，避免为畸形 jar 走全表）。 */
    private fun findDescriptorEntryCaseInsensitive(zf: ZipFile): java.util.zip.ZipEntry? {
        var scanned = 0
        for (entry in zf.entries()) {
            if (scanned++ >= MAX_INNER_ENTRIES) return null
            if (!entry.isDirectory && entry.name.equals("META-INF/plugin.xml", ignoreCase = true)) return entry
        }
        return null
    }

    private fun readBoundedFile(path: Path): String? = try {
        Files.newInputStream(path).use { readBounded(it) }
    } catch (e: Exception) {
        LOG.info("plugin copies: skip descriptor $path (${e.javaClass.simpleName}: ${e.message})")
        null
    }

    /** 有界读取（超过 [MAX_DESCRIPTOR_BYTES] 即放弃该候选——谎报头的畸形描述符不进字符串）。 */
    private fun readBounded(input: InputStream): String? {
        val buf = ByteArray(8 * 1024)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        input.use {
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_DESCRIPTOR_BYTES) return null
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray().decodeToString()
    }

    /** 描述符文本 → 版本号；`<id>` 不逐字等于 [pluginId] 时返回 null（别人家插件/描述符不完整）。 */
    private fun versionOf(xml: String, pluginId: String): String? {
        val id = ID_TAG.find(xml)?.groupValues?.getOrNull(1)?.trim() ?: return null
        if (id != pluginId) return null
        return VERSION_TAG.find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    // ------------------------------------------------------------------
    // 隔离
    // ------------------------------------------------------------------

    /** `root/<segment>`，段内不允许分隔符与 `.`/`..`（防路径穿越）。 */
    private fun resolveInside(root: Path, segment: String): Path {
        if (segment.isBlank() || segment == "." || segment == ".." ||
            segment.contains('/') || segment.contains('\\')
        ) {
            throw SecurityException("隔离落点段名非法，拒绝移动: \"$segment\"")
        }
        val target = root.resolve(segment).toAbsolutePath().normalize()
        if (!target.startsWith(root)) {
            throw SecurityException("隔离落点越界，拒绝移动: $target")
        }
        return target
    }

    /** 重名则加 `-2`、`-3`… 后缀（不覆盖已有数据）。 */
    private fun uniqueTarget(targetRoot: Path, baseName: String): Path {
        var candidate = targetRoot.resolve(baseName)
        var index = 2
        while (Files.exists(candidate) && index <= MAX_TARGET_ATTEMPTS) {
            candidate = targetRoot.resolve("$baseName-$index")
            index++
        }
        return candidate
    }

    /** 目录移动：`Files.move` 优先，跨盘（同一卷内移动失败）回退 copy + delete。 */
    private fun moveOut(source: Path, target: Path) {
        try {
            Files.move(source, target)
            return
        } catch (e: IOException) {
            LOG.info("plugin copies: direct move failed (${source.fileName} -> $target): ${e.message}; copy+delete")
        }
        if (!Files.exists(source)) return
        copyRecursively(source, target)
        deleteRecursively(source)
    }

    private fun copyRecursively(source: Path, target: Path) {
        Files.walk(source).use { stream ->
            stream.forEach { path ->
                val dest = target.resolve(source.relativize(path).toString())
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest)
                } else {
                    dest.parent?.let { Files.createDirectories(it) }
                    Files.copy(path, dest, StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    private fun deleteRecursively(source: Path) {
        Files.walk(source).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
