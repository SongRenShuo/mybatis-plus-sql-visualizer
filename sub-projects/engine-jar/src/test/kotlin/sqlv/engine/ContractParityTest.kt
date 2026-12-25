package sqlv.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 契约对拍 runner（T-PluginMiddleware O1，2026-12-17）——原版侧的「验收官」。
 *
 * ## 它做什么
 *
 * 读仓库根的 `contracts/fixtures/parity.jsonl`（语言中立夹具），逐条调 [EngineApi.render] 拿真实输出，
 * 只断言夹具 `expect` 里写明的字段。夹具的期望值全部是实跑 [EngineApi] 得到的读数
 * （见 `contracts/README.md` §6 的「先跑出真实读数，再写 expect」），所以本类不主张「应该是什么」，
 * 只主张「现在是这个」——**描述现状，零行为变化**。
 *
 * ## 为什么放在 engine-jar 子项目的测试源集
 *
 * 被测对象 `sqlv.engine.EngineApi` 就在本子项目的主源码里；而它的主源码又是构建期由
 * `prepareEngineSources` 从根项目 `src/main/kotlin` 机械裁剪生成的投影。根项目的测试 classpath
 * 看不到本子项目产物，把 runner 放根测试就得给根项目加一条跨项目源码依赖（改构建面更大）。
 * `test` 源集是 `kotlin("jvm")` 插件自带的，唯二新增接线是 `testImplementation("junit:junit:4.13.2")`
 * 与 `test { systemProperty(...) }`（用于把仓库根显式传给 runner，见 `engineJarRepoRoot`）。
 *
 * ## 为什么只用 logs / perf / check
 *
 * `wrapper` / `xml` / `annotation` / `jpa` / `jdbcTemplate` 的「文本 → 模型」解析依赖 PSI，
 * 引擎 jar 不含 PSI，只会回 `{"ok":false,"kind":"unresolved"}`。把这种 kind 写进夹具，等于把
 * 「本端没有 PSI」断言成契约——那不是对拍，那是固化缺陷。
 *
 * ## 失败面（已知，勿当「已覆盖」）
 *
 * 1. **只校验 `expect` 里写明的字段**：没写的字段改了不会红。夹具是采样，不是穷举。
 * 2. **`params` 形状不对拍**：[EngineApi.renderLogs] 现状不输出参数数组（只有填好值的 `sql`），
 *    故「参数类型标注」这类分歧只能靠 `allSqlContains` 间接兜住。
 * 3. **`confidence` 不存在于 [EngineApi] 输出**：三档置信度只存在于移植仓 `proto::Response`，
 *    未解析在本端用 `kind == "unresolved"` 表达（`contracts/README.md` §8 分歧 #1）。
 */
class ContractParityTest {

    // ------------------------------------------------------------------
    // 夹具定位与解析
    // ------------------------------------------------------------------

    /**
     * 仓库根：从 `user.dir` 向上找同时含 `src/main/kotlin` 与 `contracts/fixtures/parity.jsonl` 的目录。
     *
     * 先认 `engineJarRepoRoot` 系统属性（build.gradle.kts 里显式注入，规避不同 Gradle 版本对测试工作目录
     * 与 `rootDir` 取值口径的差异），再兜底向上遍历。找不到就**失败**，绝不静默 skip——
     * 「找不到夹具于是全绿」正是本仓反复记录的空绿形态。
     */
    private fun repoRoot(): File {
        System.getProperty("engineJarRepoRoot")?.let { declared ->
            val dir = File(declared).absoluteFile
            if (fixtureFile(dir).isFile) return dir
        }
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(8) {
            if (fixtureFile(dir).isFile) return dir
            dir = dir.parentFile ?: return@repeat
        }
        throw AssertionError(
            "未定位到仓库根（contracts/fixtures/parity.jsonl 不存在于 user.dir=${System.getProperty("user.dir")} " +
                "及上 8 层，engineJarRepoRoot=${System.getProperty("engineJarRepoRoot")}）——夹具缺失即失败，不许空绿",
        )
    }

    private fun fixtureFile(root: File): File = root.resolve("contracts/fixtures/parity.jsonl")

    /** 一条夹具。`dialect` 为 null 表示请求不带方言（`check` 用不到方言）。 */
    private data class Fixture(
        val id: String,
        val kind: String,
        val text: String,
        val dialect: String?,
        val expect: MiniJson.J.Obj,
    )

