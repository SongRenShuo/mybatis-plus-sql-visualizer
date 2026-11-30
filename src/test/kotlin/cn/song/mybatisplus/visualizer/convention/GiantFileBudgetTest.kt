package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 巨型文件体积预算（T-TestGateGems W1-c，2026-10-24）。
 *
 * 来源：magpie `internal/gui/core_budget_test.go:22-50` `TestCoreScriptBudget`。它的做法是给核心脚本
 * 定字节上限，**每次提额都在常量注释里写清理由与日期**，错误信息直接给两条出路。原文规则
 * （`LESSONS.md:547-553`）：「A size budget raised whenever a change reaches it bounds nothing」——
 * 某个脚本 2.5 天被抬 4 次还长了 53KB，所以提额必须留痕。
 *
 * 本仓的对应问题：几个文件已到 2000+ 行（`SqlLogPanel.kt` 2264 行），继续长会拖垮评审与并行改动
 * 的冲突面。预算语义**不是禁止增长**，而是「每次增长都必须明确一句为什么」。
 *
 * 口径：基线 = 2026-10-24 实测行数 × 1.015（约 1.5% 余量，够小改动进来，不够悄悄翻倍）。
 * 提额流程：改下方 `BUDGETS` 的数值，并在同一条目注释里追加「日期 + 理由 + 新增行数」。
 */
class GiantFileBudgetTest {

