package cn.song.mybatisplus.visualizer.ui.inject

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlText
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-XmlGap W6 编辑辅助三件：编辑脏区放大、`#{}`/`${}` 成对删、live template 上下文。
 *
 * 说明：live template 的**模板文件本体**（`resources/templates/mybatis-sql.xml` + `defaultLiveTemplates`
 * EP）无法在单测里断言「敲缩写会展开」——平台模板引擎只在真实编辑器里工作；本类改为断言
 * **上下文判据**（`isInContext`）与**模板文件在场且 context id 对齐**（防「模板不生效」的静默形态）。
 */
class XmlGapEditingAssistTest : BasePlatformTestCase() {

    private val mapper = """<mapper namespace="n">
  <select id="a">SELECT #{id} FROM t</select>
  <resultMap id="rm" type="java.lang.String"/>
</mapper>"""

    // ------------------------------------------------------------------
    // 编辑脏区放大
    // ------------------------------------------------------------------

    @Test
    fun testW6_脏区_语句内文本_放大到所属语句标签() {
        myFixture.configureByText("mapper.xml", mapper)
        val text = PsiTreeUtil.collectElementsOfType(myFixture.file, XmlText::class.java)
            .first { it.text.contains("SELECT") }
        val scope = SqlMapperChangeLocalityDetector().getChangeHighlightingDirtyScopeFor(text)
        assertNotNull("语句内编辑须放大脏区", scope)
        assertEquals("脏区收窄到所属语句标签", "select", (scope as XmlTag).name)
    }

    @Test
    fun testW6_脏区_非mapper文件_不介入() {
        myFixture.configureByText(
            "other.xml",
            """<configuration><settings><setting name="a" value="b"/></settings></configuration>""",
        )
        val text = PsiTreeUtil.collectElementsOfType(myFixture.file, XmlText::class.java).firstOrNull()
        if (text != null) {
            assertNull("非 mapper 文件不放大脏区（交回平台默认语义）", SqlMapperChangeLocalityDetector().getChangeHighlightingDirtyScopeFor(text))
        }
    }

    // ------------------------------------------------------------------
    // `#{}` / `${}` 成对删
    // ------------------------------------------------------------------

    /** 光标在 `#{}` 中间按退格 → `#{}` 整段删除（而非只剩 `#}`）。 */
    /**
     * 成对删用例的驱动形态：**直调处理器**。
     *
     * 为什么不走 `myFixture.type('\b')`：测试夹具不加载 `backspaceHandlerDelegate` EP（仓内既有注入器
     * 测试同样手工注册），走 EP 的链路在夹具里恒不触发；且「平台先删 `{`、本类再补删」是两段，
     * 夹具里复现整链无谓。这里直接把夹具置成**平台已删掉 `{` 之后**的状态再直调 `charDeleted`，
     * 钉住本类逻辑本身（EP 接线由类尾 plugin.xml 守卫钉）。
     */
    private fun driveAfterBraceDeleted(c: Char = '{'): String {
        SqlMapperBackspaceHandler().charDeleted(c, myFixture.file, myFixture.editor)
        return myFixture.editor.document.text
    }

    /** 平台删掉 `#{` 的 `{` 后（残留 `#` + `}`）→ 本类补删两个字符，`#{}` 整段消失。 */
    @Test
    fun testW6_成对删_井号参数() {
        myFixture.configureByText(
            "mapper.xml",
            """<mapper namespace="n"><select id="a">SELECT #<caret>} FROM t</select></mapper>""",
        )
        val text = driveAfterBraceDeleted()
        assertFalse("`#{}` 应整段删除（不留 `#}`）", text.contains("#}"))
        assertTrue("其余文本不受影响", text.contains("SELECT  FROM t"))
    }

    /** `${}` 同形：平台删掉 `{` 后残留 `$` + `}` → 本类补删。 */
    @Test
    fun testW6_成对删_美元参数() {
        myFixture.configureByText(
            "mapper.xml",
            """<mapper namespace="n"><select id="a">SELECT ${'$'}<caret>} FROM t</select></mapper>""",
        )
        val text = driveAfterBraceDeleted()
        assertFalse("`\${}` 应整段删除（不留 `\$}`）", text.contains("\$}"))
        assertTrue("其余文本不受影响", text.contains("SELECT  FROM t"))
    }

