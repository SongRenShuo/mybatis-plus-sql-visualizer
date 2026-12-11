package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.psi.ArgResolver
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiLiteralExpression
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.PsiSubstitutor
import com.intellij.psi.PsiType
import com.intellij.psi.PsiTypeParameter
import com.intellij.psi.PsiVariable
import com.intellij.psi.util.PsiTreeUtil

/**
 * Map 参数（后缀算子）查询定位器（T-MSW 车道 B，契约 §3.2）。
 *
 * 识别「把一个 Map 当查询参数传进来」的自研 DAO 形态：
 * ```java
 * Map<String, Object> params = Map.of("name_like", "张", "age_ge", 18);
 * List<UserEntity> list = userRepository.findAllByParams(params);
 * ```
 * 键的后缀（`_like` / `_in` / `_between` / `_orderBy` …）由 [MapSuffixOperator] 拆解，
 * 值的抽取交给 [ArgResolver.resolveMapLiteral]（车道 A），本定位器只负责**认领调用点**、
 * 定语句种类、解析实体与分页/排序列。
 *
 * 门控（契约 §3.2）：
 *  1. 方法名命中固定清单（大小写敏感，见 [SELECT_METHODS]——含用户框架的单条查询入口
 *     `findOneByParams` / `getByParams` / `findEntityByParams`）；`findAll` 额外要求
 *     **任一实参是 Map 字面量**，以免抢走既有的 CRUD / `Specification` 形态；
 *  2. 至少一个实参能被 [ArgResolver.resolveMapLiteral] 认成 Map；
 *  3. 实体 = receiver 的 `PsiClassType` 第一个泛型参数 → 「接收者 → 方法声明类」泛型替换后的
 *     返回类型实参（泛型基类 + 子类调用，见 [resolveEntityViaSubstitution]）→ 方法返回类型
 *     （`List<Entity>` / `Optional<Entity>` / `Page<Entity>`）的第一个泛型参数 → 都没有则 null（**不猜**）；
 *  4. 种类由方法名派生（见 [MapParamsKind]）；
 *  5. `UPDATE` 的 SET / WHERE 分工见 [classifyUpdateRole]；
 *  6. `Pageable` / `PageRequest.of(page, size)` / `Sort` 实参 → [MapParamsQueryModel.page] /
 *     [MapParamsQueryModel.orderBy]，取不到时留非阻断说明；
 *  7. 键/值不可静态解析 → `unresolved=true` + 说明，仍返回模型（路由层据此只提示、不出 SQL）。
 *
 * 已知边界（契约内刻意不猜，见交付回报）：`deleteByParams` / `updateByParams` 返回 `void`
 * 且 receiver 是**裸** Repository 接口变量时，receiver 泛型与返回类型泛型都取不到实体，
 * 此时 [MapParamsQueryModel.entityClass] 为 null，路由层按 §5.1 直接返回 null（不预览）。
 */
object MapParamsQueryLocator {

    /**
     * SELECT 类方法名（契约 §3.2 规则 1 默认清单，大小写敏感）。
     *
     * 末尾三个名字来自用户薄封装框架（`CoreCurdService`，T-JpaGenericCoreMapParams T2）：
     * 单条/实体查询入口 `findOneByParams` / `getByParams` / `findEntityByParams`。
     * 只收**语义确定**的名字，不做 `*ByParams` 前缀猜测——泛化会让派生查询与自研 DAO 互相抢锚。
     */
    private val SELECT_METHODS: Set<String> = setOf(
        "findAllByParams", "findByParams", "findListByParams", "listByParams",
        "queryByParams", "selectByParams",
        "findOneByParams", "getByParams", "findEntityByParams",
    )

    /** COUNT 类方法名。 */
    private val COUNT_METHODS: Set<String> = setOf("countByParams", "countAllByParams")

    /** PAGE 类方法名。 */
    private val PAGE_METHODS: Set<String> = setOf("pageByParams", "pageQueryByParams")

    /** DELETE 类方法名。 */
    private val DELETE_METHODS: Set<String> = setOf("deleteByParams", "deleteAllByParams", "removeByParams")

    /** UPDATE 类方法名。 */
    private val UPDATE_METHODS: Set<String> = setOf("updateByParams", "updateAllByParams")

    /**
     * 无后缀歧义的通用方法名：`findAll` 只在**实参含 Map 字面量**时才认领
     * （`findAll(spec)` / `findAll()` / `findAll(Sort)` 一律不认领）。
     */
    private const val FIND_ALL = "findAll"

    /** 方法名 → 语句种类（单一事实源；与契约 §3.2 规则 4 的「按名字含 count/page/delete/update 派生」等价）。 */
    private val METHOD_KINDS: Map<String, MapParamsKind> = buildMap {
        SELECT_METHODS.forEach { put(it, MapParamsKind.SELECT) }
        COUNT_METHODS.forEach { put(it, MapParamsKind.COUNT) }
        PAGE_METHODS.forEach { put(it, MapParamsKind.PAGE) }
        DELETE_METHODS.forEach { put(it, MapParamsKind.DELETE) }
        UPDATE_METHODS.forEach { put(it, MapParamsKind.UPDATE) }
        put(FIND_ALL, MapParamsKind.SELECT)
    }

    /** 分页实参的类名（`Pageable` 家族）。 */
    private val PAGEABLE_TYPE_NAMES: Set<String> = setOf("Pageable", "PageRequest", "Page", "Slice")