    private fun fixtures(): List<Fixture> {
        val file = fixtureFile(repoRoot())
        val out = mutableListOf<Fixture>()
        file.readLines().forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("//")) return@forEachIndexed
            val obj = try {
                MiniJson.parse(line) as? MiniJson.J.Obj
                    ?: throw IllegalArgumentException("夹具必须是 JSON 对象")
            } catch (t: Throwable) {
                throw AssertionError("${file.name}:${index + 1} 不是合法 JSON 对象：" + (t.message ?: t.javaClass.simpleName))
            }
            val id = obj.field("id").strOrNull() ?: throw AssertionError("${file.name}:${index + 1} 缺 id")
            val kind = obj.field("kind").strOrNull() ?: throw AssertionError("$id 缺 kind")
            val input = obj.obj("input") ?: throw AssertionError("$id 缺 input")
            val text = input.field("text").strOrNull() ?: throw AssertionError("$id 缺 input.text")
            val expect = obj.obj("expect") ?: throw AssertionError("$id 缺 expect")
            out += Fixture(id, kind, text, input.field("dialect").strOrNull(), expect)
        }
        return out
    }

    // ------------------------------------------------------------------
    // 主用例
    // ------------------------------------------------------------------

    @Test
    fun 夹具文件存在且形状合法_防空绿() {
        val fixtures = fixtures()
        assertTrue("夹具条数 ${fixtures.size} 不在 8..12（契约要求 8–12 条采样）", fixtures.size in 8..12)
        val duplicated = fixtures.groupBy { it.id }.filterValues { it.size > 1 }.keys
        assertTrue("夹具 id 重复：$duplicated", duplicated.isEmpty())
        val kinds = fixtures.map { it.kind }.toSet()
        assertEquals(
            "夹具 kind 只允许 EngineApi 纯逻辑可达的三种（logs / perf / check），实际：$kinds",
            setOf("logs", "perf", "check"),
            kinds,
        )
        assertTrue("夹具 id 必须非空且不含空白", fixtures.all { it.id.isNotBlank() && !it.id.contains(' ') })
    }

    @Test
    fun 逐条对拍_EngineApi输出与契约夹具一致() {
        val fixtures = fixtures()
        val failures = mutableListOf<String>()
        fixtures.forEach { fixture ->
            mismatches(fixture).forEach { failures += "${fixture.id} :: $it" }
        }
        assertTrue(
            "契约对拍失败（${failures.size} 条 / 共 ${fixtures.size} 条夹具）：\n" +
                failures.joinToString("\n") { "  - $it" } +
                "\n夹具在 contracts/fixtures/parity.jsonl；改动前请确认是「实现变了」还是「期望写错了」——" +
                "契约描述现状，实现变了要一起改契约并判断是否破坏性（合同版本规则见 contracts/README.md §3）。",
            failures.isEmpty(),
        )
    }

    /**
     * 灵敏度自证：把期望改错必须被抓出来（否则本 runner 可能对任何输出都点头，
     * 那它给的绿灯就没有证据价值——本仓 L 系列教训里「守卫自身空转」的形态）。
     */
    @Test
    fun runner灵敏度自证_篡改期望必被抓出() {
        // 正对照：真实夹具的期望必须放行
        val real = fixtures().first { it.id == "perf-select-star" }
        assertEquals("正对照失败：夹具 perf-select-star 的真实期望不该报不一致", emptyList<String>(), mismatches(real))

        // 反对照①：把 count 改成一个不可能的值 → 必须报不一致
        val wrongCount = real.copy(expect = parseObj("""{"count":999999}"""))
        assertTrue("篡改 count 未被抓出（runner 对任何输出都点头）", mismatches(wrongCount).isNotEmpty())

        // 反对照②：把 ok 翻过来 → 必须报不一致
        val wrongOk = real.copy(expect = parseObj("""{"ok":false}"""))
        assertTrue("篡改 ok 未被抓出", mismatches(wrongOk).isNotEmpty())

        // 反对照③：expect 里写一个词汇表外的键 → 必须失败（拼写错不许静默通过）
        val unknownKey = real.copy(expect = parseObj("""{"ruleIdz":["select_star"]}"""))
        assertTrue("词汇表外的 expect 键未被抓出（拼写错会静默通过）", mismatches(unknownKey).isNotEmpty())

        // 反对照④：源码级的空扫描面——kind 写错时必须失败（不是「没有期望就通过」）
        val badKind = Fixture("synthetic-bad-kind", "wrapper", "Wrappers.lambdaQuery()", "MySQL", parseObj("""{"ok":true}"""))
        assertTrue("kind=wrapper（引擎恒 unresolved）却期望 ok:true，必须被抓出", mismatches(badKind).isNotEmpty())
    }

    // ------------------------------------------------------------------
    // 断言实现（主用例与灵敏度自证共用同一实现）
    // ------------------------------------------------------------------

    /** 逐条比对一条夹具，返回不一致说明（空列表 = 通过）。 */
    private fun mismatches(fixture: Fixture): List<String> {
        val out = mutableListOf<String>()
        val actual = try {
            MiniJson.parse(EngineApi.render(fixture.kind, fixture.text, fixture.dialect))
        } catch (t: Throwable) {
            return listOf("EngineApi.render 输出不是合法 JSON：" + (t.message ?: t.javaClass.simpleName))
        }
        val obj = actual as? MiniJson.J.Obj
            ?: return listOf("EngineApi.render 输出不是 JSON 对象：$actual")

        // 契约级不变量：对每条夹具无条件校验，不依赖 expect 写没写
        val ok = obj.entries["ok"].boolOrNull()
        if (ok == null) out += "不变量：输出缺 boolean 字段 ok"
        if (ok == false) {
            if (obj.entries["error"] !is MiniJson.J.Str && obj.entries["messageKey"] !is MiniJson.J.Str) {
                out += "不变量 I1 破（ok:false ⇒ 必带 error 或 messageKey）"
            }
            if (obj.entries.containsKey("sql")) out += "不变量 I3 破（ok:false 不得带 sql）"
        }
        if (ok == true && obj.entries.containsKey("error")) out += "不变量 I2 破（ok:true 不得带 error）"

        fixture.expect.entries.forEach { (key, expected) ->
            val mismatch = expectMismatch(fixture, obj, key, expected)
            if (mismatch != null) out += mismatch
        }
        return out
    }

    /**
     * 单个 `expect` 键的判定。返回 null = 一致；返回字符串 = 不一致说明。
     *
     * **未知键一律失败**（fail-closed）：拼写错、用了没登记的词汇，不许静默通过。
     * 词汇表原文见 `contracts/README.md` §7。
     */
    private fun expectMismatch(fixture: Fixture, obj: MiniJson.J.Obj, key: String, expected: MiniJson.J): String? {
        val statements = obj.items("statements")
        val warnings = obj.items("warnings")
        val findings = obj.items("findings")
        return when (key) {
            "ok" -> {
                val want = expected.boolOrNull() ?: return "expect.ok 不是 boolean"
                if (obj.entries["ok"].boolOrNull() == want) null else "ok 期望 $want，实得 ${obj.entries["ok"]?.toJson()}"
            }
            "errorContains" -> {
                val needle = expected.strOrNull() ?: return "expect.errorContains 不是字符串"
                val got = obj.entries["error"].strOrNull()
                when {
                    got == null -> "errorContains 期望含 \"$needle\"，但输出没有 error 字段"
                    !got.contains(needle) -> "error 实得 \"$got\"，不含 \"$needle\""
                    else -> null
                }
            }
            "dialect" -> {
                val want = expected.strOrNull() ?: return "expect.dialect 不是字符串"
                val got = obj.entries["dialect"].strOrNull()
                if (got == want) null else "dialect 期望 \"$want\"，实得 ${obj.entries["dialect"]?.toJson()}"
            }
            "count" -> {
                val want = expected.intOrNull() ?: return "expect.count 不是整数"
                val got = obj.entries["count"].intOrNull()
                if (got == want) null else "count 期望 $want，实得 ${obj.entries["count"]?.toJson()}"
            }
            "countMin" -> {
                val want = expected.intOrNull() ?: return "expect.countMin 不是整数"
                val got = obj.entries["count"].intOrNull() ?: return "countMin 需要输出有 count 字段"
                if (got >= want) null else "count 实得 $got，低于下界 $want"
            }
            "sources" -> {
                val want = expected.stringList() ?: return "expect.sources 不是字符串数组"
                val got = statements.map { it.field("source").strOrNull() }
                if (got == want) null else "sources 期望 $want，实得 $got"
            }
            "allSqlContains" -> {
                val needles = expected.stringList() ?: return "expect.allSqlContains 不是字符串数组"
                val sqls = statements.mapNotNull { it.field("sql").strOrNull() }
                val missing = needles.filter { needle -> sqls.none { it.contains(needle) } }
                if (missing.isEmpty()) null else "没有任何 statements[].sql 含 $missing（实得 $sqls）"
            }
            "ruleIds" -> {
                val want = expected.stringList() ?: return "expect.ruleIds 不是字符串数组"
                val got = warnings.mapNotNull { it.field("ruleId").strOrNull() }
                val missing = want.filter { it !in got }
                if (missing.isEmpty()) null else "warnings[].ruleId 缺 $missing（实得 $got）"
            }
            "ruleIdsAbsent" -> {
                val want = expected.stringList() ?: return "expect.ruleIdsAbsent 不是字符串数组"
                val got = warnings.mapNotNull { it.field("ruleId").strOrNull() }
                val present = want.filter { it in got }
                if (present.isEmpty()) null else "warnings[].ruleId 不该出现 $present（实得 $got）"
            }
            "severities" -> {
                val want = expected as? MiniJson.J.Obj ?: return "expect.severities 不是对象"
                val got = warnings.associate { it.field("ruleId").strOrNull() to it.field("severity").strOrNull() }
                val bad = want.entries.mapNotNull { (ruleId, sev) ->
                    val wantSev = sev.strOrNull() ?: return@mapNotNull "$ruleId 的期望严重度不是字符串"
                    val gotSev = got[ruleId]
                    if (gotSev == wantSev) null else "$ruleId 严重度期望 $wantSev，实得 $gotSev"
                }
                if (bad.isEmpty()) null else bad.joinToString("；")
            }
            "messageKeys" -> {
                val want = expected.stringList() ?: return "expect.messageKeys 不是字符串数组"
                val got = warnings.mapNotNull { it.field("messageKey").strOrNull() }
                val missing = want.filter { it !in got }
                if (missing.isEmpty()) null else "warnings[].messageKey 缺 $missing（实得 $got）"
            }
            "statementCount" -> {
                val want = expected.intOrNull() ?: return "expect.statementCount 不是整数"
                val got = obj.entries["statementCount"].intOrNull()
                if (got == want) null else "statementCount 期望 $want，实得 ${obj.entries["statementCount"]?.toJson()}"
            }
            "statementTypes" -> {
                val want = expected.stringList() ?: return "expect.statementTypes 不是字符串数组"
                val got = statements.mapNotNull { it.field("type").strOrNull() }
                if (got == want) null else "statementTypes 期望 $want，实得 $got"
            }
            "dangerous" -> {
                val want = expected.boolOrNull() ?: return "expect.dangerous 不是 boolean"
                val got = obj.entries["dangerous"].boolOrNull()
                if (got == want) null else "dangerous 期望 $want，实得 ${obj.entries["dangerous"]?.toJson()}"
            }
            "findingCount" -> {
                val want = expected.intOrNull() ?: return "expect.findingCount 不是整数"
                if (findings.size == want) null else "findings 条数期望 $want，实得 ${findings.size}"
            }
            "findingKinds" -> {
                val want = expected.stringList() ?: return "expect.findingKinds 不是字符串数组"
                val got = findings.mapNotNull { it.field("kind").strOrNull() }
                val missing = want.filter { it !in got }
                if (missing.isEmpty()) null else "findings[].kind 缺 $missing（实得 $got）"
            }
            else -> "未知 expect 键 \"$key\"（词汇表见 contracts/README.md §7；拼写错不许静默通过）"
        }
    }

    // ---- MiniJson 取值助手（对象缺键/类型不符一律返回 null，由调用方给失败说明） ----

    private fun MiniJson.J?.boolOrNull(): Boolean? = (this as? MiniJson.J.Bool)?.value

    private fun MiniJson.J?.strOrNull(): String? = (this as? MiniJson.J.Str)?.value

    private fun MiniJson.J?.intOrNull(): Int? = (this as? MiniJson.J.Num)?.raw?.toIntOrNull()

    /** 取对象里的原始值（缺键 → null）。 */
    private fun MiniJson.J?.field(key: String): MiniJson.J? = (this as? MiniJson.J.Obj)?.entries?.get(key)

    /** 取对象里的子对象。 */
    private fun MiniJson.J?.obj(key: String): MiniJson.J.Obj? = field(key) as? MiniJson.J.Obj

    /** 取对象里的数组（缺键 / 非数组 → 空列表）。 */
    private fun MiniJson.J?.items(key: String): List<MiniJson.J> = (field(key) as? MiniJson.J.Arr)?.items ?: emptyList()

    /**
     * 字符串数组；元素不是字符串时落占位符而不是被 `mapNotNull` 悄悄丢掉——
     * 丢掉会让「实得 [x]」看起来与期望相同，正是夹具最不该有的假绿。
     */
    private fun MiniJson.J?.stringList(): List<String>? {
        val arr = this as? MiniJson.J.Arr ?: return null
        return arr.items.map { (it as? MiniJson.J.Str)?.value ?: "<not-a-string:" + it.toJson() + ">" }
    }

    private fun parseObj(json: String): MiniJson.J.Obj = MiniJson.parse(json) as MiniJson.J.Obj
}
