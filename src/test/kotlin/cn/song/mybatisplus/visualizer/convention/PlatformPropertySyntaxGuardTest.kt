package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L99 守卫**：平台 Kotlin 类的只读属性用属性语法取值，禁 getter 方法语法。
 *
 * ## 守什么（只钉 L99 原文的靶子，不扩大）
 *
 * `src/main/kotlin` 全域（涂白注释/字符串后）不得出现 `getToolWindowIds()` / `getToolWindowIdSet()`
 * 这两种 getter 方法语法；对应写法是属性语法 `manager.toolWindowIds` / `manager.toolWindowIdSet`。
 *
 * L99 的证据（2026-11-25，`12b84ae03`，T-AutoShowYield）：写「同侧栏是否被其它工具窗占用」时，
 * `manager.getToolWindowIds()`、`manager.getToolWindowIdSet()` 两轮各耗一整次 `:compileKotlin`，
 * 都报 `Unresolved reference`；改 `manager.toolWindowIdSet` 一次通过。而 javap（2024.3.7.1
 * `app-client.jar`）两个 getter 都在，sources jar `ToolWindowManager.kt:121` 是
 * `abstract val toolWindowIdSet: Set<String>`——**不要**拿 javap 的 `getX()` 反推「Kotlin 一定可调」，
 * 更不要据此去翻依赖版本/裁剪问题。
 *
 * ## 为什么只这两个名字
 *
 * 派活单与 LESSONS 原文的靶子就是这两个 getter。把判据扩成「所有平台 getter 一律禁」是错的：
 * 平台里**大量类仍是 Java 用法**（`FileTypeIndex.getFiles`、`VirtualFile.getName` 之类），
 * 按名字形状一网打尽等于把合法 Java API 调用判成违规——那种守卫上线当天就会被加一堆豁免。
 * 将来踩到第二个 Kotlin 属性型 API 时，往 [GETTER_BAN] 里加一行即可（同类教训见 L26 锚点矩阵口径）。
 *
 * ## 不守什么
 *
 * 1. **不判「属性语法是否真被用到」**：本类只禁错误写法；没人用这两个 API 也不需要写。
 * 2. **不认反射桥**：`::class.java.getMethod("getToolWindowIdSet")` 这类是 L99 说的「最后手段」，
 *    与 getter 方法语法不同源（反射在编译期不解析），不在此面。
 * 3. **测试源码不在面内**：`src/test` 里出现错误写法同样编不过，但那属于测试车道自己的编译面，
 *    本守卫按派活单只扫 `src/main/kotlin`。
 */
class PlatformPropertySyntaxGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * @param files `(显示路径, 涂白后源码)`。
     */
    internal fun getterSyntaxViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            for (m in GETTER_BAN.findAll(code)) {
                val line = LessonsSourceScan.lineOf(code, m.range.first)
                val property = if (m.groupValues[1] == "getToolWindowIds") "toolWindowIds" else "toolWindowIdSet"
                out += "$path:$line 用了 getter 方法语法 `${m.value}`——243 基线报 Unresolved reference" +
                    "（javap 里 getter 确实在，别据此怀疑 API 不存在）；改写属性语法 `.$property`"
            }
        }
        return out
    }

    /** 正对照：仓内合法的属性语法命中数（证明扫描面不是空的、规则对准的是真 API）。 */
    internal fun propertySyntaxCount(files: List<Pair<String, String>>): Int =
        files.sumOf { (_, code) -> PROPERTY_FORM.findAll(code).count() }

    @Test
    fun `平台只读属性必须用属性语法而非getter方法`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        // 判「违规」在前、判「正对照」在后：仓内合法 `.toolWindowIdSet` 的使用点现在只有一处，
        // 真实违规的形态恰好就是「把它换成 `.getToolWindowIdSet()`」——正对照若先跑，注入后
        // 合法计数归零会让守卫报「扫描器失准」，把真正的违规藏起来（S2 探针实测过这个错序）。
        // 反过来先报违规，能让红读数永远指名到文件行；「零违规 + 零正对照」仍会落到下一条断言。
        val violations = getterSyntaxViolations(files)
        assertTrue(
            "L99：平台 Kotlin 属性型 API 用了 getter 方法语法（243 基线 Unresolved reference，一轮 `:compileKotlin` 白跑）。" +
                "违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
        // 正对照（L14 / S2）：这两个 API 在仓内确实有合法属性语法的使用点，证明扫描器看得见它。
        val legal = propertySyntaxCount(files)
        assertTrue(
            "正对照失败：合法的 `.toolWindowIdSet` 属性语法只数到 $legal 处（应 ≥ 1）——" +
                "扫描器失准时「零违规」不是合规证据",
            legal >= 1,
        )
    }

    /** 自证：两种 getter 方法语法必被点名、属性语法与 Java 侧 getter 不误报。 */
    @Test
    fun `自证_getter方法语法必被点名而属性语法不误报`() {
        val bad = """
            internal object Synthetic {
                fun occupied(manager: ToolWindowManager): Boolean =
                    manager.getToolWindowIdSet().any { it != MY_ID } || manager.getToolWindowIds2().isEmpty()
            }
        """.trimIndent()
        val badHits = getterSyntaxViolations(listOf("synthetic/Bad.kt" to LessonsSourceScan.codeOnly(bad)))
        assertEquals("`getToolWindowIdSet(` 必须被点名（实际 $badHits）", 1, badHits.size)
        assertTrue("命中要给出属性语法修法：$badHits", badHits[0].contains("`.toolWindowIdSet`"))

        val ids = """
            internal object Synthetic {
                fun occupied(manager: ToolWindowManager): Boolean =
                    manager.getToolWindowIds().any { it != MY_ID }
            }
        """.trimIndent()
        val idsHits = getterSyntaxViolations(listOf("synthetic/Ids.kt" to LessonsSourceScan.codeOnly(ids)))
        assertEquals("`getToolWindowIds(` 必须被点名（实际 $idsHits）", 1, idsHits.size)
        assertTrue("命中要给出属性语法修法：$idsHits", idsHits[0].contains("`.toolWindowIds`"))

        val conforming = """
            internal object Synthetic {
                fun occupied(manager: ToolWindowManager): Boolean =
                    manager.toolWindowIdSet.any { it != MY_ID }
                // Java 侧 API 仍是方法调用形态，不在此面
                fun files(project: Project) = FileTypeIndex.getFiles(XmlFileType.INSTANCE, scope(project))
            }
        """.trimIndent()
        assertTrue(
            "属性语法与 Java 侧 getter 都不得误报：${getterSyntaxViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(conforming)))}",
            getterSyntaxViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(conforming))).isEmpty(),
        )
        assertEquals(
            "正对照必须数得到合法属性语法",
            1,
            propertySyntaxCount(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(conforming))),
        )
    }

    private companion object {
        /**
         * 被禁的 getter 方法语法（L99 原文两个靶子）。
         *
         * 捕获组留在 API 名上，便于把命中翻成对应的属性写法报给读的人。
         */
        val GETTER_BAN = Regex("""\.(getToolWindowIds|getToolWindowIdSet)\s*\(""")

        /**
         * 合法属性语法（正对照）：`.toolWindowIds` / `.toolWindowIdSet`。
         *
         * 尾随 `\b` 保证不会命中 `getToolWindowIdSet`（同一标识符里的子串前面是字母，无词边界）。
         */
        val PROPERTY_FORM = Regex("""\.(?:toolWindowIds|toolWindowIdSet)\b""")
    }
}