    /** 分页工厂的接收者名（`PageRequest.of(page, size)` / `Pageable.ofSize(n)`）。 */
    private val PAGEABLE_FACTORY_RECEIVERS: Set<String> = setOf("PageRequest", "Pageable")

    /** 排序实参的类名。 */
    private val SORT_TYPE_NAMES: Set<String> = setOf("Sort")

    /** 排序工厂的接收者名（`Sort.by(...)` / `Sort.unsorted()`）。 */
    private const val SORT_RECEIVER = "Sort"

    /** 常见非实体类型（`List<String>` 之类的返回类型不能被当实体，与 [DerivedMethodLocator] 同口径）。 */
    private val COMMON_TYPE_NAMES: Set<String> = setOf(
        "String", "Integer", "Long", "Short", "Byte", "Double", "Float",
        "BigDecimal", "BigInteger", "Boolean", "Character",
        "Date", "LocalDate", "LocalDateTime", "LocalTime", "Instant", "Object",
    )

    /** UPDATE 的 SET / WHERE 分工结果。 */
    private enum class UpdateRole { SET, WHERE }

    /** 非 Map 实参的归类。 */
    private enum class ArgKind { PAGE, SORT, ENTITY, OTHER }

    /** 可静态展开的集合字面量工厂方法名（多值算子 `_in` / `_between` 的展开入口）。 */
    private val COLLECTION_FACTORY_NAMES: Set<String> = setOf(
        "of", "asList", "listOf", "setOf", "singletonList", "ofNullable",
    )

    /** Java 数值字面量（含类型后缀）。 */
    private val NUMERIC_LITERAL = Regex("^-?\\d+(\\.\\d+)?[LlFfDd]?$")

    /** Java 数组字面量（`new int[]{1, 2}` / `new String[]{...}`），捕获花括号内容。 */
    private val ARRAY_LITERAL = Regex("^new\\s+[\\w.$]+(?:<[^>]*>)?\\s*\\[\\s*]\\s*\\{(.*)}$", RegexOption.DOT_MATCHES_ALL)

    /** 变量追踪最大层数（防循环引用）。 */
    private const val MAX_TRACE_DEPTH = 3

    /**
     * 接收者 → 方法声明类的父类型遍历深度上限（T1）。
     *
     * 现实继承链（类 + 接口）通常 ≤5 层；给到 8 是留出 `ServiceImpl → AbstractService →
     * CoreCurdService → BaseCrud → …` 这类深链，同时把「走不到声明类」的异常结构挡住。
     */
    private const val MAX_SUPERS_DEPTH = 8

    /** SET 侧参数名关键字（契约 §3.2 规则 5）。 */
    private val SET_NAME_KEYWORDS: List<String> = listOf("set", "value", "entity", "update")

    /** WHERE 侧参数名关键字（契约 §3.2 规则 5）。 */
    private val WHERE_NAME_KEYWORDS: List<String> = listOf("where", "condition", "query", "param")

    // ------------------------------------------------------------------
    // 公开 API
    // ------------------------------------------------------------------

    /**
     * 从任意锚点定位 Map 参数查询模型。
     *
     * 沿父链向上找第一个能被 [locateCall] 认领的方法调用（链式调用时内层命中即返回）。
     *
     * @param element 锚点 PSI 元素（光标所在元素 / 方法名标识符均可）
     * @return 中间模型；非本形态返回 null
     */
    fun locate(element: PsiElement): MapParamsQueryModel? {
        var current: PsiElement? = element
        while (current != null) {
            if (current is PsiMethodCallExpression) {
                locateCall(current)?.let { return it }
            }
            current = current.parent
        }
        return null
    }

    /**
     * 判断锚点是否为本定位器认领的调用点（gutter 图标 / 转化入口的快速判定）。
     *
     * 与 [locate] 同判据（**含** Map 实参门控），因此 `findAll(spec)` 与 `findAll(map)` 互斥。
     */
    fun isAnchor(element: PsiElement): Boolean = locate(element) != null

    /**
     * 方法名是否为 Map 参数封装的锚点名（纯 O(1) 集合判定，零 resolve）。
     *
     * `findAllByParams` / `updateByParams` 这类名字同时满足 PartTree 的 `findAll…By…` 形态，
     * 但语义是「Map 后缀算子」而不是派生查询；派生判定必须先用本函数排除，否则接口声明行
     * 会被派生查询分支标锚（T-MSW 真机用例 `MapParamsGutterTest` 已固化该边界）。
     */
    fun isMapParamsMethodName(name: String?): Boolean =
        name != null && name != FIND_ALL && METHOD_KINDS.containsKey(name)

