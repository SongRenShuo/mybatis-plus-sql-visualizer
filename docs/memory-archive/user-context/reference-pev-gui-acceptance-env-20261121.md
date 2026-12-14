---
name: reference-pev-gui-acceptance-env-20261121
description: runIde 沙盒 GUI 验收的环境链坑与解法——262 三坑（Trust 对话框合成输入全死⇒写
  trusted-paths.xml、中文 IME 吃拉丁键⇒剪贴板、ZCode 抢前台⇒Alt 按放+SetForegroundWindow）
  与 243 两坑（1.5x DPI 令鼠标落点偏 1/3⇒SetProcessDpiAwareness(2)、SendInput UNICODE
  对 IDE 输入框无效⇒keybd_event VK 码）；窗口检测与暖容器解析口径；**20261129 补：
  沙盒 JDBC 驱动两件套（jdbc-drivers/ + databaseDrivers.xml 缺一即 runners=0）、
  robot DOM 顺序会漂必须按屏幕坐标+特征宽度定位、pyautogui 触发不了 IDE tooltip、
  WM_CLOSE 会卡 Confirm Exit 模态、demo 语料列名错配（mpj_demo 5 列 vs mp_demo 12 列）**；
  **20261130 补预览浮窗六坑（bc_common.ide() 在 .intellijPlatform 布局失效、面板 × 位置随宽度漂移、
  鼠标合成点击对浮窗按钮无效须用 robot.click_component、Ctrl+G 对话框须单独切 IME、
  Ctrl+F 会命中 KDoc 注释、Alt+Shift+Q 要求光标在链 token 上且 Esc 关不掉浮窗）**
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_89603c38-9aa2-446d-aabe-f19632e9bc75
---

2026-11-21 PEV 六件 262 沙盒（IU-2026.2.1）GUI 验收的环境链实测，五轮重启踩平三坑。启动配方 `.local/start-pev262.ps1`（工作树 cwd + register + idea.key/licenseAgent/jdbc-drivers 预置 + `runIde -PgifRecord=true -PgifRobotServer=true --args=<demo 绝对路径>`）。

**坑①Trust 对话框合成输入全死**：全屏 Trust 弹窗上鼠标点击（裸点/move+down+up 两套坐标）、Enter（default button）全部无效——即使 IDE 已 TOPMOST 且前台在手。**唯一解＝釜底抽薪**：杀 IDE → 写沙盒 `config/options/trusted-paths.xml`（格式：`<application><component name="Trusted.Paths"><option name="TRUSTED_PROJECT_PATHS"><map><entry key="路径" value="true"/>…`）→ 重启，Trust 不再弹。每轮强杀 IDE 后信任态不落盘，对话框会重现。

**坑②中文 IME 吃凭据拉丁键**：凭据框里 `pyautogui.typewrite('pev')` 实际输入「捯」——中文 IME 把合成拉丁键吃进拼音候选。**解＝一律剪贴板粘贴**（PowerShell `Set-Clipboard` + ctrl-v），字段导航用 Tab（点击竞态会拼串）。

**坑③前台争夺战**：ZCode 桌面应用自身是置顶窗且每次回复都抢回前台。**正解＝主会话（非提权）直接 `keybd_event(Alt 按放) + SetForegroundWindow(IDEhwnd)`**——runIde 沙盒 IDE 实际是**非提权**进程（gradle 子进程），非提权操作无 UIPI 阻碍；提权 python 场景对它 SetWindowPos 反而返回 0。每步点击前重新前置（ZCode 会在步骤间隙抢回），粘贴后**截图验证内容真落了**（回执不算）。

**窗口检测三坑**：①EnumWindows 提权/非提权都可能漏检 IDE——窗口标题为空（SunAwt* 类）；②`Get-Process java` 的 MainWindowHandle 拿得到但标题空，且可能是 SharedOwnerFrame（owner 框）不是真主窗——真主窗类名 Trust 阶段=`SunAwtDialog`（全屏 DialogWrapper）、Trust 消掉后=`SunAwtFrame`；③最小化窗口 rect=(-32000,…) 被尺寸过滤剔除——先 `ShowWindow(9)` restore 再 maximize；④任务栏图标可能是死进程残留。

