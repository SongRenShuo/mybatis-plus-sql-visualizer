package cn.song.mybatisplus.visualizer.log

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/**
 * T-SourceJumpFunnel P0-5：跳转目标统一解析（实时面板与历史面板共用，此前两处行为分叉——
 * 历史面板无候选回退，主位置为汇聚门面文件时直接 NotFound）。
 *
 * 解析顺序：
 * 1. 主位置为 null → 候选回退（agent 主位置无调试信息场景）；
 * 2. 主位置为 MP 分页 COUNT 标记 → NoSource（无用户调用点，纯提示）；
 * 3. 主位置工程内解析成功 → Precise；
 * 4. 主位置不在工程内（典型=自研框架/第三方插件帧被误选）→ 候选栈序取首个可解析项；
 * 5. 全落空 → NotFound（携带主位置与候选明细，供提示与选帧）。
 *
 * **线程约定（T-PsiCaptureProtocol T-PCP-03）**：本族（含 [SourcePathResolver.resolveVirtualFile]）
 * 读的是 `ModuleManager`/`LocalFileSystem` 平台模型，**不碰 PSI/Document**，故**不**适用 T-PCP-01 的
 * 两段式快照——但要求调用方持有读权限：EDT 直读（现有两处调用点 `SqlLogPanel` 右键跳转、
 * `HistorySqlLogPanel` 右键跳转均在 EDT）或后台显式包 `ReadAction`。该约定自 T-PCP-03 起由
 * ① `SourcePathResolver` 入口硬断言、② 守卫规则 `edtReadContract`
 * （`convention/BannedApiSourceScanTest`）双重把关。协议全文见 `docs/架构设计/PSI跨线程读取协议.md`。
 */
object EntryJumpResolver {

    sealed class JumpTarget {
        data class Precise(val virtualFile: VirtualFile, val line: Int) : JumpTarget()
        data object NoSource : JumpTarget()
        data class NotFound(val sourceFile: String, val candidates: List<Pair<String, Int>>) : JumpTarget()
        data object MissingSource : JumpTarget()
    }

    /**
     * 候选帧命中详情（T-SourceFrameAlignment）。
     *
     * <p>为什么不能只回 [JumpTarget.Precise]：入库期换帧要把主位置写成 agent 协议里的**相对路径形态**
     * （`com/corp/biz/OrderServiceImpl.java`）与 **1-based 行号**，而跳转链只给 `VirtualFile` + 0-based 行。
     * 用 VF 反推相对路径要靠「相对哪个 source root」猜，故直接把命中的候选原始值带出来。
     */
    data class CandidateFrame(val sourceFile: String, val line: Int, val virtualFile: VirtualFile)

    fun resolve(project: Project, entry: LogSqlEntry): JumpTarget {
        if (entry.sourceFile == null) {
            return resolveCandidates(project, entry) ?: JumpTarget.MissingSource
        }
        // F-44-7：MP 分页 COUNT 查询特殊标记 → 无用户调用点可跳转
        if (SourceMarkers.isMpPaginationCount(entry.sourceFile)) {
            return JumpTarget.NoSource
        }
        // T-ConsoleLogCaptureAbsorb P1-2（G）：JDK 内部来源前缀否决——`java.` / `sun.` 等**不是**用户代码
        // （平台 Log Capture 的选帧启发式里同一条：JDK 帧永不作为跳转目标）。本仓 agent 只回传单帧
        // `sourceFile`+`sourceLine`，整套选帧启发式搬不过来，只移植这条否决，作旧 agent/异常路径的兜底：
        // 主位置被否决时**不解析**，直接走既有的候选回退 / NotFound 链（状态机与提示文案一律不变）。
        if (!isJdkOnlySource(entry.sourceFile)) {
            // M37.1：多源根容错——basePath 直拼失败后按模块 content root 匹配（SourcePathResolver）
            val vf = SourcePathResolver.resolveVirtualFile(project, entry.sourceFile)
            if (vf != null) {
                return JumpTarget.Precise(vf, maxOf(0, entry.sourceLine - 1))
            }
        }
        // T-SourceFrameAlignment（F3 (c2) 收尾）：该位置在工程内没有源码（JAR 框架帧，用户自己登记的
        // 前缀把它剔空后由 F3 回退带出）——明示不可跳转，**不做候选回退**：回退路径的候选恒是用户
        // 自己登记前缀剔掉的帧，指过去等于把「你让我别用的帧」再摆给用户看，两链又分叉了。
        if (entry.sourceFrameJarOnly) return JumpTarget.NotFound(entry.sourceFile, emptyList())
        // T-AgentSourceJump / T-SourceJumpFunnel：主位置不在工程内（汇聚门面/第三方帧）
        // → 按栈序候选取首个可解析项；候选同出本次调用的真实栈，非启发式
        return resolveCandidates(project, entry) ?: JumpTarget.NotFound(entry.sourceFile, entry.sourceCandidates)
    }

