package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-PerfSweep35 券01 取证用例（第十二期调研报告 §4.1 的实测复核）。
 *
 * 报告初稿断言「`CustomDaoHql` 在快趟对每个方法名 identifier 做整个方法体全遍历，构成 N×M」。
 * 复核源码后该断言可疑：provider 传的是 `PsiMethodCallExpression`
 * （`CustomDaoHqlGutterLineMarkerProvider.kt:64` → `locate(grandParent)`），命中
 * `CustomDaoHqlLocator.locate:225` 的路径 1（精确匹配该调用），不扫方法体。
 *
 * ## 为什么不靠行为断言
 *
 * 本用例第一版只断言「marker 锚点是本调用点」这类**行为**，结果把 provider 临时改成传方法名
 * identifier（强制走路径 3）后**仍然全绿**——因为路径 3 最终也会返回非 null，marker 照样产出。
 * 这是 LESSONS 里的「假绿」形态：**成本退化不改变行为，行为用例看不出来**。
 *
 * 故改为读 [CustomDaoHqlLocator] 的取证缝（`path1Runs` / `path3Runs` / `bodyScanCalls`），
 * 直接断言「provider 扫一个含 5 个 DAO 调用的方法时，走的是路径 1 而非路径 3」。
 * 这个缝是生产代码里的纯自增计数，无行为影响。
 */
class CustomDaoHqlLocatePathCostTest : BasePlatformTestCase() {

    private fun javaFile(text: String): PsiJavaFile {
        myFixture.configureByText("A.java", text)
        return myFixture.file as PsiJavaFile
    }

    /** 一个方法体内 daoCallCount 个 DAO 调用 + plainCallCount 个普通调用。 */
    private fun buildMethodWithCalls(daoCallCount: Int, plainCallCount: Int): PsiJavaFile {
        val sb = StringBuilder("class A { void m() { Object dao; java.util.List list;\n")
        repeat(daoCallCount) { sb.append("  dao.findByQuery(\"from X$it\");\n") }
        repeat(plainCallCount) { sb.append("  list.size();\n") }
        sb.append("} }")
        return javaFile(sb.toString())
    }

    override fun setUp() {
        super.setUp()
        CustomDaoHqlLocator.resetCostCountersForTest()
    }

    /**
     * 核心断言：provider 对每个 DAO 调用点走**路径 1**（精确匹配），零路径 3、零方法体扫描。
     *
     * 反向验证（已做，见计划 §实施记录）：把 provider 的 `locate(grandParent)` 改成
     * `locate(element)`（方法名 identifier）→ `path3Runs` 从 0 变 5、`bodyScanCalls` 从 0 变 275，
     * 本用例变红。这是本用例唯一能抓住该退化的形态。
     */
    fun testProvider走路径1_零方法体扫描() {
        val daoCallCount = 5
        val plainCallCount = 50
        val file = buildMethodWithCalls(daoCallCount, plainCallCount)
        val provider = CustomDaoHqlGutterLineMarkerProvider()
        val daoCalls = PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
            .filter { it.methodExpression.referenceName == "findByQuery" }
        assertEquals("夹具应有 $daoCallCount 个 DAO 调用点", daoCallCount, daoCalls.size)

        daoCalls.forEach { call -> provider.getLineMarkerInfo(call.methodExpression.referenceNameElement!!) }

        assertEquals(
            "provider 应为每个 DAO 调用点各走一次路径 1（精确匹配）",
            daoCallCount,
            CustomDaoHqlLocator.path1RunsForTest().get(),
        )
        assertEquals(
            "provider 绝不能走路径 3（扫整个方法体）——走了就是报告 §4.1 断言的 N×M",
            0,
            CustomDaoHqlLocator.path3RunsForTest().get(),
        )
        assertEquals(
            "路径 3 一旦被走，bodyScanCalls = 调用点数 × 体内调用总数（此处应为 5×55=275）；" +
                "provider 真实形态下必须为 0",
            0,
            CustomDaoHqlLocator.bodyScanCallsForTest().get(),
        )
    }

    /**
     * 对照断言：路径 3 的真实成本量级——传方法名 identifier 会扫整个方法体。
     * 这条不是钉 provider 行为，而是把「N×M 如果真的发生会是什么量级」留下可复算的读数。
     */
    fun test路径3成本对照_一次locate等于体内全部调用数() {
        val daoCallCount = 5
        val plainCallCount = 50
        val file = buildMethodWithCalls(daoCallCount, plainCallCount)
        val allCalls = PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
        assertEquals("夹具体内应有 55 个方法调用", 55, allCalls.size)

        val secondDaoCall = allCalls.filter { it.methodExpression.referenceName == "findByQuery" }[1]
        // 故意传方法名 identifier：强制走路径 3
        val hit = CustomDaoHqlLocator.locate(secondDaoCall.methodExpression.referenceNameElement!!)

        assertNotNull("路径 3 会命中（体内有 DAO 调用）", hit)
        assertEquals(
            "路径 3 语义退化：无论传哪个 identifier 都返回体内第一个命中，而非该调用自身",
            "from X0",
            hit!!.hql,
        )
        assertEquals("一次路径 3 调用", 1, CustomDaoHqlLocator.path3RunsForTest().get())
        assertEquals(
            "一次路径 3 的成本 = 体内全部方法调用数（55）",
            55,
            CustomDaoHqlLocator.bodyScanCallsForTest().get(),
        )
    }

    /**
     * 路径 1 的精确性：以具体调用为 anchor 时，返回的是**该调用自己**的 HQL，不是体内第一个。
     * 这是路径 1 与路径 3 的语义分水岭，用行为断言钉住。
     */
    fun test路径1_返回该调用自身的HQL() {
        val file = buildMethodWithCalls(daoCallCount = 5, plainCallCount = 10)
        val daoCalls = PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)
            .filter { it.methodExpression.referenceName == "findByQuery" }

        CustomDaoHqlLocator.resetCostCountersForTest()
        assertEquals("取第二个 DAO 调用应返回其自身 HQL", "from X1", CustomDaoHqlLocator.locate(daoCalls[1])!!.hql)
        assertEquals("取第四个 DAO 调用应返回其自身 HQL", "from X3", CustomDaoHqlLocator.locate(daoCalls[3])!!.hql)
        assertEquals("两次都是路径 1", 2, CustomDaoHqlLocator.path1RunsForTest().get())
        assertEquals("零路径 3", 0, CustomDaoHqlLocator.path3RunsForTest().get())
    }
}
