# MyBatis SQL Visualizer

[![SongRenShuo/mybatis-plus-sql-visualizer MCP server](https://glama.ai/mcp/servers/SongRenShuo/mybatis-plus-sql-visualizer/badges/score.svg)](https://glama.ai/mcp/servers/SongRenShuo/mybatis-plus-sql-visualizer) [![MyBatis SQL Visualizer MCP server](https://mcprush.com/badge/mybatis-sql-visualizer-mcp/compact.svg)](https://mcprush.com/to/mybatis-sql-visualizer-mcp?ref=badge)

> 服务未启，SQL 先知。

SQL Visualizer 是 IntelliJ IDEA 的 SQL 调试插件。写代码时，不启动应用就能预览 Wrapper、MyBatis / iBatis XML、注解、JPA / Hibernate 可静态推导的 SQL；运行应用后，捕获真实参数、耗时与调用位置，从慢查询直接跳回源码。预览结果可以继续执行、查看执行计划，也可以反向生成 MyBatis-Plus Java 代码。

这里说的执行计划是**真跑库**拿到的：真跑库（连你配置的数据源真实提交）、真参数（从上下文取的实际值，不是占位符）、真耗时（数据库返回的耗时与影响行数）。它不是按 SQL 文本估出来的预估计划——预估计划看不到实际选择了哪个索引、实际扫了多少行。

[官网与在线文档](https://sql-visualizer.jvtools.cn) · [插件市场](https://plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer) · [快速开始](https://sql-visualizer.jvtools.cn/guide/getting-started) · [更新记录](CHANGELOG.md) · [问题反馈](https://sql-visualizer.jvtools.cn/about/feedback) · [GitHub](https://github.com/SongRenShuo/mybatis-plus-sql-visualizer)

> 用着顺手的话，留一条评价吧——你的一句真实体验，比十次下载更能帮到后来的人：[JetBrains Marketplace 评分](https://plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer/reviews)  
> If it saves you time, an honest review helps the next user find it: [Rate on JetBrains Marketplace](https://plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer/reviews)

支持 IntelliJ IDEA 2024.3 及以上版本。Community 版可使用静态预览、日志捕获、代码转换等核心能力；内嵌执行控制台与数据库表入口需要 Ultimate 的 Database Tools。MCP 接入需要 IDEA 2025.2+ 及可用的 MCP Server。

## 几个常被问到的问题

**MyBatis 的 N+1 怎么排查？**

不用一条条数日志。判据是「同形状的 SQL 在同一线程、短时间窗内重复出现」：把 `?` 和参数抹掉后文本一致就算同形状，同一线程 60 秒内满 5 条即嫌疑。面板按 SQL 结构聚合计数，同形状的条目满 3 条，行尾先给琥珀色「同结构 N 条」；同线程满 5 条再标红色「疑似 N+1」。点红色徽章，列表按这一组过滤，顶部给命中条数、首末时间、涉及线程，每条带真实参数、耗时和发起调用的源码位置。手边只有一份日志也能做：取 `Preparing:` 行（它本身就是模板），按线程分组计数即可。

**不启动 Spring，怎么看 Wrapper 最终生成什么 SQL？**

在 Mapper 调用行左侧点预览图标。插件静态还原 wrapper 链，动态条件可勾选、参数可回填，语句类型怎么判的直接写在面板上。不连库、不起服务、不等编译。

**和 MyBatis Log Free / MyBatis Log Plugin 有什么区别？**

那类插件解决的是「控制台日志里的 `?` 还原成带参 SQL」，前提是应用已经跑起来、日志也开着。本插件补两个方向：写代码时就静态预览最终 SQL（应用没启动也能看）；运行时在 JDBC 层挂 agent 采集真实参数、耗时、影响行数（不要求开日志）。两者不冲突，已经在用日志插件的，可以只在排查 N+1 和慢查询时切过来。

**为什么日志里只有 `Preparing:` 没有 `Parameters:`？**

`Parameters:` 那行默认要 TRACE 级别才打印。多数人包级别只开到 DEBUG，于是只剩占位符。要么把对应 mapper 包调到 TRACE，要么用本插件的增强捕获——它走 JDBC 层，不依赖日志级别。

## 能解决什么问题

| 场景 | 用法 |
|---|---|
| Wrapper 或动态条件太复杂，不确定最终 SQL | 在代码左侧点击预览图标，勾选条件、填写参数，直接查看 SQL |
| 老项目还在用 iBatis，`<sqlMap>` 没有预览与跳转 | 在 DAO 调用行点预览图标渲染语句，`#name#` 参数与动态条件可勾选可填值，DAO 与 XML 双向跳转 |
| 日志全是占位符，难以复现问题 | 使用增强捕获获取真实参数、耗时、影响行数与错误信息；也可还原控制台日志 |
| 找到了慢 SQL，却不知道是谁调用的 | 从日志跳转 Java / Mapper XML，展开调用栈逐帧定位，按方法或请求聚焦 |
| 想立即验证生成的 SQL | 在预览中选数据源执行，查看 EXPLAIN、性能建议和 JOIN 关系图 |
| SQL 已调好，还要重新写 Wrapper | 将 SQL 转为 QueryWrapper、LambdaQueryWrapper、Wrappers 或 MPJ 代码 |
| 手里只有一段 SQL 或 XML 片段，不挂在工程里 | 打开 SQL 预览工作台（`Alt+Shift+P`）粘贴，格式化、填值、复制可执行 SQL，或直接执行 |
| 让 AI 帮忙排查 SQL，但不能只靠猜 | 通过 MCP 提供源码渲染、表结构、执行计划、历史检索与静态核查结果 |

## 功能演示

从静态预览、运行期排查，到代码生成与 AI 接入，下面展示主要使用场景。

<!-- 与官网 FeatureAlternate.vue 的八个主模块同序；图片使用稳定 URL，不加版本查询串。 -->

### 1. Wrapper → SQL：不启动服务，也能看见最终语句

支持 MyBatis-Plus 查询、更新、删除与服务链，以及 MyBatis-Plus-Join 联表查询（含把 MPJ 再包一层的自研 Wrapper 子类）。动态条件可勾选，参数可回填，并可保存为按语句隔离的参数预设。语句类型怎么判的直接写在面板上，同一 wrapper 被多处消费时可在工具栏切换预览目标；`update(entity, wrapper)` 的 SET 参数逐列独立填值。

<img src="https://sql-visualizer.jvtools.cn/demo/wrapper-preview.gif" width="800" alt="Wrapper SQL 预览：勾选动态条件并回填参数"/>

[查看 Wrapper 预览说明](https://sql-visualizer.jvtools.cn/features/wrapper-preview)

### 2. SQL 日志：真实参数、耗时与错误放在一起看

增强捕获是默认通道，授权后在应用运行时采集 JDBC 执行信息，不要求应用开启 SQL 日志。列表支持慢查询筛选、同结构聚类、按目标库分组、去重和屏蔽；同形状 SQL 在同一线程 60 秒内反复出现时标红色「疑似 N+1」徽章，点开即见这一组的全貌。单击选中，工具栏「快速预览」打开底部可编辑 SQL，双击进入完整预览。

<img src="https://sql-visualizer.jvtools.cn/demo/sql-log.gif" width="800" alt="新版 SQL 日志列表：筛选、选中条目与底部快速预览"/>

[查看 SQL 日志说明](https://sql-visualizer.jvtools.cn/features/sql-log) · [查看历史检索演示](https://sql-visualizer.jvtools.cn/demo/sql-history.gif)

### 3. 从 SQL 跳回源码：沿调用栈找到业务入口

日志条目可跳转 Java 或 Mapper XML；预览中的调用栈支持悬停或单击摘要展开、点击帧跳转。业务帧优先显示，相邻内部帧折叠；代码左侧图标的右键菜单还可反查该位置的「最近执行记录」。

<img src="https://sql-visualizer.jvtools.cn/demo/sql-log-jump-source.gif" width="800" alt="从 SQL 日志条目定位源码并查看调用位置"/>

[查看源码定位与调用栈说明](https://sql-visualizer.jvtools.cn/features/sql-log)

### 4. SQL → Java：把调好的 SQL 带回代码

选中 SQL 后按 `Alt+Shift+J`，或在工具窗口的「SQL → Java」页签粘贴。支持增删改查、JOIN、GROUP BY、HAVING、DISTINCT 与聚合表达式，可选择调用类和返回类型；不能直接映射的结构会保留透传或降级提示，不冒充完整支持。

<img src="https://sql-visualizer.jvtools.cn/demo/sql-to-java.gif" width="800" alt="SQL 转 MyBatis-Plus Java 代码，选择调用类与返回类型"/>

[查看 SQL → Java 说明](https://sql-visualizer.jvtools.cn/features/sql-to-java)

### 5. CRUD SQL：从实体或数据库表直接生成

在实体类、项目视图实体节点或 Database 表节点右键，选择 INSERT / UPDATE / SELECT / DELETE 后进入预览。候选语句支持打字过滤，列可勾选；自增主键默认不选，逻辑删除与乐观锁字段按实体映射处理。

<img src="https://sql-visualizer.jvtools.cn/demo/crud-sql.gif" width="800" alt="从实体或数据库表生成 CRUD SQL 并选择参与列"/>

[查看 CRUD SQL 说明](https://sql-visualizer.jvtools.cn/features/crud-sql)

### 6. XML 动态 SQL：条件、集合与参数一起预览

支持 `if`、`choose`、`where`、`set`、`foreach`、`bind` 与跨文件 `include`，可查看条件求值结果；MyBatis Generator 生成的 Example 查询按调用点的 `and*` / `or*` 调用还原条件。注解 SQL、自研框架 XML 中的 SQL / HQL 也有对应入口；iBatis 2.x 的 `<sqlMap>` 语句同样可预览，`#name#` 占位与动态条件可交互；MPJ 联表则沿 Wrapper 入口预览。Mapper 接口方法行也有预览图标；注解里的 `${ew.customSqlSegment}` 按调用处的 wrapper 展开。

<img src="https://sql-visualizer.jvtools.cn/demo/xml-preview.gif" width="800" alt="MyBatis XML 动态 SQL 预览：条件切换、集合展开与参数回填"/>

[查看 XML 预览说明](https://sql-visualizer.jvtools.cn/features/xml-preview) · [查看注解 SQL 演示](https://sql-visualizer.jvtools.cn/demo/annotation-preview.gif) · [查看 iBatis 预览演示](https://sql-visualizer.jvtools.cn/demo/ib1_ibatis_preview.gif) · [查看 iBatis 双向跳转演示](https://sql-visualizer.jvtools.cn/demo/ib2_ibatis_nav.gif) · [查看 iBatis 运行期填值演示](https://sql-visualizer.jvtools.cn/demo/ib3_runtime_fill.gif) · [查看 iBatis 说明](https://sql-visualizer.jvtools.cn/features/ibatis-preview)

### 7. JPA / Hibernate：从实体查询到数据库 SQL

支持 Spring Data 派生方法、Repository CRUD、JPQL、Criteria、Specification、Query by Example、HQL 与 hbm 命名查询。嵌入实体字段按映射展开，支持属性覆写与组件路径列名前缀。自研 DAO 用 `Map` 传条件时，`name_like` / `id_eq` 这类 key 的后缀算子同样能还原成 SQL。

<img src="https://sql-visualizer.jvtools.cn/demo/jpa-preview.gif" width="800" alt="JPA 与 Hibernate 查询静态转换为数据库 SQL"/>

[查看 JPA / Hibernate 说明](https://sql-visualizer.jvtools.cn/features/jpa-preview)

### 8. MCP：让 AI 调用有依据的 SQL 工具

Claude Code、Cursor、JetBrains AI Assistant 等客户端可经 IDEA MCP Server 调用插件的 11 个工具，获取源码渲染结果、表列结构、执行计划、历史记录和静态检查结果。插件侧支持总开关与逐工具控制。

<img src="https://sql-visualizer.jvtools.cn/demo/mcp-agent.gif" width="800" alt="AI Assistant 中的 agent 经 MCP 调用 SQL Visualizer 工具"/>

[查看 MCP 工具与接入说明](https://sql-visualizer.jvtools.cn/features/mcp)

更多演示：[SQL 代码补全](https://sql-visualizer.jvtools.cn/demo/code-completion.gif) · [批量操作参数面板](https://sql-visualizer.jvtools.cn/demo/batch-operation.gif) · [执行 SQL](https://sql-visualizer.jvtools.cn/demo/execute-sql.gif) · [EXPLAIN 执行计划](https://sql-visualizer.jvtools.cn/demo/explain-plan.gif) · [JOIN 关系图](https://sql-visualizer.jvtools.cn/demo/join-diagram.gif)

## 能力与边界

### 编码期：静态预览与编辑辅助

- **MyBatis-Plus / MPJ**：Lambda 与字符串 Wrapper、服务链、联表、批量操作，把 MPJ 再包一层的自研 Wrapper 子类沿类型父链识别，声明行与 `selectJoinList` 等调用行都能预览；Java 支持静态预览；Kotlin Wrapper 尚不能可靠还原表和列/值，因此不显示预览图标，主动使用 Convert to SQL/快捷键时说明限制且不生成猜测 SQL。支持逻辑删除、乐观锁、多租户 / 数据权限模拟，以及分页 LIMIT 与可独立关闭的 COUNT 模拟；空 Wrapper（`delete(null)` / `remove(null)` / `update(entity, null)`）也有预览入口。语句类型的判定依据直接写在预览 meta 行，同一 wrapper 变量被多处消费时（先 `update(entity, w)`、重新赋值后再 `delete(w)`）工具栏出现「语句: UPDATE」切换入口，列出全部消费档位，按需切换预览目标；重新赋值即分段，JDK 容器上的同名 `remove` 不参与判型。`update(entity, wrapper)` 的 SET 参数逐列独立（如 `patch.order_no`），填哪列改哪列。`in(col, Arrays.asList(...))` / `List.of(...)` 这类集合字面量逐元素展开成 `IN (…)`，空字面量省略该条件并留痕；UPDATE / DELETE 尾部的 LIMIT 按方言能力渲染，不再静默丢弃。链上有解析不了的方法会点名提示，不会静默消失；查询链的条件全部丢失且没有任何已知条件时不提供预览，面板写明「为避免输出缺少 WHERE 的全表 SQL，此处不提供预览」。
- **MyBatis XML / 注解**：动态标签、OGNL 条件、集合参数、跨命名空间 SQL 片段（按 namespace 走项目索引，改动立即生效；被 include 片段里的 `<bind>` 静态引用 `@类@常量` 也能求值，常量声明在父类或接口上时支持 `@子类@常量`）、`@Select` / `@Update` / `@Delete` / `@Insert` 与 Provider；MyBatis Generator 生成的 Example 查询按调用点的 `and*` / `or*` 调用还原条件，`${criterion.condition}` 落成真实列名与操作符。自研 XML 的自定义标签内嵌 SQL / HQL 可按内容识别，自研框架 `<pages>` 页面数据源里的 HQL 也按实体映射转换成数据库 SQL。Mapper 注解里的 `${ew.customSqlSegment}` 由调用处的 wrapper 片段填充，列清单以注解为准，`@Param(Constants.WRAPPER)` 与 `@Param("ew")` 等价；`<selectKey>` 按引擎口径先摘除再建模、不参与主语句，位置不合法时给出诊断；同一 id 的多方言（`databaseId`）变体按 `id + databaseId` 定位，方法行入口遇到多个变体时弹选择器。
- **iBatis 2.x**：`<sqlMap>` 语句预览（`#name#` 占位按 `parameterClass` 类型定引号、14 种动态条件标签、`<iterate>`、`<selectKey>`，渲染口径以官方 2.3.4.726 引擎做逐字节对照）、SQL 注入着色与折叠、关键字补全；XML 内部引用与「Java DAO ↔ XML 语句」双向跳转，DAO 调用行点图标直接预览。MCP `sqlv_render_sql` 同样支持。开启设置项「在调用处也显示预览图标（上一层）」后，`entity.qryXxx(...)` 这类调用行也出图标（默认关闭）。
- **JPA / Hibernate**：派生查询、JPQL / 原生 `@Query`、Criteria、Specification、QBE、HQL、hbm 映射；支持 `@Embedded` / `@EmbeddedId`、嵌套 `@AttributeOverride`、Spring Data 嵌入前缀。组件路径命名可从工程配置探测或手动指定；实体所在模块无法确定或实体打包在依赖 JAR / lib 模块中时，按「实体所在模块 → 查询宿主模块」级联判定，仍判不出再从工程配置与源码信号探测，还判不出时用已绑定数据源里的真实列名反证；两个候选列都在库里就不猜，显式设置过的命名档不改判。自研 DAO 用 `Map<String, Object>` 传条件时，`name_like` / `id_eq` 这类 key 的后缀算子也能还原成 SQL，未知后缀只提示不猜；条件 Map 先落局部变量再逐条 `put`、或 `putAll` 另一个 Map 的写法照样还原，条件块 / 循环里的 `put`、重新赋值这类判不了的形态保留已知条件并提示条件可能不完整。HQL 实体名撞上多个同名类时，通知里可一键改用完整类名；Kotlin 工程里自定义 DAO 的 HQL 调用行也有预览图标。方法内拼好 HQL 再交给 helper 外传的，方法名行同样出图标；经泛型 helper 透传的调用行在开启「在调用处也显示预览图标（上一层）」后也会亮。
- **其他 SQL 来源**：JdbcTemplate、命名参数、自研 DAO 字符串 SQL，以及 xbatis、Easy-Query、MyBatis Dynamic SQL、Querydsl。支持可静态分析的字符串拼接、StringBuilder / StringBuffer 和源码可见的辅助方法返回值；多分支结果不一致或无法求值时不猜运行结果。
- **参数与预设**：按类型回填标量、集合与日期；未填写的参数默认保留 `?`，也可切换为 NULL / 空字符串。运行期拼接产生的占位（单值、循环、三元、可选片段）可逐个填值，填完即得可执行 SQL。参数值、条件勾选与 foreach 值可保存为本条语句的命名预设。「全选 / 全不选」默认只作用于带判断条件的动态条件，勾上「含固定」才连 `eq("status", 1)` 这类固定条件一起处理。集合值框可点框内图标打开「编辑多个值」对话框：一行一个值，也可直接粘贴整列，逗号分隔、带引号或整段 `IN (...)` 都认，写回成单行逗号形态。
- **方言推断**：预览方言由数据源、项目配置、依赖坐标与语法特征综合推断；推断走到死路（既无数据源与配置也无依赖坐标可依）时，打开含 SQL 的文件会在后台判一次并主动提示——说明按 MySQL 兜底渲染，给「去设置方言」「本项目不再提示」两个动作，每台机器至多一条，歧义或冲突不弹。
- **独立预览工作台**：主侧边栏的「SQL 预览」页签（Tools 菜单或 `Alt+Shift+P`），粘贴 SQL、mapper XML 或 iBatis 2 片段即可格式化、填值、复制可执行 SQL，也可从工程里加载 mapper XML；解析后自动跑一遍静态性能检查，可直接「执行 SQL」（与语句预览同一条执行链，数据源选择与写操作确认一并生效），缺 `<sql>` 片段时就地补齐。输入上限 10 万字符。
- **XML 编辑辅助**：SQL 语法高亮、`#{}` / `${}` 区分、表列与参数补全（列名候选同时收录原名 / snake / UPPER_SNAKE 形态，敲 `DEL_F` 能出 `DEL_FLAG`，插入形态跟随输入大小写）、resultMap 属性补全、引用导航、查找用法和动态标签折叠；Mapper 接口方法行有预览图标（预览在左、跳转在右），点图标或把光标停在方法名上按 `Alt+Shift+Q` 可直接预览对应的 XML 语句，注解 SQL 的快捷键同样按方法定位；方法与 XML 语句、XML 根标签与接口类名之间都能跳转，走平台原生 Ctrl+B / Ctrl+Click，跳转与补全用的语句清单按项目索引一次构建，大工程不再逐次全项目扫描；与同类导航插件在位时按设置让位图标（方法行只让跳转、预览保留）；与其他 SQL 注入器按实际着色区间让位。

静态预览不等于运行结果：运行时分支、数据库内容、无法静态求值的变量需要手动提供参数。代码中的常量可能直接内联，而 ORM 实际执行时仍使用占位符绑定；请用运行期捕获核对真实执行。

### 运行期：捕获、筛选、溯源与历史

- **增强捕获**：默认开启，无需确认即向应用 JVM 接入 agent；可在设置页关闭并回落控制台捕获。正常随应用启动的通道可采集启动期 SQL；对已运行应用的热挂载能力受驱动与语句创建时机限制，必要时重启应用完整采集。默认不脱敏，可在设置中开启参数打码。目标工程用 JDK 6 / 7 时跳过注入并回落控制台捕获（agent 是 Java 8 字节码），状态行会如实说明；默认端口被占时自动顺延到空闲端口。
- **控制台回落**：支持 MyBatis、iBatis、Hibernate、JdbcTemplate 日志；按线程分桶还原并发日志。ShardingSphere 的 Logic SQL 可作为主语句，Actual SQL 作为路由附注；「日志 → SQL」页签支持粘贴整段日志或主动点击「从剪贴板读取」。
- **新版列表**：SQL 高亮跟随 IDE 编辑器配色；单击只选中，底部快速预览按需打开，双击打开完整弹窗。支持类型筛选、搜索与大小写开关、多选复制、慢查询筛选、同结构聚类和按目标库分组。手动向上浏览暂停跟随，点击「滚动到底部」恢复。耗时按测量来源分档：增强捕获为精确计时，控制台日志解析出的近似耗时带 `~` 前缀，被调试器断点挂起的时间从耗时里扣除。自动展开日志窗时，同一侧栏已有别的面板在用就不抢前台。
- **降噪与定位**：精确 / 结构匹配屏蔽刷屏 SQL；同结构计数与「疑似 N+1」徽章辅助排查 N+1，判据见文首 FAQ。可按调用方法、请求或模板聚焦；增强捕获使用真实调用栈定位，JAR 业务包可单独登记，避免跳转停在框架入口；控制台与增强捕获对同一次执行产生的两条目自动折叠为一条，由信息更全的一方合并升级。
- **最近执行记录**：从代码左侧图标右键打开浏览对话框，左侧可多选记录，右侧 SQL 可编辑、复制，双击继续进入完整预览。
- **历史与导出**：开启自动保存后全量落盘，按文件与条目两级浏览；支持正则 / 大小写检索、条目钉住防淘汰、两条 SQL 差异对比。日志与历史均可导出 SQL / CSV / TSV / 文本；SQL 格式包含回填参数、时间 / 来源 / 耗时注释与语句分号。自动保存的 SQL 与回填参数以可读形式（参数是 Base64 编码，不是加密）落在项目 `.idea/sql-visualizer/sql-history/`；增强捕获默认不脱敏，可在设置里开启参数打码（详见「内网、离线与数据边界」）。

调用栈展示不会恢复原先未采到的帧，也不能凭静态快照补出跨线程调用链。控制台缺少参数、耗时或源码信息时，只展示已有证据，不伪造这些信息。

### 验证与生成：执行计划、关系图、风险提示

- **执行 SQL**：预览内嵌 IDEA 原生数据库控制台，可选择数据源并查看结果表格与报错。需要 Ultimate + Database Tools；无此环境仍可预览、复制 SQL。预览里的长 SQL 按视口软折行，悬停可看按子句折行加缩进的可读视图；复制与执行仍取原文。
- **EXPLAIN 与性能建议**：15 种方言中 14 种提供计划入口（GoldenDB 暂不支持）。验证情况：MySQL、MariaDB、PostgreSQL、人大金仓、达梦、openGauss、Oracle 为真机实证，H2 与 SQLite 为引擎级单测，SQL Server 为官方镜像引擎级实证，OceanBase、瀚高、海量为社区镜像引擎级实证，GaussDB 仅官方文档级验证。Oracle 与 SQL Server 的计划不走单语句通道：前者只登记进会话级 PLAN_TABLE，面板给出同连接查看的语句；后者的计划是附加结果集，要在 IDE 控制台里看。默认由原生控制台呈现；设置页可开启 MySQL 家族与 PostgreSQL 家族的面板内结构化渲染（实验选项，默认关闭），不想改设置时点预览面板「更多」菜单的「查看计划树」可单次查看，文本树与 XML 档的方言没有结构化渲染、会说明原因并回退原生控制台。MySQL 家族的表格计划、PostgreSQL / 人大金仓的 JSON 计划与 OceanBase 的计划树附索引建议（全表扫描、未用索引、filesort 等，只提示不改 SQL）。Wrapper、注解、XML、iBatis、pages 与 JPA 各条预览链都会给静态性能建议，独占一行，可一键复制；批量 IN 列表超过方言硬限（Oracle 系 1000、SQL Server 2100、PostgreSQL 系 65535）会提前告警。静态建议不是实际执行计划，也不能替代真实索引与数据分布验证。
- **SQL 快捷模板**：选中表名，或将光标停在表名上，通过右键运行 EXPLAIN / COUNT / 抽样查询；抽样默认 10 行，可在设置中调整。
- **JOIN 关系图**：查看联表与列信息，可导出 PNG / SVG；Community 环境使用降级绘图。
- **写入风险与回滚预案**：`${}` 直接替换有注入提示与确认，无界 UPDATE / DELETE 有风险清单，预览产物是无 WHERE 的全表写时顶部横幅直接警示，执行前可先只读试算影响行数，MCP 直连执行有超时护栏，IDE 原生控制台不受插件该护栏保护。独立工作台或弹窗里直接粘贴的纯 SQL 含未转义 `${...}` 时，结果区顶部同样提示直替处数。INSERT 可推导逆向 DELETE；UPDATE / DELETE 缺少修改前数据时不会凭空生成恢复 SQL，需先查询快照、再按实际数据回填。回滚预案不是事务回滚，也不会自动执行。
- **SQL → Java**：支持单表与 MPJ JOIN、分组聚合、HAVING、DISTINCT、FOR UPDATE 及 Map / Object / VO 返回形态。复杂条件可用 `apply()` 透传；UNION 在 Java 生成层有降级提示，不能承诺所有 SQL 都一键变成等价 Wrapper。
- **CRUD 与分享**：实体 / 数据库表生成 CRUD，按映射处理自增、逻辑删除、乐观锁，MetaObjectHandler 填充字段可安全模拟填充值（不执行用户 Handler）；支持可移植 SQL 与回放脚本导出、与上次预览对比、Markdown / HTML 分享，以及复制为 AI 上下文。

### MCP 工具

| 用途 | 工具 |
|---|---|
| 从源码与日志还原 SQL | `sqlv_render_sql`、`sqlv_render_logs` |
| 获取表结构与执行计划 | `sqlv_schema_context`、`sqlv_explain` |
| 检查风险、性能与 Mapper 契约 | `sqlv_check_sql`、`sqlv_perf_advice`、`sqlv_mapper_check` |
| 生成 CRUD、Java 代码与回滚预案 | `sqlv_crud_sql`、`sqlv_reverse_sql`、`sqlv_rollback_plan` |
| 检索本地 SQL 历史 | `sqlv_history_search` |

工具不提供任意写 SQL 执行入口。`sqlv_explain` 会访问配置的数据源，并对输入做只读查询校验；其他生成 / 预案工具不会自动执行生成结果。多数据源场景建议显式传 `dataSource`，表结构输出会披露实际使用的数据源。`sqlv_render_logs` 与 `sqlv_history_search` 可传 `detail=false` 取紧凑清单，省 AI 上下文；`sqlv_explain` 与 `sqlv_mapper_check` 的成功响应末尾列出 `checksExecuted` / `checksSkipped`，写明执行了哪些检查、跳过了什么及原因。以单个文件启动的 LightEdit 模式下同样会注册工具。接入步骤与参数见 [MCP 文档](https://sql-visualizer.jvtools.cn/features/mcp) 和 [Agent 使用指南](docs/mcp/MCP-Tools-Agent-Guide.md)。

## 安装与开始使用

1. 在 `Settings → Plugins → Marketplace` 搜索 **MyBatis SQL Visualizer**（作者 SongRenShuo），或打开 [插件市场页面](https://plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer) 安装。
2. 打开业务工程，在可识别的 Wrapper、Mapper XML、注解或 JPA 查询旁点击预览图标；也可按 `Alt+Shift+Q`（macOS 为 `Option+Shift+Q`）。
3. 在预览左侧切换条件、填写参数，右侧查看或复制 SQL。需要执行时先在 Database 工具窗口配置数据源。
4. 要查看真实执行，直接运行应用即可（增强捕获默认开启）；在「SQL Visualizer」工具窗口查看日志。若在设置中关闭了增强捕获，可开启应用 SQL 日志后使用控制台通道。

SQL → Java 的快捷键为 `Alt+Shift+J`，打开 SQL 预览工作台为 `Alt+Shift+P`。快捷键可在 Keymap 或插件设置页修改；预览图标可按 Wrapper、XML、注解、JPA / HQL 等来源分组开关。

全局设置在 `Settings → Tools → SQL Visualizer`；项目级设置 `SQL Visualizer（当前项目）` 可覆盖方言、增强捕获、逻辑删除、表名映射等，未覆盖项沿用全局。大多数设置无需重启 IDE；agent 接入及已有应用的采集边界请按实际提示处理。

详细步骤与配置项见 [快速开始](https://sql-visualizer.jvtools.cn/guide/getting-started) 和 [在线文档](https://sql-visualizer.jvtools.cn)。

### 兼容范围

| 环境 | 支持情况 |
|---|---|
| IntelliJ IDEA 2024.3+ | 最低构建号 243，兼容验证覆盖 243 / 253 / 263 平台 |
| Community | 静态预览、日志、代码转换等核心功能可用；数据库相关入口按环境降级 |
| Ultimate + Database Tools | 支持内嵌执行、数据源元数据、数据库表入口等能力 |
| IDEA 2025.2+ + MCP Server | 可向 AI 客户端暴露插件 MCP 工具 |

数据库方言：MySQL、PostgreSQL、Oracle、SQL Server、H2、SQLite、MariaDB、达梦、人大金仓、GoldenDB（中兴）、OceanBase（MySQL 模式）、openGauss、GaussDB、瀚高（HighGo）、海量（Vastbase）。渲染方言支持不等于所有数据库、驱动与热挂载组合均已验证，具体边界见对应功能文档。

### 更新与安装问题

稳定版通过 JetBrains Marketplace 更新。需要抢先体验时，可在插件设置的「更新与诊断」中启用 Gitee 更新通道（默认关闭），或手动「检查更新」；内置更新器在内测清单之外也会再问一次 Marketplace 正式版，取较高的版本提示。支持忽略某个版本，热替换不可用时会提示重启。

- **市场下载出现 TLS 握手错误**：先重试并检查 IDE 的 HTTP Proxy / 网络设置；仍失败时下载插件 ZIP，使用 `Install Plugin from Disk` 安装。
- **提示缺少 Database Tools**：它不是静态预览、日志、SQL → Java 的必需条件；数据库执行相关能力才依赖该模块。旧版安装提示请结合当前插件版本判断。
- **数据库驱动无法下载**：这是 IDE 数据源配置的依赖准备步骤。内网环境可在 Database 数据源属性里指定本地驱动 JAR，或配置内网 Maven 私服。
- **更新后提示必须重启**：插件目录下有多份带同一插件 id 的副本时，免重启热替换会退化为重启生效。安装前会列出副本并自动移到隔离文件夹（保留不删）后继续安装；被隔离过的那一次仍需重启，之后恢复免重启。

### 内测通道（自定义插件仓库）

想让 **IDE 自带的插件页**也能看到内测版，可以在 `Settings → Plugins → ⚙ → Manage Plugin Repositories` 里加一条自定义仓库，地址填清单文件本身：

```text
https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update/plugins.xml
```

两点说明：平台会**原样请求**登记的地址（不会自动补 `/plugins.xml`），所以填的必须是文件 URL；仓库加完需重启 IDE 生效。该通道只挂内测版，稳定版仍走 JetBrains Marketplace。

插件每次自更新后，会把平台的「更新来源」（`options/pluginUpdateSources.xml`）记回 JetBrains Marketplace：正式版由插件页推送，内测版由插件内置更新器推送。平台每个插件只记一条来源，来源若被钉在这条自定义仓库上，插件页就收不到市场正式版——这时设置页「更新与诊断」的「更新来源」一行会给出说明，并提供「改用市场更新」一键交回平台。内网或离线部署需要让来源一直停在这条内测仓库上时，在 IDE 的 vmoptions 里加 `-Dmpvs.update.source=custom`（仓库不可达时回落 Marketplace）。

## 内网、离线与数据边界

SQL 静态预览、代码转换、日志还原、关系图和 CRUD 生成在本地完成，不需要把源码或 SQL 上传到外部服务。执行与 EXPLAIN 需要连接你选择的数据库；增强捕获会监听本机回环端口，用于与应用 JVM 通信。

可选的外部访问包括：检查 / 下载插件更新、主动提交问题反馈、打开官网文档，以及帮助页演示图和交流群二维码的加载。无网时这些在线内容可能不可用，不影响本地静态分析。插件不发任何使用数据；主动反馈时请检查所选附加信息。若启用 MCP 并让外部 AI 客户端调用，返回的 SQL、表结构与历史内容会交给该客户端，其后续数据处理取决于你的客户端与模型服务配置。

本地数据不止捕获日志文件：预览 SQL 历史默认随预览持久化（可含参数快照），参数历史及命名方案在使用后可能以明文 JSON 保存参数值；两者均在 IDE 应用配置目录的 `mp-sql-visualizer.xml` 中，独立于自动保存捕获日志开关。「清除缓存」仅清运行缓存，不清这三类持久数据；设置页可分别打开捕获历史目录、确认清除预览 SQL 历史（含收藏和参数快照）、确认清除参数历史与命名方案。参数清理使旧面板和迟到写回失效，但不连带清除预览历史里的快照。

### 内网更新源

可通过 IDE JVM 系统属性将更新清单替换为内网地址，修改后需重启 IDE。**清单覆盖地址必须是 `https://`**（SEC-04：清单地址决定更新包信任链，明文 http 默认拒绝并回落官方源）：

```text
-Dmpvs.update.manifest.url=https://nexus.intranet.local/plugins/update.json
```

本地验证（`http://localhost` / `http://127.0.0.1`）需显式加逃生开关：

```text
-Dmpvs.update.manifest.url=http://127.0.0.1:8000/update/update.json
-Dmpvs.update.manifest.url.allowHttp=true
```

清单中 `version` 与 `downloadUrl` 必填；`sha256` 可选（更新包 zip 的 SHA-256，64 位小写 hex，声明后下载即校验、不匹配拒装；`dev-support/update-zip-sha256.py` 可辅助生成）。以下仅为格式示例：

```json
{
  "version": "2026.12.12",
  "downloadUrl": "https://nexus.intranet.local/plugins/mybatis-plus-sql-visualizer-2026.12.12.zip",
  "changeNotes": "本次更新说明",
  "publishDate": "2026-12-11",
  "sinceBuild": "243",
  "sha256": "…64 位小写 hex…"
}
```

内网构建还需要预置 Maven 依赖与 JetBrains 平台依赖，和插件安装后的离线使用是两回事。

### 本地安装包目录（免改参数、免重启配置）

不想改 JVM 参数时，更简单的内网分发方式：设置 → 关于 → 版本信息下方的「本地安装包目录」，指向一个存放插件 zip 安装包的文件夹（本机目录或内网共享盘都行）。插件会：

1. 扫描该文件夹（只扫一层，最多 100 个 zip），从包内 `plugin.xml` 读取真实版本号，取最高者与当前版本比较；
2. 发现更高版本时在设置页和启动通知里提示，点「立即安装」即可——新版 IDE（2025.2+）动态热替换、**免重启**生效；旧版 IDE 回退为「重启生效」；
3. 只安装本插件的包：包内 `<id>` 必须匹配、包内不得夹带其他插件目录，且要求 IDE 构建号不高于当前 IDE——放别的插件进去只会被跳过。

目录留空即关闭；路径支持 `~`（macOS/Linux）与中文、空格，不支持 `%VAR%`/`$VAR` 环境变量引用与相对路径。选好或填好目录立即保存，重启后保留；删空目录同样被记住（等于关闭该功能）。目录非法时不保存，状态行会给出具体原因。

## 开发与项目文档

常规构建使用 JDK 17、Gradle Wrapper 与 IntelliJ IDEA Ultimate 2024.3.7.1 编译基线。

| 命令 | 用途 |
|---|---|
| `./gradlew testFast` | 纯逻辑快速测试 |
| `./gradlew test --tests "完整测试类名"` | 指定测试 |
| `./gradlew testShards` | 分片全量测试，包含 agent 子项目测试 |
| `./gradlew runIde` | 启动开发沙盒 |
| `./gradlew buildPlugin` | 生成插件 ZIP |
| `./gradlew verifyGate` | 构建与平台兼容性门禁 |

日常修改先跑相关定向测试，收口统一跑全量；涉及构建依赖、平台 API 或发行时再执行构建与兼容性门禁。并行开发时各分支使用独立工作树与沙盒，具体约定见 [CONTRIBUTING.md](CONTRIBUTING.md#并行开发与工作树)。

- [功能规格](docs/需求文档/20260812-1058-MP-SQL可视化-需求文档.md)
- [开发计划](docs/开发计划/20260812-1058-MP-SQL可视化-开发计划.md)
- [架构设计](docs/架构设计/01-项目架构总览.md)
- [Marketplace 发布流程](docs/发行说明/Marketplace发布流程-说明文档.md)
- [变更记录](CHANGELOG.md)

## 参与贡献

欢迎提交 Issue 与 Pull Request。完整流程、分支模型、测试门槛与代码风格见 [CONTRIBUTING.md](CONTRIBUTING.md)。

- 新功能或行为变更请先开 Issue 讨论；拼写、文档和小范围修复可直接提 PR。
- 外部 PR 以 `dev` 为基分支，`master` 为发布分支。
- 提交前至少跑与改动相关的定向测试，并在 PR 中附命令与读数；全量门禁由维护者收口。
- 全量测试需要测试 demo 与本地 MySQL：先运行 `dev-support/test-demo/setup-test-env.ps1`（或 `.sh`），详见 [CONTRIBUTING.md](CONTRIBUTING.md#全量测试前置测试-demo-与本地数据库)。
- 开发环境、构建/测试命令与扩展指南见[开发与测试指南](docs/架构设计/03-开发与测试指南.md)。
- 提交即表示同意以 [Apache-2.0](LICENSE) 许可发布。

## 参考与致谢

开发中参考了以下插件的公开资料与交互设计，感谢各位作者：

- [MyBatisX](https://plugins.jetbrains.com/plugin/10119)（[源码](https://github.com/baomidou/MybatisX)）：Mapper / XML 导航与 SQL 补全。
- [MyBatisCodeHelperPro](https://plugins.jetbrains.com/plugin/9837)：日志转 SQL 与参数还原。
- [MyBatis Log Free](https://plugins.jetbrains.com/plugin/17898)（[源码](https://github.com/starxg/mybatis-log-plugin-free)）：控制台日志还原。
- [Mybatis Log Ultra](https://plugins.jetbrains.com/plugin/26550)：方法级分组与捕获通道。
- [JTracker](https://plugins.jetbrains.com/plugin/24694)：日志调用链定位。
- [Cool Request](https://www.coolrequest.dev)（[源码](https://github.com/houxinlin/cool-request)）：Java agent 字节码增强与 API 调试。

如果还需要在 IDEA 内调试 HTTP 接口，可以试试 [Cool Request](https://www.coolrequest.dev)。

## 联系作者

扫码添加作者微信或加入交流群。两张都是限时码；群码失效时直接添加作者微信，拉你进群。

| 作者微信 | 交流群 |
|---|---|
| ![作者微信](https://sql-visualizer.jvtools.cn/wechat-qr.jpg) | ![交流群](https://sql-visualizer.jvtools.cn/group-qr.jpg) |

问题与建议请提交到 [官网需求池](https://sql-visualizer.jvtools.cn/about/feedback)。
