// T-SyncK2JMaster182：自 MapParamsQueryModel.java 拆出（Java 一文件一 public 类型约束）。
// laneB 侧件 MapParamsQueryModel.java 原承载 5 个包私有顶层类型；laneA 的 converter/jpa 跨包
// 消费这批类型，包私有编译必红——按 k2j 拆件惯例各落独立 public 文件。
package cn.song.mybatisplus.visualizer.psi.jpa;

import com.intellij.psi.PsiClass;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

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
public record MapParamsQueryModel(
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

    // Bean 风格访问器（CriteriaQueryModel 同款双轨惯例）：laneA 消费方按 Kotlin 属性语义写成
    // getXxx()/isXxx()，record 紧凑访问器之外补齐同名方法，两种风格并存。
    public @NotNull MapParamsKind getKind() { return kind; }
    public @Nullable PsiClass getEntityClass() { return entityClass; }
    public @Nullable String getEntityClassName() { return entityClassName; }
    public @NotNull List<MapParamsEntry> getWhereEntries() { return whereEntries; }
    public @NotNull List<MapParamsEntry> getSetEntries() { return setEntries; }
    public @NotNull List<MapParamsOrder> getOrderBy() { return orderBy; }
    public @NotNull List<String> getGroupBy() { return groupBy; }
    public @Nullable MapParamsPage getPage() { return page; }
    public boolean isUnresolved() { return unresolved; }
    public @Nullable String getUnresolvedReason() { return unresolvedReason; }

    public MapParamsQueryModel(String methodName, MapParamsKind kind, PsiClass entityClass, String entityClassName,
                               List<MapParamsEntry> whereEntries) {
        this(methodName, kind, entityClass, entityClassName, whereEntries, List.of(), List.of(), List.of(),
                null, false, null);
    }

    public MapParamsQueryModel(String methodName, MapParamsKind kind, PsiClass entityClass, String entityClassName,
                               List<MapParamsEntry> whereEntries, List<MapParamsEntry> setEntries,
                               List<MapParamsOrder> orderBy, List<String> groupBy, MapParamsPage page) {
        this(methodName, kind, entityClass, entityClassName, whereEntries, setEntries, orderBy, groupBy,
                page, false, null);
    }

    public MapParamsQueryModel {
        whereEntries = List.copyOf(whereEntries);
        setEntries = List.copyOf(setEntries);
        orderBy = List.copyOf(orderBy);
        groupBy = List.copyOf(groupBy);
    }
}
