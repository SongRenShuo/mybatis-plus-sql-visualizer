package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.log.MapperNamespaceIndex;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.indexing.FileBasedIndex;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Set;

/**
 * XML/注解 SQL 补全上下文解析测试（T-M27-02，M27 架构 §3.2）：
 *  - 主实体链路：Mapper 泛型基类实参（BaseMapper<X>）→ 语句方法实体参数（非 Wrapper/基本类型过滤）；
 *  - 参数名：@Param 值优先 + 实际名 + param1..N；
 *  - 降级：无 namespace / 接口找不到 / 无方法 → main=null、无异常；
 *  - candidates：主实体 + 项目内 @TableName 实体（按 tableName 去重）；
 *  - resolveAnnotation：注解方法场景同链路解析。
 */
public class XmlSqlCompletionContextResolverTest extends BasePlatformTestCase {

    /**
     * T-StartupReadLockFreeze §十九：候选实体现在是**项目级缓存**（按 `PsiModificationTracker` 失效）。
     * Light 沙盒同一测试类共享一个 project 且测试间不改 PSI ⇒ 上一条用例的候选会漏进下一条
     * （实测 `testNoNamespaceDegradesToNullMain` 因此变红）。每个用例前清缓存，保持用例隔离。
     */
    @Override
    protected void setUp() throws Exception {
        super.setUp();
        XmlSqlCompletionContextResolver.clearCandidatesCacheForTest();
        XmlSqlCompletionContextResolver.tableNameEntitiesProviderForTest = null;
        XmlSqlCompletionContextResolver.resetEntityCacheForTest();
    }

    // ------------------------------------------------------------------
    // fixture 工具
    // ------------------------------------------------------------------

    /** 建一个 Mapper 接口文件（package com.example）。 */
    private void addMapperFile(String content) {
        myFixture.addFileToProject("UserMapper.java", "package com.example;\n\n" + content.stripIndent());
    }

    /** 以 XML 语句标签为入口解析（configureByText 建 XML 文件 → 按 id 定位语句标签）。 */
    private SourceSqlContext resolveXml(String xml, String id) {
        myFixture.configureByText("UserMapper.xml", xml.stripIndent());
        return XmlSqlCompletionContextResolver.INSTANCE.resolveXml(getProject(), statementTagOf(id));
    }

    /**
     * 跨文件 / 多文件场景的入口：{@code addFileToProject} 建文件（<b>不用 configureByText</b>——同一用例要放
     * 多个 mapper XML + config，configureByText 只服务「当前文件」语义），再按 id 定位语句标签。
     *
     * <p>末尾 {@code settleIndex()}：{@code resultMap="ns.id"} 的跨文件定位与 {@code <typeAlias>} 的
     * config 定位都走 {@link MapperNamespaceIndex}，Light 沙盒需 {@code ensureUpToDate} 才看得到刚加的文件
     * （与 {@code XmlSymbolNameIndexCacheTest} 同款做法）。</p>
     */
    private SourceSqlContext resolveXmlFile(String name, String xml, String id) {
        addXmlFile(name, xml);
        settleIndex();
        return XmlSqlCompletionContextResolver.INSTANCE.resolveXml(getProject(), statementTagOf(name, id));
    }

    /** 项目内加一个 XML 文件（返回 PSI 文件，便于按 id 定位标签）。 */
    private XmlFile addXmlFile(String name, String xml) {
        return (XmlFile) myFixture.addFileToProject(name, xml.stripIndent());
    }

    /** 索引查询前置：等 {@link MapperNamespaceIndex} 追平刚加的文件（否则跨文件/别名用例假红）。 */
    private void settleIndex() {
        FileBasedIndex.getInstance()
                .ensureUpToDate(MapperNamespaceIndex.NAME, getProject(), GlobalSearchScope.projectScope(getProject()));
    }

    /** 当前文件里按 {@code id} 定位语句标签（排除同 id 的 {@code <resultMap>}：语句标签名才在语句族内）。 */
    private XmlTag statementTagOf(String id) {
        return statementTagOf(myFixture.getFile(), id);
    }