    /** 非配对形态（左邻不是 `#`/`$`）→ 零介入，平台已删的 `{` 之外一个字符都不动。 */
    @Test
    fun testW6_成对删_非配对形态_零介入() {
        myFixture.configureByText(
            "mapper.xml",
            """<mapper namespace="n"><select id="a">SELECT a<caret>b FROM t</select></mapper>""",
        )
        val text = driveAfterBraceDeleted()
        assertEquals("非配对形态：零介入（文本原样）", myFixture.file.text, text)
    }

    /** 非 mapper 文件 → 零介入（不在本插件作用域）。 */
    @Test
    fun testW6_成对删_非mapper文件_零介入() {
        myFixture.configureByText(
            "other.xml",
            """<configuration><properties>#<caret>}</properties></configuration>""",
        )
        val text = driveAfterBraceDeleted()
        assertTrue("非 mapper 文件不介入：`#}` 保留", text.contains("#}"))
    }

    /** 右邻不是 `}`（如 `#{id}` 里删掉 `{`）→ 不误删，交给用户继续输入。 */
    @Test
    fun testW6_成对删_右邻非花括号_零介入() {
        myFixture.configureByText(
            "mapper.xml",
            """<mapper namespace="n"><select id="a">SELECT #<caret>id} FROM t</select></mapper>""",
        )
        val text = driveAfterBraceDeleted()
        assertTrue("右邻非 `}`：不补删（`#id}` 原样）", text.contains("#id}"))
    }

    // ------------------------------------------------------------------
    // live template 上下文
    // ------------------------------------------------------------------

    @Test
    fun testW6_模板上下文_语句内为真_根下为假() {
        myFixture.configureByText("mapper.xml", mapper)
        val ctx = MybatisSqlTemplateContextType()
        val file = myFixture.file
        val selectText = PsiTreeUtil.collectElementsOfType(file, XmlText::class.java)
            .first { it.text.contains("SELECT") }
        // T-UsageViolations P4b：`isInContext(PsiFile, int)` 已废弃（平台基类现在直接抛异常），
        // 改用 `TemplateActionContext.expanding(file, offset)`（等价入口）。
        assertTrue(
            "语句文本内 → 上下文为真",
            ctx.isInContext(TemplateActionContext.expanding(file, selectText.textRange.startOffset + 2)),
        )
        val rootTag = (file as XmlFile).rootTag!!
        assertFalse(
            "根标签标记区（非语句内）→ 上下文为假",
            ctx.isInContext(TemplateActionContext.expanding(file, rootTag.textRange.startOffset + 1)),
        )
    }

    @Test
    fun testW6_模板上下文_非mapper文件为假() {
        myFixture.configureByText("other.xml", """<configuration><settings/></configuration>""")
        val ctx = MybatisSqlTemplateContextType()
        assertFalse(
            "非 mapper 文件 → 上下文为假",
            ctx.isInContext(TemplateActionContext.expanding(myFixture.file, 20)),
        )
    }

    // ------------------------------------------------------------------
    // T-263RuntimeGaps A：**注入片段文件**入参形态（263 不命中的根因形态）
    // ------------------------------------------------------------------

