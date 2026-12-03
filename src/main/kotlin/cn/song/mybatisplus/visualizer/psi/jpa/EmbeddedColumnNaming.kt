package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/**
 * `@Embedded` 展平列的命名约定（T-EmbeddedColPrefix）。
 *
 * 嵌入对象没有自己的表，其字段直接落在宿主表的列上，但**列名怎么拼**取决于工程的命名策略：
 *  - [NONE]：JPA/Hibernate 默认（`ImplicitNamingStrategyJpaCompliantImpl`）——列名就是内层字段名
 *    （`qty.baseQty` → `base_qty`）；
 *  - [COMPONENT_PATH]：Hibernate `ImplicitNamingStrategyComponentPathImpl`（配置关键字
 *    `component-path`，Hibernate 4 的 `DefaultComponentSafeNamingStrategy` 同源）——把属性路径
 *    各段拼进列名（`qty.baseQty` → `qty_base_qty`）。
 *
 * 语义经 hibernate-core 源码核对（5.6.4 `ImplicitNamingStrategyComponentPathImpl.transformAttributePath`）：
 * 隐式名用**原始属性名**按 `_` 连接（`qty` + `_` + `baseQty`），下划线化由 PhysicalNamingStrategy
 * 完成，故最终形态等价于「各段 snake 后以 `_` 连接」。
 */
enum class EmbeddedColumnNaming { NONE, COMPONENT_PATH }

/**
 * 嵌入列命名约定的解析入口（T-EmbeddedColPrefix 方案 A+B）。
 *
 * 优先级：**显式设置 > 工程配置探测 > 数据源反证 > 默认 [EmbeddedColumnNaming.NONE]**。
 *
 * 默认（AUTO + 探测不中）取 NONE 而非 COMPONENT_PATH，是为了让 JPA 默认工程与既有用例逐字不回归；
 * 探测命中（工程里确实声明了组件路径命名策略）才改口径。设置项的存在则保证探测判不出的场景
 * （自定义 NamingStrategy 类、非标准配置键）用户仍能显式纠正。
 *
 * 第四档「数据源反证」（T-NamingDatasourceFallback / UI-1203-05）见
 * [EmbeddedNamingDatasourceFallback]：命名策略由框架 jar 编程式注入时探测必然不中，此时用**已绑定
 * 数据源的真实列**反证该用 NONE 还是 COMPONENT_PATH。反证需要「嵌入路径」输入，故它不由
 * [resolveDetailed] 单方完成——展平现场（`JpaEntityResolver.flattenEmbeddedColumns`）先按探测档展平
 * 拿到路径，再经 [applyDatasourceEvidence] 判一次，改判则重展平。
 */
object EmbeddedColumnNamingResolver {

    /** 显式设置来源标签（`NamingResolution.source` 取值之一，反证不得越过它）。 */
    const val SOURCE_EXPLICIT = "explicit"

    /**
     * 命名档判定结果（T-EmbeddedIdentify 诊断日志用）。
     *
     * @param naming 判定的命名约定
     * @param source 来源标签（排障时一眼定性「命中在哪条路上」，T-EmbeddedNamingProbeGap 补后两枚）：
     *  - `explicit`——设置页显式指定；
     *  - `probe-hit`——实体所在模块 `src/main/resources`（含 `META-INF/`）的命名配置白名单命中，
     *    或**工程级档**（模块不可知 / 模块没有 `src/main/resources`）命中；
     *  - `probe-hit-module-source`——实体所在模块**源码里**的代码式命名配置命中
     *    （`props.put("hibernate.implicit_naming_strategy", ImplicitNamingStrategyComponentPathImpl.class)`）；
     *  - `probe-hit-module-config`——实体所在模块**白名单之外**的配置文件命中（`bootstrap.yml`、
     *    嵌套 `config/application.yml`、任意 properties 等）；
     *  - `probe-hit-host`——实体模块判不出、查询宿主模块配置命中（实体在依赖 JAR/lib 模块、
     *    命名策略配在宿主 App 的形态；宿主档走与模块档同一实现，来源标签只记「宿主」这一层）；
     *  - `probe-miss`——探测未命中，回落默认无前缀；
     *  - `datasource-evidence`——探测不中后由**已绑定数据源的真实列**反证改判为组件路径
     *    （T-NamingDatasourceFallback / UI-1203-05，见 [EmbeddedNamingDatasourceFallback]）；
     *  - `default-no-project`——无工程上下文。
     *
     * @param warnings 需要冒到面板提示（`TableInfo.degradations`）的提示语（反证歧义 / 与库列不符等），
     *   空 = 无提示
     * @param evidenceAvailable 数据源反证是否真拿到了库列集参与判定（false = 无绑定数据源 / 未热 /
     *   表名未知；调用方据此决定「等列集热了再重判一次」）
     */
    data class NamingResolution(
        val naming: EmbeddedColumnNaming,
        val source: String,
        val warnings: List<String> = emptyList(),
        val evidenceAvailable: Boolean = false,
    )

