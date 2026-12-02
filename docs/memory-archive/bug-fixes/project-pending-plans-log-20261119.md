---
name: project-pending-plans
description: 在册未闭环项与立项纪律速览（20261119 第三十七次精简轮刷新：R40 审计 27a54cfa4 实测已推双仓、testgap 残项折入、5 个悬空 wikilink 改指归档、trio「待点名合 master」订正为已合已发行、合流债重测 dev..master=87）——权威=仓库 docs/开发计划 与 git 实测，此处仅防存在性遗忘
metadata:
  node_type: memory
  type: project
  originSessionId: sess_a7da9e6d-9d69-44c9-be03-fe008c42cd45
---

# 在册未闭环项 / 立项纪律（速览索引）

> 权威=仓库 `docs/开发计划/`、`docs/调研报告/` 与 git 实测；本文件只防「存在性遗忘」。**2026-10-31 第 77 版升版**：原册（20260916-1730）「〇、全量待实施总表」节为现行权威（含 D200~D207/S1/S2 全部在途项+推荐方案），另有 **§〇-己 实施组织与分支编排（G0~G8 分组+并发铁律）** 与 **§〇-庚 分支/工作树清理记录**；旧正文一~七节降为历史档——查待办先看该节。**同日执行进度**：第一波（留底/转正/R15 六张落站）已全部完成；**G1 已合入 dev**（dev 先快进 master `087fcace`，再合 `t-fr45-integration`→`9cad9f52`、`t-magpie-gems`→`072db331`；`t-sql-insight` 按用户令不动）；G2~G5 已派四路子代理在 `t-dev-tidy`/`t-dev-split`/`t-dev-r45`/`t-dev-newbatch` 四个工作树并行（用户令：本次不收并发数量限制、全部只跑定向测试、**任何分支不得合 master**、最终全量）。已交付任务的实施细节在 `docs/memory-archive/`（索引 README.md，bug-fixes 219 + pitfalls 85）与各计划文档 §实施记录；合流债/分支拓扑/真机复验债的现行状态=项目 MEMORY.md「进行中」节 + git 实测，本文件不再维护快照（旧快照曾多代叠写全部删除）。

## 未闭环项（引用前先 git 实测）

- **T-GetterNamer 两轮已完成、推双仓、CI 绿（2026-11-29，`0123ace3e` + `aaf0a118e`）**：
  - 第一轮（MyBatis 域）：`getterToProperty` 无条件小写首字母 → `Entity::getURL` 反解 `uRL`，带
    `@TableField`/`@TableId` 声明时预览出伪列。规则收成 `NamingStrategy.getterToProperty` 一处，
    **五个入口统一**（ArgResolver / WrapperLocator / ExpressionEvaluator / Ognl×2）。定向 61 例、
    testFast 5362 例、CI `46264568993` 8/8。
  - 第二轮（JPA / Spring Data 域，子代理三源取证）：属性名三处改 `decapitalize`（`PartTree` 的
    `Part.java`、投影的 `BeanUtils.findPropertyForMethod`、QBE 的 metamodel 属性名，`URL` 全部保留）；
    列名/表名兜底 12 处从 MP 口径 `toSnakeCase`（`u_r_l`）改为 Hibernate 物理策略 `hibernateSnakeCase`
    （`URL → url`、`URLPath → urlpath`）。定向 15 类 383 例、testFast 5367 例、反向验证 8 红。
  - **已知边界（不是待办，是本轮明确不动的）**：①`NamingStrategy.toSnakeCase` 保持 MP 口径（`URL → u_r_l`），
    与 Hibernate 不是同一规则，两域各用各的；②`JpaEntityResolver.inferTableName` 受用户设置
    `tableNameInference` 驱动，类名含连续大写时仍给 `u_r_l_path`（可用 `@Table(name)` 纠正）；
    ③Hibernate 7.x 把数字当断词边界（`user2Name → user2_name`），本仓按 5.6/6.x 口径。
  - 计划册 `docs/开发计划/20261129-2030-T-GetterNamer-*.md`（§5.2 排查表 + §11 第二轮取证与读数）；教训 L122。
  - ⚠️ **合并期教训**：这一轮八路并行时，主控曾因「分支基线落后 master」把 T-GetterNamer 的成果
    误判成「被子代理回退」，见 [[pitfall-branch-behind-master-false-revert-alarm]]。

