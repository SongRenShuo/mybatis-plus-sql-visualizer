package cn.song.mybatisplus.visualizer.util

/**
 * 表名 / 列名命名策略（F-13）。
 *
 * MyBatis-Plus 默认将实体驼峰字段名转换为数据库下划线列名（如 shareSchemeId → share_scheme_id）。
 * M1 实现默认策略；后续（M5 配置系统）接入可配置策略。
 */
object NamingStrategy {

    /**
     * 驼峰命名转下划线小写：`shareSchemeId` → `share_scheme_id`。
     *
     * 规则：大写字母（非首字符）前插入 `_`，全部转小写。
     * 已知边界：连续缩写（如 `stationID`）会得到 `station_i_d`，与 MP 默认行为一致，可接受。
     *
     * @param camelCase 驼峰命名（实体字段名或类名）
     * @return 下划线小写命名
     */
    fun toSnakeCase(camelCase: String): String {
        if (camelCase.isEmpty()) return camelCase
        val sb = StringBuilder(camelCase.length + 8)
        camelCase.forEachIndexed { index, ch ->
            if (ch.isUpperCase() && index > 0) {
                sb.append('_')
            }
            sb.append(ch.lowercaseChar())
        }
        return sb.toString()
    }

    /**
     * JavaBeans [java.beans.Introspector.decapitalize]：长度 > 1 且前两个字符都大写时原样返回，
     * 否则小写首字母。
     *
     * ```
     * URL       → URL          URLPath  → URLPath      AddressCity → addressCity
     * orderID   → orderID      uRL      → uRL          A           → a
     * ```
     *
     * 这是 JPA / Spring Data 域的口径（T-GetterNamer 第二轮取证）：
     *  - Spring Data Commons `PropertyPath.from` 首段先 `Introspector.decapitalize`，
     *    查不到再试 `StringUtils.uncapitalize`（`spring-data-commons-3.5.13` `PropertyPath.java`）；
     *  - 派生查询 `PartTree` → `Part.java` 同样 `Introspector.decapitalize`，
     *    实跑确认 `findByURLPath` 命中字段 `URLPath`（不是 `uRLPath`）；
     *  - 接口投影走 JavaBeans `PropertyDescriptor.getName()`（`getURL → URL`）。
     *
     * 与 [getterToProperty] 在「去掉前缀之后」的处理等价（后者按第二字符判定，
     * 首字母已小写时两者同值），区别只在前者由调用方先剥 `get`/`is`/`set` 前缀。
     */
    fun decapitalize(name: String): String = when {
        name.isEmpty() -> name
        name.length > 1 && name[0].isUpperCase() && name[1].isUpperCase() -> name
        else -> name.replaceFirstChar { it.lowercaseChar() }
    }

    /**
     * setter 方法名 → JavaBeans 属性名（`setURL → URL`、`setUserName → userName`）；
     * 非 `set` 前缀或去前缀后为空返回 null。
     *
     * Spring Data QBE 的真实做法是直接枚举 JPA metamodel 属性名（`QueryByExamplePredicateBuilder`
     * 用 `beanWrapper.getPropertyValue(attribute.getName())`，从不反推 setter），
     * 字段访问实体上属性名就是字段名 `URL`——与 JavaBeans 反解同值。
     */
    fun setterToProperty(methodName: String): String? =
        if (methodName.startsWith("set") && methodName.length > 3) {
            decapitalize(methodName.substring(3))
        } else {
            null
        }

    /**
     * Hibernate 默认物理命名策略 `CamelCaseToUnderscoresNamingStrategy`（Spring Boot 2.x 的
     * `SpringPhysicalNamingStrategy` 逻辑逐字相同）：**只有「小写字母 + 大写字母 + 小写字母」**
     * 这一夹心形态才插下划线，最后整体小写。
     *
     * ```
     * URL       → url          URLPath → urlpath      urlPath     → url_path
     * orderID   → orderid      userName → user_name    user2Name   → user2name（5.6/6.x 口径）
     * ```
     *
     * 与 [toSnakeCase]（MP / MyBatis-Plus `StringUtils.camelToUnderline` 口径：每个非首位大写前
     * 插 `_`）**不是同一规则**，两个域各用各的：MP 实体走 [toSnakeCase]（`URL → u_r_l`），
     * JPA 实体无 `@Column` 时走本函数（`URL → url`）。
     *
     * 已知边界：Hibernate 7.x 把判据放宽为 `(小写|数字) + 大写 + (小写|数字)`，
     * `user2Name` 在 7.x 会得到 `user2_name`；本仓按 5.6/6.x 口径实现，7.x 差异登记不改。
     */
    fun hibernateSnakeCase(name: String): String {
        if (name.isEmpty()) return name
        val sb = StringBuilder(name)
        var i = 1
        while (i < sb.length - 1) {
            val prev = sb[i - 1]
            val cur = sb[i]
            val next = sb[i + 1]
            if (prev.isLowerCase() && cur.isUpperCase() && next.isLowerCase()) {
                sb.insert(i, '_')
                i++
            }
            i++
        }
        return sb.toString().lowercase()
    }

    /**
     * getter 方法名 → JavaBeans 属性名，与 MyBatis `PropertyNamer.methodToProperty` 逐字一致（T-GetterNamer）。
     *
     * MP lambda wrapper 反解方法引用（`AbstractLambdaWrapper#columnToString` →
     * `org.apache.ibatis.reflection.property.PropertyNamer.methodToProperty`）用的就是这条规则：
     * **只有「长度 1」或「第二个字符不是大写」才把首字母小写**——不是无条件小写。
     *
     * ```
     * getURL     → URL        getURLPath → URLPath     getID   → ID
     * getOrderID → orderID    getUsername → username   getA    → a
     * ```
     *
     * 剥掉前缀后的处理与 [decapitalize] 等价（MyBatis 按第二字符判定，首字母已小写时两者同值），
     * 故直接复用，避免同一规则两处实现。这与 [toSnakeCase] 是两段口径：属性名先还原（`URL`），
     * 再按 [toSnakeCase] 兜底（`URL → u_r_l`，与 MP `StringUtils.camelToUnderline` 同形）。
     *
     * 非 `get`/`is` 前缀、或去掉前缀后为空返回 null。MyBatis 对 `get` 返回空串，
     * 两者都解析不出，同效。
     */
    fun getterToProperty(methodName: String): String? = when {
        methodName.startsWith("get") && methodName.length > 3 -> decapitalize(methodName.substring(3))
        methodName.startsWith("is") && methodName.length > 2 -> decapitalize(methodName.substring(2))
        else -> null
    }
}
