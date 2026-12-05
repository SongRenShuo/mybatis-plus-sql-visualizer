package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtStringTemplateExpression

/**
 * T-EntityNameAmbiguityQuickFix P2：**歧义通知的「改用完整类名」改写器**。
 *
 * 歧义（同名实体多个候选）在插件里是**终态**：不猜胜者、SQL 降级为 `unknown_table`。确定性的解只有
 * 一个——让用户把 HQL 里的短名改成完整类名（FQN）。FQN 写法在当前解析链下可唯一命中（W3 拓宽对
 * qualified 名同样生效），转换器替换实体名的正则也按整串转义并带 `(?<![\w.$])` 前视，`FROM a.b.C w`
 * 能正确渲染成表名。
 *
 * 本文件的两层：
 *  1. **纯逻辑**（[quoteWidth] / [rewrittenText]）：只吃字符串，不碰 PSI，可脱离平台断言；
 *  2. **定位 + 落盘**（[locateTarget] / [apply]）：把纯逻辑接到真实字面量上，写文档走
 *     [WriteCommandAction]，只在**目标字面量的内容区**里做替换。
 *
 * 有意保留的保守边界（宁可少挂动作，也不猜着改文件）：
 *  - 定位不到唯一字面量（来源不是 DAO HQL 预览、字面量由拼接/插值拼成、同一方法里多段都像目标）⇒
 *    返回 null，调用方**不挂动作**，保持既有歧义文案；
 *  - 字面量内容在用户点击时已变化（文件被编辑过）⇒ 放弃改写并提示，不按旧偏移硬改。
 */
object HqlEntityNameRewrite {

    private val LOG = Logger.getInstance(HqlEntityNameRewrite::class.java)

    /**
     * 改写目标：**引号之间**的内容区（文件绝对偏移，左闭右开）+ 该区的原始源码文本。
     *
     * 用内容区而非整个字面量，是为了替换时绝不碰引号本身（Java/Kotlin 的字符串定界符与转义保持原样）。
     */
    data class LiteralTarget(val file: PsiFile, val contentStart: Int, val contentEnd: Int, val rawText: String)

    /**
     * 字面量源码文本的内容区引号宽度：`"""…"""` = 3，`"…"` = 1，其它（字符/数字字面量等）＝null。
     *
     * Java 文本块与 Kotlin 原始字符串都用三引号，两者按同一口径处理。
     */
    internal fun quoteWidth(literalText: String): Int? = when {
        literalText.length >= 6 && literalText.startsWith("\"\"\"") && literalText.endsWith("\"\"\"") -> 3
        literalText.length >= 2 && literalText.startsWith("\"") && literalText.endsWith("\"") -> 1
        else -> null
    }

    /**
     * 把字面量内容区里的实体名**全部**替换为 [newFqn]；没有命中返回 null（调用方据此不改文件）。
     *
     * 匹配口径与转换器替换实体名同源：整串转义 + `(?<![\w.$])` 前视 + `(?![\w$])` 后视，保证
     *  - `Inventory` 不会命中 `WmsInventory` 的尾部，也不会命中已经限定过的 `a.b.Inventory`；
     *  - 同一字面量里出现多次（如子查询 `from Inventory i where i.id in (select ...) from Inventory`）
     *    全部替换（`Regex.replace` 隐式为全局替换）。
     */
    internal fun rewrittenText(rawText: String, oldName: String, newFqn: String): String? {
        if (oldName.isBlank() || oldName == newFqn) return null
        val pattern = Regex("(?<![\\w.$])" + Regex.escape(oldName) + "(?![\\w$])")
        if (!pattern.containsMatchIn(rawText)) return null
        return pattern.replace(rawText, Regex.escapeReplacement(newFqn))
    }

    /**
     * 从宿主上下文（DAO 方法 / 调用锚点）定位**唯一**目标字面量。
     *
     * 判定标准是「这个字面量的 HQL 根实体就是 [entityName]」——即调用方拿到的歧义实体名本身来自这条
     * HQL 的根实体提取，故只有承载它的字面量才算目标。找不到或多于一个匹配都返回 null（不挂动作）。
     */
    fun locateTarget(context: PsiElement?, entityName: String): LiteralTarget? {
        if (entityName.isBlank()) return null
        val scope = enclosingScope(context ?: return null) ?: return null
        return PsiTreeUtil.collectElements(scope) { isStaticStringLiteral(it) }
            .mapNotNull { targetOf(it) }
            .filter { HqlEntityNameExtractor.extract(it.rawText) == entityName }
            .singleOrNull()
    }

