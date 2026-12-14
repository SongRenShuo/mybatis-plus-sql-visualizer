---
name: reference-pev-test-db-instances-20261121
description: PEV 验收专用测试实例（20261121 部署）——PG16@25436（daocloud 镜像）+
  pev-mysql8@25901 的凭据与种子表；openGauss@26000 充 PG 被原版 pgjdbc sha256
  认证否决（勿再试）；docker 拉镜像镜像源选型
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_89603c38-9aa2-446d-aabe-f19632e9bc75
---

2026-11-21 为 PEV 六件 262 GUI 验收在「不大-北京-16G」靶机部署的专用实例（DBX 已登记 `PEV-PG16` id `9eb3179c-a8d3-4597-97b8-8d47195fad0f`）：

- **pev-pg16**：`postgres:16`（原生，tag 已打好）@ `103.36.220.245:25436/pev_test`，`pev`/`Xc3_pg16_2026`。种子表：`pev_big` 12000 行（有 idx_name+ANALYZE）、`pev_tiny` 5 行、`pev_stale` 9000 行**无 ANALYZE**（planner 估 1 行 → estimation 徽章豁免带天然用例）。DBX 直连验证过 `EXPLAIN (FORMAT JSON, VERBOSE)` 支持。
- **pev-mysql8**：`mysql:8.0-debian` @ 25901/pev_test，`pev`/`Xc3_mysqlpev_2026`（root `Xc3_root_pev_2026`）；`t_user` 10 万行（user_name 无索引 → MySQL EXPLAIN type=ALL 场景）。容器初始化约 30s，就绪探测用 `mysqladmin ping -h127.0.0.1`（容器内 socket 路径不通）。
- **openGauss@26000 充 PG 方案已否决勿再试**：sha256 认证与原版 pgjdbc 42.7.x 不兼容（IDE Test Connection 报 [28P01] Invalid username/password，DBX 自带驱动能连）；改 pg_hba 为 md5 + reload 后 DBX 也连不上（unexpected message）——已复原 sha256 并 reload，环境已还原。vanilla-pgjdbc 验收必须真 PG。

**Docker 拉镜像镜像源选型**：`docker.1ms.run` 拉 postgres:16 卡在尾层数分钟无进展；`docker.m.daocloud.io/library/postgres:16` 成功——优先 daocloud。

坑：DBX 的 SFTP 上传只允许 OS 临时目录（仓库 .local 文件要先 cp 到 %TEMP% 再传）；ssh_exec 有 ~30s 等待帽，慢命令一律 `ssh_run_bg` + `ssh_task_status`（但 nohup 缓冲会让 logPath 读数滞后，容器实态用 ssh_exec 直查 docker ps）。

关联 [[project-pev-impl-gui-acceptance-20261121]]、[[reference-pev-gui-acceptance-env-20261121]]、[[reference-dbx-test-databases-inventory]]。
