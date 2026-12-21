package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.psi.EntityClassResolver
import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.SmartPsiElementPointer
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiShortNamesCache
import java.util.concurrent.ConcurrentHashMap

/**
 * 实体别名反查的**有界扫描**（T-GutterDupFreeze S3，20261008 用户真机冻结事故）。
 *
 * 事故形态：`userMapper.selectList(<wrapper 链>)` 被误认成自定义 DAO HQL 后，预览链拿链源码里的
 * `from t_order` 去反查实体类——不存在的名字必然扫完整个项目（每个类短名一次 StubIndex 查询，
 * 索引未就绪期每次都是随机磁盘读），实测 70 秒；该扫描跑在 `ReadAction.compute`（不可取消）里，
 * 读锁全程不放 → EDT 等读许可被冻结、平台 `SuvorovProgress` 覆盖层接管事件（空白窗关不掉）。
 *
 * 本对象把该扫描收口为「有上限 + 可取消 + 命中即止」，并把判定逻辑与 PSI 取数解耦，便于用纯用例
 * 钉住「超限即停」这条判别行为（守卫类改动须可反向验证）。
 *
 * 两条入口（券 0 T-Ibatis2SlowFix 起）：[resolve] ＝完整反查（含扫描，供非同步关键路径的调用方）；
 * [resolveCachedOnly] ＝**零扫描**版本（直查 + 只读缓存），同步预览热路径专用——XML 内嵌 SQL 的
 * 根标识符多为物理表名，扫描必然打空却要先付整段预算（20261008 冻结事故同形态）。
 *
 * 上限口径：正常工程的类短名数远小于上限，只有病态/超大工程或误判输入才会触顶；触顶按**未命中**
 * 降级并回调记账。**触顶不是「确认不存在」**——调用方据此**不写负缓存**（见
 * [cn.song.mybatisplus.visualizer.ui.SqlPreviewService] 的调用点），避免大工程里的合法别名被
 * 一次性截断后永久记成未命中。
 *
 * **缓存失效基准**（L64，2026-11-30 订正；见 [LookupCache]）：结构版本 + TTL + **条目内容复核**。
 * 不挂 `PsiModificationTracker` 的理由见 [LookupCache] 注释——它对任何 PSI 变化都递增，而预览/转换链
 * 自己就会写 PSI，挂上去等于「每次操作后重扫」。
 */
internal object EntityAliasSweep {

    /**
     * 预览与转换器共用的实体名入口。普通类名已有候选（包括歧义）就不扫描别名；
     * 仅旧慢路径执行有界完整扫描，不能在首个别名命中处停止并伪装成唯一命中。
     * 索引未就绪不写负缓存；**扫描触顶也落缓存**（见下），取消异常自然向上传播。
     */
    fun resolve(project: Project, name: String, context: PsiElement? = null): EntityClassResolver.Resolution {
        if (name.isBlank() || DumbService.isDumb(project)) return unresolved()
        return try {
            val direct = EntityClassResolver.resolveByName(project, name, context)
            if (direct.psiClass != null || direct.candidates.isNotEmpty()) return direct
            val scope = EntityClassResolver.searchScope(project, context)
            val cache = cacheFor(project)
            val key = LookupKey(name, scope)
            val cached = cache.entries[key]
            if (cached != null) {
                val classes = cached.classes.mapNotNull { it.element }
                when {
                    // 指针失效（类被删/改名/所在文件失效）＝条目不可信，清掉重扫
                    classes.size != cached.classes.size -> cache.entries.remove(key)
                    // 条目复核：别名仍是那个别名、且来源短名的类数没变 ⇒ 该结论对本次查询仍成立
                    isStillCurrent(project, scope, classes, cached, name) ->
                        return EntityClassResolver.resolveWithAliasCandidates(project, name, context, classes)
                    else -> cache.entries.remove(key)
                }
            }
            val namesCache = PsiShortNamesCache.getInstance(project)
            scanCount.incrementAndGet()
            val scan = findAliasCandidates(name, namesCache.allClassNames.asSequence(), scanLimitForTest ?: SCAN_LIMIT) {
                namesCache.getClassesByName(it, scope)
            }
            // 触顶（未扫完）**同样落缓存**（空候选）：
            // 20261016 实测——真实工程的短名空间（含 JDK）恒大于 [SCAN_LIMIT]，故触顶是常态而非例外；
            // 触顶后按未解析返回且不缓存，等于**同一个名字每次预览都重扫整整一段预算**（单次约 1s，而该扫描
            // 跑在预览的阻塞读动作里，即持读锁 1s）。缓存空候选**不改变结果**（触顶本来就恒为「未解析」），
            // 只去掉重复代价；缓存随结构版本/TTL 失效，工程变小后仍会重扫。直接命中在缓存查询之前就已返回，
            // 故空缓存不会遮蔽真实实体（见本函数开头两条 return）。
            if (cache.entries.size >= CACHE_LIMIT) cache.entries.clear()
            cache.entries[key] = LookupEntry(
                classes = scan.candidates.map {
                    SmartPointerManager.getInstance(project).createSmartPsiElementPointer(it)
                },
                shortNameCounts = scan.shortNameCounts,
            )
            if (!scan.complete) return unresolved()
            EntityClassResolver.resolveWithAliasCandidates(project, name, context, scan.candidates)
        } catch (_: IndexNotReadyException) {
            unresolved()
        }
    }

