package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.fixture.DemoLayout
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File

/**
 * T-DemoPreviewAnchorGuard / D1：demo 复现模块 `code-naming-embedded-demo` 的预览锚点门禁。
 *
 * ## 为什么要有这个类
 *
 * `grep -rln "code-naming-embedded-demo" src/test/kotlin` 曾**全仓 0 命中**——这套语料从来不被
 * 测试引用，于是 2026-12-04 晚 IDE 里误发的按键把它改坏了（`WmsShellQueryService.java` 的类型被
 * 断成 `List<WmsInventoryShe` / `ll>`），`git status` 从干净变 `M`，CI 依旧全绿。后果不是「测试少了
 * 一条」，而是**四个入口同时静默**：
 *
 *  - 行号槽 gutter 图标熄灭；
 *  - 右键「Convert To SQL」/ `Alt+Shift+Ctrl+C` 落「未找到」；
 *  - 方法行锚点失效。
 *
 * 计划里的归因链条落在 [cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator]：
 * `PsiTreeUtil.getParentOfType(call, PsiMethod::class.java) ?: return null` —— 文件语法一坏就
 * 拿不到宿主 `PsiMethod`，`locate` 返回 null，下面的 provider 与 action 全部按「不是 HQL 调用」处理。
 * 这是**正确的**故障自愈（半截预览比没有更糟），所以不能靠改产品代码来兜。
 *
 * ## 两道门的分工（反向验证实测改写，别按直觉猜）
 *
 * 反向验证把两种损坏各跑了一遍，读数与计划预期**不完全一致**，本类按实测建门：
 *
 * | 损坏形态 | 实测读数 | 抓住它的门 |
 * |---|---|---|
 * | 断行 `List<WmsInventoryShe` / `ll>` | 图标**仍是 1 枚**（容错解析器把折断处恢复出来，`PsiMethod` 照样造得出来、`locate` 非 null） | 只有[语法健康门][assertCorpusSyntaxHealthy]（4 处 `PsiErrorElement`） |
 * | 只改 qualifier `commonDao` → `helper` | 图标**仍是 1 枚**（方法名层 `query` 仍命中，名字层是冗余的） | —— |
 * | qualifier + 方法名都改（`helper.fetch`） | 该文件里已无 `findByQuery` 调用 leaf → 用例红 | 调用 leaf 计数 |
 *
 * 结论：**图标数抓不住语料断行**，语料断行必须显式看 `PsiErrorElement`。两道门一起才是计划 §四
 * 判据 2 要的效果。
 *
 * ## 读数口径（重要，别按字面误读）
 *
 * `CustomDaoHqlGutterLineMarkerProvider` 锚在**调用行的方法名 leaf**（`commonDao.findByQuery` 的
 * `findByQuery`），**不是**宿主方法定义名（`findAvailableInventory`）的 leaf——provider 自己的
 * KDoc 写明了这一点（「与 HqlGutterLineMarkerProvider 锚定在宿主 PsiMethod 名不同」）。
 *
 * 因此「`findAvailableInventory` 恰 1 枚」在本类里的读数口径是：
 * **该宿主方法体内那一处 `findByQuery` 调用 leaf 恰 1 枚图标**，并且先断言「这个调用 leaf 的宿主
 * `PsiMethod` 名 = `findAvailableInventory`」——两件事一起钉，语料被整理成别的宿主方法时读数也会红。
 *
 * ## 夹具来源
 *
 * 直接读 demo 仓（同机兄弟目录）的**真实源文件**，不复制源码进测试：
 * 副本一定会和真语料跑偏，那就又制造一个「副本不同步」的坑。demo 仓不在场（CI 只 clone 插件仓、
 * 外部贡献者本机没有该仓）时**显式打印原因并跳过**，不静默绿（口径同
 * [cn.song.mybatisplus.visualizer.sql.verify.DialectDocTableGuardTest] 的 `docsRoot()`）。
 */
class DemoCodeNamingReproAnchorTest : BasePlatformTestCase() {

    /** demo 仓的兄弟目录名（与主仓同级）。 */
    private val demoRepoName = "mybatis-plus-sql-visualizer-demo"

    /** 本券看住的语料模块。 */
    private val corpusModule = "code-naming-embedded-demo"

    /** 语料 1：qualifier `commonDao` + 首参**内联拼接**（`"..." + "..."`）。 */
    private val daoServicePath =
        "$corpusModule/src/main/java/cn/song/codenaming/dao/WmsQueryService.java"

    /** 语料 2：同一调用形态，但首参是局部变量承载（2026-12-04 被断行的就是这个文件）。 */
    private val shellServicePath =
        "$corpusModule/src/main/java/cn/song/codenaming/shellparent/WmsShellQueryService.java"

