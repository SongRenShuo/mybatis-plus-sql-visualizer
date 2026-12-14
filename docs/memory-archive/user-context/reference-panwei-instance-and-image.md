---
name: reference-panwei-instance-and-image
description: 磐维 PanWeiDB 真机实例（第三方重打包镜像；北京机 A/B 两实例 + 香港机 A 档实例；端口/凭据/DBX/安装器补丁与 6 条香港机新坑、宿主内存闸门）——20261106 与 20261110 两次部署实测可用
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_33620d7f-a4ec-4f92-8fbe-dcd146afc43f
---

# 磐维 PanWeiDB 真机（20261106 部署，测试服务器 103.36.220.245）

> **现役目标＝北京（2026-11-13 用户令：「磐维 profile 迁香港 回退下吧，现在都用北京的了」）**：
> 香港那套（155.103.159.54:26201）只是北京不可用期间的过渡，**迁移已回退**——demo 的
> `mybatis-plus-demo/src/main/resources/application-panwei.yml` 已 `git checkout` 回北京版本
> （`103.36.220.245:26101` / 容器 `panweidb-ora`），那笔把 URL 与真实口令改成香港的改动**没有提交**、
> 连 `.bak` 一起清掉了。以后再要连磐维，默认走北京实例；香港实例的端口/凭据仅作备查。

**没有官方镜像**：Docker Hub（`panweidb`/`panwei`/`磐维` 全 0，对照 `opengauss` 111 条证明接口正常）、quay 空、ghcr 未取到、阿里云/华为云/腾讯 registry 需鉴权。唯一命中：**`registry.cn-shenzhen.aliyuncs.com/shine_fei/panweidb:3.4.0`**（个人命名空间**重打包**，2.9GB，内含 `PanWeiDB_V3.0-S3.4.0_B01` 安装包；`gs_install`/`pwadmin`/`pwaudit` 是真厂商产物指纹 ⇒ 判「真包+非官方分发」）。

| 实例 | 端口 | 兼容档 | 备注 |
|---|---|---|---|
| `panweidb-ora` | 26101→17700 | `datcompatibility=A`（Oracle） | `select dummy from dual` → X；demo schema 灌进 `panweidb` 与 `postgres` 两库（58/0） |
| `panweidb-test` | 26100→17700 | `datcompatibility=B`（MySQL） | **未灌 demo schema**（public 只有 `pw_login_info`/`pw_probe`） |

- 凭据 `pwadmin` / `Panwei@2026`（超管 `omm` 本地 trust）；DBX 已登记（A `c571fb15…`、B `d2ae303a…`）；台账 `.local/test-databases.md`（不入库）。
- `version()` 两实例一致报 `PostgreSQL 9.2.4 on x86_64-pc-linux-gnu, compiled by g++ (GCC) 7.3.0, 64-bit`（openGauss 系沿用该串，不代表内核版本）。
- **兼容档是安装期参数**：3.4.0 的 `CREATE DATABASE` 没有 `DBCOMPATIBILITY` 选项 → A/B 必须两个实例。

## 三处安装器补丁（镜像在本宿主原本起不来）

1. CPU 预检过严（要求 `avx`+`rdtscp`，本机 QEMU vCPU 全无）——绕过预检后 initdb 与引擎完全正常，是门槛不是依赖。
2. `checkDockerEnv()` 在 cgroup v2 恒假（grep cgroup v1 的 `^1:`）→ 9 组（10 个调用行）「容器内可容忍」分支失效，卡 `network-scripts`（GAUSS-51400）与 `ethtool -g eth0`（GAUSS-50612）。
3. `listen_addresses` 绑死安装期容器 IP，重启换 IP 起不来 → `/root/run.sh` 按当前 IP 重写（实测重启自愈、数据完好）。

补丁落地：`dev-support/db-lab/patch-panweidb-image.sh`（516 行、幂等、纯 ASCII、`.orig` 只写一次、`os.replace` 保持 omm:dbgrp 权限）；定型镜像 `panweidb:3.4.0-pwfix`（3.39GB）。**边界**：`docker commit` 不抓挂载卷，①② 落在 `<soft>` 树（就是 `/database` 卷里）→ pwfix 只固化了 ③ 与 ②b；**换新卷仍要跑一次脚本补 ①②**。

