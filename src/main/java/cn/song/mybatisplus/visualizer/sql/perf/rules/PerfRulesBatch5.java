// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/perf/rules/PerfRulesBatch5.kt 整文件移植
package cn.song.mybatisplus.visualizer.sql.perf.rules;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.perf.DialectAwarePerfRule;
import cn.song.mybatisplus.visualizer.sql.perf.PerfContext;
import cn.song.mybatisplus.visualizer.sql.perf.PerfRule;
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity;
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning;

import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.util.TablesNamesFinder;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 第五批性能规则（方言感知 + 规模硬限，T-ParamLimit / D272）。
 *
 * <p>与第四批的差别只是<b>动机</b>：第四批处理「写法是否被方言接受」，本批处理「规模是否越方言硬限」。
 * 实现范式完全沿用 {@link DialectAwarePerfRule}（AST 优先、ast==null 降级正则、无方言上下文不报）。</p>
 *
 * <p>规则清单：
 * <ul>
 *   <li>{@code param_limit_exceeded}：单个 {@code IN (...)} 列表的项数超过目标方言的硬限
 *       （Oracle 系 1000 / SQL Server 2100 / PG 族 65535），超限在真机是<b>运行时直接报错</b>而非变慢。</li>
 * </ul></p>
 */
public final class PerfRulesBatch5 {

    /** 单例（兼容 Kotlin {@code object} 语义）。 */
    @NotNull
    public static final PerfRulesBatch5 INSTANCE = new PerfRulesBatch5();

    /** 所有第五批规则实例。 */
    @NotNull
    public static final List<PerfRule> all = List.of(
            ParamLimitRule.INSTANCE
    );

    private PerfRulesBatch5() {
    }

    /**
     * 各方言的 {@code IN} 列表项数硬限。
     *
     * <p>⚠️ <b>key 必须是 {@link cn.song.mybatisplus.visualizer.sql.Dialect#getName()} 的真实字面量</b>：
     * 达梦与人大金仓的名字带<b>全角括号</b>（{@code DM（达梦）} / {@code KingBase（人大金仓）}），SQL Server 中间是
     * 空格。写成短名 {@code "DM"} / {@code "KingBase"} 会让规则<b>静默永不触发</b>，而且测试若同样写错还会绿
     * （空绿）。{@code ParamLimitDialectNameTest} 从
     * {@link cn.song.mybatisplus.visualizer.sql.DialectRegistry#dialects()} 遍历取真名钉住本表。</p>
     *
     * <p>不在表内 = 该方言无明确 {@code IN} 列表项数硬限（MySQL / MariaDB / OceanBase / H2 / SQLite /
     * GoldenDB / HighGo / Vastbase），不报。</p>
     */
    static final Map<String, Integer> IN_LIST_LIMIT = Map.of(
            "Oracle", 1000,
            "DM（达梦）", 1000,
            "KingBase（人大金仓）", 1000,
            "SQL Server", 2100,
            "PostgreSQL", 65535,
            "openGauss", 65535,
            "GaussDB", 65535
    );

    /** 测试跨包读取限值表的只读入口（k2j 互操作：Kotlin 顶层 const 已落 Java 包级字段）。 */
    public static Map<String, Integer> inListLimitForTest() {
        return IN_LIST_LIMIT;
    }

    /**
     * 硬限<b>未经真机取证</b>的方言（计划 §六.4）：达梦与人大金仓是 Oracle 兼容模式，1000 这个数
     * 大概率一致，但没有真机读数。先降为 WARN，等真机验证再升档——与其用 ERROR 假装确定，
     * 不如用 WARN 明确说出「这条限制我们没验过」。
     */
    static final Set<String> UNVERIFIED_LIMIT_DIALECTS = Set.of("DM（达梦）", "KingBase（人大金仓）");

    /** 跨包测试只读入口：未经真机取证的方言集合。 */
    public static Set<String> unverifiedLimitDialectsForTest() {
        return UNVERIFIED_LIMIT_DIALECTS;
    }

    /**
     * {@code param_limit_exceeded}：单个 {@code IN (...)} 列表项数超过目标方言硬限 → 告警。
     *
     * <p><b>只报告不改写</b>：与 {@code PerfRulesBatch4.DialectQuoteMismatchRule} 同口径——插件渲染的是
     * MyBatis-Plus 真实发出的 SQL，把 1001 个参数「悄悄拆成两批」会让预览偏离真机。拆批是用户的
     * 架构决策（事务边界、性能曲线都变），不该由静态检查代劳。</p>
     *
     * <p>判定路径：
     * <ul>
     *   <li><b>AST 优先</b>：用 {@link TablesNamesFinder} 遍历整树收集每个 {@link InExpression}，取其右值里的列表长度
     *       （见 {@link #inListSize}）。{@code IN (SELECT …)} 的右值是 {@code ParenthesedSelect} 而非列表，天然不算参数；
     *       字符串字面量里的 {@code IN (1,2,3)} 不是节点，天然不误伤。</li>
     *   <li><b>降级（ast == null）</b>：先剥离字符串字面量与注释，再正则扫 {@code IN <spaces> (}，排除
     *       {@code IN (SELECT}（子查询），按顶层逗号计数。</li>
     * </ul></p>
     *
     * <p>严重度三档：
     * <ul>
     *   <li>AST + 方言有明确硬限 + 已真机取证 + 超出 → <b>ERROR</b>（真机确定会失败）；</li>
     *   <li>AST + 方言硬限存在但<b>未真机取证</b>（达梦 / 金仓）+ 超出 → <b>WARN</b>（文案带前提）；</li>
     *   <li>降级路径（正则计数可能不准）+ 超出 → <b>WARN</b>；</li>
     *   <li>方言无明确硬限 / 无方言上下文 → <b>不报</b>。</li>
     * </ul>
     * 命中时<b>至多一条</b>告警，报全语句最大的那个 {@code IN} 列表（用户一次只需改一处）。</p>
     */
    public static final class ParamLimitRule implements DialectAwarePerfRule {

