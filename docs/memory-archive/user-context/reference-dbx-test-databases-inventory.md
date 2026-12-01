---
name: reference-dbx-test-databases-inventory
description: 用户提供的 DBX smoke 测试库清单（50+ 条）已存 .local/test-databases.md（不入仓）——只有 KingbaseES V8 对三方言任务可用，无 highgo / vastbase；凭据一律 dbx_test + 通用口令，openGauss 那条口令尾部多一个 !
metadata:
  node_type: memory
  type: reference
  originSessionId: session_75f77c740f8e46a14f3685d1bdad249e
---

# DBX smoke 测试库清单（20261029 用户提供）

用户把一整份 DBX 测试环境清单贴进会话，并说「可以保存在放 GitHub token 的目录下」⇒ 落盘在**仓库根 `.local/test-databases.md`**（与 `.local/github-token.json` 同目录）。`.gitignore:98` 的 `.local/*` 已覆盖，`git status` 无输出、`git check-ignore` 命中——**绝不进仓**。文件内已写明安全边界：含明文凭据只许留在 `.local/`，文档/测试引用只写 `host:port` 与库名。

## 对三方言任务的可用性（结论）

- **金仓可用**：`KingbaseES V8` @ `114.66.55.245:20097/dbx_test`，DBX 在册（连接 id `da5e4c3e-…`），实例 `KingbaseES V009R001C010`、`database_mode=pg`。这是 T-XcDialects3 唯一能做引擎级取证的一族。
- **瀚高、海量仍然零实例**：清单 50+ 条里**没有 highgo，也没有 vastbase**。补做只能官网 tar 导入（瀚高 `highgo.com/download` 需注册；海量官网下载）或用户侧实例。
- 额外收获：清单里多了此前不在册的 **DM6 / DM7 / GBase 8a / GBase 8s / XuguDB / StarRocks / Doris / SelectDB / CockroachDB / Trino / ClickHouse / Turso** 等，对既有方言矩阵的版本回归有用（例如 DM8 的 identity 包装结论能否在 DM7 上成立）。

## 凭据形态（只记形态，不存明文）

绝大多数连接是同一个用户 + 同一个通用口令；**openGauss 那条口令尾部多一个 `!`**（其余没有）——不确定是笔误还是实例真的不同，连不上时先试这条。Redis/Kafka/Pulsar/Qdrant/Milvus/ChromaDB 等无认证；Turso 是把 JWT 填在密码列。

## 复跑方式

DBX MCP 连接名直接写 `KingbaseES V8`；或走 `database-lab` 的外部实例模式（`DialectDockerVerificationTest` + `-Dmpvs.dialect.jdbcUrl/user/password/name`，需本地有金仓驱动 jar）。探针清单见 `docs/调研报告/20261029-2024-瀚高海量与人大金仓三方言支持-调研报告.md` §7.2。

**How to apply**：要真库读数先查这份清单再决定「能不能验」，别默认「DBX 里应该有」；涉及凭据时只引用文件路径，不要把口令抄进文档、测试或提交信息。相关：[[project-xc-dialects3-research]]、[[reference-cn-db-driver-families]]、[[reference-dbx-mcp-oracle-verification]]。
