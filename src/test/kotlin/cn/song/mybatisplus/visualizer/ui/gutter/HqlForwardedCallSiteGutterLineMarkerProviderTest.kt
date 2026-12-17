package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.jpa.DaoQueryKind
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import java.util.function.BooleanSupplier

/**
 * T-HqlPassthroughPreview 券2（D1）：HQL 经泛型 helper 透传的**调用行**预览图标。
 *
 * ## 驱动形态
 *
 * 本 provider **只实现慢趟**（快路径恒 null，性能红线）：测试直接实例化并手工调
 * `collectSlowLineMarkers(elements, result)`（照 `MapperNavigationGutterGateTest` 的做法）。
 *
 * **两种驱动都必须有**（D327 教训：只有单趟驱动就是假绿）：
 *
 * 1. **单趟**（`markers()`）：元素列表喂整文件全部元素——传统形态，钉「一趟的产出」；
 * 2. **平台契约双趟**（`twoHalves()` / `doublePass()`）：真机 `LineMarkersPass` 一个 pass 会把
 *    **同一个文件**的元素按「脏区 / 可见区」切成互斥的 `inside` / `outside` **两份、分别调一次**
 *    慢趟（`LineMarkersPass.java:104-114` → `:222`）。数「同一 anchor leaf 上的 `LineMarkerInfo`
 *    总数」才是真机口径；只数单趟产出会漏掉「同一个 provider 被调两次」的重复（这正是 D327 的缺陷形态）。
 *
 * ## 覆盖（计划 §六 负例表逐条落成用例）
 *
 * ① 用户形态（拼接 HQL 局部变量 → 泛型 helper 调用）→ 调用行 1 枚；
 * ② 被调 helper 体内**没有** DAO HQL 调用 → 0 枚（行为判定，不是命名判定）；
 * ③ 多层透传 A→B→C→DAO → A、B 调用行 0 枚（只跟一层，计划 D4 边界）；
 * ④ 被调方法不可解析（jar / 动态代理形态）→ 0 枚；
 * ⑤ 调用处实参本身是上层形参（不可静态求值）→ 0 枚；
 * ⑥ 通道开关（设置项 `callSiteSqlPreviewEnabled`）关闭 → 0 枚（走**生产接线**，不换缝）；
 * ⑦ 快路径 `getLineMarkerInfo` 恒 null（红线守卫）；
 * ⑧ 让位：该调用本身已被 CustomDaoHql 通道认领 → 0 枚（防同一 leaf 双图标）；
 * ⑨ 点击期预览信息字段口径（`previewInfoFor`）+ 缓存「只缓存正结果」读数；
 * ⑩ **D327 平台契约双趟**：inside/outside 分两次喂同一 provider，同一 anchor 恰 1 枚；
 * ⑪ **D327 元素门 `candidateCall`** 完备性（认回数 == 调用数）+ 负例（限定符 leaf / 实参 leaf /
 *    调用表达式 / 方法定义名 leaf → null）。
 *
 * ## 反向探针（计划 §6.2 P1，跑完必须还原）
 *
 * 把 `collectSlowLineMarkers` 改回「局部 `scannedFiles` + 整文件 `collectElementsOfType(file)`」时，
 * ⑩ 必须**恰红为 2 枚**（同一 anchor 两枚）。做不到就是用例没有真正覆盖平台契约。
 */
class HqlForwardedCallSiteGutterLineMarkerProviderTest : BasePlatformTestCase() {

    private val provider = HqlForwardedCallSiteGutterLineMarkerProvider()

    private var savedGutter: Boolean? = null
    private var savedEnabledProvider: BooleanSupplier = BooleanSupplier { true }
    private var savedCallSitePreview: Boolean? = null

    override fun setUp() {
        super.setUp()
        savedGutter = PluginSettings.getInstance().state.showGutterIcon
        savedEnabledProvider = HqlForwardedCallSiteGutterLineMarkerProvider.enabledProvider
        // 通道开关＝设置项（默认关）。正向用例要跑「生产接线」，所以这里把设置项打开，
        // 而不是换掉 enabledProvider——换缝的话接错设置项也测不出来。
        savedCallSitePreview = PluginSettings.getInstance().state.callSiteSqlPreviewEnabled
        PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = true
        index().resetForTest()
    }

