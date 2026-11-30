package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L74 守卫**：机制替换必须覆盖「同形态的平行实现」——老机制的指纹必须**零命中**。
 *
 * ## 守什么
 *
 * L74（T-GutterFirstOpenDelay F1''' → 次日 iBatis 侧复发，2026-11-15/16）：把 MyBatis 侧的
 * `MapperXmlLocator` 换成自定义索引，却漏了 iBatis 侧**同形态**的 `IbatisXmlStatementTargets`（仍是
 * `FileTypeIndex` 全项目 XML + 逐 PSI 解析 + 单槽 TTL + `runCatching` 吞取消）⇒ 次日用户在
 * `UserDaoImpl.java` 报「预览/跳转图标加载很慢，且出现过一次后无故不显示」，日志实测 2493 个 XML /
 * 16.58MB 逐个解析、三工程互相踢单槽。验收判据不是「报障文件好了」，而是「这份同类形态清单里不存在
 * 第二个老实现」。
 *
 * 老机制的**指纹组合**（L74 正例原文给的正是这三样）：
 *
 * | 元素 | 可扫令牌 |
 * |---|---|
 * | ① 全项目按文件类型全扫 | `FileTypeIndex.getFiles(` / `FilenameIndex.getFilesByName(` |
 * | ② 单槽 TTL 缓存 | 同一函数里出现 `*TtlMs` 新鲜度判定；历史字段名 `fileListTtlMs` |
 * | ③ 吞掉取消/异常成空清单 | 同一函数里 `getOrDefault(emptyList())` / `getOrElse { emptyList() }` |
 *
 * 两条判据：
 *
 * 1. **[legacyMechanismSweepViolations]**：同一函数里「① + ③」同时出现（= 全扫且把取消吞成空清单，
 *    L74 事故的两个致命件）。豁免表登记了 2 处**既有**、且已标注「Registry 回退通道专用，下一版删除」
 *    的 legacy 实现（派活口径：既有红不凑绿，如实登记 + 双向等值）。
 * 2. **[singleSlotTtlFingerprintViolations]**：① + ② 同时出现，或历史字段名 `fileListTtlMs` 复现——
 *    当前**零命中**，不留豁免口。
 *
 * ## 不守什么
 *
 * 1. **不判「用了 `FileTypeIndex.getFiles` 就违规」**：用它取候选本身可以合规（按文件级指纹缓存、
 *    不吞取消、不逐 PSI 解析全量）。判据只钉「全扫 + 吞取消」「全扫 + 单槽 TTL」这两个**组合**——
 *    这正是 L74 说的「同形态」，而不是「同一个 API 名字」。
 * 2. **不判「新索引的失效基准选得对不对」**：那是 L64 的地盘（`CacheInvalidationStampGuardTest` 已钉）。
 * 3. **不判跨函数的平行形态**：指纹按**函数**聚合（同文件不同函数各持一件不算老机制）。
 */
class MechanismReplacementParallelSweepGuardTest {

    /**
     * 函数区间：按声明起点切段（`[declStart, 下一处 declStart)`）。
     *
     * 为什么不用 [LessonsSourceScan.FnSite.bodyRange]：L74 的老实现多是**表达式体**
     * （`private fun x() = runCatching { … }.getOrElse { emptyList() }`），而 `bodyRange` 对表达式体只
     * 退化成声明所在行——「全扫」在 `runCatching` 块里、「吞取消」在 `getOrElse` 里，会被判成两个函数，
     * 判据直接空转。按声明起点切段能把整条声明收进一片。
     */
    private fun fnRegions(code: String): List<Pair<String, IntRange>> {
        val fns = LessonsSourceScan.fnSites(code).sortedBy { it.declStart }
        return fns.mapIndexed { idx, fn ->
            val end = if (idx + 1 < fns.size) fns[idx + 1].declStart - 1 else code.length - 1
            fn.name to (fn.declStart..end)
        }
    }

    /** 判定内核①：同一函数里「全扫 + 吞取消」。 */
    internal fun legacyMechanismSweepViolations(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = LEGACY_PARALLEL_EXEMPTIONS,
    ): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            if (exemptions.containsKey(path)) continue
            val code = LessonsSourceScan.commentFree(text)
            for ((name, region) in fnRegions(code)) {
                val body = code.substring(region.first, region.last + 1)
                if (!FULL_PROJECT_SCAN.containsMatchIn(body)) continue
                if (!SWALLOW_EMPTY.containsMatchIn(body)) continue
                out += "$path:${LessonsSourceScan.lineOf(code, region.first)} `fun $name` 仍是老机制形态：" +
                    "全项目索引全扫（`${FULL_PROJECT_SCAN.find(body)?.value?.trim()}`）+ 把取消/异常吞成空清单" +
                    "（`${SWALLOW_EMPTY.find(body)?.value?.trim()}`）——L74：同形态的平行实现必须一并迁移，" +
                    "只修被点名那条链等于没修"
            }
        }
        return out
    }

    /** 判定内核②：同一函数里「全扫 + 单槽 TTL」，或历史字段名 `fileListTtlMs` 复现。 */
    internal fun singleSlotTtlFingerprintViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            for (m in LEGACY_TTL_FIELD.findAll(code)) {
                out += "$path:${LessonsSourceScan.lineOf(code, m.range.first)} 历史老机制指纹 `fileListTtlMs` " +
                    "复现——它是「单槽 TTL 缓存」的字段名（L74 事故里三工程互相踢同一个槽的根因）"
            }
            for ((name, region) in fnRegions(code)) {
                val body = code.substring(region.first, region.last + 1)
                if (!FULL_PROJECT_SCAN.containsMatchIn(body)) continue
                if (!SINGLE_SLOT_TTL.containsMatchIn(body)) continue
                out += "$path:${LessonsSourceScan.lineOf(code, region.first)} `fun $name` 仍是老机制形态：" +
                    "全项目索引全扫 + 单槽 TTL（`${SINGLE_SLOT_TTL.find(body)?.value?.trim()}`）——" +
                    "L74：多工程/多文件共用单槽必然互相踢掉"
            }
        }
        return out
    }

    /** 豁免反腐烂：空理由、或该文件的判据①已不再命中（=已迁移）都要点名。 */
    internal fun staleLegacyExemptions(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = LEGACY_PARALLEL_EXEMPTIONS,
    ): List<String> {
        val out = ArrayList<String>()
        for ((path, reason) in exemptions) {
            if (reason.isBlank()) {
                out += "$path 的豁免没有写理由——豁免必须说明「这处老形态为何保留、何时删」"
            }
            val hits = legacyMechanismSweepViolations(files, exemptions = emptyMap()).any { it.startsWith("$path:") }
            if (!hits) {
                out += "$path 已登记豁免，但文件里已无「全扫 + 吞取消」形态——平行实现已迁移，删掉这条豁免"
            }
        }
        return out
    }

    @Test
    fun `老机制的同形态平行实现必须零命中`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿，不是合规证据",
            files.size >= 400,
        )
        val sweepSites = files.sumOf { (_, text) ->
            FULL_PROJECT_SCAN.findAll(LessonsSourceScan.commentFree(text)).count()
        }
        assertTrue(
            "识别面异常：全仓只认出 $sweepSites 处「全项目索引全扫」（应 ≥ 2：HbmXmlEntityResolver / " +
                "XmlCompletionSymbols 的 legacy 回退通道）——识别规则退化时本判据会静默空转",
            sweepSites >= 2,
        )
        val violations = legacyMechanismSweepViolations(files)
        assertTrue(
            "L74：「全扫 + 吞取消」在未登记的函数里出现了（机制替换没覆盖到这条平行链）。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val ttl = singleSlotTtlFingerprintViolations(files)
        assertTrue(
            "L74：「全扫 + 单槽 TTL」/ `fileListTtlMs` 又出现了（多工程互相踢槽的老形态）。违规 ${ttl.size} 处：\n" +
                ttl.joinToString("\n"),
            ttl.isEmpty(),
        )
        val stale = staleLegacyExemptions(files)
        assertTrue("L74 豁免表腐烂：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    /**
     * 自证：老机制三件套同函数必被点名 / 只全扫不吞取消不误报 / 只吞取消不全扫不误报 /
     * 表达式体（`= runCatching {}.getOrElse {}`）同样覆盖 / 历史 TTL 字段名必被点名 / 豁免两道闸。
     */
    @Test
    fun `自证_全扫加吞取消必被点名而单一形态不误报`() {
        val legacy = """
            internal object SyntheticLegacy {
                fun sqlMapListing(project: Project): List<VirtualFile> = runCatching {
                    FileTypeIndex.getFiles(XmlFileType.INSTANCE, GlobalSearchScope.projectScope(project))
                        .filter { it.name == "sqlMap.xml" }
                }.getOrElse { emptyList() }
            }
        """.trimIndent()
        val bad = legacyMechanismSweepViolations(listOf("synthetic/Legacy.kt" to legacy), exemptions = emptyMap())
        assertEquals("表达式体形态（= runCatching{}.getOrElse{}）必须被点名：$bad", 1, bad.size)
        assertTrue("命中消息要指出函数名：$bad", bad[0].contains("sqlMapListing"))
        assertTrue(
            "历史 TTL 字段名必须被点名：${singleSlotTtlFingerprintViolations(listOf("synthetic/Legacy.kt" to """private var fileListTtlMs = 5000L"""))}",
            singleSlotTtlFingerprintViolations(
                listOf("synthetic/Legacy.kt" to "internal object X { private var fileListTtlMs = 5000L }"),
            ).size == 1,
        )

        // 只全扫、不吞取消（迁移后的合规形态：按文件指纹缓存 + 抛/记取消）→ 不报
        val migrated = """
            internal object SyntheticMigrated {
                fun candidates(project: Project): List<VirtualFile> =
                    FileTypeIndex.getFiles(XmlFileType.INSTANCE, GlobalSearchScope.projectScope(project))
                        .filter { it.extension == "xml" }
            }
        """.trimIndent()
        assertTrue(
            "只有全扫、没有吞取消不得误报：${legacyMechanismSweepViolations(listOf("synthetic/Migrated.kt" to migrated), exemptions = emptyMap())}",
            legacyMechanismSweepViolations(listOf("synthetic/Migrated.kt" to migrated), exemptions = emptyMap()).isEmpty(),
        )

        // 只吞取消、不全扫 → 不报（仓内几十处 runCatching{}.getOrDefault(emptyList()) 属正常兜底）
        val plain = """
            internal object SyntheticPlain {
                fun dataSources(project: Project) = runCatching { readAll(project) }.getOrDefault(emptyList())
            }
        """.trimIndent()
        assertTrue(
            "只有吞取消、没有全扫不得误报：${legacyMechanismSweepViolations(listOf("synthetic/Plain.kt" to plain), exemptions = emptyMap())}",
            legacyMechanismSweepViolations(listOf("synthetic/Plain.kt" to plain), exemptions = emptyMap()).isEmpty(),
        )

        // 全扫 + 单槽 TTL（判据②）→ 必须点名
        val ttlCombo = """
            internal object SyntheticSlot {
                private var fileTtlMs = 5000L
                fun scan(project: Project): List<VirtualFile> {
                    val cached = slot
                    if (cached != null && now() - cached.at < fileTtlMs) return cached.files
                    val files = FileTypeIndex.getFiles(XmlFileType.INSTANCE, scope(project))
                    slot = Slot(files, now())
                    return files
                }
            }
        """.trimIndent()
        assertTrue(
            "全扫 + 单槽 TTL 必须被点名：${singleSlotTtlFingerprintViolations(listOf("synthetic/Slot.kt" to ttlCombo))}",
            singleSlotTtlFingerprintViolations(listOf("synthetic/Slot.kt" to ttlCombo)).size == 1,
        )
    }

    /** 自证：豁免机制的两道机械闸（空理由必红、已迁移的豁免必红）。 */
    @Test
    fun `自证_既有老形态的豁免必须带理由且迁移后自动腐烂`() {
        val files = listOf(
            "synthetic/Legacy.kt" to """
                internal object SyntheticLegacy {
                    fun legacy(project: Project) = runCatching {
                        FileTypeIndex.getFiles(XmlFileType.INSTANCE, scope(project))
                    }.getOrElse { emptyList() }
                }
            """.trimIndent(),
            "synthetic/Migrated.kt" to """
                internal object SyntheticMigrated {
                    fun fresh(project: Project) = FileTypeIndex.getFiles(XmlFileType.INSTANCE, scope(project))
                }
            """.trimIndent(),
        )
        val reason = mapOf("synthetic/Legacy.kt" to "Registry 回退通道专用，下一版删除")
        assertTrue(
            "带理由的豁免应放行：${legacyMechanismSweepViolations(files, reason)}",
            legacyMechanismSweepViolations(files, reason).isEmpty(),
        )
        assertTrue(
            "带理由且仍在命中的豁免不算腐烂：${staleLegacyExemptions(files, reason)}",
            staleLegacyExemptions(files, reason).isEmpty(),
        )
        assertTrue(
            "空理由的豁免必须被点名：${staleLegacyExemptions(files, mapOf("synthetic/Legacy.kt" to " "))}",
            staleLegacyExemptions(files, mapOf("synthetic/Legacy.kt" to " ")).any { it.contains("没有写理由") },
        )
        assertTrue(
            "已迁移（不再命中）的豁免必须被点名要求删除：${staleLegacyExemptions(files, mapOf("synthetic/Migrated.kt" to "曾经是 legacy"))}",
            staleLegacyExemptions(files, mapOf("synthetic/Migrated.kt" to "曾经是 legacy"))
                .any { it.contains("已无") },
        )
    }

    private companion object {
        /** ① 全项目按文件类型全扫。 */
        val FULL_PROJECT_SCAN = Regex("""\b(?:FileTypeIndex\.getFiles|FilenameIndex\.getFilesByName)\s*\(""")

        /** ③ 把取消/异常吞成空清单。 */
        val SWALLOW_EMPTY = Regex("""getOrDefault\(\s*emptyList\(\)\s*\)|getOrElse\s*\{\s*emptyList\(\)\s*\}""")

        /** ② 单槽 TTL 新鲜度判定（字段名以 `TtlMs`/`ttlMs` 收尾即可，含 `cacheTtlMs` 这类）。 */
        val SINGLE_SLOT_TTL = Regex("""\b[\w]*[Tt]tlMs\b""")

        /** L74 事故里的历史字段名（单槽 TTL）。 */
        val LEGACY_TTL_FIELD = Regex("""\bfileListTtlMs\b""")

        /**
         * 既有老形态的豁免（派活口径：既有红不凑绿，登记基线 + 双向等值）。
         *
         * `ui/highlight/XmlCompletionSymbols.kt` 里两处 `legacy*` 实现自己写着「**Registry 回退通道专用**，
         * 下一版删除」——它们就是 L74 要求的「平行实现清单里被正式记账的那两笔」。守在这里的意义是：
         * ① 再多出第三处未登记的「全扫 + 吞取消」立刻红；② 这两处真删掉/迁移了，条目自动腐烂要求核销。
         */
        val LEGACY_PARALLEL_EXEMPTIONS: Map<String, String> = mapOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/highlight/XmlCompletionSymbols.kt" to
                "既有登记：legacyCrossFileSqlIds / legacyConfigPropertyKeys 是 Registry 回退通道专用的老扫描实现" +
                "（源码注释已写「下一版删除」），属 L74 平行实现清单里正式记账的两笔",
        )
    }
}
