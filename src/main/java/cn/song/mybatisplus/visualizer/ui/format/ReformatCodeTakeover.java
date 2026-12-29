// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/ReformatCodeTakeover.kt 移植
// （Kotlin `object` → 全静态工具类；`@Synchronized` → `synchronized` 方法修饰；
//  顶层函数 replaceActionSilently 在 k2j 落在 util/ActionReplaceSilentlyKt）
package cn.song.mybatisplus.visualizer.ui.format;

import cn.song.mybatisplus.visualizer.util.ActionReplaceSilentlyKt;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.util.Key;
import org.jetbrains.annotations.NotNull;

/**
 * ReformatCode 有条件接管（FR-0068 第二笔，主控拍板「按建议来」方案 A；依据
 * {@code docs/调研报告/20261229-1810-注解XML-SQL格式化快捷键条件接管-调研报告.md}）。
 *
 * <p>机制（243 {@code IdeKeyEventDispatcher.kt:810-832} 实锤）：同键位多 action 的裁决是
 * 「第一个 update() 启用者赢、禁用即让位、无歧义弹窗」。把全局 {@code ReformatCode} 用
 * {@link ActionReplaceSilentlyKt#replaceActionSilently} 换成 {@link FormatSourceSqlAction}
 * （{@code AnActionWrapper} 委托型接管件）：</p>
 * <ul>
 * <li>光标落在插件认定的 SQL 区域（注解串接 / XML 语句 tag，{@code FormatSourceSqlAction.targetOf} 判定）→
 * 启用并执行就地 SQL 格式化（文案「格式化 SQL」）；</li>
 * <li>其余任何位置 → 逐字节委托平台原动作（update/actionPerformed 双向，零行为差异）。</li>
 * </ul>
 *
 * <p><b>键位跟随是免费的</b>（报告 §2，硬约束达成路径）：{@code replaceAction} 后平台对每次注册都回填
 * {@code ProxyShortcutSet(actionId)}，按活动 keymap <b>惰性解析</b>——用户自定义键位/多键位自动跟随，
 * 不需要 setShortcutSet（平台 {@code @Internal} + verifyPlugin 打红）、不需要 keymap 监听、不写死键位。</p>
 *
 * <p>作用域＝<b>编辑器 userData 打标 + 引用计数</b>（复制 {@code EditorCommentShortcuts} 同构先例，
 * T-CommentShortcutKeymap 已在 243 真机跑通）：打标编辑器（mapper XML / 含注解 SQL 的 Java）
 * 首个出现时换入，最后一个卸载时换回原动作。换回仅在 {@code getAction(id) == 本接管件} 时执行
 * （防覆盖第三方在期间的替换）。</p>
 *
 * <p>风险对表（报告 §7）：</p>
 * <ol>
 * <li>update 是按键裁决点：判定复用 {@code FormatSourceSqlAction.targetOf} 的 O(1) PSI 锚点
 * （getParentOfType 上爬，无 resolve / 无索引查询 / 无全文扫描），线程经 {@code AnActionWrapper}
 * 继承原动作的 BGT（{@code ReformatCodeAction.getActionUpdateThread() = BGT}，报告 §3）；</li>
 * <li>全局性：非打标路径逐字节委托；禁直接 setShortcutSet（一律走 {@code replaceActionSilently}
 * 的 EMPTY-豁免协议）；</li>
 * <li>dumb mode：{@code AnActionWrapper.isDumbAware} 递归委托原动作（平台 ReformatCodeAction 自身
 * DumbAware），update 判定只做 PSI 结构上爬（dumb 态安全），不做 resolve。</li>
 * </ol>
 *
 * <p>安装时机：项目启动（{@link ReformatCodeTakeoverActivity}）注册编辑器工厂监听，对 mapper XML /
 * Java 文件的编辑器打标（文件级判定 O(1)：扩展名 + 文件名 pattern），全部编辑器关闭时换回。</p>
 */
public final class ReformatCodeTakeover {

    private ReformatCodeTakeover() {
    }

    /**
     * 平台 ReformatCode 动作 id。注：本平台版本的 {@code IdeActions} 无 ReformatCode 常量
     * （先例 SqlPreviewPanelSqlView.reformatShortcuts 同口径），用 id 字符串。
     */
    public static final String ACTION_REFORMAT_CODE = "ReformatCode";

    /** 打标 Key：userData 在场 = 该编辑器走本接管（Ctrl+Alt+L 有条件判 SQL 区域）。 */
    private static final Key<Boolean> MARKER = Key.create("mpsv.editor.reformatSqlTakeover");

    private static FormatSourceSqlAction installedAction = null;
    private static int refCount = 0;

    /** 给 {@code editor} 打标并确保全局动作已换入（幂等：重复打标不重复计数）。 */
    public static synchronized void install(@NotNull Editor editor) {
        if (Boolean.TRUE.equals(editor.getUserData(MARKER))) return;
        editor.putUserData(MARKER, true);
        if (installedAction == null) {
            ActionManager manager = ActionManager.getInstance();
            AnAction original = manager.getAction(ACTION_REFORMAT_CODE);
            if (original == null) return;
            FormatSourceSqlAction replacement = new FormatSourceSqlAction(original);
            ActionReplaceSilentlyKt.replaceActionSilently(manager, ACTION_REFORMAT_CODE, replacement);
            installedAction = replacement;
            refCount = 0;
        }
        refCount++;
    }

    /** 摘除 {@code editor} 打标；最后一个打标编辑器卸载时换回原动作（幂等：未打标零动作）。 */
    public static synchronized void uninstall(@NotNull Editor editor) {
        if (!Boolean.TRUE.equals(editor.getUserData(MARKER))) return;
        editor.putUserData(MARKER, null);
        refCount--;
        if (refCount <= 0) {
            if (installedAction != null) {
                FormatSourceSqlAction replacement = installedAction;
                ActionManager manager = ActionManager.getInstance();
                // 只在当前在位的仍是本接管件时换回（防覆盖别的组件在期间的替换）
                if (manager.getAction(ACTION_REFORMAT_CODE) == replacement) {
                    AnAction original = replacement.reformatDelegate;
                    if (original != null) {
                        ActionReplaceSilentlyKt.replaceActionSilently(manager, ACTION_REFORMAT_CODE, original);
                    }
                }
            }
            installedAction = null;
            refCount = 0;
        }
    }

    /** 该编辑器是否已被本接管打标（判定与动作内一致；测试与排障用）。 */
    public static boolean isMarked(@NotNull Editor editor) {
        return Boolean.TRUE.equals(editor.getUserData(MARKER));
    }

    /** 文件是否值得打标（O(1) 文件级判定：mapper XML / Java 源码）。 */
    public static boolean isCandidateFile(@NotNull String fileName) {
        return fileName.endsWith(".xml") || fileName.endsWith(".java");
    }
}
