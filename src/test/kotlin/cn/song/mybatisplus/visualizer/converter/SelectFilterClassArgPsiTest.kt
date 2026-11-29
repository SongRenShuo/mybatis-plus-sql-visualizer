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
 * D298：`selectFilter(Class, Predicate)` / `select(Class, Predicate)` 必须按**传入类**取列
 * （真实 PSI 用例，MyBatis-Plus-Join 官方语义）。
 *
 * 官方源码（`mybatis-plus-join-core-1.5.8-sources.jar`,
 * `com/github/yulichang/wrapper/interfaces/Query.java:70-76`）：
 *
 * ```java
 * default <E> Children selectFilter(Class<E> entityClass, Predicate<SelectCache> predicate) {
 *     TableInfo info = TableHelper.getAssert(entityClass);
 *     List<SelectCache> cacheList = ColumnCache.getListField(entityClass);   // ← 按**传入类**取列
 *     cacheList.stream()...forEach(i -> getSelectColum().add(new SelectNormal(i, getIndex(), isHasAlias(), getAlias())));
 * }
 * ```
 *
 * 修复前本仓用主表 `table.allColumnNames`（首参 Class 完全没读），于是
 * `selectFilter(AddressEntity.class, s -> ...)` 过滤的是**主表**的列（列集错）。本类用两个实体类
 * （主表 `UserEntity` + 另一实体 `AddressEntity`）钉住「取的是传入类的列」。
 *
 * 夹具形态：内联伪造 `MPJLambdaWrapper`（LightPlatform 无 MPJ 依赖索引；同
 * `CustomWrapperServicePreviewTest` 先例），`AddressEntity.class` 是本文件内真实可解析的类字面量
 * ——`ArgResolver` 的 `selectFilter` 首参路径（`resolveJoinClass`）据此产出 `EntityRefArg`。
 */
class SelectFilterClassArgPsiTest : BasePlatformTestCase() {

    private fun anchorSelectFilter(): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "selectFilter" }

    /** 解析链 → 转换 → 语句模型（经 MpjLambdaConverter，真实 PSI 全链路）。 */
    private fun statementOf(code: String): SelectStatement {
        myFixture.configureByText("Demo.java", code)
        val located = WrapperLocator.locateWithTable(anchorSelectFilter())
        assertNotNull("应定位到 selectFilter 所在 wrapper 链", located)
        val table = located!!.table
        assertNotNull("应解析出主表实体", table)
        val converted = ConverterRegistry.convert(located.chain, table!!)
        assertNotNull("MPJLambdaWrapper 链应转换为 SelectStatement", converted)
        return converted as SelectStatement
    }

    /** 主表 UserEntity + 另一实体 AddressEntity（列名与主表不重叠）。 */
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

    /**
     * 黑名单：`s -> !s.getColumn().equals("id")` → AddressEntity 的列减 id。
     *
     * 修复前：过滤的是 UserEntity 的列（id, name 减 id → name），且与 selectAll 的主表列无关。
     */
    fun testSelectFilterBlacklistUsesPassedClassColumns() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .selectFilter(AddressEntity.class, s -> !s.getColumn().equals("id"))
                    .eq(UserEntity::getId, 1L)
                """.trimIndent(),
            ),
        )
        assertEquals(
            "列集必须是传入类 AddressEntity 的列（id,user_id,city 减 id）",
            listOf("id", "name", "user_id", "city"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            "列前缀 = wrapper 自身别名（MPJ 主表别名 t）",
            listOf("t", "t", "t", "t"),
            statement.selectColumns.map { it.tableAlias },
        )
        assertEquals(
            """
            SELECT t.id, t.name, t.user_id, t.city
            FROM user_entity t
            WHERE t.id = 1
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /** 白名单：`s -> s.getColumn().equals("city")` → 只有 AddressEntity 的 city。 */
    fun testSelectFilterWhitelistUsesPassedClassColumns() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .selectFilter(AddressEntity.class, s -> s.getColumn().equals("city"))
                """.trimIndent(),
            ),
        )
        assertEquals(
            "白名单命中的必须是传入类的列",
            listOf("id", "name", "city"),
            statement.selectColumns.map { it.columnName },
        )
        assertEquals(
            """
            SELECT t.id, t.name, t.city
            FROM user_entity t
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("正常解析不应留痕", emptyList<String>(), statement.unknownMethods)
    }

    /**
     * 零列合法：谓词把所有列都过滤掉（`s -> false` 的静态等价形态）→ **零列且不留痕**。
     *
     * 官方 `selectFilter(X.class, x -> false)` 的结果就是零列（D286 已有结论），不是解析失败。
     */
    fun testSelectFilterZeroColumnsIsLegalAndSilent() {
        val statement = statementOf(
            demo(
                "MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()\n" +
                    "            .selectFilter(AddressEntity.class, s -> s.getColumn().equals(\"no_such_column\"))",
            ),
        )
        assertEquals("过滤出零列：selectColumns 为空", emptyList<Any>(), statement.selectColumns)
        assertEquals("零列是合法语义，不得留痕", emptyList<String>(), statement.unknownMethods)
        // 渲染层语义：空 selectColumns = 「未显式指定」→ 展开主表全列（既有口径，D286 记录）
        assertEquals(
            """
            SELECT t.id, t.name
            FROM user_entity t
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
    }

    /**
     * 首参解析不出（运行期变量传 Class）→ 留痕（面板红字），不静默按主表列兜底。
     */
    fun testSelectFilterUnresolvedClassArgLeavesTrace() {
        val statement = statementOf(
            demo(
                """
                MPJLambdaWrapper<UserEntity> wrapper = new MPJLambdaWrapper<UserEntity>()
                    .selectAll(UserEntity.class)
                    .selectFilter(entityClass, s -> s.getColumn().equals("city"))
                """.trimIndent(),
                prelude = "Class<?> entityClass = AddressEntity.class;",
            ),
        )
        assertTrue(
            // D299 之后留痕粒度是「方法名 + 实参摘要」（`selectFilter(entityClass, …)`），
            // 等值比较会失配，改用前缀判据。
            "首参不是可静态解析的类字面量 → 必须进 unknownMethods：${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("selectFilter") },
        )
        assertEquals(
            "列集不可知时不得混入主表列的谓词过滤结果",
            listOf("id", "name"),
            statement.selectColumns.map { it.columnName },
        )
    }
}