package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L123 守卫**：跨 ORM 域借用命名策略——同一函数名背后是两个上游口径，JPA 域不得用 MP 口径。
 *
 * ## 守什么
 *
 * `NamingStrategy.toSnakeCase` 对齐的是 MyBatis-Plus `StringUtils.camelToUnderline`（每个非首位大写前插
 * `_`：`URL → u_r_l`）；JPA 域该对齐的是 Hibernate `CamelCaseToUnderscoresNamingStrategy`
 * （只在「小写+大写+小写」夹心处插：`URL → url`），仓内对应 `NamingStrategy.hibernateSnakeCase`。
 * 判据：**JPA 域目录（`converter/jpa/`、`psi/jpa/`）里不得调用 MP 口径 `toSnakeCase`**，只许
 * `hibernateSnakeCase`；同一实体字段在两个域得到不同列名，借用错口径就是伪列。
 *
 * ## 判定键＝文件 + 所在函数名 + 被禁口径那一行的代码原文（**不含行号**）
 *
 * 2026-11-30 判据收窄（上一轮审计判定「把不变量换成了写法」）。收窄前的基线键是
 * `".../psi/jpa/JpaEntityResolver.kt:461"` 这种 **`file:line` 字符串**，并做精确等值 + 总数等值：
 * 在 461 行之上插一行注释/import，两处行号一起平移 → 旧条目全 stale、新站点全 extra → 红，
 * 而**没有任何回归**——判据量的是「这段代码在第几行」，不是「JPA 域借没借 MP 口径」。
 *
 * 收窄后的键由三部分组成，行号降级为 [MpCaliberSite.line] 展示字段：
 *  1. **文件**：同一文件里挪动不改键；
 *  2. **所在函数名**（[LessonsSourceScan.enclosingFn] 从源码文本取，复用既有扫描夹具，不另写一套 PSI/正则）：
 *     函数内换行、调整顺序、插空行/注释都不改键；
 *  3. **该行代码原文 trim 后**：口径调用换到别处（=真回归）才改键。
 * 行号只出现在失败消息里。**唯一保留的写法依赖**：同一函数内出现两行**逐字相同**的口径调用时，两个键
 * 不可区分（见「不守什么」第 4 条）。
 *
 * ## 现状＝既有红（2 处，已登记基线 [KNOWN_MP_CALIBER_SITES]）
 *
 * 落地时刻真实树里 JPA 域还有两处 MP 口径（`psi/jpa/JpaEntityResolver.kt` 的表名推断与 `unknown`
 * 兜底）。按实施纪律「不改 `src/main` 凑绿」，这两处登记成**基线**，主用例做双向等值：
 *  - 多出一处 MP 口径 ⇒ 红（新违规不许混进来）；
 *  - 少了一处（有人改对了）⇒ 也红（基线必须同步核销，否则这条债会挂到天荒地老）。
 * 两处都是**表名**推断：`JpaEntityResolver.resolveTargetTableName` 的 `unknown` 兜底与
 * `JpaEntityResolver.inferTableName` 走 MP 口径 `u_r_l_path`，而
 * `JpaMetadataReader.elementEntityTableName` 走 Hibernate 口径 `url_path`——同一实体两条路径给两个表名，
 * 正是 L123 反例②「比全错更隐蔽」的形态。
 *
 * ## 证据（L123，T-GetterNamer 第二轮，2026-11-29，`aaf0a118e`）
 *
 * JPA 域 12 处列名/表名兜底全部调 `toSnakeCase`（MP 口径），`URL` 字段无 `@Column` 时预览 `u_r_l`，
 * 而 Spring Boot 2.6.3 + Hibernate 5.6.4 的真实列名是 `url`（hibernate-core 5.6.4/6.4.10/6.6.45/7.2.4
 * 四版 + Boot 的 SpringPhysicalNamingStrategy 实跑同值）。修法＝新增 `hibernateSnakeCase` 独立函数，
 * 两域各用各的；`toSnakeCase` 原样不动（MP 域行为与 `station_i_d` 断言全部保留）。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不判仓外口径**（SpringPhysicalNamingStrategy 的更多细节、`@Table`/`@Column` 显式值的优先级）：
 *    那是解析侧语义，用真机/多版本读数钉，源码扫描判不了。
 * 2. **不判 `toSnakeCase` 自己的实现**：它是 MP 域正解，改它才是真错（L123 反例①）。
 * 3. **不判其它域**（EasyQuery/Querydsl/MDS 走 MP 口径是对的）：本条只管 JPA 两个目录。
 * 4. **同函数内逐字相同的两行口径调用不可区分**：键里没有行号，两行文本一致即两键一致——此时
 *    总数等值断言（[KNOWN_MP_CALIBER_SITES] 条数 vs 实测条数）会红，方向是「宁可误红不漏报」。
 * 5. **不判「函数名对不对」**：函数改名会让键变化而红，这是刻意的——改名后基线必须重新取证核销，
 *    否则「基线指向的函数已不存在」会静默空转。
 */
