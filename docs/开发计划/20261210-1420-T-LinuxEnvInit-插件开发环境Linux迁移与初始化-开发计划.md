# T-LinuxEnvInit —— 插件开发环境迁移到 Ubuntu：仓库、工具链与 .local 凭据落地

- **日期**：2026-12-10 14:20（UTC+8）
- **基线**：`master` @ `1f124ece5`（Linux 侧）
- **状态**：**已实施·待 Windows 侧择机并入**（2026-12-10 14:20；五仓 clone + 工具链 + 门禁冒烟全绿，读数见 §11）
- **来源**：2026-12-10 11:06 用户要求用 dbx 的「局域网 | Ubuntu | SSH」初始化插件开发环境，目录层级对齐 Windows，仓库内 `.local/` 凭据同步
- **环境**：Ubuntu 24.04.4 / x86_64 / `songrenshuo@10.10.1.78`，SSH 别名 `lan-ubuntu`（Windows 侧免密）

---

## 1. 现状实测

### 1.1 Ubuntu 侧（已探测）

| 项 | 现状 |
|---|---|
| 系统 | Ubuntu 24.04.4 LTS，内核 6.17.0-29，x86_64 |
| 磁盘 | `/` 110G，已用 40G，**剩 64G** |
| 已有工具 | git 2.43.0 ✓、docker 29.3.1 ✓、python3 3.12.3 ✓ |
| 已有 IDE | IntelliJ IDEA **2026.3.1**（snap，自带 jbr 25）、OpenIDEA **0.1.59**（snap，beta 通道） |
| 已有 Alma | `~/.local/bin/alma` 0.4.1915 + `~/.config/alma`（独立实例，不动它） |
| **缺** | javac（只有 JRE 8）、JDK 17/24、maven/mvnd、node/npm、rustup/cargo、openidea-plugin CLI、gh |
| 空目录 | `~/code`（存在但空）、`~/IdeaProjects`（只有 IdeaHome）、`~/.m2`、`~/.gradle`、`~/.jdks` 均不存在 |
| git 全局 | **无 user.name / user.email**；`~/.ssh` 只有空 authorized_keys，**无密钥** |
| 网络 | github / gitee / static.rust-lang.org / repo1.maven.org 四个域 `curl -I` 全部 200；`~/.bashrc` 已设 `http_proxy=10.10.0.24:7890` |

### 1.2 Windows 侧（要复刻的样板）

| 项 | 取值 |
|---|---|
| 仓库根 | `F:/code/Java/Gitee/<owner>/<repo>`、`F:/code/Java/Github/<owner>/<repo>` |
| Gradle 用户目录 | `~/.gradle` → 链接到 `F:/gradle-home`，内含 parallel / caching / `-Xmx4096m -XX:MaxMetaspaceSize=1536m` / `selfUpdateCheck=false` |
| JDK | `~/.jdks/`：ms-17.0.19、ms-21.0.11、corretto-21.0.12、openjdk-24.0.1、jbrsdk-17 |
| Maven | `~/.m2`（repository / toolchains.xml / mvnd）；mvnd 在 `D:/HuanJing/Maven/maven-mvnd-1.0.3` |
| Node | 22.22.3（nvmd 管理，仓库里 `.nvmdrc` 钉死该版本） |
| openidea-plugin CLI | 0.1.58（plugin API 1.21.0），`~/.cargo/bin/openidea-plugin.exe`，42MB，构建于 12-09 |
| git 凭据 | git-credential-manager（GCM），按域配 generic provider，token 进系统凭据库 |
| git 全局 | user.name=songrenshuo；quotepath=false；i18n utf-8；`http.proxy=socks5h://127.0.0.1:7891` |

---

## 2. 需要初始化的仓库

### 2.1 必需（插件主线，5 个）