    /**
     * 从单个方法调用构建模型。
     *
     * @param call 目标调用表达式
     * @return 中间模型；方法名不在清单内 / 无 Map 实参时返回 null
     */
    fun locateCall(call: PsiMethodCallExpression): MapParamsQueryModel? {
        val methodName = call.methodExpression.referenceName ?: return null
        val kind = METHOD_KINDS[methodName] ?: return null
        val arguments = call.argumentList.expressions
        val notes = mutableListOf<String>()

        // 1) 实参分类：Map 字面量（车道 A 抽取）/ 分页 / 排序 / 实体
        val parameterNames = parameterNamesOf(call)
        val mapArgs = mutableListOf<MapArgument>()
        var page: MapParamsPage? = null
        var sortOrders: List<MapParamsOrder>? = null
        var hasPageArg = false
        var hasSortArg = false
        var hasEntityArg = false
        var unresolved = false

        arguments.forEachIndexed { index, argument ->
            val literal = ArgResolver.resolveMapLiteral(argument)
            if (literal != null) {
                mapArgs += MapArgument(index, parameterNames.getOrNull(index), literal)
                // 契约 §3.2 规则 7：Map 形态已识别但键/值不可静态解析 → 阻断
                if (!literal.resolved) unresolved = true
                return@forEachIndexed
            }
            when (classifyArgument(argument)) {
                ArgKind.PAGE -> {
                    hasPageArg = true
                    page = resolvePage(argument)
                }
                ArgKind.SORT -> {
                    hasSortArg = true
                    sortOrders = resolveSort(argument)
                }
                ArgKind.ENTITY -> hasEntityArg = true
                ArgKind.OTHER -> Unit
            }
        }

        // 2) 门控：至少一个 Map 实参（`findAll` 亦同——契约 §3.2 规则 1/2）
        if (mapArgs.isEmpty()) return null

        // 3) WHERE / SET 分工
        val whereEntries = mutableListOf<MapParamsEntry>()
        val setEntries = mutableListOf<MapParamsEntry>()
        if (kind == MapParamsKind.UPDATE) {
            val roles = classifyUpdateRoles(mapArgs)
            for (mapArg in mapArgs) {
                val entries = toEntries(mapArg.literal, notes)
                if (roles[mapArg.index] == UpdateRole.SET) setEntries += entries else whereEntries += entries
            }
            if (hasEntityArg) notes += "实体参数的 SET 字段暂不支持静态还原，请改用 Map 实参"
        } else {
            for (mapArg in mapArgs) whereEntries += toEntries(mapArg.literal, notes)
        }

        // 4) 分页 / 排序的降级说明（契约 §3.2 规则 6：取不到留 warning——此处落非阻断说明）
        if (hasPageArg && page == null) notes += "分页实参不可静态解析（未取到 page/size）"
        if (hasSortArg && sortOrders == null) notes += "排序实参不可静态解析（未取到排序属性）"
        if (kind == MapParamsKind.PAGE && page == null) notes += "分页方法未带可静态解析的 Pageable/PageRequest"

        // 5) 实体（契约 §3.2 规则 3：不猜）
        val entity = resolveEntity(call)

        val blockingReason = if (unresolved) "Map 实参的键/值不可完全静态解析" else null
        val reason = listOfNotNull(blockingReason, notes.takeIf { it.isNotEmpty() }?.joinToString("；"))
            .joinToString("；")
            .takeIf { it.isNotEmpty() }

        return MapParamsQueryModel(
            methodName = methodName,
            kind = kind,
            entityClass = entity?.psiClass,
            entityClassName = entity?.className,
            whereEntries = whereEntries,
            setEntries = setEntries,
            orderBy = sortOrders.orEmpty(),
            groupBy = emptyList(),
            page = page,
            unresolved = unresolved,
            unresolvedReason = reason,
        )
    }

    // ------------------------------------------------------------------
    // 键值对 → 条目
    // ------------------------------------------------------------------

    /** 一个 Map 实参的抽取结果与其位置/参数名。 */
    private class MapArgument(
        val index: Int,
        val parameterName: String?,
        val literal: ArgResolver.ResolvedMapLiteral,
    )

    /** 实体解析结果（`psiClass` 可 null——类型不可 resolve 时只留类名）。 */
    private class EntityRef(val psiClass: PsiClass?, val className: String?)

    /**
     * Map 键值对 → [MapParamsEntry] 列表（保序）。
     *
     * 后缀拆解走 [MapSuffixOperator.parse]；多值算子（IN / BETWEEN）额外尝试把
     * 「集合字面量求值成的单个占位符」展开成多值——见 [expandCollectionValue]。
     *
     * 值转换族（[MapSuffixOperator.valueTransform]）只追加**可见 warning**，不改变条件语义：
     * 用户框架的 `DateUtil.parse` / `Integer.valueOf` 不复现，值原样进条件，由提示说明差异
     * （T-JpaGenericCoreMapParams T3「语义标注」）。
     */
    private fun toEntries(
        literal: ArgResolver.ResolvedMapLiteral,
        notes: MutableList<String>,
    ): List<MapParamsEntry> {
        // 车道 A 静态还原时判不了的形态（条件块/循环里的 put、重新赋值、putAll 源不可解析…）
        // 必须在这里露出来：否则面板上只剩「无 WHERE 条件」，用户看不出条件是被还原漏掉的。
        // 去重保序——同一变量多条不确定语句会给出同一条说明。
        for (note in literal.notes) {
            if (notes.none { it == note }) notes += note
        }
        val missingSuffixKeys = mutableListOf<String>()
        val entries = literal.entries.map { (rawKey, value) ->
            val parsed = MapSuffixOperator.parse(rawKey)
            // 契约 §2.1：无 `_` 的键按等值处理，由调用方追加 warning——此处聚合登记，避免每键一条噪声
            if (!rawKey.contains('_')) missingSuffixKeys += rawKey
            appendValueTransformNote(rawKey, notes)
            MapParamsEntry(
                rawKey = rawKey,
                propertyPath = parsed.propertyPath,
                op = parsed.op,
                values = valuesForEntry(parsed.op, value, rawKey, notes),
                valueText = valueText(value),
                unsupportedSuffix = parsed.unsupportedSuffix,
            )
        }
        if (missingSuffixKeys.isNotEmpty()) {
            notes += "以下键无后缀，按等值处理: ${missingSuffixKeys.joinToString(", ")}"
        }
        return entries
    }

