package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.jpa.DaoQueryKind
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * T-HqlPassthroughPreview 券2（D1）：HQL 经泛型 helper 透传的**调用行**预览图标。
 *
 * ## 驱动形态
 *
 * 本 provider **只实现慢趟**（快路径恒 null，性能红线）：测试直接实例化并手工调
 * `collectSlowLineMarkers(elements, result)`（照 `MapperNavigationGutterGateTest` 的做法），
 * 元素列表喂**整文件全部元素**——真机 `LineMarkersPass` 就是按文件一次性把全部元素交给慢趟 provider。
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
 * ⑨ 点击期预览信息字段口径（`previewInfoFor`）+ 缓存「只缓存正结果」读数。
 */
class HqlForwardedCallSiteGutterLineMarkerProviderTest : BasePlatformTestCase() {

    private val provider = HqlForwardedCallSiteGutterLineMarkerProvider()

    private var savedGutter: Boolean? = null
    private var savedEnabledProvider: () -> Boolean = { true }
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

        assertEquals("首次慢趟：正结果入缓存 1 条", 1, run { markers(); index().sizeForTest })
        assertEquals("再次慢趟：缓存命中，不新增条目", 1, run { markers(); index().sizeForTest })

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
        assertEquals("负结果不入缓存", 0, index().sizeForTest)
    }
}
