package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.SqlFragment;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.sql.PlaceholderPositionsKt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 共享实参解析辅助（各 converter 复用；对应 psi 层 WrapperArg 产物）。
 */
public final class WrapperConverterKt {
    private WrapperConverterKt() {
    }

    /** 片段中无来源可追溯的占位符所用的中性来源名。 */
    public static final String UNKNOWN_PARAM = "?";

    /** 实参转列：ColumnArg 直接取；ValueArg(字面量) 视为字符串列名（MP 字符串字段版）。 */
    public static ColumnRef asColumn(WrapperArg arg) {
        if (arg instanceof WrapperArg.ColumnArg ca) return ca.getColumn();
        if (arg instanceof WrapperArg.ValueArg va) {
            SqlValue v = va.getValue();
            if (v instanceof SqlValue.Literal lit) {
                return new ColumnRef(null, lit.getUnquoted(), null, null, null, null, null);
            }
        }
        return null;
    }

    /** 实参转值。 */
    public static SqlValue asValue(WrapperArg arg) {
        if (arg instanceof WrapperArg.ValueArg va) return va.getValue();
        return null;
    }

    /**
     * 实参转「原始 SQL 片段」（T-UpdateSetSqlConcat）：文本 + 占位符来源。
     *
     * <p>片段位置（setSql/setApply/apply/exists/last/having/inSql/compareSql/first/comment/applyFunc/selectFunc
     * /MPJ 字符串 join）的实参在 MP 里是<b>原样拼进语句的 SQL 文本</b>，不做 JDBC 参数绑定：静态段必须保留，
     * 运行期段用 {@code ?} 近似（{@code "amount = amount * " + rate} → {@code amount = amount * ?}）。
     *
     * <p>值位置（eq/set 的值实参）<b>不得</b>用本函数——那里整个字符串是一个绑定参数，只能渲染 {@code ?}
     * （{@code eq("name", "pre" + x)} 是 {@code name = ?}，不是 {@code name = pre?}）。
     *
     * @return 片段（文本 + 与文本中 {@code ?} 一一对应的来源）；纯运行期片段（无任何静态段）返回 null，
     *         调用方按既有语义放弃该片段
     */
    public static SqlFragment asSqlFragment(WrapperArg arg) {
        SqlValue value = arg instanceof WrapperArg.ValueArg va ? va.getValue() : null;
        if (value instanceof SqlValue.Literal lit) {
            String unquoted = lit.getUnquoted();
            // 字面量里用户自写的 `?` 也是一次参数占位，须占位以保持参数表对齐
            int placeholderCount = PlaceholderPositionsKt.placeholderPositions(unquoted).size();
            List<String> params = new ArrayList<>(placeholderCount);
            for (int i = 0; i < placeholderCount; i++) {
                params.add(UNKNOWN_PARAM);
            }
            return new SqlFragment(unquoted, params);
        }
        if (value instanceof SqlValue.Placeholder ph) {
            return ph.getFragment();
        }
        return null;
    }

