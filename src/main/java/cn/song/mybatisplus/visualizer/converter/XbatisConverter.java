package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.LikePosition;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SetClause;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import com.intellij.openapi.project.Project;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * xbatis（原 mybatis-mp）QueryChain / UpdateChain / DeleteChain 转换器（XB，M44 其他 ORM 第一批，矩阵 §6）。
 *
 * <p>结构镜像 LambdaQueryConverter → QueryWrapperParser 委派：xbatis 条件方法名与 MP lambda
 * <b>高度重合</b>（javap cn.xbatis 1.10.8 {@code db.sql.api.cmd.executor.method.IConditionMethod} 与
 * 旧坐标 cn.mybatis-mp 1.8.1-RC3 实证：eq/ne/gt/lt/between/notBetween/in/notIn/isNull/isNotNull/
 * orderByAsc/orderByDesc/limit 与 MP 同名），差异方法名逐一归一化后委托 MP 解析器：</p>
 *
 * <ul>
 *  <li>{@code gte} / {@code lte}（xbatis 无 ge/le 短名）→ ge / le；</li>
 *  <li>{@code like(LikeMode, col, v)}：xbatis 首参为 {@code db.sql.api.cmd.LikeMode} 枚举（ALL/LEFT/RIGHT）——
 *      映射 like / likeLeft / likeRight；notLike 同法；iLike/notILike（大小写不敏感）近似
 *      like/notLike（MySQL 默认 CI，方言差异注释见矩阵口径）；</li>
 *  <li>{@code andNested(Consumer)} / {@code orNested(Consumer)} → and / or（嵌套 lambda 组）；</li>
 *  <li>{@code empty/notEmpty}（xbatis 空串语义）→ <b>不归一化、不删除</b>：原样交给 QueryWrapperParser，
 *      由 parser 的未识别分支记名。此前在这里返回空列表是主动把一条本来能报的名字藏起来
 *      （DELETE 少 notEmpty = 多删空串以外的行），现在错误方向一致地变成可见（D302 X1）；</li>
 *  <li>{@code where(Getter, Function)} / {@code and(Getter, Function)} 复杂 Function 条件形态 → 暂不建模。</li>
 * </ul>
 *
 * <p>终结点（get/getOptional/list/cursor/count/exists/paging/execute）由 WrapperLocator
 * chainTerminalMethodNames 剔除，不入链。链家族语义分派：</p>
 * <ul>
 *  <li>UpdateChain：set(...) 家族调用（javap IUpdateSetMethod）→ UpdateStatement；</li>
 *  <li>DeleteChain：WrapperLocator 置 deleteConsumed → DeleteStatement；</li>
 *  <li>QueryChain（默认）→ QueryWrapperParser SELECT。</li>
 * </ul>
 *
 * <p>双坐标（cn.xbatis. / cn.mybatis-mp.）识别见 WrapperLocator（FQN 前缀 + 工厂简名双重门控）。</p>
 */
public final class XbatisConverter implements WrapperConverter {

    /** 单例（Kotlin object 转换）。 */
    public static final XbatisConverter INSTANCE = new XbatisConverter();

    /** xbatis LikeMode 枚举引用占位文本特征（{@code LikeMode.ALL} / {@code db.sql.api.cmd.LikeMode.LEFT}）。 */
    private static final String LIKE_MODE_MARKER = "LikeMode";

    /** xbatis set 家族方法名（javap IUpdateSetMethod：set(...) 全重载）。 */
    private static final Set<String> SET_METHODS = Set.of("set");

    /** xbatis like 族方法（javap IConditionMethod：like/notLike/iLike/notILike，首参 LikeMode）。 */
    private static final Set<String> LIKE_MODE_METHODS = Set.of("like", "notLike", "iLike", "notILike");

    private XbatisConverter() {
    }

    @Override
    public Set<WrapperType> getSupportedTypes() {
        return Set.of(WrapperType.XBATIS);
    }

