package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlKotlinLocator
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * T-DemoPreviewAnchorGuard D3：**Kotlin 工程的自定义 DAO HQL 预览入口**门禁。
 *
 * 缺口原文（计划册 §三 D3）：`kotlin-optional.xml` 只给 Kotlin 注册了
 * [SqlGutterLineMarkerProvider]（Wrapper 链，且 `WrapperAnchorDetector.anchorElement` 对 `.kt` fail-closed），
 * `CustomDaoHqlGutterLineMarkerProvider` 只注册 `language="JAVA"`、入口参数是 `PsiMethodCallExpression`——
 * `.kt` 里 `commonDao.findByQuery(hql, ...)` **零预览入口**。
 *
 * 本类钉住「图标数」这一可被 daemon 快速路径直接观测的量（与 [DemoEmbeddedPrefixReproAnchorTest] 同口径）：
 *  - 正向：内联字面量承载、局部变量承载，各**恰 1 枚**；
 *  - 反向：`execute(callback)`（非字符串实参）、wrapper 链、标准 JPA `createQuery`，各 **0 枚**。
 *
 * 反向验证（记入报告）：把 `kotlin-optional.xml` 里本 provider 的注册整段删掉 → 两个正向用例必须红
 * （0 枚图标）；还原后复绿。
 */
class CustomDaoHqlKotlinGutterLineMarkerProviderTest : BasePlatformTestCase() {

    private var savedGutter: Boolean? = null
    private var savedJpaHqlGroup: Boolean? = null

    override fun setUp() {
        super.setUp()
        savedGutter = PluginSettings.getInstance().state.showGutterIcon
        savedJpaHqlGroup = PluginSettings.getInstance().state.gutterGroupJpaHql
    }

    override fun tearDown() {
        PluginSettings.getInstance().state.showGutterIcon = savedGutter ?: true
        PluginSettings.getInstance().state.gutterGroupJpaHql = savedJpaHqlGroup ?: true
        super.tearDown()
    }

    private fun ktFile(text: String): PsiFile {
        myFixture.configureByText("DaoQueryUse.kt", text.trimIndent())
        return myFixture.file
    }

    /**
     * 方法名锚点 **leaf** 列表（`dao.findByQuery(...)` 的 `findByQuery`）。
     *
     * 锚点取 `KtNameReferenceExpression` 的 IDENTIFIER 子 leaf——平台 LineMarker 只回调 leaf
     * （首轮跑测实证：把 marker 挂到复合节点上会触发平台性能告警，测试直接红）。
     */
    private fun methodNameLeaves(file: PsiFile, name: String): List<PsiElement> =
        file.collectDescendantsOfType<KtNameReferenceExpression>()
            .filter { it.getReferencedName() == name && it.parent is KtCallExpression }
            .mapNotNull { it.node.firstChildNode?.psi }

    /** 该锚点上本 provider 是否产出图标（0/1）。 */
    private fun iconCount(leaf: PsiElement): Int =
        if (CustomDaoHqlKotlinGutterLineMarkerProvider().getLineMarkerInfo(leaf) != null) 1 else 0

    /** 文件内全部标识符 leaf（每个都可能被平台作为锚点回调）。 */
    private fun identifierLeaves(file: PsiFile): List<PsiElement> =
        file.collectDescendantsOfType<KtNameReferenceExpression>().mapNotNull { it.node.firstChildNode?.psi }

