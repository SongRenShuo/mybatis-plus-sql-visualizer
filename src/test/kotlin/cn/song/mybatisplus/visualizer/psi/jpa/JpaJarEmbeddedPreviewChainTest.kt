package cn.song.mybatisplus.visualizer.psi.jpa

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import org.junit.Assert.assertNotNull
import java.io.File
import java.nio.file.Files

/**
 * T-EmbeddedIdentify 回归护栏：**JAR/依赖模块实体的 @Embedded 全链预览**。
 *
 * 两个互补形态（外部报障「JAR 里的 @Embedded 不识别」20261026 收口后固化）：
 *  - `test探针_语料DAO全链预览`——**JAR 态**：挂载 demo 仓产出的 jpa-jar-model-lib-1.0.0.jar
 *    为库根（真实二进制类，锚点无模块根 → 工程级信号），语料 DAO 形态走 previewCustomDaoHql 全链；
 *  - `test源码形态lib模块走宿主级联端到端`——**workspace 态**：实体源码在 lib 模块（自带普通
 *    resources、无命名配置），命名判定走「实体模块 miss → 宿主模块」级联（T-EmbeddedHostCascade）。
 *
 * 前置缺陷背景：修复前该形态嵌入列丢 component-path 前缀（`base_qty` ≠ 真库 `qty_base_qty`），
 * 且既有测试锚点全在夹具源码/工程级扫描，覆盖不到本类两形态（复盘见排查计划 §七）。
 * Heavy 桶（全量分片执行）；夹具 jar 缺失时 JAR 态用例显式绿跳（与 JpaJarClassFileAnnotationTest 同惯例）。
 *
 * k2j 互操作（T-SyncK2JMaster136 B2 移植）：CustomDaoHqlInfo 为 Java 类双名访问器——
 * kind/hql 走无前缀访问器 kind()/hql()；ColumnInfo 的 get/is 前缀访问器由 Kotlin 属性语法自动映射。
 */
class JpaJarEmbeddedPreviewChainTest : HeavyPlatformTestCase() {

    private var fixtureJar: File? = null

    override fun setUp() {
        super.setUp()
        fixtureJar = locateFixtureJar()
        fixtureJar?.let { attachFixtureJar(it) }
    }

    private fun fixtureReady(): Boolean = fixtureJar != null

    /**
     * 夹具 jar 定位——统一走 [JpaJarFixture.locate]（T-JarFixtureCi）：`-Dmpv.w3.fixtureJar=` →
     * **仓内测试资源** `src/test/resources/fixtures/jpa-jar-model-lib-1.0.0.jar` → demo 仓 `target/` →
     * 本机 m2。仓内资源优先，CI 与本机才验同一份字节（CI 上后两处都不存在，以前这里返回 null 就绿跳）。
     */
    private fun locateFixtureJar(): File? = JpaJarFixture.locate()

