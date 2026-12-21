package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootModificationTracker
import java.util.concurrent.ConcurrentHashMap

/**
 * T-SourceFrameAlignment：**入库期换帧**——把「显示指向框架帧、跳转落业务帧」的分叉在条目入库那一刻
 * 一次抹平：主位置在工程内解析不到时，改写成候选栈里首个可解析的业务帧，显示链与跳转链从此读同一份数据。
 *
 * <p>为什么是入库期而不是渲染期（定案见计划册 §4.1）：
 *  - 渲染期每次表头缓存失效都要在 EDT 上重算（30 行 × 38~103 µs ≈ 1.1~3.1 ms/次），且失效时机恰好是
 *    用户改前缀表 / 切显示设置那一刻；
 *  - 渲染期解析会把历史条目的位置随**当前**工程状态翻转，正是 F3 在 `StackLocator` 里明确拒绝的
 *    「第二套数据源」（`StackLocator.java:206-210`）。入库期定死一次，与跳转链读同一份数据。
 *
 * <p>线程约定：本对象被 agent 会话读线程（后台、非 EDT）调用，读的是 `ModuleManager`/`LocalFileSystem`
 * 平台模型（不碰 PSI/Document）。所有解析一律显式包 [computeReadAction]——`convention` 的 `edtReadContract`
 * 规则按此把关（`EntryJumpResolver.resolveCandidateFrame` 已登记为该族调用令牌）。
 *
 * <p>四个不变量（改本文件前先读）：
 *  1. **只在主位置解析不到时动手**：主位置可解析 ⇒ 显示与跳转本来就同源（(b)/(c1)），一律原样返回——
 *     禁止「顺手归一化」，那会把用户自己登记的过滤行为又改回去；
 *  2. **换帧必须清 F3 标记**：位置已经换成业务帧，留着 `sourceFrameFallback` 就成了「标着框架帧却指向
 *     业务帧」的第三种误导；
 *  3. **`类名#方法名` 跟着换**：换不了就置 null（[mapperStatementLabel] 对 null 不显示），绝不把框架
 *     方法名留在业务文件旁边；
 *  4. **旧事件零动作**：`sourceCandidates` 为空 / 候选方法名缺失 / `sourceFile` 为空 ⇒ 不换帧，
 *     与修复前逐字一致（老 agent、旧历史条目、桥通道条目都不受影响）；
 *  5. **换不了帧时只对 F3 回退条目说话**：F3 回退帧在工程内无源码 ⇒ 置 [LogSqlEntry.sourceFrameJarOnly]
 *     （显示改标「JAR，无源码」、跳转不做候选回退）。非回退条目保持修复前形态——那是既有行为，
 *     不属本册判据。
 */
object SourceFrameAlignment {

    /** 主位置可解析性备忘录上限（与 `StackLocator.CACHE_MAX` 同口径）。 */
    internal const val CACHE_MAX = 512

    /**
     * `sourceFile` → 主位置是否在工程内可解析。
     *
     * <p>为什么要缓存：JAR 形态（主位置恒不可解析）的每条事件若都付一次全量解析，65 条/秒下是
     * 27.58 µs × 65 ≈ 1.8 ms/s（真机压测读数，计划册 §2.4）。框架文件是少数固定路径，按 `sourceFile`
     * 记住「不可解析」后摊销≈0（[ConcurrentHashMap] 一次读 + 一次字符串哈希）。
     *
     * <p>只缓存**主位置的可解析性**，不缓存「换到哪一帧」：候选列逐条来自各自那条事件的真实栈，
     * 同一 `sourceFile` 的不同事件候选不同，缓存结果帧正是 `StackLocator` P0-3 那条「一次错=处处错」的
     * 缺陷形态（结果帧禁缓存）。
     */
    private val primaryResolvableMemo = ConcurrentHashMap<String, Boolean>()

    /** 备忘录对应的工程与工程模型代数；模型一变（加/删模块、改 source root）整体作废。 */
    @Volatile
    private var memoProject: Project? = null

    @Volatile
    private var memoStamp: Long = Long.MIN_VALUE

