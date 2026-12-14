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

## 五、缺口补齐（2026-12-01 第二批）与仍不覆盖

本节的四块**未覆盖**已在第二批全部落地或查清（读数见 §七），下面是事实描述：

- **跨文件 `resultMap="ns.id"` —— 已覆盖**。含 `.` 时按**最后一个** `.` 切成 `namespace` + `id`，
  经 `MybatisXmlTargets.findMapperFileByNamespace`（内部 `MapperNamespaceIndex`）反查目标 mapper
  文件，在它的 `rootTag.findSubTags("resultMap")` 里按 `id` 匹配。`namespace` 段**只用于查文件**，
  绝不进 `resolveClass`（它不是类名）。目标 namespace 不存在 / 目标不是 `XmlFile` / dumb 态 /
  文件里没这个 `id` → null + DEBUG，不抛。`extends="ns.id"` 走同一套定位。
- **`extends` 链超过一跳 —— 已覆盖**。改成**带上限的循环 + visited 集合**：上限 `EXTENDS_MAX_HOPS = 8`
  跳，visited 键＝`目标文件路径#id`（`ns.id` 与同文件 `id` 指向同一标签时归一到同一节点），
  重复访问立即停（防环）、超上限停并 DEBUG。真实工程两三层链现在能一路走到 `type`。
- **MyBatis type alias —— 内建表 + `<typeAlias>` 已覆盖，`<package>` + `@Alias` 仍不覆盖**。
  调查结论：仓里**没有** MyBatis 侧（根 `<configuration>`）的别名 → FQN 解析。既有两处都不是它：
  - `ui/IbatisTypeAliasResolver.kt`：**iBatis** 语义（根 `<sqlMapConfig>`、走
    `xml/ibatis/SqlMapConfigAliasIndex`），MyBatis 3 的 `<configuration>` 不在其索引键里；
  - `ui/highlight/XmlCompletionSymbols.kt:398` 的 `MYBATIS_TYPE_ALIASES`：**只有别名名单**（喂补全
    候选列表），没有别名 → FQN 映射，无法用来解析类。
  故本轮按计划优先级实现 ①内建别名表 + ②`<typeAlias alias type>`（复用既有
  `MapperNamespaceIndex.getConfigFiles`，不新写文件扫描）；③`<package name>` + `@Alias` **本轮不做**
  （要遍历包内全部类再逐个读注解，成本高、收益低——真实工程里 `<typeAlias>` 显式声明占多数）。
- **预览链路 —— 只有一份主实体解析（补全侧），预览侧无第二份**。依据：`findMainEntity` /
  `resolveMapperGenericEntity` / `findEntityParam` 三个方法**全仓只存在于**
  `ui/XmlSqlCompletionContextResolver.kt`（207 / 372 / 409 行）；预览链路与实体沾边的只有两处，
  输入都不是「resultMap / 泛型 / 方法参数」这条链，故与补全侧无口径差异：
  - `ui/XmlPreviewService.kt:364` `resolveExampleProfile(project, statement.parameterType, namespace)`
    —— 只判定 `parameterType` 是否 MBG 的 Example 类（决定 Example 默认值），不解析主实体、不读
    `resultMap`；
  - `ui/PagesXmlPreviewService.kt:222` `resolveEntityContext(entityClass, project)` —— Pages 链的实体
    来自 `statement.entityClass`（Pages 插件自己解析出的 FQN），与 mapper 语句无关。
  其余消费方都是**复用**补全侧：`actions/ConvertToSqlAction.kt:863`、`mcp/McpSourceLocator.kt:189`、
  `ui/gutter/XmlSqlGutterLineMarkerProvider.kt:106`、`ui/PreviewAssemblyWarm.kt:141` 全部调
  `XmlSqlCompletionContextResolver.resolveXml`；`ui/SqlPreviewPanelSqlView.kt:146` 只是把预览结果里的
  `tableName/columns` 搬进上下文（纯消费，不解析）。

## 六、实施记录

- `src/main/kotlin/.../ui/XmlSqlCompletionContextResolver.kt`：+103/−7（主实体回落 + 两条 DEBUG）。
- `src/test/kotlin/.../ui/XmlSqlCompletionContextResolverTest.kt`：+179（5 条新用例）。
- 真机复验未做（需沙盒）；单测已锁死行为与边界。

## 七、实施记录（缺口补齐，2026-12-01 第二批）

### 7.1 实现要点（文件:行）

`src/main/kotlin/cn/song/mybatisplus/visualizer/ui/XmlSqlCompletionContextResolver.kt`

