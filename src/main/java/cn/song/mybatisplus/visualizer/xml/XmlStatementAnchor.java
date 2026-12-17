// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/xml/XmlMapperParser.kt 移植（XmlMapperParser.kt 内并列顶层声明）
package cn.song.mybatisplus.visualizer.xml;

/**
 * 语句锚点（T-PreviewDatabaseIdAnchored / A5 任务 B）：把「用户<b>选中的是哪一个 tag</b>」带进
 * ui 层 XmlPreviewService.preview 这条纯文本链。
 *
 * <p>背景（真缺陷）：此前 gutter / 动作只把 {@code id}（字符串）传下去，XmlPreviewService 再
 * 「按 id 取首条」——同 {@code id} 的多方言变体（{@code <select id="x">} +
 * {@code <select id="x" databaseId="mysql">}）因此永远渲染文档序第一条（默认版），用户选了
 * {@code [mysql]} 也看不到变体正文。</p>
 *
 * <p>判据取 {@code id + databaseId} 而非行号：行号在纯文本链（XmlMapperParser 走 DOM，无 offset）
 * 取不到；而同 {@code id} 的方言变体在 MyBatis 里本就由 {@code databaseId} 唯一区分，
 * {@code databaseId == null} 即「默认版」，足够精确定位（同 id 同 databaseId 的非法配置按文档序首条处理）。</p>
 */
public record XmlStatementAnchor(String id, String databaseId) {
}
