package cn.song.mybatisplus.visualizer.sql.interceptor;

import cn.song.mybatisplus.visualizer.config.TableNameRule;
import cn.song.mybatisplus.visualizer.util.BoundedRegex;
import com.intellij.openapi.diagnostic.Logger;
import kotlin.text.MatchResult;
import kotlin.text.Regex;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 动态表名替换引擎（F-6 Phase B）：按用户配置的正则规则替换预览 SQL 中的表名。
 *
 * <p>对齐 MP DynamicTableNameInnerInterceptor 运行时语义——运行时动态替换表名
 * （如 {@code order_2024} → {@code order_202401}）；预览时按规则静态近似。
 *
 * <p>性能：正则编译缓存（{@link #regexCache}，避免重复编译）；处理 &lt; 20ms。
 * 规则按列表顺序应用（首个匹配即停）；正则编译失败时跳过该规则并日志警告。
 *
 * <p>T-SAF-25（dynamic-tablename-rule.regex-unbounded）加固：
 * <ul>
 *  <li>{@link #regexCache} 用 {@link ConcurrentHashMap}（原 {@code mutableMapOf} 跨线程读写有竞态：
 *      渲染线程读写 / 设置变更 {@link #clearCache} 清空），并设容量上限 {@link #REGEX_CACHE_MAX}
 *      （超限整体清空重建）；</li>
 *  <li>编译失败的 pattern 记入负缓存 {@link #invalidPatterns}（同样封顶），避免重复编译/刷日志；</li>
 *  <li>匹配求值带步数预算（{@link BoundedRegex#find}），超预算视为无匹配（fail-safe）。</li>
 * </ul>
 *
 * <p>替换模板支持：
 * <ul>
 *  <li>{@code $1} / {@code $2} ... 引用正则捕获组</li>
 *  <li>{@code $tableName} 引用完整原始表名（变量引用，优先于捕获组解析）</li>
 * </ul>
 *
 * <p>本类为纯函数，不依赖 PSI / IDE，可独立单测。
 */
public final class DynamicTableNameProcessor {

    private static final Logger LOG = Logger.getInstance(DynamicTableNameProcessor.class);

    /** T-SAF-25：编译缓存容量上限——pattern 多样性有限（用户规则条数有限），超限整体清空重建。 */
    private static final int REGEX_CACHE_MAX = 256;

    /** 正则编译缓存（pattern → Regex）；不存 null（失败走 {@link #invalidPatterns} 负缓存）。 */
    private static final ConcurrentHashMap<String, Regex> regexCache = new ConcurrentHashMap<>();

    /** 编译失败的 pattern 负缓存（避免重复编译/刷日志）；同样封顶防膨胀。 */
    private static final Set<String> invalidPatterns = ConcurrentHashMap.newKeySet();

    private DynamicTableNameProcessor() {
    }

    /** T-SAF-25 测试缝：缓存当前条数（容量封顶断言用）。 */
    public static int regexCacheSizeForTest() {
        return regexCache.size();
    }

    /**
     * 按规则列表替换表名。
     *
     * @param tableName 原始表名（预览 SQL 中的表名，已含前缀/后缀修饰）
     * @param rules     启用的规则列表（按顺序应用，首个匹配即停）
     * @return 替换后的表名（无规则命中时返回 null）
     */
    public static String process(String tableName, List<TableNameRule> rules) {
        for (TableNameRule rule : rules) {
            if (!rule.getEnabled() || rule.getPattern().trim().isEmpty()) continue;
            Regex regex = compileRegex(rule.getPattern());
            if (regex == null) continue;
            // T-SAF-25：有界求值——超预算（灾难性回溯）视为该规则无匹配，继续后续规则
            MatchResult match = BoundedRegex.find(regex, tableName);
            if (match == null) continue;
            return resolveReplacement(tableName, rule.getReplacement(), match);
        }
        return null;
    }

    /**
     * 编译正则（带缓存）；编译失败返回 null 并日志警告（仅首次，后续命中负缓存跳过）。
     * T-SAF-25：缓存超 {@link #REGEX_CACHE_MAX} 时整体清空（防低信任来源以海量 distinct pattern
     * 撑爆缓存；容量与规则规模同量级，正常使用不触发）。get-then-put 的良性竞态最多多编译一次。
     */
    private static Regex compileRegex(String pattern) {
        Regex cached = regexCache.get(pattern);
        if (cached != null) return cached;
        if (invalidPatterns.contains(pattern)) return null;
        if (regexCache.size() >= REGEX_CACHE_MAX) {
            LOG.warn("DynamicTableName: 正则编译缓存超上限（" + REGEX_CACHE_MAX + "），整体清空重建");
            regexCache.clear();
        }
        if (invalidPatterns.size() >= REGEX_CACHE_MAX) invalidPatterns.clear();
        Regex regex;
        try {
            regex = new Regex(pattern);
        } catch (Exception e) {
            LOG.warn("DynamicTableName: 正则编译失败，跳过规则 pattern=" + pattern + ", error=" + e.getMessage());
            invalidPatterns.add(pattern);
            return null;
        }
        regexCache.put(pattern, regex);
        return regex;
    }

    /**
     * 解析替换模板：先处理 {@code $tableName} 变量引用，再处理 {@code $1}/{@code $2} 捕获组引用。
     */
    private static String resolveReplacement(String tableName, String replacement, MatchResult match) {
        String result = replacement.replace("$tableName", tableName);
        // 捕获组替换（$1 → groupValues[1]，以此类推）
        List<String> groupValues = match.getGroupValues();
        for (int i = 1; i < groupValues.size(); i++) {
            result = result.replace("$" + i, groupValues.get(i));
        }
        return result;
    }

    /**
     * 清空正则缓存（设置变更时调用，防规则修改后命中旧缓存）。
     */
    public static void clearCache() {
        regexCache.clear();
        invalidPatterns.clear();
    }
}
