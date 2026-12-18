package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-FixTestExcludeExecPsiGate（方案 B）：DB 集成测试类「单一来源」接线守卫。
 *
 * ## 背景
 *
 * DB 集成测试类（需要 Database 插件 / `SqlDialectMappings`，默认 `test` 桶已剥离 database jar）
 * 历史上靠三处手写清单同步：`dbIntegrationTaskSpecs`、`testIde` 块内 `dbIntegrationClasses`、
 * `tasks.test { filter { excludeTestsMatching(...) } }`。三处人肉同步已漏登两次
 * （`PlatformSqlDialectRegistrationTest`、`ExecPsiGateTest`），漏登后本地 `./gradlew test` 必红。
 *
 * 方案 B 把 `dbIntegrationTaskSpecs` 定为唯一来源：顶层 `dbIntegrationClasses` 由它派生，
 * 分片类发现排除、`tasks.test` 排除、覆盖断言三处都吃同一份派生集。本守卫钉住这条接线不被
 * 改回手写副本：
 *
 * 1. 顶层 `dbIntegrationClasses` 必须由 `dbIntegrationTaskSpecs` 派生；
 * 2. 不得再出现手写的 `val dbIntegrationClasses = setOf(...)`；
 * 3. `tasks.test` 的 `filter` 必须用 `dbIntegrationClasses.forEach { excludeTestsMatching(it) }`；
 * 4. 脚本内不得出现 `excludeTestsMatching("cn.song.…")` 形式的 FQCN 字面量清单。
 *
 * 反向自证：把脚本副本改回「手写排除清单（漏 ExecPsiGateTest）」形态，判定必须点名。
 */
class DbIntegrationBucketSingleSourceTest {

    private val scriptRelPath = "buildSrc/src/main/kotlin/mpv-testing.gradle.kts"

    private fun scriptText(): String =
        LessonsSourceScan.repoFile(scriptRelPath)?.readText()
            ?: error("找不到构建脚本：$scriptRelPath")

    /** 返回接线问题清单；空 = 接线正确。 */
    private fun wiringProblems(raw: String): List<String> {
        val code = LessonsSourceScan.commentFree(raw)
        val out = mutableListOf<String>()
        if (!DERIVE.containsMatchIn(code)) {
            out += "dbIntegrationClasses 未从 dbIntegrationTaskSpecs 派生（唯一来源丢失）"
        }
        if (HAND_WRITTEN_SET.containsMatchIn(code)) {
            out += "脚本里又出现了手写的 dbIntegrationClasses = setOf(...) 副本"
        }
        if (!FILTER_LOOP.containsMatchIn(code)) {
            out += "tasks.test filter 未用 dbIntegrationClasses.forEach { excludeTestsMatching(it) } 派生排除"
        }
        val literalExcludes = LITERAL_EXCLUDE.findAll(code).map { it.value }.toList()
        if (literalExcludes.isNotEmpty()) {
            out += "存在手写 FQCN 排除字面量：${literalExcludes.joinToString()}"
        }
        return out
    }

    @Test
    fun test构建脚本DB集成类清单单一来源接线正确() {
        val problems = wiringProblems(scriptText())
        assertTrue(
            "mpv-testing.gradle.kts 的 DB 集成类接线已偏离单一来源（方案 B）：\n" +
                problems.joinToString("\n") { "  - $it" },
            problems.isEmpty(),
        )
    }

    @Test
    fun test反向自证_手写排除清单漏ExecPsiGate被点名() {
        val loopLine = "dbIntegrationClasses.forEach { excludeTestsMatching(it) }"
        val raw = scriptText()
        assertTrue("夹具前提：脚本应含派生排除行", raw.contains(loopLine))
        // 夹具：把派生排除行换回历史手写清单（漏 ExecPsiGateTest）
        val fixture = raw.replace(
            loopLine,
            "excludeTestsMatching(\"cn.song.mybatisplus.visualizer.execute.DbConsoleIntegrationTest\")",
        )
        val problems = wiringProblems(fixture)
        assertTrue(
            "反向自证：手写排除清单（漏 ExecPsiGateTest）应被抓到，实际 problems=$problems",
            problems.isNotEmpty(),
        )
    }

    @Test
    fun test反向自证_删除派生声明被点名() {
        val deriveLine = "val dbIntegrationClasses: Set<String> = dbIntegrationTaskSpecs.map { it.second }.toSet()"
        val raw = scriptText()
        assertTrue("夹具前提：脚本应含派生声明", raw.contains(deriveLine))
        val fixture = raw.replace(deriveLine, "")
        val problems = wiringProblems(fixture)
        assertTrue(
            "反向自证：删除派生声明后应点名「未派生」，实际 problems=$problems",
            problems.isNotEmpty(),
        )
    }

    private companion object {
        val DERIVE = Regex(
            """val\s+dbIntegrationClasses\s*:\s*Set<String>\s*=\s*dbIntegrationTaskSpecs\.map\s*\{\s*it\.second\s*\}\.toSet\(\)""",
        )
        val HAND_WRITTEN_SET = Regex("""val\s+dbIntegrationClasses\s*=\s*setOf\s*\(""")
        val FILTER_LOOP = Regex("""dbIntegrationClasses\.forEach\s*\{\s*excludeTestsMatching\(it\)\s*\}""")
        val LITERAL_EXCLUDE = Regex("""excludeTestsMatching\(\s*"cn\.song\.""")
    }
}
