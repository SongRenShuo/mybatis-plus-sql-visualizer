package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.util.FatalErrors;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.pom.Navigatable;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.kotlin.psi.KtFile;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * T-StackFrameJumpAnchor S1：调用栈弹层逐帧跳转的<b>落点决策</b>（纯函数）与 PSI 侧解析/执行。
 *
 * <p>旧实现（{@code StackFrameHover.navigateTo}）只看「类名 + 行号」，三种错位都出自这一处：</p>
 * <ul>
 *   <li><b>库类帧喂行号</b>：jar 内 {@code .class} 只有反编译文本，{@code OpenFileDescriptor(line)} 与字节码
 *       {@code LineNumberTable} 没有映射关系 ⇒ 越界夹到末行、未越界落到无关代码；</li>
 *   <li><b>代理帧无行号</b>：JDK 代理 / CGLIB 增强帧行号恒为 -1，摘要里没有 {@code :行号} ⇒ 旧代码走
 *       {@code OpenFileDescriptor(proj, vf)}（offset 0）⇒ 落到<b>文件第一行</b>；</li>
 *   <li><b>行号零校验</b>：不查文件行数、不与方法体行区间交叉 ⇒ 陈旧字节码/越界行号静默错位。</li>
 * </ul>
 *
 * <p>本文件的判据是<b>方法优先于行号</b>：行号只在「解析到源码 + 落在该方法行区间内」时采用，
 * 否则一律落到方法声明（{@link PsiMethod#navigate(Object) navigate}，对 jar 内 {@code .class} 同样有效）。</p>
 *
 * <p>分工：{@link #decideFrameAnchor} 是纯函数（无 PSI、无平台类，headless 可测）；
 * {@link #resolveFrameTarget} 负责 PSI 解析（类 → 方法 → 行区间），{@link #openFrameJump} 负责执行。</p>
 *
 * <p>线程分工（T-FrameJumpReadAction S1）：<b>解析在后台读动作里</b>（{@link #planFrameJump}，EDT 上碰索引会触发
 * {@code Slow operations are prohibited on EDT}），<b>导航在 EDT 的写意图读动作里</b>
 * （{@link #navigatePsiUnderWriteIntent}，2026.x 的 {@code navigate} 内部会解析 source mirror，裸调抛读动作断言）。
 * 两条禁令各自独立，只修一条另一条照旧复发。</p>
 */
final class FrameJumpAnchor {

    private FrameJumpAnchor() {
    }

    private static final Logger LOG =
            Logger.getInstance("cn.song.mybatisplus.visualizer.ui.FrameJumpAnchor");

    /** 轻通知分组（plugin.xml 已注册的 BALLOON 组，与预览/执行链共用）。 */
    private static final String NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview";

    /** 导航炸了、已退回「只打开文件」的读数档位（与 {@link JumpReason} 四档并列，仅出现在读数里）。 */
    private static final String NAV_FALLBACK_REASON = "NAV_FALLBACK";

    /** 落点档位（debug 读数与弹层反馈共用；{@code UNRESOLVED} 是唯一「点不动」的档）。 */
    enum JumpReason { PRECISE, METHOD_START, CLASS_START, UNRESOLVED }

    /** 落点：AtLine 按行、AtMethod 按方法声明、AtClass 按类声明、Unresolved 解析不到。 */
    sealed interface FrameAnchor permits AtLine, AtMethod, AtClass, Unresolved {
        JumpReason reason();
    }

    /** 精确行（{@code line0} 为 {@link OpenFileDescriptor} 口径的 0 基行号）。 */
    record AtLine(int line0, JumpReason reason) implements FrameAnchor {
    }

    /** 方法声明处（列不要求）。 */
    record AtMethod(JumpReason reason) implements FrameAnchor {
    }

    /** 类声明处。 */
    record AtClass(JumpReason reason) implements FrameAnchor {
    }

    /** 类都解析不到——发轻通知，不制造已跳转假象（弹层在点击时已关，反馈只走通知）。 */
    record Unresolved(JumpReason reason) implements FrameAnchor {
    }

    /**
     * 落点决策（纯函数，判据表自上而下命中即停）：
     * ① {@code classLine <= 0}（类解析不到）→ Unresolved；
     * ② 方法找到 且 {@code hasSource} 且 {@code line in 1..lineCount} 且 {@code line in methodRange} → AtLine(line-1)；
     * ③ 方法找到但不满足 ②（库类 / 无行号 / 越界 / 落在方法外）→ AtMethod；
     * ④ 方法没找到 → AtClass。
     *
     * @param hasSource   解析到的是<b>源码</b> PSI（{@link PsiJavaFile}/{@link KtFile} 且在本地文件系统）——库类
     *                    {@code .class} 即便 {@code containingFile} 是 {@code PsiJavaFile} 也不满足（jar 不在本地文件系统）。
     * @param line        摘要里的行号（1 基）；{@code <= 0} 表示该帧没有行号段（代理帧常态）。
     * @param lineCount   目标文件总行数；拿不到文档（库类）时为 0 ⇒ ② 恒不命中。
     * @param methodRange 方法行区间（1 基含两端，size==2）；<b>null 表示没找到该方法</b>；方法找到但取不到
     *                    文档（库类 stub）时传 {@link #UNKNOWN_METHOD_RANGE}（空区间，恒不命中）——两种「无区间」必须区分，
     *                    否则库类帧会掉到 ④ 落类声明。
     * @param classLine   类声明行（1 基）；<b>{@code <= 0} 是「类解析不到」的唯一入口</b>（纯函数不接收
     *                    {@code PsiClass}，用该哨兵表达解析失败）；库类解析到但声明行不可知时传 {@link #CLASS_LINE_RESOLVED}。
     */
    static FrameAnchor decideFrameAnchor(
            boolean hasSource,
            int line,
            int lineCount,
            List<Integer> methodRange,
            int classLine
    ) {
        if (classLine <= 0) return new Unresolved(JumpReason.UNRESOLVED);
        if (methodRange != null) {
            boolean precise = hasSource && line >= 1 && line <= lineCount && inRange(methodRange, line);
            return precise ? new AtLine(line - 1, JumpReason.PRECISE) : new AtMethod(JumpReason.METHOD_START);
        }
        return new AtClass(JumpReason.CLASS_START);
    }

    /** 区间判定（1 基含两端；空表 = 恒不命中的占位区间）。 */
    private static boolean inRange(List<Integer> range, int value) {
        if (range.size() != 2) return false;
        return value >= range.get(0) && value <= range.get(1);
    }

    /** 方法找到但取不到文档（库类 stub PSI）的行区间占位：空区间，恒不命中。 */
    static final List<Integer> UNKNOWN_METHOD_RANGE = List.of();

    /** 类解析到但声明行不可知（库类 stub PSI）的占位——只表达「已解析」，AtClass 不消费该值。 */
    static final int CLASS_LINE_RESOLVED = 1;

    /** 类解析不到（{@link Unresolved} 的入口哨兵）。 */
    static final int CLASS_LINE_UNRESOLVED = 0;

    /**
     * 一帧的解析产物：判据表要的标量 + 执行期要的导航元素。
     *
     * <p>{@code psiClass} 为 null 即「类解析不到」；{@code psiMethod} 为 null 可能是「方法没找到」也可能是
     * 「找到但归一化后仍无匹配」，两者对判据表无差别（都落 ④）。</p>
     */
    static final class FrameJumpTarget {
        final PsiClass psiClass;
        final PsiMethod psiMethod;
        final VirtualFile virtualFile;
        final boolean hasSource;
        final int lineCount;
        /** 方法行区间（1 基含两端，size==2；null = 没找到方法；空表 = 找到但无文档）。 */
        final List<Integer> methodRange;
        final int classLine;
        /**
         * <b>后台预热好的</b>导航元素（T-FrameJumpSlowOp）。
         *
         * <p>{@code navigate()} 内部的 {@code EditSourceUtil.canNavigate} 会取 {@code getNavigationElement()}；
         * 对 jar 内 {@code .class} 那一步要查 source mirror——在 EDT 上做这件事会被 {@code SlowOperations}
         * 判红。在<b>后台读动作</b>里先取一次就把结果缓存住，EDT 侧再取直接命中缓存，不再碰索引。</p>
         */
        final Navigatable navigationElement;
        /** debug 读数里的 {@code target=}：源文件路径优先，库类退全限定类名。 */
        final String label;

        FrameJumpTarget(PsiClass psiClass, PsiMethod psiMethod, VirtualFile virtualFile,
                        boolean hasSource, int lineCount, List<Integer> methodRange, int classLine,
                        Navigatable navigationElement, String label) {
            this.psiClass = psiClass;
            this.psiMethod = psiMethod;
            this.virtualFile = virtualFile;
            this.hasSource = hasSource;
            this.lineCount = lineCount;
            this.methodRange = methodRange;
            this.classLine = classLine;
            this.navigationElement = navigationElement;
            this.label = label;
        }
    }

    /** 一帧的跳转计划（决策结果 + 解析产物），执行与读数都以它为准。 */
    static final class FrameJumpPlan {
        final StackFrameEntry frame;
        final FrameAnchor anchor;
        final FrameJumpTarget target;

        FrameJumpPlan(StackFrameEntry frame, FrameAnchor anchor, FrameJumpTarget target) {
            this.frame = frame;
            this.anchor = anchor;
            this.target = target;
        }

        /** {@link OpenFileDescriptor} 口径的 0 基行号；{@link #NO_LINE} 表示该档不带行号。 */
        int line0() {
            return anchor instanceof AtLine atLine ? atLine.line0() : NO_LINE;
        }

        /** 「不带行号」哨兵：库类帧与无行号帧都不得产出带行号的跳转。 */
        static final int NO_LINE = -1;
    }

    /** 决策 + 组包（纯函数组合，便于单测逐档断言）。 */
    static FrameJumpPlan buildFrameJumpPlan(StackFrameEntry frame, FrameJumpTarget target) {
        return new FrameJumpPlan(
                frame,
                decideFrameAnchor(
                        target.hasSource,
                        frame.line(),
                        target.lineCount,
                        target.methodRange,
                        target.classLine
                ),
                target
        );
    }

    // ---------------------------------------------------------------------------
    // PSI 侧解析（全部在读动作内完成；只允许从后台读动作里调）
    // ---------------------------------------------------------------------------

    /**
     * 帧 → 解析产物。<b>永不返回 null</b>：类解析不到时返回 {@link #CLASS_LINE_UNRESOLVED} 的占位产物，
     * 让「解析不到」也走同一条判据链（而不是在调用方写第二个静默分支）。
     *
     * <p>类解析口径（计划 §四 S1）：{@code projectScope}（源码）优先、{@code allScope} 兜底；命中多份时优先
     * 「{@code containingFile} 是源码文件且 {@code virtualFile.isInLocalFileSystem}」；{@code $} 形态查不到时做 {@code .}
     * 形态重试（{@code Foo$Bar} → {@code Foo.Bar}；lambda/匿名类回落靠方法名归一化，不靠类名）。</p>
     */
    static FrameJumpTarget resolveFrameTarget(Project project, StackFrameEntry frame) {
        return cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(
                () -> resolveFrameTargetUnderRead(project, frame));
    }

    private static FrameJumpTarget resolveFrameTargetUnderRead(Project project, StackFrameEntry frame) {
        PsiClass psiClass = findPsiClass(project, frame.fqcn());
        if (psiClass == null) return unresolvedTarget(frame);
        PsiMethod psiMethod = findPsiMethod(psiClass, frame.method());
        PsiFile file = psiClass.getContainingFile();
        Document document = file != null && isSourcePsiFile(file)
                ? PsiDocumentManager.getInstance(project).getDocument(file)
                : null;
        Navigatable warmed = warmNavigationElement(psiMethod);
        if (warmed == null) warmed = warmNavigationElement(psiClass);
        String label = file != null && file.getVirtualFile() != null
                ? file.getVirtualFile().getPath()
                : psiClass.getQualifiedName() != null ? psiClass.getQualifiedName() : frame.fqcn();
        return new FrameJumpTarget(
                psiClass,
                psiMethod,
                file != null ? file.getVirtualFile() : null,
                document != null,
                document != null ? document.getLineCount() : 0,
                methodRangeOf(psiMethod, document),
                document != null ? document.getLineNumber(psiClass.getTextRange().getStartOffset()) + 1 : CLASS_LINE_RESOLVED,
                warmed,
                label
        );
    }

    /** 方法行区间（1 基含两端）：有方法体取方法体，抽象/接口方法退到声明本身；取不到文档返回 null。 */
    private static List<Integer> methodRangeOf(PsiMethod method, Document document) {
        if (method == null) return null;
        if (document == null) return UNKNOWN_METHOD_RANGE;
        PsiElement element = method.getBody() != null ? method.getBody() : method;
        var range = element.getTextRange();
        if (range == null) return null;
        int start = document.getLineNumber(Math.min(Math.max(range.getStartOffset(), 0), document.getTextLength())) + 1;
        int end = document.getLineNumber(Math.min(Math.max(range.getEndOffset(), 0), document.getTextLength())) + 1;
        return List.of(start, end);
    }

    /**
     * 后台预热导航元素（T-FrameJumpSlowOp）：<b>必须在本函数所处的后台读动作里调用</b>。
     *
     * <p>取一次 {@code navigationElement} 就会把编译类的 source-mirror 结果写进 {@code PsiDependentCache}
     * （那一步会加载源码文件 stub、访问索引——在后台合法）；EDT 侧 {@code navigate()} 再取时命中缓存，
     * 不再触发 {@code SlowOperations} 的「EDT 上访问索引」判红。</p>
     */
    private static Navigatable warmNavigationElement(PsiElement element) {
        if (element == null) return null;
        PsiElement navigation = element.getNavigationElement() != null ? element.getNavigationElement() : element;
        return navigation instanceof Navigatable navigatable ? navigatable : null;
    }

    private static FrameJumpTarget unresolvedTarget(StackFrameEntry frame) {
        return new FrameJumpTarget(
                null, null, null, false, 0, null, CLASS_LINE_UNRESOLVED, null, frame.fqcn()
        );
    }

    /** 源码 PSI 判定：类型 + 本地文件系统两条都要（jar 内 {@code .class} 的 {@code containingFile} 也是 {@code PsiJavaFile}）。 */
    private static boolean isSourcePsiFile(PsiFile file) {
        if (file == null) return false;
        if (!(file instanceof PsiJavaFile) && !(file instanceof KtFile)) return false;
        return file.getVirtualFile() != null && file.getVirtualFile().isInLocalFileSystem();
    }

    /** 类解析：源码域优先、全项目域兜底，多命中时优先源码 PSI。 */
    private static PsiClass findPsiClass(Project project, String fqcn) {
        if (fqcn == null || fqcn.isBlank()) return null;
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        Set<PsiClass> candidates = new LinkedHashSet<>();
        for (GlobalSearchScope scope : List.of(GlobalSearchScope.projectScope(project), GlobalSearchScope.allScope(project))) {
            PsiClass hit = facade.findClass(fqcn, scope);
            if (hit != null) candidates.add(hit);
            // `$` 形态（内嵌类 / 生成类）查不到时按 `.` 形态重试一次
            if (candidates.isEmpty() && fqcn.contains("$")) {
                PsiClass dotted = facade.findClass(fqcn.replace('$', '.'), scope);
                if (dotted != null) candidates.add(dotted);
            }
        }
        for (PsiClass candidate : candidates) {
            if (isSourcePsiFile(candidate.getContainingFile())) return candidate;
        }
        return candidates.isEmpty() ? null : candidates.iterator().next();
    }

    /**
     * 方法解析：{@code checkBases = true}——{@code UserMapper} 未声明 {@code selectById} 时必须能落到
     * {@code BaseMapper}（MyBatis-Plus 常态，否则代理帧仍然无处可去）。
     */
    private static PsiMethod findPsiMethod(PsiClass psiClass, String rawMethodName) {
        String name = rawMethodName == null ? "" : rawMethodName.trim();
        if (name.isEmpty()) return null;
        // `<init>`/`<clinit>` 不是普通方法名：构造器取首个（帧里没有签名，无法更精确）；静态初始化块无 PSI 方法
        if (name.equals("<clinit>")) return null;
        if (name.equals("<init>")) {
            PsiMethod[] constructors = psiClass.getConstructors();
            return constructors.length > 0 ? constructors[0] : null;
        }
        for (String candidate : frameMethodCandidates(name)) {
            PsiMethod[] methods = psiClass.findMethodsByName(candidate, true);
            if (methods.length > 0) return methods[0];
        }
        return null;
    }

    /**
     * 帧方法名 → 候选主方法名（长名优先，逐个尝试）。
     *
     * <p>JVM 给 lambda 体/生成类体起的名字有三种形态：{@code lambda$foo$0}（主方法名在<b>中间</b>段）、
     * {@code foo$lambda$1}、{@code foo$1}（主方法名在前，剥 {@code $} 尾段即得）。原样名排第一，兼容 Kotlin
     * 反引号方法名里真的带 {@code $} 的情况。</p>
     */
    static List<String> frameMethodCandidates(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        if (raw.equals("<init>") || raw.equals("<clinit>")) return List.of(raw);
        Set<String> out = new LinkedHashSet<>();
        out.add(raw);
        String[] parts = raw.split("\\$");
        if (parts.length >= 3 && "lambda".equals(parts[0])) out.add(parts[1]);
        String trimmed = raw;
        while (trimmed.contains("$")) {
            trimmed = trimmed.substring(0, trimmed.lastIndexOf('$'));
            if (!trimmed.isEmpty()) out.add(trimmed);
        }
        return new ArrayList<>(out);
    }

    // ---------------------------------------------------------------------------
    // 接线：解析 → 决策 → 读数 → 执行（弹层只留一行调用）
    // ---------------------------------------------------------------------------

    /**
     * 一帧的跳转入口：<b>后台读动作里解析 → 回 EDT 决策与导航</b>（T-FrameJumpReadAction S1 第一段）。
     *
     * <p>为什么解析不能留在 EDT：{@code resolveFrameTarget} → {@code findPsiClass} → {@code JavaPsiFacade.findClass} 会走
     * {@code StubIndex} → {@code FileBasedIndexImpl.ensureUpToDate}，<b>EDT 上访问索引</b>触发的是另一条独立禁令
     * {@code Slow operations are prohibited on EDT}。包 {@code ReadAction.compute} 只解决「读访问」，解决不了
     * 「EDT 上碰索引」——必须把整段解析挪到后台线程。</p>
     *
     * <p>三个时序约束（都来自上轮沙盒读数）：① 解析在 {@code ReadAction.nonBlocking} 的 lambda 里跑
     * （不持读锁等索引，可被写动作撤销）；② 弹层/面板已 dispose 则整条丢弃（{@code expireWhen}）；
     * ③ 回 EDT（{@code finishOnUiThread}）才发轻通知、才导航。</p>
     *
     * @param resolver 测试缝——headless 无工程/索引时替掉 PSI 解析，决策链仍是生产实现；给了替身就同步跑。
     * @param opener   执行缝（单测捕获落点用），回 EDT 后交给 {@link #openFrameJump}。
     * @param owner    弹层/面板的 Disposable；已 dispose 则丢弃本次跳转（异步回来后对象可能已死）。
     */
    static void planFrameJump(
            Project project,
            StackFrameEntry frame,
            Function<StackFrameEntry, FrameJumpTarget> resolver,
            Consumer<FrameJumpPlan> opener,
            Disposable owner
    ) {
        if (resolver != null) {
            deliverFrameJump(project, decideFrameJump(frame, resolver.apply(frame)), opener);
            return;
        }
        if (project == null) return;
        if (owner != null && cn.song.mybatisplus.visualizer.util.DisposerCompatKt.isDisposedCompat(owner)) return;
        ReadAction.nonBlocking(() -> planFrameJumpUnderRead(project, frame))
                .inSmartMode(project)
                .expireWith(project)
                .expireWhen(() -> owner != null && cn.song.mybatisplus.visualizer.util.DisposerCompatKt.isDisposedCompat(owner))
                .finishOnUiThread(ModalityState.any(), plan -> deliverFrameJump(project, plan, opener))
                .submit(AppExecutorUtil.getAppExecutorService());
    }

    /**
     * 后台解析本体（<b>只在读动作里跑</b>）：解析 → 决策 → debug 读数。
     *
     * <p>刻意不发通知、不导航——两件事都要在 EDT 上做，由 {@link #deliverFrameJump} 在
     * {@code finishOnUiThread} 里收口。写成块体而不是表达式体：导航守卫按花括号取本函数体断言
     * 「解析真的在后台读动作的覆盖范围内」。</p>
     */
    private static FrameJumpPlan planFrameJumpUnderRead(Project project, StackFrameEntry frame) {
        FrameJumpTarget target = resolveFrameTarget(project, frame);
        return decideFrameJump(frame, target);
    }

    /** 决策 + debug 读数（解析产物 → 计划）；「类解析不到」返回 null（轻通知由 {@link #deliverFrameJump} 发）。 */
    private static FrameJumpPlan decideFrameJump(StackFrameEntry frame, FrameJumpTarget target) {
        FrameJumpPlan plan = buildFrameJumpPlan(frame, target);
        logFrameJump(plan);
        return plan.anchor instanceof Unresolved ? null : plan;
    }

    /**
     * 落点交付（<b>EDT</b>）：解析不到就发轻通知（{@link #notifyJumpNotFound} 是 EDT 安全的一次性通知），
     * 解析到就执行导航。点击已先关弹层，故「解析不到」不再靠弹层保持打开来暗示——以通知到位为准。
     */
    private static void deliverFrameJump(Project project, FrameJumpPlan plan, Consumer<FrameJumpPlan> opener) {
        if (plan == null) {
            notifyJumpNotFound(project);
            return;
        }
        openFrameJump(project, plan, opener);
    }

    /**
     * 执行落点：行档走 {@link OpenFileDescriptor}，方法/类档走 PSI 导航（反编译视图同样生效）。
     *
     * <p>T-FrameJumpReadAction S2「绝不静默」：{@code navigate} 是<b>异步</b>打开编辑器，失败没有返回值可判——
     * 异常落进 Swing 鼠标回调就被平台吞掉，用户侧观感就是「点了没反应」。因此整个执行段包一层
     * {@link Throwable}：任何导航异常至少要<b>打开文件</b>（jar 内 {@code .class} 打开反编译首页也算「有反应」），
     * 并留一条 {@code reason=NAV_FALLBACK} 读数。注意这与「解析不到」是两个语义——后者在
     * {@link #planFrameJump} 里已发轻通知且<b>不</b>制造已跳转假象（没有文件可开）。</p>
     */
    static void openFrameJump(Project project, FrameJumpPlan plan, Consumer<FrameJumpPlan> opener) {
        if (opener != null) {
            opener.accept(plan);
            return;
        }
        if (project == null) return;
        try {
            executeFrameJump(project, plan);
        } catch (Throwable t) {
            // fatal 透传（T-FatalPassthrough）：导航失败属可降级面，但 OOM / 类加载失败不能被吞成一行 warn
            if (FatalErrors.isFatal(t)) throw t;
            LOG.warn("[stack-jump] navigate failed, fallback to open file: " + plan.target.label, t);
            logFrameJumpFallback(plan);
            VirtualFile vf = plan.target.virtualFile;
            if (vf != null) {
                try {
                    new OpenFileDescriptor(project, vf).navigate(true);
                } catch (Throwable ignored) {
                    // 兜底本身失败已无更外层可去，静默（warn 已留读数）
                }
            }
        }
    }

    /** 落点执行本体：唯一出口是 {@link #navigatePsiUnderWriteIntent}，行档的 {@link OpenFileDescriptor} 保持原样。 */
    private static void executeFrameJump(Project project, FrameJumpPlan plan) {
        FrameJumpTarget target = plan.target;
        if (plan.anchor instanceof AtLine atLine) {
            VirtualFile vf = target.virtualFile;
            if (vf != null) {
                new OpenFileDescriptor(project, vf, atLine.line0(), 0).navigate(true);
            } else {
                navigatePsiUnderWriteIntent(target.navigationElement != null ? target.navigationElement : target.psiClass);
            }
        } else if (plan.anchor instanceof AtMethod) {
            // 优先用后台预热好的导航元素：它的 navigationElement 已在后台算过，EDT 侧命中缓存，
            // 不会在 navigate 里再去查 source mirror 的索引（T-FrameJumpSlowOp）。
            Navigatable warmed = target.navigationElement;
            if (warmed != null) {
                navigatePsiUnderWriteIntent(warmed);
            } else if (target.psiMethod != null) {
                navigatePsiUnderWriteIntent(target.psiMethod);
            } else {
                navigatePsiUnderWriteIntent(target.psiClass);
            }
        } else if (plan.anchor instanceof AtClass) {
            navigatePsiUnderWriteIntent(target.navigationElement != null ? target.navigationElement : target.psiClass);
        }
        // Unresolved：无操作（decideFrameJump 已滤掉，不会到达）
    }

    /**
     * PSI 导航的<b>唯一出口</b>（T-FrameJumpReadAction S1）：必须在<b>写意图读动作</b>内调 {@code navigate}。
     *
     * <p>2026.x 的 {@code Navigatable.navigate(true)}（{@code PsiClass} / {@code PsiMethod} 都实现它）内部会做一次
     * source-mirror <b>懒解析</b>，这一步需要读访问；平台在 2026.x 用 {@code ThreadingAssertions} 硬断言拦下并抛
     * {@code Read access is allowed from inside read-action only}。</p>
     *
     * <p>选 {@code WriteIntentReadAction} 而非 {@code ReadAction} 的依据两条，都是硬证据：① 平台报错原文直接点名
     * {@code consider wrapping your code in WriteIntentReadAction}；② 本仓同性质先例同口径
     * （{@code execute/DataSourceSelector} 在 EDT 上 attach 编辑器，注释写明「既非 plain ReadAction」）。</p>
     *
     * <p>重载口径（2026-12-02 反编译用户 2026.3 平台核正）：{@code run(Runnable)}
     * 与 {@code compute(Computable)} 是 243~263 交集；自 262 起 Throwable 形态改名
     * {@code runThrowable} / {@code computeThrowable}，引用旧名在新平台运行期是
     * {@code NoSuchMethodError}——故这里必须显式写 {@code Runnable}。</p>
     */
    private static void navigatePsiUnderWriteIntent(Navigatable element) {
        if (element == null) return;
        cn.song.mybatisplus.visualizer.util.PlatformCompatApi.runInWriteIntent(() -> {
            element.navigate(true);
            return null;
        });
    }

    /** 解析不到时的轻通知（弹层不关）；单测模式经 {@link #jumpNotFoundNoticeForTest} 捕获，不真发。 */
    static void notifyJumpNotFound(Project project) {
        String body = MpSqlVisualizerBundle.message("panel.stackPopup.jumpNotFound");
        Consumer<String> seam = jumpNotFoundNoticeForTest;
        if (seam != null) {
            seam.accept(body);
            return;
        }
        if (project == null) return;
        if (ApplicationManager.getApplication() != null && ApplicationManager.getApplication().isUnitTestMode()) return;
        try {
            new Notification(
                    NOTIFICATION_GROUP_ID,
                    MpSqlVisualizerBundle.message("panel.stackPopup.title"),
                    body,
                    NotificationType.INFORMATION
            ).notify(project);
        } catch (Throwable ignored) {
            // 通知通道异常不反噬跳转链（headless / 无窗口环境）
        }
    }

    /** 测试缝：捕获「解析不到」的轻通知文案（无声失败清零的断言口）。 */
    static volatile Consumer<String> jumpNotFoundNoticeForTest = null;

    /** debug 读数（真机复验与同类报障取证复用）：{@code [stack-jump] frame=… -> target=… line0=… reason=…}。 */
    static void logFrameJump(FrameJumpPlan plan) {
        if (!LOG.isDebugEnabled()) return;
        LOG.debug(jumpReadout(plan, plan.anchor.reason().name()));
    }

    /**
     * 兜底读数（S2）：{@code reason=NAV_FALLBACK} 沿用 {@code [stack-jump]} 同一格式，但走 <b>warn</b> 级——
     * 导航失败本身就是需要取证的异常路径，而 debug 级读数在默认配置下不进 {@code idea.log}。
     */
    private static void logFrameJumpFallback(FrameJumpPlan plan) {
        LOG.warn(jumpReadout(plan, NAV_FALLBACK_REASON));
    }

    /** 读数行本体（{@link #logFrameJump} 与 {@link #logFrameJumpFallback} 共用，避免两处格式漂移）。 */
    private static String jumpReadout(FrameJumpPlan plan, String reason) {
        StackFrameEntry frame = plan.frame;
        return "[stack-jump] frame=" + frame.fqcn() + "#" + frame.method() + ":" + frame.line() + " -> "
                + "target=" + plan.target.label + " line0=" + plan.line0() + " reason=" + reason;
    }
}