    /**
     * 值转换族的可见提示（T-JpaGenericCoreMapParams T3）。
     *
     * 只登记 warning，不动值：`gtFormatDate` 的值仍是字面量、`inInteger` 的值仍按原文本进条件。
     * 提示粒度到**单键**（与 `多值算子的值未做静态展开` 同口径），用户能直接对着 key 改。
     */
    private fun appendValueTransformNote(rawKey: String, notes: MutableList<String>) {
        when (MapSuffixOperator.valueTransform(rawKey)) {
            MapSuffixValueTransform.DATE_FORMAT ->
                notes += "日期格式转换未复现（值按字面量保留）: $rawKey"
            MapSuffixValueTransform.INTEGER ->
                notes += "整数转换未复现（值按逗号拆分）: $rawKey"
            null -> Unit
        }
    }

    /** 该算子的值列表（多值算子尝试展开集合字面量）。 */
    private fun valuesForEntry(
        op: MapSuffixOp?,
        value: SqlValue,
        rawKey: String,
        notes: MutableList<String>,
    ): List<SqlValue> {
        if (op == null || !needsMultipleValues(op)) return listOf(value)
        return expandCollectionValue(value, rawKey, notes)
    }

    /** 需要多值的算子（IN / NOT_IN 任意个；BETWEEN / NOT_BETWEEN 恰好 2 个）。 */
    private fun needsMultipleValues(op: MapSuffixOp): Boolean = op == MapSuffixOp.IN || op == MapSuffixOp.NOT_IN ||
        op == MapSuffixOp.BETWEEN || op == MapSuffixOp.NOT_BETWEEN

    /**
     * 把「集合字面量值」展开成多值（契约 §2.2 的 [ArgResolver.ResolvedMapLiteral] 每个键只给一个
     * [SqlValue]，`_in` / `_between` 的多值得靠这里补）。
     *
     * 只认**集合字面量**形态（`List.of(1, 2)` / `Arrays.asList(...)` / `Set.of(...)` /
     * `listOf(...)` / `Collections.singletonList(x)` / `new Object[]{...}`）：这类值经
     * `ExpressionEvaluator` 求值后是 `Placeholder(source = "List.of(1, 2)")`，按顶层逗号切分即可
     * 还原元素。变量、查询方法调用等形态保持单占位符（条件构建器照常降级，`_between` 会因
     * 值数≠2 而报警跳过）。
     *
     * **接入点**：车道 A 后续若在 [ArgResolver.ResolvedMapLiteral] 上补 `multiEntries`
     * （键 → 多值列表），本函数就是唯一的替换点——直接返回 A 展开好的多值即可，其余代码不变
     * （A 的 `entries` 是单值兼容口径，故当前实现与之一致、不冲突）。
     */
    private fun expandCollectionValue(value: SqlValue, rawKey: String, notes: MutableList<String>): List<SqlValue> {
        val source = (value as? SqlValue.Placeholder)?.source ?: return listOf(value)
        val elements = splitCollectionLiteral(source)
        if (elements == null) {
            notes += "多值算子的值未做静态展开（保持占位符）: $rawKey"
            return listOf(value)
        }
        return elements.map { textToSqlValue(it) }
    }

    /**
     * 集合字面量源码 → 元素源码列表（空集合 → 空列表）；非集合字面量 → null。
     *
     * 只做文本层面的一致性还原：`List.of(1, 2)` → `["1", "2"]`、`new int[]{1, 2}` → `["1", "2"]`。
     * 不做任何求值。
     */
    private fun splitCollectionLiteral(source: String): List<String>? {
        val trimmed = source.trim()
        // 数组字面量：new X[]{...} / new X[]{ ... }
        val arrayMatch = ARRAY_LITERAL.find(trimmed)
        if (arrayMatch != null) {
            val inner = arrayMatch.groupValues[1]
            return if (inner.isBlank()) emptyList() else splitTopLevel(inner)
        }
        val open = trimmed.indexOf('(')
        if (open < 0 || !trimmed.endsWith(")")) return null
        val factoryName = trimmed.substring(0, open).trim().substringAfterLast('.')
        if (factoryName !in COLLECTION_FACTORY_NAMES) return null
        val inner = trimmed.substring(open + 1, trimmed.length - 1)
        if (inner.isBlank()) return emptyList()
        return splitTopLevel(inner)
    }

    /** 按顶层逗号切分（跳过引号与括号内的逗号）。 */
    private fun splitTopLevel(text: String): List<String> {
        val parts = mutableListOf<String>()
        val buffer = StringBuilder()
        var depth = 0
        var quote: Char? = null
        for (ch in text) {
            when {
                quote != null -> {
                    buffer.append(ch)
                    if (ch == quote) quote = null
                }
                ch == '"' || ch == '\'' -> {
                    quote = ch
                    buffer.append(ch)
                }
                ch == '(' || ch == '[' || ch == '{' -> {
                    depth++
                    buffer.append(ch)
                }
                ch == ')' || ch == ']' || ch == '}' -> {
                    depth--
                    buffer.append(ch)
                }
                ch == ',' && depth == 0 -> {
                    parts += buffer.toString().trim()
                    buffer.setLength(0)
                }
                else -> buffer.append(ch)
            }
        }
        val tail = buffer.toString().trim()
        if (tail.isNotEmpty()) parts += tail
        return parts.filter { it.isNotEmpty() }
    }

