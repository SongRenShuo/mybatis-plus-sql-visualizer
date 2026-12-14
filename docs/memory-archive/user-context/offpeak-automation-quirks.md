---
name: offpeak-automation-quirks
description: ZCode 闲时任务（OffPeakCreate）与 GUI 自动化的实测坑——闲时模型白名单拒绝显式 GLM-5.3 ID（省略
  model 才用默认）、免费配额耗尽须改日重试、CronCreate 全局 20 任务上限；卡巴斯基排除项 GUI 代操作全流程（WPF setValue
  须补键击提交、窗口前台锁须用户点一下）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_70b8a1b6-cdda-41a3-ba53-e650b496c141
---

2026-09-27 实测（mpsv 项目建「dev 分支实施盘点待办」闲时任务 + 卡巴斯基白名单代操作）。

## OffPeakCreate（闲时任务）三坑

1. **模型白名单拒绝显式 GLM-5.3 ID**：用户点名「模型使用 glm5.3」时，`ListModels` 可见的 `bigmodel-offpeak-idle-plan/GLM-5.3`、`…/GLM-5.3-Flash`、`bigmodel-individual-coding-plan/GLM-5.3-Flash`（会话同款）**全部被 OffPeakCreate 拒绝**（"not in the idle-time allowed model list"）——闲时通道只认自己的默认白名单，**省略 model 字段才能创建**（即用闲时默认模型；历史 5 个闲时任务均如此）。
2. **免费配额耗尽**：省略 model 后仍报 "The idle-time task quota is used up for now"——**改日重试即可**（时间窗恢复）；prompt 终稿备好原样重提。
3. **CronCreate 另有全局保留任务 20 上限**：已完结（completed+disabled）的旧 cron 任务照占坑，删一条才腾位（实例：用户删「新功能开发」后创建成功）；「删第二条同名任务」前先把两条内容都展示给用户确认（同名任务内容可能都已兑现）。
4. **配额耗尽的替代通道＝CronCreate 单次定时任务**（20260927 二次实测）：闲时配额耗尽后，同一 prompt 用 CronCreate 创建为**当日定点单次任务**（cron 写死当日日期如 `2 23 27 9 *`、`recurring=false` + `maxRuns=1`）即可执行——CronCreate **无 model 参数**，执行走会话当前模型（当时=GLM-5.3-Flash，用户要求「BigModel Idle plan GLM-5.3-Flash」时以会话模型近似满足）；实例=`automation-001c27a3`「dev分支批次2实施」。**20260927 23:02 实跑成功**＝该通道已验证可交付（批次 2 共 7 提交落 dev，含 5/5 绿与 1378 例绿的定向验证；跑不完全量属预期，prompt 预写「按优先序交付+收尾盘点升版登记剩余清单」）；CronUpdate 可在触发前修订 prompt/title（实例=补权威范围声明+F20~F23+行号重锚提醒）。

## 卡巴斯基排除项 GUI 代操作（computer-use，2026-09-27 全程成功）

- **安装形态**：Kaspersky 21.26 免费版，`C:\Program Files (x86)\Kaspersky Lab\Kaspersky 21.26\avpui.exe`；Defender 实时保护未运行（服务未启），SecurityCenter2 注册 AV＝Kaspersky+Defender。启动=`avpui.exe` 后台跑。
- **路径**：主界面左下角齿轮 → 安全设置 → 「排除项和检测到对象时的操作」→ 管理排除项 → 添加。a11y 树可用但 WPF 自绘按钮点击常无效果（**对已聚焦元素发 Enter 更可靠**）；右上角 X 只能坐标点（a11y 点不到）。
- **WPF setValue 绑定不提交**：对文本框 `setValue` 后「添加」按钮仍 disabled——**补敲一个字符+退格**（typeText("x") + BackSpace）触发绑定提交，按钮即激活。
- **窗口前台锁**：系统无前台应用时（active_pids 空）click/pressKey 报 `frontmost_pid_mismatch` / "could not be atomically raised"——a11y 读取不受影响，但动作发不进去；**让用户用鼠标点一下目标窗口**即解锁。
- **实加 4 条排除项**（全部「已启用·所有保护组件」）：`F:\code\Java\Gitee\SongRenShuo\`（全部 worktree 父目录）、`C:\Users\USER\.jdks\`（Gradle toolchain JDK）、`F:\gradle-home`（Gradle 缓存 40GB）、`D:\HuanJing\Java\`（本机 JDK8）。
- **验证读数（诚实版）**：唯一干净轮（warm）**1m48s vs T-TestPerf7 基线 2m31s＝-28%**，落在扫描税 10~30% 假说区间；冷跑（--rerun-tasks）与并发轮读数不可比。

## Agent 工具派发被平台拦「unusual activity」（20261012 实测）

- 竞品二十六轮会话连续 4 次 Agent 派发全被拦（含最小探针提示词「跑 git log 并返回输出」同样被拦＝**账户级限制非提示词问题**）；k2j 轮「三代理齐发撞 unusual activity 改错峰」是并发形态，本轮证明**串行单个派发也会整窗被拦**。
- 替代方案＝**主控直跑**：长命令（Marketplace 抓取 143 请求 2.5 分钟）用 Bash `run_in_background` 后台化，与本地分析并行；子智能体的三路分工改主控顺序执行。本轮读数质量不受影响（149 请求 0 失败）。
- 处置判据：连续 2 次被拦即放弃重试改直跑，勿空耗轮次；子代理恢复可用后（另会话或次日）再恢复并行派工。

相关：[[project-pending-plans]]（闲时批次任务设计与交付状态）、[[parallel-build-resource-rules]]（计时实验单路纪律）、[[pitfall-regression-false-failure-flakes]]（并发轮读数污染）
