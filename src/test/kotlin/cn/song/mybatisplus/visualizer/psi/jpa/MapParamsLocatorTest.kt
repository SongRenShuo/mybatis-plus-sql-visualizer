package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.SqlValue
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * MapParamsQueryLocator 单元测试（T-MSW 车道 B，契约 §3.2）。
 *
 * LightPlatform 虚拟项目 + 真实 Java PSI：内联 `JpaRepository` / `Pageable` / `Sort` /
 * Hutool `MapUtil`+`MapBuilder` 桩（测试环境无 Spring Data / Hutool classpath，与
 * `DerivedMethodLocatorTest` 内联基类同模式），验证：
 *  - 方法名清单门控（含 `findAll` 只认 Map 实参）
 *  - 实体泛型解析（receiver 泛型 / 返回类型泛型 / 两者皆无 → null）
 *  - kind 判定（SELECT / COUNT / PAGE / DELETE / UPDATE）
 *  - UPDATE 的 SET / WHERE 分工（名字优先、位置兜底）
 *  - Pageable / Sort 静态解析
 *  - 未知后缀透传、MapUtil.builder 链保序、集合字面量多值展开
 */
class MapParamsLocatorTest : BasePlatformTestCase() {

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    override fun setUp() {
        super.setUp()
        myFixture.configureByText(
            "UserRepository.java",
            """
            import java.util.List;
            import java.util.Map;
            import java.util.Arrays;

            public interface UserRepository extends JpaRepository<UserEntity, Long> {
                List<UserEntity> findAllByParams(Map<String, Object> params);
                List<UserEntity> findAllByParams(Map<String, Object> params, Sort sort);
                List<UserEntity> findAll(Map<String, Object> params);
                List<UserEntity> findAll(Specification<UserEntity> spec);
                List<UserEntity> findAllByParamsNoMap(String name);
                UserEntity findOneByParams(Map<String, Object> params);
                UserEntity findOneByParams(String name);
                UserEntity getByParams(Map<String, Object> params);
                UserEntity findEntityByParams(Map<String, Object> params);
                long countByParams(Map<String, Object> params);
                List<UserEntity> pageByParams(Map<String, Object> params, Pageable pageable);
                void deleteByParams(Map<String, Object> params);
                int updateByParams(Map<String, Object> set, Map<String, Object> where);
                int updateAllByParams(Map<String, Object> a, Map<String, Object> b);
                int updateAllByParams(Map<String, Object> params);
            }

            interface JpaRepository<T, ID> {}

            interface Specification<T> {}

            interface Pageable {}

            class PageRequest implements Pageable {
                static PageRequest of(int page, int size) { return null; }
            }

            class Sort {
                static Sort by(String... properties) { return null; }
                static Sort by(Direction direction, String... properties) { return null; }
                static Sort unsorted() { return null; }
                Sort ascending() { return this; }
                Sort descending() { return this; }
                Sort and(Sort sort) { return this; }
                enum Direction { ASC, DESC }
            }

            class UserEntity {
                private Long id;
                private String name;
                private Integer age;
            }

            class MapUtil {
                static MapBuilder builder() { return null; }
            }

            class MapBuilder {
                MapBuilder put(String key, Object value) { return this; }
                Map<String, Object> build() { return null; }
            }

            class UserService {
                private UserRepository userRepository;
                private JpaRepository<UserEntity, Long> genericRepository;
                /** 运行时字段：无初始化表达式，键不可静态追踪。 */
                private String runtimeKey;

                void queries() {
                    Map<String, Object> params = Map.of("name_like", "张", "age_ge", 18);
                    Map<String, Object> paramsWithSort = Map.of("name_like", "张");
                    Map<String, Object> paramsWithSortVar = Map.of("age_ge", 18);
                    Map<String, Object> unresolvedParams = Map.of(runtimeKey, "x");
                    Map<String, Object> unknownSuffixParams = Map.of("name_foo", "x");
                    Map<String, Object> built = MapUtil.builder()
                        .put("name_eq", "张")
                        .put("age_in", Arrays.asList(1, 2))
                        .build();
                    Map<String, Object> oneParams = Map.of("username_like", "wang");
                    Map<String, Object> transformParams = Map.of("create_time_gtFormatDate", "2026-01-01", "id_inInteger", "1,2,3");
                    String rawName = "wang";
                    Sort sortVar = Sort.by(Sort.Direction.DESC, "name");
                    /** 条件块内 put：静态不可知，只能给可见 warning。 */
                    Map<String, Object> conditionalParams = Map.of("name_like", "张");
                    if (sortVar != null) conditionalParams.put("age_ge", 18);

                    UserEntity one = userRepository.findOneByParams(oneParams);
                    UserEntity oneByName = userRepository.findOneByParams(rawName);
                    UserEntity got = userRepository.getByParams(oneParams);
                    UserEntity foundEntity = userRepository.findEntityByParams(oneParams);
                    List<UserEntity> transformList = userRepository.findAllByParams(transformParams);
                    List<UserEntity> a = userRepository.findAllByParams(params);
                    List<UserEntity> b = userRepository.findAllByParams(paramsWithSort, Sort.by("createTime").descending());
                    List<UserEntity> c = userRepository.findAllByParams(paramsWithSortVar, sortVar);
                    List<UserEntity> d = userRepository.findAllByParams(built);
                    List<UserEntity> e = userRepository.findAllByParams(unresolvedParams);
                    List<UserEntity> k = userRepository.findAllByParams(unknownSuffixParams);
                    List<UserEntity> m = userRepository.findAllByParams(conditionalParams);
                    List<UserEntity> f = userRepository.findAll(params);
                    List<UserEntity> g = userRepository.findAll((Specification<UserEntity>) null);
                    List<UserEntity> h = genericRepository.findAllByParams(params);
                    long i = userRepository.countByParams(params);
                    List<UserEntity> j = userRepository.pageByParams(params, PageRequest.of(2, 20));
                    userRepository.deleteByParams(params);
                    userRepository.updateByParams(Map.of("name", "李"), Map.of("id", 1));
                    userRepository.updateAllByParams(Map.of("name", "李"), Map.of("id", 9));
                    userRepository.updateAllByParams(Map.of("name", "李"));
                    userRepository.findAllByParamsNoMap("x");
                }
            }
            """.trimIndent(),
        )
    }

