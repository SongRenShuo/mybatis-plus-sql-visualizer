package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage;
import cn.song.mybatisplus.visualizer.update.PluginPackageOwnershipKt.Ownership;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * 本地包安装编排单测（T-LocalUpdateDir M3，计划 T3）：installFromLocal 全分支——
 * 归属/布局/兼容性三闸门都拦在安装之前（install seam 零调用）、复制失败、坏包、
 * 守卫拒绝、三态透传、<b>源包不动</b>、临时副本清理。
 *
 * <p>纯 JUnit（不触平台安装与 EDT 编排，install/currentIdeBaseline 走 seam 注入）。</p>
 */
public class PluginUpdateRunnerLocalTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final String ourId = UpdateSource.PLUGIN_ID;
    private final int currentBaseline = 243;

    private String pluginXml(String version, String id, String sinceBuild) {
        String ideaVersion = sinceBuild != null
            ? "<idea-version since-build=\"" + sinceBuild + "\"/>"
            : "";
        return "<idea-plugin>\n"
            + "    <id>" + id + "</id>\n"
            + "    <version>" + version + "</version>\n"
            + "    " + ideaVersion + "\n"
            + "</idea-plugin>";
    }

    private String pluginXml(String version) {
        return pluginXml(version, ourId, "243.*");
    }

    private Path writeIpgpZip(Path target, String xml, int extraEntries) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            ByteArrayOutputStream jarOut = new ByteArrayOutputStream();
            try (ZipOutputStream jar = new ZipOutputStream(jarOut)) {
                jar.putNextEntry(new ZipEntry("META-INF/plugin.xml"));
                jar.write(xml.getBytes());
                jar.closeEntry();
            }
            byte[] jarBytes = jarOut.toByteArray();
            zip.putNextEntry(new ZipEntry(UpdateSource.INSTALL_DIR_NAME + "/lib/plugin-test.jar"));
            zip.write(jarBytes);
            zip.closeEntry();
            for (int i = 0; i < extraEntries; i++) {
                zip.putNextEntry(new ZipEntry(UpdateSource.INSTALL_DIR_NAME + "/lib/filler-" + i + ".txt"));
                zip.write(new byte[0]);
                zip.closeEntry();
            }
        }
        return target;
    }

    /** 记录型 install seam：捕获收到的临时路径与调用次数。 */
    private static final class RecordingInstall
        implements java.util.function.Function<Path, PluginUpdateRunner.InstallResult> {
        final List<Path> calls = new ArrayList<>();

        @Override
        public PluginUpdateRunner.InstallResult apply(Path p) {
            calls.add(p);
            return new PluginUpdateRunner.InstallResult.InstalledDynamic("2026.11.12");
        }
    }

    private LocalPackage localPkg(Path zip) throws Exception {
        return localPkg(zip, "2026.11.12", 243);
    }

    private LocalPackage localPkg(Path zip, String version, Integer sinceBuild) throws Exception {
        var attrs = Files.readAttributes(zip, java.nio.file.attribute.BasicFileAttributes.class);
        return new LocalPackage(
            version,
            zip,
            zip.getFileName().toString(),
            attrs.size(),
            attrs.lastModifiedTime().toMillis(),
            sinceBuild);
    }

    // ---------- 主路径 ----------

    @Test
    public void installFromLocal_happyPath_tempUsedAndCleaned_sourceUntouched() throws Exception {
        Path zip = writeIpgpZip(tmp.getRoot().toPath().resolve("new-2026.11.12.zip"), pluginXml("2026.11.12"), 0);
        byte[] sourceBytes = Files.readAllBytes(zip);
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip), null, PluginPackageOwnershipKt::verify, () -> currentBaseline, install);
        assertTrue("应透传安装结果：" + result,
            result instanceof PluginUpdateRunner.InstallResult.InstalledDynamic);
        assertEquals("install seam 恰好一次", 1, install.calls.size());
        Path tempPath = install.calls.get(0);
        assertTrue("install 收到的应是临时副本而非源文件",
            !tempPath.equals(zip) && !tempPath.startsWith(tmp.getRoot().toPath()));
        // 临时副本已清理；源包原样
        assertFalse("临时副本必须删除（finally）：" + tempPath, Files.exists(tempPath));
        assertTrue("源包必须仍在", Files.exists(zip));
        assertTrue("源包内容不得被改动", java.util.Arrays.equals(sourceBytes, Files.readAllBytes(zip)));
    }

    // ---------- G1：冒名包拦在安装之前 ----------

    @Test
    public void installFromLocal_foreignId_rejectedBeforeInstall() throws Exception {
        Path zip = writeIpgpZip(tmp.getRoot().toPath().resolve("foreign.zip"),
            pluginXml("9.9.9", "com.evil.other", "243.*"), 0);
        byte[] sourceBytes = Files.readAllBytes(zip);
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip, "9.9.9", 243), null, PluginPackageOwnershipKt::verify, () -> currentBaseline, install);
        assertTrue(result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertTrue(((PluginUpdateRunner.InstallResult.Failed) result).message().contains("不是本插件"));
        assertEquals("冒名包不得触达安装", 0, install.calls.size());
        assertTrue(java.util.Arrays.equals(sourceBytes, Files.readAllBytes(zip)));
    }

    // ---------- G2：夹带包拦在安装之前 ----------

    @Test
    public void installFromLocal_taintedPackage_rejectedBeforeInstall() throws Exception {
        Path zip = tmp.getRoot().toPath().resolve("smuggled.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zip))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream jar = new ZipOutputStream(out)) {
                jar.putNextEntry(new ZipEntry("META-INF/plugin.xml"));
                jar.write(pluginXml("2026.11.20").getBytes());
                jar.closeEntry();
            }
            byte[] jarBytes = out.toByteArray();
            z.putNextEntry(new ZipEntry(UpdateSource.INSTALL_DIR_NAME + "/lib/plugin.jar"));
            z.write(jarBytes);
            z.closeEntry();
            z.putNextEntry(new ZipEntry("evil-plugin/lib/evil.jar"));
            z.write(new byte[0]);
            z.closeEntry();
        }
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip, "2026.11.20", 243), null, PluginPackageOwnershipKt::verify, () -> currentBaseline, install);
        assertTrue(result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertTrue(((PluginUpdateRunner.InstallResult.Failed) result).message().contains("已拒绝安装"));
        assertEquals("夹带包不得触达安装", 0, install.calls.size());
    }

    // ---------- D-5：since-build 高于当前 IDE ----------

    @Test
    public void installFromLocal_incompatibleSinceBuild_rejected() throws Exception {
        Path zip = writeIpgpZip(tmp.getRoot().toPath().resolve("newer-ide.zip"),
            pluginXml("2026.11.12", ourId, "263.*"), 0);
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip, "2026.11.12", 263), null, PluginPackageOwnershipKt::verify, () -> currentBaseline, install);
        assertTrue(result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertTrue(
            "文案应给出两侧版本：" + result,
            ((PluginUpdateRunner.InstallResult.Failed) result).message().contains("263"));
        assertEquals(0, install.calls.size());
    }

    @Test
    public void installFromLocal_unknownSinceBuild_notBlocked() throws Exception {
        Path zip = writeIpgpZip(tmp.getRoot().toPath().resolve("nosb.zip"),
            pluginXml("2026.11.12", ourId, null), 0);
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip, "2026.11.12", null), null, PluginPackageOwnershipKt::verify, () -> currentBaseline, install);
        assertTrue("包未声明 since-build 不拦（D-5 口径）：" + result,
            result instanceof PluginUpdateRunner.InstallResult.InstalledDynamic);
    }

    // ---------- 复制与校验失败 ----------

    @Test
    public void installFromLocal_sourceVanishedAfterGate_copyFailure() throws Exception {
        // verify seam 放行，但文件在复制前消失（共享盘掉线形态）；包元数据手工构造（源不存在，无法 stat）
        Path zip = tmp.getRoot().toPath().resolve("ghost.zip");
        LocalPackage pkg = new LocalPackage(
            "2026.11.12",
            zip,
            "ghost.zip",
            1,
            1,
            243);
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            pkg, null,
            path -> Ownership.ours("2026.11.12", 243, UpdateSource.INSTALL_DIR_NAME),
            () -> currentBaseline,
            install);
        assertTrue(result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertTrue(((PluginUpdateRunner.InstallResult.Failed) result).message().contains("无法读取本地安装包"));
        assertEquals(0, install.calls.size());
    }

    @Test
    public void installFromLocal_garbageCopy_invalidZip() throws Exception {
        Path zip = tmp.getRoot().toPath().resolve("junk.zip");
        Files.write(zip, "not a zip".getBytes());
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip), null,
            path -> Ownership.ours("2026.11.12", 243, UpdateSource.INSTALL_DIR_NAME),
            () -> currentBaseline,
            install);
        assertTrue(result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertTrue(((PluginUpdateRunner.InstallResult.Failed) result).message().contains("不是有效的插件压缩包"));
        assertEquals(0, install.calls.size());
    }

    @Test
    public void installFromLocal_guardReject_entriesOverLimit() throws Exception {
        // 65 个非目录条目 > UpdateZipGuard.MAX_ENTRIES(64)：G3 有界守卫拦在安装之前
        Path zip = writeIpgpZip(tmp.getRoot().toPath().resolve("bomb.zip"), pluginXml("2026.11.12"), 65);
        RecordingInstall install = new RecordingInstall();
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip), null, PluginPackageOwnershipKt::verify, () -> currentBaseline, install);
        assertTrue("超限应被守卫拒绝：" + result, result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertTrue(((PluginUpdateRunner.InstallResult.Failed) result).message().contains("未通过安全校验"));
        assertEquals(0, install.calls.size());
    }

    // ---------- 三态透传 ----------

    @Test
    public void installFromLocal_restartRequired_transparent() throws Exception {
        Path zip = writeIpgpZip(tmp.getRoot().toPath().resolve("new.zip"), pluginXml("2026.11.12"), 0);
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip), null, PluginPackageOwnershipKt::verify, () -> currentBaseline,
            path -> new PluginUpdateRunner.InstallResult.InstalledRestartRequired());
        assertEquals(new PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result);
    }

    @Test
    public void installFromLocal_installFailure_transparent() throws Exception {
        Path zip = writeIpgpZip(tmp.getRoot().toPath().resolve("new.zip"), pluginXml("2026.11.12"), 0);
        PluginUpdateRunner.InstallResult result = PluginUpdateRunner.installFromLocal(
            localPkg(zip), null, PluginPackageOwnershipKt::verify, () -> currentBaseline,
            path -> new PluginUpdateRunner.InstallResult.Failed("platform refused"));
        assertTrue(result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertEquals("platform refused", ((PluginUpdateRunner.InstallResult.Failed) result).message());
    }
}
