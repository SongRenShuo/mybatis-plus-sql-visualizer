package cn.song.mybatisplus.visualizer.log;

import javax.swing.JPanel;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.util.MpvsUiColors;
import com.intellij.ui.SimpleTextAttributes;

import java.awt.Color;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code SqlLogPanel.kt} 顶层函数（{@code withTerminator} / {@code filterByType} / {@code filterBySearch} /
 * T-Perf-03 差分 {@code diffVisible} 家族 / 渲染辅助 {@code formatTimestampFragment} /
 * {@code formatDurationFragment} / {@code formatSourceFragment}）的 Java 承载类。
 */
public final class SqlLogPanelKt {

    private SqlLogPanelKt() {
    }

    /** T-PerfSweep26-07（F105）：报错片段空白折叠正则提文件级常量——原 inline 构造在渲染热路径每次重建（Java 侧 {@code String.replaceAll} 每调用重编 Pattern，同病），提常量后一次复用。 */
    private static final java.util.regex.Pattern ERROR_FRAGMENT_WHITESPACE_REGEX =
            java.util.regex.Pattern.compile("\\s+");

    /** SQL 末尾分号结束符（显示层统一追加；已以 `;` 结尾或空串不重复；T-M42 提为顶层，openPreview/右键复制/列表复制共用）。 */
    public static String withTerminator(String sql) {
        return (sql.isEmpty() || sql.endsWith(";")) ? sql : sql + ";";
    }

    /**
     * 空态文案写入（T-AgentDiagWrap T-04，独立成顶层函数以便单测）。
     *
     * <p>为什么不能 {@code status.text = plain}：{@code JBList.emptyText} 是 {@code com.intellij.util.ui.StatusText}
     * （<b>不是</b> JLabel），内容落在 {@code SimpleColoredComponent} 上——它不解析 HTML，
     * 也不把 {@code \n} 当换行（{@code \n} 被当普通字符画成零宽，两段文字被无声拼接；超宽只裁不折）。
     * 平台侧唯一的多行手段是 {@link com.intellij.util.ui.StatusText#appendLine(String)}：每行一个 Fragment，
     * {@code paintColumnInBounds} 逐 Fragment 单独绘制（<b>仍不折行</b>，所以宽度折行由
     * {@link CaptureDiagnostics#wrapEmptyTextLines} 先算好）。
     *
     * @param widthPx 列表当前可用像素宽度
     * @param measure 单串像素宽度测量
     */
    public static void applyEmptyTextLines(com.intellij.util.ui.StatusText status, String text, int widthPx,
            kotlin.jvm.functions.Function1<String, Integer> measure) {
        status.clear();
        for (String line : CaptureDiagnostics.wrapEmptyTextLines(text, widthPx, measure)) {
            status.appendLine(line);
        }
    }

    /**
     * 右键菜单选中收敛（T-ListPreviewCopy）：命中行已在多选集合内 → 保留原多选（复制项=批量复制）；
     * 否则收敛为命中行（右键=切换操作目标，与改造前无条件收敛单行等价）。纯函数可独立单测，
     * 日志 tab 与历史 tab 右键菜单共用。
     */
    public static int[] resolveContextMenuSelection(int[] selectedIndices, int hitIndex) {
        for (int sel : selectedIndices) {
            if (sel == hitIndex) {
                return selectedIndices;
            }
        }
        return new int[]{hitIndex};
    }

