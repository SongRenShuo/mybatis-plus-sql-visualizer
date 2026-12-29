// T-SyncK2JMaster115 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/inlay/PreviewInsertColumnInlayProvider.kt 移植
package cn.song.mybatisplus.visualizer.ui.inlay;

import cn.song.mybatisplus.visualizer.xml.XmlStatementKind;
import com.intellij.codeInsight.hints.declarative.HintFormat;
import com.intellij.codeInsight.hints.declarative.InlayHintsCollector;
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider;
import com.intellij.codeInsight.hints.declarative.InlayTreeSink;
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition;
import com.intellij.codeInsight.hints.declarative.OwnBypassCollector;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.psi.PsiFile;
import kotlin.Unit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;

/**
 * INSERT 目标列 inlay provider（T-InsertColumnInlay O-44b）。
 *
 * <p>在<strong>本面板预览编辑器</strong>的 INSERT 语句上，为每个 VALUES 表达式 / SELECT 投影挂目标列名
 * 提示，让多列动态 INSERT 的「列-值错位」一眼可见。规划规则见 {@link InsertColumnInlayPlanner}。
 *
 * <p>三道闸门（任一不满足即返回 null，平台侧「无 collector」= 零 inlay）：
 * <ol>
 *  <li><strong>作用域</strong>：{@link PreviewInlayScope#previewStatementKind} 双锚点（文件名 + userData）；</li>
 *  <li><strong>语句类型</strong>：{@code xmlModel.kind == INSERT}（面板经 {@link PreviewInlayScope#attach} 注入；
 *      非 INSERT 与「无 xmlModel 的非 XML 预览链」都取不到 INSERT 值 → 不提示）；</li>
 *  <li><strong>静态可判</strong>：{@link InsertColumnInlayPlanner} 内部的列/值对应判定（不可判即不提示）。</li>
 * </ol>
 *
 * <p><strong>零设置项</strong>：EP（{@code com.intellij.codeInsight.declarativeInlayProvider}）注册
 * {@code isEnabledByDefault="true"} 且不声明任何 {@code option}，平台按
 * {@code DeclarativeInlayHintsSettings.isProviderEnabled(providerId) ?: isEnabledByDefault} 口径默认开启
 * （243 源码实证）；用户可在平台设置「编辑器 → 内联提示 → 值」里整体关闭本 provider。本 provider
 * 不新增设置页面。
 *
 * <p><strong>纯显示层</strong>：只读编辑器文档文本 + 向 InlayModel 投提示，不改 SQL 文本、不写文档。
 * 提示内容只依赖文档文本（不依赖 PSI 树/索引），故实现 {@link DumbAware}（索引期间照常可用）。
 *
 * <p><strong>declarative API 迁移（T-UsageViolations P4）</strong>：原实现走
 * {@code com.intellij.codeInsight.hints.*}（包级 {@code @ApiStatus.Experimental}），现迁到
 * {@code com.intellij.codeInsight.hints.declarative.*}（243/253/263 均无 Experimental 标注）。
 * 行为等价：
 * <ul>
 *   <li>{@code getCollectorFor(file, editor, settings, sink)} → {@code createCollector(file, editor)}
 *       （闸门逻辑逐条不变）；</li>
 *   <li>{@code InlayHintsSink.addInlineElement(offset, relatesToPrecedingText=false, factory.text(name),
 *       placeAtTheEndOfLine=false)} → {@code InlayTreeSink.addPresentation(InlineInlayPosition(offset,
 *       relatedToPrevious=false), …) { text(name) }}；</li>
 *   <li>失去的三项（{@code ImmediateConfigurable} / {@code SettingsKey} / {@code preparePreview}）
 *       本插件原本就没用：原 EP 未注册 {@code settingsKeyId}（无设置页入口）、{@code previewText}
 *       恒为 null、{@code createConfigurable} 是接口强制的空壳，故迁移无功能损失。</li>
 * </ul>
 */
