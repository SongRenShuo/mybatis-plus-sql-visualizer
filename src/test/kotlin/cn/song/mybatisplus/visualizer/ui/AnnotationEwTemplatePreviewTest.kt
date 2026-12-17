package cn.song.mybatisplus.visualizer.ui

import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * D328 端到端回归：**注解预览链**（`@Select` 上的预览图标）的 MP 占位展开。
 *
 * 由来（2026-12-10 真机读数）：Mapper 方法上点「注解预览」图标，面板产物是
 * `select id, order_no, status from t_order t1 {{ew.customSqlSegment}}` + 横幅
 * 「模拟参数下表达式 ${ew.customSqlSegment} 求值为空（…需真实参数值）」。
 *
 * 根因：`AnnotationSqlPreviewService.buildResult` 调 `AnnotationSqlParser().parse(...)` 只传 5 个实参，
 * 第 6 参 `extraBindings` 缺省为空表；而 `${ew.customSqlSegment}` 的唯一片段来源
 * `XmlEwResolver` 全仓只有 XML 链一个调用点 ⇒ 注解链上 `ew` 是空 mock ⇒ 占位必然落空。
 *
 * **入口口径（LESSONS L160「每层绿≠链路通」）**：所有用例都必须从真机那条锚点路径进入——
 * `AnnotationSqlPreviewService.resolveSourceContext` + `AnnotationSqlPreviewService.preview`
 * （与 `AnnotationSqlGutterLineMarkerProvider` 的点击处理逐行同构），
 * **禁止**直接构造 `extraBindings` 或直接调 `AnnotationSqlParser().parse` 跳过反查：
 * 上一轮就是这样「每层各有绿用例，链路仍然红」的。
 */
class AnnotationEwTemplatePreviewTest : BasePlatformTestCase() {

    // ------------------------------------------------------------------
    // 真机夹具（照真机原样：注解在 Mapper、调用在 Service，两文件两方法）
    // ------------------------------------------------------------------

    private fun addEntity() {
        myFixture.addFileToProject(
            "com/example/Order.java",
            """
            package com.example;

            import com.baomidou.mybatisplus.annotation.TableId;
            import com.baomidou.mybatisplus.annotation.TableName;

            @TableName("t_order")
            public class Order {
                @TableId
                private Long id;
                private String orderNo;
                private Integer status;

                public Long getId() { return id; }
                public void setId(Long id) { this.id = id; }
                public String getOrderNo() { return orderNo; }
                public void setOrderNo(String orderNo) { this.orderNo = orderNo; }
                public Integer getStatus() { return status; }
                public void setStatus(Integer status) { this.status = status; }
            }
            """.trimIndent(),
        )
    }

    /** 真机 Mapper 原文（`${ew.customSqlSegment}` 逐字照抄）。 */
    private fun addMapper(body: String? = null) {
        mapperFile = myFixture.addFileToProject(
            "com/example/OrderMapper.java",
            """
            package com.example;

            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;
            import java.util.List;

            public interface OrderMapper {
                @Select("select id, order_no, status from t_order t1 ${'$'}{ew.customSqlSegment}")
                List<Order> query(@Param("ew") QueryWrapper<Order> qw);
            ${body.orEmpty()}
            }
            """.trimIndent(),
        )
    }

    /** 真机 Service 原文（两条条件，第一条带运行期判断——与真机逐字同形）。 */
    private fun addService(body: String) {
        myFixture.addFileToProject(
            "com/example/OrderService.java",
            """
            package com.example;

            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import java.util.List;

            public class OrderService {
                private OrderMapper orderMapper;

                public List<Order> run(String orderNo) {
            ${body.trimIndent()}
                }
            }
            """.trimIndent(),
        )
    }

    private val realMachineServiceBody = """
        QueryWrapper<Order> qw = new QueryWrapper<>();
        qw.eq(orderNo != null && !orderNo.isEmpty(), "order_no", orderNo);
        qw.eq("status", 1);
        return orderMapper.query(qw);
    """

