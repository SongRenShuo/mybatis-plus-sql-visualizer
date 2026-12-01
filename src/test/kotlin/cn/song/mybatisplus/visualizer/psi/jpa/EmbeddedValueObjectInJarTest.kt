package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.TableInfo
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiField
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import java.io.File
import java.nio.file.Files

/**
 * 嵌入列命名探测的覆盖与边界（T-EmbeddedJarValueObject 立项，T-EmbeddedNamingProbeGap 收口）。
 *
 * 主形态：**实体有源码、`@Embedded` 值对象只在依赖 JAR 里**。用户 2026-12-01 报障：工程内的
 * `WmsInventory` 写了 `@Embedded protected WmsMoveTool moveTool;` 等，三个值对象类**工程里没有源码**，
 * 只能从依赖 jar 读，观感是「`@Embedded` 整段不被识别」。实测证伪——展平链四条都正常，真缺陷是
 * **嵌入列丢段前缀**：`HibernateNamingConfigProbe` 在「实体有源码（模块已知）」这一档只扫该模块
 * `src/main/resources` 的 `application*`，代码式命名配置与 `bootstrap.yml` 进不了扫描面 ⇒ 判定回落
 * `NONE` ⇒ 真库 `qty_base_qty` 被产出成 `base_qty`。修复＝模块档补「模块内源码词索引 + 模块内
 * 白名单外配置」两路（仍不回落工程级）。
 *
 * 用例分组：
 *  1. 展平与宿主级联（[test值对象在JAR_嵌入列应展平] 等）——值对象跨到库类时链是否还通；
 *  2. 命名档覆盖（`test实体源码_命名策略写在*`）——三条命中路各一例，其中代码式与 `bootstrap.yml`
 *     两例是本次缺陷的复现；
 *  3. 扫描面边界（`test模块无resources_回落工程级` / `test兄弟模块声明component_path_不得外溢`）——
 *     钉住「模块无 resources → 回落工程级」的既有契约与 `6919d8ef8` 的「防兄弟模块配置外溢」契约。
 *
 * 与 [JpaJarEmbeddedPreviewChainTest] 互补：那里是「**实体本身**在 jar」，这里是「**值对象**在 jar」——
 * 两条链的 PSI 形态不同（前者整类二进制，后者实体源码 + 字段类型跨到库类）。
 *
 * 夹具 jar 缺失时显式绿跳（同仓惯例，L42：跳过的用例会 println 落盘，不冒充覆盖），读数靠 println 落盘。
 */
class EmbeddedValueObjectInJarTest : HeavyPlatformTestCase() {

    private var fixtureJar: File? = null

    override fun setUp() {
        super.setUp()
        // 探测缓存按「项目身份 + 模块目录」落条目；同一用例内多次改夹具时靠内容指纹失效，
        // 用例之间清空以免上一个用例的判定漏进来（identityHashCode 理论上有复用可能）
        HibernateNamingConfigProbe.clearCacheForTest()
        fixtureJar = locateFixtureJar()
        fixtureJar?.let { attachFixtureJar(it) }
    }

    override fun tearDown() {
        try {
            HibernateNamingConfigProbe.clearCacheForTest()
        } finally {
            super.tearDown()
        }
    }

    /** 主复现：值对象在 jar → 期望嵌入列展平；失败即用户症状。 */
    fun test值对象在JAR_嵌入列应展平() {
        if (fixtureJar == null) {
            println("[EmbedJarVO] SKIP 未找到夹具 jar")
            return
        }
        val clazz = sourceEntity(ENTITY_IN_JAR_TYPES) ?: error("源实体应可解析")
        probeFields(clazz)
        val table = JpaEntityResolver().resolve(clazz)
        dumpTable("值对象在JAR", table)
        assertFlattened(table, "值对象在JAR")
    }

