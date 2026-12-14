---
name: project-dialect-auto-inference-gap
description: O-145 SQL 预览自动方言推断方案与 2026-10-15 dev 实施状态；来源 PSI/模块 UUID/生成链/临时 PSI/执行双闸已落，旧日志无精确 URL 与 V178 真机仍保守留验。
metadata:
  node_type: memory
  type: project
  originSessionId: sess_ad332535-bd92-4f2d-971c-8a9ea1b6e93d
---
2026-10-14 用户真机报障：IDE Database 工具窗已有 PostgreSQL 数据源，SQL 日志条目也显示 `[PostgreSQL]`，但“工具 › SQL Visualizer › SQL 预览”的“智能推断（跟随数据源）”仍显示“未检测到连接，暂按 MySQL”。随后用户明确下一版本目标：插件应做到“真智能”，默认无需用户在 SQL Visualizer 内重复配置方言，并要求调研 IDEA 原生“SQL 方言”和“SQL 解析作用域”。

## 当前根因与影响

- SQL 日志徽章来自**该条 agent 事件的 JDBC URL**：`AgentEvent.url` 经 `AgentEventAdapter` / `JdbcUrlDialects` 固化成 `[PostgreSQL]`。日志转预览只带 SQL/参数，当前不会把该条 URL/方言交给渲染决策。
- SQL 预览的 `DialectRegistry.effective(project)` 独立推断：项目最近 `AgentUrlRegistry` URL > `DataSourceUrlProbe.firstUrl(project)` > MySQL。`firstUrl` 按 DatabaseTools 列表取第一条非空 URL，没有源文件、SQL PSI、模块、Resolution Scope 或执行目标上下文。
- 设置页另有多项目错误：`PluginSettingsPanel.refreshInferredLabel` 用 `openProjects.firstOrNull()`，可能展示另一个项目；探测缓存 TTL 5 秒且设置页不监听数据源变化。
- 预览/执行私有 SQL 文件当前经 `DialectPreMapping` 强制映射 MySQL：只有已有 MySQL 映射会保留，PostgreSQL/Oracle/DM 等非 MySQL 映射会被覆盖。
- 错误方言会改变分页、标识符引用、UPSERT/CRUD、复制与可执行 SQL，不只是标签。它**不会直接改选执行连接**，实际目标仍由 DatabaseTools Runner/用户选择决定；风险是“按 A 方言生成 SQL，再执行到 B 数据源”。

即时规避仍是手动选择具体方言；这不影响 SQL 捕获。该缺口并非 2026.10.13 新回归，既定发行不因此阻断，但不可宣称已可靠支持多项目/多模块/多数据库自动识别。

## JetBrains 官方语义与本地反编译结论

官方文档：

- SQL Dialects：<https://www.jetbrains.com/help/idea/settings-languages-sql-dialects.html>
- SQL Resolution Scopes：<https://www.jetbrains.com/help/idea/settings-languages-sql-resolution-scopes.html>
- Language Injections：<https://www.jetbrains.com/help/idea/using-language-injections.html>

### SQL Dialect

- 方言决定 DBMS 语法、方言检查与方言补全；未设置时为 Generic SQL。
- 有效继承是文件/最近目录 > Project > Global > default。`<None>` / `<Clear>` 表示继承上层。
- 本机 262 反编译证实 `com.intellij.sql.dialects.SqlDialectMappings` 的 `getMapping(Project, VirtualFile)` 会处理 `VirtualFileWindow`、original file、父目录、Project 与全局/default；243/253 保留核心签名。
- `getConfiguredMapping` 含目录/Project 继承但不含最终 default；`getImmediateMapping` 才是精确键。映射值应按 `Language.id` 对齐，禁止依赖具体实现类。

### SQL Resolution Scope

- Scope 回答“表/列/schema 到哪些 datasource/database/schema 中解析”，可关联一个或多个数据源；不能取集合第一项，也不能从方言名反推唯一数据源。
- `com.intellij.sql.dialects.SqlResolveMappings` 持久化到 `.idea/sqldialects.xml`，值是内部 `TreePattern`。有效层级为文件 > 最近父目录 > Project；未配置时 `getMapping()` 默认返回 `ALL_DATA_SOURCES`，所以“有结果”不等于用户明确绑定。
- 243 已核实 `com.intellij.sql.dialects.SqlDataSourceMappings.getDataSources(PsiFile)` / `getProvidedDataSources(PsiFile)`：先归一 `originalFile` / top-level SQL file；`DataSourceProvider` 非空时优先，provider 为空才回落 Resolution Scope，forced datasource 再参与收口。两者结果禁止二次合并投票。
- 253/262 的 `SqlResolveMappings` 签名已反编译一致；`SqlDataSourceMappings` 精确跨版本签名仍是 V178 前提。DatabaseTools 这些类位于 impl jar，不是稳定 OpenAPI，必须走反射桥和 243/253/262 签名门禁。
- 官方只证明 Java/Kotlin string、XML tag/attribute**可以**注入 SQL，不保证 Mapper XML 或任意字符串自动形成 SQL PSI。只有真实 injected SQL PSI 才交给平台 datasource-resolution API；不得自行伪造 injection。

## O-145 真智能方案

