// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/OracleLimitShape.kt（OracleLimitShapeContext object）移植
package cn.song.mybatisplus.visualizer.sql;

import org.jetbrains.annotations.NotNull;

/**
 * 本次渲染生效的 Oracle 分页形态（ThreadLocal 环境上下文，见 OracleLimitShape 文件头 KDoc「为什么走环境上下文」）。
 *
 * <p>只由 {@link #withShape} 写入、{@code finally} 还原；未设置时 {@link #current()} 返回 {@link OracleLimitShape#UNKNOWN}
 * → {@code OracleDialect.renderWrappedLimit} 返回 null → 尾段现行为（字节不变）。</p>
 */
public final class OracleLimitShapeContext {

    private static final ThreadLocal<OracleLimitShape> HOLDER = new ThreadLocal<>();

    private OracleLimitShapeContext() {
    }

    /** 当前线程生效的形态（未设置 = {@link OracleLimitShape#UNKNOWN}）。 */
    @NotNull
    public static OracleLimitShape current() {
        OracleLimitShape shape = HOLDER.get();
        return shape != null ? shape : OracleLimitShape.UNKNOWN;
    }

    /** 在 {@code shape} 上下文中执行 {@code body}，退出时还原（含异常路径）。 */
    public static <T> T withShape(@NotNull OracleLimitShape shape, @NotNull java.util.function.Supplier<T> body) {
        OracleLimitShape previous = HOLDER.get();
        HOLDER.set(shape);
        try {
            return body.get();
        } finally {
            if (previous == null) {
                HOLDER.remove();
            } else {
                HOLDER.set(previous);
            }
        }
    }

    /** 用例隔离：清掉当前线程的设置（生产链路无调用点）。 */
    public static void clearForTest() {
        HOLDER.remove();
    }
}
