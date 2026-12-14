---
name: reference-gaussdb-commercial-not-installable
description: 商用 GaussDB 官方渠道装不上（无公开安装包/镜像，需授权或云实例），但第三方打包镜像 apecloud/gaussdb 实测是**真商用内核 Kernel 503.1.0**、可跑——关键纪律是命名必须锁版本，防止被当成生产 5.x/6.x
metadata:
  node_type: memory
  type: reference
  originSessionId: session_75f77c740f8e46a14f3685d1bdad249e
---

# GaussDB 商用版：官方装不上，但第三方镜像能跑一个老内核

用户 2026-10-30 说明：**他生产环境用的是商用 GaussDB，不是社区 openGauss**。问能否在测试服务器上装他的环境。

## 结论分两半

**官方渠道确实装不上**：闭源企业产品，只有华为云付费实例或 on-prem 企业授权（license）两条路；Docker Hub 无华为官方组织账号，搜 `gaussdb` 全是第三方个人包。

**但第三方打包镜像实测是真商用内核**（20261030 探测结论，推翻「只能做近似」的初判）：

- 镜像 `apecloud/gaussdb:2.23.01.200-r2`（ApeCloud/KubeBlocks 打包，amd64 层约 380MB，digest `bb4a5d67…`）。
- 判据（均为原文）：`SELECT version()` → `gaussdb (GaussDB Kernel 503.1.0 build f53b4ed8) compiled at 2023-03-27`；镜像内 `/opt/gaussdb/app/upgrade_version` 与 `/opt/om/version.cfg` 均为 `GaussDB-Kernel_503.1.0 / 93.088 / f53b4ed8`；`$GAUSSHOME/bin` 带 `gaussdb.version.GaussDB200` / `GaussDB300` / `gaussdb.license.GaussDB200_Standard` 等商用标记；运维栈是华为 Om（`GaussRoach.py`/`HADR.py`/`gs_hotpatch`）；基础 OS 为 Kylin V10。**不是 openGauss 改名**。
- 部署要点：镜像无 entrypoint（`CMD=["bin/bash"]`），需手工 `gs_initdb`（强制 `--nodename/--host-ip/--undostoragetype`）+ `gs_ctl start -Z single_node`；`docker exec -u omm` 起（容器内 `su - omm` 报 `cannot open session: Permission denied`）；无 license 拦截。
- 三条读数：`pg_get_keywords()` 的 R 类 **97 词**（openGauss 5.0.0 实测 78）；`ON DUPLICATE KEY UPDATE` **通过**（计划含 `Conflict Resolution: UPDATE`）；`ON CONFLICT (id) DO UPDATE` **语法错**；`sql_compatibility=A`，建库实测 A/B/C/PG 可建、`M`/`D` 被拒（**老命名**）。

## ⚠️ 命名纪律（用户 20261030 明确要求）

> 「商用内核可以先部署上 但是名称需要区分 防止后面被误导。」

已落三处：容器 `xc3-gaussdb-probe` → **`xc3-gaussdb-kernel503`**（数据目录同步改名重挂）；DBX 连接名 **`不大 | GaussDB Kernel 503.1.0（2023老命名 A/B/C/PG，非生产5.x）`**；`.local/test-databases.md` 加显式警告块。

**核心口径**：这台是 2023-03 构建、`A/B/C/PG` 老命名；生产 GaussDB 5.x/6.x 用 `ORA/MYSQL/TD/PG/M` 新命名、关键字表也不同。⇒ **任何据此实例得出的方言结论必须标「Kernel 503.1.0 老版本」，不得写成「GaussDB 已验证」**，`GaussDbDialect` 也只能从「文档级」升到「老内核真机级」。要覆盖生产版本仍需一台生产实例。

## 三条获取路径（仍然有效）

| 路径 | 可行性 |
|---|---|
| 用户给一个能连的**生产**实例（加进 DBX，像金仓 `KingbaseES V8`） | 最高——直接就是用户环境 |
| 华为云申请实例 | 可行，需账号、可能付费，初始化 10~20 分钟 |
| 上述第三方镜像（老内核） | 已跑通，但只能代表 503.1.0 |
| 服务器装 openGauss 6.0/7.0 | 只能标注「近似」，**不是同一产品** |

## 为什么 openGauss 不能冒充 GaussDB

保留字三口径互不相同（商用约 130 / openGauss 官方页 122 / openGauss 5.0.0 实测 78 / 本次 Kernel 503 实测 97）；兼容模式集合不同（openGauss A/B/C/PG/D vs GaussDB 老 A/B/C/PG、新 ORA/MYSQL/TD/PG/M）；语法面方向相同但不能据一族读数断言另一族。

服务器与端口见 [[reference-test-server-port-and-dbx-policy]]；方言侧结论见 [[project-xc-dialects3-research]]。