    /**
     * 执行改写：把 [target] 内容区里的 [oldName] 换成 [newFqn]。
     *
     * @return true＝文档已被改写；false＝无需改写 / 文件或内容已失效（调用方据此给用户提示）
     */
    fun apply(project: Project, target: LiteralTarget, oldName: String, newFqn: String): Boolean {
        val newText = rewrittenText(target.rawText, oldName, newFqn) ?: return false
        val file = target.file
        if (!file.isValid) return false
        val documentManager = PsiDocumentManager.getInstance(project)
        val document = documentManager.getDocument(file) ?: return false
        // 定位（PSI）之后文档可能已有未提交改动：先同步，否则按旧偏移改会破坏相邻内容。
        documentManager.commitDocument(document)
        val range = TextRange(target.contentStart, target.contentEnd)
        if (range.endOffset > document.textLength || document.getText(range) != target.rawText) {
            LOG.info("entity-name-rewrite: literal no longer matches target (${file.name}); skipped")
            return false
        }
        val applied = WriteCommandAction.writeCommandAction(project, file)
            .compute<Boolean, RuntimeException> {
                document.replaceString(range.startOffset, range.endOffset, newText)
                true
            }
        if (applied) {
            // 提交在写命令之外（平台惯例）：写命令只负责改文档，PSI 重解析由平台在提交时完成。
            documentManager.commitDocument(document)
            LOG.info("entity-name-rewrite: ${file.name} $oldName → $newFqn")
        }
        return applied
    }

    /** 改写失败的可见反馈（成功则无需多言：编辑器里当场可见，通知按平台习惯自动消失）。 */
    fun notifyRewriteFailed(project: Project, entityName: String, fqn: String) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(PREVIEW_NOTIFICATION_GROUP)
            .createNotification(
                MpSqlVisualizerBundle.message("preview.entityNameAmbiguity.rewriteFailed.title"),
                MpSqlVisualizerBundle.message("preview.entityNameAmbiguity.rewriteFailed.content", entityName, fqn),
                NotificationType.WARNING,
            ).notify(project)
    }

    /** 承载字面量的最近一层「方法 / 文件」——只在这层里找，避免把同文件别的 DAO 方法的 HQL 当成目标。 */
    private fun enclosingScope(context: PsiElement): PsiElement? {
        var element: PsiElement? = context
        while (element != null) {
            if (element is PsiMethod || element is KtNamedFunction || element is PsiFile) return element
            element = element.parent
        }
        return context.containingFile
    }

    /**
     * 静态可求值的字符串字面量：Java/Kotlin 双载体。
     *
     * Kotlin 侧要求**每个条目都是字面量条目**（与 [CustomDaoHqlKotlinLocator] 的 `literalText` 同口径）：
     * 含插值（`"FROM $t w"`）的模板运行期取值不可知；含转义（`\"`）时源码文本与运行值不等价。两种情形
     * 都放弃——按源码文本改写会改到错的位置，宁可不给按钮。
     */
    private fun isStaticStringLiteral(element: PsiElement): Boolean = when (element) {
        is PsiLiteralExpression -> element.value is String
        is KtStringTemplateExpression -> element.entries.isNotEmpty() &&
            element.entries.all { it is KtLiteralStringTemplateEntry }
        else -> false
    }

    /** 字面量 → 内容区目标；引号宽度不可判定（非常量字符串字面量）时返回 null。 */
    private fun targetOf(literal: PsiElement): LiteralTarget? {
        val text = literal.text
        val width = quoteWidth(text) ?: return null
        val file = literal.containingFile ?: return null
        val start = literal.textRange.startOffset + width
        val end = literal.textRange.endOffset - width
        if (end < start) return null
        return LiteralTarget(file, start, end, text.substring(width, text.length - width))
    }

    private const val PREVIEW_NOTIFICATION_GROUP = "cn.song.mybatisplus.visualizer.preview"
}