    /**
     * 带来源标签的完整判定（诊断日志用）。
     *
     * @param project 宿主工程（用于配置探测）；为 null 时跳过探测，只认显式设置
     * @param anchor 正在解析的实体文件——探测范围收敛到它**所在模块**；null 时按整个工程扫
     * @param hostAnchor 查询宿主元素所在文件（T-EmbeddedHostCascade，可空）——命名策略属于
     *   **持久化单元（宿主 App 模块）**而非实体文件所在模块：实体打包进依赖 JAR/lib 模块时
     *   `component-path` 配置写在宿主模块的 `application.yml` 里，实体自身模块扫不到。
     *   级联次序＝实体所在模块 → 宿主模块；**两档都判不出不回退工程级扫描**（多模块聚合根
     *   打开时兄弟模块配置外溢正是 `6919d8ef` 要防的形态）。
     */
    fun resolveDetailed(
        project: Project?,
        anchor: VirtualFile? = null,
        hostAnchor: VirtualFile? = null,
    ): NamingResolution {
        val configured = runCatching { PluginSettings.getInstance().state.embeddedColumnNaming }.getOrNull()
        return when (configured) {
            PluginSettings.EMBEDDED_NAMING_NONE -> NamingResolution(EmbeddedColumnNaming.NONE, SOURCE_EXPLICIT)
            PluginSettings.EMBEDDED_NAMING_COMPONENT_PATH ->
                NamingResolution(EmbeddedColumnNaming.COMPONENT_PATH, SOURCE_EXPLICIT)
            // AUTO（或取值不认识）：探测工程配置，判不出按 NONE
            else -> {
                if (project == null) return NamingResolution(EmbeddedColumnNaming.NONE, "default-no-project")
                // 实体所在模块档：命中来源标签由探针给出（resources / 源码 / 白名单外配置 三路可区分）
                HibernateNamingConfigProbe.componentPathHitSource(project, anchor)?.let {
                    return NamingResolution(EmbeddedColumnNaming.COMPONENT_PATH, it)
                }
                // 宿主级联档（W2）：与模块档共用同一实现，命中即继承其判定，标签只记「宿主」这一层
                if (hostAnchor != null && hostAnchor.path != anchor?.path &&
                    HibernateNamingConfigProbe.projectUsesComponentPath(project, hostAnchor)
                ) {
                    NamingResolution(EmbeddedColumnNaming.COMPONENT_PATH, "probe-hit-host")
                } else {
                    NamingResolution(EmbeddedColumnNaming.NONE, "probe-miss")
                }
            }
        }
    }

    /**
     * 第四档：**数据源反证**（T-NamingDatasourceFallback / UI-1203-05）——把前三档的结论
     * [base] 与库列证据合起来给出最终判定。
     *
     * 只在 [base] 判到 [EmbeddedColumnNaming.NONE] 时才有动作（探测已命中组件路径就没有可反证的东西），
     * 且显式设置（[SOURCE_EXPLICIT]）永不被改判——反证只用于给提示。判定规则、缓存与降级口径全在
     * [EmbeddedNamingDatasourceFallback]。
     *
     * @param project    宿主工程（数据源按项目配置）
     * @param base       前三档结论（[resolveDetailed] 的产物）
     * @param tableName  宿主表名（实体 `@Table(name)` 或推断名）
     * @param candidates 嵌入路径的两个候选列名（展平现场构造，或 [EmbeddedNamingDatasourceFallback.candidatesOf]）
     */
    fun applyDatasourceEvidence(
        project: Project?,
        base: NamingResolution,
        tableName: String?,
        candidates: Collection<EmbeddedNamingDatasourceFallback.PathCandidates>,
    ): NamingResolution {
        if (base.naming != EmbeddedColumnNaming.NONE) return base
        val outcome = EmbeddedNamingDatasourceFallback.evaluate(
            project = project,
            tableName = tableName,
            candidates = candidates,
            current = base.naming,
            explicit = base.source == SOURCE_EXPLICIT,
        )
        return if (outcome.changed) {
            NamingResolution(outcome.naming, outcome.source ?: base.source, outcome.warnings, outcome.evidenceAvailable)
        } else {
            base.copy(warnings = outcome.warnings, evidenceAvailable = outcome.evidenceAvailable)
        }
    }

    /**
     * 解析当前应使用的嵌入列命名约定。
     *
     * @param project 宿主工程（用于配置探测）；为 null 时跳过探测，只认显式设置
     * @param anchor 正在解析的实体文件——探测范围收敛到它**所在模块**（命名策略是每个持久化单元
     *   的事，多模块工程里各模块配置互不影响）；null 时按整个工程扫
     */
    fun resolve(project: Project?, anchor: VirtualFile? = null): EmbeddedColumnNaming =
        resolveDetailed(project, anchor).naming
}