    /** 只看自定义 DAO HQL 这一条入口；别的 provider 是否亮图标不在本券范围。 */
    private val providers = listOf(CustomDaoHqlGutterLineMarkerProvider())

    // ------------------------------------------------------------------
    // 夹具定位（demo 仓不在场 → skip，且必须打印原因）
    // ------------------------------------------------------------------

    /**
     * demo 仓根；不在场返回 null（调用方 [skipOrNull] 打印原因后跳过）。
     *
     * 候选顺序：显式配置（`MPV_DEMO_ROOT` 环境变量 / `mpDemoProjectDir` 系统属性，与仓内既有
     * `DataSourceSelectorIntegrationTest` 同口径）→ 从 `user.dir` 逐层上溯，每层试「本级同名目录」与
     * 「本级的兄弟目录」。
     *
     * 逐层上溯是必须的：**工作树**里仓库根在 `.worktrees/<名>/`，比主仓深两层，`../mybatis-plus-
     * sql-visualizer-demo` 会指到 `.worktrees/mybatis-plus-sql-visualizer-demo`（不存在）。
     * `WrapperRealWorldDemoPreviewTest` 2026-12-01 踩过同一个坑（少一条回退路径 → 用例全 SKIP 却报绿）。
     * 这里不用硬编码 `../../../`，上溯写法对主仓与任意深度工作树都成立。
     */
    private fun demoRoot(): File? {
        val configured = listOfNotNull(
            System.getenv("MPV_DEMO_ROOT"),
            System.getProperty("mpDemoProjectDir"),
        ).map { File(it).absoluteFile }
        return (configured + walkUpCandidates())
            .firstOrNull { DemoLayout.resolveIn(it, corpusModule).isDirectory }
    }

    private fun walkUpCandidates(): List<File> {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .take(6)
            .flatMap { dir ->
                listOf(dir, dir.parentFile).filterNotNull().map { File(it, demoRepoName) }
            }
            .map { it.absoluteFile }
            .distinct()
            .toList()
    }

    /** demo 仓不在场时打印原因并返回 null（本仓口径：跳过要留痕，不能静默当绿）。 */
    private fun skipOrNull(): File? {
        val root = demoRoot()
        if (root == null) {
            println(
                "[DemoCodeNamingReproAnchorTest] SKIP: demo 仓（$demoRepoName/$corpusModule）不在场，" +
                    "跳过 code-naming-embedded-demo 预览锚点门禁。" +
                    "已尝试的候选：${walkUpCandidates().joinToString { it.path }}；" +
                    "如需强制指定请设 MPV_DEMO_ROOT。",
            )
        }
        return root
    }

    // ------------------------------------------------------------------
    // 断言骨架
    // ------------------------------------------------------------------

