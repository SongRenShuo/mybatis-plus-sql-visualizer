package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.converter.ConverterRegistry
import cn.song.mybatisplus.visualizer.converter.QueryWrapperParser
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

/**
 * WrapperLocator + EntityResolver + 全链路 PSI 集成测试（M1-02，F-01）。
 *
 * 在 LightPlatform 虚拟项目中使用真实 Java PSI 解析，验证：
 *  - 链式 / 分步两种 Wrapper 写法识别
 *  - 实体类表名 / 列名解析（命名策略）
 *  - 完整链路：PSI → WrapperChain → SelectStatement → SQL 文本
 *
 * 锚点元素通过 [anchor] 从文件内定位（不依赖 caret，LightPlatform 下更稳定）。
 */
class WrapperLocatorTest : BasePlatformTestCase() {

    /** 测试用的实体类与查询代码模板（链式写法）。 */
    private val demoCode = """
        import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

        public class Demo {
            public void query() {
                LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>()
                    .eq(DeviceInfoEntity::getId, 1001L)
                    .isNotNull(DeviceInfoEntity::getStationId);
            }

            static class DeviceInfoEntity {
                private Long id;
                private Long stationId;
                private Long shareSchemeId;
                private Integer sort;
            }
        }
    """.trimIndent()

    fun testChainStyleLocate() {
        myFixture.configureByText("Demo.java", demoCode)

        val chain = WrapperLocator.locate(anchor())
        assertNotNull("应定位到 Wrapper 调用链", chain)
        assertEquals(WrapperType.LAMBDA_QUERY, chain!!.wrapperType)
        assertEquals("DeviceInfoEntity", chain.entityClass)

        // 调用顺序：eq → isNotNull
        assertEquals(listOf("eq", "isNotNull"), chain.calls.map { it.methodName })
    }

    fun testChainStyleFullSql() {
        myFixture.configureByText("Demo.java", demoCode)
        val located = WrapperLocator.locateWithTable(anchor())!!
        val statement = QueryWrapperParser(located.table!!).parse(located.chain)
        val sql = SqlGenerator.generate(statement)

        // 测试内实体类未声明 @TableName（注解类不在测试 classpath），
        // 按 MP 默认命名策略由类名推断：DeviceInfoEntity → device_info_entity
        assertEquals(
            """
            SELECT id, station_id, share_scheme_id, sort
            FROM device_info_entity
            WHERE id = 1001
                AND station_id IS NOT NULL
            """.trimIndent(),
            sql,
        )
    }

