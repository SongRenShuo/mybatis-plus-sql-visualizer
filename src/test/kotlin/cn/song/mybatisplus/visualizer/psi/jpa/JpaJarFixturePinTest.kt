package cn.song.mybatisplus.visualizer.psi.jpa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

/**
 * **JAR 轨夹具进仓守卫**（T-JarFixtureCi）：钉住 `src/test/resources/fixtures/jpa-jar-model-lib-1.0.0.jar`。
 *
 * ## 守什么
 *
 * 1. **制品必须在测试资源里、且能被 [JpaJarFixture.locate] 定位到**——这是「CI 不再绿跳」的
 *    结构性保证：夹具不再依赖 demo 仓 `target/` 或本机 `~/.m2`，四个 JAR 轨用例在 CI 上真跑。
 * 2. **类清单必须覆盖测试实际依赖的类**（[JpaJarFixture.REQUIRED_CLASS_ENTRIES]）——jar 是二进制，
 *    源码树里看不出它和 demo 源是否同步。demo 侧改了模型、忘记按 `fixtures/README.md` 重打夹具时，
 *    这里红，而不是让四个用例静默验一个过期制品（「验过」变「验了个假的」）。
 * 3. **定位顺位不得倒退**：仓内资源必须排在 demo `target/` 与 `~/.m2` 之前，否则本机有 demo 产物时
 *    验的字节和 CI 不同（本地绿、CI 红/假绿的经典形态）。
 * 4. **判定函数灵敏度自证**：合成一个「少一个类」的 jar 喂进同一判定，必须被抓出来——守卫自己
 *    不许是空转的绿灯（本仓 `GuardSelfTestCoverageMetaGuardTest` 的口径）。
 *
 * ## 不守什么
 *
 * - **不钉 jar 的哈希**：zip 条目时间戳随构建变化，同一份源码重打的 md5 必然不同（实测：同为
 *   9892 B，md5 一个 `1579f6ec…` 一个 `3ff6d601…`，解包后 `.class` 逐字节相同）。钉哈希会让
 *   「按文档重打」这条正常动作变红，所以钉类清单。
 * - **不钉类的结构**（字段/注解）：那是四个 JAR 轨用例自己的断言面；这里只保证「制品在场且是对的那份」。
 * - **不跑平台沙盒**：本类是纯 JVM 用例（无 `com.intellij` 引用），进纯逻辑快桶，几毫秒出结果——
 *   夹具坏了不该等平台沙盒起完才知道。
 */
class JpaJarFixturePinTest {

    /** 制品必须在测试资源里，且 [JpaJarFixture.locate] 必须能定位到一个可读的 jar。 */
    @Test
    fun test夹具jar在测试资源里_且可定位可读() {
        val resource = JpaJarFixture.resourceJar()
        assertNotNull(
            "测试资源里必须有 ${JpaJarFixture.RESOURCE_PATH}——CI 上 demo 仓 target/ 与 ~/.m2 都没有这份制品，" +
                "缺了它四个 JAR 轨用例只能显式绿跳（本轮修复的正是这个形态）",
            resource,
        )
        assertTrue("夹具 jar 不应为空：${resource!!.absolutePath}", resource.length() > 0L)

        val located = JpaJarFixture.locate()
        assertNotNull("夹具 jar 应可定位（候选：${JpaJarFixture.candidates().joinToString { it.first }}）", located)
        // 真读一遍 jar 目录，证明定位到的是可解析的 zip 而不是半截文件
        val entries = JpaJarFixture.classEntries(located!!)
        assertTrue("定位到的制品应含类条目（实际：$entries）", entries.isNotEmpty())
        println("[PinJar] resource=${resource.absolutePath} located=${located.absolutePath} classes=${entries.size}")
    }

