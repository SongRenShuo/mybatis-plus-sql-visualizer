package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.psi.EntityNameFqnAction
import cn.song.mybatisplus.visualizer.psi.entityNameFqnActions
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-EntityNameAmbiguityQuickFix P2：歧义通知「改用完整类名」动作的**改写逻辑**门禁。
 *
 * 歧义是插件的终态（不猜胜者），确定性只能由人提供。本类钉住这条人机分工的三件事：
 *  1. **纯改写**：给定字面量内容区，实体名全部替换、非目标内容零变化（Java/Kotlin 双载体）；
 *  2. **落盘范围**：只动目标字面量，文件其余内容逐字不变（含注释、其它字符串、方法体）；
 *  3. **挂不挂动作**：定位不到 HQL 字面量时**不挂**（不造「点了没反应」的按钮）。
 *
 * 不做的事：驱动 [com.intellij.notification.NotificationAction] 的点击回调——那只能由平台事件驱动，
 * 故动作清单走仓内既有「key + runnable」纯逻辑形态（[entityNameFqnActions]），可脱离 UI 断言。
 */
class HqlEntityNameRewriteTest : BasePlatformTestCase() {

    private fun javaFile(text: String): PsiFile {
        myFixture.configureByText("DaoQueryUse.java", text.trimIndent())
        return myFixture.file
    }

    private fun kotlinFile(text: String): PsiFile {
        myFixture.configureByText("DaoQueryUse.kt", text.trimIndent())
        return myFixture.file
    }

    private fun documentText(file: PsiFile): String =
        PsiDocumentManager.getInstance(project).getDocument(file)!!.text

    /** 文件里第一个方法（承载 HQL 字面量的宿主作用域）。 */
    private fun firstMethod(file: PsiFile): PsiElement = PsiTreeUtil.findChildOfType(file, PsiMethod::class.java)!!

    // ------------------------------------------------------------------
    // 纯逻辑：内容区宽度 + 实体名替换
    // ------------------------------------------------------------------

    /** 引号宽度按载体判定：单引号对 vs 三引号（Java 文本块 / Kotlin 原始字符串）。 */
    fun testQuoteWidthCoversPlainAndRawLiterals() {
        assertEquals(1, HqlEntityNameRewrite.quoteWidth("\"FROM WmsInventory w\""))
        assertEquals(3, HqlEntityNameRewrite.quoteWidth("\"\"\"FROM WmsInventory w\"\"\""))
        assertNull("字符字面量不是字符串载体", HqlEntityNameRewrite.quoteWidth("'a'"))
        assertNull("数字/表达式不参与改写", HqlEntityNameRewrite.quoteWidth("42"))
    }

    /**
     * 同一字面量多次出现（子查询/联接）**全部替换**；非目标内容逐字不变。
     *
     * 反例覆盖三种「看起来像但不是」的相邻形态：`WmsInventory2`（后缀）、`XWmsInventory`（前缀）、
     * `a.b.WmsInventory`（已限定）——都必须原样保留，否则会把别的实体名改坏。
     */
    fun testRewrittenTextReplacesEveryOccurrenceAndLeavesNeighbours() {
        val raw = "select i from WmsInventory i, XWmsInventory x, WmsInventory2 y, a.b.WmsInventory z " +
            "where i.id in (select j.id from WmsInventory j)"
        val out = HqlEntityNameRewrite.rewrittenText(raw, "WmsInventory", "cn.song.a.WmsInventory")!!
        assertEquals(
            "select i from cn.song.a.WmsInventory i, XWmsInventory x, WmsInventory2 y, a.b.WmsInventory z " +
                "where i.id in (select j.id from cn.song.a.WmsInventory j)",
            out,
        )
        assertNull("没有命中就不改文件", HqlEntityNameRewrite.rewrittenText("from Other o", "WmsInventory", "cn.song.a.WmsInventory"))
        assertNull("同名目标无需改写", HqlEntityNameRewrite.rewrittenText("from WmsInventory", "WmsInventory", "WmsInventory"))
    }

    // ------------------------------------------------------------------
    // 定位 + 落盘：Java 载体
    // ------------------------------------------------------------------

    /** Java 载体：定位到变量初始化式里的 HQL 字面量并改写；文件其余内容逐字不变。 */
    fun testJavaCarrierRewritesOnlyTargetLiteral() {
        val file = javaFile(
            """
            // P3 说明：这一行注释里也写着 WmsInventory，必须原样保留
            class DaoQueryUse {
                private static final String OTHER = "FROM WmsInventory2 x";
                void load(CommonDao commonDao) {
                    String hql = "FROM WmsInventory w WHERE w.boxNo = :boxNo";
                    commonDao.findByQuery(hql, "boxNo", boxNo);
                }
            }
            """,
        )
        val target = HqlEntityNameRewrite.locateTarget(firstMethod(file), "WmsInventory")
        assertNotNull("应定位到 HQL 字面量", target)

        assertTrue(HqlEntityNameRewrite.apply(project, target!!, "WmsInventory", "cn.song.a.WmsInventory"))

        val text = documentText(file)
        assertTrue(text, text.contains("String hql = \"FROM cn.song.a.WmsInventory w WHERE w.boxNo = :boxNo\";"))
        assertTrue("注释里的同名文本不得被改：$text", text.contains("// P3 说明：这一行注释里也写着 WmsInventory，必须原样保留"))
        assertTrue("同文件另一个字符串不得被改：$text", text.contains("private static final String OTHER = \"FROM WmsInventory2 x\";"))
        assertTrue("调用行不得被改：$text", text.contains("commonDao.findByQuery(hql, \"boxNo\", boxNo);"))
    }

