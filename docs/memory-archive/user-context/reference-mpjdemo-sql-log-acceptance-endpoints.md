---
name: reference-mpjdemo-sql-log-acceptance-endpoints
description: mybatis-plus-join-demo 的 SQL 日志验收驱动法——工程位置/端口 8082/挂 agent、N+1
  与跨线程负例与慢查询三个专用端点、StdOutImpl 让「~ 近似耗时」通道可验
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_a383805c-722d-4353-8ff2-a7e7a0f56f84
---

# mybatis-plus-join-demo：SQL 日志验收（B 组）的驱动装置

**工程**：`F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer-demo\mybatis-plus-join-demo`，主类 `cn.song.mpjdemo.MybatisPlusJoinDemoApplication`，端口 **8082**。用户从 IDE 启动时命令行带 `-javaagent:...\mpsv-agent\mps-sql-agent-*.jar=port=<随机>;stackFrames=24`——**agent 是客户端**，插件不连它就没有增强捕获条目。

**日志通道**：`application.yml` 里 `log-impl: org.apache.ibatis.logging.stdout.StdOutImpl` → SQL 同时进控制台，所以「agent 精确耗时（无前缀）」与「控制台解析近似耗时（带 `~`）」两条通道都能造出来，D215 分档验收可做。

**三个验收专用端点**（`PerfDemoController`，注释即写明为演示录制用）：

| 端点 | 造出的形态 | 用途 |
|---|---|---|
| `GET /mpj/perf/n1` | `selectById` 循环 **5 次**（同模板 `WHERE id = ?`、同请求线程、毫秒内） | D216/D235 的 N+1 正例 |
| `GET /mpj/perf/slow` | `SLEEP(1.2)` 的慢查询 | 慢查询标红 / 耗时读数 |
| `GET /mpj/device/one/{id}` 并发若干个 | 同模板各 1 条，落在不同 Tomcat 线程 | N+1 **负例**（跨线程不该聚合） |

**判定要点**：N+1 阈值默认 **5**（`isSuspect(count >= 5)`），而 `perf/n1` 一次只产 5 条——**刚好压线**。稳妥做法是连打两轮（10 条）：同线程则 10 条同桶、跨线程则各 5 条，两种情况都命中；但 60 秒滑动窗过期后红标自愈，调用完要立刻去看列表。

**已知数据面**：`/mpj/device/one/5`、`/6` 返回 **500**（表里没这俩 id，取空后炸），造负例用 1~4 即可（4 个并发请求足够拿到 ≥2 个线程）。

**前置开关（易漏）**：跑 D216/D235 验收前确认工具栏「SQL 去重」**已勾选**。D237（`5dfae3264`）之前它没勾则 `windowStamps` 不登记 → 红徽标恒不出现、聚合无从触发，且用户侧零提示；D237 已解耦，但旧构建上仍会踩。**验 D237 本身则相反**：先让用户取消勾选，再打 `perf/n1`，红徽标应照常出现。

**每轮驱动的固定动作**：`n1` 连打两轮 + 并发 4 个 `device/one/1..4`（本轮实测四个并发全部 200）+ 一条 `slow`，然后**回报 `date` 时间戳**并告诉用户「60 秒窗什么时候关」——用户在窗口内看不到红标就得重打一轮。用户重启沙盒后会直接要「再来一轮」，不必重新侦察端口。

**通道差异会改摘要长相（判读纪律，20261119 两轮实证）**：N+1 聚合摘要的线程段取决于条目走哪条通道——**控制台解析通道**（`StdOutImpl` 日志）拿不到线程名 → 摘要只剩「命中 N 条 · 时间」，线程段按设计缺省；**agent 通道**才有「线程 http-nio-8082-exec-N」。所以「摘要里没线程名」先判通道，别当缺陷查。判通道看面板底部状态行：出现「增强捕获：已挂载 pid=… ｜ 已收事件 N 条 ｜ 接口兜底匹配 5 个驱动（已织入 5 个）」＝agent 已连；用户**重启 demo 应用后 pid 会变**（本轮 64704 → 8496），端口仍是 8082。

