package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import cn.song.mybatisplus.visualizer.ui.gutter.JpaGutterLineMarkerProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * SqlPreviewService 的 JPA 查询深化预览测试：QueryByExample / 调用点派生查询 / @Procedure /
 * 返回类型与投影 notes（自 SqlPreviewServiceJpaQueryTest 拆分）。
 * （T-M53-II 2026-10-10：逐字符原样搬运，零逻辑改动。）
 */
public class SqlPreviewServiceJpaQueryDeepTest extends BasePlatformTestCase {

    private SqlPreviewService newService() {
        return new SqlPreviewService(getProject());
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        // O-97 治理（T-TestPerf15）：进态恢复出厂默认，截断跨类全局设置态泄漏
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
        // T-TenantLine 开关隔离（对齐 SqlPreviewServiceJpaCrudTest 惯例）：断言不含租户列
        PluginSettings.getInstance().getState().setInjectTenantLine(false);
    }

    @Override
    protected void tearDown() throws Exception {
        PluginSettings.State state = PluginSettings.getInstance().getState();
        state.setInjectTenantLine(false);
        state.setDialect(PluginSettings.DEFAULT_DIALECT);
        cn.song.mybatisplus.visualizer.sql.IdeaSourceDialectProbe.languageIdForTest = null;
        super.tearDown();
    }

