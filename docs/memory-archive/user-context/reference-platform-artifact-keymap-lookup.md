---
name: reference-platform-artifact-keymap-lookup
description: 平台制品与键位归属的查证入口——本机各 IDE distro/源码 jar 的确切路径、零依赖 Python zip 扫描法（含
  Java 键位 token 归一化），以及键位归属查证的三条方法论结论
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_b5cde80a-ac48-46e7-884d-8f11955f33d5
---

插件键位/平台行为类问题（「这个快捷键被谁占了」「平台这么做是设计还是 bug」）不必跑 IDE，直接扫本机制品即可。2026-09-21 实测路径：

| 制品 | 路径 | 用途 |
|---|---|---|
| 日常 IDE（IU **2026.2.3**，build 262.10968.63） | `C:\Users\USER\AppData\Local\Programs\IntelliJ IDEA` | 真实键位归属、`product-info.json` 取 buildNumber |
| **243 完整 distro**（插件最低支持版，runIde 沙盒平台） | `~/.gradle/caches/9.7.0/transforms/<hash>/transformed/ideaIU-2024.3.7.1-win` | 查「最低支持平台上谁占这个键」——**必须用这份，不能用日常 262 的读数代替** |
| 平台源码 jar（可 grep 实现） | `~/.gradle/caches/modules-2/files-2.1/com.jetbrains.intellij.idea/ideaIU/2024.3.7.1/<hash>/ideaIU-2024.3.7.1-sources.jar`（181 MB，61035 条目） | 读 `KeymapImpl.kt` / `IdeKeyEventDispatcher.kt` / `ActionProcessor.java` 等 |
| 沙盒容器 | 项目 `build/MPSV-*`、`build/*-runide.log`；`~/.intellijPlatform/sandbox/` 下只有 plugins | 真机/沙盒日志取证 |

扫描法（Bash + Python 零依赖，两个坑必须处理）：
1. **Java 键位 token 顺序不固定**——同一修饰组合会出现 `alt shift C` / `shift alt T` / `control shift alt E`，且 `control`=`ctrl`。比较时须 **token 集合归一化**（小写、`control`→`ctrl`、空白折叠、`frozenset(split())`），否则漏报。
2. **`<action>` 开标签自带 `class=` 属性** → `[^>]*id=` 是贪婪的，会吞掉下一个 action 的 id，把归属算错。必须写成 **`[^>]*?id\s*=\s*"([^"]+)"`**（非贪婪 + 允许 `id` 前有空白）。键位表分散在三处：`lib/*.jar!keymaps/$default.xml`、各 bundled 插件 `META-INF/plugin.xml`、以及第三方/收费插件 jar 内的 `META-INF/plugin.xml`（如 Ultimate 的 `intellij.idea.ultimate.customization.jar` 承载 RecentChanges）。

查证键位归属时已确立的三条结论：
- **查「谁占了这个键」必须逐平台版本做**：`Alt+Shift+T` 在 243 由 `tasks.switch` 占用（`plugins/tasks/lib/tasks-core.jar!META-INF/plugin.xml`），在 262 已不再占用（tasks 插件仍在，只是摘了键）；`Alt+Shift+C` 两个版本都是 `RecentChanges`。只看日常 IDE 会漏掉「最低支持版上冲突」。
- **平台对「同键多动作」不做仲裁**：`IdeKeyEventDispatcher.addActionsFromActiveKeymap` 把该键的 actionIds **全部** `addAction` 进候选，`ActionProcessor` 也不做多候选分派；只有 QuickList（宏/快捷列表）配置里才用 `ChooseActionsDialog`。即冲突不报错、执行顺序无保证——插件键位撞平台键位的真实后果是「行为不确定」。
- **`KeymapImpl.addShortcut` 无 `canModify` 守卫**（源码实测：`canModify` 只用于 `deriveKeymap` 的 copy-vs-derive 分支），`doAddShortcut` 只在「与父键位表等价」时把结果置 null（等于不写用户覆盖层），**不会因键位表只读而抛异常**。据此可证伪「改绑失败＝当前 scheme 不可写」这类自述归因。

