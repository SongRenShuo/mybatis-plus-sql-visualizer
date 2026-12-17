package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.StringJoiner;

/**
 * 语句模型「留痕」→ 面板文案的唯一来源（D295）。
 *
 * <p>为什么单独成文件：这段文案原先内联在
 * {@code cn.song.mybatisplus.visualizer.ui.SqlPreviewService.buildWarning} 里，
 * 只有 Wrapper 链能用到（{@code buildPreviewResult} → {@code buildWarning}）。非 Wrapper 的三个家族
 * （EasyQuery / MyBatis Dynamic SQL / Querydsl）走 {@code SqlPreviewService.convertOtherOrm}，
 * 那条路从不调 {@code buildWarning}——于是同一批「解析不出来的链方法」在 Wrapper 链上有红字、
 * 在这三家上完全静默。
 *
 * <p>D295 的本意不是让三条链各写一份相似的文案（那必然漂移，L117），而是让它们与 Wrapper 链
 * <b>逐字同源</b>：{@code buildWarning} 调这里的纯函数，三家 converter 也调这里的纯函数。
 *
 * <p>边界：这里只管两段与语句模型字段一一对应的文案——
 * {@link #unknownMethodsWarning} ← 语句模型的 {@code unknownMethods} 留痕、
 * {@link #unparsedSetsWarning} ← {@link UpdateStatement} 的 {@code unparsedSets}。
 *
 * <p>「无 WHERE 的 UPDATE/DELETE」那段（BlockAttack）不在这里——三条非 Wrapper 链各有自己的
 * 全表写警示（且措辞与 MP 的 BlockAttack 拦截器无关），拆出来会让两处文案互相污染。
 *
 * <p>{@link #conditionlessUnknownsRefusal} 是 D295 新增的拒绝文案：三条链此前在「零条件 + 有未识别方法」
 * 时会产出 {@code SELECT 全列 FROM 表}（无 WHERE、零警示）。拒绝形态与 Wrapper 路径
 * （{@code SqlPreviewService} 的 REFUSE_CONDITIONLESS）对齐：<b>SQL 置空 + 明确说明为什么不给</b>，
 * 绝不输出看起来正常的全表 SQL。判据后续收窄两档（见 {@link #shouldRefuseConditionless} 的注释）：
 * 只对 SELECT 生效、只认条件族留痕。
 *
 * <p>Kotlin→Java：master 侧为 package 级扩展函数（internal），此处并入宿主类
 * （原 Kt 门面类与文件名不一致致编译红——laneA2 遗留，本笔改回与文件名一致）的
 * package-private 静态方法，跨包调用点（ui/SqlPreviewService 等）同步改为静态调用。
 */
public final class UnknownMethodsWarning {

    private UnknownMethodsWarning() {
    }

    /**
     * 语句模型的 unknownMethods 直取门面（D300 laneA 补）。
     *
     * <p>master 侧 {@code SqlStatement.unknownMethods} 在基类；k2j 侧字段仍散在
     * SELECT/UPDATE/DELETE 三个子类（车道E 收口时归并），基类取不到——这里按子类直取，
     * 未知子类回反射兜底。调用方（EasyQuery/MDS 等的拒绝与合成路径）不再各自 instanceof。
     */
    static java.util.Collection<String> unknownMethodsOf(SqlStatement statement) {
        if (statement instanceof SelectStatement select) {
            return select.getUnknownMethods();
        }
        if (statement instanceof UpdateStatement update) {
            return update.getUnknownMethods();
        }
        if (statement instanceof DeleteStatement delete) {
            return delete.getUnknownMethods();
        }
        return reflectionUnknownMethods(statement);
    }

    /**
     * 未识别链方法留痕文案（D264 修5 / D278 缺口 C 的原文案，逐字搬来）。
     *
     * @param names 解析期未识别的链方法名（按出现顺序、已去重）
     * @return 文案；空表返回 null（无留痕即无红字）
     */
    public static String unknownMethodsWarning(Collection<String> names) {
        if (names == null || names.isEmpty()) {
            return null;
        }
        StringJoiner joiner = new StringJoiner("、");
        for (String name : names) {
            joiner.add("`" + name + "`");
        }
        return "⚠ [预览] 有 " + names.size() + " 个链方法无法静态解析，其条件未出现在 SQL 中：" + joiner;
    }

