package cn.song.mybatisplus.visualizer.update

import com.intellij.openapi.util.io.FileUtil
import com.intellij.util.io.HttpRequests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Path
import java.util.zip.ZipOutputStream

/**
 * 更新编排单测（T-M28-02）：check / downloadAndInstall 全分支——fetch/download/install
 * 均为注入 seam（**不触达网络与平台安装**），临时文件清理断言。
 *
 * T-ChannelBridge T4：`check` 增加了「与市场最高正式版合并」这一步（默认接线 = 真探测）。本文件
 * 的用例**全部只考单源（Gitee 清单）语义**，故显式注入 `probe = { null }`（市场侧不可用）。
 * 不注入的话它们会真去打 `plugins.jetbrains.com`——读数取决于「本机能不能上网」和「市场上有没有
 * 更高版本」，这正是必须避免的环境依赖（2026-12-09 实测：不注入时 `checkNewerVersionIsAvailable`
 * 因市场 2026.12.9 更高而红）。双源合并本身的用例在 [MarketplaceUpdateProbeTest]。
 */
class PluginUpdateRunnerTest {

    private val manifest = UpdateManifest(
        version = "2026.8.15",
        downloadUrl = "https://example.com/plugin.zip",
        changeNotes = null,
        publishDate = null,
        sinceBuild = null,
    )

    /** 市场侧「不可用」的探针替身：单源语义用例一律用它，保证不触网、不随市场版本漂移。 */
    private val NO_MARKETPLACE: () -> MarketplaceUpdateProbe.Release? = { null }

    // ---------------- check ----------------

    @Test
    fun checkCurrentVersionUnavailableIsFailure() {
        val result = PluginUpdateRunner.check(null) { throw AssertionError("fetch must not be called") }
        assertTrue(result is PluginUpdateRunner.CheckResult.Failure)
    }

    @Test
    fun checkFetchFailureIsFailure() {
        val result = PluginUpdateRunner.check("2026.8.14") { UpdateApi.FetchOutcome.NetworkError("network unavailable") }
        assertTrue(result is PluginUpdateRunner.CheckResult.Failure)
    }

    @Test
    fun checkMalformedManifestIsFailure() {
        val result = PluginUpdateRunner.check("2026.8.14") { UpdateApi.FetchOutcome.Success("not json") }
        assertTrue(result is PluginUpdateRunner.CheckResult.Failure)
    }

    @Test
    fun checkNewerVersionIsAvailable() {
        val result = PluginUpdateRunner.check("2026.8.14", probe = NO_MARKETPLACE) {
            UpdateApi.FetchOutcome.Success(
                """{"version":"2026.8.15","downloadUrl":"https://example.com/plugin.zip"}""",
            )
        }
        assertEquals(PluginUpdateRunner.CheckResult.Available(manifest), result)
    }

    @Test
    fun checkSameOrOlderIsUpToDate() {
        val same = PluginUpdateRunner.check("2026.8.15", probe = NO_MARKETPLACE) {
            UpdateApi.FetchOutcome.Success(
                """{"version":"2026.8.15","downloadUrl":"https://example.com/plugin.zip"}""",
            )
        }
        val older = PluginUpdateRunner.check("2026.8.16", probe = NO_MARKETPLACE) {
            UpdateApi.FetchOutcome.Success(
                """{"version":"2026.8.15","downloadUrl":"https://example.com/plugin.zip"}""",
            )
        }
        assertTrue(same is PluginUpdateRunner.CheckResult.UpToDate)
        assertTrue(older is PluginUpdateRunner.CheckResult.UpToDate)
    }

    // ---------- T-DevUpdateChannel：manifestUrl 第三参（带默认值，不破坏既有尾随 lambda 调用） ----------

    @Test
    fun checkUsesInjectedManifestUrl() {
        val preview = "https://example.com/update/preview.update.json"
        var seen: String? = null
        val result = PluginUpdateRunner.check("2026.8.14", preview, probe = NO_MARKETPLACE) { url ->
            seen = url
            UpdateApi.FetchOutcome.Success(
                """{"version":"2026.8.15","downloadUrl":"https://example.com/plugin.zip"}""",
            )
        }
        assertEquals("开发版通道必须读注入的预览清单地址", preview, seen)
        assertEquals(PluginUpdateRunner.CheckResult.Available(manifest), result)
    }

    @Test
    fun checkDefaultManifestUrlIsStableChannel() {
        // 不传第三参时仍读正式清单（回归：分流不得污染正式通道）
        var seen: String? = null
        PluginUpdateRunner.check("2026.8.14", probe = NO_MARKETPLACE) { url ->
            seen = url
            UpdateApi.FetchOutcome.Success("""{"version":"2026.8.14","downloadUrl":"https://example.com/p.zip"}""")
        }
        assertEquals(UpdateSource.manifestUrl(), seen)
        assertFalse("正式通道不得读预览清单", seen!!.contains("preview.update.json"))
    }

