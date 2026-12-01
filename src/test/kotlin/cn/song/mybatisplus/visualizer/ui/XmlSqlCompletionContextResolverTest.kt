package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.log.MapperNamespaceIndex
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FileBasedIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * XML/注解 SQL 补全上下文解析测试（T-M27-02，M27 架构 §3.2）：
 *  - 主实体链路：Mapper 泛型基类实参（BaseMapper<X>）→ 语句方法实体参数（非 Wrapper/基本类型过滤）；
 *  - 参数名：@Param 值优先 + 实际名 + param1..N（对齐 AnnotationSqlPreviewService.paramNames 语义）；
 *  - 降级：无 namespace / 接口找不到 / 无方法 → main=null、无异常；
 *  - candidates：主实体 + 项目内 @TableName 实体（按 tableName 去重）；
 *  - resolveAnnotation：注解方法场景同链路解析。
 *
 * fixture 说明（对齐 XmlEwResolverTest / EntityResolverTableConfigTest 先例）：
 *  - @TableName 用**全限定名**书写（EntityResolver 短名兜底可识别；Light 沙盒注解类不可解析时
 *    JavaAnnotationIndex 按 FQN 文本命中 stub 索引——测试环境 libs.mp.core 真实 jar 在 classpath、
 *    但未挂载为 module classpath，PSI 无法解析 MP 库类，见 HeavyAnchorSemanticsTest 文档）；
 *  - 泛型基类 BaseMapper 在沙盒不可解析时自动落到语句方法实体参数路径（同实体断言不受影响）。
 */
class XmlSqlCompletionContextResolverTest : BasePlatformTestCase() {

    /**
     * T-StartupReadLockFreeze §十九：候选实体现在是**项目级缓存**（按 `PsiModificationTracker` 失效）。
     * Light 沙盒同一测试类共享一个 project 且测试间不改 PSI ⇒ 上一条用例的候选会漏进下一条
     * （实测 `testNoNamespaceDegradesToNullMain` 因此变红）。每个用例前清缓存，保持用例隔离。
     */
    override fun setUp() {
        super.setUp()
        XmlSqlCompletionContextResolver.clearCandidatesCacheForTest()
        XmlSqlCompletionContextResolver.tableNameEntitiesProviderForTest = null
        XmlSqlCompletionContextResolver.resetEntityCacheForTest()
    }

    // ------------------------------------------------------------------
    // fixture 工具
    // ------------------------------------------------------------------

    /** 建一个 Mapper 接口文件（package com.example）。 */
    private fun addMapperFile(content: String) {
        myFixture.addFileToProject("UserMapper.java", "package com.example;\n\n${content.trimIndent()}")
    }

    /** 以 XML 语句标签为入口解析（configureByText 建 XML 文件 → 按 id 定位语句标签）。 */
    private fun resolveXml(xml: String, id: String): SourceSqlContext {
        myFixture.configureByText("UserMapper.xml", xml.trimIndent())
        return XmlSqlCompletionContextResolver.resolveXml(project, statementTagOf(id))
    }

    /**
     * 跨文件 / 多文件场景的入口：`addFileToProject` 建文件（**不用 configureByText**——同一用例要放
     * 多个 mapper XML + config，configureByText 只服务「当前文件」语义），再按 id 定位语句标签。
     *
     * 末尾 `settleIndex()`：`resultMap="ns.id"` 的跨文件定位与 `<typeAlias>` 的 config 定位都走
     * `MapperNamespaceIndex`，Light 沙盒需 `ensureUpToDate` 才看得到刚加的文件
     * （与 `XmlSymbolNameIndexCacheTest` 同款做法）。
     */
    private fun resolveXmlFile(name: String, xml: String, id: String): SourceSqlContext {
        val file = addXmlFile(name, xml)
        settleIndex()
        return XmlSqlCompletionContextResolver.resolveXml(project, statementTagOf(file, id))
    }

    /** 项目内加一个 XML 文件（返回 PSI 文件，便于按 id 定位标签）。 */
    private fun addXmlFile(name: String, xml: String): XmlFile =
        myFixture.addFileToProject(name, xml.trimIndent()) as XmlFile

