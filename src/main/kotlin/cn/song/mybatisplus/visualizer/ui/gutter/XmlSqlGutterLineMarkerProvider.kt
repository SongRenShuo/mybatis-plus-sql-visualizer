package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.MbgExampleCallResolver
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.ui.SqlSelectionDialog
import cn.song.mybatisplus.visualizer.ui.XmlPreviewService
import cn.song.mybatisplus.visualizer.ui.highlight.SqlCompletionContext
import cn.song.mybatisplus.visualizer.ui.XmlSqlCompletionContextResolver
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlFile
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlToken
import com.intellij.psi.xml.XmlTokenType
import java.awt.event.MouseEvent
import javax.swing.Icon

/**
 * XML mapper 语句预览图标（T-M24-04）：`<select|insert|update|delete>` 语句行显示预览图标，
 * 点击弹出动态 SQL 预览（复用 [SqlPreviewService.showResult] 链路）。
 *
 * **性能红线**：快速路径只做 O(1) 语法判定（tag 名 + 父标签名），零 resolve、零遍历、
 * 零转换；tooltip 静态文案；点击转换走 [SqlPreviewService.previewAsync] 后台线程。
 *
 * 注册见 plugin.xml `<codeInsight.lineMarkerProvider language="XML" .../>`。
 */