    /**
     * 263 运行期根因的同形复现：**Ctrl+J 传给 `isInContext` 的 `context.file` 是注入片段**
     * （`SqlMapperParserDefinition$SqlMapperFile`，语言 `MpSqlMapper`），不是宿主 `XmlFile`。
     *
     * 链路（243/263 字节码实证，两版一致）：
     * `ListTemplatesHandler.invoke(project, editor, file)` →
     * `TemplateActionContext.expanding(file, editor)` → `TemplateManagerImpl
     * .listApplicableTemplateWithInsertingDummyIdentifier` → `listApplicableTemplates(…)` →
     * `getApplicableContextTypes` → 各 `TemplateContextType.isInContext`。
     * 其中 `file` 来自 `CodeInsightAction.actionPerformedImpl` 的
     * `PsiUtilBase.getPsiFileInEditor(editor, project)`，而 `editor` 已被
     * `BaseCodeInsightAction.getEditor` 换成 `getInjectedEditor(...)` 的 `EditorWindow`
     * （`InjectedLanguageEditorUtil.getEditorForInjectedLanguageNoCommit`）⇒ 光标落在注入区间内时，
     * 取到的文件就是**注入片段**。
     *
     * 本用例钉住两点：
     *  1. 注入片段入参下判定为真（否则 Ctrl+J 里没有 `cd`/`co`——正是 263 的现象）；
     *  2. 同一处用**宿主文件 + 宿主坐标**调用也为真（243 旧形态，不能回归）。
     *
     * 复现方式：夹具里先注册本仓注入器（`SqlMapperInjector`）并关掉外来注入让位探针，让语句文本
     * 真的被注入成 `MpSqlMapper`；再用 `findInjectedElementAt` 取注入片段（= 平台在注入区间内
     * 选给动作的那个文件）。
     */
    fun testW6_模板上下文_注入片段入参_仍为真() {
        withInjectionEnabled {
            myFixture.configureByText("mapper.xml", mapper)
            val hostFile = myFixture.file as XmlFile
            val selectText = PsiTreeUtil.collectElementsOfType(hostFile, XmlText::class.java)
                .first { it.text.contains("SELECT") }
            val hostOffset = selectText.textRange.startOffset + 2

            val ilm = InjectedLanguageManager.getInstance(project)
            val injectedElement = ilm.findInjectedElementAt(hostFile, hostOffset)
            assertNotNull("语句文本须被注入（SqlMapperInjector 在位）", injectedElement)
            val injectedFile = injectedElement!!.containingFile
            assertTrue("前置读数：注入片段文件不是 XmlFile（263 形态）", injectedFile !is XmlFile)
            assertTrue(
                "前置读数：注入片段确是被注入的（InjectedLanguageManager.isInjectedFragment）",
                ilm.isInjectedFragment(injectedFile),
            )
            assertEquals(
                "前置读数：注入语言是 MpSqlMapper",
                SqlMapperLanguage.INSTANCE.id,
                injectedFile.language.id,
            )
            // 片段坐标：注入片段文本是「语句文本去首尾空白」，故 `SELECT` 的起点在片段里另有其值。
            val fragmentOffset = injectedFile.text.indexOf("LECT")
            assertTrue("前置读数：注入片段文本含 SELECT", fragmentOffset > 0)

            val ctx = MybatisSqlTemplateContextType()
            assertTrue(
                "注入片段入参 → 上下文为真（263 根因形态；修复前此断言为 false）",
                ctx.isInContext(TemplateActionContext.expanding(injectedFile, fragmentOffset)),
            )
            assertTrue(
                "宿主文件入参 → 上下文为真（243 形态，不得回归）",
                ctx.isInContext(TemplateActionContext.expanding(hostFile, hostOffset)),
            )
        }
    }

