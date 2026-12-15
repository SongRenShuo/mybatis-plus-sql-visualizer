package cn.song.mybatisplus.visualizer.util;

import org.jetbrains.annotations.NotNull;

/**
 * 表名 / 列名命名策略（F-13）。
 *
 * MyBatis-Plus 默认将实体驼峰字段名转换为数据库下划线列名（如 shareSchemeId → share_scheme_id）。
 * M1 实现默认策略；后续（M5 配置系统）接入可配置策略。
 */
public final class NamingStrategy {

    /** 单例（Kotlin object 迁移；Java 侧经 {@link #INSTANCE} 访问）。 */
    public static final NamingStrategy INSTANCE = new NamingStrategy();

    private NamingStrategy() {
    }

    /**
     * 驼峰命名转下划线小写：`shareSchemeId` → `share_scheme_id`。
     *
     * 规则：大写字母（非首字符）前插入 `_`，全部转小写。
     * 已知边界：连续缩写（如 `stationID`）会得到 `station_i_d`，与 MP 默认行为一致，可接受。
     *
     * @param camelCase 驼峰命名（实体字段名或类名）
     * @return 下划线小写命名
     */
    @NotNull
    public String toSnakeCase(@NotNull String camelCase) {
        if (camelCase.isEmpty()) return camelCase;
        StringBuilder sb = new StringBuilder(camelCase.length() + 8);
        for (int index = 0; index < camelCase.length(); index++) {
            char ch = camelCase.charAt(index);
            if (Character.isUpperCase(ch) && index > 0) {
                sb.append('_');
            }
            sb.append(Character.toLowerCase(ch));
        }
        return sb.toString();
    }

    /**
     * JavaBeans {@link java.beans.Introspector#decapitalize}：长度 &gt; 1 且前两个字符都大写时原样返回，
     * 否则小写首字母。
     *
     * <pre>
     * URL       → URL          URLPath  → URLPath      AddressCity → addressCity
     * orderID   → orderID      uRL      → uRL          A           → a
     * </pre>
     *
     * <p>这是 JPA / Spring Data 域的口径（T-GetterNamer 第二轮取证）：</p>
     * <ul>
     *  <li>Spring Data Commons {@code PropertyPath.from} 首段先 {@code Introspector.decapitalize}，
     *      查不到再试 {@code StringUtils.uncapitalize}（spring-data-commons-3.5.13 PropertyPath.java）；</li>
     *  <li>派生查询 {@code PartTree} → {@code Part.java} 同样 {@code Introspector.decapitalize}，
     *      实跑确认 {@code findByURLPath} 命中字段 {@code URLPath}（不是 uRLPath）；</li>
     *  <li>接口投影走 JavaBeans {@code PropertyDescriptor.getName()}（getURL → URL）。</li>
     * </ul>
     *
     * <p>与 {@link #getterToProperty} 在「去掉前缀之后」的处理等价（后者按第二字符判定，
     * 首字母已小写时两者同值），区别只在前者由调用方先剥 get/is/set 前缀。</p>
     */
    @NotNull
    public static String decapitalize(@NotNull String name) {
        if (name.isEmpty()) return name;
        if (name.length() > 1 && Character.isUpperCase(name.charAt(0)) && Character.isUpperCase(name.charAt(1))) {
            return name;
        }
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    /**
     * setter 方法名 → JavaBeans 属性名（{@code setURL → URL}、{@code setUserName → userName}）；
     * 非 {@code set} 前缀或去前缀后为空返回 null。
     *
     * <p>Spring Data QBE 的真实做法是直接枚举 JPA metamodel 属性名（QueryByExamplePredicateBuilder
     * 用 {@code beanWrapper.getPropertyValue(attribute.getName())}，从不反推 setter），
     * 字段访问实体上属性名就是字段名 {@code URL}——与 JavaBeans 反解同值。</p>
     */
    public static String setterToProperty(@NotNull String methodName) {
        if (methodName.startsWith("set") && methodName.length() > 3) {
            return decapitalize(methodName.substring(3));
        }
        return null;
    }

    /**
     * Hibernate 默认物理命名策略 {@code CamelCaseToUnderscoresNamingStrategy}（Spring Boot 2.x 的
     * {@code SpringPhysicalNamingStrategy} 逻辑逐字相同）：<b>只有「小写字母 + 大写字母 + 小写字母」</b>
     * 这一夹心形态才插下划线，最后整体小写。
     *
     * <pre>
     * URL       → url          URLPath → urlpath      urlPath     → url_path
     * orderID   → orderid      userName → user_name    user2Name   → user2name（5.6/6.x 口径）
     * </pre>
     *
     * <p>与 {@link #toSnakeCase}（MP / MyBatis-Plus {@code StringUtils.camelToUnderline} 口径：每个非首位大写前
     * 插 {@code _}）<b>不是同一规则</b>，两个域各用各的：MP 实体走 toSnakeCase（{@code URL → u_r_l}），
     * JPA 实体无 {@code @Column} 时走本函数（{@code URL → url}）。</p>
     *
     * <p>已知边界：Hibernate 7.x 把判据放宽为 {@code (小写|数字) + 大写 + (小写|数字)}，
     * {@code user2Name} 在 7.x 会得到 {@code user2_name}；本仓按 5.6/6.x 口径实现，7.x 差异登记不改。</p>
     */
    @NotNull
    public static String hibernateSnakeCase(@NotNull String name) {
        if (name.isEmpty()) return name;
        StringBuilder sb = new StringBuilder(name);
        int i = 1;
        while (i < sb.length() - 1) {
            char prev = sb.charAt(i - 1);
            char cur = sb.charAt(i);
            char next = sb.charAt(i + 1);
            if (Character.isLowerCase(prev) && Character.isUpperCase(cur) && Character.isLowerCase(next)) {
                sb.insert(i, '_');
                i++;
            }
            i++;
        }
        return sb.toString().toLowerCase();
    }

    /**
     * getter 方法名 → JavaBeans 属性名，与 MyBatis {@code PropertyNamer.methodToProperty} 逐字一致（T-GetterNamer）。
     *
     * <p>MP lambda wrapper 反解方法引用（AbstractLambdaWrapper#columnToString →
     * {@code org.apache.ibatis.reflection.property.PropertyNamer.methodToProperty}）用的就是这条规则：
     * <b>只有「长度 1」或「第二个字符不是大写」才把首字母小写</b>——不是无条件小写。</p>
     *
     * <pre>
     * getURL     → URL        getURLPath → URLPath     getID   → ID
     * getOrderID → orderID    getUsername → username   getA    → a
     * </pre>
     *
     * <p>剥掉前缀后的处理与 {@link #decapitalize} 等价（MyBatis 按第二字符判定，首字母已小写时两者同值），
     * 故直接复用，避免同一规则两处实现。这与 {@link #toSnakeCase} 是两段口径：属性名先还原（URL），
     * 再按 toSnakeCase 兜底（URL → u_r_l，与 MP StringUtils.camelToUnderline 同形）。</p>
     *
     * <p>非 get/is 前缀、或去掉前缀后为空返回 null。MyBatis 对 {@code get} 返回空串，
     * 两者都解析不出，同效。</p>
     */
    public static String getterToProperty(@NotNull String methodName) {
        if (methodName.startsWith("get") && methodName.length() > 3) return decapitalize(methodName.substring(3));
        if (methodName.startsWith("is") && methodName.length() > 2) return decapitalize(methodName.substring(2));
        return null;
    }
}
