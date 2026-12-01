package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.search.GlobalSearchScope
import org.jetbrains.kotlin.psi.KtFile

/**
 * T-StackFrameJumpAnchor S1：调用栈弹层逐帧跳转的**落点决策**（纯函数）与 PSI 侧解析/执行。
 *
 * 旧实现（`StackFrameHover.navigateTo`）只看「类名 + 行号」，三种错位都出自这一处：
 * - **库类帧喂行号**：jar 内 `.class` 只有反编译文本，`OpenFileDescriptor(line)` 与字节码
 *   `LineNumberTable` 没有映射关系 ⇒ 越界夹到末行、未越界落到无关代码（用户报障的
 *   `SqlSessionTemplate$SqlSessionInterceptor#invoke:425` / `SqlSessionTemplate#selectOne:160`）；
 * - **代理帧无行号**：JDK 代理 / CGLIB 增强帧行号恒为 -1，摘要里没有 `:行号` ⇒ 旧代码走
 *   `OpenFileDescriptor(proj, vf)`（offset 0）⇒ 落到**文件第一行**（`UserMapper#selectById`）；
 * - **行号零校验**：不查文件行数、不与方法体行区间交叉 ⇒ 陈旧字节码/越界行号静默错位。
 *
 * 本文件的判据是**方法优先于行号**：行号只在「解析到源码 + 落在该方法行区间内」时采用，
 * 否则一律落到方法声明（[PsiMethod.navigate]，对 jar 内 `.class` 同样有效——会在反编译视图
 * 里选中该方法，用户 2026-12-01 16:47 真机确认，见计划册 P-6）。
 *
 * 分工：[decideFrameAnchor] 是纯函数（无 PSI、无平台类，headless 可测）；
 * [resolveFrameTarget] 负责 PSI 解析（类 → 方法 → 行区间），[openFrameJump] 负责执行。
 */

/** 落点档位（debug 读数与弹层反馈共用；[UNRESOLVED] 是唯一「点不动」的档）。 */
internal enum class JumpReason { PRECISE, METHOD_START, CLASS_START, UNRESOLVED }

/** 落点：[AtLine] 按行、[AtMethod] 按方法声明、[AtClass] 按类声明、[Unresolved] 解析不到。 */
internal sealed class FrameAnchor {
    abstract val reason: JumpReason

    /** 精确行（`line0` 为 [OpenFileDescriptor] 口径的 0 基行号）。 */
    data class AtLine(val line0: Int, override val reason: JumpReason) : FrameAnchor()

    /** 方法声明处（列不要求）。 */
    data class AtMethod(override val reason: JumpReason) : FrameAnchor()

    /** 类声明处。 */
    data class AtClass(override val reason: JumpReason) : FrameAnchor()

    /** 类都解析不到——弹层保持不关 + 轻通知，不制造已跳转假象。 */
    data class Unresolved(override val reason: JumpReason) : FrameAnchor()
}

/**
 * 落点决策（纯函数，判据表自上而下命中即停）。
 *
 * | # | 输入 | 落点 |
 * |---|---|---|
 * | 1 | `classLine <= 0`（类解析不到） | [FrameAnchor.Unresolved] |
 * | 2 | 方法找到 且 `hasSource` 且 `line in 1..lineCount` 且 `line in methodRange` | [FrameAnchor.AtLine]`(line - 1)` |
 * | 3 | 方法找到但不满足 #2（库类 / 无行号 / 越界 / 落在方法外） | [FrameAnchor.AtMethod] |
 * | 4 | 方法没找到 | [FrameAnchor.AtClass] |
 *
 * @param hasSource 解析到的是**源码** PSI（[PsiJavaFile]/[KtFile] 且在本地文件系统）——库类
 *   `.class` 即便 `containingFile` 是 `PsiJavaFile` 也不满足（jar 不在本地文件系统，见 P-2）。
 * @param line 摘要里的行号（1 基）；`<= 0` 表示该帧没有行号段（代理帧常态）。
 * @param lineCount 目标文件总行数；拿不到文档（库类）时为 0 ⇒ #2 恒不命中。
 * @param methodRange 方法行区间（1 基，含两端）；**null 表示没找到该方法**；方法找到但取不到
 *   文档（库类 stub）时传 [UNKNOWN_METHOD_RANGE]（空区间，恒不命中）——两种「无区间」必须区分，
 *   否则库类帧会掉到 #4 落类声明。
 * @param classLine 类声明行（1 基）；**`<= 0` 是「类解析不到」的唯一入口**（纯函数不接收
 *   `PsiClass`，用该哨兵表达解析失败）；库类解析到但声明行不可知时传 [CLASS_LINE_RESOLVED]。
 */
