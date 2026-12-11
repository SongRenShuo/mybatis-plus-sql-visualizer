package cn.song.mybatisplus.visualizer.ui.gutter

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiMethod
import com.intellij.psi.SmartPointerManager
import java.util.concurrent.ConcurrentHashMap

/**
 * T-HqlPassthroughPreview 券2（D1）：**被调方法的「HQL 形参下标」正缓存**（project 级轻服务）。
 *
 * 缓存内容＝「这个被调方法的体内，第几个形参被透传给了某个 DAO HQL 调用的首参」。
 * 消费方是 [HqlForwardedCallSiteGutterLineMarkerProvider]：慢趟每趟对每个候选调用都要看一次
 * 被调方法体（`collectElementsOfType` 全子树遍历 + 逐调用 `classify`），缓存把这份开销压成一次查找。
 *
 * ## 只缓存正结果（「图标粘性缺席」的防线）
 *
 * 空结果（被调方法体内没有 DAO HQL 调用 / 形参不可静态定位）**不入缓存**——慢趟每趟重算。
 * 负缓存会把「瞬时解析失败」固化成「永远没有图标」：daemon 不会因为「上次算出来是空」再跑一遍，
 * 用户把被调方法体补上 DAO 调用后图标也不回来（同族教训见
 * `IbatisJavaToXmlLineMarkerProvider` 的「图标粘性缺席」段与 `docs/LESSONS.md`）。
 * 正结果同样带**文件改量失效**：键里含被调方法所在文件的 `modificationStamp`，文件一改键即失效，
 * 不存在「改了 helper 体图标不更新」的窗口。
 *
 * ## 键形态
 *
 * `project.locationHash | 被调方法指针标识（虚拟文件路径 + 起止偏移） | 文件 modificationStamp`。
 *  - 方法标识走 [SmartPointerManager.createSmartPsiElementPointer]——**不用方法名**：同名重载
 *    （`query(String)` / `query(String, Object[])`）的形参下标完全不同，按名作键会互相串号；
 *  - 前缀带 `project.locationHash`：本服务虽然挂在 project 上（随工程关闭释放），但键里再带工程
 *    身份可防「同一进程内两个工程对同路径文件的同偏移方法」撞键（同族先例见
 *    `IbatisJavaToXmlLineMarkerProvider.cacheKey` 的 T-PerfSweep31 券04）。
 *
 * ## 生命周期
 *
 * 容器随 project 关闭释放（[Disposable.dispose] 清空）；单次运行内以「被调方法数」为上界，
 * 超过 [MAX_ENTRIES] 整包清空（不设 LRU：条目极轻，清空比重排便宜）。
 */
@Service(Service.Level.PROJECT)
internal class HqlForwardedParamIndex(private val project: Project) : Disposable {

    private val cache = ConcurrentHashMap<String, List<Int>>()

    /**
     * 取被调方法的 HQL 形参下标（缓存命中直接返回；未命中调 [compute] 并**只在非空时**写入）。
     *
     * @param method  被调方法（调用方已 `resolveMethod()` 成功，非 null）
     * @param compute 未命中时的计算体（结果为空＝该被调方法不承载透传，不缓存）
     * @return 形参下标列表（升序、去重）；无透传时为空列表
     */
    fun paramIndicesOf(method: PsiMethod, compute: () -> List<Int>): List<Int> {
        val key = cacheKeyOf(method) ?: return compute() // 取不到方法标识（PSI 已失效）→ 不缓存，直接算
        cache[key]?.let { return it }
        val computed = compute()
        if (computed.isEmpty()) return computed // 只缓存正结果：负结果靠慢趟重算
        if (cache.size >= MAX_ENTRIES) cache.clear()
        cache[key] = computed
        return computed
    }

    /** 缓存键；方法指针 / 文件不可得时返回 null（调用方退化为不缓存）。 */
    private fun cacheKeyOf(method: PsiMethod): String? {
        val file = method.containingFile ?: return null
        val identity = runCatching {
            val pointer = SmartPointerManager.getInstance(project).createSmartPsiElementPointer(method)
            val path = pointer.virtualFile?.path
            val range = pointer.range
            if (path != null && range != null) "$path@${range.startOffset}:${range.endOffset}" else null
        }.getOrNull() ?: return null
        return "${project.locationHash}|$identity|${file.modificationStamp}"
    }

    override fun dispose() {
        cache.clear()
    }

    /** 测试缝：清空缓存（`BasePlatformTestCase` 的 project 在同一测试类内复用，会跨用例污染）。 */
    internal fun resetForTest() {
        cache.clear()
    }

    /** 测试缝：当前条目数（断言「只缓存正结果」与容量上界用）。 */
    internal val sizeForTest: Int
        get() = cache.size

    private companion object {
        /** 条目数上界（超过即整包清空）；被调方法数级的量，正常工程远达不到。 */
        const val MAX_ENTRIES = 1024
    }
}
