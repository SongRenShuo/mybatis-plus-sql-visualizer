/**
 * k2j 适配注（T-SyncK2JMaster182 车道C 测试缺口收口）：
 * **依赖 laneD（psource）待合并类** `cn.song.mybatisplus.visualizer.psource.CommandNameLiteralGate`
 * （laneD 树 lane/k2j-sync182-updD 已落、本车道树尚未并入；见 .wt-laneC LANE-REPORT §五）。
 * 该类并入前本类编译红为**预期态**；并入后与 k2j 生产 `JdbcTemplateSqlGutterLineMarkerProvider`
 * （已引 CommandNameLiteralGate.INSTANCE.isCommandNameCall）对齐。
 */
package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psource.JdbcTemplateSqlPreviewService
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals

/**
 * 复现用户报障（2026-12-08）：内部封装的 `execute("deleteTasks", …)` 被 JDBC 模板通道误认领。
 *
 * 现场（用户截图）：
 * ```
 * JSONObject update = process(model, history, complete);
 * if (!removed.isEmpty()) {
 *     execute("deleteTasks", identity(model, …));
 * }
 * execute("pushProcess", update);
 * ```
 * `execute` 是类内部封装的命令派发方法，**没有 SQL**；首参 `"deleteTasks"` 只是命令名。
 * 修复前：两行 `execute` 各出 1 枚 SQL 预览图标（JDBC 通道只查方法名 ∈ 白名单 + 存在字符串实参，
 * 完全不看字符串内容）。
 */
class JdbcTemplateNonSqlLiteralGateTest : BasePlatformTestCase() {

    private val jdbc = JdbcTemplateSqlGutterLineMarkerProvider()

    /** 方法定义行入口（T-DaoSql-04）：方法体内有字符串 SQL 调用时在方法名行出图标。 */
    private val methodLevel = StringSqlMethodGutterLineMarkerProvider()

    override fun setUp() {
        super.setUp()
        PluginSettings.getInstance().state.showGutterIcon = true
        PluginSettings.getInstance().state.jdbcSqlPreviewEnabled = true
        PluginSettings.getInstance().state.gutterGroupJdbc = true
        PluginSettings.getInstance().state.gutterGroupOther = true
    }

    private fun fastMarkers(provider: LineMarkerProvider, file: PsiFile): List<LineMarkerInfo<*>> =
        PsiTreeUtil.collectElements(file) { it.firstChild == null }
            .mapNotNull { provider.getLineMarkerInfo(it) }

    private fun addDispatcher(): PsiFile = myFixture.addFileToProject(
        "com/demo/WorkflowCommandDispatcher.java",
        """
        package com.demo;
        import java.util.List;
        import java.util.Map;
        public class WorkflowCommandDispatcher {
            public Object handle(Map<String, Object> model, List<String> history, boolean complete, List<Object> removed) {
                Object update = process(model, history, complete);
                if (!removed.isEmpty()) {
                    execute("deleteTasks", identity(model));
                }
                execute("pushProcess", update);
                return update;
            }
            private Object process(Object... args) { return null; }
            private Object identity(Object o) { return o; }
            private Object execute(Object... args) { return null; }
        }
        """.trimIndent(),
    )

    fun test内部封装execute_命令名字符串_零图标() {
        val file = addDispatcher()
        val markers = fastMarkers(jdbc, file)
        assertEquals(
            "内部封装的 execute 命令派发（首参是命令名而非 SQL）必须零图标：实际 " +
                markers.map { (it.element as PsiElement).text },
            0,
            markers.size,
        )
    }

    fun testSQL字面量_仍然出图标() {
        val file = myFixture.addFileToProject(
            "com/demo/PlainJdbcRepo2.java",
            """
            package com.demo;
            public class PlainJdbcRepo2 {
                private Object jdbcTemplate;
                public Object del() { return jdbcTemplate.execute("DELETE FROM T_USER WHERE ID = ?"); }
                public Object lst() { return jdbcTemplate.queryForList("SELECT ID FROM T_USER"); }
            }
            """.trimIndent(),
        )
        val markers = fastMarkers(jdbc, file)
        assertEquals(
            "SQL 字面量调用必须保留图标：实际 " + markers.map { (it.element as PsiElement).text },
            2,
            markers.size,
        )
    }

    // ------------------------------------------------------------------
    // 方法定义行入口（T-DaoSql-04 StringSqlMethodGutterLineMarkerProvider）：
    // 它按「方法体内是否存在候选调用」判定，修复前同一个命令名实参让 `handle` 方法名行也亮一枚
    // ------------------------------------------------------------------

    fun test方法定义行_内部封装命令派发_零图标() {
        val file = addDispatcher()
        val markers = fastMarkers(methodLevel, file)
        assertEquals(
            "方法体内只有命令名派发时，方法定义行必须零图标（实际 " +
                markers.map { (it.element as PsiElement).text } + "）",
            0,
            markers.size,
        )
    }

    fun test方法体候选收集_命令名不算候选() {
        val file = addDispatcher()
        val handle = PsiTreeUtil.findChildrenOfType(file, PsiMethod::class.java)
            .first { it.name == "handle" }
        val candidates = JdbcTemplateSqlPreviewService.collectMethodCandidates(handle)
        assertEquals(
            "handle 方法体里的 execute(\"deleteTasks\"/\"pushProcess\", …) 不是 SQL 候选：实际 " +
                candidates.map { it.sqlString },
            0,
            candidates.size,
        )
    }

    fun test方法定义行_真实SQL调用_仍然出图标() {
        val file = myFixture.addFileToProject(
            "com/demo/PlainJdbcRepo3.java",
            """
            package com.demo;
            public class PlainJdbcRepo3 {
                private Object jdbcTemplate;
                public Object del(String id) { return jdbcTemplate.execute("DELETE FROM T_USER WHERE ID = ?"); }
            }
            """.trimIndent(),
        )
        val markers = fastMarkers(methodLevel, file)
        assertEquals(
            "方法体内有真 SQL 调用时方法定义行仍出图标：实际 " + markers.map { (it.element as PsiElement).text },
            1,
            markers.size,
        )
    }
}