    /**
     * 券 0（T-Ibatis2SlowFix）：**零扫描**的别名反查——判据与 [resolve] 相同，但不启动扫描。
     *
     * 同步预览热路径（XML 链的源语言实体探针）专用：直查命中即返回；直查未命中时**只读**
     * [LookupCache]（由 [resolve] 或后台预热写入），缓存缺失 / 版本失效 / 指针失效一律按未解析返回。
     *
     * 为什么必须把扫描移出这条路径：XML 内嵌 SQL 的根标识符多是**物理表名**（`t_order`），
     * 别名反查打不到任何 `@Entity(name=...)`，必然扫完整段预算——这正是 20261008 真机冻结事故的
     * 形态（同族输入 `from t_order` 实测 70 秒；现行上限下单次约 1s，且弹窗要等它回来才出）。
     * **结论不变**：`resolve` 触顶（未扫完）本来就按未解析返回，本方法与之逐值等价，只是不付代价。
     *
     * 完整反查仍在 [resolve]（转换链 / 实体作用域等非同步关键路径的调用方使用）；缓存被预热后
     * （例如后续接上延迟反查）本方法即能命中，故这里保留缓存直读而不写死「永不反查」。
     */
    fun resolveCachedOnly(project: Project, name: String, context: PsiElement? = null): EntityClassResolver.Resolution {
        if (name.isBlank() || DumbService.isDumb(project)) return unresolved()
        return try {
            val direct = EntityClassResolver.resolveByName(project, name, context)
            if (direct.psiClass != null || direct.candidates.isNotEmpty()) return direct
            val existing = project.getUserData(CACHE_KEY) ?: return unresolved()
            // 只读通道：缓存不可用（结构变了/过期）一律按未解析返回，重建留给 [resolve]
            if (!isUsable(project, existing)) return unresolved()
            val scope = EntityClassResolver.searchScope(project, context)
            val cached = existing.entries[LookupKey(name, scope)] ?: return unresolved()
            // 空候选＝上一趟触顶的结论（触顶本就按未解析），等价于直查未命中后的默认结果
            if (cached.classes.isEmpty()) return unresolved()
            val classes = cached.classes.mapNotNull { it.element }
            // 指针失效（PSI 改过）＝缓存不可信：按未解析返回；清理留给 [resolve]，本方法保持只读
            if (classes.size != cached.classes.size) return unresolved()
            // 条目复核：别名被改掉、或来源短名多出类（可能已成歧义）⇒ 条目对本次查询已过期
            if (!isStillCurrent(project, scope, classes, cached, name)) return unresolved()
            EntityClassResolver.resolveWithAliasCandidates(project, name, context, classes)
        } catch (_: IndexNotReadyException) {
            unresolved()
        }
    }

    internal data class AliasCandidates(
        val candidates: List<PsiClass>,
        val complete: Boolean,
        /** 命中候选的来源短名 → 该短名当时查到的类数（缓存条目复核用，见 [LookupEntry]）。 */
        val shortNameCounts: Map<String, Int> = emptyMap(),
    )

