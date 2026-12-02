---
name: pitfall-agent-capture-zero-events-diagnosis
description: 增强捕获「0 条」的诊断与分流——本轮真根因是织入产物非法字节码致宿主 VerifyError（应用起不来就没 SQL）；诊断行已补「已收事件数」判据；附本机复现协议入口
metadata:
  node_type: memory
  type: project
  originSessionId: sess_d315d25a-d32d-4fbf-b870-92694ad42276
---

20261006 用户报「开启增强捕获**没有捕获到 SQL**」（同轮另有两处独立缺陷：抑制规则对话框 NPE、EXPLAIN 直送 EDT 慢操作）。

## 第三轮：「已收事件 N 条」自己把答案指出来了（20261006，用户又报「还是没有成功捕获」）

诊断行显示「增强捕获：已挂载 pid=58192｜**已收事件 8 条**」而列表 0 条 ⇒ **事件已产出并送达 IDE，卡在消费/入队侧**。顺着 `AgentManager.handleFrame(CMD_EVENT)` → `AgentEventAdapter.toEntry` → `SqlLogEntryBuffer.addEntry` 逐门查（`paused` / `isFiltered` 关键词 / **屏蔽规则** / 去重窗口），最后去翻沙盒配置文件 `.intellijPlatform/sandbox/<name>/IU-*/config/options/**mp-sql-visualizer-suppress.xml**`——里面有用户自建的**两条 `structureMatch=true` 屏蔽规则**，命中的正是他测试请求的形状（`biz_project_plan p WHERE p.owner=? AND p.status<>0 …`、`biz_project_member m WHERE m.plan_id IN (?) …`）。

**结论：不是捕获失败，是用户自己的屏蔽规则按设计在入队前丢弃了那 8 条**；面板一个字没说才像「捕获失败」。⇒ 诊断行再补「**屏蔽规则命中 N 条（见「管理屏蔽规则」）**」（`log.diag.suppressed`，与重放丢弃/EP 短路同口径 >0 才显示；取数=`SqlSuppressRuleManager.rules.sumOf { hitCount(id) }`）。

**给同类问题的固定动作**：用户报「捕获不到」时，**先看面板上的计数三件套**（已收事件数 / 屏蔽命中 / 重放丢弃），再去读**沙盒或真机 profile 的插件配置文件**——用户自建的配置（屏蔽规则、跳过前缀等）是「设计内行为却表现为功能失效」的高频来源，只读代码永远看不出。

**事后追加确认（20261006 会话内后又报一次「还是没有成功捕获」，实测仍无新故障）**：同一批反馈里还夹了「SQL 预览面板清除按钮失效」与「分区按钮文字发糊」两条表面无关的 UI 报障——合起来看，**用户此刻的「捕获失败」感受与「面板没反应」是同一类体验：操作了但界面不给任何反馈**。所以处理这类反馈时，除了查链路，也顺手确认**界面在"什么都没发生时"有没有说话**（诊断行计数、零变化轻提示那类）。写结论时把「已确认的链路读数」与「仍待真机的一步」分开列，别让用户以为又是没查。

## 结论演进（重要：结论曾被写错一次）

1. 首轮只凭沙盒 `idea.log`，事实链干净但**判不出**：`premain 会话建立 pid=33448` → CONFIG `disabled=true`（正常，还没点开始）→ 用户点开始 `disabled=false` ACK#2/#3 → 发 HTTP 请求 → 无任何捕获日志 → `SocketException: Connection reset` + 在线态 true→false（**是运行结束关闭通道，不是掉线**，别读成故障）。当时写作「诊断面缺读数、判不出来」。
2. **本机端到端复现后拿到真根因**：不是「没发 SQL」也不是传输问题，而是**宿主应用根本没起来**——织入产物因帧补丁槽位错位是非法字节码，宿主一建 Statement 即 `VerifyError: Stack map does not match the one at exception handler`（Spring `schema.sql` 第一条命中）→ 无 SQL → 0 条。三态对照读数与修复细节见 [[project-agent-enhanced-capture-consent]]。
3. 附带确认：用户那次注入的是**沙盒残留的旧补丁 jar**（1 参签名 / CRC 名 `mps-sql-agent-4270736095.jar`）；runIde 按 jar 内容 CRC 定名，换新构建后自动落新名注入，**无需手工清沙盒**。

## 四类成因速记（本项目已全部实测过，按此顺序分诊）

