// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/CustomDaoHqlKotlinLocator.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.kotlin.psi.KtBinaryExpression;
import org.jetbrains.kotlin.psi.KtCallExpression;
import org.jetbrains.kotlin.psi.KtValueArgument;
import org.jetbrains.kotlin.psi.KtExpression;
import org.jetbrains.kotlin.psi.KtFile;
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry;
import org.jetbrains.kotlin.psi.KtNameReferenceExpression;
import org.jetbrains.kotlin.psi.KtNamedFunction;
import org.jetbrains.kotlin.psi.KtParenthesizedExpression;
import org.jetbrains.kotlin.psi.KtProperty;
import org.jetbrains.kotlin.psi.KtQualifiedExpression;
import org.jetbrains.kotlin.psi.KtStringTemplateEntry;
import org.jetbrains.kotlin.psi.KtStringTemplateExpression;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 自定义 DAO HQL 定位器——<b>Kotlin 承载入口</b>（T-DemoPreviewAnchorGuard D3）。
 *
 * <h2>为什么需要它（缺口实证）</h2>
 *
 * <p>Java 侧 {@link CustomDaoHqlLocator} 的入口参数是 {@code PsiMethodCallExpression}，
 * 判定内核还要求「首参是 String 承载式」并经 {@code PreviewReceiverResolver.classify(call)} 家族分派；
 * 而 {@code kotlin-optional.xml} 对 Kotlin 语言只注册了
 * {@code cn.song.mybatisplus.visualizer.ui.gutter.SqlGutterLineMarkerProvider}
 * （且它对 {@code .kt} 文件 fail-closed 直接返回 null，见 {@code WrapperAnchorDetector.anchorElement}）。
 * 结果：{@code .kt} 里 {@code commonDao.findByQuery(hql, ...)} 这类自定义 DAO HQL <b>零预览入口</b>——
 * Kotlin 的调用是 {@code KtCallExpression}，永远进不了 {@code PsiMethodCallExpression} 那条路径。</p>
 *
 * <h2>最小子集边界（D3 明确不做的事）</h2>
 *
 * <p>只做「识别 + 出图标 + 走预览」三件事，<b>不碰</b>方法参数/分页/实体类型解析：</p>
 * <ul>
 *  <li>名字层判定与内容层判定<b>复用</b> {@link CustomDaoHqlLocator} 的纯文本启发（同一常量集，
 *      单一事实源），保证同一语句在 {@code .java} 与 {@code .kt} 里认领口径一致；</li>
 *  <li>只认 CUSTOM_DAO 名字启发（DAO qualifier 后缀 / 查询方法名关键字）。{@code getHibernateTemplate().find(...)}
 *      的 HIBERNATE_TEMPLATE 家族分派依赖 Java 类型解析，Kotlin 侧不做；</li>
 *  <li>参数按 HQL 里的 {@code :name} 逐个占位（{@link ParamSource#NONE} 口径），<b>不解析</b>调用点实参的值表达式，
 *      故 {@code parameters} 不携带 {@code valueExpr}；分页实参 → {@link CustomDaoHqlInfo#getLimit()} 恒为 null
 *      （Kotlin 侧不做 {@code resolvePageLimit}，也不做被调方法解析）；</li>
 *  <li>{@code CustomDaoHqlInfo.method} 恒为 null：Kotlin 的宿主是 {@code KtNamedFunction} 而非 {@code PsiMethod}，
 *      而该字段的全部消费点本就可空（见 {@code CustomDaoHqlInfo.method} KDoc）。</li>
 * </ul>
 *
 * <h2>加载边界（Java-only 环境不许炸）</h2>
 *
 * <p>本文件静态引用 {@code org.jetbrains.kotlin.psi.*}，只允许被
 * {@code cn.song.mybatisplus.visualizer.ui.gutter.CustomDaoHqlKotlinGutterLineMarkerProvider} 引用，
 * 而后者<b>只</b>注册在 {@code META-INF/kotlin-optional.xml}（{@code org.jetbrains.kotlin} 可选依赖存在时才加载）。
 * 主 {@code plugin.xml} 与其余常驻类一律不得引用本类——否则 Kotlin 插件缺席时会 {@code NoClassDefFoundError}。</p>
 *
 * <p>线程与成本：全部方法只做 O(1)～O(局部变量个数) 的语法判定，零 resolve、零全项目扫描；
 * 仅在 gutter 快速路径（daemon 高亮 pass）与点击后的后台转换线程上调用。</p>
 */
public final class CustomDaoHqlKotlinLocator {

    /**
     * 标准 JPA/Hibernate 方法排除集（与 Java 侧 {@code CustomDaoHqlGutterLineMarkerProvider.EXCLUDED_JPA_METHODS} 同口径）。
     *
     * <p>这些方法本该由 {@code HqlGutterLineMarkerProvider} 认领，而后者目前只注册 {@code language="JAVA"}——
     * 故 Kotlin 里它们现在仍然无图标；本排除项的意义是<b>别把双图标的地基先埋下</b>
     * （将来给 Hql 侧补 Kotlin 注册时不会与本文撞车）。</p>
     */
    private static final Set<String> EXCLUDED_JPA_METHODS = Set.of("createQuery", "createNamedQuery", "createNativeQuery");

    /** 局部变量承载的最大解引用深度（{@code val a = b} → {@code val b = "FROM X"} 这类串接的兜底上限）。 */
    private static final int MAX_VARIABLE_DEPTH = 3;

    private CustomDaoHqlKotlinLocator() {
    }

    /**
     * 从锚点定位自定义 DAO HQL 调用（与 {@link CustomDaoHqlLocator#locate} 对称的 Kotlin 入口）。
     *
     * @param anchor gutter 锚点 <b>leaf</b>（方法名标识符，{@code parent} 为 {@link KtNameReferenceExpression}）
     * @return 认领时的 {@link CustomDaoHqlInfo}；未认领返回 null
     */
    public static @Nullable CustomDaoHqlInfo locate(@NotNull PsiElement anchor) {
        KtCallExpression call = callExpressionOf(anchor);
        return call != null ? locateFromCall(call) : null;
    }

    /** 直接以调用表达式认领（点击处理器与测试用；不经过 leaf 归一）。 */
    public static @Nullable CustomDaoHqlInfo locateCall(@NotNull KtCallExpression call) {
        return locateFromCall(call);
    }

    /**
     * 锚点 leaf → 被调 {@link KtCallExpression}（锚点必须是<b>方法名</b>标识符，不是 qualifier）。
     *
     * <p>平台 LineMarker 遍历只回调 <b>leaf</b>：Kotlin 的标识符 leaf 是 {@code IDENTIFIER} 的 {@code LeafPsiElement}
     * （{@code node.elementType == KtTokens.IDENTIFIER}），{@code parent} 即 {@link KtNameReferenceExpression}——真机实测证据见
     * 首轮跑测的平台告警（把 marker 挂到复合节点 {@code REFERENCE_EXPRESSION} 上会被平台判为性能违规）。
     * {@code dao.findByQuery(...)} 的树形是 {@code KtDotQualifiedExpression(receiver=KtNameReferenceExpression(dao),
     * selector=KtCallExpression(callee=findByQuery))}，故「ref 的 parent 是 KtCallExpression 且它就是
     * calleeExpression」即精确到方法名（等价于 Java 侧 {@code methodExpression.referenceName == element.text}）。
     * {@code dao} 那个 leaf 的 ref 父节点是 {@code KtDotQualifiedExpression}，天然落空——同一调用只会有 1 枚图标。</p>
     */
    public static @Nullable KtCallExpression callExpressionOf(@NotNull PsiElement anchor) {
        if (!(anchor.getParent() instanceof KtNameReferenceExpression)) return null;
        KtNameReferenceExpression ref = (KtNameReferenceExpression) anchor.getParent();
        if (!(ref.getParent() instanceof KtCallExpression)) return null;
        KtCallExpression call = (KtCallExpression) ref.getParent();
        if (call.getCalleeExpression() != ref) return null;
        return call;
    }

    /**
     * 从 {@link KtCallExpression} 提取 {@link CustomDaoHqlInfo}：名字启发 → HQL 文本提取 → 内容启发。
     *
     * <p>三步与 Java 路径同序，且<b>先名字后内容</b>（名字不命中就零正则开销，与 T-Perf-02 一致）。</p>
     */
    private static @Nullable CustomDaoHqlInfo locateFromCall(@NotNull KtCallExpression call) {
        if (!(call.getCalleeExpression() instanceof KtNameReferenceExpression)) return null;
        String methodName = ((KtNameReferenceExpression) call.getCalleeExpression()).getReferencedName();
        if (methodName == null) return null;
        if (EXCLUDED_JPA_METHODS.contains(methodName)) return null;
        if (!CustomDaoHqlLocator.nameHeuristicMatches(methodName, qualifierNameOf(call))) return null;
        List<KtValueArgument> valueArguments = call.getValueArguments();
        KtExpression firstArg = null;
        for (KtValueArgument argument : valueArguments) {
            KtExpression expression = argument.getArgumentExpression();
            if (expression != null) {
                firstArg = expression;
                break;
            }
        }
        String hql = firstArg != null ? hqlTextOf(firstArg) : null;
        if (hql == null) return null;
        if (!CustomDaoHqlLocator.hqlContentMatches(hql)) return null;
        List<HqlParameter> parameters = new ArrayList<>();
        for (String name : CustomDaoHqlLocator.namedParamNamesOf(hql)) {
            parameters.add(new HqlParameter(name, "", false));
        }
        return new CustomDaoHqlInfo(
            hql,
            firstArg instanceof KtStringTemplateExpression,
            CustomDaoHqlLocator.entityNameOf(hql),
            parameters,
            null,
            ParamSource.NONE);
    }

    /**
     * qualifier 名（{@code commonDao.findByQuery(...)} 的 {@code commonDao}）。
     *
     * <p>只认「本调用是该 qualified expression 的 selector」的形态；receiver 若是复合表达式
     * （{@code this.commonDao.findByQuery(...)}），取源码文本的末段——名字启发只做后缀匹配，够用。</p>
     */
    private static @Nullable String qualifierNameOf(@NotNull KtCallExpression call) {
        if (!(call.getParent() instanceof KtQualifiedExpression)) return null;
        KtQualifiedExpression qualified = (KtQualifiedExpression) call.getParent();
        if (qualified.getSelectorExpression() != call) return null;
        KtExpression receiver = qualified.getReceiverExpression();
        if (receiver instanceof KtNameReferenceExpression) {
            return ((KtNameReferenceExpression) receiver).getReferencedName();
        }
        String text = receiver.getText();
        int dot = text.lastIndexOf('.');
        String tail = dot >= 0 ? text.substring(dot + 1) : text;
        return tail.isBlank() ? null : tail;
    }

    /**
     * 首参 → HQL 文本（静态可求值才返回，否则 null = 不是 HQL 承载）。
     *
     * <p>承载形态（与 Java 侧 extractHqlString 的最小可移植子集对齐）：</p>
     * <ul>
     *  <li>纯字面量字符串模板：{@code dao.findByQuery("FROM X WHERE id = :id")}；</li>
     *  <li>局部变量承载：{@code val hql = "FROM X"; dao.findByQuery(hql, "id", id)}（跟随同作用域初始化式）；</li>
     *  <li>{@code +} 拼接（两端均可静态求值时）；</li>
     *  <li>括号包裹（{@code ("FROM X")}）。</li>
     * </ul>
     *
     * <p><b>不做</b>：插值（{@code "FROM $table"} / {@code ${expr}}，运行期才确定）、{@code StringBuilder} 聚合、
     * 方法返回值跟随——这些在 Java 侧是 T-HqlBufConcat / T-HqlHelperReturn 的能力，Kotlin 留在后续券。</p>
     */
    private static @Nullable String hqlTextOf(@Nullable KtExpression expression) {
        return hqlTextOf(expression, 0);
    }

    private static @Nullable String hqlTextOf(@Nullable KtExpression expression, int depth) {
        if (expression == null) return null;
        if (depth > MAX_VARIABLE_DEPTH) return null;
        if (expression instanceof KtStringTemplateExpression) {
            return literalText((KtStringTemplateExpression) expression);
        }
        if (expression instanceof KtParenthesizedExpression) {
            return hqlTextOf(((KtParenthesizedExpression) expression).getExpression(), depth + 1);
        }
        if (expression instanceof KtNameReferenceExpression) {
            return hqlTextOf(localInitializer((KtNameReferenceExpression) expression, depth), depth + 1);
        }
        if (expression instanceof KtBinaryExpression) {
            return concatenatedText((KtBinaryExpression) expression, depth);
        }
        return null;
    }

    /**
     * 字面量字符串模板 → 文本值。
     *
     * <p>任一条目不是字面量（插值 / 转义）就整体放弃——转义序列的源码文本与运行值不等价
     * （{@code \n} 与换行），拿源文本当 SQL 会把 {@code \n} 两个字面字符带进预览。</p>
     */
    private static @Nullable String literalText(@NotNull KtStringTemplateExpression template) {
        List<KtStringTemplateEntry> entries = new ArrayList<>();
        for (KtStringTemplateEntry entry : template.getEntries()) {
            entries.add(entry);
        }
        if (entries.isEmpty()) return null;
        for (KtStringTemplateEntry entry : entries) {
            if (!(entry instanceof KtLiteralStringTemplateEntry)) return null;
        }
        StringBuilder out = new StringBuilder();
        for (KtStringTemplateEntry entry : entries) out.append(entry.getText());
        String text = out.toString();
        return text.isBlank() ? null : text;
    }

    /**
     * 局部变量承载：在同一 {@link KtNamedFunction}（无函数则整文件）里找<b>声明于引用之前</b>的同名
     * {@code val}/{@code var} 初始化式。
     *
     * <p>按文本偏移取「最后一个声明」，即 Kotlin 的最近遮蔽；不做类型解析（Kotlin 类型解析要 Analysis API，
     * 属 D3 明确不碰的深水区），故非 String 初始化式会在下一层 hqlTextOf 里自然落空。</p>
     */
    private static @Nullable KtExpression localInitializer(@NotNull KtNameReferenceExpression ref, int depth) {
        if (depth > MAX_VARIABLE_DEPTH) return null;
        String name = ref.getReferencedName();
        if (name == null || name.isEmpty()) return null;
        PsiElement scope = PsiTreeUtil.getParentOfType(ref, KtNamedFunction.class);
        if (scope == null) scope = PsiTreeUtil.getParentOfType(ref, KtFile.class);
        if (scope == null) return null;
        KtProperty last = null;
        for (KtProperty property : PsiTreeUtil.collectElementsOfType(scope, KtProperty.class)) {
            if (name.equals(property.getName())
                && property.getInitializer() != null
                && property.getTextOffset() < ref.getTextOffset()) {
                last = property;
            }
        }
        return last != null ? last.getInitializer() : null;
    }

    /** {@code +} 拼接：两端均可静态求值时拼接，否则放弃（不猜运行期内容）。 */
    private static @Nullable String concatenatedText(@NotNull KtBinaryExpression expr, int depth) {
        if (!"+".equals(expr.getOperationReference().getReferencedName())) return null;
        String left = hqlTextOf(expr.getLeft(), depth + 1);
        if (left == null) return null;
        String right = hqlTextOf(expr.getRight(), depth + 1);
        if (right == null) return null;
        return left + right;
    }
}
