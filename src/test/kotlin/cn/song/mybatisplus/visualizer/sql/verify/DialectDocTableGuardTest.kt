package cn.song.mybatisplus.visualizer.sql.verify

import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.sql.Dialect
import cn.song.mybatisplus.visualizer.sql.DialectRegistry
import cn.song.mybatisplus.visualizer.sql.HibernateMajor
import cn.song.mybatisplus.visualizer.sql.IdentifierCaseSource
import cn.song.mybatisplus.visualizer.sql.OracleDialect
import cn.song.mybatisplus.visualizer.sql.OracleLimitShape
import cn.song.mybatisplus.visualizer.sql.OracleServerVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 文档站方言表与 [Dialect] 实现的一致性守卫（T-DialectDocDrift）。
 *
 * ## 要解决的问题
 *
 * 文档站的方言表是纯手写的 Markdown，与 [Dialect] 实现之间**没有任何机器约束**。
 * 2026-10-26 写对外稿时逐行对账，一次查出三处已经上线的错误：
 *
 *  - `features/wrapper-preview.md` 把 MySQL / MariaDB 写成 `LIMIT n OFFSET m`（实际 `LIMIT 5, 10`）；
 *  - 同一张表把 Oracle 写成**无条件**的 `ROWNUM`（当时实现只出 `OFFSET n ROWS FETCH NEXT m ROWS ONLY`；
 *    T-OracleLimitShape 之后实现按环境分档——5.x / 已知 ≤11g 才出 ROWNUM 包装——文档口径见下「判据」第 2 条）；
 *  - 达梦被划进 PG 形态那一行（实际与 MySQL 同族）；
 *  - `features/batch-operation.md` 声称 SQL Server / Oracle 用 `MERGE INTO`（实际两者与达梦都降级纯 INSERT），
 *    且整表只列了 4 种方言、漏掉 7 种。
 *
 * 这些错误不是笔误，是「按族推定」的思维习惯在文档里的投影——`DialectDocGoldenTest` 只钉住了
 * 达梦与金仓的保留字和 upsert 形态，分页表与批量表完全在覆盖之外。本守卫把两张表纳入机器约束。
 *
 * ## 判据
 *
 * 1. **覆盖完整**：表格声明的方言集合必须恰好等于 [DialectRegistry.dialects]（不重不漏）。
 *    漏一种方言即红——「表只列 4 种」这个形态正是 2026-10-26 查出的错误之一。
 * 2. **族归属正确**：每一行声明的形态，必须与 [Dialect] 实现真实产出的族一致。
 *    文档与实现走**同一个归类器**（[classifyPagination] / [classifyUpsert]），比对的是族而非逐字文本，
 *    这样文档可以自由改写措辞（`LIMIT [offset,] count` 与 `LIMIT n, m` 等价），但族归错必红。
 *    **Oracle 按环境分档**（T-OracleLimitShape，T-DialectDocGuardTiering 订正守卫口径）：实现里
 *    ROWNUM 包装与 `OFFSET…FETCH` 两族并存，哪档出哪族由 [OracleLimitShape.usesRownumWrapper] 决定。
 *    故 Oracle 行只有一种合法写法——**同时写出两族并标明按版本分档**（归 [PAGINATION_VERSION_TIERED]）；
 *    写成无条件 ROWNUM（[PAGINATION_ROWNUM]）或只写 `OFFSET…FETCH`（[PAGINATION_OFFSET_FETCH]）均红。
 * 3. **identity 包装声明覆盖完整**：`crud-sql.md` 那句「哪些方言需要 `SET IDENTITY_INSERT`」必须
 *    点到全部 [Dialect.renderInsertWrapper] 非 null 的方言（2026-10-26 漏了达梦，达梦真机报
 *    vendorCode -2723）。
 *
 * ## 已知边界
 *
 * - 只校验「族」与「覆盖」，不校验表格里的示例数值（`OFFSET n ROWS FETCH NEXT m ROWS ONLY` 的
 *   `n` / `m` 是占位记法，逐字比对会把文档绑死）。
 * - 归类器是族判定的唯一实现，文档与实现共用它——若归类器本身判错，两边会一致地错。
 *   这一点靠 [漂移自证_分页族归错被抓] 等用例钉住归类器的灵敏度，而不是靠断言两遍。
 *   Oracle 是例外：实现的族**不经过**归类器，直接由生产判据 [OracleLimitShape.usesRownumWrapper]
 *   求值得出（见 [oracleImplementationFamily]），生产判据改了守卫会跟着变。
 * - 文档站是**独立仓库**（兄弟目录），不随插件仓分发。目录不存在时显式绿跳（见 [docsRoot]）——
 *   外部贡献者只 clone 插件仓时不该因此红；但文档站在场而表格解析不出内容时**必须红**，
 *   否则就是「空扫描面空绿」。
 */
class DialectDocTableGuardTest {

    // ------------------------------------------------------------------
    // 文档站定位
    // ------------------------------------------------------------------