internal fun decideFrameAnchor(
    hasSource: Boolean,
    line: Int,
    lineCount: Int,
    methodRange: IntRange?,
    classLine: Int,
): FrameAnchor {
    if (classLine <= 0) return FrameAnchor.Unresolved(JumpReason.UNRESOLVED)
    if (methodRange != null) {
        val precise = hasSource && line >= 1 && line <= lineCount && line in methodRange
        return if (precise) FrameAnchor.AtLine(line - 1, JumpReason.PRECISE)
        else FrameAnchor.AtMethod(JumpReason.METHOD_START)
    }
    return FrameAnchor.AtClass(JumpReason.CLASS_START)
}

/** 方法找到但取不到文档（库类 stub PSI）的行区间占位：空区间，恒不命中。 */
internal val UNKNOWN_METHOD_RANGE: IntRange = IntRange.EMPTY

/** 类解析到但声明行不可知（库类 stub PSI）的占位——只表达「已解析」，[FrameAnchor.AtClass] 不消费该值。 */
internal const val CLASS_LINE_RESOLVED: Int = 1

/** 类解析不到（[FrameAnchor.Unresolved] 的入口哨兵）。 */
internal const val CLASS_LINE_UNRESOLVED: Int = 0

/**
 * 一帧的解析产物：判据表要的标量 + 执行期要的导航元素。
 *
 * [psiClass] 为 null 即「类解析不到」；[psiMethod] 为 null 可能是「方法没找到」也可能是
 * 「找到但归一化后仍无匹配」，两者对判据表无差别（都落 #4）。
 */
internal class FrameJumpTarget(
    val psiClass: PsiClass?,
    val psiMethod: PsiMethod?,
    val virtualFile: VirtualFile?,
    val hasSource: Boolean,
    val lineCount: Int,
    val methodRange: IntRange?,
    val classLine: Int,
    /** debug 读数里的 `target=`：源文件路径优先，库类退全限定类名。 */
    val label: String,
)

/** 一帧的跳转计划（决策结果 + 解析产物），执行与读数都以它为准。 */
internal class FrameJumpPlan(
    val frame: StackFrameEntry,
    val anchor: FrameAnchor,
    val target: FrameJumpTarget,
) {
    /** [OpenFileDescriptor] 口径的 0 基行号；[NO_LINE] 表示该档不带行号。 */
    val line0: Int get() = (anchor as? FrameAnchor.AtLine)?.line0 ?: NO_LINE

    companion object {
        /** 「不带行号」哨兵：库类帧与无行号帧都不得产出带行号的跳转。 */
        const val NO_LINE: Int = -1
    }
}

/** 决策 + 组包（纯函数组合，便于单测逐档断言）。 */
internal fun buildFrameJumpPlan(frame: StackFrameEntry, target: FrameJumpTarget): FrameJumpPlan =
    FrameJumpPlan(
        frame = frame,
        anchor = decideFrameAnchor(
            hasSource = target.hasSource,
            line = frame.line,
            lineCount = target.lineCount,
            methodRange = target.methodRange,
            classLine = target.classLine,
        ),
        target = target,
    )

// ---------------------------------------------------------------------------
// PSI 侧解析（全部在读动作内完成；EDT 点击入口直接调用即可）
// ---------------------------------------------------------------------------

/**
 * 帧 → 解析产物。**永不返回 null**：类解析不到时返回 [CLASS_LINE_UNRESOLVED] 的占位产物，
 * 让「解析不到」也走同一条判据链（而不是在调用方写第二个静默分支）。
 *
 * 类解析口径（计划 §四 S1）：`projectScope`（源码）优先、`allScope` 兜底；命中多份时优先
 * 「`containingFile` 是源码文件且 `virtualFile.isInLocalFileSystem`」；`$` 形态查不到时做 `.`
 * 形态重试（`Foo$Bar` → `Foo.Bar`；lambda/匿名类回落靠方法名归一化，不靠类名）。
 */
internal fun resolveFrameTarget(project: Project, frame: StackFrameEntry): FrameJumpTarget =
    ReadAction.compute<FrameJumpTarget, RuntimeException> { resolveFrameTargetUnderRead(project, frame) }

