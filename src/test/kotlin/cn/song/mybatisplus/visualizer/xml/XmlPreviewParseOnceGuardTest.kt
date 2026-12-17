package cn.song.mybatisplus.visualizer.xml

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.psi.XmlCrossNsFragmentResolver
import cn.song.mybatisplus.visualizer.ui.XmlPreviewService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-PreviewParseOnce 守卫（E1/E2/E3）——**纯 JUnit**，不依赖平台桩。
 *
 * 三组断言各自对应计划里的一处落点：
 *  - **E1**（T1）`XmlMapperParser.scanIncludes(fileText)` 的必要条件预筛：零 include 文本 ⇒ 返回 null
 *    且 `SecureXml.parseInvocationCount` 增量 **0**；同一形态带 include 的文本 ⇒ 非 null 且增量 **1**
 *    （证明预筛没有把真 include 一起吃掉）。
 *  - **E2**（T2/T3）四形态夹具（本地 include / 跨命名空间 include / 循环 include / 缺片段）走
 *    「先解析再扫」（旧链）与「共用同一份 DOM 来扫」（新链）两条路径，`CrossNamespaceFragments` 的
 *    `fragments` 与 `failures` **逐字相等**；并把建出的语句清单 / 错误面一并比对。
 *  - **E3**（T4）一次 `preview` 的 `parseDocument` 调用数 = **1**（IDE 路径基线为 2：`resolve` 里
 *    `scanIncludes(fileText)` 一次 + `parse(fileText)` 一次）。
 *
 * 计数缝口径：`SecureXml.parseInvocationCount` 是**全局**计数器（同一 JVM），断言只在「本线程独占
 * 期间取差」处使用；Gradle 的测试类在单 JVM 内串行执行（多 fork 才是多进程、各自独立计数），故差值
 * 精确可比。**夹具刻意只用本地 include**：跨命名空间形态在展开期会对每个片段建一次包装 DOM
 * （`XmlIncludeExpander`），那份额外的解析不属于本单的「整份文件解析」口径，会把 E3 读数搅浑。
 */
class XmlPreviewParseOnceGuardTest {

    // ---------------------------------------------------------------- 夹具

