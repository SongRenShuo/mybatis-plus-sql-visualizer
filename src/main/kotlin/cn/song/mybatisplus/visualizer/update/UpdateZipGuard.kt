package cn.song.mybatisplus.visualizer.update

import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * 自更新包解压有界化守卫（T-UpdateZipBounds，O-29，DBX b0d30e6 有界解压吸收）。
 *
 * 解压面的两个经典风险与「来源可信」正交：①zip bomb（高压缩比撑爆磁盘/内存）；②条目头
 * 声明大小与实际不符（谎报小头解出巨量字节——JVM zip 读取器不按声明大小截断输出）。
 * 本插件更新 zip 的真解压由平台执行（动态装载/重启安装），插件侧职责是**把异常包拦在
 * 平台解压器之前**：中央目录三重上限 + 逐条目「头声明值 +1 字节」截断读取（读到第
 * declared+1 字节即判定头谎报，快速失败）。
 *
 * 常量按实际包体量级 ×10 余量（2026-09-17 实测 beta.4 包：5 条目 / 解压 7.3MB / 最大
 * 条目插件 jar 3.4MB），超限错误信息含实际值便于调参；未来包体自然增长触发误杀时
 * 调常量即可（单一定义点）。
 */
object UpdateZipGuard {

    /** 条目数上限（实测 5 → ×10 余量取 64）。 */
    const val MAX_ENTRIES = 64

    /** 单条目解压字节上限（实测最大 3.4MB → 64MB）。 */
    const val MAX_SINGLE_UNCOMPRESSED_BYTES = 64L * 1024 * 1024

    /** 全包解压字节上限（实测 7.3MB → 128MB）。 */
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 128L * 1024 * 1024

    /** 守卫结论：[Ok] 放行；[Reject] 携带面向日志与用户的原因（含实际值）。 */
    sealed interface GuardResult {
        data object Ok : GuardResult
        data class Reject(val reason: String) : GuardResult
    }

    /**
     * 条目名安全检查（SEC-04）：拒绝解压面危险的条目名——
     * ①绝对路径（`/` 开头或 Windows 盘符 `X:` 前缀）；
     * ②含 `..` 段（zip-slip 穿目录）；
     * ③含反斜杠（Windows 解压器按路径分隔符展开成越目录条目；[PluginPackageOwnership] 的
     *    归一化是**读取面**容错，安装守卫按原样拒绝——本插件发布包一律 `/` 分隔）；
     * ④Windows 保留名（CON/PRN/AUX/NUL/COM1-9/LPT1-9，含带扩展名形态如 `CON.txt`——
     *    Windows 解压到这类名字会落到设备文件或直接失败）；
     * ⑤尾随点/空格（Windows 会静默剥离，形成与清单/校验不一致的落盘名）。
     *
     * ④⑤**逐段**判定（不止首段）：Windows 对每个路径分量都按设备名解析、都静默剥离尾随点
     * 空格——`lib/CON/x.jar` 里的目录 `CON` 一样会被设备名劫走（解压当场失败留半装态），
     * `lib/x./y.jar` 的落盘名同样与清单不符。
     *
     * 每条独立判定并给出可读原因；名字先整体按 `\n`/`\r`/`\u0000` 拒（zip 规范允许 UTF-8
     * 名字里出现控制符，文件系统层不可落盘）。
     *
     * @return null = 通过；否则为拒绝原因（不含条目名前缀，由调用方统一拼 `entry 'name'`）
     */
    internal fun entryNameViolation(name: String): String? {
        if (name.isEmpty()) return "empty entry name"
        if (name.any { it == '\n' || it == '\r' || it == '\u0000' }) {
            return "entry name contains control characters"
        }
        if (name.startsWith('/')) return "absolute path entry (leading /)"
        // Windows 盘符：`X:` 形态（盘符段必为单字母 + 冒号；放行带引号的普通名字与含 `/` 的段）
        if (name.length >= 2 && name[0].isLetter() && name[1] == ':') {
            return "drive-letter absolute path entry (Windows)"
        }
        if (name.split('/').any { it == ".." }) return "zip-slip path traversal entry (.. segment)"
        if ('\\' in name) return "backslash entry name (Windows path separator)"
        // Windows 保留名 / 尾随点空格：逐段（空段跳过——`a//b` 的中间段与目录条目末尾 `/`
        // 产生的尾段都不是路径分量）；保留名剥掉最后一个扩展名后精确比对（大小写不敏感——
        // Windows 文件名不区分大小写）
        for (segment in name.split('/')) {
            if (segment.isEmpty()) continue
            val stem = segment.substringBeforeLast('.', missingDelimiterValue = segment)
            if (stem.uppercase() in WINDOWS_RESERVED_NAMES) {
                return "Windows reserved device name entry (\"$segment\")"
            }
            if (segment.lastOrNull() == '.' || segment.lastOrNull() == ' ') {
                return "entry name has a path segment ending with dot/space (Windows strips it silently)"
            }
        }
        return null
    }

