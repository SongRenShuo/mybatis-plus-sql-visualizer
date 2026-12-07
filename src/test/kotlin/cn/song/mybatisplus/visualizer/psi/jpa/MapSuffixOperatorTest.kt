package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.LikePosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [MapSuffixOperator] 单元测试（T-MSW 车道 A 基础件）。
 *
 * 纯 JUnit4（不 import `com.intellij`）：后缀解析是纯字符串规则，不需要 PSI 夹具，
 * 这样即使平台测试环境起不来也能跑。
 *
 * 覆盖：全部 20 个算子的别名、大小写、无后缀、未知后缀、属性名带下划线、属性路径、
 * like 四个方向、查询级算子判定。
 */
class MapSuffixOperatorTest {

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    /** 断言解析出的算子与属性路径。 */
    private fun assertParsed(rawKey: String, expectedOp: MapSuffixOp, expectedProperty: String) {
        val parsed = MapSuffixOperator.parse(rawKey)
        assertEquals("rawKey 应原样保留: $rawKey", rawKey, parsed.rawKey)
        assertEquals("op 不符: $rawKey", expectedOp, parsed.op)
        assertEquals("propertyPath 不符: $rawKey", expectedProperty, parsed.propertyPath)
        assertNull("已知后缀不应带 unsupportedSuffix: $rawKey", parsed.unsupportedSuffix)
    }

    // ------------------------------------------------------------------
    // 全部算子（主别名）
    // ------------------------------------------------------------------

    @Test
    fun `每个算子的主别名都能解析`() {
        assertParsed("name_eq", MapSuffixOp.EQ, "name")
        assertParsed("name_ne", MapSuffixOp.NE, "name")
        assertParsed("age_gt", MapSuffixOp.GT, "age")
        assertParsed("age_ge", MapSuffixOp.GE, "age")
        assertParsed("age_lt", MapSuffixOp.LT, "age")
        assertParsed("age_le", MapSuffixOp.LE, "age")
        assertParsed("name_like", MapSuffixOp.LIKE, "name")
        assertParsed("name_likeleft", MapSuffixOp.LIKE_LEFT, "name")
        assertParsed("name_likeright", MapSuffixOp.LIKE_RIGHT, "name")
        assertParsed("name_likeexact", MapSuffixOp.LIKE_EXACT, "name")
        assertParsed("name_notlike", MapSuffixOp.NOT_LIKE, "name")
        assertParsed("id_in", MapSuffixOp.IN, "id")
        assertParsed("id_notin", MapSuffixOp.NOT_IN, "id")
        assertParsed("deleted_isnull", MapSuffixOp.IS_NULL, "deleted")
        assertParsed("deleted_isnotnull", MapSuffixOp.IS_NOT_NULL, "deleted")
        assertParsed("create_time_between", MapSuffixOp.BETWEEN, "create_time")
        assertParsed("create_time_notbetween", MapSuffixOp.NOT_BETWEEN, "create_time")
        assertParsed("id_orderby", MapSuffixOp.ORDER_BY, "id")
        assertParsed("id_asc", MapSuffixOp.ASC, "id")
        assertParsed("id_desc", MapSuffixOp.DESC, "id")
        assertParsed("status_groupby", MapSuffixOp.GROUP_BY, "status")
    }

    // ------------------------------------------------------------------
    // 别名
    // ------------------------------------------------------------------

    @Test
    fun `EQ别名 equal 与 is`() {
        assertParsed("name_equal", MapSuffixOp.EQ, "name")
        assertParsed("name_is", MapSuffixOp.EQ, "name")
    }

    @Test
    fun `NE别名 neq 与 noteq`() {
        assertParsed("name_neq", MapSuffixOp.NE, "name")
        assertParsed("name_noteq", MapSuffixOp.NE, "name")
    }

    @Test
    fun `比较类别名 greaterthan lessthan gte lte`() {
        assertParsed("age_greaterthan", MapSuffixOp.GT, "age")
        assertParsed("age_lessthan", MapSuffixOp.LT, "age")
        assertParsed("age_gte", MapSuffixOp.GE, "age")
        assertParsed("age_lte", MapSuffixOp.LE, "age")
    }