    override fun tearDown() {
        try {
            HqlForwardedCallSiteGutterLineMarkerProvider.enabledProvider = savedEnabledProvider
            PluginSettings.getInstance().state.showGutterIcon = savedGutter ?: true
            PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = savedCallSitePreview ?: false
            index().resetForTest()
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 用户现场的 DAO 形态（`findByQuery(String, String[], Object[])` 双数组重载）。 */
    private val commonDaoFixture = """
        interface CommonDao {
            <T> java.util.List<T> findByQuery(String hql, String[] names, Object[] values);
        }
    """.trimIndent()

    /** 用户形态：拼接 HQL 局部变量 → 泛型 helper 调用 → helper 体内 `commonDao.findByQuery(hql, …)`。 */
    private val userShapeFixture = """
        class Demo {
            private final CommonDao commonDao = null;

            Object getLocation(String code) {
                String hql = "from BaseLocation where updateInfo.beDelete = 0 and code = :code"
                        + " and status = 'E'";
                return getUniqueResult("loc[" + code + "]", hql,
                        new String[]{"code"}, new Object[]{code});
            }

            private <T> T getUniqueResult(String label, String hql, String[] names, Object[] values) {
                java.util.List<T> matches = commonDao.findByQuery(hql, names, values);
                if (matches.isEmpty()) { throw new IllegalStateException(label + " 不存在"); }
                return matches.get(0);
            }
        }
    """.trimIndent()

    private fun addCommonDao() {
        myFixture.addFileToProject("CommonDao.java", commonDaoFixture)
    }

    private fun index(): HqlForwardedParamIndex = project.getService(HqlForwardedParamIndex::class.java)

    /** 慢趟驱动：喂整文件全部元素（真机形态），返回全部 marker。 */
    private fun markers(): List<LineMarkerInfo<*>> {
        val elements = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiElement::class.java).toMutableList()
        val result = mutableListOf<LineMarkerInfo<*>>()
        provider.collectSlowLineMarkers(elements, result)
        return result
    }

    /** 文件里方法名为 [name] 的调用表达式。 */
    private fun callOf(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    /** 调用表达式所在的 0 基行号。 */
    private fun lineOf(element: PsiElement): Int =
        PsiDocumentManager.getInstance(project).getDocument(myFixture.file)!!
            .getLineNumber(element.textRange.startOffset)

    /** 夹具源码里 [needle] 首次出现的行号（期望值来源，避免硬编码行号漂移）。 */
    private fun expectedLineOf(source: String, needle: String): Int =
        source.lines().indexOfFirst { needle in it }

    // ------------------------------------------------------------------
    // 平台契约驱动（D327）：同一文件元素切两份、先后喂同一个 provider
    // ------------------------------------------------------------------

    /** 整文件全部元素（真机 `LineMarkersPass` 喂给慢趟的原料）。 */
    private fun allElements(): List<PsiElement> =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiElement::class.java).toList()

    /**
     * 按平台契约把同一批元素切成**互斥**两份（模拟 `LineMarkersPass` 的 inside / outside：
     * `Divider.divideInsideAndOutsideInOneRoot`，切点＝某个偏移，元素只在其中一份里）。
     *
     * @param boundaryOffset  切点（字符偏移）
     * @param boundaryInInside `true`＝偏移 `<= boundaryOffset` 的元素算 `inside`（**锚点落在可见区内**）；
     *        `false`＝偏移 `< boundaryOffset` 的算 `inside`（**锚点落在 `outside`**——真机长文件形态：
     *        可见区在上，目标行在脏区内且不可见）
     */
    private fun twoHalves(
        all: List<PsiElement>,
        boundaryOffset: Int,
        boundaryInInside: Boolean,
    ): Pair<MutableList<PsiElement>, MutableList<PsiElement>> {
        val inside = mutableListOf<PsiElement>()
        val outside = mutableListOf<PsiElement>()
        for (element in all) {
            val start = element.textRange.startOffset
            val isInside = if (boundaryInInside) start <= boundaryOffset else start < boundaryOffset
            if (isInside) inside.add(element) else outside.add(element)
        }
        return inside to outside
    }

    /**
     * 平台契约一趟高亮：**同一个 result** 里先后喂 `inside`、`outside`
     * （`LineMarkersPass.java:108` → `:114`，两次都落到 `:222`）。
     */
    private fun doublePass(
        inside: MutableList<PsiElement>,
        outside: MutableList<PsiElement>,
    ): MutableList<LineMarkerInfo<*>> {
        val result = mutableListOf<LineMarkerInfo<*>>()
        provider.collectSlowLineMarkers(inside, result)
        provider.collectSlowLineMarkers(outside, result)
        return result
    }

    // ------------------------------------------------------------------
    // ① 用户形态
    // ------------------------------------------------------------------

    fun test用户形态_拼接HQL经泛型helper_调用行1枚() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)

