package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlKotlinLocator
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallExpression
import java.awt.event.MouseEvent
import javax.swing.Icon

/**
 * 自定义 DAO 方法 HQL gutter 预览图标——**Kotlin 承载**（T-DemoPreviewAnchorGuard D3）。
 *
 * 与 Java 侧 [CustomDaoHqlGutterLineMarkerProvider] 一一对应：同一枚图标、同一族 tip/无障碍文案、
 * 同一个预览管道（[SqlPreviewService.previewCustomDaoHqlInfo]），差别只在认领入口——
 * 这里是 `KtCallExpression`（[CustomDaoHqlKotlinLocator]），Java 侧是 `PsiMethodCallExpression`。
 *
 * ## 缺口背景
 *
 * `kotlin-optional.xml` 此前只给 Kotlin 注册了 [SqlGutterLineMarkerProvider]（Wrapper 链，且对 `.kt`
 * fail-closed），`CustomDaoHql` / `Hql` / `JdbcTemplate` 等 provider 都只注册 `language="JAVA"`——
 * `.kt` 文件里 `commonDao.findByQuery(hql, ...)` **零预览入口**（图标与主动入口同时静默）。
 *
 * ## 加载边界（Java-only 环境不许炸）
 *
 * 本类静态引用 Kotlin PSI（经 [CustomDaoHqlKotlinLocator]），**只**注册在 `META-INF/kotlin-optional.xml`，
 * 由 `org.jetbrains.kotlin` 可选依赖门控加载；主 `plugin.xml` 不得引用本类。
 *
 * ## 性能红线（与 Java 侧同口径）
 *
 * [getLineMarkerInfo] 逐 leaf 回调：开关判断 + 「leaf 是否方法名标识符」+ 名字启发（O(1) 文本）先行，
 * 内容正则与局部变量跟随仅在名字命中后执行；完整转换在点击后的
 * [SqlPreviewService.previewAsync] 后台线程（EDT 禁止 PSI 慢操作）。
 */
class CustomDaoHqlKotlinGutterLineMarkerProvider : LineMarkerProvider {

    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        // F36 定例（GutterProviderSingleLookupGuardTest）：方法头单次取 state，总闸与组显隐共用
        val gutterState = runCatching { PluginSettings.getInstance().state }.getOrNull()
        if (gutterState != null && !gutterState.showGutterIcon) return null
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return null // R2 分组显隐（jpaHql 组）
        if (CustomDaoHqlKotlinLocator.locate(element) == null) return null
        return LineMarkerInfo(
            element,
            element.textRange,
            CUSTOM_DAO_HQL_KOTLIN_PREVIEW_ICON,
            { MpSqlVisualizerBundle.message("gutter.customDaoHql.tooltip") },
            CustomDaoHqlKotlinNavigationHandler,
            GutterIconRenderer.Alignment.CENTER,
            { MpSqlVisualizerBundle.message("gutter.customDaoHql.accessible.name") },
        )
    }

    /**
     * 点击 → 后台转换 → 弹预览（Java 侧同款链路）。
     *
     * **认领判定在后台读动作里重做一次**（而不是把 `getLineMarkerInfo` 时刻的判定结果缓存到锚点上）：
     * 与 Java 侧 NavigationHandler 同口径——锚点 PSI 在点击时可能已随文档改动失效，重做是最省心的
     * 「判定与转换为同一份 PSI 版本」保证；重复成本只是 1 次名字启发 + 1 次内容正则。
     */
    private object CustomDaoHqlKotlinNavigationHandler : GutterIconNavigationHandler<PsiElement> {
        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val project: Project = elt.project
            val call: KtCallExpression = CustomDaoHqlKotlinLocator.callExpressionOf(elt) ?: return
            val service = project.getService(SqlPreviewService::class.java)
            SqlPreviewService.previewAsync(project, {
                val info = CustomDaoHqlKotlinLocator.locate(call)
                if (info == null) null else service.previewCustomDaoHqlInfo(info, call)
            }) { result ->
                SqlPreviewService.showResult(project, result)
            }
        }
    }

    companion object {
        private val CUSTOM_DAO_HQL_KOTLIN_PREVIEW_ICON: Icon =
            IconLoader.getIcon("/icons/sqlGutter.svg", CustomDaoHqlKotlinGutterLineMarkerProvider::class.java)
    }
}
