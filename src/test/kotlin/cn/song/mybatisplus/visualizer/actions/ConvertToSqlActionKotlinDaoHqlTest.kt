package cn.song.mybatisplus.visualizer.actions

import cn.song.mybatisplus.visualizer.convention.LessonsSourceScan
import cn.song.mybatisplus.visualizer.psi.KtDaoHqlTextDetector
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * T-KotlinDaoHqlShortcut：光标/右键入口对 Kotlin 自定义 DAO HQL 的定向门禁。
 *
 * 缺口实证（真机 IDEA 2026.3 / beta.2）：gutter 图标已由 beta.2 修好，但
 * `ConvertToSqlAction.tryHqlFallback` 只调 Java 版 `CustomDaoHqlLocator.locate(PsiMethodCallExpression)`，
 * `.kt` 里的 `KtCallExpression` 进不去 → 「未在光标处找到可预览的 SQL 源」。
 *
 * 本类钉三件事：
 *  1. Kotlin 正例：光标在调用名 / HQL 字符串上都能被**纯文本**门认领，且能产出预览 SQL；
 *  2. 反例：Java 同形态仍走原分支、Kotlin 文本门对 Java 零认领；非 HQL 调用零认领；
 *  3. 加载边界守卫：主 Action 零 Kotlin PSI / 零 Kotlin 专用 locator 引用，且接线点存在。
 *
 * 反向验证（记入开发计划 §五）：把 `KtDaoHqlTextDetector` 的认领判据改成恒 `false`，两个 Kotlin
 * 正例必须红；还原后复绿。把接线分支整段删掉，守卫用例也必须红。
 */
class ConvertToSqlActionKotlinDaoHqlTest : BasePlatformTestCase() {

    private val hql = "FROM KOrder o WHERE o.status = :status"

    private fun ktDaoCallFile(): PsiFile = myFixture.configureByText(
        "DaoQueryUse.kt",
        """
        class DaoQueryUse {
            fun load(commonDao: CommonDao): List<Any> {
                return commonDao.findByQuery("$hql")
            }
        }
        """.trimIndent(),
    )

    fun testKotlin_光标在调用名上_纯文本认领并渲染预览() {
        val file = ktDaoCallFile()
        val offset = file.text.indexOf("findByQuery")
        assertTrue("夹具前提：光标应落在调用名上", offset > 0)
        val anchor = file.findElementAt(offset)!!

        val info = KtDaoHqlTextDetector.detectAt(file, offset)
        assertNotNull("Kotlin 光标入口应认领自定义 DAO HQL（修复前为 null）", info)
        assertEquals(hql, info!!.hql)
        assertEquals("KOrder", info.entityClassName)
        assertEquals(listOf("status"), info.parameters.map { it.paramName })
        assertNull("Kotlin 侧宿主非 PsiMethod，method 必须可空", info.method)
        assertEquals(ParamSource.NONE, info.paramSource)
        assertTrue("应为字面量承载", info.isLiteralHql)

        val preview = project.getService(SqlPreviewService::class.java).previewCustomDaoHqlInfo(info, anchor)
        assertNotNull("认领后应产出预览结果", preview)
        assertTrue("预览 SQL 非空且含查询体：${preview!!.sql}", preview.sql.contains("from", ignoreCase = true))
    }

    fun testKotlin_光标在HQL字符串上_同样认领() {
        val file = ktDaoCallFile()
        val offset = file.text.indexOf("KOrder")
        assertTrue("夹具前提：光标应落在 HQL 字符串内部", offset > 0)

        val info = KtDaoHqlTextDetector.detectAt(file, offset)
        assertNotNull("光标落在 HQL 字面量上也应认领同一调用", info)
        assertEquals(hql, info!!.hql)
        assertEquals(listOf("status"), info.parameters.map { it.paramName })
    }

    fun testJava_同形态仍走原分支且Kotlin文本门零认领() {
        val file = myFixture.configureByText(
            "DaoQueryUse.java",
            """
            class DaoQueryUse {
                Object load(CommonDao commonDao) {
                    return commonDao.findByQuery("$hql");
                }
            }
            """.trimIndent(),
        )
        val offset = file.text.indexOf("findByQuery")
        assertTrue("夹具前提：光标应落在 Java 调用名上", offset > 0)
        val anchor = file.findElementAt(offset)!!

        assertNotNull("Java 侧原分支仍应认领（本券不改 Java 路径）", CustomDaoHqlLocator.locate(anchor))
        assertNull("Kotlin 纯文本门对 .java 文件必须零认领", KtDaoHqlTextDetector.detectAt(file, offset))
    }

    fun testKotlin_非HQL调用零认领() {
        val file = myFixture.configureByText(
            "DaoQueryUse.kt",
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): Any = commonDao.findByQuery("not a query")
                fun save(commonDao: CommonDao, e: Any): Any = commonDao.save(e)
            }
            """.trimIndent(),
        )

        assertNull(
            "非 HQL 字符串不得被内容启发认领",
            KtDaoHqlTextDetector.detectAt(file, file.text.indexOf("not a query")),
        )
        assertNull(
            "非查询方法（无字符串首参）不得被认领",
            KtDaoHqlTextDetector.detectAt(file, file.text.indexOf("save(e)")),
        )
    }

    fun test加载边界_ConvertToSqlAction零KotlinPSI且接线存在() {
        val code = LessonsSourceScan.textOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/actions/ConvertToSqlAction.kt",
        )
        assertFalse(
            "主 Action 注册于 plugin.xml 无条件加载，不得 import Kotlin PSI",
            code.contains("org.jetbrains.kotlin.psi"),
        )
        assertFalse(
            "Kotlin 专用 locator 只在 kotlin-optional.xml 门控下加载，主 Action 不得引用",
            code.contains("CustomDaoHqlKotlinLocator"),
        )
        val body = code.substringAfter("fun tryHqlFallback").substringBefore("\n    /**")
        assertTrue(
            "tryHqlFallback 必须接线到纯文本 Kotlin 定位器（删分支也要让本用例红）",
            body.contains("KtDaoHqlTextDetector.detectAt"),
        )
    }

    fun test加载边界_新定位器零Kotlin依赖() {
        val code = LessonsSourceScan.textOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/KtDaoHqlTextDetector.kt",
        )
        assertFalse("纯文本定位器不得 import 任何 Kotlin 类", code.contains("org.jetbrains.kotlin"))
    }
}
