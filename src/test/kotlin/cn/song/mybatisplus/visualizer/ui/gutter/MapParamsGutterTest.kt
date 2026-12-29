/**
 * k2j 适配注（T-SyncK2JMaster182 车道C 测试缺口收口）：
 * **依赖 C1（ui 根）待合并方法** `SqlPreviewService.previewMapParams(PsiElement)`
 * （master Kt L1216；本树 `JpaGutterLineMarkerProvider` 已引、Service 侧尚未并入——
 * 见 .wt-laneC LANE-REPORT §五）。并入前本类编译红为**预期态**。
 */
package cn.song.mybatisplus.visualizer.ui.gutter

import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

/**
 * T-MSW 车道 D：Map 参数后缀查询的 gutter 锚点测试。
 *
 * 覆盖契约 §5.3 的三条硬要求：
 *  - **正例**：`userRepository.findAllByParams(params)` / `deleteByParams(map)` 调用处出 JPA 图标；
 *  - **互斥**：与 `SqlGutterLineMarkerProvider` 场景 E（crud 名单，含 `findAll`）不重复出图标——
 *    `findAll(map)` 与 `findAll(spec)` 各自**有且只有**一个图标来源；
 *  - **门控**：接口声明行不标锚（锚点是调用处）、实参不是 Map 时不标锚（后缀/实参门控生效）。
 *
 * 图标计数口径与 [GutterIconDedupTest] 同源：同一方法名 leaf 上逐个 provider 调
 * [LineMarkerProvider.getLineMarkerInfo]，统计非 null 数量。
 */
class MapParamsGutterTest : BasePlatformTestCase() {

    private val jpaProvider: LineMarkerProvider = JpaGutterLineMarkerProvider()
    private val crudProvider: LineMarkerProvider = SqlGutterLineMarkerProvider()

    override fun setUp() {
        super.setUp()
        // O-97 治理（对齐 SqlPreviewServiceJpaCrudTest 惯例）：恢复出厂设置——图标总闸
        // showGutterIcon 与 jpaHql/other 分组开关都取默认全开，避免跨类全局设置态泄漏影响计数
        cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    /**
     * Map 参数 fixture：实体 + Repository 桩 + 三个锚点调用（查 / 删 / 改）。
     *
     * 实参用**双括号 HashMap**（契约 §2.2 认可形态，且不依赖 JDK 9 的 `Map.of`——测试夹具的
     * mock JDK 语言级别不可控）。
     */
    private val fixture = """
        import java.util.HashMap;
        import java.util.List;
        import java.util.Map;

        public class Demo {
            private UserRepository userRepository;

            public Object ops() {
                userRepository.findAllByParams(new HashMap<String, Object>() {{
                    put("userName_like", "ad");
                    put("id_gt", 10L);
                }});
                userRepository.deleteByParams(new HashMap<String, Object>() {{
                    put("id_eq", 1L);
                }});
                userRepository.updateByParams(
                    new HashMap<String, Object>() {{
                        put("userName_eq", "bob");
                    }},
                    new HashMap<String, Object>() {{
                        put("id_eq", 2L);
                    }}
                );
                return userRepository.findAll(new HashMap<String, Object>() {{
                    put("userName_eq", "carol");
                }});
            }
        }

        interface UserRepository extends JpaRepository<UserEntity, Long> {
            List<UserEntity> findAllByParams(Map<String, Object> params);
            List<UserEntity> findAll(Map<String, Object> params);
            void deleteByParams(Map<String, Object> params);
            void updateByParams(Map<String, Object> setValues, Map<String, Object> whereValues);
        }
        class JpaRepository<T, ID> {}

        @javax.persistence.Entity
        @javax.persistence.Table(name = "t_user")
        class UserEntity {
            @javax.persistence.Id
            private Long id;
            private String userName;
        }
    """.trimIndent()

    /** 调用处的方法名 leaf（父级为 PsiReferenceExpression，排除接口声明行）。 */
    private fun callIdentifier(name: String): PsiIdentifier =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiIdentifier::class.java)
            .first { it.text == name && it.parent is PsiReferenceExpression }

    /** 方法声明处的方法名 leaf（父级为 PsiMethod）。 */
    private fun declarationIdentifier(name: String): PsiIdentifier =
        PsiTreeUtil.collectElementsOfType(myFixture.file, PsiIdentifier::class.java)
            .first { it.text == name && it.parent is PsiMethod }

    /** 同一 leaf 上「JPA provider + 场景 E provider」产生的图标总数。 */
    private fun iconSourceCount(leaf: PsiIdentifier): Int =
        listOf(jpaProvider, crudProvider).count { it.getLineMarkerInfo(leaf) != null }

    fun testFindAllByParamsCallProducesJpaIcon() {
        myFixture.configureByText("Demo.java", fixture)
        val leaf = callIdentifier("findAllByParams")
        assertNotNull("findAllByParams 调用处应产生 JPA gutter 图标", jpaProvider.getLineMarkerInfo(leaf))
        assertEquals("findAllByParams 调用行应恰 1 个图标来源（JPA provider；场景 E 不认领该名字）", 1, iconSourceCount(leaf))
    }

    fun testDeleteByParamsCallProducesJpaIcon() {
        myFixture.configureByText("Demo.java", fixture)
        val leaf = callIdentifier("deleteByParams")
        assertNotNull("deleteByParams 调用处应产生 JPA gutter 图标", jpaProvider.getLineMarkerInfo(leaf))
        assertEquals("deleteByParams 调用行应恰 1 个图标来源", 1, iconSourceCount(leaf))
    }

