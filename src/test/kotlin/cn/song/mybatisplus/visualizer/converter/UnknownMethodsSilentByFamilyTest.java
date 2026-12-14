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
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D278 缺口 D：静默白名单必须按 {@code WrapperType} 家族分区，不能按方法名全局共享。
 *
 * <p>根因：{@code SILENT_METHOD_NAMES} 是单个全局集合，含 {@code fullJoin} / {@code union} / {@code fill} / {@code from} / {@code around}
 * 这类只有 MPJ lambda 族有渲染实现的名字。它们落到<b>没有实现</b>的家族时命中白名单 → 不报警，
 * 而 JOIN / UNION 真的从 SQL 里消失了。
 *
 * <p>⚠ 关键前提 V4 实测：{@code fullJoin} 在 {@code MpjLambdaConverter} / {@code MpjJoinSupport}（联表写族）里<b>确有</b>
 * 渲染实现，但字符串版 MpjQueryConverter.JOIN_METHODS 只有三个 —— 因此分区必须细到
 * 「每个 WrapperType」，家族级（isMpjFamily）判定修不掉 {@code MPJQueryWrapper.fullJoin} 这个头号案例。
 *
 * <p>⚠ <b>D284 更新了本条前提</b>：字符串版 {@code MpjQueryConverter} 现在<b>也有</b> {@code fullJoin} / {@code join} 渲染实现
 * （JoinType.FULL + 自定义关键字），所以字符串版的 {@code fullJoin} 不再「必须报出」——它已归入
 * 「该家族确有实现」的一侧。白名单的<b>分区结构</b>依然必须保留（{@code union} / {@code fill} / {@code from} / {@code around}
 * 仍只有 lambda 侧有实现），据此下面的用例改成断言「{@code union} 仍报出」。
 *
 * <p>字符串版 join <b>解析失败</b>的留痕由 converter 自己负责（D285，见 MpjQueryJoinFamilyTest），
 * 与本白名单是两条独立通道：白名单管「名字认不认识」，converter 管「认得了但还原不出来」。
 */
public class UnknownMethodsSilentByFamilyTest {