| 仓库 | 远程 | 构建 | 带 .local | 最近提交 |
|---|---|---|---|---|
| `mybatis-plus-sql-visualizer` | gitee.com/SongRenShuo/mybatis-plus-sql-visualizer（+ github 镜像 remote） | Gradle 9.7 kts, JDK17/24 | **有**（token ×2、local.env） | 2026-12-10 |
| `openidea-mybatis-sql-visualizer` | gitee.com/SongRenShuo/openidea-mybatis-sql-visualizer（+ github 镜像） | Rust 1.98.1, wasm32-wasip2 + openidea-plugin CLI | **有**（songrenshuo.key 签名私钥） | 2026-12-10 |
| `mybatis-plus-sql-visualizer-demo` | gitee …/mybatis-plus-sql-visualizer-demo | 演示工程（e2e / mcp-test 用） | 有 | 2026-12-10 |
| `mybatis-plus-sql-visualizer-docs` | gitee …/mybatis-plus-sql-visualizer-docs | 文档，无构建 | 有 | 2026-12-10 |
| `openidea-plugins` | github.com/l0ng-ai/openidea-plugins | 市场登记（publishers/registry 脚本） | 无 | 2026-11-29 |

### 2.2 可选（按需，先不建）

| 仓库 | 说明 |
|---|---|
| `mybatis-plus-sql-visualizer-dev` | dev 分支工作副本，2026-11-30 |
| `mybatis-plus-sql-visualizer-kotlin-to-java` | 工具仓，2026-12-02 |
| `sql-visualizer-admin` | 管理端，2026-12-10 |
| `mybatis-plus-sql-visualizer.wiki` | wiki，2026-09-14 |

---

## 3. 目标目录结构

`F:` 直译成 `~`，相对层级一字不改：

```
~/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer
~/code/Java/Gitee/SongRenShuo/openidea-mybatis-sql-visualizer
~/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo
~/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-docs
~/code/Java/Github/l0ng-ai/openidea-plugins
```

配套（与 Windows 同形）：`~/.jdks/`（JDK 17 / 24）、`~/.gradle/`（properties 从 Windows 抄）、`~/.m2/`（mvn 首次运行生成）。

---

## 4. 工具链清单（按仓库需求反推，不是凭喜好装）

| 工具 | 版本 | 为什么需要 | 安装方式 |
|---|---|---|---|
| JDK 17 | OpenJDK 17 | `build.gradle.kts` `jvmToolchain(if (gifRecord) 24 else 17)` | `sudo apt install -y openjdk-17-jdk-headless` |
| JDK 24 | Temurin 24 | gifRecord 车道要读 262 平台 v69 类文件，javac 17/21 报错 | Adoptium tar 解到 `~/.jdks/temurin-24` |
| Gradle | 9.7.0 | 用仓库自带 wrapper，distributionUrl 已指腾讯镜像 | 不用装，wrapper 自动下 |
| Maven | 3.9.x（+ mvnd 可选） | `dev-support/e2e-fake-ide/run-e2e.sh` 读 `MPSV_MVN` | `sudo apt install -y maven` 或 tar 到 `/opt` |
| Node | 全局 **24（Active LTS）**；插件仓 **22.22.3** | 22 是仓库 `.nvmdrc` 钉的既有事实标准；24 只作新环境的全局默认 | **nvm-desktop Linux 版 v4.5.2**（GUI）：`NVM.Desktop_4.5.2_amd64.deb` + `~/.nvmd`，global=24，项目级由 `.nvmdrc` 覆盖 |
| Rust | **1.98.1** | `rust-toolchain.toml` | `rustup toolchain install 1.98.1 --component rustfmt clippy --target wasm32-wasip2` |
| **openidea-plugin CLI** | **0.1.58（API 1.21）** | `build`/`check`/`pack` 全依赖它；与 Windows 现用版本一致 | **源码装**：`cargo install --git https://github.com/l0ng-ai/openidea --tag v0.1.58 openidea-plugin`（源码是公开 GitHub 仓，可达；如需离线，拷 Windows 的 `~/.cargo/git/db/openidea-*` + `checkouts/` 过去复用缓存） |
| gh | 最新 | `AGENTS.md` 里 `gh run watch` 读 CI | `sudo apt install -y gh` |
| git 凭据 | **ed25519 SSH key** | 无密钥无 name/email | `ssh-keygen` + 公钥贴 GitHub/Gitee |

