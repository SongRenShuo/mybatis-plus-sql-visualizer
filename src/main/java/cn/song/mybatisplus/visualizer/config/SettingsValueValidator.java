// T-SyncK2JMaster183 自 master config/SettingsValueValidator.kt 移植
package cn.song.mybatisplus.visualizer.config;

import kotlin.text.Regex;
import kotlin.text.RegexOption;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * SQL 位形设置值校验器（T-SAF-08，settings-import.sql-fragment-unvalidated）。
 *
 * <p>背景与信任边界：设置到 SQL 的边界只有键级白名单（SettingsIO 导入合并、项目级
 * {@code .idea/mp-sql-visualizer-project.xml} 覆盖通道），值曾无任何内容校验，而渲染层
 * （SqlGenerator）按设计直通——SqlValue.Literal.raw / Condition.Raw.sqlText 原样渲染进
 * 语句文本。因此团队共享的设置文件或 VCS 共享的项目 XML 可以把任意 SQL 文本放进
 * WHERE 字面量、标识符与表名位置，翻转语句语义（如 {@code '0 OR 1=1'} 借 AND/OR 优先级把
 * 逻辑删除守卫翻成恒真）。</p>
 *
 * <p>本校验器在<b>单一实现源</b>上服务两条低信任读取路径：
 * <ol>
 *   <li>{@code SettingsIO.importFromJson}（设置文件导入）——校验失败的字段整体拒绝导入，
 *       并在异常消息中<b>逐字段</b>列出拒绝原因（不静默丢弃）；</li>
 *   <li>{@code ProjectPluginSettings.effectiveLogicDeleteValue}/{@code effectiveTablePrefix}/
 *       {@code effectiveTableSuffix}（项目级覆盖读取）——项目值未通过校验时 warn 回退全局值
 *       （覆盖被拒绝），合法值照常生效。</li>
 * </ol>
 *
 * <p>校验口径（fail-closed，宁可误伤奇异但无害的值）：
 * <ul>
 *   <li>标识符位（tenantColumnName/tablePrefix/tableSuffix）：{@code ^[A-Za-z_][A-Za-z0-9_$]*$}
 *       形状白名单；tablePrefix/tableSuffix 允许空串（= 无前缀/后缀的安全语义，出厂默认
 *       导出必须可往返）；tenantColumnName 必须非空且完整匹配。</li>
 *   <li>单字面量位（logicDeleteValue/tenantColumnDefault）：拒绝 SQL 注释序列（双连字符
 *       {@code --} 与斜杠星注释起结）、分号与裸 OR/AND 连接词（引号外的部分扫描，引号内文本
 *       视为字面量的一部分）。</li>
 *   <li>dataPermissionMockCondition：长度上限 + 注释/分号拒绝（该字段追加为原始 WHERE 片段）。</li>
 *   <li>dynamicTableNameRules pattern sanity：可编译 + 长度上限（运行时另有 BoundedRegex
 *       步数预算兜底，T-SAF-25）。</li>
 * </ul>
 *
 * <p>master 的 {@code object SettingsValueValidator} 的 Java 承载（全 static）。
 * 嵌套 {@code data class Violation} 落 record（访问器无 get 前缀）。</p>
 */
public final class SettingsValueValidator {

    private SettingsValueValidator() {
    }

    /** 标识符形状白名单。 */
    private static final Regex IDENTIFIER = new Regex("^[A-Za-z_][A-Za-z0-9_$]*$");

    /** 裸 OR/AND 连接词（对去引号后的文本做词边界扫描）。 */
    private static final Regex OR_OR_AND = new Regex("\\b(?:OR|AND)\\b", RegexOption.IGNORE_CASE);

    /** dataPermissionMockCondition 长度上限（原始 WHERE 片段，无需更长）。 */
    public static final int MAX_MOCK_CONDITION_LENGTH = 512;

    /** 动态表名规则 pattern/replacement 长度上限。 */
    public static final int MAX_RULE_PATTERN_LENGTH = 256;

    /**
     * 单字段校验结论。
     *
     * @param field  被拒字段名
     * @param reason 拒绝原因（进导入报告 / warn 日志）
     */
    public record Violation(@NotNull String field, @NotNull String reason) {
    }

    /** logicDeleteValue：单字面量。 */
    @Nullable
    public static Violation checkLogicDeleteValue(@NotNull String value) {
        return checkLiteralValue("logicDeleteValue", value);
    }

    /** tenantColumnDefault：单字面量。 */
    @Nullable
    public static Violation checkTenantColumnDefault(@NotNull String value) {
        return checkLiteralValue("tenantColumnDefault", value);
    }