    /** 指定文件里按 {@code id} 定位语句标签（经 TempDirFixture.getFile → PsiManager，k2j 无 getAllFiles）。 */
    private XmlTag statementTagOf(String fileName, String id) {
        com.intellij.openapi.vfs.VirtualFile vf = myFixture.getTempDirFixture().getFile(fileName);
        if (vf == null) {
            throw new AssertionError("未找到文件 " + fileName);
        }
        PsiFile file = com.intellij.psi.PsiManager.getInstance(getProject()).findFile(vf);
        if (!(file instanceof XmlFile)) {
            throw new AssertionError("文件不是 XML: " + fileName);
        }
        return statementTagOf(file, id);
    }

    private XmlTag statementTagOf(PsiFile file, String id) {
        return PsiTreeUtil.findChildrenOfType(file, XmlTag.class).stream()
                .filter(t -> STATEMENT_TAGS.contains(t.getName()) && id.equals(t.getAttributeValue("id")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("未找到 id=" + id + " 的语句标签"));
    }

    /** MyBatis 语句标签族（与 {@code XmlSqlCompletionContextResolver.resolveXml} 的入口口径一致）。 */
    private static final Set<String> STATEMENT_TAGS = Set.of("select", "insert", "update", "delete");

    // ------------------------------------------------------------------
    // 1. 泛型基类主实体（BaseMapper<X> → 主表）
    // ------------------------------------------------------------------

    public void testGenericBaseMapperEntityResolved() throws Exception {
        addMapperFile(
                """
                @com.baomidou.mybatisplus.annotation.TableName("t_device_info")
                public class DeviceInfoEntity {
                    private Long id;
                    private String name;
                }

                public interface UserMapper extends BaseMapper<DeviceInfoEntity> {
                    DeviceInfoEntity selectOne(DeviceInfoEntity entity);
                }
                """
        );
        SourceSqlContext ctx = resolveXml(
                """
                <mapper namespace="com.example.UserMapper">
                  <select id="selectOne">SELECT * FROM t_user</select>
                </mapper>
                """,
                "selectOne"
        );
        assertNotNull("泛型基类/参数实体应解析出主表", ctx.getMain());
        assertEquals("主表应来自 BaseMapper<DeviceInfoEntity> 实体", "t_device_info", ctx.getMain().tableName);
        assertTrue("列集合应含实体字段列 id：" + ctx.getMain().columns, ctx.getMain().columns.contains("id"));
        assertTrue("列集合应含实体字段列 name：" + ctx.getMain().columns, ctx.getMain().columns.contains("name"));
    }

    // ------------------------------------------------------------------
    // 2. 语句方法实体参数兜底（无泛型基类时）
    // ------------------------------------------------------------------

    public void testMethodEntityParamFallback() throws Exception {
        myFixture.addFileToProject(
                "OrderMapper.java",
                """
                package com.example;

                @com.baomidou.mybatisplus.annotation.TableName("t_order")
                public class OrderEntity {
                    private Long id;
                    private String orderNo;
                }

                public interface OrderMapper {
                    OrderEntity selectById(OrderEntity entity);
                }
                """.stripTrailing()
        );
        myFixture.configureByText("OrderMapper.xml", """
                <mapper namespace="com.example.OrderMapper">
                  <select id="selectById">SELECT * FROM t_order WHERE id = #{id}</select>
                </mapper>
                """.stripTrailing());
        XmlTag statementTag = PsiTreeUtil.findChildrenOfType(myFixture.getFile(), XmlTag.class).stream()
                .filter(t -> "selectById".equals(t.getAttributeValue("id")))
                .findFirst().get();
        SourceSqlContext ctx = XmlSqlCompletionContextResolver.INSTANCE.resolveXml(getProject(), statementTag);
        assertNotNull("无泛型时应从方法实体参数兜底", ctx.getMain());
        assertEquals("t_order", ctx.getMain().tableName);
    }

    // ------------------------------------------------------------------
    // 3. 方法参数实体优先级（泛型缺失时从参数找 + 非实体过滤）
    // ------------------------------------------------------------------

    public void testEntityParamSkipsNonEntityTypes() throws Exception {
        myFixture.addFileToProject(
                "UserMapper.java",
                """
                package com.example;

                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class UserEntity {
                    private Long id;
                }

                public interface UserMapper {
                    UserEntity selectByCondition(Long id, java.util.Map<String, Object> condition, UserEntity entity);
                }
                """.stripTrailing()
        );
        myFixture.configureByText("UserMapper.xml", """
                <mapper namespace="com.example.UserMapper">
                  <select id="selectByCondition">SELECT * FROM t_user</select>
                </mapper>
                """.stripTrailing());
        XmlTag statementTag = PsiTreeUtil.findChildrenOfType(myFixture.getFile(), XmlTag.class).stream()
                .filter(t -> "selectByCondition".equals(t.getAttributeValue("id")))
                .findFirst().get();
        SourceSqlContext ctx = XmlSqlCompletionContextResolver.INSTANCE.resolveXml(getProject(), statementTag);
        assertNotNull("应跳过 Long/Map 后命中第一个实体参数", ctx.getMain());
        assertEquals("t_user", ctx.getMain().tableName);
    }

    // ------------------------------------------------------------------
    // 4. 参数名（@Param 值优先 + param1..N 补充）
    // ------------------------------------------------------------------

    public void testParamNamesParamValueFirstThenParam1N() throws Exception {
        addMapperFile(
                """
                public interface UserMapper {
                    UserEntity selectByCondition(@Param("userId") Long userId, String name);
                }
                """
        );
        SourceSqlContext ctx = resolveXml(
                """
                <mapper namespace="com.example.UserMapper">
                  <select id="selectByCondition">SELECT * FROM t_user WHERE id = #{userId}</select>
                </mapper>
                """,
                "selectByCondition"
        );
        assertEquals(
                "@Param 值优先 + 实际名 + param1..N",
                List.of("userId", "name", "param1", "param2"),
                ctx.getParamNames()
        );
    }

    // ------------------------------------------------------------------
    // 5. 无 namespace → main=null、无异常
    // ------------------------------------------------------------------

    public void testNoNamespaceDegradesToNullMain() throws Exception {
        SourceSqlContext ctx = resolveXml(
                """
                <mapper>
                  <select id="selectList">SELECT * FROM t</select>
                </mapper>
                """,
                "selectList"
        );
        assertNull("无 namespace 时主表应为 null", ctx.getMain());
        assertTrue("无 namespace 时无方法参数名", ctx.getParamNames().isEmpty());
        assertTrue("无 namespace 时无候选实体", ctx.getCandidates().isEmpty());
    }

    // ------------------------------------------------------------------
    // 6. 接口找不到 / 无方法 → main=null、无异常
    // ------------------------------------------------------------------

    public void testMapperNotFoundAndMethodNotFoundDegrade() throws Exception {
        // 6a：namespace 对应接口不存在（findClass 返回 null）
        SourceSqlContext ctxNoMapper = resolveXml(
                """
                <mapper namespace="com.example.NoSuchMapper">
                  <select id="selectList">SELECT * FROM t</select>
                </mapper>
                """,
                "selectList"
        );
        assertNull("接口找不到时主表应为 null", ctxNoMapper.getMain());

        // 6b：接口存在但无该 id 的方法（findMethodsByName 空）
        addMapperFile(
                """
                public interface UserMapper {
                    UserEntity selectList(UserEntity entity);
                }
                """
        );
        SourceSqlContext ctxNoMethod = resolveXml(
                """
                <mapper namespace="com.example.UserMapper">
                  <select id="selectAll">SELECT * FROM t_user</select>
                </mapper>
                """,
                "selectAll"
        );
        assertNull("无对应 id 方法时主表应为 null", ctxNoMethod.getMain());
    }

    // ------------------------------------------------------------------
    // 8. resolveAnnotation：注解方法场景主实体解析
    // ------------------------------------------------------------------

    public void testResolveAnnotationMethodMainEntity() throws Exception {
        myFixture.configureByText(
                "UserMapper.java",
                """
                package com.example;

                @com.baomidou.mybatisplus.annotation.TableName("t_device_info")
                public class DeviceInfoEntity {
                    private Long id;
                }

                public interface UserMapper {
                    @Select("SELECT * FROM t_device_info WHERE id = #{id}")
                    DeviceInfoEntity selectByEntity(DeviceInfoEntity entity);
                }
                """.stripTrailing()
        );
        PsiMethod method = PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiMethod.class);
        SourceSqlContext ctx = XmlSqlCompletionContextResolver.INSTANCE.resolveAnnotation(getProject(), method);
        assertNotNull("注解方法场景应解析出主表", ctx.getMain());
        assertEquals("t_device_info", ctx.getMain().tableName);
        assertEquals("注解方法参数名应含 @Param/实际名", List.of("entity"), ctx.getParamNames());
    }

