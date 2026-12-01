---
name: reference-test-server-port-and-dbx-policy
description: 测试服务器「不大-北京-16G」的端口策略、已部署容器台账与 DBX 连接登记惯例（2026-10-30 用户定），含 `dbx_add_connection` 无分组参数这一工具限制
metadata:
  node_type: memory
  type: reference
  originSessionId: session_75f77c740f8e46a14f3685d1bdad249e
---

测试服务器「不大-北京-16G」（103.36.220.245，DBX SSH 连接 id `2af473a2-f9fc-4478-846a-4b5202d606c5`）：

- **端口策略（2026-10-30 用户定）**：安全组已放行 **20000-29999 整段**——新部署的数据库/服务一律用这个范围内的宿主端口；段外端口（5432/5866/1433/3306）不要映射到宿主。
- **已部署容器台账**（均 `--restart unless-stopped`）：瀚高 `xc3-highgo` 25866→5866（社区镜像 `xuxuclassmate/highgo:6.0.1`，V6.0.1/PG12.3）；海量 A 模式 `xc3-vastbase` 25432、B(MySQL) 模式 `xc3-vastbase-b` 25433（`apecloud/vastbase:v3.0.9.2-ape1`，G100 V3.0 Build 9/OG 6.0）；OceanBase CE `xc3-oceanbase` 25881→2881（`oceanbase/oceanbase-ce:4.3.5-lts`，租户 `root@test`/`Xc3_OB_2026`）；SQL Server 2022 `xc3-mssql` 21433→1433（`sa`/`P05pass!strong`）；**GaussDB 商用内核 `xc3-gaussdb-kernel503` 25882→5432**（`apecloud/gaussdb:2.23.01.200-r2`，实测真商用内核 Kernel 503.1.0，**命名锁版本防误导**，详见 [[reference-gaussdb-commercial-not-installable]]）。访问凭据与探针读数在主仓 `.local/test-databases.md`（gitignored），部署详档在 `tmp/xc3-env-init/`。
- **DBX 登记惯例（2026-10-30 用户修订）**：加到 **Song 分组**，命名照 **`<服务器短名> | <产品名+版本>`**（实证：`不大 | 瀚高 HighGo 6.0.1`、`不大 | Vastbase G100 V3.0`——短名取自服务器名，非 `Song |`）。
- **`dbx_add_connection` 没有分组参数**（schema 只有 name/db_type/host/port/username/password/database/ssl/driver_profile）⇒ 新建连接只能落在默认位置，**必须由用户手动拖进 Song 分组**；DBX MCP **无 edit/update connection** 工具（只有 add/duplicate/remove），`duplicate` 会继承分组但改不了主机端口，直接改 IDE 的 `db-262.*.json` localStorage 有运行时覆盖与配置损坏风险，不采用。用户为此问过「为什么没有放在 Song 分组」（20261030）。
- **db_type 取值**：`highgo`/`vastbase`/`kingbase`/`dameng`/`sqlserver` 原生支持；**`oceanbase` 不支持**（`INVALID_CONNECTION_TYPE`）→ OB MySQL 租户用 `mysql` 类型 + 用户名带租户（`root@test`），与 StarRocks/SelectDB 同先例。
- **`dbx_execute_query` 的 `error_message` 字段会被填非错误内容**：SQL Server 多结果集场景实测——第 2 个结果（计划 XML）的 `error_message` 里装的是整段 Showplan XML，**上层不能按「`error_message` 非空 ⇒ 失败」判**（否则会把成功的 EXPLAIN 当失败）。
- **MCP 范围坑**：新加连接默认不在 MCP 授权范围（`CONNECTION_OUT_OF_SCOPE`），须用户在 DBX 的 MCP 设置里手动放行；放行/移动后连接名会变（按名查找报 `CONNECTION_NOT_FOUND`），**按连接 ID 访问才可靠**。`dbx_list_connections` 的返回本身就是 MCP 过滤后的视图，看不到未放行的新连接。
- **SFTP 上传受传输根限制**：`dbx_ssh_sftp_upload` 只允许**OS 临时目录与插件数据目录**，仓内路径会被拒（`Local path … is outside the allowed transfer roots`；要放宽须 `mcp/settings/set` 改 `localTransferRoot`）。**更省事的替代**：让服务器自己从阿里云 maven 镜像拉 jar——`curl -sL -o <file> https://maven.aliyun.com/repository/public/<group/path>/<artifact>-<ver>.jar`，实测 MariaDB 668KB / SQLite 14MB / OceanBase 1.18MB 三件一次 200 成功，比 SFTP 快且不受根限制。
- **瀚高 `xc3` 账号会因 `rolvaliduntil` 过期而登录失败（2026-11-07 实测修复）**：报 `Your password has expired`，`select rolname, rolvaliduntil from pg_authid` 看到停在 `2026-11-05 23:03:02+08`。**修法不是改密码**（`passwordcheck` 会拒绝含用户名/`highgo` 的密码，文档明确「不要再 `ALTER USER xc3 PASSWORD`」），只延有效期：
  ```
  docker exec -e LD_LIBRARY_PATH=/opt/HighGo6.0.1-cluster/lib -e PGPASSWORD='Xc3#highgo2026' xc3-highgo \
    /opt/HighGo6.0.1-cluster/bin/psql -h 127.0.0.1 -U highgo -d template1 -c "ALTER USER xc3 VALID UNTIL 'infinity'"
  ```
  三个坑：①**没有 `postgres` 库**，用 `template1`；②`bash -lc '...'` 里嵌单引号会被吃掉（`"infinity"` 变标识符报语法错），直接 `docker exec -e ... psql` 更稳；③复核两段——`pg_authid` 里应 `xc3|infinity`，再以 `xc3/Xc3_highgo_2026` 连 `xc3_test` 应返回 `PostgreSQL 12.3`。运维记录已同步进 `.local/test-databases.md`。
- **镜像拉取慢就换源，别干等（2026-10-30 用户明确要求）**：这台服务器直连 Docker Hub 单层实测 **~76KB/s**（mariadb 拉 25 分钟没完）。`docker.m.daocloud.io` 最快（`library/alpine:3.19` 685ms），`hub.rat.dev` 1.1s、`docker.gmssh.com` 2.0s、`docker.xuanyuan.me` 9.6s、`docker.1ms.run` 19.4s。**换源重拉会复用已下载层**（日志 `Already exists`），不必从头来。测速法二选一：`docker pull -q <mirror>/library/alpine:3.19` 比墙钟，或读 `/proc/$(pgrep -f dockerd)/io` 的 `write_bytes` 增量算吞吐（awk 必须写 `$1=="write_bytes:"` 精确匹配，否则 `cancelled_write_bytes` 会污染读数）。apt 侧：TUNA 7.0MB/s、aliyun 2.6MB/s（服务器 `/etc/apt/sources.list` 默认仍指 archive.ubuntu.com）。`docker info` 里配着的三个 mirror（gmssh/icu/librax）不代表在快路径上。