public final class PreviewInsertColumnInlayProvider implements InlayHintsProvider, DumbAware {

    /**
     * providerId（与 plugin.xml 的 {@code providerId} 属性<strong>同值</strong>）。
     *
     * <p>平台用它把「EP 声明的 provider」与「settings 里用户开关的记录」对上号
     * （{@code DeclarativeInlayHintsSettings.isProviderEnabled(providerId)}）；两处漂移即开关失效，
     * 故取值集中在此一处、由 {@code PluginXmlStructureGuardTest} 钉住 plugin.xml 与之相等。
     */
    public static final String PROVIDER_ID = "sqlVisualizer.insertColumn";

    @Override
    @Nullable
    public InlayHintsCollector createCollector(@NotNull PsiFile file, @NotNull Editor editor) {
        // 第 0 道（T-PreviewInlayNativeYield）：IDEA 自带 SQL 列名 inlay 在位即整体让位。
        // 放在最前——它是「这条功能还要不要」的开关，作用域/类型/可判三道只决定「画哪些」。
        if (NativeColumnInlayYieldGate.shouldYield()) return null;
        if (PreviewInlayScope.previewStatementKind(file, editor) != XmlStatementKind.INSERT) return null;
        return new InsertColumnInlayCollector();
    }
}

/**
 * INSERT 目标列提示收集器（declarative API 的「整文件一次」收集器）。
 *
 * <p><strong>为什么是 {@link OwnBypassCollector} 而不是 {@code SharedBypassCollector}</strong>：
 * 提示位点全部由编辑器文档全文算出（{@link InsertColumnInlayPlanner#plan} 只看文本，与 PSI 元素无关），
 * 按元素逐个回调既无信息增益，又要额外的一次性闸门去重。
 * {@code OwnBypassCollector.collectHintsForFile} 由
 * {@code DeclarativeInlayHintsPass.doCollectInformation} <strong>每 pass 恰好调用一次</strong>
 * （243 源码实证：{@code for ((sink, collector) in ownCollectors) collector.collectHintsForFile(myFile, sink)}，
 * 单线程普通 for 循环）——故旧实现里为「分片并发回调 + 逐元素重复回调」而设的
 * {@code AtomicBoolean} 一次性闸门在 declarative 侧<strong>由协议本身消除</strong>，不再需要
 * （也无竞态窗口）。
 *
 * <p>收集器本身无状态（每次 {@code createCollector} 新建一个，pass 内只调一次）。
 */
final class InsertColumnInlayCollector implements OwnBypassCollector {

    @Override
    public void collectHintsForFile(@NotNull PsiFile file, @NotNull InlayTreeSink sink) {
        Document document = file.getViewProvider().getDocument();
        if (document == null) return;
        // 越界防御用 textLength（O(1)），不读全文——缓存命中时连 text 都不取（见 InsertColumnInlayPlanCache）
        int textLength = document.getTextLength();
        for (InsertColumnInlayPlanner.Hint hint : InsertColumnInlayPlanCache.planFor(document)) {
            // 防御：位点由本次同一份文本算出，理论上必在范围内；越界时平台 addInlineElement 会硬断言
            //（显示层功能不得因断言升级成异常），故越界条目直接跳过。
            if (hint.offset() < 0 || hint.offset() > textLength) continue;
            // relatedToPrevious=false：提示归属其后的值表达式（同参数名提示口径）；
            // 用行内位点（InlineInlayPosition）而非 EndOfLinePosition：不占行尾锚点，允许光标落在其后继续编辑
            // Java 侧显式补齐 Kotlin 默认参：payloads = null、providerId = null、priority = 0、action = null。
            sink.addPresentation(
                    new InlineInlayPosition(hint.offset(), false, 0),
                    null,
                    null,
                    HintFormat.Companion.getDefault(),
                    builder -> {
                        builder.text(hint.columnName(), null);
                        return Unit.INSTANCE;
                    });
        }
    }
}

