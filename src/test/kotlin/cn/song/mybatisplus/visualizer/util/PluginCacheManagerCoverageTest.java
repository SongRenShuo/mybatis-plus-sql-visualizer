package cn.song.mybatisplus.visualizer.util;

import cn.song.mybatisplus.visualizer.psi.EntityClassFinder;
import cn.song.mybatisplus.visualizer.psi.EntityResolver;
import cn.song.mybatisplus.visualizer.testutil.SandboxHeavyPlatformTestCase;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * PluginCacheManager 统计覆盖测试（设置页缓存信息恒 0 B 修复）：
 *
 * <p>根因（2026-09-04 用户反馈「缓存信息一直是 0B」）：{@code sizeBytes} 只统计 EntityClassFinder
 * <b>反查兜底缓存</b>——该缓存仅在「类名推断快路径未命中」时才填充；真实项目实体命名惯例
 * （{@code XxxEntity} ↔ {@code xxx}）下快路径恒命中，反查缓存恒空 → 展示恒 0 B。
 * 而真正持续积累的两类缓存完全未计入：EntityResolver 解析缓存（T-EntityCache，全局）、
 * SqlPreviewService 的 Wrapper 解析缓存（项目服务）。</p>
 *
 * <ul>
 *   <li>快路径命中：反查缓存恒空 + 解析缓存积累（复现恒 0 B 的场景）</li>
 *   <li>totalSizeBytes / entryCount：修复后的统计口径（反查 + 解析 + Wrapper 预览）</li>
 *   <li>clearAll：清除后全部归零</li>
 * </ul>
 *
 * <p>依赖真实索引（PsiShortNamesCache），使用 Heavy 沙盒基类（冷沙箱 VfsRootAccess 放行，
 * 见 SandboxHeavyPlatformTestCase）。</p>
 */
public class PluginCacheManagerCoverageTest extends SandboxHeavyPlatformTestCase {

    /** 在项目 src 根下创建 Java 源文件（磁盘 + 索引），返回 PsiClass。 */
    private PsiClass addClassFile(String name, String content) {
        return WriteCommandAction.runWriteCommandAction(getProject(), (Computable<PsiClass>) () -> {
            var root = createTestProjectStructure();
            var src = root.findChild("src");
            com.intellij.openapi.vfs.VirtualFile vf;
            try {
                if (src == null) {
                    src = root.createChildDirectory(this, "src");
                }
                vf = src.createChildData(this, name);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            try {
                VfsUtil.saveText(vf, content.stripIndent());
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            PsiFile file = PsiManager.getInstance(getProject()).findFile(vf);
            return PsiTreeUtil.findChildOfType(file, PsiClass.class);
        });
    }

    /**
     * 复现根因：主流命名（DeviceInfoEntity ↔ device_info）走快路径，反查缓存恒空；
     * 但 EntityResolver 解析缓存已积累（find 内 resolve 校验触发）——修复前 totalSizeBytes
     * 只看反查缓存 → 展示恒 0 B。
     */
    @Test
    public void testFastPathHitLeavesReverseLookupEmptyWhileResolverAccumulates() {
        // T-ST-01：前置由本用例自建（清空项目级反查缓存），不依赖「本用例开始时项目还没有反查
        // 缓存条目」这一环境假设——否则同项目更早的用例/类若走过慢路径，断言会为无关原因变红。
        EntityClassFinder.clearReverseLookupCache(getProject());
        addClassFile(
            "DeviceInfoEntity.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.annotation.TableName;

            @TableName("device_info")
            public class DeviceInfoEntity {
                private Long id;
                private String name;
            }
            """);
        assertEquals(1, new EntityClassFinder(getProject()).find("device_info").size());
        assertEquals("快路径命中时反查缓存应为空（恒 0 B 的直接原因）", 0L, PluginCacheManager.sizeBytes(getProject()));
        assertTrue("解析缓存应已积累（修复前未计入统计）", EntityResolver.cacheSize() > 0);
    }

    /** 修复目标：统计口径覆盖解析缓存——主链路使用后 totalSizeBytes/entryCount 必须非零。 */
    @Test
    public void testTotalSizeCoversResolverCacheAfterFastPathFind() {
        addClassFile(
            "DeviceInfoEntity.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.annotation.TableName;

            @TableName("device_info")
            public class DeviceInfoEntity {
                private Long id;
                private String name;
            }
            """);
        assertEquals(1, new EntityClassFinder(getProject()).find("device_info").size());
        assertTrue(
            "totalSizeBytes 应计入解析缓存（修复前主链路恒 0 B）",
            PluginCacheManager.totalSizeBytes(java.util.List.of(getProject())) > 0);
        assertTrue("entryCount 应大于 0", PluginCacheManager.entryCount(java.util.List.of(getProject())) > 0);
    }

    /** 对照：慢路径兜底触发时反查缓存有值（机制本身通，修复前后均应非零）。 */
    @Test
    public void testSlowPathPopulatesReverseLookupSize() {
        addClassFile(
            "RoleRel.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.annotation.TableName;

            @TableName("sys_account_role_rel")
            public class RoleRel {
                private Long id;
            }
            """);
        assertEquals(1, new EntityClassFinder(getProject()).find("sys_account_role_rel").size());
        assertTrue("慢路径触发后 sizeBytes 应非零", PluginCacheManager.sizeBytes(getProject()) > 0);
        assertTrue(
            "慢路径触发后 totalSizeBytes 应非零",
            PluginCacheManager.totalSizeBytes(java.util.List.of(getProject())) > 0);
    }

    /** clearAll 语义：清除后 totalSizeBytes / entryCount 全部归零。 */
    @Test
    public void testClearAllZerosTotalSizeAndEntryCount() {
        addClassFile(
            "DeviceInfoEntity.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.annotation.TableName;

            @TableName("device_info")
            public class DeviceInfoEntity {
                private Long id;
            }
            """);
        assertEquals(1, new EntityClassFinder(getProject()).find("device_info").size());
        assertTrue(PluginCacheManager.totalSizeBytes(java.util.List.of(getProject())) > 0);

        PluginCacheManager.clearAll(getProject());
        assertEquals("清除后 totalSizeBytes 应归零", 0L, PluginCacheManager.totalSizeBytes(java.util.List.of(getProject())));
        assertEquals("清除后 entryCount 应归零", 0, PluginCacheManager.entryCount(java.util.List.of(getProject())));
    }

    /**
     * 清除动作不得实例化项目服务（Wrapper 缓存经 getServiceIfCreated 访问，未创建跳过）。
     *
     * <p>T-ST-01：断言形态为「调用前实例 == 调用后实例」而非「调用后应为 null」——后者断言的是
     * <b>环境</b>（测试项目此刻还没创建过该服务）而非被测行为，任何先创建过该服务的代码路径
     * （同用例前置、同项目更早的用例/类）都会让它红，而 clearAll 什么都没做错。前者语义不变
     * （仍能抓「clearAll 创建了服务」：未创建时是 null == null，已创建时断言未被换成新实例），
     * 但去掉了对环境状态的依赖。</p>
     */
    @Test
    public void testClearAllDoesNotInstantiatePreviewService() {
        SqlPreviewService before = getProject().getServiceIfCreated(SqlPreviewService.class);
        PluginCacheManager.clearAll(getProject());
        assertSame(
            "clearAll 不得触发 SqlPreviewService 实例化",
            before,
            getProject().getServiceIfCreated(SqlPreviewService.class));
    }
}
