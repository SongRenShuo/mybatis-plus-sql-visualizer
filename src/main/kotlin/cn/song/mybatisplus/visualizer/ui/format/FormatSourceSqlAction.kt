package cn.song.mybatisplus.visualizer.ui.format

import cn.song.mybatisplus.visualizer.ui.AnnotationSqlPreviewService
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.JavaTokenType
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiAnnotationMemberValue
import com.intellij.psi.PsiArrayInitializerMemberValue
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiPolyadicExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag

/**
 * 源码 SQL 就地格式化（FR-0068，主控拍板形态：编辑器右键菜单 + ReformatCode 条件接管共存）。
 *
 * 两个入口，光标落点判定（update，BGT）：
 * - **注解 SQL**（Java 文件）：光标处 PSI 上爬到 [AnnotationSqlPreviewService.isSqlAnnotation] 为真的
 *   `@Select/@Insert/@Update/@Delete`；**仅全字面量串接**（value 元素全部是字符串字面量/文本块，无
 *   变量/三元/静态引用）才可用——运行时拼接的段无法静态重排，与预览链 `complete=false` 降级语义一致；
 * - **XML 语句 SQL**（mapper XML）：光标处 XmlTag 上爬到 `<select|insert|update|delete>` 且父级是
 *   `<mapper>`（与 `XmlSqlGutterLineMarkerProvider` 同判据）；`<sql>` 片段同样支持。
 *
 * 写回（actionPerformed，EDT）：重排结果经 `WriteCommandAction` 写 document（单 command，一次
 * Ctrl+Z 整体回退）→ `PsiDocumentManager.commitDocument` 同步 PSI。重排内核：
 * - 注解：各字面量段文本按 MyBatis 拼接规则 join 后走 [MyBatisSqlTextFormatter.format]，整体替换
 *   **第一个字面量段**、其余段连同连接符一并删除（保持注解语法合法、跨段重排边界不猜；旧版把
 *   其余段置空串，产物尾部会留下 `+ "" + ""`，2026-12-30 缺陷修复改为删除，见 [dropRangeAfterFirst]）；
 *   写回字面量的**形态跟随原首段**（原 text block → text block；原普通字符串 → 普通字符串，
 *   JDK 8 可编译，见 [quote]）；
 * - XML：语句体文本走 [MyBatisSqlTextFormatter.format]（动态标签骨架逐字节保持），缩进基线取语句体
 *   首行原文缩进，整段替换语句体。
 *
 * 语义等价红线：只动空白/换行/缩进；安全闸门四元指纹兜底（[MyBatisSqlTextFormatter.safetyCheck]）；
 * 格式化前后文本一致时给「已是最简形态」轻提示（对齐 `notifyIfFormatUnchanged` 口径），不产生空写命令。
 *
 * ## ReformatCode 接管形态（第二笔，快捷键调研报告 20261229-1810 方案 A，主控拍板）
 *
 * 本类**无参构造**时是普通独立动作（plugin.xml 右键菜单注册用）；**带 [original] 构造**时是
 * `ReformatCode` 的委托型接管件（[AnActionWrapper]）——由 [ReformatCodeTakeover] 换入全局
 * `ReformatCode` 槽位：
 * - update：光标命中 SQL 区域 → 启用 + 文案换「格式化 SQL」；未命中 → `original.update(e)`
 *   （平台原判定原样跑，逐字节委托）；
 * - actionPerformed：命中 → 就地格式化写回；未命中 → `original.actionPerformed(e)`。
 * - `AnActionWrapper` 递归委托 `isDumbAware`（平台 ReformatCodeAction 自身 DumbAware）、
 *   `getActionUpdateThread`（原动作 BGT）、LightEdit 兼容性——判定线程/索引态语义与原动作一致
 *   （先例 `EditorCommentShortcuts.DashLineCommentAction`，243 真机验证）。
 * - 键位不写死：换入后平台回填 `ProxyShortcutSet("ReformatCode")` 按活动 keymap 惰性解析。
 *
 * update 判定 O(1)（PSI 结构上爬，无 resolve/无索引/无全文扫描），符合按键裁决点性能纪律
 * （报告 §7-1：>1s 触发 ActionUpdater WARN）。
 */