**cgroup 判据（下次遇 cgroup v2 宿主）**：在待安装容器内 `sh -c 'head -1 /proc/self/cgroup; grep -rln "checkDockerEnv" / | head'`，首行 `0::/` 且命中即高危；补丁首选改探测函数（加 `/.dockerenv` 判定），只补 `mkdir /etc/sysconfig/network-scripts` 挡不住 ethtool 那条。**普适面是 openGauss-OM（gspylib）血统安装器**：海量 Vastbase `Common.py:2427` 与磐维逐字相同、openGauss-OM 上游 master 同款；GaussDB 503 / 瀚高 / openGauss 运行镜像无此函数（负证据）。

## 资源闸门

宿主 16GB / 11 个既有容器，起完两实例后 `available` 只剩约 **966MB**（后一度 923MB）；`max_process_memory` 压到引擎下限、`shared_buffers` 1GB→256MB。**再上实例前必须先腾内存**；禁 pull 大镜像/禁 prune/禁停别人的容器。

## 香港机实例（20261110 部署，4G 小内存宿主）

北京机不可用期间按 `db-env-provisioning` skill 在 **不大-香港-4G（155.103.159.54，4C/3.8G）** 新起一套：

| 项 | 值 |
|---|---|
| 容器 / 镜像 | `panweidb-hk-ora` / `registry.cn-shenzhen.aliyuncs.com/shine_fei/panweidb:3.4.0@sha256:18ecce711e55…6df6d`（同一第三方重打包源，包内 `PanWeiDB_V3.0-S3.4.0_B01`，4.96GB） |
| 端口 / 库 / 凭据 | `26201 → 17700`；库 `panweidb`；`pwadmin` / `PwHK@2026#Aq7x`（超管 `omm` 本地 trust 无口令） |
| 兼容档 | `datcompatibility=A`（Oracle 兼容，用户现场形态）；四个库全 A 档 |
| 限额 / 参数 | `--memory=1536M`、`--shm-size=1g`、`--privileged`、`--hostname pdb`、`--restart unless-stopped`；`shared_buffers=384MB`、`cstore_buffers=128MB`、`bulk_write_ring_size=512MB`、`max_connections=200` |
| 卷 | `/www/panweidb-hk-ora/data:/database` |
| 验收 | `cluster_state Normal`、`select dummy from dual`→X、建表→INSERT→SELECT 三句通、稳态 470~500MB / 上限 1.5G、部署期 0 OOM |
| demo schema | **2026-11-10 才补灌**（部署时漏了这步，表现为「数据库好像没初始化」）：`schema-gaussdb.sql` 11 张业务表 + 种子，`panweidb` 与 `postgres` 两库各一遍（`ON_ERROR_STOP=1` 无错，140ms / 163ms）；灌后 public 共 16 表（11 业务 + 5 原位探针）；种子行 user 4 / role 3 / department 3 / t_order 4 / sys_config 3 / user_role 1 / wkfl_proc 3 / wkfl_task 5 / wkfl_solicit 1 / core_apply_duties 2 / t_mixed_profile 0 |

**六条新坑（与本机 16G 北京机不同的部分）**：

1. **不需要 CPU 预检补丁**：香港是真 Xeon（avx/avx2/sse4_1/sse4_2/popcnt 全有），`check_cpu_instructions` 天然通过；cgroup v2 补丁仍必打。
2. **`dev-support/db-lab/patch-panweidb-image.sh` 在「全指令集宿主」上必然失败**：它第 1 步的反向探针要求「pristine 版必须抛异常」，CPU 全有就不抛 ⇒ `set -e` 在补丁前中止。绕行＝宿主机侧离线改写（只做 patch 2/2b）。
3. **`--hostname pdb` 必须显式给**：`run.sh` 只在安装分支 `hostnamectl set-hostname`，容器重启 hostname 回容器 ID ⇒ `gs_om` 走 SSH 分支报 `GAUSS-51652`（`gs_ctl query` 仍是 Normal，极易误判）。
4. **`/home/omm/.Panwei` 在容器层**（`gs_preinstall` 写的），重建容器即丢 ⇒ `gs_ctl: command not found`、库不自启。补回四项之外还必须 `GAUSS_ENV=2`、`GS_CLUSTER_NAME=panweidb`、`PGDATA=/database/panweidb/data`、`PGPORT=17700`（缺 `-D` 参数时靠它，否则 gsql 连 5432）。
5. **发布端口连进来的源地址是 `172.17.0.1`**，镜像自带 pg_hba 只放行 `127.0.0.1`/`172.17.0.2` ⇒ 报 `no pg_hba.conf entry for host "172.17.0.1"`；追加 `host all all 0.0.0.0/0 sha256` 后 reload。
6. `gs_guc` 会 warn「2 处 `max_connections` 只改最后一行」——按 skill 用 `pg_settings` 复核生效行。