    /** 元素源码 → [SqlValue]（简单字面量求值；其余保持占位符，绝不抛异常）。 */
    private fun textToSqlValue(text: String): SqlValue {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return SqlValue.Placeholder(text)
        if (trimmed.equals("null", ignoreCase = true)) return SqlValue.Literal("NULL")
        if (trimmed.length >= 2 && (trimmed.first() == '"' || trimmed.first() == '\'') && trimmed.last() == trimmed.first()) {
            val unquoted = trimmed.substring(1, trimmed.length - 1)
            return SqlValue.Literal(raw = "'" + unquoted.replace("'", "''") + "'", unquoted = unquoted)
        }
        if (trimmed.equals("true", ignoreCase = true) || trimmed.equals("false", ignoreCase = true)) {
            return SqlValue.Literal(trimmed.uppercase())
        }
        if (trimmed.matches(NUMERIC_LITERAL)) {
            val numeric = trimmed.trimEnd('L', 'l', 'F', 'f', 'D', 'd')
            return SqlValue.Literal(numeric)
        }
        return SqlValue.Placeholder(trimmed)
    }

    /** 值源码文本（诊断用）。 */
    private fun valueText(value: SqlValue): String = when (value) {
        is SqlValue.Literal -> value.raw
        is SqlValue.Placeholder -> value.source
    }

    // ------------------------------------------------------------------
    // UPDATE 的 SET / WHERE 分工
    // ------------------------------------------------------------------

    /**
     * 判定 UPDATE 各 Map 实参是 SET 还是 WHERE（契约 §3.2 规则 5），按实参下标返回。
     *
     * 契约把两条判据并列给出（名字关键字 / 「两个 Map 时最后一个为 SET」），实现按
     * **名字优先、位置兜底** 调和：
     *  1. 每个 Map 实参先按参数名定性。含 `where` / `condition` / `query` → WHERE；
     *     含 `set` / `value` / `entity` / `update` → SET（两者都含时 WHERE 族优先）；
     *  2. 名字给定不了性的（`a` / `dataMap` 之类）→ 多 Map 时**最后一个**为 SET、其余 WHERE；
     *  3. 仍无定论（单 Map 且名字不明）→ WHERE。
     *
     * 为什么名字优先：`updateByParams(Map set, Map where)` 这种命名齐全的签名，按位置会把
     * `where` 当成 SET，语义直接反了。位置规则只在命名无信息时才需要。
     *
     * 单 Map 默认 **WHERE** 也是刻意选择：把 SET 当成 WHERE 只会漏 SET（写转换器报「空 SET」），
     * 反过来则可能产出**没有 WHERE 的全表 UPDATE**——两侧都会红字警示，但后者更危险。
     */
    private fun classifyUpdateRoles(mapArgs: List<MapArgument>): Map<Int, UpdateRole> {
        val byName = mapArgs.associate { it.index to classifyUpdateRoleByName(it.parameterName) }
        val roles = byName.mapValues { (_, role) -> role ?: UpdateRole.WHERE }.toMutableMap()
        val undecided = mapArgs.filter { byName[it.index] == null }
        // 位置兜底：多 Map 且最后一个名字无信息 → 它是 SET（契约「最后一个为 SET」）
        if (mapArgs.size >= 2 && undecided.isNotEmpty() && undecided.last() === mapArgs.last()) {
            roles[mapArgs.last().index] = UpdateRole.SET
        }
        return roles
    }

    /** 参数名判定；名字无信息时返回 null（交给 [classifyUpdateRoles] 的位置兜底）。 */
    private fun classifyUpdateRoleByName(parameterName: String?): UpdateRole? {
        val name = parameterName?.lowercase() ?: return null
        val inWhereFamily = WHERE_NAME_KEYWORDS.any { name.contains(it) }
        val inSetFamily = SET_NAME_KEYWORDS.any { name.contains(it) }
        // `whereCondition` / `queryParams` 等复合名先按 WHERE 族判，避免 "set" 混进子串误判
        if (inWhereFamily && !inSetFamily) return UpdateRole.WHERE
        if (inSetFamily) return UpdateRole.SET
        if (inWhereFamily) return UpdateRole.WHERE
        return null
    }

    // ------------------------------------------------------------------
    // 实参分类
    // ------------------------------------------------------------------

    /** 实参归类（Map 字面量在调用方已先分流）。 */
    private fun classifyArgument(argument: PsiExpression): ArgKind {
        val classType = argument.type as? PsiClassType
        val typeName = classType?.className
        if (typeName != null && typeName in PAGEABLE_TYPE_NAMES) return ArgKind.PAGE
        if (typeName != null && typeName in SORT_TYPE_NAMES) return ArgKind.SORT

        val call = argument as? PsiMethodCallExpression
        if (call != null) {
            val receiverName = call.methodExpression.qualifierExpression?.text?.substringAfterLast('.')
            if (receiverName != null && receiverName in PAGEABLE_FACTORY_RECEIVERS) return ArgKind.PAGE
            if (receiverName == SORT_RECEIVER) return ArgKind.SORT
        }

        // 实体实参（普通类，非字面量）：本版 SET 侧只支持 Map，交由调用方留 warning
        val resolved = classType?.resolve()
        if (resolved != null && !isCommonType(resolved) && argument !is PsiLiteralExpression) return ArgKind.ENTITY
        return ArgKind.OTHER
    }

