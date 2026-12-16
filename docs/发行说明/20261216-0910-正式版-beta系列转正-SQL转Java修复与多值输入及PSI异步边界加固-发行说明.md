# v2026.12.16 发行说明（beta 系列转正 · SQL 转 Java 修复 · 多值输入 · PSI 异步边界加固）

- 版本：`2026.12.16`（正式版，Marketplace 与 Gitee 双通道；版本号取发布当日，三段纯数字、无前导零）
- 发布日期：2026-12-16
- 提交范围：上一正式版 `2026.12.12` 之后到本版发行提交的全部用户可见增量，即内测 `2026.12.15-beta.1`（SQL 转 Java 一批修复与多值输入）、`beta.2`（内测更新不再把插件卸掉）、`beta.3`（FR-0061 四条 PSI 异步边界加固）三轮按能力面合并转正；三段内测段由本正式版取代，内测发行版保留共存。beta.3 之后到本版发行提交的提交（preview.changeNotes 生成脚本、发行读数回填等）用户不可见、零 `src/main`/`src/test` 改动。
- 兼容 IDE：2024.3（243）/ 2025.3（253）/ 2026.2（262）/ 2026.3（263）

> 从 `2026.12.12` 升级装的就是下面 16 条。逐条细目与任务号 / 提交号对账见 `CHANGELOG.md` 的 `[2026.12.16]` 段；beta.1 / beta.2 / beta.3 的原始留档见 `docs/发行说明/` 对应三篇内测说明。

## 这一版有什么

### 新功能

1. 日志与历史右键新增按显示模式复制 SQL, 单行 关键字换行 格式化三档, 原复制 SQL 与 Ctrl+C 仍恒纯 SQL
2. 集合字面量展开成 IN 列表, 值框列表图标打开多值对话框并回显已识别项数, 图标只挂 IN 参数与 foreach iterate 值框
3. MCP 的 explain 与 mapper_check 成功响应新增 checksExecuted checksSkipped 两字段, LightEdit 单文件启动也注册 sqlv_ 工具

### 修复

4. SQL 转 Java 星号投影保住副表列与表达式列, DISTINCT 不再被吞, 括号表达式列原样投影, 主表别名剥除, serialVersionUID 剔留注释, MPJ 回落用字符串列名
5. SQL 转 Java 的 JOIN 主表列写在 ON 前也能 lambda join, 双引号列名不再被当别名, HAVING 的 OR NOT 与分组保留
6. 实体识别改用已解析的 QueryWrapper 类型参数, 实体选择弹窗打开即显示预选实体, 裸 QueryWrapper 与带泛型构造都出真 SQL
7. HQL 逗号内连接 FROM A a B b 的副表不再漏映射, 表名列名与 SELECT b 展开照常
8. 日志来源与跳转同源, 无源码 JAR 帧标不可跳转, 前缀过滤退回的帧标已按前缀过滤, 设置页前缀标签不再截断
9. 条件 Map 与 JPA Map 查询还原完整 WHERE, putAll 与局部变量逐条 put 都认, 通用基类 Map 可解析, 写预览补降级提示, gutter 不再误出死图标
10. 悬赏修复, 参数导入不再丢嵌套值后的同级参数, 日志还原空字符串不再吞后一个, JPA 派生查询多列排序拆对
11. 内测更新不再把插件卸掉, 卸载前先预检新版能否装载, 不可装载直接走重启生效, 不再出现插件运行期消失
12. 崩溃上报找不到业务帧时附一段平台帧摘要并打标记, 不再只给一条空栈, 异步预览锚点失效即取消不拿失效 PSI 出 SQL
13. iBatis gutter 弹框前后与 SQL 转 Java 实体选择回填前都复核 PSI 有效性, 死锚点不再抛异常, 正常候选预览与生成代码逐字不变

### 优化

14. 7 个对话框的 OK Cancel 按钮文案跟随插件语言, 此前沿用平台默认文案在中文插件下显示英文, 现按 bundle 覆盖并加守卫
15. 预览长 SQL 按视口软折行, 长行在面板宽度内折行显示不再横向滚动, SQL 文本与复制产物逐字不变
16. 检查更新不再每次都问市场, Gitee 清单已可用就短路, 超时收紧并加 4s 总预算, 探测先取小页再兜底

## 验证读数