**灌数据的权限与验证口径（20261110 实测）**：`pwadmin` 在本机是超管、且是 `public` 的 owner（`has_database_privilege=true` / `has_schema_privilege('public','CREATE')=true`）⇒ 直接建表即可，不必再走 openGauss 族那套 `GRANT CREATE, USAGE ON SCHEMA public`。验中文用 `hex()` 钉死（`e7aea1e79086e59198`＝管理员，**hex 输出是小写**，拿大写串比对会假红）；Oracle 兼容面顺带验 `rownum` 分页能跑。

**未同步的坐标**：`.local/dialect-external-matrix*.properties` 里 `panwei_a` 仍写北京 `103.36.220.245:26101`、`panwei_b` 写 `26100`——香港只有 A 档实例，要跑 `dialectExternalVerify` 必须先把 `panwei_a` 改指 `155.103.159.54:26201`（口令换 `PwHK@2026#Aq7x`），`panwei_b` 标「暂不可用」而不是臆造新地址。跑 demo 不受影响：`application-panwei.yml` 早已是香港坐标。

**DBX 登记**：参数＝分组 `Song`、名称 `不大-香港 | PanWeiDB V3.0-S3.4.0 (A 模式/Oracle兼容)`、类型 `opengauss`、
host `155.103.159.54` / port `26201` / db `panweidb` / `pwadmin` / `PwHK@2026#Aq7x`。
20261110 用户已授权「在 DBX 新建一下连接信息」，交部署子智能体执行 `dbx_add_connection`；
新连接默认 `CONNECTION_OUT_OF_SCOPE`，**MCP 白名单仍需用户放行**才能用工具查。台账在 `.local/test-databases.md` 与 `.local/db-env-instances.tsv`（均不入库）。

## 跑 demo 的方式

demo 仓 `mybatis-plus-demo` 的 `application-panwei.yml`（profile `panwei`）+ `application-panwei-gaussdb.yml`（profile `panwei-gaussdb`，同驱动连 GaussDB）；驱动版本由 `${panweidb.version}` 属性控制（默认 2.0.0，`-Dpanweidb.version=1.0.0` 回验 V1）；驱动 jar 在 `database-lab/vendor/drivers/`，需 `mvn install:install-file` 进本机仓库。假 IDE 探针用法见 `dev-support/e2e-fake-ide/README.md`「换驱动/换库」节。

**迁到香港实例的改法（20261110 用户口径）**：只改 `mybatis-plus-demo` 模块里命中 `103.36.220.245` / `panweidb`
的配置（`application*.yml|properties` 与数据源片段）；**旧值一律注释保留、不删**，并在**同目录**留一份
`<原文件名>.bak-20261110-hk` 完整备份；A 模式 url 换 `jdbc:panweidb://155.103.159.54:26201/panweidb`。
**B 模式（旧 26100）香港没有对应实例**——把该 profile 的 url 注释掉并注明「暂不可用」，不要臆造新地址；
其它库（MySQL/达梦等）连接信息不动、驱动坐标不动。

## CI 外部矩阵的 panwei_a 与「瞬态拒连」判据（20261114 夜间红腿处置实证）

- CI `.local/dialect-external-matrix*.properties` 的 `panwei_a`＝北京 `103.36.220.245:26101`（容器 `panweidb-ora`，26101→17700）——**已实测确认在「不大-北京-16G」宿主上**（出口 IP 双向核实）；香港机是 `155.103.159.54`，别再猜错归属。
- **「部分词拒连」≠实例宕机**：20261113 夜间 run 43526253002 形态＝保留字扫描 81 词成功、27 词 `Connection refused`，同宿主其它端口同时正常；容器 `RestartCount=0`、`OOMKilled=false`、日志空、conntrack 117/262144、journal 只有爆破噪音 ⇒ 是中间链路（云防火墙/conntrack 竞态）对单端口高并发突发的瞬时 RST。判据：**port 现在通 + 容器没重启过 = 瞬态，直接 rerun-failed-jobs 重触发即可**（实测 attempt=2 success，通过 4/0/0/0，panwei_a 109 词全过）。
- 容量余量：`max_connections=200`、实测水位 9，词级并行 4 worker 远顶不满，无需调参。若拒连频率升高再考虑给扫描加连接级重试（代码改动，先登记）。

相关：[[reference-cn-db-driver-families]]、[[reference-test-server-port-and-dbx-policy]]、[[project-ibatis-panwei-20261106]]。