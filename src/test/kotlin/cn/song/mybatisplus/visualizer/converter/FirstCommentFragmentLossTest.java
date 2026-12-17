package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D293 补充：{@code first} / {@code comment} 的 {@code ?.let {}} 无 else —— 纯运行期片段时整条静默丢失。
 *
 * <h2>根因</h2>
 *
 * {@code QueryWrapperParser} 的 {@code when} 里：
 *
 * <pre>{@code
 * "first" -> call.args.firstOrNull().asSqlFragment()?.let {
 *     rawFirst = it.text
 *     rawFirstParams = it.params
 * }
 * "comment" -> comment = call.args.firstOrNull().asSqlFragment()?.text
 * }</pre>
 *
 * {@code asSqlFragment()}（WrapperConverter 114-121 行）对「实参是 {@code SqlValue.Placeholder} 且
 * {@code fragment == null}」（纯运行期片段，如 {@code first(hintVar)} 的变量）返回 null → {@code let} 块不执行 →
 * {@code first} / {@code comment} 整条丢失，且<b>不经过任何留痕通道</b>（分支被命中了，所以也不进 unknownMethods）。
 *
 * <p>这与 D286 修的「赋值函数返回空集合」不同形：这里连赋值都没发生，不是「返回空」而是「没返回」。
 * 上一册 §9.3 已登记此条并交主控裁决，本册接手。
 *
 * <h2>行为约定（本类钉住）</h2>
 *
 * <ul>
 *   <li>{@code first} 丢失 → <b>留痕</b>（SQL 最前片段丢了，如 hint 或分页前缀，后果明确）</li>
 *   <li>{@code comment} 丢失 → <b>不留痕</b>（注释丢失无害，留痕会变成噪音红字）；但结构上也不该靠 {@code let} 隐式跳过</li>
 * </ul>
 */
public class FirstCommentFragmentLossTest {

    private final TableInfo table = new TableInfo(
            "UserEntity",
            "user_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("status", "status")
            ));

    private static WrapperArg.ValueArg lit(String v) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(v));
    }

    /** 纯运行期片段：Placeholder 且 fragment 为 null（PSI 层的 {@code first(sqlVar)}）。 */
    private static WrapperArg.ValueArg runtimeFragmentArg() {
        return new WrapperArg.ValueArg(new SqlValue.Placeholder("sqlVar", null));
    }

    private static WrapperChain chain(List<WrapperCall> calls) {
        return new WrapperChain(WrapperType.LAMBDA_QUERY, "UserEntity", calls);
    }

    private SelectStatement parse(List<WrapperCall> calls) {
        return (SelectStatement) new QueryWrapperParser(table).parse(chain(calls));
    }

    // ------------------------------------------------------------------
    // 判据 1：first 纯运行期片段丢失必须留痕
    // ------------------------------------------------------------------
    @Test
    public void D293_first纯运行期片段丢失必须留痕() {
        SelectStatement statement = parse(List.of(new WrapperCall("first", List.of(runtimeFragmentArg()))));
        assertNull("片段不可静态还原，rawFirst 应为 null", statement.getRawFirst());
        assertTrue(
                "first 整条丢失必须留痕（D299：标签形如 first(…)），实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("first(")));
    }

    // ------------------------------------------------------------------
    // 判据 2：first 字面量正常透传（回归护栏）
    // ------------------------------------------------------------------
    @Test
    public void D293_first字面量正常透传() {
        SelectStatement statement = parse(List.of(new WrapperCall("first", List.of(lit("/*+ INDEX(t idx) */")))));
        assertEquals("字面量片段应原样透传", "/*+ INDEX(t idx) */", statement.getRawFirst());
        assertTrue("正常透传不该留痕", statement.getUnknownMethods().isEmpty());
    }

    // ------------------------------------------------------------------
    // 判据 3：comment 纯运行期片段丢失<b>不</b>留痕（注释丢失无害，避免噪音）
    // ------------------------------------------------------------------
    @Test
    public void D293_comment纯运行期片段丢失不留痕() {
        SelectStatement statement = parse(List.of(new WrapperCall("comment", List.of(runtimeFragmentArg()))));
        assertNull("片段不可静态还原，comment 应为 null", statement.getComment());
        assertTrue(
                "comment 丢失不报红字（注释无害，留痕会变噪音），实际=" + statement.getUnknownMethods(),
                // D299：标签形如 `comment(…)`；按前缀判，避免精确串在新粒度下变成空绿
                statement.getUnknownMethods().stream().noneMatch(it -> it.startsWith("comment")));
    }

    // ------------------------------------------------------------------
    // 判据 4：comment 字面量正常透传（回归护栏）
    // ------------------------------------------------------------------
    @Test
    public void D293_comment字面量正常透传() {
        SelectStatement statement = parse(List.of(new WrapperCall("comment", List.of(lit("/* audit */")))));
        assertEquals("字面量注释应原样透传", "/* audit */", statement.getComment());
    }
}