private fun resolveFrameTargetUnderRead(project: Project, frame: StackFrameEntry): FrameJumpTarget {
    val psiClass = findPsiClass(project, frame.fqcn) ?: return unresolvedTarget(frame)
    val psiMethod = findPsiMethod(psiClass, frame.method)
    val file = psiClass.containingFile
    val document = file
        ?.takeIf { isSourcePsiFile(it) }
        ?.let { PsiDocumentManager.getInstance(project).getDocument(it) }
    return FrameJumpTarget(
        psiClass = psiClass,
        psiMethod = psiMethod,
        virtualFile = file?.virtualFile,
        hasSource = document != null,
        lineCount = document?.lineCount ?: 0,
        methodRange = when {
            psiMethod == null -> null
            document == null -> UNKNOWN_METHOD_RANGE
            else -> methodLineRange(document, psiMethod) ?: UNKNOWN_METHOD_RANGE
        },
        classLine = document?.let { it.getLineNumber(psiClass.textRange.startOffset) + 1 } ?: CLASS_LINE_RESOLVED,
        label = file?.virtualFile?.path ?: psiClass.qualifiedName ?: frame.fqcn,
    )
}

private fun unresolvedTarget(frame: StackFrameEntry): FrameJumpTarget = FrameJumpTarget(
    psiClass = null,
    psiMethod = null,
    virtualFile = null,
    hasSource = false,
    lineCount = 0,
    methodRange = null,
    classLine = CLASS_LINE_UNRESOLVED,
    label = frame.fqcn,
)

/** 源码 PSI 判定：类型 + 本地文件系统两条都要（jar 内 `.class` 的 `containingFile` 也是 `PsiJavaFile`）。 */
private fun isSourcePsiFile(file: PsiFile?): Boolean {
    if (file == null) return false
    if (file !is PsiJavaFile && file !is KtFile) return false
    return file.virtualFile?.isInLocalFileSystem == true
}

/** 类解析：源码域优先、全项目域兜底，多命中时优先源码 PSI。 */
private fun findPsiClass(project: Project, fqcn: String): PsiClass? {
    if (fqcn.isBlank()) return null
    val facade = JavaPsiFacade.getInstance(project)
    val candidates = LinkedHashSet<PsiClass>()
    for (scope in listOf(GlobalSearchScope.projectScope(project), GlobalSearchScope.allScope(project))) {
        facade.findClass(fqcn, scope)?.let { candidates.add(it) }
        // `$` 形态（内嵌类 / 生成类）查不到时按 `.` 形态重试一次
        if (candidates.isEmpty() && fqcn.contains('$')) {
            facade.findClass(fqcn.replace('$', '.'), scope)?.let { candidates.add(it) }
        }
    }
    return candidates.firstOrNull { isSourcePsiFile(it.containingFile) } ?: candidates.firstOrNull()
}

/**
 * 方法解析：`checkBases = true`——`UserMapper` 未声明 `selectById` 时必须能落到 `BaseMapper`
 * （MyBatis-Plus 常态，否则代理帧仍然无处可去）。
 */
private fun findPsiMethod(psiClass: PsiClass, rawMethodName: String): PsiMethod? {
    val name = rawMethodName.trim()
    if (name.isEmpty()) return null
    // `<init>`/`<clinit>` 不是普通方法名：构造器取首个（帧里没有签名，无法更精确）；静态初始化块无 PSI 方法
    if (name == "<clinit>") return null
    if (name == "<init>") return psiClass.constructors.firstOrNull()
    for (candidate in frameMethodCandidates(name)) {
        psiClass.findMethodsByName(candidate, /* checkBases = */ true).firstOrNull()?.let { return it }
    }
    return null
}

/**
 * 帧方法名 → 候选主方法名（长名优先，逐个尝试）。
 *
 * JVM 给 lambda 体/生成类体起的名字有三种形态：`lambda$foo$0`（主方法名在**中间**段）、
 * `foo$lambda$1`、`foo$1`（主方法名在前，剥 `$` 尾段即得）。原样名排第一，兼容 Kotlin
 * 反引号方法名里真的带 `$` 的情况。
 */
