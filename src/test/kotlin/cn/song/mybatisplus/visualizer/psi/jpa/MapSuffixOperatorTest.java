// T-SyncK2JMaster182 自 master src/test/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/MapSuffixOperatorTest.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.model.LikePosition;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * {@link MapSuffixOperator} 单元测试（T-MSW 车道 A 基础件）。
 *
 * 纯 JUnit4（不 import `com.intellij`）：后缀解析是纯字符串规则，不需要 PSI 夹具，
 * 这样即使平台测试环境起不来也能跑。
 *
 * 覆盖：全部 20 个算子的别名、大小写、无后缀、未知后缀、属性名带下划线、属性路径、
 * like 四个方向、查询级算子判定。
 */
public class MapSuffixOperatorTest {

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    /** 断言解析出的算子与属性路径。 */
    private void assertParsed(String rawKey, MapSuffixOp expectedOp, String expectedProperty) {
        ParsedMapSuffixKey parsed = MapSuffixOperator.parse(rawKey);
        assertEquals("rawKey 应原样保留: " + rawKey, rawKey, parsed.rawKey());
        assertEquals("op 不符: " + rawKey, expectedOp, parsed.op());
        assertEquals("propertyPath 不符: " + rawKey, expectedProperty, parsed.propertyPath());
        assertNull("已知后缀不应带 unsupportedSuffix: " + rawKey, parsed.unsupportedSuffix());
    }

    // ------------------------------------------------------------------
    // 全部算子（主别名）
    // ------------------------------------------------------------------

    @Test
    public void 每个算子的主别名都能解析() {
        assertParsed("name_eq", MapSuffixOp.EQ, "name");
        assertParsed("name_ne", MapSuffixOp.NE, "name");
        assertParsed("age_gt", MapSuffixOp.GT, "age");
        assertParsed("age_ge", MapSuffixOp.GE, "age");
        assertParsed("age_lt", MapSuffixOp.LT, "age");
        assertParsed("age_le", MapSuffixOp.LE, "age");
        assertParsed("name_like", MapSuffixOp.LIKE, "name");
        assertParsed("name_likeleft", MapSuffixOp.LIKE_LEFT, "name");
        assertParsed("name_likeright", MapSuffixOp.LIKE_RIGHT, "name");
        assertParsed("name_likeexact", MapSuffixOp.LIKE_EXACT, "name");
        assertParsed("name_notlike", MapSuffixOp.NOT_LIKE, "name");
        assertParsed("id_in", MapSuffixOp.IN, "id");
        assertParsed("id_notin", MapSuffixOp.NOT_IN, "id");
        assertParsed("deleted_isnull", MapSuffixOp.IS_NULL, "deleted");
        assertParsed("deleted_isnotnull", MapSuffixOp.IS_NOT_NULL, "deleted");
        assertParsed("create_time_between", MapSuffixOp.BETWEEN, "create_time");
        assertParsed("create_time_notbetween", MapSuffixOp.NOT_BETWEEN, "create_time");
        assertParsed("id_orderby", MapSuffixOp.ORDER_BY, "id");
        assertParsed("id_asc", MapSuffixOp.ASC, "id");
        assertParsed("id_desc", MapSuffixOp.DESC, "id");
        assertParsed("status_groupby", MapSuffixOp.GROUP_BY, "status");
    }

    // ------------------------------------------------------------------
    // 别名
    // ------------------------------------------------------------------

    @Test
    public void EQ别名_equal与is() {
        assertParsed("name_equal", MapSuffixOp.EQ, "name");
        assertParsed("name_is", MapSuffixOp.EQ, "name");
    }

    @Test
    public void NE别名_neq与noteq() {
        assertParsed("name_neq", MapSuffixOp.NE, "name");
        assertParsed("name_noteq", MapSuffixOp.NE, "name");
    }

    @Test
    public void 比较类别名_greaterthan_lessthan_gte_lte() {
        assertParsed("age_greaterthan", MapSuffixOp.GT, "age");
        assertParsed("age_lessthan", MapSuffixOp.LT, "age");
        assertParsed("age_gte", MapSuffixOp.GE, "age");
        assertParsed("age_lte", MapSuffixOp.LE, "age");
    }

    @Test
    public void LIKE族别名_contains_contain_endswith_endwith_startswith_startwith_streq() {
        assertParsed("name_contains", MapSuffixOp.LIKE, "name");
        assertParsed("name_contain", MapSuffixOp.LIKE, "name");
        assertParsed("name_endswith", MapSuffixOp.LIKE_LEFT, "name");
        assertParsed("name_endwith", MapSuffixOp.LIKE_LEFT, "name");
        assertParsed("name_startswith", MapSuffixOp.LIKE_RIGHT, "name");
        assertParsed("name_startwith", MapSuffixOp.LIKE_RIGHT, "name");
        assertParsed("name_streq", MapSuffixOp.LIKE_EXACT, "name");
        assertParsed("name_notcontains", MapSuffixOp.NOT_LIKE, "name");
    }