    /**
     * SET 片段留痕文案（T-UpdateSetSqlConcat 原文案，逐字搬来）。
     *
     * @param sets 解析失败的 SET 调用原文
     * @return 文案；空表返回 null
     */
    static String unparsedSetsWarning(Collection<String> sets) {
        if (sets == null || sets.isEmpty()) {
            return null;
        }
        StringJoiner joiner = new StringJoiner("；");
        for (String set : sets) {
            joiner.add(set);
        }
        return "⚠ [预览] 有 " + sets.size() + " 处 SET 片段无法静态解析，已省略：" + joiner;
    }

    /**
     * 零条件 + 有未识别条件族段 → 拒绝产出文案（D295，对齐 Wrapper 路径 REFUSE_CONDITIONLESS）。
     *
     * <p>「零条件」本身不是问题（{@code queryable(X.class).selectAll()} 就是合法的全表查询）；问题是
     * <b>链上有我们解析不了的条件方法</b>——那些方法很可能正是 WHERE 的来源。此时产出全表 SQL，用户会
     * 以为该查询本就没有过滤条件（R10 事故形态的镜像）。
     *
     * <p>判据见 {@link #shouldRefuseConditionless}（只对 SELECT、只认条件族留痕）。
     *
     * @param family 家族名（EasyQuery / MyBatis Dynamic SQL / Querydsl），进文案便于用户定位
     * @param names  未识别的链方法名
     */
    static String conditionlessUnknownsRefusal(String family, Collection<String> names) {
        StringJoiner joiner = new StringJoiner("、");
        for (String name : names) {
            joiner.add("`" + name + "`");
        }
        return "⚠ 检测到 " + family + " 链，但无法解析其条件链：链上 "
            + joiner
            + " 无法静态展开，而其余调用不产生任何 WHERE 条件。"
            + "为避免输出缺少 WHERE 的全表 SQL，此处不提供预览。";
    }

    /**
     * 结构性留痕的方法名（投影 / 分组 / 排序 / 联表 / 分页 / 集合运算）。
     *
     * <p>这族方法丢失会让 SQL 少一段结构，但它们不是 WHERE 的来源——零条件闸门不能用它们
     * 作为「条件全丢」的证据。判据用「方法名 + {@code (}」精确匹配（不用裸前缀）：自研 wrapper 的
     * {@code selectByStatus(...)} 这类可能是条件来源的方法名不能被误判进结构族。
     *
     * <p>这张表只留这一份：Wrapper 路径的 REFUSE_CONDITIONLESS 与三条非 Wrapper 链共用（L117）。
     * <b>未列出的方法名一律按「可能是 WHERE 来源」处理</b>——保守方向是宁可拒绝，不产出缺条件的 SQL。
     */
    private static final List<String> STRUCTURAL_TRACE_METHODS = List.of(
        // 投影（SELECT 列表）/ INSERT 的列清单
        "select", "selectAll", "selectFilter", "selectAs", "selectMax", "selectMin",
        "selectSum", "selectCount", "selectAvg", "selectDistinct", "selectIgnore",
        "columns", "values",
        // 分组 / 排序 / 去重 / 分页
        "groupBy", "groupByStr", "having", "orderBy", "orderByStr",
        "orderByAsc", "orderByDesc", "orderByAscStr", "orderByDescStr",
        "limit", "last", "distinct", "fetchFirst", "offsetWhenPresent", "toPage", "toPageResult",
        // 联表 / 集合运算
        "join", "innerJoin", "leftJoin", "rightJoin", "fullJoin", "crossJoin", "fetchJoin",
        "union", "unionAll"
    );

