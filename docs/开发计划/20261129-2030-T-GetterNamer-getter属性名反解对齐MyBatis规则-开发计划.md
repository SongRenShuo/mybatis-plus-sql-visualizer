# getter 属性名反解与 MyBatis 规则不一致（T-GetterNamer）

> 立项时间：2026-11-29 20:30
> 来源：OpenIDEA 端口仓（openidea-mybatis-plus-sql-visualizer）做 T-D303「实体父类字段」时，为判定两侧 getter 反解口径哪个对，取证 MyBatis-Plus 源码，结论落在**本仓**。
> 状态：待交接落地（本文只写现状与方案，不含实现）

## 0 交接原因

- **缺陷在主仓，不在端口仓**。端口仓 `src/analyze/wrapper.rs` 的 `field_from_getter` / `decap` 已按实测对齐 MyBatis（`getURL → URL`、`getID → ID`、`getA → a`、`get → ""` 全对），**不要**因为端口仓这轮改动而回头改本仓那条对的实现。
- **建议单独立项**，不要并进正在进行的其他任务：改动集中在 `psi/ArgResolver.kt` 一个私有函数加测试，与任何在飞的 Rust/Kotlin 车道无交集，交集为零但语义面是「注解解析 / 列名映射」，应归 psi 域认领。
- **不需要前置分支或数据准备**。§2 的取证读数可直接引用，§6 的端到端判据可独立复现。
- 交接产物：本文件。认领后按 §5/§6 落地，回填 §9。

## 0.1 主仓核实结论（2026-11-29，master）

**缺陷确认存在**，且比计划初稿宽：同一套错误规则在仓内有 **5 个入口**（§5.1 排查表）。

- 三源复验通过（本轮实做，非转述）：
  - `mybatis-3.5.19-sources.jar` 与 `mybatis-3.5.3-sources.jar` 的 `PropertyNamer.methodToProperty` 逐字一致（3.5.19 条件写作 `name.length() == 1 || name.length() > 1 && !Character.isUpperCase(...)`，3.5.3 多一对括号，语义同）；
  - `mybatis-3.5.19.jar` 的 `javap -p -c PropertyNamer` 字节码同构；
  - JDK8（`D:/HuanJing/Java/jdk1.8.0_181`）实跑读数与 §2.3 逐条一致。
- MP 3.5.18 侧复验：`mybatis-plus-core-3.5.18-sources.jar` 内**无**自建 `PropertyNamer`，`AbstractLambdaWrapper.java:160` 调用 `PropertyNamer.methodToProperty(meta.getImplMethodName())`。
- 本仓 `ArgResolver.kt` 的第三方条件复验：`TableInfo.columnByField` 是 `columns.firstOrNull { it.fieldName == fieldName }` 精确比较；`NamingStrategy.toSnakeCase` 是朴素规则（`URL → u_r_l`，与 MP `StringUtils.camelToUnderline` 同形）。
- 结论：修复不能只改 `ArgResolver` 一行——`WrapperLocator` 有一份**逐字复制**的实现，`ExpressionEvaluator` 与 `Ognl`（两处）是内联的同一规则。复制粘贴各自演化正是这条缺陷能长期存活的形态，故本轮抽成一处共享函数（§5）。

## 0.2 与端口仓的分工（不变）

端口仓已按 MyBatis 规则对齐，本仓修完即两侧同口径；**不要**因为本轮改动回头改端口仓。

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

## 5 修复设计（按核实结论升级为单一事实源）

### 5.1 共享函数

新增 `cn.song.mybatisplus.visualizer.util.NamingStrategy.getterToProperty`（放在既有命名策略对象里，
psi / xml 两个包都能 import），实现即 MyBatis `PropertyNamer.methodToProperty` 的 `get`/`is` 子集：

```kotlin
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
```

边界同原稿：`get`/`is` 已在前置长度判断被挡住，去掉前缀后至少 1 个字符；`name.length == 1` 必须先短路，否则 `name[1]` 越界。

