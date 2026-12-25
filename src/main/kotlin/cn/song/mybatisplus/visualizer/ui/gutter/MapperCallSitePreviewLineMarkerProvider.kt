package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.nav.MapperNavigationTargets
import cn.song.mybatisplus.visualizer.util.FatalErrors
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import java.awt.event.MouseEvent

/**
 * T-FR0063CallSitePreview：**MyBatis Mapper XML 调用处（上一层）预览 SQL 图标**。
 *
 * 用户诉求：Service 等调用方里 `mapper.selectById(...)` 的调用行（锚 = 被调方法名 identifier）
 * 也显示 SQL 预览图标，点击后看到的预览与 mapper.java 方法行
 * [MapperMethodPreviewLineMarkerProvider] **逐字节同源**（同一个
 * [XmlSqlGutterLineMarkerProvider.previewStatementTags] 渲染入口；同 id 的 `databaseId`
 * 多变体弹 `SqlSelectionDialog` 选择）。
 *
 * ## 复用既有开关（D5：一个语义族一个开关）
 *
 * 不新增设置项，直接复用 [PluginSettings.State.callSiteSqlPreviewEnabled]（「在调用处也显示
 * 预览图标（上一层）」，默认 `false`）——与 [IbatisCallSitePreviewLineMarkerProvider]、
 * [HqlForwardedCallSiteGutterLineMarkerProvider] 同一先例。**state 不可读或开关非 true 即整趟
 * 零产出**（默认关是硬要求，读不到开关不擅自亮）。
 *
 * ## 只用慢趟：`getLineMarkerInfo` 恒 null
 *
 * 判定链要 `resolveMethod()` + `MapperNavigationTargets.statementTagsFor(callee)`（索引查询），
 * 不能放进平台逐元素热路径。故本类 `getLineMarkerInfo` 只有一行 `= null`，全部工作在
 * [collectSlowLineMarkers]（`IbatisGutterHotPathTest` 扫描面已扩到本文件）。
 *
 * ## 逐元素认领（防 D327 双图标）
 *
 * 平台 `LineMarkersPass` 每趟会按 inside/outside 两次调慢趟；本类只对 `elements` 里**自己这一枚**
 * leaf 认领（`candidateCall` 严格判定调用名 identifier），同一 anchor 每趟恰 1 枚。
 *
 * ## dumb 窗整趟零产出
 *
 * dumb 期 `resolveMethod()` 不可靠，乐观产出会把别的语句挂到这一行；且
 * `MapperNavigationTargets.statementTagsFor` 本身在 dumb 期返回空。故 dumb 窗直接早退
 * （与 [IbatisCallSitePreviewLineMarkerProvider] 同口径；点击期 dumb 则 `runWhenSmart` 重试）。
 *
 * ## 图标与共存
 *
 * - 图标复用 [MapperMethodPreviewLineMarkerProvider.SQL_PREVIEW_ICON]；
 * - `Alignment.LEFT`：预览恒在左。另一车道（`lane/FR-0063-mapper-impl-xml`）的调用处跳转图标
 *   用 `CENTER`，平台按 Alignment 分列（LEFT 整体排在 CENTER 左侧），互不依赖注册顺序；
 * - 锚点互斥：[MapperMethodPreviewLineMarkerProvider] 锚声明行，本类锚调用行；
 *   [IbatisCallSitePreviewLineMarkerProvider] / [HqlForwardedCallSiteGutterLineMarkerProvider]
 *   都要求被调方法**有方法体**（接口方法无方法体），Mapper 接口方法天然不被它们认领。
 *
 * ## 点击
 *
 * 共用 [MapperMethodPreviewNavigation]（EDT 快照 + 后台 ReadAction 解析 + EDT 分发），与
 * mapper.java 方法行点击走同一条 `previewStatementTags(project, tags, sourceLocation)`；
 * 来源行号取调用行。
 *
 * 注册见 `plugin.xml` 的 JAVA `<codeInsight.lineMarkerProvider>`（紧邻
 * `MapperMethodPreviewLineMarkerProvider` 之后，不加任何快捷键）；[GutterGroups] 归 `mapperXml` 组。
 */