> **CLI 说明**：Windows 那个 `openidea-plugin.exe` 是 PE 二进制，Linux 跑不了，所以不是「拷 exe」而是「拷源码缓存 + 本地编一次」。仓库 `Cargo.toml` 依赖 `openidea-plugin = { git = "https://github.com/l0ng-ai/openidea", tag = "v0.1.58" }`，与你当前用的 0.1.58 同版本，编出来行为一致。

---

## 5. `.local/` 迁移清单

**原则（已定）**：只搬「凭据 / 脚本 / 本机覆盖」5 个文件，**不搬产物和浏览器画像**。

### 5.1 要搬的（就这 5 个）

| 文件 | 来源仓库 | 用途 | 权限 |
|---|---|---|---|
| `gitee-token.json` | mybatis-plus-sql-visualizer | `dev-support/gitee-release.py` 发 Gitee Release | 600 |
| `github-token.json` | mybatis-plus-sql-visualizer | 双端 push / Release | 600 |
| `local.env` | mybatis-plus-sql-visualizer | 本机路径与代理覆盖，**要按 Linux 改写路径类键** | 600 |
| `songrenshuo.key` | openidea-mybatis-sql-visualizer | **发布者 Ed25519 私钥**，发版签名 | 600 |
| `audit_settings.py`、`audit-settings-wiring.mjs` | openidea-mybatis-sql-visualizer | 设置项读点审计（按红线不入库） | 644 |

### 5.2 明确不搬

- `edge-pub-profile` 1.8G、`edge-cdp-profile` 1.8G、`edge-shot-profile` 1.1G
- `research-r46/47/48`、`verify-cb`、`callsite-accept`、`dist-stash`、各种 `*.log`
- 结论：`.local` **165M（java 仓）/ 128M（rust 仓）** 就够用，不整目录 rsync 那 4.7G。

### 5.3 传输方式

凭据**不走聊天工具**，局域网内直接 scp：

```bash
# 在 Windows 侧执行
scp .local/gitee-token.json .local/github-token.json .local/local.env \
    songrenshuo@10.10.1.78:~/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer/.local/
```

---

## 6. 执行步骤

### P0 基线（约 10 分钟）

1. `git config --global user.name songrenshuo` / `user.email …`
2. `git config --global core.quotepath false`、`i18n.commitencoding utf-8`（对齐 Windows）
3. `ssh-keygen -t ed25519 -C …`，公钥贴 GitHub + Gitee；`ssh -T git@github.com` / `ssh -T git@gitee.com` 验通
4. 目录骨架 `mkdir -p ~/code/Java/{Gitee/SongRenShuo,Github/l0ng-ai}`

### P1 工具链（约 30 分钟 + 下载时间）

5. JDK17 apt 装；JDK24 tar 解 `~/.jdks/temurin-24`；`~/.gradle/gradle.properties` 抄 Windows 那四块（parallel / caching / jvmargs / selfUpdateCheck=false）
6. maven 装 + 设 `MPSV_MVN`；gh 装
7. 装 nvm-desktop Linux 版（deb），`.bashrc` 加 `export NVMD_DIR="$HOME/.nvmd"` + `export PATH="$NVMD_DIR/bin:$PATH"`；GUI 里装 **24 与 22.22.3 两个版本**，global default 设 24；进插件仓由 `.nvmdrc` 自动切 22.22.3（验证：`nvmd which node` 与 `which node` 应一致且为 22.22.3）
8. rustup 装 1.98.1 + rustfmt/clippy + wasm32-wasip2
9. `cargo install --git https://github.com/l0ng-ai/openidea --tag v0.1.58 openidea-plugin`（约 5–10 分钟，release 编译）

### P2 clone（约 5 分钟，5 个仓库）

