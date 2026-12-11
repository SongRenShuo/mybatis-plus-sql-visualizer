package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.SqlValue
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiNewExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * [ArgResolver.resolveMapLiteral] 单元测试（T-MSW 车道 A 基础件）。
 *
 * 在 LightPlatform 虚拟项目里用真实 Java PSI 验证 Map 字面量静态展开：
 *  - `Map.of(k, v, ...)` / `Map.ofEntries(Map.entry(k, v), ...)`
 *  - Hutool `MapUtil.builder(...).put(...)....build()` / `.map()`（顺序必须与源码一致）
 *  - `new HashMap<>() {{ put(...); }}` 双括号初始化
 *  - 局部变量 → 初始化表达式（`resolveVariables` 开关）
 *  - 非 Map 表达式返回 null；Map 形态但键不可追 → `resolved=false`
 *
 * 桩说明：LightPlatform 没有 Hutool 依赖，桩类（`MapUtil` / `MapBuilder` / `Fake`）内联在
 * 测试代码里——与 `CriteriaQueryLocatorTest` 内联 JPA 接口的做法一致。
 */
class ArgResolverMapBuilderTest : BasePlatformTestCase() {

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** Hutool MapUtil/MapBuilder 桩 + 一个非 Map 的 builder 桩（负例守卫）。 */
    private val STUBS = """
        class MapUtil {
            static <K, V> MapBuilder<K, V> builder() { return null; }
            static <K, V> Map<K, V> of(K k, V v) { return null; }
        }

        class MapBuilder<K, V> {
            MapBuilder<K, V> put(K k, V v) { return this; }
            Map<K, V> build() { return null; }
            Map<K, V> map() { return null; }
        }

        class Fake {
            static FakeBuilder builder() { return null; }
        }

        class FakeBuilder {
            FakeBuilder name(String name) { return this; }
            Object build() { return null; }
        }
    """.trimIndent()

    /** 用给定方法体拼一个可解析的 Java 文件（桩类同文件内联，PSI 解析即可，不需要真编译）。 */
    private fun configure(methodBody: String) {
        val text = buildString {
            appendLine("import java.util.HashMap;")
            appendLine("import java.util.List;")
            appendLine("import java.util.Map;")
            appendLine()
            appendLine("public class MapLiteralDemo {")
            appendLine(methodBody)
            appendLine("    void anchor(Object value) { }")
            appendLine("}")
            appendLine()
            appendLine(STUBS)
        }
        myFixture.configureByText("MapLiteralDemo.java", text)
    }

    /** 按方法名取第一个同类调用（测试文件里每个被查方法名唯一）。 */
    private fun callNamed(name: String): PsiMethodCallExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .firstOrNull { it.methodExpression.referenceName == name }
            ?: error("未找到方法调用: $name")

    /** `anchor(...)` 的第一个实参表达式。 */
    private fun anchorArgument(): PsiExpression =
        callNamed("anchor").argumentList.expressions.first()

