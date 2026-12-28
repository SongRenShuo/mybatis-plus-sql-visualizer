package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.icons.MpvsIcons
import cn.song.mybatisplus.visualizer.ui.nav.MapperNavigationTargets
import cn.song.mybatisplus.visualizer.util.FatalErrors
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression

/**
 * FR-0063：**调用处（上一层）跳转图标**——Service 类里对 Mapper 接口方法的调用行，点击一步跳到
 * 对应 mapper XML 语句（落点 = 语句 `id` 的文本 token，与 Ctrl+B 同口径）。
 *
 * 用户反馈（FR-0063）：光标在 Service 里 `userMapper.selectById()` 上按 Ctrl+Alt+B
 * （Navigate → Implementation(s)）找不到实现、停在 Java 接口；用户拍板「参考设置中的在调用处也
 * 显示预览图标（上一层），新增一个默认关闭的设置：在调用处也显示跳转图标（上一层）」。
 *
 * ## 判据（复用单一事实源，不另写一套解析）
 *
 * 锚 = 调用表达式方法名的叶子 identifier（`PsiMethodCallExpression.methodExpression.referenceNameElement`）；
 * 解析 `resolveMethod()` → 被调方法所属类是接口 → [MapperNavigationTargets.statementTagsFor] 非空
 * （含 `databaseId` 多方言变体、dumb 态返回空、非接口返回空）→ 产出图标。点击时重做同一解析，
 * 取 [MapperNavigationTargets.statementAnchor] 落点并 `OpenFileDescriptor` 跳转。
 *
 * ## 门控（四道全开 + 竞品不让位，同 iBatis 族）
 *
 * 1. **`callSiteNavIconEnabled` 必须显式读到 `true`**（默认**关**是用户明确定的硬要求；state 不可读
 *    时不得产出，与 `IbatisCallSitePreviewLineMarkerProvider` 同款）；
 * 2. 总闸 `showGutterIcon`；
 * 3. 分组 `GutterGroups.enabledFor(javaClass, state)`（登记在 `mapperXml` 组，不新增组）；
 * 4. `DumbService.isDumb(project)` 整趟零产出（resolve 不可靠）。
 *
 * ## 竞品不让位（同 iBatis 族，T-CallSiteNavYieldExempt）
 *
 * 不读 `mapperNavYieldToCodeHelper`、不走 [MyBatisCompetitorGate]。依据：竞品
 * MyBatisCodeHelperPro 的 line marker 只有 XML 语句行与 Mapper 接口方法行两枚
 * （反编译调研 `docs/调研报告/20261115-0202-MPJ跳转实现反编译调研-调研报告.md`），
 * **在 Service 调用行不画任何图标**——调用行不存在图标冲突，共用让位门只会把竞品根本不画的
 * 图标白白藏掉（用户 IDE 里装着 CodeHelperPro、让位开关默认勾选时，等于整个功能不存在）。
 * 设置页 tip 的让位范围本就写「Mapper XML 语句行与 Mapper 接口方法行」，与这里一致。
 *
 * ## 只用慢趟
 *
 * 判定链要 `resolveMethod()` + 索引查询，不可能放进逐 leaf 的 `getLineMarkerInfo` 热路径；故
 * `getLineMarkerInfo` 只有一行 `= null`，全部工作在 [collectSlowLineMarkers]（慢趟）。
 *
 * ## 与调用行既有预览图标的锚点互斥
 *
 * 同锚点（方法名 leaf）的其它 provider 都要求「被调方法有方法体」（iBatis 调用处预览
 * `IbatisCallSitePreviewLineMarkerProvider` / HQL 透传 `HqlForwardedCallSiteGutterLineMarkerProvider`），
 * 而 Mapper 接口方法恒无方法体（JDK 动态代理），两条判据天然互斥、不会在同一行叠双图标。
 *
 * 注册见 `plugin.xml` 的 `<codeInsight.lineMarkerProvider language="JAVA" …/>`（紧跟
 * `MapperJavaToXmlLineMarkerProvider` 之后），不声明任何私有 keyboard-shortcut / mouse-shortcut。
 */
class MapperCallSiteToXmlLineMarkerProvider : LineMarkerProvider {

