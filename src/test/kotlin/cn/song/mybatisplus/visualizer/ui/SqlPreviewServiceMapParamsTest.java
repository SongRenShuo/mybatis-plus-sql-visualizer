package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.regex.Pattern;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * T-MSW 车道 D：{@code SqlPreviewService.previewMapParams} 服务级端到端测试。
 *
 * <p>断言口径（不锁死内部实现细节，只锁契约 §5.1 的可见产物）：
 * 后缀 key（{@code userName_like} / {@code id_gt}）→ 真实列名 + 对应算子（LIKE / &gt;）进 WHERE；
 * 表名取实体 {@code @Table(name = "t_user")}（JpaEntityResolver，而不是 MP 的 @TableName 路径）；
 * {@code preview()} 的 Map 参数前置分支同源（场景 E 图标点击就落在这里）；
 * 非 Map 锚点（方法名不在名单 / 无 Map 实参）返回 null，交回既有链。</p>
 *
 * <p>生产件 {@code previewMapParams} / {@code MapParamsQueryLocator} 由车道 B 并行同步——
 * 测试先落，主控合并后统一编译。</p>
 */
public class SqlPreviewServiceMapParamsTest extends BasePlatformTestCase {

    private SqlPreviewService newService() {
        return new SqlPreviewService(getProject());
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        // O-97 治理（对齐 SqlPreviewServiceJpaCrudTest 惯例）：恢复出厂设置，截断跨类全局态泄漏
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
        PluginSettings.getInstance().getState().setInjectTenantLine(false);
    }

    @Override
    protected void tearDown() throws Exception {
        PluginSettings.State state = PluginSettings.getInstance().getState();
        state.setInjectTenantLine(false);
        state.setDialect(PluginSettings.DEFAULT_DIALECT);
        super.tearDown();
    }

