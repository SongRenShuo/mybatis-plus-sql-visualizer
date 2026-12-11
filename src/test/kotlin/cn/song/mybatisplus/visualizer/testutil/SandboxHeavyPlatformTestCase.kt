package cn.song.mybatisplus.visualizer.testutil

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.HeavyPlatformTestCase
import java.io.File

/**
 * 冷沙盒 Heavy 测试基类（T-VfsRoot）。
 *
 * 背景：`HeavyPlatformTestCase.setUp()` 内部即触发首次索引扫描；扫描会读到
 * `.intellijPlatform/sandbox/.../plugins-test/<plugin>/lib/<plugin>.jar`，
 * 被测试态 VFS 根白名单拦下 → 扫描任务失败 → `IndexingTestUtil.waitUntilIndexesAreReady`
 * 永不就绪（`Indexing timeout`）。
 *
 * 关键：放行必须早于 `super.setUp()`。本基类在调用父类 setUp 之前完成
 * [VfsRootAccess.allowRootAccess]，子类再 `super.setUp()` 时已生效。
 *
 * 覆盖根：`PathManager.getPluginsPath()` / `idea.plugins.path` / 沙盒版本目录
 * （`idea.config.path` 的父目录）/ 从 `user.dir` 上溯到的 `.intellijPlatform/sandbox`。
 *
 * 已实测：`MapParamsDemoPipelineTest` 冷沙盒首跑 `tests=3 skipped=0 failures=0`（10.2s）。
 */
abstract class SandboxHeavyPlatformTestCase : HeavyPlatformTestCase() {

    /** 放行 VFS 根的 Disposable；测试进程内长存，不随单个用例释放。 */
    private val sandboxVfsRootsDisposable: Disposable = Disposable { }

    override fun setUp() {
        allowSandboxPluginRoots()
        super.setUp()
    }

    private fun allowSandboxPluginRoots() {
        val roots = buildList {
            runCatching { PathManager.getPluginsPath() }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
            System.getProperty("idea.plugins.path")?.takeIf { it.isNotBlank() }?.let(::add)
            runCatching { PathManager.getConfigPath() }.getOrNull()?.takeIf { it.isNotBlank() }
                ?.let { add(File(it).parent) }
            System.getProperty("idea.config.path")?.takeIf { it.isNotBlank() }?.let { add(File(it).parent) }
            var dir: File? = runCatching { File(System.getProperty("user.dir") ?: ".").absoluteFile }.getOrNull()
            while (dir != null) {
                File(dir, ".intellijPlatform/sandbox").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
                dir = dir.parentFile
            }
        }
        if (roots.isEmpty()) return
        runCatching { VfsRootAccess.allowRootAccess(sandboxVfsRootsDisposable, *roots.toTypedArray()) }
    }
}
