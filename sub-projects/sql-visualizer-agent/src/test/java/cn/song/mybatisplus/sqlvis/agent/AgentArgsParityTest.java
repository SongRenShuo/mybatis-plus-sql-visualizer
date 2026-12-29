package cn.song.mybatisplus.sqlvis.agent;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * T-AgentProtoGuard B1：agent 参数串（{@code -javaagent:<jar>=<args>} / {@code loadAgent(jar, args)}）的
 * <b>跨侧守卫</b>——写侧（IDE 插件 {@code AgentProtocol.agentArgs}）下发的每个键，读侧
 * （本子项目 {@code AgentArgs.parse}）都必须认得；读侧认得的键，除显式登记的非对称键外，
 * 写侧都必须下发。
 *
 * <p><b>为什么要有这个类。</b>两侧此前各有一个测试各钉一侧（写侧 {@code PremainInjectionTest} 钉
 * 字面量、读侧 {@code AgentArgsTest} 钉常量），<b>互不相见</b>：任何一侧把 {@code stackFrames}
 * 改名成 {@code frames}，两侧测试全绿，而运行期 {@code AgentArgs.parse} 对未知键静默忽略
 * ——栈帧上限悄悄回到缺省 24；若是 {@code port} 改了名，则 {@code AgentMain} 直接放弃安装且
 * 此前一行日志不留，应用侧永不连接、IDE 侧只看到 10s accept 超时。
 *
 * <p><b>做法（不是各写各的常量）</b>：
 * <ol>
 *   <li>写侧：读真实源文件 {@code AgentProtocol.kt}，从 {@code agentArgs()} 的返回模板里解析出
 *       键集合与键序——不在测试里复述期望值；</li>
 *   <li>读侧：把模板按真实形参实例化成参数串，喂给<b>真实的</b> {@code AgentArgs.parse}，逐键断言
 *       「值真的被读进去了」（用非缺省探针值，读不进去就露馅）；</li>
 *   <li>反向（幽灵键）：读真实源文件 {@code AgentArgs.java}，从 {@code parse} 的
 *       {@code "xxx".equals(k)} 分支里解析出读侧认得的键集合，减去写侧集合——多出来的每个键
 *       都必须在本类显式登记为有意非对称；</li>
 *   <li>白名单不得失联：登记为「读侧独有」的键，读侧必须真的认得，否则白名单成了挡真漂移的挡箭牌。</li>
 * </ol>
 *
 * <p><b>有意非对称（白名单，不是漂移）</b>：{@code disable}——读侧认得、写侧永不下发。IDE 侧的
 * 禁用开关走 CONFIG 帧（{@code AgentProtocol.configBody} 的 {@code "disabled":…}）下发，不进
 * args 串；args 里的 {@code disable} 只留给 {@code -javaagent:<jar>=…,disable=1} 手工兜底。
 * <b>请不要「顺手对齐」把它加进 args 串</b>——那会让启动期与运行期两个开关打架。
 *
 * <p><b>源码解析的口径坑</b>：读侧分支是 {@code if ("port".equals(k)) … else if ("logLevel".equals(k))}，
 * 正则必须锚定 {@code ".equals(k)"}，否则会把 {@code "warn"} 这类缺省值字面量也扫成键；
 * 写侧模板是 Kotlin 字符串模板，{@code $port} / {@code ${…}} 是值不是键，键是 {@code =} 左侧的
 * 标识符。
 *
 * <p><b>自证</b>：{@code 自证_写侧多出读侧不认识的键_必红并点名} 与 {@code 自证_读侧改了键名_必红并点名}
 * 给同一判据函数喂合成坏样本——守卫对坏形态不红就是空绿，这两条把「判据本身有效」钉死。
 */
public class AgentArgsParityTest {

    /** 写侧源文件（相对仓库根）。 */
    private static final String WRITER_SOURCE =
            "src/main/java/cn/song/mybatisplus/visualizer/log/agent/AgentProtocol.java";

    /** 读侧源文件（相对 agent 子项目根；测试工作目录即该子项目）。 */
    private static final String READER_SOURCE =
            "src/main/java/cn/song/mybatisplus/sqlvis/agent/AgentArgs.java";

