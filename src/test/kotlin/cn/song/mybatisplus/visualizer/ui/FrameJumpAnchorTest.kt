package cn.song.mybatisplus.visualizer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-StackFrameJumpAnchor S3：落点决策判据表（[FrameJumpAnchor.decideFrameAnchor]）的逐行断言。
 *
 * 判据表（计划册 §四 S1，自上而下命中即停）：
 * 1. 类解析不到 → `Unresolved`；
 * 2. 方法找到 且 解析到源码 且 行号在文件内 且 行号在该方法行区间内 → `AtLine(line - 1)`；
 * 3. 方法找到但不满足 #2（库类 / 无行号 / 越界 / 落在方法外）→ `AtMethod`；
 * 4. 方法没找到 → `AtClass`。
 *
 * 数据形态对齐用户真机报障帧：库类 `SqlSessionTemplate#selectOne:160`、
 * 库类内部类 `SqlSessionTemplate$SqlSessionInterceptor#invoke:425`（越界被旧实现夹到末行）、
 * 代理帧 `UserMapper#selectById`（行号 0＝摘要里没有行号段）、项目帧 `SchedulerDemoTask#pollUser:40`。
 *
 * k2j 互操作：master 顶层函数 `decideFrameAnchor`/`frameMethodCandidates`/`buildFrameJumpPlan`
 * 在 k2j 收进 `FrameJumpAnchor` 类为包级静态方法（同包测试直接调用）。
 */
class FrameJumpAnchorTest {

    /** 项目源码文件的常见形状：100 行，`pollUser` 方法体在第 35~60 行。 */
    private fun sourceDecision(line: Int, methodRange: IntRange? = 35..60) = FrameJumpAnchor.decideFrameAnchor(
        true,
        line,
        100,
        methodRange?.let { listOf(it.first, it.last) },
        1,
    )

    /** 库类（jar 内 `.class`）：拿不到文档、方法找到但无行区间。 */
    private fun libraryDecision(line: Int) = FrameJumpAnchor.decideFrameAnchor(
        false,
        line,
        0,
        FrameJumpAnchor.UNKNOWN_METHOD_RANGE,
        FrameJumpAnchor.CLASS_LINE_RESOLVED,
    )

    @Test
    fun test判据1_类解析不到_落Unresolved() {
        val anchor = FrameJumpAnchor.decideFrameAnchor(
            false, 0, 0, null, FrameJumpAnchor.CLASS_LINE_UNRESOLVED,
        )
        assertEquals(FrameJumpAnchor.FrameAnchor.Unresolved(FrameJumpAnchor.JumpReason.UNRESOLVED), anchor)
    }

    @Test
    fun test判据2_源码且行号落在方法区间内_精确落行() {
        val anchor = sourceDecision(40)
        assertEquals(FrameJumpAnchor.FrameAnchor.AtLine(39, FrameJumpAnchor.JumpReason.PRECISE), anchor)
    }

    @Test
    fun test判据2边界_行号等于方法区间首末行都算精确() {
        assertEquals(FrameJumpAnchor.FrameAnchor.AtLine(34, FrameJumpAnchor.JumpReason.PRECISE), sourceDecision(35))
        assertEquals(FrameJumpAnchor.FrameAnchor.AtLine(59, FrameJumpAnchor.JumpReason.PRECISE), sourceDecision(60))
    }