    // ---------- T-ChannelBridge T4：市场侧读数不得改写「清单侧失败」 ----------

    @Test
    fun checkManifestFailureIsNotOverriddenByMarketplace() {
        // 计划 §五 T4 只规定「市场侧失败 → 退回今天的行为」，未规定反向。
        // 取最保守的一支：内测通道 404/断网时如实报错，市场有更高版本也不改写失败态——
        // 用户该知道「你的内测通道断了」，而不是被市场包糊过去；探针连调都不调（先判失败再判策略）。
        var probed = false
        val result = PluginUpdateRunner.check(
            "2026.8.14",
            probe = {
                probed = true
                MarketplaceUpdateProbe.Release(
                    version = "2026.12.9",
                    downloadUrl = "https://example.com/market.zip",
                    updateId = 1234554,
                    since = "243.0",
                    until = null,
                )
            },
        ) { UpdateApi.FetchOutcome.HttpError(404) }
        assertEquals(
            PluginUpdateRunner.FailureKind.CHANNEL_MISSING,
            (result as PluginUpdateRunner.CheckResult.Failure).kind,
        )
        assertFalse("失败态不改写，市场侧不必探测", probed)
    }

    // ---------------- downloadAndInstall ----------------

    @Test
    fun downloadAndInstallHappyPath() {
        var installCalled = false
        val result = runWithTempZip { zip ->
            PluginUpdateRunner.downloadAndInstall(manifest, null,
                download = { _, target -> copyTo(zip, target) },
                install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
            )
        }
        assertEquals(PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result)
        assertTrue(installCalled)
    }

    @Test
    fun downloadAndInstallRemovesTempFile() {
        val tempDir = FileUtil.createTempDirectory("mpvs-test-", null, false)
        try {
            val tempFiles = mutableListOf<File>()
            PluginUpdateRunner.downloadAndInstall(manifest, null,
                download = { _, target ->
                    writeZip(target.toFile())
                    tempFiles += target.toFile()
                },
                install = { PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
            )
            // 下载/安装成功后临时文件已清理
            assertTrue(tempFiles.all { !it.exists() })
        } finally {
            FileUtil.delete(tempDir)
        }
    }

    @Test
    fun downloadAndInstallDownloadFailureCleansUp() {
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { _, _ -> throw RuntimeException("connection refused") },
            install = { throw AssertionError("install must not be called") },
        )
        assertTrue(result is PluginUpdateRunner.InstallResult.Failed)
        assertTrue((result as PluginUpdateRunner.InstallResult.Failed).message.contains("connection refused"))
    }

    @Test
    fun downloadAndInstallInvalidZipIsFailed() {
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { _, target -> target.toFile().writeText("<html>error page</html>") },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertTrue(result is PluginUpdateRunner.InstallResult.Failed)
        assertFalse(installCalled)
    }

    @Test
    fun downloadAndInstallEmptyFileIsFailed() {
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { _, _ -> /* 不写任何内容 */ },
            install = { PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertTrue(result is PluginUpdateRunner.InstallResult.Failed)
    }

    @Test
    fun downloadAndInstallInstallFailurePropagates() {
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { PluginUpdateRunner.InstallResult.Failed("install rejected") },
        )
        assertEquals(PluginUpdateRunner.InstallResult.Failed("install rejected"), result)
    }