    fun testUpdateByParamsCallProducesJpaIcon() {
        myFixture.configureByText("Demo.java", fixture)
        val leaf = callIdentifier("updateByParams")
        assertNotNull("updateByParams 调用处应产生 JPA gutter 图标", jpaProvider.getLineMarkerInfo(leaf))
        assertEquals("updateByParams 调用行应恰 1 个图标来源", 1, iconSourceCount(leaf))
    }

    fun testFindAllWithMapHasExactlyOneIconSource() {
        // 互斥核心用例：`findAll` 在 JpaCrudOperationConverter.crudAnchorMethodNames 内，由
        // SqlGutterLineMarkerProvider 场景 E 承载 → 本 provider 让位（不双图标）；但**不能变成零图标**
        // ——场景 E 的点击经 preview() 的 Map 参数前置分支产出后缀 SQL（不是全表 SELECT）。
        myFixture.configureByText("Demo.java", fixture)
        val leaf = callIdentifier("findAll")
        assertNull("findAll(map) 不应由 JPA provider 重复标注（场景 E 已承载）", jpaProvider.getLineMarkerInfo(leaf))
        assertEquals("findAll(map) 调用行应恰 1 个图标来源", 1, iconSourceCount(leaf))
    }

    fun testFindAllWithSpecificationNotClaimedAsMapAnchor() {
        // findAll(spec) 与 findAll(map) 互斥：实参不是 Map → isAnchor=false，本 provider 零标注；
        // executor 分支同样让位（findAll 在 crud 名单内），图标由场景 E 提供。
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private UserRepository userRepository;

                public Object ops(Specification<UserEntity> spec) {
                    return userRepository.findAll(spec);
                }
            }

            interface UserRepository extends JpaRepository<UserEntity, Long> {
                java.util.List<UserEntity> findAll(Specification<UserEntity> spec);
            }
            class JpaRepository<T, ID> {}
            // 名称与 Spring Data 的 Specification 同形（桩声明，避免夹具引入真实依赖）
            interface Specification<T> {}

            @javax.persistence.Entity
            @javax.persistence.Table(name = "t_user")
            class UserEntity {
                @javax.persistence.Id
                private Long id;
            }
            """.trimIndent(),
        )
        val leaf = callIdentifier("findAll")
        assertNull("findAll(spec) 不应被 Map 参数分支认领", jpaProvider.getLineMarkerInfo(leaf))
    }

    fun testInterfaceDeclarationLineHasNoMapAnchor() {
        // 锚点是**调用处**：Repository 接口声明行的同名方法名不标锚（与派生查询声明锚点分道，
        // 避免同一方法既有声明图标又有调用图标两处定位混乱）。
        myFixture.configureByText("Demo.java", fixture)
        val leaf = declarationIdentifier("findAllByParams")
        assertNull("接口声明行的 findAllByParams 不应产生调用锚点", jpaProvider.getLineMarkerInfo(leaf))
    }

    fun testNonMapArgumentIsNotAnchor() {
        // 方法名在 Map 名单内，但实参不是 Map（ArrayList）→ 后缀/实参门控拒绝，零标注。
        myFixture.configureByText(
            "Demo.java",
            """
            import java.util.ArrayList;
            import java.util.List;

            public class Demo {
                private UserRepository userRepository;

                public Object ops() {
                    return userRepository.findAllByParams(new ArrayList<String>());
                }
            }

            interface UserRepository extends JpaRepository<UserEntity, Long> {
                List<UserEntity> findAllByParams(Object params);
            }
            class JpaRepository<T, ID> {}

            @javax.persistence.Entity
            @javax.persistence.Table(name = "t_user")
            class UserEntity {
                @javax.persistence.Id
                private Long id;
            }
            """.trimIndent(),
        )
        val leaf = callIdentifier("findAllByParams")
        assertNull("实参不是 Map 时不应产生 Map 参数图标", jpaProvider.getLineMarkerInfo(leaf))
    }

    /**
     * 真机验收回归（2026-12-14，死图标）：方法名 `countByParams` 在 Map 参数名单内（名字门放行），
     * 实参 `paramStr` 是 `String` 变量——全小写词根 `param` 命中快趟的名字门。快趟的声明类型文本门
     * 必须拒：否则 gutter 出图标，点击链 `MapParamsQueryLocator.locateCall` 却拿不到 SQL → 死图标
     * （券03 之前 `isAnchor(call)` 会 resolve 出 `String` 而拒，故属券03 引入的回归）。
     */
    fun testStringParamArgumentIsNotAnchor() {
        myFixture.configureByText(
            "Demo.java",
            """
            public class Demo {
                private UserRepository userRepository;

                private long countByParams(String paramStr) {
                    return userRepository.countByParams(paramStr);
                }
            }

            interface UserRepository extends JpaRepository<UserEntity, Long> {
                long countByParams(Object params);
            }
            class JpaRepository<T, ID> {}

            @javax.persistence.Entity
            @javax.persistence.Table(name = "t_user")
            class UserEntity {
                @javax.persistence.Id
                private Long id;
            }
            """.trimIndent(),
        )
        val leaf = callIdentifier("countByParams")
        assertNull(
            "实参是 String paramStr（名字词根巧合）时不应产生 Map 参数图标——否则是死图标",
            jpaProvider.getLineMarkerInfo(leaf),
        )
    }
}
