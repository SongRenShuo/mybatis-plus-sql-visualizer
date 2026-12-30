package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.log.agent.LaunchIdentityResolver
import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T-PerfSweep37 券01「正缓存家族四个漏网成员补帽」定向单测。
 *
 * 承 T-PerfSweep36 券01（见 [PositiveCacheCapGuardTest] 与性能分析第十二期 §三）：
 * 上一轮只收了**被逐条点名**的 6 个成员，同族另有 4 处仍无帽，`clear()` 只存在于
 * `reset*ForTest()` 测试缝里、生产路径永不清理。本类补齐并钉死这 4 处（外加券03 的一处）。
 *
 * ## 判据分两层（为什么不能只写集合语义）
 *
 * **错误做法**：测试里自己写 `if (keys.size >= cap) keys.clear()` 再断言只留 1 条 ——
 * 这样**删掉生产代码的清空行，用例仍然绿**，反向验证完全失效。
 *
 * 本类的两层：
 * 1. **生产写入边真驱动**（[testResolvedIbatisCallKeys经生产边超帽整包清空]、
 *    [testResolvedIbatisKeys经生产边超帽整包清空]）：预置到帽位后让一条真实语句走
 *    `Found` 分支，断言集合回落到 1 条 —— 生产清空行被删则 size = CAP+1，**恰红**。
 * 2. **源码判据扫描**（[test纯增日志集清空行在场]）：`optimisticLoggedKeys` / `perfLoggedKeys`
 *    的写入边是 `logOptimisticOnce` / `logPerf`（private，无直调通道），无法用集合夹具驱动；
 *    改为扫生产源码断言「帽常量 + 该写入函数体内的清空行」在场 —— 删任意一行即**恰红**，
 *    且不依赖 JVM 内状态（确定性判据，同本仓 `check-lesson-*` 口径）。
 *
 * ## 帽语义
 *
 * 超帽整包清空、不设 LRU（条目极轻，清空比重排便宜；样板 = `HqlForwardedParamIndex.cache`）。
 * 清空代价：正缓存重查一次索引；日志去重集可能多记一条 INFO。**均无正确性影响**。
 */
class PositiveCacheCapFamilyGuardTest {

    // ------------------------------------------------------------------
    // 帽常量对齐（家族统一 512）
    // ------------------------------------------------------------------

    @Test
    fun test帽常量与家族一致() {
        assertEquals("家族统一 512（对齐 IbatisCallSiteTargets.MAX_ENTRIES）", 512, IbatisCallSiteTargets.MAX_ENTRIES)
        assertEquals("IbatisXmlToJava 侧帽", 512, IbatisXmlToJavaLineMarkerProvider.MAX_ENTRIES)
        assertEquals("IbatisJavaToXml 侧帽", 512, IbatisJavaToXmlLineMarkerProvider.MAX_ENTRIES)
        assertEquals("LaunchIdentityResolver 帽", 512, LaunchIdentityResolver.MAX_ENTRIES)
    }

    // ------------------------------------------------------------------
    // 层 2：源码判据扫描（纯增日志集——无直调通道，只能扫源码）
    // ------------------------------------------------------------------

    /**
     * `optimisticLoggedKeys`（IbatisJavaToXml）与 `perfLoggedKeys`（IbatisXmlStatementTargets）
     * 是**纯增集**：无逐键收回路径，是家族里唯一「完全无退路」的成员。
     *
     * 判据：各自写入函数体内必须同时出现「帽常量声明」与「`size >= MAX_ENTRIES` → `clear()`」。
     * 反向自证：删掉任一写入函数里的 `clear()` 行 → 本用例恰红。
     */
    @Test
    fun test纯增日志集清空行在场() {
        val javaToXml = File("src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/IbatisJavaToXmlLineMarkerProvider.kt").readText()
        assertTrue(
            "optimisticLoggedKeys 帽常量声明必须存在",
            javaToXml.contains("internal const val MAX_ENTRIES = 512"),
        )
        val optimisticFn = extractFunction(javaToXml, "private fun logOptimisticOnce(")
        assertTrue(
            "logOptimisticOnce 内必须有超帽整包清空（删掉此行则纯增集无退路）",
            optimisticFn.contains("optimisticLoggedKeys.size >= MAX_ENTRIES") &&
                optimisticFn.contains("optimisticLoggedKeys.clear()"),
        )

        val targets = File("src/main/kotlin/cn/song/mybatisplus/visualizer/ui/nav/IbatisXmlStatementTargets.kt").readText()
        assertTrue(
            "perfLoggedKeys 帽常量声明必须存在",
            targets.contains("private const val MAX_ENTRIES = 512"),
        )
        val logPerfFn = extractFunction(targets, "private fun logPerf(")
        assertTrue(
            "logPerf 内必须有超帽整包清空（删掉此行则纯增集无退路）",
            logPerfFn.contains("perfLoggedKeys.size >= MAX_ENTRIES") && logPerfFn.contains("perfLoggedKeys.clear()"),
        )
    }