    /** tenantColumnName：非空标识符形状。 */
    @Nullable
    public static Violation checkTenantColumnName(@NotNull String value) {
        return checkIdentifier("tenantColumnName", value, false);
    }

    /** tablePrefix：标识符形状（空串放行 = 无前缀）。 */
    @Nullable
    public static Violation checkTablePrefix(@NotNull String value) {
        return checkIdentifier("tablePrefix", value, true);
    }

    /** tableSuffix：标识符形状（空串放行 = 无后缀）。 */
    @Nullable
    public static Violation checkTableSuffix(@NotNull String value) {
        return checkIdentifier("tableSuffix", value, true);
    }

    /** dataPermissionMockCondition：长度上限 + 注释/分号拒绝。 */
    @Nullable
    public static Violation checkDataPermissionMockCondition(@NotNull String value) {
        if (value.length() > MAX_MOCK_CONDITION_LENGTH) {
            return new Violation(
                    "dataPermissionMockCondition",
                    "长度 " + value.length() + " 超上限 " + MAX_MOCK_CONDITION_LENGTH);
        }
        return rejectCommentOrSemicolon("dataPermissionMockCondition", value);
    }

    /** 动态表名规则 pattern sanity：长度上限 + 可编译（规则关闭时跳过）。 */
    @Nullable
    public static Violation checkTableNameRulePattern(@NotNull TableNameRule rule) {
        if (!rule.isEnabled() || rule.getPattern().isBlank()) return null;
        if (rule.getPattern().length() > MAX_RULE_PATTERN_LENGTH) {
            return new Violation(
                    "dynamicTableNameRules",
                    "pattern 长度 " + rule.getPattern().length() + " 超上限 " + MAX_RULE_PATTERN_LENGTH
                            + "：" + abbreviate(rule.getPattern()));
        }
        // master 侧 runCatching { Regex(rule.pattern) } 的降级面：模式编译只可能抛 PatternSyntaxException
        // （RuntimeException 子类），故落 catch(RuntimeException) —— 与 runCatching 的降级后果一致，
        // 且不新增 catch(Throwable) 站点（免动 fatal 守卫基线）。
        try {
            new Regex(rule.getPattern());
        } catch (RuntimeException e) {
            return new Violation("dynamicTableNameRules",
                    "pattern 不可编译：" + abbreviate(rule.getPattern()) + "（" + e.getMessage() + "）");
        }
        return null;
    }

    // ------------------------------------------------------------------

    @Nullable
    private static Violation checkIdentifier(String field, String value, boolean allowBlank) {
        if (value.isEmpty()) {
            return allowBlank ? null : new Violation(field, "不允许为空（需为合法标识符）");
        }
        if (!IDENTIFIER.matches(value)) {
            return new Violation(field, "非标识符形状（白名单 ^[A-Za-z_][A-Za-z0-9_$]*$）：" + abbreviate(value));
        }
        return null;
    }

    @Nullable
    private static Violation checkLiteralValue(String field, String value) {
        Violation rejected = rejectCommentOrSemicolon(field, value);
        if (rejected != null) return rejected;
        // 裸 OR/AND 连接词扫描：按单引号分段（奇数段在引号内，属字面量文本），只扫引号外
        String outsideQuotes = joinEvenSegments(splitOnChar(value, '\''));
        if (OR_OR_AND.containsMatchIn(outsideQuotes)) {
            return new Violation(field, "含裸 OR/AND 连接词（须为单字面量）：" + abbreviate(value));
        }
        return null;
    }

    @Nullable
    private static Violation rejectCommentOrSemicolon(String field, String value) {
        String offender;
        if (value.contains("--")) {
            offender = "--";
        } else if (value.contains("/*")) {
            offender = "/*";
        } else if (value.contains("*/")) {
            offender = "*/";
        } else if (value.contains(";")) {
            offender = ";";
        } else {
            offender = null;
        }
        if (offender == null) return null;
        return new Violation(field, "含 SQL 注释/分号（" + offender + "）：" + abbreviate(value));
    }

    /** Kotlin {@code split(delimiter)} 语义：保留空段（含尾部空段），与 Java 的 String.split 不同。 */
    private static List<String> splitOnChar(String value, char delimiter) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == delimiter) {
                parts.add(value.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(value.substring(start));
        return parts;
    }

    /** Kotlin {@code filterIndexed { i, _ -> i % 2 == 0 }.joinToString(" ")}。 */
    private static String joinEvenSegments(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (int i = 0; i < parts.size(); i += 2) {
            if (!first) sb.append(' ');
            first = false;
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    @NotNull
    private static String abbreviate(@NotNull String value) {
        return abbreviate(value, 64);
    }

    @NotNull
    private static String abbreviate(@NotNull String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
