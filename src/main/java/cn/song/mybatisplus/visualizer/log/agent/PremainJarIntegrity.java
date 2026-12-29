// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/PremainJarIntegrity.kt 移植
package cn.song.mybatisplus.visualizer.log.agent;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * SEC-11：premain agent jar 复用前的完整性判定与原子落盘（纯逻辑、零平台依赖）。
 *
 * <p>落盘名是 {@code mps-sql-agent-<内容 CRC32>.jar}：同构建产物永远同一路径，重复 Run 复用；
 * 但同目录同用户进程可把文件替换成<b>同长度</b>的恶意 jar，单看路径与长度都会被误复用，
 * 下一次 Run 就会把被替换的文件当 {@code -javaagent} 交给目标 JVM。故复用前必须实算内容 CRC32。</p>
 *
 * <p>写盘策略保持原样：固定路径 + 不登记 deleteOnExit + 临时文件写完后 ATOMIC_MOVE 覆盖。</p>
 *
 * <p>Kotlin {@code internal object PremainJarIntegrity} 的 Java 承载：全静态（成员本就无实例态）。</p>
 */
public final class PremainJarIntegrity {

    private PremainJarIntegrity() {
    }

    private static final Pattern NAME_REGEX = Pattern.compile("mps-sql-agent-(\\d+)\\.jar");

    /** 已落盘（且已校验）jar 的元数据：内存缓存命中时据此再校验一次文件内容。 */
    public record PremainJar(File file, long crc, long size) {
    }

    /** 从内容定名中取 CRC32；名字不合规返回 null（调用方按未命中重建）。 */
    @Nullable
    public static Long crcFromName(@NotNull String name) {
        Matcher m = NAME_REGEX.matcher(name);
        // Kotlin matchEntire：整串必须完全匹配
        if (!m.matches()) {
            return null;
        }
        try {
            return Long.parseLong(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 计算字节内容的 CRC32（与文件名中的十进制值同口径）。 */
    public static long crc32(@NotNull byte[] bytes) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(bytes);
        return crc.getValue();
    }

    /**
     * 复用判定内核：文件存在、长度一致且<b>实际内容</b> CRC32 等于期望值。
     * 读文件失败（被删/被锁/IO 异常）一律判不可复用，由调用方走重建。
     */
    public static boolean premainJarUsable(@NotNull File file, long expectedCrc, long expectedSize) {
        if (!file.isFile() || file.length() != expectedSize) {
            return false;
        }
        try {
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            try (FileInputStream input = new FileInputStream(file)) {
                byte[] buffer = new byte[8 * 1024];
                while (true) {
                    int read = input.read(buffer);
                    if (read < 0) {
                        break;
                    }
                    crc.update(buffer, 0, read);
                }
            }
            return crc.getValue() == expectedCrc;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 目标文件复用判定：文件名 CRC 必须与资源字节算出的 CRC 一致，再做内容校验。 */
    public static boolean reusable(@NotNull File file, @NotNull byte[] expectedBytes) {
        Long nameCrc = crcFromName(file.getName());
        if (nameCrc == null) {
            return false;
        }
        return nameCrc == crc32(expectedBytes)
                && premainJarUsable(file, nameCrc, (long) expectedBytes.length);
    }

    /**
     * 确保 {@code dir} 下有完整 jar：命中 {@link #reusable} 直接复用（不重写），否则写临时文件后原子覆盖。
     * 返回落盘结果与期望 CRC/长度，供调用方做内存缓存。
     */
    @NotNull
    public static PremainJar ensureJar(@NotNull File dir, @NotNull byte[] expectedBytes) {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            // Kotlin error(...)：IllegalStateException
            throw new IllegalStateException("premain agent 目录不可建：" + dir);
        }
        long expectedCrc = crc32(expectedBytes);
        File target = new File(dir, "mps-sql-agent-" + expectedCrc + ".jar");
        if (reusable(target, expectedBytes)) {
            return new PremainJar(target, expectedCrc, (long) expectedBytes.length);
        }
        File tmp = new File(dir, "mps-sql-agent-" + expectedCrc + ".jar.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(expectedBytes);
        } catch (IOException e) {
            throw new IllegalStateException("premain agent 临时文件写入失败：" + tmp, e);
        }
        Path tmpPath = tmp.toPath();
        Path targetPath = target.toPath();
        try {
            Files.move(tmpPath, targetPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            try {
                Files.move(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException io) {
                throw new IllegalStateException("premain agent jar 落盘失败：" + target, io);
            }
        } catch (IOException e) {
            throw new IllegalStateException("premain agent jar 落盘失败：" + target, e);
        }
        return new PremainJar(target, expectedCrc, (long) expectedBytes.length);
    }
}