    /**
     * 注入片段入参的**坐标映射**必须真的生效：宿主坐标与片段坐标不同，若只换宿主文件不映射
     * offset，`findElementAt` 会落到宿主上另一个元素（这里刻意把语句文本做成长缩进，让两者差距
     * 足够大：只换文件不映射会落到根标记区 ⇒ 假）。
     */
    fun testW6_模板上下文_注入片段offset须映射回宿主() {
        withInjectionEnabled {
            val xml = """<mapper namespace="n">
  <select id="a">
        SELECT #{id} FROM t
  </select>
</mapper>"""
            myFixture.configureByText("mapper.xml", xml)
            val hostFile = myFixture.file as XmlFile
            val selectText = PsiTreeUtil.collectElementsOfType(hostFile, XmlText::class.java)
                .first { it.text.contains("SELECT") }
            // 注入区间是**去了首尾空白**的（SqlMapperInjector.trimRange），故取 `SELECT` 内的坐标，
            // 不能直接拿文本节点起点加常数（那会落在前导空白里、取不到注入片段）。
            val hostOffset = selectText.textRange.startOffset + selectText.text.indexOf("SELECT") + 3

            val ilm = InjectedLanguageManager.getInstance(project)
            val injectedFile = ilm.findInjectedElementAt(hostFile, hostOffset)!!.containingFile
            assertTrue("前置读数：注入片段不是 XmlFile", injectedFile !is XmlFile)
            val fragmentOffset = 3
            val mappedHost = ilm.injectedToHost(injectedFile, fragmentOffset)
            assertTrue(
                "前置读数：片段坐标 $fragmentOffset 映回宿主 $mappedHost（宿主文本起点 " +
                    "${selectText.textRange.startOffset}）——两者不同说明映射确实必要",
                mappedHost != selectText.textRange.startOffset,
            )

            val ctx = MybatisSqlTemplateContextType()
            assertTrue(
                "片段坐标经 injectedToHost 映射后落在语句标签内 → 上下文为真",
                ctx.isInContext(TemplateActionContext.expanding(injectedFile, fragmentOffset)),
            )
        }
    }

    /**
     * 反向：注入片段入参**不是**一律为真——落在语句标签之外的注入片段仍须为假。
     *
     * 构造：mapper 根下、语句标签外的**文本节点**也被注入（`allowStatementText` 的
     * `inMapperFile` 只看根，不看语句），其祖先链里没有语句标签 ⇒ 假。修复前该形态恒假、
     * 修复后也必须假（防「注入片段入参一律 true」的过宽实现）。
     */
    fun testW6_模板上下文_注入片段在语句外_仍为假() {
        withInjectionEnabled {
            val xml = """<mapper namespace="n">
  stray_text_outside_statement
  <select id="a">SELECT 1</select>
</mapper>"""
            myFixture.configureByText("mapper.xml", xml)
            val hostFile = myFixture.file as XmlFile
            val stray = PsiTreeUtil.collectElementsOfType(hostFile, XmlText::class.java)
                .first { it.text.contains("stray") }

            val ilm = InjectedLanguageManager.getInstance(project)
            val strayOffset = stray.textRange.startOffset + 4
            val injectedFile = ilm.findInjectedElementAt(hostFile, strayOffset)?.containingFile
            assertNotNull("语句外文本节点也须被注入（本用例的前置）", injectedFile)
            assertTrue("前置读数：注入片段不是 XmlFile", injectedFile!! !is XmlFile)

            val ctx = MybatisSqlTemplateContextType()
            assertTrue(
                "前置读数：宿主坐标下该处为假",
                !ctx.isInContext(TemplateActionContext.expanding(hostFile, strayOffset)),
            )
            assertTrue(
                "注入片段入参 + 祖先链无语句标签 → 仍为假（不放宽语义）",
                !ctx.isInContext(TemplateActionContext.expanding(injectedFile, 4)),
            )
        }
    }

    /** 注入在本仓的落地前提：注册注入器 + 关掉外来注入让位探针（D68 测试缝），用完还原。 */
    private fun withInjectionEnabled(body: () -> Unit) {
        val savedProbe = XmlSynHiGate.foreignInjectionProbe
        XmlSynHiGate.foreignInjectionProbe = { _, _ -> false }
        try {
            InjectedLanguageManager.getInstance(project)
                .registerMultiHostInjector(SqlMapperInjector(), testRootDisposable)
            body()
        } finally {
            XmlSynHiGate.foreignInjectionProbe = savedProbe
        }
    }