计划文件：`docs/开发计划/20261014-1252-T-PreviewDialectAutoInferMultiModule-SQL预览多项目多模块Maven自动方言推断-开发计划.md`，占号 O-145/R95/D155/V178。2026-10-15 已在 dev 完成代码实施：实际 SQL PSI/模块 key、UUID 被动学习、注解/XML/Wrapper/JPA/HQL 全入口、临时 PSI 与 session/active console 双目标闸均在场；最终冻结 `bbf695a1` 的五片+external **7534/0/0/10**、agent **164/0**，243/253/262 均 Compatible。代码证据不替代 V178 真机/真库。

### 第 0 基础件

新增瞬态 `PreviewSourceContext`，贯通原始 host PSI/VirtualFile、实际 SQL PsiFile（普通或 injected）、模块键、来源类型、日志精确 JDBC URL和本次选择的数据源 UUID。当前多数入口只传 `文件名:行号` 文本，必须先修上下文漏失；`PreviewResult` 不持久化这些平台对象。

新增两层模型：

- `DialectDecision`：渲染方言结果、平台 Language ID、数据源集合、证据、置信度与 `RESOLVED/AMBIGUOUS/CONFLICT/UNAVAILABLE/MANUAL`。
- `ExecutionDialectCheck`：把既有渲染决策与本次选中的目标数据源方言比较；执行目标是提交前事实校验，不参加已有渲染结果的普通投票。

### 渲染证据顺序

1. 用户明确手动方言（`MANUAL`）。
2. 从日志/历史打开时，该条目的精确 JDBC URL（只属于该条预览，不能被恢复出的当前文件 scope 或项目 last-agent 覆盖）。
3. 实际 SQL PSI 的 configured/provider 数据源上下文：唯一数据源=强证据；多数据源同方言=只确定方言、保留集合；多方言=`AMBIGUOUS`。默认 `ALL_DATA_SOURCES` 只作为项目候选目录，不冒充显式绑定。
4. 无数据源上下文时，读取原始/injected VirtualFile 的 IDEA 有效 `SqlDialectMappings.getMapping`。
5. 用户在某模块首次选择并执行数据源后，被动学习 `(Project,moduleKey) -> datasource UUID`；模块绑定是冲突修复工具，不是默认必配入口。
6. 无 configured scope/provider 时，仅在项目唯一受支持数据源或全部候选方言一致时采用共识；项目级 last-agent URL 只有能证明模块归属或不存在多方言冲突时才采用。
7. 仍无法确定则 `UNAVAILABLE`；可兼容回退 MySQL，但 UI 必须写“未验证”，不得伪装成已推断 MySQL。

执行阶段：自动模式目标不同则按目标重新求决策、重渲染并重建 PSI/Runner；手动模式目标不同返回 `MANUAL_CONFLICT`，不能覆盖用户手动值或直接执行；目标未知时 SELECT 与 DML/EXPLAIN 按风险分流。

### 临时 PSI 与 UI

- 删除硬编码 MySQL，插件私有 preview/exec 文件按 `DialectDecision.platformLanguageId` 映射；只写插件拥有的临时文件，绝不改业务源文件映射。
- UI 文案改为“自动识别（IDEA 上下文与运行时）”，展示结果、来源、模块、候选集合、置信度与冲突；全局设置页不再显示第一个打开项目的状态。
- 正常路径优先复用 IDEA 已有设置与运行时上下文，用户无需主动配置插件方言；只有证据缺失/冲突才突出模块绑定或手动选择。

### 实施门禁

- W0 先扩展 `PlatformSignatureChecker`：核验 `SqlDialectMappings`、`SqlDataSourceMappings`、`SqlResolveMappings`、`LocalDataSource`；继承方法须用 `getMethod` 而非只扫 declared methods；覆盖 253 `isGlobal()` 与 262 `getStorageScope()==DSSS_APPLICATION` ABI 分流。
- V178 保留项：253/262 `SqlDataSourceMappings` 精确签名；Java/Kotlin/Mapper XML 真实 injection 覆盖及 243/253 `VirtualFileWindow` 方言继承；数据源 UUID/URL 稳定性；执行目标变化后的安全重渲染；mapping/scope 低成本刷新。
- 反向验证必须覆盖：恢复 `firstUrl`、强制 MySQL、绕开 original/injected PSI、多方言取第一项、移除 project identity、改错跨版本签名、目标方言冲突仍执行。
- 第一阶段不扫描 Spring/Quarkus/Micronaut 配置猜数据库；后续只能作为低置信证据，且须匹配现有 IDEA 数据源 UUID/URL。

**Why:** 目标不是新增另一套配置，而是让插件消费用户已经在 IDEA 中配置和运行出来的真实上下文，并在证据不足时 fail-closed。Dialect 和 Resolution Scope 正交：前者定语法，后者定对象解析集合；任一方都不能单独证明唯一执行数据源。

**How to apply:** 实施时先贯通源上下文、再落反射签名门、再统一生成/PSI/执行事实源；禁止继续按第一项目、第一数据源、显示名相似度或默认 `ALL_DATA_SOURCES` 猜归属。关联 [[project-dynamic-unload-barriers]]、[[project-agent-enhanced-capture-consent]]、[[project-embedded-col-prefix-gap]]、[[project-pending-plans]]、[[project-release-workflow]]。
