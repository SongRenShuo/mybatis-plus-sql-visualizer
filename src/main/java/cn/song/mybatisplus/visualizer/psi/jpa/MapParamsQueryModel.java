// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/MapParamsQueryModel.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.model.SqlValue;
import com.intellij.psi.PsiClass;
import java.util.List;

/**
 * Map 参数（后缀算子）查询的语句种类（T-MSW 车道 B，契约 §3.1）。
 *
 * <p>由方法名派生（契约 §3.2 规则 4）：
 * {@code count…} → COUNT；{@code page…} → PAGE；{@code delete…} / {@code remove…} → DELETE；
 * {@code update…} → UPDATE；其余（{@code find…} / {@code list…} / {@code query…} / {@code select…} /
 * 裸 {@code findAll}）→ SELECT。</p>
 */
enum MapParamsKind {
    SELECT, COUNT, PAGE, DELETE, UPDATE
}

/**
 * Map 参数中的一个键值对（已按后缀拆解）（master data class MapParamsEntry）。
 *
 * @param rawKey            源码中的原始键（如 {@code name_like}）
 * @param propertyPath      去掉后缀后的属性路径（如 {@code name}；{@code user.name} 形态保留整段，不拆）
 * @param op                后缀算子；null = 未知后缀（{@link #unsupportedSuffix()} 给出原文）
 * @param values            值列表：单值算子恒为 size=1；IN / NOT_IN / BETWEEN / NOT_BETWEEN 可多值
 * @param valueText         值源码文本（诊断用；不参与 SQL 渲染）
 * @param unsupportedSuffix 未知后缀原文（{@code name_foo} → {@code foo}）；{@code op} 非 null 时为 null
 */
record MapParamsEntry(String rawKey, String propertyPath, MapSuffixOp op, List<SqlValue> values,
                      String valueText, String unsupportedSuffix) {

    MapParamsEntry(String rawKey, String propertyPath, MapSuffixOp op, List<SqlValue> values) {
        this(rawKey, propertyPath, op, values, null, null);
    }

    MapParamsEntry(String rawKey, String propertyPath, MapSuffixOp op, List<SqlValue> values, String valueText) {
        this(rawKey, propertyPath, op, values, valueText, null);
    }
}

/**
 * 排序项（来自 {@code Sort} 实参或 {@code …_orderBy} 键）（master data class MapParamsOrder）。
 *
 * @param propertyPath 排序属性路径（列名或实体字段名，由条件构建器解析成列）
 * @param asc          true=ASC，false=DESC
 */
record MapParamsOrder(String propertyPath, boolean asc) {
}

/**
 * 分页参数（来自 {@code Pageable} / {@code PageRequest.of(page, size)} 实参）（master data class MapParamsPage）。
 *
 * @param page Spring Data 语义的<b>零基</b>页码（{@code PageRequest.of(0, 10)} → 0）；不可静态解析时为 null
 * @param size 每页条数；不可静态解析时为 null
 */
record MapParamsPage(Integer page, Integer size) {
}

/**
 * Map 参数查询中间表示（T-MSW 车道 B，契约 §3.1）（master data class MapParamsQueryModel）。
 *
 * <p>由 {@link MapParamsQueryLocator} 从一处 {@code xxxByParams(Map, …)} 调用点静态还原，交给
 * converter/jpa 的 MapParamsConverter（读）或 MapParamsWriteConverter（写）转成语句模型。</p>
 *
 * @param methodName       方法名（如 {@code findAllByParams}）
 * @param kind             语句种类（方法名派生）
 * @param entityClass      实体类 PSI（receiver 泛型 → 返回类型泛型 → null，契约 §3.2 规则 3）
 * @param entityClassName  实体类名（{@code entityClass} 不可 resolve 时的类名兜底，供路由层诊断）
 * @param whereEntries     WHERE 侧键值对（DELETE / SELECT / COUNT / PAGE 的全部键；UPDATE 的非 SET Map）
 * @param setEntries       UPDATE 的 SET 侧键值对（仅 {@link MapParamsKind#UPDATE} 非空）
 * @param orderBy          来自 {@code Sort} 实参的排序项（{@code …_orderBy} 键的排序由条件构建器从
 *                         {@code whereEntries} 产出）
 * @param groupBy          非 Map 来源的 GROUP BY 列（本版恒为空：GROUP BY 只来自 {@code …_groupBy} 键；
 *                         保留字段供后续非 Map 来源接入，读转换器会把它折叠成 GROUP BY 伪条目统一解析列名）
 * @param page             分页参数（仅 {@link MapParamsKind#PAGE} 有意义）
 * @param unresolved       <b>阻断性</b>降级：Map 形态已识别但键/值不可静态解析——路由层据此只提示、不出 SQL
 * @param unresolvedReason 降级说明（<b>非阻断性</b>说明也放这里：分页/Sort 取不到、实体 SET 暂不支持、
 *                         无后缀键按等值等）。语义约定：仅当 {@code unresolved}=true 时阻断渲染；
 *                         false 时由 MapParamsConverter 并入 {@code Conversion.warnings} 呈现
 */
record MapParamsQueryModel(
        String methodName,
        MapParamsKind kind,
        PsiClass entityClass,
        String entityClassName,
        List<MapParamsEntry> whereEntries,
        List<MapParamsEntry> setEntries,
        List<MapParamsOrder> orderBy,
        List<String> groupBy,
        MapParamsPage page,
        boolean unresolved,
        String unresolvedReason
) {

    MapParamsQueryModel(String methodName, MapParamsKind kind, PsiClass entityClass, String entityClassName,
                        List<MapParamsEntry> whereEntries) {
        this(methodName, kind, entityClass, entityClassName, whereEntries, List.of(), List.of(), List.of(),
                null, false, null);
    }

    MapParamsQueryModel(String methodName, MapParamsKind kind, PsiClass entityClass, String entityClassName,
                        List<MapParamsEntry> whereEntries, List<MapParamsEntry> setEntries,
                        List<MapParamsOrder> orderBy, List<String> groupBy, MapParamsPage page) {
        this(methodName, kind, entityClass, entityClassName, whereEntries, setEntries, orderBy, groupBy,
                page, false, null);
    }

    MapParamsQueryModel {
        whereEntries = List.copyOf(whereEntries);
        setEntries = List.copyOf(setEntries);
        orderBy = List.copyOf(orderBy);
        groupBy = List.copyOf(groupBy);
    }
}
