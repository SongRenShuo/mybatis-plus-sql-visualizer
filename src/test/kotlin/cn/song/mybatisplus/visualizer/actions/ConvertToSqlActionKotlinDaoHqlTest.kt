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
import java.io.File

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
 *
 * k2j 互操作（T-SyncK2JMaster182 车道D）：生产承载为 Java（`KtDaoHqlTextDetector.java` /
 * `ConvertToSqlAction.java` / `SqlPreviewService.previewCustomDaoHqlInfo`），两件加载边界用例的
 * 源码路径按「java 优先、kotlin 回退」双路径解析（与 UpdateSourceMigrationTest 接线守卫同款）。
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
        assertEquals(hql, info!!.getHql())
        assertEquals("KOrder", info.getEntityClassName())
        assertEquals(listOf("status"), info.getParameters().map { it.getParamName() })
        assertNull("Kotlin 侧宿主非 PsiMethod，method 必须可空", info.getMethod())
        assertEquals(ParamSource.NONE, info.getParamSource())
        assertTrue("应为字面量承载", info.isLiteralHql())

        val preview = project.getService(SqlPreviewService::class.java).previewCustomDaoHqlInfo(info, anchor)
        assertNotNull("认领后应产出预览结果", preview)
        assertTrue("预览 SQL 非空且含查询体：${preview!!.getSql()}", preview.getSql().contains("from", ignoreCase = true))
    }

    fun testKotlin_光标在HQL字符串上_同样认领() {
        val file = ktDaoCallFile()
        val offset = file.text.indexOf("KOrder")
        assertTrue("夹具前提：光标应落在 HQL 字符串内部", offset > 0)

        val info = KtDaoHqlTextDetector.detectAt(file, offset)
        assertNotNull("光标落在 HQL 字面量上也应认领同一调用", info)
        assertEquals(hql, info!!.getHql())
        assertEquals(listOf("status"), info.getParameters().map { it.getParamName() })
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
        val code = sourceOfCompat(
            "src/main/java/cn/song/mybatisplus/visualizer/actions/ConvertToSqlAction.java",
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
        // 锚定方法声明（「boolean tryHqlFallback(」），避开 230 行附近的调用点；止锚取下一方法 javadoc。
        val body = code.substringAfter("boolean tryHqlFallback(").substringBefore("\n    /**")
        assertTrue(
            "tryHqlFallback 必须接线到纯文本 Kotlin 定位器（删分支也要让本用例红）",
            body.contains("KtDaoHqlTextDetector.detectAt"),
        )
    }

    fun test加载边界_新定位器零Kotlin依赖() {
        val code = sourceOfCompat(
            "src/main/java/cn/song/mybatisplus/visualizer/psi/KtDaoHqlTextDetector.java",
            "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/KtDaoHqlTextDetector.kt",
        )
        assertFalse("纯文本定位器不得 import 任何 Kotlin 类", code.contains("org.jetbrains.kotlin"))
    }

    /** k2j 生产为 Java 承载：java 路径优先、kotlin 路径回退（UpdateSourceMigrationTest 接线守卫同款）。 */
    private fun sourceOfCompat(javaPath: String, ktPath: String): String {
        val root = repoRootForCompat()
        val javaFile = File(root, javaPath)
        val ktFile = File(root, ktPath)
        return when {
            javaFile.exists() -> LessonsSourceScan.codeOnly(javaFile.readText())
            ktFile.exists() -> LessonsSourceScan.codeOnly(ktFile.readText())
            else -> error("源文件既不在 src/main/java 也不在 src/main/kotlin：$javaPath")
        }
    }

    private fun repoRootForCompat(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/java").isDirectory || File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }
}