    // ------------------------------------------------------------------
    // T-ResultMapEntityResolve（2026-12-01 真机）：`<select resultMap="X">` 形态的主实体回落
    // ------------------------------------------------------------------

    /**
     * ① 真机原样（{@code UserMapper.xml} 同文件 {@code <resultMap id="userResultMap" type="…User">}）：
     * {@code <select id="selectById" resultMap="userResultMap">} 既没有 {@code resultType}/{@code parameterType}，
     * 方法也没有实体参数、接口也没有泛型基类 ⇒ 改前主实体 null、{@code main.columns} 空 ⇒
     * <b>整个 {@code <select>} 正文一个列名候选都没有</b>（只剩 SQL 关键字兜底，真机那格 {@code na} 为空白）。
     * 修后应经同文件 {@code <resultMap type>} 解析出主实体，列名候选非空。
     *
     * <p>正文的 FROM 表名<b>刻意与实体表名不同</b>（{@code t_user_view} vs {@code t_user}）：否则 §二十六 的
     * 「FROM 表名反查实体」兜底会替本用例蒙对，S2 反向验证就红不了。</p>
     */
    public void testResultMapTypeResolvesMainEntityAndColumns() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                    private String name;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="userResultMap" type="com.example.User">
                    <id column="id" property="id"/>
                    <result column="name" property="name"/>
                  </resultMap>
                  <select id="selectById" resultMap="userResultMap">
                    select * from t_user_view where id = #{id}
                  </select>
                </mapper>
                """, "selectById");
        assertEquals("`<resultMap type>` 应解析出主表（FROM 表名反查不到 t_user，只能走 resultMap）",
                "t_user", ctx.getMain().tableName);
        assertTrue("列名候选不得为空：" + ctx.getMain().columns, ctx.getMain().columns.contains("name"));
        // 真机症状的单测等价形态：正文里打 `na`（改写前整格为空，只有关键字兜底）
        String text = "select * from t_user_view where na";
        List<com.intellij.codeInsight.lookup.LookupElementBuilder> completions =
                cn.song.mybatisplus.visualizer.ui.highlight.SourceSqlCompleter
                        .sqlCompletions(text, text.length(), ctx);
        assertTrue(
                "语句正文应出列名候选 name，实际=" + completions.stream().map(c -> c.getLookupString()).toList(),
                completions.stream().anyMatch(c -> "name".equals(c.getLookupString())),
        );
    }

    /**
     * ② 回落失败必须<b>降级为空且不抛</b>：{@code resultMap} 指向同文件里不存在的 {@code <resultMap id>}。
     * 正文刻意不含 FROM/JOIN（避开 §二十六 的表名反查兜底，隔离本用例的判据）。
     */
    public void testResultMapMissingDegradesToNullMain() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <select id="selectById" resultMap="noSuchResultMap">select 1</select>
                </mapper>
                """, "selectById");
        assertNull("<resultMap> 不存在时必须降级为 main=null（不抛异常）", ctx.getMain());
        assertTrue("降级后仍应返回上下文对象（参数名照常）", ctx.getParamNames().contains("id"));
    }

    /** ③ {@code <resultMap extends="Y">} 一跳：自身 {@code type} 为空时取祖先 {@code <resultMap id="Y">} 的 {@code type}。 */
    public void testResultMapExtendsOneHopResolvesType() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                    private String name;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="baseUserMap" type="com.example.User">
                    <id column="id" property="id"/>
                  </resultMap>
                  <resultMap id="userResultMap" extends="baseUserMap">
                    <result column="name" property="name"/>
                  </resultMap>
                  <select id="selectById" resultMap="userResultMap">select 1</select>
                </mapper>
                """, "selectById");
        assertEquals("extends 一跳应取到祖先的 type", "t_user", ctx.getMain().tableName);
        assertTrue("列名候选不得为空：" + ctx.getMain().columns, ctx.getMain().columns.contains("id"));
    }

    /**
     * ④ 环形 {@code extends} 不得死循环／栈溢出（缺口补齐后<b>多节点环</b>）：
     * {@code aMap → bMap → cMap → aMap}，三跳全无 {@code type}。
     *
     * <p>visited 集合在第 4 跳重见 {@code aMap} 即停（键＝{@code 文件路径#id}），降级 main=null。
     * 用例跑完本身就是「不死循环」的证据；S2 把 visited 判据摘掉则 StackOverflowError。</p>
     */
    public void testResultMapExtendsCycleDoesNotHang() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="aMap" extends="bMap"/>
                  <resultMap id="bMap" extends="cMap"/>
                  <resultMap id="cMap" extends="aMap"/>
                  <select id="selectById" resultMap="aMap">select 1</select>
                </mapper>
                """, "selectById");
        assertNull("三节点环形 extends 必须放弃回落降级（main=null），且不得栈溢出", ctx.getMain());
    }

    /** ④-b 自环 {@code aMap extends aMap}：visited 在第二跳命中同一节点，立即停（不依赖跳数上限）。 */
    public void testResultMapExtendsSelfCycleDoesNotHang() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="selfMap" extends="selfMap"/>
                  <select id="selectById" resultMap="selfMap">select 1</select>
                </mapper>
                """, "selectById");
        assertNull("自环 extends 必须立即放弃（main=null）", ctx.getMain());
    }

    /**
     * ③-b {@code extends} <b>多跳</b>（缺口补齐 ②）：{@code level3 → level2 → level1 → baseUserMap(type)}，
     * 即 3 次 extends 跳转后命中 {@code type}。改前「只跳一跳」在这里恒 null。
     *
     * <p>S2 反向验证：{@code EXTENDS_MAX_HOPS} 改成 1 ⇒ 本用例恰红（第 2 跳即被判超限）。</p>
     */
    public void testResultMapExtendsMultiHopResolvesType() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                    private String name;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="baseUserMap" type="com.example.User">
                    <id column="id" property="id"/>
                  </resultMap>
                  <resultMap id="level1Map" extends="baseUserMap"/>
                  <resultMap id="level2Map" extends="level1Map"/>
                  <resultMap id="level3Map" extends="level2Map"/>
                  <select id="selectById" resultMap="level3Map">select 1</select>
                </mapper>
                """, "selectById");
        assertEquals("3 跳 extends 链应上溯到 baseUserMap 的 type", "t_user", ctx.getMain().tableName);
        assertTrue("列名候选不得为空：" + ctx.getMain().columns, ctx.getMain().columns.contains("name"));
    }

    /**
     * ①-b 跨文件 {@code resultMap="ns.id"}（缺口补齐 ①）：引用带点 ⇒ 按最后一个 {@code .} 切
     * {@code namespace} + {@code id}，经 {@code MybatisXmlTargets.findMapperFileByNamespace}
     * （{@link MapperNamespaceIndex}）反查目标 mapper 文件，在它的 {@code <resultMap>} 里按 {@code id} 匹配。
     *
     * <p>前置 {@code settleIndex()}：索引查询在 Light 沙盒需 {@code ensureUpToDate} 才看得到刚加的文件。</p>
     */
    public void testCrossFileResultMapReferenceResolvesMainEntity() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                    private String name;
                }
                """);
        addXmlFile("OtherMapper.xml", """
                <mapper namespace="com.example.OtherMapper">
                  <resultMap id="baseUserMap" type="com.example.User">
                    <id column="id" property="id"/>
                  </resultMap>
                </mapper>
                """);
        SourceSqlContext ctx = resolveXmlFile("CrossNsMapper.xml", """
                <mapper namespace="com.example.CrossNsMapper">
                  <select id="selectById" resultMap="com.example.OtherMapper.baseUserMap">select 1</select>
                </mapper>
                """, "selectById");
        assertEquals(
                "跨文件 ns.id 应解析到目标文件 <resultMap type> 的实体",
                "t_user",
                ctx.getMain().tableName,
        );
        assertTrue("列名候选不得为空：" + ctx.getMain().columns, ctx.getMain().columns.contains("name"));
    }

    /**
     * ①-c 跨文件 {@code extends}（{@code extends="ns.id"}）：与 ①-b 同一套 {@code findResultMapTag} 定位，
     * 保证「多跳 + 跨文件」组合也能上溯。
     */
    public void testCrossFileResultMapExtendsResolvesType() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                }
                """);
        addXmlFile("ExtendsBaseMapper.xml", """
                <mapper namespace="com.example.ExtendsBaseMapper">
                  <resultMap id="baseUserMap" type="com.example.User"/>
                </mapper>
                """);
        SourceSqlContext ctx = resolveXmlFile("ExtendsChildMapper.xml", """
                <mapper namespace="com.example.ExtendsChildMapper">
                  <resultMap id="childMap" extends="com.example.ExtendsBaseMapper.baseUserMap"/>
                  <select id="selectById" resultMap="childMap">select 1</select>
                </mapper>
                """, "selectById");
        assertEquals("跨文件 extends 应上溯到目标文件 baseUserMap 的 type", "t_user", ctx.getMain().tableName);
    }

    /**
     * ② 跨文件目标 namespace <b>不存在</b> ⇒ 降级 null 且不抛（缺口补齐 ① 的边界）。
     *
     * <p>{@code other.UserResultMap} 的 {@code other} 查不到 mapper 文件 ⇒ 打 DEBUG 后返回 null。
     * 正文不含 FROM/JOIN（避开 §二十六 兜底）。</p>
     */
    public void testCrossFileResultMapMissingNamespaceDegradesToNull() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="userResultMap" type="com.example.User">
                    <id column="id" property="id"/>
                  </resultMap>
                  <select id="selectById" resultMap="other.UserResultMap">select 1</select>
                </mapper>
                """, "selectById");
        assertNull("跨文件目标 namespace 不存在时必须降级为 main=null（不抛异常）", ctx.getMain());
        assertTrue("降级后仍应返回上下文对象（参数名照常）", ctx.getParamNames().contains("id"));
    }

    /**
     * ⑤ MyBatis <b>内建别名</b>（缺口补齐 ③-1）的<b>别名层</b>读数：{@code type="string"} 展开为
     * {@code java.lang.String}，且确实是从 {@code <resultMap type>} 一路走到的（不是直接调 {@code expand} 自证）。
     *
     * <p><b>「{@code java.lang.String} → PsiClass」这一段不在本类断言</b>：本类用默认 IDEALight 描述符
     * （<b>无 SDK</b>），{@code findClass("java.lang.String", allScope)} 返回 null。故判据读数取在
     * 「{@code <resultMap type="string">} → 展开产出恰为 {@code java.lang.String}」这一步
     * （{@code resultMapTypeNameForTest} 走生产链同一条上溯+展开逻辑）。</p>
     */
    public void testResultMapBuiltinTypeAliasExpandsToString() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        myFixture.configureByText("UserMapper.xml", """
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="scalarMap" type="string"/>
                  <select id="selectById" resultMap="scalarMap">select 1</select>
                </mapper>
                """);
        XmlTag statementTag = statementTagOf("selectById");
        // 走生产链：语句 resultMap → <resultMap type="string"> → 别名展开（这一步即本用例判据）
        String expanded = XmlSqlCompletionContextResolver.resultMapTypeNameForTest(statementTag);
        assertEquals("内建别名 string 应展开为 java.lang.String", "java.lang.String", expanded);
        // 别名命中但 JDK 类在本沙盒解析不到 ⇒ 类为 null 而非抛异常（降级契约照旧）
        assertNull(
                "本沙盒无 SDK，java.lang.String 解析不到（预期），关键是没抛异常",
                XmlSqlCompletionContextResolver.resultMapEntityClassForTest(statementTag),
        );
    }

    /** ⑤-b 内建别名表本身的覆盖（纯查表，无 PSI）：常见标量/集合别名逐个断言。 */
    public void testBuiltinTypeAliasTableCoversCommonAliases() {
        assertEquals("java.lang.String", MybatisTypeAliasResolver.builtinFqn("string"));
        assertEquals("java.lang.Integer", MybatisTypeAliasResolver.builtinFqn("int"));
        assertEquals("java.lang.Integer", MybatisTypeAliasResolver.builtinFqn("integer"));
        assertEquals("java.lang.Long", MybatisTypeAliasResolver.builtinFqn("long"));
        assertEquals("java.lang.Boolean", MybatisTypeAliasResolver.builtinFqn("boolean"));
        assertEquals("java.math.BigDecimal", MybatisTypeAliasResolver.builtinFqn("decimal"));
        assertEquals("java.math.BigDecimal", MybatisTypeAliasResolver.builtinFqn("bigdecimal"));
        assertEquals("java.util.Map", MybatisTypeAliasResolver.builtinFqn("map"));
        assertEquals("java.util.HashMap", MybatisTypeAliasResolver.builtinFqn("hashmap"));
        assertEquals("java.util.List", MybatisTypeAliasResolver.builtinFqn("list"));
        assertEquals("java.util.ArrayList", MybatisTypeAliasResolver.builtinFqn("arraylist"));
        assertNull("非别名（含点/未注册）不得命中内建表", MybatisTypeAliasResolver.builtinFqn("com.example.User"));
        assertNull("未注册的短名不得命中内建表", MybatisTypeAliasResolver.builtinFqn("User"));
    }

    /**
     * ⑥ 项目 mybatis-config 的 {@code <typeAlias alias="X" type="FQN"/>}（缺口补齐 ③-2）：
     * 走既有 {@code MapperNamespaceIndex.getConfigFiles}（{@code #config} 键）取 config 文件，再按 PSI
     * 精确匹配 {@code alias}，取 {@code type} 的 FQN 交给 {@code MybatisXmlTargets.resolveClass}。
     *
     * <p><b>别名刻意取 {@code userAlias}（≠ 类简单名 {@code User}）</b>：若用 {@code alias="User"}，
     * 摘掉别名分支后本用例照样绿——{@code resolveClass} 的短名索引按 {@code User} 命中同名类，把
     * 「别名分支存在与否」完全遮住。换成与类名不同的别名后，短名路线必然落空，判据才真的钉在别名分支上。</p>
     */
    public void testResultMapConfigTypeAliasResolves() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                    private String name;
                }
                """);
        addXmlFile("mybatis-config.xml", """
                <configuration>
                  <typeAliases>
                    <typeAlias alias="userAlias" type="com.example.User"/>
                  </typeAliases>
                  <mappers/>
                </configuration>
                """);
        SourceSqlContext ctx = resolveXmlFile("AliasMapper.xml", """
                <mapper namespace="com.example.AliasMapper">
                  <resultMap id="aliasMap" type="userAlias">
                    <id column="id" property="id"/>
                  </resultMap>
                  <select id="selectById" resultMap="aliasMap">select 1</select>
                </mapper>
                """, "selectById");
        assertEquals(
                "<typeAlias alias=userAlias> 应展开为 com.example.User 并解析出主表",
                "t_user",
                ctx.getMain().tableName,
        );
        assertTrue("列名候选不得为空：" + ctx.getMain().columns, ctx.getMain().columns.contains("name"));
    }

    /**
     * ⑦ 别名与类名<b>都不匹配</b> ⇒ null 且不抛（缺口补齐 ③ 的边界）：
     * {@code type="NoSuchAlias"} 既不在内建表、也不在项目 {@code <typeAlias>}、短名索引也没有同名类。
     */
    public void testResultMapUnknownTypeAliasDegradesToNull() {
        addMapperFile("""
                @com.baomidou.mybatisplus.annotation.TableName("t_user")
                public class User {
                    private Long id;
                }

                public interface UserMapper {
                    User selectById(Long id);
                }
                """);
        SourceSqlContext ctx = resolveXml("""
                <mapper namespace="com.example.UserMapper">
                  <resultMap id="bogusMap" type="NoSuchAlias"/>
                  <select id="selectById" resultMap="bogusMap">select 1</select>
                </mapper>
                """, "selectById");
        assertNull("别名与类名都不匹配时必须降级为 main=null（不抛异常）", ctx.getMain());
        assertTrue("降级后仍应返回上下文对象", ctx.getParamNames().contains("id"));
    }
}