    // ------------------------------------------------------------------
    // 定位 + 落盘：Kotlin 载体
    // ------------------------------------------------------------------

    /** Kotlin 载体：同上口径（`val hql = "…"` 形态，`FROM` 出现两次也要全换）。 */
    fun testKotlinCarrierRewritesOnlyTargetLiteral() {
        val file = kotlinFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao): List<Any> {
                    val hql = "FROM WmsInventory w WHERE w.id IN (SELECT x.id FROM WmsInventory x)"
                    return commonDao.findByQuery(hql, "boxNo", boxNo)
                }
            }
            """,
        )
        val target = HqlEntityNameRewrite.locateTarget(file, "WmsInventory")
        assertNotNull("应定位到 Kotlin 字符串模板", target)

        assertTrue(HqlEntityNameRewrite.apply(project, target!!, "WmsInventory", "cn.song.jarlib.WmsInventory"))

        val text = documentText(file)
        assertTrue(
            text,
            text.contains(
                "val hql = \"FROM cn.song.jarlib.WmsInventory w WHERE w.id IN " +
                    "(SELECT x.id FROM cn.song.jarlib.WmsInventory x)\"",
            ),
        )
        assertTrue("方法其余内容不得被改：$text", text.contains("return commonDao.findByQuery(hql, \"boxNo\", boxNo)"))
    }

    /** 插值/转义模板不参与改写：源码文本与运行值不等价，定位直接落空（宁可不给按钮）。 */
    fun testKotlinInterpolatedTemplateIsNotLocated() {
        val file = kotlinFile(
            """
            class DaoQueryUse {
                fun load(commonDao: CommonDao, suffix: String): List<Any> {
                    val hql = "FROM WmsInventory ${'$'}suffix w"
                    return commonDao.findByQuery(hql, "boxNo", boxNo)
                }
            }
            """,
        )
        assertNull(HqlEntityNameRewrite.locateTarget(file, "WmsInventory"))
    }

    /** 字面量已被用户改过（偏移失效）时放弃改写，不按旧偏移硬改。 */
    fun testStaleTargetIsNotApplied() {
        val file = javaFile(
            """
            class DaoQueryUse {
                void load(CommonDao commonDao) {
                    String hql = "FROM WmsInventory w";
                    commonDao.findByQuery(hql, "boxNo", boxNo);
                }
            }
            """,
        )
        val target = HqlEntityNameRewrite.locateTarget(firstMethod(file), "WmsInventory")!!
        val document = PsiDocumentManager.getInstance(project).getDocument(file)!!
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            document.insertString(target.contentStart, "  ")
        }
        PsiDocumentManager.getInstance(project).commitDocument(document)

        assertFalse(HqlEntityNameRewrite.apply(project, target, "WmsInventory", "cn.song.a.WmsInventory"))
    }

    // ------------------------------------------------------------------
    // 动作清单：定位不到就不挂
    // ------------------------------------------------------------------

    /** 定位不到 HQL 字面量（来源不是 DAO HQL 预览）⇒ 动作清单为空，通知保持既有纯文案。 */
    fun testNoActionsWhenTargetMissing() {
        val actions = entityNameFqnActions(listOf("cn.song.a.WmsInventory", "cn.song.jarlib.WmsInventory"), null) { _, _ ->
            fail("定位不到字面量时不得挂动作，更不得在点击时改写")
        }
        assertTrue("定位不到字面量时动作清单必须为空（实际 ${actions.map { it.fqn }}）", actions.isEmpty())
    }

    /** 定位成功 ⇒ 每个候选一枚动作，标题带该候选 FQN，点击把**该 FQN** 交给改写。 */
    fun testOneActionPerCandidateWiredToItsFqn() {
        val file = javaFile(
            """
            class DaoQueryUse {
                void load(CommonDao commonDao) {
                    String hql = "FROM WmsInventory w";
                    commonDao.findByQuery(hql, "boxNo", boxNo);
                }
            }
            """,
        )
        val target = HqlEntityNameRewrite.locateTarget(firstMethod(file), "WmsInventory")!!

        val actions = mutableListOf<EntityNameFqnAction>()
        val applied = mutableListOf<String>()
        actions += entityNameFqnActions(
            listOf("cn.song.jarlib.WmsInventory", "cn.song.a.WmsInventory", "cn.song.a.WmsInventory", null),
            target,
        ) { _, fqn -> applied += fqn }

        assertEquals(
            "候选去重后按 FQN 排序，各一枚动作",
            listOf("cn.song.a.WmsInventory", "cn.song.jarlib.WmsInventory"),
            actions.map { it.fqn },
        )
        for (action in actions) {
            val title = MpSqlVisualizerBundle.message(action.titleKey, action.fqn)
            assertTrue("动作标题应含候选 FQN：$title", title.contains(action.fqn))
            assertFalse("动作标题不得漏出裸 key：$title", title.contains("preview."))
            action.run()
        }
        assertEquals(listOf("cn.song.a.WmsInventory", "cn.song.jarlib.WmsInventory"), applied)
    }

    /** 定位入口的三种「不可用」输入：无上下文 / 空实体名 / 文件里没有 HQL 字面量。 */
    fun testLocateTargetWithoutContextIsNull() {
        assertNull("无上下文不定位", HqlEntityNameRewrite.locateTarget(null, "WmsInventory"))
        assertNull("空实体名不得定位", HqlEntityNameRewrite.locateTarget(javaFile("class A {}"), ""))
        assertNull("没有 HQL 字面量就没有动作", HqlEntityNameRewrite.locateTarget(javaFile("class A {}"), "WmsInventory"))
    }
}
