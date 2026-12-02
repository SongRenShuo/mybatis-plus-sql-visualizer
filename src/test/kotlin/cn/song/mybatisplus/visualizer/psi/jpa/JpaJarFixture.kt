package cn.song.mybatisplus.visualizer.psi.jpa

import java.io.File
import java.util.jar.JarFile

/**
 * JAR 轨夹具（`cn.song:jpa-jar-model-lib:1.0.0`）的**单一定位口径**。
 *
 * ## 为什么要有这个对象（T-JarFixtureCi）
 *
 * 四个 JAR 轨用例（[JpaInheritanceMatrixJarTest] / [JpaJarEmbeddedPreviewChainTest] /
 * [EmbeddedValueObjectInJarTest] / [JpaJarClassFileAnnotationTest]）原先各写一份候选清单，全是
 * **仓外**位置：`-Dmpv.w3.fixtureJar`、同级 demo 仓 `target/`、本机 `~/.m2`。CI 上三处都不存在
 * ——`dev-support/test-demo/setup-test-env.ps1` 只 clone demo 并校验 `jpa-jar-model-lib/pom.xml`
 * 在场，**不跑 `mvn install`**，既没有 `target/` 下的 jar 也没有 `~/.m2` 条目 ⇒ `locate()` 返回 null
 * ⇒ 每个用例 `println SKIP` 后 return ⇒ **显式绿跳**，CI 上这些格子长期是「没验」而不是「验过」。
 *
 * 现在把制品（9.8 KB）提交进 `src/test/resources/fixtures/`，定位顺位改为：
 *
 * 1. `-Dmpv.w3.fixtureJar=<path>`（临时实验口，优先级最高，便于换制品做对照）；
 * 2. **测试资源 classpath** `fixtures/jpa-jar-model-lib-1.0.0.jar`（本地与 CI 同一条路）；
 * 3. 仓内 `src/test/resources/fixtures/…`（按多级向上回退找，classpath 拿不到时的兜底）；
 * 4. 同级 demo 仓 `jpa-jar-model-lib/target/…`（多级向上回退：工作树在 `.worktrees/<name>/` 下）；
 * 5. 本机 `~/.m2`。
 *
 * 2 在 4/5 之前，是为了让「CI 验的字节」与「仓内钉的字节」恒等——否则本机有 demo `target/` 时会
 * 静默验一个和 CI 不同的制品。
 *
 * 制品来源、重建命令与类清单见 `src/test/resources/fixtures/README.md`；
 * 类清单的漂移守卫是 [JpaJarFixturePinTest]。
 *
 * ## 挂库根为什么要先拷到临时目录
 *
 * `HeavyPlatformTestCase` 的 `VfsRootAccess` 只放行「测试临时目录 + 默认条目」白名单，仓外路径
 * 直接 `refreshAndFindFileByIoFile` 会抛 `VfsRootAccessNotAllowedError`。故各用例拿到 [locate] 的
 * 结果后都先 `copyTo(java.io.tmpdir)` 再挂——拷进 classpath 资源并不改变这一步。
 */
internal object JpaJarFixture {

    /** 制品文件名（与 Maven 坐标 `cn.song:jpa-jar-model-lib:1.0.0` 对应）。 */
    const val FILE_NAME: String = "jpa-jar-model-lib-1.0.0.jar"

    /** 测试资源里的 classpath 路径（`src/test/resources/` 下）。 */
    const val RESOURCE_PATH: String = "fixtures/$FILE_NAME"

    /** 同级 demo 仓相对路径（`target/` 产物）。 */
    const val DEMO_RELATIVE_PATH: String = "mybatis-plus-sql-visualizer-demo/jpa-jar-model-lib/target/$FILE_NAME"

    /** 本机 m2 相对 `user.home` 的路径。 */
    const val M2_RELATIVE_PATH: String = ".m2/repository/cn/song/jpa-jar-model-lib/1.0.0/$FILE_NAME"

    /** 临时实验口：显式指定制品路径（优先级最高）。 */
    const val OVERRIDE_PROPERTY: String = "mpv.w3.fixtureJar"

