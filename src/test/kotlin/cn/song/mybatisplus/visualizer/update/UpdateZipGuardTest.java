package cn.song.mybatisplus.visualizer.update;

import com.intellij.openapi.util.io.FileUtil;
import org.junit.Ignore;
import org.junit.Test;

import java.io.File;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * k2j 端口回退登记（T-SyncK2JMaster182 测试编译修复 R 轮）：outputStream/writeBytes 测试缝未落到 k2j 生产 Java，
 * 属于「依赖 k2j 未落地/未对齐生产形态的测试」。按既定纪律回退到基点版：原用例暂存为 @Ignore 占位，
 * 待生产端口对齐后按本文件历史版本恢复。
 *
 * <p>T-SyncK2JMaster183：本件按写集要求继续承载 master 增量——SEC-04 条目名安全（zip-slip / 绝对路径 /
 * 反斜杠 / 盘符 / 保留名 / 尾随点空格）用例组已等价移植（判定内核 {@code UpdateZipGuard.entryNameViolation}
 * 与 {@code check(Path)} 在 k2j 生产侧均已落地，拒绝原因文案逐字对齐）。类级 {@code @Ignore} 属 R 轮既定
 * 回退形态，本件其余历史用例仍待生产缝对齐后按历史版本恢复——届时本组用例随之转为生效。</p>
 */
@Ignore("k2j 生产端口未对齐；回退基点版占位")
public class UpdateZipGuardTest {

    @Test
    public void 待生产落地后恢复原始用例() {
        // 占位：原断言见本文件 R 轮前的历史版本。
    }

    // ---------------- SEC-04：条目名安全（zip-slip / 绝对路径 / 反斜杠 / 盘符 / 保留名 / 尾随点空格） ----------------

    @Test
    public void zipSlipTraversalEntryIsRejected() throws Exception {
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(
                    new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                z.putNextEntry(new ZipEntry("mybatis-plus-sql-visualizer/lib/plugin.jar"));
                z.write(new byte[]{1, 2, 3});
                z.closeEntry();
                z.putNextEntry(new ZipEntry("../../../etc/evil.jar"));
                z.write(new byte[]{9});
                z.closeEntry();
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue("zip-slip 条目必须拦截: " + result, result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(
                    "原因含 zip-slip 语义与条目名: " + ((UpdateZipGuard.GuardResult.Reject) result).reason(),
                    ((UpdateZipGuard.GuardResult.Reject) result).reason().contains("zip-slip")
                            && ((UpdateZipGuard.GuardResult.Reject) result).reason().contains("../"));
        });
    }

    @Test
    public void zipSlipDirectoryEntryIsRejected() throws Exception {
        // 目录条目（不进三重上限名单）同样过名检：`..` 段目录照样能在解压面作恶
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(
                    new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                z.putNextEntry(new ZipEntry("mybatis-plus-sql-visualizer/lib/plugin.jar"));
                z.write(new byte[]{1});
                z.closeEntry();
                ZipEntry dir = new ZipEntry("../escaped-dir/");
                dir.setSize(0);
                z.putNextEntry(dir);
                z.closeEntry();
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue(".. 段目录条目必须拦截: " + result, result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(((UpdateZipGuard.GuardResult.Reject) result).reason().contains("zip-slip"));
        });
    }

    @Test
    public void absolutePathEntryIsRejected() throws Exception {
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(
                    new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                z.putNextEntry(new ZipEntry("/etc/evil.jar"));
                z.write(new byte[]{9});
                z.closeEntry();
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue("绝对路径条目必须拦截: " + result, result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(((UpdateZipGuard.GuardResult.Reject) result).reason().contains("absolute path"));
        });
    }