    internal fun findAliasCandidates(
        aliasName: String,
        names: Sequence<String>,
        limit: Int = SCAN_LIMIT,
        lookup: (String) -> Array<PsiClass>,
    ): AliasCandidates {
        val candidates = LinkedHashSet<PsiClass>()
        val shortNameCounts = HashMap<String, Int>()
        var scanned = 0
        for (shortName in names) {
            if (scanned >= limit) return AliasCandidates(emptyList(), false)
            if (scanned % CANCEL_CHECK_INTERVAL == 0) ProgressManager.checkCanceled()
            scanned++
            val classesOfName = lookup(shortName)
            for (clazz in classesOfName) {
                if (clazz.isInterface || clazz.isEnum || clazz.isAnnotationType) continue
                if (JpaMetadataReader.entityNameOf(clazz) == aliasName) {
                    candidates.add(clazz)
                    shortNameCounts[shortName] = classesOfName.size
                }
            }
        }
        return AliasCandidates(candidates.toList(), true, shortNameCounts)
    }

    private fun unresolved() = EntityClassResolver.Resolution(null, emptyList())
    private data class LookupKey(val name: String, val scope: GlobalSearchScope)

    /**
     * 别名反查缓存（project userData）。
     *
     * **失效基准＝结构版本 + TTL + 条目复核**（L64，2026-11-30 订正）：
     *  - 结构版本（[ProjectRootModificationTracker]）——依赖/模块根变化、以及文件增删；
     *  - 条目复核（[isStillCurrent]）——命中时**重读**缓存类的 `@Entity(name=…)`，并按来源短名再查一次
     *    索引确认类数没变：别名被改掉、或某个短名下多出一个类（可能已成歧义）都立刻失效；
     *    指针失效（类被删/改名）由既有「`classes.size != cached.size`」判掉；
     *  - TTL（[cacheTtlMs]）——兜住剩下那种看不见的改动：**别的短名**下新增了一条同名别名
     *    （那需要重扫整个短名空间才知道）。
     *
     * **不再挂 `PsiModificationTracker`**：它对**任何** PSI 变化都递增，而预览/转换链自己就会写 PSI
     * （写 exec 文件、建临时 PsiFile、对话框里改文档），挂上去等于「每次用户操作之后都重扫」
     * （L64 真机读数：同 session `resolve=2ms` 与 `resolve=3994ms` 交替）。正路照
     * `EntityClassFinder.ReverseLookupCache` / `LibrarySweepCache` 抄。
     */
    private class LookupCache(project: Project) {
        /** 建缓存时的项目结构版本——结构变化后整体失效重建。 */
        val rootStamp: Long = ProjectRootModificationTracker.getInstance(project).modificationCount

        /** 建缓存时间（TTL 判据，见 [cacheTtlMs]）。 */
        val builtAt: Long = System.currentTimeMillis()

        val entries = ConcurrentHashMap<LookupKey, LookupEntry>()
    }

    /**
     * 一条反查结论：命中的类 + **它是从哪几个短名查出来的、当时那些短名各有几个可见类**。
     *
     * 后者是「这条结论还有效吗」的判据：反查是按短名逐个 `getClassesByName` 查出来的，别名歧义只可能
     * 由「某个来源短名下多出一个类」引入——命中时按同一批短名再各查一次索引（通常 1 个）即可判掉，
     * 不必付整段扫描的预算。
     */
    private class LookupEntry(
        val classes: List<SmartPsiElementPointer<PsiClass>>,
        val shortNameCounts: Map<String, Int>,
    )

    /** 当前可用的缓存（结构版本或 TTL 失配则换一个新的；[resolve] 用）。 */
    private fun cacheFor(project: Project): LookupCache {
        val existing = project.getUserData(CACHE_KEY)
        if (existing != null && isUsable(project, existing)) return existing
        return LookupCache(project).also { project.putUserData(CACHE_KEY, it) }
    }

    /** 缓存条目是否仍可用（结构版本一致 + TTL 内）。 */
    private fun isUsable(project: Project, cache: LookupCache): Boolean {
        val roots = ProjectRootModificationTracker.getInstance(project).modificationCount
        if (cache.rootStamp != roots) return false
        return System.currentTimeMillis() - cache.builtAt in 0 until cacheTtlMs
    }

