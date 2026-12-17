package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * D293：多次 {@code last()} 时取哪一条（{@code firstOrNull} → {@code lastOrNull}）。
 *
 * <h2>根因</h2>
 *
 * <p>MP 源码实证（mybatis-plus-core-3.5.17-sources.jar 的 AbstractWrapper.java:264-269）：
 *
 * <pre>{@code
 * public Children last(boolean condition, String lastSql) {
 *     if (condition) {
 *         this.lastSql.setStringValue(StringPool.SPACE + lastSql);
 *     }
 *     return typedThis;
 * }
 * }</pre>
 *
 * <p>{@code SharedString.setStringValue} 是覆盖语义——<b>多次 {@code last()} 只有最后一次生效</b>。
 *
 * <p>我方 {@code LambdaUpdateConverter} / {@code UpdateJoinConverter} 用 {@code firstOrNull { !it.text.startsWith("limit") }}
 * 取<b>第一条</b>非 limit 尾缀，恰好取反：链上两次 {@code last(...)} 时，预览渲染的是<b>用户实际不执行的那条</b>。
 *
 * <p>这不是「丢弃」（少渲染一条），是「产出错误内容」——面板上看着完全正常，比丢弃更难察觉。
 *
 * <h2>本类的两条判据</h2>
 *
 * <ol>
 *   <li>多次调用取<b>最后</b>一条（与 MP 覆盖语义一致）；</li>
 *   <li>只有一次调用时行为不变（回归护栏）。</li>
 * </ol>
 *
 * <h2>D297 起的混合链口径</h2>
 *
 * <p>{@code limit} 与非 {@code limit} 共用 MP 的同一个 lastSql 槽（单槽覆盖）：末条是 limit 形态 → 走 {@code limit}
 * 字段、{@code rawTail} 为 null；末条是非 limit → 进 {@code rawTail}。写族的 <b>LIMIT 形态末条仍不渲染</b>
 * （UpdateStatement 无 limit 字段，MySQL {@code UPDATE ... LIMIT n} 未建模）——已知残留，见计划册 §四。
 */
public class LastCallOverwriteSemanticsTest {

    private final TableInfo table = new TableInfo(
            "CouponEntity",
            "coupon",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("useTotal", "use_total")
            ));

    private static WrapperArg.ValueArg lit(String v) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(v));
    }

    private static WrapperArg.ColumnArg col(String c) {
        return new WrapperArg.ColumnArg(new ColumnRef(c));
    }

    private static WrapperCall lastCall(String text) {
        return new WrapperCall("last", List.of(lit(text)));
    }

    private static WrapperCall eqCall(String name, String v) {
        return new WrapperCall("eq", List.of(col(name), lit(v)));
    }

    private static WrapperCall setCall(String name, String v) {
        return new WrapperCall("set", List.of(col(name), lit(v)));
    }

    private static UpdateStatement convert(List<WrapperCall> calls) {
        return (UpdateStatement) LambdaUpdateConverter.INSTANCE.convert(
                new WrapperChain(WrapperType.LAMBDA_UPDATE, "CouponEntity", calls), table, null);
    }

    // ------------------------------------------------------------------
    // 判据 1：多次 last 取最后一条（MP 覆盖语义）
    // ------------------------------------------------------------------
    @Test
    public void D293_多次last取最后一条_与MP覆盖语义一致() {
        UpdateStatement statement = convert(List.of(
                setCall("useTotal", "1"),
                eqCall("id", "5"),
                lastCall("AND version_flag = 0"),
                lastCall("AND last_total - 1 >= 0")   // ← MP 只保留这条
        ));
        assertEquals(
                "多次 last() 只有最后一次生效（MP SharedString 覆盖语义），实际=" + statement.getRawTail(),
                "AND last_total - 1 >= 0",
                statement.getRawTail());
    }

    // ------------------------------------------------------------------
    // 判据 2：单次 last 行为不变（回归护栏）
    // ------------------------------------------------------------------
    @Test
    public void D293_单次last行为不变() {
        UpdateStatement statement = convert(
                List.of(setCall("useTotal", "1"), eqCall("id", "5"), lastCall("AND flag = 1")));
        assertEquals("单次 last 照原样透传", "AND flag = 1", statement.getRawTail());
    }

    // ------------------------------------------------------------------
    // 判据 3：没有 last 时 rawTail 为 null（防误赋）
    // ------------------------------------------------------------------
    @Test
    public void D293_无last时rawTail为空() {
        UpdateStatement statement = convert(List.of(setCall("useTotal", "1"), eqCall("id", "5")));
        assertNull("没有 last 调用时 rawTail 必须为 null", statement.getRawTail());
    }

    // ------------------------------------------------------------------
    // 判据 4：UpdateJoin 同款（同缺陷第二份实现，L117 要求同源）
    // ------------------------------------------------------------------
    @Test
    public void D293_UpdateJoin同样取最后一条() {
        UpdateStatement statement = (UpdateStatement) UpdateJoinConverter.INSTANCE.convert(
                new WrapperChain(
                        WrapperType.UPDATE_JOIN, "CouponEntity",
                        List.of(
                                setCall("useTotal", "1"),
                                eqCall("id", "5"),
                                lastCall("AND a = 1"),
                                lastCall("AND b = 2")   // ← MP 只保留这条
                        )),
                table, null);
        assertEquals(
                "联表 UPDATE 的多次 last 同样只有最后一次生效，实际=" + statement.getRawTail(),
                "AND b = 2",
                statement.getRawTail());
    }

    // ------------------------------------------------------------------
    // 判据 5（D297）：混合链——limit 与非 limit 共用 MP 的同一个 lastSql 槽
    // ------------------------------------------------------------------
    @Test
    public void D297_末条为limit形态_不渲染被覆盖的非limit尾缀() {
        UpdateStatement statement = convert(List.of(
                setCall("useTotal", "1"),
                eqCall("id", "5"),
                lastCall("AND flag = 1"),   // ← MP 被覆盖掉，不执行
                lastCall("limit 10")));
        assertNull(
                "末条是 limit 形态：被覆盖的非 limit 那条不得渲染（MP 只保留最后一条），实际=" + statement.getRawTail(),
                statement.getRawTail());
    }

    @Test
    public void D297_前导空白的LIMIT同样按limit判() {
        // L117 判据同源：rawTailFragment 与 QueryWrapperParser.isLimitPrefixed 都走 isLimitTail（trimStart）
        UpdateStatement statement = convert(
                List.of(setCall("useTotal", "1"), eqCall("id", "5"), lastCall("  LIMIT 10")));
        assertNull("`  LIMIT 10` 是 LIMIT 语义位，不得当尾缀渲染", statement.getRawTail());
    }
}