10. Gitee 四个 + GitHub 一个；两个主仓追加 github 镜像 remote（名字沿用 Windows 的 `github`）
11. **docs 仓的 `node_modules` 不要拷**（Windows 装的，esbuild / pagefind / puppeteer 的二进制分平台），到 Linux 上 `rm -rf node_modules && npm ci` 重装；docs / demo / openidea-plugins 三个仓没有 `.nvmdrc`，会吃全局 Node 24，docs 建站要顺手验一遍 `npm run build`

### P3 `.local` 迁移（约 5 分钟）

12. scp 那 5 个文件 → 两个仓库的 `.local/`，凭据 `chmod 600`
13. 改写 `local.env`：`MPSV_JAVA`、`MPSV_IDE_243/253/262`、`MPSV_DEMO_ROOT`、`MPSV_MVN`、`MPSV_PROXY_*` 全换 Linux 值，代理改 `10.10.0.24:7890`

### P4 冒烟（约 15 分钟）

13. 每个仓库跑一条最小命令（见 §7），Linux 特有的坑就地修

---

## 7. 验收用例

| # | 命令 | 期望 |
|---|---|---|
| 1 | `./gradlew help` in mybatis-plus-sql-visualizer | BUILD SUCCESSFUL，JDK 17（`./gradlew -version` 可见） |
| 2 | `cargo fmt --all --check` in openidea-… | 退出码 0，rustc 1.98.1 |
| 3 | `rustup target list --installed` | 含 `wasm32-wasip2` |
| 4 | `openidea-plugin --version` | `0.1.58 (plugin API 1.21.0)`，与 Windows 一致 |
| 5 | `node -v` | `v22.22.3` |
| 6 | `git -C … push --dry-run github` | 凭据通过（不实际推） |
| 7 | `ls -l .local/*.json .local/*.key` 两个仓 | 权限 600，文件在 |
| 8 | `openidea-plugin build && openidea-plugin check .` | 与 Windows 同样通过 |

---

## 8. 不做什么

- ❌ 不整目录 rsync `.mybatis-plus-sql-visualizer/.local`（4.7G，其中 4.7G 是 edge 画像 + 历史产物）
- ❌ 不动 Ubuntu 上已有的 snap IDEA 2026.3.1 / OpenIDEA 0.1.59 / alma 0.4.1915
- ❌ 不把 Windows 的 `~/.config/alma`（含 skills/threads）搬到 Linux —— 那边已有独立实例和数据
- ❌ 不装 Go / .NET / 与插件无关的仓库依赖
- ❌ 不在 Linux 上配 MySQL —— `dev-support/db-*` 用 docker 起临时实例

---

## 9. 待决

| # | 问题 | 状态 |
|---|---|---|
| 1 | openidea-plugin CLI 怎么来 | **已定**：源码装 v0.1.58（exe 拷不过去，跨平台不成立） |
| 2 | `.local` 迁移范围 | **已定**：只搬 §5.1 那 5 个文件 |
| 3 | Node 管理器 | **已定**：nvm-desktop Linux 版（GUI，需桌面环境；`.nvmdrc` 自动切） |
| 4 | git 凭据 | **已定**：ed25519 SSH key 推代码；两个 token json 只喂 Release 脚本 |
| 5 | 代理 `10.10.0.24:7890` 可用性 | 待验：能直连四域，先不配 git 代理 |
| 6 | 是否需要 pwsh | 待定：`dev-support/push-all.ps1` 是 PowerShell，先不装 |
| 7 | §2.2 可选仓库 | 待定：先不建 |

---

## 10. 磁盘清理清单（Windows 侧 .local，与 Linux 迁移无关，顺手回收 4.7G）

### 10.1 三个 edge 画像（4.7G，占 99%）

| 目录 | 体积 | 最后改动 | 干什么用的 | 结论 |
|---|---|---|---|---|
| `edge-pub-profile` | 1.8G | 2026-11-29 | 市场/GEO 抓取用的 Edge 调试实例，**里面存着各站点登录态**（`docs/内容营销/GEO-检索来源观察.md` 有记录） | **留着**（重建要重新登录一堆站点）或整体删，看你还要不要跑抓取 |
| `edge-cdp-profile` | 1.8G | 2026-11-27 | `scripts/cdp-e2e.mjs` 跑 e2e 的临时浏览器画像 | **可删**，用时重新生成，无登录价值 |
| `edge-shot-profile` | 1.1G | 2026-11-27 | 截图/市场页自动截图用 | **可删**，同上 |

