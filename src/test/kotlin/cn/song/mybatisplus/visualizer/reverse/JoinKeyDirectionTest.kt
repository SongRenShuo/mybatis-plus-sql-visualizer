package cn.song.mybatisplus.visualizer.reverse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-JoinKeySwap：JOIN 等值列对的方向归一（自然语序 `ON 主.列 = 副.列` 与反序产物逐字相同）。
 *
 * 解析侧 [SqlReverseParser] 的 [cn.song.mybatisplus.visualizer.model.Condition.ColumnComparison]
 * 只如实记录 SQL 原文左右顺序，**不带角色语义**；「谁是副表」只有生成侧知道（`join.alias` + 副实体）。
 * 生成侧三处（`renderJoins` / 子查询 MConsumer join / `canLambdaJoin`）统一假设
 * `left=副表列、right=主表列`，故用户按自然语序写 SQL 时会被判「不可 lambda 化」而回落字符串 join。
 * 归一化只在生成侧做（[JavaCodeGenerator] 私有 `normalizeJoinKey`），解析侧契约不变。
 */
class JoinKeyDirectionTest {

    /** 主表 `device_info t` → DeviceInfoEntity；副表 `user_address a` → AddressDO。 */
    private val mainEntity = JavaCodeGenerator.EntityTarget(
        className = "DeviceInfoEntity",
        columnToField = mapOf("id" to "id", "code" to "code", "status" to "status"),
        subEntities = mapOf(
            "a" to JavaCodeGenerator.EntityTarget(
                className = "AddressDO",
                columnToField = mapOf(
                    "user_id" to "userId",
                    "address" to "address",
                    "code" to "code",
                    "status" to "status",
                ),
            ),
        ),
    )

    private fun generate(
        sql: String,
        entity: JavaCodeGenerator.EntityTarget? = mainEntity,
    ): String = JavaCodeGenerator.generate(SqlReverseParser.parse(sql), entity, GeneratedWrapper.MPJ_LAMBDA)

    /** 期望的 lambda 三参 join（left=副表 AddressDO 列、right=主表 DeviceInfoEntity 列）。 */
    private val expectedLambdaJoin =
        ".leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId)"

    private val selectPrefix = "SELECT t.id, a.address FROM device_info t LEFT JOIN user_address a ON "

    // ------------------------------------------------------------------
    // #1 自然语序（主表列在前）
    // ------------------------------------------------------------------

    @Test
    fun `用例1_自然语序_ON主表列在前_生成三参lambda_join`() {
        val code = generate("${selectPrefix}t.id = a.user_id")
        assertTrue(code, code.contains("new MPJLambdaWrapper<DeviceInfoEntity>()"))
        assertTrue(code, code.contains(expectedLambdaJoin))
        assertTrue(code, !code.contains("MPJQueryWrapper"))
    }

    // ------------------------------------------------------------------
    // #2 反序（副表列在前）——与 #1 逐字相同
    // ------------------------------------------------------------------

    @Test
    fun `用例2_反序_ON副表列在前_与自然语序逐字相同`() {
        val natural = generate("${selectPrefix}t.id = a.user_id")
        val reversed = generate("${selectPrefix}a.user_id = t.id")
        assertEquals(reversed, natural)
        assertTrue(reversed, reversed.contains(expectedLambdaJoin))
    }

    // ------------------------------------------------------------------
    // #3 无别名：两种写法都不可 lambda 化（无别名 ⇒ 副实体无解析键），
    //    产物除 ON 原文顺序外逐字相同——归一化不改变无别名路径。
    // ------------------------------------------------------------------

