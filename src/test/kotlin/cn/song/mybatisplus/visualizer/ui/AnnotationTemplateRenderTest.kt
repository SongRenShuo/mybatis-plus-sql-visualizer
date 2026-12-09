package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate
import cn.song.mybatisplus.visualizer.xml.XmlStatementKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mapper 注解模版渲染测试（T-MapperAnnotationWrapperTemplate / D323 接线层，计划册 §五 T2-A / T2-B / T2-D）。
 *
 * **纯渲染层，不碰 PSI**：直接构造 [MapperAnnotationTemplate]（骨架）与 wrapper SQL 文本（片段），
 * 不调判定层 [cn.song.mybatisplus.visualizer.psi.MapperAnnotationTemplateLocator]（那是另一条车道）。
 * 断言的锚点是**产物文本逐字**——模版骨架必须原样保留、wrapper 只贡献占位处的片段。
 */
class AnnotationTemplateRenderTest {

    private fun compact(sql: String): String = sql.replace(Regex("\\s+"), " ").trim()

    /** 用户原文模版：`@Select("select c1, c2 from table1 t1 ${ew.customSqlSegment}")`。 */
    private fun selectTemplate(): MapperAnnotationTemplate = MapperAnnotationTemplate(
        sqlText = "select c1, c2 from table1 t1 \${ew.customSqlSegment}",
        variable = "ew",
        statementKind = XmlStatementKind.SELECT,
        methodName = "query",
        methodLine = 3,
    )

    /**
     * T2-A：wrapper 有 WHERE 条件 → 片段注入占位，产物逐字等于「骨架 + WHERE 条件」。
     *
     * 核心判据是**列清单来自注解骨架**（`c1, c2`），而不是插件自己造的实体全列
     * （`id, name, ... FROM table1`）——后者正是本需求要消灭的错产物。
     */
    @Test
    fun `T2-A_注解骨架加wrapper条件_产物逐字且列清单非实体全列`() {
        val rendered = AnnotationTemplateRenderer.render(
            template = selectTemplate(),
            wrapperSql = "SELECT id FROM t_order WHERE id = 1",
        )

        assertEquals(
            "select c1, c2 from table1 t1 WHERE (id = 1)",
            compact(rendered.sql),
        )
        // 列清单是骨架里的 c1, c2 —— 既不是实体全列，也没有被 wrapper 的表名下划线字段覆盖
        assertTrue("骨架列清单必须原样保留：${rendered.sql}", rendered.sql.contains("c1, c2"))
        assertFalse("不得退回实体全列：${rendered.sql}", rendered.sql.contains("FROM table1 WHERE"))
        // 骨架里的表名/别名保留（不是 wrapper 的 t_order）
        assertTrue(rendered.sql.contains("table1 t1"))
        assertFalse("wrapper 的表名不参与产物：${rendered.sql}", rendered.sql.contains("t_order"))
        // 片段注入成功，没有被记为缺失
        assertTrue(rendered.missingFragments.isEmpty())
        assertTrue(rendered.errors.isEmpty())
    }

    /**
     * T2-B：wrapper 无条件（生成的 SQL 里没有 WHERE）→ 模版原样，**不补 WHERE**。
     *
     * 对齐 MP 运行时：`AbstractWrapper.getCustomSqlSegment` 在条件为空时返回空串，产物就是骨架
     * 去掉占位后的文本。渲染层不得「智能修正」成 `WHERE 1=1` 或补一个空 WHERE。
     */
    @Test
    fun `T2-B_wrapper无条件_模版原样且无WHERE`() {
        val rendered = AnnotationTemplateRenderer.render(
            template = selectTemplate(),
            wrapperSql = "SELECT id FROM t_order",
        )

        assertEquals("select c1, c2 from table1 t1", compact(rendered.sql))
        assertFalse("wrapper 无条件时不得补 WHERE：${rendered.sql}", rendered.sql.contains("WHERE"))
        // 取到空串 = 合法形态，不计入缺失片段（否则接线层会误判为「片段结构性缺失」而放弃接管）
        assertTrue(rendered.missingFragments.isEmpty())
    }