    /** 常见非实体类型判定（与 [DerivedMethodLocator] 同口径）。 */
    private fun isCommonType(clazz: PsiClass): Boolean {
        val name = clazz.name ?: return false
        return name in COMMON_TYPE_NAMES
    }

    // ------------------------------------------------------------------
    // 实体解析
    // ------------------------------------------------------------------

    /**
     * 实体解析（契约 §3.2 规则 3，**不猜**）。
     *
     * 顺序：
     *  1. receiver 的 `PsiClassType` 第一个泛型参数（既有口径，具体类场景走这条）；
     *  2. 「接收者 → 方法声明类」泛型替换后的返回类型实参（见 [resolveEntityViaSubstitution]，
     *     覆盖**泛型基类 + 子类调用**）；
     *  3. 未替换的返回类型（`List<Entity>` / `Optional<Entity>` / `Page<Entity>` / 裸实体）的第一个泛型参数；
     *  4. `resolveMethod()` 不可用时的「名字 + 实参个数」候选方法（见 [resolveEntityViaCandidateMethods]）；
     *  5. 都不成立 → null。
     *
     * 类型形参（`T`）不算实体，绝不拿 `T` 去猜表；候选方法给出**不同**实体时同样返回 null（歧义不猜）。
     */
    private fun resolveEntity(call: PsiMethodCallExpression): EntityRef? {
        val receiverType = call.methodExpression.qualifierExpression?.type as? PsiClassType
        firstTypeArgument(receiverType)?.let { return it }

        call.resolveMethod()?.let { method ->
            resolveEntityViaSubstitution(call, method)?.let { return it }
            resolveEntityViaReturnType(method)?.let { return it }
        }
        return resolveEntityViaCandidateMethods(call)
    }

    /** 旧口径：直接看方法返回类型（`List<Entity>` / `Page<Entity>` 的第一实参，或裸实体）。 */
    private fun resolveEntityViaReturnType(method: PsiMethod): EntityRef? {
        val returnType = method.returnType as? PsiClassType ?: return null
        if (returnType.parameters.isEmpty()) {
            val directClass = returnType.resolve() ?: return null
            if (isCommonType(directClass) || isTypeParameter(directClass)) return null
            return EntityRef(directClass, directClass.name)
        }
        return firstTypeArgument(returnType)
    }

    /**
     * 候选方法兜底：`resolveMethod()` 取不到时（实参类型不可静态解析 → 重载歧义），
     * 按「方法名 + 实参个数」在接收者继承链上枚举同名方法，逐个做泛型替换。
     *
     * 只接受**唯一**实体：多个候选给出不同实体时返回 null（不猜）。用户 demo 场景里
     * `findAllByParams(MapUtil.builder(...).build())` 的实参是 Hutool 构建链（工程无 Hutool 类路径时
     * 类型不可解析），`findAllByParams(QueryForm)` 与 `findAllByParams(Map)` 两个重载都只剩 `T`，
     * 替换后同为 `TestUserEntity`——因此这里能定论而不是靠猜。
     */
    private fun resolveEntityViaCandidateMethods(call: PsiMethodCallExpression): EntityRef? {
        val name = call.methodExpression.referenceName ?: return null
        val arity = call.argumentList.expressions.size
        val receiver = receiverClassRef(call) ?: return null
        val candidates = receiver.psiClass.findMethodsByName(name, true)
            .filter { it.parameterList.parametersCount == arity }
        val found = LinkedHashMap<String, EntityRef>()
        for (candidate in candidates) {
            val entity = resolveEntityViaSubstitution(call, candidate) ?: continue
            val key = entity.psiClass?.qualifiedName ?: entity.className ?: continue
            found.putIfAbsent(key, entity)
            if (found.size > 1) return null
        }
        return found.values.firstOrNull()
    }

    /** 实体解析用的接收者：类 + 该类自身类型形参的实参绑定（裸类型时为空替换器）。 */
    private class ReceiverRef(val psiClass: PsiClass, val substitutor: PsiSubstitutor)

    /**
     * 泛型基类场景的实体解析（T-JpaGenericCoreMapParams T1）。
     *
     * 用户形态：
     * ```java
     * class TestUserService extends CoreCurdService<TestUserEntity, TestUserRepository> {
     *     void run() { findAllByParams(MapUtil.builder().put("username_like", "wang").build()); }
     * }
     * // 基类：List<T> findAllByParams(Map<String, Object> map)
     * ```
     * 无限定名调用（隐式 `this`）时 receiver 是子类，方法声明在泛型基类，返回类型里只有类型形参 `T`。
     * 这里沿 `PsiClass.superTypes` 从接收者走到声明类，逐层累计 [PsiSubstitutor]，再替换返回类型，
     * 把 `List<T>` 换成 `List<TestUserEntity>` 后取第一个实参。
     *
     * **替换粒度是「类型实参」而不是「整个返回类型」**：实测（2024.3.7.1）对裸类型形参
     * `substitutor.substitute(T)` 有效，但 `substitutor.substitute(List<T>)` 不会递归进实参、
     * 原样返回 `List<T>`——三种来源（自建复合 / `resolveGenerics` 的 / 
     * `TypeConversionUtil.getSuperClassSubstitutor` 的）表现一致，故按实参逐个替换。
     *
     * 边界（刻意保守，失败一律回落旧逻辑）：
     *  - 接收者 / 声明类 / 方法返回类型任一取不到 → null；
     *  - 继承链深度上限 [MAX_SUPERS_DEPTH]，超限或走不到声明类 → null；
     *  - 替换后仍是类型形参（`T` 未绑定）→ null（不猜）。
     */
    private fun resolveEntityViaSubstitution(call: PsiMethodCallExpression, method: PsiMethod): EntityRef? {
        val declaringClass = method.containingClass ?: return null
        val receiver = receiverClassRef(call) ?: return null
        val substitutor = substitutorToSuper(receiver.psiClass, receiver.substitutor, declaringClass, 0) ?: return null
        val returnType = method.returnType as? PsiClassType ?: return null

        // 裸实体返回（`T findOneByParams(Map)`）：直接替换返回类型本身
        if (returnType.parameters.isEmpty()) return entityRefOf(substitutor.substitute(returnType))
        // `List<T>` / `Page<T>` / `Optional<T>`：替换第一个类型实参后取实体
        return entityRefOf(substitutor.substitute(returnType.parameters.first()))
    }

