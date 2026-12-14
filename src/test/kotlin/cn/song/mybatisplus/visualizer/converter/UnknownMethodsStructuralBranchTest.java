package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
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
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D286（缺口 E 剩余分支）：{@code when} 里<b>其余</b>「识别了就赋值、赋值函数返回空就无声丢弃」的分支
 * 逐个审定 null 语义。
 *
 * <p>D278 只改了首批三支（{@code last} 非 limit 文本 / {@code having} / {@code orderByStr}）。本类覆盖剩余<b>确认为
 * 解析失败</b>的分支：
 * <ul>
 *   <li>{@code groupBy} / {@code groupByStr}：一个列都解析不出来 → GROUP BY 整条消失</li>
 *   <li>{@code orderByAsc} / {@code orderByDesc} / {@code orderBy}：一个排序项都解析不出来 → 排序消失</li>
 *   <li>{@code selectMax/Sum/Min/Avg/Len/Count}：聚合列解析不出来 → SELECT 列表少一列</li>
 *   <li>{@code selectFunc}：模板/枚举/列任意一处还原不了 → 聚合列消失</li>
 * </ul>
 *
 * <p><b>明确不改</b>（合法空语义，改了就是用户可见的假告警）：
 * <ul>
 *   <li>{@code select()}：MP {@code select()} 无实参 == 不指定列 == 全列，是<b>正常语义</b>。加留痕会让一条
 *       完全正常的预览出现「无法解析 select」。</li>
 *   <li>{@code in()} / {@code notIn()}：空集合在 MP 侧渲染成 {@code IN ()}，本仓渲染为省略该条件（安全口径）。
 *       <b>D331-D2 起这条不再静默</b>：psi 层逐元素展开集合字面量后，{@code in(col, List.of())} 真的产出零个值，
 *       静默省略就是用户可见的「条件凭空消失」，故改为「省略 + 留痕」（A 档）。渲染产物仍不变。</li>
 * </ul>
 *
 * <p>关键约束：加留痕<b>只加可见性</b>，不得改渲染产物——每条用例都断言 SQL 不变。
 */
public class UnknownMethodsStructuralBranchTest {