    /** 按方法名 + 首真实参文本 + 实参个数 + receiver 文本唯一定位调用。 */
    private fun findCall(
        methodName: String,
        firstArgEquals: String? = null,
        argumentCount: Int? = null,
        qualifierContains: String? = null,
        firstArgContains: String? = null,
    ): PsiMethodCallExpression {
        val calls = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
        val matches = calls.filter { call ->
            val firstArgText = call.argumentList.expressions.firstOrNull()?.text
            call.methodExpression.referenceName == methodName &&
                (argumentCount == null || call.argumentList.expressions.size == argumentCount) &&
                (firstArgEquals == null || firstArgText == firstArgEquals) &&
                (firstArgContains == null || firstArgText?.contains(firstArgContains) == true) &&
                (
                    qualifierContains == null ||
                        call.methodExpression.qualifierExpression?.text?.contains(qualifierContains) == true
                    )
        }
        assertEquals("调用应唯一命中（$methodName/$firstArgEquals/$argumentCount）", 1, matches.size)
        return matches.single()
    }

    private fun located(call: PsiMethodCallExpression): MapParamsQueryModel {
        val model = MapParamsQueryLocator.locateCall(call)
        assertNotNull("应识别为 Map 参数查询", model)
        return model!!
    }

    // ------------------------------------------------------------------
    // 基本识别
    // ------------------------------------------------------------------