    /** 模板文件在场 + context id 与上下文类常量对齐（防「模板静默不生效」）。 */
    @Test
    fun testW6_模板文件在场且上下文id对齐() {
        val stream = javaClass.classLoader.getResourceAsStream("templates/mybatis-sql.xml")
        assertNotNull("模板文件须随资源打包（resources/templates/mybatis-sql.xml）", stream)
        val xml = stream!!.readBytes().toString(Charsets.UTF_8)
        assertTrue("模板组在场", xml.contains("<templateSet"))
        assertTrue("cd 模板在场", xml.contains("name=\"cd\""))
        assertTrue("co 模板在场", xml.contains("name=\"co\""))
        assertTrue(
            "context option name 须等于 MybatisSqlTemplateContextType.ID",
            xml.contains("name=\"${MybatisSqlTemplateContextType.ID}\""),
        )
        // 只断言模板**名单**（不扫全文——注释里为说明「不做哪三个」会提到竞品的模板名，扫全文会误判）
        val templateNames = Regex("""<template\s+name="([^"]+)"""").findAll(xml)
            .map { it.groupValues[1] }
            .toSet()
        assertEquals("模板集须恰为 cd / co 两个纯骨架（不含竞品引导注释类模板）", setOf("cd", "co"), templateNames)
    }

    /** EP 接线守卫：四个 W6 EP 均在 plugin.xml 声明。 */
    @Test
    fun testW6_pluginXml_四个EP接线在场() {
        val xml = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")!!
            .readBytes().toString(Charsets.UTF_8)
        // 打包期 patchPluginXml 会重排空白（实测 `<defaultLiveTemplates file="…" />` 带空格），
        // 故按空白容忍的正则断言，不写死字面量。
        assertTrue(
            "defaultLiveTemplates 在场",
            Regex("""<defaultLiveTemplates\s+file="/templates/mybatis-sql"\s*/>""").containsMatchIn(xml),
        )
        assertTrue(
            "liveTemplateContext 在场",
            Regex(
                """<liveTemplateContext\s+[^>]*implementation="[^"]*MybatisSqlTemplateContextType"[^>]*/>""",
            ).containsMatchIn(xml),
        )
        assertTrue(
            "daemon.changeLocalityDetector 在场",
            Regex("""<daemon\.changeLocalityDetector\s+implementation="[^"]*SqlMapperChangeLocalityDetector"\s*/>""")
                .containsMatchIn(xml),
        )
        assertTrue(
            "backspaceHandlerDelegate 在场",
            Regex("""<backspaceHandlerDelegate\s+implementation="[^"]*SqlMapperBackspaceHandler"\s*/>""").containsMatchIn(xml),
        )
    }

    /**
     * T-UsageViolations P6：live template 上下文的 context id 现由 EP 属性声明（双参
     * `TemplateContextType(id, name)` 构造在 243/263 均 `@Deprecated`，平台 javadoc 逐字
     * 「Set contextId in plugin.xml instead」）。
     *
     * 平台 `LiveTemplateContextBean.createInstance` 字节码实证：实例化后若 `myContextId == null`
     * 就把 bean 的 `contextId` 回填进 `TemplateContextType.myContextId`。若 EP 上漏写/写错
     * `contextId`，`getContextId()` 就取不到 `MYBATIS_SQL` ⇒ 模板 XML 的
     * `<option name="MYBATIS_SQL">` 匹配不上 ⇒ **模板静默不生效**（不报错，只是敲 `cd` 没反应）。
     * 故此处对齐：EP 的 `contextId` == [MybatisSqlTemplateContextType.ID]（模板 XML 那侧由
     * `testW6_模板文件在场且上下文id对齐` 钉住）。
     */
    fun testW6_pluginXml_liveTemplateContext的contextId与常量对齐() {
        val xml = javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml")!!
            .readBytes().toString(Charsets.UTF_8)
        val block = Regex(
            """<liveTemplateContext\s+[^>]*implementation="[^"]*MybatisSqlTemplateContextType"[^>]*/>""",
        ).find(xml)?.value
        assertNotNull("plugin.xml 须有 liveTemplateContext EP（MybatisSqlTemplateContextType）", block)
        val contextId = Regex("""contextId="([^"]*)"""").find(block!!)?.groupValues?.get(1)
        assertEquals(
            "EP 的 contextId 必须等于 MybatisSqlTemplateContextType.ID（否则模板静默不生效）",
            MybatisSqlTemplateContextType.ID,
            contextId,
        )
    }
}
