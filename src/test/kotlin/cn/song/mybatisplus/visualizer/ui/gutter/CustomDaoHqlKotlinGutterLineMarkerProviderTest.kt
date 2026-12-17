/**
 * k2j 适配注（T-SyncK2JMaster182 车道C 测试缺口收口）：
 * **依赖 laneB（psi）待合并类** `cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlKotlinLocator`
 * （.sync182-laneB-files.txt 第 12 行在册、psiB 波1 未落；见 .wt-laneC LANE-REPORT §五）。
 * 并入前本类编译红为**预期态**；生产 `CustomDaoHqlKotlinGutterLineMarkerProvider`（C2 已落）同依赖。
 */
package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlKotlinLocator
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.kotlin.psi.KtLambdaExpression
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
        if (CustomDaoHqlKotlinGutterLineMarkerProvider.INSTANCE.getLineMarkerInfo(leaf) != null) 1 else 0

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
     * 注册门禁：本 provider **必须** 注册在 `kotlin-optional.xml` 的 `language="kotlin"`（小写 k）上。
     *
     * 存在理由＝反向验证实测教训：本类的正向/反向用例都是**直接 new provider**（不经平台扩展点），
     * 首轮把 `kotlin-optional.xml` 的注册整段删掉后 6 个用例**全绿**——只断言图标数等于「测了个
     * 没人注册的类」，缺口在真机上照旧。
     *
     * T-LineMarkerRegistrationGuard：读资源/剥注释/按 `implementationClass` 定位注册块那段逻辑已收敛到
     * [LineMarkerRegistrationCensus]（22 行的表驱动主门禁见 [LineMarkerProviderRegistrationTest]），
     * 本用例只保留「本 provider 必须挂在小写 kotlin 上」这一条特化断言，避免两份实现各自漂移。
     */
    fun testKotlin_可选描述文件必须在Kotlin语言上注册本provider() {
        val implClass = "cn.song.mybatisplus.visualizer.ui.gutter.CustomDaoHqlKotlinGutterLineMarkerProvider"
        val problems = LineMarkerRegistrationCensus.problems("META-INF/kotlin-optional.xml", implClass, "kotlin")
        assertTrue(
            "kotlin-optional.xml 必须把 $implClass 注册在 language=\"kotlin\"（小写 k，真机语言 ID）上" +
                "（写成大写 Kotlin = 真机零图标；去掉注册 = .kt 里自定义 DAO HQL 重新零入口）：\n  " +
                problems.joinToString("\n  "),
            problems.isEmpty(),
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

    /**
     * T-KotlinGutterIconClick：真机 beta.3 的「hover 出图标、点击静默」最小复现。
     *
     * hover 锚点仍取平台回调的 IDENTIFIER leaf，先断言 provider 能产出 marker；再把 navigate 可能收到的
     * 四种 PSI 形态（leaf / 方法名引用 / 调用表达式 / 首参字符串内部）逐一喂给 navigate 侧归一函数，
     * 要求全部归位到同一个 [KtCallExpression] 且能产出预览 info。
     */
    fun testKotlin_navigate锚点四形态_均归位到同一调用并可预览() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    return commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")
                }
            }
            """,
        )
        val leaf = methodNameLeaves(file, "findByQuery").single()
        val marker = CustomDaoHqlKotlinGutterLineMarkerProvider.INSTANCE.getLineMarkerInfo(leaf)
        assertNotNull("hover 锚点必须照常产出图标（真机 tooltip 正常）", marker)

        val call = file.collectDescendantsOfType<KtCallExpression>()
            .first { it.calleeExpression?.text == "findByQuery" }
        val ref = call.calleeExpression as KtNameReferenceExpression
        val hqlLeaf = call.valueArguments.first().getArgumentExpression()!!.node.firstChildNode!!.psi
        val shapes = listOf(
            "IDENTIFIER leaf（hover 同形态）" to leaf,
            "KtNameReferenceExpression" to ref,
            "KtCallExpression" to call,
            "首参字符串 leaf（向上归位）" to hqlLeaf,
        )
        for ((label, shape) in shapes) {
            val normalized = CustomDaoHqlKotlinGutterLineMarkerProvider.callExpressionForNavigation(shape)
            assertSame("$label 必须归位到同一调用，不能静默 return", call, normalized)

            val info = CustomDaoHqlKotlinLocator.locateCall(normalized!!)
            assertNotNull("$label 归位后必须能被既有 locateCall 认领", info)
            assertEquals("FROM WmsInventory w WHERE w.boxNo = :boxNo", info!!.hql)
            assertEquals(listOf("boxNo"), info.parameters.map { it.paramName })
            val preview = SqlPreviewService(project).previewCustomDaoHqlInfo(info, normalized)
            assertNotNull("$label 归位后必须能产出预览结果", preview)
        }
    }

    /** 归一不得放宽认领口径：非 HQL 调用与 lambda 实参的所有形态都必须落空。 */
    fun testKotlin_navigate反例_非HQL调用与lambda实参零认领() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun run(commonDao: CommonDao, helper: Helper) {
                    helper.doWork("FROM WmsInventory w")
                    commonDao.findByQuery({ "FROM WmsInventory w" })
                }
            }
            """,
        )
        val shapes = file.collectDescendantsOfType<KtCallExpression>().flatMap { call ->
            val ref = call.calleeExpression as? KtNameReferenceExpression
            val calleeLeaf = ref?.node?.firstChildNode?.psi
            val lambdaLeaf = (call.valueArguments.firstOrNull()?.getArgumentExpression() as? KtLambdaExpression)
                ?.node?.firstChildNode?.psi
            listOfNotNull(calleeLeaf, ref, call, lambdaLeaf)
        }
        assertTrue("反例夹具应覆盖两种调用的全部形态", shapes.size >= 6)
        for (shape in shapes) {
            assertNull(
                "非 HQL 调用 / lambda 实参不得被 navigate 归一认领：${shape.text}",
                CustomDaoHqlKotlinGutterLineMarkerProvider.callExpressionForNavigation(shape),
            )
        }
        assertTrue(
            "lambda 实参形态必须真的进入反例集合（防空绿）",
            file.collectDescendantsOfType<KtLambdaExpression>().isNotEmpty(),
        )
    }

    /**
     * T-KotlinGutterPointerInvalid：钉住平台 `NavigateAction.actionPerformed` 调 handler 的**全部前置条件**。
     *
     * 平台源码（243 `com/intellij/codeInsight/daemon/NavigateAction.java`）：
     * ```
     * if (myInfo.getNavigationHandler() != null) {
     *   T element = myInfo.getElement();
     *   if (element == null || !element.isValid()) return;   // ← 任一不成立就静默 return
     *   myInfo.getNavigationHandler().navigate(mouseEvent, element);
     * }
     * ```
     * 以及 `LineMarkerInfo.getClickAction()` 在构造时 `navHandler != null` 才会 new 出 `NavigateAction`。
     *
     * 本用例把这三项（handler 非 null / clickAction 非 null / element 有效）一次性断言死：
     * 任意一项退化，「图标能画、点击无反应」就会重现，且平台零日志零异常。
     */
    fun testKotlin_点击前置条件_handler与clickAction与有效锚点三者齐备() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    return commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")
                }
            }
            """,
        )
        val leaf = methodNameLeaves(file, "findByQuery").single()
        val marker = CustomDaoHqlKotlinGutterLineMarkerProvider.INSTANCE.getLineMarkerInfo(leaf)
        assertNotNull("前置：该 leaf 必须被认领出图标", marker)

        // 条件 1：navHandler 非 null（否则 myNavigateAction 压根不会被创建）
        assertNotNull("LineMarkerInfo.navigationHandler 必须非 null", marker!!.navigationHandler)

        // 条件 2：clickAction 非 null（GutterIconRenderer.getClickAction 返回 myInfo.myNavigateAction）
        val renderer = marker.createGutterRenderer()
        assertNotNull("createGutterRenderer 必须非 null", renderer)
        assertNotNull(
            "GutterIconRenderer.clickAction 必须非 null，否则平台点击找不到可执行动作",
            renderer!!.clickAction,
        )

        // 条件 3：getElement() 非 null 且 isValid（NavigateAction 的第二道门）
        val element = marker.element
        assertNotNull("LineMarkerInfo.element 必须能解析出 PSI", element)
        assertTrue("LineMarkerInfo.element 必须 isValid", element!!.isValid)
    }

    /**
     * 对照：同一 `findByQuery` leaf 上，`SqlGutterLineMarkerProvider`（Wrapper 链，注册在 kotlin 上）
     * 不得抢在本 provider 之前产出图标——否则用户点的是它的图标，handler 天然不是我们的。
     *
     * 这条是「真机图标归属」的门禁：同类图标共存时，谁认领谁负责点击。
     */
    fun testKotlin_同锚点图标归属_本provider认领且Wrapper链不认领() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    return commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")
                }
            }
            """,
        )
        val leaf = methodNameLeaves(file, "findByQuery").single()
        assertNotNull(
            "CustomDaoHql Kotlin provider 必须认领该 leaf",
            CustomDaoHqlKotlinGutterLineMarkerProvider.INSTANCE.getLineMarkerInfo(leaf),
        )
        assertNull(
            "SqlGutter(Wrapter 链) provider 不得在同一 leaf 也产出图标（否则图标归属混淆）",
            SqlGutterLineMarkerProvider().getLineMarkerInfo(leaf),
        )
    }

    /**
     * T-EntityNameAmbiguityQuickFix：**完整类名（FQN）形式的实体名同样要能认领出图标**。
     *
     * 真机 20261205 踩到：P2 把 HQL 从 `FROM WmsInventory w` 改写成
     * `FROM cn.song.jarlib.entity.WmsInventory w` 之后，图标直接消失（gutter 变成 IDEA 的灯泡）。
     * 原因是 `HQL_CONTENT_PATTERNS` 的裸 FROM 分支只认单个标识符（`[A-Z][a-zA-Z0-9_]*`），
     * 点号限定的 FQN 不匹配；而该语句又没有 SELECT，`SELECT.*FROM` 也落空
     * ⇒ `hqlContentMatches` false ⇒ `locate` 不认领。
     *
     * 这条与 P2 是配套的：改写能修好解析，但若改写把入口弄没了，等于白修。
     */
    fun testKotlin_完整类名形式的HQL也必须认领出图标() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    return commonDao.findByQuery("FROM cn.song.jarlib.entity.WmsInventory w WHERE w.boxNo = :boxNo")
                }
            }
            """,
        )
        val leaf = methodNameLeaves(file, "findByQuery").single()
        assertEquals(
            "FQN 形式的 HQL 必须恰 1 枚图标（否则改写后入口消失）",
            1,
            iconCount(leaf),
        )
    }

    /**
     * T-KotlinGutterLocateMisuse：navigate 取 info **必须**走 `previewInfoFor` → `locateCall(KtCallExpression)`。
     *
     * 真机 beta.4 定案（探针读数）：点击分派与归一都正常
     * （`detail: parentClass=KtNameReferenceExpression call=true locateCall=true`），
     * 但紧接着 `preview: info=false` ⇒ 弹「未在关联处找到可预览的 SQL 源」。
     * 原因是 navigate 内误用了 `CustomDaoHqlKotlinLocator.locate(call)`——`locate` 的入参语义是**锚点 leaf**，
     * 内部先 `callExpressionOf(anchor)`，而 `KtCallExpression.parent` 是 `KtDotQualifiedExpression`，
     * 必然归一失败返回 null。
     *
     * 本用例**直接调用生产实现** `previewInfoFor`：若有人把它改回 `locate(call)`，此断言即红。
     */
    fun testKotlin_navigate取info_previewInfoFor必须能从调用表达式取到HQL() {
        val file = ktFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    return commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")
                }
            }
            """,
        )
        val leaf = methodNameLeaves(file, "findByQuery").single()
        val call = CustomDaoHqlKotlinGutterLineMarkerProvider.callExpressionForNavigation(leaf)
        assertNotNull("锚点归一应得到 KtCallExpression", call)

        val info = CustomDaoHqlKotlinGutterLineMarkerProvider.previewInfoFor(call!!)
        assertNotNull("previewInfoFor 必须取到 HQL（为 null 即真机「未找到 SQL 源」）", info)
        assertEquals(
            "取到的 HQL 必须与源码字面量一致",
            "FROM WmsInventory w WHERE w.boxNo = :boxNo",
            info!!.hql,
        )

        // 守护：locate() 面向 leaf 锚点，对 KtCallExpression 必然 null——钉死这个语义差异，
        // 防止后来者把 previewInfoFor 又「简化」回 locate(call)。
        assertNull(
            "locate(KtCallExpression) 语义不适用（其入参须为方法名 leaf），必为 null",
            CustomDaoHqlKotlinLocator.locate(call),
        )
    }
}
