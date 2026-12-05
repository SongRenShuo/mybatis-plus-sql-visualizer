package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlInfo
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
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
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
     *
     * T-KotlinGutterIconClick：平台 hover 与 click 回调的 PSI 形态不保证一致，必须先经
     * [callExpressionForNavigation] 归一；归一失败不再静默 `return`，走既有 null 结果轻通知。
     */
    private object CustomDaoHqlKotlinNavigationHandler : GutterIconNavigationHandler<PsiElement> {
        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val project: Project = elt.project
            val call = callExpressionForNavigation(elt)
            if (call == null) {
                SqlPreviewService.showResult(project, null)
                return
            }
            val service = project.getService(SqlPreviewService::class.java)
            SqlPreviewService.previewAsync(project, {
                val info = previewInfoFor(call)
                if (info == null) null else service.previewCustomDaoHqlInfo(info, call)
            }) { result ->
                SqlPreviewService.showResult(project, result)
            }
        }
    }

    companion object {
        private val CUSTOM_DAO_HQL_KOTLIN_PREVIEW_ICON: Icon =
            IconLoader.getIcon("/icons/sqlGutter.svg", CustomDaoHqlKotlinGutterLineMarkerProvider::class.java)

        /**
         * navigate 取预览信息——**必须走 [CustomDaoHqlKotlinLocator.locateCall]**（面向 `KtCallExpression`）。
         *
         * T-KotlinGutterLocateMisuse（真机 beta.4 定案）：此处曾误用 `CustomDaoHqlKotlinLocator.locate(call)`。
         * `locate` 的入参语义是**锚点 leaf**（方法名标识符），内部第一句即 `callExpressionOf(anchor)`，
         * 而 `KtCallExpression.parent` 是 `KtDotQualifiedExpression` 而非 `KtNameReferenceExpression`，
         * 于是必然归一失败返回 null ⇒ navigate 走进 `showResult(project, null)`
         * ⇒ 用户看到「未在关联处找到可预览的 SQL 源」，而点击分派、归一、handler 调用**全程正常**。
         * 真机探针读数：`detail: parentClass=KtNameReferenceExpression call=true locateCall=true`
         * 紧接 `preview: info=false`。
         *
         * 独立成函数是为了让门禁用例**直接调用生产实现**，反向验证才能生效
         * （若只用测试内联 `locateCall`，handler 改错时测试依然绿）。
         */
        internal fun previewInfoFor(call: KtCallExpression): CustomDaoHqlInfo? =
            CustomDaoHqlKotlinLocator.locateCall(call)

        /**
         * navigate 锚点形态归一（T-KotlinGutterIconClick，供 handler 与测试共用）。
         *
         * 真机 beta.3 读数：hover 出图标、点击静默——`getLineMarkerInfo` 收到的是 IDENTIFIER leaf，
         * 而 click 分发的 [PsiElement] 可能是方法名引用、调用表达式或实参内部的包装节点。
         * 依次尝试四种形态；每个候选都交给既有 [CustomDaoHqlKotlinLocator.locateCall] 校验
         * （callee 必须是 `findByQuery` 类方法且首参是 HQL 承载），不新写判定逻辑。
         *
         * 兜底只向上找**最多 2 个 [KtCallExpression] 祖先**，零 resolve、零全文件扫描。
         */
        fun callExpressionForNavigation(anchor: PsiElement): KtCallExpression? {
            if (anchor is KtCallExpression && CustomDaoHqlKotlinLocator.locateCall(anchor) != null) return anchor

            if (anchor is KtNameReferenceExpression) {
                val direct = anchor.parent as? KtCallExpression
                if (direct != null && direct.calleeExpression === anchor &&
                    CustomDaoHqlKotlinLocator.locateCall(direct) != null
                ) return direct
            }

            CustomDaoHqlKotlinLocator.callExpressionOf(anchor)?.let { call ->
                if (CustomDaoHqlKotlinLocator.locateCall(call) != null) return call
            }

            var cursor: PsiElement? = anchor
            repeat(2) {
                val call = PsiTreeUtil.getParentOfType(cursor, KtCallExpression::class.java, true) ?: return null
                if (CustomDaoHqlKotlinLocator.locateCall(call) != null) return call
                cursor = call
            }
            return null
        }
    }
}
