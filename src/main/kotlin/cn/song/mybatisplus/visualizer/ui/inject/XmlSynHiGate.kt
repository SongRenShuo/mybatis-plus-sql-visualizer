package cn.song.mybatisplus.visualizer.ui.inject

import cn.song.mybatisplus.visualizer.util.FatalErrors
import cn.song.mybatisplus.visualizer.util.LegacyKeyCompat
import com.intellij.lang.Language
import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.xml.XmlTag
import java.util.concurrent.CancellationException

/**
 * T-XmlSynHi D2/D3 门控 + T-XmlGap W1 区间级互补：让位从**宿主级**下沉到**区间级**。
 *
 * 让位清单（T-DevAcceptFix ④ 定案 + W1 修订）：
 *  1. 设置开关 [PluginSettings.state.xmlSynHiEnabled] 关闭（用户显式停用）→ 全族零注入；
 *  2. **准入区间**（[occupiedRanges]，D68 + W1）——枚举 `com.intellij.multiHostInjector` EP 的
 *     **全部**在册注入器（除本插件自身族），按喂入契约预筛（[MultiHostInjector.elementsToInjectIn]
 *     含宿主类型才会被平台喂入）后以 stub registrar 试调 `getLanguagesToInject`，记录其
 *     `addPlace` 的**区间**；[SqlMapperInjector] 只注入「这些区间之外」的余下部分。
 *     W1 前的形态是「任一命中即整宿主让位」——语句里只要有一个 `#{}`，整条语句的关键字/注释/
 *     字符串全部无色（Community 版 + 装第三方 MyBatis 插件即中招）。
 *     单个注入器试探抛异常 → 跳过它继续问下一个（不让一个坏注入器把本插件也拖成零着色）；
 *     EP 访问/枚举整体异常 → 返回全覆盖哨兵（fail-safe 保守让位）。
 *
 * 两条历史让位线**同批废止**（20261006 验收实测证伪「在位=覆盖」这一共同前提）：
 *  - 「平台 `SqlLanguageInjector` 类在场即让位」：该类在 243 构建发行物（599 jar）与用户真机
 *    IU-262.10968.63（1809 jar）全量扫描均不存在（现行平台 SQL 注入器为 EP 注册的
 *    SqlTypeBasedInjector，两代 javap 实证 `implements MultiHostInjector`，喂入类型全为 SQL PSI
 *    ——mapper XML 宿主平台从不会喂入、更不会着色）——类在场判定既失效又误伤；
 *  - 「第三方 MyBatis 插件安装且启用即让位」：用户真机上第三方插件处于启用状态，mapper 语句文本
 *    关键字仍无色（在位≠覆盖）——批发让位正是本次验收缺陷现场；现并入上条 per-host 探测，
 *    它真会给该宿主上色才让位。
 *
 * W1 实测补充（20261012，证据见 T-XmlGap 计划 §实施记录）：某商业插件的社区轨注入器被其自身的
 * 平台让位门挡住（Ultimate 专用能力缺席时整段跳过），其平台轨注入器的喂入类型是 `XmlTag`
 *（不在本门探测面）；用户真机另装的第三方插件**不注册任何注入器**。
 * 故 Ultimate 真机上本门不触发——W1 的价值在 Community 版（社区轨注入器活跃）与任何未来第三方注入器。
 *
 * 守卫族（非让位，自身 O(1)）：
 *  - 根/祖先标签属**语句宿主**（MyBatis `mapper` 或 iBatis `sqlMap`——T-Ibatis2Support 券 D 放宽，
 *    见 [inMapperFile] 的二次判定与热路径约束）；
 *  - 文本长度熔断（超长文本不扫描——万行级 mapper 的输入卡顿防线，V2/§D6）。
 */
object XmlSynHiGate {

    /** 文本长度熔断阈值：超过即不注入（防万行级标签的区间扫描卡顿；§D6 验收口径）。 */
    const val MAX_TEXT_LENGTH = 100_000

    /** 本插件族包前缀：EP 枚举命中自身注册项时排除（自身让位语义由本门其余各线负责）。 */
    private const val SELF_PACKAGE_PREFIX = "cn.song.mybatisplus."