    @Test
    fun `用例3_无别名_两种写法产物除ON原文外逐字相同且都不lambda化`() {
        val natural = generate("SELECT * FROM device_info JOIN user_address ON id = user_id")
        val reversed = generate("SELECT * FROM device_info JOIN user_address ON user_id = id")
        // 无别名 ⇒ subEntities 无键可查（canLambdaJoin 以 join.alias 为唯一查找键）→ 字符串 join
        assertTrue(natural, natural.contains(".innerJoin(\"user_address ON id = user_id\")"))
        assertTrue(reversed, reversed.contains(".innerJoin(\"user_address ON user_id = id\")"))
        assertTrue(natural, !natural.contains("LambdaWrapper"))
        assertTrue(reversed, !reversed.contains("LambdaWrapper"))
        // 除 ON 原文顺序外，其余逐字相同（归一化对无别名路径零副作用）
        assertEquals(
            natural.replace("id = user_id", "X"),
            reversed.replace("user_id = id", "X"),
        )
    }

    // ------------------------------------------------------------------
    // #4 多条件 ON：主键对归一化后仍进 ext 链（不退回字符串 join）
    // ------------------------------------------------------------------

    @Test
    fun `用例4_ON多条件_主键对归一化后仍走四参lambda_ext链`() {
        val code = generate("${selectPrefix}t.id = a.user_id AND a.status = 1")
        assertTrue(code, code.contains("new MPJLambdaWrapper<DeviceInfoEntity>()"))
        assertTrue(
            code,
            code.contains(".leftJoin(AddressDO.class, AddressDO::getUserId, DeviceInfoEntity::getId,"),
        )
        assertTrue(code, code.contains("ext -> ext.eq(AddressDO::getStatus, 1)"))
        assertFalse(code, code.contains("MPJQueryWrapper"))
    }

    // ------------------------------------------------------------------
    // #5 非等值 ON：ColumnComparison 不成立 → 仍字符串 join（行为不变）
    // ------------------------------------------------------------------

    @Test
    fun `用例5_非等值ON_仍回落字符串join`() {
        val code = generate("${selectPrefix}t.id > a.user_id")
        assertTrue(code, code.contains(".leftJoin(\"user_address a ON t.id > a.user_id\")"))
        assertFalse(code, code.contains("MPJLambdaWrapper"))
    }

    // ------------------------------------------------------------------
    // #6 canLambdaJoin 一致性：#1 与 #2 均可 lambda 化，且渲染确实取到字段
    //    （不存在「说能 lambda、渲染却取不到字段」——两条断言同一份产物）
    // ------------------------------------------------------------------

    @Test
    fun `用例6_canLambdaJoin一致性_两种写法均可lambda化`() {
        val natural = generate("${selectPrefix}t.id = a.user_id")
        val reversed = generate("${selectPrefix}a.user_id = t.id")
        // canLambdaJoin=true 的可见后果：整链不分发到 MPJ_QUERY，且 join 走三参 lambda 而非字符串
        assertFalse(natural, natural.contains("MPJQueryWrapper"))
        assertFalse(reversed, reversed.contains("MPJQueryWrapper"))
        assertTrue(natural, natural.contains(expectedLambdaJoin))
        assertTrue(reversed, reversed.contains(expectedLambdaJoin))
        assertFalse(natural, natural.contains("leftJoin(\""))
        assertFalse(reversed, reversed.contains("leftJoin(\""))
    }

    // ------------------------------------------------------------------
    // #7 歧义保护：两表同名列、且两侧都不带副表别名 → 字段回退也无法定方向
    //    ⇒ 原样不交换（**刻意行为**：不凭空猜方向，等值 join 对称，同名列交换与否语义等价）
    // ------------------------------------------------------------------

    @Test
    fun `用例7_两表同名列且无别名可判_原样不交换`() {
        // device_info.code / user_address.code 两侧同名列，且 ON 用表名而非别名限定：
        // 别名规则（第 1 步）不成立，字段规则（第 2 步）两侧都命中 → 原样，不交换。
        val code = generate(
            "SELECT t.id FROM device_info t LEFT JOIN user_address a ON device_info.code = user_address.code",
        )
        assertTrue(
            code,
            code.contains(".leftJoin(AddressDO.class, AddressDO::getCode, DeviceInfoEntity::getCode)"),
        )
    }
}