        val markers = markers()
        assertEquals("用户形态应恰 1 枚（锚 helper 调用行）", 1, markers.size)
        val anchor = markers.single().element
        assertEquals("锚点＝调用行的方法名 leaf", "getUniqueResult", anchor?.text)
        assertEquals(
            "锚点行＝helper 调用所在行",
            expectedLineOf(userShapeFixture, "return getUniqueResult("),
            lineOf(anchor!!),
        )
    }

    // ------------------------------------------------------------------
    // ② 行为判定：被调 helper 体内没有 DAO HQL 调用
    // ------------------------------------------------------------------

    fun test被调helper体内无DAO调用_0枚() {
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                Object getLocation(String code) {
                    String hql = "from BaseLocation where code = :code";
                    return oneOrThrow("loc", hql);
                }

                private Object oneOrThrow(String label, String hql) {
                    throw new IllegalStateException(label + hql);
                }
            }
            """.trimIndent(),
        )

        assertEquals("helper 体内没有 DAO HQL 调用 → 0 枚（行为判定，非命名判定）", 0, markers().size)
    }

    // ------------------------------------------------------------------
    // ③ 多层透传 A→B→C→DAO：只跟一层
    // ------------------------------------------------------------------

    fun test多层透传_只跟一层_上层两行0枚() {
        addCommonDao()
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                private final CommonDao commonDao = null;

                void a(String code) {
                    String hql = "from BaseLocation where code = :code";
                    b(hql);
                }

                void b(String hql) {
                    c(hql);
                }

                void c(String hql) {
                    commonDao.findByQuery(hql, new String[]{"code"}, new Object[]{code});
                }
            }
            """.trimIndent(),
        )

        assertEquals("A→B→C→DAO 只跟一层：A 行、B 行都不得亮（计划 D4 边界）", 0, markers().size)
    }

    // ------------------------------------------------------------------
    // ④ 被调方法不可解析（jar / 动态代理形态）
    // ------------------------------------------------------------------

    fun test被调方法不可解析_0枚() {
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                Object getLocation(String code) {
                    String hql = "from BaseLocation where code = :code";
                    return externalHelper(hql, "code");
                }
            }
            """.trimIndent(),
        )

        assertEquals("被调方法解析不到（jar / 动态代理）→ 0 枚", 0, markers().size)
    }

    // ------------------------------------------------------------------
    // ⑤ 调用处实参本身是上层形参 → 不可静态求值
    // ------------------------------------------------------------------

    fun test调用处实参是上层形参_不可静态求值_0枚() {
        addCommonDao()
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                private final CommonDao commonDao = null;

                void outer(String hql) {
                    inner(hql);
                }

                void inner(String hql) {
                    commonDao.findByQuery(hql, new String[]{"id"}, new Object[]{1});
                }
            }
            """.trimIndent(),
        )

        assertEquals("实参是上层形参（求值只得变量名）→ 0 枚", 0, markers().size)
    }

    // ------------------------------------------------------------------
    // ⑥ 通道开关（设置项 callSiteSqlPreviewEnabled）关闭
    // ------------------------------------------------------------------

    fun test通道开关关闭_0枚() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)
        // 走**生产接线**（enabledProvider 默认实现读 PluginSettings），不换测试缝——
        // 这样「代码读错设置字段 / 读反默认值」都会被这条抓住。
        PluginSettings.getInstance().state.callSiteSqlPreviewEnabled = false

        assertEquals("通道开关关闭 → 0 枚", 0, markers().size)
    }

    /** 同一条用例的正向半边：设置项打开后同一夹具必须亮 1 枚（证明开关接的是这个字段）。 */
    fun test通道开关打开_1枚() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)

        assertEquals("通道开关打开 → 调用行 1 枚", 1, markers().size)
    }

    // ------------------------------------------------------------------
    // ⑦ 快路径红线：getLineMarkerInfo 恒 null
    // ------------------------------------------------------------------

    fun test快路径getLineMarkerInfo恒null() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)
        val call = callOf("getUniqueResult")
        val nameLeaf = call.methodExpression.referenceNameElement as PsiIdentifier
        val whiteSpace = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiWhiteSpace::class.java).first()

        assertNull("方法名 leaf 快路径必须 null（慢趟专属）", provider.getLineMarkerInfo(nameLeaf))
        assertNull("调用表达式快路径必须 null（慢趟专属）", provider.getLineMarkerInfo(call))
        assertNull("空白 leaf 快路径必须 null", provider.getLineMarkerInfo(whiteSpace))
    }

    // ------------------------------------------------------------------
    // ⑧ 让位：该调用本身已被 CustomDaoHql 通道认领
    // ------------------------------------------------------------------

    fun test让位_调用本身已被CustomDaoHql认领_0枚() {
        addCommonDao()
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                private final BaseDao baseDao = null;

                void run() {
                    String hql = "from BaseLocation where id = :id";
                    baseDao.findByQuery(hql, "id", 1);
                }
            }

            class BaseDao {
                private final CommonDao commonDao = null;

                java.util.List<Object> findByQuery(String hql, String name, Object value) {
                    return commonDao.findByQuery(hql, new String[]{name}, new Object[]{value});
                }
            }
            """.trimIndent(),
        )

        // 该行本身已被 CustomDaoHqlGutterLineMarkerProvider 认领（首参就是 HQL 变量），
        // 本通道若也认领就会在同一个方法名 leaf 上挂第二枚图标 → 必须让位。
        assertEquals("已被 CustomDaoHql 认领的调用行 → 让位，0 枚", 0, markers().size)
    }

    // ------------------------------------------------------------------
    // ⑨ 点击期预览信息 + 缓存读数
    // ------------------------------------------------------------------

    fun test点击期预览信息_字段口径() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)
        val call = callOf("getUniqueResult")

        val info = HqlForwardedCallSiteGutterLineMarkerProvider.previewInfoFor(call)
        assertNotNull("点击期必须能产出预览信息", info)
        info!!
        assertTrue("hql＝调用处求值文本：${info.hql}", info.hql.contains("from BaseLocation where"))
        assertTrue("拼接 HQL 局部变量应判定为纯字面量", info.isLiteralHql)
        assertTrue("实体名从 FROM 子句提取：${info.entityClassName}", info.entityClassName!!.endsWith("BaseLocation"))
        assertEquals("命名参数名从 HQL 提取", listOf("code"), info.parameters.map { it.paramName })
        assertEquals("method＝被调方法（证据上下文）", "getUniqueResult", info.method?.name)
        assertEquals("参数传递方式：本通道不解析 name-value", ParamSource.NONE, info.paramSource)
        assertEquals("承载类别＝HQL", DaoQueryKind.HQL, info.kind)
    }

    fun test形参下标缓存_只缓存正结果() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)

        assertEquals("首次慢趟：正结果入缓存 1 条", 1, run { markers(); index().sizeForTest() })
        assertEquals("再次慢趟：缓存命中，不新增条目", 1, run { markers(); index().sizeForTest() })

        // 负结果（helper 体内无 DAO HQL 调用）不得入缓存——否则「图标粘性缺席」：用户补上 DAO 调用后
        // 图标也不会回来（daemon 不会因为「上次算出来是空」再跑一遍）。
        index().resetForTest()
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                Object getLocation(String code) {
                    String hql = "from BaseLocation where code = :code";
                    return oneOrThrow("loc", hql);
                }

                private Object oneOrThrow(String label, String hql) {
                    throw new IllegalStateException(label + hql);
                }
            }
            """.trimIndent(),
        )
        markers()
        assertEquals("负结果不入缓存", 0, index().sizeForTest())
    }

    // ------------------------------------------------------------------
    // ⑩ D327 平台契约双趟：同一 anchor leaf 在整趟高亮里恰 1 枚
    // ------------------------------------------------------------------

    /**
     * **D327 的回归判据**（计划 §6.1-1）。
     *
     * 真机 `LineMarkersPass` 一个 pass 会把同一文件的元素按「脏区 / 可见区」切成互斥的
     * `inside` / `outside` **两份、分别调一次**慢趟（`LineMarkersPass.java:104-114` → `:222`）。
     * 缺陷形态：慢趟用「调用级 `scannedFiles` + 整文件扫描」，两次调用各扫一遍全文件 ⇒ 同一个
     * `oneOrThrow` 方法名 leaf 上两枚 `LineMarkerInfo`（普通 `LineMarkerInfo` 不参与
     * `mergeLineMarkers`，`:130-141`）⇒ 真机同一行两枚图标。
     *
     * 两种切点方向都断言，因为「锚点落在哪一半」取决于视口与脏区，不能只测一种：
     *  - `boundaryInInside = false`（真机长文件形态）：可见区在上，目标行在脏区内不可见 ⇒ 锚点在 `outside`；
     *  - `boundaryInInside = true`：目标行在可见区内 ⇒ 锚点在 `inside`。
     *
     * 反向探针 P1：把实现改回「整文件扫描 + 局部 `scannedFiles`」时，本用例必须恰红为 **2** 枚。
     */
    fun test平台契约双趟_同一anchor在整趟高亮里恰1枚() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)

        val anchorLeaf = callOf("getUniqueResult").methodExpression.referenceNameElement as PsiIdentifier
        val boundary = anchorLeaf.textRange.startOffset
        val all = allElements()
        assertTrue("夹具元素表不能为空", all.isNotEmpty())

        for (boundaryInInside in listOf(true, false)) {
            val (inside, outside) = twoHalves(all, boundary, boundaryInInside)
            // 两半都非空才是「平台两次调用」的有效驱动（否则第二趟被 isEmpty 早退，测不出重复）
            assertTrue("切法（boundaryInInside=$boundaryInInside）的 inside 不能为空", inside.isNotEmpty())
            assertTrue("切法（boundaryInInside=$boundaryInInside）的 outside 不能为空", outside.isNotEmpty())
            assertTrue(
                "锚点 leaf 必须恰在其中一半里",
                (anchorLeaf in inside) != (anchorLeaf in outside),
            )

            val result = doublePass(inside, outside)
            val onAnchor = result.count { it.element === anchorLeaf }
            assertEquals(
                "同一 anchor leaf 在整趟高亮里必须恰 1 枚（boundaryInInside=$boundaryInInside，" +
                    "实得 $onAnchor 枚 / 总 ${result.size} 枚）——两枚即 D327 缺陷复现",
                1,
                onAnchor,
            )
            assertEquals(
                "整趟高亮总枚数也必须是 1（本夹具只有一个透传调用点）",
                1,
                result.size,
            )
        }
    }

    /**
     * 双趟驱动下的**真实多调用点**读数：同一文件里两个透传调用点，各 1 枚、总数 2 枚，
     * 且不因 inside/outside 切点不同而变化（证明逐元素认领对切点不敏感）。
     */
    fun test平台契约双趟_两个调用点_各1枚总分2枚() {
        addCommonDao()
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                private final CommonDao commonDao = null;

                void first(String code) {
                    String hql = "from BaseLocation where code = :code";
                    getUniqueResult("a[" + code + "]", hql, new String[]{"code"}, new Object[]{code});
                }

                void second(String code) {
                    String hql = "from BaseLocation where status = 'E'";
                    getUniqueResult("b[" + code + "]", hql, new String[]{"code"}, new Object[]{code});
                }

                private <T> T getUniqueResult(String label, String hql, String[] names, Object[] values) {
                    java.util.List<T> matches = commonDao.findByQuery(hql, names, values);
                    if (matches.isEmpty()) { throw new IllegalStateException(label + " 不存在"); }
                    return matches.get(0);
                }
            }
            """.trimIndent(),
        )

        val leaves = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiIdentifier::class.java)
            .filter { it.text == "getUniqueResult" && it.parent?.parent is PsiMethodCallExpression }
            .toList()
        assertEquals("夹具里应有两个 getUniqueResult 调用名 leaf", 2, leaves.size)
        val all = allElements()
        val mid = leaves[1].textRange.startOffset

        for (boundaryInInside in listOf(true, false)) {
            val (inside, outside) = twoHalves(all, mid, boundaryInInside)
            val result = doublePass(inside, outside)
            assertEquals(
                "两个调用点各 1 枚、总分 2 枚（boundaryInInside=$boundaryInInside，" +
                    "实得总 ${result.size} 枚）",
                2,
                result.size,
            )
            for (leaf in leaves) {
                assertEquals(
                    "每个调用名 leaf 恰 1 枚（leaf=${leaf.text}，boundaryInInside=$boundaryInInside）",
                    1,
                    result.count { it.element === leaf },
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // ⑪ D327 元素门 candidateCall：完备性 + 负例
    // ------------------------------------------------------------------

    /**
     * **完备性**（计划 §6.1-3 / R-1）：元素门必须把夹具里**每一个**调用的
     * `methodExpression.referenceNameElement` 都认回同一个调用表达式。
     *
     * 门与 [HqlForwardedCallSiteGutterLineMarkerProvider] 的锚点判据必须逐字同源：
     * 门少吃一个合法 leaf ⇒ 图标变少（新缺陷），所以「认回数 == 调用数」要钉死。
     */
    fun test元素门candidateCall_完备性_认回数等于调用数() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)

        val calls = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .toList()
        assertTrue("夹具里必须有调用表达式", calls.isNotEmpty())
        var recognized = 0
        for (call in calls) {
            val leaf = call.methodExpression.referenceNameElement
            assertNotNull("调用 ${call.text} 的 methodExpression 必须有 referenceNameElement", leaf)
            val back = HqlForwardedCallSiteGutterLineMarkerProvider.candidateCall(leaf!!)
            assertSame("元素门必须认回同一个调用表达式：${call.text}", call, back)
            recognized++
        }
        assertEquals("认回数 == 调用数（门不得吃掉合法 leaf，计划 R-1）", calls.size, recognized)
        // 夹具口径自检：调用方 `getUniqueResult(...)` + helper 体内 `findByQuery(...)` /
        // `matches.isEmpty()` / `matches.get(0)`——四条都是 `PsiMethodCallExpression`，
        // 元素门必须逐条认回（其中只有第一条会走到产出，其余在重判定里各自早退）
        assertEquals(
            "夹具口径：4 个调用表达式（${calls.joinToString { it.text.take(24) }}）",
            4,
            calls.size,
        )
    }

    /**
     * **负例**：哪些 leaf / 元素**不得**被元素门当成调用行。
     *
     * 每一条都是「若门放宽就会多产一枚」的真实风险：
     *  - 限定符 leaf（`commonDao.findByQuery(...)` 里的 `commonDao`）：放宽即给 `commonDao.` 行多挂一枚；
     *  - 实参 leaf（`findByQuery(hql, …)` 里的 `hql`）：放宽即给实参行挂图标；
     *  - **调用表达式本身**（`elements` 里也有 `PsiMethodCallExpression` 元素）：门若对它返回自己，
     *    同一个调用在同一趟里会被认领两次（元素各一次）⇒ 一次调用产两枚；
     *  - **方法定义名 leaf**（`private <T> T getUniqueResult(` 里的 `getUniqueResult`）：那是券1
     *    （定义处）的锚点，本通道再认领就是同一行双图标。
     */
    fun test元素门candidateCall_负例_限定符实参与调用表达式与方法定义名均不认领() {
        addCommonDao()
        myFixture.configureByText("Demo.java", userShapeFixture)

        val daoCall = callOf("findByQuery")
        val qualifierLeaf = PsiTreeUtil.collectElementsOfType(daoCall, PsiIdentifier::class.java)
            .first { it.text == "commonDao" }
        assertNull(
            "限定符 leaf 不得被认领（它不是 referenceNameElement）",
            HqlForwardedCallSiteGutterLineMarkerProvider.candidateCall(qualifierLeaf),
        )

        val argLeaf = PsiTreeUtil.collectElementsOfType(daoCall, PsiIdentifier::class.java)
            .first { it.text == "hql" }
        assertNull(
            "实参 leaf 不得被认领（它是实参表达式里的引用，父不是调用表达式的方法引用）",
            HqlForwardedCallSiteGutterLineMarkerProvider.candidateCall(argLeaf),
        )

        assertNull(
            "调用表达式元素本身不得被认领（否则同一调用在一趟里被认领两次）",
            HqlForwardedCallSiteGutterLineMarkerProvider.candidateCall(callOf("getUniqueResult")),
        )

        val declarationLeaf = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethod::class.java)
            .first { it.name == "getUniqueResult" }
            .nameIdentifier!!
        assertNull(
            "方法定义名 leaf 不得被认领（那是券1 定义处通道的锚点）",
            HqlForwardedCallSiteGutterLineMarkerProvider.candidateCall(declarationLeaf),
        )

        val whiteSpace = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiWhiteSpace::class.java).first()
        assertNull("非 identifier 元素不得被认领", HqlForwardedCallSiteGutterLineMarkerProvider.candidateCall(whiteSpace))
    }

    /**
     * 元素门的**行为半边**（计划 §6.1 正例 3：「命中形态 1 枚、非目标方法 0 枚」）。
     *
     * 同一文件里一个真透传调用 + 一个「实参是字符串但被调方法体内没有 DAO HQL 调用」的调用：
     * 前者 1 枚、后者 0 枚——证明元素门放行之后的重判定仍然按行为判定，不是「进了门就标」。
     */
    fun test元素门_命中形态1枚_非目标方法0枚() {
        addCommonDao()
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                private final CommonDao commonDao = null;

                void run(String code) {
                    String hql = "from BaseLocation where code = :code";
                    target("a[" + code + "]", hql, new String[]{"code"}, new Object[]{code});
                    unrelated("b[" + code + "]", hql);
                }

                private void target(String label, String hql, String[] names, Object[] values) {
                    commonDao.findByQuery(hql, names, values);
                }

                private void unrelated(String label, String hql) {
                    throw new IllegalStateException(label + hql);
                }
            }
            """.trimIndent(),
        )

        val markers = markers()
        assertEquals("命中形态 1 枚（目标调用行），非目标方法 0 枚", 1, markers.size)
        assertEquals("锚点＝目标调用的方法名 leaf", "target", markers.single().element?.text)
    }

    /**
     * 元素门的**负例半边**（计划 §6.1 正例 3：「非字符串实参 0 枚」）。
     *
     * `helper(null)`：实参里没有字符串形态 ⇒ 元素门放行后仍在 [PreviewReceiverResolver.hasStringLikeArg]
     * 这一道（重判定的第一道，零 resolve）早退。用成本缝证明「真的没进重判定」——只看 0 枚图标
     * 分不清「早退了」和「算完了但没命中」。
     */
    fun test元素门_非字符串实参_不进重判定0枚() {
        addCommonDao()
        myFixture.configureByText(
            "Demo.java",
            """
            class Demo {
                private final CommonDao commonDao = null;

                void run() {
                    helper(null);
                }

                private void helper(String hql) {
                    commonDao.findByQuery(hql, new String[]{"id"}, new Object[]{1});
                }
            }
            """.trimIndent(),
        )

        HqlForwardedCallSiteGutterLineMarkerProvider.resetCostCountersForTest()
        assertEquals("非字符串实参 → 0 枚", 0, markers().size)
        assertEquals(
            "`helper(null)` 不得进入 resolve（早退在 ① 预筛，零 resolve）",
            0,
            HqlForwardedCallSiteGutterLineMarkerProvider.resolveCalls.get(),
        )
    }
}
