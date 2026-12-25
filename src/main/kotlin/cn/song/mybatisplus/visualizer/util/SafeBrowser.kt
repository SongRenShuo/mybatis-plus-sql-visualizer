package cn.song.mybatisplus.visualizer.util

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger

/**
 * 系统浏览器打开收口（T-TestGuard-03）：`BrowserUtil.browse` 不走沙盒隔离，直接
 * ShellExecute 拉起宿主机默认浏览器——单元测试沙盒里任何降级分支触达都会在定时回归
 * 任务期间周期性弹出用户浏览器（2026-09-11 HelpAction 真机实证，见
 * docs/memory-archive/pitfalls/pitfall-test-sandbox-browser-leak.md）。
 *
 * 所有「跳系统浏览器」调用统一经本入口；无平台 Application（纯 JUnit 等测试形态）
 * 或单元测试模式一律静默短路——守卫是 fail-safe 默认拦（T-BrowserLeak2）：
 * 若写成「app != null && isUnitTestMode 才拦」，无 Application 的测试进程会放行，
 * BrowserUtil 降级 Desktop.browse 直接 ShellExecute 拉起真机浏览器（SafeBrowserTest 实证）。
 * 守卫测试 BannedApiSourceScanTest 约定：src/main 中含 `BrowserUtil.browse(` 的文件
 * 必须自带 `isUnitTestMode` 短路（SqlLogPanel 帮助降级为历史先例），新调用一律走这里。
 *
 * **SEC-07（T-SecurityRedTeamV2）：scheme 白名单**——此前只判测试环境、不看 URL 形态，
 * `file:` / `smb:` / `ms-msdt:` 一类交给宿主机 ShellExecute 会被系统处理器接管（本机文件
 * 打开、SMB 凭据外带、Windows 诊断工具远程命令执行）。现只放行 `http` / `https`，
 * 其它 scheme 记日志并拒绝（fail-closed，判定见 [isAllowedUrl]）。
 */
object SafeBrowser {

    /** SEC-07 白名单：只放行网页导航。`mailto:` 等非网页 scheme 一律不放行（现无调用点）。 */
    private val ALLOWED_SCHEMES = setOf("http", "https")

    /**
     * URL scheme 前缀（RFC 3986：`ALPHA *( ALPHA / DIGIT / "+" / "-" / "." ) ":"`）。
     *
     * 不用 `java.net.URI` 取 scheme：`URI` 对未编码的空格/非 ASCII 直接抛异常，会把
     * `?q=a b` 这类**合法**调用点判成非法而误拒（错误报告链接带编码后的版本号，形态不受控）。
     * 前缀匹配对畸形 URL 天然 fail-closed：取不到 scheme 即拒绝。
     */
    private val SCHEME_PREFIX = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*):")

    /** 测试环境判定：无平台 Application 或单元测试模式。 */
    @JvmStatic
    fun isTestEnvironment(): Boolean {
        val app = ApplicationManager.getApplication()
        return app == null || app.isUnitTestMode
    }

    /** [url] 的 scheme（小写）；无 scheme 前缀返回 null。 */
    @JvmStatic
    fun schemeOf(url: String): String? =
        SCHEME_PREFIX.find(url.trim())?.groupValues?.get(1)?.lowercase()

    /** SEC-07：scheme 白名单判定（无 scheme / 非 http(s) 一律 false）。 */
    @JvmStatic
    fun isAllowedUrl(url: String): Boolean = schemeOf(url) in ALLOWED_SCHEMES

    /**
     * 测试环境静默跳过，正常模式系统浏览器打开 [url]。
     *
     * SEC-07：白名单判定在测试环境短路**之前**——拒绝行为与运行环境无关，测试可直测；
     * 被拒 URL 记日志（不弹窗、不抛异常，调用点全是用户点的链接，静默拒绝即可）。
     */
    @JvmStatic
    fun browse(url: String) {
        if (!isAllowedUrl(url)) {
            warnRefused(url)
            return
        }
        if (isTestEnvironment()) return
        BrowserUtil.browse(url)
    }

    /** 拒绝日志（平台日志优先，纯逻辑测试环境退化到 stderr——SecureXml 同款兜底）。 */
    private fun warnRefused(url: String) {
        val message = "SafeBrowser 拒绝打开非 http(s) URL（scheme=${schemeOf(url) ?: "none"}）：$url"
        runCatching { Logger.getInstance(SafeBrowser::class.java).warn(message) }
            .onFailure { System.err.println(message) }
    }
}