    /** 类型 → 实体引用（拒绝常见类型与未绑定的类型形参；类不可 resolve 时只留类名）。 */
    private fun entityRefOf(type: PsiType?): EntityRef? {
        val classType = type as? PsiClassType ?: return null
        val resolved = classType.resolve()
        if (resolved != null) {
            if (isCommonType(resolved) || isTypeParameter(resolved)) return null
            return EntityRef(resolved, resolved.name)
        }
        return EntityRef(null, classType.className)
    }

    /**
     * 调用接收者 → [ReceiverRef]。
     *
     * 有 qualifier 且是 [PsiClassType] → 该类型（连同它自己的实参绑定）；
     * 无限定名（隐式 `this`）→ 调用所在的类（类型形参保持未绑定，由 [PsiSubstitutor.EMPTY] 表达）。
     */
    private fun receiverClassRef(call: PsiMethodCallExpression): ReceiverRef? {
        val qualifier = call.methodExpression.qualifierExpression
        if (qualifier == null) {
            val containingClass = PsiTreeUtil.getParentOfType(call, PsiClass::class.java) ?: return null
            return ReceiverRef(containingClass, PsiSubstitutor.EMPTY)
        }
        val receiverType = qualifier.type as? PsiClassType ?: return null
        val resolved = receiverType.resolveGenerics()
        val psiClass = resolved.element ?: return null
        return ReceiverRef(psiClass, resolved.substitutor)
    }

    /**
     * 从 [current]（含 [currentSubstitutor] 绑定）沿父类型递归走到 [target]，返回 target 视角的替换器。
     *
     * 每层用 `superType.resolveGenerics()` 取「父类型形参 → 当前类形参」的原始绑定，再用
     * [currentSubstitutor] 复合出「父类型形参 → 真实实参」的绑定（见 [composeSubstitutor]），
     * 因此类继承、接口实现、多层泛型链都按同一口径处理。走不到 target（含深度超限）返回 null。
     */
    private fun substitutorToSuper(
        current: PsiClass,
        currentSubstitutor: PsiSubstitutor,
        target: PsiClass,
        depth: Int,
    ): PsiSubstitutor? {
        if (sameClass(current, target)) return currentSubstitutor
        if (depth >= MAX_SUPERS_DEPTH) return null
        for (superType in current.superTypes) {
            val raw = superType.resolveGenerics()
            val superClass = raw.element ?: continue
            val superSubstitutor = composeSubstitutor(superClass, raw.substitutor, currentSubstitutor)
            substitutorToSuper(superClass, superSubstitutor, target, depth + 1)?.let { return it }
        }
        return null
    }

    /**
     * 替换器复合：`父类型形参 → 当前类形参`（[rawSubstitutor]）再套一层 `当前类形参 → 实参`（[outer]）。
     *
     * 例：`UserDaoImpl → UserDao → GenericDao<T>`，走第二层时 raw 是 `T→TestUserEntity`，
     * outer 是上一层复合结果（本层为空绑定），输出即 `T→TestUserEntity`。
     */
    private fun composeSubstitutor(
        superClass: PsiClass,
        rawSubstitutor: PsiSubstitutor,
        outer: PsiSubstitutor,
    ): PsiSubstitutor {
        var result = PsiSubstitutor.EMPTY
        for (parameter in superClass.typeParameters) {
            val rawArgument = rawSubstitutor.substitute(parameter) ?: continue
            val composed = outer.substitute(rawArgument) ?: continue
            result = result.put(parameter, composed)
        }
        return result
    }

    /** PSI 类同一性（匿名类无 qualifiedName，退化为引用相等）。 */
    private fun sameClass(left: PsiClass, right: PsiClass): Boolean {
        if (left === right || left == right) return true
        val leftName = left.qualifiedName ?: return false
        return leftName == right.qualifiedName
    }

    /** 类型形参（`T` / `R`）不是实体——`PsiTypeParameter` 也是 [PsiClass]，必须显式排除。 */
    private fun isTypeParameter(clazz: PsiClass): Boolean = clazz is PsiTypeParameter

    /** 取类型实参列表的第一个（拒绝常见类型——`List<String>` 不是实体；拒绝未绑定的类型形参）。 */
    private fun firstTypeArgument(classType: PsiClassType?): EntityRef? =
        entityRefOf(classType?.parameters?.firstOrNull())

    // ------------------------------------------------------------------
    // 分页 / 排序实参
    // ------------------------------------------------------------------

