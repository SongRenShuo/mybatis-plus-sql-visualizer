package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.fixture.DemoLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * JAR 轨夹具的<b>单一定位口径</b>——两个制品：
 *
 * <table>
 *   <tr><th>制品</th><th>坐标</th><th>谁用</th></tr>
 *   <tr><td>{@code jpa-jar-model-lib-1.0.0.jar}</td><td>{@code cn.song:jpa-jar-model-lib:1.0.0}</td>
 *       <td>实体/嵌入类/仓库接口（E1/E3/E4 的实体侧，以及其余三个 JAR 轨用例）</td></tr>
 *   <tr><td>{@code jpa-jar-base-lib-1.0.0.jar}</td><td>{@code cn.song:jpa-jar-base-lib:1.0.0}</td>
 *       <td><b>继承矩阵 E4 的父类侧</b>（{@code SharedWmsBase}/{@code SharedQty}，与实体分属两个 jar）</td></tr>
 * </table>
 *
 * <p>第二个制品是 T-EntityInheritanceMatrix E2/E4 补格时进来的：E4「实体在 jar、父类在<b>另一个</b>
 * jar」必须挂两个库根，而 {@code jpa-jar-model-lib} 里没有任何实体的父类跨库。两件制品各自有独立的
 * 覆盖属性、资源路径、demo {@code target/} 路径与 m2 路径，定位顺位完全相同（见 {@link #locate}）。</p>
 *
 * <h2>为什么要有这个类（T-JarFixtureCi）</h2>
 *
 * <p>四个 JAR 轨用例（{@link JpaInheritanceMatrixJarTest} / {@link JpaJarEmbeddedPreviewChainTest} /
 * {@link EmbeddedValueObjectInJarTest} / {@link JpaJarClassFileAnnotationTest}）原先各写一份候选清单，全是
 * <b>仓外</b>位置：{@code -Dmpv.w3.fixtureJar}、同级 demo 仓 {@code target/}、本机 {@code ~/.m2}。CI 上三处
 * 都不存在——{@code dev-support/test-demo/setup-test-env.ps1} 只 clone demo 并校验
 * {@code jpa-jar-model-lib/pom.xml} 在场，<b>不跑 {@code mvn install}</b>，既没有 {@code target/} 下的 jar
 * 也没有 {@code ~/.m2} 条目 ⇒ {@code locate()} 返回 null ⇒ 每个用例 {@code println SKIP} 后 return ⇒
 * <b>显式绿跳</b>，CI 上这些格子长期是「没验」而不是「验过」。</p>
 *
 * <p>现在把两件制品（14.9 KB + 3.7 KB）提交进 {@code src/test/resources/fixtures/}，定位顺位改为：</p>
 *
 * <ol>
 *   <li>{@code -Dmpv.w3.fixtureJar=<path>} / {@code -Dmpv.w3.baseLibJar=<path>}（临时实验口，优先级最高，
 *       便于换制品做对照）；</li>
 *   <li><b>测试资源 classpath</b> {@code fixtures/<制品名>}（本地与 CI 同一条路）；</li>
 *   <li>仓内 {@code src/test/resources/fixtures/…}（按多级向上回退找，classpath 拿不到时的兜底）；</li>
 *   <li>同级 demo 仓 {@code <模块>/target/…}（多级向上回退：工作树在 {@code .worktrees/<name>/} 下）；</li>
 *   <li>本机 {@code ~/.m2}。</li>
 * </ol>
 *
 * <p>2 在 4/5 之前，是为了让「CI 验的字节」与「仓内钉的字节」恒等——否则本机有 demo {@code target/} 时会
 * 静默验一个和 CI 不同的制品。</p>
 *
 * <p>制品来源、重建命令与类清单见 {@code src/test/resources/fixtures/README.md}；
 * 类清单的漂移守卫是 {@link JpaJarFixturePinTest}。</p>
 *
 * <h2>挂库根为什么要先拷到临时目录</h2>
 *
 * <p>{@code HeavyPlatformTestCase} 的 {@code VfsRootAccess} 只放行「测试临时目录 + 默认条目」白名单，仓外路径
 * 直接 {@code refreshAndFindFileByIoFile} 会抛 {@code VfsRootAccessNotAllowedError}。故各用例拿到
 * {@link #locate} 的结果后都先 {@code copyTo(java.io.tmpdir)} 再挂——拷进 classpath 资源并不改变这一步。</p>
 *
 * <p>k2j 移植注（T-SyncK2JMaster182 车道B）：master 为 Kotlin {@code internal object}；Java 侧按互操作
 * 铁律落 final class + static（{@code object} 单例语义由全静态承载）。{@code by lazy} 双制品临时文件
 * 落静态字段双检锁。</p>
 */
public final class JpaJarFixture {

    /** demo 仓根（{@code DemoLayout} 口径：主仓取兄弟目录，worktree 下逐级上溯）。 */
    private static final File DEMO_ROOT = DemoLayout.INSTANCE.demoRoot();

    /** 制品文件名（与 Maven 坐标 {@code cn.song:jpa-jar-model-lib:1.0.0} 对应）。 */
    public static final String FILE_NAME = "jpa-jar-model-lib-1.0.0.jar";

    /** 测试资源里的 classpath 路径（{@code src/test/resources/} 下）。 */
    public static final String RESOURCE_PATH = "fixtures/" + FILE_NAME;

    /** 同级 demo 仓相对路径（{@code target/} 产物）；族前缀按布局表对新/旧布局自动探测。 */
    public static final String DEMO_RELATIVE_PATH =
            DEMO_ROOT.getName() + "/"
                    + DemoLayout.INSTANCE.relativePath(DEMO_ROOT, "jpa-jar-model-lib")
                    + "/target/" + FILE_NAME;

    /** 本机 m2 相对 {@code user.home} 的路径。 */
    public static final String M2_RELATIVE_PATH = ".m2/repository/cn/song/jpa-jar-model-lib/1.0.0/" + FILE_NAME;

    /** 临时实验口：显式指定制品路径（优先级最高）。 */
    public static final String OVERRIDE_PROPERTY = "mpv.w3.fixtureJar";

    /** 第二个制品（E4 的父类侧）文件名（与 Maven 坐标 {@code cn.song:jpa-jar-base-lib:1.0.0} 对应）。 */
    public static final String BASE_LIB_FILE_NAME = "jpa-jar-base-lib-1.0.0.jar";

    /** 第二个制品的测试资源 classpath 路径。 */
    public static final String BASE_LIB_RESOURCE_PATH = "fixtures/" + BASE_LIB_FILE_NAME;

    /** 第二个制品的同级 demo 仓相对路径（{@code jpa-jar-base-lib/target/} 产物；族前缀同上探测）。 */
    public static final String BASE_LIB_DEMO_RELATIVE_PATH =
            DEMO_ROOT.getName() + "/"
                    + DemoLayout.INSTANCE.relativePath(DEMO_ROOT, "jpa-jar-base-lib")
                    + "/target/" + BASE_LIB_FILE_NAME;

    /** 第二个制品在本机 m2 相对 {@code user.home} 的路径。 */
    public static final String BASE_LIB_M2_RELATIVE_PATH =
            ".m2/repository/cn/song/jpa-jar-base-lib/1.0.0/" + BASE_LIB_FILE_NAME;

    /** 第二个制品的临时实验口。 */
    public static final String BASE_LIB_OVERRIDE_PROPERTY = "mpv.w3.baseLibJar";

    /**
     * 四个 JAR 轨用例<b>实际依赖</b>的类（jar 内 {@code .class} 条目名）。
     *
     * <p>这不是「jar 里有什么」的镜像，而是「测试断言用到了什么」的清单：少了任何一个，用例会在
     * 解析类时 NPE/断言失败，或者更糟——读到一个结构已经变了但类名还在的旧制品。demo 侧重构
     * 后忘记重打夹具，{@link JpaJarFixturePinTest} 会在这里红。</p>
     */
    public static final List<String> REQUIRED_CLASS_ENTRIES = List.of(
            // JpaJarEmbeddedPreviewChainTest / EmbeddedValueObjectInJarTest / JpaJarClassFileAnnotationTest
            "cn/song/jarlib/entity/WmsInventoryEntity.class",
            "cn/song/jarlib/entity/WmsInventoryQty.class",
            // UI-1203-02 复现夹具：父类 AbstractWmsInventory 上的**第二个** @Embedded 值对象
            // （报障原文两个 @Embedded 同在抽象父类）；少它则「两个嵌入字段是否都进 SELECT」无从判读
            "cn/song/jarlib/entity/WmsMoveTool.class",
            // UI-1203-03 复现夹具：两个 @Embeddable 具体类都是**空壳**，字段在各自的
            // @MappedSuperclass 父类上（AbstractWmsMoveTool → pallet_no/box_no，
            // AbstractWmsInventoryQty → pack_qty/base_qty）。少任一父类条目，jar 轨用例会读到
            // 「嵌入对象零列」的旧制品，而不是报障原文的「字段在父类」形态
            "cn/song/jarlib/entity/AbstractWmsMoveTool.class",
            "cn/song/jarlib/entity/AbstractWmsInventoryQty.class",
            "cn/song/jarlib/entity/WmsSku.class",
            "cn/song/jarlib/entity/WmsItemKey.class",
            "cn/song/jarlib/entity/WmsItemKey$LotInfo.class",
            // JpaInheritanceMatrixJarTest（E1 三格 + E3 两格的 jar 侧）
            "cn/song/jarlib/entity/AbstractWmsInventory.class",
            "cn/song/jarlib/entity/WmsInventoryDerivedEntity.class",
            "cn/song/jarlib/entity/WmsInventoryBaseEntity.class",
            "cn/song/jarlib/entity/WmsInventory.class",
            // JpaInheritanceMatrixJarTest（E4：实体在本 jar、父类在 jpa-jar-base-lib；
            // E2：实体在本 jar、父类在 jpa-jar-src-parent 的源码根——两个实体都必须在制品里）
            "cn/song/jarlib/entity/WmsInventoryFromBase.class",
            "cn/song/jarlib/entity/WmsInventoryFromSrcBase.class",
            // JpaInheritanceMatrixJarTest（E6：子类重声明父类同名字段——父子同在 jar 内）
            "cn/song/jarlib/entity/WmsInventoryDupEntity.class",
            // 宿主 @EnableJpaRepositories 的扫描目标（DAO 语料）
            "cn/song/jarlib/repository/WmsInventoryJarRepository.class");

    /**
     * 第二个制品（{@code jpa-jar-base-lib}）里<b>测试实际依赖</b>的类（{@code .class} 条目名）。
     *
     * <p>E4 挂这个 jar 才有 {@code SharedWmsBase}（父类，{@code @MappedSuperclass} + {@code @Column tenant_id} +
     * {@code @Embedded SharedQty}）与 {@code SharedQty}（{@code @Embeddable}，字段 {@code baseQty}）可解析；
     * 少任何一个，E4 的「父类可解析且来自另一个 jar」这条判别性断言就退化成「父类为 null」。</p>
     */
    public static final List<String> REQUIRED_BASE_LIB_CLASS_ENTRIES = List.of(
            "cn/song/jarlib/base/SharedWmsBase.class",
            "cn/song/jarlib/base/SharedQty.class");

    /** classpath 资源解出来的临时文件（同一 JVM 内只解一次）。 */
    private static volatile File resourceCopy;

    /** 第二个制品的 classpath 资源解出来的临时文件。 */
    private static volatile File baseLibResourceCopy;

    private JpaJarFixture() {
    }

    /** 测试资源里的制品（解到临时目录后的 {@link File}）；资源不在场时为 null。 */
    public static File resourceJar() {
        File local = resourceCopy;
        if (local == null) {
            synchronized (JpaJarFixture.class) {
                if (resourceCopy == null) {
                    resourceCopy = extractResource(RESOURCE_PATH, FILE_NAME);
                }
                local = resourceCopy;
            }
        }
        return local;
    }

    /** 测试资源里的<b>第二个</b>制品（E4 的父类库）；资源不在场时为 null。 */
    public static File baseLibResourceJar() {
        File local = baseLibResourceCopy;
        if (local == null) {
            synchronized (JpaJarFixture.class) {
                if (baseLibResourceCopy == null) {
                    baseLibResourceCopy = extractResource(BASE_LIB_RESOURCE_PATH, BASE_LIB_FILE_NAME);
                }
                local = baseLibResourceCopy;
            }
        }
        return local;
    }

    /**
     * 按文档顺位找夹具 jar；找不到返回 null（调用方走显式绿跳，不 fail）。
     *
     * <p>命中时打印来源与路径（读数落盘，便于区分「验的是仓内字节」还是「验的本机 demo 制品」）。</p>
     */
    public static File locate() {
        return locate("夹具 jar " + FILE_NAME, candidates());
    }

    /**
     * 按同一顺位找<b>第二个</b>制品 {@code jpa-jar-base-lib-1.0.0.jar}（继承矩阵 E4 的父类侧）。
     *
     * <p>找不到返回 null（E4 走显式绿跳）。顺位与 {@link #locate} 完全一致，理由同：仓内资源优先，
     * CI 与本机验同一份字节——CI 上 demo {@code target/} 与 {@code ~/.m2} 都不存在，不把这份制品也钉进
     * 资源，E4 就只能绿跳（这正是 T-JarFixtureCi 修掉的形态）。</p>
     */
    public static File locateBaseLib() {
        return locate("基类库 jar " + BASE_LIB_FILE_NAME, baseLibCandidates());
    }

    /** 候选清单（顺位即优先级），标签用于读数。 */
    public static List<Candidate> candidates() {
        return candidatesOf(OVERRIDE_PROPERTY, RESOURCE_PATH, resourceJar(),
                DEMO_RELATIVE_PATH, M2_RELATIVE_PATH);
    }

    /** 第二个制品的候选清单（顺位与 {@link #candidates} 同构）。 */
    public static List<Candidate> baseLibCandidates() {
        return candidatesOf(BASE_LIB_OVERRIDE_PROPERTY, BASE_LIB_RESOURCE_PATH, baseLibResourceJar(),
                BASE_LIB_DEMO_RELATIVE_PATH, BASE_LIB_M2_RELATIVE_PATH);
    }

    /** 定位候选：来源标签 + 候选文件（Kotlin 侧为 {@code Pair<String, File>}）。 */
    public record Candidate(String label, File file) {
    }

    /** 两件制品共用的定位实现：{@code -D} 覆盖 → classpath 资源 → 仓内资源 → demo {@code target/} → {@code ~/.m2}。 */
    private static File locate(String label, List<Candidate> candidates) {
        Candidate hit = null;
        for (Candidate candidate : candidates) {
            if (candidate.file().isFile() && candidate.file().length() > 0L) {
                hit = candidate;
                break;
            }
        }
        if (hit == null) {
            StringBuilder labels = new StringBuilder();
            for (Candidate candidate : candidates) labels.append(candidate.label()).append(", ");
            System.out.println("[JpaJarFixture] 未找到" + label + "（候选：" + labels + "）");
            return null;
        }
        System.out.println("[JpaJarFixture] " + label + "=" + hit.file().getAbsolutePath()
                + " 来源=" + hit.label() + " 大小=" + hit.file().length() + "B");
        return hit.file();
    }

    private static List<Candidate> candidatesOf(String overrideProperty, String resourcePath, File resource,
            String demoRelativePath, String m2RelativePath) {
        List<Candidate> out = new ArrayList<>();
        String override = System.getProperty(overrideProperty);
        if (override != null && !override.isBlank()) {
            out.add(new Candidate("-D" + overrideProperty, new File(override)));
        }
        if (resource != null) {
            out.add(new Candidate("classpath:" + resourcePath, resource));
        }
        for (File f : walkUp("src/test/resources/" + resourcePath)) {
            out.add(new Candidate("仓内 src/test/resources", f));
        }
        for (File f : walkUp(demoRelativePath)) {
            out.add(new Candidate("demo 仓 target/", f));
        }
        String home = System.getProperty("user.home");
        if (home != null && !home.isBlank()) {
            out.add(new Candidate("~/.m2", new File(home, m2RelativePath)));
        }
        return out;
    }

    /** jar 内的 {@code .class} 条目名（排序）。 */
    public static List<String> classEntries(File jar) throws IOException {
        Set<String> names = new LinkedHashSet<>();
        try (JarFile jf = new JarFile(jar)) {
            Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.endsWith(".class")) names.add(name);
            }
        }
        List<String> sorted = new ArrayList<>(names);
        Collections.sort(sorted);
        return sorted;
    }

    /** {@link #REQUIRED_CLASS_ENTRIES} 中缺哪些条目（空 = 齐全）。守卫与自证共用同一判定。 */
    public static List<String> missingRequiredClasses(File jar) throws IOException {
        return missingRequiredClasses(jar, REQUIRED_CLASS_ENTRIES);
    }

    /** {@link #missingRequiredClasses(File)} 的显式 required 形态（base-lib 守卫用）。 */
    public static List<String> missingRequiredClasses(File jar, List<String> required) throws IOException {
        Set<String> present = new HashSet<>(classEntries(jar));
        List<String> missing = new ArrayList<>();
        for (String entry : required) {
            if (!present.contains(entry)) missing.add(entry);
        }
        return missing;
    }

    /** 从 {@code user.dir} 起向上最多四级找 {@code relative}（工作树在 {@code .worktrees/<name>/} 下，两级才到仓根）。 */
    private static List<File> walkUp(String relative) {
        List<File> out = new ArrayList<>();
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int i = 0; i < 4 && dir != null; i++) {
            out.add(new File(dir, relative));
            dir = dir.getParentFile();
        }
        return out;
    }

    /** classpath 资源 → 临时文件（{@code VfsRootAccess} 白名单只放行临时目录，故不在资源原位挂库根）。 */
    private static File extractResource(String resourcePath, String fileName) {
        List<ClassLoader> loaders = new ArrayList<>();
        if (JpaJarFixture.class.getClassLoader() != null) loaders.add(JpaJarFixture.class.getClassLoader());
        if (Thread.currentThread().getContextClassLoader() != null
                && !loaders.contains(Thread.currentThread().getContextClassLoader())) {
            loaders.add(Thread.currentThread().getContextClassLoader());
        }
        InputStream stream = null;
        for (ClassLoader loader : loaders) {
            stream = loader.getResourceAsStream(resourcePath);
            if (stream != null) break;
        }
        if (stream == null) {
            stream = JpaJarFixture.class.getResourceAsStream("/" + resourcePath);
        }
        if (stream == null) return null;
        try (InputStream input = stream) {
            File out = File.createTempFile("mpv-jpa-jar-fixture-", "-" + fileName);
            out.deleteOnExit();
            try (FileOutputStream fos = new FileOutputStream(out)) {
                input.transferTo(fos);
            }
            return out;
        } catch (IOException e) {
            return null;
        }
    }
}
