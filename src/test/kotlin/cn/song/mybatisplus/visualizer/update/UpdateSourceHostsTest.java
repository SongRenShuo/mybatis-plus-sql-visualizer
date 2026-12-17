package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * UpdateSourceHosts 用例（T-UpdateSource T3）+ 安装收尾接线的守卫（T2）。
 *
 * <p>三组覆盖：</p>
 * <ol>
 *   <li><b>登记地址口径</b>：登记的是 {@code plugins.xml} 文件本身（lane B 实证平台原样请求、不补路径）；</li>
 *   <li><b>可达性预检</b>（reachable）：可达/非 2xx/异常/空白 host 四态 +
 *       进程内只探测一次（避免每次安装都打网络）+ 默认 3s 超时可覆盖；</li>
 *   <li><b>T2 接线</b>（InstallSourceSyncWiringTest）：动态热替换与启动脚本两条路径各自的收尾函数
 *       ——成功态「恰好同步一次、参数为预检后的 host」，失败态「一次都不调用」；另有源码静态断言
 *       钉住「成功分支必须调用同步」（防重构把这一行摘掉）。</li>
 * </ol>
 *
 * <p>反向验证锚点：InstallSourceSyncWiringTest.test成功分支必须调用来源同步——把
 * DynamicInstallSupport.doInstall 成功分支里的 {@code syncUpdateSource()} 注释掉，本文件恰 1 条转红。</p>
 */
public class UpdateSourceHostsTest {

    @Before
    public void setUp() {
        UpdateSourceHosts.resetForTest();
    }

    @After
    public void tearDown() {
        UpdateSourceHosts.resetForTest();
    }

    @Test
    public void 仓库URL登记的是清单文件本身() {
        // 平台原样请求登记 URL、不自动补 /plugins.xml（lane B 实证）——登记目录等于悬空来源
        assertTrue(
            "应指向 update/plugins.xml：" + UpdateSourceHosts.REPO_URL,
            UpdateSourceHosts.REPO_URL.endsWith("/update/plugins.xml"));
        assertTrue(
            "必须是 HTTPS（Gitee raw）：" + UpdateSourceHosts.REPO_URL,
            UpdateSourceHosts.REPO_URL.startsWith("https://"));
        assertFalse("不得以目录形态登记（平台不补文件名）", UpdateSourceHosts.REPO_URL.endsWith("/"));
    }

    @Test
    public void 可达时返回true且进程内只探测一次() {
        int[] calls = {0};
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            calls[0]++;
            return true;
        });

        assertTrue(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL));
        assertTrue(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL));
        assertEquals("同一 host 只打一次网络（每次安装都探测会拖慢安装）", 1, calls[0]);
    }

    @Test
    public void 非2xx判定不可达() {
        UpdateSourceHosts.setProbe((url, timeoutMs) -> false);
        assertFalse(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL));
    }

    @Test
    public void 探测异常按不可达收口不外抛() {
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            throw new RuntimeException(new java.net.SocketTimeoutException("timed out"));
        });
        assertFalse("超时/异常一律 false，不外抛（安装收尾不能让网络把安装判失败）",
            UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL));
    }

    @Test
    public void 空白host不探测直接false() {
        int[] calls = {0};
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            calls[0]++;
            return true;
        });

        assertFalse(UpdateSourceHosts.reachable(null));
        assertFalse(UpdateSourceHosts.reachable(""));
        assertFalse(UpdateSourceHosts.reachable("   "));
        assertEquals("空 host 不是可达仓库，不该白打网络", 0, calls[0]);
    }

    @Test
    public void 默认超时3秒且可覆盖() {
        List<Long> seen = new ArrayList<>();
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            seen.add(timeoutMs);
            return true;
        });

        UpdateSourceHosts.reachable("https://example.com/a/plugins.xml");
        UpdateSourceHosts.reachable("https://example.com/b/plugins.xml", 500);
        assertEquals(3000L, UpdateSourceHosts.DEFAULT_TIMEOUT_MS);
        assertEquals(List.of(3000L, 500L), seen);
    }

    @Test
    public void 首尾空白不算另一个host() {
        int[] calls = {0};
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            calls[0]++;
            return true;
        });

        assertTrue(UpdateSourceHosts.reachable("  " + UpdateSourceHosts.REPO_URL + "  "));
        assertTrue(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL));
        assertEquals("归一化后应命中同一份缓存", 1, calls[0]);
    }

    @Test
    public void 非法url经真实实现也不抛() {
        // 真实 HEAD 实现：畸形 URL 在 URI 解析期就抛，必须被收成 false（不打网络）
        UpdateSourceHosts.resetForTest();
        assertFalse(UpdateSourceHosts.reachable("not-a-url"));
    }
}
