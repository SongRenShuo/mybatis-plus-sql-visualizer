package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.util.isDisposedCompat

import cn.song.mybatisplus.visualizer.util.FatalErrors
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.pom.Navigatable
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.AppExecutorUtil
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
 *
 * 线程分工（T-FrameJumpReadAction S1）：**解析在后台读动作里**（[planFrameJump]，EDT 上碰索引会触发
 * `Slow operations are prohibited on EDT`），**导航在 EDT 的写意图读动作里**
 * （[navigatePsiUnderWriteIntent]，2026.x 的 `navigate` 内部会解析 source mirror，裸调抛读动作断言）。
 * 两条禁令各自独立，只修一条另一条照旧复发。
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

    /** 类都解析不到——发轻通知，不制造已跳转假象（弹层在点击时已关，反馈只走通知）。 */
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
    /**
     * **后台预热好的**导航元素（T-FrameJumpSlowOp）。
     *
     * `navigate()` 内部的 `EditSourceUtil.canNavigate` 会取 `getNavigationElement()`；对 jar 内
     * `.class` 那一步要查 source mirror（`ClsClassImpl.getSourceMirrorClass` →
     * `PsiJavaFileBaseImpl.getClasses` → 加载源码文件 stub → `FileBasedIndexImpl.ensureUpToDate`）。
     * 在 EDT 上做这件事会被 `SlowOperations` 判红并记 `Plugin to blame: MyBatis SQL Visualizer`
     * （2026-12-02 10:51 用户沙盒实测）。而 `getNavigationElement` 走 `PsiDependentCache`——
     * 在**后台读动作**里先取一次就把结果缓存住，EDT 侧再取直接命中缓存，不再碰索引。
     */
    val navigationElement: Navigatable? = null,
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
// PSI 侧解析（全部在读动作内完成；**只允许从后台读动作里调**，见 planFrameJump 的三条时序约束）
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
    computeReadAction<FrameJumpTarget, RuntimeException> { resolveFrameTargetUnderRead(project, frame) }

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
        navigationElement = warmNavigationElement(psiMethod) ?: warmNavigationElement(psiClass),
        label = file?.virtualFile?.path ?: psiClass.qualifiedName ?: frame.fqcn,
    )
}

/**
 * 后台预热导航元素（T-FrameJumpSlowOp）：**必须在本函数所处的后台读动作里调用**。
 *
 * 取一次 `navigationElement` 就会把编译类的 source-mirror 结果写进 `PsiDependentCache`
 * （那一步会加载源码文件 stub、访问索引——在后台合法）；EDT 侧 `navigate()` 再取时命中缓存，
 * 不再触发 `SlowOperations` 的「EDT 上访问索引」判红。
 */
private fun warmNavigationElement(element: PsiElement?): Navigatable? {
    if (element == null) return null
    val navigation = element.navigationElement ?: element
    return navigation as? Navigatable
}