    fun testFindAllByParamsRecognized() {
        val model = located(findCall("findAllByParams", "params", 1, "userRepository"))
        assertEquals("findAllByParams", model.methodName)
        assertEquals(MapParamsKind.SELECT, model.kind)
        assertEquals(listOf("name_like", "age_ge"), model.whereEntries.map { it.rawKey })
        assertEquals(MapSuffixOp.LIKE, model.whereEntries[0].op)
        assertEquals("name", model.whereEntries[0].propertyPath)
        assertEquals(MapSuffixOp.GE, model.whereEntries[1].op)
        assertEquals("18", (model.whereEntries[1].values.single() as SqlValue.Literal).raw)
        assertFalse("正常形态不应阻断", model.unresolved)
        assertTrue("无后缀键之外的键不应有警告: ${model.unresolvedReason}", model.unresolvedReason == null)
    }

    fun testEntityResolvedFromReturnType() {
        val model = located(findCall("findAllByParams", "params", 1, "userRepository"))
        // receiver 是裸 UserRepository（无类型实参）→ 走返回类型 List<UserEntity> 兜底
        assertEquals("UserEntity", model.entityClassName)
        assertEquals("UserEntity", model.entityClass?.name)
    }

    fun testEntityResolvedFromReceiverGeneric() {
        val model = located(findCall("findAllByParams", "params", 1, "genericRepository"))
        assertEquals("UserEntity", model.entityClassName)
    }

    fun testVoidDeleteWithRawReceiverHasNoEntity() {
        // 已记录边界（契约 §3.2 规则 3「不猜」）：receiver 裸接口 + void 返回 → 实体不可解析。
        // 若日后补上「containing class superType 泛型」兜底，本用例应改为正例。
        val model = located(findCall("deleteByParams", "params", 1))
        assertEquals(MapParamsKind.DELETE, model.kind)
        assertNull("契约要求不猜：两路泛型都取不到时 entityClass 为 null", model.entityClass)
    }

    // ------------------------------------------------------------------
    // 门控
    // ------------------------------------------------------------------

    fun testUnknownMethodNameNotRecognized() {
        val call = findCall("findAllByParamsNoMap", argumentCount = 1)
        assertNull("方法名不在清单内不得认领", MapParamsQueryLocator.locateCall(call))
        assertFalse(MapParamsQueryLocator.isAnchor(call))
    }

    fun testFindAllRequiresMapArgument() {
        // findAll(Map) 认领
        val withMap = findCall("findAll", "params", 1)
        assertEquals(MapParamsKind.SELECT, located(withMap).kind)

        // findAll(Specification) 不认领（不得抢现有 Specification 预览）
        val withSpec = findCall("findAll", argumentCount = 1, firstArgContains = "Specification")
        assertNull(MapParamsQueryLocator.locateCall(withSpec))
    }

    // ------------------------------------------------------------------
    // 用户框架方法名（T-JpaGenericCoreMapParams T2）
    // ------------------------------------------------------------------

    fun testFindOneByParamsRecognizedAsSelect() {
        val model = located(findCall("findOneByParams", "oneParams", 1))
        assertEquals("findOneByParams", model.methodName)
        assertEquals(MapParamsKind.SELECT, model.kind)
        val entry = model.whereEntries.single()
        assertEquals("username_like", entry.rawKey)
        assertEquals("username", entry.propertyPath)
        assertEquals(MapSuffixOp.LIKE, entry.op)
        assertNull("单条查询不应带降级说明: ${model.unresolvedReason}", model.unresolvedReason)
    }

    fun testUserFrameworkSingleQueryNamesRecognized() {
        listOf("getByParams", "findEntityByParams").forEach { name ->
            val model = located(findCall(name, "oneParams", 1))
            assertEquals(name, model.methodName)
            assertEquals("$name 应判为 SELECT", MapParamsKind.SELECT, model.kind)
        }
    }

    fun testNewSelectNamesStillRequireMapArgument() {
        // 同名重载但不带 Map 实参（findOneByParams(String)）→ 不认领：T2 只加名字，门控不变
        assertNull(
            "非 Map 实参不得认领",
            MapParamsQueryLocator.locateCall(findCall("findOneByParams", "rawName", 1)),
        )
        assertFalse(MapParamsQueryLocator.isAnchor(findCall("findOneByParams", "rawName", 1)))
    }

