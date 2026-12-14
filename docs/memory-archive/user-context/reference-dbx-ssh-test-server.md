---
name: reference-dbx-ssh-test-server
description: DBX SSH 连接「不大-北京-16G」是本机之外的国产库安装靶机（Ubuntu 22.04 / 16C15G / 189G，2026-11-12 重装后 Docker 29.9.3）——`docker compose` v5.7.1 可用（旧独立 docker-compose 已不存在）、Docker Hub 直连不通但镜像源可用、无宝塔面板、ufw 未启用；端口分配与部署探针口径
metadata:
  node_type: memory
  type: reference
  originSessionId: session_75f77c740f8e46a14f3685d1bdad249e
---

# DBX SSH 测试服务器（不大-北京-16G）

用户 20261029 新增的一台远程靶机，明确用途＝「安装所需环境，例如缺少的数据库环境」。DBX 连接名 `不大-北京-16G`，**MCP 工具调用时 `dbx_connection` 传 `2af473a2-f9fc-4478-846a-4b5202d606c5`**。公网 IP **103.36.220.245**（服务器自身 `curl ifconfig.me` 实测），出口网卡 `eth0`。

## 机器实测事实（20261029 主控亲自跑，不必重探）

| 项 | 值 |
|---|---|
| OS / 架构 | Ubuntu 22.04 LTS，x86_64 |
| 资源 | 16 vCPU / 15G 内存（约 9G free）/ `/` 189G 可用（用了 5.7G） |
| Docker | **29.9.3**（2026-11-12 重装后；旧记录 28.0.0 已过期），data-root `/www/server/docker` |
| 初始状态 | **零容器、零镜像**（干净） |
| `sudo` | **免密可用** |
| 面板 | `/www/server/` 下只有 `buildx`/`compose`/`docker` 三个目录，**`/www/server/panel` 不存在 ⇒ 没有宝塔面板**（别按「宝塔机器」假设有面板服务要避让） |
| 防火墙（主机层） | `ufw` **inactive**、`iptables -L INPUT` 为 `policy ACCEPT` 且无规则 ⇒ 主机不拦；用户调的是**云平台安全组** |

## 两个会直接踩的坑

1. **`docker compose` 子命令现在是可用的**（2026-11-13 实测 `Docker Compose version v5.7.1`，Docker 29 自带），
   而旧的独立 **`docker-compose` 二进制已不存在**（`command not found`）——这条与 20261029 的旧记录**正好相反**，
   重装后的新事实。写脚本用 `docker compose`（带空格的子命令）。
2. **Docker Hub 直连断了**（`registry-1.docker.io/v2/` 返回 000），但 `/etc/docker/daemon.json` 里配了 6 个国内镜像源（`docker.gmssh.com` / `dockerhub.icu` / `register.librax.org` / `hub.rat.dev` / `docker-0.unsee.tech` / `docker-cf.registry.cyou`）。**但 compose/`docker pull` 走镜像源实测不可靠**：2026-11-13 发现 compose 尝试拉 canonical 名 `pingcap/tidb:v6.5.6` 时直接撞 `toomanyrequests: You have reached your unauthenticated pull rate limit`。可靠路径是轩辕专业版域（`docker.xuanyuan.run/<路径>`，见 db-env-provisioning skill §1 第 8 条）+ 拉完 `docker tag` 回 canonical 名。

## 工具用法约束

`mcp__dbx__dbx_ssh_ssh_exec` / `_sudo` **有约 15 秒等待上限**，超时后命令可能仍在远端跑。所以：**拉镜像、起数据库、等健康检查这类慢操作一律走 `dbx_ssh_ssh_run_bg`**（返回 taskId + 服务器侧 logPath），再用 `dbx_ssh_ssh_task_status` 轮询，**不要前台 sleep**。查 Docker Hub tag 要从**本地**用 `curl -x http://127.0.0.1:7890`（服务器上不通代理）。

## 端口分配（20261029 起）

| 端口 | 用途 | 容器名 | 内存上限 |
|---|---|---|---|
| **25866** | 瀚高 HighGo（容器内 5866，瀚高默认端口） | `xc3-highgo` | 3g |
| **25432** | 海量 Vastbase（容器内 5432） | `xc3-vastbase` | 4g |

避让 `5432 / 3306 / 5236 / 8080` 与 DBX smoke 清单的 200xx 段。16G 是共享资源，两族各限内存防互爆；容器一律 `--restart unless-stopped`（长期测试环境），启动命令原文要记进报告便于复跑。

## 关键约束：只能用社区镜像，证据档位要如实降级

瀚高与海量**都没有厂商官方 Docker 镜像**（Docker Hub 只有个人账号镜像，star ≤6）。所以从这台机器拿到的读数必须标注「**社区镜像引擎级**」+ 记录镜像 repo:tag 与 `docker image inspect` 的 Digest/ImageID，**不可写成「厂商引擎级」**；拿不到可运行镜像时如实写「未部署成功 + 原因」，不得编造读数。详见 [[reference-cn-db-driver-families]] 与 [[project-xc-dialects3-research]] 的证据档位口径。