    /** 测试依赖的每个类都必须在 jar 里；缺一个就红（demo 侧重构后夹具未重打的漂移面）。 */
    @Test
    fun test夹具jar_测试依赖的关键类必须齐全() {
        val jar = JpaJarFixture.resourceJar()
        assertNotNull("夹具 jar 缺失：${JpaJarFixture.RESOURCE_PATH}", jar)
        val missing = JpaJarFixture.missingRequiredClasses(jar!!)
        val present = JpaJarFixture.classEntries(jar)
        println("[PinJar] 类清单=${present}")
        assertTrue(
            "夹具 jar 缺少测试依赖的类：$missing\n" +
                "（实际条目：$present）\n" +
                "demo 仓 jpa-jar-model-lib 的模型改过就必须按 " +
                "src/test/resources/fixtures/README.md 重打夹具，否则 JAR 轨用例验的是过期制品。",
            missing.isEmpty(),
        )
    }

    /**
     * 定位顺位不得倒退：未设 `-Dmpv.w3.fixtureJar` 时，[JpaJarFixture.locate] 必须命中**仓内资源**，
     * 而不是本机 demo `target/` 或 `~/.m2`——否则「本地绿」与「CI 绿」验的不是同一份字节。
     */
    @Test
    fun test定位顺位_仓内资源优先于demo与m2() {
        if (!System.getProperty(JpaJarFixture.OVERRIDE_PROPERTY).isNullOrBlank()) {
            println("[PinJar] SKIP 顺位断言：本机设了 -D${JpaJarFixture.OVERRIDE_PROPERTY}（实验口，不参与门禁口径）")
            return
        }
        val resource = JpaJarFixture.resourceJar()
        assertNotNull("夹具 jar 缺失：${JpaJarFixture.RESOURCE_PATH}", resource)
        val located = JpaJarFixture.locate()
        assertNotNull("夹具 jar 应可定位", located)
        assertEquals(
            "定位顺位倒退：应优先命中仓内测试资源 ${resource!!.absolutePath}（实际：${located!!.absolutePath}，" +
                "候选顺位：${JpaJarFixture.candidates().joinToString { it.first }}）",
            resource.absolutePath,
            located.absolutePath,
        )
    }

    /**
     * 自证：同一判定函数喂进「少一个类」的合成 jar，必须点名缺哪个类。
     *
     * 不这么钉，`missingRequiredClasses` 退化成恒返回空（比如误把 `filter` 写成 `filterNot`）也没人发现。
     */
    @Test
    fun test自证_缺一个类的jar必被抓() {
        val dropped = "cn/song/jarlib/entity/WmsInventoryBaseEntity.class"
        val broken = synthesizeJar(JpaJarFixture.REQUIRED_CLASS_ENTRIES - dropped)
        val missing = JpaJarFixture.missingRequiredClasses(broken)
        println("[PinJar][自证] 合成 jar 缺 $dropped → 判定缺失=$missing")
        assertEquals("判定应恰好点名缺的那一个类", listOf(dropped), missing)

        val empty = synthesizeJar(emptyList())
        assertEquals(
            "空 jar 应判全部缺失（判定不得空转）",
            JpaJarFixture.REQUIRED_CLASS_ENTRIES,
            JpaJarFixture.missingRequiredClasses(empty),
        )

        val full = synthesizeJar(JpaJarFixture.REQUIRED_CLASS_ENTRIES)
        assertTrue("类齐全的合成 jar 不应报缺", JpaJarFixture.missingRequiredClasses(full).isEmpty())
    }

    /** 造一个只含指定 `.class` 条目（内容为占位字节）的 jar。 */
    private fun synthesizeJar(entries: List<String>): File {
        val jar = File.createTempFile("mpv-jpa-jar-synth-", ".jar")
        jar.deleteOnExit()
        JarOutputStream(jar.outputStream()).use { out ->
            entries.forEach { name ->
                out.putNextEntry(JarEntry(name))
                out.write(byteArrayOf(0x00))
                out.closeEntry()
            }
        }
        return jar
    }
}
