package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull

/**
 * D303：MPJ_LAMBDA（`MPJLambdaWrapper`）链上 `selectAll` 的**真实 PSI** 端到端用例。
 *
 * 修复前两层问题：
 *  - `ArgResolver` 没有 `selectAll` 的类参规则 → 首参落成类名字面量 ValueArg，不是 EntityRefArg；
 *  - `MpjLambdaConverter.parseSelectAll` 首参完全不读、第二参被当成**列名前缀**拼进 columnName
 *    → `selectAll(AddressEntity.class, "a")` 产出 `t.aid`（该是 `a.id`）。
 *
 * 官方源码（`mybatis-plus-join-core-1.5.8-sources.jar`）：
 *  - `MPJLambdaWrapper.java:187-212`：`selectAll(Class)` / `selectAll(Class, SFunction...)` /
 *    `selectAll(Class, String, SFunction...)` 均转 `Query.super.selectAll(...)`，列取**传入类**、
 *    别名取该类的 index/alias（联表实体即 join 别名）；
 *  - `MPJLambdaWrapper.java:222-224`：无参 `selectAll()` = `selectAll(getEntityClass())`（主表全列）。
 *
 * 夹具形态同 [SelectFilterClassArgPsiTest]：内联伪造 `MPJLambdaWrapper` 的 import（LightPlatform
 * 无 MPJ 依赖索引），实体类在本文件内真实可解析。
 */
class SelectAllChainPsiTest : BasePlatformTestCase() {

    private fun anchorSelectAll(): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "selectAll" }

    /** 解析链 → 转换 → 语句模型（经 MpjLambdaConverter，真实 PSI 全链路）。 */
    private fun statementOf(code: String): SelectStatement {
        myFixture.configureByText("Demo.java", code)
        val located = WrapperLocator.locateWithTable(anchorSelectAll())
        assertNotNull("应定位到 selectAll 所在 wrapper 链", located)
        val table = located!!.table
        assertNotNull("应解析出主表实体", table)
        val converted = ConverterRegistry.convert(located.chain, table!!)
        assertNotNull("MPJLambdaWrapper 链应转换为 SelectStatement", converted)
        return converted as SelectStatement
    }

    /** 主表 UserEntity + 联表 AddressEntity（join 别名 "a"）。 */
    private fun demo(chain: String, prelude: String = ""): String = """
        import com.github.yulichang.wrapper.MPJLambdaWrapper;

        public class Demo {
            public Object query() {
                $prelude
                $chain;
                return mapper.selectJoinList(UserEntity.class, wrapper);
            }

            static class UserEntity {
                private Long id;
                private String name;
            }

            static class AddressEntity {
                private Long id;
                private Long userId;
                private String city;
            }
        }
    """.trimIndent()

    private fun joined(code: String): SelectStatement = statementOf(
        demo(
            """
            MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                .leftJoin(AddressEntity.class, "a", AddressEntity::getUserId, UserEntity::getId)
                .$code
            """.trimIndent(),
        ),
    )

    /** `selectAll(Joined.class)` → 联表实体的列 + **join 别名**（a.xxx），不是主表列。 */
    fun testSelectAllJoinedClassUsesJoinAlias() {
        val statement = joined("selectAll(AddressEntity.class)")
        assertEquals(
            "列集必须是传入类 AddressEntity 的列（不是主表）",
            listOf("id", "user_id", "city"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            "列前缀必须是 join 别名 a（不是主表别名 t）",
            listOf("a", "a", "a"),
            statement.selectColumns.map { it.tableAlias },
        )
        assertEquals(
            """
            SELECT a.id, a.user_id, a.city
            FROM user_entity t
            LEFT JOIN address_entity a ON a.user_id = t.id
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /** `selectAll(Joined.class, "a")` → a.xxx（修复前是 `t.aid` 这类拼坏形态）。 */
    fun testSelectAllJoinedClassWithPrefix() {
        val statement = joined("selectAll(AddressEntity.class, \"a\")")
        assertEquals(
            "列集必须是传入类 AddressEntity 的列",
            listOf("id", "user_id", "city"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            "列前缀必须是字符串别名 a",
            listOf("a", "a", "a"),
            statement.selectColumns.map { it.tableAlias },
        )
        assertEquals(
            """
            SELECT a.id, a.user_id, a.city
            FROM user_entity t
            LEFT JOIN address_entity a ON a.user_id = t.id
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /** `selectAll(Main.class)` → 主表列（回归守卫：不能因修联表而变成 association 列）。 */
    fun testSelectAllMainClassUsesMainAlias() {
        val statement = joined("selectAll(UserEntity.class)")
        assertEquals(
            "列集必须是主表 UserEntity 的列",
            listOf("id", "name"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            "列前缀必须是主表别名 t",
            listOf("t", "t"),
            statement.selectColumns.map { it.tableAlias },
        )
        assertEquals(
            """
            SELECT t.id, t.name
            FROM user_entity t
            LEFT JOIN address_entity a ON a.user_id = t.id
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /** 无参 `selectAll()` → 现状不变（主表全列 + 主表别名；回归守卫）。 */
    fun testNoArgSelectAllKeepsMainTableColumns() {
        val statement = joined("selectAll()")
        assertEquals(
            "无参 selectAll() 是主表全列（MPJLambdaWrapper.java:222-224）",
            listOf("id", "name"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            "列前缀必须是主表别名 t",
            listOf("t", "t"),
            statement.selectColumns.map { it.tableAlias },
        )
        assertEquals(
            """
            SELECT t.id, t.name
            FROM user_entity t
            LEFT JOIN address_entity a ON a.user_id = t.id
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("无参形态不得留痕", emptyList<String>(), statement.unknownMethods)
    }
}