        @NotNull
        public static final ParamLimitRule INSTANCE = new ParamLimitRule();

        private ParamLimitRule() {
        }

        @Override
        @NotNull
        public String getRuleId() {
            return "param_limit_exceeded";
        }

        /** 无方言上下文的降级：不做判定（{@link DialectAwarePerfRule} 契约要求实现，语义即「不报」）。 */
        @Override
        @NotNull
        public List<PerfWarning> check(@NotNull String sql, @Nullable Statement ast) {
            return List.of();
        }

        @Override
        @NotNull
        public List<PerfWarning> check(@NotNull PerfContext ctx) {
            try {
                return evaluate(ctx);
            } catch (Exception e) {
                // 规则隔离：契约明写「不得上抛」。正则回溯、栈溢出以外的异常都吞掉返回空。
                return List.of();
            }
        }

        private static List<PerfWarning> evaluate(PerfContext ctx) {
            Dialect dialect = ctx.dialect();
            if (dialect == null) return List.of();
            Integer limitBoxed = IN_LIST_LIMIT.get(dialect.getName());
            if (limitBoxed == null) return List.of();
            int limit = limitBoxed;

            boolean fromAst = ctx.ast() != null;
            int maxSize = fromAst
                    ? maxInListSizeFromAst(ctx.ast())
                    : maxInListSizeFromText(ctx.sql());
            if (maxSize <= limit) return List.of();

            boolean unverified = UNVERIFIED_LIMIT_DIALECTS.contains(dialect.getName());
            PerfSeverity severity = (fromAst && !unverified) ? PerfSeverity.ERROR : PerfSeverity.WARN;
            String messageKey;
            if (unverified) {
                // 未真机取证：文案必须自曝「这条限制没验过」，否则用户会把 ERROR/WARN 当同等可信
                messageKey = "perf.param_limit_exceeded_unverified";
            } else if (!fromAst) {
                messageKey = "perf.param_limit_exceeded_regex";
            } else {
                messageKey = "perf.param_limit_exceeded";
            }
            return List.of(new PerfWarning(
                    // master 语义：Kotlin 属性 `ruleId`（实例态）——evaluate 是 static，经 INSTANCE 取
                    // 不可变单例的 ruleId（getRuleId() 纯常量返回，无状态依赖）。
                    ParamLimitRule.INSTANCE.getRuleId(),
                    severity,
                    messageKey,
                    List.of(String.valueOf(maxSize), dialect.getName(), String.valueOf(limit))));
        }
    }

    // ------------------------------------------------------------------
    // AST 路径
    // ------------------------------------------------------------------

    /**
     * 收集整树所有 {@link InExpression}，返回其中最大的列表项数；无列表形态时返回 -1。
     *
     * <p>用 {@link TablesNamesFinder} 驱动整树遍历（它实现了 SELECT / 表达式 / 列 / 表等全部访问面，
     * 见第四批同款用法），只覆写 {@code visit} 取 IN 节点——子查询、JOIN ON、HAVING、CASE WHEN、
     * UPDATE SET 里的 IN 都在遍历范围内（探针实测）。</p>
     */
    private static int maxInListSizeFromAst(@NotNull Statement ast) {
        InExpressionCollector collector = new InExpressionCollector();
        collector.getTables(ast);
        return collector.maxSize;
    }

    private static final class InExpressionCollector extends TablesNamesFinder<Object> {
        int maxSize = -1;

        @Override
        public <S> Object visit(InExpression inExpression, S context) {
            int size = inListSize(inExpression.getRightExpression());
            if (size > maxSize) maxSize = size;
            return super.visit(inExpression, context);
        }
    }