internal fun frameMethodCandidates(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    if (raw == "<init>" || raw == "<clinit>") return listOf(raw)
    val out = LinkedHashSet<String>()
    out.add(raw)
    val parts = raw.split('$')
    if (parts.size >= 3 && parts.first() == "lambda") out.add(parts[1])
    var trimmed = raw
    while (trimmed.contains('$')) {
        trimmed = trimmed.substringBeforeLast('$')
        if (trimmed.isNotEmpty()) out.add(trimmed)
    }
    return out.toList()
}

/** 方法行区间（1 基含两端）：有方法体取方法体，抽象/接口方法退到声明本身。 */
private fun methodLineRange(document: Document, method: PsiMethod): IntRange? {
    val element = method.body ?: method
    val range = element.textRange ?: return null
    val start = document.getLineNumber(range.startOffset.coerceIn(0, document.textLength)) + 1
    val end = document.getLineNumber(range.endOffset.coerceIn(0, document.textLength)) + 1
    return start..end
}

// ---------------------------------------------------------------------------
// 接线：解析 → 决策 → 读数 → 执行（弹层只留一行调用）
// ---------------------------------------------------------------------------

/**
 * 一帧的跳转前处理：解析 → 决策 → debug 读数。
 *
 * 返回 null 表示类解析不到（已发轻通知）：调用方**保持弹层不关**，不制造已跳转假象。
 * [resolver] 是测试缝——headless 无工程/索引时替掉 PSI 解析，决策链仍是生产实现。
 */
internal fun planFrameJump(
    project: Project?,
    frame: StackFrameEntry,
    resolver: ((StackFrameEntry) -> FrameJumpTarget)? = null,
): FrameJumpPlan? {
    val target = resolver?.invoke(frame) ?: project?.let { resolveFrameTarget(it, frame) } ?: return null
    val plan = buildFrameJumpPlan(frame, target)
    logFrameJump(plan)
    if (plan.anchor is FrameAnchor.Unresolved) {
        notifyJumpNotFound(project)
        return null
    }
    return plan
}

/** 执行落点：行档走 [OpenFileDescriptor]，方法/类档走 PSI 导航（反编译视图同样生效）。 */
internal fun openFrameJump(
    project: Project?,
    plan: FrameJumpPlan,
    opener: ((FrameJumpPlan) -> Unit)? = null,
) {
    if (opener != null) {
        opener(plan)
        return
    }
    val proj = project ?: return
    val target = plan.target
    when (val anchor = plan.anchor) {
        is FrameAnchor.AtLine -> {
            val vf = target.virtualFile
            if (vf != null) OpenFileDescriptor(proj, vf, anchor.line0, 0).navigate(true)
            else target.psiClass?.navigate(true)
        }
        is FrameAnchor.AtMethod -> (target.psiMethod ?: target.psiClass)?.navigate(true)
        is FrameAnchor.AtClass -> target.psiClass?.navigate(true)
        is FrameAnchor.Unresolved -> Unit
    }
}

/** 解析不到时的轻通知（弹层不关）；单测模式经 [jumpNotFoundNoticeForTest] 捕获，不真发。 */
internal fun notifyJumpNotFound(project: Project?) {
    val body = MpSqlVisualizerBundle.message("panel.stackPopup.jumpNotFound")
    val seam = jumpNotFoundNoticeForTest
    if (seam != null) {
        seam(body)
        return
    }
    val proj = project ?: return
    if (ApplicationManager.getApplication().isUnitTestMode) return
    runCatching {
        Notification(
            NOTIFICATION_GROUP_ID,
            MpSqlVisualizerBundle.message("panel.stackPopup.title"),
            body,
            NotificationType.INFORMATION,
        ).notify(proj)
    }
}

/** 测试缝：捕获「解析不到」的轻通知文案（无声失败清零的断言口）。 */
internal var jumpNotFoundNoticeForTest: ((String) -> Unit)? = null

/** 轻通知分组（`plugin.xml` 已注册的 BALLOON 组，与预览/执行链共用）。 */
private const val NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview"

/** debug 读数（真机复验与同类报障取证复用）：`[stack-jump] frame=… -> target=… line0=… reason=…`。 */
internal fun logFrameJump(plan: FrameJumpPlan) {
    if (!LOG.isDebugEnabled) return
    val frame = plan.frame
    LOG.debug(
        "[stack-jump] frame=${frame.fqcn}#${frame.method}:${frame.line} -> " +
            "target=${plan.target.label} line0=${plan.line0} reason=${plan.anchor.reason}",
    )
}

private val LOG = Logger.getInstance("cn.song.mybatisplus.visualizer.ui.FrameJumpAnchor")
