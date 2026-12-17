// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/OracleLimitShape.kt 整文件移植
package cn.song.mybatisplus.visualizer.sql;

/** 探测来源（哪一档定下了结论；诊断与用例断言用）。 */
public enum LimitShapeSource {

    /** ① 依赖里的 {@code hibernate-core} 版本（IDE 已解析的库条目名）。 */
    HIBERNATE_LIBRARY("hibernate-core 依赖版本"),

    /** ② {@code jakarta.persistence} vs {@code javax.persistence} 命名空间。 */
    JPA_NAMESPACE("JPA 命名空间"),

    /** ③ 配置里的 {@code hibernate.dialect} 类名（只提供 Oracle 版本维度）。 */
    DIALECT_CONFIG("hibernate.dialect 配置"),

    /** 未探测到（回落现行为 + 既有信息级警示）。 */
    UNKNOWN("未探测到"),
    ;

    private final String display;

    LimitShapeSource(String display) {
        this.display = display;
    }

    public String getDisplay() {
        return display;
    }
}