- **T-EmitLossResidual（D295~D302）八路已全部合入集成分支 `t-emit-residual-integrate`，未合 master
  （2026-11-30 凌晨）**：接 T-EmitLossSweep 的下一层——那批修「解析器 `when` 分支产不出 / 搬运丢字段」，
  本批修**三类不同机制**的残留：API 签名对不上（Str 族）、单点语义错（`selectFilter`/`last`/OR 挂载点）、
  留痕通道整体缺失（四家自有解析器）。
  - **D295**（`5baf6422b`）：三家非 wrapper 链（EasyQuery/Mds/Querydsl）走 `convertOtherOrm`，
    那条路**从不调 `buildWarning`** → 留痕到不了面板、且没有零条件守卫。方案落点与计划假设不同：
    三家 Preview **本来就有** `statement` 字段，所以模型零改动、`convertOtherOrm` 一行未改，
    水管收在 converter 内部（`converter/UnknownMethodsWarning.kt` 五个纯函数，与 `buildWarning` 同源）。
  - **D296**（`9e0b5bc14`）：MPJ Str 族 4 个方法（`groupByStr`/`orderByStr`/`orderByAscStr`/`orderByDescStr`）
    按官方签名解析。**关键实测**：`listOf(...)` 在 PSI 层是单个 `Placeholder`，真实形态是「永远解析失败」
    而非「布尔变列名」（后者只在手工夹具可达）；`rawTailFragment` 式的空绿也出现了（摘 `WrapperLocator`
    两名 → 0 红）。
  - **D297**（`e1f80a303`）：`rawTailFragment` 改「取最后一条」（原「最后一条非 limit」在混合链上双错）、
    `limit` 覆盖式赋值改条件赋值、`DeleteStatement` 补 `rawTail`、`or()` 后丢失条件时 `orPending` 复位。
  - **D298**（`85511029f`）：`selectFilter(Class, Predicate)` 按传入类取列（原用主表列 + 套主表别名，列集与别名双错）。
  - **D299**（`3329adbf9`）：留痕粒度从方法名升级为 `方法名(实参摘要)`（与 D290 的 `callSummaryLabel` 同源），
    同批更新 15 个测试文件的断言。
  - **D300**（`bafd4b428`）：EasyQuery E1~E13（E10 最危险：`sets.isEmpty()` 会降级成「全列 SET」）。
  - **D301**（`6c2276199`）：Querydsl Q1~Q7（Q5 最危险：列解析失败会压缩下标 → **值错位**）。
  - **D302**（`942c0d75a`）：Mds M1~M6 + Xbatis X1~X3，外加一条**独立根因**：MDS 官方比较工厂名全带
    `is` 前缀（`isGreaterThan`），名字表写错导致四类条件一律静默丢失。
  - **合并期实测**：D295 × D300/D301/D302 在三个 converter **真冲突 16 块**（水管叠加在留痕之上）；
    D297 × D299 两处测试**真语义冲突**。合并态 `compileKotlin`+`compileTestKotlin` 已过。
  - **仍未完成**：全包定向读数（converter+ui+psi）→ 合 master → 推双远端 → CI。计划册
    `docs/开发计划/20261129-1700-T-EmitLossResidual-*.md`（§一侦察结论 + §二车道 + §4.1~4.8）。
  - **新登记缺口（另立即做）**：①`MpjLambdaConverter.parseSelectAll` 也忽略首参 Class（D294 只修了共享版）；
    ②`select(Class, Predicate)` 真实 PSI 下首参未解析成 `EntityRefArg`；③QD `BooleanBuilder` 的
    `new BooleanBuilder(pred)` 初始谓词从未生效；④`docs/架构设计/其他ORM官方API覆盖矩阵.md` §4
    把 `whereObject(dto)` 标 ✅ EQ5 但代码里没这条分支——矩阵与代码不一致。
  - 机制与新 API 事实详见 [[reference-other-orm-tracing-and-api-signatures]]。

- **D264 / D278 / D279 已全部并入 master（2026-11-29，`51e57cc00`）**：用户 11-27 知乎评论区报的
  「Wrapper 经工具类处理后条件丢失」这一系，三册都已收口、CI 全绿（run `46176817873` = 0 失败）。
  - **D264**（`43a2899f3` 合并）：Wrapper 跨方法边界丢条件。七个修复项（递归展开 / 返回值形态 /
    自引用赋值不切段 / 伪条件守卫 / 未知方法可见化 / 条件链拒绝产出 / lambda 块体筛选）
    + 3 处「各自全绿、合并后出错误 SQL」的合流缺陷。用户报的形态已解决。
  - **D278**（`51e57cc00`）＝D264 附录 A 的四条遗留缺口：写族 `unknownMethods` 可见性、
    子查询 sink 相通、静默白名单按 `WrapperType` 分区、识别但解析失败留痕。
  - **D279**（`f2293569f`）：`DemoMpChainAnchorCensusTest` 行号漂移（master 长期红的唯一剩余项）。
  - **仍未做**（另立条目才做）：①`MpjQueryConverter.JOIN_METHODS` 没补 `fullJoin` 渲染——
    字符串版 `MPJQueryWrapper.fullJoin/union/...` 现在会报红字（可见）但 SQL 里仍缺该 JOIN，
    属「从静默变可见」不是「补上了」；②缺口 E 只改首批三支（`last`/`having`/`orderByStr`），
    其余 `when` 分支的 null 语义未逐个审定。
  - 教训入册 **L116/L117**（判定条件放宽要收窄候选角色 / 名字族规则两侧同源）、
    **L119**（断言外部文件物理行号会把该文件下一次编辑变成自己的红）。

- **T-SilentLossSweep（D284~D287）已并入 master（2026-11-29，`f869db84b`）**：接 D264/D278 的
  下一层缺口——**D278 修「未识别方法要可见」，本批修「已识别但产出为空/错」**（名字认得，
  既不该进 unknownMethods、D278 机制对它完全无效，但用户看到的东西仍少或错且零提示）。
  三条子任务在独立分支/工作树并行，主控复核后合集成分支再合 master。
  - **D284**：字符串版 MPJ 联表补全 `fullJoin` + 自定义 `join` 关键字；**计划外发现**
    `leftJoin("t on cond")` 内联 ON 整段被旧实现丢弃 → 渲染成无 ON 的 JOIN（笛卡尔积）。
  - **D285**：四个 join 解析入口失败留痕（此前 `mapNotNull` 直接过滤，JOIN 消失无痕迹）。
  - **D286**：`groupBy`/`orderBy*`/`selectMax..Count`/`selectFunc` 共 12 个标签零产出留痕。
    反例守住 `select()` 空实参、`in()` 空集合、`select(Class,谓词)` 零列（合法空语义不报）。
  - **D287**：真缺口不是「last 静默」（D278 已覆盖），是 `LambdaDeleteConverter` 丢弃
    `parsed.limit` —— 解析成功却被整段丢弃。同族 `DeleteJoinConverter` 一并收口。
  - **验证**：各分支 28/28、28/28、12/12；合并态 **64 类 / 1015 例 / 0 失败**；
    新增 `SweepInteractionProbeTest` 3/3 验三条机制叠加互不掩盖；13 组反向验证。
  - **仍未做**：①**条件族 20+ 分支的 null 语义**未审定（与写族口径纠缠，
    `addConditionFlagged` 的 null 被 `or()` 状态机共用，属独立缺口）；
    ②字符串版 `union`/`fill`/`from`/`around` 仍未实现（只在白名单保持不静默）；
    ③`UpdateJoinConverter` 的 limit 属「能力未实现」非「解析后丢弃」。
  - 计划册：`docs/开发计划/20261129-0400-T-SilentLossSweep-解析层静默丢内容全族收敛-开发计划.md`

