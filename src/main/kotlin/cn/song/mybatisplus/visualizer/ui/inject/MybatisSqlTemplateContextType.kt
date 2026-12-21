package cn.song.mybatisplus.visualizer.ui.inject

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType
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
     */
    override fun isInContext(context: TemplateActionContext): Boolean {
        val file: PsiFile = context.file
        val offset = context.startOffset
        val xmlFile = file as? XmlFile ?: return false
        // T-Ibatis2Support 券 D：语句宿主根放宽到 iBatis `sqlMap`（同一个廉价判据）。
        // 语义留存（如实登记）：`cd`（CDATA 包裹）是 ORM 中立形态；`co`（foreach 骨架）是 **MyBatis**
        // 形态，iBatis 对应物是 `<iterate>`——本券**不**新增 iBatis 模板（新增模板须动
        // `resources/templates/**` 与模板名单守卫，且属「做错比不做差」面），故 iBatis 文件里
        // `co` 仍是 MyBatis foreach 骨架（用户主动敲缩写才会展开，非自动行为）。
        if (!XmlSynHiGate.isStatementHostRootName(xmlFile.rootTag?.name)) return false
        val safeOffset = offset.coerceIn(0, maxOf(0, file.textLength - 1))
        val element = file.findElementAt(safeOffset) ?: return false
        var tag: XmlTag? = PsiTreeUtil.getParentOfType(element, XmlTag::class.java, false)
        var depth = 0
        while (tag != null && depth++ < MAX_ANCESTOR_DEPTH) {
            if (tag.name in STATEMENT_TAGS) return true
            tag = tag.parentTag
        }
        return false
    }

    companion object {
        /** 上下文 id（模板 XML 的 `<option name>` 必须与之一致）。 */
        const val ID = "MYBATIS_SQL"
        private val STATEMENT_TAGS = setOf("select", "insert", "update", "delete", "sql")
        private const val MAX_ANCESTOR_DEPTH = 24
    }
}