private fun unresolvedTarget(frame: StackFrameEntry): FrameJumpTarget = FrameJumpTarget(
    psiClass = null,
    psiMethod = null,
    virtualFile = null,
    hasSource = false,
    lineCount = 0,
    methodRange = null,
    classLine = CLASS_LINE_UNRESOLVED,
    navigationElement = null,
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
 * 一帧的跳转入口：**后台读动作里解析 → 回 EDT 决策与导航**（T-FrameJumpReadAction S1 第一段）。
 *
 * 为什么解析不能留在 EDT：`resolveFrameTarget` → `findPsiClass` → `JavaPsiFacade.findClass` 会走
 * `StubIndex` → `FileBasedIndexImpl.ensureUpToDate`，**EDT 上访问索引**触发的是另一条独立禁令
 * `Slow operations are prohibited on EDT`（2026.2.1 沙盒 201 次，栈为
 * `planFrameJump(286) → resolveFrameTarget(166) → findPsiClass(215)`）。包 `ReadAction.compute`
 * 只解决「读访问」，解决不了「EDT 上碰索引」——必须把整段解析挪到后台线程。
 *
 * 三个时序约束（都来自上轮沙盒读数）：
 * 1. 解析在 `ReadAction.nonBlocking` 的 lambda 里跑（不持读锁等索引，可被写动作撤销）；
 * 2. 弹层/面板已 dispose 则整条丢弃（`expireWhen`），异步回来时不再往死对象上贴 UI；
 * 3. 回 EDT（`finishOnUiThread`）才发轻通知、才导航——`notifyJumpNotFound` 与
 *    [openFrameJump] 里的写意图读动作都是 EDT 语义。
 *
 * [resolver] 是测试缝——headless 无工程/索引时替掉 PSI 解析，决策链仍是生产实现；给了替身就同步跑
 * （替身不碰索引，没有「EDT 访问索引」问题，也不该在单测里起后台任务）。
 *
 * @param opener 执行缝（单测捕获落点用），回 EDT 后交给 [openFrameJump]。
 * @param owner 弹层/面板的 Disposable；已 dispose 则丢弃本次跳转（异步回来后对象可能已死）。
 */
internal fun planFrameJump(
    project: Project?,
    frame: StackFrameEntry,
    resolver: ((StackFrameEntry) -> FrameJumpTarget)? = null,
    opener: ((FrameJumpPlan) -> Unit)? = null,
    owner: Disposable? = null,
) {
    if (resolver != null) {
        deliverFrameJump(project, decideFrameJump(frame, resolver.invoke(frame)), opener)
        return
    }
    val proj = project ?: return
    if (owner != null && owner.isDisposedCompat()) return
    ReadAction.nonBlocking<FrameJumpPlan?> { planFrameJumpUnderRead(proj, frame) }
        .inSmartMode(proj)
        .expireWith(proj)
        .expireWhen { owner != null && owner.isDisposedCompat() }
        .finishOnUiThread(ModalityState.any()) { plan -> deliverFrameJump(proj, plan, opener) }
        .submit(AppExecutorUtil.getAppExecutorService())
}

/**
 * 后台解析本体（**只在读动作里跑**）：解析 → 决策 → debug 读数。
 *
 * 刻意不发通知、不导航——两件事都要在 EDT 上做，由 [deliverFrameJump] 在 `finishOnUiThread` 里收口。
 *
 * 写成块体而不是表达式体：`FrameJumpNavigateGuardTest` 规则四按花括号取本函数体来断言「解析真的在
 * 后台读动作的覆盖范围内」，表达式体会让它取不到（守卫会红并提示改回块体）。
 */
private fun planFrameJumpUnderRead(project: Project, frame: StackFrameEntry): FrameJumpPlan? {
    val target = resolveFrameTarget(project, frame)
    return decideFrameJump(frame, target)
}

/** 决策 + debug 读数（解析产物 → 计划）；「类解析不到」返回 null（轻通知由 [deliverFrameJump] 发）。 */
private fun decideFrameJump(frame: StackFrameEntry, target: FrameJumpTarget): FrameJumpPlan? =
    buildFrameJumpPlan(frame, target)
        .also { logFrameJump(it) }
        .takeIf { it.anchor !is FrameAnchor.Unresolved }

/**
 * 落点交付（**EDT**）：解析不到就发轻通知（[notifyJumpNotFound] 是 EDT 安全的一次性通知），
 * 解析到就执行导航。点击已先关弹层，故「解析不到」不再靠弹层保持打开来暗示——以通知到位为准。
 */
private fun deliverFrameJump(project: Project?, plan: FrameJumpPlan?, opener: ((FrameJumpPlan) -> Unit)?) {
    if (plan == null) {
        notifyJumpNotFound(project)
        return
    }
    openFrameJump(project, plan, opener)
}

/**
 * 执行落点：行档走 [OpenFileDescriptor]，方法/类档走 PSI 导航（反编译视图同样生效）。
 *
 * T-FrameJumpReadAction S2「绝不静默」：`navigate` 是**异步**打开编辑器，失败没有返回值可判——
 * 异常落进 Swing 鼠标回调就被平台吞掉，用户侧观感就是「点了没反应」。因此整个执行段包一层
 * [Throwable]：任何导航异常至少要**打开文件**（jar 内 `.class` 打开反编译首页也算「有反应」），
 * 并留一条 `reason=NAV_FALLBACK` 读数。注意这与「解析不到」是两个语义——后者在
 * [planFrameJump] 里已发轻通知且**不**制造已跳转假象（没有文件可开）。
 */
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
    try {
        executeFrameJump(proj, plan)
    } catch (t: Throwable) {
        // fatal 透传（T-FatalPassthrough）：导航失败属可降级面，但 OOM / 类加载失败不能被吞成一行 warn
        if (FatalErrors.isFatal(t)) throw t
        LOG.warn("[stack-jump] navigate failed, fallback to open file: ${plan.target.label}", t)
        logFrameJumpFallback(plan)
        plan.target.virtualFile?.let { vf -> runCatching { OpenFileDescriptor(proj, vf).navigate(true) } }
    }
}

/** 落点执行本体：唯一出口是 [navigatePsiUnderWriteIntent]，行档的 [OpenFileDescriptor] 保持原样。 */
private fun executeFrameJump(proj: Project, plan: FrameJumpPlan) {
    val target = plan.target
    when (val anchor = plan.anchor) {
        is FrameAnchor.AtLine -> {
            val vf = target.virtualFile
            if (vf != null) OpenFileDescriptor(proj, vf, anchor.line0, 0).navigate(true)
            else navigatePsiUnderWriteIntent(target.navigationElement ?: target.psiClass)
        }
        is FrameAnchor.AtMethod -> {
            // 优先用后台预热好的导航元素：它的 navigationElement 已在后台算过，EDT 侧命中缓存，
            // 不会在 navigate 里再去查 source mirror 的索引（T-FrameJumpSlowOp）。
            // 预热缺席时退回原始 PSI 元素；两者都是 Navigatable 子接口，elvis 的公共父类型会落到
            // PsiElement（不继承 Navigatable），故这里显式分三档。
            val warmed = target.navigationElement
            when {
                warmed != null -> navigatePsiUnderWriteIntent(warmed)
                target.psiMethod != null -> navigatePsiUnderWriteIntent(target.psiMethod)
                else -> navigatePsiUnderWriteIntent(target.psiClass)
            }
        }
        is FrameAnchor.AtClass -> navigatePsiUnderWriteIntent(target.navigationElement ?: target.psiClass)
        is FrameAnchor.Unresolved -> Unit
    }
}