- **T-EmitLossSweep（D289~D294）已合 master 并推送双仓、CI 全绿（2026-11-29，`0cf396609`）**：
  合并态 347 类 3603 例 0 失败 + `EmitLossInteractionProbeTest` 3/3；CI run `46231437428` 8/8 success；
  收尾另补两笔：CHANGELOG 漏账修复（`6230e5ee0`，D290/D292/D293/D294 四条整条没落、D289/D290 缺哈希）、
  教训 L120/L121 入册（`39a53623e` / `e0059a8b5`）；最终 CI run `46232898437` 8/8 success。
  **`t-emit-loss-sweep` 分支与 6 个工作树已清理**。
  接 T-SilentLossSweep 的下一层——上一批修「解析器 `when` 分支内部产不出」，本批修
  **「解析产物已对、但搬运时被丢弃」**（解析器正常、`unknownMethods` 也是空的，上一批机制完全无效）。
  - **D289**（`3b8d062bf`）：`countConsumed` 分支重建 `SelectStatement` 只搬 6/17 字段 →
    `COUNT + GROUP BY` 渲染成全表计数（**结果形状反向**）；同族 `SqlPreviewService:425` 实体更新分支丢
    `rawTail`，`service.update(entity, wrapper.last("AND ..."))` 的防超发兜底**从未被渲染过**。
    改法＝`base.copy(...)` 只覆盖目标字段；`last` 判据抽成共享 `rawTailFragment`。
  - **D290**（`8162943a4`）：`selectCollection`/`union`/`from`/`around`/`fill` 五个结构方法失败被
    `?.let{}`/`mapNotNull` 吞掉（且都在静默白名单里）；`joinFailureLabel`→`callSummaryLabel`、
    `isSkippedJoin`→`isSkippedByConditionFlag` 泛化；**实施中发现 `around(boolean,...)` 的 false 是合法空语义**。
  - **D291**（`28253a446`）：四处子语句未传 `unknownSink`（D278 只补了 `subQueryCondition` 一处），
    且子语句用 `generate` 非 `generateWithParams` → **参数来源整体错位**；
    `fromSubQuery` 由 `Pair` 扩成 `FromSubQuery(sql, outerAlias, params)`；
    **共享 sink 必须同批传 `silentFamily`**，否则子链里 `selectAll`/`setAlias` 会误报。
  - **D292**（`983507eda`）：条件族 20+ 分支 `return null` 两档语义。**推翻了上一册的划界理由**——
    「留痕会与 `or()` 状态机纠缠」不成立（`addConditionFlagged` 的 null 只是**不消费** orPending，
    无副作用）；真正约束是**留痕方式**：走名字池安全、插占位 `Condition` 会破坏 OR 分组。
    **另推翻「`in` 空集合语义反向」**——真实源码 `in(col, List.of())` 变 `ValueArg(Placeholder)`
    渲染 `IN (?)`，`:693` 只在夹具可达。A9 断言方向也纠正为「进入拒绝态并点名失败方法」。
  - **D293**（`91840336c`，主控亲做）：`first`/`comment` 的 `?.let{}` 无 else 致纯运行期片段整条丢失；
    多次 `last()` 取第一条 → 改 `lastOrNull`（见 [[reference-mp-last-overwrite-and-count-sql-semantics]]）。
  - **D294**（`e52ce64d4`，主控亲做）：**白名单放行但 converter 没实现**——`selectAll` 与
    `fill(…, Class, …)`，是 D278 白名单判据本身的反例。**回归抓到自伤**：给 `selectAll` 加提前
    `return` 让 `selectIgnore` 整条跳过（两者在 MPJ 里可同时出现），改串行后复绿。
  - **合并态**：4 处手工解冲突（`rawTailFragment` 的 `firstOrNull` 覆盖 D293 的 `lastOrNull`、
    label 函数重复、union/from 要同时带 D291 sink 与 D290 留痕、`joinFailureLabel`→`callSummaryLabel` 改名），
    另修 D289 测试的 `Pair`→`FromSubQuery`。教训入册 [[pitfall-merge-state-semantic-overwrite]]。
  - 计划册：`docs/开发计划/20261129-1130-T-EmitLossSweep-产出侧静默丢弃全族收敛-开发计划.md`（§9.1~9.6）
  - **仍未做**：`groupByStr`/`orderByStr` 官方签名是 `(boolean, List<String>)`、本仓按「多字面量实参」
    解析 → 布尔字面量 `true` 会变列名（产出 `GROUP BY true`）；`selectFilter(Class, Predicate)` 忽略首参
    `Class`；四个自有解析器（EasyQuery/Querydsl/Mds/Xbatis）的留痕通道整体缺失（量大，另立）。
    另：`limit` 与非 `limit` 混合链的覆盖语义（MP 只有一个 `lastSql` 槽）、删除族多次 `last` 行为审定
    （D293 只修了写族两处）；D292 遗留＝去重粒度仍是方法名（同链两个 `eq` 失败只留一条）、
    `eq(a).or().eq(bad).eq(c)` 的 OR 分组语义与 MP 不对齐。

