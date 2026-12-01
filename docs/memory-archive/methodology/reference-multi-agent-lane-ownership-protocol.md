---
name: reference-multi-agent-lane-ownership-protocol
description: 多子代理并行改同一仓的防冲突协议——六类共享文件由主控独占、子代理只交注册片段、按目录切车道、合并即删工作树；门禁分层（本地定向/合并点/CI 权威）；子代理与命令一律后台不阻塞；含并发会话可能先替你推送（推前必 fetch 比对、替别人推要明说）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_0632cd73-fcd6-4bbd-a241-6ad62dbaa244
---

2026-11-25 为 OpenIDEA 新仓设计并落盘（`docs/ORCHESTRATION.md`）。适用于任何「多路并行、主控合并」的仓。

## 核心问题

并行的真正冲突源不是代码逻辑，而是**注册类单点文件**：多个车道都要往里加一条。六类必须主控独占：

`plugin.toml`（命令/能力/provider/MCP 工具）、`src/lib.rs`（register_plugin!）、`Cargo.toml` + `Cargo.lock`、`README.md`（能力表）、`locales/*.json`、CI 工作流。

## 协议

1. **目录所有权切车道**：每条车道只拥有自己的目录（例：`src/core/xml/**`、`src/views/**`），互不重叠；跨目录需求写进报告由主控裁决。
2. **注册申请制**：子代理要注册命令/能力/依赖/文案时，只写 `docs/registration/<lane>.md`（固定小节：plugin.toml 片段 / capabilities / lib.rs / Cargo 依赖+许可+理由 / locales 键 / README 能力表行），**不许改共享文件**。
3. **工作树隔离**：`git worktree add .worktrees/lane-<id> -b feat/<id>`；子代理只在自己的树里改、跑门禁、按节点提交。
4. **合并顺序按依赖**：基础层先合（纯逻辑），再界面/捕获，再 sidecar（gradle 单车道），再 MCP，最后发行。
5. **冲突裁决**：共享文件冲突＝取「车道新增 + 主控已合注册」的并集，**禁整侧 --ours/--theirs**（会静默丢另一侧新增行）。
6. **清理判据**：`git merge-base --is-ancestor feat/<lane> master` 为真才删分支，先 `worktree remove` 再 `branch -d`；保留 `.worktrees/` 目录本身。
7. **注册汇总提交**：全部合并后主控一次性应用 `docs/registration/*.md`，单独提交，再全量门禁 + 真机 link 走查。

## 车道表（2026-11-25 OpenIDEA 新仓实例，主控提示词已交付）

| 车道 | 分支 | 拥有目录 | 任务 | 依赖 |
| --- | --- | --- | --- | --- |
| L1 | `feat/xml-engine` | `src/core/xml` | T1-1~T1-5 | — |
| L2 | `feat/dialect` | `src/core/dialect`、`params`、`format` | T1-6~T1-8 | — |
| L3 | `feat/rules-gen` | `src/core/perf`、`gen` | T1-9、T1-10 | — |
| L4 | `feat/log-parse` | `src/core/log` | T1-11 | — |
| L5 | `feat/ui` | `src/views`、`web`、`settings`、`icons` | T2-1~T2-5 | L1、L4 |
| L6 | `feat/nav` | `src/indexer`、`src/providers` | T3-1~T3-5 | — |
| L7 | `feat/capture` | `src/capture` + 主仓 agent | T4-1~T4-5 | — |
| L8 | `feat/sidecar` | `src/sidecar`、`analyze`、`execute` + 主仓 `engine-jar` | T5-1~T5-7 | L1、L2 |
| L9 | `feat/mcp` | `src/mcp` | T6-1~T6-3 | L1、L3、L4 |
| L10 | `feat/release` | `scripts`、`market`、CI | T7-1~T7-4 | 全部 |

- **起手**：先全开 L1–L4 + L6（纯逻辑主干，后面的都靠它们），再 L5/L7 → L8 → L9 → L10。
- 同时进行的**重编译车道 ≤6**；L7 与 L8 都要跑主仓 gradle，必须错开时间并各自过主仓并行登记表。
- **主仓约束（2026-11-25）**：L7/L8 动主仓前先 `git -C <主仓> status` 确认干净、基于含 `5ea6fc3` 的 master（该提交补了 `SqlConsoleBridgeFilterProviderTest` 的 `setUp` 清态 + `.gitignore`）；**不要改该测试类**，避免与刚合的修复冲突。
- 提醒对话式开工时先问「车道数太多要不要分批」的答案：不分批全开基础层，但按六批节奏合并。
- 提前开工无碍：车道工作在新仓工作树，与主仓 CI 完全隔离。

## 门禁分层（2026-11-25 追加，用户指出本机不该跑全量）

| 层 | 在哪跑 | 内容 |
| --- | --- | --- |
| 车道内 | 本地 | `cargo fmt --check` + 只跑本模块测试；**不跑** clippy/全量 test |
| 合并点 | 本地 | 一次 `cargo test`（增量）+ 一次 `openidea-plugin build && check` |
| 权威全量 | CI | fmt + clippy `-D warnings` + test + build + check + 引擎校验 + 产物 |

