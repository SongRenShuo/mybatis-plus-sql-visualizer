// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/highlight/SqlCompletionResultSets.kt
// （internal object → package-private final class + static）
package cn.song.mybatisplus.visualizer.ui.highlight;

import com.intellij.codeInsight.completion.CompletionResultSet;

/**
 * SQL 文本补全的<b>结果集口径</b>（T-SqlCompletionCaseInsensitive，2026-12-01 真机实证）。
 *
 * <h2>为什么需要单独切结果集，而不是在 addElement 前逐条放行</h2>
 *
 * <p>SQL 候选词表（{@code SqlLexer.KEYWORDS}、{@code MyBatisXmlCompletionData.SQL_FUNCTIONS}）<b>全大写</b>，而平台
 * 建 lookup 时用的前缀匹配器<b>区分大小写</b>。历史修法是在 addElement 前加一条
 * {@code candidate.startsWith(typedPrefix, ignoreCase = true)} 旁路——它只影响「能不能 add 进去」，
 * <b>挡不住平台在 addElement 内部再筛一遍</b>，故小写前缀仍然 {@code No suggestions}。</p>
 *
 * <p>平台第二道筛（IU-2024.3.7.1 源码实证，{@code lib/app-client.jar}）：</p>
 * <ul>
 * <li>{@code CompletionResultSet.addElement} 在 243 是 <b>abstract</b>（{@code javap} 实签名：
 *   {@code public abstract void addElement(LookupElement)}），过滤落在实现类
 *   {@code BaseCompletionService.BaseCompletionResultSet.addElement}：
 *   {@code CompletionResult.wrap(element, getPrefixMatcher(), sorter)}，而
 *   {@code CompletionResult.wrap} 是 {@code if (matcher.prefixMatches(lookupElement)) … else null}。</li>
 * <li>于是<b>唯一权威的过滤点就是结果集自带的 {@code PrefixMatcher}</b>。要放宽大小写，只能换匹配器。</li>
 * </ul>
 *
 * <h2>为什么用 {@code caseInsensitive()} 而不是手搓 {@code CamelHumpMatcher(prefix, false)}</h2>
 *
 * <p>{@code javap} 实签名（{@code com.intellij.codeInsight.completion.CompletionResultSet}）：</p>
 * <ul>
 * <li>{@code public abstract CompletionResultSet withPrefixMatcher(PrefixMatcher)}</li>
 * <li>{@code public abstract CompletionResultSet caseInsensitive()}</li>
 * <li>{@code public PrefixMatcher getPrefixMatcher()}</li>
 * <li>{@code CamelHumpMatcher(String)} / {@code CamelHumpMatcher(String, boolean)} / {@code (String, boolean, boolean)}</li>
 * </ul>
 *
 * <p>两者等价（{@code BaseCompletionService.java:165-169} 的实现就是
 * {@code withPrefixMatcher(createMatcher(prefix, false, typoTolerant))}），但 {@code caseInsensitive()} 是平台
 * <b>为本场景公开的 API</b>（其 KDoc 原文：{@code "A result set with the same prefix, but the lookup strings
 * will be matched case-insensitively. Their lookup strings will remain as they are though, so upon
 * insertion, the prefix case will be changed."}），且它会<b>继承当前匹配器的 typo-tolerant 标志</b>并
 * 交给平台工厂建匹配器；手搓 {@code CamelHumpMatcher(prefix, false)} 会把 typo-tolerant 硬编成 false，
 * 并把实现类（{@code …completion.impl}）写死在业务代码里。</p>
 *
 * <h2>空前缀为什么原样返回</h2>
 *
 * <p>空前缀下所有候选都该出（平台 {@code CamelHumpMatcher.applyMiddleMatching} 对空串不做 {@code *} 包裹，空
 * 模式匹配一切），无需换匹配器——省一次结果集分配，也避免依赖「空模式匹配一切」这条隐含前提。</p>
 *
 * <h2>影响面</h2>
 *
 * <p>只改<b>SQL 文本分支</b>（关键字/函数/表名/列名/投影属性/反引号列名）。Java 标识符分支（{@code #{}} 参数名、
 * OGNL 变量与实体字段、XML 标签名/属性名、类名/枚举值）仍走各自的 {@code prefix.prefixMatches(...)}，
 * 平台原语义不变——Java 标识符本来就区分大小写，放宽会引入错误候选。</p>
 */
final class SqlCompletionResultSets {

    private SqlCompletionResultSets() {
    }

    /**
     * 取 SQL 文本分支用的结果集：前缀非空时切到<b>不区分大小写</b>的匹配器，空前缀原样返回。
     *
     * <p>注意：返回值与入参<b>共享同一个 consumer</b>（平台 {@code withPrefixMatcher} 的契约），调用方应把
     * 后续 SQL 候选全部 {@code addElement} 到返回值上，不要再回到入参。</p>
     */
    static CompletionResultSet caseInsensitiveForSqlText(CompletionResultSet result) {
        return result.getPrefixMatcher().getPrefix().isEmpty() ? result : result.caseInsensitive();
    }
}
