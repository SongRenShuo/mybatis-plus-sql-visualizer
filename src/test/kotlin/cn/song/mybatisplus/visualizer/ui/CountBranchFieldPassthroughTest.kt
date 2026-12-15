/**
 * k2j 适配注（T-SyncK2JMaster182 车道C 测试缺口收口）：
 * **依赖 convA/laneE 待合并类** `cn.song.mybatisplus.visualizer.model.FromSubQuery`
 * （D289 `Pair`→`FromSubQuery` 类型变更；本树 model 侧尚未并入）。并入前本类编译红为**预期态**。
 */
package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.FillClause
import cn.song.mybatisplus.visualizer.model.FromSubQuery
import cn.song.mybatisplus.visualizer.model.JoinClause
import cn.song.mybatisplus.visualizer.model.JoinType
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.OrderByItem
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UnionClause
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * D289：语句搬运丢失——`countConsumed` 分支与实体更新分支的字段透传。
 *
 * ## 为什么需要这组用例
 *
 * 两个分支都在 [SqlPreviewService.preview] 里**重建**语句模型，只逐字段搬了一部分：
 *  - count 分支（`SelectStatement` 17 字段搬 6 个）→ `groupBy` 丢了之后
 *    `w.groupBy("status").count(qw)` 预览成 `SELECT COUNT(*) FROM x`（1 行全表计数），
 *    而 MP 运行时返回 **N 行**（每 status 一个计数）——结果形状反向，面板上零提示；
 *  - 实体更新分支（`UpdateStatement` 9 字段搬 4 个）→ `rawTail` 丢了之后
 *    `update(entity, w.last("AND (last_total - 1 >= 0)"))` 的防超发兜底条件整条消失，
 *    预览看是正常 UPDATE，执行会超发。
 *
 * ## 判据来源（MP / MPJ 源码实证）
 *
 * - MP `SelectCount` → `SqlMethod.SELECT_COUNT.format(sqlFirst(), sqlCount(), tableName,
 *   sqlWhereEntityWrapper(true, table), sqlComment())`，其中 `sqlWhereEntityWrapper` 拼的是
 *   `${ew.sqlSegment}`，而 `AbstractWrapper.getSqlSegment() = expression.getSqlSegment() + lastSql`、
 *   `MergeSegments.getSqlSegment() = normal + groupBy + having + orderBy`
 *   → **groupBy / having / orderBy / last 尾缀都真的进 COUNT SQL**（`mybatis-plus-core:3.5.17` 源码）。
 * - MPJ `SelectJoinCount` → `SELECT_JOIN_COUNT` 模板 = `sqlFirst + sqlCount + tableName + sqlAlias
 *   + sqlFrom + mpjSqlWhereEntityWrapper + sqlComment`，`sqlFrom` = `${ew.from}`
 *   → from 子查询主表也真的进 COUNT SQL（`mybatis-plus-join-core:1.4.13` 源码）。
 * - MPJ 的 `SELECT_JOIN_COUNT` 模板**没有** `sqlDistinct` / `unionSql` 位（只有 One/List/Maps 有）
 *   ——这一点在 {@link #testCountPreservesDistinct} / {@link #testCountPreservesUnions} 的注释里
 *   标成「预览比 MP 多显示」，按计划册 A1 口径仍断言出现（宁可多显示不可静默丢）。
 */
class CountBranchFieldPassthroughTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        // O-97 治理：进态恢复出厂默认，截断跨类全局设置态泄漏
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    private fun newService() = SqlPreviewService(project)

    /** 文件内第一个方法调用（既有测试同款 helper）。 */
    private fun anchor(): PsiElement {
        val file = myFixture.file
        val methodCall = PsiTreeUtil.findChildOfType(file, PsiMethodCallExpression::class.java)
        if (methodCall != null) return methodCall
        val variable = PsiTreeUtil.findChildOfType(file, PsiLocalVariable::class.java)
        if (variable != null) return variable
        return PsiTreeUtil.findChildOfType(file, PsiLiteralExpression::class.java)
            ?: PsiTreeUtil.getDeepestFirst(file)
    }

    // ------------------------------------------------------------------
    // A1：count 分支六项字段透传
    // ------------------------------------------------------------------

    fun testCountPreservesGroupBy() {
        // `w.groupBy(status).count(qw)`：MP 返回 N 行（每 status 一个计数），预览必须是
        // `SELECT COUNT(*) ... GROUP BY status`；丢掉 GROUP BY 就变成「1 行全表计数」，形状反向。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void count() {
                    LambdaQueryWrapper<OrderEntity> w = new LambdaQueryWrapper<OrderEntity>()
                        .eq(OrderEntity::getStationId, 1001L)
                        .groupBy(OrderEntity::getStatus);
                    long total = orderService.count(w);
                }

                static class OrderEntity {
                    private Long id;
                    private Long stationId;
                    private Integer status;
                }

                static class OrderService {
                    public long count(Object w) { return 0; }
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("count(w) 消费应产出预览结果", result)
        val sql = result!!.compactSql.trim()
        assertTrue("count 产出必须保留 GROUP BY（否则结果行数形状反向）：$sql", sql.contains("GROUP BY"))
        assertTrue("GROUP BY 列必须是 status：$sql", sql.contains("status"))
        assertTrue("SELECT 仍应是 COUNT(*)：$sql", sql.startsWith("SELECT COUNT(*)"))
    }

    fun testCountPreservesHaving() {
        // having 是分组后的过滤；groupBy 丢了它无从谈起，只丢 having 的情况也存在
        // （`HAVING cnt > 1` = 过滤分组）——两条都必须进 COUNT 语句。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void count() {
                    LambdaQueryWrapper<OrderEntity> w = new LambdaQueryWrapper<OrderEntity>()
                        .groupBy(OrderEntity::getStatus)
                        .having("count(*) > 1");
                    long total = orderService.count(w);
                }

                static class OrderEntity {
                    private Long id;
                    private Integer status;
                }

                static class OrderService {
                    public long count(Object w) { return 0; }
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("count(w) 消费应产出预览结果", result)
        val sql = result!!.compactSql.trim()
        assertTrue("count 产出必须保留 GROUP BY：$sql", sql.contains("GROUP BY"))
        assertTrue("count 产出必须保留 HAVING：$sql", sql.contains("HAVING"))
    }

    fun testCountPreservesDistinct() {
        // MPJ `.distinct()` → SelectStatement.distinct。
        // ⚠ 对准 MP 的偏差（记录在案）：MPJ 的 SELECT_JOIN_COUNT 模板没有 sqlDistinct 位，
        // 严格按运行时 COUNT 不加 DISTINCT；但计划册 A1 要求断言其出现——预览是近似，
        // 宁可多显示不可静默丢。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void count() {
                    long total = orderMapper.selectJoinCount(new MPJLambdaWrapper<OrderEntity>()
                        .selectAll(OrderEntity.class)
                        .distinct()
                        .eq(OrderEntity::getStationId, 1001L));
                }

                static class OrderEntity {
                    private Long id;
                    private Long stationId;
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("selectJoinCount(w) 消费应产出预览结果", result)
        val sql = result!!.compactSql.trim()
        assertTrue("count 产出必须保留 DISTINCT：$sql", sql.contains("DISTINCT"))
    }

    fun testCountPreservesUnions() {
        // MPJ union：整段子查询消失 = 结果集少一半。
        // ⚠ 同上偏差：MPJ 的 SELECT_JOIN_COUNT 模板不含 unionSql 位（只有 One/List/Maps 有）。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void count() {
                    long total = orderMapper.selectJoinCount(new MPJLambdaWrapper<OrderEntity>()
                        .selectAll(OrderEntity.class)
                        .eq(OrderEntity::getId, 1001L)
                        .union(RefundEntity.class, r -> r.selectAll(RefundEntity.class).eq(RefundEntity::getOrderId, 1001L)));
                }

                static class OrderEntity {
                    private Long id;
                }

                static class RefundEntity {
                    private Long id;
                    private Long orderId;
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("selectJoinCount(w) 消费应产出预览结果", result)
        val sql = result!!.compactSql.trim()
        assertTrue("count 产出必须保留 UNION 子查询：$sql", sql.contains("UNION"))
    }

    fun testCountPreservesFromSubQuery() {
        // MPJ from(子查询主表)：MPJ 的 SELECT_JOIN_COUNT 模板里有 sqlFrom 位（`${ew.from}`），
        // 所以 from 子查询在 MP 运行时**真的**进 COUNT SQL；丢掉它 → FROM 用的是原表，子查询整个消失。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void count() {
                    long total = orderMapper.selectJoinCount(new MPJLambdaWrapper<OrderEntity>()
                        .selectAll(OrderEntity.class)
                        .from(w -> w.setAlias("tb").selectAll().ge(OrderEntity::getId, 0))
                        .eq(OrderEntity::getStationId, 1001L));
                }

                static class OrderEntity {
                    private Long id;
                    private Long stationId;
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("selectJoinCount(w) 消费应产出预览结果", result)
        val sql = result!!.compactSql.trim()
        assertTrue("count 产出必须保留 from 子查询主表（FROM (SELECT ...）：$sql", sql.contains("FROM (SELECT"))
    }

    fun testCountPreservesAllNonSelectFields() {
        // 13 个非 SELECT 列字段的**全量**透传判据：直接驱动纯函数 [SqlPreviewService.asCountStatement]。
        //
        // 为什么放在模型层而不是逐项造 PSI fixture：PSI 端到端只覆盖真正易错的几个语义（见上面的
        // groupBy/having/from/orderBy/limit 用例），其余字段（comment / rawFirst / rawAround /
        // unions / fillClauses / tableAlias / joins / distinct）的透传是**同一行 copy 的机械结果**——
        // 逐项造 fixture 只是把「有没有写那一行」重复验证 8 次，还引入 PSI 侧无关噪声
        // （例如 fillClauses 在 PSI 路径上另有未修缺口，见 D290 的 `parseFill` 别名归属）。
        //
        // 这条用例的价值在于「未来加字段」：一旦有人把 copy 改回重建写法，这里会立刻红。
        val base = SelectStatement(
            table = TableInfo(
                entityClassName = "OrderEntity",
                tableName = "order_entity",
                columns = listOf(ColumnInfo("id", "id", isId = true), ColumnInfo("status", "status")),
            ),
            selectColumns = listOf(ColumnRef(columnName = "id"), ColumnRef(columnName = "status")),
            tableAlias = "t",
            joins = listOf(
                JoinClause(JoinType.LEFT, "station", "st", emptyList()),
            ),
            distinct = true,
            conditions = listOf(Condition.Raw("t.status = 1")),
            groupBy = listOf(ColumnRef(tableAlias = "t", columnName = "status")),
            having = Condition.Raw("count(*) > 1"),
            orderBy = listOf(OrderByItem(ColumnRef(tableAlias = "t", columnName = "id"), asc = false)),
            limit = LimitClause(count = SqlValue.Literal("10")),
            rawFirst = "/*+ hint */",
            rawFirstParams = listOf("firstParam"),
            rawAround = "FOR UPDATE",
            rawAroundParams = listOf("aroundParam"),
            comment = "trace-1",
            unions = listOf(UnionClause("UNION", "SELECT 1", listOf("unionParam"))),
            fromSubQuery = FromSubQuery("(SELECT 1) sub", "t", listOf("fromParam")),
            fillClauses = listOf(
                FillClause(
                    childTable = TableInfo("StationEntity", "station", emptyList()),
                    childAlias = "st",
                    selectColumns = emptyList(),
                    tagField = "id",
                ),
            ),
            unknownMethods = listOf("byKeyword"),
        )

        val counted = newService().asCountStatement(base)

        assertEquals(
            "SELECT 列必须换成 COUNT(*)",
            listOf(ColumnRef(columnName = "*", function = "COUNT")),
            counted.selectColumns,
        )
        // 其余 16 个字段逐项断言（用 copy 保持原值的形态逐条对照，漏一个就红）
        assertEquals(base.table, counted.table)
        assertEquals("tableAlias", base.tableAlias, counted.tableAlias)
        assertEquals("joins", base.joins, counted.joins)
        assertEquals("distinct", base.distinct, counted.distinct)
        assertEquals("conditions", base.conditions, counted.conditions)
        assertEquals("groupBy", base.groupBy, counted.groupBy)
        assertEquals("having", base.having, counted.having)
        assertEquals("orderBy", base.orderBy, counted.orderBy)
        assertEquals("limit（V2：last(\"limit n\") 透传，对齐 MP ew.sqlSegment 语义）", base.limit, counted.limit)
        assertEquals("rawFirst", base.rawFirst, counted.rawFirst)
        assertEquals("rawFirstParams", base.rawFirstParams, counted.rawFirstParams)
        assertEquals("rawAround", base.rawAround, counted.rawAround)
        assertEquals("rawAroundParams", base.rawAroundParams, counted.rawAroundParams)
        assertEquals("comment", base.comment, counted.comment)
        assertEquals("unions", base.unions, counted.unions)
        assertEquals("fromSubQuery", base.fromSubQuery, counted.fromSubQuery)
        assertEquals("fillClauses", base.fillClauses, counted.fillClauses)
        assertEquals("unknownMethods", base.unknownMethods, counted.unknownMethods)
    }

    fun testCountPreservesOrderBy() {
        // orderBy 在 `MergeSegments.getSqlSegment()` 里（normal + groupBy + having + orderBy），
        // 所以 MP 的 SELECT_COUNT 也真的带 ORDER BY。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void count() {
                    LambdaQueryWrapper<OrderEntity> w = new LambdaQueryWrapper<OrderEntity>()
                        .eq(OrderEntity::getStatus, 1)
                        .orderByDesc(OrderEntity::getCreateTime);
                    long total = orderService.count(w);
                }

                static class OrderEntity {
                    private Long id;
                    private Integer status;
                    private String createTime;
                }

                static class OrderService {
                    public long count(Object w) { return 0; }
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("count(w) 消费应产出预览结果", result)
        val sql = result!!.compactSql.trim()
        assertTrue("count 产出必须保留 ORDER BY：$sql", sql.contains("ORDER BY"))
    }

    fun testCountPreservesLastLimitTail() {
        // V2 实测钉点：`last("limit 10")` + `count()` 时 base.limit 非空。
        // MP 的 SELECT_COUNT 走 `${ew.sqlSegment}`，而 `getSqlSegment()` 末尾就拼了 lastSql
        // → MP 运行时**确实**产出 `SELECT COUNT(*) ... LIMIT 10`。
        // 所以 COUNT 上的 LIMIT 透传是对齐 MP 行为，不是 bug（MySQL 语义：LIMIT 只限行数，不影响计数）。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void count() {
                    LambdaQueryWrapper<OrderEntity> w = new LambdaQueryWrapper<OrderEntity>()
                        .eq(OrderEntity::getStatus, 1)
                        .last("limit 10");
                    long total = orderService.count(w);
                }

                static class OrderEntity {
                    private Long id;
                    private Integer status;
                }

                static class OrderService {
                    public long count(Object w) { return 0; }
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("count(w) 消费应产出预览结果", result)
        val sql = result!!.compactSql.trim()
        assertTrue("count 产出必须保留 last 的 LIMIT 尾缀（对齐 MP `${'$'}{ew.sqlSegment}` 语义）：$sql", sql.contains("LIMIT"))
    }

    // ------------------------------------------------------------------
    // A2：实体更新分支 rawTail 透传
    // ------------------------------------------------------------------

    fun testEntityUpdatePreservesRawTail() {
        // 防超发兜底：`update(entity, w.last("AND (last_total - 1 >= 0)"))` 的尾缀必须出现。
        // MP 的 SqlMethod.UPDATE = `UPDATE a b c d`，其中 c = sqlWhereEntityWrapper（含 lastSql）
        // → 尾缀在 MP 运行时一定会拼进 UPDATE。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void update() {
                    StoreCouponEntity entity = new StoreCouponEntity();
                    storeCouponService.update(entity, Wrappers.<StoreCouponEntity>lambdaUpdate()
                        .eq(StoreCouponEntity::getId, 1001L)
                        .last("AND (last_total - 1 >= 0)"));
                }

                static class StoreCouponEntity {
                    @com.baomidou.mybatisplus.annotation.TableId
                    private Long id;
                    private Integer useTotal;
                }
            }
            """.trimIndent(),
        )
        val located = WrapperLocator.locateWithTable(anchor())
        assertNotNull("wrapper 变量应被定位", located)
        assertTrue(
            "service.update(entity, wrapper) 应标记 updateEntityConsumed",
            located!!.chain.updateEntityConsumed,
        )

        val result = newService().preview(anchor())
        assertNotNull("update(entity, w) 应产出预览结果", result)
        val sql = result!!.sql
        assertTrue("UPDATE 语句形状：$sql", sql.startsWith("UPDATE"))
        assertTrue("实体更新必须保留 last 尾缀（防超发兜底条件）：$sql", sql.contains("AND (last_total - 1 >= 0)"))
        // 尾缀能渲染就不该再报「`last` 无法静态解析」——那是修好之前的错误红字。
        // D299：标签形如 `last(…)`，断言必须按前缀判（旧的 `` `last` `` 精确串在新粒度下永远为真，
        // 会让这条护栏变成空绿）。
        assertTrue(
            "rawTail 已渲染时不应再报 last 未识别：${result.warning}",
            result.warning?.contains("`last") != true,
        )
    }

    fun testEntityUpdateQueryWrapperPreservesRawTail() {
        // V3 分叉实测：实体更新的 wrapper 也可以是**查询族**（`update(entity, lambdaQuery()...)`
        // ——MP 的 `IService.update(T, Wrapper<T>)` 参数类型就是 Wrapper<T>）。
        // 查询族的 converter 产物是 SelectStatement（没有 rawTail 字段），必须也能拿到尾缀。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void update() {
                    StoreCouponEntity entity = new StoreCouponEntity();
                    storeCouponService.update(entity, Wrappers.<StoreCouponEntity>lambdaQuery()
                        .eq(StoreCouponEntity::getId, 1001L)
                        .last("AND (last_total - 1 >= 0)"));
                }

                static class StoreCouponEntity {
                    @com.baomidou.mybatisplus.annotation.TableId
                    private Long id;
                    private Integer useTotal;
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("update(entity, lambdaQuery()) 应产出预览结果", result)
        val sql = result!!.sql
        assertTrue("UPDATE 语句形状：$sql", sql.startsWith("UPDATE"))
        assertTrue("查询族 wrapper 的 last 尾缀同样必须保留：$sql", sql.contains("AND (last_total - 1 >= 0)"))
    }

    fun testEntityUpdatePreservesUnparsedEntitySetsNotPolluted() {
        // 反向保护：实体 SET 列仍然来自实体（不是 wrapper 的 set），且 rawTail 修复不得把
        // wrapper 上已存在的 SET 混进来重复渲染。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                public void update() {
                    StoreCouponEntity entity = new StoreCouponEntity();
                    storeCouponService.update(entity, Wrappers.<StoreCouponEntity>lambdaUpdate()
                        .eq(StoreCouponEntity::getId, 1001L));
                }

                static class StoreCouponEntity {
                    @com.baomidou.mybatisplus.annotation.TableId
                    private Long id;
                    private Integer useTotal;
                }
            }
            """.trimIndent(),
        )
        val result = newService().preview(anchor())
        assertNotNull("update(entity, w) 应产出预览结果", result)
        assertEquals(
            "实体更新 SET 列 = 实体非主键列（不含 id）：${result!!.sql}",
            """
            UPDATE store_coupon_entity
            SET use_total = ?
            WHERE id = 1001
            """.trimIndent(),
            result.sql,
        )
        assertNull("无条件/无留痕时不应有 warning", result.warning)
    }
}
