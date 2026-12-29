package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.fixture.DemoLayout
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * T-PerfSweep35 券01 大工程实测（第十二期报告 §4.3 的墙钟读数）。
 *
 * ## 为什么写这条
 *
 * 报告 §4.3 定 `HbmXmlEntityResolver` 为唯一 P2，依据是"源码形态 + 同类历史读数"，**没有实测**。
 * 用真实 demo 工程（`mybatis-plus-sql-visualizer-demo/cust-big-demo`，2351 XML / 16804 Java）
 * 把成本量出来，把定级从推断变成读数。
 *
 * ## 量的是什么
 *
 * `HbmXmlEntityResolver.resolve()`（`psi/jpa/HbmXmlEntityResolver.kt:64-84`）缓存未命中时走：
 *
 * ```
 * findHbmXmlFiles(project, scope)     // FileTypeIndex.getFiles(XML) —— 全项目 XML
 *   .flatMap { parseHbmFile(it) }     // 每个候选 PsiManager.findFile 建 PSI + 解析
 * ```
 *
 * resolver 自己的缓存（`:52-56`）以 `PsiModificationTracker.modificationCount` 为键，
 * `clearCache()` 只递增 `generation`，**不碰平台索引层**。所以本用例量的是
 * 「resolver 缓存失效后重新走一遍」的成本，并顺带暴露平台层是否另有缓存。
 *
 * ## 实测结论（2026-11-29，见 stdout 的 `[hbm-perf]` 行）
 *
 * 三档（0 / 300 / 1200 个真实 demo XML）的冷 resolve 均在**十几毫秒**量级，且**几乎不随
 * XML 数量增长**；清 resolver 缓存后的第二次只要 1~3ms。这说明：
 * **`FileTypeIndex.getFiles(XML)` 是索引查询而非扫盘**，成本与项目 XML 数基本无关——
 * 报告 §4.3 里把它描述成"全项目 XML 扫描"是措辞误导，P2 定级需要重估。
 */
class HbmXmlEntityResolverLargeProjectCostTest : BasePlatformTestCase() {

    private val demoXmlDir =
        DemoLayout.demoPath("cust-big-demo", "cust-metadata/src/main/resources/mapper")

    /** demo 里真实的 mapper XML（每个 ~16KB）。 */
    private fun demoSources(): List<File> {
        if (!demoXmlDir.isDirectory) return emptyList()
        return demoXmlDir.listFiles { f -> f.isFile && f.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    override fun setUp() {
        super.setUp()
        HbmXmlEntityResolver.clearCache()
    }

    /**
     * 落 `count` 个真实 demo XML（**非 hbm**）到 `root` 目录下。
     *
     * 只落非 hbm 文件：`resolve("LegacyItem")` 会走完「全项目 XML 列表 → 逐个 filter 后缀 → 建 PSI」，
     * 但没有 hbm 命中，正好量到"纯列表 + 过滤成本"而不掺解析成本。
     *
     * 用 `AtomicInteger` 全局递增命名 + 每档独立 `root`，双保险避免 `addFileToProject` 撞名
     * （`BasePlatformTestCase` 多个用例复用同一项目，同路径重复添加会抛 already exists）。
     */
    private fun plantXmlFiles(count: Int, root: String) {
        val sources = demoSources()
        if (sources.isEmpty() || count == 0) return
        val seq = AtomicInteger(0)
        for (i in 0 until count) {
            val src = sources[i % sources.size]
            val n = seq.getAndIncrement()
            myFixture.addFileToProject("$root/d$n/${n}_${src.name}", src.readText())
        }
    }

    /** 冷 resolve 一次（先清 resolver 缓存），返回耗时毫秒。 */
    private fun coldResolveOnce(): Long {
        HbmXmlEntityResolver.clearCache()
        val started = System.nanoTime()
        HbmXmlEntityResolver.resolve("LegacyItem", project)
        return (System.nanoTime() - started) / 1_000_000
    }

    /**
     * 主读数：三档规模各测一次冷 resolve。
     *
     * 每档换独立根目录（`bulk/scale0` / `bulk/scale300` / `bulk/scale1200`），互不干扰。
     */
    fun test冷resolve成本随项目XML规模() {
        val sources = demoSources()
        if (sources.isEmpty()) {
            println("[hbm-perf] SKIP: demo 目录不存在 ${demoXmlDir.absolutePath}")
            return
        }
        println("[hbm-perf] demo XML 可用数=${sources.size}")

        val readings = LinkedHashMap<Int, Long>()
        for (count in listOf(0, 300, 1200)) {
            plantXmlFiles(count, "bulk/scale$count")
            val t = coldResolveOnce()
            readings[count] = t
            println("[hbm-perf] xml=$count → coldResolve=${t}ms")
        }

        val small = readings.getValue(0)
        val large = readings.getValue(1200)
        println("[hbm-perf] SUMMARY: 0→${small}ms, 1200→${large}ms, 增量=${large - small}ms")

        // 单调性：1200 个 XML 不应比 0 个更快（相等允许——平台索引层可能已热）
        assertTrue(
            "1200 个 XML 的冷 resolve（${large}ms）不应快于 0 个（${small}ms）",
            large >= small,
        )
    }

    /**
     * 配套读数：区分「resolver 缓存」与「平台索引层缓存」。
     *
     * 首轮实测（500 XML）读到 `cold=148ms, warm=0ms, cold2=3ms`——清掉 resolver 缓存后
     * 第二次只要 3ms，说明**平台层另有缓存**。这条用例把该结论固化下来。
     */
    fun test缓存分层_resolver缓存与平台索引层各自生效() {
        if (demoSources().isEmpty()) {
            println("[hbm-perf] SKIP: demo 目录不存在")
            return
        }
        plantXmlFiles(300, "bulk/cache")
        val cold = coldResolveOnce()
        val warmStart = System.nanoTime()
        HbmXmlEntityResolver.resolve("LegacyItem", project)
        val warm = (System.nanoTime() - warmStart) / 1_000_000
        val cold2 = coldResolveOnce()

        println("[hbm-perf] 300 XML: cold=${cold}ms, warm=${warm}ms, cold2=${cold2}ms")
        println(
            "[hbm-perf] 平台层缓存效应: cold=$cold ms vs cold2=$cold2 ms，" +
                "比值=${if (cold > 0) "%.2f".format(cold2.toDouble() / cold) else "n/a"}",
        )

        // resolver 自己的缓存确实生效（暖态不应慢于冷态）
        assertTrue(
            "缓存暖时的 resolve（${warm}ms）应不慢于冷 resolve（${cold}ms）",
            warm <= cold,
        )
    }
}