    /**
     * 文档站根目录；不在场时返回 null（调用方显式绿跳）。
     *
     * 优先取环境变量 `MPV_DOCS_ROOT`（CI / 非标准目录布局），其次取插件仓的兄弟目录。
     * 两者都不命中返回 null，由用例打印跳过原因——不用 `assumeTrue`，因为平台 runner 会把
     * `AssumptionViolatedException` 记成失败（同 `DataSourceSelectorIntegrationTest` 的既有口径）。
     */
    private fun docsRoot(): File? {
        System.getenv("MPV_DOCS_ROOT")?.let { configured ->
            val dir = File(configured).absoluteFile
            if (File(dir, "features").isDirectory) return dir
        }
        val sibling = File(repoRoot().parentFile, "mybatis-plus-sql-visualizer-docs").absoluteFile
        return if (File(sibling, "features").isDirectory) sibling else null
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    // ------------------------------------------------------------------
    // 族归类器（文档与实现共用，族判定的唯一事实源）
    // ------------------------------------------------------------------

    /**
     * 分页形态归类。
     *
     * 判定顺序有讲究：
     *  - **分档最先判**（T-DialectDocGuardTiering）：`ROWNUM` 与 `FETCH` **同时**在场、且带分档措辞
     *    （见 [isVersionTiered]）→ [PAGINATION_VERSION_TIERED]。这是 Oracle 行自 T-OracleLimitShape
     *    起的唯一合法写法：实现按环境分档出两族，文档必须两族都写并标明按版本分。
     *  - 其次 `ROWNUM`。2026-10-26 的原始错误写法是 `` `ROWNUM` / `FETCH FIRST` ``，
     *    它同时含 `FETCH` 但**不带分档措辞**——若让 `FETCH` 先判（或分档判定不要求措辞），这种
     *    「混着写的旧形态」会被归进 OFFSET_FETCH / 分档族，与 Oracle 实现的族恰好一致，守卫当场失去
     *    灵敏度（反向验证实测抓不住）。无条件出现 ROWNUM 即与实现不符，故判为 [PAGINATION_ROWNUM]。
     *  - `FETCH` 先于 `OFFSET`：Oracle / SQL Server 的形态
     *    （`OFFSET n ROWS FETCH NEXT m ROWS ONLY`）同时含这两个词，先判 `OFFSET` 会误归 PG 族。
     *  - `LIMIT [` 与 `LIMIT n,` 先于裸 `OFFSET`：MySQL 形态 `LIMIT [offset,] count` 不含 OFFSET 字样，
     *    文档也可能写成 `LIMIT n, m`，两种写法都收。
     */
    internal fun classifyPagination(form: String): String {
        val s = form.uppercase()
        return when {
            isVersionTiered(s) -> PAGINATION_VERSION_TIERED
            "ROWNUM" in s -> PAGINATION_ROWNUM
            "FETCH" in s -> PAGINATION_OFFSET_FETCH
            "LIMIT [" in s || Regex("LIMIT\\s+\\d+\\s*,").containsMatchIn(s) -> PAGINATION_MYSQL
            "OFFSET" in s -> PAGINATION_PG
            else -> PAGINATION_UNKNOWN
        }
    }

    /**
     * 「按版本分档」写法的判据（入参已大写）：`ROWNUM` 与 `FETCH` 同时在场，**且**带分档措辞。
     *
     * 两个条件缺一不可，各自堵一种漏判：
     *  - 只要求「两词同在」→ 2026-10-26 的 `` `ROWNUM` / `FETCH FIRST` `` 会被放行（见 [classifyPagination]）；
     *  - 只要求「有分档措辞」→ 「5.x 用 `OFFSET…FETCH`」这种单族行会被误归分档族。
     *
     * 分档措辞见 [TIERING_CUES]（中英两套），[文档站分页表与Dialect实现一致] 两例真跑时逐字覆盖。
     */
    private fun isVersionTiered(uppercased: String): Boolean =
        "ROWNUM" in uppercased && "FETCH" in uppercased && TIERING_CUES.any { it in uppercased }

    /**
     * upsert 形态归类。
     *
     * `ON DUPLICATE` 必须先于 `ON CONFLICT`：openGauss 那行写着
     * 「`ON DUPLICATE KEY UPDATE`（不是 PG 的 `ON CONFLICT`）」，两个词都在场，顺序反了会归错。
     */
    internal fun classifyUpsert(form: String): String {
        val s = form.uppercase()
        return when {
            "ON DUPLICATE" in s -> UPSERT_DUP_KEY
            "ON CONFLICT" in s -> UPSERT_ON_CONFLICT
            "MERGE INTO" in s -> UPSERT_MERGE_STMT
            "降级纯 INSERT" in form || "PLAIN INSERT" in s -> UPSERT_PLAIN_INSERT
            else -> UPSERT_UNKNOWN
        }
    }

    /**
     * 实际实现的族（文档表格要与之对齐）。
     *
     * 14 个单族方言仍由 `renderLimit` 探针产出经归类器归族；Oracle 例外，走 [oracleImplementationFamily]
     * （生产判据直接求值）。按 `===` 判身份而非按名字——名字匹配会误伤将来任何叫 `Oracle…` 的方言。
     */
    private fun actualPaginationFamilies(): Map<String, String> =
        DialectRegistry.dialects.associate { d ->
            val family = if (d === OracleDialect) oracleImplementationFamily() else classifyPagination(d.renderLimit(PAGINATION_PROBE))
            normalizeDialectName(d.name) to family
        }

    /**
     * Oracle 的实现族：**直接由生产判据求值**，不经 [classifyPagination]（T-DialectDocGuardTiering）。
     *
     * Oracle 的分页形态按环境分档（T-OracleLimitShape）：[Dialect.renderLimit] 只能看到无上下文时的
     * 回落形态 `OFFSET…FETCH`，ROWNUM 包装要 [OracleLimitShapeContext][cn.song.mybatisplus.visualizer.sql.OracleLimitShapeContext]
     * 装上形态后经 `renderWrappedLimit` 才出得来。故这里把 [OracleLimitShape] 的各代表性档位逐一交给
     * **生产判据** [OracleLimitShape.usesRownumWrapper]，统计它实际回答出哪几族。
     *
     * **刻意不在测试里内联复述「5.x → ROWNUM」**：哪档出哪族由生产代码回答，测试只负责把档位喂进去、
     * 把答案翻成族名。生产判据若改（如把某档翻过来），这里的答案随之变，守卫跟着红或绿——
     * 所以本守卫不存在「判据改了、守卫还按旧口径放行」的缝。
     *
     * @return 分档族名；若生产判据在全部档位上只答出一种形态，则返回那一族的族名（此时 Oracle 退化为
     *   单族方言，文档写单族即合法——这是**如实反映实现**，不是放松判据）
     */
    internal fun oracleImplementationFamily(): String {
        val answers = TIER_PROBES.map { (shape, _) -> if (shape.usesRownumWrapper) PAGINATION_ROWNUM else PAGINATION_OFFSET_FETCH }
        return when {
            PAGINATION_ROWNUM in answers && PAGINATION_OFFSET_FETCH in answers -> PAGINATION_VERSION_TIERED
            PAGINATION_ROWNUM in answers -> PAGINATION_ROWNUM
            PAGINATION_OFFSET_FETCH in answers -> PAGINATION_OFFSET_FETCH
            else -> PAGINATION_UNKNOWN
        }
    }

    /**
     * 失败信息里的分档口径速记，**由生产判据现算**而非写死：把 [TIER_PROBES] 按档位名分组，
     * 每组标注 [OracleLimitShape.usesRownumWrapper] 的实际回答。生产判据若改，这句话如实跟着变——
     * 写死的话它会在判据反转后继续念一句过时的口号。
     */
    internal fun oracleTieringSummary(): String =
        TIER_PROBES.joinToString("；") { (shape, label) ->
            "$label → ${if (shape.usesRownumWrapper) "ROWNUM 包装" else "OFFSET…FETCH"}"
        }

    /**
     * 喂给生产判据的代表性档位 → 档位名（**只列档位、不写结论**）：
     *  - 已知 Hibernate 5.x（Oracle 版本未知）；
     *  - 已知 Hibernate 6.x（Oracle 版本未知）；
     *  - 已知 Oracle ≥ 12c（Hibernate 版本未知）；
     *  - 已知 Oracle ≤ 11g（Hibernate 版本未知）；
     *  - 全未知（[OracleLimitShape.UNKNOWN]）。
     *
     * 来源字段（`hibernateSource` / `oracleSource`）不参与 [OracleLimitShape.usesRownumWrapper] 的判定，
     * 这里一律留默认值。只喂**单维已知**的档位：生产判据是两个维度的析取，单维档位已覆盖
     * `hibernateMajor == H5` 与 `oracleVersion == AT_MOST_11G` 两个析取支及其反例。
     */
    private val TIER_PROBES = listOf(
        OracleLimitShape(hibernateMajor = HibernateMajor.H5) to "Hibernate 5.x",
        OracleLimitShape(hibernateMajor = HibernateMajor.H6) to "Hibernate 6.x",
        OracleLimitShape(oracleVersion = OracleServerVersion.AT_LEAST_12C) to "Oracle ≥12c",
        OracleLimitShape(oracleVersion = OracleServerVersion.AT_MOST_11G) to "Oracle ≤11g",
        OracleLimitShape.UNKNOWN to "未探测到",
    )

    private fun actualUpsertFamilies(): Map<String, String> =
        DialectRegistry.dialects.associate { d ->
            normalizeDialectName(d.name) to classifyUpsert(upsertFormOf(d))
        }

    /** 把实现的真实产出还原成「文档会怎么写」的形态文本，再交给同一个归类器。 */
    private fun upsertFormOf(d: Dialect): String {
        d.renderUpsertStatement("t", listOf("id", "name"), "id")?.let { return it }
        d.renderUpsert("id", listOf("name"))?.let { return it }
        return "降级纯 INSERT"
    }

    // ------------------------------------------------------------------
    // 判定内核（暴露给自证语料注入合成样本）
    // ------------------------------------------------------------------

    /**
     * 比对一张文档表与实现族，返回违规描述。
     *
     * @param docRows 文档表解析出的（方言单元、形态单元）行
     * @param actual  归一化方言名 → 实际族
     * @param label   表名（违规信息里点名用）
     */
    internal fun docTableViolations(
        docRows: List<DocRow>,
        actual: Map<String, String>,
        label: String,
        classify: (String) -> String,
    ): List<String> {
        val violations = mutableListOf<String>()

        if (docRows.isEmpty()) {
            violations += "$label: 未解析到任何表格行（表格被改名/删掉，或表头文字变了）"
            return violations
        }

        val declared = mutableMapOf<String, String>()
        docRows.forEach { row ->
            val family = classify(row.form)
            // 方言单元可能写成一格多方言（`MySQL / MariaDB / OceanBase（MySQL 模式）`），
            // 解析层已拆过一次；这里再拆一次是安全网——自证样本可以只给合并写法。
            row.dialects.flatMap { it.split('/') }.map { it.trim() }.filter { it.isNotEmpty() }
                .forEach { raw ->
                    val key = normalizeDialectName(raw)
                    val previous = declared.put(key, family)
                    if (previous != null && previous != family) {
                        violations += "$label: 方言 $raw 同时被声明为 $previous 与 $family（同一方言只能归一族）"
                    }
                }
        }

        val missing = actual.keys - declared.keys
        val extra = declared.keys - actual.keys
        if (missing.isNotEmpty()) {
            violations += "$label: 缺少方言 ${missing.sorted().joinToString(", ")}（表必须覆盖全部 ${actual.size} 种）"
        }
        if (extra.isNotEmpty()) {
            violations += "$label: 出现未知方言 ${extra.sorted().joinToString(", ")}（与 DialectRegistry 对不上）"
        }

        declared.forEach { (dialect, family) ->
            val real = actual[dialect] ?: return@forEach
            if (real != family) {
                violations += "$label: 方言 $dialect 文档声明 $family，实现实际为 $real"
                // 文档退回「只写 OFFSET…FETCH」的旧单族写法（文档站 f83984e 及之前的 Oracle 行原文）：
                // 点名「未分档」并把分档口径写进失败信息，让改文档的人不用翻代码就知道该补什么。
                //
                // 触发条件刻意收成 `family == OFFSET_FETCH` 而非「实现是分档族」：无条件 ROWNUM
                // （[PAGINATION_ROWNUM]）同样与分档实现不符，但它**不是**「没分档」——它写了 ROWNUM，
                // 错在把分档出的形态写成唯一形态。给那种错贴「未分档」是误导性诊断，故不追加。
                // 用连续的「未分档」而非「未按…分档」：前者可直接 grep / 检索。（T-DialectDocGuardTiering）
                if (real == PAGINATION_VERSION_TIERED && family == PAGINATION_OFFSET_FETCH) {
                    violations += "$label: 方言 $dialect 行未分档（未按 Hibernate 版本分档；实现已分档：${oracleTieringSummary()}）"
                }
            }
        }
        return violations
    }

    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    @Test
    fun `文档站分页表与Dialect实现一致`() {
        assertDocTable(
            path = "features/wrapper-preview.md",
            headerFirstCell = "方言",
            secondHeaderHint = "分页语法",
            label = "wrapper-preview 分页表（zh）",
            actual = actualPaginationFamilies(),
            classify = ::classifyPagination,
        )
    }

    @Test
    fun `文档站分页表与Dialect实现一致_en`() {
        assertDocTable(
            path = "en/features/wrapper-preview.md",
            headerFirstCell = "Dialect",
            secondHeaderHint = "Syntax",
            label = "wrapper-preview 分页表（en）",
            actual = actualPaginationFamilies(),
            classify = ::classifyPagination,
        )
    }

    @Test
    fun `文档站UPSERT表与Dialect实现一致`() {
        assertDocTable(
            path = "features/batch-operation.md",
            headerFirstCell = "方言",
            secondHeaderHint = "冲突子句",
            label = "batch-operation UPSERT 表（zh）",
            actual = actualUpsertFamilies(),
            classify = ::classifyUpsert,
        )
    }

    @Test
    fun `文档站UPSERT表与Dialect实现一致_en`() {
        assertDocTable(
            path = "en/features/batch-operation.md",
            headerFirstCell = "Dialect",
            secondHeaderHint = "Conflict Clause",
            label = "batch-operation UPSERT 表（en）",
            actual = actualUpsertFamilies(),
            classify = ::classifyUpsert,
        )
    }

    /**
     * `crud-sql.md` 里「哪些方言需要 `SET IDENTITY_INSERT`」的散文声明必须覆盖全部实现方言。
     *
     * 只做**正向**检查（需要包装的必须被点名），不做反向——那句里同时有「其他方言无需包装」的
     * 概括表述，反向检查会把概括词误判成方言名。2026-10-26 的错误形态正是「漏了达梦」，
     * 正向检查足以抓住。
     */
    @Test
    fun `文档站identity包装声明覆盖全部需要包装的方言`() {
        val docs = docsRoot() ?: return skip("文档站不在场，跳过 identity 包装声明校验")
        val needsWrapping = DialectRegistry.dialects
            .filter { it.renderInsertWrapper("t", "", IdentifierCaseSource.ENTITY) != null }
            .map { it.name }
        assertTrue("实现里应有方言需要 identity 包装（否则本用例失去意义）", needsWrapping.isNotEmpty())

        listOf("features/crud-sql.md", "en/features/crud-sql.md").forEach { rel ->
            val file = File(docs, rel)
            assertTrue("$rel 不存在", file.isFile)
            val line = file.readLines(Charsets.UTF_8)
                .firstOrNull { "IDENTITY_INSERT" in it }
                ?: error("$rel 里找不到提到 SET IDENTITY_INSERT 的那一行（声明被删或改写？）")
            needsWrapping.forEach { dialect ->
                assertTrue(
                    "$rel 的 identity 包装声明漏了 $dialect（该方言 renderInsertWrapper 非 null）：$line",
                    line.contains(dialect, ignoreCase = true) ||
                        line.contains(normalizeForContains(dialect), ignoreCase = true),
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // 漂移自证（守卫灵敏度：合成错误样本必须被抓）
    // ------------------------------------------------------------------

    @Test
    fun `漂移自证_分页族归错被抓`() {
        // 复刻 2026-10-26 的真实错误形态：MySQL 写成 PG 形态、达梦被划进 PG 族。
        //
        // 刻意**不含** `ROWNUM / FETCH FIRST` 这种写法：归类器见到 FETCH 就归 OFFSET_FETCH，
        // 与 Oracle 实现无上下文时的回落族恰好一致，那样这条用例就测不出东西（假绿）。
        // Oracle 的「文档无条件写 ROWNUM」这个真实错误形态由下面 `漂移自证_ROWNUM写法被抓` 单独钉住。
        val wrong = listOf(
            DocRow(listOf("MySQL / MariaDB"), "`LIMIT n OFFSET m`"),
            DocRow(listOf("DM（达梦） / KingBase（金仓）"), "`LIMIT n OFFSET m`"),
        )
        val actual = mapOf(
            "mysql" to PAGINATION_MYSQL,
            "mariadb" to PAGINATION_MYSQL,
            "dm" to PAGINATION_MYSQL,
            "kingbase" to PAGINATION_PG,
        )
        val violations = docTableViolations(wrong, actual, "自证表", ::classifyPagination)
        assertTrue("MySQL 归错应被抓：$violations", violations.any { "mysql" in it })
        assertTrue("达梦归错应被抓：$violations", violations.any { "dm" in it })
        assertTrue("KingBase 归类正确不应被报：$violations", violations.none { "kingbase" in it })
    }

    @Test
    fun `漂移自证_ROWNUM写法被抓`() {
        // 2026-10-26 查出的真实错误：文档把 Oracle 分页写成 `` `ROWNUM` / `FETCH FIRST` ``——
        // 把 ROWNUM 当成 Oracle 的**唯一/无条件**形态。
        //
        // 这条样本里 `FETCH` 在场——首版归类器让 FETCH 先判，于是这种「旧形态混着写」被归进
        // OFFSET_FETCH 族、与实现同族，反向验证实测**抓不住**。现由「分档判定要求分档措辞 +
        // ROWNUM 次优先判定」两道闸堵住：样本不含分档措辞，进不了分档族，落到 ROWNUM 族。
        //
        // T-OracleLimitShape 之后实现里**有** ROWNUM（已知 5.x / 已知 ≤11g 才出），但那是**分档**出，
        // 文档无条件写 ROWNUM 仍然与实现不符——本用例的断言不变。
        val rownumForm = "`ROWNUM` / `FETCH FIRST`"
        assertEquals(PAGINATION_ROWNUM, classifyPagination(rownumForm))
        assertEquals(PAGINATION_ROWNUM, classifyPagination("`ROWNUM`"))

        // 实现族取生产判据的现算值（而非写死），保证用例盯的是当下真实的实现形态
        val violations = docTableViolations(
            listOf(DocRow(listOf("Oracle"), rownumForm)),
            mapOf("oracle" to oracleImplementationFamily()),
            "自证表",
            ::classifyPagination,
        )
        assertTrue("ROWNUM 写法应被判为与实现不一致：$violations", violations.any { "oracle" in it })
        // 同时确认它**不是**因为「未分档」那条提示才红的——无条件 ROWNUM 是另一种错，提示语不能混
        assertTrue("无条件 ROWNUM 不应被报成「未分档」：$violations", violations.none { "未分档" in it })
    }

    @Test
    fun `漂移自证_Oracle分档写法归分档族且与实现一致`() {
        // T-DialectDocGuardTiering（S2）：文档写成「按 Hibernate 版本分档」——同时提到
        // 5.x → ROWNUM 与 6.x+12c → OFFSET…FETCH——必须判绿、零违规。
        //
        // 两条样本分别复刻文档站两页的 Oracle 行原文（中/英各一），措辞靠 [TIERING_CUES] 命中：
        // 中文页靠「分档」+「Hibernate」+「5.x/6.x」，英文页靠「Version-dependent」+「5.x/6.x」。
        val zhTiered = "按 Hibernate 大版本分档：**5.x（含 `Oracle12cDialect`）** 一律 `ROWNUM` 包装整条语句" +
            "（`SELECT * FROM (…) WHERE ROWNUM <= m`；带 offset 时双层包装、外层 `WHERE rownum_ > n`）；" +
            "**6.x + 12c** 才是 `OFFSET n ROWS FETCH NEXT m ROWS ONLY`（无 offset 时 `FETCH FIRST m ROWS ONLY`）"
        val enTiered = "Version-dependent: **5.x (including `Oracle12cDialect`)** always wraps the whole statement " +
            "with `ROWNUM` (`SELECT * FROM (…) WHERE ROWNUM <= m`; double-wrapped with an outer " +
            "`WHERE rownum_ > n` when there is an offset); **6.x + 12c** uses " +
            "`OFFSET n ROWS FETCH NEXT m ROWS ONLY` (or `FETCH FIRST m ROWS ONLY` when there is no offset)"

        assertEquals(PAGINATION_VERSION_TIERED, classifyPagination(zhTiered))
        assertEquals(PAGINATION_VERSION_TIERED, classifyPagination(enTiered))

        // 归类器认分档 ≠ 与实现一致：必须拿生产判据现算的实现族来比，确实相等才算数
        val actual = oracleImplementationFamily()
        assertEquals("实现按环境分档时应归分档族（由生产判据决定，非写死）", PAGINATION_VERSION_TIERED, actual)

        val violations = docTableViolations(
            listOf(DocRow(listOf("Oracle"), zhTiered), DocRow(listOf("Oracle"), enTiered)),
            mapOf("oracle" to actual),
            "自证表",
            ::classifyPagination,
        )
        assertTrue("分档写法与分档实现一致，不应报任何违规：$violations", violations.isEmpty())
    }

    @Test
    fun `漂移自证_Oracle只写OFFSET_FETCH未分档被抓`() {
        // T-DialectDocGuardTiering（S3）：文档只写 `OFFSET…FETCH`、不提 ROWNUM——这正是文档站
        // **已提交版本**（f83984e 及之前）Oracle 行的原文。实现分档后这种写法漏了 5.x / ≤11g 一整档，
        // 必须红，且失败信息要含「未分档」并给出分档口径。
        //
        // 判红的**不能**靠归类器把它判成 ROWNUM 之类——它就该老老实实归 OFFSET_FETCH，
        // 红在「OFFSET_FETCH ≠ 实现的分档族」上。这样 S3 与 S1 是两条独立的违规路径。
        val zhStale = "`OFFSET n ROWS FETCH NEXT m ROWS ONLY`（无 offset 时 `FETCH FIRST m ROWS ONLY`）"
        val enStale = "`OFFSET n ROWS FETCH NEXT m ROWS ONLY` (or `FETCH FIRST m ROWS ONLY` when there is no offset)"

        assertEquals(PAGINATION_OFFSET_FETCH, classifyPagination(zhStale))
        assertEquals(PAGINATION_OFFSET_FETCH, classifyPagination(enStale))

        val actual = mapOf("oracle" to oracleImplementationFamily())
        // 前置：本用例只在实现确实分档时才有意义；若生产判据退化成单族，下面断言会因无违规而红——
        // 那是如实反映「实现不再分档」，届时应连同本用例一起订正，而不是放宽它
        assertEquals("前置：实现应按环境分档，否则本用例失去意义", PAGINATION_VERSION_TIERED, actual["oracle"])

        val violations = docTableViolations(listOf(DocRow(listOf("Oracle"), zhStale)), actual, "自证表", ::classifyPagination)
        assertTrue("只写 OFFSET…FETCH 应被抓：$violations", violations.any { "oracle" in it })
        assertTrue("失败信息应含「未分档」：$violations", violations.any { "未分档" in it })
        // 分档口径由生产判据现算（见 oracleTieringSummary），至少要点到 ROWNUM 与 OFFSET…FETCH 两族
        val tieringLine = violations.first { "未分档" in it }
        assertTrue("分档口径应点到 ROWNUM：$tieringLine", "ROWNUM" in tieringLine)
        assertTrue("分档口径应点到 OFFSET…FETCH：$tieringLine", "OFFSET…FETCH" in tieringLine)
        assertTrue("分档口径应点到 Hibernate：$tieringLine", "Hibernate" in tieringLine)

        val enViolations = docTableViolations(listOf(DocRow(listOf("Oracle"), enStale)), actual, "自证表", ::classifyPagination)
        assertTrue("英文原文同样应被抓且含「未分档」：$enViolations",
            enViolations.any { "oracle" in it && "未分档" in it })
    }

    @Test
    fun `漂移自证_分档判定不给无措辞的混写放行`() {
        // 归类器「分档」判定要求 ROWNUM 与 FETCH 同在**且**带分档措辞，两个条件各自的反面都要钉住，
        // 否则哪天有人把 [isVersionTiered] 简化成「两词同在」，S1 当场失守而无人察觉。
        //
        // ① 两词同在、无分档措辞 → 不得归分档族（S1 的各种变体）
        assertEquals(PAGINATION_ROWNUM, classifyPagination("`ROWNUM` / `FETCH FIRST`"))
        assertEquals(PAGINATION_ROWNUM, classifyPagination("`ROWNUM` 子查询，或 `FETCH FIRST m ROWS ONLY`"))
        assertEquals(PAGINATION_ROWNUM, classifyPagination("ROWNUM wrapper, or OFFSET n ROWS FETCH NEXT m ROWS ONLY"))
        // ② 有分档措辞、但只写一族 → 不得归分档族（分档族必须两族都写）
        assertEquals(PAGINATION_OFFSET_FETCH, classifyPagination("5.x / 6.x 一律 `OFFSET n ROWS FETCH NEXT m ROWS ONLY`"))
        assertEquals(PAGINATION_ROWNUM, classifyPagination("按 Hibernate 版本分档，一律 `ROWNUM` 包装"))
        assertEquals(PAGINATION_OFFSET_FETCH, classifyPagination("Version-dependent: `FETCH FIRST m ROWS ONLY`"))
        // ③ 其余方言不得被分档判定误伤（它们不写 ROWNUM，分档分支天然不命中）
        assertEquals(PAGINATION_OFFSET_FETCH, classifyPagination("`OFFSET {offset\\|0} ROWS FETCH NEXT count ROWS ONLY`"))
        assertEquals(PAGINATION_MYSQL, classifyPagination("`LIMIT [offset,] count`"))
    }

    @Test
    fun `漂移自证_漏方言被抓`() {
        // 复刻 2026-10-26 的 batch-operation 表：只列了 4 种方言
        val incomplete = listOf(
            DocRow(listOf("MySQL / MariaDB"), "`ON DUPLICATE KEY UPDATE`"),
            DocRow(listOf("PostgreSQL"), "`ON CONFLICT (key) DO UPDATE SET`"),
            DocRow(listOf("SQL Server"), "`MERGE INTO`"),
            DocRow(listOf("Oracle"), "`MERGE INTO`"),
        )
        val actual = mapOf(
            "mysql" to UPSERT_DUP_KEY,
            "mariadb" to UPSERT_DUP_KEY,
            "postgresql" to UPSERT_ON_CONFLICT,
            "sqlserver" to UPSERT_PLAIN_INSERT,
            "oracle" to UPSERT_PLAIN_INSERT,
            "h2" to UPSERT_MERGE_STMT,
        )
        val violations = docTableViolations(incomplete, actual, "自证表", ::classifyUpsert)
        assertTrue("漏方言应被抓：$violations", violations.any { "缺少方言" in it })
        assertTrue("SQL Server 的 MERGE 误报应被抓：$violations", violations.any { "sqlserver" in it })
        assertTrue("Oracle 的 MERGE 误报应被抓：$violations", violations.any { "oracle" in it })
    }

    @Test
    fun `漂移自证_upsert族归错被抓`() {
        // openGauss 那行的「不是 PG 的 ON CONFLICT」不能被归类器误判成 ON_CONFLICT
        assertEquals(UPSERT_DUP_KEY, classifyUpsert("`ON DUPLICATE KEY UPDATE`（不是 PG 的 `ON CONFLICT`）"))
        assertEquals(UPSERT_DUP_KEY, classifyUpsert("`ON DUPLICATE KEY UPDATE` (not PG's `ON CONFLICT`)"))
        assertEquals(UPSERT_PLAIN_INSERT, classifyUpsert("无原生简洁形态，降级纯 INSERT"))
        assertEquals(UPSERT_PLAIN_INSERT, classifyUpsert("No native concise form; degrades to a plain INSERT"))
        assertEquals(UPSERT_MERGE_STMT, classifyUpsert("整语句 `MERGE INTO t (cols) KEY (key) VALUES (...)`"))
        assertEquals(PAGINATION_OFFSET_FETCH, classifyPagination("`OFFSET n ROWS FETCH NEXT m ROWS ONLY`"))
        assertEquals(PAGINATION_MYSQL, classifyPagination("`LIMIT [offset,] count`"))
        assertEquals(PAGINATION_PG, classifyPagination("`LIMIT count OFFSET offset`"))
        // 无条件 ROWNUM 仍判错：实现里的 ROWNUM 是**分档**出的（已知 5.x / 已知 ≤11g），文档把它写成
        // 唯一形态与实现不符，不再落到 UNKNOWN（分档写法见 `漂移自证_Oracle分档写法归分档族且与实现一致`）
        assertEquals(PAGINATION_ROWNUM, classifyPagination("`ROWNUM` / `FETCH FIRST`"))
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 文档表的一行：[dialects] 为方言单元按 `/` 拆开后的原始名，[form] 为形态单元原文。 */
    internal data class DocRow(val dialects: List<String>, val form: String)

    private fun assertDocTable(
        path: String,
        headerFirstCell: String,
        secondHeaderHint: String,
        label: String,
        actual: Map<String, String>,
        classify: (String) -> String,
    ) {
        val docs = docsRoot() ?: return skip("文档站不在场，跳过 $label")
        val file = File(docs, path)
        assertTrue("$path 不存在（文档站结构变了？）", file.isFile)
        val rows = parseMarkdownTable(file.readText(Charsets.UTF_8), headerFirstCell, secondHeaderHint, path)
        val violations = docTableViolations(rows, actual, label, classify)
        assertTrue("$label 与 Dialect 实现不一致：\n  " + violations.joinToString("\n  "), violations.isEmpty())
    }

    /**
     * 解析 Markdown 表格：定位表头行（首格 = [headerFirstCell]），跳过 `|---|` 分隔行，
     * 收集后续以 `|` 开头的行直到空行。
     *
     * **表头定位必须按「单元格精确相等」而非子串包含**：2026-10-26 首版实现用
     * `line.contains("方言") && line.contains("冲突子句")`，结果命中了 batch-operation 里
     * `| \`saveOrUpdate\` | UPSERT | 插入或更新（冲突子句按方言渲染） |` 这条**数据行**——
     * 表头判据本身成了假绿入口（解析到 1 行 `upsert`，然后报「未知方言 upsert」）。
     * 现改为：切出单元格后要求首格等于 [headerFirstCell]、且存在某格等于 [secondHeaderHint]。
     *
     * `\|` 是表格内转义（SQL Server 那行的 `OFFSET {offset\|0}`），先换成占位符再按 `|` 切，
     * 否则会把一个单元格切成两半、形态串位。
     */
    private fun parseMarkdownTable(
        markdown: String,
        headerFirstCell: String,
        secondHeaderHint: String,
        path: String,
    ): List<DocRow> {
        val lines = markdown.lines()
        val headerIdx = lines.indexOfFirst { line ->
            if (!line.trimStart().startsWith("|")) return@indexOfFirst false
            val cells = splitRow(line.trim())
            cells.firstOrNull() == headerFirstCell && cells.any { it == secondHeaderHint }
        }
        if (headerIdx < 0) {
            error("$path 里找不到表头（首格「$headerFirstCell」、某列「$secondHeaderHint」）——表格被改名或删掉了")
        }

        val rows = mutableListOf<DocRow>()
        var i = headerIdx + 1
        if (i < lines.size && lines[i].contains("---")) i++
        while (i < lines.size) {
            val line = lines[i].trim()
            if (!line.startsWith("|")) break
            i++
            val cells = splitRow(line)
            // 两张受检表都是**两列**（方言 / 形态）：方言在第 0 格、形态在第 1 格。
            // 首版按三列取（cells[1]/cells[2]）导致全部「未解析到任何表格行」。
            if (cells.size < 2) continue
            val dialects = cells[0].split('/').map { it.trim() }.filter { it.isNotEmpty() }
            if (dialects.isEmpty()) continue
            rows += DocRow(dialects, cells[1])
        }
        return rows
    }

    private fun splitRow(line: String): List<String> {
        val escaped = line.replace("\\|", "\u0000")
        return escaped.split('|')
            .map { it.replace("\u0000", "\\|").trim() }
            .let { cells ->
                // 首尾各有一个空元素（行以 | 开头、以 | 结尾），去掉
                val trimmed = cells.dropWhile { it.isEmpty() }
                if (trimmed.isNotEmpty() && trimmed.last().isEmpty()) trimmed.dropLast(1) else trimmed
            }
    }

    /**
     * 方言名归一化：剥掉括号限定并去空格小写。
     *
     * 文档里同一方言有多个写法（`OceanBase（MySQL 模式）` / `OceanBase (MySQL mode)`、
     * `DM（达梦）` / `DM (Dameng)`、`KingBase（金仓）` / `KingBase（人大金仓）` / `KingBase`），
     * 而 [Dialect.name] 只有一种。归一化后按同一个键比对。
     */
    internal fun normalizeDialectName(raw: String): String =
        raw.substringBefore('（').substringBefore('(').trim().lowercase().replace(" ", "")

    private fun normalizeForContains(name: String): String =
        name.substringBefore('（').substringBefore('(').trim()

    private fun skip(reason: String) {
        println("[DialectDocTableGuardTest] SKIP: $reason")
    }

    private companion object {
        const val PAGINATION_MYSQL = "LIMIT_n,m"
        const val PAGINATION_PG = "LIMIT_OFFSET"
        const val PAGINATION_OFFSET_FETCH = "OFFSET_FETCH"

        /**
         * 按环境分档的方言族（当前只有 Oracle，T-OracleLimitShape）：实现会按版本环境产出多种形态，
         * 文档必须**同时写出各形态并标明按版本分**才与实现一致。族名由 [oracleImplementationFamily]
         * 直接调生产判据求值得出。
         */
        const val PAGINATION_VERSION_TIERED = "VERSION_TIERED"

        /**
         * 文档把 ROWNUM 写成**无条件/唯一**形态（2026-10-26 的真实错误：Oracle 行写 `` `ROWNUM` / `FETCH FIRST` ``）。
         *
         * 注意口径已随 T-OracleLimitShape 订正：ROWNUM 在实现里**并非不存在**——已知 Hibernate 5.x 或
         * 已知 Oracle ≤11g 时实现就出 ROWNUM 包装。故 [PAGINATION_ROWNUM] 作为**文档族**的含义是
         * 「只写 ROWNUM、不提另一族、不标分档」，与分档的实现不符；它同时也是「实现族」在
         * 生产判据全部答 ROWNUM 时的退化取值（见 [oracleImplementationFamily]）。
         */
        const val PAGINATION_ROWNUM = "ROWNUM_UNSUPPORTED"
        const val PAGINATION_UNKNOWN = "UNKNOWN_PAGINATION"

        /**
         * 分档措辞（入参大写后比对）：版本号记法 / `HIBERNATE` / 中英「分档」「视版本而定」/ `TIER`。
         *
         * 故意收得宽——判分档族的前提是 `ROWNUM` 与 `FETCH` 同在，措辞只是「确认这不是混着写的
         * 旧错误形态」的第二道闸；宽一点只会把确实标了版本的行认成分档，不会放过 S1 的无条件 ROWNUM。
         */
        val TIERING_CUES = listOf("5.X", "6.X", "HIBERNATE", "分档", "TIER", "VERSION-DEPENDENT")

        const val UPSERT_DUP_KEY = "ON_DUPLICATE_KEY"
        const val UPSERT_ON_CONFLICT = "ON_CONFLICT"
        const val UPSERT_MERGE_STMT = "MERGE_STATEMENT"
        const val UPSERT_PLAIN_INSERT = "PLAIN_INSERT"
        const val UPSERT_UNKNOWN = "UNKNOWN_UPSERT"

        /** 带 offset 的分页探针：能同时暴露 `LIMIT n, m` 与 `LIMIT m OFFSET n` 两种族的分歧。 */
        val PAGINATION_PROBE = LimitClause(offset = 5, count = 10)
    }
}