用法：先按上表定位制品 → 归一化扫描拿到占用者 actionId → 需要机制依据时读源码 jar 对应类。相关：[[reference-real-ide-debug-entry]]（真机侧取数）、[[pitfall-attribute-value-assumed-not-measured]]（平台行为不可臆断）。

**API javap 快速通道（20261005 实测，「生成代码严禁调用不存在 API」的权威核验路径）**：验证平台 API 签名不必装 IDE——modules-2 缓存里的 `idea/ideaIU/<版>/<hash>/ideaIU-<版>-win.zip` 解出 jar 后 `javap -classpath <jar> <FQCN>` 直查。**2024.3.7.1 实测 `lib/app.jar` 不含 `com.intellij.ui.OnePixelSplitter`，它在 `lib/app-client.jar`**——拿不准在哪个 jar 时用 Python zipfile 遍历 zip 内 `lib/*.jar` 嵌套扫 `com/intellij/.../X.class` 条目（发行 zip 是 jar-in-zip，两级打开）；实测 `DefaultActionGroup` 也在 **`lib/app-client.jar`**。同轮核实在案可引用：`OnePixelSplitter(boolean vertical, String proportionKey, float proportion)`（proportionKey 非空即经 PropertiesComponent 自动 load/save 比例）、`JBSplitter.setAndLoadSplitterProportionKey`、`Splitter.setHonorComponentsMinimumSize(boolean)`。

**本机可用的现代 javap（20261024 实测）**：`C:/Users/USER/.jdks/corretto-21.0.12.1/bin/javap.exe`
（同目录还有 jbrsdk_jcef-17 / ms-17 / ms-21 / openjdk-24 可用）。**PATH 默认的 JDK8 javap（D:/HuanJing/Java/jdk1.8.0_181）读不了 v61+ class**——DatabaseTools/新版平台 jar 都在 v61+，反汇编必须用 .jdks 里这份。DatabaseTools 插件 jar 在
`F:/gradle-home/caches/9.7.0/transforms/<hash>/transformed/ideaIU-2024.3.7.1-win/plugins/DatabaseTools/lib/{database-openapi,database-plugin}.jar`，`javap -classpath "<openapi>;<plugin>" <FQCN>` 即可查 Builder/Establisher 面（`$` 内部类注意 shell 引号转义）；Kotlin 构造器默认值看字节码 `iconst_1; putfield`（20261024 实证 `DatabaseConnectionManager$Builder.askPassword` 默认 true）。

**⚠️ javap 两个静默失败形态（20261008 实测）**：①**反编译 jar 内某个 class 必须按包路径建目录再喂 `-cp`**——把 `RecentExecutionsDialog.class` 平铺在临时目录里直接 `javap -cp <目录> <FQCN>` 会**退出 0 但零输出**（看着像「类里没这方法」），必须落到 `<临时目录>/cn/song/.../RecentExecutionsDialog.class`；②**反编译**（`-c`）人类读不懂、但**判「某方法/调用点在不在」它足够可靠**——`javap -p -c` 输出里搜 `menuActions(` / `getChildren` 即可确认，是「产物里到底有没有这行」最快的证据。

**`DefaultActionGroup` 无参 `getChildren` 不存在（20261008 javap 实证，243 app-client.jar）**：公开重载只有 `getChildren(AnActionEvent)`（带 `@ApiStatus.OverrideOnly`，只许覆写不许调用）、`getChildren(AnActionEvent, ActionManager)`、`getChildren(ActionManager)`（后两个 final）。构造器有 `DefaultActionGroup()`、`(AnAction...)`、`(List<? extends AnAction>)` 等。故「想拿子项列表又不想调 override-only API」的唯一解法是**自己把列表做成单一来源**，别绕重载。

