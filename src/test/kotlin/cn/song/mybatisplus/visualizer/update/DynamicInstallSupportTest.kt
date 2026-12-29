package cn.song.mybatisplus.visualizer.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 动态安装门面单测（T-DynUpdate F1）：zip 前置校验全分支——插件 xml 定位（直属/IPGP lib 布局）、
 * id 匹配、version 提取、坏包拒绝。纯 java.util.zip，不触平台反射与 EDT 编排
 * （install 编排层沿用任务惯例由 runIde 沙盒端到端验证）。
 */
class DynamicInstallSupportTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val pluginXml = """
        <idea-plugin>
            <id>cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer</id>
            <name>SQL Visualizer</name>
            <version>2026.9.11-beta.1</version>
        </idea-plugin>
    """.trimIndent()

    /** IPGP buildPlugin 布局：zip 顶层目录 + lib/插件 jar（plugin.xml 在 jar 内）。 */
    private fun buildIpgpLayoutZip(target: Path, xml: String = pluginXml) {
        ZipOutputStream(target.toFile().outputStream().buffered()).use { zip ->
            val jarBytes = java.io.ByteArrayOutputStream().also { jarOut ->
                ZipOutputStream(jarOut).use { jar ->
                    jar.putNextEntry(ZipEntry("META-INF/plugin.xml"))
                    jar.write(xml.toByteArray())
                    jar.closeEntry()
                }
            }.toByteArray()
            zip.putNextEntry(ZipEntry("mybatis-plus-sql-visualizer/lib/mybatis-plus-sql-visualizer-2026.9.11-beta.1.jar"))
            zip.write(jarBytes)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("mybatis-plus-sql-visualizer/lib/jsqlparser-4.9.jar"))
            zip.write(ByteArray(0))
            zip.closeEntry()
        }
    }

    @Test
    fun validateArtifactAcceptsIpgpLayout() {
        val zip = tmp.root.toPath().resolve("ok.zip")
        buildIpgpLayoutZip(zip)
        val result = DynamicInstallSupport.validateArtifact(zip)
        assertTrue("IPGP 布局应校验通过：$result", result is DynamicInstallSupport.ArtifactCheck.Ok)
        assertEquals("2026.9.11-beta.1", (result as DynamicInstallSupport.ArtifactCheck.Ok).version)
    }

    @Test
    fun validateArtifactAcceptsDirectDescriptorLayout() {
        // 直属布局：META-INF/plugin.xml 在 zip 顶层（解包态目录压缩形态）
        val zip = tmp.root.toPath().resolve("direct.zip")
        ZipOutputStream(zip.toFile().outputStream().buffered()).use { zipOut ->
            zipOut.putNextEntry(ZipEntry("META-INF/plugin.xml"))
            zipOut.write(pluginXml.toByteArray())
            zipOut.closeEntry()
        }
        val result = DynamicInstallSupport.validateArtifact(zip)
        assertTrue("直属 plugin.xml 应校验通过：$result", result is DynamicInstallSupport.ArtifactCheck.Ok)
    }

    @Test
    fun validateArtifactRejectsWrongPluginId() {
        val zip = tmp.root.toPath().resolve("wrong-id.zip")
        val foreignXml = pluginXml
            .replace("cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer", "com.example.other")
        buildIpgpLayoutZip(zip, foreignXml)
        val result = DynamicInstallSupport.validateArtifact(zip)
        assertTrue("错包应被拒：$result", result is DynamicInstallSupport.ArtifactCheck.Invalid)
        assertTrue((result as DynamicInstallSupport.ArtifactCheck.Invalid).reason.contains("id mismatch"))
    }

    @Test
    fun validateArtifactRejectsMissingVersion() {
        val zip = tmp.root.toPath().resolve("no-version.zip")
        buildIpgpLayoutZip(zip, pluginXml.replace("<version>2026.9.11-beta.1</version>", ""))
        val result = DynamicInstallSupport.validateArtifact(zip)
        assertTrue(result is DynamicInstallSupport.ArtifactCheck.Invalid)
        assertTrue((result as DynamicInstallSupport.ArtifactCheck.Invalid).reason.contains("version"))
    }

    @Test
    fun validateArtifactRejectsMissingDescriptor() {
        val zip = tmp.root.toPath().resolve("no-xml.zip")
        ZipOutputStream(zip.toFile().outputStream().buffered()).use { zipOut ->
            zipOut.putNextEntry(ZipEntry("mybatis-plus-sql-visualizer/lib/random.jar"))
            zipOut.write(ByteArray(0))
            zipOut.closeEntry()
        }
        val result = DynamicInstallSupport.validateArtifact(zip)
        assertTrue(result is DynamicInstallSupport.ArtifactCheck.Invalid)
        assertTrue((result as DynamicInstallSupport.ArtifactCheck.Invalid).reason.contains("not found"))
    }

    @Test
    fun validateArtifactRejectsUnreadableFile() {
        val zip = tmp.root.toPath().resolve("corrupt.zip")
        java.nio.file.Files.write(zip, "not a zip at all".toByteArray())
        val result = DynamicInstallSupport.validateArtifact(zip)
        assertTrue("坏包应拒绝且不抛出：$result", result is DynamicInstallSupport.ArtifactCheck.Invalid)
        assertTrue((result as DynamicInstallSupport.ArtifactCheck.Invalid).reason.contains("not readable"))
    }

    @Test
    fun validateArtifactReadsVersionAcrossLines() {
        // DOTALL 提取：version 标签跨行形态
        val zip = tmp.root.toPath().resolve("multiline.zip")
        val multilineXml = pluginXml.replace(
            "<version>2026.9.11-beta.1</version>",
            "<version>\n        2026.9.11-beta.2\n    </version>",
        )
        buildIpgpLayoutZip(zip, multilineXml)
        val result = DynamicInstallSupport.validateArtifact(zip)
        assertEquals("2026.9.11-beta.2", (result as DynamicInstallSupport.ArtifactCheck.Ok).version)
    }

    // ---------------- 平台签名漂移弹性匹配（262 实测修复） ----------------

    /** 模拟 243 形态：单参取基类。 */
    @Suppress("unused")
    private class FakePluginsBase {
        fun unloadPlugin(p: BaseDescriptor): Boolean = true
        fun unloadPlugin(p: BaseDescriptor, o: Options): Boolean = true
    }

    /** 模拟 262 形态：单参取子类（IdeaPluginDescriptorImpl → PluginMainDescriptor 漂移）。 */
    @Suppress("unused")
    private class FakePluginsSub {
        fun unloadPlugin(p: SubDescriptor): Boolean = true
        fun unloadPlugin(p: SubDescriptor, o: Options): Boolean = true
    }

    /** 模拟未来形态：仅剩双参。 */
    @Suppress("unused")
    private class FakePluginsTwoOnly {
        fun unloadPlugin(p: SubDescriptor, o: Options): Boolean = true
    }

    private open class BaseDescriptor
    private class SubDescriptor : BaseDescriptor()
    private class Options

    @Test
    fun resolveMethodAcceptsBaseFirstParam() {
        val m = DynamicInstallSupport.resolveMethodByFirstParam(
            FakePluginsBase::class.java, "unloadPlugin", BaseDescriptor::class.java,
        )
        assertEquals(1, m?.parameterTypes?.size)
    }

    @Test
    fun resolveMethodAcceptsSubFirstParam() {
        // 262 漂移：首参为描述类的子类——可赋值任一方向即命中
        val m = DynamicInstallSupport.resolveMethodByFirstParam(
            FakePluginsSub::class.java, "unloadPlugin", BaseDescriptor::class.java,
        )
        assertEquals(1, m?.parameterTypes?.size)
    }

    @Test
    fun resolveMethodPrefersFewestParams() {
        val m = DynamicInstallSupport.resolveMethodByFirstParam(
            FakePluginsTwoOnly::class.java, "unloadPlugin", BaseDescriptor::class.java,
        )
        assertEquals(2, m?.parameterTypes?.size)
    }

    @Test
    fun resolveMethodReturnsNullWhenAbsent() {
        val m = DynamicInstallSupport.resolveMethodByFirstParam(
            FakePluginsTwoOnly::class.java, "unloadPlugin", String::class.java,
        )
        assertEquals(null, m)
    }

    // ---------------- 卸载预检能力族（T-DynUpdate263） ----------------

    /** 263 形态：旧入口已移除，validate(String?) 与 check(boolean) 并存。 */
    @Suppress("unused")
    private class Gate263 {
        fun validateCanUnloadWithoutRestart(p: BaseDescriptor): String? = null
        fun checkCanUnloadWithoutRestart(p: BaseDescriptor): Boolean = true
    }

    /** 262 形态：新旧并存，旧入口优先（与改动前同路径）。 */
    @Suppress("unused")
    private class Gate262 {
        fun validateCanUnloadWithoutRestart(p: BaseDescriptor): String? = null
        fun checkCanUnloadWithoutRestart(p: BaseDescriptor): Boolean = true
        fun allowLoadUnloadWithoutRestart(p: BaseDescriptor): Boolean = true
    }

    /** 243 形态：只有旧入口。 */
    @Suppress("unused")
    private class Gate243Legacy {
        fun allowLoadUnloadWithoutRestart(p: BaseDescriptor): Boolean = true
    }

    /** 243 的 check 同名但返回 String（原因串）——必须归入 validate 语义，不能当布尔。 */
    @Suppress("unused")
    private class Gate243CheckString {
        fun checkCanUnloadWithoutRestart(p: BaseDescriptor): String? = null
    }

    /** 三族全缺（平台裁掉动态装卸能力）。 */
    @Suppress("unused")
    private class GateNone

    /** Validate 族返回原因串 → 不可卸载且带平台原话。 */
    @Suppress("unused")
    private class GateRejecting {
        fun validateCanUnloadWithoutRestart(p: BaseDescriptor): String = "not a dynamic plugin"
    }

    /** Legacy 族返回 false → 不可卸载，平台不给原因。 */
    @Suppress("unused")
    private class GateLegacyRejecting {
        fun allowLoadUnloadWithoutRestart(p: BaseDescriptor): Boolean = false
    }

    @Test
    fun unloadGateOn263UsesValidateFamily() {
        val gate = DynamicInstallSupport.resolveUnloadGate(Gate263::class.java, BaseDescriptor::class.java)
        assertEquals(DynamicInstallSupport.UnloadGateFamily.VALIDATE, gate?.family)
        assertEquals("validateCanUnloadWithoutRestart", gate?.method?.name)
    }

    @Test
    fun unloadGatePrefersLegacyWhenPresent() {
        // 262 新旧并存：必须仍走旧入口，与本次改动前逐字同路径（262 旧入口走整组重配置预演，
        // 与单插件的 validate 不是同一套判定）——保证老版本行为零变化
        val gate = DynamicInstallSupport.resolveUnloadGate(Gate262::class.java, BaseDescriptor::class.java)
        assertEquals(DynamicInstallSupport.UnloadGateFamily.LEGACY, gate?.family)
        assertEquals("allowLoadUnloadWithoutRestart", gate?.method?.name)
    }

    @Test
    fun unloadGateFallsBackToLegacyOn243() {
        val gate = DynamicInstallSupport.resolveUnloadGate(Gate243Legacy::class.java, BaseDescriptor::class.java)
        assertEquals(DynamicInstallSupport.UnloadGateFamily.LEGACY, gate?.family)
    }

    @Test
    fun unloadGateTreats243CheckStringAsValidate() {
        // 只按名字绑会把 243 的原因串当布尔（ClassCastException → 永远判不可卸载 → 永远回退重启）
        val gate = DynamicInstallSupport.resolveUnloadGate(Gate243CheckString::class.java, BaseDescriptor::class.java)
        assertEquals(DynamicInstallSupport.UnloadGateFamily.VALIDATE, gate?.family)
        assertEquals("checkCanUnloadWithoutRestart", gate?.method?.name)
    }

    @Test
    fun unloadGateAbsentWhenNoFamilyResolvable() {
        assertNull(DynamicInstallSupport.resolveUnloadGate(GateNone::class.java, BaseDescriptor::class.java))
    }

    @Test
    fun unloadGateValidateCarriesPlatformReason() {
        val gate = DynamicInstallSupport.resolveUnloadGate(GateRejecting::class.java, BaseDescriptor::class.java)!!
        val decision = gate.evaluate(GateRejecting(), BaseDescriptor())
        assertFalse("平台拒绝必须判不可卸载", decision.allowed)
        assertEquals("not a dynamic plugin", decision.reason)
    }

    @Test
    fun unloadGateValidateNullMeansAllowed() {
        val gate = DynamicInstallSupport.resolveUnloadGate(Gate263::class.java, BaseDescriptor::class.java)!!
        val decision = gate.evaluate(Gate263(), BaseDescriptor())
        assertTrue(decision.allowed)
        assertNull(decision.reason)
    }

    @Test
    fun unloadGateLegacyFalseIsRejectedWithoutReason() {
        val gate = DynamicInstallSupport.resolveUnloadGate(
            GateLegacyRejecting::class.java, BaseDescriptor::class.java,
        )!!
        val decision = gate.evaluate(GateLegacyRejecting(), BaseDescriptor())
        assertFalse(decision.allowed)
        assertNull(decision.reason)
    }

    // ---------------- T-ChannelBridge T6：跨通道单调守卫 ----------------

    /**
     * 拦下：待装版本**低于**当前版本——跨通道回退（平台已升正式版，自研更新器又拿到更低的 beta）
     * 与整体降级两种乒乓形态。
     */
    @Test
    fun monotonicGateRejectsLowerVersion() {
        assertNotNull(
            "beta.N 低于同日正式版（平台比较器口径：beta 是预发布段）",
            DynamicInstallSupport.monotonicGate("2026.12.9-beta.2", "2026.12.9"),
        )
        assertNotNull("更旧的正式版", DynamicInstallSupport.monotonicGate("2026.12.3", "2026.12.9"))
        assertTrue(
            "拦下要给用户可读的原因（不能只回一句 failed）",
            DynamicInstallSupport.monotonicGate("2026.12.3", "2026.12.9")!!.message.contains("2026.12.3"),
        )
    }

    /** 放行：正常升级（含 beta 内部递进、beta 转正）。 */
    @Test
    fun monotonicGateAllowsNewer() {
        assertNull(DynamicInstallSupport.monotonicGate("2026.12.10", "2026.12.9"))
        assertNull("同日转正：正式版高于 beta.N", DynamicInstallSupport.monotonicGate("2026.12.9", "2026.12.9-beta.2"))
        assertNull("beta 递进：数值段按数字比", DynamicInstallSupport.monotonicGate("2026.12.9-beta.3", "2026.12.9-beta.2"))
    }

    /**
     * 放行：**同版本重装**（判据是 `< 0` 而非 `<= 0`）。
     *
     * 三个现场都是仓库里真实存在的修复路径：多副本隔离后「隔离并重试」装同一版本、
     * 热替换把当前版本重装一遍修掉半死态、用户拿同一个包再装一次。拦下来等于把修复路径一起关死。
     */
    @Test
    fun monotonicGateAllowsSameVersionReinstall() {
        assertNull("同版本重装必须放行（隔离并重试/热替换重装/重复安装）", DynamicInstallSupport.monotonicGate("2026.12.9", "2026.12.9"))
        assertNull(
            "同版本 beta 重装同样放行",
            DynamicInstallSupport.monotonicGate("2026.12.9-beta.2", "2026.12.9-beta.2"),
        )
    }

    /** 判不出就放行：开发态（runIde/未打包）当前版本读不到，拦下来等于让更新永久失效。 */
    @Test
    fun monotonicGateAllowsWhenVersionUnreadable() {
        assertNull(DynamicInstallSupport.monotonicGate(null, "2026.12.9"))
        assertNull(DynamicInstallSupport.monotonicGate("2026.12.9", null))
        assertNull(DynamicInstallSupport.monotonicGate("", "2026.12.9"))
        assertNull(DynamicInstallSupport.monotonicGate("   ", "2026.12.9"))
    }

    /** zip 入口：版本从包里读（启动脚本路径用），读不出包就放行——坏包由各自的校验去拒。 */
    @Test
    fun monotonicGateZipOverloadReadsVersionFromPackage() {
        val newer = tmp.root.toPath().resolve("newer.zip")
        buildIpgpLayoutZip(newer, pluginXml.replace("2026.9.11-beta.1", "9999.1.1"))
        assertNull(
            "包内版本 9999.1.1 高于任何真实版本 → 放行",
            DynamicInstallSupport.monotonicGate(newer),
        )

        val corrupt = tmp.root.toPath().resolve("corrupt.zip")
        java.nio.file.Files.write(corrupt, "not a zip at all".toByteArray())
        assertNull(
            "读不出包版本时放行（守卫只管版本单调，坏包由各自的校验负责）",
            DynamicInstallSupport.monotonicGate(corrupt),
        )
        assertNull(
            "不存在的包同样放行",
            DynamicInstallSupport.monotonicGate(tmp.root.toPath().resolve("ghost.zip")),
        )
    }

    /**
     * 接线守卫：两条安装路径都必须过这道门（热替换与重启脚本）。
     *
     * 静态断言而非行为断言的原因：两条路径的成功分支都要真实平台服务/可解压发行包，单测打不到
     * （同 `InstallSourceSyncWiringTest` 的口径）；而「守卫被摘掉」正是最需要防的回归。
     */
    @Test
    fun 两条安装路径都必须过单调守卫() {
        assertGuardWired(
            relativePath = "src/main/java/cn/song/mybatisplus/visualizer/update/DynamicInstallSupport.java",
            anchor = "String version = ((ArtifactCheck.Ok) artifact).version();",
            label = "动态热替换路径",
        )
        assertGuardWired(
            relativePath = "src/main/java/cn/song/mybatisplus/visualizer/update/PlatformPluginInstaller.java",
            anchor = "PluginUpdateRunner.InstallResult installRestartScript(Path zip)",
            label = "重启脚本路径",
        )
    }

    /** 断言 [anchor] 之后（到函数体收尾的下一个 `persistZip`/`copiesGate` 之前）出现 `monotonicGate(`。 */
    private fun assertGuardWired(relativePath: String, anchor: String, label: String) {
        val source = stripComments(repoRoot().resolve(relativePath).readText())
        val start = source.indexOf(anchor)
        assertTrue("$label：源码里找不到锚点「$anchor」", start >= 0)
        val window = source.substring(start, minOf(source.length, start + 1200))
        assertTrue(
            "$label：安装前置门必须调用 DynamicInstallSupport.monotonicGate(...)（T6 防乒乓守卫被摘掉？）",
            window.contains("monotonicGate("),
        )
    }

    /** 剥注释（块注释替等量空白、行注释整段切掉）：注释里出现调用不算接线。 */
    private fun stripComments(source: String): String =
        Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
            .replace(source) { m -> m.value.map { c -> if (c == '\n' || c == '\r') c else ' ' }.joinToString("") }
            .lineSequence()
            .joinToString("\n") { it.substringBefore("//") }

    /** 从 user.dir 逐级上溯定位仓库根（本仓守卫惯例，见 BundleParityGuardTest）。 */
    private fun repoRoot(): java.io.File {
        var dir = java.io.File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (java.io.File(dir, "src/main/java").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/java 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    // ------------------------------------------------------------------
    // 装载前预检（T-HotUpdatePreflight，2026-12-15 真机事故后加）
    // ------------------------------------------------------------------

    /**
     * 平台 `DynamicPlugins` 的假实现：只提供预检两个入口 + 一个「参数类型对不上」的干扰方法。
     * 真平台方法签名是 `(PluginMainDescriptor)`，这里用 `Any?` 模拟「可赋值」形态。
     */
    private class FakeDynamicPlugins(
        private val reason: String? = null,
        private val allowed: Boolean = true,
    ) {
        fun validateCanLoadWithoutRestart(descriptor: Any?): String? = reason
        fun checkCanLoadWithoutRestart(descriptor: Any?): Boolean = allowed
        fun unrelated(descriptor: String): String = "never called"
    }

    private fun fakeApi(
        fake: FakeDynamicPlugins = FakeDynamicPlugins(),
        methodName: String? = "validateCanLoadWithoutRestart",
    ): DynamicInstallSupport.PlatformApi {
        val probe = FakeDynamicPlugins::class.java.methods
            .first { it.name == (methodName ?: "validateCanLoadWithoutRestart") && it.parameterTypes.size == 1 }
        return DynamicInstallSupport.PlatformApi(
            dynamicPlugins = fake,
            unloadGate = DynamicInstallSupport.UnloadGate(DynamicInstallSupport.UnloadGateFamily.VALIDATE, probe),
            unloadPluginMethod = probe,
            unloadPluginOptions = null,
            installAndLoadMethod = probe,
            loadFromArtifactMethod = probe,
            findPluginMethod = probe,
            validateCanLoadMethod = if (methodName == null) null else probe,
            validateCanLoadReturnsReason = methodName?.startsWith("validate") ?: false,
        )
    }

    @Test
    fun `装载前预检_平台给出原因时必须拦下`() {
        val api = fakeApi(FakeDynamicPlugins(reason = "non-dynamic EP applicationInitializedListener"))
        assertEquals(
            "validate 族的平台原话要原样回传（日志/通知都要能看见真因）",
            "non-dynamic EP applicationInitializedListener",
            api.validateCanLoad(Any()),
        )
    }

    @Test
    fun `装载前预检_boolean族拒绝也必须拦下`() {
        assertNotNull(
            "checkCanLoadWithoutRestart=false 时不得返回 null（null 语义是「平台未表态」）",
            fakeApi(FakeDynamicPlugins(allowed = false), "checkCanLoadWithoutRestart").validateCanLoad(Any()),
        )
        assertNull(
            "允许装载时返回 null，调用方继续走热替换",
            fakeApi(FakeDynamicPlugins(allowed = true), "checkCanLoadWithoutRestart").validateCanLoad(Any()),
        )
    }

    @Test
    fun `装载前预检_平台无该API时按未表态放行`() {
        assertNull(
            "243 没有 validateCanLoadWithoutRestart —— 预检跳过、维持原行为，不能因为预检自己缺失就把能装的包拦下",
            fakeApi(methodName = null).validateCanLoad(Any()),
        )
    }

    @Test
    fun `装载前预检_描述符类型对不上时跳过而非崩溃`() {
        // 干扰方法的首参是 String；描述符是任意对象 ⇒ 预检必须自查类型后跳过
        assertNull(fakeApi(methodName = "unrelated").validateCanLoad(Any()))
    }

    @Test
    fun `装载前预检必须排在卸载之前`() {
        val source = stripComments(
            repoRoot().resolve("src/main/kotlin/cn/song/mybatisplus/visualizer/update/DynamicInstallSupport.kt").readText(),
        )
        val preflight = source.indexOf("api.validateCanLoad(")
        val unload = source.indexOf("unloadAndInstallOnEdt(")
        assertTrue("源码里找不到装载前预检调用 api.validateCanLoad(...)", preflight >= 0)
        assertTrue("源码里找不到卸载/装载调用 unloadAndInstallOnEdt(...)", unload >= 0)
        assertTrue(
            "装载前预检必须先于卸载执行——否则新版被平台拒绝时旧版已经卸掉，插件在运行中的 IDE 里直接消失" +
                "（2026-12-15 真机事故形态）",
            preflight < unload,
        )
    }
}
