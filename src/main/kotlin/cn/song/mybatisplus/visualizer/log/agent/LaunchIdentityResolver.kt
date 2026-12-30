package cn.song.mybatisplus.visualizer.log.agent

import cn.song.mybatisplus.visualizer.util.FatalErrors
import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.search.GlobalSearchScope
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * T-LogLaunchIdentity：启动身份采集侧的**平台依赖**收口——两条派生能力集中在此，供三条采集来源复用：
 *
 *  1. **主类 FQN → 模块名**（S3 attach 命令行兜底/backfill 场景）：`JavaPsiFacade.findClass` +
 *     [ModuleUtilCore.findModuleForPsiElement]，按 FQN 缓存（含负缓存）。PSI 查找**必须**在后台线程 +
 *     [ReadAction] 内进行（T-PCP-03 线程协议），只在 attach 时做一次，绝不进渲染路径；主类不在工程
 *     源码（jar 启动/依赖内）→ 模块 null，主类仍保留（显示侧如实只显示已知的一半）。
 *  2. **run profile → 模块名 + 主类**（S2 `processStarted` 的 `ExecutionEnvironment.getRunProfile()`）：
 *     `execution` API 域不在编译 classpath，全走反射（与 `RunConfigurationProcessListener.isModuleBasedLaunch`
 *     同一反射面）；方法名/形态漂移一律降级 null，不抛。
 *
 * 反射全链 `runCatching` + [FatalErrors.isFatal] 透传；任何失败只降级（零劣化）。
 */
object LaunchIdentityResolver {

    /** 模块反查缓存（含负缓存 `Optional.empty`）。挂 Project user data——随 project 回收，无跨项目残留。 */
    private val MODULE_CACHE_KEY = Key.create<ConcurrentHashMap<String, Optional<String>>>(
        "cn.song.mybatisplus.visualizer.log.agent.launchModuleCache",
    )

    /**
     * T-PerfSweep37 券03：模块反查缓存的条目数上界（超过即整包清空）。
     * 取值与正缓存家族对齐（`IbatisCallSiteTargets.MAX_ENTRIES` / `WrapperCache.DEFAULT_MAX_ENTRIES` = 512）。
     */
    internal const val MAX_ENTRIES = 512

    /**
     * 主类 FQN → 所在模块名（S3 / attach 兜底）。空白 FQN / PSI 不可用 / 主类不在工程内 → null。
     * 结果按 FQN 缓存（同一次运行的 attach 只查一次）。
     */
    fun resolveModuleName(project: Project, mainClassFqn: String?): String? {
        val fqn = cleanLaunchIdentityPart(mainClassFqn) ?: return null
        val cache = moduleCache(project) ?: return findModuleName(project, fqn)
        // T-PerfSweep37 券03：条目数上界（超帽整包清空）——键空间＝项目内被启动过的主类 FQN，
        // 正常工程数十量级；但本缓存无逐键失效路径，长期挂 IDE 单调涨，故与正缓存家族同口径补帽
        // （样板 = EntityResolver / JpaEntityResolver / HibernateNamingConfigProbe 的整包清）。
        // 清空唯一代价＝下次 attach 对已查过的主类重查一次模块，无正确性影响。
        if (cache.size >= MAX_ENTRIES) cache.clear()
        return cache.computeIfAbsent(fqn) { Optional.ofNullable(findModuleName(project, it)) }.orElse(null)
    }

    /** 清空本项目模块反查缓存（测试用；生产无调用点——缓存生命周期随 project）。 */
    internal fun clearModuleCache(project: Project) {
        runCatching { project.getUserData(MODULE_CACHE_KEY)?.clear() }
    }

    private fun moduleCache(project: Project): ConcurrentHashMap<String, Optional<String>>? = runCatching {
        if (project.isDisposed) return@runCatching null
        project.getUserData(MODULE_CACHE_KEY) ?: ConcurrentHashMap<String, Optional<String>>().also {
            project.putUserData(MODULE_CACHE_KEY, it)
        }
    }.getOrNull()

    private fun findModuleName(project: Project, fqn: String): String? = runCatching {
        computeReadAction<String?, Throwable> {
            if (project.isDisposed) return@computeReadAction null
            val psiClass = JavaPsiFacade.getInstance(project)
                .findClass(fqn, GlobalSearchScope.allScope(project)) ?: return@computeReadAction null
            ModuleUtilCore.findModuleForPsiElement(psiClass)?.name
        }
    }.getOrElse { t ->
        if (FatalErrors.isFatal(t)) throw t
        null
    }

    /**
     * `ExecutionEnvironment.getRunProfile()` → [LaunchIdentity]（S2 的 hint）。反射取不到 env / profile
     * 或 profile 无模块/主类信息 → null（调用方走 S3 命令行兜底）。
     */
    fun resolveFromExecutionEnvironment(env: Any?): LaunchIdentity? {
        val profile = runCatching { env?.javaClass?.getMethod("getRunProfile")?.invoke(env) }.getOrNull() ?: return null
        return resolveFromRunProfile(profile)
    }

    /**
     * run profile → [LaunchIdentity]：模块名读 `getConfigurationModule().getModule().name`（模块型配置才有），
     * 主类读 `getMainClassName()`（Application / Spring Boot 配置族），缺方法/形态不符逐项降级 null。
     * 两者皆空 → null。
     */
    fun resolveFromRunProfile(profile: Any?): LaunchIdentity? {
        if (profile == null) return null
        val moduleName = readModuleName(profile)
        val mainClass = readFirstString(profile, "getMainClassName", "getMainClass")
        return launchIdentityOf(moduleName, mainClass)
    }

    private fun readModuleName(profile: Any): String? {
        val configurationModule = invokeNoArg(profile, "getConfigurationModule") ?: return null
        val module = invokeNoArg(configurationModule, "getModule") ?: return null
        return invokeNoArg(module, "getName") as? String
    }

    private fun readFirstString(profile: Any, vararg methodNames: String): String? {
        for (name in methodNames) {
            val value = invokeNoArg(profile, name) as? String
            if (value != null && value.isNotBlank()) return value
        }
        return null
    }

    private fun invokeNoArg(target: Any, methodName: String): Any? = runCatching {
        target.javaClass.getMethod(methodName).invoke(target)
    }.getOrElse { t ->
        if (FatalErrors.isFatal(t)) throw t
        null
    }

    /**
     * attach 命令行兜底（S3）：从进程命令行解主类 FQN（[AgentAttachTarget.resolveMainClass]），再按 FQN
     * 反查模块。**只在 attach 后台线程调用**（读启动文件 + PSI 读操作）；解析失败/非 Java/主类不在工程
     * 内均逐项降级，不抛。
     */
    fun resolveCommandLineIdentity(project: Project, pid: Long, handler: Any?): LaunchIdentity? {
        val mainClass = runCatching {
            AgentAttachTarget.resolveMainClass(pid, handler, readLaunchFiles = true)
        }.getOrElse { t ->
            if (FatalErrors.isFatal(t)) throw t
            null
        }
        val cleanMain = cleanLaunchIdentityPart(mainClass) ?: return null
        return launchIdentityOf(resolveModuleName(project, cleanMain), cleanMain)
    }
}