    /** 方法名 leaf：父节点必须是方法名引用（与 provider 的锚点判定同构）。 */
    private fun callLeaves(methodName: String): List<PsiIdentifier> =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiIdentifier::class.java)
            .filter { it.parent is PsiReferenceExpression && it.text == methodName }

    private fun iconCount(leaf: PsiIdentifier): Int = providers.count { it.getLineMarkerInfo(leaf) != null }

    private fun loadCorpus(demo: File, relPath: String) {
        // relPath 保留「模块/src/...」形态供读数文案使用；实际落盘按布局表补族前缀。
        val tail = relPath.removePrefix("$corpusModule/")
        val file = File(demo, "${DemoLayout.relativePath(demo, corpusModule)}/$tail")
        assertTrue("demo 语料应存在: ${file.absolutePath}", file.isFile)
        myFixture.configureByText(file.name, file.readText())
    }

    /**
     * 语料**语法健康**门禁（实测补的门，见下）。
     *
     * 2026-12-04 事故形态是把类型断成两行：
     * `public List<WmsInventoryShe` / `ll> findInvByBoxNo(...)`。**反向验证实测**：IntelliJ 的容错
     * 解析器在工作台上会把这一处恢复成「类型 + 错误元素」，`PsiMethod` 仍然造出来，于是
     * `CustomDaoHqlLocator.locate` 照样返回非 null、图标读数**仍是 1 枚**（读数没掉）。
     *
     * 也就是说**光看图标数抓不住这种语料损坏**——图标数只能抓住「名字层被改名」这一类。语料被
     * 断行这一类必须显式看 `PsiErrorElement`。两道门一起，才是计划 §四 判据 2 想要的东西。
     */
    private fun assertCorpusSyntaxHealthy(relPath: String) {
        val errors = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiErrorElement::class.java)
        val described = errors.map { e -> "[${e.errorDescription}] @${e.textRange.startOffset} 「${e.text.take(40)}」" }
        println("[DemoCodeNamingReproAnchorTest] 语法读数: $relPath 错误元素 ${errors.size} 处")
        assertTrue(
            "$relPath 语料语法已损坏（${errors.size} 处错误元素）——这正是 2026-12-04 事故形态：" +
                "类型被断成两行后四个入口的体验都会退化。逐处读数：${described.joinToString("；")}",
            errors.isEmpty(),
        )
    }

    /**
     * 正向读数：`relPath` 里位于 `hostMethod` 方法体内的 `callName` 调用**恰 1 枚**预览图标，
     * 且承载它的语料**语法健康**。
     *
     * 宿主 `PsiMethod` 解析不到时单独给一条清晰的失败信息：语法损坏更严重（折断处落在方法头上）时
     * `locate` 会拿不到 method、四个入口一起静默，失败理由不能含混成「图标少了」。2026-12-04 那次
     * 的折断点被容错解析器接住了，改由上面那道语法健康门抓住（实测，见类 KDoc）。
     */
    private fun assertSingleAnchorInHostMethod(demo: File, relPath: String, hostMethod: String, callName: String) {
        loadCorpus(demo, relPath)
        assertCorpusSyntaxHealthy(relPath)

        val leaves = callLeaves(callName)
        assertTrue(
            "$relPath 里应含 $callName 调用（语料被改名 / 改坏？" +
                "0 = 该文件已不可预览，gutter 图标与 Convert To SQL 会同时静默）",
            leaves.isNotEmpty(),
        )
        assertEquals("$relPath 里 $hostMethod 那一处 $callName 调用应只有一只 leaf", 1, leaves.size)

        for (leaf in leaves) {
            val host = PsiTreeUtil.getParentOfType(leaf, PsiMethod::class.java)
            assertNotNull(
                "$callName 调用的宿主方法应解析成 PsiMethod——为 null 说明文件语法已坏" +
                    "（2026-12-04 事故形态：类型被断成两行），此时 CustomDaoHqlLocator 返回 null，" +
                    "图标与快捷键预览会一起静默",
                host,
            )
            assertEquals("$callName 调用应位于 $hostMethod 方法体内", hostMethod, host!!.name)
            val count = iconCount(leaf)
            // 读数留痕（与仓内「读数落盘」惯例同口径）：报告里能分清「读到的 1」与「跳过的绿」。
            println(
                "[DemoCodeNamingReproAnchorTest] 读数: $relPath # $hostMethod → $callName 图标 $count 枚" +
                    "（语料 ${File(demo, relPath).absolutePath}）",
            )
            assertEquals(
                "$hostMethod 的自定义 DAO HQL 调用应恰 1 枚预览图标（0 = 该入口静默，" +
                    "语料或名字层被改坏）：${leaf.text}",
                1,
                count,
            )
        }
    }

    // ------------------------------------------------------------------
    // 正向（demo 真实语料）
    // ------------------------------------------------------------------

    /** 语料 1：qualifier `commonDao` 的 DAO 后缀 + 首参内联拼接，两处名字层都在位 → 恰 1 枚。 */
    fun testDemo_codeNamingDao_findAvailableInventory_singleIcon() {
        val demo = skipOrNull() ?: return
        assertSingleAnchorInHostMethod(demo, daoServicePath, "findAvailableInventory", "findByQuery")
    }

    /**
     * 语料 2：首参是局部变量 `String hql = ...`（走 `PsiReferenceExpression` 跟随 initializer 分支）。
     *
     * **本用例就是 2026-12-04 事故的复现器**：把该文件第 20 行的类型断成 `List<WmsInventoryShe`
     * / `ll>` 后本用例必须红——实测**红在语法健康门**（4 处 `PsiErrorElement`），图标读数在容错
     * 解析下仍是 1 枚，详见类 KDoc 的两道门分工表。
     */
    fun testDemo_codeNamingShellParent_findInvByBoxNo_singleIcon() {
        val demo = skipOrNull() ?: return
        assertSingleAnchorInHostMethod(demo, shellServicePath, "findInvByBoxNo", "findByQuery")
    }

    // ------------------------------------------------------------------
    // 反例（内联最小夹具：语料不该有的形态，钉住不误认领）
    // ------------------------------------------------------------------

    /**
     * 反例 1：`execute(callback)` —— 实参不是字符串承载式（回调对象）。
     *
     * 覆盖两种承载者：自定义 DAO 的 `commonDao.execute(...)`（走到 `matchesHqlContent` 的字符串门控）
     * 与 HibernateTemplate 的 `hibernateTemplate.execute(...)`（`isStringLikeFirstArg` 门控，
     * `CustomDaoHqlLocator.isCustomDaoHqlCall` 的 HIBERNATE_TEMPLATE 分支对此有明文注释）。
     * 两者都不该亮图标——「execute 有个实参就认」会把回调、事务模板一类的调用全误标。
     */
    fun test反例_execute非字符串实参_zeroIcon() {
        myFixture.configureByText(
            "CallbackService.java",
            """
            public class CallbackService {
                private CommonDao commonDao;
                private HibernateTemplate hibernateTemplate;

                public void runInCallback(Runnable callback) {
                    commonDao.execute(callback);
                    hibernateTemplate.execute(callback);
                }
            }
            interface CommonDao {
                void execute(Object callback);
            }
            class HibernateTemplate {
                void execute(Object callback) { }
            }
            """.trimIndent(),
        )

        val leaves = callLeaves("execute")
        assertEquals("夹具应含两处 execute 调用（自定义 DAO + HibernateTemplate）", 2, leaves.size)
        for (leaf in leaves) {
            assertEquals(
                "execute(非字符串实参) 是回调形态，不是 HQL 承载 → 不应认领：${leaf.text}",
                0,
                iconCount(leaf),
            )
        }
    }

    /**
     * 反例 2：`selectList(<wrapper 链>)` —— 纯 MyBatis-Plus 形态，链内嵌的 SQL 串（`.inSql`）曾让
     * `SELECT ... FROM` 正则命中，凭空亮出预览图标（T-GutterDupFreeze / S1，20261008 用户真机实证）。
     *
     * qualifier 刻意用 `inventoryDao`（带 DAO 后缀、能过纯文本预筛）——这样被拒的唯一理由就是
     * 「首参不是字符串承载式」，反向验证的灵敏度才落在 S1 那道门控上，而不是预筛顺手挡掉。
     */
    fun test反例_selectList_wrapper链_zeroIcon() {
        myFixture.configureByText(
            "InventoryService.java",
            """
            public class InventoryService {
                private WmsInventoryDao inventoryDao;

                public java.util.List<Object> list() {
                    return inventoryDao.selectList(
                        new QueryWrapper<Object>()
                            .eq("warehouse_id", 1L)
                            .inSql("id", "select id from t_order"));
                }
            }
            interface WmsInventoryDao {
                java.util.List<Object> selectList(Object wrapper);
            }
            class QueryWrapper<T> {
                QueryWrapper<T> eq(String column, Object value) { return this; }
                QueryWrapper<T> inSql(String column, String sql) { return this; }
            }
            """.trimIndent(),
        )

        val leaves = callLeaves("selectList")
        assertTrue("夹具应含 inventoryDao.selectList 调用", leaves.isNotEmpty())
        for (leaf in leaves) {
            assertEquals("wrapper 链不是 HQL 承载（链内 SQL 串不得充当首参）→ 不应认领", 0, iconCount(leaf))
        }
    }

    /**
     * 反例 3：`findByQueryMaxNum(buildWrapper(), …)` —— 首参是**返回非 String 的方法调用**。
     *
     * 方法名带 `query`、qualifier 带 `Dao` 后缀，两处名字层都命中，全靠
     * `PreviewReceiverResolver.isStringLikeFirstArg` 的「返回类型必须是 String」挡住。
     * 与 `DemoEmbeddedPrefixReproAnchorTest.testDemo_embeddedPrefixRepro_nonStringArgCall_zeroIcon`
     * 互为反向：那边钉「放行返回 String 的方法」，这边钉「别把返回 wrapper 的方法一起放行」。
     */
    fun test反例_findByQueryMaxNum_非字符串首参_zeroIcon() {
        myFixture.configureByText(
            "WrapperHolderService.java",
            """
            public class WrapperHolderService {
                private CommonDao commonDao;

                public java.util.List<Object> queryAll() {
                    return commonDao.findByQueryMaxNum(
                        buildWrapper(), new String[]{"w"}, new Object[]{1}, 10);
                }

                public Object buildWrapper() {
                    return new Object();
                }
            }
            interface CommonDao {
                java.util.List<Object> findByQueryMaxNum(
                    Object wrapper, String[] names, Object[] values, int max);
            }
            """.trimIndent(),
        )

        val leaves = callLeaves("findByQueryMaxNum")
        assertTrue("夹具应含 commonDao.findByQueryMaxNum 调用", leaves.isNotEmpty())
        for (leaf in leaves) {
            assertEquals(
                "首参是返回非 String 的方法调用（wrapper 壳）→ 不应认领（防 wrapper 链误判回归）",
                0,
                iconCount(leaf),
            )
        }
    }
}