**暖容器解析**：`-PgifRecord=true` 的沙盒被 build.gradle.kts 钉在**共享暖容器** `.worktrees/sql-visualizer-recording/sandbox-live/MPSV-GifFresh/…/IU-2026.2.1/`（不是当前工作树 build/MPSV-GifFresh）——在役 jar 核验（javap）、idea.key、jdbc-drivers、trusted-paths.xml 都要落到这个真实沙盒。8580 判活时必须验进程命令行归属（`-Didea.plugins.path=` 指向哪）。新工作树首次 runIde 被 `build.gradle.kts:203` 硬守卫拦——先跑 `python record/bootstrap-robot-server.py`。IDE 驱动缺失时「Download Driver Files」IDE 自带下载路可用（网络通），但重启后可能要重下。demo 工程 `.idea/dataSources.xml` 可预种三数据源条目（IDE 回写只在自身编辑时发生，手改文件重启后生效）。

关联 [[project-pev-impl-gui-acceptance-20261121]]、[[reference-pev-test-db-instances-20261121]]、[[pitfall-sandbox-ide-jvm-lock-and-launcher-shell]]。

## 243 常规态沙盒两坑（2026-11-27 T-PerfSweep34 实测，IU-2024.3.7.1）

**坑④1.5x DPI 让鼠标落点偏三分之一**：`mss` 截图给的是**物理像素**（1920×1080），但朴素 `mouse_event` 按**逻辑坐标**落点，实测点 (1410,704) 落在 (≈940,470)——正好差 1/1.5。表现是「点击生效了但点在别处」（当年据此误判成 UIPI 拦截、以为沙盒提权，白排查一轮：`Get-Process` 句柄可访问即证明非提权）。**解＝进程启动时先 `ctypes.windll.shcore.SetProcessDpiAwareness(2)`**，之后 `GetCursorPos`/`SetCursorPos`/`mouse_event` 全部按物理像素自洽。校验法：`SetCursorPos(x,y)` 后 `GetCursorPos` 读回是否同值。

