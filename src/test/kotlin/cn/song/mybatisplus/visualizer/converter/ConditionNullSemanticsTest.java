package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D292：条件族 20 余个 {@code return null} 的<b>两档语义</b>逐条钉住。
 *
 * <p>背景（计划册 §五 + 主控侦察更正）：条件族走 {@link QueryWrapperParser} 的 {@code addConditionFlagged}，
 * 返回 null 时该条件从 WHERE 里消失。null 分两档：
 *
 * <p><b>A 档 —— 实参形态不可静态还原（真丢，必须留痕）</b><br>
 * {@code apply}/{@code exists}/{@code notExists}/{@code applyFunc} 的纯运行期片段、{@code inSql}/{@code compareSql} 的片段位、
 * {@code setEntity} 实体表无列、{@code simple}（eq/ne/gt/ge/lt/le）列或值还原不出、{@code eqOrIsNull}、{@code allEq}、
 * {@code like} 六支、{@code between}、{@code in/notIn} 列位与空值集合（D331-D2）、{@code isNull/isNotNull} 列位、{@code and/or/nested/not/func}
 * 的实参位与「体内有调用但全失败」的组。
 *
 * <p><b>B 档 —— 条件语义本来就为空（合法，绝不能留痕）</b><br>
 * {@code and/or/nested/not/func} 体内<b>零调用</b>（{@code and(w -> {})}）、{@code apply("")}（{@code Condition.Raw("")}
 * 由生成层空串剔除）。
 *
 * <p><b>D331-D2 变动</b>：{@code in/notIn} 的<b>空值集合</b>早退原本列在 B 档（V10：真实源码走不到，只有手工
 * 夹具可达）。D331-D1 让 psi 层把集合字面量逐元素展开后，空字面量展开成零个实参，该早退成为
 * 真实源码可达路径——静默省略会变成用户可见的「条件凭空消失」，故它已移入 A 档
 * （见 {@code A_in空值集合省略并留痕}）。
 *
 * <p>两条硬约束（本类每条用例都在守）：
 * <ol>
 *   <li>留痕<b>只加可见性</b>、不进条件列表 —— 因此 Condition 条数、SQL 渲染产物都不变；</li>
 *   <li>条件丢失时 <b>{@code or()} 不得跨条件顺延</b>（D297/A6）：MP 的 {@code or()} 是立即追加 OR 关键字，
 *       早已被丢失的那条条件消耗；复位后 {@code eq(a).or().eq(bad).eq(c)} 产出 {@code a AND c}（V11 护栏）。</li>
 * </ol>
 */
public class ConditionNullSemanticsTest {

