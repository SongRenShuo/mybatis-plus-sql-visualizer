// T-SyncK2JMaster309 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/update/UpdateZipGuard.kt 移植
package cn.song.mybatisplus.visualizer.update;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 自更新包解压有界化守卫（T-UpdateZipBounds，O-29，DBX b0d30e6 有界解压吸收）。
 *
 * <p>解压面的两个经典风险与「来源可信」正交：①zip bomb（高压缩比撑爆磁盘/内存）；②条目头
 * 声明大小与实际不符（谎报小头解出巨量字节——JVM zip 读取器不按声明大小截断输出）。
 * 本插件更新 zip 的真解压由平台执行（动态装载/重启安装），插件侧职责是<b>把异常包拦在
 * 平台解压器之前</b>：中央目录三重上限 + 逐条目「头声明值 +1 字节」截断读取（读到第
 * declared+1 字节即判定头谎报，快速失败）。
 *
 * <p>常量按实际包体量级 ×10 余量（2026-09-17 实测 beta.4 包：5 条目 / 解压 7.3MB / 最大
 * 条目插件 jar 3.4MB），超限错误信息含实际值便于调参；未来包体自然增长触发误杀时
 * 调常量即可（单一定义点）。
 */
public final class UpdateZipGuard {

    /** Kotlin internal object 单例等价。 */
    public static final UpdateZipGuard INSTANCE = new UpdateZipGuard();

    private UpdateZipGuard() {
    }

    /** 条目数上限（实测 5 → ×10 余量取 64）。 */
    public static final int MAX_ENTRIES = 64;

    /** 单条目解压字节上限（实测最大 3.4MB → 64MB）。 */
    public static final long MAX_SINGLE_UNCOMPRESSED_BYTES = 64L * 1024 * 1024;

    /** 全包解压字节上限（实测 7.3MB → 128MB）。 */
    public static final long MAX_TOTAL_UNCOMPRESSED_BYTES = 128L * 1024 * 1024;

    /**
     * 守卫结论：{@link Ok} 放行；{@link Reject} 携带面向日志与用户的原因（含实际值）。
     *
     * <p>permits 子句省略（对齐 master Kotlin {@code sealed interface GuardResult} 的隐式许可）：
     * 两个子类型都声明在同一编译单元内，Java 由编译器隐式推断为许可子类——显式写
     * {@code permits Ok, Reject} 时简单名在 permits 子句作用域内解析不到嵌套类型，javac 报
     * 「找不到符号: 类 Ok」并连带把 Ok/Reject 判成非许可子类。
     */
    public sealed interface GuardResult {

        /** 放行（Kotlin data object 等价单例）。 */
        final class Ok implements GuardResult {
            public static final Ok INSTANCE = new Ok();
            private Ok() {
            }
        }

        /**
         * 拒绝。
         *
         * @param reason 面向日志与用户的原因（含实际值）
         */
        record Reject(String reason) implements GuardResult {
        }
    }