    /** 读侧认得、写侧永不下发的有意非对称键（见类注释；改动须同步类注释）。 */
    private static final Set<String> INTENTIONAL_READER_ONLY_KEYS =
            new LinkedHashSet<String>(Arrays.asList("disable"));

    /** 写侧必填键：缺了 agent 就不安装（{@code AgentMain} 在 {@code port<=0} 时放弃）。 */
    private static final Set<String> REQUIRED_KEYS =
            new LinkedHashSet<String>(Arrays.asList("port"));

    /** 写侧模板里 {@code k=$v} 形态的键（{@code =} 左侧标识符；右侧是 Kotlin 模板值）。 */
    private static final Pattern WRITER_KEY = Pattern.compile("(?<![\\w$])([A-Za-z_][A-Za-z0-9_]*)=");

    /** 读侧 {@code "xxx".equals(k)} 分支的键（锚定 {@code .equals(k)}，不扫缺省值字面量）。 */
    private static final Pattern READER_KEY = Pattern.compile("\"([A-Za-z_][A-Za-z0-9_]*)\"\\.equals\\(k\\)");

    /** 写侧模板里 Kotlin 字符串模板值：{@code $name} 或 {@code ${expr}}。 */
    private static final Pattern KOTLIN_TEMPLATE_VALUE =
            Pattern.compile("\\$\\{([^}]*)\\}|\\$([A-Za-z_][A-Za-z0-9_]*)");

    /** 实例化探针值：全部取非缺省值，读侧漏读任一个都会在「值被读进去」断言上露馅。 */
    private static final int PROBE_PORT = 47801;
    private static final String PROBE_LOG_LEVEL = "debug";
    private static final int PROBE_STACK_FRAMES = 37;
    /** SEC-01：握手 token 探针（32 位小写十六进制，与 IDE 侧生成形态同口径；缺省值是空串故取非空）。 */
    private static final String PROBE_TOKEN = "0123456789abcdef0123456789abcdef";


    // ------------------------------------------------------------------
    // 判据（正向断言与自证用例共用同一函数——自证才证得了判据本身）
    // ------------------------------------------------------------------

    /**
     * 读侧的落点抽象：真二进制（行为）+ 源码文本（分支）各一。正向用例两路都指向真实读侧；
     * 自证用例注入坏样本。两者分开的原因：只改源码文本、二进制还是旧的，行为级判据看不出来
     * ——所以「读侧认得一个键」必须是<b>行为与源码都认得</b>的合取，缺一即报。
     */
    private interface Reader {
        /** 真解析器把参数串解析后的端口（0 = 没读到）。 */
        int portOf(String args);

        /** 真解析器解析出的日志级别（null = 没读到，回落缺省）。 */
        String logLevelOf(String args);

        /** 真解析器解析出的栈帧上限。 */
        int stackFramesOf(String args);

        /** 真解析器解析出的握手 token（SEC-01；null = 没读到）。 */
        String tokenOf(String args);

        /** 读侧源码里 {@code parse} 分支认得的键清单。 */
        List<String> keys();
    }

    /** 真实读侧：行为取自本子项目编译产物 {@code AgentArgs.parse}，键清单取自真实源码文件。 */
    private static Reader realReader() {
        return realReaderWithKeys(readerKeysOf(readerSource()));
    }

    /** 行为取真解析器 {@code AgentArgs.parse}、键清单取 [keys] 的读侧。 */
    private static Reader realReaderWithKeys(final List<String> keys) {
        return new Reader() {
            @Override
            public int portOf(String args) {
                return AgentArgs.parse(args).getPort();
            }

            @Override
            public String logLevelOf(String args) {
                return AgentArgs.parse(args).getLogLevel();
            }

            @Override
            public int stackFramesOf(String args) {
                return AgentArgs.parse(args).getStackMaxFrames();
            }

            @Override
            public String tokenOf(String args) {
                return AgentArgs.parse(args).getToken();
            }

            @Override
            public List<String> keys() {
                return keys;
            }
        };
    }

