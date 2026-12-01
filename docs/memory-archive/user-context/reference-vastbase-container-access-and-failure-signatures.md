---
name: reference-vastbase-container-access-and-failure-signatures
description: 测试服务器两台 Vastbase 容器的 CLI 入口、两种「引擎坏掉」的故障形态与修法口径
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_275b6de1-81ba-4309-aa51-c1c41a815ae9
---

测试服务器（`103.36.220.245`，SSH 连接 DBX `2af473a2-f9fc-4478-846a-4b5202d606c5`）上两台 Vastbase G100：

| 容器 | 宿主端口 | 模式 | 库 / 用户 | DBX 连接 id |
|---|---|---|---|---|
| `xc3-vastbase` | 25432 | A（Oracle 兼容） | `xc3_test` / `xc3` | `f7d36534-cb6f-4b82-966b-e430e2579be9` |
| `xc3-vastbase-b` | 25433 | B（MySQL 兼容） | `xc3_test` / `xc3` | `0a2ebaa8-a113-499d-86e9-861882f3dcab` |

**容器内怎么连**（踩过才找到，别再试 psql）：容器 PATH 里**没有** `psql`/`vsql`，客户端在
`/home/omm/vbdata/install/vastbase/bin/vsql`（引擎二进制同目录的 `vastbase`）；`vsql` **不认 `-w`**，
必须 `-h 127.0.0.1 -p 5432` + `PGPASSWORD=$GSPASSWORD`（容器 env 有 `GSPASSWORD` / `GS_USERNAME=xc3`），
否则会挂在密码提示上直到超时。数据目录 `/home/omm/vbdata`，入口脚本 `/entrypoint.sh`，
主进程是 `/bin/bash /entrypoint.sh`。

**两种「引擎坏了」的形态**（2026-11-30 实测，都表现为「容器 Up 但用不了」）：

- **A 模式挂死**：容器 Up、端口 TCP 可连，但**任何 SQL 30 秒无响应**，连容器内本地 socket 的 vsql 也挂；
  引擎进程还在（`ps` 可见，STAT `Ssl`，12 天累计 CPU 20:32 小时）。
- **B 模式引擎未运行**：容器 Up，但**引擎进程根本不存在**（只剩 entrypoint/sshd/crond）→ 客户端
  `connection refused`。要查它的 entrypoint 是不是「引擎起失败就静默退出」。

**处置口径**：`docker restart` 能立刻恢复（重启后引擎正常拉起、临时表探针通过），但那是**临时处置**，
根因未明。可疑点：宿主只有 16G，上面压着 panweidb×2 / oceanbase / mariadb / dm8 / gaussdb /
kingbase / sqlserver 等一堆容器，而 A 模式启动日志写的是
`shared memory 971 Mbytes, memory context 10804 Mbytes, max process memory 12288 Mbytes`。
**用户口径（2026-11-30）**：引擎真的坏了就**派子智能体查根因修好**，不要只重启绕过——
修的时候先取证（`docker events` 的 OOMKill、宿主 `dmesg`、`/home/omm/vbdata/pg_log`、`docker logs`、
两台 entrypoint 的差异），改配置要落持久位置（改前 `cp` 备份并记旧值→新值），验收做冷重启 +
3~5 分钟稳定性观察。

相关：[[reference-test-server-port-and-dbx-policy]]、[[reference-dbx-ssh-test-server]]、
[[project-emit-residual-round2-20261130]]（D308 用临时表在 A/B 两模式验出 `DELETE`/`UPDATE ... LIMIT` 语义）。
