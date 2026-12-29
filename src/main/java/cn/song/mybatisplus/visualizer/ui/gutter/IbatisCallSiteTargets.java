// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/IbatisCallSiteTargets.kt
// （internal object → package-private final class + static；internal data class StmtRef → package-private record）
package cn.song.mybatisplus.visualizer.ui.gutter;

import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiReferenceExpression;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * T-CallSitePreview 的<b>判据层</b>：G2 元素门（{@link #candidateCall}）+ G4 体内扫描（{@link #scanStatements}）。
 *
 * <p>纯 PSI 逻辑——不读设置、不碰缓存、不产出 marker，因此可单测（{@code IbatisCallSiteTargetsTest}）。
 * 装配（开关、三态、三层缓存、图标与点击）在
 * {@link IbatisCallSitePreviewLineMarkerProvider} 里，本类不依赖它。</p>
 *
 * <h2>为什么不需要识别实体类 / 注解（计划 §5.1）</h2>
 *
 * <p>用户否定的是<b>类型识别</b>（无注解、命名不可靠），但「调用处能不能预览 SQL」真正需要的不是
 * 「这个类是不是实体」，而是「这个调用最终能不能落到一条可预览的语句」。所以判据改成行为判定：
 * 解析被调方法，看它体内有没有 {@code 入口方法("语句id", …)}。于是 {@code R2954Entity}、{@code LocalEntity}、
 * {@code BusiEntity} 或任何别的类名一视同仁，<b>不需要注解、不需要命名规律、不需要实体类概念</b>；
 * 反过来的负例也成立：名字叫 {@code XxxEntity} 但体内没有 DAO 调用的类不会误出图标（计划 §七 N3/N4 成对钉住）。</p>
 *
 * <h2>成本（计划 §5.2 G2/G4、§5.4）</h2>
 *
 * <ul>
 * <li>{@link #candidateCall}：<b>O(1)、零 resolve、零遍历</b>——只走 {@code identifier → referenceExpression →
 *   methodCallExpression} 三跳父链 + 一次集合查表，可放在逐元素面（{@code getLineMarkerInfo}）而不破坏
 *   「热路径零 resolve」红线（{@code IbatisGutterHotPathTest} 的禁用词表照旧成立）；</li>
 * <li>{@link #scanStatements}：一次<b>有预算</b>的子树遍历（PSI 元素上限 {@link #MAX_BODY_ELEMENTS}，含 token/空白，
 *   口径与 {@code ActualSqlPsiResolver} 的 {@code visited} 同源，故偏保守）；收集满 8 条语句即收工，
 *   不做索引查询、不做 resolve。L2 的 {@code CachedValuesManager} 缓存是调用方的事，不在本层。</li>
 * </ul>
 *
 * <h2>边界：深度只 1 层，不递归</h2>
 *
 * <p>本层只看<b>被调方法自己的方法体</b>，不跟它体内的调用再往里跳（{@code a() → b() → baseDao} 时，
 * {@code a} 里调 {@code b} 的那行不出图标，{@code b} 里的 DAO 行照旧有图标），也不看调用方文件——多层要跨文件
 * 找调用方，成本不可控且图标会沿调用链撒满（计划 §八.2、§九 D2 定案深度 = 1）。
 * 「是不是本地文件（排除 jar/库方法）」也不在本层判：那是 G3 解析门的事（计划 §5.2），
 * 本层只对拿到的 {@link PsiMethod} 做纯 PSI 判定。</p>
 *
 * <h2>异常</h2>
 *
 * <p><b>不 catch 任何异常</b>：{@code ProcessCanceledException} 必须上抛让本趟作废，吞掉等于把「没算完」
 * 写成「没有」（与 {@code IbatisJavaToXmlLineMarkerProvider.createMarkers} 同一契约）。</p>
 */
final class IbatisCallSiteTargets {

    /** callee 体内找到的一处语句引用（Kotlin internal data class StmtRef → record）。 */
    record StmtRef(
            /** 语句 id（入口方法首参 String 字面量，已 trim）。 */
            String statementId,
            /** 体内 DAO 调用所在类的限定名（裸 id 排序与正缓存键用）；不可得为 null。 */
            @Nullable String ownerNamespace,
            /** 承载该调用的 PSI 调用表达式。 */
            PsiMethodCallExpression call) {
    }

    /**
     * 单 callee 体的 PSI 元素预算（计划 §5.4 P4 判据）。
     *
     * <p>超过即放弃该 callee、返回<b>已收集到的那部分</b>（不抛异常；每方法留一条 debug 痕迹，
     * 见 {@link #logBudgetOnce}）——「大方法里突然没图标」比「偶尔少一条候选」更难解释，所以宁可少收，
     * 也不让慢趟在巨型方法体上失控。</p>
     */
    static final int MAX_BODY_ELEMENTS = 2000;

    /** 单方法体最多收集的语句条数（多语句走 {@code SqlSelectionDialog}，再多就是选不过来了）。 */
    private static final int MAX_STATEMENTS_PER_BODY = 8;

    private static final Logger LOG = Logger.getInstance(IbatisCallSiteTargets.class);

    /**
     * T-CallSitePerf：{@code scanStatements} 的实际调用次数（测试/探针读数用，生产零成本）。
     *
     * <p>用途不是装饰：性能结论必须能证明「这趟真的只扫描了 N 次」，否则「优化了」只是体感。</p>
     */
    static final AtomicInteger scanCallCount = new AtomicInteger();

    /**
     * 预算耗尽日志去重集（键＝类限定名#方法名，不持有 PSI）。
     *
     * <p>T-PerfSweep36 券01 家族收口：应用级「项目关闭不清理」正缓存——补 {@link #MAX_ENTRIES} 帽 +
     * 超帽整包清空（样板 = {@code HqlForwardedParamIndex.cache}）；internal 供帽语义定向单测
     * 预置读数（生产只增查）。</p>
     */
    static final Set<String> budgetLoggedKeys = ConcurrentHashMap.newKeySet();

    /**
     * T-PerfSweep36 券01 家族收口：{@link #budgetLoggedKeys} 条目数上界（超过即整包清空；
     * 「类#方法」数级的量，正常工程远达不到，取值与 WrapperCache.DEFAULT_MAX_ENTRIES 对齐）。
     */
    static final int MAX_ENTRIES = 512;

    private IbatisCallSiteTargets() {
    }

    /**
     * G2 元素门：元素 → 候选调用表达式；不是候选返回 {@code null}（<b>零 resolve、零遍历</b>）。
     *
     * <p>四道判据（全部 O(1) 语法级）：</p>
     * <ol>
     * <li>叶子是 {@link PsiIdentifier}，且是某个 {@link PsiReferenceExpression} 的 {@code referenceNameElement}
     *    ——排除限定符里的标识符（{@code a.b()} 里的 {@code a}）、变量名、类名；</li>
     * <li>该引用表达式<b>就是</b>某个 {@link PsiMethodCallExpression} 的 {@code methodExpression}；</li>
     * <li><b>必须有限定符</b>（{@code methodExpression.qualifierExpression != null}）：{@code this.x()} 算，
     *    裸 {@code x()} 不算——裸调用（含同类内直调）候选面暴涨且噪声大，用户形态是跨对象调用
     *    （计划 §八.3、N6）；</li>
     * <li>方法名 <b>∉</b> {@link IbatisXmlStatementTargets#STATEMENT_ENTRY_METHODS}：那些是「定义处」锚点，
     *    已被 {@code IbatisJavaToXmlLineMarkerProvider} 认领，这里再认领就是同一行双图标（计划 §八.5）。</li>
     * </ol>
     */
    static @Nullable PsiMethodCallExpression candidateCall(PsiElement element) {
        if (!(element instanceof PsiIdentifier identifier)) return null;
        if (!(identifier.getParent() instanceof PsiReferenceExpression ref)) return null;
        // 限定符里的同名标识符也挂在 PsiReferenceExpression 下，但不是 referenceNameElement
        if (ref.getReferenceNameElement() != identifier) return null;
        if (!(ref.getParent() instanceof PsiMethodCallExpression call)) return null;
        // 必须是被调方法的那个引用表达式，不是实参/限定符位置的子表达式
        if (call.getMethodExpression() != ref) return null;
        if (ref.getQualifierExpression() == null) return null;
        String methodName = ref.getReferenceName();
        if (methodName != null && IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS.contains(methodName)) return null;
        return call;
    }

    /**
     * G4 体内扫描：{@code method.body} 里的 {@code 入口方法(首参 String 字面量)} 调用。
     *
     * <ul>
     * <li>{@code body == null} → 空列表（接口 / 抽象方法在此自然淘汰，计划 §七 A6）；</li>
     * <li>判据只有两条：方法名 ∈ {@link IbatisXmlStatementTargets#STATEMENT_ENTRY_METHODS}，且<b>首参是
     *   {@link PsiLiteralExpression} 且 value 是 trim 后非空的 String</b>——首参是变量（{@code queryForObject(id, in)}）
     *   或非字符串字面量一律不收（id 无法静态确定）；</li>
     * <li>按 {@code statementId} <b>去重</b>（保留首次出现），最多 {@link #MAX_STATEMENTS_PER_BODY} 条即收工；</li>
     * <li>预算 {@link #MAX_BODY_ELEMENTS}：遍历到的 PSI 元素数超限即返回已收集结果；</li>
     * <li><b>不递归</b>进别的方法体；lambda / 匿名类内部仍属本方法体，照扫（不做剪枝）；</li>
     * <li>{@code ownerNamespace} 取<b>体内那个 DAO 调用</b>所在类的限定名（{@link IbatisCallTargets#ownerNamespace}），
     *   <b>不是</b>调用方——裸 id 的「同 namespace 优先」排序与正缓存键都靠它（见
     *   {@code IbatisJavaToXmlLineMarkerProvider.createMarkers} 里的同款注释）。</li>
     * </ul>
     */
    static List<StmtRef> scanStatements(PsiMethod method) {
        scanCallCount.incrementAndGet();
        PsiElement body = method.getBody();
        if (body == null) return List.of();
        List<StmtRef> refs = new ArrayList<>(4);
        Set<String> seen = new HashSet<>(MAX_STATEMENTS_PER_BODY);
        ArrayDeque<PsiElement> stack = new ArrayDeque<>();
        stack.addLast(body);
        int visited = 0;
        boolean budgetExhausted = false;
        while (!stack.isEmpty()) {
            if (visited >= MAX_BODY_ELEMENTS) {
                budgetExhausted = true;
                break;
            }
            PsiElement element = stack.removeLast();
            visited++;
            if (element instanceof PsiMethodCallExpression call) {
                StmtRef ref = stmtRefOf(call);
                if (ref != null && seen.add(ref.statementId())) {
                    refs.add(ref);
                    if (refs.size() >= MAX_STATEMENTS_PER_BODY) return refs;
                }
            }
            // 逆序压栈 = 出栈顺序为文档序（去重的「首次出现」才有确定含义）
            PsiElement child = element.getLastChild();
            while (child != null) {
                stack.addLast(child);
                child = child.getPrevSibling();
            }
        }
        // P4（2026-12-09 收口）：预算耗尽必须**留一条痕迹**——否则「这个 callee 为什么没图标」
        // 只剩「静默返回空列表」一种解释。每方法只记一次（daemon 每趟都会重算，不去重会刷屏）。
        if (budgetExhausted) logBudgetOnce(method, visited);
        return refs;
    }

    private static void logBudgetOnce(PsiMethod method, int visited) {
        String key = (method.getContainingClass() != null && method.getContainingClass().getQualifiedName() != null
            ? method.getContainingClass().getQualifiedName() : "?") + "#" + method.getName();
        // T-PerfSweep36 券01：超帽整包清空（家族收口，样板 = HqlForwardedParamIndex.cache）
        if (budgetLoggedKeys.size() >= MAX_ENTRIES) budgetLoggedKeys.clear();
        if (!budgetLoggedKeys.add(key)) return;
        LOG.debug(
            "[gutter] call-site body budget exhausted: " + key + " visited=" + visited
                + " (MAX_BODY_ELEMENTS=" + MAX_BODY_ELEMENTS + ") — 该 callee 的调用处不出图标");
    }

    /** 单个调用表达式 → {@link StmtRef}；不满足「入口方法名 + 首参非空 String 字面量」返回 {@code null}。 */
    private static @Nullable StmtRef stmtRefOf(PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null || !IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS.contains(methodName)) return null;
        PsiElement[] args = call.getArgumentList().getExpressions();
        if (args.length == 0 || !(args[0] instanceof PsiLiteralExpression first)) return null;
        Object value = first.getValue();
        if (!(value instanceof String s)) return null;
        String statementId = s.trim();
        if (statementId.isEmpty()) return null;
        return new StmtRef(statementId, IbatisCallTargets.ownerNamespace(call), call);
    }
}
