# getter 属性名反解与 MyBatis 规则不一致（T-GetterNamer）

> 立项时间：2026-11-29 20:30
> 来源：OpenIDEA 端口仓（openidea-mybatis-plus-sql-visualizer）做 T-D303「实体父类字段」时，为判定两侧 getter 反解口径哪个对，取证 MyBatis-Plus 源码，结论落在**本仓**。
> 状态：待交接落地（本文只写现状与方案，不含实现）

## 0 交接原因

- **缺陷在主仓，不在端口仓**。端口仓 `src/analyze/wrapper.rs` 的 `field_from_getter` / `decap` 已按实测对齐 MyBatis（`getURL → URL`、`getID → ID`、`getA → a`、`get → ""` 全对），**不要**因为端口仓这轮改动而回头改本仓那条对的实现。
- **建议单独立项**，不要并进正在进行的其他任务：改动集中在 `psi/ArgResolver.kt` 一个私有函数加测试，与任何在飞的 Rust/Kotlin 车道无交集，交集为零但语义面是「注解解析 / 列名映射」，应归 psi 域认领。
- **不需要前置分支或数据准备**。§2 的取证读数可直接引用，§6 的端到端判据可独立复现。
- 交接产物：本文件。认领后按 §5/§6 落地，回填 §9。

## 1 现象

本仓把 `Entity::getXxx` 方法引用反解成实体字段名时，对「首字母之外还有连续大写」的 getter 得出错误的属性名：

| 链里写的 | 本仓反解出的属性 | MyBatis-Plus 实际属性 |
| --- | --- | --- |
| `Entity::getURL` | `uRL` | `URL` |
| `Entity::getID` | `iD` | `ID` |
| `Entity::getURLPath` | `uRLPath` | `URLPath` |

## 2 取证（已完成，三源交叉）

### 2.1 MP 用的是 MyBatis 的 PropertyNamer

MP 3.x 没有自己的 `PropertyNamer`（`mybatis-plus-core-3.5.18.jar` 与 `3.3.1.jar` 内均无该类）。它 import 的是：

```java
import org.apache.ibatis.reflection.property.PropertyNamer;
```

出处：`AbstractLambdaWrapper.java:24`（3.5.18）、`:25`（3.3.1）、`:24`（3.4.3 / 3.5.2），调用点都是 `PropertyNamer.methodToProperty(meta.getImplMethodName())`，3.3.1 到 3.5.18 未变。

### 2.2 规则原文

来源：`C:\Users\USER\.m2\repository\org\mybatis\mybatis\3.5.19\mybatis-3.5.19-sources.jar` 的 `org/apache/ibatis/reflection/property/PropertyNamer.java:31-45`；GitHub tag `mybatis-3.5.19` 同文件逐字一致；`mybatis-3.5.19.jar` 的 `javap -p -c` 字节码同构。

```java
public static String methodToProperty(String name) {
    if (name.startsWith("is")) {
      name = name.substring(2);
    } else if (name.startsWith("get") || name.startsWith("set")) {
      name = name.substring(3);
    } else {
      throw new ReflectionException(
          "Error parsing property name '" + name + "'.  Didn't start with 'is', 'get' or 'set'.");
    }

    if (name.length() == 1 || name.length() > 1 && !Character.isUpperCase(name.charAt(1))) {
      name = name.substring(0, 1).toLowerCase(Locale.ENGLISH) + name.substring(1);
    }

    return name;
}
```

关键：**只有「长度 1」或「第二个字符不是大写」才把首字母小写**。不是无条件小写，也不是 `Introspector.decapitalize`（是手写等价分支，不依赖 `java.desktop`）。

### 2.3 实测

用 JDK8 对 `mybatis-3.5.19.jar`（MP 3.5.18 声明依赖）与 `mybatis-3.5.3.jar` 各跑一遍，输出完全一致：

```
getURL -> URL        getURLPath -> URLPath    getID -> ID
getOrderID -> orderID  getUsername -> username  isActive -> active
getA -> a            getX -> x                getiPhone -> iPhone
getURLs -> URLs      getuRL -> uRL            get -> ""    is -> ""
username -> ReflectionException（无 get/is/set 前缀）
```