    fun testStepByStepLocate() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>();
                    w.eq(DeviceInfoEntity::getId, 1001L);
                    w.orderByDesc(DeviceInfoEntity::getSort);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Integer sort;
                }
            }
            """.trimIndent(),
        )
        val chain = WrapperLocator.locate(anchor())
        assertNotNull(chain)
        // 分步写法应收集到变量上全部调用（eq + orderByDesc）
        assertEquals(listOf("eq", "orderByDesc"), chain!!.calls.map { it.methodName })
    }

    fun testNotWrapperReturnsNull() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    String s = "hello";
                }
            }
            """.trimIndent(),
        )
        val chain = WrapperLocator.locate(anchor())
        assertNull("非 Wrapper 代码应返回 null", chain)
    }

    fun testAndOrNestedLambda() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>()
                        .eq(DeviceInfoEntity::getId, 1L)
                        .and(x -> x.eq(DeviceInfoEntity::getStationId, 101L)
                                     .or().eq(DeviceInfoEntity::getStationId, 5L))
                        .orderByAsc(DeviceInfoEntity::getSort);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Long stationId;
                    private Long shareSchemeId;
                    private Integer sort;
                }
            }
            """.trimIndent(),
        )
        val chain = WrapperLocator.locate(anchor())
        assertNotNull("应识别 and 嵌套 lambda", chain)
        // 至少应解析出 eq、and 与 orderByAsc（or() 无参切换 M1 简化忽略）
        val methods = chain!!.calls.map { it.methodName }
        assertEquals(listOf("eq", "and", "orderByAsc"), methods)
    }

    // ------------------------------------------------------------------
    // T-M29-02/03：分页消费识别（service.page / selectPage / 链式 page 终结点）
    // ------------------------------------------------------------------

    fun testPageConsumptionLiteralLimit() {
        // 用户实测形态：service.page(new Page<>(pageNum, pageSize), wrapper) —— 字面量直接计算 LIMIT
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>()
                            .eq(DeviceInfoEntity::getId, 1001L);
                    MyService.page(new Page<>(1, 10), w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Long stationId;
                    private Integer sort;
                }
            }
            """.trimIndent(),
        )
        val pageCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "page" }
        val located = WrapperLocator.locateWithTable(pageCall)
        assertNotNull("page 消费应定位到 wrapper", located)
        val limit = located!!.chain.pageLimit
        assertNotNull("page 消费应解析出分页 LIMIT", limit)
        // offset = (1-1)*10 = 0、count = 10
        assertEquals(LimitClause(offset = SqlValue.Literal("0"), count = SqlValue.Literal("10")), limit)
    }

    fun testPageConsumptionVariableLimit() {
        // 运行时变量 pageNum/pageSize → 占位符（offset 来源标注计算公式，对齐 MP getOffet）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query(long pageNum, long pageSize) {
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>()
                            .eq(DeviceInfoEntity::getId, 1001L);
                    MyService.page(new Page<>(pageNum, pageSize), w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Long stationId;
                    private Integer sort;
                }
            }
            """.trimIndent(),
        )
        val pageCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "page" }
        val limit = WrapperLocator.locateWithTable(pageCall)!!.chain.pageLimit
        assertNotNull(limit)
        assertEquals(SqlValue.Placeholder("(pageNum - 1) * pageSize"), limit!!.offset)
        assertEquals(SqlValue.Placeholder("pageSize"), limit.count)
    }

    fun testSelectPageInlineAndChainTerminalPage() {
        // BaseMapper.selectPage 实参形态（内联 new）+ 链式 lambdaQuery()...page(Page) 终结点形态
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    MyMapper.selectPage(new Page<>(2, 20), new LambdaQueryWrapper<DeviceInfoEntity>()
                            .eq(DeviceInfoEntity::getId, 1L));
                    MyService.lambdaQuery().eq("a", "b").page(new Page<>(3, 30));
                }

                static class DeviceInfoEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        // 内联 new 形态：selectPage 消费 → LIMIT 20, 20
        val selectPageCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "selectPage" }
        val inlineLimit = WrapperLocator.locateWithTable(selectPageCall)!!.chain.pageLimit
        assertEquals(LimitClause(offset = SqlValue.Literal("20"), count = SqlValue.Literal("20")), inlineLimit)
        // 链式终结点形态：lambdaQuery()...page(Page) → LIMIT 60, 30
        val chainCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "lambdaQuery" }
        val chainLimit = WrapperLocator.locateWithTable(chainCall)!!.chain.pageLimit
        assertEquals(LimitClause(offset = SqlValue.Literal("60"), count = SqlValue.Literal("30")), chainLimit)
    }

    fun testVariableTracingInlinedValue() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query(Long methodParam) {
                    Long deviceId = 1001L;
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>()
                        .eq(DeviceInfoEntity::getId, deviceId)
                        .eq(DeviceInfoEntity::getStationId, methodParam);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Long stationId;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())!!
        val statement = QueryWrapperParser(located.table!!).parse(located.chain)
        val generated = SqlGenerator.generateWithParams(statement)

        // 变量追踪：deviceId=1001L → 内联 1001；methodParam（方法参数）→ ?
        assertEquals("id = 1001", generated.sql.substringAfter("WHERE ").substringBefore("\n").trim())
        // 第二个条件：station_id = ?（方法参数无法静态求值）
        assertEquals(listOf("methodParam"), generated.unresolvedParams)
    }

    fun testReplaceParamsOffKeepsVariablePlaceholder() {
        // M14.6「替换 ? 占位符」开关关闭：可静态求值的变量也渲染为 ?；字面量恒内联
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    Long deviceId = 1001L;
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>()
                        .eq(DeviceInfoEntity::getId, deviceId)
                        .eq(DeviceInfoEntity::getStationId, 5L);
                }

                static class DeviceInfoEntity {
                    private Long id;
                    private Long stationId;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor(), resolveVariables = false)!!
        val statement = QueryWrapperParser(located.table!!).parse(located.chain)
        val generated = SqlGenerator.generateWithParams(statement)

        // 变量 deviceId（可静态求值 1001）→ 不内联，渲染 ?；字面量 5L → 恒内联
        val whereLine = generated.sql.substringAfter("WHERE ").substringBefore("\n").trim()
        assertEquals("id = ?", whereLine)
        assertTrue("字面量应恒内联: " + generated.sql, generated.sql.contains("station_id = 5"))
        assertEquals(listOf("deviceId"), generated.unresolvedParams)
    }

    fun testVariableTracingMultiLevel() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    Long a = 1001L;
                    Long b = a;
                    LambdaQueryWrapper<DeviceInfoEntity> w = new LambdaQueryWrapper<DeviceInfoEntity>()
                        .eq(DeviceInfoEntity::getId, b);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())!!
        val statement = QueryWrapperParser(located.table!!).parse(located.chain)
        val sql = SqlGenerator.generate(statement)
        // 多级引用链：b → a → 1001L → 内联
        assertTrue("应内联变量值 1001: $sql", sql.contains("WHERE id = 1001"))
    }

    fun testMpjLambdaQueryWrapperInlineNew() {
        // P17：list(new MPJLambdaQueryWrapper<X>().select(...).eq(...)) 内联构造（无变量）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.query.MPJLambdaQueryWrapper;

            public class Demo {
                public void query() {
                    subAccountStationService.list(new MPJLambdaQueryWrapper<SubAccountStationEntity>()
                        .select(SubAccountStationEntity::getStationId)
                        .eq(SubAccountStationEntity::getAccountId, 100L));
                }

                static class SubAccountStationEntity {
                    private Long stationId;
                    private Long accountId;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到内联 MPJLambdaQueryWrapper", located)
        assertEquals(listOf("select", "eq"), located!!.chain.calls.map { it.methodName })
    }

    fun testStaticFactoryInlineGetOne() {
        // 用户反馈：getOne(Wrappers.<T>lambdaQuery().select(多列).eq(列, dto.getPhone()))
        // 静态工厂调用不产生 new 表达式、也不绑定 Wrapper 变量，需按工厂链定位
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.toolkit.Wrappers;

            public class Demo {
                public void query() {
                    MerchantEntity merchant = merchantService.getOne(Wrappers.<MerchantEntity>lambdaQuery()
                            .select(
                                    MerchantEntity::getId,
                                    MerchantEntity::getMerchantCode,
                                    MerchantEntity::getName,
                                    MerchantEntity::getPhone,
                                    MerchantEntity::getDicMerchantType,
                                    MerchantEntity::getPassword,
                                    MerchantEntity::getDicStatus,
                                    MerchantEntity::getParentId,
                                    MerchantEntity::getSubAccountName)
                            .eq(MerchantEntity::getPhone, dto.getPhone()));
                }

                static class MerchantEntity {
                    private Long id;
                    private String merchantCode;
                    private String name;
                    private String phone;
                    private Integer dicMerchantType;
                    private String password;
                    private Integer dicStatus;
                    private Long parentId;
                    private String subAccountName;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到 Wrappers 静态工厂内联链", located)
        assertEquals(WrapperType.LAMBDA_QUERY, located!!.chain.wrapperType)
        assertEquals("MerchantEntity", located.chain.entityClass)
        // 仅 Wrapper 操作（工厂调用 lambdaQuery 本身不入链）
        assertEquals(listOf("select", "eq"), located.chain.calls.map { it.methodName })
    }

    fun testStaticFactoryVariableHeld() {
        // 变量持有：LambdaQueryWrapper<T> w = Wrappers.<T>lambdaQuery().eq(...)
        // 工厂调用应从链中剔除，只保留 Wrapper 操作
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.toolkit.Wrappers;

            public class Demo {
                public void query() {
                    LambdaQueryWrapper<MerchantEntity> w = Wrappers.<MerchantEntity>lambdaQuery()
                            .eq(MerchantEntity::getPhone, "13800000000");
                }

                static class MerchantEntity {
                    private Long id;
                    private String phone;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到变量持有的 Wrappers 工厂链", located)
        assertEquals(WrapperType.LAMBDA_QUERY, located!!.chain.wrapperType)
        assertEquals("MerchantEntity", located.chain.entityClass)
        assertEquals(listOf("eq"), located.chain.calls.map { it.methodName })
    }

    fun testServiceChainFactoryLocates() {
        // T-M15-01 行为变更：`MyHelper.lambdaQuery()`（qualifier 任意引用，语法级匹配）按服务链识别。
        // 快速路径（gutter 锚点）零 resolve 约束下无法区分 service 引用与自定义工具类，宽松匹配是设计决策；
        // 真实项目 35 文件约 177 处 `service.lambdaQuery()` 依赖此识别。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    MyHelper.lambdaQuery().eq("a", "b");
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("lambdaQuery 服务链应被识别（T-M15-01）", located)
        assertEquals(WrapperType.LAMBDA_QUERY, located!!.chain.wrapperType)
    }

    fun testConsumerCallIsNotChainStart() {
        // 消费调用（update/count/remove 等）不是链起点（不在 serviceChainMethodNames）→ 不误识别
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    MyHelper.update(wrapper);
                    MyHelper.count(wrapper);
                }
            }
            """.trimIndent(),
        )
        for (name in listOf("update", "count")) {
            val call = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
                .first { it.methodExpression.referenceName == name }
            assertNull("消费调用 $name 不应被识别为链起点", WrapperLocator.locate(call))
        }
    }

    /**
     * 定位锚点元素：文件内第一个方法调用（最外层链），无调用时回退到字面量。
     */
    private fun anchor(): PsiElement {
        val file = myFixture.file
        val methodCall = PsiTreeUtil.findChildOfType(file, PsiMethodCallExpression::class.java)
        if (methodCall != null) return methodCall
        return PsiTreeUtil.findChildOfType(file, PsiLiteralExpression::class.java)
            ?: error("测试文件缺少可用的锚点元素")
    }

    // ------------------------------------------------------------------
    // T-M20-02：MPJ 官方工厂 JoinWrappers / 旧工厂 MPJWrappers
    // ------------------------------------------------------------------

    fun testJoinWrappersLambdaFactoryLocatesWithSql() {
        // T-M20-02：JoinWrappers.lambda(Class) → MPJ_LAMBDA（qualifier 文本匹配，无 MPJ classpath 也生效）；
        // selectJoinList 消费 + selectAll + eq → 完整联表 SQL（主表默认别名 t）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.toolkit.JoinWrappers;

            public class Demo {
                public void query() {
                    mapper.selectJoinList(UserEntity.class, JoinWrappers.lambda(UserEntity.class)
                            .selectAll()
                            .eq(UserEntity::getId, 1001L));
                }

                static class UserEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到 JoinWrappers.lambda 工厂链", located)
        assertEquals(WrapperType.MPJ_LAMBDA, located!!.chain.wrapperType)
        assertEquals("UserEntity", located.chain.entityClass)
        // 仅 Wrapper 操作（工厂调用 lambda 本身不入链）
        assertEquals(listOf("selectAll", "eq"), located.chain.calls.map { it.methodName })

        // 完整链路：ConverterRegistry 分发（与 SqlPreviewService 一致）→ SqlGenerator
        // 实体经 inferEntityFromChain 文本兜底（UserEntity::getId 方法引用 → 类名 + getter 属性）
        val statement = ConverterRegistry.convert(located.chain, located.table!!)!!
        assertEquals(
            """
            SELECT t.id
            FROM user_entity t
            WHERE t.id = 1001
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
    }

    fun testJoinWrappersQueryFactoryLocates() {
        // T-M20-02 关键区分：JoinWrappers.query(Class) → MPJ_QUERY（而 Wrappers.query() → QUERY，见下方回归）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.toolkit.JoinWrappers;

            public class Demo {
                public void query() {
                    mapper.selectJoinList(UserEntity.class, JoinWrappers.query(UserEntity.class)
                            .eq(UserEntity::getId, 1001L));
                }

                static class UserEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        val factoryCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "query" }
        val chain = WrapperLocator.locate(factoryCall)
        assertNotNull("JoinWrappers.query 应定位为工厂链", chain)
        assertEquals(WrapperType.MPJ_QUERY, chain!!.wrapperType)
        assertEquals("UserEntity", chain.entityClass)
    }

    fun testWrappersQueryStillMapsToQuery() {
        // T-M20-02 回归：Wrappers.query() 仍为 QUERY（qualifier 区分后不受 JoinWrappers.query → MPJ_QUERY 影响）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.toolkit.Wrappers;

            public class Demo {
                public void query() {
                    mapper.selectList(Wrappers.query().eq("id", 1001L));
                }
            }
            """.trimIndent(),
        )
        val factoryCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "query" }
        val chain = WrapperLocator.locate(factoryCall)
        assertNotNull("Wrappers.query 应定位为工厂链", chain)
        assertEquals(WrapperType.QUERY, chain!!.wrapperType)
    }

    fun testMpjWrappersOldFactoryLocates() {
        // T-M20-02：旧工厂 MPJWrappers.lambdaJoin(Class) → MPJ_LAMBDA、queryJoin(Class) → MPJ_QUERY
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.toolkit.MPJWrappers;

            public class Demo {
                public void query() {
                    mapper.selectJoinList(UserEntity.class, MPJWrappers.lambdaJoin(UserEntity.class)
                            .eq(UserEntity::getId, 1001L));
                    mapper.selectJoinList(UserEntity.class, MPJWrappers.queryJoin(UserEntity.class)
                            .eq(UserEntity::getId, 1002L));
                }

                static class UserEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        val calls = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
        val lambdaJoin = WrapperLocator.locate(calls.first { it.methodExpression.referenceName == "lambdaJoin" })
        assertNotNull("MPJWrappers.lambdaJoin 应定位为工厂链", lambdaJoin)
        assertEquals(WrapperType.MPJ_LAMBDA, lambdaJoin!!.wrapperType)
        assertEquals("UserEntity", lambdaJoin.entityClass)

        val queryJoin = WrapperLocator.locate(calls.first { it.methodExpression.referenceName == "queryJoin" })
        assertNotNull("MPJWrappers.queryJoin 应定位为工厂链", queryJoin)
        assertEquals(WrapperType.MPJ_QUERY, queryJoin!!.wrapperType)
        assertEquals("UserEntity", queryJoin.entityClass)
    }

    fun testJoinWrappersUpdateDeleteFactoryLocates() {
        // T-M21-08（原 P3-01 提前）：JoinWrappers.update(Class) → UPDATE_JOIN、delete(Class) → DELETE_JOIN
        // （Wave 1 占位返回 null，本任务补齐类型映射）；消费方法 updateJoin/deleteJoin 不误识别为链起点
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.toolkit.JoinWrappers;

            public class Demo {
                public void query() {
                    mapper.deleteJoin(UserEntity.class, JoinWrappers.delete(UserEntity.class));
                    mapper.updateJoin(entity, JoinWrappers.update(UserEntity.class));
                }

                static class UserEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        val calls = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
        val updateChain = WrapperLocator.locate(calls.first { it.methodExpression.referenceName == "update" })
        assertNotNull("JoinWrappers.update 应定位为 UPDATE_JOIN 工厂链", updateChain)
        assertEquals(WrapperType.UPDATE_JOIN, updateChain!!.wrapperType)

        val deleteChain = WrapperLocator.locate(calls.first { it.methodExpression.referenceName == "delete" })
        assertNotNull("JoinWrappers.delete 应定位为 DELETE_JOIN 工厂链", deleteChain)
        assertEquals(WrapperType.DELETE_JOIN, deleteChain!!.wrapperType)
    }

    fun testJoinWrappersUpdateFactoryChainRendersUpdateJoinSql() {
        // T-M21-08 全链路：JoinWrappers.update(Class).set(...).leftJoin(...).eq(...) →
        // UPDATE 联表 SQL（WrapperLocator → ConverterRegistry → SqlGenerator；
        // 实体经 inferEntityFromChain 文本兜底：UserEntity::getName 方法引用 → 类名 + getter 属性）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.toolkit.JoinWrappers;

            public class Demo {
                public void query() {
                    mapper.updateJoin(entity, JoinWrappers.update(UserEntity.class)
                            .set(UserEntity::getName, "x")
                            .leftJoin(AddressEntity.class, AddressEntity::getUserId, UserEntity::getId)
                            .eq(UserEntity::getId, 1001L));
                }

                static class UserEntity {
                    private Long id;
                    private String name;
                }

                static class AddressEntity {
                    private Long id;
                    private Long userId;
                }
            }
            """.trimIndent(),
        )
        val factoryCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "update" }
        val located = WrapperLocator.locateWithTable(factoryCall)
        assertNotNull("JoinWrappers.update 应定位为 UPDATE_JOIN 工厂链", located)
        assertEquals(WrapperType.UPDATE_JOIN, located!!.chain.wrapperType)
        assertEquals("UserEntity", located.chain.entityClass)
        assertEquals(listOf("set", "leftJoin", "eq"), located.chain.calls.map { it.methodName })
        assertEquals("user_entity", located.table?.tableName)

        val statement = ConverterRegistry.convert(located.chain, located.table!!)!!
        assertEquals(
            """
            UPDATE user_entity t
            LEFT JOIN address_entity addressEntity ON addressEntity.user_id = t.id
            SET t.name = 'x'
            WHERE t.id = 1001
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
    }

    fun testJoinWrappersUpdateAndNullTerminalStripped() {
        // T-M21-08：UpdateJoin 链终结点 updateAndNull()（MPJ 1.4.10+）从链中剔除（非 Wrapper 操作）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.toolkit.JoinWrappers;

            public class Demo {
                public void query() {
                    mapper.updateJoin(entity, JoinWrappers.update(UserEntity.class)
                            .set(UserEntity::getName, "x")
                            .updateAndNull());
                }

                static class UserEntity {
                    private Long id;
                    private String name;
                }
            }
            """.trimIndent(),
        )
        val factoryCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "update" }
        val located = WrapperLocator.locateWithTable(factoryCall)
        assertNotNull("JoinWrappers.update 应定位为 UPDATE_JOIN 工厂链", located)
        assertEquals(WrapperType.UPDATE_JOIN, located!!.chain.wrapperType)
        // 终结点 updateAndNull 剔除，链上仅剩 Wrapper 操作 set
        assertEquals(listOf("set"), located.chain.calls.map { it.methodName })
    }

    // ------------------------------------------------------------------
    // T-M20-03：MPJLambdaWrapper 实体变量构造（菱形 + 实体实例实参）
    // ------------------------------------------------------------------

    fun testMpjLambdaWrapperDiamondEntityVariable() {
        // T-M20-03：`new MPJLambdaWrapper<>(userEntity)` 菱形 + 实体变量实参（无泛型实参，
        // entityInfoFromType 解析不到实体）→ 从构造第一参表达式类型解析实体与表名
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.wrapper.MPJLambdaWrapper;

            public class Demo {
                public void query() {
                    UserEntity userEntity = new UserEntity();
                    mapper.selectJoinList(UserEntity.class, new MPJLambdaWrapper<>(userEntity)
                            .selectAll()
                            .eq(UserEntity::getId, 1001L));
                }

                static class UserEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到菱形实体变量构造链", located)
        assertEquals(WrapperType.MPJ_LAMBDA, located!!.chain.wrapperType)
        assertEquals("UserEntity", located.chain.entityClass)
        assertEquals("user_entity", located.table?.tableName)
        assertEquals(listOf("selectAll", "eq"), located.chain.calls.map { it.methodName })
    }

    fun testMpjLambdaWrapperDiamondEntityVariableWithAlias() {
        // T-M20-03：(T entity, alias) 双参形态——实体变量 + 字符串别名（extractConstructorAlias 复用）：
        // 实体解析 + 主表别名 u 生效
        myFixture.configureByText(
            "Demo.java",
            """
            import com.github.yulichang.wrapper.MPJLambdaWrapper;

            public class Demo {
                public void query() {
                    UserEntity userEntity = new UserEntity();
                    mapper.selectJoinList(UserEntity.class, new MPJLambdaWrapper<>(userEntity, "u")
                            .selectAll()
                            .eq(UserEntity::getId, 1001L));
                }

                static class UserEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("应定位到菱形实体变量+别名构造链", located)
        assertEquals("u", located!!.chain.constructorAlias)
        assertEquals("UserEntity", located.chain.entityClass)
        assertEquals("user_entity", located.table?.tableName)

        val statement = ConverterRegistry.convert(located.chain, located.table!!)!!
        assertEquals(
            """
            SELECT u.id
            FROM user_entity u
            WHERE u.id = 1001
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
    }

    // ------------------------------------------------------------------
    // T-M23.7：任意位置触发（eq/list 调用处）定位增强 + 选择区扫描
    // ------------------------------------------------------------------

    fun testChainStyleNewLocatesAtEqCall() {
        // 用户需求：光标在 eq 调用处（链中）也可触发——定位增强沿 parent 找最近调用、
        // 回溯链首（new wrapper 构造）构建链
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    new LambdaQueryWrapper<DeviceInfoEntity>().eq(DeviceInfoEntity::getId, 1001L);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }
            }
            """.trimIndent(),
        )
        // 光标模拟：eq 调用的实参字面量（链中任意位置）
        val eqArg = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiLiteralExpression::class.java)
            .first { it.text == "1001L" }
        val located = WrapperLocator.locateWithTable(eqArg)
        assertNotNull("eq 调用处应定位到链", located)
        assertEquals(WrapperType.LAMBDA_QUERY, located!!.chain.wrapperType)
        assertEquals("DeviceInfoEntity", located.chain.entityClass)
        assertEquals(listOf("eq"), located.chain.calls.map { it.methodName })
    }

    fun testServiceChainLocatesAtListCall() {
        // 用户需求：光标在 .list() 调用处（链尾）也可触发——回溯链首（服务工厂调用）构建链
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query() {
                    DeviceInfoService service = new DeviceInfoService();
                    service.lambdaQuery().eq("station_id", 1001L).list();
                }

                static class DeviceInfoService {
                    public Object lambdaQuery() { return null; }
                    public Object eq(String col, Object val) { return this; }
                    public Object list() { return null; }
                }
            }
            """.trimIndent(),
        )
        // 光标模拟：list 调用自身（链尾）
        val listCall = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == "list" }
        val located = WrapperLocator.locateWithTable(listCall)
        assertNotNull("list 调用处应定位到链", located)
        assertEquals(WrapperType.LAMBDA_QUERY, located!!.chain.wrapperType)
    }

    fun testPlainMethodChainNotMisdetected() {
        // 防误伤：普通方法调用（非 wrapper 链首）在任意位置 → null
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void query(Object w) {
                    helper.applyFilter(w);
                }
            }
            """.trimIndent(),
        )
        val arg = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiReferenceExpression::class.java)
            .first { it.text == "w" }
        assertNull("普通方法实参处不应误定位", WrapperLocator.locateWithTable(arg))
    }

    fun testSqlCandidatesInRangeCollectsAndDeduplicates() {
        // 选择区扫描（T-M23.7 增量，用户实测）：wrapper 链首 + 批量方法调用（getById）都是候选——
        // 两个 wrapper 链首 + 1 个批量调用 + 普通调用（applyFilter 不计）
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    new LambdaQueryWrapper<DeviceInfoEntity>().eq(DeviceInfoEntity::getId, 1L).isNotNull(DeviceInfoEntity::getId);
                    DeviceInfoService service = new DeviceInfoService();
                    service.lambdaQuery().eq("station_id", 2L).list();
                    service.getById(3L);
                    helper.applyFilter(w);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }

                static class DeviceInfoService {
                    public Object lambdaQuery() { return null; }
                    public Object eq(String col, Object val) { return this; }
                    public Object list() { return null; }
                    public Object getById(Long id) { return null; }
                }
            }
            """.trimIndent(),
        )
        val heads = WrapperLocator.sqlCandidatesInRange(myFixture.file, 0, myFixture.file.textLength)
        assertEquals("选择区应收集 3 个候选（new 链 1 + 服务链 1 + getById 批量 1，普通调用不计）", 3, heads.size)
        // 按源码顺序：new 链首（eq 调用）在前、服务链首（lambdaQuery）、批量 getById 在后
        assertTrue(heads[0].methodExpression.referenceName in listOf("eq", "isNotNull"))
        assertEquals("lambdaQuery", heads[1].methodExpression.referenceName)
        assertEquals("getById", heads[2].methodExpression.referenceName)
    }

    fun testChainHeadSummaryFormat() {
        // 摘要：wrapper 链首 → `L{行号} {类型} {表名}`；批量方法调用 → `L{行号} {方法名}`
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    new LambdaQueryWrapper<DeviceInfoEntity>().eq(DeviceInfoEntity::getId, 1L);
                    DeviceInfoService service = new DeviceInfoService();
                    service.getById(2L);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }

                static class DeviceInfoService {
                    public Object getById(Long id) { return null; }
                }
            }
            """.trimIndent(),
        )
        val candidates = WrapperLocator.sqlCandidatesInRange(myFixture.file, 0, myFixture.file.textLength)
        assertEquals(2, candidates.size)
        // wrapper 链首摘要：类型 + 表名 + 行号前缀
        val wrapperSummary = WrapperLocator.sqlCandidateSummary(candidates[0])
        assertTrue("摘要应含 Wrapper 类型: $wrapperSummary", wrapperSummary.contains("LAMBDA_QUERY"))
        assertTrue("摘要应含表名: $wrapperSummary", wrapperSummary.contains("device_info_entity"))
        assertTrue("摘要应以行号开头: $wrapperSummary", wrapperSummary.startsWith("L"))
        // 批量方法调用摘要：行号 + 方法名
        val batchSummary = WrapperLocator.sqlCandidateSummary(candidates[1])
        assertTrue("批量摘要应含方法名: $batchSummary", batchSummary.contains("getById"))
        assertTrue("批量摘要应以行号开头: $batchSummary", batchSummary.startsWith("L"))
    }

    fun testSqlCandidateLineTextAndLineOffsets() {
        // T-M23.8：代码行预览与定位——候选调用所在行完整文本 + 行首/行尾 offset
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    new LambdaQueryWrapper<DeviceInfoEntity>().eq(DeviceInfoEntity::getId, 1L);
                    DeviceInfoService service = new DeviceInfoService();
                    service.getById(2L);
                }

                static class DeviceInfoEntity {
                    private Long id;
                }

                static class DeviceInfoService {
                    public Object getById(Long id) { return null; }
                }
            }
            """.trimIndent(),
        )
        val head = WrapperLocator.sqlCandidatesInRange(myFixture.file, 0, myFixture.file.textLength).first()
        // 行文本：候选调用所在行完整内容（trim）
        val lineText = WrapperLocator.sqlCandidateLineText(head)
        assertTrue("行文本应含链代码: $lineText", lineText.contains("new LambdaQueryWrapper"))
        assertTrue("行文本应含 eq: $lineText", lineText.contains("eq"))
        // 行 offset：行首 ≤ 调用 start、行尾 ≥ 调用 end；按 offset 切出文本 = 行文本
        val (start, end) = WrapperLocator.lineOffsetsOf(head)
        assertTrue("行首应不晚于调用起点", start <= head.textRange.startOffset)
        assertTrue("行尾应不早于调用终点", end >= head.textRange.endOffset)
        val doc = myFixture.editor.document
        assertEquals("按行 offset 切出应与行文本一致", lineText, doc.getText(TextRange(start, end)).trim())
    }

    // ------------------------------------------------------------------
    // T-GetterNamer：getter 名反解走 JavaBeans / MyBatis PropertyNamer 规则
    // （连续大写缩写的 getter 不动首字母：getURL → URL，而不是 uRL）
    // ------------------------------------------------------------------

    fun testAcronymGetterColumnFromTableFieldAnnotation() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    new LambdaQueryWrapper<UrlEntity>().eq(UrlEntity::getURL, "x");
                }

                static class UrlEntity {
                    @com.baomidou.mybatisplus.annotation.TableField("url_addr")
                    private String URL;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())!!
        val statement = QueryWrapperParser(located.table!!).parse(located.chain)
        val sql = SqlGenerator.generate(statement)
        // 修复前：属性反解为 uRL → 查不中字段 URL → 兜底 u_r_l（WHERE 用伪列）
        assertTrue("WHERE 应命中 @TableField 声明的列名: $sql", sql.contains("WHERE url_addr = 'x'"))
        assertFalse("不应落到 snake 兜底伪列: $sql", sql.contains("WHERE u_r_l"))
    }

    fun testAcronymGetterColumnFallbackWithoutAnnotation() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

            public class Demo {
                public void query() {
                    new LambdaQueryWrapper<UrlEntity>().eq(UrlEntity::getURL, "x");
                }

                static class UrlEntity {
                    private String URL;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())!!
        val statement = QueryWrapperParser(located.table!!).parse(located.chain)
        val sql = SqlGenerator.generate(statement)
        // 无注解时两侧都落到朴素 snake 兜底，修复不得改变这一形态（反向对照）
        assertTrue("无注解应保持 WHERE u_r_l 兜底: $sql", sql.contains("WHERE u_r_l = 'x'"))
    }
}
