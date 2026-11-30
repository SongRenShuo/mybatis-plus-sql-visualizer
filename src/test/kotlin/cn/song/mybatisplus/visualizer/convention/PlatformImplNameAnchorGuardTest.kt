package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L31 守卫**：平台实现类名只允许出现在**候选链声明文件**里。
 *
 * ## 守什么（L31 原文的机器化口径）
 *
 * L31：探「平台有没有某能力」不许锚实现类名——类名/包名/module 属内部结构，会随版本搬走；实现类 FQN
 * 只能出现在**候选链**里并保留旧形态。真机（T-McpSettingsJump，2026-11-11 / `263.7307.200`）：平台把
 * MCP 设置页搬进新 content module 并换包名，写死的旧 FQN 在整安装零命中 ⇒ 设置页跳转被误报成
 * 「IDEA 版本不够」，而页面 id 与插件 id 一字未变。
 *
 * 可扫形态（两条判据合起来才有意义）：
 *
 * 1. **候选链声明**（[platformImplChainSites]）：`val X = listOf("…", "…")` / `setOf(…)` 形态，且每一项都是
 *    **平台实现类 FQN**（`com.intellij` / `org.jetbrains` / `com.jetbrains` 起头，末段是类名）。这类声明
 *    就是「实现类名被允许存在的地方」——仓内现有 4 处（RCM 双包名、console Filter 双形态、
 *    attach 助手类清单、MCP 设置页 Configurable 新旧两形态）。
 *  2. **点外写字面量**（[strayPlatformImplNameViolations]）：判据只看**字符串字面量**出现，不看 import
 *     与静态调用——`import com.intellij.execution.filters.Filter` 是编译期契约（平台搬动时编译就红），
 *     与 L31 的「运行期单点探测」正好相反；只有「把 FQN 当字符串再 `Class.forName`」才会在搬家后静默
 *     落空。故涂白**注释但保留字符串**（[LessonsSourceScan.commentFree]）后，只在
 *     [STRING_LITERAL] 的字面量内容里按 FQN 精确匹配（2026-11-30 对齐：此前在整段代码里搜 FQN，
 *     把 `log/SqlConsoleBridgeFilterProvider.kt:4` 的 `import …filters.Filter` 判成违规——那是**判据
 *     比它自己声明的面更宽**，不是真实违规；import 行无论怎么写都不会「静默落空」，登记成基线则永远
 *     无法核销。自证用例里钉住「同一 FQN 出现在 import 与类型位置不报、出现在字面量必报」）。
 *
 * ## 不守什么
 *
 * 1. **不判「候选链顺序」（新形态在前）**、不判「页面 id 与插件描述一致」——这两条已由
 *    `mcp/McpSettingsNavigationTest` 就 MCP 那一份钉住；本类管的是**全仓所有**候选链，不重复它。
 * 2. **不认非平台类的候选链**：`NON_DB_RECEIVER_FQNS`、`NAMED_QUERY_FQNS` 这类业务/框架类型清单不在
 *    判据内（首段不是 `com.intellij`/`org.jetbrains`）。放宽它们只会把「业务 FQN 清单」误判成违规。
 * 3. **不判「候选链落空时不许提示版本不够」**：文案层规则，源码扫描认不出「这句话该不该说」。
 *
 * ## 豁免（[STRAY_IMPL_ANCHOR_EXEMPTIONS]）
 *
 * `路径#FQN → 理由`。两道机械闸：理由不得为空、豁免项必须**仍在命中**（改了之后条目自动腐烂 → 红）。
 * 当前只有一条既有违规（`RunConfigurationProcessListener` 单点探 RCM 的 `.ui` 形态，见该条理由）。
 */
class PlatformImplNameAnchorGuardTest {