- **分片读数沿用（RC-P1c）**：`git diff --stat 15585e422(beta.3 tag)..HEAD -- src/main src/test` 输出为空，beta.3 之后仅工具脚本与文档改动；静态测试 / 分片读数沿用 beta 轮同代码状态结论，本轮不重跑全量分片，**产物门本轮重跑**（`build-plugin.yml mode=release`，marketplace 243/253/263 全跑，不带 `notes` 与 `marketplace_lite`）。
- **beta 轮主证据**：beta.3 FR-0061 四条 PSI 异步边界加固三链真机 PASS（Wrapper→SQL 预览、iBatis gutter 单候选与多候选弹框、SQL→Java 实体选择到代码生成）加 87 例定向 0 失败、四条反向恰红；gate run `49524121329`、master 推送回归门 `push-test` run `49530039114` 全绿，产物门 run `49561043450` conclusion=success（详见 `docs/验收文档/20261215-2005-T-AsyncPsiInvalid-FR0061四条PSI加固-真机与CI验收文档.md`）。beta.2 产物门 run `49504972504`、beta.1 产物门 run `49472650209`，两轮均 conclusion=success。
- **tag 前源码判据（本轮实跑）**：`check-change-notes.py --version 2026.12.16` C1~C9 全 PASS（首个 `<h2>`=本版、评分句全文 1 次、本版块 17 条 `<li>` 含评分句、全角零命中、preview 逐字一致 16 条、version/downloadUrl 指向本版）；`--self-test` 正对照 PASS + 9/9 反向恰红；`check-changelog-entry-length.py --strict` 98 条 / 超限 0（最长 120 字）；`check-lesson-changelog-taskid.py --base 2026.12.12` 区间 264 笔 / 33 个任务编号 / 缺账 0；`check-lesson-changelog-mergedrop.py` 历史条目 67 条，丢 0；`check-lesson-changelog-unwritten.py --base 2026.12.12` 触及 `src/main` 62 笔、未引用 6 笔已逐条过目（D338 为其中用户可感的一条，已按 L121 补进本版优化条目；余下为过时注释、文档订正与被后续方案取代的入口提交）。
- **产物门本轮读数**：CI run id 与 conclusion 待回填 `docs/变更记录.md`（不编造未产生的读数）。

## 已知边界

- **FR-0061 原崩溃未复现**：上报无栈帧、无附件、无操作步骤、非本机、全站孤例。本版验的是「能产生该类崩溃的代码结构 + 正常路径不误伤」，不声称修好了那条具体上报；关单需等带栈帧的新上报或用户复现步骤。
- **死 PSI 路径由注入单测覆盖**：真机无法稳定构造失效 PSI；多候选分支的正常路径已真机闭环，失效分支保留注入单测。T1（崩溃上报描述）按单测收口，非真机。
- **沙盒与目标版本**：真机沙盒为 IU-2024.3.7.1（243），上报来自 2026.3.1（263）；263 的 API 兼容性由 CI `verify(263)` 与 `marketplace(263)` 覆盖，243 真机不等于 263 真机。
- **检查更新短路只对 Available**：Gitee 清单已给出更高版本时不再探测市场；`UpToDate` 仍探测市场，保住「正式版已发、清单落后、市场更高」的兜底，不是所有情况都不再联网。
- **Marketplace 待用户网页上传**（首次必须手工）：上传后更新端点在审核期内仍显示 `2026.12.12` 属正常，回读三档后才能在报告里写「已上架」。
- **`update/update.json` 由用户本人维护**：本会话不动；`update/preview.update.json` 已指向 `2026.12.16`，待用户独立单文件提交 preview → update。`update/plugins.xml` 为内测清单，保持指向 `2026.12.15-beta.3`，与未变的 `update.json` 同版同址。

## 兼容性

- since-build 243；243 / 253 / 262 / 263 四个目标由本轮 CI 的 `verify` 与 `marketplace` 两族逐目标判定（不以 `buildPlugin` 成功代替兼容结论）。
- 无新增能力类别，`plugin.xml` 描述与市场页功能矩阵不动；插件 ID 与界面品牌文案不变。

## 安装

- Marketplace：插件页搜索 SQL Visualizer，待正式包过审后更新。
- Gitee 发行版：下载 `mybatis-plus-sql-visualizer-2026.12.16.zip`，IDE → Settings → Plugins → ⚙ → Install Plugin from Disk。
- 自更新通道：待用户把 `update/update.json` 由 preview 推进到本版后，装了 beta 系列的用户会收到 `2026.12.16` 正式版更新；Marketplace 装的用户走平台通道。

## 文档

- 版本口径与发行流程：`docs/发行说明/版本号规范-说明文档.md`、`docs/发行说明/T-ReleaseChecklist-发行检查清单.md`、`.agents/skills/release-workflow/SKILL.md`
- 逐条对账：`CHANGELOG.md` 的 `[2026.12.16]` 段；三轮内测留档见 `docs/发行说明/20261215-{1340,1700,2215}-…-内测说明.md`
- 真机验收：`docs/验收文档/20261215-2005-T-AsyncPsiInvalid-FR0061四条PSI加固-真机与CI验收文档.md`

## 反馈

- 官网需求池 / 交流群二维码见 Marketplace 插件页；GitHub Issues 与 Gitee Issue 均可报告问题。
- 报告崩溃请附 `idea.log` 片段与复现步骤；本版上报在缺业务帧时会附一段平台帧摘要，便于定位。

构建记录：https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs/49691196682
