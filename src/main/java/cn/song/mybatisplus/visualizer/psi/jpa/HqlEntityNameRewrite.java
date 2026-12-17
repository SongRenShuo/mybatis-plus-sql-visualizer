// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/HqlEntityNameRewrite.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.util.PsiTreeUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry;
import org.jetbrains.kotlin.psi.KtNamedFunction;
import org.jetbrains.kotlin.psi.KtStringTemplateExpression;

/**
 * T-EntityNameAmbiguityQuickFix P2：<b>歧义通知的「改用完整类名」改写器</b>。
 *
 * <p>歧义（同名实体多个候选）在插件里是<b>终态</b>：不猜胜者、SQL 降级为 {@code unknown_table}。确定性的解只有
 * 一个——让用户把 HQL 里的短名改成完整类名（FQN）。FQN 写法在当前解析链下可唯一命中（W3 拓宽对
 * qualified 名同样生效），转换器替换实体名的正则也按整串转义并带 {@code (?<![\w.$])} 前视，{@code FROM a.b.C w}
 * 能正确渲染成表名。</p>
 *
 * <p>本文件的两层：</p>
 * <ol>
 *   <li><b>纯逻辑</b>（{@link #quoteWidth} / {@link #rewrittenText}）：只吃字符串，不碰 PSI，可脱离平台断言；</li>
 *   <li><b>定位 + 落盘</b>（{@link #locateTarget} / {@link #apply}）：把纯逻辑接到真实字面量上，写文档走
 *       {@link WriteCommandAction}，只在<b>目标字面量的内容区</b>里做替换。</li>
 * </ol>
 *
 * <p>有意保留的保守边界（宁可少挂动作，也不猜着改文件）：</p>
 * <ul>
 *   <li>定位不到唯一字面量（来源不是 DAO HQL 预览、字面量由拼接/插值拼成、同一方法里多段都像目标）⇒
 *       返回 null，调用方<b>不挂动作</b>，保持既有歧义文案；</li>
 *   <li>字面量内容在用户点击时已变化（文件被编辑过）⇒ 放弃改写并提示，不按旧偏移硬改。</li>
 * </ul>
 *
 * <p>master object HqlEntityNameRewrite 的静态承载。</p>
 */
public final class HqlEntityNameRewrite {

    private static final Logger LOG = Logger.getInstance(HqlEntityNameRewrite.class);

    private static final String PREVIEW_NOTIFICATION_GROUP = "cn.song.mybatisplus.visualizer.preview";

    private HqlEntityNameRewrite() {
    }

    /**
     * 改写目标：<b>引号之间</b>的内容区（文件绝对偏移，左闭右开）+ 该区的原始源码文本。
     *
     * <p>用内容区而非整个字面量，是为了替换时绝不碰引号本身（Java/Kotlin 的字符串定界符与转义保持原样）。</p>
     */
    public record LiteralTarget(PsiFile file, int contentStart, int contentEnd, String rawText) {
    }

    /**
     * 字面量源码文本的内容区引号宽度：{@code """…"""} = 3，{@code "…"} = 1，其它（字符/数字字面量等）＝null。
     *
     * <p>Java 文本块与 Kotlin 原始字符串都用三引号，两者按同一口径处理。</p>
     *
     * @return 引号宽度；不可判定返回 null
     */
    static @Nullable Integer quoteWidth(String literalText) {
        if (literalText.length() >= 6 && literalText.startsWith("\"\"\"") && literalText.endsWith("\"\"\"")) return 3;
        if (literalText.length() >= 2 && literalText.startsWith("\"") && literalText.endsWith("\"")) return 1;
        return null;
    }

    /**
     * 把字面量内容区里的实体名<b>全部</b>替换为 {@code newFqn}；没有命中返回 null（调用方据此不改文件）。
     *
     * <p>匹配口径与转换器替换实体名同源：整串转义 + {@code (?<![\w.$])} 前视 + {@code (?![\w$])} 后视，保证</p>
     * <ul>
     *   <li>{@code Inventory} 不会命中 {@code WmsInventory} 的尾部，也不会命中已经限定过的 {@code a.b.Inventory}；</li>
     *   <li>同一字面量里出现多次（如子查询 {@code from Inventory i where i.id in (select ...) from Inventory}）
     *       全部替换（正则全局替换）。</li>
     * </ul>
     */
    static @Nullable String rewrittenText(String rawText, String oldName, String newFqn) {
        if (oldName.isBlank() || oldName.equals(newFqn)) return null;
        Pattern pattern = Pattern.compile("(?<![\\w.$])" + Pattern.quote(oldName) + "(?![\\w$])");
        Matcher matcher = pattern.matcher(rawText);
        if (!matcher.find()) return null;
        return matcher.replaceAll(Matcher.quoteReplacement(newFqn));
    }