    /** 对照组：同一份实体 + 值对象**全在工程源码**——证明差异只来自「值对象跨到库类」。 */
    fun test值对象在源码_嵌入列应展平_对照组() {
        val clazz = sourceEntity(ENTITY_ALL_SOURCE) ?: error("源实体应可解析")
        probeFields(clazz)
        val table = JpaEntityResolver().resolve(clazz)
        dumpTable("值对象在源码", table)
        assertFlattened(table, "值对象在源码")
    }

    /**
     * 用户截图形态：工程配置了 component-path 隐式命名策略（真库列名 `move_tool_pallet_no` /
     * `qty_base_qty`），实体与值对象分居「工程源码 + 依赖 jar」——期望嵌入列带段前缀。
     *
     * 这一档才是截图里 `inv.pallet_no` / `inv.base_qty` 的直接对照：若产出无前缀，用户看到的正是
     * 「@Embedded 没被识别」的观感（列名退化成叶子段）。
     */
    fun test同模块component_path_嵌入列应带段前缀() {
        if (fixtureJar == null) {
            println("[EmbedJarVO] SKIP 未找到夹具 jar")
            return
        }
        val clazz = sourceEntity(
            ENTITY_IN_JAR_TYPES,
            resourcesYml = "spring:\n  jpa:\n    hibernate:\n      naming:\n" +
                "        implicit_naming_strategy: component-path\n",
        ) ?: error("源实体应可解析")
        val table = JpaEntityResolver().resolve(clazz)
        dumpTable("同模块component_path", table)
        val names = table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}" }
        org.junit.Assert.assertTrue("[同模块] 嵌入列应带段前缀 qty_base_qty：$names", table.columns.any { it.columnName == "qty_base_qty" })
        org.junit.Assert.assertTrue(
            "[同模块] 三层嵌套应带全段前缀 item_key_lot_info_received_date：$names",
            table.columns.any { it.columnName == "item_key_lot_info_received_date" },
        )
        org.junit.Assert.assertFalse("[同模块] 不应出现丢前缀列 base_qty：$names", table.columns.any { it.columnName == "base_qty" })
    }

    /**
     * 实体在 lib 模块（有自己 resources、无命名配置）、命名策略配在宿主模块——T-EmbeddedHostCascade
     * 的级联档。宿主锚点用同工程的 DAO 文件 PSI 模拟。
     */
    fun test实体在lib模块_策略在宿主_应级联带前缀() {
        if (fixtureJar == null) {
            println("[EmbedJarVO] SKIP 未找到夹具 jar")
            return
        }
        val base = Files.createTempDirectory("embed-vo-cascade-").toFile()
        // lib 模块：实体源码 + 自己的 resources（无命名配置）
        val libRoot = File(base, "lib-module")
        File(libRoot, "pom.xml").apply { parentFile.mkdirs(); writeText("<project/>") }
        File(libRoot, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText("server:\n  port: 0\n")
        }
        File(libRoot, "src/main/java/cn/song/jarlib/entity/WmsInventoryProjEntity.java").apply {
            parentFile.mkdirs()
            writeText(ENTITY_IN_JAR_TYPES)
        }
        // 宿主模块：只有命名配置 + DAO 调用点
        val hostRoot = File(base, "host-module")
        File(hostRoot, "pom.xml").apply { parentFile.mkdirs(); writeText("<project/>") }
        File(hostRoot, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText(
                "spring:\n  jpa:\n    hibernate:\n      naming:\n        implicit_naming_strategy: component-path\n",
            )
        }
        File(hostRoot, "src/main/java/cn/song/host/WmsQueryService.java").apply {
            parentFile.mkdirs()
            writeText(
                """
                package cn.song.host;

                public class WmsQueryService {
                    private Object commonDao;

                    public Object find() {
                        String hql = "FROM WmsInventoryProjEntity inv WHERE inv.qty.baseQty > 0";
                        return commonDao;
                    }
                }
                """.trimIndent(),
            )
        }
        val libRootVf: VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(libRoot)!!
        val hostRootVf: VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(hostRoot)!!
        PsiTestUtil.addSourceRoot(myModule, libRootVf)
        PsiTestUtil.addSourceRoot(myModule, hostRootVf)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val clazz = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.jarlib.entity.WmsInventoryProjEntity", GlobalSearchScope.allScope(project))
            ?: error("lib 模块源实体应可解析")
        val hostFile = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.host.WmsQueryService", GlobalSearchScope.allScope(project))
            ?.containingFile ?: error("宿主 DAO 应可解析")
        val table = JpaEntityResolver().resolve(clazz, hostFile)
        dumpTable("宿主级联", table)
        val names = table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}" }
        org.junit.Assert.assertTrue("[宿主级联] 嵌入列应带段前缀 qty_base_qty：$names", table.columns.any { it.columnName == "qty_base_qty" })
    }

    /**
     * 缺陷复现①（T-EmbeddedNamingProbeGap W1 第 2 路）：命名策略**写在 Java 配置类里**、模块自带
     * `src/main/resources`（只有普通配置）。
     *
     * 修前：模块档只扫 resources 的 `application*`，代码式配置只有在「模块不可知」（实体来自 jar）时
     * 才由工程级词索引扫到 ⇒ 判 `NONE` ⇒ `base_qty`。修后：模块档第 2 路（模块子树源码词索引）命中，
     * 期望 `qty_base_qty`，来源标签 `probe-hit-module-source`。
     */
    fun test实体源码_命名策略写在代码里_应仍判出前缀() {
        if (fixtureJar == null) {
            println("[EmbedJarVO] SKIP 未找到夹具 jar")
            return
        }
        val clazz = moduleWith(
            entitySource = ENTITY_IN_JAR_TYPES,
            resourcesYml = "server:\n  port: 8080\n",
            extraJava = mapOf(
                "cn/song/jarlib/config/NamingConfig.java" to """
                    package cn.song.jarlib.config;

                    import org.hibernate.boot.model.naming.ImplicitNamingStrategyComponentPathImpl;
                    import java.util.Properties;

                    public class NamingConfig {
                        public Properties props() {
                            Properties props = new Properties();
                            props.put("hibernate.implicit_naming_strategy",
                                    ImplicitNamingStrategyComponentPathImpl.class);
                            return props;
                        }
                    }
                """.trimIndent(),
            ),
        )
        val table = JpaEntityResolver().resolve(clazz)
        dumpTable("代码式命名配置", table)
        val names = table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}" }
        org.junit.Assert.assertTrue(
            "[代码式命名配置] 嵌入列应带段前缀 qty_base_qty（实际：$names）",
            table.columns.any { it.columnName == "qty_base_qty" },
        )
    }

    /** 对照：同一命名策略写在模块的 `application.yml` 里——模块分支应命中。 */
    fun test实体源码_命名策略写在application_yml_应判出前缀() {
        if (fixtureJar == null) {
            println("[EmbedJarVO] SKIP 未找到夹具 jar")
            return
        }
        val clazz = moduleWith(
            entitySource = ENTITY_IN_JAR_TYPES,
            resourcesYml = "spring:\n  jpa:\n    hibernate:\n      naming:\n" +
                "        implicit_naming_strategy: component-path\n",
        )
        val table = JpaEntityResolver().resolve(clazz)
        dumpTable("yml命名配置", table)
        val names = table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}" }
        org.junit.Assert.assertTrue(
            "[yml命名配置] 嵌入列应带段前缀 qty_base_qty（实际：$names）",
            table.columns.any { it.columnName == "qty_base_qty" },
        )
    }

    /**
     * 缺陷复现②（W1 第 3 路）：命名策略写在 `bootstrap.yml`（Spring Cloud 工程的常态位置）。
     *
     * 修前：模块档的 [HibernateNamingConfigProbe] 只认 `application*` 与 JPA 标准文件，`bootstrap.yml`
     * 在「模块已知」时不进扫描面 ⇒ 判 `NONE`。修后：第 3 路（模块子树 `implicit_naming_strategy`
     * 词索引）命中，来源标签 `probe-hit-module-config`。
     */
    fun test实体源码_命名策略写在bootstrap_yml_应仍判出前缀() {
        if (fixtureJar == null) {
            println("[EmbedJarVO] SKIP 未找到夹具 jar")
            return
        }
        val base = Files.createTempDirectory("embed-vo-bootstrap-").toFile()
        File(base, "pom.xml").writeText("<project/>")
        File(base, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText("server:\n  port: 8080\n")
        }
        File(base, "src/main/resources/bootstrap.yml").writeText(
            "spring:\n  jpa:\n    properties:\n      hibernate:\n" +
                "        naming:\n          implicit-strategy: " +
                "org.hibernate.boot.model.naming.ImplicitNamingStrategyComponentPathImpl\n",
        )
        File(base, "src/main/java/cn/song/jarlib/entity/WmsInventoryProjEntity.java").apply {
            parentFile.mkdirs()
            writeText(ENTITY_IN_JAR_TYPES)
        }
        val rootVf: VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base)!!
        PsiTestUtil.addSourceRoot(myModule, rootVf)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val clazz = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.jarlib.entity.WmsInventoryProjEntity", GlobalSearchScope.allScope(project))
            ?: error("模块内源实体应可解析")
        val table = JpaEntityResolver().resolve(clazz)
        dumpTable("bootstrap.yml命名配置", table)
        val names = table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}" }
        org.junit.Assert.assertTrue(
            "[bootstrap.yml] 嵌入列应带段前缀 qty_base_qty（实际：$names）",
            table.columns.any { it.columnName == "qty_base_qty" },
        )
    }

    // ------------------------------------------------------------------
    // 扫描面边界（两条契约，T-EmbeddedNamingProbeGap W4）
    // ------------------------------------------------------------------

    /**
     * 既有契约钉住：模块**有构建标记但没有 `src/main/resources`** → 回落**工程级**扫描。
     *
     * 这条回落判据 20261013 起就是既有行为（计划册 §三 3.1 记录的「抖动机制」正是它——目录在不在会
     * 翻转判定档），本轮不收紧，但此前只有隐含行为没有用例。判据：同工程里兄弟模块的 `application.yml`
     * 声明 component-path 时，无 resources 的那个模块**看得到**它（工程级档的语义如此），来源标签
     * 沿用 `probe-hit`。
     */
    fun test模块无resources_回落工程级扫描() {
        val moduleRoot = Files.createTempDirectory("embed-vo-nores-").toFile()
        File(moduleRoot, "pom.xml").writeText("<project/>")
        File(moduleRoot, "src/main/java/cn/song/jarlib/entity/WmsInventoryProjEntity.java").apply {
            parentFile.mkdirs()
            writeText(ENTITY_ALL_SOURCE)
        }
        // 工程级信号：同工程另一个模块的命名配置（回落档看得到——这正是「回落工程级」的语义）
        val siblingRoot = Files.createTempDirectory("embed-vo-nores-sib-").toFile()
        File(siblingRoot, "pom.xml").writeText("<project/>")
        File(siblingRoot, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText(COMPONENT_PATH_YML)
        }
        addSourceRoots(moduleRoot, siblingRoot)
        val anchor = findEntityClass().containingFile.virtualFile
        val resolution = EmbeddedColumnNamingResolver.resolveDetailed(project, anchor)
        println("[EmbedJarVO] 模块无resources resolution=${resolution.naming} source=${resolution.source}")
        org.junit.Assert.assertEquals(
            "模块没有 src/main/resources → 回落工程级扫描，兄弟模块的命名配置可见（既有契约）",
            EmbeddedColumnNaming.COMPONENT_PATH,
            resolution.naming,
        )
        org.junit.Assert.assertEquals("回落工程级档的来源标签沿用 probe-hit", "probe-hit", resolution.source)
    }

    /**
     * `6919d8ef8` 契约钉住：模块**有** `src/main/resources` 时，判定只看该模块子树——
     * 兄弟模块声明的 component-path（配置文件 + 代码式两处都有）**不得外溢**。
     *
     * 这条用例是 W1 的范围闸：模块档补齐三路扫描面时若顺手把 scope 放回工程级，本用例必红
     * （兄弟模块的代码式配置会被模块档第 2 路扫到）。
     */
    fun test兄弟模块声明component_path_不得外溢() {
        val appRoot = Files.createTempDirectory("embed-vo-overflow-app-").toFile()
        File(appRoot, "pom.xml").writeText("<project/>")
        File(appRoot, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText("server:\n  port: 8080\n")
        }
        File(appRoot, "src/main/java/cn/song/jarlib/entity/WmsInventoryProjEntity.java").apply {
            parentFile.mkdirs()
            writeText(ENTITY_ALL_SOURCE)
        }
        // 兄弟模块：配置文件与代码式命名配置各放一处（任一路把范围放大都会命中）
        val siblingRoot = Files.createTempDirectory("embed-vo-overflow-sib-").toFile()
        File(siblingRoot, "pom.xml").writeText("<project/>")
        File(siblingRoot, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText(COMPONENT_PATH_YML)
        }
        File(siblingRoot, "src/main/java/cn/song/sibling/SiblingNamingConfig.java").apply {
            parentFile.mkdirs()
            writeText(SIBLING_CODE_STYLE_CONFIG)
        }
        addSourceRoots(appRoot, siblingRoot)
        val anchor = findEntityClass().containingFile.virtualFile
        val resolution = EmbeddedColumnNamingResolver.resolveDetailed(project, anchor)
        println("[EmbedJarVO] 兄弟模块外溢 resolution=${resolution.naming} source=${resolution.source}")
        org.junit.Assert.assertEquals(
            "兄弟模块的 component-path 声明不得外溢到本模块（6919d8ef8 契约）",
            EmbeddedColumnNaming.NONE,
            resolution.naming,
        )
        org.junit.Assert.assertEquals("probe-miss", "probe-miss", resolution.source)
    }

    // ------------------------------------------------------------------
    // 断言与读数
    // ------------------------------------------------------------------

    private fun assertFlattened(table: TableInfo, label: String) {
        val names = table.columns.joinToString(", ") { "${it.fieldName}→${it.columnName}" }
        org.junit.Assert.assertTrue(
            "[$label] 嵌入列应展平出 qty.baseQty：$names",
            table.columns.any { it.fieldName == "baseQty" && it.columnName == "base_qty" },
        )
        org.junit.Assert.assertTrue(
            "[$label] 嵌入列应带 embeddedParent=qty：$names",
            table.columns.any { it.fieldName == "baseQty" && it.embeddedParent == "qty" },
        )
        org.junit.Assert.assertTrue(
            "[$label] 嵌入列应带 embeddedPath=qtyBaseQty：$names",
            table.columns.any { it.embeddedPath == "qtyBaseQty" },
        )
        org.junit.Assert.assertTrue(
            "[$label] 嵌套嵌入应展平出 itemKey.lotInfo.receivedDate：$names",
            table.columns.any { it.fieldName == "receivedDate" },
        )
        org.junit.Assert.assertFalse(
            "[$label] 不应出现伪列 qty/sku/itemKey：$names",
            table.columns.any { it.fieldName in setOf("qty", "sku", "itemKey") },
        )
    }

    private fun dumpTable(label: String, table: TableInfo) {
        println("[EmbedJarVO] $label table=${table.tableName} columns=${table.columns.size}")
        table.columns.forEach {
            println(
                "[EmbedJarVO] $label col field=${it.fieldName} column=${it.columnName} " +
                    "embedded=${it.embedded} parent=${it.embeddedParent} path=${it.embeddedPath}",
            )
        }
    }

    /** 逐字段读数：注解判定 / 类型解析 / 展平清单——定位降级发生在哪一环。 */
    private fun probeFields(clazz: PsiClass) {
        for (field in clazz.fields) {
            val embedded = JpaMetadataReader.isEmbeddedField(field)
            val resolved = runCatching { (field.type as? PsiClassType)?.resolve() }.getOrNull()
            val specs = runCatching {
                JpaMetadataReader.flattenEmbeddedColumns(field, emptyMap())
            }.getOrNull()
            println(
                "[EmbedJarVO] probe field=${field.name} type=${field.type.canonicalText} " +
                    "isEmbedded=$embedded typeResolved=${resolved?.qualifiedName} " +
                    "fromBinary=${resolved?.containingFile?.virtualFile?.path?.contains(".jar")} " +
                    "specs=${specs?.joinToString(",") { "${it.fieldName}→${it.columnName}" }}",
            )
        }
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun locateFixtureJar(): File? {
        val candidates = buildList {
            System.getProperty("mpv.w3.fixtureJar")?.let { add(File(it)) }
            val userDir = File(System.getProperty("user.dir") ?: ".")
            add(File(userDir, "../mybatis-plus-sql-visualizer-demo/jpa-jar-model-lib/target/jpa-jar-model-lib-1.0.0.jar"))
            val home = System.getProperty("user.home") ?: "."
            add(File(home, ".m2/repository/cn/song/jpa-jar-model-lib/1.0.0/jpa-jar-model-lib-1.0.0.jar"))
        }
        return candidates.firstOrNull { it.isFile }
    }

    private fun attachFixtureJar(jar: File) {
        val staged = File(File(System.getProperty("java.io.tmpdir")), "tmp-embed-vo-${jar.length()}.jar")
        jar.copyTo(staged, overwrite = true)
        val jarVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged)
        assertNotNull(jarVf)
        val jarRootUrl = "jar://" + staged.absolutePath.replace('\\', '/') + "!/"
        ModuleRootModificationUtil.addModuleLibrary(myModule, jarRootUrl)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /**
     * 把若干临时目录注册成**源根**（内容进索引，词索引才看得见），返回后等索引就绪。
     *
     * 多模块夹具都挂在同一个测试 module 上——本探针的「模块」概念由构建标记（`pom.xml`）定义，
     * 与 IDE module 无关，故这里一个 module 挂多个源根正是真实多模块工程的形态。
     */
    private fun addSourceRoots(vararg dirs: File) {
        dirs.forEach { dir ->
            val rootVf: VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(dir)
                ?: error("临时源根应可刷新：${dir.absolutePath}")
            PsiTestUtil.addSourceRoot(myModule, rootVf)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** 夹具里的实体类（多模块夹具统一用这个名字）。 */
    private fun findEntityClass(): PsiClass = JavaPsiFacade.getInstance(project)
        .findClass("cn.song.jarlib.entity.WmsInventoryProjEntity", GlobalSearchScope.allScope(project))
        ?: error("模块内源实体应可解析")

    /** 建一个「模块」临时源根（pom + 可选 resources + 实体 + 附加 Java 文件），返回实体 PsiClass。 */
    private fun moduleWith(
        entitySource: String,
        resourcesYml: String? = null,
        extraJava: Map<String, String> = emptyMap(),
    ): PsiClass {
        val base = Files.createTempDirectory("embed-vo-mod-").toFile()
        File(base, "pom.xml").writeText("<project/>")
        if (resourcesYml != null) {
            File(base, "src/main/resources/application.yml").apply {
                parentFile.mkdirs()
                writeText(resourcesYml)
            }
        }
        File(base, "src/main/java/cn/song/jarlib/entity/WmsInventoryProjEntity.java").apply {
            parentFile.mkdirs()
            writeText(entitySource)
        }
        extraJava.forEach { (path, text) ->
            File(base, "src/main/java/$path").apply { parentFile.mkdirs(); writeText(text) }
        }
        val rootVf: VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base)!!
        PsiTestUtil.addSourceRoot(myModule, rootVf)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return JavaPsiFacade.getInstance(project)
            .findClass("cn.song.jarlib.entity.WmsInventoryProjEntity", GlobalSearchScope.allScope(project))
            ?: error("模块内源实体应可解析")
    }

    /** 把源码实体写进临时源根并取回 PsiClass；[resourcesYml] 非空时同目录下写模块级 resources 配置。 */
    private fun sourceEntity(source: String, resourcesYml: String? = null): PsiClass? {
        val base = Files.createTempDirectory("embed-vo-src-").toFile()
        File(base, "pom.xml").writeText("<project/>")
        if (resourcesYml != null) {
            File(base, "src/main/resources/application.yml").apply {
                parentFile.mkdirs()
                writeText(resourcesYml)
            }
        }
        val pkgDir = File(base, "src/main/java/cn/song/jarlib/entity")
        pkgDir.mkdirs()
        File(pkgDir, "WmsInventoryProjEntity.java").writeText(source)
        val rootVf: VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(base)!!
        PsiTestUtil.addSourceRoot(myModule, rootVf)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return JavaPsiFacade.getInstance(project)
            .findClass("cn.song.jarlib.entity.WmsInventoryProjEntity", GlobalSearchScope.projectScope(project))
    }

    private companion object {
        /** component-path 命名配置（`application.yml` 形态）。 */
        private val COMPONENT_PATH_YML =
            "spring:\n  jpa:\n    hibernate:\n      naming:\n        implicit_naming_strategy: component-path\n"

        /** 兄弟模块里的**代码式**命名配置（模块档第 2 路会把范围放大时命中这一处）。 */
        private val SIBLING_CODE_STYLE_CONFIG = """
            package cn.song.sibling;

            import org.hibernate.boot.model.naming.ImplicitNamingStrategyComponentPathImpl;
            import java.util.Properties;

            public class SiblingNamingConfig {
                public Properties props() {
                    Properties props = new Properties();
                    props.put("hibernate.implicit_naming_strategy",
                            ImplicitNamingStrategyComponentPathImpl.class);
                    return props;
                }
            }
        """.trimIndent()

        /** 用户形态：值对象（WmsInventoryQty/WmsSku/WmsItemKey）只在依赖 jar 里。 */
        private val ENTITY_IN_JAR_TYPES = """
            package cn.song.jarlib.entity;

            import javax.persistence.Column;
            import javax.persistence.Embedded;
            import javax.persistence.Entity;
            import javax.persistence.Id;
            import javax.persistence.Table;

            @Entity
            @Table(name = "WMS_INVENTORY")
            public class WmsInventoryProjEntity {

                @Id
                private Long id;

                @Column(name = "warehouse_id")
                private String warehouseId;

                @Embedded
                protected WmsInventoryQty qty;

                @Embedded
                protected WmsSku sku;

                @Embedded
                protected WmsItemKey itemKey;
            }
        """.trimIndent()

        /** 对照组：同名字段但值对象同文件源码（javax 短名、内层零 @Column，与 jar 语料同形态）。 */
        private val ENTITY_ALL_SOURCE = """
            package cn.song.jarlib.entity;

            import javax.persistence.Column;
            import javax.persistence.Embeddable;
            import javax.persistence.Embedded;
            import javax.persistence.Entity;
            import javax.persistence.Id;
            import javax.persistence.Table;
            import java.io.Serializable;

            @Embeddable
            class QtyInSource implements Serializable {
                private Long baseQty;
            }

            @Embeddable
            class SkuInSource implements Serializable {
                private String inventoryStatus;
            }

            @Embeddable
            class ItemKeyInSource implements Serializable {
                @Embedded
                private LotInfoInSource lotInfo;

                @Embeddable
                static class LotInfoInSource implements Serializable {
                    private java.time.LocalDateTime receivedDate;
                }
            }

            @Entity
            @Table(name = "WMS_INVENTORY")
            public class WmsInventoryProjEntity {

                @Id
                private Long id;

                @Column(name = "warehouse_id")
                private String warehouseId;

                @Embedded
                protected QtyInSource qty;

                @Embedded
                protected SkuInSource sku;

                @Embedded
                protected ItemKeyInSource itemKey;
            }
        """.trimIndent()
    }
}