    fun testLegacyFindAllBehaviorUnchanged() {
        // T2 不碰 findAll 的 Map 实参门控：带 Map 认领、带 Specification 仍不认领
        assertEquals(MapParamsKind.SELECT, located(findCall("findAll", "params", 1)).kind)
        assertNull(
            MapParamsQueryLocator.locateCall(
                findCall("findAll", argumentCount = 1, firstArgContains = "Specification"),
            ),
        )
    }

    // ------------------------------------------------------------------
    // 值转换族 warning（T3 语义标注：只加提示，不改条件语义）
    // ------------------------------------------------------------------

    fun testValueTransformWarningsVisibleAndSemanticsUnchanged() {
        val model = located(findCall("findAllByParams", "transformParams", 1))
        val reason = model.unresolvedReason
        assertNotNull("值转换族应带可见说明", reason)
        assertTrue(
            "应提示日期格式转换未复现: $reason",
            reason!!.contains("日期格式转换未复现（值按字面量保留）: create_time_gtFormatDate"),
        )
        assertTrue(
            "应提示整数转换未复现: $reason",
            reason.contains("整数转换未复现（值按逗号拆分）: id_inInteger"),
        )
        assertFalse("值转换提示不是阻断性降级", model.unresolved)

        // 语义不变：算子照旧映射，值仍是单条（不做 DateUtil.parse / Integer.valueOf 复现）
        val dateEntry = model.whereEntries.first { it.rawKey == "create_time_gtFormatDate" }
        assertEquals(MapSuffixOp.GT, dateEntry.op)
        assertEquals("create_time", dateEntry.propertyPath)
        assertEquals(1, dateEntry.values.size)
        val inEntry = model.whereEntries.first { it.rawKey == "id_inInteger" }
        assertEquals(MapSuffixOp.IN, inEntry.op)
        assertEquals("id", inEntry.propertyPath)
        assertEquals(1, inEntry.values.size)
    }

    // ------------------------------------------------------------------
    // kind
    // ------------------------------------------------------------------

    fun testCountKind() {
        val model = located(findCall("countByParams", "params", 1))
        assertEquals(MapParamsKind.COUNT, model.kind)
    }

    fun testDeleteKind() {
        assertEquals(MapParamsKind.DELETE, located(findCall("deleteByParams", "params", 1)).kind)
    }

    fun testUpdateKindWithNamedMaps() {
        val model = located(findCall("updateByParams", argumentCount = 2, firstArgContains = "Map.of"))
        assertEquals(MapParamsKind.UPDATE, model.kind)
        // 名字优先：set → SET，where → WHERE
        assertEquals(listOf("name"), model.setEntries.map { it.rawKey })
        assertEquals(listOf("id"), model.whereEntries.map { it.rawKey })
    }

    fun testUpdateKindWithUnnamedMapsPutsLastInSet() {
        val model = located(findCall("updateAllByParams", argumentCount = 2, firstArgContains = "Map.of"))
        assertEquals(MapParamsKind.UPDATE, model.kind)
        // 名字无信息 → 位置兜底：最后一个为 SET
        assertEquals(listOf("id"), model.setEntries.map { it.rawKey })
        assertEquals(listOf("name"), model.whereEntries.map { it.rawKey })
    }

    fun testUpdateWithSingleMapGoesToWhere() {
        val model = located(findCall("updateAllByParams", argumentCount = 1, firstArgContains = "Map.of"))
        assertEquals(MapParamsKind.UPDATE, model.kind)
        assertTrue("单 Map 名字不明时按 WHERE（避免全表 UPDATE）", model.setEntries.isEmpty())
        assertEquals(listOf("name"), model.whereEntries.map { it.rawKey })
    }