    @Test
    fun downloadAndInstallInstallExceptionIsFailed() {
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { throw RuntimeException("boom") },
        )
        assertTrue(result is PluginUpdateRunner.InstallResult.Failed)
        assertTrue((result as PluginUpdateRunner.InstallResult.Failed).message.contains("boom"))
    }

    // ---------- T-DevUpdateChannel：下载 404/410 = 「包还没发布」，与普通失败分开 ----------

    @Test
    fun downloadAndInstall404IsNotPublished() {
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { url, _ ->
                throw HttpRequests.HttpStatusException("Not Found for url: $url", 404, url)
            },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertEquals(PluginUpdateRunner.InstallResult.NotPublished(404), result)
        assertFalse("包没发布时不得进入安装", installCalled)
    }

    @Test
    fun downloadAndInstall410IsNotPublished() {
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { url, _ -> throw HttpRequests.HttpStatusException("Gone for url: $url", 410, url) },
            install = { throw AssertionError("install must not be called") },
        )
        assertEquals(PluginUpdateRunner.InstallResult.NotPublished(410), result)
    }

    @Test
    fun downloadAndInstallWrapped404IsStillNotPublished() {
        // saveToFile 视版本可能把状态异常包一层 IOException——挖异常链，别漏判
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { url, _ ->
                throw java.io.IOException(
                    "download failed",
                    HttpRequests.HttpStatusException("Not Found for url: $url", 404, url),
                )
            },
            install = { throw AssertionError("install must not be called") },
        )
        assertEquals(PluginUpdateRunner.InstallResult.NotPublished(404), result)
    }

    @Test
    fun downloadAndInstallHttp500IsFailedNotNotPublished() {
        // 反扩散：404 友好化不得吞掉其余失败
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { url, _ -> throw HttpRequests.HttpStatusException("Server Error for url: $url", 500, url) },
            install = { throw AssertionError("install must not be called") },
        )
        assertTrue("HTTP 500 必须仍是 Failed", result is PluginUpdateRunner.InstallResult.Failed)
    }

    @Test
    fun downloadAndInstallIoFailureIsFailedNotNotPublished() {
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { _, _ -> throw java.io.IOException("connection reset") },
            install = { throw AssertionError("install must not be called") },
        )
        assertTrue(result is PluginUpdateRunner.InstallResult.Failed)
        assertTrue((result as PluginUpdateRunner.InstallResult.Failed).message.contains("connection reset"))
    }

    // ---------- T-MultiCopy T2：多副本前置门的「拦下」结果必须原样透传 ----------

    @Test
    fun downloadAndInstallBlockedByCopiesPassesThrough() {
        val dirs = listOf("/a", "/b")
        val result = PluginUpdateRunner.downloadAndInstall(manifest, null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { PluginUpdateRunner.InstallResult.BlockedByCopies(dirs) },
        )
        // 透传，不降级成 Failed / InstalledRestartRequired——「拦下」与「装完了」是两回事，
        // 编排层不得替安装层改判（否则启动通知会说「重启生效」，正是 R3 的假象）
        assertEquals(
            PluginUpdateRunner.InstallResult.BlockedByCopies(dirs),
            result,
        )
    }

    // ---------------- isValidZip ----------------

    @Test
    fun isValidZipAcceptsRealZip() {
        val f = FileUtil.createTempFile("mpvs-test-", ".zip", false)
        try {
            writeZip(f)
            assertTrue(PluginUpdateRunner.isValidZip(f))
        } finally {
            FileUtil.delete(f)
        }
    }

    @Test
    fun isValidZipRejectsGarbage() {
        val f = FileUtil.createTempFile("mpvs-test-", ".zip", false)
        try {
            f.writeText("not a zip")
            assertFalse(PluginUpdateRunner.isValidZip(f))
            assertFalse(PluginUpdateRunner.isValidZip(File("missing.zip")))
        } finally {
            FileUtil.delete(f)
        }
    }

    // ---------------- SEC-04：下载包 sha256 校验 ----------------

    @Test
    fun downloadAndInstallMatchingSha256Installs() {
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(
            manifest.copy(sha256 = sha256OfZipFixture()),
            null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertEquals("摘要一致必须放行安装", PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result)
        assertTrue(installCalled)
    }

    @Test
    fun downloadAndInstallMismatchedSha256IsRejectedWithoutInstall() {
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(
            manifest.copy(sha256 = "0".repeat(64)),
            null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertTrue("坏 sha256 必须拒装: $result", result is PluginUpdateRunner.InstallResult.Failed)
        assertFalse("摘要不匹配不得触达 install", installCalled)
        assertTrue(
            "失败信息面向用户可读（含 sha256 语义）: ${(result as PluginUpdateRunner.InstallResult.Failed).message}",
            result.message.contains("SHA-256"),
        )
    }

    @Test
    fun downloadAndInstallMissingSha256SkipsCheckAndInstalls() {
        // 清单未声明 sha256（旧清单/市场包形态）→ 跳过校验并 WARN，行为与历史一致
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(
            manifest.copy(sha256 = null),
            null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertEquals(PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result)
        assertTrue("缺 sha256 不得拦安装", installCalled)
    }

    @Test
    fun downloadAndInstallUppercaseSha256InManifestIsAccepted() {
        // 比对双端小写归一：发布口径恒小写，大写声明值容错放行（同一摘要）
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(
            manifest.copy(sha256 = sha256OfZipFixture().uppercase()),
            null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertEquals(PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result)
        assertTrue(installCalled)
    }

    @Test
    fun downloadAndInstallMalformedSha256IsRejected() {
        // 声明值不是 64 位 hex（截断/带非 hex 字符）→ 比对必不匹配 → 拒装
        for (bad in listOf("abc123", "z".repeat(64), "${"a".repeat(63)} ")) {
            var installCalled = false
            val result = PluginUpdateRunner.downloadAndInstall(
                manifest.copy(sha256 = bad),
                null,
                download = { _, target -> writeZip(target.toFile()) },
                install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
            )
            assertTrue("坏格式 sha256「$bad」必须拒装: $result", result is PluginUpdateRunner.InstallResult.Failed)
            assertFalse("坏格式 sha256 不得触达 install", installCalled)
        }
    }

    @Test
    fun verifySha256KernelMissingOkMismatch() {
        val f = FileUtil.createTempFile("mpvs-sha-", ".zip", false)
        try {
            writeZip(f)
            val actual = PluginUpdateRunner.verifySha256(f.toPath(), null)
            assertEquals("null 声明 = Missing（跳过校验）", PluginUpdateRunner.DigestCheck.Missing, actual)
            val right = PluginUpdateRunner.verifySha256(f.toPath(), sha256OfZipFixture())
            assertEquals("实算一致 = Ok", PluginUpdateRunner.DigestCheck.Ok, right)
            val wrong = PluginUpdateRunner.verifySha256(f.toPath(), "f".repeat(64))
            assertTrue("不一致 = Mismatch", wrong is PluginUpdateRunner.DigestCheck.Mismatch)
            assertEquals("Mismatch 携带实算值供对账", sha256OfZipFixture(), (wrong as PluginUpdateRunner.DigestCheck.Mismatch).actual)
            // 空白声明视同未声明
            assertEquals(PluginUpdateRunner.DigestCheck.Missing, PluginUpdateRunner.verifySha256(f.toPath(), "   "))
        } finally {
            FileUtil.delete(f)
        }
    }

    // ---------------- SEC-10：下载包 Ed25519 签名校验 ----------------

    @Test
    fun downloadAndInstallMissingSignatureSkipsCheckAndInstalls() {
        // 清单未声明 signature（旧清单/市场包形态）→ 跳过验签并 WARN，行为与历史一致
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(
            manifest.copy(signature = null),
            null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertEquals(PluginUpdateRunner.InstallResult.InstalledRestartRequired(), result)
        assertTrue("缺 signature 不得拦安装", installCalled)
    }

    @Test
    fun downloadAndInstallMismatchedSignatureIsRejectedWithoutInstall() {
        // 声明了签名但与包不符（64 字节零签名对内置公钥验签必败）→ 拒装
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(
            manifest.copy(signature = java.util.Base64.getEncoder().encodeToString(ByteArray(64))),
            null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertTrue("签名不符必须拒装: $result", result is PluginUpdateRunner.InstallResult.Failed)
        assertFalse("签名不符不得触达 install", installCalled)
        assertTrue(
            "失败信息面向用户可读（含签名语义）: ${(result as PluginUpdateRunner.InstallResult.Failed).message}",
            result.message.contains("签名"),
        )
    }

    @Test
    fun downloadAndInstallMalformedSignatureIsRejectedWithoutInstall() {
        // 声明了签名但 Base64 坏 → Unavailable → 拒装
        var installCalled = false
        val result = PluginUpdateRunner.downloadAndInstall(
            manifest.copy(signature = "!!!not-base64!!!"),
            null,
            download = { _, target -> writeZip(target.toFile()) },
            install = { installCalled = true; PluginUpdateRunner.InstallResult.InstalledRestartRequired() },
        )
        assertTrue("坏签名格式必须拒装: $result", result is PluginUpdateRunner.InstallResult.Failed)
        assertFalse("坏签名格式不得触达 install", installCalled)
        assertTrue((result as PluginUpdateRunner.InstallResult.Failed).message.contains("签名"))
    }

    // ---------------- helpers ----------------

    /** 夹具 zip（[writeZip] 的产物）的 sha256 摘要——64 位小写 hex；独立计算，不断言被测内核。 */
    private fun sha256OfZipFixture(): String {
        val f = FileUtil.createTempFile("mpvs-sha-", ".zip", false)
        try {
            writeZip(f)
            return java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes())
                .joinToString("") { "%02x".format(it) }
        } finally {
            FileUtil.delete(f)
        }
    }

    private fun runWithTempZip(block: (Path) -> PluginUpdateRunner.InstallResult): PluginUpdateRunner.InstallResult {
        val f = FileUtil.createTempFile("mpvs-test-", ".zip", false)
        try {
            writeZip(f)
            return block(f.toPath())
        } finally {
            FileUtil.delete(f)
        }
    }

    private fun copyTo(from: Path, target: Path) {
        target.toFile().writeBytes(from.toFile().readBytes())
    }

    /**
     * 夹具 zip：**字节确定性**（SEC-04 摘要用例的前提）——条目时间固定为 DOS 纪元（
     * `time = 0`，JDK 落到 `DOSTIME_BEFORE_1980` 常量），否则 `ZipEntry` 默认取当前时钟、
     * 两次 `writeZip` 跨 2 秒边界就会产出不同摘要，[sha256OfZipFixture] 与下载件对不上而假红。
     */
    private fun writeZip(file: File) {
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("lib/plugin.jar").apply { time = 0L })
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
        }
    }
}