class MapperCallSitePreviewLineMarkerProvider : LineMarkerProvider {

    /**
     * 快速路径恒 null：本 provider 的判定全部在慢趟（理由见类 KDoc「只用慢趟」）。
     *
     * **本函数体只允许这一行**：`IbatisGutterHotPathTest` 按此形态扫描热路径禁用词表。
     */
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? = null

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>,
    ) {
        if (elements.isEmpty()) return
        // 方法头单次取 state，四道开关共用（GutterProviderSingleLookupGuardTest 口径）
        val gutterState = stateProvider()
        // 设置门：复用既有开关，默认关；state 不可读或非 true 一律不产出
        if (gutterState == null || !gutterState.callSiteSqlPreviewEnabled) return
        if (!gutterState.showGutterIcon) return
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return // mapperXml 组
        val project = elements.first().project
        if (isDumbProvider(project)) return
        // 元素门先整体过一遍（零 resolve），同时为密度门提供候选数
        val candidates = ArrayList<PsiMethodCallExpression>()
        for (element in elements) {
            candidateCall(element)?.let(candidates::add)
        }
        if (candidates.isEmpty()) return
        // 密度门：超上限整趟放弃（半残形态无法向用户解释「为什么只有前 N 个调用有图标」）
        val maxCandidates = maxCandidatesProvider()
        if (maxCandidates > 0 && candidates.size > maxCandidates) return
        // 趟内 memo：同一 callee 一趟只查一次索引
        val tagsMemo = HashMap<PsiMethod, List<XmlTag>>()
        for (call in candidates) {
            markerFor(call, tagsMemo)?.let(result::add)
        }
    }

    /**
     * 一个候选调用 → 至多一枚调用处预览图标。
     *
     * **不 catch `ProcessCanceledException`**：取消必须上抛让本趟作废（同族契约）。
     */
    private fun markerFor(
        call: PsiMethodCallExpression,
        tagsMemo: MutableMap<PsiMethod, List<XmlTag>>,
    ): LineMarkerInfo<*>? {
        val callee = resolveCallee(call) ?: return null
        val owner = callee.containingClass ?: return null
        if (!owner.isInterface) return null
        val tags = tagsMemo.getOrPut(callee) { statementTagsProvider(callee) }
        if (tags.isEmpty()) return null
        // 锚必须是叶子（平台要求 LineMarker 注册在 leaf 元素）：被调方法名 identifier
        val anchor = call.methodExpression.referenceNameElement ?: return null
        return LineMarkerInfo(
            anchor,
            anchor.textRange,
            MapperMethodPreviewLineMarkerProvider.SQL_PREVIEW_ICON,
            { MpSqlVisualizerBundle.message("gutter.mapperCallSitePreview.tooltip") },
            MapperCallSitePreviewNavigationHandler,
            // 预览恒左：与另一车道调用处跳转图标（CENTER）按 Alignment 分列，不依赖收集顺序
            GutterIconRenderer.Alignment.LEFT,
            { MpSqlVisualizerBundle.message("gutter.mapperCallSitePreview.accessible.name") },
        )
    }

    /**
     * 解析被调方法：`ProcessCanceledException` 上抛；fatal 透传；其余异常按 null 降级。
     */
    private fun resolveCallee(call: PsiMethodCallExpression): PsiMethod? =
        try {
            call.resolveMethod()
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Throwable) {
            if (FatalErrors.isFatal(e)) throw e
            LOG.debug("[gutter] mapper call-site callee resolve failed: ${e.message}")
            null
        }

    /**
     * 调用处点击：与 mapper.java 方法行预览共用 [MapperMethodPreviewNavigation]。
     *
     * 判定在点击时按同一份 PSI 版本重做（后台 ReadAction 内 `resolveMethod()` +
     * `statementTagsFor`），EDT 只做锚点快照与来源行号。
     */
    private object MapperCallSitePreviewNavigationHandler : GutterIconNavigationHandler<PsiElement> {
        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val project = elt.project
            if (runCatching { DumbService.isDumb(project) }.getOrDefault(false)) {
                DumbService.getInstance(project).runWhenSmart { navigate(e, elt) }
                return
            }
            val call = PsiTreeUtil.getParentOfType(elt, PsiMethodCallExpression::class.java, false) ?: return
            val sourceLocation = runCatching {
                val document = call.containingFile.viewProvider.document
                val line = document?.getLineNumber(call.textRange.startOffset)?.plus(1)
                if (line != null) "${call.containingFile.name}:$line" else null
            }.getOrNull()
            MapperMethodPreviewNavigation.navigate(project, call, sourceLocation) {
                val method = call.resolveMethod()
                if (method == null) emptyList() else MapperNavigationTargets.statementTagsFor(method)
            }
        }
    }

    companion object {
        private val LOG = Logger.getInstance(MapperCallSitePreviewLineMarkerProvider::class.java)

        /** 密度门默认阈值：单趟单文件候选调用上限（0/负数＝关闭）。 */
        internal const val DEFAULT_MAX_CANDIDATES = 2000

        private val DEFAULT_STATE_PROVIDER: () -> PluginSettings.State? = {
            runCatching { PluginSettings.getInstance().state }.getOrNull()
        }

        private val DEFAULT_IS_DUMB: (Project) -> Boolean = { project ->
            runCatching { DumbService.isDumb(project) }.getOrDefault(false)
        }

        private val DEFAULT_MAX_CANDIDATES_PROVIDER: () -> Int = { DEFAULT_MAX_CANDIDATES }

        private val DEFAULT_STATEMENT_TAGS_PROVIDER: (PsiMethod) -> List<XmlTag> = { method ->
            MapperNavigationTargets.statementTagsFor(method)
        }

        /** 测试缝：设置读取（生产＝`PluginSettings.getInstance().state`）。 */
        internal var stateProvider: () -> PluginSettings.State? = DEFAULT_STATE_PROVIDER

        /** 测试缝：dumb 判定（生产＝`DumbService.isDumb`）。 */
        internal var isDumbProvider: (Project) -> Boolean = DEFAULT_IS_DUMB

        /** 测试缝：密度门阈值（0/负数＝关闭密度门）。 */
        internal var maxCandidatesProvider: () -> Int = DEFAULT_MAX_CANDIDATES_PROVIDER

        /** 测试缝：callee → XML 语句候选（生产＝`MapperNavigationTargets.statementTagsFor`）。 */
        internal var statementTagsProvider: (PsiMethod) -> List<XmlTag> = DEFAULT_STATEMENT_TAGS_PROVIDER

        /** 测试缝：恢复生产默认门与解析器（生产代码不调用）。 */
        internal fun resetForTest() {
            stateProvider = DEFAULT_STATE_PROVIDER
            isDumbProvider = DEFAULT_IS_DUMB
            maxCandidatesProvider = DEFAULT_MAX_CANDIDATES_PROVIDER
            statementTagsProvider = DEFAULT_STATEMENT_TAGS_PROVIDER
        }

        /**
         * 候选调用：`element` 必须是 `PsiMethodCallExpression.methodExpression` 的
         * `referenceNameElement`（调用名 identifier），限定符里的同名 identifier 不算。
         */
        internal fun candidateCall(element: PsiElement): PsiMethodCallExpression? {
            val identifier = element as? PsiIdentifier ?: return null
            val ref = identifier.parent as? PsiReferenceExpression ?: return null
            if (ref.referenceNameElement !== identifier) return null
            val call = ref.parent as? PsiMethodCallExpression ?: return null
            if (call.methodExpression !== ref) return null
            return call
        }
    }
}
