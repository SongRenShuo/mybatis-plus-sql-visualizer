package cn.song.mybatisplus.visualizer.ui.gutter

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import cn.song.mybatisplus.visualizer.ui.SqlSelectionDialog
import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import cn.song.mybatisplus.visualizer.util.FatalErrors
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.xml.ibatis.SqlMapNamespaceIndex
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.registry.Registry
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttributeValue
import com.intellij.psi.xml.XmlTag
import java.awt.event.MouseEvent
import java.util.concurrent.ConcurrentHashMap

/**
 * T-CallSitePreview（T1 骨架 + T3 三态/三层缓存 + T4 图标与点击）：**调用处（上一层）预览 SQL 图标**。
 *
 * 用户现场（2026-12-09 Finder 反馈）：`baseDao.queryForObject("…qOpGuideModelByName", in)` 那一行
 * 早就有预览图标，但调用方 `r2954Entity.qryOpGuideModelByName(uInQModel)` 那一行没有——要跳到被调方法
 * 体里才能预览。本 provider 把那枚图标补到**调用行**（锚 = 被调方法名的叶子 identifier），点击产物与
 * 定义处**逐字节同源**（同一个 [IbatisStatementPreview.previewResolved] 装配入口）。
 *
 * ## 判据是行为级的，不是类型识别
 *
 * 「这个调用能不能预览 SQL」＝「被调方法体里有没有一处 `入口方法("语句id", …)` 且该 id 能解析到真实
 * `<sqlMap>` 语句」（判据层见 [IbatisCallSiteTargets]）。所以不需要实体类注解、不需要命名规律——
 * 用户已明确否定这两条（计划 §1.3 R4）；名字叫 `XxxEntity` 但体内无 DAO 调用的类不会误出图标，
 * 无注解的普通 POJO 体内有 DAO 调用照样出（计划 §七 N3/N4 成对钉住）。
 *
 * ## 锚点互斥：与 [IbatisJavaToXmlLineMarkerProvider] 不重复认领（G2）
 *
 * 定义处的预览图标锚**首参字面量**、跳转箭头锚**方法名 identifier**，两者都由
 * [IbatisJavaToXmlLineMarkerProvider] 产出。本 provider 也锚方法名 identifier，若两边都认领同一行
 * 就会双图标。互斥由判据层的 G2 硬挡：**方法名 ∈ [IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS]
 * 的调用一律跳过**（`IbatisCallSiteTargets.candidateCall` 第 4 条判据），那批调用已由定义处 provider
 * 认领。反向锚：`IbatisCallSiteTargetsTest` 的「入口方法名调用一律跳过」用例。
 *
 * ## 只用慢趟：`getLineMarkerInfo` 恒 null
 *
 * 判定链要 `resolveMethod()` + 子树遍历 + 索引查询，**不可能**放进平台逐元素的键盘热路径
 * （`getLineMarkerInfo` 每到达一个叶子就被调一次）。故本类 `getLineMarkerInfo` 只有一行 `= null`，
 * 全部工作在 [collectSlowLineMarkers]（慢趟，可 resolve、可查索引）。
 * `IbatisGutterHotPathTest` 的扫描面因此只覆盖 `getLineMarkerInfo`，不得整文件扫——本类的慢趟**合法**
 * 使用 `.resolve(` 与索引查询，整文件扫会把正确实现判红（计划 T6 的注意事项）。
 *
 * ## dumb 窗**不产出**（与定义处的乐观产出刻意不同）
 *
 * [IbatisJavaToXmlLineMarkerProvider] 在 dumb 窗**乐观产出**（锚在字面量上，语句 id 已经拿到，猜错
 * 代价只是点了提示「语句未找到」）。本 provider 恰恰相反：调用行能不能出图标**取决于 resolve 结果**，
 * 而 dumb 窗（工程刚打开 / 重建索引）的 `resolveMethod()` 不可靠——乐观产出会指向**另一个方法**，
 * 把别的语句的图标挂在这一行（比没有图标更坏）。故 dumb 窗整趟零产出、零缓存写入（计划 §七 N8、
 * §九 R-4）。代价是「首开几秒没图标」，语义由 N8 用例固定。
 *
 * ## 缓存面：两本趟内账 + 一个跨趟正缓存（计划 §5.3）
 *
 * | 层 | 内容 | 失效 | 作用 |
 * |---|---|---|---|
 * | **趟内 memo ×2** | `HashMap<PsiMethod, List<StmtRef>>` + `HashMap<String, Lookup>`（[collectSlowLineMarkers] 局部变量） | 趟结束丢弃 | N 个调用点指向同一 callee / 同一条语句 ⇒ 每趟只 resolve、扫描、查询各 1 次 |
 * | **L3 语句级正缓存** | [resolvedCallSiteKeys]（应用级，键带 `locationHash`） | **只在 `Absent` 时收回** | 索引重建/瞬时取不到 PSI 时不摘已确认图标 |
 *
 * T-PerfSweep36 券01 家族收口：本 provider 的应用级正缓存（[resolvedCallSiteKeys] / [projectGateCache] /
 * 密度门去重集 [densityLoggedKeys]）统一补 512 帽整包清 + G0 门同工程旧键清除
 * （「项目关闭不清理」为既定取舍，上界=语句数级，见各容器 KDoc）。
 *
 * **跨趟 `CachedValue` 已拆**（T-CallSitePerf 收口后）：仓库守卫
 * [cn.song.mybatisplus.visualizer.convention.CacheInvalidationStampGuardTest] 禁止缓存载体挂
 * `PsiModificationTracker`（L64：本插件自己写 PSI ⇒ 每次用户操作都判旧），换成「结构版本 + TTL」
 * 又会让「删语句后图标续命」回来（N7 已验语义）。读数上不亏：趟内去重后跨趟缓存每趟只省
 * ≈0.5ms（推导见 [lookupOf] KDoc）。
 *
 * ## 三态不可折叠（与定义处同一口径）
 *
 * G5 走 [IbatisXmlStatementTargets.lookupStatementAnchors] 的三态：`Found` 入正缓存并保留、
 * `Absent` 收回正缓存并剔除、`Unknown` 只在正缓存命中时保留（不摘图标、不动缓存）。把 `Unknown`
 * 当 `Absent` 会让图标「粘性缺席」，把 `Absent` 当 `Unknown` 会给已删语句续命——两次真机报障的原始教训。
 *
 * ## 深度只 1 层（不递归）
 *
 * 只反查**一层**：调用方 → 被调方法体。`a() → b() → baseDao` 时，`a` 里调 `b` 的那行**不出**图标
 * （`b` 内的 DAO 行照旧有）。多层要跨文件找调用方，成本不可控且图标会沿调用链撒满；用户诉求是
 * 「最开始处能预览」，1 层已满足（计划 §八.2、§九 D2 定案深度 = 1，写死为常量不暴露配置）。
 *
 * ## 开关与分组
 *
 * 总闸 `showGutterIcon` + 分组 `mapperXml`（[GutterGroups]）+ `ibatisXmlEnabled` +
 * **`callSiteSqlPreviewEnabled`（新增，默认 `false`）** 四道全开才产出。默认关是用户明确定的
 * （「这个我不做成默认」）：反查要多一次方法解析，且一个方法里多条语句时图标含义不唯一
 * （点击弹选择）。设置服务不可读时（state == null）其余门按既有失败回退语义视为全开，但
 * **`callSiteSqlPreviewEnabled` 必须显式读到 `true`** 才继续——默认关是硬要求（计划 §1.3 R2）。
 *
 * ## 竞品不让位（同 iBatis 族）
 *
 * 与 [IbatisJavaToXmlLineMarkerProvider] 同一判断：竞品 MyBatisCodeHelperPro **没有 iBatis 能力**
 * （发行包解包扫描 iBatis 命中为 0），iBatis 调用行上不存在图标冲突，故不读
 * `mapperNavYieldToCodeHelper`、不走 [MyBatisCompetitorGate]。共用让位门只会把竞品根本不画的
 * iBatis 图标白白藏掉。
 *
 * 注册见 `plugin.xml` 的 `<codeInsight.lineMarkerProvider language="JAVA" …/>`（紧跟
 * `IbatisJavaToXmlLineMarkerProvider` 之后，不改既有图标左右顺序）。
 */
