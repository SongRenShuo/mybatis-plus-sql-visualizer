package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D304：`select(Class, Predicate)` 的**真实 PSI** 端到端用例（白/黑名单）。
 *
 * 缺陷形态（D298 只改了 `QueryWrapperParser` 的 `select` 分支，`ArgResolver` 没有对应的
 * 类参/谓词规则）：
 *  - 真实 PSI 下首参 `AddressEntity.class` 走兜底 → `ValueArg(Literal("AddressEntity"))`，
 *    第二参 lambda 走兜底 → `NestedArg`；两个 `as?` 都拿不到 → 落 `selectColumnArgs`
 *    → 首参变 `ColumnRef("AddressEntity")`（伪列 `SELECT AddressEntity`）、谓词整段丢。
 *  - 同一分支服务两处官方入口：MP 本体 `QueryWrapper.select(Class, Predicate)`（3.4.3.2+）与
 *    MPJ 的 `select(Class, Predicate)`（已标 @Deprecated 但仍可用），都不能静默出错。
 *
 * 夹具形态同 [SelectFilterClassArgPsiTest]：内联伪造 Wrapper 的 import（LightPlatform 无
 * MP/MPJ 依赖索引），实体类在本文件内真实可解析；全程走 `WrapperLocator` →
 * `ConverterRegistry` → `SqlGenerator`，不手工构造 `WrapperArg`（D294/D298 教训：
 * 夹具可达 ≠ 真实可达）。
 */
class SelectClassPredicatePsiTest : BasePlatformTestCase() {

    private fun anchorSelect(): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "select" }

    /** 解析链 → 转换 → 语句模型（经 ConverterRegistry，真实 PSI 全链路）。 */
    private fun statementOf(code: String): SelectStatement {
        myFixture.configureByText("Demo.java", code)
        val located = WrapperLocator.locateWithTable(anchorSelect())
        assertNotNull("应定位到 select 所在 wrapper 链", located)
        val table = located!!.table
        assertNotNull("应解析出主表实体", table)
        val converted = ConverterRegistry.convert(located.chain, table!!)
        assertNotNull("wrapper 链应转换为 SelectStatement", converted)
        return converted as SelectStatement
    }

    /** 主表 UserEntity + 另一实体 AddressEntity（列名与主表不重叠，便于区分列集来源）。 */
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

                public Long getId() { return id; }
                public String getName() { return name; }
            }

            static class AddressEntity {
                private Long id;
                private Long userId;
                private String city;
            }
        }
    """.trimIndent()

    /**
     * 黑名单：`select(AddressEntity.class, s -> !s.getColumn().equals("id"))`
     * → AddressEntity 的列减 id（修复前是伪列 `AddressEntity`，谓词整段丢）。
     */
    fun testBlacklistUsesPassedClassColumns() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select(AddressEntity.class, s -> !s.getColumn().equals("id"))
                    .eq(UserEntity::getId, 1L)
                """.trimIndent(),
            ),
        )
        assertEquals(
            "列集必须是传入类 AddressEntity 的列（id,user_id,city 减 id），不能是伪列 AddressEntity",
            listOf("user_id", "city"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            "列前缀 = wrapper 自身别名（MPJ 主表别名 t）",
            listOf("t", "t"),
            statement.selectColumns.map { it.tableAlias },
        )
        assertEquals(
            """
            SELECT t.user_id, t.city
            FROM user_entity t
            WHERE t.id = 1
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /** 白名单：`select(AddressEntity.class, s -> s.getColumn().equals("city"))` → 只有 city。 */
    fun testWhitelistUsesPassedClassColumns() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select(AddressEntity.class, s -> s.getColumn().equals("city"))
                """.trimIndent(),
            ),
        )
        assertEquals(
            "白名单命中的必须是传入类的列",
            listOf("city"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            """
            SELECT t.city
            FROM user_entity t
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /**
     * MP 本体入口：非 lambda 的 `QueryWrapper.select(Class, Predicate)`（3.4.3.2+）。
     * 单表无别名前缀，列集取传入类。
     */
    fun testPlainQueryWrapperClassPredicateUsesPassedClassColumns() {
        val statement = statementOf(
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

            public class Demo {
                public Object query() {
                    QueryWrapper<AddressEntity> wrapper = new QueryWrapper<AddressEntity>()
                        .select(AddressEntity.class, s -> s.getColumn().equals("city"))
                        .eq("user_id", 1L);
                    return mapper.selectList(wrapper);
                }

                static class AddressEntity {
                    private Long id;
                    private Long userId;
                    private String city;
                }
            }
            """.trimIndent(),
        )
        assertEquals(
            "列集取传入类 AddressEntity 的过滤结果",
            listOf("city"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            """
            SELECT city
            FROM address_entity
            WHERE user_id = 1
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /** 回归守卫：`select("name", "status")` 字符串列形态行为不变、零留痕。 */
    fun testStringColumnsUnchanged() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select("name", "status")
                """.trimIndent(),
            ),
        )
        assertEquals(
            listOf("name", "status"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            """
            SELECT name, status
            FROM user_entity t
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("字符串列形态不是失败，不得留痕", emptyList<String>(), statement.unknownMethods)
    }

    /** 回归守卫：`select(Entity::getName)` 方法引用形态行为不变、零留痕。 */
    fun testLambdaColumnUnchanged() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .select(UserEntity::getName)
                """.trimIndent(),
            ),
        )
        assertEquals(
            listOf("name"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            "方法引用列仍带主表别名",
            listOf("t"),
            statement.selectColumns.map { it.tableAlias },
        )
        assertEquals(
            """
            SELECT t.name
            FROM user_entity t
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("方法引用列形态不是失败，不得留痕", emptyList<String>(), statement.unknownMethods)
    }

    /**
     * 首参是运行期 Class 变量（静态不可知）→ 留痕，**不出伪列**。
     *
     * 类变量形态在 PSI 层不是 `PsiClassObjectAccessExpression`，收窄规则不命中；
     * 保底口径与 `selectMax/Sum/...` 一致：这一列真的丢了，进面板警示。
     */
    fun testUnresolvedClassVariableLeavesTrace() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .select(entityClass, s -> s.getColumn().equals("city"))
                """.trimIndent(),
                prelude = "Class<?> entityClass = AddressEntity.class;",
            ),
        )
        assertTrue(
            "首参不是可静态解析的类字面量 → 必须进 unknownMethods：${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("select(") },
        )
        assertEquals(
            "列集不可知时不得混入伪列（selectAll 主表列原样）",
            listOf("id", "name"),
            statement.selectColumns.map { it.columnName },
        )
    }
}
