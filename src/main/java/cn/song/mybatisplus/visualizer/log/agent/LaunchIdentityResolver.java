// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/agent/LaunchIdentityResolver.kt 移植
package cn.song.mybatisplus.visualizer.log.agent;

import cn.song.mybatisplus.visualizer.util.FatalErrors;
import cn.song.mybatisplus.visualizer.util.ReadActionCompatKt;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.search.GlobalSearchScope;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * T-LogLaunchIdentity：启动身份采集侧的<b>平台依赖</b>收口——两条派生能力集中在此，供三条采集来源复用：
 *
 * <ol>
 *   <li><b>主类 FQN → 模块名</b>（S3 attach 命令行兜底/backfill 场景）：{@code JavaPsiFacade.findClass} +
 *       {@link ModuleUtilCore#findModuleForPsiElement}，按 FQN 缓存（含负缓存）。PSI 查找<b>必须</b>在后台线程 +
 *       ReadAction 内进行（T-PCP-03 线程协议），只在 attach 时做一次，绝不进渲染路径；主类不在工程
 *       源码（jar 启动/依赖内）→ 模块 null，主类仍保留（显示侧如实只显示已知的一半）。</li>
 *   <li><b>run profile → 模块名 + 主类</b>（S2 {@code processStarted} 的 {@code ExecutionEnvironment.getRunProfile()}）：
 *       {@code execution} API 域不在编译 classpath，全走反射（与
 *       {@code RunConfigurationProcessListener.isModuleBasedLaunch} 同一反射面）；方法名/形态漂移一律降级 null，不抛。</li>
 * </ol>
 *
 * <p>反射全链 try/catch + {@link FatalErrors#isFatal} 透传（master 侧 {@code runCatching}）；任何失败只降级（零劣化）。
 *
 * <p>Kotlin {@code object LaunchIdentityResolver} 的 Java 承载：全静态（成员本就无实例态）。
 */
public final class LaunchIdentityResolver {

    private LaunchIdentityResolver() {
    }

    /** 模块反查缓存（含负缓存 {@code Optional.empty}）。挂 Project user data——随 project 回收，无跨项目残留。 */
    private static final Key<ConcurrentHashMap<String, Optional<String>>> MODULE_CACHE_KEY = Key.create(
            "cn.song.mybatisplus.visualizer.log.agent.launchModuleCache");

    /**
     * 主类 FQN → 所在模块名（S3 / attach 兜底）。空白 FQN / PSI 不可用 / 主类不在工程内 → null。
     * 结果按 FQN 缓存（同一次运行的 attach 只查一次）。
     */
    @Nullable
    public static String resolveModuleName(@NotNull Project project, @Nullable String mainClassFqn) {
        String fqn = LaunchIdentityKt.cleanLaunchIdentityPart(mainClassFqn);
        if (fqn == null) return null;
        ConcurrentHashMap<String, Optional<String>> cache = moduleCache(project);
        if (cache == null) return findModuleName(project, fqn);
        return cache.computeIfAbsent(fqn, k -> Optional.ofNullable(findModuleName(project, k))).orElse(null);
    }

    /** 清空本项目模块反查缓存（测试用；生产无调用点——缓存生命周期随 project）。 */
    public static void clearModuleCache(@NotNull Project project) {
        try {
            ConcurrentHashMap<String, Optional<String>> cache = project.getUserData(MODULE_CACHE_KEY);
            if (cache != null) cache.clear();
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            // 降级：清缓存失败不影响任何判定
        }
    }

    @Nullable
    private static ConcurrentHashMap<String, Optional<String>> moduleCache(@NotNull Project project) {
        try {
            if (project.isDisposed()) return null;
            ConcurrentHashMap<String, Optional<String>> existing = project.getUserData(MODULE_CACHE_KEY);
            if (existing != null) return existing;
            ConcurrentHashMap<String, Optional<String>> created = new ConcurrentHashMap<>();
            project.putUserData(MODULE_CACHE_KEY, created);
            return created;
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            return null;
        }
    }

    @Nullable
    private static String findModuleName(@NotNull Project project, @NotNull String fqn) {
        try {
            String name = ReadActionCompatKt.computeReadAction(() -> {
                if (project.isDisposed()) return null;
                PsiClass psiClass = JavaPsiFacade.getInstance(project)
                        .findClass(fqn, GlobalSearchScope.allScope(project));
                if (psiClass == null) return null;
                Module module = ModuleUtilCore.findModuleForPsiElement(psiClass);
                return module != null ? module.getName() : null;
            });
            return name;
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            return null;
        }
    }

    /**
     * {@code ExecutionEnvironment.getRunProfile()} → {@link LaunchIdentity}（S2 的 hint）。反射取不到 env / profile
     * 或 profile 无模块/主类信息 → null（调用方走 S3 命令行兜底）。
     */
    @Nullable
    public static LaunchIdentity resolveFromExecutionEnvironment(@Nullable Object env) {
        Object profile = null;
        try {
            if (env != null) {
                profile = env.getClass().getMethod("getRunProfile").invoke(env);
            }
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            profile = null;
        }
        if (profile == null) return null;
        return resolveFromRunProfile(profile);
    }

    /**
     * run profile → {@link LaunchIdentity}：模块名读 {@code getConfigurationModule().getModule().name}（模块型配置才有），
     * 主类读 {@code getMainClassName()}（Application / Spring Boot 配置族），缺方法/形态不符逐项降级 null。
     * 两者皆空 → null。
     */
    @Nullable
    public static LaunchIdentity resolveFromRunProfile(@Nullable Object profile) {
        if (profile == null) return null;
        String moduleName = readModuleName(profile);
        String mainClass = readFirstString(profile, "getMainClassName", "getMainClass");
        return LaunchIdentityKt.launchIdentityOf(moduleName, mainClass);
    }

    @Nullable
    private static String readModuleName(@NotNull Object profile) {
        Object configurationModule = invokeNoArg(profile, "getConfigurationModule");
        if (configurationModule == null) return null;
        Object module = invokeNoArg(configurationModule, "getModule");
        if (module == null) return null;
        Object name = invokeNoArg(module, "getName");
        return name instanceof String s ? s : null;
    }

    @Nullable
    private static String readFirstString(@NotNull Object profile, @NotNull String... methodNames) {
        for (String name : methodNames) {
            Object value = invokeNoArg(profile, name);
            if (value instanceof String s && !s.isBlank()) return s;
        }
        return null;
    }

    @Nullable
    private static Object invokeNoArg(@NotNull Object target, @NotNull String methodName) {
        try {
            return target.getClass().getMethod(methodName).invoke(target);
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            return null;
        }
    }

    /**
     * attach 命令行兜底（S3）：从进程命令行解主类 FQN（{@link AgentAttachTarget#resolveMainClass}），再按 FQN
     * 反查模块。<b>只在 attach 后台线程调用</b>（读启动文件 + PSI 读操作）；解析失败/非 Java/主类不在工程
     * 内均逐项降级，不抛。
     */
    @Nullable
    public static LaunchIdentity resolveCommandLineIdentity(@NotNull Project project, long pid,
                                                            @Nullable Object handler) {
        String mainClass;
        try {
            mainClass = AgentAttachTarget.resolveMainClass(pid, handler, true);
        } catch (Throwable t) {
            if (FatalErrors.isFatal(t)) throw (Error) t;
            mainClass = null;
        }
        String cleanMain = LaunchIdentityKt.cleanLaunchIdentityPart(mainClass);
        if (cleanMain == null) return null;
        return LaunchIdentityKt.launchIdentityOf(resolveModuleName(project, cleanMain), cleanMain);
    }
}