    /** Windows 保留设备名（不分大小写；COM/LPT 按个位数 1-9 全列）。 */
    private val WINDOWS_RESERVED_NAMES: Set<String> = buildSet {
        addAll(listOf("CON", "PRN", "AUX", "NUL"))
        repeat(9) { i ->
            add("COM${i + 1}")
            add("LPT${i + 1}")
        }
    }

    /**
     * 有界校验更新包：中央目录计数/总量/单条目三重上限 + 逐条目有界读取防头谎报。
     *
     * 头谎报机制说明（java.util.zip 实现差异）：「声明小实际大」的暴露形态因 JDK 而异——
     * 本机 JBR17 实测为读超声明字节（截断读取命中），部分实现按声明截断+CRC 校验以读取
     * 异常暴露——故逐条目读取的**异常**与**读超声明+1**两条路都判拒；声明缺失（-1）的
     * 罕见形态按单条目上限截断读（实际读取仍有界）。全程解压量有界
     * （≤ [MAX_TOTAL_UNCOMPRESSED_BYTES] + 每条目 1 字节探针），恶意包最坏代价 = 有界的
     * CPU/内存；正常包一次全量解压（更新链一次性动作，~10MB 级）。目录条目不读流。
     *
     * @return [GuardResult.Ok] 或 [GuardResult.Reject]（原因可读，含实际值）
     */
    fun check(zip: Path): GuardResult = runCatching {
        ZipFile(zip.toFile()).use { zf ->
            val entries = zf.entries().asSequence().filter { !it.isDirectory }.toList()
            if (entries.size > MAX_ENTRIES) {
                return@runCatching GuardResult.Reject(
                    "too many entries: ${entries.size} > $MAX_ENTRIES",
                )
            }
            var total = 0L
            for (entry in entries) {
                // SEC-04 条目名安全：绝对路径 / .. / 反斜杠 / 盘符 / Windows 保留名 / 尾随点空格，
                // 与三重上限同一遍历（目录条目另在下方全量名单里过名检——目录名同样能被
                // zip-slip/保留名劫持）
                entryNameViolation(entry.name)?.let {
                    return@runCatching GuardResult.Reject("entry '${entry.name}': $it")
                }
                val declared = entry.size
                if (declared > MAX_SINGLE_UNCOMPRESSED_BYTES) {
                    return@runCatching GuardResult.Reject(
                        "entry '${entry.name}' declares $declared bytes > single-entry cap " +
                            "$MAX_SINGLE_UNCOMPRESSED_BYTES",
                    )
                }
                total += declared.coerceAtLeast(0)
                if (total > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                    return@runCatching GuardResult.Reject(
                        "declared total $total bytes > total cap $MAX_TOTAL_UNCOMPRESSED_BYTES",
                    )
                }
            }
            // 目录条目（上面 filter 掉的）同样过名检：`..` 段目录、保留名目录照样能在解压面作恶
            for (entry in zf.entries()) {
                if (!entry.isDirectory) continue
                entryNameViolation(entry.name)?.let {
                    return@runCatching GuardResult.Reject("entry '${entry.name}': $it")
                }
            }
            // 逐条目有界读取：读超「声明值+1」判谎报；读取异常（size/CRC 不一致——ZipFile
            // 按声明截断+CRC 校验，谎报头的实际暴露形态）同样判拒，绝不让异常包过闸
            for (entry in entries) {
                val cap = if (entry.size >= 0) entry.size + 1 else MAX_SINGLE_UNCOMPRESSED_BYTES + 1
                val outcome = runCatching {
                    var read = 0L
                    zf.getInputStream(entry).use { stream ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = stream.read(buf)
                            if (n < 0) break
                            read += n
                            if (read > cap) {
                                return@runCatching "lies about size: declared ${entry.size} bytes " +
                                    "but more data follows"
                            }
                        }
                    }
                    null as String?
                }
                outcome.getOrNull()?.let {
                    return@runCatching GuardResult.Reject("entry '${entry.name}' $it")
                }
                outcome.exceptionOrNull()?.let {
                    return@runCatching GuardResult.Reject(
                        "entry '${entry.name}' unreadable (size/CRC mismatch — likely lying " +
                            "header or truncated data): ${it.message}",
                    )
                }
            }
            GuardResult.Ok
        }
    }.getOrElse { GuardResult.Reject("zip guard read failed: ${it.message}") }
}