- **T-XmlEntityDecode 已实施、真机点验未做（2026-11-27）**：用户报「XML 中转义符解析有问题」——`<sql id>` 片段预览把 `&gt;=` / `&lt;=` 带进 SQL（复制/执行必然语法错误）。根因＝平台 `XmlText.text` 是 PSI 源文本（实体原样、CDATA 带包裹），三条 PSI 原文链（通用内嵌 SQL / hbm 命名查询 / 独立工作台整段转义）漏解码；mapper 语句 / 注解 / iBatis / pages / MCP 走 DOM，本来就正确。修法＝`XmlDirectText.decodeXmlTextSegment`（CDATA 感知、单趟只解一次、含数字字符引用）。**已落**：`b8e2fcfc7`（代码）+ `c083df834`（文档），定向 6 类 89 例 0 失败，反向同补丁 18 例 6 红 12 绿、还原后 18/0/0。**剩**：runIde/真机打开同形态片段点预览确认显示 `>=`（本册没跑 GUI）。详见 [[pitfall-psi-xmltext-entities-not-decoded]]。
- **D238 MCP 工具清单热重挂只列前 1~3 个（20261119 发现，P1 未解决）**：动一次 MCP 总开关后 `tools/list` 从 11 掉到 1~3（恰是注册顺序前 N 个），EP 自检证明 11 个都在、设置页仍列 11 个分组 ⇒ 坏在平台「toolset 展开」层；已排除旧包/配置持久化/门控默认值/EP 名/静态声明/EP 非 dynamic；重放补丁无效，下一步先撤补丁回基线再最小实验。详见 [[project-d238-mcp-toolset-expansion-partial]]。
- **D233/D234/D235 已合 master、未发行（20261119，用户拍板「现在合流推送主分支跑」）**：
  - **D233/D234**（分支 `t-standalone-exec-ii`，已推双仓后删除未做）：`2b6467f9e` 生产+测试（7 文件 293 行）+`2fbc46cc3` 计划册；定向 8/8、反向两处各恰 2 红。**两条范围收敛（别重新推导）**：①`SqlPreviewPanel.executeSql(forceChoose)`（`SqlPreviewPanelExecution.kt:1262` internal 扩展）已含完整执行链（Schema 校验/DML 确认/`${}` 门/未知参数门/占位对账/快照登记/方言闸/控制台内嵌）⇒ 工作台执行入口只是薄动作；②`PreviewResult.perfWarnings` + `SqlPreviewPanelResultView.buildPerfSegments` 已存在 ⇒ 体检只需 resolver 补填，无双报。**不含回滚快照接入**（前置 #5 t-rollback-preexec，接缝=既有 `registerRollbackSnapshotIfNeeded`）。
  - **D235**（分支 `t-nplus1-aggregate`）：子代理两度失败（并发限额→配额）但实现已落盘，主控接手修 5 处（`Registry.is` 反引号 / 文案断言改 bundle 同源 / 泵 EDT / 值匹配替代 `===` / **渲染必须用 model 里的实例——入队分发 `#N` 序号影响 header 宽度，2px 偏差即点不中**）；定向 14/14、反向恰 3 红。子代理已证伪计划册「徽章在 rail 矩形」前提，改片段 tag 命中。三坑合册见 [[pitfall-platform-test-edt-pump-instance-and-locale]]、[[reference-intellij-renderer-fragment-tag-hit-test]]。
  - **合流与 CI（三轮已收口）**：两分支 `--no-ff` 合入 master（`2055f311c`/`b229a6c37`）零冲突，合并态定向 22/22；CHANGELOG `[Unreleased]` 三条 `bfae533c5`；**首轮 run 44447731812 分片 1/2 各 1 红**——`SqlLogPanelRequestFocusTest`(10→12)/`SqlLogPanelFocusTabTest`(4→6)，根因＝D235 把摘要 label+按钮塞进 `focusTabBar` 撞既有「前缀+N chips+尾项」组件数守卫；修法不改期望＝新增 `nplusOneSummaryBar` 独立一行（`846c66f3f`）；**二轮 44449905477 与三轮（文档）44451130651 均 success**；教训入 LESSONS **L85**（`f8f008b13`，见 [[pitfall-shared-ui-container-component-guards]]）。
  - **验收文档**：`docs/验收文档/20261119-1130-v2026.11.17之后全部用户可感变更-功能验收文档.md`（`66eca04b6`，33 项 A1~A13/B1~B6/C1~C6/D1~D5/E1~E3：路径/步骤/期望/回退开关 + 3 处负例 + not run 声明 + 8 个 Registry 开关总表）；**已推双仓**，用户正照此走真机 GUI。
  - **真机走查结论（20261119 下午）**：①B2/B4 功能通过（红徽标命中、聚合进得去）；②发现**去重开关与 N+1 检测隐藏耦合**（去重未勾 → 徽标恒不出现）→ 评估册 `5d133c3d1`（成本实测 3.8µs/条）→ 用户拍板「按推荐来」→ **D237 已实施 `5dfae3264`**（窗口戳无条件登记 + ShardingSphere 同纳 + **整张删掉无界累积的 `structureKeyByDedupe`**，改用条目自身 lazy structureKey；反向恰 2 红；WindowBuffer 6→8 全绿）+ 回填 `d385b64c8`，双仓已推；③摘要行样式重做 `9a489db5b`（用户反馈"极不协调"）。详册 [[project-d237-dedupe-nplusone-coupling]]、[[feedback-summary-row-visual-harmony]]。
  - **下一步（等用户）**：①D237 真机复验——去重**不勾**打 `/mpj/perf/n1` 应出红徽标；②照 33 项验收文档走完 GUI；③`[Unreleased]` 攒 3 新增 + 2 修复（排版重做/D237）待转正批（转正时同批带 D211 update.json + D214 描述补词 + D222）。**D236 仍待点名**。