    /**
     * 四个 JAR 轨用例**实际依赖**的类（jar 内 `.class` 条目名）。
     *
     * 这不是「jar 里有什么」的镜像，而是「测试断言用到了什么」的清单：少了任何一个，用例会在
     * 解析类时 NPE/断言失败，或者更糟——读到一个结构已经变了但类名还在的旧制品。demo 侧重构
     * 后忘记重打夹具，[JpaJarFixturePinTest] 会在这里红。
     */
    val REQUIRED_CLASS_ENTRIES: List<String> = listOf(
        // JpaJarEmbeddedPreviewChainTest / EmbeddedValueObjectInJarTest / JpaJarClassFileAnnotationTest
        "cn/song/jarlib/entity/WmsInventoryEntity.class",
        "cn/song/jarlib/entity/WmsInventoryQty.class",
        "cn/song/jarlib/entity/WmsSku.class",
        "cn/song/jarlib/entity/WmsItemKey.class",
        "cn/song/jarlib/entity/WmsItemKey\$LotInfo.class",
        // JpaInheritanceMatrixJarTest（E1 三格 + E3 两格的 jar 侧）
        "cn/song/jarlib/entity/AbstractWmsInventory.class",
        "cn/song/jarlib/entity/WmsInventoryDerivedEntity.class",
        "cn/song/jarlib/entity/WmsInventoryBaseEntity.class",
        "cn/song/jarlib/entity/WmsInventory.class",
        // 宿主 @EnableJpaRepositories 的扫描目标（DAO 语料）
        "cn/song/jarlib/repository/WmsInventoryJarRepository.class",
    )

    /** classpath 资源解出来的临时文件（同一 JVM 内只解一次）。 */
    private val resourceCopy: File? by lazy { extractResource() }

    /** 测试资源里的制品（解到临时目录后的 `File`）；资源不在场时为 null。 */
    fun resourceJar(): File? = resourceCopy

    /**
     * 按文档顺位找夹具 jar；找不到返回 null（调用方走显式绿跳，不 fail）。
     *
     * 命中时打印来源与路径（读数落盘，便于区分「验的是仓内字节」还是「验的本机 demo 制品」）。
     */
    fun locate(): File? {
        val candidates = candidates()
        val hit = candidates.firstOrNull { (_, file) -> file.isFile && file.length() > 0L }
        if (hit == null) {
            println(
                "[JpaJarFixture] 未找到夹具 jar $FILE_NAME（候选：" +
                    candidates.joinToString { it.first } + "）",
            )
            return null
        }
        println("[JpaJarFixture] 夹具 jar=${hit.second.absolutePath} 来源=${hit.first} 大小=${hit.second.length()}B")
        return hit.second
    }

    /** 候选清单（顺位即优先级），标签用于读数。 */
    fun candidates(): List<Pair<String, File>> = buildList {
        System.getProperty(OVERRIDE_PROPERTY)?.takeIf { it.isNotBlank() }?.let {
            add("-D$OVERRIDE_PROPERTY" to File(it))
        }
        resourceJar()?.let { add("classpath:$RESOURCE_PATH" to it) }
        walkUp("src/test/resources/$RESOURCE_PATH").forEach { add("仓内 src/test/resources" to it) }
        walkUp(DEMO_RELATIVE_PATH).forEach { add("demo 仓 target/" to it) }
        val home = System.getProperty("user.home")
        if (!home.isNullOrBlank()) add("~/.m2" to File(home, M2_RELATIVE_PATH))
    }

    /** jar 内的 `.class` 条目名（排序）。 */
    fun classEntries(jar: File): List<String> = JarFile(jar).use { jf ->
        jf.entries().asSequence()
            .map { it.name }
            .filter { it.endsWith(".class") }
            .sorted()
            .toList()
    }

    /** [REQUIRED_CLASS_ENTRIES] 中缺哪些条目（空 = 齐全）。守卫与自证共用同一判定。 */
    fun missingRequiredClasses(
        jar: File,
        required: List<String> = REQUIRED_CLASS_ENTRIES,
    ): List<String> {
        val present = classEntries(jar).toSet()
        return required.filter { it !in present }
    }

    /** 从 `user.dir` 起向上最多四级找 `relative`（工作树在 `.worktrees/<name>/` 下，两级才到仓根）。 */
    private fun walkUp(relative: String): List<File> {
        val out = mutableListOf<File>()
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            dir?.let { out.add(File(it, relative)) }
            dir = dir?.parentFile
        }
        return out
    }

    /** classpath 资源 → 临时文件（`VfsRootAccess` 白名单只放行临时目录，故不在资源原位挂库根）。 */
    private fun extractResource(): File? {
        val loaders = listOfNotNull(
            JpaJarFixture::class.java.classLoader,
            Thread.currentThread().contextClassLoader,
        ).distinct()
        var stream = loaders.firstNotNullOfOrNull { it.getResourceAsStream(RESOURCE_PATH) }
        if (stream == null) {
            stream = JpaJarFixture::class.java.getResourceAsStream("/$RESOURCE_PATH")
        }
        if (stream == null) return null
        return stream.use { input ->
            val out = File.createTempFile("mpv-jpa-jar-fixture-", "-$FILE_NAME")
            out.deleteOnExit()
            input.copyTo(out.outputStream())
            out
        }
    }
}
