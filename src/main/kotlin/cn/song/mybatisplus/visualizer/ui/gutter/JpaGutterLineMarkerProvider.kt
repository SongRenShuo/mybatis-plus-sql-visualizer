package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.converter.jpa.JpaCrudOperationConverter
import cn.song.mybatisplus.visualizer.converter.jpa.JpaQueryEnhancer
import cn.song.mybatisplus.visualizer.converter.jpa.QueryByExampleConverter
import cn.song.mybatisplus.visualizer.converter.jpa.SpecificationQueryConverter
import cn.song.mybatisplus.visualizer.psi.ArgResolver
import cn.song.mybatisplus.visualizer.psi.jpa.DerivedMethodLocator
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryLocator
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import java.awt.event.MouseEvent
import javax.swing.Icon

private val JPA_SQL_PREVIEW_ICON: Icon =
    IconLoader.getIcon("/icons/sqlGutter.svg", JpaGutterLineMarkerProvider::class.java)

/**
 * JPA Repository 推导查询 gutter 预览图标（F-14 阶段四）：Repository 接口中的推导方法名
 * （如 `findByLastName`）所在行显示预览图标，点击弹出 SQL 预览。
 *
 * **性能红线**：快速路径只做 O(1) 语法判定——leaf 锚点为 PsiMethod 名称 identifier，
 * 检查 containing class 是否为 Repository 接口 + 方法名是否包含 `By` 关键字。
 * 完整解析（PartTree 转换）仅在点击时走 [SqlPreviewService.previewAsync] 后台线程。
 *
 * T-J5/T-J20/T-J16 增补锚点（最小改动，同图标同导航）：
 *  - **executor/QBE 调用锚点**：`userRepository.findAll(spec)` / `findOne(example)` 等
 *    JpaSpecificationExecutor / QueryByExampleExecutor 家族调用处——仅补 [JpaCrudOperationConverter.crudAnchorMethodNames]
 *    **不在**名单的方法名（findOne/exists/findBy；findAll/count/delete 已由 SqlGutterLineMarkerProvider
 *    场景 E 承载且点击统一落 preview() 的 Specification/QBE 前置分支，此处重复标注会产生双图标，
 *    T-GutterDedup 教训）；receiver 家族判定与转换同源（宁可无图标，不可死图标）。
 *  - **@Procedure 方法声明锚点**（T-J16）：Repository 接口中标注 @Procedure 的方法名。
 *  - T-J9 调用点反查（派生/@Query 方法的 service 层调用处）**刻意不做** gutter——反查需
 *    resolve + 类型链判定，超出快速路径预算，动作/快捷键路径（ConvertToSqlAction）承载。
 *  - **T-MSW Map 参数后缀查询调用锚点**：`userRepository.findAllByParams(params)` /
 *    `deleteByParams(map)` / `updateByParams(map)` 等（后缀算子族见
 *    [cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOperator]）。方法名门控与既有家族**互斥**
 *    （见 [isMapParamsAnchorName]），`findAll(map)` 由 crud 名单的场景 E 承载、`findAll(spec)`
 *    由 executor 分支承载，同名方法不会双图标。
 *
 * **T-PerfSweep36 券03（快趟/点击链分工）**：Map 参数分支此前的完整判定
 * [cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryLocator.isAnchor] 在快趟内对每个实参跑
 * [cn.song.mybatisplus.visualizer.psi.ArgResolver.resolveMapLiteral]（变量实参 = resolve +
 * initializer 递归 + 块内 put 回扫）与 classifyArgument 的 `PsiClassType.resolve()`——快趟内做
 * resolve 属红线边缘（性能分析第十一期 §5.2 #2）。收口后快趟只付两层前门（方法名互斥 +
 * [ArgResolver.looksLikeMapArgument] 零 resolve 文本判定），`isAnchor` 级完整判定留给**点击链**
 * （[JpaGutterNavigationHandler] → `SqlPreviewService.previewMapParams` →
 * `MapParamsQueryLocator.locate`，原路径不动，预览池线程不受影响）。快趟 ② 层是「形似」判定，
 * 宁可漏判去点击链补判、不在快趟误付 resolve（计划 T6 保守方向）。
 *
 * **2026-12-14 真机验收回归修复**：② 层对变量实参只做名字词根门时，`String paramStr` 这类
 * 名字巧合会被放行 → 快趟出图标、点击链 locate 拿不到 SQL → **死图标**。现补一级「声明类型
 * 文本门」（零 resolve，见 [ArgResolver.looksLikeMapArgument] 形态 4 KDoc）。
 */
