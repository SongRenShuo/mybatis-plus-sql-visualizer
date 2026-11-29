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
     * 这与 `toSnakeCase` 是两段口径：属性名先按本函数还原（`URL`），再按 [toSnakeCase] 兜底
     * （`URL → u_r_l`，与 MP `StringUtils.camelToUnderline` 同形）。属性名还原错会让带
     * `@TableField`/`@TableId` 声明的列名查不中（`uRL` 精确匹配不到字段 `URL`）。
     *
     * 非 `get`/`is` 前缀、或去掉前缀后为空返回 null。MyBatis 对 `get` 返回空串，
     * 两者都解析不出，同效。
     */
    fun getterToProperty(methodName: String): String? {
        val name = when {
            methodName.startsWith("get") && methodName.length > 3 -> methodName.substring(3)
            methodName.startsWith("is") && methodName.length > 2 -> methodName.substring(2)
            else -> return null
        }
        // 顺序不可反：length == 1 必须先短路，否则 name[1] 越界
        return if (name.length == 1 || !name[1].isUpperCase()) {
            name.replaceFirstChar { it.lowercaseChar() }
        } else {
            name
        }
    }
}
