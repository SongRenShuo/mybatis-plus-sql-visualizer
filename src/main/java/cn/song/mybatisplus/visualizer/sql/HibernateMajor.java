// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/OracleLimitShape.kt 整文件移植
package cn.song.mybatisplus.visualizer.sql;

/**
 * T-OracleLimitShape 第二步：Oracle 分页形态的<b>版本决策模型</b>（纯逻辑，零平台引用）。
 *
 * ## 为什么形态要按版本决策
 *
 * 本仓 {@code OracleDialect} 的 {@code FETCH FIRST} / {@code OFFSET…FETCH} 是 <b>12c+ 合法、与 5.x 语义等价但不同形</b>的
 * 形态；而 hibernate-core <b>5.6.4 的 {@code LimitHandler} 实测</b>（计划册 §一 探针，{@code tmp/oracle-limit-probe/}
 * 可复跑）表明 <b>5.x 对 Oracle 一律输出 ROWNUM 包装</b>（含 {@code Oracle12cDialect}），<b>从不输出 {@code FETCH}</b>；
 * 只有 <b>6.x</b> 的 {@code OracleDialect}（12c+）才用 {@code OFFSET…FETCH}。11g 及以前则<b>不存在</b> {@code FETCH} 语法，
 * 与 Hibernate 版本无关。故形态矩阵（计划册 §三-3，优先级自上而下）：
 *
 * <table border="1">
 * <tr><th>Hibernate</th><th>Oracle 版本</th><th>形态</th></tr>
 * <tr><td>5.x</td><td>任意</td><td>ROWNUM 包装（与真机同形）</td></tr>
 * <tr><td>6.x 及以上</td><td>≤ 11g</td><td>ROWNUM 包装（{@code FETCH} 语法不存在）</td></tr>
 * <tr><td>6.x 及以上</td><td>≥ 12c / 未探测到</td><td>{@code OFFSET…FETCH}（现行为；D-3：探测不到不猜 ROWNUM）</td></tr>
 * <tr><td>未探测到</td><td>≤ 11g（配置里写明）</td><td>ROWNUM 包装（同上：语法不存在）</td></tr>
 * <tr><td>未探测到</td><td>未探测到</td><td>{@code OFFSET…FETCH}（现行为）+ 既有信息级警示</td></tr>
 * </table>
 *
 * 合成一条判据：<b>ROWNUM ⟺ 已知 Hibernate 5.x ∥ 已知 Oracle ≤ 11g</b>（见 {@link OracleLimitShape#usesRownumWrapper()}）。
 *
 * ## 为什么形态走「环境上下文」而不是参数
 *
 * 渲染层是纯函数（{@code SqlGenerator} 明示「不依赖 PSI / IDE，可独立单测」），而版本探测<b>必须有工程</b>。
 * 8 处 {@code appendOrWrapLimit} 调用点里，{@code SqlGenerator} 的三处（SELECT / UPDATE / DELETE 尾段）由
 * {@code WrapperLocator}/{@code JpaQueryEnhancer}/各 Converter 深调，那些层拿不到 {@code Project}；把 {@code Project} 逐层穿下去
 * 会污染纯函数层与全部 converter 签名。故采「入口装上下文、渲染层读上下文」：{@link OracleLimitShapeContext}
 * 是 <b>ThreadLocal</b>（与 {@code SqlStringConcatenator.slotSession}、{@code DatabaseSchemaResolver.scanBudget} 同范式），
 * 由<b>确实拿到 Project</b> 的调用点用 {@code OracleLimitShapeProbe.withResolvedLimitShape} 装一次，{@code finally} 还原。没装的
 * 线程/路径读到 {@link OracleLimitShape#UNKNOWN} → 回落现行为（{@code FETCH}），即 D-3 的 fail-closed 口径。
 *
 * <p><b>本文件刻意零平台引用</b>：{@code sub-projects/engine-jar} 的源集投影会把引用 {@code com.intellij.*} 的文件整份剔除，
 * 并连带剔除「引用被剔除文件声明」的文件——{@code sql/Dialect.kt} 是引擎保留文件且要读本文件的
 * {@link OracleLimitShapeContext}，故本文件必须能进引擎源集；带 {@code Project} 的探测逻辑另置
 * {@code sql/OracleLimitShapeProbe}（该文件被引擎剔除，符合预期）。</p>
 */
public enum HibernateMajor {

    /** Hibernate 5.x（Spring Boot 2.x 一代）：Oracle 一律 ROWNUM 包装。 */
    H5("5.x"),

    /** Hibernate 6.x 及以上：Oracle 12c+ 走 {@code OFFSET…FETCH}；≤11g 仍 ROWNUM。 */
    H6("6.x+"),
    ;

    private final String display;

    HibernateMajor(String display) {
        this.display = display;
    }

    public String getDisplay() {
        return display;
    }
}