    /** 按方法名取文件内第一个方法调用表达式。 */
    private PsiMethodCallExpression call(String name) {
        return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(), PsiMethodCallExpression.class))
                .filter(c -> name.equals(c.getMethodExpression().getReferenceName()))
                .findFirst().orElseThrow();
    }

    /** 按方法名取文件内全部方法调用表达式（多处同名调用用）。 */
    private List<PsiMethodCallExpression> calls(String name) {
        return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(), PsiMethodCallExpression.class))
                .filter(c -> name.equals(c.getMethodExpression().getReferenceName()))
                .collect(Collectors.toList());
    }

    /** 按方法名取文件内第一个方法声明。 */
    private PsiMethod method(String name) {
        return Arrays.stream(PsiTreeUtil.collectElements(myFixture.getFile(), PsiMethod.class))
                .filter(m -> name.equals(m.getName()))
                .findFirst().orElseThrow();
    }

    private List<PsiExpression> argsOf(PsiMethodCallExpression call) {
        return List.of(call.getArgumentList().getExpressions());
    }

    // ------------------------------------------------------------------
    // T-J20：Query By Example
    // ------------------------------------------------------------------

    /**
     * T-J20：Example.of(probe)——probe 非空字段（静态可得 setter）→ 等值 WHERE；
     * 字面量内联、运行时变量 `?` 占位。
     */
    public void testJ20ExampleProbeFieldsRenderedAsEquality() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private UserRepository userRepository;

                    public java.util.List<UserEntity> byExample(String name) {
                        UserEntity probe = new UserEntity();
                        probe.setUserName(name);
                        probe.setAge(18);
                        return userRepository.findAll(Example.of(probe));
                    }
                }

                interface UserRepository extends JpaRepository<UserEntity, Long> {}
                interface Example<T> {}
                class JpaRepository<T, ID> {}

                @javax.persistence.Entity
                @javax.persistence.Table(name = "t_user")
                class UserEntity {
                    @javax.persistence.Id
                    private Long id;
                    private String userName;
                    private Integer age;
                }
                """.stripTrailing());
        com.intellij.openapi.vfs.VirtualFile source = myFixture.getFile().getVirtualFile();
        cn.song.mybatisplus.visualizer.sql.IdeaSourceDialectProbe.languageIdForTest = (project, file) -> {
            assertEquals(source, file);
            return "Oracle";
        };
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewQueryByExample(call("findAll"));
        assertNotNull("Example 查询应产出预览", result);
        assertEquals("Oracle", result.getRenderedDialect() == null ? null : result.getRenderedDialect().name());
        assertEquals("Oracle", result.getDialectDecision().getDialectName());
        assertEquals(
                "SELECT id, user_name, age\nFROM t_user\nWHERE user_name = ?\n  AND age = 18",
                result.getSql());
        assertEquals(List.of("name"), result.getUnresolvedParams());
    }

    /**
     * T-GetterNamer 第二轮：QBE 的 `setURL` 反解须按 JavaBeans 规则（`URL`，不是 `uRL`）。
     *
     * <p>Spring 侧 QBE 的属性名来自 JPA metamodel attribute 名（字段访问实体就是字段名），从不反推
     * setter；本仓从 setter 反推时若无条件小写，`columnByField("uRL")` 精确匹配落空，
     * `@Column(name = "link")` 声明被丢，WHERE 渲染成伪列 `u_r_l`。</p>
     */
    public void testQbeSetterAcronymMapsToAnnotatedColumn() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private LinkRepository linkRepository;

                    public java.util.List<LinkEntity> byExample() {
                        LinkEntity probe = new LinkEntity();
                        probe.setURL("https://x");
                        return linkRepository.findAll(Example.of(probe));
                    }
                }

                interface LinkRepository extends JpaRepository<LinkEntity, Long> {}
                interface Example<T> {}
                class JpaRepository<T, ID> {}

                @javax.persistence.Entity
                @javax.persistence.Table(name = "t_link")
                class LinkEntity {
                    @javax.persistence.Id
                    private Long id;
                    @javax.persistence.Column(name = "link")
                    private String URL;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewQueryByExample(call("findAll"));
        assertNotNull("Example 查询应产出预览", result);
        assertTrue(
                "WHERE 应命中 @Column 声明的列名: " + result.getSql(),
                result.getSql().contains("link = 'https://x'"));
        assertFalse("不应落到 snake 兜底伪列: " + result.getSql(), result.getSql().contains("u_r_l"));
    }

    /**
     * T-GetterNamer 第二轮：JPA 实体无 `@Column` 时的列名兜底走 Hibernate 物理命名策略。
     *
     * <p>`CamelCaseToUnderscoresNamingStrategy` 只在「小写+大写+小写」夹心处插下划线，
     * `URL → url`（MP 域的 `toSnakeCase` 会给 `u_r_l`，两个域不是同一规则）。</p>
     */
    public void testDerivedQueryAcronymFieldFallsBackToHibernateColumn() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    interface UrlRepository extends JpaRepository<UrlEntity, Long> {
                        java.util.List<UrlEntity> findByURL(String url);
                    }
                }

                interface JpaRepository<T, ID> {}

                @javax.persistence.Entity
                class UrlEntity {
                    @javax.persistence.Id
                    private Long id;
                    private String URL;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewDerivedQuery(method("findByURL"));
        assertNotNull(result);
        assertTrue("WHERE 应命中 Hibernate 列名 url: " + result.getSql(), result.getSql().contains("url = ?"));
        assertFalse("不应落到 MP 口径伪列: " + result.getSql(), result.getSql().contains("u_r_l"));
    }

    /**
     * T-J20：ExampleMatcher——withIgnorePaths 剔除列、GenericPropertyMatchers.contains →
     * LIKE %v%、matchingAny → OR 连接。
     */
    public void testJ20ExampleMatcherIgnorePathsContainsAndMatchAny() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private UserRepository userRepository;

                    public void ops() {
                        UserEntity probe = new UserEntity();
                        probe.setUserName("admin");
                        probe.setEmail("a@b");
                        probe.setAge(30);
                        ExampleMatcher matcher = ExampleMatcher.matchingAny()
                            .withIgnorePaths("age")
                            .withMatcher("userName", ExampleMatcher.GenericPropertyMatchers.contains());
                        userRepository.findAll(Example.of(probe, matcher));
                    }
                }

                interface UserRepository extends JpaRepository<UserEntity, Long> {}
                class ExampleMatcher {
                    public static ExampleMatcher matchingAny() { return new ExampleMatcher(); }
                    public ExampleMatcher withIgnorePaths(String... paths) { return this; }
                    public ExampleMatcher withMatcher(String field, Object m) { return this; }
                }
                class GenericPropertyMatchers {
                    public static Object contains() { return null; }
                }
                class JpaRepository<T, ID> {}

                @javax.persistence.Entity
                @javax.persistence.Table(name = "t_user")
                class UserEntity {
                    @javax.persistence.Id
                    private Long id;
                    private String userName;
                    private String email;
                    private Integer age;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().preview(call("findAll"));
        assertNotNull(result);
        String sql = result.getSql();
        assertTrue("contains 匹配器应渲染 LIKE %admin%: " + sql, sql.contains("user_name LIKE '%admin%'"));
        assertTrue("ignorePaths 应剔除 age 列: " + sql, !sql.contains("age ="));
        assertTrue("matchingAny 应带 OR 连接注释", sql.contains("matchingAny"));
        assertTrue("多字段应 OR 连接: " + sql, sql.contains("WHERE (user_name") && sql.contains("OR email = 'a@b'"));
    }

    /**
     * T-J20 负例守卫：probe 无静态可得字段（未赋值）→ 不产生 WHERE，仅注释说明；
     * Specification lambda 实参由 J5 管道解析、不被 QBE 误认领。
     */
    public void testJ20EmptyProbeAndLambdaNegativeGuards() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private UserRepository userRepository;

                    public void ops() {
                        UserEntity probe = new UserEntity();
                        userRepository.findAll(Example.of(probe));

                        Specification<UserEntity> spec = (root, query, cb) -> cb.equal(root.get("userName"), "x");
                        userRepository.findAll(spec);
                    }
                }

                interface UserRepository extends JpaRepository<UserEntity, Long> {}
                interface Specification<T> {}
                class JpaRepository<T, ID> {}

                @javax.persistence.Entity
                @javax.persistence.Table(name = "t_user")
                class UserEntity {
                    @javax.persistence.Id
                    private Long id;
                    private String userName;
                }
                """.stripTrailing());
        // 空 probe：QBE 认领（注释说明运行时按非空属性生成），但不产生错误 WHERE
        cn.song.mybatisplus.visualizer.model.PreviewResult emptyProbeResult = newService().preview(calls("findAll").get(0));
        assertNotNull("空 probe 应仍产出 QBE 预览卡", emptyProbeResult);
        assertTrue(
                "空 probe 应带运行时确定说明: " + emptyProbeResult.getSql(),
                emptyProbeResult.getSql().contains("probe 无静态可得的非空属性"));
        String sqlWithoutComments = emptyProbeResult.getSql().split("\n--", 2)[0];
        assertTrue(
                "空 probe 的 SQL 主体不应产生 WHERE: " + emptyProbeResult.getSql(),
                !sqlWithoutComments.contains("WHERE"));
        // Specification lambda 实参：走 J5（user_name = 'x'），不被 QBE 误认领
        cn.song.mybatisplus.visualizer.model.PreviewResult specResult = newService().preview(calls("findAll").get(1));
        assertTrue(
                "Specification lambda 应由 J5 管道解析: " + specResult.getSql(),
                specResult.getSql().contains("user_name = 'x'"));
        assertTrue(
                "J5 渲染不应带 QBE 注释",
                !specResult.getSql().contains("probe"));
    }

    // ------------------------------------------------------------------
    // T-J9：调用点锚点（动作路径）
    // ------------------------------------------------------------------

    /**
     * T-J9：service 中调用 Repository 派生方法——previewDerivedQuery 反查声明方法可复用
     * （动作路径模拟：resolve 声明方法 + 调用点实参）。gutter 反查为 KDoc 文档化边界，不实现。
     */
    public void testJ9CallSiteDerivedQueryResolution() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private UserRepository userRepository;

                    public void ops(String name) {
                        userRepository.findByUserName(name);
                    }
                }

                interface UserRepository extends JpaRepository<UserEntity, Long> {
                    java.util.List<UserEntity> findByUserName(String userName);
                }

                interface JpaRepository<T, ID> {}

                @javax.persistence.Entity
                @javax.persistence.Table(name = "t_user")
                class UserEntity {
                    @javax.persistence.Id
                    private Long id;
                    private String userName;
                }
                """.stripTrailing());
        PsiMethodCallExpression derivedCall = call("findByUserName");
        PsiMethod resolved = derivedCall.resolveMethod();
        assertNotNull("调用应 resolve 到声明方法", resolved);
        assertEquals("UserRepository",
                resolved.getContainingClass() == null ? null : resolved.getContainingClass().getName());
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                newService().previewDerivedQuery(resolved, argsOf(derivedCall));
        assertNotNull("调用点派生查询应产出预览", result);
        assertEquals(
                "SELECT id, user_name\nFROM t_user\nWHERE user_name = ?",
                result.getSql());
    }

    /** T-J9：调用点 @Query 方法——previewJpql 反查声明方法（动作路径模拟）。 */
    public void testJ9CallSiteQueryMethodResolution() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private UserRepository userRepository;

                    public void ops(String email) {
                        userRepository.findByEmail(email);
                    }
                }

                interface UserRepository extends JpaRepository<UserEntity, Long> {
                    @Query("SELECT u FROM UserEntity u WHERE u.email = :email")
                    UserEntity findByEmail(@Param("email") String email);
                }

                @interface Query { String value(); }
                @interface Param { String value(); }
                interface JpaRepository<T, ID> {}

                @javax.persistence.Entity
                @javax.persistence.Table(name = "t_user")
                class UserEntity {
                    @javax.persistence.Id
                    private Long id;
                    private String email;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                newService().previewJpql(call("findByEmail").resolveMethod());
        assertNotNull("调用点 @Query 方法应产出预览", result);
        assertTrue(
                "应转换真实 JPQL: " + result.getSql(),
                result.getSql().contains("email = ?") || result.getSql().toLowerCase().contains("email"));
    }

    // ------------------------------------------------------------------
    // T-J16：@Procedure 存储过程
    // ------------------------------------------------------------------

    /** T-J16：@Procedure(procedureName) 优先 + outputParameterName 标注 + CALL 渲染。 */
    public void testJ16ProcedureRendersCallWithOutputParameter() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    @Procedure(procedureName = "proc_user_stat", outputParameterName = "total")
                    Long countByProc(Integer userId);
                }

                @interface Procedure {
                    String procedureName() default "";
                    String value() default "";
                    String name() default "";
                    String outputParameterName() default "";
                }
                interface JpaRepository<T, ID> {}
                class UserEntity {
                    private Long id;
                }
                """.stripTrailing());
        com.intellij.openapi.vfs.VirtualFile source = myFixture.getFile().getVirtualFile();
        cn.song.mybatisplus.visualizer.sql.IdeaSourceDialectProbe.languageIdForTest = (project, file) -> {
            assertEquals(source, file);
            return "PostgreSQL";
        };
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewProcedure(method("countByProc"));
        assertNotNull("@Procedure 方法应产出预览", result);
        assertEquals("PostgreSQL", result.getRenderedDialect() == null ? null : result.getRenderedDialect().name());
        assertEquals("PostgreSQL", result.getDialectDecision().getDialectName());
        assertEquals(
                "CALL proc_user_stat(?)\n-- 输出参数：total（注册为 OUT 参数，执行后按名取值）",
                result.getSql());
        assertEquals("proc_user_stat", result.getTableName());
    }

    /** T-J16：@Procedure(value) 简写形态 + 方法名兜底 + 多参数 ? 占位个数对齐。 */
    public void testJ16ProcedureValueFormAndMethodNameFallback() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    @Procedure("proc_recalc")
                    void recalc();

                    @Procedure
                    void proc_backup();
                }

                @interface Procedure {
                    String procedureName() default "";
                    String value() default "";
                    String name() default "";
                    String outputParameterName() default "";
                }
                interface JpaRepository<T, ID> {}
                class UserEntity {
                    private Long id;
                }
                """.stripTrailing());
        assertEquals(
                "CALL proc_recalc()",
                newService().previewProcedure(method("recalc")).getSql());
        assertEquals(
                "无 procedureName/value 时按方法名兜底",
                "CALL proc_backup()",
                newService().previewProcedure(method("proc_backup")).getSql());
    }

    /** T-J16 负例：无 @Procedure 注解的方法 previewProcedure 返回 null。 */
    public void testJ16NonProcedureMethodReturnsNull() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    java.util.List<UserEntity> findByStatus(Integer status);
                }

                interface JpaRepository<T, ID> {}
                class UserEntity {
                    private Long id;
                }
                """.stripTrailing());
        assertNull(newService().previewProcedure(method("findByStatus")));
    }

    /** T-J16：@Procedure 方法 gutter 锚点存在；executor/QBE 调用锚点存在且与场景 E 不双标。 */
    public void testJ16J5J20GutterAnchors() {
        myFixture.configureByText("Demo.java", """
                public class Demo {
                    private UserRepository userRepository;

                    public void ops(Specification<UserEntity> spec) {
                        userRepository.findOne(spec);
                        userRepository.findAll(spec);
                    }
                }

                interface UserRepository extends JpaRepository<UserEntity, Long> {
                    @Procedure("proc_x")
                    void callProc();
                }

                @interface Procedure {
                    String procedureName() default "";
                    String value() default "";
                    String name() default "";
                    String outputParameterName() default "";
                }
                interface JpaRepository<T, ID> {}
                interface Specification<T> {}
                class UserEntity {
                    private Long id;
                }
                """.stripTrailing());
        // @Procedure 声明锚点
        com.intellij.codeInsight.daemon.LineMarkerInfo<?> procMarker = marker(method("callProc").getNameIdentifier());
        assertNotNull("@Procedure 方法应有 gutter 锚点", procMarker);
        // findOne（不在 crud 锚点名单） Specification 调用 → 本 provider 锚点
        com.intellij.codeInsight.daemon.LineMarkerInfo<?> findOneMarker =
                marker(call("findOne").getMethodExpression().getReferenceNameElement());
        assertNotNull("findOne(spec) 调用应有 executor 锚点", findOneMarker);
        // findAll（已在 crudAnchorMethodNames，由场景 E 承载）→ 本 provider 不重复标注（防双图标）
        com.intellij.codeInsight.daemon.LineMarkerInfo<?> findAllMarker =
                marker(call("findAll").getMethodExpression().getReferenceNameElement());
        assertNull("findAll 应由场景 E 承载，本 provider 不重复标注", findAllMarker);
    }

    // ------------------------------------------------------------------
    // T-J22：返回类型与投影
    // ------------------------------------------------------------------

    /** T-J22：Page 返回 → count 二连查询说明 + @Query.countQuery 的 count SQL 一并展示。 */
    public void testJ22PageReturnShowsCountQuery() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    @Query(value = "SELECT u FROM UserEntity u WHERE u.status = :status",
                           countQuery = "SELECT COUNT(u) FROM UserEntity u WHERE u.status = :status")
                    Page<UserEntity> findByStatus(@Param("status") Integer status);
                }

                @interface Query { String value() default ""; String countQuery() default ""; }
                @interface Param { String value(); }
                interface JpaRepository<T, ID> {}
                class Page<T> {}
                class UserEntity {
                    private Long id;
                    private Integer status;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result = newService().previewJpql(method("findByStatus"));
        assertNotNull(result);
        String sql = result.getSql();
        assertTrue("应带 Page count 二连说明: " + sql, sql.contains("返回 Page：运行时附加 COUNT 查询统计总数"));
        assertTrue("应展示 countQuery 伴随查询: " + sql, sql.contains("@Query.countQuery"));
        assertTrue("count SQL 应含 COUNT 聚合: " + sql, sql.contains("COUNT"));
    }

    /** T-J22：Slice 返回 → 多取一条判断说明；Stream 返回 → 事务消费说明。 */
    public void testJ22SliceAndStreamReturnNotes() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    Slice<UserEntity> findSliceByStatus(Integer status);
                    java.util.stream.Stream<UserEntity> readAllByStatus(Integer status);
                }

                interface JpaRepository<T, ID> {}
                class Slice<T> {}
                class UserEntity {
                    private Long id;
                    private Integer status;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult sliceResult =
                newService().previewDerivedQuery(method("findSliceByStatus"));
        assertTrue(
                "Slice 应带多取一条说明: " + sliceResult.getSql(),
                sliceResult.getSql().contains("返回 Slice：运行时多取一条判断是否还有下一页"));
        cn.song.mybatisplus.visualizer.model.PreviewResult streamResult =
                newService().previewDerivedQuery(method("readAllByStatus"));
        assertTrue(
                "Stream 应带事务消费说明: " + streamResult.getSql(),
                streamResult.getSql().contains("返回 Stream：须在事务中消费"));
    }

    /** T-J22：接口投影 → notes 级说明（列出投影属性；SELECT 列不收敛——KDoc 文档化边界）。 */
    public void testJ22InterfaceProjectionNote() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    java.util.List<UserView> findByStatus(Integer status);
                }

                interface UserView {
                    String getUserName();
                    Integer getAge();
                }

                interface JpaRepository<T, ID> {}
                class UserEntity {
                    private Long id;
                    private String userName;
                    private Integer age;
                    private Integer status;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                newService().previewDerivedQuery(method("findByStatus"));
        assertNotNull(result);
        assertTrue(
                "应带接口投影说明: " + result.getSql(),
                result.getSql().contains("接口投影 [userName, age]"));
        assertTrue(
                "投影说明应声明 SELECT 列不收敛",
                result.getSql().contains("不收敛"));
        // SELECT 保持全列展开（文档化边界：不做列收敛）
        assertTrue(
                "预览保持全列 SELECT: " + result.getSql(),
                result.getSql().contains("SELECT *") || result.getSql().contains("SELECT id"));
    }

    /**
     * T-GetterNamer 第二轮：接口投影属性名走 JavaBeans `PropertyDescriptor.getName()`。
     *
     * <p>Spring 侧都经 `BeanUtils.findPropertyForMethod` 取属性名，`getURL → URL`；无条件小写会给出
     * {@code uRL}，用户照着去实体里找不到属性。</p>
     */
    public void testProjectionNoteUsesJavaBeansPropertyForAcronymGetter() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    java.util.List<UrlView> findByStatus(Integer status);
                }

                interface UrlView {
                    String getURL();
                    String getUserName();
                }

                interface JpaRepository<T, ID> {}
                class UserEntity {
                    private Long id;
                    private Integer status;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                newService().previewDerivedQuery(method("findByStatus"));
        assertNotNull(result);
        assertTrue(
                "投影属性名应按 JavaBeans 规则（getURL → URL）: " + result.getSql(),
                result.getSql().contains("接口投影 [URL, userName]"));
    }

    /** T-J22 负例：普通 List 实体返回不带任何返回类型注释。 */
    public void testJ22PlainListReturnHasNoNotes() {
        myFixture.configureByText("UserRepository.java", """
                public interface UserRepository extends JpaRepository<UserEntity, Long> {
                    java.util.List<UserEntity> findByStatus(Integer status);
                }

                interface JpaRepository<T, ID> {}
                class UserEntity {
                    private Long id;
                    private Integer status;
                }
                """.stripTrailing());
        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                newService().previewDerivedQuery(method("findByStatus"));
        assertNotNull(result);
        assertTrue(
                "普通 List 返回不应带返回类型注释: " + result.getSql(),
                !result.getSql().contains("--"));
    }

    private com.intellij.codeInsight.daemon.LineMarkerInfo<?> marker(PsiElement element) {
        return new JpaGutterLineMarkerProvider().getLineMarkerInfo(element);
    }
}
