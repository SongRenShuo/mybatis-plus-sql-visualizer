package cn.song.mybatisplus.visualizer.util;

import com.intellij.openapi.diagnostic.Logger;
import kotlin.text.MatchResult;
import kotlin.text.Regex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 有界正则求值（T-SAF-25，dynamic-tablename-rule.regex-unbounded）：
 * 给 java.util.regex 的求值加<b>字符读预算</b>，防止导入/低信任来源的正则模式
 * （嵌套量词、病态交替）在现实长度输入上灾难性回溯挂死调用线程（ReDoS）。
 *
 * <p>原理：java.util.regex 的 Matcher 经 {@code CharSequence.charAt/length} 逐字符读输入——
 * 用计数 CharSequence 包装输入，读次数超预算即抛内部控制流异常，调用方把超预算
 * 视为「无匹配」（fail-safe，不放大成异常外漏）。读次数是引擎步数的上界代理
 * （每个引擎步至少读一个字符），对回溯型病态模式的封顶足够可靠。</p>
 *
 * <p>预算口径：默认 {@link #DEFAULT_MAX_CHAR_READS}。注：mcp HistorySearchService（T-SAF-24，
 * 另一车道）自带内联预算——两处实现统一登记为 followup，本类不越界改 mcp/。</p>
 *
 * <p>本类为纯 JVM 实现，可独立单测。</p>
 *
 * <p>master 的 {@code object BoundedRegex} 的 Java 承载（全 static）。</p>
 */
public final class BoundedRegex {

    private BoundedRegex() {
    }

    /** 单次求值默认字符读预算（≈ 引擎步数上界代理）。 */
    public static final int DEFAULT_MAX_CHAR_READS = 200_000;

    /** 求值超预算（内部控制流；调用方不应看到本异常外漏）。 */
    public static class BudgetExceeded extends RuntimeException {
    }

    private static final AtomicBoolean warnedOnce = new AtomicBoolean(false);

    private static final Logger LOG = Logger.getInstance(BoundedRegex.class);

    /**
     * 有界 {@code Regex.find}：超预算返回 null（视为无匹配）并至多告警一次。
     */
    @Nullable
    public static MatchResult find(@NotNull Regex regex, @NotNull CharSequence input) {
        return find(regex, input, DEFAULT_MAX_CHAR_READS);
    }

    /**
     * 有界 {@code Regex.find}：超预算返回 null（视为无匹配）并至多告警一次。
     */
    @Nullable
    public static MatchResult find(@NotNull Regex regex, @NotNull CharSequence input, int maxCharReads) {
        try {
            // Kotlin 的 Regex.find(input) 带默认参 startIndex=0；Java 侧只能传全参。
            return regex.find(new CountingCharSequence(input, maxCharReads), 0);
        } catch (BudgetExceeded e) {
            warnOnce(maxCharReads);
            return null;
        }
    }

    /**
     * 有界 {@code Regex.matches}：超预算返回 false（视为不匹配）并至多告警一次。
     */
    public static boolean matches(@NotNull Regex regex, @NotNull CharSequence input) {
        return matches(regex, input, DEFAULT_MAX_CHAR_READS);
    }

    /**
     * 有界 {@code Regex.matches}：超预算返回 false（视为不匹配）并至多告警一次。
     */
    public static boolean matches(@NotNull Regex regex, @NotNull CharSequence input, int maxCharReads) {
        try {
            return regex.matches(new CountingCharSequence(input, maxCharReads));
        } catch (BudgetExceeded e) {
            warnOnce(maxCharReads);
            return false;
        }
    }

    private static void warnOnce(int maxCharReads) {
        // over-budget = no match；告警至多一次（风暴期不刷日志）
        if (warnedOnce.compareAndSet(false, true)) {
            LOG.warn("BoundedRegex: 正则求值超预算（maxCharReads=" + maxCharReads + "），视为无匹配（仅告警一次）");
        }
    }

    /**
     * 计数 CharSequence：每次 charAt/length 计一次读，超预算抛 {@link BudgetExceeded}。
     * Matcher 不经 subSequence/toString 取输入（仅 compile 期会），二者如实委托不计数，
     * 防意外的全量复制绕过预算。
     */
    private static final class CountingCharSequence implements CharSequence {

        private final CharSequence delegate;
        private final int maxReads;
        private int reads = 0;

        private CountingCharSequence(CharSequence delegate, int maxReads) {
            this.delegate = delegate;
            this.maxReads = maxReads;
        }

        private void charge() {
            if (++reads > maxReads) throw new BudgetExceeded();
        }

        @Override
        public int length() {
            charge();
            return delegate.length();
        }

        @Override
        public char charAt(int index) {
            charge();
            return delegate.charAt(index);
        }

        @Override
        public CharSequence subSequence(int startIndex, int endIndex) {
            return delegate.subSequence(startIndex, endIndex);
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