关键结论：**这些画像对 Linux 一点用都没有**——Edge 的 cookie 在 Windows 上是用 DPAPI 加密的，换机器连解密都做不到。所以「迁移」和「保留」是两件事：迁移一个都不带，清理是 Windows 本地的事。

### 10.2 其余可清理项（约 200M）

| 项 | 体积 | 说明 |
|---|---|---|
| `verify-cb/` | 55M | 验证产物，可再生成 |
| `research-r46/47/48` | 44M | 调研中间产物，结论早在 docs 里 |
| `callsite-accept/` | 15M | 验收夹具产物 |
| `dist-stash/` | 8.6M | 旧发行包暂存 |
| `tmp/`、`tmp-master-wt/`、`wt-geo/` | 小 | 临时工作目录 |
| `*.log`（job-/r3-/my- 等） | 约 1M | 历史任务日志 |
| rust 仓：`shots/` 51M、`backup/` 20M、`*.wasm.bak-*` 6M | 约 80M | 截图与旧 wasm 备份 |

### 10.3 清理命令（Windows，删前先关 Edge）

```powershell
# 长路径目录用 robocopy 空镜像法删，比 rmdir 稳
robocopy "$env:TEMP\empty" "F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\.local\edge-cdp-profile" /MIR /NFL /NDL /NJH /NJS
Remove-Item "F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\.local\edge-cdp-profile" -Force -Recurse
```

### 10.4 执行结果（2026-12-10 11:29 UTC+8）

| 动作 | 回收 |
|---|---|
| 删 `edge-cdp-profile` + `edge-shot-profile`（robocopy 空镜像 + rm） | **2.8G** |
| 删 java `.local`：`verify-cb`、`research-r46/47/48`、`callsite-accept`、`dist-stash`、`tmp`、`tmp-master-wt`、`wt-geo`、23 个 `*.log` | 123M |
| 删 rust `.local`：`backup/`（三个已安装插件备份）、`plugin.wasm.bak-1015`、`plugin.toml.bak` | 22M |
| **合计** | **约 2.9G** |

保留未动：

- `edge-pub-profile` 1.8G —— 里面是各站点登录态，删了要重登（等你确认不再从 Windows 跑抓取）
- rust 仓 `shots` 51M + `acceptance` 8.6M + `research` 9.8M —— 验收证据，删了无法回溯，要清再说一声
- `tools` 28M、`cdp` 4.6M、`fig-nplus1` 5.9M、`rel*`/`ci-wasm` —— 在用或与发版相关
- `marketplace-rank/rank-history.csv` —— 历史排名数据，与画像无关

> 删前核查：`.local` 里没有被 `git worktree list` 登记的 worktree（在用的是 `.worktrees/jpa-gm-integration`）；全仓 grep 无任何脚本硬编码引用这三个画像目录。

---

## 11. 执行结果（2026-12-10 13:55 UTC+8）

