package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/**
 * LESSONS L76 的**行为**执行者：抗抖动缓存的**收回条件**必须落在「查询成功且确认不存在」，
 * 不能靠「返回空」判。
 *
 * 规则原文三条推论：
 * ① 「返回值是否为空」不能当判据——它既可能是「确定没有」也可能是「这次没算完」；
 * ② 内部实现要把这个区分**显式化**（三态 `Found / Absent / Unknown`），而不是靠调用方猜；
 * ③ **取消（`ProcessCanceledException`）永远算「没算完」，不得当作「不存在」**。
 *
 * 证据形态（2026-11-16 同一功能一个下午两轮报障）：正缓存只进不出 ⇒ 用户把
 * `User.xml` 的 `namespace="User"` 改掉后**图标不消失**，缓存给已不存在的目标续命。
 *
 * ## 本类钉什么
 *
 * | 用例 | 判据 |
 * |---|---|
 * | 真实索引 Found → 改 namespace → **Absent**（不是 Unknown、不是空 Found） | 收回判据的唯一合法来源 |
 * | `Absent` 与 `Unknown` 是**两个不同状态**；折叠口径（`resolveStatementAnchors`）对两者都给空 | 推论①②：空返回不承载语义 |
 * | 查询抛 `ProcessCanceledException` ⇒ **原样上抛**，不得折成 Absent/Unknown | 推论③ |
 * | 端到端：真实改 namespace 后 provider **摘图标并收回正缓存** | 用户报障形态 |
 *
 * ## 与既有用例的分工
 *
 * `IbatisNavigationLineMarkerProvidersTest.testF1i_*` 已用测试缝钉住 Found/Unknown/Absent 三态的
 * provider 行为；本类补的是**推论③（取消语义）**与**真实索引下的端到端收回**（既有用例的 Absent 走
 * `lookupOverrideForTest`，没覆盖「真查询成功但目标没了」这条链）。
 *
 * ## 不覆盖面
 *
 * - 不覆盖 `IndexNotReadyException` → `Unknown` 的真实触发（dumb 期在 Light 沙盒造不出来，靠 override 模拟）；
 * - 不覆盖 MyBatis 3 侧同形态（`MapperXmlLocator.locateOrUnknown` / `resolvedStatementKeys`），
 *   那边由 `MapperNavigationLineMarkerProvidersTest.testF1JavaLocate*` 覆盖。
 */
class L76PositiveCacheEvictionTest : BasePlatformTestCase() {

    private val javaToXml = IbatisJavaToXmlLineMarkerProvider()

    override fun setUp() {
        super.setUp()
        IbatisXmlStatementTargets.resetPerfLogForTest()
        IbatisJavaToXmlLineMarkerProvider.resetResolvedCacheForTest()
        IbatisXmlStatementTargets.lookupOverrideForTest = null
        PluginSettings.getInstance().state.showGutterIcon = true
        PluginSettings.getInstance().state.gutterGroupMapperXml = true
        PluginSettings.getInstance().state.ibatisXmlEnabled = true
    }