**查平台图标名与真实图形（20261019 T-ToolbarIconSemantics 实测）**：不要凭记忆写图标字段名，两步核。①**字段存续**：`AllIcons$General/Actions/Process/RunConfigurations` 等嵌套类的字段表在 243 `lib/app-client.jar` 与 262 `lib/intellij.platform.util.ui.jar`（注意 AllIcons 在 util.ui，SVG 资源在 `intellij.platform.ide.jar`）里都能用零依赖 Python 解析 class 常量池拿到，比对两版交集即「不会在某个目标版本上不存在」。②**真实图形**：从 jar 抽对应 `.svg` 放进 HTML 表（亮 `#F2F3F5`/暗 `#2B2B2B` 两个背景，16px 原图放大 4 倍），`chrome --headless=new --no-sandbox --disable-gpu --user-data-dir=<新目录> --screenshot=... file:///...` 出对照图再肉眼判——**`--user-data-dir` 不能复用，复用会静默不产出 png**。③**字段→资源路径**要读 `<clinit>` 字节码：每个静态字段前压两个 LDC 字符串（expui 路径 + 经典路径），经典路径为 null 表示该版本无经典变体（实测 `Actions.ClearCash` 在 243 就是 null，即 243 上很可能不渲染）。三条会误导人的事实：`AllIcons` 字段在 262 大量改指 expui（`Actions` 173 处），同一个字段跨版本图形会变（`General.ArrowDown` 262=细 chevron/243=实心三角，`General.Settings` 243=扳手/262=齿轮），这是平台预期而非缺陷。

**ideaIC sources jar 直读源码 > javap 反汇编（20261010 T-SearchToggleNativeLook 实证）**：modules-2 缓存里另有**完整 sources jar**——`F:/gradle-home/caches/modules-2/files-2.1/com.jetbrains.intellij.idea/ideaIC/243.28141.41/<hash>/ideaIC-243.28141.41-sources.jar`（注意是 **ideaIC** 组 + 243.28141.41 版本号，与 ideaIU/2024.3.7.1 那份不同源），unzip 单文件即可读平台 Java 源。本轮靠它逐行钉死 `SearchReplaceComponent`/`SearchTextArea`/`ActionButton`/`DefaultActionGroup`/`InjectedLanguageManager` 的真实装配逻辑（此前两轮 javap 反汇编都被字节码表面差异误导出错误挂位结论）。**方法论**：判「平台组件怎么装配/某 API 是否渲染」先找 sources jar 直读，javap -c 只留给无 sources 的场合；Kotlin 写的平台类在 sources jar 中为 `.kt`，Java 迁移过的类为 `.java`（字段名可直接反射用）。

