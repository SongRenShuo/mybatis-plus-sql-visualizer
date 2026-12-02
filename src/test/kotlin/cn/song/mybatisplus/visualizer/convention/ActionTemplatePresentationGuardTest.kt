package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L69 守卫**：镜像动作模板呈现只能走平台 `copyFrom`，禁直写 `setEnabled` / `setVisible`。
 *
 * ## 守什么
 *
 * 扫描面＝声明了 `*Action` 类（类名以 `Action` 结尾）的源文件；在这个面里，`templatePresentation`
 * 上的 **enabled / visible** 两个呈现位不得直写：
 *
 *  - 方法语法：`templatePresentation.setEnabled(…)` / `templatePresentation.setVisible(…)`
 *  - 属性语法：`templatePresentation.isEnabled = …` / `templatePresentation.isVisible = …`
 *
 * 243 平台（`app-client.jar` 字节码实证）的 `Presentation.setEnabled` / `setVisible` 开头就
 * `assertNotTemplatePresentation`：查 `myFlags & 4096`（TEMPLATE 位）后 `warnInProduction` 带全栈。
 * 真机（IU-2024.3.7.1）每轮 `update` 两条 `WARN - Presentation - Template presentations must not be used
 * directly`，累计 40 条，栈落在 `ChooseDataSourceTakeoverGroup.update` 的 265/266 行；263 有升级为
 * error 的风险。合规通道是平台自家的 `Presentation.copyFrom(Presentation)`——私有实现直接
 * `BitUtil.set(myFlags, …)` 写位、不经断言，且补发属性变化事件（手写镜像反而没发）。
 *
 * ## 不守什么（照 LESSONS 原文的靶子，不扩大）
 *
 * 1. **`setText` / `setIcon` / `text =` / `icon =` / `setPerformGroup` 不在此面**——L69 原文明确
 *    「这三个不带断言，构造期直写无碍」。把它们一起禁掉就成了「比规则更严」，只会逼人加豁免。
 * 2. **不认别名**：`val p = templatePresentation; p.setEnabled(…)` 这类先赋给局部变量的写法不在面内
 *    （仓内零实例；真要绕，反射也绕得过，源码扫描到此为止）。
 * 3. **不判「有没有真的 copyFrom」**：本守卫只钉「不许直写」，不强制某个类必须调 `copyFrom`——
 *    一个动作若根本不需要镜像呈现（只有静态文案），强迫它 `copyFrom` 是错的。
 * 4. **不覆盖非 `*Action` 类**：接管组（`*Group`）等形态由 `TakeoverUpdateThreadGuardTest` 的
 *    禁令牌另管；本条只按 L69 派活单的 `*Action` 面写。
 */
class ActionTemplatePresentationGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * @param files `(显示路径, 涂白后源码)`。
     */
    internal fun templateWriteViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (!isActionFile(path, code)) continue
            for (m in TEMPLATE_WRITE.findAll(code)) {
                val line = LessonsSourceScan.lineOf(code, m.range.first)
                val how = if (m.groupValues[1].startsWith("set")) "方法语法 `${m.value}`" else "属性语法 `${m.value}`"
                out += "$path:$line 在 *Action 类里用$how 直写模板呈现——" +
                    "243 平台 `assertNotTemplatePresentation` 会每条 update 打两条 WARN（263 有升级为 error 的风险）；" +
                    "镜像必须走 `templatePresentation.copyFrom(e.presentation)`"
            }
        }
        return out
    }

    /** 扫描面准入：文件名以 `Action.kt` 结尾，或文件里声明了类名以 `Action` 结尾的类/对象。 */
    internal fun isActionFile(path: String, code: String): Boolean =
        path.substringAfterLast('/').endsWith("Action.kt") || ACTION_DECL.containsMatchIn(code)

    /** 扫描面自检用：真实的 `*Action` 文件清单（防空扫描面空绿）。 */
    internal fun actionFiles(files: List<Pair<String, String>>): List<String> =
        files.filter { (path, code) -> isActionFile(path, code) }.map { it.first }

    @Test
    fun `动作类不得直写模板呈现的enabled与visible`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val actions = actionFiles(files)
        assertTrue(
            "`*Action` 扫描面异常：只认出 ${actions.size} 个文件（应 ≥ 5）——面塌了这条守卫就整体空转",
            actions.size >= 5,
        )
        val violations = templateWriteViolations(files)
        assertTrue(
            "L69：`*Action` 类里直写了 `templatePresentation` 的 enabled/visible（平台断言面，243 每轮 update WARN）。" +
                "违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：两种语法各必红；`copyFrom` 与 L69 明文放行的 setter 不误报；非 Action 类不在面内。 */
    @Test
    fun `自证_直写模板呈现必被点名而copyFrom与明文放行setter不误报`() {
        val methodSyntax = """
            internal class SyntheticTakeoverAction(private val original: AnAction) : AnAction() {
                override fun update(e: AnActionEvent) {
                    templatePresentation.setEnabled(e.presentation.isEnabled)
                    templatePresentation.setVisible(e.presentation.isVisible)
                }
            }
        """.trimIndent()
        val methodHits = templateWriteViolations(listOf("synthetic/MethodAction.kt" to LessonsSourceScan.codeOnly(methodSyntax)))
        assertEquals("两种直写都必须被点名（实际 $methodHits）", 2, methodHits.size)
        assertTrue("命中要指出行号：$methodHits", methodHits[0].startsWith("synthetic/MethodAction.kt:3"))

        val propertySyntax = """
            internal class SyntheticPropertyAction : AnAction() {
                fun sync(e: AnActionEvent) {
                    templatePresentation.isEnabled = e.presentation.isEnabled
                    templatePresentation.isVisible = false
                }
            }
        """.trimIndent()
        val propertyHits = templateWriteViolations(listOf("synthetic/PropAction.kt" to LessonsSourceScan.codeOnly(propertySyntax)))
        assertEquals("属性语法是同一个 setter，同样必须被点名（实际 $propertyHits）", 2, propertyHits.size)
        assertTrue("命中说明要讲清属性语法等价：$propertyHits", propertyHits[0].contains("属性语法"))

        val conforming = """
            internal class SyntheticGoodAction : AnAction() {
                override fun update(e: AnActionEvent) {
                    e.presentation.setEnabled(true)
                    templatePresentation.setPerformGroup(true)
                    templatePresentation.setText("数据源", false)
                    templatePresentation.copyFrom(e.presentation)
                }
            }
        """.trimIndent()
        assertTrue(
            "copyFrom / setPerformGroup / setText 与 `e.presentation.setEnabled` 都不得误报：" +
                "${templateWriteViolations(listOf("synthetic/GoodAction.kt" to LessonsSourceScan.codeOnly(conforming)))}",
            templateWriteViolations(listOf("synthetic/GoodAction.kt" to LessonsSourceScan.codeOnly(conforming))).isEmpty(),
        )

        // 非 Action 文件（类名不以 Action 结尾）不在扫描面：settings 面板里读模板文案是合法用法。
        val notAction = """
            internal class SyntheticSettingsPanel {
                fun label(actionId: String): String =
                    ActionManager.getInstance().getAction(actionId)?.templatePresentation?.text ?: actionId
            }
        """.trimIndent()
        assertTrue(
            "非 *Action 文件不得进面：${templateWriteViolations(listOf("synthetic/Panel.kt" to LessonsSourceScan.codeOnly(notAction)))}",
            templateWriteViolations(listOf("synthetic/Panel.kt" to LessonsSourceScan.codeOnly(notAction))).isEmpty(),
        )

        // KDoc 里解释这条规则不算违规
        val documented = """
            internal class SyntheticDocAction : AnAction() {
                /** 历史上这里写过 `templatePresentation.setEnabled(...)`，平台每条 update 打两条 WARN。 */
                override fun update(e: AnActionEvent) = templatePresentation.copyFrom(e.presentation)
            }
        """.trimIndent()
        assertTrue(
            "KDoc 里提直写 setter 不得被判违规：${templateWriteViolations(listOf("synthetic/DocAction.kt" to LessonsSourceScan.codeOnly(documented)))}",
            templateWriteViolations(listOf("synthetic/DocAction.kt" to LessonsSourceScan.codeOnly(documented))).isEmpty(),
        )
    }

    private companion object {
        /** 类/对象声明：`class XxxAction` / `internal object XxxAction`（Kotlin 里 group 也可能这样写）。 */
        val ACTION_DECL = Regex("""(?:^|\n)\s*(?:(?:private|internal|public|open|abstract|final)\s+)*(?:class|object)\s+\w*Action\b""")

        /**
         * 被禁的直写形态：方法语法 `setEnabled(` / `setVisible(` 与属性语法 `isEnabled =` / `isVisible =`。
         *
         * 属性语法必须收：`templatePresentation.isEnabled = true` 编出来就是同一个 `setEnabled`，
         * 平台断言照打——只钉方法语法等于留一条一模一样的后门。
         * `=` 后面用 `(?!=)` 排除 `==`（比较不是写）。
         */
        val TEMPLATE_WRITE = Regex(
            """templatePresentation\s*\.\s*(setEnabled|setVisible)\s*\(|""" +
                """templatePresentation\s*\.\s*(isEnabled|isVisible)\s*=(?!=)""",
        )
    }
}