- **第四十二轮全分支调研（20261119 0801，提交 `b7fee7280`/`0a82f410c`）新立项三件**：D233 独立工作台执行环 + D234 粘贴即体检（合成「独立工作台二期」，**实施等 #5 回滚快照合流窗**，开工前先证伪「独立链复用 executeSql/数据源记忆」前提）+ D235 N+1 徽章聚合视图（与其它 `SqlLogPanel` 改动攒同一窗口；聚合组数==徽章桶数一致性用例钉死）；D236 反馈入口可发现性维持待点名。R42 关键事实：route→master 冲突面 8→9 文件、insight→master 16 文件（每晚一轮涨一轮，D220 裁决成本恶化证据）；zMyBatis PR #548/#550 已合并（执行环收口，只差 0 tag/0 Release）；32766（MyBatis SQL Analyzer，1,182 下载已超我方 1,129）下轮竞品表收录。权威=计划册 `docs/开发计划/20261119-0801-长期打磨路线图-增量更新-开发计划.md`（V241 判据在册）。

- **v2026.11.19-beta.1 已发行（2026-11-19，全链闭环）**：范围＝`2026.11.17` 之后 66 笔——SQL 预览独立工作台整批 + HD 吸收五项（D215~D219）+ PerfSweep31/32 + T-McpGlobalBreakHardening 批（含 263 三钩子、子页广播两个真缺陷修复）。发行提交 `b2a1d0729`、CI run 44374665772 conclusion=success、GitHub Release 450431730（prerelease）/ Gitee 1325786（[3/3] Verified）；落账提交 `b6967b075` 已推双仓。**R40 的唯一 P0「40+ 件未发」由此大幅收窄**（dev/insight/route 线仍未发的增量引用前 git 实测）；Marketplace 未上传（内测不收，正式版/转正时用户手工）。update.json 仍停 2026.11.17-beta.1（用户本人维护）。发行后按用户口径「新功能→修复→优化」重排了用户可见更新日志（[[feedback-user-visible-changelog-ordering]]），Gitee 正文已 PATCH、zip 内嵌文本随下版。MCP 批详节=归档 `docs/memory-archive/bug-fixes/project-mcp-global-break-hardening-20261118.md`（20261119 第三十七次精简归档，全收官）。

- **官方更新通道 `update/update.json` 停 `2026.11.17-beta.1`（20261118 实测），而正式版 `2026.11.17` 已于 11-17 双通道发行（tag+Gitee Release 双 200 实测）**：官方通道仍低于货架正式版（D211 差一步，用户改号即三处一致）；判据「三处一致」（update.json / GitHub Release / Gitee Release）。只有用户能改（`~/.zcode/AGENTS.md` 第 7 条铁律）；Marketplace 顶行读数引用前实测。⚠️2026.11.19-beta.1 发行后 preview.update.json 已指向 beta.1（开发者预览通道），update.json 主通道仍由用户定。

- **A-08 夜间轮验证已由重构承接（20261113 刷新）**：run 25（`42776988535`）时代的老读数作废——夜间 e2e/database 腿已重构为 runner 本地 MySQL 并收官（T-NightlyLocalMysql，e2e `PASS=26 FAIL=0`、DB 腿 files=10 tests=86，实施档归 `docs/memory-archive/bug-fixes/project-nightly-local-mysql-20261112.md`）；残余三红归因=服务器侧 dialect 端口 refused 等（见该档）。watcher 恒真退出教训=[[pitfall-gha-jobs-watcher-implicit-success-gate]]（在役）；红点巡检史=归档 `docs/memory-archive/bug-fixes/project-a08-nightly-redpoint-20261110.md`。

- **F 队列 15 项已交付但全压 dev（20261110 git 逐个 ancestor 实测）**：F-01~F-15 全部有提交并经 `19747026`/`d0b45a97` 合入 dev，`t-idle-*` 分支已清空；**逐个 `merge-base --is-ancestor <commit> HEAD` 均 NOT in master**——用户可感能力至今未进任何发行包。真实瓶颈＝dev→master 合流（D212，须用户授权），不是「还没完成」。闲时任务册 §五 11-06 的「组1/组3 进行中」旧状态已加注导向 20261110 复核段（`26930a05`）。

- **主合流线二选一＝D220 裁决件（P0，R40 patch-id 拓扑实测，接替旧 D212「落后 21 笔」口径）**：route ⊃ security(59)+hiddenbug(57)+domestic(9) 全部实质 patch（各仅差 1 笔）；insight ⊃ dev（0 缺失，+197）；两线互不包含 ⇒ 母线二选一。建议批次（R40）：perfsweep31 → route → master→dev 反哺 → 主线 → 三小线（rollback/standalone/hd-absorb，均 CI 全绿）→ 删支（D221 待点头）。唯一 P0＝把 40+ 件用户可感增量发出去。**`t-perfsweep31` 已推双仓（tip `efcfad0b6`，T-PerfSweep32 CI 全量绿 run 44133130041）未合 master**——合流后复验三件：SettingsLastGoodStartup 应用级裸 daemon（无 Disposable）收编、XmlCrossNsFragmentResolver 显式 dumb 闸、EXPLAIN 前热 cacheOnly 对齐；⚠️发行物料必须以合并后树构建（分支基线在 `164e6a884` 之前）；索引口径＝合流后 master 3 个索引 EP（+SqlMapConfigAliasIndex）。R40 审计提交 `27a54cfa4` 已推双仓（20261119 实测，索引「未推」口径作废）。三任务合并支线 `t-merge-preview-trio` 已合 master（`aaaec5544`）并随 2026.11.13-beta.1 发行，远端分支已不存在（详版归档 `docs/memory-archive/bug-fixes/project-merge-preview-trio-20261113.md`）。`t-security-audit-fixes` 的 24 confirmed 修复与回归面（T-SAF-03 波及只读旁路）详见 [[project-security-audit-fixes-merge-20261109]]（在役，patch 未进 master）。竞品轮次背景档已归 `docs/memory-archive/bug-fixes/project-competitive-round37-report.md`。**20261118 晚实测刷新**：三条小线（t-perfsweep31 / T-SqlPreviewStandalone / t-hd-absorb）已合 master（tip `e806373b9`），route 落后 master 67 笔、领先 144 笔；合入预演 8 文件冲突（5 文档 + 3 源码，非纯文档）见 [[project-route-branch-inventory-20261118]]；删支只删了本地 `backup/k2j-178-local-stale-20261117`，security/hiddenbug/domestic 三支等 route 进 master 后一批删（用户 2026-11-18 决定）。

