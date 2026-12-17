package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.ui.components.CopyExecutableSqlAction;
import cn.song.mybatisplus.visualizer.util.UiTextClipboard;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * D335 预览可读性最小补丁：展示层软折行纯函数 + 复制产物零影响的回归断言。
 *
 * <p>复制链取编辑器文档原文（{@code SqlPreviewPanel.copySql} /
 * {@code CopyExecutableSqlAction.assembleProduct}），{@link SqlReadability#softWrap}
 * 只产出展示文本；这里同时断言纯函数契约与端到端复制一致性。</p>
 */
public class SqlReadabilityTest extends BasePlatformTestCase {

    private final String longSelect = "SELECT id, user_name, email, created_at, updated_at "
            + "FROM t_user WHERE status = 1 AND deleted = 0 ORDER BY created_at DESC";

    public void test短SQL逐字不变() {
        String shortSql = "SELECT id FROM user WHERE id = 1";
        assertEquals(shortSql, SqlReadability.softWrap(shortSql, 96));
        assertEquals(shortSql, SqlReadability.softWrap(shortSql, shortSql.length()));
        assertEquals("", SqlReadability.softWrap("", 40));
        assertEquals(shortSql, SqlReadability.softWrap(shortSql, 0));
    }

    public void test长SELECT按子句折行并缩进() {
        String wrapped = SqlReadability.softWrap(longSelect, 40);
        assertNotEquals(longSelect, wrapped);
        assertTrue("FROM 应顶格折行，实际=" + wrapped, wrapped.contains("\n    FROM t_user"));
        assertTrue("WHERE 应顶格折行，实际=" + wrapped, wrapped.contains("\n    WHERE status = 1"));
        assertTrue("ORDER BY 应顶格折行，实际=" + wrapped, wrapped.contains("\n    ORDER BY created_at DESC"));
        String[] lines = wrapped.split("\n", -1);
        for (String line : lines) {
            assertTrue("每行须在宽度内，实际=" + wrapped, line.length() <= 40);
        }
        // 只插入换行 + 缩进，原 SQL 字符序列逐字保留
        assertEquals(longSelect, wrapped.replace("\n    ", ""));
    }

    public void test动态标签与占位符不被切断() {
        String tag = "<if test=\"name != null and name != ''\"> AND name = #{name} </if>";
        String sql = "SELECT id, user_name, email FROM t_user WHERE 1 = 1 " + tag + " AND ${column} > #{minId} ORDER BY id DESC";
        String wrapped = SqlReadability.softWrap(sql, 32);
        assertNotEquals(sql, wrapped);
        assertTrue("动态标签须整段保留，实际=" + wrapped, wrapped.contains(tag));
        assertTrue("${} 占位须整段保留，实际=" + wrapped, wrapped.contains("${column}"));
        assertTrue("#{} 占位须整段保留，实际=" + wrapped, wrapped.contains("#{minId}"));
        assertEquals(sql, wrapped.replace("\n    ", ""));
    }

    public void test复制产物不受展示折行影响() {
        String displayed = SqlReadability.softWrap(longSelect, 40);
        assertNotEquals(longSelect, displayed);
        // k2j 适配：assembleProduct 无默认实参——显式传零值实参集（与 master 单参调用等价）
        CopyExecutableSqlAction.Product product = CopyExecutableSqlAction.assembleProduct(
                longSelect, java.util.List.of(), cn.song.mybatisplus.visualizer.sql.RuntimeSlotValues.EMPTY,
                java.util.List.of(), java.util.Map.of(), false, null);
        assertEquals("复制产物须与原始 SQL 逐字一致", longSelect, product.text);
        assertFalse("复制产物不得含展示缩进", product.text.contains("\n    "));
        CopyExecutableSqlAction.Product again = CopyExecutableSqlAction.assembleProduct(
                longSelect, java.util.List.of(), cn.song.mybatisplus.visualizer.sql.RuntimeSlotValues.EMPTY,
                java.util.List.of(), java.util.Map.of(), false, null);
        assertEquals(product.text, again.text);
    }

    public void test展示折行后端到端复制仍逐字一致() {
        PluginSettings.State state = PluginSettings.getInstance().getState();
        boolean originalFormat = state.getFormatSql();
        state.setFormatSql(false);
        try {
            SqlPreviewPanel panel = new SqlPreviewPanel(null);
            Disposer.register(getTestRootDisposable(), panel);
            SqlPreviewPanelSqlViewKt.showSql(panel, longSelect);
            assertNotEquals("长 SQL 应有可读性展示文本", longSelect, SqlReadability.softWrap(longSelect, 40));
            com.intellij.openapi.editor.Editor editor = panel.editorForTest();
            assertNotNull(editor);
            assertEquals("折行不得写回文档", longSelect, editor.getDocument().getText());
            assertTrue("复制应成功", SqlPreviewPanelSqlViewKt.copySql(panel));
            assertEquals("剪贴板产物须与原文逐字一致", longSelect, UiTextClipboard.readText());
            SqlPreviewPanelSqlViewKt.clear(panel);
        } finally {
            state.setFormatSql(originalFormat);
        }
    }
}
