package cn.song.mybatisplus.visualizer.util

/**
 * JVM 级致命错误判据（T-FatalPassthrough T-FP-01）。
 *
 * 本仓 74 处 `catch (…: Throwable)` 里，绝大多数是**设计意图内的降级**（反射探测、平台 API 兼容、
 * 可选能力探测——对齐 `runCatching` 的既有惯例），本类不改变这些语义。它只解决一个缺口：
 * **捕获面覆盖了 JVM 级致命错误**——被吞成一条 warn 之后，用户看到的是「功能没反应」，
 * 真正的故障现场（栈、类加载失败链）只剩一行日志，且流程继续，往往在下游以更不可解的形式再失败。
 *
 * 白名单三类（对齐 zMyBatis `XmlMapperPreparationEngine.kt:380-392` 的 fatal 放行，第八轮报告 §7.2 Z-21）：
 *  - [VirtualMachineError]（含 `StackOverflowError` / `OutOfMemoryError` / `InternalError`）：JVM
 *    自身无法保证继续正常运转的信号。吞掉后进程处于不确定状态——内存已耗尽时继续分配、
 *    栈已溢出时继续递归，只会把「一次可定位的崩溃」拖成随机形态的连环故障；
 *  - [LinkageError]（含 `NoClassDefFoundError` / `ExceptionInInitializerError` / `IncompatibleClassChangeError`）：
 *    类加载/链接失败是**环境或构建损坏**，不是「可选能力缺失」——后者由 `ClassNotFoundException`
 *    （普通异常，仍走既有降级）表达。吞掉 `NoClassDefFoundError` 等于把「插件/依赖装坏了」
 *    伪装成「该功能不支持」，用户无从下手；
 *  - `java.lang.ThreadDeath`：`Thread.stop()` 遗留的异步终止信号，吞掉会破坏线程终止契约
 *    （该类在 JDK 20+ 已废弃，故 [isFatal] 按类名取用、不在源码里直接引用类型）。
 *
 * **其余 `Error` 子类（如 `AssertionError`）刻意不算 fatal**：断言失败是编程错误的显式信号，
 * 既有降级路径（测试链路、平台断言包装）需要接住它，与 JDK 惯例一致。
 *
 * 用法（形态 A，捕获块首行）：
 * ```
 * } catch (t: Throwable) {
 *     if (FatalErrors.isFatal(t)) throw t
 *     LOG.warn("…降级…", t)
 * }
 * ```
 * 反射链须先解包：`Method.invoke` 把目标异常（含 `Error`）包进
 * `InvocationTargetException`（普通异常），直接判外层会漏判——见
 * `execute/DataSourceSelector.kt` 原生执行链的 `cause` 解包形态。
 *
 * **与错误通道的关系（四通道各司其职，不做统一封装）**：本仓错误呈现走四条通道——① 日志
 * （`Logger.warn`/`error`，排查锚点）；② 平台通知（用户可见的轻提示）；③ 执行链回调
 * （`onError` / `onErrorRich`，控制台错误面板的结构化位置）；④ `com.intellij.errorHandler` EP
 * （`feedback/IdeErrorReportSubmitter`，进程级错误的平台上报）。四者职责不同，强行统一风险大于收益
 * （第八轮报告锚点核实结论）。本类只补一层**判据**：fatal 跨捕获边界时透传，交给平台/进程级通道，
 * 而不是被通道 ① 降级成一行日志。
 *
 * **防回潮**：`convention/BannedApiSourceScanTest` 的「catch (…: Throwable) 块必须判 fatal 或登记
 * 豁免」规则扫 src/main 全部 `Throwable` 捕获块——新增捕获点要么调用本类，要么在守卫的豁免表里
 * 登记文件 + 站点数 + 理由。
 */
object FatalErrors {

    /**
     * [t] 是否 JVM 级致命错误（白名单三类及其子类）。纯函数、无副作用、无平台依赖。
     *
     * T-UsageViolations P2：第三类原写成 `t is ThreadDeath`——`java.lang.ThreadDeath` 在 JDK 20+
     * 已 `@Deprecated(forRemoval)`（`Thread.stop()` 一并废弃），直接引用会被 verifyGate 记 forRemoval。
     * 改用 `Class.isInstance` 判同一个类：命中面（含子类）逐字等价，只是不再在字节码里引用废弃类型。
     */
    fun isFatal(t: Throwable): Boolean =
        t is VirtualMachineError || t is LinkageError || THREAD_DEATH?.isInstance(t) == true

    /** `java.lang.ThreadDeath`（JDK 20+ 废弃，故运行期按名取，不在源码里写死引用）。 */
    private val THREAD_DEATH: Class<*>? = runCatching { Class.forName("java.lang.ThreadDeath") }.getOrNull()
}
