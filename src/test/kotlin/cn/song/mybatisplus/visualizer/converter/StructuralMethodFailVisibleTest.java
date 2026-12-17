package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D290：converter 里<b>结构方法</b>的解析失败必须留痕（与 D285 的 join 失败同一条通道）。
 *
 * <h2>缺口</h2>
 *
 * <p>{@code SILENT_MPJ_LAMBDA} 白名单的判据是「converter <b>有处理实现</b>」，不是「converter <b>处理成功</b>」。
 * 于是这五个方法在失败时零提示——SQL 照常合法、面板上看不出「这一段没了」：
 *
 * <table border="1">
 *   <tr><th>方法</th><th>丢的东西</th></tr>
 *   <tr><td>{@code selectCollection}</td><td>整张 collection 子查询 JOIN（少一张表 → 字段全 null）</td></tr>
 *   <tr><td>{@code union} / {@code unionAll}</td><td>UNION 段整段（结果集少一半）</td></tr>
 *   <tr><td>{@code from}</td><td>主表替换失效（FROM 退回原表，子查询整个没了）</td></tr>
 *   <tr><td>{@code around}</td><td>SQL 首尾片段</td></tr>
 *   <tr><td>{@code fill}</td><td>附加查询</td></tr>
 * </table>
 *
 * <h2>V4/V5 实测结论（本类钉住）</h2>
 *
 * <ul>
 *   <li><b>V4</b>：五个方法的 {@code null} 里只有 {@code fill} 有一档<b>合法空语义</b>——第 4 参为 {@code false} 字面量
 *       （{@code fill(..., false)}「被条件禁用」）。{@code union(Class, boolean brackets, Consumer)} 的 3 参形态
 *       与 {@code around(boolean, ...)} 的布尔前缀<b>不会</b>走到 null 分支（实参形态不同），因此不影响留痕口径。
 *       {@code fill} 的 condition=false 走本类的 {@code fill_condition_false是合法跳过_不留痕}。</li>
 *   <li><b>V5</b>：{@code selectCollection} 的 free 形态（首参 VO 方法引用）是<b>结果映射标记</b>、不产生 SQL 是
 *       文档化边界，不是失败 → 由 {@code freeForm} 用例反向钉住。该形态靠<b>同一判据</b>在 converter 里
 *       被剔出处理集与留痕集（{@code isFreeFormCollection}，L117 单点）。</li>
 *   <li><b>V6</b>：既有 MpjFillConverterTest / MpjJoinExtConverterTest 的「解析失败不崩溃」用例只断言
 *       结构字段（{@code fillClauses} / {@code joins}）为 null，<b>没有</b>断言 {@code unknownMethods} 为空 → 加留痕不让它们变红；
 *       本类的 condition=false 用例额外钉住「合法跳过不留痕」，防止把静默当契约。</li>
 * </ul>
 *
 * <p>留痕名字带实参原文（{@code union(RefundEntity)}），与 D285 的 {@code leftJoin(address t1)} 同一形态、同一实现
 * （{@code callSummaryLabel}）。
 */
public class StructuralMethodFailVisibleTest {