### 5.2 同类入口排查（按机制枚举，2026-11-29）

| # | 位置 | 用途 | 判定 | 理由 |
| --- | --- | --- | --- | --- |
| 1 | `psi/ArgResolver.kt:161` | `Entity::getX` → 属性名 → 列名（含 `selectAs` 目标 VO 字段） | 已修 | 本任务主体 |
| 2 | `psi/WrapperLocator.kt:898` | 同上，**逐字复制版**；文本兜底路径把属性名落成 `ColumnInfo.fieldName` | 已修 | 不修则同一实体在「resolve 成功 / 文本兜底」两条路径下 fieldName 不一致 |
| 3 | `psi/ExpressionEvaluator.kt:213` | `dto.getURL()` 求值为占位符字段名 | 已修 | 同规则内联 |
| 4 | `xml/Ognl.kt:301-302`（`firstPropName`） | `_parameter.getURL()` → `_parameter.URL` 路径登记 | 已修 | 同规则内联；OGNL 的 getter 形态判定（前缀后首字符大写）保留 |
| 5 | `xml/Ognl.kt:623-626`（`property` 求值分支） | `obj.getURL()` ≡ `obj.URL` | 已修 | 同上 |
| 6 | `converter/jpa/JpaQueryEnhancer.kt:363-364` | 接口投影 getter → 属性名（展示文本） | 已修（第二轮，§11） | Spring Data 投影走 JavaBeans `PropertyDescriptor.getName()`，`getURL → URL`（`BeanUtils.findPropertyForMethod` 实证） |
| 7 | `converter/jpa/QueryByExampleConverter.kt:386` | `probe.setURL(v)` → 字段名 → 经 `columnByField` 取列名 | 已修（第二轮，§11） | Spring 侧 QBE 直接枚举 metamodel attribute 名（`URL`），从不反推 setter；本仓反推须按 JavaBeans 规则 |
| 8 | `converter/jpa/PartTreeParser.kt:828`（`decamelize`） | 派生查询属性 token → 属性路径 | 已修（第二轮，§11） | `Part.java` 用 `Introspector.decapitalize`，实跑 `findByURLPath` 命中 `URLPath` |
| 9 | `psi/jpa/JpaMetadataReader.kt:437-438` | getter 名与字段名**忽略大小写**比对 | 天然正确 | `equals(fieldName, ignoreCase = true)`，`uRL` 能命中 `URL` |
| 10 | `converter/DeleteJoinConverter.kt:118`、`converter/MpjLambdaConverter.kt` 多处、`converter/WrapperConverter.kt:409`、`psi/EntityResolver.kt:632`、`psi/jpa/JpaEntityResolver.kt`、`reverse/JavaCodeGenerator.kt` 多处 | **类名 → 变量/别名** | 必须不改 | 不同语义（别名命名惯例） |
| 11 | `model/TableInfo.kt:134`、`psi/jpa/JpaMetadataReader.kt:753,773` | 属性段首字母**大写**（路径拼接） | 必须不改 | 反向操作 |
| 12 | `psi/ColumnNameCalibrator.kt:296`、`xml/ibatis/IbatisProbe.kt:185` | 切词 / 属性 → getter 名反查 | 必须不改 | 与 getter 反解无关 |

JPA 域 #6~#8 已于第二轮取证并修复（§11）；同批把 JPA 域 12 处列名/表名兜底统一到 Hibernate 物理命名策略。

### 5.3 原稿保留的三条「不要动」

1. `NamingStrategy.toSnakeCase`（`URL → u_r_l`）：与 MP `StringUtils.camelToUnderline` 同形，是对的。
2. 前置 `length > 3 / > 2` 拒绝：与 MP 的 `get → ""` 不同形但同效，改了会引入空属性名。
3. 不引入 `java.beans.Introspector`：MP 没用，且会带 `java.desktop` 依赖。

## 6 测试

### 6.1 单测（属性名层，中间量）

