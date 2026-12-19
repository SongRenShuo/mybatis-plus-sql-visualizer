package cn.song.mybatisplus.visualizer.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * SettingsValueValidator 单元测试（T-SAF-08，settings-import.sql-fragment-unvalidated）：
 * 覆盖两条低信任读取路径共用的值级校验口径——标识符形状白名单、单字面量（拒绝注释/分号/裸
 * OR-AND）、dataPermissionMockCondition 长度 + 注释/分号、动态表名 pattern 可编译 + 长度上限。
 *
 * 纯 JVM，无需 IDE 平台。
 */
class SettingsValueValidatorTest {

    // ------------------------------------------------------------------
    // logicDeleteValue / tenantColumnDefault：单字面量
    // ------------------------------------------------------------------

    @Test
    fun `logicDeleteValue 合法单字面量放行`() {
        assertNull("数字字面量合法", SettingsValueValidator.checkLogicDeleteValue("0"))
        assertNull("带引号字面量合法", SettingsValueValidator.checkLogicDeleteValue("'N'"))
        assertNull("布尔字面量合法", SettingsValueValidator.checkLogicDeleteValue("true"))
    }

    /** 恒真注入载荷 `0 OR 1=1` 是 T-SAF-08 的原始 PoC。 */
    @Test
    fun `logicDeleteValue 裸OR注入被拒`() {
        val v = SettingsValueValidator.checkLogicDeleteValue("0 OR 1=1")
        assertNotNull("裸 OR 连接应被拒", v)
        assertEquals("logicDeleteValue", v!!.field)
    }

    @Test
    fun `logicDeleteValue AND注入被拒`() {
        assertNotNull("裸 AND 连接应被拒", SettingsValueValidator.checkLogicDeleteValue("1 AND 1=1"))
    }

    @Test
    fun `logicDeleteValue 引号内OR不当连接词`() {
        // 引号内的 OR 属字面量文本，不应误伤
        assertNull("引号内 OR 放行", SettingsValueValidator.checkLogicDeleteValue("'A OR B'"))
    }

    @Test
    fun `logicDeleteValue 注释与分号被拒`() {
        assertNotNull("行注释 -- 应被拒", SettingsValueValidator.checkLogicDeleteValue("0 -- x"))
        assertNotNull("块注释 /* 应被拒", SettingsValueValidator.checkLogicDeleteValue("0 /* x"))
        assertNotNull("分号应被拒", SettingsValueValidator.checkLogicDeleteValue("0; DROP TABLE t"))
    }

    @Test
    fun `tenantColumnDefault 与 logicDeleteValue 同口径`() {
        assertNull("合法默认值放行", SettingsValueValidator.checkTenantColumnDefault("1"))
        assertNotNull("裸 OR 注入被拒", SettingsValueValidator.checkTenantColumnDefault("0 OR 1=1"))
        assertNotNull("分号被拒", SettingsValueValidator.checkTenantColumnDefault("1;--"))
    }

    // ------------------------------------------------------------------
    // tenantColumnName：非空标识符
    // ------------------------------------------------------------------

    @Test
    fun `tenantColumnName 合法标识符放行`() {
        assertNull("下划线开头合法", SettingsValueValidator.checkTenantColumnName("_tenant"))
        assertNull("含美元符合法", SettingsValueValidator.checkTenantColumnName("tenant\$id"))
        assertNull("普通标识符合法", SettingsValueValidator.checkTenantColumnName("tenant_id"))
    }

    @Test
    fun `tenantColumnName 空与非法形状被拒`() {
        assertNotNull("空被拒", SettingsValueValidator.checkTenantColumnName(""))
        assertNotNull("空格被拒", SettingsValueValidator.checkTenantColumnName("tenant id"))
        assertNotNull("数字开头被拒", SettingsValueValidator.checkTenantColumnName("1tenant"))
        assertNotNull("分号被拒", SettingsValueValidator.checkTenantColumnName("tenant;id"))
        assertNotNull("括号被拒", SettingsValueValidator.checkTenantColumnName("tenant(id)"))
    }

