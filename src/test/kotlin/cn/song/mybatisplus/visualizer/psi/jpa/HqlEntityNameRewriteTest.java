package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.psi.EntityClassResolver;
import cn.song.mybatisplus.visualizer.psi.EntityClassResolver.EntityNameFqnAction;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * T-EntityNameAmbiguityQuickFix P2：歧义通知「改用完整类名」动作的<b>改写逻辑</b>门禁。
 *
 * <p>歧义是插件的终态（不猜胜者），确定性只能由人提供。本类钉住这条人机分工的三件事：
 * <ol>
 *   <li><b>纯改写</b>：给定字面量内容区，实体名全部替换、非目标内容零变化（Java/Kotlin 双载体）；</li>
 *   <li><b>落盘范围</b>：只动目标字面量，文件其余内容逐字不变（含注释、其它字符串、方法体）；</li>
 *   <li><b>挂不挂动作</b>：定位不到 HQL 字面量时<b>不挂</b>（不造「点了没反应」的按钮）。</li>
 * </ol>
 *
 * <p>不做的事：驱动 {@link com.intellij.notification.NotificationAction} 的点击回调——那只能由平台事件驱动，
 * 故动作清单走仓内既有「key + runnable」纯逻辑形态（{@link EntityClassResolver#entityNameFqnActions}），
 * 可脱离 UI 断言。</p>
 *
 * <p>k2j 互操作：master 的 {@code internal fun quoteWidth/rewrittenText} 在 Java 侧为 package-private
 * 静态（同包测试可见）；{@code EntityNameFqnAction} 为嵌套 record（访问器 {@code fqn()/titleKey()/run()}）。
 * {@code entityNameFqnActions} 的改写回调为双参函数接口（禁 SAM 直呼——Kotlin 调用方不做 SAM 转换的
 * Java 侧等价形态，用 lambda 赋给 BiConsumer 形参即可）。</p>
 */
public class HqlEntityNameRewriteTest extends BasePlatformTestCase {

    private PsiFile javaFile(String text) {
        myFixture.configureByText("DaoQueryUse.java", text.stripIndent());
        return myFixture.getFile();
    }

    private PsiFile kotlinFile(String text) {
        myFixture.configureByText("DaoQueryUse.kt", text.stripIndent());
        return myFixture.getFile();
    }

    private String documentText(PsiFile file) {
        return PsiDocumentManager.getInstance(getProject()).getDocument(file).getText();
    }

    /** 文件里第一个方法（承载 HQL 字面量的宿主作用域）。 */
    private PsiElement firstMethod(PsiFile file) {
        return PsiTreeUtil.findChildOfType(file, PsiMethod.class);
    }

    // ------------------------------------------------------------------
    // 纯逻辑：内容区宽度 + 实体名替换
    // ------------------------------------------------------------------

    /** 引号宽度按载体判定：单引号对 vs 三引号（Java 文本块 / Kotlin 原始字符串）。 */
    public void testQuoteWidthCoversPlainAndRawLiterals() {
        assertEquals(Integer.valueOf(1), HqlEntityNameRewrite.quoteWidth("\"FROM WmsInventory w\""));
        assertEquals(Integer.valueOf(3), HqlEntityNameRewrite.quoteWidth("\"\"\"FROM WmsInventory w\"\"\""));
        assertNull("字符字面量不是字符串载体", HqlEntityNameRewrite.quoteWidth("'a'"));
        assertNull("数字/表达式不参与改写", HqlEntityNameRewrite.quoteWidth("42"));
    }

    /**
     * 同一字面量多次出现（子查询/联接）<b>全部替换</b>；非目标内容逐字不变。
     *
     * <p>反例覆盖三种「看起来像但不是」的相邻形态：{@code WmsInventory2}（后缀）、{@code XWmsInventory}（前缀）、
     * {@code a.b.WmsInventory}（已限定）——都必须原样保留，否则会把别的实体名改坏。</p>
     */
    public void testRewrittenTextReplacesEveryOccurrenceAndLeavesNeighbours() {
        String raw = "select i from WmsInventory i, XWmsInventory x, WmsInventory2 y, a.b.WmsInventory z "
                + "where i.id in (select j.id from WmsInventory j)";
        String out = HqlEntityNameRewrite.rewrittenText(raw, "WmsInventory", "cn.song.a.WmsInventory");
        assertEquals(
                "select i from cn.song.a.WmsInventory i, XWmsInventory x, WmsInventory2 y, a.b.WmsInventory z "
                        + "where i.id in (select j.id from cn.song.a.WmsInventory j)",
                out);
        assertNull("没有命中就不改文件",
                HqlEntityNameRewrite.rewrittenText("from Other o", "WmsInventory", "cn.song.a.WmsInventory"));
        assertNull("同名目标无需改写",
                HqlEntityNameRewrite.rewrittenText("from WmsInventory", "WmsInventory", "WmsInventory"));
    }

    // ------------------------------------------------------------------
    // 定位 + 落盘：Java 载体
    // ------------------------------------------------------------------

    /** Java 载体：定位到变量初始化式里的 HQL 字面量并改写；文件其余内容逐字不变。 */
    public void testJavaCarrierRewritesOnlyTargetLiteral() {
        PsiFile file = javaFile("""
                // P3 说明：这一行注释里也写着 WmsInventory，必须原样保留
                class DaoQueryUse {
                    private static final String OTHER = "FROM WmsInventory2 x";
                    void load(CommonDao commonDao) {
                        String hql = "FROM WmsInventory w WHERE w.boxNo = :boxNo";
                        commonDao.findByQuery(hql, "boxNo", boxNo);
                    }
                }
                """);
        HqlEntityNameRewrite.LiteralTarget target = HqlEntityNameRewrite.locateTarget(firstMethod(file), "WmsInventory");
        assertNotNull("应定位到 HQL 字面量", target);

        assertTrue(HqlEntityNameRewrite.apply(getProject(), target, "WmsInventory", "cn.song.a.WmsInventory"));

        String text = documentText(file);
        assertTrue(text, text.contains("String hql = \"FROM cn.song.a.WmsInventory w WHERE w.boxNo = :boxNo\";"));
        assertTrue("注释里的同名文本不得被改：" + text,
                text.contains("// P3 说明：这一行注释里也写着 WmsInventory，必须原样保留"));
        assertTrue("同文件另一个字符串不得被改：" + text,
                text.contains("private static final String OTHER = \"FROM WmsInventory2 x\";"));
        assertTrue("调用行不得被改：" + text, text.contains("commonDao.findByQuery(hql, \"boxNo\", boxNo);"));
    }

    // ------------------------------------------------------------------
    // 定位 + 落盘：Kotlin 载体
    // ------------------------------------------------------------------

    /** Kotlin 载体：同上口径（`val hql = "…"` 形态，`FROM` 出现两次也要全换）。 */
    public void testKotlinCarrierRewritesOnlyTargetLiteral() {
        PsiFile file = kotlinFile("""
                class DaoQueryUse {
                    fun load(commonDao: CommonDao): List<Any> {
                        val hql = "FROM WmsInventory w WHERE w.id IN (SELECT x.id FROM WmsInventory x)"
                        return commonDao.findByQuery(hql, "boxNo", boxNo)
                    }
                }
                """);
        HqlEntityNameRewrite.LiteralTarget target = HqlEntityNameRewrite.locateTarget(file, "WmsInventory");
        assertNotNull("应定位到 Kotlin 字符串模板", target);

        assertTrue(HqlEntityNameRewrite.apply(getProject(), target, "WmsInventory", "cn.song.jarlib.WmsInventory"));

        String text = documentText(file);
        assertTrue(
                text,
                text.contains(
                        "val hql = \"FROM cn.song.jarlib.WmsInventory w WHERE w.id IN "
                                + "(SELECT x.id FROM cn.song.jarlib.WmsInventory x)\""));
        assertTrue("方法其余内容不得被改：" + text,
                text.contains("return commonDao.findByQuery(hql, \"boxNo\", boxNo)"));
    }

    /** 插值/转义模板不参与改写：源码文本与运行值不等价，定位直接落空（宁可不给按钮）。 */
    public void testKotlinInterpolatedTemplateIsNotLocated() {
        PsiFile file = kotlinFile("""
                class DaoQueryUse {
                    fun load(commonDao: CommonDao, suffix: String): List<Any> {
                        val hql = "FROM WmsInventory $suffix w"
                        return commonDao.findByQuery(hql, "boxNo", boxNo)
                    }
                }
                """);
        assertNull(HqlEntityNameRewrite.locateTarget(file, "WmsInventory"));
    }

    /** 字面量已被用户改过（偏移失效）时放弃改写，不按旧偏移硬改。 */
    public void testStaleTargetIsNotApplied() {
        PsiFile file = javaFile("""
                class DaoQueryUse {
                    void load(CommonDao commonDao) {
                        String hql = "FROM WmsInventory w";
                        commonDao.findByQuery(hql, "boxNo", boxNo);
                    }
                }
                """);
        HqlEntityNameRewrite.LiteralTarget target = HqlEntityNameRewrite.locateTarget(firstMethod(file), "WmsInventory");
        var document = PsiDocumentManager.getInstance(getProject()).getDocument(file);
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(),
                () -> document.insertString(target.contentStart(), "  "));
        PsiDocumentManager.getInstance(getProject()).commitDocument(document);

        assertFalse(HqlEntityNameRewrite.apply(getProject(), target, "WmsInventory", "cn.song.a.WmsInventory"));
    }

    // ------------------------------------------------------------------
    // 动作清单：定位不到就不挂
    // ------------------------------------------------------------------

    /** 定位不到 HQL 字面量（来源不是 DAO HQL 预览）⇒ 动作清单为空，通知保持既有纯文案。 */
    public void testNoActionsWhenTargetMissing() {
        List<EntityNameFqnAction> actions = EntityClassResolver.entityNameFqnActions(
                List.of("cn.song.a.WmsInventory", "cn.song.jarlib.WmsInventory"), null,
                (t, f) -> fail("定位不到字面量时不得挂动作，更不得在点击时改写"));
        StringBuilder fqns = new StringBuilder();
        for (EntityNameFqnAction a : actions) fqns.append(a.fqn()).append(' ');
        assertTrue("定位不到字面量时动作清单必须为空（实际 " + fqns + "）", actions.isEmpty());
    }

    /** 定位成功 ⇒ 每个候选一枚动作，标题带该候选 FQN，点击把<b>该 FQN</b> 交给改写。 */
    public void testOneActionPerCandidateWiredToItsFqn() {
        PsiFile file = javaFile("""
                class DaoQueryUse {
                    void load(CommonDao commonDao) {
                        String hql = "FROM WmsInventory w";
                        commonDao.findByQuery(hql, "boxNo", boxNo);
                    }
                }
                """);
        HqlEntityNameRewrite.LiteralTarget target = HqlEntityNameRewrite.locateTarget(firstMethod(file), "WmsInventory");

        List<String> applied = new ArrayList<>();
        List<EntityNameFqnAction> actions = new ArrayList<>(EntityClassResolver.entityNameFqnActions(
                java.util.Arrays.asList("cn.song.jarlib.WmsInventory", "cn.song.a.WmsInventory",
                        "cn.song.a.WmsInventory", null),
                target,
                (t, fqn) -> applied.add(fqn)));

        List<String> fqnOrder = actions.stream().map(EntityNameFqnAction::fqn).toList();
        assertEquals(
                "候选去重后按 FQN 排序，各一枚动作",
                List.of("cn.song.a.WmsInventory", "cn.song.jarlib.WmsInventory"),
                fqnOrder);
        for (EntityNameFqnAction action : actions) {
            String title = MpSqlVisualizerBundle.message(action.titleKey(), action.fqn());
            assertTrue("动作标题应含候选 FQN：" + title, title.contains(action.fqn()));
            assertFalse("动作标题不得漏出裸 key：" + title, title.contains("preview."));
            action.run();
        }
        assertEquals(List.of("cn.song.a.WmsInventory", "cn.song.jarlib.WmsInventory"), applied);
    }

    /** 定位入口的三种「不可用」输入：无上下文 / 空实体名 / 文件里没有 HQL 字面量。 */
    public void testLocateTargetWithoutContextIsNull() {
        assertNull("无上下文不定位", HqlEntityNameRewrite.locateTarget(null, "WmsInventory"));
        assertNull("空实体名不得定位", HqlEntityNameRewrite.locateTarget(javaFile("class A {}"), ""));
        assertNull("没有 HQL 字面量就没有动作",
                HqlEntityNameRewrite.locateTarget(javaFile("class A {}"), "WmsInventory"));
    }
}
