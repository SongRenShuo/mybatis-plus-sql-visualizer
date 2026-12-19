package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.fixture.DemoLayout
import java.io.File
import java.util.jar.JarFile

/**
 * JAR 轨夹具的**单一定位口径**——两个制品：
 *
 * | 制品 | 坐标 | 谁用 |
 * |---|---|---|
 * | `jpa-jar-model-lib-1.0.0.jar` | `cn.song:jpa-jar-model-lib:1.0.0` | 实体/嵌入类/仓库接口（E1/E3/E4 的实体侧，以及其余三个 JAR 轨用例） |
 * | `jpa-jar-base-lib-1.0.0.jar` | `cn.song:jpa-jar-base-lib:1.0.0` | **继承矩阵 E4 的父类侧**（`SharedWmsBase`/`SharedQty`，与实体分属两个 jar） |
 *
 * 第二个制品是 T-EntityInheritanceMatrix E2/E4 补格时进来的：E4「实体在 jar、父类在**另一个**
 * jar」必须挂两个库根，而 `jpa-jar-model-lib` 里没有任何实体的父类跨库。两件制品各自有独立的
 * 覆盖属性、资源路径、demo `target/` 路径与 m2 路径，定位顺位完全相同（见 [locate]）。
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
 * 现在把两件制品（14.9 KB + 3.7 KB）提交进 `src/test/resources/fixtures/`，定位顺位改为：
 *
 * 1. `-Dmpv.w3.fixtureJar=<path>` / `-Dmpv.w3.baseLibJar=<path>`（临时实验口，优先级最高，便于换制品做对照）；
 * 2. **测试资源 classpath** `fixtures/<制品名>`（本地与 CI 同一条路）；
 * 3. 仓内 `src/test/resources/fixtures/…`（按多级向上回退找，classpath 拿不到时的兜底）；
 * 4. 同级 demo 仓 `<模块>/target/…`（多级向上回退：工作树在 `.worktrees/<name>/` 下）；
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

    private val demoRoot: File = DemoLayout.demoRoot()

    /** 制品文件名（与 Maven 坐标 `cn.song:jpa-jar-model-lib:1.0.0` 对应）。 */
    const val FILE_NAME: String = "jpa-jar-model-lib-1.0.0.jar"

    /** 测试资源里的 classpath 路径（`src/test/resources/` 下）。 */
    const val RESOURCE_PATH: String = "fixtures/$FILE_NAME"

    /** 同级 demo 仓相对路径（`target/` 产物）；族前缀按布局表对新/旧布局自动探测。 */
    val DEMO_RELATIVE_PATH: String =
        "${demoRoot.name}/${DemoLayout.relativePath(demoRoot, "jpa-jar-model-lib")}/target/$FILE_NAME"

    /** 本机 m2 相对 `user.home` 的路径。 */
    const val M2_RELATIVE_PATH: String = ".m2/repository/cn/song/jpa-jar-model-lib/1.0.0/$FILE_NAME"

    /** 临时实验口：显式指定制品路径（优先级最高）。 */
    const val OVERRIDE_PROPERTY: String = "mpv.w3.fixtureJar"

    /** 第二个制品（E4 的父类侧）文件名（与 Maven 坐标 `cn.song:jpa-jar-base-lib:1.0.0` 对应）。 */
    const val BASE_LIB_FILE_NAME: String = "jpa-jar-base-lib-1.0.0.jar"

    /** 第二个制品的测试资源 classpath 路径。 */
    const val BASE_LIB_RESOURCE_PATH: String = "fixtures/$BASE_LIB_FILE_NAME"

    /** 第二个制品的同级 demo 仓相对路径（`jpa-jar-base-lib/target/` 产物；族前缀同上探测）。 */
    val BASE_LIB_DEMO_RELATIVE_PATH: String =
        "${demoRoot.name}/${DemoLayout.relativePath(demoRoot, "jpa-jar-base-lib")}/target/$BASE_LIB_FILE_NAME"

    /** 第二个制品在本机 m2 相对 `user.home` 的路径。 */
    const val BASE_LIB_M2_RELATIVE_PATH: String =
        ".m2/repository/cn/song/jpa-jar-base-lib/1.0.0/$BASE_LIB_FILE_NAME"

    /** 第二个制品的临时实验口。 */
    const val BASE_LIB_OVERRIDE_PROPERTY: String = "mpv.w3.baseLibJar"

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
        // UI-1203-02 复现夹具：父类 AbstractWmsInventory 上的**第二个** @Embedded 值对象
        // （报障原文两个 @Embedded 同在抽象父类）；少它则「两个嵌入字段是否都进 SELECT」无从判读
        "cn/song/jarlib/entity/WmsMoveTool.class",
        // UI-1203-03 复现夹具：两个 @Embeddable 具体类都是**空壳**，字段在各自的
        // @MappedSuperclass 父类上（AbstractWmsMoveTool → pallet_no/box_no，
        // AbstractWmsInventoryQty → pack_qty/base_qty）。少任一父类条目，jar 轨用例会读到
        // 「嵌入对象零列」的旧制品，而不是报障原文的「字段在父类」形态
        "cn/song/jarlib/entity/AbstractWmsMoveTool.class",
        "cn/song/jarlib/entity/AbstractWmsInventoryQty.class",
        "cn/song/jarlib/entity/WmsSku.class",
        "cn/song/jarlib/entity/WmsItemKey.class",
        "cn/song/jarlib/entity/WmsItemKey\$LotInfo.class",
        // JpaInheritanceMatrixJarTest（E1 三格 + E3 两格的 jar 侧）
        "cn/song/jarlib/entity/AbstractWmsInventory.class",
        "cn/song/jarlib/entity/WmsInventoryDerivedEntity.class",
        "cn/song/jarlib/entity/WmsInventoryBaseEntity.class",
        "cn/song/jarlib/entity/WmsInventory.class",
        // JpaInheritanceMatrixJarTest（E4：实体在本 jar、父类在 jpa-jar-base-lib；
        // E2：实体在本 jar、父类在 jpa-jar-src-parent 的源码根——两个实体都必须在制品里）
        "cn/song/jarlib/entity/WmsInventoryFromBase.class",
        "cn/song/jarlib/entity/WmsInventoryFromSrcBase.class",
        // JpaInheritanceMatrixJarTest（E6：子类重声明父类同名字段——父子同在 jar 内）
        "cn/song/jarlib/entity/WmsInventoryDupEntity.class",
        // 宿主 @EnableJpaRepositories 的扫描目标（DAO 语料）
        "cn/song/jarlib/repository/WmsInventoryJarRepository.class",
    )

    /**
     * 第二个制品（`jpa-jar-base-lib`）里**测试实际依赖**的类（`.class` 条目名）。
     *
     * E4 挂这个 jar 才有 `SharedWmsBase`（父类，`@MappedSuperclass` + `@Column tenant_id` +
     * `@Embedded SharedQty`）与 `SharedQty`（`@Embeddable`，字段 `baseQty`）可解析；少任何一个，
     * E4 的「父类可解析且来自另一个 jar」这条判别性断言就退化成「父类为 null」。
     */
    val REQUIRED_BASE_LIB_CLASS_ENTRIES: List<String> = listOf(
        "cn/song/jarlib/base/SharedWmsBase.class",
        "cn/song/jarlib/base/SharedQty.class",
    )

    /** classpath 资源解出来的临时文件（同一 JVM 内只解一次）。 */
    private val resourceCopy: File? by lazy { extractResource(RESOURCE_PATH, FILE_NAME) }

    /** 第二个制品的 classpath 资源解出来的临时文件。 */
    private val baseLibResourceCopy: File? by lazy { extractResource(BASE_LIB_RESOURCE_PATH, BASE_LIB_FILE_NAME) }

    /** 测试资源里的制品（解到临时目录后的 `File`）；资源不在场时为 null。 */
    fun resourceJar(): File? = resourceCopy

    /** 测试资源里的**第二个**制品（E4 的父类库）；资源不在场时为 null。 */
    fun baseLibResourceJar(): File? = baseLibResourceCopy

    /**
     * 按文档顺位找夹具 jar；找不到返回 null（调用方走显式绿跳，不 fail）。
     *
     * 命中时打印来源与路径（读数落盘，便于区分「验的是仓内字节」还是「验的本机 demo 制品」）。
     */
    fun locate(): File? = locate(
        label = "夹具 jar $FILE_NAME",
        candidates = candidates(),
    )

    /**
     * 按同一顺位找**第二个**制品 `jpa-jar-base-lib-1.0.0.jar`（继承矩阵 E4 的父类侧）。
     *
     * 找不到返回 null（E4 走显式绿跳）。顺位与 [locate] 完全一致，理由同：仓内资源优先，CI 与本机
     * 验同一份字节——CI 上 demo `target/` 与 `~/.m2` 都不存在，不把这份制品也钉进资源，E4 就只能
     * 绿跳（这正是 T-JarFixtureCi 修掉的形态）。
     */
    fun locateBaseLib(): File? = locate(
        label = "基类库 jar $BASE_LIB_FILE_NAME",
        candidates = baseLibCandidates(),
    )

    /** 候选清单（顺位即优先级），标签用于读数。 */
    fun candidates(): List<Pair<String, File>> = candidatesOf(
        overrideProperty = OVERRIDE_PROPERTY,
        resourcePath = RESOURCE_PATH,
        resource = resourceJar(),
        demoRelativePath = DEMO_RELATIVE_PATH,
        m2RelativePath = M2_RELATIVE_PATH,
    )

    /** 第二个制品的候选清单（顺位与 [candidates] 同构）。 */
    fun baseLibCandidates(): List<Pair<String, File>> = candidatesOf(
        overrideProperty = BASE_LIB_OVERRIDE_PROPERTY,
        resourcePath = BASE_LIB_RESOURCE_PATH,
        resource = baseLibResourceJar(),
        demoRelativePath = BASE_LIB_DEMO_RELATIVE_PATH,
        m2RelativePath = BASE_LIB_M2_RELATIVE_PATH,
    )

    /** 两件制品共用的定位实现：`-D` 覆盖 → classpath 资源 → 仓内资源 → demo `target/` → `~/.m2`。 */
    private fun locate(
        label: String,
        candidates: List<Pair<String, File>>,
    ): File? {
        val hit = candidates.firstOrNull { (_, file) -> file.isFile && file.length() > 0L }
        if (hit == null) {
            println(
                "[JpaJarFixture] 未找到$label（候选：" +
                    candidates.joinToString { it.first } + "）",
            )
            return null
        }
        println("[JpaJarFixture] $label=${hit.second.absolutePath} 来源=${hit.first} 大小=${hit.second.length()}B")
        return hit.second
    }

    private fun candidatesOf(
        overrideProperty: String,
        resourcePath: String,
        resource: File?,
        demoRelativePath: String,
        m2RelativePath: String,
    ): List<Pair<String, File>> = buildList {
        System.getProperty(overrideProperty)?.takeIf { it.isNotBlank() }?.let {
            add("-D$overrideProperty" to File(it))
        }
        resource?.let { add("classpath:$resourcePath" to it) }
        walkUp("src/test/resources/$resourcePath").forEach { add("仓内 src/test/resources" to it) }
        walkUp(demoRelativePath).forEach { add("demo 仓 target/" to it) }
        val home = System.getProperty("user.home")
        if (!home.isNullOrBlank()) add("~/.m2" to File(home, m2RelativePath))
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
    private fun extractResource(resourcePath: String, fileName: String): File? {
        val loaders = listOfNotNull(
            JpaJarFixture::class.java.classLoader,
            Thread.currentThread().contextClassLoader,
        ).distinct()
        var stream = loaders.firstNotNullOfOrNull { it.getResourceAsStream(resourcePath) }
        if (stream == null) {
            stream = JpaJarFixture::class.java.getResourceAsStream("/$resourcePath")
        }
        if (stream == null) return null
        return stream.use { input ->
            val out = File.createTempFile("mpv-jpa-jar-fixture-", "-$fileName")
            out.deleteOnExit()
            input.copyTo(out.outputStream())
            out
        }
    }
}