    /**
     * 从宿主上下文（DAO 方法 / 调用锚点）定位<b>唯一</b>目标字面量。
     *
     * <p>判定标准是「这个字面量的 HQL 根实体就是 {@code entityName}」——即调用方拿到的歧义实体名本身来自这条
     * HQL 的根实体提取，故只有承载它的字面量才算目标。找不到或多于一个匹配都返回 null（不挂动作）。</p>
     */
    public static @Nullable LiteralTarget locateTarget(@Nullable PsiElement context, String entityName) {
        if (entityName.isBlank()) return null;
        if (context == null) return null;
        PsiElement scope = enclosingScope(context);
        if (scope == null) return null;
        List<PsiElement> collected = new ArrayList<>();
        PsiTreeUtil.collectElements(scope, element -> {
            if (isStaticStringLiteral(element)) collected.add(element);
            return false;
        });
        LiteralTarget only = null;
        for (PsiElement element : collected) {
            LiteralTarget target = targetOf(element);
            if (target == null) continue;
            if (!entityName.equals(HqlEntityNameExtractor.extract(target.rawText()))) continue;
            if (only != null) return null;
            only = target;
        }
        return only;
    }

    /**
     * 执行改写：把 {@code target} 内容区里的 {@code oldName} 换成 {@code newFqn}。
     *
     * @return true＝文档已被改写；false＝无需改写 / 文件或内容已失效（调用方据此给用户提示）
     */
    public static boolean apply(Project project, LiteralTarget target, String oldName, String newFqn) {
        String newText = rewrittenText(target.rawText(), oldName, newFqn);
        if (newText == null) return false;
        PsiFile file = target.file();
        if (!file.isValid()) return false;
        PsiDocumentManager documentManager = PsiDocumentManager.getInstance(project);
        var document = documentManager.getDocument(file);
        if (document == null) return false;
        // 定位（PSI）之后文档可能已有未提交改动：先同步，否则按旧偏移改会破坏相邻内容。
        documentManager.commitDocument(document);
        TextRange range = new TextRange(target.contentStart(), target.contentEnd());
        if (range.getEndOffset() > document.getTextLength()
                || !document.getText(range).equals(target.rawText())) {
            LOG.info("entity-name-rewrite: literal no longer matches target (" + file.getName() + "); skipped");
            return false;
        }
        Boolean applied = WriteCommandAction.writeCommandAction(project, file)
                .compute(() -> {
                    document.replaceString(range.getStartOffset(), range.getEndOffset(), newText);
                    return true;
                });
        if (Boolean.TRUE.equals(applied)) {
            // 提交在写命令之外（平台惯例）：写命令只负责改文档，PSI 重解析由平台在提交时完成。
            documentManager.commitDocument(document);
            LOG.info("entity-name-rewrite: " + file.getName() + " " + oldName + " → " + newFqn);
        }
        return Boolean.TRUE.equals(applied);
    }

    /** 改写失败的可见反馈（成功则无需多言：编辑器里当场可见，通知按平台习惯自动消失）。 */
    public static void notifyRewriteFailed(Project project, String entityName, String fqn) {
        NotificationGroupManager.getInstance()
                .getNotificationGroup(PREVIEW_NOTIFICATION_GROUP)
                .createNotification(
                        MpSqlVisualizerBundle.message("preview.entityNameAmbiguity.rewriteFailed.title"),
                        MpSqlVisualizerBundle.message("preview.entityNameAmbiguity.rewriteFailed.content", entityName, fqn),
                        NotificationType.WARNING)
                .notify(project);
    }

    /** 承载字面量的最近一层「方法 / 文件」——只在这层里找，避免把同文件别的 DAO 方法的 HQL 当成目标。 */
    private static @Nullable PsiElement enclosingScope(PsiElement context) {
        PsiElement element = context;
        while (element != null) {
            if (element instanceof PsiMethod || element instanceof KtNamedFunction || element instanceof PsiFile) return element;
            element = element.getParent();
        }
        return context.getContainingFile();
    }

    /**
     * 静态可求值的字符串字面量：Java/Kotlin 双载体（align master）。
     *
     * <p>Kotlin 侧要求<b>每个条目都是字面量条目</b>：含插值（{@code "FROM $t w"}）的模板运行期取值不可知；
     * 按源码文本改写会改到错的位置，宁可不给按钮。</p>
     */
    private static boolean isStaticStringLiteral(PsiElement element) {
        if (element instanceof PsiLiteralExpression) {
            return ((PsiLiteralExpression) element).getValue() instanceof String;
        }
        if (element instanceof KtStringTemplateExpression) {
            org.jetbrains.kotlin.psi.KtStringTemplateExpression template =
                    (KtStringTemplateExpression) element;
            if (template.getEntries().length == 0) return false;
            for (org.jetbrains.kotlin.psi.KtStringTemplateEntry entry : template.getEntries()) {
                if (!(entry instanceof KtLiteralStringTemplateEntry)) return false;
            }
            return true;
        }
        return false;
    }

    /** 字面量 → 内容区目标；引号宽度不可判定（非常量字符串字面量）时返回 null。 */
    private static @Nullable LiteralTarget targetOf(PsiElement literal) {
        String text = literal.getText();
        Integer width = quoteWidth(text);
        if (width == null) return null;
        PsiFile file = literal.getContainingFile();
        if (file == null) return null;
        int start = literal.getTextRange().getStartOffset() + width;
        int end = literal.getTextRange().getEndOffset() - width;
        if (end < start) return null;
        return new LiteralTarget(file, start, end, text.substring(width, text.length() - width));
    }
}