    @Test
    fun `LIKE族别名 contains contain endswith endwith startswith startwith streq`() {
        assertParsed("name_contains", MapSuffixOp.LIKE, "name")
        assertParsed("name_contain", MapSuffixOp.LIKE, "name")
        assertParsed("name_endswith", MapSuffixOp.LIKE_LEFT, "name")
        assertParsed("name_endwith", MapSuffixOp.LIKE_LEFT, "name")
        assertParsed("name_startswith", MapSuffixOp.LIKE_RIGHT, "name")
        assertParsed("name_startwith", MapSuffixOp.LIKE_RIGHT, "name")
        assertParsed("name_streq", MapSuffixOp.LIKE_EXACT, "name")
        assertParsed("name_notcontains", MapSuffixOp.NOT_LIKE, "name")
    }

    @Test
    fun `Null族别名 null 与 notnull`() {
        assertParsed("deleted_null", MapSuffixOp.IS_NULL, "deleted")
        assertParsed("deleted_notnull", MapSuffixOp.IS_NOT_NULL, "deleted")
    }

    @Test
    fun `排序别名 sort`() {
        assertParsed("id_sort", MapSuffixOp.ORDER_BY, "id")
    }

    @Test
    fun `枚举声明的别名集合无跨算子重名`() {
        // 重名会让 BY_ALIAS 静默覆盖（后声明者胜），这里显式守住「别名全局唯一」
        val all = MapSuffixOp.values().flatMap { it.aliases }
        assertEquals("别名存在重复声明: $all", all.size, all.toSet().size)
        // 别名声明均为小写（比对前才 lowercase，声明侧不该有大小写变体）
        all.forEach { assertEquals("别名应为小写: $it", it.lowercase(), it) }
    }

    // ------------------------------------------------------------------
    // 大小写
    // ------------------------------------------------------------------

    @Test
    fun `后缀大小写不敏感`() {
        assertParsed("name_LIKE", MapSuffixOp.LIKE, "name")
        assertParsed("name_LikeLeft", MapSuffixOp.LIKE_LEFT, "name")
        assertParsed("age_GT", MapSuffixOp.GT, "age")
        assertParsed("id_OrderBy", MapSuffixOp.ORDER_BY, "id")
        assertParsed("deleted_IsNull", MapSuffixOp.IS_NULL, "deleted")
    }

    @Test
    fun `属性名大小写原样保留`() {
        assertParsed("userName_like", MapSuffixOp.LIKE, "userName")
    }

    // ------------------------------------------------------------------
    // 无后缀 / 未知后缀
    // ------------------------------------------------------------------

    @Test
    fun `无后缀按等值处理`() {
        val parsed = MapSuffixOperator.parse("name")
        assertEquals("name", parsed.rawKey)
        assertEquals(MapSuffixOp.EQ, parsed.op)
        assertEquals("name", parsed.propertyPath)
        // 无后缀不是「不支持的后缀」——warning 由调用方按 rawKey 无下划线补
        assertNull(parsed.unsupportedSuffix)
    }

    @Test
    fun `未知后缀返回null算子并保留后缀原文`() {
        val parsed = MapSuffixOperator.parse("name_foo")
        assertEquals("name_foo", parsed.rawKey)
        assertNull(parsed.op)
        assertEquals("name", parsed.propertyPath)
        assertEquals("foo", parsed.unsupportedSuffix)
    }

    @Test
    fun `未知后缀保留源码大小写`() {
        val parsed = MapSuffixOperator.parse("name_FooBar")
        assertNull(parsed.op)
        assertEquals("name", parsed.propertyPath)
        assertEquals("FooBar", parsed.unsupportedSuffix)
    }

    @Test
    fun `末尾裸分隔符按未知后缀处理`() {
        val parsed = MapSuffixOperator.parse("name_")
        assertNull(parsed.op)
        assertEquals("name", parsed.propertyPath)
        assertEquals("", parsed.unsupportedSuffix)
    }

    // ------------------------------------------------------------------
    // 属性名带下划线 / 属性路径
    // ------------------------------------------------------------------

