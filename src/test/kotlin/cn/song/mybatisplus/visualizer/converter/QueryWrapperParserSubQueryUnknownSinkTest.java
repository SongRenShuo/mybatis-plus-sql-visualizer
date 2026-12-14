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
 * D278 缺口 B：子查询链的未识别方法名必须并回父实例。
 *
 * <p>根因：{@code subQueryCondition} 此前 {@code new} 了独立解析器实例，其 {@code unknownMethodNames} 与主实例互不
 * 相通 → 子查询里未建模的链方法（{@code w.eq(...).byKeyword(...)}）既不报也不留痕。
 *
 * <p>本类先钉住计划册 §二修 B 点名的<b>最容易写错的地方</b>：「父先收 A、子查询收 B → 最终 [A, B]」
 * （共享 sink 后 {@code parse()} 里的 clear 若清 sink 就会把父已收集的名字抹掉）。
 */
public class QueryWrapperParserSubQueryUnknownSinkTest {

    private final TableInfo mainTable = new TableInfo(
            "OrderEntity",
            "order_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("userId", "user_id")
            ));

    private final TableInfo subTable = new TableInfo(
            "OrderItemEntity",
            "order_item_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("orderId", "order_id")
            ));

    private static WrapperCall unknownCall(String name) {
        return new WrapperCall(name, List.of(new WrapperArg.ValueArg(new SqlValue.Literal("x"))));
    }

    private static WrapperCall eqCall(String column, String value) {
        return new WrapperCall("eq", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(new SqlValue.Literal(value))));
    }

    /** {@code in(col, Sub.class, w -> w.eq(...).byKeyword(...))} 的子查询条件调用。 */
    private WrapperCall subQueryInCall(List<WrapperCall> subCalls) {
        return new WrapperCall("in", List.of(
                new WrapperArg.ColumnArg(new ColumnRef("user_id")),
                new WrapperArg.EntityRefArg(subTable),
                new WrapperArg.NestedArg(new WrapperChain(WrapperType.NESTED, "OrderItemEntity", subCalls))));
    }

    /**
     * 计划册 §二修 B 的核心契约：<b>父先收 A + 子查询收 B → 最终 [A, B]</b>。
     *
     * <p>父链的未识别方法出现在子查询<b>之前</b>，所以共享 sink 后若 {@code parse()} 无条件
     * {@code unknownMethodNames.clear()}，A 会被抹掉——正是这一条防住。
     */
    @Test
    public void 缺口B_父先收A子查询收B最终两者都在() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_QUERY, "OrderEntity",
                List.of(
                        unknownCall("statusEq"),           // A：主链先收
                        subQueryInCall(List.of(            // 子查询里收 B
                                eqCall("order_id", "1001"),
                                unknownCall("byKeyword")))));
        SelectStatement statement = new QueryWrapperParser(mainTable).parse(chain);
        assertEquals(
                "父 A + 子 B 都要在（顺序按出现先后；D299：带实参摘要）",
                List.of("statusEq(x)", "byKeyword(x)"),
                statement.getUnknownMethods());
    }

    /** 子查询里的未识别方法必须真的出现（修复前恒为空）。 */
    @Test
    public void 缺口B_仅子查询有未识别方法时也要留痕() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_QUERY, "OrderEntity",
                List.of(subQueryInCall(List.of(eqCall("order_id", "1001"), unknownCall("byKeyword")))));
        SelectStatement statement = new QueryWrapperParser(mainTable).parse(chain);
        assertEquals(List.of("byKeyword(x)"), statement.getUnknownMethods());
    }

    /** 子查询条件本身照常渲染（可见性改造不得动 SQL 产物）。 */
    @Test
    public void 缺口B_子查询渲染产物不变() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_QUERY, "OrderEntity",
                List.of(subQueryInCall(List.of(eqCall("order_id", "1001")))));
        String sql = SqlGenerator.generate(new QueryWrapperParser(mainTable).parse(chain));
        assertTrue("子查询应渲染：" + sql, sql.contains("IN (SELECT"));
        assertTrue("子查询条件应保留：" + sql, sql.contains("order_id = 1001"));
    }

    /** 子查询全部识别时清单为空（不得凭空留痕）。 */
    @Test
    public void 缺口B_子查询全部识别时清单为空() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_QUERY, "OrderEntity",
                List.of(subQueryInCall(List.of(eqCall("order_id", "1001")))));
        assertEquals(List.of(), new QueryWrapperParser(mainTable).parse(chain).getUnknownMethods());
    }
}
