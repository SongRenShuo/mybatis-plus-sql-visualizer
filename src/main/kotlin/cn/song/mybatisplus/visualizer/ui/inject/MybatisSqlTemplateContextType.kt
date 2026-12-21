package cn.song.mybatisplus.visualizer.ui.inject

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag

/**
 * T-XmlGap W6：live template 的**自定义上下文**——只在语句宿主的语句标签内可用
 * （MyBatis `mapper` / iBatis `sqlMap`，T-Ibatis2Support 券 D 放宽根守卫）。
 *
 * 与竞品的取舍：竞品有 6 个模板集，其中 `table`/`sql`/`ignore` 三个是它的**引导注释体系**（用户手写
 * `<!--@Table-->`/`<!--@sql-->` 喂平台注入）；我方不做校验器、不需要这套注释依赖，**不照搬**
 * （内部调研报告 §2.5 已留痕）。本类只服务两个与注释体系无关的纯骨架模板：`cd`（CDATA 包裹）、
 * `co`（foreach 骨架）。
 *
 * 模板文件在 `resources/templates/mybatis-sql.xml`（平台自动扫描插件 `templates/` 目录），
 * 其中 `<context><option name="MYBATIS_SQL" .../></context>` 的 name 必须等于本类的 [ID]。
 *
 * T-UsageViolations P6：改用**单参**构造 `TemplateContextType(presentableName)`——双参
 * `TemplateContextType(String id, String presentableName)` 在 243/263 均标 `@Deprecated`，平台
 * javadoc 逐字为「Set contextId in plugin.xml instead」（单参构造无 Deprecated 注解，javap 实证）。
 * context id 因此改由 `plugin.xml` 的 `<liveTemplateContext contextId="MYBATIS_SQL" …/>` 声明：
 * 平台 `LiveTemplateContextBean.createInstance` 字节码实证（243/263 同）——实例化后若
 * `myContextId == null`，就把 bean 的 `contextId` 回填进 `TemplateContextType.myContextId`，
 * 并按 `baseContextId`（缺省 `OTHER`）建 base 懒加载，故 [getContextId] 仍返回 `MYBATIS_SQL`。
 * [ID] 常量保留（模板 XML 与测试都在用），两处必须一致——`XmlGapEditingAssistTest` 有对齐断言。
 */
class MybatisSqlTemplateContextType : TemplateContextType("MyBatis SQL") {