    // ------------------------------------------------------------------
    // 分页 / 排序
    // ------------------------------------------------------------------

    fun testPageRequestStaticResolution() {
        val model = located(findCall("pageByParams", "params", 2))
        assertEquals(MapParamsKind.PAGE, model.kind)
        assertEquals(MapParamsPage(page = 2, size = 20), model.page)
    }

    fun testSortChainResolution() {
        val model = located(findCall("findAllByParams", "paramsWithSort", 2))
        assertEquals(listOf(MapParamsOrder("createTime", asc = false)), model.orderBy)
        assertNull("排序解析成功时不应留降级说明: ${model.unresolvedReason}", model.unresolvedReason)
    }

    fun testSortVariableWithDirectionResolution() {
        val model = located(findCall("findAllByParams", "paramsWithSortVar", 2))
        assertEquals(listOf(MapParamsOrder("name", asc = false)), model.orderBy)
    }

    // ------------------------------------------------------------------
    // 键值对细节
    // ------------------------------------------------------------------

    fun testMapUtilBuilderKeepsPutOrder() {
        val model = located(findCall("findAllByParams", "built", 1))
        assertEquals(listOf("name_eq", "age_in"), model.whereEntries.map { it.rawKey })
        assertEquals(MapSuffixOp.EQ, model.whereEntries[0].op)
        // 集合字面量值展开成多值（`Arrays.asList(1, 2)`）
        assertEquals(2, model.whereEntries[1].values.size)
    }

    fun testUnknownSuffixCarriedOnEntry() {
        val model = located(findCall("findAllByParams", "unknownSuffixParams", 1))
        val entry = model.whereEntries.single()
        assertEquals("name_foo", entry.rawKey)
        assertEquals("name", entry.propertyPath)
        assertNull("未知后缀不得猜语义", entry.op)
        assertEquals("foo", entry.unsupportedSuffix)
        assertFalse("未知后缀不是阻断性降级", model.unresolved)
    }

    fun testUntraceableMapKeyMarksUnresolved() {
        val model = located(findCall("findAllByParams", "unresolvedParams", 1))
        assertTrue("键非字符串字面量应阻断", model.unresolved)
        assertNotNull("应带降级说明", model.unresolvedReason)
    }

    // ------------------------------------------------------------------
    // 不确定形态的可见 warning（ArgResolver 的 notes 必须能进 model.unresolvedReason，
    // 否则面板上只剩「无 WHERE 条件」，用户看不出条件是被静态还原漏掉的）
    // ------------------------------------------------------------------

    fun testConditionalPutWarningSurfacesInUnresolvedReason() {
        val model = located(findCall("findAllByParams", "conditionalParams", 1))
        assertEquals("条件块内的 put 不猜内容", listOf("name_like"), model.whereEntries.map { it.rawKey })
        assertFalse("warning 不是阻断性降级", model.unresolved)
        val reason = model.unresolvedReason
        assertNotNull("条件块内的 put 应留下可见说明", reason)
        assertTrue(
            "应带条件块 warning: $reason",
            reason!!.contains("条件块/循环内的 put 未静态还原，条件可能不完整") &&
                reason.contains("conditionalParams"),
        )
    }

    // ------------------------------------------------------------------
    // 锚点判定（gutter / 转化入口用）
    // ------------------------------------------------------------------

    fun testIsAnchorTrueForMapCall() {
        val call = findCall("findAllByParams", "params", 1, "userRepository")
        assertTrue(MapParamsQueryLocator.isAnchor(call))
        // 从方法名标识符出发同样命中（gutter 锚点形态）
        val nameElement = call.methodExpression.referenceNameElement
        assertNotNull(nameElement)
        assertTrue(MapParamsQueryLocator.isAnchor(nameElement!!))
    }

    fun testIsAnchorFalseForNonMapCall() {
        val call = findCall("findAll", argumentCount = 1, firstArgContains = "Specification")
        assertFalse(MapParamsQueryLocator.isAnchor(call))
    }
}