位置：`src/test/kotlin/cn/song/mybatisplus/visualizer/util/NamingStrategyTest.kt`（共享函数在 `object NamingStrategy` 上，直测，不需要改可见性）。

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
| `getuRL` | `uRL`（首字母已小写，不变） |
| `isActive` | `active` |
| `island` | `land`（is 前缀无词边界校验，与 MyBatis 一致） |
| `getA` | `a` |
| `getX` | `x` |
| `get` | `null` |
| `is` | `null` |
| `username` / `toString` / `""` | `null` |

### 6.2 端到端（真正的判据）

属性名单测只证中间量，必须有一条走「实体 → 列名」。落在
`src/test/kotlin/cn/song/mybatisplus/visualizer/psi/WrapperLocatorTest.kt`（`BasePlatformTestCase` + 真实 Java PSI）：

```java
public class Demo {
    public void query() {
        new LambdaQueryWrapper<UrlEntity>().eq(UrlEntity::getURL, "x");
    }
    static class UrlEntity {
        @com.baomidou.mybatisplus.annotation.TableField("url_addr")
        private String URL;
    }
}
```

断言 `WHERE url_addr = 'x'` 且不含 `WHERE u_r_l`（修复前 WHERE 用伪列；注意 `SELECT` 列有注解时本来就是 `url_addr`，断言必须限定 WHERE，否则假绿）。

反向对照 `testAcronymGetterColumnFallbackWithoutAnnotation`：同结构但不写 `@TableField`，期望 `u_r_l`——证明修复没有把「本来正确」的形态改坏。

### 6.3 另两处入口的定向用例

- `src/test/kotlin/cn/song/mybatisplus/visualizer/psi/ExpressionEvaluatorGetterTest.kt`：
  `dto.getURL()` → `SqlValue.Placeholder("URL")`；`dto.getUserName()` → `Placeholder("userName")`（反向对照）。
- `src/test/kotlin/cn/song/mybatisplus/visualizer/xml/OgnlEvaluatorTest.kt`：
  `_parameter.getURL()` 求值取到 `URL` 键的值、`_parameter.getID()` 取到 `ID` 键的值，
  `rootPaths("_parameter.getURL()")` 登记为 `_parameter.URL`。

### 6.4 反向验证

把 `NamingStrategy.getterToProperty` 的返回值临时换回旧实现（无条件 `replaceFirstChar { it.lowercaseChar() }`），
6.2 的两条用例必须一红一绿（`@TableField` 那条红、无注解那条绿）；恢复后两条全绿。
两次读数原文写进 §10，不要只写「已验证」。

## 7 门禁

按本仓 AGENTS：

- 本地只跑 `compileKotlin` + `compileTestKotlin` + 定向 `--tests "*ArgResolver*"`（或新增测试类名）；
- **不在本地跑** `testShards` / `verifyGate`，全量交 CI（`push-test.yml`）；
- 跑任何 `./gradlew` 前过并行登记表（`python C:\Users\USER\.zcode\cli\parallel_tasks.py check`）；
- 长命令后台启动，禁 `sleep` 轮询。

## 8 影响面

| 面 | 影响 |
| --- | --- |
| 方法引用 → 属性名（`ArgResolver` / `WrapperLocator`） | 仅「第二字符大写」的 getter 变化（`URL`/`ID`/`URLPath` 这类） |
| `selectAs(Entity::getX, VO::getY)` 的 VO 字段名 | 同一函数，`getURL` 类 VO 字段从 `uRL` 变 `URL` |
| 参数求值占位符名（`ExpressionEvaluator`） | `dto.getURL()` 的占位符从 `uRL` 变 `URL` |
| OGNL 属性路径 / 模拟求值（`Ognl` 两处） | `_parameter.getURL()` 取 `URL` 键（修复前取 `uRL` 键，必然 miss） |
| 单峰驼峰 getter（`getUserName`） | 不变 |
| 字符串列名（`eq("user_name", …)`） | 不走此函数，不变 |
| MPJ / 联表列归属 | 同一函数，同步受益 |
| 缓存 | `EntityResolver` 缓存的键是实体文件戳，与本函数无关；不需要失效处理 |
| 回归风险 | 唯一风险是「某处依赖 `uRL` 这个错误属性名」。但 `columnByField` 精确匹配从未命中过 `uRL`，不存在有效的旧行为可依赖；`WrapperLocator` 文本兜底路径下 fieldName 由 `uRL` 变 `URL`，与 resolve 成功路径一致（是修正而非回归） |
| JPA 域 3 处 | 本轮不动（§5.2 #6~#8），无影响 |