规则自 MyBatis 3.4.6 起逐字未变（3.4.6 / 3.5.3 / 3.5.10 / 3.5.16 / 3.5.19 一致）。

## 3 根因

`src/main/kotlin/cn/song/mybatisplus/visualizer/psi/ArgResolver.kt:153-166`：

```kotlin
private fun getterToProperty(methodName: String): String? {
    val prefix = when {
        methodName.startsWith("get") && methodName.length > 3 -> "get"
        methodName.startsWith("is") && methodName.length > 2 -> "is"
        else -> return null
    }
    val name = methodName.removePrefix(prefix)
    // 首字母小写
    return name.replaceFirstChar { it.lowercaseChar() }   // ← :165
}
```

`replaceFirstChar { it.lowercaseChar() }` 无条件小写首字母，与 §2.2 的条件判断不符。

## 4 用户可见后果与触发条件（不是普遍坏）

沿 `resolveLambdaColumn`（`ArgResolver.kt:135-147`）走一遍：

1. `propertyName = getterToProperty("getURL") = "uRL"`
2. `table.columnByField("uRL")` —— `model/TableInfo.kt:113` 是 `columns.firstOrNull { it.fieldName == fieldName }`，**精确比较**，未命中
3. 兜底 `NamingStrategy.toSnakeCase("uRL")` —— 朴素规则（`util/NamingStrategy.kt:20-30`，每个大写字母前插 `_`），得 `u_r_l`

对照 MP：`property = "URL"` → 命中字段 → 列名取 `@TableField` 声明值，没有声明才用 `StringUtils.camelToUnderline("URL") = u_r_l`。

| 字段形态 | MP 得 | 本仓得 | 用户可见错误 |
| --- | --- | --- | --- |
| `private String URL;`（无注解） | `u_r_l` | `u_r_l` | 否，恰好一致 |
| `@TableField("url_addr") private String URL;` | `url_addr` | `u_r_l` | **是** |
| `@TableId("id") private Long ID;` | `id` | `i_d` | **是** |
| 连了数据库且真实列校正唯一命中 | — | `ColumnNameCalibrator` 归一化后可救回 | 视环境 |

所以触发条件 = **「字段名的第二个字符是大写」+「该字段用 `@TableField`/`@TableId` 声明了列名」+（没有库校正或校正不唯一）**。三个同时成立才错。这也是为什么它长期没被发现：绝大多数 getter 是 `getUserName` 这类单峰驼峰，第二步必然命中。

补充两条不算缺陷的差异，**不要顺手改**：

- `getterToProperty("get")` 返回 `null`（`length > 3` 不满足），MP 返回 `""`。两者都解析不出，同效。
- `is` 前缀没有长度/词边界校验，`island` → `land`；MP 同样如此（`startsWith("is")` 无校验），跟着 MP 就对了。

## 5 修复设计

只改 `getterToProperty` 的最后一行，保持前置长度拒绝与外层调用不变：

```kotlin
private fun getterToProperty(methodName: String): String? {
    val prefix = when {
        methodName.startsWith("get") && methodName.length > 3 -> "get"
        methodName.startsWith("is") && methodName.length > 2 -> "is"
        else -> return null
    }
    val name = methodName.removePrefix(prefix)
    // JavaBeans / MyBatis 规则：只有单字符或第二字符非大写才小写首字母
    return if (name.length == 1 || !name[1].isUpperCase()) {
        name.replaceFirstChar { it.lowercaseChar() }
    } else {
        name
    }
}
```

边界：`name` 为空串时 `name[1]` 会越界——但 `get`/`is` 已被 `length > 3 / > 2` 挡住，`removePrefix` 后至少 1 个字符；`name.length == 1` 分支先短路，安全。实现时用 `name.length == 1 || !name[1].isUpperCase()` 的顺序，不要反过来。

**不要动的三处**：