    // ------------------------------------------------------------------
    // 入口：真机那条锚点路径（annotation → resolveSourceContext → preview）
    // ------------------------------------------------------------------

    /**
     * 真机入口：`@Select` 注解 → 源码上下文 → 预览。
     *
     * 与 `AnnotationSqlGutterLineMarkerProvider.AnnotationGutterNavigationHandler.navigate` 同构
     * （`resolveSourceContext(annotation, project)` → `preview(annotation, project, context)`），
     * 只是把 `previewAsync` 换成同步调用（测试里没有 EDT 约束）。
     */
    private fun previewAtMapperAnnotation(methodName: String = "query"): cn.song.mybatisplus.visualizer.model.PreviewResult {
        val annotation = annotationOf(methodName)
        // 与 gutter 点击处理逐行同构：先取源码上下文，再 preview
        return AnnotationSqlPreviewService.INSTANCE.preview(
            annotation,
            project,
            AnnotationSqlPreviewService.INSTANCE.resolveSourceContext(annotation, project),
        )
    }

    private var mapperFile: com.intellij.psi.PsiFile? = null

    private fun annotationOf(methodName: String): PsiAnnotation =
        PsiTreeUtil.findChildrenOfType(mapperFile ?: myFixture.file, PsiAnnotation::class.java)
            .first {
                PsiTreeUtil.getParentOfType(it, PsiMethod::class.java)?.name == methodName &&
                    AnnotationSqlPreviewService.INSTANCE.isSqlAnnotation(it)
            }

