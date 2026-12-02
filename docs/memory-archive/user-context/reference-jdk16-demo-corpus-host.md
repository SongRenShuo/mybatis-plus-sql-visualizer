---
name: reference-jdk16-demo-corpus-host
description: jdk16-demo
  语料宿主（JDK1.6+Boot1.5.22+Tomcat7+Connector/J5.1.49）的构建/运行配方与 IDE 编译限制——验证 JDK6
  跳过态的装置
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_86436c85-7dc4-4294-b1ee-bd34d6d893c6
---

demo 仓 `mybatis-plus-sql-visualizer-demo/jdk16-demo`（主类 `cn.song.jdk16demo.Jdk16DemoApplication`）是为 JDK 1.6 造的语料宿主：Boot 1.5.22 + 内嵌 Tomcat **7.0.x**（官方 howto §73.16 的 Java 6 附加配置 + 单独补 tomcat-juli）+ Connector/J **5.1.49**（8.x 要 Java 8 跑不了 6）。宿主栈字节码实测全在 JDK 6 上限内：Boot 1.5.22 / Spring 4.3.25 / Tomcat 7.0.109 全 major **50**、Connector/J 5.1.49 = **49**——真 6 能加载。

**坑一：IDE 编译链不吃 JDK 6 javac**。现代 IDE（2020.1+/2026.2）构建系统只支持 JDK 7+ 的 javac，模块 SDK 一指到 1.6，Make 直接报「无法启动 javac 进程：它被配置为使用 JDK 6，但 IDE 仅支持使用 JDK 7 和更高版本进行编译」。正确配方三条链分开：① 模块 SDK 回 1.8 + Language level=1.6 + **Target bytecode version=1.6**（不设则 javac 8 默认 `-target 8` 出 major 52，真 6 上连自己的主类都加载不了；javac 17 已删 `-target 6`，模块 SDK 也不能是 17）；② 运行配置 JRE 显式选 `D:/HuanJing/Java/jdk1.6.0_119`；③ 备选 = `mvn package`（toolchain 真 JDK 6 javac）+ 命令行跑。

**坑二：Target bytecode version 的 UI 位置（新版已挪走）**——2026.2/2024.3 新版 UI 的「模块 → 依赖」页签**已经没有这个下拉**（20261121 用户在页签里找不到）；现入口＝设置 → 构建/执行/部署 → 编译器 → **Java 编译器 → 「逐模块字节码版本」表**，给对应模块行填 1.6。Maven 重导入会把语言级别与目标字节码按 pom `java.version=1.6` 的映射自动带回 1.6，不怕丢。

**坑三：运行配置不带 JRE**——Spring Boot 类型的运行配置未选 JRE 时落**项目 SDK**（demo `.idea/misc.xml` project-jdk-name=1.8）；pom 的 `java.version=1.6` 只管 Maven toolchain 编译、不管 IDE 运行 JVM。判「实际跑在哪个 JVM」用插件侧证据：agent 挂上了（会话/事件）⇒ 目标 ≥8；被跳过 ⇒ 真老。JRE 字段的 UI 位置：编辑运行配置 → **「修改选项 / Modify options」→ Java 组勾「JRE」** 才出现下拉。

**坑四：IDE 启动进程最低 1.7（编译、启动两条独立硬限制）**——模块 SDK 指到 1.6 编译被拒（坑一）之外，运行配置 JRE 选 1.6 也会被启动器直接拒绝：「IDE 不支持使用 Java 6 启动 Java 进程，支持的最低版本为 1.7」。⇒ **JDK 6 无法从 IDE 启动**，IDE 可验的最老形态 = JDK 7（major 51，与 6 走 [[project-oldjvm-premain-guard-20261120]] 闸门的同一分支、文案一字不差）。**JDK 7 已装**：`D:\HuanJing\Java\jdk1.7.0_352`（Zulu 7.56.0.11 / 7.0.352，sha256 `a0255d1e…59085`），有 `release` 文件且 rt.jar major 51——闸门两判据都命中 51。

**坑五：三件套错位的编译错（20261121 用户实踩）**——语言级别被带到 7 + 目标字节码仍是 1.6 时，javac 报「源发行版 7 需要目标发行版 1.7」+「编译失败：内部 java 编译器错误」，且日志行「javac 7 用于编译 java 源」会顺带暴露模块 SDK 也被指到了 1.7。对齐口径＝**SDK 1.8 / 语言级别 6 / 目标字节码 1.6** 三件一起核（javac 7 编 `-source 6 -target 6` 也合法，但 1.8 少变量）；最省事的兜底＝Maven 重导入，pom `java.version=1.6` 会把级别与目标一起带回 1.6。另：`SELECT @@session.` 在截图里像有空格/下划线断开，是面板渲染伪影，raw SQL 是 `@@session.` 连写。

用途：验 [[project-oldjvm-premain-guard-20261120]] 的「目标 JDK 低于 8 已跳过注入」提示与状态行（运行配置 JRE 选 1.7 即可）；同宿主还暴露了 [[project-agent-driver-init-statement-noise-20261121]]（Connector/J 5.1 连接初始化语句噪音）。

**测试所用 IDE 与日志入口（20261121 排障实测）**：demo 工程的插件测试跑在**真机 IDE 2024.3**（不是 gradle 沙盒）——日志在 `C:/Users/USER/AppData/Local/JetBrains/IntelliJIdea2024.3/log/idea.log`，插件行锚 `#cn.song.mybatisplus.visualizer.*`（grep 中文关键词「注入/挂载/premain」即可定位每轮运行的决策）；243 沙盒（`.intellijPlatform/sandbox/…/IU-2024.3.7.1/log/idea.log`）同时在役但那次测试用的是真机。2026.3 真机（IntelliJIdea2026.3）的日志里**没有**该插件的运行期行——别在那份里白搜。

**JDK 7 复现读数（20261121 补）**：旧入口 jar（manifest 指回 AgentMain，复刻修复前形态）在 jdk1.7.0_352 上 `-javaagent` → 与用户截图逐字一致的原故障（`Unsupported major.minor version 52.0` + `FATAL ERROR in native method: processing of -javaagent failed` + EXIT=1）；修复后 jar → `[SqlVisAgent] skipped: jvm=1.7.0_352 (class version 51.0)…` + EXIT=0。两 jar 存 `%TEMP%\mpsv-jdk7-repro\`（agent-old-entry.jar / agent-fixed.jar），演示随时可跑。
