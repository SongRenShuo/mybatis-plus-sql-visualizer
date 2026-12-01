---
name: reference-nightly-dialect-transient-conn-refused
description: 夜间 CI dialect 腿「Connection refused」的判据与处置——磐维实例可能根本没故障，是 runner→宿主单口瞬态 RST；先核实例侧证据（容器未重启/conntrack/同宿主其他端口）再 rerun-failed-jobs，20261114 实测重触发即绿
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_4043a4bb-4569-4ef9-8e28-84e10cd22b20
---

2026-11-14 凌晨夜间全量 run `43526253002`（@ b5c26856c）dialect 腿红：`FAIL panwei_a 保留字扫描失败
27/108 个词: Connection to 103.36.220.245:26101 refused`（其余 3 实例全过）。子代理上服务器体检 + 重触发，
**9 分钟收口**（run attempt=2 success，通过 4/0/0/0，panwei_a 109 词全过）。

## 判据链（故障是不是实例宕机）

按序取证，任何一条成立就转向「瞬态」处置：

1. **失败形态**：「部分词拒连、部分词成功」（81 成功/27 拒）≠ 实例宕机（宕机应 108 全拒）；「全部判错/超时」才是实例问题。
2. **同宿主旁证**：同一宿主上另外 3 个矩阵实例（mysql84/pg16/gaussdb）同轮全过 ⇒ runner→宿主可达，拒连仅单口。
3. **容器证据**：`docker inspect` 看 `RestartCount`/`OOMKilled`/`StartedAt` 是否覆盖故障窗口；`docker logs --timestamps` 窗口内是否有 crash。
4. **宿主侧**：`ss -tlnp` 端口监听进程存活时间；journal/dmesg 无 conntrack 满/SYN flood（本轮 conntrack 实测 117/262144）。
5. **数据库水位**：`pg_stat_activity` vs `max_connections`——词级并行 4 worker（水位 9 / 上限 200），顶不满。
6. **本机探针**：`python -I` socket 连一下端口——故障次日已通 ⇒ 瞬态。

⇒ 本轮结论：容器全程未重启（StartedAt=11-12，RestartCount=0），是中间链路（云防火墙/conntrack 竞态）对
单口高并发突发的瞬时 RST。

## 处置

- 实例健康（含仅瞬态）→ 直接重触发，**不要先动服务器**：
  `POST /actions/runs/<run_id>/rerun-failed-jobs`（令牌读 `.local/github-token.json`，代理 7890；预期 201），
  dialect 腿单独重跑约 8 分钟；盯 conclusion 用 run API，最多重试 1 次。
- 实例确实不健康 → 按 [[db-env-provisioning skill]] §4.5 四层排查后重启对应容器。
- 若频率升高（非偶发）：考虑给 panwei_a 保留字扫描加连接级重试（代码改动，需另行授权）。

## 拓扑备忘（本轮修正过的认知）

- **103.36.220.245 = 「不大-北京-16G」**（ser845559442978），不是香港机；「不大-香港-4G」是 155.103.159.54（panweidb@155.103.159.54）。
- panwei_a（CI 矩阵里的 Oracle 兼容 A 模式）= 该宿主容器 `panweidb-ora`，端口映射 26101→17700；
  DBX 连接「不大 | PanWeiDB V3.0-S3.4.0 (A 模式/Oracle兼容)」。
- 该宿主还承载 CI 矩阵的 mysql84 / pg16 / gaussdb_kernel503 等实例（夜间 dialect 腿的外部矩阵）。

关联：[[project-a08-nightly-redpoint-20261110]]（夜间腿诊断面建设的来历）、[[reference-dbx-test-databases-inventory]]。
