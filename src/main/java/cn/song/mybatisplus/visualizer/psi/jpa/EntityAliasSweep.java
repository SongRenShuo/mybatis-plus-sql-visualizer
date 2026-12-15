package cn.song.mybatisplus.visualizer.psi.jpa;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.psi.PsiClass;
import kotlin.jvm.functions.Function1;
import kotlin.sequences.Sequence;

import java.util.Iterator;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import cn.song.mybatisplus.visualizer.psi.EntityClassResolver;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiElement;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.PsiShortNamesCache;


/**
 * 实体别名反查的<b>有界扫描</b>（T-GutterDupFreeze S3，20261008 用户真机冻结事故）。
 *
 * <p>事故形态：{@code userMapper.selectList(<wrapper 链>)} 被误认成自定义 DAO HQL 后，预览链拿链源码里的
 * {@code from t_order} 去反查实体类——不存在的名字必然扫完整个项目（每个类短名一次 StubIndex 查询，
 * 索引未就绪期每次都是随机磁盘读），实测 70 秒；该扫描跑在 {@code ReadAction.compute}（不可取消）里，
 * 读锁全程不放 → EDT 等读许可被冻结、平台 {@code SuvorovProgress} 覆盖层接管事件（空白窗关不掉）。</p>
 *
 * <p>本对象把该扫描收口为「有上限 + 可取消 + 命中即止」，并把判定逻辑与 PSI 取数解耦，便于用纯用例
 * 钉住「超限即停」这条判别行为（守卫类改动须可反向验证）。</p>
 *
 * <p>上限口径：正常工程的类短名数远小于上限，只有病态/超大工程或误判输入才会触顶；触顶按<b>未命中</b>
 * 降级并回调记账。<b>触顶不是「确认不存在」</b>——调用方据此<b>不写负缓存</b>（见
 * {@link cn.song.mybatisplus.visualizer.ui.SqlPreviewService} 的调用点），避免大工程里的合法别名被
 * 一次性截断后永久记成未命中。</p>
 */
public final class EntityAliasSweep {

    /** 单例实例（兼容 Kotlin object 调用形式）。 */
    public static final EntityAliasSweep INSTANCE = new EntityAliasSweep();

    private EntityAliasSweep() {
    }

    /**
     * 单次反查允许遍历的类短名数上限。
     *
     * <p>取 5000：常规工程（含多模块 demo）的全量短名在千级，功能上等于不设限；真正起作用的是
     * 病态/超大工程下把「冷索引逐名随机读」的最坏代价钉住（配合取消检查，平台需要写锁时可中断）。</p>
     */
    public static final int SCAN_LIMIT = 5000;

    /** 取消检查间隔（每 N 个短名查一次）：{@code checkCanceled} 自身有开销，不必逐个查。 */
    private static final int CANCEL_CHECK_INTERVAL = 64;

    /** 查询宿主作用域内解析；普通名有候选时短路，仅旧慢路径做有界完整扫描。 */
    public static EntityClassResolver.Resolution resolve(Project project, String name) {
        return resolve(project, name, null);
    }

