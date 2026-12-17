// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/KtDaoHqlTextDetector.kt 移植
package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlInfo;
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator;
import cn.song.mybatisplus.visualizer.psi.jpa.HqlParameter;
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource;
import com.intellij.psi.PsiFile;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Kotlin 自定义 DAO HQL 的<b>纯文本</b>认领器（T-KotlinDaoHqlShortcut，光标入口）。
 *
 * <h2>为什么是纯文本</h2>
 *
 * <p>actions 层 ConvertToSqlAction 注册在主 {@code plugin.xml}，Java-only 环境
 * 无条件加载；Kotlin PSI 门控实现（{@code CustomDaoHqlKotlinLocator}，跨车道 A/主控承载）只在
 * {@code kotlin-optional.xml} 下加载。主 Action 若直接引用 Kotlin PSI，Kotlin 插件缺席即
 * {@code NoClassDefFoundError}。本类照 {@link KtWrapperDetector} 的安全模式：<b>只看文件扩展名 + 源码文本</b>，
 * 零 Kotlin PSI、零 Kotlin 插件依赖。</p>
 *
 * <h2>与 gutter 版的分工</h2>
 *
 * <p>gutter 侧 {@code CustomDaoHqlKotlinLocator} 用 Kotlin PSI 解析局部变量 / {@code +} 拼接；光标侧只取最小子集
 * （调用名邻近行的字面量字符串首参）。两边共用 {@link CustomDaoHqlLocator} 的名字启发与 HQL 内容启发，
 * 认领口径同源；产物 {@link CustomDaoHqlInfo} 形态也对齐（{@code method=null} / {@code paramSource=NONE}）。
 * 渲染仍统一走 SqlPreviewService.previewCustomDaoHqlInfo，不复制第二份转换实现。</p>
 */
public final class KtDaoHqlTextDetector {

    /** {@code qualifier.method(} 调用形态（qualifier 与 method 都是简单标识符，允许中间空白）。 */
    private static final Pattern CALL_PATTERN = Pattern.compile("\\b([A-Za-z_]\\w*)\\s*\\.\\s*([A-Za-z_]\\w*)\\s*\\(");

    /** 首参字面量字符串：{@code "..."}，转义字符按源码原样保留（不对齐运行期转义，见 gutter 版同口径）。 */
    private static final Pattern STRING_ARG_PATTERN = Pattern.compile("^\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*");

    private KtDaoHqlTextDetector() {
    }

    /**
     * 从光标处认领 Kotlin 自定义 DAO HQL。
     *
     * @param file   光标所在 PSI 文件（只按扩展名判语言，不读 Kotlin PSI）
     * @param offset 编辑器偏移（来自光标 leaf 的 {@code textOffset}）
     * @return 认领产物；未认领返回 null
     */
    public static @Nullable CustomDaoHqlInfo detectAt(@NotNull PsiFile file, int offset) {
        var virtualFile = file.getVirtualFile();
        String extension = virtualFile != null ? virtualFile.getExtension() : null;
        if (!"kt".equals(extension) && !"kts".equals(extension)) return null;
        String text = file.getText();
        if (text == null) return null;
        if (offset < 0 || offset > text.length()) return null;

        List<String> lines = new ArrayList<>();
        text.lines().forEach(lines::add);
        if (lines.isEmpty()) return null;
        int caretLine = 0;
        for (int i = 0; i < offset && i < text.length(); i++) {
            if (text.charAt(i) == '\n') caretLine++;
        }
        // 光标在调用名或 HQL 字符串上命中当前行；跨行拼接的相邻行也纳入，但不扫整个文件。
        int from = Math.max(0, caretLine - 1);
        int to = Math.min(lines.size() - 1, caretLine + 1);
        for (int lineIndex = from; lineIndex <= to; lineIndex++) {
            String line = lines.get(lineIndex);
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("//")) continue;
            Matcher callMatcher = CALL_PATTERN.matcher(line);
            while (callMatcher.find()) {
                String qualifier = callMatcher.group(1);
                String method = callMatcher.group(2);
                // 名字层先判（DAO 后缀 / Query 关键字），复用 Java 侧单一事实源。
                if (!CustomDaoHqlLocator.nameHeuristicMatches(method, qualifier)) continue;
                Matcher argMatcher = STRING_ARG_PATTERN.matcher(line.substring(callMatcher.end()));
                if (!argMatcher.find()) continue;
                String hql = argMatcher.group(1);
                if (hql.isBlank()) continue;
                // 内容层后判（FROM Entity / SELECT … FROM / UPDATE … SET / DELETE … FROM）。
                if (!CustomDaoHqlLocator.hqlContentMatches(hql)) continue;
                List<HqlParameter> parameters = new ArrayList<>();
                for (String name : CustomDaoHqlLocator.namedParamNamesOf(hql)) {
                    parameters.add(new HqlParameter(name, "", false));
                }
                return new CustomDaoHqlInfo(
                        hql,
                        true,
                        CustomDaoHqlLocator.entityNameOf(hql),
                        parameters,
                        null,
                        ParamSource.NONE
                );
            }
        }
        return null;
    }
}