class OrmNamingStrategyDomainGuardTest {

    /**
     * 一处 MP 口径调用点。
     *
     * 判定键 = [path] + [fn] + [code]，**行号 [line] 不参与判定**（只用于失败消息定位）。
     *
     * @param path 相对仓库根的显示路径（正斜杠）。
     * @param fn 调用点所在函数名（`LessonsSourceScan.enclosingFn` 的最内层结果；不在任何函数里为 `<顶层>`）。
     * @param code 该行代码原文（只剥注释、保留字符串，trim 后）。
     * @param line 行号（1 基）；基线条目不填——它是展示字段，不该随代码平移而失效。
     */
    internal data class MpCaliberSite(
        val path: String,
        val fn: String,
        val code: String,
        val line: Int? = null,
    ) {
        /** 判定键：文件 + 函数名 + 行原文。行号刻意不在里面。 */
        val key: String get() = "$path :: $fn :: $code"

        override fun toString(): String = if (line == null) key else "$key  (L$line)"
    }

    /**
     * 判定内核：返回 JPA 域里 MP 口径的调用点（未经基线核销的违规点由主用例挑出）。
     *
     * 涂白在函数内做：**判定**用 `codeOnly`（注释与字符串内容涂白，注释里提到的口径不算调用），
     * **判定键**用 `commentFree`（只剥注释、保留字符串，键读起来就是源码那一行）。
     * 两份文本与原文等长、行号一致（`LessonsSourceScan` 的约定），故下标可互查。
     *
     * @param files `(显示路径, 源码原文)`。
     */
    internal fun mpCaliberSites(files: List<Pair<String, String>>): List<MpCaliberSite> {
        val out = ArrayList<MpCaliberSite>()
        for ((path, raw) in files) {
            if (!isJpaDomainPath(path)) continue
            val code = LessonsSourceScan.codeOnly(raw)
            val displayLines = LessonsSourceScan.commentFree(raw).lines()
            val fns = LessonsSourceScan.fnSites(code)
            for (at in LessonsSourceScan.callSitesOf(code, MP_CALIBER)) {
                val line = LessonsSourceScan.lineOf(code, at)
                out += MpCaliberSite(
                    path = path,
                    fn = LessonsSourceScan.enclosingFn(fns, at)?.name ?: TOP_LEVEL,
                    code = displayLines.getOrElse(line - 1) { "" }.trim(),
                    line = line,
                )
            }
        }
        return out
    }

    /** 判定内核：JPA 域里 Hibernate 口径的调用点（正对照：证明合法写法看得见）。 */
    internal fun hibernateCaliberSites(files: List<Pair<String, String>>): List<String> =
        files.filter { (path, _) -> isJpaDomainPath(path) }.flatMap { (path, raw) ->
            val code = LessonsSourceScan.codeOnly(raw)
            LessonsSourceScan.callSitesOf(code, HIBERNATE_CALIBER)
                .map { "$path:${LessonsSourceScan.lineOf(code, it)}" }
        }

    /** 扫描面准入：JPA 域目录（`converter/jpa/` / `psi/jpa/`）。 */
    internal fun isJpaDomainPath(path: String): Boolean =
        path.contains("/converter/jpa/") || path.contains("/psi/jpa/")