    /**
     * 券 0（T-Ibatis2SlowFix）：<b>零扫描</b>的别名反查——判据与 {@link #resolve} 相同，但不启动扫描。
     *
     * <p>同步预览热路径（XML 链的源语言实体探针）专用：直查命中即返回；直查未命中时<b>只读</b>
     * LookupCache（由 {@link #resolve} 或后台预热写入），缓存缺失 / 版本失效 / 指针失效一律按
     * 未解析返回。XML 内嵌 SQL 的根标识符多是<b>物理表名</b>（{@code t_order}），别名反查打不到任何
     * {@code @Entity(name=...)}，必然扫完整段预算——20261008 真机冻结事故的形态（同族输入
     * {@code from t_order} 实测 70 秒）。<b>结论不变</b>：resolve 触顶（未扫完）本来就按未解析返回，
     * 本方法与之逐值等价，只是不付代价。</p>
     */
    public static EntityClassResolver.Resolution resolveCachedOnly(Project project, String name, PsiElement context) {
        if (name.isBlank() || DumbService.isDumb(project)) return unresolved();
        try {
            var direct = EntityClassResolver.resolveByName(project, name, context);
            if (direct.psiClass() != null || !direct.candidates().isEmpty()) return direct;
            LookupCache existing = project.getUserData(CACHE_KEY);
            if (existing == null) return unresolved();
            // 只读通道：缓存不可用（结构变了/过期）一律按未解析返回，重建留给 resolve
            if (!isUsable(project, existing)) return unresolved();
            GlobalSearchScope scope = EntityClassResolver.searchScope(project, context);
            LookupKey key = new LookupKey(name, scope);
            LookupEntry cached = existing.entries.get(key);
            if (cached == null) return unresolved();
            // 空候选＝上一趟触顶的结论（触顶本就按未解析），等价于直查未命中后的默认结果
            if (cached.classes().isEmpty()) return unresolved();
            List<PsiClass> classes = new ArrayList<>();
            for (var pointer : cached.classes()) {
                PsiClass clazz = pointer.getElement();
                if (clazz != null) classes.add(clazz);
            }
            // 指针失效（PSI 改过）＝缓存不可信：按未解析返回；清理留给 resolve，本方法保持只读
            if (classes.size() != cached.classes().size()) return unresolved();
            // 条目复核：别名被改掉、或来源短名多出类（可能已成歧义）⇒ 条目对本次查询已过期
            if (!isStillCurrent(project, scope, classes, cached, name)) return unresolved();
            return EntityClassResolver.resolveWithAliasCandidates(project, name, context, classes);
        } catch (IndexNotReadyException ignored) {
            return unresolved();
        }
    }

    public static EntityClassResolver.Resolution resolve(Project project, String name, PsiElement context) {
        if (name.isBlank() || DumbService.isDumb(project)) return unresolved();
        try {
            var direct = EntityClassResolver.resolveByName(project, name, context);
            if (direct.psiClass() != null || !direct.candidates().isEmpty()) return direct;
            GlobalSearchScope scope = EntityClassResolver.searchScope(project, context);
            LookupCache cache = cacheFor(project);
            LookupKey key = new LookupKey(name, scope);
            LookupEntry cached = cache.entries.get(key);
            if (cached != null) {
                List<PsiClass> classes = new ArrayList<>();
                for (var pointer : cached.classes()) {
                    PsiClass clazz = pointer.getElement();
                    if (clazz != null) classes.add(clazz);
                }
                if (classes.size() != cached.classes().size()) {
                    // 指针失效（类被删/改名/所在文件失效）＝条目不可信，清掉重扫
                    cache.entries.remove(key);
                } else if (isStillCurrent(project, scope, classes, cached, name)) {
                    // 条目复核：别名仍是那个别名、且来源短名的类数没变 ⇒ 该结论对本次查询仍成立
                    return EntityClassResolver.resolveWithAliasCandidates(project, name, context, classes);
                } else {
                    cache.entries.remove(key);
                }
            }
            PsiShortNamesCache namesCache = PsiShortNamesCache.getInstance(project);
            scanCount.incrementAndGet();
            AliasCandidates scan = findAliasCandidates(name, () -> Arrays.asList(namesCache.getAllClassNames()).iterator(),
                    scanLimitForTest != null ? scanLimitForTest : SCAN_LIMIT, shortName -> namesCache.getClassesByName(shortName, scope));
            // 触顶（未扫完）**同样落缓存**（空候选）：
            // 20261016 实测——真实工程的短名空间（含 JDK）恒大于 SCAN_LIMIT，故触顶是常态而非例外；
            // 触顶后按未解析返回且不缓存，等于**同一个名字每次预览都重扫整整一段预算**（单次约 1s，而该扫描
            // 跑在预览的阻塞读动作里，即持读锁 1s）。缓存空候选**不改变结果**（触顶本来就恒为「未解析」），
            // 只去掉重复代价；缓存随结构版本/TTL 失效，工程变小后仍会重扫。直接命中在缓存查询之前就已返回，
            // 故空缓存不会遮蔽真实实体（见本函数开头两条 return）。
            if (cache.entries.size() >= CACHE_LIMIT) cache.entries.clear();
            List<SmartPsiElementPointer<PsiClass>> pointers = new ArrayList<>();
            for (PsiClass clazz : scan.candidates()) pointers.add(SmartPointerManager.getInstance(project).createSmartPsiElementPointer(clazz));
            cache.entries.put(key, new LookupEntry(pointers, scan.shortNameCounts()));
            if (!scan.complete()) return unresolved();
            return EntityClassResolver.resolveWithAliasCandidates(project, name, context, scan.candidates());
        } catch (IndexNotReadyException ignored) {
            return unresolved();
        }
    }

