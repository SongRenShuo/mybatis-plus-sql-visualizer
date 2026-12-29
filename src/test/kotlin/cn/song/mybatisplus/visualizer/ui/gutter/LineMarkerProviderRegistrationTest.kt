// K2J-Sync182 遗留（禁改区，不硬修）：kotlin-optional.xml 中 SqlGutterLineMarkerProvider 的
// language 写成大写 Kotlin（master 为小写 kotlin）；META-INF 属本轮禁改目录，留待主控统一订正。
package cn.song.mybatisplus.visualizer.ui.gutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-LineMarkerRegistrationGuard：**lineMarker provider 注册门禁（表驱动）**。
 *
 * ## 为什么需要（空绿的实证）
 *
 * `ui/gutter/` 下 26 个 provider、27 条注册项，约 271 例测试**绝大多数直接 `new Provider()`**
 * （不经平台扩展点）。这种测法只证明「判定逻辑对」，不证明「它在真机上被注册过」——
 * `T-DemoPreviewAnchorGuard` D3 的反向验证是直接证据：把 `kotlin-optional.xml` 里
 * `CustomDaoHqlKotlinGutterLineMarkerProvider` 的注册**整段删掉**，该类的 6 个用例**仍然全绿**。
 * 注册掉了＝真机零入口，测试却一无所知。
 *
 * 故本类把「注册面」做成一张表：每行一条 `(实现类全限定名, 描述文件, 期望 language)`，
 * 逐行回读描述文件核对。[CustomDaoHqlKotlinGutterLineMarkerProviderTest] 与
 * [MapperPreviewProviderOrderGuardTest] 的读取逻辑收敛到本类的判定内核
 * [LineMarkerRegistrationCensus]，全仓只剩一份「读描述文件找注册块」的实现。
 *
 * ## 类名刻意不带 `Guard`
 *
 * `GuardSelfTestCoverageMetaGuardTest` 的「磁盘守卫类必须全部登记」按**文件名**筛
 * （`base.contains("Guard") || base.endsWith("SourceScanTest")`），命中即强制登记进 `GUARD_CLASSES`
 * 并按 `:252`/`:444` 配自证语料与 `DecisionFn`。本类刻意起名 `...RegistrationTest`
 * （判据 §四 风险 1）：代价是不在元门禁的保护网里，收益是不必把 27 行表拆成 27 条登记项。
 * **改名会连带要求登记**，改之前先读计划 §四。
 *
 * ## 自证语料（防空绿）
 *
 * 三条判定口径各有反向语料（见 `自证_…` 用例）：①注册完全缺失；②`language` 写错；
 * ③FQN **只出现在 XML 注释里**（专钉「剥注释」）；另加 ⑤ 前缀串号（`CustomDaoHqlGutterLineMarkerProvider`
 * 是 `CustomDaoHqlKotlinGutterLineMarkerProvider` 的前缀）与 ④ 正确形态零违规。
 */
/**
 * k2j 适配注（T-SyncK2JMaster182 车道C 测试缺口收口）：
 * 生产树为 src/main/java（.java）——本表判定只读 META-INF 描述文件，与源码语言无关，整表直取。
 * **依赖主控 EP 批**：master 的 25 行表含 HqlDefinitionSite / HqlForwardedCallSite /
 * IbatisCallSitePreview（plugin.xml 三条）与 kotlin-optional.xml 的 CustomDaoHqlKotlin（小写 kotlin）；
 * k2j 树当前描述文件 22+1 条，EP 由主控统一落（见 .wt-laneC LANE-REPORT §二）——EP 落地前
 * 本类主门禁红是**预期态**（登记待合并依赖，不是误报）。
 */
class LineMarkerProviderRegistrationTest {

    /** 一条期望注册：[descriptor] 里的 `implementationClass="[implementationClass]"` 必须挂 [language]。 */
    private data class Reg(val implementationClass: String, val descriptor: String, val language: String)