    private final TableInfo table = new TableInfo(
            "OrderEntity",
            "order_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("status", "status")
            ));

    private final TableInfo stationTable = new TableInfo(
            "StationEntity",
            "station",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("stationName", "station_name")
            ));

    private static WrapperArg.ValueArg lit(String v) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(v));
    }

    private static WrapperArg.ColumnArg col(String c, String alias) {
        return new WrapperArg.ColumnArg(new ColumnRef(alias, c));
    }

    private static WrapperArg.ColumnArg col(String c) {
        return col(c, null);
    }

    private static WrapperChain mpj(WrapperCall... calls) {
        return new WrapperChain(WrapperType.MPJ_LAMBDA, "OrderEntity", List.of(calls));
    }

    private SelectStatement convert(WrapperCall... calls) {
        return (SelectStatement) MpjLambdaConverter.INSTANCE.convert(mpj(calls), table);
    }

    /** 断言留痕池里出现了该方法的一条带实参摘要的名字（{@code name(} 前缀形态）。 */
    private static void assertTraced(SelectStatement statement, String name) {
        assertTrue(
                name + " 解析失败必须留痕（带实参原文便于定位），实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith(name + "(")));
    }

    // ------------------------------------------------------------------
    // A3：五个结构方法各一例 —— 造失败 → unknownMethods 含该名字
    // ------------------------------------------------------------------

    @Test
    public void 结构方法_selectCollection解析失败留痕() {
        // 首参是运行期变量（既非类参也非 VO 方法引用）→ 子表类名不可知 → 子查询整段消失
        SelectStatement statement = convert(
                new WrapperCall("selectCollection", List.of(
                        new WrapperArg.ValueArg(new SqlValue.Placeholder("dtoFieldVar")),
                        new WrapperArg.AliasArg("consumptions"))));
        assertTraced(statement, "selectCollection");
        assertTrue(
                "失败时不得产出 JOIN（否则这条用例就不是在验失败分支）",
                statement.getJoins().isEmpty());
    }

    @Test
    public void 结构方法_union解析失败留痕() {
        // 缺 lambda 体（第二参不是 NestedArg）→ UNION 段整段消失
        SelectStatement statement = convert(new WrapperCall("union", List.of(lit("RefundEntity"))));
        assertTraced(statement, "union");
        assertTrue("失败时不得产出 UNION 段", statement.getUnions().isEmpty());
    }

    @Test
    public void 结构方法_unionAll解析失败留痕() {
        SelectStatement statement = convert(new WrapperCall("unionAll", List.of(lit("RefundEntity"))));
        assertTraced(statement, "unionAll");
        assertTrue(statement.getUnions().isEmpty());
    }

    @Test
    public void 结构方法_from解析失败留痕() {
        // 第一参不是 lambda 体 → 主表替换失效，FROM 退回原表
        SelectStatement statement = convert(
                new WrapperCall("from", List.of(lit("subQueryVar"))),
                new WrapperCall("eq", List.of(col("id"), lit("1"))));
        assertTraced(statement, "from");
        assertNull("失败时 fromSubQuery 必须为 null", statement.getFromSubQuery());
        assertTrue("条件仍要正常产出", SqlGenerator.generate(statement).contains("id = 1"));
    }

    @Test
    public void 结构方法_around解析失败留痕() {
        // 首参是纯运行期变量（无静态片段）→ around 首尾片段整段消失
        SelectStatement statement = convert(
                new WrapperCall("around", List.of(new WrapperArg.ValueArg(new SqlValue.Placeholder("aroundVar")))),
                new WrapperCall("eq", List.of(col("id"), lit("1"))));
        assertTraced(statement, "around");
        assertNull("失败时 rawAround 必须为 null", statement.getRawAround());
    }

    @Test
    public void 结构方法_fill解析失败留痕() {
        // 无 join 上下文 → 关联表别名查不到 TableInfo → fill 附加查询静默消失
        SelectStatement statement = convert(
                new WrapperCall("fill", List.of(col("status", "t"), col("id", "s"))),
                new WrapperCall("eq", List.of(col("id"), lit("1"))));
        assertTraced(statement, "fill");
        assertNull("失败时 fillClauses 必须为 null", statement.getFillClauses());
    }

    // ------------------------------------------------------------------
    // A4：合法空语义**不**留痕（防误报）
    // ------------------------------------------------------------------

    @Test
    public void 结构方法_selectCollection_free形态是合法跳过_不留痕() {
        // free 形态（首参 VO 方法引用）：结果映射标记，子表不可知 → 不产生 SQL 是文档化边界
        SelectStatement statement = convert(
                new WrapperCall("selectCollection", List.of(
                        new WrapperArg.AliasArg("consumptions"),
                        new WrapperArg.NestedArg(new WrapperChain(
                                WrapperType.NESTED, null,
                                List.of(new WrapperCall("id", List.of(col("id")))))))),
                new WrapperCall("eq", List.of(col("id"), lit("1"))));
        assertEquals(
                "free 形态不是失败，留痕就是误报：" + statement.getUnknownMethods(),
                List.of(),
                statement.getUnknownMethods());
        assertTrue("free 形态不得产出 LEFT JOIN", statement.getJoins().isEmpty());
    }

    @Test
    public void 结构方法_fill_condition_false是合法跳过_不留痕() {
        // fill(..., false)：MPJ 语义里「被条件禁用」——与 join 的 isSkippedJoin 同档，不是失败
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(
                new WrapperChain(
                        WrapperType.MPJ_LAMBDA, "OrderEntity",
                        List.of(
                                new WrapperCall("leftJoin", List.of(
                                        new WrapperArg.EntityRefArg(stationTable),
                                        lit("s"),
                                        col("status", "t"),
                                        col("id", "s"))),
                                new WrapperCall("fill", List.of(
                                        col("status", "t"), col("id", "s"), lit("id"), lit("false"))),
                                new WrapperCall("eq", List.of(col("id"), lit("1"))))),
                table);
        assertNull("condition=false 时 fillClauses 为 null（既有口径）", statement.getFillClauses());
        assertEquals(
                "condition=false 是合法跳过，留痕即误报：" + statement.getUnknownMethods(),
                List.of(),
                statement.getUnknownMethods());
    }

    @Test
    public void 结构方法_解析成功不留痕() {
        // 反向守卫：五个方法都成功时留痕池必须空（防止把正常预览变告警）
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(
                new WrapperChain(
                        WrapperType.MPJ_LAMBDA, "OrderEntity",
                        List.of(
                                new WrapperCall("union", List.of(
                                        new WrapperArg.EntityRefArg(stationTable),
                                        new WrapperArg.NestedArg(new WrapperChain(
                                                WrapperType.NESTED, "StationEntity",
                                                List.of(new WrapperCall("selectAll", List.of())))))),
                                new WrapperCall("from", List.of(
                                        new WrapperArg.NestedArg(new WrapperChain(
                                                WrapperType.NESTED, "OrderEntity",
                                                List.of(new WrapperCall("selectAll", List.of())))))),
                                new WrapperCall("around", List.of(lit("/* hint */"), lit("FOR UPDATE"))),
                                new WrapperCall("leftJoin", List.of(
                                        new WrapperArg.EntityRefArg(stationTable),
                                        lit("s"),
                                        col("status", "t"),
                                        col("id", "s"))),
                                new WrapperCall("fill", List.of(col("status", "t"), col("id", "s"))))),
                table);
        assertEquals(
                "解析成功不得留痕：" + statement.getUnknownMethods(),
                List.of(),
                statement.getUnknownMethods());
        assertEquals("union 段应产出", 1, statement.getUnions().size());
        assertEquals("fill 段应产出", 1, statement.getFillClauses() == null ? 0 : statement.getFillClauses().size());
    }

    @Test
    public void 结构方法_around条件前缀false是合法跳过_不留痕() {
        // V4 实测：MPJ 1.5.9 `Join.around(boolean condition, firstSql, lastSql)`，
        // false 时内部 first(condition)/last(condition) 都不执行——正确的空语义，与 join 同类
        SelectStatement statement = convert(
                new WrapperCall("around", List.of(lit("false"), lit("/* a */"), lit("FOR UPDATE"))),
                new WrapperCall("eq", List.of(col("id"), lit("1"))));
        assertEquals(
                "around(false, ...) 是合法跳过，留痕即误报：" + statement.getUnknownMethods(),
                List.of(),
                statement.getUnknownMethods());
        assertNull("被条件关掉时不得产 rawAround", statement.getRawAround());
        assertNull("被条件关掉时不得产 rawFirst", statement.getRawFirst());
    }

    @Test
    public void 结构方法_around首参是字符串false不当条件前缀() {
        // 反向守卫：`around("false", "FOR UPDATE")` 首参是**字符串片段**（不是布尔），
        // 不能按「首参 false 字面量」泛判成条件前缀——否则片段被吞、SQL 静默少一段
        SelectStatement statement = convert(
                new WrapperCall("around", List.of(lit("false"), lit("FOR UPDATE"))),
                new WrapperCall("eq", List.of(col("id"), lit("1"))));
        assertEquals(
                "两参形态是片段形态，不该被当条件前缀：" + statement.getUnknownMethods(),
                List.of(),
                statement.getUnknownMethods());
        assertEquals("第二参片段必须渲染", "FOR UPDATE", statement.getRawAround());
    }

    @Test
    public void 结构方法_union的brackets布尔不是条件前缀_但该形态未支持仍留痕() {
        // 反向守卫 V4：`union(Class, boolean brackets, Consumer)` 的布尔是**括号开关**，
        // false 只表示「不加括号」，UNION 本身照常拼接——绝不能按条件前缀判成「合法跳过」。
        // 本 converter 目前只认 2 参形态（类 + Consumer），3 参 brackets 形态解析不出 →
        // UNION 段**真的丢了**，所以正确行为是留痕（可见的未支持形态），而不是静默当空语义。
        SelectStatement statement = convert(
                new WrapperCall("union", List.of(
                        new WrapperArg.EntityRefArg(stationTable),
                        lit("false"),
                        new WrapperArg.NestedArg(new WrapperChain(
                                WrapperType.NESTED, "StationEntity",
                                List.of(new WrapperCall("selectAll", List.of())))))),
                new WrapperCall("eq", List.of(col("id"), lit("1"))));
        assertTraced(statement, "union");
        assertTrue("brackets 形态当前解析不出，UNION 段确实缺失", statement.getUnions().isEmpty());
    }

    // ------------------------------------------------------------------
    // 同族：XbatisConverter.parseConditions 只取 conditions、丢 unknownMethods
    // ------------------------------------------------------------------

    @Test
    public void xbatis_删除链未识别方法进unknownMethods() {
        WrapperChain chain = new WrapperChain(
                WrapperType.XBATIS, "OrderEntity",
                List.of(
                        new WrapperCall("eq", List.of(col("id"), lit("1"))),
                        // xbatis 自研链方法：parser 不认识，必须可见（DELETE 少条件 = 清表）
                        new WrapperCall("byKeyword", List.of(lit("abc")))),
                null, true, false, false, false, null, true);
        DeleteStatement statement = (DeleteStatement) XbatisConverter.INSTANCE.convert(chain, table);
        assertTrue(
                "DELETE 链上未识别方法必须进 unknownMethods，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("byKeyword(")));
        assertEquals("已识别条件仍要产出", 1, statement.getConditions().size());
        assertTrue(SqlGenerator.generate(statement).contains("WHERE id = 1"));
    }

    @Test
    public void xbatis_更新链未识别方法进unknownMethods() {
        WrapperChain chain = new WrapperChain(
                WrapperType.XBATIS, "OrderEntity",
                List.of(
                        new WrapperCall("set", List.of(col("status"), lit("1"))),
                        new WrapperCall("eq", List.of(col("id"), lit("1"))),
                        new WrapperCall("byKeyword", List.of(lit("abc")))));
        UpdateStatement statement = (UpdateStatement) XbatisConverter.INSTANCE.convert(chain, table);
        assertTrue(
                "UPDATE 链上未识别方法必须进 unknownMethods（少条件的 UPDATE 命中行更多），实际="
                        + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("byKeyword(")));
        assertEquals("SET 仍要产出", 1, statement.getSets().size());
    }
}
