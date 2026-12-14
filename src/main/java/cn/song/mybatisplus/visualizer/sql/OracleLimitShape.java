// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/OracleLimitShape.kt 整文件移植
package cn.song.mybatisplus.visualizer.sql;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Oracle 分页形态决策结果（<b>两个维度各自独立</b>：Hibernate 大版本来自 ①②，Oracle 版本只来自 ③）。
 *
 * @param hibernateMajor  Hibernate 大版本；null = 未探测到
 * @param hibernateSource 定下 {@code hibernateMajor} 的那一档（null 时为 {@link LimitShapeSource#UNKNOWN}）
 * @param oracleVersion   Oracle 服务端版本；null = 未探测到（或不是 Oracle 方言）
 * @param oracleSource    定下 {@code oracleVersion} 的那一档
 */
public record OracleLimitShape(
        @Nullable HibernateMajor hibernateMajor,
        @NotNull LimitShapeSource hibernateSource,
        @Nullable OracleServerVersion oracleVersion,
        @NotNull LimitShapeSource oracleSource) {

    /** 什么都没探测到（回落现行为）。 */
    public static final OracleLimitShape UNKNOWN =
            new OracleLimitShape(null, LimitShapeSource.UNKNOWN, null, LimitShapeSource.UNKNOWN);

    /** 全字段显式形态（Kotlin 默认参 {@code source} 落 {@link LimitShapeSource#UNKNOWN} 的重载等价）。 */
    public OracleLimitShape(@Nullable HibernateMajor hibernateMajor, @Nullable OracleServerVersion oracleVersion) {
        this(hibernateMajor, LimitShapeSource.UNKNOWN, oracleVersion, LimitShapeSource.UNKNOWN);
    }

    /**
     * 本形态是否用 ROWNUM <b>包装</b>（true）还是保现行「尾段」形态（false）。
     *
     * <p>判据（计划册 §三-3 矩阵压成一行）：<b>已知 5.x ∥ 已知 ≤11g</b> 即包装。理由：
     *  - 5.x 对 Oracle 一律 ROWNUM（含 12c 方言类，实测）；
     *  - ≤11g 没有 {@code FETCH} 语法，与 Hibernate 版本无关；
     *  - 其余（6.x+ 且 12c/未知；全未知）<b>维持 {@code FETCH}</b>——D-3 明示：探测不到时把 12c+ 用户从
     *    「与运行时同形」推成「不同形」是负向变化。</p>
     */
    public boolean usesRownumWrapper() {
        return hibernateMajor == HibernateMajor.H5 || oracleVersion == OracleServerVersion.AT_MOST_11G;
    }

    /** 诊断/日志用的一句话（{@code 5.x 依赖 + ≥12c 配置} 这类）。 */
    @NotNull
    public String describe() {
        return "Hibernate=" + (hibernateMajor != null ? hibernateMajor.getDisplay() : "未知")
                + "(" + hibernateSource.getDisplay() + "), "
                + "Oracle=" + (oracleVersion != null ? oracleVersion.getDisplay() : "未知")
                + "(" + oracleSource.getDisplay() + ")";
    }
}