    private final TableInfo table = new TableInfo(
            "DeviceInfoEntity",
            "car_device_info",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("status", "status"),
                    new ColumnInfo("name", "name")
            ));

    private static WrapperCall eqCall(String column, String value) {
        return new WrapperCall("eq", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(new SqlValue.Literal(value))));
    }

    /** 解析期不可还原的实参：运行时占位符（既非 ColumnArg 也非字符串字面量）。 */
    private static WrapperArg.ValueArg opaqueArg(String source) {
        return new WrapperArg.ValueArg(new SqlValue.Placeholder(source));
    }

    private SelectStatement parse(WrapperCall... calls) {
        return new QueryWrapperParser(table).parse(
                new WrapperChain(WrapperType.LAMBDA_QUERY, "DeviceInfoEntity", List.of(calls)));
    }

    // ==================================================================
    // groupBy / groupByStr
    // ==================================================================

    @Test
    public void 缺口E_groupBy零产出留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("groupBy", List.of(opaqueArg("colVar"))));
        assertEquals("GROUP BY 整条丢，必须留痕（D299：带实参摘要）",
                List.of("groupBy(colVar)"), statement.getUnknownMethods());
        assertTrue(
                "不得凭空产出 GROUP BY：" + SqlGenerator.generate(statement),
                !SqlGenerator.generate(statement).contains("GROUP BY"));
        assertTrue("既有条件不受影响", SqlGenerator.generate(statement).contains("WHERE id = 1"));
    }

    @Test
    public void 缺口E_groupBy正常列不留痕() {
        SelectStatement statement = parse(new WrapperCall("groupBy",
                List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("GROUP BY status"));
    }

    @Test
    public void 缺口E_groupByStr零产出留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("groupByStr", List.of(opaqueArg("sortVar"))));
        assertEquals(List.of("groupByStr(sortVar)"), statement.getUnknownMethods());
        assertTrue(!SqlGenerator.generate(statement).contains("GROUP BY"));
    }

    @Test
    public void 缺口E_groupByStr正常字符串列不留痕() {
        SelectStatement statement = parse(new WrapperCall("groupByStr",
                List.of(new WrapperArg.ValueArg(new SqlValue.Literal("t.status")))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("GROUP BY t.status"));
    }

    // ==================================================================
    // orderByAsc / orderByDesc / orderBy
    // ==================================================================

    @Test
    public void 缺口E_orderByAsc零产出留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("orderByAsc", List.of(opaqueArg("sortVar"))));
        assertEquals("排序整条丢，必须留痕（D299：带实参摘要）",
                List.of("orderByAsc(sortVar)"), statement.getUnknownMethods());
        assertTrue("不得凭空产出 ORDER BY", !SqlGenerator.generate(statement).contains("ORDER BY"));
    }

    @Test
    public void 缺口E_orderByDesc零产出留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("orderByDesc", List.of(opaqueArg("sortVar"))));
        assertEquals(List.of("orderByDesc(sortVar)"), statement.getUnknownMethods());
        assertTrue(!SqlGenerator.generate(statement).contains("ORDER BY"));
    }

    @Test
    public void 缺口E_orderBy零产出留痕() {
        // orderBy(isAsc 占位/字面量, 不可还原列)：asc 判定后列仍解析不出
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("orderBy", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("true")),
                        new WrapperArg.ValueArg(new SqlValue.Placeholder("sortVar")))));
        assertEquals(List.of("orderBy(true, sortVar)"), statement.getUnknownMethods());
        assertTrue(!SqlGenerator.generate(statement).contains("ORDER BY"));
    }

    @Test
    public void 缺口E_orderByAsc正常列不留痕() {
        SelectStatement statement = parse(new WrapperCall("orderByAsc",
                List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("ORDER BY status ASC"));
    }

    @Test
    public void 缺口E_orderByDesc正常列不留痕() {
        SelectStatement statement = parse(new WrapperCall("orderByDesc",
                List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("ORDER BY status DESC"));
    }

    /**
     * MPJ 别名形态 {@code orderByAsc("alias", Entity::getX)} 本身产出非空（别名 + 列），不得留痕。
     * 这是 {@code orderItems} 的第一条返回路径，不能被「零产出」判据误伤。
     */
    @Test
    public void 缺口E_orderByAsc别名形态不留痕() {
        SelectStatement statement = parse(
                new WrapperCall("orderByAsc", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("st")),
                        new WrapperArg.ColumnArg(new ColumnRef("station_id")))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("ORDER BY st.station_id ASC"));
    }

    /**
     * 别名形态下<b>列一个都没解析出来</b>（{@code orderByAsc("alias", 运行时值)}）——同样零产出，要留痕。
     * 这是 {@code orderItems} 的第一条返回路径上的早退，容易被漏掉。
     */
    @Test
    public void 缺口E_orderByAsc别名形态但零列留痕() {
        SelectStatement statement = parse(
                new WrapperCall("orderByAsc", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("st")),
                        opaqueArg("colVar"))));
        assertEquals(List.of("orderByAsc(st, colVar)"), statement.getUnknownMethods());
        assertTrue(!SqlGenerator.generate(statement).contains("ORDER BY"));
    }

    // ==================================================================
    // selectMax / selectSum / selectMin / selectAvg / selectLen / selectCount
    // ==================================================================

    @Test
    public void 缺口E_六个聚合列零产出留痕() {
        List<String> names = List.of("selectMax", "selectSum", "selectMin", "selectAvg", "selectLen", "selectCount");
        for (String name : names) {
            SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall(name, List.of(opaqueArg("colVar"))));
            assertEquals(name + " 聚合列丢必须留痕（D299：带实参摘要）",
                    List.of(name + "(colVar)"), statement.getUnknownMethods());
            assertTrue(
                    name + " 不得凭空产出聚合列：" + SqlGenerator.generate(statement),
                    !SqlGenerator.generate(statement).contains("("));
        }
    }

    @Test
    public void 缺口E_聚合列正常列不留痕() {
        for (String name : List.of("selectMax", "selectSum", "selectMin", "selectAvg", "selectLen", "selectCount")) {
            SelectStatement statement = parse(new WrapperCall(name,
                    List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))));
            assertEquals(name + " 正常列不得留痕：" + statement.getUnknownMethods(),
                    List.of(), statement.getUnknownMethods());
        }
    }

    // ==================================================================
    // selectFunc
    // ==================================================================

    @Test
    public void 缺口E_selectFunc缺FuncArg留痕() {
        // 第二参不是 FuncArg（异常/降级形态）→ parseSelectFunc 首行早退
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("selectFunc", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("COUNT(%s)")),
                        opaqueArg("funcVar"))));
        assertEquals(List.of("selectFunc(COUNT(%s), funcVar)"), statement.getUnknownMethods());
    }

    @Test
    public void 缺口E_selectFunc未知枚举留痕() {
        // 枚举映射表外 → enumFunctionOf 返回 null（既有契约：忽略该列不崩溃，现在额外可见）
        SelectStatement statement = parse(
                new WrapperCall("selectFunc", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Placeholder("DefaultFuncEnum.UNKNOWN_FUNC")),
                        new WrapperArg.FuncArg(List.of(new ColumnRef("id")), List.of()),
                        new WrapperArg.ValueArg(new SqlValue.Literal("x")))));
        assertEquals(List.of("selectFunc(DefaultFuncEnum.UNKNOWN_FUNC, …, x)"), statement.getUnknownMethods());
    }

    @Test
    public void 缺口E_selectFunc列数不足留痕() {
        // 模板两个 %s 但只 accept 一列 → 无法完整渲染
        SelectStatement statement = parse(
                new WrapperCall("selectFunc", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("CONCAT(%s, %s)")),
                        new WrapperArg.FuncArg(List.of(new ColumnRef("name")), List.of()),
                        new WrapperArg.ValueArg(new SqlValue.Literal("c")))));
        assertEquals(List.of("selectFunc(CONCAT(%s, %s), …, c)"), statement.getUnknownMethods());
        assertTrue(!SqlGenerator.generate(statement).contains("LENGTH("));
    }

    @Test
    public void 缺口E_selectFunc正常模板不留痕() {
        SelectStatement statement = parse(
                new WrapperCall("selectFunc", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Literal("COUNT(%s)")),
                        new WrapperArg.FuncArg(List.of(new ColumnRef("id")), List.of()),
                        new WrapperArg.ValueArg(new SqlValue.Literal("total")))));
        assertEquals(List.of(), statement.getUnknownMethods());
        assertTrue(SqlGenerator.generate(statement).contains("COUNT(id) AS total"));
    }

    // ==================================================================
    // 明确不改的分支（合法空语义）——反向守卫，防后人「顺手补上」
    // ==================================================================

    /**
     * {@code select()} 无实参 = MP 的「不指定列」= 全列。这是<b>正常语义</b>。
     *
     * <p>加留痕会让一条完全正常的预览出现「无法解析 select」——直接的用户可见回归。
     */
    @Test
    public void 缺口E_select空实参是合法空语义不留痕() {
        SelectStatement statement = parse(eqCall("id", "1"), new WrapperCall("select", List.of()));
        assertEquals(
                "select() 无实参表示全列，是合法语义，不得留痕：" + statement.getUnknownMethods(),
                List.of(),
                statement.getUnknownMethods());
        assertTrue("全列照常渲染", SqlGenerator.generate(statement).contains("SELECT id, status, name"));
    }

    /**
     * {@code in()} / {@code notIn()} 空集合：MP 渲染 {@code IN ()}（多数方言语法错），
     * 本仓渲染为<b>省略该条件</b>（安全口径）——这一点不变。
     *
     * <p>D331-D2 翻转的是<b>可见性</b>：D292 V10 时这条早退「仅手工夹具可达」（真实源码
     * {@code in(col, List.of())} 在 psi 层是 {@code ValueArg(Placeholder("List.of()"))}，非空），所以静默是安全的；
     * D331-D1 让 psi 层把集合字面量逐元素展开后，空字面量真的产出零个实参，静默省略就成了用户
     * 可见的「我写的 in 条件凭空消失了」。故现在条件仍省略、但必须留痕（A 档）。
     */
    @Test
    public void 缺口E_in空集合省略条件但留痕() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("in", List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))),
                new WrapperCall("notIn", List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))));
        assertEquals(
                "in/notIn 空集合必须留痕（D331-D2）：" + statement.getUnknownMethods(),
                List.of("in(status)", "notIn(status)"),
                statement.getUnknownMethods());
        String sql = SqlGenerator.generate(statement);
        assertTrue("条件仍应省略（不产出 IN ()）：" + sql, !sql.contains("IN"));
        assertTrue("其余条件照常渲染：" + sql, sql.contains("WHERE id = 1"));
    }

    /**
     * {@code select(Class, Predicate)} 谓词过滤命中零列：<b>过滤结果为空是合法结论</b>（例如
     * {@code select(i -> false)} 只要主键），不是解析失败。{@code selectColumnsByPredicate} 返回空且
     * {@code select} 分支由此走「全列」——这是既有语义，不留痕。
     */
    @Test
    public void 缺口E_select谓词过滤命中零列不留痕() {
        SelectStatement statement = parse(
                new WrapperCall("select", List.of(
                        new WrapperArg.EntityRefArg(table),
                        new WrapperArg.PredicateArg(List.of("no_such_column"), List.of()))));
        assertEquals(
                "谓词过滤出零列是合法结论（select(i -> false) 语义），不得留痕：" + statement.getUnknownMethods(),
                List.of(),
                statement.getUnknownMethods());
    }

    // ==================================================================
    // 与既有留痕同池、去重、不误伤其他分支
    // ==================================================================

    /**
     * D299 改变了这里的期望：旧断言是 {@code listOf("groupBy", "orderByAsc")}——两对方法名各合并成一条，
     * 正是「假消失」的形态。新粒度下实参不同即不同丢失，四条各留一条、按出现顺序。
     * 「完全相同才合并」由 {@code 缺口E_结构分支同一实参重复失败只留一条} 钉住。
     */
    @Test
    public void 缺口E_结构分支不同实参各自留痕() {
        SelectStatement statement = parse(
                new WrapperCall("groupBy", List.of(opaqueArg("a"))),
                new WrapperCall("groupBy", List.of(opaqueArg("b"))),
                new WrapperCall("orderByAsc", List.of(opaqueArg("c"))),
                new WrapperCall("orderByAsc", List.of(opaqueArg("d"))));
        assertEquals(
                List.of("groupBy(a)", "groupBy(b)", "orderByAsc(c)", "orderByAsc(d)"),
                statement.getUnknownMethods());
    }

    /** D299：方法 + 实参原文完全相同的重复失败仍只留一条（降噪语义保留）。 */
    @Test
    public void 缺口E_结构分支同一实参重复失败只留一条() {
        SelectStatement statement = parse(
                new WrapperCall("groupBy", List.of(opaqueArg("a"))),
                new WrapperCall("groupBy", List.of(opaqueArg("a"))),
                new WrapperCall("orderByAsc", List.of(opaqueArg("c"))));
        assertEquals(List.of("groupBy(a)", "orderByAsc(c)"), statement.getUnknownMethods());
    }

    @Test
    public void 缺口E_结构分支与D278既有三支并存() {
        SelectStatement statement = parse(
                eqCall("id", "1"),
                new WrapperCall("groupBy", List.of(opaqueArg("a"))),
                new WrapperCall("last", List.of(new WrapperArg.ValueArg(new SqlValue.Literal("AND flag = 1")))),
                new WrapperCall("having", List.of(opaqueArg("h"))));
        assertEquals(
                List.of("groupBy(a)", "last(AND flag = 1)", "having(h)"),
                statement.getUnknownMethods());
    }

    /** 全部结构方法都正常时清单为空（不得把正常预览变告警）。 */
    @Test
    public void 缺口E_结构方法全部正常时不留痕() {
        SelectStatement statement = parse(
                new WrapperCall("select", List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))),
                new WrapperCall("selectMax", List.of(new WrapperArg.ColumnArg(new ColumnRef("id")))),
                new WrapperCall("groupBy", List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))),
                new WrapperCall("orderByDesc", List.of(new WrapperArg.ColumnArg(new ColumnRef("status")))),
                eqCall("id", "1"));
        assertEquals(List.of(), statement.getUnknownMethods());
    }
}