- **T-PanweiInsertCapture 已实施并发行（2026-11-10 立项，20261113 判定闭环）**：四条静默路径可见化 F1~F3+两形态补齐 F4/F5+批处理提示/未识别行计数 F6/F7 已推 master；香港磐维 A 模式定因 NestGate 深度泄漏，根治 `0fc3836c`+观测 `8e85d397` 已随 **v2026.11.11 正式版**发行（`nestGate=false` 不再必需）。**仍开**＝iBatis `{stmt-N}` 的 MCP 还原缺口（=[[pitfall-sqlv-render-logs-missing-ibatis-stmt-form]]，卡等 iBatis 面板截图）。实施档=归档 `docs/memory-archive/bug-fixes/project-panwei-insert-capture-20261110.md`。

- **T-ExecPsiGate 已实施并发行（2026-11-10 立项，20261113 判定闭环）**：修法（目录级探针 + 诊断 `dirPsi/inContent/dirExcluded/dirUnderIgnored` + 失败按原因给蓝字入口，落点不自动改写=用户定案）已随 **v2026.11.12-beta.2** 发行（双通道 Release 实测在册）；机制详版=[[pitfall-psi-findfile-null-and-missing-exec-gate]]（在役，2026.3 闸门行为仍是现行平台事实）。计划=`docs/开发计划/20261110-1459-T-ExecPsiGate-执行SQL在Mac与UOS报创建临时SQL文件失败-开发计划.md`。

- **T-Ibatis2Support / T-Ibatis2Gap 已实施完成并发行（2026-11-09/10，判定 20261110 git 实测）**：第一批（券 0/A/B/D/E/F/H）+ 券 F 跳转随 **v2026.11.9-beta.1** 发行（tag 在位，65e03bae「iBatis 2.x 全面支持」；最终合并态定向 397 类 3906 例 0 失败，保真 20/20）；Gap 四口子（双向跳转箭头/参数可填值/parameterMap 参数名/降级可见性）随 **v2026.11.10-beta.1** 发行（e65535c8 状态改实施完成）。**剩余＝券 G（`parameterClass`/`parameterMap` 类型映射，P3，见计划册 §券 G）与真机 GUI 验收（用户）**。权威=计划册 `docs/开发计划/20261109-1130-*` 与 `20261109-2252-T-Ibatis2Gap-*` §8.2/8.3；实施档已归 `docs/memory-archive/bug-fixes/project-ibatis-full-support-20261109.md`（含「插件没生效」三步取证法）。

- **T-IbatisPanwei 已实施并发行（2026-11-06 立项；磐维方言+增强捕获随 2026.11.4-beta.x~11.6 批发行，CHANGELOG「磐维 PanWeiDB 方言与增强捕获」）**：券 C 磐维驱动三面按 `panweidb-jdbc-1.0.0.jar` 真实字节登记（94235f8d）；iBatis 参数解析与方言映射同批。磐维真机实例与镜像定例=[[reference-panwei-instance-and-image]]。实施档已归 `docs/memory-archive/bug-fixes/project-ibatis-panwei-20261106.md`。

- **T-CrossChannelDedupe 主修已合 master 并发行、残余两笔未清（2026-11-05 立项，master `029864bf`）**：跨通道等价键兜底折叠（`crossChannelIndex`，5s 窗）已随发行链上线。**残余**＝①agent 捕获面（四族 setter + 四参 setObject「织了不捕」）②二进制签名归一 `<binary>`；**真机复验待做**。键分叉六类机制详见 [[pitfall-cross-channel-dedupe-key-divergence]]（在役）。

- **T-MapperNavShortcut 已立项待拍板（2026-11-05，master `8bf489ff`，未动生产代码）**：用户反馈「mapper 和 xml 跳转不支持快捷键」——现状双向跳转只有 gutter 图标（鼠标专用），Java→XML 零 `PsiReference` 零 `GotoDeclarationHandler`，XML→Java 仅 statement `id` 属性值可 Ctrl+B、标签名不行。方案＝单个双向 `GotoDeclarationHandler`（EP `gotoDeclarationHandler`，243/261 双端同名同签名）+ `MybatisXmlTargets.resolveStatementTag` 复用既有清单缓存，可选 `GotoRelatedProvider` 覆盖 Ctrl+Alt+Home；**只注册 EP 不注册 `<keyboard-shortcut>`**，快捷键完全继承平台 `GotoDeclaration`（用户改 Keymap 后跟随）。计划=`docs/开发计划/20261105-1404-T-MapperNavShortcut-Mapper接口与XML语句跳转接入IDEA原生快捷键-开发计划.md`（已登记索引表首）；D-1~D-3 待用户拍板。详版=归档 `docs/memory-archive/bug-fixes/project-mapper-nav-shortcut-20261105.md`。

- **T-PagesHql 已立项待拍板（2026-11-05，未动生产代码）**：用户反馈自研框架 `<pages>/<maintainPage>/<datasource>` 里的 HQL「没有正常识别」——不是入口不通，是 `PagesXmlPreviewService` 把 CDATA 原文当原生 SQL 直显（不转实体/属性/参数），`entityClass` 只用于补全上下文。判据＝根标识符与 entityClass 实体名/表名的关系（demo `orderMaintain` 证明「有 entityClass ⇒ HQL」是错的），默认 SQL 保守；命中后复用 `previewHbmNamedQuery`、`#{...}` 预处理成 `:name`。计划=`docs/开发计划/20261105-1516-T-PagesHql-maintainPage数据源HQL识别与实体推断转换-开发计划.md`（已登记索引表首），D-1~D-6 待拍板。详版=归档 `docs/memory-archive/bug-fixes/project-pages-hql-20261105.md`。