    /** @param candidates complete matching owners (empty when truncated)
     *  @param complete whether the full input was scanned
     *  @param shortNameCounts 命中候选的来源短名 → 该短名当时查到的类数（缓存条目复核用） */
    public record AliasCandidates(List<PsiClass> candidates, boolean complete, Map<String, Integer> shortNameCounts) {
        public AliasCandidates(List<PsiClass> candidates, boolean complete) { this(candidates, complete, Map.of()); }
    }

    public static AliasCandidates findAliasCandidates(String aliasName, Sequence<String> names,
                                                       Function1<String, PsiClass[]> lookup) {
        return findAliasCandidates(aliasName, names, SCAN_LIMIT, lookup);
    }

    public static AliasCandidates findAliasCandidates(String aliasName, Sequence<String> names, int limit,
                                                       Function1<String, PsiClass[]> lookup) {
        Set<PsiClass> candidates = new LinkedHashSet<>();
        Map<String, Integer> shortNameCounts = new HashMap<>();
        int scanned = 0;
        Iterator<String> iterator = names.iterator();
        while (iterator.hasNext()) {
            String shortName = iterator.next();
            if (scanned >= limit) return new AliasCandidates(List.of(), false);
            if (scanned % CANCEL_CHECK_INTERVAL == 0) ProgressManager.checkCanceled();
            scanned++;
            PsiClass[] classesOfName = lookup.invoke(shortName);
            for (PsiClass clazz : classesOfName) {
                if (clazz.isInterface() || clazz.isEnum() || clazz.isAnnotationType()) continue;
                if (aliasName.equals(JpaMetadataReader.entityNameOf(clazz))) {
                    candidates.add(clazz);
                    shortNameCounts.put(shortName, classesOfName.length);
                }
            }
        }
        return new AliasCandidates(new ArrayList<>(candidates), true, shortNameCounts);
    }

    private static EntityClassResolver.Resolution unresolved() { return new EntityClassResolver.Resolution(null, List.of()); }
    /** @param name exact entity name @param scope query scope including libraries */
    private record LookupKey(String name, GlobalSearchScope scope) {}