    /**
     * 跨侧判据。返回所有漂移点的说明（空 = 两侧对齐）。
     *
     * @param writerTemplate 写侧参数串模板原文
     * @param writerArgs     该模板实例化后的真实参数串
     * @param reader         读侧落点（真实读侧或自证注入的坏样本）
     */
    private static List<String> parityDrift(String writerTemplate, String writerArgs, Reader reader) {
        final List<String> drift = new ArrayList<String>();
        final List<String> writerKeys = writerKeysOf(writerTemplate);
        final List<String> readerKeys = reader.keys();

        // ① 写侧下发的每个键，读侧都得认得（行为级判定，不是比对键名清单）
        for (String key : writerKeys) {
            if (!honoredByReader(reader, writerArgs, key)) {
                drift.add("写侧下发的键读侧不认得（AgentArgs.parse 忽略了它）: 「" + key + "」"
                        + "——该键在运行期静默失效" + (REQUIRED_KEYS.contains(key)
                        ? "；它是必填键，agent 不会安装" : "（值回落缺省）")
                        + "；写侧 " + WRITER_SOURCE + " ↔ 读侧 " + READER_SOURCE + " 的键名须逐字一致");
            }
        }

        // ② 必填键必须在写侧模板里
        for (String key : REQUIRED_KEYS) {
            if (!writerKeys.contains(key)) {
                drift.add("写侧必填键缺失（读侧解析不到它，agent 不会安装）: 「" + key + "」"
                        + "——写侧模板现含键 " + writerKeys);
            }
        }

        // ③ 幽灵键：读侧认得、写侧永不下发、又没登记为有意非对称
        final Set<String> readerOnly = new LinkedHashSet<String>(readerKeys);
        readerOnly.removeAll(writerKeys);
        readerOnly.removeAll(INTENTIONAL_READER_ONLY_KEYS);
        for (String key : readerOnly) {
            drift.add("幽灵键（读侧 AgentArgs.parse 认得、写侧 AgentProtocol.agentArgs 永不下发，"
                    + "且未登记为有意非对称）: 「" + key + "」——要么写侧补下发，要么删掉读侧分支；"
                    + "确属有意的请在 INTENTIONAL_READER_ONLY_KEYS 登记（disable 走 CONFIG 帧，是先例）");
        }

        // ④ 白名单不得失联：登记为读侧独有的键，读侧必须真的认得
        final Set<String> staleWhitelist = new LinkedHashSet<String>(INTENTIONAL_READER_ONLY_KEYS);
        staleWhitelist.removeAll(readerKeys);
        for (String key : staleWhitelist) {
            drift.add("白名单失联（登记为读侧独有，但读侧已不再认得这个键）: 「" + key + "」"
                    + "——请从 INTENTIONAL_READER_ONLY_KEYS 移除，别让白名单挡住真漂移");
        }
        return drift;
    }

    /** 写侧模板的键清单（出现顺序，去重）。 */
    private static List<String> writerKeysOf(String template) {
        final List<String> keys = new ArrayList<String>();
        final Matcher m = WRITER_KEY.matcher(template);
        while (m.find()) {
            if (!keys.contains(m.group(1))) {
                keys.add(m.group(1));
            }
        }
        return keys;
    }

    /** 读侧 {@code parse} 分支认得的键清单（出现顺序，去重）。 */
    private static List<String> readerKeysOf(String readerSource) {
        final List<String> reader = new ArrayList<String>();
        final Matcher m = READER_KEY.matcher(readerSource);
        while (m.find()) {
            if (!reader.contains(m.group(1))) {
                reader.add(m.group(1));
            }
        }
        return reader;
    }

    /**
     * 读侧是否真认得这个键：<b>行为</b>（真解析器把探针值读进去了）<b>且</b><b>源码</b>
     * （{@code parse} 里有它的分支）的合取。
     *
     * <p>判据对未知键一律判「不认得」——否则写侧新增键（如 {@code sessions=…}）时会从守卫里
     * 静默溜过去。新增协议键时在探针表（{@link #probeFor}）与本方法各补一行。
     */
    private static boolean honoredByReader(Reader reader, String writerArgs, String key) {
        final boolean behavior;
        if ("port".equals(key)) {
            behavior = reader.portOf(writerArgs) == PROBE_PORT;
        } else if ("logLevel".equals(key)) {
            behavior = PROBE_LOG_LEVEL.equals(reader.logLevelOf(writerArgs));
        } else if ("stackFrames".equals(key)) {
            behavior = reader.stackFramesOf(writerArgs) == PROBE_STACK_FRAMES;
        } else if ("token".equals(key)) {
            // SEC-01：token 的缺省是空串，故探针必须非空——读侧漏读时会拿到空串而露馅
            behavior = PROBE_TOKEN.equals(reader.tokenOf(writerArgs));
        } else {
            behavior = false;
        }
        return behavior && reader.keys().contains(key);
    }