- **T-DynUpdate263 已实施合 master（2026-11-06 计划，`2769e1b8`，changelog 回填 `ebf7c71d`）**：探测改能力族解析（Validate > Check > Legacy，连返回类型判）；定向 111/0/0/0、反向恰 4 红。**真机 263 复验待用户**（IDEA 2026.3 点插件更新应热替换不重启）。机制详版 [[pitfall-platform-api-rename-vs-capability-probe]]。

- **iBatis 预览「勾选联动」已修复（20261113 判定闭环）**：`selectByCondition` 勾选联动缺陷已由 `e1cf3872`（T-IbatisSelectAll）修复，随 **v2026.11.11 重发版**发行。若同类问题复发，定位入口=`ui/IbatisXmlPreviewService.kt` rerender 接缝 → `PreviewRerenderInput(enabledConditionIds,…)` → `xml/ibatis/IbatisParamModel.kt` 的 `IbatisConditionRow`；复现先按平台真实交互（勾选 → 断言渲染 SQL 文本），别只直调服务层。

- **T-Fr45NonMybatisStack 已实施（2026-10-31，`t-fr45-integration`，已合入 dev `9cad9f52`；未合 master）**：官网需求池 FR-0045（DM8+Spring JDBC+自研模板用户，v2026.10.28）六项裁决——①Spring JDBC 日志还原、⑤调用点回溯**早已交付**（用户版本卡位+DM 此前不在织入名单）；四项真缺口**已落**：DM 改 `EXPLAIN FOR`（真机推翻「多结果集」前提）+ `NOT_A_SQL_DATASOURCE` 早拒 + 留痕导出 + 外部模板 hook + 禁用 API 检查（权威门禁 8599/0/0/11，`d631b2f3`）。DM8 真机复探载体=DBX 在册 `114.66.55.245:20096`（凭据 `.local/test-databases.md`）。计划=`docs/开发计划/20261031-0010-T-Fr45NonMybatisStack-…-开发计划.md`。**仅剩外发动作待用户令**：需求池回复稿在计划 §三·三，未发。


- **T-Mcp261FilterContract 已实施并闭环（2026-10-29，master `7e647174`；261 真机 dev `734fd86f` 全通；CI 发行链 marketplace×3 腿在线执行，20261110 判「在线 verifyMarketplace 已补」）**：261 过滤器契约 `getFilters(Implementation, SessionOptions)` 与 B 形态代理、verifier 红线（零 `import com.intellij.mcpserver.*`、不新增 mcpStub 桩）详见计划 §十；261 内部形态变更代际（261.17801 无 / 261.22158 C / 261.24374+ B / 262+ A / 253 无）留档备查。verifier 对可选依赖失明的教训：**发版前 CI marketplace 腿必须真跑**（`verifyGate -offline` 对本类失明）。

- **T-DialectInferFix / T-DialectInferSmart 已实施合 master 并发行（2026-10-29，`ea4eb7d8`/`62b8f818`）**：候选分类按平台 `getQueryLanguage` 主判、模块收窄/测试资源排除/激活 profile 优先、`DialectInferFallbackGuardTest` 守卫；MySQL 假红（`MYSQL_SIGNAL`）与预览映射落 MySQL 根因修复。**残余（真机观察项）**：多文档 YAML `spring.config.activate.on-profile` 未解析（同文件多环境段按「多 URL」判无共识）。机制配方=[[pitfall-sql-dialect-mapping-lazy-load-on-edt]]；缺口全景=[[project-dialect-auto-inference-gap]]。
- **T-LogListAnchor 已实施（2026-10-29 计划；视口锚定组件级验收 `a0685d2f` 合 `6105777c`，真机锚点批转人工 `60d3777e`）**：暂停态按锚点条目复原视口 + 关键字换行取源改完整 SQL。JList 无滚动锚定机制=[[pitfall-jlist-no-scroll-anchoring]]。**真机验收待用户**。
- **T-GaussDbDialect 已实施合 master 并发行（2026-10-29 八券全落；GaussDB 第 12 独立方言）**：保留字基线/`DELETE LIMIT` 订正/驱动三族登记/守卫与文档全落，P-9 字节层 VERIFY-OK。**永久性 caveat**＝GaussDB 商用版零真机（不可自行安装，见 [[reference-gaussdb-commercial-not-installable]]）、兼容模式只覆盖 A、`DELETE ... LIMIT` 语义未真机验；fixture 定例=[[reference-gaussdb-demo-fixture-pg-ddl]]。
- **T-SqlDialectPrewarm 未闭环 4 项**（代码 e3ab9335/4d2abc64/f062e833 已全落 master）：①262 沙盒 R1/R2 运行期读数未取——「Slow operations 断言已消失」目前只有代码 + 243 字节码证据，需含 per-file 方言映射的项目且**新会话**；②观感拍板（S1 自研高亮 vs D3 只预热）待用户并排截图；③那次全量 testShards 因 native OOM 作废，机器空闲须单路重跑；④`BannedApiSourceScanTest` 的 `setMapping` 既有红（源自 `aa9bb1ac` ExecFileBinding.kt）归 T-ConsoleBind。机制与验观感配方全档=[[pitfall-sql-dialect-mapping-lazy-load-on-edt]]。
- **T-DialectInferPollution P2 未做**：last-used 数据源变化后预览文本不自动重渲染（需生命周期编排，单独立项；W7~W12 修复本体已随 v2026.10.23 发行）。详版 [[project-dialect-infer-pollution]]。
- **性能十七轮 F47/F48/F51 无显式销账记录**（multiHostInjector 全局 EP 喂入税／SqlMapperParserDefinition.addExplicitExtension 无卸载摘除／XmlInline :42 双查找，均低-中）：后续 PerfSweep 各轮收口册未见点名，处置状态引用前实测。
- **分片清单重复分配观察项**：`SqlPreviewPanelTest`（JUnit3 无注解）被分片清单重复分配，SHARD TOTAL 随陈旧 XML 在 6218↔6255 摆动——对正确性无害，修分片器在 buildSrc（R11 代价）不现修；**引用 SHARD TOTAL 先取 `总用例/类数/重复类` 三项自证**，见重复类名即知含重复计数。
- **预览执行 runner 选择器不列 DM 数据源**（20261009 复验产出）：平台 `getAttachDataSourceRunners` 按文件方言过滤——`e7a27700`（v2026.10.23）已修「枚举为空按目标方言重映射再枚举」主路径，**未列非近似方言源**的边界是否仍存在引用前实测；沙盒留存 DM 驱动与数据源可复验。