    /**
     * 同形态两份文本，唯一区别是「有没有 `<sql>` + `<include>`」——用来隔离预筛的判据：
     * [withInclude] = false 时全文连字面量 `<include` 都不出现（真实存在的大文件形态）。
     */
    private fun mapper(statementCount: Int, withInclude: Boolean): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine(
            """<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" """ +
                """"http://mybatis.org/dtd/mybatis-3-mapper.dtd">""",
        )
        appendLine("""<mapper namespace="com.example.guard.GuardMapper">""")
        if (withInclude) appendLine("""  <sql id="cols">id, account_no, status</sql>""")
        val columns = if (withInclude) """<include refid="cols"/>""" else "id, account_no, status"
        for (i in 0 until statementCount) {
            appendLine(
                """
                <select id="s$i" parameterType="com.example.guard.GuardQuery">
                    SELECT $columns FROM guard_table
                    <where>
                        <if test="id != null">AND id = #{id}</if>
                        <if test="status != null">AND status = #{status}</if>
                        <if test="ids != null and ids.size() > 0">
                            AND id IN
                            <foreach collection="ids" item="item" open="(" separator="," close=")">#{item}</foreach>
                        </if>
                    </where>
                </select>
                """.trimIndent(),
            )
        }
        appendLine("</mapper>")
    }

    /** 计数缝取差：执行 [block] 并返回其间 `SecureXml.parse` 的真实调用次数。 */
    private fun parseDelta(block: () -> Unit): Long {
        val before = SecureXml.parseInvocationCount.get()
        block()
        return SecureXml.parseInvocationCount.get() - before
    }

    /** 旧链（master）扫描：总是自己整份解析文本（T1 预筛之外的另一条出口，应保持不变）。 */
    private fun scanFromText(text: String): XmlIncludeScan? = XmlMapperParser().scanIncludes(text)

    /** 新链扫描：在调用方已建好的 DOM 上走树，不解析文本。 */
    private fun scanFromDocument(text: String): XmlIncludeScan? {
        val parser = XmlMapperParser()
        return parser.scanIncludes(parser.parseDocument(text))
    }

    private val targetFiles = listOf(
        XmlMapperFragments("com.demo.BaseMapper", mapOf("cols" to "id, name", "loop" to "1 = 1")),
    )

    // ---------------------------------------------------------------- E1：预筛

    @Test
    fun `E1 零include文本_预筛返回null且零次解析`() {
        val text = mapper(200, withInclude = false)
        assertFalse("夹具前提：全文不得出现 <include", text.contains("<include"))

        var scan: XmlIncludeScan? = null
        val delta = parseDelta { scan = scanFromText(text) }

        assertNull("零 include 文本应直接返回 null：$scan", scan)
        assertEquals("零 include 文本不得建整份 DOM", 0L, delta)
    }

    @Test
    fun `E1 同形态带include的文本_预筛不得误杀`() {
        val text = mapper(200, withInclude = true)
        assertTrue("夹具前提：必须含 <include", text.contains("<include"))

        var scan: XmlIncludeScan? = null
        val delta = parseDelta { scan = scanFromText(text) }

        assertNotNull("带 include 的文本必须照旧扫描", scan)
        assertEquals("带 include 的文本恰解析 1 次（预筛只做必要条件）", 1L, delta)
        assertEquals("本文件片段 id", setOf("cols"), scan!!.localFragmentIds)
        assertTrue("裸 refid 不是跨命名空间候选：${scan!!.dottedRefIds}", scan!!.dottedRefIds.isEmpty())
    }

    @Test
    fun `E1 预筛判据本身_必要条件不误杀`() {
        // 真有 include 元素 ⇒ 必含字面量（不允许假阴性）
        assertTrue(XmlMapperParser.containsIncludeTag("""<select id="s">SELECT <include refid="cols"/></select>"""))
        assertTrue(XmlMapperParser.containsIncludeTag("""<include refid="a"/>"""))
        // 零 include ⇒ 判据为假（这才谈得上省掉解析/走树）
        assertFalse(XmlMapperParser.containsIncludeTag("""<select id="s">SELECT id, name</select>"""))
        // 假阳性可以接受：注释/文本里出现 `<include` 时照旧走完整流程（只多付一次本来就要付的代价）
        assertTrue(XmlMapperParser.containsIncludeTag("""<!-- <include refid="cols"/> -->"""))
    }

    @Test
    fun `E1 带全限定refid的文本_预筛仍收集dotted`() {
        val text = crossNamespaceMapper()
        var scan: XmlIncludeScan? = null
        val delta = parseDelta { scan = scanFromText(text) }

        assertNotNull(scan)
        assertEquals(1L, delta)
        assertEquals(setOf("com.demo.BaseMapper.cols"), scan!!.dottedRefIds)
    }

    // ---------------------------------------------------------------- E2：四形态新旧路径逐字相等

    private fun crossNamespaceMapper(): String = """
        |<mapper namespace="com.demo.OrderMapper">
        |  <select id="s1">SELECT <include refid="com.demo.BaseMapper.cols"/> FROM t</select>
        |</mapper>
    """.trimMargin()

    private fun localIncludeMapper(): String = """
        |<mapper namespace="com.demo.OrderMapper">
        |  <sql id="localCols">id, name</sql>
        |  <select id="s1">SELECT <include refid="localCols"/> FROM t</select>
        |</mapper>
    """.trimMargin()

    /**
     * 循环形态：`<sql id="loop">` 内再引用 `com.demo.BaseMapper.loop`（全限定自引用），
     * 由 `<select>` 引 `loop` 触发展开器的成环/深度处理；片段内的全限定 include **不被展开**
     * （`expand` 只作用于语句元素），故本形态的扫描结果与新旧顺序无关。
     */
    private fun cyclicIncludeMapper(): String = """
        |<mapper namespace="com.demo.OrderMapper">
        |  <sql id="loop">1 = 1 AND <include refid="com.demo.BaseMapper.loop"/></sql>
        |  <select id="s1">SELECT * FROM t WHERE <include refid="loop"/></select>
        |</mapper>
    """.trimMargin()

    /**
     * 缺片段形态：`<sql id="orphan">` 内引用一个不存在的跨命名空间片段（片段内的 include 同样不被
     * 展开，故失败表在新旧顺序下都必须一致）。
     */
    private fun missingFragmentMapper(): String = """
        |<mapper namespace="com.demo.OrderMapper">
        |  <sql id="orphan">1 = 1 <include refid="com.demo.Missing.cols"/></sql>
        |  <select id="s1">SELECT * FROM t WHERE <include refid="orphan"/></select>
        |</mapper>
    """.trimMargin()

    /** 一条形态的完整比对：扫描结果 → 片段表 → 建出的模型（语句 id / 错误面）。 */
    private fun assertPathsEquivalent(label: String, text: String) {
        val oldScan = scanFromText(text)
        val newScan = scanFromDocument(text)
        assertEquals("$label：扫描结果（namespace）", oldScan?.namespace, newScan?.namespace)
        assertEquals("$label：扫描结果（localFragmentIds）", oldScan?.localFragmentIds, newScan?.localFragmentIds)
        assertEquals("$label：扫描结果（dottedRefIds）", oldScan?.dottedRefIds, newScan?.dottedRefIds)

        val oldFragments = if (oldScan == null) CrossNamespaceFragments.EMPTY
        else XmlCrossNsFragmentResolver.INSTANCE.collect(oldScan, targetFiles)
        val newFragments = if (newScan == null) CrossNamespaceFragments.EMPTY
        else XmlCrossNsFragmentResolver.INSTANCE.collect(newScan, targetFiles)
        assertEquals("$label：fragments 逐字相等", oldFragments.fragments, newFragments.fragments)
        assertEquals("$label：failures 逐字相等", oldFragments.failures, newFragments.failures)

        // 建模面也一并比对：旧签名（自己解析）与新重载（共用 DOM）必须给出同一份语句/错误
        val oldModel = XmlMapperParser().parse(text, oldFragments)
        val newParser = XmlMapperParser()
        val newModel = newParser.parse(newParser.parseDocument(text), newFragments)
        assertEquals("$label：语句 id 清单", oldModel.statements.map { it.id }, newModel.statements.map { it.id })
        assertEquals("$label：语句原文", oldModel.statements.map { it.rawText }, newModel.statements.map { it.rawText })
        assertEquals("$label：错误面", oldModel.errors, newModel.errors)
        assertEquals("$label：namespace", oldModel.namespace, newModel.namespace)
    }

    @Test
    fun `E2 形态一_本地include`() {
        val text = localIncludeMapper()
        assertPathsEquivalent("本地 include", text)
        val scan = scanFromDocument(text)!!
        assertTrue("本地 include 无跨命名空间候选", scan.dottedRefIds.isEmpty())
    }

    @Test
    fun `E2 形态二_跨命名空间include`() {
        val text = crossNamespaceMapper()
        assertPathsEquivalent("跨命名空间 include", text)
        val fragments = XmlCrossNsFragmentResolver.INSTANCE.collect(scanFromDocument(text)!!, targetFiles)
        assertEquals(
            "跨命名空间片段必须照旧命中",
            mapOf("com.demo.BaseMapper.cols" to "id, name"),
            fragments.fragments,
        )
        assertTrue("命中时不应有失败原因：${fragments.failures}", fragments.failures.isEmpty())
    }

    @Test
    fun `E2 形态三_循环include`() {
        val text = cyclicIncludeMapper()
        assertPathsEquivalent("循环 include", text)
        val fragments = XmlCrossNsFragmentResolver.INSTANCE.collect(scanFromDocument(text)!!, targetFiles)
        assertEquals(
            "全限定自引用的 refid 照旧进片段表（成环由展开器处理，不在扫描期）",
            mapOf("com.demo.BaseMapper.loop" to "1 = 1"),
            fragments.fragments,
        )
    }

    @Test
    fun `E2 形态四_缺片段`() {
        val text = missingFragmentMapper()
        assertPathsEquivalent("缺片段", text)
        val fragments = XmlCrossNsFragmentResolver.INSTANCE.collect(scanFromDocument(text)!!, targetFiles)
        assertTrue("缺片段不得产出片段：${fragments.fragments}", fragments.fragments.isEmpty())
        assertTrue(
            "缺片段必须给出失败原因：${fragments.failures}",
            fragments.failures["com.demo.Missing.cols"]!!.contains("未找到 namespace 为 com.demo.Missing"),
        )
    }

    /**
     * 顺序硬约束的可测形态（反向验证 R3 的 API 侧钉子）：`XmlIncludeExpander.expand` 是**就地**改写，
     * 先建模后扫描必然扫不到任何 include 元素——预览链（`XmlPreviewService.preview`）因此必须先扫后建模。
     *
     * 端到端的顺序守卫在 `psi/XmlCrossNsFragmentResolverTest`（那条链带 Project，跨命名空间片段表
     * 才会真被填充；纯文本链按契约恒为空表，顺序错也看不出来）。
     */
    @Test
    fun `E2 顺序硬约束_建模会就地吃掉include_故扫描必须先做`() {
        val text = crossNamespaceMapper()
        val parser = XmlMapperParser()

        // 正确顺序：先扫后建模 ⇒ 跨命名空间候选还在
        val scanFirst = parser.scanIncludes(parser.parseDocument(text))
        assertEquals(setOf("com.demo.BaseMapper.cols"), scanFirst!!.dottedRefIds)

        // 反序：先建模（expand 就地改写 DOM）再扫 ⇒ include 元素已被片段内容替换，候选必空
        val reused = parser.parseDocument(text)
        parser.parse(reused, CrossNamespaceFragments.EMPTY)
        val scanLast = parser.scanIncludes(reused)
        assertNotNull(scanLast)
        assertTrue(
            "expand 就地改写 DOM：建模后再扫必然扫不到 refid（这正是预览链必须先扫后建模的原因）",
            scanLast!!.dottedRefIds.isEmpty(),
        )
    }

    @Test
    fun `E2 旧签名与扫描结果重载_无project时都返回空表`() {
        val text = crossNamespaceMapper()
        assertEquals(
            "无 project 的纯文本链沿用空表降级",
            CrossNamespaceFragments.EMPTY,
            XmlCrossNsFragmentResolver.INSTANCE.resolve(text, null),
        )
        assertEquals(
            "扫描结果重载同样空表",
            CrossNamespaceFragments.EMPTY,
            XmlCrossNsFragmentResolver.INSTANCE.resolve(scanFromDocument(text), null),
        )
        assertEquals(
            "null 扫描结果（非良构 / 预筛判零 include）同样空表",
            CrossNamespaceFragments.EMPTY,
            XmlCrossNsFragmentResolver.INSTANCE.resolve(null as XmlIncludeScan?, null),
        )
    }

    // ---------------------------------------------------------------- E3：一次 preview 只解析一次

    @Test
    fun `E3 一次preview恰解析一次_带include`() {
        val text = mapper(200, withInclude = true)
        var result: PreviewResult? = null
        val delta = parseDelta { result = XmlPreviewService.INSTANCE.preview(text, "s0", null) }
        // 口径：纯文本链（project == null）一次预览恰解析 1 次。**IDE 路径（project 非空）**的同一条
        // 断言在 `psi/XmlCrossNsFragmentResolverTest.testT_PreviewParseOnce_IDE路径每次预览恰一次整份解析`
        // ——那边改动前是 2 次（`resolve` 内扫描 + `parse`），纯文本链因 `resolve` 见 null 直接早退
        // 本来就只 1 次，所以本条只能挡住「preview 内部又加了一次解析」，挡不住 resolve 那一遍。
        assertEquals("一次预览只应整份解析 1 次", 1L, delta)
        assertTrue("预览必须照旧产出 SQL：${result!!.sql}", result!!.sql.contains("SELECT"))
        assertNull("正常 mapper 不应有基线警示：${result!!.warning}", result!!.warning)
    }

    @Test
    fun `E3 一次preview恰解析一次_零include`() {
        val text = mapper(200, withInclude = false)
        var result: PreviewResult? = null
        val delta = parseDelta { result = XmlPreviewService.INSTANCE.preview(text, "s0", null) }
        assertEquals("零 include 时那一次扫描也不该发生（预筛 + DOM 复用）", 1L, delta)
        assertTrue("预览必须照旧产出 SQL：${result!!.sql}", result!!.sql.contains("SELECT"))
    }

    @Test
    fun `E3 语句选择与渲染面不变_新旧链同结果`() {
        val text = mapper(20, withInclude = true)
        // 纯文本链端到端结果（与 T-PreviewParseOnce 前逐字一致）：这条兼作「DOM 复用没改语义」的守卫
        val result = XmlPreviewService.INSTANCE.preview(text, "s7", null)
        assertNull("无 project 的普通 mapper 不应有警示：${result.warning}", result.warning)
        assertTrue("渲染出的是被选中语句：${result.sql}", result.sql.contains("guard_table"))
        assertEquals("参数清单（#{} 顺序）", listOf("id", "status"), result.unresolvedParams.take(2))
    }
}