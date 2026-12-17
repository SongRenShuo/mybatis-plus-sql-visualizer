package cn.song.mybatisplus.visualizer.update;

import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.CheckResult;
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.InstallResult;
import com.intellij.openapi.util.io.FileUtil;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 更新编排单测（T-M28-02）：check / downloadAndInstall 全分支——fetch/download/install
 * 均为注入 seam（<b>不触达网络与平台安装</b>），临时文件清理断言。
 *
 * <p>T-ChannelBridge T4：{@code check} 增加了「与市场最高正式版合并」这一步（默认接线 = 真探测）。本文件
 * 的用例<b>全部只考单源（Gitee 清单）语义</b>，故显式注入 {@code probe → null}（市场侧不可用）。
 * 不注入的话它们会真去打 {@code plugins.jetbrains.com}——读数取决于「本机能不能上网」和「市场上有没有
 * 更高版本」，这正是必须避免的环境依赖（2026-12-09 实测：不注入时 {@code checkNewerVersionIsAvailable}
 * 因市场 2026.12.9 更高而红）。双源合并本身的用例在 {@link MarketplaceUpdateProbeTest}。</p>
 */
public class PluginUpdateRunnerTest {

    private static final UpdateManifest manifest =
            new UpdateManifest("2026.8.15", "https://example.com/plugin.zip", null, null, null);

    /** 市场侧「不可用」的探针替身：单源语义用例一律用它，保证不触网、不随市场版本漂移。 */
    private static final java.util.function.Supplier<MarketplaceUpdateProbe.Release> NO_MARKETPLACE = () -> null;

    /** 全参 check 的便捷形态：probe 注入 NO_MARKETPLACE，policy/probeEnabled 用生产默认。 */
    private static CheckResult checkSingle(String currentVersion,
            Function<String, UpdateApi.FetchOutcome> fetch) {
        return PluginUpdateRunner.check(currentVersion,
            UpdateSource.INSTANCE.manifestUrl(),
            UpdateSourcePolicy::policy,
            () -> true,
            NO_MARKETPLACE,
            fetch);
    }

    /** 全参 check 的便捷形态（指定 manifestUrl）：probe 注入 NO_MARKETPLACE。 */
    private static CheckResult checkSingle(String currentVersion, String manifestUrl,
            Function<String, UpdateApi.FetchOutcome> fetch) {
        return PluginUpdateRunner.check(currentVersion,
            manifestUrl,
            UpdateSourcePolicy::policy,
            () -> true,
            NO_MARKETPLACE,
            fetch);
    }

    // ---------------- check ----------------

    @Test
    public void checkCurrentVersionUnavailableIsFailure() throws Exception {
        CheckResult result = PluginUpdateRunner.check(null, s -> {
            throw new AssertionError("fetch must not be called");
        });
        assertTrue(result instanceof CheckResult.Failure);
    }

    @Test
    public void checkFetchFailureIsFailure() throws Exception {
        CheckResult result = PluginUpdateRunner.check("2026.8.14", s -> new UpdateApi.FetchOutcome.NetworkError("null"));
        assertTrue(result instanceof CheckResult.Failure);
    }

    @Test
    public void checkMalformedManifestIsFailure() throws Exception {
        CheckResult result = PluginUpdateRunner.check("2026.8.14", s -> new UpdateApi.FetchOutcome.Success("not json"));
        assertTrue(result instanceof CheckResult.Failure);
    }

    @Test
    public void checkNewerVersionIsAvailable() throws Exception {
        CheckResult result = checkSingle("2026.8.14", s ->
                new UpdateApi.FetchOutcome.Success("{\"version\":\"2026.8.15\",\"downloadUrl\":\"https://example.com/plugin.zip\"}"));
        assertEquals(new CheckResult.Available(manifest), result);
    }

    @Test
    public void checkSameOrOlderIsUpToDate() throws Exception {
        CheckResult same = checkSingle("2026.8.15", s ->
                new UpdateApi.FetchOutcome.Success("{\"version\":\"2026.8.15\",\"downloadUrl\":\"https://example.com/plugin.zip\"}"));
        CheckResult older = checkSingle("2026.8.16", s ->
                new UpdateApi.FetchOutcome.Success("{\"version\":\"2026.8.15\",\"downloadUrl\":\"https://example.com/plugin.zip\"}"));
        assertTrue(same instanceof CheckResult.UpToDate);
        assertTrue(older instanceof CheckResult.UpToDate);
    }

    // ---------- T-DevUpdateChannel：manifestUrl 第三参（带默认值，不破坏既有尾随 lambda 调用） ----------

