package cn.song.mybatisplus.visualizer.sql

/**
 * T-OracleLimitShape 第二步：Oracle 分页形态的**版本决策模型**（纯逻辑，零平台引用）。
 *
 * ## 为什么形态要按版本决策
 *
 * 本仓 `OracleDialect` 的 `FETCH FIRST` / `OFFSET…FETCH` 是 **12c+ 合法、与 5.x 语义等价但不同形**的
 * 形态；而 hibernate-core **5.6.4 的 `LimitHandler` 实测**（计划册 §一 探针，`tmp/oracle-limit-probe/`
 * 可复跑）表明 **5.x 对 Oracle 一律输出 ROWNUM 包装**（含 `Oracle12cDialect`），**从不输出 `FETCH`**；
 * 只有 **6.x** 的 `OracleDialect`（12c+）才用 `OFFSET…FETCH`。11g 及以前则**不存在** `FETCH` 语法，
 * 与 Hibernate 版本无关。故形态矩阵（计划册 §三-3，优先级自上而下）：
 *
 * | Hibernate | Oracle 版本 | 形态 |
 * |---|---|---|
 * | 5.x | 任意 | ROWNUM 包装（与真机同形） |
 * | 6.x 及以上 | ≤ 11g | ROWNUM 包装（`FETCH` 语法不存在） |
 * | 6.x 及以上 | ≥ 12c / 未探测到 | `OFFSET…FETCH`（现行为；D-3：探测不到不猜 ROWNUM） |
 * | 未探测到 | ≤ 11g（配置里写明） | ROWNUM 包装（同上：语法不存在） |
 * | 未探测到 | 未探测到 | `OFFSET…FETCH`（现行为）+ 既有信息级警示 |
 *
 * 合成一条判据：**ROWNUM ⟺ 已知 Hibernate 5.x ∥ 已知 Oracle ≤ 11g**（见 [OracleLimitShape.usesRownumWrapper]）。
 *
 * ## 为什么形态走「环境上下文」而不是参数
 *
 * 渲染层是纯函数（`SqlGenerator` 明示「不依赖 PSI / IDE，可独立单测」），而版本探测**必须有工程**。
 * 8 处 `appendOrWrapLimit` 调用点里，`SqlGenerator` 的三处（SELECT / UPDATE / DELETE 尾段）由
 * `WrapperLocator`/`JpaQueryEnhancer`/各 Converter 深调，那些层拿不到 `Project`；把 `Project` 逐层穿下去
 * 会污染纯函数层与全部 converter 签名。故采「入口装上下文、渲染层读上下文」：[OracleLimitShapeContext]
 * 是 **ThreadLocal**（与 `SqlStringConcatenator.slotSession`、`DatabaseSchemaResolver.scanBudget` 同范式），
 * 由**确实拿到 Project** 的调用点用 `Dialect.withResolvedLimitShape` 装一次，`finally` 还原。没装的
 * 线程/路径读到 [OracleLimitShape.UNKNOWN] → 回落现行为（`FETCH`），即 D-3 的 fail-closed 口径。
 *
 * **本文件刻意零平台引用**：`sub-projects/engine-jar` 的源集投影会把引用 `com.intellij.*` 的文件整份剔除，
 * 并连带剔除「引用被剔除文件声明」的文件——`sql/Dialect.kt` 是引擎保留文件且要读本文件的
 * [OracleLimitShapeContext]，故本文件必须能进引擎源集；带 `Project` 的探测逻辑另置
 * `sql/OracleLimitShapeProbe.kt`（该文件被引擎剔除，符合预期）。
 */
enum class HibernateMajor(val display: String) {
    /** Hibernate 5.x（Spring Boot 2.x 一代）：Oracle 一律 ROWNUM 包装。 */
    H5("5.x"),

    /** Hibernate 6.x 及以上：Oracle 12c+ 走 `OFFSET…FETCH`；≤11g 仍 ROWNUM。 */
    H6("6.x+"),
}

/** Oracle 服务端版本档（`FETCH FIRST` 语法 12c 起才有）。 */
enum class OracleServerVersion(val display: String) {
    /** Oracle 11g 及以前：**不存在** `FETCH FIRST` 语法。 */
    AT_MOST_11G("≤11g"),

