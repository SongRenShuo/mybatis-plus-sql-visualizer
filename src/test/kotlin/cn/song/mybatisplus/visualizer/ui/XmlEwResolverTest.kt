package cn.song.mybatisplus.visualizer.ui

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * MP 占位展开端到端测试（T-M26-B，P-立项-03）：mapper XML `${ew.customSqlSegment}` →
 * namespace 关联 Mapper 接口 → ReferencesSearch 找调用 → wrapper 实参展开 → WHERE 片段注入。
 */
class XmlEwResolverTest : BasePlatformTestCase() {

    /** 注入轻量调用查找的预览入口（生产路径在 XmlPreviewService 内部走 ReferencesSearch）。 */
    private fun previewWithFinder(
        xml: String,
        id: String,
        project: com.intellij.openapi.project.Project,
        serviceFile: com.intellij.psi.PsiFile,
    ): cn.song.mybatisplus.visualizer.model.PreviewResult {
        val parsed = cn.song.mybatisplus.visualizer.xml.XmlMapperParser().parse(xml)
        // k2j 适配：XmlMapperModel/XmlStatement 为 record，组件访问带 ()
        val statement = parsed.statements().first { it.id() == id }
        val warnings = mutableListOf<String>()
        // O-77：占位按语句域扫描（statement.rawText），与生产 resolveEwPlaceholders 口径一致
        val placeholders = cn.song.mybatisplus.visualizer.xml.XmlEwExpander.placeholders(statement.rawText() ?: xml)
        val finder: (com.intellij.psi.PsiMethod) -> List<com.intellij.psi.PsiElement> = { method ->
            com.intellij.psi.util.PsiTreeUtil.collectElementsOfType(serviceFile, com.intellij.psi.PsiMethodCallExpression::class.java)
                .filter { it.methodExpression.referenceName == method.name }
        }
        // k2j 适配：resolve 为单例实例方法（finder 经 CallFinder SAM 转换）
        val resolved = XmlEwResolver.INSTANCE.resolve(parsed.namespace(), id, placeholders, project, warnings, finder)
        println("DEBUG-RESOLVED: " + resolved)
        println("DEBUG-WARNINGS: " + warnings)
        val ewBindings = resolved.mapValues { (_, fragments) -> cn.song.mybatisplus.visualizer.xml.MockObject(fragments as Map<String, Any>) }
        // k2j 适配：from 为 Java 全参重载（extraBindings 落第 5 位）
        val model = cn.song.mybatisplus.visualizer.xml.XmlPreviewModel.from(statement, parsed.errors(), emptySet(), emptyMap(), ewBindings, emptyMap())
        return XmlPreviewService.INSTANCE.toResult(model, warnings)
    }

    private val mapperXml = """
        <mapper namespace="com.example.UserMapper">
          <select id="selectList" resultType="map">
            SELECT * FROM t_user ${'$'}{ew.customSqlSegment}
          </select>
        </mapper>
    """.trimIndent()