## 9 交接清单

- [x] 认领人 / 任务号：T-GetterNamer（2026-11-29，master 直接实施）
- [x] 复核 §2 三条来源（sources jar、GitHub tag、字节码实跑）
- [x] 实现 `getterToProperty` 条件小写（升级为 `NamingStrategy.getterToProperty` 共享函数，5 处入口统一）
- [x] §5.2 同类入口排查（12 条，逐条判定）
- [x] §6.1 单测 + §6.2 端到端两条 + §6.3 另两处入口定向用例
- [x] §6.4 反向验证两次读数（贴原文，见 §10）
- [x] 提交即回填 `CHANGELOG.md` 的 `[Unreleased]` 段（一句一条，带提交哈希）
- [x] 回填本节

## 10 实施记录

### 10.1 改动（2026-11-29，master，提交 `0123ace3e`）

| 文件 | 改动 |
| --- | --- |
| `util/NamingStrategy.kt` | 新增 `getterToProperty`（MyBatis `PropertyNamer.methodToProperty` 的 get/is 子集），单一事实源 |
| `psi/ArgResolver.kt` | 删私有 `getterToProperty`；2 个调用点（`selectAs` VO 字段、`resolveLambdaColumn`）改调共享函数 |
| `psi/WrapperLocator.kt` | 删逐字复制版；文本兜底入口改调共享函数 |
| `psi/ExpressionEvaluator.kt` | `evaluateMethodCall` 内联规则改调共享函数 |
| `xml/Ognl.kt` | `firstPropName` 与 `property` 求值分支改调共享函数（OGNL getter 形态判定保留） |
| `util/NamingStrategyTest.kt` | +4 个用例组（含 `getiPhone` / `getuRL` / `island` / `get` / `is` 边界） |
| `psi/WrapperLocatorTest.kt` | +2 条端到端（`@TableField("url_addr")` → `WHERE url_addr`；无注解 → `u_r_l`） |
| `psi/ExpressionEvaluatorGetterTest.kt` | 新增 2 条（`getURL` → `URL`；`getUserName` 反向对照） |
| `xml/OgnlEvaluatorTest.kt` | +1 条（`_parameter.getURL()` / `getID()` 取值 + `rootPaths` 登记 `_parameter.URL`） |

### 10.2 读数

首轮（修复后，四个定向类）：

```
NamingStrategyTest                 tests=6  skipped=0 failures=0 errors=0
WrapperLocatorTest                 tests=33 skipped=0 failures=0 errors=0
ExpressionEvaluatorGetterTest      tests=2  skipped=0 failures=0 errors=0
OgnlEvaluatorTest                  tests=20 skipped=0 failures=0 errors=0
```

合计 61 例全绿（`BUILD SUCCESSFUL in 1m 36s`）。

反向验证（`getterToProperty` 临时换回无条件小写，跑 `WrapperLocatorTest`）：

```
tests=33 skipped=0 failures=1 errors=0
FAILED testAcronymGetterColumnFromTableFieldAnnotation
  junit.framework.AssertionFailedError: WHERE 应命中 @TableField 声明的列名:
  SELECT url_addr
  FROM url_entity
  WHERE u_r_l = 'x'
PASSED testAcronymGetterColumnFallbackWithoutAnnotation
```

一红一绿，符合预期（注解那条红、无注解那条绿）。

