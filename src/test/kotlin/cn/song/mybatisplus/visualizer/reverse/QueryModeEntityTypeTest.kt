package cn.song.mybatisplus.visualizer.reverse

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import com.intellij.psi.PsiClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-QueryModeEntityType：QUERY 档（恒字符串列名）把**已解析候选实体**传给生成器时，
 * 实体只允许影响 ① wrapper 类型参数 ② 头部「实体类 X 由表名 Y 匹配」注释。
 *
 * 缺陷（真机读数，同一条 `SELECT o.id FROM t_order o WHERE o.id = 1`）：
 *  - 「自动」档 → `new LambdaQueryWrapper<Order>()` + 「实体类 Order 由表名 t_order 匹配」；
 *  - 「QueryWrapper（恒字符串列名）」档 → `new QueryWrapper<TOrder>()` + 「实体类名 TOrder 由表名
 *    t_order 推断，请按实际类名调整」。
 * 根因：QUERY 档调用链不传实体 ⇒ 生成器 `entity == null` 分支按表名推断类名。
 *
 * 本用例钉的是**生成器/分发契约**（[SqlToJavaConverter.generateCode] 是 Action 与面板的共同出口）：
 *  - 有实体 → 类型参数用实体名、头部为「匹配」、列名/条件/投影仍字符串、零 SFunction；
 *  - 无实体 → 保持既有表名推断行为（不因本修法退化）；
 *  - JOIN 形态 → MPJQueryWrapper + 字符串 join（不得被「JOIN + 有实体 → MPJ_LAMBDA」拖成 lambda）；
 *  - 逻辑删除条件不得被静默跳过（TYPE_ONLY 门控的守门用例）；
 *  - 其余四档逐字回归（基线文本 = 本修法前的产物）。
 */
class QueryModeEntityTypeTest {

    private fun mockCandidate(className: String, tableName: String): SqlToJavaConverter.EntityCandidate {
        val proxy = java.lang.reflect.Proxy.newProxyInstance(
            PsiClass::class.java.classLoader,
            arrayOf(PsiClass::class.java),
        ) { _, method, _ ->
            if (method.name == "getName" || method.name == "name") className else null
        } as PsiClass
        return SqlToJavaConverter.EntityCandidate(
            psiClass = proxy,
            tableInfo = TableInfo(
                entityClassName = className,
                tableName = tableName,
                columns = listOf(
                    ColumnInfo(fieldName = "id", columnName = "id", isId = true),
                    ColumnInfo(fieldName = "userId", columnName = "user_id"),
                    ColumnInfo(fieldName = "status", columnName = "status"),
                    ColumnInfo(fieldName = "createTime", columnName = "create_time"),
                    ColumnInfo(fieldName = "deleted", columnName = "deleted"),
                ),
                logicDeleteColumn = "deleted",
            ),
        )
    }

    private val singleSql = "SELECT o.id FROM t_order o WHERE o.id = 1"

    private fun generate(
        sql: String,
        format: ReverseWrapperFormat,
        withEntity: Boolean = true,
    ): String = SqlToJavaConverter.generateCode(
        SqlToJavaConverter.parse(sql),
        if (withEntity) mockCandidate("Order", "t_order") else null,
        format,
    )

    // ------------------------------------------------------------------
    // 用例 1：QUERY 档 + 已解析实体 ⇒ 类型参数用实体名、列名仍字符串、头部为「匹配」
    // ------------------------------------------------------------------

    @Test
    fun `QUERY档_已解析实体_类型参数用实体名且列名仍字符串`() {
        val code = generate(singleSql, ReverseWrapperFormat.QUERY)
        assertTrue(code, code.contains("new QueryWrapper<Order>()"))
        assertTrue(code, code.contains(".select(\"id\")"))
        assertTrue(code, code.contains(".eq(\"id\", 1)"))
        assertTrue(code, code.contains("// 实体类 Order 由表名 t_order 匹配"))
        assertFalse(code, code.contains("TOrder"))
        assertFalse(code, code.contains("请按实际类名调整"))
        // 列名形态零变化：QUERY 档不允许出现任何 SFunction
        assertFalse(code, code.contains("::get"))
    }

    // ------------------------------------------------------------------
    // 用例 2：QUERY 档 + 无实体 ⇒ 保持既有表名推断行为
    // ------------------------------------------------------------------

    @Test
    fun `QUERY档_无实体_保持表名推断与请按实际类名调整`() {
        val code = generate(singleSql, ReverseWrapperFormat.QUERY, withEntity = false)
        assertTrue(code, code.contains("new QueryWrapper<TOrder>()"))
        assertTrue(code, code.contains("// 实体类名 TOrder 由表名 t_order 推断，请按实际类名调整"))
        assertTrue(code, code.contains(".select(\"id\")"))
        assertTrue(code, code.contains(".eq(\"id\", 1)"))
    }

    // ------------------------------------------------------------------
    // 用例 3：QUERY 档 + JOIN ⇒ 类型参数为已解析实体，列名/JOIN 仍字符串（不 lambda 化）
    // ------------------------------------------------------------------