    /** 索引查询前置：等 `MapperNamespaceIndex` 追平刚加的文件（否则跨文件/别名用例假红）。 */
    private fun settleIndex() {
        FileBasedIndex.getInstance()
            .ensureUpToDate(MapperNamespaceIndex.NAME, project, GlobalSearchScope.projectScope(project))
    }

    /** 当前文件里按 `id` 定位语句标签（排除同 id 的 `<resultMap>`：语句标签名才在语句族内）。 */
    private fun statementTagOf(id: String): XmlTag = statementTagOf(myFixture.file, id)

    /** 指定文件里按 `id` 定位语句标签。 */
    private fun statementTagOf(file: com.intellij.psi.PsiFile, id: String): XmlTag =
        PsiTreeUtil.findChildrenOfType(file, XmlTag::class.java)
            .first { it.name in STATEMENT_TAGS && it.getAttributeValue("id") == id }

    private companion object {
        /** MyBatis 语句标签族（与 [XmlSqlCompletionContextResolver.resolveXml] 的入口口径一致）。 */
        val STATEMENT_TAGS = setOf("select", "insert", "update", "delete")
    }

    // ------------------------------------------------------------------
    // 1. 泛型基类主实体（BaseMapper<X> → 主表）
    // ------------------------------------------------------------------

