package cn.song.mybatisplus.visualizer.log.agent

import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-LogLaunchIdentity：采集侧解析测试（计划 §5.1 用例 5-10）。
 *
 *  - 用例 5-8：[AgentAttachTarget.resolveMainClassFromCommand] 从命令行解主类 FQN
 *    （AppMainV2 / CommandLineWrapper / -jar manifest / -m；非 Java、辅助进程、无法解析返回 null 不抛）；
 *  - 用例 9：[LaunchIdentityResolver.resolveModuleName] 主类 PSI 反查模块（工程内→模块名，工程外→null）；
 *  - 用例 10：run profile 反射（模块型→模块名+主类；非模块型→模块 null、主类降级；不可解析→null 不抛）。
 */
class LaunchIdentityResolverTest : BasePlatformTestCase() {

    private companion object {
        const val APP = "com.demo.JoinDemoApplication"
        const val HELPER = "com.intellij.database.remote.RemoteJdbcServer"
    }

    // ---------- 用例 5：AppMainV2 + -Didea.launcher.main.class ----------

    fun test主类解析_AppMainV2取真实主类() {
        assertEquals(APP, AgentAttachTarget.resolveMainClassFromCommand("java com.intellij.rt.execution.application.AppMainV2 $APP arg"))
        assertEquals(
            APP,
            AgentAttachTarget.resolveMainClassFromCommand(
                "java -Didea.launcher.main.class=$APP com.intellij.rt.execution.application.AppMainV2 ignored",
            ),
        )
    }

    // ---------- 用例 6：CommandLineWrapper 形态 ----------

    fun test主类解析_CommandLineWrapper取真实主类() {
        assertEquals(APP, AgentAttachTarget.resolveMainClassFromCommand("java com.intellij.rt.execution.CommandLineWrapper cp.txt $APP arg"))
        assertEquals(
            APP,
            AgentAttachTarget.resolveMainClassFromCommand(
                "java com.intellij.rt.execution.CommandLineWrapper cp.txt @vm_params vm.txt @app_params app.txt $APP",
            ),
        )
        assertEquals(APP, AgentAttachTarget.resolveMainClassFromCommand("java com.intellij.rt.execution.CommandLineWrapper classpath.jar $APP"))
    }

    // ---------- 用例 7：-jar manifest / -m ----------

    fun test主类解析_jar清单与模块入口() {
        assertEquals(
            "com.demo.JarApp",
            AgentAttachTarget.resolveMainClassFromCommand(
                "java -jar app.jar", { null }, { "com.demo.JarApp" }, AgentAttachTarget.Decision.UNKNOWN,
            ),
        )
        assertEquals("com.demo.ModMain", AgentAttachTarget.resolveMainClassFromCommand("java -m mod/com.demo.ModMain"))
        assertEquals("com.demo.ModMain", AgentAttachTarget.resolveMainClassFromCommand("java --module=mod/com.demo.ModMain"))
    }

    // ---------- 用例 8：非 Java / 辅助 / 无法解析 → null 不抛 ----------

    fun test主类解析_非Java辅助与无法解析返回null不抛() {
        assertNull(AgentAttachTarget.resolveMainClassFromCommand("python script.py $APP"))
        assertNull(AgentAttachTarget.resolveMainClassFromCommand("java $HELPER"))
        assertNull(AgentAttachTarget.resolveMainClassFromCommand("java --future-option value $APP"))
        assertNull(AgentAttachTarget.resolveMainClassFromCommand(
            "java -jar unavailable.jar $HELPER", { null }, { null }, AgentAttachTarget.Decision.UNKNOWN,
        ))
    }

    // ---------- 用例 9：主类 PSI 反查模块 ----------

    fun test主类在工程内_psi反查模块() {
        myFixture.addFileToProject(
            "src/main/java/com/demo/JoinDemoApplication.java",
            """
            package com.demo;

            public class JoinDemoApplication {
            }
            """.trimIndent(),
        )
        val root = myFixture.findFileInTempDir("src/main/java")
        PsiTestUtil.addSourceRoot(myFixture.module, root)
        LaunchIdentityResolver.clearModuleCache(project)

        val moduleName = LaunchIdentityResolver.resolveModuleName(project, APP)
        assertEquals("主类在工程内应反查到所在模块", myFixture.module.name, moduleName)
    }

    fun test主类不在工程内_模块null() {
        LaunchIdentityResolver.clearModuleCache(project)
        assertNull("主类不在工程源码内 → 模块 null（主类仍保留由调用方处理）",
            LaunchIdentityResolver.resolveModuleName(project, "com.not.exist.GhostApplication"))
    }

    // ---------- 用例 10：run profile 反射 ----------

    fun testrunProfile反射_模块型取模块名与主类() {
        val profile = FakeModuleBasedProfile(FakeConfigurationModule(FakeModuleName("demo")), APP)
        val identity = LaunchIdentityResolver.resolveFromRunProfile(profile)
        assertEquals(LaunchIdentity("demo", APP), identity)
    }

    fun testrunProfile反射_非模块型模块null主类保留() {
        val identity = LaunchIdentityResolver.resolveFromRunProfile(FakeNonModuleProfile(APP))
        assertEquals(APP, identity?.mainClass)
        assertNull("非模块型配置没有 configurationModule → 模块 null", identity?.moduleName)
    }

    fun testrunProfile反射_空与不可解析返回null不抛() {
        assertNull(LaunchIdentityResolver.resolveFromRunProfile(null))
        assertNull(LaunchIdentityResolver.resolveFromRunProfile(Any()))
        assertNull(LaunchIdentityResolver.resolveFromExecutionEnvironment(Any()))
        // env 反射：getRunProfile → 模块型 profile
        val env = FakeExecutionEnvironment(FakeModuleBasedProfile(FakeConfigurationModule(FakeModuleName("demo")), APP))
        assertEquals(LaunchIdentity("demo", APP), LaunchIdentityResolver.resolveFromExecutionEnvironment(env))
    }
}

// ---------- 反射夹具（top-level public，保证 getMethod/invoke 可访问） ----------

class FakeModuleName(private val name: String) {
    fun getName(): String = name
}

class FakeConfigurationModule(private val module: FakeModuleName) {
    fun getModule(): FakeModuleName = module
}

/** 模拟 ModuleBasedConfiguration：有 getConfigurationModule().getModule().name + getMainClassName()。 */
class FakeModuleBasedProfile(private val cfg: FakeConfigurationModule, private val main: String?) {
    fun getConfigurationModule(): FakeConfigurationModule = cfg
    fun getMainClassName(): String? = main
}

/** 模拟 ExternalSystemRunConfiguration：无 getConfigurationModule，只有主类。 */
class FakeNonModuleProfile(private val main: String?) {
    fun getMainClassName(): String? = main
}

/** 模拟 ExecutionEnvironment：getRunProfile()。 */
class FakeExecutionEnvironment(private val profile: Any) {
    fun getRunProfile(): Any = profile
}