    /**
     * 入库期换帧。纯函数形态：返回新条目或**同一个** [entry]（无需改动时）。
     *
     * @param project 条目所属工程（调用方作用域内已有，见 `AgentSessionSupport` 的入库点）
     */
    internal fun align(project: Project, entry: LogSqlEntry): LogSqlEntry {
        val sourceFile = entry.sourceFile ?: return entry
        // MP 分页计数标记是纯提示（无用户调用点），换帧只会把它变成一条假位置
        if (SourceMarkers.isMpPaginationCount(sourceFile)) return entry
        // §四不变量 1：主位置可解析 ⇒ 两链已同源，零动作
        if (isPrimaryResolvable(project, sourceFile)) return entry
        // 主位置解析不到：取候选栈里首个在工程内可解析的帧
        val hit = computeReadAction<EntryJumpResolver.CandidateFrame?, Throwable> {
            EntryJumpResolver.resolveCandidateFrame(project, entry)
        }
        if (hit != null) {
            return entry.copy(
                sourceFile = hit.sourceFile,
                sourceLine = hit.line,
                // §四不变量 2：换帧后位置不再是框架帧，标记必须清
                sourceFrameFallback = false,
                sourceFrameJarOnly = false,
                // §四不变量 3：`类名#方法名` 与位置同源；拿不到就 null（宁可不说，不说不存在的成员）
                mapperStatement = candidateMethodKey(entry, hit),
            )
        }
        // 换不了帧。F3 回退条目此时是「位置给了、点一下找不到」的显式矛盾（(c2)：框架在 JAR、
        // 回退路径的候选也全是同一份 JAR 里的帧）——置位明示不可跳转，让显示与跳转两端一致地
        // 承认「这条跳不了」。非回退条目不动：那是修复前就有的形态，不在本册判据内。
        return if (entry.sourceFrameFallback) entry.copy(sourceFrameJarOnly = true) else entry
    }

    /**
     * 主位置是否可解析（带备忘录）。工程模型变化（`ProjectRootModificationTracker.modificationCount`
     * 变化）或切换工程时清空——模块/源码根增删会让此前的「解析不到」变成过时结论。
     */
    private fun isPrimaryResolvable(project: Project, sourceFile: String): Boolean {
        invalidateIfStale(project)
        primaryResolvableMemo[sourceFile]?.let { return it }
        val resolvable = computeReadAction<Boolean, Throwable> {
            SourcePathResolver.resolveVirtualFile(project, sourceFile) != null
        }
        if (primaryResolvableMemo.size >= CACHE_MAX) primaryResolvableMemo.clear()
        primaryResolvableMemo[sourceFile] = resolvable
        return resolvable
    }

    private fun invalidateIfStale(project: Project) {
        val stamp = ProjectRootModificationTracker.getInstance(project).modificationCount
        if (memoProject !== project || memoStamp != stamp) {
            primaryResolvableMemo.clear()
            memoProject = project
            memoStamp = stamp
        }
    }

    /**
     * 命中的候选帧 → `类名#方法名`（与 agent 侧 `Frame.methodKey` 同口径：**简名** + `#` + 方法名）。
     *
     * <p>三列对齐才取值：`candidateClasses`/`candidateMethods` 是 `mapNotNull` 派生的，候选行若缺
     * 第 3/4 列会**少项**、下标随之错位——错位时取到的会是别的帧的类名，属于「显示错的」，
     * 故退回 null（不显示方法段）。旧 agent（三列，无 method）走的就是这一支。
     */
    private fun candidateMethodKey(entry: LogSqlEntry, hit: EntryJumpResolver.CandidateFrame): String? {
        val n = entry.sourceCandidates.size
        if (entry.candidateClasses.size != n || entry.candidateMethods.size != n) return null
        val idx = entry.sourceCandidates.indexOfFirst { it.first == hit.sourceFile && it.second == hit.line }
        if (idx < 0) return null
        val className = entry.candidateClasses[idx].substringAfterLast('.').trim()
        val method = entry.candidateMethods[idx].trim()
        return if (className.isEmpty() || method.isEmpty()) null else "$className#$method"
    }

    /** 测试与诊断：当前备忘录条目数（含负结果）。 */
    internal fun memoSize(): Int = primaryResolvableMemo.size

    /** 测试：清空备忘录（跨用例清场，避免工程状态互相污染）。 */
    internal fun clearForTest() {
        primaryResolvableMemo.clear()
        memoProject = null
        memoStamp = Long.MIN_VALUE
    }
}
