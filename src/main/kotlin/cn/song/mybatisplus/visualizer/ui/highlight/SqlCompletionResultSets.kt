package cn.song.mybatisplus.visualizer.ui.highlight

import com.intellij.codeInsight.completion.CompletionResultSet

/**
 * SQL 文本补全的**结果集口径**（T-SqlCompletionCaseInsensitive，2026-12-01 真机实证）。
 *
 * ## 为什么需要单独切结果集，而不是在 addElement 前逐条放行
 *
 * SQL 候选词表（[SqlLexer.KEYWORDS]、[MyBatisXmlCompletionData.SQL_FUNCTIONS]）**全大写**，而平台
 * 建 lookup 时用的前缀匹配器**区分大小写**。历史修法是在 addElement 前加一条
 * `candidate.startsWith(typedPrefix, ignoreCase = true)` 旁路——它只影响「能不能 add 进去」，
 * **挡不住平台在 addElement 内部再筛一遍**，故小写前缀仍然 `No suggestions`。
 *
 * 平台第二道筛（IU-2024.3.7.1 源码实证，`lib/app-client.jar`）：
 *  - `CompletionResultSet.addElement` 在 243 是 **abstract**（`javap` 实签名：
 *    `public abstract void addElement(LookupElement)`），过滤落在实现类
 *    `BaseCompletionService.BaseCompletionResultSet.addElement`：
 *    `CompletionResult.wrap(element, getPrefixMatcher(), sorter)`，而
 *    `CompletionResult.wrap` 是 `if (matcher.prefixMatches(lookupElement)) … else null`。
 *  - 于是**唯一权威的过滤点就是结果集自带的 `PrefixMatcher`**。要放宽大小写，只能换匹配器。
 *
 * ## 为什么用 `caseInsensitive()` 而不是手搓 `CamelHumpMatcher(prefix, false)`
 *
 * `javap` 实签名（`com.intellij.codeInsight.completion.CompletionResultSet`）：
 *  - `public abstract CompletionResultSet withPrefixMatcher(PrefixMatcher)`
 *  - `public abstract CompletionResultSet caseInsensitive()`
 *  - `public PrefixMatcher getPrefixMatcher()`
 *  - `CamelHumpMatcher(String)` / `CamelHumpMatcher(String, boolean)` / `(String, boolean, boolean)`
 *
 * 两者等价（`BaseCompletionService.java:165-169` 的实现就是
 * `withPrefixMatcher(createMatcher(prefix, false, typoTolerant))`），但 `caseInsensitive()` 是平台
 * **为本场景公开的 API**（其 KDoc 原文：*"A result set with the same prefix, but the lookup strings
 * will be matched case-insensitively. Their lookup strings will remain as they are though, so upon
 * insertion, the prefix case will be changed."*），且它会**继承当前匹配器的 typo-tolerant 标志**并
 * 交给平台工厂建匹配器；手搓 `CamelHumpMatcher(prefix, false)` 会把 typo-tolerant 硬编成 false，
 * 并把实现类（`…completion.impl`）写死在业务代码里。
 *
 * ## 空前缀为什么原样返回
 *
 * 空前缀下所有候选都该出（平台 `CamelHumpMatcher.applyMiddleMatching` 对空串不做 `*` 包裹，空
 * 模式匹配一切），无需换匹配器——省一次结果集分配，也避免依赖「空模式匹配一切」这条隐含前提。
 *
 * ## 影响面
 *
 * 只改**SQL 文本分支**（关键字/函数/表名/列名/投影属性/反引号列名）。Java 标识符分支（`#{}` 参数名、
 * OGNL 变量与实体字段、XML 标签名/属性名、类名/枚举值）仍走各自的 `prefix.prefixMatches(...)`，
 * 平台原语义不变——Java 标识符本来就区分大小写，放宽会引入错误候选。
 */
internal object SqlCompletionResultSets {

    /**
     * 取 SQL 文本分支用的结果集：前缀非空时切到**不区分大小写**的匹配器，空前缀原样返回。
     *
     * 注意：返回值与入参**共享同一个 consumer**（平台 `withPrefixMatcher` 的契约），调用方应把
     * 后续 SQL 候选全部 `addElement` 到返回值上，不要再回到入参。
     */
    fun caseInsensitiveForSqlText(result: CompletionResultSet): CompletionResultSet =
        if (result.prefixMatcher.prefix.isEmpty()) result else result.caseInsensitive()
}
