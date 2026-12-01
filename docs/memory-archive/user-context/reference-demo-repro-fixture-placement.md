---
name: reference-demo-repro-fixture-placement
description: 插件复现语料放 demo 仓的位置与形态——mybatis-plus-demo/repro/<id> 包 + resources/repro-<id> XML + <id>-REPRO.md；插件仓不复制 demo 源码
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_18bda041-6bcb-45ab-a81e-d21d01f84545
---

用户令（20261123）：复现用例放 demo 项目，不要留在插件仓。

**位置**：demo 仓 = 插件仓兄弟目录 `../mybatis-plus-sql-visualizer-demo`
（Gitee `songrenshuo/mybatis-plus-sql-visualizer-demo`）；插件仓 `dev-support/test-demo/README`
明确「测试 demo 仍是独立仓库，插件仓库不复制它的源码」，`demo-revision.txt` 管快照。

**落点（MP 轨）**：`mybatis-plus-demo/`

- 类放 `src/main/java/cn/song/mybatisplusdemo/repro/<id>/`（小写编号子包，如 `repro/d254/`）；
  既有先例：`repro/WrapperReuseRepro.java`、`repro/d254/D254*`。
- **不进** `@MapperScan("cn.song.mybatisplusdemo.mapper")` 的 mapper 包——避免注册 Spring Bean；
  纯 PSI 语料用 `extends BaseMapper` 就够预览。
- XML 放 `src/main/resources/repro-<id>/`，**不要**放 `mapper/`：`application.yml` 的
  `mapper-locations: classpath*:mapper/*.xml` 会让它进启动期绑定。
- 说明文档放模块根：`mybatis-plus-demo/<ID>-REPRO.md`（先例 `mybatis-plus-join-demo/CUSTOM-WRAPPER-REPRO.md`），
  写「复现什么 / 触发点 / 新旧版判据 / 反向对照」。
- 实体用 Lombok（demo 已有），字段隐藏场景注意 `@EqualsAndHashCode(callSuper = true)`。

**无 mvn 时的编译验证**：`javac -encoding UTF-8 -cp` 拼 `~/.m2` 的 MP annotation/core + mybatis + lombok，
`MSYS2_ARG_CONV_EXCL='*'` 并把类路径 `cygpath -w` 成 Windows 形式（Git Bash 下 `;` 分隔会被 MSYS 转义弄坏）。

**证据**：D254 从插件仓 `dev-support/repro/D254-entity-fields` 迁到 demo 仓 `724e212`（插件仓删除提交 `db014b5dd`）。

Related: [[project-d254-entity-field-static-hidden-20261123]]