    @Test
    fun test判据3_库类帧不喂行号_落方法声明() {
        // 用户报障帧 selectOne:160 —— 旧实现把 160 当反编译文本行号，落到无关代码
        assertEquals(FrameJumpAnchor.FrameAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), libraryDecision(160))
        // 用户报障帧 invoke:425 —— 旧实现越界夹到末行
        assertEquals(FrameJumpAnchor.FrameAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), libraryDecision(425))
    }

    @Test
    fun test判据3_无行号帧落方法声明() {
        // 代理帧 selectById：摘要里没有行号段 ⇒ line = 0，旧实现落 offset 0＝文件第一行
        assertEquals(FrameJumpAnchor.FrameAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), sourceDecision(0))
    }

    @Test
    fun test判据3_行号越界落方法声明() {
        val anchor = FrameJumpAnchor.decideFrameAnchor(
            true, 425, 100, listOf(35, 60), 1,
        )
        assertEquals(FrameJumpAnchor.FrameAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), anchor)
    }

    @Test
    fun test判据3_行号落在方法外落方法声明() {
        // 陈旧字节码：行号在文件内但不在该方法体内 ⇒ 不得照抄
        assertEquals(FrameJumpAnchor.FrameAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), sourceDecision(80))
    }

    @Test
    fun test判据4_方法没找到落类声明() {
        assertEquals(FrameJumpAnchor.FrameAnchor.AtClass(FrameJumpAnchor.JumpReason.CLASS_START), sourceDecision(40, methodRange = null))
    }

    @Test
    fun test判据4优先于行号档_方法没找到时不看行号() {
        assertEquals(FrameJumpAnchor.FrameAnchor.AtClass(FrameJumpAnchor.JumpReason.CLASS_START), sourceDecision(0, methodRange = null))
        assertEquals(FrameJumpAnchor.FrameAnchor.AtClass(FrameJumpAnchor.JumpReason.CLASS_START), sourceDecision(425, methodRange = null))
    }

    @Test
    fun test方法名归一化_lambda与生成类形态取主方法名() {
        // JVM 命名三种形态：主方法名在中间段 / 剥 `$` 尾段即得
        assertEquals(
            listOf("lambda\$foo\$0", "foo", "lambda\$foo", "lambda"),
            FrameJumpAnchor.frameMethodCandidates("lambda\$foo\$0"),
        )
        assertEquals(listOf("foo\$lambda\$1", "foo\$lambda", "foo"), FrameJumpAnchor.frameMethodCandidates("foo\$lambda\$1"))
        assertEquals(listOf("foo\$1", "foo"), FrameJumpAnchor.frameMethodCandidates("foo\$1"))
        // 原样名排第一：Kotlin 反引号方法名里真的带 `$` 时先按原样查
        assertEquals(listOf("do\$it", "do"), FrameJumpAnchor.frameMethodCandidates("do\$it"))
    }

    @Test
    fun test方法名归一化_构造器与静态初始化块原样() {
        assertEquals(listOf("<init>"), FrameJumpAnchor.frameMethodCandidates("<init>"))
        assertEquals(listOf("<clinit>"), FrameJumpAnchor.frameMethodCandidates("<clinit>"))
        assertTrue(FrameJumpAnchor.frameMethodCandidates("  ").isEmpty())
    }

    @Test
    fun test组包_无行号帧与库类帧都不带行号() {
        val proxy = FrameJumpAnchor.buildFrameJumpPlan(
            StackFrameEntry("cn.song.mybatisplusdemo.mapper.UserMapper", "selectById", 0),
            sourceTarget(methodRange = 3..9),
        )
        assertEquals(FrameJumpAnchor.FrameAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), proxy.anchor)
        assertEquals(FrameJumpAnchor.FrameJumpPlan.NO_LINE.toLong(), proxy.line0().toLong())

        val library = FrameJumpAnchor.buildFrameJumpPlan(
            StackFrameEntry("org.mybatis.spring.SqlSessionTemplate", "selectOne", 160),
            libraryTarget(),
        )
        assertEquals(FrameJumpAnchor.FrameAnchor.AtMethod(FrameJumpAnchor.JumpReason.METHOD_START), library.anchor)
        assertEquals(FrameJumpAnchor.FrameJumpPlan.NO_LINE.toLong(), library.line0().toLong())
    }

    @Test
    fun test组包_项目帧仍按行精确落点() {
        val plan = FrameJumpAnchor.buildFrameJumpPlan(
            StackFrameEntry("cn.song.mybatisplusdemo.task.SchedulerDemoTask", "pollUser", 40),
            sourceTarget(methodRange = 35..60),
        )
        assertEquals(FrameJumpAnchor.FrameAnchor.AtLine(39, FrameJumpAnchor.JumpReason.PRECISE), plan.anchor)
        assertEquals(39, plan.line0())
    }

    // ------------------------------------------------------------------
    // 夹具：解析产物的两种典型形态（headless 无 PSI，直接给标量）
    // ------------------------------------------------------------------

    private fun sourceTarget(methodRange: IntRange?) = FrameJumpAnchor.FrameJumpTarget(
        null, null, null,
        true, 100,
        methodRange?.let { listOf(it.first, it.last) },
        1,
        null,
        "/src/SchedulerDemoTask.java",
    )

    private fun libraryTarget() = FrameJumpAnchor.FrameJumpTarget(
        null, null, null,
        false, 0,
        FrameJumpAnchor.UNKNOWN_METHOD_RANGE,
        FrameJumpAnchor.CLASS_LINE_RESOLVED,
        null,
        "org.mybatis.spring.SqlSessionTemplate",
    )
}
