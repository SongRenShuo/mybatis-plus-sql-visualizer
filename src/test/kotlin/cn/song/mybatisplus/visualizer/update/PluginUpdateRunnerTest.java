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

    // ---------------- SEC-04：下载包 sha256 校验 ----------------

    /** 带指定 sha256 的清单副本（其余字段不变）。 */
    private static UpdateManifest withSha256(UpdateManifest m, String sha256) {
        return new UpdateManifest(m.version(), m.downloadUrl(), m.changeNotes(), m.publishDate(),
                m.sinceBuild(), m.source(), sha256);
    }

    /** 带指定 signature 的清单副本（其余字段不变）。 */
    private static UpdateManifest withSignature(UpdateManifest m, String signature) {
        return new UpdateManifest(m.version(), m.downloadUrl(), m.changeNotes(), m.publishDate(),
                m.sinceBuild(), m.source(), m.sha256(), signature);
    }

    /** 夹具 zip（{@link #writeZip} 的产物）的 sha256 摘要——64 位小写 hex；独立计算，不断言被测内核。 */
    private static String sha256OfZipFixture() throws Exception {
        File f = FileUtil.createTempFile("mpvs-sha-", ".zip", false);
        try {
            writeZip(f);
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f.toPath()));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } finally {
            FileUtil.delete(f);
        }
    }

    @Test
    public void downloadAndInstallMatchingSha256Installs() throws Exception {
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(
                withSha256(manifest, sha256OfZipFixture()),
                null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertEquals("摘要一致必须放行安装",
                new PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result);
        assertTrue(installCalled[0]);
    }

    @Test
    public void downloadAndInstallMismatchedSha256IsRejectedWithoutInstall() throws Exception {
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(
                withSha256(manifest, "0".repeat(64)),
                null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertTrue("坏 sha256 必须拒装: " + result, result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertFalse("摘要不匹配不得触达 install", installCalled[0]);
        assertTrue(
                "失败信息面向用户可读（含 sha256 语义）: " + ((InstallResult.Failed) result).message(),
                ((InstallResult.Failed) result).message().contains("SHA-256"));
    }

    @Test
    public void downloadAndInstallMissingSha256SkipsCheckAndInstalls() throws Exception {
        // 清单未声明 sha256（旧清单/市场包形态）→ 跳过校验并 WARN，行为与历史一致
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(
                withSha256(manifest, null),
                null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertEquals(new PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result);
        assertTrue("缺 sha256 不得拦安装", installCalled[0]);
    }

    @Test
    public void downloadAndInstallUppercaseSha256InManifestIsAccepted() throws Exception {
        // 比对双端小写归一：发布口径恒小写，大写声明值容错放行（同一摘要）
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(
                withSha256(manifest, sha256OfZipFixture().toUpperCase()),
                null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertEquals(new PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result);
        assertTrue(installCalled[0]);
    }

    @Test
    public void downloadAndInstallMalformedSha256IsRejected() throws Exception {
        // 声明值不是 64 位 hex（截断/带非 hex 字符）→ 比对必不匹配 → 拒装
        for (String bad : List.of("abc123", "z".repeat(64), "a".repeat(63) + " ")) {
            final boolean[] installCalled = {false};
            InstallResult result = PluginUpdateRunner.downloadAndInstall(
                    withSha256(manifest, bad),
                    null,
                    (url, target) -> {
                        try {
                            writeZip(target.toFile());
                        } catch (java.io.IOException e) {
                            throw new RuntimeException(e);
                        }
                    },
                    path -> {
                        installCalled[0] = true;
                        return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                    });
            assertTrue("坏格式 sha256「" + bad + "」必须拒装: " + result,
                    result instanceof PluginUpdateRunner.InstallResult.Failed);
            assertFalse("坏格式 sha256 不得触达 install", installCalled[0]);
        }
    }

    @Test
    public void verifySha256KernelMissingOkMismatch() throws Exception {
        File f = FileUtil.createTempFile("mpvs-sha-", ".zip", false);
        try {
            writeZip(f);
            PluginUpdateRunner.DigestCheck actual = PluginUpdateRunner.verifySha256(f.toPath(), null);
            assertEquals("null 声明 = Missing（跳过校验）",
                    PluginUpdateRunner.DigestCheck.Missing.INSTANCE, actual);
            PluginUpdateRunner.DigestCheck right =
                    PluginUpdateRunner.verifySha256(f.toPath(), sha256OfZipFixture());
            assertEquals("实算一致 = Ok", new PluginUpdateRunner.DigestCheck.Ok(), right);
            PluginUpdateRunner.DigestCheck wrong =
                    PluginUpdateRunner.verifySha256(f.toPath(), "f".repeat(64));
            assertTrue("不一致 = Mismatch", wrong instanceof PluginUpdateRunner.DigestCheck.Mismatch);
            assertEquals("Mismatch 携带实算值供对账", sha256OfZipFixture(),
                    ((PluginUpdateRunner.DigestCheck.Mismatch) wrong).actual());
            // 空白声明视同未声明
            assertEquals(PluginUpdateRunner.DigestCheck.Missing.INSTANCE,
                    PluginUpdateRunner.verifySha256(f.toPath(), "   "));
        } finally {
            FileUtil.delete(f);
        }
    }

    // ---------------- SEC-10：下载包 Ed25519 签名校验 ----------------

    @Test
    public void downloadAndInstallMissingSignatureSkipsCheckAndInstalls() throws Exception {
        // 清单未声明 signature（旧清单/市场包形态）→ 跳过验签并 WARN，行为与历史一致
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(
                withSignature(manifest, null),
                null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertEquals(new PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result);
        assertTrue("缺 signature 不得拦安装", installCalled[0]);
    }

    @Test
    public void downloadAndInstallMismatchedSignatureIsRejectedWithoutInstall() throws Exception {
        // 声明了签名但与包不符（64 字节零签名对内置公钥验签必败）→ 拒装
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(
                withSignature(manifest, java.util.Base64.getEncoder().encodeToString(new byte[64])),
                null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertTrue("签名不符必须拒装: " + result, result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertFalse("签名不符不得触达 install", installCalled[0]);
        assertTrue(
                "失败信息面向用户可读（含签名语义）: " + ((InstallResult.Failed) result).message(),
                ((InstallResult.Failed) result).message().contains("签名"));
    }

    @Test
    public void downloadAndInstallMalformedSignatureIsRejectedWithoutInstall() throws Exception {
        // 声明了签名但 Base64 坏 → Unavailable → 拒装
        final boolean[] installCalled = {false};
        InstallResult result = PluginUpdateRunner.downloadAndInstall(
                withSignature(manifest, "!!!not-base64!!!"),
                null,
                (url, target) -> {
                    try {
                        writeZip(target.toFile());
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                },
                path -> {
                    installCalled[0] = true;
                    return new PluginUpdateRunner.InstallResult.InstalledRestartRequired();
                });
        assertTrue("坏签名格式必须拒装: " + result, result instanceof PluginUpdateRunner.InstallResult.Failed);
        assertFalse("坏签名格式不得触达 install", installCalled[0]);
        assertTrue(((InstallResult.Failed) result).message().contains("签名"));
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

    /**
     * 夹具 zip：<b>字节确定性</b>（SEC-04 摘要用例的前提）——条目时间固定为 DOS 纪元（
     * {@code time = 0}，JDK 落到 {@code DOSTIME_BEFORE_1980} 常量），否则 {@code ZipEntry} 默认取当前时钟、
     * 两次 {@code writeZip} 跨 2 秒边界就会产出不同摘要，{@link #sha256OfZipFixture} 与下载件对不上而假红。
     */
    private static void writeZip(File file) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            ZipEntry entry = new ZipEntry("lib/plugin.jar");
            entry.setTime(0L);
            zip.putNextEntry(entry);
            zip.write(new byte[]{1, 2, 3});
            zip.closeEntry();
        }
    }
}