    fun testEwCustomSqlSegmentExpanded() {
        myFixture.addFileToProject(
            "UserMapper.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.Wrapper;

            public class User {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                java.util.List<Object> selectList(Wrapper ew);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "Service.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

            public class Service {
                public void run(UserMapper mapper) {
                    mapper.selectList(new QueryWrapper<com.example.User>().eq("id", 1L).eq("name", "x"));
                }
            }
            """.trimIndent(),
        )
        // Light 测试注入轻量调用查找（生产走 ReferencesSearch，此处直接扫描调用表达式）
        val serviceFile = myFixture.file
        val result = previewWithFinder(mapperXml, "selectList", project, serviceFile)
        assertTrue("应展开 ew.customSqlSegment：${result.sql}", result.sql.contains("WHERE (id = 1"))
        assertTrue("不应有占位求值为空提示：${result.warning}", result.warning?.contains("求值为空") != true)
        assertEquals("SELECT * FROM t_user WHERE (id = 1 AND name = 'x')", result.sql.replace(Regex("\\s+"), " ").trim())
    }

    fun testEwNoCallDegradesWithWarning() {
        // 接口存在但无调用处 → 降级提示（占位保持空）
        myFixture.addFileToProject(
            "UserMapper.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.Wrapper;

            public interface UserMapper {
                java.util.List<Object> selectList(Wrapper ew);
            }
            """.trimIndent(),
        )
        myFixture.configureByText("Unrelated.java", "public class Unrelated { int x = 1; }")
        val result = XmlPreviewService.INSTANCE.preview(mapperXml, "selectList", project)
        assertTrue("应提示未找到调用：${result.warning}", result.warning?.contains("未找到") == true)
        // T-MbgExamplePreview R1：预览链占位模式——未展开的 ew 段以 {{表达式}} 显式可见
        assertEquals("SELECT * FROM t_user {{ew.customSqlSegment}}", result.sql.replace(Regex("\\s+"), " ").trim())
    }

    fun testEwNoNamespaceDegrades() {
        val noNsXml = """
            <mapper>
              <select id="selectList">SELECT * FROM t WHERE ${'$'}{ew.customSqlSegment}</select>
            </mapper>
        """.trimIndent()
        val result = XmlPreviewService.INSTANCE.preview(noNsXml, "selectList", project)
        assertTrue("应提示缺 namespace：${result.warning}", result.warning?.contains("namespace") == true)
    }

    fun testEwWithoutProjectKeepsOldBehavior() {
        // 无 project（纯文本）→ 不展开：产物里以占位标出缺段。
        // T-MbgExamplePreview R6：preview() 的 warning 只留解析期/静态告警，渲染期提示由面板按
        // 本轮勾选重渲染后经 xmlErrors 显示——故此处改断言产物形态。
        val result = XmlPreviewService.INSTANCE.preview(mapperXml, "selectList", null)
        assertEquals(
            "SELECT * FROM t_user {{ew.customSqlSegment}}",
            result.sql.replace(Regex("\\s+"), " ").trim(),
        )
    }

    // O-77 T-EwStatementScope：同文件他语句的 ew 占位不再记账到本语句——
    // 普通语句预览不得误报「无 Wrapper 参数（ew）」（修复前全文扫描把他语句占位算到本语句头上）
    fun testCrossStatementEwPlaceholderNotAttributedToPlainStatement() {
        myFixture.addFileToProject(
            "UserMapper.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.Wrapper;

            public class User {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                java.util.List<Object> selectByWrapper(Wrapper ew);
                java.util.List<Object> selectByCondition(String orderNo);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "Service.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

            public class Service {
                public void run(UserMapper mapper) {
                    mapper.selectByWrapper(new QueryWrapper<com.example.User>().eq("id", 1L));
                }
            }
            """.trimIndent(),
        )
        val xml = """
            <mapper namespace="com.example.UserMapper">
              <select id="selectByWrapper" resultType="map">
                SELECT * FROM t_user ${'$'}{ew.customSqlSegment}
              </select>
              <select id="selectByCondition" resultType="map">
                SELECT * FROM t_user WHERE id = #{id}
              </select>
            </mapper>
        """.trimIndent()
        val plain = XmlPreviewService.INSTANCE.preview(xml, "selectByCondition", project)
        assertNull("普通语句不应有 ew 警示：${plain.warning}", plain.warning)
        assertEquals("SELECT * FROM t_user WHERE id = ?", plain.sql.replace(Regex("\\s+"), " ").trim())
        // Light 夹具 ReferencesSearch 搜不到调用（既有 testEwCustomSqlSegmentExpanded 同因走注入 finder），
        // 展开能力断言走 previewWithFinder——helper 已按语句域扫占位，与生产口径一致
        val withEw = previewWithFinder(xml, "selectByWrapper", project, myFixture.file)
        assertTrue(
            "带 ew 语句应照旧展开：sql=${withEw.sql} warning=${withEw.warning}",
            withEw.sql.contains("WHERE (id = 1"),
        )
    }

    // O-77：不同变量名占位按语句各自解析（守卫：语句域扫描不得破坏多 wrapper 变量场景）
    fun testDifferentWrapperVariablesResolvedPerStatement() {
        myFixture.addFileToProject(
            "UserMapper.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.Wrapper;

            public class User {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                java.util.List<Object> selectByEw(Wrapper ew);
                java.util.List<Object> selectByEw2(Wrapper ew2);
            }
            """.trimIndent(),
        )
        myFixture.configureByText(
            "Service.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

            public class Service {
                public void run(UserMapper mapper) {
                    mapper.selectByEw(new QueryWrapper<com.example.User>().eq("id", 1L));
                    mapper.selectByEw2(new QueryWrapper<com.example.User>().eq("name", "x"));
                }
            }
            """.trimIndent(),
        )
        val xml = """
            <mapper namespace="com.example.UserMapper">
              <select id="selectByEw" resultType="map">
                SELECT * FROM t_user ${'$'}{ew.customSqlSegment}
              </select>
              <select id="selectByEw2" resultType="map">
                SELECT * FROM t_user ${'$'}{ew2.customSqlSegment}
              </select>
            </mapper>
        """.trimIndent()
        val byEw = previewWithFinder(xml, "selectByEw", project, myFixture.file)
        assertTrue(
            "ew 语句应按本语句调用处展开：sql=${byEw.sql} warning=${byEw.warning}",
            byEw.sql.contains("WHERE (id = 1"),
        )
        val byEw2 = previewWithFinder(xml, "selectByEw2", project, myFixture.file)
        assertTrue(
            "ew2 语句应按本语句调用处展开：sql=${byEw2.sql} warning=${byEw2.warning}",
            byEw2.sql.contains("WHERE (name = 'x'"),
        )
        assertTrue("不应有跨语句误报：${byEw.warning}", byEw.warning?.contains("无 Wrapper 参数") != true)
        assertTrue("不应有跨语句误报：${byEw2.warning}", byEw2.warning?.contains("无 Wrapper 参数") != true)
    }

    // ------------------------------------------------------------------
    // D329 W1/W2：降级文案的两档必须可区分（索引未就绪 ≠ 真的没有调用处）
    //
    // 背景：D328 把 dumb 判据提到所有 PSI 解析之前，XML 链在索引构建期的横幅从
    // 「未找到 Mapper 方法 … 的调用」变成「索引未就绪（dumb 模式）… 索引就绪后重试或点「刷新」」。
    // 行为没错、文案从假归因换成真话（调用处明明存在，只是索引还没建好），但此前**没有任何用例**
    // 把 project 置成 dumb 去跑 XML 链——谁为「XML 链逐字不变」把判据挪回 `callFinder` 内部
    // （`02a236a79:48-58` 的 `emptyList()` 静默降级），假归因就会悄悄种回来且无人察觉。
    // ------------------------------------------------------------------

    /** W1/W2 共用夹具：Mapper 接口在位（XML 链能定位到方法），有没有调用处由各用例自己决定。 */
    private fun addUserMapperOnly() {
        myFixture.addFileToProject(
            "UserMapper.java",
            """
            package com.example;
            import com.baomidou.mybatisplus.core.conditions.Wrapper;

            public interface UserMapper {
                java.util.List<Object> selectList(Wrapper ew);
            }
            """.trimIndent(),
        )
    }

    /**
     * **W1**：dumb 态 → 横幅恰 1 条，含「索引未就绪」+「刷新」，**不含**「未找到」。
     *
     * **入口口径偏离（实测所迫，如实登记）**：计划 §4.1 W1 写的是 `resolve(...)`，但 XML 链在 dumb 态
     * **到不了**这条判据——`resolve` 首段 `JavaPsiFacade.findClass`（`XmlEwResolver.kt:85`）走
     * `JavaFullClassNameIndex`（stub 索引），dumb 期直接抛 `IndexNotReadyException`（本用例首版两种写法
     * 实测同一条栈：`FileBasedIndexImpl.handleDumbMode` → `JavaFileManagerImpl.findClass` →
     * `XmlEwResolver.resolve:85`；进 dumb 前先在 smart 态预热同一个类也无效）。生产侧同形：
     * `SqlPreviewService.previewAsync:2559` 捕获该异常后 `runWhenSmart` 重试一次。
     *
     * 故本用例打在 [XmlEwResolver.resolveForMethod]——`resolve` 定位到方法之后**唯一**的下游（注解链也
     * 走它），`callFinder` 留 null 以走生产判据；方法定位照 XML 链自己的两步（`findClass` →
     * `findMethodsByName`）在进 dumb 前取好（同 E7 先例：dumb 期 PSI 解析会抛）。
     * 守卫强度不变：W3 探针把判据挪回 `callFinder` 内部后，dumb 期这里既拿不到「索引未就绪」文案，
     * 还会在 `findWrapperParam` 解析形参类型时抛 `IndexNotReadyException` ⇒ 本用例红。
     *
     * dumb 模拟照 [AnnotationEwTemplatePreviewTest.testE7DumbModeSaysIndexNotReady] 的先例
     * （`DumbModeTestUtils.startEternalDumbModeTask` / `endEternalDumbModeTaskAndWaitForSmartMode`）。
     */
    fun testW1DumbModeXmlChainSaysIndexNotReady() {
        addUserMapperOnly()
        myFixture.configureByText("Unrelated.java", "public class Unrelated { int x = 1; }")
        // 占位（纯文本解析）与方法定位（索引查询）都必须在进 dumb 之前做完
        val parsed = cn.song.mybatisplus.visualizer.xml.XmlMapperParser().parse(mapperXml)
        // k2j 适配：XmlMapperModel/XmlStatement 为 record，组件访问带 ()
        val statement = parsed.statements().first { it.id() == "selectList" }
        val placeholders =
            cn.song.mybatisplus.visualizer.xml.XmlEwExpander.placeholders(statement.rawText() ?: mapperXml)
        val mapperClass = com.intellij.psi.JavaPsiFacade.getInstance(project)
            .findClass(parsed.namespace()!!, com.intellij.psi.search.GlobalSearchScope.allScope(project))
        assertNotNull("夹具前置：Mapper 接口必须可解析", mapperClass)
        val method = mapperClass!!.findMethodsByName(statement.id(), false).first()

        val token = com.intellij.testFramework.DumbModeTestUtils.startEternalDumbModeTask(project)
        try {
            assertTrue(
                "前置条件：必须真的进了 dumb 模式",
                com.intellij.openapi.project.DumbService.isDumb(project),
            )
            val warnings = mutableListOf<String>()
            // k2j 适配：resolveForMethod 无 callFinder 默认参重载——显式传 null 走生产判据
            val resolution = XmlEwResolver.resolveForMethod(method, placeholders, project, warnings, null)
            println("DEBUG-W1-RESOLUTION: $resolution")
            println("DEBUG-W1-WARNINGS: $warnings")
            assertTrue(
                "dumb 期必须给出带原因的 NotFound：$resolution",
                resolution is XmlEwResolver.EwResolution.NotFound,
            )
            assertEquals("dumb 期横幅恰 1 条：$warnings", 1, warnings.size)
            val banner = warnings.single()
            assertEquals(
                "横幅就是 reason 本身（warnings 是唯一事实源）：$banner",
                // k2j 适配：NotFound 为 record，reason 访问器带 ()
                (resolution as XmlEwResolver.EwResolution.NotFound).reason(),
                banner,
            )
            assertTrue("必须说「索引未就绪」：$banner", banner.contains("索引未就绪"))
            assertTrue("必须给出恢复动作（重试或点「刷新」）：$banner", banner.contains("刷新"))
            assertFalse("不得把索引未就绪说成「未找到」：$banner", banner.contains("未找到"))
        } finally {
            com.intellij.testFramework.DumbModeTestUtils
                .endEternalDumbModeTaskAndWaitForSmartMode(project, token)
        }
    }

    /**
     * **W2**（比 W1 更重要）：XML 链 + smart 态 + **真的没有调用处** → 仍说「未找到 Mapper 方法 … 的调用」。
     *
     * 与 W1 成对，钉的是**两档没被合并**：只钉 W1 的话，把两句话都写成「索引未就绪」也能绿。
     * 这里 smart 态走生产链（`XmlPreviewService.preview`），Light 夹具 `ReferencesSearch` 搜不到
     * 调用（与 `testEwNoCallDegradesWithWarning` 同因），于是落到「真的没有」那一档。
     */
    fun testW2SmartModeNoCallSiteStillSaysNotFound() {
        addUserMapperOnly()
        myFixture.configureByText("Unrelated.java", "public class Unrelated { int x = 1; }")
        // k2j 适配：preview 为单例实例方法
        val result = XmlPreviewService.INSTANCE.preview(mapperXml, "selectList", project)
        println("DEBUG-W2-SQL: ${result.sql}")
        println("DEBUG-W2-WARNING: ${result.warning}")
        val banner = result.warning.orEmpty()
        assertTrue(
            "真的没有调用处必须说「未找到 Mapper 方法 selectList 的调用」：$banner",
            banner.contains("未找到 Mapper 方法 selectList 的调用"),
        )
        assertFalse("两档不得合并——真没有调用处时不许说索引问题：$banner", banner.contains("索引未就绪"))
        // 未展开时仍是占位形态（D328 前一致）
        assertEquals(
            "SELECT * FROM t_user {{ew.customSqlSegment}}",
            result.sql.replace(Regex("\\s+"), " ").trim(),
        )
    }

    /**
     * 需求池补充（2026-12-10）`@Param(LocalConstants.WRAPPER)`：XML 链的形参名同样要常量求值。
     *
     * 旧实现取 `findAttributeValue(null).text.trim('"')`，得到 `"Constants.WRAPPER"`，
     * 与占位变量 `ew` 永远对不上 ⇒ XML 侧 ew 片段解析不到 wrapper。
     */
    fun testWrapperParamNameResolvesConstantsReference() {
        myFixture.configureByText(
            "Demo.java",
            """
            import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
            import org.apache.ibatis.annotations.Param;

            class LocalConstants { public static final String WRAPPER = "ew"; }

            interface DemoMapper {
                Object query(@Param(LocalConstants.WRAPPER) QueryWrapper<Object> qw);
            }
            """.trimIndent(),
        )
        val param = com.intellij.psi.util.PsiTreeUtil
            .collectElementsOfType(myFixture.file, com.intellij.psi.PsiParameter::class.java)
            .first()
        assertEquals(
            "@Param(LocalConstants.WRAPPER) 应求值成 ew",
            "ew",
            cn.song.mybatisplus.visualizer.ui.XmlEwResolver.wrapperParamName(param),
        )
    }
}
