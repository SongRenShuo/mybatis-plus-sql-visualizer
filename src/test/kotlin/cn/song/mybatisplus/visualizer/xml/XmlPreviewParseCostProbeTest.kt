package cn.song.mybatisplus.visualizer.xml

import cn.song.mybatisplus.visualizer.ui.XmlPreviewService
import org.junit.Test
import java.io.File

/**
 * 读数探针（临时）：预览链「整份 XML 全量解析」的成本分解 + 优化空间上界。
 *
 * 背景：`XmlPreviewService.preview` 每次调用都 `XmlMapperParser().parse(fileText)`（整份 DOM +
 * 所有 select/insert/update/delete 建脚本树），另有 `XmlCrossNsFragmentResolver.resolve` 里的
 * `scanIncludes(fileText)` 再整份 parse 一遍。本探针只回答三件事：
 *
 *  1. 全文件 DOM 解析占多少、全语句建树占多少（拆开才知道优化该砍哪一段）；
 *  2. `scanIncludes` 在**文件里一条 include 都没有**时是否照样付一次全文件 DOM（若成立=纯浪费）；
 *  3. 文本级预筛（`indexOf("<include")`）有多便宜——它是「跳过无用 parse」的可行性前提。
 *
 * T-PreviewParseOnce（T6）追加第 4 问：**IDE 路径**（`resolve` 的扫描 + `preview` 的建模）在
 * 「两次整份 DOM」与「一次 DOM + walk + 建模」两种落点下各是多少——这是 E4 的验收读数，两段在同一
 * 轮里背靠背测，除了解析次数没有其它变量。零 include 样本的基线按**组合等价重建**
 * （预筛已把旧出口短路，见 [measureIdePath]）。
 *
 * 只打读数，除冒烟断言外不做性能断言（墙钟不进 CI 判据）。
 */
class XmlPreviewParseCostProbeTest {

    // ---------------------------------------------------------------- 样本构造

    private fun selectSql(i: Int, fragmentCount: Int): String = """
        <select id="selectByCondition$i" parameterType="com.example.probe.MemAccountQuery" resultMap="BaseResultMap">
            SELECT
            <include refid="Base_Column_List_${i % fragmentCount}"/>
            FROM mem_account
            <where>
                <if test="memberId != null">AND member_id = #{memberId}</if>
                <if test="accountNo != null and accountNo != ''">AND account_no = #{accountNo}</if>
                <if test="status != null">AND status = #{status}</if>
                <if test="minBalance != null">AND balance &gt;= #{minBalance}</if>
                <if test="maxBalance != null">AND balance &lt;= #{maxBalance}</if>
                <if test="createTimeBegin != null">AND create_time &gt;= #{createTimeBegin}</if>
                <if test="createTimeEnd != null">AND create_time &lt;= #{createTimeEnd}</if>
                <if test="ids != null and ids.size() > 0">
                    AND id IN
                    <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                </if>
            </where>
            ORDER BY create_time DESC, id DESC
            <if test="offset != null and limit != null">LIMIT #{offset}, #{limit}</if>
        </select>
    """.trimIndent()

    private fun insertSql(i: Int): String = """
        <insert id="insertSelective$i" parameterType="com.example.probe.MemAccount">
            INSERT INTO mem_account
            <trim prefix="(" suffix=")" suffixOverrides=",">
                <if test="accountNo != null">account_no,</if>
                <if test="memberId != null">member_id,</if>
                <if test="balance != null">balance,</if>
                <if test="frozenAmount != null">frozen_amount,</if>
                <if test="status != null">status,</if>
                <if test="version != null">version,</if>
                <if test="createTime != null">create_time,</if>
                <if test="updateTime != null">update_time,</if>
                <if test="remark != null">remark,</if>
            </trim>
            <trim prefix="VALUES (" suffix=")" suffixOverrides=",">
                <if test="accountNo != null">#{accountNo},</if>
                <if test="memberId != null">#{memberId},</if>
                <if test="balance != null">#{balance},</if>
                <if test="frozenAmount != null">#{frozenAmount},</if>
                <if test="status != null">#{status},</if>
                <if test="version != null">#{version},</if>
                <if test="createTime != null">#{createTime},</if>
                <if test="updateTime != null">#{updateTime},</if>
                <if test="remark != null">#{remark},</if>
            </trim>
        </insert>
    """.trimIndent()

