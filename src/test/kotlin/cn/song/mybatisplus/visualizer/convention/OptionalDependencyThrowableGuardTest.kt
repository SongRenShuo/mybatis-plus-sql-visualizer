package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * **L7 守卫**：可选依赖的类加载边界上，兜底必须 `catch (…: Throwable)`——`catch (…: Exception)` 接不住
 * `NoClassDefFoundError`。
 *
 * ## 守什么
 *
 * 扫描面＝`src/main/kotlin` 里**真的引用了可选依赖包**的源文件（可选包清单从
 * `src/main/resources/META-INF/<plugin>-optional.xml` 的 `<depends …>插件 id</depends>` 反推，不手抄）。
 * 在这些文件里，一个「吞掉不抛」的 catch 只要**它的 try 体可能触发可选依赖类的加载**，就必须接
 * `Throwable`：
 *
 *  1. try 体**直接**引用可选依赖包里的符号（`SqlJoinDiagramProvider.isProviderRegistered()` 这类门面
 *     探测——Community 下这一行就是 `NoClassDefFoundError`）；
 *  2. try 体调用**同文件内的辅助函数**，而该函数体直接引用可选依赖包（门面 → 助手 的两级形态；
 *     真机事故正是两级：外层方法看起来干净，炸在里面那一层）。
 *
 * 不吞（catch 体里 `throw`）的 catch 不在此面：没接住 `Error` 不算问题，`Error` 照样往上走。
 *
 * ## 为什么钉这条（L7 证据）
 *
 * T-JRebelPremainCrash（`ee86967` 链，2026-10-22）：缺 `asm/Opcodes` 的 `NoClassDefFoundError` 三层
 * 兜底产物全在、仍 FATAL；**引用含 StackMapTable 帧、方法一次都没调也会炸**。教训的落地形态就是
 * 「逐类 try + 谓词失败计数」——但逐类 try 只有接住 `Throwable` 才算数：`LinkageError` 不是
 * `Exception` 子类，`catch (e: Exception)` 在类加载失败面前等于没有兜底，且失败现场只剩一条空栈
 * 日志（用户看到的是「功能没反应」）。仓内既有正例：`NativeJoinDiagramSupport.buildTabComponent`
 * 三个入口全是 `catch (t: Throwable)` + 降级返回 null，KDoc 明写「含 NoClassDefFoundError」。
 *
 * ## 不守什么（照 LESSON 原文的靶子，不扩大）
 *
 * 1. **不要求全仓 `catch (Exception)` 都改 `Throwable`**：仓内多数 `catch (Exception)` 是「这个文件解析
 *    失败 → 报错文案」这类**非类加载边界**的降级，与 L7 无关；一并禁掉就成了比规则更严
 *    （L126 口径：判据要贴生产契约）。
 * 2. **不判「有没有真的降级到自绘/兜底」**：本守卫只钉捕获面，降级形态由各功能自己的守卫管。
 * 3. **不覆盖反射式隔离**（`Class.forName` + `runCatching`，如 `ExecuteSqlSupport`）：`runCatching`
 *    本身就接 `Throwable`，另有 `BannedApiScanRuleTest` 的 fatal 透传规则管 Throwable 捕获块。
 * 4. **不判「可选实现类是否只被 optional 描述文件引用」**：那是 `DynamicEpComplianceGuardTest` 的面。
 */
class OptionalDependencyThrowableGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * @param files            `(显示路径, 涂白后源码)`。
     * @param optionalPackages 可选依赖包前缀（小写），来自 `META-INF/<plugin>-optional.xml`。
     */
    internal fun swallowedLinkageViolations(
        files: List<Pair<String, String>>,
        optionalPackages: List<String>,
    ): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (optionalPackages.none { it in code }) continue
            val fns = LessonsSourceScan.fnSites(code)
            // 同文件里的「会触达可选依赖类」的辅助函数（一级深度的落点）
            val linkageHelpers = fns
                .filter { fn -> optionalPackages.any { it in fn.body } && !fn.body.contains("catch") }
                .map { it.name }
                .toSet()
            for (fold in tryClauses(code)) {
                val caught = fold.caughtType.substringAfterLast('.')
                if (caught == "Throwable") continue
                if (RE_THROW.containsMatchIn(fold.catchBody)) continue
                val direct = optionalPackages.filter { it in fold.tryBody }
                val viaHelper = if (direct.isEmpty()) {
                    linkageHelpers.filter { helper ->
                        Regex("\\b" + Regex.escape(helper) + "\\s*[(.<]").containsMatchIn(fold.tryBody)
                    }
                } else {
                    emptyList()
                }
                if (direct.isEmpty() && viaHelper.isEmpty()) continue
                val line = LessonsSourceScan.lineOf(code, fold.catchStart)
                val why =
                    if (direct.isNotEmpty()) {
                        "try 体直接引用可选依赖包（${direct.joinToString("/")}）"
                    } else {
                        "try 体调用 ${viaHelper.joinToString("/")}，其体内引用可选依赖包"
                    }
                out += "$path:$line `catch (…: $caught)` 兜住了类加载边界（$why）——" +
                    "L7：可选插件缺席时抛的是 NoClassDefFoundError（LinkageError，不是 Exception），" +
                    "`catch ($caught)` 接不住它，功能以「没反应」的形式静默坏掉；必须 `catch (…: Throwable)`"
            }
        }
        return out
    }

    /** 正对照：可选依赖文件里 `catch (…: Throwable)` 的处数（证明扫描器看得见合法兜底）。 */
    internal fun throwableCatchCount(files: List<Pair<String, String>>, optionalPackages: List<String>): Int =
        files.sumOf { (_, code) ->
            if (optionalPackages.none { it in code }) 0
            else tryClauses(code).count { it.caughtType.substringAfterLast('.') == "Throwable" }
        }

    /** 扫描面自检：真的引用了可选依赖包的文件清单。 */
    internal fun optionalDependencyFiles(
        files: List<Pair<String, String>>,
        optionalPackages: List<String>,
    ): List<String> = files.filter { (_, code) -> optionalPackages.any { it in code } }.map { it.first }

    /**
     * 展开源码里的每个 `try`／`catch` 子句组（前向扫描：try 体配平后紧跟的 catch 序列）。
     *
     * 不用「从 catch 往回找 try」——那在嵌套 try / 连续 catch 上会把 try 体配到别人家的块上。
     */
    internal fun tryClauses(code: String): List<TryFold> {
        val out = ArrayList<TryFold>()
        for (m in RE_TRY.findAll(code)) {
            val body = LessonsSourceScan.braceBodyFrom(code, m.range.first) ?: continue
            var pos = body.last + 1
            while (true) {
                val p = skipWs(code, pos)
                if (!code.startsWith("catch", p)) break
                val open = code.indexOf('(', p)
                if (open < 0) break
                val closeParen = LessonsSourceScan.balanced(code, open, '(', ')')
                if (closeParen < 0) break
                val header = code.substring(open + 1, closeParen)
                val caughtType = header.substringAfter(':', "").trim().ifEmpty { header.trim() }
                val catchBody = LessonsSourceScan.braceBodyFrom(code, closeParen + 1) ?: break
                out += TryFold(
                    tryBody = code.substring(body.first, body.last + 1),
                    caughtType = caughtType,
                    catchBody = code.substring(catchBody.first, catchBody.last + 1),
                    catchStart = p,
                )
                pos = catchBody.last + 1
            }
        }
        return out
    }

    private fun skipWs(code: String, from: Int): Int {
        var i = from
        while (i < code.length && code[i].isWhitespace()) i++
        return i
    }

    /** 一处捕获：try 体 / 捕获类型 / catch 体 / catch 起点（报行号用）。 */
    internal data class TryFold(
        val tryBody: String,
        val caughtType: String,
        val catchBody: String,
        val catchStart: Int,
    )

    @Test
    fun `可选依赖边界上的兜底必须捕获Throwable`() {
        val packages = optionalPackagesFromDescriptors()
        assertTrue(
            "可选依赖包清单为空（从 META-INF/<plugin>-optional.xml 反推失败）——清单空了这条守卫整体空转",
            packages.size >= 4,
        )
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val surface = optionalDependencyFiles(files, packages)
        assertTrue(
            "扫描面异常：只认出 ${surface.size} 个引用可选依赖包的文件（应 ≥ 20）——面塌了就整体空转",
            surface.size >= 20,
        )
        // 正对照（L14 口径）：合法的 `catch (…: Throwable)` 兜底必须数得到，否则「零违规」不是证据
        val legal = throwableCatchCount(files, packages)
        assertTrue(
            "正对照失败：可选依赖文件里 `catch (…: Throwable)` 只数到 $legal 处（应 ≥ 3）——扫描器失准",
            legal >= 3,
        )
        val violations = swallowedLinkageViolations(files, packages)
        assertTrue(
            "L7：类加载边界上的兜底用了非 Throwable 的 catch（可选插件缺席时抛 NoClassDefFoundError，" +
                "那是 LinkageError 不是 Exception，接不住）。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：直接触达必红；门面→助手两级必红；Throwable 兜底与 rethrow 不误报。 */
    @Test
    fun `自证_类加载边界用Exception兜底必被点名而Throwable与rethrow不误报`() {
        val packages = listOf("com.intellij.diagram")
        // 样本必须落在判据的**准入面**上：扫描面是「真的引用了可选依赖包」的文件（包前缀来自
        // optional.xml），故 try 体里要出现包全名，而不是插件自己的门面类名（`SqlJoinDiagramProvider`
        // 不含包前缀，整文件会被准入过滤掉 → 判定内核根本没被喂到样本）。
        val direct = """
            internal object SyntheticDirect {
                fun build(): Any? = try {
                    com.intellij.diagram.DiagramProviderManager.isProviderRegistered()
                } catch (e: Exception) {
                    null
                }
            }
        """.trimIndent()
        val directHits = swallowedLinkageViolations(
            listOf("synthetic/Direct.kt" to LessonsSourceScan.codeOnly(direct)), packages,
        )
        assertEquals("直接触达可选依赖包的 Exception 兜底必须点名（实际 $directHits）", 1, directHits.size)
        // 行号指向 `catch` 子句（不是 try 体首行）：报错位置要落在「兜错了类型」那一行上
        assertTrue("命中要指行号与原因：$directHits", directHits[0].startsWith("synthetic/Direct.kt:4") &&
            directHits[0].contains("com.intellij.diagram"))

        val twoLevel = """
            internal object SyntheticFacade {
                private fun probe(): Boolean = com.intellij.diagram.DiagramProviderManager.isAvailable()
                fun build(): Any? = try {
                    probe()
                } catch (e: RuntimeException) {
                    null
                }
            }
        """.trimIndent()
        val twoLevelHits = swallowedLinkageViolations(
            listOf("synthetic/Facade.kt" to LessonsSourceScan.codeOnly(twoLevel)), packages,
        )
        assertEquals("门面→助手两级形态必须点名（实际 $twoLevelHits）", 1, twoLevelHits.size)
        assertTrue("命中要说明经由哪个助手触达：$twoLevelHits", twoLevelHits[0].contains("probe"))

        val conforming = """
            internal object SyntheticGood {
                fun build(): Any? = try {
                    com.intellij.diagram.DiagramProviderManager.isAvailable()
                } catch (t: Throwable) {
                    null
                }
                fun parse(): Any? = try {
                    com.intellij.diagram.DiagramProviderManager.isAvailable()
                } catch (e: Exception) {
                    throw IllegalStateException(e)
                }
                fun local(): Int = try { 1 } catch (e: Exception) { 0 }
            }
        """.trimIndent()
        val conformingHits = swallowedLinkageViolations(
            listOf("synthetic/Good.kt" to LessonsSourceScan.codeOnly(conforming)), packages,
        )
        assertTrue(
            "Throwable 兜底 / rethrow / 不触达可选包的三段都不得误报：$conformingHits",
            conformingHits.isEmpty(),
        )
        assertEquals(
            "正对照必须数得到那一处 Throwable 兜底",
            1,
            throwableCatchCount(listOf("synthetic/Good.kt" to LessonsSourceScan.codeOnly(conforming)), packages),
        )
        assertEquals(
            "扫描面准入：引用了可选依赖包的文件才进面（未引用者不进）",
            listOf("synthetic/Good.kt"),
            optionalDependencyFiles(
                listOf(
                    "synthetic/Good.kt" to LessonsSourceScan.codeOnly(conforming),
                    "synthetic/Plain.kt" to LessonsSourceScan.codeOnly("internal fun f(): Int = 1"),
                ),
                packages,
            ).filter { it.startsWith("synthetic/") },
        )
    }

    /**
     * 可选依赖包清单：主 `plugin.xml` 里 `<depends optional="true" config-file="*-optional.xml">id</depends>`
     * 的 id 小写形态（＝包前缀）。
     *
     * 不手抄硬编码：新增一个可选依赖只改描述文件，清单自动跟上（漏改的代价是守卫静默少扫一个包）。
     * 同时校验 `config-file` 真的存在于 `META-INF/`——描述文件名打错时依赖是**无条件**缺席判定失败，
     * 那条 `depends` 不但没隔离作用，还会让下面的包清单少一项。
     */
    internal fun optionalPackagesFromDescriptors(): List<String> {
        val metaInf = File(LessonsSourceScan.repoRoot(), "src/main/resources/META-INF")
        val mainXml = File(metaInf, "plugin.xml")
        check(mainXml.isFile) { "主描述文件不存在：$mainXml" }
        val ids = RE_OPTIONAL_DEPENDS.findAll(mainXml.readText()).map { m ->
            val configFile = m.groupValues[1].trim()
            val pluginId = m.groupValues[2].trim()
            check(File(metaInf, configFile).isFile) {
                "plugin.xml 声明了可选依赖 $pluginId 的 config-file=$configFile，但 META-INF 里没有该文件"
            }
            pluginId.lowercase()
        }.toList()
        return ids.distinct().filter { it.isNotEmpty() }
    }

    private companion object {
        /** `catch (e: Throwable) { throw … }` 这类不吞的兜底（`throw` 出现在 catch 体里）。 */
        val RE_THROW = Regex("""\bthrow\b""")

        /** `try` 关键字（后面紧跟 `{`；`try (…)` 形态在 Kotlin 里不存在）。 */
        val RE_TRY = Regex("""\btry\b""")

        /** `<depends optional="true" config-file="x-optional.xml">com.intellij.database</depends>`（属性顺序不敏感）。 */
        val RE_OPTIONAL_DEPENDS = Regex(
            """<depends\b(?=[^>]*\boptional="true")[^>]*\bconfig-file="([^"]+)"[^>]*>\s*([A-Za-z0-9_.\-]+)\s*</depends>""",
        )
    }
}
