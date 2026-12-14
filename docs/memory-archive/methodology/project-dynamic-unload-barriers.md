---
name: project-dynamic-unload-barriers
description: 动态卸载的在役结论与护栏——自定义语言/FileType 属结构性注册不可移除（自定义语言已按方案 A 移除，T-DynUpdate 随 v2026.9.11 交付）；**20261106 实测纠正：database-optional.xml 里 4 个 `<sql.dialect>`（DM/GaussDB/HighGo/Vastbase）仍在役，该 EP 在 243 非动态、253/262/263 才 dynamic → 243 上本插件不可热卸载（更新只能重启），253+ 可**；在役护栏=新增反射入口必登记 PlatformSignatureCrossVersionTest；卸载窗口 write-unsafe 语义；263 删 allowLoadUnloadWithoutRestart（改名≠能力消失）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_c1f1dc68-dd23-45ab-80e5-ea7b222a538b
---

> 2026-09-29 第二十一次精简：2026-08-20 根因分析全档与方案决策记录已归档 `docs/memory-archive/bug-fixes/project-dynamic-unload-barriers.md`（问题已交付闭环），本档只留在役结论。

- **卸载屏障根因（结论）**：`lang.parserDefinition`/`fileType`/自定义 language 属平台**结构性注册**，写入全局注册表后不可运行时移除——已按方案 A 移除自定义语言注册，高亮改内置 SQL（Community 回落纯文本）。免重启热替换主路径=**T-DynUpdate 已交付**（2026-09-11 随 v2026.9.11 发行，详版归档 t-dynupdate-plan）。
- **同根因新实例（20261014，T-DmDialect）——20261106 订正「已收回」这一说法**：经 `com.intellij.sql.dialect` EP 注册**新 DBMS 的 SQL 方言**（达梦 `DmSqlDialect extends SqlLanguageDialectBase`→Language）同款结构性写入；EP 的 dynamic 属性**分平台版本**。**订正：注册并没有收回**——`src/main/resources/META-INF/database-optional.xml` 里现有 **4 条** `<sql.dialect>`（DM / GaussDB / HighGo / Vastbase，20261014 `6199a2a7` 起、20261029 `47e7693f`/`d8582b12` 追加），「回退」只停留在计划里。后果见下条实测。

- **20261106 实测：`sql.dialect` 动态性按平台分档，243 上热替换根本不可能**（用户报「内测更新渠道还是提示重启」，并给对照组「262 能正常热更新」）：
  | 平台 | 声明 | 本插件可热卸载 |
  |---|---|---|
  | 243 IU-2024.3.7.1 | 2 处声明、**0 处 dynamic** | ❌ 只能重启 |
  | 253 IU-253.33514.17 | 1 处 `dynamic="true"` | ✅ |
  | 262 2026.2 最新发行 | 1 处 `dynamic="true"` | ✅（与用户真机一致） |
  | 263 IU-263.7307.200 | 1 处 `dynamic="true"` | ✅ |
  - 取证法：对官方发行 zip 走 **HTTP Range** 只抽 `plugins/DatabaseTools/lib/database-plugin.jar`（1.6GB 整包不落），脚本 `dev-support/probe-platform-ep-dynamism.py`（`--local-home` 读本地解包可直接验 243）。
  - 平台判据：插件扩展非动态 EP 就不可动态卸载；真机日志 `DynamicPlugins - Plugin … is not unload-safe because of extension to non-dynamic EP com.intellij.sql.dialect in optional dependency on com.intellij.database`。渠道本身没问题（本地清单 → 7.5MB 真包 → zip 校验 全通）。
  - 时间线：注册自 2026-10-14 起，2026-09-11 那次「免重启实测通过」在注册**之前** → 能力是后来退化的，不是 beta.2 的 263 探测修复没生效。
  - **不改的理由**：撤 `sql.dialect` 会让四个方言在 Database 侧不进可选清单、预览降级；收益只是让 243 也能热替换，不划算 → 写成已知边界（验收文档 B2-3 + 已知边界、LESSONS L16）。
  - 同批修的两个自有缺陷：①`DynamicInstallSupport` 的 KDoc 曾断言「EP 全部 dynamic、由 `DynamicEpComplianceGuardTest` 守卫」——**该类全仓从未存在**（grep 零命中），假合规只写在注释里；②boolean 族被拒时只写 `platform gave no reason`（平台上一行就点了 EP）。现补：`PlatformEpDynamism` 事实表 + `describeUnloadRefusal` + 真守卫 `DynamicEpComplianceGuardTest`（登记↔描述文件双向一致、非动态 EP 只许落在可选依赖描述文件、每条必须带取证）+ `PlatformEpDynamismTest`；读数 4/0/0/0 + 3/0/0/0，反向两次（登记表置空 → 3+1 红；把一条 `<sql.dialect>` 搬进主 plugin.xml → 红）。
  - **教训=凡注册 Language/方言/文件类型，先查本档**；262 平台 sql.dialect 注册表 35 项（AZURE~VERTICA）无 DM，JetBrains 自己也不为非自家 DBMS 背书结构性注册。