    /**
     * 别名反查缓存（project userData）。
     *
     * <p><b>失效基准＝结构版本 + TTL + 条目复核</b>（L64，2026-11-30 订正）：</p>
     * <ul>
     *   <li>结构版本（{@link ProjectRootModificationTracker}）——依赖/模块根变化、以及文件增删；</li>
     *   <li>条目复核（{@link #isStillCurrent}）——命中时<b>重读</b>缓存类的 {@code @Entity(name=…)}，
     *       并按来源短名再查一次索引确认类数没变：别名被改掉、或某个短名下多出一个类（可能已成歧义）
     *       都立刻失效；指针失效（类被删/改名）由既有「{@code classes.size != cached.size}」判掉；</li>
     *   <li>TTL（{@link #cacheTtlMs}）——兜住剩下那种看不见的改动：<b>别的短名</b>下新增了一条同名别名
     *       （那需要重扫整个短名空间才知道）。</li>
     * </ul>
     *
     * <p><b>不再挂 {@code PsiModificationTracker}</b>：它对<b>任何</b> PSI 变化都递增，而预览/转换链
     * 自己就会写 PSI（写 exec 文件、建临时 PsiFile、对话框里改文档），挂上去等于「每次用户操作之后都重扫」
     * （L64 真机读数：同 session {@code resolve=2ms} 与 {@code resolve=3994ms} 交替）。正路照
     * {@code EntityClassFinder.ReverseLookupCache} / {@code LibrarySweepCache} 抄。</p>
     */
    private static final class LookupCache {
        /** 建缓存时的项目结构版本——结构变化后整体失效重建。 */
        final long rootStamp;
        /** 建缓存时间（TTL 判据，见 cacheTtlMs）。 */
        final long builtAt;
        final Map<LookupKey, LookupEntry> entries = new ConcurrentHashMap<>();

        LookupCache(Project project) {
            this.rootStamp = ProjectRootModificationTracker.getInstance(project).getModificationCount();
            this.builtAt = System.currentTimeMillis();
        }
    }

    /**
     * 一条反查结论：命中的类 + <b>它是从哪几个短名查出来的、当时那些短名各有几个可见类</b>。
     *
     * <p>后者是「这条结论还有效吗」的判据：反查是按短名逐个 {@code getClassesByName} 查出来的，别名歧义
     * 只可能由「某个来源短名下多出一个类」引入——命中时按同一批短名再各查一次索引（通常 1 个）即可判掉，
     * 不必付整段扫描的预算。</p>
     */
    private record LookupEntry(List<SmartPsiElementPointer<PsiClass>> classes, Map<String, Integer> shortNameCounts) {}

    /** 当前可用的缓存（结构版本或 TTL 失配则换一个新的；resolve 用）。 */
    private static LookupCache cacheFor(Project project) {
        LookupCache existing = project.getUserData(CACHE_KEY);
        if (existing != null && isUsable(project, existing)) return existing;
        LookupCache fresh = new LookupCache(project);
        project.putUserData(CACHE_KEY, fresh);
        return fresh;
    }

    /** 缓存条目是否仍可用（结构版本一致 + TTL 内）。 */
    private static boolean isUsable(Project project, LookupCache cache) {
        long roots = ProjectRootModificationTracker.getInstance(project).getModificationCount();
        if (cache.rootStamp != roots) return false;
        long age = System.currentTimeMillis() - cache.builtAt;
        return age >= 0 && age < cacheTtlMs;
    }

    /**
     * 条目复核：这条缓存结论在当前工程状态下是否仍成立。
     *
     * <p>两道，各自对应一类「结构版本看不见」的改动（L64/L67 的口径：缓存必须自证「改了会失效」）：</p>
     * <ol>
     *   <li><b>别名仍是那个别名</b>——条目由 {@code @Entity(name=…)} 派生，用户把注解名改掉后旧条目
     *       必须立刻作废，不能等 TTL；</li>
     *   <li><b>来源短名的可见类数没变</b>——别名歧义只可能由「某个来源短名多出一个类」引入（反查正是
     *       按短名逐个查的），类数一变就按未命中重扫，避免「新增重复别名后仍返回旧的唯一命中」
     *       （比加 TTL 更早生效）。</li>
     * </ol>
     *
     * <p>空条目（上一趟触顶）恒为 true，交由调用方维持原有「未解析」语义。</p>
     */
    private static boolean isStillCurrent(Project project, GlobalSearchScope scope, List<PsiClass> classes,
            LookupEntry entry, String aliasName) {
        for (PsiClass clazz : classes) {
            if (!aliasName.equals(JpaMetadataReader.entityNameOf(clazz))) return false;
        }
        if (entry.shortNameCounts().isEmpty()) return true;
        PsiShortNamesCache namesCache = PsiShortNamesCache.getInstance(project);
        for (Map.Entry<String, Integer> e : entry.shortNameCounts().entrySet()) {
            if (namesCache.getClassesByName(e.getKey(), scope).length != e.getValue()) return false;
        }
        return true;
    }