**How to apply**：要给国产库加真机验证时先看这台机器（比等用户侧实例快）；动手前先读本文件的坑清单（**`docker compose` 带空格是现在唯一入口**、慢操作用 bg 工具）；部署报告一律写明镜像来源与 digest。13 个容器的声明式配方在 `dev-support/db-env/docker-compose.yml`（2026-11-13 落，仅适用于全新机器）。相关：[[reference-dbx-test-databases-inventory]]（DBX 在册的 smoke 库清单）、[[reference-dbx-mcp-oracle-verification]]。

## 20261031 增补：不是主流云 + GitHub 不通 + 备份现状

- **不在阿里云/腾讯云/华为云**：四个元数据端点（`100.100.100.200` / `metadata.tencentyun.com` / `169.254.169.254` 两种）全部空响应，DMI 是裸 `Red Hat KVM`，宿主另有 `/usr/local/bin/gmssh` 与 `/usr/local/bin/mofang-security`（服务商安全代理，每 5 分钟心跳上报）⇒ **中小 IDC VPS，没有控制台快照入口**。「数据易丢」的最可能根因是服务商生命周期，不是磁盘。用户 2026-10-31 的备份需求由此而来。
- **`github.com` 不通**（12s 超时），`api.github.com` 经本地代理也是 403（共享出口 IP 额度耗尽）；`downloads.rclone.org` 直连 200。apt 只有 rclone 1.53.3 / restic 0.12.1 / borg 1.2.0 这些老版本。
- **新版 restic 装法（已验证）**：本地经代理下 `restic_<ver>_linux_amd64.bz2` → DBX `dbx_ssh_sftp_upload`（**上限 16MB，且本地路径必须在系统临时目录内，仓库 `.local/` 路径会被拒**）→ 服务器 `bunzip2` + `chmod +x`。当前已落 `/root/.local/bin/restic` = **0.19.1**（`restic version` 实测）。`restic self-update` 走 GitHub，本机不可用，升级要原路重放。
- **无快照能力、永久使用**（用户 2026-10-31 确认）：该服务器**没有任何控制台快照**，账号无到期/欠费回收。
  ⇒ 没有「装坏了回滚」退路，唯一恢复手段是异地逻辑备份（restic + 七牛 `songsrv-backup`，见
  插件仓 `.agents/skills/srv-backup-restore/SKILL.md`、`docs/开发计划/20261031-2020-T-SrvBackup-...-开发计划.md`）。
- **七库逻辑导出通道全通**（容器内绝对路径）：MariaDB `/usr/bin/mysqldump`；HighGo `/opt/HighGo6.0.1-cluster/bin/pg_dump`；Vastbase `/home/omm/vbdata/install/vastbase/bin/pg_dump`；openGauss `/usr/local/opengauss/bin/gs_dump`；GaussDB `/opt/gaussdb/app/bin/gs_dump`；MSSQL `/opt/mssql-tools18/bin/sqlcmd`（**数据在容器写层、无挂载，只能 BACKUP DATABASE**）；OceanBase 用宿主 `mysqldump -u'xc3@test'`（必须带租户名）。
- **恢复侧工具同样在位**（20261031 实测）：HighGo `pg_restore`；Vastbase `pg_restore`+`gs_restore`；openGauss `gs_restore`；GaussDB `gs_restore`；MariaDB `/usr/bin/mysql`。备份/恢复的完整方案见 [[project-server-backup]]。

## 20261031 晚增补：备份链路已在这台机器上落位

- 备份体系：`/root/.local/bin/restic`（0.19.1）、`/etc/svbackup/{credentials,pass,db.env}`（600）、`/usr/local/bin/svbackup-{collect,run,notify}.sh`、`/var/backups/svbackup/{dumps,logs}`、`/etc/systemd/system/svbackup.{service,timer}` + `svbackup-alert@.service`；`svbackup.timer` 已 enable（每日 19:00 UTC ＝ 北京 03:00）。
- 远端仓库：七牛 Kodo 私有空间 `songsrv-backup`（华东-浙江 `cn-east-1`，S3 端点 `s3.cn-east-1.qiniucs.com`，restic 需 `-o s3.region=cn-east-1`）。
- 容器内端口（**别假设 5432**）：mariadb 3306 / highgo **5866** / vastbase 5432 / vastbase-b 5432 / opengauss 5432 / gaussdb 5432 / mssql 1433 / **oceanbase 2881**。
- 导出工具怪癖与 systemd 缺 HOME 等六个坑见 [[pitfall-cn-db-logical-dump-quirks]]。

