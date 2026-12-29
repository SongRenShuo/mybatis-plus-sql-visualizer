// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/FormatSourceSqlAction.kt 移植
// （默认参 `original: AnAction? = null` → 无参 + 单参两个构造；`sealed interface Target` + 两个 `data class`
//  → private 接口 + 两个 record（record 访问器无 get 前缀）；companion 常量/函数 → 类静态成员）
package cn.song.mybatisplus.visualizer.ui.format;

import cn.song.mybatisplus.visualizer.ui.AnnotationSqlPreviewService;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaTokenType;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiPolyadicExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import kotlin.Pair;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 源码 SQL 就地格式化（FR-0068，主控拍板形态：编辑器右键菜单 + ReformatCode 条件接管共存）。
 *
 * <p>两个入口，光标落点判定（update，BGT）：</p>
 * <ul>
 * <li><b>注解 SQL</b>（Java 文件）：光标处 PSI 上爬到 {@link AnnotationSqlPreviewService#isSqlAnnotation}
 * 为真的 {@code @Select/@Insert/@Update/@Delete}；<b>仅全字面量串接</b>（value 元素全部是字符串字面量/文本块，
 * 无变量/三元/静态引用）才可用——运行时拼接的段无法静态重排，与预览链 {@code complete=false} 降级语义一致；</li>
 * <li><b>XML 语句 SQL</b>（mapper XML）：光标处 XmlTag 上爬到 {@code <select|insert|update|delete>} 且父级是
 * {@code <mapper>}（与 {@code XmlSqlGutterLineMarkerProvider} 同判据）；{@code <sql>} 片段同样支持。</li>
 * </ul>
 *
 * <p>写回（actionPerformed，EDT）：重排结果经 {@link WriteCommandAction} 写 document（单 command，一次
 * Ctrl+Z 整体回退）→ {@code PsiDocumentManager.commitDocument} 同步 PSI。重排内核：</p>
 * <ul>
 * <li>注解：各字面量段文本按 MyBatis 拼接规则 join 后走 {@link MyBatisSqlTextFormatter#format}，整体替换
 * <b>第一个字面量段</b>、其余段置空串（保持注解语法合法、跨段重排边界不猜）；</li>
 * <li>XML：语句体文本走 {@link MyBatisSqlTextFormatter#format}（动态标签骨架逐字节保持），缩进基线取语句体
 * 首行原文缩进，整段替换语句体。</li>
 * </ul>
 *
 * <p>语义等价红线：只动空白/换行/缩进；安全闸门四元指纹兜底（{@code MyBatisSqlTextFormatter.safetyCheck}）；
 * 格式化前后文本一致时给「已是最简形态」轻提示（对齐 {@code notifyIfFormatUnchanged} 口径），不产生空写命令。</p>
 *
 * <h2>ReformatCode 接管形态（第二笔，快捷键调研报告 20261229-1810 方案 A，主控拍板）</h2>
 *
 * <p>本类<b>无参构造</b>时是普通独立动作（plugin.xml 右键菜单注册用）；<b>带 {@code original} 构造</b>时是
 * {@code ReformatCode} 的委托型接管件（{@code AnActionWrapper}）——由 {@link ReformatCodeTakeover} 换入全局
 * {@code ReformatCode} 槽位：</p>
 * <ul>
 * <li>update：光标命中 SQL 区域 → 启用 + 文案换「格式化 SQL」；未命中 → {@code original.update(e)}
 * （平台原判定原样跑，逐字节委托）；</li>
 * <li>actionPerformed：命中 → 就地格式化写回；未命中 → {@code original.actionPerformed(e)}。</li>
 * <li>{@code AnActionWrapper} 递归委托 {@code isDumbAware}（平台 ReformatCodeAction 自身 DumbAware）、
 * {@code getActionUpdateThread}（原动作 BGT）、LightEdit 兼容性——判定线程/索引态语义与原动作一致
 * （先例 {@code EditorCommentShortcuts.DashLineCommentAction}，243 真机验证）。</li>
 * <li>键位不写死：换入后平台回填 {@code ProxyShortcutSet("ReformatCode")} 按活动 keymap 惰性解析。</li>
 * </ul>
 *
 * <p>update 判定 O(1)（PSI 结构上爬，无 resolve/无索引/无全文扫描），符合按键裁决点性能纪律
 * （报告 §7-1：&gt;1s 触发 ActionUpdater WARN）。</p>
 */
public class FormatSourceSqlAction extends AnAction {

    /** 接管形态的委托件（右键菜单独立形态为 null；{@link ReformatCodeTakeover} 换回原动作时读取）。 */
    public final AnAction reformatDelegate;

    /** Kotlin {@code internal val reformatDelegate} 的 Java 属性访问形态。 */
    @Nullable
    public AnAction getReformatDelegate() {
        return reformatDelegate;
    }

    /** 独立动作形态（plugin.xml 右键菜单注册）。 */
    public FormatSourceSqlAction() {
        this(null);
    }

    /** 接管形态（{@code original} 为平台原 {@code ReformatCode} 动作）。 */
    public FormatSourceSqlAction(@Nullable AnAction original) {
        this.reformatDelegate = original;
        // 接管形态：换入的是同一 action id，菜单/工具栏文案与图标沿用原动作模板，表现层不得退化
        if (original != null) {
            getTemplatePresentation().copyFrom(original.getTemplatePresentation());
        }
    }

    // 仅做 PSI 结构读取（无 resolve / 无索引），按 BGT 惯例（对齐 ConvertToSqlAction；
    // 与平台 ReformatCodeAction 的 BGT 一致）
    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        Target target = targetOf(e);
        if (target != null) {
            e.getPresentation().setEnabledAndVisible(true);
            e.getPresentation().setText(
                    MpSqlVisualizerBundle.message("action.cn.song.mybatisplus.visualizer.FormatSourceSql.text"));
            e.getPresentation().setDescription(
                    MpSqlVisualizerBundle.message("action.cn.song.mybatisplus.visualizer.FormatSourceSql.description"));
            return;
        }
        // 未命中 SQL 区域：接管形态逐字节委托平台原动作；独立形态（右键菜单）隐藏
        AnAction delegate = reformatDelegate;
        if (delegate != null) {
            delegate.update(e);
        } else {
            e.getPresentation().setEnabledAndVisible(false);
        }
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) return;
        Target target = targetOf(e);
        if (target instanceof Target.Annotation annotation) {
            formatAnnotation(project, annotation.annotation());
        } else if (target instanceof Target.XmlStatement statement) {
            formatXmlStatement(project, statement.tag());
        } else {
            AnAction delegate = reformatDelegate;
            if (delegate != null) delegate.actionPerformed(e);
        }
    }

    // ------------------------------------------------------------------
    // 光标目标判定（update / actionPerformed 共用）
    // ------------------------------------------------------------------

    /** 光标处目标（Kotlin {@code sealed interface Target} + 两个 {@code data class} → private 接口 + record）。 */
    private interface Target {
        record Annotation(PsiAnnotation annotation) implements Target {
        }

        record XmlStatement(XmlTag tag) implements Target {
        }
    }

    /**
     * 光标处目标：文件 + 光标处 PSI 元素 → 注解 / XML 语句 tag。
     *
     * <p><b>元素按 EDITOR 的 caret offset 取</b>（{@link #elementAt}）——不能只读
     * {@code CommonDataKeys.PSI_ELEMENT}：右键菜单与 ReformatCode（快捷键 / Find Action）两条链路的
     * data context 都不提供该键，动作会永远置灰（243 真机实测：右键菜单里条目不可选、
     * Ctrl+Alt+L 一路委托给原生 Reformat）。</p>
     */
    private static Target targetOf(AnActionEvent e) {
        PsiFile file = fileOf(e);
        if (file == null) return null;
        PsiElement element = elementAt(e, file);
        if (element == null) return null;
        if (file instanceof XmlFile) {
            // 光标可能落在**动态子标签内**（`<if>`/`<foreach>`/`<where>`…，真机常态）——
            // 一路向上爬到最近的语句 tag；爬到 `<mapper>` 仍不命中则判无目标
            XmlTag tag = PsiTreeUtil.getParentOfType(element, XmlTag.class, false);
            if (tag == null) return null;
            while (!isFormatableXmlStatement(tag)) {
                XmlTag parent = tag.getParentTag();
                if (parent == null) return null;
                tag = parent;
            }
            return new Target.XmlStatement(tag);
        }
        if (file instanceof PsiJavaFile) {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(element, PsiAnnotation.class, false);
            if (annotation == null) return null;
            if (!AnnotationSqlPreviewService.INSTANCE.isSqlAnnotation(annotation)) return null;
            if (AnnotationSqlPreviewService.PROVIDER_ANNOTATIONS.contains(shortNameOf(annotation))) {
                return null; // Provider：SQL 由 Java 生成，无源码文本可写回
            }
            if (!allValueLiterals(annotation)) return null; // 含运行时拼接：不重排
            return new Target.Annotation(annotation);
        }
        return null;
    }

    /** 当前文件：{@code PSI_FILE} 优先，缺失时从编辑器 document 反查（BGT 安全，只读 PSI）。 */
    private static PsiFile fileOf(AnActionEvent e) {
        PsiFile file = e.getData(CommonDataKeys.PSI_FILE);
        if (file != null) return file;
        Project project = e.getProject();
        if (project == null) return null;
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        if (editor == null) return null;
        return PsiDocumentManager.getInstance(project).getPsiFile(editor.getDocument());
    }

    /**
     * 光标处 PSI 元素：<b>编辑器 caret offset</b> 优先（{@code file.findElementAt}），
     * 无编辑器（如项目视图右键）时回落 {@code CommonDataKeys.PSI_ELEMENT}。
     */
    private static PsiElement elementAt(AnActionEvent e, PsiFile file) {
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        if (editor != null) {
            int offset = editor.getCaretModel().getOffset();
            if (offset >= 0) {
                PsiElement at = file.findElementAt(offset);
                if (at != null) return at;
            }
        }
        return e.getData(CommonDataKeys.PSI_ELEMENT);
    }

    /** XML 可格式化语句：mapper 直属语句标签 + {@code <sql>} 片段（截图 2 形态）。 */
    public static boolean isFormatableXmlStatement(XmlTag tag) {
        if (!FORMATABLE_XML_TAGS.contains(tag.getName())) return false;
        XmlTag parent = tag.getParentTag();
        if (parent == null) return false;
        return "mapper".equals(parent.getName());
    }

    /**
     * value 元素是否全部为字符串字面量形态：单值 / 数组（{@code @Select({"a", "b"})}）/ {@code +} 串接
     * （{@code @Select("a " + "b")}，截图 1 的主形态）。只做 PSI 结构判定，<b>零常量求值</b>
     * （update 路径轻量）；字面量内的 {@code \n} 转义由写回时的求值路径处理。
     */
    private static boolean allValueLiterals(PsiAnnotation annotation) {
        PsiAnnotationMemberValue value = annotation.findAttributeValue(null);
        if (value == null) return false;
        return literalGroups(value) != null;
    }

    /**
     * 把注解 value 拆成「字面量段组」：外层＝数组元素（MyBatis 以空格连接），内层＝{@code +} 串接的操作数
     * （MyBatis 直接拼接）。任一处出现非字符串字面量（变量/三元/静态引用/方法调用）→ 返回 null：
     * 运行时拼接的段无法静态重排（与预览链 {@code complete=false} 降级语义一致，不猜）。
     */
    private static @Nullable List<List<PsiLiteralExpression>> literalGroups(PsiAnnotationMemberValue value) {
        if (value instanceof PsiArrayInitializerMemberValue array) {
            List<List<PsiLiteralExpression>> groups = new ArrayList<>();
            for (PsiAnnotationMemberValue initializer : array.getInitializers()) {
                List<PsiLiteralExpression> group = literalGroup(initializer);
                if (group == null) return null;
                groups.add(group);
            }
            return groups.isEmpty() ? null : groups; // Kotlin `groups.ifEmpty { null }`
        }
        List<PsiLiteralExpression> single = literalGroup(value);
        if (single == null) return null;
        List<List<PsiLiteralExpression>> out = new ArrayList<>(1);
        out.add(single);
        return out;
    }

    /** 单个 value 元素的字面量段（{@code +} 串接递归展开）；含非字面量操作数 → null。 */
    private static @Nullable List<PsiLiteralExpression> literalGroup(PsiAnnotationMemberValue value) {
        if (value instanceof PsiLiteralExpression literal) {
            return literal.getValue() instanceof String ? List.of(literal) : null;
        }
        if (value instanceof PsiPolyadicExpression polyadic) {
            if (polyadic.getOperationTokenType() != JavaTokenType.PLUS) return null;
            List<PsiLiteralExpression> out = new ArrayList<>();
            for (PsiExpression operand : polyadic.getOperands()) {
                // Kotlin `literalGroup(operand)`：operand 是 PsiExpression，Kotlin 侧类型同为
                // PsiAnnotationMemberValue（PsiExpression 即其子型）
                List<PsiLiteralExpression> part = literalGroup((PsiAnnotationMemberValue) operand);
                if (part == null) return null;
                out.addAll(part);
            }
            return out.isEmpty() ? null : out;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 注解：段偏移替换
    // ------------------------------------------------------------------

    private static void formatAnnotation(Project project, PsiAnnotation annotation) {
        PsiAnnotationMemberValue value = annotation.findAttributeValue(null);
        if (value == null) return;
        List<List<PsiLiteralExpression>> groups = literalGroups(value);
        if (groups == null) return;
        List<PsiLiteralExpression> segments = new ArrayList<>();
        for (List<PsiLiteralExpression> group : groups) segments.addAll(group);
        if (segments.isEmpty()) return;

        // 段文本：字面量求值（`\n`/文本块/unicode 转义由 PSI 完成）；数组元素之间按 MyBatis 规则
        // 以空格连接、`+` 串接按原样拼接——与预览链 constantExpression 的折叠语义一致
        List<String> elementTexts = new ArrayList<>(groups.size());
        for (List<PsiLiteralExpression> group : groups) {
            StringBuilder sb = new StringBuilder();
            for (PsiLiteralExpression literal : group) {
                Object literalValue = literal.getValue();
                sb.append(literalValue instanceof String s ? s : "");
            }
            elementTexts.add(sb.toString());
        }
        String joined = String.join(" ", elementTexts).trim();
        if (joined.isEmpty()) return;
        // R4/L-6：`<script>` 外壳不规范（`<script >` / `</script>` 后有内容）→ 不写回
        //（外壳本身是 SQL 是否进 MyBatis 脚本分支的前提，插件不得替用户改，只提示）
        String shellIssue = MyBatisSqlTextFormatter.scriptShellIssue(joined);
        if (shellIssue != null) {
            notifyShellIssue(project, shellIssue);
            return;
        }
        String formatted = MyBatisSqlTextFormatter.format(joined);
        if (formatted.equals(joined)) {
            notifyUnchanged(project);
            return;
        }

        // 段偏移替换：首段承载格式化全文，其余段置空串（保持 `"" + "…"` 语法合法）。
        // 编辑按 offset **降序**应用——先改前面的段会让后面段的偏移失效（PSI 未提交前
        // textRange 仍是旧坐标，而 document 偏移已经变了）
        Document document = PsiDocumentManager.getInstance(project).getDocument(annotation.getContainingFile());
        if (document == null) return;
        String indent = lineIndentAt(document, annotation.getTextOffset());
        List<Pair<TextRange, String>> edits = new ArrayList<>();
        edits.add(new Pair<>(segments.get(0).getTextRange(), quote(formatted, indent)));
        for (PsiLiteralExpression rest : segments.subList(1, segments.size())) {
            edits.add(new Pair<>(rest.getTextRange(), "\"\""));
        }
        edits.sort(Comparator.comparingInt(
                (Pair<TextRange, String> edit) -> edit.getFirst().getStartOffset()).reversed());
        String commandName = MpSqlVisualizerBundle.message("format.source.commandName");
        WriteCommandAction.runWriteCommandAction(project, commandName, null, (Runnable) () -> {
            for (Pair<TextRange, String> edit : edits) {
                document.replaceString(edit.getFirst().getStartOffset(), edit.getFirst().getEndOffset(),
                        edit.getSecond());
            }
            PsiDocumentManager.getInstance(project).commitDocument(document);
        });
    }

    /**
     * 写回字面量：单行文本用普通双引号串；含换行走 text block（JDK 15+ 形态，mapper 源码常见）。
     *
     * <p>三条取值保真口径（平台面测试 {@code 自证_quote文本块_…} + {@code test注解串接写回_取值与内核产物逐字节一致}
     * 锁定）：</p>
     * <ol>
     * <li>反斜杠一律转义——text block 同样处理转义序列，{@code \_} 之类会直接编译失败；</li>
     * <li>每行与闭合定界符都加同一 {@code baseIndent}（incidental indentation 剥掉后取值与 {@code text} 一致，
     * 闭合定界符的缩进参与最小缩进计算）；</li>
     * <li>末行用 {@code \} 续行符收尾——否则闭合定界符前的换行会<b>变成 SQL 尾部多出来的 {@code \n}</b>
     * （text block 的内容含最后一个换行）；{@code text} 本身以换行结尾时按原样保留。</li>
     * </ol>
     * <p>注：text block 会剥掉行尾空白（Java 语义），格式化产物行尾无空白，不受影响。</p>
     */
    private static String quote(String text, String baseIndent) {
        if (text.indexOf('\n') < 0) {
            return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
        String escaped = text.replace("\\", "\\\\").replace("\"\"\"", "\\\"\\\"\\\"");
        boolean endsWithNewline = escaped.endsWith("\n");
        // Kotlin `split("\n")` 保留尾部空串 → Java 必须显式 limit=-1
        String[] split = escaped.split("\n", -1);
        int partsLength = endsWithNewline ? split.length - 1 : split.length;
        StringBuilder body = new StringBuilder();
        for (int index = 0; index < partsLength; index++) {
            if (index > 0) body.append('\n');
            String line = split[index];
            if (line.isEmpty()) continue;
            if (index == partsLength - 1 && !endsWithNewline) {
                body.append(baseIndent).append(line).append('\\');
            } else {
                body.append(baseIndent).append(line);
            }
        }
        return "\"\"\"\n" + body + "\n" + baseIndent + "\"\"\"";
    }

    /** 行首缩进（{@code offset} 所在行的前导空白）。 */
    private static String lineIndentAt(Document document, int offset) {
        int lineStart = document.getLineStartOffset(document.getLineNumber(offset));
        CharSequence chars = document.getImmutableCharSequence();
        int i = lineStart;
        while (i < offset && i < chars.length()
                && (chars.charAt(i) == ' ' || chars.charAt(i) == '\t')) {
            i++;
        }
        return chars.subSequence(lineStart, i).toString();
    }

    // ------------------------------------------------------------------
    // XML：语句体替换
    // ------------------------------------------------------------------

    private static void formatXmlStatement(Project project, XmlTag tag) {
        // 语句体 = 混合内容（文本 + 动态子标签）整体文本；骨架保持由内核负责
        String body = tag.getValue().getText();
        if (body.isBlank()) return;
        // 比较基线：内核吃进去前会剥掉公共缩进（dedent），所以「已是最简」判定也按剥完的形态比
        String baseline = MyBatisSqlTextFormatter.dedent(body).trim();
        String formatted = MyBatisSqlTextFormatter.format(body);
        if (formatted.equals(baseline)) {
            notifyUnchanged(project);
            return;
        }
        // 缩进基线：语句体首行原文缩进（对齐 XML 惯例——语句体整体内移一层）
        String indent = "";
        for (String line : body.split("\r\n|\n|\r", -1)) {
            if (!line.isBlank()) {
                int i = 0;
                while (i < line.length() && line.charAt(i) == ' ') i++;
                indent = line.substring(0, i);
                break;
            }
        }
        String[] formattedLines = formatted.split("\r\n|\n|\r", -1);
        StringBuilder indented = new StringBuilder();
        for (int i = 0; i < formattedLines.length; i++) {
            if (i > 0) indented.append('\n');
            String line = formattedLines[i];
            indented.append(line.isEmpty() ? line : indent + line);
        }
        replaceTagBody(project, tag, indented.toString());
    }

    /**
     * 语句体替换：只替换<b>语句体范围</b>（起始标签的 {@code >} 之后 → 结束标签的 {@code </} 之前）。
     *
     * <p>不能按 {@code tag.children} 取范围——{@code XmlTag} 的 children 含起始标签 token 与 XmlAttribute，
     * 按首尾 child 取会把 {@code <select id="…">} 与 {@code </select>} 一并替换掉（整条语句 tag 被抹掉、
     * 文件变成非法 XML；平台面测试 {@code testXML语句体_只重排语句体_起止标签与属性逐字节不动} 锁定）。</p>
     */
    private static void replaceTagBody(Project project, XmlTag tag, String newBody) {
        Document document = PsiDocumentManager.getInstance(project).getDocument(tag.getContainingFile());
        if (document == null) return;
        CharSequence chars = document.getImmutableCharSequence();
        int tagStart = tag.getTextRange().getStartOffset();
        int tagEnd = tag.getTextRange().getEndOffset();
        Integer startTagEnd = startTagEndOffset(chars, tagStart, tagEnd);
        if (startTagEnd == null) return;
        int endTagStart = lastIndexOf(chars, "</", tagEnd - 1);
        if (endTagStart < startTagEnd) return; // 自闭合 / 无结束标签：没有可替换的语句体
        String replacement = "\n" + newBody + "\n" + lineIndentAt(document, tagStart);
        String commandName = MpSqlVisualizerBundle.message("format.source.commandName");
        WriteCommandAction.runWriteCommandAction(project, commandName, null, (Runnable) () -> {
            document.replaceString(startTagEnd, endTagStart, replacement);
            PsiDocumentManager.getInstance(project).commitDocument(document);
        });
    }

    /**
     * 起始标签闭合 {@code >} 之后的位置（引号域内的 {@code >} 不算——{@code test="a > b"} 合法且常见）。
     * 只在 {@code from}..{@code limit}（语句 tag 自身范围）内扫描。
     */
    private static @Nullable Integer startTagEndOffset(CharSequence chars, int from, int limit) {
        int i = from;
        Character quote = null;
        while (i < limit) {
            char c = chars.charAt(i);
            Character q = quote;
            if (q != null) {
                if (c == q.charValue()) quote = null;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '>') {
                return i + 1;
            }
            i++;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 轻提示
    // ------------------------------------------------------------------

    private static void notifyUnchanged(Project project) {
        notify(project, MpSqlVisualizerBundle.message("format.source.alreadyFormatted"), NotificationType.INFORMATION);
    }

    /** R4 外壳不规范：不写回，给可见提示（{@code <script >} 会整段漏进 SQL、{@code </script>} 后有内容会解析炸）。 */
    private static void notifyShellIssue(Project project, String issue) {
        notify(project, MpSqlVisualizerBundle.message("format.source.scriptShellIssue", issue),
                NotificationType.WARNING);
    }

    private static void notify(Project project, String content, NotificationType type) {
        if (ApplicationManager.getApplication().isUnitTestMode()) return;
        try { // runCatching 等价：通知链路失败不影响动作主链
            new Notification(NOTIFICATION_GROUP_ID, MpSqlVisualizerBundle.message("format.source.title"), content, type)
                    .notify(project);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------
    // companion object（Kotlin 伴生 → Java 静态成员）
    // ------------------------------------------------------------------

    /** 插件动作 ID（plugin.xml 中注册）。 */
    public static final String ACTION_ID = "cn.song.mybatisplus.visualizer.FormatSourceSql";

    private static final String NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview";

    /** 可格式化 XML 标签：mapper 语句 + {@code <sql>} 片段。 */
    public static final Set<String> FORMATABLE_XML_TAGS = Set.of("select", "insert", "update", "delete", "sql");

    /** 注解 SQL 短名（qualifiedName 末段；无法解析时回落空串）。 */
    public static String shortNameOf(PsiAnnotation annotation) {
        String qn = annotation.getQualifiedName();
        if (qn == null) return "";
        int idx = qn.lastIndexOf('.');
        return idx < 0 ? qn : qn.substring(idx + 1);
    }

    // ------------------------------------------------------------------
    // Kotlin stdlib 等价辅助
    // ------------------------------------------------------------------

    /** Kotlin {@code CharSequence.lastIndexOf(String, startIndex)}：从 {@code startIndex} 反向找最后一次出现。 */
    private static int lastIndexOf(CharSequence chars, String target, int startIndex) {
        int limit = Math.min(startIndex, chars.length() - target.length());
        for (int i = limit; i >= 0; i--) {
            boolean match = true;
            for (int j = 0; j < target.length(); j++) {
                if (chars.charAt(i + j) != target.charAt(j)) {
                    match = false;
                    break;
                }
            }
            if (match) return i;
        }
        return -1;
    }
}