    @Test
    fun `QUERY档_JOIN_类型参数为已解析实体且列名仍字符串`() {
        val code = generate(
            "SELECT o.id, a.street FROM t_order o LEFT JOIN user_address a ON a.user_id = o.id WHERE o.id = 1",
            ReverseWrapperFormat.QUERY,
        )
        assertTrue(code, code.contains("new MPJQueryWrapper<>(Order.class)"))
        assertTrue(code, code.contains(".select(\"o.id\")"))
        assertTrue(code, code.contains(".select(\"a.street\")"))
        assertTrue(code, code.contains(".leftJoin(\"user_address a ON a.user_id = o.id\")"))
        assertTrue(code, code.contains(".eq(\"o.id\", 1)"))
        // 一旦出现 MPJLambdaWrapper / SFunction，说明被「JOIN + 有实体 → MPJ_LAMBDA」拖走了
        assertFalse(code, code.contains("MPJLambdaWrapper"))
        assertFalse(code, code.contains("::get"))
    }

    // ------------------------------------------------------------------
    // 用例 4：QUERY 档不打开「实体旁路」——逻辑删除条件必须照原样留在字符串链上
    // ------------------------------------------------------------------

    @Test
    fun `QUERY档_不跳过逻辑删除条件也不留自相矛盾注释`() {
        val code = generate(
            "SELECT o.id FROM t_order o WHERE o.deleted = 0 AND o.id = 1",
            ReverseWrapperFormat.QUERY,
        )
        assertTrue(code, code.contains("new QueryWrapper<Order>()"))
        assertTrue(code, code.contains(".eq(\"deleted\", 0)"))
        assertTrue(code, code.contains(".eq(\"id\", 1)"))
        assertFalse(code, code.contains("逻辑删除列"))
        assertFalse(code, code.contains("未在实体中找到对应字段"))
    }

    // ------------------------------------------------------------------
    // 用例 5：UPDATE / DELETE 列名在 QUERY 档不得变 SFunction
    // ------------------------------------------------------------------

    @Test
    fun `QUERY档_更新与删除的列名仍字符串`() {
        val update = generate("UPDATE t_order SET status = 1 WHERE id = 1 AND deleted = 0", ReverseWrapperFormat.QUERY)
        assertTrue(update, update.contains("new UpdateWrapper<Order>()"))
        assertTrue(update, update.contains(".set(\"status\", 1)"))
        assertTrue(update, update.contains(".eq(\"deleted\", 0)"))
        assertFalse(update, update.contains("::get"))

        val delete = generate("DELETE FROM t_order WHERE id = 1 AND deleted = 0", ReverseWrapperFormat.QUERY)
        assertTrue(delete, delete.contains("new QueryWrapper<Order>()"))
        assertTrue(delete, delete.contains(".eq(\"id\", 1)"))
        assertTrue(delete, delete.contains(".eq(\"deleted\", 0)"))
        assertFalse(delete, delete.contains("::get"))
    }

    // ------------------------------------------------------------------
    // 用例 6：其余四档逐字回归（基线文本 = 本修法前的产物，改后必须一字不差）
    // ------------------------------------------------------------------

    private val headerMatch =
        "// SQL → MyBatis-Plus QueryWrapper 反向生成（SQL Visualizer）\n" +
            "// 实体类 Order 由表名 t_order 匹配\n" +
            "// 逻辑删除列 deleted 由 MP 依据 @TableLogic 自动追加，未重复生成该条件与投影\n"

    @Test
    fun `自动档产物逐字不变`() {
        assertEquals(
            headerMatch + "// 注意：MP 无法表达表别名，已剥除 o.\n" +
                "new LambdaQueryWrapper<Order>()\n" +
                "    .select(Order::getId)\n" +
                "    .eq(Order::getId, 1);",
            generate(singleSql, ReverseWrapperFormat.AUTO),
        )
    }

    @Test
    fun `Lambda档产物逐字不变`() {
        assertEquals(
            headerMatch + "// 注意：MP 无法表达表别名，已剥除 o.\n" +
                "new LambdaQueryWrapper<Order>()\n" +
                "    .select(Order::getId)\n" +
                "    .eq(Order::getId, 1);",
            generate(singleSql, ReverseWrapperFormat.LAMBDA),
        )
    }

    @Test
    fun `Wrappers档产物逐字不变`() {
        assertEquals(
            "// SQL → MyBatis-Plus QueryWrapper 反向生成（SQL Visualizer）（Wrappers 工厂形态）\n" +
                "// 实体类 Order 由表名 t_order 匹配\n" +
                "// 逻辑删除列 deleted 由 MP 依据 @TableLogic 自动追加，未重复生成该条件与投影\n" +
                "// 注意：MP 无法表达表别名，已剥除 o.\n" +
                "Wrappers.<Order>lambdaQuery()\n" +
                "    .select(Order::getId)\n" +
                "    .eq(Order::getId, 1);",
            generate(singleSql, ReverseWrapperFormat.WRAPPERS),
        )
    }

    @Test
    fun `MPJ_Lambda档产物逐字不变`() {
        assertEquals(
            "// SQL → MyBatis-Plus QueryWrapper 反向生成（SQL Visualizer）（MPJ 形态）\n" +
                "// 实体类 Order 由表名 t_order 匹配\n" +
                "// 逻辑删除列 deleted 由 MP 依据 @TableLogic 自动追加，未重复生成该条件与投影\n" +
                "// 需引入 MyBatis-Plus-Join（MPJ）依赖\n" +
                "// 注意：MP 无法表达表别名，已剥除 o.\n" +
                "new MPJLambdaWrapper<Order>()\n" +
                "    .select(Order::getId)\n" +
                "    .eq(Order::getId, 1);",
            generate(singleSql, ReverseWrapperFormat.MPJ_LAMBDA),
        )
    }
}