    @Override
    public SqlStatement convert(WrapperChain chain, TableInfo table, Project project) {
        // 归一化阶段丢弃/近似的名字（X3：未知 LikeMode 值）与 parser 的未识别名合并后一并带出
        List<String> droppedNames = new ArrayList<>();
        List<WrapperCall> calls = normalize(chain.getCalls(), droppedNames);
        // 1. UpdateChain：set 调用存在 → UPDATE（set 列赋值 + 其余条件 WHERE）
        boolean hasSetCall = false;
        for (WrapperCall call : calls) {
            if (SET_METHODS.contains(call.getMethodName())) {
                hasSetCall = true;
                break;
            }
        }
        if (hasSetCall) {
            return updateStatement(table, calls, droppedNames);
        }
        // 2. DeleteChain：条件链转 DELETE
        if (chain.isDeleteConsumed()) {
            // D290：解析产物整体带出——只取 .getConditions() 会**丢掉 .getUnknownMethods()**，
            // 于是 xbatis 自研链方法（如 byKeyword）在 DELETE 上零提示；DELETE 少条件是清表级别的
            // 后果，比 SELECT 少条件更危险，必须可见。
            SelectStatement parsed = parseConditions(table, calls);
            return new DeleteStatement(table, parsed.getConditions(), List.of(), null, List.of(), null,
                    null, List.of(), mergeUnknown(parsed.getUnknownMethods(), droppedNames));
        }
        // 3. QueryChain（默认）：SELECT（方法名归一后与 MP lambda 语义一致，直接委托）
        SelectStatement parsed = new QueryWrapperParser(table).parse(chain.copy(chain.getWrapperType(),
                chain.getEntityClass(), calls, chain.getConstructorAlias(), chain.isDeleteConsumed(),
                chain.isCountConsumed(), chain.isExistsConsumed(), chain.isUpdateEntityConsumed(),
                chain.getPageLimit()));
        if (droppedNames.isEmpty()) {
            return parsed;
        }
        return copyWithUnknownMethods(parsed, mergeUnknown(parsed.getUnknownMethods(), droppedNames));
    }

    /**
     * 条件子集解析（嵌套链形态，复用 QueryWrapperParser 的条件树）。
     *
     * <p>D290：返回<b>完整解析产物</b>而不是 List&lt;Condition&gt;——只取 conditions 会把解析期为
     * 「已识别但没还原出来」和「压根不认识」的方法名（SqlStatement.unknownMethods）
     * 丢掉，DELETE / UPDATE 于是静默少条件。</p>
     */
    private SelectStatement parseConditions(TableInfo table, List<WrapperCall> calls) {
        WrapperChain nested = new WrapperChain(WrapperType.NESTED, table.getEntityClassName(), calls);
        return new QueryWrapperParser(table).parse(nested);
    }

    /** 留痕池合并：parser 侧 + 归一化侧 droppedNames，去重保序。 */
    private static List<String> mergeUnknown(List<String> base, List<String> dropped) {
        LinkedHashSet<String> merged = new LinkedHashSet<>(base);
        merged.addAll(dropped);
        return List.copyOf(merged);
    }

    /** copy 到新 unknownMethods 的便捷构造（字段沿 base 其余值不变）。 */
    private static SelectStatement copyWithUnknownMethods(SelectStatement base, List<String> unknownMethods) {
        return new SelectStatement(base.getTable(), base.getSelectColumns(), base.getTableAlias(), base.getJoins(),
                base.getDistinct(), base.getConditions(), base.getGroupBy(), base.getHaving(), base.getOrderBy(),
                base.getLimit(), base.getRawFirst(), base.getRawAround(), base.getRawFirstParams(),
                base.getRawAroundParams(), base.getComment(), base.getUnions(), base.getFromSubQuery(),
                base.getFillClauses(), unknownMethods);
    }

    // ------------------------------------------------------------------
    // 方法名归一化（xbatis → MP 解析器语义）
    // ------------------------------------------------------------------

    /**
     * 归一化 xbatis 差异方法名（见类 KDoc）；MP 同名方法原样保留。
     * like 族 LikeMode 首参移除并按模式归位 like/likeLeft/likeRight。
     *
     * @param dropped 归一化期无法确定语义的名字（X3：未知 LikeMode 值）——原样带出到面板，
     *                不做静默近似；由调用方并入语句的 unknownMethods。
     */
    private List<WrapperCall> normalize(List<WrapperCall> calls, List<String> dropped) {
        List<WrapperCall> result = new ArrayList<>();
        for (WrapperCall call : calls) {
            String methodName = call.getMethodName();
            if (LIKE_MODE_METHODS.contains(methodName)) {
                result.addAll(normalizeLikeMode(call, dropped));
            } else if ("gte".equals(methodName)) {
                result.add(call.copy("ge", call.getArgs()));
            } else if ("lte".equals(methodName)) {
                result.add(call.copy("le", call.getArgs()));
            } else if ("andNested".equals(methodName)) {
                result.add(call.copy("and", call.getArgs()));
            } else if ("orNested".equals(methodName)) {
                result.add(call.copy("or", call.getArgs()));
            } else {
                // D302 X1：empty/notEmpty 原样交给 parser 未识别分支记名（不再静默丢弃）
                result.add(call);
            }
        }
        return result;
    }