    /**
     * 取 {@code IN} 右值里列表的项数；右值不是列表（{@code IN (SELECT …)}）返回 -1。
     *
     * <p><b>必须沿着 AND / OR 向左解包</b>——实测（JSqlParser 5.3）：
     * {@code WHERE id IN (?,?,?) AND deleted = 0} 的 {@code InExpression.getRightExpression()} 不是列表，而是
     * {@link AndExpression}，列表藏在它的<b>左</b>分支里；右分支 {@code deleted = 0} 是普通谓词。只判
     * {@code right is ExpressionList} 会让<b>最常见的「IN + 其它条件」形态静默漏报</b>（探针读数见计划
     * 实施记录）。左分支再套 AND/OR 时继续向左，直到拿到列表或别的节点。</p>
     *
     * <p>为什么只往左：{@code getRightExpression()} 的语义是「IN 之后紧跟的那一段」，语法上 IN 的列表
     * 必然在段的<b>最左</b>；右侧全是后续谓词。行值 IN {@code (a,b) IN ((1,2),(3,4))} 的左值是列表，
     * 右值仍是列表，不受影响。</p>
     */
    private static int inListSize(@Nullable Expression right) {
        Expression expr = right;
        int guard = 0;
        while (expr != null && guard++ < AND_UNWRAP_GUARD) {
            if (expr instanceof ExpressionList<?>) {
                return ((ExpressionList<?>) expr).size();
            } else if (expr instanceof AndExpression) {
                expr = ((AndExpression) expr).getLeftExpression();
                continue;
            } else if (expr instanceof OrExpression) {
                expr = ((OrExpression) expr).getLeftExpression();
                continue;
            } else {
                return -1;
            }
        }
        return -1;
    }

    /** 解包深度上限（防御异常 AST 造成的环；正常 SQL 的谓词嵌套远低于此）。 */
    private static final int AND_UNWRAP_GUARD = 64;

    // ------------------------------------------------------------------
    // 降级路径（ast == null）
    // ------------------------------------------------------------------

    /**
     * 正则降级路径：剥离单引号字符串字面量与注释后，扫每个 {@code IN (}，取其括号内顶层逗号数 + 1。
     *
     * <p>{@code IN (SELECT …)} 必须排除——那是子查询，括号里的逗号不是参数分隔。只报 WARN（正则可能
     * 因换行、嵌套括号、{@code IN((…))} 等形态数错）。</p>
     */
    private static int maxInListSizeFromText(@NotNull String sql) {
        String stripped = stripLiteralsAndComments(sql);
        int max = -1;
        Matcher m = IN_LIST_PATTERN.matcher(stripped);
        while (m.find()) {
            String inner = m.group(1);
            // 子查询不是参数列表：`IN (SELECT a, b FROM t)` 的逗号是投影分隔，不是参数分隔
            if (isSubqueryList(inner)) continue;
            int size = topLevelItemCount(inner);
            if (size > max) max = size;
        }
        return max;
    }

    /** 括号内顶层项数：顶层逗号数 + 1；空内容算 0。 */
    private static int topLevelItemCount(@NotNull String inner) {
        String trimmed = inner.trim();
        if (trimmed.isEmpty()) return 0;
        int depth = 0;
        int count = 1;
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '(' || ch == '[') {
                depth++;
            } else if (ch == ')' || ch == ']') {
                depth--;
            } else if (ch == ',' && depth == 0) {
                count++;
            }
        }
        return count;
    }

    /**
     * 逐字符剥离：单引号字符串（含两个连写单引号的转义）与双引号字符串、双连字符行注释、
     * 以及成对星号包裹的块注释。
     *
     * <p>双引号也要剥：{@code SELECT "IN (1,2,3)" FROM t} 这类标识符、以及 Oracle 系的引号标识符，
     * 剥掉后不会误判。与第三/四批的剥离函数同口径（那里只要单引号，因为标识符引号本身是
     * 检测对象；本批引号内容一律不参与计数）。</p>
     */
    private static String stripLiteralsAndComments(@NotNull String sql) {
        StringBuilder sb = new StringBuilder(sql.length());
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"') {
                char quote = c;
                i++;
                while (i < n) {
                    if (sql.charAt(i) == quote) {
                        // 连写两个同种引号是转义（SQL 标准对单引号成立；双引号同理保守处理）
                        if (i + 1 < n && sql.charAt(i + 1) == quote) {
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    i++;
                }
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                while (i < n && sql.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) i++;
                if (i + 1 < n) i += 2;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    /**
     * {@code IN} + 可选空白/注释残留 + {@code (} + 到最近 {@code )} 的内容。
     *
     * <p>用<b>非贪婪到第一个 {@code )}</b> 而不是配平括号：配平要写状态机，而多元素列表里不会出现内层
     * 括号（出现了也只是少少数项，方向是漏报不是误报）。{@code (?i)} 兼容小写 {@code in}。</p>
     */
    private static final Pattern IN_LIST_PATTERN = Pattern.compile("(?i)\\bIN\\s*\\(([^)]*)\\)");

    /** 已剥离字面量与注释的文本上判断该 {@code IN (...)} 是否是子查询。 */
    static boolean isSubqueryList(@NotNull String inner) {
        String t = stripLeading(inner);
        return startsWithIgnoreCase(t, "SELECT") || startsWithIgnoreCase(t, "WITH");
    }

    private static String stripLeading(@NotNull String s) {
        int i = 0;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return s.substring(i);
    }

    private static boolean startsWithIgnoreCase(@NotNull String s, @NotNull String prefix) {
        if (s.length() < prefix.length()) return false;
        return s.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