/**
 * PSI 导航的**唯一出口**（T-FrameJumpReadAction S1）：必须在**写意图读动作**内调 `navigate`。
 *
 * 2026.x 的 `Navigatable.navigate(true)`（`PsiClass` / `PsiMethod` 都实现它）内部会做一次
 * source-mirror **懒解析**（`ClsMethodImpl.getNavigationElement` → `getSourceMirrorMethod` →
 * erasure → resolve → `JavaPsiFacade.findClass`），这一步需要读访问；平台在 2026.x 用
 * `ThreadingAssertions` 硬断言拦下并抛
 * `RuntimeExceptionWithAttachments: Read access is allowed from inside read-action only`
 * （用户 2026.3 `idea.log` 78 次，栈直指本文件 :314）。上一轮修复只把**类/方法解析**
 * （[resolveFrameTarget]）包进 [ReadAction]，没有覆盖 `navigate` 自身那次解析——这是漏点。
 *
 * 参数类型取 [Navigatable] 而非 `PsiElement`：`PsiElement` 接口**不继承** `Navigatable`
 * （2024.3.7.1 `app.jar` javap 实证：`PsiElement extends UserDataHolder, Iconable`），
 * 只有 `PsiClass` / `PsiMethod` 这些子接口各自实现它——写成 `PsiElement` 会在编译期
 * `Unresolved reference 'navigate'`。
 *
 * 选 `WriteIntentReadAction` 而非 `ReadAction` 的依据两条，都是硬证据：① 平台报错原文直接点名
 * `consider wrapping your code in WriteIntentReadAction`；② 本仓同性质先例同口径
 * （`execute/DataSourceSelector.kt` / `DataSourceSelectorConsole.kt` 在 EDT 上 attach 编辑器，
 * 注释写明「既非 plain ReadAction」）。
 *
 * 重载口径（2026-12-02 反编译用户 2026.3 平台核正，纠正本轮首版写错的注记）：`run(Runnable)`
 * 与 `compute(Computable)` 是 243~263 交集；`run(ThrowableRunnable)` / `compute(ThrowableComputable)`
 * 自 262 起分别改名 `runThrowable` / `computeThrowable`，引用旧名在新平台运行期是
 * `NoSuchMethodError`（`DataSourceSelector` 的重载选型注记早有此条）。
 */
private fun navigatePsiUnderWriteIntent(element: Navigatable?) {
    if (element == null) return
    // 重载必须显式写 Runnable：2026.3 的 WriteIntentReadAction 只余 run(Runnable) 与
    // runThrowable(ThrowableRunnable)，`run<ThrowableRunnable>` 这一支在 262 起已改名
    // `runThrowable`（javap 双平台实证：2024.3.7.1 有 run(Runnable)/run(ThrowableRunnable)；
    // 2026.3 有 run(Runnable)/runThrowable(ThrowableRunnable)）。写成带类型实参的
    // `run<RuntimeException> {}` 会让字节码引用 `run(ThrowableRunnable)`，在 2026.3 运行期
    // 直接 `NoSuchMethodError` —— 被本函数的 catch 兜成「只打开文件、不落方法」的静默降级。
    // 同仓同口径记载见 execute/DataSourceSelector.kt 的「重载选型（javap 双平台实证）」注记。
    WriteIntentReadAction.run(Runnable { element.navigate(true) })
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
    LOG.debug(jumpReadout(plan, plan.anchor.reason.name))
}

/**
 * 兜底读数（S2）：`reason=NAV_FALLBACK` 沿用 `[stack-jump]` 同一格式，但走 **warn** 级——
 * 导航失败本身就是需要取证的异常路径，而 debug 级读数在默认配置下不进 `idea.log`，
 * 用户真机复验时根本查不到。
 */
private fun logFrameJumpFallback(plan: FrameJumpPlan) {
    LOG.warn(jumpReadout(plan, NAV_FALLBACK_REASON))
}

/** 读数行本体（[logFrameJump] 与 [logFrameJumpFallback] 共用，避免两处格式漂移）。 */
private fun jumpReadout(plan: FrameJumpPlan, reason: String): String {
    val frame = plan.frame
    return "[stack-jump] frame=${frame.fqcn}#${frame.method}:${frame.line} -> " +
        "target=${plan.target.label} line0=${plan.line0} reason=$reason"
}

/** 导航炸了、已退回「只打开文件」的读数档位（与 [JumpReason] 四档并列，仅出现在读数里）。 */
private const val NAV_FALLBACK_REASON = "NAV_FALLBACK"

private val LOG = Logger.getInstance("cn.song.mybatisplus.visualizer.ui.FrameJumpAnchor")
