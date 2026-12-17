package cn.song.mybatisplus.visualizer.psource

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-JdbcNonSqlLiteral：[CommandNameLiteralGate] 纯函数正负例（判据直调，不经 gutter 链路）。
 *
 * 正例（命中 → JDBC 通道零图标）：无空白、无 SQL 结构字符的单 token 字面量——命令名 / statement-id。
 * 负例（放行 → 照常出图标）：单关键字语句（BEGIN/COMMIT/CALL…）+ 任何真实 SQL 文本。
 *
 * gutter 侧的行为断言见 [cn.song.mybatisplus.visualizer.ui.gutter.JdbcTemplateNonSqlLiteralGateTest]；
 * 本类只钉判据本身，防后续把「空白/结构字符」收窄后静默放过命令名。
 */
class CommandNameLiteralGateTest : BasePlatformTestCase() {

    // ------------------------------------------------------------------
    // 正例：裸命令名 → 命中（让位）
    // ------------------------------------------------------------------

    fun test裸命令名_命中() {
        // 用户报障现场的两个命令名
        assertTrue("deleteTasks 是命令名", CommandNameLiteralGate.isBareCommandNameLiteral("deleteTasks"))
        assertTrue("pushProcess 是命令名", CommandNameLiteralGate.isBareCommandNameLiteral("pushProcess"))
        // 同族：单 token 且无 SQL 结构字符
        assertTrue("refreshCache", CommandNameLiteralGate.isBareCommandNameLiteral("refreshCache"))
        assertTrue("statement-id 形态同样命中", CommandNameLiteralGate.isBareCommandNameLiteral("User.selectById"))
        assertTrue("全大写下划线形态", CommandNameLiteralGate.isBareCommandNameLiteral("DELETE_TASKS"))
        // 首尾空白先 trim 再判：`" deleteTasks "` 去空白后仍是裸命令名
        assertTrue("首尾空白先 trim", CommandNameLiteralGate.isBareCommandNameLiteral("  deleteTasks  "))
    }

    // ------------------------------------------------------------------
    // 负例（一）：单关键字语句放行——不带空白也是完整 SQL
    // ------------------------------------------------------------------

    fun test单关键字语句_放行() {
        assertTrue("BEGIN", !CommandNameLiteralGate.isBareCommandNameLiteral("BEGIN"))
        assertTrue("COMMIT", !CommandNameLiteralGate.isBareCommandNameLiteral("COMMIT"))
        assertTrue("ROLLBACK", !CommandNameLiteralGate.isBareCommandNameLiteral("ROLLBACK"))
        assertTrue("CALL", !CommandNameLiteralGate.isBareCommandNameLiteral("CALL"))
        // 大小写不敏感
        assertTrue("begin 小写", !CommandNameLiteralGate.isBareCommandNameLiteral("begin"))
        assertTrue("Commit 混合", !CommandNameLiteralGate.isBareCommandNameLiteral("Commit"))
        assertTrue("首尾空白的 COMMIT", !CommandNameLiteralGate.isBareCommandNameLiteral(" COMMIT "))
    }

    // ------------------------------------------------------------------
    // 负例（二）：真实 SQL 文本含空白 / 结构字符 → 放行
    // ------------------------------------------------------------------

    fun test真实SQL文本_放行() {
        assertTrue(
            "SELECT * FROM T",
            !CommandNameLiteralGate.isBareCommandNameLiteral("SELECT * FROM T"),
        )
        assertTrue(
            "DELETE FROM T WHERE ID = ?",
            !CommandNameLiteralGate.isBareCommandNameLiteral("DELETE FROM T WHERE ID = ?"),
        )
        assertTrue(
            "多行 SQL（换行是空白）",
            !CommandNameLiteralGate.isBareCommandNameLiteral("SELECT ID\nFROM T_USER"),
        )
        // 无空白但含结构字符：括号 / 问号 / 逗号 / 引号 / 分号
        assertTrue("含括号", !CommandNameLiteralGate.isBareCommandNameLiteral("count(*)"))
        assertTrue("含问号", !CommandNameLiteralGate.isBareCommandNameLiteral("id=?"))
        assertTrue("含逗号", !CommandNameLiteralGate.isBareCommandNameLiteral("A,B"))
        assertTrue("含单引号", !CommandNameLiteralGate.isBareCommandNameLiteral("'x'"))
        assertTrue("含双引号", !CommandNameLiteralGate.isBareCommandNameLiteral("\"x\""))
        assertTrue("含反引号", !CommandNameLiteralGate.isBareCommandNameLiteral("`id`"))
        assertTrue("含分号", !CommandNameLiteralGate.isBareCommandNameLiteral("BEGIN;"))
        assertTrue("含等号", !CommandNameLiteralGate.isBareCommandNameLiteral("ID=1"))
        assertTrue("含斜杠（注释开头）", !CommandNameLiteralGate.isBareCommandNameLiteral("//comment"))
    }

    // ------------------------------------------------------------------
    // 边界：空 / null / 非字符串
    // ------------------------------------------------------------------

    fun test空值与null_不命中() {
        assertTrue("null 不命中", !CommandNameLiteralGate.isBareCommandNameLiteral(null))
        assertTrue("空串不命中", !CommandNameLiteralGate.isBareCommandNameLiteral(""))
        assertTrue("全空白不命中", !CommandNameLiteralGate.isBareCommandNameLiteral("   \t\n "))
    }
}