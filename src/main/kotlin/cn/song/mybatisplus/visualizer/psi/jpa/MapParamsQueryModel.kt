package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.SqlValue
import com.intellij.psi.PsiClass

/**
 * Map 参数（后缀算子）查询的语句种类（T-MSW 车道 B，契约 §3.1）。
 *
 * 由方法名派生（契约 §3.2 规则 4）：
 *  - `count…` → [COUNT]
 *  - `page…` → [PAGE]
 *  - `delete…` / `remove…` → [DELETE]
 *  - `update…` → [UPDATE]
 *  - 其余（`find…` / `list…` / `query…` / `select…` / 裸 `findAll`）→ [SELECT]
 */
enum class MapParamsKind { SELECT, COUNT, PAGE, DELETE, UPDATE }

/**
 * Map 参数中的一个键值对（已按后缀拆解）。
 *
 * @param rawKey            源码中的原始键（如 `name_like`）
 * @param propertyPath      去掉后缀后的属性路径（如 `name`；`user.name` 形态保留整段，不拆）
 * @param op                后缀算子；null = 未知后缀（[unsupportedSuffix] 给出原文）
 * @param values            值列表：单值算子恒为 size=1；IN / NOT_IN / BETWEEN / NOT_BETWEEN 可多值
 * @param valueText         值源码文本（诊断用；不参与 SQL 渲染）
 * @param unsupportedSuffix 未知后缀原文（`name_foo` → `foo`）；[op] 非 null 时为 null
 */
data class MapParamsEntry(
    val rawKey: String,
    val propertyPath: String,
    val op: MapSuffixOp?,
    val values: List<SqlValue>,
    val valueText: String? = null,
    val unsupportedSuffix: String? = null,
)

/**
 * 排序项（来自 `Sort` 实参或 `…_orderBy` 键）。
 *
 * @param propertyPath 排序属性路径（列名或实体字段名，由条件构建器解析成列）
 * @param asc          true=ASC，false=DESC
 */
data class MapParamsOrder(val propertyPath: String, val asc: Boolean)

/**
 * 分页参数（来自 `Pageable` / `PageRequest.of(page, size)` 实参）。
 *
 * @param page Spring Data 语义的**零基**页码（`PageRequest.of(0, 10)` → 0）；不可静态解析时为 null
 * @param size 每页条数；不可静态解析时为 null
 */
data class MapParamsPage(val page: Int?, val size: Int?)

/**
 * Map 参数查询中间表示（T-MSW 车道 B，契约 §3.1）。
 *
 * 由 [MapParamsQueryLocator] 从一处 `xxxByParams(Map, …)` 调用点静态还原，交给
 * [cn.song.mybatisplus.visualizer.converter.jpa.MapParamsConverter]（读）或
 * `MapParamsWriteConverter`（写）转成语句模型。
 *
 * @param methodName   方法名（如 `findAllByParams`）
 * @param kind         语句种类（方法名派生）
 * @param entityClass  实体类 PSI（receiver 泛型 → 返回类型泛型 → null，契约 §3.2 规则 3）
 * @param entityClassName 实体类名（[entityClass] 不可 resolve 时的类名兜底，供路由层诊断）
 * @param whereEntries WHERE 侧键值对（DELETE / SELECT / COUNT / PAGE 的全部键；UPDATE 的非 SET Map）
 * @param setEntries   UPDATE 的 SET 侧键值对（仅 [MapParamsKind.UPDATE] 非空）
 * @param orderBy      来自 `Sort` 实参的排序项（`…_orderBy` 键的排序由条件构建器从 [whereEntries] 产出）
 * @param groupBy      非 Map 来源的 GROUP BY 列（本版恒为空：GROUP BY 只来自 `…_groupBy` 键；
 *                     保留字段供后续非 Map 来源接入，读转换器会把它折叠成 GROUP BY 伪条目统一解析列名）
 * @param page         分页参数（仅 [MapParamsKind.PAGE] 有意义）
 * @param unresolved   **阻断性**降级：Map 形态已识别但键/值不可静态解析——路由层据此只提示、不出 SQL
 * @param unresolvedReason 降级说明（**非阻断性**说明也放这里：分页/Sort 取不到、实体 SET 暂不支持、
 *                     无后缀键按等值等）。语义约定：仅当 [unresolved]=true 时阻断渲染；
 *                     [unresolved]=false 时由 [cn.song.mybatisplus.visualizer.converter.jpa.MapParamsConverter]
 *                     并入 `Conversion.warnings` 呈现
 */
data class MapParamsQueryModel(
    val methodName: String,
    val kind: MapParamsKind,
    val entityClass: PsiClass?,
    val entityClassName: String?,
    val whereEntries: List<MapParamsEntry>,
    val setEntries: List<MapParamsEntry> = emptyList(),
    val orderBy: List<MapParamsOrder> = emptyList(),
    val groupBy: List<String> = emptyList(),
    val page: MapParamsPage? = null,
    val unresolved: Boolean = false,
    val unresolvedReason: String? = null,
)