| 行 | 内容 |
| --- | --- |
| 86 | `EXTENDS_MAX_HOPS = 8`：`extends` 链跳数上限 |
| 237 | `resolveResultMapEntity`：入口（取 `resultMap` 引用 + 语句所在 `XmlFile`） |
| 259 | `resolveResultMapTypeByRef`：上溯 + 解析类（调 `findResultMapTypeSource` → `resultMapTypeClassOf`） |
| 270 | `findResultMapTypeSource`：**带上限循环 + visited 集合**找第一个带非空 `type` 的 `<resultMap>`（②） |
| 303 | `findResultMapTag`：引用 → 标签；含 `.` 时按最后一个 `.` 切 `ns`+`id` 并经 `findMapperFileByNamespace` 反查文件（①） |
| 334 | `resultMapNodeKey`：visited 键＝`目标文件路径#id`（`ns.id` 与同文件 `id` 归一） |
| 346 | `resultMapTypeNameOf`：`type` 值 → **别名展开后**的类型名 + 属性值元素（③） |
| 361 | `resultMapTypeClassOf`：展开后的名字 → `MybatisXmlTargets.resolveClass` → `PsiClass` |
| 674 | `resultMapEntityClassForTest`：测试缝（主实体类身份） |
| 683 | `resultMapTypeNameForTest`：测试缝（命中处的**展开后**类型名） |

`src/main/kotlin/cn/song/mybatisplus/visualizer/ui/MybatisTypeAliasResolver.kt`（新增）

| 行 | 内容 |
| --- | --- |
| 39 | `object MybatisTypeAliasResolver` |
| 51 | `BUILTIN_ALIASES`：内建别名表（`Configuration` 构造期注册的标量 14 + 集合 6 + `ResultSet`） |
| 84 | `expand(project, alias)`：含 `.` 直接 null；内建表 → 项目 `<typeAlias>` → null |
| 98 | `builtinFqn(alias)`：纯查表（测试缝） |
| 107 | `aliasFromConfig`：`MapperNamespaceIndex.getConfigFiles`（`#config` 键）→ PSI 精确匹配 `alias`（cap 20 文件） |

`src/test/kotlin/cn/song/mybatisplus/visualizer/ui/XmlSqlCompletionContextResolverTest.kt`：
新增 helper（`resolveXmlFile` / `addXmlFile` / `settleIndex` / `statementTagOf`）与 8 条用例，见 7.2。

### 7.2 判据读数（每条成对）

定向：`./gradlew test --tests "cn.song.mybatisplus.visualizer.ui.XmlSqlCompletionContextResolverTest"`
—— **24 tests / 0 failures / 0 errors**（原 16 + 新增 8）。

| # | 判据 | 用例 | 绿读数 |
| --- | --- | --- | --- |
| 1 | 跨文件 `resultMap="ns.id"` 解析出主实体 | `testCrossFileResultMapReferenceResolvesMainEntity` | ✅ `main=t_user` + 列含 `name` |
| 2 | 跨文件目标 namespace 不存在 → null 不抛 | `testCrossFileResultMapMissingNamespaceDegradesToNull`（原「本轮不覆盖」用例改名/改语义） | ✅ `main=null` + 上下文照常返回 |
| 3 | `extends` 两跳/三跳能解析 | `testResultMapExtendsMultiHopResolvesType`（3 跳链） | ✅ `main=t_user` |
| 4 | `extends` 成环不死循环/不栈溢出 | `testResultMapExtendsCycleDoesNotHang`（**三节点环** a→b→c→a）+ `testResultMapExtendsSelfCycleDoesNotHang`（自环） | ✅ 均 `main=null`，跑完不挂 |
| 5 | 内建别名 `type="string"` → `java.lang.String` | `testResultMapBuiltinTypeAliasExpandsToString` + `testBuiltinTypeAliasTableCoversCommonAliases` | ✅ 展开产出 `java.lang.String`（读数口径见 7.3 注） |
| 6 | `<typeAlias alias type>` 能解析 | `testResultMapConfigTypeAliasResolves`（`alias="userAlias"` → `com.example.User`） | ✅ `main=t_user` |
| 7 | 别名与类名都不匹配 → null 不抛 | `testResultMapUnknownTypeAliasDegradesToNull` | ✅ `main=null` + 上下文照常返回 |

**S2 反向验证（三次，摘掉分支 → 跑 → 精确还原 → 复绿）**