还原后复跑四个定向类：

```
NamingStrategyTest                 tests=6  skipped=0 failures=0 errors=0
WrapperLocatorTest                 tests=33 skipped=0 failures=0 errors=0
ExpressionEvaluatorGetterTest      tests=2  skipped=0 failures=0 errors=0
OgnlEvaluatorTest                  tests=20 skipped=0 failures=0 errors=0
```

（`BUILD SUCCESSFUL in 1m 13s`。）

### 10.3 未做与边界

- JPA 域 3 处（§5.2 #6~#8）在第二轮已修复，见 §11。
- `Ognl` 的 getter 形态判定（`name[3].isUpperCase()`）保留：`getiPhone` 这类合法 getter 在 OGNL 侧仍按「非方法访问」处理，属既有边界，不在本轮语义纠正范围。
- 全量 `testShards` / `verifyGate` 不在本地跑，交 CI（`push-test.yml`）。

## 11 第二轮：JPA / Spring Data 域同类形态落地（2026-11-29，提交 `aaf0a118e`）

### 11.1 取证（子代理，三源交叉）

版本：spring-data-commons 3.5.13 / 2.6.1（sources）、spring-beans 6.2.19（sources）、
spring-data-jpa 2.6.1（sources）/ 3.2.12（jar）、hibernate-core 5.6.4 / 6.4.10 / 6.6.45 / 7.2.4
（javap + 实跑）、spring-boot 2.6.3 / 3.5.13（sources）。本仓不依赖这两个库（JPA 域是纯 PSI + 注解解析），
取证用途是对齐语义。

| 面 | 真实口径 | 依据 |
| --- | --- | --- |
| 派生查询属性名 | `java.beans.Introspector.decapitalize`（第二字符大写保留） | `Part.java:81/291`；`PropertyPath.java:87-95`；实跑 `findByURLPath → URLPath` |
| `PropertyPath` 首段 | 先 `Introspector.decapitalize`，查不到再 `StringUtils.uncapitalize` | `PropertyPath` 字节码两个 `invokestatic` 顺序；2.6 只有前者 |
| QBE 属性名 | **不反解**，直接枚举 metamodel attribute 名（字段访问实体 = 字段名 `URL`） | `QueryByExamplePredicateBuilder.java:125-137`（2.6.1 源码 + 3.2.12 字节码） |
| 接口投影属性名 | JavaBeans `PropertyDescriptor.getName()`（`getURL → URL`） | `Accessor.java:47/81`、`PropertyAccessingMethodInterceptor.java:73/87`、`DefaultProjectionInformation.java:161` |
| 无注解列名 | `CamelCaseToUnderscoresNamingStrategy`：只在「小写+大写+小写」夹心处插下划线 | 5.6.4/6.4.10/6.6.45 字节码同构；4 版实跑 `URL → url`、`URLPath → urlpath`、`orderID → orderid` |

### 11.2 改动

新增 `NamingStrategy.decapitalize` / `setterToProperty` / `hibernateSnakeCase`；
`getterToProperty` 内部改调 `decapitalize`（两条规则共用一份实现，
`NamingStrategyTest.getterToProperty与decapitalize在剥前缀后等价` 钉住）。

属性名三处（§5.2 #6~#8）：`JpaQueryEnhancer` 投影、`QueryByExampleConverter` QBE、
`PartTreeParser.decamelize` 与 `splitNestedPath`。

列名 / 表名兜底统一到 Hibernate 口径（12 处）：`JpaMetadataReader.columnValueOrSnake`、
`embeddedFallbackColumnName` 两分支、`@JoinColumn` 推断三处、集合表名、集合元素表名；
`JpaEntityResolver` 嵌入降级单列；`JpaQueryEnhancer.mapColumn`、`QueryByExampleConverter`、
`SpecificationQueryConverter`、`CriteriaQueryConverter.resolveColumnName` 与 FK 推断、
`DerivedQueryConverter.resolveColumn` / `resolveNestedColumn`、`JpaJoinOnResolver` 的 PK 列 / FK 列 / 目标表名。