## 20261110 增补：这台机器已连不上，另两台在役机都太小

- **`不大-北京-16G` 当前不可用**：DBX `dbx_ssh_ssh_exec` 报 `SSH connection failed … os error 10060`（连接超时，60s 内无应答）⇒ 与「整机离线待处置」一致，别把它当成可跑的靶机。
- 另两台存活机实测规格（同一轮 `uname/java/free` 读数）：
  | 连接 | OS / 核数 / 内存 | JDK | 备注 |
  |---|---|---|---|
  | `百度云`（`7316d8df…`） | Linux 5.4 / **2 核 / 3GB** | OpenJDK **17.0.15** | 系统盘 32G 可用 |
  | `不大-香港-4G`（`c7651ccb…`） | Ubuntu 22.04 / **4 核 / 3GB** | **无 java** | 无 Xvfb |
- **结论（20261110，回答「Linux 环境能否复现插件问题」时用）**：这两台内存只有 3GB，**跑不动本仓的平台测试沙盒**（单次平台测试 JVM 已要 1.5~2GB，再叠 IDE 索引），更别说 Linux IDE + Xvfb 的 runIde 沙盒。要 Linux 真机验证需自备 ≥16GB 机器或本地 WSL/虚拟机；当前服务器阵容不具备。

## 20261113 增补：机器恢复可达；整机重启暴露 gaussdb 三个坑（坑②已修）

- **机器恢复可达**（用户 20261113 确认，SSH 与 25900/26000/26101/25882 全部实测连通），解除 20261110 的「不可用」状态。20261112 晚整机重启过（uptime 11h+），容器因 `--restart unless-stopped` 自动拉起。
- **坑①：gaussdb 容器的库进程不随容器自启**——容器 Cmd 只有 `tail -f /dev/null`（无 entrypoint 启库），本次重启后是人工 `gs_ctl` 起的。下次重启后若容器 Up 但库不在，进容器手工起：
  `docker exec -u omm xc3-gaussdb-kernel503 bash -lc 'export LD_LIBRARY_PATH=/opt/gaussdb/app/lib:$LD_LIBRARY_PATH; gs_ctl start -D /home/omm/probe/data'`。**不带 LD_LIBRARY_PATH 会报 `libpq.so.5.5` / `libcjson.so.1` 缺失**（gs_ctl/gsql 同病）。
- **坑②（20261113 已修）**：gaussdb 曾只听 `127.0.0.1:5432`（`postgresql.conf` 的 `listen_addresses` 是注释默认值），外部经 docker DNAT 直达容器 IP 必然 refused。已改 `listen_addresses = '*'`（备份 `*.bak-20261113`）。改配置时**引号必须真落盘**：跨层拼命令被 shell 吃掉引号后落成无引号的 `listen_addresses = *`，openGauss 直接拒启（本次当场踩到，靠回读抓到）。
- **坑④（20261113 已修，是 dialect 红的最终根因）**：三套配置的 `pg_hba.conf` **都只放行容器网段**（`127.0.0.1/32`、`::1/128`、`172.17.0.0/16`），而 DNAT 进来的外部连接源 IP 是**真实公网客户端地址**，匹配不到任何规则 ⇒ 握手期被拒。DBX/CI 看到的症状是 `os error 10054 远程主机强迫关闭了一个现有的连接`，pgjdbc 报 `The connection attempt failed.`（不是 `Connection refused`——refused 是 TCP 层，这个是认证层）。修法：三个实例各追加 `host all all 0.0.0.0/0 sha256` + `::/0 sha256`（口令认证、不放开 trust），`gs_ctl reload` 即生效（**改 hba 不用重启**，不会打断正在跑的真机矩阵）。验证：DBX 从本机连 gaussdb 539ms / panwei A 984ms 成功。
- **排障顺序（下次 dialect 红照这个走）**：① 宿主 `ss -tlnp | grep <port>` 看 docker-proxy → ② `nft list chain ip nat DOCKER` 核 DNAT 目标与容器实际 IP 是否一致 → ③ 容器内 `ss -tln` 看库监听地址（`127.0.0.1` vs `0.0.0.0`）→ ④ `pg_hba.conf` 是否有覆盖外部源的规则。前两层坏＝refused，后两层坏＝握手失败/超时。
- **坑③（在册未修）**：panwei 两容器把容器 IP 钉死在配置里（`listen_addresses='localhost,172.17.0.4'` + hba `172.17.0.4/32 sha256`），重启后容器 IP 一变就复现同款 refused；gaussdb 已改 `'*'`+网段写法不受影响。xc3-mysql8(25900)/xc3-opengauss(26000) 正常。
- 修复验证口径：容器内 `gsql -h <容器IP> -p5432 -U xc3 -d xc3_test` 登录成功 → 本机探 25882 OPEN → dispatch 夜间看 dialect 腿（run 43335074790）。