    @Test
    fun `case_id_eq 属性名保留下划线`() {
        assertParsed("case_id_eq", MapSuffixOp.EQ, "case_id")
    }

    @Test
    fun `多段下划线属性名只切最后一个下划线`() {
        assertParsed("case_id_like", MapSuffixOp.LIKE, "case_id")
        assertParsed("create_time_between", MapSuffixOp.BETWEEN, "create_time")
        assertParsed("station_share_scheme_id_in", MapSuffixOp.IN, "station_share_scheme_id")
    }

    @Test
    fun `属性路径 user点name 不拆`() {
        assertParsed("user.name_like", MapSuffixOp.LIKE, "user.name")
        assertParsed("user.name", MapSuffixOp.EQ, "user.name")
        // 未知后缀同样保留完整路径
        val unknown = MapSuffixOperator.parse("user.name_foo")
        assertEquals("user.name", unknown.propertyPath)
        assertEquals("foo", unknown.unsupportedSuffix)
    }

    // ------------------------------------------------------------------
    // like 方向
    // ------------------------------------------------------------------

    @Test
    fun `like 四个方向的位置映射`() {
        assertEquals(LikePosition.ANYWHERE, MapSuffixOperator.likePosition(MapSuffixOp.LIKE))
        assertEquals(LikePosition.LEFT, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_LEFT))
        assertEquals(LikePosition.RIGHT, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_RIGHT))
        assertEquals(LikePosition.NONE, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_EXACT))
    }

    @Test
    fun `notLike 是 like 族且为两侧通配`() {
        assertEquals(LikePosition.ANYWHERE, MapSuffixOperator.likePosition(MapSuffixOp.NOT_LIKE))
        assertTrue(MapSuffixOperator.isLikeOp(MapSuffixOp.NOT_LIKE))
    }

    @Test
    fun `非like族的位置为null`() {
        listOf(MapSuffixOp.EQ, MapSuffixOp.NE, MapSuffixOp.GT, MapSuffixOp.IN, MapSuffixOp.BETWEEN)
            .forEach {
                assertNull("非 like 算子不该有位置: $it", MapSuffixOperator.likePosition(it))
                assertFalse("非 like 算子不该判为 like: $it", MapSuffixOperator.isLikeOp(it))
            }
    }

    @Test
    fun `like族判定覆盖四个方向`() {
        listOf(
            MapSuffixOp.LIKE, MapSuffixOp.LIKE_LEFT, MapSuffixOp.LIKE_RIGHT,
            MapSuffixOp.LIKE_EXACT, MapSuffixOp.NOT_LIKE,
        ).forEach { assertTrue("应为 like 族: $it", MapSuffixOperator.isLikeOp(it)) }
    }

    // ------------------------------------------------------------------
    // 查询级算子
    // ------------------------------------------------------------------

    @Test
    fun `查询级算子 orderBy asc desc groupBy`() {
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.ORDER_BY))
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.ASC))
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.DESC))
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.GROUP_BY))
    }

    @Test
    fun `条件算子不是查询级`() {
        listOf(
            MapSuffixOp.EQ, MapSuffixOp.NE, MapSuffixOp.GT, MapSuffixOp.GE, MapSuffixOp.LT, MapSuffixOp.LE,
            MapSuffixOp.LIKE, MapSuffixOp.LIKE_LEFT, MapSuffixOp.LIKE_RIGHT, MapSuffixOp.LIKE_EXACT,
            MapSuffixOp.NOT_LIKE, MapSuffixOp.IN, MapSuffixOp.NOT_IN, MapSuffixOp.IS_NULL,
            MapSuffixOp.IS_NOT_NULL, MapSuffixOp.BETWEEN, MapSuffixOp.NOT_BETWEEN,
        ).forEach { assertFalse("不应是查询级算子: $it", MapSuffixOperator.isQueryLevel(it)) }
    }

    @Test
    fun `查询级算子只由枚举queryLevel声明驱动`() {
        MapSuffixOp.values().forEach {
            assertEquals("queryLevel 应与枚举声明一致: $it", it.queryLevel, MapSuffixOperator.isQueryLevel(it))
        }
    }
}