    /**
     * T-UsageViolations P4b：改用 `isInContext(TemplateActionContext)`。
     * 旧重载 `isInContext(PsiFile, int)` 在 243/263 均标 `@Deprecated`（平台改由动作上下文传
     * 文件 + 选区起止），新重载两版本都在；判定体原样平移，偏移取 `startOffset`（展开点与旧
     * `offset` 同源；surrounding 形态下选区起点即原语义的落点）。
     *
     * T-263RuntimeGaps A：**入参可能是注入片段文件，不是宿主 XmlFile**。Ctrl+J 走
     * `BaseCodeInsightAction.getEditor` → `getInjectedEditor`（`InjectedLanguageEditorUtil
     * .getEditorForInjectedLanguageNoCommit`）→ 编辑器被换成 `EditorWindow`，随后
     * `CodeInsightAction.actionPerformedImpl` 的 `PsiUtilBase.getPsiFileInEditor(editor, project)`
     * 取到的就是**注入片段**（本仓的 `SqlMapperParserDefinition$SqlMapperFile`，语言 `MpSqlMapper`），
     * 再 `TemplateActionContext.expanding(file, editor)` 一路传到本方法。此时
     * `file as? XmlFile` 恒 null ⇒ 上下文恒 false ⇒ 模板静默不生效（不报错，只是 Ctrl+J 里没有
     * `cd`/`co`，设置页仍显示「适用于 MyBatis SQL」）。
     *
     * 243/263 该链路字节码完全同形（`ListTemplatesHandler` / `BaseCodeInsightAction.getInjectedEditor`
     * / `CodeInsightAction.actionPerformedImpl` 三处逐条对照过，仅类宿主 jar 搬家），故这条**不是**
     * 263 独有——只要光标落在本仓注入区间内，任何版本传给本方法的都是注入片段。单测
     * `testW6_模板上下文_注入片段入参_仍为真` 在 243 夹具里已复现该形态（读数：`context.file` =
     * `SqlMapperParserDefinition$SqlMapperFile`，`language=MpSqlMapper`，`isInjectedFragment=true`，
     * 修复前判定 false）。
     *
     * 修法：注入片段一律先取宿主——`InjectedLanguageManager.getTopLevelFile` 给宿主 `XmlFile`，
     * `injectedToHost` 把片段坐标映射回宿主坐标（注入片段坐标与宿主坐标不同，直接拿片段的
     * offset 去宿主文件找元素会落到错的标签上）。两个 API 在 243/263 均非 deprecated（javap
     * 实证 `Deprecated: false`）。
     */
    override fun isInContext(context: TemplateActionContext): Boolean {
        // 注入片段 ⇒ 取宿主 XmlFile + 宿主坐标；宿主 XmlFile ⇒ 原样（offset 不动）。
        val (xmlFile, rawOffset) = resolveHost(context.file, context.startOffset) ?: return false
        // T-Ibatis2Support 券 D：语句宿主根放宽到 iBatis `sqlMap`（同一个廉价判据）。
        // 语义留存（如实登记）：`cd`（CDATA 包裹）是 ORM 中立形态；`co`（foreach 骨架）是 **MyBatis**
        // 形态，iBatis 对应物是 `<iterate>`——本券**不**新增 iBatis 模板（新增模板须动
        // `resources/templates/**` 与模板名单守卫，且属「做错比不做差」面），故 iBatis 文件里
        // `co` 仍是 MyBatis foreach 骨架（用户主动敲缩写才会展开，非自动行为）。
        if (!XmlSynHiGate.isStatementHostRootName(xmlFile.rootTag?.name)) return false
        val safeOffset = rawOffset.coerceIn(0, maxOf(0, xmlFile.textLength - 1))
        val element = xmlFile.findElementAt(safeOffset) ?: return false
        var tag: XmlTag? = PsiTreeUtil.getParentOfType(element, XmlTag::class.java, false)
        var depth = 0
        while (tag != null && depth++ < MAX_ANCESTOR_DEPTH) {
            if (tag.name in STATEMENT_TAGS) return true
            tag = tag.parentTag
        }
        return false
    }

    /**
     * 入参归一化：把 `(文件, 片段坐标)` 归一成 `(宿主 XmlFile, 宿主坐标)`。
     *
     * - 已是 `XmlFile`（宿主形态，或普通 XML 文件）→ 原样返回；
     * - 注入片段 → `InjectedLanguageManager.getTopLevelFile` 取宿主、`injectedToHost` 映射坐标；
     *   宿主仍不是 `XmlFile`（例如注入到别的语言里）或映射失败 → null（= 不在上下文，保守方向）；
     * - 别的语言文件（非 XML 宿主）→ null。
     *
     * `InjectedLanguageManager` 从 `file.project` 取（`context.editor` 在 surrounding 形态下可能为
     * null，`file.project` 恒有）。
     */
    private fun resolveHost(file: PsiFile, offset: Int): Pair<XmlFile, Int>? {
        (file as? XmlFile)?.let { return it to offset }
        val project = file.project
        // 非注入片段且非 XmlFile（纯文本、Java、…）⇒ 不在本上下文。
        val manager = InjectedLanguageManager.getInstance(project)
        if (!manager.isInjectedFragment(file)) return null
        val hostFile = manager.getTopLevelFile(file) as? XmlFile ?: return null
        // 片段坐标 → 宿主坐标；片段文件被并发失效（注入重算）时映射会抛，按「不在上下文」处理。
        val hostOffset = runCatching { manager.injectedToHost(file, offset) }.getOrNull() ?: return null
        return hostFile to hostOffset
    }

    companion object {
        /** 上下文 id（模板 XML 的 `<option name>` 必须与之一致）。 */
        const val ID = "MYBATIS_SQL"
        private val STATEMENT_TAGS = setOf("select", "insert", "update", "delete", "sql")
        private const val MAX_ANCESTOR_DEPTH = 24
    }
}
