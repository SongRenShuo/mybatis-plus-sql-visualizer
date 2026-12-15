package cn.song.mybatisplus.visualizer.actions

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.psi.KtDaoHqlTextDetector
import cn.song.mybatisplus.visualizer.psi.KtWrapperDetector
import cn.song.mybatisplus.visualizer.psi.WrapperLocator
import cn.song.mybatisplus.visualizer.psi.jpa.CriteriaQueryLocator
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import cn.song.mybatisplus.visualizer.psi.jpa.DerivedMethodLocator
import cn.song.mybatisplus.visualizer.psi.jpa.HqlQueryLocator
import cn.song.mybatisplus.visualizer.psi.jpa.JpqlQueryLocator
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryLocator
import cn.song.mybatisplus.visualizer.psi.jpa.NamedQueryLocator
import cn.song.mybatisplus.visualizer.psource.JdbcTemplateSqlLocator
import cn.song.mybatisplus.visualizer.psource.JdbcTemplateSqlPreviewService
import cn.song.mybatisplus.visualizer.ui.AnnotationSqlPreviewService
import cn.song.mybatisplus.visualizer.ui.PagesXmlPreviewService
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.ui.SqlSelectionDialog
import cn.song.mybatisplus.visualizer.ui.XmlInlineSqlPreviewService
import cn.song.mybatisplus.visualizer.ui.XmlPreviewService
import cn.song.mybatisplus.visualizer.ui.highlight.SqlCompletionContext
import cn.song.mybatisplus.visualizer.ui.XmlSqlCompletionContextResolver
import cn.song.mybatisplus.visualizer.ui.gutter.IbatisCallTarget
import cn.song.mybatisplus.visualizer.ui.gutter.IbatisCallTargets
import cn.song.mybatisplus.visualizer.ui.gutter.IbatisStatementPreview
import cn.song.mybatisplus.visualizer.ui.gutter.IbatisXmlGutterLineMarkerProvider
import cn.song.mybatisplus.visualizer.ui.gutter.PagesXmlGutterLineMarkerProvider
import cn.song.mybatisplus.visualizer.ui.gutter.StringSqlMethodGutterLineMarkerProvider
import cn.song.mybatisplus.visualizer.ui.gutter.XmlInlineSqlGutterLineMarkerProvider
import cn.song.mybatisplus.visualizer.ui.gutter.XmlSqlGutterLineMarkerProvider
import cn.song.mybatisplus.visualizer.ui.nav.MapperNavigationTargets
import cn.song.mybatisplus.visualizer.xml.XmlInlineSqlDetector
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag

/**
 * 转换 Action（M3-02，F-04 右键菜单 + F-05 快捷键）。
 *
 * 触发方式（plugin.xml 注册）：
 *  - 编辑器右键菜单：EditorPopupMenu → "MP-SQL-Preview → Convert to SQL"
 *  - 快捷键：默认 `Ctrl+Alt+S`（Windows/Linux）/ `Cmd+Option+S`（macOS）
 *
 * 行为（T-M23.7）：
 *  - **选择代码块**（selection 非空）→ 扫描选择区内全部 Wrapper 链首：0 个 → 未找到提示；
 *    1 个 → 直接预览；多个 → [SqlSelectionDialog] 选择后预览；
 *  - 光标处 → 取光标 PSI 元素 → [SqlPreviewService.preview]（内部定位增强：eq/list 调用处也可触发）。
 * 未找到 Wrapper 时给出友好提示，不抛异常。
 */
class ConvertToSqlAction : AnAction() {

    @Suppress("DEPRECATION") // T-M52：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.PSI_FILE) ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return

        // F-46：当前代码位置（文件名:行号），来源列默认值（XML/Java 共用）
        val sourceLocation = "${file.name}:${editor.document.getLineNumber(editor.caretModel.offset) + 1}"

        // T-ErrorLocate T-EL-03：登记可解析源锚点（文件+0 基行），执行失败时错误定位动作消费。
        // 单槽按项目覆盖（预览弹窗每项目至多一个，同刻只有一个错误面板可定位）。
        runCatching {
            file.virtualFile?.let { vf ->
                val line0 = editor.document.getLineNumber(editor.caretModel.offset)
                project.getService(SqlPreviewService::class.java).lastPreviewSourceAnchor =
                    SqlPreviewService.SourceAnchor(vf, line0)
            }
        }

        // T-M24-04：XML mapper 文件 → 预览光标所在语句（不在语句内 → 首个语句）
        // T-M29.6：选择区优先——选中段落内多条语句时弹选择栏（与 Java 选择区候选交互一致）
        // F-45：<pages> XML 文件 → maintainPage 预览
        if (file is XmlFile) {
            val rootTag = file.rootTag
            if (rootTag?.name == "pages") {
                val selectionModel = editor.selectionModel
                if (selectionModel.hasSelection()) {
                    previewPagesSelection(project, file, editor, selectionModel.selectionStart, selectionModel.selectionEnd)
                } else {
                    previewPagesStatement(project, file, editor)
                }
                return
            }
            val selectionModel = editor.selectionModel
            if (selectionModel.hasSelection()) {
                previewXmlSelection(project, file, editor, selectionModel.selectionStart, selectionModel.selectionEnd, sourceLocation)
            } else {
                previewXmlStatement(project, file, editor, sourceLocation)
            }
            return
        }

        val service = project.getService(SqlPreviewService::class.java)

        // 分支 A（T-M23.7）：选择代码块 → 扫描选择区内 SQL 候选（wrapper 链首 + 批量方法），0/1/多分发
        val selectionModel = editor.selectionModel
        if (selectionModel.hasSelection()) {
            val selStart = selectionModel.selectionStart
            val selEnd = selectionModel.selectionEnd
            ApplicationManager.getApplication().executeOnPooledThread {
                // T-M23.8 增量修复（EDT 慢操作）：候选扫描 + 弹窗显示文本（摘要/行文本，含 PSI 解析）
                // 一并后台 ReadAction 预计算——SqlSelectionDialog 构造只做纯 UI 渲染（EDT 上 PSI 解析
                // 会被 2025.3+ SlowOperations 守卫禁止，实测 SEVERE "Slow operations are prohibited on EDT"）
                val payload = try {
                    ReadAction.compute<Triple<List<PsiMethodCallExpression>, List<SqlSelectionDialog.Row>, Boolean>, Throwable> {
                        val heads = WrapperLocator.sqlCandidatesInRange(file, selStart, selEnd)
                        Triple(
                            heads,
                            heads.map { head ->
                                SqlSelectionDialog.Row.of(
                                    WrapperLocator.sqlCandidateSummary(head),
                                    WrapperLocator.sqlCandidateLineText(head),
                                )
                            },
                            kotlinWrapperUnavailableInRange(file, selStart, selEnd),
                        )
                    }
                } catch (t: Throwable) {
                    Triple(emptyList(), emptyList(), false)
                }
                val (chainHeads, displayTexts, kotlinWrapperUnavailable) = payload
                ApplicationManager.getApplication().invokeLater {
                    if (project.isDisposed) return@invokeLater
                    when (chainHeads.size) {
                        // T-M29.6：选择区内无 Wrapper 候选 → 回落选择区内 SQL 注解候选（0/1/多分发）
                        0 -> showAnnotationSelectionCandidates(
                            project, file, editor, selStart, selEnd, sourceLocation,
                            onEmpty = if (kotlinWrapperUnavailable) ({ notifyKotlinWrapperUnavailable(project) }) else null,
                        )
                        1 -> preview(service, chainHeads[0], project, sourceLocation)
                        else -> SqlSelectionDialog(project, chainHeads, displayTexts) { head ->
                            // T-M23.8：选中确定 → 编辑器定位（光标到行首 + 滚动居中 + 整行选中）→ 预览 SQL
                            locateEditorTo(editor, head)
                            preview(service, head, project, sourceLocation)
                        }.show()
                    }
                }
            }
            return
        }