    /**
     * D68 per-host 探测缝（布尔形态）。**null = 未覆写**——此时让位判定由 W1 的区间级探测推导
     * （[foreignOccupiedRangesProbe]，语义等价但信息更细：布尔形态表达不了「对方只占了一个 `#{}`」）。
     * 既有用例仍可置非 null 直接钉布尔形态（会注入/不会注入/抛异常三形态）。
     */
    internal var foreignInjectionProbe: ((Project?, PsiElement) -> Boolean)? = null

    /**
     * T-XmlGap W1 区间级探测缝：外来注入器对该宿主**实际占用**的区间（宿主坐标系）。
     *
     * 生产路径（[SqlMapperInjector]）只走区间——由 [InjectRangePlan] 算出「未被子集覆盖的余下区间」
     * 再注入，取代原「命中即整宿主放弃」。测试可直注区间清单（含全覆盖 = 让位、部分覆盖 = 互补）。
     */
    internal var foreignOccupiedRangesProbe: (Project?, PsiElement) -> List<TextRange> =
        { project, host -> defaultForeignOccupiedRanges(project, host) }
    /** F79 刀二（T-PerfSweep24）：per-host 探针结论 stamped memo（戳=含文件 PSI 修改戳＋在册注入器清单实例）。 */
    private class ProbeMemo(val psiStamp: Long, val injectorList: List<MultiHostInjector>, val ranges: List<TextRange>)

    private val foreignProbeMemo: MutableMap<PsiElement, ProbeMemo> =
        java.util.Collections.synchronizedMap(java.util.WeakHashMap<PsiElement, ProbeMemo>())

    // ------------------------------------------------------------------
    // V38 计数缝（诊断，默认关）
    // ------------------------------------------------------------------

    private const val PROBE_TRACE_PROP = "sqlv.probeTrace"
    private const val LEGACY_PROBE_TRACE_PROP = "mpsv.probeTrace"

    /** 系统属性新→旧回退（T-SqlvNaming：老 `-Dmpsv.probeTrace=true` 继续生效）。 */
    internal fun resolveProbeTraceEnabled(): Boolean =
        LegacyKeyCompat.systemProperty(PROBE_TRACE_PROP, LEGACY_PROBE_TRACE_PROP) == "true"

    /**
     * T-PerfSweep25 通道 1 ③（V38）：F79 残留探针税**量级实测**所需的计数缝。
     *
     * 量级不可静态推算——探针被问几次取决于真机编辑动作与在册注入器形态（含第三方），
     * 故以开关式计数记录「[occupiedRanges] 每问：memo 命中 / 实探」的累计读数，每 100 问
     * 打一行到 idea.log（logger 名 `sqlv.v38`），供真机（沙盒 vmoptions 注
     * `-Dsqlv.probeTrace=true`，兼容旧键 `-Dmpsv.probeTrace=true`）直读：
     * 某次编辑动作前后两行读数之差 = 该动作的问询量与实探量。
     *
     * 成本：开关为类加载期读一次系统属性的字段（测试可翻转），**关闭时每问只多一次布尔读**
     * （零增量分配、无 Timer/无正则，符合红线族）；开启时每问两次 AtomicLong 增量，仅诊断期承担。
     */
    internal var probeTraceEnabled: Boolean = resolveProbeTraceEnabled()
    private val traceCalls = java.util.concurrent.atomic.AtomicLong()
    private val traceMemoHits = java.util.concurrent.atomic.AtomicLong()
    private val traceProbeRuns = java.util.concurrent.atomic.AtomicLong()
    private val traceLog = com.intellij.openapi.diagnostic.Logger.getInstance("sqlv.v38")

    private fun traceCall(memoHit: Boolean) {
        if (!probeTraceEnabled) return
        val total = traceCalls.incrementAndGet()
        if (memoHit) traceMemoHits.incrementAndGet() else traceProbeRuns.incrementAndGet()
        if (total % 100L == 0L) {
            traceLog.info("[V38] probeCalls=$total memoHits=${traceMemoHits.get()} probeRuns=${traceProbeRuns.get()}")
        }
    }

