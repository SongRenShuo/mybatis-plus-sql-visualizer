package cn.song.mybatisplus.visualizer.psi.jpa;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * <b>JAR 轨夹具进仓守卫</b>（T-JarFixtureCi）：钉住 {@code src/test/resources/fixtures/} 下的<b>两件</b>制品——
 * {@code jpa-jar-model-lib-1.0.0.jar}（实体/嵌入类/仓库接口）与 {@code jpa-jar-base-lib-1.0.0.jar}
 * （继承矩阵 E4 的父类侧，T-EntityInheritanceMatrix 补 E2/E4 两格时进来）。
 *
 * <h2>守什么</h2>
 *
 * <ol>
 *   <li><b>制品必须在测试资源里、且能被 {@link JpaJarFixture#locate} 定位到</b>——这是「CI 不再绿跳」的
 *       结构性保证：夹具不再依赖 demo 仓 {@code target/} 或本机 {@code ~/.m2}，四个 JAR 轨用例与继承矩阵
 *       E4 格（实体 jar + 父类 jar）在 CI 上真跑。</li>
 *   <li><b>类清单必须覆盖测试实际依赖的类</b>（{@link JpaJarFixture#REQUIRED_CLASS_ENTRIES} /
 *       {@link JpaJarFixture#REQUIRED_BASE_LIB_CLASS_ENTRIES}）——jar 是二进制，
 *       源码树里看不出它和 demo 源是否同步。demo 侧改了模型、忘记按 {@code fixtures/README.md} 重打夹具时，
 *       这里红，而不是让用例静默验一个过期制品（「验过」变「验了个假的」）。E2/E4 补格后，实体库那份
 *       清单必须含 {@code WmsInventoryFromBase} / {@code WmsInventoryFromSrcBase}，基类库那份必须含
 *       {@code SharedWmsBase} / {@code SharedQty}——少一个，E2/E4 的判别性断言就从「父类来自 jar 还是源码」
 *       退化成「父类为 null」。</li>
 *   <li><b>定位顺位不得倒退</b>：仓内资源必须排在 demo {@code target/} 与 {@code ~/.m2} 之前，否则本机有
 *       demo 产物时验的字节和 CI 不同（本地绿、CI 红/假绿的经典形态）。</li>
 *   <li><b>判定函数灵敏度自证</b>：合成一个「少一个类」的 jar 喂进同一判定，必须被抓出来——守卫自己
 *       不许是空转的绿灯（本仓 {@code GuardSelfTestCoverageMetaGuardTest} 的口径）。</li>
 * </ol>
 *
 * <h2>不守什么</h2>
 *
 * <ul>
 *   <li><b>不钉 jar 的哈希</b>：zip 条目时间戳随构建变化，同一份源码重打的 md5 必然不同（实测：
 *       同为 9892 B 时 md5 一个 {@code 1579f6ec…} 一个 {@code 3ff6d601…}，解包后 {@code .class} 逐字节相同）。
 *       钉哈希会让「按文档重打」这条正常动作变红，所以钉类清单。</li>
 *   <li><b>不钉类的结构</b>（字段/注解）：那是四个 JAR 轨用例自己的断言面；这里只保证「制品在场且是对的那份」。</li>
 *   <li><b>不跑平台沙盒</b>：本类是纯 JVM 用例（无 {@code com.intellij} 引用），进纯逻辑快桶，几毫秒出结果——
 *       夹具坏了不该等平台沙盒起完才知道。</li>
 * </ul>
 *
 * <p>k2j 移植注：Candidate 访问器为无前缀形态 {@code label()/file()}（record）；
 * {@code REQUIRED_CLASS_ENTRIES - dropped}（Kotlin minus）落 {@code minusEntry} 辅助。</p>
 */
public class JpaJarFixturePinTest {

    /** 制品必须在测试资源里，且 {@link JpaJarFixture#locate} 必须能定位到一个可读的 jar。 */
    @Test
    public void test夹具jar在测试资源里_且可定位可读() throws Exception {
        File resource = JpaJarFixture.resourceJar();
        assertNotNull(
                "测试资源里必须有 " + JpaJarFixture.RESOURCE_PATH + "——CI 上 demo 仓 target/ 与 ~/.m2 都没有这份制品，"
                        + "缺了它四个 JAR 轨用例只能显式绿跳（本轮修复的正是这个形态）",
                resource);
        assertTrue("夹具 jar 不应为空：" + resource.getAbsolutePath(), resource.length() > 0L);

        File located = JpaJarFixture.locate();
        assertNotNull("夹具 jar 应可定位（候选：" + candidateLabels(JpaJarFixture.candidates()) + "）", located);
        // 真读一遍 jar 目录，证明定位到的是可解析的 zip 而不是半截文件
        List<String> entries = JpaJarFixture.classEntries(located);
        assertTrue("定位到的制品应含类条目（实际：" + entries + "）", !entries.isEmpty());
        System.out.println("[PinJar] resource=" + resource.getAbsolutePath()
                + " located=" + located.getAbsolutePath() + " classes=" + entries.size());
    }

    /** 测试依赖的每个类都必须在 jar 里；缺一个就红（demo 侧重构后夹具未重打的漂移面）。 */
    @Test
    public void test夹具jar_测试依赖的关键类必须齐全() throws Exception {
        File jar = JpaJarFixture.resourceJar();
        assertNotNull("夹具 jar 缺失：" + JpaJarFixture.RESOURCE_PATH, jar);
        List<String> missing = JpaJarFixture.missingRequiredClasses(jar);
        List<String> present = JpaJarFixture.classEntries(jar);
        System.out.println("[PinJar] 类清单=" + present);
        assertTrue(
                "夹具 jar 缺少测试依赖的类：" + missing + "\n"
                        + "（实际条目：" + present + "）\n"
                        + "demo 仓 jpa-jar-model-lib 的模型改过就必须按 "
                        + "src/test/resources/fixtures/README.md 重打夹具，否则 JAR 轨用例验的是过期制品。",
                missing.isEmpty());
    }

    /**
     * <b>第二件制品</b>（{@code jpa-jar-base-lib-1.0.0.jar}，继承矩阵 E4 的父类侧）同样必须在测试资源里、
     * 可定位，且含 {@code SharedWmsBase} / {@code SharedQty}。
     *
     * <p>缺了它，E4 只能靠本机 {@code ~/.m2} 或 demo {@code target/} 才跑得起来——CI 上两处都不存在，
     * 于是「E4 已覆盖」又会变成绿跳。判定函数与第一件制品共用（{@link JpaJarFixture#missingRequiredClasses}
     * 的 {@code required} 形参），这里再喂一个「缺 {@code SharedWmsBase}」的合成 jar 自证灵敏度。</p>
     */
    @Test
    public void test基类库jar_在场且E4依赖的类齐全() throws Exception {
        File resource = JpaJarFixture.baseLibResourceJar();
        assertNotNull(
                "测试资源里必须有 " + JpaJarFixture.BASE_LIB_RESOURCE_PATH + "——E4「实体在 jar、父类在另一个 jar」"
                        + "要挂第二个库根，CI 上没有 demo target/ 也没有 ~/.m2，缺这份制品 E4 只能绿跳",
                resource);
        assertTrue("基类库 jar 不应为空：" + resource.getAbsolutePath(), resource.length() > 0L);

        File located = JpaJarFixture.locateBaseLib();
        assertNotNull(
                "基类库 jar 应可定位（候选：" + candidateLabels(JpaJarFixture.baseLibCandidates()) + "）",
                located);
        List<String> present = JpaJarFixture.classEntries(located);
        System.out.println("[PinJar] 基类库 jar=" + located.getAbsolutePath() + " 类清单=" + present);
        List<String> missing = JpaJarFixture.missingRequiredClasses(located, JpaJarFixture.REQUIRED_BASE_LIB_CLASS_ENTRIES);
        assertTrue(
                "基类库 jar 缺少 E4 依赖的类：" + missing + "\n（实际条目：" + present + "）",
                missing.isEmpty());

        if (isBlank(System.getProperty(JpaJarFixture.BASE_LIB_OVERRIDE_PROPERTY))) {
            assertEquals(
                    "定位顺位倒退：基类库 jar 应优先命中仓内测试资源 " + resource.getAbsolutePath()
                            + "（实际：" + located.getAbsolutePath() + "，候选顺位："
                            + candidateLabels(JpaJarFixture.baseLibCandidates()) + "）",
                    resource.getAbsolutePath(),
                    located.getAbsolutePath());
        }

        String dropped = "cn/song/jarlib/base/SharedWmsBase.class";
        File broken = synthesizeJar(minusEntry(JpaJarFixture.REQUIRED_BASE_LIB_CLASS_ENTRIES, dropped));
        assertEquals(
                "判定应恰好点名缺的那一个类（基类库清单）",
                List.of(dropped),
                JpaJarFixture.missingRequiredClasses(broken, JpaJarFixture.REQUIRED_BASE_LIB_CLASS_ENTRIES));
    }

    /**
     * 定位顺位不得倒退：未设 {@code -Dmpv.w3.fixtureJar} 时，{@link JpaJarFixture#locate} 必须命中<b>仓内资源</b>，
     * 而不是本机 demo {@code target/} 或 {@code ~/.m2}——否则「本地绿」与「CI 绿」验的不是同一份字节。
     */
    @Test
    public void test定位顺位_仓内资源优先于demo与m2() {
        if (!isBlank(System.getProperty(JpaJarFixture.OVERRIDE_PROPERTY))) {
            System.out.println("[PinJar] SKIP 顺位断言：本机设了 -D" + JpaJarFixture.OVERRIDE_PROPERTY
                    + "（实验口，不参与门禁口径）");
            return;
        }
        File resource = JpaJarFixture.resourceJar();
        assertNotNull("夹具 jar 缺失：" + JpaJarFixture.RESOURCE_PATH, resource);
        File located = JpaJarFixture.locate();
        assertNotNull("夹具 jar 应可定位", located);
        assertEquals(
                "定位顺位倒退：应优先命中仓内测试资源 " + resource.getAbsolutePath() + "（实际：" + located.getAbsolutePath()
                        + "，候选顺位：" + candidateLabels(JpaJarFixture.candidates()) + "）",
                resource.getAbsolutePath(),
                located.getAbsolutePath());
    }

    /**
     * 自证：同一判定函数喂进「少一个类」的合成 jar，必须点名缺哪个类。
     *
     * <p>不这么钉，{@code missingRequiredClasses} 退化成恒返回空（比如误把 {@code filter} 写成 {@code filterNot}）
     * 也没人发现。</p>
     */
    @Test
    public void test自证_缺一个类的jar必被抓() throws Exception {
        String dropped = "cn/song/jarlib/entity/WmsInventoryBaseEntity.class";
        File broken = synthesizeJar(minusEntry(JpaJarFixture.REQUIRED_CLASS_ENTRIES, dropped));
        List<String> missing = JpaJarFixture.missingRequiredClasses(broken);
        System.out.println("[PinJar][自证] 合成 jar 缺 " + dropped + " → 判定缺失=" + missing);
        assertEquals("判定应恰好点名缺的那一个类", List.of(dropped), missing);

        File empty = synthesizeJar(List.of());
        assertEquals(
                "空 jar 应判全部缺失（判定不得空转）",
                JpaJarFixture.REQUIRED_CLASS_ENTRIES,
                JpaJarFixture.missingRequiredClasses(empty));

        File full = synthesizeJar(JpaJarFixture.REQUIRED_CLASS_ENTRIES);
        assertTrue("类齐全的合成 jar 不应报缺", JpaJarFixture.missingRequiredClasses(full).isEmpty());
    }

    /** 造一个只含指定 {@code .class} 条目（内容为占位字节）的 jar。 */
    private static File synthesizeJar(List<String> entries) throws java.io.IOException {
        File jar = File.createTempFile("mpv-jpa-jar-synth-", ".jar");
        jar.deleteOnExit();
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            for (String name : entries) {
                out.putNextEntry(new JarEntry(name));
                out.write(new byte[] {0x00});
                out.closeEntry();
            }
        }
        return jar;
    }

    /** Kotlin {@code list - element}（minus）等价：返回去掉 {@code entry} 的新列表。 */
    private static List<String> minusEntry(List<String> list, String entry) {
        List<String> out = new ArrayList<>(list);
        out.remove(entry);
        return out;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** 候选清单标签串（Kotlin 侧 {@code joinToString { it.first }}）。 */
    private static String candidateLabels(List<JpaJarFixture.Candidate> candidates) {
        StringBuilder sb = new StringBuilder();
        for (JpaJarFixture.Candidate c : candidates) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(c.label());
        }
        return sb.toString();
    }
}