        // 分支 B（现状）：光标处定位（内部增强：eq/list 调用处同样可触发）
        val offset = editor.caretModel.offset
        val element = resolveCaretElement(project, file, offset) ?: return

        // T-M25-03：光标在 MyBatis SQL 注解内 → 注解预览（@Select/@Update/Provider 族）
        val annotation = PsiTreeUtil.getParentOfType(element, PsiAnnotation::class.java, false)
        if (annotation != null && AnnotationSqlPreviewService.isSqlAnnotation(annotation)) {
            previewSqlAnnotation(project, annotation, sourceLocation)
            return
        }

        // PSI 转换在后台线程执行（EDT 上慢操作会被 2025.3+ 禁止），回调在 EDT 渲染
        val wrapperContext = java.util.concurrent.atomic.AtomicReference<cn.song.mybatisplus.visualizer.context.PreviewSourceContext?>()
        val kotlinWrapperUnavailable = java.util.concurrent.atomic.AtomicBoolean(false)
        // T-PreviewFallbackEdtSlowOps（2026-11-26 真机 SEVERE「Slow operations are prohibited on EDT」，
        // 平台点名本动作）：Mapper XML 兜底的锚点解析走自定义 fileBasedIndex
        // （`MapperNamespaceIndex` → `FileBasedIndex.getContainingFiles`），必须在 compute 块（BGT +
        // ReadAction）里做；放到下面的 onResult 回调里就是在 EDT 上查索引。回调只消费这里的预解析结果。
        val mapperXmlTags = java.util.concurrent.atomic.AtomicReference<List<XmlTag>>(emptyList())
        // T-PerfSweep34 券01（2026-11-26 第十一期性能调研 §4.1）：L110 只修了九条兜底里的第一条
        // （Mapper XML），第 8 条 tryJpaFallback 的第 6 步仍在 EDT 上同步跑
        // `previewRepositoryDeclaration` → JpaEntityResolver.resolve → HibernateNamingConfigProbe
        // （FilenameIndex 索引查询 + readText 读盘），与 L110 是同一回调、同一类操作。此处前置到
        // compute 块：回调只消费结果。该预计算不记历史（computeRepositoryDeclaration 无副作用），
        // 历史由回调在确认展示时补记。
        val repositoryDeclaration =
            java.util.concurrent.atomic.AtomicReference<SqlPreviewService.RepositoryDeclarationProbe?>(null)
        SqlPreviewService.previewAsync(project, {
            kotlinWrapperUnavailable.set(kotlinWrapperUnavailableAt(file, offset))
            val context = service.resolveWrapperSourceContext(element)
            wrapperContext.set(context)
            val result = try {
                service.preview(element, context)
            } catch (t: Throwable) {
                // compute 抛错时回调仍会走兜底链（既有语义）——异常分支同样要备料，
                // 否则 XML 档/Repository 档会在"预览计算失败"这条路径上静默失效。
                mapperXmlTags.set(mapperXmlTagsFor(element))
                repositoryDeclaration.set(probeRepositoryDeclaration(service, element))
                throw t
            }
            // 只有 Wrapper 链未命中才需要兜底锚点：命中路径零额外索引查询。
            if (result == null) {
                mapperXmlTags.set(mapperXmlTagsFor(element))
                repositoryDeclaration.set(probeRepositoryDeclaration(service, element))
            }
            result
        }) onResult@{ result ->
            // T2（FR-0061 / A1）：compute 在 BGT 开始，onResult 经 invokeLater 回 EDT；这段窗口里
            // 编辑器重解析可能把捕获的 PSI 打掉。9 条 fallback 与末尾候选列表都读这些锚点，
            // 故只在入口统一复核一次——失效即可见归因后退出，绝不带着死 PSI 继续走链。
            if (!previewAnchorsValid(element, file, mapperXmlTags.get(), repositoryDeclaration.get())) {
                notifySourceChanged(project)
                return@onResult
            }
            if (result != null) {
                // 统一展示入口（M10-03）：按显示方式（F-16）弹窗 / 工具窗口 / 两者
                SqlPreviewService.showResult(project, result, sourceLocation, wrapperContext.get())
            } else if (!tryMapperXmlMethodFallback(project, mapperXmlTags.get(), sourceLocation)
                && !tryMapperAnnotationMethodFallback(project, element, sourceLocation)
                && !tryIbatisCallFallback(project, element, sourceLocation)
                && !tryIbatisMethodFallback(project, element, sourceLocation)
                && !tryHqlFallback(service, project, element, sourceLocation)
                && !tryNamedQueryFallback(service, project, element, sourceLocation)
                && !tryJdbcTemplateFallback(project, element, sourceLocation)
                && !tryJpaFallback(service, project, element, repositoryDeclaration.get(), sourceLocation)
                && !tryMethodBodyStringSqlFallback(project, element, sourceLocation)) {
                // 均未命中 → 回落文件级 SQL 注解候选（M26-A，Mapper 接口场景）
                showAnnotationCandidates(
                    project, file, editor, sourceLocation,
                    onEmpty = if (kotlinWrapperUnavailable.get()) ({ notifyKotlinWrapperUnavailable(project) }) else null,
                )
            }
            // 任一 tryXxxFallback 返回 true 时已在内部触发预览 + showResult，无需额外操作
        }
    }

    /**
     * T2（FR-0061 / A1）：`onResult` 入口的统一 PSI 有效性门。
     *
     * 覆盖 compute 开始时捕获、回调里实际会被读的四组锚点：光标元素、宿主文件、Mapper XML
     * 预解析的 `XmlTag`、Repository 声明行探针的 anchor。任一失效即整条反馈链停工——
     * 与其让 9 条 fallback 各自在死 PSI 上抛 `PsiInvalidElementAccessException`，不如一次判定。
     * Java / Kotlin 的 PSI 元素都实现 `PsiElement.isValid`，无需按语言分支。
     *
     * [beforePreviewResultForTest] 是测试缝：在复核**之前**注入源码变更，稳定模拟
     * 「compute 完成 → EDT 回调」之间发生重解析的时序；生产路径为 null（零开销）。
     */
    internal fun previewAnchorsValid(
        element: PsiElement,
        file: PsiFile,
        mapperXmlTags: List<XmlTag>,
        repositoryDeclaration: SqlPreviewService.RepositoryDeclarationProbe?,
    ): Boolean {
        beforePreviewResultForTest?.invoke()
        return element.isValid &&
            file.isValid &&
            mapperXmlTags.all { it.isValid } &&
            (repositoryDeclaration?.anchor?.isValid ?: true)
    }

    /**
     * Mapper XML 兜底的锚点：光标处接口方法 → 同 namespace XML 里的同名语句（含 `databaseId` 变体）。
     *
     * **只许在后台线程的 ReadAction 内调用**：解析走自定义 fileBasedIndex
     * （`MapperNamespaceIndex.getMapperXmlFiles` → `FileBasedIndex.getContainingFiles`），EDT 上调它
     * 就是 `SlowOperations` 断言源（2026-11-26 真机 SEVERE，见
     * `20261126-1514-T-PreviewFallbackEdtSlowOps` 计划）。非 fatal 异常吞成空表——尤其
     * `IndexNotReadyException` 不得冒泡到 `previewAsync`（它会把「预览无命中」变成 runWhenSmart
     * 重试，改变语义）。
     *
     * `internal` 供测试直调（无 UI 副作用）。
     */
    internal fun mapperXmlTagsFor(element: PsiElement): List<XmlTag> = try {
        MapperNavigationTargets.nearestMapperMethod(element)
            ?.let { MapperNavigationTargets.statementTagsFor(it) }
            ?: emptyList()
    } catch (t: Throwable) {
        if (cn.song.mybatisplus.visualizer.util.FatalErrors.isFatal(t)) throw t
        emptyList()
    }

    /**
     * Mapper XML 绑定兜底（T-MapperMethodSqlPreview，2026-11-26）：光标在 Mapper **接口方法**上
     * （方法名、参数、返回类型任意位置）→ 该方法在同 namespace XML 中的语句预览。
     *
     * 与方法行预览图标同源：定位走 [MapperNavigationTargets.statementTagsFor]（接口判定 + 同名语句，
     * 含 `databaseId` 变体），渲染走 [XmlSqlGutterLineMarkerProvider.previewStatementTag]（与 XML
     * 语句行点击、gutter 图标点击逐字节一致）。单条直接预览；多方言变体弹选择器；无 XML 语句
     * 返回 false 继续回落（注解候选 / 通用未找到），不出错源提示。
     *
     * 排在 fallback 链首位：iBatis / JDBC / HQL 等家族的判据都看方法体或调用形态，对无 body 的
     * Mapper 接口方法本来就不命中，顺序不改变它们的行为；MyBatis XML 绑定语义最直接。
     *
     * `tags` 是 [mapperXmlTagsFor] 在 `previewAsync` 的 compute 块里预解析的结果——本函数只做分发
     * （单条直预览 / 多变体弹选择器），不查索引（T-PreviewFallbackEdtSlowOps）。
     */
    private fun tryMapperXmlMethodFallback(project: Project, tags: List<XmlTag>, sourceLocation: String?): Boolean =
        // 分发（0 未找到 / 1 直出 / 多弹选择器）与 Mapper 方法行预览图标**共用一份实现**
        // （A5 任务 C：`XmlSqlGutterLineMarkerProvider.previewStatementTags`）——此前图标侧是
        // `firstOrNull()`，结构上永不弹选择器，同 id 的 `databaseId` 变体永远渲染默认版。
        XmlSqlGutterLineMarkerProvider.previewStatementTags(project, tags, sourceLocation)

    /**
     * Mapper 注解绑定兜底（T-MapperPreviewDedupAndAnnotationShortcut，2026-11-26 用户报障）：
     * 光标停在带 SQL 注解的方法声明处（方法名 / 参数 / 返回类型 / 方法 JavaDoc）→ 直接预览
     * **该方法自己的**注解 SQL。
     *
     * 此前只有「光标落在 `PsiAnnotation` 内」才直预览；停在方法行（注解在上一行）会一路回落到
     * 文件级候选列表 [showAnnotationCandidates]，用户被迫从全文件注解里挑一条。判据纯 PSI：
     * `PsiMethod.modifierList.annotations` 里首个 `isSqlAnnotation` 命中的注解；光标在方法外
     * （类体空白 / import / 字段）仍返回 false，保留列表兜底语义。
     */
    private fun tryMapperAnnotationMethodFallback(project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        val annotation = sqlAnnotationForMethod(element) ?: return false
        previewSqlAnnotation(project, annotation, sourceLocation)
        return true
    }

    /**
     * 光标所在方法上的首个 SQL 注解（无方法 / 无注解返回 null）。
     * `internal` 供测试直调（不含任何 UI 副作用）；判定与快捷键回落共用同一份。
     */
    internal fun sqlAnnotationForMethod(element: PsiElement): PsiAnnotation? {
        val method = PsiTreeUtil.getParentOfType(element, PsiMethod::class.java, false) ?: return null
        return method.modifierList.annotations.firstOrNull {
            AnnotationSqlPreviewService.isSqlAnnotation(it)
        }
    }

    /** SQL 注解预览（注解内光标与方法声明处两处共用，渲染链一份）。 */
    private fun previewSqlAnnotation(project: Project, annotation: PsiAnnotation, sourceLocation: String?) {
        val contextRef = java.util.concurrent.atomic.AtomicReference<cn.song.mybatisplus.visualizer.context.PreviewSourceContext?>()
        SqlPreviewService.previewAsync(project, {
            val context = AnnotationSqlPreviewService.resolveSourceContext(annotation, project)
            contextRef.set(context)
            AnnotationSqlPreviewService.preview(annotation, project, context)
        }) { result ->
            SqlPreviewService.showResult(project, result, sourceLocation, contextRef.get())
        }
    }

    /**
     * T-IbatisCallPreview：光标在 iBatis `SqlMapExecutor` 调用行上 → 直接预览该语句的 SQL。
     *
     * 为什么必须排在 [tryJdbcTemplateFallback] 之前：`SqlMapExecutor` 的入口名
     * （`queryForObject` / `queryForList` / `queryForMap` / `update` / `delete`）与 JDBC 模板白名单
     * 完全重叠，而 `JdbcTemplateSqlLocator` **没有** iBatis 让位门（gutter 侧那道门在
     * `JdbcTemplateSqlGutterLineMarkerProvider`）——此前该调用被 JDBC 通道认领后 `isLikelySql`
     * 拒绝、通道又已 `return true`，用户只拿到「未找到可转换的 Wrapper」（错源提示）。
     *
     * 形状门复用 [IbatisCallTargets]（内部就是 `IbatisCallYieldGate`，与 gutter 让位同一函数）；
     * 目标解析与渲染全部在 [SqlPreviewService.previewAsync] 的读权限内完成，EDT 只取字符串。
     *
     * 目标不存在时 [IbatisStatementPreview.previewResolved] 返回「语句未找到」可见失败——
     * 形状命中即认领、不回落 JDBC（标识符形态首参本来就不是 SQL）。
     */
    private fun tryIbatisCallFallback(project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        val target = IbatisCallTargets.resolve(element) ?: return false
        previewIbatisTarget(project, target, sourceLocation)
        return true
    }

    /**
     * T-IbatisCallPreview：光标在方法定义行 / 方法体任意处 → 按方法体内的 iBatis 调用出候选
     * （0 → 继续回落；1 → 直接预览；多 → [SqlSelectionDialog]）。
     *
     * 用户按快捷键时常把光标停在方法名上；不补这一档，定义行仍会落到
     * [tryMethodBodyStringSqlFallback]（`collectMethodCandidates` 同样没有 iBatis 门）→ 同一个
     * 错源提示。方法体扫描带「无引号 / 超长方法体」两道廉价预筛（[IbatisCallTargets.callsInMethod]）。
     */
    private fun tryIbatisMethodFallback(project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        val method = PsiTreeUtil.getParentOfType(element, PsiMethod::class.java, false) ?: return false
        if (method.body == null) return false
        val targets = IbatisCallTargets.callsInMethod(method)
        if (targets.isEmpty()) return false
        if (targets.size == 1) {
            previewIbatisTarget(project, targets[0], sourceLocation)
            return true
        }
        val rows = targets.map { target ->
            val line = target.call.containingFile.viewProvider.document
                ?.getLineNumber(target.call.textRange.startOffset)?.plus(1) ?: 0
            val methodName = target.call.methodExpression.referenceName ?: "?"
            SqlSelectionDialog.Row.of(
                "$methodName(\"${target.statementId}\")（第 $line 行）",
                target.call.text.trim(),
            )
        }
        SqlSelectionDialog(project, targets, rows) { selected ->
            previewIbatisTarget(project, selected, sourceLocation)
        }.show()
        return true
    }

    /** 预览一个 iBatis 调用目标（后台 ReadAction 内解析语句 + 渲染，EDT 只渲染结果）。 */
    private fun previewIbatisTarget(project: Project, target: IbatisCallTarget, sourceLocation: String?) {
        // 只把字符串带进后台块（PSI 元素不跨线程读；解析链自己持读锁）
        val statementId = target.statementId
        val ownerNamespace = target.ownerNamespace
        SqlPreviewService.previewAsync(project, {
            IbatisStatementPreview.previewResolved(project, statementId, ownerNamespace)
        }) { result ->
            SqlPreviewService.showResult(project, result, sourceLocation)
        }
    }

    /**
     * HQL 兜底（T-PreviewShortcut）：标准 HQL/JPQL 运行时字符串调用 + 自定义 DAO HQL。
     * 两定位器 locate(任意 PSI 元素) 均可从光标元素定位到宿主方法体内匹配调用，命中任一即触发预览并返回 true。
     * 与 CriteriaQuery（首参 Class/CriteriaQuery 变量）无冲突——hasStringHqlArgument 已排除。
     */
    private fun tryHqlFallback(service: SqlPreviewService, project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        // 1. 标准 HQL/JPQL：session/em.createQuery / createNativeQuery / createNamedQuery（字符串首参）
        if (HqlQueryLocator.locate(element) != null) {
            SqlPreviewService.previewAsync(project, { service.previewHql(element) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // 2. 自定义 DAO HQL：commonDao.findByQuery(...) / findByQueryUniqueResult(...) 等
        if (CustomDaoHqlLocator.locate(element) != null) {
            SqlPreviewService.previewAsync(project, { service.previewCustomDaoHql(element) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // 3. Kotlin 文件自定义 DAO HQL（T-KotlinDaoHqlShortcut）：Java locator 只接 PsiMethodCallExpression，
        //    KtCallExpression 进不去；纯文本兜底只按扩展名 + 源码文本认领，主 Action 零 Kotlin PSI 依赖。
        val kotlinInfo = KtDaoHqlTextDetector.detectAt(element.containingFile, element.textOffset)
        if (kotlinInfo != null) {
            SqlPreviewService.previewAsync(project, { service.previewCustomDaoHqlInfo(kotlinInfo, element) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        return false
    }

    /**
     * @NamedQuery 实体级兜底（T-PreviewShortcut）：光标落在实体类 @NamedQuery(...) 注解内时，
     * 反查实体类 → previewNamedQuery 转换对应命名查询的 JPQL。
     */
    private fun tryNamedQueryFallback(service: SqlPreviewService, project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        val annotation = PsiTreeUtil.getParentOfType(element, PsiAnnotation::class.java, false) ?: return false
        val simpleName = annotation.qualifiedName?.substringAfterLast('.')
            ?: annotation.nameReferenceElement?.referenceName
        if (simpleName != "NamedQuery") return false
        val cls = PsiTreeUtil.getParentOfType(annotation, PsiClass::class.java, false) ?: return false
        if (NamedQueryLocator.locate(cls).none { it.annotation === annotation }) return false
        SqlPreviewService.previewAsync(project, { service.previewNamedQuery(annotation) }) { result ->
            SqlPreviewService.showResult(project, result, sourceLocation)
        }
        return true
    }

    /**
     * JDBC 模板兜底（T-PreviewShortcut）：jdbcTemplate.queryForList / update 等 →
     * JdbcTemplateSqlPreviewService.preview（支持命名参数 / 字符串拼接）。
     *
     * T-IbatisAtShapeGate S4（错源兜底）：JDBC 通道认领后渲染失败（`isLikelySql` 拒绝——首参不是 SQL
     * 而是某种语句名）时，**再试一次 iBatis 解析**（[IbatisCallTargets.resolveIgnoringShape]，跳过形状
     * 正则、只判入口方法名 + 首参字面量）。命中才接管预览，未命中照旧落「未找到」——于是今后语句名
     * 里再出现第三种自定义字符时，也不会把「语句明明存在」的调用打成错源提示。
     * 解析在 `previewAsync` 的读锁内执行，EDT 只渲染结果。
     */
    private fun tryJdbcTemplateFallback(project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        if (JdbcTemplateSqlLocator.locate(element) != null) {
            SqlPreviewService.previewAsync(project, {
                JdbcTemplateSqlPreviewService.preview(element, project)
                    ?: IbatisCallTargets.resolveIgnoringShape(element)?.let { target ->
                        IbatisStatementPreview.previewResolvedOrNull(project, target.statementId, target.ownerNamespace)
                    }
            }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        return false
    }

    /**
     * 方法定义锚点兜底（T-DaoSql-05）：光标在方法定义名或方法体内任意非调用处，且方法体内
     * 存在字符串 SQL 调用（`beanCruder.selectList(Class, sql, ...)` 等）→ 预览方法体内候选
     * （0/1/多分发，与 [cn.song.mybatisplus.visualizer.ui.gutter.StringSqlMethodGutterLineMarkerProvider]
     * 点击共用 [cn.song.mybatisplus.visualizer.psource.JdbcTemplateSqlPreviewService.collectMethodCandidates]）。
     * 位于 JPA 回落之后、文件级注解候选之前——方法体内候选（局部）优先于文件级候选（全局）。
     */
    private fun tryMethodBodyStringSqlFallback(project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        val method = PsiTreeUtil.getParentOfType(element, PsiMethod::class.java, false) ?: return false
        if (method.body == null) return false
        StringSqlMethodGutterLineMarkerProvider.previewMethodCandidates(project, method, sourceLocation)
        return true
    }

    /**
     * JPA 回落（波次一 + T-MSW）：@Query / Map 参数后缀查询 / 派生查询 / CriteriaQuery
     * —— 命中任一即触发预览并返回 true。
     * 调用方在返回 true 后立即 return，不再走 MyBatis 注解候选回落。
     */
    private fun tryJpaFallback(
        service: SqlPreviewService,
        project: Project,
        element: PsiElement,
        repositoryDeclaration: SqlPreviewService.RepositoryDeclarationProbe?,
        sourceLocation: String?,
    ): Boolean {
        val method = PsiTreeUtil.getParentOfType(element, PsiMethod::class.java, false)
        // 1. JPA 回落：@Query（优先检查——@Query 方法即使方法名匹配派生查询模式，也走 JPQL 路径）
        if (method != null && JpqlQueryLocator.hasQueryAnnotation(method)) {
            SqlPreviewService.previewAsync(project, { service.previewJpql(method) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // 2. JPA 回落（T-MSW）：Map 参数后缀查询（`findAllByParams(params)` / `findAll(map)` /
        //    `deleteByParams(map)` / `updateByParams(map)`）。**必须排在派生查询判定之前**——
        //    `findAllByParams` / `deleteByParams` 这类方法名同样满足 PartTree 派生形态，
        //    后置会被 `previewDerivedQuery` 抢走并把 Map 实参当成单个绑定值，输出条件全丢的错误 SQL。
        //    `isAnchor` 自己完成方法名 + 实参 Map 后缀门控（非 Map 参数一律不认领），
        //    故 @Query 分支仍在其前面（有 @Query 时注解语义优先）。
        if (MapParamsQueryLocator.isAnchor(element)) {
            SqlPreviewService.previewAsync(project, { service.previewMapParams(element) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // 3. JPA 回落：派生查询（无 @Query 的方法名推导）
        if (method != null && DerivedMethodLocator.isDerivedQuery(method)) {
            SqlPreviewService.previewAsync(project, { service.previewDerivedQuery(method) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // 4. JPA 回落：CriteriaQuery
        if (CriteriaQueryLocator.locate(element) != null) {
            SqlPreviewService.previewAsync(project, { service.previewCriteriaQuery(element) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // 5. JPA 回落（T-J9 调用点锚点）：service/controller 中调用 Repository 派生/@Query/@Procedure 方法处
        if (tryRepositoryCallSiteFallback(service, project, element, sourceLocation)) return true
        // 6. JPA 回落（F-1 修复）：Repository **接口方法声明行**——`deleteAllInBatch()` 这类 bulk 形态
        //    既不在派生查询线（无 `By`、`*All` 词干白名单不放行 `InBatch`）也无调用表达式，
        //    声明行光标下零可达；此处按接口泛型解析实体后走同一条 CRUD 模板线。
        //    T-PerfSweep34 券01：实体解析（FilenameIndex 索引查询 + 读配置）已在 compute 块预计算，
        //    此处只消费 probe；位置与优先级保持原链序不变。
        if (tryRepositoryDeclarationFallback(service, project, repositoryDeclaration, sourceLocation)) return true
        return false
    }

    /**
     * T-PerfSweep34 券01：[tryRepositoryDeclarationFallback] 的 compute 块备料——
     * 前置门 + 纯计算都在 BGT 完成，返回 null 表示「这条兜底不适用」。
     *
     * **只许在后台线程的 ReadAction 内调用**：链内 `JpaEntityResolver.resolve` →
     * `HibernateNamingConfigProbe.projectUsesComponentPath` 会查 `FilenameIndex` 并 `readText`
     * 读配置文件，EDT 上调它就是 `SlowOperations` 断言源（与 L110 同型）。
     *
     * 门序与 [JpaCrudOperationConverter.convertRepositoryDeclaration] 内部一致（接口判定 →
     * 方法名名单），把「不适用」的判定提前，省掉不必要的那次索引查询。
     */
    private fun probeRepositoryDeclaration(
        service: SqlPreviewService,
        element: PsiElement,
    ): SqlPreviewService.RepositoryDeclarationProbe? {
        val method = PsiTreeUtil.getParentOfType(element, PsiMethod::class.java, false) ?: return null
        // 与 tryJpaFallback 的前五步同一口径：@Query / Map 参数 / 派生查询 / CriteriaQuery 优先，
        // 它们命中时第 6 步本就不会走到——此处提前排除，省掉白算。
        if (JpqlQueryLocator.hasQueryAnnotation(method)) return null
        if (MapParamsQueryLocator.isAnchor(element)) return null
        if (DerivedMethodLocator.isDerivedQuery(method)) return null
        if (CriteriaQueryLocator.locate(element) != null) return null
        val iface = method.containingClass ?: return null
        if (!iface.isInterface) return null
        val result = service.computeRepositoryDeclaration(method) ?: return null
        return SqlPreviewService.RepositoryDeclarationProbe(method, result)
    }

    /**
     * F-1 修复：Repository 接口**声明行**回落（[tryJpaFallback] 第 6 步）。
     *
     * 只认接口声明（实现类方法由既有路径覆盖），实体解析走 `resolveRepositoryEntityFromClass` 的
     * 严格基类判定——非 Repository 接口返回 null，不会误亮普通接口方法。
     *
     * T-PerfSweep34 券01：重活（实体解析 → 索引查询 + 读盘）已由 [probeRepositoryDeclaration]
     * 在 compute 块预计算，本函数**只消费结果**；历史记录在此补记（预计算刻意不记，避免前序
     * 兜底命中时的白算污染历史）。
     */
    private fun tryRepositoryDeclarationFallback(
        service: SqlPreviewService,
        project: Project,
        probe: SqlPreviewService.RepositoryDeclarationProbe?,
        sourceLocation: String?,
    ): Boolean {
        if (probe == null) return false
        service.recordPreviewHistory(probe.result, probe.anchor)
        SqlPreviewService.showResult(project, probe.result, sourceLocation)
        return true
    }

    /**
     * T-J9 调用点锚点（动作/快捷键路径）：光标落在 `userRepository.findByName(x)` 这类
     * Repository 方法**调用**上时，resolve 被调方法到接口声明（`call.resolveMethod()`），
     * 按声明形态分派既有预览管道：
     *  - `@Query` → [SqlPreviewService.previewJpql]；
     *  - `@Procedure` → [SqlPreviewService.previewProcedure]（T-J16）；
     *  - 派生查询 → [SqlPreviewService.previewDerivedQuery]，并把调用点实参带上——
     *    `PageRequest.of(0, 20)` / `Sort.by("id")` 静态求值内联（T-J10 全路径）。
     *
     * **边界（KDoc 文档化）**：gutter 图标不做调用点反查（声明↔调用反查需全文件扫描/索引缓存，
     * 与 gutter 快速路径性能红线冲突）——调用点预览仅通过本动作/快捷键触发；Repository 声明处
     * 图标仍由 [cn.song.mybatisplus.visualizer.ui.gutter.JpaGutterLineMarkerProvider] 承载。
     */
    private fun tryRepositoryCallSiteFallback(service: SqlPreviewService, project: Project, element: PsiElement, sourceLocation: String?): Boolean {
        val call = PsiTreeUtil.getParentOfType(element, PsiMethodCallExpression::class.java, false) ?: return false
        val resolved = runCatching { call.resolveMethod() }.getOrNull() ?: return false
        val containingClass = resolved.containingClass ?: return false
        // 只认接口声明（Repository 接口方法无方法体；实现类方法不在此回落——派生方法本就无实现）
        if (!containingClass.isInterface) return false

        // @Query 优先（与 gutter 派发一致：@Query 方法即使方法名匹配派生模式也走 JPQL 路径）
        if (JpqlQueryLocator.hasQueryAnnotation(resolved)) {
            SqlPreviewService.previewAsync(project, { service.previewJpql(resolved) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // @Procedure（T-J16）
        if (cn.song.mybatisplus.visualizer.converter.jpa.JpaQueryEnhancer.procedureInfo(resolved) != null) {
            SqlPreviewService.previewAsync(project, { service.previewProcedure(resolved) }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        // 派生查询（T-J10：调用点实参 PageRequest.of/Sort.by 静态求值）
        if (DerivedMethodLocator.isDerivedQuery(resolved)) {
            SqlPreviewService.previewAsync(project, {
                service.previewDerivedQuery(resolved, call.argumentList.expressions.toList())
            }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return true
        }
        return false
    }

    /**
     * M26-A：文件级 SQL 注解候选——收集文件内全部 @Select/@Update 等注解（0/1/多分发，
     * 仿 T-M23.7 选择区候选交互）；摘要/行文本后台 ReadAction 预计算（EDT 慢操作守卫）。
     * T-M29.6：选中确定后编辑器定位（对齐选择区候选交互）。
     */
    @Suppress("DEPRECATION") // T-M52：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
    private fun showAnnotationCandidates(
        project: Project,
        file: com.intellij.psi.PsiFile,
        editor: Editor,
        sourceLocation: String?,
        onEmpty: (() -> Unit)? = null,
    ) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val payload = try {
                ReadAction.compute<Pair<List<PsiAnnotation>, List<SqlSelectionDialog.Row>>, Throwable> {
                    val annotations = AnnotationSqlPreviewService.annotationCandidates(file)
                    annotations to annotations.map { anno ->
                        val method = PsiTreeUtil.getParentOfType(anno, PsiMethod::class.java)
                        SqlSelectionDialog.Row.of(
                            "${method?.name ?: "?"}（${anno.qualifiedName?.substringAfterLast('.')}）",
                            AnnotationSqlPreviewService.sqlSnippet(anno),
                        )
                    }
                }
            } catch (t: Throwable) {
                emptyList<PsiAnnotation>() to emptyList<SqlSelectionDialog.Row>()
            }
            val (annotations, displayTexts) = payload
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                when (annotations.size) {
                    0 -> onEmpty?.invoke() ?: SqlPreviewService.showResult(project, null, sourceLocation)
                    1 -> previewAnnotation(project, annotations[0], sourceLocation)
                    else -> SqlSelectionDialog(project, annotations, displayTexts) { selected ->
                        locateEditorTo(editor, selected)
                        previewAnnotation(project, selected, sourceLocation)
                    }.show()
                }
            }
        }
    }

    /**
     * T-M29.6：选择区内 SQL 注解候选回落——选择区内无 Wrapper 候选时扫描选择区内 SQL 注解
     * （@Select/@Update 等，startOffset 在选区范围），0/1/多分发（多条弹 [SqlSelectionDialog]，
     * 选中确定 → 编辑器定位 → 预览）；摘要/行文本后台 ReadAction 预计算（EDT 慢操作守卫，仿 M26-A）。
     */
    @Suppress("DEPRECATION") // T-M52：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
    private fun showAnnotationSelectionCandidates(
        project: Project,
        file: com.intellij.psi.PsiFile,
        editor: Editor,
        selStart: Int,
        selEnd: Int,
        sourceLocation: String? = null,
        onEmpty: (() -> Unit)? = null,
    ) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val payload = try {
                ReadAction.compute<Pair<List<PsiAnnotation>, List<SqlSelectionDialog.Row>>, Throwable> {
                    val annotations = AnnotationSqlPreviewService.annotationCandidatesInRange(file, selStart, selEnd)
                    annotations to annotations.map { anno ->
                        val method = PsiTreeUtil.getParentOfType(anno, PsiMethod::class.java)
                        SqlSelectionDialog.Row.of(
                            "${method?.name ?: "?"}（${anno.qualifiedName?.substringAfterLast('.')}）",
                            AnnotationSqlPreviewService.sqlSnippet(anno),
                        )
                    }
                }
            } catch (t: Throwable) {
                emptyList<PsiAnnotation>() to emptyList<SqlSelectionDialog.Row>()
            }
            val (annotations, displayTexts) = payload
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                when (annotations.size) {
                    0 -> onEmpty?.invoke() ?: SqlPreviewService.showResult(project, null, sourceLocation)
                    1 -> previewAnnotation(project, annotations[0], sourceLocation)
                    else -> SqlSelectionDialog(project, annotations, displayTexts) { selected ->
                        locateEditorTo(editor, selected)
                        previewAnnotation(project, selected, sourceLocation)
                    }.show()
                }
            }
        }
    }

    /** 预览单个 SQL 注解（后台转换，EDT 渲染）。 */
    private fun previewAnnotation(project: Project, annotation: PsiAnnotation, sourceLocation: String?) {
        SqlPreviewService.previewAsync(project, {
            AnnotationSqlPreviewService.preview(annotation, project)
        }) { result ->
            SqlPreviewService.showResult(project, result, sourceLocation)
        }
    }

    /**
     * T-M29.6：XML 选择区语句候选——扫描选择区内 mapper 语句（<select|insert|update|delete>，
     * startOffset 在选区范围），0/1/多分发（多条弹 [SqlSelectionDialog]，仿 Java 选择区候选交互）；
     * 摘要/行文本后台 ReadAction 预计算（EDT 慢操作守卫，仿 T-M23.8）。
     */
    @Suppress("DEPRECATION") // T-M52：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
    private fun previewXmlSelection(project: Project, file: XmlFile, editor: Editor, selStart: Int, selEnd: Int, sourceLocation: String?) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val payload = try {
                ReadAction.compute<Pair<List<XmlTag>, List<SqlSelectionDialog.Row>>, Throwable> {
                    // O-72：mapper 语句候选 + 通用内嵌 SQL 载体候选（排除集合保证互斥，按 offset 归并）
                    val mapperTags = XmlSqlGutterLineMarkerProvider.statementsInRange(file, selStart, selEnd)
                    val inlineTags = if (XmlInlineSqlDetector.detectionEnabled()) {
                        XmlInlineSqlGutterLineMarkerProvider.carriersInRange(file, selStart, selEnd)
                    } else emptyList()
                    // 券 A 收尾：iBatis 语句候选（根 <sqlMap> 的直接子级，O(子级数)；兜底已让位须在此补回）
                    val ibatisTags = file.rootTag
                        ?.takeIf { it.name == IbatisXmlGutterLineMarkerProvider.SQL_MAP_TAG }
                        ?.children?.filterIsInstance<XmlTag>()
                        ?.filter {
                            IbatisXmlGutterLineMarkerProvider.isStatementAnchor(it) &&
                                it.textRange.startOffset in selStart..selEnd
                        } ?: emptyList()
                    val tags = (mapperTags + inlineTags + ibatisTags).sortedBy { it.textRange.startOffset }
                    tags to tags.map { tag ->
                        val line = tag.containingFile.viewProvider.document
                            ?.getLineNumber(tag.textRange.startOffset)?.plus(1) ?: 0
                        val text = tag.text?.trim().orEmpty()
                        SqlSelectionDialog.Row.of(
                            "${tag.name} ${tag.getAttributeValue("id").orEmpty()}（第 $line 行）",
                            text,
                        )
                    }
                }
            } catch (t: Throwable) {
                emptyList<XmlTag>() to emptyList<SqlSelectionDialog.Row>()
            }
            val (tags, displayTexts) = payload
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                when (tags.size) {
                    // E2E 验收缺陷 D2：选区落在语句**内部**（典型：Ctrl+F 命中后自动选中语句 id、
                    // 或用户双击 `selectByExample` 再按快捷键）时，按「startOffset 在选区内」收不到候选，
                    // 旧行为直接报「未找到可预览的 SQL 源」——明明光标就在语句里。改为回落光标所在语句
                    // （0 候选之外的语义与多候选一致，不牺牲已有分发）。全部无语句时仍走原提示。
                    0 -> previewXmlStatement(project, file, editor, sourceLocation)
                    1 -> previewXmlTag(project, file, tags[0], sourceLocation)
                    else -> SqlSelectionDialog(project, tags, displayTexts) { selected ->
                        // T-M29.6：选中确定 → 编辑器定位（行首 + 滚动居中 + 整行选中）→ 预览 SQL
                        locateEditorTo(editor, selected)
                        previewXmlTag(project, file, selected, sourceLocation)
                    }.show()
                }
            }
        }
    }

    /**
     * T-M24-04/M25-01：XML mapper 语句预览——光标所在语句优先；不在语句内时
     * 收集全部语句（0/1/多分发，多候选走 [SqlSelectionDialog]，仿 Java 选择区候选交互）。
     * O-72：光标上爬与全文件收集均追加通用内嵌 SQL 载体（开关 `xmlInlineSqlEnabled` 闸）。
     */
    @Suppress("DEPRECATION") // T-M52：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
    private fun previewXmlStatement(project: Project, file: XmlFile, editor: Editor, sourceLocation: String?) {
        val element = file.findElementAt(editor.caretModel.offset)
        val tag = element?.let { PsiTreeUtil.getParentOfType(it, XmlTag::class.java) }
        var statement = tag
        while (statement != null && !isXmlStatementCandidate(statement)) {
            statement = statement.parentTag
        }
        if (statement != null) {
            previewXmlTag(project, file, statement, sourceLocation, editor.caretModel.offset)
            return
        }
        // 光标不在语句内 → 全部语句候选（T-M25-01）
        // T-Perf-14：全文件 XmlTag 遍历 + 摘要预计算移同一后台 ReadAction（大 XML 中 EDT 直跑
        // findChildrenOfType 构成卡顿；0/1/多 分发在后台结果回来后进行，EDT 只做预览与弹窗）
        ApplicationManager.getApplication().executeOnPooledThread {
            val payload = try {
                ReadAction.compute<Pair<List<XmlTag>, List<SqlSelectionDialog.Row>>, Throwable> {
                    val statements = PsiTreeUtil.findChildrenOfType(file, XmlTag::class.java)
                        .filter { isXmlStatementCandidate(it) }
                    val displayTexts = statements.map { tag ->
                        val line = tag.containingFile.viewProvider.document
                            ?.getLineNumber(tag.textRange.startOffset)?.plus(1) ?: 0
                        val text = tag.text?.trim().orEmpty()
                        SqlSelectionDialog.Row.of(
                            "${tag.name} ${tag.getAttributeValue("id").orEmpty()}（第 ${line} 行）",
                            text,
                        )
                    }
                    statements to displayTexts
                }
            } catch (t: Throwable) {
                emptyList<XmlTag>() to emptyList<SqlSelectionDialog.Row>()
            }
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                val (statements, displayTexts) = payload
                when {
                    statements.isEmpty() -> SqlPreviewService.showResult(project, null, sourceLocation)
                    statements.size == 1 -> previewXmlTag(project, file, statements[0], sourceLocation)
                    displayTexts.size != statements.size -> SqlPreviewService.showResult(project, null, sourceLocation)
                    else -> SqlSelectionDialog(project, statements, displayTexts) { selected ->
                        // T-M29.6：选中确定 → 编辑器定位（行首 + 滚动居中 + 整行选中）→ 预览 SQL
                        locateEditorTo(editor, selected)
                        previewXmlTag(project, file, selected, sourceLocation)
                    }.show()
                }
            }
        }
    }

    /** 预览单个 XML 语句（后台转换，EDT 渲染；T-M25.2 传 project 解析静态常量引用）。 */
    /** O-72：统一 XML 语句分发——通用内嵌 SQL 载体走 inline 预览，其余走 mapper 语句预览。 */
    private fun previewXmlTag(project: Project, file: XmlFile, tag: XmlTag, sourceLocation: String?, caretOffset: Int? = null) {
        // T-Ibatis2Support 券 A 收尾：iBatis 语句走独立预览链——它没有 namespace / Mapper 接口 /
        // 实体注解，进 mapper 链只会拿到空上下文；且兜底通道已让位，不补这条就一个入口都没有。
        // T-IbatisCallPreview：装配收口到 IbatisStatementPreview.previewTag（与 gutter / MCP 同源，
        // 并补上无 id 语句的 ordinal 回落）。
        if (IbatisXmlGutterLineMarkerProvider.isStatementAnchor(tag)) {
            SqlPreviewService.previewAsync(project, {
                IbatisStatementPreview.previewTag(tag)
            }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return
        }
        if (XmlInlineSqlDetector.isSqlCarrierTag(tag)) {
            SqlPreviewService.previewAsync(project, {
                XmlInlineSqlPreviewService.preview(project, tag)
            }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation)
            }
            return
        }
        previewXml(project, file, tag, sourceLocation, caretOffset)
    }

    private fun previewXml(project: Project, file: XmlFile, tag: XmlTag, sourceLocation: String?, caretOffset: Int?) {
        val contextRef = java.util.concurrent.atomic.AtomicReference<cn.song.mybatisplus.visualizer.context.PreviewSourceContext?>()
        SqlPreviewService.previewAsync(project, {
            val context = XmlPreviewService.resolveSourceContext(file, tag, caretOffset)
            contextRef.set(context)
            // T-M27.3/4：注入实体上下文（namespace → Mapper 接口 → 主实体 + @TableName 联表候选）——
            // 预览弹窗补全表/列来源；候选表名全位置提示（主表去重）
            val src = XmlSqlCompletionContextResolver.resolveXml(project, tag)
            val entity = src.main?.let { m ->
                SqlCompletionContext(m.tableName, m.columns, m.tableAlias, m.columnComments, m.tableComment, src.candidates)
            }
            XmlPreviewService.preview(
                file.text,
                tag.getAttributeValue("id"),
                project,
                entity,
                sourceContext = context,
                // A5 任务 B：同 id 的 `databaseId` 变体必须按**选中的那个 tag** 渲染，
                // 只传 id 会让预览链取文档序首条（默认版）。
                statementAnchor = XmlSqlGutterLineMarkerProvider.statementAnchorOf(tag),
            )
        }) { result ->
            SqlPreviewService.showResult(project, result, sourceLocation, contextRef.get())
        }
    }

    /**
     * F-45：maintainPage 语句预览——光标所在 maintainPage 优先；不在语句内时
     * 收集全部 maintainPage（0/1/多分发，多候选走 [SqlSelectionDialog]，仿 mapper 语句候选交互）。
     */
    @Suppress("DEPRECATION") // T-M52：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
    private fun previewPagesStatement(project: Project, file: XmlFile, editor: Editor) {
        val element = file.findElementAt(editor.caretModel.offset)
        val tag = element?.let { PsiTreeUtil.getParentOfType(it, XmlTag::class.java) }
        var statement = tag
        // 页面标签名不固定：上爬到「直接父级是 <pages> 且自身是 SQL 载体」的标签
        while (statement != null &&
            !(statement.parentTag?.name == "pages" &&
                PagesXmlGutterLineMarkerProvider.isPageStatementTag(statement))
        ) {
            statement = statement.parentTag
        }
        if (statement != null) {
            previewPages(project, file, statement)
            return
        }
        // 光标不在页面语句内 → 全部候选
        // T-Perf-14：全文件 XmlTag 遍历 + 摘要预计算移同一后台 ReadAction（同 mapper 语句分支）
        ApplicationManager.getApplication().executeOnPooledThread {
            val payload = try {
                ReadAction.compute<Pair<List<XmlTag>, List<SqlSelectionDialog.Row>>, Throwable> {
                    val root = file.rootTag
                    val statements = root?.children?.filterIsInstance<XmlTag>()
                        ?.filter { PagesXmlGutterLineMarkerProvider.isPageStatementTag(it) }
                        .orEmpty()
                    val displayTexts = statements.map { tag ->
                        val line = tag.containingFile.viewProvider.document
                            ?.getLineNumber(tag.textRange.startOffset)?.plus(1) ?: 0
                        val text = tag.text?.trim().orEmpty()
                        SqlSelectionDialog.Row.of(
                            "${tag.getAttributeValue("id") ?: tag.name}（第 ${line} 行）",
                            text,
                        )
                    }
                    statements to displayTexts
                }
            } catch (t: Throwable) {
                emptyList<XmlTag>() to emptyList<SqlSelectionDialog.Row>()
            }
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                val (statements, displayTexts) = payload
                when {
                    statements.isEmpty() -> SqlPreviewService.showResult(project, null)
                    statements.size == 1 -> previewPages(project, file, statements[0])
                    displayTexts.size != statements.size -> SqlPreviewService.showResult(project, null)
                    else -> SqlSelectionDialog(project, statements, displayTexts) { selected ->
                        locateEditorTo(editor, selected)
                        previewPages(project, file, selected)
                    }.show()
                }
            }
        }
    }

    /**
     * F-45：选择区内 maintainPage 候选——扫描选择区内 maintainPage（startOffset 在选区范围），
     * 0/1/多分发（多条弹 [SqlSelectionDialog]，仿 mapper 选择区候选交互）。
     */
    @Suppress("DEPRECATION") // T-M52：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
    private fun previewPagesSelection(project: Project, file: XmlFile, editor: Editor, selStart: Int, selEnd: Int) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val payload = try {
                ReadAction.compute<Pair<List<XmlTag>, List<SqlSelectionDialog.Row>>, Throwable> {
                    val tags = PagesXmlGutterLineMarkerProvider.statementsInRange(file, selStart, selEnd)
                    tags to tags.map { tag ->
                        val line = tag.containingFile.viewProvider.document
                            ?.getLineNumber(tag.textRange.startOffset)?.plus(1) ?: 0
                        val text = tag.text?.trim().orEmpty()
                        SqlSelectionDialog.Row.of(
                            "${tag.getAttributeValue("id").orEmpty()}（第 $line 行）",
                            text,
                        )
                    }
                }
            } catch (t: Throwable) {
                emptyList<XmlTag>() to emptyList<SqlSelectionDialog.Row>()
            }
            val (tags, displayTexts) = payload
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                when (tags.size) {
                    0 -> SqlPreviewService.showResult(project, null)
                    1 -> previewPages(project, file, tags[0])
                    else -> SqlSelectionDialog(project, tags, displayTexts) { selected ->
                        locateEditorTo(editor, selected)
                        previewPages(project, file, selected)
                    }.show()
                }
            }
        }
    }

    /** 预览单个 maintainPage（后台转换，EDT 渲染）。 */
    private fun previewPages(project: Project, file: XmlFile, tag: XmlTag) {
        SqlPreviewService.previewAsync(project, {
            // T-PagesHql：传 PSI 宿主锚点，HQL 转换按该 XML 所属模块收窄实体检索范围；
            // id 缺省时用标签名（解析器同口径回落）
            PagesXmlPreviewService.preview(
                file.text,
                tag.getAttributeValue("id") ?: tag.name,
                project,
                tag,
            )
        }) { result ->
            SqlPreviewService.showResult(project, result)
        }
    }

    /** 预览单个链首调用（后台转换，EDT 渲染）。 */
    private fun preview(service: SqlPreviewService, anchor: PsiElement, project: Project, sourceLocation: String?) {
        val contextRef = java.util.concurrent.atomic.AtomicReference<cn.song.mybatisplus.visualizer.context.PreviewSourceContext?>()
        SqlPreviewService.previewAsync(project, {
            val context = service.resolveWrapperSourceContext(anchor)
            contextRef.set(context)
            service.preview(anchor, context)
        }) { result ->
            SqlPreviewService.showResult(project, result, sourceLocation, contextRef.get())
        }
    }

    /**
     * T-M23.8：编辑器定位跳转到候选元素所在行（IDEA Find 定位风格）——
     * 光标到行首 + 滚动居中 + 整行选中高亮；T-M29.6 泛化支持任意 PSI 元素
     * （Wrapper 链首/XML 语句/注解）。失败 runCatching 兜底（不中断预览）。
     */
    private fun locateEditorTo(editor: Editor, element: PsiElement) {
        runCatching {
            val (start, end) = WrapperLocator.lineOffsetsOf(element)
            editor.caretModel.moveToOffset(start)
            editor.scrollingModel.scrollToCaret(ScrollType.CENTER_UP)
            editor.selectionModel.setSelection(start, end)
        }
    }

    private fun notifyKotlinWrapperUnavailable(project: Project) {
        val notification = kotlinWrapperUnavailableNotification()
        kotlinWrapperUnavailableNoticeForTest?.let {
            it(notification)
            return
        }
        if (ApplicationManager.getApplication().isUnitTestMode) return
        notification.notify(project)
    }

    /** T2：PSI 已失效时给可见归因（复用预览通知组），不静默吞掉这次预览请求。 */
    internal fun notifySourceChanged(project: Project) {
        val notification = Notification(
            NOTIFICATION_GROUP_ID,
            MpSqlVisualizerBundle.message("action.notFound.title"),
            MpSqlVisualizerBundle.message("action.sourceChanged.message"),
            NotificationType.INFORMATION,
        )
        sourceChangedNoticeForTest?.let {
            it(notification)
            return
        }
        if (ApplicationManager.getApplication().isUnitTestMode) return
        notification.notify(project)
    }

    // update() 读取 PSI，必须在后台线程执行（EDT 上请求 PSI_FILE 会抛异常）
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        // Java/XML 可直接预览；Kotlin 主动入口保持可达，在尚不能可靠求表列时给诚实降级说明。
        val file = e.getData(CommonDataKeys.PSI_FILE)
        val extension = file?.virtualFile?.extension
        e.presentation.isEnabledAndVisible = file is PsiJavaFile || file is XmlFile || extension == "kt" || extension == "kts"
    }

    companion object {
        /** 插件动作 ID（plugin.xml 中注册）。 */
        const val ACTION_ID = "cn.song.mybatisplus.visualizer.ConvertToSql"
        private const val NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview"

        /**
         * T-Ibatis2Support 券 A 收尾：XML 侧「这算一条可预览的语句吗」的**单一判据**。
         *
         * 三路来源：MyBatis mapper 语句 / 通用内嵌 SQL 载体 / iBatis `<sqlMap>` 语句。
         *
         * 第三条是必须的：通用兜底通道已对 iBatis 语句**让位**（防与专用 provider 双图标），
         * 若不在这里补回，Alt+Shift+Q 在 sqlMap 文件里会一条语句都列不出来——gutter 图标正常、
         * 快捷键却空候选，属最难自证的半可用态。
         *
         * 三处消费点共用本判据（光标上爬 / 全文件候选 / 选区候选），避免三份条件漂移。
         */
        internal fun isXmlStatementCandidate(tag: com.intellij.psi.xml.XmlTag): Boolean =
            tag.name in XmlSqlGutterLineMarkerProvider.STATEMENT_TAGS ||
                (XmlInlineSqlDetector.detectionEnabled() && XmlInlineSqlDetector.isSqlCarrierTag(tag)) ||
                IbatisXmlGutterLineMarkerProvider.isStatementAnchor(tag)

        @Volatile
        internal var kotlinWrapperUnavailableNoticeForTest: ((Notification) -> Unit)? = null

        /** T2：在 onResult 的 PSI 有效性复核前派发，供测试注入「compute 后重解析」时序。 */
        @Volatile
        internal var beforePreviewResultForTest: (() -> Unit)? = null

        /** T2：PSI 失效取消通知的测试捕获点（单测模式不真发通知，与既有降级通知同款）。 */
        @Volatile
        internal var sourceChangedNoticeForTest: ((Notification) -> Unit)? = null

        internal fun kotlinWrapperUnavailableAt(file: com.intellij.psi.PsiFile, offset: Int): Boolean =
            KtWrapperDetector.detectAt(file, offset)

        internal fun kotlinWrapperUnavailableInRange(
            file: com.intellij.psi.PsiFile,
            startOffset: Int,
            endOffset: Int,
        ): Boolean = KtWrapperDetector.detectInRange(file, startOffset, endOffset)

        internal fun kotlinWrapperUnavailableNotification(): Notification = Notification(
            NOTIFICATION_GROUP_ID,
            MpSqlVisualizerBundle.message("action.kotlinWrapperUnsupported.title"),
            MpSqlVisualizerBundle.message("action.kotlinWrapperUnsupported.message"),
            NotificationType.INFORMATION,
        )
    }
}


/**
 * T-EntryInjectedSql：把光标 PSI 归位到宿主元素。
 *
 * 注解 SQL（@Select/@Update/@Delete…）在编辑器里是**注入片段**——光标落在字符串内时
 * `file.findElementAt(offset)` 返回注入 SQL 文件的 PSI，父链上没有宿主 `PsiAnnotation`，
 * 注解预览分支因此误报「未在光标处找到可预览的 SQL 源」（真机 20261019 走查复现）。
 * 注入元素先取 `getInjectionHost` 回到字符串字面量，注解/Wrapper 两条定位链才能看到宿主上下文。
 * 非注入位置原样返回，行为不变。
 */
internal fun resolveCaretElement(project: Project, file: PsiFile, offset: Int): PsiElement? {
    val injections = InjectedLanguageManager.getInstance(project)
    // 动作拿到的 file 可能是注入文件（真机形态）；offset 仍是编辑器（宿主文档）偏移，
    // 故先回到顶层宿主文件再定位，不能拿宿主偏移去查注入文件自己的树。
    val hostFile = runCatching { injections.getTopLevelFile(file) }.getOrDefault(file)
    val element = hostFile.findElementAt(offset) ?: return null
    return runCatching { injections.getInjectionHost(element) }.getOrNull() ?: element
}