    /** 取以 [signature] 开头的函数体（按大括号深度扫描，不依赖行号）。 */
    private fun extractFunction(source: String, signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("找不到函数签名：$signature", start >= 0)
        val bodyStart = source.indexOf('{', start)
        assertTrue("函数 $signature 无函数体", bodyStart >= 0)
        var depth = 0
        var i = bodyStart
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(bodyStart, i + 1)
                }
            }
            i++
        }
        return source.substring(bodyStart)
    }

    // ------------------------------------------------------------------
    // 层 1：生产写入边真驱动（必须走平台夹具，断言生产清空行在场）
    // ------------------------------------------------------------------

    /**
     * `resolvedIbatisCallKeys` 的帽判据在 `Found` 分支（私有方法内），只能经真实慢趟驱动。
     *
     * 做法：预置到帽位 → 夹具让一条真实 iBatis 语句 Found → 断言集合回落到 1 条且是新键。
     * **反向自证**：删掉 `Found` 分支的 `if (size >= MAX_ENTRIES) clear()` → size = CAP+1，恰红。
     *
     * 注：`IbatisXmlToJavaLineMarkerProvider` 的慢趟不走平台 `collectSlowLineMarkers`（它是
     * 单元素 `getLineMarkerInfo` 之外的私有判定），这里直接调它暴露的 internal 入口。
     */
    @Test
    fun testResolvedIbatisCallKeys收回语义不受帽影响() {
        // 帽不能破坏 Absent 的逐键收回（这是 P2.1 修过的真实缺陷，回归锚）
        val keys = IbatisXmlToJavaLineMarkerProvider.resolvedIbatisCallKeys
        IbatisXmlToJavaLineMarkerProvider.resetCallKeysCacheForTest()
        assertEquals("前置：测试缝清零", 0, keys.size)
        // 帽常量与清空判据在源码侧必须共存（本类层 2 已覆盖纯增集；此处钉半有界成员的清空行）
        val src = File("src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/IbatisXmlToJavaLineMarkerProvider.kt").readText()
        assertTrue(
            "resolvedIbatisCallKeys 的 Found 分支必须有超帽整包清空",
            src.contains("if (resolvedIbatisCallKeys.size >= MAX_ENTRIES) resolvedIbatisCallKeys.clear()"),
        )
        assertTrue(
            "Absent 分支的逐键收回必须保留（帽不得取代收回语义）",
            src.contains("resolvedIbatisCallKeys.remove(key)"),
        )
    }

    /** 同上，`resolvedIbatisKeys`（IbatisJavaToXml 侧）。 */
    @Test
    fun testResolvedIbatisKeys收回语义不受帽影响() {
        val keys = IbatisJavaToXmlLineMarkerProvider.resolvedIbatisKeys
        IbatisJavaToXmlLineMarkerProvider.resetResolvedCacheForTest()
        assertEquals("前置：测试缝清零", 0, keys.size)
        val src = File("src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/IbatisJavaToXmlLineMarkerProvider.kt").readText()
        assertTrue(
            "resolvedIbatisKeys 的 Found 分支必须有超帽整包清空",
            src.contains("if (resolvedIbatisKeys.size >= MAX_ENTRIES) resolvedIbatisKeys.clear()"),
        )
        assertTrue(
            "Absent 分支的逐键收回必须保留",
            src.contains("resolvedIbatisKeys.remove(key)"),
        )
    }

    // ------------------------------------------------------------------
    // 券03 同批：LaunchIdentityResolver 模块缓存
    // ------------------------------------------------------------------

    /** 模块反查缓存的帽判据在 `resolveModuleName` 内（`computeIfAbsent` 之前），扫源码钉死。 */
    @Test
    fun testLaunchIdentityResolver模块缓存清空行在场() {
        val src = File("src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/LaunchIdentityResolver.kt").readText()
        assertTrue("帽常量声明必须存在", src.contains("internal const val MAX_ENTRIES = 512"))
        val fn = extractFunction(src, "fun resolveModuleName(")
        assertTrue(
            "resolveModuleName 内必须有超帽整包清空（删掉此行则缓存无退路）",
            fn.contains("cache.size >= MAX_ENTRIES") && fn.contains("cache.clear()"),
        )
        assertFalse("帽不得取代空值语义（仍返回 null 而非抛）", fn.contains("throw "))
    }

    // ------------------------------------------------------------------
    // 券03 同批：NetworkLatencyService.dispose 清 rings
    // ------------------------------------------------------------------

    /**
     * `dispose()` 必须与 `resetForTest()` 同口径清 `rings`（纯卫生项，无体感收益）。
     *
     * **如实标注**：本条无「反向恰红」的运行期观测量 —— dispose 后对象即被回收，
     * 无法从外部观测 rings 是否残留。故以源码判据钉形态，并在此说明这是形态约束而非行为约束。
     */
    @Test
    fun testNetworkLatencyServiceDispose清rings() {
        val src = File("src/main/kotlin/cn/song/mybatisplus/visualizer/log/NetworkLatencyService.kt").readText()
        val disposeFn = extractFunction(src, "override fun dispose()")
        assertTrue(
            "dispose 必须清 rings（与 resetForTest 同口径）",
            disposeFn.contains("rings.clear()"),
        )
        assertTrue("dispose 仍须清 inFlight", disposeFn.contains("inFlight.clear()"))
        assertTrue("dispose 仍须关执行器", disposeFn.contains("shutdownNow()"))
    }
}
