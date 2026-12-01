---
name: project-dialect-evidence-multienv-behavior
description: ProjectDialectEvidence 对「多环境多个
  application*.yml」的识别口径与盲区——同子协议多环境正常识别、跨库判无共识并退后续证据；不读
  spring.profiles.active、src/test/resources 同扫会污染、只认
  application*/bootstrap*、占位符无信号、30s TTL；改进优先级四步
metadata:
  node_type: memory
  type: project
  originSessionId: session_fdaa4f437448fba5671991079237f7cf
---

# 多环境配置文件的方言识别口径（T-DialectInferFix，2026-10-29 用户提问后确认）

`sql/ProjectDialectEvidence` 的 `configDialect` = 把所有 `application*` / `bootstrap*`（yml/yaml/properties，
上界 24 个、单文件 256KB）里的 `jdbc:<子协议>:` 全抓出来，**去重后只剩一个方言才采用**。

## 三种实际表现

- **多环境同一类库**（dev/test/prod 都是 `jdbc:postgresql://…`，host/库名不同）→ 识别为 PostgreSQL，正常。
  host、库名、连接参数都不参与判定。
- **不同环境不同库**（dev=MySQL、prod=PostgreSQL）→ 判「无共识」，**不猜**，决策链退下一层：
  构建文件驱动坐标 → SQL 文本方言特征 → IDEA 项目/全局 SQL 方言设置。最终可能落到设置里的方言而非某个 profile。
- **单文件多数据源**（主从/多 datasource）→ 同样判无共识。

## 已知盲区（回答"能不能识别"时按这些边界说）

1. **不读 `spring.profiles.active`**：所有 profile 文件同级对待，不优先激活环境。
2. **`src/test/resources` 也会被扫**（FilenameIndex 项目 scope 含测试资源）：主库 PostgreSQL + 测试 H2 的项目会因多出
   一个 H2 判无共识而整体退化——这是最容易踩的一条。
3. 只认 `application*` / `bootstrap*` 命名；`datasource.yml`、自定义 `db.properties`、`docker-compose.yml` 不在扫描面。
4. 配置只有占位符（`url: ${DB_URL}`）时拿不到子协议 = 无证据。
5. 证据缓存 30s TTL，改配置最多滞后一个窗口（数据源会话事件会失效缓存）。

## 改进优先级（用户问"能不能更聪明"时的答案，尚未实施）

① 排除测试资源（`ProjectFileIndex.isInTestSourceContent`）——消掉最高频的假歧义，成本最低；
② 按激活 profile 优先求共识，没有再退回全量；
③ 不一致时把候选摊在设置页状态行（`dev=MySQL，prod=PostgreSQL，未判定`），而不是只说"证据不足"；
④ 占位符场景去 `.env` / `docker-compose.yml` / k8s 清单找同名变量（成本最高，收益看项目形态）。

**Why:** 「有共识才采用、没共识不猜」是这套推断的既定语义——猜错方言会生成错语法并制造假红，代价高于「未判定」；
但盲区 1、2 会让本来能识别的主库被测试库/别的 profile 拖成未判定，这才是实际体感上的"识别不出来"。

**How to apply:** 被问「多个 application.yml 能不能识别」时直接按上面三段回答，并主动提盲区 1、2；要动手改进按
①→②顺序。相关：[[project-pending-plans]]（T-DialectInferFix 实施与合并状态）、
[[pitfall-sql-dialect-mapping-lazy-load-on-edt]]（同一特性的平台映射继承/清除实现级事实）。
