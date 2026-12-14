---
name: pitfall-agent-capture-e2e-probe-too-fast
description: 增强捕获 E2E 载荷跑完立刻退出会读到 EVENT=0 假阴性——agent 发送循环异步 flush，需留 6s；附装置用法
metadata:
  node_type: memory
  type: project
  originSessionId: sess_77c4d0ef-5171-4662-a185-3b0b523b7768
---

用 `dev-support/agent-capture-repro` 判「某方言的增强捕获通不通」时，第一轮 TiDB 读到 **EVENT=0**，
差点判成「捕获不工作」。真因是**载荷进程跑完立即退出，agent 发送循环还没 flush**；给载荷尾部加
`Thread.sleep(6000)` 后同一条链读到 **7 条 EVENT**。

**判据**：先分清「HELLO/CONFIG_ACK 到了但 EVENT=0」与「连 HELLO 都没有」。前者优先怀疑进程退出竞态，
后者才查织入/配置。

## 装置用法（2026-11-18 实测）

- 接收端：`python fake_receiver.py <port> <logfile> [release_after_seconds]` —— **三个都是位置参数**，
  写成 `--release-after` 会 `ValueError` 直接挂。判定看日志里的
  `CONN #1 CLOSED frames={'EVENT': N, ...}`，别拿 `grep -c EVENT`（摘要行里含 `'EVENT': 0` 会假计数）。
- 载荷：新增 `dev-support/agent-capture-repro/DialectCaptureProbe.java`，参数
  `<url> <user> <password> <driverClass>`，跑建表 + INSERT(带参)/SELECT(带参)/UPDATE/SELECT COUNT 四条 DML。
- 启 agent：`-javaagent:<fat jar>=port=<port>;logLevel=warn`；jar 在
  `sub-projects/sql-visualizer-agent/build/dist/mps-sql-agent.jar`。
- 驱动 jar 从 `~/.gradle/caches/modules-2/files-2.1/...` 直接拼 classpath（MSYS 下先用 `cygpath -w`）。

## 读数（2026-11-18，四腿全通）

TiDB 7 / GBase 8a（MariaDB 驱动）7 / **XuGu（新接线）8** / GBase 8c（openGauss 5.0.0 代理）11 条 EVENT。

## 一个凭据坑

TiDB 口令以 `.local/test-databases.md` 为准（`Xc3_TiDB_2026`），矩阵文件里那份不一致，JDBC 直连会
`Access denied`；MySQL Connector/J 连 TiDB 还要 `useSSL=false&allowPublicKeyRetrieval=true`。
