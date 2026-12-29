// T-SyncK2JMaster183 自 master ui/inject/SqlMapperCommenter.kt 移植
package cn.song.mybatisplus.visualizer.ui.inject;

import com.intellij.lang.Commenter;
import org.jetbrains.annotations.Nullable;

/**
 * T-MpSqlMapperCommenter：注入片段（{@link SqlMapperLanguage} = {@code MpSqlMapper}）的行注释器。
 *
 * <h2>为什么必须有它（263 真机对照实验 + 字节码实锤）</h2>
 *
 * <p>症状：263 日常 IDE 里，mapper XML {@code <select>} 体内 SQL 行 Ctrl+/ <b>无任何变化</b>（状态栏显示
 * 「注入的 MpSqlMapper 文件」）；同一位置在插件关闭（对照组）时插出 {@code <!--SELECT-->}，非注入区的
 * XML 注释行 Ctrl+/ 也正常——所以不是按键链路，是注入片段路径。</p>
 *
 * <p>平台链路（263 {@code intellij.platform.lang.impl.jar} 的
 * {@code com.intellij.codeInsight.generation.CommentByLineCommentHandler} 实读）：
 * <ol>
 *   <li>{@code invoke} 先判 {@code InjectedLanguageManager.getInjectionHost(file)} 非空 <b>且</b>
 *       {@code shouldCommentInHostFile(file, host)} 为 true 才换到宿主文件、走宿主层注释器（XML 的
 *       {@code <!-- -->}）。该判据是「注入文件带 {@code INJECTION_FORBIDS_LINE_COMMENTS} userData，或宿主文本
 *       以 {@code "} / {@code '} / {@code /} <b>开头</b>」。我方语句文本宿主是 {@code XmlText}（见
 *       {@link SqlMapperInjector}），文本以空白 / {@code SELECT} 开头 → 判定 false → <b>留在注入文件里继续</b>。
 *       （OGNL 属性宿主是 {@code XmlAttributeValue}，文本以 {@code "} 开头 → 判定 true → 走宿主层，
 *       不受本类影响。）</li>
 *   <li>留在注入文件 → {@code findCommenter(editor, injectedFile, offset)}：注入文件没有
 *       {@code AbstractFileType} → 落到 {@code CommentByBlockCommentHandler.getCommenter(...)} →
 *       {@code LanguageCommenters.INSTANCE.forLanguage(language)}，即查 <b>{@code lang.commenter} EP</b>。</li>
 *   <li>修复前 {@code plugin.xml} 对 {@code MpSqlMapper} 只注册了 {@code lang.syntaxHighlighterFactory} /
 *       {@code spellchecker.support} / {@code completion.contributor}，<b>没有 {@code lang.commenter}</b> →
 *       {@code forLanguage} 返回 null → 动作<b>静默无操作</b>（不报错、不留痕，所以一直没被发现）。</li>
 * </ol>
 *
 * <p>旁证：243 的 {@code app-client.jar} 有同一 {@code shouldCommentInHostFile} 判定 → 不是 263 独有。</p>
 *
 * <h2>为什么只注册 {@code MpSqlMapper}、不碰 MySQL（{@code SQL}）语言</h2>
 *
 * <p>{@code util/EditorCommentShortcuts} 的「不触语言级 {@code lang.commenter} EP」是<b>针对 MySQL 语言</b>
 * 写的：预览编辑器被强制映射到 MySQL 方言，平台注释动作拿到平台自带的 {@code MysqlCommenter}（行前缀
 * {@code # }），于是 PG 执行报 42601；给 {@code SQL} 语言注册 commenter 会波及用户真实的 MySQL 控制台 /
 * 文件。本类是<b>另一回事</b>：作用面只限本插件自研的注入语言 {@code MpSqlMapper}（一个只有本插件注入器
 * 会产出的语言，用户永远不会拿它直接打开文件），与预览/控制台的 MySQL 链路互不相交。两条路径互不覆盖：
 * 预览与控制台仍走 {@code EditorCommentShortcuts} 的动作层接管，注入片段走本 commenter。</p>
 *
 * <h2>行前缀为什么是 {@code "-- "}（带尾空格）而不是 {@code "--"}</h2>
 *
 * <p>按平台 {@code CommentByLineCommentHandler} 的 {@code doCommentLine} / {@code uncommentLine} 语义
 * （243 与 263 两版 {@code javap -c} 读数一致）：
 * <ul>
 *   <li>注释：{@code doCommentLine} 取 {@code getLineCommentPrefix()}，<b>仅当</b>
 *       {@code Block.addLineSpace}（= 语言 {@code CommentStyleSettings.isLineCommentFollowedWithSpace()}）为 true
 *       时才在末尾补一个空格。{@code addLineSpace} 来自
 *       {@code CodeStyle.getLanguageSettings(file, language).isLineCommentFollowedWithSpace()}；本插件没有为
 *       {@code MpSqlMapper} 注册任何 {@code codeStyleSettingsProvider} → 平台回落到默认
 *       {@code CommonCodeStyleSettings}（构造器 {@code LINE_COMMENT_ADD_SPACE = false}，字节码偏移 39/40
 *       实读）→ <b>平台不会替我们补空格</b>。所以尾空格必须写在返回值里，否则插出来是 {@code --SELECT}。</li>
 *   <li>反注释：{@code doUncommentLine} 先做同样的 {@code addLineSpace} 拼接，再 {@code CharArrayUtil.regionMatches}
 *       整串匹配 {@code getLineCommentPrefix()}，命中即按该串长度删除。返回 {@code "-- "} 时插入与剥除严格
 *       互逆（插 {@code "-- "} → 剥 {@code "-- "}），且与 {@code EditorCommentShortcuts} 的预览行注释口径
 *       （补 {@code "-- "}、剥前缀后恰好一个空格）一致，两个编辑面上的手感统一。</li>
 * </ul>
 *
 * <p>块注释前缀取「斜杠星号」/ 后缀取「星号斜杠」，<b>都不带空格</b>（默认
 * {@code BLOCK_COMMENT_ADD_SPACE = false}，与上面同理）；{@code getCommentedBlockCommentPrefix/Suffix}
 * 返回 null——平台语义是「无嵌套块注释写法」，SQL 的块注释本就不嵌套，返回 null 让 Ctrl+Shift+/ 按
 * 「加/去」两态处理（与平台 {@code SqlCommenter} 的块注释语义一致）。</p>
 *
 * <p>master 的 {@code class SqlMapperCommenter} + {@code companion object} 常量的 Java 承载
 * （companion 常量提升为 {@code static final}）。</p>
 */
public class SqlMapperCommenter implements Commenter {

    /** 行注释前缀（尾空格见类 KDoc：本语言 {@code addLineSpace} 默认 false，平台不补空格）。 */
    public static final String LINE_PREFIX = "-- ";

    /** 块注释起始（默认 {@code addBlockSpace = false}，不带空格）。 */
    public static final String BLOCK_PREFIX = "/*";

    /** 块注释结束。 */
    public static final String BLOCK_SUFFIX = "*/";

    @Override
    public String getLineCommentPrefix() {
        return LINE_PREFIX;
    }

    @Override
    public String getBlockCommentPrefix() {
        return BLOCK_PREFIX;
    }

    @Override
    public String getBlockCommentSuffix() {
        return BLOCK_SUFFIX;
    }

    @Override
    @Nullable
    public String getCommentedBlockCommentPrefix() {
        return null;
    }

    @Override
    @Nullable
    public String getCommentedBlockCommentSuffix() {
        return null;
    }
}
