// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/MapParamsQueryLocator.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.psi.ArgResolver;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiSubstitutor;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeParameter;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.util.PsiTreeUtil;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Map 参数（后缀算子）查询定位器（T-MSW 车道 B，契约 §3.2）。
 *
 * <p>识别「把一个 Map 当查询参数传进来」的自研 DAO 形态：</p>
 * <pre>{@code
 * Map<String, Object> params = Map.of("name_like", "张", "age_ge", 18);
 * List<UserEntity> list = userRepository.findAllByParams(params);
 * }</pre>
 *
 * <p>键的后缀（{@code _like} / {@code _in} / {@code _between} / {@code _orderBy} …）由
 * {@link MapSuffixOperator} 拆解，值的抽取交给 {@link ArgResolver#resolveMapLiteral}（车道 A），
 * 本定位器只负责<b>认领调用点</b>、定语句种类、解析实体与分页/排序列。</p>
 *
 * <p>门控（契约 §3.2）：</p>
 * <ol>
 *  <li>方法名命中固定清单（大小写敏感，见 {@link #SELECT_METHODS}——含用户框架的单条查询入口
 *      {@code findOneByParams} / {@code getByParams} / {@code findEntityByParams}）；{@code findAll} 额外要求
 *      <b>任一实参是 Map 字面量</b>，以免抢走既有的 CRUD / {@code Specification} 形态；</li>
 *  <li>至少一个实参能被 {@link ArgResolver#resolveMapLiteral} 认成 Map；</li>
 *  <li>实体 = receiver 的 {@code PsiClassType} 第一个泛型参数 → 「接收者 → 方法声明类」泛型替换后的
 *      返回类型实参（泛型基类 + 子类调用，见 {@link #resolveEntityViaSubstitution}）→ 方法返回类型
 *      （{@code List<Entity>} / {@code Optional<Entity>} / {@code Page<Entity>}）的第一个泛型参数 → 都没有则 null（<b>不猜</b>）；</li>
 *  <li>种类由方法名派生（见 {@link MapParamsKind}）；</li>
 *  <li>{@code UPDATE} 的 SET / WHERE 分工见 {@link #classifyUpdateRoles}；</li>
 *  <li>{@code Pageable} / {@code PageRequest.of(page, size)} / {@code Sort} 实参 →
 *      {@link MapParamsQueryModel#page()} / {@link MapParamsQueryModel#orderBy()}，取不到时留非阻断说明；</li>
 *  <li>键/值不可静态解析 → {@code unresolved=true} + 说明，仍返回模型（路由层据此只提示、不出 SQL）。</li>
 * </ol>
 *
 * <p>已知边界（契约内刻意不猜，见交付回报）：{@code deleteByParams} / {@code updateByParams} 返回 {@code void}
 * 且 receiver 是<b>裸</b> Repository 接口变量时，receiver 泛型与返回类型泛型都取不到实体，
 * 此时 {@link MapParamsQueryModel#entityClass()} 为 null，路由层按 §5.1 直接返回 null（不预览）。</p>
 */
public final class MapParamsQueryLocator {

    /**
     * SELECT 类方法名（契约 §3.2 规则 1 默认清单，大小写敏感）。
     *
     * <p>末尾三个名字来自用户薄封装框架（{@code CoreCurdService}，T-JpaGenericCoreMapParams T2）：
     * 单条/实体查询入口 {@code findOneByParams} / {@code getByParams} / {@code findEntityByParams}。
     * 只收<b>语义确定</b>的名字，不做 {@code *ByParams} 前缀猜测——泛化会让派生查询与自研 DAO 互相抢锚。</p>
     */
    private static final Set<String> SELECT_METHODS = Set.of(
        "findAllByParams", "findByParams", "findListByParams", "listByParams",
        "queryByParams", "selectByParams",
        "findOneByParams", "getByParams", "findEntityByParams");

    /** COUNT 类方法名。 */
    private static final Set<String> COUNT_METHODS = Set.of("countByParams", "countAllByParams");

    /** PAGE 类方法名。 */
    private static final Set<String> PAGE_METHODS = Set.of("pageByParams", "pageQueryByParams");

    /** DELETE 类方法名。 */
    private static final Set<String> DELETE_METHODS = Set.of("deleteByParams", "deleteAllByParams", "removeByParams");

    /** UPDATE 类方法名。 */
    private static final Set<String> UPDATE_METHODS = Set.of("updateByParams", "updateAllByParams");

    /**
     * 无后缀歧义的通用方法名：{@code findAll} 只在<b>实参含 Map 字面量</b>时才认领
     * （{@code findAll(spec)} / {@code findAll()} / {@code findAll(Sort)} 一律不认领）。
     */
    private static final String FIND_ALL = "findAll";

    /** 方法名 → 语句种类（单一事实源；与契约 §3.2 规则 4 的「按名字含 count/page/delete/update 派生」等价）。 */
    private static final Map<String, MapParamsKind> METHOD_KINDS = new LinkedHashMap<>();

    /** 分页实参的类名（{@code Pageable} 家族）。 */
    private static final Set<String> PAGEABLE_TYPE_NAMES = Set.of("Pageable", "PageRequest", "Page", "Slice");

    /** 分页工厂的接收者名（{@code PageRequest.of(page, size)} / {@code Pageable.ofSize(n)}）。 */
    private static final Set<String> PAGEABLE_FACTORY_RECEIVERS = Set.of("PageRequest", "Pageable");

    /** 排序实参的类名。 */
    private static final Set<String> SORT_TYPE_NAMES = Set.of("Sort");

    /** 排序工厂的接收者名（{@code Sort.by(...)} / {@code Sort.unsorted()}）。 */
    private static final String SORT_RECEIVER = "Sort";

    /** 常见非实体类型（{@code List<String>} 之类的返回类型不能被当实体，与 {@link DerivedMethodLocator} 同口径）。 */
    private static final Set<String> COMMON_TYPE_NAMES = Set.of(
        "String", "Integer", "Long", "Short", "Byte", "Double", "Float",
        "BigDecimal", "BigInteger", "Boolean", "Character",
        "Date", "LocalDate", "LocalDateTime", "LocalTime", "Instant", "Object");

    /** UPDATE 的 SET / WHERE 分工结果。 */
    private enum UpdateRole { SET, WHERE }

    /** 非 Map 实参的归类。 */
    private enum ArgKind { PAGE, SORT, ENTITY, OTHER }

    /** 可静态展开的集合字面量工厂方法名（多值算子 {@code _in} / {@code _between} 的展开入口）。 */
    private static final Set<String> COLLECTION_FACTORY_NAMES = Set.of(
        "of", "asList", "listOf", "setOf", "singletonList", "ofNullable");

    /** Java 数值字面量（含类型后缀）。 */
    private static final Pattern NUMERIC_LITERAL = Pattern.compile("^-?\\d+(\\.\\d+)?[LlFfDd]?$");

    /** Java 数组字面量（{@code new int[]{1, 2}} / {@code new String[]{...}}），捕获花括号内容。 */
    private static final Pattern ARRAY_LITERAL =
        Pattern.compile("^new\\s+[\\w.$]+(?:<[^>]*>)?\\s*\\[\\s*]\\s*\\{(.*)}$", Pattern.DOTALL);

    /** 变量追踪最大层数（防循环引用）。 */
    private static final int MAX_TRACE_DEPTH = 3;

    /**
     * 接收者 → 方法声明类的父类型遍历深度上限（T1）。
     *
     * <p>现实继承链（类 + 接口）通常 ≤5 层；给到 8 是留出 {@code ServiceImpl → AbstractService →
     * CoreCurdService → BaseCrud → …} 这类深链，同时把「走不到声明类」的异常结构挡住。</p>
     */
    private static final int MAX_SUPERS_DEPTH = 8;

    /** SET 侧参数名关键字（契约 §3.2 规则 5）。 */
    private static final List<String> SET_NAME_KEYWORDS = List.of("set", "value", "entity", "update");

    /** WHERE 侧参数名关键字（契约 §3.2 规则 5）。 */
    private static final List<String> WHERE_NAME_KEYWORDS = List.of("where", "condition", "query", "param");

    static {
        for (String name : SELECT_METHODS) METHOD_KINDS.put(name, MapParamsKind.SELECT);
        for (String name : COUNT_METHODS) METHOD_KINDS.put(name, MapParamsKind.COUNT);
        for (String name : PAGE_METHODS) METHOD_KINDS.put(name, MapParamsKind.PAGE);
        for (String name : DELETE_METHODS) METHOD_KINDS.put(name, MapParamsKind.DELETE);
        for (String name : UPDATE_METHODS) METHOD_KINDS.put(name, MapParamsKind.UPDATE);
        METHOD_KINDS.put(FIND_ALL, MapParamsKind.SELECT);
    }

    private MapParamsQueryLocator() {
    }

    // ------------------------------------------------------------------
    // 公开 API
    // ------------------------------------------------------------------

    /**
     * 从任意锚点定位 Map 参数查询模型。
     *
     * <p>沿父链向上找第一个能被 {@link #locateCall} 认领的方法调用（链式调用时内层命中即返回）。</p>
     *
     * @param element 锚点 PSI 元素（光标所在元素 / 方法名标识符均可）
     * @return 中间模型；非本形态返回 null
     */
    public static @Nullable MapParamsQueryModel locate(@Nullable PsiElement element) {
        PsiElement current = element;
        while (current != null) {
            if (current instanceof PsiMethodCallExpression) {
                MapParamsQueryModel model = locateCall((PsiMethodCallExpression) current);
                if (model != null) return model;
            }
            current = current.getParent();
        }
        return null;
    }

    /**
     * 判断锚点是否为本定位器认领的调用点（gutter 图标 / 转化入口的快速判定）。
     *
     * <p>与 {@link #locate} 同判据（<b>含</b> Map 实参门控），因此 {@code findAll(spec)} 与
     * {@code findAll(map)} 互斥。</p>
     */
    public static boolean isAnchor(@Nullable PsiElement element) {
        return locate(element) != null;
    }

    /**
     * 方法名是否为 Map 参数封装的锚点名（纯 O(1) 集合判定，零 resolve）。
     *
     * <p>{@code findAllByParams} / {@code updateByParams} 这类名字同时满足 PartTree 的 {@code findAll…By…} 形态，
     * 但语义是「Map 后缀算子」而不是派生查询；派生判定必须先用本函数排除，否则接口声明行
     * 会被派生查询分支标锚（T-MSW 真机用例 {@code MapParamsGutterTest} 已固化该边界）。</p>
     */
    public static boolean isMapParamsMethodName(@Nullable String name) {
        return name != null && !FIND_ALL.equals(name) && METHOD_KINDS.containsKey(name);
    }

    /**
     * 从单个方法调用构建模型。
     *
     * @param call 目标调用表达式
     * @return 中间模型；方法名不在清单内 / 无 Map 实参时返回 null
     */
    public static @Nullable MapParamsQueryModel locateCall(@NotNull PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null) return null;
        MapParamsKind kind = METHOD_KINDS.get(methodName);
        if (kind == null) return null;
        PsiExpression[] arguments = call.getArgumentList().getExpressions();
        List<String> notes = new ArrayList<>();

        // 1) 实参分类：Map 字面量（车道 A 抽取）/ 分页 / 排序 / 实体
        List<String> parameterNames = parameterNamesOf(call);
        List<MapArgument> mapArgs = new ArrayList<>();
        MapParamsPage page = null;
        List<MapParamsOrder> sortOrders = null;
        boolean hasPageArg = false;
        boolean hasSortArg = false;
        boolean hasEntityArg = false;
        boolean unresolved = false;

        for (int index = 0; index < arguments.length; index++) {
            PsiExpression argument = arguments[index];
            ArgResolver.ResolvedMapLiteral literal = ArgResolver.resolveMapLiteral(argument);
            if (literal != null) {
                mapArgs.add(new MapArgument(index,
                    index < parameterNames.size() ? parameterNames.get(index) : null, literal));
                // 契约 §3.2 规则 7：Map 形态已识别但键/值不可静态解析 → 阻断
                if (!literal.resolved()) unresolved = true;
                continue;
            }
            switch (classifyArgument(argument)) {
                case PAGE -> {
                    hasPageArg = true;
                    page = resolvePage(argument);
                }
                case SORT -> {
                    hasSortArg = true;
                    sortOrders = resolveSort(argument);
                }
                case ENTITY -> hasEntityArg = true;
                case OTHER -> {
                }
            }
        }

        // 2) 门控：至少一个 Map 实参（`findAll` 亦同——契约 §3.2 规则 1/2）
        if (mapArgs.isEmpty()) return null;

        // 3) WHERE / SET 分工
        List<MapParamsEntry> whereEntries = new ArrayList<>();
        List<MapParamsEntry> setEntries = new ArrayList<>();
        if (kind == MapParamsKind.UPDATE) {
            Map<Integer, UpdateRole> roles = classifyUpdateRoles(mapArgs);
            for (MapArgument mapArg : mapArgs) {
                List<MapParamsEntry> entries = toEntries(mapArg.literal, notes);
                if (roles.get(mapArg.index) == UpdateRole.SET) {
                    setEntries.addAll(entries);
                } else {
                    whereEntries.addAll(entries);
                }
            }
            if (hasEntityArg) notes.add("实体参数的 SET 字段暂不支持静态还原，请改用 Map 实参");
        } else {
            for (MapArgument mapArg : mapArgs) {
                whereEntries.addAll(toEntries(mapArg.literal, notes));
            }
        }

        // 4) 分页 / 排序的降级说明（契约 §3.2 规则 6：取不到留 warning——此处落非阻断说明）
        if (hasPageArg && page == null) notes.add("分页实参不可静态解析（未取到 page/size）");
        if (hasSortArg && sortOrders == null) notes.add("排序实参不可静态解析（未取到排序属性）");
        if (kind == MapParamsKind.PAGE && page == null) notes.add("分页方法未带可静态解析的 Pageable/PageRequest");

        // 5) 实体（契约 §3.2 规则 3：不猜）
        EntityRef entity = resolveEntity(call);

        String blockingReason = unresolved ? "Map 实参的键/值不可完全静态解析" : null;
        List<String> reasonParts = new ArrayList<>();
        if (blockingReason != null) reasonParts.add(blockingReason);
        if (!notes.isEmpty()) reasonParts.add(String.join("；", notes));
        String reason = reasonParts.isEmpty() ? null : String.join("；", reasonParts);

        return new MapParamsQueryModel(
            methodName,
            kind,
            entity != null ? entity.psiClass : null,
            entity != null ? entity.className : null,
            whereEntries,
            setEntries,
            sortOrders != null ? sortOrders : List.of(),
            List.of(),
            page,
            unresolved,
            reason);
    }

    // ------------------------------------------------------------------
    // 键值对 → 条目
    // ------------------------------------------------------------------

    /** 一个 Map 实参的抽取结果与其位置/参数名。 */
    private static final class MapArgument {
        final int index;
        final @Nullable String parameterName;
        final @NotNull ArgResolver.ResolvedMapLiteral literal;

        MapArgument(int index, @Nullable String parameterName,
                @NotNull ArgResolver.ResolvedMapLiteral literal) {
            this.index = index;
            this.parameterName = parameterName;
            this.literal = literal;
        }
    }

    /** 实体解析结果（{@code psiClass} 可 null——类型不可 resolve 时只留类名）。 */
    private static final class EntityRef {
        final @Nullable PsiClass psiClass;
        final @Nullable String className;

        EntityRef(@Nullable PsiClass psiClass, @Nullable String className) {
            this.psiClass = psiClass;
            this.className = className;
        }
    }

    /**
     * Map 键值对 → {@link MapParamsEntry} 列表（保序）。
     *
     * <p>后缀拆解走 {@link MapSuffixOperator#parse}；多值算子（IN / BETWEEN）额外尝试把
     * 「集合字面量求值成的单个占位符」展开成多值——见 {@link #expandCollectionValue}。</p>
     *
     * <p>值转换族（{@link MapSuffixOperator#valueTransform}）只追加<b>可见 warning</b>，不改变条件语义：
     * 用户框架的 {@code DateUtil.parse} / {@code Integer.valueOf} 不复现，值原样进条件，由提示说明差异
     * （T-JpaGenericCoreMapParams T3「语义标注」）。</p>
     */
    private static @NotNull List<MapParamsEntry> toEntries(
            @NotNull ArgResolver.ResolvedMapLiteral literal, @NotNull List<String> notes) {
        // 车道 A 静态还原时判不了的形态（条件块/循环里的 put、重新赋值、putAll 源不可解析…）
        // 必须在这里露出来：否则面板上只剩「无 WHERE 条件」，用户看不出条件是被还原漏掉的。
        // 去重保序——同一变量多条不确定语句会给出同一条说明。
        for (String note : literal.notes()) {
            if (!notes.contains(note)) notes.add(note);
        }
        List<String> missingSuffixKeys = new ArrayList<>();
        List<MapParamsEntry> entries = new ArrayList<>();
        for (kotlin.Pair<String, SqlValue> pair : literal.entries()) {
            String rawKey = pair.getFirst();
            SqlValue value = pair.getSecond();
            ParsedMapSuffixKey parsed = MapSuffixOperator.parse(rawKey);
            // 契约 §2.1：无 `_` 的键按等值处理，由调用方追加 warning——此处聚合登记，避免每键一条噪声
            if (!rawKey.contains("_")) missingSuffixKeys.add(rawKey);
            appendValueTransformNote(rawKey, notes);
            entries.add(new MapParamsEntry(
                rawKey,
                parsed.propertyPath(),
                parsed.op(),
                valuesForEntry(parsed.op(), value, rawKey, notes),
                valueText(value),
                parsed.unsupportedSuffix()));
        }
        if (!missingSuffixKeys.isEmpty()) {
            notes.add("以下键无后缀，按等值处理: " + String.join(", ", missingSuffixKeys));
        }
        return entries;
    }

    /**
     * 值转换族的可见提示（T-JpaGenericCoreMapParams T3）。
     *
     * <p>只登记 warning，不动值：{@code gtFormatDate} 的值仍是字面量、{@code inInteger} 的值仍按原文本进条件。
     * 提示粒度到<b>单键</b>（与 {@code 多值算子的值未做静态展开} 同口径），用户能直接对着 key 改。</p>
     */
    private static void appendValueTransformNote(@NotNull String rawKey, @NotNull List<String> notes) {
        MapSuffixValueTransform transform = MapSuffixOperator.valueTransform(rawKey);
        if (transform == MapSuffixValueTransform.DATE_FORMAT) {
            notes.add("日期格式转换未复现（值按字面量保留）: " + rawKey);
        } else if (transform == MapSuffixValueTransform.INTEGER) {
            notes.add("整数转换未复现（值按逗号拆分）: " + rawKey);
        }
    }

    /** 该算子的值列表（多值算子尝试展开集合字面量）。 */
    private static @NotNull List<SqlValue> valuesForEntry(
            @Nullable MapSuffixOp op, @NotNull SqlValue value, @NotNull String rawKey,
            @NotNull List<String> notes) {
        if (op == null || !needsMultipleValues(op)) return List.of(value);
        return expandCollectionValue(value, rawKey, notes);
    }

    /** 需要多值的算子（IN / NOT_IN 任意个；BETWEEN / NOT_BETWEEN 恰好 2 个）。 */
    private static boolean needsMultipleValues(@NotNull MapSuffixOp op) {
        return op == MapSuffixOp.IN || op == MapSuffixOp.NOT_IN
            || op == MapSuffixOp.BETWEEN || op == MapSuffixOp.NOT_BETWEEN;
    }

    /**
     * 把「集合字面量值」展开成多值（契约 §2.2 的 {@link ArgResolver.ResolvedMapLiteral} 每个键只给一个
     * {@link SqlValue}，{@code _in} / {@code _between} 的多值得靠这里补）。
     *
     * <p>只认<b>集合字面量</b>形态（{@code List.of(1, 2)} / {@code Arrays.asList(...)} / {@code Set.of(...)} /
     * {@code listOf(...)} / {@code Collections.singletonList(x)} / {@code new Object[]{...}}）：这类值经
     * {@code ExpressionEvaluator} 求值后是 {@code Placeholder(source = "List.of(1, 2)")}，按顶层逗号切分即可
     * 还原元素。变量、查询方法调用等形态保持单占位符（条件构建器照常降级，{@code _between} 会因
     * 值数≠2 而报警跳过）。</p>
     *
     * <p><b>接入点</b>：车道 A 后续若在 {@link ArgResolver.ResolvedMapLiteral} 上补 {@code multiEntries}
     * （键 → 多值列表），本函数就是唯一的替换点——直接返回 A 展开好的多值即可，其余代码不变
     * （A 的 {@code entries} 是单值兼容口径，故当前实现与之一致、不冲突）。</p>
     */
    private static @NotNull List<SqlValue> expandCollectionValue(
            @NotNull SqlValue value, @NotNull String rawKey, @NotNull List<String> notes) {
        String source = value instanceof SqlValue.Placeholder ? ((SqlValue.Placeholder) value).getSource() : null;
        if (source == null) return List.of(value);
        List<String> elements = splitCollectionLiteral(source);
        if (elements == null) {
            notes.add("多值算子的值未做静态展开（保持占位符）: " + rawKey);
            return List.of(value);
        }
        List<SqlValue> out = new ArrayList<>();
        for (String element : elements) out.add(textToSqlValue(element));
        return out;
    }

    /**
     * 集合字面量源码 → 元素源码列表（空集合 → 空列表）；非集合字面量 → null。
     *
     * <p>只做文本层面的一致性还原：{@code List.of(1, 2)} → {@code ["1", "2"]}、
     * {@code new int[]{1, 2}} → {@code ["1", "2"]}。不做任何求值。</p>
     */
    private static @Nullable List<String> splitCollectionLiteral(@NotNull String source) {
        String trimmed = source.trim();
        // 数组字面量：new X[]{...} / new X[]{ ... }
        Matcher arrayMatch = ARRAY_LITERAL.matcher(trimmed);
        if (arrayMatch.matches()) {
            String inner = arrayMatch.group(1);
            return inner.isBlank() ? List.of() : splitTopLevel(inner);
        }
        int open = trimmed.indexOf('(');
        if (open < 0 || !trimmed.endsWith(")")) return null;
        String factoryName = substringAfterLast(trimmed.substring(0, open).trim(), '.');
        if (!COLLECTION_FACTORY_NAMES.contains(factoryName)) return null;
        String inner = trimmed.substring(open + 1, trimmed.length() - 1);
        if (inner.isBlank()) return List.of();
        return splitTopLevel(inner);
    }

    /** 按顶层逗号切分（跳过引号与括号内的逗号）。 */
    private static @NotNull List<String> splitTopLevel(@NotNull String text) {
        List<String> parts = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        int depth = 0;
        Character quote = null;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quote != null) {
                buffer.append(ch);
                if (ch == quote.charValue()) quote = null;
            } else if (ch == '"' || ch == '\'') {
                quote = ch;
                buffer.append(ch);
            } else if (ch == '(' || ch == '[' || ch == '{') {
                depth++;
                buffer.append(ch);
            } else if (ch == ')' || ch == ']' || ch == '}') {
                depth--;
                buffer.append(ch);
            } else if (ch == ',' && depth == 0) {
                parts.add(buffer.toString().trim());
                buffer.setLength(0);
            } else {
                buffer.append(ch);
            }
        }
        String tail = buffer.toString().trim();
        if (!tail.isEmpty()) parts.add(tail);
        List<String> out = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) out.add(part);
        }
        return out;
    }

    /** 元素源码 → {@link SqlValue}（简单字面量求值；其余保持占位符，绝不抛异常）。 */
    private static @NotNull SqlValue textToSqlValue(@NotNull String text) {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return new SqlValue.Placeholder(text);
        if ("null".equalsIgnoreCase(trimmed)) return new SqlValue.Literal("NULL");
        if (trimmed.length() >= 2
                && (trimmed.charAt(0) == '"' || trimmed.charAt(0) == '\'')
                && trimmed.charAt(trimmed.length() - 1) == trimmed.charAt(0)) {
            String unquoted = trimmed.substring(1, trimmed.length() - 1);
            return new SqlValue.Literal("'" + unquoted.replace("'", "''") + "'", unquoted);
        }
        if ("true".equalsIgnoreCase(trimmed) || "false".equalsIgnoreCase(trimmed)) {
            return new SqlValue.Literal(trimmed.toUpperCase(Locale.ROOT));
        }
        if (NUMERIC_LITERAL.matcher(trimmed).matches()) {
            String numeric = trimEndChars(trimmed, 'L', 'l', 'F', 'f', 'D', 'd');
            return new SqlValue.Literal(numeric);
        }
        return new SqlValue.Placeholder(trimmed);
    }

    /** 值源码文本（诊断用）。 */
    private static @NotNull String valueText(@NotNull SqlValue value) {
        if (value instanceof SqlValue.Literal) return ((SqlValue.Literal) value).getRaw();
        return ((SqlValue.Placeholder) value).getSource();
    }

    // ------------------------------------------------------------------
    // UPDATE 的 SET / WHERE 分工
    // ------------------------------------------------------------------

    /**
     * 判定 UPDATE 各 Map 实参是 SET 还是 WHERE（契约 §3.2 规则 5），按实参下标返回。
     *
     * <p>契约把两条判据并列给出（名字关键字 / 「两个 Map 时最后一个为 SET」），实现按
     * <b>名字优先、位置兜底</b> 调和：</p>
     * <ol>
     *  <li>每个 Map 实参先按参数名定性。含 {@code where} / {@code condition} / {@code query} → WHERE；
     *      含 {@code set} / {@code value} / {@code entity} / {@code update} → SET（两者都含时 WHERE 族优先）；</li>
     *  <li>名字给定不了性的（{@code a} / {@code dataMap} 之类）→ 多 Map 时<b>最后一个</b>为 SET、其余 WHERE；</li>
     *  <li>仍无定论（单 Map 且名字不明）→ WHERE。</li>
     * </ol>
     *
     * <p>为什么名字优先：{@code updateByParams(Map set, Map where)} 这种命名齐全的签名，按位置会把
     * {@code where} 当成 SET，语义直接反了。位置规则只在命名无信息时才需要。</p>
     *
     * <p>单 Map 默认 <b>WHERE</b> 也是刻意选择：把 SET 当成 WHERE 只会漏 SET（写转换器报「空 SET」），
     * 反过来则可能产出<b>没有 WHERE 的全表 UPDATE</b>——两侧都会红字警示，但后者更危险。</p>
     */
    private static @NotNull Map<Integer, UpdateRole> classifyUpdateRoles(@NotNull List<MapArgument> mapArgs) {
        Map<Integer, UpdateRole> byName = new LinkedHashMap<>();
        for (MapArgument mapArg : mapArgs) {
            byName.put(mapArg.index, classifyUpdateRoleByName(mapArg.parameterName));
        }
        Map<Integer, UpdateRole> roles = new LinkedHashMap<>();
        for (Map.Entry<Integer, UpdateRole> entry : byName.entrySet()) {
            roles.put(entry.getKey(), entry.getValue() != null ? entry.getValue() : UpdateRole.WHERE);
        }
        List<MapArgument> undecided = new ArrayList<>();
        for (MapArgument mapArg : mapArgs) {
            if (byName.get(mapArg.index) == null) undecided.add(mapArg);
        }
        // 位置兜底：多 Map 且最后一个名字无信息 → 它是 SET（契约「最后一个为 SET」）
        if (mapArgs.size() >= 2 && !undecided.isEmpty() && undecided.get(undecided.size() - 1) == mapArgs.get(mapArgs.size() - 1)) {
            roles.put(mapArgs.get(mapArgs.size() - 1).index, UpdateRole.SET);
        }
        return roles;
    }

    /** 参数名判定；名字无信息时返回 null（交给 {@link #classifyUpdateRoles} 的位置兜底）。 */
    private static @Nullable UpdateRole classifyUpdateRoleByName(@Nullable String parameterName) {
        if (parameterName == null) return null;
        String name = parameterName.toLowerCase(Locale.ROOT);
        boolean inWhereFamily = false;
        for (String keyword : WHERE_NAME_KEYWORDS) {
            if (name.contains(keyword)) {
                inWhereFamily = true;
                break;
            }
        }
        boolean inSetFamily = false;
        for (String keyword : SET_NAME_KEYWORDS) {
            if (name.contains(keyword)) {
                inSetFamily = true;
                break;
            }
        }
        // `whereCondition` / `queryParams` 等复合名先按 WHERE 族判，避免 "set" 混进子串误判
        if (inWhereFamily && !inSetFamily) return UpdateRole.WHERE;
        if (inSetFamily) return UpdateRole.SET;
        if (inWhereFamily) return UpdateRole.WHERE;
        return null;
    }

    // ------------------------------------------------------------------
    // 实参分类
    // ------------------------------------------------------------------

    /** 实参归类（Map 字面量在调用方已先分流）。 */
    private static @NotNull ArgKind classifyArgument(@NotNull PsiExpression argument) {
        PsiType type = argument.getType();
        PsiClassType classType = type instanceof PsiClassType ? (PsiClassType) type : null;
        String typeName = classType != null ? classType.getClassName() : null;
        if (typeName != null && PAGEABLE_TYPE_NAMES.contains(typeName)) return ArgKind.PAGE;
        if (typeName != null && SORT_TYPE_NAMES.contains(typeName)) return ArgKind.SORT;

        if (argument instanceof PsiMethodCallExpression) {
            PsiMethodCallExpression call = (PsiMethodCallExpression) argument;
            PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
            String receiverName = qualifier != null ? substringAfterLast(qualifier.getText(), '.') : null;
            if (receiverName != null && PAGEABLE_FACTORY_RECEIVERS.contains(receiverName)) return ArgKind.PAGE;
            if (SORT_RECEIVER.equals(receiverName)) return ArgKind.SORT;
        }

        // 实体实参（普通类，非字面量）：本版 SET 侧只支持 Map，交由调用方留 warning
        PsiClass resolved = classType != null ? classType.resolve() : null;
        if (resolved != null && !isCommonType(resolved) && !(argument instanceof PsiLiteralExpression)) {
            return ArgKind.ENTITY;
        }
        return ArgKind.OTHER;
    }

    /** 常见非实体类型判定（与 {@link DerivedMethodLocator} 同口径）。 */
    private static boolean isCommonType(@NotNull PsiClass clazz) {
        String name = clazz.getName();
        return name != null && COMMON_TYPE_NAMES.contains(name);
    }

    // ------------------------------------------------------------------
    // 实体解析
    // ------------------------------------------------------------------

    /**
     * 实体解析（契约 §3.2 规则 3，<b>不猜</b>）。
     *
     * <p>顺序：</p>
     * <ol>
     *  <li>receiver 的 {@code PsiClassType} 第一个泛型参数（既有口径，具体类场景走这条）；</li>
     *  <li>「接收者 → 方法声明类」泛型替换后的返回类型实参（见 {@link #resolveEntityViaSubstitution}，
     *      覆盖<b>泛型基类 + 子类调用</b>）；</li>
     *  <li>未替换的返回类型（{@code List<Entity>} / {@code Optional<Entity>} / {@code Page<Entity>} / 裸实体）的第一个泛型参数；</li>
     *  <li>{@code resolveMethod()} 不可用时的「名字 + 实参个数」候选方法（见 {@link #resolveEntityViaCandidateMethods}）；</li>
     *  <li>都不成立 → null。</li>
     * </ol>
     *
     * <p>类型形参（{@code T}）不算实体，绝不拿 {@code T} 去猜表；候选方法给出<b>不同</b>实体时同样返回 null（歧义不猜）。</p>
     */
    private static @Nullable EntityRef resolveEntity(@NotNull PsiMethodCallExpression call) {
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        PsiType receiverType = qualifier != null ? qualifier.getType() : null;
        if (receiverType instanceof PsiClassType) {
            EntityRef ref = firstTypeArgument((PsiClassType) receiverType);
            if (ref != null) return ref;
        }

        PsiMethod method = call.resolveMethod();
        if (method != null) {
            EntityRef viaSubstitution = resolveEntityViaSubstitution(call, method);
            if (viaSubstitution != null) return viaSubstitution;
            EntityRef viaReturnType = resolveEntityViaReturnType(method);
            if (viaReturnType != null) return viaReturnType;
        }
        return resolveEntityViaCandidateMethods(call);
    }

    /** 旧口径：直接看方法返回类型（{@code List<Entity>} / {@code Page<Entity>} 的第一实参，或裸实体）。 */
    private static @Nullable EntityRef resolveEntityViaReturnType(@NotNull PsiMethod method) {
        PsiType type = method.getReturnType();
        if (!(type instanceof PsiClassType)) return null;
        PsiClassType returnType = (PsiClassType) type;
        if (returnType.getParameters().length == 0) {
            PsiClass directClass = returnType.resolve();
            if (directClass == null) return null;
            if (isCommonType(directClass) || isTypeParameter(directClass)) return null;
            return new EntityRef(directClass, directClass.getName());
        }
        return firstTypeArgument(returnType);
    }

    /**
     * 候选方法兜底：{@code resolveMethod()} 取不到时（实参类型不可静态解析 → 重载歧义），
     * 按「方法名 + 实参个数」在接收者继承链上枚举同名方法，逐个做泛型替换。
     *
     * <p>只接受<b>唯一</b>实体：多个候选给出不同实体时返回 null（不猜）。用户 demo 场景里
     * {@code findAllByParams(MapUtil.builder(...).build())} 的实参是 Hutool 构建链（工程无 Hutool 类路径时
     * 类型不可解析），{@code findAllByParams(QueryForm)} 与 {@code findAllByParams(Map)} 两个重载都只剩 {@code T}，
     * 替换后同为 {@code TestUserEntity}——因此这里能定论而不是靠猜。</p>
     */
    private static @Nullable EntityRef resolveEntityViaCandidateMethods(@NotNull PsiMethodCallExpression call) {
        String name = call.getMethodExpression().getReferenceName();
        if (name == null) return null;
        int arity = call.getArgumentList().getExpressions().length;
        ReceiverRef receiver = receiverClassRef(call);
        if (receiver == null) return null;
        List<PsiMethod> candidates = new ArrayList<>();
        for (PsiMethod candidate : receiver.psiClass.findMethodsByName(name, true)) {
            if (candidate.getParameterList().getParametersCount() == arity) candidates.add(candidate);
        }
        Map<String, EntityRef> found = new LinkedHashMap<>();
        for (PsiMethod candidate : candidates) {
            EntityRef entity = resolveEntityViaSubstitution(call, candidate);
            if (entity == null) continue;
            String key = entity.psiClass != null ? entity.psiClass.getQualifiedName() : entity.className;
            if (key == null) continue;
            if (!found.containsKey(key)) found.put(key, entity);
            if (found.size() > 1) return null;
        }
        for (EntityRef entity : found.values()) return entity;
        return null;
    }

    /** 实体解析用的接收者：类 + 该类自身类型形参的实参绑定（裸类型时为空替换器）。 */
    private static final class ReceiverRef {
        final @NotNull PsiClass psiClass;
        final @NotNull PsiSubstitutor substitutor;

        ReceiverRef(@NotNull PsiClass psiClass, @NotNull PsiSubstitutor substitutor) {
            this.psiClass = psiClass;
            this.substitutor = substitutor;
        }
    }

    /**
     * 泛型基类场景的实体解析（T-JpaGenericCoreMapParams T1）。
     *
     * <p>用户形态：</p>
     * <pre>{@code
     * class TestUserService extends CoreCurdService<TestUserEntity, TestUserRepository> {
     *     void run() { findAllByParams(MapUtil.builder().put("username_like", "wang").build()); }
     * }
     * // 基类：List<T> findAllByParams(Map<String, Object> map)
     * }</pre>
     *
     * <p>无限定名调用（隐式 {@code this}）时 receiver 是子类，方法声明在泛型基类，返回类型里只有类型形参 {@code T}。
     * 这里沿 {@code PsiClass.superTypes} 从接收者走到声明类，逐层累计 {@link PsiSubstitutor}，再替换返回类型，
     * 把 {@code List<T>} 换成 {@code List<TestUserEntity>} 后取第一个实参。</p>
     *
     * <p><b>替换粒度是「类型实参」而不是「整个返回类型」</b>：实测（2024.3.7.1）对裸类型形参
     * {@code substitutor.substitute(T)} 有效，但 {@code substitutor.substitute(List<T>)} 不会递归进实参、
     * 原样返回 {@code List<T>}——三种来源（自建复合 / {@code resolveGenerics} 的 /
     * {@code TypeConversionUtil.getSuperClassSubstitutor} 的）表现一致，故按实参逐个替换。</p>
     *
     * <p>边界（刻意保守，失败一律回落旧逻辑）：</p>
     * <ul>
     *  <li>接收者 / 声明类 / 方法返回类型任一取不到 → null；</li>
     *  <li>继承链深度上限 {@link #MAX_SUPERS_DEPTH}，超限或走不到声明类 → null；</li>
     *  <li>替换后仍是类型形参（{@code T} 未绑定）→ null（不猜）。</li>
     * </ul>
     */
    private static @Nullable EntityRef resolveEntityViaSubstitution(
            @NotNull PsiMethodCallExpression call, @NotNull PsiMethod method) {
        PsiClass declaringClass = method.getContainingClass();
        if (declaringClass == null) return null;
        ReceiverRef receiver = receiverClassRef(call);
        if (receiver == null) return null;
        PsiSubstitutor substitutor = substitutorToSuper(receiver.psiClass, receiver.substitutor, declaringClass, 0);
        if (substitutor == null) return null;
        PsiType type = method.getReturnType();
        if (!(type instanceof PsiClassType)) return null;
        PsiClassType returnType = (PsiClassType) type;

        // 裸实体返回（`T findOneByParams(Map)`）：直接替换返回类型本身
        if (returnType.getParameters().length == 0) {
            return entityRefOf(substitutor.substitute(returnType));
        }
        // `List<T>` / `Page<T>` / `Optional<T>`：替换第一个类型实参后取实体
        return entityRefOf(substitutor.substitute(returnType.getParameters()[0]));
    }

    /** 类型 → 实体引用（拒绝常见类型与未绑定的类型形参；类不可 resolve 时只留类名）。 */
    private static @Nullable EntityRef entityRefOf(@Nullable PsiType type) {
        if (!(type instanceof PsiClassType)) return null;
        PsiClassType classType = (PsiClassType) type;
        PsiClass resolved = classType.resolve();
        if (resolved != null) {
            if (isCommonType(resolved) || isTypeParameter(resolved)) return null;
            return new EntityRef(resolved, resolved.getName());
        }
        return new EntityRef(null, classType.getClassName());
    }

    /**
     * 调用接收者 → {@link ReceiverRef}。
     *
     * <p>有 qualifier 且是 {@link PsiClassType} → 该类型（连同它自己的实参绑定）；
     * 无限定名（隐式 {@code this}）→ 调用所在的类（类型形参保持未绑定，由 {@link PsiSubstitutor#EMPTY} 表达）。</p>
     */
    private static @Nullable ReceiverRef receiverClassRef(@NotNull PsiMethodCallExpression call) {
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier == null) {
            PsiClass containingClass = PsiTreeUtil.getParentOfType(call, PsiClass.class);
            if (containingClass == null) return null;
            return new ReceiverRef(containingClass, PsiSubstitutor.EMPTY);
        }
        PsiType type = qualifier.getType();
        if (!(type instanceof PsiClassType)) return null;
        PsiClassType.ClassResolveResult resolved = ((PsiClassType) type).resolveGenerics();
        PsiClass psiClass = resolved.getElement();
        if (psiClass == null) return null;
        return new ReceiverRef(psiClass, resolved.getSubstitutor());
    }

    /**
     * 从 {@code current}（含 {@code currentSubstitutor} 绑定）沿父类型递归走到 {@code target}，返回 target 视角的替换器。
     *
     * <p>每层用 {@code superType.resolveGenerics()} 取「父类型形参 → 当前类形参」的原始绑定，再用
     * {@code currentSubstitutor} 复合出「父类型形参 → 真实实参」的绑定（见 {@link #composeSubstitutor}），
     * 因此类继承、接口实现、多层泛型链都按同一口径处理。走不到 target（含深度超限）返回 null。</p>
     */
    private static @Nullable PsiSubstitutor substitutorToSuper(
            @NotNull PsiClass current, @NotNull PsiSubstitutor currentSubstitutor,
            @NotNull PsiClass target, int depth) {
        if (sameClass(current, target)) return currentSubstitutor;
        if (depth >= MAX_SUPERS_DEPTH) return null;
        for (PsiType superType : current.getSuperTypes()) {
            if (!(superType instanceof PsiClassType)) continue;
            PsiClassType.ClassResolveResult raw = ((PsiClassType) superType).resolveGenerics();
            PsiClass superClass = raw.getElement();
            if (superClass == null) continue;
            PsiSubstitutor superSubstitutor = composeSubstitutor(superClass, raw.getSubstitutor(), currentSubstitutor);
            PsiSubstitutor result = substitutorToSuper(superClass, superSubstitutor, target, depth + 1);
            if (result != null) return result;
        }
        return null;
    }

    /**
     * 替换器复合：{@code 父类型形参 → 当前类形参}（{@code rawSubstitutor}）再套一层
     * {@code 当前类形参 → 实参}（{@code outer}）。
     *
     * <p>例：{@code UserDaoImpl → UserDao → GenericDao<T>}，走第二层时 raw 是 {@code T→TestUserEntity}，
     * outer 是上一层复合结果（本层为空绑定），输出即 {@code T→TestUserEntity}。</p>
     */
    private static @NotNull PsiSubstitutor composeSubstitutor(
            @NotNull PsiClass superClass, @NotNull PsiSubstitutor rawSubstitutor,
            @NotNull PsiSubstitutor outer) {
        PsiSubstitutor result = PsiSubstitutor.EMPTY;
        for (PsiTypeParameter parameter : superClass.getTypeParameters()) {
            PsiType rawArgument = rawSubstitutor.substitute(parameter);
            if (rawArgument == null) continue;
            PsiType composed = outer.substitute(rawArgument);
            if (composed == null) continue;
            result = result.put(parameter, composed);
        }
        return result;
    }

    /** PSI 类同一性（匿名类无 qualifiedName，退化为引用相等）。 */
    private static boolean sameClass(@NotNull PsiClass left, @NotNull PsiClass right) {
        if (left == right || left.equals(right)) return true;
        String leftName = left.getQualifiedName();
        if (leftName == null) return false;
        return leftName.equals(right.getQualifiedName());
    }

    /** 类型形参（{@code T} / {@code R}）不是实体——{@code PsiTypeParameter} 也是 {@link PsiClass}，必须显式排除。 */
    private static boolean isTypeParameter(@NotNull PsiClass clazz) {
        return clazz instanceof PsiTypeParameter;
    }

    /** 取类型实参列表的第一个（拒绝常见类型——{@code List<String>} 不是实体；拒绝未绑定的类型形参）。 */
    private static @Nullable EntityRef firstTypeArgument(@Nullable PsiClassType classType) {
        if (classType == null) return null;
        PsiType[] parameters = classType.getParameters();
        return entityRefOf(parameters.length > 0 ? parameters[0] : null);
    }

    // ------------------------------------------------------------------
    // 分页 / 排序实参
    // ------------------------------------------------------------------

    /**
     * 分页实参 → {@link MapParamsPage}（静态可取的 page/size；取不到返回 null）。
     *
     * <p>支持 {@code PageRequest.of(page, size[, sort])} / {@code Pageable.ofSize(n)} 及其变量形态
     * （局部变量/字段初始化表达式追踪，深度上限 {@link #MAX_TRACE_DEPTH}）。</p>
     */
    private static @Nullable MapParamsPage resolvePage(@NotNull PsiExpression expression) {
        return resolvePage(expression, 0);
    }

    private static @Nullable MapParamsPage resolvePage(@NotNull PsiExpression expression, int depth) {
        if (depth > MAX_TRACE_DEPTH) return null;
        if (expression instanceof PsiMethodCallExpression) {
            PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
            PsiExpression[] arguments = call.getArgumentList().getExpressions();
            String name = call.getMethodExpression().getReferenceName();
            if ("of".equals(name)) {
                Integer page = intLiteral(arguments.length > 0 ? arguments[0] : null);
                Integer size = intLiteral(arguments.length > 1 ? arguments[1] : null);
                return page == null && size == null ? null : new MapParamsPage(page, size);
            }
            if ("ofSize".equals(name)) {
                Integer size = intLiteral(arguments.length > 0 ? arguments[0] : null);
                return size != null ? new MapParamsPage(0, size) : null;
            }
            PsiExpression initializer = initializerOf(expression);
            return initializer != null ? resolvePage(initializer, depth + 1) : null;
        }
        PsiExpression initializer = initializerOf(expression);
        return initializer != null ? resolvePage(initializer, depth + 1) : null;
    }

    /**
     * 排序实参 → 排序项列表（静态可取才取；取不到返回 null）。
     *
     * <p>支持 {@code Sort.by("a", "b")} / {@code Sort.by(Direction.DESC, "a")} / {@code Sort.by(Sort.Order.asc("a"))} /
     * 链式 {@code .ascending()} / {@code .descending()} / {@code .and(...)} / {@code Sort.unsorted()} 及变量形态。</p>
     */
    private static @Nullable List<MapParamsOrder> resolveSort(@NotNull PsiExpression expression) {
        return resolveSort(expression, 0);
    }

    private static @Nullable List<MapParamsOrder> resolveSort(@NotNull PsiExpression expression, int depth) {
        if (depth > MAX_TRACE_DEPTH) return null;
        if (expression instanceof PsiMethodCallExpression) {
            PsiMethodCallExpression call = (PsiMethodCallExpression) expression;
            PsiExpression[] arguments = call.getArgumentList().getExpressions();
            String name = call.getMethodExpression().getReferenceName();
            if ("by".equals(name)) {
                return resolveSortBy(Arrays.asList(arguments), depth);
            }
            if ("unsorted".equals(name)) {
                return List.of();
            }
            if ("ascending".equals(name) || "asc".equals(name)) {
                return sortDirection(call, arguments, true, depth);
            }
            if ("descending".equals(name) || "desc".equals(name)) {
                return sortDirection(call, arguments, false, depth);
            }
            if ("and".equals(name)) {
                PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
                List<MapParamsOrder> base = qualifier != null ? resolveSort(qualifier, depth + 1) : null;
                List<MapParamsOrder> baseList = base != null ? base : List.of();
                List<MapParamsOrder> extra = arguments.length > 0 ? resolveSort(arguments[0], depth + 1) : null;
                List<MapParamsOrder> extraList = extra != null ? extra : List.of();
                List<MapParamsOrder> combined = new ArrayList<>(baseList);
                combined.addAll(extraList);
                return combined;
            }
            PsiExpression initializer = initializerOf(expression);
            return initializer != null ? resolveSort(initializer, depth + 1) : null;
        }
        PsiExpression initializer = initializerOf(expression);
        return initializer != null ? resolveSort(initializer, depth + 1) : null;
    }

    /** {@code Sort.by(...)} 实参解析：首个非字符串字面量实参可能是方向枚举。 */
    private static @Nullable List<MapParamsOrder> resolveSortBy(
            @NotNull List<PsiExpression> arguments, int depth) {
        if (arguments.isEmpty()) return List.of();
        // Sort.by(Sort.Order.asc("a"), Sort.Order.desc("b"))：逐项下钻
        boolean allCalls = true;
        for (PsiExpression argument : arguments) {
            if (!(argument instanceof PsiMethodCallExpression)) {
                allCalls = false;
                break;
            }
        }
        if (allCalls) {
            List<MapParamsOrder> orders = new ArrayList<>();
            for (PsiExpression argument : arguments) {
                List<MapParamsOrder> part = resolveSort(argument, depth + 1);
                if (part == null) return null;
                orders.addAll(part);
            }
            return orders;
        }
        boolean asc = true;
        List<PsiExpression> propertyArgs = arguments;
        PsiExpression head = arguments.get(0);
        if (!(head instanceof PsiLiteralExpression)) {
            String direction = substringAfterLast(head.getText(), '.');
            if ("DESC".equalsIgnoreCase(direction)) {
                asc = false;
                propertyArgs = arguments.subList(1, arguments.size());
            } else if ("ASC".equalsIgnoreCase(direction)) {
                propertyArgs = arguments.subList(1, arguments.size());
            } else {
                return null;
            }
        }
        List<String> properties = new ArrayList<>();
        for (PsiExpression property : propertyArgs) {
            if (!(property instanceof PsiLiteralExpression)) return null;
            Object value = ((PsiLiteralExpression) property).getValue();
            if (!(value instanceof String)) return null;
            properties.add((String) value);
        }
        List<MapParamsOrder> out = new ArrayList<>();
        for (String property : properties) out.add(new MapParamsOrder(property, asc));
        return out;
    }

    /** {@code .ascending()} / {@code .descending()}：优先改写链上前序排序项，无前序时按单属性形态取实参。 */
    private static @Nullable List<MapParamsOrder> sortDirection(
            @NotNull PsiMethodCallExpression call, @NotNull PsiExpression[] arguments,
            boolean asc, int depth) {
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        List<MapParamsOrder> base = qualifier != null ? resolveSort(qualifier, depth + 1) : null;
        if (base != null && !base.isEmpty()) {
            List<MapParamsOrder> out = new ArrayList<>();
            for (MapParamsOrder order : base) out.add(new MapParamsOrder(order.propertyPath(), asc));
            return out;
        }
        // Sort.Order.asc("name") 形态：一个字符串字面量属性
        if (arguments.length == 0) return null;
        if (!(arguments[0] instanceof PsiLiteralExpression)) return null;
        Object value = ((PsiLiteralExpression) arguments[0]).getValue();
        if (!(value instanceof String)) return null;
        return List.of(new MapParamsOrder((String) value, asc));
    }

    /** 变量初始化表达式追踪（局部变量 / 字段 / 参数初值）；非引用或不可 resolve → null。 */
    private static @Nullable PsiExpression initializerOf(@NotNull PsiExpression expression) {
        if (!(expression instanceof PsiReferenceExpression)) return null;
        PsiElement target = ((PsiReferenceExpression) expression).resolve();
        if (!(target instanceof PsiVariable)) return null;
        return ((PsiVariable) target).getInitializer();
    }

    /** 整数字面量求值（{@code 0} / {@code 10L}；其余 null）。 */
    private static @Nullable Integer intLiteral(@Nullable PsiExpression expression) {
        if (!(expression instanceof PsiLiteralExpression)) return null;
        Object value = ((PsiLiteralExpression) expression).getValue();
        if (value instanceof Integer) return (Integer) value;
        if (value instanceof Number) return ((Number) value).intValue();
        return null;
    }

    // ------------------------------------------------------------------
    // 方法参数名
    // ------------------------------------------------------------------

    /** 方法形参名清单（用于 UPDATE 的 SET/WHERE 判定；不可 resolve 时返回空表）。 */
    private static @NotNull List<String> parameterNamesOf(@NotNull PsiMethodCallExpression call) {
        PsiMethod method = call.resolveMethod();
        if (method == null) return List.of();
        List<String> names = new ArrayList<>();
        for (PsiParameter parameter : method.getParameterList().getParameters()) {
            names.add(parameter.getName());
        }
        return names;
    }

    // ------------------------------------------------------------------
    // 文本工具（Kotlin stdlib 对应物）
    // ------------------------------------------------------------------

    /** Kotlin {@code substringAfterLast} 等价：无分隔符时返回原文。 */
    private static @NotNull String substringAfterLast(@NotNull String text, char separator) {
        int index = text.lastIndexOf(separator);
        return index < 0 ? text : text.substring(index + 1);
    }

    /** Kotlin {@code trimEnd(vararg chars)} 等价：剥掉末尾指定字符集。 */
    private static @NotNull String trimEndChars(@NotNull String text, char... chars) {
        int end = text.length();
        outer:
        while (end > 0) {
            char c = text.charAt(end - 1);
            for (char candidate : chars) {
                if (c == candidate) {
                    end--;
                    continue outer;
                }
            }
            break;
        }
        return text.substring(0, end);
    }
}
