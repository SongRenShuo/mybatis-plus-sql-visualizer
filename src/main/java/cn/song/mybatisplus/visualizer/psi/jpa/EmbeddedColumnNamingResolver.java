package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.config.PluginSettings;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;

import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;

/**
 * 嵌入列命名约定的解析入口（T-EmbeddedColPrefix 方案 A+B）。
 *
 * <p>优先级：<b>显式设置 &gt; 工程配置探测 &gt; 数据源反证 &gt; 默认 {@link EmbeddedColumnNaming#NONE}</b>。</p>
 *
 * <p>默认（AUTO + 探测不中）取 NONE 而非 COMPONENT_PATH，是为了让 JPA 默认工程与既有用例逐字不回归；
 * 探测命中（工程里确实声明了组件路径命名策略）才改口径。设置项的存在则保证探测判不出的场景
 * （自定义 NamingStrategy 类、非标准配置键）用户仍能显式纠正。</p>
 *
 * <p>第四档「数据源反证」（T-NamingDatasourceFallback / UI-1203-05）见
 * {@link EmbeddedNamingDatasourceFallback}：命名策略由框架 jar 编程式注入时探测必然不中，此时用<b>已绑定
 * 数据源的真实列</b>反证该用 NONE 还是 COMPONENT_PATH。反证需要「嵌入路径」输入，故它不由
 * {@link #resolveDetailed} 单方完成——展平现场（{@code JpaEntityResolver.flattenEmbeddedColumns}）先按探测档展平
 * 拿到路径，再经 {@link #applyDatasourceEvidence} 判一次，改判则重展平。</p>
 */
public final class EmbeddedColumnNamingResolver {

    /** 显式设置来源标签（{@code NamingResolution.source} 取值之一，反证不得越过它）。 */
    public static final String SOURCE_EXPLICIT = "explicit";

    private EmbeddedColumnNamingResolver() {
    }

    /**
     * 命名档判定结果（T-EmbeddedIdentify 诊断日志用）。
     *
     * @param naming 判定的命名约定
     * @param source 来源标签（排障时一眼定性「命中在哪条路上」，T-EmbeddedNamingProbeGap 补后两枚）：
     *               <ul>
     *                 <li>{@code explicit}——设置页显式指定；</li>
     *                 <li>{@code probe-hit}——实体所在模块 {@code src/main/resources}（含 {@code META-INF/}）的命名配置白名单命中，
     *                     或<b>工程级档</b>（模块不可知 / 模块没有 {@code src/main/resources}）命中；</li>
     *                 <li>{@code probe-hit-module-source}——实体所在模块<b>源码里</b>的代码式命名配置命中
     *                     （{@code props.put("hibernate.implicit_naming_strategy", ImplicitNamingStrategyComponentPathImpl.class)}）；</li>
     *                 <li>{@code probe-hit-module-config}——实体所在模块<b>白名单之外</b>的配置文件命中（{@code bootstrap.yml}、
     *                     嵌套 {@code config/application.yml}、任意 properties 等）；</li>
     *                 <li>{@code probe-hit-host}——实体模块判不出、查询宿主模块配置命中（实体在依赖 JAR/lib 模块、
     *                     命名策略配在宿主 App 的形态；宿主档走与模块档同一实现，来源标签只记「宿主」这一层）；</li>
     *                 <li>{@code probe-miss}——探测未命中，回落默认无前缀；</li>
     *                 <li>{@code datasource-evidence}——探测不中后由<b>已绑定数据源的真实列</b>反证改判为组件路径
     *                     （T-NamingDatasourceFallback / UI-1203-05，见 {@link EmbeddedNamingDatasourceFallback}）；</li>
     *                 <li>{@code default-no-project}——无工程上下文。</li>
     *               </ul>
     * @param warnings 需要冒到面板提示（{@code TableInfo.degradations}）的提示语（反证歧义 / 与库列不符等），空 = 无提示
     * @param evidenceAvailable 数据源反证是否真拿到了库列集参与判定（false = 无绑定数据源 / 未热 / 表名未知；
     *                          调用方据此决定「等列集热了再重判一次」）
     */
    public record NamingResolution(EmbeddedColumnNaming naming, String source, List<String> warnings,
                                   boolean evidenceAvailable) {

        /** master 侧默认参数形态（warnings 空、无反证证据）。 */
        public NamingResolution(EmbeddedColumnNaming naming, String source) {
            this(naming, source, List.of(), false);
        }
    }

