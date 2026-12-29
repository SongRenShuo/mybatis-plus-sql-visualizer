package cn.song.mybatisplus.visualizer.mcp

import cn.song.mybatisplus.visualizer.acp.SignatureDistroDiscovery
import java.io.File
import kotlin.jvm.kotlin
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.full.callSuspendBy
import kotlin.reflect.full.declaredFunctions
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.jvm.javaMethod
import kotlinx.coroutines.runBlocking
import java.net.JarURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.JarFile
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MCP 工具集动态壳生成器单测（T-McpDynamicToolset）：不依赖平台/EP，用假接口+假基类直测
 * [McpToolsetDynamicRegistrar.shellBytes] 的字节码生成与 [McpToolsetDynamicRegistrar.ShellClassLoader]
 * 装载——真机端到端（平台工具发现/注解扫描/suspend 契约）在 262 沙盒 runIde 批次验证。
 */
class McpToolsetShellFactoryTest {

    @Test
    fun `能力探测_接口缺席或依赖损坏时降级为不可用`() {
        URLClassLoader(emptyArray(), null).use { loader ->
            assertNull(findMcpToolsetClass(loader))
        }
        val brokenLoader = object : ClassLoader(null) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name == "com.intellij.mcpserver.McpToolset") throw NoClassDefFoundError("missing dependency")
                return super.loadClass(name, resolve)
            }
        }
        assertNull(findMcpToolsetClass(brokenLoader))
    }

    @Test
    fun `能力探测_真实本地发行物正反对照且不按版本号判断`() {
        val distros = SignatureDistroDiscovery.ideaDistros
        assumeTrue("没有本地发行物，不能冒充跨平台验证", distros.isNotEmpty())
        val checkerHome = locateArtifact(PlatformSignatureChecker::class.java)
        val productionHome = locateArtifact(
            Class.forName("cn.song.mybatisplus.visualizer.mcp.McpToolsetDynamicRegistrarKt", false, McpToolGate::class.java.classLoader),
        )
        val kotlinHome = locateArtifact(kotlin.Unit::class.java)
        var presentCount = 0
        var absentCount = 0
        for ((_, root) in distros) {
            val jars = root.resolve("plugins").listFiles().orEmpty()
                .filter { it.isDirectory && it.name.contains("mcp", ignoreCase = true) }
                .flatMap { it.walkTopDown().filter { file -> file.isFile && file.extension == "jar" }.toList() }
            val containsInterface = jars.any { jar ->
                JarFile(jar).use { it.getJarEntry("com/intellij/mcpserver/McpToolset.class") != null }
            }
            // 只把生产探测函数和 stdlib 交给目标 JBR，不加载整个插件，也不调用注册入口。
            // 不使用当前测试 JVM：262 的 McpToolset 为 major 69，243 的 JBR 21 无法加载。
            val java = sequenceOf(root.resolve("jbr/bin/java.exe"), root.resolve("jbr/bin/java"))
                .firstOrNull { it.isFile }
            assertTrue("发行物必须提供匹配的 JBR：$root", java != null)
            val process = ProcessBuilder(
                java!!.absolutePath, "-cp", checkerHome.absolutePath, "PlatformSignatureChecker",
                root.resolve("lib").absolutePath, "--mcp-capability-probe",
                productionHome.absolutePath, kotlinHome.absolutePath,
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals("目标 JBR 能力探测失败：$root\n$output", 0, process.waitFor())
            val expected = if (containsInterface) "PRESENT" else "ABSENT"
            assertEquals(
                "生产探测必须对应发行物内容：$root\n$output",
                listOf("MCP_CAPABILITY=$expected"),
                output.lineSequence().filter { it.startsWith("MCP_CAPABILITY=") }.toList(),
            )
            if (containsInterface) presentCount++ else absentCount++
        }
        println("UI011 real distro capability: present=$presentCount absent=$absentCount")
        assumeTrue("本机未同时提供能力正反发行物，双向验证未完成", presentCount > 0 && absentCount > 0)
    }

    /** 沿 GeneratedProjectionCompiler 的资源候选＋字节对账策略，另支持编译输出目录。
     * PathClassLoader 的 CodeSource.location 可为空；IDE jar 连接也未必继承 JDK JarURLConnection。
     * 不猜 build/cache 路径，不凭同名文件接受候选，不将解析失败降级成测试跳过。
     */
    private fun locateArtifact(anchor: Class<*>): File {
        val entry = anchor.name.replace('.', '/') + ".class"
        val resource = requireNotNull(anchor.getResource("/$entry")) { "Missing class resource: $entry" }
        return locateArtifact(entry, resource, runCatching { anchor.protectionDomain?.codeSource?.location }.getOrNull())
    }

    private fun locateArtifact(entry: String, resource: URL, codeSource: URL?): File {
        val candidates = linkedSetOf<File>()
        fun candidate(url: URL?) {
            if (url?.protocol == "file") {
                runCatching { File(url.toURI()).canonicalFile }.getOrNull()?.let(candidates::add)
            }
        }
        candidate(codeSource)
        val connection = resource.openConnection().apply { useCaches = false }
        (connection as? JarURLConnection)?.let { candidate(it.jarFileURL) }
        if (resource.protocol == "jar") {
            // 不反射 IDE 私有连接类：标准 jar URL 文本也能定位真实 archive，包含空格的 URI 保留转义。
            candidate(URL(resource.toExternalForm().substringAfter("jar:").substringBefore("!/")))
        } else if (resource.protocol == "file") {
            var root = File(resource.toURI())
            repeat(entry.split('/').size) { root = root.parentFile ?: error("Invalid class resource: $resource") }
            candidates.add(root.canonicalFile)
        }
        val expected = connection.getInputStream().use { it.readBytes() }
        return candidates.firstOrNull { file ->
            runCatching {
                if (file.isDirectory) {
                    val classFile = file.resolve(entry)
                    classFile.isFile && classFile.readBytes().contentEquals(expected)
                } else if (file.isFile) {
                    JarFile(file).use { jar ->
                        val classEntry = jar.getJarEntry(entry) ?: return@use false
                        jar.getInputStream(classEntry).use { it.readBytes().contentEquals(expected) }
                    }
                } else false
            }.getOrDefault(false)
        } ?: error("Verified artifact unavailable: $entry; resource=$resource; candidates=$candidates")
    }

    @Test
    fun `资源定位_空CodeSource支持目录与非JDK的jar连接且拒绝字节不符`() {
        val root = Files.createTempDirectory("mpsv capability resource ").toFile()
        try {
            val entry = "sample/nested/Probe.class"
            val bytes = byteArrayOf(1, 2, 3, 4)
            val classFile = root.resolve(entry).apply { parentFile.mkdirs(); writeBytes(bytes) }
            assertEquals(root.canonicalFile, locateArtifact(entry, classFile.toURI().toURL(), null))

            val jar = root.resolve("actual artifact.jar")
            JarOutputStream(jar.outputStream()).use { output ->
                output.putNextEntry(JarEntry(entry))
                output.write(bytes)
                output.closeEntry()
            }
            fun customResource(content: ByteArray): URL = URL(
                null, "jar:${jar.toURI().toURL()}!/$entry", object : URLStreamHandler() {
                    override fun openConnection(url: URL): URLConnection = object : URLConnection(url) {
                        override fun connect() = Unit
                        override fun getInputStream() = content.inputStream()
                    }
                },
            )
            val resource = customResource(bytes)
            assertTrue("覆盖 IDE 非 JDK JarURLConnection 形态", resource.openConnection() !is JarURLConnection)
            assertEquals(jar.canonicalFile, locateArtifact(entry, resource, null))
            val mismatch = runCatching { locateArtifact(entry, customResource(byteArrayOf(9)), root.toURI().toURL()) }
            assertTrue("同名目录及 JAR 字节不符时均必须拒绝", mismatch.exceptionOrNull() is IllegalStateException)
        } finally {
            root.deleteRecursively()
        }
    }

    /** 模拟平台 McpToolset 接口（空标记接口即可，壳 implements 的类型解析只要求可达）。 */
    interface FakeToolset

    /**
     * D239：真实工具类（带 `@McpTool` 方法）作为委托源时，壳类必须
     * ①自己声明同名方法 ②复制方法注解 ③复制 class 级 `kotlin.Metadata`。
     *
     * 这是真机「只列前 1~3 个工具」的修复点：旧零成员壳类在 kotlin-reflect 眼里
     * `declared=0 / kotlinMeta=false`，平台扫不到工具方法 → 展开失败 → 遍历中断。
     */
    @Test
    fun `带注解的工具方法生成委托并复制注解与元数据`() {
        val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.Probe" + System.nanoTime()
        val bytes = McpToolsetDynamicRegistrar.shellBytes(
            SqlVisualizerCheckSqlTool::class.java,
            FakeToolset::class.java,
            shellName,
        )
        val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
        val declared = shell.declaredMethods.map { it.name }
        assertTrue("壳类应声明 sqlv_check_sql，实际：$declared", "sqlv_check_sql" in declared)
        val m = shell.declaredMethods.first { it.name == "sqlv_check_sql" }
        val ann = m.getAnnotation(com.intellij.mcpserver.annotations.McpTool::class.java)
        assertNotNull("委托方法应复制 @McpTool", ann)
        assertEquals("sqlv_check_sql", ann!!.name)
        // D239 三轮：必须复制 Metadata——没有它 kotlin-reflect 走 Java 视图，委托方法的
        // Continuation 会当成普通参数，平台 CallableBridge 直接判不可序列化。
        assertNotNull("壳类应复制 kotlin.Metadata（suspend 语义来源）", shell.getAnnotation(Metadata::class.java))
        // 委托目标可达：new 实例 + 调用转发方法（suspend 形态直接传 null Continuation 会 NPE，
        // 故只断言方法存在与注解正确，不做真实调用）
    }

    /**
     * D239 三轮：壳类在 kotlin-reflect 眼里必须保留 **suspend 语义**。
     *
     * 真机 2026-11-19 17:37 实证：无 `kotlin.Metadata` 时 kotlin-reflect 走 Java 视图，
     * 委托方法的 `Continuation` 被当成普通参数（`arg4`），平台 `CallableBridge.ensureSerializable`
     * 直接抛 `Type kotlin.coroutines.Continuation<...> is not serializable` → toolset 加载失败。
     * 本用例把那条真机失败条件钉在单测层。
     */
    @Test
    fun `壳类工具方法在 kotlin-reflect 里保留 suspend 语义`() {
        val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.ProbeKt" + System.nanoTime()
        val bytes = McpToolsetDynamicRegistrar.shellBytes(
            SqlVisualizerCheckSqlTool::class.java,
            FakeToolset::class.java,
            shellName,
        )
        val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
        val fn = shell.kotlin.declaredFunctions.firstOrNull { it.name == "sqlv_check_sql" }
        assertNotNull("kotlin-reflect 应能看到壳类自己声明的工具方法", fn)
        assertTrue(
            "工具方法必须被识别为 suspend（否则 Continuation 进参数表、平台序列化失败）",
            fn!!.isSuspend,
        )
        assertTrue(
            "参数表不得含 Continuation，实际：${fn.parameters.map { it.name }}",
            fn.parameters.none { it.type.classifier == kotlin.coroutines.Continuation::class },
        )
    }

    /**
     * D239 三轮：**全部 11 个**壳类的工具方法都必须被 kotlin-reflect 认成 suspend。
     *
     * 真机 2026-11-19 17:47 实测：只有第一个 toolset 出工具，其余 10 个仍报
     * `Continuation ... of parameter 'argN' is not serializable`——说明部分壳类的
     * `kotlin.Metadata` 没能把委托方法解析成 Kotlin 函数。本用例逐个跑，失败时直接点名是哪个。
     */
    @Test
    fun `全部壳类的工具方法都保留 suspend 语义`() {
        val failures = mutableListOf<String>()
        McpToolsetDynamicRegistrar.TOOL_CLASSES.forEachIndexed { index, toolClass ->
            val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.ProbeAll${index}_" + System.nanoTime()
            val bytes = McpToolsetDynamicRegistrar.shellBytes(toolClass, FakeToolset::class.java, shellName)
            val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
            val meta = shell.getAnnotation(Metadata::class.java)
            val fn = runCatching { shell.kotlin.declaredFunctions }.getOrElse { e ->
                failures.add("${toolClass.simpleName}: kotlin-reflect 抛 ${e.javaClass.simpleName}: ${e.message}")
                return@forEachIndexed
            }.firstOrNull { it.annotations.any { a -> a.annotationClass.simpleName == "McpTool" } }
            if (meta == null) {
                failures.add("${toolClass.simpleName}: 壳类没有 Metadata")
            } else if (fn == null) {
                failures.add(
                    "${toolClass.simpleName}: kotlin-reflect 里找不到带 @McpTool 的函数，" +
                        "declared=${runCatching { shell.kotlin.declaredFunctions.map { it.name } }.getOrNull()}",
                )
            } else if (!fn.isSuspend) {
                failures.add(
                    "${toolClass.simpleName}: ${fn.name} 未被识别为 suspend，" +
                        "参数=${fn.parameters.map { it.name }}",
                )
            }
        }
        assertTrue("以下壳类的 suspend 语义丢失：\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * D239 四轮：壳类必须覆盖业务类的**全部**方法签名。
     *
     * 复制的 metadata 描述了业务类全部成员，kotlin-reflect 展开函数表时逐个按签名找 Java 方法，
     * 缺一个就抛 `KotlinReflectionInternalError: Could not compute caller for function`，
     * 整个 toolset 归零（真机 2026-11-19 18:01 实证）。本用例按签名对账。
     */
    @Test
    fun `壳类覆盖业务类全部方法签名`() {
        val problems = mutableListOf<String>()
        McpToolsetDynamicRegistrar.TOOL_CLASSES.forEachIndexed { index, toolClass ->
            val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.ProbeSig${index}_" + System.nanoTime()
            val bytes = McpToolsetDynamicRegistrar.shellBytes(toolClass, FakeToolset::class.java, shellName)
            val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
            val shellSigs = shell.declaredMethods.mapTo(HashSet()) { signatureOf(it) }
            toolClass.declaredMethods
                .filterNot { it.isSynthetic }
                .filterNot { signatureOf(it) in shellSigs }
                .forEach { problems.add("${toolClass.simpleName}: 缺 ${signatureOf(it)}") }
        }
        assertTrue("壳类缺少业务类方法签名：\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    // ---- L88：复制 metadata 后必须补齐全成员占位 ------------------------------------------

    /**
     * L88（行为测试）：**复制 `kotlin.Metadata` 之后，壳类必须把业务类的全部成员按签名补齐占位**。
     *
     * 为什么这一格要单独立：metadata 描述的是**业务类**的函数表，kotlin-reflect 展开时逐个按签名回
     * 壳类找 Java 方法，缺一个就抛 `KotlinReflectionInternalError: Could not compute caller for
     * function: private final suspend fun …`（真机 2026-11-19 18:01 逐壳类实证：只有「metadata 里
     * 仅一个工具函数」的两个类活着，其余 toolset 归零）。既有用例只钉了「工具方法在不在、suspend
     * 语义对不对」，而业务类里**不带 `@McpTool` 的私有/internal/带默认参数/属性访问器**恰恰是占位
     * 分支（`McpToolsetDynamicRegistrar.shellBytes` 的 stub 生成）唯一的服务对象——它们缺一个，
     * 整个 toolset 照样归零。探针 [L88ProbeTool] 就是把这批成员一次摆齐。
     *
     * 三层读数缺一不可（缺一层就是空绿）：
     *  ① 复制的 metadata **数组元素**读得出来——`mv`/`bv` 是原始 `IntArray`、`d1`/`d2` 是
     *     `Array<String>`；`encodeAnnotationValue` 少了 `is IntArray -> value.toList()` 这类规范化
     *     就会掉进 `else` 被 `toString()` 成 `"[I@1a2b3c"`，真机表现为
     *     `AnnotationTypeMismatchException: kotlin.Metadata.mv() (Found data of type java.lang.String[[I@…)`；
     *  ② Java 侧：壳类 `declaredMethods` 与业务类非 synthetic 成员**一一对应**（不多不少）；
     *  ③ kotlin-reflect 侧：逐个成员真的能算出 caller——这才是真机炸点，②只是它的必要条件。
     */
    @Test
    fun `L88 复制 metadata 后壳类必须补齐全成员占位`() {
        val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.L88Placeholder" + System.nanoTime()
        val bytes = McpToolsetDynamicRegistrar.shellBytes(
            L88ProbeTool::class.java,
            FakeToolset::class.java,
            shellName,
        )
        val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)

        val problems = memberPlaceholderProblems(shell, L88ProbeTool::class.java)
        assertTrue(
            "壳类成员占位必须与业务类成员一一对应（缺一个真机 toolset 即归零），问题：\n" +
                problems.joinToString("\n"),
            problems.isEmpty(),
        )
        // 前提校验：探针确实把「工具方法」与「非工具成员」两类都摆齐了，否则本条对占位分支无判别力
        val businessSigs = L88ProbeTool::class.java.declaredMethods
            .filterNot { it.isSynthetic }
            .map(::signatureOf)
        assertTrue("前提校验：探针应有 @McpTool 工具方法", businessSigs.any { it.startsWith("l88_probe_tool(") })
        assertTrue(
            "前提校验：探针应有至少 4 个非工具成员（占位分支的服务对象），实际：$businessSigs",
            businessSigs.count { !it.startsWith("l88_probe_tool(") } >= 4,
        )
    }

    /**
     * L88 反向读数（S2）：**摘掉占位生成**（只留 `@McpTool` 委托）后，同一个对账函数必须报红。
     *
     * 手工构造的壳与生产 `McpToolsetDynamicRegistrar.shellBytes` 逐字同源（同样 `extends
     * McpToolsetSupport`、同样复制 `kotlin.Metadata`、同样的委托注解），**唯一差异是省掉 stub 成员**——
     * 这样红的原因只可能是「缺占位」，不会与「没复制 metadata」「注解编错」混在一起（避免假红）。
     */
    @Test
    fun `L88 反向读数_摘掉占位生成后同一对账必红`() {
        val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.L88NoStub" + System.nanoTime()
        val toolMethod = L88ProbeTool::class.java.declaredMethods.single { m ->
            m.annotations.any { it.annotationClass.java.name == "com.intellij.mcpserver.annotations.McpTool" }
        }
        val bytes = TinyClassFileWriter.shellBytes(
            shellName = shellName,
            superName = McpToolsetSupport::class.java.name,
            ifaceName = FakeToolset::class.java.name,
            superCtorArg = toolMethod.name,
            delegates = listOf(
                TinyClassFileWriter.DelegateMethod(
                    name = toolMethod.name,
                    descriptor = jvmDescriptorOf(toolMethod),
                    targetClassFqn = L88ProbeTool::class.java.name,
                    annotations = listOf(
                        TinyClassFileWriter.AnnotationValue(
                            "Lcom/intellij/mcpserver/annotations/McpTool;",
                            listOf("name" to "l88_probe_tool", "title" to "l88 probe"),
                        ),
                    ),
                ),
            ),
            classAnnotations = listOfNotNull(metadataAnnotationValue(L88ProbeTool::class.java)),
        )
        val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)

        val problems = memberPlaceholderProblems(shell, L88ProbeTool::class.java)
        // 反向读数落日志（与既有 UI011 打印口径一致）：这行就是「摘掉占位 ⇒ 红」的取证
        println("L88 反向读数：摘掉占位生成后 problems=${problems.size} 条")
        problems.forEach { println("L88 反向读数：  $it") }
        assertTrue("摘掉占位生成后对账必须报出问题（否则本条无判别力），实际 problems=$problems", problems.isNotEmpty())
        assertTrue(
            "红的原因必须是「缺成员占位」，不能是 metadata/注解编码问题（否则是假红）：$problems",
            problems.any { it.startsWith("缺占位：") },
        )
        assertTrue(
            "且 kotlin-reflect 侧必须真的算不出 caller（真机炸点的单测投影）：$problems",
            problems.any { it.contains("算不出") || it.contains("展开壳类") },
        )
    }

    /** 对账：返回问题清单（空＝通过）。正向用例要求空，反向用例要求非空。 */
    private fun memberPlaceholderProblems(shell: Class<*>, business: Class<*>): List<String> {
        val problems = mutableListOf<String>()

        // ① 复制的 metadata 必须真的读得出来（原始数组未规范化 ⇒ 读取那一刻就抛 AnnotationTypeMismatchException）
        val meta: Metadata? = shell.getAnnotation(Metadata::class.java)
        if (meta == null) {
            problems += "壳类没有 kotlin.Metadata（kotlin-reflect 会退回 Java 视图）"
        } else {
            try {
                // Kotlin 侧属性名是 metadataVersion / data1，JVM 侧元素名才是 mv / d1（`@get:JvmName`）
                val mvOk = meta.metadataVersion.isNotEmpty()
                val d1Ok = meta.data1.isNotEmpty()
                if (!mvOk || !d1Ok) {
                    problems += "Metadata 数组元素为空：mv=${meta.metadataVersion.toList()} d1=${meta.data1.toList()}"
                }
            } catch (e: Throwable) {
                problems += "Metadata 数组元素读不出（原始数组未规范化）：${e.javaClass.simpleName}: ${e.message}"
            }
        }

        // ② Java 侧一一对应
        val businessSigs = business.declaredMethods.filterNot { it.isSynthetic }.mapTo(HashSet(), ::signatureOf)
        val shellSigs = shell.declaredMethods.filterNot { it.isSynthetic }.mapTo(HashSet(), ::signatureOf)
        (businessSigs - shellSigs).sorted().forEach { problems += "缺占位：$it" }
        (shellSigs - businessSigs).sorted().forEach { problems += "多出成员（业务类没有）：$it" }

        // ③ kotlin-reflect 侧：逐个成员算 caller
        val shellFunctions = runCatching { shell.kotlin.declaredFunctions.toList() }.getOrElse { e ->
            problems += "kotlin-reflect 展开壳类函数表失败：${e.javaClass.simpleName}: ${e.message}"
            emptyList()
        }
        val businessFunctionNames = business.kotlin.declaredFunctions.map { it.name }.toSet()
        val shellFunctionNames = shellFunctions.map { it.name }.toSet()
        if (shellFunctionNames != businessFunctionNames) {
            problems += "函数集合不一致：壳=$shellFunctionNames，业务=$businessFunctionNames"
        }
        shellFunctions.forEach { fn ->
            // `parameters`/`returnType` 只读 metadata 里的 descriptor，**不碰 Java 方法**；真机炸点是
            // caller 计算（`Could not compute caller for function`），必须用 `javaMethod` 逼出来。
            runCatching { fn.parameters.size; fn.returnType; fn.javaMethod }.onFailure { e ->
                problems += "kotlin-reflect 算不出函数 ${fn.name} 的 caller：${e.javaClass.simpleName}: ${e.message}"
            }
        }
        val shellProperties = runCatching { shell.kotlin.declaredMemberProperties.toList() }.getOrElse { e ->
            problems += "kotlin-reflect 展开壳类属性表失败：${e.javaClass.simpleName}: ${e.message}"
            emptyList()
        }
        val businessPropertyNames = business.kotlin.declaredMemberProperties.map { it.name }.toSet()
        if (shellProperties.map { it.name }.toSet() != businessPropertyNames) {
            problems += "属性集合不一致：壳=${shellProperties.map { it.name }}，业务=$businessPropertyNames"
        }
        shellProperties.forEach { prop ->
            runCatching { prop.getter.returnType; prop.getter.javaMethod }.onFailure { e ->
                problems += "kotlin-reflect 算不出属性 ${prop.name} 的 caller：${e.javaClass.simpleName}: ${e.message}"
            }
        }
        return problems
    }

    /** 按生产 `toAnnotationValue` 的口径把 `kotlin.Metadata` 反射成注解描述（原始数组先 `toList()`）。 */
    private fun metadataAnnotationValue(cls: Class<*>): TinyClassFileWriter.AnnotationValue? {
        val meta = cls.getAnnotation(Metadata::class.java) ?: return null
        return TinyClassFileWriter.AnnotationValue(
            typeDescriptor = "Lkotlin/Metadata;",
            elements = listOf(
                "k" to meta.kind,
                "mv" to meta.metadataVersion.toList(),
                "bv" to meta.bytecodeVersion.toList(),
                "d1" to meta.data1.toList(),
                "d2" to meta.data2.toList(),
                "xs" to meta.extraString,
                "pn" to meta.packageName,
                "xi" to meta.extraInt,
            ),
        )
    }

    private fun jvmDescriptorOf(m: java.lang.reflect.Method): String =
        "(" + m.parameterTypes.joinToString("") { jvmDescriptorOf(it) } + ")" + jvmDescriptorOf(m.returnType)

    private fun jvmDescriptorOf(t: Class<*>): String = when {
        t == Void.TYPE -> "V"
        t == java.lang.Boolean.TYPE -> "Z"
        t == java.lang.Byte.TYPE -> "B"
        t == java.lang.Character.TYPE -> "C"
        t == java.lang.Short.TYPE -> "S"
        t == Integer.TYPE -> "I"
        t == java.lang.Long.TYPE -> "J"
        t == java.lang.Float.TYPE -> "F"
        t == java.lang.Double.TYPE -> "D"
        t.isArray -> "[" + jvmDescriptorOf(t.componentType)
        else -> "L" + t.name.replace('.', '/') + ";"
    }

    private fun signatureOf(m: java.lang.reflect.Method): String =
        m.name + "(" + m.parameterTypes.joinToString(",") { it.name } + ")"

    /** 模拟工具基类：三钩子与业务方法全在此层（壳继承、不生成）。 */    open class FakeTool {
        fun isEnabled(): Boolean = true
        fun isExperimental(): Boolean = false
        fun alwaysIncluded(): Boolean = false
        fun business(): String = "ok"
    }

    @Test
    fun `壳类生成_装载_实例化与继承语义`() {
        val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.FakeTool" + System.nanoTime()
        val bytes = McpToolsetDynamicRegistrar.shellBytes(
            FakeTool::class.java,
            FakeToolset::class.java,
            shellName,
        )

        // 类版本 V17（major 61，offset 6-7；魔数 0xCAFEBABE 之后 2 字节 minor + 2 字节 major）
        val major = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
        assertEquals("壳类字节码版本应为 major 61（Java 17）", 61, major)

        val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
        // D239：壳类父类改为 McpToolsetSupport（三钩子来源）；工具类只作委托目标，不再被继承
        assertEquals("壳 extends McpToolsetSupport（D239 形态）", McpToolsetSupport::class.java, shell.superclass)
        assertTrue(
            "壳 implements 指定接口",
            shell.interfaces.any { it.name == FakeToolset::class.java.name },
        )
        assertTrue("simpleName 应以业务类名开头（唯一后缀为防重 define），实际 ${shell.simpleName}", shell.simpleName.startsWith("FakeTool"))

        val instance = shell.getDeclaredConstructor(String::class.java).newInstance("fake_tool")
        val tool = instance as McpToolsetSupport
        assertTrue("三钩子继承可调（McpToolsetSupport 提供）", tool.isEnabled())
        assertTrue(!tool.isExperimental())
        assertTrue(!tool.alwaysIncluded())
        // FakeTool 无 @McpTool 方法 → 不生成委托；但业务方法要留占位（D239 四轮：复制的
        // metadata 描述全部成员，缺一个 kotlin-reflect 就抛 Could not compute caller）。
        // FakeTool 只声明了 business()（isEnabled 等三个钩子与基类同签名，被跳过）。
        val declared = shell.declaredMethods.map { it.name }
        assertTrue("无 @McpTool 时不应生成工具委托，实际：$declared", "sqlv_check_sql" !in declared)
        assertTrue("业务方法应有占位，实际：$declared", "business" in declared)
    }

    /** F29 反向验证探针：同 FQN 二次 define 必 LinkageError（ShellClassLoader 单例、define 不可逆）——
     *  台账（definedShells/epRegistered）防的就是这个：无台账的部分失败重试必撞此形态。 */
    @Test
    fun testF29_同FQN二次define必LinkageError() {
        val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.FakeToolF29" + System.nanoTime()
        val bytes = McpToolsetDynamicRegistrar.shellBytes(
            FakeTool::class.java,
            FakeToolset::class.java,
            shellName,
        )
        McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
        try {
            McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
            fail("同 FQN 二次 define 应抛 LinkageError——该形态即 F29 台账要防的重试炸点")
        } catch (expected: LinkageError) {
            // 预期
        }
    }

    /** F29 台账语义：registerToolset 经 define 缓存复用——同 FQN 两次调用不炸、Class 实例同一（无重 define）。 */
    @Test
    fun testF29_台账复用_二次调用不重define() {
        val fqn = "cn.song.mybatisplus.visualizer.mcp.gen.FakeToolLedger" + System.nanoTime()
        val iface = FakeToolset::class.java
        // 平台 EP 不存在时注册步会失败（runCatching 于 registerOnce 兜底）——本测试直接驱动 registerToolset
        // 的 define/台账面：两次调用第二次必须走缓存（assertSame 钉死无重 define，LinkageError 即红）。
        val first = runCatching { McpToolsetDynamicRegistrar.registerToolsetForTest(FakeTool::class.java, iface, fqn) }
        val cls1 = McpToolsetDynamicRegistrar.definedShells[fqn]
        assertTrue("首次调用应完成 define 入台账", cls1 != null)
        runCatching { McpToolsetDynamicRegistrar.registerToolsetForTest(FakeTool::class.java, iface, fqn) }
        val cls2 = McpToolsetDynamicRegistrar.definedShells[fqn]
        assertSame("二次调用必须复用缓存实例（重 define = LinkageError = F29 形态）", cls1, cls2)
    }

    // ---- T-McpGlobalBreakHardening（20261119）：263 新增三钩子必须由基类补齐 --------------

    /**
     * 263（IU-263.7307.200）给 `McpToolset` 加了 `isUserConfigurable` / `displayName` /
     * `displayDescription`（三个都有接口默认体，动态壳继承即可满足）。动态壳 implements 平台接口、
     * 钩子全部继承 [McpToolsetSupport]——基类不补齐时，263 真机 tools/list 里 11 个 sqlv 工具只剩
     * 注册清单第一个（20261119 实测：92 个工具仅 sqlv_render_sql 在列）。本用例钉住「钩子在基类、
     * 语义正确」，防下次接口增长再静默丢工具。
     */
    @Test
    fun `263新增三钩子在基类补齐且displayName按类名分组`() {
        val base = McpToolsetSupport::class.java
        listOf("isUserConfigurable", "displayName", "displayDescription").forEach { hook ->
            assertTrue("263 新钩子必须在 McpToolsetSupport 补齐（缺失 = 263 上工具静默消失）: $hook",
                base.methods.any { it.name == hook })
        }
        val sample = object : McpToolsetSupport("sqlv_render_sql") {}
        assertTrue("isUserConfigurable 必须 true（false 的 toolset 不进外部会话清单）", sample.isUserConfigurable())
        assertEquals(
            "displayName 按运行时类 simpleName 分组（T-McpToolNaming 与 262 category shortName 同源）",
            sample.javaClass.simpleName,
            sample.displayName(),
        )
        // T-McpToolDisplayDesc（20261121 计划）：灰字描述改读 bundle 简述键（双语跟插件语言），
        // 不再是「空串/透传 fallback」旧形态——旧断言随行为更新；缺键回落语义由
        // McpToolsetDisplayDescriptionTest 的缺键用例钉住。
        assertEquals(
            "无参版 = bundle 中文简述（测试环境兜底中文）",
            "源码位置渲染可执行 SQL",
            sample.displayDescription(),
        )
        assertEquals(
            "带参版 = bundle 简述优先，不透传平台 fallback（fallback＝工具名）",
            "源码位置渲染可执行 SQL",
            sample.displayDescription("sqlv_render_sql"),
        )
    }

    // ---- BB-0010（2026-12-29）：省略可选参数调用壳类工具方法 ---------------------------------

    /**
     * BB-0010（Bug 悬赏 BB-0010，2026-12-29 09:50）：**省略可选参数**调用带 Kotlin 默认参数的工具方法，
     * IDEA 2026.3 MCP Server 报
     * `This callable does not support a default call: fun …SqlVisualizerRenderSqlTool.sqlv_render_sql(...)`
     * （平台日志 `ReflectionCallableMcpTool.call(ReflectionCallableMcpTool.kt:19)`）。
     *
     * 根因（已按 kotlin-reflect 源码核实，非猜测）：平台 `CallableBridge` 走
     * `KCallables.callSuspendBy` → `ReflectKCallable.callDefaultMethod` → `callerWithDefaults`，
     * 后者在 `KDeclarationContainerImpl.findDefaultMethod` 里**按壳类自己的 Class 对象**
     * 找 `sqlv_xxx$default` 静态合成桥（`lookupMethod` 把 `parameterTypes[0]` 换成被查找的类，
     * 先查本类、再沿 superclass/接口上溯）。D239 把壳类父类从业务类改成 `McpToolsetSupport`
     * 之后，业务类的 `$default` 不再在壳类继承链上，而 `shellBytes` 的占位循环
     * `filterNot { it.isSynthetic }` 又把 `$default` 过滤掉 → 壳类上一个 `$default` 都没有
     * → `callerWithDefaults == null` → `KotlinReflectionInternalError`。
     *
     * 本用例按报告者口径钉住真机炸点：定义壳类 → `kotlin.reflect` 取到带 `@McpTool` 的函数 →
     * **只传必填参数**（`callSuspendBy`，可选参数一律省略）→ 断言不抛
     * `does not support a default call`。九个带默认参数的工具逐个跑，失败时点名到工具。
     */
    @Test
    fun `BB0010 省略可选参数调用壳类工具方法不抛默认值不支持`() {
        val failures = mutableListOf<String>()
        val covered = mutableListOf<String>()
        McpToolsetDynamicRegistrar.TOOL_CLASSES.forEachIndexed { index, toolClass ->
            val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.Bb0010Probe${index}_" + System.nanoTime()
            val bytes = McpToolsetDynamicRegistrar.shellBytes(toolClass, FakeToolset::class.java, shellName)
            val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
            val fn = shell.kotlin.declaredFunctions.firstOrNull { f ->
                f.annotations.any { it.annotationClass.simpleName == "McpTool" }
            }
            // 无 @McpTool 方法或无默认参数的工具（sqlv_check_sql / sqlv_perf_advice / sqlv_index_stats）
            // 不走默认值分支，BB-0010 不适用——跳过而非算过。
            if (fn == null || fn.parameters.none { it.isOptional }) return@forEachIndexed
            covered += fn.name
            val instance = shell.getDeclaredConstructor(String::class.java).newInstance(fn.name)
            val args = LinkedHashMap<KParameter, Any?>()
            var unsupported = false
            fn.parameters.forEach { p ->
                when {
                    p.kind == KParameter.Kind.INSTANCE -> args[p] = instance
                    p.kind == KParameter.Kind.VALUE && !p.isOptional -> {
                        val value = probeValueFor(p)
                        if (value == null) unsupported = true else args[p] = value
                    }
                }
            }
            if (unsupported) {
                failures += "${fn.name}: 用例无法为必填参数造值（新增参数类型需同步 probeValueFor）"
                return@forEachIndexed
            }
            // 真机是「省略可选参数」才炸；这里同样只放必填参数，可选参数一个都不传。
            val error = callWithRequiredArgsOnly(fn, args)
            if (error != null) {
                val chain = errorChain(error)
                if (chain.contains("does not support a default call")) {
                    failures += "${fn.name}: $chain"
                }
            }
        }
        assertEquals(
            "九个带默认参数的工具都要被覆盖（BB-0010 报告清单），实际覆盖：$covered",
            setOf(
                "sqlv_render_sql", "sqlv_render_logs", "sqlv_schema_context", "sqlv_explain",
                "sqlv_rollback_plan", "sqlv_reverse_sql", "sqlv_crud_sql", "sqlv_mapper_check",
                "sqlv_history_search",
            ),
            covered.toSet(),
        )
        assertTrue(
            "省略可选参数调用壳类工具方法不得抛「不支持默认值调用」（BB-0010）：\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    /**
     * BB-0010 反向读数（S2）：**摘掉 `$default` 桥接生成**后，同一个 `callSuspendBy` 必须报红。
     *
     * 手工按 BB-0010 修复前的壳形态造壳（委托方法齐、metadata 齐，唯一差异是**没有** `$default`
     * 静态桥），断言抛的正是报告里的 `KotlinReflectionInternalError: This callable does not support
     * a default call`——这样正向用例的绿只可能来自「`$default` 桥真的补上了」，不会与「metadata
     * 没复制」「注解编错」混成假绿。
     */
    @Test
    fun `BB0010 反向读数_摘掉默认值桥后callSuspendBy必红`() {
        val toolClass = SqlVisualizerRenderSqlTool::class.java
        val shellName = "cn.song.mybatisplus.visualizer.mcp.gen.Bb0010NoDefault" + System.nanoTime()
        val toolMethod = toolClass.declaredMethods.single { m ->
            m.annotations.any { it.annotationClass.java.name == "com.intellij.mcpserver.annotations.McpTool" }
        }
        val bytes = TinyClassFileWriter.shellBytes(
            shellName = shellName,
            superName = McpToolsetSupport::class.java.name,
            ifaceName = FakeToolset::class.java.name,
            superCtorArg = toolMethod.name,
            delegates = listOf(
                TinyClassFileWriter.DelegateMethod(
                    name = toolMethod.name,
                    descriptor = jvmDescriptorOf(toolMethod),
                    targetClassFqn = toolClass.name,
                    annotations = listOf(
                        TinyClassFileWriter.AnnotationValue(
                            "Lcom/intellij/mcpserver/annotations/McpTool;",
                            listOf("name" to "sqlv_render_sql", "title" to "bb0010 probe"),
                        ),
                    ),
                ),
            ),
            classAnnotations = listOfNotNull(metadataAnnotationValue(toolClass)),
        )
        val shell = McpToolsetDynamicRegistrar.ShellClassLoader.define(shellName, bytes)
        assertTrue(
            "反向造壳前提：壳类上不得有任何 \$default 方法",
            shell.declaredMethods.none { it.name.endsWith("\$default") },
        )
        // 正向对照：同一个业务类走生产 shellBytes 时必须**有**这个静态合成桥（形状与 kotlinc 一致）
        val prodName = "cn.song.mybatisplus.visualizer.mcp.gen.Bb0010Prod" + System.nanoTime()
        val prod = McpToolsetDynamicRegistrar.ShellClassLoader.define(
            prodName,
            McpToolsetDynamicRegistrar.shellBytes(toolClass, FakeToolset::class.java, prodName),
        )
        val bridge = prod.declaredMethods.single { it.name == "sqlv_render_sql\$default" }
        assertTrue("生产壳类的 \$default 桥必须是 static + synthetic（与 kotlinc 同形）", bridge.isSynthetic)
        assertTrue("生产壳类的 \$default 桥必须是 static", java.lang.reflect.Modifier.isStatic(bridge.modifiers))
        assertEquals(
            "生产壳类 \$default 桥的首参必须是壳类自己（kotlin-reflect 按 parameterTypes[0]=被查找类 匹配）",
            prod,
            bridge.parameterTypes.first(),
        )
        val fn = shell.kotlin.declaredFunctions.first { it.name == "sqlv_render_sql" }
        val instance = shell.getDeclaredConstructor(String::class.java).newInstance("sqlv_render_sql")
        val args = mapOf(
            fn.parameters.first { it.kind == KParameter.Kind.INSTANCE } to instance,
        )
        val error = callWithRequiredArgsOnly(fn, args)
        println("BB0010 反向读数：摘掉 \$default 桥后 callSuspendBy 抛 ${error?.javaClass?.name}: ${error?.message}")
        assertNotNull("摘掉 \$default 桥后 callSuspendBy 必须失败（否则本条无判别力）", error)
        assertTrue(
            "红的原因必须是报告里那条「不支持默认值调用」，实际：${error!!.javaClass.name}: ${error.message}",
            error.message.orEmpty().contains("does not support a default call"),
        )
    }

    /**
     * BB-0010：**只传必填参数**调 `callSuspendBy`，返回抛出的异常（成功返回 null）。
     *
     * 必须是独立的 suspend 函数，`try/catch` 落在非挂起侧的 `runBlocking` 外面：K2（2.1+）对
     * 「try-catch/runCatching 包裹挂起调用」会生成 `kotlin.coroutines.jvm.internal.SpillingKt`
     * 引用（仓库 `McpToolsetSupport.audit` KDoc 已记过同一坑），而测试运行时（243 平台）捆绑的
     * stdlib 2.0.21 没有这个类 → 读数会被 `NoClassDefFoundError: SpillingKt` 顶掉，
     * 掩盖真正的 kotlin-reflect 结论（2026-12-29 实测过这一次假读数）。
     */
    private fun callWithRequiredArgsOnly(
        fn: KFunction<*>,
        args: Map<KParameter, Any?>,
    ): Throwable? = try {
        runBlocking { callSuspendByOnly(fn, args) }
        null
    } catch (t: Throwable) {
        t
    }

    /** 真正挂起的那一句：独立 suspend 函数 + 尾调用，不夹 try/catch（见 [callWithRequiredArgsOnly]）。 */
    private suspend fun callSuspendByOnly(fn: KFunction<*>, args: Map<KParameter, Any?>): Any? =
        fn.callSuspendBy(args)

    /** 异常链拼成一行（真机栈是 KotlinReflectionInternalError 套在平台 InvocationTargetException 里）。 */
    private fun errorChain(e: Throwable): String =
        generateSequence(e) { it.cause }.joinToString(" | ") { "${it.javaClass.name}: ${it.message}" }

    /** BB-0010：为必填参数造一个最小合法实参；未知类型返回 null（调用方转成用例失败，不静默跳过）。 */
    private fun probeValueFor(p: KParameter): Any? = when (p.type.classifier) {
        String::class -> "probe"
        Int::class -> 0
        Long::class -> 0L
        Boolean::class -> false
        Double::class -> 0.0
        McpStringArg::class -> McpStringArg.string("probe")
        McpIntArg::class -> McpIntArg.number(1)
        else -> null
    }
}

/**
 * L88 探针业务类：成员形态刻意混装——一个 `@McpTool` 工具方法（走**委托**分支），其余**不带**注解的
 * 成员（走**占位**分支）：`internal`、`private`、`private suspend`、带默认参数、属性访问器。
 *
 * 为什么必须是**顶层**类而不是嵌套类：嵌套类的 `kotlin.Metadata` 带 `xi`（inner class info），
 * kotlin-reflect 会按「内部类」解析并要求外部实例——那是另一条与占位无关的失败面，会把本用例的
 * 读数搅浑（红得不明不白，或绿得没有判别力）。
 */
internal class L88ProbeTool {

    @com.intellij.mcpserver.annotations.McpTool(name = "l88_probe_tool", title = "l88 probe")
    suspend fun l88_probe_tool(sql: String): String = helperInternal(sql)

    internal fun helperInternal(sql: String): String = helperPrivate(sql)

    private fun helperPrivate(sql: String): String = "checked:$sql"

    private suspend fun helperSuspend(): String = "suspended"

    fun helperWithDefault(prefix: String = "p"): String = prefix

    private val helperProperty: String
        get() = "prop"
}