    /**
     * 批量复制文本（T-ListPreviewCopy）：选中条目升序逐条 {@link #withTerminator} 后 {@code "\n"} 拼接——
     * 与 JBList 内置 Ctrl+C 多选拼接链路（itemToText 逐条 + join("\n")）逐字节同构，
     * 右键批量复制与键盘复制两条入口产物一致。
     */
    public static String batchCopySql(List<LogSqlEntry> entries) {
        StringBuilder sb = new StringBuilder();
        for (LogSqlEntry it : entries) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(withTerminator(it.restoredSql()));
        }
        return sb.toString();
    }

    /**
     * 批量复制文本（按当前列表显示模式，T-CopySqlDisplayMode 方案 A）：仅供右键「复制 SQL（按显示模式）」
     * 这条<b>新增</b>入口使用；旧签名 {@link #batchCopySql(List)} 与 Ctrl+C 仍恒原始 SQL
     * （T-ListPreviewCopy 契约不动）。
     *
     * <p>分号收尾与旧签名同源（{@link #withTerminator}），再经 {@code prepareSqlForList} 只做<b>文本重排</b>：
     * {@code SINGLE_LINE} 原样全文、{@code KEYWORD_WRAP} 主子句换行、{@code FORMATTED} 全展开。</p>
     *
     * <p>三条硬约束（计划 §四/§六）：</p>
     * <ul>
     *   <li><b>不得改用</b> {@code displaySqlForList}：该函数 {@code SINGLE_LINE} 档返回 160 字摘要 + {@code …}，
     *       复制出来不可执行；</li>
     *   <li><b>不得带</b> {@code DisplayMasker}：脱敏只作用于屏幕，否则复制出的 SQL 带 {@code ***} 不可执行；</li>
     *   <li><b>不改</b>旧签名产物：默认档 {@code KEYWORD_WRAP} 下若让旧入口跟随显示模式，全体用户复制产物会
     *       立刻变成多行 + 关键字大写。</li>
     * </ul>
     */
    public static String batchCopySql(List<LogSqlEntry> entries, SqlListDisplayMode mode) {
        StringBuilder sb = new StringBuilder();
        for (LogSqlEntry it : entries) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(SqlListFragmentRenderer.prepareSqlForList(withTerminator(it.restoredSql()), mode));
        }
        return sb.toString();
    }

    /** 复制菜单项文案（T-ListPreviewCopy）：多选带条数走 {@code selectedKey}（{0}=条数），单选沿用 {@code baseKey}。 */
    public static String copyMenuText(String baseKey, String selectedKey, int count) {
        return count > 1
                ? MpSqlVisualizerBundle.message(selectedKey, String.valueOf(count))
                : MpSqlVisualizerBundle.message(baseKey);
    }

    // ---------- T-LogListFreeze：列表刷新分批常量 ----------

    /** 首屏立即写入条数（保证快速首屏，EDT 冻结可控）。 */
    public static final int REFRESH_FIRST_BATCH_SIZE = 30;

    /** 每批异步追加条数（invokeLater 每批一次 EDT 脉冲）。 */
    public static final int REFRESH_CHUNK_SIZE = 30;

    /** 同步增量追加条数上限：超过则回退全量重建（全量重建带分批 EDT 写入，大批量更稳）。 */
    public static final int MAX_SYNC_APPEND = 300;

    /** 排序方式下拉项（文案 + 模式）。 */
    public record SortOption(String label, SortMode mode) {
    }

    /** 排序方式选项（顺序即下拉序；默认项在首位 = 时间升序）。 */
    public static List<SortOption> sortOptions() {
        List<SortOption> options = new ArrayList<>();
        options.add(new SortOption(MpSqlVisualizerBundle.message("log.sort.time.asc"), SortMode.TIME_ASC));
        options.add(new SortOption(MpSqlVisualizerBundle.message("log.sort.time.desc"), SortMode.TIME_DESC));
        options.add(new SortOption(MpSqlVisualizerBundle.message("log.sort.duration.asc"), SortMode.DURATION_ASC));
        options.add(new SortOption(MpSqlVisualizerBundle.message("log.sort.duration.desc"), SortMode.DURATION_DESC));
        options.add(new SortOption(MpSqlVisualizerBundle.message("log.sort.sequence"), SortMode.SEQUENCE));
        options.add(new SortOption(MpSqlVisualizerBundle.message("log.sort.structure"), SortMode.STRUCTURE_CLUSTER));
        options.add(new SortOption(MpSqlVisualizerBundle.message("log.sort.database"), SortMode.DATABASE_GROUP));
        return options;
    }

    /**
     * T-SqlLogToolbarEdt W3（2026-10-24）：{@code SortMode → 文案键} 静态查表。
     *
     * <p>为什么不再用 {@link #sortOptions()}：{@code sortModeAction.update()} 是<b>工具栏每次展开
     * 都要走的路径</b>（改 BGT 之前还在 EDT 上），而它每次 {@code firstOrNull{}} 都要新建 7 个
     * {@link SortOption} 并调 7 次 {@code MpSqlVisualizerBundle.message}（含 ResourceBundle 取值）。
     * 查表后 update 是常数时间、零分配。{@link #sortOptions()} 本身保留给「构建下拉项」这类
     * 一次性场景（需要顺序与 label）。</p>
     */
    public static String sortModeLabelKey(SortMode mode) {
        switch (mode) {
            case TIME_ASC: return "log.sort.time.asc";
            case TIME_DESC: return "log.sort.time.desc";
            case DURATION_ASC: return "log.sort.duration.asc";
            case DURATION_DESC: return "log.sort.duration.desc";
            case SEQUENCE: return "log.sort.sequence";
            case STRUCTURE_CLUSTER: return "log.sort.structure";
            case DATABASE_GROUP: return "log.sort.database";
        }
        throw new IllegalStateException("unexpected sort mode: " + mode);
    }

    public static final String DATABASE_UNKNOWN_SORT_KEY = "\uFFFF";

    /** 慢查询过滤使用调用方统一的耗时回退口径；关闭时直接透传。 */
    public static List<LogSqlEntry> filterBySlowOnly(List<LogSqlEntry> entries, boolean enabled,
            long thresholdMs, Function<LogSqlEntry, Long> durationOf) {
        if (!enabled) return entries;
        List<LogSqlEntry> result = new ArrayList<>();
        for (LogSqlEntry entry : entries) {
            Long duration = durationOf.apply(entry);
            if ((duration != null ? duration : Long.MIN_VALUE) >= thresholdMs) result.add(entry);
        }
        return result;
    }

    /**
     * 按启动类过滤（T-LogLaunchIdentity，纯逻辑可独立单测）：{@code active} 是「启动类 FQN」集合
     * （元素恒为 {@link LogSqlEntry#launchMainClass()} 的全限定名，不是显示用简单名——同名不同包的类要分得开）。
     *
     * <p>口径：{@code active.isEmpty()} → 原样透传（= 不过滤；默认态零成本，也不碰无身份条目）；否则只保留
     * {@code launchMainClass in active} 的条目；<b>无启动类名的条目不算命中、直接滤掉</b>（控制台桥 / 旧 agent /
     * 旧历史读回的条目没有身份，无从判定归属），与 {@link #filterBySlowOnly} 对未知耗时同口径。</p>
     *
     * <p>性能：一次 O(n) 集合匹配，位于刷新管线（非渲染热路径），与 {@link #filterByType} 同形、零模型查找。</p>
     */
    public static List<LogSqlEntry> filterByLaunchClass(List<LogSqlEntry> entries, Set<String> active) {
        if (active.isEmpty()) {
            return entries;
        }
        List<LogSqlEntry> result = new ArrayList<>();
        for (LogSqlEntry it : entries) {
            String main = it.launchMainClass();
            if (main != null && active.contains(main)) {
                result.add(it);
            }
        }
        return result;
    }

    /**
     * T-LogLaunchIdentity：按启动类筛选弹窗的选项（纯逻辑可独立单测）——返回 {@code (FQN, 显示标签)} 列表。
     *
     * <p>选项来源 = 当前缓冲快照里出现的 distinct 非空 {@link LogSqlEntry#launchMainClass()} <b>∪</b> 当前已选集合
     * {@code active}：已选值即使此刻快照里没有条目（缓冲淘汰/应用已停）也保留显示，用户才能取消勾选
     * （否则一旦条目消失，筛选就永久锁死成「什么都不显示」）。</p>
     *
     * <p>标签见 {@link #launchClassFilterLabels}；按标签排序（标签相同再按 FQN 定序，保证确定性）。
     * {@code active} 里的空白串不算选项（与「distinct 非空」同口径）。</p>
     */
    public static List<kotlin.Pair<String, String>> launchClassFilterOptions(List<LogSqlEntry> entries,
            Set<String> active) {
        java.util.LinkedHashSet<String> fqns = new java.util.LinkedHashSet<>();
        Map<String, String> moduleOf = new HashMap<>();
        for (LogSqlEntry entry : entries) {
            String fqn = entry.launchMainClass();
            if (fqn == null || fqn.isBlank()) {
                continue;
            }
            fqns.add(fqn);
            String rawModule = entry.launchModuleName();
            String module = rawModule != null ? rawModule.trim() : null;
            if (module != null && !module.isEmpty() && !moduleOf.containsKey(fqn)) {
                moduleOf.put(fqn, module);
            }
        }
        for (String it : active) {
            if (it != null && !it.isBlank()) {
                fqns.add(it);
            }
        }
        Map<String, String> labels = launchClassFilterLabels(fqns, moduleOf);
        List<kotlin.Pair<String, String>> options = new ArrayList<>(fqns.size());
        for (String fqn : fqns) {
            String label = labels.get(fqn);
            options.add(new kotlin.Pair<>(fqn, label != null ? label : fqn));
        }
        options.sort((a, b) -> {
            int byLabel = a.getSecond().toLowerCase(Locale.ROOT).compareTo(b.getSecond().toLowerCase(Locale.ROOT));
            return byLabel != 0 ? byLabel : a.getFirst().compareTo(b.getFirst());
        });
        return options;
    }

    /**
     * T-LogLaunchIdentity：启动类筛选选项的显示标签（纯函数）。
     *
     * <p>默认取简单类名（{@code launchMainClassSimpleName}，与日志列表 {@code 类名#方法名} 同口径）；
     * <b>两个不同 FQN 的简单名碰撞</b>时退化为 {@code 模块名#简单类名}（{@code moduleOf} 为 FQN→模块名，
     * 缺失则无前缀）；若退化后仍碰撞（同模块两个同名类，或模块名缺失无法区分）则用 FQN——宁可不漂亮，
     * 也不把两个不同的类合并成一个选项（勾一个连带另一个）。</p>
     */
    public static Map<String, String> launchClassFilterLabels(java.util.Collection<String> fqns,
            Map<String, String> moduleOf) {
        Map<String, String> simpleOf = new java.util.LinkedHashMap<>();
        for (String fqn : fqns) {
            String simple = cn.song.mybatisplus.visualizer.log.agent.LaunchIdentityKt.launchMainClassSimpleName(fqn);
            simpleOf.put(fqn, simple != null ? simple : fqn);
        }
        Map<String, List<String>> groups = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> e : simpleOf.entrySet()) {
            groups.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        }
        Map<String, String> labels = new HashMap<>(fqns.size());
        for (Map.Entry<String, List<String>> g : groups.entrySet()) {
            String simple = g.getKey();
            List<String> group = g.getValue();
            if (group.size() == 1) {
                labels.put(group.get(0), simple);
                continue;
            }
            Map<String, String> candidates = new java.util.LinkedHashMap<>();
            for (String fqn : group) {
                String module = moduleOf.get(fqn);
                candidates.put(fqn, module != null ? module + "#" + simple : simple);
            }
            if (new java.util.HashSet<>(candidates.values()).size() == group.size()) {
                labels.putAll(candidates);
            } else {
                for (String fqn : group) {
                    labels.put(fqn, fqn);
                }
            }
        }
        return labels;
    }

    /** 类型多选弹窗可勾选的类型（OTHER 不单列；全选时 OTHER 一并透传）。 */
    public static final List<StatementType> FILTERABLE_TYPES = List.of(
            StatementType.SELECT,
            StatementType.INSERT,
            StatementType.UPDATE,
            StatementType.DELETE,
            // T-DdlTypeColor：DDL 独立成档（不复用 INSERT/DELETE），故筛选弹窗单列，
            // 允许「只看结构变更」而不把普通增删一起筛出来
            StatementType.CREATE,
            StatementType.DROP
    );

    /**
     * 类型过滤（纯逻辑，可独立单测）：所选类型覆盖全部可筛选类型时视为「全部」，
     * 透传所有条目（含 OTHER）；否则仅保留分类命中的条目。
     */
    public static List<LogSqlEntry> filterByType(List<LogSqlEntry> entries, Set<StatementType> activeTypes) {
        if (activeTypes.containsAll(FILTERABLE_TYPES)) {
            return entries;
        }
        List<LogSqlEntry> result = new ArrayList<>();
        for (LogSqlEntry it : entries) {
            // T-CrudColor：改用条目级缓存属性（行为等价）——避免每次刷新都重跑分类
            // （classify 内 Regex 每次编译 Pattern），与渲染器共用同一份结果。
            if (activeTypes.contains(it.statementType())) {
                result.add(it);
            }
        }
        return result;
    }

    /**
     * 屏蔽规则存量过滤（T-SqlSuppress O-69，纯逻辑，可独立单测）：命中屏蔽指纹集的条目
     * 从列表隐藏（缓冲里仍在——删除规则后复现；闸门已丢弃的历史条目不可恢复，UI 文案明示）。
     * {@code suppressKeys} 与闸门同一数据源（SqlSuppressRuleManager.getSuppressedKeys 经
     * {@link SqlLogManager} 同步进缓冲），空集透传（无规则常态零成本）。
     */
    public static List<LogSqlEntry> filterBySuppress(List<LogSqlEntry> entries, Set<String> suppressKeys) {
        if (suppressKeys.isEmpty()) {
            return entries;
        }
        // T-SqlSuppressUx 二段：精确键或结构键（手动开启结构匹配的规则）任一命中即滤除
        List<LogSqlEntry> result = new ArrayList<>();
        for (LogSqlEntry it : entries) {
            if (!suppressKeys.contains(it.suppressKey()) && !suppressKeys.contains(it.structureKey())) {
                result.add(it);
            }
        }
        return result;
    }

    /**
     * 搜索过滤（纯逻辑，可独立单测）：查询词忽略大小写 contains，匹配还原 SQL 与摘要
     * （摘要含参数值的还原 SQL 前缀；参数值是常见检索目标）；空白查询透传全部。
     *
     * <p>T-LogSearchRowTime 扩展：
     * <ul>
     * <li>行号——{@code #5} / {@code 5} 精确 equals {@link LogSqlEntry#sequenceNumber()}（渲染形态 {@code #123}，所见即可搜；
     *   精确而非 contains：搜 {@code 1} 不应命中全部 1xx 行；0 = 无行号条目天然不命中任何行号查询）</li>
     * <li>时间——对显示片段（{@link #timestampDisplayText}，含方括号与设置格式，所见即所搜）contains；
     *   显示开关关闭时片段为 null，时间分支天然不参与</li>
     * </ul>
     * {@code timestampTextOf} 可注入（测试绕开设置读取），默认取当前设置下的真实显示片段。
     */
    public static List<LogSqlEntry> filterBySearch(List<LogSqlEntry> entries, String query,
            Function<LogSqlEntry, String> timestampTextOf) {
        return filterBySearch(entries, query, false, false, new HistoryRegexMemo(), timestampTextOf);
    }

    /** 免注入重载：默认取当前设置下的真实显示片段（{@link #timestampDisplayText}）。 */
    public static List<LogSqlEntry> filterBySearch(List<LogSqlEntry> entries, String query) {
        return filterBySearch(entries, query, SqlLogPanelKt::timestampDisplayText);
    }

    /**
     * T-HistorySearchToggles / T-SearchToggleNativeLook：带 MatchCase/Regex 开关与正则编译 memo 的搜索过滤
     * （形态照日志页/历史页同链，master LogEntryFiltering.filterBySearch 的 Java 承载）。
     *
     * <ul>
     *   <li><b>正则</b>：生效条件 = 开启正则开关<b>或</b> {@code regex:} 前缀（前缀在场先剥、不参与匹配）；
     *       命中 restoredSql/summary；编译旗随 matchCase；非法正则 fail-closed 回退普通子串匹配；</li>
     *   <li><b>子串</b>：匹配 restoredSql/summary/时间显示片段，大小写统一由 matchCase 控制；
     *       行号 {@code #N}/{@code N} 精确 equals sequenceNumber，不受开关影响；</li>
     *   <li>空查询透传全部。</li>
     * </ul>
     */
    public static List<LogSqlEntry> filterBySearch(List<LogSqlEntry> entries, String query,
            boolean matchCase, boolean regexEnabled, HistoryRegexMemo memo) {
        return filterBySearch(entries, query, matchCase, regexEnabled, memo, SqlLogPanelKt::timestampDisplayText);
    }

    /**
     * 全参核心（master 单函数语义的完整承载）：matchCase × regexEnabled × memo × timestampTextOf 组合缝，
     * 各重载面均归一到此（B1 接缝登记：k2j 首轮重载面缺 prefix 旗组合，导致无前缀查询被切掉前 6 字符
     * 或 2 参面 {@code regex:} 前缀独立生效失效）。
     */
    public static List<LogSqlEntry> filterBySearch(List<LogSqlEntry> entries, String query,
            boolean matchCase, boolean regexEnabled, HistoryRegexMemo memo,
            Function<LogSqlEntry, String> timestampTextOf) {
        String q = query.trim();
        if (q.isEmpty()) {
            return entries;
        }
        if (regexEnabled || q.startsWith(HistorySqlLogPanelKt.HISTORY_REGEX_PREFIX)) {
            // removePrefix 语义：前缀在场先剥，不在场原样（无前缀查询被切掉前 6 字符后按残串匹配是首轮红根因）
            String source = q.startsWith(HistorySqlLogPanelKt.HISTORY_REGEX_PREFIX)
                    ? q.substring(HistorySqlLogPanelKt.HISTORY_REGEX_PREFIX.length()) : q;
            kotlin.text.Regex pattern = HistorySqlLogPanelKt.resolveHistoryRegex(source, matchCase, memo);
            if (pattern != null) {
                List<LogSqlEntry> result = new ArrayList<>();
                for (LogSqlEntry entry : entries) {
                    if (pattern.containsMatchIn(entry.restoredSql()) || pattern.containsMatchIn(entry.summary())) {
                        result.add(entry);
                    }
                }
                return result;
            }
            // 非法正则：回退普通子串匹配（继续走下方通用路径）
        }
        Long rowNumber = null;
        String rowRaw = q.startsWith("#") ? q.substring(1) : q;
        try {
            long parsed = Long.parseLong(rowRaw);
            if (parsed > 0) {
                rowNumber = parsed;
            }
        } catch (NumberFormatException ignored) {
            // 非纯数字查询 → 行号维度不参与
        }
        List<LogSqlEntry> result = new ArrayList<>();
        for (LogSqlEntry it : entries) {
            String ts = timestampTextOf == null ? null : timestampTextOf.apply(it);
            boolean match = contains(it.restoredSql(), q, !matchCase)
                    || contains(it.summary(), q, !matchCase)
                    || (rowNumber != null && it.sequenceNumber() == rowNumber)
                    || (ts != null && contains(ts, q, !matchCase));
            if (match) {
                result.add(it);
            }
        }
        return result;
    }

    /** 子串包含（ignoreCase 控制大小写；master `String.contains(q, ignoreCase = ...)` 的 Java 承载）。 */
    private static boolean contains(String text, String q, boolean ignoreCase) {
        if (text == null) {
            return false;
        }
        if (ignoreCase) {
            return text.toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT));
        }
        return text.contains(q);
    }

    /**
     * 时间显示片段文本（T-LogSearchRowTime）：{@code [yyyy-MM-dd HH:mm:ss]} 形态（去段间距尾随空格），
     * 与列表渲染逐字节一致（所见即所搜/所复制的单一真源——格式/来源/开关语义全在
     * {@link #formatTimestampFragment}）；开关关闭返回 null（页面上没有时间片段可搜可复制）。
     */
    public static String timestampDisplayText(LogSqlEntry entry) {
        kotlin.Pair<String, SimpleTextAttributes> fragment = formatTimestampFragment(entry);
        return fragment == null ? null : fragment.getFirst().trim();
    }

    /**
     * 批量复制时间戳（T-LogSearchRowTime）：显示片段去方括号（用户定调：复制出纯时间文本
     * {@code 2024-01-15 10:30:45}，不带显示装饰括号）逐行拼接，与 {@link #batchCopySql} 同构；
     * 显示开关关闭时片段为 null 被跳过——全部关闭时返回空串（菜单项据此置灰）。
     */
    public static String batchCopyTimestamps(List<LogSqlEntry> entries) {
        StringBuilder sb = new StringBuilder();
        for (LogSqlEntry it : entries) {
            String text = timestampDisplayText(it);
            if (text == null) {
                continue;
            }
            if (text.startsWith("[") && text.endsWith("]") && text.length() >= 2) {
                text = text.substring(1, text.length() - 1);
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(text);
        }
        return sb.toString();
    }

    // ---------- M56 T-M56-00：动态聚焦页签过滤 ----------

    /**
     * M56 T-M56-00：动态聚焦页签过滤层（纯逻辑，插在 {@link #filterByType} 与 {@link #filterBySearch} 之间）。
     * {@code method} 匹配 {@link LogSqlEntry#mapperStatement()}（agent 通道直取 / 桥通道标记第 4 段，
     * 忽略大小写）；{@code requestTag} 精确匹配 {@link LogSqlEntry#requestTag()}。
     * 双条件为「且」；null 维度透传；全 null 等价不过滤。T-M56-06 起 method 扩展真实方法边界
     * {@code {Class}#{method}} 形态（届时在 {@link #focusMethodKey} 统一登记来源）。
     */
    public record FocusFilter(String method, String requestTag) {

        /** 是否为空过滤（全维度 null = 透传）。 */
        public boolean isPassthrough() {
            return method == null && requestTag == null;
        }
    }

    /** 条目的聚焦 method 键（当前 = mapper 语句 id；T-M56-06 扩展真实方法边界）。 */
    public static String focusMethodKey(LogSqlEntry entry) {
        return entry.mapperStatement();
    }

    public static List<LogSqlEntry> filterByFocus(List<LogSqlEntry> entries, FocusFilter focus) {
        if (focus == null || focus.isPassthrough()) {
            return entries;
        }
        List<LogSqlEntry> result = new ArrayList<>();
        for (LogSqlEntry e : entries) {
            boolean methodOk = focus.method() == null
                    || (focusMethodKey(e) != null && focusMethodKey(e).equalsIgnoreCase(focus.method()));
            boolean tagOk = focus.requestTag() == null
                    || focus.requestTag().equals(e.requestTag());
            if (methodOk && tagOk) {
                result.add(e);
            }
        }
        return result;
    }

    // ---------- T-Perf-03（自 dev 移植）：可见列表差分 ----------

    /**
     * 新旧可见列表差分结果（增量刷新决策；元素按同一性 == 引用比较——条目为不可变 record，
     * 缓冲内同一条目恒为同一实例）。
     */
    public interface VisibleDiff {

        /** 头部淘汰 evicted 条 + 尾部追加 appended（缓冲满后的流式 steady state；appended 可为空）。 */
        record HeadEvictAppend(int evicted, List<LogSqlEntry> appended) implements VisibleDiff {
        }

        /** 从 index 起插入 entries（尾部纯追加时 index == old.size）。 */
        record Insert(int index, List<LogSqlEntry> entries) implements VisibleDiff {
        }

        /** 尾部纯移除：移除 [from, old.size)。 */
        record TailRemove(int from) implements VisibleDiff {
        }

        /** 无变化。 */
        final class Same implements VisibleDiff {
            public static final Same INSTANCE = new Same();

            private Same() {
            }
        }

        /** 无法增量（离散增删/超大追加）——全量重建。 */
        final class FullRebuild implements VisibleDiff {
            public static final FullRebuild INSTANCE = new FullRebuild();

            private FullRebuild() {
            }
        }
    }

    /** 同一性公共前缀长度。 */
    public static int commonPrefixLength(List<LogSqlEntry> old, List<LogSqlEntry> new_) {
        int n = Math.min(old.size(), new_.size());
        int i = 0;
        while (i < n && old.get(i) == new_.get(i)) i++;
        return i;
    }

    /** 同一性公共后缀长度（不与 prefix 重叠）。 */
    public static int commonSuffixLength(List<LogSqlEntry> old, List<LogSqlEntry> new_, int prefix) {
        int n = Math.min(old.size(), new_.size()) - prefix;
        int i = 0;
        while (i < n && old.get(old.size() - 1 - i) == new_.get(new_.size() - 1 - i)) i++;
        return i;
    }

    /** old 的 [aStart..] 与 new 的 [bStart..] 前 length 个元素是否同一。 */
    public static boolean identityPrefix(List<LogSqlEntry> old, int aStart, List<LogSqlEntry> new_, int bStart, int length) {
        if (old.size() - aStart < length || new_.size() - bStart < length) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            if (old.get(aStart + i) != new_.get(bStart + i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 可见列表差分：流式灌入时把「clear+全量重建」降阶为「尾部追加 / 头部淘汰+追加」。
     *
     * 判定顺序：
     *  1. 头部淘汰对齐（evicted>0 且 old 去头后与 new 前缀同一）→ HeadEvictAppend；
     *  2. 前缀/后缀差分 → 纯插入（含尾部追加）/ 尾部纯移除 / 无变化；
     *  3. 其余（过滤、搜索、去重裁剪、排序导致的离散增删）→ FullRebuild。
     */
    public static VisibleDiff diffVisible(List<LogSqlEntry> old, List<LogSqlEntry> new_, int evicted) {
        if (evicted > 0 && old.size() >= evicted && new_.size() >= old.size() - evicted
                && identityPrefix(old, evicted, new_, 0, old.size() - evicted)) {
            List<LogSqlEntry> appended = new_.subList(old.size() - evicted, new_.size());
            return new VisibleDiff.HeadEvictAppend(evicted, appended);
        }
        int prefix = commonPrefixLength(old, new_);
        int suffix = commonSuffixLength(old, new_, prefix);
        int removed = old.size() - prefix - suffix;
        int added = new_.size() - prefix - suffix;
        if (removed == 0 && added == 0) {
            return VisibleDiff.Same.INSTANCE;
        }
        if (removed == 0 && added >= 1 && added <= MAX_SYNC_APPEND) {
            return new VisibleDiff.Insert(prefix, new_.subList(prefix, prefix + added));
        }
        if (added == 0 && suffix == 0) {
            return new VisibleDiff.TailRemove(prefix);
        }
        return VisibleDiff.FullRebuild.INSTANCE;
    }

    // ---------- 列表渲染辅助（T-LogListFreeze-04 片段通道；渲染器与 SqlLogPanel 共用） ----------

    /** 元信息灰（时间戳/来源/徽章；与原 HTML 通道 #9E9E9E 一致）。T-UN-13（T-UiNative）：改 namedColor，亮值不变。 */
    public static final SimpleTextAttributes LIST_META_GRAY =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, MpvsUiColors.META_GRAY);

    /**
     * T-CrudColor：按标记形态应用「色条 / 整行淡背景」——<b>两个列表渲染器共用</b>（§1.2.1）。
     *
     * 三分支：
     *  - 关闭 / OTHER（tint = null）→ 与改造前逐字节一致；
     *  - {@link SqlListTypeColor#STYLE_BAR} → 色条着色，单元格背景走平台选中填充（色条不受影响，选中不丢色）；
     *  - {@link SqlListTypeColor#STYLE_BACKGROUND} → <b>未选中</b>行底色与列表背景淡混色（类型标记）；
     *    选中行交给平台选中填充（T-UN-09 描边退役——自研选中视觉整体下线，不再干预 Border）。
     */
    public static void applyCrudColorMark(
            JPanel cell,
            JPanel colorBar,
            javax.swing.border.Border normalBorder,
            Color tint,
            boolean isSelected,
            javax.swing.JList<?> list) {
        applyCrudColorMark(cell, colorBar, normalBorder, tint, isSelected, list, false);
    }

    public static void applyCrudColorMark(
            JPanel cell,
            JPanel colorBar,
            javax.swing.border.Border normalBorder,
            Color tint,
            boolean isSelected,
            javax.swing.JList<?> list,
            boolean dashed) {
        Color listBg = list != null ? list.getBackground() : cell.getBackground();
        Color selectionBg = list != null ? list.getSelectionBackground() : listBg;
        switch (SqlListTypeColor.styleOf()) {
            case SqlListTypeColor.STYLE_BAR: {
                // T-DdlTypeColor：DDL 走虚线绘制。把形态告知色条面板（自绘时读它），
                // 而不是在这里直接画——绘制逻辑归组件自己，本函数只管「该显示什么」。
                if (colorBar instanceof TypeColorBar) ((TypeColorBar) colorBar).setDashed(dashed);
                if (tint == null) {
                    setOpaqueIfChanged(colorBar, false);
                } else {
                    setBackgroundIfChanged(colorBar, tint);
                    setOpaqueIfChanged(colorBar, true);
                }
                setBorderIfChanged(cell, normalBorder);
                setBackgroundIfChanged(cell, isSelected ? selectionBg : listBg);
                break;
            }
            case SqlListTypeColor.STYLE_BACKGROUND: {
                setOpaqueIfChanged(colorBar, false);
                setBorderIfChanged(cell, normalBorder);
                setBackgroundIfChanged(cell, isSelected ? selectionBg
                        : (tint == null ? listBg
                        : SqlListTypeColor.blend(listBg, tint, SqlListTypeColor.MIX_NORMAL)));
                break;
            }
            default: { // STYLE_OFF
                setOpaqueIfChanged(colorBar, false);
                setBorderIfChanged(cell, normalBorder);
                setBackgroundIfChanged(cell, isSelected ? selectionBg : listBg);
                break;
            }
        }
    }

    /**
     * 仅在变化时设置边框（T-CrudColor 性能守卫）。
     *
     * 实测（JBR 21）：{@code JComponent.setBorder(新实例)} <b>即使值与旧值相同也会触发 repaint() +1</b>，
     * 而传入<b>同一实例</b>则 revalidate/repaint 均为 0。渲染器逐格调用，若每格无脑赋值就会把
     * 渲染热路径变成「每格一次重绘调度」——正是 T-LogListFreeze 那类副作用累积问题的成因。
     * 用<b>同一性</b>（{@code !=}）比较：本函数只会在预建的两个 Border 实例间切换，身份比较即可，
     * 且避免 CompoundBorder.equals 的深度比较开销。
     */
    private static void setBorderIfChanged(JPanel cell, javax.swing.border.Border border) {
        if (cell.getBorder() != border) {
            cell.setBorder(border);
        }
    }

    /**
     * 仅在变化时设置背景（T-CrudColor 性能守卫）。
     *
     * 实测（JBR 21）：{@code setBackground(新 Color 实例)} 即使 RGB 相同也会触发 repaint() +1；
     * 传入同一实例则为 0。配合 {@link SqlListTypeColor#colorOf} 的实例缓存，同色格不再产生任何 repaint。
     */
    private static void setBackgroundIfChanged(JPanel target, Color color) {
        if (!java.util.Objects.equals(color, target.getBackground())) {
            target.setBackground(color);
        }
    }

    /** 仅在变化时设置不透明（setOpaque 同值本身零副作用，此处为语义显式化）。 */
    private static void setOpaqueIfChanged(JPanel target, boolean opaque) {
        if (target.isOpaque() != opaque) {
            target.setOpaque(opaque);
        }
    }

    // ----------
    // T-PerfSweep3 #3：SimpleDateFormat 复用——formatTimestampFragment 是「每可见单元格渲染 +
    // 每条目搜索匹配/批量复制」的双热路径（SqlLogPanel 与 HistorySqlLogPanel 两面板共用本单点），
    // 此前每次调用新建 SimpleDateFormat。SimpleDateFormat 非线程安全，照 SqlLogAutoSaver 的
    // T-Perf-12 先例做 ThreadLocal + 格式串键缓存：键=格式串天然跟随设置变更（换格式=新条目，
    // 无需失效钩子）；消费形态是 EDT 渲染/搜索与右键菜单，ThreadLocal 在覆盖多线程的同时免同步。
    // format(Date) 每次完整重置内部 calendar，复用同一实例输出与逐次新建逐字节一致；
    // 缓存规模上界=用户可配置的格式串种类数（个位数量级），非法格式串构造即抛不进缓存、
    // 每次重试构造（与逐次新建同语义，仍由调用处 catch 回落默认格式）。
    // ----------
    private static final ThreadLocal<Map<String, SimpleDateFormat>> TIMESTAMP_FORMATTER_CACHE =
            ThreadLocal.withInitial(HashMap::new);

    private static SimpleDateFormat timestampFormatter(String formatStr) {
        return TIMESTAMP_FORMATTER_CACHE.get().computeIfAbsent(formatStr, SimpleDateFormat::new);
    }

    /**
     * 时间戳片段（T-LogSearchRowTime 收口为条目级）：未开启时间戳返回 null。
     * 片段文本带尾随空格做段间距（原 HTML span 尾空格语义）；时间来源跟随设置
     * （「日志时间」源且条目有原始日志时间时用之，否则捕获时间）——排序口径 displayTimeOf 同规则。
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatTimestampFragment(LogSqlEntry entry) {
        PluginSettings.State state = PluginSettings.getInstance().getState();
        if (!state.getLogTimestampEnabled()) {
            return null;
        }
        long ts;
        if (PluginSettings.LOG_TIMESTAMP_SOURCE_LOG.equals(state.getLogTimestampSource())
                && entry.logTimestamp() != null) {
            ts = entry.logTimestamp();
        } else {
            ts = entry.timestamp();
        }
        String formatted;
        try {
            formatted = timestampFormatter(state.getLogTimestampFormat()).format(new Date(ts));
        } catch (IllegalArgumentException e) {
            formatted = timestampFormatter(SqlLogPanel.DEFAULT_TIMESTAMP_FORMAT).format(new Date(ts));
        }
        return new kotlin.Pair<>("[" + formatted + "] ", LIST_META_GRAY);
    }

    /** 耗时片段：颜色分档与原 HTML 通道一致（选中白/无耗时灰/慢红/偏慢橙/正常绿）；无耗时显示 "—" 占位。 */
    public static kotlin.Pair<String, SimpleTextAttributes> formatDurationFragment(Long ms, boolean isSelected) {
        return formatDurationFragment(ms, isSelected, null);
    }

    /**
     * 耗时片段（全参形态）：颜色分档与原 HTML 通道一致；无耗时显示 "—" 占位。
     *
     * <p>T-HdAbsorb D215：近似档（{@link DurationKind#APPROXIMATE}，控制台日志解析通道）文本带 {@code ~} 前缀；
     * 精确档（agent）与 null（未知/旧条目）形态逐字节不变（零回归锚点）。</p>
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatDurationFragment(
            Long ms, boolean isSelected, DurationKind kind) {
        long threshold = PluginSettings.getInstance().getState().getSlowQueryThresholdMs();
        Color color;
        if (isSelected) {
            // T-UN-13（T-UiNative）：五档写死色 → namedColor（亮值不变）
            color = MpvsUiColors.DURATION_SELECTED;
        } else if (ms == null) {
            color = MpvsUiColors.DURATION_NONE;             // 灰：无耗时
        } else if (ms >= threshold) {
            color = MpvsUiColors.DURATION_SLOW;             // 红：慢查询
        } else if (ms >= threshold / 2) {
            color = MpvsUiColors.DURATION_WARN;             // 橙：偏慢
        } else {
            color = MpvsUiColors.DURATION_OK;               // 绿：正常
        }
        String text = (ms != null) ? ((kind == DurationKind.APPROXIMATE ? "~" : "") + ms + "ms") : "—";
        return new kotlin.Pair<>(text + " ", new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, color));
    }

    /** M56 T-M56-02：增强捕获角标已按用户要求移除（增强为默认通道，逐行标来源属噪音）。 */

    /**
     * O-90：同模板计数徽章（N+1 捕获后聚类标记）——counts[structureKey] 达
     * {@link LogSqlModelsKt#TEMPLATE_BADGE_MIN_COUNT} 才显示「×N 同模板」，与去重 ⨉N 徽章相邻同落点（元信息行尾）。
     * 计数由调用方传面板全量条目的 {@link LogSqlModelsKt#structureKeyCounts} 聚合快照（徽章计数不随当前过滤波动）；
     * 无计数/未达阈值返回 null 不显示。文案走双语 bundle（log.panel.templateBadge）；着色
     * {@link MpvsUiColors#TEMPLATE_N1}（选中白同规）。
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatTemplateCountFragment(
            LogSqlEntry entry,
            Map<String, Integer> counts,
            boolean isSelected) {
        Integer n = counts.get(entry.structureKey());
        if (n == null) {
            return null;
        }
        if (n < LogSqlModelsKt.TEMPLATE_BADGE_MIN_COUNT) {
            return null;
        }
        Color color = isSelected ? new Color(0xFFFFFF) : MpvsUiColors.TEMPLATE_N1;
        return new kotlin.Pair<>(
                MpSqlVisualizerBundle.message("log.panel.templateBadge", n) + " ",
                new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, color));
    }

    /**
     * T-HdAbsorb D216：N+1 嫌疑徽章（第一刀）——同模板计数达 {@link NplusOneSuspect#DEFAULT_MIN_COUNT}
     * （Registry 可调）判嫌疑，落点与「×N 同模板」相邻（元信息行尾），红色加粗作行动信号。
     * Registry {@code sqlvis.log.nplusOneSuspect} 关闭即不显示（回退通道）；与展示徽章并存
     * （阈值 5 > 3，嫌疑条目两枚徽章都可见，语义分层：计数提示 vs 行动建议）。
     *
     * <p>第二刀（D216 收口）：{@code nplusOneSuspects} 非 null 时走<b>窗口判定</b>——嫌疑集由
     * {@code SqlLogEntryBuffer.windowSuspectKeys} 按刷新拍产出（同线程滑动窗分桶 + null 线程会话级回落），
     * 本函数只查键在场；null（历史页/未接线调用方）保持第一刀会话级计数判定，逐字不变。</p>
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatNplusOneSuspectFragment(
            LogSqlEntry entry, Map<String, Integer> counts, boolean isSelected) {
        return formatNplusOneSuspectFragment(entry, counts, isSelected, null);
    }

    /** N+1 嫌疑徽章（全参形态，窗口嫌疑键集注入见三参重载 KDoc）。 */
    public static kotlin.Pair<String, SimpleTextAttributes> formatNplusOneSuspectFragment(
            LogSqlEntry entry, Map<String, Integer> counts, boolean isSelected, java.util.Set<String> nplusOneSuspects) {
        Integer n = counts.get(entry.structureKey());
        if (n == null) {
            return null;
        }
        if (!NplusOneSuspect.enabledProvider.invoke()) {
            return null;
        }
        boolean suspect = nplusOneSuspects != null
                ? nplusOneSuspects.contains(entry.structureKey())
                : NplusOneSuspect.isSuspect(n);
        if (!suspect) {
            return null;
        }
        Color color = isSelected ? new Color(0xFFFFFF) : MpvsUiColors.NPLUS_ONE_SUSPECT;
        return new kotlin.Pair<>(
                MpSqlVisualizerBundle.message("log.panel.nplusOneBadge", n) + " ",
                new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, color));
    }

    /**
     * T-AgentDialectLoop：目标库角标（agent 通道由连接 URL 推断）；未知返回 null 不显示。
     *
     * <p>T-DataSourceBadgeMode（O-133，D135 显示侧门控）：默认仅显示数据库类型——{@code ·} 分隔符唯一产自
     * {@link cn.song.mybatisplus.visualizer.log.agent.JdbcUrlDialects#badgeName}，OFF 态切其前段即纯方言段
     * （落盘/历史读回/MCP 检索链仍消费全量串，后开开关不丢信息，切换即时生效）；
     * ON 态原样全量（{@code [MySQL · jpa_demo@localhost:3306]}）。无 {@code ·} 分隔符的串（方言解析失败仅存
     * 连接事实）OFF 态原样保留——辨不出方言时保留最后上下文优于显示空白。null 恒 null 不显示。
     * 热路径直读设置沿 {@link #formatDurationFragment} 先例（每 cell 一次服务查找，V38 基准同量级）。
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatDatabaseFragment(LogSqlEntry entry, boolean isSelected) {
        String full = entry.databaseName();
        if (full == null) {
            return null;
        }
        String db = cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().getState().getDataSourceBadgeDetail()
                ? full
                : full.contains(" · ") ? full.substring(0, full.indexOf(" · ")) : full;
        Color color = isSelected ? new Color(0xFFFFFF) : new Color(0x00695C);
        return new kotlin.Pair<>("[" + db + "] ", new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, color));
    }

    /**
     * T-McpAuditTrail T-MAT-05：MCP 通道徽标——{@code source == MCP}（MCP 执行类工具跑过的语句）才显示，
     * 其余来源返回 null 不显示（与目标库角标同规：未知即不占位，零噪音）。
     *
     * <p>落点与既有角标一致（时间/耗时/目标库之后、来源之前），协议同为
     * {@code Pair<String, SimpleTextAttributes>?}——两页渲染器（{@link LogEntryListCellRenderer} 与历史页
     * {@link HistoryCellRenderer}）共用本函数，避免「同条目两页显示不一致」。
     * 读回侧来源由 {@link SqlSource#MCP} 的 pd 载荷回填（见 SqlLogParamCodec）。
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatMcpFragment(LogSqlEntry entry, boolean isSelected) {
        if (entry.source() != SqlSource.MCP) return null;
        Color color = isSelected ? new Color(0xFFFFFF) : new Color(0x7B1FA2);
        return new kotlin.Pair<>("[MCP] ", new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, color));
    }

    /** M56 T-M56-05：影响行数片段（DML 语义；null 未知不显示）。 */
    public static kotlin.Pair<String, SimpleTextAttributes> formatUpdateCountFragment(LogSqlEntry entry, boolean isSelected) {
        Long u = entry.updateCount();
        if (u == null) {
            return null;
        }
        // 负值 = 无有效计数（JDBC getUpdateCount 的 -1 语义；旧版 agent 会误报 -1）→ 不显示
        if (u < 0) {
            return null;
        }
        Color color = isSelected ? new Color(0xFFFFFF) : new Color(0x607D8B);
        return new kotlin.Pair<>("(" + u + " rows) ", new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, color));
    }

    /** M56 T-M56-05：报错片段（errorText 同列展示；红字截断首段，悬停完整文本在预览窗）。 */
    public static kotlin.Pair<String, SimpleTextAttributes> formatErrorFragment(LogSqlEntry entry) {
        String err = entry.errorText();
        if (err == null) {
            return null;
        }
        String oneLine = ERROR_FRAGMENT_WHITESPACE_REGEX.matcher(err).replaceAll(" ");
        String text = oneLine.length() > 80 ? oneLine.substring(0, 80) + "…" : oneLine;
        return new kotlin.Pair<>("⛔ " + text + " ",
                new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, new Color(0xD32F2F)));
    }

    /**
     * F3（T-FramePrefixDisplay）：来源段的「前缀剔空回退」后缀文案——逐字契约，测试按压字断言。
     *
     * <p>为什么必须可见：这个位置是<b>用户自己登记的前缀把它剔掉</b>之后才回退出来的，不标出来就会被读成
     * 「这是一条业务 SQL 的位置」；而直接留空（修复前行为）会被读成「增强捕获没抓到来源」——
     * 两者都是误导，标注才是第三种、也是唯一可自查的形态（用户看到它就知道该去改前缀表）。
     *
     * <p><b>措辞为什么是「已按前缀过滤」而不是「框架帧」</b>（T-SourceFrameAlignment 文案订正，
     * 2026-12-14）：回退帧不一定是框架帧。用户把前缀登记得宽一点（如 {@code com.corp.} 同时覆盖框架包与业务包）
     * 时，{@code StackLocator.locatePrefilteredFallback} 的 {@code isSelectableBusinessFrame} 会选中<b>业务帧</b>
     * 作为主位置（实测形态 c2-iii：primary = {@code OrderServiceImpl}，而旧文案把它标成「框架帧」，等于把业务帧
     * 说成框架帧，用户会去改前缀表却改不掉任何东西）。故文案只陈述<b>能证成的那一半</b>——「这个位置被你的前缀
     * 过滤过」；至于它是框架还是业务，类名本身就写着，不需要我们再断言一次。
     */
    public static final String SOURCE_PREFIX_FALLBACK_MARK = "⚠已按前缀过滤";

    /**
     * T-SourceFrameAlignment（F3 (c2) 收尾）：来源段的「回退帧在工程内无源码」后缀文案——逐字契约，
     * 测试按压字断言。
     *
     * <p>与 {@link #SOURCE_PREFIX_FALLBACK_MARK} 的区别就是「能不能跳」：前者的位置在工程里能找到（点一下就到
     * 那一行），后者的位置只是捕获现场的一行文字（JAR 里没有源码），点一下必然「找不到源码位置」。
     * 两种状态用同一句文案就是在骗用户，所以必须分开——这也正是计划册 §七 判据 1 要的
     * 「要么两链同源，要么显示明示不可跳转且跳转确实不动」。
     *
     * <p><b>为什么本句不含「已按前缀过滤」</b>（2026-12-14 二改）：本字段只在 {@code sourceFrameFallback == true}
     * 时才置位（{@code SourceFrameAlignment}），把过滤事实重复写进本句会让它<b>包含</b>
     * {@link #SOURCE_PREFIX_FALLBACK_MARK} 成为其前缀——两种状态一眼扫过去就分不开（用例
     * {@code 形态c2_…改标显示} 的「同一句话不能既表示能跳」判据直接红）。故本句只陈述本形态独有、且可证成的
     * 事实：<b>没有源码、跳不过去</b>。
     */
    public static final String SOURCE_FRAME_JAR_ONLY_MARK = "⚠无源码，不可跳转";

    /** 来源片段：未知来源返回 null；选中态走组件前景（selectionForeground），非选中灰。 */
    public static kotlin.Pair<String, SimpleTextAttributes> formatSourceFragment(LogSqlEntry entry, boolean isSelected) {
        String source;
        if (SourceMarkers.isMpPaginationCount(entry.sourceFile())) {
            source = "MP 分页计数";
        } else if (entry.sourceFile() != null) {
            // F-44-7：标记路径始终使用正斜杠（与 CallerSourceLocator 一致），不能用 File.separatorChar
            String file = entry.sourceFile();
            String name = file.substring(file.lastIndexOf('/') + 1);
            source = entry.sourceLine() > 0 ? name + ":" + entry.sourceLine() : name;
        } else {
            return null;
        }
        // F3：位置来自「前缀剔空后的回退」时追加可见标记（历史页与列表共用本函数，两页显示口径一致）。
        // T-SourceFrameAlignment (c2)：回退帧在工程内没有源码时改标「不可跳转」——同一句话不能既表示
        // 「点一下能到」又表示「点一下找不到」，故 jar-only 优先于前缀标记。
        String mark;
        if (SourceMarkers.isMpPaginationCount(entry.sourceFile())) {
            mark = "";
        } else if (entry.sourceFrameJarOnly()) {
            mark = " " + SOURCE_FRAME_JAR_ONLY_MARK;
        } else if (entry.sourceFrameFallback()) {
            mark = " " + SOURCE_PREFIX_FALLBACK_MARK;
        } else {
            mark = "";
        }
        return new kotlin.Pair<>("[" + source + "]" + mark + " ",
                isSelected ? SimpleTextAttributes.REGULAR_ATTRIBUTES : LIST_META_GRAY);
    }

    /**
     * T-LogLaunchIdentity：来源位置<b>之前</b>的「模块名#启动类名」片段（{@code showLaunchIdentityInLogList}
     * 门控，默认关）。
     *
     * <p>与 {@link #formatSourceFragment} / {@link #formatMethodFragment} 同形（方括号 + 尾空格），属性完全对齐
     * 来源片段；选中态由 {@code bindHeaderLine} 的 {@code selectedAttributes} 统一覆盖，片段层只给非选中态。
     * 无启动身份（控制台桥 / 旧日志 / 未挂载进程 / 两字段都空）返回 null，不占位、不改动既有形态；
     * 只有一半信息时如实显示已知的一半（见 {@code launchIdentityLabel}）。
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatLaunchIdentityFragment(LogSqlEntry entry,
                                                                                        boolean isSelected) {
        if (!cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().getState()
                .getShowLaunchIdentityInLogList()) {
            return null;
        }
        String label = cn.song.mybatisplus.visualizer.log.agent.LaunchIdentityKt.launchIdentityLabel(
                entry.launchModuleName(), entry.launchMainClass());
        if (label == null) {
            return null;
        }
        return new kotlin.Pair<>("[" + label + "] ",
                isSelected ? SimpleTextAttributes.REGULAR_ATTRIBUTES : LIST_META_GRAY);
    }

    /**
     * T-SlowQueryNetAttribution T2（BB-0009）：网络链路疑似徽章——耗时达阈值<b>且</b>该条目端点的
     * 网络基线读数异常（判定唯一口径 {@link NetworkLatencyAttribution#isNetworkSuspect}）时产出
     * {@code [网络链路 210ms] } 或 {@code [网络探测超时] }，橙色加粗（选中态白），与「慢查询」的红分层：
     * 这条耗时可能来自链路而非 SQL 本身。
     *
     * <p>四道门都不误标（开关关 / 无端点 / 无新鲜读数 / 未达阈值 → null，不占位）——控制台与历史
     * 读回条目没有端点，输出与改前逐字节一致。
     *
     * <p>{@code readings} 是面板级快照（{@code NetworkLatencyService.snapshot()}，每刷新拍取一次），随流式灌入
     * 每拍变化——故本函数挂在 {@link SqlEntryPresentation#headerBadgeFragments} 的<b>动态徽章段</b>，
     * 不进条目级静态缓存（进缓存会吞更新）。
     *
     * <p>反向验证锚点：把本函数改成恒 null（或摘掉 headerBadgeFragments 的接线），
     * {@code NetworkSuspectBadgeTest} 的徽章用例恰红。
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatNetworkSuspectFragment(
            LogSqlEntry entry, boolean isSelected,
            java.util.Map<String, NetworkLatencyReading> readings) {
        if (readings == null || readings.isEmpty()) return null;
        long threshold = cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().getState()
                .getSlowQueryThresholdMs();
        if (!NetworkLatencyAttribution.isNetworkSuspect(entry, threshold, readings)) return null;
        NetworkLatencyReading reading = readings.get(entry.networkEndpoint());
        if (reading == null) return null;
        java.awt.Color color = isSelected
                ? new java.awt.Color(0xFFFFFF)
                : cn.song.mybatisplus.visualizer.util.MpvsUiColors.NETWORK_SUSPECT;
        // 探测失败/超时（latestRttMs 为 null）与有读数两种形态各走一个双语键
        String text = reading.latestRttMs() != null
                ? cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle.message(
                        "log.panel.networkLatencyBadge", reading.latestRttMs())
                : cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle.message(
                        "log.panel.networkProbeTimeoutBadge");
        return new kotlin.Pair<>(text + " ", new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, color));
    }

    /**
     * T-LogMethodName：{@code mapperStatement} → 「类名#方法名」显示串。纯字符串操作，无正则、无 PSI、无服务查找。
     *
     * <p>两条通道的字段语义本来就不同（见 {@code LogSqlEntry.mapperStatement} 的 KDoc）：
     * <ul>
     * <li>控制台桥：MyBatis 语句 id {@code com.example.mapper.UserMapper.selectById}——<b>mapper 接口</b>，不是调用点；</li>
     * <li>增强捕获：调用栈业务帧 {@code DeviceInfoServiceImpl#joinRightAlias}——与 {@code LogSqlEntry.sourceFile} 同一帧。</li>
     * </ul></p>
     *
     * <p>所以本函数只做「取简单类名 + 方法名」，不与来源文件比对：列表里两段并排显示，
     * 硬拼成一段会造出不存在的成员（{@code UserServiceImpl#selectById}）。场景清单见
     * {@code docs/开发计划/20261105-1254-T-LogMethodName-SQL列表来源后显示类名与方法名-开发计划.md} §3.3。</p>
     *
     * <p>不可解析一律返回 null——宁可不显示，不显示错的：null / 空白 / 无 {@code .} 也无 {@code #} /
     * 类名段为空 / 方法段为空。内部类原样保留 {@code $}（{@code Outer$Inner.selectById} → {@code Outer$Inner#selectById}）。</p>
     */
    public static String mapperStatementLabel(String mapperStatement) {
        String raw = mapperStatement == null ? "" : mapperStatement.trim();
        if (raw.isEmpty()) return null;
        // agent 形态优先：'#' 右侧是方法名，左侧可能是简单类名也可能带包名（混写兜底）
        int hash = raw.lastIndexOf('#');
        if (hash >= 0) {
            String cls = substringAfterLastDot(raw.substring(0, hash)).trim();
            String method = raw.substring(hash + 1).trim();
            return cls.isEmpty() || method.isEmpty() ? null : cls + "#" + method;
        }
        // 桥通道形态：最后一段是方法名，倒数第二段是简单类名
        int dot = raw.lastIndexOf('.');
        if (dot <= 0 || dot == raw.length() - 1) return null;
        String cls = substringAfterLastDot(raw.substring(0, dot)).trim();
        String method = raw.substring(dot + 1).trim();
        return cls.isEmpty() || method.isEmpty() ? null : cls + "#" + method;
    }

    /** Kotlin {@code String.substringAfterLast('.')} 等价（无分隔符返回全串）。 */
    private static String substringAfterLastDot(String s) {
        int idx = s.lastIndexOf('.');
        return idx < 0 ? s : s.substring(idx + 1);
    }

    /**
     * T-LogMethodName：来源位置之后的「类名#方法名」片段（{@code showMethodInLogList} 门控，默认关）。
     *
     * <p>与 {@link #formatSourceFragment} 并排产出（来源段在前、本段在后），属性完全对齐来源片段；
     * 选中态由 {@code bindHeaderLine} 的 {@code selectedAttributes} 统一覆盖，片段层只给非选中态。
     * 没有方法名（Hibernate / JdbcTemplate / ShardingSphere / MP 分页计数 / 旧日志）返回 null，
     * 不占位、不改动既有形态。</p>
     */
    public static kotlin.Pair<String, SimpleTextAttributes> formatMethodFragment(LogSqlEntry entry, boolean isSelected) {
        if (!cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().getState().getShowMethodInLogList()) {
            return null;
        }
        String label = mapperStatementLabel(entry.mapperStatement());
        if (label == null) {
            return null;
        }
        return new kotlin.Pair<>("[" + label + "] ",
                isSelected ? SimpleTextAttributes.REGULAR_ATTRIBUTES : LIST_META_GRAY);
    }
}