    /**
     * like 族 LikeMode 首参归一化：{@code like(LikeMode.LEFT, col, v)} → {@code likeLeft(col, v)}。
     * 形态守卫：3 参且首参为非列引用（LikeMode 枚举引用占位）才按模式形态解析，
     * 其余形态（2 参直接 like）原样降级为 ANYWHERE。
     */
    private List<WrapperCall> normalizeLikeMode(WrapperCall call, List<String> dropped) {
        List<WrapperArg> args = call.getArgs();
        if (args.size() < 2) {
            return List.of(call);
        }
        String modeText = null;
        if (args.get(0) instanceof WrapperArg.ValueArg first) {
            SqlValue value = first.getValue();
            if (value instanceof SqlValue.Placeholder placeholder) {
                modeText = placeholder.getSource();
            } else if (value instanceof SqlValue.Literal literal) {
                modeText = literal.getUnquoted();
            }
        }
        boolean hasMode = args.size() >= 3 && modeText != null && modeText.contains(LIKE_MODE_MARKER);
        List<WrapperArg> rest = hasMode ? new ArrayList<>(args.subList(1, args.size())) : args;
        LikePosition position = hasMode ? likePositionOf(modeText == null ? "" : modeText) : LikePosition.ANYWHERE;
        if (hasMode && position == null) {
            // X3：枚举值不在 LEFT/RIGHT/ALL 内（新版本 LikeMode 常量）——% 位置无法判定，
            // 按 ANYWHERE 近似渲染的同时必须记名，不能把未知模式当成 %v%。
            dropped.add(WrapperConverterKt.callSummaryLabel(call));
            position = LikePosition.ANYWHERE;
        }
        String baseName;
        switch (call.getMethodName()) {
            case "iLike" -> baseName = "like";
            case "notILike" -> baseName = "notLike";
            default -> baseName = call.getMethodName();
        }
        String mapped;
        if (position == LikePosition.LEFT) {
            mapped = "like".equals(baseName) ? "likeLeft" : "notLikeLeft";
        } else if (position == LikePosition.RIGHT) {
            mapped = "like".equals(baseName) ? "likeRight" : "notLikeRight";
        } else {
            mapped = baseName;
        }
        return List.of(new WrapperCall(mapped, rest));
    }

    /** LikeMode 枚举文本（ALL/LEFT/RIGHT，末段大写）→ LikePosition；未知值返回 null（调用方记名）。 */
    private LikePosition likePositionOf(String modeText) {
        int dotIndex = modeText.lastIndexOf('.');
        String tail = dotIndex >= 0 ? modeText.substring(dotIndex + 1) : modeText;
        String upper = tail.toUpperCase(Locale.ROOT);
        if ("LEFT".equals(upper)) {
            return LikePosition.LEFT;
        }
        if ("RIGHT".equals(upper)) {
            return LikePosition.RIGHT;
        }
        if ("ALL".equals(upper)) {
            return LikePosition.ANYWHERE;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // UPDATE / DELETE 语句构建
    // ------------------------------------------------------------------

    /**
     * UpdateChain set 调用 → SET 子句：{@code set(User::getName, "x")} → {@code SET user_name = 'x'}。
     *
     * <p>X2：列/值还原不出时该列<b>不能静默不写</b>——sets 全空时生成器不拼 SET，产出
     * {@code UPDATE t_user WHERE ...}（语法非法）。失败调用原文进 UpdateStatement.unparsedSets，
     * buildWarning 已渲染该字段，故零 UI 改动即可见。</p>
     */
    private SqlStatement updateStatement(TableInfo table, List<WrapperCall> calls, List<String> droppedNames) {
        List<SetClause> sets = new ArrayList<>();
        List<String> unparsedSets = new ArrayList<>();
        List<WrapperCall> conditionCalls = new ArrayList<>();
        for (WrapperCall call : calls) {
            if (SET_METHODS.contains(call.getMethodName())) {
                ColumnRef column = !call.getArgs().isEmpty() ? WrapperConverterKt.asColumn(call.getArgs().get(0)) : null;
                if (column == null) {
                    unparsedSets.add(WrapperConverterKt.callSummaryLabel(call));
                    continue;
                }
                SqlValue value = call.getArgs().size() > 1 ? WrapperConverterKt.asValue(call.getArgs().get(1)) : null;
                if (value == null) {
                    unparsedSets.add(WrapperConverterKt.callSummaryLabel(call));
                    continue;
                }
                sets.add(new SetClause(new ColumnRef(column.getColumnName()), value));
            } else {
                conditionCalls.add(call);
            }
        }
        // D290：同 DELETE——未识别方法名随语句带出（少条件的 UPDATE 命中行集合比预期大得多）
        SelectStatement parsed = parseConditions(table, conditionCalls.stream()
                .filter(c -> !SET_METHODS.contains(c.getMethodName())).toList());
        return new UpdateStatement(table, sets, parsed.getConditions(), null, null, List.of(),
                unparsedSets, List.of(), mergeUnknown(parsed.getUnknownMethods(), droppedNames), null);
    }
}
