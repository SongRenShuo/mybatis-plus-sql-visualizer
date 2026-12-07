package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * T-MSW 车道 D：`SqlPreviewService.previewMapParams` 服务级端到端测试。
 *
 * 断言口径（不锁死 B/C 车道的内部实现细节，只锁契约 §5.1 的可见产物）：
 *  - 后缀 key（`userName_like` / `id_gt`）→ 真实列名 + 对应算子（LIKE / >）进 WHERE；
 *  - 表名取实体 `@Table(name = "t_user")`（JpaEntityResolver，而不是 MP 的 @TableName 路径）；
 *  - `preview()` 的 Map 参数前置分支同源（场景 E 图标点击就落在这里）；
 *  - 非 Map 锚点（方法名不在名单 / 无 Map 实参）返回 null，交回既有链。
 */
class SqlPreviewServiceMapParamsTest : BasePlatformTestCase() {

    private fun newService() = SqlPreviewService(project)

    override fun setUp() {
        super.setUp()
        // O-97 治理（对齐 SqlPreviewServiceJpaCrudTest 惯例）：恢复出厂设置，截断跨类全局态泄漏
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

    /** 按方法名取文件内第一个方法声明。 */
    private fun method(name: String): PsiMethod =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethod::class.java)
            .first { it.name == name }

    /** 实体 + Repository + 一个 `findAllByParams` 锚点（双括号 HashMap：不依赖 JDK 9 的 Map.of）。 */
    private fun configureMapParamsFixture() {
        myFixture.configureByText(
            "Demo.java",
            """
            import java.util.HashMap;
            import java.util.List;
            import java.util.Map;

            public class Demo {
                private UserRepository userRepository;

                public List<UserEntity> ops() {
                    return userRepository.findAllByParams(new HashMap<String, Object>() {{
                        put("userName_like", "ad");
                        put("id_gt", 10L);
                    }});
                }
            }

            interface UserRepository extends JpaRepository<UserEntity, Long> {
                List<UserEntity> findAllByParams(Map<String, Object> params);
            }
            class JpaRepository<T, ID> {}

            @javax.persistence.Entity
            @javax.persistence.Table(name = "t_user")
            class UserEntity {
                @javax.persistence.Id
                private Long id;
                private String userName;
            }
            """.trimIndent(),
        )
    }

    fun testPreviewMapParamsRendersSuffixOperatorsOnJpaTable() {
        configureMapParamsFixture()
        val result = newService().previewMapParams(call("findAllByParams"))
        assertNotNull("findAllByParams(map) 应产出预览", result)
        assertEquals("表名应取实体 @Table(name=\"t_user\")", "t_user", result!!.tableName)
        assertTrue("应为 SELECT 语句：${result.sql}", result.sql.startsWith("SELECT"))
        assertTrue("后缀属性应映射到真实列名 user_name：${result.sql}", result.sql.contains("user_name"))
        assertTrue("`_like` 后缀应产出 LIKE 条件：${result.sql}", result.sql.contains("LIKE"))
        assertTrue("`_gt` 后缀应产出 > 条件：${result.sql}", result.sql.contains(">"))
        assertTrue("应含 WHERE 子句：${result.sql}", result.sql.contains("WHERE"))
    }

    fun testPreviewFrontBranchAlsoHandlesMapParams() {
        // 场景 E（crud 名单）的图标点击走 preview()：Map 参数前置分支必须给出同一份后缀 SQL，
        // 而不是「无 WHERE 全表 SELECT」。
        configureMapParamsFixture()
        val result = newService().preview(call("findAllByParams"))
        assertNotNull("preview() 的 Map 参数前置分支应认领该调用", result)
        assertEquals("t_user", result!!.tableName)
        assertTrue("不应退化成全表 SELECT：${result.sql}", result.sql.contains("WHERE"))
    }

    fun testNonMapParamsAnchorReturnsNull() {
        configureMapParamsFixture()
        val service = newService()
        // 方法名不在 Map 名单（且非派生查询形态）→ 不认领
        assertNull("普通方法不应被 Map 参数分支认领", service.previewMapParams(method("ops")))
        // Map 名单内的方法名、但实参不是 Map → 同样不认领
        myFixture.configureByText(
            "Demo.java",
            """
            import java.util.ArrayList;
            import java.util.List;

            public class Demo {
                private UserRepository userRepository;

                public List<UserEntity> ops() {
                    return userRepository.findAllByParams(new ArrayList<String>());
                }
            }

            interface UserRepository extends JpaRepository<UserEntity, Long> {
                List<UserEntity> findAllByParams(Object params);
            }
            class JpaRepository<T, ID> {}

            @javax.persistence.Entity
            @javax.persistence.Table(name = "t_user")
            class UserEntity {
                @javax.persistence.Id
                private Long id;
            }
            """.trimIndent(),
        )
        assertNull(
            "实参不是 Map 时不应产出 Map 参数预览",
            newService().previewMapParams(call("findAllByParams")),
        )
    }

}