**坑⑤IDE 输入框拒收 SendInput 的 UNICODE 路径**：`KEYEVENTF_UNICODE` 拼的 `SendInput` 在 Find Action / Go to File / 文件路径框里**一个字符都进不去**（光标在闪但文本为空），而 `keybd_event` 发 **VK 码**始终有效——包括弹出的普通对话框。VK 码映射：字母用大写 ASCII 值（`ord(ch.upper())`）配 SHIFT 表达大小写，`:`=`VK_OEM_1(0xBA)+Shift`，`\`=`VK_OEM_5(0xDC)`，`.`=`VK_OEM_PERIOD(0xBE)`，`-`/`_`=`VK_OEM_MINUS(0xBD)`。

**但输入文本的首选通道是剪贴板粘贴，不是 VK 码**：`record/ac.py:210` 已定「剪贴板粘贴——一切文本输入的默认通道（本机中文 IME 会吃 typewrite）」。VK 码只适合纯 ASCII 且无 IME 干扰的场景；中文/长文本/含特殊符号一律 `Set-Clipboard` + `ctrl-v`。

**动手前先看 `record/` 有没有现成的**：2026-11-27 我在 `build/` 下新写了 `perf11_input.py`/`perf11_open.py` 两个胶水（DPI 感知 + VK 输入 + Ctrl+Shift+N 开文件），事后发现 `record/bc_common.py` 早就有 `open_file`/`caret`/`trigger_preview`/`front`/`shot`，而且比我的健壮得多（弹窗像素护栏「绝不盲敲」、IME 吞键兜底、编辑区指纹收口），DPI 那条坑也早由 `ac.py:8` 的 `SetProcessDpiAwareness(2)` 钉死。**教训：沙盒验收类脚本一律先 grep `record/`**，重复造轮子既浪费时间又会引入次优实现（硬编码窗口句柄、盲敲、无指纹验证）。

**不要在 bash 内联 python 里写带反引号的文本**：本轮两次翻车——反引号被 bash 命令替换吃掉内容（写进文档的记录全空），`$(...)` 被展开成本地路径（`mss` 变成 `...\monitor-1.png`，还在仓库根落了个 278K 垃圾文件）。要写含反引号/`$()` 的文档段落，用 Write 工具落一个 `.py` 脚本再 `python -I` 执行（脚本内用 raw string）。

**新工作树首次起沙盒**：真身沙盒路径是 `.intellijPlatform/sandbox/<插件名>/<IU-版本>/{config,log,plugins}`，**不是** `build/idea-sandbox`（那里自建 config 不会被读）。`idea.key` 必须在 IDE **启动前**放进 `config/`——启动后补的不生效（本轮实测：先起后补，界面仍弹 Manage Licenses「no valid licenses」+ JBA connect timed out）。日志判据全在 `<真身>/log/idea.log`。

## 沙盒 JDBC 驱动两件套（2026-11-29 D273 验收实测，runners=0 的真根因）

**症状**：Database 工具窗能列出全部数据源、也能展开，但插件侧恒 `[M36] runners=0` / `runners empty (registered=7)` → 所有依赖「已绑定数据源」的链路（结构化 EXPLAIN、换源、执行）全部落到「没有与该 SQL 方言匹配的已配置数据源」红条。**这不是插件缺陷**，`DataSourceSelector.kt:1698` 的既有 KDoc 已把该形态归因为「未连过/驱动未就绪」。

**必须两样都拷，缺一样就还是 0**：

```bash
# ① 驱动 jar 目录（从日常 IDE 整拷，免下载）
cp -r "$APPDATA/JetBrains/IntelliJIdea2026.3/jdbc-drivers/MySQL ConnectorJ" "$SB/config/jdbc-drivers/"
# ② 驱动登记文件（关键且极易漏）——缺它时 Properties 页底部显示
#    「No driver files configured. Switch to 9.7.0」，且 Runner 恒 0
cp "$APPDATA/JetBrains/IntelliJIdea2026.3/options/databaseDrivers.xml" "$SB/config/options/"
```

②的机理：新建沙盒的 `databaseDrivers.xml` 只有一个空壳 `<component name="LocalDatabaseDriverManager" version="201" />`，**没有 `<driver id="mysql.8"><artifact .../></driver>` 这类登记**——jar 在磁盘上也不代表 IDE 知道该用哪个版本。修完后 `runners=0` → `runners=5 expanded to 6`（日志原文），数据源行 tooltip 出现 `Deactivate Ctrl+F2`（＝激活态），右侧元数据面板显示 `Dialect: MySQL` / `Driver: mysql-connector-j-9.7.0`。

**还要补一次密码**：驱动就位后结构化通道连接会报 `[28000][1045] Access denied for user 'root'@'localhost' (using password: NO)`——沙盒数据源没存密码。走 Properties → `Change Credentials` → `Save=Forever` 填一次。本机 MySQL 是 **root/root**（用沙盒自带的 mysql-connector jar 写个 5 行 Java 试连即可确认，比反复猜 GUI 快）。

**注意 tooltip 会撒谎**：数据源行 hover 提示「Database driver files not found, open Properties to download」在驱动已就位后仍可能出现（陈旧提示），判据要看右侧元数据面板与 `runners=` 日志，不看 tooltip。

## robot-server 定位：DOM 顺序不可信，按屏幕坐标+宽度定位（2026-11-29 同一轮两次误点实测）

`find_components` 返回的 `x` 是**相对父组件**的坐标，且 **DOM 顺序会随面板状态漂移**——本轮多出一个按钮插到 `DOM[1]`，原本按索引算好的「第 6 个＝查看计划树」直接变成「执行计划」，两次都点错，靠日志 `executeAfterPrepare=true/false` 才分辨出来（直送链 vs 只绑定链）。

**稳固判据＝屏幕坐标 + 特征宽度**，不用 DOM 索引：

```python
# 先用 component_screen_center 把每个候选的屏幕中心算出来，再按 (screen_x, 宽度) 筛
btns = [b for b in candidates if abs(b.y - 322) <= 6]   # 按钮行 y 固定
wide = [b for b in sorted(btns) if b.width == 89]        # 5 个汉字 = 89px，天然可辨
target = wide[1]                                        # 第二个宽 89 的才是目标
```

配套事实：**面板宽度会变**（切方言/内嵌控制台会让 rect 从 1505 缩到 1344、1441），所以每次动作前都要重测一遍按钮行，不能缓存上一轮的坐标。

**pyautogui 无法触发 IDE tooltip**：`moveTo` 走 `SetCursorPos`，不产生 AWT hover 事件，IntelliJ 的 tooltip 完全不渲染（试过「先移远再移入 + 等 4s」仍无）。tooltip 类断言只能登记为「探针限制」，用 bundle key 已落盘 + `BundlePlaceholderArityTest` 守卫当替代证据。

**重启沙盒时 `WM_CLOSE` 会弹模态 `Confirm Exit`**（标题即 `Confirm Exit`，按钮 Exit/Cancel）——只发 WM_CLOSE 不点 Exit 会一直挂着，看起来像「构建卡住」。正路：枚举到该窗口后点 Exit（约 988,570），或先勾 `Don't ask again`。

