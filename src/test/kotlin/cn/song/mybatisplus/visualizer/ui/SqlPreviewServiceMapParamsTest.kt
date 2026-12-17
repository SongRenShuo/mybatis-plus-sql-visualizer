package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /**
     * T-JpaGenericCoreMapParams T5：**实体类型解析不出**（`entityClass == null`）且模型未宣告阻断时，
     * 必须返回带归因的 refusal（非 null），不再静默 `return null`。
     *
     * 夹具刻意用「泛型实参静态不可定」的形态（返回类型 `List<?>`）：无论后续是否补齐泛型替换，
     * 该调用的实体类型都解析不出来，故本用例只钉 T5 的呈现口径，不依赖实体解析能力的进展。
     */
    fun testEntityTypeUnresolvedYieldsVisibleRefusal() {
        myFixture.configureByText(
            "Demo.java",
            """
            import java.util.HashMap;
            import java.util.List;
            import java.util.Map;

            public class Demo {
                private Repo repo;

                public Object ops() {
                    return repo.findAllByParams(new HashMap<String, Object>() {{
                        put("userName_like", "ad");
                    }});
                }
            }

            interface Repo {
                List<?> findAllByParams(Map<String, Object> params);
            }
            """.trimIndent(),
        )
        val result = newService().previewMapParams(call("findAllByParams"))
        assertNotNull("实体解析不出时必须给可见归因，不得静默返回 null（图标在、点开无提示）", result)
        assertEquals("归因 refusal 不产出 SQL", "", result!!.sql)
        val warning = result.warning.orEmpty()
        assertTrue("归因须点明泛型未绑定：$warning", warning.contains("泛型 T 未绑定"))
        assertTrue("归因须给出出路（子类调用点 / 显式声明实体）：$warning", warning.contains("子类调用点"))
        assertTrue("归因须走既有 refusal 文案族：$warning", warning.contains("无法静态还原"))
    }

    /**
     * T-JpaGenericCoreMapParams T5：泛型基类 + 子类调用点（用户 PR #2 的真实形态）——定位器把
     * 泛型类型变量 `T` 当成实体返回时，**不得**渲染成 `FROM t` 这种错表 SQL，必须走可见归因。
     *
     * 实测读数（本 head，未合车道 A）：`entityClass = PsiTypeParameterImpl(T)`、
     * `JpaEntityResolver` 按类名兜底推出 `tableName = t`、SQL 为
     * `SELECT … FROM t WHERE username LIKE '%wang%'`。错表 SQL 比静默 null 更坏，故
     * [SqlPreviewService.previewMapParams] 把「类型变量」与「取不到实体」同档处理。
     *
     * 车道 A 合入后本夹具会解析出 `UserEntity` → 走真 SQL 分支；此时本用例退化为
     * 「认领了就不许返回 null」这条不变式（下方 if 分支），仍然成立。
     */
    fun testGenericBaseClassTypeParameterNeverRendersBogusTable() {
        myFixture.configureByText(
            "Demo.java",
            """
            import java.util.HashMap;
            import java.util.List;
            import java.util.Map;

            public class Demo {
                private UserService userService;

                public Object ops() {
                    return userService.findAllByParams(new HashMap<String, Object>() {{
                        put("username_like", "wang");
                    }});
                }
            }

            class CoreCurdService<T> {
                public List<T> findAllByParams(Map<String, Object> params) { return null; }
            }

            class UserService extends CoreCurdService<UserEntity> {}

            @javax.persistence.Entity
            @javax.persistence.Table(name = "t_user")
            class UserEntity {
                @javax.persistence.Id
                private Long id;
                private String username;
            }
            """.trimIndent(),
        )
        val result = newService().previewMapParams(call("findAllByParams"))
        assertNotNull("Map 调用点已认领，不得静默返回 null（图标在、点开无提示）", result)
        if (result!!.sql.isEmpty()) {
            // 实体仍解析不出（本 head 的现状）：必须是带归因的 refusal，且不得把类型变量名当表名
            assertTrue(
                "空 SQL 必须带可见归因：${result.warning}",
                result.warning.orEmpty().contains("泛型 T 未绑定"),
            )
            assertNull("类型变量不是表名，refusal 不得回填假表名: ${result.tableName}", result.tableName)
        } else {
            // 车道 A 合入后走这里：真 SQL 不得使用类型变量名兜底出来的假表 `t`
            // （词边界匹配：`FROM t_user` 是合法表名，不能被 `contains("FROM t")` 误杀）
            assertFalse(
                "不得渲染成假表 t：${result.sql}",
                Regex("FROM\\s+`?t`?\\b").containsMatchIn(result.sql),
            )
            assertFalse("不得出现空 SELECT 列表：${result.sql}", result.sql.contains("SELECT \nFROM"))
        }
    }

    /**
     * 2026-12-15 用户报障：`deleteByParams(Collection<Long> ids, Integer status)` 的 `id_in` 参数没有
     * 「编辑多个值」图标。根因是 MapParams 链没传 `inClauseParams` ⇒ `paramHints.inList` 恒 false，
     * 而 MapParams 条件无 toggle ⇒ `previewModel = null`，statement 通道不可用。修法 = 从语句模型的
     * `Condition.In` 占位符 source 自动推导 `inList`（`buildJpaPreviewResult` 内并集），本用例钉住
     * 「`_in` 后缀的变量参数必须带 inList=true，非 IN 参数必须仍为 false」。
     */
    fun testMapParamsInConditionParamGetsInListHint() {
        myFixture.configureByText(
            "Demo.java",
            """
            import java.util.Collection;
            import java.util.HashMap;
            import java.util.List;
            import java.util.Map;

            public class Demo {
                private MapParamsJpaRepository<UserEntity, Long> userRepository;

                public int deleteByParams(Collection<Long> ids, Integer status) {
                    return userRepository.deleteByParams(new HashMap<String, Object>() {{
                        put("id_in", ids);
                        put("status_ne", status);
                    }});
                }

                public List<UserEntity> findAllByParams(String username, Collection<Long> ids) {
                    return userRepository.findAllByParams(new HashMap<String, Object>() {{
                        put("username_like", username);
                        put("id_in", ids);
                    }});
                }
            }

            interface MapParamsJpaRepository<T, ID> {
                int deleteByParams(Map<String, Object> params);
                List<T> findAllByParams(Map<String, Object> params);
            }

            @javax.persistence.Entity
            @javax.persistence.Table(name = "t_user")
            class UserEntity {
                @javax.persistence.Id
                private Long id;
                private String username;
                private Integer status;
            }
            """.trimIndent(),
        )
        val svc = newService()

        val del = svc.previewMapParams(call("deleteByParams"))
        assertNotNull("deleteByParams 应产出预览", del)
        assertTrue("id_in 应渲染成 IN 条件：${del!!.sql}", del.sql.contains("IN"))
        assertEquals("参数行序应为 ids/status", listOf("ids", "status"), del.unresolvedParams)
        val delHints = del.paramHints
        assertEquals("hint 应与参数行平行：$delHints", 2, delHints.size)
        assertTrue("id_in 的变量参数 ids 必须带 inList=true（多值图标入口）：$delHints", delHints[0].inList)
        assertFalse("非 IN 参数 status 不得带 inList：$delHints", delHints[1].inList)

        val find = svc.previewMapParams(call("findAllByParams"))
        assertNotNull("findAllByParams 应产出预览", find)
        assertEquals("参数行序应为 username/ids", listOf("username", "ids"), find!!.unresolvedParams)
        val findHints = find.paramHints
        assertFalse("like 参数不得带 inList：$findHints", findHints[0].inList)
        assertTrue("id_in 的变量参数 ids 必须带 inList=true：$findHints", findHints[1].inList)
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
