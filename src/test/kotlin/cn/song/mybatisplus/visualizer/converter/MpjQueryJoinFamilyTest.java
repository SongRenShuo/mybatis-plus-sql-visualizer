package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.JoinType;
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
 * D284 + D285：字符串版 MPJ（{@link MpjQueryConverter}）的 JOIN 能力面与失败留痕。
 *
 * <p>两个独立缺口：
 * <ol>
 *   <li>JOIN_METHODS 只有 left/inner/right，{@code fullJoin} 与自定义关键字 {@code join} 落进 restCalls →
 *       SQL 里根本没有该 JOIN；而 {@code parseJoin} 的 {@code when} 兜底是 {@code JoinType.RIGHT}，若只补集合不补分支，
 *       会静默渲染成 <b>RIGHT JOIN</b>（语义错且不报错，比缺 JOIN 更糟）；</li>
 *   <li>{@code joinCalls.mapNotNull { parseJoin(it) }} 把解析失败的直接过滤掉——JOIN 消失且无痕迹。
 *       少一个 JOIN 等于笛卡尔积，比少一条 WHERE 更危险。</li>
 * </ol>
 *
 * <p>用例全部走纯逻辑路径（无 PSI），与 {@code UpdateDeleteMpjConverterTest} 同风格。
 */
public class MpjQueryJoinFamilyTest {

