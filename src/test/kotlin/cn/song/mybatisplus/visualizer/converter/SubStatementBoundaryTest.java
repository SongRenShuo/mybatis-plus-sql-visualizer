package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.sql.GeneratedSql;
import cn.song.mybatisplus.visualizer.sql.PlaceholderPositionsKt;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D291：子语句产物的两道边界——<b>未识别方法名单</b>与<b>参数来源</b>。
 *
 * <p>四个子语句入口（同族里唯一补过的那个已由 D278 覆盖，此处作对照）：
 *
 * <table border="1">
 *   <tr><th>#</th><th>入口</th><th>子语句来源</th><th>修复前</th></tr>
 *   <tr><td>1</td><td>QueryWrapperParser 的 subQueryCondition（in/eq 子查询）</td><td>已共享 sink</td><td>用 generate，参数来源丢失</td></tr>
 *   <tr><td>2</td><td>MpjLambdaConverter.union 嵌套链</td><td>未共享 sink</td><td>参数已带</td></tr>
 *   <tr><td>3</td><td>MpjLambdaConverter.from 嵌套链</td><td>未共享 sink</td><td>用 generate，且返回值装不下 params</td></tr>
 *   <tr><td>4</td><td>MpjLambdaConverter.selectSub 嵌套链</td><td>未共享 sink</td><td>用 generate</td></tr>
 * </table>
 *
 * <p>两道缺口的后果都是<b>静默</b>的：
 * <ul>
 *   <li>sink 未传：{@code union(w -> w.eq(...).byKeyword(...))} 里那个 {@code byKeyword} 不报，用户看到的
 *       {@code UNION (SELECT ... WHERE ...)} 少了条件却零提示；</li>
 *   <li>参数来源丢失：Condition.Raw / UnionClause / fromSubQuery / ColumnRef 的渲染点按序
 *       登记 {@code params}，子语句的 {@code ?} 没进列表 → 面板参数表把子查询的占位符当成后续条件的参数，
 *       用户填值填错位置（T-UpdateSetSqlConcat 一族反复修过的同一类缺陷）。</li>
 * </ul>
 *
 * <p>另钉住两条<b>反向</b>性质（防止修 A5 时把正常预览变成告警）：
 * <ul>
 *   <li>子链里 MPJ 自有结构方法（{@code selectAll} 等）不得被报成「无法解析」；</li>
 *   <li>全部识别时清单为空。</li>
 * </ul>
 */
public class SubStatementBoundaryTest {