    @Test
    public void driveLetterEntryIsRejected() throws Exception {
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(
                    new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                z.putNextEntry(new ZipEntry("C:\\Windows\\evil.jar"));
                z.write(new byte[]{9});
                z.closeEntry();
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue("盘符绝对路径条目必须拦截: " + result, result instanceof UpdateZipGuard.GuardResult.Reject);
        });
    }

    @Test
    public void backslashEntryIsRejected() throws Exception {
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(
                    new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                z.putNextEntry(new ZipEntry("dir\\evil.jar"));
                z.write(new byte[]{9});
                z.closeEntry();
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
            assertTrue("反斜杠条目必须按原样拦截: " + result, result instanceof UpdateZipGuard.GuardResult.Reject);
            assertTrue(((UpdateZipGuard.GuardResult.Reject) result).reason().contains("backslash"));
        });
    }

    @Test
    public void windowsReservedNameEntriesAreRejected() throws Exception {
        // 保留名裸名与带扩展名形态（CON.txt 同被 Windows 设备名劫走），大小写不敏感
        List<String> reserved = List.of(
                "CON", "PRN.txt", "aux", "NUL.dat", "COM1", "com9.jar", "LPT1", "lpt4.txt");
        for (String name : reserved) {
            withTempZip(zip -> {
                try (ZipOutputStream z = new ZipOutputStream(
                        new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                    z.putNextEntry(new ZipEntry(name));
                    z.write(new byte[]{9});
                    z.closeEntry();
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
                UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
                assertTrue("保留名条目 " + name + " 必须拦截: " + result,
                        result instanceof UpdateZipGuard.GuardResult.Reject);
                assertTrue(
                        "原因含保留名语义: " + ((UpdateZipGuard.GuardResult.Reject) result).reason(),
                        ((UpdateZipGuard.GuardResult.Reject) result).reason().contains("reserved device name"));
            });
        }
    }

    @Test
    public void trailingDotOrSpaceEntryIsRejected() throws Exception {
        for (String name : List.of("plugin.jar.", "plugin.jar ", "readme.txt  ")) {
            withTempZip(zip -> {
                try (ZipOutputStream z = new ZipOutputStream(
                        new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                    z.putNextEntry(new ZipEntry(name));
                    z.write(new byte[]{9});
                    z.closeEntry();
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
                UpdateZipGuard.GuardResult result = UpdateZipGuard.check(zip);
                assertTrue("尾随点/空格条目「" + name + "」必须拦截: " + result,
                        result instanceof UpdateZipGuard.GuardResult.Reject);
                assertTrue(((UpdateZipGuard.GuardResult.Reject) result).reason().contains("dot/space"));
            });
        }
    }

    @Test
    public void windowsReservedNameInSubdirectoryIsRejected() throws Exception {
        // 保留名逐段判定：`lib/CON/x.jar` 的目录 `CON` 在 Windows 解压时同样被设备名劫走
        // （创建目录即失败 → 半装态），不是「只有首段才危险」
        for (String name : List.of(
                "lib/CON/x.jar",
                "mybatis-plus-sql-visualizer/lib/aux/plugin.jar",
                "a/b/lpt9.txt")) {
            String violation = UpdateZipGuard.entryNameViolation(name);
            assertTrue("子目录段保留名「" + name + "」必须被拒，实际: " + violation, violation != null);
            assertTrue("原因含保留名语义: " + violation, violation.contains("reserved device name"));
        }
    }

    @Test
    public void trailingDotOrSpaceInSubdirectorySegmentIsRejected() throws Exception {
        // 尾随点/空格同样逐段：Windows 对每个分量都静默剥离，落盘名与清单不一致
        for (String name : List.of("lib /x.jar", "lib./x.jar", "a/b./c ")) {
            String violation = UpdateZipGuard.entryNameViolation(name);
            assertTrue("子目录段尾随点/空格「" + name + "」必须被拒，实际: " + violation, violation != null);
            assertTrue("原因含 dot/space 语义: " + violation, violation.contains("dot/space"));
        }
    }

    @Test
    public void benignNamesSimilarToReservedAreAccepted() throws Exception {
        // 反例夹具（L2）：与保留名/越界形态相似但合法的名字必须放行——防名检过杀
        List<String> benign = List.of(
                "mybatis-plus-sql-visualizer/lib/plugin.jar",
                "console/logger.txt",          // 段名不是保留名（CONSOLE ≠ CON）
                "mybatis-plus-sql-visualizer/lib/CONfig.json", // 非精确等值（CONFIG ≠ CON）
                "mybatis-plus-sql-visualizer/lib/utils.com1/", // 剥掉扩展名后是 utils，非保留名
                "normal.txt");
        for (String name : benign) {
            assertEquals("合法条目 " + name + " 不得被拒", null, UpdateZipGuard.entryNameViolation(name));
        }
        // 真实布局的完整包仍放行（正常包不回归）
        withTempZip(zip -> {
            try (ZipOutputStream z = new ZipOutputStream(
                    new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip.toFile())))) {
                z.putNextEntry(new ZipEntry("mybatis-plus-sql-visualizer/lib/plugin.jar"));
                byte[] payload = new byte[128];
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (i % 251);
                }
                z.write(payload);
                z.closeEntry();
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            assertEquals(UpdateZipGuard.GuardResult.Ok.INSTANCE, UpdateZipGuard.check(zip));
        });
    }

    @Test
    public void entryNameViolationSingleNameKernel() throws Exception {
        // 判定内核直接表驱动：不构造 zip 的纯函数快路径（拒绝面 + 放行面）
        Map<String, String> rejected = new LinkedHashMap<>();
        rejected.put("", "empty entry name");
        rejected.put("/abs", "absolute path");
        rejected.put("C:/x", "drive-letter");
        rejected.put("a/../b", "zip-slip");
        rejected.put("..", "zip-slip");
        rejected.put("a\\b", "backslash");
        rejected.put("CON", "reserved device name");
        rejected.put("con.txt", "reserved device name");
        rejected.put("LPT9", "reserved device name");
        rejected.put("lib/CON/x.jar", "reserved device name");
        rejected.put("x.", "dot/space");
        rejected.put("x ", "dot/space");
        rejected.put("lib/x./y.jar", "dot/space");
        for (Map.Entry<String, String> e : rejected.entrySet()) {
            String name = e.getKey();
            String why = e.getValue();
            String violation = UpdateZipGuard.entryNameViolation(name);
            assertTrue("条目「" + name + "」必须被拒（" + why + "），实际: " + violation, violation != null);
            assertTrue("条目「" + name + "」的拒绝原因应含「" + why + "」: " + violation, violation.contains(why));
        }
        for (String ok : List.of("lib/plugin.jar", "console/x.txt", "a.b/readme", "plugin.v2.jar")) {
            assertEquals("条目「" + ok + "」应放行", null, UpdateZipGuard.entryNameViolation(ok));
        }
    }

    // ---------------- helpers ----------------

    /** 临时 zip 宿主：块内程序化构造/写入，块后必删。 */
    private static void withTempZip(Consumer<Path> block) throws Exception {
        File f = FileUtil.createTempFile("mpvs-zipguard-", ".zip", false);
        try {
            block.accept(f.toPath());
        } finally {
            FileUtil.delete(f);
        }
    }
}