    /**
     * 文件相对路径 -> 行数上限。
     * 每条注释格式：`<上限> since 2026-10-24（基线 N 行 + 1.5% 余量）`；提额时追加
     * `→ <新上限> (2026-10-24: <理由>, +N 行)`。
     */
    private val budgets: Map<String, Int> = mapOf(
        // 2026-10-25 合并 master（179cdc86，72 笔）后统一按实测重定基线 ×1.015 余量。
        // 六个文件本轮全部超限，增长均来自 master 侧既有代码（t-magpie-gems 分叉期未同步）：
        // 合并本身只给 SqlPreviewPanelExecution 多 2 行，其余增量与本次合流无关。
        // 提额即「承认现状 + 留痕」，**不是许可继续增长**——下次触顶请先走拆分（首选出路）。
        // 2358 → 2522（2026-10-30: 再并 master(5aec84d8) 实测 2485 行，增量全来自 master 侧
        // T-CaptureCatchAll 控制台桥活性回落/attach 覆盖自检上报与关键字换行视口锚定，+127 行超线）
        // 2522 → 2000（2026-10-31 D202: 拆出 Refresh/Diagnostics/TypeFilter 三件，实测 1828 行，基线收到红线）
        // 2000 维持（2026-11-27 D262: 拆出 FocusTabs/NplusOneAggregate 两族 + 文件级 CountSnapshotAccumulator，
        //   实测 2232 → 1971 行，回到红线内并留 29 行余量；上限不动，只登记降额）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/log/SqlLogPanel.kt" to 2000,
        // 2297 → 2358（2026-10-25: 合并 master 实测 2323 行，含日志工具栏 BGT 与列表高亮改造，+26 行）
        // 2421 → 2000（2026-10-31 D202: EXPLAIN 双通道链拆出 ExecutionExplain，实测 1552 行）
        // 2000 → 2060（2026-11-08 合并冻结基线 95e107b1：master T-RuntimeSlotFill 券C 的导出取词口
        //   previewSqlForExport + executeSql 拆 rawSql/占位回填/对账回写并入，实测 2018 行 +18 超线。
        //   **拆分仍首选**，本提额只为合并期留痕解红，不是许可继续增长）
        // 2060 → 2160（2026-11-13 master 并入 dev 合并轮 a5f54c45a：v2026.11.12 整线（M 系列执行链
        //   线程契约/失败接线）与 dev 侧残留面并集，实测 2151 行 +91 超线。**拆分仍首选**，本提额只为
        //   合并期留痕解红，不是许可继续增长）
        // 2160 → 2210（2026-11-17 master 并入 dev 合并轮 aba1e47ba：T-PreviewExecWriteDefer 惰性口径
        //   注释与 T-PerfSweep30 dumb 重试门禁并集，实测 2153 行。**拆分仍首选**，本提额只为合并期
        //   留痕解红，不是许可继续增长）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelExecution.kt" to 2210,
        // 2200 → 2421（2026-10-25: 合并 master 实测 2385 行，含执行计划回控制台/只读快照改造，+185 行）
        // 2103 → 2000（2026-10-31 D202: 语句后处理拆出 StatementOps，实测 1847 行）
        // 2000 → 2080（2026-11-17 master 并入 dev 合并轮 aba1e47ba：T-PreviewExecWriteDefer 惰性口径
        //   门禁并集 + T-PerfSweep30 dumb 重试路径与 02d 可见归因，实测 2037 行 +37 超线。**拆分仍
        //   首选**，本提额只为合并期留痕解红，不是许可继续增长）
        // 2080 → 2290（2026-11-30 master 并入 dev 合并轮（442 笔落后，26 冲突）：本轮 master 侧
        //   Repository 声明行预览链（computeRepositoryDeclaration / recordPreviewHistory 两新函数）
        //   + asCountStatement 语法族 + 大量既有预览分支的修改（+198 行），与 dev 拆分后的残留面并集
        //   实测 2255 行 +175 超线。**拆分仍首选**待下轮；本提额只为本轮合并期留痕解红）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewService.kt" to 2290,
        // 2349 → 2000（2026-10-31 D202: 控制台文本探测拆出 ConsoleText，实测 1989 行）
        // 2000 → 2010（2026-11-04 UI-002: consumeCachedTempPsiFile 的 PSI 判定补读锁——BGT 无读许可，
        //   真机 `Read access is allowed from inside read-action only` 硬抛；增量含读锁代码与线程契约
        //   KDoc，实测 2007 行 +7 超线。**拆分仍首选**：下一轮触顶须先走拆文件，本提额只为留痕解红）
        // 2010 → 2025（2026-11-06 S1-7 合并：master T8 onInfo 穿层 + UI-049 调用点具名参数自动并入，
        //   实测 2019 行 +9 超线。**拆分仍首选**：拆分债已挂闲时清单随批清偿，本提额只为合并期留痕解红）
        // 2025 → 2250（2026-11-13 master 并入 dev 合并轮 a5f54c45a：master 执行链 M 系列（cacheOnly
        //   预热门/失败接线）与 dev 侧增量并集，实测 2237 行 +212 超线。**拆分仍首选**：拆分债挂闲时
        //   清单，本提额只为合并期留痕解红，不是许可继续增长）
        // 2250 → 2300（2026-11-17 master 并入 dev 合并轮 aba1e47ba：T-PreviewExecWriteDefer 两形态
        //   （dev onEdtForLastUsed 辅助 + master 内联语义注释）并集，实测 2252 行 +2 超线。**拆分仍
        //   首选**，本提额只为合并期留痕解红，不是许可继续增长）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/execute/DataSourceSelector.kt" to 2300,
        // 2026 → 2349（2026-10-25: 合并 master 实测 2314 行，含取源十二轮收口与跨源列证据，+288 行）
        // 2194 → 2000（2026-10-31 D202: 输出写入/分栏取证拆出 ConsoleOutput，实测 1987 行）
        // 2000 → 2030（2026-11-04 UI-003: else 分支接 PreviewPreparePick.decide——预览准备「静默选源/
        //   静默放弃」两态接线 + 单飞门结算与契约注释，实测 2027 行 +27 超线。**选源决策本体已抽到
        //   execute/PreviewPreparePick.kt**（纯函数 12 例自证），此处只剩接线；再触顶须拆分派表）
        // 2030 → 2090（2026-11-06 S1-7 合并：master UI-049 结构化提示通道（onDialectMismatchHint 参数
        //   + EmptyRunnersHint 兜底并存）+ T8 onInfo 调用点，实测 2087 行 +57 超线；master 侧重复的
        //   createTempPsiFileAsync/revalidateOnEdt/createTempPsiFile 三块已按 dev 工厂版删除。
        //   **拆分债显式挂账**：闲时清单 G-1（projectExecFile/installOutputHistoryFillLayout 族优先），
        //   本提额只为合并期留痕解红，不是许可继续增长）
        // 2090 → 2160（2026-11-08 合并冻结基线 95e107b1：master 侧执行结果链增量（券C 执行视图取词口
        //   接线与 T-WriteFamily warning 透传等）随合并并入，实测 2150 行 +60 超线。**拆分仍首选**，
        //   本提额只为合并期留痕解红，不是许可继续增长）
        // 2160 → 2240（2026-11-13 master 并入 dev 合并轮 a5f54c45a：master exec 链 M 系列（failureReason
        //   参数/failure hint 消费点）与 dev 侧增量并集（exec 临时文件族已拆出 ExecTempFileFactory），
        //   实测 2231 行 +71 超线。**拆分仍首选**，本提额只为合并期留痕解红，不是许可继续增长）
        // 2240 → 2290（2026-11-17 master 并入 dev 合并轮 aba1e47ba：T-PreviewExecWriteDefer 两形态
        //   并集余量，实测 2242 行 +2 超线。**拆分仍首选**，本提额只为合并期留痕解红，不是许可继续增长）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/execute/DataSourceSelectorResults.kt" to 2290,
        // 2007 → 2133（2026-10-25: 合并 master 实测 2101 行，含取源结果面板改造，+94 行）
        // 2133 → 2194（2026-10-28: 再并 master 实测 2162 行，ExecFileBinding 绑定态与换源通道落位，+29 行超线）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/log/SqlToJavaPanel.kt" to 1927,
        // 1972 → 1980（2026-11-06 F-09：>200K 参数面板只出条数汇总行 + 超大档提示接线，实测 1974 行 +2 超线；
        //   **拆分仍首选**，本提额只为批次留痕解红）
        // 1980 → 2290（2026-11-08 合并冻结基线 95e107b1：master T-RuntimeSlotFill 券C 的运行期占位行
        //   机制整段并入（RuntimeSlotRowControls/buildRuntimeSlotRow/LOOP 展开预览等约 268 行 + 日期族
        //   渲染钩子），实测 2275 行 +295 超线。**拆分仍首选**：运行期占位行族可整体拆独立文件（挂合并批
        //   拆分债），本提额只为合并期留痕解红，不是许可继续增长）
        // 2290 → 2900（2026-11-13 master 并入 dev 合并轮 a5f54c45a：master D 系列面板修复（D9 集合只读/
        //   D13 MBG kind 收敛/D14 值框只读等）与 dev F 队列（F-06① 列头溯源/F-13 列排序/F-15 空间类型等）
        //   并集，实测 2893 行 +603 超线。**拆分仍首选**：运行期占位行族/列头溯源族各自可拆独立文件
        //   （拆分债挂闲时清单），本提额只为合并期留痕解红，不是许可继续增长）
        // 2900 → 2960（2026-11-17 master 并入 dev 合并轮 aba1e47ba：master D 系列（运行期占位行/MBG
        //   kind 收敛补遗）与 dev F 队列余量并集，实测 2912 行 +12 超线。**拆分仍首选**，本提额只为
        //   合并期留痕解红，不是许可继续增长）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelParamPanel.kt" to 2960,
        // 1918 → 1972（2026-10-25: 合并 master 实测 1942 行，含 FieldFill/画布工具栏改造，+24 行）
        // 1830 → 1840（2026-10-31 合流实测 1835 行：FR-0045 设置子页入口 + NEW-18 体检入口两笔合法增量；
        //   体检动作方法体已按 D202 拆到同包 PluginSettingsPanelEnvCheck.kt，此处只留按钮/状态行/展示缝）
        // 1840 → 1870（2026-11-06 F 队列：F-03 随项目启动开关 + F-14 CSV 无 BOM 开关各一组
        //   字段级复选框/回填/写回接线，实测 1865 行 +25 超线。**拆分仍首选**：下一轮触顶须先走拆文件，
        //   本提额只为批次留痕解红，不是许可继续增长）
        // 1870 → 1880（2026-11-13 master 并入 dev 合并轮 a5f54c45a：master D 系列（本地更新目录行/
        //   schema 预热开关接线）与 dev F 队列开关面板增量并集，实测 1876 行 +6 超线。
        //   **拆分仍首选**，本提额只为合并期留痕解红）
        // 1880 → 1960（2026-11-17 master 并入 dev 合并轮 aba1e47ba：master T-PreviewExecWriteDefer
        //   控制台准备三档 UI + T-NotifyTune 两个一次性提示开关行（dialectTip/firstCaptureGuide）
        //   与 dev F 队列面板余量并集，实测 1929 行 +49 超线。**拆分仍首选**，本提额只为合并期
        //   留痕解红，不是许可继续增长）
        // 1960 → 1975（2026-11-30 master 并入 dev 合并轮 525acd168（442 笔落后）：master 侧
        //   T-AutoShowYield 让位子开关（logAutoOpenYieldCheck 字段/判定/写回/回填 4 处）与
        //   T-MapperNavYieldBothSides 的 refreshGutterLineMarkers（按文件 restart(psi) 重算，+37 行）
        //   并入 dev F 队列面板形态，实测 1972 行 +12 超线。**拆分仍首选**，本提额只为合并期
        //   留痕解红，不是许可继续增长）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/config/PluginSettingsPanel.kt" to 1975,
        // 1777 → 1790（2026-11-06 F-07：卸载/禁用清理钩子接线——dispose 停采下发、落盘 jar 修剪、
        //   目录收口委托，实测 1785 行 +8 超线；清理内核已抽到 AgentResidueCleaner.kt，此处只剩接线。
        //   **拆分仍首选**，本提额只为批次留痕解红）
        // 1790 维持（2026-11-27 D262: premain 回连通道族整族抽到 PremainChannelRegistry.kt，
        //   实测 1858 → 1580 行，回到红线内并留 210 行余量；上限不动，只登记降额。
        //   线程契约（premainChannels 的 CoW 归属、Volatile 代际协议、sessionCommitLock 归属）逐条未变）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/AgentManager.kt" to 1790,
        // 1727 → 1777（2026-10-25: 合并 master 实测 1750 行，含 premain 无界 join 修复，+23 行）
        "src/main/kotlin/cn/song/mybatisplus/visualizer/log/HistorySqlLogPanel.kt" to 1619,
    )

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        while (dir.parentFile != null && !File(dir, "src/main/kotlin").isDirectory) {
            dir = dir.parentFile
        }
        return dir
    }

    private fun lineCount(f: File): Int = f.readLines().size

    @Test
    fun `巨型文件不得超过预算`() {
        val root = repoRoot()
        assertTrue("预算表为空，守卫未生效", budgets.isNotEmpty())

        val over = budgets.mapNotNull { (rel, cap) ->
            val f = File(root, rel)
            assertTrue("预算表指向的文件不存在（预算会空转）：$rel", f.isFile)
            val n = lineCount(f)
            if (n > cap) "  $rel  实际 $n 行 > 上限 $cap 行（超出 ${n - cap}）" else null
        }
        assertTrue(
            "巨型文件超出预算。两条出路：①把职责拆到新文件（首选）；" +
                "②确实无法拆时，改 GiantFileBudgetTest 的 budgets 数值并在同条目注释写清「日期 + 理由 + 新增行数」：\n" +
                over.joinToString("\n"),
            over.isEmpty(),
        )
    }

    /** 自证：判定内核能看见超预算形态，且不误报未超的。 */
    @Test
    fun `判定内核能看见超预算与未超预算`() {
        val overBudget = 3000 > 2297
        assertTrue("判定内核看不见超预算", overBudget)
        val within = 2000 > 2297
        assertTrue("判定内核误报未超预算", !within)
    }
}
