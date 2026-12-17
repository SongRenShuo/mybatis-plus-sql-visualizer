package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.util.io.FileUtil;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;

/**
 * 自更新包解压有界化守卫表驱动测试（T-UpdateZipBounds，O-29）。
 *
 * <p>四类形态（计划 §四.1）：正常包通过 / 头谎报（声明小实际大）拦截 / 条目数超限拦截 /
 * 累计超限拦截 + 编排层接线（守卫拒绝不触 install）。全部程序化构造 zip，不依赖真实
 * 发版产物；谎报形态经手工构造 zip 字节（CEN 头 usize 字段写小、压缩数据保持真量，
 * JVM zip 读取器不按声明截断——正是被防御的攻击面）。</p>
 */
public class UpdateZipGuardTest {

    // ---------------- 正常包 ----------------

    @Test
    public void normalPackagePasses() throws Exception {
        // 真实发行包布局：lib/ 内插件 jar + 说明物（beta.4 实测 5 条目 7.3MB）
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(zip.toFile().outputStream().buffered())) {
                z.putNextEntry(new ZipEntry("mybatis-plus-sql-visualizer/lib/plugin.jar"));
                z.write(patternBytes(64 * 1024));
                z.closeEntry();
                z.putNextEntry(new ZipEntry("mybatis-plus-sql-visualizer/lib/README.txt"));
                z.write("update notes".getBytes());
                z.closeEntry();
            }
            assertEquals(UpdateZipGuard.GuardResult.Ok.INSTANCE, UpdateZipGuard.check(zip));
        });
    }

    // ---------------- 头谎报（声明小实际大） ----------------

    @Test
    public void lyingHeaderIsRejected() throws Exception {
        // CEN usize 声明 16 字节，实际 deflate 流解出 64KB——本机 JBR17 实测以
        // 「读超声明+1」命中截断读取（部分 JDK 以读取异常暴露），守卫两条路都判拒
        withTempZip(zip -> {
            zip.toFile().writeBytes(manualZip("bomb.bin", 64 * 1024, 16));
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue("谎报头必须拦截: " + result, result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(
                "原因含头谎报语义: " + ((UpdateZipGuard.GuardResult.Reject) result).reason(),
                ((UpdateZipGuard.GuardResult.Reject) result).reason().contains("lies about size"));
        });
    }

    // ---------------- 条目数超限 ----------------

    @Test
    public void tooManyEntriesIsRejected() throws Exception {
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(zip.toFile().outputStream().buffered())) {
                for (int i = 0; i < UpdateZipGuard.MAX_ENTRIES + 1; i++) {
                    z.putNextEntry(new ZipEntry("e" + i + ".txt"));
                    z.write(new byte[] {(byte) i});
                    z.closeEntry();
                }
            }
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue(result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(
                "原因含条目数与实际值",
                ((UpdateZipGuard.GuardResult.Reject) result).reason().contains("too many entries"));
        });
    }

    // ---------------- 单条目 / 累计超限（CEN 声明量拦截，未读流先拒） ----------------

    @Test
    public void declaredSingleEntryOverCapIsRejected() throws Exception {
        withTempZip(zip -> {
            zip.toFile().writeBytes(
                manualZip("huge.bin", 16, UpdateZipGuard.MAX_SINGLE_UNCOMPRESSED_BYTES + 1));
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue(result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(
                ((UpdateZipGuard.GuardResult.Reject) result).reason().contains("single-entry cap"));
        });
    }

    @Test
    public void declaredTotalOverCapIsRejected() throws Exception {
        // 三条目各声明 45MB（均低于单条目上限 64MB），累计 135MB > 128MB——中央目录阶段即拒
        withTempZip(zip -> {
            zip.toFile().writeBytes(concatManualZips(
                new String[] {"a.bin", "b.bin", "c.bin"},
                new long[] {45L * 1024 * 1024, 45L * 1024 * 1024, 45L * 1024 * 1024}));
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue("累计声明超限必须拦截: " + result, result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(((UpdateZipGuard.GuardResult.Reject) result).reason().contains("total cap"));
        });
    }

    // ---------------- 编排层接线：守卫拒绝不触 install ----------------

    @Test
    public void downloadAndInstallRejectsGuardFailureWithoutInstall() {
        boolean[] installCalled = {false};
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.downloadAndInstall(
            new UpdateManifest(
                "2026.9.19",
                "https://example.com/p.zip",
                null, null, null),
            null,
            (url, target) -> target.toFile().writeBytes(manualZip("bomb.bin", 64 * 1024, 16)),
            path -> {
                installCalled[0] = true;
                return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
            });
        assertTrue(result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertFalse("守卫拒绝不得触达 install", installCalled[0]);
        assertTrue(
            "失败信息含拒绝原因",
            ((PluginUpdateRunner.InstallResult.Failed) result).message().contains("update package rejected"));
    }

    // ---------------- helpers ----------------

    /** 与 Kotlin 版 {@code ByteArray(64*1024) { (it % 251).toByte() }} 等价的确定性填充。 */
    private static byte[] patternBytes(int size) {
        byte[] raw = new byte[size];
        for (int i = 0; i < size; i++) {
            raw[i] = (byte) (i % 251);
        }
        return raw;
    }

    private interface ZipBody {
        void use(Path zip) throws Exception;
    }

    private static void withTempZip(ZipBody block) throws Exception {
        File f = FileUtil.createTempFile("mpvs-zipguard-", ".zip", false);
        try {
            block.use(f.toPath());
        } finally {
            FileUtil.delete(f);
        }
    }

    /**
     * 手工构造单条目 zip（最小 LOC/CEN/EOCD）：压缩数据真实（actualBytes 个字节 deflate），
     * CEN 的 usize 字段写 declaredUncompressed（谎报形态）；CRC/压缩尺寸保持真值
     * （谎报只动 usize——JVM 读取器按压缩流实际解压输出，不按声明截断）。
     */
    private static byte[] manualZip(String name, int actualBytes, long declaredUncompressed) throws Exception {
        byte[] raw = patternBytes(actualBytes);
        // nowrap=true：ZIP 条目存 raw deflate（默认 Deflater() 是 zlib 包装流，zip 内非法）
        Deflater deflater = new Deflater(6, true);
        deflater.setInput(raw);
        deflater.finish();
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        while (!deflater.finished()) {
            int n = deflater.deflate(buf);
            compressed.write(buf, 0, n);
        }
        deflater.end();
        byte[] data = compressed.toByteArray();
        java.util.zip.CRC32 crc32 = new java.util.zip.CRC32();
        crc32.update(raw);
        long crc = crc32.getValue();
        byte[] nameBytes = name.getBytes("US-ASCII");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // LOC（usize 同步谎报，读取以 CEN 为准）
        writeLE(out, 0x04034b50L, 4);
        writeLE(out, 20, 2);          // version needed
        writeLE(out, 0, 2);           // flags
        writeLE(out, 8, 2);           // method = deflate
        writeLE(out, 0, 2);
        writeLE(out, 0x21, 2);        // time/date
        writeLE(out, crc, 4);
        writeLE(out, data.length, 4); // csize（真值）
        writeLE(out, declaredUncompressed, 4); // usize（谎报）
        writeLE(out, nameBytes.length, 2);
        writeLE(out, 0, 2);
        out.write(nameBytes);
        out.write(data);
        int cenOffset = out.size();
        // CEN
        writeLE(out, 0x02014b50L, 4);
        writeLE(out, 20, 2);          // version made
        writeLE(out, 20, 2);          // version needed
        writeLE(out, 0, 2);           // flags
        writeLE(out, 8, 2);           // method
        writeLE(out, 0, 2);
        writeLE(out, 0x21, 2);
        writeLE(out, crc, 4);
        writeLE(out, data.length, 4); // csize（真值）
        writeLE(out, declaredUncompressed, 4); // usize（谎报）
        writeLE(out, nameBytes.length, 2);
        writeLE(out, 0, 2);
        writeLE(out, 0, 2);
        writeLE(out, 0, 2);
        writeLE(out, 0, 2);
        writeLE(out, 0, 4);
        writeLE(out, 0, 4);
        out.write(nameBytes);
        int cenSize = out.size() - cenOffset;
        // EOCD
        writeLE(out, 0x06054b50L, 4);
        writeLE(out, 0, 2);
        writeLE(out, 0, 2);
        writeLE(out, 1, 2);
        writeLE(out, 1, 2);
        writeLE(out, cenSize, 4);
        writeLE(out, cenOffset, 4);
        writeLE(out, 0, 2);
        return out.toByteArray();
    }

    /** 多条目谎报总量形态：N 个 CEN 顺序排在 N 段数据后（EOCD 计 N）。 */
    private static byte[] concatManualZips(String[] names, long[] declared) throws Exception {
        byte[] raw = new byte[16];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) i;
        }
        // nowrap 同上：raw deflate
        Deflater deflater = new Deflater(6, true);
        deflater.setInput(raw);
        deflater.finish();
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        byte[] buf = new byte[256];
        while (!deflater.finished()) {
            compressed.write(buf, 0, deflater.deflate(buf));
        }
        deflater.end();
        byte[] data = compressed.toByteArray();
        java.util.zip.CRC32 crc32 = new java.util.zip.CRC32();
        crc32.update(raw);
        long crc = crc32.getValue();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int[] offsets = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            byte[] nameBytes = names[i].getBytes("US-ASCII");
            offsets[i] = out.size();
            writeLE(out, 0x04034b50L, 4);
            writeLE(out, 20, 2);
            writeLE(out, 0, 2);
            writeLE(out, 8, 2);
            writeLE(out, 0, 2);
            writeLE(out, 0x21, 2);
            writeLE(out, crc, 4);
            writeLE(out, data.length, 4);
            writeLE(out, 16, 4); // LOC usize 真值（CEN 才是谎报面）
            writeLE(out, nameBytes.length, 2);
            writeLE(out, 0, 2);
            out.write(nameBytes);
            out.write(data);
        }
        int cenOffset = out.size();
        int cenSize = 0;
        for (int i = 0; i < names.length; i++) {
            byte[] nameBytes = names[i].getBytes("US-ASCII");
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            writeLE(b, 0x02014b50L, 4);
            writeLE(b, 20, 2);
            writeLE(b, 20, 2);
            writeLE(b, 0, 2);
            writeLE(b, 8, 2);
            writeLE(b, 0, 2);
            writeLE(b, 0x21, 2);
            writeLE(b, crc, 4);
            writeLE(b, data.length, 4);
            writeLE(b, declared[i], 4);
            writeLE(b, nameBytes.length, 2);
            writeLE(b, 0, 2);
            writeLE(b, 0, 2);
            writeLE(b, 0, 2);
            writeLE(b, 0, 2);
            writeLE(b, 0, 4);
            writeLE(b, offsets[i], 4);
            b.write(nameBytes);
            byte[] block = b.toByteArray();
            out.write(block);
            cenSize += block.length;
        }
        writeLE(out, 0x06054b50L, 4);
        writeLE(out, 0, 2);
        writeLE(out, 0, 2);
        writeLE(out, names.length, 2);
        writeLE(out, names.length, 2);
        writeLE(out, cenSize, 4);
        writeLE(out, cenOffset, 4);
        writeLE(out, 0, 2);
        return out.toByteArray();
    }

    private static void writeLE(ByteArrayOutputStream out, long value, int bytes) {
        long v = value;
        for (int i = 0; i < bytes; i++) {
            out.write((int) (v & 0xFF));
            v >>>= 8;
        }
    }
}