    /**
     * 写侧模板按真实形参实例化：{@code $name} / {@code ${name}} → 探针值。
     * 写侧形参改名或新增形参时 {@link #probeFor} 会硬失败，提醒同步探针表。
     */
    private static String instantiate(String template) {
        final StringBuffer out = new StringBuffer();
        final Matcher m = KOTLIN_TEMPLATE_VALUE.matcher(template);
        while (m.find()) {
            final String name = m.group(1) != null ? m.group(1) : m.group(2);
            m.appendReplacement(out, Matcher.quoteReplacement(probeFor(name)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** 形参名 → 探针值（探针值本身须保持非缺省，见类常量）。 */
    private static String probeFor(String paramName) {
        if ("port".equals(paramName)) {
            return String.valueOf(PROBE_PORT);
        }
        if ("logLevel".equals(paramName)) {
            return PROBE_LOG_LEVEL;
        }
        if ("stackMaxFrames".equals(paramName)) {
            return String.valueOf(PROBE_STACK_FRAMES);
        }
        if ("token".equals(paramName)) {
            return PROBE_TOKEN;
        }
        throw new AssertionError("写侧模板引用了未知形参「" + paramName + "」——新协议键请在 probeFor 与"
                + " honoredByReader 各补一行判据：" + WRITER_SOURCE);
    }

    /**
     * 写侧 {@code agentArgs()} 的返回模板原文。找不到锚点一律硬失败——「找不到就跳过」
     * 会把守卫变成空绿。
     */
    private static String writerTemplate() {
        final String src = readUtf8(repoFile(WRITER_SOURCE));
        final int sig = src.indexOf("String agentArgs(int port, String logLevel, int stackMaxFrames, String token)");
        assertTrue("写侧源文件里找不到 `String agentArgs(int port, String logLevel, int stackMaxFrames, String token)`"
                + "——守卫失去锚点，须同步更新本测试：" + WRITER_SOURCE, sig >= 0);
        final int ret = src.indexOf("return", sig);
        final int lineEnd = ret < 0 ? -1 : src.indexOf('\n', ret);
        final int semi = lineEnd < 0 ? -1 : src.lastIndexOf(';', lineEnd);
        assertTrue("写侧 agentArgs 的返回语句找不到（守卫失去锚点）：" + WRITER_SOURCE, ret > sig && semi > ret);
        final String expr = src.substring(ret + "return".length(), semi).trim();
        final StringBuilder tpl = new StringBuilder();
        for (String piece : expr.split("\\+")) {
            final String part = piece.trim();
            if (part.length() >= 2 && part.startsWith("\"") && part.endsWith("\"")) {
                tpl.append(part, 1, part.length() - 1);
            } else {
                tpl.append("${").append(part).append('}');
            }
        }
        final String template = tpl.toString();
        // 反斜杠写成 (char) 92：字符字面量写法在源码转义层容易出错，且本处判据只关心「有没有」
        assertTrue("写侧模板不得含转义（键解析口径只认平铺字面量）：" + template, template.indexOf((char) 92) < 0);
        assertTrue("写侧模板一个键都解析不出（守卫失去锚点，不得空绿）：" + template,
                !writerKeysOf(template).isEmpty());
        return template;
    }

    /** 读侧解析器源码原文（相对 agent 子项目根；找不到即硬失败）。 */
    private static String readerSource() {
        final File f = new File(READER_SOURCE);
        assertTrue("读侧源文件未找到（须在 agent 子项目目录下运行）：" + f.getAbsolutePath(), f.isFile());
        return readUtf8(f);
    }

    // ------------------------------------------------------------------
    // 正向：真实写侧产物 → 真实读侧解析器
    // ------------------------------------------------------------------

    /** 主断言：写侧下发的每个键读侧都真读进去了，且没有未登记的幽灵键。 */
    @Test
    public void 写侧下发的键_读侧全部认得_且无幽灵键() {
        final String template = writerTemplate();
        final List<String> drift = parityDrift(template, instantiate(template), realReader());
        assertTrue("agent 参数串两侧已漂移，共 " + drift.size() + " 处：\n" + join(drift), drift.isEmpty());
    }

    /** 实例化后的真实参数串形态（键序即写侧下发顺序；供排障时对照 IDE 日志里的 VM 选项）。 */
    @Test
    public void 写侧参数串实例化形态() {
        final String args = instantiate(writerTemplate());
        assertEquals("port=47801;logLevel=debug;stackFrames=37;token=" + PROBE_TOKEN, args);
    }

    /**
     * 真实读侧此刻认得的键清单（守卫覆盖面的快照）。改协议时这条会红——那是提醒：
     * 本类白名单/必填键/探针表与两条自证用例要跟着协议一起改，不是把断言改掉就完事。
     */
    @Test
    public void 读侧键清单快照() {
        assertEquals(Arrays.asList("port", "logLevel", "disable", "stackFrames", "token"), realReader().keys());
    }

    /**
     * 自证用的<b>固定参考样本</b>（协议的字面量副本）。自证用例刻意不用实时读真实源码的
     * {@link #realReader()} / {@link #writerTemplate()}：真实两侧一旦漂移，自证的「恰 N 处」会被
     * 连带污染，报出与自证目标无关的键，排障读数就混了。固定样本让红只落在该落的地方——
     * 真实漂移由主断言与键清单快照报，自证只证「判据对坏样本会红并点名」。
     * 改协议时同步这里（{@link #读侧键清单快照} 与 {@link #写侧参数串实例化形态} 会提醒）。
     */
    private static final String REFERENCE_TEMPLATE =
            "port=$port;logLevel=$logLevel;stackFrames=$stackMaxFrames;token=$token";
    private static final List<String> REFERENCE_READER_KEYS =
            Arrays.asList("port", "logLevel", "disable", "stackFrames", "token");

    /** 参考读侧：键清单取固定样本，行为仍取真解析器（自证要的是真解析器对坏串的真实反应）。 */
    private static Reader referenceReader() {
        return realReaderWithKeys(REFERENCE_READER_KEYS);
    }

    // ------------------------------------------------------------------
    // 自证：合成坏样本 → 同一判据函数 → 必须红并点名
    // （守卫对坏形态不红就是空绿；本节把「判据本身有效」钉死）
    // ------------------------------------------------------------------

    /** 自证 ①：写侧多出一个读侧不认识的键（如把 stackFrames 改名成 frames，或新增 sessions）。 */
    @Test
    public void 自证_写侧多出读侧不认识的键_必红并点名() {
        final String badTemplate = REFERENCE_TEMPLATE + ";frames=$stackMaxFrames";
        final List<String> drift = parityDrift(badTemplate, instantiate(badTemplate), referenceReader());

        assertEquals("写侧多出一个读侧不认得的键，必须恰报 1 处：" + join(drift), 1, drift.size());
        final String line = drift.get(0);
        assertTrue("漂移说明必须点名键「frames」：" + line, line.contains("「frames」"));
        assertTrue("漂移说明必须写明失效形态（读侧忽略）：" + line, line.contains("不认得"));
    }

    /**
     * 自证 ②：写侧删掉必填键 port。同一个键会同时触发两条判据——它是必填键（② 必填键缺失），
     * 且读侧认得而写侧不再下发（③ 幽灵键）——故读数是恰 2 处，且两处都点名「port」。
     */
    @Test
    public void 自证_写侧缺失必填键_必红并点名() {
        final String noPort = "logLevel=$logLevel;stackFrames=$stackMaxFrames;token=$token";
        final List<String> drift = parityDrift(noPort, instantiate(noPort), referenceReader());

        assertEquals("写侧缺必填键 port，必须恰报 2 处（必填键缺失 + 幽灵键）：" + join(drift),
                2, drift.size());
        assertTrue("必须点名键「port」：" + join(drift), anyContains(drift, "「port」"));
        assertTrue("必须报「必填键缺失」：" + join(drift), anyContains(drift, "必填键缺失"));
        assertTrue("必须报「幽灵键」：" + join(drift), anyContains(drift, "幽灵键"));
    }

    /** 自证 ③：读侧把 stackFrames 的键名改成 frames（源码与行为一起改，即「改名并重新编译」）。 */
    @Test
    public void 自证_读侧改了键名_必红并点名() {
        final List<String> drift = parityDrift(REFERENCE_TEMPLATE, instantiate(REFERENCE_TEMPLATE),
                readerWithRenamedKey("frames"));

        assertEquals("读侧改了 stackFrames 的键名，必须恰报 2 处（原键读侧不认得 + 新键是幽灵键）："
                + join(drift), 2, drift.size());
        assertTrue("必须点名写侧仍下发的「stackFrames」：" + join(drift), anyContains(drift, "「stackFrames」"));
        assertTrue("必须点名称读侧新键「frames」是幽灵键：" + join(drift),
                anyContains(drift, "「frames」") && anyContains(drift, "幽灵键"));
    }

    /**
     * 自证用坏读侧：真实读侧把 {@code stackFrames} 分支改名成 [newKey] 后的形态——
     * 用真解析器模拟：读侧只认 {@code <newKey>=}，写侧照旧下发的 {@code stackFrames=} 被当成未知键，
     * 于是栈帧上限回落缺省 24（把串里的 {@code <newKey>=} 转写成真解析器认得的 stackFrames=，
     * 其余原样——即「读侧的分支键名换了，别的没变」）。
     */
    private static Reader readerWithRenamedKey(final String newKey) {
        final List<String> keys = new ArrayList<String>(REFERENCE_READER_KEYS);
        keys.remove("stackFrames");
        keys.add(newKey);
        return new Reader() {
            @Override
            public int portOf(String args) {
                return AgentArgs.parse(args).getPort();
            }

            @Override
            public String logLevelOf(String args) {
                return AgentArgs.parse(args).getLogLevel();
            }

            @Override
            public int stackFramesOf(String args) {
                // 改名后的读侧只认 <newKey>=；写侧仍发 stackFrames=，于是回落缺省 24
                return AgentArgs.parse(args.replaceFirst(newKey + "=", "stackFrames=")).getStackMaxFrames();
            }

            @Override
            public String tokenOf(String args) {
                // token 分支未改名——与真实读侧同（自证只改 stackFrames 一个键）
                return AgentArgs.parse(args).getToken();
            }

            @Override
            public List<String> keys() {
                return keys;
            }
        };
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static boolean anyContains(List<String> lines, String needle) {
        for (String line : lines) {
            if (line.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static String join(List<String> lines) {
        final StringBuilder out = new StringBuilder();
        for (String line : lines) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(line);
        }
        return out.toString();
    }

    /** 从 user.dir 逐级上溯定位仓库内文件（agent 子项目测试的 cwd 是子项目目录，上一级才是仓库根）。 */
    private static File repoFile(String relPath) {
        final File here = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        File dir = here;
        for (int i = 0; i < 8 && dir != null; i++) {
            final File f = new File(dir, relPath);
            if (f.isFile()) {
                return f;
            }
            dir = dir.getParentFile();
        }
        throw new AssertionError("从 user.dir 逐级上溯 8 级仍未找到 " + relPath
                + "（cwd=" + here.getPath() + "）——本守卫须在完整检出内运行");
    }

    private static String readUtf8(File f) {
        final byte[] buf = new byte[(int) f.length()];
        int off = 0;
        try {
            final InputStream in = new FileInputStream(f);
            try {
                while (off < buf.length) {
                    final int n = in.read(buf, off, buf.length - off);
                    if (n < 0) {
                        break;
                    }
                    off += n;
                }
            } finally {
                in.close();
            }
        } catch (java.io.IOException e) {
            throw new AssertionError("读源码失败：" + f.getAbsolutePath(), e);
        }
        return new String(buf, 0, off, StandardCharsets.UTF_8);
    }
}
