// T-SyncK2JMaster104 波C 翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/inject/MybatisSqlTemplateContextType.kt
package cn.song.mybatisplus.visualizer.ui.inject;

import com.intellij.codeInsight.template.TemplateActionContext;
import com.intellij.codeInsight.template.TemplateContextType;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * T-XmlGap W6：live template 的<b>自定义上下文</b>——只在 mapper 语句标签内可用。
 *
 * <p>与竞品的取舍：竞品有 6 个模板集，其中 {@code table}/{@code sql}/{@code ignore} 三个是它的<b>引导注释体系</b>
 * （用户手写 {@code <!--@Table-->}/{@code <!--@sql-->} 喂平台注入）；我方不做校验器、不需要这套注释依赖，
 * <b>不照搬</b>（内部调研报告 §2.5 已留痕）。本类只服务两个与注释体系无关的纯骨架模板：{@code cd}
 * （CDATA 包裹）、{@code co}（foreach 骨架）。</p>
 *
 * <p>模板文件在 {@code resources/templates/mybatis-sql.xml}（平台自动扫描插件 {@code templates/} 目录），
 * 其中 {@code <context><option name="MYBATIS_SQL" .../></context>} 的 name 必须等于本类的 {@link #ID}。</p>
 *
 * <p>T-UsageViolations P6：改用<b>单参</b>构造 {@code TemplateContextType(presentableName)}——双参
 * {@code TemplateContextType(String id, String presentableName)} 在 243/263 均标
 * {@code @Deprecated}，平台 javadoc 逐字为「Set contextId in plugin.xml instead」（单参构造无
 * Deprecated 注解，javap 实证）。context id 因此改由 {@code plugin.xml} 的
 * {@code <liveTemplateContext contextId="MYBATIS_SQL" …/>} 声明：平台
 * {@code LiveTemplateContextBean.createInstance} 字节码实证（243/263 同）——实例化后若
 * {@code myContextId == null}，就把 bean 的 {@code contextId} 回填进
 * {@code TemplateContextType.myContextId}，并按 {@code baseContextId}（缺省 {@code OTHER}）建 base
 * 懒加载，故 {@link #getContextId()} 仍返回 {@code MYBATIS_SQL}。{@link #ID} 常量保留（模板 XML
 * 与测试都在用），两处必须一致——{@code XmlGapEditingAssistTest} 有对齐断言。</p>
 */
public class MybatisSqlTemplateContextType extends TemplateContextType {

    public MybatisSqlTemplateContextType() {
        super("MyBatis SQL");
    }

    /**
     * T-UsageViolations P4b：改用 {@code isInContext(TemplateActionContext)}。
     * 旧重载 {@code isInContext(PsiFile, int)} 在 243/263 均标 {@code @Deprecated}（平台改由动作
     * 上下文传文件 + 选区起止），新重载两版本都在；判定体原样平移，偏移取 {@code startOffset}
     * （展开点与旧 {@code offset} 同源；surrounding 形态下选区起点即原语义的落点）。
     *
     * <p>T-263RuntimeGaps A：<b>入参可能是注入片段文件，不是宿主 XmlFile</b>。Ctrl+J 走
     * {@code BaseCodeInsightAction.getEditor} → {@code getInjectedEditor}（{@code
     * InjectedLanguageEditorUtil.getEditorForInjectedLanguageNoCommit}）→ 编辑器被换成
     * {@code EditorWindow}，随后 {@code CodeInsightAction.actionPerformedImpl} 的
     * {@code PsiUtilBase.getPsiFileInEditor(editor, project)} 取到的就是<b>注入片段</b>（本仓的
     * {@code SqlMapperParserDefinition$SqlMapperFile}，语言 {@code MpSqlMapper}），再
     * {@code TemplateActionContext.expanding(file, editor)} 一路传到本方法。此时
     * {@code file as? XmlFile} 恒 null ⇒ 上下文恒 false ⇒ 模板静默不生效（不报错，只是 Ctrl+J 里
     * 没有 {@code cd}/{@code co}，设置页仍显示「适用于 MyBatis SQL」）。</p>
     *
     * <p>243/263 该链路字节码完全同形（{@code ListTemplatesHandler} /
     * {@code BaseCodeInsightAction.getInjectedEditor} /
     * {@code CodeInsightAction.actionPerformedImpl} 三处逐条对照过，仅类宿主 jar 搬家），故这条
     * <b>不是</b> 263 独有——只要光标落在本仓注入区间内，任何版本传给本方法的都是注入片段。单测
     * {@code testW6_模板上下文_注入片段入参_仍为真} 在 243 夹具里已复现该形态（读数：{@code
     * context.file} = {@code SqlMapperParserDefinition$SqlMapperFile}，{@code
     * language=MpSqlMapper}，{@code isInjectedFragment=true}，修复前判定 false）。</p>
     *
     * <p>修法：注入片段一律先取宿主——{@code InjectedLanguageManager.getTopLevelFile} 给宿主
     * {@code XmlFile}，{@code injectedToHost} 把片段坐标映射回宿主坐标（注入片段坐标与宿主坐标
     * 不同，直接拿片段的 offset 去宿主文件找元素会落到错的标签上）。两个 API 在 243/263 均非
     * deprecated（javap 实证 {@code Deprecated: false}）。</p>
     */
    @Override
    public boolean isInContext(@NotNull TemplateActionContext context) {
        // 注入片段 ⇒ 取宿主 XmlFile + 宿主坐标；宿主 XmlFile ⇒ 原样（offset 不动）。
        HostTarget target = resolveHost(context.getFile(), context.getStartOffset());
        if (target == null) return false;
        XmlFile xmlFile = target.xmlFile();
        int rawOffset = target.offset();
        // T-Ibatis2Support 券 D：语句宿主根放宽到 iBatis `sqlMap`（同一个廉价判据）。
        // 语义留存（如实登记）：`cd`（CDATA 包裹）是 ORM 中立形态；`co`（foreach 骨架）是 **MyBatis**
        // 形态，iBatis 对应物是 `<iterate>`——本券**不**新增 iBatis 模板（新增模板须动
        // `resources/templates/**` 与模板名单守卫，且属「做错比不做差」面），故 iBatis 文件里
        // `co` 仍是 MyBatis foreach 骨架（用户主动敲缩写才会展开，非自动行为）。
        if (!XmlSynHiGate.isStatementHostRootName(xmlFile.getRootTag() == null ? null : xmlFile.getRootTag().getName())) return false;
        int safeOffset = Math.max(0, Math.min(rawOffset, Math.max(0, xmlFile.getTextLength() - 1)));
        PsiElement element = xmlFile.findElementAt(safeOffset);
        if (element == null) return false;
        XmlTag tag = PsiTreeUtil.getParentOfType(element, XmlTag.class, false);
        int depth = 0;
        while (tag != null && depth++ < MAX_ANCESTOR_DEPTH) {
            if (STATEMENT_TAGS.contains(tag.getName())) return true;
            tag = tag.getParentTag();
        }
        return false;
    }

    /**
     * 入参归一化：把 {@code (文件, 片段坐标)} 归一成 {@code (宿主 XmlFile, 宿主坐标)}。
     *
     * <ul>
     *   <li>已是 {@code XmlFile}（宿主形态，或普通 XML 文件）→ 原样返回；</li>
     *   <li>注入片段 → {@code InjectedLanguageManager.getTopLevelFile} 取宿主、{@code injectedToHost}
     *       映射坐标；宿主仍不是 {@code XmlFile}（例如注入到别的语言里）或映射失败 → null
     *       （= 不在上下文，保守方向）；</li>
     *   <li>别的语言文件（非 XML 宿主）→ null。</li>
     * </ul>
     *
     * <p>{@code InjectedLanguageManager} 从 {@code file.project} 取（{@code context.editor} 在
     * surrounding 形态下可能为 null，{@code file.project} 恒有）。</p>
     */
    @Nullable
    private static HostTarget resolveHost(@NotNull PsiFile file, int offset) {
        if (file instanceof XmlFile) return new HostTarget((XmlFile) file, offset);
        Project project = file.getProject();
        // 非注入片段且非 XmlFile（纯文本、Java、…）⇒ 不在本上下文。
        InjectedLanguageManager manager = InjectedLanguageManager.getInstance(project);
        if (!manager.isInjectedFragment(file)) return null;
        PsiFile topLevel = manager.getTopLevelFile(file);
        if (!(topLevel instanceof XmlFile)) return null;
        XmlFile hostFile = (XmlFile) topLevel;
        // 片段坐标 → 宿主坐标；片段文件被并发失效（注入重算）时映射会抛，按「不在上下文」处理。
        int hostOffset;
        try {
            hostOffset = manager.injectedToHost(file, offset);
        } catch (RuntimeException e) {
            return null;
        }
        return new HostTarget(hostFile, hostOffset);
    }

    /** {@link #resolveHost} 的返回值载体：宿主 {@code XmlFile} + 宿主坐标。 */
    private record HostTarget(@NotNull XmlFile xmlFile, int offset) {}

    /** 上下文 id（模板 XML 的 {@code <option name>} 必须与之一致）。 */
    public static final String ID = "MYBATIS_SQL";

    /**
     * T-SyncK2JMaster179 补漏：master 的语句宿主根判定定义在 XmlSynHiGate.kt（MybatisSqlTemplateContextType
     * 是其调用方）。这里转发，方便按本类名检索的调用方使用；权威实现见 {@link XmlSynHiGate}。
     */
    public static boolean isStatementHostRootName(String rootTagName) {
        return XmlSynHiGate.isStatementHostRootName(rootTagName);
    }

    public static boolean isIbatisSqlMapRoot(XmlTag tag) {
        return XmlSynHiGate.isIbatisSqlMapRoot(tag);
    }

    private static final Set<String> STATEMENT_TAGS = Set.of("select", "insert", "update", "delete", "sql");

    private static final int MAX_ANCESTOR_DEPTH = 24;
}
