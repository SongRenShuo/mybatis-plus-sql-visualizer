# T-DemoPreviewAnchorGuard：demo 语料预览锚点门禁 + 验收入口口径修正

- 立项日期：2026-12-05 08:20
- 来源：核实「自定义 DAO HQL（`commonDao.findByQuery(hql, ...)`）没有任何预览入口」这一报障
- 结论：**不是缺口**。入口本来就有 3 条，静默由**语料被改坏**与**验收文档口径错误**两件事叠加造成
- 等级：P2（不产出新能力；补的是「语料坏了没人发现」这个防护缺口 + 一份错文档）

## 一、核实结论（先把「不是缺陷」钉死）

| # | 入口 | 类 / 锚点 |
|---|---|---|
| 1 | 行号槽 gutter 图标 | `CustomDaoHqlGutterLineMarkerProvider`，注册在 `src/main/resources/META-INF/plugin.xml:324-326`（注释「波次二：自定义 DAO HQL（commonDao.findByQuery 等）」），自 `1c9387247`（2026-08-21）起就在 master |
| 2 | **右键「Convert To SQL」/ `Alt+Shift+Ctrl+C`** | `actions/ConvertToSqlAction.kt:407 tryHqlFallback`，串在回落链 `:215`；action 注册 `plugin.xml:606-617`。**这才是「光标处 HQL 预览」的入口** |
| 3 | MCP 服务通道 | `mcp/McpSourceLocator.kt:228-229` → `service.previewCustomDaoHql(element)` |

`Alt+Shift+P`（`OpenSqlPreviewAction`，`plugin.xml:635-641`）源码只有 `toolWindow.show(...)` + 剪贴板预填，**完全不读光标**——它从来不是「预览光标处代码」的入口。

**触发条件链**（`CustomDaoHqlGutterLineMarkerProvider.kt`）：

```
:42  element 必须是 PsiIdentifier leaf（方法名）
:53  排除 createQuery/createNamedQuery/createNativeQuery（让给 HqlGutter）
:59-61 showGutterIcon 总闸 + GutterGroups 分组（本组 = jpaHql）
:63  passesTextPrefilter：方法名含 query/hql/jpql/findbysql，或 qualifier 名带 DAO 后缀
:64  CustomDaoHqlLocator.locate(call) != null   ← 决定性一票
```

`locate` 内部 `psi/jpa/CustomDaoHqlLocator.kt:337`：

```kotlin
val method = PsiTreeUtil.getParentOfType(call, PsiMethod::class.java) ?: return null
```

**这一行是本次事故的落点**：文件语法损坏 → 拿不到 `PsiMethod` → `locate` 返回 null → gutter 无图标、右键「Convert To SQL」落「未找到」、方法行锚点同时失效，表现就是「四个入口全静默」。

**demo 写法本身是满足条件的**（两种承载都支持）：

- qualifier `commonDao` 以 `Dao` 结尾 → `CUSTOM_DAO`（纯名字启发，不需要 resolve）；
- 首参内联拼接（`WmsQueryService`）直接收集字面量；首参是局部变量（`WmsShellQueryService` 的 `String hql = ...`）走 `CustomDaoHqlLocator.kt:658-672` 的 `PsiReferenceExpression` 分支跟随 initializer，2026-09-03 起统一支持；
- 内容命中 `FROM <大写开头标识符>` 正则（`:225`）。

等价形态已有测试钉住：`CustomDaoHqlGutterLineMarkerProviderTest.testGetLineMarkerInfo_自定义DAO调用被识别注册`、`DemoEmbeddedPrefixReproAnchorTest`（三种承载各恰 1 枚图标）。

## 二、本次误判的三个来源（要记进教训账面）

### M1：扫描被截断，把「5 个 provider」当成了全部

`plugin.xml` 里 `codeInsight.lineMarkerProvider` 实为 **22 处注册（20 个 provider 类）**，第一段（`:258-298`）只是 SqlGutter / AnnotationSqlGutter / XmlSqlGutter / MapperMethodPreview / MapperJavaToXml 五档，Jpa / Jpql / Criteria / **Hql / 自定义 DAO HQL** 全在后面的段落。用 `sed -n '255,290p'` 读文件得出的清单，不能当「全仓注册面」用。

**教训**：判定「某能力有没有注册」必须 `grep -c lineMarkerProvider` 数总数，不能读片段下结论。

### M2：demo 语料被改坏，且没有任何测试看住它

`code-naming-embedded-demo/.../shellparent/WmsShellQueryService.java` 曾出现：

```java
public List<WmsInventoryShe
ll> findInvByBoxNo(String boxNo, Long warehouseId) {
```

