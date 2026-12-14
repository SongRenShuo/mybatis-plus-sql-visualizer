package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryLocator
import com.intellij.psi.PsiExpression
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
}