    fun testGenericBaseMapperEntityResolved() {
        // Light 沙盒限制：跨文件类型引用 resolve 返回 null（HeavyAnchorSemanticsTest 文档实证），
        // 实体与接口同文件声明（主实体经方法参数路径命中；BaseMapper 泛型路径在沙盒不可解析，
        // 自动落到同实体兜底，断言主表结果不受影响）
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
            """,
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectOne">SELECT * FROM t_user</select>
            </mapper>
            """,
            "selectOne",
        )
        assertNotNull("泛型基类/参数实体应解析出主表", ctx.main)
        assertEquals("主表应来自 BaseMapper<DeviceInfoEntity> 实体", "t_device_info", ctx.main?.tableName)
        assertTrue("列集合应含实体字段列 id：${ctx.main?.columns}", ctx.main?.columns?.contains("id") == true)
        assertTrue("列集合应含实体字段列 name：${ctx.main?.columns}", ctx.main?.columns?.contains("name") == true)
    }

    // ------------------------------------------------------------------
    // 2. 语句方法实体参数兜底（无泛型基类时）
    // ------------------------------------------------------------------

    fun testMethodEntityParamFallback() {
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
            """.trimIndent(),
        )
        myFixture.configureByText("OrderMapper.xml", """
            <mapper namespace="com.example.OrderMapper">
              <select id="selectById">SELECT * FROM t_order WHERE id = #{id}</select>
            </mapper>
        """.trimIndent())
        val statementTag = PsiTreeUtil.findChildrenOfType(myFixture.file, XmlTag::class.java)
            .first { it.getAttributeValue("id") == "selectById" }
        val ctx = XmlSqlCompletionContextResolver.resolveXml(project, statementTag)
        assertNotNull("无泛型时应从方法实体参数兜底", ctx.main)
        assertEquals("t_order", ctx.main?.tableName)
    }

    // ------------------------------------------------------------------
    // 3. 方法参数实体优先级（泛型缺失时从参数找 + 非实体过滤）
    // ------------------------------------------------------------------

    fun testEntityParamSkipsNonEntityTypes() {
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
            """.trimIndent(),
        )
        myFixture.configureByText("UserMapper.xml", """
            <mapper namespace="com.example.UserMapper">
              <select id="selectByCondition">SELECT * FROM t_user</select>
            </mapper>
        """.trimIndent())
        val statementTag = PsiTreeUtil.findChildrenOfType(myFixture.file, XmlTag::class.java)
            .first { it.getAttributeValue("id") == "selectByCondition" }
        val ctx = XmlSqlCompletionContextResolver.resolveXml(project, statementTag)
        assertNotNull("应跳过 Long/Map 后命中第一个实体参数", ctx.main)
        assertEquals("t_user", ctx.main?.tableName)
    }

    // ------------------------------------------------------------------
    // 4. 参数名（@Param 值优先 + param1..N 补充）
    // ------------------------------------------------------------------

    fun testParamNamesParamValueFirstThenParam1N() {
        addMapperFile(
            """
            public interface UserMapper {
                UserEntity selectByCondition(@Param("userId") Long userId, String name);
            }
            """,
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectByCondition">SELECT * FROM t_user WHERE id = #{userId}</select>
            </mapper>
            """,
            "selectByCondition",
        )
        assertEquals(
            "@Param 值优先 + 实际名 + param1..N（对齐 AnnotationSqlPreviewService.paramNames）",
            listOf("userId", "name", "param1", "param2"),
            ctx.paramNames,
        )
    }

    // ------------------------------------------------------------------
    // 5. 无 namespace → main=null、无异常
    // ------------------------------------------------------------------

    fun testNoNamespaceDegradesToNullMain() {
        val ctx = resolveXml(
            """
            <mapper>
              <select id="selectList">SELECT * FROM t</select>
            </mapper>
            """,
            "selectList",
        )
        assertNull("无 namespace 时主表应为 null", ctx.main)
        assertTrue("无 namespace 时无方法参数名", ctx.paramNames.isEmpty())
        assertTrue("无 namespace 时无候选实体", ctx.candidates.isEmpty())
    }

    // ------------------------------------------------------------------
    // 6. 接口找不到 / 无方法 → main=null、无异常
    // ------------------------------------------------------------------

    fun testMapperNotFoundAndMethodNotFoundDegrade() {
        // 6a：namespace 对应接口不存在（findClass 返回 null）
        val ctxNoMapper = resolveXml(
            """
            <mapper namespace="com.example.NoSuchMapper">
              <select id="selectList">SELECT * FROM t</select>
            </mapper>
            """,
            "selectList",
        )
        assertNull("接口找不到时主表应为 null", ctxNoMapper.main)

        // 6b：接口存在但无该 id 的方法（findMethodsByName 空）
        addMapperFile(
            """
            public interface UserMapper {
                UserEntity selectList(UserEntity entity);
            }
            """,
        )
        val ctxNoMethod = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectAll">SELECT * FROM t_user</select>
            </mapper>
            """,
            "selectAll",
        )
        assertNull("无对应 id 方法时主表应为 null", ctxNoMethod.main)
    }

    // ------------------------------------------------------------------
    // 7. candidates：@TableName 实体候选（Light 沙盒 FileBasedIndex 不可用，
    //    已移至 Heavy 沙盒——HeavySqlCompletionContextResolverTest）
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 8. resolveAnnotation：注解方法场景主实体解析
    // ------------------------------------------------------------------

    fun testResolveAnnotationMethodMainEntity() {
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
            """.trimIndent(),
        )
        val method = PsiTreeUtil.findChildOfType(myFixture.file, PsiMethod::class.java)!!
        val ctx = XmlSqlCompletionContextResolver.resolveAnnotation(project, method)
        assertNotNull("注解方法场景应解析出主表", ctx.main)
        assertEquals("t_device_info", ctx.main?.tableName)
        assertEquals("注解方法参数名应含 @Param/实际名", listOf("entity"), ctx.paramNames)
    }

    // ------------------------------------------------------------------
    // §二十五：MBG selectByExample(XxxExample) 的参数不是实体
    // ------------------------------------------------------------------

    /**
     * 真机日志（2026-11-13 16:35）：`[completion] ctx: main=cust_channel_example columns=3`——
     * 把 MBG 的 Example 类当成了实体，表名推成 `cust_channel_example`、列只有 Example 的 3 个字段，
     * 列名补全于是给出完全错误的候选。修复后应按约定回查同包实体。
     */
    fun testExampleParamNotTreatedAsEntity() {
        addMapperFile(
            """
            import com.baomidou.mybatisplus.annotation.TableName;

            @TableName("cust_channel")
            public class CustChannel {
                private Long id;
                private String channelCode;
                private String channelName;
            }

            public class CustChannelExample {
                private Integer distinct;
                private String orderByClause;
                private java.util.List oredCriteria;
            }

            public interface CustChannelMapper {
                CustChannel selectByExample(CustChannelExample example);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.CustChannelMapper">
              <select id="selectByExample" parameterType="com.example.CustChannelExample" resultType="map">
                select * from cust_channel
              </select>
            </mapper>
            """.trimIndent(),
            "selectByExample",
        )
        assertEquals("主表必须取同包实体，而不是 Example 类", "cust_channel", ctx.main?.tableName)
    }

    /** 同包实体不存在时宁可 main=null，也不得把 Example 当实体（否则补全给出 xxx_example 的假列）。 */
    fun testExampleParamWithoutEntityDegradesToNull() {
        addMapperFile(
            """
            public class OrphanExample {
                private Integer distinct;
            }

            public interface OrphanMapper {
                Object selectByExample(OrphanExample example);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.OrphanMapper">
              <select id="selectByExample" parameterType="com.example.OrphanExample" resultType="map">
                select * from orphan
              </select>
            </mapper>
            """.trimIndent(),
            "selectByExample",
        )
        assertNull("Example 无对应实体时必须降级为 null", ctx.main)
    }

    /**
     * §二十九：实体解析必须按「类名 + 文件版本」缓存。
     *
     * 真机实测 `EntityResolver.resolve` 对同一实体每次 9 秒（`resolve=9314/9447/9259ms` 三连），
     * 而它自己的缓存键含 PSI identity，PSI 一重建就失配 ⇒ 每次点击重算。这里钉住「第二次不再解析」。
     */
    fun testEntityResolveCached() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("cust_channel")
            public class CustChannel {
                private Long id;
                private String channelCode;
            }
            """.trimIndent(),
        )
        val xml = """
            <mapper namespace="com.example.UserMapper">
              <select id="selectAll" resultType="map">select * from cust_channel</select>
            </mapper>
        """.trimIndent()
        val first = resolveXml(xml, "selectAll")
        val second = resolveXml(xml, "selectAll")
        assertEquals("cust_channel", first.main?.tableName)
        assertEquals("cust_channel", second.main?.tableName)
        assertEquals(
            "同一实体只应真正解析一次（第二次命中类名+版本缓存）",
            1,
            XmlSqlCompletionContextResolver.entityResolveRuns,
        )
    }

    /**
     * §二十六：mapper 接口解析不到时（MBG 风格 / 沙盒没 Load Maven），用 SQL 里的 FROM 表名反查实体。
     * 真机 16:55 出现过 `main=-`，那时补全整片为空。
     */
    fun testFromTableNameFallback() {
        // 注意：必须保留 addFileToProject 返回的 Java 文件句柄——`myFixture.file` 是后配的 XML，
        // 从它里面找 Java 类必然 NoSuchElement（本轮实测踩到）。
        val javaFile = myFixture.addFileToProject(
            "CustChannelHolder.java",
            """
            package com.example;

            @com.baomidou.mybatisplus.annotation.TableName("cust_channel")
            public class CustChannel {
                private Long id;
                private String channelCode;
                private String channelName;
            }
            """.trimIndent(),
        )
        // Light 沙盒里 EntityClassFinder 依赖索引（返回空），用注入缝提供「表名 → 实体」
        val entityClass = PsiTreeUtil.findChildrenOfType(javaFile, com.intellij.psi.PsiClass::class.java)
            .first { it.name == "CustChannel" }
        XmlSqlCompletionContextResolver.entityFinderForTest = { _, table ->
            if (table == "cust_channel") entityClass else null
        }
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.NoSuchMapperInterface">
              <select id="selectAll" resultType="map">
                select * from cust_channel where id = #{'$'}{id}
              </select>
            </mapper>
            """.trimIndent(),
            "selectAll",
        )
        XmlSqlCompletionContextResolver.entityFinderForTest = null
        assertEquals("应按 FROM 表名反查到实体", "cust_channel", ctx.main?.tableName)
        assertTrue("反查到的实体应带列", (ctx.main?.columns?.size ?: 0) >= 3)
    }

    // ------------------------------------------------------------------
    // T-ResultMapEntityResolve（2026-12-01 真机）：`<select resultMap="X">` 形态的主实体回落
    // ------------------------------------------------------------------

    /**
     * ① 真机原样（`UserMapper.xml` 同文件 `<resultMap id="userResultMap" type="…User">`）：
     * `<select id="selectById" resultMap="userResultMap">` 既没有 `resultType`/`parameterType`，
     * 方法也没有实体参数、接口也没有泛型基类 ⇒ 改前主实体 null、`main.columns` 空 ⇒
     * **整个 `<select>` 正文一个列名候选都没有**（只剩 SQL 关键字兜底，真机那格 `na` 为空白）。
     * 修后应经同文件 `<resultMap type>` 解析出主实体，列名候选非空。
     *
     * 正文的 FROM 表名**刻意与实体表名不同**（`t_user_view` vs `t_user`）：否则 §二十六 的
     * 「FROM 表名反查实体」兜底会替本用例蒙对，S2 反向验证就红不了（本轮实测踩到——沙盒里跑的是
     * 旧 jar 时本用例靠兜底假绿）。
     */
    fun testResultMapTypeResolvesMainEntityAndColumns() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="userResultMap" type="com.example.User">
                <id column="id" property="id"/>
                <result column="name" property="name"/>
              </resultMap>
              <select id="selectById" resultMap="userResultMap">
                select * from t_user_view where id = #{id}
              </select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertEquals("`<resultMap type>` 应解析出主表（FROM 表名反查不到 t_user，只能走 resultMap）", "t_user", ctx.main?.tableName)
        assertTrue("列名候选不得为空：${ctx.main?.columns}", ctx.main?.columns.orEmpty().contains("name"))
        // 真机症状的单测等价形态：正文里打 `na`（改写前整格为空，只有关键字兜底）
        val text = "select * from t_user_view where na"
        val completions = cn.song.mybatisplus.visualizer.ui.highlight.SourceSqlCompleter
            .sqlCompletions(text, text.length, ctx)
        assertTrue(
            "语句正文应出列名候选 name，实际=${completions.map { it.lookupString }}",
            completions.any { it.lookupString == "name" },
        )
    }

    /**
     * ② 回落失败必须**降级为空且不抛**：`resultMap` 指向同文件里不存在的 `<resultMap id>`。
     * 正文刻意不含 FROM/JOIN（避开 §二十六 的表名反查兜底，隔离本用例的判据）。
     */
    fun testResultMapMissingDegradesToNullMain() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectById" resultMap="noSuchResultMap">select 1</select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertNull("<resultMap> 不存在时必须降级为 main=null（不抛异常）", ctx.main)
        assertTrue("降级后仍应返回上下文对象（参数名照常）", ctx.paramNames.contains("id"))
    }

    /**
     * ③ `<resultMap extends="Y">` 一跳：自身 `type` 为空时取祖先 `<resultMap id="Y">` 的 `type`。
     */
    fun testResultMapExtendsOneHopResolvesType() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="baseUserMap" type="com.example.User">
                <id column="id" property="id"/>
              </resultMap>
              <resultMap id="userResultMap" extends="baseUserMap">
                <result column="name" property="name"/>
              </resultMap>
              <select id="selectById" resultMap="userResultMap">select 1</select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertEquals("extends 一跳应取到祖先的 type", "t_user", ctx.main?.tableName)
        assertTrue("列名候选不得为空：${ctx.main?.columns}", ctx.main?.columns.orEmpty().contains("id"))
    }

    /**
     * ④ 环形 `extends` 不得死循环／栈溢出（缺口补齐后**多节点环**）：
     * `aMap → bMap → cMap → aMap`，三跳全无 `type`。
     *
     * visited 集合在第 4 跳重见 `aMap` 即停（`LinkedHashSet` 键＝`文件路径#id`），降级 main=null。
     * 用例跑完本身就是「不死循环」的证据；S2 把 visited 判据摘掉则 StackOverflowError。
     */
    fun testResultMapExtendsCycleDoesNotHang() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="aMap" extends="bMap"/>
              <resultMap id="bMap" extends="cMap"/>
              <resultMap id="cMap" extends="aMap"/>
              <select id="selectById" resultMap="aMap">select 1</select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertNull("三节点环形 extends 必须放弃回落降级（main=null），且不得栈溢出", ctx.main)
    }

    /** ④-b 自环 `aMap extends aMap`：visited 在第二跳命中同一节点，立即停（不依赖跳数上限）。 */
    fun testResultMapExtendsSelfCycleDoesNotHang() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="selfMap" extends="selfMap"/>
              <select id="selectById" resultMap="selfMap">select 1</select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertNull("自环 extends 必须立即放弃（main=null）", ctx.main)
    }

    /**
     * ③-b `extends` **多跳**（缺口补齐 ②）：`level3 → level2 → level1 → baseUserMap(type)`，
     * 即 3 次 extends 跳转后命中 `type`。改前「只跳一跳」在这里恒 null。
     *
     * S2 反向验证：`EXTENDS_MAX_HOPS` 改成 1 ⇒ 本用例恰红（第 2 跳即被判超限）。
     */
    fun testResultMapExtendsMultiHopResolvesType() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="baseUserMap" type="com.example.User">
                <id column="id" property="id"/>
              </resultMap>
              <resultMap id="level1Map" extends="baseUserMap"/>
              <resultMap id="level2Map" extends="level1Map"/>
              <resultMap id="level3Map" extends="level2Map"/>
              <select id="selectById" resultMap="level3Map">select 1</select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertEquals("3 跳 extends 链应上溯到 baseUserMap 的 type", "t_user", ctx.main?.tableName)
        assertTrue("列名候选不得为空：${ctx.main?.columns}", ctx.main?.columns.orEmpty().contains("name"))
    }

    /**
     * ①-b 跨文件 `resultMap="ns.id"`（缺口补齐 ①）：引用带点 ⇒ 按最后一个 `.` 切
     * `namespace` + `id`，经 `MybatisXmlTargets.findMapperFileByNamespace`（`MapperNamespaceIndex`）
     * 反查目标 mapper 文件，在它的 `<resultMap>` 里按 `id` 匹配。
     *
     * 前置 `settleIndex()`：索引查询在 Light 沙盒需 `ensureUpToDate` 才看得到刚加的文件
     * （与 `XmlSymbolNameIndexCacheTest` 同款做法）。
     *
     * S2 反向验证：把 `findResultMapTag` 的跨文件分支摘掉（恒用 `contextFile`）⇒ 本用例恰红。
     */
    fun testCrossFileResultMapReferenceResolvesMainEntity() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
                private String name;
            }
            """.trimIndent(),
        )
        addXmlFile(
            "OtherMapper.xml",
            """
            <mapper namespace="com.example.OtherMapper">
              <resultMap id="baseUserMap" type="com.example.User">
                <id column="id" property="id"/>
              </resultMap>
            </mapper>
            """,
        )
        val ctx = resolveXmlFile(
            "CrossNsMapper.xml",
            """
            <mapper namespace="com.example.CrossNsMapper">
              <select id="selectById" resultMap="com.example.OtherMapper.baseUserMap">select 1</select>
            </mapper>
            """,
            "selectById",
        )
        assertEquals(
            "跨文件 ns.id 应解析到目标文件 <resultMap type> 的实体",
            "t_user",
            ctx.main?.tableName,
        )
        assertTrue("列名候选不得为空：${ctx.main?.columns}", ctx.main?.columns.orEmpty().contains("name"))
    }

    /**
     * ①-c 跨文件 `extends`（`extends="ns.id"`）：与 ①-b 同一套 `findResultMapTag` 定位，
     * 保证「多跳 + 跨文件」组合也能上溯。
     */
    fun testCrossFileResultMapExtendsResolvesType() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
            }
            """.trimIndent(),
        )
        addXmlFile(
            "ExtendsBaseMapper.xml",
            """
            <mapper namespace="com.example.ExtendsBaseMapper">
              <resultMap id="baseUserMap" type="com.example.User"/>
            </mapper>
            """,
        )
        val ctx = resolveXmlFile(
            "ExtendsChildMapper.xml",
            """
            <mapper namespace="com.example.ExtendsChildMapper">
              <resultMap id="childMap" extends="com.example.ExtendsBaseMapper.baseUserMap"/>
              <select id="selectById" resultMap="childMap">select 1</select>
            </mapper>
            """,
            "selectById",
        )
        assertEquals("跨文件 extends 应上溯到目标文件 baseUserMap 的 type", "t_user", ctx.main?.tableName)
    }

    /**
     * ② 跨文件目标 namespace **不存在** ⇒ 降级 null 且不抛（缺口补齐 ① 的边界）。
     *
     * 这是原「跨文件本轮不覆盖」用例的等价形态：`other.UserResultMap` 的 `other` 查不到 mapper 文件
     * ⇒ 打 DEBUG `reason=namespace-not-found` 后返回 null。正文不含 FROM/JOIN（避开 §二十六 兜底）。
     */
    fun testCrossFileResultMapMissingNamespaceDegradesToNull() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="userResultMap" type="com.example.User">
                <id column="id" property="id"/>
              </resultMap>
              <select id="selectById" resultMap="other.UserResultMap">select 1</select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertNull("跨文件目标 namespace 不存在时必须降级为 main=null（不抛异常）", ctx.main)
        assertTrue("降级后仍应返回上下文对象（参数名照常）", ctx.paramNames.contains("id"))
    }

    /**
     * ⑤ MyBatis **内建别名**（缺口补齐 ③-1）的**别名层**读数：`type="string"` 展开为
     * `java.lang.String`，且确实是从 `<resultMap type>` 一路走到的（不是直接调 `expand` 自证）。
     *
     * **「`java.lang.String` → PsiClass」这一段不在本类断言**：本类用默认 `IDEALight` 描述符
     * （**无 SDK**），实测 `JavaPsiFacade.findClass("java.lang.String", allScope)` 返回 **null**
     * （读数见计划册 §七），JDK 类的 PSI 解析在本沙盒恒 null。故判据 5 的读数取在
     * 「`<resultMap type="string">` → 展开产出恰为 `java.lang.String`」这一步（`resultMapTypeNameForTest`
     * 走的是生产链同一条上溯+展开逻辑），而「FQN → PsiClass」这一段由判据 6
     * （`<typeAlias alias="User" type="com.example.User">` → 端到端解析出 `t_user`）覆盖。
     *
     * S2 反向验证：把 `resultMapTypeClassOf` 里的 `MybatisTypeAliasResolver.expand` 摘掉 ⇒
     * 本用例恰红（`resultMapTypeNameForTest` 返回原值 `string`）。
     */
    fun testResultMapBuiltinTypeAliasExpandsToString() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "UserMapper.xml",
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="scalarMap" type="string"/>
              <select id="selectById" resultMap="scalarMap">select 1</select>
            </mapper>
            """.trimIndent(),
        )
        val statementTag = statementTagOf("selectById")
        // 走生产链：语句 resultMap → <resultMap type="string"> → 别名展开（这一步即本用例判据）
        val expanded = XmlSqlCompletionContextResolver.resultMapTypeNameForTest(statementTag)
        assertEquals("内建别名 string 应展开为 java.lang.String", "java.lang.String", expanded)
        // 别名命中但 JDK 类在本沙盒解析不到 ⇒ 类为 null 而非抛异常（降级契约照旧）
        assertNull(
            "本沙盒无 SDK，java.lang.String 解析不到（预期），关键是没抛异常",
            XmlSqlCompletionContextResolver.resultMapEntityClassForTest(statementTag),
        )
    }

    /**
     * ⑤-b 内建别名表本身的覆盖（纯查表，无 PSI）：常见标量/集合别名逐个断言。
     */
    fun testBuiltinTypeAliasTableCoversCommonAliases() {
        val expected = mapOf(
            "string" to "java.lang.String",
            "int" to "java.lang.Integer",
            "integer" to "java.lang.Integer",
            "long" to "java.lang.Long",
            "boolean" to "java.lang.Boolean",
            "decimal" to "java.math.BigDecimal",
            "bigdecimal" to "java.math.BigDecimal",
            "map" to "java.util.Map",
            "hashmap" to "java.util.HashMap",
            "list" to "java.util.List",
            "arraylist" to "java.util.ArrayList",
        )
        expected.forEach { (alias, fqn) ->
            assertEquals("内建别名 $alias 应展开为 $fqn", fqn, MybatisTypeAliasResolver.builtinFqn(alias))
        }
        assertNull("非别名（含点/未注册）不得命中内建表", MybatisTypeAliasResolver.builtinFqn("com.example.User"))
        assertNull("未注册的短名不得命中内建表", MybatisTypeAliasResolver.builtinFqn("User"))
    }

    /**
     * ⑥ 项目 mybatis-config 的 `<typeAlias alias="X" type="FQN"/>`（缺口补齐 ③-2）：
     * 走既有 `MapperNamespaceIndex.getConfigFiles`（`#config` 键）取 config 文件，再按 PSI 精确匹配
     * `alias`，取 `type` 的 FQN 交给 `MybatisXmlTargets.resolveClass`。
     *
     * **别名刻意取 `userAlias`（≠ 类简单名 `User`）**：第一版 fixture 用 `alias="User"`，S2 摘掉别名
     * 分支后本用例**照样绿**——`resolveClass` 的短名索引按 `User` 命中同名类，把「别名分支存在与否」
     * 完全遮住（实测读数：24 tests / 1 failed，只有内建别名用例红）。换成与类名不同的别名后，短名
     * 路线必然落空，判据才真的钉在别名分支上。
     *
     * 前置 `settleIndex()`：config 文件同样要靠索引才看得见。
     * S2 反向验证：摘掉别名分支 ⇒ 本用例恰红（`userAlias` 既非 FQN，也没有同名类）。
     */
    fun testResultMapConfigTypeAliasResolves() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
                private String name;
            }
            """.trimIndent(),
        )
        addXmlFile(
            "mybatis-config.xml",
            """
            <configuration>
              <typeAliases>
                <typeAlias alias="userAlias" type="com.example.User"/>
              </typeAliases>
              <mappers/>
            </configuration>
            """,
        )
        val ctx = resolveXmlFile(
            "AliasMapper.xml",
            """
            <mapper namespace="com.example.AliasMapper">
              <resultMap id="aliasMap" type="userAlias">
                <id column="id" property="id"/>
              </resultMap>
              <select id="selectById" resultMap="aliasMap">select 1</select>
            </mapper>
            """,
            "selectById",
        )
        assertEquals(
            "<typeAlias alias=userAlias> 应展开为 com.example.User 并解析出主表",
            "t_user",
            ctx.main?.tableName,
        )
        assertTrue("列名候选不得为空：${ctx.main?.columns}", ctx.main?.columns.orEmpty().contains("name"))
    }

    /**
     * ⑦ 别名与类名**都不匹配** ⇒ null 且不抛（缺口补齐 ③ 的边界）：
     * `type="NoSuchAlias"` 既不在内建表、也不在项目 `<typeAlias>`、短名索引也没有同名类。
     */
    fun testResultMapUnknownTypeAliasDegradesToNull() {
        addMapperFile(
            """
            @com.baomidou.mybatisplus.annotation.TableName("t_user")
            public class User {
                private Long id;
            }

            public interface UserMapper {
                User selectById(Long id);
            }
            """.trimIndent(),
        )
        val ctx = resolveXml(
            """
            <mapper namespace="com.example.UserMapper">
              <resultMap id="bogusMap" type="NoSuchAlias"/>
              <select id="selectById" resultMap="bogusMap">select 1</select>
            </mapper>
            """.trimIndent(),
            "selectById",
        )
        assertNull("别名与类名都不匹配时必须降级为 main=null（不抛异常）", ctx.main)
        assertTrue("降级后仍应返回上下文对象", ctx.paramNames.contains("id"))
    }
}
