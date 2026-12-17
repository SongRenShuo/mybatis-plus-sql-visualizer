package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * T2 安装收尾接线守卫：两条安装成功路径的来源同步（DynamicInstallSupport / PlatformPluginInstaller）。
 *
 * <p>成功态走<b>收尾函数</b>直接驱动（动态热替换与启动脚本的成功分支都要求真实平台服务/可解压的发行包，
 * 单测打不到）；失败态走真实 {@link DynamicInstallSupport#install} /
 * {@link PlatformPluginInstaller#installRestartScript}（坏包/不存在的包）——「一次都不调用」由此断言；
 * 「成功分支确实调用了收尾函数」由源码静态断言兜住（成功分支不可达，
 * 否则「接线被摘掉」这条回归在单测里看不见）。</p>
 *
 * <p>T-ChannelBridge T2 之后这里盯的是<b>新语义</b>：默认策略（{@code marketplace}）下入参是 {@code null}
 * （= decideHost 的 Marketplace 语义）且<b>一次网络都不打</b>；只有显式 {@code custom} 策略才走可达性预检，
 * 行为与改动前逐字一致（回滚档）。</p>
 */
public class InstallSourceSyncWiringTest extends BasePlatformTestCase {

    private DynamicInstallSupport.SyncHook savedDynamicHook;
    private DynamicInstallSupport.SyncHook savedRestartHook;
    private String savedPolicyProperty;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        // 生产 seam 是包内私有 volatile 字段——Java 侧经 setter 前先以「读取默认」无法直接取；
        // 统一在 restore 时设回生产实现（与字段初始化一致），等价于 Kotlin 版保存/还原。
        savedDynamicHook = null;
        savedRestartHook = null;
        savedPolicyProperty = System.getProperty(UpdateSourcePolicy.POLICY_PROPERTY);
        System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY);
        UpdateSourceHosts.resetForTest();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            // 生产实现（与 Kotlin 版 savedHook 语义等价：还原成默认接线）
            DynamicInstallSupport.setSyncHook(PluginUpdateSourceSync::apply);
            PlatformPluginInstaller.setSyncHook(PluginUpdateSourceSync::apply);
            if (savedPolicyProperty == null) {
                System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY);
            } else {
                System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, savedPolicyProperty);
            }
            UpdateSourceHosts.resetForTest();
        } finally {
            super.tearDown();
        }
    }

    /** 记录注入 hook 的入参（null = Marketplace 语义 → decideHost(null)）。 */
    private static DynamicInstallSupport.SyncHook recordingHook(List<String> seen) {
        return host -> {
            seen.add(host);
            return new PluginUpdateSourceSync.Outcome.Applied(
                host != null ? host : PluginUpdateSourceSync.MARKETPLACE_HOST);
        };
    }

    // ---------- 成功态：默认策略写 Marketplace，且不探测网络 ----------

    @Test
    public void test动态安装收尾_默认策略写Marketplace且不探测网络() {
        int[] probes = {0};
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            probes[0]++;
            return true;
        });
        List<String> seen = new ArrayList<>();
        DynamicInstallSupport.setSyncHook(recordingHook(seen));

        PluginUpdateSourceSync.Outcome outcome = DynamicInstallSupport.syncUpdateSource();

        assertEquals("默认策略必须写 Marketplace（null = decideHost 的 Marketplace 语义）",
            List.of((String) null), seen);
        assertEquals("默认路径不得发任何网络请求（旧实现每次安装都 HEAD 一次 Gitee）", 0, probes[0]);
        assertEquals(
            new PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            outcome);
    }

    @Test
    public void test重启脚本收尾_默认策略写Marketplace且不探测网络() {
        int[] probes = {0};
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            probes[0]++;
            return true;
        });
        List<String> seen = new ArrayList<>();
        PlatformPluginInstaller.setSyncHook(recordingHook(seen));

        PluginUpdateSourceSync.Outcome outcome = PlatformPluginInstaller.syncUpdateSource();

        assertEquals(List.of((String) null), seen);
        assertEquals(0, probes[0]);
        assertEquals(new PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), outcome);
    }

    // ---------- 回滚档（custom）：行为与改动前逐字一致 ----------

    @Test
    public void test动态安装收尾_custom策略可达时写自定义仓库host() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM);
        UpdateSourceHosts.setProbe((url, timeoutMs) -> true);
        List<String> seen = new ArrayList<>();
        DynamicInstallSupport.setSyncHook(recordingHook(seen));

        assertEquals(new PluginUpdateSourceSync.Outcome.Applied(UpdateSourceHosts.REPO_URL),
            DynamicInstallSupport.syncUpdateSource());
        assertEquals("custom 档参数仍是预检通过的仓库地址", List.of(UpdateSourceHosts.REPO_URL), seen);
    }

    @Test
    public void test动态安装收尾_custom策略不可达时回落Marketplace() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM);
        UpdateSourceHosts.setProbe((url, timeoutMs) -> false);
        List<String> seen = new ArrayList<>();
        DynamicInstallSupport.setSyncHook(recordingHook(seen));

        assertEquals(
            new PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            DynamicInstallSupport.syncUpdateSource());
        assertEquals("不可达必须回落 Marketplace（decideHost(null) 语义）", List.of((String) null), seen);
    }

    @Test
    public void test重启脚本收尾_custom策略可达时写自定义仓库host() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM);
        UpdateSourceHosts.setProbe((url, timeoutMs) -> true);
        List<String> seen = new ArrayList<>();
        PlatformPluginInstaller.setSyncHook(recordingHook(seen));

        assertEquals(new PluginUpdateSourceSync.Outcome.Applied(UpdateSourceHosts.REPO_URL),
            PlatformPluginInstaller.syncUpdateSource());
        assertEquals(List.of(UpdateSourceHosts.REPO_URL), seen);
    }

    @Test
    public void test重启脚本收尾_custom策略不可达时回落Marketplace() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM);
        UpdateSourceHosts.setProbe((url, timeoutMs) -> false);
        List<String> seen = new ArrayList<>();
        PlatformPluginInstaller.setSyncHook(recordingHook(seen));

        assertEquals(
            new PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PlatformPluginInstaller.syncUpdateSource());
        assertEquals(List.of((String) null), seen);
    }

    // ---------- 收尾同步不得影响安装返回值 ----------

    @Test
    public void test同步抛异常也不改变安装收尾返回值() {
        DynamicInstallSupport.setSyncHook(host -> {
            throw new IllegalStateException("sync boom");
        });

        PluginUpdateSourceSync.Outcome outcome = DynamicInstallSupport.syncUpdateSource();

        assertTrue("hook 抛异常应收成 Failed（不外抛）: " + outcome,
            outcome instanceof PluginUpdateSourceSync.Outcome.Failed);
        assertEquals("sync boom", ((PluginUpdateSourceSync.Outcome.Failed) outcome).reason());
    }

    // ---------- 失败态：一次都不调用 ----------

    @Test
    public void test动态安装失败路径不同步来源() throws Exception {
        List<String> seen = new ArrayList<>();
        DynamicInstallSupport.setSyncHook(recordingHook(seen));
        UpdateSourceHosts.setProbe((url, timeoutMs) -> true);

        java.nio.file.Path dir = Files.createTempDirectory("mpvs-wiring-");
        try {
            // 不存在的包：zip 校验失败 → 回退启动脚本 → 持久化也失败（两段失败路径都不许写来源）
            PluginUpdateRunner.InstallResult result =
                DynamicInstallSupport.install(dir.resolve("not-a-zip.zip"));
            assertTrue("坏包必须判失败（回退链也失败）: " + result,
                result instanceof PluginUpdateRunner.InstallResult.Failed);
            assertTrue("安装失败不得写来源记账: " + seen, seen.isEmpty());
        } finally {
            dir.toFile().deleteRecursively();
        }
    }

    @Test
    public void test启动脚本失败路径不同步来源() throws Exception {
        List<String> seen = new ArrayList<>();
        PlatformPluginInstaller.setSyncHook(recordingHook(seen));
        UpdateSourceHosts.setProbe((url, timeoutMs) -> true);

        java.nio.file.Path dir = Files.createTempDirectory("mpvs-wiring-");
        try {
            // 下载包不存在 → 持久化步骤抛错 → Failed（失败态必须在调度命令之前返回，故不会写来源）
            PluginUpdateRunner.InstallResult result =
                PlatformPluginInstaller.installRestartScript(dir.resolve("ghost.zip"));
            assertTrue("包不存在必须判失败: " + result,
                result instanceof PluginUpdateRunner.InstallResult.Failed);
            assertTrue("安装失败不得写来源记账: " + seen, seen.isEmpty());
        } finally {
            dir.toFile().deleteRecursively();
        }
    }

    // ---------- 源码静态断言：成功分支必须调用同步（反转验证锚点） ----------

    @Test
    public void test成功分支必须调用来源同步() throws Exception {
        assertSuccessBranchSyncs(
            "src/main/java/cn/song/mybatisplus/visualizer/update/DynamicInstallSupport.java",
            "dynamic install succeeded",
            "PluginUpdateRunner.InstallResult.InstalledDynamic",
            "动态热替换成功分支");
        assertSuccessBranchSyncs(
            "src/main/java/cn/song/mybatisplus/visualizer/update/PlatformPluginInstaller.java",
            "commands scheduled successfully",
            // 锚点必须带全限定：日志那行文本里也含 InstalledRestartRequired，只按短名会把区域截在日志行内
            "PluginUpdateRunner.InstallResult.InstalledRestartRequired",
            "启动脚本调度成功分支");
    }

    /** 断言 from 锚点到其后的 to 锚点之间存在 {@code syncUpdateSource()} 调用（成功分支收尾）。 */
    private static void assertSuccessBranchSyncs(String relativePath, String from, String to, String label)
        throws Exception {
        String source = stripComments(repoRoot().toPath().resolve(relativePath).toFile().readText());
        int start = source.indexOf(from);
        assertTrue(label + "：源码里找不到锚点「" + from + "」", start >= 0);
        int end = source.indexOf(to, start + from.length());
        assertTrue(label + "：锚点「" + from + "」之后找不到「" + to + "」", end > start);
        assertTrue(
            label + "：成功分支必须调用 syncUpdateSource()（T-UpdateSource T2 接线被摘掉？）",
            source.substring(start, end).contains("syncUpdateSource()"));
    }

    /**
     * 剥注释（块注释替等量空白、行注释整段切掉）：注释里出现 {@code syncUpdateSource()} 不算接线——
     * 否则「注释掉这行」就能把本守卫骗绿（T-Fix-SettingsScope 的同型假绿形态）。
     */
    private static String stripComments(String source) {
        // 块注释替等量空白（换行保留，行号结构不变）；行注释整段切掉：
        // 注释里出现 `syncUpdateSource()` 不算接线，否则「注释掉这行」就能把守卫骗绿。
        java.util.regex.Matcher block = java.util.regex.Pattern.compile("(?s)/\\*.*?\\*/").matcher(source);
        StringBuilder sb = new StringBuilder();
        while (block.find()) {
            String kept = block.group().replaceAll("[^\\n]", " ");
            block.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(kept));
        }
        block.appendTail(sb);
        String noBlock = sb.toString();
        StringBuilder out = new StringBuilder();
        for (String line : noBlock.split("\n", -1)) {
            int idx = line.indexOf("//");
            out.append(idx >= 0 ? line.substring(0, idx) : line).append('\n');
        }
        return out.toString();
    }

    /** 从 user.dir 逐级上溯定位仓库根（本仓守卫惯例，见 BundleParityGuardTest）。 */
    private static java.io.File repoRoot() {
        java.io.File dir = new java.io.File(System.getProperty("user.dir")).getAbsoluteFile();
        for (int i = 0; i < 6; i++) {
            if (new java.io.File(dir, "src/main/java").isDirectory()
                || new java.io.File(dir, "src/main/kotlin").isDirectory()) {
                return dir;
            }
            java.io.File parent = dir.getParentFile();
            if (parent == null) {
                break;
            }
            dir = parent;
        }
        throw new IllegalStateException(
            "未定位到仓库根（src/main 不存在于 user.dir 及上层）: " + System.getProperty("user.dir"));
    }
}
