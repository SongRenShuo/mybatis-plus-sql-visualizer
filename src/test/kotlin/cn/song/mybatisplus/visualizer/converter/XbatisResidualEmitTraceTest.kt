package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/**
 * D302：xbatis 转化器的残留静默丢弃（真实 PSI 用例，走 WrapperLocator → buildPreviewResult → buildWarning 全链）。
 *
 *  - X1：`normalize` 不再删除 `empty`/`notEmpty`——名字交给 [QueryWrapperParser] 的未识别分支报红；
 *  - X2：UPDATE 的 SET 列/值还原不出 → `unparsedSets` → `buildWarning`（零 UI 改动）；
 *  - X3：未知 LikeMode 枚举值 → 记名（不再静默按 `%v%` 近似）。
 */
class XbatisResidualEmitTraceTest : BasePlatformTestCase() {

    private fun newService() = SqlPreviewService(project)

    override fun setUp() {
        super.setUp()
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
        PluginSettings.getInstance().state.injectTenantLine = false
    }

    override fun tearDown() {
        PluginSettings.getInstance().state.injectTenantLine = false
        PluginSettings.getInstance().state.dialect = PluginSettings.DEFAULT_DIALECT
        super.tearDown()
    }

    /** 按方法名取文件内第一个方法调用表达式。 */
    private fun call(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == name }

    private val entityStub = """
        @cn.xbatis.db.annotations.Table("t_user")
        class UserEntity {
            @cn.xbatis.db.annotations.TableId
            private Long id;

            @cn.xbatis.db.annotations.TableField("user_name")
            private String name;
        }
    """.trimIndent()

    // ------------------------------------------------------------------
    // X1：empty / notEmpty 不再被藏起来
    // ------------------------------------------------------------------

    fun testX1QueryChainEmptyNotEmptyAreVisible() {
        myFixture.configureByText(
            "Demo.java",
            """
            package cn.xbatis.core;

            public class Demo {
                private UserDao userDao;

                public java.util.List<UserEntity> demo() {
                    return QueryChain.of(userDao, UserEntity.class)
                        .eq(UserEntity::getId, 1L)
                        .empty(UserEntity::getName)
                        .notEmpty(UserEntity::getName)
                        .list();
                }
            }

            interface UserDao {}

            class QueryChain<T> {
                public static <T> QueryChain<T> of(Object mapper, Class<T> clazz) { return null; }
                public QueryChain<T> eq(java.util.function.Function<T, Object> col, Object val) { return null; }
                public QueryChain<T> empty(java.util.function.Function<T, Object> col) { return null; }
                public QueryChain<T> notEmpty(java.util.function.Function<T, Object> col) { return null; }
                public java.util.List<T> list() { return null; }
            }

            $entityStub
            """.trimIndent(),
        )
        val result = newService().preview(call("eq"))
        assertNotNull("QueryChain 应产出预览", result)
        val warning = result!!.warning.orEmpty()
        assertTrue("empty 必须可见（不再被 normalize 删除），实际=$warning", warning.contains("empty"))
        assertTrue("notEmpty 必须可见（不再被 normalize 删除），实际=$warning", warning.contains("notEmpty"))
        assertEquals(
            "两个空串语义条件没进 SQL——WHERE 只剩 eq（留痕正是为了说明这一点）",
            "SELECT id, user_name\nFROM t_user\nWHERE id = 1",
            result.sql,
        )
    }

    fun testX1DeleteChainNotEmptyIsVisible() {
        // DELETE 少 notEmpty = 多删行（清表级后果），必须比 SELECT 更可见
        myFixture.configureByText(
            "Demo.java",
            """
            package cn.xbatis.core;

            public class Demo {
                private UserDao userDao;

                public int demo() {
                    return DeleteChain.of(userDao, UserEntity.class)
                        .eq(UserEntity::getId, 1L)
                        .notEmpty(UserEntity::getName)
                        .execute();
                }
            }

            interface UserDao {}

            class DeleteChain<T> {
                public static <T> DeleteChain<T> of(Object mapper, Class<T> clazz) { return null; }
                public DeleteChain<T> eq(java.util.function.Function<T, Object> col, Object val) { return null; }
                public DeleteChain<T> notEmpty(java.util.function.Function<T, Object> col) { return null; }
                public int execute() { return 0; }
            }

            $entityStub
            """.trimIndent(),
        )
        val result = newService().preview(call("eq"))
        assertNotNull("DeleteChain 应产出预览", result)
        val warning = result!!.warning.orEmpty()
        assertTrue("DELETE 上的 notEmpty 必须可见，实际=$warning", warning.contains("notEmpty"))
        assertTrue("DELETE 语句仍应渲染", result.sql.startsWith("DELETE FROM t_user"))
    }

    // ------------------------------------------------------------------
    // X2：UPDATE 的 SET 静默
    // ------------------------------------------------------------------

