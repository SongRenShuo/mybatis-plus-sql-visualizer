package cn.song.mybatisplus.sqlvis.agent.util;

import cn.song.mybatisplus.sqlvis.agent.AgentState;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * F3（T-FramePrefixDisplay §二·五 读数 3 同形）：「前缀把整条栈剔空」时不得把来源段静默丢成 null，
 * 须回退到<b>剔除前的原始主位置</b>并打标（{@link StackLocator#VIA_PREFIX_FALLBACK}）。
 *
 * <p><b>缺陷现场</b>（demo `selfdev-framework-demo` 端点 35，沙盒实测）：框架自己的线程池里发起的
 * {@code SELECT 1 FROM DUAL}，栈上除驱动/agent 自身帧外只有 {@code com.corp.engine.SqlPrintInterceptor}
 * 一族帧。用户把 {@code com.corp.engine.} 登记进「源码捕获帧过滤前缀」后，{@code locate} 的 pool 被剔空
 * ⇒ 旧实现直接 {@code return null} ⇒ IDE 列表里这条 SQL <b>没有任何来源段</b>，且零提示；清空前缀后同一条
 * SQL 显示 {@code [SqlPrintInterceptor.java:84]}。用户读成「没抓到来源」，实际是被自己的前缀剔空了。
 *
 * <p><b>判据（计划册 §四 F3 修法）</b>：
 * <ol>
 *   <li>前缀覆盖该包 + 栈上无业务帧 ⇒ 仍给出位置（回退帧）+ 打标；</li>
 *   <li>前缀覆盖 + 有业务帧 ⇒ 与现状完全一致（业务帧，无标）；</li>
 *   <li>只被<b>内置</b>前缀剔除的帧不回退——那是库/JDK 帧，显示出来是噪音且无跳转价值。</li>
 * </ol>
 *
 * <p>与 {@link StackLocator} 同包以使用包内测试缝：{@code jarOriginProbe}（把「框架在目录 / 在 JAR」
 * 做成确定性输入）与 {@code clearLocatorCachesForTest}（判定缓存为全局静态，跨用例清场）。
 */
public class StackLocatorPrefixedFallbackTest {

    /** 框架执行点（demo `SqlPrintInterceptor$StatementHandler#invoke` 逐字同形；目录态）。 */
    private static final String FW_DIR = "com.corp.dir.SqlPrintInterceptor$StatementHandler";
    private static final String FW_DIR_FILE = "com/corp/dir/SqlPrintInterceptor.java";
    /** 业务调用方（目录态）。 */
    private static final String APP = "cn.song.selfdevdemo.service.FrameworkProbeService";
    private static final String APP_FILE = "cn/song/selfdevdemo/service/FrameworkProbeService.java";
    /** 框架内另一族帧（JAR 态）：用于验证「原始主位置 = 未登记前缀时 L1 会选中的那一帧」。 */
    private static final String FW_JAR = "com.corp.jar.Engine";

    @Before
    public void 清场并接管全局态() {
        StackLocator.clearLocatorCachesForTest();
        StackLocator.setExtraSkipPrefixes(new String[0]);
        StackLocator.setExtraBizJarPrefixes(new String[0]);
        AgentState.setLogLevel("warn");
        StackLocator.jarOriginProbe = new StackLocator.JarOriginProbe() {
            @Override
            public Boolean isFromJar(String className, ClassLoader loader) {
                if (className.startsWith("com.corp.jar.")) {
                    return Boolean.TRUE;
                }
                if (className.startsWith("com.corp.dir.")) {
                    return Boolean.FALSE;
                }
                if (className.startsWith("cn.song.selfdevdemo.")) {
                    return Boolean.FALSE;
                }
                return null;
            }
        };
    }

    @After
    public void 还原全局态() {
        StackLocator.jarOriginProbe = null;
        StackLocator.setExtraSkipPrefixes(new String[0]);
        StackLocator.setExtraBizJarPrefixes(new String[0]);
        StackLocator.clearLocatorCachesForTest();
        AgentState.setLogLevel("warn");
    }

    // ---------- 判据 1：前缀剔空 ⇒ 回退原始主位置 + 打标 ----------

    @Test
    public void 前缀剔空后回退到剔除前的原始主位置并打标() {
        StackLocator.setExtraSkipPrefixes(new String[]{"com.corp.dir."});

        final StackLocator.Frame frame = StackLocator.locate(engineStack(
                f(FW_DIR, "invoke", "SqlPrintInterceptor.java", 84)), null);

        assertNotNull("前缀剔空后不得把来源段丢成 null（缺陷形态：列表里这条 SQL 完全没有来源）", frame);
        assertEquals(FW_DIR_FILE, frame.sourceFile);
        assertEquals(84, frame.line);
        assertEquals("SqlPrintInterceptor$StatementHandler#invoke", frame.methodKey);
        assertEquals("回退路径须自报身份（IDE 侧据此加可见标记，禁静默回退）",
                StackLocator.VIA_PREFIX_FALLBACK, frame.via);
        assertTrue("回退条目必须带标记位，供 IDE 侧渲染 ⚠框架帧（已按前缀过滤）", frame.prefixFallback);
        assertEquals("回退帧身份须为真实 FQCN（摘要侧按身份定位这一帧）", FW_DIR, frame.primaryClassName);
    }

    @Test
    public void 回退路径不写判定缓存() {
        StackLocator.setExtraSkipPrefixes(new String[]{"com.corp.dir."});
        final StackLocator.Frame frame = StackLocator.locate(engineStack(
                f(FW_DIR, "invoke", "SqlPrintInterceptor.java", 84)), null);
        assertNotNull(frame);
        assertTrue("回退路径禁写判定（T-SourceJumpFunnel P0-3：整帧/判定冻结会跨调用方串位）",
                StackLocator.DECISIONS.isEmpty());
    }

    // ---------- 判据 2：有业务帧时行为与现状一致（无标记） ----------

    @Test
    public void 前缀生效且有业务帧时不回退也不打标() {
        StackLocator.setExtraSkipPrefixes(new String[]{"com.corp.dir."});

        final StackLocator.Frame frame = StackLocator.locate(engineStack(
                f(FW_DIR, "invoke", "SqlPrintInterceptor.java", 84),
                f(APP, "probe", "FrameworkProbeService.java", 37)), null);

        assertNotNull(frame);
        assertEquals("前缀生效 + 有业务帧 ⇒ 主位置仍是业务帧（现状行为，不得被回退逻辑改写）",
                APP_FILE, frame.sourceFile);
        assertEquals(37, frame.line);
        assertEquals("L1", frame.via);
        assertFalse("业务帧命中不是回退，不得打标", frame.prefixFallback);
    }

    // ---------- 判据 3：内置前缀剔除的帧不回退 ----------

    @Test
    public void 只被内置前缀剔除的帧不回退() {
        // 用户把库包名也登记进跳过前缀（与内置表重叠）——语义上仍是库帧，不得显示成来源
        StackLocator.setExtraSkipPrefixes(new String[]{"com.baomidou."});

        final StackLocator.Frame frame = StackLocator.locate(engineStack(
                f("com.baomidou.mybatisplus.core.conditions.AbstractWrapper", "getSqlSegment",
                        "AbstractWrapper.java", 260)), null);

        assertNull("内置前缀（JDK/库/驱动）剔除的帧不可作回退位置——那是噪音且无法跳转", frame);
    }

    @Test
    public void 未登记前缀时全框架栈仍不产出位置() {
        // 全栈皆框架帧且用户未登记任何前缀 ⇒ 没有「剔除前」形态可回退（现状语义不变）
        assertNull(StackLocator.locate(engineStack(
                f("org.springframework.aop.framework.CglibAopProxy", "invoke",
                        "CglibAopProxy.java", 600)), null));
    }

    // ---------- 回退帧的可用性判据（无调试信息 / 生成类帧不取） ----------

    @Test
    public void 无调试信息与生成类帧不可作回退位置() {
        StackLocator.setExtraSkipPrefixes(new String[]{"com.corp.dir."});

        assertNull("无调试信息的帧不可作定位（IDE 侧无从跳转）",
                StackLocator.locate(engineStack(f(FW_DIR, "invoke", null, -1)), null));
        assertNull("生成类帧（SourceFile=<generated>）无真实 .java 可解析，不可作回退位置",
                StackLocator.locate(engineStack(f(FW_DIR, "invoke", "<generated>", 0)), null));
    }

    // ---------- 原始主位置口径：与「未登记前缀时的 L1」一致 ----------

    @Test
    public void 回退主位置取未登记前缀时L1会选中的那一帧() {
        StackLocator.setExtraSkipPrefixes(new String[]{"com.corp."});

        // 未登记前缀时：pool=[Engine(JAR), BizCall(目录)] ⇒ L1 跳过 JAR 帧，选 BizCall:22
        final StackLocator.Frame frame = StackLocator.locate(engineStack(
                f(FW_JAR, "run", "Engine.java", 11),
                f("com.corp.dir.BizCall", "call", "BizCall.java", 22)), null);

        assertNotNull(frame);
        assertEquals("回退主位置须与「未登记前缀时的 L1」同源（目录帧优先于 JAR 帧），不得取栈序第一帧",
                "com/corp/dir/BizCall.java", frame.sourceFile);
        assertEquals(22, frame.line);
        assertEquals(StackLocator.VIA_PREFIX_FALLBACK, frame.via);
        assertTrue(frame.prefixFallback);
        assertEquals("其余被剔除帧仍须进候选列（IDE 侧跳转可回退）", 1, frame.candidates.size());
        assertEquals("com/corp/jar/Engine.java", frame.candidates.get(0)[0]);
        assertEquals("11", frame.candidates.get(0)[1]);
    }

    // ---------- 桩 ----------

    /** 真机快照形态：[0]=Thread#getStackTrace、[1]=agent 自身帧、[2]=驱动帧（前缀跳过）——其后为 body。 */
    private static StackTraceElement[] engineStack(StackTraceElement... body) {
        final StackTraceElement[] out = new StackTraceElement[body.length + 3];
        out[0] = f("java.lang.Thread", "getStackTrace", "Thread.java", -2);
        out[1] = f("cn.song.mybatisplus.sqlvis.agent.hook.StatementHandler", "emitEvent",
                "StatementHandler.java", 124);
        out[2] = f("com.mysql.cj.jdbc.ClientPreparedStatement", "execute",
                "ClientPreparedStatement.java", 100);
        System.arraycopy(body, 0, out, 3, body.length);
        return out;
    }

    private static StackTraceElement f(String className, String method, String file, int line) {
        return new StackTraceElement(className, method, file, line);
    }
}