class IbatisCallSitePreviewLineMarkerProvider : LineMarkerProvider {

    /**
     * 快速路径恒 null：本 provider 的判定全部在慢趟（理由见类 KDoc「只用慢趟」）。
     *
     * **本函数体只允许这一行**：`IbatisGutterHotPathTest` 按此形态扫描热路径禁用词表，多一行
     * 就可能在键盘热路径上引入 resolve / 索引查询。
     */
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? = null

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>,
    ) {
        scanPassCount.incrementAndGet()
        // 券01（T-PerfSweep28-01）同款门形：方法头单次取 state，四道开关共用
        val gutterState = runCatching { PluginSettings.getInstance().state }.getOrNull()
        // G1 设置门：新开关默认关，必须**显式读到 true**（state 不可读时不继续——默认关是硬要求）
        if (gutterState == null || !gutterState.callSiteSqlPreviewEnabled) return
        if (!gutterState.showGutterIcon) return
        // iBatis 预览开关同样管住调用处（文案是「预览 iBatis 语句」，调用处预览就是预览）
        if (!gutterState.ibatisXmlEnabled) return
        if (!GutterGroups.enabledFor(javaClass, gutterState)) return // R2 分组显隐＝mapperXml 组
        val project = elements.firstOrNull()?.project ?: return
        // G0 项目门：工程内没有 sqlMap 语句映射文件 ⇒ 整趟零产出（每工程一次缓存，P1 预算）
        if (!projectHasIbatisProvider(project)) return
        // G2 元素门**先整体过一遍**（零 resolve）：① 后面密度门要用候选数，② 命中率在真实文件里很低
        // （每行可能有好几个叶子元素，但只有调用名是候选），先筛一遍能省掉循环里的重复父链判定。
        val candidates = ArrayList<PsiMethodCallExpression>()
        for (element in elements) {
            IbatisCallSiteTargets.candidateCall(element)?.let(candidates::add)
        }
        if (candidates.isEmpty()) return
        // P5 密度门（D5 收口，2026-12-09 实测后补）：本趟候选调用数超上限即**整趟放弃**。
        // 实测（计划 §7.3）：800 调用点文件首趟 738ms / 稳态 52ms —— 主成本是每调用点一次
        // `resolveMethod()`，L1/L2 只省子树扫描、不省 resolve。病态大文件（生成代码）里给图标
        // 意义有限，但每趟 700ms 是用户能直接感知的卡顿，故设上限；超限整趟放弃而不是「尾部不再
        // 产出」——半残形态无法向用户解释「为什么这个文件只有前 400 个调用有图标」。
        // 阈值 0/负数＝关闭密度门（回到 D5 前行为，真机 A/B 用）。
        val maxCandidates = maxCandidatesProvider()
        if (maxCandidates > 0 && candidates.size > maxCandidates) {
            logDensityOnce(project, candidates.size, maxCandidates)
            return
        }
        // L1：趟内 memo（N 个调用点指向同一 callee 时只 resolve + 扫描 1 次）
        val memo = HashMap<PsiMethod, List<IbatisCallSiteTargets.StmtRef>>()
        // T-CallSitePerf T1/T2：两本**趟内**账——「签名 → callee」（resolve 之前去重）与
        // 「语句键 → 三态查询结果」（同一条语句一趟只查一次索引）。二者都必须先于各自的付费动作。
        val resolveMemo = HashMap<String, CalleeResolution>()
        val lookupMemo = HashMap<String, IbatisXmlStatementTargets.Lookup>()
        val startedAt = System.nanoTime()
        val markersBefore = result.size
        for (call in candidates) {
            markerFor(call, memo, resolveMemo, lookupMemo)?.let(result::add)
        }
        // T-CallSitePerf 观测点：**大文件才打**，日常文件不刷日志。
        // 存在的理由：这个 provider 的耗时只能由它自己报——真机验收时若只靠「看起来不卡」，
        // 性能结论就不可证伪（P2/P3 的 738/52ms 教训）。阈值＝候选 ≥50 或单趟 ≥10ms。
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        if (candidates.size >= PERF_LOG_MIN_CANDIDATES || elapsedMs >= PERF_LOG_MIN_MS) {
            LOG.info(
                "[gutter-perf] call-site pass: file=${elements.firstOrNull()?.containingFile?.name} " +
                    "candidates=${candidates.size} markers=${result.size - markersBefore} " +
                    "elapsed=${elapsedMs}ms",
            )
        }
    }

    /**
     * 一个候选调用 → 至多一枚调用处预览图标；callee 无可达语句、或目标语句确实不存在时返回 null。
     *
     * 判定序（计划 §5.2）：G2 由调用方整体筛过 → dumb 窗早退 → G3 解析门 → L1/L2 → G5 三态。
     * **不 catch 任何异常**：`ProcessCanceledException` 必须上抛让本趟作废，吞掉等于把「没算完」
     * 写成「没有」（与 [IbatisJavaToXmlLineMarkerProvider.createMarkers] 同一契约）。
     */
    private fun markerFor(
        call: PsiMethodCallExpression,
        memo: MutableMap<PsiMethod, List<IbatisCallSiteTargets.StmtRef>>,
        resolveMemo: MutableMap<String, CalleeResolution>,
        lookupMemo: MutableMap<String, IbatisXmlStatementTargets.Lookup>,
    ): LineMarkerInfo<*>? {
        val project = call.project
        // dumb 窗（计划 §七 N8）：不产出、不写缓存——此时 resolveMethod() 不可靠，乐观产出会指向错方法，
        // 且 L2 会把这份错结果固化成「确定没有」的负缓存（理由见类 KDoc「dumb 窗不产出」）
        if (isDumbProvider(project)) return null
        // G3 解析门：非空、有方法体（接口/抽象在此淘汰）、在本地文件系统（排除 jar/库方法）
        val callee = resolveCalleeCached(call, resolveMemo) ?: return null
        // L1 趟内 memo：同一 callee 一趟只 resolve + 扫描一次（**不做跨趟缓存**，理由见 [lookupOf] KDoc）
        val statements = memo.getOrPut(callee) { IbatisCallSiteTargets.scanStatements(callee) }
        if (statements.isEmpty()) return null
        // G5 存在性三态：Found 保留 + 入正缓存 / Absent 剔除 + 收回正缓存 / Unknown 仅正缓存命中时保留
        val reached = survivingStatements(project, statements, lookupMemo)
        if (reached.isEmpty()) return null
        // 锚必须是**叶子**：平台要求 LineMarker 注册在 leaf 元素（"LineMarker is supposed to be
        // registered for leaf elements"），被调方法名的 referenceNameElement 正是那个 identifier leaf
        val anchor = call.methodExpression.referenceNameElement ?: return null
        return buildMarker(anchor, reached)
    }

    /**
     * G3 解析门：调用 → 被调方法（非空、有方法体、在本地文件系统）。
     *
     * `runCatching` 只包 `resolveMethod()` 本身，且**不吞 `ProcessCanceledException`**——取消不是
     * 「解析失败」，吞掉会把本趟写成「没有」。
     */
    private fun resolveCallee(call: PsiMethodCallExpression): PsiMethod? {
        resolveCallCount.incrementAndGet()
        val method = try {
            call.resolveMethod()
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Throwable) {
            if (FatalErrors.isFatal(e)) throw e
            LOG.debug("[gutter] call-site callee resolve failed: ${e.message}")
            null
        } ?: return null
        // 接口 / 抽象方法没有方法体：G3 在此自然淘汰（计划 §七 A6），不做额外类型判定
        if (method.body == null) return null
        // 库 / jar 里的方法（反编译视图）不反查：不是用户能改的源码，且扫描成本不可控
        if (method.containingFile?.virtualFile?.isInLocalFileSystem != true) return null
        return method
    }

    /**
     * T-CallSitePerf T2：**resolve 之前**按签名去重。
     *
     * 实测（本计划 §二）：800 个调用点只有 **1 个** `(外层类, qualifier 文本, 方法名, 实参个数)` 签名，
     * 却做了 800 次 `resolveMethod()`（稳态 57µs/次 ≈ 45ms/趟）。同签名的调用点指向同一个 callee 是
     * 常态（生成代码、批量转调），所以把「签名 → callee（可为 null）」记在**本趟**：
     * 一次 resolve 供同签名所有调用点使用。
     *
     * ## 复用前的安全守卫（防重载被合并）
     *
     * 命中缓存后还要确认「该 callee 的类上此方法名唯一」——`findMethodsByName(name, true).size == 1`。
     * 有重载就不复用，退回逐元素 resolve：`entity.qry(a)` 与 `entity.qry(b)` 实参静态类型不同时可能
     * 落到不同重载，单看签名分不出来。
     *
     * ## 已知残余风险（刻意接受，不粉饰）
     *
     * 同一外层类、同一方法内若有 **lambda/匿名类的同名变量遮蔽**，且两边类上该方法名都唯一，
     * 会把外层 callee 复用到内层调用上——概率极低（要求变量名、方法名、实参个数三者全同），后果是
     * 某一行图标指向另一条语句（不是崩溃）。代价对照：语料 A 省 45ms/趟（见本计划 §5.2）。
     */
    private fun resolveCalleeCached(
        call: PsiMethodCallExpression,
        resolveMemo: MutableMap<String, CalleeResolution>,
    ): PsiMethod? {
        val key = signatureKeyOf(call) ?: return resolveCallee(call)
        val cached = resolveMemo[key]
        if (cached != null) {
            // 可复用才复用；有重载（或首次就没解析出来）→ 退回逐元素解析
            return if (cached.reusableBySignature) cached.method else resolveCallee(call)
        }
        val resolved = resolveCallee(call)
        // 「方法名在该类上是否唯一」**只在解析成功时算一次**：`findMethodsByName` 是索引查询，
        // 按 marker 调会在多 callee 语料里退化成每枚一次索引（实测 400 枚 ≈ 100ms）
        resolveMemo[key] = CalleeResolution(resolved, isUniqueNameInOwner(resolved))
        return resolved
    }

    /** 方法名在其声明类上唯一（无重载）⇒ 同签名复用安全。 */
    private fun isUniqueNameInOwner(method: PsiMethod?): Boolean {
        if (method == null) return false
        val owner = method.containingClass ?: return false
        return owner.findMethodsByName(method.name, true).size == 1
    }

    /** 签名去重的一条结果：callee 本体 + 「同签名能否复用」的预判。 */
    private class CalleeResolution(val method: PsiMethod?, val reusableBySignature: Boolean)

    /**
     * T2 的签名键：`外层类限定名|qualifier 文本|方法名|实参个数`。
     *
     * 缺一不可：外层类防跨类串味（内部类/匿名类是独立作用域）；qualifier 文本区分 `a.qry()` 与
     * `b.qry()`；实参个数把同名不同参的调用分开（剩余的重载歧义由 [resolveCalleeCached] 的守卫兜住）。
     * 任一段拿不到（无 qualifier、无类、无方法名）⇒ 返回 null，调用方退回完整解析（不去重）。
     */
    private fun signatureKeyOf(call: PsiMethodCallExpression): String? {
        val ref = call.methodExpression as? PsiReferenceExpression ?: return null
        val name = ref.referenceName ?: return null
        val qualifier = ref.qualifierExpression?.text ?: return null
        val owner = PsiTreeUtil.getParentOfType(call, PsiClass::class.java)?.qualifiedName ?: return null
        val arity = call.argumentList?.expressions?.size ?: 0
        return "$owner|$qualifier|$name|$arity"
    }

    /**
     * T-CallSitePerf T1：语句三态查询的**趟内去重**（一句/一趟只查一次）。
     *
     * 实测：`lookupStatementAnchors` 单次 508µs（索引查询 + `PsiManager.findFile` + 语句锚遍历），
     * 而原状是**每个 marker 查一次**——800 调用点/1 条语句 = 800 次 = 64.5ms，400 调用点/40 条 =
     * 400 次 ≈ 200ms（语料 B 首趟 266.7ms 的主体）。趟内去重把这两条分别压到 **1 次 / 40 次**。
     *
     * ## 为什么**不**做跨趟缓存（原设计的 L2 项目级 `CachedValue` 已拆）
     *
     * 仓库守卫 [cn.song.mybatisplus.visualizer.convention.CacheInvalidationStampGuardTest] 明令：
     * 缓存载体文件里**不得**出现 `PsiModificationTracker`。理由（L64 真机教训）是本插件自己就会写
     * PSI（预览写 exec 文件、临时 PsiFile、对话框改文档），拿「任意 PSI 改动」当失效基准 ⇒ 每次用户
     * 操作都把缓存判旧，缓存退化成「每次重扫」。
     *
     * 换基准（结构版本 + TTL）对本函数**不成立**：`Found` 里持有 `XmlAttributeValue` PSI，TTL 窗口内
     * 语句被删/改名时图标会续命，直接违反「缓存不得给不存在的目标续命」这条已验收语义（N7）。
     * 折中读数：跨趟缓存每趟只省 **1 次 resolve + 1 次扫描 + 1 次查询 ≈ 0.5ms**（T1/T2 已把开销摊成
     * 「每趟每语句一次」），而 800 调用点整趟实测 10.5ms（单测稳态）/ 7ms（真机暖态）——省下的
     * 0.5ms 换不来上面那条语义风险，故**只保留趟内去重**。
     *
     * 缓存纪律：`Unknown` 只在**本趟内**复用（同一趟里索引状态不会变），不落任何跨趟容器。
     */
    private fun lookupOf(
        project: Project,
        statement: IbatisCallSiteTargets.StmtRef,
        key: String,
        lookupMemo: MutableMap<String, IbatisXmlStatementTargets.Lookup>,
    ): IbatisXmlStatementTargets.Lookup =
        lookupMemo.getOrPut(key) {
            lookupQueryCount.incrementAndGet()
            IbatisXmlStatementTargets.lookupStatementAnchors(
                project,
                statement.statementId,
                statement.ownerNamespace,
            )
        }

    /**
     * G5：逐条走 [IbatisXmlStatementTargets.lookupStatementAnchors] 的三态，返回仍然成立的语句。
     *
     * 三态处理与定义处 provider 逐条对齐（见类 KDoc「三态不可折叠」）：缓存只能扛「暂时查不了」，
     * **不扛**「目标已经没了」——`Absent` 必须收回正缓存，否则改语句 id / 删语句后图标续命不消失。
     *
     * 返回值直接收成 [ReachedStatement]（纯数据），marker 的点击 handler 只持有它，不持有慢趟 PSI。
     */
    private fun survivingStatements(
        project: Project,
        statements: List<IbatisCallSiteTargets.StmtRef>,
        lookupMemo: MutableMap<String, IbatisXmlStatementTargets.Lookup>,
    ): List<ReachedStatement> {
        val surviving = ArrayList<ReachedStatement>(statements.size)
        for (statement in statements) {
            val key = cacheKey(project, statement.statementId, statement.ownerNamespace)
            val snapshot = ReachedStatement(statement.statementId, statement.ownerNamespace)
            when (lookupOf(project, statement, key, lookupMemo)) {
                // ① 确定存在：入正缓存并保留
                is IbatisXmlStatementTargets.Lookup.Found -> {
                    // T-PerfSweep36 券01：超帽整包清空（家族收口，样板 = HqlForwardedParamIndex.cache）
                    if (resolvedCallSiteKeys.size >= MAX_ENTRIES) resolvedCallSiteKeys.clear()
                    resolvedCallSiteKeys.add(key)
                    surviving.add(snapshot)
                }
                // ② 暂时查不了（索引重建中 / 候选 PSI 瞬时取不到）：本会话确认过的继续显示，
                //    不摘图标、不动缓存
                IbatisXmlStatementTargets.Lookup.Unknown ->
                    if (resolvedCallSiteKeys.contains(key)) surviving.add(snapshot)
                // ③ 确定不存在（语句被删/改名、namespace 改了）：收回缓存并剔除——缓存不得给
                //    不存在的目标续命
                IbatisXmlStatementTargets.Lookup.Absent -> {
                    resolvedCallSiteKeys.remove(key)
                }
            }
        }
        return surviving
    }

    /** 单枚图标的构造（三条产出路径共用同一形态：同一图标、同一 alignment、同一 accessible name）。 */
    private fun buildMarker(
        anchor: PsiElement,
        reached: List<ReachedStatement>,
    ): LineMarkerInfo<*> =
        LineMarkerInfo(
            anchor,
            anchor.textRange,
            // 与定义处、XML 语句行预览同一枚图标实例（同一动作同一图标，避免两枚样式漂移）
            IbatisXmlGutterLineMarkerProvider.SQL_PREVIEW_ICON,
            { tooltipOf(reached) },
            CallSitePreviewHandler(reached),
            GutterIconRenderer.Alignment.CENTER,
            { MpSqlVisualizerBundle.message("gutter.callSitePreview.accessible.name") },
        )

    /**
     * tooltip：单条给语句 id（用户能直接认出是哪条语句），多条给条数 + 「点击选择」
     * （计划 §5.5；两个键都是单参 `{0}`）。
     */
    private fun tooltipOf(reached: List<ReachedStatement>): String =
        if (reached.size == 1) {
            MpSqlVisualizerBundle.message("gutter.callSitePreview.tooltip", reached[0].statementId)
        } else {
            MpSqlVisualizerBundle.message("gutter.callSitePreview.tooltip.multi", reached.size)
        }

    /**
     * 一条「该调用处可达的语句」的**纯数据快照**。
     *
     * 点击期只带它进后台（不跨线程持有慢趟算出的 PSI：慢趟的 `StmtRef.call` 到点击时可能已失效，
     * 而 `(statementId, ownerNamespace)` 是字符串，永远可重新解析）。
     */
    internal data class ReachedStatement(val statementId: String, val ownerNamespace: String?)

    /**
     * 点击处理：1 条直接预览；多条后台解析候选锚 + EDT 弹 [SqlSelectionDialog]，选中后走同一条
     * `previewAsync → IbatisStatementPreview.previewResolved` 链路（与定义处预览逐字节同源）。
     *
     * 解析/弹窗失败一律不抛穿（`ProcessCanceledException` 除外——取消必须上抛），最坏结果是
     * 「点了没反应」，不会把异常丢进 EDT。
     */
    private class CallSitePreviewHandler(
        private val reached: List<ReachedStatement>,
    ) : GutterIconNavigationHandler<PsiElement> {

        override fun navigate(e: MouseEvent?, elt: PsiElement) {
            val project = elt.project
            if (reached.size == 1) {
                preview(project, reached[0])
                return
            }
            openSelection(project)
        }

        /** 单条预览：只把字符串带进后台块（PSI 不跨线程读；解析链自己持读锁）。 */
        private fun preview(project: Project, statement: ReachedStatement) {
            val statementId = statement.statementId
            val ownerNamespace = statement.ownerNamespace
            SqlPreviewService.previewAsync(project, {
                IbatisStatementPreview.previewResolved(project, statementId, ownerNamespace)
            }) { result ->
                SqlPreviewService.showResult(project, result)
            }
        }

        /**
         * 多条：后台 ReadAction 里把每条语句解析成 `id` 属性值元素并预计算弹窗行（摘要＝语句 id，
         * 详情＝语句标签首行片段），EDT 只构造纯 UI（[SqlSelectionDialog] 构造不碰 PSI）。
         */
        private fun openSelection(project: Project) {
            val snapshot = reached.toList()
            ApplicationManager.getApplication().executeOnPooledThread {
                @Suppress("DEPRECATION") // T-M52 同款：ReadAction.compute(ThrowableComputable) 在 262 标 deprecated；243 编译目标仅此重载可用
                val resolved = guarded<List<Pair<ReachedStatement, XmlAttributeValue>>> {
                    ReadAction.compute<List<Pair<ReachedStatement, XmlAttributeValue>>, Throwable> {
                        snapshot.mapNotNull { statement ->
                            IbatisXmlStatementTargets
                                .resolveStatementAnchors(project, statement.statementId, statement.ownerNamespace)
                                .firstOrNull()
                                ?.let { anchor -> statement to anchor }
                        }
                    }
                } ?: return@executeOnPooledThread
                // 全都没解析出来（期间被删/改名）：不弹空弹窗，静默收工
                if (resolved.isEmpty()) return@executeOnPooledThread
                @Suppress("DEPRECATION")
                val rows = guarded<List<SqlSelectionDialog.Row>> {
                    ReadAction.compute<List<SqlSelectionDialog.Row>, Throwable> {
                        resolved.map { (statement, anchor) ->
                            SqlSelectionDialog.Row.of(statement.statementId, statementTagFirstLine(anchor))
                        }
                    }
                } ?: return@executeOnPooledThread
                ApplicationManager.getApplication().invokeLater {
                    showSelection(project, resolved, rows, onPreview = { statement -> preview(project, statement) })
                }
            }
        }

        /** 语句标签首行片段（弹窗详情行）：`<select id="…" …>` 这一行；超长由 [SqlSelectionDialog.Row.of] 截断。 */
        private fun statementTagFirstLine(anchor: XmlAttributeValue): String {
            // id 属性值元素 → 属性 → 语句标签（与 IbatisStatementPreview.resolveStatementTag 同一上爬）
            val tag = anchor.parent?.parent as? XmlTag ?: return anchor.value
            return tag.text.lineSequence().firstOrNull()?.trim() ?: ""
        }

        /**
         * 后台解析的失败收口：`ProcessCanceledException` 上抛（取消 ≠ 失败），其余异常一律吞成 null。
         * 本函数只在**用户点击**路径上跑，吞异常＝「点了没反应」，比把栈丢进 EDT 安全。
         */
        private fun <T> guarded(block: () -> T): T? =
            try {
                block()
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: Throwable) {
                if (FatalErrors.isFatal(e)) throw e
                LOG.debug("[gutter] call-site selection failed: ${e.message}")
                null
            }
    }

    companion object {

        /**
         * T-CallSitePerf 计数（测试/探针读数用，生产只多一次自增）：把「优化了」变成可证伪的读数——
         * 800 个同签名调用点，[resolveCallCount] 必须显著小于 800；同一条语句，[lookupQueryCount] 必须为 1。
         */
        internal val resolveCallCount: java.util.concurrent.atomic.AtomicInteger = java.util.concurrent.atomic.AtomicInteger()
        internal val lookupQueryCount: java.util.concurrent.atomic.AtomicInteger = java.util.concurrent.atomic.AtomicInteger()
        internal val scanPassCount: java.util.concurrent.atomic.AtomicInteger = java.util.concurrent.atomic.AtomicInteger()

        /**
         * L3 语句级正缓存（应用级；键见 [cacheKey]）。
         *
         * 语义边界与定义处 [IbatisJavaToXmlLineMarkerProvider.resolvedIbatisKeys] 完全一致：
         * 只扛「暂时查不了不摘图标」，**不扛**「目标已经没了」——`Absent` 一律收回。
         *
         * T-PerfSweep36 券01 家族收口：应用级「locationHash 键、项目关闭不清理」正缓存——补
         * [MAX_ENTRIES] 帽，超帽**整包清空**（样板 = `HqlForwardedParamIndex.cache`：条目极轻，
         * 清空比重排便宜）。清空后最长代价＝下一趟对已确认语句重查一次索引，无正确性影响。
         */
        internal val resolvedCallSiteKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

        private val LOG = Logger.getInstance(IbatisCallSitePreviewLineMarkerProvider::class.java)

        /**
         * T3（FR-0061）：EDT 弹框前的锚点复核 + 选中回调的二次复核。
         *
         * 从 BGT 解析出 [resolved] 到用户点选之间隔着任意长的模态停留期，期间编辑器重解析会把锚点打掉。
         * 这里在弹框前剔除失效锚点（行表按同一批下标同步剔除，保持候选/行一一对应），全失效则沿用原有
         * 「空表静默收工」分支；回调命中后（仍按**对象身份 `===`**，不用 id 反推）再复核一次，失效则
         * 只记 debug 日志并安全退出——正常路径的行为逐字不变。
         *
         * [dialog] / [onPreview] 是生产接线的显式参数（默认 [dialog] 走真弹窗），让 light 测试能同步驱动
         * 同一段逻辑，不必在 headless 里 show() 真模态框。
         */
        internal fun showSelection(
            project: Project,
            resolved: List<Pair<ReachedStatement, XmlAttributeValue>>,
            rows: List<SqlSelectionDialog.Row>,
            onPreview: (ReachedStatement) -> Unit,
            dialog: (
                List<XmlAttributeValue>,
                List<SqlSelectionDialog.Row>,
                (XmlAttributeValue) -> Unit,
            ) -> Unit = { anchors, displayRows, onSelect ->
                SqlSelectionDialog(project, anchors, displayRows, onSelect).show()
            },
        ) {
            if (project.isDisposed) return
            val (validResolved, validRows) = filterValidAnchors(resolved, rows)
            if (validResolved.isEmpty()) {
                LOG.debug("[gutter] call-site anchors invalidated before selection; skip dialog")
                return
            }
            dialog(validResolved.map { it.second }, validRows) { anchor ->
                resolveSelectedStatement(validResolved, anchor)?.let(onPreview)
            }
        }

        /** 只留弹框时仍然有效的锚点；行表按同一批下标过滤，避免候选与摘要错行。 */
        internal fun filterValidAnchors(
            resolved: List<Pair<ReachedStatement, XmlAttributeValue>>,
            rows: List<SqlSelectionDialog.Row>,
        ): Pair<List<Pair<ReachedStatement, XmlAttributeValue>>, List<SqlSelectionDialog.Row>> {
            val surviving = resolved.mapIndexedNotNull { index, pair ->
                pair.takeIf { it.second.isValid }?.let { index to it }
            }
            return surviving.map { it.second } to surviving.map { rows[it.first] }
        }

        /**
         * 选中项回映射：身份 `===` 命中后再查一次 [XmlAttributeValue.isValid]（模态框停留期可能失效）。
         * 命中不到或已失效都返回 null；失效单独记一行 debug，避免无痕静默 no-op。
         */
        internal fun resolveSelectedStatement(
            resolved: List<Pair<ReachedStatement, XmlAttributeValue>>,
            anchor: XmlAttributeValue,
        ): ReachedStatement? {
            val selected = resolved.firstOrNull { it.second === anchor } ?: return null
            if (!selected.second.isValid) {
                LOG.debug("[gutter] call-site anchor invalidated while selection dialog was open; skip preview")
                return null
            }
            return selected.first
        }

        /**
         * T-PerfSweep36 券01 家族收口：应用级正缓存条目数上界（超过即整包清空，不设 LRU——
         * 条目极轻，清空比重排便宜，样板 = `HqlForwardedParamIndex.cache`）。本文件的
         * [resolvedCallSiteKeys] / [densityLoggedKeys] / [projectGateCache] 三容器同帽；
         * 语句/调用点数级的量，正常工程远达不到。取值与 `WrapperCache.DEFAULT_MAX_ENTRIES` 对齐。
         */
        internal const val MAX_ENTRIES = 512

        /**
         * G0 每工程一次缓存：`locationHash|rootModCount` → 工程内是否有 sqlMap 语句映射文件。
         *
         * T-PerfSweep36 券01 家族收口：结构变更（模块/依赖/库根增删）会换 rootModCount 产生新键，
         * 旧键原样残留。写入统一走 [gateCachePut]——同 locationHash 的新键落表时清掉该工程全部
         * 旧键，残留从「每次结构 churn 累积一条」降为「每工程 ≤1 条」；总量另有 [MAX_ENTRIES] 帽。
         */
        private val projectGateCache: MutableMap<String, Boolean> = ConcurrentHashMap()

        /** 测试缝（T-PerfSweep36 券01）：G0 门缓存只读快照——生产不调用。 */
        internal val projectGateCacheForTest: Map<String, Boolean>
            get() = projectGateCache.toMap()

        /** 生产默认 dumb 判定（形态承 [IbatisJavaToXmlLineMarkerProvider.isDumbProvider]）。 */
        private val DEFAULT_IS_DUMB: (Project) -> Boolean = { project ->
            runCatching { DumbService.isDumb(project) }.getOrDefault(false)
        }

        /** 生产默认 G0 项目门（见 [hasSqlMapStatements]）。 */
        private val DEFAULT_PROJECT_HAS_IBATIS: (Project) -> Boolean = { project ->
            hasSqlMapStatements(project)
        }

        /** 测试缝：dumb 判定（生产＝`DumbService.isDumb`）。 */
        internal var isDumbProvider: (Project) -> Boolean = DEFAULT_IS_DUMB

        /** 测试缝：G0 项目门（生产＝工程内有 sqlMap 语句映射文件，按项目结构版本缓存）。 */
        internal var projectHasIbatisProvider: (Project) -> Boolean = DEFAULT_PROJECT_HAS_IBATIS

        /** P5 密度门 Registry 键（`plugin.xml` 的 `<registryKey>` 已登记，默认见 [DEFAULT_MAX_CANDIDATES]）。 */
        internal const val MAX_CANDIDATES_REGISTRY_KEY = "sqlvis.gutter.callSiteMaxCandidates"

        /** `[gutter-perf]` 观测阈值：候选数达到这个量才打行（日常文件不打）。 */
        internal const val PERF_LOG_MIN_CANDIDATES = 50

        /** `[gutter-perf]` 观测阈值：单趟耗时达到这个毫秒数才打行（与候选数取「或」）。 */
        internal const val PERF_LOG_MIN_MS = 10L

        /**
         * 密度门默认阈值：单趟单文件的候选调用上限（0/负数＝关闭）。
         *
         * `T-CallSitePerf` 收口后从 400 上调到 2000：实测优化后稳态 ≈12.5µs/候选（800 候选 = 10.5ms），
         * 400 会把「800 调用点的生成文件」整份挡掉、白白浪费已经摊平的成本。2000 对应最坏稳态
         * ≈25ms，仍在后台 pass 可接受区间；再往上就是生成代码，整份让位。
         */
        internal const val DEFAULT_MAX_CANDIDATES = 2000

        /** 生产默认阈值读取（键未登记等异常兜底回默认值，形态承 [GutterWarmScheduler.readDelayMs]）。 */
        private val DEFAULT_MAX_CANDIDATES_PROVIDER: () -> Int = {
            runCatching { Registry.intValue(MAX_CANDIDATES_REGISTRY_KEY, DEFAULT_MAX_CANDIDATES) }
                .getOrDefault(DEFAULT_MAX_CANDIDATES)
        }

        /** 测试缝：P5 密度门阈值（0/负数＝关闭密度门）。 */
        internal var maxCandidatesProvider: () -> Int = DEFAULT_MAX_CANDIDATES_PROVIDER

        /**
         * 密度门日志去重集（每条「文件 + 候选数 + 阈值」只记一次）。
         *
         * 不做去重就会在超限大文件里**每趟刷一条**——daemon 每趟都会重新判定，日志会被刷屏，
         * 与 `IbatisJavaToXmlLineMarkerProvider.optimisticLoggedKeys` 同一纪律。
         *
         * T-PerfSweep36 券01 家族收口：补 [MAX_ENTRIES] 帽 + 超帽整包清空（样板 =
         * `HqlForwardedParamIndex.cache`）；internal 供帽语义定向单测预置读数（生产只增查）。
         */
        internal val densityLoggedKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** 密度门触发：一次 debug 日志（见 [densityLoggedKeys] 的去重口径）。 */
        private fun logDensityOnce(project: Project, candidates: Int, max: Int) {
            // T-PerfSweep36 券01：超帽整包清空（家族收口，样板 = HqlForwardedParamIndex.cache）
            if (densityLoggedKeys.size >= MAX_ENTRIES) densityLoggedKeys.clear()
            if (!densityLoggedKeys.add("${project.locationHash}|$candidates|$max")) return
            LOG.debug("[gutter] call-site skipped: candidates=$candidates > max=$max (density gate)")
        }

        /**
         * L3 正缓存键：`locationHash|` + 语句身份（`ns.id` 形态直接用语句 id；裸 id 带上
         * `ownerNamespace`——同一个裸 id 在不同 DAO 上可能偏好不同的 sqlMap 文件）。
         *
         * 与 [IbatisJavaToXmlLineMarkerProvider.cacheKey] 同口径：`locationHash` 前缀消除跨工程撞键
         * （应用级静态容器、项目关闭不清理）。
         */
        internal fun cacheKey(project: Project, statementId: String, ownerNamespace: String?): String =
            "${project.locationHash}|" +
                if (statementId.contains('.')) statementId else "$statementId@${ownerNamespace ?: ""}"

        /** 测试缝：清空三层缓存并恢复生产默认的门（生产代码不调用）。 */
        internal fun resetForTest() {
            resolvedCallSiteKeys.clear()
            projectGateCache.clear()
            densityLoggedKeys.clear()
            resolveCallCount.set(0)
            lookupQueryCount.set(0)
            scanPassCount.set(0)
            isDumbProvider = DEFAULT_IS_DUMB
            projectHasIbatisProvider = DEFAULT_PROJECT_HAS_IBATIS
            maxCandidatesProvider = DEFAULT_MAX_CANDIDATES_PROVIDER
        }

        /**
         * G0 项目门：工程里存在 iBatis 语句映射文件（自定义索引 [SqlMapNamespaceIndex] 的 `all` 键）。
         *
         * 为什么用「有 `<sqlMap>` 语句映射文件」而不是 classpath 探针：本功能要预览的是**语句**，
         * 工程里有 iBatis jar 但一条 `<sqlMap>` 都没有时反查注定零命中（计划 §七 N5 的负例口径就是
         * 「无 `<sqlMap>`」）。缓存键带 `locationHash` + [ProjectRootModificationTracker] 版本——
         * 模块/依赖/库根或文件增删才重算，其余时间零索引查询（计划 §5.4 P1）。
         */
        private fun hasSqlMapStatements(project: Project): Boolean {
            val locationHash = project.locationHash
            val rootModCount = ProjectRootModificationTracker.getInstance(project).modificationCount
            val key = "$locationHash|$rootModCount"
            projectGateCache[key]?.let { return it }
            val has = try {
                SqlMapNamespaceIndex.getAllSqlMapFiles(project).isNotEmpty()
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: IndexNotReadyException) {
                // 索引未就绪（dumb 竞态）：判否且**不缓存**——慢趟在 dumb 窗本就不产出（N8）
                return false
            }
            // T-PerfSweep36 券01：写入统一走 gateCachePut（同工程旧键清除，见其 KDoc）
            gateCachePut(locationHash, rootModCount, has)
            return has
        }

        /**
         * T-PerfSweep36 券01：G0 门缓存的**统一写入路径**（[hasSqlMapStatements] 生产写入与
         * 帽语义定向单测共用同一条边）。
         *
         * 同 locationHash 的新 rootModCount 键落表时，先清掉该工程的全部旧键——rootModCount
         * 单调递增，旧键永不再命中，留着只是结构 churn 的死重。残留从「每次结构变更累积一条」
         * 降为「每工程 ≤1 条」；跨工程（不同 locationHash）互不干扰。
         */
        internal fun gateCachePut(locationHash: String, rootModCount: Long, has: Boolean) {
            // T-PerfSweep36 券01：总量兜底帽（T2 同工程旧键清除之下，跨工程极度膨胀才触顶）——
            // 超帽整包清空（家族收口，样板 = HqlForwardedParamIndex.cache）
            if (projectGateCache.size >= MAX_ENTRIES) projectGateCache.clear()
            projectGateCache.keys.removeIf { it.startsWith("$locationHash|") && it != "$locationHash|$rootModCount" }
            projectGateCache["$locationHash|$rootModCount"] = has
        }
    }
}
