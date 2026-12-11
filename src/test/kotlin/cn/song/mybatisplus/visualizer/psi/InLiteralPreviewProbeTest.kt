package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.converter.QueryWrapperParser
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertNotNull

/**
 * **读数探针**（不是守卫）：`in(col, 集合字面量)` 在「有没有泛型 × 经 mapper 还是经 service」四种形态下的
 * 端到端产物——`WrapperLocator` 定位结果、`QueryWrapperParser` 条件模型、`SqlPreviewService` 的
 * `sql` / `warning` / `unresolvedParams`。
 *
 * 为什么要它：FR-0051（D331）的两条缺陷**都不体现在单一层**——「值位集合字面量不展开」要看到
 * `conditions` 里的 `Placeholder` 才认得出来，「raw wrapper 无实体」要看到 `preview()==null` 且
 * `warning==null` 才认得出来。守卫只能断言「某条具体行为」，断言不了「这四种形态各自现在长什么样」，
 * 而后者是判断根因、以及后续优化（实体回推）有没有真的生效的依据。
 *
 * 用法：`./gradlew test --tests "…psi.InLiteralPreviewProbeTest" -i 2>&1 | grep '#####'`。
 * 每条读数以 `#####[夹具名]` 开头，便于跨版本 diff 前后对照。
 *
 * 断言口径：**刻意不加断言**。这是探针，红绿没有意义；行为约束在
 * `converter/InCollectionLiteralExpandGuardTest`（D331 T1）与 `ui/SqlPreviewService*`（T3）里。
 * 与 `xml/XmlPreviewParseCostProbeTest`（T-PreviewParseOnce 的读数探针）同一惯例。
 *
 * 已知基线（2026-12-11，master `b795a54ff` + D331 实施前）：
 *  - RAW / RAW+MAPPER / RAW+SERVICE：`table=null`，`preview=false`（`SqlPreviewService:384` 静默 return null）
 *  - GENERIC / GENERIC+MAPPER / GENERIC+SERVICE：`… WHERE Code IN (?)`，`params=["Arrays.asList(\"a\", \"b\")"]`
 *  - 两种泛型形态的 `conditions` 里 `In.values` 都是**单个 Placeholder**，条件行值框因此为空
 */
class InLiteralPreviewProbeTest : BasePlatformTestCase() {

    /** 夹具 ①：raw wrapper + mapper 消费（无 BaseMapper 父链）。 */
    fun testRawMapper() {
        fixture(raw = true, service = false, baseMapper = false)
        dump("RAW")
    }

    /** 夹具 ②：泛型 wrapper + mapper 消费（对照组）。 */
    fun testGenericMapper() {
        fixture(raw = false, service = false, baseMapper = false)
        dump("GENERIC")
    }

    /** 夹具 ③：raw wrapper + mapper 消费 + `BaseMapper<T>` 父链（真实项目形态）。 */
    fun testRawMapperWithBase() {
        fixture(raw = true, service = false, baseMapper = true)
        dump("RAW+MAPPER")
    }

    /** 夹具 ④：泛型 wrapper + `BaseMapper<T>` 父链（对照组）。 */
    fun testGenericMapperWithBase() {
        fixture(raw = false, service = false, baseMapper = true)
        dump("GENERIC+MAPPER")
    }

    /** 夹具 ⑤：raw wrapper + `IService<T>` 服务链消费。 */
    fun testRawService() {
        fixture(raw = true, service = true, baseMapper = false)
        dump("RAW+SERVICE")
    }

    /** 夹具 ⑥：泛型 wrapper + `IService<T>` 服务链消费（对照组）。 */
    fun testGenericService() {
        fixture(raw = false, service = true, baseMapper = false)
        dump("GENERIC+SERVICE")
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun fixture(raw: Boolean, service: Boolean, baseMapper: Boolean) {
        val decl = if (raw) "QueryWrapper qw = new QueryWrapper();" else "QueryWrapper<User> qw = new QueryWrapper<>();"
        val consume = if (service) "userService.list(qw);" else "mapper.selectList(qw);"
        // 服务链形态用自声明的最小 Wrapper/IService 桩，让 qualifier 泛型可解析（真实 MP 的 IService 同构）
        val serviceStubs = if (!service) "" else """
            interface Wrapper<T> {}
            class QueryWrapper<T> implements Wrapper<T> {
                public QueryWrapper<T> in(String column, java.util.Collection<?> values) { return this; }
            }
            interface IService<T> { java.util.List<T> list(Wrapper<T> wrapper); }
            class UserService implements IService<User> {}
        """
        val mapperStubs = if (service) "" else if (baseMapper) """
            interface BaseMapper<T> { java.util.List<T> selectList(QueryWrapper<T> qw); }
            interface UserMapper extends BaseMapper<User> {}
        """ else """
            interface UserMapper { java.util.List<User> selectList(QueryWrapper qw); }
        """
        // 服务链形态自带 QueryWrapper 桩，不能再 import 真实类（会与桩重名）
        val imports = if (service) "" else "import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;"
        myFixture.configureByText(
            "Demo.java",
            """
            $imports
            import java.util.Arrays;

            public class Demo {
                private UserMapper mapper;
                private UserService userService;
                public void query() {
                    $decl
                    qw.in("Code", Arrays.asList("a", "b"));
                    $consume
                }
                $mapperStubs
                $serviceStubs
                static class User { private String code; }
            }
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // 读数
    // ------------------------------------------------------------------

    private fun dump(tag: String) {
        val anchor = consumerAnchor()
        val located = WrapperLocator.locateWithTable(anchor)
        println("#####[$tag] located=${located != null}")
        if (located == null) return
        println("#####[$tag] table=${located.table?.tableName} entity=${located.table?.entityClassName} " +
            "resolutionFailed=${located.entityResolutionFailed}")
        println("#####[$tag] calls=${located.chain.calls.map { it.methodName }}")
        located.chain.calls.forEach { println("#####[$tag] call=${it.methodName} args=${it.args}") }

        val table = located.table
        if (table != null) {
            val parsed = QueryWrapperParser(table).parse(located.chain)
            println("#####[$tag] conditions=${parsed.conditions}")
            println("#####[$tag] parserSql=${SqlGenerator.generate(parsed).oneLine()}")
        } else {
            println("#####[$tag] NO TABLE")
        }

        val result = SqlPreviewService(project).preview(anchor)
        println("#####[$tag] preview=${result != null}")
        if (result == null) return
        println("#####[$tag] sql=${result.sql.oneLine()}")
        println("#####[$tag] warning=${result.warning}")
        println("#####[$tag] params=${result.unresolvedParams}")
        println("#####[$tag] paramTable=${result.paramTable}")
    }

    /** 多行 SQL 压成一行，保证一条读数只占一行（grep 友好、跨版本 diff 友好）。 */
    private fun String.oneLine(): String = replace("\n", " ⏎ ")

    private fun consumerAnchor(): PsiElement {
        val call = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .firstOrNull { it.methodExpression.referenceName in setOf("selectList", "list") }
        assertNotNull("测试文件缺少 selectList / list 消费调用", call)
        return call!!
    }
}