class JpaGutterLineMarkerProvider : LineMarkerProvider {

    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        // 【去重关键】LineMarker 框架对 PSI 树的每个叶子元素回调本方法。
        // 必须锚定在方法名 PsiIdentifier 上——仅当 element 是方法的名称 token 时才创建 marker，
        // 避免方法声明内的每个叶子（返回类型、参数名、关键字等）都产生重复图标。
        if (element !is PsiIdentifier) return null
        // F36（T-PerfSweep16）：单次取 state，总闸与组显隐共用（原 gutterEnabled + enabledFor
        // 双路径每到达元素 3 次 app 级查找收敛为 1 次）
        val gutterState = runCatching { PluginSettings.getInstance().state }.getOrNull()
        if (gutterState != null && !gutterState.showGutterIcon) return null
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return null // R2 分组显隐

        // T-J16：@Procedure 方法声明锚点（Repository 接口方法名 identifier）
        val method = PsiTreeUtil.getParentOfType(element, PsiMethod::class.java)
        if (method != null && method.nameIdentifier === element &&
            JpaQueryEnhancer.procedureInfo(method) != null
        ) {
            return LineMarkerInfo(
                element,
                element.textRange,
                JPA_SQL_PREVIEW_ICON,
                { MpSqlVisualizerBundle.message("gutter.jpa.tooltip") },
                JpaGutterNavigationHandler,
                GutterIconRenderer.Alignment.CENTER,
                { MpSqlVisualizerBundle.message("gutter.jpa.accessible.name") },
            )
        }

        // 既有：Repository 接口内的派生方法名锚点——避免普通类手写方法（如业务 DAO 的
        // `deleteByDbHelper`）被误判为 JPA 派生查询而显示错误图标（触发 previewDerivedQuery 返回 null）
        // M38.1（负例回归集实证）：派生查询只存在于 Repository 接口——[DerivedMethodLocator.isRepositoryMethod]
        // 的宿主判定含「接口名以 Repository 结尾」启发式路径，未 extends 任何 Repository 基类型的同名接口
        // 会被放行，故此处再加一层文本级守卫 [isInRepositoryInterface] 收紧（普通类里 PartTree 形态的方法名
        // `findByXxx` 与 `UserRepository` 裸接口均不得标锚——Flex-Helper「图标误显示」同款差评源）。
        // **不做全锚点前置守卫**：T-J5/T-J20 executor/QBE 锚点锚在 service 层调用处，宿主类本就不是
        // Repository 接口，前置守卫会把它们一并打死。
        if (method != null && method.nameIdentifier === element &&
            isInRepositoryInterface(method) &&
            DerivedMethodLocator.isRepositoryMethod(method)
        ) {
            return LineMarkerInfo(
                element,
                element.textRange,
                JPA_SQL_PREVIEW_ICON,
                { MpSqlVisualizerBundle.message("gutter.jpa.tooltip") },
                JpaGutterNavigationHandler,
                GutterIconRenderer.Alignment.CENTER,
                { MpSqlVisualizerBundle.message("gutter.jpa.accessible.name") },
            )
        }

