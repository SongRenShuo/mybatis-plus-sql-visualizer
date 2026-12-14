---
name: reference-vastbase-fd-watchdog-20261130
description: Vastbase 两台 11-24 fd 耗尽事故（A 活锁刷 7.9G 日志 / B checkpoint PANIC 静默 6 天）与修复配方
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

测试服务器 `103.36.220.245` 上 `xc3-vastbase`（25432，A/Oracle 模式）与 `xc3-vastbase-b`（25433，B/MySQL 模式）
在 2026-11-24 因**文件描述符耗尽**出事，2026-11-30 修复：

- **A 活锁**：`out of file descriptors: Too many open files; release and retry` 每秒上百行 → 日志刷到 **7.9GB**
  → postmaster 不再 `comm_accept()`：**端口可连、任何 SQL 30 秒无响应**、连容器内本地 socket 的 `vsql` 也挂。
- **B 静默死亡**：checkpoint 在 `pg_logical/replorigin_checkpoint.tmp` 上 **PANIC** 退出；容器 PID1 是
  entrypoint 末尾的 `tail -f /dev/null`，**引擎死了容器照样 Up 了 6 天**，连接才被拒。
- 根因：镜像 `nofile` 软限 1024，引擎按 `max_files_per_process=1000` 要 fd；entrypoint 里
  `ulimit -n 1000000` 超硬限 524288 必然失败（日志有 `cannot modify limit: Operation not permitted`）。
  **不是内存**：`OOMKilled=false`、cgroup `oom_kill 0`、宿主 dmesg 无 OOM，实际只占 0.5G。

**排障判据**：「容器 Up + 端口可连 + SQL 无响应」→ 查 `out of file descriptors` 与 `pg_log` 体积；
「连接被拒」→ 先 `ps` 看容器里有没有引擎进程（**容器 Up ≠ 库活着**）。

**别踩的坑（2026-11-30 我自己踩了）**：**引擎的 fd 上限取决于「谁把它启起来」**——`docker exec` 拿到的
nofile 软限是 **1024**（硬限 524288），在 exec 的 shell 里跑 `gs_ctl start` 就等于把 fd 事故重新造一遍
（启动日志 `max_safe_fds = 999`）。要么 `docker restart` 让 entrypoint 去启（它先 `ulimit -n $(ulimit -Hn)`），
要么在 exec 里先 `ulimit -n 524288` 再 start。另一个坑：**`gs_guc` 是追加写入**，同名参数会堆在文件末尾
（最后一处生效），连改两次会留下 `max_process_memory = 2GB` 与 `= 4GB` 并存的迷惑行，改完必须
`grep -nE "^max_process_memory|^cstore_buffers|^work_mem"` 核一遍。

**内存口径（2026-11-30 拍板）**：引擎对 `max_process_memory` 有硬下限公式
`> 2GB + cstore_buffers + shared_buffers + preserved`，实测最低只能给 **4GB**（把 cstore 512→128MB 后地板
≈3495MB）；cgroup 定 **2560m**（原 1536m/1024m 与引擎天花板严重错配），实测常驻仍 ~0.5GB。
`work_mem` 64→32MB。cgroup 与天花板之间的残余差额由 watchdog 兜底（OOM 杀 → 60s 内拉起）。

**已修**：`dev-support/db-env/docker-compose.yml` 两台加 `ulimits.nofile 524288/524288`（且 `mem_limit` 已改
2560m）；`postgresql.conf` 的 `max_files_per_process=40960` + `max_process_memory=4GB` +
`cstore_buffers=128MB` + `work_mem=32MB`（bind mount，重建保留）；容器内 entrypoint 把
`ulimit -n 1000000` 改成 `$(ulimit -Hn)` 并在 `gs_ctl start` 后拉起 `watchdog.sh`（**仅可写层，重建会丢**）。
watchdog 60 秒一轮：进程缺失 → `gs_ctl start`；连续 3 次 `select 1` 超时 → `stop -m immediate` + `start`；
实测 `kill -9` 引擎后 55 秒自愈。重建清单与残留（容器内存上限 vs 引擎 `max_process_memory` 12G）见
`dev-support/db-env/README.md` §七。

**别踩**：`docker restart` 不把 SIGTERM 传给引擎，引擎是被 SIGKILL 后走崩溃恢复（`gs_ctl` 日志没有
`gs_ctl stopped` 行），排障时别当成干净关机。探针验证用**临时表**（只要 TEMP 权限），见
[[project-emit-residual-round2-20261130]] 里的 D308。

**已固化**：整套排障/修复/反推内存公式的作业法写进 `.agents/skills/db-env-provisioning/SKILL.md` §2.6
（`41f9f97c4`，2026-11-30），含「容器 Up ≠ 库活着」两种形态判据、三件套修复顺序、三个坑（exec 里启引擎
会重造 fd 事故、gs_guc 追加重复行、别 grep 整个 pg_log）与临时表探针。A 那台 7.9G 日志已删
（8,438,915,509 字节，磁盘 113G→121G），事故读数留在 `dev-support/db-env/README.md` §七。