**不动的两处**：

1. `NamingStrategy.toSnakeCase` 本身：MP 域口径（`StringUtils.camelToUnderline` 同形），与 Hibernate
   不是同一规则，两域各用各的。
2. `JpaEntityResolver.inferTableName`：受用户可见设置 `tableNameInference`（snake/camel）驱动，不是
   Hibernate 隐式策略的模拟；类名含连续大写时仍给 `u_r_l_path`（如 `URLPath` 实体），可用 `@Table(name)`
   显式纠正。登记为已知边界。

### 11.3 行为变化与既有断言调整

- `DerivedQueryConverterTest.非嵌入拼接路径_仍走snake兜底不误判`：期望从 `update_info_created_time_x`
  改为 `update_info_created_timex`——Hibernate 的插下划线循环到 `len-2` 为止，末尾单大写字母不插。
  这是口径变更的正确结果，不是回归。

### 11.4 读数

12 个 JPA 域定向类 + 3 个 MP 域回归类：

```
CriteriaQueryConverterTest         tests=32  fail=0
DerivedQueryConverterTest          tests=57  fail=0
DerivedQueryJoinConverterTest      tests=13  fail=0
JpaJoinOnResolverTest              tests=14  fail=0
PartTreeParserTest                 tests=114 fail=0
JpaDemoEntityResolverAndCrudTest   tests=15  fail=0
JpaDemoIntegrationTest             tests=22  fail=0
EntityResolverEmbeddedTest         tests=4   fail=0
SqlPreviewServiceJpaQueryDeepTest  tests=16  fail=0
SqlPreviewServiceJpaQueryTest      tests=21  fail=0
SqlPreviewServiceJpaTest           tests=10  fail=0
NamingStrategyTest                 tests=10  fail=0
WrapperLocatorTest                 tests=33  fail=0
ExpressionEvaluatorGetterTest      tests=2   fail=0
OgnlEvaluatorTest                  tests=20  fail=0
```

合计 15 类 / 383 例 / 0 失败（`BUILD SUCCESSFUL in 4m 20s`）。`testFast` 整桶
464 类 / 5367 例 / 0 失败（13m16s）。

反向验证（`decapitalize` 改回无条件小写 + `hibernateSnakeCase` 改回 `toSnakeCase`，跑
`NamingStrategyTest` / `PartTreeParserTest` / `SqlPreviewServiceJpaQueryDeepTest`）：
`140 tests completed, 8 failed`，8 条全是预期用例，摘录三条：

```
FAILED 连续大写缩写属性_保留原样
  expected:<[U]RLPath> but was:<[u]RLPath>
FAILED testQbeSetterAcronymMapsToAnnotatedColumn
  WHERE 应命中 @Column 声明的列名: SELECT id, link FROM t_link WHERE u_r_l = 'https://x'
FAILED testDerivedQueryAcronymFieldFallsBackToHibernateColumn
  WHERE 应命中 Hibernate 列名 url: SELECT id, u_r_l FROM url_entity WHERE u_r_l = ?
```

另 5 条红：`JavaBeans decapitalize_连续大写保留` / `getter转属性名_连续大写缩写不动首字母`（MP 域既有用例，
证明两条规则确实共用一份实现）/ `Hibernate物理命名策略_夹心才插下划线` / `setter转属性名` /
`testProjectionNoteUsesJavaBeansPropertyForAcronymGetter`。

### 11.5 已知边界

- Hibernate 7.x 把断词判据放宽到数字（`user2Name → user2_name`），本仓按 5.6/6.x 口径（`user2name`）；
  demo 语料是 Boot 2.6.3 + Hibernate 5.6.4。
- `@Column(name=...)` 显式名不过物理策略（Spring/Hibernate 语义如此，本仓同样直接用注解值），本轮未单独取证。
- 未在真实 Boot 应用里跑整机 sessionFactory 验证（只读取证边界）。