    /** 第一个 `new Xxx(...)` 表达式（按源码文本前缀匹配，不依赖类型解析）。 */
    private fun newExpression(prefix: String): PsiNewExpression =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiNewExpression::class.java)
            .firstOrNull { it.text.startsWith(prefix) }
            ?: error("未找到 new 表达式: $prefix")

    /** 断言非空并返回（避免测试里散落的 `!!`）。 */
    private fun requireLiteral(actual: ArgResolver.ResolvedMapLiteral?): ArgResolver.ResolvedMapLiteral {
        assertNotNull("应识别为 Map 字面量", actual)
        return actual!!
    }

    /** 断言展开结果的键序。 */
    private fun assertKeys(expected: List<String>, literal: ArgResolver.ResolvedMapLiteral) {
        assertEquals(expected, literal.entries.map { it.first })
    }

    // ------------------------------------------------------------------
    // Map.of / Map.ofEntries
    // ------------------------------------------------------------------

    fun testMapOf_键值对按源码顺序展开() {
        configure(
            """
                void demo() {
                    anchor(Map.of("name_like", "abc", "age_gt", 18));
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("of")))
        assertKeys(listOf("name_like", "age_gt"), literal)
        assertTrue("全部键值可静态解析", literal.resolved)

        val values = literal.entries.map { it.second }
        assertEquals("'abc'", (values[0] as SqlValue.Literal).raw)
        assertEquals("18", (values[1] as SqlValue.Literal).raw)
    }

    fun testMapOfEntries_每个entry调用展开为一条() {
        configure(
            """
                void demo() {
                    anchor(Map.ofEntries(Map.entry("name_like", "abc"), Map.entry("age_gt", 18)));
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("ofEntries")))
        assertKeys(listOf("name_like", "age_gt"), literal)
        assertTrue("全部键值可静态解析", literal.resolved)
    }

    fun testMapOf_空字面量零条目但可解析() {
        configure(
            """
                void demo() {
                    anchor(Map.of());
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("of")))
        assertTrue("空字面量可静态解析", literal.resolved)
        assertTrue("零条目", literal.entries.isEmpty())
    }

    // ------------------------------------------------------------------
    // Hutool builder 链
    // ------------------------------------------------------------------

    fun testBuilder链_put顺序反转成源码顺序() {
        // PSI 外层是最后一次 put，实现必须回溯成源码顺序 a, b
        configure(
            """
                void demo() {
                    anchor(MapUtil.builder().put("a", 1).put("b", 2).build());
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("build")))
        assertKeys(listOf("a", "b"), literal)
        assertTrue(literal.resolved)
    }

    fun testBuilder链_map终结方法同样识别() {
        configure(
            """
                void demo() {
                    anchor(MapUtil.builder().put("c", "x").map());
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("map")))
        assertKeys(listOf("c"), literal)
        assertTrue(literal.resolved)
    }

    fun testBuilder链_起点是MapBuilder变量() {
        configure(
            """
                void demo() {
                    MapBuilder<String, Object> b = MapUtil.builder();
                    anchor(b.put("name_like", "abc").build());
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("build")))
        assertKeys(listOf("name_like"), literal)
        assertTrue(literal.resolved)
    }

    fun test非Map的builder链返回null() {
        // 负例守卫：Lombok 风格 Xxx.builder()...build() 不能被当成 Map
        configure(
            """
                void demo() {
                    anchor(Fake.builder().name("x").build());
                }
            """.trimIndent(),
        )
        assertNull(ArgResolver.resolveMapLiteral(callNamed("build")))
    }

    // ------------------------------------------------------------------
    // 双括号初始化
    // ------------------------------------------------------------------

    fun test双括号初始化_块内put按源码顺序() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = new HashMap<String, Object>() {{
                        put("name_like", "abc");
                        put("age_gt", 18);
                    }};
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(newExpression("new HashMap")))
        assertKeys(listOf("name_like", "age_gt"), literal)
        assertTrue(literal.resolved)
    }

    fun test空HashMap是零条目的Map() {
        configure(
            """
                void demo() {
                    anchor(new HashMap<String, Object>());
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(newExpression("new HashMap")))
        assertTrue("空构造可静态解析", literal.resolved)
        assertTrue("零条目", literal.entries.isEmpty())
    }

    fun test带构造实参的HashMap内容不可知() {
        configure(
            """
                void demo(Map<String, Object> source) {
                    anchor(new HashMap<String, Object>(source));
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(newExpression("new HashMap")))
        assertFalse("拷贝构造的内容不可静态解析", literal.resolved)
    }

    // ------------------------------------------------------------------
    // 局部变量
    // ------------------------------------------------------------------

    fun test局部变量追踪到初始化表达式() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = Map.of("name_like", "abc");
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("name_like"), literal)
        assertTrue("初始化表达式可静态解析，结论应透传", literal.resolved)
    }

    fun test关闭变量追踪时变量返回null() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = Map.of("name_like", "abc");
                    anchor(params);
                }
            """.trimIndent(),
        )
        // M14.6「替换 ? 占位符」关闭：不追变量初始化，直接不认领
        assertNull(ArgResolver.resolveMapLiteral(anchorArgument(), resolveVariables = false))
    }

    // ------------------------------------------------------------------
    // 局部变量逐条 put（T-MSW 变量分支补全）
    //
    // 用户代码最常见的形态：先声明空 Map、逐条 put、再把变量传给 DAO 方法
    // （`CoreCurdService.findById` 与 demo `MapParamsJpaServiceImpl.findAllByParamsByVariables` 同形）。
    // 只取 `variable.initializer` 会把空 `new HashMap<>()` 当成空 Map——WHERE 整段消失。
    // ------------------------------------------------------------------

    fun test局部变量逐条put并入初始化() {
        configure(
            """
                void demo(Object username, Object status) {
                    Map<String, Object> params = new HashMap<>();
                    params.put("username_like", username);
                    params.put("status_eq", status);
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("username_like", "status_eq"), literal)
        assertTrue("键都是字面量，结构可解析", literal.resolved)
        assertTrue("运行时值降级为占位符", literal.entries[0].second.isPlaceholder)
    }

    fun test初始化条目在前put按源码顺序追加() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = new HashMap<String, Object>() {{
                        put("age_gt", 18);
                    }};
                    params.put("name_like", "abc");
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("age_gt", "name_like"), literal)
        assertTrue(literal.resolved)
    }

    fun test调用点之后的put不计入() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = new HashMap<>();
                    anchor(params);
                    params.put("name_like", "abc");
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertTrue("调用点之后的 put 与本次调用无关", literal.entries.isEmpty())
    }

    fun test循环内put不收集() {
        configure(
            """
                void demo(List<String> keys) {
                    Map<String, Object> params = new HashMap<>();
                    for (String key : keys) {
                        params.put(key, 1);
                    }
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertTrue("循环里的 put 数量与顺序静态不可知，不猜", literal.entries.isEmpty())
    }

    fun test条件块内put不收集() {
        configure(
            """
                void demo(boolean flag) {
                    Map<String, Object> params = new HashMap<>();
                    if (flag) params.put("name_like", "abc");
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertTrue("条件语句里的 put 不一定执行，不猜", literal.entries.isEmpty())
    }

    fun test重新赋值后保留已知条目并给warning() {
        // 重新赋值后的内容归属不明（`other` 静态不可知）：不猜新内容，但也不把已还原的条目丢掉——
        // 真丢掉就退回「无 WHERE 条件」，正是本次要修的形态；warning 负责说明可能不完整。
        configure(
            """
                void demo(Map<String, Object> other) {
                    Map<String, Object> params = new HashMap<>();
                    params.put("name_like", "abc");
                    params = other;
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("name_like"), literal)
        assertTrue("重新赋值 warning 不是阻断", literal.resolved)
        assertTrue(
            "应提示重新赋值: ${literal.notes}",
            literal.notes.any {
                it.contains("局部变量在调用前被重新赋值或交给其他方法，未静态还原") && it.contains("params")
            },
        )
    }

    // ------------------------------------------------------------------
    // putAll（可静态解析的源要合并；不可解析的源保留已知条目 + 可见 warning）
    // ------------------------------------------------------------------

    fun testPutAll合并Map字面量并保持源码顺序() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = new HashMap<>();
                    params.put("name_like", "abc");
                    params.putAll(Map.of("age_gt", 18, "id_in", List.of(1, 2)));
                    params.put("status_eq", 1);
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("name_like", "age_gt", "id_in", "status_eq"), literal)
        assertTrue("源是 Map.of 字面量，结论可静态解析", literal.resolved)
        assertEquals(
            "putAll 的条目必须与 multiEntries 一一对应（顺序不得错位）",
            literal.entries.map { it.first },
            literal.multiEntries.map { it.first },
        )
        assertEquals("putAll 里的集合字面量也要展开成多值", 2, literal.multiEntries.first { it.first == "id_in" }.second.size)
        assertTrue("源可静态解析时不留 warning: ${literal.notes}", literal.notes.isEmpty())
    }

    fun testPutAll合并已解析的局部变量() {
        configure(
            """
                void demo() {
                    Map<String, Object> base = Map.of("age_gt", 18);
                    Map<String, Object> params = new HashMap<>();
                    params.put("name_like", "abc");
                    params.putAll(base);
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("name_like", "age_gt"), literal)
        assertTrue(literal.resolved)
        assertTrue("源变量可追踪到 Map.of 时不留 warning: ${literal.notes}", literal.notes.isEmpty())
    }

    fun testPutAll源不可解析时保留已知条目并给warning() {
        configure(
            """
                void demo(Map<String, Object> other) {
                    Map<String, Object> params = new HashMap<>();
                    params.put("name_like", "abc");
                    params.putAll(other);
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("name_like"), literal)
        assertTrue("warning 不是阻断：已知条目照常出", literal.resolved)
        assertTrue(
            "应提示 putAll 源不可静态解析: ${literal.notes}",
            literal.notes.any {
                it.contains("putAll 的源不可静态解析，条件可能不完整") && it.contains("params.putAll(other)")
            },
        )
    }

    // ------------------------------------------------------------------
    // 不确定形态 → 可见 warning（不猜 SQL，但也不能只显示「无 WHERE 条件」）
    // ------------------------------------------------------------------

    fun test条件块内put给出可见warning() {
        configure(
            """
                void demo(boolean flag) {
                    Map<String, Object> params = new HashMap<>();
                    if (flag) params.put("name_like", "abc");
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertTrue("条件块里的 put 不一定执行，不猜内容", literal.entries.isEmpty())
        assertTrue("条件块 warning 不是阻断", literal.resolved)
        assertTrue(
            "应提示条件块内的 put: ${literal.notes}",
            literal.notes.any { it.contains("条件块/循环内的 put 未静态还原，条件可能不完整") && it.contains("params") },
        )
    }

    fun test循环内put给出可见warning() {
        configure(
            """
                void demo(List<String> keys) {
                    Map<String, Object> params = new HashMap<>();
                    for (String key : keys) {
                        params.put(key, 1);
                    }
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertTrue("循环里的 put 次数与顺序静态不可知，不猜内容", literal.entries.isEmpty())
        assertTrue("循环 warning 不是阻断", literal.resolved)
        assertTrue(
            "应提示循环内的 put: ${literal.notes}",
            literal.notes.any { it.contains("条件块/循环内的 put 未静态还原，条件可能不完整") && it.contains("params") },
        )
    }

    fun test把变量交给其他方法给出可见warning() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = new HashMap<>();
                    params.put("name_like", "abc");
                    fill(params);
                    anchor(params);
                }

                void fill(Map<String, Object> target) { }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("name_like"), literal)
        assertTrue(
            "应提示变量被交给其他方法: ${literal.notes}",
            literal.notes.any {
                it.contains("局部变量在调用前被重新赋值或交给其他方法，未静态还原") && it.contains("params")
            },
        )
    }

    fun test其他Map变更方法给出可见warning() {
        configure(
            """
                void demo() {
                    Map<String, Object> params = new HashMap<>();
                    params.put("name_like", "abc");
                    params.remove("age_gt");
                    anchor(params);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertKeys(listOf("name_like"), literal)
        assertTrue(
            "应提示其他变更方法: ${literal.notes}",
            literal.notes.any { it.contains("其他变更方法") && it.contains("params.remove(\"age_gt\")") },
        )
    }

    fun testMap类型形参不可静态解析() {
        configure(
            """
                void demo(Map<String, Object> requestParams) {
                    anchor(requestParams);
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(anchorArgument()))
        assertFalse("运行时 Map 内容不可知", literal.resolved)
        assertTrue("无已解析条目", literal.entries.isEmpty())
    }

    // ------------------------------------------------------------------
    // 非 Map / 不可解析
    // ------------------------------------------------------------------

    fun test非Map表达式返回null() {
        configure(
            """
                void demo() {
                    anchor(List.of("a", "b"));
                }
            """.trimIndent(),
        )
        assertNull(ArgResolver.resolveMapLiteral(anchorArgument()))
    }

    fun test字符串字面量返回null() {
        configure(
            """
                void demo() {
                    anchor("not a map");
                }
            """.trimIndent(),
        )
        assertNull(ArgResolver.resolveMapLiteral(anchorArgument()))
    }

    fun test键不可追踪时resolved为false() {
        configure(
            """
                void demo(String dynamicKey) {
                    anchor(Map.of(dynamicKey, 1));
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("of")))
        assertFalse("键是运行时值，不能猜列名", literal.resolved)
        assertTrue("不可解析的键不入条目", literal.entries.isEmpty())
    }

    fun test键是常量变量时可追踪() {
        configure(
            """
                void demo() {
                    final String key = "name_like";
                    anchor(Map.of(key, "abc"));
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("of")))
        assertKeys(listOf("name_like"), literal)
        assertTrue(literal.resolved)
    }

    fun test值不可静态解析时保留条目并降级占位() {
        configure(
            """
                void demo(Object runtimeValue) {
                    anchor(Map.of("name_like", runtimeValue));
                }
            """.trimIndent(),
        )
        val literal = requireLiteral(ArgResolver.resolveMapLiteral(callNamed("of")))
        assertKeys(listOf("name_like"), literal)
        assertTrue("键可解析即视为结构可解析", literal.resolved)
        assertTrue("运行时值降级为占位符", literal.entries.first().second.isPlaceholder)
    }
}