    private fun updateSql(i: Int): String = """
        <update id="updateByPrimaryKeySelective$i" parameterType="com.example.probe.MemAccount">
            UPDATE mem_account
            <set>
                <if test="accountNo != null">account_no = #{accountNo},</if>
                <if test="balance != null">balance = #{balance},</if>
                <if test="frozenAmount != null">frozen_amount = #{frozenAmount},</if>
                <if test="status != null">status = #{status},</if>
                <if test="version != null">version = version + 1,</if>
                <if test="updateTime != null">update_time = #{updateTime},</if>
                <if test="remark != null">remark = #{remark},</if>
            </set>
            WHERE id = #{id}
            <if test="version != null">AND version = #{version}</if>
        </update>
    """.trimIndent()

    private fun deleteSql(i: Int): String = """
        <delete id="deleteByCondition$i" parameterType="com.example.probe.MemAccountQuery">
            DELETE FROM mem_account
            <where>
                <if test="memberId != null">AND member_id = #{memberId}</if>
                <if test="accountNo != null">AND account_no = #{accountNo}</if>
                <if test="ids != null and ids.size() > 0">
                    AND id IN
                    <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                </if>
            </where>
        </delete>
    """.trimIndent()

    /**
     * @param statementCount 语句条数
     * @param withIncludes   是否带 `<sql>` 片段与 `<include refid>`（false = 真实存在的大文件形态：
     *                       一堆语句但一条 include 都没有——用来验证 `scanIncludes` 是否白跑）
     */
    private fun mapper(statementCount: Int, withIncludes: Boolean = true): String {
        val fragmentCount = 6
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine(
                """<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" """ +
                    """"http://mybatis.org/dtd/mybatis-3-mapper.dtd">""",
            )
            appendLine("""<mapper namespace="com.example.probe.MemAccountMapper">""")
            if (withIncludes) {
                for (f in 0 until fragmentCount) {
                    appendLine("""  <sql id="Base_Column_List_$f">""")
                    appendLine(
                        "    id, account_no, member_id, balance, frozen_amount, status, version, " +
                            "create_time, update_time, remark",
                    )
                    appendLine("""  </sql>""")
                }
            }
            for (i in 0 until statementCount) {
                val body = when (i % 4) {
                    0 -> selectSql(i, fragmentCount)
                    1 -> insertSql(i)
                    2 -> updateSql(i)
                    else -> deleteSql(i)
                }
                // 无 include 形态：把 include 行换成显式列清单（保持体积同量级）
                appendLine(
                    if (withIncludes) body
                    else body.replace(
                        """<include refid="Base_Column_List_${i % fragmentCount}"/>""",
                        "id, account_no, member_id, balance, frozen_amount, status, version, " +
                            "create_time, update_time, remark",
                    ),
                )
            }
            appendLine("</mapper>")
        }
    }

    // ---------------------------------------------------------------- 计时工具

    private class Reading(val label: String, val minMs: Double, val p50Ms: Double)

    private fun measure(label: String, reps: Int, warmup: Int, block: () -> Unit): Reading {
        repeat(warmup) { block() }
        val samples = LongArray(reps)
        for (i in 0 until reps) {
            val t0 = System.nanoTime()
            block()
            samples[i] = System.nanoTime() - t0
        }
        val sorted = samples.sorted()
        return Reading(label, sorted.first() / 1_000_000.0, sorted[sorted.size / 2] / 1_000_000.0)
    }

    private fun fmt(v: Double): String = String.format(java.util.Locale.ROOT, "%8.2f", v)

    /**
     * T-PreviewParseOnce（T6 / E4）：**IDE 路径**两段对照，与 `XmlPreviewService.preview` 的落点同构。
     *
     * - 基线（master）：`resolve(fileText)` 内的 `scanIncludes(fileText)` 建一次整份 DOM，
     *   `parse(fileText)` 再建一次 ⇒ 两次整份解析；
     * - 本单：一次 `parseDocument` + 一次 DOM 走树（`scanIncludes(document)`）+ 一次建模
     *   `parse(document, …)` ⇒ 一次整份解析。
     *
     * 分母都是「同 JVM 内的纳秒计时」。**配对**测法：每一轮内基线与本单**背靠背**跑、且逐轮交换先后
     * 顺序（先跑的一侧独吃 JIT/GC 的便宜），降幅按**逐对**计算后取中位与最差值——机器抖动对两侧同向
     * 施加，逐对比逐段比稳得多，也避免「拿两次独立采样相减」把噪声算成收益。
     */
    private class IdePathReading(
        val baselineP50Ms: Double,
        val nowP50Ms: Double,
        val dropP50Percent: Double,
        val dropp25Percent: Double,
    )

    private fun measureIdePath(
        text: String,
        requestedReps: Int,
        warmup: Int,
        includeBearing: Boolean,
    ): IdePathReading {
        // 配对样本数下限 12：逐对降幅要取中位，样本太少时中位本身就在抖（实测 6 对时 p50 降幅在
        // 20%~38% 之间跳）；12 对（偶数，前后顺序各占一半）在同样的墙钟预算下稳得多。
        val reps = maxOf(requestedReps, 12)
        // 带 include 的文本：预筛放行 ⇒ 旧 `scanIncludes(fileText)` 与 master 逐字同工，直接组合即可。
        // 零 include 的文本：预筛已把旧出口短路，故按**组合等价**重建基线（旧 scanIncludes 的实际工作
        // = 解析 + 走树 = parseDocument + scanIncludes(document)），否则会拿本单的优化去当自己的基线。
        val baseline: () -> Unit = {
            if (includeBearing) {
                XmlMapperParser().scanIncludes(text)
            } else {
                val parser = XmlMapperParser()
                parser.scanIncludes(parser.parseDocument(text))
            }
            XmlMapperParser().parse(text)
        }
        // 与 `XmlPreviewService.preview` 的 T4 落点逐字同构（含「零 include 连走树也省」那道预筛）
        val now: () -> Unit = {
            val parser = XmlMapperParser()
            val document = parser.parseDocument(text)
            if (XmlMapperParser.containsIncludeTag(text)) parser.scanIncludes(document)
            parser.parse(document, CrossNamespaceFragments.EMPTY)
        }
        repeat(warmup) { baseline(); now() }

        val baselineSamples = LongArray(reps)
        val nowSamples = LongArray(reps)
        val drops = DoubleArray(reps)
        for (i in 0 until reps) {
            val start = System.nanoTime()
            val split: Long
            if (i % 2 == 0) {
                baseline()
                split = System.nanoTime()
                now()
            } else {
                now()
                split = System.nanoTime()
                baseline()
            }
            val end = System.nanoTime()
            val first = split - start
            val second = end - split
            baselineSamples[i] = if (i % 2 == 0) first else second
            nowSamples[i] = if (i % 2 == 0) second else first
            drops[i] = (baselineSamples[i] - nowSamples[i]) * 100.0 / baselineSamples[i]
        }
        val sortedDrops = drops.sorted()
        fun p50Ms(samples: LongArray) = samples.sorted()[reps / 2] / 1_000_000.0
        return IdePathReading(
            baselineP50Ms = p50Ms(baselineSamples),
            nowP50Ms = p50Ms(nowSamples),
            dropP50Percent = sortedDrops[reps / 2],
            dropp25Percent = sortedDrops[reps / 4],
        )
    }

    private fun idePathLines(ide: IdePathReading, label: String): List<String> = listOf(
        "  IDE 路径基线（两次整份 DOM，$label）  p50=${fmt(ide.baselineP50Ms)} ms",
        "  IDE 路径本单（一次 DOM+walk+建模）    p50=${fmt(ide.nowP50Ms)} ms",
        "  IDE 路径降幅（逐对配对）：p50 " +
            String.format(java.util.Locale.ROOT, "%.1f%%", ide.dropP50Percent) +
            " / 较差侧（p25） " +
            String.format(java.util.Locale.ROOT, "%.1f%%", ide.dropp25Percent),
    )

    // ---------------------------------------------------------------- 探针

    @Test
    fun `读数_整份解析成本分解与优化上界`() {
        val out = StringBuilder()
        fun line(s: String) {
            out.appendLine(s)
            println(s)
        }

        line("== 预览链解析成本读数（JDK=${System.getProperty("java.version")}）==")
        line(
            "口径：min/p50 均为同 JVM 内纳秒计时；样本含 DOCTYPE 声明（走 EntityResolver 拦截）；" +
                "preview 走纯文本链（project=null，与 MCP/standalone 同路径）",
        )

        for (statementCount in listOf(50, 200, 600)) {
            val text = mapper(statementCount)
            val bytes = text.toByteArray(Charsets.UTF_8).size
            val reps = when {
                statementCount <= 50 -> 30
                statementCount <= 200 -> 12
                else -> 6
            }
            val warmup = maxOf(2, reps / 4)
            line("")
            line(
                "-- 样本 A：$statementCount 条语句 / 带 6 个 <sql> 片段与 <include> / " +
                    "$bytes 字节 / ${text.count { it == '\n' }} 行",
            )

            val dom = measure("dom", reps, warmup) { SecureXml.parse(text) }
            val full = measure("parse", reps, warmup) { XmlMapperParser().parse(text) }
            val scan = measure("scan", reps, warmup) { XmlMapperParser().scanIncludes(text) }
            // DOM 已有时的走树成本（T-PreviewParseOnce 之后唯一剩下的扫描开销）：scanIncludes 只读不写，
            // 同一份 DOM 可反复走，不会像 parse(document) 那样被就地改写。
            val prebuilt = XmlMapperParser().parseDocument(text)
            val walk = measure("walk", reps, warmup) { XmlMapperParser().scanIncludes(prebuilt) }
            val preview = measure("preview", reps, warmup) {
                XmlPreviewService.INSTANCE.preview(text, "selectByCondition0", null)
            }
            line("  SecureXml.parse（整份 DOM）        min=${fmt(dom.minMs)} p50=${fmt(dom.p50Ms)} ms")
            line("  XmlMapperParser.parse（DOM+全语句） min=${fmt(full.minMs)} p50=${fmt(full.p50Ms)} ms")
            line("  scanIncludes（第二次整份 DOM）      min=${fmt(scan.minMs)} p50=${fmt(scan.p50Ms)} ms")
            line("  scanIncludes（DOM 已有，仅走树）    min=${fmt(walk.minMs)} p50=${fmt(walk.p50Ms)} ms")
            line("  XmlPreviewService.preview 端到端    min=${fmt(preview.minMs)} p50=${fmt(preview.p50Ms)} ms")

            // T-PreviewParseOnce（T6 / E4）：IDE 路径（= resolve 的扫描 + preview 的建模）前后对照
            idePathLines(measureIdePath(text, reps, warmup, includeBearing = true), "两次完整解析").forEach { line(it) }

            val perStatement = (full.p50Ms - dom.p50Ms)
            val lazyFloor = dom.p50Ms + perStatement / statementCount
            line(
                "  拆解：全语句建树=${fmt(perStatement)} ms（${fmt(perStatement * 1000 / statementCount)} µs/条）" +
                    " | 懒建树下限≈${fmt(lazyFloor)} ms" +
                    " | 省掉无用 scanIncludes 省≈${fmt(scan.p50Ms)} ms",
            )

            // 文本级预筛成本（跳过一次 parse 的可行性前提）
            val guard = measure("guard", reps, warmup) {
                var hit = text.indexOf("<include")
                while (hit >= 0) hit = text.indexOf("<include", hit + 1)
            }
            line("  文本级预筛 indexOf(\"<include\") 全扫 min=${fmt(guard.minMs)} p50=${fmt(guard.p50Ms)} ms")
        }

        // 样本 B：一条 include 都没有的大文件——scanIncludes 是否白跑
        line("")
        val noIncText = mapper(200, withIncludes = false)
        line(
            "-- 样本 B：200 条语句 / **零 <sql> 零 <include>** / ${noIncText.toByteArray().size} 字节",
        )
        val domB = measure("dom", 12, 3) { SecureXml.parse(noIncText) }
        val scanB = measure("scan", 12, 3) { XmlMapperParser().scanIncludes(noIncText) }
        val guardB = measure("guard", 12, 3) {
            var hit = noIncText.indexOf("<include")
            while (hit >= 0) hit = noIncText.indexOf("<include", hit + 1)
        }
        line("  SecureXml.parse（整份 DOM）        min=${fmt(domB.minMs)} p50=${fmt(domB.p50Ms)} ms")
        line("  scanIncludes（结果必为 EMPTY）      min=${fmt(scanB.minMs)} p50=${fmt(scanB.p50Ms)} ms")
        line("  文本级预筛 indexOf(\"<include\") 全扫 min=${fmt(guardB.minMs)} p50=${fmt(guardB.p50Ms)} ms")
        line(
            "  结论读数：零 include 时基线 scanIncludes 付 ${fmt(scanB.p50Ms)} ms（≈ 整份 DOM 的 " +
                "${String.format(java.util.Locale.ROOT, "%.0f%%", scanB.p50Ms * 100 / domB.p50Ms)}），" +
                "而预筛只需 ${fmt(guardB.p50Ms)} ms" +
                if (scanB.p50Ms < domB.p50Ms / 2) "（T1 预筛已生效：本构建的 scanIncludes 已短路）" else "（预筛未生效）",
        )
        // T-PreviewParseOnce（T6 / E4）：零 include 文件的 IDE 路径前后对照（基线按组合等价重建）
        idePathLines(measureIdePath(noIncText, 12, 3, includeBearing = false), "零 include：基线按组合等价重建")
            .forEach { line(it) }

        // 样本 C：真实工程里的大 mapper（可选，经环境变量 PROBE_REAL_MAPPER 传入，缺省跳过）
        System.getenv("PROBE_REAL_MAPPER")?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (!f.isFile) {
                line("")
                line("-- 样本 C：跳过（PROBE_REAL_MAPPER 指向的文件不存在：$path）")
            } else {
                val real = f.readText()
                val stmts = Regex("""<(select|insert|update|delete)\b""").findAll(real).count()
                val incs = Regex("""<include\b""").findAll(real).count()
                line("")
                line(
                    "-- 样本 C（真实文件）：${f.name} / ${real.toByteArray().size} 字节 / " +
                        "${real.count { it == '\n' }} 行 / 语句 $stmts 条 / include $incs 处",
                )
                val domC = measure("dom", 20, 5) { SecureXml.parse(real) }
                val fullC = measure("parse", 20, 5) { XmlMapperParser().parse(real) }
                val scanC = measure("scan", 20, 5) { XmlMapperParser().scanIncludes(real) }
                val previewC = measure("preview", 20, 5) {
                    XmlPreviewService.INSTANCE.preview(real, null, null)
                }
                line("  SecureXml.parse（整份 DOM）        min=${fmt(domC.minMs)} p50=${fmt(domC.p50Ms)} ms")
                line("  XmlMapperParser.parse（DOM+全语句） min=${fmt(fullC.minMs)} p50=${fmt(fullC.p50Ms)} ms")
                line("  scanIncludes（第二次整份 DOM）      min=${fmt(scanC.minMs)} p50=${fmt(scanC.p50Ms)} ms")
                line("  XmlPreviewService.preview 端到端    min=${fmt(previewC.minMs)} p50=${fmt(previewC.p50Ms)} ms")
                line(
                    "  IDE 路径估算（scanIncludes + parse）= " +
                        "${fmt(scanC.p50Ms + fullC.p50Ms)} ms（p50 相加，仅作量级参考）",
                )
                // T-PreviewParseOnce（T6 / E4）：真实文件上的 IDE 路径前后对照（实测，非相加估算）
                idePathLines(
                    measureIdePath(real, 20, 5, includeBearing = incs > 0),
                    if (incs > 0) "两次完整解析" else "零 include：基线按组合等价重建",
                ).forEach { line(it) }
            }
        }

        // 冒烟：样本本身是合法 mapper，读数才有意义
        val model = XmlMapperParser().parse(mapper(50))
        check(model.statements.size == 50) { "样本语句数不符：${model.statements.size}" }

        val report = File("build/probe-xml-parse-cost.txt")
        report.parentFile?.mkdirs()
        report.writeText(out.toString(), Charsets.UTF_8)
        println("[probe] 读数已落盘：${report.absolutePath}")
    }
}
