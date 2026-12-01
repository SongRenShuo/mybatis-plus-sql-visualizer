# T-ResultMapEntityResolve：`resultMap` 形态语句的列名补全缺口

**状态**：已实施（2026-12-01）
**触发**：真机复核 §补全「不截断文档内容」时发现——`<select resultMap="userResultMap">` 正文里**一个列名候选都没有**。

## 一、背景（真机实证）

同一文件 `jdk16-demo/src/main/resources/mapper/UserMapper.xml`，两个语句对照：

| 语句 | 上下文 | 打 `na` 的结果 |
| --- | --- | --- |
| `<insert id="insert" parameterType="cn.song.jdk16demo.entity.User">` | `parameterType` 可读 | 出 `name 姓名` + `` `name` ``（列名候选正常） |
| `<select id="selectById" resultMap="userResultMap">` | 只有 `resultMap` | **空**（`SqlKeywords.kt` 里没有任何含 `na` 的关键字，列名也没兜底） |

日志读数：该格 `[open-perf] ctx detail: candidatesCount=9`，9 个全是**表名**；列名走的是 `main.columns`，
而主实体为 null ⇒ 列为空。**与大小写缺陷无关**（那条已由 `T-SqlCompletionCaseInsensitive` 修掉）。

## 二、根因

`XmlSqlCompletionContextResolver` 的主实体解析只有两条路：
① Mapper 接口泛型基类实参（`BaseMapper<X>`）；
② 语句对应方法的实体参数。
`<select resultMap="X">` 两条都不成立（方法返回 `User` 但不是参数、也没有 `parameterType`）⇒ 主实体 null
⇒ 列名候选恒空。

## 三、修法

在 ①② 之后追加第 ③ 条回落（**仅在 XML 场景、`statementTag` 非空时可用**）：

1. 读语句的 `resultMap` 属性；含 `.`（跨文件 `ns.id`）⇒ 本轮跳过并留 DEBUG。
2. 在**同一文件**的 `<resultMap>` 里按 `id` 找目标标签。
3. 取其 `type`，交给既有的 `MybatisXmlTargets.resolveClass`（FQN / import 表 / 同包 / 短名索引四条路线，
   不新写解析器）。
4. `type` 为空 ⇒ 按 `extends` 跳**一跳**取祖先的 `type`；祖先的 `extends` 不再续跳（天然防循环）。
5. 任何失败（无属性 / 标签不存在 / `type` 缺失 / 类找不到）⇒ **返回 null，不抛异常**，打一行
   `[completion]` 前缀 DEBUG 说明原因。

## 四、验收判据

| # | 判据 | 读数 |
| --- | --- | --- |
| 1 | `resultMap` 形态能解析出主实体、列名候选非空 | `testResultMapTypeResolvesMainEntityAndColumns` ✅ |
| 2 | `resultMap` 不存在时降级为空且不抛 | `testResultMapMissingDegradesToNullMain` ✅ |
| 3 | `extends` 一跳能解析 | `testResultMapExtendsOneHopResolvesType` ✅ |
| 4 | `extends` 成环不死循环 | `testResultMapExtendsCycleDoesNotHang` ✅ |
| 5 | 跨文件 `ns.id` 明确不覆盖（钉住当前边界） | `testCrossFileResultMapReferenceNotCovered` ✅ |

**定向读数**：`XmlSqlCompletionContextResolverTest` **16 tests / 0 failures / 0 errors**。

**S2 反向验证**：把 `findMainEntity` 里的 `return resolveResultMapEntity(statementTag)` 改成 `return null` ⇒
**16 tests completed, 2 failed**，红的正是判据 1 与 3（`testResultMapTypeResolvesMainEntityAndColumns`、
`testResultMapExtendsOneHopResolvesType`）；还原后复绿。

## 五、风险与不覆盖

- **跨文件 `resultMap="ns.id"`**：需按 namespace 反查目标 mapper 文件，本轮不做（判据 5 钉住边界）。
- **MyBatis type alias**（`type="User"` 走 `mybatis-config` 别名表）：不做别名展开，只靠
  `MybatisXmlTargets.resolveClass` 的短名路线尽力命中；命不中就降级为空。
- **`extends` 链超过一跳**：不续跳。真实工程里 `<resultMap extends>` 常有两三层，本轮按「一跳够用 +
  防循环优先」取舍，超出部分靠短名路线兜。
- **预览链路**：本批只改补全侧解析。预览侧若有独立实现，仍按原语义（未验证是否有第二份）。

## 六、实施记录

- `src/main/kotlin/.../ui/XmlSqlCompletionContextResolver.kt`：+103/−7（主实体回落 + 两条 DEBUG）。
- `src/test/kotlin/.../ui/XmlSqlCompletionContextResolverTest.kt`：+179（5 条新用例）。
- 真机复验未做（需沙盒）；单测已锁死行为与边界。