    /**
     * 反腐烂：基线里已经修掉（或函数/文件已改名）的条目——改对了就要核销，否则这条债永远挂着。
     *
     * 比对走 [MpCaliberSite.key]（文件 + 函数名 + 行原文），**不看行号**。
     *
     * @param sites 实测站点。
     * @param baseline 基线（默认 [KNOWN_MP_CALIBER_SITES]；自证语料可传合成基线）。
     */
    internal fun staleBaselineSites(
        sites: List<MpCaliberSite>,
        baseline: List<MpCaliberSite> = KNOWN_MP_CALIBER_SITES,
    ): List<MpCaliberSite> {
        val present = sites.map { it.key }.toSet()
        return baseline.filterNot { it.key in present }
    }

    /** 扫描面：`(显示路径, 源码原文)`——涂白交给 [mpCaliberSites]，判定键才拿得到可读的行原文。 */
    private fun mainFiles(): List<Pair<String, String>> =
        LessonsSourceScan.mainSources().map { LessonsSourceScan.display(it) to it.readText() }

    @Test
    fun `JPA域的命名策略不得借用MP口径`() {
        val files = mainFiles()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val jpaFiles = files.filter { (path, _) -> isJpaDomainPath(path) }
        assertTrue(
            "扫描面异常：JPA 域只认出 ${jpaFiles.size} 个文件（应 ≥ 10）——目录改名后判据会整体空转",
            jpaFiles.size >= 10,
        )
        // 正对照（L14 口径）：Hibernate 口径必须真的在用，否则「零违规」与「扫描器瞎了」读数相同
        val hibernate = hibernateCaliberSites(files)
        assertTrue(
            "正对照失败：JPA 域的 `$HIBERNATE_CALIBER(` 只数到 ${hibernate.size} 处（应 ≥ 5）——扫描器失准",
            hibernate.size >= 5,
        )
        val sites = mpCaliberSites(files)
        val baselineKeys = KNOWN_MP_CALIBER_SITES.map { it.key }
        val extra = sites.filter { it.key !in baselineKeys }
        assertTrue(
            "L123：JPA 域新出现 MP 口径 `$MP_CALIBER(`（`URL → u_r_l` 是 MyBatis-Plus 口径，" +
                "Hibernate 是 `URL → url`）——新域接入先取证该 ORM 的上游实现，别按「都是驼峰转下划线」复用。" +
                "违规 ${extra.size} 处（键＝文件::函数名::行原文）：\n" + extra.joinToString("\n"),
            extra.isEmpty(),
        )
        val stale = staleBaselineSites(sites)
        assertTrue(
            "L123 基线反腐烂：这些站点已不再是 MP 口径（或函数/文件已改名），请从 KNOWN_MP_CALIBER_SITES 核销：" +
                "\n" + stale.joinToString("\n"),
            stale.isEmpty(),
        )
        assertEquals(
            "MP 口径站点总数应与基线一致（多一处红、少一处红）——实际 ${sites.map { it.key }}",
            KNOWN_MP_CALIBER_SITES.size,
            sites.size,
        )
    }

