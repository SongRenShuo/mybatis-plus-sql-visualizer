// T-SyncK2JMaster182：自 MapParamsQueryModel.java 拆出（Java 一文件一 public 类型约束）。
// laneB 侧件 MapParamsQueryModel.java 原承载 5 个包私有顶层类型；laneA 的 converter/jpa 跨包
// 消费这批类型（MapParamsConverter / MapParamsWriteConverter / MapParamsConditionBuilder），
// 包私有编译必红——按 k2j 拆件惯例各落独立 public 文件。
package cn.song.mybatisplus.visualizer.psi.jpa;

/**
 * Map 参数（后缀算子）查询的语句种类（T-MSW 车道 B，契约 §3.1）。
 *
 * <p>由方法名派生（契约 §3.2 规则 4）：
 * {@code count…} → COUNT；{@code page…} → PAGE；{@code delete…} / {@code remove…} → DELETE；
 * {@code update…} → UPDATE；其余（{@code find…} / {@code list…} / {@code query…} / {@code select…} /
 * 裸 {@code findAll}）→ SELECT。</p>
 */
public enum MapParamsKind {
    SELECT, COUNT, PAGE, DELETE, UPDATE
}