    /**
     * 带来源标签的完整判定（诊断日志用）。
     *
     * @param project    宿主工程（用于配置探测）；为 null 时跳过探测，只认显式设置
     * @param anchor     正在解析的实体文件——探测范围收敛到它<b>所在模块</b>；null 时按整个工程扫
     * @param hostAnchor 查询宿主元素所在文件（T-EmbeddedHostCascade，可空）——命名策略属于
     *                   <b>持久化单元（宿主 App 模块）</b>而非实体文件所在模块：实体打包进依赖 JAR/lib 模块时
     *                   {@code component-path} 配置写在宿主模块的 {@code application.yml} 里，实体自身模块扫不到。
     *                   级联次序＝实体所在模块 → 宿主模块；<b>两档都判不出不回退工程级扫描</b>（多模块聚合根
     *                   打开时兄弟模块配置外溢正是 {@code 6919d8ef} 要防的形态）
     */
    public static NamingResolution resolveDetailed(@Nullable Project project, @Nullable VirtualFile anchor,
            @Nullable VirtualFile hostAnchor) {
        String configured;
        try {
            configured = PluginSettings.getInstance().getState().getEmbeddedColumnNaming();
        } catch (Throwable ignored) {
            configured = null;
        }
        if (PluginSettings.EMBEDDED_NAMING_NONE.equals(configured)) {
            return new NamingResolution(EmbeddedColumnNaming.NONE, SOURCE_EXPLICIT);
        }
        if (PluginSettings.EMBEDDED_NAMING_COMPONENT_PATH.equals(configured)) {
            return new NamingResolution(EmbeddedColumnNaming.COMPONENT_PATH, SOURCE_EXPLICIT);
        }
        // AUTO（或取值不认识）：探测工程配置，判不出按 NONE
        if (project == null) {
            return new NamingResolution(EmbeddedColumnNaming.NONE, "default-no-project");
        }
        // 实体所在模块档：命中来源标签由探针给出（resources / 源码 / 白名单外配置 三路可区分）
        String hitSource = HibernateNamingConfigProbe.componentPathHitSource(project, anchor);
        if (hitSource != null) {
            return new NamingResolution(EmbeddedColumnNaming.COMPONENT_PATH, hitSource);
        }
        // 宿主级联档（W2）：与模块档共用同一实现，命中即继承其判定，标签只记「宿主」这一层
        if (hostAnchor != null && !java.util.Objects.equals(
                hostAnchor.getPath(), anchor != null ? anchor.getPath() : null)
                && HibernateNamingConfigProbe.projectUsesComponentPath(project, hostAnchor)) {
            return new NamingResolution(EmbeddedColumnNaming.COMPONENT_PATH, "probe-hit-host");
        }
        return new NamingResolution(EmbeddedColumnNaming.NONE, "probe-miss");
    }

    /**
     * 第四档：<b>数据源反证</b>（T-NamingDatasourceFallback / UI-1203-05）——把前三档的结论
     * {@code base} 与库列证据合起来给出最终判定。
     *
     * <p>只在 {@code base} 判到 {@link EmbeddedColumnNaming#NONE} 时才有动作（探测已命中组件路径就没有可反证的东西），
     * 且显式设置（{@link #SOURCE_EXPLICIT}）永不被改判——反证只用于给提示。判定规则、缓存与降级口径全在
     * {@link EmbeddedNamingDatasourceFallback}。</p>
     *
     * @param project    宿主工程（数据源按项目配置）
     * @param base       前三档结论（{@link #resolveDetailed} 的产物）
     * @param tableName  宿主表名（实体 {@code @Table(name)} 或推断名）
     * @param candidates 嵌入路径的两个候选列名（展平现场构造，或 {@link EmbeddedNamingDatasourceFallback#candidatesOf}）
     */
    public static NamingResolution applyDatasourceEvidence(@Nullable Project project, NamingResolution base,
            @Nullable String tableName, Collection<EmbeddedNamingDatasourceFallback.PathCandidates> candidates) {
        if (base.naming() != EmbeddedColumnNaming.NONE) return base;
        EmbeddedNamingDatasourceFallback.Outcome outcome = EmbeddedNamingDatasourceFallback.evaluate(
                project, tableName, candidates, base.naming(), SOURCE_EXPLICIT.equals(base.source()));
        if (outcome.changed()) {
            return new NamingResolution(outcome.naming(),
                    outcome.source() != null ? outcome.source() : base.source(),
                    outcome.warnings(), outcome.evidenceAvailable());
        }
        return new NamingResolution(base.naming(), base.source(), outcome.warnings(), outcome.evidenceAvailable());
    }

    /**
     * 解析当前应使用的嵌入列命名约定。
     *
     * @param project 宿主工程（用于配置探测）；为 null 时跳过探测，只认显式设置
     * @param anchor  正在解析的实体文件——探测范围收敛到它<b>所在模块</b>（命名策略是每个持久化单元
     *                的事，多模块工程里各模块配置互不影响）；null 时按整个工程扫
     */
    public static EmbeddedColumnNaming resolve(@Nullable Project project, @Nullable VirtualFile anchor) {
        return resolveDetailed(project, anchor, null).naming();
    }

    /** {@link #resolve(Project, VirtualFile)} 的无锚文件形态（Kotlin 默认参数 {@code anchor = null}）。 */
    public static EmbeddedColumnNaming resolve(@Nullable Project project) {
        return resolve(project, null);
    }
}