    /**
     * V38 计数缝读数快照（calls / memoHits / probeRuns 三累计）。真机读数由 idea.log 的
     * `[V38]` 行直读；本快照供测试直读（免日志解析）。
     */
    internal fun probeTraceSnapshot(): LongArray =
        longArrayOf(traceCalls.get(), traceMemoHits.get(), traceProbeRuns.get())

    /** V38 计数缝复位（测试用；真机不需要——进程级累计即读数）。 */
    internal fun resetProbeTraceForTest() {
        traceCalls.set(0); traceMemoHits.set(0); traceProbeRuns.set(0)
    }


    /**
     * 默认区间探针：EP 枚举（项目级）+ [foreignInjectorsOccupiedRanges]（读
     * `MultiHostInjector.MULTIHOST_INJECTOR_EP_NAME`，平台 util 模块编译期 API，243/262 双版
     * javap 实证同形态）。EP 访问/解析任何异常 → 返回**全覆盖哨兵**（保守让位，D68 口径）；
     * [ProcessCanceledException]/[CancellationException] 照平台契约原样上抛（吞掉会破坏取消协议）。
     */
    private fun defaultForeignOccupiedRanges(project: Project?, host: PsiElement): List<TextRange> = try {
        val proj = project ?: host.project
        foreignInjectorsOccupiedRanges(MultiHostInjector.MULTIHOST_INJECTOR_EP_NAME.getExtensions(proj), host)
    } catch (cancelled: ProcessCanceledException) {
        throw cancelled
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (t: Throwable) {
        if (FatalErrors.isFatal(t)) throw t // T-FP-02：fatal 透传
        InjectRangePlan.yieldAll(host.textLength)
    }

    /**
     * T-XmlGap W1：该宿主被外来注入器占用的区间表（生产入口）。
     *
     * 三条线：设置开关关闭 → 全覆盖哨兵（等价让位）；布尔缝被测试覆写 → 以它为准（true 全覆盖、
     * false 空表）；否则走区间探针。任一线抛异常 → 全覆盖哨兵（fail-safe 保守让位，D68 口径）。
     */
    fun occupiedRanges(project: Project?, host: PsiElement): List<TextRange> {
        if (!xmlSynHiEnabled()) return InjectRangePlan.yieldAll(host.textLength)
        return try {
            // F79 刀二（T-PerfSweep24）：per-host 探针结论 stamped memo——喂入面上探针是唯一重操作
            //（EP 枚举 O(1) 之后的逐注入器试探链，成本三方决定不可控），结论按「宿主弱身份＋含文件
            // PSI 修改戳＋在册注入器清单实例」缓存：修改戳变化 / 宿主重解析换对象 / 注入器清单换代
            // → 结论自动失效；探针异常走外层 catch 的 fail-safe 全覆盖且**不入缓存**（瞬时故障不得
            // 跨修改残留，恢复后下一问重探）。memo 覆盖布尔缝与区间探针**两条路径**（测试缝计数同口径）。
            val file = host.containingFile
            val psiStamp = file?.modificationStamp
            val injectorList = MultiHostInjector.MULTIHOST_INJECTOR_EP_NAME.getExtensions(project ?: host.project)
            if (file != null) {
                foreignProbeMemo[host]
                    ?.takeIf { it.psiStamp == psiStamp && it.injectorList === injectorList }
                    ?.let { traceCall(memoHit = true); return it.ranges }
            }
            traceCall(memoHit = false)
            val fresh = foreignInjectionProbe?.let { seam ->
                if (seam(project, host)) InjectRangePlan.yieldAll(host.textLength) else emptyList()
            } ?: foreignOccupiedRangesProbe(project, host)
            if (file != null) {
                // 全覆盖哨兵可能是 fail-safe 形态（探测失败）——不入缓存，恢复后下一问重探
                val failSafeShape =
                    fresh.size == 1 && fresh[0].startOffset == 0 && fresh[0].endOffset == host.textLength
                if (!failSafeShape) foreignProbeMemo[host] = ProbeMemo(psiStamp!!, injectorList, fresh)
            }
            fresh
        } catch (cancelled: ProcessCanceledException) {
            throw cancelled
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            if (FatalErrors.isFatal(t)) throw t // T-FP-02：fatal 透传
            InjectRangePlan.yieldAll(host.textLength)
        }
    }

    /**
     * 探测主体（internal 供测试直注注入器清单）：逐在册注入器（自身族除外）——
     *  1. 喂入契约预筛：`elementsToInjectIn` 含宿主类型才会被平台喂入（243
     *     `InjectedLanguageUtilBase.probeElementsUpInner` 同口径），不命中直接跳过（不咨询）；
     *  2. 命中者以 [ProbeRegistrar] 试调 `getLanguagesToInject`，`startInjecting` 被调用
     *     = 该注入器会对该宿主上色 → 让位；
     *  3. 单个注入器试探抛异常 → **跳过它继续问下一个**（T-DevAcceptFix ④：该注入器覆盖不可判，
     *     不让一个坏/怪注入器把本插件一起拖成零着色——「坏注入器⇒零着色」正是本次验收缺陷的
     *     原始形态；反方向的双写叠色风险由「真 startInjecting 才让位」的精确判定本身兜住）。
     *
     * F86 补口径（性能二十五轮，随 F79 同批）：咨询核心自身不缓存（PSI 随重解析失效）；生产路径
     * [occupiedRanges] 在本核心之上按 F79 刀二 stamped memo 缓存结论（宿主弱键＋文件修改戳＋
     * 注入器清单实例，任一换代即失效重探）。注入器清单每问每取（EP 内部有平台级缓存，
     * 取列表本身 O(1) 级）。性能注：喂入契约预筛使 SQL 系注入器（喂入类型全为 SQL PSI）对
     * XML 宿主零试探成本，但**喂入契约含 XML 宿主的三方注入器（如 MCH-Pro 社区轨）仍按次
     * 全价试调**——F79 前 probe 是每问成本主项，现由谓词前置（非 mapper/非白名单宿主零探针）
     * ＋stamped memo（通过守卫的宿主每修改戳至多一探）摊薄。
     */
    internal fun foreignInjectorsWouldInject(injectors: List<MultiHostInjector>, host: PsiElement): Boolean =
        probeInjectors(injectors, host).any { it.started }

    /**
     * T-XmlGap W1 区间主体（与 [foreignInjectorsWouldInject] 共用同一咨询核心）：返回外来注入器
     * 对该宿主**记录到的 addPlace 区间**并集（宿主坐标系，未排序未合并——由 [InjectRangePlan] 归一）。
     *
     * 与布尔形态的差别：布尔只要 `startInjecting` 被调即算「对方覆盖」，区间形态要求**确有 addPlace**
     * ——「调了 startInjecting 却没落任何 place」属畸形注入（平台侧会断言失败），不该让我们整宿主放弃。
     */
    internal fun foreignInjectorsOccupiedRanges(injectors: List<MultiHostInjector>, host: PsiElement): List<TextRange> =
        probeInjectors(injectors, host).flatMap { it.ranges }

    /** 单次咨询记录：`started` = 调过 `startInjecting`；`ranges` = 记录到的 addPlace 区间。 */
    private class ProbeRecord(val started: Boolean, val ranges: List<TextRange>)

    /**
     * 咨询核心（internal 供测试直注注入器清单）：逐在册注入器（自身族除外）——
     *  1. 喂入契约预筛：`elementsToInjectIn` 含宿主类型才会被平台喂入（243
     *     `InjectedLanguageUtilBase.probeElementsUpInner` 同口径），不命中直接跳过（不咨询）；
     *  2. 命中者以 [RangeRegistrar] 试调 `getLanguagesToInject`，记录 `startInjecting` 与每个
     *     `addPlace` 的区间；
     *  3. 单个注入器试探抛异常 → **跳过它继续问下一个**（T-DevAcceptFix ④：该注入器覆盖不可判，
     *     不让一个坏/怪注入器把本插件一起拖成零着色——「坏注入器⇒零着色」正是该次验收缺陷的
     *     原始形态）。
     *
     * F86 补口径（性能二十五轮，随 F79 同批）：咨询核心自身不缓存（PSI 随重解析失效）；生产路径
     * [occupiedRanges] 在本核心之上按 F79 刀二 stamped memo 缓存结论（宿主弱键＋文件修改戳＋
     * 注入器清单实例，任一换代即失效重探）。注入器清单每问每取（EP 内部有平台级缓存，
     * 取列表本身 O(1) 级）。性能注：喂入契约预筛使 SQL 系注入器（喂入类型全为 SQL PSI）对
     * XML 宿主零试探成本，但**喂入契约含 XML 宿主的三方注入器（如 MCH-Pro 社区轨）仍按次
     * 全价试调**——F79 前 probe 是每问成本主项，现由谓词前置（非 mapper/非白名单宿主零探针）
     * ＋stamped memo（通过守卫的宿主每修改戳至多一探）摊薄。
     */
    private fun probeInjectors(injectors: List<MultiHostInjector>, host: PsiElement): List<ProbeRecord> {
        val out = mutableListOf<ProbeRecord>()
        for (inj in injectors) {
            if (isSelfProvided(inj)) continue
            val record = try {
                if (inj.elementsToInjectIn().none { it.isInstance(host) }) continue
                val registrar = RangeRegistrar()
                inj.getLanguagesToInject(registrar, host)
                ProbeRecord(registrar.started, registrar.ranges)
            } catch (cancelled: ProcessCanceledException) {
                throw cancelled
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                if (FatalErrors.isFatal(t)) throw t // T-FP-02：fatal 透传
                continue
            }
            out += record
        }
        return out
    }

    /** 自身族判定：本插件包前缀的在册项不参与探测（自身让位由门其余各线负责）。 */
    private fun isSelfProvided(inj: MultiHostInjector): Boolean =
        inj.javaClass.name.startsWith(SELF_PACKAGE_PREFIX)

    /** 记录 `startInjecting` 与每个 `addPlace` 区间 的 stub registrar（探针专用；二参
     *  startInjecting 的接口默认实现委托一参——243 lib/util-8.jar 字节码实证，故只覆写一参
     *  即覆盖两种调用形）。 */
    private class RangeRegistrar : MultiHostRegistrar {
        var started = false
        val ranges = mutableListOf<TextRange>()

        override fun startInjecting(language: Language): MultiHostRegistrar {
            started = true
            return this
        }

        override fun addPlace(
            prefix: String?,
            suffix: String?,
            host: PsiLanguageInjectionHost,
            rangeInsideHost: TextRange,
        ): MultiHostRegistrar {
            ranges += rangeInsideHost
            return this
        }

        override fun doneInjecting() {}
    }

    /** 共通线让位判定（D2/D3 共用；不含 per-host 线——喂入税基准/缓存语义等 host 无关口径沿用此形）。 */
    fun shouldYield(project: Project?): Boolean = !xmlSynHiEnabled()

    /**
     * per-host 让位判定（D68 + W1）：**整宿主**都被对方占用才算让位（我方无处可注入）。
     *
     * W1 语义修订留痕：本方法曾以「占用区间非空」为判据——在区间形态下会把「对方只占了一个
     * `#{}`」也判成让位，正好抵消 W1 的互补收益（本类自测
     * `XmlSynHiGateRangeTest.testW1_部分占用_不让位` 抓出）。现改为按「宿主全段是否被覆盖」判定，
     * 与 [SqlMapperInjector] 的零注入条件严格一致（plan 为空）。
     */
    fun shouldYield(project: Project?, host: PsiElement): Boolean {
        val occupied = occupiedRanges(project, host)
        if (occupied.isEmpty()) return false
        return InjectRangePlan.plan(host.text, TextRange(0, host.textLength), occupied).isEmpty()
    }

    /**
     * F47（T-PerfQuick5，V38 选型）：设置开关快照——喂入税消解。
     *
     * 喂入面（性能十七轮 §5.1）= 任意 XML 族文件每 XmlText/XmlAttributeValue 每 pass 一次
     * shouldYield，原形态每次付 1 次 app 级服务查找（85ns/元素实测）。V38 两案实测（3002 喂入位）：
     * 快照直读 14ns/元素、per-psi-vfs-epoch memo 202ns/元素（查表+containingFile 反超服务查找）
     * ——**快照案占优落地**。F86/F79 更新（性能二十五轮）：快照读之外 W1 形态还有 per-host 探针
     * （F79 前 probe 每问全链白付、曾是每问成本主项而本注未登记）——现谓词前置（非 mapper/
     * 非白名单宿主零探针，SqlMapperInjector 守卫族全在 probe 之前）＋刀二 stamped memo（通过
     * 守卫的宿主每修改戳至多一探），设置快照读重新是常态唯一成本。刷新漏斗唯一：
     * [PluginSettings.loadState]（设置页 apply 与 JSON 导入均汇入，PluginSettingsPanel.apply
     * 末尾恒 loadState(s.copy())）；快照默认 true 同 State 默认值，测试环境无服务时语义不变。
     */
    @Volatile
    private var xmlSynHiEnabledSnapshot: Boolean = true

    /** 快照刷新（PluginSettings.loadState 唯一漏斗调用；测试经 loadState 走同一路径）。 */
    internal fun refreshXmlSynHiEnabledSnapshot(enabled: Boolean) {
        xmlSynHiEnabledSnapshot = enabled
    }

    private fun xmlSynHiEnabled(): Boolean = xmlSynHiEnabledSnapshot

    /** 语句文本守卫：祖先链含语句宿主标签（`mapper` / iBatis `sqlMap`，见 [inMapperFile]）+ 文本长度未超熔断。 */
    fun allowStatementText(tag: XmlTag): Boolean {
        if (!inMapperFile(tag)) return false
        if (tag.textLength > MAX_TEXT_LENGTH) return false
        return true
    }

    /**
     * 属性值守卫：属性名 ∈ 注入白名单 + 长度熔断。
     *
     * ## 白名单**有意不扩到 iBatis 属性**（T-Ibatis2Support 券 D 的决定，勿按「补齐」直觉回退）
     *
     * 券 D 曾拟把 iBatis 动态标签属性（`property`/`compareProperty`/`compareValue`/`prepend`/`refid`/
     * `parameterClass`/`resultClass`/`jdbcType`/`javaType`/`mode`/`type`/`column`/`select`/…）并进本表。
     * 实测否决，两条独立理由：
     *
     * 1. **本表只按属性名取值、不含文件上下文**——而 iBatis 属性名与 MyBatis 属性名大面积重叠
     *    （`MyBatisXmlCompletionData.kt:52/146/151-152/157/170-188/189`：`javaType`/`jdbcType`/`mode`/
     *    `numericScale`/`resultMap`/`refid`/`resultSetType`/`fetchSize`/`timeout`/`keyProperty`/
     *    `property`/`column`/`select`/`type` 全是 MyBatis 侧在册属性）。并进来 = 在 MyBatis `<mapper>`
     *    文件里**新增**这些属性值的注入（词法上色），直接违反券 D 的「绝不改变 MyBatis 路径行为」。
     * 2. **iBatis 属性值的语义与本注入语言不匹配**：本注入语言 `MpSqlMapper` 的属性值通道是为
     *    MyBatis 的 OGNL 表达式设计的（`SqlMapperInjector` D3 段 + `XmlSqlCompletionContributor.
     *    addAttributeValueCompletions` 的 `test`/`value`/`collection` → OGNL 分流）。iBatis 属性值
     *    是**属性名/字面量**（`property="orgName"`、`compareValue="1"`），没有表达式语言；给它接上
     *    OGNL/MyBatis 符号源只会产出错误候选（且 `resolveXml` 走根 `namespace` 找 Mapper 接口，
     *    iBatis 无 namespace ⇒ 上下文恒空）。
     *
     * 结论：**属性白名单一个 iBatis 属性都不加**，iBatis 只放宽 `inMapperFile`（语句文本注入）。
     * 现表白名单是 MyBatis 原样（`open`/`close` 是 MyBatis `<foreach>`/`<trim>` 既有项，非本券新增）。
     */
    fun allowAttributeValue(name: String, value: String): Boolean {
        if (value.length > 4096) return false
        return name in ATTRIBUTE_WHITELIST
    }

    private val ATTRIBUTE_WHITELIST = setOf(
        "test", "value", "collection", "item", "index",
        "open", "close", "separator", "prefix", "prefixOverrides", "suffixOverrides",
    )

    /**
     * 祖先链是否**语句宿主**文件（MyBatis `mapper` 或 iBatis `sqlMap`）。
     *
     * T-Ibatis2Support 券 D 放宽（原形态只认 `mapper`）：iBatis 的语句映射文件根元素是 `<sqlMap>`
     * （`IbatisXmlRecognizer.IBATIS_ROOT_TAGS` 的语句映射侧；`<sqlMapConfig>` 是全局配置、不含语句，
     * **不**在此列）。
     *
     * ## 二次判定（券 D 硬要求）
     *
     * 本放宽**自带**一条廉价二次判据：**根标签名恰为 `sqlMap`**（大小写不敏感，O(1) 字符串比较）。
     * 它与 MyBatis 的 `mapper` 根名**不相交**，故对任何 MyBatis `<mapper>` 文件本函数的判定结果
     * 与放宽前逐字节一致（`contains("mapper")` 宽松线原样保留）。
     *
     * **热路径约束（勿改）**：注入是**每文件/每元素级**调用，这里**不得**调
     * `IbatisXmlRecognizer.sqlMapClientOnClasspath`（`JavaPsiFacade.findClass` 索引查询），也不得读
     * DOCTYPE/文档 prolog——只用已到手的根标签名。更严的三选二识别（classpath + DOCTYPE）属
     * gutter/预览接管链的口径（`IbatisXmlRecognizer.recognize(file)`），不属注入热路径。
     *
     * 放宽口径的误差面（如实登记）：一个**非 iBatis** 的 XML 若恰以 `<sqlMap>` 为根且含
     * `select/insert/update/delete` 标签，其语句文本会获得本插件的 SQL 注入着色。该形态在真实
     * 工程中不存在（`sqlMap` 根即 iBatis 语句映射文件的定义），且后果仅为「多着色」而非「改语义」。
     */
    fun inMapperFile(tag: XmlTag): Boolean {
        var cur: XmlTag? = tag
        while (cur != null) {
            if (cur.name.equals("mapper", ignoreCase = true)) return true
            cur = cur.parentTag
        }
        val root = rootTagOf(tag) ?: return false
        return root.name.contains("mapper", ignoreCase = true) || isSqlMapRootName(root.name)
    }

    /**
     * 语句宿主的**根标签名**判定（O(1)，廉价）：MyBatis `mapper` 或 iBatis `sqlMap`。
     * 与 [inMapperFile] 同一口径的「文件级」入口，供 §2.3 表里除 `inMapperFile` 之外的根判定共用。
     * 现用方：折叠 / 反缩进 / 变更局部性 / 模板上下文（四个文件的文件级判定）与补全的 iBatis 分支——
     * 这些判定只看文件根名，
     * 不走祖先链（它们的作用对象本身就是语句标签/文本）。
     */
    fun isStatementHostRootName(rootTagName: String?): Boolean =
        rootTagName == MYBATIS_MAPPER_ROOT_TAG || isSqlMapRootName(rootTagName)

    /**
     * **iBatis 语句映射文件**判定（根名 `sqlMap`）。供「MyBatis 形态能力」显式排除 iBatis 用——
     * 例如 `ParamBraceTypedHandler` 敲 `#` 自动补 `{}`（`#{}` 是 MyBatis 语法；iBatis 用 `#name#`，
     * 在 iBatis 文件里补 `{}` 是**写入错误语法**，必须排除）。
     */
    fun isIbatisSqlMapRoot(tag: XmlTag): Boolean = isSqlMapRootName(rootTagOf(tag)?.name)

    /** iBatis 语句映射文件根元素名（`sqlMap`）。**不**含 `sqlMapConfig`（全局配置，无语句体）。 */
    const val IBATIS_SQL_MAP_ROOT_TAG: String = "sqlMap"

    private const val MYBATIS_MAPPER_ROOT_TAG: String = "mapper"

    private fun isSqlMapRootName(name: String?): Boolean =
        name != null && name.equals(IBATIS_SQL_MAP_ROOT_TAG, ignoreCase = true)

    private fun rootTagOf(tag: XmlTag): XmlTag? =
        tag.containingFile?.let { (it as? com.intellij.psi.xml.XmlFile)?.rootTag }
}