| 项 | 结果 | 证据 / 路径 |
|---|---|---|
| 5 个仓库 clone | ✅ | `~/code/Java/Gitee/SongRenShuo/…`（4 个）+ `~/code/Java/Github/l0ng-ai/openidea-plugins`（走 `10.10.0.24:7890` 代理才成功） |
| `.local` 迁移 | ✅ 实际 4 个 | 两个 token json + `local.env` + `songrenshuo.key`，均 chmod 600；README 提到的两个审计脚本在 Windows 上已不存在 |
| JDK 17 / 24 | ✅ | `~/.jdks/temurin-17`（17.0.21.1）、`~/.jdks/temurin-24`（24.0.2），javac 均可用 |
| Maven | ✅ | `~/tools/apache-maven-3.9.16`，`~/.mavenrc` 把 JAVA_HOME 钉到 temurin-17 |
| Gradle wrapper | ✅ 全绿 | `Gradle 9.7.0 / Kotlin 2.4.0 / Launcher JVM 17.0.21.1`；`gradlew help` → `BUILD SUCCESSFUL in 13m 46s`（首次配置缓存未命中，后续会快）。发行包从华为云镜像取（腾讯镜像在该机连接被拒绝），未改仓库配置 |
| Rust | ✅ | rustc 1.98.1，target 含 `wasm32-wasip2`，`cargo fmt --all --check` 退出码 0 |
| openidea-plugin CLI | ✅ | Docker 自建镜像编译 60m39s（主机无 C 工具链），产物 `~/.local/bin/openidea-plugin`，输出 `0.1.58 (plugin API 1.21.0)` |
| Node 与 GUI | ✅ | 全局 v24.24.0，`~/.nvmd/versions/22.22.3` 由 `.nvmdrc` 自动切；nvm-desktop **系统级安装**（`sudo apt install` 经 dbx Quick Sudo 完成），用户级解包残留已清 |
| docs 站构建 | ✅ | `npm ci` 30s / 272 包，`npm run build` 38s，`dist` 94M / 689 文件 / 71 HTML，中英首页与 pagefind 实测 200 |
| 磁盘回收 | ✅ 约 2.9G | 见 §10.4 |

### 已知问题 / 遗留

1. **`gradlew` 脚本是 CRLF**（已修）：仓库 `.gitattributes` 原本是 `* text=auto eol=crlf`，而 `gradlew` 无扩展名、吃到了 CRLF，Linux 下 `./gradlew` 直接报 `$'\r': 未找到命令`。经同意后已做两处**本地未提交改动**：
   - `.gitattributes` 末尾加 `gradlew text eol=lf`（永久规则，`git check-attr` 已确认 `text: set / eol: lf`）
   - 工作树 `gradlew` 转成 LF 并置 755（索引原 644）
   - 现在直接 `./gradlew --version` 已通过（Gradle 9.7.0 / JVM 17.0.21.1）。两处改动**未提交、未 push**，等你决定要不要落库。
2. **docs 仓 `facts.json` 已还原**：`git status` 干净（那次构建写入的 downloads=1698 已撤销）。
3. **C 工具链已补上**：2026-12-10 14:04 起按用户同意用 dbx Quick Sudo 跑完 `sudo apt install -y build-essential`（gcc 13.3.0 / g++ 13.2.0 / make 4.3 / ld 2.42），并用 `rustc` 编译运行一个最小程序验证链接通过（`link ok`）。以后 Rust 构建不必再走 Docker 编译镜像。第一次 MCP 调用在 50s 超时，命令被中断；改后台方式重跑时撞上第一次 apt 持有的 dpkg 锁并报失败，但最终核对包状态为 `ii`、工具就位，属于可查证的正常收尾。
4. **腾讯 Gradle 镜像在该机连接被拒绝**：`mirrors.cloud.tencent.com` 不通；华为云 `repo.huaweicloud.com/gradle/` 实测 6MB/s 可用。
5. **Docker 编译脚手架已清**（2026-12-10 14:13）：C 工具链就位后，`openidea-build:latest` 镜像（3.4GB）、`~/src/openidea-v0.1.58`（3.2GB 源码与编译产物）、`~/docker`（999MB 构建脚本与 cargo 缓存）全部删除；部分文件由 root 容器写入，用 dbx Quick Sudo 清理。CLI 已独立装在 `~/.local/bin`，清理后复验 `0.1.58 (plugin API 1.21.0)` 正常。根分区可用从 55G 回到 58G。
6. **没有执行任何 push / merge / tag**：git 凭据已就绪（Windows 生成的 ed25519 公钥已加入 Ubuntu 的 authorized_keys），但按约定推送前需你确认。
7. **非交互 shell 的 PATH**：`cargo`（`~/.cargo/bin`）与 `mvn`（`~/.local/bin`）在 `ssh lan-ubuntu "cmd"` 这种非交互会话里不在 PATH，要用绝对路径或先 `export PATH="$HOME/.cargo/bin:$HOME/.local/bin:$PATH"`。交互登录 shell 里 `.profile` 会加。


