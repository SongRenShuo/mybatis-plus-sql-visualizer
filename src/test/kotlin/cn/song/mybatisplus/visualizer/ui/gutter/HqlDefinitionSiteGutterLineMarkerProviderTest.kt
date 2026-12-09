package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals

/**
 * [HqlDefinitionSiteGutterLineMarkerProvider]（T-HqlPassthroughPreview 券1 / D2 定义处锚点）确定性测试。
 *
 * 覆盖计划 §4.3 行为规格与 §六 负例边界中属于本 provider 的格子：
 *  - 用户形态（拼接 HQL 存局部变量 → 泛型 helper 调用，helper 内无 DAO）→ 方法名行 **1 枚**；
 *  - 同方法内直接调 DAO（正向对照，locate 已认领）→ **0 枚**（同语句让位规则）；
 *  - 方法体无 HQL 字符串 → 0 枚；
 *  - 非方法名 identifier（变量名 / 字段名）→ 0 枚；
 *  - `showGutterIcon=false` 总闸 → 0 枚；
 *  - jpaHql 组关闭 → 0 枚（provider 归 jpaHql 组）；
 *  - 抽象方法 / 接口方法（无 body）→ 0 枚。
 *
 * 图标数口径与 [CustomDaoHqlGutterLineMarkerProviderTest] / [CustomDaoHqlKotlinGutterLineMarkerProviderTest] 一致：
 * 直接观测 daemon 快速路径 [HqlDefinitionSiteGutterLineMarkerProvider.getLineMarkerInfo] 在锚点 leaf 上的产出。
 */
class HqlDefinitionSiteGutterLineMarkerProviderTest : BasePlatformTestCase() {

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

    private fun javaFile(text: String): PsiJavaFile {
        myFixture.configureByText("A.java", text.trimIndent())
        return myFixture.file as PsiJavaFile
    }

    /** 按方法名取方法定义的方法名 identifier（本 provider 的唯一合法锚点）。 */
    private fun methodNameId(file: PsiJavaFile, methodName: String): PsiIdentifier {
        val method = PsiTreeUtil.findChildrenOfType(file, PsiMethod::class.java)
            .first { it.name == methodName }
        return requireNotNull(method.nameIdentifier) { "方法 $methodName 无 nameIdentifier" }
    }

    /** 按文本取第一个 identifier（用于钉「非方法名 identifier」负例）。 */
    private fun firstIdentifier(file: PsiJavaFile, text: String): PsiIdentifier =
        PsiTreeUtil.collectElementsOfType(file, PsiIdentifier::class.java).first { it.text == text }

    /** 该锚点 leaf 上本 provider 是否产出图标（0/1）。 */
    private fun iconAt(leaf: PsiIdentifier): Int =
        if (HqlDefinitionSiteGutterLineMarkerProvider().getLineMarkerInfo(leaf) != null) 1 else 0

    /**
     * 用户形态：拼接 HQL 存局部变量 → 泛型 helper 透传（helper 内**没有** DAO HQL 调用）。
     * 方法名行应恰 1 枚。
     */
    private val userShape = """
        class A {
            private Object getBooking(String code) {
                String hql = "from Booking where code = :code" + " and status = 'E'";
                return oneOrThrow("booking[" + code + "]", hql, new String[]{"code"}, new Object[]{code});
            }
            private <T> T oneOrThrow(String label, String hql, String[] names, Object[] values) {
                return null;
            }
        }
    """

    fun test用户形态_拼接HQL存局部变量经helper透传_方法名行1枚() {
        val file = javaFile(userShape)
        assertEquals(1, iconAt(methodNameId(file, "getBooking")))
    }

    fun test同方法内直接调DAO_正向对照_让位规则_方法名行0枚() {
        // 同方法内 `commonDao.findByQuery(hql)` 已被 CustomDaoHqlGutterLineMarkerProvider 在调用行认领，
        // 本 provider 必须让位，避免同一条 HQL 在方法名行与调用行各亮一枚。
        val file = javaFile(
            """
            class A {
                private Object commonDao;
                private Object findInline(String code) {
                    String hql = "from Booking where code = :code";
                    return commonDao.findByQuery(hql);
                }
            }
            """,
        )
        assertEquals(0, iconAt(methodNameId(file, "findInline")))
    }

    fun test方法体无HQL字符串_0枚() {
        val file = javaFile(
            """
            class A {
                private void m() {
                    int x = 1 + 2;
                    helper(x);
                }
                private void helper(int a) { }
            }
            """,
        )
        assertEquals(0, iconAt(methodNameId(file, "m")))
    }

    fun test非方法名identifier_变量名与字段名_0枚() {
        val file = javaFile(
            """
            class A {
                private Object commonDao;
                private void m(String code) {
                    String hql = "from Booking where code = :code";
                    oneOrThrow(hql);
                }
                private <T> T oneOrThrow(String hql) { return null; }
            }
            """,
        )
        // 字段名 identifier（parent 是 PsiField）
        assertEquals(0, iconAt(firstIdentifier(file, "commonDao")))
        // 局部变量名 identifier（parent 是 PsiLocalVariable）
        assertEquals(0, iconAt(firstIdentifier(file, "hql")))
    }

    fun test关闭gutter总闸_0枚() {
        PluginSettings.getInstance().state.showGutterIcon = false
        val file = javaFile(userShape)
        assertEquals(0, iconAt(methodNameId(file, "getBooking")))
    }

    fun test关闭jpaHql组_0枚() {
        PluginSettings.getInstance().state.gutterGroupJpaHql = false
        val file = javaFile(userShape)
        assertEquals(0, iconAt(methodNameId(file, "getBooking")))
    }

    fun test抽象方法与接口方法_无body_0枚() {
        val abstractFile = javaFile(
            """
            abstract class A {
                abstract void m(String hql);
            }
            """,
        )
        assertEquals(0, iconAt(methodNameId(abstractFile, "m")))

        val interfaceFile = javaFile(
            """
            interface I {
                void m(String hql);
            }
            """,
        )
        assertEquals(0, iconAt(methodNameId(interfaceFile, "m")))
    }
}