    private fun attachFixtureJar(jar: File) {
        val staged = File(File(System.getProperty("java.io.tmpdir")), "tmp-embed-probe-${jar.length()}.jar")
        jar.copyTo(staged, overwrite = true)
        val jarVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(staged)
        assertNotNull(jarVf)
        val jarRootUrl = "jar://" + staged.absolutePath.replace('\\', '/') + "!/"
        com.intellij.openapi.roots.ModuleRootModificationUtil.addModuleLibrary(myModule, jarRootUrl)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun entityClass(): PsiClass? =
        JavaPsiFacade.getInstance(project).findClass(ENTITY_FQN, GlobalSearchScope.allScope(project))

    fun test探针_JAR实体的嵌入列展平读数() {
        if (!fixtureReady()) {
            println("[JarEmbedChain] SKIP 未找到夹具 jar")
            return
        }
        val clazz = entityClass()
        org.junit.Assert.assertNotNull("JAR 实体应可解析", clazz)
        // JPA 轨（与 resolveHqlTable 一致）——MP 轨不读 @Table，表名会退化为类名推断，不能当读数
        val table = cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver().resolve(clazz!!)
        println("[JarEmbedChain] entity=${clazz.qualifiedName} fromBinary=${clazz.containingFile?.virtualFile?.path?.contains(".jar")}")
        println("[JarEmbedChain] table=${table.tableName} columns=${table.columns.size}")
        table.columns.forEach {
            println(
                "PROBE-JAR>>> col field=${it.fieldName} column=${it.columnName} embedded=${it.isEmbedded} " +
                    "parent=${it.embeddedParent} path=${it.embeddedPath}",
            )
        }
        // JAR 形态契约：@Table 显式表名必须从二进制类读出；嵌入列展开 + embeddedPath 在场
        org.junit.Assert.assertEquals(
            "JAR 实体 @Table(name) 应读出真表名",
            "wms_inventory_jar_demo",
            table.tableName,
        )
        org.junit.Assert.assertTrue(
            "JAR 实体嵌入列应展平：${table.columns.joinToString { "${it.fieldName}→${it.columnName}" }}",
            table.columns.any { it.isEmbedded && it.embeddedPath != null },
        )
    }

    companion object {
        private const val ENTITY_FQN = "cn.song.jarlib.entity.WmsInventoryEntity"

        /** 源码形态夹具：与 jar 语料同字段（三嵌入、内层零 @Column），javax 短名注解（classpath 无 JPA API 同形态）。 */
        private val SOURCE_ENTITY = """
            package cn.song.jarlib.entity;

            import javax.persistence.Embeddable;
            import javax.persistence.Embedded;
            import javax.persistence.Entity;
            import javax.persistence.Id;
            import javax.persistence.Table;
            import java.io.Serializable;
            import java.time.LocalDateTime;

            @Embeddable
            class WmsInventoryQty implements Serializable {
                private Long baseQty;
            }

            @Embeddable
            class WmsSku implements Serializable {
                private String inventoryStatus;
            }

            @Embeddable
            class WmsItemKey implements Serializable {
                @Embedded
                private LotInfo lotInfo;

                @Embeddable
                static class LotInfo implements Serializable {
                    private LocalDateTime receivedDate;
                }
            }

            @Entity
            @Table(name = "wms_inventory_jar_demo")
            class WmsInventoryEntity implements Serializable {
                private Long id;
                private String warehouseId;
                @Embedded
                private WmsInventoryQty qty;
                @Embedded
                private WmsSku sku;
                @Embedded
                private WmsItemKey itemKey;
            }
        """.trimIndent()
    }

    /** workspace 形态复刻（用户实测档，T-EmbeddedHostCascade）：实体**源码**在 lib 模块（自带普通
     *  resources、无命名配置）、DAO 在宿主模块（component-path）——命名判定须「实体模块 miss →
     *  宿主模块」级联，列名带前缀。与 JAR 态 E2E（test探针_语料DAO全链预览）互补成对。 */
    fun test源码形态lib模块走宿主级联端到端() {
        val base = Files.createTempDirectory("jar-embed-src-").toFile()
        File(base, "lib-module/pom.xml").apply { parentFile.mkdirs(); writeText("<project/>") }
        File(base, "lib-module/src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText("server:\n  port: 0\n")
        }
        File(base, "lib-module/src/main/java/cn/song/jarlib/entity/WmsInventoryEntity.java").apply {
            parentFile.mkdirs()
            writeText(SOURCE_ENTITY)
        }
        val libRootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(File(base, "lib-module"))!!
        val hostRoot = File(base, "host-module")
        File(hostRoot, "pom.xml").apply { parentFile.mkdirs(); writeText("<project/>") }
        File(hostRoot, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText(
                "spring:\n  jpa:\n    hibernate:\n      naming:\n        implicit_naming_strategy: component-path\n",
            )
        }
        val hostRootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(hostRoot)!!
        com.intellij.testFramework.PsiTestUtil.addSourceRoot(myModule, libRootVf)
        com.intellij.testFramework.PsiTestUtil.addSourceRoot(myModule, hostRootVf)
        var callFileVf: com.intellij.openapi.vfs.VirtualFile? = null
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            val dir = VfsUtil.createDirectoryIfMissing(hostRootVf, "src/main/java")!!
            callFileVf = dir.createChildData(this, "WmsJarQueryService.java")
            VfsUtil.saveText(
                callFileVf!!,
                """
                import java.util.List;

                class WmsJarQueryService {
                    private Object wmsJarCommonDao;

                    public List<?> findAvailableJarInventory(String warehouseId, String inventoryStatus) {
                        String hql = "from WmsInventoryEntity inv "
                                + "where inv.warehouseId = :warehouseId "
                                + "and inv.sku.inventoryStatus = :inventoryStatus "
                                + "and inv.qty.baseQty > 0 "
                                + "and inv.itemKey.lotInfo.receivedDate is not null "
                                + "order by inv.id";
                        return wmsJarCommonDao.findByQueryMaxNum(hql,
                                new String[]{"warehouseId", "inventoryStatus"},
                                new Object[]{warehouseId, inventoryStatus}, 0, 10);
                    }
                }
                """.trimIndent(),
            )
        }
        com.intellij.testFramework.IndexingTestUtil.waitUntilIndexesAreReady(project)
        val callFile = PsiManager.getInstance(project).findFile(callFileVf!!)
                as com.intellij.psi.PsiJavaFile ?: error("DAO 调用点文件应可取 PSI")
        val psiCall = com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(
            callFile,
            com.intellij.psi.PsiMethodCallExpression::class.java,
        ).firstOrNull { it.methodExpression.referenceName == "findByQueryMaxNum" }
        org.junit.Assert.assertNotNull("夹具内应有 findByQueryMaxNum 调用", psiCall)
        val service = project.getService(cn.song.mybatisplus.visualizer.ui.SqlPreviewService::class.java)
        val result = com.intellij.openapi.application.ReadAction.compute<
            cn.song.mybatisplus.visualizer.model.PreviewResult?, RuntimeException> {
            service.previewCustomDaoHql(psiCall!!)
        }
        org.junit.Assert.assertNotNull("lib 源码 + 宿主 DAO 形态应可预览", result)
        org.junit.Assert.assertTrue(
            "表名应为真名: ${result?.sql}",
            result!!.sql.contains("wms_inventory_jar_demo"),
        )
        org.junit.Assert.assertTrue("嵌入列应带前缀: ${result.sql}", result.sql.contains("qty_base_qty"))
        org.junit.Assert.assertTrue("三层嵌套应带前缀: ${result.sql}", result.sql.contains("item_key_lot_info_received_date"))
        org.junit.Assert.assertFalse("不应出现丢前缀列: ${result.sql}", result.sql.contains("inv.base_qty"))
    }