/**
 * 规划结果单槽缓存（T-PerfSweep6 T-PS6-01）。
 *
 * <p><strong>为什么必须落在进程级而不是 collector 内</strong>：平台<strong>每个 highlighting pass 都新建
 * collector</strong>——{@code DeclarativeInlayHintsPass.doCollectInformation} 里
 * {@code for (providerInfo in providerInfos) { … createCollector(provider) … }} 逐 pass 执行
 * （243 装机版源码实证），collector 内缓存跨不过 pass；而 {@code collectHintsForFile} 每 pass 恰好调
 * 一次，故「collector 内缓存」是零收益的死代码。缓存落在进程级单例上，才真正省掉「同一文档连续
 * 多轮 pass 之间文本未变」的重规划。
 *
 * <p><strong>键 =（文档身份, {@code modificationStamp}）</strong>：stamp 是<strong>全局</strong> 24 位计数器
 * （{@code LocalTimeCounter.MOD_COUNTER_MASK = 0x00ff_ffff}，{@code DocumentImpl} 取全局 AtomicInteger），
 * 跨文档理论上可碰撞——只按 stamp 建键会把别的文档的提示搬到本文档上，故文档身份必须一起比。
 *
 * <p><strong>弱键</strong>：缓存不得钉住文档/编辑器（照 {@code DatabaseSchemaResolver} 的
 * {@code synchronizedMap(WeakHashMap)} 弱键纪律）；单槽形态下旧文档随下一次 miss 被替换，
 * {@link WeakReference} 只是防「最后一次命中的文档被本对象长期钉住」。
 *
 * <p><strong>线程安全</strong>：{@code planFor} 仍按可被多线程同时调用设计（命中判定与写入都收在锁内，
 * 未命中时的重规划在锁外做——重复算一遍只是白付一次，不会产出错结果）：declarative pass 目前
 * 单线程调收集器，但本对象是进程级静态状态，不得把线程安全前提寄托在调用方的调度形态上。
 */
final class InsertColumnInlayPlanCache {

    private InsertColumnInlayPlanCache() {
    }

    private static final Object LOCK = new Object();
    private static WeakReference<Document> lastDocument = null;
    private static long lastStamp = Long.MIN_VALUE;
    private static List<InsertColumnInlayPlanner.Hint> lastHints = List.of();

    /**
     * 取文档当前文本的规划结果：{@code (文档身份, stamp)} 与上次一致直接复用，否则重规划并刷新单槽。
     *
     * <p>命中时<strong>不读 {@code document.text}</strong>——这是本缓存除「省重规划」外的第二项收益
     * （未变文档上连文本引用都不取）。
     */
    static List<InsertColumnInlayPlanner.Hint> planFor(Document document) {
        long stamp = document.getModificationStamp();
        synchronized (LOCK) {
            if (lastStamp == stamp && lastDocument != null && lastDocument.get() == document) return lastHints;
        }
        List<InsertColumnInlayPlanner.Hint> hints = InsertColumnInlayPlanner.plan(document.getText());
        synchronized (LOCK) {
            lastDocument = new WeakReference<>(document);
            lastStamp = stamp;
            lastHints = hints;
        }
        return hints;
    }

    /**
     * T-PerfSweep6 T-PS6-01 测试缝：清空单槽。
     *
     * <p>本对象是<strong>进程级静态状态</strong>，同 JVM 内多个测试类共享（默认 {@code maxParallelForks=1}、
     * 非 testDatabase 无 forkEvery）——用例必须在开始处清槽，否则前一个用例留下的
     * {@code (文档, stamp)} 会让后一个用例的首次规划直接命中缓存（读数随用例顺序漂移）。
     * 形态对照 {@code MetadataInvalidator.clearParseCacheForTest}。
     */
    static void clearForTest() {
        synchronized (LOCK) {
            lastDocument = null;
            lastStamp = Long.MIN_VALUE;
            lastHints = List.of();
        }
    }
}