    // ------------------------------------------------------------------
    // tablePrefix / tableSuffix：标识符形状（空串放行）
    // ------------------------------------------------------------------

    @Test
    fun `tablePrefix 空串与合法前缀放行`() {
        assertNull("空前缀放行（= 无前缀）", SettingsValueValidator.checkTablePrefix(""))
        assertNull("普通前缀放行", SettingsValueValidator.checkTablePrefix("sys_"))
        assertNull("美元符前缀放行", SettingsValueValidator.checkTablePrefix("p\$"))
    }

    @Test
    fun `tablePrefix 非法形状被拒`() {
        assertNotNull("横杠被拒", SettingsValueValidator.checkTablePrefix("sys-"))
        assertNotNull("空格被拒", SettingsValueValidator.checkTablePrefix("p x"))
        assertNotNull("分号被拒", SettingsValueValidator.checkTablePrefix("p;"))
    }

    @Test
    fun `tableSuffix 空串与非法形状`() {
        assertNull("空后缀放行（= 无后缀）", SettingsValueValidator.checkTableSuffix(""))
        assertNull("合法后缀放行", SettingsValueValidator.checkTableSuffix("_ok"))
        assertNotNull("空格后缀被拒", SettingsValueValidator.checkTableSuffix("_o k"))
    }

    // ------------------------------------------------------------------
    // dataPermissionMockCondition：长度上限 + 注释/分号
    // ------------------------------------------------------------------

    @Test
    fun `dataPermissionMockCondition 合法表达式放行`() {
        assertNull("空放行", SettingsValueValidator.checkDataPermissionMockCondition(""))
        assertNull("普通条件放行", SettingsValueValidator.checkDataPermissionMockCondition("dept_id = 1"))
    }

    @Test
    fun `dataPermissionMockCondition 注释与分号被拒`() {
        assertNotNull("分号被拒", SettingsValueValidator.checkDataPermissionMockCondition("dept_id=1;"))
        assertNotNull("行注释被拒", SettingsValueValidator.checkDataPermissionMockCondition("1 -- x"))
        assertNotNull("块注释被拒", SettingsValueValidator.checkDataPermissionMockCondition("1 /* x"))
    }

    @Test
    fun `dataPermissionMockCondition 超长被拒`() {
        val tooLong = "a".repeat(SettingsValueValidator.MAX_MOCK_CONDITION_LENGTH + 1)
        assertNotNull("超长被拒", SettingsValueValidator.checkDataPermissionMockCondition(tooLong))
        val atLimit = "a".repeat(SettingsValueValidator.MAX_MOCK_CONDITION_LENGTH)
        assertNull("恰好上限放行", SettingsValueValidator.checkDataPermissionMockCondition(atLimit))
    }

    // ------------------------------------------------------------------
    // dynamicTableNameRules pattern：可编译 + 长度上限（禁用/空白跳过）
    // ------------------------------------------------------------------

    @Test
    fun `tableNameRulePattern 合法与前缀规则放行`() {
        assertNull(
            "可编译规则放行",
            SettingsValueValidator.checkTableNameRulePattern(TableNameRule("user_(\\d+)", "user", true)),
        )
        assertNull(
            "禁用规则跳过校验",
            SettingsValueValidator.checkTableNameRulePattern(TableNameRule("user[invalid", "x", false)),
        )
        assertNull(
            "空白 pattern 跳过校验",
            SettingsValueValidator.checkTableNameRulePattern(TableNameRule("", "x", true)),
        )
    }

    @Test
    fun `tableNameRulePattern 不可编译被拒`() {
        val v = SettingsValueValidator.checkTableNameRulePattern(TableNameRule("user[invalid", "x", true))
        assertNotNull("不可编译应被拒", v)
        assertEquals("dynamicTableNameRules", v!!.field)
    }

    @Test
    fun `tableNameRulePattern 超长被拒`() {
        val longPattern = "a".repeat(SettingsValueValidator.MAX_RULE_PATTERN_LENGTH + 1)
        assertNotNull(
            "超长 pattern 被拒",
            SettingsValueValidator.checkTableNameRulePattern(TableNameRule(longPattern, "x", true)),
        )
    }
}
