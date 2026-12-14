package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * 安装前置门单测（T-MultiCopy T2，计划 §四/§五 A1）。
 *
 * <p>被测入口是 {@link DynamicInstallSupport} copiesGate——两条安装路径（动态热替换 install 与
 * 回退重启脚本 PlatformPluginInstaller.installRestartScript）共用的<b>同一个</b>判据，本身只吃参数注入
 * 的临时插件根、不触平台 API、不调度任何启动脚本，故可直接单测。</p>
 *
 * <p>现场造法照真机（计划 §2.3/§十）：{@code plugins/} 下除正式目录外还有携带同一 {@code <id>} 的
 * {@code .backup-*} 目录，263 平台扫目录时<b>没有点号过滤</b>，于是这些副本照样被加载——
 * 它们必须在安装被放行前先被拦下。</p>
 *
 * <p>T4 之后门的行为分两段：命中副本先<b>自动隔离</b>（copiesQuarantiner），移得动就放行让安装继续
 * （不再要求用户点「隔离并重试」），移不动才返回 BlockedByCopies。用例里默认把接缝换成「抛异常」＝
 * 模拟副本被占用，所以「应拦」用例断言的正是<b>回退路径</b>；{@link #autoQuarantinesThenAllowsInstall}
 * 用假接缝断言自动路径。</p>
 *
 * <p>反向验证纪律（计划 §六 Rv2 口径）：把 copiesGate 改成恒返回 null 后，
 * {@link #blocksFormalPlusTwoDotCopies} / {@link #blocksDotCopiesWithoutFormalDir} 两条「应拦」用例会红；
 * 把自动隔离那段删掉（直接返回 BlockedByCopies）后，{@link #autoQuarantinesThenAllowsInstall} 会红。</p>
 */
public class PluginCopiesGateTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final String ourId = UpdateSource.PLUGIN_ID;

    /** 用例跑完把接缝还原成生产实现，免得污染同 JVM 的其他用例。 */
    private DynamicInstallSupport.CopiesQuarantiner productionQuarantiner;

    @Before
    public void stubQuarantineAsLocked() {
        // 默认模拟「副本被占用、移不动」：这样既不会让用例往真实配置目录写盘，
        // 也让所有「应拦」用例稳定走回退路径。这里借反射读私有 seam 的默认实现不可行，
        // 直接用「先把接缝换成抛异常」：restore 时再换回一次真实实现（见 restoreQuarantiner）。
        DynamicInstallSupport.setCopiesQuarantiner((others, pluginsDir) -> {
            throw new IOException("用例内不移动目录");
        });
    }

    @After
    public void restoreQuarantiner() {
        // 生产实现即 PluginCopies::quarantine（与字段初始化一致）
        DynamicInstallSupport.setCopiesQuarantiner(PluginCopies::quarantine);
    }

    /** 每个用例独立的临时插件根。 */
    private Path pluginsRoot() throws Exception {
        return Files.createDirectories(tmp.getRoot().toPath().resolve("plugins"));
    }

    // ------------------------------------------------------------------
    // 夹具（与 PluginCopiesTest 同形：真实 plugin.xml + lib/*.jar 布局）
    // ------------------------------------------------------------------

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
        }
    }

    /** 标准安装形态：{@code <dir>/lib/x.jar}，描述符在 jar 内。返回插件目录。 */
    private Path pluginDir(Path root, String dirName, String version, String id) throws Exception {
        Path dir = Files.createDirectories(root.resolve(dirName));
        writeJar(dir.resolve("lib").resolve("x.jar"), pluginXml(id, version));
        return dir;
    }

    private Path pluginDir(Path root, String dirName, String version) throws Exception {
        return pluginDir(root, dirName, version, ourId);
    }

    // ------------------------------------------------------------------
    // ① 正式目录 + 两个点号副本（真机现场）→ 必须拦
    // ------------------------------------------------------------------

    @Test
    public void blocksFormalPlusTwoDotCopies() throws Exception {
        Path plugins = pluginsRoot();
        pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1");
        Path backupBeta1 = pluginDir(plugins, ".backup-mybatis-beta1-20261205", "2026.12.5-beta.1");
        Path backupBeta2 = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2");

        PluginUpdateRunner.InstallResult.BlockedByCopies blocked = DynamicInstallSupport.copiesGate(plugins);

        assertNotNull("正式目录 + 点号副本必须被前置门拦下（平台卸载只排一份描述符）", blocked);
        // 正式目录不在清单里——只报需要隔离的副本
        assertEquals(List.of(backupBeta1.toString(), backupBeta2.toString()), blocked.dirs());
    }

    // ------------------------------------------------------------------
    // ② 只有正式目录 → 放行
    // ------------------------------------------------------------------

    @Test
    public void allowsFormalDirAlone() throws Exception {
        pluginDir(pluginsRoot(), UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1");

        assertNull("单份正式安装是正常现场，门必须放行", DynamicInstallSupport.copiesGate(pluginsRoot()));
    }

    // ------------------------------------------------------------------
    // ③ 只有点号副本、无正式目录 → 必须拦（重启只会把副本装回来）
    // ------------------------------------------------------------------

    @Test
    public void blocksDotCopiesWithoutFormalDir() throws Exception {
        Path plugins = pluginsRoot();
        Path copy = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2");

        PluginUpdateRunner.InstallResult.BlockedByCopies blocked = DynamicInstallSupport.copiesGate(plugins);

        assertNotNull("正式目录缺失但副本还在跑 = formalMissingButOthersPresent，必须拦", blocked);
        assertEquals(List.of(copy.toString()), blocked.dirs());
    }

    // ------------------------------------------------------------------
    // ④ 只有别人家插件 → 放行
    // ------------------------------------------------------------------

    @Test
    public void allowsOtherPluginsOnly() throws Exception {
        Path plugins = pluginsRoot();
        pluginDir(plugins, "some-other-plugin", "1.0.0", "com.example.other");
        // 前缀相似但 id 不等：逐字比较才不误判（判据是描述符 id，不是目录名）
        pluginDir(plugins, "mpvs-copy-similar", "2.0.0", ourId + "-extra");

        assertNull("别人家插件不算本插件副本", DynamicInstallSupport.copiesGate(plugins));
    }

    // ------------------------------------------------------------------
    // ⑤ 不可读 / 损坏 zip → 放行且不抛（门不能把正常安装搞挂）
    // ------------------------------------------------------------------

    @Test
    public void corruptOrUnreadableDirDoesNotBlockOrThrow() throws Exception {
        Path plugins = pluginsRoot();
        // 损坏 zip：看似本插件目录，但 jar 内容不是 zip
        Path brokenLib = Files.createDirectories(plugins.resolve(".backup-broken-20261205").resolve("lib"));
        Files.write(brokenLib.resolve("x.jar"), new byte[] {0x50, 0x4b, 0x03, 0x04, 0x00, 0x01});
        // 描述符不可读（目录冒充 plugin.xml）
        Path weird = Files.createDirectories(plugins.resolve(".backup-weird-20261205").resolve("META-INF"));
        Files.createDirectories(weird.resolve("plugin.xml"));

        PluginUpdateRunner.InstallResult.BlockedByCopies blocked = null;
        try {
            blocked = DynamicInstallSupport.copiesGate(plugins);
        } catch (Throwable e) {
            throw new AssertionError("体检异常必须收敛成不阻断，不得抛出: " + e, e);
        }
        assertNull("认不出本插件副本 ⇒ 回落既有安装行为", blocked);
    }

    /** 接缝独立于调用方：插件根整个不存在（首次安装/沙盒）时同样不抛、不拦。 */
    @Test
    public void missingPluginsRootDoesNotBlockOrThrow() {
        Path absent = tmp.getRoot().toPath().resolve("no-such-plugins-root");

        PluginUpdateRunner.InstallResult.BlockedByCopies blocked = null;
        try {
            blocked = DynamicInstallSupport.copiesGate(absent);
        } catch (Throwable e) {
            throw new AssertionError("插件根不存在时不得抛出: " + e, e);
        }
        assertNull(blocked);
    }

    // ------------------------------------------------------------------
    // ⑥ T4 自动隔离：移得动就直接放行，不让用户再点一次「隔离并重试」
    // ------------------------------------------------------------------

    @Test
    public void autoQuarantinesThenAllowsInstall() throws Exception {
        Path plugins = pluginsRoot();
        pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1");
        Path backup = pluginDir(plugins, ".backup-mybatis-beta1-20261208", "2026.12.7-beta.1");

        List<String> moved = new ArrayList<>();
        DynamicInstallSupport.setCopiesQuarantiner((others, pluginsDir) -> {
            for (PluginCopy other : others) {
                moved.add(other.dir().toString());
            }
            return tmp.getRoot().toPath().resolve("quarantine/20261208-171139");
        });

        PluginUpdateRunner.InstallResult.BlockedByCopies blocked = DynamicInstallSupport.copiesGate(plugins);

        assertNull("自动隔离成功就该直接放行安装，不该再拦", blocked);
        assertEquals("自动隔离必须把副本清单整份交给隔离动作，不得漏项", List.of(backup.toString()), moved);
    }

    /** 只有副本、正式目录缺失时同样自动隔离后放行（否则重启只会把副本装回来）。 */
    @Test
    public void autoQuarantinesWhenFormalDirMissing() throws Exception {
        Path plugins = pluginsRoot();
        Path copy = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2");

        List<String> moved = new ArrayList<>();
        DynamicInstallSupport.setCopiesQuarantiner((others, pluginsDir) -> {
            for (PluginCopy other : others) {
                moved.add(other.dir().toString());
            }
            return tmp.getRoot().toPath().resolve("quarantine/20261208-171200");
        });

        assertNull(DynamicInstallSupport.copiesGate(plugins));
        assertEquals(List.of(copy.toString()), moved);
    }

    /** 单份正式安装不该触发隔离动作（别为正常现场白建隔离目录）。 */
    @Test
    public void normalInstallNeverCallsQuarantiner() throws Exception {
        pluginDir(pluginsRoot(), UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1");

        boolean[] called = {false};
        DynamicInstallSupport.setCopiesQuarantiner((others, pluginsDir) -> {
            called[0] = true;
            return tmp.getRoot().toPath();
        });

        assertNull(DynamicInstallSupport.copiesGate(pluginsRoot()));
        assertTrue("正常现场不该调用隔离动作", !called[0]);
    }
}