1. `NamingStrategy.toSnakeCase`（`util/NamingStrategy.kt:20-30`）：它是朴素版，与 MP `StringUtils.camelToUnderline` 一致（实跑：`URL → u_r_l`、`orderID → order_i_d`、`URLPath → u_r_l_path`）。本仓这里是**对的**，端口仓那边的同名函数才是需要改的。
2. 前置 `length > 3 / > 2` 拒绝：与 MP 的 `get → ""` 不同形但同效，改了反而引入空属性名。
3. 不引入 `java.beans.Introspector`：MP 没用，且会带 `java.desktop` 依赖。

## 6 测试

### 6.1 单测（属性名层，中间量）

位置：`src/test/kotlin/cn/song/mybatisplus/visualizer/psi/`。`getterToProperty` 是 `private`，两种做法任选：

- 新增 `ArgResolverTest`，把可见性放到 `internal` 后直测（仅测试需要，成本最低）；
- 或经公开入口 `ArgResolver.toWrapperCall` 用最小链观察 `ColumnRef`，不改进产代码可见性。

用例（全部要有）：

| 输入 | 期望属性 |
| --- | --- |
| `getURL` | `URL` |
| `getURLPath` | `URLPath` |
| `getID` | `ID` |
| `getOrderID` | `orderID` |
| `getURLs` | `URLs` |
| `getUsername` | `username` |
| `getiPhone` | `iPhone` |
| `isActive` | `active` |
| `getA` | `a` |
| `get` | `null` |
| `is` | `null` |

### 6.2 端到端（真正的判据）

属性名单测只证中间量，必须有一条走「实体 → 列名」：

```java
public class UrlEntity {
    @TableField("url_addr")
    private String URL;
}
// 链：new LambdaQueryWrapper<UrlEntity>().eq(UrlEntity::getURL, "x")
// 期望 SQL 列名：url_addr（修复前是 u_r_l）
```

再补一条反向对照（不写 `@TableField` 的同名字段），期望 `u_r_l`——证明修复没有把「本来正确」的形态改坏。

### 6.3 反向验证

把 `getterToProperty` 临时换回旧实现（无条件 `replaceFirstChar`），6.2 的两条用例必须一红一绿（`@TableField` 那条红、无注解那条绿）；恢复后两条全绿。两次读数原文写进 §9，不要只写「已验证」。

## 7 门禁

按本仓 AGENTS：

- 本地只跑 `compileKotlin` + `compileTestKotlin` + 定向 `--tests "*ArgResolver*"`（或新增测试类名）；
- **不在本地跑** `testShards` / `verifyGate`，全量交 CI（`push-test.yml`）；
- 跑任何 `./gradlew` 前过并行登记表（`python C:\Users\USER\.zcode\cli\parallel_tasks.py check`）；
- 长命令后台启动，禁 `sleep` 轮询。

## 8 影响面

| 面 | 影响 |
| --- | --- |
| 方法引用 → 属性名 | 仅「第二字符大写」的 getter 变化（`URL`/`ID`/`URLPath` 这类） |
| 单峰驼峰 getter（`getUserName`） | 不变 |
| 字符串列名（`eq("user_name", …)`） | 不走此函数，不变 |
| MPJ / 联表列归属 | 同一函数，同步受益 |
| 缓存 | `EntityResolver` 缓存的键是实体文件戳，与本函数无关；不需要失效处理 |
| 回归风险 | 唯一风险是「某处依赖 `uRL` 这个错误属性名」。但 `columnByField` 精确匹配从未命中过 `uRL`，不存在有效的旧行为可依赖 |

## 9 交接清单

- [ ] 认领人 / 任务号：
- [ ] 复核 §2 三条来源（sources jar、GitHub tag、字节码实跑）
- [ ] 实现 `getterToProperty` 条件小写
- [ ] §6.1 单测 + §6.2 端到端两条
- [ ] §6.3 反向验证两次读数（贴原文）
- [ ] 提交即回填 `CHANGELOG.md` 的 `[Unreleased]` 段（一句一条，带提交哈希）
- [ ] 回填本节

## 10 实施记录

（认领后填写：改动、读数、CI 结论）