这是 2026-12-04 晚在 IDE 里误发按键留下的未保存改动，IDE 自动保存后落盘（`git status` 从干净变 `M`）。同批还误伤了 `mybatis-plus-demo/.../RoleMapper.java`（`Bas eMapper`）与 `UserMapper.xml`（`column= "role_id"`），三个文件已于 2026-12-05 08:22 全部 `git checkout` 还原。

**为什么没人发现**：`grep -rln "code-naming-embedded-demo" src/test/kotlin` **全仓 0 命中** —— 这个语料从来不被测试引用，改坏了 CI 也不会红。这正是本券要补的门禁。

### M3：验收文档把工作台入口写成了光标预览入口

`docs/验收文档/20261204-0910-T-EmbeddedShellParentUnresolved-空壳嵌入父链断链-验收文档.md` §三 的入口清单写的是「`Alt+Shift+P` / gutter 图标 / Tools 菜单」，三条里唯一能解析光标的是 gutter 图标（而它当时被 M2 弄静默），另两条都不解析光标。

## 三、方案

### D1（本券主体）：给 demo 语料补锚点门禁

新增 `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/DemoCodeNamingReproAnchorTest.kt`，照 `DemoEmbeddedPrefixReproAnchorTest` 的写法（加载真实 demo 源文件 + 断言 `LineMarkerInfo` 数量）：

| # | 语料 | 期望 |
|---|---|---|
| 1 | `code-naming-embedded-demo/.../dao/WmsQueryService.java` → `findAvailableInventory` 的方法名 leaf | `CustomDaoHqlGutterLineMarkerProvider` 恰 **1** 枚 |
| 2 | `code-naming-embedded-demo/.../shellparent/WmsShellQueryService.java` → `findInvByBoxNo` 的方法名 leaf | 恰 **1** 枚 |
| 3 | 反例：`execute(callback)`（非字符串实参） | **0** 枚 |
| 4 | 反例：`selectList(<wrapper 链>)` | **0** 枚 |
| 5 | 反例：`findByQueryMaxNum(buildWrapper(), …)` | **0** 枚 |

夹具加载方式沿用既有锚点测试（直接读 demo 仓文件进 `myFixture`），**不新增 demo 仓依赖、不复制源码副本**——否则又是一份「副本与真语料不同步」的坑。

### D2：修正验收文档入口清单

把 §三 的入口改成三条，并标明各自语义：

| 入口 | 触发 | 语义 |
|---|---|---|
| 行号槽图标 | 方法名/调用行左侧 | 预览该方法的 SQL（自定义 DAO HQL 档由 `CustomDaoHqlGutterLineMarkerProvider` 认领） |
| **右键 → Convert To SQL / `Alt+Shift+Ctrl+C`** | 光标在 HQL 字符串或调用内 | **光标处预览**（`tryHqlFallback`） |
| `Alt+Shift+P` | 任意 | 打开**工作台**（读剪贴板，不读光标） |

### D3（登记，不实施）：Kotlin 工程的自定义 DAO HQL 零入口

`kotlin-optional.xml` 只给 Kotlin 注册了 `SqlGutterLineMarkerProvider`（Wrapper 链）。`CustomDaoHql` / `Hql` / `JdbcTemplate` 等 provider 只注册 `language="JAVA"`，且 locator 接收 `PsiMethodCallExpression`，Kotlin 的 `KtCallExpression` 根本进不去 ⇒ `.kt` 文件里的自定义 DAO HQL **零入口**。

这是**真缺口**，但与本 demo（Java）无关，单独列 D3 待用户决定是否开券。

## 四、验收判据

| # | 项 | 期望 |
|---|---|---|
| 1 | 新增门禁测试正向 | 5 个用例全绿（2 正 + 3 反例） |
| 2 | **反向验证（关键）** | 把 `WmsShellQueryService.java` 第 20 行人为断成 `List<WmsInventoryShe\nll>` → 用例 2 必须红；还原后复绿。**注意（2026-12-05 实测订正）**：红来自**语法健康门**，不是图标数门——容错解析器在断行处仍造得出 `PsiMethod`，`getLineMarkerInfo` 读数**依旧是 1 枚**。故本券实施时补了第二道门 `assertCorpusSyntaxHealthy`（`PsiErrorElement` 计数，断行读到 4 处） |
| 3 | 反向验证（第二条） | 把 `commonDao` 改名成 `helper` 且方法名取 `fetch`（两个名字层都失效）→ 用例 1 必须红 |
| 4 | 「不动产品代码」 | `CustomDaoHqlLocator` / `CustomDaoHqlGutterLineMarkerProvider` 零改动 |
| 5 | 既有回归 | `CustomDaoHqlGutterLineMarkerProviderTest` + `DemoEmbeddedPrefixReproAnchorTest` + `StringSqlMethodGutterLineMarkerProviderTest` 全绿 |

