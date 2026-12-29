// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/share/format/HtmlEscape.kt
package cn.song.mybatisplus.visualizer.share.format;

/**
 * 共享 HTML 转义（SEC-03，T-SecurityRedTeamV2）。
 *
 * <p>报告类导出物（{@link HtmlReportFormatter} / {@link DiagnosticReportFormatter}）此前各自内联一份
 * 转义实现，语义还不一致——前者转 {@code '}，后者不转；{@link HtmlReportFormatter} 另有
 * {@code tableName} / {@code dialect} / 参数来源三处直接插值（注入 {@code <script>} 即随导出的 HTML
 * 在浏览器执行）。统一收到这里，五个 HTML 特殊字符全转，报告侧只认这一份口径。</p>
 *
 * <p>移植注记：master {@code internal object} 按本仓惯例落为 final class + 全静态成员
 * （internal 升 public）。</p>
 */
public final class HtmlEscape {

    private HtmlEscape() {
    }

    /** 转义 {@code &} {@code <} {@code >} {@code "} {@code '}；其余字符原样输出。 */
    public static String escape(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(ch);
            }
        }
        return sb.toString();
    }
}