| 次 | 临时改动 | 读数 | 还原后 |
| --- | --- | --- | --- |
| A | `findResultMapTag` 摘掉跨文件分支（恒用 `contextFile`） | **24 tests completed, 2 failed**：`testCrossFileResultMapReferenceResolvesMainEntity`、`testCrossFileResultMapExtendsResolvesType` | 复绿 24/0/0 |
| B | `EXTENDS_MAX_HOPS` 改 1 | **24 tests completed, 1 failed**：`testResultMapExtendsMultiHopResolvesType` | 复绿 24/0/0 |
| C | `resultMapTypeNameOf` 摘掉 `MybatisTypeAliasResolver.expand`（用原值） | **24 tests completed, 2 failed**：`testResultMapBuiltinTypeAliasExpandsToString`、`testResultMapConfigTypeAliasResolves` | 复绿 24/0/0 |

**C 的第一版读数抓到一个假绿**：fixture 原本写 `alias="User" type="com.example.User"`，摘掉别名分支后
该用例**照样绿**（读数 24 tests / 1 failed，只有内建别名用例红）——`resolveClass` 的短名索引按 `User`
命中了同名类，把「别名分支在不在」完全遮住。改成 `alias="userAlias"`（≠ 类简单名）后判据才钉在别名
分支上（C 的最终读数 2 failed）。**这个别名必须与类简单名不同的口径，后续勿退**。

### 7.3 读数口径与沙盒限制（判据 5）

默认 `IDEALight` 描述符**没有 SDK**，实测
`JavaPsiFacade.getInstance(project).findClass("java.lang.String", allScope)` 返回 **null**
（同一用例内联读数：`findClass(String)=null dumb=false expand=java.lang.String`）。
故判据 5 的读数取在「`<resultMap type="string">` → 展开产出恰为 `java.lang.String`」这一步
（`resultMapTypeNameForTest` 走的是生产链同一条上溯+展开逻辑），而「FQN → `PsiClass`」这一段由判据 6
（`<typeAlias alias="userAlias" type="com.example.User">` → 端到端解析出 `t_user`）覆盖。
挂 mock JDK 的独立 fixture 走不通：本工程测试 classpath 上 `com.intellij.testFramework.IdeaTestUtil`
不可见（`compileTestKotlin` 报 `Unresolved reference 'IdeaTestUtil'`），该尝试已放弃并删除。

### 7.4 附带验证（未改行为的旁证）

- `./gradlew test --tests "cn.song.mybatisplus.visualizer.ui.*"`：**BUILD SUCCESSFUL**（8m12s，含
  `XmlSqlCompletionContextResolverIndexKeySourceScanTest`、`IbatisTypeAliasResolverHotPathTest`、
  `L67EntityCacheContentSignatureTest`、`XmlSqlCompletionCandidatesBudgetTest` 等守卫）。
- `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.*"`：**BUILD SUCCESSFUL**。
- `./gradlew test --tests "cn.song.mybatisplus.visualizer.heavy.HeavySqlCompletionContextResolverTest"`
  `--tests "cn.song.mybatisplus.visualizer.psi.AnnotationQualifiedNameShortNameTest"`：**BUILD SUCCESSFUL**。

### 7.5 仍不覆盖

- **`<typeAliases><package name="…">` + `@Alias`**：本轮不做（要遍历包内全部类再逐个读注解，成本高、
  收益低；真实工程显式 `<typeAlias>` 占多数）。命中不到时按原值交 `resolveClass`，仍可走短名路线。
- **`<typeAlias>` 只认 `MapperNamespaceIndex` 的 `#config` 键**（根 `<configuration>` **且**含
  `<properties>`/`<mappers>` 之一）：只有 `<typeAliases>` 的畸形/极简 config 不在索引里，查不到即
  null（不抛、不猜）。

### 7.3 真机复验（2026-12-01 13:3x，沙盒 `.intellijPlatform/sandbox` / IU-2024.3.7.1）

**本条（resultMap 缺口）已结案。** 复验点就是当初发现缺口的那一格：

| 项 | 内容 |
| --- | --- |
| 文件 | `jdk16-demo/src/main/resources/mapper/UserMapper.xml` |
| 位置 | `<select id="selectById" resultMap="userResultMap">` 的 `SELECT` 后 |
| 动作 | 打小写 `na` |
| **修复前** | 列表为空（关键字表无含 `na` 的词，列名因主实体解析不到而空） |
| **修复后** | 出 `name 姓名`（列名候选，唯一一条）—— 截图在会话记录（2026-12-01 13:3x） |

同一语句里 `SELECT na` 现在能拿到列名，说明「`resultMap` → `<resultMap type>` → 实体 → 列」这条链在真机上通了。
`extends` 多跳、跨文件 `ns.id`、type alias 三块**只有单测读数**（各自有成对反向），真机未单独走查。