    /**
     * T2-D：`@Update("update t1 set a = 1 ${ew.sqlSet}")` + wrapper 的 SET 段 → UPDATE 形态，SET 段含列赋值。
     *
     * 骨架自带的 `a = 1` 必须保留，wrapper 的 `b = 2` 接在后面——不是「用 wrapper 的 SET 覆盖骨架」，
     * 也不是把整条 wrapper UPDATE 顶掉骨架。
     */
    @Test
    fun `T2-D_update模版加sqlSet片段_SET段拼接`() {
        val template = MapperAnnotationTemplate(
            sqlText = "update t1 set a = 1 \${ew.sqlSet}",
            variable = "ew",
            statementKind = XmlStatementKind.UPDATE,
            methodName = "updateByWrapper",
        )
        val rendered = AnnotationTemplateRenderer.render(
            template = template,
            wrapperSql = "UPDATE t_order SET b = 2 WHERE id = 1",
        )

        assertEquals("update t1 set a = 1 b = 2", compact(rendered.sql))
        // UPDATE 形态：没有退化成 SELECT，也不含 wrapper 的 WHERE（sqlSet 只取 SET 段）
        assertTrue("应为 UPDATE 形态：${rendered.sql}", rendered.sql.startsWith("update t1"))
        assertFalse("sqlSet 不应带入 WHERE：${rendered.sql}", rendered.sql.contains("WHERE"))
        assertTrue("SET 段应含 wrapper 的列赋值：${rendered.sql}", rendered.sql.contains("b = 2"))
        assertTrue(rendered.missingFragments.isEmpty())
        assertTrue(rendered.errors.isEmpty())
    }

    /**
     * T2 附加：骨架里带 `#{type}` 时，该占位进 unresolvedParams（面板参数行据此建行、可回填）。
     *
     * 与 T2-A 同一模版形态再加一个 `#{}`：证明「片段注入」与「参数占位登记」互不干扰——
     * `#{type}` 变成 `?`、属性名进清单，`${ew.customSqlSegment}` 仍注入成 WHERE 片段。
     */
    @Test
    fun `T2附加_骨架含井号占位_进unresolvedParams`() {
        val template = MapperAnnotationTemplate(
            sqlText = "select c1, c2 from table1 t1 \${ew.customSqlSegment} and type = #{type}",
            variable = "ew",
            statementKind = XmlStatementKind.SELECT,
            methodName = "queryByType",
        )
        val rendered = AnnotationTemplateRenderer.render(
            template = template,
            wrapperSql = "SELECT id FROM t_order WHERE id = 1",
        )

        assertEquals(
            "select c1, c2 from table1 t1 WHERE (id = 1) and type = ?",
            compact(rendered.sql),
        )
        assertEquals(listOf("type"), rendered.unresolvedParams)
        assertTrue(rendered.errors.isEmpty())
    }

    /**
     * 反向兜底（计划 §五 T2-G 的纯渲染侧对应面）：`sqlSet` 用在 SELECT 骨架上是**结构性缺失**，
     * 必须记进 missingFragments（接线层据此不接管、保持现状渲染），不能被当成「取到空串」静默放过。
     *
     * 这条同时钉住 `fragmentOf` 的 null / 空串区分——两者的差别决定接线层是否改写产物。
     */
    @Test
    fun `反向_片段结构性缺失记入missingFragments`() {
        val template = MapperAnnotationTemplate(
            sqlText = "select c1 from table1 t1 \${ew.sqlSet}",
            variable = "ew",
            statementKind = XmlStatementKind.SELECT,
            methodName = "wrong",
        )
        val rendered = AnnotationTemplateRenderer.render(
            template = template,
            wrapperSql = "SELECT id FROM t_order WHERE id = 1",
        )

        assertEquals(1, rendered.missingFragments.size)
        assertTrue(
            rendered.missingFragments.single(),
            rendered.missingFragments.single().contains("sqlSet"),
        )
    }
}
