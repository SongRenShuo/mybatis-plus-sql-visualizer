---
title: docs 文档检索索引
purpose: 本文件是 docs/ 目录的**文档检索索引**（导航清单），用于快速定位项目文档——"哪个文档讲了什么、去哪查"
scope: docs/ 全目录（README / 需求文档 / 开发计划 / 发行说明 / 测试清单 / 覆盖矩阵 / 图片）
metadata-note: >-
  与 ~/.zcode/cli/memories/projects/mybatis-plus-sql-visualizer-*/memory/ 的用途不同：
  本文件是**文档检索索引**（随仓库发布，回答"文档在哪、查什么"）；
  ~/.zcode 记忆是**会话经验沉淀**（本地私有，回答"多智能体怎么调度、踩过哪些坑、代码怎么扩展"）。
  两者不互斥：检索文档看本文件；检索开发经验看 ~/.zcode 记忆。
update-rule: 新增/归档文档时同步更新本索引；系列文档（竞品/性能/审计/轮次类）只登记最新一期 + 系列范围，不逐篇登记
maintenance-note: >-
  2026-10-27 瘦身：原文件两代索引叠加（两个一级标题、268 行重复）、299 条链接里 68 个目标重复、
  系列调研报告逐篇登记。现改为「按目录分节 + 系列折叠成一行 + 单篇保留」，从 850 行/216KB
  降到约 240 行/60KB。逐篇全量清单见各目录（`ls docs/调研报告/`），本节只保证「能定位到」。
---

# docs 文档检索索引（MEMORY.md）

> 本文件为 docs/ 目录导航清单，随仓库发布。用途与本地 ~/.zcode 会话记忆不同（见上方元数据）。

> 🔴 **多会话并行开发必读（重点）——并行测试协调登记表**：
> 场景原因：2026-08-15 T-M26.1 验证时两个并行会话同仓库跑测试，测试沙盒互锁 + 互相误杀对方测试 JVM（误判残留进程），导致索引/test-results 损坏、1.3GB hprof 垃圾的「互锁互杀」循环；此后落地共享登记表机制，**任何会话跑 Gradle 测试前必须查表**。
> - 脚本（本机工具，不在仓库）：`C:\Users\USER\.zcode\cli\parallel_tasks.py`；数据文件 `parallel-tasks.json` 同目录（全局共享）
> - 用法：`python parallel_tasks.py check`（无活跃任务 exit 0 / 有活跃任务 exit 1 并列出对方）→ 有并行活动时 `register --name <任务名> --sandbox <独立沙盒>` 登记 → 跑完 `done --name <任务名>` 注销（**裸 `done` 会注销全部活跃任务**）；`prune` 清超时残留
> - kill 白名单：kill java/idea 进程前查表——命令行含**自己登记的沙盒名**才允许 kill
> - **沙盒本身也会冲突**：① `prepareTestSandbox` 目标文件互锁（「用户映射区域」错误——对方/残留测试 JVM 把沙盒内 jar 映射锁定，复制必失败）；② SDK 解压目录（`~/.gradle/caches/.../transforms/idea-2025.3.5-win`）两会话共享，沙盒 system 索引（`records.dat`）互锁会强制重取；③ 已隔离的沙盒也可能被**自己早前运行的残留测试 worker** 锁住——按白名单杀（命令行含自己沙盒名）或直接删沙盒目录再跑
> - M28×M29 二次实证教训：登记会自锁 `check`（别把 check 链进自己命令）；共享 gradle daemon 会被对方 `--stop` 误杀（测试执行器莫名 FAILED）——权威全量回归建议 `git worktree` 独立目录 + `--no-daemon`（沙盒随 build 目录一并完全隔离）
> - **`expected_end` 不是活性信号，判活要查进程**（2026-09-20 实证）：`T-GifRec-MCP` 登记 `expected_end=02:19`，到 15:50 仍在跑——`check` 只报「存在活跃任务」不报真死假死。要判某条登记是否已成残留，查进程命令行而非时钟：`powershell Get-CimInstance Win32_Process -Filter "Name='java.exe'"` 找 `idea-sandbox`/`-javaagent:…\build\MPSV-…`/对方 checkout 的 `gradlew`。
> - **录制会话活跃时禁开新 runIde 沙盒**：新 IDE 窗口会抢前台，录制脚本的坐标点击与窗口 Z 序都会被打偏（录制管线本身要求「录制中系统空闲时优先」）——真机走查要么等对方注销，要么用独立沙盒且不抢焦点（难以保证，实际按前者）。
> - **构建并发资源定例（2026-09-23 双树对照实测，T-BuildConcurrency O-65）**：构建并发上限 **2 路**——瓶颈是内存提交量不是 CPU（双路 Commit 峰值 66.9/上限 74.7 GB、free 最低 2.8 GB；单路 CPU 均值仅 49.8%，双路加速比 1.52）。日常验证走 `testFast`（可双路，94~155s），全量 `testShards` 只在单路收口跑；**禁止降片（`-PtestShardCount` 调小）换并行或提速**（双路 2 片实测慢一倍且 free 跌到 0.3 GB）。Docker 测试腿默认关（`-PmpvDockerTests=true` 才启用）且在 testFast 桶、不进五片分片（20261107 T-DockerGateOffload 定例：日常门禁与本地 Docker 解耦），**仅显式跑 Docker 测试腿时才需 `timeout 10 docker info` 预检**（引擎半活态 Docker 测试类无限挂起）；引擎未启动**禁自行拉起本地 Docker Desktop**（20261107 用户令：测试服务器已有环境，停下上报等处置）。`~/.gradle` 实体已迁 `F:\gradle-home`（`C:\Users\USER\.gradle` 为 junction），拆联接只用 `rmdir`/`Remove-Item`、**禁 Git Bash `rm -rf`**。详版＝`docs/经验总结/20260923-1055-多工作树并行构建资源实测与定例-经验总结.md`
> - **env 车道禁合回（T-BranchHygiene3 O-62 登记）**：`origin/env/cloud`、`origin/env/no-proxy` 为构建环境车道（本机构建环境调参专用），**禁合回 master/dev**，本地无需建分支，治理波次不必清理
> - **`testDatabase` 门禁 10 绿的含义（T-BranchHygiene3 O-62 落档，销 t-testdb-driver 裁决）**：该任务只覆盖 DB 集成小集合（5 类 10 例＝驱动管线 `DbDriverPipelineTest` 硬断言 + DBN 四个集成类）；2026-09-18 驱动管线打通后四类首次真跑暴露 7 项断言失败，判定为测试侧平台行为假设（沙盒缺真实 IDE 项目/窗口/VFS 夹具）非产品缺陷，经 T-Fix-TestDb（`627fd13` 稳定工程目录）真实转绿——**非 skip/豁免掩盖**；HeavyNative B 路径（`LocalDataSource.getModel()` 是否带内省结果）本环境 `roots=0` 无法真跑，在真机走查清单在册。详见 `docs/调研报告/20260918-testDatabase驱动管线打通-记录.md`
> - **构建并发闸门（2026-09-24 起，T-BuildConcurrency O-65 C 项）**：任何会话跑 gradle 前过机器级闸门——`powershell -NoProfile -ExecutionPolicy Bypass -File dev-support\gradle-gate.ps1 -Command "<gradle 命令>"`。最多 2 路并行（32 GB 内存约束，加路先加内存），第 3 路自动排队（超时默认 3600 s），持有者异常退出后锁由下一路自动接管。**禁降片**：不许用 `-PtestShardCount` 调小换并行（实测证伪）
> - 完整约定见本地记忆 `agent-parallel-test-isolation.md`（本机 `~/.zcode/cli/memories/projects/.../memory/`）

## 核心文档（入口）

| 文档 | 用途 |
|------|------|
| [README.md](../README.md) | 产品介绍：定位、功能特性、截图、已知差异 |
| [需求文档/MPJ用法收集与兼容性测试清单.md](./需求文档/MPJ用法收集与兼容性测试清单.md) | **真实项目语料库**：MPJ 61 文件/原生 92 文件/XML 20 个；模式编号 P01~P20 / Q01~Q19 / U01~U13 / X01~X12；§5.6 官方 API 覆盖矩阵；§6 测试建议 |
| [需求文档/20260812-1058-MP-SQL可视化-需求文档.md](./需求文档/20260812-1058-MP-SQL可视化-需求文档.md) | **功能需求源**：F-01~F-20 定义（Wrapper 转换/参数替换/格式化/展示/配置/批量等） |

## 规范（docs/规范/）

> 「我们怎么做事」的约定、红线与验收清单。2026-10-28 从 `docs/` 根目录收拢到本目录；根目录现留 `MEMORY.md`、`变更记录.md` 与 T-MagpieGems 引入的 `LESSONS.md`（活跃账本，收口高频追加故留根）；`code-standards.md` 已于 2026-10-31 移入本目录并更名 `编码与验收标准-规范.md`（Seen≥3 升级后的稳定规则属规范类）。

| 文档 | 用途 |
|------|------|
| [LESSONS.md](./LESSONS.md) | **教训账本（T-MagpieGems W1）**：四段式规则账本（规则→hash 级证据→正反例→Seen 计数），收口/门禁复跑/真机故障后补记；改代码前先读 |
| [编码与验收标准-规范.md](./规范/编码与验收标准-规范.md) | **代码标准（T-MagpieGems W1/W5）**：S1~S10 通用标准 + M1 机制导入契约（扩展点失败策略显式化、注册返回 remove、fail-closed 须配按需刷新） |
| [文档命名规范-说明文档.md](./规范/文档命名规范-说明文档.md) | 各类文档的落点与命名规范：需求/计划/调研/验收/性能分析/经验总结/规范/索引与归档，含语料库例外条款 |
| [设计规范-弹窗克制红线.md](./规范/设计规范-弹窗克制红线.md) | **弹窗/通知设计红线**：允许类/禁止类/准入五问 + 登记义务 + 触点清单。⚠️ 文件级清单已漂移（2026-10-28 复核：巨文件拆分把调用点搬进新文件，表内文件与行号不成立，另有引导类组件未入表），重审计在册；审计完成前不引用其「插件主动仅 N 处」读数 |
| [测试沙盒验证清单.md](./规范/测试沙盒验证清单.md) | 无法在 headless 单测验证、必须 runIde 沙盒或真机确认的行为清单（改相关代码后逐项确认） |
| [代码编辑规范-grep优先读取.md](./规范/代码编辑规范-grep优先读取.md) | 大文件（>300 行）编辑规范：grep 定位行号 + 精确 Read，替代全文读取 |
| [记忆精简规范.md](./规范/记忆精简规范.md) | 本地记忆管理：保留/归档/全局三类标准、归档目录结构、操作流程、数量基线 |

## 开发流程（docs/开发流程/，T-MagpieGems 引入）

| 文档 | 用途 |
|------|------|
| [派活与验收清单.md](./开发流程/派活与验收清单.md) | 给子代理派活的清单模板与验收底线（not run 条款、定向测试口径） |
| [夜间复盘协议.md](./开发流程/夜间复盘协议.md) | 夜间复盘定时任务的操作协议：LESSONS 水位线消费、四段式入账、零写集硬条款与停机条件 |

## 架构设计（docs/架构设计/）

> 项目逻辑/代码逻辑梳理（Mermaid 架构图 + 流程图），面向新上手开发者与 AI 会话速览。**2026-10-27 已按 10 月代码现状全面校准。**

| 文档 | 用途 |
|------|------|
| [01-项目架构总览.md](./架构设计/01-项目架构总览.md) | 产品定位、分层架构图、包依赖图、运行时 EP 注册图、代码地图（包→类→职责）、关键设计决策（SPI/共享编排/缓存失效/反射隔离/日志渲染形态/执行计划链/嵌入列命名） |
| [02-核心流程详解.md](./架构设计/02-核心流程详解.md) | 各链路流程图：正向预览（含 XML/注解/JPA 子链路）、执行与安全护栏、方言闸门与只读旁路、反向 SQL→Java、日志捕获（控制台 + 字节码 agent 双通道）、JOIN 图、启动与自更新、MCP 工具集；每链路关键类方法表 |
| [03-开发与测试指南.md](./架构设计/03-开发与测试指南.md) | 构建命令、测试体系（三类 fixture + 分片/桶位）、扩展指南（converter/方言/设置项/gutter/EP）、文档三处同步、并行开发铁律、发布流程 |
| [MP-MPJ官方API覆盖矩阵.md](./架构设计/MP-MPJ官方API覆盖矩阵.md) | **MP/MPJ 官方 API 全量覆盖矩阵**（✅/🟡/⬜ + 任务编号 + 版本引入）：MP 3.5.17 / MPJ 1.5.9 面，T-M20-01 语料基座 |
| [JPA-Hibernate官方API覆盖矩阵.md](./架构设计/JPA-Hibernate官方API覆盖矩阵.md) | **JPA/Hibernate 官方 API 全量覆盖矩阵**（挂 J1~J23 任务号）：Spring Data JPA / jakarta / Hibernate / Criteria / HibernateTemplate 八分类面 |
| [其他ORM官方API覆盖矩阵.md](./架构设计/其他ORM官方API覆盖矩阵.md) | **候选 ORM 框架调研矩阵**：Spring Data JDBC/R2DBC、jOOQ、Querydsl、Easy-Query、Jimmer、xbatis、MyBatis Dynamic SQL、Fluent MyBatis、dbVisitor、BeetlSQL/sqltoy/lazy，含立项决策表（成本门槛 15% 判例） |
| [预览触发面清单-说明文档.md](./架构设计/预览触发面清单-说明文档.md) | 14 个 lineMarkerProvider 入口矩阵（触发位置/锚点/行为，含 hbm 命名查询）+ Wrapper 链 8 形态细分 + 负例边界 + 登记约定 |
| [PSI跨线程读取协议.md](./架构设计/PSI跨线程读取协议.md) | **PSI/Document 跨线程读取契约**：两段式快照（`psi/PsiSnapshot.kt`）+ 守卫规则（psiCapture / edtReadContract）+ EDT 文件 I/O 禁令（第 5 节） |
| [M37M38新增功能-说明文档.md](./架构设计/M37M38新增功能-说明文档.md) | 2026-09 里程碑历史快照：gutter 左右键交互、最近执行反查、EXPLAIN 按钮、日志窗自动展开；形态有演进处已补「后续演进」注记 |
| [task-queue任务队列-说明文档.md](./架构设计/task-queue任务队列-说明文档.md) | **task-queue skill 配套说明**：`.tasks/pending/` 守望—唤醒—实施—归档循环的操作底稿（协议细节以 SKILL.md 为准） |
| [子系统-预览执行链.md](./架构设计/子系统-预览执行链.md) | T-MagpieGems W7：预览执行链子系统文档（执行/分类/出口提示链路） |
| [子系统-展示脱敏链.md](./架构设计/子系统-展示脱敏链.md) | T-MagpieGems W2：展示脱敏链子系统文档（分级/白名单/复制缺口语义） |

