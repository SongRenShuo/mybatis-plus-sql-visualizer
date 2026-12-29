# 自定义插件仓库清单 `update/plugins.xml`（生成器 + 校验器 + 用法）

计划出处：`docs/开发计划/20261208-1350-T-UpdateSource-插件页无法更新与安装来源缺失-开发计划.md`
§四 B + §五 T5。要解决的问题：插件页那句黄字「无法更新插件。请选择其安装来源以接收更新」
不是插件发的，是平台按「`options/pluginUpdateSources.xml` 里没有这个 pluginId 的条目」发的；
自定义仓库是唯一能把来源**语义正确地**指向我们内测通道（Gitee Release）的入口。

| 文件 | 作用 |
|---|---|
| `update/plugins.xml` | **产物**，JetBrains 自定义仓库清单，由生成器写出，勿手改 |
| `dev-support/repo/gen-plugins-xml.py` | 生成器：从真包读事实源，按 `update/update.json` 的 URL 规则拼下载地址 |
| `dev-support/repo/validate-plugins-xml.py` | 校验器：格式/字段/与包内事实源一致/URL 规则/本地 HTTP 真取一次 |
| `dev-support/repo/README.md` | 本文（格式核对结论 + 用法 + 取舍 + 风险） |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/update/UpdateChannelSyncGuardTest.kt` | 守卫测试：清单最新条目与 `update/update.json` 同版同址，随 `testFast` 每次推送都跑 |

IDE 里要登记的地址就是**这个文件本身**：

```
https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update/plugins.xml
```

---

## 一、用法

### 1.1 生成

```bash
python dev-support/repo/gen-plugins-xml.py
```

- 事实源：`build/distributions/mybatis-plus-sql-visualizer-<ver>.zip` →
  包内 `mybatis-plus-sql-visualizer/lib/mybatis-plus-sql-visualizer-<ver>.jar` 的
  `META-INF/plugin.xml`（id / version / name / vendor / idea-version / description / change-notes）。
  **版本号一律从包里读**，不手填；包名版本与包内 `<version>` 不一致时直接报错退出。
- 下载地址：只读 `update/update.json` 的 `downloadUrl`，把版本号换成 `{version}` 反推模板，
  再断言形状仍是 `…/releases/download/{version}/mybatis-plus-sql-visualizer-{version}.zip`；
  形状变了就报错，绝不自己拼地址。
- 默认只写**最新版本一条**；`--all-versions` 把目录里每个包都列一条（体积见 §四）。
- 幂等：输出无时间戳，条目按语义序升序，重跑字节一致（实测两次 sha256 相同）。
- **正式版发出去之后别用默认参数**：默认取包目录里语义序最新的一个，此时最新的是正式版包，会把
  正式版写进内测清单（2026-12-13 实测：生成器打 `[WARN] 最新包 2026.12.12 与 update/update.json 的
  2026.12.12-beta.1 不同`，随后校验判红）。要给某个内测版重生成，把该版本的 zip 单独放进一个目录，
  用 `--dist-dir` 指过去；这份 zip 要与 Gitee 发行版上的资产逐字节一致（下载后比 sha256）。
- **发内测版时两件一起推进**：`update/update.json` 与本清单指向同一个内测版，发完跑一遍 §1.2 的校验。
  2026-12-13 实测清单停在 `2026.12.10-beta.1`、`update.json` 已是 `2026.12.12-beta.1`——其后唯一的一个
  内测版（中间跨了 `2026.12.10` / `2026.12.11` 两个正式版）没有重生成，线上 raw 清单也还是旧条目；
  当时这一档只报 `[INFO]`，没人察觉。

| 参数 | 默认 | 说明 |
|---|---|---|
| `--repo-root DIR` | 从脚本位置向上找 `settings.gradle.kts` + `update/update.json` | 沙盒/工作树验证用 |
| `--dist-dir DIR` | `<repo>/build/distributions`，工作树里没有 `build/` 时自动退回**主工作树** | gradle 产物在主工作树，脚本自己找 |
| `--out FILE` | `<repo>/update/plugins.xml` | 直接覆盖 |
| `--all-versions` | 关 | 列出目录里全部版本 |

### 1.2 校验

```bash
python dev-support/repo/validate-plugins-xml.py
```

判据（缺一条即退出码 1；**夹具缺件也算失败**，空绿不算证据）：

1. 文件存在、XML well-formed、根元素是 `<plugins>`；
2. 每条 `<plugin>` 必填齐全：`id` / `url` / `version` 属性，
   `<idea-version since-build until-build>` / `<name>` / `<description>` /
   `<change-notes>` / `<vendor>`（vendor 文本非空）；
3. 条目按语义序升序、无重复 `(id, version)`；
4. 与包内事实源对齐：本地包必须存在，包内 `plugin.xml` 的 id / version / since-build / until-build
   与清单一致（包内没写 until-build 时清单须写 `*`），`size` 等于真包字节数；
5. 下载 URL 命名规则与 `update/update.json` 一致，且最新条目的版本与地址就是 `update.json` 的
   `version` / `downloadUrl`——清单落后于 `update.json` 同样退出码 1（2026-12-13 起；此前版本不同
   只报 `[INFO]`，与「缺一条即失败」的写法不符）；
6. 起 `python -m http.server`（`127.0.0.1` + 随机端口，后台，跑完必杀）真取三条 URL，
   都必须是 200，并把状态码打进报告（见 §三）。

| 参数 | 说明 |
|---|---|
| `--file FILE` | 待校验清单（默认 `update/plugins.xml`），反向验证时指向改坏的副本 |
| `--dist-dir DIR` | 同生成器 |
| `--no-http` | 跳过 HTTP 检查（报告里写「已跳过，不算通过」） |

退出码：`0` = 全部通过 / `1` = 有失败项。

判据 5 的「两份清单同版同址」另有一条守卫测试 `UpdateChannelSyncGuardTest`（`update` 包，快桶成员）：
读仓库里的两份文件做同样的比对，不依赖 zip，随每次推送的 `testFast` 跑。校验器管发版当时的全量判据，
守卫管两次发版之间有没有人对了一份忘了另一份。

### 1.2b preview.update.json 的 changeNotes 自动生成（消掉最后一处手抄）

`gradle/plugin-change-notes.html` 是 changeNotes 的唯一手写源；`patchPluginXml` 把它注入包内
`META-INF/plugin.xml`，生成器从真包读出来写进 `plugins.xml`。过去 `preview.update.json` 的
`changeNotes` 还靠人工照 html 抄一遍（C7 只负责抓不一致）。现在可自动生成：

```bash
python -I dev-support/repo/gen-preview-change-notes.py            # 写 preview 的 changeNotes
python -I dev-support/repo/gen-preview-change-notes.py --dry-run   # 只打印，不写
python -I dev-support/repo/gen-preview-change-notes.py --self-test # 反向自证
```

- **只改 changeNotes 一个字段**，version / downloadUrl / publishDate / sinceBuild 原样保留；
  **不碰 `update/update.json`**（owner-only）。版本默认读 `gradle.properties`，可 `--version` 覆盖。
- 直接复用 `check-change-notes.py` 的 `block_lis()` / `RATING_LINE`（importlib 载入），
  生成结果**必然过 C7**，不存在两套解析口径漂移；幂等（已是最新则不写）。
- `--self-test` 三判据：正对照过 C7 / 删一行触发 C7 / 空 li 块报错。
- 发版流程位置：编辑完 html 后、跑 `check-change-notes.py` 之前执行本脚本，preview 的
  changeNotes 就自动同步，之后 C7 从「抓不一致」变成「持续保证一致」。

### 1.3 发布后的人工动作（本车道不做）

- 清单随 `update/update.json` 一起进 `master`，Gitee raw 地址即生效；
- 用户侧一次性引导：Settings → Plugins → ⚙ → **Manage Plugin Repositories** → `+` → 填上面那个
  `raw/master/update/plugins.xml` → OK → **重启后生效**（计划 §2.6：仓库配置写 `options/updates.xml`）；
- 按计划 §八，**不自动改**用户的全局仓库配置。

---

## 二、清单格式：核对结论（不是凭记忆）

核对对象：本机 `C:\Users\USER\AppData\Local\Programs\IntelliJ IDEA`，`build.txt` = `IU-263.7307.200`。
方法：`python zipfile` 扫 `lib/*.jar` 里所有 `.class` 的字节，按 `download-url` / `idea-version` /
`until-build` 字面量定位解析器，再用自写的最小 class 文件解析器（常量池 + `Code` 属性反汇编）
读出 `startElement` / `endElement` 的分支与常量。**JBR 里没有 `javap`，所以没用 javap。**

### 2.1 读清单的是哪个类

| jar | 类 | 作用 |
|---|---|---|
| `intellij.platform.ide.impl.jar` | `com/intellij/ide/plugins/marketplace/RepositoryContentHandler` | 清单的 SAX 解析器：元素/属性名全在这里 |
| `intellij.platform.ide.impl.jar` | `com/intellij/ide/plugins/RepositoryHelper` | `loadPluginModels` 决定**请求哪个 URL**；`process` 决定**哪些记录会被丢掉** |
| `intellij.platform.ide.impl.jar` | `com/intellij/ide/plugins/marketplace/MarketplaceRequests$Companion` | `parsePluginList` → `RepositoryContentHandler`；`readOrUpdateFile`（带 ETag 缓存） |
| `intellij.platform.core.impl.jar` | `com/intellij/ide/plugins/PluginCompatibilityUtils` | `checkBuildNumberCompatibility`：since/until 怎么判兼容 |

### 2.2 元素与属性（逐条来自 `RepositoryContentHandler` 的字节码分支）

| 我们写 | 平台侧读取处 | 备注 |
|---|---|---|
| `<plugins>` 根 | `startDocument` 只初始化两个 list，**不校验根元素名** | 解析器不挑根名，但 `<plugins>` 是 JetBrains 约定，我们照约定写 |
| `<plugin id url version size>` | `startElement`：`getValue("id")`（缺省 `unknown`）→ `PluginId.getId`；`getValue("url")` → `setDownloadUrl`；`getValue("version")` → `setVersion`；`getValue("size")` → `setSize` | **下载地址读的是 `url` 属性**；`downloads` / `date` / `updatedDate` 也是属性，我们不用 |
| `<idea-version since-build until-build/>` | `startElement`：`setSinceBuild` / `setUntilBuild`（后者过 `convertExplicitBigNumberInUntilBuildToStar`） | 必须是**子元素 + 属性**，不是 `<plugin>` 的属性 |
| `<name>` `<description>` `<change-notes>` `<vendor>` | `endElement`：元素文本 → `setName` / `setDescription` / `setChangeNotes` / `setVendor` | 取的是文本；我们给 `description` / `change-notes` 套 CDATA |
| `<vendor url email>` | `startElement`：属性 `url` → `setVendorUrl`、`email` → `setVendorEmail` | 名称来自文本，链接来自属性 |
| `</plugin>` | `endElement`：`setIsFromMarketPlace(true)` → `plugins.add(builder.build())` | **收尾标签才建模型**；`<idea-plugin>` 老式根也走同一分支 |

同一分支里还认 `<id>` `<version>` `<depends>` `<rating>` `<tags>` `<productCode>` 子元素文本、
以及 `<downloadUrl>` / `<download-url>` 子元素文本（也能设下载地址）。我们统一用 `url` 属性 + 子元素
的写法，只写必要字段。

### 2.3 三个容易踩的结论（都从字节码读出来的）

1. **平台不会自动补 `/plugins.xml`。**
   `RepositoryHelper#loadPluginModels` 里：非 Marketplace 分支是
   `Urls.newFromEncoded(host)` → `addParameters({build, os, arch})` → `toExternalForm()` →
   `MarketplaceRequests.readOrUpdateFile(cachePath, url, …)`。也就是说**登记的 URL 被原样请求**，
   只多三个查询参数。→ 用户在 Manage Plugin Repositories 里必须填到**文件本身的完整 URL**，
   填目录没用。（这也解释了我们为什么要额外校验 `GET /plugins.xml?build=…&os=…&arch=…` 也是 200。）
2. **`process` 会静默丢记录**：id 为 `unknown`、下载地址为空、或按 build 判为不兼容的记录都会被丢掉
   （日志 `Malformed plugin record` / `Incompatible plugin`）。→ `id` 与 `url` 实际上都是必填。
3. **`until-build` 的取值**：包内 `plugin.xml` 没写 `until-build`，而 `checkBuildNumberCompatibility`
   对解析不出 build 的 `untilBuild` 直接跳过（不判不兼容）。清单里我们写 `until-build="*"`，
   与「包内未写」等价，同时满足「属性必须存在」的判据。

> 未在 jar 内核对到的部分：无。上面每个元素/属性名都能在 `RepositoryContentHandler` 的常量池 +
> `startElement` / `endElement` 分支里指出来；`RepositoryHelper` 的 URL 拼装与 `process` 的丢弃规则
> 同样来自字节码。

---

## 三、本机实测读数（生成 + 校验）

生成（默认模式，只列最新版本）：

```
[gen] 发现 8 个包，语义序：2026.12.2-beta.3 → 2026.12.3 → 2026.12.5-beta.1 → … → 2026.12.7-beta.1
[gen] 下载 URL 模板（反推自 update/update.json）：
      https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/releases/download/{version}/mybatis-plus-sql-visualizer-{version}.zip
[gen] 写入 update/plugins.xml：1 条 plugin，53109 字节，已更新
[gen]   2026.12.7-beta.1  since-build=243 until-build=*  size=8894346
```

重跑一次 → `内容一致（幂等）`，两次 `sha256` 均为 `844add003782543f…`。

校验（19 条判据全过，退出码 0），HTTP 部分是本地 `python -m http.server`：

```
[ OK ] GET /plugins.xml 返回 200：HTTP 200，53109 字节
[ OK ] GET /plugins.xml 响应体与磁盘一致且可解析：Content-Type=text/xml
[ OK ] GET /plugins.xml?build=…&os=…&arch=… 返回 200（平台会追加这三个参数）：HTTP 200，53109 字节
[ OK ] GET releases/download/2026.12.7-beta.1/mybatis-plus-sql-visualizer-2026.12.7-beta.1.zip 返回 200 且是真 zip：
       HTTP 200，Content-Length=8894346（真包 8894346 字节），magic=b'PK'
```

> zip 的模拟口径：把**本地真包**按清单 URL 的相对路径（`releases/download/<ver>/<artifact>-<ver>.zip`）
> 摆进临时目录，只把 host 换成 `127.0.0.1`。字节数、magic、`Content-Length` 都是真的；
> **它证明的是「路径 + 字节可用」，不证明 Gitee 上那个文件真的存在**（见 §六）。

2026-12-13 重生成（清单推进到 `2026.12.12-beta.1`，`--dist-dir` 指向只放了该包的目录）：

```
[gen] 发现 1 个包，语义序：2026.12.12-beta.1
[gen] 写入 update/plugins.xml：1 条 plugin，57010 字节，已更新
[gen]   2026.12.12-beta.1  since-build=243 until-build=*  size=9130995
```

事实源取的是从 Gitee 发行版下载回来的那份 zip：匿名 `curl -L` 得 HTTP 200、9130995 字节（302 到
`foruda.gitee.com` 的 attach 地址），与本机 `build/distributions` 里同名包的 sha256 一致
（`0f2f89e0fa583520…`），包内 `<version>` 为 `2026.12.12-beta.1`。校验 `通过 20 / 失败 0`、退出码 0，
HTTP 部分 `GET /plugins.xml` 与带平台三参数各 200（57049 字节），
`GET releases/download/2026.12.12-beta.1/…zip` 返回 200、`Content-Length=9130995`、magic=`b'PK'`
（57049 而不是 57010，是生成之后又做了 §七 的两行文案勘误）。

推送前取的线上读数：`raw/master/update/plugins.xml` 匿名 HTTP 200（`text/plain; charset=utf-8`，
55428 字节），带 `?build=…&os=…&arch=…` 也是 200，内容与当时 `origin/master` 的清单 sha256 一致
（`23fc8a59…`），条目是 `2026.12.10-beta.1`——未推送的本地改动不会出现在线上。

推送后（`4091f6512`，2026-12-13 13:08）21 秒再取：HTTP 200、57049 字节，sha256 `a7056d80…` 与已推送
提交里的清单一致，条目是 `2026.12.12-beta.1`；带平台三参数同样。响应头 `Cache-Control: public,
max-age=60`，边缘缓存最长 60 秒，推送后至多等这么久。

---

## 四、设计取舍

| 取舍 | 选择 | 理由 |
|---|---|---|
| 列几个版本 | 默认只列**最新一条**（53 KB）；`--all-versions` 8 条（414 KB） | 8 个包的 `since-build` 都是 243，没有兼容性梯度，多列只增大清单体积；平台 `process` 按 id 去重取最高版本，单条已够用 |
| description / change-notes | **逐字**取包内 `plugin.xml`（不裁剪、不改写、套 CDATA） | 裁剪就是二次创作；体积代价换来「清单里的文案就是插件自己声明的文案」 |
| 排序 | 语义序**升序**（旧 → 新），无时间戳 | 幂等：重跑字节一致 |
| `size` | 真包字节数 | 校验器能拿它跟真包比对，多一道「清单与包没串号」的判据 |
| 换行 | 写 `\n`（仓库 `.gitattributes` 归一为 LF，检出 CRLF） | 跨平台幂等 |
| 校验器复用生成器助手 | `importlib` 载入 `gen-plugins-xml.py` 复用仓库根/包目录/语义序/plugin.xml 解析 | 避免「生成规则」与「校验规则」两份实现漂移；判据本身仍是独立代码 |

---

## 五、反向验证（改坏点 → 期望恰红，实测都恰红）

| 改坏点 | 实测 |
|---|---|
| `</plugins>` 删掉 | `[FAIL] XML well-formed：no element found` |
| 根元素改 `<plugin-repository>` | `[FAIL] 根元素是 <plugins>：实际 <plugin-repository>` |
| `id` 改 `cn.song.wrong` | `[FAIL] id 与包内 plugin.xml 一致` |
| 清单 `version` 改 `2026.12.7-beta.9` | `[FAIL] 本地包存在` + `[FAIL] 下载 URL 符合命名规则`（2 红） |
| 下载地址文件名改坏 | `[FAIL] 下载 URL 符合命名规则` + `[FAIL] 最新条目地址与 update.json 一致` |
| `size` 属性删掉 | `[FAIL] size 属性缺失` |
| `change-notes` / `vendor` / `name` / `description` 删掉 | `[FAIL] 必填字段齐全：缺 …`（各 1 红） |
| `since-build` 改 233 / `until-build` 改 `233.*` | `[FAIL] 与包内一致` |
| 8 条倒序 | `[FAIL] 条目按语义序升序` |
| 重复条目 | `[FAIL] 无重复 (id, version)：8/9 唯一` |
| 清单 8 条但包目录只有 1 个包 | `通过 29 / 失败 7`，退出码 1（夹具缺件不放过） |
| 生成器：包名版本 ≠ 包内 `<version>` | `[FAIL] … 不一致，拒绝猜` |
| 生成器：`update.json` 的 `downloadUrl` 形状变了 | `[FAIL] … 形状已变` / `[FAIL] … 反推模板不匹配命名规则` |
| 生成器：包目录不存在 | `[FAIL] 包目录不存在` |
| 清单停在旧内测版（`2026.12.10-beta.1`，而 `update.json` 是 `2026.12.12-beta.1`） | `[FAIL] 最新条目版本与 update/update.json 一致：清单 2026.12.10-beta.1 / update.json 2026.12.12-beta.1`，`通过 14 / 失败 1`，退出码 1（2026-12-13 实测；这一档此前只报 `[INFO]`） |
| 生成器默认运行把正式版 `2026.12.12` 写进清单（`--out` 到临时文件再校验） | 同一判据 `[FAIL] … 清单 2026.12.12 / update.json 2026.12.12-beta.1`，`通过 14 / 失败 1`，退出码 1 |
| 守卫测试：喂 `574a94471^` 当时那对真脱节的文件（临时探针用例，与主用例同一条断言） | 恰 1 红：`内测清单最新条目是 2026.12.10-beta.1，update/update.json 是 2026.12.12-beta.1`（11 例 1 红，整份 55KB 的真实清单解析无碍） |
| 守卫测试：判定内核第一行改成恒返回空 | 11 例 7 红：要求报出违规的自证全红；主用例照绿——光有主用例，守卫死了也看不出来 |

---

## 六、未完成项与风险

1. **Gitee 侧真实可达性只验了一半**：2026-12-13 实测 Release 资产与 `raw/master/update/plugins.xml` 匿名
   都能取到，推送后 21 秒 raw 已是新内容（读数见 §三）；没验的是 `raw` 在其它网络环境下是否可达
   （计划 §九「仓库 XML 格式与平台解析不符」的处置也是这条路）。
2. **清单要用户手动登记**：不登记时平台来源只能落 Marketplace，计划 §4.1 的「通道串台」风险仍在
   （平台更新按钮指向稳定版）。这条靠计划 T3/T4（安装收尾写来源 + 关于页状态行）兜，本车道不做。
3. **平台内部实现会变**：`RepositoryContentHandler` / `RepositoryHelper` 都是内部类，升级 IDEA 后建议
   按 §二的方法重跑一次取证；本 README 的结论只对 `IU-263.7307.200` 负责。
4. **CI 未接入**：这两个脚本目前手动跑，没有进 `push-test.yml`（本车道不碰 CI）。要接的话建议
   在发行流程里跑 `gen` + `validate`（`--no-http` 也能覆盖 5 类判据里的 1~5）。
5. **`--all-versions` 的包是否都已发布**：脚本只保证 URL 命名规则，不保证 Gitee 上真有那个 Release
   资产（本机无法在离线态验证）。默认只列最新一条就是为降低这个风险。

---

## 七、手工勘误记录（「勿手改」的唯一例外）

生成器从**真包**里逐字取 description / change-notes。已经发出去的旧版本条目，如果包内文案有错，
重跑生成器也改不掉——包是发行当时打的，重跑只会把旧文案原样再抄一遍。这种情况做一次手工勘误，
并在下表留档；下次发内测版重跑生成器时，新条目自然覆盖。

| 日期 | 条目 | 改了什么 | 为什么不重跑生成器 |
|---|---|---|---|
| 2026-12-13 | `2026.12.10-beta.1` | description 里「N+1 检测与定位」一句，中英各一处：琥珀徽章「×N 同模板」改成界面现行的「同结构 N 条」（面板全量同结构条目满 3 条），红色「疑似 N+1」写明是同线程 60 秒滑窗满 5 条、两枚并存而不是「升级」。id / url / version / size / change-notes 未动 | 源头 `src/main/resources/META-INF/plugin.xml` 同批订正，但 `2026.12.10-beta.1` 的包是旧源码打的 |
| 2026-12-13 | `2026.12.12-beta.1` | 同一句、同样两处（条目本身是按 §1.1 重生成的；新条目的 description 仍带旧文案，再手工改这两行）。id / url / version / size / change-notes 都是生成器产物，未动 | 这个包同样是旧源码打的；下一个带着订正后描述的内测包发出来，重生成即自然覆盖 |

勘误只动文案，不动条目指向：校验器不比对 description 文本，`2026.12.10-beta.1` 那次勘误前后
`python -I dev-support/repo/validate-plugins-xml.py --no-http` 读数一致（通过 14 / 失败 0）。
清单指向哪个版本只由重跑生成器改变，不手改 `version` / `url` / `size`；清单落后于
`update/update.json` 时校验器直接判红（§1.2 第 5 条）。