    private final TableInfo table = new TableInfo(
            "DeviceInfoEntity",
            "car_device_info",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("status", "status"),
                    new ColumnInfo("name", "name")
            ));

    /** 无列的表（setEntity 展开不出任何 {@code col = ?} 的形态）。 */
    private final TableInfo emptyColumnTable = new TableInfo(
            "DeviceInfoEntity",
            "car_device_info",
            List.of());

    private static WrapperCall eqCall(String column, String value) {
        return new WrapperCall("eq", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(new SqlValue.Literal(value))));
    }

    private static WrapperArg.ColumnArg col(String name) {
        return new WrapperArg.ColumnArg(new ColumnRef(name));
    }

    private static WrapperArg.ValueArg lit(String value) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(value));
    }

    /** 解析期不可还原的实参：运行时占位符（既非 ColumnArg 也非字符串字面量）。 */
    private static WrapperArg.ValueArg opaque(String source) {
        return new WrapperArg.ValueArg(new SqlValue.Placeholder(source));
    }

    private static WrapperArg.NestedArg nested(WrapperCall... calls) {
        return new WrapperArg.NestedArg(
                new WrapperChain(WrapperType.NESTED, "DeviceInfoEntity", List.of(calls)));
    }

    private SelectStatement parse(TableInfo tableInfo, WrapperCall... calls) {
        return new QueryWrapperParser(tableInfo).parse(
                new WrapperChain(WrapperType.LAMBDA_QUERY, "DeviceInfoEntity", List.of(calls)));
    }

    private SelectStatement parse(WrapperCall... calls) {
        return parse(table, calls);
    }

    private static String sqlOf(WrapperCall... calls) {
        return SqlGenerator.generate(new QueryWrapperParser(new TableInfo(
                "DeviceInfoEntity", "car_device_info",
                List.of(new ColumnInfo("id", "id", true), new ColumnInfo("status", "status"),
                        new ColumnInfo("name", "name"))))
                .parse(new WrapperChain(WrapperType.LAMBDA_QUERY, "DeviceInfoEntity", List.of(calls))));
    }

    // ==================================================================
    // A 档（最严重）：apply / exists / notExists / applyFunc 的纯运行期片段
    // ==================================================================

    @Test
    public void A_apply纯运行期片段留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("apply", List.of(opaque("sqlVar"))));
        assertEquals("apply 整条消失必须留痕（D299：带实参摘要）：" + statement.getUnknownMethods(),
                List.of("apply(sqlVar)"), statement.getUnknownMethods());
        assertTrue("既有条件不受影响：" + SqlGenerator.generate(statement),
                SqlGenerator.generate(statement).contains("id = 1"));
    }

    @Test
    public void A_apply带布尔前缀的纯运行期片段留痕() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("apply", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("true")), opaque("sqlVar"))));
        assertEquals(List.of("apply(true, sqlVar)"), statement.getUnknownMethods());
    }

    @Test
    public void A_exists纯运行期片段留痕() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("exists", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("true")), opaque("sqlVar"))));
        assertEquals("exists 整条消失必须留痕（D299：带实参摘要）",
                List.of("exists(true, sqlVar)"), statement.getUnknownMethods());
    }

    @Test
    public void A_notExists纯运行期片段留痕() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("notExists", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("true")), opaque("sqlVar"))));
        assertEquals(List.of("notExists(true, sqlVar)"), statement.getUnknownMethods());
    }

    @Test
    public void A_applyFunc列数不足留痕() {
        // 模板有两个 %s 但 accept 只给一列 → parseApplyFunc 的 `sql.contains("%s")` 早退
        WrapperArg.FuncArg funcArg = new WrapperArg.FuncArg(
                List.of(new ColumnRef("name")),
                List.of());
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("applyFunc", List.of(lit("concat(%s,%s) is not null"), funcArg)));
        assertEquals("applyFunc 渲染不出来必须留痕（D299：带实参摘要）",
                List.of("applyFunc(concat(%s,%s) is not null, …)"), statement.getUnknownMethods());
    }

    @Test
    public void A_applyLiteral片段正常不留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("apply", List.of(lit("1 = 1"))));
        assertEquals("字面量片段是合法形态，不得留痕", List.of(), statement.getUnknownMethods());
    }

    @Test
    public void A_apply空字符串是合法空语义不留痕() {
        // apply("") → Condition.Raw("")（非 null），生成层空串剔除 → 属 B 档
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("apply", List.of(lit(""))));
        assertEquals("apply(\"\") 走 Condition.Raw(\"\")，由生成层剔除，不是解析失败",
                List.of(), statement.getUnknownMethods());
    }

    // ==================================================================
    // A 档：inSql / compareSql 的片段位
    // ==================================================================

    @Test
    public void A_inSql片段位不可还原留痕() {
        SelectStatement statement = parse(eqCall("id", "1"),
                new WrapperCall("inSql", List.of(col("id"), opaque("subSqlVar"))));
        assertEquals("inSql 整条 `id IN (子查询)` 消失必须留痕（D299：带实参摘要）",
                List.of("inSql(id, subSqlVar)"), statement.getUnknownMethods());
        assertTrue("不得凭空产出 IN：" + SqlGenerator.generate(statement),
                !SqlGenerator.generate(statement).contains(" IN "));
    }

    @Test
    public void A_notInSql片段位不可还原留痕() {
        SelectStatement statement = parse(eqCall("id", "1"),
                new WrapperCall("notInSql", List.of(col("id"), opaque("subSqlVar"))));
        assertEquals(List.of("notInSql(id, subSqlVar)"), statement.getUnknownMethods());
    }

    @Test
    public void A_compareSql片段位不可还原留痕() {
        for (String method : List.of("eqSql", "gtSql", "geSql", "ltSql", "leSql")) {
            SelectStatement statement = parse(eqCall("id", "1"),
                    new WrapperCall(method, List.of(col("status"), opaque("subSqlVar"))));
            assertEquals(method + " 片段位不可还原必须留痕（D299：带实参摘要）",
                    List.of(method + "(status, subSqlVar)"), statement.getUnknownMethods());
        }
    }

    @Test
    public void A_inSql字面量片段正常不留痕() {
        SelectStatement statement = parse(eqCall("id", "1"),
                new WrapperCall("inSql", List.of(col("id"), lit("SELECT id FROM t WHERE x = 1"))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("IN (SELECT id FROM t WHERE x = 1)"));
    }

    // ==================================================================
    // A 档：setEntity 实体表无列
    // ==================================================================

    @Test
    public void A_setEntity实体表无列留痕() {
        SelectStatement statement = parse(
                emptyColumnTable,
                new WrapperCall("setEntity", List.of(opaque("query"))),
                eqCall("id", "1"));
        assertEquals("setEntity 一条都没展开必须留痕（否则用户只看得到 BlockAttack；D299：带实参摘要）",
                List.of("setEntity(query)"), statement.getUnknownMethods());
    }

    @Test
    public void A_setEntity有列时正常不留痕() {
        SelectStatement statement = parse(
                new WrapperCall("setEntity", List.of(opaque("query"))), eqCall("id", "1"));
        assertEquals(List.of(), statement.getUnknownMethods());
    }

    // ==================================================================
    // A 档：simple（eq/ne/gt/ge/lt/le）列 / 值不可还原
    // ==================================================================

    @Test
    public void A_simple列不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("eq", List.of(opaque("colVar"), lit("1"))));
        assertEquals("首参不是列 → 条件消失，必须留痕（D299：带实参摘要）",
                List.of("eq(colVar, 1)"), statement.getUnknownMethods());
        assertEquals("不得凭空产出条件", 0, statement.getConditions().size());
    }

    @Test
    public void A_simple值不可还原留痕() {
        // 第二参既非 ValueArg 也非 ColumnArg（NestedArg 但不到 3 参 → 不走子查询分支）
        SelectStatement statement = parse(new WrapperCall("ne", List.of(col("id"), nested(eqCall("id", "1")))));
        assertEquals("右值形态不可还原 → 条件消失，必须留痕（D299：带实参摘要，嵌套体内省略号）",
                List.of("ne(id, …)"), statement.getUnknownMethods());
    }

    @Test
    public void A_simple六个比较符各自留痕() {
        List<String[]> pairs = List.of(
                new String[]{"eq", "="}, new String[]{"ne", "<>"}, new String[]{"gt", ">"},
                new String[]{"ge", ">="}, new String[]{"lt", "<"}, new String[]{"le", "<="});
        for (String[] pair : pairs) {
            String method = pair[0];
            SelectStatement statement = parse(new WrapperCall(method, List.of(opaque("colVar"), lit("1"))));
            assertEquals(method + " 列不可还原必须留痕（D299：带实参摘要）",
                    List.of(method + "(colVar, 1)"), statement.getUnknownMethods());
        }
    }

    @Test
    public void A_eqOrIsNull列不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("eqOrIsNull", List.of(opaque("colVar"), lit("1"))));
        assertEquals(List.of("eqOrIsNull(colVar, 1)"), statement.getUnknownMethods());
    }

    @Test
    public void A_eqOrIsNull值不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("eqOrIsNull", List.of(col("id"), nested(eqCall("id", "1")))));
        assertEquals(List.of("eqOrIsNull(id, …)"), statement.getUnknownMethods());
    }

    @Test
    public void A_allEq无Map实参留痕() {
        SelectStatement statement = parse(new WrapperCall("allEq", List.of(opaque("mapVar"))));
        assertEquals("allEq 拿不到 MapArg → 一条条件都展不开，必须留痕（D299：带实参摘要）",
                List.of("allEq(mapVar)"), statement.getUnknownMethods());
    }

    @Test
    public void A_allEq变量Map走占位语义不留痕() {
        // MapArg 在（entries 空）= Map 变量，渲染可读占位 → 有意为之的近似，不是解析失败
        SelectStatement statement = parse(new WrapperCall("allEq",
                List.of(new WrapperArg.MapArg(List.of(), false))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("Map 等值条件"));
    }

    // ==================================================================
    // A 档：like 六支 / between / in 列位 / isNull / isNotNull
    // ==================================================================

    @Test
    public void A_like列不可还原留痕() {
        for (String method : List.of("like", "notLike", "likeLeft", "likeRight", "notLikeLeft", "notLikeRight")) {
            SelectStatement statement = parse(new WrapperCall(method, List.of(opaque("colVar"), lit("x"))));
            assertEquals(method + " 列不可还原必须留痕（D299：带实参摘要）",
                    List.of(method + "(colVar, x)"), statement.getUnknownMethods());
        }
    }

    @Test
    public void A_like值不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("like", List.of(col("name"), nested(eqCall("id", "1")))));
        assertEquals(List.of("like(name, …)"), statement.getUnknownMethods());
    }

    @Test
    public void A_between端点缺失留痕() {
        // 少第三参（hi 缺失）
        SelectStatement statement = parse(new WrapperCall("between", List.of(col("id"), lit("1"))));
        assertEquals("between 少端点 → 条件消失，必须留痕（D299：带实参摘要）",
                List.of("between(id, 1)"), statement.getUnknownMethods());
    }

    @Test
    public void A_between列不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("notBetween", List.of(opaque("colVar"), lit("1"), lit("2"))));
        // D299：带实参摘要。注意首参是运行期占位符时会被**既有布尔前缀启发式**剥掉
        // （`analyzeFlag`，属条件解析口径、不在 D299 改动范围），故摘要是剥离后的实参
        assertEquals(List.of("notBetween(1, 2)"), statement.getUnknownMethods());
    }

    @Test
    public void A_in列不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("in", List.of(opaque("colVar"), lit("1"))));
        assertEquals("in 列不可还原必须留痕（D299：带实参摘要）",
                List.of("in(colVar, 1)"), statement.getUnknownMethods());
    }

    @Test
    public void A_notIn列不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("notIn", List.of(opaque("colVar"), lit("1"))));
        assertEquals(List.of("notIn(colVar, 1)"), statement.getUnknownMethods());
    }

    @Test
    public void A_isNull列不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("isNull", List.of(opaque("colVar"))));
        assertEquals("isNull 列不可还原 → 不限空值的全表，必须留痕（D299：带实参摘要）",
                List.of("isNull(colVar)"), statement.getUnknownMethods());
    }

    @Test
    public void A_isNotNull列不可还原留痕() {
        SelectStatement statement = parse(new WrapperCall("isNotNull", List.of(opaque("colVar"))));
        assertEquals(List.of("isNotNull(colVar)"), statement.getUnknownMethods());
    }

    // ==================================================================
    // A 档：嵌套组的实参位 / 「体内有调用但全失败」
    // ==================================================================

    @Test
    public void A_and首参不是lambda留痕() {
        SelectStatement statement = parse(new WrapperCall("and", List.of(opaque("wrapperVar"))));
        assertEquals("and 拿不到嵌套链 → 整组消失，必须留痕（D299：摘要；首参占位符被既有布尔前缀启发式剥掉 → and()）",
                List.of("and()"), statement.getUnknownMethods());
    }

    @Test
    public void A_nested首参不是lambda留痕() {
        SelectStatement statement = parse(new WrapperCall("nested", List.of(opaque("wrapperVar"))));
        assertEquals(List.of("nested()"), statement.getUnknownMethods());
    }

    @Test
    public void A_not首参不是lambda留痕() {
        SelectStatement statement = parse(new WrapperCall("not", List.of(opaque("wrapperVar"))));
        assertEquals(List.of("not()"), statement.getUnknownMethods());
    }

    @Test
    public void A_and体内有调用但全失败留痕() {
        // and(w -> w.eq(badCol, 1))：体内**有一条调用**，但它解析失败 → 组空 = 真丢
        SelectStatement statement = parse(
                eqCall("id", "9"),
                new WrapperCall("and", List.of(nested(new WrapperCall("eq", List.of(opaque("colVar"), lit("1")))))));
        assertTrue(
                "体内有调用但全失败必须留痕（D299：标签形如 `and(…)`；实际=" + statement.getUnknownMethods() + "）",
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("and(")));
    }

    @Test
    public void A_not体内有调用但全失败留痕() {
        SelectStatement statement = parse(
                eqCall("id", "9"),
                new WrapperCall("not", List.of(nested(new WrapperCall("eq", List.of(opaque("colVar"), lit("1")))))));
        assertTrue(
                "not 体内有调用但全失败必须留痕（D299：标签形如 `not(…)`；实际=" + statement.getUnknownMethods() + "）",
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("not(")));
    }

    @Test
    public void A_or有参但体内全失败留痕() {
        // or(w -> w.eq(badCol, 1))：此前 group == null 时连分支都不进 → 完全无痕
        SelectStatement statement = parse(
                eqCall("id", "9"),
                new WrapperCall("or", List.of(nested(new WrapperCall("eq", List.of(opaque("colVar"), lit("1")))))));
        assertTrue(
                "or(带参) 体内有调用但全失败必须留痕（D299：标签形如 `or(…)`；实际=" + statement.getUnknownMethods() + "）",
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("or(")));
    }

    @Test
    public void A_func首参不是lambda留痕() {
        SelectStatement statement = parse(new WrapperCall("func", List.of(opaque("someVar"))));
        assertEquals(List.of("func(someVar)"), statement.getUnknownMethods());
    }

    @Test
    public void A_func布尔重载体内全失败留痕() {
        SelectStatement statement = parse(
                eqCall("id", "9"),
                new WrapperCall("func", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Placeholder("condVar")),
                        nested(new WrapperCall("eq", List.of(opaque("colVar"), lit("1")))))));
        assertTrue("func 布尔重载体内全失败必须留痕（D299：标签形如 `func(…)`；实际=" + statement.getUnknownMethods() + "）",
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("func(")));
    }

    // ==================================================================
    // B 档：条件语义本来就为空 —— 断言**不**留痕
    // ==================================================================

    @Test
    public void B_and体内零调用不留痕() {
        // and(w -> {})：MP 自身也会拼出非法 `AND ()`，省略更安全 → 合法空语义
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("and", List.of(nested())));
        assertEquals("空组是合法空语义，不得留痕：" + statement.getUnknownMethods(),
                List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("WHERE id = 1"));
    }

    @Test
    public void B_nested体内零调用不留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("nested", List.of(nested())));
        assertEquals(List.of(), statement.getUnknownMethods());
    }

    @Test
    public void B_not体内零调用不留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("not", List.of(nested())));
        assertEquals("not(w -> {}) 空组是合法空语义，不得留痕", List.of(), statement.getUnknownMethods());
    }

    @Test
    public void B_or有参体内零调用不留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("or", List.of(nested())));
        assertEquals("空 or 组是合法空语义，不得留痕", List.of(), statement.getUnknownMethods());
    }

    @Test
    public void A_in空值集合省略并留痕() {
        // D331-D2 翻转：D292 V10 时 `in(col, List.of())` 经 psi 层是
        // ValueArg(Placeholder("List.of()"))（非空）→ 渲染 IN (?)，本早退「仅手工夹具可达」，
        // 故当时不留痕（B 档）。D331-D1 让 psi 层把集合字面量逐元素展开后，空字面量变成
        // **零个实参**，本早退成为真实源码可达路径——静默省略就是用户可见的「条件凭空消失」，
        // 因此它现在是 A 档：条件仍省略（IN () 多数方言语法错），但必须留痕。
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("in", List.of(col("status"))));
        assertEquals(
                "in 空值集合必须留痕（D331-D2）：" + statement.getUnknownMethods(),
                List.of("in(status)"),
                statement.getUnknownMethods());
        assertTrue(
                "条件仍应省略（不产出 IN ()）：" + SqlGenerator.generate(statement),
                !SqlGenerator.generate(statement).contains("IN"));
    }

    @Test
    public void B_in不可静态求值的集合值渲染为IN占位符() {
        // 钉住 psi 层**展开不了**的形态：值位是整段不可静态求值的表达式（集合变量、方法调用等）
        // → 仍是一个非空占位值 → `IN (?)`，用户可在值框里填。
        // 注：D331 起真实源码的集合**字面量**（List.of / Arrays.asList …）已被 psi 层展开，
        // 走不到本形态；本用例守的是「展开判据不得误伤非字面量表达式」。
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("in", List.of(col("status"), opaque("List.of()"))));
        assertEquals("不可静态求值的集合值不是「空集合」，不得留痕", List.of(), statement.getUnknownMethods());
        assertTrue(
                "应渲染 IN (?)：" + SqlGenerator.generate(statement),
                SqlGenerator.generate(statement).contains("status IN (?)"));
    }

    @Test
    public void B_selectFilter过滤零列不留痕() {
        // 上一册 §9.1 已论证：过滤出零列是合法结论（select(i -> false) 语义）
        SelectStatement statement = parse(
                new WrapperCall("select", List.of(
                        new WrapperArg.EntityRefArg(table),
                        new WrapperArg.PredicateArg(List.of("no_such_column"), List.of()))));
        assertEquals(List.of(), statement.getUnknownMethods());
    }

    @Test
    public void B_全部正常条件不留痕() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("likeLeft", List.of(col("name"), lit("张"))),
                new WrapperCall("between", List.of(col("status"), lit("1"), lit("2"))),
                new WrapperCall("in", List.of(col("status"), lit("1"), lit("2"))),
                new WrapperCall("isNull", List.of(col("name"))),
                new WrapperCall("apply", List.of(lit("1 = 1"))));
        assertEquals("全部识别成功时不得有留痕：" + statement.getUnknownMethods(),
                List.of(), statement.getUnknownMethods());
        assertEquals(6, statement.getConditions().size());
    }

    // ==================================================================
    // A/B 分档的分界：`and(w -> {})` vs `and(w -> w.eq(bad, 1))`
    // ==================================================================

    @Test
    public void AB分界_同一分支按体内有无调用分档() {
        SelectStatement empty = parse(eqCall("id", "1"), new WrapperCall("and", List.of(nested())));
        SelectStatement failed = parse(
                eqCall("id", "1"),
                new WrapperCall("and", List.of(nested(new WrapperCall("eq", List.of(opaque("colVar"), lit("1")))))));
        assertEquals("体内零调用 = B 档，不留痕", List.of(), empty.getUnknownMethods());
        assertTrue("体内有调用但全失败 = A 档，必须留痕",
                failed.getUnknownMethods().stream().anyMatch(it -> it.startsWith("and(")));
    }

    // ==================================================================
    // V11 护栏：orPending 状态机不被留痕影响
    // ==================================================================

    @Test
    public void V11_or后紧跟失败条件_orPending被复位不再顺延() {
        // D297（A6）：MP 的 or() 是立即追加 OR 关键字（AbstractWrapper.java:255-257），已被这条
        // 丢失的条件消耗掉，不得顺延给下一条好条件——MP 产出 `a = 1 OR bad = ? AND c = 2`，
        // 本仓复位后产出其子集 `a = 1 AND c = 2`（对 SELECT 偏窄、对写族偏安全）。
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("or", List.of()),
                new WrapperCall("eq", List.of(opaque("badCol"), lit("x"))),
                eqCall("id", "2"));
        assertEquals("失败条件不加入，orPending 也不得顺延（两条真实条件各自落位）", 2, statement.getConditions().size());
        assertEquals(
                """
                        SELECT id, status, name
                        FROM car_device_info
                        WHERE id = 1
                            AND id = 2
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("失败的那条仍要留痕（D299：带实参摘要）",
                List.of("eq(badCol, x)"), statement.getUnknownMethods());
    }

    @Test
    public void V11_连续两个失败条件各留带实参标签且分组复位() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("or", List.of()),
                new WrapperCall("eq", List.of(opaque("bad1"), lit("x"))),
                new WrapperCall("like", List.of(opaque("bad2"), lit("y"))),
                eqCall("id", "2"));
        assertEquals(
                """
                        SELECT id, status, name
                        FROM car_device_info
                        WHERE id = 1
                            AND id = 2
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals("按出现顺序、带实参摘要（D299）",
                List.of("eq(bad1, x)", "like(bad2, y)"), statement.getUnknownMethods());
    }

    @Test
    public void V11_orPending在条件成功加入后被消费() {
        // 对照组：没有失败条件时 orPending 正常被消费（证明护栏用例不是因为 or 坏了才绿）
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("or", List.of()), eqCall("id", "2"));
        assertEquals(
                """
                        SELECT id, status, name
                        FROM car_device_info
                        WHERE (id = 1 OR id = 2)
                        """.stripTrailing(),
                SqlGenerator.generate(statement));
        assertEquals(List.of(), statement.getUnknownMethods());
    }

    /**
     * {@code eq(a).or().eq(bad).eq(c)}：D297（A6）后产出 {@code a AND c}——<b>仍不插占位条件</b>，也不产生任何
     * Group（or() 已被丢失的那条条件消耗，不跨条件存续）。复位前的旧产物是 {@code (a OR c)}，即
     * {@code a OR (bad AND c)} 的真超集（写族 = 多删多改）。
     */
    @Test
    public void V11_失败条件不插入占位_复位后只剩真实条件() {
        SelectStatement statement = parse(
                eqCall("status", "1"),
                new WrapperCall("or", List.of()),
                new WrapperCall("eq", List.of(opaque("badCol"), lit("x"))),
                eqCall("status", "2"));
        assertEquals("只应有两个真实条件（不组成 OR 组）", 2, statement.getConditions().size());
        assertTrue("不得插入占位节点（Raw/Group）",
                statement.getConditions().stream().allMatch(c -> c instanceof Condition.Simple));
        assertEquals("失败的那条仍要留痕（D299：带实参摘要）",
                List.of("eq(badCol, x)"), statement.getUnknownMethods());
    }

    // ==================================================================
    // 与既有留痕同池、去重、不误伤
    // ==================================================================

    /**
     * D299 改变了这里的期望：旧断言是 {@code listOf("eq", "groupBy", "isNull")}——两条不同的 {@code eq}
     * 被合并成一条，正是本任务要消灭的「假消失」。新粒度下两个 {@code eq}（实参不同）各留一条。
     */
    @Test
    public void A_条件族与结构分支同池_不同实参各自留痕() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("eq", List.of(opaque("bad1"), lit("x"))),
                new WrapperCall("eq", List.of(opaque("bad2"), lit("y"))),
                new WrapperCall("groupBy", List.of(opaque("colVar"))),
                new WrapperCall("isNull", List.of(opaque("bad3"))));
        assertEquals(
                "按出现顺序、带实参摘要区分两处 eq（旧行为 eq 两条只留一条）",
                List.of("eq(bad1, x)", "eq(bad2, y)", "groupBy(colVar)", "isNull(bad3)"),
                statement.getUnknownMethods());
    }

    @Test
    public void A_留痕不改渲染产物() {
        // 留痕只加可见性：失败条件消失后的 SQL 与「条件从未写过」完全一致
        SelectStatement withFailed = parse(eqCall("id", "1"), new WrapperCall("eq", List.of(opaque("badCol"), lit("x"))));
        SelectStatement withoutFailed = parse(eqCall("id", "1"));
        assertEquals(
                "留痕不得改变渲染产物",
                SqlGenerator.generate(withoutFailed),
                SqlGenerator.generate(withFailed));
        assertNotNull("但必须留痕", withFailed.getUnknownMethods().isEmpty() ? null : withFailed.getUnknownMethods().get(0));
        assertNull("对照组不留痕",
                withoutFailed.getUnknownMethods().isEmpty() ? null : withoutFailed.getUnknownMethods().get(0));
    }

    // ==================================================================
    // A 档写族同样可见（unknownMethods 上提基类，UPDATE/DELETE 不只靠 BlockAttack）
    // ==================================================================

    @Test
    public void A_删除族条件失败同样留痕() {
        DeleteStatement statement = (DeleteStatement) LambdaDeleteConverter.INSTANCE.convert(
                new WrapperChain(
                        WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
                        List.of(new WrapperCall("eq", List.of(opaque("badCol"), lit("x"))))),
                table,
                null);
        assertEquals("DELETE 上唯一条件失败必须留痕（否则只有 BlockAttack 归因错；D299：带实参摘要）",
                List.of("eq(badCol, x)"), statement.getUnknownMethods());
    }
}
