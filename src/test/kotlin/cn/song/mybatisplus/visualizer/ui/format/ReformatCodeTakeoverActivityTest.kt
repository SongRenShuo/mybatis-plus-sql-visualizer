package cn.song.mybatisplus.visualizer.ui.format

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * [ReformatCodeTakeoverActivity.markExistingEditors] 补标测试（FR-0068 第二笔）：**平台面**跑
 * 真实 `EditorFactory` 与 `ActionManager`。
 *
 * 锁定 243 真机验收抓到的缺口：会话恢复的页签在 `postStartupActivity` **之前**就已创建，
 * 只注册 `EditorFactoryListener` 的话它们永远不会被打标 —— 全局 `ReformatCode` 也就从未换入，
 * 重启后 Ctrl+Alt+L 走的是原生 Reformat（真机实测：恢复的 `AnnoBasicSqlMapper.java` 页签按
 * Ctrl+Alt+L 毫无反应，而 Ctrl+Shift+N 新开的页签才吃接管）。
 *
 * 测法说明：插件的 `postStartupActivity` 在平台测试工程里**已经跑过**（plugin.xml 生效），
 * 所以编辑器创建时就被监听了——这里先 `uninstall` 清标把状态打回「未被补标」，再直接调
 * [ReformatCodeTakeoverActivity.markExistingEditors] 断言补标行为本身（否则测的是监听路径，
 * 摘掉补标循环仍然全绿——反向探针实测过这个假绿）。
 *
 * 反向探针：把 `markExistingEditors` 的循环体摘掉 → 本用例必红。
 */
class ReformatCodeTakeoverActivityTest : BasePlatformTestCase() {

    fun test已有候选文件编辑器_补标并换入接管件() {
        myFixture.configureByText(
            "UserMapper.xml",
            """
            <mapper namespace="demo.UserMapper">
                <select id="find">select a from t_user</select>
            </mapper>
            """.trimIndent(),
        )
        val mapperEditor = myFixture.editor
        ReformatCodeTakeover.uninstall(mapperEditor)
        assertFalse("先把状态打回未补标", ReformatCodeTakeover.isMarked(mapperEditor))

        val marked = ReformatCodeTakeoverActivity.markExistingEditors(project)
        assertTrue("已存在的 mapper XML 编辑器必须被补标（实测补标数=$marked）", ReformatCodeTakeover.isMarked(mapperEditor))
        assertTrue("补标数应 ≥ 1，实际=$marked", marked >= 1)
        val current = ActionManager.getInstance().getAction(ReformatCodeTakeover.ACTION_REFORMAT_CODE)
        assertTrue(
            "全局 ReformatCode 应已换入接管件，实际=${current?.javaClass?.name}",
            current is FormatSourceSqlAction && current.reformatDelegate != null,
        )
    }

    fun test非候选文件编辑器_不补标() {
        myFixture.configureByText("README.md", "# 说明\n")
        val mdEditor = myFixture.editor
        ReformatCodeTakeover.uninstall(mdEditor)
        assertFalse(ReformatCodeTakeover.isMarked(mdEditor))
        ReformatCodeTakeoverActivity.markExistingEditors(project)
        assertFalse("非 mapper XML / Java 不得补标", ReformatCodeTakeover.isMarked(mdEditor))
    }

    /**
     * T-PerfSweep37 券04：**非 mapper 的 XML 不得打标**。
     *
     * `ReformatCodeTakeover.isCandidateFile` 的 `.xml` 是扩展名宽口径（pom.xml / spring 配置
     * 都命中），若不二次收窄，任意 XML 编辑器都会把全局 `ReformatCode` 换成接管件。
     * 现在 `isCandidate` / `markExistingEditors` 追加 `MybatisXmlTargets.isMapperFile`（rootTag == `mapper`）。
     *
     * 反向自证：去掉两处的 `MybatisXmlTargets.isMapperFile` 判定 → pom.xml 被误打标，本用例恰红。
     */
    fun test非mapper的XML_不补标() {
        myFixture.configureByText(
            "pom.xml",
            """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <artifactId>demo</artifactId>
            </project>
            """.trimIndent(),
        )
        val pomEditor = myFixture.editor
        ReformatCodeTakeover.uninstall(pomEditor)
        assertFalse("先把状态打回未补标", ReformatCodeTakeover.isMarked(pomEditor))

        ReformatCodeTakeoverActivity.markExistingEditors(project)
        assertFalse(
            "非 mapper 的 XML（pom.xml）不得打标——接管范围必须收窄到 rootTag==mapper",
            ReformatCodeTakeover.isMarked(pomEditor),
        )
    }
}
