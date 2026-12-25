package cn.song.mybatisplus.visualizer.reverse

import cn.song.mybatisplus.visualizer.util.LegacyKeyCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import java.net.JarURLConnection
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.jar.JarFile

/** 编译生产生成的 Java，并在真实 MP 上检查最终投影；不以文本匹配替代 API/覆盖语义验证。 */
internal object GeneratedProjectionCompiler {
    fun assertProjection(code: String, projection: String, vararg segments: String) {
        compile(code) { exit, diagnostics, output, classpath ->
            assertEquals("Generated Java must compile:\n$code\n$diagnostics", 0, exit)
            URLClassLoader((listOf(output) + classpath).map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { loader ->
                val actual = loader.loadClass("GeneratedProjection").getMethod("inspect").invoke(null) as Array<*>
                assertEquals(code, projection, actual[0])
                segments.forEach { assertTrue("$code\n${actual[1]}", actual[1].toString().contains(it)) }
            }
        }
    }

    /** 真实 MP 读数：未生成 select 投影时 `getSqlSelect()` 必须为 null（全列语义）。 */
    fun assertNoProjection(code: String) {
        compile(code) { exit, diagnostics, output, classpath ->
            assertEquals("Generated Java must compile:\n$code\n$diagnostics", 0, exit)
            URLClassLoader((listOf(output) + classpath).map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { loader ->
                val actual = loader.loadClass("GeneratedProjection").getMethod("inspect").invoke(null) as Array<*>
                assertEquals("$code 应保持 MP 全列语义（getSqlSelect 为 null）", null, actual[0])
            }
        }
    }

    fun assertDoesNotCompile(code: String) {
        compile(code) { exit, diagnostics, _, _ ->
            assertTrue("Expected an API compilation error:\n$code\n$diagnostics", exit != 0)
            assertTrue(diagnostics, diagnostics.contains("error:"))
        }
    }

    /**
     * MPJ 产物必须编译（T-MpjWrapperApi 门禁，立项册 20261214-0125 §六）。
     *
     * 门禁缺口正是缺陷存活到今天的根因：全仓对 MPJ 产物**只有文本断言**，而
     * `MPJQueryWrapper` 的列参数是 String（`AbstractWrapper<T, String, …>`），
     * 生成器吐 SFunction 时文本断言照样通过、javac 却 `incompatible types`。
     *
     * 与其它断言同一套 javac 夹具，只多两件事：classpath 追加 MPJ 家族 jar（锚点类定位），
     * 源码补 MPJ 导入 + 联表副实体桩（`Address`）。**只断言编译**（exit=0），不运行产物——
     * MPJ wrapper 运行需先注册 TableInfo，非本门禁目标（列形态由本文件配套的文本断言锁）。
     */
    fun assertMpjCompiles(code: String) {
        compile(code, mpj = true) { exit, diagnostics, _, _ ->
            assertEquals("MPJ generated Java must compile:\n$code\n$diagnostics", 0, exit)
        }
    }

    /** 门禁自检：MPJ 产物里出现 SFunction 列**必须**编译失败（否则本门禁是空转）。
     *  锁定立项册 §6.4 C4-3 的实测形态——`MPJQueryWrapper` 只吃字符串列，这是门禁存在的理由。 */
    fun assertMpjDoesNotCompile(code: String) {
        compile(code, mpj = true) { exit, diagnostics, _, _ ->
            assertTrue("Expected an MPJ API compilation error:\n$code\n$diagnostics", exit != 0)
            assertTrue(diagnostics, diagnostics.contains("error:"))
        }
    }

    /** 生成代码在真实 MP 上渲染出的条件段原文（`Wrapper.getSqlSegment()`）——供语义签名比对用。 */
    fun sqlSegmentOf(code: String): String {
        var segment: String? = null
        compile(code) { exit, diagnostics, output, classpath ->
            assertEquals("Generated Java must compile:\n$code\n$diagnostics", 0, exit)
            URLClassLoader((listOf(output) + classpath).map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { loader ->
                val actual = loader.loadClass("GeneratedProjection").getMethod("inspect").invoke(null) as Array<*>
                segment = actual[1].toString()
            }
        }
        return requireNonNull(segment, code)
    }

    private fun requireNonNull(value: String?, code: String): String =
        value ?: error("Wrapper.getSqlSegment() returned null for:\n$code")

    /**
     * 条件段的连接词签名：按出现顺序抽出 `AND` / `OR` / `NOT`，忽略列名与字面量。
     *
     * 用途：把「SQL 反解 → 生成 Java → 真实 MP 渲染」与原 SQL 做结构比对——
     * OR 被吞成 AND、NOT 丢失这类缺陷会改变签名，而列名/参数顺序的无关差异不会。
     * `BETWEEN … AND …` 会贡献一个 AND，两侧同源故不影响比对（原 SQL 侧同样计入）。
     */
    fun connectorSignature(sqlSegment: String): List<String> =
        Regex("(?<![A-Z_])(AND|OR|NOT)(?![A-Z_])").findAll(sqlSegment.uppercase())
            .map { it.groupValues[1] }
            .toList()

    /** 与 O147 同源策略：PathClassLoader 的 CodeSource 可为 null，资源 URL 才是可靠后备。
     * 不猜缓存版本；候选 JAR 必须含有与当前类资源逐字节一致的真实 class。 */
    private fun locateArtifact(anchor: Class<*>): File {
        val entry = anchor.name.replace('.', '/') + ".class"
        val resource = requireNotNull(anchor.getResource("/$entry")) { "Missing class resource: $entry" }
        val candidates = linkedSetOf<File>()
        fun candidate(url: URL?) {
            if (url?.protocol == "file") {
                runCatching { File(url.toURI()).canonicalFile }.getOrNull()?.let(candidates::add)
            }
        }
        candidate(runCatching { anchor.protectionDomain?.codeSource?.location }.getOrNull())
        val connection = resource.openConnection().apply { useCaches = false }
        (connection as? JarURLConnection)?.let { candidate(it.jarFileURL) }
        if (resource.protocol == "jar") {
            val archiveUrl = resource.toExternalForm().substringAfter("jar:").substringBefore("!/")
            candidate(URL(archiveUrl))
        }
        val expected = connection.getInputStream().use { it.readBytes() }
        return candidates.firstOrNull { file ->
            file.isFile && runCatching {
                JarFile(file).use { jar ->
                    val classEntry = jar.getJarEntry(entry) ?: return@use false
                    jar.getInputStream(classEntry).use { it.readBytes().contentEquals(expected) }
                }
            }.getOrDefault(false)
        } ?: error("Verified artifact unavailable: $entry; loader=${anchor.classLoader}; resource=$resource; candidates=$candidates")
    }

    /** JBR 不保证有 javac；与 O147 一样检查实际安装，不依赖 IDE loader 的 ToolProvider。 */
    private fun locateJavac(): File {
        val suffix = if (File.separatorChar == '\\') ".exe" else ""
        fun compiler(home: File): File? {
            val release = File(home, "release")
            val version = if (release.isFile) Regex("JAVA_VERSION=\"(\\d+)").find(release.readText())
                ?.groupValues?.get(1)?.toIntOrNull() else null
            return File(home, "bin/javac$suffix").takeIf {
                it.isFile && File(home, "bin/java$suffix").isFile && version != null && version >= 17
            }?.canonicalFile
        }
        LegacyKeyCompat.systemProperty("sqlv.reverse.jdkHome", "mpsv.reverse.jdkHome")?.let { explicit ->
            require(explicit.isNotBlank()) { "Empty sqlv.reverse.jdkHome" }
            return compiler(File(explicit)) ?: error("JDK17+ java/javac unavailable at explicit home: $explicit")
        }
        val configured = listOfNotNull(System.getProperty("java.home"), System.getenv("JAVA_HOME"))
            .filter { it.isNotBlank() }.map(::File)
        val installed = File(System.getProperty("user.home"), ".jdks").listFiles()
            ?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
        return (configured + installed).firstNotNullOfOrNull(::compiler)
            ?: error("Verified JDK17+ java/javac unavailable; set sqlv.reverse.jdkHome; checked=${configured + installed}")
    }

    /** MPJ 家族 jar 锚点类（T-MpjWrapperApi）：每个 jar 取一个类，[locateArtifact] 按类资源反查 jar。
     *  core 依赖 annotation / adapter-base / wrapper-ext（compile 范围）——三件都进 classpath，
     *  javac 解析 MPJQueryWrapper 的超类型链时才不会缺件。 */
    private val MPJ_ANCHORS = listOf(
        "com.github.yulichang.query.MPJQueryWrapper",
        "com.github.yulichang.wrapper.MPJLambdaWrapper",
        "com.github.yulichang.annotation.EntityMapping",
        "com.github.yulichang.adapter.base.IAdapter",
        "com.github.yulichang.wrapper.ext.Ext",
    )

    private fun compile(code: String, mpj: Boolean = false, check: (Int, String, File, List<File>) -> Unit) {
        // 可固定到本机 3.5.7；默认使用项目测试依赖中的真实 MP（不是替身 API）。
        val anchors = listOf(
            "com.baomidou.mybatisplus.core.conditions.Wrapper",
            "com.baomidou.mybatisplus.annotation.TableName",
            "org.apache.ibatis.session.Configuration",
        ) + if (mpj) MPJ_ANCHORS else emptyList()
        val classpath = LegacyKeyCompat.systemProperty(
            "sqlv.reverse.mpClasspath", "mpsv.reverse.mpClasspath",
        )?.let { explicit ->
            explicit.split(File.pathSeparator).map { path ->
                require(path.isNotBlank()) { "Empty entry in sqlv.reverse.mpClasspath" }
                File(path).canonicalFile.also { require(it.isFile) { "Missing explicit artifact: $it" } }
            }.also { files ->
                anchors.forEach { name ->
                    val entry = name.replace('.', '/') + ".class"
                    check(files.any { file -> JarFile(file).use { it.getJarEntry(entry) != null } }) {
                        "Explicit MP classpath does not contain $entry: $files"
                    }
                }
            }
        } ?: anchors.map { locateArtifact(Class.forName(it)) }
        val javac = locateJavac()
        val root = Files.createTempDirectory("sqlv-projection-").toFile()
        try {
            val source = File(root, "GeneratedProjection.java")
            // MPJ 产物需要 MPJ 导入与联表副实体桩（Address）；非 MPJ 产物保持原夹具逐字不变
            val mpjImports = if (mpj) """
                import com.github.yulichang.query.MPJQueryWrapper;
                import com.github.yulichang.wrapper.MPJLambdaWrapper;
            """.trimIndent() else ""
            val mpjStubs = if (mpj) """
                    /** MPJ 联表副实体桩：leftJoin(Address.class, Address::getUserId, User::getId)。 */
                    public static class Address {
                        public Long getId() { return 1L; }
                        public Long getUserId() { return 1L; }
                        public String getStreet() { return "x"; }
                    }
            """.trimIndent() else ""
            source.writeText("""
                import com.baomidou.mybatisplus.core.conditions.Wrapper;
                import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
                import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
                import com.baomidou.mybatisplus.core.toolkit.Wrappers;
                $mpjImports
                public class GeneratedProjection {
                    public static class User {
                        public Long getId() { return 1L; }
                        public Integer getStatus() { return 1; }
                        public String getName() { return "x"; }
                    }
                    public static class UiProbe extends User {}
                    /** 往返语料统一用 member 表——实体名由表名推断为 Member，故夹具需同名类。 */
                    public static class Member extends User {}
                $mpjStubs
                    public static String[] inspect() {
                        Wrapper<?> wrapper =
                        $code
                        return new String[] {wrapper.getSqlSelect(), wrapper.getSqlSegment()};
                    }
                }
            """.trimIndent())
            val log = File(root, "javac.log")
            val process = ProcessBuilder(javac.absolutePath, "-J-Duser.language=en", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                "-classpath", classpath.joinToString(File.pathSeparator) { it.absolutePath },
                "-d", root.absolutePath, source.absolutePath).redirectErrorStream(true).redirectOutput(log).start()
            check(process.waitFor(30, TimeUnit.SECONDS)) { "javac timed out; output: $log" }
            check(process.exitValue(), log.readText(), root, classpath)
        } finally {
            root.deleteRecursively()
        }
    }
}
