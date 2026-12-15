package cn.song.mybatisplus.visualizer.log.agent

import java.io.File
import java.util.zip.CRC32

/**
 * SEC-11：premain agent jar 复用前的完整性判定与原子落盘（纯逻辑、零平台依赖）。
 *
 * 落盘名是 `mps-sql-agent-<内容 CRC32>.jar`：同构建产物永远同一路径，重复 Run 复用；
 * 但同目录同用户进程可把文件替换成**同长度**的恶意 jar，单看路径与长度都会被误复用，
 * 下一次 Run 就会把被替换的文件当 `-javaagent` 交给目标 JVM。故复用前必须实算内容 CRC32。
 *
 * 写盘策略保持原样：固定路径 + 不登记 deleteOnExit + 临时文件写完后 ATOMIC_MOVE 覆盖。
 */
internal object PremainJarIntegrity {

    private val NAME_REGEX = Regex("""mps-sql-agent-(\d+)\.jar""")

    /** 已落盘（且已校验）jar 的元数据：内存缓存命中时据此再校验一次文件内容。 */
    internal data class PremainJar(val file: File, val crc: Long, val size: Long)

    /** 从内容定名中取 CRC32；名字不合规返回 null（调用方按未命中重建）。 */
    internal fun crcFromName(name: String): Long? =
        NAME_REGEX.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()

    /** 计算字节内容的 CRC32（与文件名中的十进制值同口径）。 */
    internal fun crc32(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

    /**
     * 复用判定内核：文件存在、长度一致且**实际内容** CRC32 等于期望值。
     * 读文件失败（被删/被锁/IO 异常）一律判不可复用，由调用方走重建。
     */
    internal fun premainJarUsable(file: File, expectedCrc: Long, expectedSize: Long): Boolean {
        if (!file.isFile || file.length() != expectedSize) return false
        return runCatching {
            val crc = CRC32()
            file.inputStream().use { input ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    crc.update(buffer, 0, read)
                }
            }
            crc.value == expectedCrc
        }.getOrDefault(false)
    }

    /** 目标文件复用判定：文件名 CRC 必须与资源字节算出的 CRC 一致，再做内容校验。 */
    internal fun reusable(file: File, expectedBytes: ByteArray): Boolean {
        val nameCrc = crcFromName(file.name) ?: return false
        return nameCrc == crc32(expectedBytes) &&
            premainJarUsable(file, nameCrc, expectedBytes.size.toLong())
    }

    /**
     * 确保 [dir] 下有完整 jar：命中 [reusable] 直接复用（不重写），否则写临时文件后原子覆盖。
     * 返回落盘结果与期望 CRC/长度，供调用方做内存缓存。
     */
    internal fun ensureJar(dir: File, expectedBytes: ByteArray): PremainJar {
        if (!dir.isDirectory && !dir.mkdirs()) error("premain agent 目录不可建：$dir")
        val expectedCrc = crc32(expectedBytes)
        val target = File(dir, "mps-sql-agent-$expectedCrc.jar")
        if (reusable(target, expectedBytes)) return PremainJar(target, expectedCrc, expectedBytes.size.toLong())
        val tmp = File(dir, "mps-sql-agent-$expectedCrc.jar.tmp")
        tmp.outputStream().use { it.write(expectedBytes) }
        try {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        return PremainJar(target, expectedCrc, expectedBytes.size.toLong())
    }
}