    /** 端到端：语料 DAO 形态（EntityManager DAO + 拼接 HQL）走 previewCustomDaoHql 全链。 */
    fun test探针_语料DAO全链预览() {
        if (!fixtureReady()) {
            println("[JarEmbedChain] SKIP 未找到夹具 jar")
            return
        }
        // 宿主模块形态：pom.xml（探测模块标记）+ src/main/resources/application.yml（component-path）
        // + src/main/java 的 DAO 调用点——与 jar-model-demo 语料同构
        val hostRoot = Files.createTempDirectory("jar-embed-host-").toFile()
        File(hostRoot, "pom.xml").writeText("<project/>")
        File(hostRoot, "src/main/resources/application.yml").apply {
            parentFile.mkdirs()
            writeText(
                "spring:\n  jpa:\n    hibernate:\n      naming:\n        implicit_naming_strategy: component-path\n",
            )
        }
        val hostRootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(hostRoot)!!
        // 注册为模块源根：文件成为工程 PSI（contextModule / findFile 才可达）
        com.intellij.testFramework.PsiTestUtil.addSourceRoot(myModule, hostRootVf!!)
        var callFileVf: com.intellij.openapi.vfs.VirtualFile? = null
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            val dir = VfsUtil.createDirectoryIfMissing(hostRootVf, "src/main/java")
            println("[JarEmbedChain] dir=$dir")
            callFileVf = dir!!.createChildData(this, "WmsJarQueryService.java")
            VfsUtil.saveText(
                callFileVf!!,
                """
                import java.util.List;

                class WmsJarQueryService {
                    private Object wmsJarCommonDao;

                    public List<?> findAvailableJarInventory(String warehouseId, String inventoryStatus) {
                        String hql = "from WmsInventoryEntity inv "
                                + "where inv.warehouseId = :warehouseId "
                                + "and inv.sku.inventoryStatus = :inventoryStatus "
                                + "and inv.qty.baseQty > 0 "
                                + "and inv.itemKey.lotInfo.receivedDate is not null "
                                + "order by inv.id";
                        return wmsJarCommonDao.findByQueryMaxNum(
                                hql,
                                new String[]{"warehouseId", "inventoryStatus"},
                                new Object[]{warehouseId, inventoryStatus},
                                0,
                                10);
                    }
                }
                """.trimIndent(),
            )
        }
        val callFile = PsiManager.getInstance(project).findFile(
            callFileVf!!,
        ) as com.intellij.psi.PsiJavaFile ?: error("DAO 调用点文件应可取 PSI")
        com.intellij.testFramework.IndexingTestUtil.waitUntilIndexesAreReady(project)
        // 锚点取方法调用表达式（与 gutter navigate 同位）
        val psiCall = com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(
            callFile,
            com.intellij.psi.PsiMethodCallExpression::class.java,
        ).firstOrNull { it.methodExpression.referenceName == "findByQueryMaxNum" }
        org.junit.Assert.assertNotNull("夹具内应有 findByQueryMaxNum 调用", psiCall)
        val service = project.getService(cn.song.mybatisplus.visualizer.ui.SqlPreviewService::class.java)
        val locateInfo = cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator.locate(psiCall!!)
        println("[JarEmbedChain] locate=${locateInfo != null} kind=${locateInfo?.kind()} hql=${locateInfo?.hql()?.take(60)}")
        val result = com.intellij.openapi.application.ReadAction.compute<
            cn.song.mybatisplus.visualizer.model.PreviewResult?, RuntimeException> {
            service.previewCustomDaoHql(psiCall)
        }
        println("[JarEmbedChain] result=${result != null}")
        println("[JarEmbedChain] sql=${result?.sql}")
        println("[JarEmbedChain] tableName=${result?.tableName}")
        org.junit.Assert.assertNotNull("语料 DAO 形态应可预览", result)
        org.junit.Assert.assertTrue(
            "表名应为 @Table 真名: ${result?.sql}",
            result!!.sql.contains("wms_inventory_jar_demo"),
        )
        org.junit.Assert.assertTrue(
            "嵌入列应带 component-path 前缀: ${result.sql}",
            result.sql.contains("qty_base_qty") && result.sql.contains("item_key_lot_info_received_date"),
        )
    }

    // ==================================================================
    // P1/P2：用户明确问过的两形态——**预览面板产物**级别（不是解析级读数）
    //
    // 为什么补：本类既有三格只有一格（`test探针_JAR实体的嵌入列展平读数`）是
    // `JpaEntityResolver().resolve` 级读数，另两格虽然走 `previewCustomDaoHql`，但形态都是
    // 「实体整体在 jar / 实体整体在 lib 源码 + 值对象在源码」。用户问的另外两形态
    // （**子类在源码、父类在 jar** / **实体在源码、`@Embedded` 值对象在 jar**）此前只有
    // `resolve` 级读数（矩阵 E3、[EmbeddedValueObjectInJarTest]），`previewCustomDaoHql` /
    // `previewHql` 调用次数为 0 —— 等于「解析对了但预览面板产物没钉」。
    // 两格都照 `test探针_语料DAO全链预览` 的骨架：临时模块（pom.xml + application.yml）+
    // `src/main/java` 里的 DAO 调用点 + `previewCustomDaoHql`。
    // ==================================================================

    /**
     * **P1「子类在源码、父类在 jar」**：全链预览。
     *
     * 两处锚点，各自回答一半问题：
     *  1. `SrcChild`（用户原文形态：`@Entity @Table(name="SRC_CHILD_T")` 自带类级注解）——
     *     表名走 nearest-wins（子类赢），`box_no`/`base_qty` 必须来自 **jar 父类**的字段链与
     *     `@Embedded` 展平，`own_col` 来自子类自有字段。三个列名同现即证「父类在 jar 也不丢」。
     *  2. `SrcChildShell`（空壳子类：只有 `@Entity`，**没有** `@Table`）——表名只能从 **jar 父类**
     *     的 `@Table(name="WMS_INVENTORY")` 沿链读。这条断言是 [EntityClassMetaChain] 类级注解
     *     链读的**判别性读数**：把链读临时改回「只读本类」，它会退化成按子类名推断（`src_child_shell`）
     *     而红（反向验证 ①）。
     *
     * 命名档固定为 NONE（模块有普通 resources、无命名配置）→ 嵌入列不带段前缀（`base_qty` 而非
     * `qty_base_qty`），与 P2 的 component-path 档形成对照。
     */
    fun testP1_子类在源码父类在jar_全链预览() {
        if (!fixtureReady()) {
            println("[JarEmbedChain][P1] SKIP 未找到夹具 jar")
            return
        }
        resetNamingStateForCell()
        // 模块：pom.xml（模块标记）+ 普通 resources（无命名配置 ⇒ 判定档锁定在本模块 = NONE）
        val moduleRootVf = stageModule(
            root = Files.createTempDirectory("jar-embed-p1-").toFile(),
            resourcesYml = "server:\n  port: 0\n",
            javaFiles = mapOf(
                "src/main/java/cn/song/srcentity/SrcChild.java" to P1P2Fixtures.SRC_CHILD_OWN_TABLE,
                "src/main/java/cn/song/srcentity/SrcChildShell.java" to P1P2Fixtures.SRC_CHILD_SHELL,
            ),
        )
        val callFile = writeCallSite(moduleRootVf, "SrcChildQueryService.java", P1P2Fixtures.P1_DAO_SOURCE)

        // 形态取证：父类必须解析成**二进制 PSI**（在 jar 里），否则这两格退化成「父子同在源码」
        val shellClass = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.srcentity.SrcChildShell", GlobalSearchScope.allScope(project))
        org.junit.Assert.assertNotNull("源码侧子类应可解析", shellClass)
        val superPath = shellClass!!.superClass?.containingFile?.virtualFile?.path
        println("[JarEmbedChain][P1] shell=${shellClass.qualifiedName} superClass=${shellClass.superClass?.qualifiedName} path=$superPath")
        org.junit.Assert.assertTrue("父类应来自 jar（实际：$superPath）", superPath?.contains(".jar") == true)

        // 1) 子类自带 @Table（nearest-wins）
        val own = previewOfCall(callFile, "findByOwnTable")
        println("[JarEmbedChain][P1-own] tableName=${own.tableName}")
        println("[JarEmbedChain][P1-own] sql=${own.sql}")
        org.junit.Assert.assertTrue(
            "表名应取子类自身 @Table（SQL: ${own.sql}）",
            own.sql.uppercase().contains("FROM SRC_CHILD_T"),
        )
        org.junit.Assert.assertEquals("预览表名应为 SRC_CHILD_T", "SRC_CHILD_T", own.tableName)
        org.junit.Assert.assertTrue("子类自有列应出现（SQL: ${own.sql}）", own.sql.contains("own_col"))
        org.junit.Assert.assertTrue("jar 父类 @Column 列应沿链出现（SQL: ${own.sql}）", own.sql.contains("box_no"))
        org.junit.Assert.assertTrue(
            "jar 父类 @Embedded 应展平为 base_qty（SQL: ${own.sql}）",
            own.sql.contains("base_qty"),
        )
        org.junit.Assert.assertFalse(
            "命名档为 NONE，不应出现 component-path 前缀列（SQL: ${own.sql}）",
            own.sql.contains("qty_base_qty"),
        )

        // 2) 空壳子类：表名只能从 jar 父类的 @Table 沿链读
        val shell = previewOfCall(callFile, "findByShell")
        println("[JarEmbedChain][P1-shell] tableName=${shell.tableName}")
        println("[JarEmbedChain][P1-shell] sql=${shell.sql}")
        org.junit.Assert.assertTrue(
            "jar 父类的 @Table(name) 应沿链读出（SQL: ${shell.sql}）",
            shell.sql.uppercase().contains("FROM WMS_INVENTORY"),
        )
        org.junit.Assert.assertEquals("预览表名应沿链取到 WMS_INVENTORY", "WMS_INVENTORY", shell.tableName)
        org.junit.Assert.assertTrue(
            "jar 父类字段与嵌入展平应同在（SQL: ${shell.sql}）",
            shell.sql.contains("box_no") && shell.sql.contains("base_qty"),
        )
    }

    /**
     * **P2「实体在源码、`@Embedded` 值对象在 jar」**：全链预览 + component-path 段前缀。
     *
     * 实体 `SrcVoEntity` 在 lib 模块（自带普通 resources、无命名配置），`@Embedded` 类型
     * `cn.song.jarlib.entity.WmsInventoryQty`（`@Embeddable`，字段 `baseQty`）只在依赖 jar 里；
     * 命名策略 `component-path` 配在宿主模块（DAO 调用点所在模块）→ 走「实体模块 miss → 宿主模块」
     * 级联。断言预览 SQL 里表名真名 + **`qty_base_qty`**（jar 内 `@Embeddable` 展平 + 段前缀）。
     *
     * 这是用户报障形态的直接对照：判定掉档时这里会出 `base_qty`（反向验证 ②：把宿主
     * `application.yml` 的 component-path 那行去掉，本用例恰红 1 例）。
     */
    fun testP2_实体在源码嵌入值对象在jar_全链预览() {
        if (!fixtureReady()) {
            println("[JarEmbedChain][P2] SKIP 未找到夹具 jar")
            return
        }
        resetNamingStateForCell()
        val base = Files.createTempDirectory("jar-embed-p2-").toFile()
        // lib 模块：实体源码 + 自己的普通 resources（无命名配置）
        stageModule(
            root = File(base, "lib-module"),
            resourcesYml = "server:\n  port: 0\n",
            javaFiles = mapOf("src/main/java/cn/song/srcvo/SrcVoEntity.java" to P1P2Fixtures.SRC_VO_ENTITY),
        )
        // 宿主模块：只有命名配置（component-path）+ DAO 调用点
        val hostRootVf = stageModule(
            root = File(base, "host-module"),
            resourcesYml = P1P2Fixtures.COMPONENT_PATH_YML,
            javaFiles = emptyMap(),
        )
        val callFile = writeCallSite(hostRootVf, "SrcVoQueryService.java", P1P2Fixtures.P2_DAO_SOURCE)

        val entityClass = JavaPsiFacade.getInstance(project)
            .findClass("cn.song.srcvo.SrcVoEntity", GlobalSearchScope.allScope(project))
        org.junit.Assert.assertNotNull("lib 模块源码实体应可解析", entityClass)
        val embeddedType = entityClass!!.fields.firstOrNull { it.name == "qty" }?.type?.canonicalText
        println("[JarEmbedChain][P2] entity=${entityClass.qualifiedName} qtyType=$embeddedType")
        org.junit.Assert.assertEquals(
            "值对象类型应指向 jar 里的 @Embeddable",
            "cn.song.jarlib.entity.WmsInventoryQty",
            embeddedType,
        )

        val result = previewOfCall(callFile, "findPositiveQty")
        println("[JarEmbedChain][P2] tableName=${result.tableName}")
        println("[JarEmbedChain][P2] sql=${result.sql}")
        org.junit.Assert.assertTrue(
            "表名应取实体自身 @Table（SQL: ${result.sql}）",
            result.sql.uppercase().contains("FROM SRC_VO_T"),
        )
        org.junit.Assert.assertEquals("预览表名应为 SRC_VO_T", "SRC_VO_T", result.tableName)
        org.junit.Assert.assertTrue(
            "jar 内 @Embeddable 应展平并带 component-path 段前缀 qty_base_qty（SQL: ${result.sql}）",
            result.sql.contains("qty_base_qty"),
        )
        org.junit.Assert.assertFalse(
            "不应退化成丢前缀的 base_qty（SQL: ${result.sql}）",
            Regex("(?<!qty_)base_qty").containsMatchIn(result.sql),
        )
    }

    // ------------------------------------------------------------------
    // P1/P2 的夹具与装置（复用 `test探针_语料DAO全链预览` 的同一套骨架）
    // ------------------------------------------------------------------

    /**
     * 每格开跑前把三处全局态清干净：设置项（O-97，`PluginSettings` 是 application 级单例）、
     * 命名探测缓存（键含项目基路径 + 模块资源目录，按 [HibernateNamingConfigProbe.clearCacheForTest] 惯例清）、
     * 实体解析缓存（同一 module 上多加/改源根后必须失效）。
     */
    private fun resetNamingStateForCell() {
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        HibernateNamingConfigProbe.clearCacheForTest()
        JpaEntityResolver.clearCache()
    }

    /**
     * 建一个**临时模块源根**（`pom.xml` 模块标记 + 可选 `src/main/resources/application.yml` +
     * 若干 `src/main/java` 源码），注册成模块源根并等索引就绪，返回源根（调用点文件在其下创建）。
     *
     * 源码在注册**之前**用普通文件写落（与 [JpaInheritanceMatrixJarTest]、
     * [EmbeddedValueObjectInJarTest] 同一口径）；只有需要**事后**落盘的 DAO 调用点才走
     * `WriteCommandAction`（见 [writeCallSite]）。
     */
    private fun stageModule(
        root: File,
        resourcesYml: String?,
        javaFiles: Map<String, String>,
    ): com.intellij.openapi.vfs.VirtualFile {
        File(root, "pom.xml").apply { parentFile.mkdirs(); writeText("<project/>") }
        if (resourcesYml != null) {
            File(root, "src/main/resources/application.yml").apply {
                parentFile.mkdirs()
                writeText(resourcesYml)
            }
        }
        javaFiles.forEach { (relPath, text) ->
            File(root, relPath).apply { parentFile.mkdirs(); writeText(text) }
        }
        File(root, "src/main/java").mkdirs()
        val rootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)
        org.junit.Assert.assertNotNull("临时源根应可刷新：${root.absolutePath}", rootVf)
        com.intellij.testFramework.PsiTestUtil.addSourceRoot(myModule, rootVf!!)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return rootVf
    }

    /** 在已注册的源根下用 `WriteCommandAction` 落 DAO 调用点文件，返回其 PSI（Java 文件）。 */
    private fun writeCallSite(
        rootVf: com.intellij.openapi.vfs.VirtualFile,
        fileName: String,
        source: String,
    ): com.intellij.psi.PsiJavaFile {
        var callFileVf: com.intellij.openapi.vfs.VirtualFile? = null
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            val dir = VfsUtil.createDirectoryIfMissing(rootVf, "src/main/java")!!
            callFileVf = dir.createChildData(this, fileName)
            VfsUtil.saveText(callFileVf!!, source)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return PsiManager.getInstance(project).findFile(callFileVf!!) as com.intellij.psi.PsiJavaFile
            ?: error("DAO 调用点文件应可取 PSI：$fileName")
    }

    /**
     * 取调用点文件里**指定方法内**的 `findByQuery(...)` 调用并走全链预览
     * （`previewCustomDaoHql`——与 gutter 点击同一入口）。
     */
    private fun previewOfCall(
        callFile: com.intellij.psi.PsiJavaFile,
        hostMethodName: String,
    ): cn.song.mybatisplus.visualizer.model.PreviewResult {
        val psiCall = com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(
            callFile,
            com.intellij.psi.PsiMethodCallExpression::class.java,
        ).firstOrNull {
            it.methodExpression.referenceName == "findByQuery" &&
                com.intellij.psi.util.PsiTreeUtil.getParentOfType(it, com.intellij.psi.PsiMethod::class.java)?.name ==
                hostMethodName
        }
        org.junit.Assert.assertNotNull("夹具方法 $hostMethodName 内应有 findByQuery 调用", psiCall)
        val service = project.getService(cn.song.mybatisplus.visualizer.ui.SqlPreviewService::class.java)
        val locateInfo = cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator.locate(psiCall!!)
        println("[JarEmbedChain][$hostMethodName] locate=${locateInfo != null} kind=${locateInfo?.kind()} hql=${locateInfo?.hql()}")
        val result = com.intellij.openapi.application.ReadAction.compute<
            cn.song.mybatisplus.visualizer.model.PreviewResult?, RuntimeException> {
            service.previewCustomDaoHql(psiCall)
        }
        return result ?: error("全链预览应产出结果：$hostMethodName")
    }

    /**
     * P1/P2 的夹具语料（嵌套对象而非第二个 companion——本类已有 companion）。
     *
     * 两个形态都**只挂仓内夹具 jar**
     * （`src/test/resources/fixtures/jpa-jar-model-lib-1.0.0.jar`，由 [setUp] 的
     * [attachFixtureJar] 挂成库根），源码侧只用临时源根里的内联 .java：
     *  - P1 父类侧：`cn.song.jarlib.entity.WmsInventoryBaseEntity`（`@Entity` +
     *    `@Table(name="WMS_INVENTORY")` + `@Id id` + `@Column(name="box_no")` + `@Embedded qty`）；
     *  - P2 值对象侧：`cn.song.jarlib.entity.WmsInventoryQty`（`@Embeddable`，字段 `baseQty`）。
     */
    private object P1P2Fixtures {
        /** P2 的宿主模块命名配置（component-path；与既有两格同一份字符串形态）。 */
        const val COMPONENT_PATH_YML =
            "spring:\n  jpa:\n    hibernate:\n      naming:\n        implicit_naming_strategy: component-path\n"

        /** P1-①：用户原文形态——源码侧子类**自带** `@Table`（nearest-wins 生效），父类在 jar。 */
        val SRC_CHILD_OWN_TABLE = """
            package cn.song.srcentity;

            import javax.persistence.Column;
            import javax.persistence.Entity;
            import javax.persistence.Table;

            /** P1 夹具①：子类自带类级注解，父类（jar 内）的 @Table 被 nearest-wins 覆盖。 */
            @Entity
            @Table(name = "SRC_CHILD_T")
            public class SrcChild extends cn.song.jarlib.entity.WmsInventoryBaseEntity {

                @Column(name = "own_col", length = 32)
                private String ownCol;
            }
        """.trimIndent()

        /**
         * P1-②：**空壳**子类——只有 `@Entity`，没有 `@Table`，也没有任何字段。
         *
         * 表名只能从 jar 父类的 `@Table(name="WMS_INVENTORY")` 沿链读；列全部来自父类字段链
         * （`id`/`box_no`/`@Embedded qty` → `base_qty`）。这是 [EntityClassMetaChain] 类级注解
         * 链读的判别性读数（反向验证 ① 的靶子）。
         */
        val SRC_CHILD_SHELL = """
            package cn.song.srcentity;

            import javax.persistence.Entity;

            /** P1 夹具②：空壳子类，类级注解与字段全在 jar 父类。 */
            @Entity
            public class SrcChildShell extends cn.song.jarlib.entity.WmsInventoryBaseEntity {
            }
        """.trimIndent()

        /** P1 的 DAO 调用点：两个方法各一枚 HQL（与 `test探针_语料DAO全链预览` 同构的拼接形态）。 */
        val P1_DAO_SOURCE = """
            import java.util.List;

            class SrcChildQueryService {
                private Object srcChildCommonDao;

                /** ① 子类自带 @Table，父类在 jar：字段链 + 嵌入展平必须跨到二进制 PSI。 */
                public List<?> findByOwnTable(String boxNo) {
                    String hql = "from SrcChild c "
                            + "where c.boxNo = :boxNo "
                            + "and c.qty.baseQty > 0";
                    return srcChildCommonDao.findByQuery(hql, "boxNo", boxNo);
                }

                /** ② 空壳子类：表名与字段全在 jar 父类。 */
                public List<?> findByShell(String boxNo) {
                    String hql = "from SrcChildShell c "
                            + "where c.boxNo = :boxNo "
                            + "and c.qty.baseQty > 0";
                    return srcChildCommonDao.findByQuery(hql, "boxNo", boxNo);
                }
            }
        """.trimIndent()

        /** P2 的源码实体：`@Embedded` 类型整个落在依赖 jar 里（工程内无源码）。 */
        val SRC_VO_ENTITY = """
            package cn.song.srcvo;

            import javax.persistence.Embedded;
            import javax.persistence.Entity;
            import javax.persistence.Id;
            import javax.persistence.Table;

            /** P2 夹具：实体在源码，@Embedded 值对象 WmsInventoryQty 只在 jar 里。 */
            @Entity
            @Table(name = "SRC_VO_T")
            public class SrcVoEntity {

                @Id
                private Long id;

                @Embedded
                private cn.song.jarlib.entity.WmsInventoryQty qty;
            }
        """.trimIndent()

        /** P2 的 DAO 调用点（宿主模块）。 */
        val P2_DAO_SOURCE = """
            import java.util.List;

            class SrcVoQueryService {
                private Object srcVoCommonDao;

                public List<?> findPositiveQty() {
                    String hql = "from SrcVoEntity e where e.qty.baseQty > 0";
                    return srcVoCommonDao.findByQuery(hql);
                }
            }
        """.trimIndent()
    }
}