    @Test
    public void checkUsesInjectedManifestUrl() throws Exception {
        String preview = "https://example.com/update/preview.update.json";
        final String[] seen = {null};
        CheckResult result = checkSingle("2026.8.14", preview, url -> {
            seen[0] = url;
            return new UpdateApi.FetchOutcome.Success(
                "{\"version\":\"2026.8.15\",\"downloadUrl\":\"https://example.com/plugin.zip\"}");
        });
        assertEquals("开发版通道必须读注入的预览清单地址", preview, seen[0]);
        assertEquals(new CheckResult.Available(manifest), result);
    }

    @Test
    public void checkDefaultManifestUrlIsStableChannel() throws Exception {
        // 不传第三参时仍读正式清单（回归：分流不得污染正式通道）
        final String[] seen = {null};
        checkSingle("2026.8.14", url -> {
            seen[0] = url;
            return new UpdateApi.FetchOutcome.Success("{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://example.com/p.zip\"}");
        });
        assertEquals(UpdateSource.INSTANCE.manifestUrl(), seen[0]);
        assertFalse("正式通道不得读预览清单", seen[0].contains("preview.update.json"));
    }

    // ---------- T-ChannelBridge T4：市场侧读数不得改写「清单侧失败」 ----------

    @Test
    public void checkManifestFailureIsNotOverriddenByMarketplace() throws Exception {
        // 计划 §五 T4 只规定「市场侧失败 → 退回今天的行为」，未规定反向。
        // 取最保守的一支：内测通道 404/断网时如实报错，市场有更高版本也不改写失败态——
        // 用户该知道「你的内测通道断了」，而不是被市场包糊过去；探针连调都不调（先判失败再判策略）。
        final boolean[] probed = {false};
        CheckResult result = PluginUpdateRunner.check(
            "2026.8.14",
            UpdateSource.INSTANCE.manifestUrl(),
            UpdateSourcePolicy::policy,
            () -> true,
            () -> {
                probed[0] = true;
                return new MarketplaceUpdateProbe.Release(
                    "2026.12.9",
                    "https://example.com/market.zip",
                    1234554L,
                    "243.0",
                    null);
            },
            url -> new UpdateApi.FetchOutcome.HttpError(404));
        assertEquals(
            PluginUpdateRunner.FailureKind.CHANNEL_MISSING,
            ((CheckResult.Failure) result).kind());
        assertFalse("失败态不改写，市场侧不必探测", probed[0]);
    }

    // ---------------- downloadAndInstall ----------------

    @Test
    public void downloadAndInstallHappyPath() throws Exception {
        final boolean[] installCalled = {false};
        InstallResult result = runWithTempZip(zip ->
                PluginUpdateRunner.downloadAndInstall(manifest, null,
                        (url, target) -> { try { copyTo(zip, target); } catch (java.io.IOException e) { throw new RuntimeException(e); } },
                        path -> {
                            installCalled[0] = true;
                            return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                        }));
        assertEquals(new PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result);
        assertTrue(installCalled[0]);
    }

    @Test
    public void downloadAndInstallRemovesTempFile() throws IOException {
        File tempDir = FileUtil.createTempDirectory("mpvs-test-", null, false);
        try {
            List<File> tempFiles = new ArrayList<>();
            PluginUpdateRunner.downloadAndInstall(manifest, null,
                    (url, target) -> {
                        try {
                            writeZip(target.toFile());
                        } catch (java.io.IOException e) {
                            throw new RuntimeException(e);
                        }
                        tempFiles.add(target.toFile());
                    },
                    path -> new PluginUpdateRunner.InstallResult.InstalledRestartRequired());
            assertTrue(tempFiles.stream().allMatch(f -> !f.exists()));
        } finally {
            FileUtil.delete(tempDir);
        }
    }