**反编译第三方插件（MyBatisCodeHelper-Pro）查「某个 gutter/行标记图标到底是哪张图」的完整路径（20261022 实测，3.6.7）**：①插件装在各 IDE 配置目录 `C:\Users\USER\AppData\Roaming\JetBrains\IntelliJIdea<ver>\plugins\MyBatisCodeHelper-Pro\lib\`，主包名为 `instrumented-<插件名><build><版本>+<build>.jar`（同目录还有 `.realact.bak` 备份，别拿错）；**多个 IDE 版本各自装一份，版本号可能不同**（本机 2024.1 是 3.5.9、2024.3/2026.2 是 3.6.7），交付前先核版本。②**入口在 `META-INF/plugin.xml`**：搜 `codeInsight.lineMarkerProvider` 拿到实现类（该插件是 `com.ccnode.codegenerator.view.o.a` / `.o.c` / `.G` / `.J`，其中 `.o.c` 的 tooltip 字面量是 "navigation to mapper method"、`.J` 是 "navigation to mapper class"——**用 tooltip 字面量认角色，比猜类名可靠**），再看实现类里 `NavigationGutterIconBuilder.create(<哪个静态方法>)`。③图标**不是硬编码文件名**：该插件做成四套「图标方案」枚举 `com.ccnode.codegenerator.s.a`（`DEFAULT`=default / `BACK_ARROW`=arrow / `LEFF_RIGHT_ARROW`=arrow2 / `INTELLIJ_ARRAW`=gray，注意 `LEFF`/`ARRAW` 是插件自带拼写错误），看它的 `<clinit>` 就能一次读出全部方案→文件名的映射（DEFAULT: `/icon/mybatis_java.svg` + `/icon/mybatis_xml.svg`；另三套是 png）。运行时经 `ag.r.b()/c()` 按 Profile 的 `iconName` 取，默认值在 `Profile` 构造器里写死为 `s.a.DEFAULT`；用户配置在 `options/MyBatisCodeHelper.xml`，**没写 `iconName` 就是默认方案**。④**注意 `com.ccnode.codegenerator.ag` 下同时有 `r.class` 与 `R.class`**，直接 `jar xf` 会串档（见 [[pitfall-tool-echo-vs-disk-state]] ⑧），必须用 Python zipfile 精确提取。⑤结论可复用的形态：Mapper 方法跳转 = `mybatis_java.svg`（红头小鸟，接口方法侧）↔ `mybatis_xml.svg`（青头小鸟，XML 语句侧），两张结构完全一致、**只差品牌色 `#D40000` vs `#00CBCC`**（`diff` 逐行比只剩这几行 fill 变化）；同包 `mybatis_small.svg`（13×13，菜单组图标）与 `mybatis_small_dark.svg` 不是跳转图标。⑥**SVG 带 `<!DOCTYPE>` + 纯数字 `id="1"`/`id="244"` 的 linearGradient**——并进本项目 `src/main/resources/icons/` 时必须先加前缀改 id，否则同文档内拼接会撞 id。⑦本机无 SVG 光栅化工具（`cairosvg` 未装、`pip install` 走本地代理直接 `ValueError: check_hostname requires server_hostname`、`/c/WINDOWS/system32/convert` 是 Windows 自带磁盘转换工具不是 ImageMagick），看图形走 jar 内的 `@2x.png` 配 PIL 读，或直接写 HTML 用浏览器渲染。⑧**「图形没渲染过、只有路径字符串比对」时的确定性替代验证**：用 `xml.etree` 逐条抽 `<path>` 的 `d` + `transform`（空白折叠后）与源图做 **list 全等**比对——几何一字不差即证明转换未走样，比目视渲染更严格；`path` 条数 + 首个 `transform` 链（如 `matrix(0.02 0 0 0.02 0 0)` 外包裹）是最快的走样判据。

**反编译平台类读逻辑（20261026 定型，查「平台这么做是设计还是 bug」的正解）**：IDE 发行版自带 fernflower——`<distro>/plugins/java-decompiler/lib/java-decompiler.jar`（本机实测路径 `F:/gradle-home/caches/9.7.0/transforms/<hash>/transformed/idea-2026.2.3-win/plugins/java-decompiler/lib/java-decompiler.jar`）。用法：先 `unzip -o -q <distro>/lib/<目标>.jar 'com/intellij/.../X*'` 把类（含内部类）解到临时目录，再

```
<distro>/jbr/bin/java -cp <java-decompiler.jar> \
  org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler \
  -dgs=true <classes 目录> <out 目录>
```

**必须用 distro 自带的 JBR 跑**（`<distro>/jbr/bin/java`，实测 JBR-25）——PATH 默认的 JDK8 会报 `A JNI error has occurred`（jar 编译版本高于 8）。输出是 `.java`，逻辑可直读，比 `javap -c` 的字节码省事得多；`javap` 仍适合「某方法/调用点在不在」这类点查（见上条）。

**定位目标类在哪个 jar**：`for j in <distro>/lib/*.jar; do unzip -l "$j" | grep -q <ClassName> && echo "$j"; done`——实测 `PluginUpdateChecker` 族在 `intellij.platform.feedback.jar`，`PluginUpdateCheckService`/`UpdateCheckerFacade` 在 `intellij.platform.ide.impl.jar`（**按功能域拆 jar，不是按包名**，别只翻 `app.jar`）。

