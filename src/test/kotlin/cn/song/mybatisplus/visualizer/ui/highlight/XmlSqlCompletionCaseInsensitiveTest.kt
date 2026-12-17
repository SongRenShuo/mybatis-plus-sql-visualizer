package cn.song.mybatisplus.visualizer.ui.highlight

import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProcess
import com.intellij.codeInsight.completion.CompletionResult
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionSorter
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.PrefixMatcher
import com.intellij.codeInsight.completion.impl.CamelHumpMatcher
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.patterns.ElementPattern
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * SQL 候选的**大小写口径**守卫（T-XmlGap 收口第三轮真机实测后补；T-SqlCompletionCaseInsensitive 重修）。
 *
 * 起因：沙盒走查里在注入片段内小写键入 `wh` **一个候选都不出**，大写 `WH` 出 `WHEN`/`WHERE`
 * （对照读数）——因为候选词表是大写关键字/函数，而编辑器给的前缀匹配器**区分大小写**。
 * 本类用**真实匹配器**（`CamelHumpMatcher`，而非其它套件的 `ALWAYS_TRUE`）钉住该口径。
 *
 * **本轮重修的关键：夹具必须复刻平台的第二道筛。** 平台 `CompletionResultSet.addElement` 在
 * IU-2024.3.7.1 是 abstract，过滤落在 `BaseCompletionService.BaseCompletionResultSet.addElement` →
 * `CompletionResult.wrap(element, getPrefixMatcher(), sorter)` → `matcher.prefixMatches(element)`。
 * 旧夹具的 `addElement` 只往 sink 里塞、`withPrefixMatcher`/`caseInsensitive` 直接 `return this`，
 * 于是**贡献器 addElement 入口放行了什么就断言什么**——历史旁路（`startsWith(ignoreCase)`）在
 * 真机上被第二道筛全滤掉，本类却一直是绿的（假绿）。现在 [MatcherResultSet] 按平台语义：
 *  - `addElement` 用**当前**匹配器过一遍（等价 `CompletionResult.wrap` 的 null 判定）；
 *  - `withPrefixMatcher` / `caseInsensitive` 返回**带新匹配器的新结果集**（共享 sink），
 *    与 `BaseCompletionResultSet` 一致。
 *
 * [test00] 是前提自证：若平台的 `CamelHumpMatcher` 本身不区分大小写，本类的前提即不成立。
 */
class XmlSqlCompletionCaseInsensitiveTest : BasePlatformTestCase() {

    private fun addDefaultMapperFile() {
        myFixture.addFileToProject(
            "UserMapper.java",
            """
            package com.example;

            import java.util.List;

            public class DeviceInfoEntity {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                DeviceInfoEntity selectList(DeviceInfoEntity entity);
            }
            """.trimIndent(),
        )
    }

    /** 带 `@Param("user")` 的 fixture：`#{u` → `user`（Java 标识符分支，本任务要求保持原语义）。 */
    private fun addParamMapperFile() {
        myFixture.addFileToProject(
            "UserMapper.java",
            """
            package com.example;

            public class DeviceInfoEntity {
                private Long id;
                private String name;
            }

            public interface UserMapper {
                DeviceInfoEntity selectList(@Param("user") DeviceInfoEntity user);
            }
            """.trimIndent(),
        )
    }

    @Suppress("ApiStatus")
    private fun stringsAt(xml: String, prefix: String): List<String> {
        myFixture.configureByText("UserMapper.xml", xml.trimIndent())
        val offset = myFixture.caretOffset
        val position = myFixture.file.findElementAt(offset) ?: error("caret 处无 PSI 元素")
        val parameters = CompletionParameters(
            position,
            myFixture.file,
            CompletionType.BASIC,
            offset,
            1,
            myFixture.editor,
            object : CompletionProcess {
                override fun isAutopopupCompletion() = false
            },
        )
        val resultSet = MatcherResultSet(CamelHumpMatcher(prefix))
        XmlSqlCompletionContributor().fillCompletionVariants(parameters, resultSet)
        return resultSet.collected.map { it.lookupString }
    }

    /** 前提自证：真实匹配器对「小写前缀 vs 大写候选」是**不匹配**的（否则本类前提不成立）。 */
    fun test00_自证_CamelHumpMatcher区分大小写() {
        val matcher = CamelHumpMatcher("wh")
        assertFalse(
            "前提：`CamelHumpMatcher(\"wh\").prefixMatches(\"WHERE\")` 应为 false（区分大小写）；" +
                "若这里为 true，说明平台匹配器已改为不区分大小写，本类的修复前提需重新评估",
            matcher.prefixMatches("WHERE"),
        )
        assertTrue(
            "对照：不区分大小写匹配器必须放行（否则 caseInsensitive 修法无效）",
            CamelHumpMatcher("wh", false).prefixMatches("WHERE"),
        )
    }

    // ------------------------------------------------------------------
    // 正向：小写前缀必须拿到大写候选（T-SqlCompletionCaseInsensitive 主判据）
    // ------------------------------------------------------------------