    override fun tearDown() {
        try {
            IbatisXmlStatementTargets.lookupOverrideForTest = null
            IbatisJavaToXmlLineMarkerProvider.resetResolvedCacheForTest()
            IbatisXmlStatementTargets.resetPerfLogForTest()
            PluginSettings.getInstance().state.showGutterIcon = true
            PluginSettings.getInstance().state.gutterGroupMapperXml = true
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun addSqlMap(namespace: String = "user"): PsiFile = myFixture.addFileToProject(
        "sqlmap/User.xml",
        """
        <sqlMap namespace="$namespace">
          <select id="selectById">SELECT ID FROM T_USER WHERE ID = #id#</select>
        </sqlMap>
        """.trimIndent(),
    )

    private fun addDao(): PsiFile = myFixture.addFileToProject(
        "com/demo/UserDao.java",
        """
        package com.demo;
        public class UserDao {
            private Object client;
            public Object byDotted(String p) { return client.queryForObject("user.selectById", p); }
        }
        """.trimIndent(),
    )

    /** 该调用点上的全部 marker（跳转 + 预览两枚）。 */
    private fun markersAtCall(dao: PsiFile, literal: String): List<LineMarkerInfo<*>> {
        val literalExpr = PsiTreeUtil.findChildrenOfType(dao, PsiLiteralExpression::class.java)
            .first { it.value == literal }
        val elements = PsiTreeUtil.collectElements(dao) { it.firstChild == null }.toMutableList()
        val result = mutableListOf<LineMarkerInfo<*>>()
        javaToXml.collectSlowLineMarkers(elements, result)
        return result.filter { info -> isAt(info.element, literalExpr) }
    }

    private fun isAt(element: PsiElement?, literal: PsiLiteralExpression): Boolean {
        if (element == null) return false
        if (element.parent === literal) return true
        // 锚 = 方法名 identifier：其外层调用表达式的首参就是该字面量
        val call = PsiTreeUtil.getParentOfType(element, com.intellij.psi.PsiMethodCallExpression::class.java)
            ?: return false
        return call.argumentList.expressions.firstOrNull() === literal
    }

    private fun renameNamespace(sqlMap: PsiFile, from: String, to: String) {
        val vf = sqlMap.virtualFile
        WriteAction.run<RuntimeException> {
            VfsUtil.saveText(vf, VfsUtil.loadText(vf).replace("namespace=\"$from\"", "namespace=\"$to\""))
        }
    }

    private fun cacheKey(statementId: String): String =
        IbatisJavaToXmlLineMarkerProvider.cacheKey(project, statementId, null)

    // ------------------------------------------------------------------
    // 推论①②：三态必须显式，空返回不承载语义
    // ------------------------------------------------------------------

    /**
     * 真实索引：`Found` →（改 namespace）→ **`Absent`**。
     *
     * 「查询成功执行、且候选面确认没有该目标」是收回的唯一合法来源；若这里返回 `Unknown`（把
     * 「确定没有」当「没算完」），图标会永不过期——正是 P2.1 用户报障。
     */
    fun testRealIndexReportsAbsentAfterNamespaceRenamed() {
        val sqlMap = addSqlMap("user")
        val before = IbatisXmlStatementTargets.lookupStatementAnchors(project, "user.selectById", null)
        assertTrue("改名前必须 Found：$before", before is IbatisXmlStatementTargets.Found)

        renameNamespace(sqlMap, "user", "userRenamed")

        val after = IbatisXmlStatementTargets.lookupStatementAnchors(project, "user.selectById", null)
        assertEquals(
            "改名后必须是 Absent（查询成功且确认不存在），不得是 Unknown 或空 Found",
            IbatisXmlStatementTargets.Absent.ABSENT,
            after,
        )
    }

    /** `Absent` 与 `Unknown` 是两个**不同**状态，且折叠口径对两者都给空——空列表不能当收回判据。 */
    fun testAbsentAndUnknownAreDistinctStatesButBothCollapseToEmpty() {
        val absent = IbatisXmlStatementTargets.Absent.ABSENT
        val unknown = IbatisXmlStatementTargets.Unknown.UNKNOWN
        assertNotEquals("「确定没有」与「没算完」必须是两个状态（推论②）", absent, unknown)

        IbatisXmlStatementTargets.lookupOverrideForTest = { _, _, _ -> IbatisXmlStatementTargets.Absent.ABSENT }
        val absentAnchors = IbatisXmlStatementTargets.resolveStatementAnchors(project, "user.selectById")
        IbatisXmlStatementTargets.lookupOverrideForTest = { _, _, _ -> IbatisXmlStatementTargets.Unknown.UNKNOWN }
        val unknownAnchors = IbatisXmlStatementTargets.resolveStatementAnchors(project, "user.selectById")

        assertEquals("折叠口径：Absent ⇒ 空", emptyList<TextRange>(), absentAnchors.map { it.textRange })
        assertEquals("折叠口径：Unknown ⇒ 空", emptyList<TextRange>(), unknownAnchors.map { it.textRange })
        assertEquals(
            "两者在折叠口径下读数完全一样 ⇒ 任何调用方都不得用「返回空」判收回（推论①）",
            absentAnchors.size,
            unknownAnchors.size,
        )
    }

    // ------------------------------------------------------------------
    // 推论③：取消永远算「没算完」，不得当作「不存在」
    // ------------------------------------------------------------------

    /** 查询抛 `ProcessCanceledException` ⇒ 原样上抛；不得被折成 Absent/Unknown（那会把图标永久摘掉）。 */
    fun testProcessCanceledIsNotTreatedAsAbsent() {
        IbatisXmlStatementTargets.lookupOverrideForTest = { _, _, _ ->
            throw ProcessCanceledException()
        }
        try {
            IbatisXmlStatementTargets.lookupStatementAnchors(project, "user.selectById", null)
            fail("取消必须原样上抛——折成 Absent 会让本趟作废变成「目标不存在」")
        } catch (expected: ProcessCanceledException) {
            // 期望路径
        } finally {
            IbatisXmlStatementTargets.lookupOverrideForTest = null
        }
    }

    // ------------------------------------------------------------------
    // 端到端：真实改 namespace ⇒ 摘图标 + 收回正缓存
    // ------------------------------------------------------------------

    /**
     * 用户报障形态：先解析成功（入正缓存、出两枚图标）→ 改掉 namespace → 慢趟必须**摘图标并收回缓存**。
     *
     * 把 provider 的 `Absent -> remove(...)` 摘掉，本用例必红（图标靠缓存续命）。
     */
    fun testRenamedNamespaceEvictsPositiveCacheAndRemovesMarkers() {
        val sqlMap = addSqlMap("user")
        val dao = addDao()

        assertEquals("前置：解析成功应出两枚图标（跳转 + 预览）", 2, markersAtCall(dao, "user.selectById").size)
        assertTrue(
            "前置：解析成功必须记入正缓存",
            IbatisJavaToXmlLineMarkerProvider.RESOLVED_IBATIS_KEYS.contains(cacheKey("user.selectById")),
        )

        renameNamespace(sqlMap, "user", "userRenamed")

        assertEquals(
            "真实改 namespace 后图标必须消失（缓存不得给已不存在的目标续命）",
            0,
            markersAtCall(dao, "user.selectById").size,
        )
        assertFalse(
            "确定不存在必须收回正缓存",
            IbatisJavaToXmlLineMarkerProvider.RESOLVED_IBATIS_KEYS.contains(cacheKey("user.selectById")),
        )
    }

    /** 冷窗反例（对照）：`Unknown` 时缓存命中仍必须出图标——「没算完」不得摘已确认的图标。 */
    fun testUnknownKeepsMarkersAndCache() {
        IbatisJavaToXmlLineMarkerProvider.RESOLVED_IBATIS_KEYS.add(cacheKey("user.selectById"))
        IbatisXmlStatementTargets.lookupOverrideForTest = { _, _, _ -> IbatisXmlStatementTargets.Unknown.UNKNOWN }
        val dao = addDao()
        addSqlMap("user")

        assertEquals("Unknown（没算完）时缓存命中必须照常出图标", 2, markersAtCall(dao, "user.selectById").size)
        assertTrue(
            "Unknown 不得动缓存",
            IbatisJavaToXmlLineMarkerProvider.RESOLVED_IBATIS_KEYS.contains(cacheKey("user.selectById")),
        )
    }
}