- **验热替换该用哪个沙盒入口（20261106 查清，用户问「怎么起 263 沙盒」）**：构建里**没有 263 开关**——`build.gradle.kts:150` 是 `intellijIdeaUltimate(if (gifRecord) "2026.2.1" else "2024.3.7.1")`，即默认 243、`-PgifRecord=true` 走 262 录制态（带 JCEF/ml-llm 依赖与独立沙盒，不适合验热替换）；263 只出现在 `verifyGate`/`verifyPlugin` 的目标清单里（无 UI）。**热替换必须跑 `runIdeHotSwap`**（自带 `hotswap-local-server.py` 起停 + `-Dmpvs.update.manifest.url` 转发 + 清单文件由脚本按 `build/distributions` 最新 zip 重写），**不能用普通 `runIde`**——它不起清单服务、且 `autoReload=true` 会在热替换解包中途触发并发重载 → 必然假阴性。用户 20261106 定「263 开关（`-PmpvPlatform=263`）先不做」。
- **清单文件归属别混**：`local-manifest-server.py`（shell 型配置 `run-ide-local-manifest.sh` 启动）读 `update/update.json` 且 `/plugin.zip` 是 130 字节假包；`hotswap-local-server.py` 读并**重写** `build/distributions/update.json`、`downloadUrl` 指向真实 zip 文件名。用户手改的那份 hand-made 清单会被 hotswap 脚本启动时覆盖。
- **在役护栏（勿拆）**：**新增反射入口必须同步登记 `PlatformSignatureCrossVersionTest`**（243/253/261/262/263 本机发行版签名核验，反射入口漂移本地即炸；CI 只跑 verifyPlugin 的字节码级检查，看不见反射，所以这条护栏只在本地生效）。
- **「插件未完全卸载」警告**＝无泄漏纯 GC 时机，`Registry ide.plugins.unload.timeout` 默认 5000ms 超时即弹，调 30000 缓解，功能无影响（hprof 归因定案）。
- **卸载窗口 write-unsafe 语义**（2026-09-22 报障分析，未改码）：自更新路径 `invokeAndWait(..., ModalityState.any())` 派发的活动恒 write-unsafe——**write-safe 资格是「进入模态那一刻 myWritingAllowed 的快照」，不是模态自身属性**，故卸载窗口内平台自己的 commit/save 与我方落盘都会记 `Write-unsafe context!`。完整根因链见归档 [[pitfall-unload-modality-write-unsafe]]。

- **同根因新实例（2026-11-06，263 入口改名）**：IDEA 2026.3 删除 `DynamicPlugins.allowLoadUnloadWithoutRestart`，改为 `validateCanUnloadWithoutRestart`(`String?`)/`checkCanUnloadWithoutRestart`(`boolean`)；`DynamicInstallSupport` 的「五入口全有」探测因此整体降级重启脚本，用户看到「更新完成，重启生效」。注意 243 的同名 `checkCanUnloadWithoutRestart` 返回 **String**（语义=不可卸载的原因），262/263 返回 boolean——按名字绑会错语义，必须连返回类型判。**已实施（2026-11-06，master）**：`resolveUnloadGate` 按「旧入口优先 → validate → check」绑族并连返回类型判；老版本行为零变化（253/262/243 仍走 legacy）。机制与三版对照见 [[pitfall-platform-api-rename-vs-capability-probe]]；计划 `docs/开发计划/20261106-1004-T-DynUpdate263-…-开发计划.md`（已实施，真机 263 热替换与发版待用户），`2026.11.6-beta.1` 已由用户撤回、`update.json` 回到 `2026.11.4-beta.2`。

相关：[[project-test-conventions]]（签名护栏测试族）、[[reference-platform-artifact-keymap-lookup]]（平台制品取证法）、[[pitfall-platform-api-rename-vs-capability-probe]]。