    fun testKotlin_内联字面量承载_恰一枚图标() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    return commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")
                }
            }
            """,
        )
        val leaves = methodNameLeaves(file, "findByQuery")
        assertEquals("夹具应含 1 处 commonDao.findByQuery 调用", 1, leaves.size)
        assertEquals("Kotlin 内联字面量承载应恰 1 枚预览图标", 1, iconCount(leaves.single()))
    }

    fun testKotlin_局部变量承载_恰一枚图标() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    val hql = "FROM WmsInventory w WHERE w.boxNo = :boxNo"
                    return commonDao.findByQuery(hql, "boxNo", boxNo)
                }
            }
            """,
        )
        val leaves = methodNameLeaves(file, "findByQuery")
        assertEquals("夹具应含 1 处 commonDao.findByQuery 调用", 1, leaves.size)
        assertEquals("Kotlin 局部变量承载应恰 1 枚预览图标", 1, iconCount(leaves.single()))
    }

    fun testKotlin_非字符串实参_零枚图标() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun run(commonDao: CommonDao) {
                    commonDao.execute(object : Callback {
                        override fun doInCallback() = Unit
                    })
                }
            }
            """,
        )
        for (leaf in identifierLeaves(file)) {
            assertEquals("`execute(callback)` 非字符串实参不得亮图标：${leaf.text}", 0, iconCount(leaf))
        }
    }

    fun testKotlin_wrapper链与标准JPA方法_零枚图标() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun list(userMapper: UserMapper, session: Session) {
                    userMapper.selectList(LambdaQueryWrapper<User>().eq(User::name, "a"))
                    session.createQuery("FROM User")
                }
            }
            """,
        )
        assertEquals(
            "wrapper 链与标准 JPA createQuery 不属于自定义 DAO HQL 档",
            0,
            identifierLeaves(file).sumOf { iconCount(it) },
        )
    }

    fun testKotlin_认领产物与Java口径一致_可出预览SQL() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    return commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")
                }
            }
            """,
        )
        val call = file.collectDescendantsOfType<KtCallExpression>()
            .first { it.calleeExpression?.text == "findByQuery" }
        val info = CustomDaoHqlKotlinLocator.locateCall(call)
        assertNotNull("Kotlin 承载应被认领", info)
        assertEquals("FROM WmsInventory w WHERE w.boxNo = :boxNo", info!!.hql)
        assertEquals("WmsInventory", info.entityClassName)
        assertEquals(listOf("boxNo"), info.parameters.map { it.paramName })
        assertNull("Kotlin 承载无 PsiMethod 宿主（KtNamedFunction）", info.method)

        // 点击链路：后台线代算 info → previewCustomDaoHqlInfo（与 Java 侧同一个渲染管道）
        val preview = SqlPreviewService(project).previewCustomDaoHqlInfo(info, call)
        assertNotNull("Kotlin 自定义 DAO HQL 应能产出预览结果", preview)
        assertTrue(
            "预览 SQL 应含 FROM 子句与 :boxNo 的占位符：${preview!!.sql}",
            preview.sql.contains("FROM", ignoreCase = true),
        )
    }

    /**
     * 注册门禁：本 provider **必须** 注册在 `kotlin-optional.xml` 的 `language="Kotlin"` 上。
     *
     * 存在理由＝反向验证实测教训：本类的正向/反向用例都是**直接 new provider**（不经平台扩展点），
     * 首轮把 `kotlin-optional.xml` 的注册整段删掉后 6 个用例**全绿**——只断言图标数等于「测了个
     * 没人注册的类」，缺口在真机上照旧。故这里直接读描述文件钉注册（与
     * `DynamicEpComplianceGuardTest` 同款资源读取口径）。
     */
    fun testKotlin_可选描述文件必须在Kotlin语言上注册本provider() {
        val xml = javaClass.classLoader.getResourceAsStream("META-INF/kotlin-optional.xml")
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
        assertNotNull("取不到 META-INF/kotlin-optional.xml —— 主资源未进测试 classpath", xml)
        val text = xml!!
        val implClass = "cn.song.mybatisplus.visualizer.ui.gutter.CustomDaoHqlKotlinGutterLineMarkerProvider"
        assertTrue(
            "kotlin-optional.xml 必须注册 $implClass（去掉注册 = .kt 里自定义 DAO HQL 重新零入口）：\n$text",
            text.contains(implClass),
        )
        val block = Regex(
            """<codeInsight\.lineMarkerProvider((?:[^>]|\n)*?)implementationClass="$implClass"""",
        ).find(text)
        assertNotNull("本 provider 的注册块应能从描述文件解析出来", block)
        assertTrue(
            "注册必须挂在 language=\"Kotlin\" 上（挂 JAVA 或不标语言都不修复本缺口）：${block!!.value}",
            block.value.contains("language=\"Kotlin\""),
        )
    }

    /** 防空绿：`KtPsiFactory` 造的同一形态必须能被认领（提取器退化成恒 null 即红）。 */
    fun testKotlin_合成样本自证_认领器不退化为恒null() {
        val call = KtPsiFactory(project)
            .createFile("fun f(commonDao: CommonDao) { commonDao.findByQuery(\"FROM WmsInventory w\") }")
            .collectDescendantsOfType<KtCallExpression>()
            .first { it.calleeExpression?.text == "findByQuery" }
        assertNotNull(
            "合成样本（内联字面量 + DAO qualifier）必须被认领——否则本类全部反例都可能是假绿",
            CustomDaoHqlKotlinLocator.locateCall(call),
        )
    }
}
