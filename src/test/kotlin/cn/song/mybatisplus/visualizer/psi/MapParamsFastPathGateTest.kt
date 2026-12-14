package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryLocator
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * T-PerfSweep36 券03：gutter 快趟 Map 形态门 [ArgResolver.looksLikeMapArgument] 判据测试。
 *
 * 判据设计（性能分析第十一期 §5.2 #2）：快趟此前对 `*ByParams` 前门放行的调用跑完整
 * [ArgResolver.resolveMapLiteral]（变量实参 = resolve + initializer 递归 + 块内回扫）与
 * classifyArgument 的 `PsiClassType.resolve()`——快趟内做 resolve 属红线边缘。收口后快趟只付
 * 本门的 O(1) 文本判定，完整判定留给点击链（`SqlPreviewService.previewMapParams` →
 * `MapParamsQueryLocator.locate`，原路径不动）。
 *
 * 断言口径分两类：
 *  - **早退面**（零成本）：非 Map 形态实参——门 false 且快趟判定与 resolveMapLiteral 结论一致
 *    （文本形态本就解析不出 Map，无漏图标）；
 *  - **放行面**（同源）：Map 形态实参（demo 真实语料的全部四种形态）——门 true 且 locate 认领
 *    （门放行 → 点击链必出预览，无死图标）。
 *
 * 另有**真机验收回归**一组（2026-12-14）：形态 4（变量引用）的门是**两级**——名字词根门 +
 * 声明类型文本门。`countByParams(String paramStr)` + `countByParams(paramStr)` 这条真机读数里，
 * `paramStr` 命中 `param` 词根，若只有名字门就会放行 → 快趟出图标、点击链 locate 返回 null
 * → **死图标**。故本组断言「门 false **且** locateCall null」（后者证明点击链本来就无 SQL 可出）。
 */
class MapParamsFastPathGateTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        myFixture.configureByText(
            "UserRepository.java",
            """
            import java.util.HashMap;
            import java.util.List;
            import java.util.Map;

            public class UserRepository {
                private InnerRepository repo;

                List<UserEntity> findAllByParams(Map<String, Object> params) { return null; }

                void forms() {
                    // 形态 1：静态工厂（文本头 Map.of）
                    repo.findAllByParams(Map.of("name_eq", "张"));
                    // 形态 2：builder 链（文本头 MapUtil.builder）
                    repo.findAllByParams(MapUtil.builder().put("age_ge", 18).build());
                    // 形态 3：new 双括号（new + Map 类名）
                    repo.findAllByParams(new HashMap<String, Object>() {{
                        put("id_eq", 1L);
                    }});
                    // 形态 4：变量引用（名词根 param —— demo 形态二的真实命名）
                    Map<String, Object> params = Map.of("status_eq", 1);
                    repo.findAllByParams(params);
                    // 非 Map：字符串字面量 / Specification 变量 / 普通调用
                    repo.findAllByParams("rawName");
                    repo.findAllByParams(spec);
                    repo.findAllByParams(other.call());
                }

                void nonLiteralForms(java.util.ArrayList<String> list, Integer count) {
                    // 非 Map：new 非 Map 类型 / 非静态工厂调用
                    repo.findAllByParams(list);
                    repo.findAllByParams(String.valueOf(count));
                }

                interface InnerRepository {
                    List<UserEntity> findAllByParams(Object params);
                }
                interface Specification<T> {}
                class UserEntity { private Long id; }
                class Other { Object call() { return null; } }
            }

            class MapUtil {
                static MapBuilder builder() { return null; }
            }
            class MapBuilder {
                MapBuilder put(String key, Object value) { return this; }
                Map<String, Object> build() { return null; }
            }
            """.trimIndent(),
        )
    }

    /** 按调用次序取方法名调用的实参首表达式（Java PSI，与 MapParamsLocatorTest 同构）。 */
    private fun callArg(callIndex: Int): Pair<PsiMethodCallExpression, PsiExpression> {
        val javaFile = myFixture.file as PsiJavaFile
        val calls = PsiTreeUtil.findChildrenOfType(javaFile, PsiMethodCallExpression::class.java)
            .filter { it.methodExpression.referenceName == "findAllByParams" }
            .sortedBy { it.textRange.startOffset }
        return calls[callIndex] to calls[callIndex].argumentList.expressions.first()
    }

    // ------------------------------------------------------------------
    // 放行面：Map 形态（快趟照常出标记，点击链完整判定）
    // ------------------------------------------------------------------

    fun testGate_passesForStaticFactoryCall() {
        val (call, arg) = callArg(0)
        assertTrue("Map.of(...) 应放行", ArgResolver.looksLikeMapArgument(arg))
        assertNotNull("点击链 locate 应认领（无死图标）", MapParamsQueryLocator.locateCall(call))
    }

    fun testGate_passesForBuilderChain() {
        val (call, arg) = callArg(1)
        assertTrue("MapUtil.builder()...build() 应放行", ArgResolver.looksLikeMapArgument(arg))
        assertNotNull("点击链 locate 应认领（无死图标）", MapParamsQueryLocator.locateCall(call))
    }

    fun testGate_passesForNewDoubleBrace() {
        val (call, arg) = callArg(2)
        assertTrue("new HashMap<>() {{ ... }} 应放行", ArgResolver.looksLikeMapArgument(arg))
        assertNotNull("点击链 locate 应认领（无死图标）", MapParamsQueryLocator.locateCall(call))
    }

    fun testGate_passesForParamNamedVariable() {
        val (call, arg) = callArg(3)
        assertTrue("变量 params（名词根 param）应放行", ArgResolver.looksLikeMapArgument(arg))
        assertNotNull("点击链 locate 应认领（无死图标）", MapParamsQueryLocator.locateCall(call))
    }

    // ------------------------------------------------------------------
    // 早退面：非 Map 形态（零成本早退，与 resolveMapLiteral 结论一致）
    // ------------------------------------------------------------------

    fun testGate_rejectsStringLiteral() {
        val (_, arg) = callArg(4)
        assertFalse("字符串字面量应早退", ArgResolver.looksLikeMapArgument(arg))
    }

    fun testGate_rejectsSpecificationVariable() {
        val (_, arg) = callArg(5)
        assertFalse("Specification 变量（名字无 param/map 词根）应早退", ArgResolver.looksLikeMapArgument(arg))
    }

    fun testGate_rejectsNonFactoryMethodCall() {
        val (_, arg) = callArg(6)
        assertFalse("other.call() 非 Map 工厂形态应早退", ArgResolver.looksLikeMapArgument(arg))
    }

    fun testGate_rejectsArrayListVariable() {
        // MapParamsGutterTest.testNonMapArgumentIsNotAnchor 的同款形态：实参 new ArrayList<String>()
        val (_, arg) = callArg(7)
        assertFalse("new ArrayList 应早退", ArgResolver.looksLikeMapArgument(arg))
    }

    fun testGate_rejectsNonFactoryStaticCall() {
        val (_, arg) = callArg(8)
        assertFalse("String.valueOf(count) 非 Map 工厂形态应早退", ArgResolver.looksLikeMapArgument(arg))
    }

    /** 反向自证（计划 E7）：门放行面与早退面的分界确实由本判定驱动——null 实参直接放行交点击链。 */
    fun testGate_nullArgumentPassesThrough() {
        assertTrue("null 实参直接放行（快趟不替点击链定论）", ArgResolver.looksLikeMapArgument(null))
    }

    // ------------------------------------------------------------------
    // 真机验收回归（2026-12-14）：形态 4 的名字词根门必须再过声明类型文本门
    // ------------------------------------------------------------------

    /**
     * 真机读数复现（demo `MapParamsJpaController` 探针）：`countByParams` 在
     * [MapParamsQueryLocator] 的方法名单内 → 名字门放行；实参 `paramStr` 含全小写词根 `param`
     * → 只做名字门时 `looksLikeMapArgument` 为 true → gutter 出图标；但点击链
     * `MapParamsQueryLocator.locateCall` 返回 null → **死图标**。
     *
     * 修复后：声明类型文本门读到 `String`（非 Map）→ 门 false。`locateCall` 为 null 同时证明
     * 快趟放行在这条形态上必然换来死图标（不是「门放行→点击链认领」）。
     */
    fun testGate_rejectsStringParameterWhoseNameHitsParamRoot() {
        myFixture.configureByText("MapParamsJpaController.java", REGRESSION_FIXTURE)
        val (call, arg) = callArgOf("countByParams")
        assertTrue(
            "countByParams 应在 Map 参数方法名单内（名字门放行）",
            MapParamsQueryLocator.isMapParamsMethodName("countByParams"),
        )
        assertFalse(
            "String paramStr 名字词根命中但声明类型不是 Map → 门必须拒（否则死图标）",
            ArgResolver.looksLikeMapArgument(arg),
        )
        assertNull(
            "点击链 locateCall 本就无 SQL 可出（旧口径放行即死图标）",
            MapParamsQueryLocator.locateCall(call),
        )
    }

    /** 局部变量同款：`String paramsJson = ...`（全小写词根 + 声明在块内）→ 声明类型文本门拒。 */
    fun testGate_rejectsStringLocalVariableWhoseNameHitsParamRoot() {
        myFixture.configureByText("MapParamsJpaController.java", REGRESSION_FIXTURE)
        val (call, arg) = callArgOf("findByParams")
        assertFalse(
            "String paramsJson（局部变量，声明类型非 Map）→ 门必须拒",
            ArgResolver.looksLikeMapArgument(arg),
        )
        assertNull("点击链 locateCall 无 SQL 可出", MapParamsQueryLocator.locateCall(call))
    }

    /** 放行面补测：字段声明 `Map<String, Object> queryMap` → 类型文本门读字段声明类型放行。 */
    fun testGate_passesForMapTypedField() {
        myFixture.configureByText("MapParamsJpaController.java", REGRESSION_FIXTURE)
        val (call, arg) = callArgOf("countAllByParams")
        assertTrue("字段 queryMap（声明 Map<String, Object>）应放行", ArgResolver.looksLikeMapArgument(arg))
        assertNotNull("点击链 locate 应认领（无死图标）", MapParamsQueryLocator.locateCall(call))
    }

    /**
     * 声明取不到（带非 `this` 限定符的跨类引用 `other.params`）→ 按 KDoc 口径**保守拒**：
     * 宁可漏判去点击链补判，不出死图标。本用例把该取舍钉住（改回「名字命中即放行」会红）。
     */
    fun testGate_rejectsQualifiedReferenceWithUnreadableDeclaration() {
        myFixture.configureByText("MapParamsJpaController.java", REGRESSION_FIXTURE)
        val (_, arg) = callArgOf("pageByParams")
        assertFalse(
            "跨类限定引用 other.params 取不到声明类型 → 保守拒",
            ArgResolver.looksLikeMapArgument(arg),
        )
    }

    /**
     * 词根门大小写不敏感后的反向自证：驼峰 `pageParam`（大写 P）同样进 ② 类型门，声明是
     * `String` → 仍必须拒。没有 ② 时放宽词根门会立刻变成新的死图标来源。
     */
    fun testGate_rejectsCamelCaseParamRootWithNonMapType() {
        myFixture.configureByText("MapParamsJpaController.java", REGRESSION_FIXTURE)
        val (call, arg) = callArgOf("deleteByParams")
        assertFalse(
            "String pageParam（驼峰词根命中 + 非 Map 声明类型）→ 门必须拒",
            ArgResolver.looksLikeMapArgument(arg),
        )
        assertNull("点击链 locateCall 无 SQL 可出", MapParamsQueryLocator.locateCall(call))
    }

    /** 取指定方法名的首个调用及其首实参（回归组三个方法各只有一个同名调用）。 */
    private fun callArgOf(methodName: String): Pair<PsiMethodCallExpression, PsiExpression> {
        val javaFile = myFixture.file as PsiJavaFile
        val call = PsiTreeUtil.findChildrenOfType(javaFile, PsiMethodCallExpression::class.java)
            .filter { it.methodExpression.referenceName == methodName }
            .sortedBy { it.textRange.startOffset }
            .first()
        return call to call.argumentList.expressions.first()
    }

    private companion object {
        /**
         * 真机读数夹具（对应 demo `MapParamsJpaController` 的临时探针形态）：
         *  - `countByParams(paramStr)`：`paramStr` 是 `String` 形参，名字词根命中 `param`；
         *  - `findByParams(paramsJson)`：`paramsJson` 是 `String` 局部变量，名字词根同样命中；
         *  - `countAllByParams(queryMap)`：`queryMap` 是 `Map<String, Object>` 字段（放行面对照，
         *    驼峰命名，靠大小写不敏感的词根门进 ② 类型门）；
         *  - `pageByParams(other.params)`：跨类限定引用，声明类型取不到（保守拒对照）；
         *  - `deleteByParams(pageParam)`：驼峰词根 + `String` 声明（词根放宽后的反向自证）。
         */
        val REGRESSION_FIXTURE = """
            import java.util.List;
            import java.util.Map;

            public class MapParamsJpaController {
                private InnerRepository repository;
                private Other other;
                private Map<String, Object> queryMap;

                public long countByParams(String paramStr) {
                    return repository.countByParams(paramStr);
                }

                public List<Object> findByParams() {
                    String paramsJson = "{}";
                    return repository.findByParams(paramsJson);
                }

                public long countAllByParams() {
                    return repository.countAllByParams(queryMap);
                }

                public List<Object> pageByParams() {
                    return repository.pageByParams(other.params);
                }

                public int deleteByParams(String pageParam) {
                    return repository.deleteByParams(pageParam);
                }

                interface InnerRepository {
                    long countByParams(Object params);
                    List<Object> findByParams(Object params);
                    long countAllByParams(Object params);
                    List<Object> pageByParams(Object params);
                    int deleteByParams(Object params);
                }

                class Other {
                    String params;
                }
            }
        """.trimIndent()
    }
}