1. **应用压根没起来**（织入产物非法字节码 → `VerifyError`）⇒ 见结论演进第 2 条。
2. **事件没到 IDE**（织入/传输侧）⇒ 诊断行「已收事件数」= 0。
3. **事件到了但被入队闸吃掉**（第三轮实测）：`paused` / 关键词过滤 /**用户自建屏蔽规则（结构匹配）** / 去重窗口。判据＝「已收事件 N 条」N>0 而列表 0 条；取证＝翻**插件配置文件**（沙盒 `…/config/options/mp-sql-visualizer-suppress.xml`，真机 `%APPDATA%`），别只看代码——用户自建配置是「设计内行为表现为功能失效」的高频来源。诊断行已补「屏蔽规则命中 N 条」。
4. 池化存量连接（attach 边界）⇒ 已被语句级织入补齐，别按旧手册判「结构性不成立」。

## 排障分流表（先分流再谈根因）

| 现象 | 先查 | 判据 |
|---|---|---|
| 0 条 + **无**报错 | 面板诊断行「已收事件数」+「屏蔽规则命中」；**应用控制台有没有启动成功** | 已收事件数=0 且应用确实查了库 → agent 织入/传输侧；**先确认应用真起来了**（VerifyError 会让应用静默起不来，控制台 grep `VerifyError\|LinkageError\|Started`）；已收>0 而列表 0 条 → 查复位优先级更高的第 3 类（先看屏蔽命中数，再翻配置文件） |
| 0 条 + 应用里有 `VerifyError`/`LinkageError` | 织入产物是否合法 | 用「隔离 ClassLoader define+initialize」的方式验产物字节码，别只 `ClassReader` 冒烟（后者不触发 JVM 校验） |
| 0 条 + 控制台有 `[T-AgentProxyCL] hook 包装失败…` | 包装降级 | 该行是 agent 侧包装失败的唯一出口（首次一条、之后每百条一条汇总） |
| 0 条 + 只有池化存量连接 | 是否 attach 而非 premain | attach 对**存量**连接的零捕获边界已被语句级织入补齐，别再按旧「attach 前连接不抓」手册判「结构性不成立」 |
| 0 条 + **attach 且目标库是 PG/Oracle/SQLServer** | **织入名单**是否含该驱动类 | SPECS 仅 MySQL/H2 ⇒ 名单外的驱动 attach 恒零事件（premain 走 connect 面所以同应用 premain 有、attach 无）|

## 观测面（本轮已补）

- 面板诊断行新增**增强通道「已收事件 N 条」**（`AgentEventAdapter.markReceived()/receivedEvents()` 计数 + `CaptureDiagnostics.agentEventsReceived`，**恒显示**——与重放丢弃/EP 短路两个「非零才显示」的计数口径不同）：N=0 查 agent 侧、N>0 查消费侧。此前 proxy 包装路径与织入通道在停采态不打点、收事件也不打点，IDE 侧只有控制台口径，「没发 SQL」与「没产出」在日志上完全同形。
- 控制台通道既有计数（已挂载控制台数/已扫描行/产出条/重放守卫丢弃/EP 短路）继续有效。

## 判不出来时的本机自证路径（省一轮用户往返，本轮已跑通）

demo 工程在本机（`mybatis-plus-sql-visualizer-demo`，`SelfDevFrameworkDemoApplication`）：起一个**假接收端**（按 `AgentProtocol.kt` 帧格式解码，agent 是 TCP 客户端→接收端要当服务端），用 `-javaagent:<jar>=port=<N>` 起 demo，发**已知触库**的请求（`/selfdev/query/paged`、`/selfdev/query/count`），直接看事件有没有到。协议细节、产物新鲜度判据、三态对照读数见 [[project-agent-enhanced-capture-consent]]；脚本留在 `dev-support/tmp-capturerepro/`。

**Why:** 这条反馈最初被归成「诊断面缺读数」（结论不算错但停在表层），真正让问题落地的是**本机复现**——用户贴的是 IDE 栈与面板截图，应用控制台那句 `VerifyError` 从没出现过；只补观测面不改复现方式，下次仍可能把「应用没起来」误判成「捕获链路坏」。
**How to apply:** 遇「增强捕获 0 条」先按上表分流：①应用控制台确认启动成功（不是只看 IDE 日志）②诊断行「已收事件数」③`[T-AgentProxyCL]`；三者取不到就按上面的本机复现协议跑一轮，别急着写「判不出来」。写结论时注明取证边界（IDE 日志能证到哪一层、应用控制台归谁贴）。
