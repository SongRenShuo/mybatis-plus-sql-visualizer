// T-SyncK2JMaster182 自 master src/test/kotlin/cn/song/mybatisplus/visualizer/psi/L117ConditionVariantSuffixParityPsiTest.kt 移植
package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.converter.ConverterRegistry;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * LESSONS L117 的**行为**执行者：同一语义的「名字族规则」必须在**收集侧与解析侧同源**。
 *
 * 规则原文：解析侧对方法名做规则化归一化（`endsWith("IfExists")` → 剥后缀）时，收集侧的准入判定必须用
 * **同一条规则**，不能改成枚举基底名。两侧一旦一侧规则、一侧枚举，就永久存在「解析器认识、收集器不认识」
 * 的方法名，表现为**条件被静默剔除**。
 *
 * 证据形态（2026-11-28 D264）：`eqIfExists(...)` / `likeRightIfExists(...)` 被
 * `WrapperLocator.isPseudoConditionCall` 当伪条件剔掉 ⇒ WHERE 里两条 `AND` 消失。
 *
 * ## 本类钉什么（双向）
 *
 * - 正方向：`IfExists` / `IfNotEmpty` 变体族**每一条都必须落成条件**（条件数 == 链上条件调用数）；
 *   把收集侧的后缀归一化摘掉，变体名就变「伪条件」⇒ 本组用例红。
 * - 负方向（防「什么都放行」）：真伪条件（链上工具方法名）仍必须被剔除，且不产出条件。
 *
 * ## 为什么必须是真实 PSI
 *
 * 缺陷发生在**收集侧**（`WrapperLocator` 从 `PsiMethodCallExpression` 认链），手工拼 `WrapperCall` 的
 * 夹具直接进解析侧，绕过收集侧 ⇒ 这类漏项在手工夹具里恒绿（规则原文「表现为条件被静默剔除」）。
 *
 * ## 不覆盖面
 *
 * - 不覆盖 MPJ jar 真实类型解析（Light 沙盒里 MPJ 类不可解析，链靠文本/启发式识别；真机解析得到类型时
 *   走的是 `detectWrapperTypeDeep` 兜底分支）；
 * - 不覆盖后缀集合与解析侧的**源码级**对账（那是 `convention/PsiConditionWhitelistCoverageGuardTest`
 *   的 `variantSuffixDrift` 判定），本类只钉行为后果。
 */
public class L117ConditionVariantSuffixParityPsiTest extends BasePlatformTestCase {

    private String demoCode(String query) {
        return """
                import com.github.yulichang.wrapper.MPJLambdaWrapper;
                import java.util.List;

                public class Demo {
                    public void query() {
                        mapper.selectJoinList(UserEntity.class, new MPJLambdaWrapper<UserEntity>()
                                .selectAll()
                                .eq(UserEntity::getId, 1001L)
                                %s);
                    }

                    static class UserEntity {
                        private Long id;
                        private String name;
                        private java.time.LocalDateTime createTime;
                    }
                }
                """.formatted(query);
    }

    /** 锚在基底 `eq` 上：链内任意位置都应定位到同一条链（同 `MpjStrFamilyPsiTest` 的 MPJ 夹具写法）。 */
    private SelectStatement parse(String query) {
        myFixture.configureByText("Demo.java", demoCode(query));
        PsiMethodCallExpression anchor =
                PsiTreeUtil.collectElementsOfType(myFixture.getFile(), PsiMethodCallExpression.class)
                        .stream()
                        .filter(c -> "eq".equals(c.getMethodExpression().getReferenceName()))
                        .findFirst()
                        .orElseThrow();
        LocatedWrapper located = WrapperLocator.locateWithTable(anchor);
        assertNotNull("真实 PSI 夹具应定位到 MPJ 链：\n" + demoCode(query), located);
        SqlStatement statement =
                ConverterRegistry.INSTANCE.convert(located.getChain(), located.getTable());
        return (SelectStatement) statement;
    }

    // ------------------------------------------------------------------
    // 正方向：变体族必须落成条件（收集侧用同一条后缀规则）
    // ------------------------------------------------------------------

    /** `neIfExists` / `likeRightIfExists`：两条变体 + 一条基底 = 3 条条件（摘掉后缀归一化时只剩 1 条）。 */
    public void testIfExistsVariantsAreCollectedAsConditions() {
        SelectStatement statement = parse(
                """
                .neIfExists(UserEntity::getName, "n")
                .likeRightIfExists(UserEntity::getName, "ab")
                """);
        assertEquals(
                "变体族必须与基底同等收集：基底 1 条 + 变体 2 条 = 3（摘掉后缀归一化时只剩 1条）；"
                        + "SQL=" + SqlGenerator.generate(statement),
                3,
                statement.getConditions().size());
        String sql = SqlGenerator.generate(statement);
        assertEquals("SQL 应含三个条件片段：" + sql, 3, sql.split("AND", -1).length);
    }

    /** `inIfNotEmpty` / `notInIfNotEmpty`：第二个后缀族（`IfNotEmpty`）同样必须被收集。 */
    public void testIfNotEmptyVariantsAreCollectedAsConditions() {
        SelectStatement statement = parse(
                """
                .inIfNotEmpty(UserEntity::getId, List.of(1L, 2L))
                .notInIfNotEmpty(UserEntity::getId, List.of(3L))
                """);
        assertEquals(
                "IfNotEmpty 族必须与 IfExists 族同源收集：基底 1 条 + 变体 2 条 = 3",
                3,
                statement.getConditions().size());
    }

    /** 两个后缀族混用：后缀规则是「一条规则」而不是「一张变体名清单」。 */
    public void testBothSuffixFamiliesInOneChain() {
        SelectStatement statement = parse(
                """
                .eqIfExists(UserEntity::getName, "x")
                .inIfNotEmpty(UserEntity::getId, List.of(7L))
                """);
        assertEquals(
                "两个后缀族混用时逐条都要在（一侧规则、一侧枚举的实现在这里按枚举面漏）",
                3,
                statement.getConditions().size());
    }

    // ------------------------------------------------------------------
    // 负方向：真伪条件仍必须被剔除（防「什么都放行」的假绿）
    // ------------------------------------------------------------------

    /**
     * 链上工具方法名（`byKeyword`）不是条件族：必须仍被当伪条件剔除，且不产生条件、不留痕。
     *
     * 若有人为了让变体族通过而把 `isPseudoConditionCall` 整个放宽，本用例会红。
     */
    public void testNonConditionToolMethodStillDropped() {
        SelectStatement statement = parse(".byKeyword(\"x\")");
        assertEquals(
                "工具方法名不得变成条件（放宽伪条件判定会让它混进 WHERE）",
                1,
                statement.getConditions().size());
    }
}
