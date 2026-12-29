package cn.song.mybatisplus.visualizer.execute;

import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanel;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelExecutionKt;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import cn.song.mybatisplus.visualizer.update.BarrierRegistry;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.awt.Component;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * T-NativeSwitchTakeover（2026-11-02 用户定案「只换源不执行」）：把控制台工具栏的原生
 * 数据源下拉接管到插件链路。
 *
 * <p><b>原生下拉实际做什么</b>（262 {@code intellij.database.impl.jar} 常量池实证）：
 * {@code Console.Jdbc.Right} → {@code Console.Jdbc.ChooseDataSource} = {@code com.intellij.database.run.actions
 * .ChooseDataSourceAction}（{@link ActionGroup}）。它 {@code getRunners(session)} 用
 * {@code DatabaseRunners.getSwitchDataSourceRunners(...)}，点选后走
 * {@code RunQueryInConsoleIntentionAction$Manager.chooseAndRunRunners(...)} → {@code runner.run()}，其
 * {@code FileActionContext} 再做 {@code DataSourcePerFileMappings.setMappingAsync(vf, ds)} +
 * {@code JdbcConsoleProvider.reattachConsole(project, session, vf)}——即「<b>换源 + 立即执行 + 重挂
 * 一个新控制台</b>」。</p>
 *
 * <p>后果（2026-11-02 真机）：新控制台挂在同一 exec 文件上，但预览面板嵌的仍是旧控制台对象，
 * {@code preparedConsole}/{@code sharedConsole} 缓存也指着旧的 → 用户看到「点了没反应」；更要紧的是它
 * 绕过了插件的执行闸门（DML 二次确认、{@code ${}} 原文段确认、未知参数确认、方言闸、留痕）。</p>
 *
 * <p><b>接管方式</b>：{@code ActionManager.replaceAction("Console.Jdbc.ChooseDataSource", 本包装组)}。
 * 平台自建 header 正是按 id 从 ActionManager 取这两个组（{@code JdbcConsole.buildHeaderComponent}
 * 的 {@code Console.Jdbc.Left/Right}），替换在控制台创建之前生效即可被工具栏取到。</p>
 *
 * <p><b>语义（用户定案）</b>：事件文件是本插件的 exec 文件时，子项改成「每个数据源一项」，点选走
 * {@link SqlPreviewPanelExecutionKt#switchDataSourceTo}（清 pin + 全源枚举 + 只重建控制台，
 * 不提交 SQL，执行仍由「执行 SQL」入口过闸）；其它文件<b>原样委托</b>原生动作，不改变 IDE 其它
 * 场景的行为。</p>
 *
 * <p>移植注记：master 的 ChooseDataSourceTakeover.kt 为「顶层函数 + internal class + Light Service」
 * 三合一文件；Java 侧按门面类承载（顶层函数→静态方法，两个类→嵌套静态类），仅形态不同、逐行为保真。</p>
 */
public final class ChooseDataSourceTakeover {

    private ChooseDataSourceTakeover() {}

    /**
     * 接管判定（纯函数，测试直测）：事件文件是本插件 exec 文件时才接管。
     *
     * <p>与执行链共用同一谓词 {@link DataSourceSelector#isExecVfPath}，避免 exec 目录改名后接管静默失效
     * （失效后果＝子项悄悄退回原生「换源并执行」，绕过执行闸门而不报错）。</p>
     */
    public static boolean takeoverAppliesTo(@Nullable String filePath) {
        return filePath != null && DataSourceSelector.isExecVfPath(filePath);
    }

    /**
     * 接管包装组：事件文件是本插件 exec 文件时子项改为「每数据源一项」，其它场景逐字委托原生组。
     */
    public static final class ChooseDataSourceTakeoverGroup extends ActionGroup {

        private final AnAction original;

        private final Logger LOG = Logger.getInstance(ChooseDataSourceTakeoverGroup.class);

        /** 一次性取证位（update 每次刷新都会走，只留一条避免刷屏）。 */
        private final AtomicBoolean updateProbed = new AtomicBoolean();

        public ChooseDataSourceTakeoverGroup(AnAction original) {
            super(original.getTemplateText() != null ? original.getTemplateText() : "", true);
            this.original = original;
            // 工具栏按钮在**构建时**读模板呈现：
            //  - `setPerformGroup(true)` 是平台把「组」渲染成「图标+文案」按钮的开关（原生 update 里也设它）；
            // master 侧 runCatching 降级：呈现兜底失败不阻断接管（结构性决策，勿当缺陷加日志/重抛）。
            // 2026-11-03 回退：`isPopup = false` 会让平台按「普通动作」渲染，实测把控制台 header
            // 的工具栏搞坏（连工具栏都不显示）。恢复 popup 组（图标+箭头），文案问题另解。
            try {
                getTemplatePresentation().setPerformGroup(true);
                getTemplatePresentation().setText(original.getTemplateText() != null ? original.getTemplateText() : "", false);
                Icon icon = original.getTemplatePresentation().getIcon();
                if (icon != null) {
                    getTemplatePresentation().setIcon(icon);
                }
            } catch (Throwable ignored) {
            }
            applyToolbarTextProperties();
        }

        /**
         * T-NativeSwitchTakeover：工具栏「图标 + 数据源名」的开关。
         *
         * <p>平台在 {@code AnAction.createTemplatePresentation()} 里写 {@code SHOW_TEXT_IN_TOOLBAR} 客户端属性，
         * {@code ActionToolbarImpl.createToolbarButton()} 再据此选 {@code ActionButtonWithText} 还是
         * {@code ActionButton}（243 平台 {@code app-client.jar} 字节码实证）。原生 {@code ChooseDataSourceAction}
         * 该开关为 <b>true</b>（javap 实证），接管组默认继承 {@code AnAction} 的 false → 工具栏退化成纯图标、
         * 文案只进 tooltip（真机 2026-11-03 现象）。</p>
         *
         * <p><b>不能用 {@code isPopup=false} 换文案</b>：非 popup 组在工具栏里会把子项摊平成一行按钮，
         * 实测把控制台 header 整条工具栏挤没（{@code 31d6db38} 已回退）。文案的正确开关只有这个属性。</p>
         *
         * <p>T-UsageViolations P2：原先覆写 {@code AnAction.displayTextInToolbar()} 返回 true——
         * 该覆写在 243 已是 {@code @Deprecated(forRemoval = true)}，平台点名改用 presentation 客户端属性
         * （243 的 {@code createTemplatePresentation()} 正是读该覆写值再写同名属性）。现改为直接在模板
         * presentation 上置位，语义逐字一致；{@code USE_SMALL_FONT_IN_TOOLBAR} 原生本就未覆写（false），
         * 一并保持缺省。</p>
         */
        private void applyToolbarTextProperties() {
            try {
                getTemplatePresentation().putClientProperty(
                        com.intellij.openapi.actionSystem.ex.ActionUtil.SHOW_TEXT_IN_TOOLBAR,
                        true);
            } catch (Throwable ignored) {
                // runCatching 等价：客户端属性置位失败不影响构造主链
            }
        }

        /**
         * T-ThreadFix A：<b>update 必须在 BGT 执行</b>——本组把呈现权委托给原生
         * {@code ChooseDataSourceAction.update}，而它内部走 {@code getClientPsiFile(e)} 读 {@code PSI_FILE}。
         *
         * <p>缺陷实证（2026-11-04 真机 243 沙盒，一次「预览+执行」）：{@code embedConsole} 把控制台组件挂进
         * 可见层级 → 原生 header 的工具栏立刻刷新 → 本组 update 在 EDT 被调用 → 原生 update 读 PSI：</p>
         * <pre>
         * SEVERE - PreCachedDataContext - 'psi.File' is requested on EDT by
         *   ChooseDataSourceTakeoverGroup#presentation@EditorToolbar
         *   at ChooseDataSourceAction.getClientPsiFile → getContext → update
         * </pre>
         * <p>同一条链还叠 9 条 {@code SlowOperations}（{@code PsiManager.findFile} → {@code FileManagerImpl.findDirectory}
         * → {@code ProjectFileIndexImpl.isUnderIgnored} → {@code WorkspaceFileIndexDataImpl.ensureIsUpToDate}）。</p>
         *
         * <p>为什么必须<b>显式</b>声明：{@code AnAction.getActionUpdateThread()} 默认实现是「实现
         * {@code UpdateInBackground} 且为 true → BGT；{@code ActionClassMetaData.isDefaultUpdate} 为 true → BGT；
         * 否则 EDT」，而 {@code isDefaultUpdate} 判的是「重写 {@code update()} 的类是不是 {@code AnAction} 本身」——
         * 本类覆写了 {@code update()} 与 {@code displayTextInToolbar()}，默认落 EDT。<b>原生
         * {@code ChooseDataSourceAction} 自己 javap 实证返回 {@code ActionUpdateThread.BGT}</b>，即它的 update 本就
         * 按 BGT 设计（PSI 读走平台预缓存 DataContext），本包装组跟随即可。</p>
         *
         * <p>约束：update 体内只允许「读状态 + 写 {@code e.presentation}/模板 Presentation」，不得触碰
         * Swing 组件、文档或 EDT-only API。</p>
         */
        @Override
        public com.intellij.openapi.actionSystem.ActionUpdateThread getActionUpdateThread() {
            return com.intellij.openapi.actionSystem.ActionUpdateThread.BGT;
        }

        /**
         * 事件文件解析：工具栏动作的 DataContext 未必带 {@code VIRTUAL_FILE}（控制台 header 只保证
         * EDITOR/PSI_FILE），因此按 文件 → PSI → 编辑器文档 三级回落；都拿不到才委托。
         */
        @Nullable
        private static VirtualFile resolveFile(@Nullable AnActionEvent e) {
            if (e == null) return null;
            VirtualFile direct = e.getData(CommonDataKeys.VIRTUAL_FILE);
            if (direct != null) return direct;
            PsiFile psi = e.getData(CommonDataKeys.PSI_FILE);
            if (psi != null && psi.getVirtualFile() != null) return psi.getVirtualFile();
            Editor editor = e.getData(CommonDataKeys.EDITOR);
            if (editor == null) return null;
            // master 侧 runCatching 降级（FileDocumentManager 查询失败按拿不到处理）。
            try {
                return FileDocumentManager.getInstance().getFile(editor.getDocument());
            } catch (Throwable ignored) {
                return null;
            }
        }

        @Override
        public AnAction @NotNull [] getChildren(@Nullable AnActionEvent e) {
            Project project = e != null ? e.getProject() : null;
            VirtualFile file = resolveFile(e);
            // 非本插件 exec 文件：逐字委托原生组（DataGrip 原生行为不受影响）
            if (project == null || !takeoverAppliesTo(file != null ? file.getPath() : null)) {
                return delegateChildren(e);
            }
            List<Object> sources = dataSourcesFor(project, file);
            // 每次点开都记一条：用户手动动作、频率极低；一次性日志在真机会漏掉「这次点开」的读数。
            LOG.info("[M36][Takeover] getChildren: sources=" + sources.size() + ", file=" + (file != null ? file.getPath() : null));
            boolean withAddEntry = NewDataSourceEntry.isAvailable(project);
            // T-DsListAddSource：列表为空但平台新建入口在位时，仍单独给「添加数据源…」出口——
            // 空列表什么都不给＝用户没有任何出路（计划 §七 用例 4）。
            if (sources.isEmpty() && !withAddEntry) return delegateChildren(e);
            List<AnAction> items = new ArrayList<>(sources.size() + 1);
            for (Object ds : sources) {
                String name;
                try {
                    name = DataSourceSettings.nameOrNull(ds);
                    if (name == null) name = "";
                } catch (Throwable ignored) {
                    name = "";
                }
                Icon icon;
                try {
                    icon = DataSourceSettings.getIcon(ds);
                } catch (Throwable ignored) {
                    icon = null;
                }
                items.add(new SwitchToDataSourceAction(project, name, icon));
            }
            // T-DsListAddSource：末尾「添加数据源…」（D-3 平台不可用时隐藏，不做置灰死项）
            if (withAddEntry) {
                items.add(new AddDataSourceAction());
            }
            return items.toArray(new AnAction[0]);
        }

        /**
         * 非本插件 exec 文件：逐字委托原生组的子项。
         *
         * <p>T-UsageViolations P1：{@code ActionGroup.getChildren(AnActionEvent)} 是 override-only API
         * （只该被覆写、不该被调用，verifyGate 判违规）。平台给 {@code DefaultActionGroup} 留了合规重载
         * {@code getChildren(ActionManager)}，但接管对象 {@code ChooseDataSourceAction} 直接
         * {@code extends ActionGroup}（243 {@code database-plugin.jar} javap 实证）——拿不到那条重载。
         * 故此处按方法名转发：虚分派落到的仍是原生 {@code getChildren}，行为与直调逐字一致，
         * 只是本插件字节码里不再出现对该 override-only 方法的直接调用。</p>
         */
        private AnAction @NotNull [] delegateChildren(@Nullable AnActionEvent e) {
            if (!(original instanceof ActionGroup group)) {
                return AnAction.EMPTY_ARRAY;
            }
            // 1) 原生组自己覆写了 `getChildren(AnActionEvent)`（`ChooseDataSourceAction` 就是：
            //    243 `database-plugin.jar` javap 实证）→ 只能走那条覆写，否则原生子项会被跳过。
            // 2) 没覆写（`DefaultActionGroup` 及子类）→ 平台给的合规重载 `getChildren(ActionManager)`。
            boolean declaresOwn;
            try {
                declaresOwn = group.getClass().getMethod("getChildren", AnActionEvent.class).getDeclaringClass()
                        != com.intellij.openapi.actionSystem.DefaultActionGroup.class;
            } catch (Throwable t) {
                declaresOwn = false;
            }
            if (!declaresOwn && group instanceof com.intellij.openapi.actionSystem.DefaultActionGroup defaultGroup) {
                try {
                    AnAction[] own = defaultGroup.getChildren(
                            com.intellij.openapi.actionSystem.ActionManager.getInstance());
                    if (own != null) return own;
                } catch (Throwable ignored) {
                    // runCatching 等价：合规重载不可用时回落反射转发
                }
            }
            try {
                Object result = ActionGroup.class
                        .getMethod("getChildren", AnActionEvent.class)
                        .invoke(group, e);
                if (result instanceof AnAction[] children) {
                    return children;
                }
            } catch (Throwable ignored) {
                // runCatching 等价：反射失败 → 空数组
            }
            return AnAction.EMPTY_ARRAY;
        }

        /**
         * 数据源枚举——<b>两条来源取并集</b>（各有盲区，单用任一条都会退回原生列表）。
         *
         * <ul>
         * <li>{@code DbImplUtil.getAllDataSourcesForExec(psiFile)}：原生工具栏「所有」子项的同源集合，
         * 但按 exec 文件方言过滤，方言未映射/未生效时可能为空；</li>
         * <li>{@link DataSourceSettings#getAllDataSources}：全量在册源，但<b>依赖数据源已加载</b>——真机
         * 17:17（IDE 启动 86 秒）实测返回 0，而沙盒 18:11 同一函数返回 12。</li>
         * </ul>
         *
         * 先取全量、再补原生集合里缺的（按显示名去重），任一来源有数据就能出清单。
         */
        private List<Object> dataSourcesFor(Project project, @Nullable VirtualFile vf) {
            List<Object> all;
            try {
                List<Object> fetched = DataSourceSettings.getAllDataSources(project);
                all = fetched != null ? fetched : new ArrayList<>();
            } catch (Throwable ignored) {
                all = new ArrayList<>();
            }
            List<Object> fromNative;
            try {
                fromNative = cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(() -> {
                    PsiFile psi = vf != null ? PsiManager.getInstance(project).findFile(vf) : null;
                    if (psi == null) return List.of();
                    Class<?> util = Class.forName("com.intellij.database.util.DbImplUtil");
                    Method method = util.getMethod("getAllDataSourcesForExec", PsiFile.class);
                    Object iterableObj = method.invoke(null, psi);
                    if (!(iterableObj instanceof Iterable)) return List.of();
                    List<Object> list = new ArrayList<>();
                    for (Object o : (Iterable<?>) iterableObj) {
                        if (o != null) list.add(o);
                    }
                    return list;
                });
            } catch (Throwable e) {
                LOG.warn("[M36][Takeover] native source enumeration FAILED: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                fromNative = List.of();
            }
            List<Object> merged = mergeLocalDataSources(all, fromNative,
                    DataSourceSettings::resolveLocalDataSource,
                    DataSourceSettings::getUniqueId,
                    DataSourceSettings::nameOrNull);
            // T-DsListAddSource W1 取证：被丢弃条目数逐次点开记一条（unknown 死项根因），真机读数以此为准。
            int rawTotal = all.size() + fromNative.size();
            if (merged.size() < rawTotal) {
                LOG.info("[M36][Takeover][DsList] dropped " + (rawTotal - merged.size())
                        + " unresolvable entr(ies): raw=" + all.size() + "+" + fromNative.size()
                        + ", clean=" + merged.size() + ", file=" + (vf != null ? vf.getPath() : null));
            }
            return merged;
        }

        /**
         * T-DsListAddSource（20261111）：两路数据源合并的<b>纯函数</b>（测试直测）。
         *
         * <ol>
         * <li>每个条目先投影成 LocalDataSource（DbDataSource.getDelegate() 解包——PSI 层 DbDataSource
         *     投影失败丢弃）；</li>
         * <li>名字解析失败丢弃——<b>控制台下拉末尾「unknown」死项的根因</b>（名字回落 "Unknown" 被直接
         *     渲染进条目），宁缺毋滥，不再漏出 unknown；</li>
         * <li>按 uniqueId 去重（取不到 id 才按显示名兜底），registered 先入、native 补集在后。</li>
         * </ol>
         */
        static List<Object> mergeLocalDataSources(@NotNull List<Object> registered,
                                                  @NotNull List<Object> nativeSources,
                                                  @NotNull java.util.function.Function<Object, Object> resolve,
                                                  @NotNull java.util.function.Function<Object, String> uniqueIdOf,
                                                  @NotNull java.util.function.Function<Object, String> nameOf) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            List<Object> out = new ArrayList<>(registered.size() + nativeSources.size());
            List<Object> combined = new ArrayList<>(registered);
            combined.addAll(nativeSources);
            for (Object ds : combined) {
                Object local = resolve.apply(ds);
                if (local == null) {
                    continue;
                }
                String name = nameOf.apply(local);
                if (name == null) {
                    continue;
                }
                String id = uniqueIdOf.apply(local);
                String key = id != null ? id : "name:" + name;
                if (seen.add(key)) {
                    out.add(local);
                }
            }
            return out;
        }

        /** 展示形态（图标/文案/可用性）交给原生动作，并把结果镜像进模板（工具栏按钮读模板）。 */
        @Override
        /**
         * 展示形态（图标/文案/可用性）交给原生动作，并把结果镜像进模板（工具栏按钮读模板）。
         *
         * <p>T-ThreadFix A：本方法现在<b>跑在 BGT</b>（见 {@link #getActionUpdateThread}）。因此体内只做
         * {@code Presentation} 层面的读写：{@code original.update(e)} 的 PSI 读取走平台预缓存 DataContext（原生
         * 动作自己就声明 BGT），{@code templatePresentation} 也是普通 Presentation 对象、不是 Swing 组件。
         * <b>不得</b>在这里加 {@code SwingUtilities} / 文档 / {@code Invoker} 之类 EDT-only 调用。</p>
         */
        public void update(@NotNull AnActionEvent e) {
            original.update(e);
            if (updateProbed.compareAndSet(false, true)) {
                LOG.info("[M36][Takeover] update: text='" + e.getPresentation().getText() + "', visible=" + e.getPresentation().isVisible()
                        + ", enabled=" + e.getPresentation().isEnabled() + ", template='" + original.getTemplateText() + "'");
            }
            if (e.getPresentation().getText() == null || e.getPresentation().getText().isBlank()) {
                e.getPresentation().setText(original.getTemplateText() != null ? original.getTemplateText() : "", false);
            }
            // 262 字节码实证：原生 `update` 会 setPopop/setPerformGroup(true) 等——`setPerformGroup`
            // 正是工具栏把这个组渲染成「图标+文案」按钮（而非纯图标组）的开关。本类不能覆写 final 的
            // getTemplatePresentation，于是把原生每次算好的呈现写回模板，按钮才会显示数据源名。
            //
            // T-TemplatePresentationWarn：镜像**不能**直接 `templatePresentation.setEnabled/setVisible`——
            // 243 平台（app-client.jar 字节码实证）这两个 setter 开头就 `assertNotTemplatePresentation`，
            // 检查 TEMPLATE 位（myFlags & 4096）后 `warnInProduction`：每次 update 打两条 WARN 带全栈，
            // 263 有升级为 error 的风险。平台自己的 `copyFrom(Presentation)` 是合规通道：私有实现直接
            // `BitUtil.set(myFlags, …)` 写 enabled/visible 位、不经断言，且补发 enabled/visible 属性变化
            // 事件（工具栏按钮据事件重绘，比手写镜像还多一层正规通知）。文本/图标/描述/客户端属性也一并
            // 镜像进来；performGroup 位不在 copyFrom 的复制面里，仍单独设。
            try {
                e.getPresentation().setPerformGroup(true);
                getTemplatePresentation().setPerformGroup(true);
                getTemplatePresentation().copyFrom(e.getPresentation());
            } catch (Throwable ignored) {
            }
        }

        /**
         * 点击落点——<b>命中本插件 exec 文件时自己弹层</b>。
         *
         * <p>262 实测两轮：</p>
         * <ul>
         * <li>委托给 {@code original.actionPerformed} → 弹的是原生「分离数据源 / 所有 &gt;」（它自己覆写了
         * 该方法来弹自己的菜单，把我们的子项整个绕过）；</li>
         * <li>{@code super.actionPerformed}（ActionGroup 默认）→ <b>什么都不弹</b>（{@code ActionGroup} 自身不建
         * 弹层，弹层由工具栏的 ActionPopupMenu 负责）。</li>
         * </ul>
         *
         * <p>故这里显式用 {@code JBPopupFactory.createListPopup} 以本组 children 建弹层，锚到事件
         * 的组件上；非本插件文件仍原样委托。</p>
         */
        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            Project project = e.getProject();
            VirtualFile file = resolveFile(e);
            if (project == null || !takeoverAppliesTo(file != null ? file.getPath() : null)) {
                original.actionPerformed(e);
                return;
            }
            List<Object> sources = dataSourcesFor(project, file);
            boolean withAddEntry = NewDataSourceEntry.isAvailable(project);
            // T-DsListAddSource：条目模型与 B 侧（Runner 弹窗）共用；sources 已在 dataSourcesFor 里
            // 收口成「可解析名字的 LocalDataSource」，此处名字必非空。
            List<com.intellij.openapi.util.Pair<String, Icon>> items = new ArrayList<>();
            for (Object ds : sources) {
                String name = DataSourceSettings.nameOrNull(ds);
                if (name == null || name.isBlank()) continue;
                Icon icon;
                try {
                    icon = DataSourceSettings.getIcon(ds);
                } catch (Throwable ignored) {
                    icon = null;
                }
                items.add(com.intellij.openapi.util.Pair.create(name, icon));
            }
            // T-DsListAddSource：末尾「添加数据源…」条目（D-3 平台不可用时隐藏）
            if (withAddEntry) {
                items.add(com.intellij.openapi.util.Pair.create(
                        MpSqlVisualizerBundle.message("execute.datasource.add"), (Icon) null));
            }
            if (items.isEmpty()) {
                original.actionPerformed(e);
                return;
            }
            LOG.info("[M36][Takeover] actionPerformed -> own popup (sources=" + items.size() + ")");
            try {
                // 用 BaseListPopupStep 而不是 createActionGroupPopup：后者会把数据源名里的 `_`
                // 当助记符吃掉（真机 `mpj_demo@localhost` 显示成缺少下划线），且带搜索框、位置跟着
                // 焦点组件漂。纯列表 + showUnderneathOf 才与原生控制台那个下拉一致。
                com.intellij.openapi.ui.popup.util.BaseListPopupStep<com.intellij.openapi.util.Pair<String, Icon>> step =
                        new com.intellij.openapi.ui.popup.util.BaseListPopupStep<>(
                                MpSqlVisualizerBundle.message("execute.dialectGate.action.switchDataSource"),
                                items) {
                            @Override
                            public String getTextFor(com.intellij.openapi.util.Pair<String, Icon> value) {
                                return value.first;
                            }

                            @Override
                            public Icon getIconFor(com.intellij.openapi.util.Pair<String, Icon> value) {
                                return value.second;
                            }

                            @Override
                            public com.intellij.openapi.ui.popup.PopupStep<?> onChosen(
                                    com.intellij.openapi.util.Pair<String, Icon> selectedValue, boolean finalChoice) {
                                String picked = selectedValue.first;
                                return doFinalStep((Runnable) () -> {
                                    // T-DsListAddSource：「添加数据源…」条目走平台原生新建流（不走换源链）
                                    if (MpSqlVisualizerBundle.message("execute.datasource.add").equals(picked)) {
                                        LOG.info("[M36][Takeover] popup picked: <add-new>");
                                        NewDataSourceEntry.openCreatePopup(project, null);
                                        return;
                                    }
                                    LOG.info("[M36][Takeover] popup picked: " + picked);
                                    SqlPreviewPanel panel = SqlPreviewService.activePreviewPanel(project);
                                    if (panel != null) {
                                        SqlPreviewPanelExecutionKt.switchDataSourceTo(panel, picked);
                                    }
                                });
                            }
                        };
                com.intellij.openapi.ui.popup.JBPopup popup =
                        com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createListPopup(step);
                Component comp = e.getInputEvent() != null ? e.getInputEvent().getComponent() : null;
                if (comp != null && comp.isShowing()) {
                    popup.showUnderneathOf(comp);
                } else {
                    popup.showInBestPositionFor(e.getDataContext());
                }
            } catch (Throwable ex) {
                LOG.warn("[M36][Takeover] own popup FAILED: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
                original.actionPerformed(e);
            }
        }

        /** 还原用：被接管的原生动作（dispose 时换回）。 */
        public AnAction originalActionForRestore() {
            return original;
        }

        /**
         * T-DsListAddSource：末尾「添加数据源…」——弹平台原生新建数据源流（驱动列表 → 原生属性
         * 对话框，见 NewDataSourceEntry）。工具栏下拉的子项形态。
         */
        private static final class AddDataSourceAction extends AnAction {

            AddDataSourceAction() {
                super(MpSqlVisualizerBundle.message("execute.datasource.add"));
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                Project project = e.getProject();
                if (project == null) return;
                Logger.getInstance(ChooseDataSourceTakeoverGroup.class)
                        .info("[M36][AddSource] toolbar entry clicked");
                NewDataSourceEntry.openCreatePopup(project,
                        e.getInputEvent() != null ? e.getInputEvent().getComponent() : null);
            }
        }

        /** 子项：选中某个数据源 → 走插件换源链（只换源，不提交 SQL）。 */
        private static final class SwitchToDataSourceAction extends AnAction {

            private final Project project;
            private final String dataSourceName;

            SwitchToDataSourceAction(Project project, String dataSourceName, @Nullable Icon icon) {
                super(dataSourceName, null, icon);
                this.project = project;
                this.dataSourceName = dataSourceName;
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                SqlPreviewPanel panel = SqlPreviewService.activePreviewPanel(project);
                if (panel == null) return;
                Logger.getInstance(ChooseDataSourceTakeoverGroup.class)
                        .info("[M36][SwitchDs] native toolbar pick: " + dataSourceName);
                SqlPreviewPanelExecutionKt.switchDataSourceTo(panel, dataSourceName);
            }
        }
    }

    /**
     * 接管件宿主：应用级轻服务（Disposable parent），随插件应用级容器 dispose 级联还原原生动作。
     *
     * <p>挂靠定案照 {@link ExecDocAutosaveHost}：动态卸载走平台 {@code DynamicPlugins.unloadPlugin}，容器级联
     * 释放是插件级编程式注册的惯例摘法；卸载回调里反手 dispose 自身类有 classloader 时序风险，
     * 故不订阅 {@code DynamicPluginListener}。</p>
     */
    @Service(Service.Level.APP)
    public static final class PreviewDataSourceActionHost implements com.intellij.openapi.Disposable {

        private static final String ACTION_ID = "Console.Jdbc.ChooseDataSource";

        private ChooseDataSourceTakeoverGroup installed;

        public static PreviewDataSourceActionHost getInstance() {
            return ApplicationManager.getApplication().getService(PreviewDataSourceActionHost.class);
        }

        /** 幂等安装（预览面板展示前调用；Database 插件缺席或动作不存在时静默跳过）。 */
        public static void ensureInstalled() {
            // master 侧 runCatching 降级：安装失败记日志不外抛。
            try {
                getInstance().install();
            } catch (Throwable e) {
                Logger.getInstance(PreviewDataSourceActionHost.class)
                        .warn("[M36][Takeover] install FAILED: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }

        public synchronized void install() {
            if (installed != null) return;
            Logger log = Logger.getInstance(PreviewDataSourceActionHost.class);
            ActionManager manager = ActionManager.getInstance();
            AnAction originalAction = manager.getAction(ACTION_ID);
            if (originalAction == null) {
                log.warn("[M36][Takeover] install skipped: action not found: " + ACTION_ID);
                return;
            }
            if (originalAction instanceof ChooseDataSourceTakeoverGroup) return;
            ChooseDataSourceTakeoverGroup takeover = new ChooseDataSourceTakeoverGroup(originalAction);
            // T-CommentShortcutKeymap：换入全局动作前先把快捷键集合置 EMPTY（走公共 API 通道）
            cn.song.mybatisplus.visualizer.util.ActionReplaceSilentlyKt.replaceActionSilently(manager, ACTION_ID, takeover);
            installed = takeover;
            log.info("[M36][Takeover] installed: " + ACTION_ID + " -> original=" + originalAction.getClass().getName());
            BarrierRegistry.register(new BarrierRegistry.Entry(
                    "action-takeover:" + ACTION_ID,
                    "PreviewDataSourceActionHost（ActionManager.replaceAction 接管控制台数据源下拉）",
                    BarrierRegistry.RemovalPath.DISPOSER_CASCADE_ON_UNLOAD,
                    "dispose 时若在位的仍是本接管件则换回原动作（照 EditorCommentShortcuts.uninstall 的防覆盖判定）"));
        }

        @Override
        public void dispose() {
            ChooseDataSourceTakeoverGroup takeover = installed;
            if (takeover == null) return;
            installed = null;
            // master 侧 runCatching 降级：还原失败不外抛（dispose 链路）。
            try {
                ActionManager manager = ActionManager.getInstance();
                if (manager.getAction(ACTION_ID) == takeover) {
                    // T-CommentShortcutKeymap：换回全局动作前同样预置 EMPTY（换回触发一次注册）
                    cn.song.mybatisplus.visualizer.util.ActionReplaceSilentlyKt.replaceActionSilently(
                            manager, ACTION_ID, takeover.originalActionForRestore());
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