        // T-J5/T-J20：executor/QBE 调用锚点（`userRepository.findAll(spec)` 调用处的方法名 identifier）。
        // 先按方法名做 O(1) 门控（且排除场景 E 已覆盖的 crud 名单，防双图标），再做 receiver 家族判定
        // （场景 E 同款微秒级 resolve 例外）。
        val call = PsiTreeUtil.getParentOfType(element, PsiMethodCallExpression::class.java, false)
        if (call != null && call.methodExpression.referenceNameElement === element &&
            isExecutorAnchorMethodName(call.methodExpression.referenceName) &&
            (SpecificationQueryConverter.isSpecificationExecutorCall(call) || QueryByExampleConverter.isExampleCall(call))
        ) {
            return LineMarkerInfo(
                element,
                element.textRange,
                JPA_SQL_PREVIEW_ICON,
                { MpSqlVisualizerBundle.message("gutter.jpa.tooltip") },
                JpaGutterNavigationHandler,
                GutterIconRenderer.Alignment.CENTER,
                { MpSqlVisualizerBundle.message("gutter.jpa.accessible.name") },
            )
        }

        // T-MSW：Map 参数后缀查询调用锚点（`userRepository.findAllByParams(params)` /
        // `deleteByParams(map)` / `updateByParams(map)` 等）。门控分两层，顺序即成本顺序：
        //  ① 名字级互斥（[isMapParamsAnchorName]，纯 O(1) 集合判定，零 resolve）；
        //  ② [ArgResolver.looksLikeMapArgument]——实参「Map 形态」零 resolve 文本判定
        //     （T-PerfSweep36 券03：零 resolve、零类型推断，判据与 resolveMapLiteral 同源；
        //     变量实参 = 名字词根门 + 声明类型文本门，真机验收回归修复 2026-12-14；
        //     非 Map 形态在 ①/② 任一层即被拒，普通 CRUD/派生调用零额外开销）。
        // 完整判定（resolveMapLiteral 变量追踪 + classifyArgument 的 PsiClassType.resolve）**不进快趟**
        // ——留给点击链：锚点出标记后点击经 [JpaGutterNavigationHandler] →
        // `SqlPreviewService.previewMapParams` → [MapParamsQueryLocator.locate]（原路径不动）。
        // 快趟 ② 层只是「形似」判定：判据拿不到证据时按保守方向**拒**（宁可漏判去点击链补判，
        // 不在快趟误付 resolve，也不出点了没反应的死图标——计划 T6 保守方向）。
        if (call != null && call.methodExpression.referenceNameElement === element &&
            isMapParamsAnchorName(call.methodExpression.referenceName) &&
            ArgResolver.looksLikeMapArgument(call.argumentList.expressions.firstOrNull())
        ) {
            return LineMarkerInfo(
                element,
                element.textRange,
                JPA_SQL_PREVIEW_ICON,
                { MpSqlVisualizerBundle.message("gutter.jpa.tooltip") },
                JpaGutterNavigationHandler,
                GutterIconRenderer.Alignment.CENTER,
                { MpSqlVisualizerBundle.message("gutter.jpa.accessible.name") },
            )
        }
        return null
    }

    /**
     * executor/QBE 调用锚点的方法名门控：
     * 在 Specification/QBE 家族方法名并集内、且**不在** [JpaCrudOperationConverter.crudAnchorMethodNames]
     * （后者由 SqlGutterLineMarkerProvider 场景 E 承载，重复标注=双图标）。
     */
    private fun isExecutorAnchorMethodName(name: String?): Boolean {
        if (name == null) return false
        if (name in JpaCrudOperationConverter.crudAnchorMethodNames) return false
        return name in SpecificationQueryConverter.EXECUTOR_METHODS || name in QueryByExampleConverter.EXAMPLE_METHODS
    }

    /**
     * T-MSW：Map 参数锚点的**名字级互斥**判定（零 resolve，纯 O(1) 集合判定）。
     *
     * 与两个既有家族严格让位，保证同一调用行只有一个图标：
     *  - executor/QBE 分支（`findOne/…` 等）已承载的名字 → 让位；
     *  - [JpaCrudOperationConverter.crudAnchorMethodNames] 由 `SqlGutterLineMarkerProvider` 场景 E 承载
     *    → 让位。**`findAll(map)` 正落在这里**：图标由场景 E 提供，点击经
     *    `SqlPreviewService.preview()` 的 Map 参数前置分支得到后缀 SQL（不是全表 SELECT）；
     *    而 `findAll(spec)` 的实参不是 Map（`isAnchor` 为 false），两条形态各自只有一个图标、互不串味。
     *
     * 名字放行后仍要过 [ArgResolver.looksLikeMapArgument]（实参 Map 形态文本判定，T-PerfSweep36
     * 券03 起）才算锚点；resolve 级完整判定（resolveMapLiteral + 后缀合法性）留给点击链。
     */
    private fun isMapParamsAnchorName(name: String?): Boolean {
        // T-MSW：名字必须在 Map 参数封装的锚点名单内（与 locator 同源），
        // 不能只做「不在 executor/crud 名单」的反向放行——否则任意方法名都会进入下一层 resolve。
        if (!MapParamsQueryLocator.isMapParamsMethodName(name)) return false
        if (isExecutorAnchorMethodName(name)) return false
        return name !in JpaCrudOperationConverter.crudAnchorMethodNames
    }

    /**
     * 方法所在类是否为 Repository 接口（M38.1，文本级 O(1)——无 resolve，符合性能红线）：
     * 接口 + extends 类型名含 "Repository"（JpaRepository/CrudRepository/PagingAndSortingRepository 等）。
     * fixture 中的红色声明（接口 extends 未 resolve 的类）同样按文本命中。
     */
    private fun isInRepositoryInterface(method: PsiMethod): Boolean {
        val containingClass = method.containingClass ?: return false
        if (!containingClass.isInterface) return false
        val extendsList = containingClass.extendsList ?: return false
        return extendsList.referencedTypes.any {
            (it as? com.intellij.psi.PsiClassType)?.className?.contains("Repository") == true
        }
    }

    /**
     * 导航处理：@Query 方法走 JPQL 路径，纯派生查询走 PartTree 路径；
     * @Procedure 方法走存储过程路径（T-J16）；executor/QBE 调用锚点走对应转换器（T-J5/T-J20）。
     * 注意：某些方法可能同时满足两者（如 findByMinAmount 有 @Query 且方法名匹配派生查询），
     * 此时必须走 JPQL 路径——@Query 注解的 SQL 才是用户意图。
     */
    private object JpaGutterNavigationHandler : GutterIconNavigationHandler<PsiElement> {
        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val project: Project = elt.project
            val service = project.getService(SqlPreviewService::class.java)

            // T-J5/T-J20：executor/QBE 调用锚点优先（锚点在调用处，无声明方法上下文）
            val call = PsiTreeUtil.getParentOfType(elt, PsiMethodCallExpression::class.java, false)
            if (call != null && call.methodExpression.referenceNameElement === elt) {
                val resultProvider = {
                    // T-MSW：Map 参数后缀查询优先（非 Map 锚点返回 null，逐级回落既有 spec/QBE 链——
                    // 三者锚点同族、判据互斥，不新增分发分支也不改动既有优先级语义）
                    service.previewMapParams(elt)
                        ?: service.previewSpecification(elt)
                        ?: service.previewQueryByExample(elt)
                }
                SqlPreviewService.previewAsync(project, resultProvider) { result ->
                    SqlPreviewService.showResult(project, result)
                }
                return
            }

            val method = PsiTreeUtil.getParentOfType(elt, PsiMethod::class.java, false) ?: return
            // T-J16：@Procedure 方法 → 存储过程 CALL 预览
            if (JpaQueryEnhancer.procedureInfo(method) != null) {
                SqlPreviewService.previewAsync(project, { service.previewProcedure(method) }) { result ->
                    SqlPreviewService.showResult(project, result)
                }
                return
            }
            if (cn.song.mybatisplus.visualizer.psi.jpa.JpqlQueryLocator.hasQueryAnnotation(method)) {
                SqlPreviewService.previewAsync(project, { service.previewJpql(method) }) { result ->
                    SqlPreviewService.showResult(project, result)
                }
            } else {
                SqlPreviewService.previewAsync(project, { service.previewDerivedQuery(method) }) { result ->
                    SqlPreviewService.showResult(project, result)
                }
            }
        }
    }
}
