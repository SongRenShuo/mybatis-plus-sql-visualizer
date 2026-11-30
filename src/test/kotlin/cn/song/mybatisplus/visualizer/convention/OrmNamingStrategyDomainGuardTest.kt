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
 * ## 现状＝既有红（2 处，已登记基线 [KNOWN_MP_CALIBER_SITES]）
 *
 * 落地时刻真实树里 JPA 域还有两处 MP 口径（`psi/jpa/JpaEntityResolver.kt` 的表名推断与 `unknown`
 * 兜底）。按实施纪律「不改 `src/main` 凑绿」，这两处登记成**基线**，主用例做双向等值：
 *  - 多出一处 MP 口径 ⇒ 红（新违规不许混进来）；
 *  - 少了一处（有人改对了）⇒ 也红（基线必须同步核销，否则这条债会挂到天荒地老）。
 * 两处都是**表名**推断：`JpaEntityResolver.inferTableName` 走 MP 口径 `u_r_l_path`，而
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
 */
class OrmNamingStrategyDomainGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的 MP 口径调用点（未经基线核销的违规点集合）。
     *
     * @param files `(显示路径, 涂白后源码)`。
     */
    internal fun mpCaliberSites(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (!isJpaDomainPath(path)) continue
            for (site in LessonsSourceScan.callSitesOf(code, MP_CALIBER)) {
                out += "$path:${LessonsSourceScan.lineOf(code, site)}"
            }
        }
        return out
    }

    /** 判定内核：JPA 域里 Hibernate 口径的调用点（正对照：证明合法写法看得见）。 */
    internal fun hibernateCaliberSites(files: List<Pair<String, String>>): List<String> =
        files.filter { (path, _) -> isJpaDomainPath(path) }.flatMap { (path, code) ->
            LessonsSourceScan.callSitesOf(code, HIBERNATE_CALIBER)
                .map { "$path:${LessonsSourceScan.lineOf(code, it)}" }
        }

    /** 扫描面准入：JPA 域目录（`converter/jpa/` / `psi/jpa/`）。 */
    internal fun isJpaDomainPath(path: String): Boolean =
        path.contains("/converter/jpa/") || path.contains("/psi/jpa/")

    /** 反腐烂：基线里已经修掉的条目（改对了就要核销，否则这条债永远挂着）。 */
    internal fun staleBaselineSites(sites: List<String>): List<String> = KNOWN_MP_CALIBER_SITES.filterNot { it in sites }

    @Test
    fun `JPA域的命名策略不得借用MP口径`() {
        val files = LessonsSourceScan.mainTexts()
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
        val sites = mpCaliberSites(files).sorted()
        val extra = sites - KNOWN_MP_CALIBER_SITES.toSet()
        assertTrue(
            "L123：JPA 域新出现 MP 口径 `$MP_CALIBER(`（`URL → u_r_l` 是 MyBatis-Plus 口径，" +
                "Hibernate 是 `URL → url`）——新域接入先取证该 ORM 的上游实现，别按「都是驼峰转下划线」复用。" +
                "违规 ${extra.size} 处：\n" + extra.joinToString("\n"),
            extra.isEmpty(),
        )
        val stale = staleBaselineSites(sites)
        assertTrue(
            "L123 基线反腐烂：这些站点已不再是 MP 口径，请从 KNOWN_MP_CALIBER_SITES 核销：\n" + stale.joinToString("\n"),
            stale.isEmpty(),
        )
        assertEquals(
            "MP 口径站点总数应与基线一致（多一处红、少一处红）——实际 $sites",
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
        val jpaHits = mpCaliberSites(listOf("src/main/kotlin/x/converter/jpa/Syn.kt" to LessonsSourceScan.codeOnly(synthetic)))
        assertEquals("JPA 域的 MP 口径必须被点名（实际 $jpaHits）", 1, jpaHits.size)
        assertTrue(
            "Hibernate 口径要被正对照数到",
            hibernateCaliberSites(
                listOf("src/main/kotlin/x/converter/jpa/Syn.kt" to LessonsSourceScan.codeOnly(synthetic)),
            ).size == 1,
        )

        val mpDomain = """
            package synthetic
            internal fun columnOf(field: String): String = NamingStrategy.toSnakeCase(field)
        """.trimIndent()
        assertTrue(
            "MP 域（非 jpa 目录）用 MP 口径是正解，不得误报：" +
                "${mpCaliberSites(listOf("src/main/kotlin/x/converter/QuerydslConverter.kt" to LessonsSourceScan.codeOnly(mpDomain)))}",
            mpCaliberSites(
                listOf("src/main/kotlin/x/converter/QuerydslConverter.kt" to LessonsSourceScan.codeOnly(mpDomain)),
            ).isEmpty(),
        )
        // 命名策略本体（定义 toSnakeCase 的那份文件）不在 JPA 域，不进面
        assertTrue(
            "命名策略本体不在 JPA 域，不得进面",
            !isJpaDomainPath("src/main/kotlin/cn/song/mybatisplus/visualizer/util/NamingStrategy.kt"),
        )
        assertEquals(
            "基线反腐烂自检：站点与基线一一对应时没有过期条目",
            emptyList<String>(),
            staleBaselineSites(KNOWN_MP_CALIBER_SITES),
        )
        assertEquals(
            "基线反腐烂自检：改对的条目必须提示核销",
            KNOWN_MP_CALIBER_SITES.size - 1,
            staleBaselineSites(KNOWN_MP_CALIBER_SITES.drop(1)).size,
        )
    }

    private companion object {
        /** MP 口径（MyBatis-Plus `StringUtils.camelToUnderline`：`URL → u_r_l`）。 */
        val MP_CALIBER = "toSnakeCase"

        /** Hibernate 口径（`CamelCaseToUnderscoresNamingStrategy`：`URL → url`）。 */
        val HIBERNATE_CALIBER = "hibernateSnakeCase"

        /**
         * 落地时刻的既有红基线（2 处，`psi/jpa/JpaEntityResolver.kt` 的表名推断）。
         *
         * 按实施纪律「既有红如实登记、不改 `src/main` 凑绿」落表；改对了要同步核销（见主用例反腐烂断言）。
         */
        val KNOWN_MP_CALIBER_SITES = listOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/JpaEntityResolver.kt:461",
            "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/JpaEntityResolver.kt:766",
        )
    }
}