class FormatSourceSqlAction(original: AnAction? = null) : AnAction() {

    /** 接管形态的委托件（右键菜单独立形态为 null；[ReformatCodeTakeover] 换回原动作时读取）。 */
    internal val reformatDelegate: AnAction? = original

    init {
        // 接管形态：换入的是同一 action id，菜单/工具栏文案与图标沿用原动作模板，表现层不得退化
        if (original != null) templatePresentation.copyFrom(original.templatePresentation)
    }

    // 仅做 PSI 结构读取（无 resolve / 无索引），按 BGT 惯例（对齐 ConvertToSqlAction；
    // 与平台 ReformatCodeAction 的 BGT 一致）
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val target = targetOf(e)
        if (target != null) {
            e.presentation.isEnabledAndVisible = true
            e.presentation.text = MpSqlVisualizerBundle.message("action.cn.song.mybatisplus.visualizer.FormatSourceSql.text")
            e.presentation.description = MpSqlVisualizerBundle.message("action.cn.song.mybatisplus.visualizer.FormatSourceSql.description")
            return
        }
        // 未命中 SQL 区域：接管形态逐字节委托平台原动作；独立形态（右键菜单）隐藏
        val delegate = reformatDelegate
        if (delegate != null) {
            delegate.update(e)
        } else {
            e.presentation.isEnabledAndVisible = false
        }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        when (val target = targetOf(e)) {
            is Target.Annotation -> formatAnnotation(project, target.annotation)
            is Target.XmlStatement -> formatXmlStatement(project, target.tag)
            null -> reformatDelegate?.actionPerformed(e)
        }
    }

    // ------------------------------------------------------------------
    // 光标目标判定（update / actionPerformed 共用）
    // ------------------------------------------------------------------

    private sealed interface Target {
        data class Annotation(val annotation: PsiAnnotation) : Target
        data class XmlStatement(val tag: XmlTag) : Target
    }

    /**
     * 光标处目标：文件 + 光标处 PSI 元素 → 注解 / XML 语句 tag。
     *
     * **元素按 EDITOR 的 caret offset 取**（[elementAt]）——不能只读
     * `CommonDataKeys.PSI_ELEMENT`：右键菜单与 ReformatCode（快捷键 / Find Action）两条链路的
     * data context 都不提供该键，动作会永远置灰（243 真机实测：右键菜单里条目不可选、
     * Ctrl+Alt+L 一路委托给原生 Reformat）。
     */
    private fun targetOf(e: AnActionEvent): Target? {
        val file = fileOf(e) ?: return null
        val element = elementAt(e, file) ?: return null
        if (file is XmlFile) {
            // 光标可能落在**动态子标签内**（`<if>`/`<foreach>`/`<where>`…，真机常态）——
            // 一路向上爬到最近的语句 tag；爬到 `<mapper>` 仍不命中则判无目标
            var tag = PsiTreeUtil.getParentOfType(element, XmlTag::class.java, false) ?: return null
            while (!isFormatableXmlStatement(tag)) {
                tag = tag.parentTag ?: return null
            }
            return Target.XmlStatement(tag)
        }
        if (file is PsiJavaFile) {
            val annotation = PsiTreeUtil.getParentOfType(element, PsiAnnotation::class.java, false) ?: return null
            if (!AnnotationSqlPreviewService.isSqlAnnotation(annotation)) return null
            if (shortNameOf(annotation) in AnnotationSqlPreviewService.PROVIDER_ANNOTATIONS) {
                return null // Provider：SQL 由 Java 生成，无源码文本可写回
            }
            if (!allValueLiterals(annotation)) return null // 含运行时拼接：不重排
            return Target.Annotation(annotation)
        }
        return null
    }

    /** 当前文件：`PSI_FILE` 优先，缺失时从编辑器 document 反查（BGT 安全，只读 PSI）。 */
    private fun fileOf(e: AnActionEvent): PsiFile? {
        e.getData(CommonDataKeys.PSI_FILE)?.let { return it }
        val project = e.project ?: return null
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return null
        return com.intellij.psi.PsiDocumentManager.getInstance(project).getPsiFile(editor.document)
    }

    /**
     * 光标处 PSI 元素：**编辑器 caret offset** 优先（`file.findElementAt`），
     * 无编辑器（如项目视图右键）时回落 `CommonDataKeys.PSI_ELEMENT`。
     */
    private fun elementAt(e: AnActionEvent, file: PsiFile): PsiElement? {
        val editor = e.getData(CommonDataKeys.EDITOR)
        if (editor != null) {
            val offset = editor.caretModel.offset
            if (offset >= 0) file.findElementAt(offset)?.let { return it }
        }
        return e.getData(CommonDataKeys.PSI_ELEMENT)
    }

    /** XML 可格式化语句：mapper 直属语句标签 + `<sql>` 片段（截图 2 形态）。 */
    internal fun isFormatableXmlStatement(tag: XmlTag): Boolean {
        if (tag.name !in FORMATABLE_XML_TAGS) return false
        val parent = tag.parentTag ?: return false
        return parent.name == "mapper"
    }

    /**
     * value 元素是否全部为字符串字面量形态：单值 / 数组（`@Select({"a", "b"})`）/ `+` 串接
     * （`@Select("a " + "b")`，截图 1 的主形态）。只做 PSI 结构判定，**零常量求值**（update 路径轻量）；
     * 字面量内的 `\n` 转义由写回时的求值路径处理。
     */
    private fun allValueLiterals(annotation: PsiAnnotation): Boolean {
        val value = annotation.findAttributeValue(null) ?: return false
        return literalGroups(value) != null
    }

    /**
     * 把注解 value 拆成「字面量段组」：外层＝数组元素（MyBatis 以空格连接），内层＝`+` 串接的操作数
     * （MyBatis 直接拼接）。任一处出现非字符串字面量（变量/三元/静态引用/方法调用）→ 返回 null：
     * 运行时拼接的段无法静态重排（与预览链 `complete=false` 降级语义一致，不猜）。
     */
    private fun literalGroups(value: PsiAnnotationMemberValue): List<List<PsiLiteralExpression>>? {
        if (value is PsiArrayInitializerMemberValue) {
            val groups = value.initializers.map { literalGroup(it) ?: return null }
            return groups.ifEmpty { null }
        }
        return literalGroup(value)?.let { listOf(it) }
    }

    /** 单个 value 元素的字面量段（`+` 串接递归展开）；含非字面量操作数 → null。 */
    private fun literalGroup(value: PsiAnnotationMemberValue): List<PsiLiteralExpression>? {
        if (value is PsiLiteralExpression) return if (value.value is String) listOf(value) else null
        if (value is PsiPolyadicExpression) {
            if (value.operationTokenType != JavaTokenType.PLUS) return null
            val out = mutableListOf<PsiLiteralExpression>()
            for (operand in value.operands) {
                out += literalGroup(operand) ?: return null
            }
            return out.ifEmpty { null }
        }
        return null
    }

    // ------------------------------------------------------------------
    // 注解：段偏移替换
    // ------------------------------------------------------------------

    private fun formatAnnotation(project: Project, annotation: PsiAnnotation) {
        val value = annotation.findAttributeValue(null) ?: return
        val groups = literalGroups(value) ?: return
        val segments = groups.flatten()
        if (segments.isEmpty()) return

        // 段文本：字面量求值（`\n`/文本块/unicode 转义由 PSI 完成）；数组元素之间按 MyBatis 规则
        // 以空格连接、`+` 串接按原样拼接——与预览链 constantExpression 的折叠语义一致
        val elementTexts = groups.map { group -> group.joinToString("") { (it.value as? String).orEmpty() } }
        val joined = elementTexts.joinToString(" ").trim()
        if (joined.isEmpty()) return
        // R4/L-6：`<script>` 外壳不规范（`<script >` / `</script>` 后有内容）→ 不写回
        //（外壳本身是 SQL 是否进 MyBatis 脚本分支的前提，插件不得替用户改，只提示）
        val shellIssue = MyBatisSqlTextFormatter.scriptShellIssue(joined)
        if (shellIssue != null) {
            notifyShellIssue(project, shellIssue)
            return
        }
        val formatted = MyBatisSqlTextFormatter.format(joined)
        if (formatted == joined) {
            // 文本已是最简，但可能残留空串段（旧版写回留下的 `+ ""`）——清掉再收工，否则残留永久化
            if (!cleanEmptyTailSegments(project, annotation, segments)) notifyUnchanged(project)
            return
        }

        // 段偏移替换：首段承载格式化全文，**其余段连同连接符一并删除**（FR-0068 缺陷修复 2026-12-30：
        // 旧版把其余段置空串，产物尾部留下 `+ "" + "" + ""`；删掉后注解更短且取值不变）。
        // 编辑按 offset **降序**应用——先改前面的段会让后面段的偏移失效（PSI 未提交前
        // textRange 仍是旧坐标，而 document 偏移已经变了）
        val document = PsiDocumentManager.getInstance(project).getDocument(annotation.containingFile) ?: return
        val indent = lineIndentAt(document, annotation.textOffset)
        val first = segments.first()
        val edits = buildList {
            add(first.textRange to quote(formatted, indent, first.isTextBlock()))
            dropRangeAfterFirst(segments)?.let { add(it to "") }
        }.sortedByDescending { it.first.startOffset }
        applyEdits(project, document, edits)
    }

    /**
     * 清掉「首段之后全是空串」的残留段（旧版写回产物 `"…" + "" + ""`）。
     *
     * 只在**首段之外所有段取值都为空**时才动手——此时删掉它们取值逐字节不变；一旦有非空段，
     * 删段会吃掉 SQL 内容（首段此时并未承载全文），故一律不动、交 [notifyUnchanged] 收口。
     * 返回是否真的写了回（写了就不再提示「已是最简形态」——那会与已改的文档自相矛盾）。
     */
    private fun cleanEmptyTailSegments(
        project: Project,
        annotation: PsiAnnotation,
        segments: List<PsiLiteralExpression>,
    ): Boolean {
        if (segments.size <= 1) return false
        if (segments.drop(1).any { (it.value as? String).orEmpty().isNotEmpty() }) return false
        val document = PsiDocumentManager.getInstance(project).getDocument(annotation.containingFile) ?: return false
        val range = dropRangeAfterFirst(segments) ?: return false
        applyEdits(project, document, listOf(range to ""))
        return true
    }

    /**
     * 删除范围：**首段末尾 → 末段末尾**。这一段恰好是连接符与后续段（` + "b" + "c"` / `, "b", "c"`），
     * 删掉后只剩首段，取值不变（`"a" + "b"` ≡ `"a"`，前提是首段已被写入全文）。
     */
    private fun dropRangeAfterFirst(segments: List<PsiLiteralExpression>): TextRange? {
        if (segments.size <= 1) return null
        val start = segments.first().textRange.endOffset
        val end = segments.last().textRange.endOffset
        return if (end > start) TextRange(start, end) else null
    }

    private fun applyEdits(
        project: Project,
        document: com.intellij.openapi.editor.Document,
        edits: List<Pair<TextRange, String>>,
    ) {
        val commandName = MpSqlVisualizerBundle.message("format.source.commandName")
        WriteCommandAction.runWriteCommandAction(project, commandName, null, Runnable {
            for ((range, text) in edits) document.replaceString(range.startOffset, range.endOffset, text)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        })
    }

    /**
     * 写回字面量：**形态跟随原首段字面量**（FR-0068 缺陷修复，2026-12-30 用户报障）。
     *
     * 红线：写回不得改变「用户项目语言级别能不能编译」的字面量形态。
     * - 原首段是 text block（`"""…"""`，JDK 15+）→ 维持既有 text block 输出（含三条取值保真口径）；
     * - 原首段是普通字符串字面量（JDK 8 可编译）→ **只输出普通字符串形态**，绝不产出 `"""`：
     *   含换行时写成「每行一个 `"…\n"` 再 `+` 串接」（JDK 8 合法、行可读，优于单行 `\n` 转义），
     *   取值与 [text] 逐字节一致。
     * - 原 text block 但产物单行 → 回落普通单行串（[textBlock] 分支的既有行为，JDK 15+ 同样合法）。
     *
     * text block 路径的三条取值保真口径（平台面测试 `自证_quote文本块_…` +
     * `test注解串接写回_取值与内核产物逐字节一致` 锁定）：
     * ① 反斜杠一律转义——text block 同样处理转义序列，`\_` 之类会直接编译失败；
     * ② 每行与闭合定界符都加同一 [baseIndent]（incidental indentation 剥掉后取值与 [text] 一致，
     *    闭合定界符的缩进参与最小缩进计算）；
     * ③ 末行用 `\` 续行符收尾——否则闭合定界符前的换行会**变成 SQL 尾部多出来的 `\n`**
     *    （text block 的内容含最后一个换行）；[text] 本身以换行结尾时按原样保留。
     * 注：text block 会剥掉行尾空白（Java 语义），格式化产物行尾无空白，不受影响。
     */
    private fun quote(text: String, baseIndent: String = "", textBlock: Boolean = false): String {
        if (!textBlock || '\n' !in text) return quotePlain(text, baseIndent)
        val escaped = text.replace("\\", "\\\\").replace("\"\"\"", "\\\"\\\"\\\"")
        val endsWithNewline = escaped.endsWith("\n")
        val parts = escaped.split("\n").let { if (endsWithNewline) it.dropLast(1) else it }
        val body = parts.mapIndexed { index, line ->
            when {
                line.isEmpty() -> ""
                index == parts.lastIndex && !endsWithNewline -> baseIndent + line + "\\"
                else -> baseIndent + line
            }
        }.joinToString("\n")
        return "\"\"\"\n$body\n$baseIndent\"\"\""
    }

    /**
     * 普通字符串形态（JDK 8 可编译）：单行用 `"…"`；含换行时每行一个 `"…\n"` 再 `+` 串接。
     *
     * 取值保真：反斜杠与双引号一律转义（与单行口径同形），换行由行尾 `\n` 转义承载——
     * 首行不加 [baseIndent]（它落在原首段的偏移处），后续行加 [baseIndent] + [CONTINUATION_INDENT]
     * （IntelliJ Java 默认续行缩进 8 空格，纯排版、不进取值）。
     * 末行按 [text] 是否以换行结尾决定带不带 `\n`（`"a\n"` ≡ 行尾有换行，不丢也不多）。
     */
    private fun quotePlain(text: String, baseIndent: String): String {
        if ('\n' !in text) return "\"" + escapePlain(text) + "\""
        val endsWithNewline = text.endsWith("\n")
        val parts = text.split("\n").let { if (endsWithNewline) it.dropLast(1) else it }
        val continuation = baseIndent + CONTINUATION_INDENT
        return parts.mapIndexed { index, line ->
            val isLast = index == parts.lastIndex
            val terminator = if (isLast && !endsWithNewline) "" else "\\n"
            "\"" + escapePlain(line) + terminator + "\""
        }.joinToString(" +\n$continuation")
    }

    /** 普通字符串字面量内的转义：反斜杠先转（否则会把后加的转义符再转一次），再转双引号。 */
    private fun escapePlain(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")

    /** 行首缩进（[offset] 所在行的前导空白）。 */
    private fun lineIndentAt(document: com.intellij.openapi.editor.Document, offset: Int): String {
        val lineStart = document.getLineStartOffset(document.getLineNumber(offset))
        return document.immutableCharSequence.subSequence(lineStart, offset)
            .takeWhile { it == ' ' || it == '\t' }
            .toString()
    }

    // ------------------------------------------------------------------
    // XML：语句体替换
    // ------------------------------------------------------------------

    private fun formatXmlStatement(project: Project, tag: XmlTag) {
        // 语句体 = 混合内容（文本 + 动态子标签）整体文本；骨架保持由内核负责
        val body = tag.value.text
        if (body.isBlank()) return
        // 比较基线：内核吃进去前会剥掉公共缩进（dedent），所以「已是最简」判定也按剥完的形态比
        val baseline = MyBatisSqlTextFormatter.dedent(body).trim()
        val formatted = MyBatisSqlTextFormatter.format(body)
        if (formatted == baseline) {
            notifyUnchanged(project)
            return
        }
        // 缩进基线：语句体首行原文缩进（对齐 XML 惯例——语句体整体内移一层）
        val indent = body.lineSequence().firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' } ?: ""
        val indented = formatted.lineSequence().joinToString("\n") { line ->
            if (line.isEmpty()) line else indent + line
        }
        replaceTagBody(project, tag, indented)
    }

    /**
     * 语句体替换：只替换**语句体范围**（起始标签的 `>` 之后 → 结束标签的 `</` 之前）。
     *
     * 不能按 `tag.children` 取范围——`XmlTag` 的 children 含起始标签 token 与 XmlAttribute，
     * 按首尾 child 取会把 `<select id="…">` 与 `</select>` 一并替换掉（整条语句 tag 被抹掉、
     * 文件变成非法 XML；平台面测试 `testXML语句体_只重排语句体_起止标签与属性逐字节不动` 锁定）。
     */
    private fun replaceTagBody(project: Project, tag: XmlTag, newBody: String) {
        val document = PsiDocumentManager.getInstance(project).getDocument(tag.containingFile) ?: return
        val chars = document.immutableCharSequence
        val tagStart = tag.textRange.startOffset
        val tagEnd = tag.textRange.endOffset
        val startTagEnd = startTagEndOffset(chars, tagStart, tagEnd) ?: return
        val endTagStart = chars.lastIndexOf("</", tagEnd - 1)
        if (endTagStart < startTagEnd) return // 自闭合 / 无结束标签：没有可替换的语句体
        val replacement = "\n" + newBody + "\n" + lineIndentAt(document, tagStart)
        val commandName = MpSqlVisualizerBundle.message("format.source.commandName")
        WriteCommandAction.runWriteCommandAction(project, commandName, null, Runnable {
            document.replaceString(startTagEnd, endTagStart, replacement)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        })
    }

    /**
     * 起始标签闭合 `>` 之后的位置（引号域内的 `>` 不算——`test="a > b"` 合法且常见）。
     * 只在 [from]..[limit]（语句 tag 自身范围）内扫描。
     */
    private fun startTagEndOffset(chars: CharSequence, from: Int, limit: Int): Int? {
        var i = from
        var quote: Char? = null
        while (i < limit) {
            val c = chars[i]
            val q = quote
            when {
                q != null -> if (c == q) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '>' -> return i + 1
            }
            i++
        }
        return null
    }

    // ------------------------------------------------------------------
    // 轻提示
    // ------------------------------------------------------------------

    private fun notifyUnchanged(project: Project) {
        notify(project, MpSqlVisualizerBundle.message("format.source.alreadyFormatted"),
            com.intellij.notification.NotificationType.INFORMATION)
    }

    /** R4 外壳不规范：不写回，给可见提示（`<script >` 会整段漏进 SQL、`</script>` 后有内容会解析炸）。 */
    private fun notifyShellIssue(project: Project, issue: String) {
        notify(project, MpSqlVisualizerBundle.message("format.source.scriptShellIssue", issue),
            com.intellij.notification.NotificationType.WARNING)
    }

    private fun notify(project: Project, content: String, type: com.intellij.notification.NotificationType) {
        if (com.intellij.openapi.application.ApplicationManager.getApplication().isUnitTestMode) return
        runCatching {
            com.intellij.notification.Notification(
                NOTIFICATION_GROUP_ID,
                MpSqlVisualizerBundle.message("format.source.title"),
                content,
                type,
            ).notify(project)
        }
    }

    companion object {
        /** 插件动作 ID（plugin.xml 中注册）。 */
        const val ACTION_ID = "cn.song.mybatisplus.visualizer.FormatSourceSql"

        private const val NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview"

        /** 普通字符串形态多行写回的续行缩进（IntelliJ Java 默认续行缩进 8 空格；纯排版不进取值）。 */
        private const val CONTINUATION_INDENT = "        "

        /** 可格式化 XML 标签：mapper 语句 + `<sql>` 片段。 */
        val FORMATABLE_XML_TAGS = setOf("select", "insert", "update", "delete", "sql")

        /** 注解 SQL 短名（qualifiedName 末段；无法解析时回落空串）。 */
        internal fun shortNameOf(annotation: PsiAnnotation): String =
            annotation.qualifiedName?.substringAfterLast('.').orEmpty()
    }
}