    fun testX2SetValueFailureIsTraced() {
        // set(User::getName) 只给列没给值（官方 chain 若值还原不出同理）→ 该列不写；
        // 全失败时不能静默产出「无 SET」的非法 UPDATE
        myFixture.configureByText(
            "Demo.java",
            """
            package cn.xbatis.core;

            public class Demo {
                private UserDao userDao;

                public int demo() {
                    return UpdateChain.of(userDao, UserEntity.class)
                        .set(UserEntity::getName)
                        .eq(UserEntity::getId, 1L)
                        .execute();
                }
            }

            interface UserDao {}

            class UpdateChain<T> {
                public static <T> UpdateChain<T> of(Object mapper, Class<T> clazz) { return null; }
                public UpdateChain<T> set(java.util.function.Function<T, Object> col) { return null; }
                public UpdateChain<T> eq(java.util.function.Function<T, Object> col, Object val) { return null; }
                public int execute() { return 0; }
            }

            $entityStub
            """.trimIndent(),
        )
        val result = newService().preview(call("eq"))
        assertNotNull("UpdateChain 应产出预览", result)
        val warning = result!!.warning.orEmpty()
        assertTrue("SET 列解析失败必须留痕，实际=$warning", warning.contains("SET 片段无法静态解析"))
        assertFalse("SET 缺失时不得静默拼出 SQL", result.sql.contains("\nSET "))
    }

    fun testX2ValidSetStaysSilent() {
        // 反向守卫：正常 set(col, value) 不得出 SET 警示
        myFixture.configureByText(
            "Demo.java",
            """
            package cn.xbatis.core;

            public class Demo {
                private UserDao userDao;

                public int demo() {
                    return UpdateChain.of(userDao, UserEntity.class)
                        .set(UserEntity::getName, "x")
                        .eq(UserEntity::getId, 1L)
                        .execute();
                }
            }

            interface UserDao {}

            class UpdateChain<T> {
                public static <T> UpdateChain<T> of(Object mapper, Class<T> clazz) { return null; }
                public UpdateChain<T> set(java.util.function.Function<T, Object> col, Object val) { return null; }
                public UpdateChain<T> eq(java.util.function.Function<T, Object> col, Object val) { return null; }
                public int execute() { return 0; }
            }

            $entityStub
            """.trimIndent(),
        )
        val result = newService().preview(call("eq"))
        assertNotNull(result)
        assertEquals(
            "UPDATE t_user\nSET user_name = 'x'\nWHERE id = 1",
            result!!.sql,
        )
        assertFalse("正常 SET 不应有 SET 警示", result.warning.orEmpty().contains("SET 片段无法静态解析"))
    }

    // ------------------------------------------------------------------
    // X3：未知 LikeMode 值
    // ------------------------------------------------------------------

    fun testX3UnknownLikeModeIsTraced() {
        myFixture.configureByText(
            "Demo.java",
            """
            package cn.xbatis.core;

            public class Demo {
                private UserDao userDao;

                public java.util.List<UserEntity> demo() {
                    return QueryChain.of(userDao, UserEntity.class)
                        .eq(UserEntity::getId, 1L)
                        .like(LikeMode.SOMETHING_NEW, UserEntity::getName, "a")
                        .list();
                }
            }

            interface UserDao {}

            class LikeMode {
                public LikeMode() {}
                public static LikeMode ALL = new LikeMode();
                public static LikeMode LEFT = new LikeMode();
                public static LikeMode RIGHT = new LikeMode();
                public static LikeMode SOMETHING_NEW = new LikeMode();
            }

            class QueryChain<T> {
                public static <T> QueryChain<T> of(Object mapper, Class<T> clazz) { return null; }
                public QueryChain<T> eq(java.util.function.Function<T, Object> col, Object val) { return null; }
                public QueryChain<T> like(LikeMode mode, java.util.function.Function<T, Object> col, Object val) { return null; }
                public java.util.List<T> list() { return null; }
            }

            $entityStub
            """.trimIndent(),
        )
        val result = newService().preview(call("eq"))
        assertNotNull(result)
        val warning = result!!.warning.orEmpty()
        assertTrue(
            "未知 LikeMode 值必须记名（不能静默按 %v% 近似），实际=$warning",
            warning.contains("LikeMode.SOMETHING_NEW"),
        )
        assertTrue("条件本身仍按 ANYWHERE 近似渲染", result.sql.contains("LIKE '%a%'"))
    }

    fun testX3KnownLikeModesStaySilent() {
        // 反向守卫：LEFT/RIGHT/ALL 是已知模式，不得记名
        myFixture.configureByText(
            "Demo.java",
            """
            package cn.xbatis.core;

            public class Demo {
                private UserDao userDao;

                public java.util.List<UserEntity> demo() {
                    return QueryChain.of(userDao, UserEntity.class)
                        .like(LikeMode.LEFT, UserEntity::getName, "a")
                        .notLike(LikeMode.RIGHT, UserEntity::getName, "b")
                        .list();
                }
            }

            interface UserDao {}

            class LikeMode {
                public LikeMode() {}
                public static LikeMode ALL = new LikeMode();
                public static LikeMode LEFT = new LikeMode();
                public static LikeMode RIGHT = new LikeMode();
            }

            class QueryChain<T> {
                public static <T> QueryChain<T> of(Object mapper, Class<T> clazz) { return null; }
                public QueryChain<T> like(LikeMode mode, java.util.function.Function<T, Object> col, Object val) { return null; }
                public QueryChain<T> notLike(LikeMode mode, java.util.function.Function<T, Object> col, Object val) { return null; }
                public java.util.List<T> list() { return null; }
            }

            $entityStub
            """.trimIndent(),
        )
        val result = newService().preview(call("like"))
        assertNotNull(result)
        assertTrue(
            "已知 LikeMode 不得记名，实际=${result!!.warning}",
            result.warning.isNullOrEmpty(),
        )
        assertTrue("左匹配应渲染 %a", result.sql.contains("LIKE '%a'"))
        assertTrue("右匹配应渲染 b%", result.sql.contains("NOT LIKE 'b%'"))
    }
}