package cn.song.mybatisplus.visualizer.log.agent

/**
 * T-LogLaunchIdentity：一次应用启动的身份对——**模块名 + 启动类**（纯数据，无平台/PSI 依赖）。
 *
 * 采集侧（IDE 侧）把「这次启动是谁」登记到会话上，随事件落到 [cn.song.mybatisplus.visualizer.log.LogSqlEntry]
 * 的 `launchModuleName` / `launchMainClass` 两字段；显示侧经 [launchIdentityLabel] 产出
 * `模块名#启动类简名`。两条字段都可缺：缺一半只显示已知的一半，都缺返回 null（不占位）。
 */
data class LaunchIdentity(
    /** 启动类所在模块名（运行配置选定模块，缺失时按主类 PSI 反查）；未知 null。 */
    val moduleName: String?,
    /** 启动类全限定名（FQN，如 `com.example.JoinDemoApplication`）；未知 null。 */
    val mainClass: String?,
)

/** 空白/纯空白一律按 null 归一（采集侧各来源字符串清洗共用）。 */
internal fun cleanLaunchIdentityPart(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

/**
 * 采集侧归一（T-LogLaunchIdentity）：把三条来源（premain / processStarted / attach 命令行）拿到的
 * 原始模块名与主类 FQN 清洗成一个 [LaunchIdentity]。
 *
 * 两者清洗后皆空 → null（不产出一条「什么都没有」的身份，调用方据 null 走无身份路径）。
 * 只有一半有值 → 原样保留该一半（显示侧 [launchIdentityLabel] 如实只显示已知的一半）。
 */
internal fun launchIdentityOf(moduleName: String?, mainClass: String?): LaunchIdentity? {
    val module = cleanLaunchIdentityPart(moduleName)
    val main = cleanLaunchIdentityPart(mainClass)
    return if (module == null && main == null) null else LaunchIdentity(module, main)
}

/**
 * 启动类 FQN → 显示用简单类名（取最后一个 `.` 之后；内部类 `Outer$Inner` 原样保留 `$`）。
 * 空/空白返回 null——宁可不显示，不显示错的。
 */
internal fun launchMainClassSimpleName(fqn: String?): String? {
    val raw = cleanLaunchIdentityPart(fqn) ?: return null
    val simple = raw.substringAfterLast('.').trim()
    return simple.ifEmpty { null }
}

/**
 * T-LogLaunchIdentity：启动身份 → 显示串（`模块名#启动类简名`）。
 *
 * 规则（宁可不显示，不显示错的；与 `mapperStatementLabel` 同精神）：
 *  - 两者都有 → `模块名#主类简名`；
 *  - 只有主类 → `主类简名`；只有模块 → `模块名`（如实只显示已知的一半）；
 *  - 都没有 → null（不占位）。
 */
internal fun launchIdentityLabel(moduleName: String?, mainClass: String?): String? {
    val module = cleanLaunchIdentityPart(moduleName)
    val main = launchMainClassSimpleName(mainClass)
    return when {
        module != null && main != null -> "$module#$main"
        main != null -> main
        module != null -> module
        else -> null
    }
}