## 五、明确不做

| 不做 | 理由 |
|---|---|
| 给自定义 DAO 再加第三个 provider | 入口本来就有，加第三个会造成同语句双图标（`StringSqlMethodGutterLineMarkerProvider.kt:107-118` 的家族让位门就是为这个设的） |
| 放宽 `CustomDaoHqlLocator.kt:337` 的 `PsiMethod` 依赖 | `CustomDaoHqlInfo.method` 是参数上下文/分页解析的输入（`resolvePageLimit`、`detectParamSource` 都用它）；放宽会让语法损坏文件「假装可用」，产出半截预览。现状「拿不到 method 就返回 null」才是对的——故障自愈成「无图标」 |
| 让 `Alt+Shift+P` 也解析光标 | 它的语义是工作台（读剪贴板），两件事分开；要合并得先改产品定位，不在本券 |
| 改 demo 语料本身 | 语料是对的，坏的是我的操作；D1 的门禁才是防它再坏的手段 |

## 六、风险

1. **门禁依赖 demo 仓在场**：锚点测试读的是同机 `../mybatis-plus-sql-visualizer-demo` 下的真实文件，CI 上没有该仓 ⇒ 需按既有锚点测试的口径 **skip 而非 fail**（与 `DialectDocTableGuardTest` 的 `docsRoot() ?: skip(...)` 同构）。要显式断言「skip 时打印原因」，避免「静默 skip 被当成绿」。
2. **断行反例的可移植性**：反向验证要临时改 demo 文件，必须用 `git checkout` 还原并在测试报告里写明「改动前/后」两次读数。
3. **门禁可能挡住「合法重构」**：若将来 demo 语料故意改成不可预览形态（比如做反例语料），门禁会红——届时在用例里显式白名单，而不是删断言。

## 七、变更记录

- 2026-12-05 08:20 立项：核实结论入账（入口有 3 条、非缺口）；M1/M2/M3 三处误判来源登记；D1 门禁 + D2 文档修正 + D3 Kotlin 缺口（登记不实施）。
- 2026-12-05 09:05 **D1 实施完成**（`lane/demogate` `5aa33501b`）：`DemoCodeNamingReproAnchorTest` 5 例
  （2 正 + 3 反），正向 **5/0/0/0**、连跑 3 次稳定；同批回归 4 套全绿。
  - **反证①（推翻了本券立项时的成因假设）**：把语料第 20 行断成两截后，`getLineMarkerInfo` **仍返回 1 枚**
    ——容错解析器能恢复 `PsiMethod`，所以「断行 → locate 返回 null → 0 枚」不成立。补第二道门
    `assertCorpusSyntaxHealthy`（`PsiErrorElement` 计数，断行读到 4 处）后，用例 2 才真正变红。
  - **反证②**：只把 `commonDao` 改名 `helper` 仍是 1 枚（方法名层 `query` 仍命中）；名字层要**两层都失效**
    （`helper.fetch(...)`）才红。
  - 锚点口径澄清：provider 锚在**调用行的方法名 leaf**（`findByQuery`），不是宿主方法定义名 leaf
    （`CustomDaoHqlGutterLineMarkerProvider` KDoc 已写明与 HqlGutter 的差异）。
- 2026-12-05 09:05 **D2 实施完成**（待提交）：验收文档 §三 入口清单改三行表格 + 补「图标在 ≠ 语料健康」的实测提示；
  §六 追加变更记录。
- 2026-12-05 09:05 **D3 实施完成**（`lane/kotlin-customdao` `0cbfaabd5`）：可行性由「偏保守」转为**可行并已落地**——
  `CustomDaoHqlInfo.method` 的全部消费点本就按可空写（`info.method ?: anchor`），改 `PsiMethod?` **零分支新增**。
  改动 7 个文件（新增 `CustomDaoHqlKotlinLocator` + `CustomDaoHqlKotlinGutterLineMarkerProvider`，抽 5 个文本启发为单一事实源，
  `SqlPreviewService` 拆 `previewCustomDaoHqlInfo`，`kotlin-optional.xml` 注册）。测试 7/0/0/0，反向摘注册红 1。
  - **反证③（值得单开券）**：首轮反向验证是「空绿」——6 个用例直接 `new provider` 不走平台扩展点，摘掉注册仍全绿，
    只证明了认领逻辑对、没证明真机有图标。补「读 `kotlin-optional.xml` 断言注册存在」的第 7 枚用例才真红。
    同类「直接 new provider」的既有测试（含 Java 侧）可能都有此盲区。