package cn.song.mybatisplus.visualizer.ui.format

import cn.song.mybatisplus.visualizer.ui.AnnotationSqlPreviewService
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiAnnotationMemberValue
import com.intellij.psi.PsiArrayInitializerMemberValue
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiWhiteSpace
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
 *   **第一个字面量段**、其余段置空串（保持注解语法合法、跨段重排边界不猜）；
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
        val file = e.getData(CommonDataKeys.PSI_FILE)
        val element = e.getData(CommonDataKeys.PSI_ELEMENT)
        val target = targetOf(file, element)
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
        val file = e.getData(CommonDataKeys.PSI_FILE) ?: return
        val element = e.getData(CommonDataKeys.PSI_ELEMENT) ?: return
        when (val target = targetOf(file, element)) {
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

    private fun targetOf(file: PsiElement?, element: PsiElement?): Target? {
        if (file is XmlFile) {
            val tag = PsiTreeUtil.getParentOfType(element, XmlTag::class.java, false) ?: return null
            if (isFormatableXmlStatement(tag)) return Target.XmlStatement(tag)
            return null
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

    /** XML 可格式化语句：mapper 直属语句标签 + `<sql>` 片段（截图 2 形态）。 */
    internal fun isFormatableXmlStatement(tag: XmlTag): Boolean {
        if (tag.name !in FORMATABLE_XML_TAGS) return false
        val parent = tag.parentTag ?: return false
        return parent.name == "mapper"
    }

    /**
     * value 元素是否全部为字符串字面量形态（单值或数组）：
     * 只做 PSI 结构判定（literal/text block 的 PSI 类），**零常量求值**（update 路径轻量）；
     * 字面量内的 `\n` 转义由写回时的常量求值路径处理。
     */
    private fun allValueLiterals(annotation: PsiAnnotation): Boolean {
        val value = annotation.findAttributeValue(null) ?: return false
        val initializers = (value as? PsiArrayInitializerMemberValue)?.initializers
            ?: arrayOf(value)
        if (initializers.isEmpty()) return false
        return initializers.all { it is PsiLiteralExpression }
    }

    // ------------------------------------------------------------------
    // 注解：段偏移替换
    // ------------------------------------------------------------------

    private fun formatAnnotation(project: Project, annotation: PsiAnnotation) {
        val value = annotation.findAttributeValue(null) ?: return
        val initializers = (value as? PsiArrayInitializerMemberValue)?.initializers ?: arrayOf(value)
        val segments = initializers.filterIsInstance<PsiLiteralExpression>()
        if (segments.isEmpty()) return

        // 段文本：取字面量求值后的内容（与预览链 previewLiteral 同源——computeConstantExpression
        // 处理 `\n`/文本块/unicode 转义），join 后交给格式化内核
        val evaluated = segments.map { constantStringOf(it) }
        if (evaluated.any { it == null }) return
        val joined = evaluated.filterNotNull().joinToString(" ").trim()
        if (joined.isEmpty()) return
        val formatted = MyBatisSqlTextFormatter.format(joined)
        if (formatted == joined) {
            notifyUnchanged(project)
            return
        }

        // 段偏移替换：第一段替换为格式化全文，其余段置空串（保持 `"" + "…"` 语法合法）
        val document = PsiDocumentManager.getInstance(project).getDocument(annotation.containingFile) ?: return
        val commandName = MpSqlVisualizerBundle.message("format.source.commandName")
        WriteCommandAction.runWriteCommandAction(project, commandName, null, Runnable {
            document.replaceString(segments.first().textRange.startOffset, segments.first().textRange.endOffset, quote(formatted))
            for (rest in segments.drop(1)) {
                document.replaceString(rest.textRange.startOffset, rest.textRange.endOffset, "\"\"")
            }
            PsiDocumentManager.getInstance(project).commitDocument(document)
        })
    }

    /** 字面量求值（与 AnnotationSqlPreviewService.constantExpression 同源，简化为字面量形态）。 */
    private fun constantStringOf(literal: PsiLiteralExpression): String? =
        (literal.value as? String)?.trim()

    /** 写回字面量：单行文本用普通双引号串；含换行走 text block（保留 JDK 形态，Mapper 常见 11+）。 */
    private fun quote(text: String): String =
        if ('\n' in text || '"' in text && text.contains('\n')) {
            "\"\"\"\n${text}\n\"\"\""
        } else {
            "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }

    // ------------------------------------------------------------------
    // XML：语句体替换
    // ------------------------------------------------------------------

    private fun formatXmlStatement(project: Project, tag: XmlTag) {
        // 语句体 = 混合内容（文本 + 动态子标签）整体文本；骨架保持由内核负责
        val body = tag.value.text
        if (body.isBlank()) return
        val formatted = MyBatisSqlTextFormatter.format(body)
        if (formatted == body.trim()) {
            notifyUnchanged(project)
            return
        }
        // 缩进基线：语句体首行原文缩进（对齐 XML 惯例——语句体整体内移一层）
        val indent = body.lineSequence().firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' } ?: ""
        val indented = formatted.lineSequence().joinToString("\n") { line ->
            if (line.isEmpty()) line else indent + line
        }
        replaceTagBody(project, tag, body, indented)
    }

    /** 语句体替换：定位首个文本/CDATA 子节点的原文范围，整段替换（骨架子标签在替换文本内已带原文）。 */
    private fun replaceTagBody(project: Project, tag: XmlTag, originalBody: String, newBody: String) {
        val document = PsiDocumentManager.getInstance(project).getDocument(tag.containingFile) ?: return
        // tag.value.text 是解码后文本；原文范围取「首子节点起 → 末子节点止」（含子标签与文本）
        val children = tag.children
        var start = -1
        var end = -1
        for (child in children) {
            if (child is PsiWhiteSpace) continue
            if (child.textRange.startOffset < tag.textRange.startOffset) continue
            if (child.textRange.endOffset > tag.textRange.endOffset) continue
            if (start < 0) start = child.textRange.startOffset
            end = child.textRange.endOffset
        }
        if (start < 0 || end <= start) return
        val commandName = MpSqlVisualizerBundle.message("format.source.commandName")
        WriteCommandAction.runWriteCommandAction(project, commandName, null, Runnable {
            document.replaceString(start, end, "\n" + newBody + "\n" + indentOf(tag, document))
            PsiDocumentManager.getInstance(project).commitDocument(document)
        })
    }

    private fun indentOf(tag: XmlTag, document: com.intellij.openapi.editor.Document): String {
        val line = document.getLineNumber(tag.textOffset)
        val lineStart = document.getLineStartOffset(line)
        val prefix = document.text.substring(lineStart, tag.textOffset)
        return prefix.takeWhile { it == ' ' || it == '\t' }
    }

    // ------------------------------------------------------------------
    // 轻提示
    // ------------------------------------------------------------------

    private fun notifyUnchanged(project: Project) {
        if (com.intellij.openapi.application.ApplicationManager.getApplication().isUnitTestMode) return
        runCatching {
            com.intellij.notification.Notification(
                NOTIFICATION_GROUP_ID,
                MpSqlVisualizerBundle.message("format.source.title"),
                MpSqlVisualizerBundle.message("format.source.alreadyFormatted"),
                com.intellij.notification.NotificationType.INFORMATION,
            ).notify(project)
        }
    }

    companion object {
        /** 插件动作 ID（plugin.xml 中注册）。 */
        const val ACTION_ID = "cn.song.mybatisplus.visualizer.FormatSourceSql"

        private const val NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview"

        /** 可格式化 XML 标签：mapper 语句 + `<sql>` 片段。 */
        val FORMATABLE_XML_TAGS = setOf("select", "insert", "update", "delete", "sql")

        /** 注解 SQL 短名（qualifiedName 末段；无法解析时回落空串）。 */
        internal fun shortNameOf(annotation: PsiAnnotation): String =
            annotation.qualifiedName?.substringAfterLast('.').orEmpty()
    }
}
