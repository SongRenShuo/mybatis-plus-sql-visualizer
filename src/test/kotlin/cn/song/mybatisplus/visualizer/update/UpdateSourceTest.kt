package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 换源入口测试（T-Intranet-01 + SEC-04）：系统属性 `mpvs.update.manifest.url` 的解析口径。
 *
 * 覆盖「属性未设 / 空白 → 默认源」与「属性设值 → 覆盖源」两条纯函数分支；SEC-04 后
 * 非 `https://` 覆盖值默认拒绝（回落默认源 + WARN），仅逃生开关 + 本地回环放行——
 * 既有「http 内网源直接生效」的读数随之改判：内网明文通道须同时理解 scheme 限制。
 * 日志有无不作断言目标（Logger 输出在单测中不可靠，不为测试引入 seam）；
 * 生效值的端到端确认见开发计划 §五 真机走查清单。
 */
class UpdateSourceTest {

    private val original = System.getProperty(UpdateSource.MANIFEST_URL_OVERRIDE)

    private val originalPreview = System.getProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE)

    private val originalAllowHttp = System.getProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP)

    @After
    fun tearDown() {
        if (original == null) {
            System.clearProperty(UpdateSource.MANIFEST_URL_OVERRIDE)
        } else {
            System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, original)
        }
        if (originalPreview == null) {
            System.clearProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE)
        } else {
            System.setProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE, originalPreview)
        }
        if (originalAllowHttp == null) {
            System.clearProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP)
        } else {
            System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, originalAllowHttp)
        }
    }

    @Test
    fun manifestUrlFallsBackToDefaultWhenPropertyAbsentOrBlank() {
        System.clearProperty(UpdateSource.MANIFEST_URL_OVERRIDE)
        assertEquals(UpdateSource.DEFAULT_MANIFEST_URL, UpdateSource.INSTANCE.manifestUrl())

        // 空白（空格/制表）视为未设置——与属性解析口径一致
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "   ")
        assertEquals(UpdateSource.DEFAULT_MANIFEST_URL, UpdateSource.INSTANCE.manifestUrl())
    }

    @Test
    fun manifestUrlPrefersHttpsSystemPropertyWhenSet() {
        // SEC-04：https 覆盖原样放行（企业 https 私服不受影响）
        val internal = "https://nexus.intranet.local/plugins/update.json"
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, internal)
        assertEquals(internal, UpdateSource.INSTANCE.manifestUrl())
    }

    // ---------- SEC-04：非 https 覆盖默认拒绝，逃生开关仅放行本地回环 ----------

    @Test
    fun httpOverrideIsRejectedByDefault() {
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "http://nexus.intranet.local/plugins/update.json")
        System.clearProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP)
        assertEquals("明文 http 覆盖默认拒绝（MITM 面，SEC-04）", UpdateSource.DEFAULT_MANIFEST_URL, UpdateSource.INSTANCE.manifestUrl())
    }

    @Test
    fun nonHttpsSchemesAreRejectedByDefault() {
        // file:// / ftp:// 同属非 https，一律拒（判定按前缀白名单而非黑名单）
        for (evil in listOf("file:///etc/update.json", "ftp://nexus/update.json", "gopher://x/y")) {
            System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, evil)
            assertEquals("覆盖值 $evil 必须被拒", UpdateSource.DEFAULT_MANIFEST_URL, UpdateSource.INSTANCE.manifestUrl())
        }
    }

    @Test
    fun allowHttpEscapeWithoutLoopbackIsStillRejected() {
        // 逃生开关不是万能钥匙：开着也不放行非回环 http
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "http://nexus.intranet.local/plugins/update.json")
        System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, "true")
        assertEquals(UpdateSource.DEFAULT_MANIFEST_URL, UpdateSource.INSTANCE.manifestUrl())
    }

    @Test
    fun allowHttpEscapePermitsLocalLoopbackHttp() {
        for (loopback in listOf(
            "http://localhost:8000/update/update.json",
            "http://127.0.0.1:8000/update/update.json",
            "http://localhost/update.json",
        )) {
            System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, loopback)
            System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, "true")
            assertEquals("本地回环 http 在逃生开关下放行：$loopback", loopback, UpdateSource.INSTANCE.manifestUrl())
        }
    }

    @Test
    fun allowHttpEscapeNonTrueValueDoesNotPermitLoopback() {
        // 开关口径 = 严格 "true"（大小写容错），其他值不构成放行
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "http://127.0.0.1:8000/update.json")
        for (value in listOf("", "false", "TRUE ", "1", "yes")) {
            System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, value)
            assertEquals("开关值「$value」不得放行", UpdateSource.DEFAULT_MANIFEST_URL, UpdateSource.INSTANCE.manifestUrl())
        }
        System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, "True")
        assertEquals("大小写容错的 true 放行（属性布尔口径一致）", "http://127.0.0.1:8000/update.json", UpdateSource.INSTANCE.manifestUrl())
    }

    // ---------- T-DevUpdateChannel：预览清单 URL 分流 ----------

    @Test
    fun previewManifestUrlDefaultsToPreviewPath() {
        System.clearProperty(UpdateSource.MANIFEST_URL_OVERRIDE)
        System.clearProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE)
        val url = UpdateSource.INSTANCE.previewManifestUrl()
        assertEquals(UpdateSource.DEFAULT_PREVIEW_MANIFEST_URL, url)
        assertTrue("预览 URL 必须指向 preview.update.json：$url", url.endsWith(UpdateSource.PREVIEW_MANIFEST_PATH))
        // 与正式清单不同（分流的意义：读到的是另一个文件）
        assertTrue(url != UpdateSource.INSTANCE.manifestUrl())
    }

    @Test
    fun previewManifestUrlDerivesFromOverriddenHttpsManifestUrl() {
        // 本地 server 验证只需多一条路由：换源到 https 地址后预览地址同源改名
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "https://127.0.0.1:8000/update/update.json")
        System.clearProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE)
        assertEquals(
            "https://127.0.0.1:8000/update/preview.update.json",
            UpdateSource.INSTANCE.previewManifestUrl(),
        )
    }

    @Test
    fun previewManifestUrlDerivesFromLoopbackHttpWithEscapeOpen() {
        // SEC-04 本地验证场景：逃生开关 + 回环 http 覆盖，预览地址同源改名照常可用
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "http://127.0.0.1:8000/update/update.json")
        System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, "true")
        System.clearProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE)
        assertEquals(
            "http://127.0.0.1:8000/update/preview.update.json",
            UpdateSource.INSTANCE.previewManifestUrl(),
        )
    }

    @Test
    fun previewManifestUrlPrefersItsOwnHttpsOverride() {
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "https://127.0.0.1:8000/update/update.json")
        System.setProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE, "https://127.0.0.1:8000/custom/preview-v2.json")
        assertEquals("https://127.0.0.1:8000/custom/preview-v2.json", UpdateSource.INSTANCE.previewManifestUrl())

        // 空白视为未设置
        System.setProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE, "   ")
        assertEquals("https://127.0.0.1:8000/update/preview.update.json", UpdateSource.INSTANCE.previewManifestUrl())
    }

    @Test
    fun previewOwnHttpOverrideIsRejectedByDefaultAndByEscapeWithoutLoopback() {
        // 专用预览覆盖走同一 SEC-04 判定：http 默认拒；开关开着但非回环也拒。
        // 正式清单换源值须含 `update/update.json`（同源改名的前提），派生结果才可断言。
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "https://nexus.intranet.local/plugins/update/update.json")
        System.setProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE, "http://nexus.intranet.local/plugins/preview.json")
        System.clearProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP)
        assertEquals(
            "预览专用覆盖的 http 值默认拒 → 回落正式清单同源改名",
            "https://nexus.intranet.local/plugins/update/preview.update.json",
            UpdateSource.INSTANCE.previewManifestUrl(),
        )
        System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, "true")
        assertEquals(
            "逃生开关不放行非回环 http（预览覆盖同口径）",
            "https://nexus.intranet.local/plugins/update/preview.update.json",
            UpdateSource.INSTANCE.previewManifestUrl(),
        )
    }

    @Test
    fun previewOwnLoopbackHttpOverrideAcceptedWithEscapeOpen() {
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "https://nexus.intranet.local/plugins/update.json")
        System.setProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE, "http://localhost:9000/preview.json")
        System.setProperty(UpdateSource.MANIFEST_URL_ALLOW_HTTP, "true")
        assertEquals("http://localhost:9000/preview.json", UpdateSource.INSTANCE.previewManifestUrl())
    }

    @Test
    fun previewManifestUrlFallsBackToDefaultWhenOverrideHasNoManifestPath() {
        // 换源值不含 update/update.json（自定义文件名）→ 同源改名无从谈起，回落默认预览地址，
        // 绝不静默等于正式 URL（否则开发版通道会悄悄读正式清单）
        System.setProperty(UpdateSource.MANIFEST_URL_OVERRIDE, "https://nexus.intranet.local/plugins/plugin-meta.json")
        System.clearProperty(UpdateSource.PREVIEW_MANIFEST_URL_OVERRIDE)
        val url = UpdateSource.INSTANCE.previewManifestUrl()
        assertEquals(UpdateSource.DEFAULT_PREVIEW_MANIFEST_URL, url)
        assertTrue(url != UpdateSource.INSTANCE.manifestUrl())
    }
}
