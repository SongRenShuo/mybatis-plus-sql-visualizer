package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * **测试类文件名必须以 `Test.kt` / `Test.java` 结尾**——否则 CI 上永远不会跑。
 *
 * ## 为什么需要这条守卫（T-PerfSweep37，2026-12-30 实测踩坑）
 *
 * `buildSrc/src/main/kotlin/mpv-testing.gradle.kts:389-390` 的测试类发现只认两种后缀：
 *
 * ```
 * file("src/test/kotlin").walkTopDown()
 *     .filter { it.isFile && (it.name.endsWith("Test.kt") || it.name.endsWith("Test.java")) }
 * ```
 *
 * `fastBucketClasses` 与 `discoveredTestClasses` **都**从这份清单派生（同文件 :419 / :837），
 * 于是任何不合规命名的测试类会**同时掉出**快桶与 5 个分片——本地 `./gradlew :test --tests X`
 * 照常全绿，CI 上却一次都不执行，且**不报任何错**。
 *
 * 实测证据（本轮）：新增的 `PositiveCacheCapGuardTest2.kt` 因 `endswith("Test.kt") == false`
 * 未进任一桶。CI run `52782054209` 的 8 个 job 全 success，但下载三处 artifact 核对：
 * 分片 `shard-xml-1..5` 647 个 XML + 快桶 `fast-xml-1..2` 546 个 = **1193**，恰好等于
 * `dev-support/test-shard-weights.tsv` 的 1193 类——**覆盖数闭合但我的类不在其中**，
 * 说明它是被「发现」这一步静默丢掉的，而不是分配失衡。改名 `PositiveCacheCapFamilyGuardTest`
 * 后重新走 CI 才会被捞到。
 *
 * **这类缺口最危险的地方在于「绿得毫无破绽」**：`fast (1)` 里那条「LESSONS × 守卫」step
 * 与各分片的 `BUILD SUCCESSFUL` 都不会为此亮红。
 *
 * ## 判据
 *
 * 扫 `src/test/kotlin` 全部 `.kt` / `.java`，凡**含 `@Test` 注解**却文件名不以 `Test.kt`
 * 或 `Test.java` 结尾者即违规。support/fixture/helper 类不含 `@Test`，天然不触发。
 *
 * 反向自证：把一个合规测试类改成 `...TestX.kt` → 本用例恰红。
 */
class TestClassNamingDiscoveryGuardTest {

    private val testRoot = File("src/test/kotlin")

    @Test
    fun test所有含AtTest注解的类都以Test结尾() {
        assertTrue("前置：测试源码根目录必须存在（工作目录应是仓库根）", testRoot.isDirectory)

        val offenders = testRoot.walkTopDown()
            .filter { it.isFile && (it.name.endsWith(".kt") || it.name.endsWith(".java")) }
            .filter { it.name.endsWith("Test.kt").not() && it.name.endsWith("Test.java").not() }
            .filter { f -> f.readText().contains("@Test") }
            .map { it.relativeTo(testRoot).invariantSeparatorsPath }
            .toList()

        assertTrue(
            "以下测试类含 @Test 但文件名不以 Test.kt / Test.java 结尾——CI 的类发现" +
                "(mpv-testing.gradle.kts:389) 只认这两种后缀，它们会同时掉出快桶与 5 个分片、" +
                "本地能跑而 CI 一次都不执行且不报错。请改名为 ...Test.kt：$offenders",
            offenders.isEmpty(),
        )
    }
}