    /** 按方法名取文件内第一个方法调用表达式。 */
    private PsiMethodCallExpression call(String name) {
        return PsiTreeUtil.collectElementsOfType(myFixture.getFile(), PsiMethodCallExpression.class).stream()
                .filter(c -> name.equals(c.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
    }

    /** 按方法名取文件内第一个方法声明。 */
    private PsiMethod method(String name) {
        return PsiTreeUtil.collectElementsOfType(myFixture.getFile(), PsiMethod.class).stream()
                .filter(m -> name.equals(m.getName()))
                .findFirst().orElseThrow();
    }

    /** 实体 + Repository + 一个 `findAllByParams` 锚点（双括号 HashMap：不依赖 JDK 9 的 Map.of）。 */
    private void configureMapParamsFixture() {
        myFixture.configureByText("Demo.java", """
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
                """.stripTrailing());
    }

    public void testPreviewMapParamsRendersSuffixOperatorsOnJpaTable() {
        configureMapParamsFixture();
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewMapParams(call("findAllByParams"));
        assertNotNull("findAllByParams(map) 应产出预览", result);
        assertEquals("表名应取实体 @Table(name=\"t_user\")", "t_user", result.getTableName());
        assertTrue("应为 SELECT 语句：" + result.getSql(), result.getSql().startsWith("SELECT"));
        assertTrue("后缀属性应映射到真实列名 user_name：" + result.getSql(), result.getSql().contains("user_name"));
        assertTrue("`_like` 后缀应产出 LIKE 条件：" + result.getSql(), result.getSql().contains("LIKE"));
        assertTrue("`_gt` 后缀应产出 > 条件：" + result.getSql(), result.getSql().contains(">"));
        assertTrue("应含 WHERE 子句：" + result.getSql(), result.getSql().contains("WHERE"));
    }

    public void testPreviewFrontBranchAlsoHandlesMapParams() {
        // 场景 E（crud 名单）的图标点击走 preview()：Map 参数前置分支必须给出同一份后缀 SQL，
        // 而不是「无 WHERE 全表 SELECT」。
        configureMapParamsFixture();
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(call("findAllByParams"));
        assertNotNull("preview() 的 Map 参数前置分支应认领该调用", result);
        assertEquals("t_user", result.getTableName());
        assertTrue("不应退化成全表 SELECT：" + result.getSql(), result.getSql().contains("WHERE"));
    }

    /**
     * T-JpaGenericCoreMapParams T5：**实体类型解析不出**（`entityClass == null`）且模型未宣告阻断时，
     * 必须返回带归因的 refusal（非 null），不再静默 `return null`。
     *
     * <p>夹具刻意用「泛型实参静态不可定」的形态（返回类型 {@code List<?>}）：无论后续是否补齐泛型替换，
     * 该调用的实体类型都解析不出来，故本用例只钉 T5 的呈现口径，不依赖实体解析能力的进展。</p>
     */
    public void testEntityTypeUnresolvedYieldsVisibleRefusal() {
        myFixture.configureByText("Demo.java", """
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
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewMapParams(call("findAllByParams"));
        assertNotNull("实体解析不出时必须给可见归因，不得静默返回 null（图标在、点开无提示）", result);
        assertEquals("归因 refusal 不产出 SQL", "", result.getSql());
        String warning = result.getWarning() == null ? "" : result.getWarning();
        assertTrue("归因须点明泛型未绑定：" + warning, warning.contains("泛型 T 未绑定"));
        assertTrue("归因须给出出路（子类调用点 / 显式声明实体）：" + warning, warning.contains("子类调用点"));
        assertTrue("归因须走既有 refusal 文案族：" + warning, warning.contains("无法静态还原"));
    }

    /**
     * T-JpaGenericCoreMapParams T5：泛型基类 + 子类调用点（用户 PR #2 的真实形态）——定位器把
     * 泛型类型变量 `T` 当成实体返回时，**不得**渲染成 `FROM t` 这种错表 SQL，必须走可见归因。
     *
     * <p>车道 A 合入后本夹具会解析出 `UserEntity` → 走真 SQL 分支；此时本用例退化为
     * 「认领了就不许返回 null」这条不变式，仍然成立。</p>
     */
    public void testGenericBaseClassTypeParameterNeverRendersBogusTable() {
        myFixture.configureByText("Demo.java", """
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
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewMapParams(call("findAllByParams"));
        assertNotNull("Map 调用点已认领，不得静默返回 null（图标在、点开无提示）", result);
        if (result.getSql().isEmpty()) {
            // 实体仍解析不出（车道 A 合入前的现状）：必须是带归因的 refusal，且不得把类型变量名当表名
            assertTrue(
                    "空 SQL 必须带可见归因：" + result.getWarning(),
                    (result.getWarning() == null ? "" : result.getWarning()).contains("泛型 T 未绑定"));
            assertNull("类型变量不是表名，refusal 不得回填假表名: " + result.getTableName(), result.getTableName());
        } else {
            // 车道 A 合入后走这里：真 SQL 不得使用类型变量名兜底出来的假表 `t`
            // （词边界匹配：`FROM t_user` 是合法表名，不能被 contains("FROM t") 误杀）
            assertFalse(
                    "不得渲染成假表 t：" + result.getSql(),
                    Pattern.compile("FROM\\s+`?t`?\\b").matcher(result.getSql()).find());
            assertFalse("不得出现空 SELECT 列表：" + result.getSql(), result.getSql().contains("SELECT \nFROM"));
        }
    }

    /**
     * 2026-12-15 用户报障：{@code deleteByParams(Collection<Long> ids, Integer status)} 的 {@code id_in} 参数没有
     * 「编辑多个值」图标。根因是 MapParams 链没传 {@code inClauseParams} ⇒ {@code paramHints.inList} 恒 false，
     * 而 MapParams 条件无 toggle ⇒ {@code previewModel = null}，statement 通道不可用。修法 = 从语句模型的
     * {@code Condition.In} 占位符 source 自动推导 {@code inList}（{@code buildJpaPreviewResult} 内并集），本用例钉住
     * 「{@code _in} 后缀的变量参数必须带 inList=true，非 IN 参数必须仍为 false」。
     */
    public void testMapParamsInConditionParamGetsInListHint() throws Exception {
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
                """.stripTrailing());
        SqlPreviewService svc = newService();

        cn.song.mybatisplus.visualizer.model.PreviewResult del = svc.previewMapParams(call("deleteByParams"));
        assertNotNull("deleteByParams 应产出预览", del);
        assertTrue("id_in 应渲染成 IN 条件：" + del.getSql(), del.getSql().contains("IN"));
        assertEquals("参数行序应为 ids/status", java.util.List.of("ids", "status"), del.getUnresolvedParams());
        java.util.List<cn.song.mybatisplus.visualizer.sql.ParamHint> delHints = del.getParamHints();
        assertEquals("hint 应与参数行平行：" + delHints, 2, delHints.size());
        assertTrue("id_in 的变量参数 ids 必须带 inList=true（多值图标入口）：" + delHints,
                delHints.get(0).isInList());
        assertFalse("非 IN 参数 status 不得带 inList：" + delHints, delHints.get(1).isInList());

        cn.song.mybatisplus.visualizer.model.PreviewResult find = svc.previewMapParams(call("findAllByParams"));
        assertNotNull("findAllByParams 应产出预览", find);
        assertEquals("参数行序应为 username/ids", java.util.List.of("username", "ids"), find.getUnresolvedParams());
        java.util.List<cn.song.mybatisplus.visualizer.sql.ParamHint> findHints = find.getParamHints();
        assertFalse("like 参数不得带 inList：" + findHints, findHints.get(0).isInList());
        assertTrue("id_in 的变量参数 ids 必须带 inList=true：" + findHints, findHints.get(1).isInList());
    }

    public void testNonMapParamsAnchorReturnsNull() {
        configureMapParamsFixture();
        SqlPreviewService service = newService();
        // 方法名不在 Map 名单（且非派生查询形态）→ 不认领
        assertNull("普通方法不应被 Map 参数分支认领", service.previewMapParams(method("ops")));
        // Map 名单内的方法名、但实参不是 Map → 同样不认领
        myFixture.configureByText("Demo.java", """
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
                """.stripTrailing());
        assertNull(
                "实参不是 Map 时不应产出 Map 参数预览",
                newService().previewMapParams(call("findAllByParams")));
    }
}