    private companion object {
        /** 26 个 provider 全在同一个包里。 */
        const val GUTTER_PKG = "cn.song.mybatisplus.visualizer.ui.gutter."

        const val MAIN = "META-INF/plugin.xml"

        /** Kotlin 可选依赖描述文件（`plugin.xml` 里 `optional="true" config-file="kotlin-optional.xml"` 声明）。 */
        const val KOTLIN = "META-INF/kotlin-optional.xml"

        /**
         * 注册面全表：`plugin.xml` 25 行 + `kotlin-optional.xml` 2 行 = **27 行**。
         *
         * 顺序照描述文件里的出现顺序（不是字母序），便于人眼对账；判定本身与顺序无关
         * （顺序语义归 [MapperPreviewProviderOrderGuardTest]）。
         */
        val REGISTRATIONS = listOf(
            // ---------- plugin.xml（25 条）----------
            Reg(GUTTER_PKG + "SqlGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "AnnotationSqlGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "XmlSqlGutterLineMarkerProvider", MAIN, "XML"),
            Reg(GUTTER_PKG + "MapperXmlToJavaLineMarkerProvider", MAIN, "XML"),
            Reg(GUTTER_PKG + "MapperMethodPreviewLineMarkerProvider", MAIN, "JAVA"),
            // T-FR0063CallSitePreview：MyBatis Mapper 调用处（上一层）预览图标，紧邻定义处预览注册
            Reg(GUTTER_PKG + "MapperCallSitePreviewLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "MapperJavaToXmlLineMarkerProvider", MAIN, "JAVA"),
            // FR-0063：调用处（上一层）跳转图标（Service 调用 Mapper 接口方法 → XML 语句，默认关）
            Reg(GUTTER_PKG + "MapperCallSiteToXmlLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "PagesXmlGutterLineMarkerProvider", MAIN, "XML"),
            Reg(GUTTER_PKG + "HbmNamedQueryGutterLineMarkerProvider", MAIN, "XML"),
            Reg(GUTTER_PKG + "XmlInlineSqlGutterLineMarkerProvider", MAIN, "XML"),
            Reg(GUTTER_PKG + "IbatisXmlGutterLineMarkerProvider", MAIN, "XML"),
            Reg(GUTTER_PKG + "JpaGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "JpqlGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "CriteriaQueryGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "HqlGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "CustomDaoHqlGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "HqlDefinitionSiteGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "JdbcTemplateSqlGutterLineMarkerProvider", MAIN, "JAVA"),
            // T-HqlPassthroughPreview 券2（D1）：HQL 经泛型 helper 透传的调用行预览（只走慢趟）
            Reg(GUTTER_PKG + "HqlForwardedCallSiteGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "NamedQueryGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "StringSqlMethodGutterLineMarkerProvider", MAIN, "JAVA"),
            Reg(GUTTER_PKG + "IbatisXmlToJavaLineMarkerProvider", MAIN, "XML"),
            Reg(GUTTER_PKG + "IbatisJavaToXmlLineMarkerProvider", MAIN, "JAVA"),
            // T-CallSitePreview T1（车道 A）：调用处（上一层）预览 SQL 图标，紧跟定义处 provider 之后注册
            Reg(GUTTER_PKG + "IbatisCallSitePreviewLineMarkerProvider", MAIN, "JAVA"),
            // ---------- kotlin-optional.xml（2 条，均小写 kotlin = 真机语言 ID）----------
            // 大写 "Kotlin" 是已实证的真机零图标根因，不得写进期望值（见下方「自证_真机语言ID」用例）。
            Reg(GUTTER_PKG + "SqlGutterLineMarkerProvider", KOTLIN, "kotlin"),
            Reg(GUTTER_PKG + "CustomDaoHqlKotlinGutterLineMarkerProvider", KOTLIN, "kotlin"),
        )
    }

    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    /**
     * 主门禁：表里的注册项必须**逐条**在对应描述文件里出现，且 language 与表一致（条数不写死：增删注册只改 [REGISTRATIONS]，用例名与说明不跟着漂）。
     *
     * 违规**一次性收集**再 assert（不在第一条就中断）：摘掉两条注册时应当一眼看到两条，
     * 而不是修一条跑一次。文本形如：
     *  - `plugin.xml: 缺 cn.…CustomDaoHqlGutterLineMarkerProvider（期望 language=kotlin）`
     *  - `plugin.xml: cn.…X language=Kotlin，期望 JAVA`
     */
    @Test
    fun `注册表每条注册项必须逐条出现在描述文件里且language与表一致`() {
        val problems = REGISTRATIONS.flatMap { reg ->
            LineMarkerRegistrationCensus.problems(reg.descriptor, reg.implementationClass, reg.language)
        }
        assertTrue(
            "lineMarker provider 注册面缺项/错项（真机上＝图标整块不亮，而直接 new 的裸测依旧全绿）：\n" +
                problems.joinToString("\n") { "  - $it" } +
                "\n修法：① 注册被摘了就把描述文件补回去；② 确实要下线 provider 时同步删本表对应行" +
                "（表的行数与描述文件的注册项数由下一条用例对账）。",
            problems.isEmpty(),
        )
    }

    /**
     * 表覆盖度自检：**表行数 == 两个描述文件里 `<codeInsight.lineMarkerProvider` 出现次数之和**。
     *
     * 防的是「新增 provider 忘了加表行」——那时主门禁仍然全绿，但新 provider 整个脱离覆盖
     * （计划 §四 风险 3）。同时钉住「同一行不重复登记」（去重后行数必须不变，否则重复行会顶替
     * 一条漏行让行数仍然对上）。
     */
    @Test
    fun `表行数等于描述文件里的注册项总数_防新增provider漏登记`() {
        val counted = listOf(MAIN, KOTLIN).associateWith { LineMarkerRegistrationCensus.registrationCount(it) }
        val inTable = REGISTRATIONS.groupingBy { it.descriptor }.eachCount()
        val distinct = REGISTRATIONS.map { it.implementationClass to it.descriptor }.toSet()

        assertEquals(
            "同一 (实现类, 描述文件) 在表里重复登记——重复行会顶替一条漏行，让行数对账假绿：" +
                "${REGISTRATIONS.map { it.implementationClass to it.descriptor }}",
            REGISTRATIONS.size,
            distinct.size,
        )
        assertEquals(
            "表行数与描述文件注册项数不符（逐文件对账）：表 $inTable vs 描述文件 $counted。" +
                "新增/下线 provider 时必须同步本表的 $MAIN / $KOTLIN 行。",
            counted,
            inTable,
        )
        // 当前注册面读数：27 条（FR-0063 两条车道各新增 1 个 provider：
        // MapperCallSiteToXmlLineMarkerProvider / MapperCallSitePreviewLineMarkerProvider）。
        // 改这个数字＝一次有意的注册面变更（照上一条用例的修法说明同步表行）。
        assertEquals("当前 lineMarker 注册面读数（plugin.xml 25 + kotlin-optional.xml 2）", 27, counted.values.sum())
    }

    /**
     * 自证语料：把合成 XML 喂给同一判定内核，异常形态必须各报 1 条、正确形态必须 0 条。
     *
     * 没有这条，判定内核退化成「恒空列表」时主门禁仍然全绿——本类自己就成了空绿
     * （同 `DynamicEpComplianceGuardTest` / `GuardSelfTestCoverageMetaGuardTest` 的自证口径）。
     */
    @Test
    fun `自证_合成语料三种错形态各报一条_正确形态零违规`() {
        val fqn = GUTTER_PKG + "SyntheticLineMarkerProvider"
        val label = "synthetic.xml"

        // ① 注册完全缺失
        val missing = LineMarkerRegistrationCensus.inspect(
            "<idea-plugin><extensions defaultExtensionNs=\"com.intellij\"/></idea-plugin>",
            label,
            fqn,
            "JAVA",
        )
        assertEquals("注册完全缺失必须报恰 1 条：$missing", 1, missing.size)
        assertTrue("缺失文本要点名 FQN 与期望 language：$missing", missing.single().contains(fqn) && missing.single().contains("JAVA"))

        // ② language 写错（刻意用大写 Kotlin 冒充期望 JAVA 的注册：大写形态本身是已实证的真机零图标根因，
        //    这里只作为「错 language」语料保留，不是任何一侧的期望值）
        val wrongLanguage = LineMarkerRegistrationCensus.inspect(
            "<extensions><codeInsight.lineMarkerProvider language=\"Kotlin\" implementationClass=\"$fqn\"/></extensions>",
            label,
            fqn,
            "JAVA",
        )
        assertEquals("language 写错必须报恰 1 条：$wrongLanguage", 1, wrongLanguage.size)
        assertTrue(
            "文本必须同时给出期望与实际：$wrongLanguage",
            wrongLanguage.single().contains("Kotlin") && wrongLanguage.single().contains("JAVA"),
        )

        // ③ FQN 只出现在 XML 注释里（专钉「先剥注释再匹配」）
        val commentedOut = LineMarkerRegistrationCensus.inspect(
            """
            <extensions>
                <!-- 注意：本条已下线，勿当成有效注册
                <codeInsight.lineMarkerProvider language="JAVA" implementationClass="$fqn"/>
                -->
            </extensions>
            """.trimIndent(),
            label,
            fqn,
            "JAVA",
        )
        assertEquals("注释里的注册不算注册，必须报恰 1 条缺失：$commentedOut", 1, commentedOut.size)

        // ④ 正确形态必须 0 违规（否则反向语料可能是「内核恒报错」的假红）
        val correct = LineMarkerRegistrationCensus.inspect(
            "<extensions><codeInsight.lineMarkerProvider language=\"JAVA\" implementationClass=\"$fqn\"/></extensions>",
            label,
            fqn,
            "JAVA",
        )
        assertEquals("正确形态必须零违规：$correct", 0, correct.size)
    }

    /**
     * 自证（真实描述文件版）：**前缀类名不得串号**。
     *
     * `CustomDaoHqlGutterLineMarkerProvider` 是 `CustomDaoHqlKotlinGutterLineMarkerProvider` 的前缀，
     * `kotlin-optional.xml` 的注释里又正好提到前者的**裸类名**。裸 `contains` / 裸 `indexOf` 在
     * 这里会同时踩两个坑：注释命中 + 前缀命中。本用例喂**真实文件**，要求内核照旧报缺失。
     */
    @Test
    fun `自证_前缀类名与注释里的裸类名都不得被当成注册`() {
        val javaEntry = LineMarkerRegistrationCensus.problems(
            KOTLIN,
            GUTTER_PKG + "CustomDaoHqlGutterLineMarkerProvider",
            "kotlin",
        )
        assertEquals(
            "kotlin-optional.xml 只注册 Kotlin 变体；注释里的裸类名与 FQN 前缀都不算注册：$javaEntry",
            1,
            javaEntry.size,
        )
        assertTrue("违规文本应是「缺」：$javaEntry", javaEntry.single().contains("缺"))
    }

    /**
     * 反向判据（真机语言 ID，**可证伪**）：真实 `kotlin-optional.xml` 必须只认小写 `kotlin`；
     * 同一文件按大写 `Kotlin` 核对必须**恰报 1 条**。
     *
     * 背景：2026-12-05 真机零图标根因就是描述文件写了 `language="Kotlin"`（大写 K），
     * 而平台语言 ID 大小写敏感、Kotlin 插件自身注册一律小写 `kotlin`。此前本表的两行期望值
     * 也写成 `"Kotlin"`，与错误 xml 自对账全绿——所以这里刻意把大写留作**必须判红的反例**，
     * 与主门禁的小写期望值配对。若内核被改成大小写不敏感，本用例红；若 xml 退回大写，
     * 主门禁与本用例同时红。两条路都堵住「自己跟自己对账」。
     */
    @Test
    fun `自证_真机语言ID必须小写kotlin_大写Kotlin写法必须判红`() {
        val impls = listOf(
            GUTTER_PKG + "SqlGutterLineMarkerProvider",
            GUTTER_PKG + "CustomDaoHqlKotlinGutterLineMarkerProvider",
        )
        for (impl in impls) {
            val real = LineMarkerRegistrationCensus.problems(KOTLIN, impl, "kotlin")
            assertTrue("真机口径小写 kotlin 必须零违规：$impl / $real", real.isEmpty())

            val uppercase = LineMarkerRegistrationCensus.problems(KOTLIN, impl, "Kotlin")
            assertEquals(
                "同一真实文件按大写 Kotlin 核对必须恰报 1 条（否则又变成拿错字面量自对账）：$impl / $uppercase",
                1,
                uppercase.size,
            )
            assertTrue(
                "违规文本必须同时给出实际 kotlin 与期望 Kotlin：$uppercase",
                uppercase.single().contains("language=kotlin") && uppercase.single().contains("期望 Kotlin"),
            )
        }
    }
}

/**
 * 表驱动注册门禁的**判定内核**（本类主门禁用，[CustomDaoHqlKotlinGutterLineMarkerProviderTest] 与
 * [MapperPreviewProviderOrderGuardTest] 收敛后共用——全仓只留这一份「读描述文件找注册块」的实现）。
 *
 * ## 三条口径（每条都有踩过的坑，改之前先读）
 *
 * 1. **classloader 资源**读（`getResourceAsStream`），不用 `File("src/main/resources/…")`——
 *    不依赖测试工作目录（`MapperPreviewProviderOrderGuardTest` 旧写法依赖 `user.dir`）。
 *    取不到直接 `checkNotNull` 抛错：读不到只意味着主资源没进测试 classpath，**必须红**，
 *    绝不能退化成空集合（那样门禁会静默全绿）。
 * 2. **先剥 XML 注释**再匹配。描述文件里大量注释拿类名当行文示例
 *    （`kotlin-optional.xml` 注释里就写着 `CustomDaoHqlGutterLineMarkerProvider`），
 *    不剥注释会把说明文字当成有效注册（假绿；`MapperPreviewProviderOrderGuardTest.kt` 旧注释已记此教训）。
 * 3. 只按 **`implementationClass="<FQN>"`** 定位注册块，不认裸类名——
 *    `CustomDaoHqlGutterLineMarkerProvider` 是 `CustomDaoHqlKotlinGutterLineMarkerProvider` 的前缀，
 *    裸名匹配会串号到另一个 provider 的注册上。
 */
internal object LineMarkerRegistrationCensus {

    /** XML 注释（跨行）。 */
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)

    /**
     * 一条 `<codeInsight.lineMarkerProvider …>` 的**元素头**：`[^>]` 不跨 `>`，
     * 故贪婪匹配也只会停在同一个元素的结束尖括号，不会吃到下一条注册。
     */
    private const val ELEMENT_HEAD = """<codeInsight\.lineMarkerProvider\b"""

    /** 读描述文件原文（classloader 资源；取不到即抛错＝红）。 */
    fun rawDescriptor(resource: String): String =
        checkNotNull(javaClass.classLoader.getResourceAsStream(resource)) {
            "取不到 $resource —— 主资源未进测试 classpath（读取失败必须红，不能退化成空集合让门禁全绿）"
        }.use { it.readBytes().toString(Charsets.UTF_8) }

    /** 剥掉注释后的描述文件正文（顺序语义与存在性判定都在这个正文上做）。 */
    fun strippedDescriptor(resource: String): String = COMMENT.replace(rawDescriptor(resource), "")

    /** 描述文件里 `<codeInsight.lineMarkerProvider` 的**注册项条数**（表覆盖度对账用）。 */
    fun registrationCount(resource: String): Int =
        Regex(ELEMENT_HEAD).findAll(strippedDescriptor(resource)).count()

    /**
     * 描述文件里注册过的实现类全限定名，**按文档顺序**（供 [MapperPreviewProviderOrderGuardTest] 判顺序）。
     */
    fun registeredImplementationClasses(resource: String): List<String> =
        Regex("""$ELEMENT_HEAD[^>]*implementationClass="([^"]+)"""")
            .findAll(strippedDescriptor(resource))
            .map { it.groupValues[1] }
            .toList()

    /** 核对一条期望注册（读真实描述文件）。返回违规文本列表，空 = 通过。 */
    fun problems(resource: String, implementationClass: String, expectedLanguage: String): List<String> =
        inspect(rawDescriptor(resource), resource.substringAfterLast('/'), implementationClass, expectedLanguage)

    /**
     * 判定内核本体（合成 XML 直接喂进来，自证语料走这条）。
     *
     * 返回**全部**违规文本而不是异常/布尔：调用方一次性 assert 出所有缺口。
     */
    fun inspect(
        rawXml: String,
        label: String,
        implementationClass: String,
        expectedLanguage: String,
    ): List<String> {
        val actual = registeredLanguages(COMMENT.replace(rawXml, ""), implementationClass)
        return when {
            actual.isEmpty() ->
                listOf("$label: 缺 $implementationClass（期望 language=$expectedLanguage）")

            expectedLanguage !in actual ->
                listOf("$label: $implementationClass language=${actual.joinToString("/")}，期望 $expectedLanguage")

            else -> emptyList()
        }
    }

    /** 该实现类在（已剥注释的）正文里的所有注册 `language`；没标 language 的注册记为 `(未标 language)`。 */
    private fun registeredLanguages(stripped: String, implementationClass: String): List<String> =
        Regex("""$ELEMENT_HEAD([^>]*?)implementationClass="${Regex.escape(implementationClass)}"""")
            .findAll(stripped)
            .map { match ->
                Regex("""language="([^"]*)"""")
                    .find(match.groupValues[1])
                    ?.groupValues?.get(1)
                    ?: "(未标 language)"
            }
            .toList()
}
