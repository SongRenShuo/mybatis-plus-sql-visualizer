---
name: project-server-backup
description: T-SrvBackup 测试服务器免费自动备份——已全链路落地并跑通（restic 0.19.1 + 七牛 Kodo 私有空间 songsrv-backup + 自动发现采集脚本 + systemd timer）；剩告警令牌待部署后台与恢复演练
metadata:
  node_type: memory
  type: project
  originSessionId: sess_f96affc8-605a-44a1-b17b-c0401b5221f4
---

# T-SrvBackup 测试服务器免费自动备份（20261031 立项，当日跑通）

靶机「不大-北京-16G」很容易丢数据（非主流云、7 天 16.7 万次 SSH 拒绝口令），用户要一套免费、定时、自动的备份。三路子智能体并行调研 + 主控 DBX MCP 实测后定案并**当日实施完毕**。

## 定案与实测数字

- **方案**：`restic 0.19.1`（`/root/.local/bin/restic`）+ 七牛 Kodo 私有空间 **`songsrv-backup`（华东-浙江 / cn-east-1）** + systemd timer 每日 19:00 UTC（＝北京 03:00）。
- **数据面**：35G 账面里真数据 **17~19G**（大头＝8G 镜像 + 12G OceanBase 安装目录）；压缩比 Vastbase≈12:1、OceanBase≈7.5:1 ⇒ 仓库预计 2~5G，落在 10GB 额度内。
- **首轮实测**：8 个库全部导出成功（mariadb 1.5K / highgo 4.3K / vastbase A 6.2K / B 3.7K / opengauss 935B / gaussdb 26K / mssql 549K / oceanbase 9.4K）+ meta 22K；restic 仓库 **1.16MB**，`systemctl start svbackup.service` → `rc=0`。
- **备份内容**：逻辑导出（**不压缩**，压缩交给 restic，否则跨天去重失效）+ 配置/启动脚本 + `docker images --digests` + `docker inspect` 全量 JSON（**不备镜像本体**，靠 digest 重拉）。

## 自动发现设计（用户拍板「定」）

`svbackup-collect.sh` 用 `docker ps` 枚举容器 → 按**镜像名匹配引擎族**（mysql/mariadb/oceanbase/tidb/percona、postgres/opengauss/gaussdb/vastbase/highgo/kingbase/dm、mssql）→ 各族走原生导出；**未知镜像 → 挂载点打 tar.zst + 告警**（新增同类环境零改动，引入全新引擎才需补分支）。库名靠枚举（`show databases` / `pg_database` / `sys.databases`），不再写死 `xc3_test`。

**非数据库容器**：同样落 `*)` 分支做挂载点 tar；恢复＝解包回挂载点 + `docker start`，配 `docker-inspect.json` + digest 清单重建。限制：Redis/Mongo 这类不能靠文件级热拷（以后补 `BGSAVE`/`mongodump` 分支）。

## 服务器侧落位

- 凭据：`/etc/svbackup/{credentials,pass,db.env}`（600）；**仓库口令与 AK/SK 只在服务器上，不进记忆不进仓库**（口令须用户离线另存一份）。
- 脚本：`/usr/local/bin/svbackup-{collect,run,notify}.sh`；`run` 流程＝采集→上传（`--limit-upload 3000`）→`forget --keep-last 7 --prune --max-repack-size 2G`→**9GB 容量闸门**（超限先收紧到 3 份，仍超则中止并告警，绝不产生扣费）。
- 单元：`/etc/systemd/system/svbackup.{service,timer}` + `svbackup-alert@.service`；timer 已 enable。

## 剩余动作

1. **告警接法 A（用户拍板）**：复用管理后台通知能力，见 [[project-admin-alert-token]]——代码已实现、**待用户授权 `wrangler deploy`**；令牌写入 `/etc/svbackup/notify-token` 后 `svbackup-notify.sh` 自动生效（未配置时静默跳过、`rc=0`）。
2. 首次恢复演练（V-B4）与整机重建演练（V-B6）。
3. 用户侧确认购买面板有无自助快照、到期日与欠费规则（机器侧验不出来）。

## 交付物

- `docs/调研报告/20261031-2020-测试服务器免费自动备份方案-调研报告.md`（§2.5 无硬配额开关、§3.4 三道闸、§5 恢复全章）
- `docs/开发计划/20261031-2020-T-SrvBackup-测试服务器免费自动备份落地-开发计划.md`（P0~P5 + V-B1~B7，运维域独立编号 BK-n，**不占** D/V/O/R 台账；§六 已回填六条部署期踩坑）
- 三路子调研原文在 `.local/backup-research/`（gitignored）

## 七牛控制台实操事实（20261031 亲自走完一遍）

1. **未实名时「私有」权限是禁用的**，只能建公开空间 ⇒ 实名认证是前置硬门槛（免费额度也只对实名用户开放）。
2. **华东-浙江2（`cn-east-2`）已停止新建**，控制台原文「该区域已转存量运营」⇒ 新空间只能落 **华东-浙江（`cn-east-1`）**。
3. **空间名全局唯一**：`sv-backup` 被别人占用，最终用 `songsrv-backup`。
4. **已存在的 SecretKey 在页面上永远只显示星号**（服务端不下发明文）⇒ 老密钥取不回；新建一对会消耗「账号最多两对」的名额，且新建需短信身份验证。本次靠点「眼睛」后旧行的 SK 反而渲染成了明文才取到。
5. 空间创建后会送一个 **30 天测试域名**（只影响 HTTP 直链，不影响 S3 API 备份）。

**Why**：这台机器不在主流云上（无控制台快照）+ 服务商有 root 级 agent + 暴力破解量极大 ⇒ 必须按「主机可能已失守、服务商可能跑路」设计：逻辑 dump、最小权限凭据、口令离线、恢复能脱离本机。

**How to apply**：改脚本前先读 [[pitfall-cn-db-logical-dump-quirks]]（各引擎导出工具的怪癖）；容量与滚动策略见 [[pitfall-object-storage-quota-and-restic-lifecycle]]；服务器事实见 [[reference-dbx-ssh-test-server]]。别把七牛额度写成「永久免费」（官方只写 0-10GB、无到期日、未书面承诺）。

## 20261101 补：七牛 AK/SK 本地副本（openget 项目取回）

openget 波次 1 需要七牛真实集成，AK/SK 已从服务器 `/etc/svbackup/credentials` 取回本地副本：插件仓 **`.local/qiniu-keys.env`**（gitignored；字段 QINIU_ACCESS_KEY / QINIU_SECRET_KEY / QINIU_REGION=cn-east-1 / QINIU_S3_ENDPOINT，由 AWS_* 直搬；解析脚本 `.local/openget-wave05/qiniu-keys/transform_qiniu_keys.py` 可复用）。服务器原文件零改动。纪律不变：密钥值仍不进记忆不进仓库；SK 服务端永不回显、账号最多两对，本地副本丢失只能用脚本从服务器再取。
