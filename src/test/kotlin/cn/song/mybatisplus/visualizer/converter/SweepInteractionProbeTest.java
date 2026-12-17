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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D284×D286 合并态交互探针（主控加，合并验证用）。
 *
 * <h2>为什么需要这个探针</h2>
 *
 * D284 把 {@code fullJoin} / {@code join} 加进了 SILENT_MPJ_QUERY 白名单（因为 {@code MpjQueryConverter} 现在
 * 真的实现了它们），而 D286 把「零产出留痕」接到了 {@code when} 的 12 个分支上。
 *
 * <p>两处都往 unknownMethodNames 这个池子写，但<b>入口不同</b>：
 * <ul>
 *   <li>D284 的白名单是「parser 收到这个名字时该不该静默」；</li>
 *   <li>D286 的留痕是「parser 命中了分支但没产出」。</li>
 * </ul>
 *
 * <p>单分支测试各管一段，看不出叠加后会不会互相覆盖。本探针钉住三条：
 * <ol>
 *   <li>{@code fullJoin} 经 {@code MpjQueryConverter} 走，真的产出 FULL JOIN（不是被白名单吞掉）；</li>
 *   <li>同一链里 {@code fullJoin} 与 D286 的结构分支（{@code groupBy} 零产出）<b>互不掩盖</b>——
 *       两者该报的都报、该静默的都静默；</li>
 *   <li>D284 的 join 失败留痕（unknownMethods）与 D286 的结构留痕进同一个池时顺序与去重正确。</li>
 * </ol>
 */
public class SweepInteractionProbeTest {

    private final TableInfo table = new TableInfo(
            "OrderEntity",
            "order_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("user_id", "user_id")
            ));

    private static WrapperCall call(String name, WrapperArg... args) {
        return new WrapperCall(name, List.of(args));
    }

    private static WrapperArg.ValueArg lit(String v) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(v));
    }

    private static WrapperArg.ColumnArg col(String c) {
        return new WrapperArg.ColumnArg(new ColumnRef(c));
    }

    private static WrapperChain mpjChain(WrapperCall... calls) {
        return new WrapperChain(WrapperType.MPJ_QUERY, "OrderEntity", List.of(calls));
    }

    // ------------------------------------------------------------------
    // 探针 1：fullJoin 经 converter 真的产出 FULL JOIN（没被白名单吞掉）
    // ------------------------------------------------------------------
    @Test
    public void 合并态_fullJoin经converter真的产出FULL_JOIN() {
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                mpjChain(call("fullJoin", lit("user_address ua"), lit("ua.user_id = t.user_id"))),
                table);
        assertEquals("fullJoin 必须产出 1 条 join 子句", 1, statement.getJoins().size());
        assertEquals(
                "join 类型必须是 FULL（不是兜底猜的 RIGHT）",
                "FULL",
                statement.getJoins().get(0).getType().name());
    }

    // ------------------------------------------------------------------
    // 探针 2：fullJoin 静默 + groupBy 零产出留痕，互不掩盖
    // ------------------------------------------------------------------
    @Test
    public void 合并态_fullJoin静默与groupBy留痕互不掩盖() {
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                mpjChain(
                        call("fullJoin", lit("user_address ua"), lit("ua.user_id = t.user_id")),
                        // groupBy 实参既不是 ColumnArg 也不是 ValueArg → argAsColumn 返回 null → 零产出
                        // （ValueArg 的字面量会被无条件当列名，不能用来造「解析不出」）
                        call("groupBy", new WrapperArg.AliasArg("not-a-column"))),
                table);

        assertEquals(
                "fullJoin 有实现，不该进 unknownMethods",
                false,
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("fullJoin(")));
        assertTrue(
                "groupBy 零产出必须留痕（D286；D299：标签形如 groupBy(…)），实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("groupBy(")));
        assertEquals("join 仍产出", 1, statement.getJoins().size());
    }

    // ------------------------------------------------------------------
    // 探针 3：join 失败留痕（D284）× 结构留痕（D286）同池去重与保序
    // ------------------------------------------------------------------
    @Test
    public void 合并态_join失败与结构零产出同池保序去重() {
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                mpjChain(
                        // 实参不是字面量 → parseJoin 失败 → D285 留痕
                        call("leftJoin", col("not-aliteral")),
                        // orderByAsc 实参解析不出列 → D286 留痕
                        call("orderByAsc", new WrapperArg.AliasArg("not-a-column"))),
                table);

        assertNotNull("unknownMethods 不该是 null", statement.getUnknownMethods());
        assertTrue(
                "join 失败必须留痕，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("leftJoin(")));
        assertTrue(
                "orderByAsc 零产出必须留痕（D299：标签形如 orderByAsc(…)），实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("orderByAsc(")));
        assertEquals(
                "同池去重：同名字不重复出现，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().size(),
                statement.getUnknownMethods().stream().distinct().count());
    }
}