- **T-DialectGapTip 已并入 T-NotifyTune（20261113 刷新）**：同一用户诉求（方言状态用户不可见）的后续立项，标题按用户令去 MyBatis 字样定为「SQL 方言未能确定」；券A（打开文件时仅 `UNAVAILABLE` 且无方言名才弹）+ 券B（首次捕获引导降频）方案与 D-1~D-7/P-1~P-6 待拍板项全在 [[project-notify-tune-20261111]]（在役），原计划册 `docs/开发计划/20261111-1254-T-DialectGapTip-*.md` 留作背景。

- **T-DsListAddSource 已收官（20261113 判定闭环）**：unknown 死项收口+末尾「添加数据源…」合 master `eb0dc7030` 并推双仓，用户验收通过（全量门禁按用户决定省略）；实施档=归档 `docs/memory-archive/bug-fixes/project-ds-list-add-source-20261111.md`；平台入口=[[reference-intellij-native-new-datasource-entry]]（在役）。

- **T-TestGapSpeed 已全收口（20261119 第三十七次精简归档，实施档=`docs/memory-archive/bug-fixes/project-testgap-speed-20261104.md`）**：六券+T8（use 完成态 `3c55f11f` 随 2026.11.10 发行）+T9（O147 87.1→67.9s）全在 master。**残项**：①`use` 语句完成态真机证据边界待用户验收（判据日志行 `[T-CEC] console residue`；若 DBN 对 use 只回显不写摘要则维持旧提示）；②T7 releaseGate 动态让路按计划边界未实施留办。

- **用户可见更新日志排序口径（20261119）待补成文**：新功能在前→修复→优化（[[feedback-user-visible-changelog-ordering]]）；`docs/发行说明/T-ReleaseChecklist-发行检查清单.md` 尚无此条款，用户被问「要我现在补吗」尚未答。

## 立项与协作纪律（压缩自多代台账，长期有效）

- **占号前必须实测**：`git log master --oneline` + 读 master 版全景盘点（`docs/开发计划/20260916-1730-待完成开发计划全景盘点.md`，**只原册升版不另建新册**——「生成新盘点文件」一律按原册升版处理，20261006 曾违例回退）；盘点编号台账是唯一权威，本文件不再维护编号快照（历史曾因快照过时致 O-56、O-71/O-72 撞号）。
- **并行会话纪律**：落笔前 `git log <基线>..HEAD` 重测（他会话会推进并提交你正在写的文件）；立项前 `ls docs/开发计划/ | grep <日期>` 防撞号；同一缺陷可能被两会话各自命名（实例=T-CaptureConsentFix vs 实际交付名 T-ConsentTruth），引用前 `git log -S <符号>` 核实，勿据旧名判「未实施」重复立项。
- **「待完成开发计划」类问题标准作业**：①先 `git log --oneline` + `rev-list --count` 实测 → `ls docs/开发计划/ | grep <日期>` → 抽查计划 §实施记录（文档常是立项版，实施记录回填在交付分支，按 `git log --all --grep=<任务号>` 与 pickaxe 交叉判定）；②用户偏好「先分析、再按需落 md」；③盘点结论必须显式标注基线 SHA 与时刻。

## 指针（取代已删的历史账）

- **已交付一行账**（原「已交付速览」节，TestPerf7~10／PerfSweep16/24~28／批次 1~8／O-67~O-116／SqlToJavaPromote／MapResultVo／StackHoverUi 等全数交付）：实施细节=归档索引 `docs/memory-archive/README.md` + 仓库 `docs/变更记录.md` + 各计划 §实施记录，不再在本文件留账。
- **合流债/分支拓扑/推送债**：**20261119 第三十七次精简轮实测**——本地 master 与 origin/master 对齐（tip `ad44954a7`，0 欠推）；拓扑 `dev..master=87` / `master..dev=348`（beta.1 批发行后主线领先扩大）；route（`t-branch-merge-route`）领先 master 144 / 落后 87，冲突图见 [[project-route-branch-inventory-20261118]]（在役）；`t-sql-insight` 未并入 dev（合流须用户令）。引用前重测。
- **真机复验在途债**：旧速览档 `project-nineteenth-round-acceptance-gaps` 已不存在（V178/V179/V182 + O-147 后修版四册验收缺口的原始登记），现行以 git 实测与 `docs/验收文档/` 为准；在役真机复验项散见本文件各条（T-DynUpdate263 263 复验／T-CrossChannelDedupe 复验／T-EmbeddedConsoleExecRestore Ctrl+Enter／T-LogListAnchor）与 [[feedback-user-runs-gui-acceptance]]。
- **定例类**：测试分桶与分片=[[project-test-conventions]]；发行链=[[project-release-workflow]]；并行构建=[[parallel-build-resource-rules]]；task-queue skill 已常态化运行（详版 `docs/memory-archive/bug-fixes/t-task-queue-skill.md`）。