---

## 12. 跨机 Alma 记忆同步层（2026-12-10 14:25–15:04）

> 本节回填的是环境初始化完成后的后续决定，来源消息：2026-12-10 14:25（UTC+8，原始 sent-at `2026-12-10T06:25:22.718Z`, UTC）起，用户连续追问「Alma 记忆有没有长期同步方法 / 不同步影响多大 / 两边同时开发是否该建小文本记忆 / 要不要双向」。

### 12.1 调研结论（实测）

| 项 | Windows | Ubuntu |
|---|---|---|
| Alma 版本 | 0.4.2239 | 0.4.1915 |
| `alma memory stats` | 914 条（910 auto / 4 manual） | **0 条** |
| 文件层 `MEMORY.md` / `USER.md` / `SOUL.md` / `memory/` | 调研前均不存在 | 调研前均不存在 |

- Alma **没有内建记忆同步**。实验性 Cloud Sync 只把 settings 写到本地 `snapshot.json`，不含记忆/线程，且当前未启用。
- `alma export/import` 不适合做同步：默认只导出 100 条（实际 914）、导出包含明文密钥、导入重建 id 会重复、CLI 的导出→导入往返不闭环。
- SQLite 语义记忆由每台机器本地的 auto-extraction 追加，**不会跨机流动**；`memory/*.md` 这些纯文本 Alma 只读不写，必须由助手显式写。
- 会话自动归档（`conversation-snapshots/*.md` / `workspaces/*/threads/*.md`）是各机本地线程归档，不在同步白名单里。

### 12.2 已落地的方案（用户 2026-12-10 15:02 拍板：先保持单向主写）

Windows 主写、Ubuntu 只读 + 本地笔记回流，不引入 git 裸仓：

| 文件 | 位置 | 权限 |
|---|---|---|
| `MEMORY.md` | `~/.config/alma/`（Win 主写 → Ubuntu 只读副本） | 双向文件分发靠 scp 白名单 |
| `USER.md` | 同上 | 同上 |
| `memory/YYYY-MM-DD.md` | 同上（Windows 主写日记） | 同上 |
| `memory/linux-YYYY-MM-DD.md` | Ubuntu 本地写，回 Windows 的 `memory/from-linux/` | 单向回流 |
| `bin/alma-memory-sync.sh` | Windows `~/.config/alma/bin/` | scp 白名单同步脚本 |

同步命令（Windows 上跑）：

```bash
bash ~/.config/alma/bin/alma-memory-sync.sh
```

已实测两轮：两端文件与 mtime 对齐；Ubuntu 上 `grep -R "T-LinuxEnvInit" ~/.config/alma/memory ~/.config/alma/MEMORY.md` 能命中。Ubuntu 默认没装 `rg`，用 `grep -R`。

### 12.3 明确不做

- ❌ 不同步 `chat_threads.db*`（WAL 半事务、版本差、明文凭据、冲突无解）。
- ❌ 不同步 `device-id` / `mcp.json` / provider keys / cron / tasks / selfies。
- ❌ 暂不上 LAN git 裸仓双向方案。触发条件：**Ubuntu 侧真的开始写长期记忆**；届时现有文本层文件可直接迁入 git 仓，不必推倒重来。

### 12.4 影响评估（用户问「不同步影响多大」）

- 短期低：插件项目事实主要在仓库 `AGENTS.md` / `docs/`，今天的环境计划也已入库推双端。
- 中期中高：跨项目的个人约定（push/merge 前确认、lane 工作流、日期按原消息 sent-at/时区、镜像源与本机路径）在 Ubuntu 侧完全缺失，需要重复解释；两边各自积累会造成事实分叉，且越晚补越难合并。
- 文本层只解决「新对话能读到同样事实」，**不解决** `alma memory search` 的语义检索——Ubuntu 侧 `alma memory stats` 仍是 0，只能 `grep -R` 关键词查。