    /** 快路径恒 null（性能红线）：全部判定在慢趟（见类 KDoc「只用慢趟」）。 */
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? = null

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>,
    ) {
        if (elements.isEmpty()) return
        val gutterState = runCatching { PluginSettings.getInstance().state }.getOrNull()
        // 新开关默认关：必须**显式读到 true**（state 不可读时不得产出——默认关是硬要求）
        if (gutterState == null || !gutterState.callSiteNavIconEnabled) return
        if (!gutterState.showGutterIcon) return
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return
        val project = elements.first().project
        if (isDumbProvider(project)) return
        // 竞品不让位（T-CallSiteNavYieldExempt）：竞品在调用行不画图标，共用让位门只会把图标白白藏掉
        for (element in elements) {
            createMarker(element)?.let(result::add)
        }
    }

    /** 一个叶子元素 → 至多一枚调用处跳转图标（不是 Mapper 接口方法调用即 null）。 */
    private fun createMarker(element: PsiElement): LineMarkerInfo<*>? {
        val anchor = element as? PsiIdentifier ?: return null
        val call = callOf(anchor) ?: return null
        val method = resolveCallee(call) ?: return null
        val owner = method.containingClass ?: return null
        if (!owner.isInterface) return null
        val tags = try {
            MapperNavigationTargets.statementTagsFor(method)
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Throwable) {
            if (FatalErrors.isFatal(e)) throw e
            null
        }
        if (tags.isNullOrEmpty()) return null
        return LineMarkerInfo(
            anchor,
            anchor.textRange,
            MpvsIcons.MapperMethod,
            { MpSqlVisualizerBundle.message("gutter.mapperMethod.tooltip") },
            { _, elt -> navigateToStatement(elt) },
            GutterIconRenderer.Alignment.CENTER,
            { MpSqlVisualizerBundle.message("gutter.mapperMethod.accessible.name") },
        )
    }

    /** 调用名叶子 → 所属方法调用表达式（O(1) 结构判定，不 resolve）。 */
    private fun callOf(anchor: PsiElement): PsiMethodCallExpression? {
        val ref = anchor.parent as? PsiReferenceExpression ?: return null
        if (ref.referenceNameElement !== anchor) return null
        val call = ref.parent as? PsiMethodCallExpression ?: return null
        return call.takeIf { it.methodExpression === ref }
    }

    /** 解析被调方法；异常安静回落 null（不吞取消/致命错误）。 */
    private fun resolveCallee(call: PsiMethodCallExpression): PsiMethod? = try {
        call.resolveMethod()
    } catch (e: ProcessCanceledException) {
        throw e
    } catch (e: Throwable) {
        if (FatalErrors.isFatal(e)) throw e
        null
    }

    /** 点击 → 重做解析 → 跳到对应 XML 语句 `id` 文本（与 Ctrl+B 落点同口径）。 */
    private fun navigateToStatement(elt: PsiElement) {
        val call = callOf(elt) ?: return
        val project = elt.project
        val target: Triple<VirtualFile, Int, Int>? = try {
            computeReadAction<Triple<VirtualFile, Int, Int>?, RuntimeException> {
                val method = resolveCallee(call) ?: return@computeReadAction null
                val tag = MapperNavigationTargets.statementTagsFor(method).firstOrNull()
                    ?: return@computeReadAction null
                val anchor = MapperNavigationTargets.statementAnchor(tag)
                val file = anchor.containingFile ?: return@computeReadAction null
                val virtualFile = file.virtualFile?.takeIf { it.isValid } ?: return@computeReadAction null
                val document = PsiDocumentManager.getInstance(project).getDocument(file)
                    ?: return@computeReadAction Triple(virtualFile, 0, 0)
                val offset = anchor.textRange.startOffset.coerceIn(0, document.textLength)
                val line = document.getLineNumber(offset)
                Triple(virtualFile, line, offset - document.getLineStartOffset(line))
            }
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Throwable) {
            if (FatalErrors.isFatal(e)) throw e
            null
        }
        if (target == null) return
        OpenFileDescriptor(project, target.first, target.second, target.third).navigate(true)
    }

    companion object {
        /** 测试缝：dumb 判定（生产＝`DumbService.isDumb`），与 `MapperXmlToJavaLineMarkerProvider` 同形态。 */
        internal var isDumbProvider: (Project) -> Boolean = { project ->
            runCatching { DumbService.isDumb(project) }.getOrDefault(false)
        }
    }
}
