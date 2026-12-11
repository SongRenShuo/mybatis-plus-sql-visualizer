package cn.song.mybatisplus.visualizer.fixture

import java.io.File

/**
 * T-DemoLayoutSync — demo 仓模块物理分层的单一解析入口。
 *
 * 权威表是 `dev-support/test-demo/demo-layout.tsv`（module⇥family）；本文件只做读取与
 * 「新/旧布局」探测，**不复制模块清单**。探测规则：
 *  - `<demoRoot>/<family>/<module>` 存在 ⇒ demo 仓已物理分层（新布局）；
 *  - 否则按旧布局 `<demoRoot>/<module>` 返回。
 *
 * 为什么保留旧布局：`demo-revision.txt` 仍钉 e2bbd7e8，且 CI 的 PowerShell setup 在
 * GITHUB_ACTIONS=true 时优先从 GitHub 克隆，而分层分支 fb1f6814 只在 Gitee。
 * 钉版改动需要 demo 侧另行点头，故本解析器让两种布局同时绿。
 */
object DemoLayout {
    private const val TABLE_RELATIVE = "dev-support/test-demo/demo-layout.tsv"
    private const val DEMO_DIR_NAME = "mybatis-plus-sql-visualizer-demo"

    private val familyByModule: Map<String, String> by lazy {
        val file = layoutFile()
        require(file.isFile) { "demo 布局表缺失：${file.absolutePath}" }
        file.readLines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val cols = line.split('\t', limit = 2)
                require(cols.size == 2 && cols[1].isNotBlank()) { "demo 布局表行格式错误：$line" }
                cols[0] to cols[1]
            }
    }

    private fun layoutFile(): File =
        listOf(".", "../", "../../", "../../../", "../../../../")
            .map { File(it, TABLE_RELATIVE) }
            .firstOrNull { it.isFile }
            ?: File(TABLE_RELATIVE)

    /** demo 仓根：主仓取兄弟目录，worktree 下逐级上溯。 */
    fun demoRoot(): File =
        listOf("../", "../../", "../../../", "../../../../")
            .map { File(it, DEMO_DIR_NAME) }
            .firstOrNull { it.isDirectory }
            ?: File("..", DEMO_DIR_NAME)

    fun family(module: String): String =
        familyByModule[module] ?: error("demo 布局表未登记模块：$module（见 $TABLE_RELATIVE）")

    /** 返回相对 demo 仓根的路径串；自动适配新/旧布局。 */
    fun relativePath(demoRoot: File, module: String, vararg rest: String): String {
        val fam = family(module)
        val tail = rest.filter { it.isNotBlank() }.joinToString("/")
        // 只探测模块目录本身：tail 可能是文件名/pom.xml，不能拿它做 isDirectory 判据。
        val nestedModule = File(demoRoot, "$fam/$module")
        val prefix = if (nestedModule.isDirectory) "$fam/$module" else module
        return if (tail.isEmpty()) prefix else "$prefix/$tail"
    }

    fun resolveIn(demoRoot: File, module: String, vararg rest: String): File =
        File(demoRoot, relativePath(demoRoot, module, *rest))

    /** 以 [demoRoot] 的默认定位解析 demo 模块路径。 */
    fun demoPath(module: String, vararg rest: String): File {
        val root = demoRoot()
        return resolveIn(root, module, *rest)
    }
}
