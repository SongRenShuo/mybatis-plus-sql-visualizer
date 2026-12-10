package cn.song.mybatisplus.visualizer.ui

import com.intellij.openapi.components.Service

/**
 * 预览面板的会话级 UI 态（D322 / FR-0049 / D7）。
 *
 * 只存**动作范围**这类跨预览共享的 UI 选择，不放任何预览数据：
 * `paramValues` / `enabledIds` 是「这一份预览的数据」（每份独立初始化），
 * 本服务是「批量动作切到多宽」，用一次就该对其他预览同样生效，两者刻意分家。
 *
 * **内存态、不落盘**（不是 `PluginSettings.State` 成员）：
 * [bulkIncludesFixedConditions] 的作用是「让批量全不选连固定条件一起关」，
 * 若持久化就会长期隐形留在打开状态，某天点「全不选」把 `status = 1` 一起清了，
 * 正是 FR-0049 要消掉的那类误伤。IDE 重启回默认 `false` 即是安全默认。
 *
 * 存的是「用户最后一次的选择」，与当前预览有没有固定条件无关：
 * 无固定条件的预览不建该控件，也**不**改写该值（不能因为「这次没固定条件」把用户的勾选悄悄清掉）。
 */
@Service(Service.Level.APP)
class PreviewUiState {
    /**
     * 动态条件分区的批量「全不选 / 全选」是否**连固定条件一起**处理。
     * 默认 `false`：批量动作只作用于带判断条件的动态条件（FR-0049 的本体诉求）。
     */
    @Volatile
    var bulkIncludesFixedConditions: Boolean = false
}