    /** 留痕标签是否属于结构族（见 {@link #STRUCTURAL_TRACE_METHODS}）。 */
    static boolean isStructuralTrace(String label) {
        if (label == null) {
            return false;
        }
        for (String method : STRUCTURAL_TRACE_METHODS) {
            if (label.equals(method) || label.startsWith(method + "(")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 留痕里是否存在条件族（可能是 WHERE 来源）的丢失。
     *
     * <p>只有条件族的丢失才能证明「用户写了 WHERE、我们没拿到」；结构族丢失说明的是
     * 「投影/分组/排序/联表少了一段」，与 WHERE 是否存在无关。
     */
    public static boolean hasConditionFamilyTrace(Collection<String> names) {
        if (names == null) {
            return false;
        }
        for (String name : names) {
            if (!isStructuralTrace(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 需要拒绝产出吗：查询零 WHERE 条件 且 留痕里有条件族丢失。
     *
     * <p>两条收窄都是合并态实测逼出来的（判据与 Wrapper 路径 {@code conditionlessUnknowns} 同源）：
     * <ul>
     *   <li>只对 SELECT 生效：写语句沿用各家既有的「无 WHERE 将写全表」警示并照常渲染，
     *       与 Wrapper 路径的 BlockAttack 口径一致；整段拒绝会让用户连语句都看不到
     *       （MDS {@code deleteFrom(t).where(cond)}：条件全丢但语句本身仍要呈现 + 红字）。</li>
     *   <li>只认条件族留痕：{@code selectFrom(x).groupBy(bad)} 这类本来就没有 WHERE 的查询，
     *       留痕全是结构族，拿它当「条件全丢」的证据会把合法查询整条拒掉（Querydsl Q7）。</li>
     * </ul>
     */
    public static boolean shouldRefuseConditionless(SqlStatement statement) {
        if (!(statement instanceof SelectStatement)) {
            return false;
        }
        SelectStatement select = (SelectStatement) statement;
        return (select.getConditions() == null || select.getConditions().isEmpty())
            && hasConditionFamilyTrace(selectUnknownMethods(select));
    }

    /**
     * 三条非 Wrapper 链的 warning 合成（D295）：家族自有警示 + 共享两段留痕。
     *
     * <p>顺序对齐 Wrapper 链的 {@code buildWarning} 口径：家族自有（全表写警示等）在前，
     * SET 片段留痕次之，链方法留痕最后。任何一段为空即不占位；全空返回 null（不出红字）。
     *
     * @param statement   语句模型（null = 写路径的 INSERT 模板，无 WHERE 语义）
     * @param ownWarning  家族自有警示（MDS/QD/EQ 的全表写警示）；无则 null
     */
    static String mergedChainWarning(SqlStatement statement, String ownWarning) {
        List<String> parts = new ArrayList<>();
        if (ownWarning != null && !ownWarning.isBlank()) {
            parts.add(ownWarning);
        }
        if (statement instanceof UpdateStatement) {
            String sets = unparsedSetsWarning(((UpdateStatement) statement).getUnparsedSets());
            if (sets != null) {
                parts.add(sets);
            }
        }
        String unknowns = unknownMethodsWarning(statementUnknownMethods(statement));
        if (unknowns != null) {
            parts.add(unknowns);
        }
        String joined = String.join("\n", parts);
        return joined.isBlank() ? null : joined;
    }

    /**
     * 语句模型的 unknownMethods 留痕直取（全族统一）。
     *
     * <p>master 侧 {@code SqlStatement.unknownMethods} 已上提基类（D278 缺口 C），SELECT / UPDATE /
     * DELETE 全族直取；k2j 侧模型类由车道E 同步该字段——在字段落地前这里按「子类有 getter 则直取，
     * 否则空表」兜底，避免车道A 编译期依赖车道E 的字段。
     */
    private static Collection<String> statementUnknownMethods(SqlStatement statement) {
        if (statement == null) {
            return List.of();
        }
        if (statement instanceof SelectStatement) {
            return selectUnknownMethods((SelectStatement) statement);
        }
        return reflectionUnknownMethods(statement);
    }

    private static Collection<String> selectUnknownMethods(SelectStatement statement) {
        Collection<String> direct = reflectionUnknownMethods(statement);
        return direct != null ? direct : List.of();
    }

    /**
     * 反射兜底：读取 {@code getUnknownMethods()}（车道E 落地后即为普通直取路径，反射只在前向兼容窗口生效）。
     */
    private static Collection<String> reflectionUnknownMethods(SqlStatement statement) {
        try {
            java.lang.reflect.Method m = statement.getClass().getMethod("getUnknownMethods");
            Object value = m.invoke(statement);
            return value instanceof Collection ? (Collection<String>) value : List.of();
        } catch (NoSuchMethodException e) {
            // 车道E 尚未落地 unknownMethods 字段：按「无留痕」处理
            return List.of();
        } catch (ReflectiveOperationException e) {
            return List.of();
        }
    }
}
