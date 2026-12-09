package cn.song.mybatisplus.visualizer.psi.jpa

import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * 泛型基类实体解析单元测试（T-JpaGenericCoreMapParams 车道 A / T1）。
 *
 * 用户真实形态（demo PR #2）：方法声明在泛型基类，子类里**无限定名**调用，返回类型只有类型形参
 * `T`——旧实现只看「receiver 的第一泛型实参 / 返回类型的第一泛型实参」，`T` 解不出实体。
 * 本类固化「接收者 → 声明类」的类型替换口径：
 *  - 无限定名（隐式 `this`）+ 单层泛型基类 → 子类实参；
 *  - 显式 `this.` 限定 → 同上；
 *  - 接口 + 多层继承（`UserDaoImpl → UserDao → GenericDao<T>`）→ 子类实参；
 *  - 泛型子类（`GenericSubService<X>`）里的调用 → `T` 未绑定，**不猜**（null）。
 */
class MapParamsGenericEntityLocatorTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        myFixture.configureByText(
            "GenericCoreFixture.java",
            """
            import java.util.List;
            import java.util.Map;

            class TestUserEntity {
                private String username;
            }

            interface TestUserRepository {}

            /** 泛型基类：Map 查询方法声明在这里，返回类型是 List<T> / T。 */
            abstract class CoreCurdService<T, R> {
                List<T> findAllByParams(Map<String, Object> map) { return null; }
                T findOneByParams(Map<String, Object> map) { return null; }
            }

            /** 用户场景：子类无限定名调用。 */
            class TestUserService extends CoreCurdService<TestUserEntity, TestUserRepository> {
                void implicitThisCall() {
                    List<TestUserEntity> list = findAllByParams(Map.of("username_like", "wang"));
                }

                void qualifiedThisCall() {
                    List<TestUserEntity> list = this.findAllByParams(Map.of("username_like", "wang"));
                }
            }

            /** 接口 + 多层继承链。 */
            interface GenericDao<T> {
                List<T> findAllByParams(Map<String, Object> map);
            }

            interface UserDao extends GenericDao<TestUserEntity> {}

            class UserDaoImpl implements UserDao {
                void multiLevelCall() {
                    List<TestUserEntity> list = findAllByParams(Map.of("username_like", "wang"));
                }
            }

            /** 泛型子类：T 仍未绑定 → 不得猜成实体。 */
            class GenericSubService<X> extends CoreCurdService<X, TestUserRepository> {
                void unboundTypeParameterCall() {
                    List<X> list = findAllByParams(Map.of("username_like", "wang"));
                }
            }
            """.trimIndent(),
        )
    }

    /** 按「所在方法名」唯一定位其中的 `findAllByParams` 调用。 */
    private fun callIn(methodName: String): PsiMethodCallExpression {
        val method = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethod::class.java)
            .singleOrNull { it.name == methodName }
            ?: error("夹具缺少唯一方法: $methodName")
        return PsiTreeUtil.collectElementsOfType(method, PsiMethodCallExpression::class.java)
            .singleOrNull { it.methodExpression.referenceName == "findAllByParams" }
            ?: error("方法 $methodName 内缺少 findAllByParams 调用")
    }

    private fun located(methodName: String): MapParamsQueryModel {
        val model = MapParamsQueryLocator.locateCall(callIn(methodName))
        assertNotNull("应识别为 Map 参数查询", model)
        return model!!
    }

    fun testImplicitThisGenericBaseResolvesSubclassEntity() {
        val model = located("implicitThisCall")
        assertEquals(MapParamsKind.SELECT, model.kind)
        assertEquals("泛型基类的 T 应替换为子类实参", "TestUserEntity", model.entityClassName)
        assertEquals("TestUserEntity", model.entityClass?.name)
        assertEquals(listOf("username_like"), model.whereEntries.map { it.rawKey })
    }

    fun testExplicitThisQualifierResolvesSubclassEntity() {
        val model = located("qualifiedThisCall")
        assertEquals("显式 this 限定同样按子类实参解析", "TestUserEntity", model.entityClassName)
    }

    fun testMultiLevelInterfaceChainResolvesEntity() {
        val model = located("multiLevelCall")
        assertEquals("接口多层继承链也要走到声明类", "TestUserEntity", model.entityClassName)
    }

    fun testUnboundTypeParameterIsNotGuessedAsEntity() {
        val model = located("unboundTypeParameterCall")
        assertNull("T 未绑定到具体实体时不得猜", model.entityClass)
        assertNull("类名同样不猜", model.entityClassName)
    }
}
