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

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * T-EmitLossSweep 合并态交互探针（主控加，六路合并验证用）。
 *
 * <h2>为什么需要</h2>
 *
 * 本轮六条修复都往同一个池子（unknownMethods）里写名字，但<b>入口与判据各不相同</b>：
 *
 * <table border="1">
 *   <tr><th>任务</th><th>写入机制</th></tr>
 *   <tr><td>D290</td><td>converter 侧「结构方法解析失败」（parseFailures + callSummaryLabel）</td></tr>
 *   <tr><td>D292</td><td>parser 侧「条件族实参不可还原」（A 档留痕，走名字池）</td></tr>
 *   <tr><td>D294</td><td>converter 侧「selectAll 解析失败」+ 白名单移除后的可见性</td></tr>
 *   <tr><td>D293</td><td>parser 侧「first 片段丢失」</td></tr>
 * </table>
 *
 * <p>单分支测试各管一段，看不出叠加后会不会互相覆盖（同一名字被去重、或某条路径把另一条
 * 的留痕提前短路）。本探针钉三条<b>只在合并态才成立</b>的性质。
 */
public class EmitLossInteractionProbeTest {

    private final TableInfo table = new TableInfo(
            "OrderEntity",
            "order_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("stationId", "station_id")
            ));

    private static WrapperArg.ValueArg lit(String v) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(v));
    }

    private static WrapperArg.ColumnArg col(String c) {
        return new WrapperArg.ColumnArg(new ColumnRef(c));
    }

    private static WrapperCall call(String name, WrapperArg... args) {
        return new WrapperCall(name, List.of(args));
    }

    // ------------------------------------------------------------------
    // 探针 1：D290 的结构失败 与 D292 的条件失败 同链共存，各自都报
    // ------------------------------------------------------------------
    @Test
    public void 合并态_结构方法失败与条件族失败同池互不掩盖() {
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(
                new WrapperChain(
                        WrapperType.MPJ_LAMBDA, "OrderEntity",
                        List.of(
                                // D290：union 首参不是实体引用 → 整段 UNION 消失 → 留痕
                                call("union", lit("not-a-class")),
                                // D292：eq 列不可还原（AliasArg）→ 条件消失 → 留痕
                                call("eq", new WrapperArg.AliasArg("not-a-column"), lit("1")),
                        )),
                table, null);

        assertTrue(
                "D290 的 union 失败必须留痕，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("union")));
        assertTrue(
                "D292 的 eq 条件失败必须留痕，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("eq")));
        assertEquals(
                "同池去重后不重复，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().size(),
                statement.getUnknownMethods().stream().distinct().count());
    }

    // ------------------------------------------------------------------
    // 探针 2：D294 的 selectAll 实现 与 D292 的条件留痕 互不干扰
    //   （selectAll 走了新分支，不能把条件族的结果吃掉）
    // ------------------------------------------------------------------
    @Test
    public void 合并态_selectAll实现不影响条件族留痕() {
        TableInfo address = new TableInfo("AddressEntity", "address_entity",
                List.of(new ColumnInfo("city", "city")));
        SelectStatement statement = (SelectStatement) MpjLambdaQueryConverter.INSTANCE.convert(
                new WrapperChain(
                        WrapperType.MPJ_LAMBDA_QUERY, "OrderEntity",
                        List.of(
                                call("selectAll", new WrapperArg.EntityRefArg(address), lit("a")),
                                call("like", new WrapperArg.AliasArg("not-a-column"), lit("x")),
                        )),
                table, null);

        assertEquals(
                "D294 的 selectAll 必须真的展开出 1 列（a.city），实际=" + statement.getSelectColumns(),
                1, statement.getSelectColumns().size());
        assertTrue(
                "D292 的 like 条件失败必须留痕，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("like")));
        assertFalse(
                "selectAll 已实现，不该出现在 unknownMethods，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("selectAll")));
    }

    // ------------------------------------------------------------------
    // 探针 3：D293 的 first 留痕 与 D290 的 fill 留痕 同链共存
    // ------------------------------------------------------------------
    @Test
    public void 合并态_first片段丢失与fill失败同链各自留痕() {
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(
                new WrapperChain(
                        WrapperType.MPJ_LAMBDA, "OrderEntity",
                        List.of(
                                // D293：first 实参是纯运行期片段（Placeholder 无 fragment）→ 整条丢 → 留痕
                                call("first", new WrapperArg.ValueArg(new SqlValue.Placeholder("sqlVar", null))),
                                // D290：fill 参数不足（只有 1 参）→ 解析失败 → 留痕
                                call("fill", col("station_id")),
                        )),
                table, null);

        assertNotNull("unknownMethods 不该是 null", statement.getUnknownMethods());
        assertTrue(
                "D293 的 first 丢失必须留痕（D299：标签形如 first(…)），实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("first(")));
        assertTrue(
                "D290 的 fill 失败必须留痕，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("fill")));
    }
}