class XmlSqlGutterLineMarkerProvider : LineMarkerProvider {

    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        // LineMarker 必须注册在 leaf 元素：只接受语句标签的 name token（O(1) 判定，零 resolve）
        val token = element as? XmlToken ?: return null
        if (token.tokenType != XmlTokenType.XML_NAME) return null
        val tag = token.parent as? XmlTag ?: return null
        // 语句标签 + 直接父级是 <mapper>（避免非 mapper XML 误显）
        if (tag.name !in STATEMENT_TAGS) return null
        if (tag.parentTag?.name != "mapper") return null
        // F36（T-PerfSweep16）：单次取 state，总闸与组显隐共用（原 gutterEnabled + enabledFor
        // 双路径每到达元素 3 次 app 级查找收敛为 1 次）
        val gutterState = runCatching { PluginSettings.getInstance().state }.getOrNull()
        if (gutterState != null && !gutterState.showGutterIcon) return null
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return null // R2 分组显隐
        // F2（T-GutterFirstOpenDelay）：三条预热链合并为一个调度点——工程 smart 后延迟
        // `sqlvis.gutter.warmDelayMs`（默认 5000ms；0 = 旧行为立即踢）再踢一次，避免冷打开窗口里
        // 与快/慢趟 pass、索引重建抢 BGT（实测首开重活：反查索引 3337ms + 跨 ORM 回补 15017ms +
        // assembly warm 17095ms）。调度语义、边角与回退通道见 [GutterWarmScheduler] 的 KDoc。
        runCatching { GutterWarmScheduler.onGutterFirstRender(tag) }
        // 七参构造器（2020.3+）：末参 accessibleNameProvider 供屏幕阅读器使用
        return LineMarkerInfo(
            element,
            element.textRange,
            SQL_PREVIEW_ICON,
            { MpSqlVisualizerBundle.message("gutter.xml.tooltip") },
            XmlGutterNavigationHandler,
            GutterIconRenderer.Alignment.CENTER,
            { MpSqlVisualizerBundle.message("gutter.xml.accessible.name") },
        )
    }

    /** 点击处理：后台解析 + 渲染（EDT 禁止 PSI 慢操作），结果走统一展示入口。 */
    private object XmlGutterNavigationHandler : GutterIconNavigationHandler<PsiElement> {
        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val tag = elt.parent as? XmlTag ?: return
            val file = tag.containingFile as? XmlFile ?: return
            previewStatementTag(elt.project, sourceLocation = null) { file to tag }
        }
    }

    companion object {
        private val LOG = com.intellij.openapi.diagnostic.Logger.getInstance(XmlSqlGutterLineMarkerProvider::class.java)

        /**
         * 语句标签的预览入口（T-MapperMethodSqlPreview）：XML 语句行与 Mapper 接口方法行共用，
         * 保证两处点击的装配与渲染逐字节一致（动态 SQL、参数表、`<include>`、`${}` 注入都在同一条链上）。
         *
         * [resolve] 在 [SqlPreviewService.previewAsync] 的 ReadAction 内执行——两处调用方锚点形态
         * 不同（XML 侧叶子直接给 tag；Java 侧方法名要先解析出同名语句），把解析放在后台，
         * EDT 上不做 PSI 慢操作。解析不到返回 null，按「未找到」轻提示（不制造点了必空的入口）。
         */
        internal fun previewStatementTag(
            project: Project,
            sourceLocation: String?,
            resolve: () -> Pair<XmlFile, XmlTag>?,
        ) {
            val contextRef = java.util.concurrent.atomic.AtomicReference<cn.song.mybatisplus.visualizer.context.PreviewSourceContext?>()
            SqlPreviewService.previewAsync(project, {
                val (file, tag) = resolve() ?: return@previewAsync null
                val t0 = System.currentTimeMillis()
                val context = XmlPreviewService.resolveSourceContext(file, tag)
                contextRef.set(context)
                val t1 = System.currentTimeMillis()
                // T-StartupReadLockFreeze §十八（2026-11-13 14:48 真机）：索引期**不做**实体/表上下文解析。
                // 它依赖索引，冷启动时会跟着 JavaBuilder/索引一起等——实测「点击 → compute 开始」11s，
                // 其中 8s 是 IDE 在建索引/编译，而我们这段闭包就排在哪里等读锁；
                // 实体上下文只影响补全提示（表/列来源），缺席不影响 SQL 预览本身。
                val dumb = runCatching {
                    com.intellij.openapi.project.DumbService.isDumb(project)
                }.getOrDefault(false)
                // §二十：预览打开不解析联表候选（实测 2~3s、最终只得 1 个候选），候选留给补全触发时再算
                val src = if (dumb) null else XmlSqlCompletionContextResolver.resolveXml(project, tag, includeCandidates = false)
                val t2 = System.currentTimeMillis()
                LOG.info(
                    "[open-perf] pre-assembly: sourceCtx=${t1 - t0}ms completion=${t2 - t1}ms dumb=$dumb" +
                        if (dumb) "（索引未就绪，已跳过实体上下文）" else "",
                )
                val entity = src?.main?.let { m ->
                    SqlCompletionContext(m.tableName, m.columns, m.tableAlias, m.columnComments, m.tableComment, src.candidates)
                }
                XmlPreviewService.preview(
                    file.text,
                    tag.getAttributeValue("id"),
                    project,
                    entity,
                    sourceContext = context,
                    // A5 任务 B：传**这个 tag 的锚点**（id + databaseId）——只传 id 时预览链会按 id 取
                    // 文档序首条，同 id 的 `[mysql]` 变体永远渲染成默认版正文（真缺陷根因）。
                    statementAnchor = statementAnchorOf(tag),
                )
            }) { result ->
                SqlPreviewService.showResult(project, result, sourceLocation = sourceLocation, sourceContext = contextRef.get())
            }
        }

        /**
         * A5 任务 B：mapper 语句 tag → 纯文本链的锚点（`id` + `databaseId`，空属性归一为 null）。
         * 有 PSI 依赖，故不入 `xml` 纯文本包（[cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor] 只存数据）。
         */
        internal fun statementAnchorOf(tag: XmlTag): cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor =
            cn.song.mybatisplus.visualizer.xml.XmlStatementAnchor(
                tag.getAttributeValue("id"),
                tag.getAttributeValue("databaseId")?.takeIf { it.isNotBlank() },
            )

        /**
         * A5 任务 C：候选分发（与 `ConvertToSqlAction.tryMapperXmlMethodFallback` 同款，两侧共用本函数）——
         * 0 → false（调用方自决：「未找到」提示 or 继续回落）；1 → 直出预览 + true；
         * 多 → 弹 [SqlSelectionDialog]（行文案见 [xmlStatementSelectionRows]），选中后预览 + true。
         *
         * **必须在 EDT 调用**（弹窗）；候选解析由调用方在 ReadAction / 后台线程里完成
         * （与 `ConvertToSqlAction.mapperXmlTagsFor` 同款，L110 红线：EDT 不查索引）。
         */
        internal fun previewStatementTags(project: Project, tags: List<XmlTag>, sourceLocation: String?): Boolean {
            when (candidateDispatch(tags)) {
                StatementCandidateDispatch.NONE -> return false
                StatementCandidateDispatch.SINGLE -> previewStatementTag(project, sourceLocation) { tagAndFile(tags[0]) }
                StatementCandidateDispatch.MULTIPLE -> {
                    val rows = xmlStatementSelectionRows(tags)
                    SqlSelectionDialog(project, tags, rows) { selected ->
                        previewStatementTag(project, sourceLocation) { tagAndFile(selected) }
                    }.show()
                }
            }
            return true
        }

        /** 候选数 → 分发档（拆成纯函数供单测断言「多 → 选择器 / 1 → 直出」；弹窗本身不便在测试里 show）。 */
        internal fun candidateDispatch(tags: List<XmlTag>): StatementCandidateDispatch = when {
            tags.isEmpty() -> StatementCandidateDispatch.NONE
            tags.size == 1 -> StatementCandidateDispatch.SINGLE
            else -> StatementCandidateDispatch.MULTIPLE
        }

        /**
         * 候选行文案（A5 任务 C 抽公共：gutter 方法行与 `ConvertToSqlAction` 兜底**逐字一致**，
         * 摘要形如 `select [mysql]（XML 第 12 行）`，详情为该语句正文）。
         */
        internal fun xmlStatementSelectionRows(tags: List<XmlTag>): List<SqlSelectionDialog.Row> = tags.map { tag ->
            val databaseId = tag.getAttributeValue("databaseId")
            val line = tag.containingFile.viewProvider.document
                ?.getLineNumber(tag.textRange.startOffset)?.plus(1) ?: 0
            SqlSelectionDialog.Row.of(
                buildString {
                    append(tag.name)
                    if (!databaseId.isNullOrBlank()) append(" [").append(databaseId).append(']')
                    append("（XML 第 ").append(line).append(" 行）")
                },
                tag.text,
            )
        }

        /** tag → (文件, tag)：解析闭包只认 mapper 文件里的 tag，其余形态按「未找到」处理。 */
        private fun tagAndFile(tag: XmlTag): Pair<XmlFile, XmlTag>? =
            (tag.containingFile as? XmlFile)?.let { file -> file to tag }

        /**
         * M11 预取入口：只对 MBG Example 形态（`parameterType` 以 `Example` 结尾）的语句触发，
         * 其余语句（普通 mapper SQL）M2 根本不参与，预取纯属白烧。
         * （F2 起从实例方法挪进 companion——统一踢出点 [kickFileWarmers] 在 companion，三条链须同域。）
         */
        private fun prefetchMbgExample(tag: XmlTag) {
            // 只预取 select：真机上 countByExample / deleteByExample 这些语句多数没有调用点，
            // 预取它们只会白烧一轮检索（实测 6 秒内同一语句重跑 4 轮）。
            if (tag.name != "select") return
            val paramType = tag.getAttributeValue("parameterType") ?: return
            if (!paramType.endsWith("Example")) return
            val id = tag.getAttributeValue("id") ?: return
            val namespace = tag.parentTag?.getAttributeValue("namespace") ?: return
            MbgExampleCallResolver.prefetch(tag.project, namespace, id)
        }

        /**
         * F2（T-GutterFirstOpenDelay）：三条预热链的统一踢出点，[GutterWarmScheduler] 到点
         * （或立即踢回退通道）时调用，顺序与原「首渲染直踢」一致；链内部各自去重、失败静默。
         */
        internal fun kickFileWarmers(tag: XmlTag) {
            // T-PreviewOpenPerfM2 M11：MBG Example 语句的首次预览慢在 M2 引用检索（真机 1628~2042ms，
            // 弹窗 2.7~4.6s），第二次起只有 200ms 级。渲染 gutter 时顺手在后台预取一次——用户从
            // 「看到图标」到「点开」通常有秒级延迟，届时缓存已热；不改变任何交互，失败静默。
            runCatching { prefetchMbgExample(tag) }
            // §二十七：文件首次渲染 gutter 时后台预热一次「补全上下文」（实体解析冷态实测 13.3s）。
            // 原来这笔成本压在点击预览里（pre-assembly:completion=13280ms）；挪到文件打开时，
            // 用户真去点预览/补全时已经是热态。每个文件只做一次，dumb 期跳过（等下次渲染再试）。
            runCatching { warmCompletionContextOnce(tag) }
            // T-PreviewAssemblyWarm：同一信号再预热一次**装配**（只算不建 UI，结果丢弃）——把首次预览里
            // 那 351ms 的冷类加载/JIT 提前消化掉；与上面 ctx 预热不同文件级去重、互不替代。
            // 开关：Registry `sqlvis.preview.assemblyWarm`（默认开）；dumb 期跳过；失败静默。
            runCatching { cn.song.mybatisplus.visualizer.ui.PreviewAssemblyWarm.warmOnce(tag) }
        }

        /**
         * §二十七：已预热过补全上下文的文件（按 VirtualFile.url，每文件一次）。
         * T-PerfSweep32 券02 补登（性能分析第九期 §5.2）：会话级、无失效、键=文件 URL 无撞键面、
         * 量级=每文件一条——登记即可，不做项目身份改造（与 PreviewAssemblyWarm.warmedFiles 同档）。
         */
        private val warmedContextFiles: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /**
         * T-PerfSweep34 券03（2026-11-26 第十一期性能调研 §4.3）：每项目的补全上下文预热额度。
         *
         * 背景：同一条 kickFileWarmers 信号踢出的另一条链（`PreviewAssemblyWarm.warmOnce`）有
         * `WARM_FILES_PER_PROJECT = 2` 的每项目额度，而**更贵的**本链（历史实测冷态 13.3s，
         * `pre-assembly:completion=13280ms`）只有「每文件一次」去重、**没有项目级预算**——用户
         * 冷启动后连续打开 10 个 mapper 就会踢 10 次实体解析预热。此处补上与装配预热对齐的额度。
         *
         * 键用 `project.locationHash`（与 PreviewAssemblyWarm.usedPerProject 同口径）：会话级、
         * 项目关闭残留一条 map entry（量级可忽略，键含位置哈希无跨项目撞键面）。
         */
        private val ctxWarmBudgetPerProject: MutableMap<String, java.util.concurrent.atomic.AtomicInteger> =
            java.util.concurrent.ConcurrentHashMap()

        /** 每项目预热额度（与装配预热对齐；取值依据见计划 §券03 的 P-2，暖态实测后再调）。 */
        internal const val CTX_WARM_FILES_PER_PROJECT = 2

        /**
         * 后台预热补全上下文（实体解析 + 参数名）。**不解析联表候选**（那条另有预热链）。
         * 读动作走 nonBlocking + inSmartMode：等索引不持读锁，可取消。
         *
         * T-PerfSweep34 券03：加每项目额度（[CTX_WARM_FILES_PER_PROJECT]）——超限即退并回滚
         * 去重标记，与 `PreviewAssemblyWarm` 的额度口径一致；失败/取消/索引期同样回滚额度，
         * 保证「踢没成功不占额度」。
         */
        private fun warmCompletionContextOnce(tag: XmlTag) {
            val project = tag.project
            val fileUrl = tag.containingFile?.virtualFile?.url ?: return
            if (!warmedContextFiles.add(fileUrl)) return
            val used = ctxWarmBudgetPerProject.computeIfAbsent(project.locationHash) {
                java.util.concurrent.atomic.AtomicInteger()
            }
            if (used.incrementAndGet() > CTX_WARM_FILES_PER_PROJECT) {
                used.decrementAndGet()
                warmedContextFiles.remove(fileUrl)
                return
            }
            if (runCatching { com.intellij.openapi.project.DumbService.isDumb(project) }.getOrDefault(false)) {
                // 索引期不预热，等下一次渲染再试——额度一并退回，不占预算。
                used.decrementAndGet()
                warmedContextFiles.remove(fileUrl)
                return
            }
            val started = System.currentTimeMillis()
            com.intellij.openapi.application.ReadAction.nonBlocking<Unit> {
                XmlSqlCompletionContextResolver.resolveXml(project, tag, includeCandidates = false)
                Unit
            }
                .inSmartMode(project)
                .expireWith(project)
                .submit(com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService())
                .onSuccess {
                    LOG.info("[open-perf] ctx warm done in ${System.currentTimeMillis() - started}ms file=$fileUrl")
                }
                .onError { t ->
                    used.decrementAndGet()
                    warmedContextFiles.remove(fileUrl)
                    LOG.info("[open-perf] ctx warm fail ${t.javaClass.simpleName}: ${t.message}")
                }
        }

        private val SQL_PREVIEW_ICON: Icon =
            IconLoader.getIcon("/icons/sqlGutter.svg", XmlSqlGutterLineMarkerProvider::class.java)

        val STATEMENT_TAGS = setOf("select", "insert", "update", "delete")

        /**
         * T-M29.6：选择区内 mapper 语句候选（tag 起始 offset 在选区范围内，按 offset 排序）——
         * ConvertToSqlAction 选择区候选交互复用（与 Java 选择区候选语义一致：语句开头在选择区内才计入）；
         * 纯 PSI 遍历零 resolve，internal 供测试。
         */
        internal fun statementsInRange(file: XmlFile, start: Int, end: Int): List<XmlTag> =
            PsiTreeUtil.collectElementsOfType(file, XmlTag::class.java)
                .filter { it.name in STATEMENT_TAGS && it.textRange.startOffset in start until end }
                .sortedBy { it.textRange.startOffset }
    }
}

/**
 * A5 任务 C：同名语句候选的分发档（0 未找到 / 1 直出 / 多 弹选择器）。
 *
 * 从 [XmlSqlGutterLineMarkerProvider.previewStatementTags] 里拆出来只为可测：真实弹窗在单测里
 * `show()` 会阻塞，行为面只能断言「多候选会走选择器分支」+ 行数/行文案，再配合源码守卫钉住分支。
 */
internal enum class StatementCandidateDispatch { NONE, SINGLE, MULTIPLE }
