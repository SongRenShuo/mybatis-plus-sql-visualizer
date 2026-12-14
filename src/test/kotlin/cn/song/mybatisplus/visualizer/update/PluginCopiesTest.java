package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * 副本体检与一键隔离单测（T-MultiCopy T1 + T3 隔离动作，计划 §四/§五 A1）。
 *
 * <p>现场造法照真机（计划 §2.3）：{@code plugins/} 下除正式目录外还有携带同一 {@code <id>} 的
 * {@code .backup-*} 目录，平台照样把它们当插件加载（263 的目录枚举没有点号过滤），于是动态卸载只排掉
 * 一份描述符 → 后置校验否决 → 恒回退重启。所以「点号目录也要被认出来」是本册的核心判据。</p>
 *
 * <p>反向验证纪律（计划 §六 Rv1 口径「恰 1 红」）：<b>只有</b> {@link #detectsFormalAndDotBackups} 依赖
 * 「扫点号目录」这一行为，其余用例的副本目录刻意用非点号名——这样把 detect 的点号目录跳过后
 * 恰好 1 红（其余用例仍各自独立），不会出现「一处改坏、多红互相遮蔽」的假读数。
 * id 判据由 {@link #ignoresOtherPlugins} 与 {@link #formalDirNameAloneIsNotEnough} 两个用例独立把守
 * （把 id 判定改成恒 true 时应有多红）。</p>
 *
 * <p>体检/隔离都只吃参数注入的临时插件根；隔离落点根按契约固定为
 * {@code PathManager.getConfigDir()/mpvs-quarantine}（插件根之外），故每个用例用唯一 stamp
 * 落盘并在 {@link #cleanQuarantine} 里清掉，互不踩。</p>
 */
public class PluginCopiesTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final String ourId = UpdateSource.PLUGIN_ID;

    /** 本用例内已用过的隔离 stamp（@After 清理，避免污染测试沙盒配置目录）。 */
    private final List<String> usedStamps = new ArrayList<>();

    /** 每个用例独立的临时插件根（TemporaryFolder 每方法一份）。 */
    private Path pluginsRoot() throws Exception {
        return Files.createDirectories(tmp.getRoot().toPath().resolve("plugins"));
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 真实 plugin.xml 形态（只保留判据用到的 id/version）。 */
    private String pluginXml(String id, String version) {
        return "<idea-plugin>\n"
            + "    <id>" + id + "</id>\n"
            + "    <name>MyBatis SQL Visualizer</name>\n"
            + "    <version>" + version + "</version>\n"
            + "    <idea-version since-build=\"243.*\"/>\n"
            + "</idea-plugin>";
    }

    private String pluginXml(String version) {
        return pluginXml(ourId, version);
    }

    /** jar 内写一份 META-INF/plugin.xml（IPGP buildPlugin 布局的内层形态）。 */
    private static void writeJar(Path target, String xml) throws Exception {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            zip.putNextEntry(new ZipEntry("META-INF/plugin.xml"));
            zip.write(xml.getBytes());
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\r\n".getBytes());
            zip.closeEntry();
        }
    }

    /** 标准安装形态：{@code <dir>/lib/<jar>}，描述符在 jar 内。返回副本目录。 */
    private Path pluginDir(Path root, String dirName, String version, String id) throws Exception {
        Path dir = Files.createDirectories(root.resolve(dirName));
        writeJar(dir.resolve("lib").resolve("mybatis-plus-sql-visualizer-" + version + ".jar"),
            pluginXml(id, version));
        return dir;
    }

    private Path pluginDir(Path root, String dirName, String version) throws Exception {
        return pluginDir(root, dirName, version, ourId);
    }

    private String uniqueStamp() {
        String stamp = "test-" + UUID.randomUUID().toString().substring(0, 8);
        usedStamps.add(stamp);
        return stamp;
    }

    @After
    public void cleanQuarantine() {
        Path root;
        try {
            root = PluginCopies.defaultQuarantineRoot();
        } catch (Throwable e) {
            return;
        }
        for (String stamp : usedStamps) {
            try {
                deleteRecursively(root.resolve(stamp));
            } catch (Exception ignored) {
                // 清理失败不影响测试结果
            }
        }
        usedStamps.clear();
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (!Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                    // 同上
                }
            });
        }
    }

    // ------------------------------------------------------------------
    // ① 1 正式 + 2 个点号备份（真机现场）
    // ------------------------------------------------------------------

    @Test
    public void detectsFormalAndDotBackups() throws Exception {
        Path plugins = pluginsRoot();
        Path formal = pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1");
        Path backupBeta1 = pluginDir(plugins, ".backup-mybatis-beta1-20261205", "2026.12.5-beta.1");
        Path backupBeta2 = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2");

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        // 正式目录按「目录名恰为 INSTALL_DIR_NAME」认领
        assertEquals(formal, copies.formal().dir());
        assertEquals("2026.12.7-beta.1", copies.formal().version());
        assertTrue("lib/*.jar 布局应记下携带描述符的 jar", copies.formal().jar() != null);
        // 点号备份必须被认出来（本题关键：平台不跳过点号目录，我们也不能跳）
        assertEquals(List.of(backupBeta1, backupBeta2), copies.others().stream().map(PluginCopy::dir).toList());
        assertEquals(List.of("2026.12.5-beta.1", "2026.12.5-beta.2"),
            copies.others().stream().map(PluginCopy::version).toList());
        assertTrue(copies.others().stream().allMatch(c -> c.jar() != null));
        assertTrue(copies.hasDuplicates());
        assertFalse(copies.formalMissingButOthersPresent());
    }

    // ------------------------------------------------------------------
    // ② 只有备份、无正式目录
    // ------------------------------------------------------------------

    @Test
    public void detectsCopiesWhenFormalDirMissing() throws Exception {
        Path plugins = pluginsRoot();
        Path copy = pluginDir(plugins, "mpvs-copy-20261205", "2026.12.5-beta.2");

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        assertNull("正式目录缺失", copies.formal());
        assertEquals(List.of(copy), copies.others().stream().map(PluginCopy::dir).toList());
        assertTrue(copies.hasDuplicates());
        assertTrue("正式目录缺失但插件仍在跑（真机 13:04/13:16 那种）", copies.formalMissingButOthersPresent());
    }

    // ------------------------------------------------------------------
    // ③ 只有别人家插件（id 不匹配，应忽略）
    // ------------------------------------------------------------------

    @Test
    public void ignoresOtherPlugins() throws Exception {
        Path plugins = pluginsRoot();
        pluginDir(plugins, "some-other-plugin", "1.0.0", "com.example.other");
        // 前缀相似但不等：逐字比较才不误判
        pluginDir(plugins, "mpvs-copy-similar", "2.0.0", ourId + "-extra");

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        assertNull(copies.formal());
        assertTrue("别人家插件不算本插件副本: " + copies.others(), copies.others().isEmpty());
        assertFalse(copies.hasDuplicates());
        assertFalse(copies.formalMissingButOthersPresent());
    }

    /** 目录名恰是正式目录名、但描述符 id 是别人家 → 不算本插件（判据是 id 不是名字）。 */
    @Test
    public void formalDirNameAloneIsNotEnough() throws Exception {
        Path plugins = pluginsRoot();
        pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "1.0.0", "com.example.other");

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        assertNull(copies.formal());
        assertTrue(copies.others().isEmpty());
    }

    // ------------------------------------------------------------------
    // ④ 根级 META-INF/plugin.xml 布局
    // ------------------------------------------------------------------

    @Test
    public void detectsRootLevelDescriptor() throws Exception {
        Path plugins = pluginsRoot();
        Path dir = Files.createDirectories(plugins.resolve("mpvs-flat-20261205").resolve("META-INF"));
        Files.write(dir.resolve("plugin.xml"), pluginXml("2026.11.17").getBytes());

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        assertNull(copies.formal());
        PluginCopy copy = copies.others().get(0);
        assertEquals(1, copies.others().size());
        assertEquals("mpvs-flat-20261205", copy.dir().getFileName().toString());
        assertEquals("2026.11.17", copy.version());
        assertNull("描述符来自目录根，没有携带它的 jar", copy.jar());
    }

    // ------------------------------------------------------------------
    // ⑤ 损坏 zip 跳过不抛
    // ------------------------------------------------------------------

    @Test
    public void skipsCorruptJarWithoutThrowing() throws Exception {
        Path plugins = pluginsRoot();
        Path brokenLib = Files.createDirectories(plugins.resolve("mpvs-broken-20261205").resolve("lib"));
        Files.write(brokenLib.resolve("broken.jar"), new byte[] {0x50, 0x4b, 0x03, 0x04, 0x00, 0x01});
        // 同现场还有一份正常副本：坏 jar 不得中断整次扫描
        pluginDir(plugins, "mpvs-copy-ok-20261205", "2026.12.5-beta.2");

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        assertEquals(
            List.of("mpvs-copy-ok-20261205"),
            copies.others().stream().map(c -> c.dir().getFileName().toString()).toList());
    }

    // ------------------------------------------------------------------
    // ⑥ 隔离：源没了、目标在、plugins 里不再有该 id 副本
    // ------------------------------------------------------------------

    @Test
    public void quarantineMovesCopiesOutOfPluginsDir() throws Exception {
        Path plugins = pluginsRoot();
        Path formal = pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1");
        Path copyA = pluginDir(plugins, "mpvs-copy-a", "2026.12.5-beta.1");
        Path copyB = pluginDir(plugins, "mpvs-copy-b", "2026.12.5-beta.2");
        String stamp = uniqueStamp();
        PluginCopies.Copies before = PluginCopies.detect(plugins);
        assertEquals(2, before.others().size());

        Path root = PluginCopies.quarantine(before.others(), plugins, stamp);

        // 落点根 = <config>/mpvs-quarantine/<stamp>（插件根之外）
        assertEquals(
            PluginCopies.defaultQuarantineRoot().resolve(stamp).toAbsolutePath().normalize(),
            root.toAbsolutePath().normalize());
        assertFalse("落点根不能落在插件目录里",
            root.toAbsolutePath().normalize().startsWith(plugins.toAbsolutePath().normalize()));
        // 源目录已移走，目标目录带原目录名与内容
        assertFalse(Files.exists(copyA));
        assertFalse(Files.exists(copyB));
        assertTrue(Files.isDirectory(root.resolve("mpvs-copy-a").resolve("lib")));
        assertTrue(Files.isDirectory(root.resolve("mpvs-copy-b").resolve("lib")));
        // 正式目录原地不动（只隔离 others）
        assertTrue(Files.isDirectory(formal));
        // 复检：plugins 里不再有该 id 的其他副本
        PluginCopies.Copies after = PluginCopies.detect(plugins);
        assertTrue("隔离后不应再有同 id 副本: " + after.others(), after.others().isEmpty());
        assertEquals(formal, after.formal().dir());
    }

    // ------------------------------------------------------------------
    // ⑦ 越界目录被拒绝
    // ------------------------------------------------------------------

    @Test
    public void quarantineRejectsSourceOutsidePluginsDir() throws Exception {
        Path plugins = pluginsRoot();
        Path outsideDir = Files.createDirectories(tmp.getRoot().toPath().resolve("outside-copy"));
        Path outsideJar = outsideDir.resolve("lib").resolve("x.jar");
        writeJar(outsideJar, pluginXml("2026.12.5-beta.1"));
        PluginCopy rogue = new PluginCopy(outsideDir, outsideJar, "2026.12.5-beta.1");
        String stamp = uniqueStamp();

        try {
            PluginCopies.quarantine(List.of(rogue), plugins, stamp);
            fail("插件根之外的目录必须被拒绝");
        } catch (SecurityException expected) {
            // 期望：越界拒绝
        }

        assertTrue("越界时原目录一个都不能动", Files.isDirectory(outsideDir));
        assertTrue(Files.isRegularFile(outsideJar));
        assertFalse(
            "越界拒绝时不得留下落点根",
            Files.exists(PluginCopies.defaultQuarantineRoot().resolve(stamp)));
    }

    // ------------------------------------------------------------------
    // 干净现场：单份正式副本不算多副本
    // ------------------------------------------------------------------

    @Test
    public void singleFormalCopyHasNoDuplicates() throws Exception {
        Path plugins = pluginsRoot();
        Path formal = pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1");

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        assertEquals(formal, copies.formal().dir());
        assertTrue(copies.others().isEmpty());
        assertFalse(copies.hasDuplicates());
        assertFalse(copies.formalMissingButOthersPresent());
    }

    // ------------------------------------------------------------------
    // 真机形态：描述符本身就超过 64KB（Marketplace 全量描述写在 plugin.xml 里）
    // ------------------------------------------------------------------

    /**
     * 2026-12-08 沙盒真机回归：真实 plugin.xml 实测 <b>114,676 字节</b>，而早期上限是 64KB
     * → readBounded 直接返回 null → 一个副本都认不出来 → 前置门形同不存在（安装仍落到「重启生效」）。
     *
     * <p>本用例把描述符撑到 120KB 复现真机形态：只要 id 在，就必须被认出来。
     * <b>这是本轮真因的回归判据</b>——把 PluginCopies.MAX_DESCRIPTOR_BYTES 改回 64KB 时本用例必红。</p>
     */
    @Test
    public void detectsDescriptorLargerThan64Kb() throws Exception {
        Path plugins = pluginsRoot();
        String big = pluginXml("2026.12.5-beta.1").replace(
            "</idea-plugin>",
            "<description>" + "x".repeat(120 * 1024) + "</description>\n</idea-plugin>");
        assertTrue(
            "夹具描述符必须真的超过 64KB，否则用例失去判别力（实得 " + big.getBytes().length + " B）",
            big.getBytes().length > 64 * 1024);

        Path formal = Files.createDirectories(plugins.resolve(UpdateSource.INSTALL_DIR_NAME));
        writeJar(formal.resolve("lib").resolve("mybatis-plus-sql-visualizer-2026.12.7-beta.1.jar"), big);
        Path backup = Files.createDirectories(plugins.resolve(".backup-mybatis-beta1-20261208"));
        writeJar(backup.resolve("lib").resolve("mybatis-plus-sql-visualizer-2026.12.7-beta.1.jar"), big);

        PluginCopies.Copies copies = PluginCopies.detect(plugins);

        assertEquals(formal, copies.formal().dir());
        assertEquals(List.of(backup), copies.others().stream().map(PluginCopy::dir).toList());
        assertTrue("大描述符现场必须判定为多副本（前置门的触发条件）", copies.hasDuplicates());
    }

    /** 阈值一致性：副本体检与安装包校验读的是同一种文件，上限漂移会把门悄悄关掉（本轮真因）。 */
    @Test
    public void descriptorBoundMatchesInstallValidation() {
        assertEquals(DynamicInstallSupport.MAX_DESCRIPTOR_XML_BYTES, PluginCopies.MAX_DESCRIPTOR_BYTES);
        assertTrue(
            "上限必须容得下真实描述符（2026-12-08 实测 114,676 B）",
            PluginCopies.MAX_DESCRIPTOR_BYTES >= 200 * 1024);
    }
}
