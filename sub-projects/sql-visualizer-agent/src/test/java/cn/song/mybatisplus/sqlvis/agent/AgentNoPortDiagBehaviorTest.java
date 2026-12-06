package cn.song.mybatisplus.sqlvis.agent;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * T-AgentProtoGuard B1（W1-b）行为守卫：{@code port<=0} 时 agent 放弃安装，<b>必须在 stderr 留一行</b>。
 *
 * <p><b>背景。</b>此前 {@code AgentMain.installOrThrow} 在 {@code args.getPort() <= 0} 分支直接
 * {@code return}——不打任何日志。参数串键名漂移（如写侧把 {@code port} 改名）时读侧解析不出端口，
 * agent 不安装且一行日志不留：应用侧永不连接，IDE 侧只看到 10s accept 超时，现场无从判读。
 *
 * <p><b>行为不变，只让失败可见</b>：仍放弃安装（不写 active 标记、不装 transformer、不起发送线程），
 * 只多一行 stderr（含原因 + 原始参数串）。本类同时钉住这两面：
 * <ol>
 *   <li>stderr 出现放弃说明行（含 {@link AgentMain#NO_PORT_PREFIX} 与原始 args）；</li>
 *   <li>放弃的语义不变：不外抛（premain 外抛 = 目标 JVM 启动失败）、不写 active 标记。</li>
 * </ol>
 *
 * <p>装置与 {@link PremainFailsafeBehaviorTest} 同款：独立 {@link URLClassLoader} 加载 agent fat jar
 * 里的真 {@code AgentMain}，反射调真 {@code premain}，截获 {@code System.err}。
 */
public class AgentNoPortDiagBehaviorTest {

    private PrintStream originalErr;
    private ByteArrayOutputStream capturedErr;

    @Before
    public void setUp() {
        originalErr = System.err;
        capturedErr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(capturedErr, true));
        System.clearProperty(AgentMain.ACTIVE_MARKER);
        // 关掉 premain 启动后补挂线程（本类只验「无端口即放弃」，不该有后续线程触碰桩）
        CaptureBudget.setPremainScheduleForTest(0L, 0L, 1);
    }

    @After
    public void tearDown() {
        System.setErr(originalErr);
        System.clearProperty(AgentMain.ACTIVE_MARKER);
        CaptureBudget.resetForTest();
    }

    /** 被测 agent fat jar（agent 的 test 任务已 dependsOn 打包任务）。 */
    private URL[] agentJarUrl() {
        final File jar = new File("build/dist/mps-sql-agent.jar");
        assertTrue("找不到 agent fat jar：" + jar.getAbsolutePath(), jar.isFile());
        try {
            return new URL[]{jar.toURI().toURL()};
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Instrumentation 动态代理桩：getAllLoadedClasses 返回空数组，其余安全空实现。 */
    private static Instrumentation stubInstrumentation() {
        return (Instrumentation) Proxy.newProxyInstance(
                AgentNoPortDiagBehaviorTest.class.getClassLoader(),
                new Class<?>[]{Instrumentation.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getAllLoadedClasses":
                            return new Class<?>[0];
                        case "getObjectSize":
                            return 0L;
                        case "isModifiableClass":
                        case "isRetransformClassesSupported":
                        case "isRedefineClassesSupported":
                        case "isNativeMethodPrefixSupported":
                            return true;
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        case "toString":
                            return "StubInstrumentation";
                        default:
                            return null;
                    }
                });
    }

    /**
     * 在独立加载器下反射调用 premain。
     *
     * @return 外抛的 cause；未外抛返回 null
     */
    private Throwable invokePremain(String agentArgs) throws Exception {
        final ClassLoader loader = new URLClassLoader(agentJarUrl(), ClassLoader.getPlatformClassLoader());
        final Class<?> main = Class.forName(AgentMain.class.getName(), true, loader);
        final Method premain = main.getMethod("premain", String.class, Instrumentation.class);
        try {
            premain.invoke(null, agentArgs, stubInstrumentation());
            return null;
        } catch (InvocationTargetException e) {
            return e.getCause();
        }
    }

    private String stderr() {
        return capturedErr.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    /** 无端口（空串）→ 放弃安装，stderr 留一行说明。 */
    @Test
    public void 无端口时放弃安装_且stderr留痕() throws Exception {
        final Throwable thrown = invokePremain("");

        assertNull("无端口时 premain 不得外抛（外抛 = 目标 JVM 启动失败）；实际：" + thrown, thrown);
        final String err = stderr();
        assertTrue("无端口放弃时必须在 stderr 留一行说明（" + AgentMain.NO_PORT_PREFIX + "），实际 stderr=" + err,
                err.contains(AgentMain.NO_PORT_PREFIX));
        assertNull("放弃后不得写 active 标记（会让 IDE 侧 attach 永久不重试）",
                System.getProperty(AgentMain.ACTIVE_MARKER));
    }

    /** 键名漂移形态：写侧发的是 prt=…（读侧不认得）→ 端口解析为 0 → 同样放弃并留痕，且带出原始参数串。 */
    @Test
    public void 键名漂移致端口解析失败_放弃并带出原始参数串() throws Exception {
        final String drifted = "prt=47801;logLevel=warn;stackFrames=24";
        final Throwable thrown = invokePremain(drifted);

        assertNull("键名漂移时 premain 不得外抛；实际：" + thrown, thrown);
        final String err = stderr();
        assertTrue("键名漂移致端口缺失，必须留说明行，实际 stderr=" + err, err.contains(AgentMain.NO_PORT_PREFIX));
        assertTrue("说明行必须带出原始参数串（现场据此才能看出是哪个键漂了），实际 stderr=" + err,
                err.contains(drifted));
    }

    /** 正对照：端口合法时正常安装，不得出现放弃说明行。 */
    @Test
    public void 正对照_端口合法时不得出现放弃说明行() throws Exception {
        final Throwable thrown = invokePremain("port=47801;logLevel=warn;stackFrames=24");

        assertNull("端口合法时 premain 不得外抛；实际：" + thrown, thrown);
        assertFalse("端口合法时不得打印放弃说明行，实际 stderr=" + stderr(),
                stderr().contains(AgentMain.NO_PORT_PREFIX));
        assertNotNull("端口合法时应写 active 标记", System.getProperty(AgentMain.ACTIVE_MARKER));
    }
}
