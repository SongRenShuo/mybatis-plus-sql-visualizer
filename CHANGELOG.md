<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# SQL Visualizer Changelog

## [Unreleased]

### Fixed

- **空壳子类不再丢父类的表名与主键（T-EntityInheritanceMatrix，`ba0626a3c`）**：`@Table`/`@Entity` 等类级注解沿继承链按最近声明读取，父类不可解析时预览显式提示列可能不全；见[计划册](docs/开发计划/20261202-1030-T-EntityInheritanceMatrix-实体继承形态矩阵与类级注解不沿链读-开发计划.md)。
- **首次打开预览弹窗不再横向铺满、右侧按钮被裁（T-PreviewDialogInitialSize，`b3b997ad0`）**：默认尺寸调用点被上轮改动顺手删掉，弹窗退回按内容撑开；已补回并加守卫。见[计划册](docs/开发计划/20261202-0910-T-PreviewDialogInitialSize-预览弹窗首次打开宽度失控-开发计划.md)。
- **调用栈逐帧跳转在 2026.3 不再「点了没反应」（T-FrameJumpReadAction，`349a14f61` + `d38777be0`）**：导航走写意图读动作、解析挪后台读动作，点击即关弹层。见[计划册](docs/开发计划/20261202-0850-T-FrameJumpReadAction-逐帧跳转在2026.3读动作断言下无反应-开发计划.md)。
- **逐帧跳转不再让 IDE 弹「插件导致的慢操作」报错（T-FrameJumpSlowOp，`95f3a3444`）**：`navigate()` 内部取导航元素时会查 source mirror 索引，EDT 上被判慢操作且记在插件头上；改为在后台读动作里预热 `navigationElement`（走 `PsiDependentCache`，EDT 命中缓存不碰索引），并加守卫钉住预热点。

> 补账说明（L121）：本段是 `2026.11.27`（`ccedc5be1`）之后合流批的**编号对账**，不是一批新功能——用户可感增量已随 `[2026.11.30-beta.1]` 按能力面落账，这里只补「交付了但更新说明里没有编号」的那几条。回填 6 条：D245 / D250 / D263 / D279 / D287 / D307。逐号登记不回填的 12 个，免得下一个人重做一遍考古：D220（「dev 还是 insight 做主线」二选一，审计判定作废）、D258 / D260 / D265 / D270 / D274 / D275 / D276（计划册已立项但未实施，D260 由 D273 取代、D258 缩减为 D276）、D271（销号，已被 D264 修5 覆盖）、D272（2026-12-02 已合入 `master`，见 `[Unreleased] ### Added`）、D277 / D283（计划册「下一全新」指针句，不是任务号）。重算读数：`python -I dev-support/check-lesson-changelog-taskid.py --base 2026.11.27`。

### Added

- **批量 `IN` 列表超方言硬限时提前告警（T-ParamLimit，D272，`f999a0daa`）**：Oracle 系 1000、SQL Server 2100、PG 族 65535 项，超限真机直接报错而非变慢；达梦/金仓未真机验，只 WARN。
- **Oracle 分页预览按 Hibernate 版本改出 ROWNUM 子查询（T-OracleLimitShape 第二步，`a6f51e580`）**：`FETCH FIRST` 只在 6.x + 12c 成立，5.x 与 ≤11g 包成 ROWNUM，探测不到维持原样；见[计划册](docs/开发计划/20261202-0915-T-OracleLimitShape-Oracle分页形态按Hibernate版本决策-开发计划.md)。
- **Oracle 分页预览补 Hibernate 版本边界提示（T-OracleLimitShape，`cb2ce590e`）**：5.x 一律 ROWNUM 包装、6.x+12c 才 `OFFSET…FETCH`，11g 及以前无 `FETCH`——只提示不改渲染，见[计划册](docs/开发计划/20261202-0915-T-OracleLimitShape-Oracle分页形态按Hibernate版本决策-开发计划.md)。
- **自定义 DAO 的分页实参进预览 SQL（T-CustomDaoPageArgs，`e01687258`）**：`findByQueryMaxNum(hql, …, 0, 10)` 此前给无上限 SELECT，现按方言出分页行；识别口径与不覆盖边界见[开发计划册](docs/开发计划/20261202-0830-T-CustomDaoPageArgs-自定义DAO分页实参未进预览-开发计划.md)。

## [2026.12.1-beta.2] - 2026-12-01

> 本版 2 条用户可感修复的落账（上一内测版 `2026.12.1-beta.1` 之后的新增量，不是编号对账）——`T-EmbeddedNamingProbeGap`（依赖 jar 里的 `@Embedded` 值对象丢列名段前缀）、`T-StackFrameJumpAnchor`（调用栈弹层点依赖内的帧跳错位置）。条目按 W8 收在 120 字内，根因、读数与不覆盖边界见各自的开发计划册；自查读数：`python -I dev-support/check-changelog-entry-length.py`。

### Fixed

- **依赖 jar 里的 `@Embedded` 值对象不再丢列名段前缀（T-EmbeddedNamingProbeGap，`5d8345032` + `6f999e291`）**：命名策略探测补齐模块档扫描面，嵌入列候选名对齐 Hibernate 命名策略；见[开发计划册](docs/开发计划/20261201-1755-T-EmbeddedNamingProbeGap-嵌入列丢段前缀与命名策略探测漏档-开发计划.md)。
- **调用栈弹层点库类帧不再跳到无关位置（T-StackFrameJumpAnchor，`711b82911`）**：改为方法优先于行号，只有行号落在该方法区间内才按行跳，其余与代理帧一律落到方法声明；根因与读数见[开发计划册](docs/开发计划/20261201-1625-T-StackFrameJumpAnchor-调用栈弹层逐帧跳转落点校正-开发计划.md)。

## [2026.12.1-beta.1] - 2026-12-01

> 本版 4 条用户可感修复的落账（上一内测版 `2026.11.30-beta.1` 之后的新增量，不是编号对账）——`T-SqlCompletionCaseInsensitive`（补全小写前缀）、`T-ResultMapEntityResolve`（`resultMap` 形态语句的列名补全）、D315 / D316（工具类形参列与 lambda 体内 helper 展开）、LESSONS L64（三处缓存换掉全域 PSI 版本戳）、注解链 `35fe997a1`（注解 SQL 补全不再误杀 SELECT）。条目按 W8 收在 120 字内，根因、读数与不覆盖边界见 `docs/开发计划/` 三册（`20261201-0935-T-SqlCompletionCaseInsensitive-补全小写前缀修复-开发计划.md`、`20261201-1030-T-ResultMapEntityResolve-列名补全缺口-开发计划.md`、`20261201-1045-T-WrapperCrossMethodResidual-工具类形参列与lambda体内helper-开发计划.md`）；自查读数：`python -I dev-support/check-changelog-entry-length.py`。

### Changed

- **插件市场分类换成 9 个官方 tag；自定义框架词 tag 申请被官方回了「暂不采纳」（D245，`d261b3a53` + `9315709ec`）**：工单 #9384256 建议改用 Database + Framework，这两项已在落库 tag 内。
- **市场位次监控脚本入仓，12 个关键词的位次与下载数按日追加 CSV 基线（D250，`ddd6ada42`）**：只读抓 Marketplace 搜索与插件详情，单次取数失败记 ERR 行而不中断。
- **插件页版面收口补记任务编号（D263，`a7d8063bb`）**：描述精简与两张二维码垂直对齐已随 `[2026.11.30-beta.1]` 落账为 T-PluginDescSlim / T-QrValign 两条，内容不重复。
- **demo 锚点普查改按 PSI 取 wrapper 声明行，不再写死物理行号（D279，`c797fdb44`）**：断言由 3 行写死升级为全部声明行，文件头插空行让行号整体漂移后仍绿。
- **ORM 覆盖矩阵补「标记口径」节，9 行 ✅ 降为 🟡（D307，`16ad4fd11`）**：✅ 只给真渲染，只出面板警示的行不得记 ✅——此前「只 `note` 不解析」被当成已支持。

### Fixed

- **工具类把列当形参传下去时，条件不再整条消失（D315，`96afe12d2`）**：`applyNotIn(w, Entity::getStationId, ids)` 这类写法此前 `NOT IN` 整条丢，现在把调用点实参按位绑到形参上再解析。
- **lambda 分组里再调工具类，分组不再变空（D316，`96afe12d2`）**：`and(n -> Tool.applyX(n, id))` 此前组内为空，现在 lambda 体内 helper 调用与主链同源展开。

- **删除语句尾段的 `LIMIT` 不再整段丢掉（D287，`ef1c54e44` + `fc1f8d07d`）**：`last("LIMIT 10")` 与联表 DELETE 的合法 LIMIT 此前解析成功却被丢弃，预览给出无上限 DELETE。
- **实体别名 / 命名策略 / 补全回退三处缓存换掉全域 PSI 版本戳（LESSONS L64，`fb8b3dd8f`）**：改用结构版本 + 逐文件内容指纹 + 条目复核，新增同别名实体或 hbm 映射后不再返回过期结果。
- **SQL 补全小写前缀不再「No suggestions」（T-SqlCompletionCaseInsensitive，`4b9e4bbdd`）**：`se` / `na` 此前全丢——关键字候选表全大写、被平台匹配器二次筛掉；现在按大小写不敏感匹配。
- **`resultMap` 形态语句恢复列名补全（T-ResultMapEntityResolve，`b425511b8` + `abfdf42ed`）**：此前正文零列名候选；现按 `<resultMap>` 的 `type` 推主实体，跨文件 `ns.id`、`extends` 多跳与别名都认。
- **注解 SQL 补全不再把 SELECT 误杀（注解链，`35fe997a1`）**：此前注解补全链把 `SELECT` 当成命中前提致使其被吃掉，现在前缀以平台为准，注解 SQL 的 `SELECT` 照常补全。

## [2026.11.30-beta.1] - 2026-11-30

> 范围＝上一正式版 `2026.11.27`（`ccedc5be1`）之后到本版发行提交的全部用户可见增量。区间内 `src/main` 有 50+ 文件用户可感改动，按能力面合并为 8 项——新功能 2（D273 结果区「查看计划树」按钮 / D309 性能建议可复制）、修复 5（D311 MPJ 默认别名 t+全局序号 / D284~D308 各家 ORM 留痕全族 / T-GetterNamer 连续大写缩写与 JPA 命名 / D305 写语句 LIMIT 不丢 / D308 openGauss 族 DML LIMIT 支持）、优化 1（D310 计划树移入「更多」并常驻）。其余内容营销 / 验收册 / skill / CI 测试类与测试红修复提交用户不可见，不进对外清单。逐条根因与真机读数见 `docs/发行说明/20261130-1915-计划树入口归位与ORM留痕全族-内测说明.md`。

### Added

- **结果区新增「查看计划树」按钮，一键看结构化执行计划（D273）**：此前点「执行计划」只走当前开关状态——默认把语句直送原生数据库控制台，计划树、索引建议、与上次计划的对比都看不到，想切过去只能去设置页改开关。现在结果区多一个按钮，只在**当前方言支持结构化渲染**时出现（MySQL / MariaDB / PostgreSQL / 金仓 / 达梦 / OceanBase / openGauss / GaussDB / Highgo / Vastbase 等十来种，即输出为表格行或 JSON 的那些）；点它本次就以结构化视图呈现，**不改你的任何设置**。文本树与 XML 档的方言（Oracle、SQL Server 等）不显示这个按钮——这些格式本来就不做硬解析，给了按钮点了也没用。缺数据源、没装 Database 插件、SQL 里还有没填的 `?` 时照旧如实回退并说明原因，不会给你一张空树。（`f7dc8c9c9`；验收文档 `1a8a40d10`、真机补验 `386fc40c4`）

### Changed

- **「查看计划树」从结果区主按钮行移进「更多」菜单，主按钮行回到高频项（D310）**：它与紧邻的「执行计划」本来是一对——后者按当前开关走（高频、主路径），前者是「这次换个看法」（低频、旁路），两个并排摆着要人先辨认差别，正是按钮行拥挤的来源。现在它作为「更多」菜单的第十一项（追加在末位，既有十项顺序不变）。同时**改为常驻、不再按方言显隐**：以前只有支持结构化渲染的方言才点亮这个按钮，换到 Oracle / SQL Server 这类方言它就消失；现在菜单项始终在场，点了不支持的结构化格式会按既有降级链说明原因并回退原生控制台。点它**不写任何设置**这条不变（D273 红线，本次同批补了面板层断言）。（`2688f5797`）

- **插件页描述补一条 N+1 检测（GEO 优化，中英对称）**：原先描述里「N+1」出现 0 次——用户最常搜的问题之一在 Marketplace 页面上完全不可见，而 AI 检索（DeepSeek / 知乎直答等）抓竞品描述时正是按问句关键词命中。现在中英各加一条 `<li>`：同形状 SQL（抹掉 `?` 与参数后文本一致）同线程 60 秒滑窗计数、3 条琥珀 / 5 条红色的分级、点开可见命中总数与调用源码位置。不涉及方言数 / MCP 工具数 / 键位 / since-build 四项对账数字，`PluginXmlStructureGuardTest` 23 个用例全过（含双语同构与首 40 字符）。发版后生效（`preserveUIEdits=false`，包内 `plugin.xml` 权威）。

- **插件页描述精简：中文条目 10 → 7，长枚举收敛到代表性子集（T-PluginDescSlim，`a7d8063bb`）**：Marketplace 与 IDE 插件页的描述正文从 7656 字符降到约 5100 字符。Wrapper 六种写法、SQL 来源十余种、国产库驱动八种、方言八个名字这类密集枚举各自收短，细节留在文档站；合并口径为「生成与转换 + CRUD 直出 + 一键回滚」并为一条、「调用栈悬停 + 工作流增强」并为一条。方言数、MCP 工具数、快捷键、最低支持版本四项声明仍与代码对账，守卫照旧。

### Fixed

- **MPJ 联表预览的合并表别名现在与真实执行一致，不再是插件自己编的 `addressDO` 这类名字（D311，`25f96f01f`）**：MyBatis-Plus-Join 的 `leftJoin(AddressDO.class, AddressDO::getUserId, UserDO::getId)` 这种不写别名的三参写法，MPJ 真实生成的是 `LEFT JOIN user_address t1 ON (t1.user_id = t.id)`——`t` 前缀加**全局表序号**（`ConfigProperties.tableAlias` 默认 `t`，`tableIndex` 从 1 起，渲染时才补序号）。本仓预览此前回落「实体类名首字母小写」，同一个查询显示成 `LEFT JOIN user_address addressDO ON (addressDO.user_id = t.id)`，粘到真库执行报 `Unknown column 'addressDO.user_id' in 'on clause'`——与早期 A47 修掉的 ON 列归属缺陷同一个错误类，只是 A47 只修了 ON 两侧的列归属、没修别名本身的默认值。现在两种写法都对：无别名按 `t1`/`t2`…（显式别名优先，但**仍占一个序号**，所以 `leftJoin(X, "addr", …)` 之后第一个无别名 join 是 `t2` 而不是 `t1`；字符串 SQL 形态的 join 走 MPJ 的另一条路径、**不占**序号；`from(子查询)` 也不消耗序号）。同批对齐的还有 `fill(...)` 的关联查询——MPJ 在 fill 内部新起一个独立 wrapper，别名是裸 `t` 没有序号（此前预览同样错成类名）；以及 `delete(Class)` / `deleteAll()` 的联表目标别名。断言的期望值不是推理出来的：用 MPJ 1.5.8 自己的 `getFrom()` / `getSqlSelect()` / `getDeleteSql()` 脱离数据源直接渲染取的读数，已逐条留档到计划册。已知边界：`selectCollection` 找不到对应 leftJoin 时、嵌套三层 collection 的孙表仍按类名（MPJ 官方要求必须有对应 left join，凭空造序号更错），用户全局改 `ConfigProperties.tableAlias` 前缀时不跟随。

- **预览里的性能建议现在也能一键复制了（D309，`00f85ee20`）**：结果区那条性能建议（「标识符使用了 " 引用，MySQL 方言默认不接受…」「ORDER BY 无 LIMIT…」这一行）此前只有渲染没有出口——工具栏的「复制错误信息」只认渲染/解析警示，性能建议为空时按钮直接不出现，用户想拿走屏幕上那条 ⚠ 只能手选那一行，而它是 HTML 着色渲染的，粘出来带 `<font>` 标签残渣。现在这条建议也会点亮复制按钮，复制内容与屏幕上那句话一致（不经宽度预算截断）；只有警示或只有性能建议时按钮都出现，两者都在时先警示、再按顺序列性能建议，两样都没有才隐藏。清空预览后按钮照旧消失。

- **openGauss / GaussDB 的 `DELETE ... LIMIT n` 与 `UPDATE ... LIMIT n` 现在会真的出现在预览里，执行前也不再误报「本方言不支持」（D308，`02cdd05ed`）**：这两条能力面此前都是「保守判无」——语法层真机早就证明 openGauss 接受 LIMIT，但语义（是否真的只删/改 n 行）没验证过，因为实例不是超管、`public` 下没有用户表，DML 全被权限拦。这次换**临时表**探针绕开权限卡点（建临时表只要 TEMP 权限）：3 行表执行 `DELETE ... LIMIT 1` 删 1 行余 2 行、`UPDATE ... LIMIT 1` 只改 1 行，openGauss 5.0.0 / GaussDB Kernel 503.1.0 / PanWeiDB A、B / Vastbase A、B 读数一致 → 两条能力面翻成支持。所以预览不再丢 LIMIT 尾段（丢尾段的方向是「预览比实际宽」，照预览复制会多删多改），能力矩阵里那句「本方言不支持 DELETE ... LIMIT」也不再出现。对照组：HighGo 6.0.1 与 KingBase V8 对 `UPDATE ... LIMIT` 都报 `syntax error at or near "LIMIT"`，保持判无——「PG 派生一律不支持」不能反推整个 openGauss 族；GoldenDB 仍无可用实例，按 MySQL 兼容族继承。
- **`select(Address.class, s -> ...)` 不再把类名当列，谓词也不再被整段丢掉（D304，`bb567094a`）**：MyBatis-Plus 3.4.3.2+ 的 `QueryWrapper.select(Class, Predicate)`（以及 MyBatis-Plus-Join 同签名的旧接口）在真实代码里由两个特殊实参组成：类字面量决定取哪张表的列，lambda 是列的白/黑名单。本仓的解析层此前只给 `selectFilter` 配了这两条规则，`select` 没配，于是类字面量被当成一个普通字符串列名，预览出 `SELECT AddressEntity` 这种根本不存在的列，过滤谓词则无声消失——`select(Address.class, s -> !s.getColumn().equals("id"))` 的 SELECT 列表整段是错的。现在按实参形态认这两参（字符串列 `select("name")`、方法引用列 `select(Entity::getName)` 等写法不受影响），列集取传入实体并按谓词过滤；类解析不出（例如首参是运行期 `Class` 变量）时不再编造伪列，改为在面板点名这条 `select` 无法静态展开。已知残差：传入的是已 join 的关联表时，前缀仍用主表别名而非联表别名（与 `selectFilter` 同源，待后续统一）。

- **MPJ 联表链的 `selectAll(关联实体.class)` 现在按指定实体 + join 别名展开列（D303，`29d90e045`）**：MyBatis-Plus-Join 的 `selectAll(Class[, String prefix])` 是按**传入的类**取列、前缀写该表的别名（官方 `Query.java:164-184`、渲染见 `MPJLambdaWrapper.java:328-346` 的 `tableAlias + "." + column`），本仓解析层此前根本没把首参当实体类，于是 `selectAll(Address.class)` 渲染的仍是主表全列，`selectAll(Address.class, "a")` 更把 "a" 当列名前缀直接拼成 `t.aid` 这种伪列——SELECT 列表整段语义错且零提示。现在首参按实体引用解析：列集取传入实体，前缀取该实体的 join 别名（`selectAll(Address.class)` → 关联表别名 `a`；`selectAll(主表.class)` 仍用主表别名），2 参形态的字符串也走别名而不是拼列名；无参 `selectAll()`（主表全列）与排除字段尾参的既有行为不变。
- **Querydsl 的 `new BooleanBuilder(条件)` 初始条件不再丢，`select(...)` 投影解析不出时会点名（D306，`fd47649a8`）**：这两处此前都安静丢弃，最坏结果都是「预览看着完全正常的全表 SELECT」。①`BooleanBuilder builder = new BooleanBuilder(QUser.user.status.eq(1))` 是官方推荐的带初值写法，转换器只认 `new BooleanBuilder().and(条件)` 那种链式初值，构造器实参里的条件整条消失；若变量之后没有再 `.and()` / `.or()`，`where(builder)` 渲染出的就是没有 WHERE 的 SELECT，而且连红字都没有——用户会以为该查询本来就不筛选。现在两种初值写法都能解析，解析不出来时（初值是变量、静态展开不了）会点名并触发既有的「避免输出缺少 WHERE 的全表 SQL」拒绝产出，不再给一条看着正常的全表语句。②`select(列1, 列2)` 里只要有投影项解析不出来就被静默跳过，列名跟着从 SELECT 列表消失，而 SQL 本身语法完全合法。现在每个解析失败的投影项都会进面板警示（点名实参原文），能解析的列照常渲染。`new BooleanBuilder()` 无参空 builder 仍是合法的零初始条件，不报警。
- **写语句的 `LIMIT` 不再被静默丢掉：`UPDATE ... LIMIT n` 现在真的出现在预览与影响面读数里（D305，`a58a619e5`）**：`UpdateStatement` 此前没有 `limit` 字段，MyBatis Dynamic SQL 的 `update(...).limit(n)`、MyBatis-Plus 的 `last("LIMIT n")` 即使解析成功也被整段丢弃——预览的 UPDATE 没有上限，用户以为只改 10 行、实际改的是全部命中行，方向是「改多了」，比漏条件更隐蔽。现在模型补 `limit`，生成器只在**单表**上渲染（MySQL 多表 `UPDATE ... JOIN ... LIMIT` 非法，`LIMIT offset, count` 也不是 UPDATE 语法——这两类形态不渲染，但在 SQL 末尾以注释留痕，不再无声消失）；方言支持面走新增的 `Dialect.supportsUpdateLimit`（默认随 `DELETE ... LIMIT` 的判定，不新增能力枚举）。同批接线 `deleteFrom(...).limit(n)` 与 `LambdaUpdateWrapper.last("LIMIT n")`（此前同样解析成功却被丢）。执行前的「影响面预演」也同步收窄——此前 UPDATE 带 LIMIT 时会说「命中行全改」，现在按 n 行试算。EasyQuery 的 `updatable(...).limit(n)` 未实装：3.2.16 官方源码里 `Updatable` 族没有 limit 方法（`.m2/.../sql-core-3.2.16-sources.jar` 取证），不存在这个 API。

- **Easy-Query 链上解析失败不再静默：条件、联表、ON、SET 少了什么都会点名（D300，`bafd4b428`）**：Easy-Query（`easyEntityQuery.queryable(...)` 这条 proxy 链）此前对解析失败一律不吭声——最危险的是写路径：`updatable(entity).setColumns(...)` 里 SET 解析不出来时，预览会**降级成「实体全列 SET」**，用户明明只改一列，看到的是改全列，还没有任何提示。现在：①`setColumns` 只要出现过，就只按解析出的列渲染，绝不回填全列；一条都没解析出来时会给「SET 子句为空、语句不完整」的结论性警示，并逐条点名丢掉的 SET。②段级：`whereObject(dto)` 这类会整条吞掉 WHERE 的方法、`select` 投影、`groupBy` / `having` / `union` / `toPage` 都会把方法名列进警示（其中 `distinct()` 现在会真的渲染成 `SELECT DISTINCT`）。③条件级：谓词前没有列、未识别的带实参谓词、值还原不回来的 `eq` / `like` / `in`、范围条件缺端点，都不再从 WHERE 里悄悄消失。④联表级：副表或 ON lambda 解析失败时整张联表不再无声消失；ON 全部解析失败时会点名这条联表——`LEFT JOIN` 没有 ON 就是笛卡尔积，SQL 语法照常合法，肉眼很难发现。⑤`deletable(...).limit(n)` 的 LIMIT 现在会出现在 DELETE 里（此前被丢弃）。留痕只填模型字段，由既有警示通道统一显示。

- **链上写多次 `last(...)` 时预览取错了那一条，删除语句的 `last("AND ...")` 尾缀也从不出现（T-EmitLossResidual，D297，`e1f80a303`）**：`last()` 在 MyBatis-Plus 里是单槽覆盖——limit 文本与非 limit 文本共用同一个 `lastSql`，只有最后一次生效。此前取的是「最后一条**非** limit」，于是 `last("AND x = 1").last("limit 10")` 会渲染出 MP 根本不执行的 `AND x = 1`（面板上是一条更窄的 UPDATE，运行时却是另一条带 LIMIT 的）。现在取最后一条：末条落在 LIMIT 语义位就交给 LIMIT 渲染，否则才进尾缀；两条判据收成 `isLimitTail` 一处实现（此前两侧各写一份且只有一侧 `trimStart`，`last("  LIMIT 10")` 能同时被渲染成 LIMIT 和尾缀）。删除族同时补上尾缀渲染——MP 的 DELETE 模板同样拼 `LAST_SQL_SEGMENT`（`AbstractMethod.java:249`），`lambdaUpdate()...last("AND version = 1").remove()` 运行时按这个条件删，预览此前完全不带它、显示的删除范围比实际更大；尾缀里的 `?` 也按序进参数表。同批修了 `or()` 后紧跟一条还原不出的条件时的挂载点：`or()` 在 MP 里是立即追加 OR 关键字、已被那条丢失的条件消耗，此前却顺延给下一条好条件，产出 `(a OR c)`——这是 MP `a OR bad AND c` 的真超集，写语句等于多改多删；现在复位为 `a AND c`（偏窄、偏安全的降级，条件丢失的红字照旧）。

- **`selectFilter(Address.class, ...)` 现在按 Address 的列过滤，不再拿主表的列顶替（D298，`85511029f`）**：MyBatis-Plus-Join 的 `selectFilter(Class, Predicate)` 按**传入的类**取列缓存（官方 `Query.java:70-76` 的 `ColumnCache.getListField(entityClass)`），本仓此前完全没读首参、一律用主表的列——`selectFilter(Address.class, s -> !s.getColumn().equals("id"))` 实际把主表字段过滤了一遍再套主表别名，SELECT 列表整段语义错，而面板上看不出任何异常。现在按首参类的实体列做白/黑名单过滤；首参是运行期 Class 变量、静态还原不出时进面板警示，不再静默按主表列兜底。谓词把列全过滤掉（`x -> false`）仍是合法零列语义，不报。已知残差：传入类是已 join 的关联表时，官方用该联表的别名做列前缀，这里拿不到 join 别名表，仍用 wrapper 自身别名。
- **EasyQuery / MyBatis Dynamic SQL / Querydsl 的条件解析失败会明确告诉你，不再给一条看起来正常的全表 SQL（T-EmitLossResidual，D295，`5baf6422b`）**：这三家有各自的解析器，走的是与 Wrapper 链不同的一条收口路——那条路只搬各家自己的警示文案、不接统一的警示管线。所以两种形态都没有提示：①链上的 `where` 段解析不出来时（`whereObject(dto)`、谓词存在变量里、`lower()` / `upper()` 这类表达式不支持），条件整段消失，预览照样渲染 `SELECT 全列 FROM 表`，用户会以为该查询本就没有过滤条件；②即使解析器记下了「这个方法没认出来」，面板也不显示。现在三家的未识别条件段与 MyBatis-Plus 的链走同一份文案（抽成一个纯函数，改一处两链同变）：还有其它条件时照常出 SQL，并红字点名漏掉的方法；**零条件 + 有未识别段**时拒绝产出并说明「链上的方法无法静态展开，为避免输出缺少 WHERE 的全表 SQL，此处不提供预览」，拒绝形态与 Wrapper 链一致（此前只有 Wrapper 链有这道闸门）。刻意不叠加「无 WHERE 将写全表」那句——本形态下用户写了条件、只是插件解析不了，两句互相矛盾。闸门只认「写了条件但解析不出」：`where(o -> {})` 这类空条件段、以及 `where(false, ...)` 这种静态关闭的段，照常产出全表查询，不会被拒（用户就是要查全表）。闸门也只管**查询**与**条件族**：UPDATE / DELETE 条件全丢时照常渲染并红字（与 BlockAttack 口径一致，用户至少看得到语句），只有分组 / 排序 / 联表这类结构段丢失不算「条件全丢」。逐条条件族的留痕明细仍由后续 D300/D301/D302 补齐。

- **JPA / Spring Data 的命名同样对齐上游，`URL` 类字段在派生查询、Example 与接口投影里不再出错（T-GetterNamer 第二轮，`aaf0a118e`）**：与下一条同根，但这条是 JPA 域，且比「显示错文本」更重。①属性名三处：Spring Data 派生查询（`findByURLPath`）走 `Introspector.decapitalize`、接口投影走 JavaBeans `PropertyDescriptor.getName()`、QBE 的属性名在 Spring 侧直接取 JPA metamodel 属性名——三者对 `URL` 给出的都是 `URL`，本仓三处却无条件小写首字母，于是 `findByURLPath` 解析成 `uRLPath`、`probe.setURL()` 解析成 `uRL`，查实体字段精确匹配落空后走本地 snake 兜底，`@Column(name = "link")` 这类声明直接丢失（`WHERE u_r_l = ?`）；QBE 的 `withIgnorePaths("URL")` / `withMatcher("URL", …)` 也因键对不上而失效。②列名兜底：Spring Boot 默认的 `CamelCaseToUnderscoresNamingStrategy` 只在小写-大写-小写夹心处插下划线（`URL → url`、`URLPath → urlpath`、`orderID → orderid`），本仓 JPA 域借用了 MP 的口径（`u_r_l`），无数据源时直接出伪列，而且这条错列连数据源校正层都救不回来（错误属性名让查表走的是本地兜底，绕开了 `ColumnInfo`）。现在 JPA 域共用一套口径：属性名走 `NamingStrategy.decapitalize` / `setterToProperty`（与 MyBatis 域共用一份实现），列名与表名兜底走 `hibernateSnakeCase`，12 处落点全部收口（实体列、嵌入列、`@JoinColumn` 外键、集合表、各 converter 的查不中兜底、join 解析的主键/外键/目标表名）。MP 域仍用 `toSnakeCase`（与 MP 的 `camelToUnderline` 同形），两个域各按各的上游。已知边界：Hibernate 7.x 会把数字当断词边界（`user2Name → user2_name`），本仓按 5.6/6.x 口径；`tableNameInference` 设置驱动的表名推断不动（可用 `@Table(name)` 显式纠正）。

- **Querydsl 的 where / set / columns 解析不出来时不再完全静默，写语句不会再「错列少列」或「没有 SET」（T-EmitLossResidual，D301，`6c2276199`）**：Querydsl 链此前失败一律安静丢掉，三种后果都看不出。①`insert(...).columns(a, b, c).values(1, 2, 3)` 里 `b` 解析失败时列清单被压成 `(a, c)`，而值仍按下标取——`c` 拿到 `b` 的值，产出**语法合法、数据错位**的 INSERT，比少列难查得多；现在列与值成对保留/成对剔除，下标绝不前移。②`update(...).set(解析不出的列, 值)` 全部失败时 SET 整段不渲染，预览就是 `UPDATE t_user WHERE id = 1`（语法非法），此前零提示；现在会告诉你哪几处 SET 无法静态解析、已省略。③`where(...)` 的变长谓词、`and/or/not` 的子谓词、`BooleanBuilder` 的每条累积条件、`orderBy` / `groupBy` / `having` 解析失败时，条件或排序列会从 SQL 里消失——少一个 AND 就是多返回、多改、多删，而 SQL 看起来完全正常；现在这些项都会点名列出（带实参摘要），GROUP BY / HAVING 也补上了渲染，不再整段消失。
- **MyBatis Dynamic SQL 与 xbatis 的条件/SET 解析失败不再静默（T-EmitLossResidual，D302，`942c0d75a`）**：两家自有解析器有十几处在实参还原不出时把内容悄悄丢掉，而预览看着完全正常。MyBatis Dynamic SQL 侧影响最大：一是官方写法 `where(...).and(列, 谓词).or(列, 谓词)` 的后续条件**根本不进 SQL**（转换器只认写进 `where` 第二参的谓词链，链段级 `and`/`or` 落在空分支），demo 仓里就有这种写法；二是官方比较谓词工厂名带 `is` 前缀（`isGreaterThan` / `isLessThanOrEqualTo`），名字表却写成了没有 `is` 的形态，这四类比较条件一律消失；三是 `where(列, 谓词, and(...))` 的第 3 个起实参全丢；四是 `where(条件变量)` 这种整条 WHERE 还原不出的链，面板会说「无 WHERE 条件，将更新/删除全表」——用户明明写了 WHERE，看到的却是「你没写」。xbatis 侧两处：`empty`/`notEmpty` 在归一化阶段被主动删掉，DELETE 上少 `notEmpty` 意味着多删空串以外的行而面板零提示；UPDATE 的 SET 列或值还原不出时该列不写，全失败时还会产出没有 SET 的语法非法 UPDATE。另外未知的 `LikeMode` 枚举值此前静默按 `%v%` 渲染。现在统一按「不猜语义、把丢掉的原文摊出来」处理：还原不出的链段/谓词/SET 赋值进面板警示（SET 走既有 `unparsedSets` 文案，带调用原文），WHERE 解析失败改用独立文案与「没写 WHERE」区分，`OR` 缺少左操作数时不再被悄悄改写成 `AND`。合法的空语义保持不报：`build()`/`render()` 终端段、`select(表.allColumns())` 的全列语义、正常的 `set(列, 值)` 与已知 `LikeMode` 都不留痕。
- **MPJ 的 `groupByStr` / `orderByStr` 与两个升降序别名现在按官方签名解析（D296，`9e0b5bc14`）**：这族方法的列名在 MPJ 里恒以 `List<String>` 传入——`groupByStr(List.of("t.a","t.b"))` 是官方唯一写法，而预览把它当成**一个**值占位符，列位只认字符串字面量，于是**一个列都产不出**：`GROUP BY` / `ORDER BY` 整段从 SQL 里消失，面板上再给一行「`groupByStr` 解析不出」的红字。`orderByAscStr` / `orderByDescStr` 这两个官方别名更彻底——名称不在链白名单里，被当伪条件从链上剔除，连红字都不给，排序静默缺失。此外 `orderByStr(condition, isAsc, List)` 的 `isAsc` 参数一直被忽略、恒按 ASC 渲染，写降序看不出问题但执行结果顺序是反的。现在集合字面量（`List.of` / `Arrays.asList` / `Collections.singletonList` / Kotlin `listOf`）在这四个方法的实参位逐个展开成列，布尔条件前缀按签名剥离（`groupByStr(false, ...)` 这类静态为 `false` 的条件整条不产出也**不报警**，与 MPJ `maybeDo(false, ...)` 一致），`isAsc` 决定 ASC/DESC；值列表位置（`in(col, List.of(1,2))` → `IN (?)`）的既有渲染口径不变。布尔前缀的判定同时收成一处（`orderBy` 与 Str 族共用同一谓词）。
- **同一条链上多处条件解析失败时，面板不再只显示一条方法名（T-EmitLossResidual，D299，`3329adbf9`）**：链上两个 `eq`（列不同）都因实参还原不了而从 WHERE 消失时，警示按**方法名**去重，只留一条 `eq`——改掉一处红字就没了，另一处仍丢却不提示（「假消失」）。现在每条留痕都带实参摘要（`eq(colA, 1)`、`orderByStr(sortVar)`、`statusEq(1)`），与联表 / UNION 等结构方法早已使用的 `leftJoin(address t1)` 口径统一；方法 + 实参完全相同的重复失败仍只留一条，面板不会刷屏。条件族、结构分支与未识别方法名共用一个池、一套口径。

- **`getURL` 这类连续大写缩写的字段不再预览出伪列（T-GetterNamer，`0123ace3e`）**：`Entity::getURL` 反解属性名时无条件小写首字母，得到 `uRL`，再按实体字段名精确匹配必然落空，于是走朴素 snake 兜底产出 `u_r_l`；而 MyBatis-Plus 走的是 MyBatis 的 `PropertyNamer.methodToProperty`——只有单字符或第二字符不是大写才小写首字母，正确属性是 `URL`。带 `@TableField` / `@TableId` 声明列名的实体后果最直接：`@TableField("url_addr") private String URL;` 的链预览出 `WHERE u_r_l = ?`，执行会报列不存在；`@TableId("id") private Long ID;` 同理出 `i_d`。现在这条规则收成 `NamingStrategy.getterToProperty` 一处实现，五个入口统一（lambda 列解析、文本兜底实体推断、参数求值占位符名、OGNL 属性路径与模拟求值两处）。单峰驼峰 getter（`getUserName`）与无注解字段的 snake 兜底（`URL → u_r_l`）都不变，后者与 MP 同形。

- **子查询里的占位符不再顶掉后面的参数，写错的方法也会报出来（T-EmitLossSweep，D291，`28253a446`）**：MPJ 的几个子语句（`union` / `from` / `selectSub`，以及子表形式的 `leftJoin(Xxx.class, t -> ..., 左列, 右列)`）内部的条件此前有两处静默丢失。①子查询里用了自研链方法（`union(Refund.class, r -> r.eq(...).byKeyword(...))` 里那个 `byKeyword`）既不报也不留痕，用户看到的 UNION 子查询就是少了条件的样子，没有任何提示；②子查询里的 `?` 没有登记进参数表，参数面板按位置回填时会把**子查询的占位符当成后面条件的参数**——填进去的值落到错误的槽位，而 SQL 文本本身看着完全正常，很难自查。现在四类子语句的未识别方法名都会并回主查询的同一行警示，子查询的占位符也按它在 SQL 文本里的真实位置登记（`union` 本来就这样，`in`/`eq` 子查询、`from`、`selectSub`、子表 `leftJoin` 是这次补齐的）。同批还修了子查询误报：子语句里的 `selectAll` / `setAlias` 这类 MPJ 自有方法此前会因「子链类型与父链不同」被判成无法解析，现在子语句沿用父 Wrapper 的静默规则，正常查询不会冒出红字。
- **`count()` 预览不再把分组统计显示成全表计数，实体更新的 `last("AND ...")` 兜底条件也不再消失（T-EmitLossSweep，D289，`3b8d062bf`）**：两个分支在构造语句时只搬了一部分字段，解析出来的东西被丢掉而面板上看不出。①计数消费（`service.count(w)` / `selectJoinCount(w)` / `lambdaQuery()...count()`）重建语句时只带 6/17 个字段，丢掉 `groupBy` / `having` / `distinct` / `orderBy` / `limit` / `union` / `from` 子查询 / `fill` 等；后果最重的是 `w.groupBy("status").count(qw)`——MyBatis-Plus 运行时返回 N 行（每个 status 一个计数），预览却渲染成 `SELECT COUNT(*) FROM x`（1 行全表计数），**结果形状完全相反且零提示**。现在改为只替换 SELECT 列为 `COUNT(*)`、其余字段全部继承，未来语句模型加字段也不会再漏。②实体更新消费（`service.update(entity, w)`）只搬 4/9 个字段，丢 `rawTail` / `tableAlias` / `joins` / `unparsedSets`；`w.last("AND (last_total - 1 >= 0)")` 这类防超发兜底条件**从来没被渲染过**——预览看是正常 UPDATE，执行会超发。现在先取转换器的完整产物再只覆盖 SET 列；`update(entity, lambdaQuery()...)` 这种查询族 wrapper 也照样带上尾缀。同批把「从链上取 `last` 非 LIMIT 尾缀」的判定收成一个函数（此前两个写族转换器各有一份逐字相同的副本、预览服务里完全没有）。

- **字符串版 `MPJQueryWrapper` 的联表现在真的会出现在预览里，解析不出的也会告诉你（T-SilentLossSweep，D284 + D285，`8e7c42c49`）**：`MPJQueryWrapper` 的 join 处理与它的官方签名对不齐，三种情况都会让 SQL 少东西而面板看不出来。①`fullJoin` 和自定义关键字 `join("CROSS JOIN", ...)` 根本不在支持名单里，SQL 里没有这条联表（D278 之后至少会报一行红字，但拿不到正确的 SQL）；②`leftJoin("address t1 on t1.user_id = t.id")` 是官方真实写法、ON 写在与表名同一个字符串里，此前按空白切开只取前两段，`on t1.user_id = t.id` 整段被丢掉——渲染成 `LEFT JOIN address t1`，没有 ON，等于笛卡尔积，而 JOIN 明明还在，肉眼几乎不可能发现；③运行期变量拼出来的 join 解析失败后被直接过滤掉，JOIN 从 SQL 里消失且零提示。现在 `fullJoin` 渲染成 `FULL JOIN`（此前若只补名单不改分支会静默变成 `RIGHT JOIN`，语义错还不报错）、`join(关键字, ...)` 按你给的关键字原样连接、内联 ON 整段保留；解析失败的联表会进警告并点名具体是哪一条（`leftJoin(joinSql)` 这样带实参原文，一条链上多个 join 才分得清）。同批把三处联表解析入口（字符串版、lambda 版、联表 UPDATE/DELETE 共用的那处）的兜底从「猜一个类型」改成「不猜、留痕」，并收敛了四份逐字重复的参数判定函数。
- **分组、排序、聚合列还原不出来时不再无声消失（T-SilentLossSweep，D286，`2cb7981a8`）**：D278 给「链上没认出来的方法」加了可见性，但「认出了名字、实参却还原不了」这一族当时只覆盖 `last` / `having` / `orderByStr` 三支，其余分支仍是赋值函数返回空就悄悄丢掉。最典型的是 `groupBy`：一个列都解析不出来时 `GROUP BY` 整条从预览里消失，而 `selectCount` 之类的聚合列还在，SQL 语义从「按 X 分组」变成「全表聚合」，行数差着量级却没有任何提示。现在 `groupBy` / `groupByStr`、`orderByAsc` / `orderByDesc` / `orderBy`、`selectMax` / `selectSum` / `selectMin` / `selectAvg` / `selectLen` / `selectCount`、`selectFunc` 这些分支在零产出时都会把方法名列进面板警示。判定挂在赋值函数的**返回值**上，所以 `orderByAsc("别名", ...)` 的别名早退路径和 `selectFunc` 的五条失败路径（第二参不是函数 lambda、枚举映射表外、枚举形态缺列、首参不是 SQL 模板、模板 `%s` 比 `accept` 的列多）一处不漏。反例守住了：`select()` 无实参表示全列、`in()` / `notIn()` 空集合、`select(Class, 谓词)` 过滤出零列都是合法空语义，仍然不报——加留痕会让完全正常的预览冒出红字。
- **MPJ 的 union / from / around / fill / selectCollection 还原不出来时不再无声消失（T-EmitLossSweep，D290，`8162943a4`）**：D285 只给联表补了失败留痕，同一个转换器里其余几个「结构方法」失败时仍是 `?.let {}` / `mapNotNull` 一吞了之。它们各自的后果都不比少一张联表轻：`selectCollection` 是 MPJ 一对一/一对多关联的核心 API，失败时整张子查询表从 `LEFT JOIN` 里消失（那批字段全变 null，SQL 看起来完全合法）；`union` / `unionAll` 失败等于结果集少一半；`from(子查询主表)` 失败时主表替换没生效、FROM 悄悄退回原表；`around` 失败首尾片段没了；`fill` 失败附加查询不生成。现在这五处解析失败都会进面板警示，名字带实参原文（`union(RefundEntity)`、`selectCollection(…)`），一条链上多个同类调用也分得清。合法空语义仍然不报：`selectCollection` 的自由映射形态（首参是 VO 方法引用、本来就不产生 SQL）与 `fill(..., false)`、`around(false, ...)` 这种条件前缀关闭的同款都跳过——判定只认静态可判的 `false` 字面量，并且 `union(Class, boolean brackets, ...)` 的布尔是括号开关、不按条件前缀处理。同批把 xbatis（原 mybatis-mp）的 DELETE / UPDATE 条件解析补上了未识别方法名，此前只取条件列表、自研链方法（如 `byKeyword`）在写语句上零提示。

- **条件从 WHERE 里掉出去时会点名是哪个方法，不再是少半句还看着正常的 SQL（T-EmitLossSweep，D292，`983507eda`）**：D278 起的可见性只覆盖「链上没认出来的方法名」，而条件族还有一类更隐蔽的走法——方法名认得、实参却还原不回来（列名是运行期变量拼的、实参是个还原不出 SQL 的 lambda 等），赋值函数返回 null 之后条件直接从 WHERE 消失，方法名早就被分派走、也不会进未识别名单，结果就是一条少了条件的 SQL 且零提示。查询条件少一条意味着多返回数据，写语句少一条意味着多改多删，危险性不低于查询。现在这类「实参不可还原」会让方法名进面板警示，并且换列名这类同一链上多次出现也能分别看清。合法的空语义保持不报：`eq(条件, 列, 值)` 首参静态为 `false` 的条件前缀、`and(w -> {})` / `or(w -> {})` 空嵌套、`apply` 取不到片段这些本来就不产出 SQL 的形态都跳过，正常预览不会冒红字。

- **`first(...)` 片段整条丢失、链上写两次 `last(...)` 却渲染出不执行的那条（T-EmitLossSweep，D293，`91840336c`）**：两处都是「解析产物本来对、搬运时错了」。①`first("/*+ INDEX(...) */")` 的实参是纯运行期片段时，取值函数返回 null 而赋值写在 `?.let {}` 里——`let` 块根本不执行，`first` 既没进 SQL 也没进警示（分支被命中了，不算未识别）。现在改成显式判断，取不到就留痕；`comment` 结构不动（注释丢掉无害，留痕只会变噪音）。②`last()` 在 MyBatis-Plus 里是**覆盖**语义（`AbstractWrapper` 内部一个 `lastSql` 槽，多次调用只有最后一次生效，源码 `AbstractWrapper.java:264-269`），我方却取第一条非 LIMIT 尾缀——链上写两次 `last(...)` 时预览渲染的是用户实际**不执行**的那条条件，不是少渲染而是渲染错内容，而面板上看完全正常。现在取最后一条，与运行时一致。

- **`selectAll(Address.class, "a")` 不再被渲染成主表全列，`fill(任意实体类)` 也不再整段消失（T-EmitLossSweep，D294，`e52ce64d4`）**：两条都是静默白名单自己的反例——名字进了「转换器有实现、可以静默」的名单，而转换器其实没实现，可见性机制对它完全无效。①MPJ 的 `selectAll(Class, String as)` 是按**指定实体 + 别名前缀**展开列（`MPJQueryWrapper.java:243-251`、`MPJLambdaQueryWrapper.java:222-230`），且根本没有无参重载；此前 `selectAll(Address.class, "a")` 被当成「全列」渲染成主表全列，SELECT 列表整段语义错，联表查询里字段名撞车时还会直接对不上。现在按实体 + 别名展开（解析不出实体时留痕），两处白名单里的 `selectAll` 一并移除。②MPJ 有两个 `fill` 重载把关联表类作为字面量传入，PSI 解析成实体引用，而 `fill` 的分支只认列名与值——整段附加查询从此消失。现在按已解析的实体取表信息。同批修掉自己引入的一处回归：第一版在 lambda 查询给 `selectAll` 加了提前返回，破坏 `selectAll(...) + selectIgnore(...)` 这个合法组合（MPJ 语义是先展开再剔除），改为串行处理。

- **UPDATE / DELETE 少条件时也会给出警示，不再只警告 SELECT（T-UnknownMethodsWrite，D278，`41b79c292` + `bd3a74168`）**：D264 引入的「链上未识别方法」可见性此前只覆盖 SELECT 链，四个写族转换器完全没接——`new LambdaUpdateWrapper<X>().set(...).eq(...).someCustomFilter(...)` 里那条自研过滤条件既不在 SQL 里、也没有任何提示。少条件的 UPDATE 命中行数往往比查询更多，危险性不低于查询。现在 SELECT / UPDATE / DELETE 全族都会把未识别的链方法列进面板红字。同批还有三处：①子查询（`in(列, Sub.class, w -> ...)`）里的未识别方法此前与主链不相通、既不报也不留痕，现在会一起带出；②静默白名单原先按方法名全局共享，`MPJQueryWrapper.fullJoin(...)` / `.union(...)` 这类字符串版没有渲染实现的方法被静默吞掉、JOIN 与 UNION 真的从 SQL 消失，现在按 Wrapper 类型分区，只有「该家族确有渲染实现」的方法才静默（字符串版 `fullJoin` / `union` / `fill` / `from` / `around` 等会报出来）；③`last("AND flag = 1")`、解析不出的 `having`、零产出的 `orderByStr` 现在也会留痕（`last("limit abc")` 这类既有安全忽略口径保持不报）。

- **Wrapper 交给工具类处理后，预览 SQL 不再丢条件或退化成全表查询（T-WrapperToolCrossMethod，D264）**：用户反馈「通过工具类对 QueryWrapper 处理之后，最终的 SQL 里少了这一部分；插件只处理简单的 if 判断，复杂一点就被舍弃」。复现确认这是**收集层与解析层两条独立缺陷**，且有比「少条件」更坏的形态——`mapper.selectList(FilterUtil.buildQuery(1))` 会产出**无 WHERE 的全表 SELECT 且无任何提示**，用户会以为查询本就没有过滤条件。现在：①工具类内再传一层、透传到别的方法、局部别名接住形参，都能把条件收全；②工具类构造并返回 wrapper（`return q` 裸变量、多 return 分支）能被识别并展开；③`w = decorate(w)` 这类自引用赋值不再切断前半段条件（此前会把 `eq` 一并切掉、只留后段）；④非条件方法不再被当成条件方法入链（此前 `buildQuery` 会作为伪条件名进入链）；⑤嵌套 lambda 代码块体按形参筛选，`trim()` / `log.info()` 这类非 wrapper 调用不再混进链（撞上 `select`/`last` 等 MP 方法名时会渲染出语义错误的 SQL）；⑥无法解析条件链时**拒绝产出**并给出明确原因，而不是静默输出无 WHERE SQL；⑦链上未识别的方法名会出现在警告里，用户能看到「少了什么」。

- **XML 内嵌 SQL 预览不再把 `&gt;` / `&lt;` 带进产物（T-XmlEntityDecode，`b8e2fcfc7`）**：`<sql id>` 片段、自研框架 XML 载体（`<datasource>` / `<statement>` 等）、hbm 命名查询这三条链原先直接取 IntelliJ PSI 的源文本，XML 实体原样保留——预览面板与「复制 SQL / 执行 SQL」拿到的是 `WHERE o.update_time &gt;= #{fromTime}`，真机执行必然语法错误（用户报障截图形态，编辑器里 `&gt;` 还会被标红）。现在普通文本段按 XML 规则还原：五个标准实体（`&lt;` `&gt;` `&amp;` `&quot;` `&apos;`）加数字字符引用（`&#62;` / `&#x3E;`），单趟扫描只解一次（`&amp;gt;` 仍是 `&gt;`）；CDATA 段保持字面量，与 MyBatis 运行时一致。独立 SQL 预览工作台的「整段网页转义粘贴」解码收敛到同一实现，顺带补上数字引用与 CDATA 保护。mapper 语句与注解 `<script>` 走 DOM 解析，本来就正确，不受影响。

- **两张二维码不再一高一低（T-QrValign，`a7d8063bb`）**：右码此前比左码整体低 7px。上一版按「两个 `<td>` 写同样 width」修，那只管水平轴；真因是 `<td>` 的 `align`/`valign` 都会被平台白名单剥掉（jsoup `Safelist.relaxed` 的 td 只留 abbr/axis/colspan/rowspan/width），默认 `vertical-align: middle` 下两列说明文字行数不同（3 行 vs 2 行）让内容各自居中，图片起点自然错开。现在表格单元格只放图片、说明文字移到表格外的独立段落：两列内容同高，垂直与水平都自然对齐，不再依赖任何会被剥掉的属性。已在 IDE 自带 JBR 25 的 Swing 渲染器（IDE 插件页同款）实测两码顶边齐平。

## [2026.11.27] - 2026-11-27

> 范围＝上一正式版 `2026.11.25`（`452692060`）之后到本版发行提交的全部用户可见增量（含三轮内测 `2026.11.26-beta.1` / `beta.2` / `2026.11.27-beta.1` 全部内容；三段内测段由本节取代，内测发行版保留共存）。按最终能力面合并为 11 项，`Mapper 方法行预览`与`自研 Wrapper 支持`合并两轮的同族增量、`预览链两处 UI 线程卡顿与一处回填丢失`合并三笔同族修复。其余 mcprush 收录 / 内容营销 / 盘点 / 验收册 / 记忆精简 / CI 与测试类提交用户不可见。逐条根因与真机读数见 `docs/发行说明/20261127-1100-Mapper方法行预览与自研Wrapper及性能收口-发行说明.md`，三轮内测细目见 `docs/发行说明/` 三篇内测说明留档

### Added

- **Mapper 接口方法行也能预览 SQL（T-MapperMethodSqlPreview，`12f3232b8` + `3d6bb9b57`）**：方法名行新增预览图标，点击弹出该方法对应语句的动态 SQL 预览；此外光标停在方法名/参数/返回类型上按 `Alt+Shift+Q`（右键菜单同一入口）也能直接预览，此前这条路会落到「未找到可转换的 Wrapper」。两条入口走与 XML 语句行点击完全一致的装配与渲染链（参数表、`<include>`、`${}` 注入同一套）；同名多方言（`databaseId`）变体弹选择器；没有 XML 语句的方法（含 MP 内置 CRUD）仍回落原有链，不出错源提示。该方法行因此有两枚图标——左预览、右既有跳转箭头；开启同类插件共存让位时只让跳转、预览保留（三家竞品 Java 侧都只有跳转箭头，无预览能力），只装 MyBatisCodeHelperPro 时开让位该行不再为空。不加新设置项，随「MyBatis mapper XML」组开关与总闸。

- **自研 Wrapper 子类（MPJ 套壳封装）现在能预览了（T-ServiceJoinWrapperPreview，D256，`736b6a272`）**：`CustomJoinWrapper extends AbstractLambdaJoinBaseWrapper<…>` 这类把 MPJ 整套复制改名、或在自己框架里再包一层的 Wrapper，此前插件只认官方类名——声明行没有 gutter 图标，Service 封装里的 `repository.selectJoinList(Dto.class, wrapper)` 点了没反应。现在沿类型父链识别（FQN 前缀 / 接口同名组合 / 依赖未索引时按链方法兜底），声明行与 `selectJoinList` / `selectJoinOne` / `selectJoinMap` / `selectJoinCount` 调用行都能直接预览。

### Fixed

- **方法行两枚图标固定为「预览在左、跳转在右」（T-MapperPreviewOrder，`031fb9089` + `6c1dc40a6`）**：第三次报障。此前预览与跳转在同一个 provider 里产出，首次渲染偶发「预览在右、过一会跳到左边」，与 XML 语句行的稳定顺序不一致。前两版修法（同 provider 双 marker、锚点 offset 小一档）都只让收集顺序偏向自己，真机多轮 daemon 复用下仍会翻转。现在改用平台的分列机制：预览固定 `Alignment.LEFT`、跳转保持 `CENTER`，`EditorGutterComponentImpl.processIconsRowForY` 按 alignment 分列排布（先排完所有 LEFT，再把 CENTER 整体放其右侧），左右序与 marker 收集顺序、daemon 增量复用、provider 注册顺序全部无关。另补 `MapperPreviewDaemonOrderTest` 钉住该行为。

- **Mapper 接口方法的 Wrapper 参数不再多出一枚预览图标（T-MapperPreviewDedupAndAnnotationShortcut，`0263bf788`）**：`List<Order> selectByXxx(@Param("ew") Wrapper<Order> ew)` 这种签名里，参数名上曾经也出 Wrapper 预览图标，与方法行的 SQL 预览图标同款同行，看着像「图标重复」。参数在无方法体的接口/抽象方法里只是 `${ew.customSqlSegment}` 占位符、不是可预览的链起点，现在不标；实现类与接口 `default` 方法（有 body）的参数照旧。

- **注解 SQL 的快捷键按方法定位，不再弹全文件列表（T-MapperPreviewDedupAndAnnotationShortcut，`0263bf788`）**：光标停在 `int createDemoTable();` 这类方法声明行（注解在上一行）时按 `Alt+Shift+Q`，此前会列出整个文件的注解 SQL 让人挑；现在直接预览该方法自己的 `@Select`/`@Update` 等注解 SQL。光标在类体空白处时仍保留文件级列表兜底。

- **两个应用同时开着时，先启动的那个不再丢 SQL（T-EpAttachBeforeCapture，`ad4f5994b`）**：控制台捕获通道原先只在控制台创建那一刻装配，先启动应用、之后才点「开始捕获」时，这个控制台拿不到 EP 通道；后启动应用的控制台一旦捕获到 SQL，会把进程级的接管标志置位，前一个控制台的兜底解析也随之中止——表现为「两个应用单独跑都能看到 SQL，同时跑只剩后启动的那个」。现在捕获通道对任何控制台都先装配、捕获开启后自动生效，两边各收各的。

- **预览链两处 UI 线程卡顿与一处回填丢失（T-PreviewFallbackEdtSlowOps / T-PerfSweep34 券01、券05）**：① `Alt+Shift+Q` 落在 Mapper 接口方法、且 Wrapper 链没有命中时，兜底要按 namespace 找同名 XML 语句，这步原先跑在 UI 线程的预览回调里——`idea.log` 每次留两条 `SEVERE Slow operations ... Plugin to blame: MyBatis SQL Visualizer`，索引要追平时界面还会卡一下；现在锚点解析放回后台线程的读动作里完成（`c5685aee8`）。② 同一处兜底链还有第二条分支漏改——光标停在 `deleteAllInBatch()` 这类 Repository 声明行时「按接口泛型找实体」会去查文件名索引并读工程的 Hibernate/Spring 配置文件，这条也在 UI 线程上；现在同样移到后台（`3e434734f`）。③ 预览里遇到未解析的 `<include refid>` 时，弹框里点「从文件选择」、选好 XML 后文本框没有任何变化——回填动作被排在一个「等模态框关掉才执行」的队列上，而那时框已经关了；现在选完即回填（`3e52b138f`）。

- **从日志面板点「设置」不再停在 SQL 日志页中间（T-SqlLogSettingsJumpAnchor，`52322da26`）**：设置页按页面缓存内容与滚动位置，齿轮入口只切页不做定位，于是 SQL 日志这种多分组长页会沿用上次停的位置。现在只切页时落点复位到页顶；搜索与引导链接的带目标定位（滚动 + 高亮）不受影响。

- **join 消费族加了守卫（D256，`84ae88a2d` + `0c15797e5`，随 `736b6a272` 合流进入发行树）**：wrapper 未识别时不再输出 `WHERE id IN (?, ...)` 这类凭空条件的错误 SQL。两笔原始提交写在 11-23，但当时只在 D256 分支上，直到本版 D256 合流才进 master；上个正式版 `2026.11.23` 与 `2026.11.25` 的产物都不含它。

### Changed

- **切换「同类插件共存让位」不再拖慢整个项目（T-PerfSweep34 券02，`56162eaf6`）**：这个开关只影响行号旁的图标，但原先切换后会让所有已打开项目重新做一遍全量代码分析，大工程下要等一会儿才恢复。现在只重算当前打开着的那些文件。图标刷新效果不变。

- **发现 SQL 自动打开日志窗口不再顶掉你正在用的面板（T-AutoShowYield，`12b84ae03`）**：新 UI 同一侧栏同一时刻只显示一块面板，此前自动展开会把正在使用的 API 调试 / HTTP Client / Database 顶掉（表现为「我在看接口响应，日志窗抢上来了」）。现在同一侧栏已有其他工具窗口在显示时不展开，SQL 照常捕获、切回面板即可看到；设置页 SQL 日志组新增子开关「自动展开时让位给正在使用的面板」（默认开，父开关关闭时禁用），关掉即恢复每次必开。

- **gutter 判定顺序与补全预热的内部提速（T-PerfSweep34 券04、券03，`a33d99a4a` + `0b581d5b1`）**：4 个图标 provider 原先对每个语法元素都先读一次插件设置再判断「这个元素是不是我的目标」，现在先做那个几乎零成本的判断；补全上下文预热加了每项目次数上限，冷启动后连续打开很多 mapper 文件时不再每个文件都触发一次较重的实体解析预热（与同批的装配预热同口径，每项目最多 2 个文件）。纯内部重排与节流，无行为变化，首次点击预览/补全仍命中热缓存。

## [2026.11.25] - 2026-11-25

> 范围＝`2026.11.23` 正式版之后到本版发行提交的全部用户可见增量（含内测 `2026.11.24-beta.1` 与 `2026.11.25-beta.1` 全部内容；两段内测段由本节取代，内测发行版保留共存）。按最终能力面合并为 3 项：Mapper 根标签跳接口类、接口类名跳 XML、两侧让位定稿；11.24 让位分侧口径已被 11.25 两侧让位取代。其余为内容营销 / 计划 / 调研 / 探针 / 索引类提交。逐条根因、真机读数与反向验证见 `docs/发行说明/20261125-1130-Mapper根标签与类级跳转及两侧让位转正-发行说明.md` 与 `docs/发行说明/` 两篇内测说明留档

### Added
- **Mapper XML 根标签也能跳接口类（T-MapperNavNamespaceJump，`6f6907655`）**：`<mapper namespace="...">` 根标签行新增「跳 Mapper 接口类」图标，点击 / Ctrl+B / Ctrl+Alt+Home 都能跳到对应接口类，接口里没有方法也能跳；让位登记同步扩到 MyBatisX / MyBatisPlus
- **Mapper 接口类名也有跳转图标（T-MapperClassJump，`ddd37a5be`）**：接口声明行新增「类 → 对应 XML 根标签」图标，点击 / Ctrl+B / GotoRelated（Related）都落到 mapper XML 根标签；对齐同类插件（MPJ/MyBatisX）的类级箭头

### Changed
- **让位覆盖 XML 与 Mapper 两侧，切换开关后立即刷新（T-MapperNavYieldBothSides，`a009cf207` + `ddd37a5be`）**：同类插件在位时 XML 语句行与 Mapper 接口方法行都不再显示本插件跳转图标，同一位置只留对方那一套；切换让位开关后已打开的 mapper/xml 立即重算，无需重开文件。能力前提（反编译核实）：XML 侧 MyBatisCodeHelperPro / MyBatisX / MyBatisPlus 都会画；Java 侧 MyBatisX / MyBatisPlus 会画（`MapperLineMarkerProvider`，锚方法名），MyBatisCodeHelperPro 的 UAST 箭头在当前平台不产出——只装它时 Java 方法行让位后会为空

## [2026.11.23] - 2026-11-23

> 范围＝`2026.11.21` 正式版之后到本版发行提交的全部用户可见增量（含内测 `2026.11.23-beta.1` / `beta.2` 全部内容；两段内测段由本节取代，内测发行版保留共存）。本节按能力面合并，共 7 项用户可感改动；逐条根因、真机读数与反向验证见 `docs/发行说明/20261123-1450-显示名更名与裸SQL横幅及实体字段等修复转正-发行说明.md` 与 `docs/发行说明/` 两篇内测说明留档。

### Added
- **新增 10 个国产/信创数据库方言（第 16~25 方言，官方文档级 + 族推定，未经真机引擎验证；T-DomesticDialects，8735a6a69 / 5ab49ed6b / 692bebc74）**：TiDB、PolarDB-X、PolarDB（Oracle 兼容版）、GBase 8a、GBase 8c、神通 Oscar、优炫 UXDB、AntDB、虚谷 XuGu、崖山 YashanDB——设置页可选、按各自兼容族渲染（MySQL/PG/Oracle 形态分页与引用、UPSERT 按 openGauss 真机实证形态等，逐项证据档见方言 KDoc）。连接面全链接通：`jdbc:polardb(b2|x):` / `jdbc:gbase(8c):` / `jdbc:oscar:` / `jdbc:uxdb:` / `jdbc:antdb:` / `jdbc:xugu:` / `jdbc:yasdb:` URL→方言、列表角标显示、MCP 识别（含「神通/优炫/虚谷/崖山」中文别名）、执行目标路由、IDEA SQL Dialects 语言注册（Generic 样板成对注册）；TiDB/PolarDB-X 走 `jdbc:mysql:` 不劫持（GoldenDB 先例）。能力矩阵如实显示：EXPLAIN 接入 8 家（TiDB/PolarDB-X 文档级 TABLE 档，其余保守 TEXT 档）、神通/崖山无输出形态证据不接入（P-9）；保留字按族底表复用（「宁可多包」，待真机校验）
- **增强捕获驱动面扩容（T-DomesticDialects，5ab49ed6b）**：有专用驱动包名的 5 家（GBase `com.gbase.*`、PolarDB `com.aliyun.polardb.*`、神通 `com.oscar.*`、虚谷 `com.xuguedata.*`、崖山 `com.yashandb.*`）登记进框架帧跳过前缀（agent/IDE/注入模板/文档示例四副本同步），来源定位不再指进驱动内部
- **国产数据库方言支持全景调研（T-DomesticDialects，f3ae7f5fc）**：`docs/调研报告/20261109-2345-国产信创数据库方言扩展-调研报告.md`（四大兼容阵营 + 逐库驱动/EXPLAIN/License 取证 + D1~D4 定案）与 `docs/开发计划/20261109-2345-国产信创数据库方言扩展-开发计划.md`（11 触点标准接入清单 + 券分解 + 验收判据）
- **第三批方言端到端真机验证（T-DomesticDialects 补章，2026-11-11）**：插件渲染套件 + 保留字全量扫描在真引擎上逐方言执行——**GBase 8a 8.6.2 真机**（真引擎级，269 词扫描全绿；驱动取证：官方驱动无公开坐标，MariaDB Connector/J 3.3.3 可连）、**虚谷 XuGuDB 12.10.13 真机**（真引擎级，Central 驱动 `com.xugu.cloudjdbc.Driver`）、其余 7 家按兼容族真引擎（MySQL 8.4.6 / PostgreSQL 16.14 / Oracle Free 23）族级验证全绿；GBase 8c 因测试服务器整机离线未跑（族内同形已由 PG 腿覆盖）。真机读数修掉一处档位错误（GBase 8a EXPLAIN TEXT→**TABLE**，MySQL 式表格行实证）并订正虚谷驱动类名取证（`com.xuguedata` 在 Central 全系 jar 不存在，采集面前缀补 `com.xugu.` 五处副本同步）；虚谷 `DELETE…LIMIT` 精确复验确证语法错误（首次探针 updateCount=-1 为驱动误报），保守判无维持
- **裸 SQL 形态也有 `${}` 直替风险横幅了（T-DollarPlainSqlBanner，master 对齐轮并入，`15a166f43` / `8ceced35b`）**：独立工作台或弹窗里直接粘贴的纯 SQL 含未转义的 `${...}` 时，结果区顶部会给出「预览含 N 处直接替换」的信息级提示（可点 ✕ 本次会话不再弹）——此前该提示只对 mapper XML 语句生效，裸 SQL 只有执行前确认与复制注释两道防线，粘贴后一眼看不出这段 SQL 里有直替拼接面。计数口径与既有扫描一致：SQL 字符串字面量与注释里的 `${}` 算字面量不计，`\${` 转义不计；mapper XML 形态的行为不变

### Fixed
- **全仓隐藏缺陷与性能问题扫描修复（T-HiddenBugPerfScan，2026-11-11~12，四路只读审计 45 条发现全部处置、38 笔修复提交）**：审计排除另一分支待合流的 25 条安全线索，零重复；逐券「修复 + 定向测试 + （行为型）反向探针」收口，明细见 `docs/开发计划/20261111-0550-T-HiddenBugPerfScan-隐藏缺陷与性能问题修复-开发计划.md`。以下一句一条（按券序）：
  - **券 A**（9241e0430）：and/or 块体 lambda 内嵌套调用泄漏进外层链——块体收集补「本 lambda 归属 + 链尾」双过滤，不再生成重复条件
  - **券 B**（8d4fbdb58）：HQL/JPQL 命名/位置参数替换先掩码字面量——字面量内 `:word`/`?N` 不再被换占位符致产物污染与回填错位
  - **券 C**（016601b60）：EP 主通道解析配置快照固化——设置变更同拍刷新（弱引用注册表）+ applyFilter 补 ctx 锁与桥侧对齐
  - **券 D**（e206097b4）：历史文件读取单遍化 + 块级读——修订并入解析遍、boundedLines 告别逐字符虚调用（19MB 实测 15~16.6s 的热路径）
  - **券 E**（a7ae24f94）：SQL→Java 批量路径补实体查找兜底——池任务异常不再静默无反应（PCE 原样上抛 + 用户可见反馈）
  - **券 F**（ad8f3c54e）：9 处 catch(Throwable) 站点补取消协议——PCE 不再被吞成「未找到」空结果
  - **券 G**（b0e5fe69d）：SqlHistoryManager 13 个读/改入口与写路径同锁——池线程 add 与 EDT 读并发不再 CME/撕裂
  - **券 H**（38a9683c6）：EXPLAIN 结果对话框面板树挂载改「常驻一份 + 字段间接」——反复执行不再线性累积泄漏
  - **券 I**（d9e337be4）：参数导入解析器两缺陷——嵌套 JSON 后顶层键不再丢失、首行含逗号 key=value 不再误入 CSV
  - **券 K**（500730ffa）：OGNL 超宽整数字面量不再穿透收敛层（回落 BigDecimal）+ 整型除法语义对齐真实 OGNL
  - **券 L**（e545272ea）：selectFunc 参数位运算符优先级——三参形态别名位不再被聚合函数位吞掉
  - **券 M**（21802789c）：行注释提取零大拷贝反向回扫——缓存未命中 O(字段数×文件大小) 分配归零
  - **券 N**（e487dc735）：字符串版多列 orderByAsc/orderByDesc 不再整体丢失 ORDER BY
  - **券 O**（6237755ba）：SqlTypeClassifier 掩码补反斜杠转义对——INTO OUTFILE 写证据不再从掩码文本消失（确认闸 fail-closed 方向）
  - **券 P**（718c6ead1）：renderLike 重包 LIKE 字面量补单引号转义——含引号常量不再产出断串 SQL
  - **券 Q**（e3e98fc8a）：顶格关键字扫描 O(n²) 归零（startsWith(fromIndex) 零分配）+ 复杂度评分词边界补 `_`
  - **券 R**（72362d4b0）：agent EventBuilder 反射缓存改 ClassValue——静态 Method 强引用不再钉驱动类加载器（券 04 红线补漏网）
  - **券 S**（00f25d6c3）：agent EventBus 满队聚合扫描降本——iterator 锁步进改单次快照 + 尾部快路径（F2b 语义零收窄）
  - **券 T**（446a6b375）：dedupeExisting 手动裁剪 O(n²)→O(n)——万级缓冲「移除重复的sql」不再冻结 EDT
  - **券 V**（1c9831fe3）：设置 JSON 导入后发布 SETTINGS_CHANGE——日志管线/Agent CONFIG/面板不再静默保持旧值
  - **券 W**（f639b7a95）：McpConfigurable.apply 走 loadState(copy) 与全局面板同口径（项目级页拒判：TFS08 契约钉死外部引用须跨 apply 存活）
  - **券 X**（bf9e9bbbb）：PageRequest.of(运行时page, 字面量size) 不再丢 OFFSET 与参数行
  - **券 Y1**（a6a6db76f）：HTML 报告导出写盘移出 EDT——大 SQL 导出不再冻结 UI
  - **券 Y2**（09252a5a6）：删除 DiagramPanel/SqlPreviewPanel dispose 内的自处置——Disposer 树重入双处置
  - **券 Y3**（2f341f216）：PerfRuleEngine 规则异常补 WARN 留痕——性能能力不再静默退化
  - **券 Y4**（e780838a8）：MPJ ON-lambda 的 apply 统一片段通道——运行期拼接段不再静默丢弃
  - **券 Y5**（268149e37）：extractConsoleError 锚定最后一条命中——重复错误报文不再摘录旧错误上下文
  - **券 Y6**（27c69b9a0）：setIncrBy/setDecrBy 方言读取传 project——多项目同开不再错族引用
  - **券 Y7**（d284620ae，**已回退 5132ebf9c——拒判**）：占位符扫描补 MySQL # 行注释与 iBatis  占位语法在本仓不可区分（IbatisXmlPreviewServiceTest 实证回归），不落地
  - **券 Y8**（59ead55f0）：ExpressionEvaluator Char 分支补单引号转义——与 String 分支同口径
  - **券 Y9**（ecc93df6f）：SQL→Java 列对列条件 qualifiedName + 双侧转义——多表列对列不再歧义
  - **券 Y10**（f2e00cbde）：批量链零列实体不再抛 NoSuchElementException——五处 first() 收敛 null 降级
  - **券 Y11**（a88b1020c）：NamedParamParser 跳过字面量/注释——:name 不再收幻影参数
  - **券 Y12**（30b238e30）：OFFSET n ROWS 单独形态报错给可行动文案（模型不可表达「无 count」，接受面扩大另立项）
  - **券 Y13**（72e9ac861）：TrimSqlNode 无 prefix 不剥 prefixOverrides——对齐 MyBatis 原语义
  - **券 Y14**（b5c9464df）：SettingsIO 病态数字收敛 ImportException + version<1 拒绝——异常契约补齐
  - **券 Y15/Y16**（d2277ba75）：设置面板 rebuild 监听器幂等（七处守卫键集）+ 非 UI 页 apply 不再误报语言变更触发全量 rebuild
  - **券 Y17**（c76729072）：Querydsl BooleanBuilder 引用搜索限 useScope——预览不再裸跑全项目 ReferencesSearch

### Changed
- 插件显示名更名 SQL Visualizer → MyBatis SQL Visualizer（T-D244 搜索关键词决策 B1 案）：Marketplace 后台展示名与包内 plugin.xml `<name>` 同步更名，补上名称字段对 mybatis 系搜索词的匹配缺口；插件 ID / xmlId 与界面内品牌文案（错误报告、导出头、二维码说明、设置页标题）不变
- Marketplace 描述关键词批（D246）——首行改 40 字符关键词句，补 iBatis/GoldenDB/openGauss 词面与 slow query/execution plan/sql formatter 精确短语，随下一发行批生效（蓝本列举中的磐维 PanWeiDB 经 Dialect.kt 对账不存在该方言，按实际改列 openGauss，数字 15 不动）
- 描述补增强捕获国产库覆盖句（达梦 / 人大金仓 / GaussDB / 磐维 PanWeiDB / OceanBase / GoldenDB 等已适配，zh+en）；自定义页方言列举对账修正——磐维不占独立格式化方言档，移出 15 种列举、改为增强捕获专项支持表述

### Fixed
- **实体字段识别对齐真机语义（T-EntityFieldStaticHidden，D254）**：预览里静态常量（`TABLE_NAME`、日志器等）不再被当成表列；父子类同名字段只保留子类声明（`@TableLogic`/`@TableId`/`@Version`/`@TableField` 随子类字段生效，不再总是取父类那份）。参数类型提示与 XML 属性补全同步去噪（`serialVersionUID` 不再出现在候选里，`@类@` 静态成员补全不受影响）；父类文件修改后预览立即按新字段解析，不再沿用旧缓存。
- **`setEntity(entity)` 预览的每个条件可以独立填值（T-SetEntityParamKeyCollision，D255）**：此前实体全列展开的所有条件共用一个匿名参数键——左侧参数栏改任意一个框，右侧整段 WHERE 都变成同一个值；点「清除」也只清掉第一个框，要关掉重开预览才恢复。现在每列独立参数键（`query.id`、`query.password`…），改哪个框只影响对应条件，清除立即清空全部条件框；`setUpdateEntity` / `updatable(entity)` 的全列 SET 同步修正。
- **无数据源执行失败后结果区不再是整块绿空白（T-NoDataSourceGreenResultPanel，D253）**：独立工作台粘 SQL 点执行、确认框点「是」后，若项目没配数据源，结果区（原显示格式化 SQL 处）会变成整块纯色空白（真机呈亮绿）。根因＝确认框期间编辑器被释放、失败链无重渲染，结果区空置且容器透明，透出父级主题底色。修法＝结果区容器自带不透明主题底色（消除透出）+ 失败收口在无控制台且编辑器空时用最近结果重建预览编辑器（格式化 SQL 仍在）。有数据源执行路径不变。

## [2026.11.21] - 2026-11-21

> 范围＝`2026.11.17` 正式版之后到本版发行提交的全部用户可见增量（含内测 `2026.11.19-beta.1` / `beta.2`、`2026.11.21-beta.1` 全部内容与其后的增量；两段内测段由本节取代，内测发行版保留共存）。本节按能力面合并；逐条根因、真机读数与反向验证见 `docs/发行说明/20261121-1710-预览工作台收尾与增强捕获修复批-发行说明.md` 与 `docs/发行说明/` 各版内测说明留档。

> 提示：装上本版后**首次启动**可能看到索引条目数增加——本次新增的 iBatis 别名表索引会做一次性的全项目后台重建（从更早版本升级时，mapper namespace / iBatis sqlMap 两个索引同样只建一次），扫描完成后即恢复常态，后续启动不再有。

### Added
- **独立预览工作台底部有动作行了（T-PreviewActionRow，`81ebb4720` / `54af4e9f3`）**：底部新增「执行 SQL / 复制 SQL」两个产物出口。此前页签里**没有复制 SQL 的入口**——想取走去注释的可执行 SQL 只能先进弹窗，或者手工全选 Ctrl+C。顶部图标区保留解析预览 / 格式化 / 从文件加载 / 清空 / 在弹框中打开（清空与在弹框中打开按用户反馈留在原位置，同一动作不两处重复）
- **预览里缺 `<sql>` 片段时可以直接补（T-PreviewActionRow，`81ebb4720`）**：结果区出现「缺少片段：X —— 点此补上内容」。从工作台打开的弹窗里点它，当场用原文重解析、就地看到展开后的 SQL（此前弹窗预览 XML 缺片段完全无处补）。gutter 图标 / 日志 / 历史打开的弹窗不出现该入口——那里没有原文可重解析，不给点了没反应的链接
- **SQL 预览可以独立打开了（T-SqlPreviewStandalone）**：主侧边栏新增「SQL 预览」页签——粘贴一段 SQL 或 mapper XML 片段就能快速格式化、填值、复制可执行 SQL（Tools 菜单与 `Alt+Shift+P` 可直达，剪贴板里疑似 SQL 时自动预填）。XML 片段识别复用插件自研 XML 引擎：动态条件勾选、foreach 重放、bind 回填都可用；网页复制的 `&lt;/&gt;` 转义形态与 markdown 代码围栏也能识别。可用 Registry 键 `sqlvis.preview.standaloneTab`（默认开）关闭页签
- **独立预览工作台可以直接执行了（D233，`2b6467f9e`）**：工具栏新增「执行 SQL」——复用语句预览那套完整执行链（Schema 校验、DML 二次确认、`${}` raw 确认门、方言闸、控制台内嵌），粘贴一段 SQL 就能「解析 → 填值 → 执行 → 看结果」，不用再复制出去；未解析前按钮禁用，点了会提示先解析
- **工作台粘贴即体检（D234，`2b6467f9e`）**：解析成功后自动跑静态性能检查，`SELECT *`、缺 WHERE 一类问题直接出现在预览面板既有的性能建议行（与语句预览同一套规则，不重复报）；Registry `sqlvis.preview.standalonePerfCheck` 可关
- **独立预览支持 iBatis 2 语句（T-StandaloneIbatisRecognize）**：`<dynamic>` / `<isNotNull>` 等 iBatis 2 条件标签、`#id#` / `$name$` 占位语法现在会被识别并交给 iBatis 解析链——条件行可勾选、参数可填值，不再报 `Unknown element <dynamic>`。判定按片段证据（专有标签/属性/占位语法/DTD）加权，判不准时两条解析链都会试一遍再取可用的那条
- **先开弹窗再贴内容也会自动识别（T-DialogPasteReparse）**：工作台「在弹框中打开」拿到空弹窗后，直接往里贴 SQL / mapper / iBatis 片段，静默约 0.8 秒即自动识别出参数与条件行（与页签同一条识别链）；识别成功一次即交还手动编辑，不再自动改写你的改动。正常语句预览打开的弹窗不受影响（那里的编辑是在调产物，不能被冲掉）
- **SQL 日志列表新增「疑似 N+1」红色徽章（T-HdAbsorb D216，`f0aa9b712` + 窗口判定收口 `6bd0cd9e3`）**：同一参数化模板累计 ≥5 条即标红，与既有「同结构 N 条」琥珀计数徽章分层（计数提示 vs 行动建议）；判定按**同线程 60 秒滑动窗**分桶——循环内逐条查询（同一线程短窗重复）命中，而同一模板分散在多个线程（如并发请求各自查一条）不再误报；无线程名的控制台回落条目按会话级窗口回落。Registry `sqlvis.log.nplusOneSuspect` 关闭即回到旧行为、`sqlvis.log.nplusOneSuspect.minCount` 可调阈值
- **「疑似 N+1」徽章点开看全（D235，`cc8b2d960`）**：点击 SQL 日志里的红色 N+1 徽章，列表按该模板过滤成一组，顶部给条数、首末时间、涉及线程（跨线程会写明「分散在 N 个线程」）；「返回全部」按钮或 Esc 退出，右键「只看同结构」的老入口不受影响
- **SQL 日志条目的耗时按测量来源分档：agent 精确计时恒原样，控制台日志解析的近似耗时带 `~` 前缀（T-HdAbsorb D215，`43a1d0a34`）**；同一时间窗内被调试器断点挂起时，agent 耗时按挂起区间与测量窗的交集扣减——断点不再把墙钟虚增成「超慢查询」。挂起补偿可在 Registry `sqlvis.log.durationSuspendCompensation` 关闭（回退通道）
- **预览执行链的数据源记忆新增连接事实指纹兜底（T-HdAbsorb D218，`33d41d694`）**：数据源改名或 IDE 重建导致 UUID/名字两级 last-used 记忆全部落空时，按「URL+用户+库名」指纹唯一命中恢复静默复用，不再每次弹选择器；多条同指纹歧义一律交弹窗
- **MCP 工具输出分档（T-HdAbsorb D219，`c8d797b5d`）**：`sqlv_render_logs` / `sqlv_history_search` 新增可选 `detail` 参数——默认不变（历史契约）；传 `detail=false` 得到摘要/紧凑清单（计数+短预览，AI 上下文预算紧张时用）
- **MCP 门控多了两个自救入口（T-McpGlobalBreakHardening，`d00b49801`）**：设置页 MCP 区多一行只读状态——「外部会话门控：已生效 / 平台契约未识别 / 已关闭 / 无此能力 / 已熔断 / 尚未探测」，不用翻 idea.log 猜门控到底有没有挂上；Registry 键 `sqlvis.mcp.gateFilterEp`（默认开）是逃生开关，平台再改过滤器契约时可以只关这条注册，不必卸载插件

### Changed
- **结果区信息分区：警告只在横幅、性能建议独占一行（T-PreviewInfoLayout，`54af4e9f3`）**：meta 行不再重复贴一遍警告正文（同一句已由黄色横幅承载，含悬停全文与「复制错误信息」），表名与判型依据不再被警告挤掉；性能建议从 meta 的第二行搬到工具栏下方**整行展示**，不再被工具栏挤成「…集，建议添加 LIMIT」这种半句，放不下时整行尾部省略、悬停给全文
- **独立预览的识别链移出界面线程（T-PerfSweep33 券01，`b64e71e43`）**：弹窗贴入识别改为池线程解析——大 XML 片段（上限 100k 字符、最坏 8 次候选解析）不再停在界面线程，贴入停手后不再可感顿挫；同批新增源码守卫钉住「识别不在 EDT 直跑」形态（`resolve` 调用点恰一处、且必须落在池线程出口 `resolveOffEdt` 内）。原弹窗内的「从文件载入」入口已随 T-LoadFilePlacement 迁到独立工作台，其读盘由 `f20a79205` 一并移入后台
- **载入文件与补齐片段的读盘也移出界面线程（T-Perf33MergeAlign，`f20a79205`）**：独立工作台「从文件加载…」与「补齐 SQL 片段」框的「从文件选择…」此前在界面线程直接读文件（大 mapper 会卡界面，超大文件还会先整份读进内存再被拒）。现在选文件留在界面线程、读文本在后台、回填回界面线程；读取前先按文件长度粗筛，超 100k 的文件不再被读进来
- **N+1 嫌疑戳登记加双帽兜底（T-PerfSweep33 券02，`7b318a5d1`）**：SQL 日志面板长期不打开时嫌疑戳不再随捕获速率无界累积（单键 64 保最近段、键数 1024 下一窗重建），窗口判定语义不变
- **EXPLAIN 前置预热与预览主链对齐同内容跳写（T-PerfSweep33 券03，`ca1a38a3b`）**：cache-only 判等在 EXPLAIN 低频路径同样生效，同内容不再绕过零写盘形态
- **「从文件加载」从预览弹窗移到独立工作台（T-LoadFilePlacement，`0611f6ab2`）**：预览弹窗是全插件 21 处入口共用的展示层（gutter 图标、日志、历史、语句预览），在里面换文件会静默改掉「这条 SQL 从哪来」。现在该入口只出现在独立工作台的输入工具栏——选中 mapper XML 后替换输入并直接解析，状态行标注「已从 <文件名> 加载」（替换了原输入会写明），超长文件不写入；弹窗底部回到 执行 / 复制 / 复制并关闭 / 取消 四项
- **设置页「公开的工具」里 SQL Visualizer 工具的灰色描述行现在显示一句话简介并跟随插件语言（T-McpToolDisplayDesc，`e6e5acee7`）**：此前该行只重复工具名（根因＝工具集描述钩子把平台兜底值原样透传，平台给的兜底恰好是工具名）；现在与插件设置页 MCP 工具开关列表同一组双语简述——插件语言中文显示中文、英文显示英文，外部 AI 客户端看到的工具长描述不受影响
- **聚合摘要行排版重做（`9a489db5b` / `57fa2d401`）**：原来整行红字压屏、退出口是个平台默认按钮，和上面的聚焦 chip 很不搭。现在红色只留给「N+1 聚合」这个短标签，条数/时间/线程转次要灰，退出口改成文字链接；同时去掉与聚焦 chip 重复的「同结构 N 条」（改说「命中 N 条」），首末在同一秒时只显示一个时间。顺带修了聚焦 chip 里 × 与文字错位（JButton 边框导致下沉，改图标 + 垂直居中），以及聚合摘要会因 60 秒判定窗过期而中途自己消失的问题

### Fixed
- **「补齐 SQL 片段」框里点「从文件选择…」没有反应（T-PreviewInfoLayout，`54af4e9f3`）**：该框是模态对话框，而文件选择器的父组件传了空——选择器解析不到归属窗口，被压在模态框后面或干脆不显示。现在把选择器挂到框自己的窗口上（工作台「从文件加载…」同批改为挂工作台面板），点开即在前台可选
- **交流群弹窗的二维码改引站点 .jpg 版（`d6d34c3dd`）**：group-qr.png 的文件内容一直是 JPEG（扩展名与字节不符，nosniff 下部分客户端会拒渲染）；站点已补 wechat-qr.jpg，弹窗两码统一走 .jpg（描述区与 README 在 11-03 已改过，只有弹窗还留着 .png）
- **JDK 6/7 的项目开启增强捕获后直接起不来（T-OldJvmPremainGuard，`79cafe2a6`）**：agent 是 Java 8 字节码，JDK 6/7 载不动入口类，`-javaagent` 处理失败会让应用 JVM 启动即终止（现场报 `Unsupported major.minor version 52.0`）。现在注入前先看目标 JDK 版本，低于 8 就跳过并给一次说明；agent 入口另加一层低版本引导类，任何加载失败都只留一行提示，不再影响应用启动
- **增强捕获状态行会如实说明「目标 JDK 低于 8，已跳过注入」（T-AgentStatusOldJvm，`05fd3dff1`）**：此前这类项目错过一次性提示后，设置页会一直显示「等待应用进程启动后挂载」，而它永远挂不上——现在改说已跳过并回落控制台捕获，不再像坏了；且状态行以**本次运行**的事实为准（真实挂载 > 本次跳过 > 上次会话结局），先跑高版本再跑低版本时不会再拿上次的「连接中断」遮住本次的跳过说明
- **多模块并行时，没挂 agent 的模块 SQL 不再被控制台让位吞掉（T-MultiModuleConsoleYield，`eb9711735`）**：让位原是项目级全局闸——agent 在任一进程在线，所有控制台的 SQL 行都丢（两模块只挂一个 agent 时另一模块全灭）。现在按控制台行前缀的进程 PID 归属：挂了 agent 的进程照旧让位防双报，没挂的模块照常从控制台解析
- **老驱动建连接时自执行的内部语句不再混进增强捕获日志（T-DriverInternalSqlFilter，`8ef85fe56`）**：mysql-connector 5.1 每次建连接会自己执行一批 `SELECT @@session...` 系统变量查询（带驱动版本注释），此前被当业务 SQL 占满日志头部。现在识别为驱动内部语句默认过滤，业务 SQL 照常入列
- **IDEA 2026.3 上 MCP 工具清单只列出一两个（D239，`756011136`）**：插件为兼容旧版 Marketplace 校验，工具集是运行期生成的壳类——2026.3 的平台按 Kotlin 元数据扫描工具方法，这些壳类既没有元数据、也不自己声明方法，扫到哪个失败就停在哪，清单里常常只剩 `sqlv_render_sql` 一个。现在壳类补齐元数据、自己声明工具方法并带上注解、给业务类其余方法留同签名占位，11 个工具集都能正常展开；顺带修了平台工具清单缓存不刷新（重算会复用注册初期那份残缺结果，连发三次重算都没用）。真机冷启动 / 关总开关 / 再打开三轮读数：165 个工具（含 11 个 `sqlv_*`）/ 154 个（0 个 `sqlv_*`）/ 165 个。**2025.3 与 2026.2 走同一条平台展开链，同一缺陷一并修**（用两版发行版自带的 kotlin-reflect 与平台 jar 跑 D239 测试类，各 16/16 通过）
- **MCP 设置子页的改动现在真的无需重启生效（T-McpGlobalBreakHardening，`e08f7430e`）**：此前 MCP 子页里切总开关并确定后，工具清单虽然变了，但挂到平台扩展点上的过滤 provider 要重启才会摘/挂——热同步订阅的设置广播被子页漏发（主设置面板有、子页没有）。现在子页 apply 即广播，261 真机实测：勾上→确定无重启即热注册（11 工具立即出现在清单）、取消→确定无重启即热注销；设置页的门控状态行同步刷新
- **IDEA 2026.3 上 MCP 工具清单只剩 1 个（T-McpGlobalBreakHardening，`c75203c7b`）**：2026.3 给工具集接口新增了「是否可配置 / 显示名 / 描述」三个钩子，插件的 11 个工具集没有实现——外部会话清单里只剩注册顺序第一个的 `sqlv_render_sql`（真机实测 92 个工具仅 1 个 sqlv，且无任何报错）。已按 2026.2 的分组口径补齐三个钩子（显示名＝工具类名），2026.3 真机复测 11 个全部在列；2026.1 / 2026.2 不受影响
- **关掉插件 MCP 总开关后，插件不再碰平台 MCP 的过滤链（T-McpGlobalBreakHardening，`d00b49801`）**：此前总开关只影响工具是否可见，挂到平台扩展点上的过滤 provider 照样注册——这正是「MCP 全挂时关总开关无效、只能卸载插件」的根。现在总开关关闭时 toolset 与过滤 provider 两个注册面都不挂，重新打开后即时补注册（无需重启）
- **平台过滤器契约再变也不会拖垮内置 MCP Server（T-McpGlobalBreakHardening，`db2eaaaef`）**：探测从「找到已知形态就注册」改成「白名单之外出现任何方法一律不注册」，suspend 化的接口也按不可识别处理；万一运行期还是调到未知方法，代理先按返回类型给出安全值、并立刻把自己从平台扩展点摘掉（最坏结果是门控不生效，MCP 服务继续可用）。IU-261.25134.95（报障版本）与 IU-262.9437.185 真机实测：`POST /stream` 均 200、11 个 `sqlv_*` 工具在列、日志无 `addAll` NPE
- **IDE 被别的东西卡住时，插件不再跟着一起卡（`7e470a9e4`）**：有用户报「点发送后 IDE 未响应」，线程转储显示真正拖时间的是 IDE 自带的「重复代码片段」检查（它会在代码检查里做一次全工程引用搜索），但插件里凡是「后台任务同步等界面线程」的地方都会被连带挂住——请求都发不出去。现在预览设置刷新与插件卸载的模态探测都改成有上限的等待（超时记一条日志继续走），另外几处高频写文档的地方在内容没变时不再开写命令
- **关掉「SQL 去重」后 N+1 检测照常工作（D237，`5dfae3264`）**：此前关掉去重会让「疑似 N+1」红徽标和它的聚合视图一起无声消失——检测逻辑当时被顺手塞在去重分支里省两次指纹计算（实测单条 3.8µs，本来就可以忽略）。现在两者彻底解耦：去重只管展示是否折叠重复行，N+1 判定与 ShardingSphere 来源条目一并纳入
- **首开不再误报「简化模式/完整编辑器尚未就绪」（T-FirstOpenDegradedLabel）**：预热产物还在路上时被当成「已消费」，于是每次首开都先弹一条失败横幅（随后产物到了又静默换装）；编辑器因标签切换重建时更会稳定复现。现在在途按「准备中」处理（宽限期静默、超时才提示），产物已消费时自动补一轮预热
- **预览弹窗可直接选 mapper XML（T-DialogPickFile）**：弹窗新增「从文件加载…」，选工程里的 XML 直接载入识别，不用先复制粘贴
- **缺失 `<include>` 片段处不再渲染成残句（T-IncludePlaceholder，iBatis 与 MyBatis 两侧同形）**：缺失片段处留 `/* TODO: missing <sql id="…"> */` 注释占位，SQL 结构完整可读；工作台底部同时给「缺少片段：xxx —— 点此补上内容」入口，补齐后立即重渲染；补齐框可直接「从文件选择…」——选中工程里的 mapper XML 后自动抽出该 `<sql id>` 的内容
- **补齐片段对话框按钮跟随插件语言（T-IncludePlaceholder）**：此前显示平台默认的 OK/Cancel，现为「补齐/取消」
- **工作台的 Alt+Shift+Q 真的能重新解析了（T-StandaloneHintAndWarning）**：预览区空态提示写着「按 Alt+Shift+Q 可再次预览」，但该键绑的是 ConvertToSql，只在 Java/XML/kt 文件上启用——工作台输入是 `input.sql`，按键恒被丢弃。现在工作台接管该键为「解析预览」，空态文案也换成工作台自己的（不再提「选中代码」）
- **长警告不再「看不全」（T-StandaloneHintAndWarning）**：警告横幅是单行文本、超宽必被裁，且此前连 tooltip 都没接。现在横幅悬停显示完整文案，**点横幅正文弹出「完整提示信息」对话框**（可选中、可滚动、可一键复制）
- **「在弹框中打开」点了没反应（T-StandaloneDialogOpen）**：动作先置「待弹窗」标志位、再调不带参数的方法，被形参默认值就地抹掉，导致弹窗永不出现（表现为只在页签内刷新）。改为把意图沿调用链传递，并支持**空输入/未识别文本也照样弹窗**（空白编辑器或原文照搬，用户可直接在弹窗内粘贴编辑）
- **错误信息复制出来不可用（T-StandaloneIbatisRecognize）**：识别失败时「复制错误信息」此前只给一句引擎级英文报错。现在给「标题｜来源｜语句｜原因｜建议」五段，可整段贴出定位
- **预览参数已手工加引号的值不再被二次转义成重复引号（T-PreQuotedLiteral，`fdd2b727a`）**：XML 预览里给 int 等参数输入 `'abc'` 这类已带引号的值时，产物变成 `'''abc'''` / `''''`（引号翻倍），根因是渲染链对输入一律再做 `''` 转义再包引号；现在完整引号字面量原样渲染，面板回填、复制/执行 SQL、`:name` 与运行期占位、批量模拟值六条链同批收口，`O'Brien` 类真实撇号转义行为不变
- **iBatis 工程首次预览不再整模块慢扫（T-PerfSweep31 券01，`2ec54381f`）**：`parameterClass` 用别名时，插件原本在第一次点击预览时把语句所在模块的全部 XML 逐个解析来找 sqlMapConfig 别名表（大模块会明显卡一下、且改动要重启才生效）；现在别名在 IDE 索引期摊平成键，一次查询毫秒级出答案，配置保存后立即生效
- **索引构建期点击预览/跳转不再「点了没反应」（T-PerfSweep31 券02/03，`aa13cf33c` / `0c3474bca` / `76ca4b5db`）**：IDE 还在重建索引时点预览，原来异常被静默吞掉；现在等索引就绪后自动重试一次，仍不行会弹可见提示说明原因。`resultType`/`parameterType` 类名解析与实体反查在索引期也不再裸跑不可信的查询
- **同一预览打开内 exec 文件不再重复写盘（T-PerfSweep31 券03，`76ca4b5db`）**：预览首开链的预热改 cache-only——内容一致时跳过写盘与两段收敛等待；「单次打开装配/exec 写次数」补不变式测试钉
- **导出 HTML 报告不再卡住界面（T-PerfSweep31 券03，`5b98f53b0`）**：报告落盘移入后台任务，保存进度有标题提示；悬浮 SQL 编辑的逐键比较改零分配视图；两处会话级缓存补显式上限（防极端场景无界增长）
- **iBatis 图标缓存按项目隔离（T-PerfSweep31 券04，`d205beb7c`）**：多工程同开时，一个工程确认过的语句/调用点不再替另一个工程「作证」；相关日志去重键同步带项目身份
- **Mapper 导航图标缓存按项目隔离（T-PerfSweep32 券02，`db3816ec4`）**：XML↔Java 双向导航的会话级正缓存键补项目身份——多工程同开时，一个工程确认过的 mapper 语句不再替另一个工程「作证」（与上一条 iBatis 缓存隔离同口径）；顺带新增「测试类静默零执行」元守卫与键卫生反向守卫（内部质量面，无用户可见行为变化）
- **调用栈弹层里的动态代理帧不再显示 `$Proxy7` / `$$SpringCGLIB$$0`（T-HdAbsorb D217，`a2928016d`）**：JDK 代理帧反解为承载调用身份的业务接口 FQCN、CGLIB 增强帧剥后缀为基类——点击可直达接口/基类源码；反解失败原样保留（不猜）

## [2026.11.17] - 2026-11-17

> 范围＝`2026.11.16` 正式版之后到本版发行提交的增量，即今日内测 `2026.11.17-beta.1` 转正（换次日新基号，11.16 已被正式版占用）。唯一用户可感变更为 T-IbatisAtShapeGate（`164e6a884`）；根因、读数与反向验证见 `docs/发行说明/20261117-1002-内测-beta.1-iBatis自研语句名快捷键预览修复-内测说明.md` 与本篇正式版说明。

### Fixed
- **带 `@` 的自研 iBatis 语句名，快捷键预览不再误报「未找到」（T-IbatisAtShapeGate，`164e6a884`）**：语句名写成 `组名@命名空间.语句id`（如 `cQAccountTypeByAccountType@custmg.qAccountTypeByAccountType`）时，点左侧图标能正常预览，`Alt+Shift+Q` 却弹「未在光标处找到可预览的 SQL 源」。原因是快捷键这条链的标识符判据不认 `@`，把调用让给 JDBC 通道后判成「不是 SQL」；现在 `@` 被接受，且 JDBC 通道认领后若渲染不出内容会自动再按 iBatis 语句解析一次（查到才接管，查不到仍给原来的提示）

## [2026.11.16] - 2026-11-16

> 范围＝`v2026.11.14` 正式版之后全部用户可见增量，含 11-15 内测 `2026.11.15-beta.1` 与 11-16 同日两轮内测 `2026.11.16-beta.1` / `2026.11.16-beta.2`（今早曾以 `2026.11.16` 发正式版，因随后补入一批修复已撤回三端 tag/发行版，本版一次性纳入全部增量）。本节按能力面合并并取代三个内测段；逐条根因与读数见 `docs/发行说明/` 的 `20261115-0819`、`20261116-1324`、`20261116-1448` 内测说明与本篇正式版说明。

### Fixed
- **mapper 补全的跨文件片段名与 config 变量名不再每次按键重扫全项目 XML（T-IndexScanSweep2 P1，`b77180ee6`）**：`<include refid="…"/>` 的跨文件片段候选与 `${…}` / `<if test>` 里来自 mybatis-config `<properties>` 的变量名，原本每次补全都把最多 500 个 XML 逐个解析拼清单（工程越大越慢、清单却几乎不变）。现在改由项目级服务一次构建、按 IDE 索引状态失效（新增/删除/保存 mapper 或配置即生效，无 5 秒窗口），大工程连续补全只首次建一次清单。Registry `sqlvis.completion.nameIndexCache=false` 可回到旧行为（回退通道下一版删除）
- **Mapper 跳转图标改走自定义索引（T-GutterFirstOpenDelay F1'''，`7dc6c1c73`）**：大工程里「跳到 XML 语句」的图标原本每次全项目扫清单，慢且长期缺席；现在 namespace 在 IDE 索引期摊平成键，运行时一次查询毫秒级出答案，热更新免重启不受影响
- **冷打开时跳转图标不再闪没（F1 `d3eb65079` / F1' `6bc12e9c8`）**：索引未就绪时的瞬时解析失败不再被当成「真没有」，XML→Java 与 Java→XML 都加会话级正缓存 + dumb 乐观产出，本会话确认过存在的语句不再闪没或长期缺席
- **Mapper 图标在目标删除或改名后消失（T-MapperGutterEvict，`c0bc9b043`）**：接口方法删掉或 `<mapper namespace>` 改名后立即摘图标并清记忆；「暂时查不了」与「确定没有」分开判断，iBatis 侧 `8eca5211f` 同族收口
- **iBatis DAO 调用行图标索引化、不再慢半拍或无故消失（T-IbatisGutterPerf，`b5ccf14c7` / `bcad37b84`）**：sqlMap 的 namespace 与语句 id 改走自定义索引，一次查询即出、不再有 5 秒空窗；中途被打断也不再摘掉已显示的图标。只认 `<sqlMap>` 根标签，其它 ORM 不受影响
- **iBatis XML 箭头不跨命名空间认领同名语句、无调用点不出（T-IbatisXmlArrowCallerGate，`e4b3fdd27` / `2eecbdcba`）**：只认裸 `id` 或「本文件 `namespace.` + `id`」两种形态，改名或删掉调用代码后箭头随之消失；Registry `sqlvis.gutter.ibatisXmlArrowRequiresCaller=false` 可恢复旧行为
- **打开 mapper 的预热延后、不再刷读权限报错（F2 `7ad1d1a5d` / `e4b3fdd27`）**：三件预热（调用点预取 / 补全上下文 / 预览装配）推迟到工程就绪后数秒再做，`sqlvis.gutter.warmDelayMs` 可调；到点执行改在正确读权限内完成，不再往日志刷 SEVERE
- **跨命名空间公共片段改了立刻生效（T-MechanismSweep，`501db7d89`）**：`<include refid="其它命名空间.片段名"/>` 与带命名空间的引用改按 namespace 查 IDE 索引，不再有「5 秒旧值」、不随项目 XML 数量变慢；删掉了 iBatis 定位里内部 A/B 用的全项目扫描回退开关
- **跨文件片段里的 bind 静态常量能认出（T-BindStaticRefCrossNs，`ad1deacb0`）**：被 include 进来的片段里的 `@常量@` 此前一律求值为空，现覆盖这类片段；常量声明在父类或接口上时也支持按 `@子类@常量` 解析
- **SQL 日志工具窗首次打开少一条无害告警（T-DebugLogNoise，`c79026ea9`）**：排序按钮工具栏在显示前被手动刷新发出的 `toolbar manual update is ignored` 告警已去掉，按钮外观与提示不变

## [2026.11.14] - 2026-11-14

> 范围＝`2026.11.12` 正式版之后的全部用户可见增量，含内测 `2026.11.13-beta.1` / `2026.11.13-beta.2` / `2026.11.14-beta.1` 三轮，以及发行提交前的本地安装包目录持久化修复（`59a9d1baa`）。本节按能力面归并并取代三个内测段；逐条记录（根因、读数、反向验证）见 `docs/发行说明/` 的三篇内测说明（`20261113-1210` / `20261113-1704` / `20261114-0957`）与本篇正式版说明。

### Added
- **预览面板给出「类型依据」与「预览目标」切换（T-PreviewStmtTypeScope，1b3af3ec5）**：语句类型（UPDATE/DELETE/COUNT/EXISTS）是怎么判出来的直接写在 meta 行——「类型依据: `remove()` 消费（第 235 行）」；同一 wrapper 上有多种消费写法时（真实工程常见：同一个变量先 `update(entity, w)`、重新赋值后再 `delete(w)`），工具栏出现「语句: UPDATE」切换入口，列出全部档位（带方法名与行号）按需切换，悬停也列出全部候选。查询链被判成 UPDATE 这类困惑不必再翻源码猜，也不必因为一个变量被复用就只看到一种语句
- **方言推断走到死路时会主动说一声（T-NotifyTune 券 A）**：智能推断既没有数据源、项目配置、依赖坐标也没有语法特征可依时，预览其实一直在按 MySQL 兜底渲染，但用户不开预览或设置就看不到——预览面板的状态行和设置页的推断结果都太被动。现在打开含 SQL 的文件（Wrapper 链、注解 SQL、JPA `@Query`、JdbcTemplate、iBatis `sqlMap`、mapper XML、hbm 都算）时在后台判一次，只有真死路（`UNAVAILABLE` 且无方言名）才弹一条提示，说清「按 MySQL 兜底、遇 Oracle/PostgreSQL/SQL Server 会有差异」，并给两个动作：**去设置方言**直接打开插件设置并滚动高亮到方言行，**本项目不再提示**永久静默。标题不写 MyBatis——插件支持面不止它。开关默认开，每台机器至多一条，歧义/冲突不弹（面板里已有处理）
- **本地安装包目录重启后不再丢失（T-LocalDirPersist，`59a9d1baa`）**：选好或填好目录立即保存——原来只有点「确定」才落盘，而选目录→检测→安装的流程不会经过确定，导致每次重启都要重填；删空目录同样被记住（等于关闭该功能），路径不合法时不保存并在状态行说明原因
- **开封即用：打开 mapper XML 时在后台预热一次预览装配（T-PreviewAssemblyWarm）**：本会话第一次打开预览要等约 700ms（其中装配那 351ms 含着首次类加载与 JIT），之后每次只要 55~75ms。现在打开 mapper XML 时就在后台把装配算一遍——**只算不建界面**，结果丢弃，把冷启动成本挪到用户点击之前。**每文件只预热一次、每项目至多 2 个文件**（一个 mapper 常有十几条语句，按语句去重会一次预热十几遍）；可在 Registry 里关掉（`sqlvis.preview.assemblyWarm`，默认开），关掉即回到点击时才装配
- **补全插入形态跟随输入大小写风格（`c5646b239`）**：大写 SQL 就提大写（`DEL_FLAG`），小写 SQL 就提小写（`del_flag`），混合或空前缀按实体原形态；其余别名注册为候选的可查找串，敲哪种都能搜到
- **补全触发可见化 + 打开文件时后台预热补全上下文（`acf503f83`）**：补全为什么没弹/弹了什么有了日志可查；打开 mapper XML 时就在后台把表/列上下文备好，首次敲补全不再从零解析

### Fixed
- **消掉数据源切换按钮每次刷新打的 2 条平台告警（`be43c4bf6`）**：预览控制台顶部的数据源按钮（显示当前数据源名那个）内部镜像界面状态时，用了平台点名的反模式写法，IDE 日志里每次刷新都会记 2 条带堆栈的 WARN（一个会话能攒几十条）。改走平台自家的批量复制通道后告警消失，按钮显示不受影响
- **打开预览时不再顺带把工程打进重索引（也不再多一条「EDT 上慢操作」告警）**：预览打开时会写一份带方言映射的临时 SQL 文件并把控制台准备好；而给这份频繁重写的文件设方言映射，会让 IDE 在每次写入后重算「语言替换」并推文件属性——实测整个工程短暂进入索引态、补全也随之短暂失灵。现在预览打开只显示 SQL，**执行控制台在你第一次执行（或切换数据源）时才准备**；想恢复「打开即准备控制台」的旧行为，可在 Registry 里把 `sqlvis.preview.eagerConsole` 置 true
- **方言映射不再每轮重写**：预览用的 SQL 文件需要设方言映射，探测拿不到结果时旧逻辑会每轮重写一次，而平台的方言推送会让整个工程重算文件属性（实测会让 IDE 短暂进入索引态）。现在写入成功会记一条本地备忘，探测不可用时凭它跳过；探测可用时仍以 IDE 自己的配置为准（你手动改过映射我们不会拦）
- **启动期反查索引被重复建了 7 次（只 1 次建成）**：启动阶段工程结构版本抖动会换掉缓存条目，已完成的扫描结果被「条目已换」直接丢弃、随即在新条目上重扫（实测同秒 7 次「候选源=注解索引」、只 1 次建成）。现在结果落到**当前**条目；跨 ORM 回补的全项目扫描也改按结构版本缓存（不再每个 5 分钟 TTL 重扫一遍）
- **表名反查按 ORM 分源，JPA 工程同样适用**：上一版把反查的候选源收窄到 `@TableName` 后，JPA 实体（`@Table(name=…)`，`javax` 与 `jakarta` 两代都认）会整片漏掉。现在按 ORM 分源查注解索引；注解索引没命中时再退回一次「全项目推断」，覆盖 MBG / iBatis / Kotlin / 自定义映射这些没有表名注解的工程
- **后台索引扫描的 CPU 从「全项目类」降到「带 `@TableName` 的实体」（`ee8c69e9a`）**：这条扫描（4.7~9.7 秒一趟）此前要遍历工程内所有类并逐个推断表名，其中绝大多数不是实体——现在直接走 IDEA 自带的注解索引只取带注解的类（实测 16804 类 → 812 类，稳态重建 4737ms → **187ms**）；一个注解都没有的工程（JPA/原生 MyBatis）自动退回原口径，能力不变
- **联表候选的取数不再压在打开预览与补全上（`ee8c69e9a`）**：冷态首次要 374ms（只解析出 1 个候选），现在命中缓存直接用、未命中就后台预热，本次先给主表兜底，预热落地后自动回填（实测点击链 0~2ms）
- **补全不再被后台索引建立拖住**：反查索引改到后台线程后，EDT 上的补全路径**只派发不等待**（原来最多会等满 800ms）；扫描在平台要写权限时会被撤销、撤销后 10 秒冷却，避免连续输入把一次扫描打成反复重试白烧 CPU
- **改了实体上的注解或字段，预览与补全最多一分钟内还是旧的（`ad292a169`）**：实体解析结果按「类名 + 时间窗」缓存，命中条件写成「60 秒内一律命中」，于是内容变了也照旧复用——改了 `@TableName` 或字段后，预览的表名与列名候选会继续用旧值。现在改按**类正文指纹**判据：内容没变就复用（PSI 重建不再导致反复重算），真改了立刻生效
- **打开预览面板仍然慢（T-StartupReadLockFreeze §二十二，`c96759946` + `e99750f53`）**：真机日志里 `resolve=` 段反复出现 3.7~4.0 秒——「SQL 表名 → 实体类」的反查原本查一个表名就把工程内所有类扫一遍，而这份缓存挂在 PSI 版本上，预览自己写执行文件、建临时文档就会把它顶掉，于是**每次打开都在重扫**（16804 个类的工程一趟 3.8 秒）。现在改成一次扫描建「表名 → 类」全表索引（任意表名都是 O(1) 命中），失效基准换成项目结构版本 + 5 分钟 TTL：打字与我方写入不再作废它。第二轮实测发现这一趟扫描本身要 **4.7~9.7 秒**且跑在点击线程上，遂把建索引挪到后台线程、点击至多有界等 800ms（等不到就本次降级、下次命中）
- **热更新后设置页点「确定」没反应（T-HotUpdateSettingsGuard，`29e872abe`）**：本地安装包动态更新（免重启装）之后，设置页保存会静默失败，只能完全退出 IDE 才恢复。现在更新前一刻自动关掉正开着的设置窗口（只关设置窗口，不碰预览面板等可能有未保存内容的对话框），并弹一条提示说明更新已生效、若「确定」无反应请重启 IDE——气泡里带重启入口
- **`@TableName` 注解索引兜底恒空（`47634d4c5`）**：该兜底反查把**全限定名**传给了注解索引，而这个索引的键是**注解简单名**（243 字节码实证：建键时把 `(` 之后整段截断，属性名/属性值都不进索引），所以它从未命中过——恰恰是「工程没接 MP 依赖、注解类解析不到」时最需要它的场景。改传简单名并按注解原文筛同名，不额外触发 resolve
- **退出 IDE 时日志里报插件内存泄漏（`a02ad51cf`）**：预览面板的编辑器与补全监听只在「组件移除」那条路径上释放，IDE 直接退出时那条路径不必然到达，于是平台在关闭时按 `Memory leak detected … Plugin to blame: SQL Visualizer` 记账四条（预览编辑器、它的光标与视图子件、补全监听）。现在面板销毁时兜底释放这二者（幂等，与既有路径不冲突），退出不再刷这几条
- **敲 `DEL_F` 补不出 `DEL_FLAG`（`3813d832c`）**：实体列名是驼峰（`delFlag`）而 SQL 里写大写蛇形时，前缀匹配命中不了，列名候选整段为空。现在列名候选同时收录原名 / snake / UPPER_SNAKE 三种形态，任一形态命中即给出
- **补全上下文解析加缓存与计数埋点（`d29bec9d5`）**：实体解析结果按「类名 + 文件版本」缓存（解析不再每敲一次来一遍），并给补全链加计数埋点，慢在哪儿有读数可看
- **MBG 查询的列名补全给出 `xxx_example` 假列（T-StartupReadLockFreeze §二十五，`7a0d2a101`）**：`selectByExample(XxxExample)` 的实参是查询条件对象，却被当成实体、表名推成 `cust_channel_example`，列只剩 Example 自身的 3 个字段。现在参数名以 Example 结尾时按 MBG 约定回查同包实体 `Xxx`，查不到则跳过（宁可 `main=null` 也不给假列）
- **mapper 接口与泛型都解析不到时列名补全整片为空（T-StartupReadLockFreeze §二十六，`866c6e651`）**：新增兜底——从语句文本取 FROM/JOIN 表名反查实体再取列，只在前两条主实体链路都失败时生效，不改变既有优先级
- **大工程里带 `Example_Where_Clause` 的预览打开慢（T-StartupReadLockFreeze §14.8，`bccc3fd8e`）**：条件反推改到后台——首次打开立即出占位骨架，检索落地后自动刷新补上真实条件；不再同步等待一次动辄数秒的调用点检索（真机冷态 2.4s，超大工程 30s 级）
- **首次打开预览还要等补全上下文解析（T-StartupReadLockFreeze §十九，`bccc3fd8e`）**：表/列候选原本会把工程内所有 `@TableName` 实体解析一遍再截断（2500 表工程 6~10 秒、且无缓存）；现在按上限边解析边停、项目级缓存按 PSI 版本失效、单次解析 400ms 预算
- **大工程打开即卡死 / 预览白屏（T-StartupReadLockFreeze，39d4b2706 / 9f712eb78）**：左侧预览图标的调用点预取不再占读锁跑索引检索（改智能模式后台任务，索引期不抢锁、有预算与熔断），预览解析单次上限 800ms 超时退占位骨架；执行链的文档写不再在被调用方活动里就地升级写锁。新增 Registry 开关 `sqlvis.mbg.prefetch`（默认开，只关预取、预览照常）
- **预览换源记忆不再写坏工程文件（T-LastUsedEdt，e08280a00）**：数据源回调在后台线程写 `.idea/workspace.xml` 的 last-used 条目，与平台保存竞争后值丢引号、每次启动报 JsonDecodingException；写入统一归位 EDT
- **已写坏的工程文件会自动修好（T-WorkspaceHeal）**：升级后第一次打开工程时自动把被旧版本写坏的那条记录补回，并备份原文件；本次启动可能仍有那条报错，重启 IDE 后不再出现
- **关预览面板时刷一条平台 Keymap 告警（T-CommentShortcutKeymap，3ce4b7c54）**：预览编辑器接管行注释（`Ctrl+/` 改插 `--`）用的是 `ActionManager.replaceAction`，而平台每次注册动作都会回填 `ProxyShortcutSet`，于是 `AnAction.setShortcutSet` 对「全局动作在 KeymapManager 之外被改快捷键」打 WARN——真机日志每关一次面板刷一条。现在换入/换回前先把动作的快捷键集合置为 `CustomShortcutSet.EMPTY`（平台唯一豁免条件，经**公共** `registerCustomShortcutSet` 而非 Internal 的 `setShortcutSet`——后者会被 `verifyPlugin` 判 INTERNAL_API_USAGES），键位仍由 keymap 惰性解析，告警消失、`Ctrl+/` 行为不变。同一处修复也覆盖控制台「选择数据源」动作组的接管（两处都在换全局动作，e00e779b5）
- **实体更新的 SET 参数被一个输入框填满（T-PreviewStmtTypeScope，90e494b33）**：`update(entity, wrapper)` 预览里 SET 各列的占位符此前共用一个来源（`?`），左栏只剩一行 `#?`——填一个值（比如 1）就把 `order_no / user_id / amount / status / create_time` 全填成 1。现在每列各有来源（`patch.order_no` …），一行一列，填哪个改哪个
- **重新赋值那一行点预览，条件与消费全丢成无 WHERE 的 SELECT（T-PreviewStmtTypeScope，3731e2eed）**：`w = new LambdaQueryWrapper<>();` 这种「重新赋值」行上的预览图标挂在赋值表达式右侧的 `new` 上，此前只收该赋值表达式内部的链，后续另起语句的 `w.eq(...)` 与 `delete(w)` 全被丢掉。现在赋值锚点按**目标变量**走变量链，且重新赋值即分段——锚点在哪一段就只收那一段的条件（赋值前是声明段的 `user_id / status`，赋值后是 `order_no / user_id`），DELETE 不再串进上一段的 `status`
- **同一个 wrapper 被多处消费时，预览语句类型与正在看的语句脱钩（T-PreviewStmtTypeScope，1b3af3ec5）**：判型此前只要该变量在**任意位置**被写调用消费过就改判（`mapper.update(entity, w)` / `delete(w)` 可能写在另一条语句上），于是查询链的预览出 UPDATE/DELETE。现在判型依据按锚点位置单选：优先锚点所在语句内的消费，其次锚点之后最近的一次；「声明与消费分离」（`w = new …; service.remove(w);`）照旧判 DELETE
- **JDK 容器上的同名调用会把查询链改判成删除（T-PreviewStmtTypeScope，1b3af3ec5）**：`list.remove(wrapper)` / `map.remove(k, wrapper)` 这类调用此前按方法名就改判 DELETE；现在叠加接收者负门——接收者类型（含父链）落在 JDK 容器/常见非 DB 类型集合内即不算 SQL 消费。取负门而非「正向要求 MP CRUD 家族」是有意的：正向判定会否掉未接依赖的自有 Service 桩与自有 Component 中间层
- **预览 insert 的列名提示不再和 IDEA 自带的重复（T-PreviewInlayNativeYield，5f054e4c8）**：IDEA Ultimate 自带的「SQL 列名」inlay（`INSERT … VALUES` 一项默认开启）与预览面板的 INSERT 目标列提示做的是同一件事，同一条 `VALUES` 的每个值前面会出现两枚同名胶囊（`CUST_NO CUST_NO '1'`）。现在检测到原生那侧在位就让位，只留原生的一枚；没装 DatabaseTools、Community 版、或检测不到时本插件照旧提示。在 IDEA 设置里关掉该提示时本插件也不补回来——关掉的就是这个提示

### Changed
- **首次捕获引导不再每次启动 IDE 都弹（T-NotifyTune 券 B）**：那条「已捕获到第一条 SQL」的提示原来只是「每个 IDE 进程一次」——重启 IDE 或反复拉沙盒就会再出现，用户体感为高频。现在改成每台机器一次（持久化记忆），并且三个场景直接跳过：日志窗本来就开着、这次捕获刚把日志窗自动展开、开关被关掉。设置页「界面与操作」新增「首次捕获 SQL 时显示一次性提示」开关，默认开；「SQL 方言无法确定时显示一次性提示」也同区可见——两条一次性提示都能单独关掉

## [2026.11.12] - 2026-11-12

> 范围＝`v2026.11.11` 正式版发行包之后的全部用户可见增量，含内测 `2026.11.12-beta.1` ~ `beta.4` 四轮，以及同日撤回的旧 `2026.11.12` 正式版所覆盖的内容。本节按能力面合并叙述并取代四轮内测段与 `[Unreleased]`；逐条记录（根因、读数、反向验证）见 `docs/发行说明/`：`20261111-1102` beta.1、`20261111-1445` beta.2、`20261112-1512` beta.3、`20261112-1614` beta.4。

### Added
- **MBG Example 预览按调用点还原条件（T-MbgExamplePreview、T-PreviewOpenPerfM2 D1/D4/D5/D6/D7）**：从 mapper 方法的调用点找到 example 变量，在同一方法体里逐个解析 `and*` / `or*` 调用、读 `addCriterion` 的常量，`${criterion.condition}` 从占位符变成真实列名与操作符；`ReferencesSearch.findFirst()` 在真实大工程恒返回空（同一方法 253 处引用），改为「首个命中即止」的遍历（D1），命中落在实现声明处或方法引用上时跳过继续找真正的调用点（D6）；同一方法里先后两次查询只收与实参同一个 Example 的条件（D4），`example.or()` 另开的条件按 Criteria 分组并以 `or` 连接、内层集合不再被全局集合遮蔽（D7），一批条件混 kind 时区间条件按自己的类型渲染、不再丢第二个占位（D5）；产物骨架同时修掉三处失真：求值为空的 `${}` 写成 `{{表达式}}` 占位、foreach 两轮迭代只在「不补就拼成一个词」时补空格（`IN (?,?)` 保持紧凑）、`choose` 同组只默认启用含 `#{}` 的分支（`6fb76205` / `2d8798a9` / `6212f24e0` / `85e09cab9` / `bdc1f89ab` / `b12ccf8cc` / `875c942f8` / `ab9a8c308`）
- **预览左栏可填也可解释（T-PreviewOpenPerfM2 D9~D14、T-LabelInset、T-ParamNameTruncation）**：MBG 注入后语句占位符只剩 `__frch_criterion_N.*`，左栏按条件文本生成可填行（`staff_login LIKE 值`、`create_time between 值/结束值`），行名按首次出现顺序与条件对齐、区间分「起始值 / 结束值」；点「清除」显式回收展开项键，不再残留 `BETWEEN '11' AND ?`；条件对象容器（`oredCriteria` / `criteria.criteria`）的值框一律只读并说明去哪里填，已还原元素对象的集合不回显历史值、改为占位「已还原 N 项」；分支没走到的值框给灰字「本轮未展开」；没有调用点的删除/更新骨架统一收敛到 `singleValue`，固定为 `WHERE ( {{criterion.condition}} ? )`；标签列宽按「每行文本 + 该行内边距」取最大、长参数名标签随左栏视口宽度自适应，不再被 Swing 截成 `criteria.crit…`（`c33f9542c` / `0d52f8e1d` / `405aee737` / `1a327d5f8` / `f3e4f2fca` / `89c74c663` / `e9b140fb1` / `2096fa2f5`）
- **iBatis 两笔（T-IbatisCallPreview、T-IbatisParamClassQuote）**：`client.queryForList("User.selectAll")` 这类 `SqlMapExecutor` 调用行在跳转箭头旁新增预览图标，点开直接渲染对应 `<sqlMap>` 语句（`#name#`、动态条件、`<iterate>`、`<selectKey>`），`Alt+Shift+Q` 在调用行与方法定义行同样可用，MCP `sqlv_render_sql` 同步支持；裸 `#name#` 参数改为按 `parameterClass` 字段类型决定引号，`WHERE USER_NAME = #username#` 填纯数字不再丢引号，占位符自带 jdbcType 时仍以 jdbcType 为准（`8ad491b8` / `cb4ec1ed3` / `5a2e0419d`）
- **关于页新增本地安装包目录（T-LocalUpdateDir）**：指向一个存放插件 zip 的文件夹（内网共享盘可用），插件自动识别最高版本并可直接安装、新版 IDE 免重启生效；只认本插件的包（包内 id 匹配、不夹带其他插件、IDE 构建号不匹配拒绝安装），目录不存在 / 不可读 / 路径不合法在状态行逐条给原因；「打开」改用系统文件管理器 API 打开路径（原来走浏览器打开目录地址，失败无声），选完目录立即刷新状态行（`f0c7c30d5` / `202c5dfcb`）
- **数据源列表末尾新增「添加数据源…」（T-DsListAddSource）**：预览面板两处数据源列表（内嵌控制台的数据源下拉、「更多 → 切换数据源」）末尾可直接打开 IDE 原生新建数据源对话框，建好后自动切到新源；列表里那个名字解析失败漏出的「unknown」死项已移除，不再点了报「数据源 Unknown 不存在」（`c728c8058`）
- **OceanBase 的 EXPLAIN 计划树给出索引建议（T-OBExplainFormat）**：与 MySQL 同口径（`9219ca61`）

### Fixed
- **多字符运算符被格式化拆成两半，预览 / 复制 / 执行的 SQL 直接失真（T-SqlOperatorFidelity）**：词法器原本只合并 `!=` `<>` `<=` `>=` 四个双字符运算符，`||` 被切成两个 `|`，格式化器的「运算符两侧空格」规则再把它们拼开；预览编辑器文本同时是复制、分享、直接执行的输入源，且「格式化输出」默认开启，所以这是默认就命中的产物级失真（PG 系真库直接报 `operator does not exist`）。现在运算符按最长匹配整体分词，`||` `::` `<=>` `->` `->>` `&&` `<<` `>>` `:=` `@>` `<@` `!~` `~*` `=>` 一次修好普通 / 关键字换行 / 竖向排列三条格式化路径；`#>` `#>>` 与 `?|` `?&` 因与 iBatis `#x#` 闭合界和 `?` 占位符记账冲突保持原样（`17eabc420`）
- **执行失败不再只剩红字，落点与成因可诊断（T-ExecPsiGate F3~F6、R4~R7、13.9~13.12）**：反编译 2026.3 平台确认闸门 `shouldCreatePsi()` 问的是父目录，归因改为取文件与父目录的并集；成因随失败文案本身传递（尾部 ` [hint=XXX]`，UI 渲染前剥掉、日志与「复制错误信息」保留），不再被预热链清空或并发覆盖；目录能否建 PSI 的判定改为每次现探，改了排除或忽略设置后下一次打开立即生效；失败行给原因说明 + 蓝色「改用项目根落点重试」+ 蓝色「打开文件类型设置」，面板五处执行回调统一走同一条提示。按用户定案落点不自动改写（`.idea` 仍是默认，失败要人点），也不引导改 `.gitignore`（`a34aef25` / `43845bb7` / `cef8545e` / `c46d5907` / `23457844` / `908623ed` / `61205cf2` / `1a5ce405` / `7ab0d5335`）
- **首次打开预览不再干等（T-PreviewOpenPerfM2 M11、T-SchemaPrewarmDedupe）**：gutter 渲染时对 `select` 且 `parameterType` 以 Example 结尾的语句后台预取一次条件解析（失败记忆、单条在途两道护栏），真机首次点开 `m2=1ms`、装配 104ms，同语句再点 30ms；预热链加 60 秒去重窗口，同一张表窗口内只尝试一次、窗口外放行以保留「数据源晚连接后自愈」，不再每次打开都重扫 15 个数据源（`34488db41` / `773421955` / `20cc719dd`）
- **横幅与提示跟着本轮产物走（T-PreviewBannerLiveRefresh、T-FullTableWriteRisk、T-ForEachInert）**：XML 重渲染分支补 `updateMeta`，改完勾选横幅立即按本轮产物重算、恢复即隐藏；新增 `fullTableWriteRisk` 纯函数与 `WRITE_RISK` 横幅类别，产物变成无 WHERE 的全表删除 / 更新时顶部直接警示（判据取未回填产物，字面量与注释先挖空，参数值里出现 `where` 不污染判据）；分支没走到的 foreach 值框给「本轮未展开」灰字说明（`e9b140fb1`）
- **2026.3 上打开数据源列表刷一条插件错误（T-PreviewOpenPerfM2 D8）**：菜单更新路径的可用性判定会走 `ActionGroup.getChildren(null)` 展开原生驱动组，2026.3 把这种手写展开记为插件错误；现在可用性判定只做类可达判断，真正点击时才用带真实事件的重载取子项，日志里不再出现 `getChildren(null)` 告警（`ab9a8c308`）
- **其余同批修复**：MCP 工具页「点击前往」在 2026.3 上改用「类名候选链 → 页面 id 打开 → 都失败才提示」寻址（`3106e4c6`）；复制可执行 SQL 时产物头部加一条带计数的注释，说明哪些是待替换的 `{{…}}` 占位，分享面板一并接上（`2e553316`）；控制台 MyBatis 与 Hibernate 日志补齐静默冲刷，会话结束前的最后几条 SQL 不再等下一次执行（`48b6f04f`）

## [2026.11.11] - 2026-11-11

> 范围＝`v2026.11.10` 正式版发行包之后的全部用户可见增量（含内测 `v2026.11.11-beta.1` / `beta.2` 两轮、转正前两笔收口修复与转正后同版补入的 iBatis 全选/清除修复）：**捕获静默路径可见化**、**「整类 SQL 消失」根治**、**Mac/UOS 执行链 PSI 修复**、**预览执行写语句完成态修复**、**iBatis 勾选联动修复**。本节按能力面合并叙述并取代下方两轮内测段（它们的逐条记录含根因、提交与反向验证读数，见 `docs/发行说明/` 两篇内测说明：`20261110-1651` 捕获静默路径可见化与方言登记补齐、`20261110-1755` 语句抛异常致整类 SQL 消失的根治）。

### Added
- **内嵌预览控制台恢复 Ctrl+Enter 执行（T-EmbeddedConsoleExecRestore）**：T-SAF-04 停用原生 ▶/Ctrl+Enter 后，用户丢了 Ctrl+Enter 的执行习惯。现把 `Ctrl+Enter`（mac 兼容 `Meta+Enter`）接到面板既有的「执行 SQL」入口——读的是控制台当前文档（含手改），与原生入口同一份文本，门禁链（DML 确认 / `${}` 原文确认 / 未知参数 / 方言闸 / Schema 校验）一条不少，**不新增执行路径**；原生 ▶ 仍按审计决策停用，「停用原因 + 替代入口」写进「执行 SQL」按钮 tooltip 与执行视图头部提示
- **新增中兴 GoldenDB 方言（第 15 方言，文档级，未经真机引擎验证，MySQL 协议实例驱动级对照通过（非 GoldenDB 引擎验证）；T-GoldenDbDialect 券 A，7c5788fb / 7630fd0a / e2051bca）**：渲染形态依据《GoldenDB 开发支持 V6.1.03.10》p66/p73/p320——分页 `LIMIT [offset,] count`（0 起算）、反引号标识符、upsert `ON DUPLICATE KEY UPDATE`、`DELETE ... LIMIT` 文法级支持（p274/p276）；保留字词表按 PDF p351-355 三表并集落 384 词（含 `storagedb`/`chgdiskey`/`gdb_nolock` 等 GoldenDB 自有词与 `rownum`/`varchar2` 等 Oracle 兼容词，与 MySQL 词表差 147 词）。连接面已接全：`jdbc:goldendb://`（含 loadbalance 形态）URL→方言、列表角标显示 `GoldenDB`、MCP 识别（含中文名「金篆」归一）、执行目标路由。能力矩阵如实显示：EXPLAIN 行 false（PDF 有专章但输出格式未逐字取证，不登记模板）、UPSERT true、DELETE LIMIT true
- **增强捕获支持 GoldenDB 驱动（T-GoldenDbDialect 券 B，acc522cf / bb987110）**：`gdb_mysql-connector-java-oracle-5.1.46.99.jar` 按 jar 真实字节登记三面——连接面 `com.goldendb.jdbc.NonRegisteringDriver`（`Driver` 自身不声明 `connect`，只登记 `Driver` 会零命中）+ `Driver`、语句面 `StatementImpl` / `PreparedStatement` / `ServerPreparedStatement` / `CallableStatement`、prepare 面 `ConnectionImpl`（四个语句类均通过「织入 → 隔离 loader 定义 → JVM 校验」字节层用例）；日志来源定位的框架帧跳过前缀同步补 `com.goldendb.`，来源位置不再指进驱动内部
- **捕获状态栏新增「追赶中：落后 N 条」（T-SqlListCatchup 券 D，5bdefafc / d0c0c005 / 4766081c / 9a72c5e9）**：高并发抓取期间状态栏实时显示缓冲区尚未呈现的变更数，追平自动消失；归零防抖一拍，不闪烁。同批接入面板刷新逐拍耗时探针（环形 1024 样本，p50/p90/max 分布，空转开销约 0.2µs），后续性能调参有读数可依
- **高并发抓取期 SQL 列表刷新卡顿大幅收敛（T-SqlListCatchup 券 E，9d760fa0 / c1764eaa / 4703ed64）**：拆拍探针定位真凶不在计数（增量计数仅 0.6~1.4ms）而在**贴底滚动触发 Swing 列表整表布局重扫**——每拍 27~31ms 重算全部行高，风暴期与刷新节流叠加把 EDT 占满、连带饿停控制台输出。现给列表渲染器加条目级 preferred size 缓存（按行身份键控、宽/模式/字体变化才作废），刷新单拍从实测 102~232ms 降到 7~9ms；同时「去重关闭 + 缓冲区恒满」场景下被挤出条目的 ⨉N 计数核销改为确定性增量（不再每拍全量回退），等价性由恒满异键风暴序列与全量重算逐键对账钉住

- **状态栏新增「门禁陈旧 N」确诊读数（T-NestGateObserve，8e85d397）**：增强捕获的嵌套门禁靠「深度最终归零」识别嵌套，磐维 A 模式驱动下会出现深度泄漏（某帧出口未配平），此后该线程每条语句都被当成外层静默抑制，而既有的「门禁抑制」计数对这种形态恒为 0。状态栏新增「门禁陈旧 N」，debug 档另在宿主 stderr 打一次陈旧链摘要与调用栈（只一次、不含 SQL 原文），心跳带出 `nestStale` / `nestMaxDepth` 供现场判读


### Fixed
- **iBatis 链「全选 / 清除」按钮不生效（T-IbatisSelectAll，e1cf3872）**：点「全选」后动态条件复选框全部勾上但 SQL 预览不重渲染，「清除」同样无反应（单框切换正常）。根因是两条批量路径只枚举 Wrapper 与 MyBatis XML 两份条件视图清单，iBatis 条件行持有在 `PreviewResult.ibatisParamModel`，两条路径都枚举不到 ⇒ 勾选态只改了 UI、`enabledIds` / `paramValues` 一处未动。现在两条路径一并枚举 iBatis 条件行：全选落齐 `enabledIds` 并实时重渲染；清除同时清参数值与可见字段文本（iterate 值同语义清空），勾选态保留。这也收掉了 v2026.11.10 发行说明登记的已知问题「selectByCondition 勾选联动」。定向：`SqlPreviewPanelDynamicBatchTest` +2（全选重渲染 / 清除清值），反向摘除 iBatis 行枚举转红、恢复 23/0 复绿
- **更新被平台拒绝时日志给出确定原因，不再只说「平台没给原因」（T-HotSwapUnloadSafety）**：旧版探测入口（`allowLoadUnloadWithoutRestart` / `checkCanUnloadWithoutRestart`）只返回真假，插件在拒绝时统一写一句「platform gave no reason」，而平台其实在同一份 `idea.log` 上一行就点名了确切项。现在按「非动态 EP 事实表」补位，日志直接写出「本插件扩展了 `com.intellij.sql.dialect`，平台自 baseline 253 起才把它标为动态，当前 243」并说明后果是重启生效。同时确认一条**平台边界**（已写进已知边界）：243（2024.3.x）上 `com.intellij.sql.dialect` 是非动态 EP，扩展它的插件不可被动态卸载，因此**更新只能重启生效**；253 / 262 / 263 上该 EP 已是 `dynamic="true"`，免重启热替换可用
- **安全审计 run-1 修复批次（T-SecurityAuditFixes，三车道 19 项 src/main 修复 + 构建防线 2 项；21 条线索转 confirmed，见 `docs/安全审计/2026-11-06/`）**，各项一句：
  - **agent 通道双向令牌认证（T-SAF-02，0495ade42）**：每通道生成 128bit 随机令牌随 agentArgs 下发、HELLO 回带，IDE 三处会话提交点恒量时间验令牌，无令牌/错令牌的本地连接在提交会话前被拒（协议 break：旧 agent + 新插件被拒，已登记）
  - **sqlv_explain 数据库层只读强制（T-SAF-03，4da7b48a4）**：建连后立即 `setReadOnly(true)`，入口缺失或设置失败抛 `MCP_READ_ONLY_UNENFORCED` 拒绝执行（fail-closed），SELECT 调用的副作用函数不再以可写连接跑
  - **内嵌预览面板禁用原生执行入口（T-SAF-04，10e26eeba）**：移除 `CLIENT_KEY`/`EDITOR` 注入，原生 ▶/Ctrl+Enter 在内嵌面板不可用，执行只留插件按钮全门禁链（DML 确认/无界写入/方言门）
  - **更新包身份门改真 XML 解析（T-SAF-05，addc3f3de）**：`checkDescriptorXml` 弃用正则提取、改 `SecureXml.parse`，注释内假 id 不再生效，非良构描述符直接拒绝
  - **更新 zip 条目名插件侧校验（T-SAF-06，98eff6fa8）**：`UpdateZipGuard.check` 前置拒绝 `..` 段/绝对盘符/ADS 冒号/Windows 保留设备名/段尾点空格，不再依赖平台解压器兜底
  - **sqlv_history_search 输出脱敏（T-SAF-07，79efe38f7）**：`formatResult` 按 `mcpMaskEnabled` 对 `sqlPreview` 过 `DisplayMasker.maskDisplay`，与 render-logs 同口径（共享骨架统一出口脱敏登记 followup）
  - **设置值级校验双路径接入（T-SAF-08，586d5d40）**：新增 `SettingsValueValidator`（标识符白名单/单字面量/mock condition 长度+危险片段），导入整体拒绝逐字段报告，项目级 `.idea` XML 读取路径同规——共享设置文件不能再翻转渲染语句语义
  - **共享 HtmlEscape 收敛转义（T-SAF-09+10，d3e7ebd1b）**：六处逐点 escapeHtml 变体收敛到 `util/HtmlEscape.kt`，补齐 HTML 报告导出的 tableName/dialect/来源名与三处 Swing 汇聚（回滚对话框快照行/预览元信息链/错误 tooltip），无需 HTML 的标签加 `html.disable`
  - **MCP 守卫 INTO 检查递归化（T-SAF-11，14c4574a0）**：`hasIntoClause` 遍历 WithItem/派生表/JOIN/SetOperationList + 括号上下文 INTO 词法兜底，CTE 内 `SELECT INTO` 建表被拒（量词形态判定修正随 78f41eea4）
  - **兜底桶错配防护（T-SAF-12，4707e1d87）**：多来源信号下无 token 行延迟配对（`needsThreadContext` 挂起 + 诊断计数），不再把一条语句的 SQL 与另一来源的参数还原到一起；单流行为不变
  - **自动保存符号链接遏制（T-SAF-13，d4a31a032）**：主条目写入路径对齐修订路径——打开前 NOFOLLOW 属性审查 + `NOFOLLOW_LINKS` 打开，植入链接拒写并跳过本批（不丢其他条目）
  - **构建防线：wrapper 校验和 + verifier pin 精确匹配（T-SAF-15/16，965a15168）**：`gradle-wrapper.properties` 加官方 9.7.0-bin.zip `distributionSha256Sum`（2026-11-06 实取）；verifier-cli 三解析点改 pin 精确匹配 + 缺失即失败，守卫测试反转为「选中版本==pin」
  - **MCP 文本工具输入上限（T-SAF-17，b0c7bf701）**：四个文本分析工具入口 20000 字符上限（对齐 `DEFAULT_LOG_MAX_PARSE_LENGTH`），超限 `INVALID_ARGUMENT` 结构化拒绝
  - **Parameters 文本截断（T-SAF-20，9cf2425cd）**：解析分支 3/4 参数文本与 iBatis 参数/类型行统一 `take(maxParseLength)`，超长逗号密集行不再驱动二次复杂度正则冻结解析线程
  - **行尾 ms 正则重锚定（T-SAF-21，fbdd4f997）**：`TRAILING_MS_REGEX` 改 lookbehind + trim 尾预检 + 128 字符行尾窗口，空白炸弹行 O(1) 拒绝
  - **解析桶静默老化淘汰（T-SAF-22，9069bad33）**：`evictIdle` 第二规则——非空闲但静默 >60s 的桶先 forceClose 再淘汰，`ibatisPending` 挂起态同判据老化，保留内存不再随未闭合语句无界增长
  - **历史读取器读侧上限（T-SAF-23，6f778d74c）**：单行 1MB 折叠占位注释 + 单文件 100MB 闸（对齐写侧滚动阈值），三个读取器统一，植入超大历史文件不再无界缓冲
  - **历史搜索正则三道闸（T-SAF-24，f49190dde）**：模式长度 256 / 复杂度初筛（量化分组套无界量词、双重量词）/ 求值预算（单条目 50ms、整查 2s 结构化失败），代理正则不再可能无限期卡住 IDE 分派线程
  - **动态表名正则预算（T-SAF-25，99ac9a88f）**：新增 `BoundedRegex`（字符读预算 200k 超限视为无匹配）+ 编译缓存改并发有界（封顶 256），病态导入规则不再挂住预览渲染
  - **SQL 反解析深度守卫（T-SAF-18，6c6fb091a）**：`SqlReverseParser` 递归下降两环（括号/FROM 子查询）加 depth 局部贯穿守卫（上限 256），超限抛 `SqlReverseException` 结构化拒绝——深度嵌套 SQL 经 `sqlv_reverse_sql` 不再炸穿栈（合并验证修正 e8d2a635d：FROM 用例定案 500 层口径）
  - **OGNL Err 契约封闭（T-SAF-19，dcf869d17）**：超长整数面值改 `toLongOrNull` 入 Err 通道、parse/evaluate 外层 Throwable 收敛 `ParseResult.Err`/`EvalResult.Err`、递归下降深度上限 512——mapper `<bind>`/`<if test>` 的病态表达式不再外抛炸穿 mapper-check 与 UI 预览（BannedApiScan 豁免登记 1→3，catch Throwable 是契约本体）
  - **依赖解析可信根 + 严格校验（T-SAF-14，b51f664af）**：`settings.gradle.kts` mavenCentral 置前（阿里云镜像降为可用性后备）+ `gradle/verification-metadata.xml`（356 组件 sha256，write-verification-metadata 26 分钟实跑生成）——镜像字节偏差即构建失败关闭；分发到 testShards/runIde 等更广任务时若出现未登记构件，按 gradle 提示扩清单
- **IDE 里编译报「依赖校验失败」修复（T-DepVerifySources）**：T-SAF-14 的严格校验清单由 CLI 构建生成，只含那次解析过的构件；IDE 的 Gradle 导入/脚本模型会额外解析三类清单外构件——`-sources.jar` / `-javadoc.jar`（挂源码）、平台 distro 的 POM（`ideaIU:<本机 IDE 版本>`）、Gradle 发行版自身的附属物（`gradle:gradle` 的源码包、`org.apache.groovy` 的变体元数据），于是 `./gradlew` 全绿而 IDE 一同步就红。现按 `trusted-artifacts` 放行这三类：辅助构件按文件模式（`.*-sources\.jar` / `.*-javadoc\.jar`）、平台 POM 按 group（`com.jetbrains.intellij.idea` + `.*\.pom`）、Gradle 发行版整组（`gradle` / `org.apache.groovy` / `org.codehaus.groovy`，发行版本身已由 `distributionSha256Sum` 钉死）。二进制第三方构件（jar/pom/metadata）的严格校验一字未放松（同一探针里 `commons-math3` 等二进制仍照旧失败，反证严格性完好）
- **高并发抓取结束后，最后几条 SQL 可能要等下一次执行才上屏（T-SqlListCatchup 券 B2，47f762ef）**：风暴末尾不足一批（20 条）且落在通知节流窗内的变更，旧机制下不会再有任何触发点——缓冲区里有了、面板却不知道，追赶徽章也跟着滞留。现由面板诊断拍（2s）发现悬挂并补发通知，最迟 2 秒上屏
- **去重开启时同一次执行出现两行：增强捕获一行 + 一行无耗时无角标的控制台行（T-SqlListCatchup 券 F1，f7c20f7b）**：跨通道折叠窗只有 5 秒且按墙钟惰性清除——控制台副本经平台冲刷延迟 >5s 才到时，agent 行的折叠键已被提前摘掉，两行并存。现折叠索引取消时间清除（键域仍随队列生命周期封顶），越窗到达的同源控制台行按 60s 兜底窗折回 agent 行（保耗时/角标全的字段、不计 ⨉N）；接管沿 grace 截断语义有守卫用例钉住不回破
- **增强捕获的事件在高峰期被静默丢弃，用户无感知（T-SqlListCatchup 券 F2，bb5652ed / 2521991a）**：agent 侧事件队列容量 2048、满即丢且丢弃数不上报——高峰期大量语句信号无声消失。现丢弃数随心跳上报、状态栏增强段显示「已丢弃 N 条」（>0 才挂）；队列满时同语句模板聚合为最新一条并累加计数（协议向后兼容：聚合键仅 >1 时写出，旧版 IDE 忽略、新版读旧事件按 1 计），异模板才逐出最旧——信号降精度不丢失，发送侧保持非阻塞不碰宿主应用
- **控制台清屏后 SQL 捕获静默数分钟（T-SqlListCatchup 券 G2，cc2d3606）**：平台的控制台清屏是同一文档实例原地删除——偏移从头重计，而重放守卫的水位还停在旧文档长度：清屏后的流式新行被持续误判为「重放」丢弃，直到新文档长度追平旧水位才恢复（控制台越大的工程静默越久）。现守卫先核对文档总长度，发现被缩小即核销陈旧水位按重置处理（长度不可得回退旧行为），四态判据设计不动
- **Hikari 等 连接池代理被提示「未登记 JDBC 实现」（T-SqlListCatchup 券 G1，886a0d33）**：池包装类是代理层不是驱动，被兜底扫描当漏登记驱动曝光（Hikari 几乎人人用，提示常驻）。现按六前缀表（Hikari/c3p0/DBCP 1.x+2.x/Tomcat-JDBC/Druid）从曝光排除；捕获路径本就把包装语句解到内层真驱动语句登记（T-OracleWrapperRegistry 先例），织入面零变化
- **高并发期捕获事件的投递速率被钉死在 ~64 条/秒（T-SqlListCatchup 券 H，0d50931d）**：agent 排水循环每轮最多排 64 条事件，随后读一次入站帧（带 1 秒超时的阻塞读）——而 agent→IDE 方向平时没有入站流量，等于每排 64 条干等 1 秒：风暴期队列持续灌满溢出丢弃，静默后尾巴按 64 条/秒慢慢排（表现为「已收事件一直在涨」）。现 burst 达上限时先 `available()` 探测入站数据，无数据零等待继续排水，队列排空才回长超时读——排水 512 条从 726ms 降到 31ms（≈23 倍），心跳节拍、CONFIG 看门狗、协议字节面三条语义有守卫用例钉住
- **流量尖峰时被挤出的事件不再丢失「执行了多少次」（T-SqlListCatchup 券 I，27ec0173）**：事件队列（2048）满且没有同模板可合并时，此前直接逐出最旧事件并计入丢弃——被逐那条的「执行了 N 次」事实整体消失。现逐出时把模板与次数记入溢出账本（512 个模板封顶，内存 <1MB），发送线程排空队列后把账本转成聚合事件补发（协议不变，复用既有聚合计数字段）；真丢失收窄为「账本也满时的超限部分」，实测 520 种模板灌爆场景真丢失从 586 条降到 74 条。采集线程侧仍只做无锁计数，绝不阻塞宿主应用
- **预览执行 INSERT/UPDATE/DELETE 成功却被报「等待结果超时」（T-PreviewDmlResult，67a574ab）**：数据库控制台对写语句**不建结果页签**，影响行数（`1 row affected in 60 ms`）只写进 Output 视图；插件原来的完成态判据只读 `historyViewer` 文档（真机实证该文档里只有 `Connected` 与 SQL 回显），于是 40 拍窗口到期后 `completed=false`，成功被归成「已提交执行，但等待结果超时」，用户面板里只剩原生 Output。现在按 DML/DDL 首关键字识别「结构上没有结果页签」的语句：提交后 8s、连接已就绪即给中性提示「已提交执行（更新/DDL 语句不产生结果页签），影响行数与耗时见下方控制台 Output」——措辞刻意不宣称「完成」，长事务仍在跑时不误导；40 拍判定侧同步不再把这类语句落超时归因。定向：`PreviewWriteStatementTest` 5 例（含反向验证：移除 `INSERT` 判据后 2 例转红）
- **「同一线程后续整类 SQL 突然不再上屏」现在有了确诊读数（T-NestGateObserve，8e85d397）**：增强捕获的嵌套门禁靠「深度最终归零」识别嵌套，磐维 A 模式驱动下会出现深度泄漏（某帧出口未配平），此后该线程每条语句都被当成外层静默抑制，而既有的「门禁抑制」计数对这种形态恒为 0。状态栏新增「门禁陈旧 N」（链龄超过阈值仍有新帧进入即计），debug 档另在宿主 stderr 打一次陈旧链摘要与调用栈（只一次、不含 SQL 原文），心跳带出 `nestStale` / `nestMaxDepth` 供现场判读。需要规避仍可用 `-Dsqlvis.agent.nestGate=false`
- **「一条语句抛异常之后，该线程的 SQL 整类消失」已根治（T-NestGateFix，0fc3836c）**：根因在增强捕获的语句织入——原实现只在方法体里**显式出现**的返回点前插出口回调；语句执行抛异常、而异常是从被调方法逃逸时（方法体自身没有 try/catch），这条路径根本没有出口点：嵌套门禁的入口计数了、出口没执行，线程深度永久 +1，此后该线程每条语句都被当成外层静默抑制（现场形态正是「前几条正常，之后整类不上屏」，而门禁抑制计数恒为 0）。现在 timed 语句面（execute/executeQuery/executeUpdate/executeLargeUpdate/批处理）的方法体统一包一层 catch-all 出口：异常也走一次出口回调（因此失败语句本身会产一条带 errorText 的事件）再原样重抛，链深度立即归零。磐维 A 模式真机验证：失败 DROP 之后 INSERT/SELECT 照常产出，`nestStale` 0、`nestMaxDepth` 回到 1；金仓/达梦/PostgreSQL/磐维 V1·V2 等厂商类的织入产物全部通过 JVM 校验（无 VerifyError）

- **抓不到某类 SQL 时不再「零信息」（T-PanweiInsertCapture，e2b0b581）**：用户报障「磐维库上 SQL 日志只出 SELECT、INSERT 一条不见」，现场排查暴露的是四条**完全没有读数**的静默丢弃路径——现在它们都在 SQL 日志页签底部状态栏可见：①增强捕获接管期间被让位丢弃的**可解析 SQL 行**（此前控制台明明有、面板就是没有，两条通道都不留痕）；②agent 出口组装异常被自吞的次数；③嵌套门禁抑制的外层帧数；④登记盲区按 PS 实现类点名（并与盲区总次数配对显示）。配合既有的「已收事件 N / 未登记 JDBC 实现」，现场可以一眼分出「没产事件」「产了被丢」「让位吃了」三种形态
- **两种真实存在的日志形态此前整条丢失（e2b0b581）**：MyBatis 的 `statementType="STATEMENT"` 走 `SimpleStatementHandler`，只打 `==>  Executing: <sql>`（无 `Preparing:`、无 `Parameters:`），旧解析器接不住；iBatis 2.x 的普通 `Statement`（`createStatement()`）打的是 `{stmt-N} Statement: <sql>`，标记前缀与关键字都与 PreparedStatement 那档不同，旧解析器当噪声丢掉。两者现在都能产出条目（后者来源标记为 IBATIS）。严格前缀模式（关掉「启用混合前缀」）仍按原契约只认用户配置的前缀，未识别的 SQL 形态行会计入解析诊断增量
- **iBatis 批处理不再无声消失（e2b0b581）**：iBatis 2.x 的 `BaseLogProxy` 只记录 execute/executeUpdate/executeQuery，批处理（`executeBatch`）在框架层**一行日志都不产生**，控制台通道结构性看不到。现在「已识别到 iBatis 形态且增强捕获未开启」时，状态栏给出具名提示（开启增强捕获后由 agent 的批处理形态兜住）
- **三方数据库增强捕获的同类登记缺口（e2b0b581，横向审计）**：按真实驱动 jar 逐个 javap 核对后补齐——pg 家族 `PgCallableStatement`（7 个包名，函数模式 `executeUpdate` 走 `executeWithFlags` 分支会漏采）、MySQL 5.1 `CallableStatement`、华为两族兼容模式 `MPreparedStatement`（`addBatch(String)` 覆盖父类不回调，批文本漏记）、海量/社区 openGauss 的读写分离包装语句与其连接类（读写分离模式下整条连接的语句进不了登记表）、SQLite 四参 `prepareStatement` 重载实现类、华为两族 connect 面驱动类
- **Mac / UOS 上点「执行 SQL」恒报「创建临时 SQL 文件失败：findPsi」（T-ExecPsiGate，87226496）**：执行用的临时 SQL 文件，其 PSI 语言由插件写的**文件级方言映射**决定。映射落到本机建不出 SQL PSI 的方言时（自注册方言的 parser definition 未生效、平台缺该方言、或历史版本留在 `workspace.xml` 里的坏映射），平台拿不到 PSI——非方言语言直接在方言替换器里抛 `ClassCastException`，方言类语言则让 `findFile` 返回 null；而 exec 链过去对映射失败**既没有闸门也没有日志**，用户只能看到笼统的 findPsi 报错。预览侧一直有「可建 PSI 门」（目标语言建不出 PSI 就跳过映射），exec 侧缺这一道，所以同一台机器预览正常、点执行必死。现在两条链共用同一道闸门：不建 PSI 就不写映射并清掉历史映射（退回平台默认），`findFile` 仍失败时再清映射重建一次，再失败则**显式钉住一个能建 PSI 的方言**（清映射只会把继承来的方言请回来）；临时文件的 VFS 条目若已失效（同步盘 / 网络盘 / 外部替换的典型形态，平台对这种失效只返回 null），先重新定位取新条目再建 PSI；若某个 IDE 上 `.idea` 目录里的 `.sql` 根本建不出 PSI（**2026.3 起平台新增 `shouldCreatePsi` 闸门：父目录不在内容模型里、或被 excluded，就直接不建 PSI**，同文件放项目外则正常），**优先引导用户修配置**（红字说明原因 + 蓝字直达对应设置页），另给一颗「改用项目根落点重试」——用户点了才把临时文件写到项目根 `.sql-visualizer/`（自带 `.gitignore`，不污染工作树）并记住该选择；预览侧因为是降级而不是阻断，自动改写的同时给一条**只出现一次**的告知（含去修配置的蓝字入口），既不静默也不打断；失败文案改带 vf 有效性、文件类型、映射语言、继承方言、平台实际选中的 PSI 语言、这几者各自能否建 PSI、IDE Build 号与绝对路径，映射没落地也一定有日志；若最终仍失败，红字后面会给**蓝色可点入口**并按原因细分——文件类型忽略规则未改就直通「设置 → 编辑器 → 文件类型」，被 `.gitignore` 忽略就直通那个文件，方言问题就直通 SQL 方言设置

### Changed
- **「门禁陈旧」读数的判据收口（70048a12）**：原判据是「链龄超 5s 仍进入即计一次」，会把「一条跑几十秒的语句内部再执行语句」这类**合法嵌套**误报成泄漏。现改为「链龄超 **30s** **且**同一链连续 **3** 次超阈值进入才计，同一链只计一次」——合法长语句内部的嵌套是个位数且随后闭合（depth 归零即清零），真泄漏的链一直不闭合、每条语句都以嵌套进入出现，连续次数持续累积。两个门槛可经 `sqlvis.agent.nestStaleMs` / `sqlvis.agent.nestStaleStreak` 覆盖；不改任何抑制语义。定向：`NestGateTest` 含新增「长事务合法嵌套不误报」与「连续三次只计一次、同链不重复计」两例
- **心跳新增 `assembleFailures` / `nestSuppressed` / `unresolved` / `blind` 四个诊断键（e2b0b581）**：键序固定、无空格；旧版 IDE 宽容扫描零影响。与 Fixed 首条的四段状态栏读数同源，是它们的传输面

## [2026.11.10] - 2026-11-10

> 范围＝v2026.11.8 正式版发行包之后的全部用户可见增量（含内测 `v2026.11.9-beta.1` 与 `v2026.11.10-beta.1` ~ `beta.3` 四轮）：**iBatis 2.x 全面支持与交互补全**、**中兴 GoldenDB 第 15 方言**、**SQL 列表追赶与风暴期刷新优化**，以及两轮真机反馈驱动的 iBatis 缺陷修复。本节按能力面合并叙述并取代下方四轮内测段（它们的逐条记录含根因、提交与反向验证读数，见 `docs/发行说明/` 四篇内测说明：`20261109-1705` iBatis2 与 GoldenDB 与列表提速、`20261110-0300` iBatis 交互补全、`20261110-0930` 预览四项修复、`20261110-1140` 双向跳转与图标归位）。

### Added
- **iBatis 2.x 全面支持，含两条编辑期能力（T-Ibatis2Support + T-Ibatis2Gap，29a4a4be / e744b9d6 / 92c515ec / 367561f3 等）**：`<sqlMap>` 的语句预览（`#p#` 四态占位、14 个 `<isXxx>`、`<dynamic prepend>`、`<iterate>`、`<sql>/<include>`、`<selectKey>`，以官方 2.3.4.726 引擎做 20 形态逐字节黄金对照）、注入着色与折叠、关键字补全、DTD 随包内置（离线可用，包增约 9 KiB）、SQL 列表独立 `IBATIS` 来源。①**双向跳转**：XML 内部 id 引用（`include refid` / `resultMap` / `parameterMap` / `extends`）与「Java DAO ↔ XML 语句」双向软引用，Ctrl+B 与 Ctrl+Click 两个方向都通；让位门与 MyBatisCodeHelperPro **解耦**（竞品无 iBatis 能力，竞品在位时箭头照常显示）。②**预览参数可交互**：动态条件按行勾选、值可填、`<iterate>` 值列表，SQL 随填值变化；`parameterMap` 语句显示真实参数名（按位对齐，未消费声明单独透出）；降级改为结构化可见并分档（信息级 ℹ 与失败 ⚠ 分开）
- **新增中兴 GoldenDB 方言（第 15 方言，T-GoldenDbDialect，7c5788fb / acc522cf）**：渲染形态依据《GoldenDB 开发支持 V6.1.03.10》——分页 `LIMIT [offset,] count`、反引号标识符、upsert `ON DUPLICATE KEY UPDATE`、`DELETE ... LIMIT`；保留字词表按官方 PDF 三表并集落 384 词。连接面接全（`jdbc:goldendb://` URL→方言、列表角标、MCP 归一、执行路由）；增强捕获按 jar 真实字节登记连接/语句/prepare 三面 + `com.goldendb.` 框架帧前缀。能力矩阵如实标注：**EXPLAIN 行 false（PDF 有专章但输出格式未逐字取证）**，UPSERT 与 DELETE LIMIT 为 true

### Fixed
- **iBatis 两轮真机反馈共六项（v2026.11.10-beta.2 / beta.3 段有逐条根因）**：`<selectKey>` 子语句不展示、占位符被格式化拆散、勾选填值后重渲染失败被静默吞掉、信息性说明混进红色失败行、DAO 调用行与方法定义行各多一枚点开没有 SQL 的预览图标、`#x:jdbcType#` 填值不带引号、XML 语句 `id` 上 Ctrl+Click 报「Cannot find declaration」（XML 侧从未接 GTD 管线）
- **iBatis 文件点预览图标打开很慢（T-Ibatis2Support 券 0，04522885）**：慢在预览前的源语言判定——它拿 FROM 根标识符反查实体类，iBatis 语句必然落到全项目类短名的有界扫描（单次约 1 秒）。现两条 XML 预览链的同步判定只做直查 + 只读别名缓存，不再启动全项目扫描；影响面大于 iBatis 用户
- **PostgreSQL 等库执行预览 SQL 只提交 `TIMESTAMP` 一个词报 42601（T-DateLiteralBackfill R10，用户真机）**：折行后光标落在以 `TIMESTAMP` 开头的片段上，DBN 按光标所在语句提交；现**单语句预览整批提交**，绕开光标与选区变量
- **高并发抓取链路的四类静默故障与三处误报**：控制台清屏后捕获静默数分钟（重放守卫水位未随清屏重置）、高峰期事件被静默丢弃（丢弃数上报 + 同模板聚合）、投递速率被钉死在约 64 条/秒（排水免超时税，512 条 726ms→31ms）、风暴末尾最后几条要等下次执行才上屏（悬挂补刷）；Hikari 等连接池代理与 Oracle 驱动的连接继承链被误报「未登记 JDBC 实现」
- **运行期占位回填两处错位（T-RuntimeSlotOptionalFill，用户沙盒验收）**：三元占位注释里的 Java 问号被当成 JDBC 占位符；可选 if 片段填值重复或被拒（改为整段一个 slot）

### Changed
- **SQL 列表风暴期刷新成本大幅下降（T-SqlListCatchup 券 A/B/E 等）**：刷新加 150ms 时间窗下限；⨉N 与同模板计数从每拍全量重算改增量维护（六类兜底点自动回退全量）；列表渲染器加条目级尺寸缓存，消除贴底滚动触发的整表布局重扫——刷新单拍从实测 102~232ms 降到 7~9ms；状态栏新增「追赶中：落后 N 条」

### Internal
- 依赖本地容器的测试用例改走外指通道（T-DockerGateOffload）；GoldenDB 驱动长效注入测试 classpath；iBatis 2.x 渲染保真以官方引擎做黄金对照（20 种形态不连库直取真值逐字节比对）

## [2026.11.8] - 2026-11-07

> 范围＝v2026.11.7 正式版发行包之后的全部用户可见增量（含内测 `v2026.11.8-beta.1` 一条）：日期族参数改 ANSI 类型字面量、IDE 2026.3 换源退化修复。两条都在 `Fixed`。

### Fixed
- **IDE 2026.3 上换源弹窗又只剩当前一个源、点选静默跑到旧库（T-ConsoleBind263，bd4eff85）**：2026.3 移除了 `DataSourcePerFileMappingsImpl.setMapping(VirtualFile, LocalDataSource)`，插件清平台「文件 → 数据源」绑定的那一步恒抛 `NoSuchMethodException`——绑定清不掉，平台的 forced 关联就把可选数据源短路成单条，于是「切换数据源」只列出当前源，工具栏挑 `mpj_demo@localhost` 却在原来钉住的 Oracle 源上建会话（用户看到的「点了没反应」和「跑错库」是同一个根因的两张脸）。现在写入口按能力族探测（2026.3 的 `setMappingWithWriteAction` → 旧重载 → `setMapping(VirtualFile,String)` → 静态只写入口），每次写完都用平台接口回读核对；2026.3 的写动作入口是异步协程（字节码实证），由同步写兜底并在日志里给出实际生效的策略名。日志分型改为 `setMapping FAILED strategy=… reason=…` / `setMapping UNAVAILABLE …`，首次换源打一行平台契约读数，2026.3 再收走入口时一眼可见。同时补一道防护：**显式选了数据源但可选集合里没有它时直接阻断并说明原因**（不再静默用另一个源执行），平台绑定改不动时面板就地提示实际目标与请求目标。

- **日期时间参数回填改用 ANSI 类型字面量，Oracle 预览执行不再报 ORA-01843 / ORA-01861（T-DateLiteralBackfill）**：捕获到的 `LocalDateTime` 值按 `toString()` 是 ISO `T` 形态（`2026-11-07T13:20:14.417`），预览参数行此前只把它包成单引号串，Oracle 对 TIMESTAMP 列的隐式转换按 `NLS_TIMESTAMP_FORMAT` 解析，`T` 分隔符不被接受 → 执行报 ORA-01843；把 `T` 换成空格同样不够（`'2024-01-01 10:00:00.0'` 在 Oracle 11g/23 实测 ORA-01861）。现在日期族参数统一由 `SqlDateLiteral` 产出 ANSI 类型字面量——纯日期 `DATE '…'`、时间戳 `TIMESTAMP '…'`（ISO `T` 归一为空格、缺秒补 `:00`），覆盖面板参数行、复制可执行 SQL、导出/分享、增强捕获列表与 MP/批量/JPA/XML 模型链。形态不匹配或类型未知时仍回落原引号渲染，不会产生非法字面量。SQL Server / SQLite 因 T-SQL 与 SQLite 不支持 ANSI 类型字面量，按方言门禁维持引号形态（SQL Server 的 ISO 8601 引号串本来就能隐式转换）。R3 当时挂起的面板参数行路径（决策点 D1）由此定案为同步 ANSI 化。

## [2026.11.7] - 2026-11-07

> 范围＝v2026.11.4 发行包之后的全部用户可见增量。本段由四个内测版（11.6-beta.1 / beta.2、11.7-beta.1 / beta.2）按能力面合并去重：自研框架页面 HQL 识别、Mapper 原生快捷键、空 Wrapper 与 JPA 预览锚点、磐维 PanWeiDB 方言与增强捕获、运行期 SQL 可填值五块新能力；跨通道去重、iBatis 参数、2026.3 热替换、运行期占位回填等修复；以及方言矩阵与 CI 的内部项。

### Added
- **运行期拼接的 SQL 现在可以自己填值，填完就是可执行 SQL（T-RuntimeSlotFill，745cfe3c / 15de3ede / 36dc8da3）**：上一版把运行期片段收口成 `/* 运行时值: … */` 注释占位（括号与引号不再被吃掉），但用户没法把它变成能跑的语句。现在参数区为**每个占位建一行**，按语义给不同控件——单值（可选字符串/数字/布尔/NULL 类型）、循环（填一组值，按你代码里的模板展开成 `(id='1' or id='2' or id='3' )`）、三元（选真/假分支）、可选片段（勾「包含这段」）。填值后**预览 / 复制可执行 SQL / 导出回放脚本 / 直接执行四条链路取的是同一份文本**，不再出现「预览填了、复制出来还是注释」；值按字面量渲染（`O'Brien` → `'O''Brien'`），循环/命名参数/`?` 混用时用一次扫描 + 区间记账，避免值里的 `:nm` 被二次当参数。**留空即原样**（与上一版逐字节一致），所以不填不影响任何既有行为。顺带修掉一个旧缺陷：**被括号包住的三元此前不被识别为三元**，整段会退化成普通运行时值——`listByTernaryBranch` 那种 `(status == null ? "" : " AND status = " + status)` 写法以前拿不到「两支」信息
- **开发者模式：设置页构建号连点 7 次露出「检测更新（开发版）」，读预览清单（T-DevUpdateChannel，cda8f3e5）**：正式「检查更新」仍读 `update/update.json`，开发版按钮读同目录的 `update/preview.update.json`（状态行标「（开发版通道）」，按钮 tooltip 写实际读取的 URL；`-Dmpvs.update.previewManifestUrl` 可换源，换源到本地 server 时预览地址同源改名，只需多一条路由）。解锁只在本会话内存里（不写配置、不弹窗，只改构建号 tooltip），`-Dmpvs.update.devMode=true` 可直通（启动时读一次，需重启生效）；语言切换重建面板后按钮仍在（可见性按解锁态重算，不是在解锁那一刻一次性点亮）
- **MP 写族「空 Wrapper」调用有预览图标与可执行 SQL（T-WriteFamily，6fbc763b）**：`mapper.delete(null)` / `service.remove(null)` / `mapper.update(entity, null)` 此前既没有 gutter 图标也没有预览入口——`delete`/`update`/`remove` 都不在批量注册表，空 Wrapper 又没有链可锚。现在三者按「空 Wrapper 精确形态 + MP receiver 家族」双门控挂锚点：`delete`/`remove` → `DELETE FROM 表`（实体有 `@TableLogic` 时转 `UPDATE 表 SET 删除标记 = 1 WHERE 标记 = 0`），`update(entity, null)` → `UPDATE 表 SET …`；无 WHERE 时面板给全表删除/更新红字警示。非空 Wrapper（内联链/变量）锚点仍在链上，同一语句不出第二枚图标；`redisTemplate.delete(null)` / `list.remove(null)` 等非 MP receiver 不亮
- **JPA `delete(entity)` / `update(entity)` 调用行预览图标（T-JpaDeleteAnchor，0c26618b）**：`delete`/`update` 与 Wrapper 工厂/链方法撞名，`WrapperAnchorDetector` 场景 C 在 JPA 判定之前就返回了，`repository.delete(entity)` / `ht.delete(entity)` / `ht.update(entity)` 一直只有右键/快捷键能预览。现在场景 C 的「非工厂、非服务链」分支补一次 JPA receiver 家族判定（`hasJpaCrudReceiver`），命中才锚；`JoinWrappers.delete/update` 仍归工厂、`service.update(wrapper)` 仍不锚
- **磐维（PanweiDB）驱动的增强捕获支持（T-IbatisPanwei 券 C，94235f8d）**：磐维驱动此前不在白名单，只能靠接口兜底，attach 后常常一条不出。现按 `panweidb-jdbc-1.0.0.jar` 的真实字节登记三面——连接面 `org.panweidb.Driver`、语句面 `org.panweidb.jdbc.PgStatement` / `PgPreparedStatement` / `PgCallableStatement`、prepare 面 `PgConnection`（jar 内 `org/panweidb` 374 条、`org/postgresql` 0 条，确认是整包重命名的 openGauss-connector-jdbc 谱系；四个类均通过「织入 → 隔离 loader 定义 → 初始化过 JVM 校验」）。驱动 jar 不入库，字节层用例经 `-Dpanwei.jar` / `PANWEI_JAR` 读取，未提供时显式跳过
- **「未登记 JDBC 实现」成为面板可见事实（T-IbatisPanwei 券 D，47a28ef1 / 6efd2e48）**：接口兜底扫到「是 JDBC 实现但不在驱动白名单」的类时，按首次发现顺序记下类名（最多 8 个、只类名），随 agent 心跳上报；空态诊断行显示「发现未登记 JDBC 实现：…（未纳入驱动白名单，增强仅靠接口兜底）」，而控制台有产出时（空态诊断行整条不显示）改挂在 SQL 日志页签底部常驻状态栏。磐维那次「增强捕获一条不出」是靠人工猜驱动包名才定位到白名单漏登记，此后同类问题一眼可见
- **自研框架 `<pages>` 页面数据源识别 HQL 并转换为可执行 SQL（T-PagesHql，用户反馈「这种场景下的 hql 没有正常识别」）**：`<pages>` 页面 XML 的 `<datasource>` 此前一律按原生 SQL 直显——`FROM BaseLocation location` 原样展示（真执行会报「表不存在」）、`location.updateInfo.beDelete` 这类实体属性路径不映射列名、`:name` / `?1` / `#{...}` 参数一概不提取。现在按「entityClass 与语句根标识符的关系」判定源语言（用户样本形态 `FROM BaseLocation` ↔ `entityClass="...BaseLocation"` 判 HQL；demo 的 `orderMaintain` 反例——entityClass 是 Order、`<datasource>` 却是原生 SQL——保证「有 entityClass」不会被误判成 HQL），命中后复用既有 JPA/HQL 转换管道：实体名→表名、按别名作用域的属性路径→列名、JOIN 副表实体映射、命名/位置参数提取；框架占位符 `#{SESSION_BASE_ORGAN}` 预处理成命名参数 `:SESSION_BASE_ORGAN` 走既有参数链（字符串字面量内的 `#{...}` 不替换，与 HQL 自带 `:x` 同名时合并为同一参数）。泛化件同批落地：页面标签名不再限定 `maintainPage`（listPage 等任意页面标签都认），`<dataValue>` 这类无 entityClass 的通用 SQL 载体同样走该判定；gutter 图标与右键预览两条入口都生效。设置新增「自研框架数据源语言（HQL/SQL）」三档：自动（默认，判不准按 SQL）/ 仅 SQL / 仅 HQL。面板元信息行新增「来源: HQL（已转换）」，并新增「原文」只读页签可随时回看转换前文本；无工程索引 / 根实体解析不了 / 转换异常三种情况回退显示原文并给出提示，不报错
- **Mapper 接口与 XML 语句跳转接入 IDEA 原生快捷键（T-MapperNavShortcut，用户反馈「mapper 和 xml 跳转不支持快捷键，正常应该跟着 IDEA 原生的快捷键支持跳转」）**：此前双向跳转只有 gutter 图标（鼠标专用）——Java 接口方法上 Ctrl+B / Ctrl+Click 无反应，XML 语句标签名上同样无反应（只有 `id` 属性值位置本来就有引用跳转）。现注册平台 `gotoDeclarationHandler` 与 `gotoRelatedProvider` 两个扩展点：Ctrl+B / Ctrl+Click 在 Mapper 接口方法与 XML 语句间双向跳转，Ctrl+Alt+Home 弹出「关联符号」（对侧 Mapper XML 语句 / 接口方法）。handler 优先于 reference 且返回 null 即回落原生，非 Mapper 位置行为零变化；键位归平台 action 所有，用户改 Keymap 自动跟随，插件侧不留第二份键位配置

### Changed
- **循环内拼接的降级占位现在带「追加的是什么」（T-RuntimeConcat-Polish，10441d9b）**：上一版把循环内的运行期拼接降级成一条 `/* 运行时值: 循环内追加，运行时重复执行 */`，用户看得到「会重复」、看不到「重复的是什么」。现在占位带上循环体的**模板摘要**——只取循环体里 `append` 的字符串字面量片段，变量引用 / 方法调用 / 三元条件一律替换为 `…`，三元两支以 ` / ` 分隔：`for` 里按 `k == 0 ? "id='…' " : "or id='…' "` 拼条件的用户样本，占位变成 `/* 运行时值: 循环内追加 id=’…’ / or id=’…’（运行时重复） */`。摘要走的仍是占位那套清洗（注释结束符拆开、引号换安全同形字符、空白折叠、长度上限），因此 `k == 0 ?`、`ids.get(k)` 这类 Java 源码不会漏进预览；循环体取不到任何字符串字面量时回落原文案，不猜内容
- **日志列表来源位置后可选显示「类名#方法名」（默认关，T-LogMethodName）**：设置开启后在每条 SQL 的来源位置后追加一段「类名#方法名」，如 `[OrderServiceImpl.java:41] [UserMapper#selectById]`。控制台桥通道的方法名取捕获到的 mapper 语句 id（与来源位置常不是同一个类，故不合并成一段）；增强捕获通道取调用栈里的业务方法。无方法信息的条目（Hibernate、JdbcTemplate、ShardingSphere、旧日志）保持原样

### Fixed
- **运行期占位回填的两处错位：三元注释里的 `?` 被当成 JDBC 占位符、可选 if 片段填值重复或被拒（T-RuntimeSlotOptionalFill，用户沙盒验收）**：`listByTernaryBranch` 面板多出一个 `#param1`、填了不生效——JDBC 字符串预览用朴素 `count('?')` 数占位符，把三元占位注释里的 Java 问号也算成了 JDBC 占位符；现改用 string-aware 位点扫描（注释/字符串里的 `?` 不计），参数行只保留真实 `?`。`listByOptionalIf` 填 `keyword` 时占位留在字符串里不被替换、填 `minAmount` 时出现 `AND amount >=` 悬空行 + `AND amount >= 111` 重复行——可选 if 片段的 slot 原本只覆盖值位置、模板却覆盖整段片段；现改为「整段一个 slot」（token 与模板同覆盖整段），填值/取消包含/留空三条路径一致；一个片段含多个运行期值时回退为值位置模式并提示限制
- **下载更新包遇到 404/410 不再甩出一串 HTTP 异常，改为「该更新包还没有发布」并给发布页链接（T-DevUpdateChannel，cda8f3e5）**：清单里的 `downloadUrl` 常指向尚未建仓的 Release 附件（预览清单最常撞上），旧口径把 `HttpStatusException` 原文塞进「更新失败：{0}」，看着像插件坏了。现在 404/410 单独判为「未发布」——设置页写「该更新包还没有发布（HTTP 404），请稍后重试，或到发布页手动下载」并露出既有发布页兜底链接，日志只记一行带 URL 与状态码的 info；启动通道给同文案的 WARNING 通知。网络不通、非法 zip、安装失败等其余失败仍是普通「更新失败」，不扩散
- **更新被平台拒绝时日志给出确定原因，不再只说「平台没给原因」（T-HotSwapUnloadSafety，eff3bbd7）**：旧版探测入口（`allowLoadUnloadWithoutRestart` / `checkCanUnloadWithoutRestart`）只返回真假，插件在拒绝时统一写一句「platform gave no reason」，而平台其实在同一份 `idea.log` 上一行就点名了确切项。现在按「非动态 EP 事实表」补位，日志直接写出「本插件扩展了 `com.intellij.sql.dialect`，平台自 baseline 253 起才把它标为动态，当前 243」并说明后果是重启生效。同时确认一条**平台边界**（已写进已知边界）：243（2024.3.x）上 `com.intellij.sql.dialect` 是非动态 EP，扩展它的插件不可被动态卸载，因此**更新只能重启生效**；253 / 262 / 263 上该 EP 已是 `dynamic="true"`，免重启热替换可用
- **运行期拼接的 SQL 预览把 Java 源码当活 SQL，`WHERE (...)` 的右括号与引号被吃掉（T-RuntimeConcatAndDeleteNull，53de1ee4）**：JdbcTemplate / 自定义 DAO / Hibernate 三条字符串 SQL 通道共用 `SqlStringConcatenator`，静态不可求值的片段原本输出 `/*运行时值*/` + 原样 Java 源码 + `*/`——前缀注释当场闭合、源码变成活 SQL、末尾 `*/` 悬空，源码里的 `'`/`"` 再把词法器带偏（用户报障的 `idStr.append(k == 0 ? "id='" + … )` 预览里 `WHERE (...)` 的右括号消失）。现在占位收口为单条合法块注释 `/* 运行时值: <清洗后表达式> */`（`*/`→`* /`、引号换安全同形字符、空白折叠、120 字上限）；同时补三元分支处理（常量条件取分支、两支同文折叠、其余单占位）与控制流感知（循环内 append 降级为「运行时重复执行」占位、互斥 if/else 两支不线性拼接、可选 if 片段带注释标记），不再把静态片段当直线代码一次拼死
- **磐维（Panwei）数据源的日志条目没有库角标，预览按 MySQL 渲染导致 Oracle 语法降级（T-IbatisPanwei 券 F，46c05b5f）**：`jdbc:panwei:` / `jdbc:panweidb:` 此前不在 JDBC URL 的两张子协议表里——角标解析为 null（列表里看不到目标库），方言推断无结论后回落 MySQL，`SYSDATE` / `dual` / `to_date` 这类 Oracle 语法走 MySQL 渲染，预览常以简化模式打开。现在两种子协议都登记：角标显示「Panwei（磐维） · 库名@host:port」，渲染方言按 Oracle 推断（磐维现网是 Oracle 兼容模式；PG 模式可在面板手动改选）。历史条目持久化的角标也能被方言兜底解析——角标显示名与注册方言名不同名时走显式别名表，未登记的显示名仍返回 null（不猜近似方言）
- **`db_compatibility` 是客户端参数，不决定方言（T-IbatisPanwei 券 F 订正）**：上一条把 JDBC 连接参数当成了 SQL 兼容模式开关——按《磐维数据库 V2.0.0 开发者指南》表 1-1~1-5，磐维的 SQL 兼容模式由**建库参数 `DBCOMPATIBILITY`** 决定（Oracle(A，**默认**) / MySQL(B) / TD(C) / SQL Server / PostgreSQL），而 JDBC 的 `db_compatibility` 只控制 ResultSetMetaData 返回列名的大小写。按参数切方言会把「Oracle 模式的库 + 为了小写列名设 `postgresql`」误判成 openGauss。现改回 **`jdbc:panweidb:` 恒映射 Oracle**（A 是出厂默认），PG/MySQL 模式的库由用户在面板手动改选；新增不变式用例 `panweiClientDbCompatibilityMustNotChangeDialect` 钉住（反向探针：重新加回覆盖分支恰 1 红）。另实测 V2 `panweidb-jdbc-2.0.0.jar` 与 V1 类形一致（`org.panweidb.*` 整包重命名、同类名同方法形态），现有三面登记直接覆盖，字节层用例改为自动遍历 `database-lab/vendor/drivers/panweidb-jdbc-*.jar`（V1/V2 同轮全过）
- **attach 到运行中应用时，attach 之后才懒加载数据源的进程增强捕获一条不出（T-IbatisPanwei 券 E，47a28ef1 / 7510dc79）**：attach 路径此前只跑一轮接口兜底扫描，驱动类在扫描之后才加载就永远漏扫（premain 侧早有补挂轮，attach 侧没有）。现在 attach 首轮之后再补挂 2 轮（默认 5s / 20s，`sqlvis.agent.catchAllAttachDelayMs` / `...AttachRepeatMs` / `...AttachPasses` 可配），复用已处理去重、每轮开跑前重查总开关与熔断；扫描预算从「遍历到的每个类」改为「候选类」（JDK 前缀、接口/枚举/数组/基本型/bootstrap/动态代理这些零成本排除项不再占 5000 上限），名字带 JDBC 线索的候选优先评估，数组顺序不再决定谁被截断。20k 类实测一轮扫描 4~6ms，attach 全链一次性约 10~20ms
- **iBatis 2.x 项目的 SQL 参数被一对中括号包住、INSERT 大片变 NULL（T-IbatisPanwei 券 A/B，用户真机报障，6a5cef96）**：iBatis 的 JDBC 日志代理打三行一组——`{pstm-N} Executing Statement:` 后跟 `Parameters: [v1, null, v2, …]` 与 `Types: [java.lang.String, null, …]`，参数行是 Java 集合的 `toString`，而控制台解析器只认 MyBatis 的「值(类型)」语法：单值会把整段方括号当字面量渲染成 `'[00340025002200200006]'`；含 null 的多值只匹配到 null 项、其余值被丢弃并按序错位填充（36 个占位符只剩前 13 个被填成 `NULL`）。现解析器按行内 `{pstm-N}` / `{conn-N}` 标记识别 iBatis 行并优先消费——用户把日志设置里的 SQL 前缀配成 `Executing Statement:` 也不会产生双条目：参数列表剥一层方括号、按顶层逗号切分、裸 null 记为 null 值；`Parameters:` 行按 pstm id 挂起，紧随的 `Types:` 行按位置并入类型后闭合。类型必须并入——`00340025002200200006` 这类纯数字串在无类型启发式下会裸出成数值字面量（Oracle 模式语义错误），只有拿到 `java.lang.String` 才按字符串加引号渲染。`Types:` 缺行时按原无类型口径兜底、不伪造类型；`{conn-N} Preparing Statement:` 只消费不产条目（与随后的 execute 重复，两条都收会让条目翻倍）。已知边界：元素内含逗号或嵌套方括号时按逗号切分（`List.toString` 不可逆），iBatis 批处理一期不支持
- **IDEA 2026.3 上更新插件一律提示「需要重启 IDE」，热替换不再生效（T-DynUpdate263，用户真机报障，2769e1b8）**：2026.3 的平台删掉了 `DynamicPlugins.allowLoadUnloadWithoutRestart(...)`，卸载预检改由 `validateCanUnloadWithoutRestart`（返回不可卸载原因）/ `checkCanUnloadWithoutRestart`（布尔）承担；插件把「旧方法存在」当成热替换的总开关，方法一消失整条动态安装链就降级成重启脚本。现按**能力族**解析预检入口（旧入口优先，243/262 与改动前走同一条路径；旧入口缺失时才用新的 validate/check），并连返回类型一起判——2024.3 的同名 `checkCanUnloadWithoutRestart` 返回的是原因字符串，只按名字匹配会把字符串当布尔。平台否决时把原因原话写进日志，探测失败时列出全部缺失项（此前只报第一个）；签名护栏同步改口径并在 2026.3 上实测通过，2026.3 用户更新恢复免重启
- **增强捕获被平台侧停采时现在会说清原因，不再静默（T-AgentSilentAfter16s，1cc28d7c）**：agent 有一条 T-07 保守策略——会话建立后 15s 内收不到 IDE 的 CONFIG 帧就主动停采（「不知道用户要不要采 → 不采」）。此前这条自停完全不可见，用户侧表现成「采集开着，过一会儿就不出 SQL 了」。现在自停会带归因：心跳 body 新增 `gate` 字段（0=正常 / 1=看门狗自停），宿主控制台留一行点名「会话建立后 15000ms 内未收到任何 CONFIG，按保守策略主动停采……下发任一 CONFIG 即解除」。采集语义未改，只是把原因摆出来；真 IDE 正常路径不受影响
- **同一次执行的 SQL 在日志列表留两条，其中一条没有耗时与执行位置（T-CrossChannelDedupe，用户真机报障「部分 INSERT 没有捕获到耗时和执行位置」）**：控制台通道（解析 MyBatis 日志）与增强捕获通道（agent）对同一条 INSERT 各出一条——控制台条目耗时恒为空（MyBatis 对 DML 只打 `Updates: N` 不打耗时行）、无库角标无源码位置，增强通道条目信息齐全，两条并存看着像漏采。信息其实都在，缺的是「两份折叠成一份」：既有去重只认完全相同的去重键，两通道的 SQL 还原器口径不同源（日期族/布尔/全限定类型名/注释内 `?`/参数个数守卫等六类文本差异）导致键永不相等。现加跨通道等价键兜底折叠：5 秒窗口内按归一化等价键折叠为一条，agent 副本到达时融合升级（耗时、影响行数、库角标、可跳转的执行位置补齐），不计入 ⨉N 重复计数；且与「SQL 去重」开关解耦——开关关闭时也折叠，因为这不是重复执行而是同一次执行。二进制参数（byte[]/Blob/Clob）签名归一为 `<binary>`，不再因参数文本不同漏折；同批补齐 agent 参数捕获面（四族 `setObject` 等此前织入点盖到但捕获不到的形态），点号类型名匹配放宽。沙盒再验收又抓到同链路两处一并修掉：①配置周期性下发会在「清空 → 回执」之间放开一道 0.2~1.25 秒的控制台桥放行窗，每轮都让桥完整解析并与 agent 各产一条（闸门抖动），现下发保留上一次确认值，配置未变即无窗；②活性回落判据「静默 ≥10 秒 + 控制台有 SQL」在用户两次操作间隔超 10 秒时就误解封一次，解封瞬间的 SQL 又落成一条无耗时条目，现收窄为「本纪元从未收到过 agent 事件」才回落
- **工具语句/更新语句执行成功却报「超时」提示（T-TestGapSpeed T8，用户令）**：不产生结果页签的语句（工具语句、更新语句）成功完成时，执行链仍按「等待结果超时」归因，提示引导用户去排查连接与日志——实际 SQL 已成功执行完。现对「已提交且确认完成、只是没有结果页签」的形态给出中性提示：SQL 已提交执行并完成（工具语句/更新语句不产生结果页签），详情见控制台 Output

### Internal
- **真机方言矩阵耗时压缩（T-DialectSweepSpeed，fa0a63a3 / 4997b52d）**：实例级并发（默认 `min(实例数, 4)`）+ 逐词往返由 8 降到 7/4，CI 方言腿 43.5 → 21.6 分钟（4/4 PASS）；CI 步骤预算口径由「各实例相加」改为 `max(实例预算) + 冷启动`，四实例子集 60/70 分钟
- **方言矩阵实例级超时看门狗（T-MatrixInstanceTimeout，59b67fc5 / b4839307）**：四桶结局 PASS / SKIP / TIMEOUT / FAIL，单实例挂死不再拖垮整轮，超时与崩溃可区分（真机 1s / 15s 双档实证）
- **测试服务器容器内存治理（T-LabMemTrim，71473007）**：容器内存上限 41 → 19.25GiB + 4G swap，DB 内部参数同步收缩；结论落 skill / 经验 / LESSONS
- **守卫与 CI 快腿收口（9473a038 / f2d865b7 / 4997b52d）**：新守卫登记进元守卫；BOOLEAN 无产出点与回放导出守卫空判两处红点；`dialectExternalVerify` 的顺序断言挪到写 summary 之后、drain 不再吞异常
- **退避时序判据改用调度值 + `-Dmpvs.*` 不再被配置缓存冻结（c35135cb）**：`SenderLoop` 加 `BackoffSleeper` 注入缝，测试断言调度序列而非墙钟；`dialectExternalVerify` 改为逐键 `providers.systemProperty`（配置缓存输入），`-Dmpvs.external.maxConcurrency` 等参数不再在缓存命中时被静默忽略
- **本地清单服务器按 UTF-8 读 update.json（629dcba8）**：dev-support 本地预览清单服务不再按平台默认字符集解码
- **真机方言矩阵二轮压缩（T-DialectSweepSpeed2，890b6154）**：MySQL 族开多语句（`allowMultiQueries=true`）+ 单实例内词级并行（默认 `min(4, 词数)`，`-Dmpvs.external.wordWorkers` 可调）+ 夹具种子并入批处理，逐词往返统一压到 3；CI 实测 mysql84 897s → **109.6s**、gaussdb_kernel503 477s → 56.6s、panwei_a 204s → 34.1s、pg16 92s → 20.8s，`dialect` 腿 22.1min → **11m43s**（含约 6min 冷启动），覆盖 `words=262 / 86 / 109(skip=1 rowid) / 197` 与 4/4 PASS 逐字不变
## [2026.11.4] - 2026-11-04

> 范围＝v2026.11.3 发行包之后的全部用户可见增量：Oracle 增强捕获的 PreparedStatement 登记断链修复、从 dev 回 port 到 master 的五项预览/方言/线程修复，以及空 Runner「方言不匹配」提示的可操作化改造。

### Fixed
- **Oracle 应用的增强捕获只剩连接校验 SQL，MyBatis 业务 SQL 一条不出（T-OracleWrapperRegistry，用户真机报障）**：Oracle thin 驱动对外返回的是包装器（`OraclePreparedStatementWrapper` / `OracleCallableStatementWrapper` / `OracleStatementWrapper`），prepare 面把我方登记的 SQL 挂在包装器上，而 `executeQuery()` 的织入点在包内物理语句（`T4CPreparedStatement`）——登记对象与执行对象错位，查表永远落空、事件按「盲区」丢弃；plain `Statement` 走「SQL 取首参」不依赖登记表，所以只有 `select 1 from dual` 这类连接校验 SQL 能看见。现 prepare 面登记时按字段类型反射解一层包装，把内层物理语句一并登记（绑定参数与批串随之接回内层）。同时修掉同链路两处去重门缺陷：嵌套门把「进入过」当「产出过」，内层盲区会连外层能出的 SQL 一起吞掉；同一帧「try 内 ATHROW + 处理器重抛」两条出口钩子会让嵌套深度多减一次，一条失败语句重复上报 3 条。真机复验（Oracle Free 23：ojdbc11 23.3 / ojdbc8 19.3 / ojdbc8 12.2，premain 与 attach 双路径，HikariCP 池）：业务 SQL 全部可见且带绑定参数，失败语句只报 1 条
- **打开预览就弹「选择数据源」列表，多源工程每次预览都要先选一次（T-PreviewPreparePick，用户真机报障）**：预览默认准备与显式执行走同一个 `chooseAndPrepare` 分支，`else -> showRunnerPopup` 不区分两者，工程里配了多个数据源又没有 last-used 记忆时必弹，面板右上同时还显示「未绑定数据源」——与该函数自己声明的「预览默认准备静默」意图矛盾。现在预览准备阶段（`executeAfterPrepare=false`，且不是显式要求选源）不再弹窗、不建链、不报错，面板保持未绑定灰字，等点「执行 SQL」时再弹；单飞门按 owner 正常结算，下一次执行不会排队到 60 秒超时。显式执行与「切换数据源」两个入口的弹窗行为不变。多源无记忆这一档预览控制台留空是有意取舍
- **改了 IDEA 方言并刷新预览后，底部方言红条仍按旧方言报冲突（T-DialectGateRenderDialect，用户真机报障）**：顶部写「方言: MySQL（已绑定数据源）」、SQL 已按 MySQL 渲染、数据源也是 MySQL，底部却报「当前 SQL 按 PostgreSQL 渲染」。三条原因叠在一起：闸门请求无条件优先取生成时固化的 `effectiveDialect` 快照，而顶部决策会随绑定与刷新升级，两份方言事实分裂；XML 载体不能无损重渲染，AUTO 被降级成 RERENDER_UNAVAILABLE，红字两边方言都取自陈旧值；「刷新」按钮只重渲染文本，既不重算决策也不更新 `effectiveDialect`。现在方言无关载体（XML 原文 / 纯文本，排除分页 LIMIT 行）的闸门渲染方言取最新决策，与顶部同源；模型 / 批量 / 分页载体仍取渲染事实，`canLosslesslyRerender` 的既有判定未动；点「刷新」按预览生成时的同一份证据重算决策，MATCH 就清掉红条，仍不一致则报真实的两边方言。只在结果区纯信息态动作，不覆盖执行结果
- **控制台数据源下拉每次刷新都在界面线程读 PSI（T-ThreadFix A）**：接管组覆写了 `update()` 与 `displayTextInToolbar()`，平台据此判定它不是默认 update，线程落回 EDT；而它逐字委托的原生 `ChooseDataSourceAction` 自己返回 BGT，PSI 走平台预缓存 DataContext。一次「预览 + 执行」里 IDE 日志出现 1 条 PreCachedDataContext 与 8 条慢操作告警，全部指向这个类。现在声明 `ActionUpdateThread.BGT`，与原生动作一致，update 体仍只读写 Presentation，不碰 PSI 与 Swing
- **执行 SQL 时在界面线程做 PSI/VFS 目录查找（T-ThreadFix B）**：准备链第一次取控制台脚本模型会实例化临时文件的 PSI，平台内部走 `findDirectory → isUnderIgnored → ensureIsUpToDate`，EDT 上调用即记慢操作，一次执行 9 条。靠缓存也不行——方言映射的 `setMapping` 会触发重解析把 PSI 作废。现在 attach 之后先到后台线程用读锁预热 PSI，再以 `nonModal` 回 EDT 续接准备；非 EDT 调用方保持原同步语义；续接异常统一走 `handlePrepareFailure`，单飞门不会悬挂 60 秒。预热失败只是退回「取模型时自己建 PSI」的旧行为
- **执行入口与方言映射的写派发不是写安全的（T-ThreadFix C）**：`submitExplainDirectConsole` 用 `ModalityState.any()` 投递，`DialectPreMapping` 从后台线程用省略模态派发 `setMapping`；`any()` 恒为 write-unsafe，链内改文档与改模型的写动作因此没有写资格，一次执行出现 3 条 TransactionGuard 告警，写有被平台拒绝的风险。现在两处派发统一改 `ModalityState.nonModal()`，投递顺序、回调内容与异常路径都没变；方言映射仍保留原有有界等待与超时降级（模态弹窗存续期映射延后，预算内未落地即回落 GenericSQL）

### Changed
- **没有匹配方言的数据源时，用户不知道该怎么办（UI-049，用户真机反馈「非常不友好，看到错误会不知道怎么处理」）**：原文案是红色「执行失败：没有与该 SQL 方言（MySQL）匹配的已配置数据源……请打开 Database 工具窗口，在目标数据源属性的 Dialects 设置中把 SQL 方言与语句对齐」，一次列出全部 12 个源名，且与面板右上「未绑定数据源」读起来互相矛盾。现在：①用 JDBC URL 子协议推断哪些源看起来就是目标方言，唯一命中直接把源名写进标题（「下一步：给「mp_demo@localhost」启用 MySQL 方言」），多个则点名前 5 个、其余折叠，推断不出则只说「给一个数据源启用」；②状态行从红色错误降级为橙色提示，右侧给「打开数据源属性」与「切换数据源」两个可点入口，前者直接打开数据源对话框并选中推断出的源；③悬停详文写明「右上角「未绑定数据源」就是这个状态——这不是执行失败」，并给出可执行的下一步：右键目标数据源 → Properties，用「Test Connection」确认能连上（平台在连接成功后才把该源识别为该方言）。初版文案写的「属性页底部 Dialect 下拉框」经反编译核实不成立（243/262 的方言 UI 是只读标签，点不进去），已在发版前改掉。runners 筛选逻辑与五态归因未动，只接第五态「方言不匹配」

## [2026.11.3] - 2026-11-03

> 范围＝v2026.11.2 发行包之后的全部用户可见增量；主体是预览窗「执行 SQL」链路的整批修复与原生数据源下拉接管。

### Added
- **控制台工具栏原生数据源下拉接管，只换源不执行（T-PreviewConsoleOwnership）**：反编译 2026.2 平台实现确认，原生 `ChooseDataSourceAction` 点选后走 `chooseAndRunRunners` → 换源 + 立即执行 + 重挂一个新控制台——新控制台不在预览面板里（面板嵌的仍是旧对象），且绕过 DML 二次确认、`${}` 原文段确认、未知参数确认、方言闸与留痕。现按用户定案接管：新增 `ChooseDataSourceTakeoverGroup`，本插件执行文件的子项改为每个数据源一项，点选走插件换源链（清 pin + 全源枚举 + 只重建控制台，不提交 SQL）；其它文件逐字委托原生组；面板关闭或插件卸载时换回原动作。顺带修好下拉的三个显示问题（按钮只剩图标、弹层不贴按钮、名字里的下划线被当助记符吃掉），枚举改为「全量在册源 + 原生所有集合」两条来源取并集
- **「更多」菜单常驻「切换数据源」**：状态行的两段可点蓝字只在方言冲突时出现，执行失败后错误行会把它们顶掉，而「想换源」最常发生在执行失败之后。现「更多」菜单始终提供「切换数据源」，点开就地弹原生数据源列表，只换源不自动提交

### Fixed
- **执行 SQL 后预览面板下半区空白，连原生控制台工具栏都不出现（T-PreviewConsoleOwnership，用户真机报障）**：五个独立缺陷叠加——①预览编辑器与原生控制台共用同一个显示槽，冷启预热超预算时降级装配与迟到换装都落在控制台嵌入之后，各自 `removeAll()` 再挂自建编辑器，`consoleHost` 整块被挤出显示链，而两个「控制台还在不在」的判据只查组件与宿主关系、宿主被摘下仍恒真；②Database 工具窗对同一执行文件复用同一结果面板，新建控制台路径没有清场，旧 Result 页签跨预览残留（预览还没执行就先出现结果栏）；③接管组未覆写 `displayTextInToolbar()`，平台把按钮渲染成纯图标；④结果区 160px 最小高度把折叠分隔条钳住，推到底仍留约 165px；⑤结果区回收守卫无条件把 160px 最小高度写回，窗口放大时分隔条停在旧绝对位置、新增高度全给结果区。修法＝新增 `mountEditorHolderContent` 单一装配口（控制台在位时保留宿主，预览编辑器只作文档/状态载体）+ 归属判据补「宿主仍在显示槽上」+ 预览路径 `clearResultContents`/`clearConsoleHistory` + 覆写 `displayTextInToolbar()` + 折叠时清零最小高度并打标记、回收守卫与分隔条校正读标记让路 + 折叠态常驻 resize 监听重新贴底。清空控制台历史同时改用带类型 Document + 写命令，消除 262 上裸反射 `setText` 的写断言 WARN
- **方言冲突「放行」把控制台准备链静默卡死（T-DialectGatePassDeadChain，用户真机报障）**：执行报「数据库控制台准备超时，未提交 SQL」，预览窗里找不到「切换数据源」；日志 session 创建后 6ms 就打出 `runRunner invoked OK`，`attachConsole` 一次没到，随后点击全部排队，60 秒逃生才自愈。根因是放行分支仍「非 MATCH 一律投 BLOCKED」，而准备链收到的回执一投就把执行意图标成已完成 → 「准备是否进行中」立刻为假 → 在挂控制台之前静默早退，既不挂控制台也不释放单飞门。修法＝先算放行结果再投回执、BLOCKED 只用于真阻断；准备链 7 处早退改为「结算门 + 返回」；放行态状态行保留「切换数据源」「方言设置」两段可点蓝字；换源就地弹原生列表、单源也弹、只换源不自动提交；排队超时与「被新请求取代」拆成两条独立文案
- **方言冲突状态渲染实例化整棵设置树，EDT 卡顿且面板停在「执行中」转圈**：判断「方言设置」链接显隐时调了会把整棵设置树实例化的平台 API，第三方设置页构造时抛异常（日志三条 SEVERE），单次 1.2 秒级 EDT 卡顿，异常还把状态行渲染整段吞掉。现链接恒显示、点击时按 id 打开并兜底失败；渲染整段包兜底，失败至少退回纯状态行
- **注解预览打开后一直「未绑定数据源」，要点一次执行才挂上控制台**：注解预览链的回退编辑器异步创建，准备默认控制台时编辑器还没建好，旧实现直接提前返回。现 SQL 源改为三级回落（原生文档 → 回退编辑器 → 本次预览结果），并补入口锚点日志
- **折叠结果区后约 2.5 秒又自己长回来；放大窗口时结果区反被撑大**：回收守卫无条件把 160px 最小高度写回（真机 `collapse=true divider=304→508` 后紧跟 `result reclaim guard: bottom re-mounted`），split 变高时分隔条停在旧绝对位置。现守卫读折叠标记、折叠态保持零兜底并重新贴底，展开态才恢复 160px；折叠态挂常驻 resize 监听；准备与复用两处折叠加高度守卫
- **增强捕获「登记盲区」单条告警平时也出现**：任意一条无登记的执行就打宿主 stderr，而 attach 前的 prepare 是常态（连接池/启动期预热/MyBatis 缓存），看着像常规噪声。现单条降为诊断、默认静默（`logLevel=debug` 可查）；累计 ≥5 次判为系统性盲区才必报，文案改为可行动提示
- **Marketplace 描述二维码卡片两列不等宽、交流群码部分客户端不显示**：描述区样式覆盖图片 `width` 属性，两个单元格都不写宽度时列宽由说明文字长度决定（本地复现 526px vs 368px，与线上截图 1.43 比例一致）；站点 `group-qr.png` 内容实为 JPEG 却按扩展名返回 `image/png`，配合 nosniff 在部分客户端被拒渲染。现两个 `<td>` 显式等宽、交流群码改引 `.jpg`，原 `.png` 保留不删

### Changed
- **预览打开速度：每次省 1.7–2.0 秒（T-PreviewConsoleOwnership）**：执行文件的有界等待放在写锁内，后台预热线程先持锁等 EDT，EDT 随后阻塞同一把锁，形成自锁，每次稳定烧满 2000ms 超时；超时后 12–18ms 立刻写完。现临界区收缩为「存在性 + 内容判等 + 首建裸写」，EDT 派发移到锁外；等待失败后重进锁复核，内容仍不一致时不裸写

## [2026.11.2] - 2026-11-02

> 范围＝v2026.10.31 发行包之后的全部用户可见增量；单项修复版，集中在预览窗「执行 SQL」的取源链路与分页 COUNT 判定。

### Fixed
- **IntelliJ 2026.2 上预览窗「执行 SQL」报“方言不匹配”且无法执行（T-Exec262ReadLock）**：262 起 EDT 不再隐式持有读锁，插件反射调用平台 `DatabaseRunners.getAttachDataSourceRunners` 时，平台内部读 per-file 方言映射直接抛 `Read access is allowed from inside read-action only`；异常被 `runCatching` 吞成空列表，走「没有与该 SQL 方言匹配的已配置数据源」文案，用户被引去改 Dialects 设置（现场：PostgreSQL 数据源配置齐全、方言推断也正确）。现两处反射调用（attach / 切换数据源）统一包 `WriteIntentReadAction.compute`（按 243~262 两平台方法集交集选 `compute(Computable)` 重载，避免 262 上 `NoSuchMethodError`）；并且 `runners` 为空时按「平台调用有没有抛异常」分流红条——平台故障报异常首行并提示反馈，只有平台正常返回零个可用源才报方言不匹配。2026.1 / 2024.3 不受影响，包裹对旧版本无害
- **`selectList` 等非分页查询的预览凭空多出一条「分页 COUNT」（T-Exec262ReadLock）**：`queryWrapper.last("limit " + n)` 被解析成语句 LIMIT（形参静态不可得 → `LIMIT ?`），而 COUNT 包裹的判据只看「语句有没有 LIMIT」，没看「调用是否真的传了 Page/IPage」，于是把 `last` 的 LIMIT 当成分页附赠 COUNT。现以「确有分页实参解析产物」为唯一闸：`last` 的 LIMIT 照常渲染，但不产 COUNT。XML/注解路径的 Page 形参分页不受影响
- **预览面板已挂控制台时，勾选参数 / 返回预览会弹 `Access is allowed from write thread only`（T-PreviewDocPersistLock，用户真机报障）**：`SqlPreviewPanelSqlView` 的 nativeDoc 分支把 `setText` 放进 `WriteCommandAction`、`saveDocument` 留在块外——写命令返回时写意图即释放，而 `FileDocumentManager.saveDocument` 首行断言写环境（243 `FileDocumentManagerImpl:323-336` → `TransactionGuardImpl.assertWriteActionAllowed`；262 同形改名），EDT 上硬抛。异常从 `showSql` 外抛后，勾选按钮文案与绑定数据源指示行停在旧态、`lastRenderedSql` 不更新（迟到产物换装与自动折叠同时失效），且落盘一次都没成功过。修法＝把落盘移进同一个写命令块（与 `DataSourceSelectorResults` 既有形态一致）。此缺陷自 2026-10-10 引入、跨 2024.3 / 2026.1 / 2026.2 全版本，现有平台单测抓不到的原因是 `BasePlatformTestCase` 整个测试体被 `runWriteIntentReadAction` 包住，写意图恒在，断言恒过

## [2026.10.31] - 2026-10-31

> 范围＝v2026.10.30 正式版之后的全部用户可见增量（含 v2026.10.31-beta.1 / beta.2 两轮内测的累计内容）；方言总数 11 → 14。

### Added
- **GaussDB 独立方言（T-GaussDbDialect）**：此前 `jdbc:gaussdb://` 被并进 `OpenGaussDialect`（一 object 两前缀），连接能认、SQL 能渲染、EXPLAIN 能出，但设置页下拉、日志库角标、MCP 方言名一律显示 `openGauss`——用户看不到 GaussDB。现拆出 `GaussDbDialect`：渲染形态与 openGauss 同形不同名（六项能力不分叉），保留字按 GaussDB 官方口径单独成表。增强捕获同批补登记华为两族驱动 `com.huawei.gaussdb.jdbc` / `com.huawei.opengauss.jdbc`——此前 connect / 语句 / prepare 三面全未登记，attach 后 `matched=0`、零事件零角标且宿主侧无任何报错；顺带改正仓内三处写反的 openGauss 驱动谱系注释（实为 2.x/3.x `org.opengauss.*`、5.x/7.x `org.postgresql.*`），并撤掉据错误谱系作出的「已被 PG 覆盖」失真认领
- **瀚高 HighGo 与海量 Vastbase 两方言（T-XcDialects3）**：保留字分别 153 词 / 201 词，取「官方附录 ∪ PG 基础 ∪ 引擎 `pg_get_keywords()` 实读」并集（只取单一来源会漏类型名与函数名：瀚高比 PG 多 65 词、海量默认 A 模式比 PG 模式多 `excluded` / `online` / `long` 等 14 词）。URL 与方言链五表登记 `jdbc:highgo:` / `jdbc:vastbase:` / `jdbc:dws:iam:` 三子协议与 MCP 中文别名（瀚高 / 翰高 / 海量）；平台 `sql.dialect` 注册 2 → 4（照 DM 先例）；plugin.xml / README / 架构文档 / SqlMapperLanguage 计数 12 → 14（含 GaussDB 轮漏改的陈旧「十一个」）。真机触发两条计划预留切换条款：海量 `renderUpsert` 由 MySQL 形态切 PG 形态（两种均可用，实测取值）、`supportsDeleteLimit` 翻 true（`DELETE … LIMIT 1` 真删 1 行）
- **人大金仓三处缺口补齐（T-XcDialects3 券 01/02/05）**：①保留字补 `enckey`（官方文档标非保留，引擎 `pg_get_keywords()` 标 R、列引用实测 `syntax error at or near "enckey"`，以引擎为准，117 → 118 词）；②PG 协议版驱动坐标 `postgresql-for-kingbase` 排在 `org.postgresql:postgresql` 之前，纠正「金仓被认成 PostgreSQL」；③增强捕获 `WeaveSpecs` 此前对金仓为零，用户「有库角标零 SQL」，现登记语句面 6 类 + prepare 面 3 类 + connect 面 2 新
- **增强捕获按 JDBC 接口匹配兜底，采集面与方言解耦（T-CaptureCatchAll）**：「未命中白名单」不是少一条通道而是**两条都没有**——agent 在线并 ACK 后 `SqlCaptureGate.paused` 置真、控制台桥随即短路，白名单没命中就整链静默。现于 attach 轮用反射对已加载类做 `isAssignableFrom` 匹配（零字节解析），命中 `Statement` / `PreparedStatement` 即按语句面 / prepare 面织入。配套红线设施：`CaptureBudget` 三道闸（扫描类上限 5000、transformer 兜底累计预算 300ms、连败 3 次整体 kill 退回纯白名单，全可经 `sqlvis.agent.*` 覆盖且非法值回落默认）、`NestGate` 线程深度栈让嵌套链只报最内层（Hikari + MyBatis 双层不再双报）、接口对象引用改 `ClassValue`（防热部署钉住旧 classloader）。premain 阶段**不内联未知形态**（premain 织入失败等于宿主 JVM 起不来），只记候选、attach 后 daemon 补挂；transformer 两段式兜底（裸字节预筛 → ASM header）默认关。兜底面刻意不含 `ADD_BATCH` / `CLEAR_BATCH`——那两个出口读原局部，未知驱动 `chop_frame` 会整类 `VerifyError`（达梦 `DmDriver` 先例），为红线主动放弃批处理文本累积
- **增强捕获活性回落与 attach 自检上报（T-CaptureCatchAll 券 02/03/10）**：IDE 侧 `CaptureActivityFallback`——`paused` 满 10 秒 + 窗口内零 agent 事件 + 控制台确实解析出 SQL → 解封控制台通道并披露，带滞回与去重，出厂开；`AgentAttachStats` 把心跳里的命中 / 织入 / 版本闸跳过 / 兜底熔断计数解析进诊断行，不再靠「面板零条目」反推
- **增强捕获补齐 OceanBase / MariaDB / SQLite（T-CaptureCoverage）**：14 方言对账发现 11 全链路 / 2 只有角标 / 1 三面全空。OceanBase 三面全补（`OceanBaseStatement` 一族 37KB 大类字节层 LINK_OK）；MariaDB 语句面 3 类 + prepare 1 类（3.x 起全部重写为自有类，不复用 MySQL `StatementImpl`）、SQLite 语句面 2 类 + prepare 1 类；删 `VENDOR_NOT_COVERED` 里 MariaDB / SQLite 两条失真的「无本机 jar」认领（认领优先于覆盖，留着等于覆盖白做）；帧跳过前缀五份副本补 `com.oceanbase.`

### Fixed
- **PostgreSQL 系保留字缺项（T-GaussDbDialect 券 01）**：`PG_RESERVED` 缺 `is` / `procedure`（PG 官方附录两词均为 reserved），产物在真机上会因合法列名被判语法错；openGauss 原先直接复用 `PG_RESERVED`，比真机 `pg_get_keywords()` 保留类少 17 词（`rownum` / `minus` / `modify` 等），列名 `rownum` 在真机已确认「cannot be used as an alias」。现补 `PG_RESERVED` 缺项、新增 `OPENGAUSS_RESERVED`（183 词）与 `GAUSSDB_RESERVED`（130 词）
- **OceanBase 执行计划档位错判（改真机实证）**：EXPLAIN 原按表格档位解析，真机返回的其实是文本形态，现改按文本档位呈现
- **SQL Server 无排序分页渲染出非法 T-SQL**：`OFFSET … ROWS FETCH NEXT … ROWS ONLY` 在 SQL Server 上必须跟在 `ORDER BY` 之后，而 `SqlGenerator` 只在 `orderBy` 非空时才输出 `ORDER BY`、`limit` 无条件拼接——「无排序 + 分页」的预览产物在真机直接 `Incorrect syntax near '0'.`。现新增 `Dialect.limitRequiresOrderBy` 能力位（仅 SQL Server 覆写 true），无排序且带分页时补语义中性的 `ORDER BY (SELECT NULL)` 占位，位置在分页子句之前。**旧用例为什么没抓到**：`DialectH2VerificationTest` 用 H2 的 `MODE=MSSQLServer` 跑兼容面，H2 不强制这条规则，与 OceanBase 档位误登同型——兼容模式 ≠ 引擎现实。回归用例三条判据（补占位且位于 OFFSET 之前 / 已有排序不补 / MySQL 与 PostgreSQL 不引入 ORDER BY），反向验证短路兜底分支即红
- **premain 补挂线程永不执行（单位量纲混用）**：`msProp` 统一返回纳秒（预算比较需要），但 premain 首轮延迟与轮间隔也走它，随后被直接当毫秒喂 `Thread.sleep`——默认 10 秒变成约 10^10 毫秒（约 317 年），补挂线程从未执行。白名单驱动不受影响（靠类加载期织入），**未知驱动的 premain 形态 100% 静默**，正是本轮兜底要解决的场景。现拆出 `rawMsProp` 只服务两个延迟字段；行为断言永远绿（`resetForTest()` 会把字段覆盖回正确默认值，这正是缺陷潜伏的原因），故另加源码扫描守卫钉住量纲
- **金仓 PG 协议版驱动被误判为 PostgreSQL**：`postgresql-for-kingbase` 坐标此前排在 `org.postgresql:postgresql` 之后，方言推断与增强捕获双双落错族
- **方言为 GaussDB / 达梦 / 瀚高 / 海量时预览恒降级、表列补全不可用（T-PreviewPsiDialect，用户真机报障）**：预览顶部常驻黄色横幅「预览以简化模式打开——临时文件解析失败；表/列补全暂不可用」，10 次预览 10 次降级。真机日志实证根因是 `ClassCastException: SqlLanguage cannot be cast to SqlLanguageDialect`（当天 9 次，3 次打成 SEVERE 且点名本插件），栈落在 `SqlParserDefinitionBase.createFile:90` ← `SingleRootFileViewProvider.getPsiInner` ← `FileManagerImpl.findFile` ← 预览预热的 `awaitPreviewPsiLanguage`。**成因**：四个自注册方言（DM / GaussDB / HighGo / Vastbase）此前只注册了 `<sql.dialect>`，没有为该语言注册 `<lang.parserDefinition>`——平台查 ParserDefinition 时沿语言链上溯，落到基语言 `SQL` 的那份（其 file node type 绑的是基类 `SqlLanguage`），`createFile` 里的 `(SqlLanguageDialect) getFileNodeType().getLanguage()` 强转必然失败，PSI 建不出来，`PsiManager.findFile` 返回 null，预热按 `PSI_UNAVAILABLE` 降级。平台内置方言 SQL / GenericSQL / SQL92 全是成对注册的，我们这四对少了后一半。**修复**：①新增 `sql/SqlFamilyParserDefinitions.kt`，为四个方言各补一个 ParserDefinition（file node type 绑本方言语言，lexer / parser / elementFactory 委托 `Sql92ParserDefinition`，与方言 `createTokensHelper` 的委托口径一致），注册面在 `database-optional.xml` 成对补齐；②`mapPreviewDialectBeforePsi` 增加映射前探测——目标语言的 ParserDefinition 若不在 SQL 方言族，这次就不映射（补全退 GenericSQL），不再拖垮整条预览；③`PsiManager.findFile` 两处调用包 `runCatching`，平台契约异常降为一条带栈 WARN，不再以 SEVERE 记到插件头上。**守卫**：`SqlDialectParserDefinitionPairingGuardTest` 静态校验「每个 `<sql.dialect>` 必有同名 `lang.parserDefinition`」，`PlatformSqlDialectRegistrationTest` 新增 DB 通道用例真建 PSI（摘掉任一条注册即红）
- **mapper XML 动态标签体内敲 `#`/`$` 不再自动补 `{}`（T-XmlBraceNested，演示录制实测）**：`ParamBraceTypedHandler.inStatementText` 只看一层 parent 且把「子标签体内正文」与「子标签标记区」混为一谈——`<where>` 下的 `<if>`、`<choose>` 下的 `<when>` 等真实 mapper 主流排版里敲 `#` 只落裸字符，功能全灭；光标落在语句标签自身属性区（`<select id="a|">`）还会误插。现改为「最近语句标签祖先（任意深度）+ 体内容孩子推导标记区」：体内正文与 `</if>` 右侧接管，起始标记区（含属性间隙）与结束标记区不接管。`ParamBraceTypedHandlerTest` 新增 5 用例（嵌套 if/when 体内、单层 if 体内、语句属性区、自闭合子标签之后）全绿，原 6 用例回归绿

### Changed
- **日志列表多行模式取源惰性化（T-PerfSweep29 券 01）**：脱敏开时 `displaySqlForList` 内部付 O(SQL 长) 全量词法打码，而缓存命中路径每帧重取源后整段丢弃——改为只在缓存未命中时取源，命中路径零取源
- **新增 14 方言三面对账守卫 `DialectCaptureCoverageTest`**：反衬出既有厂商对齐守卫是**前缀级判定**，挡得住整族静默、挡不住「只补 prepare 面」的半覆盖；MariaDB / SQLite 驱动固化进 agent 测试 classpath，字节层由可选 skip 升为硬断言（`StatementWeaverVendorCoverageTest` 14/14、`DialectCaptureCoverageTest` 3/3，skip=0）
- **三条真机验证链进测试面**：瀚高 / 海量 / 金仓三族驱动进主项目测试 classpath（仅测试面），`DialectDockerVerificationTest` 外部实例模式让插件渲染的 SQL 套件在真引擎真执行（瀚高 153 词 / 海量 201 词 / 金仓 118 词全 PASS）
- **增强捕获 agent 的宿主控制台输出改为默认静默（用户令「控制台 [SqlVisAgent] 输出有点多，只保留必要的」）**：原先每次挂载打一行 `attach retransform: matched/wove/...`、premain 打候选类数、每轮补挂各打一行、首条织入事件再打一行，日常噪音大于信息量。现分两级：诊断/进度行默认不打，仅 `-javaagent:…=logLevel=debug`（含 `verbose` / `trace`）时输出；真实降级与熔断必报，与级别无关——预算耗尽、kill switch、`getAllLoadedClasses` 失败、注册盲区（仅一次）、`PORT_ABANDONED`、install degraded、驱动名单预载失败。attach 汇总行额外保留「有问题就打」：`failed>0` 或 `predicateFailed>0` 时照常输出，全零静默（「本次 attach 命中多少」由 IDE 侧心跳的 `AgentAttachStats` 诊断行承载，不必占宿主控制台）。采集与上报链路零变化，静音只作用于宿主 stderr 诊断行

## [2026.10.30] - 2026-10-30

### Fixed
- **Mapper 双向跳转图标与同类 MyBatis 导航插件叠在同一行（T-MapperNavCoexistYield）**：装了 MyBatisCodeHelperPro 的工程里，mapper XML 的 `select` / `insert` / `update` / `delete` 标签行与 Mapper 接口方法行会出现两个跳转图标——一个是 v2026.10.28 合入的双向跳转，一个是对方自带的跳转箭头。根因是这两个 provider 只接了全局总闸（`showGutterIcon`）与按来源分组开关（`GutterGroups`），**没有任何同类插件共存判定**；而全仓原有的「第三方插件在位即让位」判定在 T-XmlGap W1 随注入区间互补一起废止了（那是注入/着色面的正解——在位 ≠ 覆盖，必须逐区间问），gutter 面的「同一行两个来源各画一个都合规、纪律是让位」这条一直缺实现。现补上：检测到同类 MyBatis 导航插件（当前登记 `com.ccnode.codegenerator`）处于启用状态时，这两个跳转图标不产出；其它 gutter（SQL 预览、注解 SQL、JPA/HQL、JDBC、Wrapper 链等）不受影响

- **方言冲突时预览头部的候选数据源证据丢失（回归，v2026.10.29 引入）**：结果已带上游算好的方言决策时，`withResolvedDialect` 仍要求「渲染方言也在场」才原样返回，于是 `dialectName == null` 的冲突/不可用决策被重算成兜底决策，按需查看的证据面从「候选标识：uuid-a, uuid-b」退化成「无精确绑定」。现改为**以上游决策为准**（决策在场即不重算，仅在决策知道方言名而渲染方言缺席时用该名字回填），候选证据与来源、置信度一并保留
### Added
- **设置项「与同类 MyBatis 导航插件共存时让出 Mapper 跳转图标」（默认开）**：关闭后即使对方在位也强制显示本插件图标；设置页在 gutter 分组开关同一区块，接入 IDE 设置搜索
- 探测走全反射（`PluginManagerCore.getPlugins()` → `PluginDescriptor.getPluginId()` / `isEnabled()`，`PluginId.getIdString()`），不静态引用 `PluginId` / `PluginManagerCore`（该组 API 在 2025.3~2026.2 有形态漂移）；任何反射失败按「不在位」处理并只 WARN 一次——不确定时不删功能。同类插件前缀登记面为列表，将来收更多同类插件只加前缀

## [2026.10.29] - 2026-10-29

### Added
- **方言推断的配置证据按模块收窄（T-DialectInferSmart）**：多模块项目各自连不同库、或测试资源用另一套库时，项目级全量共识会退化成「无共识」、整条推断落回 IDE 方言设置。现配置证据按来源模块收窄（模块内无结论才回落项目级），扫描排除测试资源目录（主库 PostgreSQL + 测试 H2 不再互相挤成无共识），并优先采用激活 profile（`spring.profiles.active` / `include`，支持 properties / YAML 缩进块 / 逗号与方括号列表；`${ENV:default}` 取默认值，`${ENV}` 与 `@maven@` 视为未知）；拿不到激活 profile 才回到全量共识

### Fixed
- **IDEA 2026.1.x 下插件让内置 MCP Server 对所有客户端不可用（T-Mcp261FilterContract，用户报障 P0）**：261 上启用 MCP Server 后，任何客户端 `initialize` 都拿到 HTTP 500（`/stream` 每次失败、`/sse` 建不起会话），`idea.log` 是同一句 `NullPointerException: Parameter specified as non-null is null ... CollectionsKt.addAll`。受影响的不止本插件的 11 个工具——平台 MCP Server 整体不可用，其他插件注册的工具一并消失，关掉插件里的 MCP 总开关也没用，只能卸载插件。根因是平台的工具过滤器接口在 261 上是另一套契约（`getFilters` 返回过滤器清单 + `modify`/`apply` 改写工具集合），而插件的全反射代理是按 2026.2 的 `applyFilters` 写的：261 调 `getFilters` 时落到兜底返回 null，平台紧接着把 null 当迭代器传给 `addAll`。现改为「先探测契约再注册」：`applyFilters` 形态（2026.2 / 2026.3）与 `getFilters` 形态（261.24374 起）各走对应实现，认不出的形态一律不注册；同时给代理的所有未知方法加按返回类型的空值兜底（集合 / Map / Flow / 原始类型绝不返回 null），实现体全程异常降级——即使下一条版本线再改契约，最坏结果是「门控不生效」，不会再让平台的 MCP 服务整体挂掉
- **定时任务等非 Web 线程下增强捕获的调用栈看不到项目代码（T-StackBizFrame）**：`@Scheduled` 一类调度线程产出的 SQL，日志位置列能指到业务文件，但栈摘要与调用栈弹层里一个项目帧都没有。根因是栈底锚点只认插件自有基础设施白名单，不含 `org.springframework.scheduling.*` / `io.micrometer.*`，非 Web 线程的穿透在第一帧就停住，锚点等于栈底，业务帧被挤出 8 帧窗口；且摘要与定位是两条独立判定，没有任何一致性约束。现锚点改三层判定（业务来源复用 `StackLocator` 判据 → 框架前缀穿透 → 字面兜底），源码定位帧成为摘要必含项（落在窗口外时单列一段，省略计数同步扣减）。展示面同步三处：弹层折叠名单补 JDBC 驱动族与 MyBatis logging/binding/reflection/type 等内部包、日志列表 meta 行的栈摘要先取景（头部全内部帧时跳到首个项目帧）再按原 120 字符契约截断、调用栈弹层标题附线程名（`scheduling-1` / `pool-2-thread-1` 一眼可辨）。顺带把业务帧判定从逐帧拼路径字符串改为直接判文件名，Web 形态省约 1.6µs/SQL。真机对拍（`ThreadPoolTaskScheduler` + 两层 `TransactionTemplate` + MyBatis + H2）：旧包摘要零项目帧，新包剩五个项目帧且锚点落在 `@Scheduled` 方法本身
- **预览的智能方言推断被非 SQL 数据源与日志还原链规避（T-DialectInferFix）**：Redis 一类非 SQL 数据源被当成方言候选、产出「未知」后整项目回落到 MySQL；日志/历史双击预览不携带本次执行方言，渲染与 PSI 映射一并落到 MySQL，PG 的合法列名 `signal` 被 MySQL 保留字表判成语法错。现候选只取 SQL 数据源（按平台 query language → DBMS 显示名 → URL 子协议精确比对）；日志/历史预览携带本次执行方言（旧条目按 `db:` 角标回填）；兜底不再硬编码 MySQL，新增 `PreviewDialectResolver` 统一渲染与 PSI 映射口径，PSI 预映射改为继承平台项目/全局 SQL 方言并清理历史 MySQL 映射；无 IDE 数据源时改按「配置 JDBC URL → 构建驱动坐标 → SQL 方言特征」的唯一共识再退一级到项目/全局设置，状态行显式标注来源
- **日志列表暂停态被新 SQL 顶动、关键字换行退化成单行**：手动滚动暂停后新 SQL 到达仍把正在看的内容往上顶（JList 没有滚动锚定，缓冲满载时每条新 SQL 淘汰头部一条、整屏上移一行）；显示模式为「关键字换行」时多数只显示单行（摘要 160 字内到不了 `FROM`，一个换行点都找不到）。现头部淘汰按被删行高上移视口、全量重建按条目身份复原且条目落在后续批次时逐拍重试；换行模式改为取完整还原 SQL 并按 4096 字符预算在空白边界截断；滚底判据抽成纯函数，程序性滚动与「位置变小」都不算用户手势，只有用户主动往底部滚动且到位才恢复跟随

### Changed
- **Mapper 双向跳转 gutter 判定门控与结果记忆（T-PerfSweep28-01）**：`MapperJavaToXmlLineMarkerProvider` 此前对每个打开 Java 文件的每个方法声明在 daemon 慢趟调一次 `MapperXmlLocator.locate`，无接口前置、无负结果缓存、命中也不早退。现加 `containingClass.isInterface` 前置、语句定位结果级 memo（正负都缓存，与文件清单同代失效），两个 Provider 接入总闸与 mapperXml 组闸
- **两处无上限缓存收口（T-PerfSweep28-03）**：`HibernateNamingConfigProbe` 缓存加 512 上限（写入单一守卫，超限整体清空再写）；`SqlPreviewService.activePreviewDialogs` 以 `Project` 强引用为键、项目关闭不摘除，改弱键映射后随 GC 摘除
- **字符串 SQL 方法 gutter 方法体引号预筛（T-PerfSweep28-04）**：`StringSqlMethodGutterLineMarkerProvider` 原在每个候选方法名叶子做一次方法体全子树遍历，改为先扫方法体文本是否含引号（字符串 SQL 必为字符串字面量，零分配单次扫描），精度 100%、子树遍历归零

## [2026.10.28] - 2026-10-28

### Added
- **Mapper 接口方法与 XML 语句双向跳转**：mapper XML 的 `select`/`insert`/`update`/`delete` 标签行与 Mapper 接口方法行各出 gutter 图标，点击互相跳转（XML→接口方法、接口方法→XML 语句）。按 `namespace` + 标签 `id` 解析目标，解析不到不显示图标，不猜同名方法
- **DDL 语句纳入类型着色与筛选（T-DdlTypeColor）**：`CREATE`/`ALTER`/`RENAME` 与 `DROP`/`TRUNCATE` 各成一档 StatementType，可分别勾选筛选（此前 DDL 无类型，勾「只看插入」等筛选时表现含糊）。着色复用增删色相，视觉区分靠**色条形态**——DDL 画虚线、DML 实心，不新增设置项
- **预览面板执行入口方言不一致改为放行（T-DialectGatePass）**：点「执行 SQL」时方言不一致不再弹阻断错误框，改为状态行信息提示、执行继续（与 2026.10.23 定案的「方言不影响最终执行」对齐）；文案前缀由「已阻止执行：」改为「方言不一致：」；重渲染失败等确实无法继续的路径仍走阻断

### Fixed
- **增强捕获把宿主连接换成 JDK 代理，致驱动实现类强转抛 CCE、应用起不来（T-ConnCastSafety，用户 P0）**：达梦工程报 `com.sun.proxy.$Proxy129 cannot be cast to dm.jdbc.driver.DmdbConnection`——agent 在驱动 `connect` 出口把真实连接替换成 `java.lang.reflect.Proxy`，而动态代理只能实现接口、永远无法伪装成驱动实现类，宿主任何 `(DmdbConnection) conn` 形式的强转必然抛 `ClassCastException`，且异常抛在宿主栈上、agent 的自吞拦不住。根因是构造性的，故采集红线升级为「绝不在宿主侧替换 JDBC 对象」：连接替换改为显式 opt-in（`-Dsqlvis.agent.wrapConnection=true`），出厂只登记连接 URL 并原样返回宿主对象；SQL 采集仍走语句面/prepare 面字节码织入（只插回调、不改对象身份，MySQL 家族/PG 与 openGauss/Oracle/SQL Server/H2/达梦全覆盖，attach 对存量池连接同样生效）。**绑定参数一并搬进织入通道**（`setXxx` 入口插桩 → 语句登记槽），连接代理关闭后参数照常可见、脱敏口径不变；同批修正 `execute()` 的 boolean 返回值被误装箱成 Integer 导致影响行数恒空的问题。并撤出达梦 connect 面织入（该出口在达梦上是已知 `VerifyError` 形态，premain 下会让驱动类定义失败、应用起不来；达梦已有语句面+prepare 面覆盖）。代价：语句实现类不在织入名单的驱动（GBASE 8s、部分 SQLite/HSQLDB 形态）默认不再产出事件，需自行打开上述属性并接受强转风险——「不让程序起不来」优先于覆盖面
- **执行控制台与预览绑定数据源不一致（T-ConsoleBind）**：预览头部显示「已绑定 A 库」、点执行却在 B 库的既有控制台上跑（实测现象是 `Unknown column` 一类只在 A 库存在的列报错），对数据源节点 Close All Sessions 也改不回来。根因两层：平台把 exec 文件的「文件→数据源」per-file 关联写死并短路 runner 枚举，插件侧的控制台复用又只按名字不按实际绑定身份。现复用判定升级为身份制（比对数据源 UUID），全链枚举前把 exec 文件的 forced 关联对齐到绑定目标，用户显式换源时清关联让选择器恢复全源列表
- **日志列表头部信息顺序与类名被截断（T-LogListHeader）**：恢复 2026.10.23 的头部顺序与形态——来源回到最后、显示完整文件名（带方括号与 `.java` 后缀，不剥不截），超宽时按顺序截断而非按优先级丢片段；同时修复「自动滚动关掉后无法恢复」
- **时间显示格式严格跟随设置**：此前头部行超宽会剥掉日期只留时刻，同一份配置在宽栏与窄栏显示成两种形态。现完全按设置里的 `logTimestampFormat` 输出，不再按宽度偷偷改格式
- **设置页切到具体方言后状态行不刷新（T-DialectLabelStale）**：把「数据库方言」从智能推断切到 Oracle 等具体方言时，副标题仍停在旧文案，要等面板重绘或 apply 才追上
- **MCP 审计上下文取消残留（T-PerfSweep27-04）**：工具协程被取消且 continuation 永不 resume 时审计条目滞留。改为写入点顺带同步清扫（过期窗 10 分钟 + 上限 64 条按启动时间移最旧），不采用 try/finally 包裹挂起调用的方案（会踩平台 `SpillingKt` 校验红线）
- **项目打开时的平台慢操作断言（T-SqlDialectPrewarm）**：日志工具窗首帧装配在 EDT 上取 SQL 文件类型高亮器，连带触发平台「文件→方言」映射的一次性延迟加载（逐条解析持久化路径），被平台记为 EDT 慢操作并把本插件归为 blame。现日志转 SQL 的结果区改用插件自研 SQL 高亮器（与预览面板/日志预览同一套配色），并把这处首查整体挪到后台线程、在装配面板之前完成（有界等待 300ms，超时照常装配）。功能与布局零变化；结果区配色随自研词法器变化：关键字按固定词表着色（`WITH`/`INTERVAL` 等方言词降为标识符）、表名与表别名独立成色、逗号点号并入运算符色，且「设置 → 编辑器 → 配色方案 → SQL」段的既有自定义不再作用于该区域

### Changed
- **日志头部行渲染缓存（T-PerfSweep27-01）**：头部静态片段（序号/时间/耗时/库/行数/来源）改为条目级缓存，可见格重绘不再重算，动态徽章（去重计数等）仍每次更新；单格预算 2.0ms → 1.0ms，实测约 0.08ms/格
- **实体解析缓存容量上限化（T-PerfSweep27-02）**：`EntityResolver` / `JpaEntityResolver` 两处静态缓存加 4096 上限（超限整体清空再写），关闭「配置签名或宿主锚点变化后旧键永不命中、也永不淘汰」的无上限累积
- **补全与 gutter 的判定前置（T-PerfSweep27-03）**：补全调试日志加开关门控，HqlGutter 的开关判定提到耗时计算之前


## [2026.10.26] - 2026-10-26

### Fixed
- **JAR/lib 模块实体的嵌入列命名宿主级联（T-EmbeddedIdentify）**：实体打包进依赖 JAR 或 lib 模块、该模块有自己的 resources 但没有命名配置时，嵌入列命名探测按实体所在模块收范围会判不出 → 列名丢嵌入前缀（`base_qty` ≠ 真库 `qty_base_qty`）。现按「实体所在模块 → 查询宿主模块」级联判定（HQL/JPQL 链自动生效），两档都判不出仍不回退工程级扫描——多模块聚合根打开时兄弟模块配置外溢的既有防护不变。另增嵌入列解析诊断日志（`[T-EmbeddedIdentify]` 前缀：命名档来源、嵌入列清单、展平降级 WARN）与 JAR 实体全链回归测试（真实模型 JAR 挂库根走 previewCustomDaoHql）。

## [2026.10.23] - 2026-10-23

### Added
- **DatabaseTools 非 UI 实际链修复（V178）**：纠正 DM 方言扩展的 DBMS 注册与单例实例契约、真实数据源配置的反射类包名。DM语言仍为Generic兼容能力，不宣称原生达梦parser。实际无连接平台fixture验证映射、SqlFile、UUID与session/console；显式scope无法证明缩窄时诚实降级，真实连接与GUI流程另验。
- **捕获融合的历史升级（O147）**：修复内存已 MERGED 但自动历史仍为首次低信息快照的问题；本次真实 JDK17/JDK8+MyBatis/JDBC/H2 对照先红后绿。采用有界追加修订注释，不原位覆盖文件，不改原始 SQL/参数/序号；处理融合回调先于存储回调、未知/删除文件、载荷预算和四读取入口一致。旧版读取器可能显示额外元数据注释；真实 IDE 控制台接管与源码点击仍待UI验收。
- **跨会话 EXPLAIN 计划历史（R90）**：复用应用级预览历史 XML 保存有界结构化快照，按项目、稳定数据源 UUID、方言、格式和实际 SQL 指纹隔离，基线选择只读不重跑查询。原始计划可能含业务值与凭据，保留开关独立默认关闭，设置页明示存储/清理边界，提交和结果回调双重检查授权；清历史阻止迟到回写。
- **AI 上下文 v2（R91）**：真实复制入口输出版本化诊断投影、匹配当前 SQL/实际目标的已取得计划摘要和真实静态表列计数，不主动执行 EXPLAIN、不调用网络/JDBC/MCP。未知或过期计划明确缺失；只保留白名单计划节点与数值，不附原计划条件/NOTICE。默认投影不可执行，也不保证替用户完成机密审查。
- **FieldFill 安全模拟（R92）**：CRUD/MP批量参数区补填充元信息和逐列模拟字面量输入，默认关闭、不执行用户 Handler。仅适配活跃 INSERT/UPDATE 写列，显式参数优先，WHERE条件/UPSERT不猜填；支持命名预设和独立清理，目标方言重渲染不使控件失联。
- **诊断审阅后反馈（R94）**：分享窗口新增诊断反馈草稿，默认隐藏 SQL 值、注释、参数名与标识符，不附参数、路径、原始计划或附件；不支持的引号形式省略 SQL，绝不退回原文。用户可删段、编辑最终正文，在目的地与 16 KiB UTF-8 预算明确后逐次同意提交；编辑或失败重试均需重新同意，仍使用既有官网公开需求池接口。仅验证 fake sender 接线，本轮未实际上传诊断。
- **预览方言来源与执行目标分层校验（O-145，第十九轮续实施）**：注解/mapper XML 在真实 SQL PSI 可用时尝试读取 IDEA provider 与有效方言；真实平台复验表明厂商候选不等于解析作用域，明确配置却无法可靠解析时降级为不可用，不标STRONG、不取第一数据源；预览结果的来源、置信度与候选 UUID 可在面板按需查看。实际选定的数据源在 session attach 前、原生控制台提交前分别核对；手动冲突和未知写/EXPLAIN 阻断，能无损重渲染的自动模式要求先复核再执行。模块绑定只在执行闸通过后学习数据源 UUID，项目页可清除；原始日志查询未知方言须确认。当前只有 headless/跨版签名和定向证据，真实 IDE/数据库行为尚未验收。
- **本地持久数据分离清理（第十九轮 P1）**：设置页可打开捕获历史目录（不自动删除文件），或分别确认清除预览 SQL 历史与参数历史/预设；参数清理会使已打开面板的旧缓存及迟到写回失效，不会连带删除预览历史的参数快照。
- **预览执行按数据源方言出 Runner（O-136）**：预览面板点执行时，草稿 SQL 的方言不再写死 MySQL——按目标数据源（上次使用→显示名→默认）路由平台方言（平台 DAS `findSqlDialect` 优先、插件 URL 推断兜底、皆缺诚实保持 MySQL 零回归）；方言匹配集非全部数据源时平台返回的「All」组 Runner 自动展开子项去重（达梦等此前被死组项挡住不可选）；方言与在册数据源不匹配导致执行不可用时给出二分归因文案（方言 id＋可行动清单）。多语句脚本与预览链（高亮/注释前缀）行为零变更
- **性能快件批二/三道齐落（T-PerfSweep D31）**：**道 A** 历史检索扫描环三合一重写——文件名倒序（截断丢旧不丢新）＋条目粒度封顶边读边滤（内存只驻命中集）＋「名字日期＋mtime 双旧」零 IO 预跳过；为此在 `SqlLogFileReader` 新增 `forEachEntry` 逐条迭代器（V47 前提，旧接口全保）。**道 B** 参数预设缓存改**桶外单把粗锁**保全部 accessOrder LinkedHashMap 桶（禁 CHM/读写锁——读改结构会丢 LRU 语义）＋`activeScheme` 改 `@Volatile`＋方案名列表去除中间分配。**道 C** 杂件包七件（控制台桥 methodCache 容量上限 64／三处现场 Regex 提单例／SqlDiffer LCS 千行护栏超限降级并排（R31「恰两条可用」契约不变）／ShardingSphere 折叠判长改累积长度计数／「日志转 SQL」剪贴板按钮退役 enabled 探针（点击空剪贴板走轻提示）／注册前置 `@Volatile registered` 短路）＋**F58 逐行 token 单次提取**（唯一动逐行热路径件，独立提交可单独回滚）＋搭车九件（绑定指示行取名链 Method 缓存／CriteriaQuery gutter 缓存按 file 键＋体量护栏／WrapperAnchorDetector 行文本一次取／dsName 反射缓存／织入归属链 `getMethod` 按类缓存／StatementRegistry 按 stmt 身份分桶／列表重建补完保留分批／SqlPreviewService 现场 Regex 提常量（附源码守卫）／showFileList 清 pendingEntries）
- **历史耗时回填结构指纹兜底（R54）**：精确匹配优先、零回退；未命中时落「结构指纹同键中位数」——解 O-108「历史耗时回填默认 `?` 空转」（`?` 占位与实值已归一为同一 token）
- **展示/导出链字面量脱敏（R60）**：新增 `DisplayMasker`（规则与增强捕获侧采集脱敏逐条等价）覆盖**四链**——SQL 日志列表（含多行片段缓存键补脱敏位）、单击预览浮层、历史/日志导出（CSV/TSV/TXT）、MCP `sqlv_render_logs`；设置页「展示脱敏」与 MCP 面「脱敏字面量」**双开关默认关**（不改既有用户观感）
- **AI 上下文复制（R37，选择性脱敏）**：预览面板「更多」菜单新增「复制为 AI 上下文」——输出块含来源/方言、按既有规则识别并参数化的敏感字面量与打码计数。非命中规则的普通 SQL 字符串仍可能保留原文（现有测试正对照保留 `name = 'tom'`），因此复制到外部 AI 前必须由用户自行检查和删改；不承诺整个上下文无机密，也不自动上传。
- **更新失败可诊断化（R62）**：检查更新失败区分「网络不通／更新通道 404／已是最新」三态（HTTP 状态码分层，非 404 错误带状态码诚实降级）；404 态给出 Marketplace＋Gitee Releases 兜底链接行
- **历史参数快照回预览（R51）**：历史条目落参数键值快照，从历史召回（recall）时把快照回填参数面板（回落链＝参数缓存优先、历史快照兜底；预览 flush 同步回写最新匹配条目）——旧历史文件零迁移（反序列化缺省空 Map），解 O-105 余半「历史无参数快照/无回预览桥」
- **EXPLAIN 执行计划跨次对比（R61）**：同一会话内两次 EXPLAIN 结果做树对齐 diff（cost/rows 变化标注）；节点稳定标识＝结构路径＋同型节点出现序（兄弟增删不串位）；MySQL/MariaDB 表格族与 PG/KingBase JSON 族可比，Oracle/SQL Server 文本计划诚实降级为不可比
- **回放脚本导出（R36）**：预览「更多」菜单新增「导出回放脚本」——参数已填回的可执行 `.sql`（语句切分感知 BEGIN/END 与引号内分号，逐条补尾分号）；事务包裹可选，新增 `Dialect.transactionBegin` 能力面（H2/SQLite 真引擎实测 `BEGIN` 语义成立，按官方文法逐方言对齐，Oracle/DM 保守判无并禁用勾选）
- **捕获双通道状态可见化＋暂停入口（R53）**：SQL 日志面板常驻状态栏展示两通道状态（已挂载/已收事件数/暂停中/总开关关）＋暂停/恢复动作；暂停语义＝「只停增强 agent 入队、控制台通道照常」（暂停≠关闭，连接与 CONFIG 回执链不动），与 24h 冷却/总开关三态互不干扰
- **Wrapper 布尔条件求值探镜（R49）**：Wrapper 条件行尾标注布尔首参求值三态——字面量 true「恒真」／false「恒假」／运行时占位符「恒真·缺省」（缺省 true 与求值 true 分开，防「缺省当求值」误读）；纯只读探针，渲染零变更
- **阶段二合并批六件**：**R45** EXPLAIN 执行计划体检（rows 估算独立规则＋体检规则清单）／**R48** MetaObjectHandler 自动填充仿真（`@TableField(fill=…)` 经 CRUD 生成链贯通到角标数据面；填充列默认勾选态不变）／**R52** 方言能力矩阵＋执行前自检（矩阵读 `Dialect` 接口真值防伪能力，确认弹窗按缺口追加发现行）／**R46** 执行前 Schema 校验（未识别列＋did-you-mean；表存在性不可零成本判定故只校验已预热表列，fail-open 不误报）／**R42** DML 影响面预演（UPDATE/DELETE 执行前只读 COUNT 试算，MCP 写护栏联动）／**R50** 一键诊断报告（五段：SQL+参数/性能规则/EXPLAIN 建议/无界写/回滚预案＋方言能力，Markdown 复制与自包含 HTML 导出）
- **参数预设与参数历史按声明方法隔离（T-PresetMethodScope）**：预设、参数历史与最近参数按「声明方法的签名」分桶，同名预设不再跨方法互相覆盖；从历史召回只回填到原方法，切到别的方法不再串味。
- **参数预设永久绑定方法（T-PresetMethodBinding）**：预设保存时记住所属方法，之后改写 SQL 文本（换参数名、调整结构）仍按方法命中，不再因文本指纹变化丢预设；同一方法的多条预设互不覆盖。
- **预览只读旁路（T-PreviewSideQuery）**：预估影响行数、EXPLAIN 与回滚快照查询改走只读旁路，不再替换预览编辑器里的 SQL；EXPLAIN 结果改为非模态对话框，执行视图新增「返回预览」，影响行数结果改为顶部横幅并支持「复制 SQL 并关闭」（UI-034）。
- **回滚快照双态与 CSV 编辑器（UI-036/UI-041）**：快照查询结果支持表格/文本双态切换与列宽调整，可在 IDEA 原生 CSV 编辑器中打开；快照查询没有数据源时直接弹选择器并自动重试（UI-037），预览的 INSERT 仍可一键推导逆向 DELETE。
- **方言闸门阻断态就地修复入口（T-DialectGateUx / UI-040）**：预览结果行在方言阻断时给出「切换数据源」「方言设置」两个链接，切源后重试、改完方言后按目标方言重渲染；绑定数据源后自动按新方言重渲染并重试。
- **预览错列 Schema 标注（UI025）**：预览 SQL 中无法解析的列标红波浪线并在悬停时给出建议；日志条目预览回落到面板已确定的数据源目标，不再借用其他连接的表列。
- **执行前限定目标 Schema 预检（UI023）**：预览真实执行入口在提交前校验目标 Schema 与执行目标，拒绝 CTE、`DELETE ... USING` 等歧义形态，缓存按精确目标隔离。
- **历史列表直达末条**：工具栏新增动作，一次跳到当前过滤结果的最后一条，长列表不再靠滚。
- **FieldFill 安全模拟面板**：CRUD/MP 批量参数区展示填充元信息与逐列模拟值，`[fill=…]` 角标与字段名同行，模拟值优先于普通输入框（普通框置灰），模拟值行只在勾选安全模拟时出现。
- **复制 SQL 并关闭（UI-042/UI-043/UI-044）**：预览面板底部新增蓝色主行动按钮，一次复制当前 SQL 并关闭面板；按钮按平台 LAF 绘制，复制后的通知不再附带「关闭 SQL 面板」动作。
- **插件设置接入 IDE 自带设置搜索（T-SettingsSearchA）**：运行期注册 `search.optionContributor` EP，把插件设置项喂进 IDE 的设置搜索索引——在 `Settings` 搜索框里搜「脱敏」「预设」「FieldFill」等关键词可直接定位到对应设置项，不再只能靠逐页翻。索引与页内搜索共用同一份 `ALL_SEARCHABLE_FIELDS` 数据源，两套搜索天然同步；9 个既有设置类一行未改（平台 `ConfigurableWrapper` 本身实现 `SearchableConfigurable` 且 `getId()` 优先返回 EP id）。当前索引按插件语言生成，英文词条不命中中文界面。
- **页内搜索补登记「展示与导出脱敏」（T-SettingsSearchB）**：此前在设置页内搜索「脱敏 / 展示 / 导出 / 打码」都翻不到该开关，已补进索引，并立面板-索引配对守卫（白名单逐条留痕，含既有 21 项未索引开关台账）。

### Changed
- **增强捕获暂停按钮临时隐藏（T-AgentPauseVisibility，方案 B）**：增强捕获已默认开启，暂停/恢复按钮在应用未运行时没有可暂停对象，并与捕捉按钮形成播放/暂停误读；先整体隐藏，动作对象保留在工具栏组内（能力代码不删）。暂停 agent 通道的 UI 入口暂时不可达，关闭总开关仍回落控制台；恢复路径为方案 A（agent 挂载或暂停态才显示）或状态栏/右键菜单入口。
- **增强捕获默认开启且不再弹注入确认（T-EnhancedCaptureDefaultOn）**：总开关默认开启，打开即授权——项目打开、首次 Run、进程出现、设置页勾选、缺源码引导五条路径均不再弹确认框；移除 24 小时拒绝冷却、重新授权按钮与「未授权」状态行。旧配置里的 `confirmed=false` / 拒绝时刻在加载时静默归一，用户显式关闭的开关保持关闭。设置页开关与 tooltip 继续说明采集范围、数据留本机与可随时关闭；JDK 21+ 动态挂载告警仍属预期。
- **Wrapper 与 JPA/HQL 预览按来源文件推断方言（O-145）**：Wrapper 在没有真实 SQL 注入时仍参考宿主文件的 IDEA 有效方言，同一方言贯穿分页 COUNT 与主 SQL；Java JPQL/HQL 命名查询按定义处文件取来源，同名定义歧义不猜；Criteria、native、hbm XML、Specification、QBE 与 Procedure 也以真实宿主文件作不含 URL 的来源快照，hbm 同名异文时拒绝任取第一条 SQL。旧日志/历史不含精确 JDBC URL，不能由脱敏库标反推执行时方言；真实 IDE/数据库验证仍待完成。
- **XML mapper 预览按语句来源判方言（O-145 W1/W2）**：动作与 gutter 把原 XML 文件、当前语句和有效光标交给瞬态来源解析；只采纳真正 DatabaseTools SQL 注入，自研 MpSqlMapper 不冒充。多注入不取首个，按来源作用域的有效方言渲染并模拟分页；纯文本预览及无来源时保持原回退。
- **底部快速预览接入展示脱敏（R60，T-SqlListPreviewInteraction 合流）**：已发布的单击选择、底部连续预览与草稿固定交互保留；dev 的日志与历史底部预览继续服从展示脱敏开关，双击完整预览与多选复制保持原样。
- **工具栏图标语义统一（T-ToolbarIconSemantics）**：四个页签统一为插件自带 SVG 图标（预览/滚底/导出跨页一致），消除 243 与 262 平台的图标形态差异；工具窗窄宽溢出交回平台处理。
- **分发包许可与依赖合规**：LICENSE 与 THIRD-PARTY-NOTICES 随包分发（插件目录与主 jar `META-INF/` 双落位）；排除 JSqlParser 误带的 jmh-core / jopt-simple / commons-math3 三件套，分发 zip 约减 20.8%，运行期 `lib/` 只保留 jsqlparser 与主 jar。

### Fixed
- **方言冲突不再阻断执行（8619a3af）**：用户定案「方言不能影响最终的执行，哪怕方言是错的，手动选了数据源可以提示不一致，但要能成功执行」。`MANUAL_CONFLICT` / `RERENDER_UNAVAILABLE` 从「红字 + 阻断」改为「红字 + 放行」——两边方言都已知时，冲突只是渲染来源与目标库不一致，交给数据库自己报语法错是最准确的反馈。**边界保留阻断**：`TARGET_UNKNOWN_BLOCK` / `RENDER_UNKNOWN_BLOCK`（有一边方言未知，写操作可能把 PG 语法打到 MySQL 库上，属无从判断而非判断出冲突）。另修报错文案：`runners` 为空时此前只从目标源反推方言，出现「预览写着方言 PostgreSQL、文案却说没有与 MySQL 匹配的数据源」的自相矛盾，现优先用渲染方言。
- **Runner 枚举为空时按目标方言重映射再枚举（e7a27700）**：平台按 exec 文件已映射的 SQL 方言筛 runner，数据源在平台侧没建好方言映射时一条都筛不出（`runners=0`），但数据源其实是连着的。现 `runners` 为空时把 exec 文件重映射到目标数据源方言再枚举一次，命中即递归回同一分派逻辑——控制台 / 结果表 / 审计全部复用既有链路，不新建执行通道；重映射后仍为空才落既有红条。
- **执行计划取源与换源十二轮问题收口（T-DialectInferPollution / T-ExplainFailUx / T-ExplainSwitchNative / T-ExplainConsoleFirst）**：方言闸门重渲染后自动重提交、直送链取源接 last-used 回落；按表归属路由选源（表不在候选源即自动改取持有该表的源）；按模块学习归属，冲突不猜，消掉跨模块错源执行；排队执行意图自有有界结算，缓存热零命中时引导选择；选错源不再弹模态，改就地横幅引导换源；换源交还平台原生 `Data Sources` 工具栏。最终形态收回到预览窗内嵌原生控制台，插件不选源不筛不猜，并偿还 `1a1cf724` 的技术债——新增 `previewSqlForReadonly()` 让五处只读动作读预览快照，根治执行视图下取词漂移成 EXPLAIN 语句。另修「启用结构化并重试」推荐通知每次执行计划都弹、点一次即永久点亮开关的问题，改为只提示一次。
- **Unknown column 按跨源证据升格为「选错数据源」提示（27429da6）**：`Unknown column` 此前一律被排除在「选错数据源」之外——对拼错列名成立，对「同名表不同列集」漏判（用户实测 `[42S22][1054] Unknown column 'first_name' in 'field list'`，上下文三处读数全是 `mp_demo`：源没选错，错的是「SQL 与库」这一对）。新增 `CrossSourceColumnEvidence` 纯判定（零 IDE 依赖、零连接），三条同时成立才升格：①错误文本能解析出具体列名；②当前源同名表**确证**没有该列（缓存未热＝无从证明，不升格）；③存在另一在籍源、其同名表带该列。第③条把「拼错列名」（任何源都没有 → 照旧只报错）与「源选错」（另一源确实有 → 提示换源）分开，宁可漏判不可误判。
- **上次使用的数据源按模块隔离（T-ModuleScopedLastUsed）**：三层记忆（活控制台 > 模块级 > 项目级兜底），多模块工程不再串用其他模块的数据源；指示行文案区分「本模块上次使用」；`moduleKey` 缺失必须回落项目级。沙盒验收抓出并修复「用兜底读取的返回值反推命中层级」恒为真的误判——改为直接读模块级键本身。
- **SQL 日志工具栏动作组改走 BGT（T-SqlLogToolbarEdt）**：动作组与 11 个动作逐个声明 BGT，消除每次抢占 EDT 3.1~4.0 秒的告警；`currentSortLabel` 去分配改静态查表，实测 20 万次 38.1s → 5.8s（6.6x）。
- **exec 预热改异步不阻塞 EDT**：执行文档预热不再占用编辑线程。
- **预览降级横幅按原因分型与宽限期静默（T-DegradedPreviewUx）**：首开预热仅超 500ms 预算时就挂红色「本次项目内临时文件不可用」横幅，而延迟产物通常数秒内自动换装——现超时改为 3 秒宽限期静默（期间恢复则横幅一次都不出现），只有硬失败才立即披露并写明原因；降级横幅改提示色、单行正文 + 悬停补充说明。降级态改参数/勾选条件的重渲染已在 headless 验证（UI-022 沙盒复验待做）。
- **Kotlin Wrapper 主动预览不再静默无响应（第十九轮可信预览）**：不可可靠推断实体表、列和值时继续隐藏 gutter 假入口；用户主动使用 Convert to SQL/快捷键压在已识别链上时，改为非模态说明限制并明确不生成猜测 SQL。选择区同样只在实际命中 Kotlin Wrapper 行时提示，文件其他位置的链不会误触发；插件描述同步收窄 Java/Kotlin 通用声明。
- **Wrapper 服务链实体未知时的提示回归（O-145）**：新增 Kotlin 无表降级分支时误把既有服务链的具体说明缩成通用提示；恢复“无法推断实体表”的原有文案，Kotlin 源码单独给出降级说明，不生成猜测 SQL。五片门禁前置 shard3 曾因此失败，修复后相关两类定向 72/0/0；完整五片需重跑。
- **MCP 禁用工具的直接调用门（第十九轮 P1）**：除工具列表过滤外，十一项工具共用的执行入口在运行前重新检查总开关和单工具开关；外部会话即使记住工具名也不能绕过禁用设置。禁用返回可读的 `TOOL_DISABLED` 错误，不执行工具逻辑；headless 直接调用测试已先红后绿，真实外部客户端请求待验。
- **预览方言载体与能力提示（O-145 W4/W5）**：无动态条件的 JPA/XML、普通 CRUD 与批量模型此前已按目标方言生成 SQL，却在面板/EXPLAIN 或临时 PSI 映射时被当成 MySQL；现统一保留生成方言，平台缺对应方言时临时 PSI 退到 GenericSQL。方言能力矩阵原 tooltip 只有无消费的表达式，现实际接入悬停说明；均有定向与反向守卫，真机显示待验。
- **EasyQuery 侧布尔标志语义与 Wrapper 侧统一（R49 收口）**：`eq(true, …)` 这类字面量 true 此前在 EasyQuery 解析链被折叠成「无标志」（`flagSource=null`），而同一条表达式在 QueryWrapper 链携带 `"true"`——两条链渲染与标注不一致（R49 探镜在 EasyQuery 侧不标注）。现两侧统一为携带源码文本，`null` 归还「非布尔重载」单一语义
- **「更多」菜单契约守卫同步（R36/R37/R42 增项）**：预览顶栏菜单契约断言从五项补齐为八项（回滚 SQL/导入参数/差异对比/分享/导出可移植 SQL/导出回放脚本/复制为 AI 上下文/DML 影响面），并把新增项一并纳入「不得直显」的折叠断言
- **源码守卫元登记（F84 配套）**：新增的「函数体内现场 Regex」源码守卫补进守卫元登记表（此前整体脱离自证覆盖率扫描面）
- **UI 走查批次修复 · 预览与执行（UI-001~UI-041）**：设置页列宽污染（UI-001）；EXPLAIN 历史基线改为双语可读来源与本地时间（UI-002）；准备阶段取消与排队替代请求补齐终态、用户交互超时不再被当作失败（UI-014）；原生控制台视图随项目关闭正确释放、取消时致命错误照常透传（UI-016）；INSERT 列名与值对位修复（UI-021）；结构化执行计划不可用时直接弹数据源选择器并自动重试（UI-030）；执行计划对话框取消按钮跟随插件语言、无数据源直达 Database 工具窗口（UI-035）；影响面预演取消数据源选择后解除 loading、不可试算时覆盖旧的内联结果（UI-031/UI-034）
- **UI 走查批次修复 · 日志与历史（UI-004~UI-026）**：历史页首次进入自动加载已有文件（UI-004）；兼容 ShardingSphere 5.5.2 参数日志并保留原始 Logic/Actual 配对、同结构计数与执行去重分开（UI-008/UI-013）；历史搜索非法正则显式反馈、区分无匹配与空文件（UI-009）；手动浏览后的滚底状态与「滚到底部」恢复（UI-012）；跨方法另存同名预设不再被全局查重拒绝（UI-017）；仅真实提交回执才更新回滚留痕与横幅（UI-020）；存储操作按钮宽度与英文设置页横向溢出修复（UI-024/UI-026）；日志时间拒绝跨签名借时，也不给无时间日志伪造时间
- **UI 走查批次修复 · 转换与捕获（UI-005~UI-010）**：SQL 反向生成聚合投影整链回落并合并 select、双引号表名不再进入 Java 泛型类名、无实体时 QueryWrapper 输出保持兼容（UI-005）；FieldFill 参数区左对齐与窄栏多行布局（UI-006）；增强捕获统一排除 IDE 与构建辅助 JVM（UI-007）；SQL 转 Java 淘汰过期异步回调并隔离解析缓存（UI-010）
- **MCP 与路径细节修复**：`sqlv_perf_advice` 的 missing_where 大小写误报修正（T-McpPerfWhereCase）；MCP 设置页区分「声明」与「已注册可调用」；MCP 保留反射驱动异常消息与错误位置；识别 POSIX 绝对路径并按真实路径限制项目范围
- **预览与转换零碎修复**：SQL 片段入口支持字符串拼接实参并按序登记占位符来源（UI-038/UI-039），补齐 select/first/around/UNION/LIMIT 的片段占位符来源；精简 SQL 快捷模板接入右键菜单；首次召回 foreach 快照时同步 SQL 展开长度；日志转 SQL 按提交回执区分取消与阻断，不再提前提示成功；SQL 快捷模板先做单表标识符校验再提交
- **执行链生命周期**：exec 预暖链与文档写全链挂项目 dispose 生命周期守卫，文档写零窗口化，消除门禁冲突与项目关闭后的迟到写入
- **导航工具栏测试访问器绕过 override-only API**：`HistorySqlLogPanel` 的测试缝不再在生产字节码里调用 `ActionGroup.getChildren`，改为只暴露动作组、由测试侧取子项；插件校验报告的 override-only 用法由 1 项归零
- **模块身份解析改用公开 API**：`ModuleIdentityResolver` 不再调用 `Module.getModuleFilePath`（`@Internal`），改走公开的 `ModuleUtilCore.getModuleDirPath`，「目录 + 模块名」作模块身份键（`ModuleKeySource.MODULE_DIR`）；插件校验报告的 internal API 用法由 1 项归零
- **SQL 转 Java 条件组与逻辑删除（T-ReverseGroupLogicDelete）**：`or()` 不再被后续 `and(...)` 静默吞掉，嵌套条件组保留 `NOT`，逻辑删除列不再重复生成 `AND deleted = 0`（此前 MP 注入的默认条件被当成手写条件重复输出）
- **SQL 转 Java 类选择字段（UI-045）**：类名输入框描边与圆角改用平台口径（2px 描边 + 贝塞尔圆角），消除与原生输入框的观感差异
- **增强捕获与第三方 agent 共存导致目标 JVM 无法启动（T-JRebelPremainCrash）**：用户同时开启增强捕获与 JRebel 启动器后，目标应用以 `FATAL ERROR in native method: processing of -javaagent failed, processJavaStart failed` 直接起不来——`retransformLoadedDrivers` 的名单谓词位于 try 之外，第三方 agent 接管 premain 类加载后重定位 ASM 不可见，谓词触发织入器类初始化时抛 `NoClassDefFoundError`（另一种加载器形态为 `ClassCircularityError`），异常穿出 `premain` 即终止宿主启动。现在 premain/agentmain 双入口统一做失败兜底（捕 `Throwable`，含 `Error`），降级后不写在线标记以便运行期 attach 仍可重试，并在 stderr 留一行降级说明；名单判定与 ASM 解耦（登记表上提为独立类），使「查名字」不再要求 ASM 可解析，异常场景下增强能力不丢。插件侧新增 premain 未按时回连的降级感知与一次性提示，回落运行期挂载。已在 Corretto 21.0.12.1 上用真实 agent 产物验证修复前后对照（修复前同形态必然致命，修复后进程正常启动、逐类失败被计数拦下）；未复刻用户 JRebel 的具体转发路径，未在真实 IDE 工程端到端验收。
- **设置页能力矩阵的 MCP 工具数停留十工具**：实际为十一个，落地页文案已修正。
- **预览错列标注会话未注册进 Disposer 树致 IDE 退出内存泄漏告警（ebfaf73f）**：关闭 IDE 时报 24 条 `Memory leak detected`，全部指向 `PreviewSchemaHighlighter$Session`——Session（Disposable）从未注册进 Disposer 树，其内部 Alarm 以它为 parentDisposable，平台把这条孤儿分支挂到 ROOT_DISPOSABLE 下、退出时不 dispose。现 install 以 `editor.project` 为属主 `Disposer.tryRegister`（项目关闭即兜底回收），Session 自带可判定的 disposed 标志（243 的 `Disposable` 无 `isDisposed` 不能 override），uninstall 改走树感知 `Disposer.dispose`。
- **jar 内宿主叠加工程同 FQN 影子实体导致实体不可解析（T-ShadowEntityResolve）**：用户方法、HQL、实体类都在 jar 里，工程下又新增一个同包名同类名的类（字段有差异）时，预览降级为 `task.*` 并提示「实体名有多个同名候选」。现按模块依赖方向与源码形态仲裁：同 FQN 两份都判为工程内容时按源码形态收窄（jar 位于 `resources/lib` 等），跨模块同名按依赖方向选宿主模块，jar 内宿主仍可正常判定；workspace 形态下宿主作用域零候选时不再直接判不可解析。jar 以 sources jar 附带与反编译视图两种形态都覆盖。
- **结构化执行计划的基线下拉被拉伸到整屏宽（d068a5ef）**：EXPLAIN 结果视图里基线下拉在纵向 BoxLayout 下被拉到容器最大宽度，现按内容定宽。
- **结构化执行计划未存密码时交平台原生密码框（T-ExplainPwdPrompt）**：数据源未存密码时点「执行计划」只出红字 `Access denied (using password: NO)`、不弹 IDE 原生密码框——根因是 `McpDbExecutor` 建连硬编码 `setAskPassword(false)`（MCP 零弹窗红线），面板 EXPLAIN 与预估行数旁路切到该通道时被连坐。现 `askPassword` 改为**必填**参数，编译期强迫每个调用点按通道表态：面板执行计划与只读旁路传 `true`（弹原生框），MCP 工具仍 `false`（零弹窗红线原样）。失败按 AUTH / CANCELLED / OTHER 分型：认证失败附「补存密码」指引且不再回退直送，密码框 Esc 取消只轻通知绝不自动重试，其他维持既有回退。
- **EXPLAIN 真绑定缺失时回落上次使用数据源（d72d6f2a）**：结构化执行计划在真绑定缺失时被方言路由的空 Runner 阻断，现回落上次使用的数据源取源。
- **参数未回填不再回退直送（1bed57bc）**：消掉误导性的「未绑定数据源」红字框。
- **认证失败改轻通知（bd9ac4f0）**：Abort 后不再弹红字模态框二次打断。
- **premain 暂停恢复无界 join 挂死（48049395）**：accept 循环改代际让位 + resume 加有界预算兜底，消除 75 分钟挂死。
- **预览执行链三组平台内部告警收口（9809a5b7）**：EDT 读盘慢操作断言、裸池线程缺进度上下文、Disposer 二次摘监听三组 SEVERE 归因修复；用户侧表现为执行计划→选源→关面板的会话不再刷内部错误。

## [2026.10.16] - 2026-10-16

### Added

- **库内「非常规命名」实体的反查：后台扫描 + 显式触发（T-JarEmbedded 优化方案 1+2）**：依赖 JAR 里的实体若类名与表名约定不符（如 `LegacyBooking` ↔ `t_booking`），只能靠 `@TableName` 认出，而这需要扫全库类——直接挂在「按表名找实体」这条路径上会拖慢最常见的「表名没有对应实体」场景。现在该扫描挪到**后台、每个项目结构版本一次**（结果落项目级缓存；改源码正文不作废，依赖/模块变化才失效；本次转换先按字符串列名回落，下一次反查即命中），且**只认 `@TableName`**——不再回落到「按类名推断表名」，因为那对任何类名都能推出非空表名，会把整条 classpath（含 JDK）的类全建成「表」（实测只挂 JDK 就有 2 万条目、单趟 4.4 秒）。扫描按每 500 个短名一片、每片一个独立读动作，**片间真正释放读锁**，因此不会像整趟持锁那样冻住打字（实测写动作最大等待 5.5 秒 → 158~286 毫秒）。设置页「代码生成」组新增开关「后台扫描依赖库以反查实体」（默认开，可关）；关掉后可在实体选择弹窗用新增的「在依赖库中查找」按钮**显式触发**一次（扫完就地刷新各表候选、保留已选）。四道闸（设置开关 / 每个结构版本一次 / 冷却窗口取「配置值与上趟耗时」的较大者 / 全局在途上限）与「按数据源校正列名」的后台预热同款；并新增源码守卫 `FullScanCancelGuardTest`，钉住「全量短名扫描必须可取消、且不得被外层读动作包住」——20261008 真机冻结事故（T-GutterDupFreeze）正是这个形态，此前仓内没有守卫覆盖它
- **SQL 日志与历史列表更易读（T-SqlListNativeVisual，O-146）**：SQL 语法色改为跟随 IDEA 编辑器配色，列表、底部预览和自建 SQL 预览使用同一组高亮键；默认显示仍是关键字换行（与以往一致，最多三行并标注剩余行数，便于扫读 SQL 大致形态）；长来源与 SQL 按窗口宽度省略，列表不再横向滚动。工具栏动作全部直达（不设自建「更多」菜单，窄侧栏由平台自动折叠、悬停即可看到全部动作）；排序方式并入左侧按钮组并以排序图标呈现，窄侧栏下随组一起折叠，当前方式见悬停提示与菜单选中态；格式化模式仍可看完整 SQL，复制和预览不受省略影响。
- **调用栈业务帧优先与摘要入口（T-StackFramesFold）**：预览中的静态调用栈优先呈现可识别的业务帧，相邻内部调用折成可展开的段；采集时省略的帧明确标示，不伪装为可展开内容。改进深栈采样对部分业务入口帧的保留，调用栈摘要也可单击打开弹层；原文复制与逐帧跳转保留。跨线程或原快照未采到的帧不能凭展示恢复。
- **SQL 日志交流群入口（T-SqlLogCommunityDialog）**：工具栏新增「加入交流群」，原生弹框并排展示作者微信和交流群说明；二维码在打开时异步从官网获取，加载失败可从弹框打开官网交流页。

### Changed

- **仓库首页 README 更新**：按官网首页的八模块顺序组织演示（Wrapper 预览、SQL 日志、源码溯源、SQL → Java、CRUD、XML、JPA / Hibernate、MCP），动图与联系二维码改为官网稳定 URL，避免维护两份素材；补充新版日志交互、历史检索与导出、参数预设、XML 编辑辅助及 11 个 MCP 工具，精简重复配置说明并链接在线文档；纠正回滚预案、热挂载、离线通信与外部 AI 数据流的能力边界。
- **SQL 日志与历史列表预览交互（T-SqlListPreviewInteraction）**：单击只选中，不再弹出遮挡列表的轻预览；日志与历史二级列表通过“快速预览”图标开启默认收起的底部预览区，选中下一条即可连续查看；分隔条随 IDE 主题显示，不再出现深色主题白边。临时修改 SQL 时保留当前编辑内容，恢复原文后继续跟随；首次单击会出现一次不抢焦点的入口提示。双击完整预览、列表多选复制保持原样。
- **SQL 日志尾部跟随与排序按钮（T-SqlLogTailFollow，O-148）**：默认仍跟随最新 SQL；手动滚轮、拖动滚动条或键盘浏览后暂停自动滚底；点击「滚动到底部」恢复，清空列表也会开始新一轮跟随。排序并入左侧按钮组（组内最后一个操作类动作，帮助收尾），窄侧栏下随组一起折叠。
- **SQL 日志排序方式与慢查询筛选（O-148）**：排序菜单新增「同结构聚类」（同形状 SQL 相邻，排查 N+1 用）与「按目标库分组」（多数据源/多模块定位用，未知库沉底）；类型过滤弹窗新增「只看慢查询」勾选，只保留耗时达到慢查询阈值的条目（耗时未知的条目不算慢查询）。排序与筛选都在刷新管线里对当前可见条目做一次遍历/排序（上限 200 条），不进入渲染热路径。

### Fixed

- **同名实体跨模块误选：预览改为按查询宿主模块可见性解析根实体（T-EntityNameScope）**：HQL 里的实体名默认就是简单类名，工程里两个模块各有一份同名实体时（如 demo 的 `jpa-embedded-prefix-demo` 与 `jpa-jar-model-lib` 各一份 `WmsInventoryEntity`），此前按短名**取第一个**——预览把实体认成了另一个类：FROM 表名与 SELECT 列清单全按它渲染，而 HQL 里只存在于目标实体的属性路径找不到映射、只能原样透传。现在统一由 `EntityClassResolver` 收口：查询宿主模块已知时**只查该模块及其依赖与库**（不再向全工程扩大范围捞不可见类）；显式 `@Entity(name)` 与默认实体名同处一个命名空间、大小写精确匹配；同全限定名的源码/二进制定义按平台 classpath 顺序取；**同级多候选即判歧义——不选、返回未解析并提示一次**，不再静默挑一个。类型化查询的结果类型与 `@NamedQuery` 注解宿主不再绕过这道门禁。另把转换链原有的强提取算法（字面量掩码 + 括号深度 + 全限定名保留）收口进 `HqlEntityNameExtractor` 供预览共用，修掉「预览的弱提取压过转换链的强提取」这一不一致；已声明但解析失败的副表别名不再借用根表列名。另外把别名慢路径的**触顶结果也落缓存**（空候选）：真实工程的短名空间含 JDK 恒大于 5000 预算，触顶是常态，原实现不缓存会让同一个名字**每次预览都重扫一整段预算**（约 1 秒，且该扫描在预览的读动作里＝持读锁），缓存不改变结果（触顶本就恒为未解析）只去掉重复代价，缓存随 PSI/依赖版本失效。验证：集成定向 19 类 **205 例 0 失败**；反向摘掉三处保护 → **恰 12 红**、单独摘掉「歧义即终态」→ 58 例中**恰 1 红**、单独摘掉「触顶落缓存」→ **恰 1 红**；修前红基线为 32 例中 10 红
- **表名→实体反查在「实体类来自依赖 JAR」时找不到（T-JarEmbedded W2）**：SQL→Java 反向转换按表名找实体（`EntityClassFinder`）的两条路（候选名快路径 + `@TableName` 全类扫描）此前一律只在**项目源码**范围里查，共享模型 JAR 里的实体一个都反查不到。现快路径补**库兜底**：项目范围 0 命中后，再按候选类名在依赖库范围找一遍并按表名精确校验（源码命中时行为逐字不变；代价上界＝4 个候选名 × 一次索引查询，且实体解析本身有三维缓存）。**明确不做**「全库逐类扫描」的慢路径库兜底——那要遍历全库类名并逐类读注解/解析（O(库类数) 的 PSI 访问），会把「表名无对应实体」这条此前反馈过卡顿的路径成本推高。已知边界：库里的实体若类名与表名约定不符、仅靠显式 `@TableName` 反查，仍找不到（与改前一致，无回归）。验证：`EntityClassFinderIntegrationTest` 里挂上本机 JDK 当 SDK（`HeavyPlatformTestCase` 默认不挂 SDK），用真实库类反推表名验库兜底，并断言「快路径命中 / 库命中都不触发慢路径全量扫描」；摘掉库兜底那一档 → 该用例必红（其余 9 条保持绿）
- **实体来自依赖 JAR 时，嵌入列命名约定探测不到（T-JarEmbedded W1）**：`@Embedded` 嵌入列前缀（`qty.baseQty` → `qty_base_qty`）的判定此前只在**实体所在模块**的 `application*.yml/.properties` 里找信号；而实体类常来自共享模型 JAR（无源码，模块根不可知），且命名策略往往**写在 Java 代码里**（`props.put("hibernate.implicit_naming_strategy", ImplicitNamingStrategyComponentPathImpl.class)`）或声明在 `META-INF/persistence.xml` —— 这些位置此前一个都不看，于是即便装上支持前缀的版本，这类工程仍会渲染出丢前缀的列名。现在模块不可知时退到**工程级信号**：配置文件扩到 `persistence.xml` / `orm.xml` / `hibernate.cfg.xml`（含 `META-INF/`），并用词索引在工程源码里找命名策略类名（代码式配置）；模块已知时行为不变（只看该模块，防兄弟模块配置外溢）。另外**自定义**的 `ImplicitNamingStrategy` 实现类也按语义特征识别（文件既参与隐式命名、又用到 `AttributePath` 的父段/全路径 `getParent`/`getFullPath`/`getDepth`——那正是「把父路径并进列名」的写法），只看末端属性名、或只改表名的自定义策略不会被误判为组件路径档
- **SQL 日志与历史列表的正常耗时颜色被灰色覆盖**：列表元信息展示层原先把低于半阈值的耗时片段二次覆盖为灰色，导致正常耗时不再显示绿色。移除该覆盖后恢复正常绿、半阈值以上橙、慢查询红、未知耗时灰和选中白，分档回归测试已补齐。
- **预览准备期写意向锁自锁导致 IDE 卡死（T-PrewarmWilDeadlock）**：后台预热执行临时文件时，原逻辑持写意向锁同步等待 VFS 刷新会话；会话推进又需要该锁，预览停在「正在准备预览...」并拖住 IDE。后台刷新移除写意向锁包装，保留 EDT 冷路径所需保护；投机性执行预热增加 30 秒预算，超时放弃并释放在途标记，不影响后续预热。262 真机冷启动复验仍待完成。
- **插件校验报告中的三项 override-only API 用法**：SQL 日志面板里两处直接调用 `AnAction.update` 和一处直接调用 `DefaultActionGroup.getChildren` 的测试访问器被打入生产包，导致 IDEA 243/253/262 的校验报告各出现三项违规。移除无调用方的访问器，将排序 tooltip 断言所需的动作更新留在测试侧；正常工具栏更新与动作分组不变。
- **SQL 历史首次进入不加载已有文件**：首次真正显示历史页时补幂等扫描保障，不再需要点刷新才能看到已保存的 SQL 文件；后续切入仍按原逻辑刷新。
- **SQL 日志工具窗页签在窄侧栏下折成两行（T-SqlLogTabsSingleRow，O-149）**：页签改用平台 JBTabs，窄侧栏下保持单行，空间不足时由平台压缩或提供溢出入口，不再把四个页签挤成两行。

## 历史版本归档

| 归档分册 | 覆盖版本 |
|---|---|
| [发行-2026-09.md](./docs/变更记录/发行-2026-09.md) | 2026-09 发布的版本 |
| [发行-2026-08.md](./docs/变更记录/发行-2026-08.md) | 2026-08 发布的版本 |

---

## [2026.10.13] - 2026-10-13

### Added

- **SQL 日志捕获通道归因与同桶信息融合（T-AgentCaptureProvenance）**：增强捕获与控制台通道对同一 SQL 的观测可融合：后到的真实源码位置、候选帧、耗时及目标库等按「只补空不覆盖、真实位置优先」补进原条目，保持列表位置与序号；融合后的捕获路径可写入历史，旧历史文件仍可读；控制台回落条目缺源码时提示实际通道原因，不再错误引导用户再次开启捕获。限频诊断记录通道与信息完整性，不含 SQL 原文及参数
- **支持「SQL 由同工程方法拼好再传入」的写法（T-HqlHelperReturn）**：`commonDao.findByQuery(buildHql(), …)` / `session.createQuery(buildHql())` 这类把 SQL 交给一个**源码可见**的方法去拼的调用，此前既不亮预览图标、快捷键预览也失败（判定口径是「调用处首参是否为字符串承载」，方法调用不在其列，`locate` 直接返回 null）。现改为跟随到该方法的 `return` 表达式聚合：深度上限 3 层（防递归/环）、只收本方法自身的 `return`（排除嵌套方法与 lambda 体内的）、**多分支返回内容不一致时不猜**（宁缺不错）、方法返回类型非 String 或没有源码体（JDK/三方库）一律不认领（挡住 `selectList(<wrapper 链>)` 这类误判回归）。demo 复现模块 `jpa-embedded-prefix-demo` 现备齐三种 HQL 承载形态（拼接变量 / StringBuffer + `sb.toString()` / 方法返回），插件侧门禁 `DemoEmbeddedPrefixReproAnchorTest` 断言三者各恰 1 枚图标
- **方言引号不匹配静态告警（T-DialectQuoteWarn，静态规则第 21 条 `dialect_quote_mismatch`）**：SQL 里的标识符用了当前方言不接受的引号字符时给出告警（如 MySQL 方言下出现 `FROM "user" t`）。`@TableName("\"user\"")` 这类达梦风格双引号在 MySQL 真机会报 `[42000][1064]`，插件此前只是如实画出。**只报告不改写**：渲染的仍是 MyBatis-Plus 真实发出的 SQL（改写会让预览偏离真机、把用户代码里的真 bug 静默抹平）。告警同时流到预览面板静态规则区与 MCP `sqlv_perf_advice`；方言从项目设置解析，取不到时不判定（不硬编码 MySQL）。判据按各方言实际宽容度定：SQL Server 的 `QUOTED_IDENTIFIER` 默认 ON（双引号合法）、SQLite/H2 收多种引号，避免误报。**（T-DialectQuoteWarn §十二 调整）**「MySQL 家族（MySQL/MariaDB/OceanBase）+ 双引号」这一档不再一律报 ERROR——双引号是否为标识符取决于连接 `sql_mode` 是否含 `ANSI_QUOTES`，而数据源 URL **只能证明「合法」不能证明「非法」**（URL 未声明该项时服务端全局仍可能开着）：预览按绑定数据源（活控制台 > last-used 记忆）的 URL 取该三态，确知声明了才不报，已知未声明或未知都降级为**带前提的 WARN**（缓存键含该三态，避免串味）；PG/Oracle/DM/KingBase/openGauss 遇反引号、非 SQL Server 遇方括号等无歧义档仍报 ERROR
- **mapper XML 语法高亮注入（T-XmlSynHi）**：mapper XML 内语句文本按 SQL 语法着色（关键字/字符串/注释）、`#{}`/`${}` 参数占位加底色、`test`/`value` 属性表达式着色；输入 `#`/`$` 自动补全 `{}`；resultMap `column` 属性补全列名。让位改为**宿主级探测**（任一会给该宿主上色的其他注入器真 `startInjecting` 才让位——在位≠覆盖），与本机其他 SQL 插件共存不打架
- **mapper XML 高亮/补全/导航差距收敛（T-XmlGap，O-144）**：在 T-XmlSynHi 骨架之上把粒度与覆盖面补齐——`#{}` 与 `${}` 分色、`${}` 内与属性值内 OGNL 细着色、表名 / 列名 / 运算符着色，关键字集统一并读 `Dialect`（11 方言）；补全扩面至 `#{}` 结构属性（jdbcType / javaType / typeHandler / mode…）、属性值全覆盖（id / refid / resultMap / resultType / parameterType / type…）与 resultMap 引用列；新增颜色设置页、mapper 语句动态标签折叠（foldingBuilder）与**引用导航**（跳转与查找用法）；`mybatis-config.xml` 配置项补全；共存让位由「宿主级」收紧为**区间级互斥**（只让出对方真正占用的着色区间，其余照常着色）
- **SQL 高亮分组开关（R2）**：设置页可按语句来源分组控制 gutter SQL 图标显隐——mapper XML / 注解 SQL（@Select 族）/ JPA·HQL 族 / JdbcTemplate 字符串 / 通用 XML 内嵌兜底 / Wrapper 链及其它，默认全开（现行为不变）
- **历史条目钉住与正则检索（R15/R16）**：历史 SQL 条目可钉住防淘汰；二级搜索支持 `regex:` 前缀正则匹配（SQL/摘要/源文件三目标，非法正则回退子串）
- **历史/日志导出（R4）**：历史面板与日志面板右键「导出」CSV / TSV / 纯文本（行集与面板当前可见一致，后台写盘不卡 EDT）
- **导出 SQL 文件格式（T-ExportSqlFormat）**：导出格式由三选扩为四选且默认 SQL——参数已回填、逐条注释头（time/source/duration）＋分号终止的可执行 `.sql` 脚本，可直接在数据库客户端执行；默认名 `sql-export-<时间戳>.sql`
- **抽样 LIMIT 可配置（R5）**：快捷模板「抽样」行数设置页可配（默认 10，钳制 1..10000）
- **分页拦截器模拟（R12 T-PaginationSim，默认开）**：mapper 方法/XML 路径带 `IPage` 形参的查询此前预览不分页——现按方言在 SELECT 尾追 LIMIT（参数取 `(当前页-1)×页大小` 公式，手写 LIMIT 不重复追加），并并列产出 COUNT 包裹语句（`SELECT COUNT(*) FROM (…) TOTAL`）；Wrapper 链 `selectList/selectMaps/selectMapsPage` 的 Page 构造器 `searchCount` 布尔同步识别
- **分页 COUNT 独立开关（T-CountSimToggle）**：COUNT 与 LIMIT 解耦——设置页在「模拟分页拦截器」下一行新增子开关（默认 true 保持现状）；父开关关＝全无（父优先），子开关只关 COUNT、不影响 LIMIT
- **MCP 第十一工具 sqlv_history_search（R14 T-HistorySearch）**：AI agent 可检索本地 SQL 历史落盘——关键词/正则/时间范围/来源文件四维过滤，默认只查当天（`allDates` 跨全量），返回条目摘要（最新在前，maxResults 默认 20 上限 100），只读不执行；agent 使用指南见 `docs/mcp/MCP-Tools-Agent-Guide.md`
- **预览参数预设（R22 T-04）**：参数区新增「预设」行——当前填好的参数可**另存为预设**，下拉一键切换（参数值/OGNL 勾选态/foreach 权威值随预设整组还原），「管理预设…」对话框支持另存为/重命名/删除（默认预设受保护）；**命名预设＝快照语义**（日常编辑只更新工作区，命名预设只在显式写入时改动）；**预设按语句隔离**（下拉只列本条语句的预设，同名预设可在不同语句下各自存值）；预设行可折叠收起、**缺省折叠**（折叠状态跨语句/跨弹窗保留，重启复位）
- **Oracle / SQL Server EXPLAIN 接入（R23，EXPLAIN 支持面 11/11）**：Oracle 走 `EXPLAIN PLAN FOR`（计划登记 PLAN_TABLE，插件内以诚实提示说明查看方式）；SQL Server 走 `SET STATISTICS XML`（官方文法级形态，真机待验如实留账）
- **EXPLAIN 结果结构化渲染（R33，实验特性，默认关）**：MySQL 表格 / PostgreSQL JSON 计划可在预览面板内直接渲染成表格/可折叠树（带方言/数据源/耗时头部与索引建议）；默认关闭——EXPLAIN 默认交原生数据库控制台执行与呈现，设置页显式开启即恢复结构化通道，执行失败或环境不满足自动回退
- **原生 MyBatis 拦截器自动注入补完（R24）**：设置页「注入」对 `mybatis-config.xml` 工程此前只给手动指引——现自动检测配置文件 `<plugins>` 装配同一拦截器（无 config/多处 config/结构不符一律不注入维持引导，fail-closed）
- **动态 SQL 条件求值探镜（R30）**：XML 条件行（`<if>`）旁标注本轮预览的求值结果三态（真/假/未求值）；纯只读探针，渲染行为零变更
- **历史/版本 SQL 对比（R31）**：历史面板多选恰两条右键「对比选中两条」——逐行差异＋结构指纹判定（同指纹提示「结构等价，仅参数不同」），IDEA 原生 Diff 窗口呈现
- **数据源上下文角标（R32）**：SQL 条目角标从纯方言显示名升级为「方言 · 库名@host」（从 JDBC URL 解析；支持 Oracle service_name/SID 双形态与 SQL Server 分号参数；凭据信息不入任何展示）
- **N+1 同模板计数徽章（O-90）**：日志/历史面板对同结构模板的 SQL 计数，≥3 条显示「×N 同模板」琥珀徽章；右键可聚焦该模板全部条目（不做实时 profiler）
- **CRUD/回滚 SQL 可移植导出（O-91 缩范围首版）**：预览面板「更多」菜单新增「导出可移植 SQL」——当前 CRUD 语句与回滚语句串联输出，每条前注释标注方言/种类/UPSERT 形态（回滚链对无法生成的形态诚实跳过不造半成品）
- **日志转 SQL 剪贴板读取按钮（O-92）**：工具窗「日志转 SQL」输入栏新增「从剪贴板读取」——一键贴入并立即转换（有内容才启用，空剪贴板轻提示）
- **设置页与面板可发现性三处（P1-3/P1-4）**：MCP 设置页顶部新增工具面就绪横幅（工具数与门控状态一眼可见）；SQL 日志空面板引导补「增强捕获」第三径；帧过滤前缀入口在 SQL 日志设置子页顶部加指向说明
- **落地页价值展示（R20）**：设置首页新增三行能力矩阵与官网链接
- **引导通知动作化（R21）**：首次引导通知新增「立即试用」按钮，一键直达预览
- **预览列信息表恢复 Ctrl+A 全选（O-85）**
- **ShardingSphere 双段日志捕获（R10，解析器骨架默认开）**：控制台通道新增第四解析器——`Logic SQL:` 作主条目、`Actual SQL:` 逐行折叠为附注（数据源路由可见）
- **语句级织入 attach 即生效（T-StatementWeave）**：钩子挂在驱动语句实现类 execute 族方法体（入口+出口双插桩），attach 时对已加载语句类 retransform——**存量对象的下一次执行即带钩子**，覆盖池化场景启动期已建好的连接；`prepareStatement` 出口登记「PS 实例 → SQL + URL」弱映射；已知边界：attach 前已 prepare 且未再执行的 PS 不上报、织入通道无 setXxx 拦截故存量连接语句参数一期为空
- **日志→SQL 页灰字提示与搜索历史（T-LogToSqlHint）**：日志→SQL 页恒显灰字占位提示；搜索历史接管为面板自有会话历史
- **空态/引导链接点击定位设置项（T-SettingsFocusFromLink）**：日志页空态与引导链接点击后自动定位并高亮目标设置项（复用既有 focusTarget 机制）

- **历史检索正则/大小写开关（T-HistorySearchToggles）**：历史面板搜索框旁新增 Regex / Aa 两枚开关（与 IDE 原生查找同图标同语义，会话级、默认均关）——Regex 开启后整串按正则匹配（`regex:` 前缀保留，或语义不回归），Aa 开启后区分大小写（默认关=忽略大小写）；日志页 Ctrl+F 搜索条同步新增单枚 Aa 开关（随搜索条显隐）；历史一级文件名检索随 Aa 开关（正则不参与），行号 `#N` 精确匹配不受影响。行为变更声明：正则路径从恒大小写敏感改为随开关（默认忽略大小写，与子串路径/日志页/MCP 链三链拉齐）；顺带修掉正则编译 memo 键不含大小写旗的存量隐患（切开关后复用错编译结果）

### Changed

- **增强捕获宿主诊断收敛**：移除 Spring 代理健康调用也会反复打印的「入口键非业务帧」摘要；首条织入事件日志由 SQL 片段改为仅记录 SQL 长度，不再把业务文本写入宿主诊断行。需要栈帧详情时仍可开启 agent 的 info 日志
- **SQL 快捷模板三动作改为「光标压在表名上也能用」（T-SqlTemplateCaret）**：EXPLAIN 选中表 / COUNT 选中表 / 抽样 10 行此前必须先划出非空文本选区才可用，光标停在表名上（不划选区）时动作是灰的。现启用条件放宽为「非空选区 或 光标处标识符」：有非空选区时逐字节原样取选区文本（既有行为不变），无选区或选区为空白时退化为取光标处的标识符（表名/片段），两路都取不到才禁用。光标退化走 `Document.getCharsSequence()` 的词边界扫描，不依赖具体语言与 SQL 注入是否生效，故在 mapper XML、`.sql`、Java、预览弹窗文本区等任意编辑器里都成立；标识符带反引号/双引号/方括号时连引号一并取（与选区路径「原样当表名」一致），`db.tbl` 这类限定名跨点取全，单引号字符串不带单引号（`FROM 'x'` 非法）。不改动作语义（仍不做表名校验）、不改 P2 的失败通知接线、不动执行链
- **描述与文案口径统一：运行期以增强捕获为主、控制台为回落**（配套文档站首页描述改版）：`plugin.xml` 描述把原先并排的两条（「运行期捕获 · 控制台 SQL 日志」＋「增强捕获」）合并为一条「**运行期捕获（默认开启）**」，补入慢查询标红与静态性能建议、调用栈悬停弹层逐帧跳转，控制台三族日志降为「不改工程的回落通道」（中英同段同改；数字类声明未动，结构守卫对账面不变）；README 顶部一句话简介改为「写代码时就看见最终 SQL……跑起来后真实参数与耗时自动捕获，慢查询标红、EXPLAIN 看计划、一键跳回源码……不启服务、不翻日志、不手拼参数」，「运行期」段落同步改为增强捕获前置；Marketplace 自定义页**两版同步**（`src/main/resources/html/marketplace-custom-page.html` 供 IDE 帮助按钮 JCEF 渲染、`docs/发行说明/marketplace-custom-page.md` 供后台粘贴）——「为什么选它」的增强捕获条前置为「运行期捕获（默认开启）」、控制台降为「控制台日志（回落通道）」，标语盒「运行期日志还原」改「运行期捕获真实参数与耗时」。**md 版需在 Marketplace 后台重新粘贴**（两版唯一权威在本仓，见发布流程 §10.2/§11）。
- **README 的 EXPLAIN 方言计数勘正**：原文「EXPLAIN 执行计划（9 种方言，8 种真机 / 引擎实证、OceanBase 文档级验证）」为过期读数——`ExplainSupport` 实为 **11 条**（新增 Oracle 真机实证 Free 23 / XE 11g、SQL Server 按 Microsoft Learn 文法落地·真机待验），改为「覆盖 11 种方言（9 种真机 / 引擎级实证、OceanBase 文档级验证、SQL Server 按官方文法落地待真机）」。文档站 `wrapper-preview` 与 `faq` 中英原写「Oracle / SQL Server 暂不支持 EXPLAIN」同步勘正（该表述自两方言接入后即失真）。

- **数据源上下文角标默认仅显示数据库类型（T-DataSourceBadgeMode）**：SQL 日志/历史两页的目标库角标此前恒显全量「方言 · 库名@host:port」，条目元信息行信息密度偏高。现默认仅显示数据库类型（如 `[MySQL]`）；设置页「SQL 日志 → 数据源角标显示完整上下文（库名@主机:端口）」打开后恢复全量形态。门控做在显示侧——生产/落盘/历史读回/MCP 检索链零改动，开关即时生效（含已读回的历史条目），后开开关不丢任何信息；方言解析失败仅存连接事实的条目关闭态原样保留

### Fixed
- **增强捕获接管瞬间同一次执行留下两行（T-AgentCaptureProvenance）**：旧接管沿清空整个去重索引，使接管前几毫秒入库的控制台条目与随后到达的 agent 观测无法融合，出现一行可跳转、一行缺源码。现仅清除陈旧键，保留近五秒内的新鲜键用于字段级融合；首批 agent 事件仍不会被旧记录吞掉
- **历史与 XML 编辑性能收敛（T-PerfSweep25）**：历史日志面板由「打开即后台扫描历史文件」改为首次切入「SQL 历史」页签才触发首扫；空查询的同模板聚合只随条目快照换代重算；resultMap 列补全加 100K 熔断及双槽 memo、XML 高亮共存探针加宿主弱身份／PSI 修改戳／注入器清单 stamped memo（非 mapper 宿主探测前置跳过，F79）、SQL 切分器前视加 10K 窗上限（F90），resultMap 贡献器补 DumbAware（F93），避免大文件 / 无配对 BEGIN 等形态拖慢编辑响应

- **`@Embedded` 展平列的预览列名丢了嵌入段前缀，与真库列名不符（T-EmbeddedColPrefix）**：实体 `@Embedded private WmsInventoryQty qty;` + HQL `inv.qty.baseQty` 被预览成 `AND inv.base_qty > 0`，而真库列是 `qty_base_qty`（同句 `inv.moveTool.palletNo` 同样被预览成 `inv.pallet_no`）。根因是展平嵌入列时把「列名 = 内层字段名」写死（`@AttributeOverride` > 内层 `@Column(name)` > 驼峰转下划线），而列名怎么拼其实由工程的 Hibernate 隐式命名策略决定——`ImplicitNamingStrategyComponentPathImpl`（配置关键字 `component-path`，Hibernate 4 的 `DefaultComponentSafeNamingStrategy` 同源）会把属性路径并进列名。现已按 hibernate-core 源码核实的语义支持这一约定：默认自动读工程 `application*.yml/properties` 判定（判不出按 JPA 默认「无前缀」），设置页「嵌入列命名」亦可显式指定「无前缀 / 组件路径前缀」；两档都只作用于兜底档，显式 `@AttributeOverride` 与内层 `@Column(name)` 依旧优先。同一处列名推导同时喂 WHERE 段属性映射与 SELECT 子句展开，故一处修正、两处产物同时正确。另补一条不依赖配置的兜底：既有的「按数据源校正列名」此前对嵌入列失效（它按归一化比对，`base_qty` 与 `qty_base_qty` 差的是一整段前缀，必然 0 候选），现对嵌入列在 0 命中后追加「用嵌入段路径的 snake 形态唯一命中」这一档——绑定了数据源时这类场景零设置自愈，0 候选/歧义/当前列名本就是库中真名时一律不改写；嵌入列命名的配置探测按**实体所在模块**取范围（命名策略是每个持久化单元各自的事），多模块工程里兄弟模块的配置不会外溢
- **用 `StringBuffer`·`StringBuilder` 逐句 `append` 拼出的 SQL 传给自定义 DAO 时无法预览（T-HqlBufConcat）**：把 HQL 累积在 `StringBuffer sb` 里（`sb.append("SELECT …")` …）再经 `sb.toString()` 传给自研 DAO（如 `commonDao.findByQueryMaxNum(sb.toString(), new String[]{}, new Object[]{}, 0, 10)`）时，该行既不亮预览图标、手动触发动作也只弹「未找到可预览 SQL 源」。根因是定位器只认字面量 / `+` 拼接 / 变量引用三种承载，而 `sb.toString()` 是方法调用表达式、落进「无法静态取得字符串」的兜底返回 null，内容启发失败即不认领（与 DAO 实现是否在 jar 里无关——认领走 qualifier 后缀 + 方法名关键字 + 内容正则，全程不解析 DAO 实现体）。现把 JdbcTemplate 通道已在用的 StringBuilder 聚合器 `SqlStringConcatenator` 提为共享入口（并补 `.toString()` / `.append(x).toString()` 解包），自定义 DAO（`CustomDaoHqlLocator`）与 Hibernate `session.createQuery(...)`（`HqlQueryLocator`）两条通道共用；拼接中嵌入的运行时值（`param.get(...)`）沿用既有 `/*运行时值*/` 占位降级。顺带收敛两处同族口径：`HqlQueryLocator` 的兜底不再把表达式源码文本当 HQL（对齐 T-GutterDupFreeze），`handleNewExpression` 只认大写 `NEW` 的问题改为大小写不敏感的单一实现 `NewExpressionStripper`（小写 `new Map(...)` 此前会被原样留在产物里产出非法 SQL，「`RENEW(`」之类不再误命中）
- **SQL 快捷模板三动作执行失败只剩一条纯文本气泡，预览面板同款错误入口缺失（T-SqlTemplateUx P2）**：从编辑器右键「SQL 快捷模板」触发 EXPLAIN / COUNT / 抽样失败时用户只拿到一条警告通知，而预览面板「执行 SQL」失败会给出「定位到出错语句」「复制错误信息」两个可操作项——同一条执行链、同一次失败，两条入口的反馈档次不一致。现给快捷模板失败气泡挂上同款两个动作，文案复用面板既有 key 保证措辞一致；定位锚点取触发编辑器选区起始行（即语句来源），解析不出时不挂定位、退化为只给复制，不虚标可点的定位。不改执行链、不改动作启用条件（仍只认编辑器非空选区）、不改「选中文本不做表名校验」的口径
- **同一会话首次点「执行 SQL」时预览窗内看不到结果、再点一次才有（★A48）**：DBN 新建结果页签时会把结果区组件重新挂回原生宿主 `ServiceViewComponentWrapper`，同一实例、仅 parent 变；而结果换入去重只比较组件身份与页签名称集合，re-parent 两者都不变，判据恒 false，SplitPane 底部滞留空组件，结果只落到 IDE 底部原生控制台。复用旧页签路径不新建内容、不触发挂父，这正是「第一次坏、第二次好」的成因。修法：换入判定补第四判据「组件已不在本 SplitPane 底部」，每拍按仍在位做幂等回收重挂，强制换入时并从外部宿主显式摘出而不再依赖 Swing 隐式改父；既有三条判据、错误上报、dumb 宽窗口与 swapGeneration 语义均不变
- **无嵌入宿主执行路径不再摘取原生控制台的结果区组件（★A49，顺带收敛，非症状修复）**：SQL 快捷模板（EXPLAIN / COUNT / 抽样）与「日志转 SQL」的「执行」都走 `SqlExecutor.execute(onConsole = null)`——只把语句交给原生 Database 控制台执行，控制台由 DBN 在 IDE 底部 Services 视图自行展示。此前两处组入点都会把 DBN 结果区组件（`ui.getComponent()`）从原生宿主 `ServiceViewComponentWrapper` 摘进一个**永不展示**的容器（无 `onConsole` 回调、`pendingOnConsole` 也为 null 故 `refreshResultsComponent` 直接早退、无人回收）：准备链 `prepareAfterEditorResolved` 的 `buildConsoleSplitPane`、复用链 `reuseSharedConsole` 的 `swapResultIntoPersistentConsole`（强制换入会 remove 外部宿主 + 设 bottomComponent）。这两处摘取对本路径**无任何收益**，只扰动 DBN 自己的组件树（属 ★A48 同族现象）。现组入判定抽出纯函数 `shouldComposeEmbedSplitPane`，两处组入点同判据 gate——**只在存在嵌入宿主时**才组/换入，无宿主路径不组不摘、保持原生渲染；嵌入/预览路径（`onConsole != null`）判据化简后与改前逐字等价。**归因更正**：本项立项时曾据「录制里原生控制台结果网格停在 `0 rows`」怀疑是插件摘取所致，后经沙盒控制台 **Output 页原文**查明该现象真因是**调用方传了不存在的表名**（录制脚本右键锚点按单宽估算 CJK 列宽、落到 `schema.sql` 注释里的中文词上，动作据其拼出 `SELECT … FROM 对齐插件测试`，DBN 正确报 `[42S02][1146] Table 'mpj_demo.对齐插件测试' doesn't exist`，网格 0 rows 是该报错的正常表现，**与插件行为无关**；锚点 x 610→740 修正后重录一次通过、网格 4 行）。故本项是排查该现象时顺带发现并收敛的隐患，**不是该现象的修复**；保留理由＝无宿主路径摘取原生组件无收益、有扰动风险，去掉后更安全。另顺带修正 `persistent console bottom swapped` 取证日志（旧实现在设 bottomComponent **之后**才读 parent，恒打印本 SplitPane，证明不了「有没有摘走」；改为改动前取真实宿主全类名并加 `fromExternalHost` 分量），并新增两条**只读排障日志**（`[M36][A49] result host at submit: …`、`[M36][A49] submit diag: newTab/execInside/execOutside/execSelection + viewShowing + editorCompParent`）——排障工具、非功能改动
- 调用栈悬停弹层视口按全量帧数放开（JList 默认 8 行把链尾业务帧折叠进滚动区，「默认锚定最深业务帧、一眼看到 Controller → Service」落空）
- 调用栈弹层锚点跟随悬停落点（原只在 mouseEntered 赋值边缘穿越点，弹层位置随进入方向漂移）
- 实体选择弹窗（SQL→Java / CRUD 预览的「选择要预览的 SQL」）候选副标题改为完整限定类名——原先只显示文件名，不同包/模块的同名实体（如多模块工程的两处 User.java）无法区分
- 「未在光标处找到可预览 SQL 源」提示文案动态化——旧文案只提 MyBatis-Plus Wrapper/IService，未覆盖插件现已支持的 mapper XML / 注解 SQL / MPJ / JPA / Hibernate / JdbcTemplate 等类型面，指引失真
- 帮助按钮打开的在线文档地址改用 canonical 域名与无后缀路径（原 `mybatis-plus-sql-visualizer.jvtools.cn/…/wrapper-preview.html` 实测要走两次跳转：旧域名 301 → 新域名、`.html` 308 → 无后缀；canonical 地址直接 200）
- JOIN 图标签页在**无动态条件的联表链**上不出现（MPJ `selectAll + leftJoin + fill` 这类链没有 `eq/like`，`previewModel` 为 null 而图判据原先只认它——预览出 SQL 却没有「JOIN 图」页签；带条件的同结构链才有）——新增 `PreviewResult.diagramStatement` 独立载体，图判据与「是否走模型级重渲染」解耦，旧渲染路径零改动（JPA 联表派生查询同款缺口一并覆盖）
- 参数回填在**切换逻辑删除 / 多租户注入开关**后丢失（历史缓存键原为 `表名:SHA-256(SQL 全文)`，拦截器模拟会改写 SQL 文本——键一变召回 miss，已回填的实值退回占位符，防抖后新键还会以空值覆盖落库）——新增 `PreviewResult.historyFingerprintSeed` 承载**注入前**语句文本，面板算键优先用它
- `deleteAllInBatch()` 这类 bulk 写路径在 **Repository 接口声明行**光标下无法预览（方法名不含 `By` 且 `*All` 词干白名单不放行 `InBatch` 结尾 → 派生查询线不认；无 `PsiMethodCallExpression` → CRUD 转换线不认；模板本身是完整的，只是两条通道都够不着）——新增声明行入口 `JpaCrudOperationConverter.convertRepositoryDeclaration` + `SqlPreviewService.previewRepositoryDeclaration`，动作回落链补第 5 步
- JOIN 图主表节点字段没带数据库 COMMENT（多数据源下跨库同名表：`@TableName("\"user\"")` 的主表被注册序在前的 `jpa_demo.user` 撞上——那张同名表 9 列且注释全空，而副表只有本库有、解析正常）——整图富化改为**句内同来源**批量取数：先逐表按名解析，再按「各来源持有本句表的数量」投票选主来源，少数来源持有的表若主来源也有则改判给主来源（主来源没有的表仍逐表回落，跨库联接不受影响）
- **MPJ 联表 ON 两侧列的别名改为按列自己的实体类解析（★A47）**：`rightJoin(AreaDO.class, AreaDO::getId, AddressDO::getAreaId)` 此前渲染成 `ON areaDO.id = t.area_id`（右侧列一律当主表），而 MyBatis-Plus-Join 真机发出的是 `ON areaDO.id = addressDO.area_id`——**预览 SQL 与真实执行的 SQL 不一致**，该句在真库上还直接报 `[42S22][1054] Unknown column 't.area_id' in 'on clause'`（录制演示动图时实测）。已对齐 MPJ 1.5.8 语义（`JoinAbstractLambdaWrapper.columnToString` 先取 `LambdaUtils.getEntityClass(column)` 再按该类查前缀，与「是不是主表」无关）：三参 / ext / 别名+ext / 子表 MConsumer / `on(col1, col2)` / lambda ON 六种形态的 ON 两侧列统一按列自身实体类在链内别名表中解析，**识别不出接收者实体时逐字节回落到原行为**，故常见写法（ON 右侧列就是主表字段）渲染结果不变；显式右别名 `leftJoin(Class, 左列, "右别名", 右列)` 仍以显式值为准
- **空态引导英文链接文案大小写回归修复**：`log.panel.empty.link` 英文由 `Open Settings (jump to Enhanced capture)` 回归为 `Open Settings (jump to Enhanced Capture)`（与同 bundle 其余三处 EN 文案一致，修复 `EmptyTextRenderTest` 三径守卫红）。同批修 `DataSourceJdbcSmokeTest` 两处环境门控失效——`assumeTrue` 在 JUnit3 基类 `BasePlatformTestCase` 下抛出的 `AssumptionViolatedException` 被平台 runner 记为 failure 红任务（`DbConsoleIntegrationTest` 已有同款定论），改为「显式绿跳」（`println` + `return`），并把驱动不在测试 classpath 的数据源（demo 的 DM 源）逐源跳过；对驱动可加载的数据源保留连通性与可执行性断言
- **增强捕获织入改写致宿主应用启动失败（P0）**：连接/语句织入器原先用 ASM 默认 `COMPUTE_FRAMES` 重算原方法体栈图帧，其类型公共父类解析按 `Class.forName` 加载类型，而织入回调正运行在**被织类自身 defineClass 进行中**，同线程重入 `loadClass` 时 `findLoadedClass` 看不到进行中定义 → 二次 defineClass → JVM 判重复定义，宿主启动即抛 `LinkageError: attempted duplicate class definition`（Spring Boot 2.6.3 / JDK 8u181 / mysql-connector 8.0.28 现场实录）。修复：两织入器改仅 `COMPUTE_MAXS`（注入块为零分支直线，无新帧合并点）+ `EXPAND_FRAMES` 读入并给织入成功者每帧 locals 尾部补 token 槽 + 新增 `ZeroLoadClassWriter` 零类加载保守实现（防未来重挂 `COMPUTE_FRAMES` 复发）；后续二次修复按**槽数**（long/double 占 2）补齐 TOP 到 token 槽位再追加，并新增「织入产物必须在隔离 ClassLoader 里 define+initialize」回归（旧补丁 3/3 必红）
- **mapper XML 补全 dumb 态整体丢弃（T-XmlCmpl2）**：`XmlSqlCompletionContributor` 未实现 `DumbAware`，索引期（数据库方言 push / 项目初扫等 dumb 窗口）平台 `DumbService.filterByDumbAwareness` 把一切非 DumbAware 贡献器整体丢弃，按补全零响应；同包两兄弟贡献器均已实现 DumbAware。修复＝实现 DumbAware（索引不可用时降级为「只补关键字」）；另修沙盒失效双根因（派发劫持双语言注册 + 宿主还原生产形态）
- **mapper XML 补全：`where` 内裸列零候选 / 别名.列名插入重复（T-XmlCmpl3）**：`where` 内裸列补全零候选（动态标签语义替身 `stripXmlTags`）；别名.列名补全插入重复别名（`o.o.user_id`）
- **attach 跨通道去重吞掉 agent 首批事件（T-AttachZeroEvent）**：增强通道与控制台通道的去重索引未随通道切换重置，agent 挂载后的首批事件被跨通道去重吞掉；现接管时按通道纪元重置去重索引
- **日志 DDL 预览两缺陷（T-DdlLogPreview）**：①字面量恢复此前对零 `?` 的 DDL 也全量改写单引号、占位符化致 DDL 不可执行（`COMMENT '主键'` → `COMMENT ?`）——现加语句类型门禁（只对 `QUERY`/`DML` 恢复，DDL 与 UNKNOWN fail-closed）；②DDL 格式化此前无换行点、点「格式化」毫无变化——现按首关键字分派 DDL 排版（**DML 输出逐字节不变**）；③格式化零变化时给 INFORMATION 轻提示
- **增强捕获重开对 premain 进程 attach 握手失败（T-PremainReattach）**：关增强后 claimed premain 通道转暂停待重连（监听保留、重连 backlog 停泊）；attach 装载进程同病 → 端口登记 pid，恢复时按上升沿在原端口 re-bind（`SO_REUSEADDR`）接住回连
- **日期/时间类型参数还原改 ANSI 类型字面量（R3）**：日志还原链对带日期族类型标注的参数此前渲染裸单引号字符串，在 Oracle 上对日期/时间戳列隐式转换恒失败（ORA-01861/01843）。现按类型标注渲染 `DATE '…'` / `TIMESTAMP '…'`（ISO `T` 归一为空格、缺秒补 `:00`、不匹配回落引号），经多引擎真库逐格实测通用，无需方言分支
- **沙盒验收批缺陷修复（T-DevAcceptFix / T-DevAcceptFix2）**：分页预览两条语句补分号（LIMIT 与 COUNT 粘连）；预设切换参数回写错位（改按输入框 source 锚点显式映射）；预设按语句（方法）隔离；SQL 屏蔽管理对话框打开即 NPE（`createdAtFormat` ThreadLocal 声明位置排在 `init` 之后）；EXPLAIN 直送通道在 EDT 读盘命中慢操作断言；捕获诊断行补「已收事件 N 条」与「屏蔽规则命中 N 条」；XML 预览下参数区「清除」按钮失效；左栏分区按钮文字发虚（非整数磅值派生字体）；MCP 设置页就绪横幅；mapper XML 高亮在 Ultimate / 三方插件环境零着色（让位改宿主级探测）；注入器模板 javac8 编译；历史徽章渲染（`ExpandedItemListCellRendererWrapper` 包装渲染器）
- **性能修缮五件（F47~F51，批次 9 快件批）**：①语法高亮注入器喂入税消解（每元素一次服务查找改快照直读，实测 85→14ns/元素，喂入位查找 3002→0）；②mapper 解析器编程式注册挂应用级 Disposer 宿主（插件动态卸载容器级联摘除）；③参数预设切换只写激活指针不再全量序列化＋方案数上限 20；④两处并发缓存修缮（参数方案顶层结构改并发安全容器；控制台桥方法缓存负缓存此前因 null 值被吞从未生效，改 Optional 承载并补 ClassLoader 身份键）；⑤XML 内嵌 SQL 行标记两道闸并一（每元素查找 2→1，语义逐值等价）

- **增强捕获对运行中的达梦（DM8）应用 attach 后零事件（T-DmWeave）**：用户现场应用（mybatis-plus-join-demo）实际跑 dm profile（`spring.profiles.active: dm` → `jdbc:dm://…`，driver `dm.jdbc.driver.DmDriver`），开启增强捕获后面板持续零条目。根因同 PG 一族但多一层：`StatementWeaver.SPECS` 语句面/prepare 面**完全没有达梦类**（connect 面虽登记 `DmDriver`，attach 路径下存量池连接无法回溯 connect 包装），retransform 名单命中 0、无钩子可落。补登时又暴露织入器一处硬约束：达梦 javac 在出口处对已死局部发 `chop_frame`（`DmdbStatement.execute(String)`、`DmdbPreparedStatement.execute()`、`addBatch(String)`、`clearBatch()` 的出口帧 `locals[0/1]=top`），旧织入形态（出口块读原局部 `this`/首参）字节级 `VerifyError: Bad local variable type`——即使登记也登不上。现改造定时面织入为**入口捕获、出口读自有槽**：方法头把 `this`（EXEC_PARAM 再加首参 SQL）存进超出原 maxLocals 的新槽，出口块一律读自有槽，栈图帧补丁按槽位追加 token(long)/本类类型/String；由此达梦 `DmdbStatement`/`DmdbPreparedStatement` 的 timed 面（EXEC_PARAM/EXEC_CTX/BATCH）与 `DmdbConnection` 的 prepare 面（PREPARE）通过 JVM 校验并落钩，`attach retransform` 由 `matched=1 wove=0 failed=1 [dm.jdbc.driver.DmDriver=VerifyError]` 变为 `matched=4 wove=3`，真库 E2E 事件到达（`sqlHead=SELECT 1 AS attachpool_dm`，`registryUnresolved=0`）。达梦 `ADD_BATCH`/`CLEAR_BATCH` 面出口非 timed（仍读原局部）本轮不登记（同 chop_frame 根因）；达梦 connect 面 `DmDriver.connect` 出口命中同一 chop_frame（残留 `failed=1 [DmDriver=VerifyError]`），因存量连接场景已由语句面/prepare 面覆盖，本轮未改 ConnectWeaver、如实留痕。同批加固：语句面/prepare 面字节级回归守卫扩达梦三面 + 新增**厂商对齐守卫**（连接面已登记的每个厂商，要么在 SPECS 有语句面/prepare 面条目，要么在显式「已知不覆盖」白名单带原因），把「看着支持、attach 后一条不出」的静默缺口钉成红灯

- **增强捕获对运行中的 PostgreSQL 应用 attach 后零条目（T-PgWeave）**：对已在跑的 PG 应用挂载增强捕获后，面板持续零条目（去重窗远未到、事件从未到达 IDE）。根因是语句级织入的登记名单（`StatementWeaver.SPECS`）只覆盖 MySQL 与 H2——attach（agentmain）路径下连接池的存量连接无法回溯 connect 包装（connect 面只包新建连接），语句面又没有 PG 实现类可 retransform，钩子无处落地即零事件（premain 路径因连接建立时已被包装、走代理面，此前 PG 能捕获，掩盖了该缺陷）。现按 javap 实测 + 真实驱动类字节织入/JVM 校验批量扩面：PostgreSQL 语句面 `PgStatement`/`PgPreparedStatement`/`PgCallableStatement` + prepare 面 `PgConnection`（openGauss 2.x 走 PG 驱动同享）；同批评估后一并登记 Oracle（`oracle.jdbc.driver.OracleStatement`/`OraclePreparedStatement`/`OracleCallableStatement`，prepare 面 `PhysicalConnection`）与 SQL Server（`SQLServerStatement`/`SQLServerPreparedStatement`，prepare 面 `SQLServerConnection`）。新增驱动类字节级回归守卫（登记谓词命中 + 织入 changed + 产物过 JVM 校验，含非法帧负向自证）钉住形态，mysql/h2 原用例零漂移。达梦经同一探针暴露织入器帧-局部变量既有局限（出口 `chop_frame` 与出口块读局部变量冲突，VerifyError），本轮如实不登记；该局限已由后续 T-DmWeave 以「入口捕获、出口读自有槽」改造解决并登记达梦 timed/prepare 面

- **预览首次点「执行 SQL」结果区空白、二击正常（T-FirstExecResultInvisible）**：打开预览的准备链（远程数据源需数秒）未落地时点执行，旧代码会再建第二条临时文件/会话/控制台链，两条链的执行代际递增与提交/取消判定交错——提交被取消或结果组件被预览链换掉并折叠，用户见「无 loading 无报错下方空白」。现准备链单飞：在飞时执行意图只排队（不再建第二链），准备完成即按 executePrepared 口径自动消费执行（onResultsReady 齐、错误回调归执行意图自身，排队执行失败不再静默卡死）；另把控制台内嵌的折叠语义从 previewMode 布尔归口为显式 embedMode（EXECUTE 恒展开，PREVIEW 仅结果区无内容时折叠）——旧形态全链执行的换入也带 previewMode=true 被折叠，是同一空白现象的布局侧共犯。单飞位悬挂超 60s 自动接管自愈，执行按钮不会因历史挂死族永久排队

- **个别增强捕获条目源码位置显示 `[<generated>]`（T-SrcGenFrame）**：增强捕获下经 Spring 代理调用 MyBatis-Plus `ServiceImpl` 继承方法（`list`/`getOne`/`saveBatch` 等，真实方法体所在类被框架前缀跳过）时，栈上最深非框架帧是 CGLIB 增强类帧（`$$EnhancerBySpringCGLIB$$` 族）——其 SourceFile 属性是 Enhancer 字节码硬编码的 `<generated>`（spring-core javap 实证）、行号恒 -1，而类名前缀即业务包名、codeSource 随宿主类落业务目录，agent 侧 `StackLocator` 的 L1 来源判据与上顶收敛都把它当业务帧选中，面板遂渲染 `[<generated>]`（真机实证：同批条目直调 mapper 接口的拿到真实业务行、经代理调 Service 继承方法的全部中招）。现主位置选择（L1/上顶收敛/判定缓存命中深帧探测/候选列）一律要求真实源文件，生成类帧让位给池中真实业务帧（=触发本次调用的调用方行）；仅池内无任何真实源文件帧（调度器直发/框架回调等真无主形态）时安全网原样采用，`[<generated>]` 保留作真无主信号

- **预览编辑器行注释前缀统一为 `--` 双横线（T-PreviewLineCommentDash）**：预览/控制台编辑器内 Ctrl+/ 此前插入 `#` 前缀——预览文件被方言预映射强制为 MySQL 方言，平台注释动作经 commenter 链取到 MySQL 的 `#`，对 PostgreSQL 执行报 `[42601] syntax error`。现对预览自建编辑器与原生控制台编辑器接管行注释快捷键：插入一律 `-- `、再按一次剥除，修复前残留的 `#` 行同样可剥（缩进保留、多行选区整段切换、一步撤销）；未打标编辑器直通平台原行为零变化，块注释 Ctrl+Shift+/ 不接管（MySQL/PG 语义本就一致）
- **原生控制台结果组件无收益摘取收敛（★A49）**：SQL 快捷模板及「日志转 SQL」的执行没有嵌入宿主，此前仍从 DBN 原生宿主摘取结果组件；现只在有嵌入宿主时组装及换入，避免扰动原生控制台。录制中出现的「0 rows」实为调用方传了不存在的表名，与该改动无关
- **SQL 快捷模板失败反馈偶发静默（T-SqlTemplateUx P2）**：EXPLAIN / COUNT / 抽样三动作的晚检失败会被宿主门控挡住，气泡与「定位到出错语句 / 复制错误信息」两个反馈入口都不出现；现失败链在门控后正确送达反馈面板
- **增强捕获「已挂载」气泡重复出现**：同一项目会话内多次触发挂载提示会反复打扰，现收敛为每项目会话一次

## [2026.10.9] - 2026-10-09

### Added

- **SQL 历史标签页常驻（T-HistoryTabAlways）**：历史标签页此前是条件页签——只有「开启自动保存」或默认历史目录下已有 `.sql` 文件时才挂载，且设置变更时会**把已挂载的页签摘掉**，于是未开启自动保存的干净项目里用户根本看不到历史入口。现双门禁整体拆除、构造期无条件挂载，空态沿用既有文案、零新增 UI；顺带修一处既有缺陷：历史文件的读端只认默认 `.idea` 目录，用户改过「保存目录」后写进去的历史文件在历史页里看不到——现目录解析单点化、读写同源，且保存目录变更即触发重扫

- **「最近执行记录」右侧面板可编辑（T-RecentEditable）**：与「SQL 日志单击列表弹出的预览浮窗」同效果——右侧 SQL 面板改为可编辑，可临时改字段值再复制（复制按钮与 Ctrl+C 都取改动后的文本）；自动折叠跟随设置。行号保持开启、内容恒为格式化（原拍板口径不变）
- **「最近执行记录」支持多选（T-RecentMulti）**：与 SQL 日志页同一套语义——Ctrl/Shift 多选、Ctrl+C 批量复制（逐行拼接纯 SQL）、多选时右侧编辑器按行序拼接显示（所见即复制）、状态行显示「已选 N 条」；「打开预览」取最后交互行，右键「复制时间戳」在多选下批量复制。单选行为不变

- **预览面板调用栈悬停调试器风格弹层（T-StackHoverUi）**：预览面板的调用栈区域悬停时弹出调试器风格弹层——结构化解析调用栈帧（`StackDigestFrames`），跳过尾部基础设施帧（Tomcat/线程池尾巴），锚定最深业务帧（Controller→Service 链）；帧数可配置（设置页「调用栈快照帧数」+ agent 侧双通道下发，默认 24 帧，范围 [12,64]）；尾部穿透补 spring web/boot 前缀；验收阻塞修复（日志预览识别/字面量恢复分支丢调用栈快照）
- **SQL → Java 反向转换能力扩展（T-SqlToJavaPromote）**：`GROUP BY` 建模 `.groupBy(...)`；`HAVING` 建模 `.having("...")`（聚合表达式原样透传）；`SELECT DISTINCT` 建模 `.select("DISTINCT ...")`；`FOR UPDATE` 建模 `.last("FOR UPDATE")`（与 LIMIT 并存合并单 last）；聚合/函数列（`COUNT(*) AS cnt`、`MAX(price)` 等）收集原文回落 `.select("expr AS alias")`（此前整体放弃致往返语义丢失）；`INSERT ... NULL` 值建模生成 Java `null`（此前报错）；`UNION / UNION ALL` 子查询解析（SQL 层往返经渲染还原，Java 生成层因 MP core 无 union() 方法降级为原文注释提示）；条件值参数化——`DATE_FORMAT(...) = '2024'` 形态生成 `apply("... = {0}", "2024")`（值/表达式分离）。
- **SQL → Java 方言宽容**：双引号标识符（`"member"`）、`0x` 十六进制字面量、反斜杠字符串转义（`'a\'b'`）、`DATE / TIMESTAMP '...'` ANSI 类型字面量；算术表达式 / `<=>` 空安全比较 / `ILIKE` 等无法静态映射的形态一律降级 `apply()` 透传（「任何条件都不挡路」）。
- **SQL → Java 返回类型自由输入（T-MapResultVo）**：「返回类型」字段（原「返回 VO」）改为可编辑组合框——自由键入任意返回声明（`List<Map<String, Object>>` / `List<HashMap<...>>` / `List<Object>` / VO 类名），一个控件承载全部返回形态语义；生成器按声明派生调用族：含 Map → `selectJoinMaps(wrapper)`/分页 `selectJoinMapsPage(page, wrapper)`（JOIN，MPJ）/`selectMaps`·`listMaps`（单表）族；含 Object → `selectObjs`/`listObjs` 族（单表；JOIN 场景无 `selectJoinObjs` 报错指路）；类名 → VO 语义（`selectJoinList(Vo.class, wrapper)` + `selectAs` 别名驱动）。Maps/Objs 族不带 Class 参数（1.5.8/MP 3.5.17 javap 实证）；正向识别 `selectJoinMaps` 调用与分页 Page 实参；MCP `sqlv_reverse_sql` 加可选 `maps`+`mapperVariable` 参数（默认不传零回归）。返回类型选择器补 Maps 分页声明 `Page<Map<String, Object>>`；返回类型声明项补类图标；返回类型固定候选并入「选择类」弹框前插；返回类型字段改照「调用类」同款形态（灰字占位标签＋点击弹选择）；返回类型字段去下拉（纯输入框＋选类按钮）。

### Changed

- **「最近执行记录」弹框化（T-RecentExecDialog）**：gutter 图标右键菜单「最近执行记录」由二级列表换代为浏览对话框——左侧列表直接复用 SQL 日志面板的条目渲染器（两行形态/类型色条/耗时与来源角标与日志页完全一致），右侧高亮编辑器展示参数还原后的可执行 SQL（后由 T-RecentEditable 由只读改为可编辑），选中切换/双击打开预览（预览后对话框保持在场，便于连续对比多条）；交互对齐「SQL 屏蔽规则管理」对话框（非模态/可拖拽/尺寸位置记忆）。空命中也弹对话框（状态行显示空态文案，原一闪而过的轻通知退役）；右键菜单、锚点快照校验与后台匹配链路不变
- **「最近执行记录」右侧编辑器恒为格式化 SQL（D91，取代 D88 的「切换原文」）**：编辑器显示只剩格式化一种形态（与预览「格式化还原 SQL」同源 formatter，主子句各占一行），长 SQL 不再挤成软换行长条；「查看原文」切换已按用户要求移除；编辑器上方两枚按钮改为**图标按钮**（图标取「日志转 SQL」结果区同款：格式化 `ReformatCode`、复制 `Copy`，文案走悬停），格式化按钮=幂等重排（格式化降级原文后可手动重试），复制取当前显示文本（经平台复制通道进 IDE 复制历史）
- **「最近执行记录」弹框列表右键菜单（T-RecentExecMenu）**：与 SQL 日志页右键同源六件——复制时间戳（受「显示时间戳」开关门禁，关闭时置灰）、屏蔽此 SQL（规则入库后该行即刻从弹框移除，气泡附「管理屏蔽规则…」直达）、发送到 SQL → Java、发送到日志转 SQL（工具窗口未创建时状态行提示）、跳转到 Java、跳转到 Mapper XML（定位不到即隐藏）；**不含**删除（弹框是浏览视图，不越权改全局日志缓冲）、方法级聚焦（锚点本身就是那个方法）、按请求聚焦、复制 SQL（按钮已有）。跳转/屏蔽/复制/送页签一律走日志页同一套实现（新增 `LogEntryJumpOps` 共享跳转原语，顺带消除实时页与历史页既有的一份重复实现）

### Fixed

- **SQL 复制快捷键按界面统一（T-SqlCopyShortcuts）**：此前只有单击预览浮层的 Ctrl+C 能复制，其余带 SQL 编辑器的界面（主预览面板、最近执行记录、屏蔽规则、回滚 SQL、SQL → Java 输入区、参数导入）以及「最近执行记录」的列表都无法用键盘复制——编辑器上按 Ctrl+C 走不到平台的复制动作、列表复制出的是渲染文本。现按同一套语义统一接线：编辑器内**无选中复制全文、圈选后只复制片段**（Ctrl+C 与 Ctrl+Insert 同义键）；「最近执行记录」列表的 Ctrl+C 改为复制纯 SQL（与 SQL 日志列表一致）。各界面原有的复制按钮/菜单不变
- **SQL 日志单击预览浮层 Ctrl+C 复制失效修复（T-ClickPreviewCopyRestore）**：单击 SQL 条目弹出预览浮层后按 Ctrl+C 复制不到 SQL、多选批量复制也被浮层打断。根因两条：①浮层为「弹出即可编辑」抢走键盘焦点（既有拍板，不回退）；②焦点落到浮层编辑器后，平台的复制动作在编辑器上取不到复制能力提供者，按键事件最终落回编辑器的默认复制——而无选中时它是空操作，于是「按了 Ctrl+C 毫无反应」（列表自身的复制链路本身正常，只是焦点已不在列表）。修复：带 Ctrl/Shift 修饰键的单击从第一击起不再弹预览（多选全程焦点不离列表，批量复制恢复）；浮层内 Ctrl+C / Ctrl+Insert 改为在编辑器自身的按键绑定层接管——无选中复制整条 SQL（与头部复制按钮同源同反馈），圈选片段时只复制片段；其余编辑器不受影响

- **单条错误上报「提交」没反应（T-ErrReportSubmitNoOp）**：从 IDE 的错误/冻结通知进入「报告到需求池」对话框后点「提交」，按钮不转「提交中…」、状态行空白、窗也不关——收集批次条目时对空容器做了裸索引（单条事件按设计不出批次分节，容器里没有复选框），抛出的越界异常被点击处理器外层吞掉，只在 IDE 日志里留一条 SEVERE（缺陷自 2026-09-15 起存在于此后的全部发行版）。现在容器访问全部带界，并且请求组装环节整体纳入兜底：万一组装失败，原因会显示在对话框状态行里（可原地改内容重试或转浏览器填写），不再「点了没反应」
- **重复的 SQL 预览图标与点击后弹框卡住（T-GutterDupFreeze）**：MP 链上出现假 HQL 锚点，同一行挂两枚预览图标，点开后弹框卡住关不掉。根因两条：①链内嵌 `.exists("select 1 from ...")` 令整条 wrapper 链源码被兜底当作 HQL 文本、被 `SELECT ... FROM` 正则命中（缺「首参须是字符串」门控）；②批量注册路径与链首 mapper 变量两条收录路径在同一行各挂一枚。修复：补字符串首参门控、源码文本兜底改空、批量注册路径让位；并把「按实体名找类」的全项目短名扫描改为索引构建期降级 + 有界扫描（上限 5000、可取消、命中即止），消除点击时持读锁连续 70 秒把 EDT 卡住、覆盖层窗口关不掉的机制

- **SqlToJavaPanel 两处 Throwable 捕获补 fatal 透传**：`SqlToJavaPanel` 两处 `catch (Throwable)` 未透传 `Error` 子类，守卫由红转绿（整段收口）
- **工厂链裸实参下带参 `exists` 被误判为链终结点，`EXISTS` 子查询条件整条丢失（T-ExistsChainTerminal）**：`exists` 在 MP 里同时是**条件方法**（`Join.exists(String, Object...) / Join.exists(boolean, String, Object...)`）与**链终结点**（`ChainQuery.exists()` 无参），PSI 定位层的终结点判定只按方法名匹配，二者又落在链尾时结构完全同形。于是 `service.list(Wrappers.<T>lambdaQuery().eq(...).exists("SELECT 1 FROM ..."))` 这类**裸工厂链直接作方法实参**（链内无 one/list/count/page 等真终结点）会把带参 `exists` 当终结点剔除——子查询条件从预览 SQL 里整条消失，且整条查询被误包成 `SELECT EXISTS (...)`，复制到数据库工具执行语义完全不同。现按实参个数区分（javap 实证 3.5.7/3.5.15/3.5.17 的 core 侧只有带参形态、extension 的 `ChainQuery.exists()` 才无参）：无参 `exists()` 仍是链终结点，带参一律作条件解析（布尔前缀照旧剥离为动态条件开关）；同一判据以 `isExistsConditionCall` 单点收口，供终结点筛选与 wrapper 变量接受门共用。`var w = Wrappers.<T>lambdaQuery()...exists(sql)` 声明形态同属此修复面（此前被同一名单拒为 wrapper 变量）。变量/分步/`new` 三种写法与 `notExists` 本就不受影响，各有回归用例钉住
- **调用类 MPJ 能力误报「无 MPJ 能力」**（真机实证：`DeviceInfoMapper extends MPJBaseMapper` 仍被误判）：「先贴 SQL 后选调用类」路径拿 stale 的能力判定（此前仅 SQL 解析链反查、选类回调不刷新）——现选类后后台重查 MPJ 能力与方法集再重生成。
- **列名→字段映射驼峰归一 + 多候选实体静默取首明示**（真机实证：`role_id` 等列大列表回落字符串）：列名查询双向归一（snake_case↔camelCase，含 `@TableField` 显式驼峰列）；同表匹配到多个实体时静默取首个现于状态栏列出全部候选与已选项（如不符可开启「手动选择实体」切换）。

## [2026.10.7] - 2026-10-07

### Added

- **参数字面量与枚举常量自动预填（T-JpaParamOrder F6）**：`setParameter("status", OrderStatus.PAID)` 这类字面量/枚举常量调用自动预填参数框，用户追问「为什么这些常量没有回显」后补齐
- **SQL 日志「滚动到底部」+ 尾部跟随（T-SqlLogPerf）**：SQL 日志工具栏新增「滚动到底部」动作——一键跳列表底并恢复跟随；跟随态下新 SQL 到达自动贴底，向上滚动阅读即自动停跟随（滚回底部/点动作恢复，IDE 控制台同款习惯）。此前 log 包无任何滚动控制，并发灌入时新条目只进模型、视口原地不动（用户体感「监听加载有延迟」的主形态）

### Fixed

- **JPA 链式 `setParameter` 参数在 SQL 预览中整体错位修复（T-JpaParamOrder）**：链式 `em.createQuery(...).setParameter(a).setParameter(b)...` 写法下预览渲染的参数值整体串位（用户实测 `setParameter("locationStatus",…)` 写重后五个条件值全部错位、尾参被丢弃，出现 `warehouse_id='TC'` 这类张冠李戴），参数面板行值却显示正确。双根因：①链式调用的 PSI 是嵌套结构，参数收集按前序遍历先外后内，收集顺序＝书写顺序的**逆序**；②渲染/复制时第 i 个 `?` 配第 i 个参数名的纯位置配对，重复参数名把参数序列撑到多于 SQL 占位符数，错切后尾参直接落空。修复三刀：收集后按参数表偏移归位为文档序（非链式分语句写法本就文档序，零影响）；同名命名参数去重保首现序（JPA 覆盖语义）；渲染与「复制可执行 SQL」改按名回填（HQL `:name` 占位符名序，同名占位复用同值），与 setParameter 书写顺序彻底解耦——位置参数混入时保守回退按序回填。附带修复「表： long」：`createQuery(hql, Long.class)` 的结果类型 Class 此前被当实体解析、面板表名误显 `long`，现非 `@Entity` 的结果类型回落语句头实体名解析真表；同名写重时参数区尾部新增灰字提示（运行时以最后一次为准）。测试：先红三例（链式收集序实测逆序实锤、写重 6 set/5 名序列与用户截图反推逐字节一致、乱序 set 渲染错位）＋摘修复复红反向验证，定向 88 例全绿
- **参数占位启发式复合词误报修复（O-111 用户 demo 实测跟进）**：`locationStatus` 这类复合词此前被参数占位启发式误配为集合占位，现不再误配
- **并发大量 SQL 日志下监听与历史加载性能修缮（T-SqlLogPerf，20261006-1020 开发计划）**：日常 IDE 实测并发压测约 65 条/秒持续灌入、8708 条/19MB 历史文件加载 15~16.6s（超线性劣化）后的五处修复——①历史二级列表改**滚动追加**（首屏 30 条 + 滚动逼近底部才续写；原 invokeLater 链对 8708 条排 290 个 EDT 脉冲全量排空，无论看多少全部进模型）；②历史页浏览态 refresh 不再每次**全量重读当前文件**（(lastModified,length) 快照判定，未变直接复用已解析条目——实测同一浏览窗口 19MB 被解析 3 遍）；③历史解析**单遍化**（每块 joinToString→lines()→joinToString 三份拷贝砍到一份，解析语义逐字一致）；④去重判定锁内 O(n) 全表扫描改 dedupeKey→最近时间戳 **O(1) 索引**（并发下三通道写线程与 EDT snapshot 抢锁的大头；入队/淘汰/裁剪/开关/清空/删单六维护面等价性守卫钉死，摘修复必红）；⑤实时列表全量重建链**防抢占**——风暴期 200ms 一次的新刷新此前反复重启重建链致列表卡首屏 30 条，现进差分前同步补完在途链。另热路径新增阈值触发耗时探针（idea.log 检索 `[T-SqlLogPerf]`，单次 >100ms 才打，常态零噪音）供真机对账。agent 接管期桥侧嗅探最小化一项经复核被 T-AgentLogTime 既有定案（日志时间无条件采集）推翻，维持不动

### Changed

- **帮助页 / Marketplace 自定义页文案精简**（`html/marketplace-custom-page.html`，用户令「文字内容多」优化）：功能矩阵 27 个「说明」单元格压缩到一行级——MCP 工具行由十工具逐名枚举＋理念句（约 200 字）收敛为能力面概述（渲染 SQL / 表结构 / EXPLAIN / 日志还原 / 回滚预案等 + agent 兼容与逐工具门控），增强捕获行剥离注入确认 / 24h 冷却细节（FAQ 第 8 条已承载），多租户 / 自动折叠 / 历史定位等长单元格同步瘦身；「为什么选它」要点去与矩阵重复的细则、标语盒三行合两行。全部功能名、New / Ultimate 标签、触发方式、FAQ 八条、快捷键与链接零删减，页面可见文字 5005 → 3973 字符（-21%）；`HelpUiTest` 仅断言资源可加载与非空（无文本断言），零影响。另新增 **Markdown 版 `docs/发行说明/marketplace-custom-page.md`**（整页复制进 Marketplace → Documentation 自定义页编辑器直接使用）——该编辑器仅渲染 Markdown（`<style>` / class / 内联 CSS / 纯 CSS 手风琴均被剥除），原 HTML 版保持不动、专供 IDE 内帮助按钮 JCEF 渲染；New / Ultimate 徽章以官网托管的同款配色 SVG 药丸图内联承载（`sql-visualizer.jvtools.cn/badges/tag-new.svg` / `tag-ultimate.svg`，Markdown 无 CSS 无法做药丸，图片徽章与 HTML 版观感一致），FAQ 由手风琴改为小节标题。发行流程文档（`docs/发行说明/Marketplace发布流程-说明文档.md`）§10.2 / §11 已同步登记自定义页更新步骤与「md + html 两版同步维护」约定，HTML 版头部加配套注释。两版各内联三张演示动图（Wrapper 静态预览 / SQL 日志 / MCP agent 调用），以官网 `/demo/*.gif` URL 引用——插件 zip 体积零变化，帮助页离线时动图不显示、页面其余内容照常（html 侧 lazy 加载 + 暗色边框适配）

## [2026.10.6] - 2026-10-06

> 预先整理于 2026-09-30，发行日 2026-10-06（版本号按「版本号即发行当日日期」规则预定）。范围核算基点＝**v2026.9.23 发行包的打包点 `0ebf3c4`**（用户已装 zip 所含内容），而非标签 `2026.9.23` 当前指向——该标签其后曾为源码包一致性两度前移，标签树里已含本版部分内容但发行包不含。

### Added

- **`@Embedded` 嵌入值对象识别补全（T-Embedded）**：用户报障「插件不能识别 @Embedded」，调研定缺口三处全量闭合——①**嵌套点路径覆写（G2）**：JPA 规范要求嵌套嵌入的列名覆写用 `name="zipcode.zip"` 点路径，此前 `@AttributeOverride` 只按裸名查找、点路径覆写静默丢失——现按「实体根点路径（`address.zipcode.zip`）> 嵌入相对点路径（规范例 2 形态 `zipcode.zip`）> 裸名兜底」三级查找、点路径优先，类级覆写键随嵌套链传递、字段级相对键逐层合并；②**Spring Data 形态（G1）**：`@Embedded.Nullable` / `@Embedded.Empty` 捷径注解此前落成伪单列、裸 `@Embedded` 的 `prefix` 丢失——现双轨判定（注解可解析按全名、不可解析按注解文本三形态）接通识别，`prefix` 按官方语义拼在嵌入对象每一列之前（同一值对象多处嵌入防撞车）；③**MP 混合注解实体（G3）**：`@TableName` 与 jakarta `@Embedded`/`@Embeddable`/`@EmbeddedId` 共存的实体此前在 Wrapper 预览、批量模板与 CRUD 生成里产出 `update_info` 伪列——现值对象字段展平为宿主表列。真机走查再抓出派生查询缺口并随轮修复：`findByUpdateInfoCreatedTimeAfter` 这类嵌入段驼峰路径此前在派生查询 WHERE / ORDER BY（含 `Sort.by` 字面量属性）被映射成伪列 `update_info_created_time`（SELECT 全列展开与 `@Query` JPQL 链本就正确，唯派生查询中招）——`TableInfo` 新增 `columnByEmbeddedPath` 按「嵌入字段名 + 首字母大写内层字段名」拼接匹配展平列，`DerivedQueryConverter` / `JpaQueryEnhancer` 两处消费接入，非嵌入的拼接属性仍走蛇形兜底不误判。测试：实体解析五形态 + 点路径覆写 + SD 形态 + 派生查询 WHERE/ORDER BY 映射与反例，先红后绿、反向验证读数在案；沙盒 runIde 真机两用例闭环（`@Query` JPQL 一次通过、派生查询缺陷抓出即修复复测）

- **自研框架场景跳转落点双修复与 JAR 业务帧反向名单（T-ToolSiteBizFrame）**：SQL 执行点在业务自研工具类里的两个「跳转上顶到上层调用方」机制一并收口——①判定缓存「身份在场」粒度不足：同一 Service 方法先直发一条 SQL 后再经业务工具类发第二条时，缓存的主位置身份（该方法）在后续栈上作为祖先帧必然在场，校验照过、主位置被钉在「调用工具类」那一行；现缓存命中后在比缓存身份更深的调用链段里找首个业务来源帧，找到即改用并刷新判定（直发形态快路径零反射，健康调用零成本）。②业务工具类以依赖 JAR 形态运行时被来源判定当第三方帧、主位置上顶到第一个目录帧；现设置页新增**「JAR 业务帧包名前缀」**——语义与「源码捕获帧过滤前缀」相反（名单内包名的帧即使来自 JAR 也按业务帧对待），随 CONFIG 热下发（`bizJarPrefixes` 键 + 回执扩严格四键），agent 侧 L1 与缓存命中路径共用统一业务来源判据；跳过前缀照旧只跳框架帧，把 JAR 业务包登进跳过栏仍会使跳转失效（该语义不变）。复现载体＝自研语料工程 E28~E34（先红后绿），真机走查与语料 HTTP 冒烟待 MySQL 走查轮
- **前缀登记格式校验与一键修复（T-PrefixValidate）**：设置页两栏前缀（源码捕获帧过滤前缀 / JAR 业务帧包名前缀）随输入即时校验——非法行（只允许字母、数字、下划线、$ 与点，建议以「.」结尾）、同栏重复条目、同一前缀跨栏冲突（运行时跳过栏静默优先、业务帧登记不生效）在输入框下方汇总提示，多问题时显示问题数与首条、悬停看全部；**一键修复**一次完成逐行 trim、丢空行与非法行、同栏去重、跨栏冲突按跳过栏优先从业务帧栏剔除，无问题时提示行自动隐藏。判定逻辑独立纯函数（单测覆盖），面板只做展示与回写
- **信创方言补全族：OceanBase 与 openGauss（T-DialectXcFamily，O-63）**：方言注册表 9 → 11——新增 `OceanBaseDialect`（MySQL 模式：backtick 引号、LIMIT、NONE 折叠）与 `OpenGaussDialect`（PG 族：双引号、LOWER 折叠），EXPLAIN 支持面表与 URL 推断三处（IDE 推断 / agent 角标 / MCP 链）同步登记 `jdbc:oceanbase://`、`jdbc:opengauss://`、`jdbc:gaussdb://` 三个前缀（各自官方文档证实）。openGauss 形态经在册真库引擎级验证——并据此推翻「PG 族 = ON CONFLICT」推定：openGauss 的 upsert 实为 `ON DUPLICATE KEY UPDATE` MySQL 形态，`renderUpsert` 按真机证据落地；`LIMIT 1,2` MySQL 形态在 openGauss 被 PG 语义静默错解（0 行）一并钉进用例。OceanBase 全形态为文档级已验、环境受限未验证（在册无 OB 真库），如实留账
- **SQL 日志屏蔽（T-SqlSuppress，O-69）**：保活心跳类 SQL（如 `SELECT 1`）持续刷屏日志列表——现可在日志列表右键【屏蔽此 SQL】一键屏蔽，支持多选（不同语句各成一条规则、已存在自动跳过）；工具栏新增【管理屏蔽规则】（漏斗图标）与右键【管理屏蔽规则…】双入口打开同一管理对话框：规则列表（模式摘要/创建时间/已拦截 N 次计数）+ 右侧 SQL 语法高亮只读预览（带行号），新增/删除/清空即时生效、关闭即生效。匹配口径＝还原 SQL 空白规范化后精确匹配（复用去重指纹），`SELECT 1` 与 `select  1` 命中同一条规则、大小写敏感与既有规范化一致；规则应用级全局生效、独立存储不进设置同步，上限 500 条超限拒新增；屏蔽动作三层反馈——列表存量行立即消失、balloon 可直达管理对话框、管理对话框实时命中计数；删除规则后仍在缓冲内的条目恢复显示（已入队丢弃的不可恢复，界面文案明示）。后续走查返修两段（2026-09-24）：管理对话框分栏与规则行对齐日志列表形态、匹配口径追加尾分号剥离（规则粘贴态带 `;` 与日志还原 SQL 互命中）；并新增可选**结构匹配**（默认关、按规则手动开启或一键全部开启）——开启后按语句形状匹配，参数值不同的同形状 SQL 一并屏蔽（字符串字面量与裸数字参数化为 `?`，引号标识符与标识符内数字保留）。管理对话框支持拖拽缩放与尺寸记忆（O-80，`DialogWrapper` 默认固定尺寸放开 + `DimensionServiceKey` 记忆，最小 560×360 兜底）
- **无别名 HQL 属性映射盲区修复（T-HqlNoAliasProp，O-71）**：预览无别名形态 HQL 时，`WHERE stationCode = ?` 这类裸属性与 `updateInfo.BE_DELETE = 0` 这类嵌入段占限定符位此前残留属性名不转列名（O-57 别名作用域映射只覆盖带别名形态）——现收敛在 `JpaAliasTableResolver` 单文件：新增 `mapBareProperties` 裸词映射（字面量分支前置 + 函数调用负前瞻 + 子句关键字/已知限定符/TRUE·FALSE·MEMBER 等排除），嵌入段占限定符位按 `column.embeddedParent == qualifier` 判据剥离产出裸列名（带别名三段形态逐字不变）。**契约变更（显式登记）**：O-57「裸属性透传不回归」保守契约推翻——透传产物本就不可执行，属修复非回归。测试：探针转正 `HqlBarePropertyMappingTest` 10 例 + `HqlAliasColumnMappingTest` 契约改造 3 例，RED 与反向验证 8 红同形态、实施后定向 31 条全绿；用户场景产物与 Hibernate 真实语义一致（`WHERE STATION_CODE = ? AND BE_DELETE = 0`）。
- **通用 XML 内嵌 SQL 识别（T-XmlInlineSql，O-72）**：RFListPage 这类自研框架 XML（根元素名不固定、SQL/HQL 写在自定义标签的 CDATA/文本里）此前被 mapper/pages/hbm 三套「标签名+父标签名」白名单全部挡下——无 gutter 图标、右键/Alt+Shift+Q 弹「未找到」。现新增作为三套白名单之后的**兜底第四通道，锚定内容不锚定标签名**：叶子标签首段文本以 SELECT/INSERT/UPDATE/DELETE/WITH/REPLACE 开头（大小写不敏感）即认领，任意根元素/任意框架生效；载体标签自身或祖先的 `type="hql"/"jpql"` 走 HQL 转换管道（复用 hbm 命名查询链，别名作用域属性列名映射自动生效），转换失败或实体不可解析**回退原文直显不抛错**，原生 SQL 直显带 `?` 占位符参数表；右键/Alt+Shift+Q 的光标定位、全文件候选与选择区候选同步追加载体兜底，多语句弹选择栏（与既有 XML 候选交互一致）；既有 mapper/pages/hbm 文件由排除集合保证零双图标；设置页「界面与操作」新增总开关（默认开）。附带判别性实测：本平台 `XmlText.text` 对 CDATA 返回带 `<![CDATA[` 包裹的字面全文而非展开内容（首跑 11 例红实证），检测器统一剥包裹；同口径缺口经延伸修复收口——抽共享 `xml/XmlDirectText.kt`（`directTextOf` 直属文本拼接 + CDATA 剥包裹 + trim），`HbmXmlEntityResolver` 与 `previewHbmNamedQueryTag` 两处 hbm 命名查询提取点改走共享口径，旧「CDATA 展开」非判别性断言改判别式（钉死包裹不得残留）。测试：新增 26 例（RF 真实样例/根元素改名/CDATA 与纯文本/排除集合防双图标/HQL 实体转换与回退）+ 既有回归 51 例全绿；反向验证三条读数达标（摘认领→RF 图标红、摘排除→mapper/pages 双图标红、摘 HQL 管道→转换红）；hbm CDATA 延伸修复反向验证 8 例红、定向 5 类全绿。
- **XML 预览 List 参数按签名拆分多值渲染（O-81，T-XmlListParamSplit）**：`List<String>` 签名的集合参数在值框输入 `PI,WP` 此前被渲染成 `IN ('PI,WP')` 整串单值——两个根因：IN 形态探测对 `IN` 与 `(` 之间只容忍恰一个空格，mapper 排版换行即漏判；签名 COLLECTION 信息未参与回填组装，拆分后被集合恒引号档再包一层。现新增 `XmlParamBackfillHints` 纯函数：签名 COLLECTION 无条件按逗号多值渲染，引号按元素类别派生（文本加引号、数值裸渲染，与 O-78 foreach 元素同口径），显式 typeHandler 豁免，无类型信息维持原形态；IN 探测放宽为任意空白串（多 `?` 列表仅首位命中的语义钉住不变）。端到端复现 `IN ('PI,WP')` 先红 3 例，改后定向全绿

### Changed

- **空参数填充策略三态化，默认改为占位符 `?`（T-EmptyParamFillTernary，O-79）**：未填写的参数（含 foreach 集合元素）默认保留 `?` 待填提示，不再默认渲染 `NULL`——NULL 会静默过滤行（如 `amount >= NULL` 恒不匹配），不易察觉有参数未填。需要可直接执行的 SQL 时在 设置 → 空参数填充策略 切换 NULL / 空字符串档；已在设置里持久化过 NULL / 空字符串的用户保持原档不受影响。
- **注入识别不了项目类型的弹窗改引导开启增强捕获（20260924 定案）**：拦截器自动注入无法识别项目类型（非 Spring Boot + MyBatis-Plus 工程）时，结果弹窗此前只给一个「确定」并让用户参考手动配置示例——现改为引导弹框：默认按钮「开启增强捕获」走与缺位置引导（O-66）同一编排（置位开关 + 授权确认 + 重启生效提示一条龙；agent 通道不依赖项目类型、不改工程代码），取消静默返回；已开启已授权的用户维持普通警告。双语基础文案同步去掉手动配置指引（docs/instrumentation/SqlSourceInterceptor.kt 示例文件保留，手工配置路线仍在，只是不再主动指路）。
- **MCP 工具线全动态化，兼容性验证五目标全绿（T-McpDynamicToolset）**：v2026.9.23 的 MCP 工具类以静态类型引用平台 `com.intellij.mcpserver` API，Marketplace 静态验证在 243/251 平台报兼容问题（该通道此前未上架此形态）。现整线改为 jar 字节码零 mcpServer 类型引用——基类反射化桥接、工具集声明退役改运行期 ASM 壳注册（simpleName 保持 `SqlVisualizer` 前缀=分组名不变）、audit 改 Kotlin intrinsics 透传绕开 243 stdlib 缺失的 SpillingKt；243/251/253/262/263 五目标验证全 Compatible，262 沙盒十工具端到端读数与改造前逐字一致。对用户行为零变化（MCP 能力仍需 IDEA 2025.2+，十工具清单与门控不变）
- **源码捕获两前缀输入框可拖拽分栏与默认加大（T-FramePrefixResize）**：设置页「源码捕获帧过滤前缀」与「JAR 业务帧包名前缀」两框由焊死等高改为垂直分栏——拖拽中缝重分配两框高度、比例跨重启记忆；默认 3 行 24 列加大为 5 行 40 列（首选高保底 100px、分栏拖拽下限 60px），宽度随设置对话框拉伸、占位文案不再截断；「自动注入源码捕获拦截器」标签补「（推荐使用增强捕获）」后缀，术语对齐相邻的增强捕获开关

### Fixed

- **MCP 工具真机全失修复：动态壳字节码生成去 ASM 依赖（T-McpDynamicToolset 真机 ASM 不可达）**：20261005 用户把打包插件装入日常 IDEA 2026.2 后，MCP 服务器里本插件十工具全失——真机日志实锤唯一断点＝工具集动态注册生成壳类时 `NoClassDefFoundError: org/objectweb/asm/ClassWriter`（六轮复现；同会话门控过滤注册成功，证明 MCP 插件探测与注册链全通）。根因：平台 262 自带 asm 库，`org.objectweb.asm` 因此是平台已知包，插件 classloader 对该包 parent-first 接管下**插件自带的 asm jar 不可达**、平台 asm 又位于对插件不可见的内部库 jar——「自带 asm 免平台可达性差异」前提被真机证伪；而开发沙盒用的平台不含该库，故动态化上线时的沙盒十工具端到端绿是假绿，该形态此前从未真机验证。修复：壳类字节码（`extends 工具类 implements McpToolset` + 唯一构造器，major 61 与原版逐语义一致）改由自研 `TinyClassFileWriter` 按 class 文件规范手写生成，零外部依赖、不撞平台包名；asm 依赖移除、发行包不再携带 asm jar（−118KB）。工具注册链/「暴露工具」分组名/设置页门控/审计全不变。新增守卫「mcp 包零 `org.objectweb.asm` 编译期引用」（ASM 引用回归即红；先红后绿两读数在案）；真机复验在用户日常 IDE 重装后对账（注册行 + tools/list 十工具 + 端到端调用）
- **premain 注入不再落入 Gradle 测试与 IDE 任务的 fork JVM（T-GradleTaskInjectScope，O-73）**：开启增强捕获后，`-javaagent` 此前会经 init script 传播进 Gradle/Maven 任务 fork 出的全部 JVM——从 IDE 工具窗跑 `test`/`runIde` 等任务的 fork 进程也被挂上 agent。现按任务语义收窄：测试族（test/check/verification/surefire 等）与 IDE 族（runIde/buildSearchableOptions/prepareSandbox 等）不再注入，`bootRun`/`run`/`quarkusDev` 等真实应用运行任务照常注入，非 Gradle 的普通 Java/Spring Boot 运行配置行为完全不变；跳过时提前退出，不落盘 agent jar、不开协商端口，判定异常时按原行为注入兜底（绝不影响任务本身）
- **T-SQL 控制流批次切分两处误合并（T-SqlSplitterTsqlGuard，O-60）**：①`BEGIN TRAN/TRANSACTION/DIALOG/CONVERSATION/DISTRIBUTED` 等非块形态此后方文本中任意位置的 `END` 词（如 CASE 表达式）误武装块计数、后续所有顶层 `;` 不再切分——整段脚本并成一条送执行；此类 BEGIN 不再武装；②`IF @x=1 BEGIN SELECT 1; END` 换行后接下一条语句（T-SQL 惯例 END 后分号可省）此前被并成一条——块深度归零的顶层 `END` 现产生隐式语句边界（声明段内例程体的 END 不受影响，Oracle 匿名块/DELIMITER 存储过程语义逐字节不变）。定向 81 例（先红 5）全绿，切分消费方回归 159 例全绿
- **回滚产物含 `SET IDENTITY_INSERT` 时静态检查误报与默认执行不完整（T-RollbackIdentityParse，O-64，P19 收口）**：①含 `SET IDENTITY_INSERT [user] ON; INSERT …; SET IDENTITY_INSERT [user] OFF;` 的回滚产物走无界写静态检查此前报「无法解析语句结构」（JSqlParser 对 T-SQL `SET` 语句解析期抛错，五种表名形态实证全败）——现检查前按精确形态剥离 identity 包装语句再解析（单表引用 + ON/OFF + 干净边界；该检查面同时服务用户手写输入故不宽剥，剥不到维持 fail-closed），SQL Server 与 DM8 双方言受益；②执行对话框 Statements 选择此前默认只勾第一条（＝第一条 `SET … ON`），不逐项勾选直接执行时只切了开关、INSERT 不跑——identity 包装产物现默认整批直跑（执行期副本覆写，不弹选择层、不改全局设置与缓存），普通多语句产物行为不变
- **MCP SELECT 白名单误杀同名标量函数（T-SelectGuardScalarExempt，O-61）**：`SELECT INSERT(name,1,2,'x') FROM t`（MySQL 串函数）此前被只读闸门粗扫按 `insert` 关键字误拒；`SELECT TRUNCATE(price,2)`（MySQL 数学函数，8.0 手册 12.6.2）同形误拒——现对「写动词后随可选空白 + `(`」的标量函数形态豁免（DBX 同款判据 + 逐词出处登记：insert/replace/truncate 三词，replace 此前已豁免），豁免安全性由结构闸保证（能到达粗扫的输入必已解析为单条 SELECT，真实写语句到不了这一步），`INSERT INTO`/`UPDATE (t)` 等真实写形态回归用例钉住不变
- **SQL Server 方括号 SQL 被 MCP 只读闸门整类拒绝（T-SelectGuardScalarExempt §八解析收拢，用户确认载体）**：产品方言层为 SQL Server 自产的方括号形态（`SELECT * FROM [user]`）此前在 `sqlv_explain` 等只读链路上因解析器不支持方括号而 fail-closed 拒绝——现 MCP 闸门解析入口改走共享 `SqlAstParser`（开方括号支持），方括号 SELECT 可进入既有结构判定（单语句 / 非 INTO / 非锁读 / 粗扫四道闸一条不少，多语句走私等负样本四组判据全数保留），fail-closed 兜底路径原样不动
- **方括号 SQL 在性能建议与批量合并链静默降级（T-PerfSweep7 T-PS7-03）**：`SqlPerfAnalyzer` 与 `BatchPredicateMerge` 的解析入口此前对方括号语句解析失败即降级（AST 性能规则整体不命中 / 合并预览判不可合并）——现统一改走共享 `SqlAstParser.parseSingle`，方括号语句的 AST 规则与合并预览正常生效；连接错误分类器的 DDL 目标提取同步收拢（行为等价）
- **agent 通道慢拨号被误判为正常掉线（T-PerfSweep7 T-PS7-02）**：agent 发送循环的退避复位与 fastDrops 判据此前从拨号开始时刻起算——拨号耗时超阈值才建连的场景（连上即被对端关闭）被误判为「存活超阈值正常掉线」而复位退避；现改按建连成功时刻起算，慢拨号 + 立即关闭正确计入 fastDrops 并触发退避换端口
- **foreach 集合元素渲染双缺陷修复（T-ForeachItemRender，O-78）**：`List<Integer>` 等数值集合在 foreach 值框输入 `1,2,4,5` 后，预览渲染 `IN ('1','2','4',?)`——数值元素被误加引号成字符串，且部分值丢失留裸 `?`。现元素值按集合元素类型渲染（数值裸渲染、字符串/日期保持引号），且任意输入节奏下所填值全部完整回填（渲染帧内播种，不再受界面防抖重投递影响）。连带效果：foreach 元素与普通参数一样纳入「空参数填充策略」（未填写且有签名类型信息时按设置渲染 NULL/''）。
- **XML 预览对无 ew 参数语句误报「无 Wrapper 参数」红色警示修复（T-EwStatementScope，O-77）**：同一 mapper 文件里其他语句带 `${ew.customSqlSegment}` 时，预览普通语句（如 demo 的 selectOrdersByCondition）会误报「方法 … 无 Wrapper 参数（ew），无法展开 MP 占位」——占位识别域从整个文件收窄为当前语句原文（含 include 展开后内容），同文件他语句的占位不再记账到本语句；顺带收敛跨语句不同变量名占位污染与跨命名空间 include 占位漏检，语句外注释里的占位不再记账。
- **控制台捕获在「只开 JdbcTemplate DEBUG、无参数行」的工程里零产出修复（T-ConsolePendingFlush，O-70）**：关闭增强捕获后仅靠控制台通道时，语句行之后没有同线程后续行的语句（未开 TRACE 参数行、Tomcat 按请求新建线程）此前会一直停在解析桶里不产出（面板显示「已扫描 N 行 / 产出 0 条」）——现按「静默 1 秒」判定语句已完整并交出，轮询每拍兜底一次；同时修掉 2026.2 上停止后重启捕捉时旧 filter 摘不掉导致的重复解析。
- **MCP 真机走查三项观察收口（T-McpWalkFindings，真机十工具端到端走查全绿后收口）**：①`sqlv_render_sql` 的 line 参数指向语句标签行（即编辑器 gutter 标注的行号）时报「找不到语句」——定位锚从行首改为**行内首个非空白字符**（标签行行首是缩进空白，语法树沿父级爬不到语句节点），纯空白行顺延最多 2 行，错误文案补操作提示；②`sqlv_mapper_check` 空参模拟对含动态分支的语句 6/10 误报 `DANGEROUS PARSE_FAILED`——真因链＝mapper 渲染产物保留源 XML 换行缩进、注释剥离后空行变「真空行」，JSqlParser 5.3 简单模式解析失败时**静默返回 null 而非抛异常**，落成无归因价值的空指针——共享解析槽入口空白规范化治本（确认流与回滚链同时获得真空行免疫）＋解析入口对 null 响亮防御（残余失败带输入摘录），输出补 `simulate risk note:` 归因线索行；③`sqlv_schema_context` 成功路径首行披露实际命中的数据源（`source: …`），未指名时标注 `auto-resolved` 并附 pin 提示（跨源静默解析两次真机实证：schema 可能来自非意图库）。反向验证＝五处摘除六用例全红；mcp+execute+sql 三包定向 1070/0 绿，testFast 全量绿
- **增强捕获确认去重窗两属性的初始化顺序陷阱（初始化顺序守卫抓出）**：`AgentManager` 的 `consentAskGuardMs` / `lastConsentAskAtMs`（R2 去重窗）声明在 init 块之后，而 init 注册的 SETTINGS_CHANGE 监听上升沿回调链会同步读它们——若设置变更事件在构造期同步到达，去重窗宽度读到 JVM 默认值 0（去重失效、可能双弹）且弹窗时刻表为 null（NPE）。两属性声明上移到 init 块之前（测试缝区块内），初值与语义零变化；守卫回归绿。
- **首次启用增强捕获首轮运行零捕获修复（T-FirstUsePremainConsent，用户报障）**：第一次使用插件、在提示开启增强捕获弹窗点「确定」后 SQL 捕获并未生效，重启项目才正常——两层根因叠加：①时序上注入确认出厂未达成，首轮 Run 启动前 `-javaagent` 注入被跳过；②能力上 agent 只在驱动 `connect` 时包装连接，attach 兜底不能回溯包装 attach 前已存在的连接——Spring Boot/Hikari 池化连接全部建在此之前，该轮所有 SQL 都走旧连接（沙盒复现日志实证：CONFIG 启用三次回执后 4 个 HTTP 请求期间零 SQL 事件）。最终形态为**确认前置到「开启」时刻**：设置页勾选开启（上升沿）与引导弹框「开启增强捕获」在开启那一刻同步弹一次注入确认，授权持久化先于任何 Run——此后每轮启动即带 premain、连接从建池起就被包装，首轮即完整捕获（去重窗吸收引导链「置位+发布+请求确认」毫秒级连发的第二次请求，只弹一个框）。两道兜底：订阅执行监听后**补扫已在跑的主配置进程**（堵「项目刚打开就 Run、事件早于订阅」的静默竞态）；EDT 前提不成立的边缘路径回落 attach 链确认，attach 兜底挂载成功后新增能力边界通知（如实告知「挂载前已创建的连接不在捕获范围，重新运行项目后完整生效」，每轮至多一次）。拒绝/关闭增强语义不变（24h 冷却只管弹窗频率）。**出厂态首启静默修复（R3）**：出厂即「已开启但未授权」的形态不会产生设置变更上升沿，「开启时刻确认」在该形态永不触发——现**项目打开即弹一次授权确认**（先于任何 Run，同意后首轮启动即带 premain、捕获完整）；补扫主配置判据同步勘误（243 平台 `RunContentDescriptor` 无 `getRunProfile`，旧判据致补扫结构性空转零诊断——改 JVM 进程判据 + 逐描述符跳过原因日志与汇总读数）。反向验证：摘上升沿确认 → 行为用例红、摘补扫接线 → 守卫红；agent+config 全包回归 335/0 绿。
- **增强捕获确认流测试隔离缺口修复（发行门禁暴露）**：`AgentManager` 是项目级单例（跨测试类/用例复用同一实例），`AgentManagerFallbackTest` 与 `SourceCaptureGuideEnableFlowTest` 的 setUp 漏复位确认去重窗——T-FirstUsePremainConsent R2 引入去重窗（`consentAskGuardMs` 默认 1500ms）后，前序用例设过的 `lastConsentAskAtMs` 会让本类的确认请求被去重窗吞掉、`consentProvider` 回调不触发（断言收到 null）；`AgentConsentFlowTest` / `AgentPremainConsentTest` 早已按此口径复位，这两个类漏改，R3「项目打开即确认」入口上线后污染路径激活，全量 testShards 首次暴露（此前的 testFast 快测桶不含这两个引用平台类的用例，未覆盖）。补 setUp 复位（`consentAskGuardMs = 0` + `lastConsentAskAtMs.set(0)`）与既有口径一致；**单方法隔离跑通过**坐实为测试隔离缺陷而非生产缺陷（生产单项目单实例，无跨项目污染）。定向四类复跑 26s 绿。
- **JPA/HQL session 通道 UPDATE 实体名提取缺失与嵌入列映射修复（T-HqlUpdateEntityMap，用户报障）**：无 FROM 子句的 HQL UPDATE（`session.createQuery("UPDATE …")` 自定义 DAO 形态）此前表名与 `booking.updateInfo.createdTime` 这类嵌入属性路径原样透传——三处 FROM-only 实体名提取正则全不命中，表名 / 属性映射整链跳过只剩参数替换。现实体名提取收敛单点 `HqlEntityNameExtractor`（语句头优先＝UPDATE/DELETE/INSERT 头 > FROM，规避 UPDATE 带子查询时误命中子查询实体，五份拷贝收敛一处）；单表 UPDATE 渲染剥别名（对齐 Hibernate 真实产物 `UPDATE t SET col = ? WHERE id = ?`；raw 透传文本不剥别名登记为已知边界）
- **JPA 通道 DELETE 全表删除误报修复、UPDATE 警示补齐与字面量保护（T-JpaDeleteWhereGuard 及同构普查批，用户报障 + 「其他功能类似问题一起修复」）**：JPA/HQL/JPQL 链构造 DELETE 时模型条件树恒空、全表删除警示按模型而非 SQL 文本判定——任何带 WHERE 的 JPA DELETE 都误报 BlockAttack。现 `JpaUpdateParser` 新增 DELETE 头解析（顶层 WHERE 白名单解析、列引用剥别名；解析失败维持空透传不抛异常，真无 WHERE 时警示照常触发）。同构普查另修两族：①警示通道不对称——JPA 链无 WHERE 的 bulk UPDATE 此前静默不警示，EasyQuery / MDS / Querydsl 的 update 分支同样缺位，统一补齐（含 EasyQuery `updatable(entity)` 无主键时 notes 失实修正）；②语句头 / 字面量假设类缺陷四处——实体名替换无词边界与字面量保护（`OwnerInfo` 误命中 `OwnerInfoHelper` 前缀成 `unknown_tableHelper`、`like '%UserEntity%'` 被吃成 `'%user%'`、FROM 实体引用扫描吃字面量致驱动错表映射），新增 `JpaSqlLiteralMasking` 按「掩码→替换→还原」统一防护