    /** 自证：JPA 域的 MP 口径必被点名；枢纽转换器/MP 域自家文件不误报。 */
    @Test
    fun `自证_JPA域借用MP口径必被点名而MP域与枢纽转换器不误报`() {
        val synthetic = """
            package synthetic
            internal fun columnOf(field: String): String = NamingStrategy.toSnakeCase(field)
            internal fun tableOf(cls: String): String = NamingStrategy.hibernateSnakeCase(cls)
        """.trimIndent()
        val jpaHits = mpCaliberSites(listOf(JPA_FILE to synthetic))
        assertEquals("JPA 域的 MP 口径必须被点名（实际 $jpaHits）", 1, jpaHits.size)
        assertEquals("判定键必须带出所在函数名", "columnOf", jpaHits.single().fn)
        assertTrue(
            "Hibernate 口径要被正对照数到",
            hibernateCaliberSites(listOf(JPA_FILE to synthetic)).size == 1,
        )

        val mpDomain = """
            package synthetic
            internal fun columnOf(field: String): String = NamingStrategy.toSnakeCase(field)
        """.trimIndent()
        assertTrue(
            "MP 域（非 jpa 目录）用 MP 口径是正解，不得误报：" +
                "${mpCaliberSites(listOf("src/main/kotlin/x/converter/QuerydslConverter.kt" to mpDomain))}",
            mpCaliberSites(listOf("src/main/kotlin/x/converter/QuerydslConverter.kt" to mpDomain)).isEmpty(),
        )
        // 注释里提到的口径不是调用（涂白口径的实证：KDoc/行注释里写 toSnakeCase 不得计入）
        val commentOnly = """
            package synthetic
            /** 这里刻意提到 NamingStrategy.toSnakeCase(field) 作为反例记载。 */
            internal fun columnOf(field: String): String = NamingStrategy.hibernateSnakeCase(field)
        """.trimIndent()
        assertTrue(
            "注释里提到的 MP 口径不得计为调用点：${mpCaliberSites(listOf(JPA_FILE to commentOnly))}",
            mpCaliberSites(listOf(JPA_FILE to commentOnly)).isEmpty(),
        )
        // 命名策略本体（定义 toSnakeCase 的那份文件）不在 JPA 域，不进面
        assertTrue(
            "命名策略本体不在 JPA 域，不得进面",
            !isJpaDomainPath("src/main/kotlin/cn/song/mybatisplus/visualizer/util/NamingStrategy.kt"),
        )
        assertEquals(
            "基线反腐烂自检：站点与基线一一对应时没有过期条目",
            emptyList<MpCaliberSite>(),
            staleBaselineSites(KNOWN_MP_CALIBER_SITES),
        )
        assertEquals(
            "基线反腐烂自检：改对的条目必须提示核销",
            KNOWN_MP_CALIBER_SITES.size - 1,
            staleBaselineSites(KNOWN_MP_CALIBER_SITES.drop(1)).size,
        )
    }

