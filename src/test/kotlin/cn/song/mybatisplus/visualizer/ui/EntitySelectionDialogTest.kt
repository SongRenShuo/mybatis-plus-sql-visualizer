package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.psi.EntityClassFinder
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiClass
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

/**
 * 实体类选择弹窗测试（手动选择实体类：自动推断兜底 + 多表一次多选）。
 *
 * 覆盖弹窗核心纯逻辑（构造渲染/预选/清除/确定回调）；Goto Class 弹窗交互为平台组件，
 * Light 环境不可测（候选实体经 configureByText 构造）。
 */
class EntitySelectionDialogTest : BasePlatformTestCase() {

    private fun entityClass(name: String): PsiClass {
        val file = myFixture.configureByText(
            "$name.java",
            "public class $name { private Long id; }",
        )
        return PsiTreeUtil.findChildOfType(file, PsiClass::class.java)!!
    }

    fun testRowsPreSelectFirstCandidate() {
        val main = entityClass("AccountRoleRelEntity")
        val sub = entityClass("Address")
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 sys_account_role_rel", listOf(main)),
                EntitySelectionDialog.TableRow("t1", "联表 t1 address", listOf(sub)),
                EntitySelectionDialog.TableRow("t2", "联表 t2 org", emptyList()),
            ),
        ) {}
        assertEquals("自动候选应预选第一个", main, dialog.selectedForTest(EntitySelectionDialog.MAIN_KEY))
        assertEquals("副表自动候选同样预选", sub, dialog.selectedForTest("t1"))
        assertNull("无候选行应保持未指定", dialog.selectedForTest("t2"))
    }

    fun testDoOKActionCollectsSelections() {
        val main = entityClass("AccountRoleRelEntity")
        val sub = entityClass("Address")
        var result: Map<String, PsiClass?>? = null
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 sys_account_role_rel", listOf(main)),
                EntitySelectionDialog.TableRow("t1", "联表 t1 address", listOf(sub)),
            ),
        ) { result = it }
        dialog.doOKAction()
        assertNotNull("确认应触发回调", result)
        assertEquals("主表行应携带选中实体", main, result!![EntitySelectionDialog.MAIN_KEY])
        assertEquals("副表行应携带选中实体", sub, result!!["t1"])
    }

    fun testClearSelectionFallsBackToNull() {
        val main = entityClass("AccountRoleRelEntity")
        var result: Map<String, PsiClass?>? = null
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 sys_account_role_rel", listOf(main)),
                EntitySelectionDialog.TableRow("t1", "联表 t1 address", emptyList()),
            ),
        ) { result = it }
        assertEquals("清除前预选自动候选", main, dialog.selectedForTest(EntitySelectionDialog.MAIN_KEY))
        dialog.clearSelectionForTest(EntitySelectionDialog.MAIN_KEY)
        assertNull("清除后该行回落未指定", dialog.selectedForTest(EntitySelectionDialog.MAIN_KEY))
        dialog.doOKAction()
        assertNotNull(result)
        assertNull("清除行回调应为 null（调用方回落字符串列名）", result!![EntitySelectionDialog.MAIN_KEY])
    }

    // ------------------------------------------------------------------
    // T-EntityDialogPreselectLabel：预选必须**显示**出来（钉标签文本，不只钉状态）
    //
    // 旧用例只断言 selectedForTest（状态），所以「状态层预选了、显示层没刷新」这条
    // bug 一直逃逸：createCenterPanel 里 buildRow 先跑（内部 refreshRow 读 selections
    // 还是 null），赋值在后且此后无 refresh ⇒ 标签永久停在「未指定」。
    // ------------------------------------------------------------------

    /** 占位文案（= 「未指定（回落字符串列名）」）：标签停在它上面就是显示层没刷新。 */
    private fun noneLabel(): String = MpSqlVisualizerBundle.message("dialog.selectEntity.none")

    fun testPreselectedLabelShowsOnlyCandidate() {
        val main = entityClass("DeviceInfoEntity")
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 car_device_info", listOf(main)),
            ),
        ) {}

        val label = dialog.selectionLabelForTest(EntitySelectionDialog.MAIN_KEY)
        assertNotNull("预选行必须有标签", label)
        assertNotEquals("单候选行标签不得停在未指定", noneLabel(), label)
        // 标签取简单类名，全限定名放 tooltip（refreshRow 的既有口径）——两者都指向同一候选
        assertEquals("标签应显示预选候选", "DeviceInfoEntity", label)
        assertEquals("tooltip 应携带该候选全限定名", main.qualifiedName, dialog.selectionLabelToolTipForTest(EntitySelectionDialog.MAIN_KEY))
    }

    fun testPreselectedLabelShowsFirstCandidateWhenMultiple() {
        val first = entityClass("AddressDO")
        val second = entityClass("AddressEntity")
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow("t1", "联表 t1 user_address", listOf(first, second)),
            ),
        ) {}

        val label = dialog.selectionLabelForTest("t1")
        assertNotEquals("多候选行标签不得停在未指定", noneLabel(), label)
        assertEquals("标签应显示第一个候选", "AddressDO", label)
        assertEquals("状态与显示一致", first, dialog.selectedForTest("t1"))
    }

    fun testLabelFallsBackToNoneWhenNoCandidate() {
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow("t2", "联表 t2 org", emptyList()),
            ),
        ) {}

        assertEquals("无候选行标签应为未指定占位", noneLabel(), dialog.selectionLabelForTest("t2"))
        assertNull("无候选行不应有 tooltip", dialog.selectionLabelToolTipForTest("t2"))
    }

    fun testLabelReturnsToNoneAfterClear() {
        val main = entityClass("DeviceInfoEntity")
        // 刻意用「无候选 + 手选」造出非占位标签：这样本用例只钉 ✕ 清空路径，
        // 不依赖预选修复（预选 bug 在不在，本用例都该绿）。
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 car_device_info", emptyList()),
            ),
        ) {}
        assertEquals("手选前标签为未指定", noneLabel(), dialog.selectionLabelForTest(EntitySelectionDialog.MAIN_KEY))
        dialog.selectForTest(EntitySelectionDialog.MAIN_KEY, main)
        assertEquals("手选后标签显示所选类", "DeviceInfoEntity", dialog.selectionLabelForTest(EntitySelectionDialog.MAIN_KEY))

        dialog.clearSelectionForTest(EntitySelectionDialog.MAIN_KEY)

        assertEquals("✕ 清空后标签应回未指定", noneLabel(), dialog.selectionLabelForTest(EntitySelectionDialog.MAIN_KEY))
        assertNull("✕ 清空后 tooltip 应清掉", dialog.selectionLabelToolTipForTest(EntitySelectionDialog.MAIN_KEY))
        assertNull("✕ 清空后状态为未指定", dialog.selectedForTest(EntitySelectionDialog.MAIN_KEY))
    }

    fun testLabelFollowsManualSelection() {
        val manual = entityClass("ManualPickEntity")
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 car_device_info", emptyList()),
            ),
        ) {}
        assertEquals("手选前标签为未指定", noneLabel(), dialog.selectionLabelForTest(EntitySelectionDialog.MAIN_KEY))

        dialog.selectForTest(EntitySelectionDialog.MAIN_KEY, manual)

        assertEquals("手选后标签应显示所选类", "ManualPickEntity", dialog.selectionLabelForTest(EntitySelectionDialog.MAIN_KEY))
        assertEquals("手选后状态为所选类", manual, dialog.selectedForTest(EntitySelectionDialog.MAIN_KEY))
    }

    // ------------------------------------------------------------------
    // T-JarEmbedded 优化方案 2：「在依赖库中查找」显式触发
    // ------------------------------------------------------------------

    /**
     * 按钮内核跑的是**库扫描**（`runLibrarySweepNow`）——用「投递/扫描已登记」断言（light 环境里
     * 库 scope 为空，扫描条目为 0，但登记位必须被写上）。
     */
    fun testScanLibrariesRunsLibrarySweep() {
        entityClass("LegacyBooking")
        EntityClassFinder.clearLibrarySweepCache(project)
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(
                    EntitySelectionDialog.MAIN_KEY,
                    "主表 t_booking",
                    emptyList(),
                    tableName = "t_booking",
                ),
            ),
        ) {}

        // 不包 ReadAction：refreshCandidatesFromLibraries 自带分片读动作（外层再包会把读锁变回整趟持有）
        dialog.refreshCandidatesFromLibraries()

        assertTrue(
            "「在依赖库中查找」应真的跑过一次库扫描（登记位被写上）",
            EntityClassFinder.sweepDispatchedForTest(project),
        )
    }

    /**
     * 扫描结果会被用来**重解析各表候选**：注入一条「t_booking → LegacyBooking」的扫描结果后，
     * 重解析应把该实体作为该表候选（这正是「库内实体类名与表名约定不符」时用户点按钮想要的结果）。
     */
    fun testScanResultRefreshesRowCandidates() {
        val legacy = entityClass("LegacyBooking")
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(
                    EntitySelectionDialog.MAIN_KEY,
                    "主表 t_booking",
                    emptyList(),
                    tableName = "t_booking",
                ),
            ),
        ) {}

        // 注入库扫描结果（等价于「依赖库里有个 @TableName("t_booking") 的实体」）
        EntityClassFinder.seedLibrarySweepForTest(project, "t_booking", legacy)
        val refreshed = ReadAction.compute<List<EntitySelectionDialog.TableRow>, RuntimeException> {
            dialog.resolveCandidatesFromFinder()
        }

        assertEquals("重解析后该表应拿到新候选", 1, refreshed[0].candidates.size)
        assertEquals("LegacyBooking", refreshed[0].candidates[0].name)
    }

    /** 反向对照：库里没有可识别实体时，重解析后候选仍为空（不虚增候选）。 */
    fun testScanWithoutResultKeepsCandidatesEmpty() {
        entityClass("LegacyBooking")
        val dialog = EntitySelectionDialog(
            project,
            listOf(
                EntitySelectionDialog.TableRow(
                    EntitySelectionDialog.MAIN_KEY,
                    "主表 t_booking",
                    emptyList(),
                    tableName = "t_booking",
                ),
            ),
        ) {}

        EntityClassFinder.clearLibrarySweepCache(project)
        EntityClassFinder.sweepEnabledForTest = false
        try {
            val refreshed = ReadAction.compute<List<EntitySelectionDialog.TableRow>, RuntimeException> {
                dialog.resolveCandidatesFromFinder()
            }
            assertTrue("无库扫描结果时候选应保持为空", refreshed[0].candidates.isEmpty())
        } finally {
            EntityClassFinder.sweepEnabledForTest = null
        }
    }

    // ------------------------------------------------------------------
    // T4 / FR-0061：异步回填与显示刷新前复核 PsiClass.isValid
    //
    // light 测试里真实 PsiClass 很难稳定失效，这里用接口代理造「isValid=false」的替身，
    // 并给 name/qualifiedName 读取记账——读没读得到，由断言直接钉住（而非靠不崩来间接推断）。
    // ------------------------------------------------------------------

    private class InvalidClassStub {
        val nameReads = AtomicInteger()
        val qualifiedNameReads = AtomicInteger()

        fun psiClass(): PsiClass = Proxy.newProxyInstance(
            PsiClass::class.java.classLoader,
            arrayOf(PsiClass::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "isValid" -> false
                "getName" -> { nameReads.incrementAndGet(); "DeadEntity" }
                "getQualifiedName" -> { qualifiedNameReads.incrementAndGet(); "com.dead.DeadEntity" }
                "toString" -> "DeadEntity(invalid)"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                else -> null
            }
        } as PsiClass
    }

    fun testResolveQualifiedNameSkipsInvalidPsiClass() {
        val dialog = EntitySelectionDialog(project, emptyList()) {}
        val stub = InvalidClassStub()

        val info = dialog.resolveQualifiedNameForTest(stub.psiClass())

        assertNull("失效 PsiClass 不得产出显示信息", info)
        assertEquals("失效时必须先短路，不得读 name", 0, stub.nameReads.get())
        assertEquals("失效时必须先短路，不得读 qualifiedName", 0, stub.qualifiedNameReads.get())
    }

    fun testResolveQualifiedNameStillReadsValidPsiClass() {
        val dialog = EntitySelectionDialog(project, emptyList()) {}
        val valid = entityClass("LiveEntity")

        val info = dialog.resolveQualifiedNameForTest(valid)

        assertNotNull("有效 PsiClass 的正常读数不得被改动", info)
        assertEquals("LiveEntity", info!!.first)
        assertEquals(valid.qualifiedName, info.second)
    }

    fun testInvalidPsiClassDoesNotCrashRowRefresh() {
        val dialog = EntitySelectionDialog(
            project,
            listOf(EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 t_dead", emptyList())),
        ) {}

        // 与 Goto Class 回调同一路径：selectForTest → applySelection → refreshRow → 名字解析
        dialog.selectForTest(EntitySelectionDialog.MAIN_KEY, InvalidClassStub().psiClass())

        assertEquals("失效实体不崩，显示层回落到占位符", "?", dialog.selectionLabelForTest(EntitySelectionDialog.MAIN_KEY))
        assertNull("失效实体不应产出 tooltip", dialog.selectionLabelToolTipForTest(EntitySelectionDialog.MAIN_KEY))
    }

    fun testDropInvalidCandidatesKeepsOnlyValidOnes() {
        val dialog = EntitySelectionDialog(project, emptyList()) {}
        val valid = entityClass("LiveEntity")
        val dead = InvalidClassStub().psiClass()
        val rows = listOf(
            EntitySelectionDialog.TableRow(EntitySelectionDialog.MAIN_KEY, "主表 t_live", listOf(valid, dead)),
            EntitySelectionDialog.TableRow("t_dead", "联表 t_dead", listOf(dead)),
            EntitySelectionDialog.TableRow("t_empty", "联表 t_empty", emptyList()),
        )

        val kept = dialog.dropInvalidCandidates(rows)

        assertEquals("行数与原顺序保持不变", listOf("", "t_dead", "t_empty"), kept.map { it.key })
        assertEquals("有效候选保留且顺序不变", listOf(valid), kept[0].candidates)
        assertTrue("全失效候选行应剔除干净", kept[1].candidates.isEmpty())
        assertTrue("原本空候选行仍为空", kept[2].candidates.isEmpty())
        assertEquals("原 rows 不被就地改动", 2, rows[0].candidates.size)
    }
}