    /** 候选帧解析回退：栈序取首个能在工程内解析到文件的候选；全落空返回 null。 */
    fun resolveCandidates(project: Project, entry: LogSqlEntry): JumpTarget? =
        resolveCandidateFrame(project, entry)?.let { JumpTarget.Precise(it.virtualFile, maxOf(0, it.line - 1)) }

    /**
     * 同 [resolveCandidates]，但把命中候选的**原始身份**（相对路径 + 1-based 行）一并带出——
     * T-SourceFrameAlignment 入库期换帧要把它写回 `sourceFile`/`sourceLine`（见 [CandidateFrame]）。
     * 解析顺序与 [resolveCandidates] 完全同一份，不许另造第二套。
     */
    fun resolveCandidateFrame(project: Project, entry: LogSqlEntry): CandidateFrame? {
        for ((file, line) in entry.sourceCandidates) {
            if (SourceMarkers.isMpPaginationCount(file)) continue
            // P1-2（G）：候选里的 JDK 帧同样否决（旧 agent 的候选列会把 JDK 帧一并回传）
            if (isJdkOnlySource(file)) continue
            val vf = SourcePathResolver.resolveVirtualFile(project, file) ?: continue
            return CandidateFrame(file, maxOf(line, 0), vf)
        }
        return null
    }

    /**
     * T-ConsoleLogCaptureAbsorb P1-2（G）：JDK 内部来源前缀表（**否决表**，不是通用跳过表）。
     *
     * 只收 JDK 保留命名空间——`java.` / `javax.` / `jdk.` / `sun.` / `com.sun.`（`sun.nio.cs.` 由 `sun.`
     * 覆盖）。与 `CallerSourceLocator.isFrameworkFrame` 的 JDK 组同口径，但**刻意不复用整张跳过表**：
     * 那张表还收 `org.apache.` / `com.google.` 等宽前缀——那些包下可能真坐着用户业务代码（被 agent
     * 选为调用点就该跳），拿整表否决会把可跳的业务帧一并禁掉。
     *
     * 两种形态同判：agent 的 `sf` 是包式相对路径（`java/util/ArrayList.java`），旧事件/异常路径可能是
     * 类名形态（`java.util.ArrayList`）——统一把 `/`、`\` 归一成 `.` 后比前缀。
     *
     * **已知取舍**：工程若在 `basePath`/source root 下真有一个顶层 `java/` 目录，那里的文件也会被否决。
     * 该形态在 Maven/Gradle 布局下不成立（源码根是 `src/main/java`，相对路径不带 `java/` 段），
     * 且平台侧同款启发式也是按 JDK 包名直接否决——取舍与平台一致。
     */
    private val JDK_ONLY_SOURCE_PREFIXES = listOf("java.", "javax.", "jdk.", "sun.", "com.sun.")

    /** 纯函数：该 `sourceFile` 是否落在 JDK 保留命名空间（= 无效来源，不跳转）。 */
    internal fun isJdkOnlySource(sourceFile: String): Boolean {
        val normalized = sourceFile.trim().replace('\\', '.').replace('/', '.')
        if (normalized.isEmpty()) return false
        return JDK_ONLY_SOURCE_PREFIXES.any { normalized.startsWith(it) }
    }
}