    /**
     * 自证（本轮收窄的核心语料）：**等价重构不得再红**——行号平移 / 插注释 / 缩进不变的重排都不改判定键；
     * 而**真回归必红**——同函数里新加一处 MP 口径 → extra；改回 Hibernate 口径 → stale。
     */
    @Test
    fun `自证_行号平移与插注释不误报而真新增或真修掉口径仍必红`() {
        val before = """
            package synthetic
            internal object Resolver {
                private fun tableOf(cls: String): String {
                    return NamingStrategy.toSnakeCase(cls)
                }
            }
        """.trimIndent()
        // 等价重构：上方插 4 行（注释 + 空行 + import），口径那一行的缩进与文本完全不变
        val shifted = """
            package synthetic

            import x.NamingStrategy

            // 行号平移：这几行是新增的注释与 import，不该让基线失效
            internal object Resolver {
                private fun tableOf(cls: String): String {
                    return NamingStrategy.toSnakeCase(cls)
                }
            }
        """.trimIndent()
        val base = mpCaliberSites(listOf(JPA_FILE to before))
        val afterShift = mpCaliberSites(listOf(JPA_FILE to shifted))
        assertEquals("行号平移后判定键必须逐字不变（行号不参与判定）", base.map { it.key }, afterShift.map { it.key })
        assertTrue(
            "自证失效：平移后行号其实没变（这条语料没测到平移）：${base.single().line} vs ${afterShift.single().line}",
            base.single().line != afterShift.single().line,
        )
        assertEquals(
            "行号平移后不得出现过期基线条目（收窄前的形态在这里会红）",
            emptyList<MpCaliberSite>(),
            staleBaselineSites(afterShift, base),
        )
        assertEquals(
            "行号平移后不得出现新站点（收窄前的形态在这里会红）",
            emptyList<MpCaliberSite>(),
            afterShift.filter { it.key !in base.map { s -> s.key } },
        )

        // 等价重构②：函数内上方插一条语句（口径那一行的文本不变、只是行号又下移一行）
        val reordered = """
            package synthetic
            internal object Resolver {
                private fun tableOf(cls: String): String {
                    val raw = cls.trim()
                    return NamingStrategy.toSnakeCase(cls)
                }
            }
        """.trimIndent()
        val afterReorder = mpCaliberSites(listOf(JPA_FILE to reordered))
        assertEquals(
            "同函数内插语句（口径那一行文本不变）不得让基线过期",
            emptyList<MpCaliberSite>(),
            staleBaselineSites(afterReorder, base),
        )

        // 真回归①：同一函数里新加一处 MP 口径 → 必须 extra
        val newCall = """
            package synthetic
            internal object Resolver {
                private fun tableOf(cls: String): String {
                    val probe = NamingStrategy.toSnakeCase(cls)
                    return NamingStrategy.toSnakeCase(cls)
                }
            }
        """.trimIndent()
        val extra = mpCaliberSites(listOf(JPA_FILE to newCall)).filter { it.key !in base.map { s -> s.key } }
        assertEquals("同一函数里新加一处 MP 口径必须报红（检测力不许放宽）：$extra", 1, extra.size)
        assertEquals("新站点的判定键要能定位到函数", "tableOf", extra.single().fn)

        // 真回归②：换成别的口径（hibernateSnakeCase）→ 基线必须过期，要求核销
        val fixed = """
            package synthetic
            internal object Resolver {
                private fun tableOf(cls: String): String {
                    return NamingStrategy.hibernateSnakeCase(cls)
                }
            }
        """.trimIndent()
        assertEquals(
            "改回 Hibernate 口径后基线条目必须提示核销（反腐烂方向）",
            1,
            staleBaselineSites(mpCaliberSites(listOf(JPA_FILE to fixed)), base).size,
        )

        // 真回归③：搬到另一个函数（键里的函数名变了）→ 旧键过期 + 新键 extra，两个方向都红
        val movedToOtherFn = """
            package synthetic
            internal object Resolver {
                private fun tableOf(cls: String): String = cls

                private fun legacyTableOf(cls: String): String {
                    return NamingStrategy.toSnakeCase(cls)
                }
            }
        """.trimIndent()
        val afterMove = mpCaliberSites(listOf(JPA_FILE to movedToOtherFn))
        assertEquals("换函数后旧键必须过期", 1, staleBaselineSites(afterMove, base).size)
        assertEquals(
            "换函数后必须出现新键",
            1,
            afterMove.filter { it.key !in base.map { s -> s.key } }.size,
        )
    }

    private companion object {
        /** MP 口径（MyBatis-Plus `StringUtils.camelToUnderline`：`URL → u_r_l`）。 */
        val MP_CALIBER = "toSnakeCase"

        /** Hibernate 口径（`CamelCaseToUnderscoresNamingStrategy`：`URL → url`）。 */
        val HIBERNATE_CALIBER = "hibernateSnakeCase"

        /** 调用点不在任何函数体里时的展示名（类级属性初始化器等）。 */
        const val TOP_LEVEL = "<顶层>"

        /** 自证语料用的合成 JPA 域路径。 */
        const val JPA_FILE = "src/main/kotlin/x/converter/jpa/Syn.kt"

        /**
         * 落地时刻的既有红基线（2 处，`psi/jpa/JpaEntityResolver.kt` 的表名推断）。
         *
         * 按实施纪律「既有红如实登记、不改 `src/main` 凑绿」落表；改对了要同步核销（见主用例反腐烂断言）。
         *
         * **键＝文件 + 所在函数名 + 该行代码原文（trim），行号不参与判定**（2026-11-30 判据收窄）——
         * 在这两行之上插注释/import 造成的行号平移不再让基线失效。
         */
        val KNOWN_MP_CALIBER_SITES = listOf(
            MpCaliberSite(
                path = "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/JpaEntityResolver.kt",
                fn = "resolveTargetTableName",
                code = """val className = targetClass.name ?: return NamingStrategy.toSnakeCase("unknown")""",
            ),
            MpCaliberSite(
                path = "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/JpaEntityResolver.kt",
                fn = "inferTableName",
                code = "NamingStrategy.toSnakeCase(className)",
            ),
        )
    }
}
