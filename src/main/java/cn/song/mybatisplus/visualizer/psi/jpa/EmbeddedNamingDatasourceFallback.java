// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/EmbeddedNamingDatasourceFallback.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.psi.ColumnNameCalibrator;
import cn.song.mybatisplus.visualizer.util.NamingStrategy;
import com.intellij.openapi.project.Project;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * 嵌入列命名档的<b>数据源反证</b>（T-NamingDatasourceFallback / UI-1203-05）。
 *
 * <p>为什么需要它：命名策略可以由框架代码<b>编程式</b>注入（{@code setImplicitNamingStrategy} 传
 * {@code ThornNamingStrategyImpl extends ImplicitNamingStrategyJpaCompliantImpl} 这类自研实现），此时
 * 工程内 {@code pom.xml} / {@code application*.yml} / {@code persistence.xml} / {@code hibernate.cfg.xml} / {@code orm.xml} 全无
 * 命名配置字样，{@link HibernateNamingConfigProbe} 必然探测不中，判定落到默认 {@link EmbeddedColumnNaming#NONE}，
 * 于是 {@code moveTool.boxNo} 产出 {@code box_no} 而真库是 {@code MOVE_TOOL_BOX_NO}——SQL 执行报「列不存在」。
 * 库里的真实列名是唯一真值，故在「探测不中」之后补一档<b>反证</b>。</p>
 *
 * <p>判定顺序（完整四档，见 {@link EmbeddedColumnNamingResolver}）：
 * <b>显式设置 &gt; 工程配置探测 &gt; 数据源反证 &gt; 默认 NONE</b>。</p>
 *
 * <p>反证规则（只判命名档，不改列名——列名由命名档决定后统一重展平）：</p>
 * <ul>
 *   <li>对每条嵌入路径 {@code parent.field} 算两个候选列名：{@code field}（NONE 口径）与 {@code parent_field}
 *       （COMPONENT_PATH 口径），<b>忽略大小写</b>与库列比较（SQL Server / Oracle 大写列名是常态；
 *       渲染仍按命名档产出小写，与既有口径一致）；</li>
 *   <li>{@code field} 不存在且 {@code parent_field} 存在 ⇒ 判 {@link EmbeddedColumnNaming#COMPONENT_PATH}，来源
 *       {@link #SOURCE}（{@code datasource-evidence}）；</li>
 *   <li>两者都存在 ⇒ <b>不猜</b>，保持 NONE，给「两候选列都在库中」的歧义 warning；</li>
 *   <li>两者都不存在 ⇒ 保持 NONE（该路径无证据，交给「未映射」降级链，见 UI-1203-04）；</li>
 *   <li>只有部分路径指向前缀形态、部分指向无前缀形态 ⇒ 同样<b>不猜</b>（证据自相矛盾），保持 NONE + warning；</li>
 *   <li>用户显式设置 NONE（{@code source = explicit}）时<b>永不被反证改判</b>，只在库列与之矛盾时给
 *       「与库列不符」warning——显式设置是用户的明确意志，反证只用于提示。</li>
 * </ul>
 *
 * <p>降级等价（零回归的硬口径）：无绑定数据源 / 数据源未连接 / 表不在库中 / 列集未热 → 一律返回
 * 入参命名档本身（保持 NONE），与「没有这一档」逐字段一致。取数走
 * {@link ColumnNameCalibrator#realColumnsFor}——即 {@code ColumnNameCalibrator} 已有的「只读 schema 缓存 +
 * 未命中投递一次后台预热」通路（零遍历、零阻塞），本类<b>不自建连接逻辑、不阻塞等待</b>。</p>
 *
 * <p>缓存（性能红线，预览热路径不得每次查库）：</p>
 * <ul>
 *   <li><b>表 → 列集</b>：{@code columnCache}，正命中按 {@link #HIT_TTL_MS}、未命中（负缓存）按 {@link #MISS_TTL_MS} 过期；
 *       负缓存必须带 TTL 而不能永久钉死——数据源晚连接后要靠过期恢复；</li>
 *   <li><b>表 + 命名档 → 判定</b>：{@code verdictCache}，只缓存<b>已定判</b>（改判为 COMPONENT_PATH）的结果，
 *       命中即零查表返回。未定判（歧义 / 无证据 / 无数据源）不缓存——它们的输入是上面那份列集缓存，
 *       重算只是几次集合查找，没有 IO。</li>
 * </ul>
 *
 * <p>master object EmbeddedNamingDatasourceFallback 的静态承载。</p>
 */
public final class EmbeddedNamingDatasourceFallback {

    /** 反证来源标签（{@link EmbeddedColumnNamingResolver.NamingResolution#source()} 取值之一）。 */
    public static final String SOURCE = "datasource-evidence";

    /** 列集正命中缓存时长（毫秒）：DDL 变更口径由 DatabaseSchemaResolver 自己的缓存失效负责。 */
    static final long HIT_TTL_MS = 60_000L;

    /** 列集负命中（取不到）缓存时长（毫秒）：给数据源晚连接留恢复窗口，又不让每次预览都枚举数据源。 */
    static final long MISS_TTL_MS = 2_000L;

    /** 列集缓存容量上界（溢出淘汰最旧一条）。 */
    static final int MAX_TABLES = 256;

    /** 判定缓存容量上界（溢出淘汰最旧一条）。 */
    static final int MAX_VERDICTS = 256;

    private EmbeddedNamingDatasourceFallback() {
    }

    /**
     * 一条嵌入路径的两个候选列名（均为 snake 后的<b>小写</b>形态，与命名档渲染口径一致）。
     *
     * @param path     实体根起的嵌入段驼峰路径（{@code moveToolBoxNo}，仅用于提示文案）
     * @param noneName NONE 口径候选（内层字段名，{@code box_no}）
     * @param pathName COMPONENT_PATH 口径候选（嵌入段并进列名，{@code move_tool_box_no}）
     */
    public record PathCandidates(String path, String noneName, String pathName) {
    }

    /**
     * 反证结论。
     *
     * @param naming            结论命名档（未改判时等于入参）
     * @param source            改判后的来源标签（仅 {@code changed} 为 true 时非 null）
     * @param changed           是否由反证改判为 {@link EmbeddedColumnNaming#COMPONENT_PATH}
     * @param evidenceAvailable 是否真拿到了库列集参与判定（false = 无绑定数据源/未热/表名未知）
     * @param warnings          需要冒到面板提示（{@code TableInfo.degradations}）与日志的提示语
     * @param detail            日志用的一行读数摘要
     */
    public record Outcome(EmbeddedColumnNaming naming, @Nullable String source, boolean changed,
                          boolean evidenceAvailable, List<String> warnings, String detail) {
    }

    /** 表 → 列集缓存条目；{@code names} 为 null 表示「取不到」（负缓存，带 TTL）。 */
    private record CachedColumns(@Nullable Set<String> names, long at) {
    }

    /** 表 → 列集（插入序 LinkedHashMap，溢出淘汰最旧一条；容量见 {@link #MAX_TABLES}）。 */
    private static final Map<String, CachedColumns> COLUMN_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>());

    /** 表 + 命名档 → 已定判结论（只存改判为 COMPONENT_PATH 的结果）。 */
    private static final Map<String, Outcome> VERDICT_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>());

    /**
     * 从<b>已解析出的表</b>重建反证输入（缓存命中路径用，无 PSI 访问）。
     *
     * <p>只收「命名档相关」的嵌入列：显式名（{@code @Column(name=…)} / {@code @AttributeOverride}）不参与反证——
     * 它们的列名不经过命名策略，拿库列去反证它们只会得出错误结论。判据是
     * {@code columnName == snake(fieldName)}（NONE 口径的兜底形态）；命中该形态说明本列名由命名档产出。
     * 单段路径（{@code pathName == noneName}）无区分度，跳过。</p>
     */
    public static List<PathCandidates> candidatesOf(TableInfo table) {
        List<PathCandidates> out = new ArrayList<>();
        for (cn.song.mybatisplus.visualizer.model.ColumnInfo column : table.getColumns()) {
            if (!column.isEmbedded()) continue;
            String path = column.getEmbeddedPath();
            if (path == null || path.isBlank()) continue;
            String noneName = NamingStrategy.INSTANCE.hibernateSnakeCase(column.getFieldName());
            if (!noneName.equals(column.getColumnName())) continue;
            String pathName = NamingStrategy.INSTANCE.hibernateSnakeCase(path);
            if (pathName.equals(noneName)) continue;
            out.add(new PathCandidates(path, noneName, pathName));
        }
        return out;
    }

    /**
     * 生产入口：取列集（缓存 + 预热）+ 判定（缓存），返回结论。
     *
     * @param project    宿主工程（数据源按项目配置）；null 时取不到列集，直接保持 NONE
     * @param tableName  宿主表名（实体 {@code @Table(name)} 或推断名）；null/空 → 不反证
     * @param candidates 嵌入路径候选（{@link #candidatesOf} 或展平现场构造）
     * @param current    当前已判定的命名档（非 NONE 直接原样返回——没有可反证的东西）
     * @param explicit   是否来自用户显式设置（true 时判定被锁定为 NONE，只出提示不改判）
     */
    public static Outcome evaluate(@Nullable Project project, @Nullable String tableName,
                                   Collection<PathCandidates> candidates, EmbeddedColumnNaming current,
                                   boolean explicit) {
        if (current != EmbeddedColumnNaming.NONE) {
            return unchanged(current, "naming=" + current + " 非无前缀档，不做反证");
        }
        if (candidates.isEmpty()) return unchanged(current, "无命名档相关的嵌入列");
        if (tableName == null || tableName.isBlank()) return unchanged(current, "表名未知，不做反证");
        String verdictKey = cacheKey(project, tableName) + "|" + current.name() + "|" + explicit;
        Outcome cached = VERDICT_CACHE.get(verdictKey);
        if (cached != null) {
            return new Outcome(cached.naming(), cached.source(), cached.changed(), cached.evidenceAvailable(),
                    cached.warnings(), cached.detail() + "（判定缓存命中）");
        }
        Set<String> realColumns = columnsFor(project, tableName);
        if (realColumns == null) {
            return unchanged(current, "无绑定数据源 / 列集未热（table=" + tableName + "）");
        }
        Outcome outcome = decide(tableName, candidates, current, explicit, realColumns);
        if (outcome.changed()) putBounded(VERDICT_CACHE, verdictKey, outcome, MAX_VERDICTS);
        return outcome;
    }

    /**
     * 纯判定核心（无 IO、无缓存）：列集 → 结论。单测直测这一层。
     *
     * <p>判定细则见类 KDoc 的「反证规则」；大小写一律忽略（lowercase 后比集合）。</p>
     */
    static Outcome decide(String tableName, Collection<PathCandidates> candidates, EmbeddedColumnNaming current,
                          boolean explicit, Set<String> realColumns) {
        if (current != EmbeddedColumnNaming.NONE) {
            return new Outcome(current, null, false, true, List.of(), "naming=" + current + " 非无前缀档，不做反证");
        }
        Set<String> known = new HashSet<>(realColumns.size());
        for (String column : realColumns) known.add(column.toLowerCase());
        // 逐路径归类：只有前缀形态 / 只有无前缀形态 / 两者都有 / 两者都无
        List<PathCandidates> prefixOnly = new ArrayList<>();
        List<PathCandidates> bothPresent = new ArrayList<>();
        int bareOnly = 0;
        for (PathCandidates candidate : candidates) {
            if (candidate.noneName().isBlank() || candidate.pathName().isBlank()) continue;
            // 单段路径两候选同形，没有区分度（口径见 candidatesOf）
            if (candidate.noneName().equalsIgnoreCase(candidate.pathName())) continue;
            boolean bare = known.contains(candidate.noneName().toLowerCase());
            boolean prefixed = known.contains(candidate.pathName().toLowerCase());
            if (prefixed && !bare) {
                prefixOnly.add(candidate);
            } else if (bare && !prefixed) {
                bareOnly++;
            } else if (bare && prefixed) {
                bothPresent.add(candidate);
            }
        }
        String detail = "table=" + tableName + " 前缀形态=" + prefixOnly.size() + " 无前缀形态=" + bareOnly + " "
                + "两者都在=" + bothPresent.size()
                + " 无证据=" + (candidates.size() - prefixOnly.size() - bareOnly - bothPresent.size());

        // 显式设置优先（硬规则）：反证绝不改判，只在库列与之矛盾时提示
        if (explicit) {
            List<String> warnings = !prefixOnly.isEmpty()
                    ? List.of(mismatchWarning(tableName, prefixOnly))
                    : List.of();
            return new Outcome(EmbeddedColumnNaming.NONE, null, false, true, warnings, "显式设置锁定 NONE；" + detail);
        }
        // 两候选列都在库中：不猜（真库两种命名都成立，任何选择都可能错）
        if (!bothPresent.isEmpty()) {
            return new Outcome(EmbeddedColumnNaming.NONE, null, false, true,
                    List.of(ambiguityWarning(tableName, bothPresent)), detail);
        }
        // 证据自相矛盾（部分路径指前缀、部分指无前缀）：同样不猜
        if (!prefixOnly.isEmpty() && bareOnly > 0) {
            return new Outcome(EmbeddedColumnNaming.NONE, null, false, true,
                    List.of(conflictWarning(tableName)), detail);
        }
        if (!prefixOnly.isEmpty()) {
            return new Outcome(EmbeddedColumnNaming.COMPONENT_PATH, SOURCE, true, true,
                    List.of(evidenceNote(tableName, prefixOnly)), detail);
        }
        // 两者都不存在：无证据，保持 NONE（交给「未映射」降级链，见 UI-1203-04）
        return new Outcome(EmbeddedColumnNaming.NONE, null, false, true, List.of(), detail);
    }

    private static Outcome unchanged(EmbeddedColumnNaming naming, String detail) {
        return new Outcome(naming, null, false, false, List.of(), detail);
    }

    private static String ambiguityWarning(String tableName, List<PathCandidates> both) {
        PathCandidates sample = both.get(0);
        String more = both.size() > 1 ? " 等 " + both.size() + " 条路径" : "";
        return "嵌入列命名档无法确定（两候选列都在库中）：表 " + tableName + " 的 " + sample.path() + " 同时存在 "
                + sample.noneName() + " / " + sample.pathName() + more + "，按无前缀继续；如需纠正请在设置「嵌入列命名」显式指定";
    }

    private static String conflictWarning(String tableName) {
        return "嵌入列命名档无法确定（库列证据互相矛盾）：表 " + tableName + " 的部分嵌入列只有前缀形态、部分只有无前缀形态，"
                + "按无前缀继续；如需纠正请在设置「嵌入列命名」显式指定";
    }

    /**
     * 改判提示（面板展示）：正向结论也留一句带 {@link #SOURCE} 标签的说明，用户核对「列名为什么变了」时
     * 不必翻日志——「库列反证」与「工程配置探测」在面板上必须可区分。
     */
    private static String evidenceNote(String tableName, List<PathCandidates> prefixOnly) {
        PathCandidates sample = prefixOnly.get(0);
        String more = prefixOnly.size() > 1 ? " 等 " + prefixOnly.size() + " 条路径" : "";
        return "嵌入列命名档=组件路径（来源 " + SOURCE + "）：表 " + tableName + " 的 " + sample.path() + " 库中只有 "
                + sample.pathName() + "（无 " + sample.noneName() + "）" + more;
    }

    private static String mismatchWarning(String tableName, List<PathCandidates> prefixOnly) {
        PathCandidates sample = prefixOnly.get(0);
        String more = prefixOnly.size() > 1 ? " 等 " + prefixOnly.size() + " 条路径" : "";
        return "嵌入列命名档与库列不符：表 " + tableName + " 的 " + sample.path() + " 只有 " + sample.pathName()
                + "（无 " + sample.noneName() + "）" + more + "，当前按显式设置使用无前缀，生成的 SQL 可能报列不存在";
    }

    // ------------------------------------------------------------------
    // 取数（复用 ColumnNameCalibrator 的只读缓存 + 预热通路）与缓存
    // ------------------------------------------------------------------

    /**
     * 表 → 列集（带 TTL 的两级缓存）。null = 取不到（无绑定数据源 / 未热 / 表不在库中）。
     *
     * <p>正命中缓存 {@link #HIT_TTL_MS}、未命中缓存 {@link #MISS_TTL_MS}：后者必须有 TTL，否则数据源晚连接后
     * 该表会被永久判成「没有列」，反证再也恢复不了。</p>
     */
    private static @Nullable Set<String> columnsFor(@Nullable Project project, String tableName) {
        String key = cacheKey(project, tableName);
        long now = System.currentTimeMillis();
        CachedColumns cached = COLUMN_CACHE.get(key);
        if (cached != null) {
            long ttl = cached.names() == null ? MISS_TTL_MS : HIT_TTL_MS;
            if (now - cached.at() <= ttl) return cached.names();
            synchronized (COLUMN_CACHE) {
                COLUMN_CACHE.remove(key);
            }
        }
        // 取数走既有通路：只读 schema 缓存（零遍历），未命中只投递一次后台预热、本次不等
        Set<String> real;
        try {
            Set<String> fetched = ColumnNameCalibrator.realColumnsFor(project, tableName);
            real = fetched != null && !fetched.isEmpty() ? fetched : null;
        } catch (Throwable ignored) {
            real = null;
        }
        putBounded(COLUMN_CACHE, key, new CachedColumns(real, now), MAX_TABLES);
        return real;
    }

    private static String cacheKey(@Nullable Project project, String tableName) {
        String projectKey = "";
        try {
            if (project != null) projectKey = project.getLocationHash();
        } catch (Throwable ignored) {
        }
        return projectKey + "|" + tableName;
    }

    private static <V> void putBounded(Map<String, V> map, String key, V value, int max) {
        synchronized (map) {
            if (map.size() >= max && !map.containsKey(key) && !map.isEmpty()) {
                map.remove(map.keySet().iterator().next());
            }
            map.put(key, value);
        }
    }

    /** 清空全部缓存（用例间隔离 / 诊断重置；生产不调）。 */
    static void resetCacheForTest() {
        synchronized (COLUMN_CACHE) {
            COLUMN_CACHE.clear();
        }
        synchronized (VERDICT_CACHE) {
            VERDICT_CACHE.clear();
        }
    }

    /** 当前缓存条目数（测试读数用）：{@code Pair(列集数, 判定数)}（master 返回 Pair 的互操作口径）。 */
    static kotlin.Pair<Integer, Integer> cacheSizesForTest() {
        return new kotlin.Pair<>(COLUMN_CACHE.size(), VERDICT_CACHE.size());
    }
}
