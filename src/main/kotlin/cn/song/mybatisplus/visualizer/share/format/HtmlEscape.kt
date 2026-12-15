package cn.song.mybatisplus.visualizer.share.format

/**
 * 共享 HTML 转义（SEC-03，T-SecurityRedTeamV2）。
 *
 * 报告类导出物（[HtmlReportFormatter] / [DiagnosticReportFormatter]）此前各自内联一份转义实现，
 * 语义还不一致——前者转 `'`，后者不转；[HtmlReportFormatter] 另有 `tableName` / `dialect` /
 * 参数来源三处直接插值（注入 `<script>` 即随导出的 HTML 在浏览器执行）。统一收到这里，
 * 五个 HTML 特殊字符全转，报告侧只认这一份口径。
 */
internal object HtmlEscape {

    /** 转义 `&` `<` `>` `"` `'`；其余字符原样输出。 */
    fun escape(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '&' -> append("&amp;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
