package cn.song.mybatisplus.visualizer.xml;

import java.util.List;
import java.util.Map;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

/**
 * L37（行为测试）：为「防粘词」补分隔时，判据必须是「**不补就拼成一个 token**」，
 * 不能取「两侧都无空白」——后者会把 `(`、`,`、`)` 与 `?` 之间也一起撑开。
 *
 * 被测行为＝{@link TrimSqlNode} 内 `FilteredDynamicContext.appendSql` 的分隔判定（真实渲染路径：
 * `XmlSqlRenderer.render` → `TrimSqlNode.apply` → 子节点逐段 append）。
 *
 * 判别力（两个方向都钉住，缺一条这条测试就退化成「看得见我造的形态」）：
 *  - 判据收得过宽（改回「两侧无空白即补」）⇒ 第 4/5/6 例（`IN (?,?)` 紧凑形态）变红；
 *  - 判据整个摘掉（不补）⇒ 第 1/2/3/7/9 例变红（拼出 `andand` / `1and` / `?and`）。
 *
 * 合成样本（{@link #bufferOf} 逐段喂字符串）只用来把判据的边界摆清；真实形态对照见
 * `真实形态_两轮foreach迭代的and不粘词`、`真实形态_IN列表保持紧凑`、`真实形态_绑定占位收尾后接and`。
 */
public class TrimSeparatorCriterionTest {

    private String render(SqlNode node, Map<String, Object> bindings) {
        return new XmlSqlRenderer().render(node, bindings).sql();
    }

    private String render(SqlNode node) {
        return render(node, Map.of());
    }

    /** 无 prefix/suffix 的 trim 壳：把 filtered 缓冲的拼接形态原样吐出来（只留 L37 这一条判据）。 */
    private SqlNode bufferOf(String... segments) {
        return new TrimSqlNode(
                new MixedSqlNode(java.util.Arrays.stream(segments).map(s -> (SqlNode) new StaticTextSqlNode(s)).toList()),
                null, null, null, null);
    }

    // ------------------------------------------------------------------
    // 该补：不补就拼成一个 token
    // ------------------------------------------------------------------

    @Test
    public void 补分隔_两段都是标识符会拼成一个词() {
        // 不补 ⇒ `andand x = 1`（L37 证据里的原始形态）
        assertEquals("and and x = 1", render(bufferOf("and", "and x = 1")));
    }

    @Test
    public void 补分隔_左收尾是右括号() {
        // 不补 ⇒ `(a = 1)and b = 2`
        assertEquals("(a = 1) and b = 2", render(bufferOf("(a = 1)", "and b = 2")));
    }

    @Test
    public void 补分隔_左收尾是绑定占位() {
        // 不补 ⇒ `?and`（比 `andand` 更隐蔽：真跑不了的错 SQL）
        assertEquals("? and x = 1", render(bufferOf("?", "and x = 1")));
    }

    // ------------------------------------------------------------------
    // 不该补：补了不改变语义，只会把既有渲染契约撑开
    // ------------------------------------------------------------------

    @Test
    public void 不补分隔_左括号后的占位符() {
        assertEquals("IN (?", render(bufferOf("IN (", "?")));
    }

    @Test
    public void 不补分隔_逗号两侧() {
        // 不补 ⇒ `IN ( ? , ? )` 是 R2 首版撑开的形态（CI 连红三轮）
        assertEquals("IN (?,?)", render(bufferOf("IN (?,", "?)")));
    }

    @Test
    public void 不补分隔_右起笔是标点() {
        // 左收尾是操作数，但右侧起笔是 `)` ⇒ 不会拼成一个词
        assertEquals("x = 1)", render(bufferOf("x = 1", ")")));
    }

    // ------------------------------------------------------------------
    // 真实形态对照（S2：合成样本之外必须有真实形态）
    // ------------------------------------------------------------------

    /** 真实形态：`<where>` + 两轮 `<foreach>` 迭代，每轮以 `and` 起笔 ⇒ 必须补成 `and id = ?`。 */
    @Test
    public void 真实形态_两轮foreach迭代的and不粘词() {
        ForeachSqlNode foreach = new ForeachSqlNode(
                new StaticTextSqlNode("and id = #{item}"),
                "ids",
                null,
                null,
                null,
                "item",
                "index",
                false);
        assertEquals(
                "WHERE  id = ? and id = ?",
                render(new WhereSqlNode(foreach), Map.of("ids", List.of(1, 2))));
    }

    /** 真实形态：`IN` + `<foreach open="(" separator="," close=")">` ⇒ `IN (?,?)` 保持紧凑。 */
    @Test
    public void 真实形态_IN列表保持紧凑() {
        TrimSqlNode node = new TrimSqlNode(
                new MixedSqlNode(List.of(
                        new StaticTextSqlNode("id IN "),
                        new ForeachSqlNode(
                                new StaticTextSqlNode("#{item}"),
                                "ids",
                                ",",
                                "(",
                                ")",
                                "item",
                                "index",
                                false))),
                null, null, null, null);
        assertEquals("id IN (?,?)", render(node, Map.of("ids", List.of(1, 2))));
    }

    /** 真实形态：`#{id}` 在缓冲里以 `}` 收尾（`#{}` → `?` 是最后一步替换）⇒ 后接 `and` 必须补。 */
    @Test
    public void 真实形态_绑定占位收尾后接and() {
        assertEquals("where id = ? and x = 1", render(bufferOf("where id = #{id}", "and x = 1")));
    }
}