- 合并候选不想动 master：`git push github HEAD:refs/heads/ci/gate-<n>`（workflow 触发分支要含 `ci/**`），`gh run watch` 读结论。
- 依据：公开仓标准 runner 免费；6~10 路各自编译 wasm SDK 才是本机内存/磁盘的瓶颈。

## 非阻塞纪律（用户 2026-11-25 复述为「主仓之前的规则」）

- 子代理一律**后台派发**（Agent 默认异步）；派完主控立刻做下一件事（注册汇总/合并/文档/派下一条）。
- **禁止** `TaskOutput(block=true)` 长等、`sleep` 轮询、派完空转；靠 task-notification 继续，看进度只 `tail` 一次。
- CI 结论用 `gh run watch` 后台跑，不前台盯。
- 撞锁/撞缓存记证据（错误原文+时间戳）交收口，不睡等。

## 两个实操约束

- 每条车道独立 `target/`，6~10 路同时编译会吃磁盘（每份数百 MB）；合并即 remove，不攒。
- 跨仓车道（如改主仓 gradle 的那条）同一时间只允许一个，且跑前过主仓的并行登记表。

## 并发推送的撞车面（2026-11-27 实测）

本仓可能同时有**别的会话在 master 上提交并推送**。本轮：我在做特性分支合流期间，另一会话已把我的 merge 提交与后续提交推上 origin/master，并追加了它自己的 memory 精简提交。推之前固定三步：

1. `git fetch origin` 后比对 `git rev-list --left-right --count origin/master...master`——**若显示 `0 0` 说明远端已含你全部工作**（多半是别的会话替你推了），此时不必再推，也不要当成「推送失败」去查。
2. 若本地领先几笔但其中**不是你的提交**，推它们等于替别人做对外动作：先 `git show --stat <sha>` 核那笔是否完整（提交信息完整、工作树无在途改动），推后在报告里明确写「一并推了别人的 N 笔」，别默默带过。
3. 别拿 remote-tracking ref 当远端真值下「已同步」结论（`origin/master` 是上次 fetch 的快照），真值口径见 [[reference-worktree-cleanup-recipe]] 第 7 条。

## 外部会话会在你脚下移动 HEAD（2026-11-27 发行轮实测，比推送撞车更难察觉）

比「别人替你推了」更隐蔽的一层：**另一会话在同一棵工作树上连续 commit / amend / reset**，你的工作树文件会被它的
reset 冲掉，而 `git status` 只报「某几个文件 modified」，看起来像自己的改动还在。

本轮实录（同一棵树，约 30 分钟内）：`446f3f03` → 它 commit `29649511` → amend 成 `f4b50e6a`（把我的 5 个发行
物料一起吸进去了）→ **两次 `git reset` 回到 `446f3f03`** → 再 commit `3ec3f355`。结果：我的 `CHANGELOG.md` 修复被
reset 冲回损坏版，另外 3 个文件却仍是新内容——**工作树处于「半新半旧」的中间态**。

处置与判据：

1. **别信终端渲染**：`grep`/`sed` 读中文可能整片乱码（本机 Git Bash），看起来「文件没改」。用
   `python -I -c "io.open(p,encoding='utf-8',newline='').read()"` 读真字节 + 打 `sha256` 前后比对。
2. **`git reflog` 是唯一能还原「刚才发生了什么」的证据**：出现你没执行过的 `commit`/`commit (amend)`/`reset`
   条目就等于确认有第二个写者。记录 sha 与时间戳再决定继续还是交回。
3. **逐个文件独立核对归属**，不要用「`git status` 有一行 M 就当我改过」：把每个文件按
   `git show HEAD:<path>` 与工作树内容分别核对（`grep -c <本版唯一标记>`），确认哪几份是自己的、哪几份被冲掉了。
4. **只重做被冲掉的那几份**，别整批重写（会与对方已提交的内容重复）。重做后再跑一次判据脚本确认。
5. 打 tag 前**再核一次 `git rev-parse HEAD` 与 `git show HEAD:<关键文件>`**——对方可能在你提交后又动过。

**Why:** 这类冲突不产生 conflict 标记、不报错，只在「我的改动怎么没了」或「tag 指向的树里没有我的物料」时才暴露；
发行轮里一旦带着半新的物料打 tag，产物就是错的。
**How to apply:** 长跑任务期间每隔几个节点做一次 `git rev-parse HEAD` + 关键文件 hash 快照；发现 HEAD 变了先
`git reflog -8` 定性，再按上面 3~5 逐项核对归属。

**Why:** 不做所有权切分时，并行越多、冲突越集中到那几个注册文件，合并成本反超收益；本机跑全量门禁则把并行收益吃回去。
**How to apply:** 开新仓或大型批次前先落 `ORCHESTRATION.md`（车道表 + 所有权 + 门禁分层 + 提示词模板），再派子代理；CI 设计见 [[reference-openidea-plugin-ci-gate-design]]，项目状态见 [[project-openidea-port-research-20261125]]。