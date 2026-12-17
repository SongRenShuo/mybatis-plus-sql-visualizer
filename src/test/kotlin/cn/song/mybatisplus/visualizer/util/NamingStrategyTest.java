package cn.song.mybatisplus.visualizer.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * 命名策略单元测试（F-13）。
 */
public class NamingStrategyTest {

    @Test
    public void 驼峰转下划线_常规场景() throws Exception {
        assertEquals("share_scheme_id", NamingStrategy.INSTANCE.toSnakeCase("shareSchemeId"));
        assertEquals("id", NamingStrategy.INSTANCE.toSnakeCase("id"));
        assertEquals("car_device_info", NamingStrategy.INSTANCE.toSnakeCase("carDeviceInfo"));
        assertEquals("user_name", NamingStrategy.INSTANCE.toSnakeCase("userName"));
    }

    @Test
    public void 驼峰转下划线_边界() throws Exception {
        // 空串与单字符
        assertEquals("", NamingStrategy.INSTANCE.toSnakeCase(""));
        assertEquals("a", NamingStrategy.INSTANCE.toSnakeCase("a"));
        // 全大写缩写（MP 默认规则下为连续拆分，属预期行为）
        assertEquals("station_i_d", NamingStrategy.INSTANCE.toSnakeCase("stationID"));
    }

    // ------------------------------------------------------------------
    // T-GetterNamer：getter 名 → JavaBeans 属性名（与 MyBatis PropertyNamer 逐字一致）
    // 期望值取自 mybatis-3.5.19 的 PropertyNamer.methodToProperty 实跑输出。
    // ------------------------------------------------------------------

    @Test
    public void getter转属性名_连续大写缩写不动首字母() {
        assertEquals("URL", NamingStrategy.getterToProperty("getURL"));
        assertEquals("URLPath", NamingStrategy.getterToProperty("getURLPath"));
        assertEquals("ID", NamingStrategy.getterToProperty("getID"));
        assertEquals("URLs", NamingStrategy.getterToProperty("getURLs"));
    }

    @Test
    public void getter转属性名_常规驼峰小写首字母() {
        assertEquals("username", NamingStrategy.getterToProperty("getUsername"));
        assertEquals("stationId", NamingStrategy.getterToProperty("getStationId"));
        assertEquals("orderID", NamingStrategy.getterToProperty("getOrderID"));
        // 第二字符非大写（i）→ 小写首字母，得 iPhone（JavaBeans 标准 getter 形态）
        assertEquals("iPhone", NamingStrategy.getterToProperty("getiPhone"));
        // 首字母已小写的非常规 getter：首字符仍小写，结果不变
        assertEquals("uRL", NamingStrategy.getterToProperty("getuRL"));
    }

    @Test
    public void getter转属性名_单字符与is前缀() {
        assertEquals("a", NamingStrategy.getterToProperty("getA"));
        assertEquals("x", NamingStrategy.getterToProperty("getX"));
        assertEquals("active", NamingStrategy.getterToProperty("isActive"));
        // is 前缀无词边界校验，与 MyBatis 一致（island → land）
        assertEquals("land", NamingStrategy.getterToProperty("island"));
    }

    @Test
    public void getter转属性名_非getter返回null() {
        assertNull(NamingStrategy.getterToProperty("get"));
        assertNull(NamingStrategy.getterToProperty("is"));
        assertNull(NamingStrategy.getterToProperty("username"));
        assertNull(NamingStrategy.getterToProperty("toString"));
        assertNull(NamingStrategy.getterToProperty(""));
    }

    // ------------------------------------------------------------------
    // T-GetterNamer 第二轮：JPA / Spring Data 域口径
    // 期望值取自 spring-data-commons 3.5.13 / hibernate-core 5.6.4~6.6 实跑输出。
    // ------------------------------------------------------------------

    @Test
    public void JavaBeans_decapitalize_连续大写保留() {
        assertEquals("URL", NamingStrategy.decapitalize("URL"));
        assertEquals("URLPath", NamingStrategy.decapitalize("URLPath"));
        assertEquals("orderID", NamingStrategy.decapitalize("orderID"));
        assertEquals("addressCity", NamingStrategy.decapitalize("AddressCity"));
        // 首字母已小写 → 不动
        assertEquals("uRL", NamingStrategy.decapitalize("uRL"));
        assertEquals("a", NamingStrategy.decapitalize("A"));
        assertEquals("", NamingStrategy.decapitalize(""));
    }

    @Test
    public void getterToProperty与decapitalize在剥前缀后等价() {
        // 两条规则必须同步演进（LESSONS L122：同一逻辑不要留两份会分叉的实现）
        String[] names = {"URL", "URLPath", "ID", "orderID", "URLs", "UserName", "iPhone", "uRL", "A", "x"};
        for (String name : names) {
            assertEquals(
                "get" + name + " 的两条规则应同值",
                NamingStrategy.decapitalize(name),
                NamingStrategy.getterToProperty("get" + name));
            assertEquals(
                "is" + name + " 的两条规则应同值",
                NamingStrategy.decapitalize(name),
                NamingStrategy.getterToProperty("is" + name));
        }
    }

    @Test
    public void setter转属性名() {
        assertEquals("URL", NamingStrategy.setterToProperty("setURL"));
        assertEquals("URLPath", NamingStrategy.setterToProperty("setURLPath"));
        assertEquals("orderID", NamingStrategy.setterToProperty("setOrderID"));
        assertEquals("userName", NamingStrategy.setterToProperty("setUserName"));
        assertNull(NamingStrategy.setterToProperty("set"));
        assertNull(NamingStrategy.setterToProperty("getURL"));
        assertNull(NamingStrategy.setterToProperty(""));
    }

    @Test
    public void Hibernate物理命名策略_夹心才插下划线() {
        // 与 toSnakeCase 的关键差异：连续大写不拆
        assertEquals("url", NamingStrategy.hibernateSnakeCase("URL"));
        assertEquals("urlpath", NamingStrategy.hibernateSnakeCase("URLPath"));
        assertEquals("url_path", NamingStrategy.hibernateSnakeCase("urlPath"));
        assertEquals("orderid", NamingStrategy.hibernateSnakeCase("orderID"));
        assertEquals("user_name", NamingStrategy.hibernateSnakeCase("userName"));
        assertEquals("address_city", NamingStrategy.hibernateSnakeCase("AddressCity"));
        // Hibernate 5.6/6.x 口径：数字不作断词边界（7.x 才放宽，见 KDoc 已知边界）
        assertEquals("user2name", NamingStrategy.hibernateSnakeCase("user2Name"));
        assertEquals("a", NamingStrategy.hibernateSnakeCase("A"));
        assertEquals("", NamingStrategy.hibernateSnakeCase(""));
    }
}