    /** Oracle 12c 及以上：`OFFSET…FETCH` 合法。 */
    AT_LEAST_12C("≥12c"),
}

/** 探测来源（哪一档定下了结论；诊断与用例断言用）。 */
enum class LimitShapeSource(val display: String) {
    /** ① 依赖里的 `hibernate-core` 版本（IDE 已解析的库条目名）。 */
    HIBERNATE_LIBRARY("hibernate-core 依赖版本"),

    /** ② `jakarta.persistence` vs `javax.persistence` 命名空间。 */
    JPA_NAMESPACE("JPA 命名空间"),

    /** ③ 配置里的 `hibernate.dialect` 类名（只提供 Oracle 版本维度）。 */
    DIALECT_CONFIG("hibernate.dialect 配置"),

    /** 未探测到（回落现行为 + 既有信息级警示）。 */
    UNKNOWN("未探测到"),
}

/**
 * Oracle 分页形态决策结果（**两个维度各自独立**：Hibernate 大版本来自 ①②，Oracle 版本只来自 ③）。
 *
 * @param hibernateMajor  Hibernate 大版本；null = 未探测到
 * @param hibernateSource 定下 [hibernateMajor] 的那一档（null 时为 [LimitShapeSource.UNKNOWN]）
 * @param oracleVersion   Oracle 服务端版本；null = 未探测到（或不是 Oracle 方言）
 * @param oracleSource    定下 [oracleVersion] 的那一档
 */
data class OracleLimitShape(
    val hibernateMajor: HibernateMajor? = null,
    val hibernateSource: LimitShapeSource = LimitShapeSource.UNKNOWN,
    val oracleVersion: OracleServerVersion? = null,
    val oracleSource: LimitShapeSource = LimitShapeSource.UNKNOWN,
) {

    /**
     * 本形态是否用 ROWNUM **包装**（true）还是保现行「尾段」形态（false）。
     *
     * 判据（计划册 §三-3 矩阵压成一行）：**已知 5.x ∥ 已知 ≤11g** 即包装。理由：
     *  - 5.x 对 Oracle 一律 ROWNUM（含 12c 方言类，实测）；
     *  - ≤11g 没有 `FETCH` 语法，与 Hibernate 版本无关；
     *  - 其余（6.x+ 且 12c/未知；全未知）**维持 `FETCH`**——D-3 明示：探测不到时把 12c+ 用户从
     *    「与运行时同形」推成「不同形」是负向变化。
     */
    val usesRownumWrapper: Boolean
        get() = hibernateMajor == HibernateMajor.H5 || oracleVersion == OracleServerVersion.AT_MOST_11G

    /** 诊断/日志用的一句话（`5.x 依赖 + ≥12c 配置` 这类）。 */
    fun describe(): String =
        "Hibernate=${hibernateMajor?.display ?: "未知"}(${hibernateSource.display}), " +
            "Oracle=${oracleVersion?.display ?: "未知"}(${oracleSource.display})"

    companion object {
        /** 什么都没探测到（回落现行为）。 */
        val UNKNOWN = OracleLimitShape()
    }
}

/**
 * 本次渲染生效的 Oracle 分页形态（ThreadLocal 环境上下文，见文件头 KDoc「为什么走环境上下文」）。
 *
 * 只由 [withShape] 写入、`finally` 还原；未设置时 [current] 返回 [OracleLimitShape.UNKNOWN]
 * → `OracleDialect.renderWrappedLimit` 返回 null → 尾段现行为（字节不变）。
 */
object OracleLimitShapeContext {

    private val holder = ThreadLocal<OracleLimitShape>()

    /** 当前线程生效的形态（未设置 = [OracleLimitShape.UNKNOWN]）。 */
    fun current(): OracleLimitShape = holder.get() ?: OracleLimitShape.UNKNOWN

    /** 在 [shape] 上下文中执行 [body]，退出时还原（含异常路径）。 */
    fun <T> withShape(shape: OracleLimitShape, body: () -> T): T {
        val previous = holder.get()
        holder.set(shape)
        return try {
            body()
        } finally {
            if (previous == null) holder.remove() else holder.set(previous)
        }
    }

    /** 用例隔离：清掉当前线程的设置（生产链路无调用点）。 */
    internal fun clearForTest() = holder.remove()
}