**`AllIcons$X` 字段→资源路径的字节码解法（20261019 定型，可直接复用）**：手工解析 class 常量池（tags 1/7/8/16/19/20/15/3~6/9~12/17/18 都要按长度正确的跳过，**`MethodHandle`(15) 占 3 字节、`InvokeDynamic`(18) 占 4 字节，漏了会整表错位**）→ 定位 `<clinit>` 的 `putstatic`(0xB3) → 取其 `Fieldref` 的 `NameAndType` 得字段名 → 往前回溯最多 ~40 字节找两条 `ldc`(0x12)/`ldc_w`(0x13) 的 String 常量，即 `(expui 路径, 经典路径)`；经典路径解析为 null 表示该版本无经典变体。**回溯窗口别开太大**：开 40 字节会吃到上一个字段的字符串（实测 `General.PreviewHorizontally` 被误配成 pin 图标），只取「最近的连续两条 svg 字符串」才稳。**不要 grep class 里的 `.svg` 字符串列表**——它只是常量池全集，不带字段归属，相邻字段必然串味。目标版本 262 的 `AllIcons` 在 `lib/intellij.platform.util.ui.jar`，SVG 资源在 `lib/intellij.platform.ide.jar`；243 两者都在 `lib/app-client.jar`。另：262 的 `AllIcons$Actions` 有 173 处 expui 路径，但**不是全部**（`Actions.Execute/Suspend/Pause/Resume/GC/Search/Help` 仍映射经典 + 各自 expui 前项），所以复用字段即自动跨版本换风格。

**查平台「语义类」实现（20261028 实测，SQL 方言映射与慢操作断言）**：同一份 243 distro 内按功能域分 jar——`lib/app-client.jar` 有 `com.intellij.lang.PerFileMappingsBase`、`com.intellij.openapi.editor.highlighter.EditorHighlighterFactoryImpl`；`lib/util-8.jar` 有 `com.intellij.util.SlowOperations`；`plugins/DatabaseTools/lib/database-plugin.jar` 有 `com.intellij.sql.dialects.SqlDialectMappings`、`com.intellij.sql.editor.SqlColorSettingsPage`。三个取法坑：①`~/.gradle` 是 `F:\gradle-home` 的 junction，distro 实体在 `F:/gradle-home/caches/9.7.0/transforms/<hash>/transformed/ideaIU-2024.3.7.1-win`；②本机 `grep` 是 ugrep 别名，`javap -c … | grep -oE '// String …'` 这类模式会被当成非法选项报 `invalid option`，提取常量池字符串改用 `sed -n 's|.*// String \(.*\)|\1|p'`；③**20261028 反证了「JDK8 javap 读不了 v61+」的旧口径**——实测 `D:/HuanJing/Java/jdk1.8.0_181/bin/javap` 能正常反查上述 243 DatabaseTools 类（旧口径可能只对特定产物成立，先试 JDK8、报错再换 `.jdks` 那份）。另：本机 gradle 缓存只有 2024.1／2024.3.7.1／243.28141.41，**262 没有可查字节码**——262（用户日常 IDE、也是 20261028 上报环境）的平台行为只能靠沙盒日志与栈取证，结论必须写明证据边界。

**2026.3 的字节码本机就有（20261111 实测，不必下载任何包）**：`C:\Users\USER\AppData\Local\Programs\IntelliJ IDEA`，`build.txt` = `IU-263.7307.200`。四条口径：
1. **平台 jar 跨 OS 同一份字节码**——Linux/Windows/macOS 发行包只差 `bin/` 原生库与 `jbr/`，所以「用户是 Linux 才坏」这类假设不能用「下载 Linux 包反编译」验证，能验证的只有**版本差异**。用户问「下个 Linux 包看看」时先讲这一条，省一轮 1.5GB 下载。
2. **2026.3 布局变了**：`lib/` 里**没有 `app.jar`**，平台按功能域拆成 480 个 jar（`intellij.platform.core.impl.jar` 装 `FileManagerImpl`/`PsiManagerImpl`/`SingleRootFileViewProvider`/`AbstractFileViewProvider`，`intellij.platform.lang.impl.jar` 装 `PsiVFSListener` 族，`intellij.platform.analysis.impl.jar` 装 `ResolveScopeManagerImpl`）；`modules/` 只有 `module-descriptors.jar`。别按 243 的 `app.jar`/`app-client.jar` 找。
3. **JBR 没有 `javap`**（`jbr/bin` 只有 java/javac/javadoc/jcmd/jstack…），反汇编只能走发行版自带 Fernflower：`<distro>/jbr/bin/java -cp <distro>/plugins/java-decompiler/lib/java-decompiler.jar org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler -dgs=1 <classes 目录> <out 目录>`（喂单个 `.class` 也行，输出同名 `.java`）。
4. **扫 jar 用 Python `zipfile`，不要用 MSYS 的 `grep -l`**：2026.3 的 `lib/*.jar` 共 800MB+，`grep -rl "FileManagerImpl" --include=*.jar` 会**零命中**（假空），`zipfile.namelist()` 一次遍历 480 个 jar 只要几秒就能定位到确切 jar 与条目名。抽取同理用 `zipfile.extract`。

