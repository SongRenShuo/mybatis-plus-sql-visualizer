package cn.song.mybatisplus.visualizer.util

import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-UsageViolations P6：写意图反射壳 [PlatformCompatApi.runInWriteIntent] 的**运行期**验证。
 *
 * 本券把 12 处 `WriteIntentReadAction` 直调换成「公开 API / 去锁 / 反射壳」三种改法。前两种是
 * 编译期可见的等价替换，第三种（4 处，站点 3/5）换了调用形态却要求**锁语义逐字不变**——锁语义
 * 对不对，源码扫描守卫（`SyncRefreshWriteIntentGuardTest` 规则四）看不见，只能靠真平台跑一遍。
 *
 * 三条断言对应反射壳的三个可观察面：
 *  1. **反射真的解析到了**（没走降级）：`isWriteIntentReflective` 必须为 true。两条路径的
 *     **可观测行为在 EDT 上无法区分**（EDT 恒写许可 `isWriteAccessAllowed=true`、恒持写意图锁
 *     `isWriteIntentLockAcquired=true`），故只能把「解析到了没有」这件事本身当观测缝暴露出来；
 *     而解析成功与否是真事——`Class.forName` + 方法签名匹配错了就会静默降级到写动作（写锁窗口
 *     要盖住整个 `attachConsole`，不是我们要的形态）；
 *  2. 块内返回值原样返回（站点 3 的 `attachConsole` 正是靠返回值取 console 对象）；
 *  3. 块内抛出的异常**解包后原样**抛出（`InvocationTargetException` 不得外泄——调用点的
 *     `runCatching` / `FatalErrors.isFatal` 判读都按原始异常类型做）。
 *
 * 为什么不在后台线程测：EDT 空闲时持写意图锁，BGT 上再取写意图锁即 T-PrewarmWilDeadlock 那条
 * 自锁路径（本仓已被它冻过一次），测试里不能自己踩进去。平台测试线程本身就是 EDT，够用。
 *
 * 为什么 test 源集里可以直呼 `WriteIntentReadAction`：**verifier 只扫插件 jar 的字节码**，
 * test 源集不进 usage 计数。
 */
class PlatformCompatApiWriteIntentTest : BasePlatformTestCase() {

    fun test反射壳_反射解析成功_块返回值原样返回_且块内持写意图锁() {
        assertTrue(
            "反射壳没解析到 WriteIntentReadAction.compute(Computable) ⇒ 生产上会静默降级到 " +
                "runWriteAction（写锁窗口盖住整个 attachConsole）。平台契约/类名/签名变了必须在这里红",
            PlatformCompatApi.isWriteIntentReflective(),
        )
        val app = ApplicationManager.getApplication()
        val inside = PlatformCompatApi.runInWriteIntent {
            "ok" to app.isWriteIntentLockAcquired()
        }
        assertEquals("块内返回值必须原样返回（attachConsole 靠它取 console 对象）", "ok", inside.first)
        assertTrue("块内必须持写意图锁", inside.second)
    }

    fun test反射壳_块内异常解包原样抛出() {
        var caught: Throwable? = null
        try {
            PlatformCompatApi.runInWriteIntent<Unit> {
                throw IllegalStateException("boom-from-block")
            }
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull("块内异常不得被吞", caught)
        assertTrue(
            "必须解包 rethrow 原始异常，实际抛出 ${caught!!.javaClass.name}（InvocationTargetException 外泄会让" +
                "调用点的异常分级与 fatal 透传全部失灵）",
            caught is IllegalStateException,
        )
        assertEquals("boom-from-block", caught.message)
    }
}
