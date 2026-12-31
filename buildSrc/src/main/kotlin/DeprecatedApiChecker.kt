package mpv.verification

import org.gradle.api.GradleException
import org.gradle.api.logging.Logger
import java.io.File

/**
 * T-VerifierDeprecation（2026-12-31）：弃用 API 用量的门禁判定。
 *
 * 独立 .kt 文件而非 gradle.kts 顶层函数的原因与 [MarketVerdictChecker] 相同：doLast lambda 引用
 * 脚本顶层函数会触发配置缓存「cannot serialize Gradle script object references」。
 *
 * ## 为什么需要这道判定
 *
 * 2026-12-31 实测：`2026.12.30` 版本在 Marketplace 拿到三条 **Warnings**（2026.2.7 / 2026.2.1 /
 * 2026.1.5.3 各报 `Compatible. 2 usages of deprecated API`），而当时的三个门禁**全都看不见**：
 *   1. `verifyPlugin` 的 `DEPRECATED_API_USAGES` 已在 `mpv-verification.gradle.kts` 移出失败集
 *      （2026-10-24 T-CiRelease，理由是当时基线 243 有 40~123 处存量）；
 *   2. `verifyGate` 判的是「verdict 是否以 `Compatible` 开头」，而 `Compatible. 2 usages of
 *      deprecated API` 前缀正是 `Compatible` ⇒ 直接放行；
 *   3. `verifyMarketplace` 的 [checkMarketplaceVerdicts] 只判问题块基线与 `internal API` 计数，
 *      deprecated 不在判据里。
 *
 * 本文件补的是第 2 条。取材比读 verdict 文本更硬：verifier 每目标写的
 * `deprecated-usages.txt`（一行一条，行数＝项数），不依赖摘要句的措辞（`1 usage` / `2 usages`
 * 单复数、句末标点都可能演进）。
 *
 * ## 白名单的语义（唯一放行口）
 *
 * 「跨版本无替代 API」在本仓是**真实存在**的（`ReadAction.compute(ThrowableComputable)`：
 * 243 有且未弃用、262 起弃用、替代品 `computeBlocking` 在 243 不存在；`JBHtmlEditorKit(boolean)`
 * 262 已移除；`DaemonCodeAnalyzer.restart(PsiFile, Object)` 仅 253+），这类调用点靠
 * `@Suppress("DEPRECATION")` + 封装收口，**无法从字节码层消除**，verifier 照报。
 *
 * 因此白名单只应放行这一类，且每条必须写明「为什么没有替代」。格式与
 * [checkMarketplaceVerdicts] 的基线文件一致（注释行以 `#` 开头；`目标<TAB>正则`）：
 *
 * ```
 * # 目标用 IU- 前缀的 IDE 目录名，或 `*` 表示全部目标
 * *\tReadAction\.compute.*为 243 唯一可用重载
 * ```
 *
 * 判定语义：
 *   - 逐目标读 `deprecated-usages.txt`，每行必须命中该目标（或 `*`）的白名单规则；
 *   - 任何未命中的行 → 失败并逐条点名（含目标与原文，便于直接定位到类/方法）；
 *   - 白名单条目一条都没被用到 → 打 WARN（提示可能已修复，该删就删——反腐烂）。
 *
 * 与「弃用数必须为 0」的区别：白名单为空时行为等价于「必须为 0」，但保留了给跨版本矛盾
 * API 留口子的能力，不必为了一个 `ReadAction.compute` 就把整道门禁关掉。
 */
fun checkDeprecatedApiUsages(
    reportsDir: File,
    allowlistFile: File,
    logger: Logger,
) {
    if (!reportsDir.isDirectory) {
        throw GradleException("弃用 API 判定：报告目录不存在 $reportsDir（先跑一次 verifyGate）")
    }

    data class Rule(val target: String, val regex: Regex)

    val rules = if (allowlistFile.isFile) {
        allowlistFile.readLines().mapIndexedNotNull { idx, line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@mapIndexedNotNull null
            val sep = t.indexOf('\t')
            if (sep <= 0) {
                throw GradleException(
                    "弃用 API 白名单格式错误（应为「目标<TAB>正则」）：$allowlistFile 第 ${idx + 1} 行",
                )
            }
            Rule(t.take(sep).trim(), Regex(t.substring(sep + 1).trim()))
        }
    } else {
        emptyList()
    }
    val usedRules = mutableSetOf<Int>()

    // deprecated-usages.txt 落点：<reportsDir>/<目标 IDE 目录名>/plugins/<pluginId>/<版本>/deprecated-usages.txt
    val files = reportsDir.walkTopDown()
        .filter { it.name == "deprecated-usages.txt" }
        .sortedBy { it.path }
        .toList()

    val failures = mutableListOf<String>()
    var totalUsages = 0

    files.forEach { f ->
        // 目标名 = 相对 reportsDir 的首段（IU-243.28141.41 这类 IDE 目录名）。
        // Windows 下 relativize().toString() 用反斜杠分隔，必须按 File.separator 切。
        val rel = reportsDir.toPath().relativize(f.toPath()).toString()
        val target = rel.substringBefore(File.separator)
        val lines = f.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        totalUsages += lines.size
        logger.lifecycle("deprecatedApiUsages [$target] ${lines.size} 处")
        lines.forEach { usage ->
            val hit = rules.indexOfFirst { r ->
                (r.target == "*" || target.contains(r.target)) && r.regex.containsMatchIn(usage)
            }
            if (hit >= 0) {
                usedRules += hit
                logger.lifecycle("deprecatedApiUsages [$target] 白名单放行：$usage")
            } else {
                failures += "$target: $usage"
            }
        }
    }

    if (failures.isNotEmpty()) {
        throw GradleException(
            "弃用 API 用量超过白名单（Marketplace 会判 Warnings，平台后续版本移除即变 Problems）：\n" +
                failures.joinToString("\n") { "  - $it" } +
                "\n修法二选一：① 换用未弃用 API（跨版本矛盾时走 util/ReadActionCompat.kt 这类封装）；" +
                "② 确无跨版本替代 → 在 $allowlistFile 登记并写明「为什么没有替代」。",
        )
    }

    val unused = rules.indices.filter { it !in usedRules }
    if (unused.isNotEmpty()) {
        logger.warn(
            "deprecatedApiUsages：白名单有 ${unused.size} 条本次未命中（可能已修复，请核对后删除）：" +
                unused.joinToString(", ") { "#${it + 1} ${rules[it].target} ${rules[it].regex.pattern}" },
        )
    }
    logger.lifecycle(
        "deprecatedApiUsages 判定通过：$totalUsages 处弃用（白名单 ${rules.size} 条，命中 ${usedRules.size} 条）",
    )
}
