package cn.song.mybatisplus.visualizer.testutil;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 冷沙盒 Heavy 测试基类（T-VfsRoot）——k2j 端口（自 master SandboxHeavyPlatformTestCase.kt）。
 *
 * <p>背景：{@code HeavyPlatformTestCase.setUp()} 内部即触发首次索引扫描；扫描会读到
 * {@code .intellijPlatform/sandbox/.../plugins-test/<plugin>/lib/<plugin>.jar}，
 * 被测试态 VFS 根白名单拦下 → 扫描任务失败 → {@code IndexingTestUtil.waitUntilIndexesAreReady}
 * 永不就绪（{@code Indexing timeout}）。</p>
 *
 * <p>关键：放行必须早于 {@code super.setUp()}。本基类在调用父类 setUp 之前完成
 * {@link VfsRootAccess#allowRootAccess}，子类再 {@code super.setUp()} 时已生效。</p>
 *
 * <p>覆盖根：{@code PathManager.getPluginsPath()} / {@code idea.plugins.path} / 沙盒版本目录
 * （{@code idea.config.path} 的父目录）/ 从 {@code user.dir} 上溯到的 {@code .intellijPlatform/sandbox}。</p>
 *
 * <p>已实测：{@code MapParamsDemoPipelineTest} 冷沙盒首跑 {@code tests=3 skipped=0 failures=0}（10.2s）。</p>
 */
public abstract class SandboxHeavyPlatformTestCase extends HeavyPlatformTestCase {

    /** 放行 VFS 根的 Disposable；测试进程内长存，不随单个用例释放。 */
    private final Disposable sandboxVfsRootsDisposable = Disposer.newDisposable();

    @Override
    protected void setUp() throws Exception {
        allowSandboxPluginRoots();
        super.setUp();
    }

    private void allowSandboxPluginRoots() {
        List<String> roots = new ArrayList<>();
        try {
            String pluginsPath = PathManager.getPluginsPath();
            if (pluginsPath != null && !pluginsPath.isBlank()) {
                roots.add(pluginsPath);
            }
        } catch (Exception ignored) {
            // 未初始化 PathManager 时跳过该根
        }
        String pluginsProp = System.getProperty("idea.plugins.path");
        if (pluginsProp != null && !pluginsProp.isBlank()) {
            roots.add(pluginsProp);
        }
        try {
            String configPath = PathManager.getConfigPath();
            if (configPath != null && !configPath.isBlank()) {
                File parent = new File(configPath).getParentFile();
                if (parent != null) {
                    roots.add(parent.getAbsolutePath());
                }
            }
        } catch (Exception ignored) {
            // 同上
        }
        String configProp = System.getProperty("idea.config.path");
        if (configProp != null && !configProp.isBlank()) {
            File parent = new File(configProp).getParentFile();
            if (parent != null) {
                roots.add(parent.getAbsolutePath());
            }
        }
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        while (dir != null) {
            File sandbox = new File(dir, ".intellijPlatform/sandbox");
            if (sandbox.isDirectory()) {
                roots.add(sandbox.getAbsolutePath());
            }
            dir = dir.getParentFile();
        }
        if (roots.isEmpty()) {
            return;
        }
        try {
            VfsRootAccess.allowRootAccess(sandboxVfsRootsDisposable, roots.toArray(new String[0]));
        } catch (Exception ignored) {
            // 放行失败不阻断 setUp（与 master runCatching 口径一致）
        }
    }
}