    @Test
    public void downloadAndInstallDownloadFailureCleansUp() throws Exception {
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    throw new RuntimeException("connection refused");
                },
                path -> {
                    throw new AssertionError("install must not be called");
                });
        assertTrue(result instanceof InstallResult.Failed);
        assertTrue(((InstallResult.Failed) result).message().contains("connection refused"));
    }

    @Test
    public void downloadAndInstallInvalidZipIsFailed() throws Exception {
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    try {
                        Files.writeString(target, "<html>error page</html>");
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertTrue(result instanceof InstallResult.Failed);
        assertFalse(installCalled[0]);
    }

    @Test
    public void downloadAndInstallEmptyFileIsFailed() throws Exception {
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                },
                path -> new PluginUpdateRunner.InstallResult.InstalledRestartRequired());
        assertTrue(result instanceof InstallResult.Failed);
    }

    @Test
    public void downloadAndInstallInstallFailurePropagates() throws Exception {
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> { try { writeZip(target.toFile()); } catch (java.io.IOException e) { throw new RuntimeException(e); } },
                path -> new InstallResult.Failed("install rejected"));
        assertEquals(new InstallResult.Failed("install rejected"), result);
    }

    @Test
    public void downloadAndInstallInstallExceptionIsFailed() throws Exception {
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> { try { writeZip(target.toFile()); } catch (java.io.IOException e) { throw new RuntimeException(e); } },
                path -> {
                    throw new RuntimeException("boom");
                });
        assertTrue(result instanceof InstallResult.Failed);
        assertTrue(((InstallResult.Failed) result).message().contains("boom"));
    }

    @Test
    public void downloadAndInstall404IsNotPublished() throws Exception {
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    throw new RuntimeException(new com.intellij.util.io.HttpRequests.HttpStatusException("Not Found for url: " + url, 404, url));
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertEquals(new InstallResult.NotPublished(404), result);
        assertFalse("包没发布时不得进入安装", installCalled[0]);
    }

    @Test
    public void downloadAndInstall410IsNotPublished() throws Exception {
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    throw new RuntimeException(new com.intellij.util.io.HttpRequests.HttpStatusException("Gone for url: " + url, 410, url));
                },
                path -> {
                    throw new AssertionError("install must not be called");
                });
        assertEquals(new InstallResult.NotPublished(410), result);
    }

    @Test
    public void downloadAndInstallWrapped404IsStillNotPublished() throws Exception {
        // saveToFile 视版本可能把状态异常包一层 IOException——挖异常链，别漏判
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    throw new RuntimeException(new java.io.IOException("download failed",
                        new com.intellij.util.io.HttpRequests.HttpStatusException("Not Found for url: " + url, 404, url)));
                },
                path -> {
                    throw new AssertionError("install must not be called");
                });
        assertEquals(new InstallResult.NotPublished(404), result);
    }

    @Test
    public void downloadAndInstallHttp500IsFailedNotNotPublished() throws Exception {
        // 反扩散：404 友好化不得吞掉其余失败
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    throw new RuntimeException(new com.intellij.util.io.HttpRequests.HttpStatusException("Server Error for url: " + url, 500, url));
                },
                path -> {
                    throw new AssertionError("install must not be called");
                });
        assertTrue("HTTP 500 必须仍是 Failed", result instanceof InstallResult.Failed);
    }

    @Test
    public void downloadAndInstallIoFailureIsFailedNotNotPublished() throws Exception {
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    throw new RuntimeException(new java.io.IOException("connection reset"));
                },
                path -> {
                    throw new AssertionError("install must not be called");
                });
        assertTrue(result instanceof InstallResult.Failed);
        assertTrue(((InstallResult.Failed) result).message().contains("connection reset"));
    }

    // ---------- T-MultiCopy T2：多副本前置门的「拦下」结果必须原样透传 ----------

    @Test
    public void downloadAndInstallBlockedByCopiesPassesThrough() throws Exception {
        List<String> dirs = List.of("/a", "/b");
        InstallResult result = PluginUpdateRunner.downloadAndInstall(manifest, null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> new InstallResult.BlockedByCopies(dirs));
        // 透传，不降级成 Failed / InstalledRestartRequired——「拦下」与「装完了」是两回事，
        // 编排层不得替安装层改判（否则启动通知会说「重启生效」，正是 R3 的假象）
        assertEquals(
            new InstallResult.BlockedByCopies(dirs),
            result);
    }

    // ---------------- isValidZip ----------------

    @Test
    public void isValidZipAcceptsRealZip() throws IOException {
        File f = FileUtil.createTempFile("mpvs-test-", ".zip", false);
        try {
            writeZip(f);
            assertTrue(PluginUpdateRunner.isValidZip(f));
        } finally {
            FileUtil.delete(f);
        }
    }

    @Test
    public void isValidZipRejectsGarbage() throws IOException {
        File f = FileUtil.createTempFile("mpvs-test-", ".zip", false);
        try {
            Files.writeString(f.toPath(), "not a zip");
            assertFalse(PluginUpdateRunner.isValidZip(f));
            assertFalse(PluginUpdateRunner.isValidZip(new File("missing.zip")));
        } finally {
            FileUtil.delete(f);
        }
    }

    // ---------------- helpers ----------------

    private static InstallResult runWithTempZip(Function<Path, InstallResult> block) throws IOException {
        File f = FileUtil.createTempFile("mpvs-test-", ".zip", false);
        try {
            writeZip(f);
            return block.apply(f.toPath());
        } finally {
            FileUtil.delete(f);
        }
    }

    private static void copyTo(Path from, Path target) throws IOException {
        Files.write(target, Files.readAllBytes(from));
    }

    private static void writeZip(File file) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            zip.putNextEntry(new ZipEntry("lib/plugin.jar"));
            zip.write(new byte[]{1, 2, 3});
            zip.closeEntry();
        }
    }
}
