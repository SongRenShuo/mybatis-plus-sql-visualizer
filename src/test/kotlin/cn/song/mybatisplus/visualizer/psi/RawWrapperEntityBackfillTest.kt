package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiParameter
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-RawWrapperEntity（FR-0055）：**裸 `QueryWrapper` 的实体回推**——五形态端到端契约。
 *
 * ## 断点在哪
 *
 * 用户原形（2026-12-14 站内反馈）：
 *
 * ```java
 * QueryWrapper queryWrapper = new QueryWrapper();     // 声明裸、构造也裸
 * queryWrapper.le("pr.date", date);
 * mapper.search(queryWrapper);
 * // List<Map> search(@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper);
 * ```
 *
 * 点图标不报「未找到 SQL 源」（D331 已把静默 `return null` 换成可见 warning），但**出不了 SQL**——
 * 断点不在类型判定（裸 `QueryWrapper` 照样出图标、`located = true`），在**实体解析**：
 *  1. `entityInfoFromType(变量声明类型)` 取 `parameters.firstOrNull()`，裸类型为空 ⇒ `null to null`；
 *  2. `buildChain` 那道兜底门（`detectWrapperType(variable.type) == null`）对裸 `QueryWrapper` 不成立
 *     （裸类型**能识别**），于是「声明裸、构造带泛型」（`new QueryWrapper<XxEntity>()`）的构造类型读不到；
 *  3. 消费方法形参上的 `QueryWrapper<XxEntity>` **从来没被读过**（`resolveEntityClass` 只在工厂路径生效，
 *     `consumerCallOf` 只取方法名与实参位置）。
 *
 * 本类用真实 PSI 链路 `WrapperAnchorDetector → WrapperLocator.locateWithTable → SqlPreviewService.preview`
 * 把五形态逐条钉住（判据对齐计划册 §3.2 读数表与 §七 验收口径 E1/E2/E3）。
 *
 * ## 五形态与期望（一个夹具骨架，只换声明与被调方形参）
 *
 * | 夹具 | 声明 | 被调方形参 | `table` | `preview` |
 * |---|---|---|---|---|
 * | A 用户原形 | `QueryWrapper qw = new QueryWrapper()` | `QueryWrapper<XxEntity>` | `xx_entity`（**回推**） | 真 SQL + 来历留痕 |
 * | B 双裸 | 同上 | `QueryWrapper`（裸形参） | `null` | 空 SQL + 可见 warning |
 * | C 声明泛型 | `QueryWrapper<XxEntity> qw = new QueryWrapper<>()` | 任意 | `xx_entity` | 真 SQL（P0 不得影响） |
 * | D mapper 形参锚点 | — | `QueryWrapper<XxEntity>` | — | **无图标**（T-MapperPreviewDedup 有意为之） |
 * | E 声明裸 + 构造泛型 | `QueryWrapper qw = new QueryWrapper<XxEntity>()` | 任意 | `xx_entity` | 真 SQL（P0 修复面） |
 *
 * ## 红线（计划册 §五「红线」+ L164）
 *
 *  - 回推成功时**必须能看出实体取自方法形参**（`PreviewResult.entityOrigin` + meta 行文案），
 *    别让用户以为表名是自己写的泛型；
 *  - 仍推不出时**保留可见 warning**，绝不退回 `return null`（「推断不到」≠「真的没有」）；
 *  - 多处消费给出**不同实体**时不替用户挑一个（宁可不识别，不可出错误 SQL）。
 */
class RawWrapperEntityBackfillTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    // ------------------------------------------------------------------
    // 夹具（A/B/C/E 共用骨架，只有声明与被调方参数不同）
    // ------------------------------------------------------------------

    /**
     * @param declaration `queryWrapper` 的声明语句
     * @param consumedParamType `mapper.search(...)` 形参的类型
     */
    private fun source(declaration: String, consumedParamType: String): String = """
        import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
        import com.baomidou.mybatisplus.core.toolkit.Constants;
        import org.apache.ibatis.annotations.Param;

        public class Demo {
            private XxMapper mapper;

            public void query(java.util.Date date) {
                $declaration
                queryWrapper.le("pr.date", date);
                mapper.search(queryWrapper);
            }

            interface XxMapper {
                java.util.List<XxEntity> search(@Param(Constants.WRAPPER) $consumedParamType wrapper);
            }

            static class XxEntity {
                private String code;
                private java.util.Date date;
            }
        }
    """.trimIndent()

    private fun configure(declaration: String, consumedParamType: String = "QueryWrapper<XxEntity>") {
        myFixture.configureByText("Demo.java", source(declaration, consumedParamType))
    }

    /** 被测 wrapper 变量（`queryWrapper`）。 */
    private fun wrapperVariable(): PsiLocalVariable =
        PsiTreeUtil.findChildrenOfType(myFixture.file, PsiLocalVariable::class.java)
            .first { it.name == "queryWrapper" }

    /** 消费点调用（`mapper.search(...)`）。 */
    private fun consumeCall(name: String = "search"): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    /** 端到端：真实 PSI → 定位 → 预览（面板的唯一输入；锚点 = gutter 图标所在的声明名叶子）。 */
    private fun preview(): PreviewResult? =
        SqlPreviewService(project).preview(wrapperVariable().nameIdentifier!!)

    /** 全文件 gutter 锚点（`PsiIdentifier` 叶子 == daemon 快速路径传入的元素类型）。 */
    private fun anchorLeaves(): List<String> =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiIdentifier::class.java)
            .mapNotNull { leaf -> WrapperAnchorDetector.anchorElement(leaf)?.let { leaf.text } }

    // ------------------------------------------------------------------
    // E（P0）：声明裸 + 构造带泛型 ⇒ 实体从构造类型取
    // ------------------------------------------------------------------

    fun testBareDeclarationWithGenericConstructorResolvesEntity() {
        // 修前：`:1317` 那道门以 `detectWrapperType(variable.type) == null` 为前提，裸 `QueryWrapper`
        // 本身能识别 ⇒ 构造上的 `<XxEntity>` 永远读不到，`table` 恒 null（计划册 §3.2 夹具 E）。
        configure("QueryWrapper queryWrapper = new QueryWrapper<XxEntity>();")
        val located = WrapperLocator.locateWithTable(wrapperVariable().nameIdentifier!!)
        assertNotNull("裸声明 + 泛型构造应定位到 wrapper 链", located)
        assertEquals("实体应来自构造类型实参", "xx_entity", located!!.table?.tableName)
        assertNull("构造上明写的泛型不算回推（无来历需要解释）", located.entityOrigin)

        val result = preview()!!
        assertEquals("E1：应产出真 SQL", "SELECT code, date\nFROM xx_entity\nWHERE pr.date <= ?", result.sql)
        assertNull("解析成功时不得再挂降级 warning：${result.warning}", result.warning)
    }

    // ------------------------------------------------------------------
    // C（P0 不得影响）：声明已带泛型
    // ------------------------------------------------------------------

    fun testDeclaredGenericUnaffected() {
        // 门放宽的条件是「声明类型无类型实参」——声明已写泛型的形态必须逐字不变（回归面）。
        configure("QueryWrapper<XxEntity> queryWrapper = new QueryWrapper<>();")
        val located = WrapperLocator.locateWithTable(wrapperVariable().nameIdentifier!!)
        assertEquals("声明泛型形态的表名不变", "xx_entity", located!!.table?.tableName)
        assertNull("声明泛型形态不产生回推来历", located.entityOrigin)
        val result = preview()!!
        assertEquals("SELECT code, date\nFROM xx_entity\nWHERE pr.date <= ?", result.sql)
        assertNull(result.warning)
    }

    // ------------------------------------------------------------------
    // A（P1 根修）：双裸 ⇒ 实体从消费方法形参回推
    // ------------------------------------------------------------------

    fun testBareWrapperBackfillsEntityFromConsumedParam() {
        // 用户原形：泛型只写在消费侧。运行时 MP 正是按形参泛型取表，所以回推 = 对齐运行时，不是猜。
        configure("QueryWrapper queryWrapper = new QueryWrapper();")
        val located = WrapperLocator.locateWithTable(wrapperVariable().nameIdentifier!!)
        assertNotNull("裸 wrapper 仍应定位到链（定位与实体解析是两件事）", located)
        assertEquals("E2：实体应回推到形参泛型", "xx_entity", located!!.table?.tableName)

        val result = preview()!!
        assertEquals("E2：应产出真 SQL", "SELECT code, date\nFROM xx_entity\nWHERE pr.date <= ?", result.sql)
        assertNull("回推成功后不得再挂降级 warning：${result.warning}", result.warning)

        // P1 红线①（可解释性）：实体取自方法形参必须随结果留痕，且面板 meta 行能看到。
        val origin = result.entityOrigin
        assertNotNull("回推成功必须留下「实体取自方法形参」的来历", origin)
        assertEquals("来历要指到消费方法名", "search", origin!!.methodName)
        assertEquals("来历要带形参类型文本", "QueryWrapper<XxEntity>", origin.paramTypeText)
        assertEquals("来历要带实体名", "XxEntity", origin.entityName)
        assertTrue("来历要带消费调用行号（夹具里是第 11 行）：${origin.line}", origin.line > 0)
        val metaText = SqlPreviewPanelResultViewKt.entityOriginText(origin)
        assertTrue("面板 meta 行必须明示实体来源：$metaText", metaText.contains("方法形参"))
        assertTrue("meta 行要带上形参类型与被调方法：$metaText", metaText.contains("QueryWrapper<XxEntity>"))
        assertTrue("meta 行要带上方法名：$metaText", metaText.contains("search"))
    }

    // ------------------------------------------------------------------
    // B（L164 双档的另一档）：形参也是裸的 ⇒ 真的推不出
    // ------------------------------------------------------------------

    fun testBareParamKeepsVisibleWarning() {
        // 声明裸 + 形参也裸 = 链上确实没有实体信息。此时「推不出」是**事实**而不是临时局限：
        // 必须保留可见归因（E3），且不得伪造来历。这条同时是 A 的反向对照——
        // 只钉 A 的话，「形参裸也报成功」这种假绿抓不到。
        configure("QueryWrapper queryWrapper = new QueryWrapper();", consumedParamType = "QueryWrapper")
        val located = WrapperLocator.locateWithTable(wrapperVariable().nameIdentifier!!)
        assertNull("裸形参不带实体泛型，表仍应推不出", located!!.table)
        assertNull("推不出时不得伪造回推来历", located.entityOrigin)

        val result = preview()
        assertNotNull("有 wrapper 链就不得返回 null（D331：静默 null 会让用户以为什么都没发生）", result)
        assertEquals("E3：降级形态 SQL 为空", "", result!!.sql)
        assertTrue(
            "E3：必须给出可见归因：${result.warning}",
            result.warning != null && result.warning!!.contains("实体"),
        )
        assertNull("没有回推就不该出「实体来源」meta 行", result.entityOrigin)
    }

    // ------------------------------------------------------------------
    // 回推守卫：多处消费给出不同实体 ⇒ 不猜
    // ------------------------------------------------------------------

    fun testConflictingConsumedParamEntitiesDoNotGuess() {
        // 裸 `QueryWrapper` 可以同时喂给 `wrapper(User)` 与 `wrapper(Order)`（Java 对裸类型不报错，
        // 运行时是什么只有跑起来才知道）。此时挑任何一个都会产出「看着对、跑起来错」的表名——
        // 宁可不识别，保留可见归因（L164 同族：不要把「判不了」说成「就是这个」）。
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import com.baomidou.mybatisplus.core.toolkit.Constants;
            import org.apache.ibatis.annotations.Param;

            public class Demo {
                private XxMapper mapper;

                public void query() {
                    QueryWrapper queryWrapper = new QueryWrapper();
                    mapper.searchByUser(queryWrapper);
                    mapper.searchByOrder(queryWrapper);
                }

                interface XxMapper {
                    java.util.List<UserEntity> searchByUser(
                        @Param(Constants.WRAPPER) QueryWrapper<UserEntity> wrapper);
                    java.util.List<OrderEntity> searchByOrder(
                        @Param(Constants.WRAPPER) QueryWrapper<OrderEntity> wrapper);
                }

                static class UserEntity { private String code; }
                static class OrderEntity { private String code; }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(wrapperVariable().nameIdentifier!!)
        assertNull("实体冲突时不替用户挑一个（表名留空）", located!!.table)
        assertNull("实体冲突时不留回推来历", located.entityOrigin)
        val result = preview()
        assertNotNull("仍须给可见归因而不是 null", result)
        assertEquals("", result!!.sql)
        assertTrue("必须给出可见归因：${result.warning}", result.warning!!.contains("实体"))
    }

    // ------------------------------------------------------------------
    // D：mapper 形参上的 wrapper 没有 gutter 图标（有意为之，回归钉住）
    // ------------------------------------------------------------------

    fun testConsumedParamHasNoGutterAnchor() {
        // 设计如此（T-MapperPreviewDedup）：整条链只在**声明侧**出一个图标，mapper 形参上不重复出。
        // P1 开始读形参类型，容易顺手把形参也变成锚点——本用例钉住「读类型 ≠ 加图标」。
        configure("QueryWrapper queryWrapper = new QueryWrapper();")
        val wrapperParam: PsiParameter = PsiTreeUtil.findChildrenOfType(myFixture.file, PsiParameter::class.java)
            .first { it.name == "wrapper" }
        assertNull(
            "mapper 形参上不应出预览图标",
            WrapperAnchorDetector.anchorElement(wrapperParam.nameIdentifier!!),
        )
        assertEquals("整份夹具只应有声明侧一个锚点", listOf("queryWrapper"), anchorLeaves())
    }
}