    @Test
    public void Null族别名_null与notnull() {
        assertParsed("deleted_null", MapSuffixOp.IS_NULL, "deleted");
        assertParsed("deleted_notnull", MapSuffixOp.IS_NOT_NULL, "deleted");
    }

    @Test
    public void 排序别名_sort() {
        assertParsed("id_sort", MapSuffixOp.ORDER_BY, "id");
    }

    // ------------------------------------------------------------------
    // 用户薄封装框架的实际后缀（T-JpaGenericCoreMapParams T3）
    // ------------------------------------------------------------------

    @Test
    public void 用户框架_likeR与likeL别名() {
        // 用户实现：likeR → val + "%"（右通配）、likeL → "%" + val（左通配）
        assertParsed("username_likeR", MapSuffixOp.LIKE_RIGHT, "username");
        assertParsed("username_likeL", MapSuffixOp.LIKE_LEFT, "username");
        assertEquals(LikePosition.RIGHT, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_RIGHT));
        assertEquals(LikePosition.LEFT, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_LEFT));
    }

    @Test
    public void 用户框架日期格式族别名映射到比较算子() {
        assertParsed("create_time_gtFormatDate", MapSuffixOp.GT, "create_time");
        assertParsed("create_time_gtFormatDateTime", MapSuffixOp.GT, "create_time");
        assertParsed("create_time_ltFormatDate", MapSuffixOp.LT, "create_time");
        assertParsed("create_time_ltFormatDateTime", MapSuffixOp.LT, "create_time");
        assertParsed("create_time_geFormatDate", MapSuffixOp.GE, "create_time");
        assertParsed("create_time_geFormatDateTime", MapSuffixOp.GE, "create_time");
        assertParsed("create_time_leFormatDate", MapSuffixOp.LE, "create_time");
        assertParsed("create_time_leFormatDateTime", MapSuffixOp.LE, "create_time");
    }

    @Test
    public void 用户框架_s与d简写别名映射到比较算子() {
        assertParsed("age_sgt", MapSuffixOp.GT, "age");
        assertParsed("age_slt", MapSuffixOp.LT, "age");
        assertParsed("age_sge", MapSuffixOp.GE, "age");
        assertParsed("age_sle", MapSuffixOp.LE, "age");
        assertParsed("create_time_dgt", MapSuffixOp.GT, "create_time");
        assertParsed("create_time_dlt", MapSuffixOp.LT, "create_time");
        assertParsed("create_time_dge", MapSuffixOp.GE, "create_time");
        assertParsed("create_time_dle", MapSuffixOp.LE, "create_time");
    }

    @Test
    public void 用户框架_inInteger映射到IN() {
        assertParsed("id_inInteger", MapSuffixOp.IN, "id");
        // 原 in 不受影响
        assertParsed("id_in", MapSuffixOp.IN, "id");
    }

    @Test
    public void CriteriaBuilder常见方法名别名() {
        assertParsed("name_equal", MapSuffixOp.EQ, "name");
        assertParsed("name_notEqual", MapSuffixOp.NE, "name");
        assertParsed("age_greaterThan", MapSuffixOp.GT, "age");
        assertParsed("age_greaterThanOrEqualTo", MapSuffixOp.GE, "age");
        assertParsed("age_lessThan", MapSuffixOp.LT, "age");
        assertParsed("age_lessThanOrEqualTo", MapSuffixOp.LE, "age");
        assertParsed("name_notLike", MapSuffixOp.NOT_LIKE, "name");
    }

    @Test
    public void 未覆盖的用户后缀仍按未知后缀拒绝() {
        // 不做前缀猜测：只认确定语义的名字
        for (String suffix : List.of("likeX", "gtFormatYear", "inLong", "ignoreXxx", "sgeDate")) {
            ParsedMapSuffixKey parsed = MapSuffixOperator.parse("name_" + suffix);
            assertNull("未覆盖后缀不得猜语义: " + suffix, parsed.op());
            assertEquals("name", parsed.propertyPath());
            assertEquals(suffix, parsed.unsupportedSuffix());
        }
    }

    @Test
    public void 值转换族按后缀识别() {
        // 日期格式族：全名与 s/d 简写都算
        List<String> dateFormatKeys = List.of(
                "create_time_gtFormatDate", "create_time_gtFormatDateTime",
                "create_time_ltFormatDate", "create_time_ltFormatDateTime",
                "create_time_geFormatDate", "create_time_geFormatDateTime",
                "create_time_leFormatDate", "create_time_leFormatDateTime",
                "create_time_sgt", "create_time_slt", "create_time_sge", "create_time_sle",
                "create_time_dgt", "create_time_dlt", "create_time_dge", "create_time_dle");
        for (String key : dateFormatKeys) {
            assertEquals(
                    "应识别为日期格式族: " + key,
                    MapSuffixValueTransform.DATE_FORMAT,
                    MapSuffixOperator.valueTransform(key));
        }
        assertEquals(MapSuffixValueTransform.INTEGER, MapSuffixOperator.valueTransform("id_inInteger"));
        // 后缀大小写不敏感
        assertEquals(
                MapSuffixValueTransform.DATE_FORMAT,
                MapSuffixOperator.valueTransform("create_time_GTFORMATDATE"));
    }

    @Test
    public void 纯算子映射的后缀没有值转换提示() {
        List<String> keys = List.of("age_gt", "age_ge", "id_in", "name_like", "name_likeR", "name_likeL", "id_notIn");
        for (String key : keys) {
            assertNull("不应有值转换提示: " + key, MapSuffixOperator.valueTransform(key));
        }
        // 无后缀 / 未知后缀同样没有
        assertNull(MapSuffixOperator.valueTransform("name"));
        assertNull(MapSuffixOperator.valueTransform("name_foo"));
    }

    @Test
    public void 枚举声明的别名集合无跨算子重名() {
        // 重名会让 BY_ALIAS 静默覆盖（后声明者胜），这里显式守住「别名全局唯一」
        List<String> all = java.util.Arrays.stream(MapSuffixOp.values())
                .flatMap(op -> op.aliases().stream())
                .collect(Collectors.toList());
        assertEquals("别名存在重复声明: " + all, all.size(), Set.copyOf(all).size());
        // 别名声明均为小写（比对前才 lowercase，声明侧不该有大小写变体）
        for (String alias : all) {
            assertEquals("别名应为小写: " + alias, alias.toLowerCase(java.util.Locale.ROOT), alias);
        }
    }

    // ------------------------------------------------------------------
    // 大小写
    // ------------------------------------------------------------------

    @Test
    public void 后缀大小写不敏感() {
        assertParsed("name_LIKE", MapSuffixOp.LIKE, "name");
        assertParsed("name_LikeLeft", MapSuffixOp.LIKE_LEFT, "name");
        assertParsed("age_GT", MapSuffixOp.GT, "age");
        assertParsed("id_OrderBy", MapSuffixOp.ORDER_BY, "id");
        assertParsed("deleted_IsNull", MapSuffixOp.IS_NULL, "deleted");
    }

    @Test
    public void 属性名大小写原样保留() {
        assertParsed("userName_like", MapSuffixOp.LIKE, "userName");
    }

    // ------------------------------------------------------------------
    // 无后缀 / 未知后缀
    // ------------------------------------------------------------------

    @Test
    public void 无后缀按等值处理() {
        ParsedMapSuffixKey parsed = MapSuffixOperator.parse("name");
        assertEquals("name", parsed.rawKey());
        assertEquals(MapSuffixOp.EQ, parsed.op());
        assertEquals("name", parsed.propertyPath());
        // 无后缀不是「不支持的后缀」——warning 由调用方按 rawKey 无下划线补
        assertNull(parsed.unsupportedSuffix());
    }

    @Test
    public void 未知后缀返回null算子并保留后缀原文() {
        ParsedMapSuffixKey parsed = MapSuffixOperator.parse("name_foo");
        assertEquals("name_foo", parsed.rawKey());
        assertNull(parsed.op());
        assertEquals("name", parsed.propertyPath());
        assertEquals("foo", parsed.unsupportedSuffix());
    }

    @Test
    public void 未知后缀保留源码大小写() {
        ParsedMapSuffixKey parsed = MapSuffixOperator.parse("name_FooBar");
        assertNull(parsed.op());
        assertEquals("name", parsed.propertyPath());
        assertEquals("FooBar", parsed.unsupportedSuffix());
    }

    @Test
    public void 末尾裸分隔符按未知后缀处理() {
        ParsedMapSuffixKey parsed = MapSuffixOperator.parse("name_");
        assertNull(parsed.op());
        assertEquals("name", parsed.propertyPath());
        assertEquals("", parsed.unsupportedSuffix());
    }

    // ------------------------------------------------------------------
    // 属性名带下划线 / 属性路径
    // ------------------------------------------------------------------

    @Test
    public void case_id_eq属性名保留下划线() {
        assertParsed("case_id_eq", MapSuffixOp.EQ, "case_id");
    }

    @Test
    public void 多段下划线属性名只切最后一个下划线() {
        assertParsed("case_id_like", MapSuffixOp.LIKE, "case_id");
        assertParsed("create_time_between", MapSuffixOp.BETWEEN, "create_time");
        assertParsed("station_share_scheme_id_in", MapSuffixOp.IN, "station_share_scheme_id");
    }

    @Test
    public void 属性路径_user点name_不拆() {
        assertParsed("user.name_like", MapSuffixOp.LIKE, "user.name");
        assertParsed("user.name", MapSuffixOp.EQ, "user.name");
        // 未知后缀同样保留完整路径
        ParsedMapSuffixKey unknown = MapSuffixOperator.parse("user.name_foo");
        assertEquals("user.name", unknown.propertyPath());
        assertEquals("foo", unknown.unsupportedSuffix());
    }

    // ------------------------------------------------------------------
    // like 方向
    // ------------------------------------------------------------------

    @Test
    public void like四个方向的位置映射() {
        assertEquals(LikePosition.ANYWHERE, MapSuffixOperator.likePosition(MapSuffixOp.LIKE));
        assertEquals(LikePosition.LEFT, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_LEFT));
        assertEquals(LikePosition.RIGHT, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_RIGHT));
        assertEquals(LikePosition.NONE, MapSuffixOperator.likePosition(MapSuffixOp.LIKE_EXACT));
    }

    @Test
    public void notLike是like族且为两侧通配() {
        assertEquals(LikePosition.ANYWHERE, MapSuffixOperator.likePosition(MapSuffixOp.NOT_LIKE));
        assertTrue(MapSuffixOperator.isLikeOp(MapSuffixOp.NOT_LIKE));
    }

    @Test
    public void 非like族的位置为null() {
        List<MapSuffixOp> ops = List.of(
                MapSuffixOp.EQ, MapSuffixOp.NE, MapSuffixOp.GT, MapSuffixOp.IN, MapSuffixOp.BETWEEN);
        for (MapSuffixOp op : ops) {
            assertNull("非 like 算子不该有位置: " + op, MapSuffixOperator.likePosition(op));
            assertFalse("非 like 算子不该判为 like: " + op, MapSuffixOperator.isLikeOp(op));
        }
    }

    @Test
    public void like族判定覆盖四个方向() {
        List<MapSuffixOp> ops = List.of(
                MapSuffixOp.LIKE, MapSuffixOp.LIKE_LEFT, MapSuffixOp.LIKE_RIGHT,
                MapSuffixOp.LIKE_EXACT, MapSuffixOp.NOT_LIKE);
        for (MapSuffixOp op : ops) {
            assertTrue("应为 like 族: " + op, MapSuffixOperator.isLikeOp(op));
        }
    }

    // ------------------------------------------------------------------
    // 查询级算子
    // ------------------------------------------------------------------

    @Test
    public void 查询级算子_orderBy_asc_desc_groupBy() {
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.ORDER_BY));
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.ASC));
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.DESC));
        assertTrue(MapSuffixOperator.isQueryLevel(MapSuffixOp.GROUP_BY));
    }

    @Test
    public void 条件算子不是查询级() {
        List<MapSuffixOp> ops = List.of(
                MapSuffixOp.EQ, MapSuffixOp.NE, MapSuffixOp.GT, MapSuffixOp.GE, MapSuffixOp.LT, MapSuffixOp.LE,
                MapSuffixOp.LIKE, MapSuffixOp.LIKE_LEFT, MapSuffixOp.LIKE_RIGHT, MapSuffixOp.LIKE_EXACT,
                MapSuffixOp.NOT_LIKE, MapSuffixOp.IN, MapSuffixOp.NOT_IN, MapSuffixOp.IS_NULL,
                MapSuffixOp.IS_NOT_NULL, MapSuffixOp.BETWEEN, MapSuffixOp.NOT_BETWEEN);
        for (MapSuffixOp op : ops) {
            assertFalse("不应是查询级算子: " + op, MapSuffixOperator.isQueryLevel(op));
        }
    }

    @Test
    public void 查询级算子只由枚举queryLevel声明驱动() {
        for (MapSuffixOp op : MapSuffixOp.values()) {
            assertEquals("queryLevel 应与枚举声明一致: " + op, op.queryLevel(), MapSuffixOperator.isQueryLevel(op));
        }
    }
}