    /**
     * 分页实参 → [MapParamsPage]（静态可取的 page/size；取不到返回 null）。
     *
     * 支持 `PageRequest.of(page, size[, sort])` / `Pageable.ofSize(n)` 及其变量形态
     * （局部变量/字段初始化表达式追踪，深度上限 [MAX_TRACE_DEPTH]）。
     */
    private fun resolvePage(expression: PsiExpression, depth: Int = 0): MapParamsPage? {
        if (depth > MAX_TRACE_DEPTH) return null
        val call = expression as? PsiMethodCallExpression
        if (call != null) {
            val arguments = call.argumentList.expressions
            return when (call.methodExpression.referenceName) {
                "of" -> {
                    val page = intLiteral(arguments.getOrNull(0))
                    val size = intLiteral(arguments.getOrNull(1))
                    if (page == null && size == null) null else MapParamsPage(page, size)
                }
                "ofSize" -> intLiteral(arguments.getOrNull(0))?.let { MapParamsPage(0, it) }
                else -> initializerOf(expression)?.let { resolvePage(it, depth + 1) }
            }
        }
        val initializer = initializerOf(expression) ?: return null
        return resolvePage(initializer, depth + 1)
    }

    /**
     * 排序实参 → 排序项列表（静态可取才取；取不到返回 null）。
     *
     * 支持 `Sort.by("a", "b")` / `Sort.by(Direction.DESC, "a")` / `Sort.by(Sort.Order.asc("a"))` /
     * 链式 `.ascending()` / `.descending()` / `.and(...)` / `Sort.unsorted()` 及变量形态。
     */
    private fun resolveSort(expression: PsiExpression, depth: Int = 0): List<MapParamsOrder>? {
        if (depth > MAX_TRACE_DEPTH) return null
        val call = expression as? PsiMethodCallExpression
        if (call != null) {
            val arguments = call.argumentList.expressions
            return when (call.methodExpression.referenceName) {
                "by" -> resolveSortBy(arguments.toList(), depth)
                "unsorted" -> emptyList()
                "ascending", "asc" -> sortDirection(call, arguments, asc = true, depth)
                "descending", "desc" -> sortDirection(call, arguments, asc = false, depth)
                "and" -> {
                    val base = call.methodExpression.qualifierExpression?.let { resolveSort(it, depth + 1) }
                        ?: emptyList()
                    val extra = arguments.firstOrNull()?.let { resolveSort(it, depth + 1) } ?: emptyList()
                    base + extra
                }
                else -> initializerOf(expression)?.let { resolveSort(it, depth + 1) }
            }
        }
        val initializer = initializerOf(expression) ?: return null
        return resolveSort(initializer, depth + 1)
    }

    /** `Sort.by(...)` 实参解析：首个非字符串字面量实参可能是方向枚举。 */
    private fun resolveSortBy(arguments: List<PsiExpression>, depth: Int): List<MapParamsOrder>? {
        if (arguments.isEmpty()) return emptyList()
        // Sort.by(Sort.Order.asc("a"), Sort.Order.desc("b"))：逐项下钻
        if (arguments.all { it is PsiMethodCallExpression }) {
            val orders = arguments.flatMap { resolveSort(it, depth + 1) ?: return null }
            return orders
        }
        var asc = true
        var propertyArgs = arguments
        val head = arguments.first()
        if (head !is PsiLiteralExpression) {
            val direction = head.text.substringAfterLast('.')
            when {
                direction.equals("DESC", ignoreCase = true) -> {
                    asc = false
                    propertyArgs = arguments.drop(1)
                }
                direction.equals("ASC", ignoreCase = true) -> propertyArgs = arguments.drop(1)
                else -> return null
            }
        }
        val properties = propertyArgs.map { property ->
            (property as? PsiLiteralExpression)?.value as? String ?: return null
        }
        return properties.map { MapParamsOrder(it, asc) }
    }

    /** `.ascending()` / `.descending()`：优先改写链上前序排序项，无前序时按单属性形态取实参。 */
    private fun sortDirection(
        call: PsiMethodCallExpression,
        arguments: Array<PsiExpression>,
        asc: Boolean,
        depth: Int,
    ): List<MapParamsOrder>? {
        val base = call.methodExpression.qualifierExpression?.let { resolveSort(it, depth + 1) }
        if (!base.isNullOrEmpty()) return base.map { it.copy(asc = asc) }
        // Sort.Order.asc("name") 形态：一个字符串字面量属性
        val property = arguments.firstOrNull()?.let { (it as? PsiLiteralExpression)?.value as? String }
            ?: return null
        return listOf(MapParamsOrder(property, asc))
    }

    /** 变量初始化表达式追踪（局部变量 / 字段 / 参数初值）；非引用或不可 resolve → null。 */
    private fun initializerOf(expression: PsiExpression): PsiExpression? {
        val reference = expression as? PsiReferenceExpression ?: return null
        val variable = reference.resolve() as? PsiVariable ?: return null
        return variable.initializer
    }

    /** 整数字面量求值（`0` / `10L`；其余 null）。 */
    private fun intLiteral(expression: PsiExpression?): Int? {
        val literal = expression as? PsiLiteralExpression ?: return null
        return when (val value = literal.value) {
            is Int -> value
            is Number -> value.toInt()
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // 方法参数名
    // ------------------------------------------------------------------

    /** 方法形参名清单（用于 UPDATE 的 SET/WHERE 判定；不可 resolve 时返回空表）。 */
    private fun parameterNamesOf(call: PsiMethodCallExpression): List<String?> {
        val method = call.resolveMethod() ?: return emptyList()
        return method.parameterList.parameters.map { it.name }
    }
}
