package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlInfo
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import cn.song.mybatisplus.visualizer.psi.jpa.DaoQueryKind
import cn.song.mybatisplus.visualizer.psi.jpa.HqlParameter
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.PsiCodeBlock
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiLocalVariable
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import java.awt.event.MouseEvent
import javax.swing.Icon

/**
 * HQL 定义处锚点预览图标（T-HqlPassthroughPreview 券1 / D2）：
 * 当方法把 HQL 拼好后存入**局部变量**、再把这个变量当实参**外传给某个 helper 方法**执行，
 * 而该 helper 又不在本方法体内直接调 DAO 时，在**方法名行**（`PsiMethod.nameIdentifier`）显示预览图标。
 *
 * 覆盖用户现场 `getBooking` 形态：HQL 在业务方法内拼好 → 存局部变量 → `oneOrThrow(label, hql, …)`
 * 泛型 helper 透传 → helper 内 `commonDao.findByQuery(hql, …)`。静态求值链止于方法边界，
 * 调用行（DAO 处）与本方法都取不到值（计划 §三），故在定义处补一枚入口：HQL 字面量本身在本方法内
 * 静态完全可求值，图标点开即预览该 HQL。
 *
 * **性能红线**：daemon 快速路径（[getLineMarkerInfo]）锚方法名 [PsiIdentifier]（每方法唯一 leaf）。
 * 前置全 O(1)：类型早退 → 单次取 state（总闸 + 组显隐共用）→ 方法体存在性；随后一次纯文本预筛
 * （`body.text` 含引号、含 `from`/`select`，单次 `indexOf`，零正则、零分配）；预筛放行后**一次**
 * 方法体子树遍历（[PsiTreeUtil.collectElements] 一次取全 `PsiLocalVariable` 与 `PsiMethodCallExpression`），
 * 与 [StringSqlMethodGutterLineMarkerProvider] 的 `hasStringSqlCall` 同量级。完整转换仅在点击时后台
 * ReadAction 执行（[SqlPreviewService.previewAsync]）。
 *
 * **同语句让位（关键，防双图标）**：若本方法体内存在**已被现有 provider 认领**的 DAO HQL 调用
 * （[CustomDaoHqlLocator.locate] 非 null），本 provider 让位返回 null——否则同一条 HQL 会在方法名行
 * 与调用行各亮一枚（计划 §2.2 读数 3 是依据）。与 [StringSqlMethodGutterLineMarkerProvider] 亦天然
 * 互斥：后者认领白名单 JDBC 调用且对 CUSTOM_DAO 家族显式让位，本 provider 只在「HQL 局部变量外传且
 * body 内无已认领 DAO 调用」时认领，两者判据不相交。
 *
 * 注册见 plugin.xml `<codeInsight.lineMarkerProvider language="JAVA" .../>`（紧随
 * [CustomDaoHqlGutterLineMarkerProvider] 注册块之后）。
 */
