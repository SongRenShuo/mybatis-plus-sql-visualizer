package cn.song.mybatisplus.visualizer.ui.gutter

import java.io.File

/**
 * 同级 demo 仓定位（K2J 工作树适配）。
 *
 * 历史字面写法 `File("..", "mybatis-plus-sql-visualizer-demo/...")` 只在测试进程工作目录=主仓根时成立；
 * 端口分支在 `.worktrees/lane-*` 下跑测试时 `..` 落在 `.worktrees/`，demo 仓并不在那里，
 * 于是「demo 文件应存在」一律红。这里从 user.dir 逐级上溯，优先命中同级 demo 仓，
 * 找不到才回退原字面路径（保持原失败信息可读）。
 */
internal object DemoFixtureRoot {
    fun resolve(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var fallback: File? = null
        while (dir != null) {
            val sibling = File(dir.parentFile ?: dir, relative)
            if (sibling.exists()) return sibling
            val direct = File(dir, relative)
            if (fallback == null) fallback = direct
            if (direct.exists()) return direct
            dir = dir.parentFile
        }
        return fallback ?: File("..", relative)
    }
}
