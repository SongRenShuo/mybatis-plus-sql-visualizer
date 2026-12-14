package cn.song.mybatisplus.visualizer.psource;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiPolyadicExpression;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * T-JdbcNonSqlLiteral：**首参字面量是「裸命令名」→ JDBC 模板通道零图标**的 O(1) 判据。
 *
 * <h2>为什么需要它（用户报障 2026-12-08）</h2>
 *
 * 内部封装的命令派发方法被误判成 SQL：
 * <pre>
 * Object update = process(model, history, complete);
 * if (!removed.isEmpty()) {
 *     execute("deleteTasks", identity(model));   // ← 行首误出 SQL 预览图标
 * }
 * execute("pushProcess", update);                 // ← 同上
 * </pre>
 * {@code execute(String operation, Object payload)} 与 JDBC 无关，首参只是命令名（statement-id 形态）。
 * 根因：{@code JdbcTemplateSqlGutterLineMarkerProvider} 只判「方法名 ∈ JDBC 模板白名单 ∪ 自研 DAO select 族」
 * + 「存在字符串形态实参」（{@code PreviewReceiverResolver.hasStringLikeArg}），
 * <b>一处也没看字符串内容</b>；而 {@code IbatisCallYieldGate} 的让位门只对 iBatis 的 8 个入口名生效，
 * {@code execute} 不在其中——两条让位路径都盖不住这个形态。
 *
 * <h2>判据口径（为什么「裸命令名」就够）</h2>
 *
 * 真实 SQL 文本必然含**空白**或**结构字符**（{@code SELECT * FROM T}、{@code DELETE FROM T WHERE ID = ?}、
 * {@code INSERT INTO T(A,B) VALUES(?,?)}），所以「去掉首尾空白后非空 + 无任何空白字符 + 无任何 SQL 结构字符」
 * 的字符串在语法上不可能是 SQL。唯一例外是**单关键字语句**（{@code execute("BEGIN")} / {@code ("COMMIT")} /
 * {@code ("ROLLBACK")} / {@code ("CALL")}），它们本就不需要空白，用关键字白名单放行。
 *
 * <p>与 {@code IbatisCallYieldGate.isStatementIdShape} 的分工（刻意不复用）：那条正则只认 {@code a.b.c} 标识符点分形态，
 * 是「让给 iBatis 箭头」的判据；本判据是「不是 SQL」的判据，语义更宽（单 token 且不是关键字即命中，
 * 如 {@code "refreshCache"}），且不要求段首是标识符字符（{@code "deleteTasks"} / {@code "User.selectById"} 同样命中）。
 * 两条判据各自独立，互不影响。</p>
 *
 * <h2>性能红线（gutter 热路径）</h2>
 *
 * 全路径 = 一次实参取首项 + 一次 {@code is PsiLiteralExpression} 判定 + 一次 {@code value} 读 + 一次短字符串扫描
 * （遇空白/结构字符立即返回，不等整串扫描完）。**零 PSI 子树遍历、零 resolve、零索引访问、零正则**。
 *
 * <h2>代价（已知且刻意接受）</h2>
 *
 * <p>只对「候选 SQL 实参是字面量」的情况生效。变量引用（{@code String sql = "SELECT …"; jdbc.queryForList(sql)}）、
 * 字符串拼接（{@code "SELECT " + col + " FROM T"}）、{@code toString()} 形态一律保持乐观放行——那些路径的成本
 * 不在一次短路扫描之内（要聚合/要 resolve），且「方法名 + 字符串形态实参」的乐观口径是既有行为，
 * 不在本次缺陷面内。含空白的非 SQL 字面量（{@code execute("hello world")}）仍会出图标，由点击期
 * {@code JdbcTemplateSqlPreviewService} 的关键字词边界校验拦下（{@code preview()} 返回 null）。</p>
 */
public final class CommandNameLiteralGate {

    private CommandNameLiteralGate() {
    }

    /**
     * 单个 SQL 关键字即可构成的合法语句（{@code execute("BEGIN")} / {@code ("COMMIT")} / {@code ("CALL")} 等），
     * 大小写不敏感——这类单 token 字面量必须放行，不得因「没有空白」被当命令名。
     *
     * <p>取值口径：**整个语句 == 一个关键字**且该关键字在 JDBC/多数方言下可独立成句。
     * 不收录 {@code SELECT} / {@code INSERT} / {@code UPDATE} / {@code DELETE} 这类必须带子句的关键字——它们单独出现
     * 本就不是可执行 SQL，落回「拒绝」与点击期 {@code isLikelySql} 的判定一致。</p>
     */
    private static final Set<String> STANDALONE_SQL_KEYWORDS = Set.of(
        "begin", "commit", "rollback", "call", "checkpoint", "vacuum", "analyze",
        "commitwork", "rollbackwork", "starttransaction", "settransaction",
    );

    /** SQL 结构字符集：出现在字面量里即说明是语句文本而非命令名。 */
    private static final String SQL_STRUCTURE_CHARS = "()*?;,'\"`=<>/|";

    /**
     * 该调用是否「首参字面量是裸命令名」（判定即 JDBC 通道零图标）。
     *
     * @param call 方法调用表达式（调用方已完成方法名/家族/让位门判定）
     */
    public static boolean isCommandNameCall(@NotNull PsiMethodCallExpression call) {
        PsiElement[] expressions = call.getArgumentList().getExpressions();
        if (expressions.length == 0) return false;
        PsiElement first = expressions[0];
        // 非字面量（变量引用 / 拼接 / toString() / 方法返回值）保持乐观放行：不做判定
        if (first instanceof PsiPolyadicExpression) return false;
        if (!(first instanceof PsiLiteralExpression literal)) return false;
        Object value = literal.getValue();
        return isBareCommandNameLiteral(value instanceof String s ? s : null);
    }

    /**
     * 字面量内容是否为「裸命令名」形态（纯函数，单测正负例直调）。
     *
     * @param raw 字面量文本（非字符串字面量传 null / 其它类型均返回 false）
     * @return true = 是裸命令名（绝不可能是 SQL，让位）；false = 可能含 SQL 结构，照常放行
     */
    public static boolean isBareCommandNameLiteral(@Nullable String raw) {
        if (raw == null) return false;
        String value = raw.trim();
        if (value.isEmpty()) return false;
        // 单关键字语句（BEGIN / COMMIT / CALL …）放行：它们不需要空白也是完整语句
        if (STANDALONE_SQL_KEYWORDS.contains(value.toLowerCase(java.util.Locale.ROOT))) return false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isWhitespace(ch)) return false;
            if (SQL_STRUCTURE_CHARS.indexOf(ch) >= 0) return false;
        }
        return true;
    }
}