    private final TableInfo mainTable = new TableInfo(
            "OrderEntity",
            "order_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("userId", "user_id"),
                    new ColumnInfo("status", "status")
            ));

    private final TableInfo subTable = new TableInfo(
            "OrderItemEntity",
            "order_item_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("orderId", "order_id"),
                    new ColumnInfo("amount", "amount")
            ));

    // ------------------------------------------------------------------
    // 链构造助手
    // ------------------------------------------------------------------

    private static WrapperArg.ColumnArg col(String name) {
        return new WrapperArg.ColumnArg(new cn.song.mybatisplus.visualizer.model.ColumnRef(name));
    }

    private static WrapperArg.ValueArg lit(String value) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(value));
    }

    private static WrapperArg.ValueArg param(String source) {
        return new WrapperArg.ValueArg(new SqlValue.Placeholder(source));
    }

    private static WrapperCall eqCall(String column, WrapperArg arg) {
        return new WrapperCall("eq", List.of(col(column), arg));
    }

    /** 子链里出现一个业务未知方法（模拟自研 wrapper 的 {@code byKeyword}）。 */
    private static WrapperCall unknownCall(String name) {
        return new WrapperCall(name, List.of(lit("x")));
    }

    private static WrapperArg.NestedArg nested(WrapperType type, WrapperCall... calls) {
        return new WrapperArg.NestedArg(new WrapperChain(type, "OrderItemEntity", List.of(calls)));
    }

    private static WrapperChain mpj(WrapperCall... calls) {
        return new WrapperChain(WrapperType.MPJ_LAMBDA, "OrderEntity", List.of(calls));
    }

    // ------------------------------------------------------------------
    // A5：四个入口的未识别方法名单（父池共享）
    // ------------------------------------------------------------------

    /**
     * 入口 1（对照，D278 已修）：{@code in(col, Sub.class, w -> w.eq(...).byKeyword(...))}。
     *
     * <p>这一条在修复前就是绿的——把它放进本类是为了让 A5 的四个入口读数在同一条基线上可比。
     */
    @Test
    public void A5_入口1_in子查询的未识别方法并入父清单() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_QUERY, "OrderEntity",
                List.of(
                        new WrapperCall("in", List.of(
                                col("user_id"),
                                new WrapperArg.EntityRefArg(subTable),
                                nested(WrapperType.NESTED,
                                        eqCall("order_id", lit("1001")), unknownCall("byKeyword"))))));
        SelectStatement statement = new QueryWrapperParser(mainTable).parse(chain);
        assertTrue(
                "in 子查询里的 byKeyword 必须进父 unknownMethods，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("byKeyword(")));
    }

    /** 入口 2：{@code union(Sub.class, w -> w.selectAll().eq(...).byKeyword())}。 */
    @Test
    public void A5_入口2_union子查询的未识别方法并入父清单() {
        WrapperChain chain = mpj(
                eqCall("id", lit("1")),
                new WrapperCall("union", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED,
                                new WrapperCall("selectAll", List.of(new WrapperArg.EntityRefArg(subTable))),
                                eqCall("order_id", lit("1001")),
                                unknownCall("byKeyword")))));
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(chain, mainTable);
        assertTrue(
                "union 子查询里的 byKeyword 必须进父 unknownMethods，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("byKeyword(")));
    }

    /** 入口 3：{@code from(w -> ...byKeyword())}。 */
    @Test
    public void A5_入口3_from子查询的未识别方法并入父清单() {
        WrapperChain chain = mpj(
                new WrapperCall("from", List.of(
                        new WrapperArg.NestedArg(new WrapperChain(
                                WrapperType.NESTED, "OrderEntity",
                                List.of(
                                        new WrapperCall("setAlias", List.of(lit("tb"))),
                                        new WrapperCall("selectAll", List.of()),
                                        eqCall("id", lit("1")),
                                        unknownCall("byKeyword")))))),
                eqCall("id", lit("1001")));
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(chain, mainTable);
        assertTrue(
                "from 子查询里的 byKeyword 必须进父 unknownMethods，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("byKeyword(")));
    }

    /** 入口 4：{@code selectSub(Sub.class, w -> ...byKeyword(), alias)}。 */
    @Test
    public void A5_入口4_selectSub子查询的未识别方法并入父清单() {
        WrapperChain chain = mpj(
                new WrapperCall("selectSub", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", lit("1001")), unknownCall("byKeyword")),
                        new WrapperArg.AliasArg("refundAmount"))),
                eqCall("id", lit("1001")));
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(chain, mainTable);
        assertTrue(
                "selectSub 子查询里的 byKeyword 必须进父 unknownMethods，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("byKeyword(")));
    }

    /**
     * <b>顺序契约</b>（与 D278 同款）：父链先收 A、子语句收 B → 最终 {@code [A, B]}。
     *
     * <p>共享 sink 后 {@code parse()} 的 clear 若作用到 sink 就会把父已收集的名字抹掉。三个 MPJ 入口各钉一遍。
     */
    @Test
    public void A5_父先收A子查询收B时两者都在且按出现顺序() {
        WrapperChain unionChain = mpj(
                unknownCall("statusEq"),
                new WrapperCall("union", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", lit("1001")), unknownCall("byKeyword")))));
        assertEquals(
                "union：父 A + 子 B（顺序按出现先后）",
                List.of("statusEq(x)", "byKeyword(x)"),
                ((SelectStatement) MpjLambdaConverter.INSTANCE.convert(unionChain, mainTable)).getUnknownMethods());

        WrapperChain fromChain = mpj(
                unknownCall("statusEq"),
                new WrapperCall("from", List.of(
                        new WrapperArg.NestedArg(new WrapperChain(
                                WrapperType.NESTED, "OrderEntity",
                                List.of(eqCall("id", lit("1")), unknownCall("byKeyword")))))));
        assertEquals(
                "from：父 A + 子 B（顺序按出现先后）",
                List.of("statusEq(x)", "byKeyword(x)"),
                ((SelectStatement) MpjLambdaConverter.INSTANCE.convert(fromChain, mainTable)).getUnknownMethods());

        WrapperChain selectSubChain = mpj(
                unknownCall("statusEq"),
                new WrapperCall("selectSub", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", lit("1001")), unknownCall("byKeyword")),
                        new WrapperArg.AliasArg("refundAmount"))));
        assertEquals(
                "selectSub：父 A + 子 B（顺序按出现先后）",
                List.of("statusEq(x)", "byKeyword(x)"),
                ((SelectStatement) MpjLambdaConverter.INSTANCE.convert(selectSubChain, mainTable)).getUnknownMethods());
    }

    /**
     * 反向守卫：子链里 MPJ <b>自有</b>结构方法（{@code selectAll}）不得被报成「无法解析」。
     *
     * <p>子链在 PSI 层是 {@code WrapperType.NESTED}，而 MPJ 静默白名单按家族分区——直接共享 sink 会把
     * {@code selectAll} 报出来，把一条完全正常的 {@code union(...)} 变成告警。子解析必须按父家族判定静默。
     */
    @Test
    public void A5_子链里的MPJ自有方法不得被误报() {
        WrapperChain chain = mpj(
                eqCall("id", lit("1")),
                new WrapperCall("union", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED,
                                new WrapperCall("selectAll", List.of(new WrapperArg.EntityRefArg(subTable))),
                                eqCall("order_id", lit("1001"))))));
        assertEquals(
                "selectAll 是 MPJ 自有方法（子查询里即「全列」），报出来就是误报",
                List.of(),
                ((SelectStatement) MpjLambdaConverter.INSTANCE.convert(chain, mainTable)).getUnknownMethods());
    }

    // ------------------------------------------------------------------
    // A6：四个入口的参数来源登记（条数与位置）
    // ------------------------------------------------------------------

    /**
     * 入口 1：子查询里的 {@code ?} 必须在它自己的位置登记。
     *
     * <p>文本顺序：{@code user_id IN (SELECT ... WHERE order_id = ?) AND status = ?}
     * → 参数表必须是 {@code [itemOrderId, status]}。修复前子查询的 {@code ?} 不登记，参数表只有一条
     * {@code [status]}，与文本里的两个 {@code ?} 错位。
     */
    @Test
    public void A6_入口1_in子查询占位符按位置登记() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_QUERY, "OrderEntity",
                List.of(
                        new WrapperCall("in", List.of(
                                col("user_id"),
                                new WrapperArg.EntityRefArg(subTable),
                                nested(WrapperType.NESTED, eqCall("order_id", param("itemOrderId"))))),
                        eqCall("status", param("status"))));
        SelectStatement statement = new QueryWrapperParser(mainTable).parse(chain);
        GeneratedSql generated = SqlGenerator.generateWithParams(statement);
        assertEquals(
                "子查询占位符在前、父条件在后（文本顺序）：" + generated.getSql(),
                List.of("itemOrderId", "status"),
                generated.getUnresolvedParams());
        assertEquals(
                "占位符数与来源数须一一对应：" + generated.getSql(),
                PlaceholderPositionsKt.placeholderPositions(generated.getSql()).size(),
                generated.getUnresolvedParams().size());
    }

    /** 入口 2：{@code union} 子查询的 {@code ?} 已在 {@code UnionClause.params} 里（对照，修复前即绿）。 */
    @Test
    public void A6_入口2_union子查询占位符按位置登记() {
        WrapperChain chain = mpj(
                eqCall("id", param("outerId")),
                new WrapperCall("union", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", param("unionKey"))))));
        GeneratedSql generated = SqlGenerator.generateWithParams(
                MpjLambdaConverter.INSTANCE.convert(chain, mainTable));
        assertEquals(
                "父条件在前、union 尾段在后（文本顺序）：" + generated.getSql(),
                List.of("outerId", "unionKey"),
                generated.getUnresolvedParams());
        assertEquals(
                "占位符数与来源数须一一对应：" + generated.getSql(),
                PlaceholderPositionsKt.placeholderPositions(generated.getSql()).size(),
                generated.getUnresolvedParams().size());
    }

    /**
     * 入口 3：{@code from} 子查询的 {@code ?} 必须在 <b>FROM 位</b>登记。
     *
     * <p>文本顺序：{@code SELECT ... FROM (SELECT ... WHERE id = ?) t WHERE t.id = ?}
     * → 参数表必须是 {@code [fromId, outerId]}。修复前 {@code fromSubQuery} 只有 Pair，装不下 params，
     * 子查询的 {@code ?} 完全不进表。
     */
    @Test
    public void A6_入口3_from子查询占位符按位置登记() {
        WrapperChain chain = mpj(
                new WrapperCall("from", List.of(
                        new WrapperArg.NestedArg(new WrapperChain(
                                WrapperType.NESTED, "OrderEntity",
                                List.of(
                                        new WrapperCall("setAlias", List.of(lit("tb"))),
                                        new WrapperCall("selectAll", List.of()),
                                        eqCall("id", param("fromId"))))))),
                eqCall("id", param("outerId")));
        GeneratedSql generated = SqlGenerator.generateWithParams(
                MpjLambdaConverter.INSTANCE.convert(chain, mainTable));
        assertEquals(
                "FROM 子查询在 WHERE 之前（文本顺序）：" + generated.getSql(),
                List.of("fromId", "outerId"),
                generated.getUnresolvedParams());
        assertEquals(
                "占位符数与来源数须一一对应：" + generated.getSql(),
                PlaceholderPositionsKt.placeholderPositions(generated.getSql()).size(),
                generated.getUnresolvedParams().size());
    }

    /** 入口 4：{@code selectSub} 子查询的 {@code ?} 必须在 <b>SELECT 列表位</b>登记（早于 WHERE）。 */
    @Test
    public void A6_入口4_selectSub子查询占位符按位置登记() {
        WrapperChain chain = mpj(
                new WrapperCall("selectSub", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", param("subKey"))),
                        new WrapperArg.AliasArg("refundAmount"))),
                eqCall("id", param("outerId")));
        GeneratedSql generated = SqlGenerator.generateWithParams(
                MpjLambdaConverter.INSTANCE.convert(chain, mainTable));
        assertEquals(
                "SELECT 列表在 WHERE 之前（文本顺序）：" + generated.getSql(),
                List.of("subKey", "outerId"),
                generated.getUnresolvedParams());
        assertEquals(
                "占位符数与来源数须一一对应：" + generated.getSql(),
                PlaceholderPositionsKt.placeholderPositions(generated.getSql()).size(),
                generated.getUnresolvedParams().size());
    }

    /** A6 的产物断言：子查询确实渲染成子句（不是把参数修对了却把结构丢了）。 */
    @Test
    public void A6_子语句结构照常渲染() {
        WrapperChain unionChain = mpj(
                eqCall("id", lit("1")),
                new WrapperCall("union", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", param("unionKey"))))));
        String unionSql = SqlGenerator.generate(MpjLambdaConverter.INSTANCE.convert(unionChain, mainTable));
        assertTrue("union 段应渲染：" + unionSql, unionSql.contains("UNION (SELECT"));

        WrapperChain fromChain = mpj(
                new WrapperCall("from", List.of(
                        new WrapperArg.NestedArg(new WrapperChain(
                                WrapperType.NESTED, "OrderEntity",
                                List.of(
                                        new WrapperCall("setAlias", List.of(lit("tb"))),
                                        eqCall("id", param("fromId"))))))));
        String fromSql = SqlGenerator.generate(MpjLambdaConverter.INSTANCE.convert(fromChain, mainTable));
        assertTrue("from 子查询应替换主表：" + fromSql, fromSql.contains("FROM (SELECT"));

        WrapperChain selectSubChain = mpj(
                new WrapperCall("selectSub", List.of(
                        new WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", param("subKey"))),
                        new WrapperArg.AliasArg("refundAmount"))));
        String subSql = SqlGenerator.generate(MpjLambdaConverter.INSTANCE.convert(selectSubChain, mainTable));
        assertTrue("selectSub 应渲染为子查询列：" + subSql,
                subSql.contains("(SELECT") && subSql.contains("AS refundAmount"));
        assertFalse("子查询列不得丢失：" + subSql,
                subSql.contains("FROM order_entity t\nWHERE") && !subSql.contains("(SELECT"));
    }
}