    private final TableInfo table = new TableInfo(
            "OrderEntity",
            "order_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("status", "status")
            ));

    private static WrapperCall eqCall(String column, String value) {
        return new WrapperCall("eq", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(new SqlValue.Literal(value))));
    }

    private static WrapperCall call(String name) {
        return new WrapperCall(name, List.of(new WrapperArg.ValueArg(new SqlValue.Literal("x"))));
    }

    private SelectStatement parse(WrapperType type, WrapperCall... calls) {
        return new QueryWrapperParser(table).parse(new WrapperChain(type, "OrderEntity", List.of(calls)));
    }

    // ------------------------------------------------------------------
    // 头号案例：字符串版 MPJ 里**没有实现**的方法必须报出来
    // ------------------------------------------------------------------

    @Test
    public void 缺口D_字符串版MPJ的union必须报出() {
        // D284 后 fullJoin 已有字符串版实现（不再报），但 union 仍然没有——它才是这条分区的守点。
        SelectStatement statement = parse(WrapperType.MPJ_QUERY, eqCall("id", "1"), call("union"));
        assertEquals(List.of("union(x)"), statement.getUnknownMethods());
    }

    @Test
    public void 缺口D_字符串版MPJ的fill与from与around必须报出() {
        SelectStatement statement = parse(
                WrapperType.MPJ_QUERY,
                eqCall("id", "1"),
                call("fill"), call("from"), call("around"));
        assertEquals(List.of("fill(x)", "from(x)", "around(x)"), statement.getUnknownMethods());
    }

    /** 字符串版 MPJ 真正处理过的五个 join 仍静默（不得把正常预览变告警）。 */
    @Test
    public void 缺口D_字符串版MPJ的五个join仍静默() {
        SelectStatement statement = parse(
                WrapperType.MPJ_QUERY,
                call("leftJoin"), call("innerJoin"), call("rightJoin"), call("fullJoin"), call("join"),
                eqCall("id", "1"));
        assertEquals(
                "D284 后字符串版五个 join 名都有渲染实现，报出来就是误报",
                List.of(),
                statement.getUnknownMethods());
    }

    // ------------------------------------------------------------------
    // MPJ lambda 族：fullJoin 确有渲染实现 → 仍静默（不得误报）
    // ------------------------------------------------------------------

    @Test
    public void 缺口D_MPJlambda族的fullJoin仍静默() {
        SelectStatement statement = parse(WrapperType.MPJ_LAMBDA, call("fullJoin"), eqCall("id", "1"));
        assertEquals(
                "MpjLambdaConverter 有 fullJoin→JoinType.FULL 实现，报出来就是误报",
                List.of(),
                statement.getUnknownMethods());
    }

    @Test
    public void 缺口D_MPJ联表写族的fullJoin仍静默() {
        assertEquals(List.of(), parse(WrapperType.UPDATE_JOIN, call("fullJoin")).getUnknownMethods());
        assertEquals(List.of(), parse(WrapperType.DELETE_JOIN, call("fullJoin")).getUnknownMethods());
    }

    @Test
    public void 缺口D_DeleteJoin的deleteAll仍静默() {
        assertEquals(List.of(), parse(WrapperType.DELETE_JOIN, call("deleteAll")).getUnknownMethods());
    }

    // ------------------------------------------------------------------
    // 非 MPJ 家族：收到 MPJ 专属名字必须报出（MPJ 专属豁免不跨家族）
    // ------------------------------------------------------------------

    @Test
    public void 缺口D_普通LambdaQuery收到leftJoin必须报出() {
        SelectStatement statement = parse(WrapperType.LAMBDA_QUERY, eqCall("id", "1"), call("leftJoin"));
        assertEquals(
                "LambdaQueryWrapper 没有 join 语义，leftJoin 从这里消失必须可见（D299：带实参摘要）",
                List.of("leftJoin(x)"),
                statement.getUnknownMethods());
    }

    @Test
    public void 缺口D_普通LambdaQuery收到union必须报出() {
        assertEquals(List.of("union(x)"), parse(WrapperType.LAMBDA_QUERY, call("union")).getUnknownMethods());
    }

    // ------------------------------------------------------------------
    // 全族通用静默项不得因分区而失效
    // ------------------------------------------------------------------

    @Test
    public void 缺口D_全族通用静默项在非MPJ家族仍静默() {
        SelectStatement statement = parse(
                WrapperType.LAMBDA_QUERY,
                call("lambda"), call("stringQuery"), call("set"), eqCall("id", "1"));
        assertEquals(
                "lambda/stringQuery/set 是全族通用的静默项（类型互转 / SET 来源）",
                List.of(),
                statement.getUnknownMethods());
    }

    @Test
    public void 缺口D_逻辑删除控制方法在任何家族都静默() {
        SelectStatement statement = parse(
                WrapperType.MPJ_LAMBDA,
                call("disableLogicDel"), call("logicDelToWhere"), eqCall("id", "1"));
        assertEquals(
                "逻辑删除控制方法语义已知，任何家族都不该被报成「无法解析」",
                List.of(),
                statement.getUnknownMethods());
        SelectStatement inLambda = parse(WrapperType.LAMBDA_QUERY, call("disableLogicDel"), eqCall("id", "1"));
        assertEquals(List.of(), inLambda.getUnknownMethods());
    }

    /**
     * MP 3.5.x 的三个纯开关：{@code checkSqlInjection}（运行期的注入校验）、{@code enableAutoMapping} / {@code disableAutoMapping}
     * （3.5.18 起，只影响结果集自动映射）。它们不产出任何 SQL 片段，不属于「条件没进 SQL」，任何家族都不该报。
     * 真实 PSI 形态的端到端用例见 {@code WrapperPureSwitchChainPsiTest}。
     */
    @Test
    public void 纯开关方法在任何家族都静默() {
        for (WrapperType type : List.of(
                WrapperType.LAMBDA_QUERY, WrapperType.MPJ_LAMBDA, WrapperType.MPJ_QUERY, WrapperType.MPJ_LAMBDA_QUERY,
                WrapperType.LAMBDA_UPDATE, WrapperType.LAMBDA_DELETE, WrapperType.QUERY, WrapperType.UPDATE,
                WrapperType.UPDATE_JOIN, WrapperType.DELETE_JOIN)) {
            for (String name : List.of("checkSqlInjection", "enableAutoMapping", "disableAutoMapping")) {
                SelectStatement statement = parse(type, eqCall("id", "1"), new WrapperCall(name, List.of()));
                assertEquals(
                        type + " 下 " + name + " 是不产出 SQL 片段的纯开关，报出来就是误报",
                        List.of(),
                        statement.getUnknownMethods());
            }
        }
    }

    /** 业务未知方法在任何家族都要报（分区不得把 else 分支收窄成「只报 MPJ」）。 */
    @Test
    public void 缺口D_业务未知方法在任何家族都报出() {
        for (WrapperType type : List.of(
                WrapperType.LAMBDA_QUERY, WrapperType.MPJ_LAMBDA, WrapperType.MPJ_QUERY,
                WrapperType.MPJ_LAMBDA_QUERY, WrapperType.LAMBDA_UPDATE, WrapperType.LAMBDA_DELETE,
                WrapperType.UPDATE_JOIN, WrapperType.DELETE_JOIN)) {
            SelectStatement statement = parse(type, eqCall("id", "1"), call("statusEq"));
            assertTrue(
                    type + " 下 statusEq 必须报出（D299：标签形如 statusEq(x)），实际=" + statement.getUnknownMethods(),
                    statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("statusEq(")));
        }
    }
}