    private final TableInfo table = new TableInfo(
            "OrderEntity",
            "order_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("userId", "user_id")
            ));

    private static WrapperArg.ValueArg lit(String text) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(text));
    }

    private static WrapperChain chain(WrapperCall... calls) {
        return new WrapperChain(WrapperType.MPJ_QUERY, "OrderEntity", List.of(calls));
    }

    private String sql(WrapperCall... calls) {
        return SqlGenerator.generate(MpjQueryConverter.INSTANCE.convert(chain(calls), table));
    }

    // ------------------------------------------------------------------
    // D284 缺口 1：fullJoin / 自定义关键字 join 缺失
    // ------------------------------------------------------------------

    @Test
    public void fullJoin渲染FULL_JOIN而不是RIGHT_JOIN() {
        // 表名 + 别名 + 独立 ON 字符串（与既有两参 leftJoin 同形）
        String generated = sql(new WrapperCall("fullJoin", List.of(lit("user_address ua"), lit("ua.user_id = t.id"))));
        int fromIdx = generated.indexOf("FROM order_entity t");
        assertTrue("应含 FROM order_entity t：" + generated, fromIdx >= 0);
        assertEquals(
                "FULL JOIN user_address ua ON ua.user_id = t.id",
                generated.substring(fromIdx + "FROM order_entity t".length()).trim());
        assertTrue("不得渲染成 RIGHT JOIN：" + generated, !generated.contains("RIGHT JOIN"));
    }

    @Test
    public void fullJoin内联ON原样透传() {
        // MPJQueryWrapper 官方签名：leftJoin(String joinSql[, Object... args])——ON 写在同一个字符串里。
        // 这才是真实用法；旧实现 split 后只取前两段，ON 整段静默丢失（退化成笛卡尔积）。
        String generated = sql(new WrapperCall("fullJoin", List.of(lit("user_address ua on ua.user_id = t.id"))));
        assertTrue(
                "内联 ON 必须原样保留：" + generated,
                generated.contains("FULL JOIN user_address ua on ua.user_id = t.id"));
        assertTrue("不得渲染成 RIGHT JOIN：" + generated, !generated.contains("RIGHT JOIN"));
    }

    @Test
    public void join自定义关键字按关键字渲染() {
        String generated = sql(new WrapperCall("join",
                List.of(lit("CROSS JOIN"), lit("true"), lit("rel t2 on t2.order_id = t.id"))));
        assertTrue("自定义关键字必须原样成为连接词：" + generated,
                generated.contains("CROSS JOIN rel t2 on t2.order_id = t.id"));
    }

    @Test
    public void join自定义关键字带绑定参数() {
        // join(keyWord, cond, "sql {0}", args)：{0} 替换为实参原文
        String generated = sql(new WrapperCall("join",
                List.of(lit("LEFT JOIN"), lit("true"), lit("rel t2 on t2.order_id = {0}"), lit("1001"))));
        assertTrue("绑定参数 {0} 应被替换：" + generated,
                generated.contains("LEFT JOIN rel t2 on t2.order_id = 1001"));
    }

    @Test
    public void rightJoin仍是RIGHT_JOIN() {
        // else 兜底从 RIGHT 改成 null 不得把 rightJoin 一起丢掉
        String generated = sql(new WrapperCall("rightJoin", List.of(lit("user_address ua"), lit("ua.user_id = t.id"))));
        assertTrue("rightJoin 仍须渲染 RIGHT JOIN：" + generated,
                generated.contains("RIGHT JOIN user_address ua"));
    }

    // ------------------------------------------------------------------
    // D285 缺口 2：解析失败 → JOIN 静默消失
    // ------------------------------------------------------------------

    @Test
    public void 不可解析的join必须留痕() {
        // 实参不是字面量（运行期变量，无静态片段）→ 无法还原，JOIN 必然缺失
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                chain(new WrapperCall("leftJoin", List.of(new WrapperArg.ValueArg(new SqlValue.Placeholder("joinSql"))))),
                table);
        assertTrue("无法解析的 JOIN 不得产出半截子句", statement.getJoins().isEmpty());
        assertEquals(
                "JOIN 静默消失必须进 unknownMethods（带实参原文便于定位）",
                List.of("leftJoin(joinSql)"),
                statement.getUnknownMethods());
    }

    @Test
    public void 可解析的join不留痕() {
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                chain(new WrapperCall("leftJoin", List.of(lit("user_address ua"), lit("ua.user_id = t.id")))),
                table);
        assertEquals(1, statement.getJoins().size());
        assertEquals(List.of(), statement.getUnknownMethods());
    }

    @Test
    public void join缺参时留痕且不产出子句() {
        // join(keyword) 只有关键字、没有 SQL 片段 → 无法还原
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                chain(new WrapperCall("join", List.of(lit("CROSS JOIN")))),
                table);
        assertTrue(statement.getJoins().isEmpty());
        assertEquals(List.of("join(CROSS JOIN)"), statement.getUnknownMethods());
    }

    // ------------------------------------------------------------------
    // 不误伤：既有三参（表名 + ON）形态保持原样
    // ------------------------------------------------------------------

    @Test
    public void 既有两参leftJoin形态保持() {
        String generated = sql(new WrapperCall("leftJoin", List.of(lit("user_address ua"), lit("ua.user_id = t.id"))));
        assertTrue(generated.contains("LEFT JOIN user_address ua ON ua.user_id = t.id"));
    }

    @Test
    public void 纯表名join不丢ON以外的别名() {
        // 单 token：别名回落表名（既有口径），ON 字符串照旧生效
        String generated = sql(new WrapperCall("innerJoin",
                List.of(lit("user_address"), lit("user_address.user_id = t.id"))));
        assertTrue(generated.contains("INNER JOIN user_address user_address ON user_address.user_id = t.id"));
    }

    @Test
    public void 无可解析join时joins为空且无痕() {
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(chain(), table);
        assertTrue(statement.getJoins().isEmpty());
        assertEquals(List.of(), statement.getUnknownMethods());
    }

    @Test
    public void fullJoin类型为FULL() {
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                chain(new WrapperCall("fullJoin", List.of(lit("user_address ua"), lit("ua.user_id = t.id")))),
                table);
        assertEquals(JoinType.FULL, statement.getJoins().get(0).getType());
    }

    // ------------------------------------------------------------------
    // 不误伤：布尔条件前缀为 false 的 join 是正确空语义（不得报红字）
    // ------------------------------------------------------------------

    @Test
    public void 条件前缀false的join不留痕() {
        // leftJoin(false, "...") 在 MPJ 里整条跳过——预览没有它是对的，报出来就是假告警
        SelectStatement statement = (SelectStatement) MpjQueryConverter.INSTANCE.convert(
                chain(new WrapperCall("leftJoin",
                        List.of(lit("false"), lit("user_address ua"), lit("ua.user_id = t.id")))),
                table);
        assertTrue("条件关闭的 join 不产出子句", statement.getJoins().isEmpty());
        assertEquals("条件关闭是正确空语义，不得报红字", List.of(), statement.getUnknownMethods());
    }
}