**只想读「类有哪些方法名/常量」时不必反编译（20261112 实测）**：零依赖 Python 读 class 常量池 UTF8 表就够了——按 tag 跳长度（3/4/9~12/17/18 各 4 字节、5/6 各 8 字节、**15 各 3 字节**、7/8/16/19/20 各 2 字节），把 tag=1 的串按顺序打出来即可看到方法名、`Lcom/...` 类型描述符、`sql.show.column.names.in.insert.values` 这类字符串常量；判「实现了哪个接口/有没有某个 option/某方法在不在」比 Fernflower 快一个数量级（本轮据此钉死 DatabaseTools 的声明式 inlay provider 与 `DeclarativeInlayHintsSettings` 的 API 面）。注意 2026.3 里 `lib/` 没有 `modules/` 子目录，480 个 jar 用 `zipfile.namelist()` 一次遍历定位；同名类可能在 `intellij.platform.lang.jar`（接口/设置）与 `intellij.platform.lang.impl.jar`（实现）两处，别只翻一份。

**按 EP id 打开设置页 + 怎么查 Configurable 的 id（20261111 实证）**：落地代码用 `ShowSettingsUtilImpl.showSettingsDialog(project, "<id>", null)` 直接落到指定页（失败再退 `ShowSettingsUtil.getInstance().showSettingsDialog(project, id)`）；**别用 `showSettingsDialog(project, Class)`**——它走 `ConfigurableVisitor.findByType`，会把整棵设置树实例化（本仓 pitfall 已记过这个代价）。id 从发行包 jar 里的 `META-INF/plugin.xml` 或 `intellij.platform.*.xml` 搜 `<applicationConfigurable … id="…">` 拿：实测「设置 → 编辑器 → 文件类型」= **`preferences.fileTypes`**（`instance=com.intellij.openapi.fileTypes.impl.FileTypeConfigurable`，groupId `editor`；2026.3 的 `intellij.platform.lang.impl.jar` 与 `intellij.idea.ultimate.customization.jar` 两处都有该注册）。**同时要判「这个入口还在不在」**：`com.intellij.openapi.roots.ui.configuration.ProjectStructureDialog` 在 243 源码 jar 与 2026.3 `lib/` 里都已不存在（只剩 `webide.resourceRoots.WebIdeProjectStructureConfigurable` 与 externalSystem 变体），所以「打开项目结构」这类跳转不能沿旧类名写。

**2026.3 起 bundled 插件改用 content module，设置页实现类会整包搬家（20261111 MCP 实证）**：mcpserver 插件在 263 变成 `<content namespace="jetbrains"><module name="intellij.mcpserver.frontend" required-if-available="intellij.platform.frontend">` 形态，设置页从 `com.intellij.mcpserver.settings.McpServerSettingsConfigurable`（jar 内 `com/intellij/mcpserver/settings/`）搬到 `com.intellij.mcpserver.frontend.settings.McpServerSettingsConfigurable`（`plugins/mcpserver-plugin/lib/modules/intellij.mcpserver.frontend.jar`）；**旧 FQN 在整安装里零命中**，而页面 `id="com.intellij.mcpserver.settings"` 与插件 id `com.intellij.mcpServer` 都没变。据此两条硬口径：①**能力探针不要用平台实现类名**，判「页面在不在」用页面 id 或 EP 名，实现类名随时可搬；②扫 jar 判「某类还在不在」时别忘了 `plugins/<x>/lib/modules/` 这一层（`-maxdepth 3` 会漏），用 `find … -name "*.jar" -print0` 逐 jar `unzip -l` 才不漏。查设置页 id 时同理读 `lib/modules/*.jar` 里的 `META-INF/plugin.xml`。