    /** 小写前缀 `se` 必须拿到 `SELECT`（真机读数里这一格是 `No suggestions`）。 */
    fun test01_小写前缀se_出SELECT() {
        addDefaultMapperFile()
        val s = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info se<caret></select>
            </mapper>
            """,
            "se",
        )
        assertTrue("小写前缀 `se` 应出 `SELECT`（SQL 关键字大小写不敏感），实际=$s", s.contains("SELECT"))
    }

    /** 小写前缀也须出大写关键字候选（`wh` → `WHERE`，真机首例）。 */
    fun test02_小写前缀wh_出WHERE() {
        addDefaultMapperFile()
        val s = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info wh<caret></select>
            </mapper>
            """,
            "wh",
        )
        assertTrue("小写前缀 `wh` 应出 `WHERE`，实际=$s", s.contains("WHERE"))
    }

    /** 小写前缀出大写函数候选（`CONCAT`/`SUBSTR` 等来自 `SQL_FUNCTIONS` 函数表）。 */
    fun test03_小写前缀sub_出SUBSTR() {
        addDefaultMapperFile()
        val s = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT sub<caret> FROM t_device_info</select>
            </mapper>
            """,
            "sub",
        )
        assertTrue("小写前缀 `sub` 应出 `SUBSTR`（`SQL_FUNCTIONS` 函数表成员），实际=$s", s.contains("SUBSTR"))
    }

    /**
     * 同一光标位、唯一变量是前缀大小写 → 候选集必须一致。
     *
     * 这是「大小写不敏感」最直接的表述：小写不是「另开一条放宽路径」，而是与大写走同一个匹配器
     * （只翻 case 标志），故两者的候选集应当逐项相同。
     */
    fun test04_同一光标位_大小写前缀候选集一致() {
        addDefaultMapperFile()
        val lower = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info se<caret></select>
            </mapper>
            """,
            "se",
        )
        val upper = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info SE<caret></select>
            </mapper>
            """,
            "SE",
        )
        assertTrue("前提：大写 `SE` 应有候选（否则对照无意义），实际=$upper", upper.isNotEmpty())
        assertEquals("小写 `se` 与大写 `SE` 的候选集应完全一致", upper.toSet(), lower.toSet())
    }

    // ------------------------------------------------------------------
    // 回归：大写 / 空前缀 / `#{}` 参数名三支
    // ------------------------------------------------------------------

    /** 大写前缀（既有行为）不得回归。 */
    fun test05_大写前缀SE_仍出SELECT() {
        addDefaultMapperFile()
        val s = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info SE<caret></select>
            </mapper>
            """,
            "SE",
        )
        assertTrue("大写前缀 `SE` 应出 `SELECT`，实际=$s", s.contains("SELECT"))
    }

    /** 空前缀（`Ctrl+Space`）不得回归：已出现在文本中的关键字仍被去重，其余关键字照出。 */
    fun test06_空前缀_仍出关键字候选() {
        addDefaultMapperFile()
        val s = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info <caret></select>
            </mapper>
            """,
            "",
        )
        assertTrue("空前缀应出 `DISTINCT`，实际=$s", s.contains("DISTINCT"))
        assertTrue("空前缀应出 `WHERE`，实际=$s", s.contains("WHERE"))
        assertFalse("已出现在文本中的 `SELECT` 应仍被去重，实际=$s", s.contains("SELECT"))
    }

    /** `#{}` 参数名（Java 标识符分支）：小写前缀 `u` 仍出 `user`——本任务不动该分支。 */
    fun test07_hash参数名_小写前缀仍出user() {
        addParamMapperFile()
        val s = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info WHERE id = #{u<caret>}</select>
            </mapper>
            """,
            "u",
        )
        assertTrue("`#{u` 应出 `user`（Java 标识符分支不受大小写修法影响），实际=$s", s.contains("user"))
    }

    /**
     * 反向守卫：放宽大小写**不等于**取消过滤。
     *
     * 若夹具退化成 `ALWAYS_TRUE`（或实现里把结果集匹配器整个换掉），本条会红——它保证上面的正向
     * 用例不是靠「什么都放行」蒙对的。
     */
    fun test08_无关前缀_不出任何候选() {
        addDefaultMapperFile()
        val s = stringsAt(
            """
            <mapper namespace="com.example.UserMapper">
              <select id="selectList">SELECT * FROM t_device_info zz<caret></select>
            </mapper>
            """,
            "zz",
        )
        assertTrue("前缀 `zz` 不应命中任何候选（过滤仍在），实际=$s", s.isEmpty())
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /**
     * 忠实复刻平台结果集的两道语义（IU-2024.3.7.1 源码实证）：
     *  - `addElement` = `CompletionResult.wrap(element, getPrefixMatcher(), sorter)` 的 null 判定，
     *    即「用**当前**匹配器筛一遍」——这正是历史旁路修不掉的那道筛；
     *  - `withPrefixMatcher` / `caseInsensitive` = `BaseCompletionResultSet` 同款：返回**新**结果集
     *    （共享 sink），`caseInsensitive` 用 `CamelHumpMatcher(prefix, caseSensitive = false)`。
     */
    private class MatcherResultSet(
        matcher: PrefixMatcher,
        private val sink: MutableList<LookupElement> = mutableListOf(),
    ) : CompletionResultSet(
        matcher,
        java.util.function.Consumer<CompletionResult> { },
        XmlSqlCompletionContributor(),
    ) {
        val collected: List<LookupElement> get() = sink

        override fun addElement(element: LookupElement) {
            if (prefixMatcher.prefixMatches(element)) sink += element
        }

        override fun withPrefixMatcher(matcher: PrefixMatcher): CompletionResultSet =
            MatcherResultSet(matcher, sink)

        override fun withPrefixMatcher(prefix: String): CompletionResultSet =
            MatcherResultSet(prefixMatcher.cloneWithPrefix(prefix), sink)

        override fun withRelevanceSorter(sorter: CompletionSorter): CompletionResultSet = this

        override fun addLookupAdvertisement(text: String) = Unit

        override fun caseInsensitive(): CompletionResultSet =
            withPrefixMatcher(CamelHumpMatcher(prefixMatcher.prefix, false))

        override fun restartCompletionOnPrefixChange(prefixCondition: ElementPattern<String>) = Unit

        override fun restartCompletionWhenNothingMatches() = Unit
    }
}