    /**
     * 判定内核①：候选链声明点全集，元素形如 `路径:行号 标识符 -> FQN1, FQN2`。
     *
     * 单列成核是为了让主用例与自证用例共用同一实现，并且给主用例一条「扫描面不得空」的下限：
     * 识别规则一旦退化成认不出任何候选链，违规集合会**静默变空**（空绿），而下限会当场炸红。
     */
    internal fun platformImplChainSites(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            for (m in CHAIN_DECL.findAll(code)) {
                val ident = m.groupValues[1]
                val openParen = code.indexOf('(', m.range.first)
                if (openParen < 0) continue
                val args = LessonsSourceScan.callArgs(code, openParen)
                val fqns = STRING_LITERAL.findAll(args).map { it.groupValues[1] }
                    .filter { PLATFORM_IMPL_FQN.matches(it) }
                    .toList()
                if (fqns.isEmpty()) continue
                out += "${path}:${LessonsSourceScan.lineOf(code, m.range.first)} $ident -> ${fqns.joinToString(", ")}"
            }
        }
        return out
    }

    /**
     * 判定内核②：违规点集合——候选链里登记的平台实现类名，被**别的文件**当字符串字面量又写了一遍。
     *
     * 消息里带上声明文件，是为了让人直接看出「这一份才是允许的、你新写的那份该删」。
     */
    internal fun strayPlatformImplNameViolations(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = STRAY_IMPL_ANCHOR_EXEMPTIONS,
    ): List<String> {
        val chainIndex = ArrayList<Triple<String, String, String>>() // declPath, ident, fqn
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            for (m in CHAIN_DECL.findAll(code)) {
                val openParen = code.indexOf('(', m.range.first)
                if (openParen < 0) continue
                val args = LessonsSourceScan.callArgs(code, openParen)
                STRING_LITERAL.findAll(args).map { it.groupValues[1] }
                    .filter { PLATFORM_IMPL_FQN.matches(it) }
                    .forEach { chainIndex += Triple(path, m.groupValues[1], it) }
            }
        }
        val out = ArrayList<String>()
        for ((declPath, ident, fqn) in chainIndex) {
            for ((path, text) in files) {
                if (path == declPath) continue
                if (exemptions.containsKey("$path#$fqn")) continue
                val code = LessonsSourceScan.commentFree(text)
                // 只在**字符串字面量**里找（类头判据第 2 条的逐字口径）：`import com.intellij…Filter`
                // 与静态引用是编译期契约，平台搬走时编译就红，不存在「运行期静默落空」这种失败形态。
                // 用夹具的线性扫描而不是正则：`"((?:[^"\\]|\\.)*)"` 在整文件上会灾难性回溯（栈打爆）。
                for ((literalAt, literal) in LessonsSourceScan.stringLiterals(code)) {
                    if (!literal.contains(fqn)) continue
                    out += "$path:${LessonsSourceScan.lineOf(code, literalAt)} 平台实现类名 `$fqn` 写在了" +
                        "候选链声明文件 $declPath（$ident）之外——平台搬走该类时这里会静默落空，改用该候选链" +
                        "（或按 L31 改探对外契约：EP 名 / 页面 id / 插件 id）"
                }
            }
        }
        return out
    }

    /** 豁免反腐烂：空理由、或该 `路径#FQN` 已不再命中（=违规已修）都要点名。 */
    internal fun staleAnchorExemptions(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = STRAY_IMPL_ANCHOR_EXEMPTIONS,
    ): List<String> {
        val out = ArrayList<String>()
        for ((key, reason) in exemptions) {
            if (reason.isBlank()) {
                out += "$key 的豁免没有写理由——豁免必须说明「为什么这里的实现类名不会随平台搬动而失配」"
            }
            val path = key.substringBeforeLast('#')
            val fqn = key.substringAfterLast('#', "")
            val hit = files.firstOrNull { it.first == path }
                ?.let { LessonsSourceScan.commentFree(it.second).contains(fqn) } ?: false
            if (!hit) {
                out += "$key 已登记豁免，但该文件里已无 `$fqn`——违规已修，删掉这条豁免"
            }
        }
        return out
    }

    @Test
    fun `平台实现类名只允许出现在候选链声明文件里`() {
        // 判据靶子是**字符串字面量里的 FQN**，故必须用「保留字符串」的扫描面：涂白版会把 FQN 一起吃掉。
        val files = LessonsSourceScan.mainTextsKeepingStrings()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿，不是合规证据",
            files.size >= 400,
        )
        val chains = platformImplChainSites(files)
        assertTrue(
            "候选链识别面异常：只认出 ${chains.size} 条候选链（应 ≥ 3：RCM 双包名 / console Filter 双形态 / " +
                "attach 助手类 / MCP 设置页）。识别规则退化时违规集合会静默变空：\n" +
                chains.joinToString("\n"),
            chains.size >= 3,
        )
        val violations = strayPlatformImplNameViolations(files)
        assertTrue(
            "L31：平台实现类名被写在候选链声明文件之外（平台一次搬家就会静默落空，而用户看到的是" +
                "「版本不够」）。违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val stale = staleAnchorExemptions(files)
        assertTrue("L31 豁免表腐烂：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    /**
     * 自证：候选链被认出来 / 链外写同一个 FQN 必被点名 / import 与静态引用不误报 / 业务 FQN 清单不进面 /
     * 注释里提及不误报 / 豁免两道机械闸各必红。
     */
    @Test
    fun `自证_候选链识别与链外写字面量必被点名`() {
        val chainFile = """
            internal val SETTINGS_CLASSES = listOf(
                "com.intellij.mcpserver.frontend.settings.McpServerSettingsConfigurable",
                "com.intellij.mcpserver.settings.McpServerSettingsConfigurable",
            )
        """.trimIndent()
        val chainSites = platformImplChainSites(listOf("synthetic/Chain.kt" to chainFile))
        assertEquals("两条平台实现类名的候选链必须被认出：$chainSites", 1, chainSites.size)
        assertTrue("候选链要报出标识符与两个 FQN：$chainSites", chainSites[0].contains("SETTINGS_CLASSES"))
        assertTrue(
            "候选链要报出旧形态（老形态必须留在链里）：$chainSites",
            chainSites[0].contains("com.intellij.mcpserver.settings.McpServerSettingsConfigurable"),
        )

        val stray = """
            internal object SyntheticBridge {
                fun open(loader: ClassLoader) =
                    Class.forName("com.intellij.mcpserver.settings.McpServerSettingsConfigurable", false, loader)
            }
        """.trimIndent()
        val bad = strayPlatformImplNameViolations(
            listOf("synthetic/Chain.kt" to chainFile, "synthetic/Stray.kt" to stray),
            exemptions = emptyMap(),
        )
        assertEquals("链外再写一遍同一 FQN 必须被点名：$bad", 1, bad.size)
        assertTrue("命中消息要指出行号：$bad", bad[0].startsWith("synthetic/Stray.kt:3"))

        // import / 静态引用走编译期契约，平台搬家时编译就红——不是 L31 的失败形态，不得点名。
        val importing = """
            import com.intellij.execution.filters.Filter
            internal class SyntheticFilter : Filter { override fun applyFilter(info: Any) = null }
        """.trimIndent()
        val good = strayPlatformImplNameViolations(
            listOf("synthetic/Chain.kt" to chainFile, "synthetic/Import.kt" to importing),
            exemptions = emptyMap(),
        )
        assertTrue("import 与静态引用不得误报：$good", good.isEmpty())

        // 同一 FQN 的三种落笔：import / 类型位置（编译期契约，不报）vs 字面量（运行期探测，必报）。
        val filterChain = """
            internal val FILTER_IFACE_CANDIDATES = listOf("com.intellij.execution.filters.Filter")
        """.trimIndent()
        val importOfChainFqn = """
            import com.intellij.execution.filters.Filter
            internal class SyntheticBridge : Filter { override fun applyFilter(info: Any) = null }
        """.trimIndent()
        val literalOfChainFqn = """
            internal object SyntheticProbe {
                fun load(loader: ClassLoader) = Class.forName("com.intellij.execution.filters.Filter", false, loader)
            }
        """.trimIndent()
        assertTrue(
            "同一 FQN 出现在 import 与类型位置不得误报（编译期契约，平台搬家时编译就红）：" +
                strayPlatformImplNameViolations(
                    listOf(
                        "synthetic/Chain.kt" to filterChain,
                        "synthetic/Import.kt" to importOfChainFqn,
                    ),
                    exemptions = emptyMap(),
                ),
            strayPlatformImplNameViolations(
                listOf("synthetic/Chain.kt" to filterChain, "synthetic/Import.kt" to importOfChainFqn),
                exemptions = emptyMap(),
            ).isEmpty(),
        )
        val literalHits = strayPlatformImplNameViolations(
            listOf("synthetic/Chain.kt" to filterChain, "synthetic/Probe.kt" to literalOfChainFqn),
            exemptions = emptyMap(),
        )
        assertEquals("同一 FQN 写成字面量（运行期探测）必须被点名：$literalHits", 1, literalHits.size)
        assertTrue("命中要指行号：$literalHits", literalHits[0].startsWith("synthetic/Probe.kt:2"))

        // 业务/框架类型清单不是「平台实现类名」，不进面。
        val businessChain = """
            internal val NON_DB_RECEIVER_FQNS: Set<String> = setOf(
                "com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor",
                "com.baomidou.mybatisplus.core.conditions.AbstractWrapper",
            )
        """.trimIndent()
        assertTrue(
            "业务 FQN 清单不得被当成平台候选链：${platformImplChainSites(listOf("synthetic/Biz.kt" to businessChain))}",
            platformImplChainSites(listOf("synthetic/Biz.kt" to businessChain)).isEmpty(),
        )

        // KDoc 里讲解「263 把包名改成 xx」是好事，不能把解释判成违规。
        val documented = """
            /** 平台 263 把设置页换到 com.intellij.mcpserver.settings.McpServerSettingsConfigurable 之外。 */
            internal object SyntheticDoc
        """.trimIndent()
        assertTrue(
            "注释里提及实现类名不得误报：${strayPlatformImplNameViolations(listOf("synthetic/Chain.kt" to chainFile, "synthetic/Doc.kt" to documented), exemptions = emptyMap())}",
            strayPlatformImplNameViolations(
                listOf("synthetic/Chain.kt" to chainFile, "synthetic/Doc.kt" to documented),
                exemptions = emptyMap(),
            ).isEmpty(),
        )
    }

    /** 自证：豁免机制的两道机械闸（空理由必红、已修掉的豁免必红）。 */
    @Test
    fun `自证_豁免必须带理由且失效豁免被点名`() {
        val files = listOf(
            "synthetic/Chain.kt" to """
                internal val SETTINGS_CLASSES = listOf("com.intellij.mcpserver.settings.McpServerSettingsConfigurable")
            """.trimIndent(),
            "synthetic/Stray.kt" to """
                internal const val FQN = "com.intellij.mcpserver.settings.McpServerSettingsConfigurable"
            """.trimIndent(),
        )
        val reason = mapOf(
            "synthetic/Stray.kt#com.intellij.mcpserver.settings.McpServerSettingsConfigurable" to
                "该处是字节码常量池探测，不读候选链",
        )
        assertTrue(
            "带理由的豁免应放行：${strayPlatformImplNameViolations(files, reason)}",
            strayPlatformImplNameViolations(files, reason).isEmpty(),
        )
        assertTrue(
            "带理由且仍在命中的豁免不算腐烂：${staleAnchorExemptions(files, reason)}",
            staleAnchorExemptions(files, reason).isEmpty(),
        )
        val blank = mapOf("synthetic/Stray.kt#com.intellij.mcpserver.settings.McpServerSettingsConfigurable" to "  ")
        assertTrue(
            "空理由的豁免必须被点名：${staleAnchorExemptions(files, blank)}",
            staleAnchorExemptions(files, blank).any { it.contains("没有写理由") },
        )
        val fixed = mapOf("synthetic/Clean.kt#com.intellij.mcpserver.settings.McpServerSettingsConfigurable" to "曾经违规")
        assertTrue(
            "豁免指向的文件已无命中时必须点名（否则条目永久腐烂）：${staleAnchorExemptions(files, fixed)}",
            staleAnchorExemptions(files, fixed).any { it.contains("已无") },
        )
    }

    private companion object {
        /** 候选链声明：`[private|internal] val X[: Type] = listOf(…)`（也收 `setOf`/`sortedSetOf`）。 */
        val CHAIN_DECL = Regex(
            """\b([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*[^=\n]+?)?\s*=\s*(?:listOf|setOf|sortedSetOf|mutableListOf)\s*\(""",
        )

        /** 字符串字面量内容（`commentFree` 保留了引号与转义，故这里要吃掉 `\x`）。 */
        val STRING_LITERAL = Regex("""\"((?:[^\"\\]|\\.)*)\"""")

        /**
         * 平台实现类 FQN：三段以上、包段小写起、末段大写起（可带 `\$Inner` 嵌套类）。
         *
         * 刻意不认 `com.intellij.` 这类**前缀**条目（`ErrorFingerprint.PLATFORM_FRAME_PREFIXES` 就是
         * 前缀清单，不是实现类名）；也不认业务 FQN 清单（首段不是平台命名空间）。
         */
        val PLATFORM_IMPL_FQN = Regex(
            """(?:com\.intellij|org\.jetbrains|com\.jetbrains)\.[a-z][\w]*(?:\.[a-z][\w]*)*\.[A-Z]\w*(?:\\?\$[\w$]+)*""",
        )

        /**
         * 豁免白名单：`路径#FQN → 理由`。
         *
         * 落地时刻真实树有 **1 处既有违规**（L31 派活口径：既有红不凑绿、如实登记）：
         * `log/RunConfigurationProcessListener.kt` 的「补扫在跑进程」路径自己写了一份
         * `Class.forName("com.intellij.execution.ui.RunContentManager")`——只探 `.ui` 一种包名，
         * 而 `SqlLogConsoleBridge.RCM_CLASS_CANDIDATES` 明确记着 243/253 在 `com.intellij.execution` 包、
         * 2026.2 才移到 `execution.ui`。建议另立缺陷改成复用候选链；本守卫先把「再出现第三处」变成红灯。
         */
        val STRAY_IMPL_ANCHOR_EXEMPTIONS: Map<String, String> = mapOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/log/RunConfigurationProcessListener.kt" +
                "#com.intellij.execution.ui.RunContentManager" to
                "既有违规（登记基线）：在跑进程补扫路径的单点探测，未复用 " +
                "SqlLogConsoleBridge.RCM_CLASS_CANDIDATES；属兜底路径，平台只搬回旧包名才会失配。" +
                "修法建议：改为遍历该候选链（另立缺陷），修完删本条目",
        )
    }
}