    /**
     * 条目复核：这条缓存结论在当前工程状态下是否仍成立。
     *
     * 两道，各自对应一类「结构版本看不见」的改动（L64/L67 的口径：缓存必须自证「改了会失效」）：
     *  1. **别名仍是那个别名**——条目由 `@Entity(name=…)` 派生，用户把注解名改掉后旧条目必须立刻作废，
     *     不能等 TTL；
     *  2. **来源短名的可见类数没变**——别名歧义只可能由「某个来源短名多出一个类」引入（反查正是按短名
     *     逐个查的），类数一变就按未命中重扫，避免「新增重复别名后仍返回旧的唯一命中」（比加 TTL 更早生效）。
     *
     * 空条目（上一趟触顶）恒为 true，交由调用方维持原有「未解析」语义。
     */
    private fun isStillCurrent(
        project: Project,
        scope: GlobalSearchScope,
        classes: List<PsiClass>,
        entry: LookupEntry,
        aliasName: String,
    ): Boolean {
        if (!classes.all { JpaMetadataReader.entityNameOf(it) == aliasName }) return false
        if (entry.shortNameCounts.isEmpty()) return true
        val namesCache = PsiShortNamesCache.getInstance(project)
        return entry.shortNameCounts.all { (shortName, expected) ->
            namesCache.getClassesByName(shortName, scope).size == expected
        }
    }
    private const val CACHE_LIMIT = 4096
    private val CACHE_KEY = Key.create<LookupCache>("mp-visualizer.scopedEntityAliases")

    /**
     * 单次反查允许遍历的类短名数上限。
     *
     * 取 5000：常规工程（含多模块 demo）的全量短名在千级，功能上等于不设限；真正起作用的是
     * 病态/超大工程下把「冷索引逐名随机读」的最坏代价钉住（配合取消检查，平台需要写锁时可中断）。
     */
    internal const val SCAN_LIMIT: Int = 5000

    /** 已执行的扫描次数（测试访问器：验「触顶结果落缓存、不重复扫」）。 */
    private val scanCount = java.util.concurrent.atomic.AtomicInteger(0)

    /** 测试缝：扫描上限替身（null = [SCAN_LIMIT]）——置 0 可确定性地制造「触顶」。 */
    internal var scanLimitForTest: Int? = null

    /**
     * 缓存 TTL（生产＝5 分钟，照 `EntityClassFinder.reverseLookupTtlMs` 同量级）。
     *
     * 它兜住「结构版本看不见、条目内容复核也看不见」的那一类修改——**别的文件里**新增了一条
     * `@Entity(name=…)` 别名（负结果只在 TTL 到点后才会被重扫推翻）。内部可写仅测试缝（调 0 验证过期语义）。
     */
    internal var cacheTtlMs: Long = 300_000L

    internal fun scanCountForTest(): Int = scanCount.get()

    internal fun resetScanCountForTest() {
        scanCount.set(0)
    }

    /** 取消检查间隔（每 N 个短名查一次）：`checkCanceled` 自身有开销，不必逐个查。 */
    private const val CANCEL_CHECK_INTERVAL: Int = 64

    /**
     * 扫描 [names]（类短名序列），返回首个实体别名等于 [aliasName]（忽略大小写）的实体类。
     *
     * @param aliasName   目标实体别名（`@Entity(name = ...)` 的 name）
     * @param names       待遍历的类短名（生产侧＝`PsiShortNamesCache.getAllClassNames()`）
     * @param lookup      按短名取候选类（生产侧＝`PsiShortNamesCache.getClassesByName(shortName, scope)`，
     *                    平台签名返回 `PsiClass[]`）
     * @param limit       遍历上限，默认 [SCAN_LIMIT]
     * @param onTruncated 触顶回调（入参＝已遍历短名数），生产侧记账用
     * @return 命中的实体类；未命中或触顶（降级为未命中）时 null
     */
    fun findAliasOwner(
        aliasName: String,
        names: Sequence<String>,
        lookup: (String) -> Array<PsiClass>,
        limit: Int = SCAN_LIMIT,
        onTruncated: (Int) -> Unit = {},
    ): PsiClass? {
        var scanned = 0
        for (shortName in names) {
            if (scanned >= limit) {
                onTruncated(scanned)
                return null
            }
            if (scanned % CANCEL_CHECK_INTERVAL == 0) ProgressManager.checkCanceled()
            scanned++
            for (clazz in lookup(shortName)) {
                // 与旧实现同口径：接口/枚举/注解类型不可能是 @Entity 实体
                if (clazz.isInterface || clazz.isEnum || clazz.isAnnotationType) continue
                val alias = JpaMetadataReader.entityNameOf(clazz) ?: continue
                if (alias.equals(aliasName, ignoreCase = true)) return clazz
            }
        }
        return null
    }
}