## 预览浮窗的六个操作陷阱（2026-11-30 D309~D311 验收实测，243 沙盒）

这一轮三件用掉大量轮次，全卡在操作层而不是产品层，逐条记下来：

**① `bc_common.ide()` 在 `.intellijPlatform/sandbox/` 布局下直接抛异常**（它写死找 `dev/build/*/config/.lock`）。
用 `.local/start-smoke1130-ui243.ps1` 这种默认沙盒启动时，得自己写 EnumWindows 定位（标题含
`mybatis-plus-sql-visualizer-demo`，取面积最大者），不要试图改公共脚本。

**② 预览面板的 × 按钮位置随面板宽度漂移**：窄面板在 `(958,264)`、宽面板（带预设行时）在 `(1035,255)`。
点错的后果不是「没关掉」这么简单——面板还开着，后续每一次点坐标都落在**面板上**而不是编辑器，
表现为「点了编辑器却没换行号/没换焦点」。判据：每次点完看状态栏行号有没有变。

**③ 鼠标合成点击对预览浮窗里的按钮无效，robot 的 `click_component` 有效**。
`pyautogui.click` 点「复制错误信息」连点两次剪贴板仍是哨兵；改
`robot.click_component("(//div[@class='JButton'])[1]")` 一次命中。
robot 算出的中心 `(1262,322)` 与截图目测 `(1193,291)` 差 ~70px（含窗口装饰），**但落点是对的**——
不要用目测坐标去「修正」robot 的读数。

**④ `Ctrl+G`（Go to Line:Column）是独立前台窗口，IME 切换必须发给它**：
`force_en_us(hwnd)` 传 IDE 主窗 hwnd 时无效，对话框预填的 `242:37` 全选状态下 `typewrite("44")`
被中文 IME 吃掉、内容不变、两次 Enter 后行号纹丝不动。正解＝打开对话框后再调一次
`nav.force_en_us()`（无参，内部走 `GetForegroundWindow`），然后 `ctrl+a` + typewrite。
判据只看状态栏 `行:列` 变化，不看「按过回车」。

**⑤ `Ctrl+F` 的查找串若在 KDoc 注释里也出现，会命中注释而不是代码**：
`goto_text(".selectAll(AddressDO.class)")` 命中了 KDoc 第 217 行的
「关联表 selectAll(AddressDO.class) 同时存在时」，光标落在注释里，插件产出的预览形态与真实方法体不同
（本轮据此误判出一个「列重复」缺陷，见 [[project-preview-warn-action-parity-20261130]]）。
**定位串必须取方法体独有文本**，如 `.leftJoin(AddressDO.class, AddressDO::getUserId` 或方法名本身。

**⑥ 「更多」菜单与 Esc**：`Alt+Shift+Q` 在光标落于**方法签名行**（如 `public List<...> foo() {`）时
不触发，必须落在链的 token 上；`Esc` 关不掉预览浮窗（要点 × 或底部的「取消」）；
菜单弹出后**点击菜单项无效**（同二条），改用键盘「初始选中第 1 项 → `Down×(n−1)` → `Enter`」，
按一次 `Down` 就能从截图上看到高亮跳到第 2 项，可作导航可用的判据。

## demo 语料与本地库表的列名错配（2026-11-29 实测，会让 EXPLAIN 必失败）

`mybatis-plus-demo` 的 `UserMapper.xml` 的 `BaseResultMap` 要 12 列（`username/password/email/status/create_time/...`），但：

| 库 | `user` 表实际列 | 能否跑通 mapper SQL |
|---|---|---|
| `mp_demo` | id, username, password, age, email, role_id, dept_id, status, remark, create_time, update_time, deleted, version | ✅ 匹配 |
| `mpj_demo` | id, name, age, sex, head_img（**5 列**） | ❌ 必报 `42S22 Unknown column` |

验收时若插件 last-used/模块学习把源绑到 `mpj_demo`，点「查看计划树」必然 `Unknown column 'status'/'email'` 并 fail-open 回退——**这是语料问题不是缺陷**，换 `mp_demo` 或换只查 5 列的 mapper 才能拿到成功态。用 DBX 的 `dbx_describe_table` 一秒确认列名，比试错快。