    /**
     * 片段模板渲染（T-UpdateSetSqlConcat）：{@code {i}} 绑定参数替换 + 按最终文本顺序收集占位符来源。
     *
     * <ul>
     *   <li>{@code {i}}：替换为第 i 个绑定值（字面量取 {@code raw}、运行期值写 {@code ?} 并登记来源）；
     *       绑定值缺失（null）时保留 {@code {i}} 原样（与既有 {@code replace} 跳过语义一致）</li>
     *   <li>模板自带的 {@code ?}：按顺序消耗 fragment 的来源，<b>只认真实占位符位点</b>
     *       （字符串字面量/注释内的 {@code ?} 不消耗、不登记——{@code first("/*+ ...(" + ms + ") *&#47;")}
     *       这类不能凭空多出来源）</li>
     *   <li>自带来源不足时补中性来源 {@link #UNKNOWN_PARAM}，<b>宁可名字含糊也不能让参数表整体错位</b></li>
     * </ul>
     */
    public static SqlFragment renderSqlFragment(SqlFragment fragment, List<SqlValue> values) {
        String template = fragment.getText();
        Set<Integer> templatePlaceholders = new HashSet<>(PlaceholderPositionsKt.placeholderPositions(template));
        StringBuilder text = new StringBuilder(template.length() + 8);
        // 输出文本位点 → 来源；最后按输出的真实占位符位点过滤（`{i}` 插进注释/引号时不留痕）
        List<Integer> markPositions = new ArrayList<>();
        List<String> markSources = new ArrayList<>();
        List<String> templateParams = fragment.getParams();
        int index = 0;
        int paramIndex = 0;
        while (index < template.length()) {
            if (template.charAt(index) == '{') {
                int close = template.indexOf('}', index);
                Integer binding = null;
                if (close > index) {
                    try {
                        binding = Integer.parseInt(template.substring(index + 1, close));
                    } catch (NumberFormatException ignored) {
                        // Kotlin toIntOrNull：非数字保持 null
                    }
                }
                if (binding != null && binding < values.size()) {
                    SqlValue value = values.get(binding);
                    if (value == null) {
                        text.append(template, index, close + 1);
                    } else if (value instanceof SqlValue.Literal lit) {
                        String raw = lit.getRaw();
                        for (int i = 0; i < raw.length(); i++) {
                            if (raw.charAt(i) == '?') {
                                markPositions.add(text.length() + i);
                                markSources.add(UNKNOWN_PARAM);
                            }
                        }
                        text.append(raw);
                    } else if (value instanceof SqlValue.Placeholder ph) {
                        markPositions.add(text.length());
                        markSources.add(ph.getSource());
                        text.append('?');
                    }
                    index = close + 1;
                    continue;
                }
            }
            if (template.charAt(index) == '?' && templatePlaceholders.contains(index)) {
                markPositions.add(text.length());
                markSources.add(paramIndex < templateParams.size() ? templateParams.get(paramIndex) : UNKNOWN_PARAM);
                paramIndex++;
            }
            text.append(template.charAt(index));
            index++;
        }
        Set<Integer> effective = new HashSet<>(PlaceholderPositionsKt.placeholderPositions(text.toString()));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < markPositions.size(); i++) {
            if (effective.contains(markPositions.get(i))) {
                out.add(markSources.get(i));
            }
        }
        return new SqlFragment(text.toString(), out);
    }

    /** 为列引用补表别名（MPJ 主表场景），已有别名时保持不变。 */
    public static ColumnRef withTableAlias(ColumnRef column, String alias) {
        return column.getTableAlias() == null
                ? new ColumnRef(alias, column.getColumnName(), column.getAlias(), column.getFunction(),
                column.getRawExpr(), column.getEntityClass(), column.getType())
                : column;
    }

    // ==================================================================
    // D284/D285/D290/D294/D311/D297/D299：共享判据与留痕（master 侧 WrapperConverter.kt 增量）
    // ==================================================================

    /**
     * 首参是否为布尔条件前缀（{@code true}/{@code false} 字面量或运行时布尔表达式占位符）；
     * 列引用（ColumnArg）恒为列。
     *
     * <p>D284：从三处（MpjJoinSupport / MpjLambdaConverter / MpjQueryConverter）收敛到一处——
     * 「哪些实参算条件前缀」是与 join 名族绑定的同一语义，三份私有副本一改就漂（L117）。
     */
    static boolean isFlagArgument(WrapperArg arg) {
        if (arg instanceof WrapperArg.ColumnArg) return false;
        SqlValue value = asValue(arg);
        // T-UpdateSetSqlConcat：带片段形态的运行期实参是 SQL 片段（`leftJoin("... " + x, ...)`），
        // 不是布尔前缀——否则片段会被当 flag 吞掉，真正的片段位被错取成第二参
        if (value instanceof SqlValue.Placeholder && asSqlFragment(arg) != null) return false;
        if (value instanceof SqlValue.Literal lit) {
            return "true".equals(lit.getUnquoted()) || "false".equals(lit.getUnquoted());
        }
        return value instanceof SqlValue.Placeholder;
    }

    /**
     * D285/D290：解析失败的结构方法调用 → 面板留痕用的名字（{@code leftJoin(address t1)} /
     * {@code union(RefundEntity)}）。
     *
     * <p>为什么带实参原文：失败时用户最需要知道「哪一条没了」。只写方法名的话，
     * 一条链上两个 {@code leftJoin}（或两个 {@code fill}）就无法区分——而这正是「子句静默消失」
     * 最难自查的地方（少一张表 = 笛卡尔积、少一段 UNION = 结果集少一半，SQL 语法照常合法，
     * 肉眼根本看不出）。
     *
     * <p>D290：入参从「仅 join」泛化为「任何结构方法调用」——join 与 union/from/around/fill/
     * selectCollection 共用同一份摘要实现（L117：名字族规则必须同源，不得复制第二份）。
     * 形态与 UpdateJoinConverter 的 {@code unparsedSets} 同款（{@code setApply(...)} 原文摘要），
     * 两条留痕最终都进面板同一条红字（unknownMethods 池），措辞一致。
     */
    static String callSummaryLabel(WrapperCall call) {
        StringBuilder sb = new StringBuilder(call.getMethodName()).append('(');
        List<WrapperArg> args = call.getArgs();
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(callArgLabel(args.get(i)));
        }
        return sb.append(')').toString();
    }

    /**
     * D294：{@code selectAll(Class[, as])} 的列展开（MPJ 官方语义，两处 converter 共用）。
     *
     * <p>MPJ 源码实证（{@code mybatis-plus-join-core-1.5.8-sources.jar}）：
     * {@code MPJQueryWrapper.java:243-251 / MPJLambdaQueryWrapper.java:222-230}——
     * 按指定实体的列 + 别名前缀展开，与「无参全列」完全不是一回事。此前 {@code selectAll} 在
     * SILENT 白名单里而两个 converter 都没实现它 → {@code selectAll(Address.class, "a")} 被
     * 静默渲染成主表全列，SELECT 列表整段语义错且零提示。
     *
     * <p>本函数放在共享文件里而非各写一份：两处 converter 的语义逐字相同，复制必然漂移（L117）。
     *
     * @param call       {@code selectAll} 调用
     * @param mainTable  主表（单参形态的默认展开对象 + 别名来源）
     * @param mainAlias  主表别名（单参形态用它做前缀，与 MPJ 的 {@code alias} 字段等价）
     * @return 列清单；解析不出实体时返回 null（由调用方留痕——比静默产出主表全列安全）
     */
    static List<ColumnRef> expandSelectAll(WrapperCall call, TableInfo mainTable, String mainAlias) {
        List<WrapperArg> args = call.getArgs();
        WrapperArg first = (args.size() > 0) ? args.get(0) : null;
        if (!(first instanceof WrapperArg.EntityRefArg)) return null;
        TableInfo entity = ((WrapperArg.EntityRefArg) first).getTableInfo();
        TableInfo target = entity.getColumns().isEmpty() ? mainTable : entity;
        if (target.getColumns().isEmpty()) return null;
        // 第二参为别名字符串（MPJ `as`）；缺省用主表别名
        String alias = null;
        WrapperArg second = (args.size() > 1) ? args.get(1) : null;
        if (second != null && asValue(second) instanceof SqlValue.Literal lit
                && lit.getUnquoted() != null && !lit.getUnquoted().isBlank()) {
            alias = lit.getUnquoted();
        }
        if (alias == null) alias = mainAlias;
        List<ColumnRef> out = new ArrayList<>();
        for (cn.song.mybatisplus.visualizer.model.ColumnInfo c : target.getColumns()) {
            out.add(new ColumnRef(alias, c.getColumnName()));
        }
        return out;
    }

    /**
     * D285：该结构方法调用是被条件前缀关掉的（{@code leftJoin(false, "...")} / {@code around(false, f, l)}）
     * ——MPJ 整条跳过，正确的空语义。
     *
     * <p>D290 泛化：判据本身与 join 名族解耦了——{@code around(boolean condition, String firstSql,
     * String lastSql)} 是 {@code Join} 接口上与 join 同款的 {@code maybeDo} 形态（MPJ 1.5.9 javap 实证），
     * 两处共用本判定。三个 join 解析入口 + MpjLambdaConverter 的 around 分支共用，避免
     * 「一处当失败留痕、一处当空语义」的口径漂移（L117）。
     */
    static boolean isSkippedByConditionFlag(WrapperCall call) {
        return call.getArgs().size() >= 2 && isFalseLiteral(argAt(call.getArgs(), 0));
    }

    static boolean isFalseLiteral(WrapperArg arg) {
        return arg != null && asValue(arg) instanceof SqlValue.Literal lit && "false".equals(lit.getUnquoted());
    }

    // ------------------------------------------------------------------
    // D297/D299：last 尾缀透传
    // ------------------------------------------------------------------

    /** MP last 段方法名（{@code last("LIMIT n")} / {@code last("AND version = 1")}）。 */
    public static final String RAW_TAIL_METHOD = "last";

    /**
     * D297：非 limit 尾缀片段（{@code last("AND version = 1")}）——原样追加到语句尾部的透传通道。
     * limit 形态返回 null（由各语句模型的 {@code limit} 槽承载）。
     */
    public static SqlFragment rawTailFragment(WrapperChain chain) {
        WrapperCall lastCall = null;
        for (WrapperCall c : chain.getCalls()) {
            if (RAW_TAIL_METHOD.equals(c.getMethodName())) lastCall = c;
        }
        if (lastCall == null) return null;
        List<WrapperArg> args = lastCall.getArgs();
        SqlFragment fragment = args.isEmpty() ? null : asSqlFragment(args.get(0));
        if (fragment == null) return null;
        return isLimitTail(fragment.getText()) ? null : fragment;
    }

    /** D299 粒度升级后标签形如 {@code last(AND flag = 1)}——判据统一走本函数。 */
    public static boolean isRawTailLabel(String label) {
        return RAW_TAIL_METHOD.equals(label) || label.startsWith(RAW_TAIL_METHOD + "(");
    }

    static boolean isLimitTail(String text) {
        return text.stripLeading().toLowerCase().startsWith("limit");
    }

    /** 包内桥接（QueryWrapperParser.isLimitPrefixed 判据同源，L117）。 */
    public static boolean isLimitTailForParser(String text) {
        return isLimitTail(text);
    }

    // ------------------------------------------------------------------
    // D311：MPJ 无显式别名 join 的默认别名（`t` + 全局表序号）
    // ------------------------------------------------------------------

    /**
     * D311：MPJ 无显式别名 join 的默认别名——{@code t} + 全局表序号，不是实体类名首字母小写。
     *
     * <p>与 MPJ 1.5.8 真实渲染逐字核对（脱离数据源直接调 {@code getFrom()}，一次性探针实测）：
     * 连续无别名 join 得 t1、t2…；显式别名优先但仍占用一个序号；字符串 SQL join 不占序号。
     * 依据：{@code JoinAbstractLambdaWrapper.java:458-472} 取 {@code newIndex = tableIndex}
     * （从 1 起、每个类 join 自增）；字符串 SQL join 走 {@code instanceEmpty()}，不进 tableIndex。
     *
     * <p>已知边界：{@code ConfigProperties.tableAlias} 默认 {@code t}，但 MPJ 允许用户全局改前缀；
     * 本仓固定按默认值推断（计划册 §四 已登记为已知边界，不在本任务解决）。
     */
    public static final class MpjDefaultJoinAlias {
        private MpjDefaultJoinAlias() {
        }

        /** 默认前缀（{@code ConfigProperties.tableAlias} 默认值）。 */
        public static final String PREFIX = "t";

        /**
         * 该 join 调用是否参与表序号分配（类形态）。
         *
         * <p>与 {@code MpjJoinSupport.parseJoin} 的形态 5/6 判定同源：首参为实体引用（{@code XxxDO.class}）
         * 或类名字面量才是类 join；字符串 SQL join（含空格/括号/{/独立 on）与自定义关键字
         * {@code join(keyWord, cond, sql)} 走 {@code instanceEmpty()}，不占号。
         */
        public static boolean isClassJoin(WrapperCall call) {
            if (!MpjJoinSupport.JOIN_METHODS.contains(call.getMethodName())) return false;
            if ("join".equals(call.getMethodName())) return false;
            List<WrapperArg> args = call.getArgs();
            WrapperArg first = args.isEmpty() ? null : args.get(0);
            if (first == null) return false;
            if (first instanceof WrapperArg.EntityRefArg) return true;
            if (first instanceof WrapperArg.ValueArg) {
                if (isFlagArgument(first)) return false;
                SqlFragment fragment = WrapperConverterKt.asSqlFragment(first);
                String text = fragment != null ? fragment.getText() : null;
                if (text == null) return false;
                // 与 parseJoin 的字符串 SQL 判定互斥：含 SQL 结构的不是类 join（`.class` 明确是类）
                if (text.stripTrailing().endsWith(".class")) return true;
                return !(text.indexOf(' ') >= 0 || text.indexOf('(') >= 0 || text.indexOf('{') >= 0);
            }
            return false;
        }
    }

    /**
     * D311：显式别名（{@code leftJoin(Class, "rel", ...)}）——优先于序号，但仍占用一个序号。
     *
     * <p>覆盖 MpjLambdaConverter 既有分派的别名位形态（L117：parseJoin 与 assignMpjJoinAliases
     * 共用本函数，不各写一份）：
     * <ul>
     *   <li>5 参右别名 {@code (Class, "别名", 左列, "右别名", 右列)} → 第 2 参</li>
     *   <li>5 参别名 + ext {@code (Class, "别名", 左列, 右列, ext -> ...)} → 第 2 参</li>
     *   <li>4 参带别名 {@code (Class, "别名", 左列, 右列)} / {@code (Class, "别名", on -> ...)} → 第 2 参</li>
     *   <li>子表 MConsumer 带别名 {@code (Class, table -> ..., "别名", 左列, 右列)} → 第 3 参</li>
     *   <li>4 参右别名 {@code (Class, 左列, "右别名", 右列)} → 右别名作用于主表，不是本表别名 → null</li>
     * </ul>
     */
    static String explicitJoinAlias(WrapperCall call) {
        List<WrapperArg> args = call.getArgs();
        for (int[] spec : new int[][]{
            // {判定形态标记, literal 下标}——按 master when 分支逐条对应
            {0, 2}, // 子表 MConsumer 带别名
            {1, 1}, // 5 参右别名 / 别名 + ext
            {2, 1}, // 4 参带别名（右参非列）
            {3, 1}, // 4 参带别名（列对）
        }) {
            Integer alias = matchExplicitAlias(args, spec[0]);
            if (alias != null) {
                return literalAt(args, alias);
            }
        }
        return null;
    }

    private static Integer matchExplicitAlias(List<WrapperArg> args, int kind) {
        switch (kind) {
            case 0: // 子表 MConsumer 带别名：(Class, MConsumer, "别名", 左列, 右列)
                if (args.size() >= 5 && args.get(1) instanceof WrapperArg.NestedArg
                    && args.get(2) instanceof WrapperArg.ValueArg && args.get(3) instanceof WrapperArg.ColumnArg) {
                    return 2;
                }
                return null;
            case 1: // 5 参右别名 / 别名 + ext：第 2 参为别名
                if (args.size() == 5 && args.get(1) instanceof WrapperArg.ValueArg
                    && args.get(2) instanceof WrapperArg.ColumnArg) {
                    return 1;
                }
                return null;
            case 2: // 4 参带别名（右参非列）
                if (args.size() == 4 && args.get(1) instanceof WrapperArg.ValueArg
                    && !(args.get(2) instanceof WrapperArg.ColumnArg)) {
                    return 1;
                }
                return null;
            case 3: // 4 参带别名（列对）
                if (args.size() == 4 && args.get(1) instanceof WrapperArg.ValueArg
                    && args.get(2) instanceof WrapperArg.ColumnArg && args.get(3) instanceof WrapperArg.ColumnArg) {
                    return 1;
                }
                return null;
            default:
                return null;
        }
    }

    private static String literalAt(List<WrapperArg> args, int index) {
        if (index < 0 || index >= args.size()) return null;
        if (!(args.get(index) instanceof WrapperArg.ValueArg va)) return null;
        if (!(va.getValue() instanceof SqlValue.Literal lit)) return null;
        String text = lit.getUnquoted();
        return (text != null && !text.isEmpty()) ? text : null;
    }

    /** 包内桥接（MpjJoinSupport 单条 join 现算别名用）。 */
    static String explicitJoinAliasForSupport(WrapperCall call) {
        return explicitJoinAlias(call);
    }

    /**
     * D311：一次 join 解析的唯一别名事实来源——parseJoin（ON/FROM 两侧）、buildAliasToTable、
     * attributeJoinColumns（列归属）、delete 目标全部从这一份读，避免各算一份导致 ON 与 FROM 对不上
     * （A47 的 {@code Unknown column}）。键用调用对象身份而非内容：同一条链上两个逐字相同的 join
     * 是两个不同的表序号，内容相等不能合并。
     */
    public static final class MpjJoinAliases {
        private final Map<WrapperCall, String> byCall;
        /** 实体类名（简单名/全限定名都登记）→ join 别名；同一类多次 join 取首个（对齐 TableList.getByClassFirst）。 */
        private final Map<String, String> classToAlias;
        /** join 别名 → 关联表 TableInfo（供 fill 等按别名反查）。 */
        private final Map<String, TableInfo> aliasToTable;

        public MpjJoinAliases(Map<WrapperCall, String> byCall,
                              Map<String, String> classToAlias,
                              Map<String, TableInfo> aliasToTable) {
            this.byCall = byCall;
            this.classToAlias = classToAlias;
            this.aliasToTable = aliasToTable;
        }

        /** 该次 join 的别名；非类 join 或未分配返回 null。 */
        public String aliasOf(WrapperCall call) {
            return byCall.get(call);
        }

        public Map<String, String> getClassToAlias() {
            return classToAlias;
        }

        public Map<String, TableInfo> getAliasToTable() {
            return aliasToTable;
        }
    }

    /**
     * D311：按调用顺序给类 join 分配 MPJ 真实别名（{@code t1}、{@code t2}…；显式别名优先但仍占号）。
     *
     * @param joinCalls 链上全部 join 调用（必须是完整列表：被 selectCollection 去重掉的普通 join
     *   在 MPJ 里依然存在且占号，少传会导致其后所有序号前移）
     */
    static MpjJoinAliases assignMpjJoinAliases(List<WrapperCall> joinCalls) {
        Map<WrapperCall, String> byCall = new java.util.IdentityHashMap<>();
        Map<String, String> classToAlias = new LinkedHashMap<>();
        Map<String, TableInfo> aliasToTable = new LinkedHashMap<>();
        int nextIndex = 1;
        for (WrapperCall call : joinCalls) {
            if (!MpjDefaultJoinAlias.isClassJoin(call)) continue;
            int index = nextIndex++;
            String alias = explicitJoinAlias(call) != null ? explicitJoinAlias(call) : (MpjDefaultJoinAlias.PREFIX + index);
            byCall.put(call, alias);
            List<WrapperArg> args = call.getArgs();
            WrapperArg first = args.isEmpty() ? null : args.get(0);
            TableInfo tableInfo = first instanceof WrapperArg.EntityRefArg e ? e.getTableInfo() : null;
            if (tableInfo != null) {
                classToAlias.putIfAbsent(tableInfo.getEntityClassName(), alias);
                aliasToTable.putIfAbsent(alias, tableInfo);
            } else {
                String className = null;
                if (asValue(first) instanceof SqlValue.Literal lit) {
                    String raw = lit.getRaw();
                    if (raw.endsWith(".class")) raw = raw.substring(0, raw.length() - ".class".length());
                    className = raw.trim();
                }
                if (className != null && !className.isEmpty()) classToAlias.putIfAbsent(className, alias);
            }
        }
        return new MpjJoinAliases(byCall, classToAlias, aliasToTable);
    }

    /** D285/D290：结构方法调用摘要的单参标签（列名 / 字面量原文 / 运行期来源名 / 其他省略号）。 */
    private static String callArgLabel(WrapperArg arg) {
        if (arg instanceof WrapperArg.ColumnArg ca) {
            return ca.getColumn().getColumnName();
        }
        if (arg instanceof WrapperArg.ValueArg va) {
            SqlValue value = va.getValue();
            if (value instanceof SqlValue.Literal lit) return lit.getUnquoted();
            if (value instanceof SqlValue.Placeholder ph) return ph.getSource();
        }
        return "…";
    }

    private static WrapperArg argAt(List<WrapperArg> args, int i) {
        return (i >= 0 && i < args.size()) ? args.get(i) : null;
    }
}