class HqlDefinitionSiteGutterLineMarkerProvider : LineMarkerProvider {

    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        // LineMarker 框架只传递 leaf 元素：锚点为方法定义名 PsiIdentifier。
        // 最便宜的 O(1) 类型早退提到设置读取之前（与 StringSqlMethod 同口径）。
        if (element !is PsiIdentifier) return null
        val method = element.parent as? PsiMethod ?: return null
        // 锚点必须是方法自身的方法名 identifier（变量名 / 字段名 / 其它 identifier 一律早退）
        if (method.nameIdentifier !== element) return null
        // F36（T-PerfSweep16）：方法头单次取 state，总闸与组显隐共用（每到达元素 app 级查找收敛为 1 次）
        val gutterState = runCatching { PluginSettings.getInstance().state }.getOrNull()
        if (gutterState != null && !gutterState.showGutterIcon) return null
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return null // R2 分组显隐（本 provider 归 jpaHql 组）
        val body = method.body ?: return null
        // O(1) 纯文本预筛（零正则、零 resolve、零分配）：HQL 承载变量必含字符串字面量（引号），
        // 且 HQL 必含 from/select。预筛不过 → 无候选，直接返回。
        if (!passesBodyPrefilter(body)) return null
        findHqlDefinitionSiteInfo(method, body) ?: return null
        return LineMarkerInfo(
            element,
            element.textRange,
            HQL_DEFINITION_SITE_ICON,
            { MpSqlVisualizerBundle.message("gutter.hqlDefinitionSite.tooltip") },
            HqlDefinitionSiteNavigationHandler,
            GutterIconRenderer.Alignment.CENTER,
            { MpSqlVisualizerBundle.message("gutter.hqlDefinitionSite.accessible.name") },
        )
    }

    companion object {

        /** 方法体文本长度护栏（字符）：超限跳过（极端大方法护栏，沿用 StringSqlMethod 口径）。 */
        private const val MAX_BODY_TEXT_LENGTH = 200_000

        /** 测试缝：引号/关键字预筛放行后的方法体子树遍历次数（断言预筛零触达）。 */
        internal val bodyScanCount = java.util.concurrent.atomic.AtomicInteger(0)

        private val HQL_DEFINITION_SITE_ICON: Icon =
            IconLoader.getIcon("/icons/sqlGutter.svg", HqlDefinitionSiteGutterLineMarkerProvider::class.java)

        /**
         * O(1) 纯文本预筛：方法体文本含引号（字符串字面量必在）且含 `from`/`select`（大小写不敏感，
         * 单次 `indexOf`，零正则零分配），且长度未超护栏。
         */
        private fun passesBodyPrefilter(body: PsiCodeBlock): Boolean {
            val text = body.text
            if (text.length > MAX_BODY_TEXT_LENGTH) return false
            if (text.indexOf('"') < 0) return false
            if (text.indexOf("from", ignoreCase = true) < 0 && text.indexOf("select", ignoreCase = true) < 0) {
                return false
            }
            return true
        }

        /**
         * 结构判定（预筛放行后调用；一次方法体子树遍历）：
         * 找 `PsiLocalVariable`，其初始化式经 [CustomDaoHqlLocator.extractHqlTextForPreview] 求值后
         * [CustomDaoHqlLocator.hqlContentMatches] 为真，**且**该变量在本方法体内被当作实参传给某个
         * [PsiMethodCallExpression]（纯结构：某调用实参是 [PsiReferenceExpression] 且 resolve 到该变量）。
         * 命中且**方法体内无已认领的 DAO HQL 调用**时构造 [CustomDaoHqlInfo]；否则返回 null（让位）。
         *
         * getLineMarkerInfo（快路径）与点击导航（后台 ReadAction）共用本函数，单一事实源。
         */
        internal fun findHqlDefinitionSiteInfo(method: PsiMethod, body: PsiCodeBlock?): CustomDaoHqlInfo? {
            if (body == null) return null
            bodyScanCount.incrementAndGet()
            // 一次子树遍历同时取全局部变量与方法调用（零重复遍历）
            val elements = PsiTreeUtil.collectElements(body) { el ->
                el is PsiLocalVariable || el is PsiMethodCallExpression
            }
            val calls = ArrayList<PsiMethodCallExpression>()
            val variables = ArrayList<PsiLocalVariable>()
            for (el in elements) {
                when (el) {
                    is PsiMethodCallExpression -> calls.add(el)
                    is PsiLocalVariable -> variables.add(el)
                }
            }
            if (calls.isEmpty() || variables.isEmpty()) return null
            for (variable in variables) {
                val initializer = variable.initializer ?: continue
                val (text, isLiteral) = CustomDaoHqlLocator.extractHqlTextForPreview(initializer)
                if (!CustomDaoHqlLocator.hqlContentMatches(text)) continue
                if (!isForwardedAsCallArgument(variable, calls)) continue
                // 同语句让位：body 内已有被现有 provider 认领的 DAO HQL 调用 → 让位，防方法名行/调用行双图标
                if (calls.any { CustomDaoHqlLocator.locate(it) != null }) return null
                val hql = text ?: continue
                return CustomDaoHqlInfo(
                    hql = hql,
                    isLiteralHql = isLiteral,
                    entityClassName = CustomDaoHqlLocator.entityNameOf(hql),
                    parameters = CustomDaoHqlLocator.namedParamNamesOf(hql).map { HqlParameter(it, "", false) },
                    method = method,
                    paramSource = ParamSource.NONE,
                    kind = DaoQueryKind.HQL,
                )
            }
            return null
        }

        /** 该局部变量是否在本方法体内被当作实参传给某个方法调用（纯结构 + 一次 resolve）。 */
        private fun isForwardedAsCallArgument(
            variable: PsiLocalVariable,
            calls: List<PsiMethodCallExpression>,
        ): Boolean {
            for (call in calls) {
                for (arg in call.argumentList.expressions) {
                    if (arg is PsiReferenceExpression && arg.resolve() === variable) return true
                }
            }
            return false
        }
    }

    /**
     * 点击处理：EDT 捕获锚点方法，HQL 求值与转换在后台 ReadAction（[SqlPreviewService.previewAsync] 内），
     * 完成后 EDT 渲染——与 [CustomDaoHqlGutterLineMarkerProvider] 同形态。
     */
    private object HqlDefinitionSiteNavigationHandler : GutterIconNavigationHandler<PsiElement> {
        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val method = PsiTreeUtil.getParentOfType(elt, PsiMethod::class.java, false) ?: return
            val project: Project = elt.project
            val service = project.getService(SqlPreviewService::class.java)
            SqlPreviewService.previewAsync(project, {
                val info = HqlDefinitionSiteGutterLineMarkerProvider.findHqlDefinitionSiteInfo(method, method.body)
                if (info != null) service.previewCustomDaoHqlInfo(info, method) else null
            }) { result ->
                SqlPreviewService.showResult(project, result)
            }
        }
    }
}