    /**
     * 条目名安全检查（SEC-04）：拒绝解压面危险的条目名——
     * ①绝对路径（{@code /} 开头或 Windows 盘符 {@code X:} 前缀）；
     * ②含 {@code ..} 段（zip-slip 穿目录）；
     * ③含反斜杠（Windows 解压器按路径分隔符展开成越目录条目；{@code PluginPackageOwnership} 的
     *    归一化是<b>读取面</b>容错，安装守卫按原样拒绝——本插件发布包一律 {@code /} 分隔）；
     * ④Windows 保留名（CON/PRN/AUX/NUL/COM1-9/LPT1-9，含带扩展名形态如 {@code CON.txt}——
     *    Windows 解压到这类名字会落到设备文件或直接失败）；
     * ⑤尾随点/空格（Windows 会静默剥离，形成与清单/校验不一致的落盘名）。
     *
     * <p>④⑤<b>逐段</b>判定（不止首段）：Windows 对每个路径分量都按设备名解析、都静默剥离尾随点
     * 空格——{@code lib/CON/x.jar} 里的目录 {@code CON} 一样会被设备名劫走（解压当场失败留半装态），
     * {@code lib/x./y.jar} 的落盘名同样与清单不符。</p>
     *
     * <p>每条独立判定并给出可读原因；名字先整体按 {@code \n}/{@code \r}/{@code \u0000} 拒（zip 规范允许 UTF-8
     * 名字里出现控制符，文件系统层不可落盘）。</p>
     *
     * @return null = 通过；否则为拒绝原因（不含条目名前缀，由调用方统一拼 {@code entry 'name'}）
     */
    public static String entryNameViolation(String name) {
        if (name.isEmpty()) return "empty entry name";
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch == '\n' || ch == '\r' || ch == '\u0000') {
                return "entry name contains control characters";
            }
        }
        if (name.startsWith("/")) return "absolute path entry (leading /)";
        // Windows 盘符：`X:` 形态（盘符段必为单字母 + 冒号；放行带引号的普通名字与含 `/` 的段）
        if (name.length() >= 2 && Character.isLetter(name.charAt(0)) && name.charAt(1) == ':') {
            return "drive-letter absolute path entry (Windows)";
        }
        for (String part : name.split("/", -1)) {
            if (part.equals("..")) return "zip-slip path traversal entry (.. segment)";
        }
        if (name.indexOf('\\') >= 0) return "backslash entry name (Windows path separator)";
        // Windows 保留名 / 尾随点空格：逐段（空段跳过——`a//b` 的中间段与目录条目末尾 `/`
        // 产生的尾段都不是路径分量）；保留名剥掉最后一个扩展名后精确比对（大小写不敏感——
        // Windows 文件名不区分大小写）
        for (String segment : name.split("/", -1)) {
            if (segment.isEmpty()) continue;
            int lastDot = segment.lastIndexOf('.');
            String stem = lastDot < 0 ? segment : segment.substring(0, lastDot);
            if (WINDOWS_RESERVED_NAMES.contains(stem.toUpperCase(java.util.Locale.ROOT))) {
                return "Windows reserved device name entry (\"" + segment + "\")";
            }
            char lastChar = segment.charAt(segment.length() - 1);
            if (lastChar == '.' || lastChar == ' ') {
                return "entry name has a path segment ending with dot/space (Windows strips it silently)";
            }
        }
        return null;
    }

    /** Windows 保留设备名（不分大小写；COM/LPT 按个位数 1-9 全列）。 */
    private static final java.util.Set<String> WINDOWS_RESERVED_NAMES = buildWindowsReservedNames();

    private static java.util.Set<String> buildWindowsReservedNames() {
        java.util.Set<String> names = new java.util.HashSet<>();
        names.addAll(java.util.List.of("CON", "PRN", "AUX", "NUL"));
        for (int i = 1; i <= 9; i++) {
            names.add("COM" + i);
            names.add("LPT" + i);
        }
        return names;
    }

    /**
     * 有界校验更新包：中央目录计数/总量/单条目三重上限 + 逐条目有界读取防头谎报。
     *
     * <p>头谎报机制说明（java.util.zip 实现差异）：「声明小实际大」的暴露形态因 JDK 而异——
     * 本机 JBR17 实测为读超声明字节（截断读取命中），部分实现按声明截断+CRC 校验以读取
     * 异常暴露——故逐条目读取的<b>异常</b>与<b>读超声明+1</b>两条路都判拒；声明缺失（-1）的
     * 罕见形态按单条目上限截断读（实际读取仍有界）。全程解压量有界
     * （≤ {@link #MAX_TOTAL_UNCOMPRESSED_BYTES} + 每条目 1 字节探针），恶意包最坏代价 = 有界的
     * CPU/内存；正常包一次全量解压（更新链一次性动作，~10MB 级）。目录条目不读流。
     *
     * @return {@link GuardResult.Ok} 或 {@link GuardResult.Reject}（原因可读，含实际值）
     */
    public static GuardResult check(Path zip) {
        try {
            try (ZipFile zf = new ZipFile(zip.toFile())) {
                List<ZipEntry> entries = new ArrayList<>();
                java.util.Enumeration<? extends ZipEntry> it = zf.entries();
                while (it.hasMoreElements()) {
                    ZipEntry e = it.nextElement();
                    if (!e.isDirectory()) entries.add(e);
                }
                if (entries.size() > MAX_ENTRIES) {
                    return new GuardResult.Reject(
                            "too many entries: " + entries.size() + " > " + MAX_ENTRIES);
                }
                long total = 0L;
                for (ZipEntry entry : entries) {
                    // SEC-04 条目名安全：绝对路径 / .. / 反斜杠 / 盘符 / Windows 保留名 / 尾随点空格，
                    // 与三重上限同一遍历（目录条目另在下方全量名单里过名检——目录名同样能被
                    // zip-slip/保留名劫持）
                    String nameViolation = entryNameViolation(entry.getName());
                    if (nameViolation != null) {
                        return new GuardResult.Reject("entry '" + entry.getName() + "': " + nameViolation);
                    }
                    long declared = entry.getSize();
                    if (declared > MAX_SINGLE_UNCOMPRESSED_BYTES) {
                        return new GuardResult.Reject(
                                "entry '" + entry.getName() + "' declares " + declared
                                        + " bytes > single-entry cap " + MAX_SINGLE_UNCOMPRESSED_BYTES);
                    }
                    total += Math.max(declared, 0);
                    if (total > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                        return new GuardResult.Reject(
                                "declared total " + total + " bytes > total cap " + MAX_TOTAL_UNCOMPRESSED_BYTES);
                    }
                }
                // 目录条目（上面 filter 掉的）同样过名检：`..` 段目录、保留名目录照样能在解压面作恶
                java.util.Enumeration<? extends ZipEntry> allEntries = zf.entries();
                while (allEntries.hasMoreElements()) {
                    ZipEntry entry = allEntries.nextElement();
                    if (!entry.isDirectory()) continue;
                    String nameViolation = entryNameViolation(entry.getName());
                    if (nameViolation != null) {
                        return new GuardResult.Reject("entry '" + entry.getName() + "': " + nameViolation);
                    }
                }
                // 逐条目有界读取：读超「声明值+1」判谎报；读取异常（size/CRC 不一致——ZipFile
                // 按声明截断+CRC 校验，谎报头的实际暴露形态）同样判拒，绝不让异常包过闸
                for (ZipEntry entry : entries) {
                    long cap = entry.getSize() >= 0 ? entry.getSize() + 1 : MAX_SINGLE_UNCOMPRESSED_BYTES + 1;
                    String lie = null;
                    Throwable readError = null;
                    try {
                        long read = 0L;
                        try (InputStream stream = zf.getInputStream(entry)) {
                            byte[] buf = new byte[64 * 1024];
                            while (true) {
                                int n = stream.read(buf);
                                if (n < 0) break;
                                read += n;
                                if (read > cap) {
                                    lie = "lies about size: declared " + entry.getSize() + " bytes "
                                            + "but more data follows";
                                    break;
                                }
                            }
                        }
                    } catch (Throwable t) {
                        readError = t;
                    }
                    if (lie != null) {
                        return new GuardResult.Reject("entry '" + entry.getName() + "' " + lie);
                    }
                    if (readError != null) {
                        return new GuardResult.Reject(
                                "entry '" + entry.getName() + "' unreadable (size/CRC mismatch — likely lying "
                                        + "header or truncated data): " + readError.getMessage());
                    }
                }
                return GuardResult.Ok.INSTANCE;
            }
        } catch (Throwable t) {
            return new GuardResult.Reject("zip guard read failed: " + t.getMessage());
        }
    }
}