    private static final int CACHE_LIMIT = 4096;
    private static final Key<LookupCache> CACHE_KEY = Key.create("mp-visualizer.scopedEntityAliases");
    private static final AtomicInteger scanCount = new AtomicInteger();
    public static Integer scanLimitForTest;
    public static int scanCountForTest() { return scanCount.get(); }
    public static void resetScanCountForTest() { scanCount.set(0); }

    /**
     * 缓存 TTL（生产＝5 分钟，照 {@code EntityClassFinder.reverseLookupTtlMs} 同量级）。
     *
     * <p>它兜住「结构版本看不见、条目内容复核也看不见」的那一类修改——<b>别的文件里</b>新增了一条
     * 同名别名（由另一个短名查出，条目复核按来源短名判定，新增者的短名不在条目里）。测试可改写以
     * 验证过期重扫。</p>
     */
    public static volatile long cacheTtlMs = 300_000L;

    /** Kotlin 默认参数等价重载：{@code limit} 缺省 {@link #SCAN_LIMIT}，{@code onTruncated} 缺省空回调。 */
    public static PsiClass findAliasOwner(String aliasName, Sequence<String> names,
                                          Function1<String, PsiClass[]> lookup) {
        return findAliasOwner(aliasName, names, lookup, SCAN_LIMIT, scanned -> kotlin.Unit.INSTANCE);
    }

    /** Kotlin 默认参数等价重载：{@code onTruncated} 缺省空回调。 */
    public static PsiClass findAliasOwner(String aliasName, Sequence<String> names,
                                          Function1<String, PsiClass[]> lookup, int limit) {
        return findAliasOwner(aliasName, names, lookup, limit, scanned -> kotlin.Unit.INSTANCE);
    }

    /**
     * 扫描 {@code names}（类短名序列），返回首个实体别名等于 {@code aliasName}（忽略大小写）的实体类。
     *
     * @param aliasName   目标实体别名（{@code @Entity(name = ...)} 的 name）
     * @param names       待遍历的类短名（生产侧＝{@code PsiShortNamesCache.getAllClassNames()}）
     * @param lookup      按短名取候选类（生产侧＝{@code PsiShortNamesCache.getClassesByName(shortName, scope)}，
     *                    平台签名返回 {@code PsiClass[]}）
     * @param limit       遍历上限，默认 {@link #SCAN_LIMIT}
     * @param onTruncated 触顶回调（入参＝已遍历短名数），生产侧记账用
     * @return 命中的实体类；未命中或触顶（降级为未命中）时 null
     */
    public static PsiClass findAliasOwner(String aliasName, Sequence<String> names,
                                          Function1<String, PsiClass[]> lookup, int limit,
                                          Function1<Integer, kotlin.Unit> onTruncated) {
        int scanned = 0;
        Iterator<String> it = names.iterator();
        while (it.hasNext()) {
            String shortName = it.next();
            if (scanned >= limit) {
                onTruncated.invoke(scanned);
                return null;
            }
            if (scanned % CANCEL_CHECK_INTERVAL == 0) ProgressManager.checkCanceled();
            scanned++;
            for (PsiClass clazz : lookup.invoke(shortName)) {
                // 与旧实现同口径：接口/枚举/注解类型不可能是 @Entity 实体
                if (clazz.isInterface() || clazz.isEnum() || clazz.isAnnotationType()) continue;
                String alias = JpaMetadataReader.entityNameOf(clazz);
                if (alias == null) continue;
                if (alias.equalsIgnoreCase(aliasName)) return clazz;
            }
        }
        return null;
    }
}