    private fun compact(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    // ------------------------------------------------------------------
    // E1 真机复刻
    // ------------------------------------------------------------------

    /**
     * E1（真机复刻）：锚点 = Mapper 方法上的注解预览入口。
     *
     * 期望产物逐字 = `select id, order_no, status from t_order t1 WHERE (order_no = ? AND status = 1)`：
     * 骨架（列/别名/表名）来自注解原文，`WHERE (…)` 来自 Service 里 wrapper 实参的片段注入。
     */
    fun testE1RealMachineAnnotationChainInjectsWrapperFragment() {
        addEntity()
        addMapper()
        addService(realMachineServiceBody)

        val result = previewAtMapperAnnotation()
        assertNotNull("注解预览必须产出结果", result)
        val sql = compact(result!!.sql)
        println("DEBUG-E1-SQL: $sql")
        println("DEBUG-E1-WARNING: ${result.warning}")
        println("DEBUG-E1-META: ${result.ewFragmentSource}")
        assertEquals(
            "select id, order_no, status from t_order t1 WHERE (order_no = ? AND status = 1)",
            sql,
        )
        assertFalse("产物不得残留占位：$sql", sql.contains("{{"))
        assertFalse("产物不得残留 MP 占位：$sql", sql.contains("\${"))
        assertNull("片段注入成功时不得有横幅：${result.warning}", result.warning)
        // D3：片段来源进载荷（面板 meta 行据此显示）
        assertEquals(
            "meta 行必须交代片段来源（P3 反向探针守这一条）",
            cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle.message("panel.meta.ewFragment.injected", 1),
            result.ewFragmentSource,
        )
    }

    /**
     * E1b（D3 落地到可见行）：面板 meta 行必须真的显示片段来源。
     *
     * 载荷里有字段 ≠ 用户看得见——`XML select: annotation` 对「注解直显」与「注解 + 片段注入」两路
     * 逐字相同，正是这一点让上一轮排障看不出片段有没有进来。本用例驱动真面板，
     * 断言可见行文本（`metaLabelForTest`），P3 反向探针据此可红。
     */
    fun testE1bPanelMetaRowShowsFragmentSource() {
        addEntity()
        addMapper()
        addService(realMachineServiceBody)
        val result = previewAtMapperAnnotation()

        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, result)
            com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents()
            val visible = panel.metaLabelForTest()
            println("DEBUG-E1B-META: $visible")
            assertTrue(
                "可见 meta 行必须含片段来源（否则「注解直显」与「注解+注入」仍不可区分）：$visible",
                visible.contains(
                    cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
                        .message("panel.meta.ewFragment.injected", 1),
                ),
            )
        } finally {
            SqlPreviewPanelSqlViewKt.clear(panel)
        }
    }

    /**
     * E8（守 R2 递归守卫的活代码，P4 探针的靶子）：片段生成必须走「**不建注解模版**」的预览。
     *
     * 若片段生成误用带模版的 [SqlPreviewService.preview]（锚点就是 wrapper 实参），wrapper 链会命中
     * 同一个 `@Select` 模版、返回「注解骨架 + 已注入片段」；`XmlEwExpander.extractWhere` 抽到的是
     * **骨架里的** ` WHERE `（本夹具骨架自带大写 `WHERE 1 = 1`），于是片段变成
     * `WHERE (1 = 1 WHERE (order_no = 'A'))` 再被注回骨架 ⇒ 产物出现二次注入。
     *
     * 本用例钉住守卫打开时的产物（骨架照抄用户模板、只替换占位——双 WHERE 是用户模板自身形态，
     * 计划 §七 口径：只提示不重写）。P4 反向探针把守卫撤掉时，本用例转红。
     */
    fun testE8FragmentGenerationIgnoresAnnotationTemplate() {
        addEntity()
        mapperFile = myFixture.addFileToProject(
            "com/example/OrderMapper.java",
            """
            package com.example;

            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;
            import java.util.List;

            public interface OrderMapper {
                @Select("select id from t_order WHERE 1 = 1 ${'$'}{ew.customSqlSegment}")
                List<Order> query(@Param("ew") QueryWrapper<Order> qw);
            }
            """.trimIndent(),
        )
        addService("""return orderMapper.query(new QueryWrapper<Order>().eq("order_no", "A"));""")

        val result = previewAtMapperAnnotation()
        val sql = compact(result.sql)
        println("DEBUG-E8-SQL: $sql")
        println("DEBUG-E8-WARNING: ${result.warning}")
        assertEquals(
            "片段必须是纯 wrapper SQL 的 WHERE（不得把骨架里的 WHERE 抽回来二次注入）",
            "select id from t_order WHERE 1 = 1 WHERE (order_no = 'A')",
            sql,
        )
    }

    // ------------------------------------------------------------------
    // E2 无调用处：失败原因必须进横幅（不得只剩含糊的「求值为空」）
    // ------------------------------------------------------------------

    /**
     * E2（反向探针的正例面）：删掉 Service ⇒ 找不到调用处。
     *
     * 产物仍以 `{{ew.customSqlSegment}}` 显式标出缺段（T-MbgExamplePreview R1 的占位模式），
     * 但横幅必须**同时**说清「未找到调用」——改动前这里只有「求值为空、需真实参数值」，
     * 把用户引向「填参数值」这条死路（注解链根本没有可填的参数行）。
     */
    fun testE2NoCallSiteReportsReasonInBanner() {
        addEntity()
        addMapper()
        // 没有 Service：接口存在但无调用处

        val result = previewAtMapperAnnotation()
        assertNotNull(result)
        val sql = compact(result!!.sql)
        println("DEBUG-E2-SQL: $sql")
        println("DEBUG-E2-WARNING: ${result.warning}")
        assertTrue("占位应以 {{…}} 显式可见：$sql", sql.contains("{{ew.customSqlSegment}}"))
        val warning = result.warning.orEmpty()
        assertTrue("横幅必须说「未找到」：$warning", warning.contains("未找到"))
        assertTrue("横幅必须说「调用」（指明缺的是调用处，不是参数值）：$warning", warning.contains("调用"))
    }

    // ------------------------------------------------------------------
    // E3 内联链实参
    // ------------------------------------------------------------------

    /** E3：Service 直接把内联链当实参（没有 wrapper 变量）——同一片段来源，产物同 E1 形态。 */
    fun testE3InlineWrapperChainArgument() {
        addEntity()
        addMapper()
        addService("""return orderMapper.query(new QueryWrapper<Order>().eq("status", 1));""")

        val result = previewAtMapperAnnotation()
        assertNotNull(result)
        val sql = compact(result!!.sql)
        println("DEBUG-E3-SQL: $sql")
        println("DEBUG-E3-WARNING: ${result.warning}")
        assertEquals("select id, order_no, status from t_order t1 WHERE (status = 1)", sql)
        assertFalse("产物不得残留占位：$sql", sql.contains("{{"))
        assertNull("片段注入成功时不得有横幅：${result.warning}", result.warning)
    }

    // ------------------------------------------------------------------
    // E4 常量 @Param（D325 口径复用）
    // ------------------------------------------------------------------

    /** E4：`@Param(LocalConstants.WRAPPER)`（常量引用）——形参名必须常量求值成 `ew` 才匹配得上占位。 */
    fun testE4ConstantParamAnnotation() {
        addEntity()
        mapperFile = myFixture.addFileToProject(
            "com/example/OrderMapper.java",
            """
            package com.example;

            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;
            import org.apache.ibatis.annotations.Select;
            import java.util.List;

            public interface OrderMapper {
                String WRAPPER = "ew";

                @Select("select id, order_no, status from t_order t1 ${'$'}{ew.customSqlSegment}")
                List<Order> query(@Param(OrderMapper.WRAPPER) QueryWrapper<Order> qw);
            }
            """.trimIndent(),
        )
        addService(realMachineServiceBody)

        val result = previewAtMapperAnnotation()
        assertNotNull(result)
        val sql = compact(result!!.sql)
        println("DEBUG-E4-SQL: $sql")
        println("DEBUG-E4-WARNING: ${result.warning}")
        assertEquals(
            "select id, order_no, status from t_order t1 WHERE (order_no = ? AND status = 1)",
            sql,
        )
        assertNull("片段注入成功时不得有横幅：${result.warning}", result.warning)
    }

    // ------------------------------------------------------------------
    // E5 多调用处：取第一处 + 提示数量
    // ------------------------------------------------------------------

    /** E5：两处调用（条件不同）→ 取第一处展开，横幅明说「有 2 处调用」（与 XML 链同口径）。 */
    fun testE5MultipleCallSitesTakeFirstWithNote() {
        addEntity()
        addMapper()
        addService(
            """
            orderMapper.query(new QueryWrapper<Order>().eq("status", 1));
            return orderMapper.query(new QueryWrapper<Order>().eq("status", 2));
            """,
        )

        val result = previewAtMapperAnnotation()
        assertNotNull(result)
        val sql = compact(result!!.sql)
        println("DEBUG-E5-SQL: $sql")
        println("DEBUG-E5-WARNING: ${result.warning}")
        assertTrue("取第一处展开：$sql", sql.contains("WHERE (status = 1)"))
        assertTrue("横幅必须说有几处调用：${result.warning}", result.warning.orEmpty().contains("有 2 处调用"))
    }

    // ------------------------------------------------------------------
    // E6 无 wrapper 形参：不进 resolver（不得挂「未找到调用」）
    // ------------------------------------------------------------------

    /** E6：`@Select("select 1")` 没有 MP 占位、也没有 wrapper 形参——产物逐字即注解原文，横幅为空。 */
    fun testE6NoWrapperParamDoesNotEnterResolver() {
        myFixture.configureByText(
            "PlainMapper.java",
            """
            import org.apache.ibatis.annotations.Select;

            public interface PlainMapper {
                @Select("select 1")
                Integer ping();
            }
            """.trimIndent(),
        )
        val result = AnnotationSqlPreviewService.INSTANCE.preview(annotationOf("ping"), project)
        assertNotNull(result)
        println("DEBUG-E6-SQL: ${result!!.sql}")
        println("DEBUG-E6-WARNING: ${result.warning}")
        assertEquals("select 1", compact(result.sql))
        assertNull("无占位时不得挂任何 ew 警示：${result.warning}", result.warning)
        assertNull("无占位时 meta 不应出现片段来源", result.ewFragmentSource)
    }

    // ------------------------------------------------------------------
    // E7 dumb 降级：说「索引未就绪」，不得说成「未找到调用」
    // ------------------------------------------------------------------

    /**
     * E7：索引未就绪（dumb 模式）时**不做检索**，但必须说清是索引问题而不是「没有调用处」。
     *
     * 改动前 dumb 分支静默返回空列表 ⇒ 结论落到「未找到调用」⇒ 用户去查一个根本不存在的调用处
     * （计划 §九 D7）。
     *
     * **入口口径偏离（如实登记，见交付报告 §7）**：本用例打在
     * [XmlEwResolver.resolveForMethod]——注解链调用的**就是**这个函数（`resolveEwBindings` 唯一的
     * 下游），但没法从 `AnnotationSqlPreviewService.preview` 整链进入：dumb 期
     * `annotation.qualifiedName`（`AnnotationSqlPreviewService.preview:81`）与
     * `resolveSourceContext` 都要查索引，平台直接抛 `IndexNotReadyException`，且真机点击走
     * `previewAsync` 的 `runWhenSmart` 重试（T-PerfSweep30 02d）——**整链在 dumb 期根本到不了
     * resolver**。这是平台语义与既有重试策略，不是 D328 引入的，也不在本册范围。
     * 故这里验证的是 D328 新增的那条分支本身：dumb ⇒ `NotFound`（原因含「索引未就绪」、
     * 不含「未找到」），且分支内零索引访问（锚点 PSI 在进 dumb 前取好）。
     */
    fun testE7DumbModeSaysIndexNotReady() {
        addEntity()
        addMapper()
        addService(realMachineServiceBody)
        // 锚点 PSI 必须在进 dumb 之前取（dumb 期 PSI 解析会抛 IndexNotReadyException）
        val method = PsiTreeUtil.findChildrenOfType(mapperFile!!, PsiMethod::class.java)
            .first { it.name == "query" }
        val placeholders = cn.song.mybatisplus.visualizer.xml.XmlEwExpander.placeholders(
            "select id, order_no, status from t_order t1 ${'$'}{ew.customSqlSegment}",
        )

        val token = com.intellij.testFramework.DumbModeTestUtils.startEternalDumbModeTask(project)
        try {
            assertTrue(
                "前置条件：必须真的进了 dumb 模式",
                com.intellij.openapi.project.DumbService.isDumb(project),
            )
            val warnings = mutableListOf<String>()
            val resolution = XmlEwResolver.resolveForMethod(method, placeholders, project, warnings, null)
            println("DEBUG-E7-RESOLUTION: $resolution")
            println("DEBUG-E7-WARNINGS: $warnings")
            assertTrue("dumb 期必须给出带原因的 NotFound：$resolution", resolution is XmlEwResolver.EwResolution.NotFound)
            val reason = (resolution as XmlEwResolver.EwResolution.NotFound).reason
            assertTrue("原因必须说「索引未就绪」：$reason", reason.contains("索引未就绪"))
            assertFalse("不得把索引未就绪说成「未找到调用」：$reason", reason.contains("未找到"))
            assertTrue("同句必须进 warnings（横幅唯一事实源）：$warnings", warnings.any { it.contains("索引未就绪") })
        } finally {
            com.intellij.testFramework.DumbModeTestUtils
                .endEternalDumbModeTaskAndWaitForSmartMode(project, token)
        }
    }
}