## 性能分析（docs/性能分析/）

> 对插件自身运行时行为（定时器/监听器/线程模型/内存驻留）的深度分析，附风险分级与优化建议。

| 文档 | 用途 |
|------|------|
| [20261117-0021-IDEA性能影响-性能分析.md](./性能分析/20261117-0021-IDEA性能影响-性能分析.md) | 最新一期（第八期）：IDEA 性能影响分析。基线回归 master `906039f29`（发行态；dev 余额单列前瞻）。距上期 905 笔 +25031/−1556。主结论：IDE 全局面第五次维持无体感影响，**F1''' 索引化为本周期最大正贡献**（MyBatis/iBatis 两套「全项目 XML 清单」链换标量索引，旧 5s TTL 状态机退役）。新发现 P2 主菜＝IbatisTypeAliasResolver 首次调用整模块 VFS 全走查持读锁（previewAsync ReadAction.compute 内）；核心口径变化＝master/dev「各自修了一半」分裂态（dev 已收 T-PerfSweep30 全套，master 未含；master 用索引化另收 dumb 第 1 条）——合流继承矩阵见报告 §三。登记：索引版本 bump 升级首启一次性重索引、iBatis 静态缓存族 6 处跨项目撞键面。配套收口计划 T-PerfSweep31 |
| [20261104-0401-IDEA性能影响-性能分析.md](./性能分析/20261104-0401-IDEA性能影响-性能分析.md) | 第七期：IDEA 性能影响分析。**基线首次移至 dev `1bf55efa`**（在役日更形态，距上期 428 笔 +15544/−3477 为系列最大增量）。主结论：IDE 全局面第四次维持无体感影响，但「新增常驻 0」破例——S2 状态栏 widget 默认启用每项目 2s 轮询（P2）；P1＝预览首开五项账本四项坐实（重复写 exec 文件/DumbMode 吞 IndexNotReady/预热预算 500ms vs 实测 3016ms/一次打开装配两次）；DumbMode 防护面 5 处（空表缓存 5s 单槽比直抛更隐蔽，主控亲验修正子代理初判）。配套收口计划 T-PerfSweep30 五券——**2026-11-04 已实施并合 dev `25cb1eec`**（全量 9015/0/0/17；widget tick 实测 4.61µs 判登记不动；01d 预算调参等 T0 重采样） |
| [20261030-0331-IDEA性能影响-性能分析.md](./性能分析/20261030-0331-IDEA性能影响-性能分析.md) | 第六期：IDEA 性能影响分析（基线 master 1ecc0f87）。系列首次高级别发现清零：T-PerfSweep28 五券在位、3 处无上限缓存清零、53 笔增量全健康、新增线程/监听/Timer/常驻 0；唯一新发现 P3＝R29-1 多行模式取源惰性化（随 T-PerfSweep29 销账）。**20261104 补登：本行原漏登索引** |
| [20261029-0344-IDEA性能影响-性能分析.md](./性能分析/20261029-0344-IDEA性能影响-性能分析.md) | 第五期：IDEA 性能影响分析（基线 69d37526）。唯一高风险＝MapperJavaToXml 跳转标记（无门控/无 memo/命中不早退/5s 全扫落 daemon）；上轮 4 可修点随 T-PerfSweep27 销账；agent 织入面缩小；配套收口计划 T-PerfSweep28 五券 |
| [20261027-0821-IDEA性能影响-性能分析.md](./性能分析/20261027-0821-IDEA性能影响-性能分析.md) | IDEA 性能影响分析（详见文内风险分级与建议） |
| [20260910-0345-IDEA性能影响-性能分析.md](./性能分析/20260910-0345-IDEA性能影响-性能分析.md) | 复查版：上一版 P1/P2 兑现复核 + M54 红线治理 24 任务全景 + 三处新热点（重放守卫逐行 getText、CriteriaQuery gutter resolve、Regex 17→42） |
| [20260902-0054-IDEA性能影响-性能分析.md](./性能分析/20260902-0054-IDEA性能影响-性能分析.md) | 首版：结论=默认配置零常驻开销，唯一持续开销在日志捕捉链路（armed 态 100ms EDT 轮询 + 逐行 Filter 解析），P1~P3 分级 + 4 条优化建议 |

## 经验总结（docs/经验总结/）

> 跨任务可复用的工程实践沉淀（脚本管线、平台踩坑、录制/迁移等）。目录内共 51 篇（2026-11-30 合并态 `ls docs/经验总结/` 实测；并入前 dev 侧记 40、master 侧记 50），按时间倒序只列代表作；全量清单直接 `ls docs/经验总结/`。

| 文档 | 用途 |
|------|------|
| [20261125-1615-CI分片耗时构成与提速取舍-经验总结.md](./经验总结/20261125-1615-CI分片耗时构成与提速取舍-经验总结.md) | **CI 分片 16m21s 的构成与提速取舍**：稳态片 9m05s＝setup 70s（缓存恢复 44s）+ Gradle 7m37（配置/buildSrc ≈1m45 + `compileKotlin` 1m35 + `compileTestKotlin` 1m17 + 测试 2m07）；失控轮多出的 7 分钟全是重试阶梯把「测试红」误判成 zip-FS 竞态（跨尝试 append 日志 + 整文件匹配）。**拆片不划算**（固定成本 4~5 分钟/job、测试本体仅 2 分钟）；被否手段均有实证：build cache（T-TestPerf-01 陈旧编译产物假失败）、`maxParallelForks>1`（PersistentFS 互踩）、传项目 `.gradle` 工件（触发同一竞态）。已实施 P0＝重试分类重写 + `-SelfTest` |
| [20261113-0845-夜间dialect腿连红根因与真机实例对外可达四层排查法-经验总结.md](./经验总结/20261113-0845-夜间dialect腿连红根因与真机实例对外可达四层排查法-经验总结.md) | **夜间 dialect 腿连红四轮（环境腿，重点）**：真机实例「外部连不上」的四层排查法——①宿主机端口 ②DNAT 目标 ③容器内监听地址 ④`pg_hba` 放行来源；口诀「refused 在①③、超时在②、握手期断连在④」。本轮真凶是 ④（hba 只放行容器网段，外部源 IP 匹配不上 ⇒ `10054` / `The connection attempt failed.`，不是 refused），修法 `listen_addresses='*'` + `host all all 0.0.0.0/0 sha256` + `gs_ctl reload`（不 restart）；附整机重启后 gaussdb 库进程不自启、`gs_ctl` 缺 `LD_LIBRARY_PATH` 两坑 |
| [20261103-1140-预览面板原生控制台嵌入五层真因与三轮误判复盘-经验总结.md](./经验总结/20261103-1140-预览面板原生控制台嵌入五层真因与三轮误判复盘-经验总结.md) | **预览面板原生控制台嵌入（用户真机报障，重点）**：五层真因——①`editorHolder` 单槽位被降级装配/迟到换装挤出显示链（两个归属判据只看组件与宿主关系，宿主被摘下仍恒真）②DBN 对同一 exec 文件复用结果面板、新建控制台路径未清场 ③接管组未覆写 `displayTextInToolbar()` ④结果区 160px `minimumSize` 钳住折叠 ⑤回收守卫无条件写回 160px + split 放大后 divider 停在旧绝对位置。含三轮误判复盘、排查顺序与可复用坑清单 |
| [20261031-2215-全量实施批的五个教训-经验总结.md](./经验总结/20261031-2215-全量实施批的五个教训-经验总结.md) | **`git add -A` 吞冲突标记**（只查索引不查内容，判据＝全仓 grep 冲突标记清零）、**Kotlin 增量编译不跟踪 data class 构造器签名**（定向测试 NoSuchMethodError 是假红，删 test class 重编）、**`Class.forName` 探测在 headless 恒 false 且分不清「探测失败」与「功能不存在」**、**合流会推翻刚定的行数预算**（正解是继续拆不是提额）、**文字记录会与产物脱节**（引用历史结论前先复核产物）；附写集切分观察 |
| [20261026-1310-Embedded报障JAR形态三版本对账与四层测试缺口复盘-经验总结.md](./经验总结/20261026-1310-Embedded报障JAR形态三版本对账与四层测试缺口复盘-经验总结.md) | **@Embedded 报障（JAR 形态）**：宿主级联修复 + 四层测试缺口复盘（判定层/锚点形态/桶位错位/**锚点不一致**）+ 取证手法（exec 与对话框共用 result.sql 互证、gutter 栈帧考古、来源标签诊断日志前置、三版本 worktree 对账） |
| [20261024-1914-执行计划取源换源十二轮拉锯与平台关联副作用-经验总结.md](./经验总结/20261024-1914-执行计划取源换源十二轮拉锯与平台关联副作用-经验总结.md) | **执行计划取源/换源十二轮拉锯**：根因是平台「选中即关联」无公开清除 API ⇒ 插件自建换源 UI 必然失败，W12 定案交还原生 `Data Sources` 菜单。六条硬纪律（javap 核签名 / runCatching 伪装 / 反向探针须真删符号 / 提交态编译 / 沙盒合成输入不可靠 / 失败先分型） |
| [20261025-0830-录制沙盒许可失效新真因idea.key缺失-经验总结.md](./经验总结/20261025-0830-录制沙盒许可失效新真因idea.key缺失-经验总结.md) | **许可失效真因（推翻旧归因）**：agent 加载 ≠ 许可生效，真因是沙盒 `config/idea.key` 缺失；判定双证 + IPGP 2.x 只读平台 vmoptions + 三个假线索 |
| [20261023-0910-ACP-agent认证模式致会话永久Preparing-经验总结.md](./经验总结/20261023-0910-ACP-agent认证模式致会话永久Preparing-经验总结.md) | **ACP agent 认证模式**：`agent_auth=EXPLICIT_SELECTION` 致会话永久 Preparing，改 `MANAGED_EXTERNALLY` 即通；设置页无此开关、必须先关 IDE 再改文件 |
| [20260923-1055-多工作树并行构建资源实测与定例-经验总结.md](./经验总结/20260923-1055-多工作树并行构建资源实测与定例-经验总结.md) | **构建并发定例（O-65）**：瓶颈是内存不是 CPU、上限 2 路、日常 testFast 双路/全量单路收口、降片换并行证伪 |
| [20260922-2310-子智能体测试分层与收口时序-经验总结.md](./经验总结/20260922-2310-子智能体测试分层与收口时序-经验总结.md) | **测试三档分层（用户口径）**：子代理只跑定向 / 收口派只读代理跑一次全量 / 构建校验仅大改动或发版前；**长命令一律后台启**、不 sleep 轮询；待办清单与进度同步 |
| [20260920-1700-子智能体后台派发与并行调度-经验总结.md](./经验总结/20260920-1700-子智能体后台派发与并行调度-经验总结.md) | **并行靠后台派发**（`run_in_background: true` 逐条派，一条消息塞多个调用实测只产出一个）；派发前三检查 + 收口协议 |
| [20260919-2345-多路并行开发中的验证盲区与收口陷阱-经验总结.md](./经验总结/20260919-2345-多路并行开发中的验证盲区与收口陷阱-经验总结.md) | 四类绿灯看不出的问题 + 「判有无用户受影响看产物不看文档自述」+ 收口禁 `&&` 串联 + 合并重排触发顺序依赖；本仓最全的流程级教训 |
| [20260919-2210-AI-Assistant-ACP接入IDE-MCP工具-经验总结.md](./经验总结/20260919-2210-AI-Assistant-ACP接入IDE-MCP工具-经验总结.md) | 让 ACP agent 调用插件注册的 `sqlv_*` 只读工具：Codex 与终端路线可用，Claude Agent 因上游缺陷不可用 |
| [20260915-0900-插件测试套件提速-经验总结.md](./经验总结/20260915-0900-插件测试套件提速-经验总结.md) | 测试提速方法论（T-TestPerf2）：先测量再动手、三条已证伪并行路、可复用五招、提速之外三个真问题 |
| [20260910-0100-IntelliJ演示GIF录制-经验总结.md](./经验总结/20260910-0100-IntelliJ演示GIF录制-经验总结.md) | 演示 GIF 录制管线（脚本重放 + 帧稳定采样）、坐标标定、分镜偏离教训、262 沙盒编译三处必改 |
| [20260912-0855-插件免重启更新与跨版本签名核验-经验总结.md](./经验总结/20260912-0855-插件免重启更新与跨版本签名核验-经验总结.md) | 动态热替换平台机制 / 五入口反射范式 / 跨版本签名护栏 / 踩坑清单 / 本地热替换测试三步 |
| [20260902-1730-Kotlin转Java-经验总结.md](./经验总结/20260902-1730-Kotlin转Java-经验总结.md) | Kotlin → Java 全量改写：Wave 分批迁移 + 固定验证链 + 测试源集共存 + Windows 内存映射锁规避 |
| 其余（墙钟压缩 T-TestPerf4~15 / T-ReleasePerf6~7 / 门禁事故 / Wiki 同步等） | 直接 `ls docs/经验总结/` 按日期检索；本表只保证高频主题可达 |

## 录制与验收（docs/录制/）

> 演示动图录制/验收的操作手册（2026-10-31 随 T-RecordSkillConsolidate 从文档站迁入，录制起点自此固定在插件仓）。方法论已固化为 `.agents/skills/ide-demo-gif/`（录制）与 `.agents/skills/ide-ui-acceptance/`（验收），脚本以 skill 内 `scripts/` 为权威源。

| 文档 | 用途 |
|------|------|
| [演示GIF录制指南-说明文档.md](./录制/演示GIF录制指南-说明文档.md) | 面向下一次录制/补拍的手册：成品规格写死（1370×984 构图 / 1280 宽 / 15fps / 4~6MB）、`runIde -PgifRecord=true` 262 沙盒启动、环境就位清单（主题/缩放/字体/窗口定位/输入法）、分镜与坑表，附 `node record/tools/verify_gif.mjs <gif>` 产物校验 |

## 开发计划（docs/开发计划/）

> **活跃与近期清单见 [索引/开发计划.md](./索引/开发计划.md)**（2026-10-10 T-DocIndexSlim 起独立维护，含状态列与时间倒序；**2026-11-07 状态拆分**——已完结条目移入 [索引/开发计划-已归档.md](./索引/开发计划-已归档.md) 591 条，主索引只留活跃/待拍板/冻结与近期）。本节只列近期与常查项。
> 目录内共 **676 篇** .md（2026-11-07 `ls` 实测）。新增计划请登记到 `索引/开发计划.md`，不在此重复维护。

| 文档 | 用途 |
|------|------|
| [20261024-0841-T-SelfUpdateRollback-自更新回滚上一版-开发计划.md](./开发计划/20261024-0841-T-SelfUpdateRollback-自更新回滚上一版-开发计划.md) | O-150 自更新回滚上一版（UpdateBackupStore zip 快照 + UpdateSection 回滚按钮；W1+W2 已实施，真机端到端未验） |
| [20261024-1026-文档站演示动图录制事故修复-开发计划.md](./开发计划/20261024-1026-文档站演示动图录制事故修复-开发计划.md) | 64 张 GIF 全量视觉审查后立项：5 张严重 + 8 张轻微 + 3 张待裁决；三条系统性根因（IME 未绕开/跳行弹窗泄漏/验收只看机械指标） |
| [20261023-1304-T-SettingsSearchA-接入IDE自带设置搜索索引-开发计划.md](./开发计划/20261023-1304-T-SettingsSearchA-接入IDE自带设置搜索索引-开发计划.md) | 设置项接入 IDE 自带搜索索引（运行期 `search.optionContributor` EP + `ideSearchEntries` 单一数据源） |
| [20261010-1414-T-DocIndexSlim-文档瘦身与索引积压补齐-开发计划.md](./开发计划/20261010-1414-T-DocIndexSlim-文档瘦身与索引积压补齐-开发计划.md) | 文档巨型单文件瘦身与索引积压补齐（CHANGELOG/变更记录/MEMORY 三巨型 + 511 条漏登记） |
| [20260826-巨型文件拆分降低token消耗-开发计划.md](./开发计划/20260826-巨型文件拆分降低token消耗-开发计划.md) | T-M53 巨型文件拆分（两轮完成：测试文件按主题拆 + 7 个生产单类巨文件降到 2000 行以下） |
| [20261010-1407-T-RepoLayout-仓库目录结构优化与本地凭据收拢-开发计划.md](./开发计划/20261010-1407-T-RepoLayout-仓库目录结构优化与本地凭据收拢-开发计划.md) | 仓库目录结构优化与机器本地文件收拢 `.local/` |
| [20261010-1414-T-LocalEnvOverride-本机路径与代理归口local-env-开发计划.md](./开发计划/20261010-1414-T-LocalEnvOverride-本机路径与代理归口local-env-开发计划.md) | 本机路径与代理归口 `.local/local.env`（入库脚本不再写死本机绝对路径） |

## 调研报告（docs/调研报告/）

> 竞品分析、可行性分析、技术验证等。目录内共 **109 篇**（2026-11-03 master 并入 dev 后实测，含原 `docs/调研/` 并入的 GUI 自动化选型主报告与三份子报告），其中轮次系列占多数（竞品横向对比 35 篇 + 全分支功能全景审计 25 篇）——**系列只登记最新一期 + 范围**，需要历史期次直接 `ls docs/调研报告/ | grep <系列名>`。

| 系列 / 文档 | 用途 |
|------|------|
| [20261103-1200-预览面板缺陷无GUI复现与验证手段-调研报告.md](./调研报告/20261103-1200-预览面板缺陷无GUI复现与验证手段-调研报告.md) | 回答「每轮验证都要用户重启 IDE 复现」的成本问题。反编译锁定平台重挂触发点：`DatabaseServiceViewContributor$BaseViewDescriptor.getContentComponent()` → `new ServiceViewComponentWrapper(view.getContent().getComponent())`，而 wrapper 构造器只有 `add(component,"Center")` → AWT 立即从我们 split 摘走。**实测证伪**「headless 平台真实触发」：descriptor `isValid()` 恒 false，`getContentComponent()` 返回 null（附探针输出与"挂在共享夹具上会连坐 5 例"的警示）。定三层手段：B 组件树不变式（秒级，夹具已改用平台真实类）+ C 自动化 runIde（助手自跑，覆盖时序与视觉）+ 用户只看最终一次 |
| [20261029-2024-瀚高海量与人大金仓三方言支持-调研报告.md](./调研报告/20261029-2024-瀚高海量与人大金仓三方言支持-调研报告.md) | 瀚高 / 海量 / 人大金仓三方言支持三路交叉调研（三家官方文档 + 驱动 jar 反编译 + MP 3.5.17/3.5.18.1 + 本机 IDEA 262 制品 + 本仓源码审计 + **金仓 DBX 真机九探针**）。**基线 dev `9df5d55d`（12 方言）**。结论：金仓早已在册且六项核心形态真机全对（LOWER 493/493、`Conflict Resolution: UPDATE`、`FORMAT JSON` 单列 JSON、`DELETE…LIMIT` 报语法错误），缺口＝保留字缺 `enckey` / 增强捕获语句面未登记 / PG 协议版驱动被误判；瀚高 V9 = PG 14、海量 G100 = openGauss 6.0，形态可整体复用 PG，须单独取证三点：瀚高 150 保留字与 dev `PG_RESERVED`(86) **双向有差集**（多 65 词全是类型名/函数名，PG 多 1 词 `procedure`）→ 并集 151、Vastbase 同收两种 upsert 而同内核 openGauss 真机只认 MySQL 形态、瀚高默认 `dbmode=oracle`（`INTERCHANGE` 引号名大小写互换 + 空串存 NULL）。三族驱动均整体改名（`org/postgresql` 条目 0）→ 增强捕获不能靠 PG 名单覆盖；dev 已有华为 GaussDB 三族登记先例可照抄 |
| [20261029-1215-GaussDB方言支持-调研报告.md](./调研报告/20261029-1215-GaussDB方言支持-调研报告.md) | GaussDB 方言支持三路交叉调研（官方文档 + MP 源码/jar + openGauss 5.0.0 真机 + 华为驱动 jar 反编译）。结论：GaussDB 已是 openGauss 别名、非零支持；形态不必分叉、身份必须分叉；并推翻三条既有结论（`LIMIT 1,2` 假绿探针、`supportsDeleteLimit` 依据失效、保留字用错 PG 基线缺 17 词含 `rownum`）。§七 另查增强捕获链：驱动类名白名单漏华为两族 → attach 零事件，且 openGauss 驱动谱系注释写反（2.x/3.x=`org.opengauss.*`） |
| **竞品横向对比（系列，第三轮~第三十六轮）** | 每轮含市场快照（下载量/评分/关键词位次）+ 竞品动向 + 功能建议 + 候选池编号（D/R/V/O 系）。**最新一期**：[20261104-0820-竞品横向对比与功能建议-第三十六轮调研报告.md](./调研报告/20261104-0820-竞品横向对比与功能建议-第三十六轮调研报告.md)（V236 六项落定、当日上架成制度、MybatisToolPlus 取证降 P2；落地册占 D210/V237/O-160） |
| **插件 IDEA 性能影响（24 篇，第十二轮~第二十六轮）** | 每轮给发现点台账（F 编号）+ 风险分级 + 修复落位。**最新一期**：[20261021-1613-插件IDEA性能影响深度分析-调研报告.md](./调研报告/20261021-1613-插件IDEA性能影响深度分析-调研报告.md)（F79 两刀修复 + F95~F110 十六条新增 + F83 维持挂账） |
| **全分支功能全景审计（系列，第一轮~第二十七轮）** | 全分支资产/债务盘点 + 排期与功能池。**最新一期**：[20261104-0642-全分支功能全景审计与持续演进-第二十七轮调研报告.md](./调研报告/20261104-0642-全分支功能全景审计与持续演进-第二十七轮调研报告.md)（深查版：优劣势分级 + 六条新盲区〔agent 卸载残留/历史多项目混流/超大 SQL 无护栏等〕、新功能候选 13+5 项；新面孔＝t-testgap-speed T8 生产修复未合、fix-scan-bannedapi-edt 已含于 dev） |
| [20260928-1219-Embedded注解识别-调研报告.md](./调研报告/20260928-1219-Embedded注解识别-调研报告.md) | @Embedded 注解三路交叉调研（官方文档/仓库/jar 反编译）与识别方案 |
| [20260918-T-FidelityEval-高保真求值模式评估报告.md](./调研报告/20260918-T-FidelityEval-高保真求值模式评估报告.md) | 高保真求值模式评估（自研渲染器 vs 真 MyBatis 引擎） |
| [20260919-T-FidelityEval-自研与真引擎已知差异清单.md](./调研报告/20260919-T-FidelityEval-自研与真引擎已知差异清单.md) | 自研渲染器与真引擎的已知差异清单（T-FidelityEval / T-TailSweep2 G1） |
| [20260918-testDatabase驱动管线打通-记录.md](./调研报告/20260918-testDatabase驱动管线打通-记录.md) | testDatabase 驱动管线打通记录（T-TestDbDriver），含「10 绿」判据来历 |
| [20260902-1700-SqlSourceInterceptor自动注入可行性分析.md](./调研报告/20260902-1700-SqlSourceInterceptor自动注入可行性分析.md) | SqlSourceInterceptor 设置开关化可行性（方案 A 确认可行，后续 1710 计划实施） |
| [20260828-2000-P-立项-05-方言输出真实验证-报告.md](./调研报告/20260828-2000-P-立项-05-方言输出真实验证-报告.md) | 方言输出真机验证（DBX MCP 通道七数据库家族零缺陷 + 测试环境清单与工作流陷阱） |
| [20260822-1500-竞品分析与优化建议.md](./调研报告/20260822-1500-竞品分析与优化建议.md) | 插件定位、已有功能、竞品格局全面分析（M30+ 立项依据） |
| [20260822-1800-官网设计借鉴与实现参考.md](./调研报告/20260822-1800-官网设计借鉴与实现参考.md) | 官网设计模式与实现方案记录 |
| 其余（核实道/验证报告/差异清单等） | 直接 `ls docs/调研报告/` 检索 |

> 少数调研材料的原始素材不随本仓同步，本索引不登记其内容与路径（见下方「私有目录」节）。

## 验收文档（docs/验收文档/）

> 合并/里程碑交付的集中验收材料（命名与归属见 [文档命名规范-说明文档.md](./规范/文档命名规范-说明文档.md) §验收文档）。目录内共 **67 篇**（2026-11-04 实测；2026-10-31 时为 53 篇，含原 `docs/验收报告/` 并入的两篇），只列近期与常查项。

| 文档 | 用途 |
|------|------|
| [20261104-0410-dev-vs-master-262沙盒增量功能验收-验收文档.md](./验收文档/20261104-0410-dev-vs-master-262沙盒增量功能验收-验收文档.md) | dev 相对 master 增量在 262 沙盒的集中验收（19 域矩阵）：新 EP 全生效、Banned API 全链路、捕捉链/方言红条/${} 守卫真机证据；缺陷 UI-001（EDT 慢操作）已修复合 dev 并复验；三项真机人工待走查 |
| [20261021-1830-T-PerfSweep26-性能二十六轮发现点收口-验收文档.md](./验收文档/20261021-1830-T-PerfSweep26-性能二十六轮发现点收口-验收文档.md) | 性能第二十六轮收口（七券十处改动三路并行零冲突）：含**两条计划前提被实测推翻**与**一次真空绿修正**；真机走查八条 |
| [20261016-T-DevFullUI-合流后全功能沙盒验收记录.md](./验收文档/20261016-T-DevFullUI-合流后全功能沙盒验收记录.md) | 合流后全功能沙盒验收：44 组新增与历史待验功能；243 沙盒全屏/置顶，按批重启复验 |
| [20261007-1244-T-SqlToJavaPromote-SQL转Java反向转换全覆盖与Beta转正-验收文档.md](./验收文档/20261007-1244-T-SqlToJavaPromote-SQL转Java反向转换全覆盖与Beta转正-验收文档.md) | SQL→Java 反向转换全覆盖与 Beta 转正：往返门禁 + 全量 testShards + G1~G12 缺口台账 |
| [20261006-1031-dev分支回流237笔-验收文档.md](./验收文档/20261006-1031-dev分支回流237笔-验收文档.md) | dev 回流 master 前全量验收（`master..dev`=237 笔，src/main 105 文件 +6606/−422） |
| [20261008-1623-dev-bak对比master-新增功能验收文档.md](./验收文档/20261008-1623-dev-bak对比master-新增功能验收文档.md) | dev-bak 相对 master 的用户可见增量集中验收：28 项增量各给入口与可判定预期 + 已回流勿重复清单 + 已知边界 |
| [20260929-2207-批次8-待完成清单实施批-验收文档.md](./验收文档/20260929-2207-批次8-待完成清单实施批-验收文档.md) | 批次 8 交付（含 O-84/O-87 销账、W4 三计划、R3 日期族修复） |
| [20260917-1435-master合入dev与第六轮五计划PerfSweep4尾巴项-验收文档.md](./验收文档/20260917-1435-master合入dev与第六轮五计划PerfSweep4尾巴项-验收文档.md) | 20260917 批次集中验收：master 合入 dev + 第六轮五计划 + T-PerfSweep4 七项 + 尾巴项闭环 |
| 第十九轮续实施验收入口（M19 系列，10 篇） | 见下方「历史验收入口」节 |
| 其余 | 直接 `ls docs/验收文档/` 检索 |

### 历史验收入口（M19 第十九轮续实施）

- [非UI余项收口对账](./验收文档/20261016-T-M19-非UI余项收口对账-验收文档.md)：追加目标逐项映射实物、代码/非UI证据、UI禁令及内容发送授权边界。
- [UI 增量正式验收](./验收文档/20261015-2338-T-M19-UI增量正式验收文档.md)：11 组用例、48 格 UI 矩阵，含正反例、截图命名与结果表。
- [O145/V178 Runner 与真库正式验收](./验收文档/20261015-2345-T-O145-V178-Runner与真库正式验收文档.md)：12 组来源/目标/执行安全用例，DBX 引擎语义证据不替代 Runner。
- [非 UI 真库只读语义实证](./验收文档/20261015-T-M19-非UI真库只读语义验证-验收文档.md)：生产 JAR 生成长 WHERE COUNT/EXPLAIN，MySQL/PG COUNT=1、负对照=3，无现有表写入。
- [一万条历史非 UI 性能基线](./验收文档/20261016-0010-T-M19-一万条历史非UI性能基线-验收文档.md)：5 个新 JVM、100 个暖态样本，Reader/Search P50/P95 及环境限制。
- [R90 跨会话计划历史](./验收文档/20261016-T-M19-R90-跨会话EXPLAIN计划历史-验收文档.md)：独立默认关闭保留开关、原始计划存储披露、UUID/项目/SQL 隔离、预算/清理晚回调。
- [R91 AI 上下文 v2](./验收文档/20261016-T-M19-R91-AI上下文v2-验收文档.md)：已取得计划的严格投影、当前目标匹配、真实复制与零网络/JDBC 活探针。
- [R92 FieldFill 安全模拟](./验收文档/20261016-T-M19-R92-FieldFill安全模拟-验收文档.md)：仅手填字面量、默认关闭、显式值优先、预设清理/目标重渲染与双语控件。
- [R94 审阅后诊断反馈](./验收文档/20261016-T-M19-R94-审阅后诊断反馈-验收文档.md)：严格默认投影、删段编辑、逐次同意、最终载荷预算，未真实上传。
- [O147 真实 agent 与融合历史](./验收文档/20261016-T-M19-O147真实agent与双通道融合-验收文档.md)：JDK17/8 真实 JDBC 事件、追加修订、回调逆序、有界编码和四读取入口。
- [V178 真实DatabaseTools非UI补验](./验收文档/20261016-T-M19-V178-真实DatabaseTools非UI补验-验收文档.md)：真实 243 映射/SqlFile/UUID/断开 session-console，三版签名、DM 初始化与桥包名修复。

## 发行说明（docs/发行说明/）

> 版本记录与发行材料。目录内共 **91 个 md 文件**（2026-11-23 实测）；版本号规范见 [版本号规范-说明文档.md](./发行说明/版本号规范-说明文档.md)（YYYY.M.D 一日一版）。近期版本逐条列出，历史版本按版本号检索。

| 文档 | 用途 |
|------|------|
| [20261127-1100-Mapper方法行预览与自研Wrapper及性能收口-发行说明.md](./发行说明/20261127-1100-Mapper方法行预览与自研Wrapper及性能收口-发行说明.md) | v2026.11.27 **正式版**（三轮内测 `2026.11.26-beta.1`/`beta.2`/`2026.11.27-beta.1` 转正）：范围＝上一正式版 `2026.11.25`（`452692060`）之后全部用户可见增量，按能力面合并为 11 项——新功能 2（Mapper 接口方法行预览 `12f3232b8`+`3d6bb9b57` 图标与快捷键两条入口 / 自研 Wrapper 子类父链识别 D256 `736b6a272`）、修复 7（图标左右序 alignment 分列 `031fb9089`+`6c1dc40a6` / 参数去重与注解定位 `0263bf788` / 双应用丢 SQL `ad4f5994b` / 预览链两处 UI 线程卡顿与回填丢失 `c5685aee8`+`3e434734f`+`3e52b138f` / 设置落点 `52322da26` / join 守卫 `84ae88a2d`）、优化 2 + 2 内部提速（T-PerfSweep34 券02/03/04 + T-AutoShowYield）；CHANGELOG 三段 beta 合并为正式段并删 beta 段、changeNotes 删 `v2026.11.27-beta.1` 块满足转正口径；零代码增量（`git diff --stat 2026.11.27-beta.1..HEAD -- src/main src/test` 为空）故沿用 beta.1 的分片读数、verifyGate 仍全量重跑；tag 前判据 C1~C9 绿 9/9 反向恰红；发行提交 `ccedc5be1`、tag 双仓令牌通路三方一致；release run **45927546245** conclusion=success；GitHub Release **460098138** / Gitee 发行版 **1373958**（[3/3] Verified、sha256 与 GitHub 附件逐字节一致、prerelease=false、正文含构建记录行、target 指 `ccedc5be1`）；Marketplace 最新批准版仍 `2026.11.25`、`hasUnapprovedUpdate=false`——正式版需网页表单手工上传，本版待用户上传 |
| [20261127-0900-Mapper方法行预览快捷键与性能收口-内测说明.md](./发行说明/20261127-0900-Mapper方法行预览快捷键与性能收口-内测说明.md) | v2026.11.27-beta.1 **内测**（新基号 11.27，11.26 已被昨日 beta.1/beta.2 占用；beta.2 发行版与 tag 保留不动）：范围＝`2026.11.26-beta.2` 之后 11 笔用户可感 `src/main` 提交收口为 2 个任务面——Mapper 方法行预览链（快捷键按方法定位 `3d6bb9b57`、Wrapper 参数去重与注解 SQL 定位 `0263bf788`、图标左右序改 alignment 分列 `031fb9089`+`6c1dc40a6` 第三次报障定案修法、兜底锚点移出 EDT `c5685aee8`）与 T-PerfSweep34 性能五券（券01 `3e434734f` / 券02 `56162eaf6` / 券04 `a33d99a4a` / 券03 `0b581d5b1` / 券05 `3e52b138f`，收尾 `7d6359b2b`）；mcprush / 内容营销 / 盘点 / 验收册 / 记忆精简 / CI 测试类不计入；changeNotes 按同日累计口径含 beta.2 六项 + 本版八项，删 beta.1/beta.2 两块满足 C9；**一并修两处历史账实不符**（CHANGELOG 8.13 段被灾后恢复重复插回导致 M15 出现 3 次 + beta 期条目浮空，已从 `9c1a1b724^` 取回干净结构；T-MapperPreviewOrder 机制描述停在被推翻的中间版本，改写为 alignment 分列），并补 `7d6359b2b` 漏登记的 `GutterYieldRefreshScopeGuardTest`；tag 前判据 C1~C9 绿 9/9 反向恰红；发行提交 `3ae51f21e`、tag 双仓令牌通路三方一致；release run **45922059780** conclusion=success；GitHub Release **460070590** / Gitee 发行版 **1373746**（[3/3] Verified、sha256 与 GitHub 附件逐字节一致、prerelease=true、正文含构建记录行、target 指 `3ae51f21e`）；Marketplace 不收内测包 |
| [20261126-1118-Mapper方法行预览图标与双应用捕获修复-内测说明.md](./发行说明/20261126-1118-Mapper方法行预览图标与双应用捕获修复-内测说明.md) | v2026.11.26-beta.2 **内测**（同日第二轮，beta.1 发行版与 tag 保留不动）：范围＝`2026.11.26-beta.1` 之后 2 个用户可感 `src/main` 任务面（T-MapperMethodSqlPreview `12f3232b8` 接口方法名行新增预览图标、与 XML 同一渲染链让位只让跳转 / T-EpAttachBeforeCapture `ad4f5994b` 捕获通道先于捕获开启装配、双应用并存先启动的不丢 SQL，落 beta.1 tag 之后、此前误落 beta.1 CHANGELOG 段本版归位）；engine-jar / agent 旁路 / 测试文档类不计入；changeNotes 按同日累计口径含 beta.1 四项 + 本版两项；tag 前判据 C1~C9 绿 9/9 反向恰红；发行提交 `0bda99e74`、tag 双仓令牌通路三方一致；release run **45748639475** 15/15 全绿 conclusion=success；GitHub Release **458919338**（prerelease，8,545,229 字节、sha256 `de95c5b9…`）/ Gitee 发行版 **1369919**（[3/3] Verified、prerelease=true、构建记录行建版自带）；Marketplace 不收内测包 |
| [20261125-1630-自动开窗让位与设置落点及自研Wrapper预览-内测说明.md](./发行说明/20261125-1630-自动开窗让位与设置落点及自研Wrapper预览-内测说明.md) | v2026.11.26-beta.1 **内测**（新基号 11.26，11.25 已被今日正式版占用）：范围＝`2026.11.25` 正式版 `452692060` 之后 3 个用户可感 `src/main` 任务面（T-ServiceJoinWrapperPreview D256 `736b6a272` 自研 Wrapper 子类预览 + join 消费族守卫 / T-AutoShowYield `12b84ae03` 同侧让位不顶在用面板 / T-SqlLogSettingsJumpAnchor `52322da26` 齿轮入口落点复位页顶）；CHANGELOG 本版段 Added/Changed/Fixed 归类；tag 前判据 C1~C9 绿 9/9 反向恰红（本版块 4 条 + 评分句）；发行提交 `fbb91e565` 临时 index 精确提交避开同树 engine-jar 并行改动；release run **45578089046**（首轮 agenttest `SenderLoopDrainRateTest` 512 vs 513 差 1 瞬态红、本地单跑绿，rerun --failed 后 15/15 全绿 conclusion=success）；GitHub Release **457858600**（prerelease=true，8,523,490 字节、sha256 `fae36bda…`）/ Gitee 发行版 **1366979**（[3/3] Verified、prerelease=true、构建记录行建版自带）；Marketplace 不收内测包 |
| [20261125-1130-Mapper根标签与类级跳转及两侧让位转正-发行说明.md](./发行说明/20261125-1130-Mapper根标签与类级跳转及两侧让位转正-发行说明.md) | v2026.11.25 **正式版**（今日 beta.1 转正）：3 个用户可感 `src/main` 任务面（T-MapperNavNamespaceJump 根标签跳接口类 / T-MapperClassJump 接口类名跳 XML / T-MapperNavYieldBothSides 两侧让位+即时重算），11.24 让位分侧被本版取代；CHANGELOG 合并两段 beta 为正式段删内测块；tag 前判据 C1~C9 绿 9/9 反向恰红；发行提交 `452692060`，相对 beta.1 的 `7e2927f16` 零代码增量（beta.1 CI run 45533621550 已 15/15 全绿）；正式版 release run **45540690521**（不带 notes / marketplace_lite）**conclusion=success** 17/17 全绿；GitHub Release **457628600**（prerelease=false，8,512,805 字节、sha256 `43f57ae1dce6…`）/ Gitee 发行版 **1365576**（[3/3] Verified，sha256 逐字节一致、prerelease=false），tag `452692060`；构建记录行 CI 窗口内提前填入、建版自带省 PATCH；Marketplace 回读最新批准版仍 11.23、本版待用户上传 |
| [20261125-1018-Mapper根标签与类级跳转及两侧让位-内测说明.md](./发行说明/20261125-1018-Mapper根标签与类级跳转及两侧让位-内测说明.md) | v2026.11.25-beta.1 **内测**（新基号 11.25，11.24 已被上一轮 beta.1 占用）：范围＝`2026.11.24-beta.1` 之后 3 个用户可感 `src/main` 任务面（T-MapperNavNamespaceJump 根标签跳接口类 / T-MapperClassJump 接口类名跳 XML / T-MapperNavYieldBothSides 两侧让位+即时重算），其余为内容营销 / 计划 / 调研 / 探针类提交；CHANGELOG 本版段补齐上一版漏记的根标签跳转；tag 前判据 C1~C9 绿 9/9 反向恰红（本版块 3 条 + 评分句，删旧 beta 块满足 C9）；发行提交 `7e2927f16`，tag 双仓推送令牌通路四方 ref 一致；release run **45533621550**（notes + marketplace_lite=true）**conclusion=success** 15/15 全绿；GitHub Release **457588462**（prerelease=true，8,512,867 字节、sha256 `73b4001dddc0…`）/ Gitee 发行版 **1365279**（[3/3] Verified，sha256 逐字节一致、prerelease=true），tag `7e2927f16`；构建记录行 CI 窗口内提前填入、建版自带省 PATCH；Marketplace 不收内测包 |
| [20261124-2117-Mapper接口方法行跳转图标让位分侧修复-内测说明.md](./发行说明/20261124-2117-Mapper接口方法行跳转图标让位分侧修复-内测说明.md) | v2026.11.24-beta.1 **内测**（新基号 11.24，11.23 已被正式版占用）：范围＝`2026.11.23` 之后唯一用户可感 `src/main` 增量 beef3fa18（让位只作用于 XML 语句行，Mapper 接口方法行恒显示本插件图标），其余为内容营销 / 计划 / 调研 / 索引类文档；tag 前判据 C1~C9 绿 9/9 反向恰红（本版块 1 条）；首次 release run 45402634095 @ `fd3fd57b1` 因 `IbatisNavigationLineMarkerProvidersTest` 过期断言红（publish 跳过、无半成品 Release），并行会话修 `1fbc45c58` 后 tag 前移双推；重派 release run **45405615361** @ `1fbc45c58`（notes + marketplace_lite=true）**conclusion=success** 15/15 全绿；GitHub Release **456830812**（prerelease=true，8,505,774 字节、sha256 `23334d613fc6…`）/ Gitee 发行版 **1363694**（[3/3] Verified，sha256 逐字节一致、prerelease=true），tag `1fbc45c58`；构建记录行 CI 窗口内提前填入、建版自带省 PATCH；Marketplace 不收内测包 |
| [20261123-1450-显示名更名与裸SQL横幅及实体字段等修复转正-发行说明.md](./发行说明/20261123-1450-显示名更名与裸SQL横幅及实体字段等修复转正-发行说明.md) | v2026.11.23 **正式版**（今日两轮内测 beta.1 / beta.2 转正，范围＝`2026.11.21` 之后全部用户可见增量，两段内测段由 CHANGELOG 正式段取代、发行版保留共存；共 7 项：显示名更名 MyBatis SQL Visualizer、Marketplace 描述关键词批、描述补国产库覆盖句、裸 SQL `${}` 直替横幅、实体字段识别对齐真机语义、setEntity 逐列独立参数键、无数据源执行失败绿块修复）；tag 前判据 C1~C9 绿 9/9 反向恰红（正式块 7 条）；release run 45127346425 conclusion=success（17 job 全绿，不带 marketplace_lite），GitHub Release 455090440（prerelease=false，8,505,711 字节、sha256 `0bf609fa44b2e3ab…`）/ Gitee 发行版 1357146（[3/3] Verified，sha256 逐字节一致），tag `5c00ae070`；构建记录行 CI 窗口内提前填入、建版自带省 PATCH；Marketplace 待用户上传 |
| [20261123-1331-实体字段与setEntity参数键及无数据源绿块修复-内测说明.md](./发行说明/20261123-1331-实体字段与setEntity参数键及无数据源绿块修复-内测说明.md) | v2026.11.23-beta.2 **内测**（今日第二轮，beta.1 内容与其后增量一并纳入累计口径，beta.1 发行版保留共存）：范围＝`2026.11.23-beta.1` 之后 3 项用户可感修复——实体字段识别对齐真机语义（T-EntityFieldStaticHidden D254 `8b2b15e13`，静态常量不当表列、父子类同名字段只留子类声明、参数提示与 XML 补全去噪、含 Heavy 跨文件继承夹具）、`setEntity` 每条件独立填值（T-SetEntityParamKeyCollision D255 `33661f779`/`f9aa1b375`，逐列独立参数键 + SET 全列同步，定向 15/0、回归 42/0、反向 9/6 与 4/1）、无数据源执行失败结果区整块绿空白（T-NoDataSourceGreenResultPanel D253 `4a2d08978`，不透明底色 + 失败收口重建预览编辑器）；tag 前判据 C1~C9 绿 9/9 反向恰红（累计块 7 条）；release run 45118927241 conclusion=success（15/15 全绿，notes + marketplace_lite=true），GitHub Release 455035105（prerelease=true，8,505,734 字节、sha256 `77a4f8d3e9d7e944…`）/ Gitee 发行版 1356763（[3/3] Verified，sha256 逐字节一致），tag `1ad94be76`；构建记录行 CI 窗口内提前填入、建版自带省 PATCH；Marketplace 不收内测包 |
| [20261123-1010-显示名更名与描述关键词及裸SQL直替横幅-内测说明.md](./发行说明/20261123-1010-显示名更名与描述关键词及裸SQL直替横幅-内测说明.md) | v2026.11.23-beta.1 **内测**（新基号 11.23，11.21 已被正式版占用）：范围＝`2026.11.21` 正式版之后 39 笔提交（用户可感改动 4 项，余为可发现性 D244~D252 调研 / 计划 / 内容营销备料与 E2E 取证刷新）——显示名更名 SQL Visualizer → MyBatis SQL Visualizer（T-D244 B1 `acd4c8bdb`，名称字段补 mybatis 系搜索词，ID / 界面品牌文案不变）、Marketplace 描述关键词批（D246 `de2f03f7a`，首行 40 字符 + iBatis/GoldenDB/openGauss + slow query/execution plan/sql formatter）、描述补增强捕获国产库覆盖句（`9e3493389`，达梦/人大金仓/GaussDB/磐维/OceanBase/GoldenDB）、裸 SQL 形态 `${}` 直替风险横幅（T-DollarPlainSqlBanner `15a166f43`/`8ceced35b`）；tag 前判据 C1~C9 绿 9/9 反向恰红；release run 45098822458 conclusion=success（notes + marketplace_lite=true），GitHub Release 454919533（prerelease=true，8,497,825 字节）/ Gitee 发行版 1355888（[3/3] Verified，sha256 `bc22eafec758c8c7…` 逐字节一致），tag `7dfd85f5d`；用户中途反馈更新日志每行过长，tag 前 amend 简化四条后重打（未推无副作用） |
| [20261121-1710-预览工作台收尾与增强捕获修复批-发行说明.md](./发行说明/20261121-1710-预览工作台收尾与增强捕获修复批-发行说明.md) | v2026.11.21 **正式版**（今日内测 `2026.11.21-beta.1` 转正，11.21 基号未被占用）：范围＝`2026.11.17` 之后全部用户可见增量（内测 11.19-beta.1/beta.2 与 11.21-beta.1 全部内容并入，两段内测段由 CHANGELOG 正式段取代、发行版保留共存）；beta.1 之后新增四批——设置页「公开的工具」灰字描述双语化（T-McpToolDisplayDesc `e6e5acee7`，定向 35/0、反向恰 2 红）、状态行如实说明目标 JDK 低于 8 已跳过注入并按本次运行事实优先（T-AgentStatusOldJvm `05fd3dff1` + T-AgentStatusOldJvm2 `95ecbea44`，反向 git 补丁 2 红→16/0）、老驱动内部语句过滤（T-DriverInternalSqlFilter `8ef85fe56`，反向 2 红→28/0）、多模块让位行级 PID 归属（T-MultiModuleConsoleYield `eb9711735`，反向 1 红→5/0）；tag 前判据 C1~C9 绿 9/9 反向恰红；release run 44888598532 conclusion=success（不带 marketplace_lite，CI 自动匹配发行说明），GitHub Release 453577457（prerelease=false，8,496,944 字节）/ Gitee 发行版 1342690（[3/3] Verified，sha256 `d0ab8901ecf14097…` 逐字节一致），tag `a05816485`；Marketplace 已上传在审（2026-11-21 用户上传，hasUnapprovedUpdate=true 等放行、不重传） |
| [20261121-0920-预览工作台收尾与识别链后台化-内测说明.md](./发行说明/20261121-0920-预览工作台收尾与识别链后台化-内测说明.md) | v2026.11.21-beta.1 **内测**（beta.2 内容与其后增量一并纳入累计口径，beta.2 发行版保留共存）：范围＝`2026.11.17` 之后全部增量按能力面合并。**本版新增**——工作台底部动作行（执行 SQL / 复制 SQL 出口，T-PreviewActionRow `81ebb4720`/`54af4e9f3`）、缺 `<sql>` 片段点此补上 + 补齐框选文件挂父组件修复（T-PreviewInfoLayout `54af4e9f3`）、结果区信息分区（警告只在横幅、性能建议独占一行）、「从文件加载」移到独立工作台（T-LoadFilePlacement `0611f6ab2`）、识别链与读盘全部移出界面线程（T-PerfSweep33 三券 `b64e71e43`/`7b318a5d1`/`ca1a38a3b` + T-Perf33MergeAlign `516acc09d`/`f20a79205`，13 类 130 例 0 红）、交流群弹窗二维码改引站点 .jpg（`d6d34c3dd`）；tag 前判据 C1~C9 绿 9/9 反向恰红；更新日志按用户中途反馈「适当合并」压成 14 条（23→13+评分句）；release run 44850274392 conclusion=success（15 job 一次过零瞬态红），GitHub Release 453360771（prerelease=true，8,492,141 字节）/ Gitee 发行版 1341016（[3/3] Verified），tag `34fa98812` |
| [20261119-2310-MCP免疫与预览独立工作台与D239工具清单修复-内测说明.md](./发行说明/20261119-2310-MCP免疫与预览独立工作台与D239工具清单修复-内测说明.md) | v2026.11.19-beta.2 **内测**（今日第二轮，beta.1 内容与其后增量一并纳入，beta.1 发行版保留共存）：范围＝`2026.11.17` 之后全部增量按能力面合并——独立工作台执行环 D233/D234、N+1 聚合视图 D235 点开看全与 D237 去重解耦、MCP 结构性免疫批、**D239 壳类 metadata 修复**（2026.3/2025.3/2026.2 工具清单只列一两个的根治，真机 263 三轮 165·11/154·0/165·11、2026.2 沙盒 68/11·57/0·68/11）、有界派发防卡死 `7e470a9e4`；tag 前判据 C1~C9 绿 9/9 反向恰红；曾误发正式版 2026.11.19（run 44562342176 + GitHub Release 451605163 + tag）经用户点名撤回后改发内测；release run 44567164326 conclusion=success（首轮 test(4) 弹窗测试时序抖动一红、rerun --failed 后全绿），GitHub Release 451646351（prerelease=true，8,463,757 字节）/ Gitee 发行版 1329942（[3/3] Verified），tag `4596fa90b` |
| [20261119-0249-内测-beta.1-MCP免疫与预览独立工作台-内测说明.md](./发行说明/20261119-0249-内测-beta.1-MCP免疫与预览独立工作台-内测说明.md) | v2026.11.19-beta.1 **内测**：范围＝`2026.11.17` 之后 66 笔（SQL 预览独立工作台整批 + HD 吸收五项 D215~D219 + PerfSweep31/32 + **T-McpGlobalBreakHardening** MCP 结构性免疫批）。MCP 批三件用户可感修复：2026.3 工具清单只剩 1 个（工具集三钩子缺失，`c75203c7b`）、子页 apply 不广播致热同步从未触发（`e08f7430e`）、总开关关闭不碰平台过滤链 + 契约白名单熔断（`db2eaaaef`/`d00b49801`）；261/262/263 真机 `/stream` 全 200 + 11 工具在列，verifyMarketplace 三目标 Compatible；release run 44374665772 conclusion=success，GitHub Release 450431730（prerelease=true，8,419,861 字节）/ Gitee 发行版 1325786（[3/3] Verified），tag `b2a1d0729`；用户可见更新日志按「新功能→修复→优化」重排（Gitee 正文 PATCH + preview.changeNotes 同步，zip 内嵌文本随下版） |
| [20261117-1605-正式版-iBatis自研语句名快捷键预览修复-发行说明.md](./发行说明/20261117-1605-正式版-iBatis自研语句名快捷键预览修复-发行说明.md) | v2026.11.17 **正式版**（今日内测 `2026.11.17-beta.1` 转正；11.16 基号已被正式版占用，换次日新基号）：范围＝`2026.11.16` 之后唯一用户可感增量 T-IbatisAtShapeGate（`164e6a884`）——带 `@` 的自研 iBatis 语句名快捷键预览不再误报「未找到」，形状门放行 `@` + JDBC 错源兜底再按 iBatis 解析一次；release run 44045401925 conclusion=success，GitHub Release 448344057（prerelease=false）/ Gitee 发行版 1319336（[3/3] Verified），tag `885c7cacc`；Marketplace 未上传待用户手工 |
| [20261117-1002-内测-beta.1-iBatis自研语句名快捷键预览修复-内测说明.md](./发行说明/20261117-1002-内测-beta.1-iBatis自研语句名快捷键预览修复-内测说明.md) | v2026.11.17-beta.1 **内测**（11.16 基号已被正式版占用，换次日新基号）：范围＝`2026.11.16` 之后唯一用户可感增量 T-IbatisAtShapeGate（`164e6a884`）——带 `@` 的自研 iBatis 语句名（组名@命名空间.语句id）快捷键预览不再误报「未找到」，形状门放行 `@` + JDBC 错源兜底再按 iBatis 解析一次；定向 36/0 + 反向 3 红；release run 44000441309 14/14 全绿，GitHub Release 447987693（prerelease=true）/ Gitee 发行版 1317925（[3/3] Verified），tag `609ebd6df` |
| [20261116-1710-跳转图标索引化与补全清单提速-发行说明.md](./发行说明/20261116-1710-跳转图标索引化与补全清单提速-发行说明.md) | v2026.11.16 **正式版**（今早同日 `2026.11.16` 正式版 `f6eb27201` 因随后补入修复已撤回三端，改用同基号把两轮内测 `2026.11.16-beta.1`/`-beta.2` 转正；范围＝`v2026.11.14` 之后全部增量，含 11-15 内测 T-GutterFirstOpenDelay 五刀）：跳转图标统一索引化（Mapper `MapperNamespaceIndex` + iBatis `SqlMapNamespaceIndex`，冷开毫秒级、不闪没、目标没了收回、iBatis 不误跳）、后台预热延后且正确读权限、跨命名空间片段即时生效 + 片段 bind 常量识别、补全候选名称清单改项目级服务一次构建、日志工具窗告警清净；release run 43838427838 14/14 全绿，GitHub Release 446831020（prerelease=false）/ Gitee 发行版 1315689（[3/3] Verified），tag `9206b5d15`；Marketplace 未上传待用户手工 |
| [20261116-1448-内测-beta.2-补全候选名称清单索引化-内测说明.md](./发行说明/20261116-1448-内测-beta.2-补全候选名称清单索引化-内测说明.md) | v2026.11.16-beta.2 **内测**（同日第二版，累计含 beta.1）：T-IndexScanSweep2 P1——mapper 补全的跨文件片段名与 mybatis-config 变量名改项目级服务一次构建（索引代戳 ⊕ 逐文件 modStamp 失效，`MapperNamespaceIndex` v2 加 `#mapper`/`#config` 键），不再每次按键重扫 500 个 XML；定向 98/0 + 反向 1/3 红、CI 43816779504 8/8；release run 43819642950 13/13 全绿，GitHub Release 446702954（prerelease=true）/ Gitee 发行版 1314955（[3/3] Verified），tag `e4c4f6c77` |
| [20261116-1324-内测-beta.1-跳转图标索引化与片段常量收口-内测说明.md](./发行说明/20261116-1324-内测-beta.1-跳转图标索引化与片段常量收口-内测说明.md) | v2026.11.16-beta.1 **内测**（早前同日 `2026.11.16` 正式版已撤回全删，主分支补入新修复后改发内测版一次性纳入；范围＝`v2026.11.14` 之后全部用户可见增量）：跳转图标统一索引化（Mapper `MapperNamespaceIndex` + iBatis `SqlMapNamespaceIndex`，冷开毫秒级、不闪没、目标没了收回、iBatis 不误跳）、后台预热延后且正确读权限、跨命名空间公共片段即时生效 + 片段 bind 常量识别、日志工具窗告警清净；CHANGELOG 按能力面合并去重；GitHub + Gitee 双通道，Marketplace 不收内测包；release run 43810439012 13/13 全绿，GitHub Release 446648452（prerelease=true）/ Gitee 发行版 1314588（[3/3] Verified），tag `79ecd5a8c` |
| [20261115-0819-大工程Mapper跳转图标首开提速-内测说明.md](./发行说明/20261115-0819-大工程Mapper跳转图标首开提速-内测说明.md) | v2026.11.15-beta.1 内测发行（20261115）：T-GutterFirstOpenDelay 五刀 + 自定义 fileBasedIndex（mapper namespace 索引期摊平）+ 冷打开 Mapper 跳转图标提速；release run 43659175871 14/14 全绿，GitHub Release 445715456 / Gitee 发行版 1310184（[3/3] Verified），tag `1c36c369c` |
| [20261114-1613-今日内测转正式版-发行说明.md](./发行说明/20261114-1613-今日内测转正式版-发行说明.md) | v2026.11.14 **正式版**（内测 2026.11.13-beta.1/beta.2 与 2026.11.14-beta.1 三轮转正，范围＝`v2026.11.12` 之后全部增量，外加 T-LocalDirPersist 持久化修复 `59a9d1baa`）：预览打开链路（大工程卡死/白屏修复、装配预热、Example 条件后台反推、惰性控制台三档、不进重索引）+ 表名反查索引五连刀（注解索引 16804→812 类、重建 187ms、ORM 分源 JPA 适用）+ 判型依据可见与 SET 逐列填值 + SQL 补全一组修复（DEL_F 大写蛇形、大小写跟随、stale PSI、MBG 假列、FROM 反查兜底、实体缓存指纹）+ 提示与告警清净（方言死路提示、首次捕获引导每机一次、INSERT 列名让位原生、三条日志告警消除、热更新设置页守卫）；release run 43575726269 16/16 全绿，GitHub Release 445153267 / Gitee 发行版 1308206 |
| [20261111-1751-正式版-多字符运算符保真与内测转正-发行说明.md](./发行说明/20261111-1751-正式版-多字符运算符保真与内测转正-发行说明.md) | v2026.11.12 **正式版**（同日 beta.1/beta.2 转正，范围＝`v2026.11.11` 之后全部增量）：**多字符运算符保真**（词法器按最长匹配整体吐 token，修 `\| \|` / `: :` / `<= >` 这类产物级失真，复制与执行同源不再带坏 SQL）+ 两轮内测能力（MBG Example 按调用点还原条件、iBatis DAO 调用行预览与裸参数引号、执行失败按原因给可点入口、控制台日志静默冲刷、OceanBase EXPLAIN 索引建议）；定向 373/0/0、反向 13 例中 10 红、沙盒三面通过（执行面 not run）；gate run 42999416809 → GitHub Release 441530193 / Gitee 发行版 1297890 |
| [20261111-0248-正式版-捕获可见化与整类SQL消失根治-发行说明.md](./发行说明/20261111-0248-正式版-捕获可见化与整类SQL消失根治-发行说明.md) | v2026.11.11 **正式版**（同日 beta.1/beta.2 转正，范围＝`v2026.11.10` 之后全部增量）：**捕获静默路径可见化**（状态栏四段读数 + 「门禁陈旧」+ 判据收口防长事务误报）、**NestGate 深度泄漏根治**（异常出口 catch-all，失败语句也上榜）、**Mac/UOS findPsi 执行链修复**（T-ExecPsiGate）、**预览写语句完成态修复**（T-PreviewDmlResult）、**iBatis 全选/清除勾选联动修复**（T-IbatisSelectAll，收掉 v2026.11.10 已知问题）、两种日志形态与三方驱动登记缺口补齐 |
| [20261110-1330-正式版-iBatis2支持与GoldenDB与iBatis缺陷修复-发行说明.md](./发行说明/20261110-1330-正式版-iBatis2支持与GoldenDB与iBatis缺陷修复-发行说明.md) | v2026.11.10 **正式版**（同日 beta.1~beta.3 转正，范围＝`v2026.11.8` 之后全部增量）：三块新能力（iBatis 2.x 全面支持含双向跳转与参数可填值、中兴 GoldenDB 第 15 方言、SQL 列表追赶与风暴期刷新优化）+ 本轮修复六类（含 iBatis 两轮真机反馈六项、预览打开慢、PG 单语句 42601、误报未登记驱动、占位回填两处错位）+ **已知问题：selectByCondition 勾选联动下版修** |
| [20261110-1140-内测-beta.3-iBatis双向跳转与图标归位-发行说明.md](./发行说明/20261110-1140-内测-beta.3-iBatis双向跳转与图标归位-发行说明.md) | v2026.11.10-beta.3 内测：**iBatis 四项真机缺陷**——①XML 语句 `id` 上 Ctrl+B / Ctrl+Click 跳不回 DAO（XML 侧从未接 GTD 管线，新增 `IbatisXmlStatementGotoDeclarationHandler`，双锚 + 词索引目标集）；②DAO **方法定义行**多一枚点不开的预览图标（`StringSqlMethodGutterLineMarkerProvider` 把 `client.queryForList("User.x")` 当方法体内 SQL，补 `IbatisCallYieldGate` 让位）；③DAO 调用行双图标（方法名白名单与 `SqlMapExecutor` 入口名重叠，让位）；④`#x:jdbcType#` 填值无引号（jdbcType → `ParamHint`）。定向 39 例 0/0/0（含双向真实分派用例）；反向摘两处修复恰 2 红 |
| [20261110-0930-内测-beta.2-iBatis预览四项真机缺陷修复-发行说明.md](./发行说明/20261110-0930-内测-beta.2-iBatis预览四项真机缺陷修复-发行说明.md) | v2026.11.10-beta.2 内测：**iBatis 预览四项真机缺陷**——`<selectKey>` 子语句不展示（服务层未调 `renderSelectKey`，主语句恒在最前的顺序约束）、`#x#` 被格式化拆散（三条显示路径原子化）、勾选填值后重渲染失败静默（失败可见 + `idea.log` 带栈）、信息级说明混进红色失败行（fresh 结果为唯一事实源 + 分档）。144 例 0/0/0、保真 20/20 |
| [20261110-0300-内测-beta.1-iBatis交互补全-发行说明.md](./发行说明/20261110-0300-内测-beta.1-iBatis交互补全-发行说明.md) | v2026.11.10-beta.1 内测：**iBatis 交互补全**（T-Ibatis2Gap 券 A/B/C/D）——语句行 ↔ DAO 调用行双向跳转箭头（与 MyBatisCodeHelperPro 的让位门**解耦**）、预览参数可填值（条件行勾选 + iterate 值列表）、parameterMap 真实参数名、降级可见性分档。合并态定向 435 类 4461 例；沙盒 GUI 六项通过 + UI-001 复验闭环 |
| [20261109-1705-内测-beta.1-iBatis2支持与GoldenDB方言与SQL列表提速-发行说明.md](./发行说明/20261109-1705-内测-beta.1-iBatis2支持与GoldenDB方言与SQL列表提速-发行说明.md) | v2026.11.9-beta.1 内测（`v2026.11.8` 正式版之后，Gitee 抢先体验）：**iBatis 2.x 全面支持**（券 0/A/B/D/E/F/H——独立渲染链四态占位 + 14 个条件标签 + `<iterate>` / `<sql>` 内联 / `<selectKey>`，官方 2.3.4.726 引擎 20 形态黄金对照；DTD 随包内置离线可用；注入着色/折叠/补全；`<include refid>` 与 `SqlMapExecutor` statementId 双链跳转；`IBATIS` 独立来源）、**GoldenDB 第 15 方言**（384 词保留字 + 连接/角标/MCP/执行路由 + 增强捕获三面登记，驱动级替代读数 words=384 PASS）、**SQL 列表追赶与风暴期刷新优化**（券 A/B/B2/D/E/F/G/H/I——150ms 刷新窗、计数增量、尺寸缓存 102~232ms→7~9ms、追赶徽章、清屏丢数据修复、丢弃可见化与聚合、排水提速 23×、溢出账本真丢失 586→74）；两条真机缺陷修复（PG 只发 `TIMESTAMP` 42601、Oracle 五层继承链误报未登记驱动）。iBatis 合并态定向 397 类 3906 例 0/0/0；真机 GUI 走查未执行（环境受限）；GoldenDB 无真机引擎 |
| [20261107-1847-正式版-日期字面量与2026.3换源修复-发行说明.md](./发行说明/20261107-1847-正式版-日期字面量与2026.3换源修复-发行说明.md) | v2026.11.8 正式版（同日第二发，Gitee + GitHub 双通道，Marketplace 作者另传）：范围＝`v2026.11.7` 正式版之后，含内测 `2026.11.8-beta.1` 的累计内容，两条修复——①**日期族参数改 ANSI 类型字面量**（T-DateLiteralBackfill，`9779d173`；`DATE '…'` / `TIMESTAMP '…'`，修 Oracle ORA-01843/01861）；②**IDE 2026.3 换源退化**（T-ConsoleBind263，`bd4eff85` / `151573f2`；2026.3 移除 `setMapping(VirtualFile, LocalDataSource)` 致绑定清不掉→可选源被短路成单条、点选静默跑到旧库；改能力族探测写入口 + 回读核对 + 异步写动作同步兜底，并补「显式源不在可选集合时阻断」「绑定改不动时就地提示实际/请求目标」两道防护）。定向 211/0/0/0（日期）+ 40/39 执行/0/0/1 skipped（换源），反向共五处先红后绿；真机验收未执行（环境受限）；门禁 run 42365862246 15 job 全绿，Gitee 发行版 1283730 / GitHub Release 437524719（正式版，sha256 `2bf1b3cf…`，7,607,849 字节） |
| [20261107-1511-内测-beta.1-日期字面量回填修复-发行说明.md](./发行说明/20261107-1511-内测-beta.1-日期字面量回填修复-发行说明.md) | v2026.11.8-beta.1 内测（v2026.11.7 正式版之后的补丁版，Gitee 抢先体验；11.7 正式版同日已发，按「同日再发并入次日」用 11.8 基号，否则 `-beta.3` 低于正式版发不出去）：**日期族参数改用 ANSI 类型字面量**（T-DateLiteralBackfill，`9779d173`）——`LocalDateTime` 按 `toString()` 是 ISO `T` 形态，包成单引号后 Oracle 对 TIMESTAMP 列按 `NLS_TIMESTAMP_FORMAT` 隐式转换、`T` 不被接受 → ORA-01843；换成空格同样不够（`'2024-01-01 10:00:00.0'` 在 11g/23 实测 ORA-01861）。现由共享 `SqlDateLiteral` 产出 `DATE '…'` / `TIMESTAMP '…'`（`T`→空格、缺秒补 `:00`），覆盖面板参数行 / 复制可执行 SQL / 导出分享 / 增强捕获列表 / MP·批量·JPA·XML 模型链；形态不匹配或类型未知回落引号，SQL Server 与 SQLite 按方言门禁维持引号。R3 挂起的面板路径 D1 由此定案同步 ANSI 化。定向 211/0/0/0 + 反向三处先红后绿；真机验收未执行（环境受限）；门禁 run 42353060693 15 job 全绿、Gitee 发行版 1283195 / GitHub Release 437433065（sha256 `5627d968…`，7,590,244 字节） |
| [20261107-1040-正式版-磐维方言与运行期填值-发行说明.md](./发行说明/20261107-1040-正式版-磐维方言与运行期填值-发行说明.md) | v2026.11.7 正式版（四个内测版合并转正，Gitee + GitHub 双通道，Marketplace 作者另传）：**五块新能力**——自研框架页面 HQL 识别与转换（T-PagesHql）、Mapper↔XML 原生快捷键（T-MapperNavShortcut）、空 Wrapper 与 JPA 删除更新预览锚点（T-WriteFamily / T-JpaDeleteAnchor）、**磐维 PanWeiDB 方言与增强捕获**（T-IbatisPanwei——三面登记 V1/V2 同覆盖、`jdbc:panwei(DB):` 角标 + 恒 Oracle、未登记驱动点名、attach 补扫）、运行期 SQL 可填值（T-RuntimeSlotFill 四链路同文本）；另有开发者模式预览通道、日志「类名#方法名」。**修复**：跨通道去重、iBatis 参数、2026.3 热替换、运行期占位吃括号、可选片段回填错位、404 友好提示、热替换拒绝原因、捕获静默、工具语句误报超时。门禁沿用 run 42324880484（同代码状态，转正产物未重跑） |
| [20261107-0945-内测-beta.2-可选片段回填修复-发行说明.md](./发行说明/20261107-0945-内测-beta.2-可选片段回填修复-发行说明.md) | v2026.11.7-beta.2 内测（同日第二个内测版，Gitee 抢先体验）：**运行期占位两处回填错位**（T-RuntimeSlotOptionalFill，`f8adf101` / `bd641efe`）——三元占位注释里的 Java `?` 不再被朴素 `count('?')` 当成 JDBC 占位符（治面板多出的 `#param1`；改 string-aware 位点扫描，复制可执行 SQL 与命名参数来源判定同口径）；可选 if 片段改「整段一个 slot」（治填 `keyword` 占位留在字符串里、填 `minAmount` 出现 `AND amount >=` 悬空 + 重复行、取消包含残留前后缀；多值片段回退值位置模式并提示）。**更新日志口径**：内测只保留一个 beta 块，本版 `changeNotes` 合并 beta.1 六条 + 本版两条，beta.1 单独块移除。定向 6 类 99/0/0/0 + 两条反向验证 |
| [20261107-0842-内测-beta.1-运行期占位可填值-发行说明.md](./发行说明/20261107-0842-内测-beta.1-运行期占位可填值-发行说明.md) | v2026.11.7-beta.1 内测（Gitee 抢先体验）：**运行期拼接的 SQL 可填值**（T-RuntimeSlotFill 券 A/B/C——占位身份 `rtN` 与结构化模板、单遍扫描+区间记账的回填引擎、参数区「运行时值 #N · 类型」四类控件；预览/复制/导出回放/直接执行四链路同一份文本，留空逐字节一致；顺带修「括号包住的三元不被识别」）、**循环占位带模板摘要**（T-RuntimeConcat-Polish）、**开发者模式预览更新通道**（T-DevUpdateChannel——构建号连点 7 次读 `preview.update.json`）、**更新包 404/410 友好提示**（`InstallResult.NotPublished`）、**热替换被拒给确定原因**（T-HotSwapUnloadSafety——非动态 EP 事实表；243 只能重启、253/262/263 可热替换，probe 四平台取证） |
| [20261106-1545-内测-beta.2-磐维与iBatis支持及2026.3热替换修复-发行说明.md](./发行说明/20261106-1545-内测-beta.2-磐维与iBatis支持及2026.3热替换修复-发行说明.md) | v2026.11.6-beta.2 内测（同日第二个内测版，Gitee 抢先体验）：**磐维 PanWeiDB 增强捕获**（T-IbatisPanwei 券 C——`org.panweidb.Driver` 三面登记，V1 1.0.0 / V2 2.0.0 类形一致同套覆盖，字节级织入+JVM 校验；角标「Panwei（磐维）」；方言恒 Oracle，依据是建库参数 `DBCOMPATIBILITY` 默认 A，JDBC 的 `db_compatibility` 只控列名大小写不参与推断）、**未登记 JDBC 驱动点名**（券 D——空态诊断行 + 常驻状态栏）、**attach 补扫 2 轮 + 扫描预算只计候选类**（券 E）、**iBatis 2.x 参数解析**（券 A/B——`{pstm-N}` 三行组、剥一层结构方括号、`Types:` 按 id 并入，治方括号入 SQL 与 INSERT 整片 NULL）、**2026.3 热替换修复**（T-DynUpdate263）、**运行期拼接 SQL 预览修复**（T-RuntimeConcat）、**空 Wrapper 与 JPA delete/update 预览图标**（T-WriteFamily / T-JpaDeleteAnchor）、**CONFIG 看门狗自停可见化**（T-AgentSilentAfter16s，心跳 `gate` + 告警行）；同日两版验收手册见 `docs/验收文档/20261106-内测beta.1与beta.2-功能验收文档.md` |
| [20261106-0743-内测-beta.1-页面HQL识别与Mapper原生跳转-发行说明.md](./发行说明/20261106-0743-内测-beta.1-页面HQL识别与Mapper原生跳转-发行说明.md) | v2026.11.6-beta.1 内测（Gitee 抢先体验；2026.11.5 从未发行故跳号）：**自研框架页面数据源 HQL 识别与转换**（T-PagesHql——`<datasource>` 按 entityClass 与语句根标识符关系判定源语言，命中走 `previewHbmNamedQuery` 管道：实体→表名、属性路径→列名、`:name`/`?1`/`#{...}` 预处理成命名参数；泛化＝任意页面标签名 + `<dataValue>` 无 entityClass 载体；设置三档自动/仅SQL/仅HQL；「原文」页签 + 三种降级回退）、**Mapper 双向跳转接原生快捷键**（T-MapperNavShortcut——注册 `gotoDeclarationHandler`/`gotoRelatedProvider`，Ctrl+B 双向 + Ctrl+Alt+Home 关联符号，handler 优先于 reference、非 Mapper 位置零变化）、**跨通道重复条目折叠**（T-CrossChannelDedupe——crossKey 等价键 5s 窗折叠 + agent 副本融合升级 + 二进制签名归一 + 与「SQL 去重」开关解耦 + agent 四族 setObject 捕获面补齐）、**工具语句完成不再误报超时**（T8）、日志列表可选「类名#方法名」（T-LogMethodName，默认关）；门禁走 GitHub Actions mode=release，读数回填发行说明 |
| [20261104-1452-内测-线程与预览方言修复-发行说明.md](./发行说明/20261104-1452-内测-线程与预览方言修复-发行说明.md) | v2026.11.4-beta.1 内测（Gitee 抢先体验）：**Oracle 增强捕获只剩 `select 1 from dual`、业务 SQL 一条不出**（T-OracleWrapperRegistry——Oracle thin 对外是包装器 `OraclePreparedStatementWrapper`，prepare 面登记挂包装器、`executeQuery()` 织入点在包内 `T4CPreparedStatement`，登记对象与执行对象错位；修法＝`registerWithDelegates` 反射解一层包装 + `NestGate` 改「真产出才置位」+ 同帧重复出口去重，失败语句 3 条→1 条）、**打开预览即弹数据源选择器**（T-PreviewPreparePick，只实施「不弹不建链」，多源无记忆保持未绑定）、**改方言并刷新后底部红条仍报旧方言**（T-DialectGateRenderDialect，方言无关载体取最新决策、刷新重算证据）、**三类线程违规**（T-ThreadFix A 接管组 `ActionUpdateThread.BGT` / B 控制台 PSI 后台预暖后 write-safe 回 EDT / C 执行入口与方言映射派发改 `nonModal`）；真机日志 SEVERE 归零待发行包复验 |
| [20261103-1140-预览执行链修复与数据源下拉接管-发行说明.md](./发行说明/20261103-1140-预览执行链修复与数据源下拉接管-发行说明.md) | v2026.11.3 正式版（预览执行链整批修复 + 一项能力）：**执行 SQL 后预览面板下半区空白、连原生控制台工具栏都不出现**（五层叠加：`editorHolder` 单槽位被降级装配/迟到换装挤出显示链且归属判据恒真、DBN 复用结果面板致旧 Result 页签残留、接管组未覆写 `displayTextInToolbar`、160px 最小高度钳住折叠、回收守卫把 160px 写回；修法＝`mountEditorHolderContent` 单一装配口 + 清场 + 折叠标记）、**方言冲突放行把准备链静默卡死**（BLOCKED 先投把意图标完成 → `isPrepareActive` 假 → attachConsole 前早退）、**方言冲突渲染实例化设置树**（1.2s EDT 卡顿 + 面板转圈）、注解预览不预热、折叠结果栏回弹、agent 登记盲区降噪；新增**控制台工具栏数据源下拉接管（只换源不执行）**；预览打开每次省 1.7–2.0s（exec 写盘锁反转） |
| [20261102-1100-262执行链读锁与分页COUNT误触修复-发行说明.md](./发行说明/20261102-1100-262执行链读锁与分页COUNT误触修复-发行说明.md) | v2026.11.2 正式版（修复版，三处）：**2026.2 预览窗「执行 SQL」报方言不匹配且无法执行**（EDT 读锁硬抛被 `runCatching` 吞成空列表 → runners 归零，误套方言不匹配文案；修法＝两处反射调用包 `WriteIntentReadAction.compute`，重载选 243/262 交集的 `compute(Computable)`，首版 `compute(ThrowableComputable)` 在 262 上 `NoSuchMethodError`）、**`last("limit N")` 非分页查询误产分页 COUNT**（闸改为 `chain.pageLimit != null`）、**预览文档落盘写在写命令外致 EDT 硬抛 `Access is allowed from write thread only`**（T-PreviewDocPersistLock，落盘移进写命令块；用例改判 `beforeAnyDocumentSaving` 栈帧，计划原 `writeIntent=false` 前提被证伪）；262 运行时真机实效未取到读数 |
| [20261031-1512-十四方言转正与动态标签补全修复-发行说明.md](./发行说明/20261031-1512-十四方言转正与动态标签补全修复-发行说明.md) | v2026.10.31 正式版（beta.1/beta.2 转正，上架 Marketplace）：**方言 11→14**（GaussDB 独立身份 + 瀚高 153 词 + 海量 201 词 + 金仓三缺口）、**采集面方言无关化**（JDBC 接口匹配兜底 + 三道闸熔断 + 活性回落）、四方言预览恒降级修复（缺 `lang.parserDefinition`）、mapper XML 嵌套动态标签 `#`/`$` 补全修复、agent 控制台降噪 |
| [20261030-1655-预览PSI方言修复与agent控制台降噪-发行说明.md](./发行说明/20261030-1655-预览PSI方言修复与agent控制台降噪-发行说明.md) | v2026.10.31-beta.2 内测：修 **GaussDB / 达梦 / 瀚高 / 海量四方言预览恒降级、表列补全不可用**（根因＝四种自注册方言只注册 `sql.dialect`、缺 `lang.parserDefinition`，平台回落基语言解析器后强转抛 CCE，真机一下午 9 次、3 次 SEVERE 点名本插件）；顺带修跨版本隐患（`SqlFileElementType` 在 253/262 已删，改核心 `IFileElementType`）；agent 控制台输出默认静默、只留真实降级与熔断（`logLevel=debug` 恢复明细）；Gitee id 1256540 |
| [20261030-1300-十四方言与采集方言无关化-发行说明.md](./发行说明/20261030-1300-十四方言与采集方言无关化-发行说明.md) | v2026.10.31-beta.1 内测（Gitee 通道，次日基号提前发行）：**方言 11→14**（GaussDB 独立身份 + 瀚高 HighGo 153 词 + 海量 Vastbase 201 词 + 金仓三缺口）、**采集面方言解耦**（JDBC 接口匹配兜底默认开 + 三道闸熔断 + 活性回落 + OceanBase/MariaDB/SQLite 登记）、OceanBase EXPLAIN 档位改 TEXT、SQL Server 无排序分页补 `ORDER BY (SELECT NULL)`、premain 补挂延迟单位修复；Gitee id 1255993 |
| [20261030-1945-Mapper跳转与同类插件共存让位-发行说明.md](./发行说明/20261030-1945-Mapper跳转与同类插件共存让位-发行说明.md) | v2026.10.30 正式版（单项修复版）：Mapper 双向跳转图标与 MyBatisCodeHelperPro 等同类导航插件叠在同一行 → 新增共存让位门（全反射探测 + 前缀列表登记面）、设置项「与同类 MyBatis 导航插件共存时让出 Mapper 跳转图标」默认开；真机 A/B 旧包 4 图标 → 新包 3 图标；Gitee id 1254098 |
| [20261029-1645-MCP261全挂修复与方言推断收口-发行说明.md](./发行说明/20261029-1645-MCP261全挂修复与方言推断收口-发行说明.md) | v2026.10.29 正式版：**P0＝IDEA 2026.1.x 启用 MCP Server 后平台内置 MCP 服务对所有客户端 500**（`getFilters` 契约未被识别 → 空值兜底 + 先探测再注册）；方言推断证据按模块/激活 profile 收窄、不再被非 SQL 数据源带偏；定时任务线程调用栈项目帧；日志列表暂停态锚定与换行取源；三项性能收口；Gitee id 1253225 |
| [20261028-1401-Mapper双向跳转与增强捕获连接安全修复-发行说明.md](./发行说明/20261028-1401-Mapper双向跳转与增强捕获连接安全修复-发行说明.md) | v2026.10.28 正式版：Mapper 接口/XML 双向跳转、DDL 类型着色与筛选、方言闸门放行；增强捕获不再替换宿主 JDBC 连接（修 `$Proxy` 强转 CCE、达梦 connect 面 VerifyError）；Gitee id 1248470 |
| [20261026-1300-JAR实体嵌入列宿主级联-发行说明.md](./发行说明/20261026-1300-JAR实体嵌入列宿主级联-发行说明.md) | v2026.10.26 正式版：JAR/lib 实体嵌入列命名宿主级联（外部报障）+ 诊断日志；Gitee id 1242061 |
| [20261024-1030-方言执行闸门与设置搜索转正-发行说明.md](./发行说明/20261024-1030-方言执行闸门与设置搜索转正-发行说明.md) | v2026.10.23 正式版：**已上架 Marketplace（id 1202730）**；方言闸门放行语义、只读旁路、参数预设按方法隔离、EXPLAIN 计划历史、设置搜索等 |
| [20261023-1700-设置搜索与实体解析修复-发行说明.md](./发行说明/20261023-1700-设置搜索与实体解析修复-发行说明.md) | v2026.10.23-beta.3 内测：设置接入 IDE 搜索、实体解析系列、Disposer 内存泄漏修复 |
| [20261023-1900-JRebel崩溃修复与性能收口-发行说明.md](./发行说明/20261023-1900-JRebel崩溃修复与性能收口-发行说明.md) | v2026.10.23-beta.2 内测：JRebel 共存致目标 JVM 无法启动的急救修复（premain 兜底 + 名单/ASM 解耦） |
| [20261023-1200-方言执行闸门与只读预览旁路-发行说明.md](./发行说明/20261023-1200-方言执行闸门与只读预览旁路-发行说明.md) | v2026.10.23-beta.1 内测：方言闸门与只读旁路、回滚快照双态、AI 上下文 v2、FieldFill 安全模拟 |
| [20261016-1541-SQL日志交互与实体解析修复-发行说明.md](./发行说明/20261016-1541-SQL日志交互与实体解析修复-发行说明.md) | v2026.10.16 正式版：日志列表原生高亮/紧凑展示/单击预览/尾部跟随/同结构聚类、历史首载、调用栈折叠、预热自锁与耗时配色修复 |
| [20261010-1535-编码期能力补齐与增强捕获方言扩面-发行说明.md](./发行说明/20261010-1535-编码期能力补齐与增强捕获方言扩面-发行说明.md) | v2026.10.13 正式版：mapper XML 高亮补全、SQL 历史工作流、预览参数预设、分页模拟、EXPLAIN 结构化渲染、MCP 第十一工具 |
| [20261009-0000-调用栈悬停与最近执行记录与反向转换全覆盖-发行说明.md](./发行说明/20261009-0000-调用栈悬停与最近执行记录与反向转换全覆盖-发行说明.md) | v2026.10.9 正式版：调用栈悬停、最近执行记录弹框、SQL→Java 全覆盖、复制快捷键统一、历史 tab 常驻 |
| [20261007-0000-JPA链式参数修复与SQL日志性能优化-发行说明.md](./发行说明/20261007-0000-JPA链式参数修复与SQL日志性能优化-发行说明.md) | v2026.10.7 正式版：JPA 链式 setParameter 参数错位双根因根治、日志滚动与尾部跟随、并发监听性能 |
| [20260930-2213-嵌入实体识别与SQL日志屏蔽-发行说明.md](./发行说明/20260930-2213-嵌入实体识别与SQL日志屏蔽-发行说明.md) | v2026.10.6 正式版：@Embedded 三族识别补全、日志屏蔽、信创方言扩至 11 种、通用 XML 内嵌 SQL 识别 |
| [20260923-1058-回滚链与增强捕获可靠性大修-发行说明.md](./发行说明/20260923-1058-回滚链与增强捕获可靠性大修-发行说明.md) | v2026.9.23 正式版：一键回滚 SQL、增强捕获三项根治、错误定位全链、MCP 十工具上线、方言智能推断、执行安全双闸门 |
| [版本号规范-说明文档.md](./发行说明/版本号规范-说明文档.md) | 版本号规范（YYYY.M.D 一日一版） |
| [Gitee自动发行工作流-说明文档.md](./发行说明/Gitee自动发行工作流-说明文档.md) | **门禁→八处同步→发行提交→buildPlugin→标签→Gitee API 发行→回读校验全链路**；API 参数陷阱、脚本三模式、`inspect-plugin-zip.py`、tag 前移不删发行版；**双通道正文分工**（GitHub=CI 生成速览+折叠历史，Gitee=发行说明全文，不对齐）与**改正文 PATCH 三字段**（漏 `prerelease` 会把内测版改成正式版） |
| [T-ReleaseChecklist-发行检查清单.md](./发行说明/T-ReleaseChecklist-发行检查清单.md) | **发行检查清单**：发行链每步给动作/命令/判据，判据不满足不得勾选；发行上传维持人工；含 RC-P4b 双通道正文分工与 RC-R2c 发行后补正文 |
| [Marketplace发布流程-说明文档.md](./发行说明/Marketplace发布流程-说明文档.md) | 首次发布 Marketplace 全流程（双仓订正：源码链接填 GitHub 镜像、日常同步走 `push-all.ps1`）；含内测包用户升级路径 |
| [marketplace-custom-page.md](./发行说明/marketplace-custom-page.md) | Marketplace 自定义页 Markdown 版（整页复制到市场 Documentation 编辑器） |
| [20260923-marketplace-审核回复稿.md](./发行说明/20260923-marketplace-审核回复稿.md) | Marketplace 审核邮件回复稿 v2（internal API usage & compatibility） |
| 更早版本（v2026.9.22 及之前，约 22 篇） | 直接 `ls docs/发行说明/` 按版本号检索 |

## 内容营销（docs/内容营销/）

> 对外内容稿（含内部落点指引），按需分发；命名与归属见 [文档命名规范-说明文档.md](./规范/文档命名规范-说明文档.md)。

| 文档 | 用途 |
|------|------|
| [已发布内容清单.md](./内容营销/已发布内容清单.md) | **已发内容的唯一台账**：各平台篇数 / 每篇标题+链接+发布时间+关键设置 / 当期数据 / GEO 读数。问「发过什么、链接在哪、数据如何」先读它 |
| [多平台发布手册.md](./内容营销/多平台发布手册.md) | 六平台入口/编辑器/标签规则/风格/坑位、配图规范、自动化速查、发布前 9 项清单、文档站配套规则。发帖前先读 |
| [skill: content-publishing](../.agents/skills/content-publishing/SKILL.md) | **多平台发布作业法**（2026-11-27 沉淀）：拆稿差异化、图片地址三级来源、CSDN/知乎/掘金三套 CDP recipe、判罚红线（知乎营销警告实证 / 51CTO 零容忍）、核验与回填 SOP、11 条坑速查。发文章时直接调 skill |
| [知乎ORM选题池.md](./内容营销/知乎ORM选题池.md) | 知乎 ORM 选题池（20 题，按实测热度排序）+ 取数口径；含「计数 +1 但列表不显示＝审核中」的判读 |
| [20261026-微信推荐长文-服务未启SQL先知.md](./内容营销/20261026-微信推荐长文-服务未启SQL先知.md) | 微信推荐长文（**已发布 2026-11-23**，`mp.weixin.qq.com/s/qlWxXJrMr1nD_NWyrCHfBg`）：正文 3516 字 / 14 图 / 零表格 + 附录发布清单 |
| [JPA域定位-静态预览与运行期互补.md](./内容营销/JPA域定位-静态预览与运行期互补.md) | 讲清本插件与 IDEA 官方 Hibernate Debugger 的静态/运行期分工（不贬损平台能力） |
| [老版本承接-2024x-2025x-还能装谁.md](./内容营销/老版本承接-2024x-2025x-还能装谁.md) | 对外稿（2026-11-27 大重构 + 5 张 Marketplace 截图）：从「老版本用户」扩为「IDE 版本两端错配」——版本号读法、三个自查入口、八家实查区间表（2026.3 与 2024.x 双列）、退版阶梯、四条路代价；配图在 `内容营销/img-20261127/`（upload/ 为 1200px 上传版）；未发布 |
| [封面-制作源文件.html](./内容营销/封面-制作源文件.html) / [封面-方图源文件.html](./内容营销/封面-方图源文件.html) | 封面模板源（16:9 与 1:1 两套），改文案后浏览器截图出图 |

## MCP 工具（docs/mcp/）

| 文档 | 用途 |
|------|------|
| [MCP-Tools-Agent-Guide.md](./mcp/MCP-Tools-Agent-Guide.md) | **MCP 工具 Agent 使用指南**（O-89/R7）：11 个工具名/入参/只读写语义/门控规则全部取自源码（`McpToolGate` + `@McpDescription`），面向外部 AI agent 与操作者 |

## 私有目录（不同步）

> 仓库工作区里可能还有若干**不纳入版本控制**的本地目录，用于存放不外发的材料。它们不是本仓的一部分，内容与路径均不在本索引登记范围内；本索引只覆盖受版本控制的 `docs/` 文档。新增对外文档时请勿引用此类目录。

## 图片（docs/images/）

- [group-qr.png](./images/group-qr.png) / [wechat-qr.png](./images/wechat-qr.png) — 插件介绍页群二维码 / 微信二维码
- **功能演示图不入库（2026-10-27 起）**：README 与文档站的功能动图统一引用官网 URL（`https://sql-visualizer.jvtools.cn/demo/{name}.gif`）。原 `demo-0N-*.gif`（10 个）与 `screenshot-0N-*.png`（6 个）合计约 12MB 已删：那批图带 `Start Free Trial` 水印（属对外事故元素，同一批还被上传到了 Marketplace Screenshots），且 README 早改用官网 URL 后已成孤儿。Marketplace Screenshots 上传源改从文档站 `public/demo/` 取（无水印重录版）。详见 `docs/规范/文档命名规范-说明文档.md` §图片/设计稿。

## 归档记忆（docs/memory-archive/）

> 从本地记忆系统归档的已完成/已交付内容，不再每次会话加载，按需查阅。

| 文档 | 用途 |
|------|------|
| [README.md](./memory-archive/README.md) | 归档索引（已修复 Bug + 已解决踩坑 + 方法论 + 用户环境，含分类统计） |
| [bug-fixes/](./memory-archive/bug-fixes/) | 已修复 Bug：exists/iscrud/reverse/jpa/sql-capture/p051 等 |
| [pitfalls/](./memory-archive/pitfalls/) | 已解决踩坑：IN 子句/HQL/JPA/gutter/selectCollection/startcapture 等 |
| [user-context/](./memory-archive/user-context/) | 用户环境记录 |

## 变更记录（docs/变更记录.md）

| 文档 | 用途 |
|------|------|
| [变更记录.md](./变更记录.md) | **全量变更记录总册**（唯一权威，只追加）。总册只保留最新月条目，更早按月归档到 `docs/变更记录/全量-{YYYY-MM}.md`（单月超 300KB 再分 `全量-{YYYY-MM}-上半月` / `-下半月`），顶部有归档索引表 |
| [变更记录/](./变更记录/) | 两个分册系列，**不是同一种文档**：`全量-*` 为中文表格式交付记录（对应总册）；`发行-*` 为版本分区式 CHANGELOG 归档（对应根 `CHANGELOG.md` 历史版本段） |
| [索引变更记录.md](./索引/索引变更记录.md) | 本索引自身的变更史（2026-10-10 T-DocIndexSlim 起独立维护） |

## 检索指引（按需求找文档）

| 想查什么 | 去哪查 |
|----------|--------|
| API 支持状态 / 官方全量覆盖 / 目标状态 | `架构设计/MP-MPJ官方API覆盖矩阵.md`、`JPA-Hibernate官方API覆盖矩阵.md`、`其他ORM官方API覆盖矩阵.md` |
| 真实项目语法形态 / 模式编号 P/Q/U/X / 测试语料 | `需求文档/MPJ用法收集与兼容性测试清单.md` |
| 功能需求定义（F-01~F-20） | `需求文档/20260812-1058-...-需求文档.md` |
| 代码怎么组织 / 链路怎么走 / 怎么扩展 | `架构设计/01-项目架构总览.md` → `02-核心流程详解.md` → `03-开发与测试指南.md` |
| 任务编号 T-xx / 里程碑排期 / 实现思路 | `索引/开发计划.md`（活跃与近期 80 条）+ `索引/开发计划-已归档.md`（已完结 591 条） |
| 版本记录 / 版本号规范 / 发行流程 | `发行说明/` + `发行说明/Gitee自动发行工作流-说明文档.md` |
| 弹窗/通知触点盘点 / 新弹窗能否弹 / 准入检查 | `规范/设计规范-弹窗克制红线.md` |
| 文档命名 / 格式规范 | `规范/文档命名规范-说明文档.md` |
| 改完代码要手工验什么（沙盒/真机） | `规范/测试沙盒验证清单.md` |
| 大文件怎么改才省 token | `规范/代码编辑规范-grep优先读取.md` |
| 产品介绍 / 使用说明 | `README.md` |
| 竞品动态 / 性能发现点 / 全分支盘点 | `调研报告/`（最新一期见上表，历史期次按系列名 `ls \| grep`） |
| 多智能体调度经验 / 踩坑指南 / 代码扩展点（本地私有） | `~/.zcode/cli/memories/projects/mybatis-plus-sql-visualizer-*/memory/`（并行登记脚本 `C:\Users\USER\.zcode\cli\parallel_tasks.py`，用法见文件头 🔴 提示块） |
| 已修复 Bug / 已解决踩坑（归档） | `docs/memory-archive/README.md` |
| 全局通用记忆（跨项目复用） | `~/.zcode/cli/memories/global/`（索引 `README.md`） |
| 记忆精简规范 | `docs/规范/记忆精简规范.md` |