另：取消勾选「SQL 去重」后琥珀色 `×N` 折叠计数徽标会一起消失（它本就是去重折叠的产物），但琥珀「同结构 N 条」与红色「疑似 N+1」应当**独立仍在**——若它们也消失了，那是另一个耦合缺陷，别误判成同一个。

其余可用端点（日志多样性、看代理帧）：`/mpj/locator/lambdaJoin`、`/mpj/locator/queryJoin`、`/mpj/full/joinKinds`、`/mpj/full/aggregate`、`/mpj/ext/*`。

**调用栈代理帧反解复现端点（B6/D217，demo 仓 `16c9529`，20261121 加）**：`/mpj/proxy/trace/jdk`（手工 `Proxy.newProxyInstance` 实现业务接口 `ProxyTraceService`——真实运行期 `$ProxyN` 栈帧；刻意不用 `@EnableAspectJAutoProxy(proxyTargetClass=false)`，那会把无接口 bean 一起改成接口代理致启动失败）与 `/mpj/proxy/trace/cglib`（`ProxyTraceHeavyService` 无接口 + `@Transactional(readOnly=true)` → Spring Boot 默认 proxy-target-class=true 触发 CGLIB）。判据：弹层里 `$ProxyN#queryUser` 应显示为业务接口 FQCN、`$$EnhancerBySpringCGLIB$$`/`$$FastClassBySpringCGLIB$$` 帧显示为基类 FQCN。**领域事实**：MyBatis mapper 调用栈里天然有 `$ProxyN` 帧（mapper 本身就是 JDK 代理），任意端点都能看到代理帧，但 CGLIB 与业务接口形态此前无专用语料。无 GUI 快验：插件仓 `E2E_SCRIPT=dev-support/e2e-fake-ide/script-proxytrace.txt bash dev-support/e2e-fake-ide/run-e2e.sh`（环境变量 `MPSV_DEMO_ROOT=<demo 仓根>`、`MVN=D:/HuanJing/Maven/maven-mvnd-1.0.3/bin/mvnd`、`JAVA_HOME=D:/HuanJing/Java/jdk1.8.0_181`、`PROBE_PORT` 默认 53999 撞车就换），从 `evidence/app.log` 的 `[T-SourceJumpFunnel]` 行核帧名——`[T-SourceJumpFunnel]` 只列业务帧（定位侧 `$Proxy` 被框架门跳过），CGLIB 增强帧却完整在场；agent jar 用 `sub-projects/sql-visualizer-agent/build/dist/mps-sql-agent.jar`（build/libs 下是历史版本命名 jar）。

curl 一律 `--noproxy '*'`（本机代理 7890 不该拦 127.0.0.1）。**FakeIde 读数坑**：probe.log 里 EVENT 的 `sd=`（栈快照）被 clip **900 字符**且中段折叠「<…中间省略 N 帧…>」——`$ProxyN#queryUser` 业务代理帧在中段看不到，完整帧名一律看 `evidence/app.log` 的 `[T-SourceJumpFunnel]` 行（定位诊断完整列业务帧池）；dumpWindow/report-events 同样 clip 900。demo 编译入口 `mvnd`（`D:/HuanJing/Maven/maven-mvnd-1.0.3/bin/mvnd`，mvn 不在 PATH），`mvnd -q -pl mybatis-plus-join-demo -am compile`；e2e 真机读数后 evidence/ 三件（probe/app/run-meta）按仓内惯例随验证轮提交。

**不知道 demo 装在哪时怎么定位**（20261119 实测好用）：`netstat -ano | grep LISTENING` 找到监听端口 → `Get-CimInstance Win32_Process -Filter 'ProcessId=<pid>' | Select -ExpandProperty CommandLine` → 命令行里既有 `-javaagent:...\mpsv-agent\mps-sql-agent-*.jar=port=<n>;stackFrames=24`（说明挂了插件 agent），也能从 classpath 的 `...\mybatis-plus-join-demo\target\classes` 反查出工程路径。注意 Bash 里 `powershell -Command` 输出重定向到 `/tmp` 后 python 读不到（MSYS 路径），改写到 `C:/Users/USER/AppData/Local/Temp/`。

相关：[[reference-mpj-jar-lookup]]（MPJ 1.5.8 签名查证）、[[reference-ibatis2-demo-live-run]]（另一套 iBatis 语料）。
